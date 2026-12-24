package com.imageaiplatform.stage.service;

import com.imageaiplatform.auth.service.AuthorizationService;
import com.imageaiplatform.dataset.dao.DatasetDao;
import com.imageaiplatform.dataset.dao.DatasetVersionDao;
import com.imageaiplatform.stage.dao.StageDao;
import java.util.Set;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.stereotype.Service;

@Service
public class ProcessorAccessService {
    private static final Set<String> EXECUTION_PERMISSIONS = Set.of(
            "stage:execution:run", "stage:execution:read", "stage:definition:read",
            "pipeline:artifact:read", "pipeline:artifact:create", "pipeline:artifact:update");

    private final AuthorizationService authorization;
    private final StageDao stages;
    private final DatasetDao datasets;
    private final DatasetVersionDao versions;

    public ProcessorAccessService(AuthorizationService authorization, StageDao stages,
            DatasetDao datasets, DatasetVersionDao versions) {
        this.authorization = authorization;
        this.stages = stages;
        this.datasets = datasets;
        this.versions = versions;
    }

    public void check(String actor, String workspaceId) {
        if (!permissions(actor).containsAll(EXECUTION_PERMISSIONS)) {
            throw new AccessDeniedException("프로세서 실행에 필요한 권한이 없습니다.");
        }
        checkMembership(actor, workspaceId);
    }

    public void checkDataset(String actor, String workspaceId, String datasetId, String versionId) {
        if (datasetId == null || versionId == null || !permissions(actor).contains("dataset:version:read")) {
            throw new AccessDeniedException("데이터셋 버전을 조회할 권한이 없습니다.");
        }
        var dataset = datasets.findVisibleById(datasetId, actor);
        if (dataset == null || !workspaceId.equals(dataset.workspaceId()) || versions.find(datasetId, versionId) == null) {
            throw new AccessDeniedException("같은 공간의 이용 가능한 데이터셋 버전만 사용할 수 있습니다.");
        }
    }

    public void checkRead(String actor, String workspaceId) {
        if (!permissions(actor).contains("stage:execution:read")) {
            throw new AccessDeniedException("실행을 조회할 권한이 없습니다.");
        }
        checkMembership(actor, workspaceId);
    }

    private Set<String> permissions(String actor) {
        try {
            return authorization.effectivePermissions(actor);
        } catch (BadCredentialsException failure) {
            throw new AccessDeniedException("활성 계정이 필요합니다.", failure);
        }
    }

    private void checkMembership(String actor, String workspaceId) {
        if (!Boolean.TRUE.equals(stages.isMember(workspaceId, actor))) {
            throw new AccessDeniedException("활성 공간 멤버십이 필요합니다.");
        }
    }
}
