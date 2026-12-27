package com.imageaiplatform.stage.domain;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.stage-execution")
public record StageExecutionProperties(Path workDirectory, Duration timeout, Integer maxLogBytes, Integer maxParallelProcessors,
        Path pluginRoot, List<RuntimeSpec> runtimes, Duration gpuWaitTimeout,
        Duration reservationTimeout, Duration preparationTimeout, Duration inputPreparationTimeout,
        Integer maxParallelGpuJobs, PluginLogging pluginLogging, ProcessGroup processGroup, String workRootKey) {
    public StageExecutionProperties {
        if (workRootKey == null || workRootKey.isBlank() || workRootKey.length() > 100) {
            throw new IllegalArgumentException("app.stage-execution.work-root-key must contain 1 to 100 characters.");
        }
        requirePositive("gpu-wait-timeout", gpuWaitTimeout);
        requirePositive("reservation-timeout", reservationTimeout);
        requirePositive("preparation-timeout", preparationTimeout);
        requirePositive("input-preparation-timeout", inputPreparationTimeout);
        if (maxParallelProcessors == null || maxParallelProcessors <= 0) {
            throw new IllegalArgumentException("app.stage-execution.max-parallel-processors must be positive.");
        }
        if (maxParallelGpuJobs == null || maxParallelGpuJobs <= 0) {
            throw new IllegalArgumentException("app.stage-execution.max-parallel-gpu-jobs must be positive.");
        }
        if (pluginLogging == null) {
            throw new IllegalArgumentException("app.stage-execution.plugin-logging is required.");
        }
        if (processGroup == null) {
            throw new IllegalArgumentException("app.stage-execution.process-group is required.");
        }
    }

    private static void requirePositive(String property, Duration duration) {
        if (duration == null || duration.isZero() || duration.isNegative()) {
            throw new IllegalArgumentException("app.stage-execution." + property + " must be positive.");
        }
    }

    public Path pluginDirectory(String codeRef) throws java.io.IOException {
        if (codeRef == null || codeRef.isBlank() || codeRef.length() > 500
                || codeRef.contains("\\") || codeRef.contains(":") || codeRef.indexOf(0) >= 0)
            throw new IllegalArgumentException("codeRef는 플러그인 루트 아래의 상대경로여야 합니다.");
        for (String part : codeRef.split("/", -1)) {
            if (part.isBlank() || part.equals(".") || part.equals(".."))
                throw new IllegalArgumentException("codeRef 경로 구성이 올바르지 않습니다.");
        }
        var root = pluginRoot.toRealPath();
        var directory = root.resolve(codeRef).toRealPath();
        if (directory.equals(root) || !directory.startsWith(root) || !java.nio.file.Files.isDirectory(directory))
            throw new IllegalArgumentException("플러그인 루트 안의 디렉터리를 지정하세요.");
        return directory;
    }

    public record RuntimeSpec(String runtimeRef, String executable) {}

    public record PluginLogging(String level, Long maxFileSizeMib, Long maxTotalSizeMib) {
        public PluginLogging {
            if (level == null || !List.of("DEBUG", "INFO", "WARNING", "ERROR", "CRITICAL").contains(level)) {
                throw new IllegalArgumentException("app.stage-execution.plugin-logging.level is invalid.");
            }
            if (maxFileSizeMib == null || maxFileSizeMib <= 0) {
                throw new IllegalArgumentException("app.stage-execution.plugin-logging.max-file-size-mib must be positive.");
            }
            if (maxTotalSizeMib != null && maxTotalSizeMib < maxFileSizeMib) {
                throw new IllegalArgumentException("app.stage-execution.plugin-logging.max-total-size-mib cannot be smaller than max-file-size-mib.");
            }
        }
    }

    public enum ProcessGroupMode { AUTO, SYSTEMD, WINDOWS_JOB }
    public enum ExecutionOs { LINUX, WINDOWS }
    public enum ExecutionGroupType { SYSTEMD, WINDOWS_JOB, DOCKER }
    public record ExecutionGroup(ExecutionOs os, ExecutionGroupType type) {}

    public record ProcessGroup(ProcessGroupMode mode, Duration terminationGracePeriod, Duration commandTimeout) {
        public ProcessGroup {
            if (mode == null) {
                throw new IllegalArgumentException("app.stage-execution.process-group.mode is required.");
            }
            requirePositive("process-group.termination-grace-period", terminationGracePeriod);
            requirePositive("process-group.command-timeout", commandTimeout);
        }

        public Optional<ExecutionGroup> resolve() {
            return resolve(System.getProperty("os.name"));
        }

        public Optional<ExecutionGroup> resolve(String osName) {
            if ("Linux".equalsIgnoreCase(osName) && (mode == ProcessGroupMode.AUTO || mode == ProcessGroupMode.SYSTEMD)) {
                return Optional.of(new ExecutionGroup(ExecutionOs.LINUX, ExecutionGroupType.SYSTEMD));
            }
            if (osName != null && osName.toLowerCase(Locale.ROOT).startsWith("windows")
                    && (mode == ProcessGroupMode.AUTO || mode == ProcessGroupMode.WINDOWS_JOB)) {
                return Optional.of(new ExecutionGroup(ExecutionOs.WINDOWS, ExecutionGroupType.WINDOWS_JOB));
            }
            return Optional.empty();
        }
    }
}
