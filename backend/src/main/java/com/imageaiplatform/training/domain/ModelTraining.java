package com.imageaiplatform.training.domain;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.imageaiplatform.stage.domain.StageExecution;
import java.time.OffsetDateTime;
import java.util.List;

public final class ModelTraining {
    private ModelTraining() {}
    public record Request(String workspaceId,String name,String datasetId,String datasetVersionId,String labelVersionId,String stageVersionId,Boolean useGpu,
            String pipelineVersionId,java.util.Map<String,InputRef> inputs) {}
    public record InputRef(String source,String artifactId,String datasetId,String versionId,String kind,String labelVersionId) {}
    public record Input(String runId,String pipelineInputId,String portName,String source,String artifactId,String datasetId,
            String versionId,String kind,String labelVersionId,OffsetDateTime createdAt,OffsetDateTime updatedAt,String createdBy,String updatedBy) {}
    public record Run(String runId,String workspaceId,String name,String datasetId,String datasetVersionId,String labelVersionId,
            String labelArtifactId,@JsonIgnore String imageArtifactId,String stageVersionId,String stageRunId,String status,
            @JsonIgnore String preparingInstanceId,@JsonIgnore String preparationId,@JsonIgnore OffsetDateTime preparationDeadlineAt,
            String error,OffsetDateTime startedAt,OffsetDateTime finishedAt,
            OffsetDateTime createdAt,OffsetDateTime updatedAt,String createdBy,String updatedBy,Boolean useGpu,String pipelineRunId,String pipelineVersionId) {}
    public record Item(Run run,String datasetName,Integer datasetVersionNumber,String labelName,Integer labelVersionNumber,
            String stageName,Integer stageVersionNumber,String pipelineName,Integer pipelineVersionNumber) {}
    public record StageChoice(String stageId,String stageVersionId,String name,Integer versionNumber) {}
    public record Output(String portName,String artifactId) {}
    public record FileItem(String portName,String artifactId,String fileId,String name,Long sizeBytes) {}
    public record Detail(Item item,StageExecution.Detail execution,List<FileItem> files,List<Input> inputs) {
        @com.fasterxml.jackson.annotation.JsonProperty("inputArtifacts")
        public java.util.Map<String,String> inputArtifacts() {
            var result=new java.util.LinkedHashMap<String,String>();
            var run=item.run();
            if(run.pipelineRunId()==null && run.stageRunId()==null)return result;
            if(run.pipelineVersionId()==null) {
                if(run.imageArtifactId()!=null)result.put("images",run.imageArtifactId());
                if(run.labelArtifactId()!=null)result.put("labels",run.labelArtifactId());
            }
            for(var input:inputs)if(input.artifactId()!=null)result.put(input.portName(),input.artifactId());
            return result;
        }
    }
}
