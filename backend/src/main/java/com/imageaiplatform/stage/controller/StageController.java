package com.imageaiplatform.stage.controller;

import com.imageaiplatform.stage.service.StageService;
import com.imageaiplatform.stage.domain.StageDefinition;
import com.imageaiplatform.stage.domain.StageDefinition.*;
import com.imageaiplatform.stage.domain.StageRows.StageRow;
import com.imageaiplatform.stage.domain.StageConflictException;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/stages")
public class StageController {
    private final StageService service;
    public StageController(StageService service){this.service=service;}
    public record CreateRequest(String workspaceId,String name,String description) {}
    public record RevisionRequest(Long expectedRevision) {}
    public record DraftRequest(String baseVersionId) {}
    @GetMapping public List<StageRow> list(@RequestParam String workspaceId){return service.list(workspaceId);}
    @GetMapping("/processors") public List<Processor> processors(@RequestParam String workspaceId){return service.processors(workspaceId);}
    @PostMapping @ResponseStatus(HttpStatus.CREATED)
    public Detail create(@RequestBody CreateRequest r){return service.create(r.workspaceId(),r.name(),r.description());}
    @GetMapping("/{stageId}") public Detail latest(@PathVariable String stageId){return service.get(stageId,null);}
    @GetMapping("/{stageId}/versions/{versionId}") public Detail get(@PathVariable String stageId,@PathVariable String versionId){return service.get(stageId,versionId);}
    @PutMapping("/{stageId}/versions/{versionId}/definition") public Detail save(@PathVariable String stageId,@PathVariable String versionId,@RequestBody StageDefinition d){return service.save(stageId,versionId,d);}
    @PostMapping("/{stageId}/versions/{versionId}/publish") public Detail publish(@PathVariable String stageId,@PathVariable String versionId,@RequestBody RevisionRequest r){return service.publish(stageId,versionId,r.expectedRevision());}
    @PostMapping("/{stageId}/versions") @ResponseStatus(HttpStatus.CREATED)
    public Detail draft(@PathVariable String stageId,@RequestBody DraftRequest r){return service.nextDraft(stageId,r.baseVersionId());}
    @ExceptionHandler(IllegalArgumentException.class) public ResponseEntity<Map<String,String>> invalid(IllegalArgumentException e){return ResponseEntity.badRequest().body(Map.of("message",e.getMessage()));}
    @ExceptionHandler(StageConflictException.class) public ResponseEntity<Map<String,String>> conflict(StageConflictException e){return ResponseEntity.status(409).body(Map.of("message",e.getMessage()));}
    @ExceptionHandler(NoSuchElementException.class) public ResponseEntity<Map<String,String>> missing(NoSuchElementException e){return ResponseEntity.status(404).body(Map.of("message",e.getMessage()));}
}
