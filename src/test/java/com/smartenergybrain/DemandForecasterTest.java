package com.smartenergybrain;

import com.smartenergybrain.ai.DemandForecaster;
import com.smartenergybrain.domain.EnergyTariff;
import com.smartenergybrain.domain.TariffPeriod;
import com.smartenergybrain.domain.TelemetrySnapshot;
import com.smartenergybrain.domain.WeatherCondition;

import java.time.Instant;
import java.util.Map;

import static com.smartenergybrain.Assertions.*;

public final class DemandForecasterTest {

    public static void runAll() {
        test24HourForecastAndSolarDaylight();
        testOnlineLearningAdaptsToHouseholdPattern();
    }

    private static void test24HourForecastAndSolarDaylight() {
        DemandForecaster forecaster = new DemandForecaster();
        forecaster.setSolarPeakCapacityKw(6.0);
        EnergyTariff tariff = EnergyTariff.standardResidentialTou();

        DemandForecaster.ForecastHorizon sunny = forecaster.forecastNext24Hours(0, WeatherCondition.SUNNY, tariff);
        DemandForecaster.ForecastHorizon storm = forecaster.forecastNext24Hours(0, WeatherCondition.STORM, tariff);

        assertEquals(24, sunny.hours().size(), "Forecast must span 24 hours");
        assertClose(0.0, sunny.hours().get(2).predictedSolarKw(), 1e-6, "No solar at 02:00");
        assertTrue(sunny.hours().get(13).predictedSolarKw() > 4.5, "Midday sunny solar should be high");
        assertTrue(sunny.totalPredictedSolarKwh() > storm.totalPredictedSolarKwh() * 3.0,
                "Sunny solar total should significantly exceed storm solar total");

        for (DemandForecaster.HourlyForecast h : sunny.hours()) {
            assertTrue(h.lowerLoadKw() <= h.predictedLoadKw(), "Lower bound <= predicted");
            assertTrue(h.upperLoadKw() >= h.predictedLoadKw(), "Upper bound >= predicted");
        }
    }

    private static void testOnlineLearningAdaptsToHouseholdPattern() {
        DemandForecaster forecaster = new DemandForecaster();
        double before = forecaster.predictSingleLoadKw(19, 22.0);

        for (int i = 0; i < 40; i++) {
            TelemetrySnapshot snap = new TelemetrySnapshot(
                    Instant.now(), 19, 0, 0.0, 6.2, 0.0, 50.0, 6.2,
                    0.42, TariffPeriod.ON_PEAK, 440.0, 2.6, 2700.0,
                    22.0, 22.0, WeatherCondition.PARTLY_CLOUDY, Map.of()
            );
            forecaster.learn(snap);
        }

        double after = forecaster.predictSingleLoadKw(19, 22.0);
        assertTrue(after > before + 0.8, "Online learner should adapt evening forecast upward toward 6.2 kW observations");
        assertEquals(40L, forecaster.getSamplesLearned(), "Sample counter should match");
    }
}
