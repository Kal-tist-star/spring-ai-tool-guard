package io.github.kaltist.toolguard;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * A deliberately small JSON Schema validator covering the subset Spring AI emits for
 * {@code @Tool} methods: type, required, properties, additionalProperties, enum,
 * pattern, length / range bounds, items and array bounds. It has no external validation
 * dependency so the guard stays lightweight and easy to audit.
 */
public final class MiniJsonSchemaValidator {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /**
     * @return a list of human-readable validation errors; empty when valid
     */
    public List<String> validate(String schemaJson, String instanceJson) {
        List<String> errors = new ArrayList<>();
        try {
            JsonNode schema = (schemaJson == null || schemaJson.isBlank())
                    ? MAPPER.createObjectNode()
                    : MAPPER.readTree(schemaJson);
            JsonNode instance = (instanceJson == null || instanceJson.isBlank())
                    ? MAPPER.createObjectNode()
                    : MAPPER.readTree(instanceJson);
            validateNode(schema, instance, "$", errors);
        } catch (Exception e) {
            errors.add("$: invalid JSON arguments (" + e.getMessage() + ")");
        }
        return errors;
    }

    private void validateNode(JsonNode schema, JsonNode instance, String path, List<String> errors) {
        if (schema == null || schema.isMissingNode() || !schema.isObject()) {
            return;
        }
        // A schema may explicitly allow null even when it declares a type.
        if (instance == null || instance.isNull()) {
            boolean nullable = schema.path("nullable").asBoolean(false)
                    || (schema.has("type") && schema.get("type").isArray()
                        && containsText(schema.get("type"), "null"));
            boolean typeNull = "null".equals(schema.path("type").asText(""));
            if (!nullable && !typeNull && (schema.has("type") || schema.has("enum"))) {
                errors.add(path + ": null is not allowed");
            }
            return;
        }

        String type = schema.has("type") && schema.get("type").isTextual() ? schema.get("type").asText() : null;
        if (type == null && schema.has("type") && schema.get("type").isArray()) {
            List<String> allowedTypes = new ArrayList<>();
            schema.get("type").forEach(n -> allowedTypes.add(n.asText()));
            boolean matched = allowedTypes.stream().anyMatch(t -> matchesType(t, instance));
            if (!matched) {
                errors.add(path + ": expected one of " + allowedTypes + " but got " + describe(instance));
                return;
            }
        } else if (type != null && !matchesType(type, instance)) {
            errors.add(path + ": expected " + type + " but got " + describe(instance));
            return;
        }

        if (schema.has("enum")) {
            boolean matched = false;
            for (JsonNode candidate : schema.get("enum")) {
                if (candidate.equals(instance)) {
                    matched = true;
                    break;
                }
            }
            if (!matched) {
                errors.add(path + ": value " + instance + " is not one of " + schema.get("enum"));
            }
        }

        if (instance.isTextual()) {
            String text = instance.asText();
            if (schema.has("minLength") && text.length() < schema.get("minLength").asInt()) {
                errors.add(path + ": length " + text.length() + " < minLength " + schema.get("minLength").asInt());
            }
            if (schema.has("maxLength") && text.length() > schema.get("maxLength").asInt()) {
                errors.add(path + ": length " + text.length() + " > maxLength " + schema.get("maxLength").asInt());
            }
            if (schema.has("pattern")) {
                String regex = schema.get("pattern").asText();
                try {
                    if (!Pattern.compile(regex).matcher(text).matches()) {
                        errors.add(path + ": value does not match pattern " + regex);
                    }
                } catch (PatternSyntaxException e) {
                    errors.add(path + ": schema has an invalid pattern " + regex);
                }
            }
        }

        if (instance.isNumber()) {
            double value = instance.asDouble();
            if (schema.has("minimum") && value < schema.get("minimum").asDouble()) {
                errors.add(path + ": " + value + " < minimum " + schema.get("minimum").asDouble());
            }
            if (schema.has("maximum") && value > schema.get("maximum").asDouble()) {
                errors.add(path + ": " + value + " > maximum " + schema.get("maximum").asDouble());
            }
        }

        if (instance.isObject()) {
            if (schema.has("required") && schema.get("required").isArray()) {
                for (JsonNode required : schema.get("required")) {
                    String field = required.asText();
                    if (!instance.has(field) || instance.get(field).isNull()) {
                        errors.add(path + ": missing required field '" + field + "'");
                    }
                }
            }
            JsonNode properties = schema.get("properties");
            boolean additionalAllowed = !schema.has("additionalProperties")
                    || schema.get("additionalProperties").asBoolean(true);
            var fields = instance.fields();
            while (fields.hasNext()) {
                var entry = fields.next();
                String field = entry.getKey();
                JsonNode propertySchema = properties == null ? null : properties.get(field);
                if (propertySchema == null) {
                    if (!additionalAllowed) {
                        errors.add(path + ": unexpected field '" + field + "'");
                    }
                    continue;
                }
                validateNode(propertySchema, entry.getValue(), path + "." + field, errors);
            }
        }

        if (instance.isArray()) {
            if (schema.has("minItems") && instance.size() < schema.get("minItems").asInt()) {
                errors.add(path + ": " + instance.size() + " items < minItems " + schema.get("minItems").asInt());
            }
            if (schema.has("maxItems") && instance.size() > schema.get("maxItems").asInt()) {
                errors.add(path + ": " + instance.size() + " items > maxItems " + schema.get("maxItems").asInt());
            }
            JsonNode itemSchema = schema.get("items");
            if (itemSchema != null && itemSchema.isObject()) {
                for (int i = 0; i < instance.size(); i++) {
                    validateNode(itemSchema, instance.get(i), path + "[" + i + "]", errors);
                }
            }
        }
    }

    private static boolean containsText(JsonNode array, String text) {
        for (JsonNode node : array) {
            if (text.equals(node.asText())) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesType(String type, JsonNode instance) {
        return switch (type) {
            case "object" -> instance.isObject();
            case "array" -> instance.isArray();
            case "string" -> instance.isTextual();
            case "number" -> instance.isNumber();
            case "integer" -> instance.isIntegralNumber()
                    || (instance.isNumber() && instance.asDouble() == Math.rint(instance.asDouble()));
            case "boolean" -> instance.isBoolean();
            case "null" -> instance.isNull();
            default -> true;
        };
    }

    private static String describe(JsonNode instance) {
        return instance.getNodeType().name().toLowerCase();
    }
}
