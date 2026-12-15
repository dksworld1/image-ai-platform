package com.imageaiplatform.training.service;

import com.imageaiplatform.training.dao.ModelTrainingDao;
import com.imageaiplatform.training.domain.ModelTraining.*;
import com.imageaiplatform.stage.dao.StageDao;
import com.imageaiplatform.stage.service.StageService;
import com.imageaiplatform.stage.service.StageExecutionService;
import com.imageaiplatform.stage.domain.StageExecution;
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
    private final StageExecutionService engine;private final AuthorizationService authorization;private final TransactionTemplate transaction;
    private final com.imageaiplatform.dataset.service.LabelArtifactService labelArtifacts;
    private final ExecutorService executor;
    public ModelTrainingService(ModelTrainingDao dao,StageDao stageDao,StageService stages,
            ArtifactService artifacts,com.imageaiplatform.dataset.service.LabelArtifactService labelArtifacts,StageExecutionService engine,AuthorizationService authorization,
            @Qualifier("appTransactionManager") PlatformTransactionManager manager,@Value("${app.training.max-concurrent-runs}") Integer parallelism){
        this.labelArtifacts=labelArtifacts;this.dao=dao;this.stageDao=stageDao;this.stages=stages;this.artifacts=artifacts;this.engine=engine;this.authorization=authorization;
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
                "pipeline:artifact:read","pipeline:artifact:create","pipeline:artifact:update"))authorization.requirePermission(actor,permission);
        var name=request.name()==null?"모델 학습":request.name().trim();require(!name.isBlank()&&name.length()<=200,"학습 이름은 1~200자여야 합니다.");
        var run=transaction.execute(status->{
            member(request.workspaceId());
            var stageVersion=stageDao.version(request.stageVersionId());
            require(stageVersion!=null,"학습 스테이지 버전이 없습니다.");
            var stage=stages.get(stageVersion.stageId(),stageVersion.stageVersionId());
            if(!stage.stage().workspaceId().equals(request.workspaceId()))throw new AccessDeniedException("다른 공간의 스테이지는 사용할 수 없습니다.");
            require("PUBLISHED".equals(stage.version().status())&&compatible(stageVersion.stageVersionId()),"images·labels 입력과 model 출력이 있는 공개 스테이지를 선택해 주세요.");
            var artifact=labelArtifacts.create(request.workspaceId(),request.datasetId(),request.datasetVersionId(),request.labelVersionId());
            var now=now();var value=new Run(UUID.randomUUID().toString(),request.workspaceId(),name,request.datasetId(),request.datasetVersionId(),request.labelVersionId(),artifact.artifactId(),request.stageVersionId(),null,"QUEUED",null,null,null,now,now,actor,actor);
            dao.insert(value);return value;
        });
        var context=SecurityContextHolder.createEmptyContext();context.setAuthentication(SecurityContextHolder.getContext().getAuthentication());
        try{executor.execute(new DelegatingSecurityContextRunnable(()->execute(run),context));}
        catch(RejectedExecutionException error){update(run,"FAILED",null,"실행기에 학습을 제출하지 못했습니다.",null,now());}
        return dao.item(run.runId());
    }
    private void execute(Run run){
        var start=now();
        try{
            update(run,"RUNNING",null,null,start,null);
            var stage=stageDao.version(run.stageVersionId());
            var result=engine.execute(stage.stageId(),run.stageVersionId(),new StageExecution.Request(Map.of(
                "images",new StageExecution.InputRef(null,run.datasetId(),run.datasetVersionId(),"images"),
                "labels",new StageExecution.InputRef(run.labelArtifactId(),null,null,null))));
            update(run,"SUCCEEDED".equals(result.run().status())?"SUCCEEDED":"FAILED",result.run().runId(),result.run().error(),start,now());
        }catch(RuntimeException error){update(run,"FAILED",null,error.getMessage()==null?"학습 실행에 실패했습니다.":error.getMessage(),start,now());}
    }
    @PreAuthorize("@authorizationService.hasPermission('model:training:read')")
    public List<Item> list(String workspaceId){member(workspaceId);return dao.list(workspaceId);}
    @PreAuthorize("@authorizationService.hasPermission('model:training:read')")
    public Detail detail(String id){
        var run=accessible(id);var execution=run.stageRunId()==null?null:engine.get(run.stageRunId());var files=new ArrayList<FileItem>();
        if(execution!=null)for(var output:execution.outputs()){
            var port=stageDao.outputs(run.stageVersionId()).stream().filter(p->p.stageOutputId().equals(output.stageOutputId())).findFirst().orElseThrow();
            for(var file:artifacts.files(output.artifactId()))files.add(new FileItem(port.outputName(),output.artifactId(),file.fileId(),file.internalName(),file.sizeBytes()));
        }
        return new Detail(dao.item(id),execution,files);
    }
    @PreAuthorize("@authorizationService.hasPermission('model:training:read')")
    public ArtifactService.FileContent output(String id,String artifactId,String fileId){
        var run=accessible(id);
        require(run.stageRunId()!=null&&engine.get(run.stageRunId()).outputs().stream().anyMatch(o->o.artifactId().equals(artifactId)),"이 실행의 출력 아티팩트가 아닙니다.");
        return artifacts.content(artifactId,fileId);
    }
    private Run accessible(String id){var run=dao.run(id);if(run==null)throw new NoSuchElementException("학습 실행이 없습니다.");member(run.workspaceId());return run;}
    private void member(String workspace){if(!Boolean.TRUE.equals(stageDao.isMember(workspace,actor())))throw new AccessDeniedException("활성 워크스페이스 멤버십이 필요합니다.");}
    private boolean compatible(String version){return stageDao.inputs(version).stream().map(p->p.inputName()).collect(java.util.stream.Collectors.toSet()).equals(Set.of("images","labels"))&&stageDao.outputs(version).stream().anyMatch(p->p.outputName().equals("model"));}
    private void update(Run run,String status,String stageRunId,String error,OffsetDateTime start,OffsetDateTime finish){
        var values=new HashMap<String,Object>();values.put("id",run.runId());values.put("status",status);values.put("stageRunId",stageRunId);values.put("error",error==null?null:error.substring(0,Math.min(2000,error.length())));
        values.put("startedAt",start);values.put("finishedAt",finish);values.put("now",now());values.put("actor",run.createdBy());dao.update(values);
    }
    private static String actor(){return SecurityContextHolder.getContext().getAuthentication().getName();}
    private static OffsetDateTime now(){return OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);}
    private static void require(boolean value,String message){if(!value)throw new IllegalArgumentException(message);}
    @PreDestroy public void close(){executor.shutdown();}
}
