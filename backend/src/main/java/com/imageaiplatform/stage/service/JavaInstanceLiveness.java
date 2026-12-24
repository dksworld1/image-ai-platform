package com.imageaiplatform.stage.service;

import com.imageaiplatform.stage.domain.GpuLeaseRows.JavaInstance;
import java.time.temporal.ChronoUnit;
import org.springframework.stereotype.Component;

/** 로컬 PID 범위와 시작 시각을 확인할 수 있을 때만 이전 JVM의 종료를 판정한다. */
@Component
public class JavaInstanceLiveness {
    public boolean confirmedDead(JavaInstance previous,JavaInstance current) {
        if(previous==null || current==null || previous.instanceId().equals(current.instanceId())
                || !previous.hostId().equals(current.hostId()) || "unknown".equals(current.hostId())) return false;
        boolean linux="Linux".equalsIgnoreCase(System.getProperty("os.name"));
        if(linux) {
            if(previous.bootId()==null || current.bootId()==null || previous.pidNamespace()==null
                    || current.pidNamespace()==null) return false;
            if(!previous.bootId().equals(current.bootId())) return true;
            if(!previous.pidNamespace().equals(current.pidNamespace())) return false;
        } else if(!System.getProperty("os.name").startsWith("Windows")) return false;
        try {
            var process=ProcessHandle.of(previous.pid());
            if(process.isEmpty() || !process.get().isAlive()) return true;
            var start=process.get().info().startInstant();
            return start.isPresent() && !start.get().truncatedTo(ChronoUnit.MICROS)
                    .equals(previous.processStartedAt().toInstant().truncatedTo(ChronoUnit.MICROS));
        } catch(SecurityException unavailable) {
            return false;
        }
    }
}
