package com.imageaiplatform.stage.dao.impl;
import com.imageaiplatform.stage.dao.StageDao;
import com.imageaiplatform.stage.domain.StageRows.*;
import java.util.List;
import java.time.OffsetDateTime;
import java.util.Map;
import org.apache.ibatis.session.SqlSession;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Repository;

@Repository
public class MyBatisStageDao implements StageDao {
    private final SqlSession session;
    public MyBatisStageDao(@Qualifier("appSqlSessionTemplate") SqlSession session) { this.session = session; }
    @Override public StageRow stage(String id) { return session.selectOne("stageDefinition.stage", id); }
    @Override public StageRow lockStage(String id) { return session.selectOne("stageDefinition.lockStage", id); }
    @Override public List<StageRow> list(String id) { return session.selectList("stageDefinition.list", id); }
    @Override public List<VersionRow> versions(String id) { return session.selectList("stageDefinition.versions", id); }
    @Override public VersionRow version(String id) { return session.selectOne("stageDefinition.version", id); }
    @Override public VersionRow lockVersion(String id) { return session.selectOne("stageDefinition.lockVersion", id); }
    @Override public List<NodeRow> nodes(String id) { return session.selectList("stageDefinition.nodes", id); }
    @Override public List<InputRow> inputs(String id) { return session.selectList("stageDefinition.inputs", id); }
    @Override public List<EdgeRow> edges(String id) { return session.selectList("stageDefinition.edges", id); }
    @Override public List<OutputRow> outputs(String id) { return session.selectList("stageDefinition.outputs", id); }
    @Override public List<BindingRow> bindings(String id) { return session.selectList("stageDefinition.bindings", id); }
    @Override public List<ProcessorRow> processors(String id) { return session.selectList("stageDefinition.processors", id); }
    @Override public List<PortRow> processorInputs(String id) { return session.selectList("stageDefinition.processorInputs", id); }
    @Override public List<PortRow> processorOutputs(String id) { return session.selectList("stageDefinition.processorOutputs", id); }
    @Override public void insertStageRow(StageRow row) { session.insert("stageDefinition.insertStageRow", row); }
    @Override public void insertVersionRow(VersionRow row) { session.insert("stageDefinition.insertVersionRow", row); }
    @Override public void insertNodeRow(NodeRow row) { session.insert("stageDefinition.insertNodeRow", row); }
    @Override public void insertInputRow(InputRow row) { session.insert("stageDefinition.insertInputRow", row); }
    @Override public void insertEdgeRow(EdgeRow row) { session.insert("stageDefinition.insertEdgeRow", row); }
    @Override public void insertBindingRow(BindingRow row) { session.insert("stageDefinition.insertBindingRow", row); }
    @Override public void insertOutputRow(OutputRow row) { session.insert("stageDefinition.insertOutputRow", row); }
    @Override public void deleteNodeRow(String id) { session.delete("stageDefinition.deleteNodeRow", id); }
    @Override public void deleteInputRow(String id) { session.delete("stageDefinition.deleteInputRow", id); }
    @Override public void deleteEdgeRow(String id) { session.delete("stageDefinition.deleteEdgeRow", id); }
    @Override public void deleteBindingRow(String id) { session.delete("stageDefinition.deleteBindingRow", id); }
    @Override public void deleteOutputRow(String id) { session.delete("stageDefinition.deleteOutputRow", id); }
    @Override public Boolean isMember(String workspaceId, String actor) { return session.selectOne("stageDefinition.isMember", Map.of("workspaceId", workspaceId, "actor", actor)); }
    @Override public Boolean isManager(String workspaceId, String actor) { return session.selectOne("stageDefinition.isManager", Map.of("workspaceId", workspaceId, "actor", actor)); }
    @Override public void updateVersion(VersionRow row) { session.update("stageDefinition.updateVersion", row); }
    @Override public void touchStage(String stageId, OffsetDateTime now, String actor) { session.update("stageDefinition.touchStage", Map.of("stageId", stageId, "now", now, "actor", actor)); }
}
