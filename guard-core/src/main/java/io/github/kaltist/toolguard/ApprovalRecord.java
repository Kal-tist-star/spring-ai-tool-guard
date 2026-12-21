package io.github.kaltist.toolguard;

import java.time.Instant;
import java.util.UUID;

/**
 * One human-in-the-loop approval request. The {@code argumentsDigest} binds the approval
 * to one exact set of arguments, so a previously approved call cannot be replayed with
 * different arguments.
 */
public record ApprovalRecord(
        String id,
        String userId,
        String toolName,
        String argumentsDigest,
        String argumentsJson,
        String reason,
        String rule,
        ApprovalStatus status,
        Instant createdAt,
        Instant decidedAt,
        String decidedBy,
        Instant expiresAt) {

    public static ApprovalRecord pending(ToolInvocation invocation, String reason, String rule, Instant now, Instant expiresAt) {
        return new ApprovalRecord(
                UUID.randomUUID().toString(),
                invocation.context().userId(),
                invocation.toolName(),
                ToolGuards.digest(invocation.argumentsJson()),
                invocation.argumentsJson(),
                reason,
                rule,
                ApprovalStatus.PENDING,
                now,
                null,
                null,
                expiresAt);
    }

    public ApprovalRecord approve(String actor, Instant now) {
        return new ApprovalRecord(id, userId, toolName, argumentsDigest, argumentsJson, reason, rule,
                ApprovalStatus.APPROVED, createdAt, now, actor, expiresAt);
    }

    public ApprovalRecord reject(String actor, Instant now) {
        return new ApprovalRecord(id, userId, toolName, argumentsDigest, argumentsJson, reason, rule,
                ApprovalStatus.REJECTED, createdAt, now, actor, expiresAt);
    }

    public ApprovalRecord consume(Instant now) {
        return new ApprovalRecord(id, userId, toolName, argumentsDigest, argumentsJson, reason, rule,
                ApprovalStatus.CONSUMED, createdAt, decidedAt, decidedBy, expiresAt);
    }

    public ApprovalRecord expire() {
        return new ApprovalRecord(id, userId, toolName, argumentsDigest, argumentsJson, reason, rule,
                ApprovalStatus.EXPIRED, createdAt, decidedAt, decidedBy, expiresAt);
    }

    public boolean isExpiredAt(Instant now) {
        return expiresAt != null && now.isAfter(expiresAt);
    }

    public boolean matches(ToolInvocation invocation) {
        return userId.equals(invocation.context().userId())
                && toolName.equals(invocation.toolName())
                && argumentsDigest.equals(ToolGuards.digest(invocation.argumentsJson()));
    }
}
