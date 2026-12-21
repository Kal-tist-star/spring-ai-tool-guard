package io.github.kaltist.toolguard;

import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;

/**
 * Minimal ToolCallback for unit tests. Records every invocation it receives.
 */
final class FakeToolCallback implements ToolCallback {

    private final ToolDefinition definition;
    private final AtomicInteger calls = new AtomicInteger();
    private final List<String> receivedArguments = new CopyOnWriteArrayList<>();
    private final BiFunction<String, ToolContext, String> behavior;

    FakeToolCallback(String name, String inputSchema, BiFunction<String, ToolContext, String> behavior) {
        this.definition = ToolDefinition.builder().name(name).description("fake " + name).inputSchema(inputSchema).build();
        this.behavior = behavior;
    }

    FakeToolCallback(String name) {
        this(name, "{\"type\":\"object\"}", (input, ctx) -> "ok:" + input);
    }

    @Override
    public ToolDefinition getToolDefinition() {
        return definition;
    }

    @Override
    public String call(String toolInput) {
        return call(toolInput, null);
    }

    @Override
    public String call(String toolInput, ToolContext toolContext) {
        calls.incrementAndGet();
        receivedArguments.add(toolInput);
        return behavior.apply(toolInput, toolContext);
    }

    int callCount() {
        return calls.get();
    }

    List<String> receivedArguments() {
        return receivedArguments;
    }
}
