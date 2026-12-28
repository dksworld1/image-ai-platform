package com.imageaiplatform.stage.service;

import com.imageaiplatform.stage.dao.DockerAttemptDao.Job;
import com.imageaiplatform.stage.dao.DockerAttemptDao;
import com.imageaiplatform.stage.dao.GpuLeaseDao;
import com.imageaiplatform.stage.domain.*;
import com.imageaiplatform.stage.domain.StageExecutionRows.*;
import java.io.IOException;
import java.time.Duration;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class DockerAttemptService {
    private static final org.slf4j.Logger log=LoggerFactory.getLogger(DockerAttemptService.class);
    private final DockerClient client;
    private final ExecutionRuntimeSelector claim;
    private final DockerAttemptDao store;
    private final GpuLeaseDao dao;
    private final JavaInstanceRegistry instances;
    private final JavaInstanceLiveness liveness;
    private final GpuInputPreparation inputs;
    private final GpuExecutionEvidence evidence;
    private final StageExecutionProperties settings;
    private final DockerAttemptTransactionService transitions;
    private final Duration absence,interval;
    private final int observations;

    public DockerAttemptService(ExecutionRuntimeSelector claim,DockerClient client,DockerAttemptDao store,GpuLeaseDao dao,
            JavaInstanceRegistry instances,JavaInstanceLiveness liveness,GpuInputPreparation inputs,
            GpuExecutionEvidence evidence,StageExecutionProperties settings,
            DockerAttemptTransactionService transitions,
            @Value("${app.stage-execution.docker.cleanup.absence-confirmation-duration:24h}") Duration absence,
            @Value("${app.stage-execution.docker.cleanup.absence-confirmation-count:3}") int observations,
            @Value("${app.stage-execution.recovery-interval}") Duration interval) {
        this.claim=claim; this.client=client; this.store=store; this.dao=dao; this.instances=instances;
        this.liveness=liveness; this.inputs=inputs; this.evidence=evidence; this.settings=settings;
        this.transitions=transitions;
        if(!absence.isPositive() || observations<1) throw new IllegalArgumentException("Docker 정리 기준 오류");
        this.absence=absence; this.observations=observations; this.interval=interval;
    }

    public GpuAttemptRow cpuInfo(String run,String id) {
        var owner=instances.current();
        String os=System.getProperty("os.name").startsWith("Windows")?"WINDOWS":"LINUX";
        return new GpuAttemptRow(owner.hostId(),owner.instanceId(),null,os,"DOCKER",null,null,null,
                dao.now().plus(settings.preparationTimeout()),null,null,settings.workRootKey(),run+"/"+id,null);
    }

    public void launchCpu(RunRow run,String processor,String id,PythonScriptRunner.Launch launch) {
        try {
            var attempt=dao.lockAttempt(id);
            inputs.prepare(run,dao.lockProcessor(processor),attempt,null);
            var target=client.plan(id,launch,null);
            transitions.reserveName(id, target);
            var container=client.create(target,launch,evidence.directory(attempt),null);
            transitions.approve(id, target, container);
            client.start(store.job(id).target());
        } catch(IOException | RuntimeException failure) {
            log.warn("CPU Docker 준비 또는 시작 확인 실패 {}",id,failure);
            transitions.failPreparation(id);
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
            if(dead || !j.deadline().isAfter(now)) transitions.expirePreparation(id, dead);
            return;
        }
        if(!watcher && !dead && j.requested()==null && j.deadline().isAfter(now)) return;
        var attempt=dao.lockAttempt(id);
        var result=evidence.inspect(attempt,null,null,now);
        if(result.stopped()) {
            transitions.finishCpu(id, result);
        } else if(result.timedOut() || j.requested()!=null || "RESTARTING".equals(result.reason())) {
            transitions.requestTermination(id);
            try { closeStart(attempt); client.stop(j.target()); }
            catch(RuntimeException failure) { log.warn("Docker 종료 재시도 {}",id,failure); }
        }
    }

    private void closeStart(AttemptRow attempt) {
        try { claim.closeReady(attempt); }
        catch(IOException unavailable) { log.warn("시작권 재확인 {}",attempt.attemptId()); }
    }

    public int sweep(String host) {
        var root=settings.workRootKey();
        var pending=store.pending(host,root);
        for(String id:pending) {
            try {
                var job=store.job(id);
                if("STARTING".equals(job.status()) || "RUNNING".equals(job.status())) reconcileCpu(job,false);
                else cleanup(id);
            } catch(RuntimeException failure) { log.warn("Docker 시도 재확인 {}",id,failure); }
        }
        int checked=pending.size();
        if(!store.hasAbsent(host,root)) return checked;
        for(String name:client.managed()) {
            for(String id:store.rediscovered(host,root,name)) {
                checked++;
                cleanup(id);
            }
        }
        return checked;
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
                transitions.observeMissing(id, job, now, confirm);
                return;
            }
            transitions.observePresent(id, c);
            if("created".equals(c.state())) {
                closeStart(dao.lockAttempt(id));
            }
            if(client.remove(job.target(),c)) transitions.markRemoved(id, c);
        } catch(RuntimeException unavailable) {
            transitions.resetObservations(id);
            log.warn("Docker 정리 재시도 {}",id,unavailable);
        }
    }
}
