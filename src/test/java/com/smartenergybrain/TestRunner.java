package com.smartenergybrain;

import java.util.LinkedHashMap;
import java.util.Map;

public final class TestRunner {

    @FunctionalInterface
    interface TestSuite {
        void run() throws Exception;
    }

    public static void main(String[] args) {
        Map<String, TestSuite> suites = new LinkedHashMap<>();
        suites.put("JsonCodecTest", JsonCodecTest::runAll);
        suites.put("DemandForecasterTest", DemandForecasterTest::runAll);
        suites.put("EnergyOptimizerTest", EnergyOptimizerTest::runAll);
        suites.put("AnomalyDetectorTest", AnomalyDetectorTest::runAll);
        suites.put("HomeDigitalTwinTest", HomeDigitalTwinTest::runAll);
        suites.put("RestApiIntegrationTest", RestApiIntegrationTest::runAll);

        int passed = 0;
        int failed = 0;

        for (Map.Entry<String, TestSuite> entry : suites.entrySet()) {
            long t0 = System.nanoTime();
            try {
                entry.getValue().run();
                long ms = (System.nanoTime() - t0) / 1_000_000;
                System.out.printf("  [PASS] %-28s (%d ms)%n", entry.getKey(), ms);
                passed++;
            } catch (Throwable t) {
                long ms = (System.nanoTime() - t0) / 1_000_000;
                System.err.printf("  [FAIL] %-28s (%d ms): %s%n", entry.getKey(), ms, t.getMessage());
                t.printStackTrace(System.err);
                failed++;
            }
        }

        System.out.printf("%nSummary: %d passed, %d failed (total %d suites)%n", passed, failed, suites.size());
        if (failed > 0) {
            System.exit(1);
        }
    }
}
