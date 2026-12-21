package io.github.kaltist.toolguard;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class MiniJsonSchemaValidatorTest {

    private final MiniJsonSchemaValidator validator = new MiniJsonSchemaValidator();

    private static final String SCHEMA = """
            {
              "type": "object",
              "properties": {
                "fileName": {"type": "string", "minLength": 1, "maxLength": 64, "pattern": "^[A-Za-z0-9._-]+$"},
                "count": {"type": "integer", "minimum": 1, "maximum": 100},
                "mode": {"type": "string", "enum": ["append", "overwrite"]},
                "tags": {"type": "array", "maxItems": 3, "items": {"type": "string"}}
              },
              "required": ["fileName"],
              "additionalProperties": false
            }
            """;

    @Test
    void validObjectPasses() {
        List<String> errors = validator.validate(SCHEMA,
                "{\"fileName\":\"a.txt\",\"count\":5,\"mode\":\"append\",\"tags\":[\"x\",\"y\"]}");
        assertThat(errors).isEmpty();
    }

    @Test
    void missingRequiredFieldIsReported() {
        List<String> errors = validator.validate(SCHEMA, "{\"count\":5}");
        assertThat(errors).anyMatch(e -> e.contains("missing required field 'fileName'"));
    }

    @Test
    void wrongTypeIsReported() {
        List<String> errors = validator.validate(SCHEMA, "{\"fileName\":\"a.txt\",\"count\":\"five\"}");
        assertThat(errors).anyMatch(e -> e.contains("$.count") && e.contains("expected integer"));
    }

    @Test
    void nonIntegerNumberForIntegerFieldIsReported() {
        List<String> errors = validator.validate(SCHEMA, "{\"fileName\":\"a.txt\",\"count\":1.5}");
        assertThat(errors).anyMatch(e -> e.contains("expected integer"));
    }

    @Test
    void enumViolationIsReported() {
        List<String> errors = validator.validate(SCHEMA, "{\"fileName\":\"a.txt\",\"mode\":\"delete\"}");
        assertThat(errors).anyMatch(e -> e.contains("is not one of"));
    }

    @Test
    void patternLengthAndRangeViolationsAreReported() {
        List<String> errors = validator.validate(SCHEMA,
                "{\"fileName\":\"bad name!\",\"count\":999}");
        assertThat(errors).anyMatch(e -> e.contains("does not match pattern"));
        assertThat(errors).anyMatch(e -> e.contains("> maximum"));
    }

    @Test
    void unexpectedFieldIsReportedWhenAdditionalPropertiesFalse() {
        List<String> errors = validator.validate(SCHEMA, "{\"fileName\":\"a.txt\",\"extra\":true}");
        assertThat(errors).anyMatch(e -> e.contains("unexpected field 'extra'"));
    }

    @Test
    void arrayItemTypesAndBoundsAreChecked() {
        List<String> errors = validator.validate(SCHEMA,
                "{\"fileName\":\"a.txt\",\"tags\":[\"a\",\"b\",\"c\",\"d\",1]}");
        assertThat(errors).anyMatch(e -> e.contains("> maxItems"));
        assertThat(errors).anyMatch(e -> e.contains("$.tags[4]") && e.contains("expected string"));
    }

    @Test
    void invalidArgumentsJsonIsReported() {
        List<String> errors = validator.validate(SCHEMA, "{oops");
        assertThat(errors).anyMatch(e -> e.contains("invalid JSON arguments"));
    }

    @Test
    void emptySchemaAllowsEverything() {
        assertThat(validator.validate("", "{\"anything\":1}")).isEmpty();
        assertThat(validator.validate(null, "{}")).isEmpty();
    }

    @Test
    void nullableFieldsAcceptNull() {
        String schema = "{\"type\":\"object\",\"properties\":{\"note\":{\"type\":\"string\",\"nullable\":true}}}";
        assertThat(validator.validate(schema, "{\"note\":null}")).isEmpty();
        String strict = "{\"type\":\"object\",\"properties\":{\"note\":{\"type\":\"string\"}}}";
        assertThat(validator.validate(strict, "{\"note\":null}")).anyMatch(e -> e.contains("null is not allowed"));
    }

    @Test
    void schemaValidatorPolicyDeniesOnErrors() {
        JsonSchemaValidationPolicy policy = new JsonSchemaValidationPolicy();
        ToolInvocation bad = new ToolInvocation("writeFile", "{}", SCHEMA,
                GuardContext.anonymous(), java.util.Map.of());
        GuardDecision decision = policy.evaluate(bad);
        assertThat(decision.action()).isEqualTo(GuardAction.DENY);
        assertThat(decision.rule()).isEqualTo("json-schema");
    }
}
