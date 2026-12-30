package com.imageaiplatform.stage.dao.impl;

import com.imageaiplatform.stage.dao.GpuLeaseDao;
import com.imageaiplatform.stage.domain.GpuLeaseRows.Device;
import com.imageaiplatform.stage.domain.GpuLeaseRows.JavaInstance;
import com.imageaiplatform.stage.domain.GpuLeaseRows.Lease;
import com.imageaiplatform.stage.domain.GpuLeaseRows.Claim;
import com.imageaiplatform.stage.domain.GpuLeaseRows.Transition;
import com.imageaiplatform.stage.domain.StageExecutionRows.AttemptRow;
import com.imageaiplatform.stage.domain.GpuLeaseRows.Input;
import com.imageaiplatform.stage.domain.StageExecutionRows.RunRow;
import com.imageaiplatform.stage.domain.StageExecutionRows.ProcessorRunRow;
import java.time.OffsetDateTime;
import java.util.List;
import org.apache.ibatis.session.SqlSession;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Repository;

@Repository
public class MyBatisGpuLeaseDao implements GpuLeaseDao {
    private final SqlSession session;

    public MyBatisGpuLeaseDao(@Qualifier("appSqlSessionTemplate") SqlSession session) {
        this.session = session;
    }

    @Override public OffsetDateTime now() {
        return session.selectOne("gpuLease.now");
    }
    @Override public RunRow lockRun(String id) {
        return session.selectOne("gpuLease.lockRun", id);
    }
    @Override public ProcessorRunRow lockProcessor(String id) {
        return session.selectOne("gpuLease.lockProcessor", id);
    }
    @Override public List<Input> inputs(String id) {
        return session.selectList("gpuLease.inputs", id);
    }
    @Override public Integer startWaiting(Claim claim) {
        return session.update("gpuLease.startWaiting", claim);
    }
    @Override public Integer claim(Claim claim) {
        return session.update("gpuLease.claim", claim);
    }
    @Override public Integer nextAttempt(String id) {
        return session.selectOne("gpuLease.nextAttempt", id);
    }
    @Override public AttemptRow lockAttempt(String id) {
        return session.selectOne("gpuLease.lockAttempt", id);
    }
    @Override public Integer expireWaiting(Claim value) {
        return session.update("gpuLease.expireWaiting", value);
    }
    @Override public Integer startPreparing(Transition value) {
        return session.update("gpuLease.startPreparing", value);
    }
    @Override public Integer markPrepared(Transition value) {
        return session.update("gpuLease.markPrepared", value);
    }
    @Override public Integer startRunning(Transition value) {
        return session.update("gpuLease.startRunning", value);
    }
    @Override public Integer assignGroup(Transition value) {
        return session.update("gpuLease.assignGroup", value);
    }
    @Override public Integer releaseUnstarted(Transition value) {
        return session.update("gpuLease.releaseUnstarted", value);
    }
    @Override public Integer failUnstarted(Transition value) {
        return session.update("gpuLease.failUnstarted", value);
    }
    @Override public Integer endProcessor(Transition value) {
        return session.update("gpuLease.endProcessor", value);
    }
    @Override public Integer releaseRunning(Transition value) {
        return session.update("gpuLease.releaseRunning", value);
    }
    @Override public Integer finalizeAttempt(Transition value) {
        return session.update("gpuLease.finalizeAttempt", value);
    }
    @Override public Integer finalizeProcessor(Transition value) {
        return session.update("gpuLease.finalizeProcessor", value);
    }
    @Override public Integer failRunning(Transition value) {
        return session.update("gpuLease.failRunning", value);
    }
    @Override public Integer requestTermination(Transition value) {
        return session.update("gpuLease.requestTermination", value);
    }
    @Override public Integer recordProcess(java.util.Map<String,Object> values) {
        return session.update("gpuLease.recordProcess",values);
    }
    @Override public void insertInstance(JavaInstance instance) {
        session.insert("gpuLease.insertInstance", instance);
    }
    @Override public JavaInstance instance(String instanceId) {
        return session.selectOne("gpuLease.instance", instanceId);
    }
    @Override public JavaInstance lockInstance(String instanceId) {
        return session.selectOne("gpuLease.lockInstance", instanceId);
    }
    @Override public void insertDevice(Device device) {
        session.insert("gpuLease.insertDevice", device);
    }
    @Override public Device device(String gpuUuid) {
        return session.selectOne("gpuLease.device", gpuUuid);
    }
    @Override public Device lockAvailable(List<com.imageaiplatform.stage.domain.GpuDiscovery.Candidate> candidates) {
        return session.selectOne("gpuLease.lockAvailable", candidates);
    }
    @Override public Device available(List<com.imageaiplatform.stage.domain.GpuDiscovery.Candidate> candidates) {
        return session.selectOne("gpuLease.available", candidates);
    }
    @Override public Device lockLeasedDevice(String gpuUuid) {
        return session.selectOne("gpuLease.lockLeasedDevice", gpuUuid);
    }
    @Override public void insertLease(Lease lease) {
        session.insert("gpuLease.insertLease", lease);
    }
    @Override public Lease lockLease(String leaseId) {
        return session.selectOne("gpuLease.lockLease", leaseId);
    }
    @Override public Lease leaseForAttempt(String attemptId) {
        return session.selectOne("gpuLease.leaseForAttempt", attemptId);
    }
    @Override public List<Lease> unreleasedLeases(String gpuUuid) {
        return session.selectList("gpuLease.unreleasedLeases", gpuUuid);
    }
    @Override public Integer unreleasedCount(String instanceId) {
        return session.selectOne("gpuLease.unreleasedCount", instanceId);
    }
}
