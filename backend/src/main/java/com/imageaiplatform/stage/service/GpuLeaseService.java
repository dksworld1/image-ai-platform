package com.imageaiplatform.stage.service;

import com.imageaiplatform.stage.dao.GpuLeaseDao;
import com.imageaiplatform.stage.domain.GpuDiscovery;
import com.imageaiplatform.stage.domain.StageExecutionProperties;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class GpuLeaseService {
    private final GpuLeaseDao leases;
    private final Set<String> registered=ConcurrentHashMap.newKeySet();
    private final JavaInstanceRegistry instances;
    private final GpuDiscovery discovery;
    private final GpuDeviceRegistry devices;
    private final StageExecutionProperties settings;
    private final GpuReservationService reservations;

    public GpuLeaseService(GpuLeaseDao leases,
            JavaInstanceRegistry instances,
            GpuDiscovery discovery,
            GpuDeviceRegistry devices,
            StageExecutionProperties settings,
            GpuReservationService reservations) {
        this.leases = leases;
        this.instances = instances;
        this.discovery = discovery;
        this.devices = devices;
        this.settings = settings;
        this.reservations = reservations;
    }

    public Duration begin(String runId,String processorId) {
        return reservations.startWaiting(runId,processorId,instances.current());
    }

    public Duration expire(String runId,String processorId) {
        return reservations.expire(runId,processorId,instances.current().instanceId());
    }

    private List<GpuDiscovery.Candidate> candidates() {
        var local=discovery.devices();
        for(var gpu:local) {
            if(registered.contains(gpu.uuid()))continue;
            devices.register(gpu.uuid(),gpu.name(),gpu.totalMib());
            registered.add(gpu.uuid());
        }
        return local;
    }

    public boolean available() {
        if(leases.unreleasedCount(instances.current().instanceId())>=settings.maxParallelGpuJobs())return false;
        var local=candidates();
        return !local.isEmpty() && leases.available(local)!=null;
    }

    @Transactional(value="appTransactionManager", propagation=Propagation.NOT_SUPPORTED)
    public GpuReservationService.Allocation reserve(String runId,String processorRunId,String attemptId) {
        return reservations.reserveDevice(runId,processorRunId,instances.current(),attemptId,candidates());
    }
}
