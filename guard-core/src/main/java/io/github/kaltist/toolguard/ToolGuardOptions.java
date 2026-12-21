package io.github.kaltist.toolguard;

/**
 * Configuration for a {@link GuardedToolCallback}.
 */
public final class ToolGuardOptions {

    private final long executionTimeoutMs;
    private final java.time.Duration approvalTtl;
    private final boolean failClosed;

    private ToolGuardOptions(Builder builder) {
        this.executionTimeoutMs = builder.executionTimeoutMs;
        this.approvalTtl = builder.approvalTtl;
        this.failClosed = builder.failClosed;
    }

    public static Builder builder() {
        return new Builder();
    }

    public static ToolGuardOptions defaults() {
        return builder().build();
    }

    public long executionTimeoutMs() {
        return executionTimeoutMs;
    }

    public java.time.Duration approvalTtl() {
        return approvalTtl;
    }

    public boolean failClosed() {
        return failClosed;
    }

    public static final class Builder {
        private long executionTimeoutMs = 30_000;
        private java.time.Duration approvalTtl = java.time.Duration.ofMinutes(10);
        private boolean failClosed = true;

        public Builder executionTimeoutMs(long value) {
            if (value <= 0) {
                throw new IllegalArgumentException("executionTimeoutMs must be positive");
            }
            this.executionTimeoutMs = value;
            return this;
        }

        public Builder approvalTtl(java.time.Duration value) {
            this.approvalTtl = value;
            return this;
        }

        public Builder failClosed(boolean value) {
            this.failClosed = value;
            return this;
        }

        public ToolGuardOptions build() {
            return new ToolGuardOptions(this);
        }
    }
}
