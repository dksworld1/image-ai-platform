package com.imageaiplatform.pipeline.dao;

import com.imageaiplatform.pipeline.domain.PipelineExecution.*;
import java.time.OffsetDateTime;
import java.util.List;

public interface PipelineExecutionDao {
    Run run(String id);
    Run parentOfStage(String stageRunId);
    Run lock(String id);
    List<Run> recoverable();
    List<Input> inputs(String id);
    List<Stage> stages(String id);
    List<Output> outputs(String id);
    void insert(Run row);
    void insert(Input row);
    void insert(Output row);
    void link(String runId, String pipelineRunId, String nodeId);
    void finish(String id, String status, String error, OffsetDateTime now, String actor);
}
