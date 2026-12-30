package com.imageaiplatform.stage.service;

import com.imageaiplatform.artifact.domain.ArtifactConflictException;
import com.imageaiplatform.stage.dao.DockerAttemptDao;
import com.imageaiplatform.stage.dao.GpuLeaseDao;
import com.imageaiplatform.stage.domain.DockerClient;
import com.imageaiplatform.stage.domain.GpuLeaseRows.Lease;
import com.imageaiplatform.stage.domain.GpuLeaseRows.Transition;
import com.imageaiplatform.stage.domain.StageExecutionProperties;
import com.imageaiplatform.stage.domain.StageExecutionRows.*;
import java.io.IOException;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional("appTransactionManager")
public class GpuExecutionTransactionService {
    private final GpuLeaseDao dao;
    private final JavaInstanceRegistry instances;
    private final GpuReservationService admission;
    private final StageExecutionProperties settings;
    private final DockerAttemptDao store;
    private final org.springframework.context.ApplicationEventPublisher events;

    public GpuExecutionTransactionService(GpuLeaseDao dao,
            JavaInstanceRegistry instances,
            GpuReservationService admission,
            StageExecutionProperties settings,
            DockerAttemptDao store, org.springframework.context.ApplicationEventPublisher events) {
        this.events=events;
        this.dao = dao;
        this.instances = instances;
        this.admission = admission;
        this.settings = settings;
        this.store = store;
    }

    record Job(RunRow run, ProcessorRunRow processor, Lease lease, AttemptRow attempt) {}

    public Job beginPreparation(String runId, String processorId, Lease reserved) {
        var current = lock(runId, processorId, reserved, "RESERVED");
        if (current == null) return null;
        var now = checkedTime(current);
        if (now == null) return null;
        changed(dao.startPreparing(new Transition(current.lease(), processorId, now,
                now.plus(settings.preparationTimeout()), current.run().createdBy(), null, null, null, null)));
        return new Job(current.run(), current.processor(), dao.lockLease(reserved.leaseId()), current.attempt());
    }

    public void failPreparation(String runId, String processorId, Lease expected, Exception failure) {
        var current = lock(runId, processorId, expected, "STARTING");
        if (current == null) return;
        var now = dao.now();
        String reason = switch (failure) {
            case AccessDeniedException denied -> "PERMISSION_DENIED";
            case java.nio.file.AccessDeniedException denied -> "INPUT_ACCESS_DENIED";
            case java.nio.file.NoSuchFileException missing -> "INPUT_NOT_FOUND";
            case IOException io -> "INPUT_IO_ERROR";
            case ArtifactConflictException corrupt -> "INPUT_CORRUPT";
            default -> "INPUT_PREPARATION_FAILED";
        };
        release(current, now, expired(current, now) ? "PREPARATION_TIMEOUT" : reason);
    }

    public Lease markPrepared(String runId, String processorId, Lease expected) {
        var current = lock(runId, processorId, expected, "STARTING");
        if (current == null || current.attempt().gpu().preparedAt() != null) return null;
        var now = checkedTime(current);
        if (now == null) return null;
        changed(dao.markPrepared(new Transition(current.lease(), processorId, now, null,
                current.run().createdBy(), null, null, null, null)));
        return current.lease();
    }

    public String reserveContainerName(String runId, String processorId, Lease starting, DockerClient.Target target) {
        var job=lock(runId,processorId,starting,"STARTING");
        if(job==null || job.attempt().gpu().preparedAt()==null || checkedTime(job)==null) return null;
        store.name(target);
        return job.attempt().gpu().workRelativePath();
    }

    public void failContainerCreation(String runId, String processorId, Lease starting) {
        var job=lock(runId,processorId,starting,"STARTING");
        if(job!=null) release(job,dao.now(),"DOCKER_CREATE_FAILED");
    }

    public AttemptRow approveContainer(String runId, String processorId, Lease starting,
            DockerClient.Target target, String container) {
        var job=lock(runId,processorId,starting,"STARTING");
        if(job==null || !target.name().equals(job.attempt().gpu().executionGroupId())) return null;
        var now=checkedTime(job);
        if(now==null) return null;
        var deadline=now.plus(settings.timeout());
        changed(dao.startRunning(new Transition(job.lease(),processorId,now,deadline,
                job.run().createdBy(),target.name(),null,null,null)));
        store.approve(target,container,now,deadline);
        return dao.lockAttempt(starting.attemptId());
    }

    public AttemptRow approveNative(String runId, String processorId, Lease starting) {
        var job = lock(runId, processorId, starting, "STARTING");
        if (job == null || "DOCKER".equals(job.attempt().gpu().executionGroupType()) || job.attempt().gpu().preparedAt() == null) return null;
        var now = checkedTime(job);
        if (now == null) return null;
        var values = new Transition(job.lease(), processorId, now, now.plus(settings.timeout()),
                job.run().createdBy(), UUID.randomUUID().toString(), null, null, null);
        changed(dao.startRunning(values));
        changed(dao.assignGroup(values));
        return dao.lockAttempt(starting.attemptId());
    }

    public void recordProcess(AttemptRow attempt, Long pid, OffsetDateTime started) {
        var current=dao.lockAttempt(attempt.attemptId());
        if(current==null || !"RUNNING".equals(current.status()) || current.gpu()==null
                || !java.util.Objects.equals(current.gpu().executionGroupId(),attempt.gpu().executionGroupId())) return;
        var values=new java.util.HashMap<String,Object>();
        values.put("attemptId",attempt.attemptId());values.put("groupId",attempt.gpu().executionGroupId());
        values.put("pid",pid);values.put("started",started);values.put("now",dao.now());
        dao.recordProcess(values);
    }

    public boolean endUnstarted(String runId, String processorId, Lease expected, boolean expiry) {
        if(!"RESERVED".equals(expected.state()) && !"STARTING".equals(expected.state())) return false;
        if(dao.lockRun(runId)==null) return false;
        var processor=dao.lockProcessor(processorId);
        if(processor==null || !runId.equals(processor.runId()) || !"RUNNING".equals(processor.status())) return false;
        if(dao.lockLeasedDevice(expected.gpuUuid())==null) return false;
        var lease=dao.lockLease(expected.leaseId());
        if(lease==null || !expected.state().equals(lease.state())
                || !expected.rowVersion().equals(lease.rowVersion())) return false;
        var attempt=dao.lockAttempt(lease.attemptId());
        if(attempt==null || !processorId.equals(attempt.processorRunId()) || !"RUNNING".equals(attempt.status())
                || attempt.gpu()==null || attempt.gpu().executionGroupId()!=null && !"DOCKER".equals(attempt.gpu().executionGroupType())) return false;
        var now=dao.now();
        var deadline="RESERVED".equals(lease.state())?lease.reservationDeadlineAt():lease.preparationDeadlineAt();
        if(expiry && (deadline==null || deadline.isAfter(now))) return false;
        boolean retry=(!expiry || "RESERVED".equals(lease.state()))
                && processor.waitingDeadlineAt()!=null && processor.waitingDeadlineAt().isAfter(now);
        String reason=expiry?("RESERVED".equals(lease.state())?"RESERVATION_EXPIRED":"PREPARATION_TIMEOUT"):"OWNER_CRASHED";
        var value=new Transition(lease,processorId,now,null,"0",null,reason,
                "PREPARATION_TIMEOUT".equals(reason)?"TIMED_OUT":"FAILED",retry?"WAITING":"FAILED");
        changed(dao.releaseUnstarted(value));
        events.publishEvent(new GpuAllocationQueue.GpuAvailableEvent());
        changed(dao.failUnstarted(value));
        changed(dao.endProcessor(value));
        return true;
    }

    private Job lock(String runId, String processorId, Lease expected, String state) {
        if (!state.equals(expected.state()) || !instances.current().instanceId().equals(expected.ownerInstanceId()))
            return null;
        var run = dao.lockRun(runId);
        if (run == null) return null;
        var processor = dao.lockProcessor(processorId);
        if (processor == null || !runId.equals(processor.runId()) || !"RUNNING".equals(processor.status())) return null;
        if (dao.lockLeasedDevice(expected.gpuUuid()) == null) return null;
        var lease = dao.lockLease(expected.leaseId());
        if (lease == null || !state.equals(lease.state()) || lease.releasedAt() != null
                || !lease.rowVersion().equals(expected.rowVersion()) || !lease.gpuUuid().equals(expected.gpuUuid())
                || !lease.ownerInstanceId().equals(expected.ownerInstanceId())
                || !lease.attemptId().equals(expected.attemptId())) return null;
        var attempt = dao.lockAttempt(lease.attemptId());
        if (attempt == null || !processorId.equals(attempt.processorRunId()) || !"RUNNING".equals(attempt.status()))
            return null;
        var gpu = attempt.gpu();
        if (gpu == null || !lease.ownerInstanceId().equals(gpu.ownerInstanceId()) || gpu.executionGroupId() != null && !"DOCKER".equals(gpu.executionGroupType())
                || !settings.workRootKey().equals(gpu.workRootKey())) return null;
        return new Job(run, processor, lease, attempt);
    }

    private OffsetDateTime checkedTime(Job job) {
        if (!"RUNNING".equals(job.run().status()) || !admission.pipelineAllowsStart(job.run().runId())
                || job.attempt().gpu().terminationRequestedAt() != null) {
            release(job, dao.now(), "START_CANCELLED");
            return null;
        }
        try {
            admission.checkAccess(job.run());
        } catch (AccessDeniedException denied) {
            release(job, dao.now(), "PERMISSION_DENIED");
            return null;
        }
        var now = dao.now();
        if (!expired(job, now)) return now;
        release(job, now, "RESERVED".equals(job.lease().state()) ? "RESERVATION_EXPIRED" : "PREPARATION_TIMEOUT");
        return null;
    }

    private boolean expired(Job job, OffsetDateTime now) {
        var lease = job.lease();
        var deadline = "RESERVED".equals(lease.state()) ? lease.reservationDeadlineAt() : lease.preparationDeadlineAt();
        return !deadline.isAfter(now);
    }

    private void release(Job job, OffsetDateTime now, String reason) {
        boolean retry = "RESERVATION_EXPIRED".equals(reason) && job.processor().waitingDeadlineAt().isAfter(now);
        var values = new Transition(job.lease(), job.processor().processorRunId(), now, null, "0", null,
                reason, "PREPARATION_TIMEOUT".equals(reason) ? "TIMED_OUT" : "FAILED", retry ? "WAITING" : "FAILED");
        changed(dao.releaseUnstarted(values));
        events.publishEvent(new GpuAllocationQueue.GpuAvailableEvent());
        changed(dao.failUnstarted(values));
        changed(dao.endProcessor(values));
    }

    private static void changed(int count) {
        if (count != 1) throw new IllegalStateException("GPU 실행 상태가 변경되어 전이를 취소했습니다.");
    }
}
