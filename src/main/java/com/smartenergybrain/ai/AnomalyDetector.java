package com.smartenergybrain.ai;

import com.smartenergybrain.domain.*;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Statistical online anomaly detector using Welford's running mean/variance per hour bucket
 * plus rule-assisted diagnostics for phantom loads, peak spikes, and solar degradation.
 */
public final class AnomalyDetector {

    private static final int HOURS = 24;
    private static final int MAX_ALERTS = 30;

    private final long[] counts = new long[HOURS];
    private final double[] means = new double[HOURS];
    private final double[] m2s = new double[HOURS];

    private final List<AnomalyAlert> recentAlerts = new CopyOnWriteArrayList<>();

    public synchronized List<AnomalyAlert> analyze(
            TelemetrySnapshot snapshot,
            DemandForecaster forecaster,
            List<Appliance> appliances
    ) {
        List<AnomalyAlert> found = new ArrayList<>();
        int hour = Math.floorMod(snapshot.hourOfDay(), HOURS);
        double observedLoad = snapshot.totalLoadKw();

        // 1. Welford z-score check once hour bucket has sufficient baseline samples
        if (counts[hour] >= 4) {
            double variance = m2s[hour] / Math.max(1, counts[hour] - 1);
            double stdDev = Math.max(0.35, Math.sqrt(variance));
            double expected = means[hour];
            double z = (observedLoad - expected) / stdDev;

            if (z >= 2.6 && (observedLoad - expected) >= 1.2) {
                AnomalyAlert.Severity sev = z >= 3.8
                        ? AnomalyAlert.Severity.CRITICAL
                        : AnomalyAlert.Severity.WARNING;
                found.add(new AnomalyAlert(
                        "anom-spike-" + snapshot.timestamp().toEpochMilli(),
                        sev,
                        "LOAD_SPIKE",
                        "Abnormal Household Load Spike",
                        String.format(
                                "Observed %.2f kW at %02d:%02d vs learned hourly baseline %.2f kW (z=%.2f).",
                                observedLoad, snapshot.hourOfDay(), snapshot.minuteOfHour(), expected, z
                        ),
                        z,
                        observedLoad,
                        expected,
                        Instant.now()
                ));
            }
        }

        // Update Welford statistics after evaluation (only dampened if extreme spike so baseline isn't poisoned)
        double updateVal = observedLoad;
        if (counts[hour] >= 4 && observedLoad > means[hour] + 3.0) {
            updateVal = means[hour] + 1.5;
        }
        counts[hour]++;
        double delta = updateVal - means[hour];
        means[hour] += delta / counts[hour];
        double delta2 = updateVal - means[hour];
        m2s[hour] += delta * delta2;

        // 2. Phantom overnight standby load detection (01:00 - 04:59)
        if (hour >= 1 && hour <= 4) {
            double nonDeferrableKw = appliances.stream()
                    .filter(a -> !a.deferrable() && a.state() != ApplianceState.OFF && a.state() != ApplianceState.SHED)
                    .mapToDouble(Appliance::currentPowerKw)
                    .sum();
            if (nonDeferrableKw > 1.35) {
                found.add(new AnomalyAlert(
                        "anom-phantom-" + snapshot.timestamp().toEpochMilli(),
                        AnomalyAlert.Severity.WARNING,
                        "PHANTOM_LOAD",
                        "Elevated Overnight Standby / Vampire Load",
                        String.format(
                                "Non-deferrable overnight draw is %.2f kW at %02d:%02d (expected < 0.90 kW). Inspect always-on circuits or HVAC schedule.",
                                nonDeferrableKw, snapshot.hourOfDay(), snapshot.minuteOfHour()
                        ),
                        (nonDeferrableKw - 0.75) / 0.25,
                        nonDeferrableKw,
                        0.75,
                        Instant.now()
                ));
            }
        }

        // 3. Solar PV inverter underperformance check during midday window (10:00 - 15:00)
        if (hour >= 10 && hour <= 15) {
            double expectedSolar = forecaster.predictSolarKw(hour, snapshot.weather());
            if (expectedSolar >= 1.5 && snapshot.solarGenerationKw() < expectedSolar * 0.42) {
                found.add(new AnomalyAlert(
                        "anom-solar-" + snapshot.timestamp().toEpochMilli(),
                        AnomalyAlert.Severity.WARNING,
                        "SOLAR_DERATING",
                        "Solar Array Output Below Weather Model",
                        String.format(
                                "PV generating %.2f kW vs %.2f kW expected under %s conditions. Possible shading, soiling, or inverter clipping.",
                                snapshot.solarGenerationKw(), expectedSolar, snapshot.weather()
                        ),
                        (expectedSolar - snapshot.solarGenerationKw()) / Math.max(0.3, expectedSolar * 0.2),
                        snapshot.solarGenerationKw(),
                        expectedSolar,
                        Instant.now()
                ));
            }
        }

        // 4. High unmitigated peak grid import alert
        if ((snapshot.tariffPeriod() == TariffPeriod.ON_PEAK || snapshot.tariffPeriod() == TariffPeriod.CRITICAL_PEAK)
                && snapshot.gridPowerKw() > 4.2) {
            found.add(new AnomalyAlert(
                    "anom-peak-" + snapshot.timestamp().toEpochMilli(),
                    snapshot.tariffPeriod() == TariffPeriod.CRITICAL_PEAK
                            ? AnomalyAlert.Severity.CRITICAL
                            : AnomalyAlert.Severity.WARNING,
                    "PEAK_GRID_EXPOSURE",
                    "High Grid Import During Peak Tariff",
                    String.format(
                            "Importing %.2f kW from grid at $%.2f/kWh ($%.2f/hr burn rate). Consider battery discharge or deferring heavy loads.",
                            snapshot.gridPowerKw(), snapshot.importRatePerKwh(),
                            snapshot.gridPowerKw() * snapshot.importRatePerKwh()
                    ),
                    2.8,
                    snapshot.gridPowerKw(),
                    1.5,
                    Instant.now()
            ));
        }

        if (!found.isEmpty()) {
            for (AnomalyAlert alert : found) {
                recentAlerts.addFirst(alert);
            }
            while (recentAlerts.size() > MAX_ALERTS) {
                recentAlerts.removeLast();
            }
        }
        return found;
    }

    public List<AnomalyAlert> getRecentAlerts() {
        return List.copyOf(recentAlerts);
    }

    public synchronized void clearAlerts() {
        recentAlerts.clear();
    }
}
