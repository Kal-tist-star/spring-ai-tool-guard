package io.github.kaltist.toolguard;

/**
 * A single rule that inspects one invocation and returns a decision.
 * Implementations must be side-effect free and thread-safe.
 */
@FunctionalInterface
public interface ToolGuardPolicy {

    GuardDecision evaluate(ToolInvocation invocation);
}
