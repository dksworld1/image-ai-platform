package com.imageaiplatform.training.service;

import com.imageaiplatform.training.dao.ModelTrainingDao;
import com.imageaiplatform.training.domain.ModelTraining.*;
import com.imageaiplatform.stage.dao.StageDao;
import com.imageaiplatform.stage.service.StageService;
import com.imageaiplatform.stage.service.StageExecutionService;
import com.imageaiplatform.stage.service.ModelPreparation;
import com.imageaiplatform.stage.service.DatasetInputArtifactService;
import com.imageaiplatform.pipeline.dao.PipelineExecutionDao;
import com.imageaiplatform.pipeline.dao.PipelineDao;
import com.imageaiplatform.pipeline.domain.PipelineDefinition;
import com.imageaiplatform.pipeline.domain.PipelineExecution;
import com.imageaiplatform.pipeline.service.PipelineExecutionService;
import com.imageaiplatform.pipeline.service.PipelineService;
import java.math.BigDecimal;
import com.imageaiplatform.artifact.service.ArtifactService;
import com.imageaiplatform.auth.service.AuthorizationService;
import jakarta.annotation.PreDestroy;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.beans.factory.annotation.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.concurrent.DelegatingSecurityContextRunnable;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.*;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class ModelTrainingService {
    private final ModelTrainingDao dao;private final StageDao stageDao;private final StageService stages;
    private final ArtifactService artifacts;
    private final StageExecutionService stageHistory;private final AuthorizationService authorization;private final TransactionTemplate transaction;
    private final com.imageaiplatform.dataset.service.LabelArtifactService labelArtifacts;
    private final ExecutorService executor;
    private final ModelPreparation preparation;
    private final DatasetInputArtifactService datasetArtifacts;
    private final PipelineService pipelines;
    private final PipelineDao definitions;
    private final PipelineExecutionService pipelineEngine;
    private final PipelineExecutionDao pipelineRuns;
    public ModelTrainingService(ModelTrainingDao dao,StageDao stageDao,StageService stages,
            ArtifactService artifacts,com.imageaiplatform.dataset.service.LabelArtifactService labelArtifacts,StageExecutionService stageHistory,AuthorizationService authorization,
            ModelPreparation preparation,DatasetInputArtifactService datasetArtifacts,
            PipelineService pipelines,PipelineDao definitions,PipelineExecutionService pipelineEngine,PipelineExecutionDao pipelineRuns,
            @Qualifier("appTransactionManager") PlatformTransactionManager manager,@Value("${app.training.max-concurrent-runs}") Integer parallelism){
        this.labelArtifacts=labelArtifacts;this.dao=dao;this.stageDao=stageDao;this.stages=stages;this.artifacts=artifacts;this.stageHistory=stageHistory;this.authorization=authorization;
        this.preparation=preparation;this.datasetArtifacts=datasetArtifacts;
        this.pipelines=pipelines;this.definitions=definitions;this.pipelineEngine=pipelineEngine;this.pipelineRuns=pipelineRuns;
        transaction=new TransactionTemplate(manager);transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        executor=Executors.newFixedThreadPool(parallelism,Thread.ofPlatform().daemon().name("model-training-",0).factory());
    }
    @PreAuthorize("@authorizationService.hasPermission('model:training:run')")
    public List<StageChoice> stages(String workspaceId){
        var result=new ArrayList<StageChoice>();
        for(var stage:stages.list(workspaceId))for(var version:stageDao.versions(stage.stageId())){
            if("PUBLISHED".equals(version.status())&&compatible(version.stageVersionId()))result.add(new StageChoice(stage.stageId(),version.stageVersionId(),stage.name(),version.versionNo()));
        }
        return result;
    }
    @PreAuthorize("@authorizationService.hasPermission('model:training:run')")
    public Item start(Request request){
        require(request!=null&&request.workspaceId()!=null&&request.datasetId()!=null&&request.datasetVersionId()!=null&&request.labelVersionId()!=null&&request.stageVersionId()!=null,"데이터셋·이미지 버전·연관 라벨·학습 스테이지를 선택해 주세요.");
        var actor=actor();
        for(var permission:List.of("stage:execution:run","stage:execution:read","stage:definition:read","dataset:version:read",
                "pipeline:definition:read","pipeline:artifact:read","pipeline:artifact:create","pipeline:artifact:update"))authorization.requirePermission(actor,permission);
        var name=request.name()==null?"모델 학습":request.name().trim();require(!name.isBlank()&&name.length()<=200,"학습 이름은 1~200자여야 합니다.");
        var run=transaction.execute(status->{
            member(request.workspaceId());
            var stageVersion=stageDao.version(request.stageVersionId());
            require(stageVersion!=null,"학습 스테이지 버전이 없습니다.");
            var stage=stages.get(stageVersion.stageId(),stageVersion.stageVersionId());
            if(!stage.stage().workspaceId().equals(request.workspaceId()))throw new AccessDeniedException("다른 공간의 스테이지는 사용할 수 없습니다.");
            require("PUBLISHED".equals(stage.version().status())&&compatible(stageVersion.stageVersionId()),"images·labels 입력과 model 출력이 있는 공개 스테이지를 선택해 주세요.");
            var artifact=labelArtifacts.create(request.workspaceId(),request.datasetId(),request.datasetVersionId(),request.labelVersionId());
            var now=now();
            var value=new Run(UUID.randomUUID().toString(),request.workspaceId(),name,request.datasetId(),request.datasetVersionId(),
                    request.labelVersionId(),artifact.artifactId(),null,request.stageVersionId(),null,"QUEUED",
                    null,null,null, null,null,null, now,now,actor,actor,request.useGpu(),null);
            dao.insert(value);return value;
        });
        var context=SecurityContextHolder.createEmptyContext();context.setAuthentication(SecurityContextHolder.getContext().getAuthentication());
        try{executor.execute(new DelegatingSecurityContextRunnable(()->execute(run),context));}
        catch(RejectedExecutionException error){update(run,"FAILED",null,"실행기에 학습을 제출하지 못했습니다.",now());}
        return dao.item(run.runId());
    }
    private void execute(Run run){
        String claim=transaction.execute(tx->{
            var current=dao.lockRun(run.runId());
            return current==null?null:preparation.claim(current.runId(),current.createdBy(),current.status(),
                    current.preparingInstanceId(),current.preparationId(),current.preparationDeadlineAt(),
                    dao::claimPreparation,dao::failPreparation);
        });
        if(claim==null)return;
        while(true) {
        try{
            var image=transaction.execute(tx->{
                var current=dao.run(run.runId());
                if(current.imageArtifactId()!=null)return current.imageArtifactId();
                var artifact=datasetArtifacts.create(run.workspaceId(),run.datasetId(),run.datasetVersionId(),"images");
                var values=preparation.values(run.runId(),run.createdBy(),claim);values.put("artifact",artifact);
                if(dao.setImage(values)!=1)throw new IllegalStateException("입력 준비 소유권이 변경되었습니다.");
                return artifact;
            });
            var request=new PipelineExecution.Request(Map.of("images",image,"labels",run.labelArtifactId()),run.useGpu());
            var result=pipelineEngine.startLinked(null,()->trainingVersion(run),request,id->{
                var values=preparation.values(run.runId(),run.createdBy(),claim);
                values.put("pipeline",id);
                if(dao.linkPipeline(values)!=1)throw new IllegalStateException("입력 준비 소유권이 변경되었습니다.");
            });
            // 학습 동시 실행 슬롯은 파이프라인이 끝날 때까지 유지한다.
            var pipeline=result.run();
            if("RUNNING".equals(pipeline.status()))syncPipeline(run,pipeline);
            while("RUNNING".equals(pipeline.status())){
                try { Thread.sleep(500); }
                catch(InterruptedException interrupted){Thread.currentThread().interrupt();return;}
                pipeline=pipelineRuns.run(pipeline.pipelineRunId());
            }
            syncPipeline(run,pipeline);
            return;
        }catch(RuntimeException error){
            var current=dao.run(run.runId());
            if(current.pipelineRunId()!=null)return;
            if(preparation.retryable(error) && preparation.waitForRetry(current.preparationDeadlineAt())) continue;
            var values=preparation.values(run.runId(),run.createdBy(),claim);
            values.put("error",error.getMessage()==null?"학습 실행에 실패했습니다.":error.getMessage().substring(0,Math.min(2000,error.getMessage().length())));
            dao.failPreparation(values);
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
            if(nodes.size()==1 && nodes.getFirst().stageVersionId().equals(run.stageVersionId()))return previous;
            draft=pipelines.nextDraft(version.pipelineId(),previous);
        }
        var outputs=new ArrayList<PipelineDefinition.Output>();
        for(var port:stageDao.outputs(run.stageVersionId()))
            outputs.add(new PipelineDefinition.Output(port.outputName(),"train",port.outputName(),position(720,60+outputs.size()*150)));
        var graph=new PipelineDefinition(1,draft.version().revision(),draft.definition().viewport(),
                List.of(new PipelineDefinition.Input("images","images",null,position(40,60)),
                        new PipelineDefinition.Input("labels","labels",null,position(40,220))),
                List.of(new PipelineDefinition.StageNode("train",run.stageVersionId(),"모델 학습",position(360,100))),
                List.of(),List.of(new PipelineDefinition.Binding("images","train","images"),
                        new PipelineDefinition.Binding("labels","train","labels")),outputs);
        var saved=pipelines.save(draft.pipeline().pipelineId(),draft.version().pipelineVersionId(),graph).version();
        return pipelines.publish(saved.pipelineId(),saved.pipelineVersionId(),saved.revision()).version().pipelineVersionId();
    }

    private static PipelineDefinition.Position position(int x,int y){
        return new PipelineDefinition.Position(BigDecimal.valueOf(x),BigDecimal.valueOf(y));
    }

    private void syncPipeline(Run run,PipelineExecution.Run pipeline){
        var stages=pipelineRuns.stages(pipeline.pipelineRunId());
        var stage=stages.isEmpty()?null:stages.getFirst();
        var error=stage!=null && "FAILED".equals(stage.status()) && stage.error()!=null?stage.error():pipeline.error();
        if(!"RUNNING".equals(pipeline.status()) || (stage!=null && run.stageRunId()==null))
            update(run,pipeline.status(),stage==null?null:stage.runId(),error,pipeline.finishedAt());
    }

    /** 기동 및 주기 복구에서 호출한다. 실제 선점은 행 잠금 후 한 번만 성공한다. */
    public void recoverPending() {
        for(var run:dao.pending()) {
            if("RUNNING".equals(run.status())&&run.pipelineRunId()!=null) {
                syncPipeline(run,pipelineRuns.run(run.pipelineRunId()));
            } else if(preparation.resumable(run.status(),run.preparingInstanceId(),run.preparationDeadlineAt())) {
                var context=SecurityContextHolder.createEmptyContext();
                context.setAuthentication(org.springframework.security.authentication.UsernamePasswordAuthenticationToken
                        .authenticated(run.createdBy(),null,List.of()));
                executor.execute(new DelegatingSecurityContextRunnable(()->execute(run),context));
            }
        }
    }
    @PreAuthorize("@authorizationService.hasPermission('model:training:read')")
    public List<Item> list(String workspaceId){member(workspaceId);return dao.list(workspaceId);}
    @PreAuthorize("@authorizationService.hasPermission('model:training:read')")
    public Detail detail(String id){
        var run=accessible(id);
        var execution=run.stageRunId()==null?null:stageHistory.get(run.stageRunId());
        var files=new ArrayList<FileItem>();
        for(var output:outputs(run)){
            for(var file:artifacts.files(output.artifactId()))
                files.add(new FileItem(output.portName(),output.artifactId(),file.fileId(),file.internalName(),file.sizeBytes()));
        }
        return new Detail(dao.item(id),execution,files);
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
    private Run accessible(String id){var run=dao.run(id);if(run==null)throw new NoSuchElementException("학습 실행이 없습니다.");member(run.workspaceId());return run;}
    private void member(String workspace){if(!Boolean.TRUE.equals(stageDao.isMember(workspace,actor())))throw new AccessDeniedException("활성 워크스페이스 멤버십이 필요합니다.");}
    private boolean compatible(String version){return stageDao.inputs(version).stream().map(p->p.inputName()).collect(java.util.stream.Collectors.toSet()).equals(Set.of("images","labels"))&&stageDao.outputs(version).stream().anyMatch(p->p.outputName().equals("model"));}
    private void update(Run run,String status,String stageRunId,String error,OffsetDateTime finish){
        var values=new HashMap<String,Object>();values.put("id",run.runId());values.put("status",status);values.put("stageRunId",stageRunId);values.put("error",error==null?null:error.substring(0,Math.min(2000,error.length())));
        values.put("finishedAt",finish);values.put("now",now());values.put("actor",run.createdBy());dao.update(values);
    }
    private static String actor(){return SecurityContextHolder.getContext().getAuthentication().getName();}
    private static OffsetDateTime now(){return OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);}
    private static void require(boolean value,String message){if(!value)throw new IllegalArgumentException(message);}
    @PreDestroy public void close(){executor.shutdown();}
}
