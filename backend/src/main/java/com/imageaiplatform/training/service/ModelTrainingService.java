package com.imageaiplatform.training.service;

import com.imageaiplatform.artifact.service.ArtifactService;
import com.imageaiplatform.artifact.service.ProvenanceService;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import com.imageaiplatform.auth.service.AuthorizationService;
import com.imageaiplatform.pipeline.dao.PipelineDao;
import com.imageaiplatform.pipeline.dao.PipelineExecutionDao;
import com.imageaiplatform.pipeline.domain.PipelineDefinition;
import com.imageaiplatform.pipeline.domain.PipelineExecution;
import com.imageaiplatform.pipeline.service.PipelineExecutionService;
import com.imageaiplatform.pipeline.service.PipelineRunService.PipelineChanged;
import com.imageaiplatform.stage.domain.StageExecutionCoordinator;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import com.imageaiplatform.pipeline.service.PipelineService;
import com.imageaiplatform.stage.dao.StageDao;
import com.imageaiplatform.stage.service.ModelPreparation;
import com.imageaiplatform.stage.service.StageExecutionService;
import com.imageaiplatform.stage.service.StageService;
import com.imageaiplatform.training.dao.ModelTrainingDao;
import com.imageaiplatform.training.domain.ModelTraining.*;
import com.imageaiplatform.training.domain.TrainingLineage;
import jakarta.annotation.PreDestroy;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.concurrent.DelegatingSecurityContextRunnable;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

@Service
public class ModelTrainingService {
    private static final Logger log = LoggerFactory.getLogger(ModelTrainingService.class);
    private final ModelTrainingDao dao;
    private final StageDao stageDao;
    private final StageService stages;
    private final ArtifactService artifacts;
    private final ProvenanceService provenance;
    private final AuthorizationService authorization;
    private final ModelPreparation preparation;
    private final ModelTrainingPreparationService inputPreparation;
    private final StageExecutionService stageHistory;
    private final PipelineService pipelines;
    private final PipelineDao definitions;
    private final PipelineExecutionService pipelineEngine;
    private final PipelineExecutionDao pipelineRuns;

    private final ExecutorService executor;
    private final StageExecutionCoordinator coordinator;
    private final ConcurrentMap<String,CountDownLatch> completion = new ConcurrentHashMap<>();
    private final Set<String> submitted = ConcurrentHashMap.newKeySet();

    public ModelTrainingService(ModelTrainingDao dao,
            StageDao stageDao,
            StageService stages,
            ArtifactService artifacts,
            ProvenanceService provenance,
            AuthorizationService authorization,
            ModelPreparation preparation,
            ModelTrainingPreparationService inputPreparation,
            StageExecutionService stageHistory,
            PipelineService pipelines,
            PipelineDao definitions,
            PipelineExecutionService pipelineEngine,
            PipelineExecutionDao pipelineRuns,
            StageExecutionCoordinator coordinator,
            @Value("${app.training.max-concurrent-runs}") Integer parallelism) {
        this.dao = dao;
        this.stageDao = stageDao;
        this.stages = stages;
        this.artifacts = artifacts;
        this.provenance = provenance;
        this.authorization = authorization;
        this.preparation = preparation;
        this.inputPreparation = inputPreparation;
        this.stageHistory = stageHistory;
        this.pipelines = pipelines;
        this.definitions = definitions;
        this.pipelineEngine = pipelineEngine;
        this.pipelineRuns = pipelineRuns;
        this.coordinator = coordinator;
        executor=Executors.newFixedThreadPool(parallelism,Thread.ofPlatform().daemon().name("model-training-",0).factory());
    }
    @PreAuthorize("@authorizationService.hasPermission('model:training:run')")
    public List<StageChoice> stages(String workspaceId){
        var result=new ArrayList<StageChoice>();
        for(var stage:stages.list(workspaceId))for(var version:stageDao.versions(stage.stageId())){
            if("PUBLISHED".equals(version.status())&&inputPreparation.compatible(version.stageVersionId()))result.add(new StageChoice(stage.stageId(),version.stageVersionId(),stage.name(),version.versionNo()));
        }
        return result;
    }
    @PreAuthorize("@authorizationService.hasPermission('model:training:run')")
    public List<com.imageaiplatform.artifact.domain.Artifact> artifacts(String workspaceId){
        return artifacts.artifacts(workspaceId).stream().filter(a->"AVAILABLE".equals(a.status())).toList();
    }
    @PreAuthorize("@authorizationService.hasPermission('model:training:run')")
    public Item start(Request request){
        require(request!=null&&request.workspaceId()!=null,"워크스페이스를 선택해 주세요.");
        if(request.pipelineVersionId()==null)
            require(request.inputs()==null && request.datasetId()!=null&&request.datasetVersionId()!=null&&request.labelVersionId()!=null&&request.stageVersionId()!=null,"학습 파이프라인과 입력을 선택해 주세요.");
        else require(request.stageVersionId()==null && request.datasetId()==null && request.datasetVersionId()==null && request.labelVersionId()==null,
                "파이프라인 입력은 포트별로 지정해 주세요.");
        var actor=actor();
        if(request.pipelineVersionId()==null)authorization.requirePermission(actor,"dataset:version:read");
        for(var permission:List.of("stage:execution:run","stage:execution:read","stage:definition:read",
                "pipeline:definition:read","pipeline:artifact:read","pipeline:artifact:create","pipeline:artifact:update"))authorization.requirePermission(actor,permission);
        var name=request.name()==null?"모델 학습":request.name().trim();require(!name.isBlank()&&name.length()<=200,"학습 이름은 1~200자여야 합니다.");
        log.debug("[실행] 학습 요청 검증 및 라벨 스냅샷 준비 | 장치 선택={}",
                request.useGpu()==null?"플러그인 기본값":Boolean.TRUE.equals(request.useGpu())?"GPU":"CPU");
        var run=inputPreparation.accept(request, actor, name);
        log.debug("[실행] 학습 접수 완료 | trainingRunId={} datasetId={} datasetVersionId={} labelVersionId={} labelArtifactId={} stageVersionId={} status={}",
                run.runId(),run.datasetId(),run.datasetVersionId(),run.labelVersionId(),run.labelArtifactId(),run.stageVersionId(),run.status());
        var context=SecurityContextHolder.createEmptyContext();context.setAuthentication(SecurityContextHolder.getContext().getAuthentication());
        try{submit(run,context);}
        catch(RejectedExecutionException error){
            log.debug("[실행] 학습 작업 제출 거절 | trainingRunId={}",run.runId());
            update(run,"FAILED",null,"실행기에 학습을 제출하지 못했습니다.",now());
        }
        return dao.item(run.runId());
    }
    private void submit(Run run,org.springframework.security.core.context.SecurityContext context) {
        if(!submitted.add(run.runId()))return;
        try {
            executor.execute(new DelegatingSecurityContextRunnable(()->{
                try { execute(run); }
                finally {
                    completion.remove(run.runId());
                    submitted.remove(run.runId());
                }
            },context));
        } catch(RejectedExecutionException failure) {
            submitted.remove(run.runId());
            throw failure;
        }
    }

    private void execute(Run run){
        String claim=inputPreparation.claim(run);
        if(claim==null){
            log.debug("[실행] 입력 준비 미선점, 작업 종료 | trainingRunId={}",run.runId());
            return;
        }
        while(true) {
        try{
            var inputs=run.pipelineVersionId()==null
                    ?Map.of("images",inputPreparation.prepareImages(run,claim),"labels",run.labelArtifactId())
                    :inputPreparation.prepareInputs(run,claim);
            log.debug("[실행] 학습 입력 준비 완료 | trainingRunId={} pipelineVersionId={} inputs={}",run.runId(),run.pipelineVersionId(),inputs);
            var request=new PipelineExecution.Request(inputs,run.useGpu());
            var done=new CountDownLatch(1);
            completion.put(run.runId(),done);
            pipelineEngine.startLinked(null,()->run.pipelineVersionId()==null?trainingVersion(run):run.pipelineVersionId(),request,id->{
                var values=preparation.values(run.runId(),run.createdBy(),claim);
                values.put("pipeline",id);
                if(dao.linkPipeline(values)!=1)throw new IllegalStateException("입력 준비 소유권이 변경되었습니다.");
                log.debug("[실행] 학습과 파이프라인 연결 | trainingRunId={} pipelineRunId={}",run.runId(),id);
            });
            // 실행 슬롯은 유지하되 완료 이벤트 또는 다른 JVM의 복구 결과를 기다린다.
            try { done.await(); }
            catch(InterruptedException interrupted){ Thread.currentThread().interrupt(); }
            return;
        }catch(RuntimeException error){
            var current=dao.run(run.runId());
            if(current.pipelineRunId()!=null){
                log.debug("[실행] 학습 상태 동기화는 복구 주기에 재확인 | trainingRunId={} pipelineRunId={} cause={}",
                        run.runId(),current.pipelineRunId(),error.getClass().getSimpleName());
                return;
            }
            if(preparation.retryable(error) && preparation.waitForRetry(current.preparationDeadlineAt())) {
                log.debug("[실행] 학습 준비 재시도 | trainingRunId={} cause={}",run.runId(),error.getClass().getSimpleName());
                continue;
            }
            var values=preparation.values(run.runId(),run.createdBy(),claim);
            values.put("error",error.getMessage()==null?"학습 실행에 실패했습니다.":error.getMessage().substring(0,Math.min(2000,error.getMessage().length())));
            var changed=dao.failPreparation(values);
            log.debug("[실행] 학습 준비 실패 | trainingRunId={} cause={} updatedRows={}",run.runId(),error.getClass().getSimpleName(),changed);
            return;
        }
        }
    }

    private String trainingVersion(Run run) {
        // 최초 생성 경합도 직렬화한다. 아직 파이프라인 행이 없을 수 있다.
        if(dao.lockMember(run)==null)throw new AccessDeniedException("활성 워크스페이스 멤버십이 필요합니다.");
        var previous=dao.trainingVersion(run);
        PipelineDefinition.Detail draft;
        if(previous==null){
            draft=pipelines.create(run.workspaceId(),run.name(),"모델 학습에서 자동 생성");
        } else {
            var version=definitions.version(previous);
            var nodes=definitions.nodes(previous);
            if(nodes.size()==1 && nodes.getFirst().stageVersionId().equals(run.stageVersionId())){
                log.debug("[실행] 기존 학습 파이프라인 버전 재사용 | trainingRunId={} pipelineId={} pipelineVersionId={}",
                        run.runId(),version.pipelineId(),previous);
                return previous;
            }
            draft=pipelines.nextDraft(version.pipelineId(),previous);
        }
        var outputs=new ArrayList<PipelineDefinition.Output>();
        for(var port:stageDao.outputs(run.stageVersionId()))
            outputs.add(new PipelineDefinition.Output(port.outputName(),"train",port.outputName(),position(720,60+outputs.size()*150)));
        var graph=new PipelineDefinition(1,draft.version().revision(),draft.version().description(),draft.definition().viewport(),
                List.of(new PipelineDefinition.Input("images","images",null,position(40,60)),
                        new PipelineDefinition.Input("labels","labels",null,position(40,220))),
                List.of(new PipelineDefinition.StageNode("train",run.stageVersionId(),"모델 학습",position(360,100))),
                List.of(),List.of(new PipelineDefinition.Binding("images","train","images"),
                        new PipelineDefinition.Binding("labels","train","labels")),outputs);
        var saved=pipelines.save(draft.pipeline().pipelineId(),draft.version().pipelineVersionId(),graph).version();
        var versionId=pipelines.publish(saved.pipelineId(),saved.pipelineVersionId(),saved.revision()).version().pipelineVersionId();
        log.debug("[실행] 학습 파이프라인 {} | trainingRunId={} pipelineId={} pipelineVersionId={} stageVersionId={}",
                previous==null?"신규 구성":"새 버전 구성",run.runId(),saved.pipelineId(),versionId,run.stageVersionId());
        return versionId;
    }

    private static PipelineDefinition.Position position(int x,int y){
        return new PipelineDefinition.Position(BigDecimal.valueOf(x),BigDecimal.valueOf(y));
    }

    private void syncPipeline(Run run,PipelineExecution.Run pipeline){
        if("RUNNING".equals(pipeline.status()) && run.stageRunId()!=null)return;
        var stages=pipelineRuns.stages(pipeline.pipelineRunId());
        var modelNode=inputPreparation.modelNode(pipeline.pipelineVersionId());
        var stage=stages.stream().filter(s->modelNode.equals(s.stageNodeId())).findFirst().orElse(null);
        var error=stage!=null && "FAILED".equals(stage.status()) && stage.error()!=null?stage.error():pipeline.error();
        if(!"RUNNING".equals(pipeline.status()) || (stage!=null && run.stageRunId()==null)){
            if(!update(run,pipeline.status(),stage==null?null:stage.runId(),error,pipeline.finishedAt()))return;
            log.debug("[실행] 학습 상태 동기화 | trainingRunId={} pipelineRunId={} stageRunId={} status={}",
                    run.runId(),pipeline.pipelineRunId(),stage==null?null:stage.runId(),pipeline.status());
        }
    }

    @TransactionalEventListener(phase=TransactionPhase.AFTER_COMMIT)
    public void pipelineChanged(PipelineChanged event) {
        coordinator.dispatch(() -> {
            try {
                var run=dao.byPipeline(event.pipelineRunId());
                if(run!=null) synchronizeTraining(run);
            } catch(RuntimeException failure) {
                log.warn("학습 이력 동기화를 복구 주기에 재시도합니다. pipelineRunId={}",event.pipelineRunId(),failure);
            }
        });
    }

    private void synchronizeTraining(Run run) {
        if("RUNNING".equals(run.status())) {
            var pipeline=pipelineRuns.run(run.pipelineRunId());
            syncPipeline(run,pipeline);
            if("RUNNING".equals(pipeline.status()))return;
        }
        var done=completion.get(run.runId());
        if(done!=null)done.countDown();
    }

    /** 기동 및 주기 복구에서 호출한다. 실제 선점은 행 잠금 후 한 번만 성공한다. */
    public int recoverPending() {
        var pending=dao.pending(List.copyOf(completion.keySet()));
        for(var run:pending) {
            if(run.pipelineRunId()!=null) {
                synchronizeTraining(run);
            } else if(!submitted.contains(run.runId()) && preparation.resumable(run.status(),run.preparingInstanceId(),run.preparationDeadlineAt())) {
                var context=SecurityContextHolder.createEmptyContext();
                context.setAuthentication(org.springframework.security.authentication.UsernamePasswordAuthenticationToken
                        .authenticated(run.createdBy(),null,List.of()));
                submit(run,context);
            }
        }
        return pending.size();
    }
    @PreAuthorize("@authorizationService.hasPermission('model:training:read')")
    public List<Item> list(String workspaceId){inputPreparation.member(workspaceId);return dao.list(workspaceId);}
    @PreAuthorize("@authorizationService.hasPermission('model:training:read')")
    public Detail detail(String id){
        var item=dao.item(id);
        if(item==null)throw new NoSuchElementException("학습 실행이 없습니다.");
        var run=item.run();
        inputPreparation.member(run.workspaceId());
        var execution=run.stageRunId()==null?null:stageHistory.get(run.stageRunId());
        var files=new ArrayList<FileItem>();
        for(var output:outputs(run)){
            for(var file:artifacts.files(output.artifactId()))
                files.add(new FileItem(output.portName(),output.artifactId(),file.fileId(),file.internalName(),file.sizeBytes()));
        }
        return new Detail(item,execution,files,dao.inputs(id));
    }
    @PreAuthorize("@authorizationService.hasPermission('model:training:read')")
    @Transactional(value="appTransactionManager",readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public TrainingLineage lineage(String id) {
        var run=accessible(id);
        var permissions=authorization.effectivePermissions(actor());
        if(!permissions.containsAll(Set.of("stage:execution:read","stage:definition:read","pipeline:artifact:read"))
                || (run.pipelineRunId()!=null && !permissions.contains("pipeline:definition:read")))
            throw new AccessDeniedException("학습 실행 계통 조회 권한이 없습니다.");
        if(run.pipelineRunId()==null && run.stageRunId()==null)
            return new TrainingLineage(null,List.of(),List.of(),List.of(),List.of(),List.of());

        var pipeline=run.pipelineRunId()==null?null:dao.lineagePipeline(run);
        if(run.pipelineRunId()!=null && pipeline==null)throw new NoSuchElementException("연결된 파이프라인 실행이 없습니다.");
        var ports=dao.lineagePorts(run);
        var ids=ports.stream().map(TrainingLineage.Port::artifactId).distinct().toList();
        return new TrainingLineage(pipeline,dao.lineageStages(run),dao.lineageProcessors(run),
                dao.lineageAttempts(run),ports,provenance.forExecution(run.workspaceId(),ids));
    }

    @PreAuthorize("@authorizationService.hasPermission('model:training:read')")
    public ArtifactService.FileContent output(String id,String artifactId,String fileId){
        require(outputs(accessible(id)).stream().anyMatch(o->o.artifactId().equals(artifactId)),
                "이 실행의 출력 아티팩트가 아닙니다.");
        return artifacts.content(artifactId,fileId);
    }
    private List<Output> outputs(Run run){
        if(run.pipelineRunId()==null && run.stageRunId()==null)return List.of();
        authorization.requirePermission(actor(),"stage:execution:read");
        return dao.outputs(run.runId());
    }
    private Run accessible(String id){var run=dao.run(id);if(run==null)throw new NoSuchElementException("학습 실행이 없습니다.");inputPreparation.member(run.workspaceId());return run;}
    private boolean update(Run run,String status,String stageRunId,String error,OffsetDateTime finish){
        var values=new HashMap<String,Object>();values.put("id",run.runId());values.put("status",status);values.put("stageRunId",stageRunId);values.put("error",error==null?null:error.substring(0,Math.min(2000,error.length())));
        values.put("finishedAt",finish);values.put("now",now());values.put("actor",run.createdBy());
        return Integer.valueOf(1).equals(dao.update(values));
    }
    private static String actor(){return SecurityContextHolder.getContext().getAuthentication().getName();}
    private static OffsetDateTime now(){return OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);}
    private static void require(boolean value,String message){if(!value)throw new IllegalArgumentException(message);}
    @PreDestroy public void close(){executor.shutdownNow();}
}
