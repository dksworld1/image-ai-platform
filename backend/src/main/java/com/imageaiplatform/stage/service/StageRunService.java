package com.imageaiplatform.stage.service;

import com.imageaiplatform.artifact.service.ArtifactService;
import com.imageaiplatform.stage.dao.GpuLeaseDao;
import com.imageaiplatform.stage.dao.StageDao;
import com.imageaiplatform.stage.dao.StageExecutionDao;
import com.imageaiplatform.stage.domain.PythonScriptRunner;
import com.imageaiplatform.stage.domain.StageExecutionRows.*;
import com.imageaiplatform.stage.domain.StageRows.PortRow;
import com.imageaiplatform.stage.service.StageAdmissionService.ProcessorContext;
import com.imageaiplatform.stage.service.StageAdmissionService.StageContext;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.annotation.Transactional;

@Service
public class StageRunService {
    private final StageDao definitions;
    private final StageExecutionDao dao;
    private final GpuLeaseDao leases;
    private final ProcessorAccessService processorAccess;
    private final ArtifactService artifacts;
    private final DockerAttemptService docker;
    private final ApplicationEventPublisher events;
    public record StageFinished(String pipelineRunId, String actor) {}

    public StageRunService(StageDao definitions,
            StageExecutionDao dao,
            GpuLeaseDao leases,
            ProcessorAccessService processorAccess,
            ArtifactService artifacts,
            DockerAttemptService docker, ApplicationEventPublisher events) {
        this.events = events;
        this.definitions = definitions;
        this.dao = dao;
        this.leases = leases;
        this.processorAccess = processorAccess;
        this.artifacts = artifacts;
        this.docker = docker;
    }

    record OutputPlan(PortRow port,Map<String,Object> config,
            ArtifactService.PreparedOutput output) {}

    @Transactional("appTransactionManager")
    public void failStage(StageContext context, String error) {
        var runId=context.run().runId();
        if (!"RUNNING".equals(leases.lockRun(runId).status())) return;
        dao.skipWaiting(values(runId,"SKIPPED",error));
        dao.finishRun(values(runId,"FAILED",error));
        notifyPipeline(context);
    }

    @Transactional("appTransactionManager")
    public void finishStage(StageContext context, Map<List<String>,String> results) {
        var run=context.run();
        var versionId=run.stageVersionId();
        var runId=run.runId();
        if (!"RUNNING".equals(leases.lockRun(runId).status())) return;
        var actor=run.createdBy();
        checkRunAccess(run);
        var at=now();for(var o:definitions.outputs(versionId)){
            var node=definitions.nodes(versionId).stream().filter(n->n.processorNodeId().equals(o.sourceProcessorNodeId())).findFirst().orElseThrow();
            var port=definitions.processorOutputs(node.processorVersionId()).stream().filter(p->p.portId().equals(o.sourceProcessorOutputId())).findFirst().orElseThrow();
            var artifact=results.get(List.of(node.clientKey(),port.portName()));
            if(artifact!=null)dao.insertOutputRow(new OutputRow(id(),runId,o.stageOutputId(),artifact,at,at,actor,actor));
        }
        dao.finishRun(values(runId,"SUCCEEDED",null));
        notifyPipeline(context);
    }

    private void notifyPipeline(StageContext context) {
        var pipeline=context.pipeline();
        if(pipeline!=null)events.publishEvent(new StageFinished(pipeline.pipelineRunId(),pipeline.userKey()));
    }

    @Transactional("appTransactionManager")
    public void beginAttempt(RunRow run, ProcessorContext plan, String attemptId,
            List<PortRow> ports, Map<String,String> inputs) {
        var runId=run.runId();
        var actor=run.createdBy();
        var locked=leases.lockRun(runId);
        if(locked==null||!"RUNNING".equals(locked.status())||!Boolean.TRUE.equals(dao.pipelineAllowsStart(runId)))
            throw new AccessDeniedException("상위 실행이 종료되었습니다.");
        checkRunAccess(run);
        var at=now();dao.processorStatus(values(plan.processorRunId(),"RUNNING",null));
        dao.insertAttemptRow(new AttemptRow(attemptId,plan.processorRunId(),1,plan.docker()?"STARTING":"RUNNING",null,"","",null,at,null,
                plan.docker()?docker.cpuInfo(runId,attemptId):null,at,at,actor,actor));
        for(var p:ports)if(inputs.containsKey(p.portName()))dao.insertAttemptInputRow(new AttemptInputRow(id(),attemptId,p.portId(),inputs.get(p.portName()),at,at,actor,actor));
    }

    @Transactional("appTransactionManager")
    public Map<String,String> finishNative(RunRow run, ProcessorContext plan, String attemptId,
            List<OutputPlan> outputPlans, PythonScriptRunner.Result completed) {
        checkRunAccess(run);
        var registered=commitOutputs(run,attemptId,outputPlans);
        dao.finishAttempt(attemptValues(attemptId,completed,null));dao.processorStatus(values(plan.processorRunId(),"SUCCEEDED",null));return registered;
    }

    @Transactional("appTransactionManager")
    public void failBeforeStart(String runId, ProcessorContext plan, String message) {
        dao.processorStatus(values(plan.processorRunId(),
                                Boolean.TRUE.equals(dao.pipelineAllowsStart(runId))?"FAILED":"SKIPPED",message));
    }

    @Transactional("appTransactionManager")
    public Map<String,String> finishManaged(RunRow run, ProcessorContext plan, String attemptId,
            List<OutputPlan> outputPlans, Map<String,List<String>> names) {
        if(leases.lockRun(run.runId())==null) throw new IllegalStateException("실행 기록이 없습니다.");
        var processor=leases.lockProcessor(plan.processorRunId());
        var locked=leases.lockAttempt(attemptId);
        require(processor!=null&&locked!=null&&"FINALIZING".equals(processor.status())
                &&"FINALIZING".equals(locked.status()),"결과 확정 상태가 변경되었습니다.");
        checkRunAccess(run);
        var registered=commitOutputs(run,attemptId,outputPlans);
        dao.finishAttempt(attemptValues(attemptId,new PythonScriptRunner.Result("SUCCEEDED",0,"","",null,names),null));
        dao.processorStatus(values(plan.processorRunId(),"SUCCEEDED",null));
        return registered;
    }

    @Transactional("appTransactionManager")
    public void failFinalization(RunRow run, ProcessorContext plan, String attemptId, String message) {
        leases.lockRun(run.runId());
        var processor=leases.lockProcessor(plan.processorRunId());
        var attempt=leases.lockAttempt(attemptId);
        if(processor!=null && attempt!=null && "FINALIZING".equals(attempt.status())
                && "FINALIZING".equals(processor.status())) {
            dao.finishAttempt(attemptValues(attemptId,new PythonScriptRunner.Result("FAILED",0,"","",message,Map.of()),message));
            dao.processorStatus(values(plan.processorRunId(),"FAILED",message));
        }
    }

    @Transactional("appTransactionManager")
    public void failAttempt(String processorId, String attemptId, PythonScriptRunner.Result result, String message) {
        dao.finishAttempt(attemptValues(attemptId,result,message));
        dao.processorStatus(values(processorId,"FAILED",message));
    }

    private Map<String,String> commitOutputs(RunRow run,String attemptId,List<OutputPlan> plans) {
        var registered=new LinkedHashMap<String,String>();var at=now();var actor=run.createdBy();
        var existing=dao.attemptOutputs(run.runId()).stream().filter(o->o.attemptId().equals(attemptId)).toList();
        for(var plan:plans) {
            var port=plan.port();var config=plan.config();
            var old=existing.stream().filter(o->o.processorOutputId().equals(port.portId())).findFirst().orElse(null);
            require(Objects.equals(plan.output().existingId(),old==null?null:old.artifactId()),"출력 연결이 변경되었습니다.");
            String artifact=old==null?artifacts.createArtifact(run.workspaceId(),(String)config.getOrDefault("dataType","files"),
                    (String)config.get("schemaName"),(String)config.get("schemaVersion"),"스테이지 실행 출력",null,
                    Boolean.TRUE.equals(config.get("protected"))).artifactId():old.artifactId();
            artifacts.commitOutput(artifact,plan.output());
            String outputId=old==null?id():old.attemptOutputId();
            if(old==null)dao.insertAttemptOutputRow(new AttemptOutputRow(outputId,attemptId,port.portId(),artifact,at,at,actor,actor));
            artifacts.recordOutput(artifact,outputId);
            registered.put(port.portName(),artifact);
        }
        return registered;
    }

    void checkRunAccess(RunRow expected) {
        var run=dao.run(expected.runId());
        if(run==null||!expected.stageVersionId().equals(run.stageVersionId())||!expected.workspaceId().equals(run.workspaceId())
                ||!expected.createdBy().equals(run.createdBy())||!run.createdBy().equals(actor())) {
            throw new IllegalStateException("최초 실행자와 스테이지 실행 연결을 확인할 수 없습니다.");
        }
        processorAccess.check(run.createdBy(),run.workspaceId());
        for(var input:dao.inputs(run.runId())) {
            if(input.datasetId()!=null||input.datasetVersionId()!=null) {
                processorAccess.checkDataset(run.createdBy(),run.workspaceId(),input.datasetId(),input.datasetVersionId());
            }
        }
    }

    private Map<String,Object> attemptValues(String id, PythonScriptRunner.Result result, String error) {
        String status = error == null ? result.status() : "TIMED_OUT".equals(result.status()) ? "TIMED_OUT" : "FAILED";
        var values = values(id, status, error);
        values.put("exitCode", result.exitCode());
        values.put("stdoutText", result.stdout());
        values.put("stderrText", result.stderr());
        return values;
    }

    private Map<String,Object> values(String id, String status, String error) {
        var values = new HashMap<String,Object>();
        values.put("id", id);
        values.put("status", status);
        values.put("error", error == null ? null : error.substring(0, Math.min(error.length(), 2000)));
        values.put("now", now());
        values.put("actor", actor());
        return values;
    }

    private static String actor(){return SecurityContextHolder.getContext().getAuthentication().getName();}
    private static String id(){return UUID.randomUUID().toString();}
    private static OffsetDateTime now(){return OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);}
    private static void require(boolean condition,String message){if(!condition)throw new IllegalArgumentException(message);}
}
