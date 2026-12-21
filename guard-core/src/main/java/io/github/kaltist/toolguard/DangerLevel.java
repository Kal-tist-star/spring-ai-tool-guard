package io.github.kaltist.toolguard;

/**
 * Coarse classification of what a tool does, used to pick the default guard action.
 */
public enum DangerLevel {
    /** Read-only lookup. Safe to auto-approve. */
    READ,
    /** Changes state (writes a file, refunds an order, ...). Needs human approval. */
    WRITE,
    /** Runs a command / executes code. Denied unless explicitly configured otherwise. */
    EXEC
}
