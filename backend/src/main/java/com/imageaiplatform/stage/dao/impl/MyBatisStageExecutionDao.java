package com.imageaiplatform.stage.dao.impl;
import com.imageaiplatform.stage.dao.StageExecutionDao;
import com.imageaiplatform.stage.domain.StageExecutionRows.*;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.session.SqlSession;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Repository;
@Repository
public class MyBatisStageExecutionDao implements StageExecutionDao {
    @Override public Boolean pipelineAllowsStart(String id) { return session.selectOne("stageExecution.pipelineAllowsStart",id); }
    private final SqlSession session;
    public MyBatisStageExecutionDao(@Qualifier("appSqlSessionTemplate") SqlSession session) { this.session=session; }
    @Override public String outputConstraints(String id) { return session.selectOne("stageExecution.outputConstraints", id); }
    @Override public PluginRow runPlugin(String id) { return session.selectOne("stageExecution.runPlugin", id); }
    @Override public PluginRow plugin(String id) { return session.selectOne("stageExecution.plugin", id); }
    @Override public RunRow run(String id) { return session.selectOne("stageExecution.run", id); }
    @Override public List<RunRow> runs(String id) { return session.selectList("stageExecution.runs", id); }
    @Override public List<ProcessorRunRow> processors(String id) { return session.selectList("stageExecution.processors", id); }
    @Override public List<AttemptRow> attempts(String id) { return session.selectList("stageExecution.attempts", id); }
    @Override public List<AttemptRow> pendingReleasedGpuAttempts(String workRootKey) {
        return session.selectList("stageExecution.pendingReleasedGpuAttempts", workRootKey);
    }
    @Override public List<RecoveryRun> recoverableRuns() { return session.selectList("stageExecution.recoverableRuns"); }
    @Override public List<ActiveGpu> activeGpu(String hostId,String workRootKey) {
        return session.selectList("stageExecution.activeGpu",Map.of("hostId",hostId,"workRootKey",workRootKey));
    }
    @Override public Integer setExecutionOwner(Map<String,Object> values) { return session.update("stageExecution.setExecutionOwner",values); }
    @Override public List<InputRow> inputs(String id) { return session.selectList("stageExecution.inputs", id); }
    @Override public List<OutputRow> outputs(String id) { return session.selectList("stageExecution.outputs", id); }
    @Override public List<AttemptInputRow> attemptInputs(String id) { return session.selectList("stageExecution.attemptInputs", id); }
    @Override public List<AttemptOutputRow> attemptOutputs(String id) { return session.selectList("stageExecution.attemptOutputs", id); }
    @Override public void insertRunRow(RunRow row) { session.insert("stageExecution.insertRunRow", row); }
    @Override public void insertProcessorRunRow(ProcessorRunRow row) { session.insert("stageExecution.insertProcessorRunRow", row); }
    @Override public void insertAttemptRow(AttemptRow row) { session.insert("stageExecution.insertAttemptRow", row); }
    @Override public void insertInputRow(InputRow row) { session.insert("stageExecution.insertInputRow", row); }
    @Override public void insertAttemptInputRow(AttemptInputRow row) { session.insert("stageExecution.insertAttemptInputRow", row); }
    @Override public void insertAttemptOutputRow(AttemptOutputRow row) { session.insert("stageExecution.insertAttemptOutputRow", row); }
    @Override public void insertOutputRow(OutputRow row) { session.insert("stageExecution.insertOutputRow", row); }
    @Override public void finishRun(Map<String,Object> values) { session.update("stageExecution.finishRun", values); }
    @Override public void processorStatus(Map<String,Object> values) { session.update("stageExecution.processorStatus", values); }
    @Override public void skipWaiting(Map<String,Object> values) { session.update("stageExecution.skipWaiting", values); }
    @Override public void finishAttempt(Map<String,Object> values) { session.update("stageExecution.finishAttempt", values); }
}
