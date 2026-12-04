package com.imageaiplatform.stage.domain;
import java.time.OffsetDateTime;

public final class StageExecutionRows {
    private StageExecutionRows() {}
    public record RunRow(String runId, String stageVersionId, String workspaceId, String status, String error, OffsetDateTime startedAt, OffsetDateTime finishedAt, OffsetDateTime createdAt, OffsetDateTime updatedAt, String createdBy, String updatedBy) {}
    public record ProcessorRunRow(String processorRunId, String runId, String processorNodeId, String processorVersionId, String status, String parametersJson, OffsetDateTime createdAt, OffsetDateTime updatedAt, String createdBy, String updatedBy) {}
    public record AttemptRow(String attemptId, String processorRunId, Integer attemptNumber, String status, Integer exitCode, String stdoutText, String stderrText, String error, OffsetDateTime startedAt, OffsetDateTime finishedAt, OffsetDateTime createdAt, OffsetDateTime updatedAt, String createdBy, String updatedBy) {}
    public record InputRow(String runInputId, String runId, String stageInputId, String artifactId, String datasetId, String datasetVersionId, OffsetDateTime createdAt, OffsetDateTime updatedAt, String createdBy, String updatedBy) {}
    public record AttemptInputRow(String attemptInputId, String attemptId, String processorInputId, String artifactId, OffsetDateTime createdAt, OffsetDateTime updatedAt, String createdBy, String updatedBy) {}
    public record AttemptOutputRow(String attemptOutputId, String attemptId, String processorOutputId, String artifactId, OffsetDateTime createdAt, OffsetDateTime updatedAt, String createdBy, String updatedBy) {}
    public record OutputRow(String runOutputId, String runId, String stageOutputId, String artifactId, OffsetDateTime createdAt, OffsetDateTime updatedAt, String createdBy, String updatedBy) {}
    public record PluginRow(String processorVersionId, String executionType, String codeRef, String entryPoint, String runtimeRef, String contractVersion, String parameterDefaultsJson) {}
}
