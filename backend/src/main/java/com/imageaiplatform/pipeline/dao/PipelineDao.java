package com.imageaiplatform.pipeline.dao;
import com.imageaiplatform.pipeline.domain.PipelineRows.*;
import java.util.List;
import java.time.OffsetDateTime;

public interface PipelineDao {
    PipelineRow pipeline(String id);
    PipelineRow lockPipeline(String id);
    List<PipelineRow> list(String id);
    List<VersionRow> versions(String id);
    VersionRow version(String id);
    VersionRow lockVersion(String id);
    List<NodeRow> nodes(String id);
    List<InputRow> inputs(String id);
    List<EdgeRow> edges(String id);
    List<OutputRow> outputs(String id);
    List<BindingRow> bindings(String id);
    List<StageRow> stages(String id);
    List<PortRow> stageInputs(String id);
    List<PortRow> stageOutputs(String id);
    void insertPipelineRow(PipelineRow row);
    void insertVersionRow(VersionRow row);
    void insertNodeRow(NodeRow row);
    void insertInputRow(InputRow row);
    void insertEdgeRow(EdgeRow row);
    void insertBindingRow(BindingRow row);
    void insertOutputRow(OutputRow row);
    void deleteNodeRow(String id);
    void deleteInputRow(String id);
    void deleteEdgeRow(String id);
    void deleteBindingRow(String id);
    void deleteOutputRow(String id);
    Boolean isMember(String workspaceId, String actor);
    Boolean isManager(String workspaceId, String actor);
    void updateVersion(VersionRow row);
    void touchPipeline(String pipelineId, OffsetDateTime now, String actor);
}
