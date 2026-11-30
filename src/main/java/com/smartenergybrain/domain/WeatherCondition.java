package com.smartenergybrain.domain;

public enum WeatherCondition {
    SUNNY(1.0, 23.0),
    PARTLY_CLOUDY(0.68, 21.0),
    OVERCAST(0.32, 18.0),
    HEATWAVE(0.95, 34.0),
    STORM(0.14, 15.0);

    private final double solarMultiplier;
    private final double baseAmbientTempC;

    WeatherCondition(double solarMultiplier, double baseAmbientTempC) {
        this.solarMultiplier = solarMultiplier;
        this.baseAmbientTempC = baseAmbientTempC;
    }

    public double solarMultiplier() {
        return solarMultiplier;
    }

    public double baseAmbientTempC() {
        return baseAmbientTempC;
    }
}
