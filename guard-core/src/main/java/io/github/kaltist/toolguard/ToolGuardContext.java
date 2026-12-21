package io.github.kaltist.toolguard;

import java.util.function.Supplier;

/**
 * Thread-local carrier for the current caller identity. The {@link GuardedToolCallback}
 * reads it before falling back to the Spring AI {@code ToolContext}.
 *
 * <p>Typical use in a web application:
 * <pre>{@code
 * ToolGuardContext.runWith(new GuardContext(userId, roles, traceId), () -> chatService.chat(message));
 * }</pre>
 */
public final class ToolGuardContext {

    private static final ThreadLocal<GuardContext> HOLDER = new ThreadLocal<>();

    private ToolGuardContext() {
    }

    public static void set(GuardContext context) {
        if (context == null) {
            HOLDER.remove();
        } else {
            HOLDER.set(context);
        }
    }

    /**
     * @return the context bound to this thread, or {@code null} when none was set
     */
    public static GuardContext get() {
        return HOLDER.get();
    }

    public static GuardContext current() {
        GuardContext context = HOLDER.get();
        return context == null ? GuardContext.anonymous() : context;
    }

    public static void clear() {
        HOLDER.remove();
    }

    public static <T> T callWith(GuardContext context, Supplier<T> action) {
        GuardContext previous = HOLDER.get();
        if (context != null) {
            HOLDER.set(context);
        } else {
            HOLDER.remove();
        }
        try {
            return action.get();
        } finally {
            restore(previous);
        }
    }

    public static void runWith(GuardContext context, Runnable action) {
        callWith(context, () -> {
            action.run();
            return null;
        });
    }

    private static void restore(GuardContext previous) {
        if (previous == null) {
            HOLDER.remove();
        } else {
            HOLDER.set(previous);
        }
    }
}
