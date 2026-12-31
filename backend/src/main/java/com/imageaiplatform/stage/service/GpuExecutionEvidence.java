package com.imageaiplatform.stage.service;

import com.imageaiplatform.stage.domain.ExecutionGroupStatus.State;
import com.imageaiplatform.stage.domain.ExecutionRuntimeSelector;
import com.imageaiplatform.stage.domain.GroupCommand;
import com.imageaiplatform.stage.domain.StageExecutionProperties;
import com.imageaiplatform.stage.domain.StageExecutionRows.AttemptRow;
import com.imageaiplatform.stage.domain.GpuLeaseRows.Lease;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** 파일과 OS 조회는 DB 잠금 밖에서 수행한다. 불명확한 결과로 임대를 반납하지 않는다. */
@Component
public class GpuExecutionEvidence {
    public record Exit(String attemptId, String executionGroupId, String status, Integer exitCode,
            OffsetDateTime startedAt, OffsetDateTime finishedAt, Boolean logCompleted, String error) {}
    public record Decision(boolean stopped, boolean success, boolean timedOut, OffsetDateTime finishedAt, String reason) {}
    private final ExecutionRuntimeSelector groups;
    private final GroupCommand commands;
    private final StageExecutionProperties settings;
    private final JsonMapper json = JsonMapper.builder().build();

    public GpuExecutionEvidence(ExecutionRuntimeSelector groups, GroupCommand commands, StageExecutionProperties settings) {
        this.groups=groups;
        this.commands=commands;
        this.settings=settings;
    }

    public Path directory(AttemptRow attempt) throws IOException {
        var gpu=attempt.gpu();
        if(gpu==null || !settings.workRootKey().equals(gpu.workRootKey()) || gpu.workRelativePath()==null
                || !gpu.workRelativePath().matches("[a-zA-Z0-9_-]+/[a-zA-Z0-9_-]+")
                || (!gpu.workRelativePath().endsWith("/attempt-"+attempt.attemptId())
                && !gpu.workRelativePath().endsWith("/"+attempt.attemptId())))
            throw new IOException("작업 경로가 일치하지 않습니다.");
        var path=settings.workDirectory().toRealPath().resolve(gpu.workRelativePath());
        if(!path.toRealPath().equals(path)) throw new IOException("작업 경로가 변경되었습니다.");
        return path;
    }

    public Decision inspect(AttemptRow attempt, Lease lease, String executable, OffsetDateTime now) {
        var deadline=attempt.gpu().executionDeadlineAt();
        var unknown=new Decision(false,false,!deadline.isAfter(now),null,"EXECUTION_UNKNOWN");
        try {
            var status=groups.runtime(attempt).inspect(attempt,executable,Duration.ZERO);
            if(status.state()==State.RESTARTING) return new Decision(false,false,false,null,"RESTARTING");
            if(status.state()==State.RUNNING || status.state()==State.STARTING) {
                return new Decision(false,false,!deadline.isAfter(now),null,"EXECUTION_ACTIVE");
            }
            if(status.state()!=State.ABSENT && status.state()!=State.EMPTY) return unknown;
            // Supervisor가 늦게 시작하더라도 ready 파일을 획득할 수 없게 한다.
            boolean closed=groups.closeReady(attempt);
            status=groups.runtime(attempt).inspect(attempt,executable,Duration.ZERO);
            if(status.state()!=State.ABSENT && status.state()!=State.EMPTY) return unknown;
            if(lease!=null && "LINUX".equals(attempt.gpu().executionOs()) && !gpuClear(lease.gpuUuid(),attempt)) return unknown;
            var path=directory(attempt).resolve("exit.json");
            java.nio.file.attribute.BasicFileAttributes attributes;
            try {
                attributes=Files.readAttributes(path,java.nio.file.attribute.BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
            } catch(java.nio.file.NoSuchFileException missing) {
                // Windows Job 이름이 사라져도 핸들을 상속하지 않은 자식의 종료는 확인할 수 없다.
                if(!closed && "WINDOWS_JOB".equals(attempt.gpu().executionGroupType())) return unknown;
                // claimed 이후 그룹이 비었거나 ready를 닫은 경우 실행은 더 이상 시작될 수 없다.
                boolean timeout=!deadline.isAfter(now);
                return new Decision(true,false,timeout,now,timeout?"EXECUTION_TIMEOUT":"EXIT_MISSING");
            }
            if(!attributes.isRegularFile()) return unknown;
            var invalid=new Decision(true,false,false,now,"EXIT_INVALID");
            if(attributes.size()>65536) return invalid;
            byte[] bytes;
            try(var input=Files.newInputStream(path,LinkOption.NOFOLLOW_LINKS)) {
                bytes=input.readNBytes(65537);
            }
            if(bytes.length>65536) return invalid;
            Exit exit;
            try {
                exit=json.readerFor(Exit.class).with(tools.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                        .readValue(bytes);
            } catch(tools.jackson.core.JacksonException malformed) {
                return invalid;
            }
            if(exit==null || !attempt.attemptId().equals(exit.attemptId())
                    || !attempt.gpu().executionGroupId().equals(exit.executionGroupId())
                    || exit.finishedAt()==null || exit.startedAt()==null
                    || exit.finishedAt().isBefore(exit.startedAt()) || exit.finishedAt().isAfter(now.plusSeconds(5)))
                return new Decision(true,false,false,now,"EXIT_INVALID");
            boolean timeout=exit.finishedAt().isAfter(deadline);
            boolean success=!timeout && "SUCCEEDED".equals(exit.status()) && Integer.valueOf(0).equals(exit.exitCode())
                    && Boolean.TRUE.equals(exit.logCompleted());
            return new Decision(true,success,timeout,exit.finishedAt(),
                    success?"SUCCEEDED":timeout?"EXECUTION_TIMEOUT":failureReason(exit.error()));
        } catch(IOException | RuntimeException unavailable) {
            return unknown;
        }
    }

    private static String failureReason(String error) {
        if(error==null || error.isBlank())return "RUNNER_FAILED";
        String reason=error.replaceAll("\\p{Cntrl}", " ").strip();
        // 종료 파일의 임의 문자열이 RESTARTING 등 내부 상태 코드로 해석되지 않도록 한다.
        if(!reason.matches("(?s)(START_FAILED|LOG_FAILED|RUNNER_FAILED|RESULT_MISSING)(:.*)?"))
            reason="RUNNER_FAILED: "+reason;
        return reason.substring(0,Math.min(2000,reason.length()));
    }

    private boolean gpuClear(String uuid,AttemptRow attempt) throws IOException {
        String output=commands.run(List.of("nvidia-smi","--query-compute-apps=gpu_uuid,pid","--format=csv,noheader,nounits"));
        String unit=groups.runtime(attempt).cgroupId(attempt);
        for(String line:output.lines().toList()) {
            if(line.isBlank()) continue;
            String[] fields=line.split(",",-1);
            if(fields.length!=2 || !fields[1].strip().matches("[0-9]+")) return false;
            if(!uuid.equals(fields[0].strip())) continue;
            var cgroup=Path.of("/proc",fields[1].strip(),"cgroup");
            // 사라진 PID는 다음 조회에서 재확인한다.
            for(String entry:Files.readAllLines(cgroup))
                if(entry.contains(unit)) return false;
        }
        return true;
    }
}
