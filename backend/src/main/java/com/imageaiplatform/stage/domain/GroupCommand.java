package com.imageaiplatform.stage.domain;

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
    private final Duration timeout;

    public GroupCommand(StageExecutionProperties properties) {
        timeout = properties.processGroup().commandTimeout();
    }

    public String run(List<String> args) {
        return run(args, timeout);
    }

    public String run(List<String> args, Duration limit) {
        if (limit.isNegative() || limit.isZero()) throw new IllegalStateException("명령 실행 기한이 지났습니다.");
        try {
            var process = new ProcessBuilder(args).redirectError(ProcessBuilder.Redirect.DISCARD).start();
            return read(process, limit);
        } catch (IOException failure) {
            throw new IllegalStateException("OS 명령을 시작할 수 없습니다.", failure);
        }
    }

    static String read(Process process, Duration limit) {
        var response = new FutureTask<>(() -> {
            String output;
            try (var stdout = process.getInputStream()) {
                output = new String(stdout.readAllBytes(), StandardCharsets.UTF_8);
            }
            if (process.waitFor() != 0) throw new IOException("명령 종료 코드: " + process.exitValue());
            return output;
        });
        Thread.ofPlatform().daemon().start(response);
        try {
            return response.get(TimeUnit.NANOSECONDS.convert(limit), TimeUnit.NANOSECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("OS 명령 대기가 중단되었습니다.", interrupted);
        } catch (ExecutionException | TimeoutException failure) {
            throw new IllegalStateException("OS 명령 결과를 확인할 수 없습니다.", failure);
        } finally {
            response.cancel(true);
            if (process.isAlive()) process.toHandle().destroyForcibly();
        }
    }
}
