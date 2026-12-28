package com.imageaiplatform.stage.service;

import com.imageaiplatform.artifact.service.ArtifactService;
import com.imageaiplatform.pipeline.dao.PipelineExecutionDao;
import com.imageaiplatform.pipeline.domain.PipelineExecutionContext;
import com.imageaiplatform.stage.dao.GpuLeaseDao;
import com.imageaiplatform.stage.dao.StageDao;
import com.imageaiplatform.stage.dao.StageExecutionDao;
import com.imageaiplatform.stage.domain.PythonScriptRunner;
import com.imageaiplatform.stage.domain.StageConflictException;
import com.imageaiplatform.stage.domain.StageDefinition;
import com.imageaiplatform.stage.domain.StageExecution.*;
import com.imageaiplatform.stage.domain.StageExecutionProperties;
import com.imageaiplatform.stage.domain.StageExecutionRows.*;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional("appTransactionManager")
public class StageAdmissionService {
    private final PipelineExecutionDao pipelines;
    private final StageService stages;
    private final StageDao definitions;
    private final StageExecutionDao dao;
    private final ArtifactService artifacts;
    private final PythonScriptRunner runner;
    private final StageExecutionProperties settings;
    private final JavaInstanceRegistry instances;
    private final GpuLeaseDao leases;
    private final JavaInstanceLiveness liveness;
    private final ApplicationEventPublisher events;

    public StageAdmissionService(PipelineExecutionDao pipelines,
            StageService stages,
            StageDao definitions,
            StageExecutionDao dao,
            ArtifactService artifacts,
            PythonScriptRunner runner,
            StageExecutionProperties settings,
            JavaInstanceRegistry instances,
            GpuLeaseDao leases,
            JavaInstanceLiveness liveness,
            ApplicationEventPublisher events) {
        this.pipelines = pipelines;
        this.stages = stages;
        this.definitions = definitions;
        this.dao = dao;
        this.artifacts = artifacts;
        this.runner = runner;
        this.settings = settings;
        this.instances = instances;
        this.leases = leases;
        this.liveness = liveness;
        this.events = events;
    }

    record ProcessorContext(String processorRunId, PluginRow plugin, PythonScriptRunner.Launch launch,
                                    String parametersJson,boolean docker) {}
    record StageContext(PipelineExecutionContext pipeline, RunRow run, StageDefinition definition,
                                Map<String,ProcessorContext> processors, Map<String,String> inputs) {
        StageContext {
            processors = Map.copyOf(processors);
            inputs = Map.copyOf(inputs);
        }
    }

    record StageAccepted(StageContext context) {}

    public StageContext create(StageDefinition.Detail definition, Request request, Boolean useGpu, String mode,
            java.util.function.Consumer<String> link, boolean asynchronous) {
        var versionId=definition.version().stageVersionId();
        var d=definition.definition();
        var runId=id();
        var time=now();
        var actor=actor();
        for(var input:request.inputs().values()) validateInput(definition.stage().workspaceId(),input);
        for(var b:d.inputBindings()){
            var node=d.processorNodes().stream().filter(n->n.key().equals(b.targetProcessorNodeKey())).findFirst().orElseThrow();
            boolean required=definitions.processorInputs(node.processorVersionId()).stream().anyMatch(p->p.portName().equals(b.targetPort())&&Boolean.TRUE.equals(p.required()));
            require(!required||request.inputs().containsKey(b.inputKey()),"필수 외부 입력이 없습니다: "+b.inputKey());
        }
        var value=new RunRow(runId,versionId,definition.stage().workspaceId(),"RUNNING",null,time,null,time,time,actor,actor,mode);dao.insertRunRow(value);
        var ownership=new HashMap<String,Object>();
        ownership.put("runId",runId);ownership.put("owner",instances.current().instanceId());
        ownership.put("previous",null);ownership.put("now",time);ownership.put("actor",actor);
        require(dao.setExecutionOwner(ownership)==1,"실행 소유권을 저장할 수 없습니다.");
        for(var input:definitions.inputs(versionId)) {
            var ref=request.inputs().get(input.inputName());
            if(ref!=null) dao.insertInputRow(new InputRow(id(),runId,input.stageInputId(),ref.artifactId(),null,null,time,time,actor,actor));
        }
        var nodes=definitions.nodes(versionId);
        for(var node:d.processorNodes()){
            var plugin=dao.plugin(node.processorVersionId());
            require(plugin!=null,"공개된 프로세서 버전이 필요합니다.");
            Boolean gpu=useGpu!=null ? useGpu : plugin.gpuRequired();
            if(!"DOCKER".equals(mode) && Boolean.TRUE.equals(gpu) && settings.processGroup().resolve().isEmpty())
                throw new StageConflictException("현재 OS와 GPU 실행 그룹 설정이 일치하지 않습니다.");
            var parameters=new LinkedHashMap<>(ProcessorRequest.object(plugin.parameterDefaultsJson()));
            parameters.putAll(node.parameters());
            if(parameters.containsKey("device")) parameters.put("device",Boolean.TRUE.equals(gpu)?"cuda":"cpu");
            var nid=nodes.stream().filter(n->n.clientKey().equals(node.key())).findFirst().orElseThrow().processorNodeId();
            dao.insertProcessorRunRow(new ProcessorRunRow(id(),runId,nid,plugin.processorVersionId(),"WAITING",
                    ProcessorRequest.JSON.writeValueAsString(parameters),null,null,time,time,actor,actor,gpu));
        }
        link.accept(runId);
        var context=loadContext(value,false);
        if(asynchronous) events.publishEvent(new StageAccepted(context));
        return context;
    }

    /** 최초 실행과 JVM 복구 모두 저장된 계획에서 실행 입력을 읽는다. */
    private StageContext loadContext(RunRow run,boolean recovery) {
        var parent=pipelines.parentOfStage(run.runId());
        var pipeline=parent==null ? null : PipelineExecutionContext.from(parent,pipelines.inputs(parent.pipelineRunId()));
        if(pipeline!=null && (!pipeline.workspaceId().equals(run.workspaceId()) || !pipeline.userKey().equals(run.createdBy())))
            throw new AccessDeniedException("파이프라인 실행 주체 또는 공간이 일치하지 않습니다.");
        var definition=stages.executionDefinition(run.stageVersionId());
        var nodes=definitions.nodes(run.stageVersionId());
        var processors=dao.processors(run.runId());
        var plans=new LinkedHashMap<String,ProcessorContext>();
        for(var node:definition.processorNodes()) {
            var nodeId=nodes.stream().filter(n->n.clientKey().equals(node.key())).findFirst().orElseThrow().processorNodeId();
            var processor=processors.stream().filter(p->p.processorNodeId().equals(nodeId)).findFirst().orElseThrow();
            var plugin=dao.runPlugin(processor.processorRunId());
            if(pipeline!=null && pipeline.useGpu()!=null && !pipeline.useGpu().equals(plugin.gpuRequired()))
                throw new StageConflictException("저장된 프로세서 장치와 파이프라인 정책이 일치하지 않습니다.");
            plans.put(node.key(),new ProcessorContext(processor.processorRunId(),plugin,recovery?null:runner.resolve(plugin,"DOCKER".equals(run.executionMode())),processor.parametersJson(),"DOCKER".equals(run.executionMode())));
        }
        var inputs=new LinkedHashMap<String,String>();
        var stored=dao.inputs(run.runId());
        for(var input:definitions.inputs(run.stageVersionId())) {
            stored.stream().filter(i->i.stageInputId().equals(input.stageInputId())).findFirst()
                    .ifPresent(i->inputs.put(input.inputName(),i.artifactId()));
        }
        return new StageContext(pipeline,run,definition,plans,inputs);
    }

    private void validateInput(String workspaceId,InputRef ref){
        require(ref!=null,"입력 참조가 없습니다.");
        require(ref.artifactId()!=null&&ref.datasetId()==null&&ref.versionId()==null&&ref.kind()==null
                &&ref.labelVersionId()==null,"완성된 아티팩트 ID만 입력할 수 있습니다.");
        var artifact=artifacts.artifact(ref.artifactId());
        if(!workspaceId.equals(artifact.workspaceId()))throw new AccessDeniedException("다른 공간의 아티팩트는 사용할 수 없습니다.");
        require("AVAILABLE".equals(artifact.status()),"이용 가능한 아티팩트만 입력할 수 있습니다.");
    }
    public void claimRecovery(RecoveryRun candidate, java.util.function.Consumer<StageContext> reserveWorker) {
        var owner=instances.current();
        var locked=leases.lockRun(candidate.runId());
        if(locked==null || !"RUNNING".equals(locked.status())
                || !liveness.confirmedDead(leases.instance(candidate.ownerInstanceId()),owner)) return;
        var values=new HashMap<String,Object>();
        values.put("runId",candidate.runId());values.put("owner",owner.instanceId());
        values.put("previous",candidate.ownerInstanceId());values.put("now",leases.now());values.put("actor","0");
        if(dao.setExecutionOwner(values)!=1) return;
        var previous=SecurityContextHolder.getContext();
        var context=SecurityContextHolder.createEmptyContext();
        context.setAuthentication(org.springframework.security.authentication.UsernamePasswordAuthenticationToken
                .authenticated(locked.createdBy(),null,List.of()));
        SecurityContextHolder.setContext(context);
        try {
            var restored=loadContext(locked,true);
            reserveWorker.accept(restored);
        } finally {
            SecurityContextHolder.setContext(previous);
        }
    }

    private static String actor(){return SecurityContextHolder.getContext().getAuthentication().getName();}
    private static String id(){return UUID.randomUUID().toString();}
    private static OffsetDateTime now(){return OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);}
    private static void require(boolean condition,String message){if(!condition)throw new IllegalArgumentException(message);}
}
