package com.smartenergybrain.core;

import com.smartenergybrain.ai.AnomalyDetector;
import com.smartenergybrain.ai.DemandForecaster;
import com.smartenergybrain.ai.EnergyAdvisorAgent;
import com.smartenergybrain.ai.EnergyOptimizer;
import com.smartenergybrain.domain.*;
import com.smartenergybrain.simulation.HomeDigitalTwin;
import com.smartenergybrain.storage.TelemetryStore;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Central coordinator uniting the Home Digital Twin, AI Forecaster, MPC Optimizer,
 * Anomaly Detector, Explainable Advisor, and Autonomous Autopilot loop.
 */
public final class SmartEnergyBrainService {

    public record TelemetryUpdatedEvent(TelemetrySnapshot snapshot, List<AnomalyAlert> newAlerts) {}

    public record ActionLogEntry(Instant timestamp, String source, String summary) {
        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("timestamp", timestamp.toString());
            m.put("source", source);
            m.put("summary", summary);
            return m;
        }
    }

    private final HomeDigitalTwin twin;
    private final TelemetryStore telemetryStore;
    private final DemandForecaster forecaster;
    private final EnergyOptimizer optimizer;
    private final AnomalyDetector anomalyDetector;
    private final EnergyAdvisorAgent advisor;
    private final EventBus eventBus;

    private final List<AiRecommendation> activeRecommendations = new CopyOnWriteArrayList<>();
    private final List<ActionLogEntry> actionLog = new CopyOnWriteArrayList<>();
    private volatile EnergyOptimizer.OptimizationPlan latestPlan;
    private volatile DemandForecaster.ForecastHorizon latestForecast;
    private volatile boolean autopilotEnabled = false;

    public SmartEnergyBrainService(long seed, EventBus eventBus) {
        this.twin = new HomeDigitalTwin(seed);
        this.telemetryStore = new TelemetryStore(288); // up to 72h at 15-min resolution
        this.forecaster = new DemandForecaster();
        this.forecaster.setSolarPeakCapacityKw(twin.getSolarPeakKw());
        this.optimizer = new EnergyOptimizer();
        this.anomalyDetector = new AnomalyDetector();
        this.advisor = new EnergyAdvisorAgent();
        this.eventBus = eventBus;

        warmUpHistory(24);
        recomputeAiModels();
    }

    private void warmUpHistory(int hours) {
        // Start at 18:00 yesterday and step 24 hours in 60-min increments so charts & Welford baselines are warm
        twin.reset(WeatherCondition.PARTLY_CLOUDY, 18, 0);
        for (int i = 0; i < hours; i++) {
            TelemetrySnapshot snap = twin.step(60);
            telemetryStore.append(snap);
            forecaster.learn(snap);
            anomalyDetector.analyze(snap, forecaster, twin.getAppliances());
        }
        // Clear any warmup alerts so live session begins clean
        anomalyDetector.clearAlerts();
    }

    public synchronized TelemetrySnapshot tick(int intervalMinutes) {
        TelemetrySnapshot snap = twin.step(intervalMinutes);
        telemetryStore.append(snap);
        forecaster.learn(snap);
        List<AnomalyAlert> newAlerts = anomalyDetector.analyze(snap, forecaster, twin.getAppliances());

        recomputeAiModels();

        if (autopilotEnabled) {
            executeAutopilotCycle();
        }

        eventBus.publish(new TelemetryUpdatedEvent(snap, newAlerts));
        return snap;
    }

    public synchronized List<TelemetrySnapshot> fastForwardHours(int hours, int stepMinutes) {
        int totalSteps = Math.max(1, (hours * 60) / Math.max(5, stepMinutes));
        List<TelemetrySnapshot> produced = new ArrayList<>(totalSteps);
        for (int i = 0; i < totalSteps; i++) {
            produced.add(tick(stepMinutes));
        }
        return produced;
    }

    public synchronized void recomputeAiModels() {
        this.latestForecast = forecaster.forecastNext24Hours(
                twin.currentHourOfDay(),
                twin.getWeather(),
                twin.getTariff()
        );
        this.latestPlan = optimizer.optimize(
                latestForecast,
                twin.getBattery(),
                twin.getTariff(),
                twin.getAppliances(),
                twin.currentHourOfDay(),
                twin.getIndoorTempC()
        );
        activeRecommendations.clear();
        activeRecommendations.addAll(latestPlan.recommendations());
    }

    private void executeAutopilotCycle() {
        for (int i = 0; i < activeRecommendations.size(); i++) {
            AiRecommendation rec = activeRecommendations.get(i);
            if (!rec.applied() && rec.confidence() >= 0.85) {
                if (twin.applyControlAction(rec.action())) {
                    activeRecommendations.set(i, rec.markApplied());
                    logAction("AUTOPILOT", rec.title());
                }
            }
        }
    }

    public synchronized boolean applyRecommendation(String recommendationId) {
        for (int i = 0; i < activeRecommendations.size(); i++) {
            AiRecommendation rec = activeRecommendations.get(i);
            if (rec.id().equals(recommendationId)) {
                boolean ok = twin.applyControlAction(rec.action());
                if (ok) {
                    activeRecommendations.set(i, rec.markApplied());
                    logAction("USER_AI_APPLY", rec.title());
                    recomputeAiModels();
                }
                return ok;
            }
        }
        return false;
    }

    public synchronized boolean controlAppliance(String applianceId, ApplianceState state, Integer scheduledHour) {
        boolean ok;
        if (state == ApplianceState.SCHEDULED && scheduledHour != null) {
            ok = twin.applyControlAction(new ControlAction.ShiftApplianceSchedule(applianceId, scheduledHour, "Manual schedule"));
        } else {
            ok = twin.applyControlAction(new ControlAction.SetApplianceState(applianceId, state, "Manual dashboard control"));
        }
        if (ok) {
            logAction("MANUAL", String.format("Set %s -> %s", applianceId, state));
            recomputeAiModels();
        }
        return ok;
    }

    public synchronized boolean setBatteryMode(BatteryMode mode) {
        boolean ok = twin.applyControlAction(new ControlAction.SetBatteryMode(mode, "Manual battery override"));
        if (ok) {
            logAction("MANUAL", "Battery mode -> " + mode);
            recomputeAiModels();
        }
        return ok;
    }

    public synchronized void configureSimulation(WeatherCondition weather, Boolean criticalPeak, Boolean autopilot, Double targetTempC) {
        if (weather != null) {
            twin.setWeather(weather);
            logAction("SIM_CONFIG", "Weather -> " + weather);
        }
        if (criticalPeak != null) {
            twin.setCriticalPeakEvent(criticalPeak);
            logAction("SIM_CONFIG", "Critical Peak Event -> " + (criticalPeak ? "ACTIVE" : "OFF"));
        }
        if (autopilot != null) {
            this.autopilotEnabled = autopilot;
            logAction("AI_BRAIN", "Autonomous Autopilot -> " + (autopilot ? "ENABLED" : "ADVISORY"));
            if (autopilot) {
                executeAutopilotCycle();
            }
        }
        if (targetTempC != null) {
            twin.setTargetIndoorTempC(targetTempC);
            logAction("SIM_CONFIG", String.format("Thermostat target -> %.1f°C", targetTempC));
        }
        recomputeAiModels();
    }

    public synchronized void triggerPeakAnomalyDemo() {
        twin.setCriticalPeakEvent(true);
        twin.injectLoadSpikeForDemo(7.2);
        tick(15);
        logAction("DEMO", "Simulated peak tariff load spike");
    }

    public synchronized void resetSimulation(WeatherCondition weather, int startHour) {
        anomalyDetector.clearAlerts();
        telemetryStore.clear();
        actionLog.clear();
        twin.reset(weather != null ? weather : WeatherCondition.PARTLY_CLOUDY, startHour, 0);
        TelemetrySnapshot snap = twin.step(15);
        telemetryStore.append(snap);
        forecaster.learn(snap);
        recomputeAiModels();
        logAction("SYSTEM", "Digital Twin reset");
    }

    public synchronized EnergyAdvisorAgent.AdvisorResponse askAdvisor(String question) {
        return advisor.answer(
                question,
                telemetryStore.latest(),
                twin.getBattery(),
                twin.getTariff(),
                twin.getAppliances(),
                latestForecast,
                latestPlan,
                anomalyDetector.getRecentAlerts()
        );
    }

    public synchronized Map<String, Object> buildFullStatePayload() {
        TelemetrySnapshot latest = telemetryStore.latest();
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("autopilotEnabled", autopilotEnabled);
        root.put("latest", latest != null ? latest.toMap() : Map.of());
        root.put("battery", twin.getBattery().toMap());
        root.put("tariff", twin.getTariff().toMapForHour(twin.currentHourOfDay()));
        root.put("weather", twin.getWeather().name());
        root.put("indoorTempC", round1(twin.getIndoorTempC()));
        root.put("targetIndoorTempC", round1(twin.getTargetIndoorTempC()));
        root.put("appliances", twin.getAppliances().stream().map(Appliance::toMap).toList());
        root.put("kpis", buildKpisMap());
        root.put("recommendations", activeRecommendations.stream().map(AiRecommendation::toMap).toList());
        root.put("anomalies", anomalyDetector.getRecentAlerts().stream().map(AnomalyAlert::toMap).toList());
        root.put("actionLog", actionLog.stream().limit(15).map(ActionLogEntry::toMap).toList());
        return root;
    }

    private Map<String, Object> buildKpisMap() {
        Map<String, Object> k = new LinkedHashMap<>();
        k.put("totalCostTodayUsd", round2(twin.getTotalCostTodayUsd()));
        k.put("totalGridImportedKwh", round2(twin.getTotalGridImportedKwh()));
        k.put("totalGridExportedKwh", round2(twin.getTotalGridExportedKwh()));
        k.put("totalSolarGeneratedKwh", round2(twin.getTotalSolarGeneratedKwh()));
        k.put("totalLoadConsumedKwh", round2(twin.getTotalLoadConsumedKwh()));
        k.put("selfConsumptionPercent", round1(twin.getSelfConsumptionPercent()));
        k.put("projected24hSavingsUsd", latestPlan != null ? round2(latestPlan.estimated24hSavingsUsd()) : 0.0);
        k.put("projectedCarbonSavedKg", latestPlan != null ? round2(latestPlan.estimatedCarbonSavedKg()) : 0.0);
        k.put("forecasterMaeKw", round3(forecaster.getModelMaeKw()));
        k.put("samplesLearned", forecaster.getSamplesLearned());
        return k;
    }

    public synchronized List<TelemetrySnapshot> getHistory(int count) {
        return telemetryStore.recent(count);
    }

    public synchronized DemandForecaster.ForecastHorizon getLatestForecast() {
        return latestForecast;
    }

    public synchronized EnergyOptimizer.OptimizationPlan getLatestPlan() {
        return latestPlan;
    }

    public List<AnomalyAlert> getAnomalies() {
        return anomalyDetector.getRecentAlerts();
    }

    public synchronized HomeDigitalTwin getTwin() {
        return twin;
    }

    public boolean isAutopilotEnabled() {
        return autopilotEnabled;
    }

    private void logAction(String source, String summary) {
        actionLog.addFirst(new ActionLogEntry(Instant.now(), source, summary));
        while (actionLog.size() > 40) {
            actionLog.removeLast();
        }
    }

    private static double round1(double v) { return Math.round(v * 10.0) / 10.0; }
    private static double round2(double v) { return Math.round(v * 100.0) / 100.0; }
    private static double round3(double v) { return Math.round(v * 1000.0) / 1000.0; }
}
