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
    private final ScheduledExecutorService executor=Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("gpu-recovery-").factory());

    public GpuRecoveryScheduler(JavaInstanceRegistry instances,JavaInstanceLiveness liveness,GpuLeaseDao leases,
            StageExecutionDao runs,GpuExecutionService execution,GpuCompletionService completion,
            StageExecutionService stages,StageExecutionProperties settings,ModelTrainingService training,ModelInferenceService inference,
            PipelineExecutionService pipelines,
            @Value("${app.stage-execution.recovery-interval}") Duration interval) {
        this.instances=instances;this.liveness=liveness;this.leases=leases;this.runs=runs;
        this.execution=execution;this.completion=completion;this.stages=stages;this.settings=settings;
        this.training=training;this.inference=inference;this.pipelines=pipelines;
        if(!interval.isPositive()) throw new IllegalArgumentException("복구 주기는 양수여야 합니다.");
        this.interval=interval;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        executor.scheduleWithFixedDelay(this::cycle,0,interval.toMillis(),TimeUnit.MILLISECONDS);
    }

    void cycle() {
        try {
            var current=instances.current();
            for(var item:runs.activeGpu(current.hostId(),settings.workRootKey())) {
                try {
                    var lease=leases.leaseForAttempt(item.attemptId());
                    var attempt=leases.lockAttempt(item.attemptId());
                    if(lease==null || attempt==null || attempt.gpu()==null) continue;
                    if("RESERVED".equals(lease.state()) || "STARTING".equals(lease.state())) {
                        if(liveness.confirmedDead(leases.instance(lease.ownerInstanceId()),current))
                            execution.recoverUnstarted(item.runId(),item.processorRunId(),lease);
                        else execution.expireUnstarted(item.runId(),item.processorRunId(),lease);
                    } else if("RUNNING".equals(lease.state())) {
                        // 살아 있는 실행기의 RUNNING 커밋 직후에는 OS 시작이 아직 진행 중일 수 있다.
                        if(!liveness.confirmedDead(leases.instance(lease.ownerInstanceId()),current)
                                && attempt.gpu().executionDeadlineAt().isAfter(leases.now())) continue;
                        var processor=leases.lockProcessor(item.processorRunId());
                        var plugin=processor==null?null:runs.plugin(processor.processorVersionId());
                        if(plugin==null) continue;
                        var runtime=settings.runtimes().stream().filter(r->r.runtimeRef().equals(plugin.runtimeRef())).findFirst();
                        if(runtime.isPresent()) completion.reconcile(item.runId(),attempt,runtime.get().executable());
                    }
                } catch(RuntimeException failure) {
                    log.warn("GPU 시도 {} 복구를 다음 주기에 재확인합니다.",item.attemptId(),failure);
                }
            }
            for(var run:runs.recoverableRuns()) {
                try { stages.recover(run); }
                catch(RuntimeException failure) { log.warn("스테이지 {} 복구를 재확인합니다.",run.runId(),failure); }
            }
            training.recoverPending();
            inference.recoverPending();
            pipelines.recoverPending();
        } catch(RuntimeException failure) {
            log.warn("GPU 복구 주기를 완료할 수 없습니다.",failure);
        }
    }

    @PreDestroy public void close() { executor.shutdownNow(); }
}
