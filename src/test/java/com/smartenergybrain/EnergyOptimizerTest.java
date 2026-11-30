package com.smartenergybrain;

import com.smartenergybrain.ai.DemandForecaster;
import com.smartenergybrain.ai.EnergyOptimizer;
import com.smartenergybrain.domain.*;

import java.util.List;

import static com.smartenergybrain.Assertions.*;

public final class EnergyOptimizerTest {

    public static void runAll() {
        testMpcSavesMoneyAndRespectsReserve();
        testDeferrableEvScheduledInCheapWindow();
    }

    private static void testMpcSavesMoneyAndRespectsReserve() {
        DemandForecaster forecaster = new DemandForecaster();
        EnergyTariff tariff = EnergyTariff.standardResidentialTou();
        DemandForecaster.ForecastHorizon forecast = forecaster.forecastNext24Hours(0, WeatherCondition.SUNNY, tariff);

        BatteryStorage battery = new BatteryStorage(
                13.5, 8.0, 5.0, 5.0, 15.0, 0.92, BatteryMode.HOLD, 0.0
        );

        List<Appliance> appliances = List.of(
                new Appliance("hvac", "Heat Pump HVAC", ApplianceCategory.HVAC, AppliancePriority.HIGH,
                        3.4, 2.1, ApplianceState.ON, true, false, -1, 0.0, 0.0),
                new Appliance("ev-charger", "EV Charger", ApplianceCategory.EV_CHARGER, AppliancePriority.DEFERRABLE,
                        7.2, 7.2, ApplianceState.ON, true, true, 18, 28.0, 0.0)
        );

        EnergyOptimizer optimizer = new EnergyOptimizer();
        EnergyOptimizer.OptimizationPlan plan = optimizer.optimize(forecast, battery, tariff, appliances, 18, 22.5);

        assertEquals(24, plan.schedule().size(), "Schedule must have 24 steps");
        assertTrue(plan.optimized24hCostUsd() < plan.baseline24hCostUsd(),
                "MPC optimized cost must beat baseline no-battery cost");
        assertTrue(plan.estimated24hSavingsUsd() > 0.5, "Expected meaningful daily savings");

        for (EnergyOptimizer.ScheduledHourStep step : plan.schedule()) {
            assertTrue(step.plannedSocPercent() >= battery.minReservePercent() - 0.1,
                    "Planned battery SoC must never violate reserve floor");
        }
        assertFalse(plan.recommendations().isEmpty(), "Should emit recommendations when EV is running during ON_PEAK");
    }

    private static void testDeferrableEvScheduledInCheapWindow() {
        DemandForecaster forecaster = new DemandForecaster();
        EnergyTariff tariff = EnergyTariff.standardResidentialTou();
        DemandForecaster.ForecastHorizon forecast = forecaster.forecastNext24Hours(0, WeatherCondition.OVERCAST, tariff);

        BatteryStorage battery = new BatteryStorage(
                13.5, 6.0, 5.0, 5.0, 15.0, 0.92, BatteryMode.SELF_CONSUME, 0.0
        );
        Appliance ev = new Appliance("ev-charger", "EV Charger", ApplianceCategory.EV_CHARGER,
                AppliancePriority.DEFERRABLE, 7.2, 0.0, ApplianceState.SCHEDULED, true, true, 18, 21.0, 0.0);

        EnergyOptimizer optimizer = new EnergyOptimizer();
        EnergyOptimizer.OptimizationPlan plan = optimizer.optimize(forecast, battery, tariff, List.of(ev), 17, 22.0);

        int chosenStart = plan.optimalApplianceStartHours().get("ev-charger");
        assertEquals(TariffPeriod.OFF_PEAK, tariff.periodForHour(chosenStart),
                "Under overcast skies, EV should be scheduled during OFF_PEAK hours");
    }
}
