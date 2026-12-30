package com.imageaiplatform.pipeline.dao.impl;

import com.imageaiplatform.pipeline.dao.PipelineExecutionDao;
import com.imageaiplatform.pipeline.domain.PipelineExecution.*;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.session.SqlSession;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Repository;

@Repository
public class MyBatisPipelineExecutionDao implements PipelineExecutionDao {
    private final SqlSession session;
    public MyBatisPipelineExecutionDao(@Qualifier("appSqlSessionTemplate") SqlSession session) { this.session=session; }
    public Run run(String id) { return session.selectOne("pipelineExecution.run",id); }
    public Run parentOfStage(String id) { return session.selectOne("pipelineExecution.parentOfStage",id); }
    public Run lock(String id) { return session.selectOne("pipelineExecution.lock",id); }
    public List<Run> recoverable() { return session.selectList("pipelineExecution.recoverable"); }
    public List<Input> inputs(String id) { return session.selectList("pipelineExecution.inputs",id); }
    public List<Stage> stages(String id) { return session.selectList("pipelineExecution.stages",id); }
    public List<Output> outputs(String id) { return session.selectList("pipelineExecution.outputs",id); }
    public void insert(Run row) { session.insert("pipelineExecution.insertRun",row); }
    public void insert(Input row) { session.insert("pipelineExecution.insertInput",row); }
    public void insert(Output row) { session.insert("pipelineExecution.insertOutput",row); }
    public void link(String runId,String pipelineRunId,String nodeId) {
        if(session.update("pipelineExecution.link",Map.of("runId",runId,"pipelineRunId",pipelineRunId,"nodeId",nodeId))!=1)
            throw new IllegalStateException("스테이지 실행 연결에 실패했습니다.");
    }
    public void finish(String id,String status,String error,OffsetDateTime now,String actor) {
        var values=new HashMap<String,Object>();
        values.put("id",id);values.put("status",status);values.put("error",error);values.put("now",now);values.put("actor",actor);
        session.update("pipelineExecution.finish",values);
    }
}
