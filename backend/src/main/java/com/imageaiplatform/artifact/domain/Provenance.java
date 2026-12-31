package com.imageaiplatform.artifact.domain;

import java.time.OffsetDateTime;
import java.util.List;

public final class Provenance {
    private Provenance() {}

    public record Filter(String workspaceId, String q, String originType, String dataType, String schemaName,
            String creator, OffsetDateTime from, OffsetDateTime until, Boolean finalOnly, List<String> ids, String cursor, Integer limit) {}
    public record Summary(String artifactId, String dataType, String description, String schemaName, String schemaVersion,
            OffsetDateTime createdAt, String creator, String originType, String recordedVia,
            String datasetId, String datasetVersionId, String datasetName, Integer datasetVersionNo, String datasetKind,
            String labelVersionId, String labelName, Integer labelVersionNo,
            String trainingId, String trainingName, String inferenceId, String inferenceName,
            OffsetDateTime submittedAt, OffsetDateTime finishedAt, String pipelineRunId, String pipelineName,
            Integer pipelineVersion, String stageRunId, String stageName, Integer stageVersion,
            String processorName, String processorVersionId, String attemptId, String outputPort, String finalPorts,
            String pipelineId, String stageId, String processorId, String processorRunId, String fileName) {}
    public record Link(String edgeId, String artifactId, String dataType, String inputPort, String outputPort,
            String attemptId, String status, String processorName, String stageName, String pipelineRunId,
            String pipelineName, String trainingId, String trainingName, String inferenceId, String inferenceName,
            OffsetDateTime startedAt) {}
    public record FileInfo(String fileId, String name, Long sizeBytes, String algorithm, String checksum) {}
    public record Stats(Long fileCount, Long sizeBytes) {}
    public record Page(List<Summary> items, String nextCursor) {}
    public record Detail(Summary artifact, Stats files, List<Link> links, String nextCursor, List<FileInfo> fileItems, String nextFileCursor) {}
}
