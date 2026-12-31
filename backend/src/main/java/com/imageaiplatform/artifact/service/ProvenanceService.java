package com.imageaiplatform.artifact.service;

import com.imageaiplatform.artifact.dao.ArtifactDao;
import com.imageaiplatform.artifact.domain.Provenance.*;
import com.imageaiplatform.auth.service.AuthorizationService;
import com.imageaiplatform.workspace.service.WorkspaceService;
import java.time.OffsetDateTime;
import java.util.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@PreAuthorize("@authorizationService.hasPermission('pipeline:artifact:read')")
@Transactional(value="appTransactionManager",readOnly=true)
public class ProvenanceService {
    private final ArtifactDao dao;
    private final AuthorizationService authorization;
    private final WorkspaceService workspaces;

    public ProvenanceService(ArtifactDao dao,AuthorizationService authorization,WorkspaceService workspaces) {
        this.dao=dao;
        this.authorization=authorization;
        this.workspaces=workspaces;
    }

    private Map<String,Object> scope(String workspace,int limit) {
        if(workspace==null || workspace.isBlank() || limit<1 || limit>100)
            throw new IllegalArgumentException("워크스페이스와 조회 건수(1~100)를 확인하세요.");
        if(!workspaces.isMemberOfAll(List.of(workspace)))throw new AccessDeniedException("워크스페이스 접근 권한이 없습니다.");
        var permissions=authorization.effectivePermissions(SecurityContextHolder.getContext().getAuthentication().getName());
        var params=new HashMap<String,Object>();
        params.put("workspace",workspace);
        params.put("maxRows",limit+1);
        params.put("dataset",permissions.contains("dataset:version:read"));
        params.put("execution",permissions.contains("stage:execution:read"));
        params.put("pipeline",permissions.contains("pipeline:definition:read"));
        params.put("training",permissions.contains("model:training:read"));
        params.put("inference",permissions.contains("model:inference:read"));
        return params;
    }

    public List<Summary> forExecution(String workspaceId,List<String> ids) {
        if(ids.isEmpty())return List.of();
        var params=scope(workspaceId,100);
        var rows=new ArrayList<Summary>();
        for(int start=0;start<ids.size();start+=100) {
            params.put("ids",ids.subList(start,Math.min(ids.size(),start+100)));
            rows.addAll(dao.summaries(params));
        }
        return rows;
    }

    public Page list(Filter filter) {
        int limit=filter.limit()==null?50:filter.limit();
        var params=scope(filter.workspaceId(),limit);
        if(filter.ids()!=null && (filter.ids().isEmpty() || filter.ids().size()>100))throw new IllegalArgumentException("ID는 1~100개까지 조회할 수 있습니다.");
        params.put("filter",filter);
        params.put("ids",filter.ids());
        if(filter.cursor()!=null) {
            var parts=filter.cursor().split(",",2);
            if(parts.length!=2)throw new IllegalArgumentException("목록 커서가 올바르지 않습니다.");
            try { params.put("at",OffsetDateTime.parse(parts[0])); }
            catch(java.time.format.DateTimeParseException e) { throw new IllegalArgumentException("커서 시각이 올바르지 않습니다."); }
            params.put("after",parts[1]);
        }
        var rows=dao.summaries(params);
        if(rows.size()<=limit)return new Page(rows,null);
        var last=rows.get(limit-1);
        return new Page(rows.subList(0,limit),last.createdAt()+","+last.artifactId());
    }

    public Detail detail(String id,String direction,String cursor,String fileCursor,Integer limit) {
        if(!List.of("upstream","downstream").contains(direction))throw new IllegalArgumentException("조회 방향이 올바르지 않습니다.");
        var artifact=dao.artifact(id);
        if(artifact==null || !"AVAILABLE".equals(artifact.status()))throw new NoSuchElementException("사용 가능한 아티팩트가 없습니다.");
        var params=scope(artifact.workspaceId(),limit);
        params.put("id",id);

        var summary=dao.summaries(params).getFirst();
        params.put("cursor",cursor);
        params.put("downstream","downstream".equals(direction));
        var links=Boolean.TRUE.equals(params.get("execution"))?dao.links(params):List.<Link>of();
        boolean more=links.size()>limit;
        params.put("fileCursor",fileCursor);
        var files=fileCursor==null?List.<FileInfo>of():dao.fileItems(params);
        boolean moreFiles=files.size()>limit;
        return new Detail(summary,dao.stats(id),more?links.subList(0,limit):links,more?links.get(limit-1).edgeId():null,
                moreFiles?files.subList(0,limit):files,moreFiles?files.get(limit-1).fileId():null);
    }
}
