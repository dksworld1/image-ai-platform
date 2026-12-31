package com.imageaiplatform.stage.domain;

import com.imageaiplatform.stage.domain.ExecutionGroupStatus.State;
import com.imageaiplatform.stage.domain.StageExecutionRows.AttemptRow;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** GPU 실행 그룹은 CPU 직접 실행의 Process 정리 경로와 분리한다. */
@Component
public class GpuProcessGroup implements PluginExecutionRuntime {
    private static final ExecutionGroupStatus UNKNOWN = new ExecutionGroupStatus(State.UNKNOWN, null, List.of());
    private final StageExecutionProperties settings;
    private final SystemdExecutionGroup systemd;
    private final GroupCommand command;
    private final JsonMapper json = JsonMapper.builder().build();

    public GpuProcessGroup(StageExecutionProperties settings, SystemdExecutionGroup systemd, GroupCommand command) {
        this.settings = settings;
        this.systemd = systemd;
        this.command = command;
    }

    /** 최초 실행 승인 직후에만 호출한다. 명령 성공은 작업 완료를 뜻하지 않는다. */
    public void start(AttemptRow attempt, PythonScriptRunner.Launch launch, Duration remaining) throws IOException {
        var gpu = attempt.gpu();
        var selected = settings.processGroup().resolve().orElseThrow();
        if (!remaining.isPositive() || !selected.os().name().equals(gpu.executionOs())
                || !selected.type().name().equals(gpu.executionGroupType()))
            throw new IllegalStateException("현재 실행 환경 또는 남은 실행 기한을 확인해 주세요.");
        var id = UUID.fromString(gpu.executionGroupId());
        var dir = directory(attempt);
        var args = List.of(launch.executable(), "-u", dir.resolve("plugin_supervisor.py").toString(),
                "--entry", launch.entryPoint().toString(), "--attempt-id", attempt.attemptId(),
                "--group-id", id.toString());
        if (selected.type() == StageExecutionProperties.ExecutionGroupType.SYSTEMD) {
            systemd.start(id, dir, args, remaining);
        } else {
            var supervisor = new ProcessBuilder(args).directory(dir.toFile())
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.appendTo(dir.resolve("supervisor.stderr.log").toFile()))
                    .start();
            supervisor.getOutputStream().close();
            // Job은 Python Supervisor가 생성하므로 생성 확인 전에는 부재로 판정하지 않는다.
            long until=System.nanoTime()+settings.processGroup().commandTimeout().toNanos();
            while(supervisor.isAlive() && System.nanoTime()<until) {
                if(inspect(attempt,launch.executable(),settings.processGroup().commandTimeout()).state()==State.RUNNING) return;
                try { Thread.sleep(50); }
                catch(InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IOException("Supervisor 시작 대기가 중단됐습니다.",interrupted);
                }
            }
            if(supervisor.isAlive()) throw new IOException("Supervisor Job 생성을 확인할 수 없습니다.");
        }
    }

    private record Job(Boolean present, List<Long> pids) {}

    /** 복구 시 현재 설정 모드 대신 시도에 고정된 OS와 유형을 따른다. */
    public ExecutionGroupStatus inspect(AttemptRow attempt, String executable, Duration remaining) {
        try {
            var gpu = attempt.gpu();
            var id = UUID.fromString(gpu.executionGroupId());
            var os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
            if (os.equals("linux") && "LINUX".equals(gpu.executionOs()) && "SYSTEMD".equals(gpu.executionGroupType()))
                return systemd.inspect(id, remaining);
            if (!os.startsWith("windows") || !"WINDOWS".equals(gpu.executionOs())
                    || !"WINDOWS_JOB".equals(gpu.executionGroupType())) return UNKNOWN;
            var limit = settings.processGroup().commandTimeout();
            if (remaining.isPositive() && remaining.compareTo(limit) < 0) limit = remaining;
            var script = directory(attempt).resolve("windows_job.py");
            var reply = command.run(List.of(executable, script.toString(), id.toString()), limit);
            var job = json.readValue(reply, Job.class);
            if (job == null || job.present() == null || job.pids() == null
                    || job.pids().stream().anyMatch(pid -> pid == null || pid <= 0)) return UNKNOWN;
            if (!Boolean.TRUE.equals(job.present()))
                return job.pids().isEmpty() ? new ExecutionGroupStatus(State.ABSENT, null, List.of()) : UNKNOWN;
            return new ExecutionGroupStatus(job.pids().isEmpty() ? State.EMPTY : State.RUNNING,
                    null, List.copyOf(job.pids()));
        } catch (RuntimeException | IOException unavailable) {
            return UNKNOWN;
        }
    }

    /** DB에서 먼저 시작을 차단한 뒤 호출한다. claimed와 경합했으면 그룹을 재조회한다. */
    public boolean closeReady(AttemptRow attempt) throws IOException {
        var dir = directory(attempt);
        try {
            Files.move(dir.resolve("launch.ready"), dir.resolve("launch.closed"), StandardCopyOption.ATOMIC_MOVE);
            return true;
        } catch (NoSuchFileException raced) {
            if (Files.isRegularFile(dir.resolve("launch.closed"))) return true;
            if (Files.isRegularFile(dir.resolve("launch.claimed"))) return false;
            throw raced;
        }
    }

    public void stop(AttemptRow attempt, String executable) {
        var gpu = attempt.gpu();
        if ("LINUX".equals(gpu.executionOs()) && "SYSTEMD".equals(gpu.executionGroupType())) {
            systemd.stop(UUID.fromString(gpu.executionGroupId()));
        } else if ("WINDOWS".equals(gpu.executionOs()) && "WINDOWS_JOB".equals(gpu.executionGroupType())) {
            var status = inspect(attempt, executable, settings.processGroup().commandTimeout());
            if (status.state() == State.UNKNOWN) throw new IllegalStateException("실행 그룹을 확인할 수 없습니다.");
            for (long pid : status.pids()) ProcessHandle.of(pid).ifPresent(ProcessHandle::destroyForcibly);
        } else throw new IllegalStateException("지원하지 않는 실행 그룹입니다.");
    }

    private Path directory(AttemptRow attempt) throws IOException {
        var gpu = attempt.gpu();
        if (!settings.workRootKey().equals(gpu.workRootKey()) || gpu.workRelativePath() == null
                || !gpu.workRelativePath().matches("[a-zA-Z0-9_-]+/[a-zA-Z0-9_-]+")
                || (!gpu.workRelativePath().endsWith("/attempt-" + attempt.attemptId())
                && !gpu.workRelativePath().endsWith("/" + attempt.attemptId())))
            throw new IOException("작업 루트 또는 실행 시도 경로가 일치하지 않습니다.");
        var dir = settings.workDirectory().toRealPath().resolve(gpu.workRelativePath());
        if (!dir.toRealPath().equals(dir)) throw new IOException("작업 경로가 변경되었습니다.");
        return dir;
    }
}
