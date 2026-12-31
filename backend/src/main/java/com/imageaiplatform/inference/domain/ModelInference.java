package com.imageaiplatform.inference.domain;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.imageaiplatform.stage.domain.StageExecution;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

public final class ModelInference {
    private ModelInference() {}
    public record Request(String workspaceId, String name, String stageVersionId, Map<String,StageExecution.InputRef> inputs, String pipelineVersionId, Boolean useGpu) {}
    public record Port(String name, String description, Boolean required) {}
    public record StageChoice(String stageId, String stageVersionId, String name, Integer versionNumber, List<Port> inputs) {}
    public record Run(String runId, String workspaceId, String name, String stageVersionId, String stageRunId,
            String status, @JsonIgnore String preparingInstanceId, @JsonIgnore String preparationId,
            @JsonIgnore OffsetDateTime preparationDeadlineAt, String error, OffsetDateTime startedAt, OffsetDateTime finishedAt,
            OffsetDateTime createdAt, OffsetDateTime updatedAt, String createdBy, String updatedBy,
            String pipelineVersionId, String pipelineRunId, Boolean useGpu) {}
    public record Input(String runId, String portName, String artifactId, String datasetId, String versionId,
            String kind, String displayName, @JsonIgnore String resolvedArtifactId,
            OffsetDateTime createdAt, OffsetDateTime updatedAt, String createdBy, String updatedBy) {
        public StageExecution.InputRef reference() { return new StageExecution.InputRef(artifactId, datasetId, versionId, kind); }
    }
    public record Item(Run run, String stageName, Integer stageVersionNumber, String pipelineName, Integer pipelineVersionNumber) {}
    public record FileItem(String portName, String artifactId, String fileId, String name, Long sizeBytes) {}
    public record Detail(Item item, List<Input> inputs, StageExecution.Detail execution, List<FileItem> files) {
        @com.fasterxml.jackson.annotation.JsonProperty("inputArtifacts")
        public Map<String,String> inputArtifacts() {
            var result=new java.util.LinkedHashMap<String,String>();
            if(item.run().pipelineRunId()!=null || item.run().stageRunId()!=null)
                for(var input:inputs)if(input.resolvedArtifactId()!=null)result.put(input.portName(),input.resolvedArtifactId());
            return result;
        }
    }
}
