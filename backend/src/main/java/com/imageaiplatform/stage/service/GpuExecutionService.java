package com.imageaiplatform.stage.service;

import com.imageaiplatform.stage.domain.DockerClient;
import com.imageaiplatform.stage.domain.GpuLeaseRows.Lease;
import com.imageaiplatform.stage.domain.PythonScriptRunner;
import com.imageaiplatform.stage.domain.StageExecutionProperties;
import com.imageaiplatform.stage.domain.StageExecutionRows.*;
import java.io.IOException;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class GpuExecutionService {
    private final GpuExecutionTransactionService transitions;
    private final GpuInputPreparation inputs;
    private final StageExecutionProperties settings;
    private final DockerClient docker;

    public GpuExecutionService(GpuExecutionTransactionService transitions,
            GpuInputPreparation inputs,
            StageExecutionProperties settings,
            DockerClient docker) {
        this.transitions = transitions;
        this.inputs = inputs;
        this.settings = settings;
        this.docker = docker;
    }

    @Transactional(value="appTransactionManager", propagation=Propagation.NOT_SUPPORTED)
    public Optional<Lease> prepare(String runId, String processorId, Lease reserved) {
        var job = transitions.beginPreparation(runId, processorId, reserved);
        if (job == null) return Optional.empty();

        // 복사 중 기한이 지나거나 다른 경로에서 정리할 수 있으므로 완료 시 소유권을 다시 확인한다.
        try {
            inputs.prepare(job.run(), job.processor(), job.attempt(), job.lease());
        } catch (IOException | RuntimeException failure) {
            transitions.failPreparation(runId, processorId, job.lease(), failure);
            return Optional.empty();
        }
        return Optional.ofNullable(transitions.markPrepared(runId, processorId, job.lease()));
    }

    @Transactional(value="appTransactionManager", propagation=Propagation.NOT_SUPPORTED)
    public Optional<AttemptRow> authorizeStart(String runId,String processorId,Lease starting,PythonScriptRunner.Launch launch) {
        if(launch.imageRef()==null) return Optional.ofNullable(transitions.approveNative(runId, processorId, starting));
        DockerClient.Target target;
        String container;
        try {
            target=docker.plan(starting.attemptId(),launch,starting);
            var relative=transitions.reserveContainerName(runId, processorId, starting, target);
            if(relative==null) return Optional.empty();
            var work=settings.workDirectory().toRealPath().resolve(relative);
            if(!work.toRealPath().equals(work)) throw new IOException("작업 경로 변경");
            container=docker.create(target,launch,work,starting);
        } catch(IOException | RuntimeException error) {
            transitions.failContainerCreation(runId, processorId, starting);
            return Optional.empty();
        }
        return Optional.ofNullable(transitions.approveContainer(runId, processorId, starting, target, container));
    }

    /** GPU 작업을 받은 워커만 호출한다. 커밋해서 반환된 그룹 ID로만 OS 시작을 시도한다. */
    @Transactional(value="appTransactionManager", propagation=Propagation.NOT_SUPPORTED)
    public Optional<AttemptRow> authorizeStart(String runId, String processorId, Lease starting) {
        return Optional.ofNullable(transitions.approveNative(runId, processorId, starting));
    }

    /** 소유 JVM 종료를 확인한 복구자만 호출한다. 이전 준비자의 지연 갱신은 임대 버전으로 차단한다. */
    public boolean recoverUnstarted(String runId, String processorId, Lease expected) {
        return transitions.endUnstarted(runId,processorId,expected,false);
    }

    public void recordProcess(AttemptRow attempt,Long pid) {
        if(pid==null || pid<=0) return;
        var started=ProcessHandle.of(pid).flatMap(p->p.info().startInstant())
                .map(i->i.atOffset(java.time.ZoneOffset.UTC).truncatedTo(java.time.temporal.ChronoUnit.MICROS)).orElse(null);
        if(started==null) return;
        transitions.recordProcess(attempt, pid, started);
    }

    public boolean expireUnstarted(String runId,String processorId,Lease expected) {
        return transitions.endUnstarted(runId,processorId,expected,true);
    }
}
