package com.smartenergybrain.ai;

import com.smartenergybrain.domain.EnergyTariff;
import com.smartenergybrain.domain.TariffPeriod;
import com.smartenergybrain.domain.TelemetrySnapshot;
import com.smartenergybrain.domain.WeatherCondition;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Online hybrid time-series forecaster combining diurnal exponential smoothing
 * with SGD-trained harmonic & thermal linear regression for 24h load and solar forecasting.
 */
public final class DemandForecaster {

    public record HourlyForecast(
            int hourOffset,
            int hourOfDay,
            double predictedLoadKw,
            double lowerLoadKw,
            double upperLoadKw,
            double predictedSolarKw,
            double importRatePerKwh,
            double carbonIntensityGPerKwh,
            TariffPeriod tariffPeriod
    ) {
        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("hourOffset", hourOffset);
            m.put("hourOfDay", hourOfDay);
            m.put("label", String.format("%02d:00", hourOfDay));
            m.put("predictedLoadKw", round3(predictedLoadKw));
            m.put("lowerLoadKw", round3(lowerLoadKw));
            m.put("upperLoadKw", round3(upperLoadKw));
            m.put("predictedSolarKw", round3(predictedSolarKw));
            m.put("importRatePerKwh", round4(importRatePerKwh));
            m.put("carbonIntensityGPerKwh", round1(carbonIntensityGPerKwh));
            m.put("tariffPeriod", tariffPeriod.name());
            return m;
        }

        private static double round1(double v) { return Math.round(v * 10.0) / 10.0; }
        private static double round3(double v) { return Math.round(v * 1000.0) / 1000.0; }
        private static double round4(double v) { return Math.round(v * 10000.0) / 10000.0; }
    }

    public record ForecastHorizon(
            List<HourlyForecast> hours,
            double totalPredictedLoadKwh,
            double totalPredictedSolarKwh,
            double modelMaeKw,
            long samplesLearned
    ) {
        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("hours", hours.stream().map(HourlyForecast::toMap).toList());
            m.put("totalPredictedLoadKwh", Math.round(totalPredictedLoadKwh * 100.0) / 100.0);
            m.put("totalPredictedSolarKwh", Math.round(totalPredictedSolarKwh * 100.0) / 100.0);
            m.put("modelMaeKw", Math.round(modelMaeKw * 1000.0) / 1000.0);
            m.put("samplesLearned", samplesLearned);
            return m;
        }
    }

    // Typical residential 24h diurnal baseline (kW) before online adaptation
    private static final double[] DEFAULT_DIURNAL_LOAD_KW = {
            0.75, 0.65, 0.60, 0.58, 0.62, 0.85,
            1.45, 2.25, 2.10, 1.65, 1.40, 1.35,
            1.50, 1.45, 1.55, 1.85, 2.55, 3.45,
            4.10, 3.95, 3.30, 2.40, 1.55, 1.00
    };

    private static final int FEATURE_COUNT = 7;

    private final double[] diurnalLoadKw = DEFAULT_DIURNAL_LOAD_KW.clone();
    private final double[] residualWeights = new double[FEATURE_COUNT];
    private double residualSpreadKw = 0.35;
    private double maeEwmaKw = 0.25;
    private double solarPeakCapacityKw = 6.0;
    private long samplesLearned = 0;

    public DemandForecaster() {
        // Initialize mild thermal sensitivity weights
        residualWeights[5] = 0.65; // cooling sensitivity above 24C
        residualWeights[6] = 0.55; // heating sensitivity below 18C
    }

    public synchronized void setSolarPeakCapacityKw(double solarPeakCapacityKw) {
        this.solarPeakCapacityKw = Math.max(0.0, solarPeakCapacityKw);
    }

    /**
     * Updates diurnal baseline and SGD residual model from a real or simulated telemetry point.
     */
    public synchronized void learn(TelemetrySnapshot snapshot) {
        int hour = Math.floorMod(snapshot.hourOfDay(), 24);
        double predicted = predictSingleLoadKw(hour, snapshot.ambientTempC());
        double actual = Math.max(0.1, snapshot.totalLoadKw());
        double error = actual - predicted;

        // Track EWMA Mean Absolute Error & residual spread
        double absErr = Math.abs(error);
        maeEwmaKw = samplesLearned == 0 ? absErr : (0.90 * maeEwmaKw + 0.10 * absErr);
        residualSpreadKw = Math.max(0.15, Math.min(2.0, 0.92 * residualSpreadKw + 0.08 * absErr * 1.4));

        // Update diurnal profile with gentle exponential smoothing
        double alphaDiurnal = 0.08;
        diurnalLoadKw[hour] = Math.max(0.25, (1.0 - alphaDiurnal) * diurnalLoadKw[hour] + alphaDiurnal * actual);

        // SGD update on harmonic + thermal residual weights with L2 regularization
        double[] features = extractFeatures(hour, snapshot.ambientTempC());
        double lr = 0.03;
        double l2 = 0.01;
        for (int i = 0; i < FEATURE_COUNT; i++) {
            double grad = -error * features[i] + l2 * residualWeights[i];
            residualWeights[i] = Math.max(-2.5, Math.min(2.5, residualWeights[i] - lr * grad));
        }

        samplesLearned++;
    }

    public synchronized ForecastHorizon forecastNext24Hours(
            int startHourOfDay,
            WeatherCondition weather,
            EnergyTariff tariff
    ) {
        List<HourlyForecast> list = new ArrayList<>(24);
        double totalLoad = 0.0;
        double totalSolar = 0.0;

        for (int offset = 0; offset < 24; offset++) {
            int hour = Math.floorMod(startHourOfDay + offset, 24);
            double ambientTemp = estimateHourlyTempC(hour, weather);
            double predLoad = predictSingleLoadKw(hour, ambientTemp);
            double uncertainty = residualSpreadKw * (1.0 + 0.025 * offset);
            double lower = Math.max(0.2, predLoad - uncertainty);
            double upper = predLoad + uncertainty;
            double predSolar = predictSolarKw(hour, weather);

            totalLoad += predLoad;
            totalSolar += predSolar;

            list.add(new HourlyForecast(
                    offset,
                    hour,
                    predLoad,
                    lower,
                    upper,
                    predSolar,
                    tariff.importRateForHour(hour),
                    tariff.carbonIntensityGramsPerKwh(hour),
                    tariff.periodForHour(hour)
            ));
        }

        return new ForecastHorizon(list, totalLoad, totalSolar, maeEwmaKw, samplesLearned);
    }

    public synchronized double predictSingleLoadKw(int hourOfDay, double ambientTempC) {
        int hour = Math.floorMod(hourOfDay, 24);
        double base = diurnalLoadKw[hour];
        double[] x = extractFeatures(hour, ambientTempC);
        double residual = 0.0;
        for (int i = 0; i < FEATURE_COUNT; i++) {
            residual += residualWeights[i] * x[i];
        }
        return Math.max(0.25, base + 0.35 * residual);
    }

    public double predictSolarKw(int hourOfDay, WeatherCondition weather) {
        int hour = Math.floorMod(hourOfDay, 24);
        if (hour < 6 || hour > 19) {
            return 0.0;
        }
        // Smooth bell irradiance curve peaking at 13:00
        double x = (hour - 13.0) / 3.4;
        double clearSkyFactor = Math.exp(-0.5 * x * x);
        if (clearSkyFactor < 0.04) {
            return 0.0;
        }
        return Math.max(0.0, solarPeakCapacityKw * clearSkyFactor * weather.solarMultiplier());
    }

    public static double estimateHourlyTempC(int hourOfDay, WeatherCondition weather) {
        int hour = Math.floorMod(hourOfDay, 24);
        // Diurnal temperature swings ~4.5C around weather baseline, peaking around 15:00
        double phase = 2.0 * Math.PI * (hour - 15.0) / 24.0;
        return weather.baseAmbientTempC() + 4.5 * Math.cos(phase);
    }

    private static double[] extractFeatures(int hourOfDay, double ambientTempC) {
        double angle1 = 2.0 * Math.PI * hourOfDay / 24.0;
        double angle2 = 4.0 * Math.PI * hourOfDay / 24.0;
        double coolingDegree = Math.max(0.0, ambientTempC - 24.0) / 10.0;
        double heatingDegree = Math.max(0.0, 18.0 - ambientTempC) / 10.0;
        return new double[]{
                1.0,
                Math.sin(angle1),
                Math.cos(angle1),
                Math.sin(angle2),
                Math.cos(angle2),
                coolingDegree,
                heatingDegree
        };
    }

    public synchronized double getModelMaeKw() {
        return maeEwmaKw;
    }

    public synchronized long getSamplesLearned() {
        return samplesLearned;
    }
}
