package com.imageaiplatform.stage.service;

import com.imageaiplatform.stage.dao.GpuLeaseDao;
import com.imageaiplatform.stage.domain.StageExecutionProperties;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.stereotype.Component;

/** 학습·추론 행을 잠근 트랜잭션 안에서 준비 선점 값을 확정한다. */
@Component
public class ModelPreparation {
    private final JavaInstanceRegistry instances;
    private final JavaInstanceLiveness liveness;
    private final GpuLeaseDao clock;
    private final StageExecutionProperties settings;

    public ModelPreparation(JavaInstanceRegistry instances,JavaInstanceLiveness liveness,GpuLeaseDao clock,
            StageExecutionProperties settings) {
        this.instances=instances;this.liveness=liveness;this.clock=clock;this.settings=settings;
    }
    public OffsetDateTime now() { return clock.now(); }

    public boolean resumable(String status,String owner,OffsetDateTime deadline) {
        return "QUEUED".equals(status) || ("PREPARING".equals(status) && deadline!=null
                && (!deadline.isAfter(now()) || (owner!=null && liveness.confirmedDead(clock.instance(owner),instances.current()))));
    }

    public String claim(String id,String actor,String status,String owner,String previous,OffsetDateTime deadline,
            Function<Map<String,Object>,Integer> update,Function<Map<String,Object>,Integer> fail) {
        if(!resumable(status,owner,deadline)) return null;
        var now=now();
        var values=new HashMap<String,Object>();
        values.put("id",id);values.put("actor",actor);values.put("now",now);values.put("previous",previous);
        if("PREPARING".equals(status) && !deadline.isAfter(now)) {
            values.put("preparation",previous);values.put("error","입력 준비 제한 시간을 초과했습니다.");
            fail.apply(values);
            return null;
        }
        String preparation=UUID.randomUUID().toString();
        values.put("owner",instances.current().instanceId());values.put("preparation",preparation);
        values.put("deadline","QUEUED".equals(status)?now.plus(settings.inputPreparationTimeout()):deadline);
        return update.apply(values)==1?preparation:null;
    }

    public Map<String,Object> values(String id,String actor,String preparation) {
        var values=new HashMap<String,Object>();
        values.put("id",id);values.put("actor",actor);values.put("preparation",preparation);values.put("now",now());
        return values;
    }

    public boolean retryable(Throwable failure) {
        for(Throwable cause=failure;cause!=null;cause=cause.getCause()) {
            if(cause instanceof java.nio.file.NoSuchFileException || cause instanceof java.nio.file.AccessDeniedException)
                return false;
            if(cause instanceof org.springframework.dao.TransientDataAccessException) return true;
        }
        for(Throwable cause=failure;cause!=null;cause=cause.getCause())
            if(cause instanceof java.io.IOException) return true;
        return false;
    }

    public boolean waitForRetry(OffsetDateTime deadline) {
        if(deadline==null || !deadline.isAfter(now().plusSeconds(1))) return false;
        try { Thread.sleep(1000); return true; }
        catch(InterruptedException interrupted) { Thread.currentThread().interrupt(); return false; }
    }
}
