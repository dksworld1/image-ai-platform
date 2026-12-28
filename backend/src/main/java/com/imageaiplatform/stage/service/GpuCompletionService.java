package com.imageaiplatform.stage.service;

import com.imageaiplatform.stage.dao.GpuLeaseDao;
import com.imageaiplatform.stage.domain.ExecutionRuntimeSelector;
import com.imageaiplatform.stage.domain.StageExecutionRows.AttemptRow;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class GpuCompletionService {
    private static final Logger log = LoggerFactory.getLogger(GpuCompletionService.class);
    private final GpuLeaseDao dao;
    private final GpuExecutionEvidence evidence;
    private final ExecutionRuntimeSelector groups;
    private final GpuCompletionTransactionService completion;

    public GpuCompletionService(GpuLeaseDao dao,
            GpuExecutionEvidence evidence,
            ExecutionRuntimeSelector groups,
            GpuCompletionTransactionService completion) {
        this.dao = dao;
        this.evidence = evidence;
        this.groups = groups;
        this.completion = completion;
    }

    public enum Outcome { PENDING, FINALIZING, FAILED }

    /** 실행기와 스케줄러가 같은 절차를 사용한다. 그룹 조회 중에는 행을 잠그지 않는다. */
    public Outcome reconcile(String runId, AttemptRow snapshot) {
        String executable=snapshot.gpu().monitorExecutable();
        if(executable==null) executable="python"; // V56 이전 Windows Job 조회용. systemd는 사용하지 않는다.
        var lease=dao.leaseForAttempt(snapshot.attemptId());
        if(lease==null || !"RUNNING".equals(lease.state())) return Outcome.PENDING;
        var decision=evidence.inspect(snapshot,lease,executable,dao.now());
        if(!decision.stopped()) {
            if("RESTARTING".equals(decision.reason()) || decision.timedOut() || snapshot.gpu().terminationRequestedAt()!=null) {
                boolean requested=completion.requestTermination(runId, snapshot, lease, decision);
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
        var outcome=completion.finish(runId, snapshot, lease, decision);
        if(outcome!=Outcome.PENDING)
            log.debug("[실행] GPU 임대 반납 완료 | attemptId={} leaseId={} status={} reason={}",
                    snapshot.attemptId(),lease.leaseId(),outcome,decision.reason());
        return outcome;
    }
}
