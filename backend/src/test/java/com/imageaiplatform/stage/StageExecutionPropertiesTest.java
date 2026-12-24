package com.imageaiplatform.stage;

import static org.assertj.core.api.Assertions.assertThat;

import com.imageaiplatform.stage.domain.StageExecutionProperties;
import com.imageaiplatform.stage.domain.StageExecutionProperties.ExecutionGroup;
import com.imageaiplatform.stage.domain.StageExecutionProperties.ExecutionGroupType;
import com.imageaiplatform.stage.domain.StageExecutionProperties.ExecutionOs;
import com.imageaiplatform.stage.domain.StageExecutionProperties.PluginLogging;
import com.imageaiplatform.stage.domain.StageExecutionProperties.ProcessGroup;
import com.imageaiplatform.stage.domain.StageExecutionProperties.ProcessGroupMode;
import com.imageaiplatform.storage.domain.ArtifactStorageProperties;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.unit.DataSize;

class StageExecutionPropertiesTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withUserConfiguration(BindingConfiguration.class);

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties({StageExecutionProperties.class, ArtifactStorageProperties.class})
    static class BindingConfiguration {}

    @Test
    void bindsCommonDefaultsAndPreservesCpuSettings() {
        runner.withPropertyValues("spring.profiles.active=test").run(context -> {
            assertThat(context).hasNotFailed();
            var stage = context.getBean(StageExecutionProperties.class);
            assertThat(stage.timeout()).isEqualTo(Duration.ofMinutes(5));
            assertThat(stage.maxLogBytes()).isEqualTo(65536);
            assertThat(stage.maxParallelProcessors()).isEqualTo(2);
            assertThat(stage.maxParallelGpuJobs()).isEqualTo(1);
            assertThat(stage.gpuWaitTimeout()).isEqualTo(Duration.ofHours(1));
            assertThat(stage.reservationTimeout()).isEqualTo(Duration.ofMinutes(1));
            assertThat(stage.preparationTimeout()).isEqualTo(Duration.ofMinutes(30));
            assertThat(stage.inputPreparationTimeout()).isEqualTo(Duration.ofMinutes(30));
            assertThat(stage.pluginLogging()).isEqualTo(new PluginLogging("INFO", 100L, null));
            assertThat(stage.processGroup()).isEqualTo(
                    new ProcessGroup(ProcessGroupMode.AUTO, Duration.ofSeconds(10), Duration.ofSeconds(10)));
            var artifacts = context.getBean(ArtifactStorageProperties.class);
            assertThat(artifacts.maxFileSize()).isEqualTo(DataSize.ofMegabytes(10));
            assertThat(artifacts.maxOutputFileSize()).isEqualTo(DataSize.ofGigabytes(10));
        });
    }

    @Test
    void prodOverridesOnlyModeWithoutRequiringLinuxToBind() {
        runner.withPropertyValues("spring.profiles.active=prod").run(context -> {
            assertThat(context).hasNotFailed();
            var group = context.getBean(StageExecutionProperties.class).processGroup();
            assertThat(group).isEqualTo(
                    new ProcessGroup(ProcessGroupMode.SYSTEMD, Duration.ofSeconds(10), Duration.ofSeconds(10)));
            assertThat(group.resolve("Linux")).contains(new ExecutionGroup(ExecutionOs.LINUX, ExecutionGroupType.SYSTEMD));
            assertThat(group.resolve("Windows 11")).isEmpty();
        });
    }

    @ParameterizedTest
    @CsvSource({
            "AUTO, Linux, LINUX, SYSTEMD",
            "AUTO, Windows 11, WINDOWS, WINDOWS_JOB",
            "AUTO, Mac OS X, ,",
            "SYSTEMD, Linux, LINUX, SYSTEMD",
            "SYSTEMD, Windows Server 2022, ,",
            "WINDOWS_JOB, Windows 11, WINDOWS, WINDOWS_JOB",
            "WINDOWS_JOB, Linux, ,"
    })
    void resolvesOnlyAnOsCompatibleGroup(ProcessGroupMode mode, String osName, ExecutionOs os, ExecutionGroupType type) {
        var group = new ProcessGroup(mode, Duration.ofSeconds(10), Duration.ofSeconds(10));
        if (type == null) {
            assertThat(group.resolve(osName)).isEmpty();
        } else {
            assertThat(group.resolve(osName)).contains(new ExecutionGroup(os, type));
        }
    }

    @ParameterizedTest
    @CsvSource({
            "app.stage-execution.gpu-wait-timeout, PT0S",
            "app.stage-execution.reservation-timeout, -1s",
            "app.stage-execution.preparation-timeout, PT0S",
            "app.stage-execution.input-preparation-timeout, PT0S",
            "app.stage-execution.max-parallel-processors, 0",
            "app.stage-execution.max-parallel-gpu-jobs, 0",
            "app.stage-execution.plugin-logging.level, TRACE",
            "app.stage-execution.plugin-logging.max-file-size-mib, 0",
            "app.stage-execution.plugin-logging.max-total-size-mib, 99",
            "app.stage-execution.process-group.termination-grace-period, PT0S",
            "app.stage-execution.process-group.command-timeout, -1s",
            "app.storage.artifacts.max-output-file-size, 0B"
    })
    void rejectsInvalidLimits(String property, String value) {
        runner.withPropertyValues("spring.profiles.active=test", property + "=" + value).run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasRootCauseInstanceOf(IllegalArgumentException.class)
                    .rootCause().hasMessageContaining(property);
        });
    }
}
