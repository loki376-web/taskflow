package com.example.taskflow.audit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.UUID;

@Service
public class AuditService {

    private static final Logger log = LoggerFactory.getLogger(AuditService.class);

    private final AuditLogRepository auditLogRepository;

    public AuditService(AuditLogRepository auditLogRepository) {
        this.auditLogRepository = auditLogRepository;
    }

    @Transactional
    public void record(UUID tenantId,
                       UUID actorId,
                       String action,
                       String entityType,
                       UUID entityId,
                       Map<String, Object> metadata) {
        AuditLog entry = new AuditLog(tenantId, actorId, action, entityType, entityId, metadata);
        auditLogRepository.save(entry);
        log.info("AUDIT action={} tenantId={} actorId={} entityType={} entityId={} metadata={}",
                action, tenantId, actorId, entityType, entityId, entry.getMetadata());
    }
}
