package com.imageaiplatform.stage.service;

import com.imageaiplatform.stage.domain.GpuLeaseRows.Lease;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.List;
import java.util.concurrent.*;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.concurrent.DelegatingSecurityContextRunnable;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/** 큐 변경, 할당 및 만료는 모두 한 스레드에서 직렬화한다. 임대 중의 신호도 다음 작업으로 남는다. */
@Service
public class GpuAllocationQueue {
    public record GpuAvailableEvent() {}
    public record WaitingCancelled(List<String> stageRunIds) {}

    private static final class Request {
        final String runId, processorId, attemptId;
        final SecurityContext context=SecurityContextHolder.createEmptyContext();
        final CompletableFuture<Lease> result=new CompletableFuture<>();
        ScheduledFuture<?> timeout;

        Request(String runId,String processorId,String attemptId) {
            this.runId=runId;
            this.processorId=processorId;
            this.attemptId=attemptId;
            context.setAuthentication(SecurityContextHolder.getContext().getAuthentication());
        }
    }

    private final GpuLeaseService admission;
    private final ApplicationEventPublisher events;
    private final ArrayDeque<Request> queue=new ArrayDeque<>();
    private final ScheduledThreadPoolExecutor consumer=new ScheduledThreadPoolExecutor(1,
            Thread.ofPlatform().daemon().name("gpu-admission-").factory());
    private volatile boolean waiting;

    public GpuAllocationQueue(GpuLeaseService admission,ApplicationEventPublisher events) {
        this.admission=admission;
        this.events=events;
        consumer.setRemoveOnCancelPolicy(true);
    }

    public CompletableFuture<Lease> submit(String runId,String processorId,String attemptId) {
        var request=new Request(runId,processorId,attemptId);
        consumer.execute(()->{
            try {
                var delay=admission.begin(runId,processorId);
                if(!delay.isPositive()) {
                    request.result.complete(null);
                    return;
                }
                schedule(request,delay);
                queue.addLast(request);
                if(queue.size()==1) drain();
            } catch(RuntimeException failure) {
                request.result.completeExceptionally(failure);
            }
        });
        return request.result;
    }

    // 반납은 커밋 이후, 복구 스케줄러의 비트랜잭션 신호는 즉시 전달한다.
    @TransactionalEventListener(phase=TransactionPhase.AFTER_COMMIT,fallbackExecution=true)
    public void available(GpuAvailableEvent event) {
        consumer.execute(this::drain);
    }

    public void recoverAvailability() {
        if(waiting && admission.available())events.publishEvent(new GpuAvailableEvent());
    }

    @TransactionalEventListener(phase=TransactionPhase.AFTER_COMMIT)
    public void cancelled(WaitingCancelled event) {
        consumer.execute(()->{
            var head=queue.peekFirst();
            queue.removeIf(request->{
                if(!event.stageRunIds().contains(request.runId))return false;
                request.timeout.cancel(false);
                request.result.complete(null);
                return true;
            });
            if(head!=queue.peekFirst())drain();
        });
    }

    private void drain() {
        waiting=false;
        while(!queue.isEmpty()) {
            var head=queue.getFirst();
            new DelegatingSecurityContextRunnable(()->{
                try {
                    var decision=admission.reserve(head.runId,head.processorId,head.attemptId);
                    if(Boolean.TRUE.equals(decision.waiting())) {
                        waiting=true;
                        return;
                    }
                    head.result.complete(decision.lease());
                } catch(RuntimeException failure) {
                    head.result.completeExceptionally(failure);
                }
            },head.context).run();
            if(waiting)return;
            queue.removeFirst();
            head.timeout.cancel(false);
        }
    }

    private void schedule(Request request,Duration delay) {
        request.timeout=consumer.schedule(()->expire(request),delay.toNanos(),TimeUnit.NANOSECONDS);
    }

    private void expire(Request request) {
        try {
            var remaining=admission.expire(request.runId,request.processorId);
            if(remaining.isPositive()) {
                schedule(request,remaining);
                return;
            }
            request.result.complete(null);
        } catch(RuntimeException failure) {
            request.result.completeExceptionally(failure);
        }
        boolean first=queue.peekFirst()==request;
        queue.remove(request);
        if(first)drain();
    }

    @PreDestroy public void close() { consumer.shutdownNow(); }
}
