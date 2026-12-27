package com.imageaiplatform.stage.domain;
import com.fasterxml.jackson.annotation.JsonIgnore;
import java.time.OffsetDateTime;

public final class StageExecutionRows {
    private StageExecutionRows() {}
    public record RecoveryRun(String runId, String ownerInstanceId) {}
    public record ActiveGpu(String runId, String processorRunId, String attemptId, String leaseId) {}
    public record RunRow(String runId, String stageVersionId, String workspaceId, String status, String error, OffsetDateTime startedAt, OffsetDateTime finishedAt, OffsetDateTime createdAt, OffsetDateTime updatedAt, String createdBy, String updatedBy, @JsonIgnore String executionMode) {}
    public record ProcessorRunRow(String processorRunId, String runId, String processorNodeId, String processorVersionId,
            String status, String parametersJson, @JsonIgnore String waitingInstanceId, @JsonIgnore OffsetDateTime waitingDeadlineAt,
            OffsetDateTime createdAt, OffsetDateTime updatedAt, String createdBy, String updatedBy, Boolean useGpu) {}
    public record AttemptRow(String attemptId, String processorRunId, Integer attemptNumber, String status, Integer exitCode,
            String stdoutText, String stderrText, String error, OffsetDateTime startedAt, OffsetDateTime finishedAt,
            @JsonIgnore GpuAttemptRow gpu, OffsetDateTime createdAt, OffsetDateTime updatedAt, String createdBy, String updatedBy) {}
    public record GpuAttemptRow(String hostId, String ownerInstanceId, OffsetDateTime preparedAt,
            String executionOs, String executionGroupType, String executionGroupId, Long processId, OffsetDateTime processStartedAt,
            OffsetDateTime executionDeadlineAt, OffsetDateTime terminationRequestedAt, OffsetDateTime executionFinishedAt,
            String workRootKey, String workRelativePath, @JsonIgnore String monitorExecutable) {}
    public record InputRow(String runInputId, String runId, String stageInputId, String artifactId, String datasetId, String datasetVersionId, OffsetDateTime createdAt, OffsetDateTime updatedAt, String createdBy, String updatedBy) {}
    public record AttemptInputRow(String attemptInputId, String attemptId, String processorInputId, String artifactId, OffsetDateTime createdAt, OffsetDateTime updatedAt, String createdBy, String updatedBy) {}
    public record AttemptOutputRow(String attemptOutputId, String attemptId, String processorOutputId, String artifactId, OffsetDateTime createdAt, OffsetDateTime updatedAt, String createdBy, String updatedBy) {}
    public record OutputRow(String runOutputId, String runId, String stageOutputId, String artifactId, OffsetDateTime createdAt, OffsetDateTime updatedAt, String createdBy, String updatedBy) {}
    public record PluginRow(String processorVersionId, String executionType, String codeRef, String entryPoint, String runtimeRef, String contractVersion, String parameterDefaultsJson, Boolean gpuRequired) {}
}
