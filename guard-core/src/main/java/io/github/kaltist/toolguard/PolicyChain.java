package io.github.kaltist.toolguard;

import java.util.List;

/**
 * Evaluates policies in order and returns the first non-ALLOW decision.
 */
public final class PolicyChain implements ToolGuardPolicy {

    private final List<ToolGuardPolicy> policies;

    private PolicyChain(List<ToolGuardPolicy> policies) {
        this.policies = List.copyOf(policies);
    }

    public static PolicyChain of(ToolGuardPolicy... policies) {
        return new PolicyChain(List.of(policies));
    }

    public static PolicyChain of(List<ToolGuardPolicy> policies) {
        return new PolicyChain(policies);
    }

    public List<ToolGuardPolicy> policies() {
        return policies;
    }

    @Override
    public GuardDecision evaluate(ToolInvocation invocation) {
        for (ToolGuardPolicy policy : policies) {
            GuardDecision decision = policy.evaluate(invocation);
            if (decision != null && decision.action() != GuardAction.ALLOW) {
                return decision;
            }
        }
        return GuardDecision.allow("policy-chain");
    }
}
