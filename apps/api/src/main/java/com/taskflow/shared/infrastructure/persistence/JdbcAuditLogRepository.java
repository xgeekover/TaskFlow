package com.taskflow.shared.infrastructure.persistence;

import com.taskflow.shared.application.port.AuditLogRepository;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

/** {@code audit_logs} JDBC 어댑터 — 추가 전용(INSERT 만). {@code details} 는 JSON 객체 문자열로 저장한다. */
@Repository
public class JdbcAuditLogRepository implements AuditLogRepository {

    private final JdbcClient jdbc;
    private final JsonMapper jsonMapper;

    public JdbcAuditLogRepository(JdbcClient jdbc, JsonMapper jsonMapper) {
        this.jdbc = jdbc;
        this.jsonMapper = jsonMapper;
    }

    @Override
    public void insert(AuditLogRecord record) {
        jdbc.sql("""
                INSERT INTO audit_logs (id, event_type, actor_id, workspace_id, project_id, target_type, target_id,
                                        ip_address, user_agent, details, created_at)
                VALUES (:id, :eventType, :actorId, :workspaceId, :projectId, :targetType, :targetId,
                        :ipAddress, :userAgent, :details, :createdAt)
                """)
                .param("id", record.id())
                .param("eventType", record.eventType().name())
                .param("actorId", record.actorId())
                .param("workspaceId", record.workspaceId())
                .param("projectId", record.projectId())
                .param("targetType", record.targetType() == null ? null : record.targetType().name())
                .param("targetId", record.targetId())
                .param("ipAddress", record.ipAddress())
                .param("userAgent", record.userAgent())
                .param("details", record.details() == null ? null : jsonMapper.writeValueAsString(record.details()))
                .param("createdAt", JdbcValues.utc(record.createdAt()))
                .update();
    }
}
