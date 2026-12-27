package com.imageaiplatform.stage.service;

import com.imageaiplatform.stage.dao.GpuLeaseDao;
import com.imageaiplatform.stage.dao.StageExecutionDao;
import com.imageaiplatform.stage.dao.DockerAttemptDao;
import com.imageaiplatform.stage.dao.DockerAttemptDao.Job;
import com.imageaiplatform.stage.domain.*;
import com.imageaiplatform.stage.domain.StageExecutionRows.*;
import java.io.IOException;
import java.time.Duration;
import java.util.Objects;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class DockerAttemptService {
    private static final org.slf4j.Logger log=LoggerFactory.getLogger(DockerAttemptService.class);
    private final DockerClient client;
    private final ExecutionRuntimeSelector claim;
    private final DockerAttemptDao store;
    private final GpuLeaseDao dao;
    private final StageExecutionDao runs;
    private final JavaInstanceRegistry instances;
    private final JavaInstanceLiveness liveness;
    private final GpuInputPreparation inputs;
    private final GpuExecutionEvidence evidence;
    private final StageExecutionProperties settings;
    private final GpuLeaseService admission;
    private final TransactionTemplate tx;
    private final Duration absence,interval;
    private final int observations;

    public DockerAttemptService(ExecutionRuntimeSelector claim,DockerClient client,DockerAttemptDao store,GpuLeaseDao dao,StageExecutionDao runs,
            JavaInstanceRegistry instances,JavaInstanceLiveness liveness,GpuInputPreparation inputs,
            GpuExecutionEvidence evidence,StageExecutionProperties settings,GpuLeaseService admission,
            @Qualifier("appTransactionManager") PlatformTransactionManager manager,
            @Value("${app.stage-execution.docker.cleanup.absence-confirmation-duration:24h}") Duration absence,
            @Value("${app.stage-execution.docker.cleanup.absence-confirmation-count:3}") int observations,
            @Value("${app.stage-execution.recovery-interval}") Duration interval) {
        this.claim=claim; this.client=client; this.store=store; this.dao=dao; this.runs=runs; this.instances=instances;
        this.liveness=liveness; this.inputs=inputs; this.evidence=evidence; this.settings=settings;
        this.admission=admission; this.tx=new TransactionTemplate(manager);
        if(!absence.isPositive() || observations<1) throw new IllegalArgumentException("Docker 정리 기준 오류");
        this.absence=absence; this.observations=observations; this.interval=interval;
    }

    public GpuAttemptRow cpuInfo(String run,String id) {
        var owner=instances.current();
        String os=System.getProperty("os.name").startsWith("Windows")?"WINDOWS":"LINUX";
        return new GpuAttemptRow(owner.hostId(),owner.instanceId(),null,os,"DOCKER",null,null,null,
                dao.now().plus(settings.preparationTimeout()),null,null,settings.workRootKey(),run+"/"+id,null);
    }

    private Job lockCpu(String id) {
        var job=store.job(id);
        dao.lockRun(job.run());
        var processor=dao.lockProcessor(job.processor());
        if(!Boolean.FALSE.equals(processor.useGpu()) || job.target().lease()!=null)
            throw new IllegalStateException("CPU 실행이 아닙니다.");
        dao.lockAttempt(id);
        return store.job(id);
    }

    private void prepareCheck(Job j) {
        if(!"STARTING".equals(j.status()) || !instances.current().instanceId().equals(j.owner())
                || !j.deadline().isAfter(dao.now()) || !admission.pipelineAllowsStart(j.run()))
            throw new IllegalStateException("CPU 실행 준비가 종료되었습니다.");
        var run=runs.run(j.run());
        if(!"RUNNING".equals(run.status())) throw new IllegalStateException("스테이지 종료");
        admission.checkAccess(run);
    }

    public void launchCpu(RunRow run,String processor,String id,PythonScriptRunner.Launch launch) {
        try {
            var attempt=dao.lockAttempt(id);
            inputs.prepare(run,dao.lockProcessor(processor),attempt,null);
            var target=client.plan(id,launch,null);
            tx.executeWithoutResult(status->{ prepareCheck(lockCpu(id)); store.name(target); });
            var container=client.create(target,launch,evidence.directory(attempt),null);
            tx.executeWithoutResult(status->{
                var j=lockCpu(id);
                prepareCheck(j);
                if(!target.equals(j.target())) throw new IllegalStateException("컨테이너 변경");
                var now=dao.now();
                store.approve(target,container,now,now.plus(settings.timeout()));
            });
            client.start(store.job(id).target());
        } catch(IOException | RuntimeException failure) {
            log.warn("CPU Docker 준비 또는 시작 확인 실패 {}",id,failure);
            tx.executeWithoutResult(status->{
                var j=lockCpu(id);
                if("STARTING".equals(j.status())) store.endCpu(j,"FAILED","DOCKER_PREPARATION_FAILED",dao.now());
            });
        }
    }

    public boolean awaitCpu(String id) {
        while(true) {
            try {
                var j=store.job(id);
                if(!"RUNNING".equals(j.status()) && !"STARTING".equals(j.status())) return "FINALIZING".equals(j.status());
                reconcileCpu(j,true);
            } catch(org.springframework.dao.TransientDataAccessException failure) {
                log.warn("Docker CPU 상태 확인 재시도 {}",id,failure);
            }
            try { Thread.sleep(500); }
            catch(InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("CPU 감시가 중단되었습니다.",interrupted);
            }
        }
    }

    private void reconcileCpu(Job j,boolean watcher) {
        String id=j.target().attempt();
        var now=dao.now();
        boolean dead=liveness.confirmedDead(dao.instance(j.owner()),instances.current());
        if("STARTING".equals(j.status())) {
            if(dead || !j.deadline().isAfter(now)) tx.executeWithoutResult(status->{
                var current=lockCpu(id);
                if("STARTING".equals(current.status())) store.endCpu(current,dead?"FAILED":"TIMED_OUT",
                        dead?"OWNER_CRASHED":"PREPARATION_TIMEOUT",dao.now());
            });
            return;
        }
        if(!watcher && !dead && j.requested()==null && j.deadline().isAfter(now)) return;
        var attempt=dao.lockAttempt(id);
        var result=evidence.inspect(attempt,null,null,now);
        if(result.stopped()) {
            tx.executeWithoutResult(status->{
                var current=lockCpu(id);
                if("RUNNING".equals(current.status())) store.endCpu(current,
                        result.success()?"FINALIZING":result.timedOut()?"TIMED_OUT":"FAILED",
                        result.success()?null:result.reason(),result.finishedAt());
            });
        } else if(result.timedOut() || j.requested()!=null || "RESTARTING".equals(result.reason())) {
            tx.executeWithoutResult(status->{
                if("RUNNING".equals(lockCpu(id).status())) store.terminate(id,dao.now());
            });
            try { closeStart(attempt); client.stop(j.target()); }
            catch(RuntimeException failure) { log.warn("Docker 종료 재시도 {}",id,failure); }
        }
    }

    private void closeStart(AttemptRow attempt) {
        try { claim.closeReady(attempt); }
        catch(IOException unavailable) { log.warn("시작권 재확인 {}",attempt.attemptId()); }
    }

    public void sweep(String host) {
        var root=settings.workRootKey();
        for(String id:store.pending(host,root)) {
            try {
                var job=store.job(id);
                if("STARTING".equals(job.status()) || "RUNNING".equals(job.status())) reconcileCpu(job,false);
                else cleanup(id);
            } catch(RuntimeException failure) { log.warn("Docker 시도 재확인 {}",id,failure); }
        }
        if(!store.hasAbsent(host,root)) return;
        for(String name:client.managed()) {
            for(String id:store.rediscovered(host,root,name)) cleanup(id);
        }
    }

    public void cleanup(String id) {
        var job=store.job(id);
        if(job.target().name()==null || "RUNNING".equals(job.status()) || "STARTING".equals(job.status())
                || "REMOVED".equals(job.reason())) return;
        try {
            var c=client.inspect(job.target());
            if("absent".equals(c.state())) {
                if(job.reason()!=null) return;
                var now=dao.now();
                if(job.checked()!=null && now.isBefore(job.checked().plus(interval))) return;
                boolean confirm=job.since()!=null && !now.isBefore(job.since().plus(absence))
                        && job.count()+1>=observations && "absent".equals(client.inspect(job.target()).state());
                tx.executeWithoutResult(status->{
                    dao.lockAttempt(id);
                    var current=store.job(id);
                    if(current.reason()!=null || !Objects.equals(job.checked(),current.checked())
                            || !job.target().equals(current.target())) return;
                    if(confirm) store.cleaned(id,null,now,false);
                    else store.observe(id,now,job.since()==null?now:job.since(),job.count()+1);
                });
                return;
            }
            tx.executeWithoutResult(status->{
                dao.lockAttempt(id);
                var current=store.job(id);
                if("ABSENT_CONFIRMED".equals(current.reason())) store.reopen(id,c.id());
                else if(current.reason()==null && current.since()!=null) store.observe(id,dao.now(),null,0);
            });
            if("created".equals(c.state())) {
                closeStart(dao.lockAttempt(id));
            }
            if(client.remove(job.target(),c)) tx.executeWithoutResult(status->{
                dao.lockAttempt(id);
                if(store.job(id).reason()==null) store.cleaned(id,c.id(),dao.now(),true);
            });
        } catch(RuntimeException unavailable) {
            tx.executeWithoutResult(status->{
                dao.lockAttempt(id);
                if(store.job(id).reason()==null) store.observe(id,dao.now(),null,0);
            });
            log.warn("Docker 정리 재시도 {}",id,unavailable);
        }
    }
}
