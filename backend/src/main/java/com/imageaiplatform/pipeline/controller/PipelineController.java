package com.imageaiplatform.pipeline.controller;

import com.imageaiplatform.pipeline.service.PipelineService;
import com.imageaiplatform.pipeline.service.PipelineExecutionService;
import com.imageaiplatform.pipeline.domain.PipelineExecution;
import com.imageaiplatform.pipeline.domain.PipelineDefinition;
import com.imageaiplatform.pipeline.domain.PipelineDefinition.*;
import com.imageaiplatform.pipeline.domain.PipelineRows.PipelineRow;
import com.imageaiplatform.pipeline.domain.PipelineConflictException;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/pipelines")
public class PipelineController {
    private final PipelineService service;
    private final PipelineExecutionService execution;
    public PipelineController(PipelineService service,PipelineExecutionService execution){this.service=service;this.execution=execution;}
    public record CreateRequest(String workspaceId,String name,String description) {}
    public record RevisionRequest(Long expectedRevision) {}
    public record DraftRequest(String baseVersionId) {}
    @GetMapping public List<PipelineRow> list(@RequestParam String workspaceId){return service.list(workspaceId);}
    @GetMapping("/stages") public List<Stage> stages(@RequestParam String workspaceId){return service.stages(workspaceId);}
    @PostMapping @ResponseStatus(HttpStatus.CREATED)
    public Detail create(@RequestBody CreateRequest r){return service.create(r.workspaceId(),r.name(),r.description());}
    @GetMapping("/{pipelineId}") public Detail latest(@PathVariable String pipelineId){return service.get(pipelineId,null);}
    @GetMapping("/{pipelineId}/versions/{versionId}") public Detail get(@PathVariable String pipelineId,@PathVariable String versionId){return service.get(pipelineId,versionId);}
    @PutMapping("/{pipelineId}/versions/{versionId}/definition") public Detail save(@PathVariable String pipelineId,@PathVariable String versionId,@RequestBody PipelineDefinition d){return service.save(pipelineId,versionId,d);}
    @PostMapping("/{pipelineId}/versions/{versionId}/publish") public Detail publish(@PathVariable String pipelineId,@PathVariable String versionId,@RequestBody RevisionRequest r){return service.publish(pipelineId,versionId,r.expectedRevision());}
    @PostMapping("/{pipelineId}/versions") @ResponseStatus(HttpStatus.CREATED)
    public Detail draft(@PathVariable String pipelineId,@RequestBody DraftRequest r){return service.nextDraft(pipelineId,r.baseVersionId());}
    @PostMapping("/{pipelineId}/versions/{versionId}/runs")
    public ResponseEntity<PipelineExecution.Detail> run(@PathVariable String pipelineId,@PathVariable String versionId,
            @RequestBody PipelineExecution.Request request) {
        var result=execution.start(pipelineId,versionId,request);
        return ResponseEntity.accepted().location(java.net.URI.create("/api/pipelines/runs/"+result.run().pipelineRunId())).body(result);
    }
    @GetMapping("/runs/{runId}")
    public PipelineExecution.Detail runDetail(@PathVariable String runId) { return execution.get(runId); }
    @ExceptionHandler(IllegalArgumentException.class) public ResponseEntity<Map<String,String>> invalid(IllegalArgumentException e){return ResponseEntity.badRequest().body(Map.of("message",e.getMessage()));}
    @ExceptionHandler(PipelineConflictException.class) public ResponseEntity<Map<String,String>> conflict(PipelineConflictException e){return ResponseEntity.status(409).body(Map.of("message",e.getMessage()));}
    @ExceptionHandler(NoSuchElementException.class) public ResponseEntity<Map<String,String>> missing(NoSuchElementException e){return ResponseEntity.status(404).body(Map.of("message",e.getMessage()));}
}
