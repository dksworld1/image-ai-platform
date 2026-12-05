package com.imageaiplatform.stage.dao;

import com.imageaiplatform.stage.domain.ProcessorManifest.Registration;
import com.imageaiplatform.stage.domain.ProcessorManifest.PortRegistration;

public interface ProcessorManifestDao {
    String lockWorkspace(String workspaceId);
    String family(String workspaceId,String familyId);
    Boolean moduleExists(String workspaceId,String moduleId);
    Boolean versionExists(String processorId,String moduleVersion);
    Integer nextVersion(String processorId);
    void insertProcessor(Registration value);
    void updateProcessor(Registration value);
    void insertVersion(Registration value,String defaultsJson);
    void insertInput(PortRegistration value);
    void insertOutput(PortRegistration value);
}
