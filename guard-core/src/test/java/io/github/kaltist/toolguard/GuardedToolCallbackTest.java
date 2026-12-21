package io.github.kaltist.toolguard;

import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ToolContext;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class GuardedToolCallbackTest {

    private final ListAuditSink audit = new ListAuditSink();
    private final InMemoryApprovalStore approvals = new InMemoryApprovalStore();

    private GuardedToolCallback guard(FakeToolCallback delegate, ToolGuardPolicy policy) {
        return new GuardedToolCallback(delegate, policy, approvals, audit, ToolGuardOptions.defaults());
    }

    private static ToolContext toolContext(String userId, String roles) {
        return new ToolContext(Map.of("userId", userId, "roles", roles, "traceId", "trace-1"));
    }

    private static GuardedToolCallback allowed(FakeToolCallback delegate, ListAuditSink audit) {
        return new GuardedToolCallback(delegate, inv -> GuardDecision.allow("test"), new InMemoryApprovalStore(),
                audit, ToolGuardOptions.defaults());
    }

    @Test
    void allowedCallRunsDelegateAndIsAudited() {
        FakeToolCallback delegate = new FakeToolCallback("getWeather", "{\"type\":\"object\"}",
                (input, ctx) -> "sunny");
        GuardedToolCallback guarded = allowed(delegate, audit);

        String result = guarded.call("{}", toolContext("alice", "user"));

        assertThat(result).isEqualTo("sunny");
        assertThat(delegate.callCount()).isEqualTo(1);
        assertThat(audit.events()).hasSize(1);
        AuditEvent event = audit.events().get(0);
        assertThat(event.decision()).isEqualTo(GuardAction.ALLOW);
        assertThat(event.executed()).isTrue();
        assertThat(event.userId()).isEqualTo("alice");
        assertThat(event.toolName()).isEqualTo("getWeather");
        assertThat(event.traceId()).isEqualTo("trace-1");
    }

    @Test
    void argumentsAreForwardedUnchanged() {
        FakeToolCallback delegate = new FakeToolCallback("echo");
        GuardedToolCallback guarded = allowed(delegate, audit);
        String args = "{\"text\":\"你好\",\"n\":3}";
        guarded.call(args, toolContext("alice", "user"));
        assertThat(delegate.receivedArguments()).containsExactly(args);
    }

    @Test
    void deniedCallNeverRunsDelegateAndReturnsEnvelope() {
        FakeToolCallback delegate = new FakeToolCallback("writeFile");
        GuardedToolCallback guarded = guard(delegate, inv -> GuardDecision.deny("manual", "not allowed"));

        String result = guarded.call("{}", toolContext("alice", "user"));

        assertThat(result).contains("\"status\":\"denied\"").contains("\"rule\":\"manual\"").contains("not allowed");
        assertThat(delegate.callCount()).isZero();
        assertThat(audit.events()).hasSize(1);
        assertThat(audit.events().get(0).executed()).isFalse();
        assertThat(audit.events().get(0).decision()).isEqualTo(GuardAction.DENY);
    }

    @Test
    void writeCallWaitsForApprovalAndRunsOnceAfterApproval() {
        FakeToolCallback delegate = new FakeToolCallback("refund");
        GuardedToolCallback guarded = guard(delegate,
                new DangerLevelPolicy(Map.of("refund", DangerLevel.WRITE)));
        ToolContext ctx = toolContext("alice", "user");

        String first = guarded.call("{\"orderId\":42}", ctx);
        String second = guarded.call("{\"orderId\":42}", ctx);

        String approvalId = extractApprovalId(first);
        assertThat(first).contains("\"status\":\"pending_approval\"").contains("\"rule\":\"danger-level\"");
        assertThat(second).contains(approvalId);
        assertThat(delegate.callCount()).isZero();
        assertThat(approvals.list()).hasSize(1);

        approvals.approve(approvalId, "admin");
        String executed = guarded.call("{\"orderId\":42}", ctx);

        assertThat(executed).startsWith("ok:");
        assertThat(delegate.callCount()).isEqualTo(1);
        AuditEvent last = audit.events().get(audit.events().size() - 1);
        assertThat(last.executed()).isTrue();
        assertThat(last.approvalId()).isEqualTo(approvalId);
        assertThat(last.decision()).isEqualTo(GuardAction.REQUIRE_APPROVAL);
    }

    @Test
    void approvalIsSingleUseAndReplayRequiresFreshApproval() {
        FakeToolCallback delegate = new FakeToolCallback("refund");
        GuardedToolCallback guarded = guard(delegate, new DangerLevelPolicy(Map.of("refund", DangerLevel.WRITE)));
        ToolContext ctx = toolContext("alice", "user");

        String approvalId = extractApprovalId(guarded.call("{\"orderId\":42}", ctx));
        approvals.approve(approvalId, "admin");
        guarded.call("{\"orderId\":42}", ctx);

        String replay = guarded.call("{\"orderId\":42}", ctx);

        assertThat(replay).contains("\"status\":\"pending_approval\"");
        assertThat(extractApprovalId(replay)).isNotEqualTo(approvalId);
        assertThat(delegate.callCount()).isEqualTo(1);
    }

    @Test
    void approvalDoesNotTransferToDifferentArguments() {
        FakeToolCallback delegate = new FakeToolCallback("refund");
        GuardedToolCallback guarded = guard(delegate, new DangerLevelPolicy(Map.of("refund", DangerLevel.WRITE)));
        ToolContext ctx = toolContext("alice", "user");

        String approvalId = extractApprovalId(guarded.call("{\"orderId\":42}", ctx));
        approvals.approve(approvalId, "admin");

        String other = guarded.call("{\"orderId\":43}", ctx);

        assertThat(other).contains("\"status\":\"pending_approval\"");
        assertThat(extractApprovalId(other)).isNotEqualTo(approvalId);
        assertThat(delegate.callCount()).isZero();
    }

    @Test
    void approvalDoesNotTransferToAnotherUser() {
        FakeToolCallback delegate = new FakeToolCallback("refund");
        GuardedToolCallback guarded = guard(delegate, new DangerLevelPolicy(Map.of("refund", DangerLevel.WRITE)));

        String approvalId = extractApprovalId(guarded.call("{\"orderId\":42}", toolContext("alice", "user")));
        approvals.approve(approvalId, "admin");

        String bob = guarded.call("{\"orderId\":42}", toolContext("bob", "user"));

        assertThat(bob).contains("\"status\":\"pending_approval\"");
        assertThat(delegate.callCount()).isZero();
    }

    @Test
    void rejectedApprovalLeadsToANewPendingRequest() {
        FakeToolCallback delegate = new FakeToolCallback("refund");
        GuardedToolCallback guarded = guard(delegate, new DangerLevelPolicy(Map.of("refund", DangerLevel.WRITE)));
        ToolContext ctx = toolContext("alice", "user");

        String firstId = extractApprovalId(guarded.call("{\"orderId\":42}", ctx));
        approvals.reject(firstId, "admin");

        String next = guarded.call("{\"orderId\":42}", ctx);

        assertThat(next).contains("\"status\":\"pending_approval\"");
        assertThat(extractApprovalId(next)).isNotEqualTo(firstId);
        assertThat(delegate.callCount()).isZero();
    }

    @Test
    void expiredApprovalIsNotReused() throws Exception {
        FakeToolCallback delegate = new FakeToolCallback("refund");
        ToolGuardOptions options = ToolGuardOptions.builder().approvalTtl(Duration.ofMillis(1)).build();
        GuardedToolCallback guarded = new GuardedToolCallback(delegate,
                new DangerLevelPolicy(Map.of("refund", DangerLevel.WRITE)),
                approvals, audit, options);
        ToolContext ctx = toolContext("alice", "user");

        extractApprovalId(guarded.call("{\"orderId\":42}", ctx));
        Thread.sleep(30);

        String again = guarded.call("{\"orderId\":42}", ctx);
        assertThat(again).contains("\"status\":\"pending_approval\"");
        assertThat(delegate.callCount()).isZero();
    }

    @Test
    void threadContextIsUsedWhenNoToolContextIsPassed() {
        FakeToolCallback delegate = new FakeToolCallback("getWeather");
        GuardedToolCallback guarded = allowed(delegate, audit);

        ToolGuardContext.runWith(new GuardContext("carol", Set.of("admin"), "trace-thread"),
                () -> guarded.call("{}"));

        assertThat(audit.events().get(0).userId()).isEqualTo("carol");
        assertThat(audit.events().get(0).traceId()).isEqualTo("trace-thread");
    }

    @Test
    void toolContextIdentityOverridesThreadContext() {
        FakeToolCallback delegate = new FakeToolCallback("getWeather");
        GuardedToolCallback guarded = allowed(delegate, audit);

        ToolGuardContext.runWith(new GuardContext("carol", Set.of("admin"), "trace-thread"),
                () -> guarded.call("{}", toolContext("dave", "user")));

        assertThat(audit.events().get(0).userId()).isEqualTo("dave");
    }

    @Test
    void anonymousIdentityIsRecordedWhenNothingIsProvided() {
        FakeToolCallback delegate = new FakeToolCallback("getWeather");
        GuardedToolCallback guarded = allowed(delegate, audit);
        guarded.call("{}");
        assertThat(audit.events().get(0).userId()).isEqualTo("anonymous");
    }

    @Test
    void slowToolCallTimesOutWithEnvelope() {
        FakeToolCallback delegate = new FakeToolCallback("slow", "{\"type\":\"object\"}", (input, ctx) -> {
            try {
                Thread.sleep(500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return "late";
        });
        GuardedToolCallback guarded = new GuardedToolCallback(delegate, inv -> GuardDecision.allow("test"),
                approvals, audit, ToolGuardOptions.builder().executionTimeoutMs(50).build());

        String result = guarded.call("{}", toolContext("alice", "user"));

        assertThat(result).contains("\"status\":\"timeout\"");
        AuditEvent event = audit.events().get(0);
        assertThat(event.executed()).isFalse();
        assertThat(event.error()).contains("exceeded 50ms");
    }

    @Test
    void delegateExceptionBecomesErrorEnvelopeAndIsAudited() {
        FakeToolCallback delegate = new FakeToolCallback("explode", "{\"type\":\"object\"}", (input, ctx) -> {
            throw new IllegalStateException("secret internal detail");
        });
        GuardedToolCallback guarded = allowed(delegate, audit);

        String result = guarded.call("{}", toolContext("alice", "user"));

        assertThat(result).contains("\"status\":\"error\"").doesNotContain("secret internal detail");
        AuditEvent event = audit.events().get(0);
        assertThat(event.executed()).isFalse();
        assertThat(event.error()).isEqualTo("IllegalStateException");
    }

    @Test
    void failingPolicyIsDeniedWhenFailClosed() {
        FakeToolCallback delegate = new FakeToolCallback("getWeather");
        GuardedToolCallback guarded = guard(delegate, inv -> {
            throw new RuntimeException("boom");
        });

        String result = guarded.call("{}", toolContext("alice", "user"));

        assertThat(result).contains("\"status\":\"denied\"").contains("policy-error");
        assertThat(delegate.callCount()).isZero();
    }

    @Test
    void failingAuditSinkDoesNotBreakTheCall() {
        FakeToolCallback delegate = new FakeToolCallback("getWeather", "{\"type\":\"object\"}", (input, ctx) -> "sunny");
        AuditSink broken = event -> {
            throw new RuntimeException("disk full");
        };
        GuardedToolCallback guarded = new GuardedToolCallback(delegate, inv -> GuardDecision.allow("test"),
                approvals, broken, ToolGuardOptions.defaults());

        assertThat(guarded.call("{}", toolContext("alice", "user"))).isEqualTo("sunny");
    }

    @Test
    void toolDefinitionIsDelegatedUnchanged() {
        FakeToolCallback delegate = new FakeToolCallback("getWeather");
        GuardedToolCallback guarded = allowed(delegate, audit);
        assertThat(guarded.getToolDefinition()).isSameAs(delegate.getToolDefinition());
        assertThat(guarded.getToolDefinition().name()).isEqualTo("getWeather");
    }

    @Test
    void execToolsAreDeniedByDefaultChain() {
        FakeToolCallback delegate = new FakeToolCallback("runCommand");
        PolicyChain chain = PolicyChain.of(
                new ToolNamePolicy(List.of(), List.of()),
                new DangerLevelPolicy(Map.of("runCommand", DangerLevel.EXEC)));
        GuardedToolCallback guarded = guard(delegate, chain);

        String result = guarded.call("{\"command\":\"rm -rf /\"}", toolContext("alice", "user"));

        assertThat(result).contains("\"status\":\"denied\"");
        assertThat(delegate.callCount()).isZero();
    }

    private static String extractApprovalId(String json) {
        int idx = json.indexOf("\"approvalId\":\"");
        if (idx < 0) {
            throw new AssertionError("no approvalId in " + json);
        }
        int start = idx + "\"approvalId\":\"".length();
        int end = json.indexOf('"', start);
        return json.substring(start, end);
    }

    @SuppressWarnings("unused")
    private static Instant now() {
        return Instant.now();
    }
}
