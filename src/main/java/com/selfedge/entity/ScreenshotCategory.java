package com.selfedge.entity;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

public enum ScreenshotCategory {
    ENTRY("ENTRY"),
    EXIT("EXIT");

    private final String label;

    ScreenshotCategory(String label) {
        this.label = label;
    }

    @JsonValue
    public String getLabel() {
        return label;
    }

    @JsonCreator
    public static ScreenshotCategory fromValue(String raw) {
        if (raw == null) {
            throw new IllegalArgumentException("Screenshot category is required.");
        }
        String normalized = raw.trim().toUpperCase(java.util.Locale.ROOT);
        for (ScreenshotCategory category : values()) {
            if (category.label.equals(normalized)) {
                return category;
            }
        }
        throw new IllegalArgumentException("Invalid screenshot category '" + raw + "'. Allowed values: ENTRY, EXIT.");
    }
}
