package com.imageaiplatform.pipeline.service;

import com.imageaiplatform.pipeline.dao.PipelineDao;
import com.imageaiplatform.pipeline.domain.PipelineRows.*;
import com.imageaiplatform.pipeline.domain.PipelineDefinition;
import com.imageaiplatform.pipeline.domain.PipelineDefinition.*;
import com.imageaiplatform.pipeline.domain.PipelineConflictException;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional("appTransactionManager")
public class PipelineService {
    private final PipelineDao dao;
    public PipelineService(PipelineDao dao) { this.dao = dao; }

    @PreAuthorize("@authorizationService.hasPermission('pipeline:definition:read')")
    @Transactional(value="appTransactionManager", readOnly=true)
    public List<PipelineRow> list(String workspaceId) { member(workspaceId); return dao.list(workspaceId); }

    @PreAuthorize("@authorizationService.hasPermission('pipeline:definition:read')")
    @Transactional(value="appTransactionManager", readOnly=true)
    public List<Stage> stages(String workspaceId) { member(workspaceId); return catalog(workspaceId); }

    @PreAuthorize("@authorizationService.hasPermission('pipeline:definition:create')")
    public Detail create(String workspaceId, String name, String description) {
        member(workspaceId); text(name, 200); optionalText(description, 2000);
        var now=now(); var actor=actor();
        var pipeline=new PipelineRow(id(), workspaceId, name.trim(), description, now,now,actor,actor);
        dao.insertPipelineRow(pipeline);
        var version=new VersionRow(id(),pipeline.pipelineId(),1,"DRAFT",0L,BigDecimal.ZERO,BigDecimal.ZERO,BigDecimal.ONE,description,now,now,actor,actor);
        dao.insertVersionRow(version);
        return detail(pipeline,version);
    }

    @PreAuthorize("@authorizationService.hasPermission('pipeline:definition:read')")
    public Detail get(String pipelineId, String versionId) {
        var pipeline=pipeline(pipelineId); member(pipeline.workspaceId());
        var versions=dao.versions(pipelineId);
        var version=version(pipelineId,versionId==null ? versions.getFirst().pipelineVersionId() : versionId,true);
        return detail(pipeline,version);
    }

    @PreAuthorize("@authorizationService.hasPermission('pipeline:definition:update')")
    public Detail save(String pipelineId, String versionId, PipelineDefinition definition) {
        var pipeline=pipeline(pipelineId); manage(pipeline);
        var version=version(pipelineId,versionId,true); writable(version,definition==null?null:definition.expectedRevision());
        optionalText(definition.versionDescription(),2000);
        validate(pipeline,definition,false);
        replace(version,definition);
        var changed=changed(version,"DRAFT",definition.viewport(),definition.versionDescription()); dao.updateVersion(changed);dao.touchPipeline(pipelineId,changed.updatedAt(),actor());
        return detail(dao.pipeline(pipelineId),changed);
    }

    @PreAuthorize("@authorizationService.hasPermission('pipeline:definition:publish')")
    public Detail publish(String pipelineId,String versionId,Long revision) {
        var pipeline=pipeline(pipelineId); manage(pipeline);
        var version=version(pipelineId,versionId,true);writable(version,revision);
        var definition=definition(version);validate(pipeline,definition,true);
        var changed=changed(version,"PUBLISHED",definition.viewport(),null);dao.updateVersion(changed);dao.touchPipeline(pipelineId,changed.updatedAt(),actor());
        return detail(dao.pipeline(pipelineId),changed);
    }

    @PreAuthorize("@authorizationService.hasPermission('pipeline:definition:update')")
    public Detail nextDraft(String pipelineId,String baseVersionId) {
        var pipeline=dao.lockPipeline(pipelineId);if(pipeline==null)throw new NoSuchElementException("파이프라인이 없습니다.");manage(pipeline);
        var versions=dao.versions(pipelineId);
        var base=version(pipelineId,baseVersionId,false);
        if(!base.status().equals("PUBLISHED"))throw new PipelineConflictException("공개 버전을 선택해 주세요.");
        var now=now();var actor=actor();
        var draft=new VersionRow(id(),pipelineId,versions.stream().mapToInt(VersionRow::versionNo).max().orElse(0)+1,"DRAFT",0L,base.viewportX(),base.viewportY(),base.viewportZoom(),base.description(),now,now,actor,actor);
        dao.insertVersionRow(draft);replace(draft,definition(base));dao.touchPipeline(pipelineId,now,actor);
        return detail(dao.pipeline(pipelineId),draft);
    }

    private List<Stage> catalog(String workspaceId) {
        return dao.stages(workspaceId).stream().map(p->new Stage(p.stageVersionId(),p.stageId(),p.name(),p.versionNo(),dao.stageInputs(p.stageVersionId()),dao.stageOutputs(p.stageVersionId()))).toList();
    }
    private Detail detail(PipelineRow pipeline,VersionRow version) {return new Detail(pipeline,version,dao.versions(pipeline.pipelineId()),canManage(pipeline),definition(version));}
    private PipelineDefinition definition(VersionRow version) {
        var nodes=dao.nodes(version.pipelineVersionId());var inputs=dao.inputs(version.pipelineVersionId());
        var keys=nodes.stream().collect(Collectors.toMap(NodeRow::stageNodeId,NodeRow::clientKey));
        var inputKeys=inputs.stream().collect(Collectors.toMap(InputRow::pipelineInputId,InputRow::inputName));
        var inputPorts=new HashMap<String,String>();var outputPorts=new HashMap<String,String>();
        for(var node:nodes){for(var p:dao.stageInputs(node.stageVersionId()))inputPorts.put(p.portId(),p.portName());for(var p:dao.stageOutputs(node.stageVersionId()))outputPorts.put(p.portId(),p.portName());}
        return new PipelineDefinition(1,version.revision(),version.description(),new Viewport(version.viewportX(),version.viewportY(),version.viewportZoom()),
            inputs.stream().map(i->new Input(i.inputName(),i.inputName(),i.description(),new Position(i.positionX(),i.positionY()))).toList(),
            nodes.stream().map(n->new StageNode(n.clientKey(),n.stageVersionId(),n.label(),new Position(n.positionX(),n.positionY()))).toList(),
            dao.edges(version.pipelineVersionId()).stream().map(e->new Edge(keys.get(e.sourceStageNodeId()),outputPorts.get(e.sourceStageOutputId()),keys.get(e.targetStageNodeId()),inputPorts.get(e.targetStageInputId()))).toList(),
            dao.bindings(version.pipelineVersionId()).stream().map(b->new Binding(inputKeys.get(b.pipelineInputId()),keys.get(b.targetStageNodeId()),inputPorts.get(b.targetStageInputId()))).toList(),
            dao.outputs(version.pipelineVersionId()).stream().map(o->new Output(o.outputName(),keys.get(o.sourceStageNodeId()),outputPorts.get(o.sourceStageOutputId()),new Position(o.positionX(),o.positionY()))).toList());
    }

    private void validate(PipelineRow pipeline,PipelineDefinition d,boolean publish) {
        require(d!=null&&Integer.valueOf(1).equals(d.schemaVersion())&&d.viewport()!=null,"정의 형식 버전을 확인해 주세요.");
        coordinate(d.viewport().x());coordinate(d.viewport().y());require(d.viewport().zoom()!=null&&d.viewport().zoom().compareTo(new BigDecimal("0.1"))>=0&&d.viewport().zoom().compareTo(new BigDecimal("4"))<=0,"확대 비율은 0.1~4입니다.");
        require(d.stageNodes()!=null&&d.stageEdges()!=null&&d.inputs()!=null&&d.inputBindings()!=null&&d.outputs()!=null,"정의 목록을 생략할 수 없습니다.");
        var stages=index(catalog(pipeline.workspaceId()),Stage::stageVersionId);
        var nodes=new LinkedHashMap<String,StageNode>();
        for(var n:d.stageNodes()){
            require(n!=null,"노드가 없습니다.");text(n.key(),100);text(n.label(),200);position(n.position());
            require(nodes.put(n.key(),n)==null,"중복 노드 키입니다.");
            require(stages.containsKey(n.stageVersionId()),"같은 공간의 공개 스테이지를 선택해 주세요.");
        }
        var inputs=new HashSet<String>();for(var i:d.inputs()){
            require(i!=null,"입력이 없습니다.");text(i.key(),100);text(i.name(),100);optionalText(i.description(),2000);position(i.position());
            require(i.key().equals(i.name())&&inputs.add(i.key()),"입력 이름과 키는 같고 고유해야 합니다.");
        }
        var targets=new HashSet<List<String>>();var successors=new HashMap<String,List<String>>();var indegree=new HashMap<String,Integer>();nodes.keySet().forEach(k->indegree.put(k,0));
        for(var e:d.stageEdges()){
            require(e!=null,"연결이 없습니다.");port(nodes,stages,e.sourceStageNodeKey(),e.sourcePort(),false);port(nodes,stages,e.targetStageNodeKey(),e.targetPort(),true);
            require(!e.sourceStageNodeKey().equals(e.targetStageNodeKey()),"자기 연결은 허용하지 않습니다.");
            require(targets.add(List.of(e.targetStageNodeKey(),e.targetPort())),"입력에는 하나의 공급원만 연결할 수 있습니다.");
            successors.computeIfAbsent(e.sourceStageNodeKey(),k->new ArrayList<>()).add(e.targetStageNodeKey());indegree.merge(e.targetStageNodeKey(),1,Integer::sum);
        }
        var usedInputs=new HashSet<String>();
        for(var b:d.inputBindings()){
            require(b!=null&&inputs.contains(b.inputKey()),"외부 입력을 찾을 수 없습니다.");port(nodes,stages,b.targetStageNodeKey(),b.targetPort(),true);
            require(targets.add(List.of(b.targetStageNodeKey(),b.targetPort())),"내부·외부 공급원이 중복됐습니다.");usedInputs.add(b.inputKey());
        }
        var queue=new ArrayDeque<String>();indegree.forEach((k,v)->{if(v==0)queue.add(k);});int visited=0;
        while(!queue.isEmpty()){var n=queue.remove();visited++;for(var next:successors.getOrDefault(n,List.of()))if(indegree.merge(next,-1,Integer::sum)==0)queue.add(next);}
        require(visited==nodes.size(),"순환 연결은 허용하지 않습니다.");
        var outputNames=new HashSet<String>();for(var o:d.outputs()){
            require(o!=null,"출력이 없습니다.");text(o.name(),100);position(o.position());require(outputNames.add(o.name()),"중복 출력 이름입니다.");port(nodes,stages,o.sourceStageNodeKey(),o.sourcePort(),false);
        }
        if(publish){
            require(!nodes.isEmpty()&&!d.outputs().isEmpty(),"공개하려면 스테이지와 파이프라인 출력이 필요합니다.");
            require(usedInputs.containsAll(inputs),"연결되지 않은 외부 입력이 있습니다.");
            for(var n:nodes.values())for(var p:stages.get(n.stageVersionId()).inputs())if(Boolean.TRUE.equals(p.required()))require(targets.contains(List.of(n.key(),p.portName())),"필수 입력이 연결되지 않았습니다: "+n.label()+" / "+p.portName());
        }
    }
    private PortRow port(Map<String,StageNode> nodes,Map<String,Stage> stages,String key,String name,boolean input){
        var n=nodes.get(key);require(n!=null,"연결 대상 노드가 없습니다.");
        var p=stages.get(n.stageVersionId());
        return (input?p.inputs():p.outputs()).stream().filter(v->v.portName().equals(name)).findFirst().orElseThrow(()->new IllegalArgumentException("스테이지 포트를 찾을 수 없습니다."));
    }

    /** 전체 정의를 교체하되 유지되는 구성 행의 ID와 생성 감사 정보는 보존합니다. */
    private void replace(VersionRow v,PipelineDefinition d){
        var oldNodes=index(dao.nodes(v.pipelineVersionId()),NodeRow::clientKey);var oldInputs=index(dao.inputs(v.pipelineVersionId()),InputRow::inputName);
        var oldEdges=index(dao.edges(v.pipelineVersionId()),e->List.of(e.sourceStageNodeId(),e.sourceStageOutputId(),e.targetStageNodeId(),e.targetStageInputId()));
        var oldBindings=index(dao.bindings(v.pipelineVersionId()),b->List.of(b.pipelineInputId(),b.targetStageNodeId(),b.targetStageInputId()));
        var oldOutputs=index(dao.outputs(v.pipelineVersionId()),OutputRow::outputName);
        var pipeline=pipeline(v.pipelineId());var stages=index(catalog(pipeline.workspaceId()),Stage::stageVersionId);
        var graphNodes=index(d.stageNodes(),StageNode::key);
        var now=now();var actor=actor();
        dao.deleteBindingRow(v.pipelineVersionId());dao.deleteEdgeRow(v.pipelineVersionId());dao.deleteOutputRow(v.pipelineVersionId());dao.deleteNodeRow(v.pipelineVersionId());dao.deleteInputRow(v.pipelineVersionId());
        var nodeIds=new HashMap<String,String>();var inputIds=new HashMap<String,String>();
        for(var n:d.stageNodes()){
            var old=oldNodes.get(n.key());var nid=old==null?id():old.stageNodeId();nodeIds.put(n.key(),nid);
            dao.insertNodeRow(new NodeRow(nid,v.pipelineVersionId(),n.key(),n.stageVersionId(),n.label(),n.position().x(),n.position().y(),old==null?now:old.createdAt(),now,old==null?actor:old.createdBy(),actor));
        }
        for(var i:d.inputs()){
            var old=oldInputs.get(i.key());var iid=old==null?id():old.pipelineInputId();inputIds.put(i.key(),iid);
            dao.insertInputRow(new InputRow(iid,v.pipelineVersionId(),i.name(),i.description(),i.position().x(),i.position().y(),old==null?now:old.createdAt(),now,old==null?actor:old.createdBy(),actor));
        }
        for(var e:d.stageEdges()){
            var sn=nodeIds.get(e.sourceStageNodeKey());var so=port(graphNodes,stages,e.sourceStageNodeKey(),e.sourcePort(),false).portId();
            var tn=nodeIds.get(e.targetStageNodeKey());var ti=port(graphNodes,stages,e.targetStageNodeKey(),e.targetPort(),true).portId();
            var old=oldEdges.get(List.of(sn,so,tn,ti));dao.insertEdgeRow(new EdgeRow(old==null?id():old.edgeId(),v.pipelineVersionId(),sn,so,tn,ti,old==null?now:old.createdAt(),now,old==null?actor:old.createdBy(),actor));
        }
        for(var b:d.inputBindings()){
            var ii=inputIds.get(b.inputKey());var tn=nodeIds.get(b.targetStageNodeKey());var ti=port(graphNodes,stages,b.targetStageNodeKey(),b.targetPort(),true).portId();
            var old=oldBindings.get(List.of(ii,tn,ti));dao.insertBindingRow(new BindingRow(old==null?id():old.bindingId(),ii,tn,ti,old==null?now:old.createdAt(),now,old==null?actor:old.createdBy(),actor));
        }
        for(var o:d.outputs()){
            var old=oldOutputs.get(o.name());dao.insertOutputRow(new OutputRow(old==null?id():old.pipelineOutputId(),v.pipelineVersionId(),o.name(),nodeIds.get(o.sourceStageNodeKey()),port(graphNodes,stages,o.sourceStageNodeKey(),o.sourcePort(),false).portId(),o.position().x(),o.position().y(),old==null?now:old.createdAt(),now,old==null?actor:old.createdBy(),actor));
        }
    }
    private VersionRow changed(VersionRow v,String status,Viewport p,String description){return new VersionRow(v.pipelineVersionId(),v.pipelineId(),v.versionNo(),status,v.revision()+1,p.x(),p.y(),p.zoom(),description==null?v.description():description.isBlank()?null:description.trim(),v.createdAt(),now(),v.createdBy(),actor());}
    private PipelineRow pipeline(String id){var s=dao.pipeline(id);if(s==null)throw new NoSuchElementException("파이프라인이 없습니다.");return s;}
    private VersionRow version(String pipelineId,String id,boolean lock){var v=lock?dao.lockVersion(id):dao.version(id);if(v==null||!v.pipelineId().equals(pipelineId))throw new NoSuchElementException("버전이 없습니다.");return v;}
    private void writable(VersionRow v,Long revision){require(revision!=null,"expectedRevision이 필요합니다.");if(!v.status().equals("DRAFT")||!revision.equals(v.revision()))throw new PipelineConflictException("공개 버전이거나 다른 변경이 저장됐습니다. 다시 불러와 주세요.");}
    private void member(String workspaceId){if(workspaceId==null||!Boolean.TRUE.equals(dao.isMember(workspaceId,actor())))throw new AccessDeniedException("활성 워크스페이스 멤버십이 필요합니다.");}
    private boolean canManage(PipelineRow s){return s.createdBy().equals(actor())||Boolean.TRUE.equals(dao.isManager(s.workspaceId(),actor()));}
    private void manage(PipelineRow s){member(s.workspaceId());if(!canManage(s))throw new AccessDeniedException("생성자 또는 공간 관리자만 변경할 수 있습니다.");}
    private static <T,K> Map<K,T> index(List<T> rows,Function<T,K> key){return rows.stream().collect(Collectors.toMap(key,Function.identity()));}
    private static void position(Position p){require(p!=null,"좌표가 필요합니다.");coordinate(p.x());coordinate(p.y());}
    private static void coordinate(BigDecimal n){require(n!=null&&n.abs().compareTo(new BigDecimal("1000000000"))<=0&&n.scale()<=4,"좌표 범위 또는 정밀도를 확인해 주세요.");}
    private static void text(String s,int max){require(s!=null&&!s.isBlank()&&s.length()<=max,"필수 문자열 길이를 확인해 주세요.");}
    private static void optionalText(String s,int max){require(s==null||s.length()<=max,"문자열 길이를 확인해 주세요.");}
    private static void require(boolean ok,String message){if(!ok)throw new IllegalArgumentException(message);}
    private static String actor(){return SecurityContextHolder.getContext().getAuthentication().getName();}
    private static String id(){return UUID.randomUUID().toString();}
    private static OffsetDateTime now(){return OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);}
}
