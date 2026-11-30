package com.imageaiplatform.stage.domain;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

/** 스테이지 정의의 관계형 저장 행입니다. */
public final class StageRows {
    private StageRows() {}
    public record StageRow(String stageId, String workspaceId, String name, String description, OffsetDateTime createdAt, OffsetDateTime updatedAt, String createdBy, String updatedBy) {}
    public record VersionRow(String stageVersionId, String stageId, Integer versionNo, String status, Long revision, BigDecimal viewportX, BigDecimal viewportY, BigDecimal viewportZoom, OffsetDateTime createdAt, OffsetDateTime updatedAt, String createdBy, String updatedBy) {}
    public record NodeRow(String processorNodeId, String stageVersionId, String clientKey, String processorVersionId, String label, BigDecimal positionX, BigDecimal positionY, String parametersJson, OffsetDateTime createdAt, OffsetDateTime updatedAt, String createdBy, String updatedBy) {}
    public record InputRow(String stageInputId, String stageVersionId, String inputName, String description, BigDecimal positionX, BigDecimal positionY, OffsetDateTime createdAt, OffsetDateTime updatedAt, String createdBy, String updatedBy) {}
    public record EdgeRow(String edgeId, String stageVersionId, String sourceProcessorNodeId, String sourceProcessorOutputId, String targetProcessorNodeId, String targetProcessorInputId, OffsetDateTime createdAt, OffsetDateTime updatedAt, String createdBy, String updatedBy) {}
    public record BindingRow(String bindingId, String stageInputId, String targetProcessorNodeId, String targetProcessorInputId, OffsetDateTime createdAt, OffsetDateTime updatedAt, String createdBy, String updatedBy) {}
    public record OutputRow(String stageOutputId, String stageVersionId, String outputName, String sourceProcessorNodeId, String sourceProcessorOutputId, BigDecimal positionX, BigDecimal positionY, OffsetDateTime createdAt, OffsetDateTime updatedAt, String createdBy, String updatedBy) {}
    public record ProcessorRow(String processorVersionId, String processorId, String workspaceId, String name, Integer versionNo, String parameterDefaultsJson) {}
    public record PortRow(String portId, String portName, Boolean required) {}
}
