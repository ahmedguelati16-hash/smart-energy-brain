package com.smartenergybrain.simulation;

import com.smartenergybrain.domain.*;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * Physics-inspired home microgrid digital twin simulating rooftop PV, HVAC thermal dynamics,
 * deferrable appliances, battery SoC energy balance, and utility grid exchange.
 */
public final class HomeDigitalTwin {

    private final Map<String, Appliance> appliances = new LinkedHashMap<>();
    private BatteryStorage battery;
    private EnergyTariff tariff;
    private WeatherCondition weather;
    private Instant simulatedTime;
    private double indoorTempC;
    private double targetIndoorTempC;
    private double solarPeakKw;
    private double noiseFactor;
    private final Random random;

    // Daily accumulators (reset at midnight or explicit reset)
    private double totalCostTodayUsd;
    private double totalGridImportedKwh;
    private double totalGridExportedKwh;
    private double totalSolarGeneratedKwh;
    private double totalLoadConsumedKwh;

    public HomeDigitalTwin(long seed) {
        this.random = new Random(seed);
        reset(WeatherCondition.PARTLY_CLOUDY, 18, 0);
    }

    public synchronized void reset(WeatherCondition initialWeather, int startHourOfDay, int startMinute) {
        this.weather = initialWeather;
        this.tariff = EnergyTariff.standardResidentialTou();
        this.solarPeakKw = 6.0;
        this.noiseFactor = 0.04;
        this.targetIndoorTempC = 22.0;
        this.indoorTempC = 22.4;
        this.simulatedTime = Instant.parse("2026-11-30T00:00:00Z")
                .plus(Math.floorMod(startHourOfDay, 24), ChronoUnit.HOURS)
                .plus(Math.floorMod(startMinute, 60), ChronoUnit.MINUTES);

        this.totalCostTodayUsd = 0.0;
        this.totalGridImportedKwh = 0.0;
        this.totalGridExportedKwh = 0.0;
        this.totalSolarGeneratedKwh = 0.0;
        this.totalLoadConsumedKwh = 0.0;

        this.battery = new BatteryStorage(
                13.5,
                9.2,   // ~68% SoC ready for evening peak
                5.0,
                5.0,
                15.0,
                0.92,
                BatteryMode.SELF_CONSUME,
                0.0
        );

        appliances.clear();
        register(new Appliance(
                "hvac", "Heat Pump HVAC", ApplianceCategory.HVAC, AppliancePriority.HIGH,
                3.4, 1.85, ApplianceState.ON, true, false, -1, 0.0, 0.0
        ));
        register(new Appliance(
                "ev-charger", "Level 2 EV Charger", ApplianceCategory.EV_CHARGER, AppliancePriority.DEFERRABLE,
                7.2, 0.0, ApplianceState.SCHEDULED, true, true, 1, 28.0, 6.4
        ));
        register(new Appliance(
                "water-heater", "Smart Water Heater", ApplianceCategory.WATER_HEATER, AppliancePriority.MEDIUM,
                2.6, 0.0, ApplianceState.SCHEDULED, true, true, 5, 6.5, 2.0
        ));
        register(new Appliance(
                "washer-dryer", "Heat-Pump Washer/Dryer", ApplianceCategory.APPLIANCE, AppliancePriority.DEFERRABLE,
                1.8, 0.0, ApplianceState.SCHEDULED, true, true, 12, 3.6, 0.0
        ));
        register(new Appliance(
                "smart-lighting", "Smart LED Lighting", ApplianceCategory.LIGHTING, AppliancePriority.LOW,
                0.45, 0.28, ApplianceState.ON, true, false, -1, 0.0, 0.0
        ));
        register(new Appliance(
                "kitchen-fridge", "Kitchen & Refrigeration", ApplianceCategory.BASELOAD, AppliancePriority.CRITICAL,
                0.35, 0.24, ApplianceState.ON, false, false, -1, 0.0, 0.0
        ));
        register(new Appliance(
                "home-office-net", "Home Network & Always-On", ApplianceCategory.BASELOAD, AppliancePriority.CRITICAL,
                0.32, 0.30, ApplianceState.ON, false, false, -1, 0.0, 0.0
        ));
    }

    private void register(Appliance a) {
        appliances.put(a.id(), a);
    }

    /**
     * Advances simulation by intervalMinutes (e.g. 15 or 60 minutes) and returns telemetry snapshot.
     */
    public synchronized TelemetrySnapshot step(int intervalMinutes) {
        double dtHours = Math.max(1, intervalMinutes) / 60.0;
        int prevHour = currentHourOfDay();
        simulatedTime = simulatedTime.plus(intervalMinutes, ChronoUnit.MINUTES);
        int hour = currentHourOfDay();
        int minute = currentMinuteOfHour();

        // Reset daily accumulators at midnight boundary
        if (hour < prevHour) {
            totalCostTodayUsd = 0.0;
            totalGridImportedKwh = 0.0;
            totalGridExportedKwh = 0.0;
            totalSolarGeneratedKwh = 0.0;
            totalLoadConsumedKwh = 0.0;
            // Replenish daily EV/water-heater energy demand for the new day cycle
            resetDailyDeferrableTargets();
        }

        double ambientTempC = estimateAmbientTempC(hour, minute);
        double solarKw = simulateSolarKw(hour, minute);

        // Update appliances & compute electrical loads
        Map<String, Double> applianceLoads = new LinkedHashMap<>();
        double totalLoadKw = 0.0;

        for (String id : new ArrayList<>(appliances.keySet())) {
            Appliance app = appliances.get(id);
            Appliance updated = simulateApplianceInterval(app, hour, ambientTempC, dtHours);
            appliances.put(id, updated);
            applianceLoads.put(id, Math.round(updated.currentPowerKw() * 1000.0) / 1000.0);
            totalLoadKw += updated.currentPowerKw();
        }

        // Thermal envelope update (indoor temp responds to ambient drift and HVAC cooling/heating)
        Appliance hvac = appliances.get("hvac");
        double hvacPower = hvac != null ? hvac.currentPowerKw() : 0.0;
        double thermalLeak = (ambientTempC - indoorTempC) * 0.08 * dtHours;
        double hvacCorrection = 0.0;
        if (hvacPower > 0.1) {
            double setpoint = hvac != null && hvac.state() == ApplianceState.ECO ? targetIndoorTempC + 1.5 : targetIndoorTempC;
            double diff = setpoint - indoorTempC;
            hvacCorrection = Math.signum(diff) * Math.min(Math.abs(diff), hvacPower * 0.45 * dtHours);
        }
        indoorTempC = Math.max(15.0, Math.min(34.0, indoorTempC + thermalLeak + hvacCorrection));

        // Battery energy dispatch physics
        double netBeforeBattery = totalLoadKw - solarKw; // + deficit, - surplus
        double etaOneWay = Math.sqrt(battery.roundTripEfficiency());
        double batPowerKw = computeBatteryPowerKw(netBeforeBattery, dtHours, etaOneWay);

        double nextBatteryEnergyKwh = battery.currentEnergyKwh();
        if (batPowerKw < 0) { // charging
            nextBatteryEnergyKwh += (-batPowerKw) * dtHours * etaOneWay;
        } else if (batPowerKw > 0) { // discharging
            nextBatteryEnergyKwh -= (batPowerKw / etaOneWay) * dtHours;
        }
        battery = battery.applyEnergyDelta(nextBatteryEnergyKwh, batPowerKw);

        // Grid power balance: Load = Solar + BatteryDischarge + GridImport
        double gridPowerKw = netBeforeBattery - batPowerKw;
        TariffPeriod period = tariff.periodForHour(hour);
        double importRate = tariff.importRateForHour(hour);
        double carbonIntensity = tariff.carbonIntensityGramsPerKwh(hour);

        double intervalCostUsd;
        double intervalCarbonGrams;
        if (gridPowerKw >= 0) {
            double importedKwh = gridPowerKw * dtHours;
            intervalCostUsd = importedKwh * importRate;
            intervalCarbonGrams = importedKwh * carbonIntensity;
            totalGridImportedKwh += importedKwh;
        } else {
            double exportedKwh = (-gridPowerKw) * dtHours;
            intervalCostUsd = -exportedKwh * tariff.feedInTariffPerKwh();
            intervalCarbonGrams = -exportedKwh * carbonIntensity * 0.4;
            totalGridExportedKwh += exportedKwh;
        }

        totalCostTodayUsd += intervalCostUsd;
        totalSolarGeneratedKwh += solarKw * dtHours;
        totalLoadConsumedKwh += totalLoadKw * dtHours;

        return new TelemetrySnapshot(
                simulatedTime,
                hour,
                minute,
                solarKw,
                totalLoadKw,
                batPowerKw,
                battery.socPercent(),
                gridPowerKw,
                importRate,
                period,
                carbonIntensity,
                intervalCostUsd,
                intervalCarbonGrams,
                ambientTempC,
                indoorTempC,
                weather,
                applianceLoads
        );
    }

    private Appliance simulateApplianceInterval(Appliance app, int hour, double ambientTempC, double dtHours) {
        // Trigger scheduled deferrable appliances automatically when their window arrives
        ApplianceState state = app.state();
        if (app.deferrable() && state == ApplianceState.SCHEDULED && app.scheduledStartHour() == hour && app.remainingEnergyKwh() > 0.05) {
            state = ApplianceState.ON;
        }

        if (state == ApplianceState.OFF || state == ApplianceState.SHED || state == ApplianceState.SCHEDULED) {
            return app.withState(state, 0.0);
        }

        double jitter = 1.0 + (random.nextDouble() * 2.0 - 1.0) * noiseFactor;
        double drawKw = switch (app.category()) {
            case HVAC -> {
                double setpoint = state == ApplianceState.ECO ? targetIndoorTempC + 1.5 : targetIndoorTempC;
                double deltaT = Math.abs(ambientTempC - setpoint);
                double duty = Math.min(1.0, Math.max(0.15, deltaT / 11.0));
                double ecoMult = state == ApplianceState.ECO ? 0.65 : 1.0;
                yield app.ratedPowerKw() * duty * ecoMult * jitter;
            }
            case LIGHTING -> {
                double eveningFactor = (hour >= 17 || hour <= 6) ? 0.82 : 0.14;
                double ecoMult = state == ApplianceState.ECO ? 0.65 : 1.0;
                yield app.ratedPowerKw() * eveningFactor * ecoMult * jitter;
            }
            case EV_CHARGER, WATER_HEATER, APPLIANCE -> {
                if (app.targetEnergyKwh() > 0 && app.remainingEnergyKwh() <= 0.02) {
                    state = ApplianceState.OFF;
                    yield 0.0;
                }
                double ecoMult = state == ApplianceState.ECO ? 0.72 : 1.0;
                double desiredPower = app.ratedPowerKw() * ecoMult;
                if (app.targetEnergyKwh() > 0) {
                    desiredPower = Math.min(desiredPower, app.remainingEnergyKwh() / dtHours);
                }
                yield desiredPower;
            }
            case BASELOAD -> app.ratedPowerKw() * (0.68 + 0.25 * jitter);
        };

        Appliance updated = app.withState(state, drawKw);
        if (updated.targetEnergyKwh() > 0 && drawKw > 0) {
            updated = updated.withDeliveredEnergy(drawKw * dtHours);
            if (updated.remainingEnergyKwh() <= 0.02) {
                updated = updated.withState(ApplianceState.OFF, 0.0);
            }
        }
        return updated;
    }

    private double computeBatteryPowerKw(double netBeforeBattery, double dtHours, double etaOneWay) {
        double maxChargeByEnergy = battery.remainingChargeCapacityKwh() / (dtHours * etaOneWay);
        double maxDischargeByEnergy = battery.availableDischargeKwh() * etaOneWay / dtHours;
        double maxCharge = Math.min(battery.maxChargeKw(), maxChargeByEnergy);
        double maxDischarge = Math.min(battery.maxDischargeKw(), maxDischargeByEnergy);

        return switch (battery.mode()) {
            case HOLD -> 0.0;
            case CHARGE_FROM_GRID -> {
                double desired = battery.maxChargeKw();
                yield -Math.min(desired, maxCharge);
            }
            case DISCHARGE_TO_HOME -> {
                if (netBeforeBattery <= 0) {
                    // If solar already exceeds load, capture excess solar
                    double surplus = -netBeforeBattery;
                    yield -Math.min(surplus, maxCharge);
                }
                yield Math.min(netBeforeBattery, maxDischarge);
            }
            case EXPORT_TO_GRID -> maxDischarge;
            case SELF_CONSUME -> {
                if (netBeforeBattery < 0) {
                    double surplus = -netBeforeBattery;
                    yield -Math.min(surplus, maxCharge);
                } else {
                    yield Math.min(netBeforeBattery, maxDischarge);
                }
            }
        };
    }

    private double simulateSolarKw(int hour, int minute) {
        double fractionalHour = hour + minute / 60.0;
        if (fractionalHour < 6.0 || fractionalHour > 19.5) {
            return 0.0;
        }
        double x = (fractionalHour - 13.0) / 3.4;
        double clearSky = Math.exp(-0.5 * x * x);
        if (clearSky < 0.03) return 0.0;
        double cloudRipple = 1.0 + (random.nextDouble() * 2.0 - 1.0) * (noiseFactor * 1.5);
        return Math.max(0.0, solarPeakKw * clearSky * weather.solarMultiplier() * cloudRipple);
    }

    private double estimateAmbientTempC(int hour, int minute) {
        double fractionalHour = hour + minute / 60.0;
        double phase = 2.0 * Math.PI * (fractionalHour - 15.0) / 24.0;
        return weather.baseAmbientTempC() + 4.5 * Math.cos(phase);
    }

    private void resetDailyDeferrableTargets() {
        for (String id : new ArrayList<>(appliances.keySet())) {
            Appliance a = appliances.get(id);
            if (a.deferrable() && a.targetEnergyKwh() > 0) {
                appliances.put(id, new Appliance(
                        a.id(), a.name(), a.category(), a.priority(),
                        a.ratedPowerKw(), 0.0, ApplianceState.SCHEDULED,
                        a.controllable(), a.deferrable(), a.scheduledStartHour(),
                        a.targetEnergyKwh(), 0.0
                ));
            }
        }
    }

    public synchronized boolean applyControlAction(ControlAction action) {
        return switch (action) {
            case ControlAction.SetApplianceState s -> {
                Appliance a = appliances.get(s.applianceId());
                if (a == null || !a.controllable()) yield false;
                double nextPower = switch (s.targetState()) {
                    case OFF, SHED, SCHEDULED -> 0.0;
                    case ECO -> a.ratedPowerKw() * 0.65;
                    case ON -> a.ratedPowerKw();
                };
                appliances.put(a.id(), a.withState(s.targetState(), nextPower));
                yield true;
            }
            case ControlAction.ShiftApplianceSchedule sh -> {
                Appliance a = appliances.get(sh.applianceId());
                if (a == null || !a.controllable() || !a.deferrable()) yield false;
                appliances.put(a.id(), a.withSchedule(sh.newStartHour()).withState(ApplianceState.SCHEDULED, 0.0));
                yield true;
            }
            case ControlAction.SetBatteryMode bm -> {
                battery = battery.withMode(bm.targetMode());
                yield true;
            }
        };
    }

    public synchronized void injectLoadSpikeForDemo(double extraKw) {
        Appliance ev = appliances.get("ev-charger");
        if (ev != null) {
            appliances.put("ev-charger", ev.withState(ApplianceState.ON, Math.max(ev.ratedPowerKw(), extraKw)));
        }
    }

    public synchronized void setWeather(WeatherCondition weather) {
        this.weather = weather;
    }

    public synchronized void setCriticalPeakEvent(boolean active) {
        this.tariff = tariff.withCriticalPeak(active);
    }

    public synchronized void setTargetIndoorTempC(double targetIndoorTempC) {
        this.targetIndoorTempC = Math.max(17.0, Math.min(27.0, targetIndoorTempC));
    }

    public synchronized void setNoiseFactor(double noiseFactor) {
        this.noiseFactor = Math.max(0.0, Math.min(0.25, noiseFactor));
    }

    public synchronized List<Appliance> getAppliances() {
        return List.copyOf(appliances.values());
    }

    public synchronized BatteryStorage getBattery() {
        return battery;
    }

    public synchronized EnergyTariff getTariff() {
        return tariff;
    }

    public synchronized WeatherCondition getWeather() {
        return weather;
    }

    public synchronized double getIndoorTempC() {
        return indoorTempC;
    }

    public synchronized double getTargetIndoorTempC() {
        return targetIndoorTempC;
    }

    public synchronized double getSolarPeakKw() {
        return solarPeakKw;
    }

    public synchronized int currentHourOfDay() {
        return simulatedTime.atZone(java.time.ZoneOffset.UTC).getHour();
    }

    public synchronized int currentMinuteOfHour() {
        return simulatedTime.atZone(java.time.ZoneOffset.UTC).getMinute();
    }

    public synchronized double getTotalCostTodayUsd() {
        return totalCostTodayUsd;
    }

    public synchronized double getTotalGridImportedKwh() {
        return totalGridImportedKwh;
    }

    public synchronized double getTotalGridExportedKwh() {
        return totalGridExportedKwh;
    }

    public synchronized double getTotalSolarGeneratedKwh() {
        return totalSolarGeneratedKwh;
    }

    public synchronized double getTotalLoadConsumedKwh() {
        return totalLoadConsumedKwh;
    }

    public synchronized double getSelfConsumptionPercent() {
        if (totalSolarGeneratedKwh <= 0.01) return 0.0;
        double solarConsumedLocally = Math.max(0.0, totalSolarGeneratedKwh - totalGridExportedKwh);
        return Math.min(100.0, (solarConsumedLocally / totalSolarGeneratedKwh) * 100.0);
    }
}
