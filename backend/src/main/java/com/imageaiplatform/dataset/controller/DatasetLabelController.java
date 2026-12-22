package com.imageaiplatform.dataset.controller;

import com.imageaiplatform.dataset.domain.DatasetLabelSnapshot;
import com.imageaiplatform.dataset.domain.DatasetLabelSnapshot.Image;
import com.imageaiplatform.dataset.domain.DatasetLabelSnapshot.Version;
import com.imageaiplatform.dataset.domain.LabelSettings;
import com.imageaiplatform.dataset.service.DatasetLabelService;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/datasets/{datasetId}/versions/{versionId}/label-versions")
public class DatasetLabelController {
    private final DatasetLabelService service;

    public DatasetLabelController(DatasetLabelService service) {
        this.service = service;
    }

    public record CreateRequest(String name, List<String> labels, List<Image> images,
                                Map<String, LabelSettings> settings, String labelSetId) {}
    public record UpdateRequest(List<String> labels, List<Image> images,
                                Map<String, LabelSettings> settings, String labelSetId) {}

    @GetMapping
    public List<Version> list(@PathVariable String datasetId, @PathVariable String versionId) {
        return service.list(datasetId, versionId);
    }

    @GetMapping("/{labelVersionId}")
    public DatasetLabelSnapshot detail(@PathVariable String datasetId, @PathVariable String versionId,
                                       @PathVariable String labelVersionId) {
        return service.detail(datasetId, versionId, labelVersionId);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Version create(@PathVariable String datasetId, @PathVariable String versionId,
                          @RequestBody CreateRequest request) {
        return service.save(datasetId, versionId, null, request.name(), request.labels(), request.images(),
                request.settings(), request.labelSetId());
    }

    @PutMapping("/{labelVersionId}")
    public Version overwrite(@PathVariable String datasetId, @PathVariable String versionId,
                             @PathVariable String labelVersionId, @RequestBody UpdateRequest request) {
        return service.save(datasetId, versionId, labelVersionId, null, request.labels(), request.images(),
                request.settings(), request.labelSetId());
    }

    @DeleteMapping("/{labelVersionId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable String datasetId, @PathVariable String versionId,
                       @PathVariable String labelVersionId) {
        service.delete(datasetId, versionId, labelVersionId);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public void invalid() {}

    @ExceptionHandler(NoSuchElementException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public void missing() {}
}
