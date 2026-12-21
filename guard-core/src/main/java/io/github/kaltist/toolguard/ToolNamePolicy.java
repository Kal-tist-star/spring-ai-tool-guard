package io.github.kaltist.toolguard;

import java.util.Collection;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Name based allowlist / denylist. An empty allowlist means "no allowlist restriction".
 */
public final class ToolNamePolicy implements ToolGuardPolicy {

    private final Set<String> allowed;
    private final Set<String> denied;

    public ToolNamePolicy(Collection<String> allowed, Collection<String> denied) {
        this.allowed = allowed == null ? Set.of()
                : allowed.stream().filter(n -> n != null && !n.isBlank()).collect(Collectors.toUnmodifiableSet());
        this.denied = denied == null ? Set.of()
                : denied.stream().filter(n -> n != null && !n.isBlank()).collect(Collectors.toUnmodifiableSet());
    }

    @Override
    public GuardDecision evaluate(ToolInvocation invocation) {
        String name = invocation.toolName();
        if (denied.contains(name)) {
            return GuardDecision.deny("tool-name", "tool '" + name + "' is in the denylist");
        }
        if (!allowed.isEmpty() && !allowed.contains(name)) {
            return GuardDecision.deny("tool-name", "tool '" + name + "' is not in the allowlist");
        }
        return GuardDecision.allow("tool-name");
    }
}
