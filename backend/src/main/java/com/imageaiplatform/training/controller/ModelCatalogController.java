package com.imageaiplatform.training.controller;
import com.imageaiplatform.training.domain.ModelCatalog.*;
import com.imageaiplatform.training.service.ModelCatalogService;
import java.util.*;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
@RestController
@RequestMapping("/api/models")
public class ModelCatalogController {
    private final ModelCatalogService service;
    public ModelCatalogController(ModelCatalogService service) { this.service=service; }
    @GetMapping public List<Choice> list(@RequestParam String workspaceId) { return service.list(workspaceId); }
    @GetMapping("/{id}") public Detail detail(@PathVariable String id) { return service.detail(id); }
    @ExceptionHandler(NoSuchElementException.class) public ResponseEntity<Map<String,String>> missing(NoSuchElementException e) { return ResponseEntity.status(404).body(Map.of("message",e.getMessage())); }
    @ExceptionHandler(IllegalArgumentException.class) public ResponseEntity<Map<String,String>> invalid(IllegalArgumentException e) { return ResponseEntity.badRequest().body(Map.of("message",e.getMessage())); }
}
