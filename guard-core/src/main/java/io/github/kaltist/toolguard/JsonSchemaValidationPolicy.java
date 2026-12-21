package io.github.kaltist.toolguard;

import java.util.List;

/**
 * Validates the model produced arguments against the tool's own JSON Schema before the
 * tool is allowed to run. Malformed or unexpected arguments are denied outright.
 */
public final class JsonSchemaValidationPolicy implements ToolGuardPolicy {

    private final MiniJsonSchemaValidator validator;

    public JsonSchemaValidationPolicy() {
        this(new MiniJsonSchemaValidator());
    }

    public JsonSchemaValidationPolicy(MiniJsonSchemaValidator validator) {
        this.validator = validator;
    }

    @Override
    public GuardDecision evaluate(ToolInvocation invocation) {
        List<String> errors = validator.validate(invocation.inputSchema(), invocation.argumentsJson());
        if (errors.isEmpty()) {
            return GuardDecision.allow("json-schema");
        }
        return GuardDecision.deny("json-schema", String.join("; ", errors));
    }
}
