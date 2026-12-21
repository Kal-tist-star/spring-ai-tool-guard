package io.github.kaltist.toolguard;

/**
 * Destination for audit events (log, database, message queue, ...).
 */
@FunctionalInterface
public interface AuditSink {

    void record(AuditEvent event);

    default void record(ToolInvocation invocation, GuardDecision decision, String approvalId,
                        boolean executed, long durationMs, String error) {
        record(AuditEvent.of(invocation, decision, approvalId, executed, durationMs, error));
    }
}
