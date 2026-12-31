package com.imageaiplatform.training.domain;

import com.imageaiplatform.artifact.domain.Provenance;
import java.time.OffsetDateTime;
import java.util.List;

/** 실행 ID로 연결한 실제 이력. 같은 정의를 여러 번 실행한 경우도 각각 보존한다. */
public record TrainingLineage(Pipeline pipeline, List<Stage> stages, List<Processor> processors,
                              List<Attempt> attempts, List<Port> ports, List<Provenance.Summary> artifacts) {
    public record Pipeline(String pipelineId, String name, String versionId, Integer versionNo,
                           String runId, String status, OffsetDateTime startedAt, OffsetDateTime finishedAt) {}
    public record Stage(String stageId, String name, String versionId, Integer versionNo, String nodeId, String label,
                        String runId, String status, OffsetDateTime startedAt, OffsetDateTime finishedAt) {}
    public record Processor(String stageRunId, String processorId, String name, String versionId, Integer versionNo,
                            String nodeId, String label, String runId, String status, Boolean useGpu) {}
    public record Attempt(String processorRunId, String attemptId, Integer attemptNumber, String status,
                          Integer exitCode, OffsetDateTime startedAt, OffsetDateTime finishedAt) {}
    public record Port(String ownerType, String ownerId, Boolean output, String portName, String artifactId) {}
}
