package com.smartenergybrain.domain;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Strongly typed control actions produced by the AI optimizer or manual user overrides.
 */
public sealed interface ControlAction permits
        ControlAction.SetApplianceState,
        ControlAction.ShiftApplianceSchedule,
        ControlAction.SetBatteryMode {

    Map<String, Object> toMap();

    record SetApplianceState(String applianceId, ApplianceState targetState, String reason) implements ControlAction {
        @Override
        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("type", "SET_APPLIANCE_STATE");
            m.put("applianceId", applianceId);
            m.put("targetState", targetState.name());
            m.put("reason", reason);
            return m;
        }
    }

    record ShiftApplianceSchedule(String applianceId, int newStartHour, String reason) implements ControlAction {
        @Override
        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("type", "SHIFT_APPLIANCE_SCHEDULE");
            m.put("applianceId", applianceId);
            m.put("newStartHour", newStartHour);
            m.put("reason", reason);
            return m;
        }
    }

    record SetBatteryMode(BatteryMode targetMode, String reason) implements ControlAction {
        @Override
        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("type", "SET_BATTERY_MODE");
            m.put("targetMode", targetMode.name());
            m.put("reason", reason);
            return m;
        }
    }
}
