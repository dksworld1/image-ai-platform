package com.imageaiplatform.stage.service;

import com.imageaiplatform.stage.dao.DockerAttemptDao.Job;
import com.imageaiplatform.stage.dao.DockerAttemptDao;
import com.imageaiplatform.stage.dao.GpuLeaseDao;
import com.imageaiplatform.stage.dao.StageExecutionDao;
import com.imageaiplatform.stage.domain.*;
import java.time.OffsetDateTime;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional("appTransactionManager")
public class DockerAttemptTransactionService {
    private final DockerAttemptDao store;
    private final GpuLeaseDao dao;
    private final StageExecutionDao runs;
    private final JavaInstanceRegistry instances;
    private final StageExecutionProperties settings;
    private final GpuReservationService admission;

    public DockerAttemptTransactionService(DockerAttemptDao store,
            GpuLeaseDao dao,
            StageExecutionDao runs,
            JavaInstanceRegistry instances,
            StageExecutionProperties settings,
            GpuReservationService admission) {
        this.store = store;
        this.dao = dao;
        this.runs = runs;
        this.instances = instances;
        this.settings = settings;
        this.admission = admission;
    }

    private Job lockCpu(String id) {
        var job=store.job(id);
        dao.lockRun(job.run());
        var processor=dao.lockProcessor(job.processor());
        if(!Boolean.FALSE.equals(processor.useGpu()) || job.target().lease()!=null)
            throw new IllegalStateException("CPU 실행이 아닙니다.");
        return store.lockJob(id);
    }

    private void prepareCheck(Job j) {
        if(!"STARTING".equals(j.status()) || !instances.current().instanceId().equals(j.owner())
                || !j.deadline().isAfter(dao.now()) || !admission.pipelineAllowsStart(j.run()))
            throw new IllegalStateException("CPU 실행 준비가 종료되었습니다.");
        var run=runs.run(j.run());
        if(!"RUNNING".equals(run.status())) throw new IllegalStateException("스테이지 종료");
        admission.checkAccess(run);
    }

    public void reserveName(String id, DockerClient.Target target) {
        prepareCheck(lockCpu(id)); store.name(target);
    }

    public void approve(String id, DockerClient.Target target, String container) {
        var j=lockCpu(id);
        prepareCheck(j);
        if(!target.equals(j.target())) throw new IllegalStateException("컨테이너 변경");
        var now=dao.now();
        store.approve(target,container,now,now.plus(settings.timeout()));
    }

    public void failPreparation(String id) {
        var j=lockCpu(id);
        if("STARTING".equals(j.status())) store.endCpu(j,"FAILED","DOCKER_PREPARATION_FAILED",dao.now());
    }

    public void expirePreparation(String id, boolean dead) {
        var current=lockCpu(id);
        if("STARTING".equals(current.status())) store.endCpu(current,dead?"FAILED":"TIMED_OUT",
                dead?"OWNER_CRASHED":"PREPARATION_TIMEOUT",dao.now());
    }

    public void finishCpu(String id, GpuExecutionEvidence.Decision result) {
        var current=lockCpu(id);
        if("RUNNING".equals(current.status())) store.endCpu(current,
                result.success()?"FINALIZING":result.timedOut()?"TIMED_OUT":"FAILED",
                result.success()?null:result.reason(),result.finishedAt());
    }

    public void requestTermination(String id) {
        if("RUNNING".equals(lockCpu(id).status())) store.terminate(id,dao.now());
    }

    public void observeMissing(String id, Job job, OffsetDateTime now, boolean confirm) {
        var current=store.lockJob(id);
        if(current.reason()!=null || !Objects.equals(job.checked(),current.checked())
                || !job.target().equals(current.target())) return;
        if(confirm) store.cleaned(id,null,now,false);
        else store.observe(id,now,job.since()==null?now:job.since(),job.count()+1);
    }

    public void observePresent(String id, DockerClient.Container container) {
        var current=store.lockJob(id);
        if("ABSENT_CONFIRMED".equals(current.reason())) store.reopen(id,container.id());
        else if(current.reason()==null && current.since()!=null) store.observe(id,dao.now(),null,0);
    }

    public void markRemoved(String id, DockerClient.Container container) {
        if(store.lockJob(id).reason()==null) store.cleaned(id,container.id(),dao.now(),true);
    }

    public void resetObservations(Job job) {
        String id=job.target().attempt();
        var current=store.lockJob(id);
        if(current.reason()==null && Objects.equals(job.checked(),current.checked()) && job.target().equals(current.target()))
            store.observe(id,dao.now(),null,0);
    }
}
