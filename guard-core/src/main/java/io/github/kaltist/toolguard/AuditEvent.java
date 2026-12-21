package io.github.kaltist.toolguard;

import java.time.Instant;
import java.util.UUID;

/**
 * Immutable audit trail entry for one tool invocation.
 */
public record AuditEvent(
        String id,
        Instant timestamp,
        String traceId,
        String userId,
        String toolName,
        String argumentsDigest,
        String argumentsJson,
        GuardAction decision,
        String rule,
        String reason,
        String approvalId,
        boolean executed,
        long durationMs,
        String error) {

    public static AuditEvent of(ToolInvocation invocation, GuardDecision decision, String approvalId,
                                boolean executed, long durationMs, String error) {
        return new AuditEvent(
                UUID.randomUUID().toString(),
                Instant.now(),
                invocation.context().traceId(),
                invocation.context().userId(),
                invocation.toolName(),
                ToolGuards.digest(invocation.argumentsJson()),
                invocation.argumentsJson(),
                decision.action(),
                decision.rule(),
                decision.reason(),
                approvalId,
                executed,
                durationMs,
                error);
    }
}
