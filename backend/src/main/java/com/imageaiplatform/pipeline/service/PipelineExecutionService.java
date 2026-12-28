package com.imageaiplatform.pipeline.service;

import com.imageaiplatform.pipeline.domain.PipelineExecutionContext;
import com.imageaiplatform.artifact.service.ArtifactService;
import com.imageaiplatform.pipeline.dao.PipelineDao;
import com.imageaiplatform.pipeline.dao.PipelineExecutionDao;
import com.imageaiplatform.pipeline.domain.PipelineExecution.*;
import com.imageaiplatform.stage.dao.StageExecutionDao;
import com.imageaiplatform.stage.dao.GpuLeaseDao;
import com.imageaiplatform.stage.domain.StageExecution;
import com.imageaiplatform.stage.service.ProcessorAccessService;
import com.imageaiplatform.stage.service.StageExecutionService;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 확정된 파이프라인 그래프를 실행 이력과 대조하여 준비된 스테이지만 접수한다. */
@Service
public class PipelineExecutionService {
    @org.springframework.beans.factory.annotation.Value("${app.stage-execution.execution-mode:native}")
    private com.imageaiplatform.stage.domain.ExecutionMode executionMode;
    private static final Logger log=LoggerFactory.getLogger(PipelineExecutionService.class);
    private final PipelineDao definitions;
    private final PipelineExecutionDao runs;
    private final StageExecutionDao stages;
    private final GpuLeaseDao locks;
    private final StageExecutionService execution;
    private final ProcessorAccessService access;
    private final ArtifactService artifacts;
    private final TransactionTemplate tx;

    public PipelineExecutionService(PipelineDao definitions,PipelineExecutionDao runs,StageExecutionDao stages,
            StageExecutionService execution,ProcessorAccessService access,ArtifactService artifacts,GpuLeaseDao locks,
            @Qualifier("appTransactionManager") PlatformTransactionManager manager) {
        this.definitions=definitions;this.runs=runs;this.stages=stages;this.execution=execution;
        this.access=access;this.artifacts=artifacts;this.locks=locks;this.tx=new TransactionTemplate(manager);
    }

    @PreAuthorize("@authorizationService.hasPermission('pipeline:definition:read')")
    public Detail start(String pipelineId,String versionId,Request request) {
        return startLinked(pipelineId,()->versionId,request,id->{});
    }

    @PreAuthorize("@authorizationService.hasPermission('pipeline:definition:read')")
    public Detail startLinked(String expectedPipelineId,java.util.function.Supplier<String> resolveVersion,
            Request request,java.util.function.Consumer<String> link) {
        String actor=actor();
        String id=tx.execute(s->{
            var versionId=resolveVersion.get();
            var version=definitions.version(versionId);
            if(version==null||!"PUBLISHED".equals(version.status())||
                    (expectedPipelineId!=null&&!expectedPipelineId.equals(version.pipelineId())))
                throw new IllegalArgumentException("공개된 파이프라인 버전이 필요합니다.");
            var pipelineId=version.pipelineId();
            var pipeline=definitions.pipeline(pipelineId);
            if(pipeline==null)throw new NoSuchElementException("파이프라인이 없습니다.");
            access.check(actor,pipeline.workspaceId());
            var inputs=definitions.inputs(versionId);
            var names=new HashSet<String>();inputs.forEach(i->names.add(i.inputName()));
            if(request==null||request.inputs()==null||!names.equals(request.inputs().keySet()))
                throw new IllegalArgumentException("파이프라인 입력을 모두 지정해 주세요.");
            for(var artifactId:request.inputs().values()) {
                if(artifactId==null)throw new IllegalArgumentException("아티팩트 ID가 필요합니다.");
                var artifact=artifacts.artifact(artifactId);
                if(!pipeline.workspaceId().equals(artifact.workspaceId()))throw new AccessDeniedException("다른 공간의 입력입니다.");
                if(!"AVAILABLE".equals(artifact.status()))throw new IllegalArgumentException("사용할 수 없는 아티팩트입니다.");
            }
            var now=now();var runId=id();
            runs.insert(new Run(runId,versionId,pipeline.workspaceId(),request.useGpu(),executionMode.name(),"RUNNING",null,now,null,now,now,actor,actor));
            for(var input:inputs)runs.insert(new Input(id(),runId,input.pipelineInputId(),
                    request.inputs().get(input.inputName()),now,now,actor,actor));
            link.accept(runId);
            return runId;
        });
        try { advance(id); }
        catch(RuntimeException failure) {
            // 접수는 이미 커밋되었으므로 주기 복구에서 같은 실행을 재확인한다.
            log.warn("파이프라인 실행 {}의 초기 진행을 다음 주기에 재확인합니다.",id,failure);
        }
        return detail(id);
    }

    @PreAuthorize("@authorizationService.hasPermission('stage:execution:read')")
    public Detail get(String id) {
        var run=runs.run(id);
        if(run==null)throw new NoSuchElementException("파이프라인 실행이 없습니다.");
        access.checkRead(actor(),run.workspaceId());
        return detail(id);
    }

    /** 알림이 사라져도 DB에 남은 실행을 같은 절차로 조사한다. */
    public void recoverPending() {
        for(var id:runs.running()) {
            var run=runs.run(id);
            if(run==null)continue;
            var previous=SecurityContextHolder.getContext();
            var context=SecurityContextHolder.createEmptyContext();
            context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(run.createdBy(),null,List.of()));
            SecurityContextHolder.setContext(context);
            try { advance(id); }
            catch(RuntimeException failure) { log.warn("파이프라인 실행 {}을 다음 주기에 재확인합니다.",id,failure); }
            finally { SecurityContextHolder.setContext(previous); }
        }
    }

    private void advance(String id) {
        tx.executeWithoutResult(s->{
            var run=runs.lock(id);
            if(run==null||!"RUNNING".equals(run.status()))return;
            var context=PipelineExecutionContext.from(run,runs.inputs(id));
            String actor=context.userKey();
            try { access.check(actor,context.workspaceId()); }
            catch(AccessDeniedException denied) {
                fail(id,"PERMISSION_DENIED");return;
            }
            var version=context.pipelineVersionId();
            var nodes=definitions.nodes(version);
            var edges=definitions.edges(version);
            var bindings=definitions.bindings(version);

            var existing=new HashMap<String,Stage>();
            for(var stage:runs.stages(id))existing.put(stage.stageNodeId(),stage);
            if(existing.values().stream().anyMatch(n->"FAILED".equals(n.status()))) {
                fail(id,"선행 스테이지 실행에 실패했습니다.");return;
            }
            var catalog=definitions.stages(context.workspaceId());
            for(var node:nodes) {
                if(existing.containsKey(node.stageNodeId()))continue;
                var parents=edges.stream().filter(e->e.targetStageNodeId().equals(node.stageNodeId())).toList();
                if(parents.stream().anyMatch(e->!existing.containsKey(e.sourceStageNodeId())
                        ||!"SUCCEEDED".equals(existing.get(e.sourceStageNodeId()).status())))continue;
                var ports=definitions.stageInputs(node.stageVersionId());
                var values=new LinkedHashMap<String,StageExecution.InputRef>();
                for(var binding:bindings)if(binding.targetStageNodeId().equals(node.stageNodeId())) {
                    var port=portName(ports,binding.targetStageInputId());
                    var artifact=context.inputArtifacts().get(binding.pipelineInputId());
                    if(artifact!=null)values.put(port,new StageExecution.InputRef(artifact,null,null,null));
                }
                for(var edge:parents) {
                    var parent=existing.get(edge.sourceStageNodeId());
                    var artifact=stages.outputs(parent.runId()).stream()
                            .filter(o->o.stageOutputId().equals(edge.sourceStageOutputId()))
                            .map(o->o.artifactId()).findFirst();
                    artifact.ifPresent(a->values.put(portName(ports,edge.targetStageInputId()),
                            new StageExecution.InputRef(a,null,null,null)));
                }
                if(ports.stream().anyMatch(p->Boolean.TRUE.equals(p.required())&&!values.containsKey(p.portName()))) {
                    fail(id,"필수 스테이지 입력이 없습니다.");return;
                }
                var stage=catalog.stream().filter(v->v.stageVersionId().equals(node.stageVersionId()))
                        .findFirst().orElseThrow();
                var detail=execution.acceptPipeline(stage.stageId(),node.stageVersionId(),
                        new StageExecution.Request(values),context,stageRunId->runs.link(stageRunId,id,node.stageNodeId()));
                existing.put(node.stageNodeId(),new Stage(node.stageNodeId(),detail.run().runId(),"RUNNING",null));
            }
            if(existing.size()!=nodes.size()||existing.values().stream().anyMatch(n->!"SUCCEEDED".equals(n.status())))return;
            var stored=new HashSet<String>();
            for(var output:runs.outputs(id))stored.add(output.pipelineOutputId());
            var now=now();
            var pending=new LinkedHashMap<String,String>();
            for(var output:definitions.outputs(version)) {
                if(stored.contains(output.pipelineOutputId()))continue;
                var source=existing.get(output.sourceStageNodeId());
                var artifact=stages.outputs(source.runId()).stream()
                        .filter(o->o.stageOutputId().equals(output.sourceStageOutputId()))
                        .map(o->o.artifactId()).findFirst();
                if(artifact.isEmpty()) {
                    fail(id,"파이프라인 출력이 없습니다.");return;
                }
                pending.put(output.pipelineOutputId(),artifact.get());
            }
            pending.forEach((output,artifact)->runs.insert(new Output(id(),id,output,artifact,now,now,actor,actor)));
            runs.finish(id,"SUCCEEDED",null,now,"0");
        });
    }

    private void fail(String id,String error) {
        // 스테이지 시작 승인도 stage_run 행을 먼저 잠그므로 진행 중인 승인을 직렬화한다.
        var stageIds=runs.stages(id).stream().map(Stage::runId).sorted().toList();
        stageIds.forEach(locks::lockRun);
        var at=now();
        for(var stageId:stageIds)
            stages.skipWaiting(Map.of("id",stageId,"now",at,"actor","0"));
        runs.finish(id,"FAILED",error,now(),"0");
    }

    private Detail detail(String id) { return new Detail(runs.run(id),runs.inputs(id),runs.stages(id),runs.outputs(id)); }
    private static String portName(List<com.imageaiplatform.pipeline.domain.PipelineRows.PortRow> ports,String id) {
        return ports.stream().filter(p->p.portId().equals(id)).findFirst().orElseThrow().portName();
    }
    private static String actor() { return SecurityContextHolder.getContext().getAuthentication().getName(); }
    private static String id() { return UUID.randomUUID().toString(); }
    private static OffsetDateTime now() { return OffsetDateTime.now(ZoneOffset.UTC); }
}
