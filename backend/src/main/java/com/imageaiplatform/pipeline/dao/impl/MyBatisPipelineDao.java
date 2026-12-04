package com.imageaiplatform.pipeline.dao.impl;
import com.imageaiplatform.pipeline.dao.PipelineDao;
import com.imageaiplatform.pipeline.domain.PipelineRows.*;
import java.util.List;
import java.time.OffsetDateTime;
import java.util.Map;
import org.apache.ibatis.session.SqlSession;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Repository;

@Repository
public class MyBatisPipelineDao implements PipelineDao {
    private final SqlSession session;
    public MyBatisPipelineDao(@Qualifier("appSqlSessionTemplate") SqlSession session) { this.session = session; }
    @Override public PipelineRow pipeline(String id) { return session.selectOne("pipelineDefinition.pipeline", id); }
    @Override public PipelineRow lockPipeline(String id) { return session.selectOne("pipelineDefinition.lockPipeline", id); }
    @Override public List<PipelineRow> list(String id) { return session.selectList("pipelineDefinition.list", id); }
    @Override public List<VersionRow> versions(String id) { return session.selectList("pipelineDefinition.versions", id); }
    @Override public VersionRow version(String id) { return session.selectOne("pipelineDefinition.version", id); }
    @Override public VersionRow lockVersion(String id) { return session.selectOne("pipelineDefinition.lockVersion", id); }
    @Override public List<NodeRow> nodes(String id) { return session.selectList("pipelineDefinition.nodes", id); }
    @Override public List<InputRow> inputs(String id) { return session.selectList("pipelineDefinition.inputs", id); }
    @Override public List<EdgeRow> edges(String id) { return session.selectList("pipelineDefinition.edges", id); }
    @Override public List<OutputRow> outputs(String id) { return session.selectList("pipelineDefinition.outputs", id); }
    @Override public List<BindingRow> bindings(String id) { return session.selectList("pipelineDefinition.bindings", id); }
    @Override public List<StageRow> stages(String id) { return session.selectList("pipelineDefinition.stages", id); }
    @Override public List<PortRow> stageInputs(String id) { return session.selectList("pipelineDefinition.stageInputs", id); }
    @Override public List<PortRow> stageOutputs(String id) { return session.selectList("pipelineDefinition.stageOutputs", id); }
    @Override public void insertPipelineRow(PipelineRow row) { session.insert("pipelineDefinition.insertPipelineRow", row); }
    @Override public void insertVersionRow(VersionRow row) { session.insert("pipelineDefinition.insertVersionRow", row); }
    @Override public void insertNodeRow(NodeRow row) { session.insert("pipelineDefinition.insertNodeRow", row); }
    @Override public void insertInputRow(InputRow row) { session.insert("pipelineDefinition.insertInputRow", row); }
    @Override public void insertEdgeRow(EdgeRow row) { session.insert("pipelineDefinition.insertEdgeRow", row); }
    @Override public void insertBindingRow(BindingRow row) { session.insert("pipelineDefinition.insertBindingRow", row); }
    @Override public void insertOutputRow(OutputRow row) { session.insert("pipelineDefinition.insertOutputRow", row); }
    @Override public void deleteNodeRow(String id) { session.delete("pipelineDefinition.deleteNodeRow", id); }
    @Override public void deleteInputRow(String id) { session.delete("pipelineDefinition.deleteInputRow", id); }
    @Override public void deleteEdgeRow(String id) { session.delete("pipelineDefinition.deleteEdgeRow", id); }
    @Override public void deleteBindingRow(String id) { session.delete("pipelineDefinition.deleteBindingRow", id); }
    @Override public void deleteOutputRow(String id) { session.delete("pipelineDefinition.deleteOutputRow", id); }
    @Override public Boolean isMember(String workspaceId, String actor) { return session.selectOne("pipelineDefinition.isMember", Map.of("workspaceId", workspaceId, "actor", actor)); }
    @Override public Boolean isManager(String workspaceId, String actor) { return session.selectOne("pipelineDefinition.isManager", Map.of("workspaceId", workspaceId, "actor", actor)); }
    @Override public void updateVersion(VersionRow row) { session.update("pipelineDefinition.updateVersion", row); }
    @Override public void touchPipeline(String pipelineId, OffsetDateTime now, String actor) { session.update("pipelineDefinition.touchPipeline", Map.of("pipelineId", pipelineId, "now", now, "actor", actor)); }
}
