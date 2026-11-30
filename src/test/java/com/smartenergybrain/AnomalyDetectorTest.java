package com.smartenergybrain;

import com.smartenergybrain.ai.AnomalyDetector;
import com.smartenergybrain.ai.DemandForecaster;
import com.smartenergybrain.domain.*;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static com.smartenergybrain.Assertions.*;

public final class AnomalyDetectorTest {

    public static void runAll() {
        testDetectsLoadSpikeAfterBaseline();
        testDetectsOvernightPhantomLoad();
    }

    private static void testDetectsLoadSpikeAfterBaseline() {
        DemandForecaster forecaster = new DemandForecaster();
        AnomalyDetector detector = new AnomalyDetector();

        for (int i = 0; i < 8; i++) {
            TelemetrySnapshot normal = new TelemetrySnapshot(
                    Instant.now().plusSeconds(i * 60L), 14, 0, 4.0, 1.5 + (i % 2) * 0.1,
                    0.0, 70.0, 0.0, 0.22, TariffPeriod.MID_PEAK, 310.0, 0.0, 0.0,
                    22.0, 22.0, WeatherCondition.SUNNY, Map.of()
            );
            List<AnomalyAlert> alerts = detector.analyze(normal, forecaster, List.of());
            assertTrue(alerts.isEmpty(), "Normal baseline should not raise alerts");
        }

        TelemetrySnapshot spike = new TelemetrySnapshot(
                Instant.now().plusSeconds(600), 14, 15, 4.0, 8.9,
                0.0, 70.0, 4.9, 0.22, TariffPeriod.MID_PEAK, 310.0, 0.27, 380.0,
                22.0, 22.0, WeatherCondition.SUNNY, Map.of()
        );
        List<AnomalyAlert> spikeAlerts = detector.analyze(spike, forecaster, List.of());
        assertTrue(spikeAlerts.stream().anyMatch(a -> "LOAD_SPIKE".equals(a.category())),
                "Expected LOAD_SPIKE anomaly to be detected");
    }

    private static void testDetectsOvernightPhantomLoad() {
        DemandForecaster forecaster = new DemandForecaster();
        AnomalyDetector detector = new AnomalyDetector();

        Appliance baseload = new Appliance("always-on", "Baseload", ApplianceCategory.BASELOAD,
                AppliancePriority.CRITICAL, 2.0, 1.9, ApplianceState.ON, false, false, -1, 0, 0);

        TelemetrySnapshot night = new TelemetrySnapshot(
                Instant.now(), 2, 30, 0.0, 1.9,
                0.0, 60.0, 1.9, 0.11, TariffPeriod.OFF_PEAK, 230.0, 0.05, 110.0,
                16.0, 21.0, WeatherCondition.PARTLY_CLOUDY, Map.of("always-on", 1.9)
        );
        List<AnomalyAlert> alerts = detector.analyze(night, forecaster, List.of(baseload));
        assertTrue(alerts.stream().anyMatch(a -> "PHANTOM_LOAD".equals(a.category())),
                "Expected PHANTOM_LOAD anomaly during 02:30 overnight");
    }
}
