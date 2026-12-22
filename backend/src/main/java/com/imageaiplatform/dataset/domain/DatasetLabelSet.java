package com.imageaiplatform.dataset.domain;

import java.util.List;
import java.util.Map;

public record DatasetLabelSet(String labelSetId, String name, List<String> labels, Map<String, LabelSettings> settings) {}
