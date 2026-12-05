package com.imageaiplatform.stage.controller;

import com.imageaiplatform.stage.service.ProcessorManifestService;
import com.imageaiplatform.stage.domain.ProcessorManifest.Registered;
import com.imageaiplatform.stage.domain.StageConflictException;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/processors")
public class ProcessorManifestController {
    private final ProcessorManifestService service;
    public ProcessorManifestController(ProcessorManifestService service){this.service=service;}
    public record RegisterRequest(String workspaceId,String codeRef,String runtimeRef) {}
    @PostMapping("/register") @ResponseStatus(HttpStatus.CREATED)
    public Registered register(@RequestBody RegisterRequest request){return service.register(request.workspaceId(),request.codeRef(),request.runtimeRef());}
    @ExceptionHandler(IllegalArgumentException.class) public ResponseEntity<Map<String,String>> invalid(IllegalArgumentException e){return ResponseEntity.badRequest().body(Map.of("message",e.getMessage()));}
    @ExceptionHandler(StageConflictException.class) public ResponseEntity<Map<String,String>> conflict(StageConflictException e){return ResponseEntity.status(409).body(Map.of("message",e.getMessage()));}
}
