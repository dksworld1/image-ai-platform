package com.imageaiplatform.stage.domain;

import com.imageaiplatform.stage.domain.ExecutionGroupStatus.State;
import com.imageaiplatform.stage.domain.StageExecutionProperties.ProcessGroup;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

@Component
public class SystemdExecutionGroup {
    private static final List<String> PROPERTIES = List.of(
            "LoadState", "ActiveState", "SubState", "Job", "MainPID", "ControlGroup");
    private static final ExecutionGroupStatus UNKNOWN = new ExecutionGroupStatus(State.UNKNOWN, null, List.of());

    private final ProcessGroup settings;
    private final GroupCommand command;
    private final Path cgroupRoot;

    @Autowired
    public SystemdExecutionGroup(StageExecutionProperties settings, GroupCommand command) {
        this(settings.processGroup(), command, Path.of("/sys/fs/cgroup"));
    }

    SystemdExecutionGroup(ProcessGroup settings, GroupCommand command, Path cgroupRoot) {
        this.settings = settings;
        this.command = command;
        this.cgroupRoot = cgroupRoot;
    }

    public void start(UUID id, Path directory, List<String> supervisorCommand) {
        start(id, directory, supervisorCommand, settings.commandTimeout());
    }

    public void start(UUID id, Path directory, List<String> supervisorCommand, Duration remaining) {
        if (!remaining.isPositive() || !Files.isReadable(cgroupRoot.resolve("cgroup.controllers"))) {
            throw new IllegalStateException("실행 기한이 지났거나 cgroup v2를 사용할 수 없습니다.");
        }
        long graceMicros = Math.ceilDiv(settings.terminationGracePeriod().toNanos(), 1000);
        var args = new ArrayList<>(List.of("systemd-run", "--user", "--unit=" + unit(id),
                "--service-type=exec", "--expand-environment=no", "--property=Restart=no",
                "--property=KillMode=control-group", "--property=SendSIGKILL=yes",
                "--property=TimeoutStopSec=" + graceMicros + "us",
                "--working-directory=" + directory.toAbsolutePath(), "--"));
        args.addAll(supervisorCommand);
        command.run(args, timeout(remaining));
    }

    public void stop(UUID id) {
        command.run(List.of("systemctl", "--user", "stop", unit(id)),
                settings.commandTimeout().plus(settings.terminationGracePeriod()));
    }

    public ExecutionGroupStatus inspect(UUID id) {
        return inspect(id, settings.commandTimeout());
    }

    public ExecutionGroupStatus inspect(UUID id, Duration remaining) {
        try {
            if (!Files.isReadable(cgroupRoot.resolve("cgroup.controllers"))) {
                return UNKNOWN;
            }
            String output = command.run(List.of("systemctl", "--user", "show", unit(id), "--all",
                    "--property=" + String.join(",", PROPERTIES)), timeout(remaining));
            var fields = new HashMap<String, String>();
            for (String line : output.lines().toList()) {
                int separator = line.indexOf('=');
                if (separator < 1 || fields.put(line.substring(0, separator), line.substring(separator + 1)) != null) {
                    return UNKNOWN;
                }
            }
            if (!fields.keySet().containsAll(PROPERTIES)) {
                return UNKNOWN;
            }
            String load = fields.get("LoadState");
            String active = fields.get("ActiveState");
            String sub = fields.get("SubState");
            String job = fields.get("Job");
            String group = fields.get("ControlGroup");
            long pid = Long.parseLong(fields.get("MainPID"));
            if (pid < 0 || active.isBlank() || sub.isBlank() || !job.matches("[0-9]*")) {
                return UNKNOWN;
            }
            boolean pending = !job.isEmpty() && !job.equals("0");
            boolean dead = active.equals("inactive") && sub.equals("dead");
            if (load.equals("not-found") && dead && !pending && pid == 0 && group.isEmpty()) {
                return new ExecutionGroupStatus(State.ABSENT, null, List.of());
            }
            if (!load.equals("loaded")) {
                return UNKNOWN;
            }
            Long mainPid = pid == 0 ? null : pid;
            if (active.equals("activating") || (pending && dead)) {
                return new ExecutionGroupStatus(State.STARTING, mainPid, List.of());
            }
            boolean stopped = (dead || (active.equals("failed") && sub.equals("failed"))) && !pending && pid == 0;
            if (!group.isEmpty()) {
                if (!group.startsWith("/") || !group.endsWith("/" + unit(id))) {
                    return UNKNOWN;
                }
                Path path = cgroupRoot.resolve(group.substring(1)).normalize();
                if (!path.startsWith(cgroupRoot)) {
                    return UNKNOWN;
                }
                var events = Files.readAllLines(path.resolve("cgroup.events"));
                if (events.contains("populated 1")) {
                    return new ExecutionGroupStatus(State.RUNNING, mainPid, members(path));
                }
                if (!events.contains("populated 0")) {
                    return UNKNOWN;
                }
            }
            return stopped ? new ExecutionGroupStatus(State.EMPTY, null, List.of()) : UNKNOWN;
        } catch (IOException | UncheckedIOException | IllegalStateException | IllegalArgumentException | SecurityException failed) {
            return UNKNOWN;
        }
    }

    private List<Long> members(Path group) throws IOException {
        var pids = new TreeSet<Long>();
        try (var directories = Files.find(group, Integer.MAX_VALUE, (path, attributes) -> attributes.isDirectory())) {
            for (Path directory : directories.toList()) {
                for (String line : Files.readAllLines(directory.resolve("cgroup.procs"))) {
                    long pid = Long.parseLong(line);
                    if (pid <= 0) {
                        throw new IOException("cgroup 프로세스 ID가 올바르지 않습니다.");
                    }
                    pids.add(pid);
                }
            }
        }
        return List.copyOf(pids);
    }

    private Duration timeout(Duration remaining) {
        return remaining.isPositive() && remaining.compareTo(settings.commandTimeout()) < 0
                ? remaining : settings.commandTimeout();
    }

    private String unit(UUID id) {
        return "image-ai-" + id + ".service";
    }
}
