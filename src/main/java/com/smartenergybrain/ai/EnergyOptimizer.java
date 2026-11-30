package com.smartenergybrain.ai;

import com.smartenergybrain.domain.*;

import java.time.Instant;
import java.util.*;

/**
 * Multi-objective Model Predictive Control (MPC) optimizer using Dynamic Programming
 * for 24-hour battery arbitrage & solar self-consumption, plus deferrable load scheduling.
 */
public final class EnergyOptimizer {

    public record ScheduledHourStep(
            int hourOffset,
            int hourOfDay,
            BatteryMode recommendedBatteryMode,
            double plannedBatteryPowerKw, // + discharge, - charge
            double plannedSocPercent,
            double plannedGridKw,
            double baselineCostUsd,
            double optimizedCostUsd
    ) {
        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("hourOffset", hourOffset);
            m.put("hourOfDay", hourOfDay);
            m.put("label", String.format("%02d:00", hourOfDay));
            m.put("recommendedBatteryMode", recommendedBatteryMode.name());
            m.put("plannedBatteryPowerKw", round3(plannedBatteryPowerKw));
            m.put("plannedSocPercent", round1(plannedSocPercent));
            m.put("plannedGridKw", round3(plannedGridKw));
            m.put("baselineCostUsd", round4(baselineCostUsd));
            m.put("optimizedCostUsd", round4(optimizedCostUsd));
            return m;
        }

        private static double round1(double v) { return Math.round(v * 10.0) / 10.0; }
        private static double round3(double v) { return Math.round(v * 1000.0) / 1000.0; }
        private static double round4(double v) { return Math.round(v * 10000.0) / 10000.0; }
    }

    public record OptimizationPlan(
            List<ScheduledHourStep> schedule,
            Map<String, Integer> optimalApplianceStartHours,
            double baseline24hCostUsd,
            double optimized24hCostUsd,
            double estimated24hSavingsUsd,
            double estimatedCarbonSavedKg,
            List<AiRecommendation> recommendations
    ) {
        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("schedule", schedule.stream().map(ScheduledHourStep::toMap).toList());
            m.put("optimalApplianceStartHours", optimalApplianceStartHours);
            m.put("baseline24hCostUsd", round2(baseline24hCostUsd));
            m.put("optimized24hCostUsd", round2(optimized24hCostUsd));
            m.put("estimated24hSavingsUsd", round2(estimated24hSavingsUsd));
            m.put("estimatedCarbonSavedKg", round2(estimatedCarbonSavedKg));
            m.put("recommendations", recommendations.stream().map(AiRecommendation::toMap).toList());
            return m;
        }

        private static double round2(double v) { return Math.round(v * 100.0) / 100.0; }
    }

    private static final int SOC_BINS = 41; // 0%, 2.5%, ..., 100%
    private static final double CARBON_PRICE_USD_PER_KG = 0.05;
    private static final double BATTERY_WEAR_USD_PER_KWH = 0.015;

    public OptimizationPlan optimize(
            DemandForecaster.ForecastHorizon forecast,
            BatteryStorage battery,
            EnergyTariff tariff,
            List<Appliance> appliances,
            int currentHourOfDay,
            double indoorTempC
    ) {
        List<DemandForecaster.HourlyForecast> hours = forecast.hours();
        int horizon = hours.size();
        double cap = Math.max(1.0, battery.capacityKwh());
        double etaOneWay = Math.sqrt(Math.max(0.5, battery.roundTripEfficiency()));
        int minBin = Math.min(SOC_BINS - 1, (int) Math.ceil((battery.minReservePercent() / 100.0) * (SOC_BINS - 1)));
        int startBin = Math.max(0, Math.min(SOC_BINS - 1, (int) Math.round((battery.socPercent() / 100.0) * (SOC_BINS - 1))));

        // DP value-to-go: dp[t][bin] = minimum remaining cost from hour t to horizon
        double[][] dp = new double[horizon + 1][SOC_BINS];
        int[][] nextBinChoice = new int[horizon][SOC_BINS];
        double[][] chosenBatPower = new double[horizon][SOC_BINS];

        for (int b = 0; b < SOC_BINS; b++) {
            // Small terminal reward for retaining battery energy at end of horizon
            double energyKwh = binToKwh(b, cap);
            dp[horizon][b] = -energyKwh * tariff.offPeakRatePerKwh() * 0.85;
        }

        for (int t = horizon - 1; t >= 0; t--) {
            DemandForecaster.HourlyForecast hf = hours.get(t);
            double netLoadBeforeBat = hf.predictedLoadKw() - hf.predictedSolarKw();
            double importPrice = hf.importRatePerKwh();
            double exportPrice = tariff.feedInTariffPerKwh();
            double carbonUsdPerKwh = (hf.carbonIntensityGPerKwh() / 1000.0) * CARBON_PRICE_USD_PER_KG;

            for (int b = 0; b < SOC_BINS; b++) {
                double eStart = binToKwh(b, cap);
                double bestCost = Double.POSITIVE_INFINITY;
                int bestNext = b;
                double bestBatPower = 0.0;

                int minAllowedNext = Math.min(b, minBin); // never drain below reserve, unless already below
                for (int nb = minAllowedNext; nb < SOC_BINS; nb++) {
                    double eEnd = binToKwh(nb, cap);
                    double deltaStoredKwh = eEnd - eStart;

                    // Compute grid-side battery power (+ = discharging to home, - = charging)
                    double batAcPowerKw;
                    if (deltaStoredKwh > 0) {
                        double chargePower = deltaStoredKwh / etaOneWay;
                        if (chargePower > battery.maxChargeKw() + 1e-6) continue;
                        batAcPowerKw = -chargePower;
                    } else if (deltaStoredKwh < 0) {
                        double dischargePower = (-deltaStoredKwh) * etaOneWay;
                        if (dischargePower > battery.maxDischargeKw() + 1e-6) continue;
                        batAcPowerKw = dischargePower;
                    } else {
                        batAcPowerKw = 0.0;
                    }

                    double gridKw = netLoadBeforeBat - batAcPowerKw;
                    double energyCost;
                    double carbonCost = 0.0;
                    if (gridKw >= 0) {
                        energyCost = gridKw * importPrice;
                        carbonCost = gridKw * carbonUsdPerKwh;
                    } else {
                        energyCost = gridKw * exportPrice; // negative = revenue
                        carbonCost = gridKw * carbonUsdPerKwh * 0.4;
                    }

                    double wearCost = Math.abs(deltaStoredKwh) * BATTERY_WEAR_USD_PER_KWH;
                    double totalCost = energyCost + carbonCost + wearCost + dp[t + 1][nb];
                    if (totalCost < bestCost) {
                        bestCost = totalCost;
                        bestNext = nb;
                        bestBatPower = batAcPowerKw;
                    }
                }
                dp[t][b] = bestCost;
                nextBinChoice[t][b] = bestNext;
                chosenBatPower[t][b] = bestBatPower;
            }
        }

        // Reconstruct optimal 24h trajectory
        List<ScheduledHourStep> schedule = new ArrayList<>(horizon);
        int curBin = startBin;
        double baselineCostTotal = 0.0;
        double optimizedCostTotal = 0.0;
        double baselineGridImportTotal = 0.0;
        double optimizedCarbonGrams = 0.0;
        double baselineCarbonGrams = 0.0;

        for (int t = 0; t < horizon; t++) {
            DemandForecaster.HourlyForecast hf = hours.get(t);
            double netNoBat = hf.predictedLoadKw() - hf.predictedSolarKw();
            double baseCost = netNoBat >= 0
                    ? netNoBat * hf.importRatePerKwh()
                    : netNoBat * tariff.feedInTariffPerKwh();
            baselineCostTotal += baseCost;
            if (netNoBat > 0) {
                baselineGridImportTotal += netNoBat;
                baselineCarbonGrams += netNoBat * hf.carbonIntensityGPerKwh();
            }

            int nextB = nextBinChoice[t][curBin];
            double batPower = chosenBatPower[t][curBin];
            double optGrid = netNoBat - batPower;
            double optCost = optGrid >= 0
                    ? optGrid * hf.importRatePerKwh()
                    : optGrid * tariff.feedInTariffPerKwh();
            optimizedCostTotal += optCost;
            if (optGrid > 0) {
                optimizedCarbonGrams += optGrid * hf.carbonIntensityGPerKwh();
            }

            BatteryMode mode = classifyBatteryMode(batPower, hf.predictedSolarKw(), hf.predictedLoadKw(), hf.tariffPeriod());
            double nextSoc = (nextB / (double) (SOC_BINS - 1)) * 100.0;
            schedule.add(new ScheduledHourStep(
                    t,
                    hf.hourOfDay(),
                    mode,
                    batPower,
                    nextSoc,
                    optGrid,
                    baseCost,
                    optCost
            ));
            curBin = nextB;
        }

        // Schedule deferrable appliances into lowest marginal-cost windows
        Map<String, Integer> optimalStarts = optimizeDeferrableAppliances(hours, appliances);

        // Generate actionable, explainable AI recommendations
        List<AiRecommendation> recommendations = generateRecommendations(
                schedule, optimalStarts, hours, battery, tariff, appliances, currentHourOfDay, indoorTempC
        );

        double savingsUsd = Math.max(0.0, baselineCostTotal - optimizedCostTotal);
        double carbonSavedKg = Math.max(0.0, (baselineCarbonGrams - optimizedCarbonGrams) / 1000.0);

        return new OptimizationPlan(
                schedule,
                optimalStarts,
                baselineCostTotal,
                optimizedCostTotal,
                savingsUsd,
                carbonSavedKg,
                recommendations
        );
    }

    private Map<String, Integer> optimizeDeferrableAppliances(
            List<DemandForecaster.HourlyForecast> hours,
            List<Appliance> appliances
    ) {
        Map<String, Integer> starts = new LinkedHashMap<>();
        for (Appliance a : appliances) {
            if (!a.deferrable() || !a.controllable()) continue;
            int runHours = a.targetEnergyKwh() > 0 && a.ratedPowerKw() > 0
                    ? Math.max(1, Math.min(6, (int) Math.ceil(a.remainingEnergyKwh() / a.ratedPowerKw())))
                    : 2;

            double bestScore = Double.POSITIVE_INFINITY;
            int bestHour = a.scheduledStartHour();

            for (int offset = 0; offset < hours.size(); offset++) {
                double windowScore = 0.0;
                for (int k = 0; k < runHours; k++) {
                    DemandForecaster.HourlyForecast hf = hours.get((offset + k) % hours.size());
                    double surplusSolar = Math.max(0.0, hf.predictedSolarKw() - hf.predictedLoadKw());
                    double gridFraction = Math.max(0.0, 1.0 - Math.min(1.0, surplusSolar / Math.max(0.5, a.ratedPowerKw())));
                    double cost = gridFraction * hf.importRatePerKwh() * a.ratedPowerKw();
                    double carbonPenalty = gridFraction * (hf.carbonIntensityGPerKwh() / 1000.0) * 0.06;
                    windowScore += cost + carbonPenalty;
                }
                if (windowScore < bestScore) {
                    bestScore = windowScore;
                    bestHour = hours.get(offset).hourOfDay();
                }
            }
            starts.put(a.id(), bestHour);
        }
        return starts;
    }

    private List<AiRecommendation> generateRecommendations(
            List<ScheduledHourStep> schedule,
            Map<String, Integer> optimalStarts,
            List<DemandForecaster.HourlyForecast> hours,
            BatteryStorage battery,
            EnergyTariff tariff,
            List<Appliance> appliances,
            int currentHourOfDay,
            double indoorTempC
    ) {
        List<AiRecommendation> recs = new ArrayList<>();
        Instant now = Instant.now();
        TariffPeriod currentPeriod = tariff.periodForHour(currentHourOfDay);
        double currentRate = tariff.importRateForHour(currentHourOfDay);
        ScheduledHourStep immediateStep = schedule.isEmpty() ? null : schedule.getFirst();

        // 1. Battery MPC recommendation if current mode differs from optimal next-step mode
        if (immediateStep != null && immediateStep.recommendedBatteryMode() != battery.mode()) {
            double powerDiff = Math.abs(immediateStep.plannedBatteryPowerKw());
            double estSavings = Math.max(0.35, powerDiff * (tariff.onPeakRatePerKwh() - tariff.offPeakRatePerKwh()) * 2.5);
            String title = switch (immediateStep.recommendedBatteryMode()) {
                case CHARGE_FROM_GRID -> "Pre-Charge Battery During Low-Tariff Window";
                case DISCHARGE_TO_HOME -> "Discharge Battery to Offset Peak Grid Rate";
                case SELF_CONSUME -> "Switch Battery to Solar Self-Consumption";
                case HOLD -> "Preserve Battery Reserve for Upcoming Peak";
                case EXPORT_TO_GRID -> "Export Surplus Battery Energy";
            };
            String explanation = String.format(
                    "MPC optimizer projects %.1f%% optimal SoC next hour under %s ($%.2f/kWh). Switching battery from %s to %s avoids expensive peak imports.",
                    immediateStep.plannedSocPercent(), currentPeriod, currentRate,
                    battery.mode(), immediateStep.recommendedBatteryMode()
            );
            recs.add(new AiRecommendation(
                    "rec-bat-" + immediateStep.recommendedBatteryMode().name().toLowerCase(),
                    title,
                    explanation,
                    estSavings,
                    0.85,
                    0.93,
                    new ControlAction.SetBatteryMode(immediateStep.recommendedBatteryMode(), "24h MPC optimal trajectory"),
                    false,
                    now
            ));
        }

        // 2. Deferrable load shifting during ON_PEAK / CRITICAL_PEAK or sub-optimal hours
        for (Appliance a : appliances) {
            if (!a.deferrable() || !a.controllable()) continue;
            Integer bestHour = optimalStarts.get(a.id());
            if (bestHour == null) continue;

            boolean runningDuringHighRate = (a.state() == ApplianceState.ON || a.state() == ApplianceState.ECO)
                    && (currentPeriod == TariffPeriod.ON_PEAK || currentPeriod == TariffPeriod.CRITICAL_PEAK)
                    && bestHour != currentHourOfDay;

            if (runningDuringHighRate) {
                double bestRate = tariff.importRateForHour(bestHour);
                double energy = a.remainingEnergyKwh() > 0 ? Math.min(a.remainingEnergyKwh(), a.ratedPowerKw() * 2.0) : a.ratedPowerKw() * 1.5;
                double estSavings = Math.max(0.25, energy * (currentRate - bestRate));
                double carbonSavedKg = energy * (tariff.carbonIntensityGramsPerKwh(currentHourOfDay) - tariff.carbonIntensityGramsPerKwh(bestHour)) / 1000.0;
                recs.add(new AiRecommendation(
                        "rec-shift-" + a.id(),
                        String.format("Shift %s to %02d:00 (%s)", a.name(), bestHour, tariff.periodForHour(bestHour)),
                        String.format(
                                "%s is drawing %.2f kW during %s ($%.2f/kWh). Deferring to %02d:00 ($%.2f/kWh) cuts cost while meeting readiness target.",
                                a.name(), a.currentPowerKw(), currentPeriod, currentRate, bestHour, bestRate
                        ),
                        estSavings,
                        Math.max(0.2, carbonSavedKg),
                        0.91,
                        new ControlAction.ShiftApplianceSchedule(a.id(), bestHour, "TOU & solar window optimization"),
                        false,
                        now
                ));
            }
        }

        // 3. HVAC ECO pre-cooling / peak setback recommendation
        for (Appliance a : appliances) {
            if (a.category() == ApplianceCategory.HVAC && a.controllable()
                    && a.state() == ApplianceState.ON
                    && (currentPeriod == TariffPeriod.ON_PEAK || currentPeriod == TariffPeriod.CRITICAL_PEAK)
                    && indoorTempC <= 24.8) {
                double estPowerSaved = a.ratedPowerKw() * 0.35;
                double estSavings = estPowerSaved * currentRate * 3.0;
                recs.add(new AiRecommendation(
                        "rec-hvac-eco",
                        "Engage Smart HVAC Eco Setback (+1.5°C)",
                        String.format(
                                "Indoor temp is %.1f°C during %s ($%.2f/kWh). Engaging ECO mode trims ~%.2f kW with minimal thermal drift.",
                                indoorTempC, currentPeriod, currentRate, estPowerSaved
                        ),
                        estSavings,
                        estPowerSaved * 3.0 * (tariff.carbonIntensityGramsPerKwh(currentHourOfDay) / 1000.0),
                        0.88,
                        new ControlAction.SetApplianceState(a.id(), ApplianceState.ECO, "Peak tariff thermal setback"),
                        false,
                        now
                ));
            }
        }

        // 4. Critical Peak load shedding for low-priority loads
        if (currentPeriod == TariffPeriod.CRITICAL_PEAK) {
            for (Appliance a : appliances) {
                if (a.controllable()
                        && (a.priority() == AppliancePriority.LOW || a.priority() == AppliancePriority.DEFERRABLE)
                        && (a.state() == ApplianceState.ON || a.state() == ApplianceState.ECO)
                        && a.currentPowerKw() > 0.3) {
                    double estSavings = a.currentPowerKw() * currentRate * 2.0;
                    recs.add(new AiRecommendation(
                            "rec-shed-" + a.id(),
                            "Shed Non-Essential Load: " + a.name(),
                            String.format(
                                    "Critical Peak Pricing ($%.2f/kWh) is active. Temporarily shedding %s saves %.2f kW immediately.",
                                    currentRate, a.name(), a.currentPowerKw()
                            ),
                            estSavings,
                            0.65,
                            0.95,
                            new ControlAction.SetApplianceState(a.id(), ApplianceState.SHED, "Critical peak demand response"),
                            false,
                            now
                    ));
                }
            }
        }

        // Sort highest daily dollar savings first
        recs.sort(Comparator.comparingDouble(AiRecommendation::estimatedDailySavingsUsd).reversed());
        return recs;
    }

    private BatteryMode classifyBatteryMode(
            double batPowerKw,
            double solarKw,
            double loadKw,
            TariffPeriod period
    ) {
        if (batPowerKw < -0.15) {
            double excessSolar = Math.max(0.0, solarKw - loadKw);
            return excessSolar > Math.abs(batPowerKw) * 0.6
                    ? BatteryMode.SELF_CONSUME
                    : BatteryMode.CHARGE_FROM_GRID;
        }
        if (batPowerKw > 0.15) {
            return period == TariffPeriod.ON_PEAK || period == TariffPeriod.CRITICAL_PEAK
                    ? BatteryMode.DISCHARGE_TO_HOME
                    : BatteryMode.SELF_CONSUME;
        }
        return solarKw > 0.3 ? BatteryMode.SELF_CONSUME : BatteryMode.HOLD;
    }

    private static double binToKwh(int bin, double capacityKwh) {
        return (bin / (double) (SOC_BINS - 1)) * capacityKwh;
    }
}
