package com.imageaiplatform.stage.domain;

import com.imageaiplatform.stage.domain.StageExecutionRows.AttemptRow;
import java.io.IOException;
import org.springframework.stereotype.Component;

@Component
public class ExecutionRuntimeSelector {
    private final GpuProcessGroup nativeRuntime;
    private final DockerExecutionRuntime docker;

    public ExecutionRuntimeSelector(GpuProcessGroup nativeRuntime,DockerExecutionRuntime docker) {
        this.nativeRuntime=nativeRuntime;
        this.docker=docker;
    }

    public PluginExecutionRuntime runtime(AttemptRow attempt) {
        return switch(attempt.gpu().executionGroupType()) {
            case "SYSTEMD","WINDOWS_JOB" -> nativeRuntime;
            case "DOCKER" -> docker;
            default -> throw new IllegalArgumentException("지원하지 않는 실행 그룹입니다.");
        };
    }

    public boolean closeReady(AttemptRow attempt) throws IOException {
        return nativeRuntime.closeReady(attempt);
    }
}
