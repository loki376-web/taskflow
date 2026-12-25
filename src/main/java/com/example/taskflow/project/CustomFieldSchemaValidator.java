package com.example.taskflow.project;

import com.example.taskflow.common.exception.ValidationException;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Validates project custom field schema definitions and task {@code custom_fields} payloads.
 */
@Component
public class CustomFieldSchemaValidator {

    private static final Pattern FIELD_NAME_PATTERN = Pattern.compile("^[a-zA-Z_][a-zA-Z0-9_]{0,63}$");

    public Map<String, String> validateAndNormalizeSchema(Map<String, String> schema) {
        if (schema == null || schema.isEmpty()) {
            return new LinkedHashMap<>();
        }

        Map<String, String> errors = new LinkedHashMap<>();
        Map<String, String> normalized = new LinkedHashMap<>();

        for (Map.Entry<String, String> entry : schema.entrySet()) {
            String key = entry.getKey();
            String rawType = entry.getValue();

            if (key == null || !FIELD_NAME_PATTERN.matcher(key).matches()) {
                errors.put("customFieldSchema." + key,
                        "Field name must start with a letter or underscore and contain only letters, digits, and underscores (max 64 chars)");
                continue;
            }

            Optional<CustomFieldType> parsedType = CustomFieldType.fromString(rawType);
            if (parsedType.isEmpty()) {
                errors.put("customFieldSchema." + key,
                        "Unsupported field type '" + rawType + "'. Allowed types: string, number, boolean, date");
                continue;
            }

            normalized.put(key, parsedType.get().getJsonName());
        }

        if (!errors.isEmpty()) {
            throw new ValidationException("Invalid custom field schema", errors);
        }

        return normalized;
    }

    public void validateValuesAgainstSchema(Map<String, String> schema, Map<String, Object> customFields) {
        if (customFields == null || customFields.isEmpty()) {
            return;
        }

        Map<String, String> safeSchema = schema != null ? schema : Map.of();
        Map<String, String> errors = new LinkedHashMap<>();

        for (Map.Entry<String, Object> entry : customFields.entrySet()) {
            String fieldName = entry.getKey();
            Object value = entry.getValue();

            if (!safeSchema.containsKey(fieldName)) {
                errors.put("customFields." + fieldName,
                        "Field '" + fieldName + "' is not defined in the project's custom field schema");
                continue;
            }

            if (value == null) {
                continue;
            }

            String declaredTypeName = safeSchema.get(fieldName);
            CustomFieldType expectedType = CustomFieldType.fromString(declaredTypeName)
                    .orElseThrow(() -> new IllegalStateException(
                            "Corrupted schema type '" + declaredTypeName + "' for field '" + fieldName + "'"));

            if (!matchesType(expectedType, value)) {
                errors.put("customFields." + fieldName,
                        "Expected type '" + expectedType.getJsonName() + "' for field '" + fieldName + "'");
            }
        }

        if (!errors.isEmpty()) {
            throw new ValidationException("Task custom_fields failed schema validation", errors);
        }
    }

    private boolean matchesType(CustomFieldType type, Object value) {
        return switch (type) {
            case STRING -> value instanceof String;
            case NUMBER -> value instanceof Number;
            case BOOLEAN -> value instanceof Boolean;
            case DATE -> isIsoDate(value);
        };
    }

    private boolean isIsoDate(Object value) {
        if (!(value instanceof String str)) {
            return false;
        }
        try {
            LocalDate.parse(str);
            return true;
        } catch (DateTimeParseException ex) {
            return false;
        }
    }
}
