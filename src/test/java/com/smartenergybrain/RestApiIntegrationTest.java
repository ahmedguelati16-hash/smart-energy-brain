package com.smartenergybrain;

import com.smartenergybrain.api.ApiServer;
import com.smartenergybrain.core.EventBus;
import com.smartenergybrain.core.JsonCodec;
import com.smartenergybrain.core.SmartEnergyBrainService;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;

import static com.smartenergybrain.Assertions.*;

public final class RestApiIntegrationTest {

    public static void runAll() throws Exception {
        try (EventBus bus = new EventBus()) {
            SmartEnergyBrainService brain = new SmartEnergyBrainService(99L, bus);
            try (ApiServer server = new ApiServer(0, brain)) {
                server.setAutoTickEnabled(false);
                server.start();
                String base = "http://127.0.0.1:" + server.getPort();
                HttpClient client = HttpClient.newHttpClient();

                // 1. Health
                HttpResponse<String> health = client.send(
                        HttpRequest.newBuilder(URI.create(base + "/api/health")).GET().build(),
                        HttpResponse.BodyHandlers.ofString()
                );
                assertEquals(200, health.statusCode(), "GET /api/health status");
                Map<String, Object> healthJson = JsonCodec.parseObject(health.body());
                assertEquals("UP", healthJson.get("status"), "Health status UP");

                // 2. State + Forecast + History
                HttpResponse<String> stateRes = client.send(
                        HttpRequest.newBuilder(URI.create(base + "/api/state")).GET().build(),
                        HttpResponse.BodyHandlers.ofString()
                );
                assertEquals(200, stateRes.statusCode(), "GET /api/state status");
                Map<String, Object> stateJson = JsonCodec.parseObject(stateRes.body());
                assertTrue(stateJson.containsKey("battery"), "State includes battery");
                assertTrue(stateJson.containsKey("appliances"), "State includes appliances");

                HttpResponse<String> forecastRes = client.send(
                        HttpRequest.newBuilder(URI.create(base + "/api/forecast")).GET().build(),
                        HttpResponse.BodyHandlers.ofString()
                );
                assertEquals(200, forecastRes.statusCode(), "GET /api/forecast status");
                Map<String, Object> forecastJson = JsonCodec.parseObject(forecastRes.body());
                assertTrue(forecastJson.containsKey("optimization"), "Forecast includes MPC optimization");

                // 3. Control HVAC -> ECO
                HttpResponse<String> ctrlRes = client.send(
                        HttpRequest.newBuilder(URI.create(base + "/api/appliances/hvac/control"))
                                .header("Content-Type", "application/json")
                                .POST(HttpRequest.BodyPublishers.ofString("{\"state\":\"ECO\"}"))
                                .build(),
                        HttpResponse.BodyHandlers.ofString()
                );
                assertEquals(200, ctrlRes.statusCode(), "POST /api/appliances/hvac/control status");

                // 4. Ask Advisor
                HttpResponse<String> advRes = client.send(
                        HttpRequest.newBuilder(URI.create(base + "/api/advisor/ask"))
                                .header("Content-Type", "application/json")
                                .POST(HttpRequest.BodyPublishers.ofString("{\"question\":\"When should I charge my EV?\"}"))
                                .build(),
                        HttpResponse.BodyHandlers.ofString()
                );
                assertEquals(200, advRes.statusCode(), "POST /api/advisor/ask status");
                Map<String, Object> advJson = JsonCodec.parseObject(advRes.body());
                assertEquals("EV_CHARGING", advJson.get("intent"), "Advisor intent routing");
                assertTrue(JsonCodec.asString(advJson, "answer", "").contains("Level 2 EV Charger"),
                        "Advisor response grounded in EV appliance name");

                // 5. Fast-forward simulation
                HttpResponse<String> ffRes = client.send(
                        HttpRequest.newBuilder(URI.create(base + "/api/simulation/fast-forward"))
                                .header("Content-Type", "application/json")
                                .POST(HttpRequest.BodyPublishers.ofString("{\"hours\":4,\"stepMinutes\":60}"))
                                .build(),
                        HttpResponse.BodyHandlers.ofString()
                );
                assertEquals(200, ffRes.statusCode(), "POST /api/simulation/fast-forward status");

                // 6. Static dashboard HTML served cleanly
                HttpResponse<String> uiRes = client.send(
                        HttpRequest.newBuilder(URI.create(base + "/")).GET().build(),
                        HttpResponse.BodyHandlers.ofString()
                );
                assertEquals(200, uiRes.statusCode(), "GET / status");
                assertTrue(uiRes.body().contains("Smart Energy Brain"), "Dashboard HTML contains title");

                // 7. History endpoint
                HttpResponse<String> histRes = client.send(
                        HttpRequest.newBuilder(URI.create(base + "/api/history?count=10")).GET().build(),
                        HttpResponse.BodyHandlers.ofString()
                );
                assertEquals(200, histRes.statusCode(), "GET /api/history status");
                Map<String, Object> histJson = JsonCodec.parseObject(histRes.body());
                assertEquals(10, ((List<?>) histJson.get("history")).size(), "History returns requested 10 points");
            }
        }
    }
}
