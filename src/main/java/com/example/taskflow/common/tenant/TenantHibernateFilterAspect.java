package com.example.taskflow.common.tenant;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.annotation.Before;
import org.hibernate.Filter;
import org.hibernate.Session;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Enables or disables the Hibernate {@code tenantFilter} before Spring Data repository
 * invocations so the active database session always enforces the current tenant scope.
 * Works alongside explicit {@code tenantId} predicates as defense-in-depth.
 */
@Aspect
@Component
public class TenantHibernateFilterAspect {

    public static final String TENANT_FILTER_NAME = "tenantFilter";
    public static final String TENANT_ID_PARAM = "tenantId";

    @PersistenceContext
    private EntityManager entityManager;

    @Before("execution(* com.example.taskflow..*Repository+.*(..))")
    public void applyTenantFilter() {
        if (entityManager == null) {
            return;
        }
        Session session = entityManager.unwrap(Session.class);
        UUID tenantId = TenantContext.getTenantId();
        if (tenantId != null) {
            Filter filter = session.enableFilter(TENANT_FILTER_NAME);
            filter.setParameter(TENANT_ID_PARAM, tenantId);
        } else if (session.getEnabledFilter(TENANT_FILTER_NAME) != null) {
            session.disableFilter(TENANT_FILTER_NAME);
        }
    }
}
