package com.example.taskflow.task;

import com.example.taskflow.common.config.PostgresJsonbFunctionContributor;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.jpa.domain.Specification;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public final class TaskSpecifications {

    private TaskSpecifications() {
    }

    public static Specification<Task> filter(UUID tenantId,
                                             UUID projectId,
                                             TaskStatus status,
                                             UUID assigneeId,
                                             String customFieldsJsonFilter) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("tenantId"), tenantId));
            predicates.add(cb.equal(root.get("projectId"), projectId));

            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            if (assigneeId != null) {
                predicates.add(cb.equal(root.get("assigneeId"), assigneeId));
            }
            if (customFieldsJsonFilter != null && !customFieldsJsonFilter.isBlank()) {
                Expression<Boolean> containsExpr = cb.function(
                        PostgresJsonbFunctionContributor.JSONB_CONTAINS_OP,
                        Boolean.class,
                        root.get("customFields"),
                        cb.literal(customFieldsJsonFilter)
                );
                predicates.add(cb.isTrue(containsExpr));
            }

            return cb.and(predicates.toArray(new Predicate[0]));
        };
    }
}
