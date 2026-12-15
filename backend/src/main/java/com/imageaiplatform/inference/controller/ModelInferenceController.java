package com.imageaiplatform.inference.controller;
import com.imageaiplatform.inference.domain.ModelInference.*;
import com.imageaiplatform.inference.service.ModelInferenceService;
import com.imageaiplatform.stage.domain.StageConflictException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
@RestController
@RequestMapping("/api/model-inference")
public class ModelInferenceController {
    private final ModelInferenceService service;
    private final com.imageaiplatform.inference.service.InferenceResultService results;
    public ModelInferenceController(ModelInferenceService service,com.imageaiplatform.inference.service.InferenceResultService results){this.service=service;this.results=results;}
    @GetMapping("/runs/{id}/results") public com.imageaiplatform.inference.service.InferenceResultService.Result results(@PathVariable String id){return results.results(id);}
    @GetMapping("/runs/{id}/images/{port}/{imageId}") public ResponseEntity<InputStreamResource> image(@PathVariable String id,@PathVariable String port,@PathVariable String imageId){
        var image=results.image(id,port,imageId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.parseMediaType(image.mediaType())).contentLength(image.sizeBytes()).body(new InputStreamResource(image.contents()));
    }
    @GetMapping("/stages") public List<StageChoice> stages(@RequestParam String workspaceId){return service.stages(workspaceId);}
    @GetMapping("/artifacts") public List<com.imageaiplatform.artifact.domain.Artifact> artifacts(@RequestParam String workspaceId){return service.artifacts(workspaceId);}
    @PostMapping("/runs") @ResponseStatus(HttpStatus.ACCEPTED) public Item start(@RequestBody Request request){return service.start(request);}
    @GetMapping("/runs") public List<Item> list(@RequestParam String workspaceId){return service.list(workspaceId);}
    @GetMapping("/runs/{id}") public Detail detail(@PathVariable String id){return service.detail(id);}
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
