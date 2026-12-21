package io.github.kaltist.toolguard;

/**
 * Decision of the policy chain for a single tool invocation.
 */
public enum GuardAction {
    ALLOW,
    DENY,
    REQUIRE_APPROVAL
}
