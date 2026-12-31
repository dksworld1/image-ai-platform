package com.imageaiplatform.training.controller;
import com.imageaiplatform.training.domain.ModelTraining.*;
import com.imageaiplatform.training.domain.TrainingLineage;
import com.imageaiplatform.training.service.ModelTrainingService;
import com.imageaiplatform.stage.domain.StageConflictException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
@RestController
@RequestMapping("/api/model-training")
public class ModelTrainingController {
    private final ModelTrainingService service;
    public ModelTrainingController(ModelTrainingService service){this.service=service;}
    @GetMapping("/stages") public List<StageChoice> stages(@RequestParam String workspaceId){return service.stages(workspaceId);}
    @GetMapping("/artifacts") public List<com.imageaiplatform.artifact.domain.Artifact> artifacts(@RequestParam String workspaceId){return service.artifacts(workspaceId);}
    @PostMapping("/runs") @ResponseStatus(HttpStatus.ACCEPTED) public Item start(@RequestBody Request request){return service.start(request);}
    @GetMapping("/runs") public List<Item> list(@RequestParam String workspaceId){return service.list(workspaceId);}
    @GetMapping("/runs/{id}") public Detail detail(@PathVariable String id){return service.detail(id);}
    @GetMapping("/runs/{id}/lineage")
    public TrainingLineage lineage(@PathVariable String id){return service.lineage(id);}
    @GetMapping("/runs/{id}/artifacts/{artifactId}/files/{fileId}") public ResponseEntity<InputStreamResource> content(@PathVariable String id,@PathVariable String artifactId,@PathVariable String fileId){
        var content=service.output(id,artifactId,fileId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_OCTET_STREAM).contentLength(content.file().sizeBytes())
            .header(HttpHeaders.CONTENT_DISPOSITION,ContentDisposition.attachment().filename(content.file().internalName(),StandardCharsets.UTF_8).build().toString())
            .body(new InputStreamResource(content.contents()));
    }
    @ExceptionHandler(IllegalArgumentException.class) public ResponseEntity<Map<String,String>> invalid(IllegalArgumentException e){return ResponseEntity.badRequest().body(Map.of("message",e.getMessage()));}
    @ExceptionHandler(NoSuchElementException.class) public ResponseEntity<Map<String,String>> missing(NoSuchElementException e){return ResponseEntity.status(404).body(Map.of("message",e.getMessage()));}
    @ExceptionHandler(StageConflictException.class) public ResponseEntity<Map<String,String>> conflict(StageConflictException e){return ResponseEntity.status(409).body(Map.of("message",e.getMessage()));}
}
