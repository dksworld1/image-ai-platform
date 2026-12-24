package com.imageaiplatform.stage.service;

import com.imageaiplatform.stage.domain.GpuProcessGroup;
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
import org.springframework.security.concurrent.DelegatingSecurityContextRunnable;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.dao.TransientDataAccessException;

/** 준비와 결과 확정은 프로세서 풀, 실제 OS 실행 대기는 GPU 풀에서 처리한다. */
@Service
public class GpuNodeExecutor {
    private final GpuLeaseService admission;
    private final GpuExecutionService execution;
    private final GpuCompletionService completion;
    private final GpuProcessGroup groups;
    private final GpuLeaseDao leases;
    private final StageExecutionDao runs;
    private final StageExecutionCoordinator processors;
    private final StageExecutionProperties settings;
    private final ExecutorService gpu;
    private final ScheduledExecutorService retries=Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("gpu-admission-").factory());

    public GpuNodeExecutor(GpuLeaseService admission,GpuExecutionService execution,GpuCompletionService completion,
            GpuProcessGroup groups,GpuLeaseDao leases,StageExecutionDao runs,StageExecutionCoordinator processors,
            StageExecutionProperties settings) {
        this.admission=admission; this.execution=execution; this.completion=completion; this.groups=groups;
        this.leases=leases; this.runs=runs; this.processors=processors; this.settings=settings;
        gpu=Executors.newFixedThreadPool(settings.maxParallelGpuJobs(),
                Thread.ofPlatform().daemon().name("stage-gpu-").factory());
    }

    public CompletableFuture<NodeResult> submit(String runId,String processorId,PythonScriptRunner.Launch launch,
            Function<String,NodeResult> finalizeOutput) {
        var result=new CompletableFuture<NodeResult>();
        reserve(runId,processorId,UUID.randomUUID().toString(),launch,finalizeOutput,result);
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
                    result.complete(new NodeResult(Map.of(),"GPU 임대 대기가 종료되었습니다."));
                    return;
                }
                var context=SecurityContextHolder.getContext();
                retries.schedule(new DelegatingSecurityContextRunnable(()->processors.submit(()->{
                    reserve(runId,processorId,attemptId,launch,finalizeOutput,result); return null;
                }).exceptionally(error->{result.completeExceptionally(error);return null;}),context),1,TimeUnit.SECONDS);
                return;
            }
            var prepared=execution.prepare(runId,processorId,lease.get());
            if(prepared.isEmpty()) {
                result.complete(new NodeResult(Map.of(),"GPU 실행 준비가 종료되었습니다."));
                return;
            }
            var context=SecurityContextHolder.getContext();
            gpu.submit(new DelegatingSecurityContextRunnable(()->{
                try {
                    var authorized=execution.authorizeStart(runId,processorId,prepared.get());
                    if(authorized.isEmpty()) {
                        result.complete(new NodeResult(Map.of(),"GPU 실행 승인이 취소되었습니다."));
                        return;
                    }
                    var attempt=authorized.get();
                    try {
                        groups.start(attempt,launch,Duration.between(leases.now(),attempt.gpu().executionDeadlineAt()));
                        execution.recordProcess(attempt,groups.inspect(attempt,launch.executable(),Duration.ZERO).mainPid());
                    } catch(IOException | RuntimeException uncertain) {
                        // 시작 명령의 응답이 없어도 그룹이 생성되었을 수 있다. 종료 증거로 판정한다.
                    }
                    watch(runId,attempt,launch,finalizeOutput,result);
                } catch(InterruptedException interrupted) {
                    Thread.currentThread().interrupt(); result.completeExceptionally(interrupted);
                } catch(RuntimeException failure) { result.completeExceptionally(failure); }
            },context));
        } catch(RuntimeException failure) { result.completeExceptionally(failure); }
    }

    /** 이미 RUNNING으로 커밋된 시도는 다시 시작하지 않고 기존 그룹만 감시한다. */
    public CompletableFuture<NodeResult> resume(String runId,AttemptRow attempt,PythonScriptRunner.Launch launch,
            Function<String,NodeResult> finalizeOutput) {
        var result=new CompletableFuture<NodeResult>();
        var context=SecurityContextHolder.getContext();
        gpu.submit(new DelegatingSecurityContextRunnable(()->{
            try { watch(runId,attempt,launch,finalizeOutput,result); }
            catch(InterruptedException interrupted) {
                Thread.currentThread().interrupt(); result.completeExceptionally(interrupted);
            } catch(RuntimeException failure) { result.completeExceptionally(failure); }
        },context));
        return result;
    }

    private void watch(String runId,AttemptRow attempt,PythonScriptRunner.Launch launch,
            Function<String,NodeResult> finalizeOutput,CompletableFuture<NodeResult> result) throws InterruptedException {
                    var attemptId=attempt.attemptId();
                    while(!Thread.currentThread().isInterrupted()) {
                        var outcome=completion.reconcile(runId,attempt,launch.executable());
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
