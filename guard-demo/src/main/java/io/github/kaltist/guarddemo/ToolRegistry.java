package io.github.kaltist.guarddemo;

import org.springframework.ai.tool.ToolCallback;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Name -> guarded tool callback registry.
 */
public class ToolRegistry {

    private final Map<String, ToolCallback> callbacks;

    public ToolRegistry(List<ToolCallback> callbacks) {
        this.callbacks = new java.util.LinkedHashMap<>();
        for (ToolCallback callback : callbacks) {
            this.callbacks.put(callback.getToolDefinition().name(), callback);
        }
    }

    public Optional<ToolCallback> find(String name) {
        return Optional.ofNullable(callbacks.get(name));
    }

    public List<String> names() {
        return List.copyOf(callbacks.keySet());
    }
}
