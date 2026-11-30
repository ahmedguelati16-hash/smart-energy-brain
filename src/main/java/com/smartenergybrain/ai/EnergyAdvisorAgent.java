package com.smartenergybrain.ai;

import com.smartenergybrain.domain.*;

import java.util.*;

/**
 * Explainable AI Energy Advisor that grounds natural-language user queries
 * in live telemetry, MPC optimization schedules, and anomaly diagnostics.
 */
public final class EnergyAdvisorAgent {

    public record AdvisorResponse(
            String intent,
            String answer,
            List<String> suggestedPrompts
    ) {
        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("intent", intent);
            m.put("answer", answer);
            m.put("suggestedPrompts", suggestedPrompts);
            return m;
        }
    }

    public AdvisorResponse answer(
            String question,
            TelemetrySnapshot latest,
            BatteryStorage battery,
            EnergyTariff tariff,
            List<Appliance> appliances,
            DemandForecaster.ForecastHorizon forecast,
            EnergyOptimizer.OptimizationPlan plan,
            List<AnomalyAlert> alerts
    ) {
        String q = question == null ? "" : question.toLowerCase(Locale.ROOT).trim();

        if (q.isEmpty()) {
            return buildOverview(latest, battery, plan, alerts);
        }

        if (containsAny(q, "ev", "car", "vehicle", "charger", "charge")) {
            return answerEvCharging(appliances, forecast, plan, tariff);
        }

        if (containsAny(q, "bill", "cost", "expensive", "price", "rate", "save", "savings", "money")) {
            return answerCostAndSavings(latest, tariff, appliances, plan);
        }

        if (containsAny(q, "battery", "soc", "storage", "reserve", "discharge")) {
            return answerBatteryStrategy(battery, latest, plan);
        }

        if (containsAny(q, "most", "top", "consumer", "consuming", "using", "appliance", "watt", "heavy")) {
            return answerTopConsumers(latest, appliances);
        }

        if (containsAny(q, "anomaly", "anomalies", "alert", "issue", "problem", "fault", "spike", "wrong")) {
            return answerAnomalies(alerts, latest);
        }

        if (containsAny(q, "solar", "pv", "sun", "panel", "weather", "forecast")) {
            return answerSolarAndForecast(latest, forecast);
        }

        if (containsAny(q, "carbon", "co2", "green", "emission", "clean")) {
            return answerCarbonImpact(latest, tariff, plan);
        }

        return buildOverview(latest, battery, plan, alerts);
    }

    private AdvisorResponse answerEvCharging(
            List<Appliance> appliances,
            DemandForecaster.ForecastHorizon forecast,
            EnergyOptimizer.OptimizationPlan plan,
            EnergyTariff tariff
    ) {
        Optional<Appliance> evOpt = appliances.stream()
                .filter(a -> a.category() == ApplianceCategory.EV_CHARGER)
                .findFirst();

        if (evOpt.isEmpty()) {
            return new AdvisorResponse(
                    "EV_CHARGING",
                    "No EV charger is currently registered in this home's controllable load inventory.",
                    defaultFollowUps()
            );
        }

        Appliance ev = evOpt.get();
        Integer optimalStart = plan.optimalApplianceStartHours().getOrDefault(ev.id(), 1);
        double optimalRate = tariff.importRateForHour(optimalStart);
        double peakSolar = forecast.hours().stream()
                .mapToDouble(DemandForecaster.HourlyForecast::predictedSolarKw)
                .max()
                .orElse(0.0);

        String answer = String.format(
                "Optimal EV charging window for **%s** starts at **%02d:00** (%s, $%.2f/kWh, %.0f gCO2/kWh). " +
                "Current progress: %.1f / %.1f kWh delivered (state: %s). Peak forecasted solar today is %.2f kW — " +
                "scheduling into the %02d:00 window minimizes grid cost and avoids ON_PEAK ($%.2f/kWh) tariffs.",
                ev.name(), optimalStart, tariff.periodForHour(optimalStart), optimalRate,
                tariff.carbonIntensityGramsPerKwh(optimalStart),
                ev.deliveredEnergyKwh(), ev.targetEnergyKwh(), ev.state(),
                peakSolar, optimalStart, tariff.onPeakRatePerKwh()
        );

        return new AdvisorResponse("EV_CHARGING", answer, List.of(
                "How much can I save today?",
                "What should my battery do right now?",
                "What is consuming the most power?"
        ));
    }

    private AdvisorResponse answerCostAndSavings(
            TelemetrySnapshot latest,
            EnergyTariff tariff,
            List<Appliance> appliances,
            EnergyOptimizer.OptimizationPlan plan
    ) {
        double hourlyBurn = Math.max(0.0, latest.gridPowerKw()) * latest.importRatePerKwh();
        Appliance top = appliances.stream()
                .max(Comparator.comparingDouble(Appliance::currentPowerKw))
                .orElse(null);
        String topStr = top != null
                ? String.format("%s (%.2f kW)", top.name(), top.currentPowerKw())
                : "none";

        String recSummary = plan.recommendations().isEmpty()
                ? "Your home is already aligned with the optimal MPC schedule."
                : "Top action: " + plan.recommendations().getFirst().title() +
                  String.format(" (saves ~$%.2f/day).", plan.recommendations().getFirst().estimatedDailySavingsUsd());

        String answer = String.format(
                "Current grid import is **%.2f kW** during **%s** ($%.2f/kWh), costing **$%.2f/hr**. " +
                "Highest active load right now: %s. Over the next 24 hours, the MPC optimizer projects reducing your " +
                "unoptimized baseline bill from **$%.2f** down to **$%.2f** — saving **$%.2f/day**. %s",
                latest.gridPowerKw(), latest.tariffPeriod(), latest.importRatePerKwh(), hourlyBurn,
                topStr, plan.baseline24hCostUsd(), plan.optimized24hCostUsd(),
                plan.estimated24hSavingsUsd(), recSummary
        );

        return new AdvisorResponse("COST_SAVINGS", answer, List.of(
                "When should I charge my EV?",
                "Check for energy anomalies",
                "What is my carbon footprint today?"
        ));
    }

    private AdvisorResponse answerBatteryStrategy(
            BatteryStorage battery,
            TelemetrySnapshot latest,
            EnergyOptimizer.OptimizationPlan plan
    ) {
        EnergyOptimizer.ScheduledHourStep nextStep = plan.schedule().isEmpty() ? null : plan.schedule().getFirst();
        String mpcStr = nextStep != null
                ? String.format("Recommended mode: **%s** (target next-hour SoC %.1f%%, power %.2f kW).",
                nextStep.recommendedBatteryMode(), nextStep.plannedSocPercent(), nextStep.plannedBatteryPowerKw())
                : "";

        String answer = String.format(
                "Home battery is at **%.1f%% SoC** (%.2f / %.1f kWh) in **%s** mode, currently outputting **%.2f kW** " +
                "(reserve floor: %.0f%%). At %02d:%02d (%s), %s",
                battery.socPercent(), battery.currentEnergyKwh(), battery.capacityKwh(),
                battery.mode(), battery.currentPowerKw(), battery.minReservePercent(),
                latest.hourOfDay(), latest.minuteOfHour(), latest.tariffPeriod(), mpcStr
        );

        return new AdvisorResponse("BATTERY_STRATEGY", answer, List.of(
                "Why is my electricity cost what it is?",
                "What is my solar forecast?",
                "What is consuming the most power?"
        ));
    }

    private AdvisorResponse answerTopConsumers(TelemetrySnapshot latest, List<Appliance> appliances) {
        List<Appliance> sorted = appliances.stream()
                .sorted(Comparator.comparingDouble(Appliance::currentPowerKw).reversed())
                .limit(3)
                .toList();

        StringBuilder sb = new StringBuilder();
        sb.append(String.format("Total live home demand is **%.2f kW**. Top active consumers:\n", latest.totalLoadKw()));
        int rank = 1;
        for (Appliance a : sorted) {
            double pct = latest.totalLoadKw() > 0 ? (a.currentPowerKw() / latest.totalLoadKw()) * 100.0 : 0.0;
            sb.append(String.format("%d. **%s** (%s) — %.2f kW (%.0f%% of load, state: %s)\n",
                    rank++, a.name(), a.priority(), a.currentPowerKw(), pct, a.state()));
        }

        return new AdvisorResponse("TOP_CONSUMERS", sb.toString().trim(), List.of(
                "How much can I save today?",
                "When should I charge my EV?",
                "Check for energy anomalies"
        ));
    }

    private AdvisorResponse answerAnomalies(List<AnomalyAlert> alerts, TelemetrySnapshot latest) {
        if (alerts.isEmpty()) {
            return new AdvisorResponse(
                    "ANOMALY_DIAGNOSTICS",
                    String.format("All circuits look healthy at %02d:%02d — zero statistical load spikes, phantom overnight draws, or solar inverter derating alerts detected.",
                            latest.hourOfDay(), latest.minuteOfHour()),
                    defaultFollowUps()
            );
        }

        AnomalyAlert top = alerts.getFirst();
        String answer = String.format(
                "Detected **%d** recent alert(s). Most recent (**%s**): **%s** — %s",
                alerts.size(), top.severity(), top.title(), top.details()
        );
        return new AdvisorResponse("ANOMALY_DIAGNOSTICS", answer, List.of(
                "What is consuming the most power?",
                "How much can I save today?",
                "What should my battery do right now?"
        ));
    }

    private AdvisorResponse answerSolarAndForecast(TelemetrySnapshot latest, DemandForecaster.ForecastHorizon forecast) {
        double peakSolar = forecast.hours().stream()
                .mapToDouble(DemandForecaster.HourlyForecast::predictedSolarKw)
                .max().orElse(0.0);
        double peakLoad = forecast.hours().stream()
                .mapToDouble(DemandForecaster.HourlyForecast::predictedLoadKw)
                .max().orElse(0.0);

        String answer = String.format(
                "Live solar PV output is **%.2f kW** under **%s** skies. Over the next 24 hours, the hybrid ML forecaster " +
                "(MAE %.3f kW across %d learned samples) predicts **%.1f kWh** total solar generation (peak %.2f kW) " +
                "against **%.1f kWh** total household demand (peak %.2f kW).",
                latest.solarGenerationKw(), latest.weather(),
                forecast.modelMaeKw(), forecast.samplesLearned(),
                forecast.totalPredictedSolarKwh(), peakSolar,
                forecast.totalPredictedLoadKwh(), peakLoad
        );
        return new AdvisorResponse("SOLAR_FORECAST", answer, defaultFollowUps());
    }

    private AdvisorResponse answerCarbonImpact(
            TelemetrySnapshot latest,
            EnergyTariff tariff,
            EnergyOptimizer.OptimizationPlan plan
    ) {
        String answer = String.format(
                "Current grid carbon intensity is **%.0f gCO2/kWh** (%s). With solar self-consumption and MPC battery shifting, " +
                "today's optimized schedule avoids **%.2f kg CO2** compared to unoptimized grid usage.",
                tariff.carbonIntensityGramsPerKwh(latest.hourOfDay()),
                latest.tariffPeriod(),
                plan.estimatedCarbonSavedKg()
        );
        return new AdvisorResponse("CARBON_IMPACT", answer, defaultFollowUps());
    }

    private AdvisorResponse buildOverview(
            TelemetrySnapshot latest,
            BatteryStorage battery,
            EnergyOptimizer.OptimizationPlan plan,
            List<AnomalyAlert> alerts
    ) {
        String answer = String.format(
                "Smart Energy Brain status at **%02d:%02d**: Load **%.2f kW**, Solar **%.2f kW**, Battery **%.1f%%** (%.2f kW), " +
                "Grid **%.2f kW** (%s at $%.2f/kWh). 24h projected savings: **$%.2f** & **%.2f kg CO2**. Active alerts: %d.",
                latest.hourOfDay(), latest.minuteOfHour(),
                latest.totalLoadKw(), latest.solarGenerationKw(), battery.socPercent(), battery.currentPowerKw(),
                latest.gridPowerKw(), latest.tariffPeriod(), latest.importRatePerKwh(),
                plan.estimated24hSavingsUsd(), plan.estimatedCarbonSavedKg(), alerts.size()
        );
        return new AdvisorResponse("SYSTEM_OVERVIEW", answer, defaultFollowUps());
    }

    private static List<String> defaultFollowUps() {
        return List.of(
                "How much can I save today?",
                "When should I charge my EV?",
                "What is consuming the most power?",
                "Check for energy anomalies"
        );
    }

    private static boolean containsAny(String haystack, String... needles) {
        for (String n : needles) {
            if (haystack.contains(n)) return true;
        }
        return false;
    }
}
