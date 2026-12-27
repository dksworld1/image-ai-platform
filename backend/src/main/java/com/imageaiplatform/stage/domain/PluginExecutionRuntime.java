package com.imageaiplatform.stage.domain;

import com.imageaiplatform.stage.domain.StageExecutionRows.AttemptRow;
import java.io.IOException;
import java.time.Duration;

public interface PluginExecutionRuntime {
    void start(AttemptRow attempt, PythonScriptRunner.Launch launch, Duration remaining) throws IOException;
    ExecutionGroupStatus inspect(AttemptRow attempt,String executable,Duration remaining);
    default String cgroupId(AttemptRow attempt) {
        return "image-ai-"+attempt.gpu().executionGroupId()+".service";
    }
    void stop(AttemptRow attempt,String executable);
}
