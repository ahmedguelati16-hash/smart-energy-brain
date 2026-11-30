package com.smartenergybrain.domain;

public enum AppliancePriority {
    CRITICAL(4),
    HIGH(3),
    MEDIUM(2),
    LOW(1),
    DEFERRABLE(0);

    private final int weight;

    AppliancePriority(int weight) {
        this.weight = weight;
    }

    public int weight() {
        return weight;
    }
}
