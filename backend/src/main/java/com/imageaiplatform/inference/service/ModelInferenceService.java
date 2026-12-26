package com.imageaiplatform.inference.service;

import com.imageaiplatform.inference.dao.ModelInferenceDao;
import com.imageaiplatform.inference.domain.ModelInference.*;
import com.imageaiplatform.stage.dao.StageDao;
import com.imageaiplatform.stage.domain.StageDefinition;
import com.imageaiplatform.stage.domain.StageExecution;
import com.imageaiplatform.stage.service.StageService;
import com.imageaiplatform.stage.service.StageExecutionService;
import com.imageaiplatform.stage.service.ModelPreparation;
import com.imageaiplatform.stage.service.DatasetInputArtifactService;
import com.imageaiplatform.stage.dao.StageExecutionDao;
import com.imageaiplatform.dataset.service.DatasetVersionService;
import com.imageaiplatform.artifact.domain.Artifact;
import com.imageaiplatform.artifact.service.ArtifactService;
import com.imageaiplatform.auth.service.AuthorizationService;
import jakarta.annotation.PreDestroy;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.concurrent.DelegatingSecurityContextRunnable;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class ModelInferenceService {
    private final ModelInferenceDao dao;
    private final StageDao stageDao;
    private final StageService stages;
    private final StageExecutionService engine;
    private final DatasetVersionService datasets;
    private final ArtifactService artifacts;
    private final AuthorizationService authorization;
    private final TransactionTemplate transaction;
    private final com.imageaiplatform.dataset.service.LabelArtifactService labelArtifacts;
    private final ExecutorService executor;
    private final ModelPreparation preparation;
    private final DatasetInputArtifactService datasetArtifacts;
    private final StageExecutionDao executionDao;

    public ModelInferenceService(ModelInferenceDao dao, StageDao stageDao, StageService stages, StageExecutionService engine,
            DatasetVersionService datasets, ArtifactService artifacts, AuthorizationService authorization, com.imageaiplatform.dataset.service.LabelArtifactService labelArtifacts,
            ModelPreparation preparation,DatasetInputArtifactService datasetArtifacts,StageExecutionDao executionDao,
            @Qualifier("appTransactionManager") PlatformTransactionManager manager,
            @Value("${app.inference.max-concurrent-runs}") Integer parallelism) {
        this.labelArtifacts=labelArtifacts;this.dao=dao; this.stageDao=stageDao; this.stages=stages; this.engine=engine;
        this.preparation=preparation;this.datasetArtifacts=datasetArtifacts;this.executionDao=executionDao;
        this.datasets=datasets; this.artifacts=artifacts; this.authorization=authorization;
        transaction=new TransactionTemplate(manager);transaction.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);
        executor=Executors.newFixedThreadPool(parallelism,Thread.ofPlatform().daemon().name("model-inference-",0).factory());
    }

    @PreAuthorize("@authorizationService.hasPermission('model:inference:run')")
    public List<StageChoice> stages(String workspaceId) {
        var result=new ArrayList<StageChoice>();
        for(var stage:stages.list(workspaceId)) for(var version:stageDao.versions(stage.stageId())) {
            if("PUBLISHED".equals(version.status())) {
                var definition=stages.get(stage.stageId(),version.stageVersionId()).definition();
                result.add(new StageChoice(stage.stageId(),version.stageVersionId(),stage.name(),version.versionNo(),ports(definition)));
            }
        }
        return result;
    }

    // 연결된 프로세서 포트 중 한 곳이라도 필수이면 외부 입력을 반드시 공급합니다.
    private List<Port> ports(StageDefinition definition) {
        var required=new HashSet<String>();
        for(var binding:definition.inputBindings()) {
            var node=definition.processorNodes().stream().filter(n->n.key().equals(binding.targetProcessorNodeKey())).findFirst().orElseThrow();
            if(stageDao.processorInputs(node.processorVersionId()).stream().anyMatch(p->p.portName().equals(binding.targetPort())&&Boolean.TRUE.equals(p.required()))) required.add(binding.inputKey());
        }
        return definition.inputs().stream().map(p->new Port(p.name(),p.description(),required.contains(p.key()))).toList();
    }

    @PreAuthorize("@authorizationService.hasPermission('model:inference:run')")
    public List<Artifact> artifacts(String workspaceId) {
        return artifacts.artifacts(workspaceId).stream().filter(a->"AVAILABLE".equals(a.status())).toList();
    }

    @PreAuthorize("@authorizationService.hasPermission('model:inference:run')")
    public Item start(Request request) {
        require(request!=null&&request.workspaceId()!=null&&request.stageVersionId()!=null&&request.inputs()!=null,"워크스페이스·스테이지·입력 바인딩이 필요합니다.");
        var actor=actor();
        for(var permission:List.of("stage:definition:read","stage:execution:run","stage:execution:read","pipeline:artifact:read","pipeline:artifact:create","pipeline:artifact:update")) authorization.requirePermission(actor,permission);
        var name=request.name()==null?"모델 추론":request.name().trim();
        require(!name.isBlank()&&name.length()<=200,"추론 이름은 1~200자여야 합니다.");
        var run=transaction.execute(status->{
            member(request.workspaceId());
            var version=stageDao.version(request.stageVersionId());
            require(version!=null&&"PUBLISHED".equals(version.status()),"공개된 스테이지 버전을 선택해 주세요.");
            var stage=stages.get(version.stageId(),version.stageVersionId());
            if(!stage.stage().workspaceId().equals(request.workspaceId())) throw new AccessDeniedException("같은 공간의 스테이지를 선택해 주세요.");
            var ports=ports(stage.definition());
            require(ports.stream().map(Port::name).collect(Collectors.toSet()).containsAll(request.inputs().keySet()),"정의되지 않은 입력 포트입니다.");
            for(var port:ports) require(!Boolean.TRUE.equals(port.required())||request.inputs().containsKey(port.name()),"필수 입력 포트가 누락되었습니다: "+port.name());
            var time=now();var id=UUID.randomUUID().toString();var inputs=new ArrayList<Input>();
            for(var entry:request.inputs().entrySet()) {
                var ref=entry.getValue();require(ref!=null,"입력 참조가 없습니다: "+entry.getKey());
                String display;
                if(ref.labelVersionId()!=null) {
                    require(ref.artifactId()==null&&ref.datasetId()!=null&&ref.versionId()!=null&&"labels".equals(ref.kind()),"라벨 입력의 데이터셋·고정 버전·라벨 버전을 확인해 주세요.");
                    var snapshot=labelArtifacts.create(request.workspaceId(),ref.datasetId(),ref.versionId(),ref.labelVersionId());
                    display="라벨 스냅샷 · "+ref.labelVersionId();ref=new StageExecution.InputRef(snapshot.artifactId(),null,null,null);
                } else display=validateInput(request.workspaceId(),ref);
                inputs.add(new Input(id,entry.getKey(),ref.artifactId(),ref.datasetId(),ref.versionId(),ref.kind(),display,null,time,time,actor,actor));
            }
            var value=new Run(id,request.workspaceId(),name,version.stageVersionId(),null,"QUEUED",
                    null,null,null, null,null,null, time,time,actor,actor);
            dao.insert(value);inputs.forEach(dao::insertInput);return value;
        });
        var context=SecurityContextHolder.createEmptyContext();context.setAuthentication(SecurityContextHolder.getContext().getAuthentication());
        try { executor.execute(new DelegatingSecurityContextRunnable(()->execute(run),context)); }
        catch(RejectedExecutionException failure) { update(run,"FAILED",null,"실행기에 추론을 제출하지 못했습니다.",null,now()); }
        return dao.item(run.runId());
    }

    private String validateInput(String workspaceId,StageExecution.InputRef ref) {
        if(ref.artifactId()!=null) {
            require(ref.datasetId()==null&&ref.versionId()==null&&ref.kind()==null,"아티팩트와 데이터셋을 동시에 지정할 수 없습니다.");
            var value=artifacts.artifact(ref.artifactId());
            if(!workspaceId.equals(value.workspaceId())) throw new AccessDeniedException("같은 공간의 아티팩트를 선택해 주세요.");
            require("AVAILABLE".equals(value.status()),"이용 가능한 아티팩트만 입력할 수 있습니다.");
            return value.dataType()+" · "+value.artifactId();
        }
        require(ref.datasetId()!=null&&ref.versionId()!=null&&List.of("images","files").contains(ref.kind()==null?"":ref.kind()),"데이터셋·고정 버전·입력 종류(images/files)를 지정해 주세요.");
        var dataset=datasets.targets().stream().filter(d->d.datasetId().equals(ref.datasetId())&&workspaceId.equals(d.workspaceId())).findFirst().orElseThrow(()->new AccessDeniedException("같은 공간의 데이터셋을 선택해 주세요."));
        var version=datasets.list(ref.datasetId()).stream().filter(v->v.versionId().equals(ref.versionId())).findFirst().orElseThrow(()->new NoSuchElementException("데이터셋 버전이 없습니다."));
        require(datasets.entries(ref.datasetId(),ref.versionId()).stream().anyMatch(e->ref.kind().equals(e.kind())),"선택한 종류의 파일이 없는 버전입니다.");
        return dataset.name()+" · v"+version.versionNumber()+" · "+("images".equals(ref.kind())?"이미지":"파일");
    }

    private void execute(Run run) {
        String claim=transaction.execute(tx->{
            var current=dao.lockRun(run.runId());
            return current==null?null:preparation.claim(current.runId(),current.createdBy(),current.status(),
                    current.preparingInstanceId(),current.preparationId(),current.preparationDeadlineAt(),
                    dao::claimPreparation,dao::failPreparation);
        });
        if(claim==null)return;
        while(true) {
        try {
            for(var input:dao.inputs(run.runId())) {
                if(input.resolvedArtifactId()!=null)continue;
                transaction.executeWithoutResult(tx->{
                    String artifact=input.artifactId()!=null?input.artifactId():
                            datasetArtifacts.create(run.workspaceId(),input.datasetId(),input.versionId(),input.kind());
                    // 입력 행 갱신과 재선점이 같은 요청 행 잠금으로 직렬화되도록 한다.
                    dao.lockRun(run.runId());
                    var values=preparation.values(run.runId(),run.createdBy(),claim);
                    values.put("port",input.portName());values.put("artifact",artifact);
                    if(dao.resolveInput(values)!=1)throw new IllegalStateException("입력 준비 소유권이 변경되었습니다.");
                });
            }
            var inputs=new LinkedHashMap<String,StageExecution.InputRef>();
            dao.inputs(run.runId()).forEach(i->inputs.put(i.portName(),new StageExecution.InputRef(i.resolvedArtifactId(),null,null,null)));
            var version=stageDao.version(run.stageVersionId());
            var result=engine.executeLinked(version.stageId(),version.stageVersionId(),new StageExecution.Request(inputs),null,stageId->{
                var values=preparation.values(run.runId(),run.createdBy(),claim);values.put("stage",stageId);
                if(dao.linkStage(values)!=1)throw new IllegalStateException("입력 준비 소유권이 변경되었습니다.");
            });
            update(run,"SUCCEEDED".equals(result.run().status())?"SUCCEEDED":"FAILED",result.run().runId(),result.run().error(),null,now());
            return;
        } catch(RuntimeException failure) {
            if(preparation.retryable(failure) && preparation.waitForRetry(dao.run(run.runId()).preparationDeadlineAt())) continue;
            var values=preparation.values(run.runId(),run.createdBy(),claim);
            values.put("error",failure.getMessage()==null?"추론 실행에 실패했습니다.":failure.getMessage().substring(0,Math.min(2000,failure.getMessage().length())));
            dao.failPreparation(values);
            return;
        }
        }
    }

    public void recoverPending() {
        for(var run:dao.pending()) {
            if("RUNNING".equals(run.status())&&run.stageRunId()!=null) {
                var stage=executionDao.run(run.stageRunId());
                if(stage!=null && ("SUCCEEDED".equals(stage.status())||"FAILED".equals(stage.status())))
                    update(run,stage.status(),stage.runId(),stage.error(),null,now());
            } else if(preparation.resumable(run.status(),run.preparingInstanceId(),run.preparationDeadlineAt())) {
                var context=SecurityContextHolder.createEmptyContext();
                context.setAuthentication(org.springframework.security.authentication.UsernamePasswordAuthenticationToken
                        .authenticated(run.createdBy(),null,List.of()));
                executor.execute(new DelegatingSecurityContextRunnable(()->execute(run),context));
            }
        }
    }

    @PreAuthorize("@authorizationService.hasPermission('model:inference:read')")
    public List<Item> list(String workspaceId) { member(workspaceId);return dao.list(workspaceId); }

    @PreAuthorize("@authorizationService.hasPermission('model:inference:read')")
    public Detail detail(String id) {
        var run=accessible(id);var execution=run.stageRunId()==null?null:engine.get(run.stageRunId());var files=new ArrayList<FileItem>();
        if(execution!=null) for(var output:execution.outputs()) {
            var port=stageDao.outputs(run.stageVersionId()).stream().filter(p->p.stageOutputId().equals(output.stageOutputId())).findFirst().orElseThrow();
            for(var file:artifacts.files(output.artifactId())) files.add(new FileItem(port.outputName(),output.artifactId(),file.fileId(),file.internalName(),file.sizeBytes()));
        }
        return new Detail(dao.item(id),dao.inputs(id),execution,files);
    }

    @PreAuthorize("@authorizationService.hasPermission('model:inference:read')")
    public ArtifactService.FileContent output(String id,String artifactId,String fileId) {
        var run=accessible(id);
        require(run.stageRunId()!=null&&engine.get(run.stageRunId()).outputs().stream().anyMatch(o->o.artifactId().equals(artifactId)),"이 실행의 출력 아티팩트가 아닙니다.");
        return artifacts.content(artifactId,fileId);
    }
    private Run accessible(String id) { var run=dao.run(id);if(run==null) throw new NoSuchElementException("추론 실행이 없습니다.");member(run.workspaceId());return run; }
    private void member(String workspaceId) { if(!Boolean.TRUE.equals(stageDao.isMember(workspaceId,actor()))) throw new AccessDeniedException("활성 워크스페이스 멤버십이 필요합니다."); }
    private void update(Run run,String status,String stageRunId,String error,OffsetDateTime start,OffsetDateTime finish) {
        var values=new HashMap<String,Object>();values.put("id",run.runId());values.put("status",status);values.put("stageRunId",stageRunId);
        values.put("error",error==null?null:error.substring(0,Math.min(2000,error.length())));values.put("startedAt",start);values.put("finishedAt",finish);values.put("now",now());values.put("actor",run.createdBy());dao.update(values);
    }
    private static String actor() { return SecurityContextHolder.getContext().getAuthentication().getName(); }
    private static OffsetDateTime now() { return OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS); }
    private static void require(boolean valid,String message) { if(!valid) throw new IllegalArgumentException(message); }
    @PreDestroy public void close() { executor.shutdown(); }
}
