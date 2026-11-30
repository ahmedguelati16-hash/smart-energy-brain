package com.smartenergybrain.api;

import com.smartenergybrain.ai.EnergyAdvisorAgent;
import com.smartenergybrain.core.JsonCodec;
import com.smartenergybrain.core.SmartEnergyBrainService;
import com.smartenergybrain.domain.ApplianceState;
import com.smartenergybrain.domain.BatteryMode;
import com.smartenergybrain.domain.TelemetrySnapshot;
import com.smartenergybrain.domain.WeatherCondition;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Embedded HTTP REST API & Dashboard server using JDK HttpServer and virtual threads.
 */
public final class ApiServer implements AutoCloseable {

    private final HttpServer server;
    private final ExecutorService executor;
    private final SmartEnergyBrainService brain;
    private volatile boolean autoTickEnabled = true;

    public ApiServer(int port, SmartEnergyBrainService brain) throws IOException {
        this.brain = brain;
        this.server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        this.executor = Executors.newVirtualThreadPerTaskExecutor();
        this.server.setExecutor(executor);
        registerRoutes();
    }

    private void registerRoutes() {
        server.createContext("/api/health", this::handleHealth);
        server.createContext("/api/state", this::handleState);
        server.createContext("/api/history", this::handleHistory);
        server.createContext("/api/forecast", this::handleForecast);
        server.createContext("/api/appliances/", this::handleApplianceControl);
        server.createContext("/api/battery/mode", this::handleBatteryMode);
        server.createContext("/api/recommendations/", this::handleApplyRecommendation);
        server.createContext("/api/simulation/", this::handleSimulation);
        server.createContext("/api/advisor/ask", this::handleAdvisorAsk);
        server.createContext("/", this::handleStatic);
    }

    public void start() {
        server.start();
    }

    public int getPort() {
        return server.getAddress().getPort();
    }

    public boolean isAutoTickEnabled() {
        return autoTickEnabled;
    }

    public void setAutoTickEnabled(boolean autoTickEnabled) {
        this.autoTickEnabled = autoTickEnabled;
    }

    @Override
    public void close() {
        server.stop(0);
        executor.shutdownNow();
    }

    private void handleHealth(HttpExchange ex) throws IOException {
        if (handleCorsPreflight(ex)) return;
        if (!"GET".equalsIgnoreCase(ex.getRequestMethod())) {
            sendError(ex, 405, "Method not allowed");
            return;
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", "UP");
        body.put("service", "Smart Energy Brain");
        body.put("timestamp", Instant.now().toString());
        body.put("autoTickEnabled", autoTickEnabled);
        sendJson(ex, 200, body);
    }

    private void handleState(HttpExchange ex) throws IOException {
        if (handleCorsPreflight(ex)) return;
        if (!"GET".equalsIgnoreCase(ex.getRequestMethod())) {
            sendError(ex, 405, "Method not allowed");
            return;
        }
        Map<String, Object> payload = brain.buildFullStatePayload();
        payload.put("autoTickEnabled", autoTickEnabled);
        sendJson(ex, 200, payload);
    }

    private void handleHistory(HttpExchange ex) throws IOException {
        if (handleCorsPreflight(ex)) return;
        if (!"GET".equalsIgnoreCase(ex.getRequestMethod())) {
            sendError(ex, 405, "Method not allowed");
            return;
        }
        int count = parseQueryInt(ex.getRequestURI().getQuery(), "count", 48);
        List<Map<String, Object>> points = brain.getHistory(count).stream()
                .map(TelemetrySnapshot::toMap)
                .toList();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("count", points.size());
        body.put("history", points);
        sendJson(ex, 200, body);
    }

    private void handleForecast(HttpExchange ex) throws IOException {
        if (handleCorsPreflight(ex)) return;
        if (!"GET".equalsIgnoreCase(ex.getRequestMethod())) {
            sendError(ex, 405, "Method not allowed");
            return;
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("forecast", brain.getLatestForecast().toMap());
        body.put("optimization", brain.getLatestPlan().toMap());
        sendJson(ex, 200, body);
    }

    private void handleApplianceControl(HttpExchange ex) throws IOException {
        if (handleCorsPreflight(ex)) return;
        if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
            sendError(ex, 405, "Method not allowed");
            return;
        }
        String path = ex.getRequestURI().getPath();
        String prefix = "/api/appliances/";
        String suffix = "/control";
        if (!path.startsWith(prefix) || !path.endsWith(suffix)) {
            sendError(ex, 404, "Not found");
            return;
        }
        String id = path.substring(prefix.length(), path.length() - suffix.length());
        try {
            Map<String, Object> req = readJsonBody(ex);
            String stateStr = JsonCodec.asString(req, "state", "ON").toUpperCase();
            ApplianceState targetState = ApplianceState.valueOf(stateStr);
            Integer scheduledHour = req.containsKey("scheduledHour")
                    ? JsonCodec.asInt(req, "scheduledHour", 1)
                    : null;
            boolean ok = brain.controlAppliance(id, targetState, scheduledHour);
            if (!ok) {
                sendError(ex, 400, "Unable to control appliance: " + id);
                return;
            }
            sendJson(ex, 200, brain.buildFullStatePayload());
        } catch (IllegalArgumentException e) {
            sendError(ex, 400, e.getMessage());
        }
    }

    private void handleBatteryMode(HttpExchange ex) throws IOException {
        if (handleCorsPreflight(ex)) return;
        if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
            sendError(ex, 405, "Method not allowed");
            return;
        }
        try {
            Map<String, Object> req = readJsonBody(ex);
            String modeStr = JsonCodec.asString(req, "mode", "SELF_CONSUME").toUpperCase();
            BatteryMode mode = BatteryMode.valueOf(modeStr);
            brain.setBatteryMode(mode);
            sendJson(ex, 200, brain.buildFullStatePayload());
        } catch (IllegalArgumentException e) {
            sendError(ex, 400, e.getMessage());
        }
    }

    private void handleApplyRecommendation(HttpExchange ex) throws IOException {
        if (handleCorsPreflight(ex)) return;
        if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
            sendError(ex, 405, "Method not allowed");
            return;
        }
        String path = ex.getRequestURI().getPath();
        String prefix = "/api/recommendations/";
        String suffix = "/apply";
        if (!path.startsWith(prefix) || !path.endsWith(suffix)) {
            sendError(ex, 404, "Not found");
            return;
        }
        String id = path.substring(prefix.length(), path.length() - suffix.length());
        boolean applied = brain.applyRecommendation(id);
        if (!applied) {
            sendError(ex, 404, "Recommendation not found or cannot be applied: " + id);
            return;
        }
        Map<String, Object> res = brain.buildFullStatePayload();
        res.put("appliedRecommendationId", id);
        sendJson(ex, 200, res);
    }

    private void handleSimulation(HttpExchange ex) throws IOException {
        if (handleCorsPreflight(ex)) return;
        if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
            sendError(ex, 405, "Method not allowed");
            return;
        }
        String path = ex.getRequestURI().getPath();
        try {
            Map<String, Object> req = readJsonBody(ex);
            switch (path) {
                case "/api/simulation/tick" -> {
                    int mins = JsonCodec.asInt(req, "minutes", 15);
                    brain.tick(mins);
                }
                case "/api/simulation/fast-forward" -> {
                    int hours = Math.min(48, Math.max(1, JsonCodec.asInt(req, "hours", 6)));
                    int step = Math.max(15, JsonCodec.asInt(req, "stepMinutes", 60));
                    brain.fastForwardHours(hours, step);
                }
                case "/api/simulation/config" -> {
                    WeatherCondition weather = req.containsKey("weather")
                            ? WeatherCondition.valueOf(JsonCodec.asString(req, "weather", "SUNNY").toUpperCase())
                            : null;
                    Boolean criticalPeak = req.containsKey("criticalPeak")
                            ? JsonCodec.asBoolean(req, "criticalPeak", false)
                            : null;
                    Boolean autopilot = req.containsKey("autopilot")
                            ? JsonCodec.asBoolean(req, "autopilot", false)
                            : null;
                    Double targetTemp = req.containsKey("targetTempC")
                            ? JsonCodec.asDouble(req, "targetTempC", 22.0)
                            : null;
                    if (req.containsKey("autoTickEnabled")) {
                        this.autoTickEnabled = JsonCodec.asBoolean(req, "autoTickEnabled", true);
                    }
                    brain.configureSimulation(weather, criticalPeak, autopilot, targetTemp);
                }
                case "/api/simulation/demo-spike" -> brain.triggerPeakAnomalyDemo();
                case "/api/simulation/reset" -> {
                    WeatherCondition weather = req.containsKey("weather")
                            ? WeatherCondition.valueOf(JsonCodec.asString(req, "weather", "PARTLY_CLOUDY").toUpperCase())
                            : WeatherCondition.PARTLY_CLOUDY;
                    int startHour = JsonCodec.asInt(req, "startHour", 18);
                    brain.resetSimulation(weather, startHour);
                }
                default -> {
                    sendError(ex, 404, "Unknown simulation endpoint");
                    return;
                }
            }
            Map<String, Object> payload = brain.buildFullStatePayload();
            payload.put("autoTickEnabled", autoTickEnabled);
            sendJson(ex, 200, payload);
        } catch (IllegalArgumentException e) {
            sendError(ex, 400, e.getMessage());
        }
    }

    private void handleAdvisorAsk(HttpExchange ex) throws IOException {
        if (handleCorsPreflight(ex)) return;
        if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
            sendError(ex, 405, "Method not allowed");
            return;
        }
        try {
            Map<String, Object> req = readJsonBody(ex);
            String question = JsonCodec.asString(req, "question", "");
            EnergyAdvisorAgent.AdvisorResponse resp = brain.askAdvisor(question);
            sendJson(ex, 200, resp.toMap());
        } catch (IllegalArgumentException e) {
            sendError(ex, 400, e.getMessage());
        }
    }

    private void handleStatic(HttpExchange ex) throws IOException {
        if (!"GET".equalsIgnoreCase(ex.getRequestMethod())) {
            sendError(ex, 405, "Method not allowed");
            return;
        }
        String rawPath = ex.getRequestURI().getPath();
        if (rawPath == null || rawPath.equals("/") || rawPath.isBlank()) {
            rawPath = "/index.html";
        }
        if (rawPath.contains("..")) {
            sendError(ex, 403, "Forbidden");
            return;
        }
        String resourcePath = "/web" + rawPath;
        byte[] content = loadResourceBytes(resourcePath);
        if (content == null) {
            sendError(ex, 404, "Resource not found: " + rawPath);
            return;
        }
        Headers headers = ex.getResponseHeaders();
        headers.set("Content-Type", contentTypeFor(rawPath));
        headers.set("Cache-Control", "no-cache");
        ex.sendResponseHeaders(200, content.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(content);
        }
    }

    private byte[] loadResourceBytes(String resourcePath) throws IOException {
        try (InputStream is = ApiServer.class.getResourceAsStream(resourcePath)) {
            if (is != null) {
                return is.readAllBytes();
            }
        }
        return null;
    }

    private static String contentTypeFor(String path) {
        if (path.endsWith(".html")) return "text/html; charset=utf-8";
        if (path.endsWith(".css")) return "text/css; charset=utf-8";
        if (path.endsWith(".js")) return "application/javascript; charset=utf-8";
        if (path.endsWith(".json")) return "application/json; charset=utf-8";
        if (path.endsWith(".svg")) return "image/svg+xml";
        return "application/octet-stream";
    }

    private Map<String, Object> readJsonBody(HttpExchange ex) throws IOException {
        byte[] raw = ex.getRequestBody().readAllBytes();
        if (raw.length == 0) {
            return Map.of();
        }
        String body = new String(raw, StandardCharsets.UTF_8).trim();
        if (body.isEmpty()) {
            return Map.of();
        }
        return JsonCodec.parseObject(body);
    }

    private boolean handleCorsPreflight(HttpExchange ex) throws IOException {
        Headers h = ex.getResponseHeaders();
        h.set("Access-Control-Allow-Origin", "*");
        h.set("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
        h.set("Access-Control-Allow-Headers", "Content-Type");
        if ("OPTIONS".equalsIgnoreCase(ex.getRequestMethod())) {
            ex.sendResponseHeaders(204, -1);
            ex.close();
            return true;
        }
        return false;
    }

    private void sendJson(HttpExchange ex, int status, Object payload) throws IOException {
        byte[] bytes = JsonCodec.stringify(payload).getBytes(StandardCharsets.UTF_8);
        Headers h = ex.getResponseHeaders();
        h.set("Content-Type", "application/json; charset=utf-8");
        h.set("Cache-Control", "no-cache");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    private void sendError(HttpExchange ex, int status, String message) throws IOException {
        Map<String, Object> err = new LinkedHashMap<>();
        err.put("error", message);
        err.put("status", status);
        sendJson(ex, status, err);
    }

    private static int parseQueryInt(String query, String key, int defaultValue) {
        if (query == null || query.isBlank()) return defaultValue;
        for (String pair : query.split("&")) {
            String[] kv = pair.split("=", 2);
            if (kv.length == 2 && kv[0].equals(key)) {
                try {
                    return Integer.parseInt(kv[1]);
                } catch (NumberFormatException ignored) {
                    return defaultValue;
                }
            }
        }
        return defaultValue;
    }
}
