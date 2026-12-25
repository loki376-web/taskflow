package com.example.taskflow.common.config;

import org.hibernate.boot.model.FunctionContributions;
import org.hibernate.boot.model.FunctionContributor;
import org.hibernate.type.BasicType;
import org.hibernate.type.StandardBasicTypes;

/**
 * Registers PostgreSQL's JSONB containment operator ({@code @>}) as a Hibernate SQL function
 * so JPA Criteria / Specification queries can filter JSONB columns while using the GIN index.
 */
public class PostgresJsonbFunctionContributor implements FunctionContributor {

    public static final String JSONB_CONTAINS_OP = "jsonb_contains_op";

    @Override
    public void contributeFunctions(FunctionContributions functionContributions) {
        BasicType<Boolean> booleanType = functionContributions.getTypeConfiguration()
                .getBasicTypeRegistry()
                .resolve(StandardBasicTypes.BOOLEAN);

        functionContributions.getFunctionRegistry().registerPattern(
                JSONB_CONTAINS_OP,
                "(?1 @> CAST(?2 AS jsonb))",
                booleanType
        );
    }
}
