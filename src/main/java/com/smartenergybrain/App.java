package com.smartenergybrain;

import com.smartenergybrain.api.ApiServer;
import com.smartenergybrain.core.EventBus;
import com.smartenergybrain.core.SmartEnergyBrainService;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Smart Energy Brain application bootstrapper.
 * Launches the Home Digital Twin, AI engines, background telemetry ticker, and HTTP Dashboard Server.
 */
public final class App {

    public static void main(String[] args) throws Exception {
        int port = 8085;
        boolean autoTick = true;

        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--port", "-p" -> {
                    if (i + 1 < args.length) {
                        port = Integer.parseInt(args[++i]);
                    }
                }
                case "--no-auto-tick" -> autoTick = false;
                default -> {
                    // ignore unknown args
                }
            }
        }

        EventBus eventBus = new EventBus();
        SmartEnergyBrainService brain = new SmartEnergyBrainService(42L, eventBus);
        ApiServer server = new ApiServer(port, brain);
        server.setAutoTickEnabled(autoTick);

        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "seb-telemetry-ticker");
            t.setDaemon(true);
            return t;
        });

        server.start();
        int boundPort = server.getPort();

        scheduler.scheduleAtFixedRate(() -> {
            try {
                if (server.isAutoTickEnabled()) {
                    brain.tick(15);
                }
            } catch (Exception e) {
                System.err.println("[tick-error] " + e.getMessage());
            }
        }, 5, 5, TimeUnit.SECONDS);

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            System.out.println("\nShutting down Smart Energy Brain...");
            scheduler.shutdownNow();
            server.close();
            eventBus.close();
        }));

        System.out.println("============================================================");
        System.out.println("  Smart Energy Brain — Intelligent Home Energy OS");
        System.out.println("  Dashboard : http://127.0.0.1:" + boundPort + "/");
        System.out.println("  Health    : http://127.0.0.1:" + boundPort + "/api/health");
        System.out.println("  Press Ctrl+C to stop.");
        System.out.println("============================================================");

        // Keep main thread alive while server runs
        Thread.currentThread().join();
    }
}
