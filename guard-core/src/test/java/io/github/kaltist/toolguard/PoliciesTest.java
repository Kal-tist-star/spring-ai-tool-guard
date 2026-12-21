package io.github.kaltist.toolguard;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class PoliciesTest {

    private static ToolInvocation invocation(String tool, String args, String schema) {
        return new ToolInvocation(tool, args, schema, new GuardContext("u1", Set.of("user"), "t1"), Map.of());
    }

    private static ToolInvocation invocation(String tool, String args) {
        return invocation(tool, args, "");
    }

    @Test
    void chainReturnsFirstNonAllowDecision() {
        PolicyChain chain = PolicyChain.of(
                inv -> GuardDecision.allow("p1"),
                inv -> GuardDecision.deny("p2", "nope"),
                inv -> GuardDecision.allow("p3"));
        GuardDecision decision = chain.evaluate(invocation("t", "{}"));
        assertThat(decision.action()).isEqualTo(GuardAction.DENY);
        assertThat(decision.rule()).isEqualTo("p2");
    }

    @Test
    void chainAllowsWhenEveryPolicyAllows() {
        assertThat(PolicyChain.of(inv -> GuardDecision.allow("a"), inv -> GuardDecision.allow("b"))
                .evaluate(invocation("t", "{}")).isAllowed()).isTrue();
    }

    @Test
    void toolNamePolicyEnforcesDenyAndAllowList() {
        ToolNamePolicy policy = new ToolNamePolicy(List.of("readFile", "getWeather"), List.of("runCommand"));
        assertThat(policy.evaluate(invocation("readFile", "{}")).isAllowed()).isTrue();
        assertThat(policy.evaluate(invocation("runCommand", "{}")).action()).isEqualTo(GuardAction.DENY);
        assertThat(policy.evaluate(invocation("dropDatabase", "{}")).action()).isEqualTo(GuardAction.DENY);
    }

    @Test
    void emptyAllowListMeansNoRestriction() {
        ToolNamePolicy policy = new ToolNamePolicy(null, null);
        assertThat(policy.evaluate(invocation("anything", "{}")).isAllowed()).isTrue();
    }

    @Test
    void dangerLevelMapsReadWriteExec() {
        DangerLevelPolicy policy = new DangerLevelPolicy(
                Map.of("getWeather", DangerLevel.READ, "refund", DangerLevel.WRITE, "runCommand", DangerLevel.EXEC));
        assertThat(policy.evaluate(invocation("getWeather", "{}")).action()).isEqualTo(GuardAction.ALLOW);
        assertThat(policy.evaluate(invocation("refund", "{}")).action()).isEqualTo(GuardAction.REQUIRE_APPROVAL);
        assertThat(policy.evaluate(invocation("runCommand", "{}")).action()).isEqualTo(GuardAction.DENY);
        // unknown tool uses default READ
        assertThat(policy.evaluate(invocation("unknown", "{}")).action()).isEqualTo(GuardAction.ALLOW);
    }

    @Test
    void dangerLevelExecCanBeConfiguredToRequireApproval() {
        DangerLevelPolicy policy = new DangerLevelPolicy(
                Map.of("runCommand", DangerLevel.EXEC), DangerLevel.READ, GuardAction.REQUIRE_APPROVAL);
        assertThat(policy.evaluate(invocation("runCommand", "{}")).action()).isEqualTo(GuardAction.REQUIRE_APPROVAL);
    }

    @Test
    void dangerLevelDefaultLevelAppliesToUnknownTools() {
        DangerLevelPolicy policy = new DangerLevelPolicy(Map.of(), DangerLevel.WRITE, GuardAction.DENY);
        assertThat(policy.evaluate(invocation("anything", "{}")).action()).isEqualTo(GuardAction.REQUIRE_APPROVAL);
    }

    @Test
    void pathTraversalDeniesDotDotAndAbsolutePaths() {
        PathTraversalPolicy policy = new PathTraversalPolicy();
        assertThat(policy.evaluate(invocation("writeFile", "{\"fileName\":\"../secret.txt\"}")).action())
                .isEqualTo(GuardAction.DENY);
        assertThat(policy.evaluate(invocation("writeFile", "{\"path\":\"../../etc/passwd\"}")).action())
                .isEqualTo(GuardAction.DENY);
        assertThat(policy.evaluate(invocation("writeFile", "{\"filePath\":\"/etc/passwd\"}")).action())
                .isEqualTo(GuardAction.DENY);
        assertThat(policy.evaluate(invocation("writeFile", "{\"filePath\":\"C:\\\\Windows\\\\win.ini\"}")).action())
                .isEqualTo(GuardAction.DENY);
    }

    @Test
    void pathTraversalAllowsPlainRelativeNames() {
        PathTraversalPolicy policy = new PathTraversalPolicy();
        assertThat(policy.evaluate(invocation("writeFile", "{\"fileName\":\"report-2026.md\"}")).isAllowed()).isTrue();
        assertThat(policy.evaluate(invocation("writeFile", "{\"fileName\":\"notes/2026/plan.md\"}")).isAllowed()).isTrue();
    }

    @Test
    void pathTraversalLooksIntoNestedObjectsAndArrays() {
        PathTraversalPolicy policy = new PathTraversalPolicy();
        String nested = "{\"request\":{\"files\":[{\"fileName\":\"ok.txt\"},{\"directory\":\"../escape\"}]}}";
        GuardDecision decision = policy.evaluate(invocation("batchWrite", nested));
        assertThat(decision.action()).isEqualTo(GuardAction.DENY);
        assertThat(decision.reason()).contains("directory");
    }

    @Test
    void pathTraversalIgnoresFieldsThatAreNotPathLike() {
        PathTraversalPolicy policy = new PathTraversalPolicy();
        assertThat(policy.evaluate(invocation("search", "{\"query\":\"../anything\"}")).isAllowed()).isTrue();
    }

    @Test
    void pathTraversalDeniesUnparseableArguments() {
        PathTraversalPolicy policy = new PathTraversalPolicy();
        assertThat(policy.evaluate(invocation("writeFile", "{not-json")).action()).isEqualTo(GuardAction.DENY);
    }
}
