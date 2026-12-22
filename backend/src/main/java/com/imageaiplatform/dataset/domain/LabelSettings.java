package com.imageaiplatform.dataset.domain;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public record LabelSettings(String displayName, String color, String description, List<Attribute> attributes) {
    public enum Type { TEXT, NUMBER, SELECT, BOOLEAN }

    public record Attribute(String name, Type type, List<String> options, String defaultValue, Boolean required) {
        public boolean accepts(String value) {
            return switch (type) {
                case TEXT -> true;
                case NUMBER -> value.matches("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?")
                        && Double.isFinite(Double.parseDouble(value));
                case SELECT -> options.contains(value);
                case BOOLEAN -> value.equals("true") || value.equals("false");
            };
        }
    }

    public static Map<String, LabelSettings> validate(Map<String, LabelSettings> settings, Set<String> names) {
        if (settings == null) return Map.of();
        settings.forEach((name, value) -> {
            if (!names.contains(name) || value == null || value.color() == null
                    || !value.color().matches("#[0-9a-fA-F]{6}") || value.attributes() == null
                    || (value.displayName() != null && value.displayName().length() > 200)) {
                throw new IllegalArgumentException("Invalid label settings.");
            }
            var keys = new HashSet<String>();
            for (var attribute : value.attributes()) {
                if (attribute == null || attribute.type() == null || attribute.name() == null
                        || attribute.name().isBlank() || !attribute.name().equals(attribute.name().strip())
                        || attribute.name().length() > 200 || !keys.add(attribute.name())
                        || attribute.options() == null || attribute.required() == null) {
                    throw new IllegalArgumentException("Invalid label attribute.");
                }
                var options = attribute.options();
                if ((attribute.type() == Type.SELECT ? options.isEmpty() : !options.isEmpty())
                        || options.stream().anyMatch(option -> option == null || option.isBlank() || !option.equals(option.strip()))
                        || new HashSet<>(options).size() != options.size()
                        || (attribute.defaultValue() != null && !attribute.accepts(attribute.defaultValue()))) {
                    throw new IllegalArgumentException("Invalid label options or default.");
                }
            }
        });
        return Map.copyOf(settings);
    }
}
