package com.imageaiplatform.inference.service;

import com.imageaiplatform.artifact.domain.Artifact;
import com.imageaiplatform.artifact.service.ArtifactService;
import com.imageaiplatform.auth.service.AuthorizationService;
import com.imageaiplatform.inference.dao.ModelInferenceDao;
import com.imageaiplatform.inference.domain.ModelInference.*;
import com.imageaiplatform.stage.dao.StageDao;
import com.imageaiplatform.stage.dao.StageExecutionDao;
import com.imageaiplatform.stage.domain.StageExecution;
import com.imageaiplatform.stage.service.ModelPreparation;
import com.imageaiplatform.stage.service.StageExecutionService;
import com.imageaiplatform.stage.service.StageService;
import com.imageaiplatform.pipeline.dao.PipelineDao;
import com.imageaiplatform.pipeline.dao.PipelineExecutionDao;
import com.imageaiplatform.pipeline.domain.PipelineExecution;
import com.imageaiplatform.pipeline.service.PipelineExecutionService;
import com.imageaiplatform.pipeline.service.PipelineRunService.PipelineChanged;
import org.springframework.transaction.event.TransactionalEventListener;
import jakarta.annotation.PreDestroy;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.concurrent.DelegatingSecurityContextRunnable;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

@Service
public class ModelInferenceService {
    private final ModelInferenceDao dao;
    private final StageDao stageDao;
    private final StageService stages;
    private final ArtifactService artifacts;
    private final AuthorizationService authorization;
    private final ModelPreparation preparation;
    private final ModelInferencePreparationService inputPreparation;
    private final StageExecutionService engine;
    private final StageExecutionDao executionDao;

    private final PipelineExecutionService pipelines;
    private final PipelineExecutionDao pipelineRuns;
    private final PipelineDao definitions;
    private final ExecutorService executor;

    public ModelInferenceService(ModelInferenceDao dao,
            PipelineExecutionService pipelines,
            PipelineExecutionDao pipelineRuns,
            PipelineDao definitions,
            StageDao stageDao,
            StageService stages,
            ArtifactService artifacts,
            AuthorizationService authorization,
            ModelPreparation preparation,
            ModelInferencePreparationService inputPreparation,
            StageExecutionService engine,
            StageExecutionDao executionDao,
            @Value("${app.inference.max-concurrent-runs}") Integer parallelism) {
        this.dao = dao;
        this.pipelines=pipelines;
        this.pipelineRuns=pipelineRuns;
        this.definitions=definitions;
        this.stageDao = stageDao;
        this.stages = stages;
        this.artifacts = artifacts;
        this.authorization = authorization;
        this.preparation = preparation;
        this.inputPreparation = inputPreparation;
        this.engine = engine;
        this.executionDao = executionDao;
        executor=Executors.newFixedThreadPool(parallelism,Thread.ofPlatform().daemon().name("model-inference-",0).factory());
    }

    @PreAuthorize("@authorizationService.hasPermission('model:inference:run')")
    public List<StageChoice> stages(String workspaceId) {
        var result=new ArrayList<StageChoice>();
        for(var stage:stages.list(workspaceId)) for(var version:stageDao.versions(stage.stageId())) {
            if("PUBLISHED".equals(version.status())) {
                var definition=stages.get(stage.stageId(),version.stageVersionId()).definition();
                result.add(new StageChoice(stage.stageId(),version.stageVersionId(),stage.name(),version.versionNo(),inputPreparation.ports(definition)));
            }
        }
        return result;
    }

    @PreAuthorize("@authorizationService.hasPermission('model:inference:run')")
    public List<Artifact> artifacts(String workspaceId) {
        return artifacts.artifacts(workspaceId).stream().filter(a->"AVAILABLE".equals(a.status())).toList();
    }

    @PreAuthorize("@authorizationService.hasPermission('model:inference:run')")
    public Item start(Request request) {
        require(request!=null&&request.workspaceId()!=null&&(request.stageVersionId()!=null ^ request.pipelineVersionId()!=null)&&request.inputs()!=null,"워크스페이스·실행 버전 한 개·입력 바인딩이 필요합니다.");
        var actor=actor();
        if(request.pipelineVersionId()!=null)authorization.requirePermission(actor,"pipeline:definition:read");
        for(var permission:List.of("stage:definition:read","stage:execution:run","stage:execution:read","pipeline:artifact:read","pipeline:artifact:create","pipeline:artifact:update")) authorization.requirePermission(actor,permission);
        var name=request.name()==null?"모델 추론":request.name().trim();
        require(!name.isBlank()&&name.length()<=200,"추론 이름은 1~200자여야 합니다.");
        var run=inputPreparation.accept(request, actor, name);
        var context=SecurityContextHolder.createEmptyContext();context.setAuthentication(SecurityContextHolder.getContext().getAuthentication());
        try { executor.execute(new DelegatingSecurityContextRunnable(()->execute(run),context)); }
        catch(RejectedExecutionException failure) { update(run,"FAILED",null,"실행기에 추론을 제출하지 못했습니다.",null,now()); }
        return dao.item(run.runId());
    }

    private void execute(Run run) {
        String claim=inputPreparation.claim(run);
        if(claim==null)return;
        while(true) {
        try {
            for(var input:dao.inputs(run.runId())) {
                if(input.resolvedArtifactId()!=null)continue;
                inputPreparation.resolve(run, input, claim);
            }
            if(run.pipelineVersionId()!=null) {
                var bindings=new LinkedHashMap<String,String>();
                dao.inputs(run.runId()).forEach(i->bindings.put(i.portName(),i.resolvedArtifactId()));
                pipelines.startLinked(null,run::pipelineVersionId,new PipelineExecution.Request(bindings,run.useGpu()),id->{
                    var values=preparation.values(run.runId(),run.createdBy(),claim);
                    values.put("pipeline",id);
                    if(dao.linkPipeline(values)!=1)throw new IllegalStateException("입력 준비 소유권이 변경되었습니다.");
                });
                return;
            }
            var inputs=new LinkedHashMap<String,StageExecution.InputRef>();
            dao.inputs(run.runId()).forEach(i->inputs.put(i.portName(),new StageExecution.InputRef(i.resolvedArtifactId(),null,null,null)));
            var version=stageDao.version(run.stageVersionId());
            var result=engine.executeLinked(version.stageId(),version.stageVersionId(),new StageExecution.Request(inputs),stageId->{
                var values=preparation.values(run.runId(),run.createdBy(),claim);values.put("stage",stageId);
                if(dao.linkStage(values)!=1)throw new IllegalStateException("입력 준비 소유권이 변경되었습니다.");
            });
            update(run,"SUCCEEDED".equals(result.run().status())?"SUCCEEDED":"FAILED",result.run().runId(),result.run().error(),null,now());
            return;
        } catch(RuntimeException failure) {
            if(dao.run(run.runId()).pipelineRunId()!=null)return;
            if(preparation.retryable(failure) && preparation.waitForRetry(dao.run(run.runId()).preparationDeadlineAt())) continue;
            var values=preparation.values(run.runId(),run.createdBy(),claim);
            values.put("error",failure.getMessage()==null?"추론 실행에 실패했습니다.":failure.getMessage().substring(0,Math.min(2000,failure.getMessage().length())));
            dao.failPreparation(values);
            return;
        }
        }
    }

    @TransactionalEventListener
    public void pipelineChanged(PipelineChanged event) {
        executor.execute(()->{
            var run=dao.byPipeline(event.pipelineRunId());
            if(run!=null)syncPipeline(run);
        });
    }

    private void syncPipeline(Run run) {
        var pipeline=pipelineRuns.run(run.pipelineRunId());
        if(!Set.of("FAILED","SUCCEEDED").contains(pipeline.status()))return;
        var node=inputPreparation.predictionNode(run.pipelineVersionId());
        var stage=pipelineRuns.stages(run.pipelineRunId()).stream().filter(s->node.equals(s.stageNodeId())).findFirst();
        update(run,pipeline.status(),stage.map(PipelineExecution.Stage::runId).orElse(null),
                stage.map(PipelineExecution.Stage::error).orElse(pipeline.error()),null,pipeline.finishedAt());
    }

    public int recoverPending() {
        var pending=dao.pending();
        for(var run:pending) {
            if(run.pipelineRunId()!=null)syncPipeline(run);
            else if("RUNNING".equals(run.status())&&run.stageRunId()!=null) {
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
        return pending.size();
    }

    @PreAuthorize("@authorizationService.hasPermission('model:inference:read')")
    public List<Item> list(String workspaceId) { inputPreparation.member(workspaceId);return dao.list(workspaceId); }

    @PreAuthorize("@authorizationService.hasPermission('model:inference:read')")
    public Detail detail(String id) {
        var item=dao.item(id);
        if(item==null)throw new NoSuchElementException("추론 실행이 없습니다.");
        var run=item.run();
        inputPreparation.member(run.workspaceId());
        var execution=run.stageRunId()==null?null:engine.get(run.stageRunId());var files=new ArrayList<FileItem>();
        if(run.pipelineRunId()!=null) {
            var ports=definitions.outputs(run.pipelineVersionId());
            for(var output:pipelines.get(run.pipelineRunId()).outputs()) {
                var port=ports.stream().filter(p->p.pipelineOutputId().equals(output.pipelineOutputId())).findFirst().orElseThrow();
                for(var file:artifacts.files(output.artifactId()))
                    files.add(new FileItem(port.outputName(),output.artifactId(),file.fileId(),file.internalName(),file.sizeBytes()));
            }
        } else if(execution!=null) for(var output:execution.outputs()) {
            var port=stageDao.outputs(run.stageVersionId()).stream().filter(p->p.stageOutputId().equals(output.stageOutputId())).findFirst().orElseThrow();
            for(var file:artifacts.files(output.artifactId())) files.add(new FileItem(port.outputName(),output.artifactId(),file.fileId(),file.internalName(),file.sizeBytes()));
        }
        return new Detail(item,dao.inputs(id),execution,files);
    }

    @PreAuthorize("@authorizationService.hasPermission('model:inference:read')")
    public ArtifactService.FileContent output(String id,String artifactId,String fileId) {
        var run=accessible(id);
        require(run.pipelineRunId()!=null ? pipelines.get(run.pipelineRunId()).outputs().stream().anyMatch(o->o.artifactId().equals(artifactId))
                : run.stageRunId()!=null&&engine.get(run.stageRunId()).outputs().stream().anyMatch(o->o.artifactId().equals(artifactId)),"이 실행의 출력 아티팩트가 아닙니다.");
        return artifacts.content(artifactId,fileId);
    }
    private Run accessible(String id) { var run=dao.run(id);if(run==null) throw new NoSuchElementException("추론 실행이 없습니다.");inputPreparation.member(run.workspaceId());return run; }
    private void update(Run run,String status,String stageRunId,String error,OffsetDateTime start,OffsetDateTime finish) {
        var values=new HashMap<String,Object>();values.put("id",run.runId());values.put("status",status);values.put("stageRunId",stageRunId);
        values.put("error",error==null?null:error.substring(0,Math.min(2000,error.length())));values.put("startedAt",start);values.put("finishedAt",finish);values.put("now",now());values.put("actor",run.createdBy());dao.update(values);
    }
    private static String actor() { return SecurityContextHolder.getContext().getAuthentication().getName(); }
    private static OffsetDateTime now() { return OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS); }
    private static void require(boolean valid,String message) { if(!valid) throw new IllegalArgumentException(message); }
    @PreDestroy public void close() { executor.shutdown(); }
}
