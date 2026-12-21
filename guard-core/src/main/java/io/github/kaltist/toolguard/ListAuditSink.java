package io.github.kaltist.toolguard;

import java.util.ArrayList;
import java.util.List;

/**
 * Bounded in-memory audit sink, handy for demos and tests.
 */
public final class ListAuditSink implements AuditSink {

    private final int capacity;
    private final List<AuditEvent> events = new ArrayList<>();

    public ListAuditSink() {
        this(1000);
    }

    public ListAuditSink(int capacity) {
        this.capacity = Math.max(1, capacity);
    }

    @Override
    public synchronized void record(AuditEvent event) {
        events.add(event);
        if (events.size() > capacity) {
            events.remove(0);
        }
    }

    public synchronized List<AuditEvent> events() {
        return List.copyOf(events);
    }
}
