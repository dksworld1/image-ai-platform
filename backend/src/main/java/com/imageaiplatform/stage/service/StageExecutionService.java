package com.imageaiplatform.stage.service;

import com.imageaiplatform.pipeline.domain.PipelineExecutionContext;
import com.imageaiplatform.pipeline.dao.PipelineExecutionDao;
import com.imageaiplatform.stage.dao.StageDao;
import com.imageaiplatform.stage.dao.StageExecutionDao;
import com.imageaiplatform.stage.dao.GpuLeaseDao;
import com.imageaiplatform.stage.domain.StageDefinition;
import com.imageaiplatform.stage.domain.StageExecution;
import com.imageaiplatform.stage.domain.StageExecution.*;
import com.imageaiplatform.stage.domain.StageExecutionRows.*;
import com.imageaiplatform.stage.domain.StageExecutionProperties;
import com.imageaiplatform.stage.domain.PythonScriptRunner;
import com.imageaiplatform.stage.domain.StageExecutionCoordinator;
import com.imageaiplatform.stage.domain.StageExecutionCoordinator.NodeResult;
import com.imageaiplatform.stage.domain.StageConflictException;
import com.imageaiplatform.artifact.domain.ArtifactConflictException;
import com.imageaiplatform.artifact.service.ArtifactService;
import com.imageaiplatform.storage.domain.ArtifactStorage;
import java.io.IOException;
import java.nio.file.*;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 동기 실행 엔진. 파이썬 실행 중에는 DB 트랜잭션을 유지하지 않습니다. */
@Service
@EnableConfigurationProperties(StageExecutionProperties.class)
public class StageExecutionService {
    @org.springframework.beans.factory.annotation.Value("${app.stage-execution.execution-mode:native}")
    private com.imageaiplatform.stage.domain.ExecutionMode executionMode;
    private static final String PERMISSION_DENIED = "PERMISSION_DENIED";
    private final PipelineExecutionDao pipelines;
    private final StageService stages;private final StageDao definitions;private final StageExecutionDao dao;
    private final ArtifactService artifacts;private final ArtifactStorage storage;private final ProcessorAccessService processorAccess;
    private final PythonScriptRunner runner;private final StageExecutionProperties settings;private final TransactionTemplate transaction;
    private final StageExecutionCoordinator coordinator;
    private final GpuNodeExecutor gpuExecutor;
    private final GpuExecutionEvidence evidence;
    private final GpuLeaseDao leases;
    private final JavaInstanceRegistry instances;
    private final DockerAttemptService docker;
    private final GpuExecutionService gpuExecution;
    private final JavaInstanceLiveness liveness;
    public StageExecutionService(PipelineExecutionDao pipelines,StageService stages,StageDao definitions,StageExecutionDao dao,ArtifactService artifacts,
            ProcessorAccessService processorAccess,ArtifactStorage storage,PythonScriptRunner runner,StageExecutionProperties settings,StageExecutionCoordinator coordinator,
            GpuNodeExecutor gpuExecutor,GpuExecutionEvidence evidence,GpuLeaseDao leases,JavaInstanceRegistry instances,
            GpuExecutionService gpuExecution,JavaInstanceLiveness liveness,DockerAttemptService docker,
            @Qualifier("appTransactionManager") PlatformTransactionManager manager){
        this.pipelines=pipelines;this.stages=stages;this.definitions=definitions;this.dao=dao;this.artifacts=artifacts;this.storage=storage;
        this.processorAccess=processorAccess;this.runner=runner;this.settings=settings;this.coordinator=coordinator;this.docker=docker;this.transaction=new TransactionTemplate(manager);
        this.gpuExecutor=gpuExecutor;this.evidence=evidence;this.leases=leases;
        this.instances=instances;
        this.gpuExecution=gpuExecution;this.liveness=liveness;
    }
    private record ProcessorContext(String processorRunId, PluginRow plugin, PythonScriptRunner.Launch launch,
                                    String parametersJson,boolean docker) {}
    private record StageContext(PipelineExecutionContext pipeline, RunRow run, StageDefinition definition,
                                Map<String,ProcessorContext> processors, Map<String,String> inputs) {
        StageContext {
            processors = Map.copyOf(processors);
            inputs = Map.copyOf(inputs);
        }
    }
    private record OutputPlan(com.imageaiplatform.stage.domain.StageRows.PortRow port,Map<String,Object> config,
            ArtifactService.PreparedOutput output) {}

    @PreAuthorize("@authorizationService.hasPermission('stage:execution:run') and @authorizationService.hasPermission('stage:execution:read')")
    @org.springframework.transaction.annotation.Transactional(value="appTransactionManager", propagation=org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public Detail execute(String stageId,String versionId,Request request){
        return admit(stageId,versionId,request,false,id->{},null,executionMode.name());
    }

    /** 업무 실행 연결을 스테이지 접수와 같은 트랜잭션에서 확정한다. */
    @PreAuthorize("@authorizationService.hasPermission('stage:execution:run') and @authorizationService.hasPermission('stage:execution:read')")
    @org.springframework.transaction.annotation.Transactional(value="appTransactionManager", propagation=org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public Detail executeLinked(String stageId,String versionId,Request request,java.util.function.Consumer<String> link) {
        return admit(stageId,versionId,request,false,link,null,executionMode.name());
    }

    @PreAuthorize("@authorizationService.hasPermission('stage:execution:run') and @authorizationService.hasPermission('stage:execution:read')")
    @org.springframework.transaction.annotation.Transactional(value="appTransactionManager", propagation=org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public Detail accept(String stageId,String versionId,Request request) {
        return admit(stageId,versionId,request,true,id->{},null,executionMode.name());
    }

    /** 상위 실행 행을 잠근 트랜잭션에서 스테이지 실행과 연결을 함께 저장한다. */
    @org.springframework.transaction.annotation.Transactional("appTransactionManager")
    public Detail acceptPipeline(String stageId,String versionId,Request request,PipelineExecutionContext context,java.util.function.Consumer<String> link) {
        return admit(stageId,versionId,request,true,link,context.useGpu(),context.executionMode());
    }

    private Detail admit(String stageId,String versionId,Request request,boolean asynchronous,java.util.function.Consumer<String> link,Boolean useGpu,String mode) {
        require(settings.workDirectory()!=null&&settings.timeout()!=null&&!settings.timeout().isNegative()&&!settings.timeout().isZero()&&settings.maxLogBytes()!=null&&settings.maxLogBytes()>0&&settings.maxLogBytes()<=1048576,"실행 작업 경로·제한 시간·로그 설정을 확인해 주세요.");
        var definition=stages.get(stageId,versionId);
        var actor=actor();
        processorAccess.check(actor,definition.stage().workspaceId());
        if(!"PUBLISHED".equals(definition.version().status()))throw new StageConflictException("공개된 스테이지 버전만 실행할 수 있습니다.");
        require(request!=null&&request.inputs()!=null,"입력 바인딩이 필요합니다.");
        var d=definition.definition();var names=new HashSet<String>();d.inputs().forEach(i->names.add(i.name()));
        require(names.containsAll(request.inputs().keySet()),"정의되지 않은 외부 입력입니다.");
        var runId=id();var time=now();
        var stageContext=tx(()->{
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
            return loadContext(value,false);
        });
        var run=stageContext.run();
        if(asynchronous) {
            var accepted=admittedDetail(run);
            Runnable dispatch=()->coordinator.dispatch(()->runAdmitted(stageContext));
            if(org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
                org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                    new org.springframework.transaction.support.TransactionSynchronization() {
                        @Override public void afterCommit() { dispatch.run(); }
                    });
            } else dispatch.run();
            return accepted;
        }
        runAdmitted(stageContext);
        return admittedDetail(run);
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

    private void runAdmitted(StageContext context) {
        var run=context.run();
        var d=context.definition();
        var prepared=context.inputs();
        var plans=context.processors();
        var runId=run.runId();var versionId=run.stageVersionId();var actor=run.createdBy();
        var scheduled=coordinator.executeAsync(d,(key,committed)->{
            var inputs=new LinkedHashMap<String,String>();
            for(var binding:d.inputBindings())if(binding.targetProcessorNodeKey().equals(key)&&prepared.containsKey(binding.inputKey()))
                inputs.put(binding.targetPort(),prepared.get(binding.inputKey()));
            for(var edge:d.processorEdges())if(edge.targetProcessorNodeKey().equals(key))
                { var artifact=committed.get(List.of(edge.sourceProcessorNodeKey(),edge.sourcePort()));
                    if(artifact!=null)inputs.put(edge.targetPort(),artifact); }
            var plan=plans.get(key);
            var existing=dao.processors(runId).stream().filter(p->p.processorRunId().equals(plan.processorRunId())).findFirst().orElseThrow();
            if("SUCCEEDED".equals(existing.status())) {
                var ports=definitions.processorOutputs(plan.plugin().processorVersionId());
                var outputs=new LinkedHashMap<String,String>();
                for(var output:dao.attemptOutputs(runId)) {
                    if(dao.attempts(runId).stream().noneMatch(a->a.attemptId().equals(output.attemptId())
                            && a.processorRunId().equals(plan.processorRunId()) && "SUCCEEDED".equals(a.status()))) continue;
                    ports.stream().filter(p->p.portId().equals(output.processorOutputId())).findFirst()
                            .ifPresent(p->outputs.put(p.portName(),output.artifactId()));
                }
                return CompletableFuture.completedFuture(new NodeResult(outputs,null));
            }
            if("FINALIZING".equals(existing.status()) || "RUNNING".equals(existing.status())) {
                var attempt=dao.attempts(runId).stream().filter(a->a.processorRunId().equals(plan.processorRunId())
                        && ("STARTING".equals(a.status())||"RUNNING".equals(a.status())||"FINALIZING".equals(a.status()))).findFirst().orElse(null);
                if(attempt==null || attempt.gpu()==null)
                    return CompletableFuture.completedFuture(new NodeResult(Map.of(),"이전 실행 상태를 확인할 수 없습니다."));
                if("FINALIZING".equals(attempt.status()))
                    return gpuExecutor.finalizeExisting(attempt.attemptId(),id->finalizeAttempt(run,plan,id));
                if(plan.docker() && !Boolean.TRUE.equals(plan.plugin().gpuRequired()))
                    return finishDockerCpu(run,plan,attempt.attemptId());
                var lease=leases.leaseForAttempt(attempt.attemptId());
                if(lease!=null && ("RESERVED".equals(lease.state())||"STARTING".equals(lease.state()))) {
                    if(liveness.confirmedDead(leases.instance(lease.ownerInstanceId()),instances.current())
                            && gpuExecution.recoverUnstarted(runId,plan.processorRunId(),lease))
                        return gpuExecutor.submit(runId,plan.processorRunId(),launchForStart(plan),id->finalizeAttempt(run,plan,id));
                }
                if(lease!=null && "RUNNING".equals(lease.state()))
                    return gpuExecutor.resume(runId,attempt,id->finalizeAttempt(run,plan,id));
                if(lease!=null && "RELEASED".equals(lease.state()) && "FINALIZING".equals(attempt.status()))
                    return gpuExecutor.finalizeExisting(attempt.attemptId(),id->finalizeAttempt(run,plan,id));
                return CompletableFuture.completedFuture(new NodeResult(Map.of(),"이전 GPU 임대 상태를 확인할 수 없습니다."));
            }
            if(!"WAITING".equals(existing.status()))
                return CompletableFuture.completedFuture(new NodeResult(Map.of(),"이전 프로세서 실행이 실패했습니다."));
            if(Boolean.TRUE.equals(plan.plugin().gpuRequired()))
                return gpuExecutor.submit(runId,plan.processorRunId(),launchForStart(plan),attemptId->finalizeAttempt(run,plan,attemptId));
            return executeProcessor(run,plan,Map.copyOf(inputs));
        });
        if(scheduled.error()!=null) {
            tx(()->{dao.skipWaiting(values(runId,"SKIPPED",scheduled.error()));dao.finishRun(values(runId,"FAILED",scheduled.error()));return null;});
            return;
        }
        var results=scheduled.outputs();
        try {
        tx(()->{
            checkRunAccess(run);
            var at=now();for(var o:definitions.outputs(versionId)){
                var node=definitions.nodes(versionId).stream().filter(n->n.processorNodeId().equals(o.sourceProcessorNodeId())).findFirst().orElseThrow();
                var port=definitions.processorOutputs(node.processorVersionId()).stream().filter(p->p.portId().equals(o.sourceProcessorOutputId())).findFirst().orElseThrow();
                var artifact=results.get(List.of(node.clientKey(),port.portName()));
                if(artifact!=null)dao.insertOutputRow(new OutputRow(id(),runId,o.stageOutputId(),artifact,at,at,actor,actor));
            }
            dao.finishRun(values(runId,"SUCCEEDED",null));return null;
        });
        }catch(RuntimeException failure){
            var message=isPermissionDenied(failure)?PERMISSION_DENIED:"스테이지 최종 출력 확정에 실패했습니다.";
            tx(()->{dao.finishRun(values(runId,"FAILED",message));return null;});
        }

    }

    private CompletableFuture<NodeResult> executeProcessor(RunRow run,ProcessorContext plan,Map<String,String> inputs) {
        var runId=run.runId();var attemptId=id();var actor=run.createdBy();
        boolean attemptStarted=false;
        boolean dockerManaged=false;
        PythonScriptRunner.Result result=null;
        try {
            var ports=definitions.processorInputs(plan.plugin().processorVersionId());
            tx(()->{
                var locked=leases.lockRun(runId);
                if(locked==null||!"RUNNING".equals(locked.status())||!Boolean.TRUE.equals(dao.pipelineAllowsStart(runId)))
                    throw new AccessDeniedException("상위 실행이 종료되었습니다.");
                checkRunAccess(run);
                var at=now();dao.processorStatus(values(plan.processorRunId(),"RUNNING",null));
                dao.insertAttemptRow(new AttemptRow(attemptId,plan.processorRunId(),1,plan.docker()?"STARTING":"RUNNING",null,"","",null,at,null,
                        plan.docker()?docker.cpuInfo(runId,attemptId):null,at,at,actor,actor));
                for(var p:ports)if(inputs.containsKey(p.portName()))dao.insertAttemptInputRow(new AttemptInputRow(id(),attemptId,p.portId(),inputs.get(p.portName()),at,at,actor,actor));return null;
            });
            attemptStarted=true;
            if(plan.docker()) {
                var launch=launchForStart(plan);
                dockerManaged=true; // 이후 상태 전이는 Docker 감시 경로가 담당한다.
                docker.launchCpu(run,plan.processorRunId(),attemptId,launch);
                return finishDockerCpu(run,plan,attemptId);
            }
            var requestedDirectory=settings.workDirectory().toAbsolutePath().normalize().resolve(runId).resolve(attemptId);Files.createDirectories(requestedDirectory);var directory=requestedDirectory.toRealPath();
            var inputManifest=materialize(directory,inputs);
            var request=ProcessorRequest.create(directory,plan.plugin().contractVersion(),ProcessorRequest.object(plan.parametersJson()),inputManifest,
                    ports,definitions.processorOutputs(plan.plugin().processorVersionId()),dao);
            var outputDirs=request.outputDirs();
            checkRunAccess(run);
            result=runner.run(launchForStart(plan),directory,request.body());
            if(!result.status().equals("SUCCEEDED")){fail(plan.processorRunId(),attemptId,result,result.error());return CompletableFuture.completedFuture(new NodeResult(Map.of(),result.error()));}
            var files=validateOutputs(directory,outputDirs,result.outputs(),request.outputPorts());
            checkRunAccess(run);
            var outputPlans=prepareOutputs(run,attemptId,directory,outputDirs,files,plan.plugin().processorVersionId());
            var completed=result;
            var outputs=tx(()->{
                checkRunAccess(run);
                var registered=commitOutputs(run,attemptId,outputPlans);
                dao.finishAttempt(attemptValues(attemptId,completed,null));dao.processorStatus(values(plan.processorRunId(),"SUCCEEDED",null));return registered;
            });
            return CompletableFuture.completedFuture(new NodeResult(outputs,null));
        }catch(Exception failure){
            var message=isPermissionDenied(failure)?PERMISSION_DENIED:
                    failure instanceof IllegalArgumentException||failure instanceof ArtifactConflictException?failure.getMessage():"입출력 준비 또는 결과 저장에 실패했습니다.";
            if(dockerManaged) throw new IllegalStateException(message,failure);
            if(attemptStarted){
                if(result==null)result=new PythonScriptRunner.Result("FAILED",null,"","",message,Map.of());
                fail(plan.processorRunId(),attemptId,result,message);
            }else{
                tx(()->{dao.processorStatus(values(plan.processorRunId(),
                        Boolean.TRUE.equals(dao.pipelineAllowsStart(runId))?"FAILED":"SKIPPED",message));return null;});
            }
            return CompletableFuture.completedFuture(new NodeResult(Map.of(),message));
        }
    }

    private CompletableFuture<NodeResult> finishDockerCpu(RunRow run,ProcessorContext plan,String id) {
        if(!docker.awaitCpu(id)) return CompletableFuture.completedFuture(new NodeResult(Map.of(),"Docker CPU 실행에 실패했습니다."));
        return gpuExecutor.finalizeExisting(id,key->finalizeAttempt(run,plan,key));
    }

    private NodeResult finalizeAttempt(RunRow run,ProcessorContext plan,String attemptId) {
        try {
            var attempt=dao.attempts(run.runId()).stream().filter(a->a.attemptId().equals(attemptId)).findFirst().orElseThrow();
            var directory=evidence.directory(attempt);
            var resultFile=directory.resolve("result.json");
            require(Files.isRegularFile(resultFile,LinkOption.NOFOLLOW_LINKS)&&Files.size(resultFile)<=1048576,"결과 파일을 확인할 수 없습니다.");
            var result=ProcessorRequest.JSON.readValue(resultFile.toFile(),PythonScriptRunner.ResultFile.class);
            var ports=definitions.processorOutputs(plan.plugin().processorVersionId());
            var dirs=new LinkedHashMap<String,String>();
            var constraints=new ArrayList<Map<String,Object>>();
            for(var port:ports) {
                require(port.portName().matches("[a-zA-Z][a-zA-Z0-9_-]*"),"출력 포트 이름이 올바르지 않습니다.");
                dirs.put(port.portName(),"outputs/"+port.portName());
                var metadata=dao.outputConstraints(port.portId());
                constraints.add(Map.of("name",port.portName(),"required",metadata==null||!Boolean.FALSE.equals(ProcessorRequest.object(metadata).get("required"))));
            }
            var names=new LinkedHashMap<String,List<String>>();
            require(result.outputs()!=null,"결과 출력이 없습니다.");
            result.outputs().forEach((port,files)->names.put(port,files.stream().map(PythonScriptRunner.OutputFile::path).toList()));
            var files=validateOutputs(directory,dirs,names,constraints);
            checkRunAccess(run);
            var outputPlans=prepareOutputs(run,attemptId,directory,dirs,files,plan.plugin().processorVersionId());
            var outputs=tx(()->{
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
            });
            return new NodeResult(outputs,null);
        } catch(IOException failure) {
            throw new java.io.UncheckedIOException(failure);
        } catch(java.io.UncheckedIOException failure) {
            throw failure;
        } catch(IllegalArgumentException | ArtifactConflictException | AccessDeniedException | NoSuchElementException failure) {
            String message=isPermissionDenied(failure)?PERMISSION_DENIED:"프로세서 결과 검증에 실패했습니다.";
            tx(()->{
                leases.lockRun(run.runId());
                var processor=leases.lockProcessor(plan.processorRunId());
                var attempt=leases.lockAttempt(attemptId);
                if(processor!=null && attempt!=null && "FINALIZING".equals(attempt.status())
                        && "FINALIZING".equals(processor.status())) {
                    dao.finishAttempt(attemptValues(attemptId,new PythonScriptRunner.Result("FAILED",0,"","",message,Map.of()),message));
                    dao.processorStatus(values(plan.processorRunId(),"FAILED",message));
                }
                return null;
            });
            return new NodeResult(Map.of(),message);
        }
    }

    private List<OutputPlan> prepareOutputs(RunRow run,String attemptId,Path directory,Map<String,String> dirs,
            Map<String,List<Path>> files,String version) {
        var result=new ArrayList<OutputPlan>();
        var existing=dao.attemptOutputs(run.runId()).stream().filter(o->o.attemptId().equals(attemptId)).toList();
        for(var port:definitions.processorOutputs(version)) {
            if(files.get(port.portName()).isEmpty())continue;
            var metadata=dao.outputConstraints(port.portId());
            var config=metadata==null?Map.<String,Object>of():ProcessorRequest.object(metadata);
            var old=existing.stream().filter(o->o.processorOutputId().equals(port.portId())).findFirst().orElse(null);
            var expected=new LinkedHashMap<String,String>();
            for(var file:files.get(port.portName())) {
                var internal=directory.resolve(dirs.get(port.portName())).relativize(file).toString().replace('\\','/');
                var relative=settings.workDirectory().toAbsolutePath().normalize().relativize(file.toAbsolutePath().normalize()).toString().replace('\\','/');
                require(expected.put(internal,relative)==null,"출력 파일 경로가 중복됩니다.");
            }
            var prepared=artifacts.prepareOutput(attemptId,port.portId(),settings.workRootKey(),expected,
                    Boolean.TRUE.equals(config.get("protected")),old==null?null:old.artifactId());
            result.add(new OutputPlan(port,config,prepared));
        }
        return result;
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
            if(old==null)dao.insertAttemptOutputRow(new AttemptOutputRow(id(),attemptId,port.portId(),artifact,at,at,actor,actor));
            registered.put(port.portName(),artifact);
        }
        return registered;
    }

    private void checkRunAccess(RunRow expected) {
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

    private Detail admittedDetail(RunRow run) {
        processorAccess.checkRead(run.createdBy(),run.workspaceId());
        return detail(run.runId());
    }

    /** 이전 JVM의 종료를 확인하고 DB 소유권을 획득한 경우에만 기존 DAG를 재개한다. */
    public void recover(RecoveryRun candidate) {
        var owner=instances.current();
        // 작업 제출 실패도 소유권과 함께 롤백하고 커밋 뒤에만 DAG를 재개한다.
        var committed=new java.util.concurrent.CompletableFuture<Boolean>();
        try {
            tx(()->{
                var locked=leases.lockRun(candidate.runId());
                if(locked==null || !"RUNNING".equals(locked.status())
                        || !liveness.confirmedDead(leases.instance(candidate.ownerInstanceId()),owner)) return null;
                var values=new HashMap<String,Object>();
                values.put("runId",candidate.runId());values.put("owner",owner.instanceId());
                values.put("previous",candidate.ownerInstanceId());values.put("now",leases.now());values.put("actor","0");
                if(dao.setExecutionOwner(values)!=1) return null;
                var previous=SecurityContextHolder.getContext();
                var context=SecurityContextHolder.createEmptyContext();
                context.setAuthentication(org.springframework.security.authentication.UsernamePasswordAuthenticationToken
                        .authenticated(locked.createdBy(),null,List.of()));
                SecurityContextHolder.setContext(context);
                try {
                    var restored=loadContext(locked,true);
                    coordinator.dispatch(()->{ if(committed.join()) runAdmitted(restored); });
                } finally {
                    SecurityContextHolder.setContext(previous);
                }
                return null;
            });
            committed.complete(true);
        } finally {
            committed.complete(false);
        }
    }

    private PythonScriptRunner.Launch launchForStart(ProcessorContext plan) {
        return plan.launch()!=null?plan.launch():runner.resolve(plan.plugin(),plan.docker());
    }

    private static boolean isPermissionDenied(Exception failure) {
        return failure instanceof AccessDeniedException||failure instanceof BadCredentialsException;
    }

    private void validateInput(String workspaceId,InputRef ref){
        require(ref!=null,"입력 참조가 없습니다.");
        require(ref.artifactId()!=null&&ref.datasetId()==null&&ref.versionId()==null&&ref.kind()==null
                &&ref.labelVersionId()==null,"완성된 아티팩트 ID만 입력할 수 있습니다.");
        var artifact=artifacts.artifact(ref.artifactId());
        if(!workspaceId.equals(artifact.workspaceId()))throw new AccessDeniedException("다른 공간의 아티팩트는 사용할 수 없습니다.");
        require("AVAILABLE".equals(artifact.status()),"이용 가능한 아티팩트만 입력할 수 있습니다.");
    }
    private Map<String,Object> materialize(Path directory,Map<String,String> inputs)throws IOException{
        var result=new LinkedHashMap<String,Object>();
        for(var input:inputs.entrySet()){
            var artifact=artifacts.artifact(input.getValue());require("AVAILABLE".equals(artifact.status()),"입력 아티팩트를 사용할 수 없습니다.");
            result.put(input.getKey(),ProcessorRequest.referenceInput(artifact,artifacts.files(artifact.artifactId()),
                    file->storage.resolvePath(file.rootKey(),file.relativePath()).toAbsolutePath().normalize().toString()));
        }return result;
    }
    private Map<String,List<Path>> validateOutputs(Path directory,Map<String,String> directories,Map<String,List<String>> outputs,List<Map<String,Object>> ports)throws IOException{
        require(outputs.keySet().equals(directories.keySet()),"선언한 출력 포트와 결과 포트가 일치하지 않습니다.");var result=new LinkedHashMap<String,List<Path>>();
        for(var port:directories.entrySet()){
            var names=outputs.get(port.getKey());require(names!=null,"출력 포트 값은 목록이어야 합니다.");
            boolean required=ports.stream().anyMatch(p->p.get("name").equals(port.getKey())&&Boolean.TRUE.equals(p.get("required")));
            require(!required||!names.isEmpty(),"필수 출력 포트가 비었습니다: "+port.getKey());var paths=new ArrayList<Path>();var unique=new HashSet<Path>();var root=directory.resolve(port.getValue());
            for(var name:names){require(name!=null&&!name.contains("\\"),"출력 경로 형식이 올바르지 않습니다.");var relative=Path.of(name);var path=directory.resolve(relative).normalize();
                require(!relative.isAbsolute()&&path.startsWith(root)&&Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)&&path.toRealPath().startsWith(root)&&unique.add(path.toRealPath()),"출력 경로 범위·파일 존재·중복을 확인해 주세요.");paths.add(path);
            }result.put(port.getKey(),paths);
        }return result;
    }
    private void fail(String processorId,String attemptId,PythonScriptRunner.Result result,String message){tx(()->{dao.finishAttempt(attemptValues(attemptId,result,message));dao.processorStatus(values(processorId,"FAILED",message));return null;});}
    private Map<String,Object> attemptValues(String id,PythonScriptRunner.Result result,String error){var values=values(id,error==null?result.status():result.status().equals("TIMED_OUT")?"TIMED_OUT":"FAILED",error);values.put("exitCode",result.exitCode());values.put("stdoutText",result.stdout());values.put("stderrText",result.stderr());return values;}
    private Map<String,Object> values(String id,String status,String error){var values=new HashMap<String,Object>();values.put("id",id);values.put("status",status);values.put("error",error==null?null:error.substring(0,Math.min(error.length(),2000)));values.put("now",now());values.put("actor",actor());return values;}
    private <T>T tx(Supplier<T> work){return transaction.execute(status->work.get());}
    private Detail detail(String id){return new Detail(dao.run(id),dao.inputs(id),dao.processors(id),dao.attempts(id),dao.attemptInputs(id),dao.attemptOutputs(id),dao.outputs(id));}
    @PreAuthorize("@authorizationService.hasPermission('stage:execution:read')")
    public Detail get(String runId){var run=dao.run(runId);if(run==null)throw new NoSuchElementException("실행 기록이 없습니다.");member(run.workspaceId());return tx(()->detail(runId));}
    @PreAuthorize("@authorizationService.hasPermission('stage:execution:read')")
    public List<RunRow> list(String stageId){var stage=definitions.stage(stageId);if(stage==null)throw new NoSuchElementException("스테이지가 없습니다.");member(stage.workspaceId());return dao.runs(stageId);}
    private void member(String workspace){if(!Boolean.TRUE.equals(definitions.isMember(workspace,actor())))throw new AccessDeniedException("활성 공간 멤버십이 필요합니다.");}
    private static String actor(){return SecurityContextHolder.getContext().getAuthentication().getName();}
    private static String id(){return UUID.randomUUID().toString();}
    private static OffsetDateTime now(){return OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);}
    private static void require(boolean condition,String message){if(!condition)throw new IllegalArgumentException(message);}
}
