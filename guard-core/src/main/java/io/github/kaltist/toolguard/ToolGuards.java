package io.github.kaltist.toolguard;

import org.springframework.ai.tool.ToolCallback;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;

/**
 * Entry points for wrapping tool callbacks and tool objects.
 */
public final class ToolGuards {

    private ToolGuards() {
    }

    public static GuardedToolCallback wrap(ToolCallback delegate, ToolGuardPolicy policyChain,
                                           ApprovalStore approvalStore, AuditSink auditSink) {
        return new GuardedToolCallback(delegate, policyChain, approvalStore, auditSink, ToolGuardOptions.defaults());
    }

    public static List<ToolCallback> wrapAll(List<ToolCallback> delegates, ToolGuardPolicy policyChain,
                                             ApprovalStore approvalStore, AuditSink auditSink) {
        return wrapAll(delegates, policyChain, approvalStore, auditSink, ToolGuardOptions.defaults());
    }

    public static List<ToolCallback> wrapAll(List<ToolCallback> delegates, ToolGuardPolicy policyChain,
                                             ApprovalStore approvalStore, AuditSink auditSink,
                                             ToolGuardOptions options) {
        return delegates.stream()
                .map(delegate -> (ToolCallback) new GuardedToolCallback(delegate, policyChain, approvalStore, auditSink, options))
                .toList();
    }

    /**
     * Stable SHA-256 hex digest of the raw arguments, used to bind an approval to exact arguments.
     */
    public static String digest(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest((text == null ? "" : text).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
