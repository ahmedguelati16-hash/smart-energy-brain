package com.smartenergybrain.domain;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Real-time anomaly detected by statistical / ML telemetry diagnostics.
 */
public record AnomalyAlert(
        String id,
        Severity severity,
        String category,
        String title,
        String details,
        double zScore,
        double observedValue,
        double expectedValue,
        Instant detectedAt
) {
    public enum Severity {
        INFO,
        WARNING,
        CRITICAL
    }

    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("severity", severity.name());
        m.put("category", category);
        m.put("title", title);
        m.put("details", details);
        m.put("zScore", Math.round(zScore * 100.0) / 100.0);
        m.put("observedValue", Math.round(observedValue * 1000.0) / 1000.0);
        m.put("expectedValue", Math.round(expectedValue * 1000.0) / 1000.0);
        m.put("detectedAt", detectedAt.toString());
        return m;
    }
}
