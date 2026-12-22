package com.imageaiplatform.dataset.controller;

import com.imageaiplatform.dataset.domain.DatasetLabelSet;
import com.imageaiplatform.dataset.domain.LabelSettings;
import com.imageaiplatform.dataset.service.DatasetLabelService;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/datasets/{datasetId}/label-sets")
public class DatasetLabelSetController {
    private final DatasetLabelService service;

    public DatasetLabelSetController(DatasetLabelService service) {
        this.service = service;
    }

    public record SaveRequest(String name, List<String> labels, Map<String, LabelSettings> settings) {}

    @GetMapping
    public List<DatasetLabelSet> list(@PathVariable String datasetId) {
        return service.listSets(datasetId);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public DatasetLabelSet create(@PathVariable String datasetId, @RequestBody SaveRequest request) {
        return service.saveSet(datasetId, null, request.name(), request.labels(), request.settings());
    }

    @PutMapping("/{labelSetId}")
    public DatasetLabelSet update(@PathVariable String datasetId, @PathVariable String labelSetId,
                                  @RequestBody SaveRequest request) {
        return service.saveSet(datasetId, labelSetId, request.name(), request.labels(), request.settings());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public void invalid() {}

    @ExceptionHandler(NoSuchElementException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public void missing() {}

    @ExceptionHandler(DuplicateKeyException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public void duplicate() {}
}
