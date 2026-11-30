package com.smartenergybrain;

import com.smartenergybrain.core.JsonCodec;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.smartenergybrain.Assertions.*;

public final class JsonCodecTest {

    public static void runAll() {
        testRoundTripObjectAndArray();
        testEscapingAndUnicode();
    }

    private static void testRoundTripObjectAndArray() {
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("name", "Smart Energy Brain");
        input.put("active", true);
        input.put("powerKw", 3.45);
        input.put("items", List.of("HVAC", "EV", 42));
        input.put("empty", null);

        String json = JsonCodec.stringify(input);
        Map<String, Object> parsed = JsonCodec.parseObject(json);

        assertEquals("Smart Energy Brain", JsonCodec.asString(parsed, "name", ""), "name mismatch");
        assertTrue(JsonCodec.asBoolean(parsed, "active", false), "active boolean mismatch");
        assertClose(3.45, JsonCodec.asDouble(parsed, "powerKw", 0.0), 1e-6, "powerKw mismatch");
        assertTrue(parsed.get("items") instanceof List<?>, "items should parse as List");
        assertEquals(3, ((List<?>) parsed.get("items")).size(), "items size mismatch");
        assertEquals(null, parsed.get("empty"), "null value mismatch");
    }

    private static void testEscapingAndUnicode() {
        Map<String, Object> input = Map.of("msg", "Line1\n\"Quoted\"\\Slash");
        String json = JsonCodec.stringify(input);
        Map<String, Object> parsed = JsonCodec.parseObject(json);
        assertEquals("Line1\n\"Quoted\"\\Slash", parsed.get("msg"), "escaped string roundtrip mismatch");
    }
}
