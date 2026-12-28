package com.imageaiplatform.stage.service;

import com.imageaiplatform.stage.domain.ExecutionRuntimeSelector;
import com.imageaiplatform.stage.domain.PythonScriptRunner;
import com.imageaiplatform.stage.domain.StageExecutionCoordinator;
import com.imageaiplatform.stage.domain.StageExecutionProperties;
import com.imageaiplatform.stage.domain.StageExecutionRows.AttemptRow;
import com.imageaiplatform.stage.domain.StageExecutionCoordinator.NodeResult;
import com.imageaiplatform.stage.dao.StageExecutionDao;
import com.imageaiplatform.stage.dao.GpuLeaseDao;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.concurrent.DelegatingSecurityContextRunnable;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.dao.TransientDataAccessException;

/** 준비와 결과 확정은 프로세서 풀, 실제 OS 실행 대기는 GPU 풀에서 처리한다. */
@Service
public class GpuNodeExecutor {
    private static final Logger log = LoggerFactory.getLogger(GpuNodeExecutor.class);
    private final GpuLeaseService admission;
    private final GpuExecutionService execution;
    private final GpuCompletionService completion;
    private final ExecutionRuntimeSelector groups;
    private final GpuLeaseDao leases;
    private final StageExecutionDao runs;
    private final StageExecutionCoordinator processors;
    private final StageExecutionProperties settings;
    private final ExecutorService gpu;
    private final ScheduledExecutorService retries=Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("gpu-admission-").factory());

    public GpuNodeExecutor(GpuLeaseService admission,GpuExecutionService execution,GpuCompletionService completion,
            ExecutionRuntimeSelector groups,GpuLeaseDao leases,StageExecutionDao runs,StageExecutionCoordinator processors,
            StageExecutionProperties settings) {
        this.admission=admission; this.execution=execution; this.completion=completion; this.groups=groups;
        this.leases=leases; this.runs=runs; this.processors=processors; this.settings=settings;
        gpu=Executors.newFixedThreadPool(settings.maxParallelGpuJobs(),
                Thread.ofPlatform().daemon().name("stage-gpu-").factory());
    }

    public CompletableFuture<NodeResult> submit(String runId,String processorId,PythonScriptRunner.Launch launch,
            Function<String,NodeResult> finalizeOutput) {
        var result=new CompletableFuture<NodeResult>();
        var attemptId=UUID.randomUUID().toString();
        log.debug("[실행] GPU 임대 요청 | stageRunId={} processorRunId={} attemptId={}",runId,processorId,attemptId);
        reserve(runId,processorId,attemptId,launch,finalizeOutput,result);
        return result;
    }

    private void reserve(String runId,String processorId,String attemptId,PythonScriptRunner.Launch launch,
            Function<String,NodeResult> finalizeOutput,CompletableFuture<NodeResult> result) {
        try {
            var lease=admission.reserve(runId,processorId,attemptId,settings.workRootKey());
            if(lease.isEmpty()) {
                var processor=runs.processors(runId).stream().filter(p->p.processorRunId().equals(processorId)).findFirst().orElse(null);
                if(processor==null || !"WAITING".equals(processor.status()) || processor.waitingDeadlineAt()==null
                        || !processor.waitingDeadlineAt().isAfter(leases.now())) {
                    log.debug("[실행] GPU 미할당으로 대기 종료 | processorRunId={} attemptId={}",processorId,attemptId);
                    result.complete(new NodeResult(Map.of(),"GPU 임대 대기가 종료되었습니다."));
                    return;
                }
                var context=SecurityContextHolder.getContext();
                retries.schedule(new DelegatingSecurityContextRunnable(()->processors.submit(()->{
                    reserve(runId,processorId,attemptId,launch,finalizeOutput,result); return null;
                }).exceptionally(error->{result.completeExceptionally(error);return null;}),context),1,TimeUnit.SECONDS);
                return;
            }
            log.debug("[실행] GPU 임대 완료, 작업 디렉터리와 입력 준비 | attemptId={} leaseId={} gpuUuid={} reservedMiB={}",
                    attemptId,lease.get().leaseId(),lease.get().gpuUuid(),lease.get().reservedMib());
            var prepared=execution.prepare(runId,processorId,lease.get());
            if(prepared.isEmpty()) {
                log.debug("[실행] GPU 실행 준비 중단 | attemptId={}",attemptId);
                result.complete(new NodeResult(Map.of(),"GPU 실행 준비가 종료되었습니다."));
                return;
            }
            var context=SecurityContextHolder.getContext();
            gpu.submit(new DelegatingSecurityContextRunnable(()->{
                try {
                    var authorized=execution.authorizeStart(runId,processorId,prepared.get(),launch);
                    if(authorized.isEmpty()) {
                        log.debug("[실행] GPU 실행 승인 취소 | attemptId={}",attemptId);
                        result.complete(new NodeResult(Map.of(),"GPU 실행 승인이 취소되었습니다."));
                        return;
                    }
                    var attempt=authorized.get();
                    log.debug("[실행] GPU 실행 승인, 시작 요청 | attemptId={} groupType={} groupId={} deadline={}",
                            attemptId,attempt.gpu().executionGroupType(),attempt.gpu().executionGroupId(),attempt.gpu().executionDeadlineAt());
                    try {
                        groups.runtime(attempt).start(attempt,launch,Duration.between(leases.now(),attempt.gpu().executionDeadlineAt()));
                        if(launch.imageRef()==null) execution.recordProcess(attempt,groups.runtime(attempt).inspect(attempt,launch.executable(),Duration.ZERO).mainPid());
                    } catch(IOException | RuntimeException uncertain) {
                        // 시작 명령의 응답이 없어도 그룹이 생성되었을 수 있다. 종료 증거로 판정한다.
                        log.debug("[실행] GPU 시작 결과 미확인, 실행 그룹 감시 계속 | attemptId={} cause={}",attemptId,uncertain.getClass().getSimpleName());
                    }
                    watch(runId,attempt,finalizeOutput,result);
                } catch(InterruptedException interrupted) {
                    Thread.currentThread().interrupt(); result.completeExceptionally(interrupted);
                } catch(RuntimeException failure) { result.completeExceptionally(failure); }
            },context));
        } catch(RuntimeException failure) { result.completeExceptionally(failure); }
    }

    /** 이미 RUNNING으로 커밋된 시도는 다시 시작하지 않고 기존 그룹만 감시한다. */
    public CompletableFuture<NodeResult> resume(String runId,AttemptRow attempt,
            Function<String,NodeResult> finalizeOutput) {
        var result=new CompletableFuture<NodeResult>();
        var context=SecurityContextHolder.getContext();
        gpu.submit(new DelegatingSecurityContextRunnable(()->{
            try { watch(runId,attempt,finalizeOutput,result); }
            catch(InterruptedException interrupted) {
                Thread.currentThread().interrupt(); result.completeExceptionally(interrupted);
            } catch(RuntimeException failure) { result.completeExceptionally(failure); }
        },context));
        return result;
    }

    private void watch(String runId,AttemptRow attempt,
            Function<String,NodeResult> finalizeOutput,CompletableFuture<NodeResult> result) throws InterruptedException {
                    var attemptId=attempt.attemptId();
                    while(!Thread.currentThread().isInterrupted()) {
                        var outcome=completion.reconcile(runId,attempt);
                        if(outcome==GpuCompletionService.Outcome.FAILED) {
                            result.complete(new NodeResult(Map.of(),"GPU 실행에 실패했습니다."));
                            return;
                        }
                        if(outcome==GpuCompletionService.Outcome.FINALIZING) {
                            finish(attemptId,finalizeOutput,result);
                            return;
                        }
                        Thread.sleep(1000);
                        // 다른 감시 경로가 먼저 반납했으면 해당 시도의 확정 상태를 따른다.
                        var actual=leases.leaseForAttempt(attemptId);
                        if(actual!=null && "RELEASED".equals(actual.state())) {
                            var row=leases.lockAttempt(attemptId);
                            if(row!=null && "FINALIZING".equals(row.status())) {
                                finish(attemptId,finalizeOutput,result);
                            } else result.complete(new NodeResult(Map.of(),"GPU 실행에 실패했습니다."));
                            return;
                        }
                    }
                    result.completeExceptionally(new InterruptedException());
    }

    public CompletableFuture<NodeResult> finalizeExisting(String attemptId,Function<String,NodeResult> finalizeOutput) {
        var result=new CompletableFuture<NodeResult>();
        finish(attemptId,finalizeOutput,result);
        return result;
    }

    private void finish(String attemptId,Function<String,NodeResult> output,CompletableFuture<NodeResult> result) {
        var context=SecurityContextHolder.getContext();
        processors.submit(()->output.apply(attemptId)).whenComplete((value,error)->{
            if(error==null) { result.complete(value); return; }
            Throwable cause=error;
            while(cause instanceof CompletionException && cause.getCause()!=null) cause=cause.getCause();
            if(cause instanceof java.io.UncheckedIOException || cause instanceof TransientDataAccessException) {
                try {
                    retries.schedule(new DelegatingSecurityContextRunnable(()->finish(attemptId,output,result),context),
                            5,TimeUnit.SECONDS);
                } catch(RejectedExecutionException stopped) { result.completeExceptionally(stopped); }
            } else result.completeExceptionally(cause);
        });
    }

    @PreDestroy public void close() { retries.shutdownNow(); gpu.shutdownNow(); }
}
