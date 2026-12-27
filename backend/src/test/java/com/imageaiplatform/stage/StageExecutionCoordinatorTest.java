package com.imageaiplatform.stage;

import com.imageaiplatform.stage.domain.StageDefinition;
import com.imageaiplatform.stage.domain.StageDefinition.*;
import com.imageaiplatform.stage.domain.StageExecutionCoordinator;
import com.imageaiplatform.stage.domain.StageExecutionCoordinator.NodeResult;
import com.imageaiplatform.stage.domain.StageExecutionProperties;
import com.imageaiplatform.stage.domain.StageExecutionProperties.PluginLogging;
import com.imageaiplatform.stage.domain.StageExecutionProperties.ProcessGroup;
import com.imageaiplatform.stage.domain.StageExecutionProperties.ProcessGroupMode;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import static org.assertj.core.api.Assertions.*;

class StageExecutionCoordinatorTest {
    StageExecutionCoordinator coordinator(int count) {
        var duration = Duration.ofMinutes(1);
        var settings = new StageExecutionProperties(null, null, null, count, java.nio.file.Path.of("plugins"), List.of(),
                duration, duration, duration, duration, 1, new PluginLogging("INFO", 100L, null),
                new ProcessGroup(ProcessGroupMode.AUTO, duration, duration), "work");
        return new StageExecutionCoordinator(settings);
    }
    StageDefinition graph(List<String> keys,String[][] links){
        var nodes=keys.stream().map(k->new ProcessorNode(k,"p",k,null,Map.<String,Object>of())).toList();
        var edges=Arrays.stream(links).map(e->new Edge(e[0],"out",e[1],"in")).toList();
        return new StageDefinition(1,0L,null,List.of(),nodes,edges,List.of(),List.of());
    }
    @Test void overlapsBranchesAndWaitsForEveryImmediatePredecessor() {
        var coordinator=coordinator(2);var branchStarted=new CountDownLatch(2);var running=new AtomicInteger();var peak=new AtomicInteger();
        var d=graph(List.of("A","B","C","E","F","D"),new String[][]{{"A","B"},{"A","C"},{"B","E"},{"C","F"},{"E","D"},{"F","D"}});
        try {
            var result=coordinator.execute(d,(key,outputs)->{
                int active=running.incrementAndGet();peak.accumulateAndGet(active,Math::max);
                try {
                    for(var edge:d.processorEdges())if(edge.targetProcessorNodeKey().equals(key))assertThat(outputs).containsEntry(List.of(edge.sourceProcessorNodeKey(),"out"),"artifact-"+edge.sourceProcessorNodeKey());
                    if(key.equals("B")||key.equals("C")){branchStarted.countDown();assertThat(branchStarted.await(3,TimeUnit.SECONDS)).isTrue();}
                    return new NodeResult(Map.of("out","artifact-"+key),null);
                }catch(InterruptedException e){throw new RuntimeException(e);}finally{running.decrementAndGet();}
            });
            assertThat(result.error()).isNull();assertThat(result.outputs()).hasSize(6);assertThat(peak.get()).isEqualTo(2);
        }finally{coordinator.close();}
    }
    @Test void failureDrainsSubmittedSiblingAndNeverStartsJoin()throws Exception{
        var coordinator=coordinator(2);var caller=Executors.newSingleThreadExecutor();
        var siblingStarted=new CountDownLatch(1);var siblingRelease=new CountDownLatch(1);var failed=new CountDownLatch(1);
        var executed=ConcurrentHashMap.<String>newKeySet();
        try {
            var future=caller.submit(()->coordinator.execute(graph(List.of("B","C","D"),new String[][]{{"B","D"},{"C","D"}}),(key,outputs)->{
                executed.add(key);
                try {
                    if(key.equals("B")){assertThat(siblingStarted.await(3,TimeUnit.SECONDS)).isTrue();failed.countDown();return new NodeResult(Map.of(),"failed B");}
                    if(key.equals("C")){siblingStarted.countDown();assertThat(siblingRelease.await(3,TimeUnit.SECONDS)).isTrue();}
                    return new NodeResult(Map.of("out",key),null);
                }catch(InterruptedException e){throw new RuntimeException(e);}
            }));
            assertThat(failed.await(3,TimeUnit.SECONDS)).isTrue();assertThat(future.isDone()).isFalse();
            siblingRelease.countDown();assertThat(future.get(3,TimeUnit.SECONDS).error()).isEqualTo("failed B");assertThat(executed).containsExactlyInAnyOrder("B","C");
        }finally{siblingRelease.countDown();caller.shutdownNow();coordinator.close();}
    }
    @Test void sharesServerConcurrencyLimitAndDoesNotLeakAuthenticationBetweenCalls()throws Exception{
        var coordinator=coordinator(1);var callers=Executors.newFixedThreadPool(2);var entered=new CountDownLatch(1);var release=new CountDownLatch(1);var active=new AtomicInteger();var peak=new AtomicInteger();
        try {
            var one=callers.submit(()->{
                SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated("alpha",null,List.of()));
                try {return coordinator.execute(graph(List.of("one"),new String[][]{}),(key,outputs)->{
                    assertThat(SecurityContextHolder.getContext().getAuthentication().getName()).isEqualTo("alpha");peak.accumulateAndGet(active.incrementAndGet(),Math::max);entered.countDown();
                    try{assertThat(release.await(3,TimeUnit.SECONDS)).isTrue();}catch(InterruptedException e){throw new RuntimeException(e);}finally{active.decrementAndGet();}
                    return new NodeResult(Map.of(),null);
                });}finally{SecurityContextHolder.clearContext();}
            });
            assertThat(entered.await(3,TimeUnit.SECONDS)).isTrue();
            var two=callers.submit(()->{
                SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated("beta",null,List.of()));
                try {return coordinator.execute(graph(List.of("two"),new String[][]{}),(key,outputs)->{
                    assertThat(SecurityContextHolder.getContext().getAuthentication().getName()).isEqualTo("beta");peak.accumulateAndGet(active.incrementAndGet(),Math::max);active.decrementAndGet();return new NodeResult(Map.of(),null);
                });}finally{SecurityContextHolder.clearContext();}
            });
            release.countDown();assertThat(one.get(3,TimeUnit.SECONDS).error()).isNull();assertThat(two.get(3,TimeUnit.SECONDS).error()).isNull();assertThat(peak.get()).isEqualTo(1);
            SecurityContextHolder.clearContext();
            assertThat(coordinator.execute(graph(List.of("anonymous"),new String[][]{}),(key,outputs)->{assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();return new NodeResult(Map.of(),null);}).error()).isNull();
        }finally{release.countDown();callers.shutdownNow();coordinator.close();SecurityContextHolder.clearContext();}
    }
}
