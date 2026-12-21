package io.github.kaltist.toolguard;

/**
 * Result of evaluating policies: what to do and which rule fired.
 */
public record GuardDecision(GuardAction action, String rule, String reason) {

    public GuardDecision {
        if (action == null) {
            action = GuardAction.DENY;
        }
        if (rule == null || rule.isBlank()) {
            rule = "unknown";
        }
        if (reason == null) {
            reason = "";
        }
    }

    public static GuardDecision allow(String rule) {
        return new GuardDecision(GuardAction.ALLOW, rule, "allowed");
    }

    public static GuardDecision deny(String rule, String reason) {
        return new GuardDecision(GuardAction.DENY, rule, reason);
    }

    public static GuardDecision requireApproval(String rule, String reason) {
        return new GuardDecision(GuardAction.REQUIRE_APPROVAL, rule, reason);
    }

    public boolean isAllowed() {
        return action == GuardAction.ALLOW;
    }
}
