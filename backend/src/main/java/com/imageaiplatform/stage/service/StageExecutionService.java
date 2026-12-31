package com.imageaiplatform.stage.service;

import com.imageaiplatform.artifact.domain.ArtifactConflictException;
import com.imageaiplatform.artifact.service.ArtifactService;
import com.imageaiplatform.pipeline.domain.PipelineExecutionContext;
import com.imageaiplatform.stage.dao.GpuLeaseDao;
import com.imageaiplatform.stage.dao.StageDao;
import com.imageaiplatform.stage.dao.StageExecutionDao;
import com.imageaiplatform.stage.domain.PythonScriptRunner;
import com.imageaiplatform.stage.domain.StageConflictException;
import com.imageaiplatform.stage.domain.StageExecution.*;
import com.imageaiplatform.stage.domain.StageExecutionCoordinator.NodeResult;
import com.imageaiplatform.stage.domain.StageExecutionCoordinator;
import com.imageaiplatform.stage.domain.StageExecutionProperties;
import com.imageaiplatform.stage.domain.StageExecutionRows.*;
import com.imageaiplatform.stage.service.StageAdmissionService.ProcessorContext;
import com.imageaiplatform.stage.service.StageAdmissionService.StageContext;
import com.imageaiplatform.stage.service.StageRunService.OutputPlan;
import com.imageaiplatform.storage.domain.ArtifactStorage;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/** 동기 실행 엔진. 파이썬 실행 중에는 DB 트랜잭션을 유지하지 않습니다. */
@Service
@EnableConfigurationProperties(StageExecutionProperties.class)
public class StageExecutionService {
    private static final Logger log = LoggerFactory.getLogger(StageExecutionService.class);
    @org.springframework.beans.factory.annotation.Value("${app.stage-execution.execution-mode:native}")
    private com.imageaiplatform.stage.domain.ExecutionMode executionMode;
    private static final String PERMISSION_DENIED = "PERMISSION_DENIED";
    private final StageAdmissionService admission;
    private final StageRunService runs;
    private final StageService stages;private final StageDao definitions;private final StageExecutionDao dao;
    private final ArtifactService artifacts;private final ArtifactStorage storage;private final ProcessorAccessService processorAccess;
    private final PythonScriptRunner runner;private final StageExecutionProperties settings;
    private final StageExecutionCoordinator coordinator;
    private final GpuNodeExecutor gpuExecutor;
    private final GpuExecutionEvidence evidence;
    private final GpuLeaseDao leases;
    private final JavaInstanceRegistry instances;
    private final DockerAttemptService docker;
    private final GpuExecutionService gpuExecution;
    private final JavaInstanceLiveness liveness;
    public StageExecutionService(StageAdmissionService admission,StageRunService runs,StageService stages,StageDao definitions,StageExecutionDao dao,ArtifactService artifacts,
            ProcessorAccessService processorAccess,ArtifactStorage storage,PythonScriptRunner runner,StageExecutionProperties settings,StageExecutionCoordinator coordinator,
            GpuNodeExecutor gpuExecutor,GpuExecutionEvidence evidence,GpuLeaseDao leases,JavaInstanceRegistry instances,
            GpuExecutionService gpuExecution,JavaInstanceLiveness liveness,DockerAttemptService docker){
        this.admission=admission;this.runs=runs;this.stages=stages;this.definitions=definitions;this.dao=dao;this.artifacts=artifacts;this.storage=storage;
        this.processorAccess=processorAccess;this.runner=runner;this.settings=settings;this.coordinator=coordinator;this.docker=docker;
        this.gpuExecutor=gpuExecutor;this.evidence=evidence;this.leases=leases;
        this.instances=instances;
        this.gpuExecution=gpuExecution;this.liveness=liveness;
    }
    @PreAuthorize("@authorizationService.hasPermission('stage:execution:run') and @authorizationService.hasPermission('stage:execution:read')")
    @Transactional(value="appTransactionManager", propagation=Propagation.NOT_SUPPORTED)
    public Detail execute(String stageId,String versionId,Request request){
        return admit(stageId,versionId,request,false,id->{},null,executionMode.name());
    }

    /** 업무 실행 연결을 스테이지 접수와 같은 트랜잭션에서 확정한다. */
    @PreAuthorize("@authorizationService.hasPermission('stage:execution:run') and @authorizationService.hasPermission('stage:execution:read')")
    @Transactional(value="appTransactionManager", propagation=Propagation.NOT_SUPPORTED)
    public Detail executeLinked(String stageId,String versionId,Request request,java.util.function.Consumer<String> link) {
        return admit(stageId,versionId,request,false,link,null,executionMode.name());
    }

    @PreAuthorize("@authorizationService.hasPermission('stage:execution:run') and @authorizationService.hasPermission('stage:execution:read')")
    @Transactional(value="appTransactionManager", propagation=Propagation.NOT_SUPPORTED)
    public Detail accept(String stageId,String versionId,Request request) {
        return admit(stageId,versionId,request,true,id->{},null,executionMode.name());
    }

    /** 상위 실행 행을 잠근 트랜잭션에서 스테이지 실행과 연결을 함께 저장한다. */
    @Transactional("appTransactionManager")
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
        var stageContext=admission.create(definition, request, useGpu, mode, link, asynchronous);
        var run=stageContext.run();
        if(!asynchronous) runAdmitted(stageContext);
        return admittedDetail(run);
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void dispatch(StageAdmissionService.StageAccepted event) {
        coordinator.dispatch(() -> runAdmitted(event.context()));
    }

    private void runAdmitted(StageContext context) {
        var run=context.run();
        var d=context.definition();
        var prepared=context.inputs();
        var plans=context.processors();
        var runId=run.runId();
        log.debug("[실행] 스테이지 시작 | pipelineRunId={} stageRunId={} stageVersionId={} mode={} processors={}",
                context.pipeline()==null?null:context.pipeline().pipelineRunId(),runId,run.stageVersionId(),run.executionMode(),plans.size());
        var scheduled=coordinator.executeAsync(d,(key,committed)->{
            var inputs=new LinkedHashMap<String,String>();
            for(var binding:d.inputBindings())if(binding.targetProcessorNodeKey().equals(key)&&prepared.containsKey(binding.inputKey()))
                inputs.put(binding.targetPort(),prepared.get(binding.inputKey()));
            for(var edge:d.processorEdges())if(edge.targetProcessorNodeKey().equals(key))
                { var artifact=committed.get(List.of(edge.sourceProcessorNodeKey(),edge.sourcePort()));
                    if(artifact!=null)inputs.put(edge.targetPort(),artifact); }
            var plan=plans.get(key);
            var existing=dao.processors(runId).stream().filter(p->p.processorRunId().equals(plan.processorRunId())).findFirst().orElseThrow();
            log.debug("[실행] 프로세서 실행 계획 확인 | stageRunId={} processorRunId={} processorVersionId={} status={} device={} runtimeRef={} inputs={}",
                    runId,plan.processorRunId(),plan.plugin().processorVersionId(),existing.status(),
                    Boolean.TRUE.equals(plan.plugin().gpuRequired())?"GPU":"CPU",plan.plugin().runtimeRef(),inputs);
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
                log.debug("[실행] 기존 프로세서 시도 복구 | processorRunId={} attemptId={} status={}",
                        plan.processorRunId(),attempt.attemptId(),attempt.status());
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
            runs.failStage(context, scheduled.error());
            log.debug("[실행] 프로세서 실행 실패로 스테이지 종료 | stageRunId={}",runId);
            return;
        }
        var results=scheduled.outputs();
        try {
            runs.finishStage(context, results);
            log.debug("[실행] 스테이지 출력 확정 완료 | stageRunId={} status=SUCCEEDED",runId);
        }catch(RuntimeException failure){
            log.debug("[실행] 스테이지 출력 확정 실패 | stageRunId={} cause={}",runId,failure.getClass().getSimpleName());
            var message=isPermissionDenied(failure)?PERMISSION_DENIED:"스테이지 최종 출력 확정에 실패했습니다.";
            runs.failStage(context, message);
        }

    }

    private CompletableFuture<NodeResult> executeProcessor(RunRow run,ProcessorContext plan,Map<String,String> inputs) {
        var runId=run.runId();var attemptId=id();
        boolean attemptStarted=false;
        boolean dockerManaged=false;
        PythonScriptRunner.Result result=null;
        try {
            var ports=definitions.processorInputs(plan.plugin().processorVersionId());
            runs.beginAttempt(run, plan, attemptId, ports, inputs);
            attemptStarted=true;
            log.debug("[실행] CPU 실행 시도 준비 | processorRunId={} attemptId={} mode={}",plan.processorRunId(),attemptId,run.executionMode());
            if(plan.docker()) {
                var launch=launchForStart(plan);
                dockerManaged=true; // 이후 상태 전이는 Docker 감시 경로가 담당한다.
                docker.launchCpu(run,plan.processorRunId(),attemptId,launch);
                return finishDockerCpu(run,plan,attemptId);
            }
            var requestedDirectory=settings.workDirectory().toAbsolutePath().normalize().resolve("stage-"+runId).resolve("attempt-"+attemptId);Files.createDirectories(requestedDirectory);var directory=requestedDirectory.toRealPath();
            var inputManifest=materialize(directory,inputs);
            var request=ProcessorRequest.create(directory,plan.plugin().contractVersion(),ProcessorRequest.object(plan.parametersJson()),inputManifest,
                    ports,definitions.processorOutputs(plan.plugin().processorVersionId()),dao);
            var outputDirs=request.outputDirs();
            runs.checkRunAccess(run);
            log.debug("[실행] 네이티브 Python 실행 | attemptId={}",attemptId);
            result=runner.run(launchForStart(plan),directory,request.body());
            log.debug("[실행] 네이티브 Python 종료 | attemptId={} status={} exitCode={}",attemptId,result.status(),result.exitCode());
            if(!result.status().equals("SUCCEEDED")){runs.failAttempt(plan.processorRunId(),attemptId,result,result.error());return CompletableFuture.completedFuture(new NodeResult(Map.of(),result.error()));}
            var files=validateOutputs(directory,outputDirs,result.outputs(),request.outputPorts());
            runs.checkRunAccess(run);
            var outputPlans=prepareOutputs(run,attemptId,directory,outputDirs,files,plan.plugin().processorVersionId());
            var outputs=runs.finishNative(run, plan, attemptId, outputPlans, result);
            log.debug("[실행] 프로세서 출력 아티팩트 등록 완료 | processorRunId={} attemptId={} outputs={}",plan.processorRunId(),attemptId,outputs);
            return CompletableFuture.completedFuture(new NodeResult(outputs,null));
        }catch(Exception failure){
            log.debug("[실행] CPU 실행 처리 실패 | processorRunId={} attemptId={} cause={}",plan.processorRunId(),attemptId,failure.getClass().getSimpleName());
            var message=isPermissionDenied(failure)?PERMISSION_DENIED:
                    failure instanceof IllegalArgumentException||failure instanceof ArtifactConflictException?failure.getMessage():"입출력 준비 또는 결과 저장에 실패했습니다.";
            if(dockerManaged) throw new IllegalStateException(message,failure);
            if(attemptStarted){
                if(result==null)result=new PythonScriptRunner.Result("FAILED",null,"","",message,Map.of());
                runs.failAttempt(plan.processorRunId(),attemptId,result,message);
            }else{
                runs.failBeforeStart(runId, plan, message);
            }
            return CompletableFuture.completedFuture(new NodeResult(Map.of(),message));
        }
    }

    private CompletableFuture<NodeResult> finishDockerCpu(RunRow run,ProcessorContext plan,String id) {
        var job=docker.awaitCpu(id);
        if(!"FINALIZING".equals(job.status())) {
            var error=job.error()==null || job.error().isBlank()?"Docker CPU 실행에 실패했습니다.":job.error();
            return CompletableFuture.completedFuture(new NodeResult(Map.of(),error));
        }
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
            runs.checkRunAccess(run);
            var outputPlans=prepareOutputs(run,attemptId,directory,dirs,files,plan.plugin().processorVersionId());
            var outputs=runs.finishManaged(run, plan, attemptId, outputPlans, names);
            log.debug("[실행] 프로세서 출력 아티팩트 등록 완료 | processorRunId={} attemptId={} outputs={}",plan.processorRunId(),attemptId,outputs);
            return new NodeResult(outputs,null);
        } catch(IOException failure) {
            throw new java.io.UncheckedIOException(failure);
        } catch(java.io.UncheckedIOException failure) {
            throw failure;
        } catch(IllegalArgumentException | ArtifactConflictException | AccessDeniedException | NoSuchElementException failure) {
            log.debug("[실행] 프로세서 결과 검증 실패 | processorRunId={} attemptId={} cause={}",plan.processorRunId(),attemptId,failure.getClass().getSimpleName());
            String message=isPermissionDenied(failure)?PERMISSION_DENIED:"프로세서 결과 검증에 실패했습니다.";
            runs.failFinalization(run, plan, attemptId, message);
            return new NodeResult(Map.of(),message);
        }
    }

    private List<OutputPlan> prepareOutputs(RunRow run,String attemptId,Path directory,Map<String,String> dirs,
            Map<String,List<Path>> files,String version) throws IOException {
        // 실행 디렉터리와 저장소가 사용하는 실제 루트를 기준으로 상대 경로를 계산한다.
        var workRoot=settings.workDirectory().toRealPath();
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
                var relative=workRoot.relativize(file).toString().replace('\\','/');
                require(expected.put(internal,relative)==null,"출력 파일 경로가 중복됩니다.");
            }
            var prepared=artifacts.prepareOutput(attemptId,port.portId(),settings.workRootKey(),expected,
                    Boolean.TRUE.equals(config.get("protected")),old==null?null:old.artifactId());
            result.add(new OutputPlan(port,config,prepared));
        }
        return result;
    }

    private Detail admittedDetail(RunRow run) {
        processorAccess.checkRead(run.createdBy(),run.workspaceId());
        return detail(run.runId());
    }

    /** 이전 JVM의 종료를 확인하고 DB 소유권을 획득한 경우에만 기존 DAG를 재개한다. */
    @Transactional(value="appTransactionManager", propagation=Propagation.NOT_SUPPORTED)
    public void recover(RecoveryRun candidate) {
        // 작업 제출 실패도 소유권과 함께 롤백하고 커밋 뒤에만 DAG를 재개한다.
        var committed=new CompletableFuture<Boolean>();
        try {
            admission.claimRecovery(candidate, restored -> coordinator.dispatch(() -> {
                if (committed.join()) runAdmitted(restored);
            }));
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
    private Detail detail(String id){return new Detail(dao.run(id),dao.inputs(id),dao.processors(id),dao.attempts(id),dao.attemptInputs(id),dao.attemptOutputs(id),dao.outputs(id));}
    @PreAuthorize("@authorizationService.hasPermission('stage:execution:read')")
    @Transactional(value="appTransactionManager", readOnly=true)
    public Detail get(String runId){var run=dao.run(runId);if(run==null)throw new NoSuchElementException("실행 기록이 없습니다.");member(run.workspaceId());return detail(runId);}
    @PreAuthorize("@authorizationService.hasPermission('stage:execution:read')")
    public List<RunRow> list(String stageId){var stage=definitions.stage(stageId);if(stage==null)throw new NoSuchElementException("스테이지가 없습니다.");member(stage.workspaceId());return dao.runs(stageId);}
    private void member(String workspace){if(!Boolean.TRUE.equals(definitions.isMember(workspace,actor())))throw new AccessDeniedException("활성 공간 멤버십이 필요합니다.");}
    private static String actor(){return SecurityContextHolder.getContext().getAuthentication().getName();}
    private static String id(){return UUID.randomUUID().toString();}
    private static void require(boolean condition,String message){if(!condition)throw new IllegalArgumentException(message);}
}
