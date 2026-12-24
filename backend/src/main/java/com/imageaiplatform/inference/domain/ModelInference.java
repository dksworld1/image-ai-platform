package com.imageaiplatform.inference.domain;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.imageaiplatform.stage.domain.StageExecution;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

public final class ModelInference {
    private ModelInference() {}
    public record Request(String workspaceId, String name, String stageVersionId, Map<String,StageExecution.InputRef> inputs) {}
    public record Port(String name, String description, Boolean required) {}
    public record StageChoice(String stageId, String stageVersionId, String name, Integer versionNumber, List<Port> inputs) {}
    public record Run(String runId, String workspaceId, String name, String stageVersionId, String stageRunId,
            String status, @JsonIgnore String preparingInstanceId, @JsonIgnore String preparationId,
            @JsonIgnore OffsetDateTime preparationDeadlineAt, String error, OffsetDateTime startedAt, OffsetDateTime finishedAt,
            OffsetDateTime createdAt, OffsetDateTime updatedAt, String createdBy, String updatedBy) {}
    public record Input(String runId, String portName, String artifactId, String datasetId, String versionId,
            String kind, String displayName, @JsonIgnore String resolvedArtifactId,
            OffsetDateTime createdAt, OffsetDateTime updatedAt, String createdBy, String updatedBy) {
        public StageExecution.InputRef reference() { return new StageExecution.InputRef(artifactId, datasetId, versionId, kind); }
    }
    public record Item(Run run, String stageName, Integer stageVersionNumber) {}
    public record FileItem(String portName, String artifactId, String fileId, String name, Long sizeBytes) {}
    public record Detail(Item item, List<Input> inputs, StageExecution.Detail execution, List<FileItem> files) {}
}
