package com.imageaiplatform.stage.dao;

import com.imageaiplatform.stage.domain.DockerClient.Target;
import java.time.OffsetDateTime;
import java.util.List;

public interface DockerAttemptDao {
    record Job(Target target,String run,String processor,String status,String owner,OffsetDateTime deadline,
                      OffsetDateTime requested,OffsetDateTime finished,String reason,OffsetDateTime since,
                      Integer count,OffsetDateTime checked,String error) {}

    Job job(String id);
    Job lockJob(String id);
    List<Job> pending(String host,String root);
    boolean hasAbsent(String host,String root);
    List<Job> rediscovered(String host,String root,List<String> names);
    void name(Target t);
    void approve(Target t,String id,OffsetDateTime now,OffsetDateTime deadline);
    void terminate(String id,OffsetDateTime now);
    void endCpu(Job j,String state,String reason,OffsetDateTime now);
    void observe(String id,OffsetDateTime now,OffsetDateTime since,int count);
    void cleaned(String id,String container,OffsetDateTime now,boolean removed);
    void reopen(String id,String container);
}
