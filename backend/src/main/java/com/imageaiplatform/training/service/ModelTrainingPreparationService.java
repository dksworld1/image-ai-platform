package com.imageaiplatform.training.service;

import com.imageaiplatform.dataset.service.LabelArtifactService;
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

    public ModelTrainingPreparationService(ModelTrainingDao dao,
            StageDao stageDao,
            StageService stages,
            ModelPreparation preparation,
            DatasetInputArtifactService datasetArtifacts,
            LabelArtifactService labelArtifacts) {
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
