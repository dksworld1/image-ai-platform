package com.imageaiplatform.pipeline.domain;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

public final class PipelineExecution {
    private PipelineExecution() {}
    public record Request(Map<String,String> inputs, Boolean useGpu) {}
    public record Run(String pipelineRunId, String pipelineVersionId, String workspaceId, Boolean useGpu, @com.fasterxml.jackson.annotation.JsonIgnore String executionMode, String status,
            String error, OffsetDateTime startedAt, OffsetDateTime finishedAt, OffsetDateTime createdAt,
            OffsetDateTime updatedAt, String createdBy, String updatedBy) {}
    public record Input(String pipelineRunInputId, String pipelineRunId, String pipelineInputId,
            String artifactId, OffsetDateTime createdAt, OffsetDateTime updatedAt, String createdBy, String updatedBy) {}
    public record Output(String pipelineRunOutputId, String pipelineRunId, String pipelineOutputId,
            String artifactId, OffsetDateTime createdAt, OffsetDateTime updatedAt, String createdBy, String updatedBy) {}
    public record Stage(String stageNodeId, String runId, String status, String error) {}
    public record Detail(Run run, List<Input> inputs, List<Stage> stages, List<Output> outputs) {}
}
