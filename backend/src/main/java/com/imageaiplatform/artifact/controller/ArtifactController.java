package com.imageaiplatform.artifact.controller;

import com.imageaiplatform.artifact.domain.Provenance.*;
import com.imageaiplatform.artifact.service.ProvenanceService;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/artifacts")
public class ArtifactController {
    private final ProvenanceService service;

    public ArtifactController(ProvenanceService service) { this.service=service; }

    @GetMapping
    public Page list(@ModelAttribute Filter filter) { return service.list(filter); }

    @GetMapping("/{id}/provenance")
    public Detail detail(@PathVariable String id, @RequestParam(defaultValue="upstream") String direction,
            @RequestParam(required=false) String cursor, @RequestParam(required=false) String fileCursor, @RequestParam(defaultValue="50") Integer limit) {
        return service.detail(id,direction,cursor,fileCursor,limit);
    }
}
