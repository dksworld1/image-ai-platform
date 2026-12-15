package com.imageaiplatform.stage.domain;

import com.imageaiplatform.stage.domain.StageExecutionRows.*;
import java.util.List;
import java.util.Map;

public final class StageExecution {
    private StageExecution() {}
    public record InputRef(String artifactId, String datasetId, String versionId, String kind, String labelVersionId) {
        public InputRef(String artifactId,String datasetId,String versionId,String kind) { this(artifactId,datasetId,versionId,kind,null); }
    }
    public record Request(Map<String,InputRef> inputs) {}
    public record Detail(RunRow run, List<InputRow> inputs, List<ProcessorRunRow> processors,
            List<AttemptRow> attempts, List<AttemptInputRow> attemptInputs,
            List<AttemptOutputRow> attemptOutputs, List<OutputRow> outputs) {}
}
