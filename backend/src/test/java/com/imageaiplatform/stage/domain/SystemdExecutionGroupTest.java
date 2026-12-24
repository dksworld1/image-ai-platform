package com.imageaiplatform.stage.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.imageaiplatform.stage.domain.ExecutionGroupStatus.State;
import com.imageaiplatform.stage.domain.StageExecutionProperties.ProcessGroup;
import com.imageaiplatform.stage.domain.StageExecutionProperties.ProcessGroupMode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SystemdExecutionGroupTest {
    private final UUID id = UUID.randomUUID();
    private final String unit = "image-ai-" + id + ".service";
    private final String group = "/user.slice/app.slice/" + unit;
    private final List<String> show = List.of("systemctl", "--user", "show", unit, "--all",
            "--property=LoadState,ActiveState,SubState,Job,MainPID,ControlGroup");
    private final Duration timeout = Duration.ofSeconds(3);
    private final GroupCommand command = mock(GroupCommand.class);
    @TempDir Path root;
    private SystemdExecutionGroup service;

    @BeforeEach
    void prepare() throws IOException {
        Files.createFile(root.resolve("cgroup.controllers"));
        var settings = new ProcessGroup(ProcessGroupMode.AUTO, Duration.ofMillis(2500), timeout);
        service = new SystemdExecutionGroup(settings, command, root);
    }

    @Test
    void startsIndependentUserServiceAndStopsOnlyThatUnitWithAdditionalGrace() {
        Path directory = root.resolve("work dir");
        var supervisor = List.of("/bin/python", "/opt/supervisor.py", "/work dir/$request.json");
        service.start(id, directory, supervisor, Duration.ofSeconds(1));
        verify(command).run(List.of("systemd-run", "--user", "--unit=" + unit, "--service-type=exec",
                "--expand-environment=no", "--property=Restart=no", "--property=KillMode=control-group",
                "--property=SendSIGKILL=yes", "--property=TimeoutStopSec=2500000us",
                "--working-directory=" + directory, "--", "/bin/python", "/opt/supervisor.py",
                "/work dir/$request.json"), Duration.ofSeconds(1));
        service.stop(id);
        verify(command).run(List.of("systemctl", "--user", "stop", unit), Duration.ofMillis(5500));
    }

    @Test
    void preventsLateLaunchAndRequiresCgroupV2() throws IOException {
        assertThatThrownBy(() -> service.start(id, root, List.of("/bin/python"), Duration.ZERO))
                .isInstanceOf(IllegalStateException.class);
        Files.delete(root.resolve("cgroup.controllers"));
        assertThatThrownBy(() -> service.start(id, root, List.of("/bin/python")))
                .isInstanceOf(IllegalStateException.class);
        assertThat(service.inspect(id).state()).isEqualTo(State.UNKNOWN);
        verifyNoInteractions(command);
    }

    @Test
    void distinguishesQueuedWorkAndFailedQueriesFromConfirmedAbsence() {
        String inactive = "LoadState=loaded\nActiveState=inactive\nSubState=dead\nMainPID=0\nControlGroup=\n";
        when(command.run(show, timeout)).thenReturn(inactive + "Job=42",
                "LoadState=loaded\nActiveState=activating\nSubState=start\nJob=\nMainPID=0\nControlGroup=",
                inactive.replace("loaded", "not-found") + "Job=", inactive)
                .thenThrow(new IllegalStateException("manager unavailable"));
        assertThat(service.inspect(id).state()).isEqualTo(State.STARTING);
        assertThat(service.inspect(id).state()).isEqualTo(State.STARTING);
        assertThat(service.inspect(id, Duration.ZERO).state()).isEqualTo(State.ABSENT);
        assertThat(service.inspect(id).state()).isEqualTo(State.UNKNOWN);
        assertThat(service.inspect(id).state()).isEqualTo(State.UNKNOWN);
    }

    @Test
    void tracksDescendantsAfterMainExitAndRequiresTerminalUnitAndEmptySubtree() throws IOException {
        Path directory = root.resolve(group.substring(1));
        Path child = Files.createDirectories(directory.resolve("worker"));
        Path events = Files.writeString(directory.resolve("cgroup.events"), "populated 1\nfrozen 0\n");
        Path procs = Files.writeString(directory.resolve("cgroup.procs"), "81\n");
        Path workers = Files.writeString(child.resolve("cgroup.procs"), "99\n95\n99\n");
        String running = "LoadState=loaded\nActiveState=active\nSubState=running\nJob=\nMainPID=81\nControlGroup=" + group;
        String failed = "LoadState=loaded\nActiveState=failed\nSubState=failed\nJob=\nMainPID=0\nControlGroup=" + group;
        when(command.run(show, Duration.ofSeconds(1))).thenReturn(running);
        when(command.run(show, timeout)).thenReturn(failed, failed, running, failed);
        assertThat(service.inspect(id, Duration.ofSeconds(1)))
                .isEqualTo(new ExecutionGroupStatus(State.RUNNING, 81L, List.of(81L, 95L, 99L)));
        Files.writeString(procs, "");
        assertThat(service.inspect(id)).isEqualTo(new ExecutionGroupStatus(State.RUNNING, null, List.of(95L, 99L)));
        Files.delete(workers);
        assertThat(service.inspect(id).state()).isEqualTo(State.UNKNOWN);
        Files.writeString(events, "populated 0\n");
        assertThat(service.inspect(id).state()).isEqualTo(State.UNKNOWN);
        assertThat(service.inspect(id).state()).isEqualTo(State.EMPTY);
    }
}
