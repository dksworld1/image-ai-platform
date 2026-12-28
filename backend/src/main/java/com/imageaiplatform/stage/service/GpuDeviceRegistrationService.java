package com.imageaiplatform.stage.service;

import com.imageaiplatform.stage.dao.GpuLeaseDao;
import com.imageaiplatform.stage.domain.GpuLeaseRows.Device;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(value="appTransactionManager", propagation=Propagation.REQUIRES_NEW)
public class GpuDeviceRegistrationService {
    private final GpuLeaseDao dao;

    public GpuDeviceRegistrationService(GpuLeaseDao dao) {
        this.dao = dao;
    }

    public Device register(String uuid, String name, Long totalMib) {
        var existing = dao.device(uuid);
        if (existing != null) return existing;
        var now = OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
        var device = new Device(uuid, name, totalMib, "ACTIVE", now, now, "0", "0");
        dao.insertDevice(device);
        return device;
    }

    public Device find(String uuid) {
        return dao.device(uuid);
    }
}
