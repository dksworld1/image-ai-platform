package com.imageaiplatform.stage.service;

import com.imageaiplatform.stage.dao.GpuLeaseDao;
import com.imageaiplatform.stage.domain.GpuLeaseRows.JavaInstance;
import java.io.IOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Service;

@Service
public class JavaInstanceRegistry implements ApplicationRunner {
    private final GpuLeaseDao dao;
    private volatile JavaInstance current;

    public JavaInstanceRegistry(GpuLeaseDao dao) {
        this.dao = dao;
    }

    @Override
    public void run(ApplicationArguments args) {
        var process = ProcessHandle.current();
        var started = process.info().startInstant().orElseThrow().atOffset(ZoneOffset.UTC)
                .truncatedTo(ChronoUnit.MICROS);
        var now = OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
        String bootId = null;
        String namespace = null;
        if ("Linux".equalsIgnoreCase(System.getProperty("os.name"))) {
            try {
                bootId = Files.readString(Path.of("/proc/sys/kernel/random/boot_id")).strip();
                namespace = Files.readSymbolicLink(Path.of("/proc/self/ns/pid")).toString();
            } catch (IOException | SecurityException unavailable) {
                // 같은 부팅과 PID 범위를 확인할 수 없으면 기동 복구에서 종료를 추정하지 않는다.
            }
        }
        var instance = new JavaInstance(UUID.randomUUID().toString(), hostId(), bootId, namespace,
                process.pid(), started, now, now, "0", "0");
        dao.insertInstance(instance);
        current = instance;
    }

    public JavaInstance current() {
        if (current == null) throw new IllegalStateException("Java 실행 인스턴스가 아직 등록되지 않았습니다.");
        return current;
    }

    private String hostId() {
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (UnknownHostException unavailable) {
            return "unknown";
        }
    }
}
