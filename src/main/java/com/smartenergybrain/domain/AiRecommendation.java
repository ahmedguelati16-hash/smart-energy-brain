package com.smartenergybrain.domain;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Explainable AI optimization recommendation with quantified cost and carbon impact.
 */
public record AiRecommendation(
        String id,
        String title,
        String explanation,
        double estimatedDailySavingsUsd,
        double estimatedCarbonSavedKg,
        double confidence,
        ControlAction action,
        boolean applied,
        Instant createdAt
) {
    public AiRecommendation markApplied() {
        return new AiRecommendation(
                id, title, explanation, estimatedDailySavingsUsd,
                estimatedCarbonSavedKg, confidence, action, true, createdAt
        );
    }

    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("title", title);
        m.put("explanation", explanation);
        m.put("estimatedDailySavingsUsd", Math.round(estimatedDailySavingsUsd * 100.0) / 100.0);
        m.put("estimatedCarbonSavedKg", Math.round(estimatedCarbonSavedKg * 100.0) / 100.0);
        m.put("confidence", Math.round(confidence * 100.0) / 100.0);
        m.put("action", action.toMap());
        m.put("applied", applied);
        m.put("createdAt", createdAt.toString());
        return m;
    }
}
