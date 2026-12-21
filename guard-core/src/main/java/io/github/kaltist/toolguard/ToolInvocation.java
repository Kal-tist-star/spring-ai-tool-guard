package io.github.kaltist.toolguard;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/**
 * Everything a policy may look at for one tool call. {@code argumentsJson} is the raw
 * argument string produced by the model and is treated as untrusted input.
 */
public record ToolInvocation(
        String toolName,
        String argumentsJson,
        String inputSchema,
        GuardContext context,
        Map<String, Object> toolContext) {

    public ToolInvocation {
        if (toolName == null) {
            toolName = "";
        }
        if (argumentsJson == null || argumentsJson.isBlank()) {
            argumentsJson = "{}";
        }
        if (inputSchema == null) {
            inputSchema = "";
        }
        if (context == null) {
            context = GuardContext.anonymous();
        }
        toolContext = toolContext == null
                ? Map.of()
                : Collections.unmodifiableMap(new HashMap<>(toolContext));
    }
}
