package com.imageaiplatform.stage.service;

import com.imageaiplatform.stage.dao.DockerAttemptDao;
import com.imageaiplatform.stage.dao.GpuLeaseDao;
import com.imageaiplatform.stage.domain.GpuLeaseRows.Lease;
import com.imageaiplatform.stage.domain.GpuLeaseRows.Transition;
import com.imageaiplatform.stage.domain.StageExecutionRows.AttemptRow;
import com.imageaiplatform.stage.service.GpuCompletionService.Outcome;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional("appTransactionManager")
public class GpuCompletionTransactionService {
    private final GpuLeaseDao dao;
    private final DockerAttemptDao docker;
    private final org.springframework.context.ApplicationEventPublisher events;

    public GpuCompletionTransactionService(GpuLeaseDao dao,
            DockerAttemptDao docker, org.springframework.context.ApplicationEventPublisher events) {
        this.events=events;
        this.dao = dao;
        this.docker = docker;
    }

    public boolean requestTermination(String runId, AttemptRow snapshot, Lease lease, GpuExecutionEvidence.Decision decision) {
        var current=lock(runId,snapshot,lease);
        if(current==null) return false;
        if(current.gpu().terminationRequestedAt()!=null) return true;
        var now=dao.now();
        if("RESTARTING".equals(decision.reason())) {
            docker.terminate(current.attemptId(),now);
            return true;
        }
        return dao.requestTermination(new Transition(lease,current.processorRunId(),now,null,"0",
                null,null,null,null))==1;
    }

    public Outcome finish(String runId, AttemptRow snapshot, Lease lease, GpuExecutionEvidence.Decision decision) {
        var current=lock(runId,snapshot,lease);
        if(current==null) return Outcome.PENDING;
        var now=dao.now();
        var transition=new Transition(lease,current.processorRunId(),now,decision.finishedAt(),"0",null,
                decision.reason(),decision.timedOut()?"TIMED_OUT":"FAILED","FAILED");
        if(dao.releaseRunning(transition)!=1) throw new IllegalStateException("임대 반납 경합");
        events.publishEvent(new GpuAllocationQueue.GpuAvailableEvent());
        if(decision.success()) {
            changed(dao.finalizeAttempt(transition));
            changed(dao.finalizeProcessor(transition));
            return Outcome.FINALIZING;
        }
        changed(dao.failRunning(transition));
        changed(dao.endProcessor(transition));
        return Outcome.FAILED;
    }

    private AttemptRow lock(String runId,AttemptRow snapshot,Lease lease) {
        if(dao.lockRun(runId)==null) return null;
        var processor=dao.lockProcessor(snapshot.processorRunId());
        if(processor==null || !runId.equals(processor.runId()) || !"RUNNING".equals(processor.status())) return null;
        if(dao.lockLeasedDevice(lease.gpuUuid())==null) return null;
        var actual=dao.lockLease(lease.leaseId());
        if(actual==null || !"RUNNING".equals(actual.state()) || !Objects.equals(actual.rowVersion(),lease.rowVersion())
                || !actual.attemptId().equals(snapshot.attemptId())) return null;
        var current=dao.lockAttempt(snapshot.attemptId());
        if(current==null || !"RUNNING".equals(current.status()) || current.gpu()==null
                || !Objects.equals(current.gpu().executionGroupId(),snapshot.gpu().executionGroupId())) return null;
        return current;
    }

    private static void changed(int count) {
        if(count!=1) throw new IllegalStateException("GPU 실행 상태 전이에 실패했습니다.");
    }
}
