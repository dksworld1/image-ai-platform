package com.imageaiplatform.stage.controller;

import com.imageaiplatform.stage.service.StageExecutionService;
import com.imageaiplatform.stage.domain.StageExecution.*;
import com.imageaiplatform.stage.domain.StageExecutionRows.RunRow;
import com.imageaiplatform.stage.domain.StageConflictException;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/stages")
public class StageExecutionController {
    private final StageExecutionService service;
    public StageExecutionController(StageExecutionService service){this.service=service;}
    @PostMapping("/{stageId}/versions/{versionId}/runs")
    public ResponseEntity<Detail> execute(@PathVariable String stageId,@PathVariable String versionId,@RequestBody Request request){
        var detail=service.accept(stageId,versionId,request);
        return ResponseEntity.accepted().location(java.net.URI.create("/api/stages/runs/"+detail.run().runId())).body(detail);
    }
    @GetMapping("/{stageId}/runs") public List<RunRow> list(@PathVariable String stageId){return service.list(stageId);}
    @GetMapping("/runs/{runId}") public Detail get(@PathVariable String runId){return service.get(runId);}
    @ExceptionHandler(IllegalArgumentException.class) public ResponseEntity<Map<String,String>> invalid(IllegalArgumentException e){return ResponseEntity.badRequest().body(Map.of("message",e.getMessage()));}
    @ExceptionHandler(StageConflictException.class) public ResponseEntity<Map<String,String>> conflict(StageConflictException e){return ResponseEntity.status(409).body(Map.of("message",e.getMessage()));}
    @ExceptionHandler(NoSuchElementException.class) public ResponseEntity<Map<String,String>> missing(NoSuchElementException e){return ResponseEntity.status(404).body(Map.of("message",e.getMessage()));}
}
