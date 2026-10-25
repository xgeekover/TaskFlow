package com.taskflow.shared.application.port;

import com.taskflow.shared.domain.AuditEventType;
import com.taskflow.shared.domain.AuditTargetType;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** {@code audit_logs} 추가 전용 저장 포트(영속성 경계). 앱은 UPDATE·DELETE 하지 않는다(ADR-011 §3.7). */
public interface AuditLogRepository {

    void insert(AuditLogRecord record);

    /** 저장할 한 행 — 컬럼과 1:1(스키마 명세 §2.5). {@code details} 는 JSON 객체로 저장된다. */
    record AuditLogRecord(UUID id, AuditEventType eventType, UUID actorId, UUID workspaceId, UUID projectId,
            AuditTargetType targetType, UUID targetId, String ipAddress, String userAgent, Map<String, Object> details,
            Instant createdAt) {
    }
}
