package com.imageaiplatform.stage.dao.impl;

import com.imageaiplatform.stage.dao.DockerAttemptDao;
import com.imageaiplatform.stage.domain.DockerClient.Target;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.session.SqlSession;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Repository;

@Repository
public class MyBatisDockerAttemptDao implements DockerAttemptDao {
    private final SqlSession session;

    public MyBatisDockerAttemptDao(@Qualifier("appSqlSessionTemplate") SqlSession session) {
        this.session=session;
    }

    @Override public Job job(String id) {
        return session.selectOne("dockerAttempt.job",id);
    }

    @Override public List<String> pending(String host,String root) {
        return session.selectList("dockerAttempt.pending",Map.of("host",host,"root",root));
    }

    @Override public boolean hasAbsent(String host,String root) {
        return Boolean.TRUE.equals(session.selectOne("dockerAttempt.hasAbsent",Map.of("host",host,"root",root)));
    }

    @Override public List<String> rediscovered(String host,String root,String name) {
        return session.selectList("dockerAttempt.rediscovered",Map.of("host",host,"root",root,"name",name));
    }

    private void update(String statement,Object value) {
        if(session.update("dockerAttempt."+statement,value)!=1)
            throw new IllegalStateException("Docker 실행 상태 변경 경합");
    }

    @Override public void name(Target target) { update("name",target); }

    @Override public void approve(Target target,String id,OffsetDateTime now,OffsetDateTime deadline) {
        update("approve",Map.of("target",target,"id",id,"now",now,"deadline",deadline));
    }

    @Override public void terminate(String id,OffsetDateTime now) {
        session.update("dockerAttempt.terminate",Map.of("id",id,"now",now));
    }

    private record CpuEnd(Job job,String state,String reason,OffsetDateTime now) {}
    @Override public void endCpu(Job job,String state,String reason,OffsetDateTime now) {
        var end=new CpuEnd(job,state,reason,now);
        update("endCpu",end);
        update("endProcessor",end);
    }

    private record Observation(String id,OffsetDateTime now,OffsetDateTime since,Integer count) {}
    @Override public void observe(String id,OffsetDateTime now,OffsetDateTime since,int count) {
        update("observe",new Observation(id,now,since,count));
    }

    private record Cleanup(String id,String container,OffsetDateTime now,Boolean removed) {}
    @Override public void cleaned(String id,String container,OffsetDateTime now,boolean removed) {
        update("cleaned",new Cleanup(id,container,now,removed));
    }

    @Override public void reopen(String id,String container) {
        update("reopen",Map.of("id",id,"container",container));
    }
}
