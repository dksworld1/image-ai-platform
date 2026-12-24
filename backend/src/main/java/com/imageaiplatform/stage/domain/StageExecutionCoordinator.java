package com.imageaiplatform.stage.domain;

import jakarta.annotation.PreDestroy;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BiFunction;
import java.util.function.Supplier;
import org.springframework.security.concurrent.DelegatingSecurityContextCallable;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/** 한 서버 안에서 완료된 선행 노드의 결과를 모아 다음 노드를 제출합니다. */
@Component
public class StageExecutionCoordinator {
    public record NodeResult(Map<String,String> outputs, String error) {}
    public record Result(Map<List<String>,String> outputs, String error) {}
    private record Completed(String key, NodeResult result) {}
    private final ExecutorService executor;
    private final ExecutorService orchestration=Executors.newVirtualThreadPerTaskExecutor();
    private final Integer parallelism;

    public StageExecutionCoordinator(StageExecutionProperties settings) {
        parallelism=settings.maxParallelProcessors();
        executor=Executors.newFixedThreadPool(parallelism,
                Thread.ofPlatform().daemon().name("stage-processor-",0).factory());
    }

    public Result execute(StageDefinition definition,
            BiFunction<String,Map<List<String>,String>,NodeResult> task) {
        var remaining=new LinkedHashMap<String,Integer>();
        var parents=new HashMap<String,Set<String>>();var children=new HashMap<String,Set<String>>();
        definition.processorNodes().forEach(n->remaining.put(n.key(),0));
        for(var edge:definition.processorEdges()) {
            parents.computeIfAbsent(edge.targetProcessorNodeKey(),k->new HashSet<>()).add(edge.sourceProcessorNodeKey());
            children.computeIfAbsent(edge.sourceProcessorNodeKey(),k->new LinkedHashSet<>()).add(edge.targetProcessorNodeKey());
        }
        parents.forEach((node,predecessors)->remaining.put(node,predecessors.size()));
        var ready=new ArrayDeque<String>();remaining.forEach((key,count)->{if(count==0)ready.add(key);});
        var results=new HashMap<List<String>,String>();
        var completion=new ExecutorCompletionService<Completed>(executor);
        var authentication=SecurityContextHolder.getContext().getAuthentication();
        int active=0,finished=0;String failure=null;boolean interrupted=false;
        while(!ready.isEmpty()||active>0) {
            while(failure==null&&active<parallelism&&!ready.isEmpty()) {
                var key=ready.remove();var committed=Map.copyOf(results);
                // 각 작업마다 별도 컨텍스트를 만들고, 풀 스레드의 이전 컨텍스트는 finally에서 복원합니다.
                var context=SecurityContextHolder.createEmptyContext();context.setAuthentication(authentication);
                try {
                    completion.submit(new DelegatingSecurityContextCallable<>(
                        ()->new Completed(key,task.apply(key,committed)),context));active++;
                }catch(RejectedExecutionException e){failure="프로세서 실행기에 작업을 제출할 수 없습니다.";}
            }
            if(active==0)break;
            try {
                var done=completion.take().get();active--;finished++;
                if(done.result()==null||done.result().error()!=null) {
                    if(failure==null)failure=done.result()==null?"프로세서 실행 결과가 없습니다.":done.result().error();
                    continue;
                }
                done.result().outputs().forEach((port,id)->results.put(List.of(done.key(),port),id));
                if(failure==null)for(var child:children.getOrDefault(done.key(),Set.of()))
                    if(remaining.merge(child,-1,Integer::sum)==0)ready.add(child);
            }catch(InterruptedException e){interrupted=true;if(failure==null)failure="스테이지 조정 대기가 중단됐습니다.";}
            catch(ExecutionException|CancellationException e){active--;finished++;if(failure==null)failure="프로세서 실행 작업이 실패했습니다.";}
        }
        // 실패해도 이미 제출한 형제 작업을 모두 기다린 뒤 전체 실행을 종료합니다.
        if(interrupted)Thread.currentThread().interrupt();
        if(failure==null&&finished!=definition.processorNodes().size())failure="모든 노드의 선행 조건을 충족할 수 없습니다.";
        return new Result(Map.copyOf(results),failure);
    }

    /** 준비 작업과 GPU 실행의 수명을 분리한다. 완료 대기는 호출 스레드에서만 수행한다. */
    public Result executeAsync(StageDefinition definition,
            BiFunction<String,Map<List<String>,String>,CompletionStage<NodeResult>> task) {
        var remaining=new LinkedHashMap<String,Integer>();
        var parents=new HashMap<String,Set<String>>();
        var children=new HashMap<String,Set<String>>();
        definition.processorNodes().forEach(n->remaining.put(n.key(),0));
        for(var edge:definition.processorEdges()) {
            parents.computeIfAbsent(edge.targetProcessorNodeKey(),k->new HashSet<>()).add(edge.sourceProcessorNodeKey());
            children.computeIfAbsent(edge.sourceProcessorNodeKey(),k->new LinkedHashSet<>()).add(edge.targetProcessorNodeKey());
        }
        parents.forEach((node,predecessors)->remaining.put(node,predecessors.size()));
        var ready=new ArrayDeque<String>();
        remaining.forEach((key,count)->{if(count==0)ready.add(key);});
        var results=new HashMap<List<String>,String>();
        var completed=new LinkedBlockingQueue<Completed>();
        var authentication=SecurityContextHolder.getContext().getAuthentication();
        int active=0,finished=0;
        String failure=null;
        boolean interrupted=false;
        while(!ready.isEmpty()||active>0) {
            while(failure==null&&!ready.isEmpty()) {
                var key=ready.remove();
                var committed=Map.copyOf(results);
                var context=SecurityContextHolder.createEmptyContext();
                context.setAuthentication(authentication);
                try {
                    executor.submit(new DelegatingSecurityContextCallable<>(()->{
                        try {
                            task.apply(key,committed).whenComplete((result,error)->
                                completed.add(new Completed(key,error==null?result:new NodeResult(Map.of(),"프로세서 실행 작업이 실패했습니다."))));
                        } catch(RuntimeException error) {
                            completed.add(new Completed(key,new NodeResult(Map.of(),"프로세서 실행 작업이 실패했습니다.")));
                        }
                        return null;
                    },context));
                    active++;
                } catch(RejectedExecutionException error) {
                    failure="프로세서 실행기에 작업을 제출할 수 없습니다.";
                }
            }
            if(active==0)break;
            try {
                var done=completed.take(); active--; finished++;
                if(done.result()==null||done.result().error()!=null) {
                    if(failure==null)failure=done.result()==null?"프로세서 실행 결과가 없습니다.":done.result().error();
                    continue;
                }
                done.result().outputs().forEach((port,id)->results.put(List.of(done.key(),port),id));
                if(failure==null)for(var child:children.getOrDefault(done.key(),Set.of()))
                    if(remaining.merge(child,-1,Integer::sum)==0)ready.add(child);
            } catch(InterruptedException error) {
                interrupted=true;
                if(failure==null)failure="스테이지 조정 대기가 중단됐습니다.";
            }
        }
        if(interrupted)Thread.currentThread().interrupt();
        if(failure==null&&finished!=definition.processorNodes().size())failure="모든 노드의 선행 조건을 충족할 수 없습니다.";
        return new Result(Map.copyOf(results),failure);
    }

    public <T> CompletableFuture<T> submit(Supplier<T> task) {
        var result=new CompletableFuture<T>();
        var context=SecurityContextHolder.createEmptyContext();
        context.setAuthentication(SecurityContextHolder.getContext().getAuthentication());
        executor.submit(new DelegatingSecurityContextCallable<>(()->{
            try { result.complete(task.get()); }
            catch(Throwable failure) { result.completeExceptionally(failure); }
            return null;
        },context));
        return result;
    }

    public void dispatch(Runnable task) {
        var context=SecurityContextHolder.createEmptyContext();
        context.setAuthentication(SecurityContextHolder.getContext().getAuthentication());
        orchestration.execute(new org.springframework.security.concurrent.DelegatingSecurityContextRunnable(task,context));
    }

    @PreDestroy public void close(){orchestration.shutdownNow();executor.shutdown();}
}
