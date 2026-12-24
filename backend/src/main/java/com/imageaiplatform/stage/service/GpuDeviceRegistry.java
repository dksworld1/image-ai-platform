package com.imageaiplatform.stage.service;

import com.imageaiplatform.stage.dao.GpuLeaseDao;
import com.imageaiplatform.stage.domain.GpuLeaseRows.Device;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class GpuDeviceRegistry {
    private final GpuLeaseDao dao;
    private final TransactionTemplate registration;

    public GpuDeviceRegistry(GpuLeaseDao dao, @Qualifier("appTransactionManager") PlatformTransactionManager manager) {
        this.dao = dao;
        registration = new TransactionTemplate(manager);
        registration.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public Device register(String uuid, String name, Long totalMib) {
        if (uuid == null || uuid.isBlank() || name == null || name.isBlank() || totalMib == null || totalMib <= 0) {
            throw new IllegalArgumentException("GPU UUID, 장치 이름과 총 메모리를 확인해 주세요.");
        }
        try {
            return registration.execute(status -> {
                var existing = dao.device(uuid);
                if (existing != null) return existing;
                var now = OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
                var device = new Device(uuid, name, totalMib, "ACTIVE", now, now, "0", "0");
                dao.insertDevice(device);
                return device;
            });
        } catch (DuplicateKeyException concurrentInsert) {
            // 등록 트랜잭션이 롤백된 뒤 먼저 커밋한 JVM의 장치 정보를 다시 읽는다.
            var existing = registration.execute(status -> dao.device(uuid));
            if (existing == null) throw concurrentInsert;
            return existing;
        }
    }
}
