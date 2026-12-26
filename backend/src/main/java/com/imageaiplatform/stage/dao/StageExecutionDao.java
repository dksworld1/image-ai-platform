package com.imageaiplatform.stage.dao;
import com.imageaiplatform.stage.domain.StageExecutionRows.*;
import java.util.List;
import java.util.Map;

public interface StageExecutionDao {
    PluginRow plugin(String id);
    PluginRow runPlugin(String processorRunId);
    String outputConstraints(String id);
    RunRow run(String id);
    Boolean pipelineAllowsStart(String id);
    List<RunRow> runs(String id);
    List<ProcessorRunRow> processors(String id);
    List<AttemptRow> attempts(String id);
    List<AttemptRow> pendingReleasedGpuAttempts(String workRootKey);
    List<RecoveryRun> recoverableRuns();
    List<ActiveGpu> activeGpu(String hostId,String workRootKey);
    Integer setExecutionOwner(Map<String,Object> values);
    List<InputRow> inputs(String id);
    List<OutputRow> outputs(String id);
    List<AttemptInputRow> attemptInputs(String id);
    List<AttemptOutputRow> attemptOutputs(String id);
    void insertRunRow(RunRow row);
    void insertProcessorRunRow(ProcessorRunRow row);
    void insertAttemptRow(AttemptRow row);
    void insertInputRow(InputRow row);
    void insertAttemptInputRow(AttemptInputRow row);
    void insertAttemptOutputRow(AttemptOutputRow row);
    void insertOutputRow(OutputRow row);
    void finishRun(Map<String,Object> values);
    void processorStatus(Map<String,Object> values);
    void skipWaiting(Map<String,Object> values);
    void finishAttempt(Map<String,Object> values);
}
