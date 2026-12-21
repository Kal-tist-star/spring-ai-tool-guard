package io.github.kaltist.guarddemo;

import io.github.kaltist.toolguard.GuardContext;
import io.github.kaltist.toolguard.ToolGuardContext;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.tool.ToolCallback;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Minimal Spring AI agent loop: call the model, run returned tool calls through the
 * registered (guarded) {@link ToolCallback}s, feed results back, repeat until the model
 * answers without tool calls.
 *
 * <p>The caller identity travels through {@link ToolGuardContext} (a thread-local set by the
 * HTTP layer), never through model-generated tool arguments.
 */
public class AgentService {

    public static final int MAX_STEPS = 6;

    private static final String SYSTEM_PROMPT = """
            You are a campus assistant. Use tools for course search, weather, course materials,
            points transfer, course cancellation and maintenance commands. Never invent tool results.
            When a tool asks for approval, tell the user the approval id instead of retrying with other arguments.
            """;

    private final ChatModel chatModel;
    private final ToolRegistry toolRegistry;

    public AgentService(ChatModel chatModel, ToolRegistry toolRegistry) {
        this.chatModel = chatModel;
        this.toolRegistry = toolRegistry;
    }

    public AgentResult chat(String userMessage, GuardContext context) {
        return ToolGuardContext.callWith(context, () -> runLoop(userMessage));
    }

    private AgentResult runLoop(String userMessage) {
        List<ToolTrace> traces = new ArrayList<>();
        List<Message> history = new ArrayList<>();
        history.add(new SystemMessage(SYSTEM_PROMPT));
        history.add(new UserMessage(userMessage == null ? "" : userMessage));

        for (int step = 0; step < MAX_STEPS; step++) {
            ChatResponse response = chatModel.call(new Prompt(history));
            AssistantMessage output = response.getResult().getOutput();
            List<AssistantMessage.ToolCall> toolCalls = output.getToolCalls();
            if (toolCalls == null || toolCalls.isEmpty()) {
                return new AgentResult(output.getText() == null ? "" : output.getText(), traces);
            }

            history.add(output);
            List<ToolResponseMessage.ToolResponse> toolResponses = new ArrayList<>();
            for (AssistantMessage.ToolCall call : toolCalls) {
                Optional<ToolCallback> callback = toolRegistry.find(call.name());
                String data;
                if (callback.isPresent()) {
                    data = callback.get().call(call.arguments(), null);
                } else {
                    data = "unknown tool: " + call.name();
                }
                traces.add(new ToolTrace(call.name(), call.arguments(), data));
                toolResponses.add(new ToolResponseMessage.ToolResponse(call.id(), call.name(), data));
            }
            history.add(new ToolResponseMessage(toolResponses));
        }
        return new AgentResult("已达到最大步数，停止继续调用工具。", traces);
    }

    /**
     * One tool invocation as seen by the caller: the raw arguments produced by the model and
     * the raw string returned by the guarded callback (plain output or a guard envelope).
     */
    public record ToolTrace(String toolName, String argumentsJson, String result) {
    }

    public record AgentResult(String reply, List<ToolTrace> traces) {
    }
}
