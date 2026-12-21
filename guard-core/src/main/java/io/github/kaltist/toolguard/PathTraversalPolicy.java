package io.github.kaltist.toolguard;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Rejects arguments that look like path traversal or absolute paths for fields whose name
 * suggests a file / path / directory. The check is applied to the raw JSON arguments so it
 * also covers nested objects and arrays.
 */
public final class PathTraversalPolicy implements ToolGuardPolicy {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Pattern PATH_LIKE_FIELD = Pattern.compile("(?i).*(file|path|dir|folder).*");
    private static final Pattern WINDOWS_ABSOLUTE = Pattern.compile("^[A-Za-z]:[\\\\/].*");

    @Override
    public GuardDecision evaluate(ToolInvocation invocation) {
        try {
            JsonNode root = MAPPER.readTree(invocation.argumentsJson());
            List<String> violations = new ArrayList<>();
            inspect(root, "$", violations);
            if (!violations.isEmpty()) {
                return GuardDecision.deny("path-traversal", String.join("; ", violations));
            }
            return GuardDecision.allow("path-traversal");
        } catch (Exception e) {
            return GuardDecision.deny("path-traversal", "unparseable arguments: " + e.getMessage());
        }
    }

    private void inspect(JsonNode node, String fieldName, List<String> violations) {
        if (node == null) {
            return;
        }
        if (node.isObject()) {
            node.fields().forEachRemaining(entry -> inspect(entry.getValue(), entry.getKey(), violations));
        } else if (node.isArray()) {
            for (int i = 0; i < node.size(); i++) {
                inspect(node.get(i), fieldName, violations);
            }
        } else if (node.isTextual() && PATH_LIKE_FIELD.matcher(fieldName).matches()) {
            String value = node.asText();
            if (value.contains("..")) {
                violations.add(fieldName + " contains '..' (" + value + ")");
            } else if (value.indexOf('\0') >= 0) {
                violations.add(fieldName + " contains a NUL byte");
            } else if (value.startsWith("/") || value.startsWith("\\\\")
                    || WINDOWS_ABSOLUTE.matcher(value).matches()) {
                violations.add(fieldName + " must be a relative path (" + value + ")");
            }
        }
    }
}
