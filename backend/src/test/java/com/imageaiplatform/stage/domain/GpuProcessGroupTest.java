package com.imageaiplatform.stage.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.imageaiplatform.TestPython;
import com.imageaiplatform.stage.domain.ExecutionGroupStatus.State;
import com.imageaiplatform.stage.domain.StageExecutionProperties.ProcessGroup;
import com.imageaiplatform.stage.domain.StageExecutionProperties.ProcessGroupMode;
import com.imageaiplatform.stage.domain.StageExecutionRows.AttemptRow;
import com.imageaiplatform.stage.domain.StageExecutionRows.GpuAttemptRow;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

class GpuProcessGroupTest {
    @TempDir Path root;
    private final Duration timeout = Duration.ofSeconds(5);
    private final AttemptRow attempt = mock(AttemptRow.class);
    private GpuProcessGroup groups;
    private Path dir;

    @BeforeEach void setup() throws Exception {
        var settings = mock(StageExecutionProperties.class);
        when(settings.processGroup()).thenReturn(new ProcessGroup(ProcessGroupMode.AUTO, timeout, timeout));
        when(settings.workDirectory()).thenReturn(root);
        when(settings.workRootKey()).thenReturn("work");
        when(attempt.attemptId()).thenReturn("a");
        when(attempt.gpu()).thenReturn(new GpuAttemptRow("host", "jvm", null, "WINDOWS", "WINDOWS_JOB",
                UUID.randomUUID().toString(), null, null, null, null, null, "work", "r/a",null));
        dir = Files.createDirectories(root.resolve("r/a"));
        Files.createFile(dir.resolve("launch.ready"));
        groups = new GpuProcessGroup(settings, mock(SystemdExecutionGroup.class), new GroupCommand(settings));
    }

    @Test void closesOnlyUnclaimedLaunch() throws Exception {
        assertThat(groups.closeReady(attempt)).isTrue();
        assertThat(groups.closeReady(attempt)).isTrue();
        assertThat(dir.resolve("launch.ready")).doesNotExist();
    }

    @Test @EnabledOnOs(OS.WINDOWS)
    void launchesIndependentSupervisorAndQueriesRealJobMembers() throws Exception {
        for (var script : List.of("plugin_runner.py","plugin_supervisor.py","plugin_logs.py","windows_job.py"))
            Files.copy(Path.of("src/main/resources/python", script), dir.resolve(script));
        Files.writeString(dir.resolve("request.json"), """
                {"contractVersion":"2","parameters":{},"inputs":{},"outputs":{},"ports":{"inputs":[],"outputs":[]},
                 "execution":{"logging":{"level":"INFO","maxFileSizeMiB":1}}}
                """);
        var plugin = Files.writeString(dir.resolve("example.py"), """
                from pathlib import Path
                from time import sleep
                def run(inputs, parameters, work_directory):
                    Path('started').touch()
                    for _ in range(300):
                        if Path('done').exists(): return {}
                        sleep(0.05)
                    raise RuntimeError('test timed out')
                """);
        var executable = TestPython.executable();
        assertThat(groups.inspect(attempt, executable, timeout).state()).isEqualTo(State.ABSENT);
        groups.start(attempt, new PythonScriptRunner.Launch(executable, plugin, "2"), timeout);
        try {
            await("started");
            assertThat(groups.closeReady(attempt)).isFalse();
            var status = groups.inspect(attempt, executable, timeout);
            assertThat(status.state()).isEqualTo(State.RUNNING);
            assertThat(status.pids()).hasSizeGreaterThanOrEqualTo(2);
            assertThat(groups.inspect(attempt, "missing-python-executable", timeout).state()).isEqualTo(State.UNKNOWN);
        } finally {
            Files.createFile(dir.resolve("done"));
            await("exit.json");
        }
        assertThat(Files.readString(dir.resolve("exit.json"))).contains("SUCCEEDED", attempt.gpu().executionGroupId());
    }

    private void await(String name) throws Exception {
        for (int i=0; i<200 && !Files.exists(dir.resolve(name)); i++) Thread.sleep(50);
        assertThat(dir.resolve(name)).isRegularFile();
    }
}
