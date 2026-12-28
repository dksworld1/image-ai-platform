package com.imageaiplatform.stage.service;

import com.imageaiplatform.stage.dao.StageExecutionDao;
import com.imageaiplatform.stage.domain.GpuDiscovery;
import com.imageaiplatform.stage.domain.GpuLeaseRows.*;
import com.imageaiplatform.stage.domain.StageExecutionProperties;
import com.imageaiplatform.stage.domain.StageExecutionRows.*;
import java.util.Optional;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class GpuLeaseService {
    private final StageExecutionDao runs;
    private final JavaInstanceRegistry instances;
    private final GpuDiscovery discovery;
    private final GpuDeviceRegistry devices;
    private final StageExecutionProperties settings;
    private final GpuReservationService reservations;

    public GpuLeaseService(StageExecutionDao runs,
            JavaInstanceRegistry instances,
            GpuDiscovery discovery,
            GpuDeviceRegistry devices,
            StageExecutionProperties settings,
            GpuReservationService reservations) {
        this.runs = runs;
        this.instances = instances;
        this.discovery = discovery;
        this.devices = devices;
        this.settings = settings;
        this.reservations = reservations;
    }

    /** 새 예약의 커밋을 확인한 호출자에게만 임대를 반환한다. 탐색 중에는 DB 잠금을 유지하지 않는다. */
    @Transactional(value="appTransactionManager", propagation=Propagation.NOT_SUPPORTED)
    public Optional<Lease> reserve(String runId, String processorRunId, String attemptId, String workRootKey) {
        var run=runs.run(runId);
        if(run==null) return Optional.empty();
        var group = "DOCKER".equals(run.executionMode())
                ? Optional.of(new StageExecutionProperties.ExecutionGroup(
                    System.getProperty("os.name").startsWith("Windows") ? StageExecutionProperties.ExecutionOs.WINDOWS
                            : StageExecutionProperties.ExecutionOs.LINUX,StageExecutionProperties.ExecutionGroupType.DOCKER))
                : settings.processGroup().resolve();
        if (group.isEmpty()) return Optional.empty();
        if (!settings.workRootKey().equals(workRootKey) || attemptId == null || attemptId.isBlank())
            throw new IllegalArgumentException("시도 ID와 작업 루트 키가 필요합니다.");
        var owner = instances.current();
        boolean ready = reservations.startWaiting(runId, processorRunId, owner, attemptId);
        if (!ready) return Optional.empty();
        for (var candidate : discovery.devices()) {
            var device = devices.register(candidate.uuid(), candidate.name(), candidate.totalMib());
            if (!GpuReservationService.eligible(device, candidate)) continue;
            try {
                var reserved = reservations.reserveDevice(runId, processorRunId, owner, attemptId,
                        candidate, group.get(), workRootKey);
                if (reserved != null) return Optional.of(reserved);
            } catch (PessimisticLockingFailureException busy) {
                // NOWAIT 경합으로 트랜잭션을 롤백한 뒤 다음 후보로 이동한다.
            }
        }
        return Optional.empty();
    }
}
