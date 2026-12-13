package com.imageaiplatform.dataset.service;

import com.imageaiplatform.dataset.dao.DatasetDao;
import com.imageaiplatform.dataset.dao.DatasetLabelDao;
import com.imageaiplatform.dataset.dao.DatasetVersionDao;
import com.imageaiplatform.dataset.domain.DatasetLabelSet;
import com.imageaiplatform.dataset.domain.DatasetLabelSnapshot;
import com.imageaiplatform.dataset.domain.DatasetLabelSnapshot.Image;
import com.imageaiplatform.dataset.domain.DatasetLabelSnapshot.Version;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

@Service
public class DatasetLabelService {
    private final DatasetLabelDao labels;
    private final DatasetDao datasets;
    private final DatasetVersionDao versions;
    private final JsonMapper json = JsonMapper.builder().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();

    public DatasetLabelService(DatasetLabelDao labels, DatasetDao datasets, DatasetVersionDao versions) {
        this.labels = labels;
        this.datasets = datasets;
        this.versions = versions;
    }

    @PreAuthorize("@authorizationService.hasPermission('dataset:version:read')")
    @Transactional(value = "appTransactionManager", readOnly = true)
    public List<DatasetLabelSet> listSets(String datasetId) {
        requireDataset(datasetId);
        return labels.listSets(datasetId);
    }

    @PreAuthorize("@authorizationService.hasPermission('dataset:version:read') and "
            + "@authorizationService.hasPermission('dataset:version:create') and @datasetService.canManage(#datasetId)")
    @Transactional("appTransactionManager")
    public DatasetLabelSet saveSet(String datasetId, String setId, String name, List<String> definitions) {
        var actor = actor();
        if (datasets.lockForDeletion(datasetId, actor) == null) {
            throw new AccessDeniedException("Dataset management is not allowed.");
        }
        requireName(name);
        var names = requireDefinitions(definitions);
        if (names.isEmpty()) throw new IllegalArgumentException("At least one label is required.");
        var set = new DatasetLabelSet(setId == null ? UUID.randomUUID().toString() : setId, name, List.copyOf(names));
        var now = OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
        if (setId == null) {
            labels.insertSet(datasetId, set, now, actor);
        } else if (!labels.updateSet(datasetId, set, now, actor)) {
            throw new NoSuchElementException("Label set is unavailable.");
        }
        return set;
    }

    @PreAuthorize("@authorizationService.hasPermission('dataset:version:read')")
    @Transactional(value = "appTransactionManager", readOnly = true)
    public List<Version> list(String datasetId, String versionId) {
        requireVersion(datasetId, versionId);
        return labels.list(versionId);
    }

    @PreAuthorize("@authorizationService.hasPermission('dataset:version:read')")
    @Transactional(value = "appTransactionManager", readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public DatasetLabelSnapshot detail(String datasetId, String versionId, String labelVersionId) {
        requireVersion(datasetId, versionId);
        var snapshot = labels.find(versionId, labelVersionId);
        if (snapshot == null) throw new NoSuchElementException("Label version is unavailable.");
        return snapshot;
    }

    @PreAuthorize("@authorizationService.hasPermission('dataset:version:read') and "
            + "@authorizationService.hasPermission('dataset:version:create') and @datasetService.canManage(#datasetId)")
    @Transactional("appTransactionManager")
    public Version save(String datasetId, String versionId, String labelVersionId, String name,
                        List<String> definitions, List<Image> images) {
        var actor = actor();
        if (datasets.lockForDeletion(datasetId, actor) == null) {
            throw new AccessDeniedException("Dataset management is not allowed.");
        }
        requireVersion(datasetId, versionId);
        if (labelVersionId == null) requireName(name);
        if (images == null) throw new IllegalArgumentException("Images are required.");
        var names = requireDefinitions(definitions);
        var submitted = new HashMap<String, Image>();
        for (var image : images) {
            if (image == null || image.imageId() == null || image.labels() == null
                    || submitted.putIfAbsent(image.imageId(), image) != null) {
                throw new IllegalArgumentException("Invalid or duplicate image.");
            }
            requireAttributes(image.attributesJson());
            var assigned = new HashSet<String>();
            for (var label : image.labels()) {
                if (label == null || !names.contains(label.name()) || !assigned.add(label.name())) {
                    throw new IllegalArgumentException("Invalid or duplicate image label.");
                }
                requireAttributes(label.attributesJson());
            }
        }
        var completeImages = versions.entries(versionId).stream().filter(entry -> "images".equals(entry.kind()))
                .map(entry -> {
                    var image = submitted.remove(entry.entryId());
                    return image == null ? new Image(entry.entryId(), null, List.of()) : image;
                }).toList();
        if (!submitted.isEmpty()) throw new IllegalArgumentException("Image is outside the dataset version.");

        var now = OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
        if (labelVersionId == null) {
            var version = new Version(UUID.randomUUID().toString(), labels.nextNumber(versionId), name, now);
            labels.insert(versionId, new DatasetLabelSnapshot(version, List.copyOf(names), completeImages), actor);
            return version;
        }
        var before = labels.find(versionId, labelVersionId);
        if (before == null) throw new NoSuchElementException("Label version is unavailable.");
        labels.overwrite(versionId, before, new DatasetLabelSnapshot(before.version(), List.copyOf(names), completeImages), now, actor);
        return before.version();
    }

    private void requireVersion(String datasetId, String versionId) {
        requireDataset(datasetId);
        if (versions.find(datasetId, versionId) == null) {
            throw new NoSuchElementException("Dataset version is unavailable.");
        }
    }

    private void requireDataset(String datasetId) {
        if (datasets.findVisibleById(datasetId, actor()) == null) {
            throw new AccessDeniedException("Active workspace membership is required.");
        }
    }

    private static LinkedHashSet<String> requireDefinitions(List<String> definitions) {
        if (definitions == null) throw new IllegalArgumentException("Labels are required.");
        var names = new LinkedHashSet<String>();
        for (var definition : definitions) {
            requireName(definition);
            if (!names.add(definition)) throw new IllegalArgumentException("Duplicate label name.");
        }
        return names;
    }

    private static void requireName(String name) {
        if (name == null || name.isBlank() || name.length() > 200 || !name.equals(name.strip())) {
            throw new IllegalArgumentException("Names must be trimmed and contain 1 to 200 characters.");
        }
    }

    private void requireAttributes(String attributes) {
        if (attributes == null) return;
        try {
            if (!json.readTree(attributes).isObject()) {
                throw new IllegalArgumentException("Attributes must be a JSON object.");
            }
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("Attributes must be a JSON object.", exception);
        }
    }

    private static String actor() {
        return SecurityContextHolder.getContext().getAuthentication().getName();
    }
}
