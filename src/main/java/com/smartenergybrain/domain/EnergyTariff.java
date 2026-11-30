package com.smartenergybrain.domain;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Time-of-Use (TOU) electricity tariff and grid carbon intensity schedule.
 */
public record EnergyTariff(
        String planName,
        double offPeakRatePerKwh,
        double midPeakRatePerKwh,
        double onPeakRatePerKwh,
        double feedInTariffPerKwh,
        boolean criticalPeakEventActive
) {
    public static EnergyTariff standardResidentialTou() {
        return new EnergyTariff(
                "Residential TOU + Net Metering",
                0.11,
                0.22,
                0.42,
                0.08,
                false
        );
    }

    public TariffPeriod periodForHour(int hourOfDay) {
        int h = Math.floorMod(hourOfDay, 24);
        if (criticalPeakEventActive && h >= 16 && h < 21) {
            return TariffPeriod.CRITICAL_PEAK;
        }
        if (h >= 16 && h < 21) {
            return TariffPeriod.ON_PEAK;
        }
        if ((h >= 7 && h < 16) || (h >= 21 && h < 23)) {
            return TariffPeriod.MID_PEAK;
        }
        return TariffPeriod.OFF_PEAK;
    }

    public double importRateForHour(int hourOfDay) {
        return switch (periodForHour(hourOfDay)) {
            case OFF_PEAK -> offPeakRatePerKwh;
            case MID_PEAK -> midPeakRatePerKwh;
            case ON_PEAK -> onPeakRatePerKwh;
            case CRITICAL_PEAK -> onPeakRatePerKwh * 1.65;
        };
    }

    /**
     * Estimated marginal grid carbon intensity (gCO2eq / kWh) by hour.
     * Lower during sunny midday (high grid solar) and deep night (wind/nuclear baseload),
     * higher during evening fossil-peaker ramp (17:00 - 21:00).
     */
    public double carbonIntensityGramsPerKwh(int hourOfDay) {
        int h = Math.floorMod(hourOfDay, 24);
        if (h >= 10 && h < 15) return 185.0;
        if (h >= 16 && h < 21) return 440.0;
        if (h >= 0 && h < 5) return 230.0;
        return 310.0;
    }

    public EnergyTariff withCriticalPeak(boolean active) {
        return new EnergyTariff(
                planName, offPeakRatePerKwh, midPeakRatePerKwh,
                onPeakRatePerKwh, feedInTariffPerKwh, active
        );
    }

    public Map<String, Object> toMapForHour(int hourOfDay) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("planName", planName);
        m.put("currentPeriod", periodForHour(hourOfDay).name());
        m.put("currentImportRate", round4(importRateForHour(hourOfDay)));
        m.put("feedInRate", round4(feedInTariffPerKwh));
        m.put("offPeakRate", round4(offPeakRatePerKwh));
        m.put("midPeakRate", round4(midPeakRatePerKwh));
        m.put("onPeakRate", round4(onPeakRatePerKwh));
        m.put("criticalPeakEventActive", criticalPeakEventActive);
        m.put("carbonIntensityGPerKwh", round1(carbonIntensityGramsPerKwh(hourOfDay)));
        return m;
    }

    private static double round1(double v) { return Math.round(v * 10.0) / 10.0; }
    private static double round4(double v) { return Math.round(v * 10000.0) / 10000.0; }
}
