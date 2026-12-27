package com.imageaiplatform.pipeline.domain;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** 실행 상태나 로그인 자격 증명을 포함하지 않는 접수 당시의 실행 정보. */
public record PipelineExecutionContext(String pipelineRunId, String pipelineVersionId,
        String workspaceId, String userKey, Boolean useGpu, String executionMode, OffsetDateTime startedAt,
        Map<String, String> inputArtifacts) {
    public PipelineExecutionContext {
        inputArtifacts = Map.copyOf(inputArtifacts);
    }

    public static PipelineExecutionContext from(PipelineExecution.Run run, List<PipelineExecution.Input> inputs) {
        return new PipelineExecutionContext(run.pipelineRunId(), run.pipelineVersionId(), run.workspaceId(),
                run.createdBy(), run.useGpu(), run.executionMode(), run.startedAt(), inputs.stream().collect(Collectors.toMap(
                        PipelineExecution.Input::pipelineInputId, PipelineExecution.Input::artifactId)));
    }
}
