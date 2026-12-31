package com.imageaiplatform.artifact.dao;

import com.imageaiplatform.artifact.domain.Artifact;
import com.imageaiplatform.artifact.domain.ArtifactFile;
import java.util.List;
import java.util.Map;
import com.imageaiplatform.artifact.domain.Provenance.*;

public interface ArtifactDao {
    void recordOutput(String id, String outputId, String actor);
    void recordSnapshot(String id, String dataset, String version, String kind, String label, String actor);
    List<Summary> summaries(Map<String,Object> params);
    List<Link> links(Map<String,Object> params);
    List<FileInfo> fileItems(Map<String,Object> params);
    Stats stats(String id);
    void insertArtifact(Artifact value);
    Artifact artifact(String id);
    Artifact lockArtifact(String id);
    List<Artifact> artifacts(String workspaceId);
    void insertFile(ArtifactFile value);
    List<ArtifactFile> files(String id);
    ArtifactFile file(String artifactId, String fileId);
    void artifactStatus(String id, String status, String actor);
}
