package com.imageaiplatform.stage.service;

import com.imageaiplatform.stage.domain.GpuLeaseRows.Device;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

@Service
public class GpuDeviceRegistry {
    private final GpuDeviceRegistrationService registration;

    public GpuDeviceRegistry(GpuDeviceRegistrationService registration) {
        this.registration = registration;
    }

    public Device register(String uuid, String name, Long totalMib) {
        if (uuid == null || uuid.isBlank() || name == null || name.isBlank() || totalMib == null || totalMib <= 0) {
            throw new IllegalArgumentException("GPU UUID, 장치 이름과 총 메모리를 확인해 주세요.");
        }
        try {
            return registration.register(uuid, name, totalMib);
        } catch (DuplicateKeyException concurrentInsert) {
            // 등록 트랜잭션이 롤백된 뒤 먼저 커밋한 JVM의 장치 정보를 다시 읽는다.
            var existing = registration.find(uuid);
            if (existing == null) throw concurrentInsert;
            return existing;
        }
    }
}
