package com.smartenergybrain.core;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * Lightweight thread-safe publish/subscribe event bus backed by Java virtual threads.
 */
public final class EventBus implements AutoCloseable {

    private final Map<Class<?>, List<Consumer<?>>> subscribers = new ConcurrentHashMap<>();
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    public <T> void subscribe(Class<T> eventType, Consumer<T> listener) {
        subscribers.computeIfAbsent(eventType, ignored -> new CopyOnWriteArrayList<>()).add(listener);
    }

    @SuppressWarnings("unchecked")
    public <T> void publish(T event) {
        if (event == null) {
            return;
        }
        List<Consumer<?>> listeners = subscribers.get(event.getClass());
        if (listeners == null || listeners.isEmpty()) {
            return;
        }
        for (Consumer<?> raw : listeners) {
            Consumer<T> listener = (Consumer<T>) raw;
            executor.submit(() -> {
                try {
                    listener.accept(event);
                } catch (RuntimeException ignored) {
                    // Isolate subscriber failures so telemetry pipeline stays resilient.
                }
            });
        }
    }

    @Override
    public void close() {
        executor.shutdownNow();
    }
}
