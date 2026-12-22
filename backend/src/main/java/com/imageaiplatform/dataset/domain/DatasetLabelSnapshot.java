package com.imageaiplatform.dataset.domain;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

public record DatasetLabelSnapshot(Version version, List<String> labels, List<Image> images,
                                   Map<String, LabelSettings> settings, String labelSetId) {
    public record Version(String labelVersionId, Integer versionNumber, String name, OffsetDateTime createdAt) {}
    public record Image(String imageId, String attributesJson, List<Assignment> labels) {}
    public record Assignment(String name, String attributesJson) {}
}
