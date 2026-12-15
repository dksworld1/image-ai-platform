package com.imageaiplatform.training.service;

import com.imageaiplatform.training.dao.ModelTrainingDao;
import com.imageaiplatform.training.domain.ModelCatalog.*;
import com.imageaiplatform.stage.dao.StageDao;
import com.imageaiplatform.artifact.service.ArtifactService;
import com.imageaiplatform.artifact.service.ArtifactJsonService;
import java.util.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

@Service
public class ModelCatalogService {
    private final ModelTrainingDao dao;private final StageDao spaces;private final ArtifactService artifacts;private final ArtifactJsonService json;
    public ModelCatalogService(ModelTrainingDao dao,StageDao spaces,ArtifactService artifacts,ArtifactJsonService json) {
        this.dao=dao;this.spaces=spaces;this.artifacts=artifacts;this.json=json;
    }
    @PreAuthorize("@authorizationService.hasPermission('model:training:read') or @authorizationService.hasPermission('model:inference:run')")
    public List<Choice> list(String workspaceId) {
        if(!Boolean.TRUE.equals(spaces.isMember(workspaceId,SecurityContextHolder.getContext().getAuthentication().getName()))) throw new AccessDeniedException("활성 워크스페이스 멤버십이 필요합니다.");
        artifacts.artifacts(workspaceId);return dao.models(workspaceId);
    }
    @SuppressWarnings("unchecked")
    @PreAuthorize("@authorizationService.hasPermission('model:training:read') or @authorizationService.hasPermission('model:inference:run')")
    public Detail detail(String artifactId) {
        var artifact=artifacts.artifact(artifactId);
        var choice=dao.models(artifact.workspaceId()).stream().filter(m->m.artifactId().equals(artifactId)).findFirst().orElseThrow(()->new NoSuchElementException("학습 결과 모델이 없습니다."));
        Map<String,Object> stored=json.read(artifactId,"model.json",Map.class);
        var metadata=new LinkedHashMap<String,Object>();
        if(stored!=null) for(var key:List.of("schemaVersion","format","algorithm","classes","preprocessing","metrics")) if(stored.containsKey(key)) metadata.put(key,stored.get(key));
        return new Detail(choice,metadata);
    }
}
