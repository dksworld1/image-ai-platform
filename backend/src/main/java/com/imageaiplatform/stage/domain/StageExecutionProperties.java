package com.imageaiplatform.stage.domain;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.stage-execution")
public record StageExecutionProperties(Path workDirectory, Duration timeout, Integer maxLogBytes, Integer maxParallelProcessors,
        List<Deployment> deployments, List<RuntimeSpec> runtimes) {
    public record Deployment(String codeRef, Path directory) {}
    public record RuntimeSpec(String runtimeRef, String executable) {}
}
