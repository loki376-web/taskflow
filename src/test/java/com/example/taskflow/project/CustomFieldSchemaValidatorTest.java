package com.example.taskflow.project;

import com.example.taskflow.common.exception.ValidationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CustomFieldSchemaValidatorTest {

    private CustomFieldSchemaValidator validator;

    @BeforeEach
    void setUp() {
        validator = new CustomFieldSchemaValidator();
    }

    @Test
    void validateAndNormalizeSchema_normalizesValidTypes() {
        Map<String, String> normalized = validator.validateAndNormalizeSchema(Map.of(
                "priority_score", "NUMBER",
                "client_email", "String",
                "is_billable", " boolean ",
                "due_date", "date"
        ));

        assertThat(normalized).containsExactlyInAnyOrderEntriesOf(Map.of(
                "priority_score", "number",
                "client_email", "string",
                "is_billable", "boolean",
                "due_date", "date"
        ));
    }

    @Test
    void validateAndNormalizeSchema_rejectsInvalidNamesAndTypes() {
        assertThatThrownBy(() -> validator.validateAndNormalizeSchema(Map.of(
                "123bad", "string",
                "valid_field", "array"
        )))
                .isInstanceOf(ValidationException.class)
                .satisfies(ex -> {
                    ValidationException ve = (ValidationException) ex;
                    assertThat(ve.getFieldErrors()).containsKeys(
                            "customFieldSchema.123bad",
                            "customFieldSchema.valid_field"
                    );
                });
    }

    @Test
    void validateValuesAgainstSchema_acceptsValidValues() {
        Map<String, String> schema = Map.of(
                "priority_score", "number",
                "client_email", "string",
                "is_billable", "boolean",
                "due_date", "date"
        );

        assertThatCode(() -> validator.validateValuesAgainstSchema(schema, Map.of(
                "priority_score", 8.5,
                "client_email", "ops@acme.test",
                "is_billable", true,
                "due_date", "2027-01-15"
        ))).doesNotThrowAnyException();
    }

    @Test
    void validateValuesAgainstSchema_rejectsUnknownKeysAndTypeMismatches() {
        Map<String, String> schema = Map.of(
                "priority_score", "number",
                "is_billable", "boolean",
                "due_date", "date"
        );

        assertThatThrownBy(() -> validator.validateValuesAgainstSchema(schema, Map.of(
                "priority_score", "high",
                "is_billable", "yes",
                "due_date", "not-a-date",
                "unexpected_key", "boom"
        )))
                .isInstanceOf(ValidationException.class)
                .satisfies(ex -> {
                    ValidationException ve = (ValidationException) ex;
                    assertThat(ve.getFieldErrors()).containsKeys(
                            "customFields.priority_score",
                            "customFields.is_billable",
                            "customFields.due_date",
                            "customFields.unexpected_key"
                    );
                });
    }
}
