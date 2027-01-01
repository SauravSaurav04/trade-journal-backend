package com.selfedge.entity;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

public enum ScreenshotTimeframe {
    M1("1m"),
    M3("3m"),
    M5("5m"),
    M15("15m"),
    M30("30m"),
    H1("1H"),
    H4("4H"),
    D1("1D");

    private final String label;

    ScreenshotTimeframe(String label) {
        this.label = label;
    }

    @JsonValue
    public String getLabel() {
        return label;
    }

    @JsonCreator
    public static ScreenshotTimeframe fromLabel(String raw) {
        if (raw == null) {
            throw new IllegalArgumentException("Screenshot timeframe is required.");
        }
        String trimmed = raw.trim();
        for (ScreenshotTimeframe tf : values()) {
            if (tf.label.equals(trimmed)) {
                return tf;
            }
        }
        throw new IllegalArgumentException(
                "Invalid timeframe '" + raw + "'. Allowed values: 1m, 3m, 5m, 15m, 30m, 1H, 4H, 1D."
        );
    }
}
