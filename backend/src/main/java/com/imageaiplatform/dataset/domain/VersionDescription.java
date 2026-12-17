package com.imageaiplatform.dataset.domain;

import java.time.OffsetDateTime;

public record VersionDescription(String additionalDescription, OffsetDateTime updatedAt, String updatedBy) {}
