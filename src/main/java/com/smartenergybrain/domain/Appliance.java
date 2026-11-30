package com.smartenergybrain.domain;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Represents a controllable or monitored residential electrical load.
 */
public record Appliance(
        String id,
        String name,
        ApplianceCategory category,
        AppliancePriority priority,
        double ratedPowerKw,
        double currentPowerKw,
        ApplianceState state,
        boolean controllable,
        boolean deferrable,
        int scheduledStartHour,
        double targetEnergyKwh,
        double deliveredEnergyKwh
) {
    public Appliance withState(ApplianceState nextState, double nextPowerKw) {
        return new Appliance(
                id, name, category, priority, ratedPowerKw,
                Math.max(0.0, nextPowerKw), nextState, controllable,
                deferrable, scheduledStartHour, targetEnergyKwh, deliveredEnergyKwh
        );
    }

    public Appliance withSchedule(int startHour) {
        return new Appliance(
                id, name, category, priority, ratedPowerKw,
                currentPowerKw, ApplianceState.SCHEDULED, controllable,
                deferrable, Math.floorMod(startHour, 24), targetEnergyKwh, deliveredEnergyKwh
        );
    }

    public Appliance withDeliveredEnergy(double deltaKwh) {
        double nextDelivered = targetEnergyKwh > 0
                ? Math.min(targetEnergyKwh, deliveredEnergyKwh + Math.max(0.0, deltaKwh))
                : deliveredEnergyKwh + Math.max(0.0, deltaKwh);
        return new Appliance(
                id, name, category, priority, ratedPowerKw,
                currentPowerKw, state, controllable,
                deferrable, scheduledStartHour, targetEnergyKwh, nextDelivered
        );
    }

    public double remainingEnergyKwh() {
        return Math.max(0.0, targetEnergyKwh - deliveredEnergyKwh);
    }

    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("name", name);
        m.put("category", category.name());
        m.put("priority", priority.name());
        m.put("ratedPowerKw", round3(ratedPowerKw));
        m.put("currentPowerKw", round3(currentPowerKw));
        m.put("state", state.name());
        m.put("controllable", controllable);
        m.put("deferrable", deferrable);
        m.put("scheduledStartHour", scheduledStartHour);
        m.put("targetEnergyKwh", round3(targetEnergyKwh));
        m.put("deliveredEnergyKwh", round3(deliveredEnergyKwh));
        return m;
    }

    private static double round3(double v) {
        return Math.round(v * 1000.0) / 1000.0;
    }
}
