package com.imageaiplatform.stage.dao;
import com.imageaiplatform.stage.domain.StageRows.*;
import java.util.List;
import java.time.OffsetDateTime;

public interface StageDao {
    StageRow stage(String id);
    StageRow lockStage(String id);
    List<StageRow> list(String id);
    List<VersionRow> versions(String id);
    VersionRow version(String id);
    VersionRow lockVersion(String id);
    List<NodeRow> nodes(String id);
    List<InputRow> inputs(String id);
    List<EdgeRow> edges(String id);
    List<OutputRow> outputs(String id);
    List<BindingRow> bindings(String id);
    List<ProcessorRow> processors(String id);
    List<PortRow> processorInputs(String id);
    List<PortRow> processorOutputs(String id);
    void insertStageRow(StageRow row);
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
    void touchStage(String stageId, OffsetDateTime now, String actor);
}
