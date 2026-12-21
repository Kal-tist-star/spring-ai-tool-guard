package io.github.kaltist.guarddemo;

import io.github.kaltist.toolguard.ApprovalStore;
import io.github.kaltist.toolguard.DangerLevel;
import io.github.kaltist.toolguard.DangerLevelPolicy;
import io.github.kaltist.toolguard.GuardAction;
import io.github.kaltist.toolguard.InMemoryApprovalStore;
import io.github.kaltist.toolguard.JsonSchemaValidationPolicy;
import io.github.kaltist.toolguard.ListAuditSink;
import io.github.kaltist.toolguard.PathTraversalPolicy;
import io.github.kaltist.toolguard.PolicyChain;
import io.github.kaltist.toolguard.ToolGuardOptions;
import io.github.kaltist.toolguard.ToolGuards;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * Wires the guard pipeline for the demo tools.
 */
@Configuration
public class DemoConfig {

    @Bean
    public ApprovalStore approvalStore() {
        return new InMemoryApprovalStore(Clock.systemUTC(), Duration.ofMinutes(10));
    }

    @Bean
    public ListAuditSink auditSink() {
        return new ListAuditSink(1000);
    }

    @Bean
    public ChatModel chatModel() {
        return new ScriptedChatModel();
    }

    @Bean
    public ToolRegistry toolRegistry(ApprovalStore approvalStore, ListAuditSink auditSink) {
        PolicyChain policy = PolicyChain.of(
                new JsonSchemaValidationPolicy(),
                new PathTraversalPolicy(),
                new DangerLevelPolicy(Map.of(
                        "searchCourses", DangerLevel.READ,
                        "getCampusWeather", DangerLevel.READ,
                        "readCourseMaterial", DangerLevel.READ,
                        "transferPoints", DangerLevel.WRITE,
                        "cancelCourse", DangerLevel.WRITE,
                        "runMaintenanceCommand", DangerLevel.EXEC
                ), DangerLevel.WRITE, GuardAction.DENY));

        List<ToolCallback> raw = List.of(ToolCallbacks.from(new CampusTools()));
        List<ToolCallback> guarded = ToolGuards.wrapAll(raw, policy, approvalStore, auditSink,
                ToolGuardOptions.defaults());
        return new ToolRegistry(guarded);
    }

    @Bean
    public AgentService agentService(ChatModel chatModel, ToolRegistry toolRegistry) {
        return new AgentService(chatModel, toolRegistry);
    }
}
