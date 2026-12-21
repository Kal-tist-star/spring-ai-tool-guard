package io.github.kaltist.guarddemo;

import io.github.kaltist.toolguard.GuardContext;
import jakarta.servlet.http.HttpServletRequest;

import java.util.Set;

/**
 * Demo-only identity resolution from HTTP headers. A real application would build the
 * {@link GuardContext} from its session / JWT / gateway and never trust a user id that the
 * model produces in tool arguments.
 */
final class DemoIdentity {

    private DemoIdentity() {
    }

    static GuardContext from(HttpServletRequest request) {
        String userId = request.getHeader("X-User-Id");
        String rolesHeader = request.getHeader("X-User-Roles");
        String traceId = request.getHeader("X-Trace-Id");
        if (userId == null || userId.isBlank()) {
            return GuardContext.anonymous();
        }
        Set<String> roles = rolesHeader == null ? Set.of()
                : Set.of(rolesHeader.split(","));
        return new GuardContext(userId.trim(), roles, traceId);
    }
}
