package com.imageaiplatform.training.service;

import com.imageaiplatform.dataset.service.LabelArtifactService;
import com.imageaiplatform.artifact.service.ArtifactService;
import com.imageaiplatform.pipeline.dao.PipelineDao;
import com.imageaiplatform.stage.service.ProcessorAccessService;
import com.imageaiplatform.stage.dao.StageDao;
import com.imageaiplatform.stage.service.DatasetInputArtifactService;
import com.imageaiplatform.stage.service.ModelPreparation;
import com.imageaiplatform.stage.service.StageService;
import com.imageaiplatform.training.dao.ModelTrainingDao;
import com.imageaiplatform.training.domain.ModelTraining.*;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ModelTrainingPreparationService {
    private final ModelTrainingDao dao;
    private final StageDao stageDao;
    private final StageService stages;
    private final ModelPreparation preparation;
    private final DatasetInputArtifactService datasetArtifacts;
    private final LabelArtifactService labelArtifacts;
    private final PipelineDao pipelines;
    private final ArtifactService artifacts;
    private final ProcessorAccessService access;

    public ModelTrainingPreparationService(ModelTrainingDao dao,
            StageDao stageDao,
            StageService stages,
            ModelPreparation preparation,
            DatasetInputArtifactService datasetArtifacts,
            LabelArtifactService labelArtifacts, PipelineDao pipelines, ArtifactService artifacts, ProcessorAccessService access) {
        this.pipelines=pipelines;
        this.artifacts=artifacts;
        this.access=access;
        this.dao = dao;
        this.stageDao = stageDao;
        this.stages = stages;
        this.preparation = preparation;
        this.datasetArtifacts = datasetArtifacts;
        this.labelArtifacts = labelArtifacts;
    }

    @Transactional(value="appTransactionManager", isolation=Isolation.REPEATABLE_READ)
    public Run accept(Request request, String actor, String name) {
        member(request.workspaceId());
        if(request.pipelineVersionId()!=null)return acceptPipeline(request,actor,name);
        var stageVersion=stageDao.version(request.stageVersionId());
        require(stageVersion!=null,"학습 스테이지 버전이 없습니다.");
        var stage=stages.get(stageVersion.stageId(),stageVersion.stageVersionId());
        if(!stage.stage().workspaceId().equals(request.workspaceId()))throw new AccessDeniedException("다른 공간의 스테이지는 사용할 수 없습니다.");
        require("PUBLISHED".equals(stage.version().status())&&compatible(stageVersion.stageVersionId()),"images·labels 입력과 model 출력이 있는 공개 스테이지를 선택해 주세요.");
        var artifact=labelArtifacts.create(request.workspaceId(),request.datasetId(),request.datasetVersionId(),request.labelVersionId());
        var now=now();
        var value=new Run(UUID.randomUUID().toString(),request.workspaceId(),name,request.datasetId(),request.datasetVersionId(),
                request.labelVersionId(),artifact.artifactId(),null,request.stageVersionId(),null,"QUEUED",
                null,null,null, null,null,null, now,now,actor,actor,request.useGpu(),null,null);
        dao.insert(value);return value;
    }

    private Run acceptPipeline(Request request,String actor,String name) {
        String versionId=request.pipelineVersionId();
        var version=pipelines.version(versionId);
        require(version!=null && "PUBLISHED".equals(version.status()),"공개된 학습 파이프라인 버전을 선택해 주세요.");
        if(!request.workspaceId().equals(pipelines.pipeline(version.pipelineId()).workspaceId()))
            throw new AccessDeniedException("같은 공간의 파이프라인만 실행할 수 있습니다.");
        var ports=pipelines.inputs(versionId);
        var names=ports.stream().map(p->p.inputName()).collect(java.util.stream.Collectors.toSet());
        require(names.containsAll(Set.of("images","labels")) && request.inputs()!=null && names.equals(request.inputs().keySet()),
                "학습 파이프라인의 모든 입력 포트를 지정해 주세요.");
        String modelNode=modelNode(versionId);
        var stage=pipelines.nodes(versionId).stream().filter(n->modelNode.equals(n.stageNodeId())).findFirst().orElseThrow();
        String id=UUID.randomUUID().toString();
        var now=now();
        var inputs=new ArrayList<Input>();
        for(var port:ports){
            var ref=request.inputs().get(port.inputName());
            require(ref!=null && ref.source()!=null,"입력 원본을 선택해 주세요.");
            String artifactId=ref.artifactId();
            switch(ref.source()){
                case "artifact" -> {
                    require(artifactId!=null && !artifactId.isBlank() && ref.datasetId()==null && ref.versionId()==null
                            && ref.kind()==null && ref.labelVersionId()==null,"아티팩트 ID만 지정해 주세요.");
                    var artifact=artifacts.artifact(artifactId);
                    if(!request.workspaceId().equals(artifact.workspaceId()))throw new AccessDeniedException("다른 공간의 아티팩트입니다.");
                    require("AVAILABLE".equals(artifact.status()),"사용 가능한 아티팩트가 아닙니다.");
                }
                case "dataset", "labels" -> {
                    require(artifactId==null && ref.datasetId()!=null && ref.versionId()!=null,"데이터셋과 버전을 지정해 주세요.");
                    access.checkDataset(actor,request.workspaceId(),ref.datasetId(),ref.versionId());
                    if("labels".equals(ref.source())){
                        require(ref.kind()==null && ref.labelVersionId()!=null,"연관 라벨 버전을 선택해 주세요.");
                        artifactId=labelArtifacts.create(request.workspaceId(),ref.datasetId(),ref.versionId(),ref.labelVersionId()).artifactId();
                    }else require(ref.labelVersionId()==null && ref.kind()!=null && Set.of("images","files","both").contains(ref.kind()),
                            "데이터셋 입력 범위를 선택해 주세요.");
                }
                default -> throw new IllegalArgumentException("지원하지 않는 입력 원본입니다.");
            }
            inputs.add(new Input(id,port.pipelineInputId(),port.inputName(),ref.source(),artifactId,ref.datasetId(),
                    ref.versionId(),ref.kind(),ref.labelVersionId(),now,now,actor,actor));
        }
        var images=request.inputs().get("images");
        var run=new Run(id,request.workspaceId(),name,images.datasetId(),images.versionId(),null,null,null,
                stage.stageVersionId(),null,"QUEUED",null,null,null,null,null,null,now,now,actor,actor,request.useGpu(),null,versionId);
        dao.insert(run);
        inputs.forEach(dao::insertInput);
        return run;
    }

    String modelNode(String versionId){
        return pipelines.outputs(versionId).stream().filter(o->"model".equals(o.outputName())).findFirst()
                .orElseThrow(()->new IllegalArgumentException("model 출력이 있는 학습 파이프라인이 필요합니다.")).sourceStageNodeId();
    }

    @Transactional(value="appTransactionManager", isolation=Isolation.REPEATABLE_READ)
    public Map<String,String> prepareInputs(Run run,String claim){
        var result=new LinkedHashMap<String,String>();
        for(var input:dao.inputs(run.runId())){
            String artifact=input.artifactId();
            if(artifact==null){
                require("dataset".equals(input.source()),"고정한 학습 입력을 찾을 수 없습니다.");
                artifact=datasetArtifacts.create(run.workspaceId(),input.datasetId(),input.versionId(),input.kind());
                var values=preparation.values(run.runId(),run.createdBy(),claim);
                values.put("port",input.pipelineInputId());values.put("artifact",artifact);
                if(dao.resolveInput(values)!=1)throw new IllegalStateException("입력 준비 소유권이 변경되었습니다.");
            }
            result.put(input.portName(),artifact);
        }
        return result;
    }

    @Transactional(value="appTransactionManager", isolation=Isolation.REPEATABLE_READ)
    public String claim(Run run) {
        var current=dao.lockRun(run.runId());
        return current==null?null:preparation.claim(current.runId(),current.createdBy(),current.status(),
                current.preparingInstanceId(),current.preparationId(),current.preparationDeadlineAt(),
                dao::claimPreparation,dao::failPreparation);
    }

    @Transactional(value="appTransactionManager", isolation=Isolation.REPEATABLE_READ)
    public String prepareImages(Run run, String claim) {
        var current=dao.run(run.runId());
        if(current.imageArtifactId()!=null)return current.imageArtifactId();
        var artifact=datasetArtifacts.create(run.workspaceId(),run.datasetId(),run.datasetVersionId(),"images");
        var values=preparation.values(run.runId(),run.createdBy(),claim);values.put("artifact",artifact);
        if(dao.setImage(values)!=1)throw new IllegalStateException("입력 준비 소유권이 변경되었습니다.");
        return artifact;
    }

    boolean compatible(String version){return stageDao.inputs(version).stream().map(p->p.inputName()).collect(java.util.stream.Collectors.toSet()).equals(Set.of("images","labels"))&&stageDao.outputs(version).stream().anyMatch(p->p.outputName().equals("model"));}
    void member(String workspace){if(!Boolean.TRUE.equals(stageDao.isMember(workspace,actor())))throw new AccessDeniedException("활성 워크스페이스 멤버십이 필요합니다.");}
    private static String actor(){return SecurityContextHolder.getContext().getAuthentication().getName();}
    private static OffsetDateTime now(){return OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);}
    private static void require(boolean value,String message){if(!value)throw new IllegalArgumentException(message);}
}
