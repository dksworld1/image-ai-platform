package com.imageaiplatform.stage.service;

import com.imageaiplatform.stage.dao.StageDao;
import com.imageaiplatform.stage.dao.StageExecutionDao;
import com.imageaiplatform.stage.domain.StageDefinition;
import com.imageaiplatform.stage.domain.StageExecution;
import com.imageaiplatform.stage.domain.StageExecution.*;
import com.imageaiplatform.stage.domain.StageExecutionRows.*;
import com.imageaiplatform.stage.domain.StageExecutionProperties;
import com.imageaiplatform.stage.domain.PythonScriptRunner;
import com.imageaiplatform.stage.domain.StageExecutionCoordinator;
import com.imageaiplatform.stage.domain.StageExecutionCoordinator.NodeResult;
import com.imageaiplatform.stage.domain.StageConflictException;
import com.imageaiplatform.artifact.service.ArtifactService;
import com.imageaiplatform.dataset.service.DatasetVersionService;
import com.imageaiplatform.auth.service.AuthorizationService;
import java.io.IOException;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** 동기 실행 엔진. 파이썬 실행 중에는 DB 트랜잭션을 유지하지 않습니다. */
@Service
@EnableConfigurationProperties(StageExecutionProperties.class)
public class StageExecutionService {
    private final StageService stages;private final StageDao definitions;private final StageExecutionDao dao;
    private final ArtifactService artifacts;private final DatasetVersionService datasets;private final AuthorizationService authorization;
    private final PythonScriptRunner runner;private final StageExecutionProperties settings;private final TransactionTemplate transaction;
    private final StageExecutionCoordinator coordinator;
    private final JsonMapper json=JsonMapper.builder().build();
    public StageExecutionService(StageService stages,StageDao definitions,StageExecutionDao dao,ArtifactService artifacts,
            DatasetVersionService datasets,AuthorizationService authorization,PythonScriptRunner runner,StageExecutionProperties settings,StageExecutionCoordinator coordinator,
            @Qualifier("appTransactionManager") PlatformTransactionManager manager){
        this.stages=stages;this.definitions=definitions;this.dao=dao;this.artifacts=artifacts;this.datasets=datasets;
        this.authorization=authorization;this.runner=runner;this.settings=settings;this.coordinator=coordinator;this.transaction=new TransactionTemplate(manager);
    }
    private record Plan(StageDefinition.ProcessorNode node,String processorRunId,PluginRow plugin,PythonScriptRunner.Launch launch,Map<String,Object> parameters) {}
    private record Prepared(String artifactId,String datasetId,String versionId) {}

    @PreAuthorize("@authorizationService.hasPermission('stage:execution:run')")
    @org.springframework.transaction.annotation.Transactional(value="appTransactionManager", propagation=org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public Detail execute(String stageId,String versionId,Request request){
        require(settings.workDirectory()!=null&&settings.timeout()!=null&&!settings.timeout().isNegative()&&!settings.timeout().isZero()&&settings.maxLogBytes()!=null&&settings.maxLogBytes()>0&&settings.maxLogBytes()<=1048576,"실행 작업 경로·제한 시간·로그 설정을 확인해 주세요.");
        var definition=stages.get(stageId,versionId);
        if(!"PUBLISHED".equals(definition.version().status()))throw new StageConflictException("공개된 스테이지 버전만 실행할 수 있습니다.");
        for(var permission:List.of("pipeline:artifact:read","pipeline:artifact:create","pipeline:artifact:update"))authorization.requirePermission(actor(),permission);
        require(request!=null&&request.inputs()!=null,"입력 바인딩이 필요합니다.");
        var d=definition.definition();var names=new HashSet<String>();d.inputs().forEach(i->names.add(i.name()));
        require(names.containsAll(request.inputs().keySet()),"정의되지 않은 외부 입력입니다.");
        var plans=new LinkedHashMap<String,Plan>();
        for(var n:d.processorNodes()){
            var plugin=dao.plugin(n.processorVersionId());var launch=runner.resolve(plugin);
            var parameters=new LinkedHashMap<>(object(plugin.parameterDefaultsJson()));parameters.putAll(n.parameters());
            plans.put(n.key(),new Plan(n,id(),plugin,launch,parameters));
        }
        var prepared=new LinkedHashMap<String,Prepared>();
        var runId=id();var time=now();var actor=actor();
        var run=tx(()->{
            for(var i:request.inputs().entrySet())prepared.put(i.getKey(),prepareInput(definition.stage().workspaceId(),i.getValue()));
            for(var b:d.inputBindings()){
                var plan=plans.get(b.targetProcessorNodeKey());
                boolean required=definitions.processorInputs(plan.plugin().processorVersionId()).stream().anyMatch(p->p.portName().equals(b.targetPort())&&Boolean.TRUE.equals(p.required()));
                require(!required||prepared.containsKey(b.inputKey()),"필수 외부 입력이 없습니다: "+b.inputKey());
            }
            var value=new RunRow(runId,versionId,definition.stage().workspaceId(),"RUNNING",null,time,null,time,time,actor,actor);dao.insertRunRow(value);
            var inputs=definitions.inputs(versionId);for(var i:inputs){var ref=prepared.get(i.inputName());if(ref!=null)dao.insertInputRow(new InputRow(id(),runId,i.stageInputId(),ref.artifactId(),ref.datasetId(),ref.versionId(),time,time,actor,actor));}
            var nodes=definitions.nodes(versionId);for(var p:plans.values()){
                var nid=nodes.stream().filter(n->n.clientKey().equals(p.node().key())).findFirst().orElseThrow().processorNodeId();
                dao.insertProcessorRunRow(new ProcessorRunRow(p.processorRunId(),runId,nid,p.plugin().processorVersionId(),"WAITING",json.writeValueAsString(p.parameters()),time,time,actor,actor));
            }
            return value;
        });
        var scheduled=coordinator.execute(d,(key,committed)->{
            var inputs=new LinkedHashMap<String,String>();
            for(var binding:d.inputBindings())if(binding.targetProcessorNodeKey().equals(key)&&prepared.containsKey(binding.inputKey()))
                inputs.put(binding.targetPort(),prepared.get(binding.inputKey()).artifactId());
            for(var edge:d.processorEdges())if(edge.targetProcessorNodeKey().equals(key))
                { var artifact=committed.get(List.of(edge.sourceProcessorNodeKey(),edge.sourcePort()));
                    if(artifact!=null)inputs.put(edge.targetPort(),artifact); }
            return executeProcessor(run,plans.get(key),Map.copyOf(inputs));
        });
        if(scheduled.error()!=null) {
            tx(()->{dao.skipWaiting(values(runId,"SKIPPED",scheduled.error()));dao.finishRun(values(runId,"FAILED",scheduled.error()));return null;});
            return detail(runId);
        }
        var results=scheduled.outputs();
        try {
        tx(()->{
            var at=now();for(var o:definitions.outputs(versionId)){
                var node=definitions.nodes(versionId).stream().filter(n->n.processorNodeId().equals(o.sourceProcessorNodeId())).findFirst().orElseThrow();
                var port=definitions.processorOutputs(node.processorVersionId()).stream().filter(p->p.portId().equals(o.sourceProcessorOutputId())).findFirst().orElseThrow();
                var artifact=results.get(List.of(node.clientKey(),port.portName()));
                if(artifact!=null)dao.insertOutputRow(new OutputRow(id(),runId,o.stageOutputId(),artifact,at,at,actor,actor));
            }
            dao.finishRun(values(runId,"SUCCEEDED",null));return null;
        });
        }catch(RuntimeException failure){tx(()->{dao.finishRun(values(runId,"FAILED","스테이지 최종 출력 확정에 실패했습니다."));return null;});}

        return detail(runId);
    }

    private NodeResult executeProcessor(RunRow run,Plan plan,Map<String,String> inputs) {
        var runId=run.runId();var attemptId=id();var actor=actor();
        PythonScriptRunner.Result result=null;
        try {
            var ports=definitions.processorInputs(plan.plugin().processorVersionId());
            tx(()->{
                var at=now();dao.processorStatus(values(plan.processorRunId(),"RUNNING",null));
                dao.insertAttemptRow(new AttemptRow(attemptId,plan.processorRunId(),1,"RUNNING",null,"","",null,at,null,at,at,actor,actor));
                for(var p:ports)if(inputs.containsKey(p.portName()))dao.insertAttemptInputRow(new AttemptInputRow(id(),attemptId,p.portId(),inputs.get(p.portName()),at,at,actor,actor));return null;
            });
            var requestedDirectory=settings.workDirectory().toAbsolutePath().normalize().resolve(runId).resolve(attemptId);Files.createDirectories(requestedDirectory);var directory=requestedDirectory.toRealPath();
            var inputManifest=materialize(directory,inputs);
            var outputDirs=new LinkedHashMap<String,String>();
            var outputPorts=new ArrayList<Map<String,Object>>();
            for(var p:definitions.processorOutputs(plan.plugin().processorVersionId())){
                var constraints=dao.outputConstraints(p.portId());var metadata=constraints==null?Map.<String,Object>of():object(constraints);
                outputPorts.add(Map.of("name",p.portName(),"required",!Boolean.FALSE.equals(metadata.get("required"))));
            }
            for(var p:definitions.processorOutputs(plan.plugin().processorVersionId())){
                require(p.portName().matches("[a-zA-Z][a-zA-Z0-9_-]*"),"출력 포트 이름 형식을 확인해 주세요.");
                var relative="outputs/"+p.portName();Files.createDirectories(directory.resolve(relative));outputDirs.put(p.portName(),relative);
            }
            var executionRequest=new LinkedHashMap<String,Object>();executionRequest.put("contractVersion",plan.plugin().contractVersion());executionRequest.put("parameters",plan.parameters());executionRequest.put("inputs",inputManifest);executionRequest.put("outputs",outputDirs);
            executionRequest.put("ports",Map.of("inputs",ports.stream().map(p->Map.of("name",p.portName(),"required",Boolean.TRUE.equals(p.required()))).toList(),"outputs",outputPorts));
            result=runner.run(plan.launch(),directory,executionRequest);
            if(!result.status().equals("SUCCEEDED")){fail(plan.processorRunId(),attemptId,result,result.error());return new NodeResult(Map.of(),result.error());}
            var files=validateOutputs(directory,outputDirs,result.outputs(),outputPorts);
            var completed=result;
            var outputs=tx(()->{
                var registered=new LinkedHashMap<String,String>();var at=now();
                for(var port:definitions.processorOutputs(plan.plugin().processorVersionId())){
                    if(files.get(port.portName()).isEmpty())continue;
                    var constraints=dao.outputConstraints(port.portId());
                    var metadata=constraints==null?Map.<String,Object>of():object(constraints);
                    var artifact=artifacts.createArtifact(run.workspaceId(),(String)metadata.getOrDefault("dataType","files"),(String)metadata.get("schemaName"),(String)metadata.get("schemaVersion"),"스테이지 실행 출력",null,false);
                    for(var file:files.get(port.portName()))try(var stream=Files.newInputStream(file)){
                        var internalName=directory.resolve(outputDirs.get(port.portName())).relativize(file).toString().replace('\\','/');
                        artifacts.addFile(artifact.artifactId(),internalName,"application/octet-stream",stream,Files.size(file));
                    }catch(IOException e){throw new IllegalStateException("출력 파일을 등록할 수 없습니다.",e);}
                    artifacts.completeArtifact(artifact.artifactId());registered.put(port.portName(),artifact.artifactId());
                    dao.insertAttemptOutputRow(new AttemptOutputRow(id(),attemptId,port.portId(),artifact.artifactId(),at,at,actor,actor));
                }
                dao.finishAttempt(attemptValues(attemptId,completed,null));dao.processorStatus(values(plan.processorRunId(),"SUCCEEDED",null));return registered;
            });
            return new NodeResult(outputs,null);
        }catch(Exception failure){
            var message=failure instanceof IllegalArgumentException?failure.getMessage():"입출력 준비 또는 결과 저장에 실패했습니다.";
            if(result==null)result=new PythonScriptRunner.Result("FAILED",null,"","",message,Map.of());
            fail(plan.processorRunId(),attemptId,result,message);return new NodeResult(Map.of(),message);
        }
    }

    private Prepared prepareInput(String workspaceId,InputRef ref){
        require(ref!=null,"입력 참조가 없습니다.");
        require(ref.labelVersionId()==null,"라벨 버전은 업무 접수에서 스냅샷 아티팩트로 변환해야 합니다.");
        if(ref.artifactId()!=null){
            require(ref.datasetId()==null&&ref.versionId()==null&&ref.kind()==null,"아티팩트 또는 데이터셋 버전 하나만 지정해 주세요.");
            var artifact=artifacts.artifact(ref.artifactId());
            if(!workspaceId.equals(artifact.workspaceId()))throw new AccessDeniedException("다른 공간의 아티팩트는 사용할 수 없습니다.");
            require("AVAILABLE".equals(artifact.status()),"이용 가능한 아티팩트만 입력할 수 있습니다.");return new Prepared(artifact.artifactId(),null,null);
        }
        require(ref.datasetId()!=null&&ref.versionId()!=null,"데이터셋과 고정 버전 ID가 필요합니다.");
        if(datasets.targets().stream().noneMatch(d->d.datasetId().equals(ref.datasetId())&&d.workspaceId().equals(workspaceId)))throw new AccessDeniedException("같은 공간의 데이터셋 버전만 사용할 수 있습니다.");
        require(ref.kind()==null||List.of("images","files").contains(ref.kind()),"입력 종류는 images 또는 files여야 합니다.");
        var entries=datasets.entries(ref.datasetId(),ref.versionId()).stream().filter(e->ref.kind()==null||ref.kind().equals(e.kind())).toList();require(!entries.isEmpty(),"빈 데이터셋 버전은 입력할 수 없습니다.");
        var artifact=artifacts.createArtifact(workspaceId,"dataset",null,null,"데이터셋 버전 입력: "+ref.versionId(),null,false);
        for(var entry:entries)try(var content=datasets.content(ref.datasetId(),ref.versionId(),entry.kind(),entry.entryId()).contents()){
            artifacts.addFile(artifact.artifactId(),ref.kind()==null?entry.kind()+"/"+entry.originalFilename():entry.originalFilename(),entry.mediaType(),content,entry.sizeBytes());
        }catch(IOException e){throw new IllegalStateException("데이터셋 입력을 고정할 수 없습니다.",e);}
        artifacts.completeArtifact(artifact.artifactId());return new Prepared(artifact.artifactId(),ref.datasetId(),ref.versionId());
    }
    private Map<String,Object> materialize(Path directory,Map<String,String> inputs)throws Exception{
        var result=new LinkedHashMap<String,Object>();int number=0;
        for(var input:inputs.entrySet()){
            var artifact=artifacts.artifact(input.getValue());require("AVAILABLE".equals(artifact.status()),"입력 아티팩트를 사용할 수 없습니다.");
            var fileList=new ArrayList<Map<String,Object>>();var prefix="inputs/"+(number++);Files.createDirectories(directory.resolve(prefix));
            for(var file:artifacts.files(artifact.artifactId())){
                var relative=prefix+"/"+file.fileId();var path=directory.resolve(relative);
                try(var contents=artifacts.content(artifact.artifactId(),file.fileId()).contents()){Files.copy(contents,path);}
                var digest=MessageDigest.getInstance("SHA-256");try(var content=Files.newInputStream(path)){byte[] buffer=new byte[8192];int n;while((n=content.read(buffer))!=-1)digest.update(buffer,0,n);}
                require(Files.size(path)==file.sizeBytes()&&HexFormat.of().formatHex(digest.digest()).equals(file.checksum()),"입력 파일 검증에 실패했습니다.");
                require(path.toFile().setReadOnly(),"입력 복사본을 읽기 전용으로 만들 수 없습니다.");
                fileList.add(Map.of("path",relative,"internalName",file.internalName(),"mediaType",file.mediaType(),"sizeBytes",file.sizeBytes(),"checksum",file.checksum()));
            }
            result.put(input.getKey(),Map.of("artifactId",artifact.artifactId(),"dataType",artifact.dataType(),"files",fileList));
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
    private Map<String,Object> object(String value){return json.readValue(value,new TypeReference<Map<String,Object>>(){});}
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
