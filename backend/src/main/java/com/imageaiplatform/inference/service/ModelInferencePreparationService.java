package com.imageaiplatform.inference.service;

import com.imageaiplatform.artifact.service.ArtifactService;
import com.imageaiplatform.dataset.service.DatasetVersionService;
import com.imageaiplatform.dataset.service.LabelArtifactService;
import com.imageaiplatform.inference.dao.ModelInferenceDao;
import com.imageaiplatform.inference.domain.ModelInference.*;
import com.imageaiplatform.stage.dao.StageDao;
import com.imageaiplatform.pipeline.dao.PipelineDao;
import com.imageaiplatform.stage.domain.StageDefinition;
import com.imageaiplatform.stage.domain.StageExecution;
import com.imageaiplatform.stage.service.DatasetInputArtifactService;
import com.imageaiplatform.stage.service.ModelPreparation;
import com.imageaiplatform.stage.service.StageService;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ModelInferencePreparationService {
    private final ModelInferenceDao dao;
    private final PipelineDao pipelines;
    private final StageDao stageDao;
    private final StageService stages;
    private final ModelPreparation preparation;
    private final DatasetInputArtifactService datasetArtifacts;
    private final LabelArtifactService labelArtifacts;
    private final ArtifactService artifacts;
    private final DatasetVersionService datasets;

    public ModelInferencePreparationService(ModelInferenceDao dao,
            PipelineDao pipelines,
            StageDao stageDao,
            StageService stages,
            ModelPreparation preparation,
            DatasetInputArtifactService datasetArtifacts,
            LabelArtifactService labelArtifacts,
            ArtifactService artifacts,
            DatasetVersionService datasets) {
        this.dao = dao;
        this.pipelines = pipelines;
        this.stageDao = stageDao;
        this.stages = stages;
        this.preparation = preparation;
        this.datasetArtifacts = datasetArtifacts;
        this.labelArtifacts = labelArtifacts;
        this.artifacts = artifacts;
        this.datasets = datasets;
    }

    @Transactional(value="appTransactionManager", isolation=Isolation.REPEATABLE_READ)
    public Run accept(Request request, String actor, String name) {
        member(request.workspaceId());
        String stageVersionId;
        List<Port> ports;
        if(request.pipelineVersionId()!=null) {
            String id=request.pipelineVersionId();
            var version=pipelines.version(id);
            require(version!=null && "PUBLISHED".equals(version.status()),"공개된 추론 파이프라인 버전을 선택해 주세요.");
            if(!request.workspaceId().equals(pipelines.pipeline(version.pipelineId()).workspaceId()))
                throw new AccessDeniedException("같은 공간의 파이프라인만 실행할 수 있습니다.");
            ports=pipelines.inputs(id).stream().map(p->new Port(p.inputName(),null,true)).toList();
            require(ports.stream().map(Port::name).collect(Collectors.toSet()).containsAll(Set.of("images","model")),
                    "images와 model 입력이 필요합니다.");
            var node=predictionNode(id);
            stageVersionId=pipelines.nodes(id).stream().filter(n->node.equals(n.stageNodeId())).findFirst().orElseThrow().stageVersionId();
        } else {
            var version=stageDao.version(request.stageVersionId());
            require(version!=null&&"PUBLISHED".equals(version.status()),"공개된 스테이지 버전을 선택해 주세요.");
            var stage=stages.get(version.stageId(),version.stageVersionId());
            if(!stage.stage().workspaceId().equals(request.workspaceId())) throw new AccessDeniedException("같은 공간의 스테이지를 선택해 주세요.");
            ports=ports(stage.definition());
            stageVersionId=version.stageVersionId();
        }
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
        var value=new Run(id,request.workspaceId(),name,stageVersionId,null,"QUEUED",
                null,null,null, null,null,null, time,time,actor,actor,request.pipelineVersionId(),null,request.useGpu());
        dao.insert(value);inputs.forEach(dao::insertInput);return value;
    }

    @Transactional(value="appTransactionManager", isolation=Isolation.REPEATABLE_READ)
    public String claim(Run run) {
        var current=dao.lockRun(run.runId());
        return current==null?null:preparation.claim(current.runId(),current.createdBy(),current.status(),
                current.preparingInstanceId(),current.preparationId(),current.preparationDeadlineAt(),
                dao::claimPreparation,dao::failPreparation);
    }

    @Transactional(value="appTransactionManager", isolation=Isolation.REPEATABLE_READ)
    public void resolve(Run run, Input input, String claim) {
        String artifact=input.artifactId()!=null?input.artifactId():
                datasetArtifacts.create(run.workspaceId(),input.datasetId(),input.versionId(),input.kind());
        // 입력 행 갱신과 재선점이 같은 요청 행 잠금으로 직렬화되도록 한다.
        dao.lockRun(run.runId());
        var values=preparation.values(run.runId(),run.createdBy(),claim);
        values.put("port",input.portName());values.put("artifact",artifact);
        if(dao.resolveInput(values)!=1)throw new IllegalStateException("입력 준비 소유권이 변경되었습니다.");
    }

    String predictionNode(String versionId) {
        return pipelines.outputs(versionId).stream().filter(o->"predictions".equals(o.outputName())).findFirst()
                .orElseThrow(()->new IllegalArgumentException("predictions 출력이 필요합니다.")).sourceStageNodeId();
    }

    // 연결된 프로세서 포트 중 한 곳이라도 필수이면 외부 입력을 반드시 공급합니다.
    List<Port> ports(StageDefinition definition) {
        var required=new HashSet<String>();
        for(var binding:definition.inputBindings()) {
            var node=definition.processorNodes().stream().filter(n->n.key().equals(binding.targetProcessorNodeKey())).findFirst().orElseThrow();
            if(stageDao.processorInputs(node.processorVersionId()).stream().anyMatch(p->p.portName().equals(binding.targetPort())&&Boolean.TRUE.equals(p.required()))) required.add(binding.inputKey());
        }
        return definition.inputs().stream().map(p->new Port(p.name(),p.description(),required.contains(p.key()))).toList();
    }

    private String validateInput(String workspaceId,StageExecution.InputRef ref) {
        if(ref.artifactId()!=null) {
            require(ref.datasetId()==null&&ref.versionId()==null&&ref.kind()==null,"아티팩트와 데이터셋을 동시에 지정할 수 없습니다.");
            var value=artifacts.artifact(ref.artifactId());
            if(!workspaceId.equals(value.workspaceId())) throw new AccessDeniedException("같은 공간의 아티팩트를 선택해 주세요.");
            require("AVAILABLE".equals(value.status()),"이용 가능한 아티팩트만 입력할 수 있습니다.");
            return value.dataType()+" · "+value.artifactId();
        }
        require(ref.datasetId()!=null&&ref.versionId()!=null&&List.of("images","files","both").contains(ref.kind()==null?"":ref.kind()),"데이터셋·고정 버전·입력 종류(images/files/both)를 지정해 주세요.");
        var dataset=datasets.targets().stream().filter(d->d.datasetId().equals(ref.datasetId())&&workspaceId.equals(d.workspaceId())).findFirst().orElseThrow(()->new AccessDeniedException("같은 공간의 데이터셋을 선택해 주세요."));
        var version=datasets.list(ref.datasetId()).stream().filter(v->v.versionId().equals(ref.versionId())).findFirst().orElseThrow(()->new NoSuchElementException("데이터셋 버전이 없습니다."));
        var kinds=datasets.entries(ref.datasetId(),ref.versionId()).stream().map(e->e.kind()).collect(Collectors.toSet());
        require("both".equals(ref.kind())?kinds.containsAll(Set.of("images","files")):kinds.contains(ref.kind()),"선택한 종류의 파일이 없는 버전입니다.");
        return dataset.name()+" · v"+version.versionNumber()+" · "+("images".equals(ref.kind())?"이미지":"both".equals(ref.kind())?"이미지와 파일":"파일");
    }

    void member(String workspaceId) { if(!Boolean.TRUE.equals(stageDao.isMember(workspaceId,actor()))) throw new AccessDeniedException("활성 워크스페이스 멤버십이 필요합니다."); }
    private static String actor() { return SecurityContextHolder.getContext().getAuthentication().getName(); }
    private static OffsetDateTime now() { return OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS); }
    private static void require(boolean valid,String message) { if(!valid) throw new IllegalArgumentException(message); }
}
