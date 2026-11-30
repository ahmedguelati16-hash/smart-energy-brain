package com.smartenergybrain.storage;

import com.smartenergybrain.domain.TelemetrySnapshot;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Thread-safe bounded ring-buffer time-series store for telemetry history.
 */
public final class TelemetryStore {

    private final int maxCapacity;
    private final Deque<TelemetrySnapshot> ring;

    public TelemetryStore(int maxCapacity) {
        this.maxCapacity = Math.max(24, maxCapacity);
        this.ring = new ArrayDeque<>(this.maxCapacity);
    }

    public synchronized void append(TelemetrySnapshot snapshot) {
        if (ring.size() >= maxCapacity) {
            ring.removeFirst();
        }
        ring.addLast(snapshot);
    }

    public synchronized TelemetrySnapshot latest() {
        return ring.peekLast();
    }

    public synchronized List<TelemetrySnapshot> recent(int count) {
        int n = Math.max(0, Math.min(count, ring.size()));
        List<TelemetrySnapshot> all = new ArrayList<>(ring);
        if (n >= all.size()) {
            return all;
        }
        return all.subList(all.size() - n, all.size());
    }

    public synchronized List<TelemetrySnapshot> all() {
        return new ArrayList<>(ring);
    }

    public synchronized void clear() {
        ring.clear();
    }

    public synchronized int size() {
        return ring.size();
    }
}
