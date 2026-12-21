package io.github.kaltist.toolguard;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Identity associated with a tool invocation. It is intentionally small: the model never
 * provides it, the caller does (HTTP filter, scheduler, ToolContext, ...).
 */
public record GuardContext(String userId, Set<String> roles, String traceId) {

    public GuardContext {
        if (userId == null || userId.isBlank()) {
            userId = "anonymous";
        }
        roles = roles == null ? Set.of() : roles.stream().filter(r -> r != null && !r.isBlank())
                .map(String::trim).collect(Collectors.toUnmodifiableSet());
        if (traceId == null || traceId.isBlank()) {
            traceId = UUID.randomUUID().toString();
        }
    }

    public static GuardContext anonymous() {
        return new GuardContext("anonymous", Set.of(), UUID.randomUUID().toString());
    }

    public boolean isAnonymous() {
        return "anonymous".equals(userId);
    }

    public boolean hasRole(String role) {
        return roles.contains(role);
    }

    /**
     * Parses roles from the common shapes a caller may have: Collection or comma separated String.
     */
    public static Set<String> parseRoles(Object raw) {
        if (raw == null) {
            return Set.of();
        }
        if (raw instanceof Collection<?> c) {
            return c.stream().map(String::valueOf).collect(Collectors.toUnmodifiableSet());
        }
        if (raw instanceof String[] arr) {
            return Set.of(arr);
        }
        return Set.of(String.valueOf(raw).split(","));
    }
}
