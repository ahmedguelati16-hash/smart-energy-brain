package com.smartenergybrain.domain;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Immutable telemetry point representing one simulated or real-time home energy interval.
 */
public record TelemetrySnapshot(
        Instant timestamp,
        int hourOfDay,
        int minuteOfHour,
        double solarGenerationKw,
        double totalLoadKw,
        double batteryPowerKw,      // + discharging, - charging
        double batterySocPercent,
        double gridPowerKw,         // + importing, - exporting
        double importRatePerKwh,
        TariffPeriod tariffPeriod,
        double carbonIntensityGPerKwh,
        double intervalCostUsd,
        double intervalCarbonGrams,
        double ambientTempC,
        double indoorTempC,
        WeatherCondition weather,
        Map<String, Double> applianceLoadsKw
) {
    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("timestamp", timestamp.toString());
        m.put("hourOfDay", hourOfDay);
        m.put("minuteOfHour", minuteOfHour);
        m.put("label", String.format("%02d:%02d", hourOfDay, minuteOfHour));
        m.put("solarGenerationKw", round3(solarGenerationKw));
        m.put("totalLoadKw", round3(totalLoadKw));
        m.put("batteryPowerKw", round3(batteryPowerKw));
        m.put("batterySocPercent", round1(batterySocPercent));
        m.put("gridPowerKw", round3(gridPowerKw));
        m.put("importRatePerKwh", round4(importRatePerKwh));
        m.put("tariffPeriod", tariffPeriod.name());
        m.put("carbonIntensityGPerKwh", round1(carbonIntensityGPerKwh));
        m.put("intervalCostUsd", round4(intervalCostUsd));
        m.put("intervalCarbonGrams", round1(intervalCarbonGrams));
        m.put("ambientTempC", round1(ambientTempC));
        m.put("indoorTempC", round1(indoorTempC));
        m.put("weather", weather.name());
        m.put("applianceLoadsKw", applianceLoadsKw);
        return m;
    }

    private static double round1(double v) { return Math.round(v * 10.0) / 10.0; }
    private static double round3(double v) { return Math.round(v * 1000.0) / 1000.0; }
    private static double round4(double v) { return Math.round(v * 10000.0) / 10000.0; }
}
