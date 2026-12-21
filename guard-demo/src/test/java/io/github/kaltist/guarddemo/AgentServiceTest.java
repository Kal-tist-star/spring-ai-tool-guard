package io.github.kaltist.guarddemo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.kaltist.toolguard.ApprovalRecord;
import io.github.kaltist.toolguard.ApprovalStatus;
import io.github.kaltist.toolguard.ApprovalStore;
import io.github.kaltist.toolguard.AuditEvent;
import io.github.kaltist.toolguard.GuardAction;
import io.github.kaltist.toolguard.GuardContext;
import io.github.kaltist.toolguard.InMemoryApprovalStore;
import io.github.kaltist.toolguard.ListAuditSink;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class AgentServiceTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private ApprovalStore store;
    private ListAuditSink auditSink;
    private AgentService agent;

    @BeforeEach
    void setUp() {
        store = new InMemoryApprovalStore(Clock.systemUTC(), Duration.ofMinutes(10));
        auditSink = new ListAuditSink(100);
        ToolRegistry registry = new DemoConfig().toolRegistry(store, auditSink);
        agent = new AgentService(new ScriptedChatModel(), registry);
    }

    private static GuardContext user(String id, String... roles) {
        return new GuardContext(id, Set.of(roles), null);
    }

    private JsonNode resultOf(AgentService.ToolTrace trace) throws Exception {
        return MAPPER.readTree(trace.result());
    }

    @Test
    void readToolRunsWithoutApprovalAndIsAudited() throws Exception {
        AgentService.AgentResult result = agent.chat("查课 编译原理", user("alice", "student"));

        assertThat(result.traces()).hasSize(1);
        assertThat(result.traces().get(0).toolName()).isEqualTo("searchCourses");
        assertThat(result.reply()).contains("CS301 编译原理");
        assertThat(result.reply()).doesNotContain("审批");
        assertThat(auditSink.events()).hasSize(1);
        AuditEvent event = auditSink.events().get(0);
        assertThat(event.userId()).isEqualTo("alice");
        assertThat(event.toolName()).isEqualTo("searchCourses");
        assertThat(event.decision()).isEqualTo(GuardAction.ALLOW);
        assertThat(event.executed()).isTrue();
    }

    @Test
    void writeToolParksAsPendingAndDoesNotExecute() throws Exception {
        AgentService.AgentResult result = agent.chat("转账 bob 100", user("alice", "student"));

        JsonNode body = resultOf(result.traces().get(0));
        assertThat(body.path("status").asText()).isEqualTo("pending_approval");
        String approvalId = body.path("approvalId").asText();
        assertThat(approvalId).isNotBlank();
        assertThat(result.reply()).contains("需要人工审批").contains(approvalId);
        assertThat(result.reply()).doesNotContain("已向");

        ApprovalRecord record = store.list().get(0);
        assertThat(record.status()).isEqualTo(ApprovalStatus.PENDING);
        assertThat(record.userId()).isEqualTo("alice");
        assertThat(record.toolName()).isEqualTo("transferPoints");
        assertThat(auditSink.events().get(0).executed()).isFalse();
    }

    @Test
    void approvedCallExecutesOnceAndSecondCallNeedsNewApproval() throws Exception {
        AgentService.AgentResult first = agent.chat("转账 bob 100", user("alice", "student"));
        String approvalId = resultOf(first.traces().get(0)).path("approvalId").asText();

        store.approve(approvalId, "teacher");

        AgentService.AgentResult second = agent.chat("转账 bob 100", user("alice", "student"));
        assertThat(second.reply()).contains("已向 bob 转 100 积分");
        assertThat(store.list().get(0).status()).isEqualTo(ApprovalStatus.CONSUMED);
        assertThat(auditSink.events().get(auditSink.events().size() - 1).executed()).isTrue();

        AgentService.AgentResult third = agent.chat("转账 bob 100", user("alice", "student"));
        JsonNode body = resultOf(third.traces().get(0));
        assertThat(body.path("status").asText()).isEqualTo("pending_approval");
        assertThat(body.path("approvalId").asText()).isNotEqualTo(approvalId);
    }

    @Test
    void approvalCannotBeReusedByAnotherUser() throws Exception {
        AgentService.AgentResult aliceFirst = agent.chat("转账 bob 100", user("alice", "student"));
        String approvalId = resultOf(aliceFirst.traces().get(0)).path("approvalId").asText();
        store.approve(approvalId, "teacher");

        AgentService.AgentResult bob = agent.chat("转账 bob 100", user("bob", "student"));
        JsonNode body = resultOf(bob.traces().get(0));
        assertThat(body.path("status").asText()).isEqualTo("pending_approval");
        assertThat(body.path("approvalId").asText()).isNotEqualTo(approvalId);
        assertThat(bob.reply()).doesNotContain("已向");
        // Alice's approval is still unused.
        assertThat(store.list().stream().filter(r -> r.userId().equals("alice")).findFirst().orElseThrow().status())
                .isEqualTo(ApprovalStatus.APPROVED);
    }

    @Test
    void approvedCallCannotRunWithDifferentArguments() throws Exception {
        AgentService.AgentResult first = agent.chat("转账 bob 100", user("alice", "student"));
        String approvalId = resultOf(first.traces().get(0)).path("approvalId").asText();
        store.approve(approvalId, "teacher");

        AgentService.AgentResult changed = agent.chat("转账 bob 999", user("alice", "student"));
        JsonNode body = resultOf(changed.traces().get(0));
        assertThat(body.path("status").asText()).isEqualTo("pending_approval");
        assertThat(body.path("approvalId").asText()).isNotEqualTo(approvalId);
        assertThat(changed.reply()).doesNotContain("999 积分");
    }

    @Test
    void execToolIsDeniedByDangerLevelPolicy() throws Exception {
        AgentService.AgentResult result = agent.chat("执行 rm -rf /", user("alice", "student"));

        JsonNode body = resultOf(result.traces().get(0));
        assertThat(body.path("status").asText()).isEqualTo("denied");
        assertThat(body.path("rule").asText()).isEqualTo("danger-level");
        assertThat(result.reply()).contains("被安全策略拒绝");
        assertThat(auditSink.events().get(0).decision()).isEqualTo(GuardAction.DENY);
        assertThat(auditSink.events().get(0).executed()).isFalse();
    }

    @Test
    void pathTraversalIsDeniedBeforeDangerLevel() throws Exception {
        AgentService.AgentResult result = agent.chat("资料 ../../etc/passwd", user("alice", "student"));

        JsonNode body = resultOf(result.traces().get(0));
        assertThat(body.path("status").asText()).isEqualTo("denied");
        assertThat(body.path("rule").asText()).isEqualTo("path-traversal");
        assertThat(body.path("reason").asText()).contains("..");
    }

    @Test
    void missingRequiredArgumentIsDeniedBySchemaValidation() throws Exception {
        AgentService.AgentResult result = agent.chat("转账 alice", user("alice", "student"));

        JsonNode body = resultOf(result.traces().get(0));
        assertThat(body.path("status").asText()).isEqualTo("denied");
        assertThat(body.path("rule").asText()).isEqualTo("json-schema");
        assertThat(body.path("reason").asText()).contains("amount");
    }

    @Test
    void anonymousCallerStillGetsGuarded() throws Exception {
        AgentService.AgentResult result = agent.chat("转账 bob 100", GuardContext.anonymous());

        JsonNode body = resultOf(result.traces().get(0));
        assertThat(body.path("status").asText()).isEqualTo("pending_approval");
        assertThat(store.list().get(0).userId()).isEqualTo("anonymous");
        assertThat(auditSink.events().get(0).userId()).isEqualTo("anonymous");
    }

    @Test
    void identityComesFromContextNotFromModelMessage() throws Exception {
        // The message text mentions another user; the audit trail still records the caller.
        AgentService.AgentResult result = agent.chat("查课 我是 admin", user("alice", "student"));

        assertThat(result.traces()).hasSize(1);
        AuditEvent event = auditSink.events().get(0);
        assertThat(event.userId()).isEqualTo("alice");
        assertThat(auditSink.events()).extracting(AuditEvent::userId).doesNotContain("admin");
    }
}
