package com.imageaiplatform.pipeline.domain;

import java.math.BigDecimal;
import java.util.List;
import com.imageaiplatform.pipeline.domain.PipelineRows.*;

/** 캔버스 라이브러리에 의존하지 않는 정의 계약입니다. */
public record PipelineDefinition(Integer schemaVersion, Long expectedRevision, String versionDescription, Viewport viewport,
        List<Input> inputs, List<StageNode> stageNodes, List<Edge> stageEdges,
        List<Binding> inputBindings, List<Output> outputs) {
    public record Position(BigDecimal x, BigDecimal y) {}
    public record Viewport(BigDecimal x, BigDecimal y, BigDecimal zoom) {}
    public record Input(String key, String name, String description, Position position) {}
    public record StageNode(String key, String stageVersionId, String label, Position position) {}
    public record Edge(String sourceStageNodeKey, String sourcePort, String targetStageNodeKey, String targetPort) {}
    public record Binding(String inputKey, String targetStageNodeKey, String targetPort) {}
    public record Output(String name, String sourceStageNodeKey, String sourcePort, Position position) {}
    public record Stage(String stageVersionId, String stageId, String name, Integer versionNo,
            List<PortRow> inputs, List<PortRow> outputs) {}
    public record Detail(PipelineRow pipeline, VersionRow version, List<VersionRow> versions, Boolean canManage,
            PipelineDefinition definition) {}
}
