package com.smartenergybrain.domain;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Home Energy Storage System (ESS) model with round-trip efficiency and reserve floor.
 */
public record BatteryStorage(
        double capacityKwh,
        double currentEnergyKwh,
        double maxChargeKw,
        double maxDischargeKw,
        double minReservePercent,
        double roundTripEfficiency,
        BatteryMode mode,
        double currentPowerKw // positive = discharging to home, negative = charging
) {
    public double socPercent() {
        if (capacityKwh <= 0) return 0.0;
        return Math.max(0.0, Math.min(100.0, (currentEnergyKwh / capacityKwh) * 100.0));
    }

    public double minEnergyKwh() {
        return capacityKwh * (minReservePercent / 100.0);
    }

    public double availableDischargeKwh() {
        return Math.max(0.0, currentEnergyKwh - minEnergyKwh());
    }

    public double remainingChargeCapacityKwh() {
        return Math.max(0.0, capacityKwh - currentEnergyKwh);
    }

    public BatteryStorage withMode(BatteryMode nextMode) {
        return new BatteryStorage(
                capacityKwh, currentEnergyKwh, maxChargeKw, maxDischargeKw,
                minReservePercent, roundTripEfficiency, nextMode, currentPowerKw
        );
    }

    public BatteryStorage applyEnergyDelta(double nextEnergyKwh, double powerKw) {
        double clamped = Math.max(0.0, Math.min(capacityKwh, nextEnergyKwh));
        return new BatteryStorage(
                capacityKwh, clamped, maxChargeKw, maxDischargeKw,
                minReservePercent, roundTripEfficiency, mode, powerKw
        );
    }

    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("capacityKwh", round2(capacityKwh));
        m.put("currentEnergyKwh", round2(currentEnergyKwh));
        m.put("socPercent", round1(socPercent()));
        m.put("maxChargeKw", round2(maxChargeKw));
        m.put("maxDischargeKw", round2(maxDischargeKw));
        m.put("minReservePercent", round1(minReservePercent));
        m.put("roundTripEfficiency", round2(roundTripEfficiency));
        m.put("mode", mode.name());
        m.put("currentPowerKw", round3(currentPowerKw));
        return m;
    }

    private static double round1(double v) { return Math.round(v * 10.0) / 10.0; }
    private static double round2(double v) { return Math.round(v * 100.0) / 100.0; }
    private static double round3(double v) { return Math.round(v * 1000.0) / 1000.0; }
}
