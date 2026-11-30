package com.imageaiplatform.stage.domain;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import com.imageaiplatform.stage.domain.StageRows.*;

/** 캔버스 라이브러리에 의존하지 않는 정의 계약입니다. */
public record StageDefinition(Integer schemaVersion, Long expectedRevision, Viewport viewport,
        List<Input> inputs, List<ProcessorNode> processorNodes, List<Edge> processorEdges,
        List<Binding> inputBindings, List<Output> outputs) {
    public record Position(BigDecimal x, BigDecimal y) {}
    public record Viewport(BigDecimal x, BigDecimal y, BigDecimal zoom) {}
    public record Input(String key, String name, String description, Position position) {}
    public record ProcessorNode(String key, String processorVersionId, String label, Position position, Map<String,Object> parameters) {}
    public record Edge(String sourceProcessorNodeKey, String sourcePort, String targetProcessorNodeKey, String targetPort) {}
    public record Binding(String inputKey, String targetProcessorNodeKey, String targetPort) {}
    public record Output(String name, String sourceProcessorNodeKey, String sourcePort, Position position) {}
    public record Processor(String processorVersionId, String processorId, String name, Integer versionNo,
            Map<String,Object> parameterDefaults, List<PortRow> inputs, List<PortRow> outputs) {}
    public record Detail(StageRow stage, VersionRow version, List<VersionRow> versions, Boolean canManage,
            StageDefinition definition) {}
}
