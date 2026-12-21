package io.github.kaltist.toolguard;

import java.util.Map;

/**
 * Maps every tool to a {@link DangerLevel} and derives the guard action:
 * READ -> ALLOW, WRITE -> REQUIRE_APPROVAL, EXEC -> {@code execAction} (DENY by default).
 */
public final class DangerLevelPolicy implements ToolGuardPolicy {

    private final Map<String, DangerLevel> levels;
    private final DangerLevel defaultLevel;
    private final GuardAction execAction;

    public DangerLevelPolicy(Map<String, DangerLevel> levels) {
        this(levels, DangerLevel.READ, GuardAction.DENY);
    }

    public DangerLevelPolicy(Map<String, DangerLevel> levels, DangerLevel defaultLevel, GuardAction execAction) {
        this.levels = levels == null ? Map.of() : Map.copyOf(levels);
        this.defaultLevel = defaultLevel == null ? DangerLevel.READ : defaultLevel;
        this.execAction = execAction == null ? GuardAction.DENY : execAction;
    }

    @Override
    public GuardDecision evaluate(ToolInvocation invocation) {
        DangerLevel level = levels.getOrDefault(invocation.toolName(), defaultLevel);
        return switch (level) {
            case READ -> GuardDecision.allow("danger-level");
            case WRITE -> GuardDecision.requireApproval("danger-level",
                    "tool '" + invocation.toolName() + "' performs a write operation");
            case EXEC -> switch (execAction) {
                case ALLOW -> GuardDecision.allow("danger-level");
                case REQUIRE_APPROVAL -> GuardDecision.requireApproval("danger-level",
                        "tool '" + invocation.toolName() + "' executes external commands");
                case DENY -> GuardDecision.deny("danger-level",
                        "tool '" + invocation.toolName() + "' executes external commands");
            };
        };
    }
}
