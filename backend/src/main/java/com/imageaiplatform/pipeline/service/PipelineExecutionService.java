package com.imageaiplatform.pipeline.service;

import com.imageaiplatform.pipeline.dao.PipelineExecutionDao;
import com.imageaiplatform.pipeline.domain.PipelineExecution.*;
import com.imageaiplatform.stage.service.ProcessorAccessService;
import java.util.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

/** 파이프라인 접수가 커밋된 뒤 실행을 진행한다. */
@Service
public class PipelineExecutionService {
    private final PipelineExecutionDao runs;
    private final ProcessorAccessService access;
    private final PipelineRunService execution;

    public PipelineExecutionService(PipelineExecutionDao runs,
            ProcessorAccessService access,
            PipelineRunService execution) {
        this.runs = runs;
        this.access = access;
        this.execution = execution;
    }

    private static final Logger log=LoggerFactory.getLogger(PipelineExecutionService.class);

    @PreAuthorize("@authorizationService.hasPermission('pipeline:definition:read')")
    public Detail start(String pipelineId,String versionId,Request request) {
        return startLinked(pipelineId,()->versionId,request,id->{});
    }

    @PreAuthorize("@authorizationService.hasPermission('pipeline:definition:read')")
    public Detail startLinked(String expectedPipelineId,java.util.function.Supplier<String> resolveVersion,
            Request request,java.util.function.Consumer<String> link) {
        String actor=actor();
        String id=execution.accept(expectedPipelineId, resolveVersion, request, link, actor);
        log.debug("[실행] 파이프라인 접수 완료, 실행 가능한 스테이지 확인 | pipelineRunId={}",id);
        try { execution.advance(id); }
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
    public int recoverPending() {
        var running=runs.running();
        for(var id:running) {
            var run=runs.run(id);
            if(run==null)continue;
            var previous=SecurityContextHolder.getContext();
            var context=SecurityContextHolder.createEmptyContext();
            context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(run.createdBy(),null,List.of()));
            SecurityContextHolder.setContext(context);
            try { execution.advance(id); }
            catch(RuntimeException failure) { log.warn("파이프라인 실행 {}을 다음 주기에 재확인합니다.",id,failure); }
            finally { SecurityContextHolder.setContext(previous); }
        }
        return running.size();
    }

    private Detail detail(String id) { return new Detail(runs.run(id),runs.inputs(id),runs.stages(id),runs.outputs(id)); }
    private static String actor() { return SecurityContextHolder.getContext().getAuthentication().getName(); }
}
