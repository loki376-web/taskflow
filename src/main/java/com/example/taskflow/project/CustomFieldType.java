package com.example.taskflow.project;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

public enum CustomFieldType {
    STRING("string"),
    NUMBER("number"),
    BOOLEAN("boolean"),
    DATE("date");

    private final String jsonName;

    CustomFieldType(String jsonName) {
        this.jsonName = jsonName;
    }

    public String getJsonName() {
        return jsonName;
    }

    public static Optional<CustomFieldType> fromString(String value) {
        if (value == null) {
            return Optional.empty();
        }
        String normalized = value.trim().toLowerCase(Locale.ROOT);
        return Arrays.stream(values())
                .filter(type -> type.jsonName.equals(normalized))
                .findFirst();
    }
}
