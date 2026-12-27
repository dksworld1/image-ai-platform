package com.imageaiplatform.stage.service;

import com.imageaiplatform.stage.dao.GpuLeaseDao;
import com.imageaiplatform.stage.domain.GpuLeaseRows.Lease;
import com.imageaiplatform.stage.domain.GpuLeaseRows.Transition;
import com.imageaiplatform.stage.domain.ExecutionRuntimeSelector;
import com.imageaiplatform.stage.domain.StageExecutionRows.AttemptRow;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class GpuCompletionService {
    public enum Outcome { PENDING, FINALIZING, FAILED }
    private final GpuLeaseDao dao;
    private final GpuExecutionEvidence evidence;
    private final ExecutionRuntimeSelector groups;
    private final TransactionTemplate transaction;
    private final com.imageaiplatform.stage.dao.DockerAttemptDao docker;

    public GpuCompletionService(GpuLeaseDao dao, GpuExecutionEvidence evidence, ExecutionRuntimeSelector groups,com.imageaiplatform.stage.dao.DockerAttemptDao docker,
            @Qualifier("appTransactionManager") PlatformTransactionManager manager) {
        this.dao=dao; this.docker=docker;
        this.evidence=evidence;
        this.groups=groups;
        this.transaction=new TransactionTemplate(manager);
    }

    /** 실행기와 스케줄러가 같은 절차를 사용한다. 그룹 조회 중에는 행을 잠그지 않는다. */
    public Outcome reconcile(String runId, AttemptRow snapshot) {
        String executable=snapshot.gpu().monitorExecutable();
        if(executable==null) executable="python"; // V56 이전 Windows Job 조회용. systemd는 사용하지 않는다.
        var lease=dao.leaseForAttempt(snapshot.attemptId());
        if(lease==null || !"RUNNING".equals(lease.state())) return Outcome.PENDING;
        var decision=evidence.inspect(snapshot,lease,executable,dao.now());
        if(!decision.stopped()) {
            if("RESTARTING".equals(decision.reason()) || decision.timedOut() || snapshot.gpu().terminationRequestedAt()!=null) {
                boolean requested=Boolean.TRUE.equals(transaction.execute(tx->{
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
                }));
                if(requested) {
                    try {
                        groups.closeReady(snapshot);
                    } catch(java.io.IOException | RuntimeException unavailable) {
                        // 시작권 미확인 상태에서는 종료를 요청하되 반납하지 않는다.
                    }
                    try { groups.runtime(snapshot).stop(snapshot,executable); }
                    catch(RuntimeException unavailable) { /* 다음 주기에 재확인한다. */ }
                }
            }
            return Outcome.PENDING;
        }
        return transaction.execute(tx->{
            var current=lock(runId,snapshot,lease);
            if(current==null) return Outcome.PENDING;
            var now=dao.now();
            var transition=new Transition(lease,current.processorRunId(),now,decision.finishedAt(),"0",null,
                    decision.reason(),decision.timedOut()?"TIMED_OUT":"FAILED","FAILED");
            if(dao.releaseRunning(transition)!=1) throw new IllegalStateException("임대 반납 경합");
            if(decision.success()) {
                changed(dao.finalizeAttempt(transition));
                changed(dao.finalizeProcessor(transition));
                return Outcome.FINALIZING;
            }
            changed(dao.failRunning(transition));
            changed(dao.endProcessor(transition));
            return Outcome.FAILED;
        });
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
