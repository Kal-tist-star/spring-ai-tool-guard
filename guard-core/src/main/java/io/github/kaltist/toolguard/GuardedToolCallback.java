package io.github.kaltist.toolguard;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.tool.metadata.ToolMetadata;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Decorates a Spring AI {@link ToolCallback} with the guard pipeline:
 * identity resolution -> policy chain -> approval -> timed execution -> audit.
 *
 * <p>The model only sees a small JSON envelope (allowed, denied, pending_approval,
 * rejected, timeout, error) and never learns internal failure details.
 */
public final class GuardedToolCallback implements ToolCallback {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final ToolCallback delegate;
    private final ToolGuardPolicy policyChain;
    private final ApprovalStore approvalStore;
    private final AuditSink auditSink;
    private final ToolGuardOptions options;

    public GuardedToolCallback(ToolCallback delegate, ToolGuardPolicy policyChain,
                               ApprovalStore approvalStore, AuditSink auditSink,
                               ToolGuardOptions options) {
        this.delegate = delegate;
        this.policyChain = policyChain;
        this.approvalStore = approvalStore;
        this.auditSink = auditSink;
        this.options = options == null ? ToolGuardOptions.defaults() : options;
    }

    @Override
    public ToolDefinition getToolDefinition() {
        return delegate.getToolDefinition();
    }

    @Override
    public ToolMetadata getToolMetadata() {
        return delegate.getToolMetadata();
    }

    @Override
    public String call(String toolInput) {
        return call(toolInput, null);
    }

    @Override
    public String call(String toolInput, ToolContext toolContext) {
        ToolInvocation invocation = buildInvocation(toolInput, toolContext);
        long started = System.nanoTime();
        GuardDecision decision;
        try {
            decision = policyChain.evaluate(invocation);
        } catch (RuntimeException e) {
            decision = options.failClosed()
                    ? GuardDecision.deny("policy-error", "policy evaluation failed: " + e.getClass().getSimpleName())
                    : GuardDecision.allow("policy-error");
        }

        if (decision.action() == GuardAction.DENY) {
            audit(invocation, decision, null, false, started, null);
            return envelope("denied", Map.of("rule", decision.rule(), "reason", decision.reason()));
        }

        if (decision.action() == GuardAction.REQUIRE_APPROVAL) {
            return handleApproval(invocation, decision, started);
        }

        return execute(invocation, decision, null, started);
    }

    private String handleApproval(ToolInvocation invocation, GuardDecision decision, long started) {
        Optional<ApprovalRecord> reusable = approvalStore.findReusable(invocation);
        if (reusable.isPresent()) {
            ApprovalRecord record = reusable.get();
            if (record.status() == ApprovalStatus.PENDING) {
                audit(invocation, decision, record.id(), false, started, null);
                return pendingEnvelope(record);
            }
            if (record.status() == ApprovalStatus.APPROVED) {
                Optional<ApprovalRecord> consumed = approvalStore.consume(record.id());
                if (consumed.isPresent()) {
                    return execute(invocation, decision, record.id(), started);
                }
                // Lost the race to another caller: report as pending, not as executed.
                audit(invocation, decision, record.id(), false, started, null);
                return pendingEnvelope(record);
            }
        }

        Instant now = Instant.now();
        ApprovalRecord pending = ApprovalRecord.pending(invocation, decision.reason(), decision.rule(),
                now, now.plus(options.approvalTtl()));
        ApprovalRecord stored = approvalStore.request(pending);
        audit(invocation, decision, stored.id(), false, started, null);
        return pendingEnvelope(stored);
    }

    private String execute(ToolInvocation invocation, GuardDecision decision, String approvalId, long started) {
        try {
            String result = invokeDelegate(invocation.argumentsJson());
            audit(invocation, decision, approvalId, true, started, null);
            return result == null ? "" : result;
        } catch (TimeoutException e) {
            audit(invocation, decision, approvalId, false, started,
                    "exceeded " + options.executionTimeoutMs() + "ms");
            return envelope("timeout",
                    Map.of("message", "tool execution exceeded " + options.executionTimeoutMs() + "ms"));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            audit(invocation, decision, approvalId, false, started, "interrupted");
            return envelope("error", Map.of("message", "tool execution interrupted"));
        } catch (ToolExecutionException e) {
            audit(invocation, decision, approvalId, false, started,
                    e.getCause() == null ? e.getMessage() : e.getCause().getClass().getSimpleName());
            return envelope("error", Map.of("message", "tool execution failed"));
        }
    }

    private String invokeDelegate(String argumentsJson) throws TimeoutException, InterruptedException {
        if (options.executionTimeoutMs() <= 0) {
            try {
                return delegate.call(argumentsJson);
            } catch (RuntimeException e) {
                throw new ToolExecutionException(e);
            }
        }
        CompletableFuture<String> future = CompletableFuture.supplyAsync(() -> delegate.call(argumentsJson));
        try {
            return future.get(options.executionTimeoutMs(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            throw e;
        } catch (java.util.concurrent.ExecutionException e) {
            throw new ToolExecutionException(e.getCause() == null ? e : e.getCause());
        }
    }

    private static final class ToolExecutionException extends RuntimeException {
        ToolExecutionException(Throwable cause) {
            super(cause);
        }
    }

    private String pendingEnvelope(ApprovalRecord record) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("approvalId", record.id());
        body.put("approvalStatus", record.status().name());
        body.put("rule", record.rule());
        body.put("reason", record.reason());
        body.put("message", "This tool call needs human approval before it can run. "
                + "Do not retry with different arguments; report the pending approval id to the user.");
        return envelope("pending_approval", body);
    }

    private String envelope(String status, Map<String, Object> details) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("guard", "spring-ai-tool-guard");
        body.put("status", status);
        body.putAll(details);
        try {
            return MAPPER.writeValueAsString(body);
        } catch (Exception e) {
            return "{\"guard\":\"spring-ai-tool-guard\",\"status\":\"" + status + "\"}";
        }
    }

    private ToolInvocation buildInvocation(String toolInput, ToolContext toolContext) {
        GuardContext context = resolveContext(toolContext);
        Map<String, Object> ctx = toolContext == null ? Map.of() : toolContext.getContext();
        return new ToolInvocation(delegate.getToolDefinition().name(), toolInput,
                delegate.getToolDefinition().inputSchema(), context, ctx);
    }

    private GuardContext resolveContext(ToolContext toolContext) {
        GuardContext threadContext = ToolGuardContext.get();
        String userId = null;
        Object roles = null;
        String traceId = null;
        if (toolContext != null && toolContext.getContext() != null) {
            Map<String, Object> map = toolContext.getContext();
            Object rawUser = map.get("userId");
            if (rawUser != null) {
                userId = String.valueOf(rawUser);
            }
            roles = map.get("roles");
            Object rawTrace = map.get("traceId");
            if (rawTrace != null) {
                traceId = String.valueOf(rawTrace);
            }
        }
        if (userId == null && threadContext != null) {
            userId = threadContext.userId();
            roles = threadContext.roles();
            if (traceId == null) {
                traceId = threadContext.traceId();
            }
        }
        if (userId == null) {
            return GuardContext.anonymous();
        }
        return new GuardContext(userId, GuardContext.parseRoles(roles), traceId);
    }

    private void audit(ToolInvocation invocation, GuardDecision decision, String approvalId,
                       boolean executed, long startedNanos, String error) {
        long durationMs = (System.nanoTime() - startedNanos) / 1_000_000;
        try {
            auditSink.record(invocation, decision, approvalId, executed, durationMs, error);
        } catch (RuntimeException ignored) {
            // Auditing must never break the tool call.
        }
    }
}
