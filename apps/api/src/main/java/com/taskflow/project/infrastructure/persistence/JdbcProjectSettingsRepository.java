package com.taskflow.project.infrastructure.persistence;

import com.taskflow.project.application.ProjectSettings;
import com.taskflow.project.application.port.ProjectSettingsRepository;
import com.taskflow.shared.infrastructure.persistence.JdbcValues;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** {@code project_settings} JDBC 어댑터 (스키마 명세 §2.12) — 행 생성은 {@link JdbcProjectRepository#insertWithSettings}. */
@Repository
public class JdbcProjectSettingsRepository implements ProjectSettingsRepository {

    private final JdbcClient jdbc;

    public JdbcProjectSettingsRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<ProjectSettings> find(UUID projectId) {
        return jdbc.sql("""
                SELECT project_id, enforce_transitions, version, updated_at FROM project_settings
                 WHERE project_id = :projectId
                """)
                .param("projectId", projectId)
                .query((rs, rowNum) -> new ProjectSettings(JdbcValues.getUuid(rs, "project_id"),
                        rs.getBoolean("enforce_transitions"), rs.getLong("version"),
                        JdbcValues.getInstant(rs, "updated_at")))
                .optional();
    }

    @Override
    public boolean updateEnforceTransitions(UUID projectId, boolean enforceTransitions, long expectedVersion,
            Instant updatedAt) {
        return jdbc.sql("""
                UPDATE project_settings
                   SET enforce_transitions = :enforce, version = version + 1, updated_at = :updatedAt
                 WHERE project_id = :projectId AND version = :version
                """)
                .param("enforce", enforceTransitions)
                .param("updatedAt", JdbcValues.utc(updatedAt))
                .param("projectId", projectId)
                .param("version", expectedVersion)
                .update() == 1;
    }
}
