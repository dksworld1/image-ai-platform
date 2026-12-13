package com.imageaiplatform.dataset.domain;

import java.util.List;

public record DatasetLabelSet(String labelSetId, String name, List<String> labels) {}
