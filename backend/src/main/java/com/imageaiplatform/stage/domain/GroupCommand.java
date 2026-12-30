package com.imageaiplatform.stage.domain;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.springframework.stereotype.Component;

/** GPU 조회와 OS 그룹 관리 명령에만 적용한다. 장시간 실행하는 Supervisor는 대상에서 제외한다. */
@Component
public class GroupCommand {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(GroupCommand.class);
    private static final int STDERR_LIMIT = 64 * 1024;
    private final Duration timeout;

    public GroupCommand(StageExecutionProperties properties) {
        timeout = properties.processGroup().commandTimeout();
    }

    public String run(List<String> args) {
        return run(args, timeout);
    }

    public String run(List<String> args, Duration limit) {
        return run(args, limit, true);
    }

    public String runQuiet(List<String> args) {
        return run(args, timeout, false);
    }

    void logContainerErrors(String container, String attempt) {
        String command = "docker logs attempt=" + attempt;
        try {
            // 비 TTY 컨테이너의 Supervisor stderr만 기존 64 KiB 진단 한도로 수집한다.
            var process = new ProcessBuilder("docker", "logs", "--tail", "64", container)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            read(process, timeout, command);
        } catch (IOException | IllegalStateException unavailable) {
            log.warn("컨테이너 오류 로그 조회 실패 | attemptId={} cause={}", attempt, unavailable.getMessage());
        }
    }

    private String run(List<String> args, Duration limit, boolean logFailure) {
        // 전체 인자에는 플러그인 경로와 실행 파라미터가 포함될 수 있다.
        String command = args.getFirst();
        if (args.size() > 1 && ("docker".equals(command) || "systemctl".equals(command)))
            command += " " + args.get(1);
        if (limit.isNegative() || limit.isZero()) throw failure(command, "실행 기한 만료", "", null);
        return read(start(args, command), limit, command, logFailure);
    }

    static Process start(List<String> args, String command) {
        try {
            return new ProcessBuilder(args).start();
        } catch (IOException error) {
            throw failure(command, "시작 실패", error.getMessage(), error);
        }
    }

    static String read(Process process, Duration limit, String command) {
        return read(process, limit, command, true);
    }

    private static String read(Process process, Duration limit, String command, boolean logFailure) {
        var errors = new ByteArrayOutputStream();
        var drain = new FutureTask<Void>(() -> {
            try (var stderr = process.getErrorStream()) {
                var buffer = new byte[8192];
                int count;
                // 초과 여부를 확인할 한 바이트만 더 보관하고 파이프는 끝까지 비운다.
                while ((count = stderr.read(buffer)) != -1) {
                    int remaining = STDERR_LIMIT + 1 - errors.size();
                    if (remaining > 0) errors.write(buffer, 0, Math.min(remaining, count));
                }
            }
            return null;
        });
        var response = new FutureTask<>(() -> {
            String output;
            try (var stdout = process.getInputStream()) {
                output = new String(stdout.readAllBytes(), StandardCharsets.UTF_8);
            }
            int exit = process.waitFor();
            drain.get();
            return new Result(output, exit);
        });
        Thread.ofPlatform().daemon().start(drain);
        Thread.ofPlatform().daemon().start(response);
        try {
            var result = response.get(TimeUnit.NANOSECONDS.convert(limit), TimeUnit.NANOSECONDS);
            String stderr = diagnostic(errors);
            if (result.exit() != 0) {
                if (logFailure) throw failure(command, "종료 코드 " + result.exit(), stderr, null);
                throw new IllegalStateException("OS 명령 [" + command + "] 종료 코드 " + result.exit() + " - " + stderr);
            }
            if (!stderr.isBlank()) log.warn("OS 명령 [{}] stderr: {}", command, stderr);
            return result.output();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw failure(command, "대기 중단", diagnostic(errors), interrupted);
        } catch (TimeoutException timeout) {
            throw failure(command, "시간 초과 " + limit, diagnostic(errors), timeout);
        } catch (ExecutionException error) {
            throw failure(command, "출력 수집 실패", diagnostic(errors), error.getCause());
        } finally {
            response.cancel(true);
            drain.cancel(true);
            if (process.isAlive()) process.toHandle().destroyForcibly();
        }
    }

    private record Result(String output, Integer exit) {}

    private static String diagnostic(ByteArrayOutputStream errors) {
        byte[] bytes = errors.toByteArray();
        return new String(bytes, 0, Math.min(bytes.length, STDERR_LIMIT), StandardCharsets.UTF_8).strip()
                + (bytes.length > STDERR_LIMIT ? " [stderr 64 KiB 이후 생략]" : "");
    }

    private static IllegalStateException failure(String command, String reason, String detail, Throwable cause) {
        String message = "OS 명령 [" + command + "] " + reason + (detail.isBlank() ? "" : " - " + detail);
        if (cause == null) log.error(message);
        else log.error(message, cause);
        return new IllegalStateException(message, cause);
    }
}
