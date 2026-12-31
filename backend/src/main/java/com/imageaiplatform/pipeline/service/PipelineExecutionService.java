package com.imageaiplatform.pipeline.service;

import com.imageaiplatform.pipeline.dao.PipelineExecutionDao;
import com.imageaiplatform.pipeline.domain.PipelineExecution.*;
import com.imageaiplatform.stage.service.ProcessorAccessService;
import com.imageaiplatform.stage.service.StageRunService.StageFinished;
import com.imageaiplatform.stage.domain.StageExecutionCoordinator;
import java.sql.SQLRecoverableException;
import java.sql.SQLTransientException;
import java.util.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.RecoverableDataAccessException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionTimedOutException;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.event.TransactionPhase;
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
    private final StageExecutionCoordinator coordinator;

    public PipelineExecutionService(PipelineExecutionDao runs,
            ProcessorAccessService access,
            PipelineRunService execution, StageExecutionCoordinator coordinator) {
        this.coordinator = coordinator;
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
        log.debug("[실행] 파이프라인 접수 완료 | pipelineRunId={}",id);
        return detail(id);
    }

    @TransactionalEventListener(phase=TransactionPhase.AFTER_COMMIT)
    public void accepted(PipelineRunService.PipelineAccepted event) {
        coordinator.dispatch(() -> advance(event.pipelineRunId(),event.actor()));
    }

    @TransactionalEventListener(phase=TransactionPhase.AFTER_COMMIT)
    public void finished(StageFinished event) {
        coordinator.dispatch(() -> advance(event.pipelineRunId(),event.actor()));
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
        var pending=runs.recoverable();
        for(var run:pending) advance(run.pipelineRunId(),run.createdBy());
        return pending.size();
    }

    private void advance(String id,String actor) {
        var previous=SecurityContextHolder.getContext();
        var context=SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(actor,null,List.of()));
        SecurityContextHolder.setContext(context);
        try { execution.advance(id); }
        catch(RuntimeException failure) {
            if(retryable(failure)) {
                log.warn("파이프라인 실행 {}의 일시적 DB 장애를 다음 주기에 재확인합니다.",id,failure);
                return;
            }
            log.error("파이프라인 진행 실패 | pipelineRunId={}",id,failure);
            try {
                execution.failAfterRollback(id,failure);
            } catch(RuntimeException saveFailure) {
                log.error("파이프라인 실패 상태 저장 오류 | pipelineRunId={}",id,saveFailure);
            }
        } finally { SecurityContextHolder.setContext(previous); }
    }

    private static boolean retryable(Throwable failure) {
        for(Throwable cause=failure;cause!=null;cause=cause.getCause()) {
            if(cause instanceof TransientDataAccessException || cause instanceof RecoverableDataAccessException
                    || cause instanceof CannotGetJdbcConnectionException || cause instanceof CannotCreateTransactionException
                    || cause instanceof TransactionTimedOutException || cause instanceof SQLTransientException
                    || cause instanceof SQLRecoverableException)
                return true;
        }
        return false;
    }

    private Detail detail(String id) { return new Detail(runs.run(id),runs.inputs(id),runs.stages(id),runs.outputs(id)); }
    private static String actor() { return SecurityContextHolder.getContext().getAuthentication().getName(); }
}
