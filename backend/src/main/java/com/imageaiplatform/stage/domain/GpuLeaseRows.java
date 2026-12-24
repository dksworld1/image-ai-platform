package com.imageaiplatform.stage.domain;

import java.time.OffsetDateTime;

public final class GpuLeaseRows {
    private GpuLeaseRows() {}

    public record Input(String portId, Boolean required, String sourceNodeId, String sourceStatus,
            String artifactId, String availableId) {}

    public record Claim(String processorRunId, String instanceId, OffsetDateTime now,
            OffsetDateTime deadline, String actor) {}

    public record Transition(Lease lease, String processorRunId, OffsetDateTime now, OffsetDateTime deadline,
            String actor, String groupId, String reason, String attemptStatus, String processorStatus) {
        public String error() {
            return switch (reason) {
                case "INPUT_ACCESS_DENIED", "INPUT_NOT_FOUND", "INPUT_IO_ERROR" -> "입력 파일에 접근할 권한이 없습니다.";
                case "INPUT_CORRUPT" -> "입력 파일이 손상되었습니다.";
                default -> reason;
            };
        }
    }

    public record JavaInstance(String instanceId, String hostId, String bootId, String pidNamespace,
            Long pid, OffsetDateTime processStartedAt, OffsetDateTime createdAt, OffsetDateTime updatedAt,
            String createdBy, String updatedBy) {}

    public record Device(String gpuUuid, String gpuName, Long totalMib, String status,
            OffsetDateTime createdAt, OffsetDateTime updatedAt, String createdBy, String updatedBy) {}

    public record Lease(String leaseId, String hostId, String gpuUuid, String attemptId, String ownerInstanceId,
            Long reservedMib, String state, Long rowVersion, OffsetDateTime startingAt,
            OffsetDateTime reservationDeadlineAt, OffsetDateTime preparationDeadlineAt,
            OffsetDateTime releasedAt, String reason, OffsetDateTime createdAt, OffsetDateTime updatedAt,
            String createdBy, String updatedBy) {}
}
