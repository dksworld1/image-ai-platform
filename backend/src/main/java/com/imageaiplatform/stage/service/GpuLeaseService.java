package com.imageaiplatform.stage.service;

import com.imageaiplatform.stage.dao.GpuLeaseDao;
import com.imageaiplatform.stage.dao.StageExecutionDao;
import com.imageaiplatform.stage.domain.GpuDiscovery;
import com.imageaiplatform.stage.domain.GpuLeaseRows.*;
import com.imageaiplatform.stage.domain.StageExecutionProperties;
import com.imageaiplatform.stage.domain.StageExecutionRows.*;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class GpuLeaseService {
    private final GpuLeaseDao leases;
    private final StageExecutionDao runs;
    private final JavaInstanceRegistry instances;
    private final GpuDiscovery discovery;
    private final GpuDeviceRegistry devices;
    private final ProcessorAccessService access;
    private final StageExecutionProperties settings;
    private final TransactionTemplate transaction;

    public GpuLeaseService(GpuLeaseDao leases, StageExecutionDao runs, JavaInstanceRegistry instances,
            GpuDiscovery discovery, GpuDeviceRegistry devices, ProcessorAccessService access,
            StageExecutionProperties settings, @Qualifier("appTransactionManager") PlatformTransactionManager manager) {
        this.leases = leases;
        this.runs = runs;
        this.instances = instances;
        this.discovery = discovery;
        this.devices = devices;
        this.access = access;
        this.settings = settings;
        this.transaction = new TransactionTemplate(manager);
    }

    private record Waiting(RunRow run, ProcessorRunRow processor, List<Input> inputs, Integer number, String runtimeRef) {}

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
        boolean ready = Boolean.TRUE.equals(transaction.execute(tx -> {
            var job = waiting(runId, processorRunId, owner.instanceId(), attemptId);
            if (job == null) return false;
            var now = leases.now();
            var deadline = job.processor().waitingDeadlineAt();
            if (deadline != null) {
                if (deadline.isAfter(now)) return true;
                leases.expireWaiting(new Claim(processorRunId, owner.instanceId(), now, deadline, "0"));
                return false;
            }
            return leases.startWaiting(new Claim(processorRunId, owner.instanceId(), now,
                    now.plus(settings.gpuWaitTimeout()), job.run().createdBy())) == 1;
        }));
        if (!ready) return Optional.empty();
        for (var candidate : discovery.devices()) {
            var device = devices.register(candidate.uuid(), candidate.name(), candidate.totalMib());
            if (!eligible(device, candidate)) continue;
            try {
                var reserved = transaction.execute(tx -> {
                    var job = waiting(runId, processorRunId, owner.instanceId(), attemptId);
                    if (job == null || leases.lockInstance(owner.instanceId()) == null) return null;
                    if (leases.unreleasedCount(owner.instanceId()) >= settings.maxParallelGpuJobs()) return null;
                    var locked = leases.lockDevice(candidate.uuid());
                    if (!eligible(locked, candidate) || !leases.unreleasedLeases(candidate.uuid()).isEmpty()) return null;
                    return insertReservation(job, owner, locked, group.get(), attemptId, workRootKey);
                });
                if (reserved != null) return Optional.of(reserved);
            } catch (PessimisticLockingFailureException busy) {
                // NOWAIT 경합으로 트랜잭션을 롤백한 뒤 다음 후보로 이동한다.
            }
        }
        return Optional.empty();
    }

    private boolean eligible(Device device, GpuDiscovery.Candidate candidate) {
        return device != null && "ACTIVE".equals(device.status()) && device.totalMib().equals(candidate.totalMib());
    }

    private Waiting waiting(String runId, String processorRunId, String instanceId, String attemptId) {
        var run = leases.lockRun(runId);
        if (run == null || !"RUNNING".equals(run.status())) return null;
        var p = leases.lockProcessor(processorRunId);
        if (p == null || !runId.equals(p.runId()) || !"WAITING".equals(p.status())
                || (p.waitingInstanceId() != null && !instanceId.equals(p.waitingInstanceId()))) return null;
        if (!pipelineAllowsStart(runId)) {
            runs.processorStatus(java.util.Map.of("id",processorRunId,"status","SKIPPED",
                    "now",leases.now(),"actor","0"));
            return null;
        }
        var plugin = runs.runPlugin(p.processorRunId());
        if (plugin == null || !Boolean.TRUE.equals(plugin.gpuRequired()) || leases.leaseForAttempt(attemptId) != null)
            return null;
        var number = leases.nextAttempt(processorRunId);
        if (number == null) return null;
        checkAccess(run);
        var inputs = leases.inputs(processorRunId);
        for (var input : inputs) {
            if (input.sourceNodeId() != null && !"SUCCEEDED".equals(input.sourceStatus())) return null;
            if (input.availableId() == null && (input.artifactId() != null || Boolean.TRUE.equals(input.required())))
                return null;
        }
        return new Waiting(run, p, inputs, number, plugin.runtimeRef());
    }

    void checkAccess(RunRow run) {
        access.check(run.createdBy(), run.workspaceId());
        for (var input : runs.inputs(run.runId())) {
            if (input.datasetId() != null)
                access.checkDataset(run.createdBy(), run.workspaceId(), input.datasetId(), input.datasetVersionId());
        }
    }

    boolean pipelineAllowsStart(String runId) { return Boolean.TRUE.equals(runs.pipelineAllowsStart(runId)); }

    private Lease insertReservation(Waiting job, JavaInstance owner, Device device,
            StageExecutionProperties.ExecutionGroup group, String attemptId, String root) {
        var now = leases.now();
        var actor = job.run().createdBy();
        var p = job.processor();
        var claim = new Claim(p.processorRunId(), owner.instanceId(), now, p.waitingDeadlineAt(), actor);
        if (!p.waitingDeadlineAt().isAfter(now)) {
            leases.expireWaiting(claim);
            return null;
        }
        if (leases.claim(claim) != 1) return null;
        String monitor = group.type()==StageExecutionProperties.ExecutionGroupType.WINDOWS_JOB && group.os() == StageExecutionProperties.ExecutionOs.WINDOWS
                ? settings.runtimes().stream().filter(runtime -> runtime.runtimeRef().equals(job.runtimeRef()))
                    .map(StageExecutionProperties.RuntimeSpec::executable).findFirst().orElse(null)
                : null;
        var gpu = new GpuAttemptRow(owner.hostId(), owner.instanceId(), null, group.os().name(), group.type().name(),
                null, null, null, null, null, null, root, job.run().runId() + "/" + attemptId, monitor);
        runs.insertAttemptRow(new AttemptRow(attemptId, p.processorRunId(), job.number(), "RUNNING",
                null, "", "", null, now, null, gpu, now, now, actor, actor));
        for (var input : job.inputs()) {
            if (input.availableId() != null)
                runs.insertAttemptInputRow(new AttemptInputRow(UUID.randomUUID().toString(), attemptId, input.portId(),
                        input.artifactId(), now, now, actor, actor));
        }
        var lease = new Lease(UUID.randomUUID().toString(), owner.hostId(), device.gpuUuid(), attemptId,
                owner.instanceId(), device.totalMib(), "RESERVED", 0L, null, now.plus(settings.reservationTimeout()),
                null, null, null, now, now, actor, actor);
        leases.insertLease(lease);
        return lease;
    }
}
