package com.imageaiplatform.pipeline.domain;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

/** 파이프라인 정의의 관계형 저장 행입니다. */
public final class PipelineRows {
    private PipelineRows() {}
    public record PipelineRow(String pipelineId, String workspaceId, String name, String description, OffsetDateTime createdAt, OffsetDateTime updatedAt, String createdBy, String updatedBy) {}
    public record VersionRow(String pipelineVersionId, String pipelineId, Integer versionNo, String status, Long revision, BigDecimal viewportX, BigDecimal viewportY, BigDecimal viewportZoom, String description, OffsetDateTime createdAt, OffsetDateTime updatedAt, String createdBy, String updatedBy) {}
    public record NodeRow(String stageNodeId, String pipelineVersionId, String clientKey, String stageVersionId, String label, BigDecimal positionX, BigDecimal positionY, OffsetDateTime createdAt, OffsetDateTime updatedAt, String createdBy, String updatedBy) {}
    public record InputRow(String pipelineInputId, String pipelineVersionId, String inputName, String description, BigDecimal positionX, BigDecimal positionY, OffsetDateTime createdAt, OffsetDateTime updatedAt, String createdBy, String updatedBy) {}
    public record EdgeRow(String edgeId, String pipelineVersionId, String sourceStageNodeId, String sourceStageOutputId, String targetStageNodeId, String targetStageInputId, OffsetDateTime createdAt, OffsetDateTime updatedAt, String createdBy, String updatedBy) {}
    public record BindingRow(String bindingId, String pipelineInputId, String targetStageNodeId, String targetStageInputId, OffsetDateTime createdAt, OffsetDateTime updatedAt, String createdBy, String updatedBy) {}
    public record OutputRow(String pipelineOutputId, String pipelineVersionId, String outputName, String sourceStageNodeId, String sourceStageOutputId, BigDecimal positionX, BigDecimal positionY, OffsetDateTime createdAt, OffsetDateTime updatedAt, String createdBy, String updatedBy) {}
    public record StageRow(String stageVersionId, String stageId, String workspaceId, String name, Integer versionNo) {}
    public record PortRow(String portId, String portName, Boolean required) {}
}
