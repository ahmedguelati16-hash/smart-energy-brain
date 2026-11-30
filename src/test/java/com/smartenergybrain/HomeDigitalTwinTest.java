package com.smartenergybrain;

import com.smartenergybrain.domain.*;
import com.smartenergybrain.simulation.HomeDigitalTwin;

import static com.smartenergybrain.Assertions.*;

public final class HomeDigitalTwinTest {

    public static void runAll() {
        testSimulationMaintainsEnergyAndSocBounds();
        testControlActionUpdatesState();
    }

    private static void testSimulationMaintainsEnergyAndSocBounds() {
        HomeDigitalTwin twin = new HomeDigitalTwin(123L);
        twin.reset(WeatherCondition.SUNNY, 0, 0);

        for (int i = 0; i < 95; i++) {
            TelemetrySnapshot snap = twin.step(15);
            assertTrue(snap.solarGenerationKw() >= 0.0, "Solar >= 0");
            assertTrue(snap.totalLoadKw() >= 0.2, "Total load >= baseload");
            assertTrue(snap.batterySocPercent() >= twin.getBattery().minReservePercent() - 0.1,
                    "Battery SoC >= reserve");
            assertTrue(snap.batterySocPercent() <= 100.01, "Battery SoC <= 100%");
        }
        assertTrue(twin.getTotalSolarGeneratedKwh() > 25.0, "Full sunny day should produce >25 kWh solar energy");
    }

    private static void testControlActionUpdatesState() {
        HomeDigitalTwin twin = new HomeDigitalTwin(7L);
        boolean ok = twin.applyControlAction(new ControlAction.SetApplianceState("hvac", ApplianceState.ECO, "test"));
        assertTrue(ok, "HVAC control should succeed");
        Appliance hvac = twin.getAppliances().stream().filter(a -> a.id().equals("hvac")).findFirst().orElseThrow();
        assertEquals(ApplianceState.ECO, hvac.state(), "HVAC state should be ECO");

        boolean nonControllable = twin.applyControlAction(
                new ControlAction.SetApplianceState("kitchen-fridge", ApplianceState.OFF, "test"));
        assertFalse(nonControllable, "Critical baseload fridge must refuse manual OFF");
    }
}
