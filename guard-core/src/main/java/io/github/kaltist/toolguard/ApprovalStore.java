package io.github.kaltist.toolguard;

import java.util.List;
import java.util.Optional;

/**
 * Storage for pending approvals. Implementations should be thread-safe.
 */
public interface ApprovalStore {

    /**
     * Store a new pending request, or return the existing pending one for the same
     * (userId, toolName, argumentsDigest) so duplicate model calls do not flood the queue.
     */
    ApprovalRecord request(ApprovalRecord record);

    /**
     * Find a pending or approved (not consumed / rejected / expired) request matching this call.
     */
    Optional<ApprovalRecord> findReusable(ToolInvocation invocation);

    /**
     * Atomically transition PENDING -> APPROVED.
     */
    ApprovalRecord approve(String approvalId, String actor);

    /**
     * Atomically transition PENDING -> REJECTED.
     */
    ApprovalRecord reject(String approvalId, String actor);

    /**
     * Atomically transition APPROVED -> CONSUMED. Returns empty when it was already consumed
     * or is not in APPROVED state.
     */
    Optional<ApprovalRecord> consume(String approvalId);

    /**
     * Mark all expired approvals and return the current records (newest first).
     */
    List<ApprovalRecord> list();
}
