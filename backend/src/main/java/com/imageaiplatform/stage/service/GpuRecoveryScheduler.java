package com.imageaiplatform.stage.service;

import com.imageaiplatform.stage.dao.GpuLeaseDao;
import com.imageaiplatform.stage.dao.StageExecutionDao;
import com.imageaiplatform.stage.domain.StageExecutionProperties;
import com.imageaiplatform.training.service.ModelTrainingService;
import com.imageaiplatform.inference.service.ModelInferenceService;
import com.imageaiplatform.pipeline.service.PipelineExecutionService;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

/** 같은 호스트의 실행 증거를 주기적으로 확인하고 종료된 JVM의 스테이지를 이어간다. */
@Service
public class GpuRecoveryScheduler {
    private static final Logger log=LoggerFactory.getLogger(GpuRecoveryScheduler.class);
    private final JavaInstanceRegistry instances;
    private final JavaInstanceLiveness liveness;
    private final GpuLeaseDao leases;
    private final StageExecutionDao runs;
    private final GpuExecutionService execution;
    private final GpuCompletionService completion;
    private final StageExecutionService stages;
    private final ModelTrainingService training;
    private final ModelInferenceService inference;
    private final PipelineExecutionService pipelines;
    private final StageExecutionProperties settings;
    private final Duration interval;
    private final long logIntervalNanos;
    // 단일 스케줄러 스레드가 마지막 출력 이후의 점검 횟수를 누적한다.
    private long lastLogNanos, cycles, workNanos, gpuChecks, gpuReleased, dockerChecks;
    private long stageChecks, pipelineChecks, trainingChecks, inferenceChecks, interruptedCycles;
    private final DockerAttemptService docker;
    private final GpuAllocationQueue allocation;
    private final ScheduledExecutorService executor=Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("gpu-recovery-").factory());

    public GpuRecoveryScheduler(JavaInstanceRegistry instances,JavaInstanceLiveness liveness,GpuLeaseDao leases,
            StageExecutionDao runs,GpuExecutionService execution,GpuCompletionService completion,
            StageExecutionService stages,StageExecutionProperties settings,ModelTrainingService training,ModelInferenceService inference,
            PipelineExecutionService pipelines,DockerAttemptService docker,GpuAllocationQueue allocation,
            @Value("${app.stage-execution.recovery-interval}") Duration interval,
            @Value("${app.stage-execution.recovery-log-interval}") Duration logInterval) {
        this.instances=instances;this.liveness=liveness;this.leases=leases;this.runs=runs;
        this.execution=execution;this.completion=completion;this.stages=stages;this.settings=settings;
        this.training=training;this.inference=inference;this.pipelines=pipelines;
        if(!interval.isPositive()) throw new IllegalArgumentException("복구 주기는 양수여야 합니다.");
        if(logInterval.isNegative()) throw new IllegalArgumentException("복구 로그 출력 간격은 음수일 수 없습니다.");
        this.logIntervalNanos=logInterval.toNanos();
        this.interval=interval; this.docker=docker;
        this.allocation=allocation;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        executor.scheduleWithFixedDelay(this::cycle,0,interval.toMillis(),TimeUnit.MILLISECONDS);
    }

    void cycle() {
        long start=System.nanoTime();
        try {
            var current=instances.current();
            for(var item:runs.activeGpu(current.hostId(),settings.workRootKey())) {
                gpuChecks++;
                try {
                    var lease=leases.leaseForAttempt(item.attemptId());
                    var attempt=leases.lockAttempt(item.attemptId());
                    if(lease==null || attempt==null || attempt.gpu()==null) continue;
                    if("RESERVED".equals(lease.state()) || "STARTING".equals(lease.state())) {
                        boolean ownerDead=liveness.confirmedDead(leases.instance(lease.ownerInstanceId()),current);
                        boolean released=ownerDead
                                ? execution.recoverUnstarted(item.runId(),item.processorRunId(),lease)
                                : execution.expireUnstarted(item.runId(),item.processorRunId(),lease);
                        if(released) {
                            gpuReleased++;
                            log.debug("[실행] 미실행 GPU 임대 반납 | attemptId={} leaseId={} state={} reason={}",
                                    item.attemptId(),lease.leaseId(),lease.state(),ownerDead?"OWNER_CRASHED":"EXPIRED");
                        }
                    } else if("RUNNING".equals(lease.state())) {
                        // 살아 있는 실행기의 RUNNING 커밋 직후에는 OS 시작이 아직 진행 중일 수 있다.
                        if(attempt.gpu().terminationRequestedAt()==null && !liveness.confirmedDead(leases.instance(lease.ownerInstanceId()),current)
                                && attempt.gpu().executionDeadlineAt().isAfter(leases.now())) continue;
                        if(completion.reconcile(item.runId(),attempt)!=GpuCompletionService.Outcome.PENDING) gpuReleased++;
                    }
                } catch(RuntimeException failure) {
                    log.warn("GPU 시도 {} 복구를 다음 주기에 재확인합니다.",item.attemptId(),failure);
                }
            }
            try { dockerChecks+=docker.sweep(current.hostId()); }
            catch(RuntimeException failure) { log.warn("Docker 정리 주기 실패",failure); }
            for(var run:runs.recoverableRuns()) {
                stageChecks++;
                try { stages.recover(run); }
                catch(RuntimeException failure) { log.warn("스테이지 {} 복구를 재확인합니다.",run.runId(),failure); }
            }
            pipelineChecks+=pipelines.recoverPending();
            trainingChecks+=training.recoverPending();
            inferenceChecks+=inference.recoverPending();
            allocation.recoverAvailability();
        } catch(RuntimeException failure) {
            interruptedCycles++;
            log.warn("GPU 복구 주기를 완료할 수 없습니다.",failure);
        } finally {
            logActivity(start);
        }
    }

    private void logActivity(long start) {
        long now=System.nanoTime();
        cycles++;
        workNanos+=now-start;
        if(lastLogNanos!=0 && now-lastLogNanos<logIntervalNanos) return;
        log.debug("[스케줄러] 복구 점검 요약 | 주기={} 중단={} 작업시간Ms={} | 점검 건수 GPU={} Docker={} 스테이지={} 파이프라인={} 학습={} 추론={} | GPU 임대 반납={}",
                cycles,interruptedCycles,TimeUnit.NANOSECONDS.toMillis(workNanos),gpuChecks,dockerChecks,
                stageChecks,pipelineChecks,trainingChecks,inferenceChecks,gpuReleased);
        lastLogNanos=now;
        cycles=interruptedCycles=workNanos=gpuChecks=gpuReleased=dockerChecks=0;
        stageChecks=pipelineChecks=trainingChecks=inferenceChecks=0;
    }

    @PreDestroy public void close() { executor.shutdownNow(); }
}
