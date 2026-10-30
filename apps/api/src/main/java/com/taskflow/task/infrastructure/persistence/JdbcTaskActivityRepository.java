package com.taskflow.task.infrastructure.persistence;

import com.taskflow.shared.infrastructure.persistence.JdbcValues;
import com.taskflow.task.application.port.TaskActivityRepository;
import com.taskflow.task.domain.TaskActivity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code task_activities} JDBC 어댑터 — 추가 전용(스키마 명세 §2.19). {@code old_value}·{@code new_value} 는 스냅샷을 JSON 으로
 * 저장하고, 값이 없으면(null) SQL NULL 이다 — 설명 변경은 반드시 SQL NULL({@code ck_task_activities__description_without_values}).
 */
@Repository
public class JdbcTaskActivityRepository implements TaskActivityRepository {

    private final JdbcClient jdbc;
    private final JsonMapper jsonMapper;

    public JdbcTaskActivityRepository(JdbcClient jdbc, JsonMapper jsonMapper) {
        this.jdbc = jdbc;
        this.jsonMapper = jsonMapper;
    }

    @Override
    public void insert(TaskActivity activity) {
        jdbc.sql("""
                INSERT INTO task_activities (id, project_id, task_id, actor_id, type, field, custom_field_id, cause,
                                             old_value, new_value, created_at)
                VALUES (:id, :projectId, :taskId, :actorId, :type, :field, :customFieldId, :cause, :oldValue, :newValue,
                        :createdAt)
                """)
                .param("id", activity.id())
                .param("projectId", activity.projectId())
                .param("taskId", activity.taskId())
                .param("actorId", activity.actorId())
                .param("type", activity.type().name())
                .param("field", activity.field() == null ? null : activity.field().name())
                .param("customFieldId", activity.customFieldId())
                .param("cause", activity.cause().name())
                .param("oldValue", json(activity.oldValue()))
                .param("newValue", json(activity.newValue()))
                .param("createdAt", JdbcValues.utc(activity.createdAt()))
                .update();
    }

    private String json(Object value) {
        return value == null ? null : jsonMapper.writeValueAsString(value);
    }
}
