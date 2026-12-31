package com.imageaiplatform.stage.service;

import com.imageaiplatform.stage.dao.GpuLeaseDao;
import com.imageaiplatform.stage.dao.StageExecutionDao;
import com.imageaiplatform.stage.domain.GpuDiscovery;
import com.imageaiplatform.stage.domain.GpuLeaseRows.*;
import com.imageaiplatform.stage.domain.StageExecutionProperties;
import com.imageaiplatform.stage.domain.StageExecutionRows.*;
import java.util.List;
import java.time.Duration;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class GpuReservationService {
    private final GpuLeaseDao leases;
    private final StageExecutionDao runs;
    private final ProcessorAccessService access;
    private final StageExecutionProperties settings;

    public GpuReservationService(GpuLeaseDao leases,
            StageExecutionDao runs,
            ProcessorAccessService access,
            StageExecutionProperties settings) {
        this.leases = leases;
        this.runs = runs;
        this.access = access;
        this.settings = settings;
    }

    private record Waiting(RunRow run, ProcessorRunRow processor, List<Input> inputs, Integer number, String runtimeRef) {}

    @Transactional("appTransactionManager")
    public Duration startWaiting(String runId, String processorRunId, JavaInstance owner) {
        var run=leases.lockRun(runId);
        var processor=leases.lockProcessor(processorRunId);
        if(run==null || !"RUNNING".equals(run.status()) || processor==null || !runId.equals(processor.runId())
                || !"WAITING".equals(processor.status())
                || (processor.waitingInstanceId()!=null && !owner.instanceId().equals(processor.waitingInstanceId())))
            return Duration.ZERO;
        var now = leases.now();
        var deadline = processor.waitingDeadlineAt();
        if (deadline != null) {
            if (deadline.isAfter(now)) return Duration.between(now,deadline);
            leases.expireWaiting(new Claim(processorRunId, owner.instanceId(), now, deadline, "0"));
            return Duration.ZERO;
        }
        deadline=now.plus(settings.gpuWaitTimeout());
        return leases.startWaiting(new Claim(processorRunId,owner.instanceId(),now,deadline,run.createdBy()))==1
                ? settings.gpuWaitTimeout() : Duration.ZERO;
    }

    @Transactional("appTransactionManager")
    public Duration expire(String runId,String processorId,String instanceId) {
        var run=leases.lockRun(runId);
        var processor=leases.lockProcessor(processorId);
        if(run==null || processor==null || !runId.equals(processor.runId()) || !"WAITING".equals(processor.status())
                || processor.waitingDeadlineAt()==null) return Duration.ZERO;
        var now=leases.now();
        var deadline=processor.waitingDeadlineAt();
        if(deadline.isAfter(now))return Duration.between(now,deadline);
        leases.expireWaiting(new Claim(processorId,instanceId,now,deadline,"0"));
        return Duration.ZERO;
    }

    public record Allocation(Lease lease, Boolean waiting) {}

    @Transactional("appTransactionManager")
    public Allocation reserveDevice(String runId, String processorRunId, JavaInstance owner, String attemptId,
            List<GpuDiscovery.Candidate> candidates) {
        var job = waiting(runId, processorRunId, owner.instanceId(), attemptId);
        if (job == null || leases.lockInstance(owner.instanceId()) == null) return new Allocation(null,false);
        if (candidates.isEmpty() || leases.unreleasedCount(owner.instanceId()) >= settings.maxParallelGpuJobs())
            return new Allocation(null,true);
        var locked = leases.lockAvailable(candidates);
        if (locked==null || !leases.unreleasedLeases(locked.gpuUuid()).isEmpty()) return new Allocation(null,true);
        var group="DOCKER".equals(job.run().executionMode())
                ? new StageExecutionProperties.ExecutionGroup(
                    System.getProperty("os.name").startsWith("Windows") ? StageExecutionProperties.ExecutionOs.WINDOWS
                            : StageExecutionProperties.ExecutionOs.LINUX,StageExecutionProperties.ExecutionGroupType.DOCKER)
                : settings.processGroup().resolve().orElseThrow();
        return new Allocation(insertReservation(job,owner,locked,group,attemptId,settings.workRootKey()),false);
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
                null, null, null, null, null, null, root, "stage-" + job.run().runId() + "/attempt-" + attemptId, monitor);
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
