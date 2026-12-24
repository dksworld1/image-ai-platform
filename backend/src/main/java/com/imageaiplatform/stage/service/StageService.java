package com.imageaiplatform.stage.service;

import com.imageaiplatform.stage.dao.StageDao;
import com.imageaiplatform.stage.domain.StageRows.*;
import com.imageaiplatform.stage.domain.StageDefinition;
import com.imageaiplatform.stage.domain.StageDefinition.*;
import com.imageaiplatform.stage.domain.StageConflictException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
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
public class StageService {
    private final StageDao dao;
    private final ObjectMapper json = tools.jackson.databind.json.JsonMapper.builder().build();
    public StageService(StageDao dao) { this.dao = dao; }

    @PreAuthorize("@authorizationService.hasPermission('stage:definition:read')")
    @Transactional(value="appTransactionManager", readOnly=true)
    public List<StageRow> list(String workspaceId) { member(workspaceId); return dao.list(workspaceId); }

    @PreAuthorize("@authorizationService.hasPermission('stage:definition:read')")
    @Transactional(value="appTransactionManager", readOnly=true)
    public List<Processor> processors(String workspaceId) { member(workspaceId); return catalog(workspaceId); }

    @PreAuthorize("@authorizationService.hasPermission('stage:definition:create')")
    public Detail create(String workspaceId, String name, String description) {
        member(workspaceId); text(name, 200); optionalText(description, 2000);
        var now=now(); var actor=actor();
        var stage=new StageRow(id(), workspaceId, name.trim(), description, now,now,actor,actor);
        dao.insertStageRow(stage);
        var version=new VersionRow(id(),stage.stageId(),1,"DRAFT",0L,BigDecimal.ZERO,BigDecimal.ZERO,BigDecimal.ONE,now,now,actor,actor);
        dao.insertVersionRow(version);
        return detail(stage,version);
    }

    @PreAuthorize("@authorizationService.hasPermission('stage:definition:read')")
    public Detail get(String stageId, String versionId) {
        var stage=stage(stageId); member(stage.workspaceId());
        var versions=dao.versions(stageId);
        var version=version(stageId,versionId==null ? versions.getFirst().stageVersionId() : versionId,true);
        return detail(stage,version);
    }

    /** 저장된 실행의 고정 정의를 복구할 때 사용한다. 실행 권한은 각 노드에서 다시 확인한다. */
    StageDefinition executionDefinition(String versionId) {
        var version=dao.version(versionId);
        if(version==null || !"PUBLISHED".equals(version.status()))
            throw new IllegalStateException("공개된 실행 정의를 찾을 수 없습니다.");
        return definition(version);
    }

    @PreAuthorize("@authorizationService.hasPermission('stage:definition:update')")
    public Detail save(String stageId, String versionId, StageDefinition definition) {
        var stage=stage(stageId); manage(stage);
        var version=version(stageId,versionId,true); writable(version,definition==null?null:definition.expectedRevision());
        validate(stage,definition,false);
        replace(version,definition);
        var changed=changed(version,"DRAFT",definition.viewport()); dao.updateVersion(changed);dao.touchStage(stageId,changed.updatedAt(),actor());
        return detail(dao.stage(stageId),changed);
    }

    @PreAuthorize("@authorizationService.hasPermission('stage:definition:publish')")
    public Detail publish(String stageId,String versionId,Long revision) {
        var stage=stage(stageId); manage(stage);
        var version=version(stageId,versionId,true);writable(version,revision);
        var definition=definition(version);validate(stage,definition,true);
        var changed=changed(version,"PUBLISHED",definition.viewport());dao.updateVersion(changed);dao.touchStage(stageId,changed.updatedAt(),actor());
        return detail(dao.stage(stageId),changed);
    }

    @PreAuthorize("@authorizationService.hasPermission('stage:definition:update')")
    public Detail nextDraft(String stageId,String baseVersionId) {
        var stage=dao.lockStage(stageId);if(stage==null)throw new NoSuchElementException("스테이지가 없습니다.");manage(stage);
        var versions=dao.versions(stageId);
        if(versions.stream().anyMatch(v->v.status().equals("DRAFT")))throw new StageConflictException("이미 작성본이 있습니다.");
        var base=version(stageId,baseVersionId,false);
        if(!base.status().equals("PUBLISHED"))throw new StageConflictException("공개 버전을 선택해 주세요.");
        var now=now();var actor=actor();
        var draft=new VersionRow(id(),stageId,versions.stream().mapToInt(VersionRow::versionNo).max().orElse(0)+1,"DRAFT",0L,base.viewportX(),base.viewportY(),base.viewportZoom(),now,now,actor,actor);
        dao.insertVersionRow(draft);replace(draft,definition(base));dao.touchStage(stageId,now,actor);
        return detail(dao.stage(stageId),draft);
    }

    private List<Processor> catalog(String workspaceId) {
        return dao.processors(workspaceId).stream().map(p->new Processor(p.processorVersionId(),p.processorId(),p.name(),p.versionNo(),object(p.parameterDefaultsJson()),dao.processorInputs(p.processorVersionId()),dao.processorOutputs(p.processorVersionId()))).toList();
    }
    private Detail detail(StageRow stage,VersionRow version) {return new Detail(stage,version,dao.versions(stage.stageId()),canManage(stage),definition(version));}
    private StageDefinition definition(VersionRow version) {
        var nodes=dao.nodes(version.stageVersionId());var inputs=dao.inputs(version.stageVersionId());
        var keys=nodes.stream().collect(Collectors.toMap(NodeRow::processorNodeId,NodeRow::clientKey));
        var inputKeys=inputs.stream().collect(Collectors.toMap(InputRow::stageInputId,InputRow::inputName));
        var inputPorts=new HashMap<String,String>();var outputPorts=new HashMap<String,String>();
        for(var node:nodes){for(var p:dao.processorInputs(node.processorVersionId()))inputPorts.put(p.portId(),p.portName());for(var p:dao.processorOutputs(node.processorVersionId()))outputPorts.put(p.portId(),p.portName());}
        return new StageDefinition(1,version.revision(),new Viewport(version.viewportX(),version.viewportY(),version.viewportZoom()),
            inputs.stream().map(i->new Input(i.inputName(),i.inputName(),i.description(),new Position(i.positionX(),i.positionY()))).toList(),
            nodes.stream().map(n->new ProcessorNode(n.clientKey(),n.processorVersionId(),n.label(),new Position(n.positionX(),n.positionY()),object(n.parametersJson()))).toList(),
            dao.edges(version.stageVersionId()).stream().map(e->new Edge(keys.get(e.sourceProcessorNodeId()),outputPorts.get(e.sourceProcessorOutputId()),keys.get(e.targetProcessorNodeId()),inputPorts.get(e.targetProcessorInputId()))).toList(),
            dao.bindings(version.stageVersionId()).stream().map(b->new Binding(inputKeys.get(b.stageInputId()),keys.get(b.targetProcessorNodeId()),inputPorts.get(b.targetProcessorInputId()))).toList(),
            dao.outputs(version.stageVersionId()).stream().map(o->new Output(o.outputName(),keys.get(o.sourceProcessorNodeId()),outputPorts.get(o.sourceProcessorOutputId()),new Position(o.positionX(),o.positionY()))).toList());
    }

    private void validate(StageRow stage,StageDefinition d,boolean publish) {
        require(d!=null&&Integer.valueOf(1).equals(d.schemaVersion())&&d.viewport()!=null,"정의 형식 버전을 확인해 주세요.");
        coordinate(d.viewport().x());coordinate(d.viewport().y());require(d.viewport().zoom()!=null&&d.viewport().zoom().compareTo(new BigDecimal("0.1"))>=0&&d.viewport().zoom().compareTo(new BigDecimal("4"))<=0,"확대 비율은 0.1~4입니다.");
        require(d.processorNodes()!=null&&d.processorEdges()!=null&&d.inputs()!=null&&d.inputBindings()!=null&&d.outputs()!=null,"정의 목록을 생략할 수 없습니다.");
        var processors=index(catalog(stage.workspaceId()),Processor::processorVersionId);
        var nodes=new LinkedHashMap<String,ProcessorNode>();
        for(var n:d.processorNodes()){
            require(n!=null,"노드가 없습니다.");text(n.key(),100);text(n.label(),200);position(n.position());
            require(nodes.put(n.key(),n)==null,"중복 노드 키입니다.");
            require(processors.containsKey(n.processorVersionId()),"같은 공간의 공개 프로세서를 선택해 주세요.");
            require(n.parameters()!=null,"매개변수는 JSON 객체여야 합니다.");encode(n.parameters());
        }
        var inputs=new HashSet<String>();for(var i:d.inputs()){
            require(i!=null,"입력이 없습니다.");text(i.key(),100);text(i.name(),100);optionalText(i.description(),2000);position(i.position());
            require(i.key().equals(i.name())&&inputs.add(i.key()),"입력 이름과 키는 같고 고유해야 합니다.");
        }
        var targets=new HashSet<List<String>>();var successors=new HashMap<String,List<String>>();var indegree=new HashMap<String,Integer>();nodes.keySet().forEach(k->indegree.put(k,0));
        for(var e:d.processorEdges()){
            require(e!=null,"연결이 없습니다.");port(nodes,processors,e.sourceProcessorNodeKey(),e.sourcePort(),false);port(nodes,processors,e.targetProcessorNodeKey(),e.targetPort(),true);
            require(!e.sourceProcessorNodeKey().equals(e.targetProcessorNodeKey()),"자기 연결은 허용하지 않습니다.");
            require(targets.add(List.of(e.targetProcessorNodeKey(),e.targetPort())),"입력에는 하나의 공급원만 연결할 수 있습니다.");
            successors.computeIfAbsent(e.sourceProcessorNodeKey(),k->new ArrayList<>()).add(e.targetProcessorNodeKey());indegree.merge(e.targetProcessorNodeKey(),1,Integer::sum);
        }
        var usedInputs=new HashSet<String>();
        for(var b:d.inputBindings()){
            require(b!=null&&inputs.contains(b.inputKey()),"외부 입력을 찾을 수 없습니다.");port(nodes,processors,b.targetProcessorNodeKey(),b.targetPort(),true);
            require(targets.add(List.of(b.targetProcessorNodeKey(),b.targetPort())),"내부·외부 공급원이 중복됐습니다.");usedInputs.add(b.inputKey());
        }
        var queue=new ArrayDeque<String>();indegree.forEach((k,v)->{if(v==0)queue.add(k);});int visited=0;
        while(!queue.isEmpty()){var n=queue.remove();visited++;for(var next:successors.getOrDefault(n,List.of()))if(indegree.merge(next,-1,Integer::sum)==0)queue.add(next);}
        require(visited==nodes.size(),"순환 연결은 허용하지 않습니다.");
        var outputNames=new HashSet<String>();for(var o:d.outputs()){
            require(o!=null,"출력이 없습니다.");text(o.name(),100);position(o.position());require(outputNames.add(o.name()),"중복 출력 이름입니다.");port(nodes,processors,o.sourceProcessorNodeKey(),o.sourcePort(),false);
        }
        if(publish){
            require(!nodes.isEmpty()&&!d.outputs().isEmpty(),"공개하려면 프로세서와 스테이지 출력이 필요합니다.");
            require(usedInputs.containsAll(inputs),"연결되지 않은 외부 입력이 있습니다.");
            for(var n:nodes.values())for(var p:processors.get(n.processorVersionId()).inputs())if(Boolean.TRUE.equals(p.required()))require(targets.contains(List.of(n.key(),p.portName())),"필수 입력이 연결되지 않았습니다: "+n.label()+" / "+p.portName());
        }
    }
    private PortRow port(Map<String,ProcessorNode> nodes,Map<String,Processor> processors,String key,String name,boolean input){
        var n=nodes.get(key);require(n!=null,"연결 대상 노드가 없습니다.");
        var p=processors.get(n.processorVersionId());
        return (input?p.inputs():p.outputs()).stream().filter(v->v.portName().equals(name)).findFirst().orElseThrow(()->new IllegalArgumentException("프로세서 포트를 찾을 수 없습니다."));
    }

    /** 전체 정의를 교체하되 유지되는 구성 행의 ID와 생성 감사 정보는 보존합니다. */
    private void replace(VersionRow v,StageDefinition d){
        var oldNodes=index(dao.nodes(v.stageVersionId()),NodeRow::clientKey);var oldInputs=index(dao.inputs(v.stageVersionId()),InputRow::inputName);
        var oldEdges=index(dao.edges(v.stageVersionId()),e->List.of(e.sourceProcessorNodeId(),e.sourceProcessorOutputId(),e.targetProcessorNodeId(),e.targetProcessorInputId()));
        var oldBindings=index(dao.bindings(v.stageVersionId()),b->List.of(b.stageInputId(),b.targetProcessorNodeId(),b.targetProcessorInputId()));
        var oldOutputs=index(dao.outputs(v.stageVersionId()),OutputRow::outputName);
        var stage=stage(v.stageId());var processors=index(catalog(stage.workspaceId()),Processor::processorVersionId);
        var graphNodes=index(d.processorNodes(),ProcessorNode::key);
        var now=now();var actor=actor();
        dao.deleteBindingRow(v.stageVersionId());dao.deleteEdgeRow(v.stageVersionId());dao.deleteOutputRow(v.stageVersionId());dao.deleteNodeRow(v.stageVersionId());dao.deleteInputRow(v.stageVersionId());
        var nodeIds=new HashMap<String,String>();var inputIds=new HashMap<String,String>();
        for(var n:d.processorNodes()){
            var old=oldNodes.get(n.key());var nid=old==null?id():old.processorNodeId();nodeIds.put(n.key(),nid);
            dao.insertNodeRow(new NodeRow(nid,v.stageVersionId(),n.key(),n.processorVersionId(),n.label(),n.position().x(),n.position().y(),encode(n.parameters()),old==null?now:old.createdAt(),now,old==null?actor:old.createdBy(),actor));
        }
        for(var i:d.inputs()){
            var old=oldInputs.get(i.key());var iid=old==null?id():old.stageInputId();inputIds.put(i.key(),iid);
            dao.insertInputRow(new InputRow(iid,v.stageVersionId(),i.name(),i.description(),i.position().x(),i.position().y(),old==null?now:old.createdAt(),now,old==null?actor:old.createdBy(),actor));
        }
        for(var e:d.processorEdges()){
            var sn=nodeIds.get(e.sourceProcessorNodeKey());var so=port(graphNodes,processors,e.sourceProcessorNodeKey(),e.sourcePort(),false).portId();
            var tn=nodeIds.get(e.targetProcessorNodeKey());var ti=port(graphNodes,processors,e.targetProcessorNodeKey(),e.targetPort(),true).portId();
            var old=oldEdges.get(List.of(sn,so,tn,ti));dao.insertEdgeRow(new EdgeRow(old==null?id():old.edgeId(),v.stageVersionId(),sn,so,tn,ti,old==null?now:old.createdAt(),now,old==null?actor:old.createdBy(),actor));
        }
        for(var b:d.inputBindings()){
            var ii=inputIds.get(b.inputKey());var tn=nodeIds.get(b.targetProcessorNodeKey());var ti=port(graphNodes,processors,b.targetProcessorNodeKey(),b.targetPort(),true).portId();
            var old=oldBindings.get(List.of(ii,tn,ti));dao.insertBindingRow(new BindingRow(old==null?id():old.bindingId(),ii,tn,ti,old==null?now:old.createdAt(),now,old==null?actor:old.createdBy(),actor));
        }
        for(var o:d.outputs()){
            var old=oldOutputs.get(o.name());dao.insertOutputRow(new OutputRow(old==null?id():old.stageOutputId(),v.stageVersionId(),o.name(),nodeIds.get(o.sourceProcessorNodeKey()),port(graphNodes,processors,o.sourceProcessorNodeKey(),o.sourcePort(),false).portId(),o.position().x(),o.position().y(),old==null?now:old.createdAt(),now,old==null?actor:old.createdBy(),actor));
        }
    }
    private VersionRow changed(VersionRow v,String status,Viewport p){return new VersionRow(v.stageVersionId(),v.stageId(),v.versionNo(),status,v.revision()+1,p.x(),p.y(),p.zoom(),v.createdAt(),now(),v.createdBy(),actor());}
    private StageRow stage(String id){var s=dao.stage(id);if(s==null)throw new NoSuchElementException("스테이지가 없습니다.");return s;}
    private VersionRow version(String stageId,String id,boolean lock){var v=lock?dao.lockVersion(id):dao.version(id);if(v==null||!v.stageId().equals(stageId))throw new NoSuchElementException("버전이 없습니다.");return v;}
    private void writable(VersionRow v,Long revision){require(revision!=null,"expectedRevision이 필요합니다.");if(!v.status().equals("DRAFT")||!revision.equals(v.revision()))throw new StageConflictException("공개 버전이거나 다른 변경이 저장됐습니다. 다시 불러와 주세요.");}
    private void member(String workspaceId){if(workspaceId==null||!Boolean.TRUE.equals(dao.isMember(workspaceId,actor())))throw new AccessDeniedException("활성 워크스페이스 멤버십이 필요합니다.");}
    private boolean canManage(StageRow s){return s.createdBy().equals(actor())||Boolean.TRUE.equals(dao.isManager(s.workspaceId(),actor()));}
    private void manage(StageRow s){member(s.workspaceId());if(!canManage(s))throw new AccessDeniedException("생성자 또는 공간 관리자만 변경할 수 있습니다.");}
    private Map<String,Object> object(String s){try{return json.readValue(s,new TypeReference<Map<String,Object>>(){});}catch(Exception e){throw new IllegalStateException("저장된 매개변수 JSON이 잘못됐습니다.",e);}}
    private String encode(Map<String,Object> value){try{return json.writeValueAsString(value);}catch(Exception e){throw new IllegalArgumentException("매개변수를 JSON 객체로 저장할 수 없습니다.",e);}}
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
