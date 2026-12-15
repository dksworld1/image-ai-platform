package com.imageaiplatform.training.service;

import com.imageaiplatform.training.dao.ModelTrainingDao;
import com.imageaiplatform.training.domain.ModelTraining.*;
import com.imageaiplatform.dataset.domain.DatasetLabelSnapshot;
import com.imageaiplatform.dataset.service.DatasetLabelService;
import com.imageaiplatform.dataset.service.DatasetVersionService;
import com.imageaiplatform.stage.dao.StageDao;
import com.imageaiplatform.stage.service.StageService;
import com.imageaiplatform.stage.service.StageExecutionService;
import com.imageaiplatform.stage.domain.StageExecution;
import com.imageaiplatform.artifact.service.ArtifactService;
import com.imageaiplatform.auth.service.AuthorizationService;
import jakarta.annotation.PreDestroy;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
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
import tools.jackson.databind.json.JsonMapper;

@Service
public class ModelTrainingService {
    private final ModelTrainingDao dao;private final StageDao stageDao;private final StageService stages;
    private final DatasetVersionService datasets;private final DatasetLabelService labels;private final ArtifactService artifacts;
    private final StageExecutionService engine;private final AuthorizationService authorization;private final TransactionTemplate transaction;
    private final ExecutorService executor;private final JsonMapper json=JsonMapper.builder().build();
    public ModelTrainingService(ModelTrainingDao dao,StageDao stageDao,StageService stages,DatasetVersionService datasets,
            DatasetLabelService labels,ArtifactService artifacts,StageExecutionService engine,AuthorizationService authorization,
            @Qualifier("appTransactionManager") PlatformTransactionManager manager,@Value("${app.training.max-concurrent-runs}") Integer parallelism){
        this.dao=dao;this.stageDao=stageDao;this.stages=stages;this.datasets=datasets;this.labels=labels;this.artifacts=artifacts;this.engine=engine;this.authorization=authorization;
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
            if(datasets.targets().stream().noneMatch(d->d.datasetId().equals(request.datasetId())&&d.workspaceId().equals(request.workspaceId())))throw new AccessDeniedException("같은 공간의 데이터셋을 선택해 주세요.");
            var entries=datasets.entries(request.datasetId(),request.datasetVersionId()).stream().filter(e->"images".equals(e.kind())).toList();
            require(!entries.isEmpty(),"이미지가 있는 데이터셋 버전을 선택해 주세요.");
            // 같은 이미지 버전에 속한 라벨만 읽으며, 덮어쓰기와 섞이지 않도록 동일 RR 트랜잭션에서 복사합니다.
            var snapshot=labels.detail(request.datasetId(),request.datasetVersionId(),request.labelVersionId());
            var assigned=new HashMap<String,DatasetLabelSnapshot.Image>();snapshot.images().forEach(image->assigned.put(image.imageId(),image));
            require(entries.stream().allMatch(e->assigned.containsKey(e.entryId())&&!assigned.get(e.entryId()).labels().isEmpty()),"모든 이미지의 라벨을 입력한 버전을 선택해 주세요.");
            var images=new ArrayList<Map<String,Object>>();var csv=new StringBuilder("image_id,image_path,label,image_attributes_json,label_attributes_json\r\n");
            for(var entry:entries){
                var image=assigned.get(entry.entryId());var value=new LinkedHashMap<String,Object>();
                value.put("imageId",entry.entryId());value.put("imagePath",entry.originalFilename());value.put("attributesJson",image.attributesJson());value.put("labels",image.labels());images.add(value);
                for(var assignment:image.labels())csv.append(csv(entry.entryId())).append(',').append(csv(entry.originalFilename())).append(',').append(csv(assignment.name())).append(',')
                    .append(csv(image.attributesJson())).append(',').append(csv(assignment.attributesJson())).append("\r\n");
            }
            var payload=new LinkedHashMap<String,Object>();payload.put("schemaVersion",1);payload.put("datasetId",request.datasetId());payload.put("datasetVersionId",request.datasetVersionId());
            payload.put("labelVersion",snapshot.version());payload.put("classes",snapshot.labels());payload.put("images",images);
            var artifact=artifacts.createArtifact(request.workspaceId(),"labels","image-label-mapping","1","학습 시점 라벨 스냅샷",null,false);
            addFile(artifact.artifactId(),"labels.json","application/json",json.writeValueAsBytes(payload));
            addFile(artifact.artifactId(),"labels.csv","text/csv",csv.toString().getBytes(StandardCharsets.UTF_8));artifacts.completeArtifact(artifact.artifactId());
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
    private void addFile(String artifact,String name,String type,byte[] contents){artifacts.addFile(artifact,name,type,new ByteArrayInputStream(contents),(long)contents.length);}
    private void update(Run run,String status,String stageRunId,String error,OffsetDateTime start,OffsetDateTime finish){
        var values=new HashMap<String,Object>();values.put("id",run.runId());values.put("status",status);values.put("stageRunId",stageRunId);values.put("error",error==null?null:error.substring(0,Math.min(2000,error.length())));
        values.put("startedAt",start);values.put("finishedAt",finish);values.put("now",now());values.put("actor",run.createdBy());dao.update(values);
    }
    private static String csv(String value){return "\""+(value==null?"":value.replace("\"","\"\""))+"\"";}
    private static String actor(){return SecurityContextHolder.getContext().getAuthentication().getName();}
    private static OffsetDateTime now(){return OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);}
    private static void require(boolean value,String message){if(!value)throw new IllegalArgumentException(message);}
    @PreDestroy public void close(){executor.shutdown();}
}
