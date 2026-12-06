package com.taskflow.task.infrastructure.persistence;

import com.taskflow.shared.application.PageResult;
import com.taskflow.shared.domain.SortDirection;
import com.taskflow.shared.infrastructure.persistence.JdbcValues;
import com.taskflow.task.application.TaskViews.TaskActivityView;
import com.taskflow.task.application.TaskViews.UserRef;
import com.taskflow.task.application.port.TaskActivityRepository;
import com.taskflow.task.domain.TaskActivity;
import com.taskflow.task.domain.TaskActivityCause;
import com.taskflow.task.domain.TaskActivityField;
import com.taskflow.task.domain.TaskActivityType;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code task_activities} JDBC 어댑터 — 쓰기는 추가 전용(스키마 명세 §2.19). {@code old_value}·{@code new_value} 는 스냅샷을 JSON 으로
 * 저장하고, 값이 없으면(null) SQL NULL 이다 — 설명 변경은 반드시 SQL NULL({@code ck_task_activities__description_without_values}).
 *
 * <p>읽기({@link #page})는 JSON 원문을 그대로 돌려준다 — 다시 해석하면 NUMBER 스냅샷(DECIMAL(38,9))이 부동소수로 바뀌거나 지수 표기로
 * 다시 쓰일 수 있다. 원문은 이 어댑터가 Jackson 으로 쓴 값이고 컬럼이 {@code JSON}({@code json_valid} CHECK)이라 유효한 JSON 이다.
 * 행위자 이름은 {@code users} 를 읽기 전용으로 조인한다(overview §3.4 R1). 정렬 {@code created_at} → {@code id} 는
 * {@code ix_task_activities__project_id_task_id_created_at}(보조 인덱스 끝에 기본 키가 붙는다)이 받친다.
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

    /**
     * 여러 행 {@code VALUES (…), (…)} 한 문장 — 위치 매개변수(행마다 11개). {@link #MAX_ROWS_PER_INSERT} 행씩 나눈다(드물게 넘는 복원
     * 연쇄만 둘 이상이 된다).
     */
    @Override
    public void insertAll(List<TaskActivity> activities) {
        for (int from = 0; from < activities.size(); from += MAX_ROWS_PER_INSERT) {
            List<TaskActivity> chunk = activities.subList(from, Math.min(activities.size(), from + MAX_ROWS_PER_INSERT));
            StringBuilder sql = new StringBuilder("""
                    INSERT INTO task_activities (id, project_id, task_id, actor_id, type, field, custom_field_id, cause,
                                                 old_value, new_value, created_at)
                    VALUES """);
            List<Object> params = new ArrayList<>(chunk.size() * 11);
            for (int i = 0; i < chunk.size(); i++) {
                TaskActivity activity = chunk.get(i);
                sql.append(i == 0 ? "" : ", ").append("(?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)");
                params.add(activity.id());
                params.add(activity.projectId());
                params.add(activity.taskId());
                params.add(activity.actorId());
                params.add(activity.type().name());
                params.add(activity.field() == null ? null : activity.field().name());
                params.add(activity.customFieldId());
                params.add(activity.cause().name());
                params.add(json(activity.oldValue()));
                params.add(json(activity.newValue()));
                params.add(JdbcValues.utc(activity.createdAt()));
            }
            jdbc.sql(sql.toString()).params(params).update();
        }
    }

    @Override
    public PageResult<TaskActivityView> page(UUID projectId, UUID taskId, int page, int size,
            SortDirection direction) {
        long total = jdbc.sql("SELECT COUNT(*) FROM task_activities WHERE project_id = :projectId AND task_id = :taskId")
                .param("projectId", projectId)
                .param("taskId", taskId)
                .query(Long.class)
                .single();
        String order = direction == SortDirection.ASC ? "ASC" : "DESC"; // 열거형에서만 — 사용자 입력이 SQL 에 들어가지 않는다
        List<TaskActivityView> items = jdbc.sql("""
                SELECT a.id, a.task_id, a.type, a.field, a.custom_field_id, a.cause, a.old_value, a.new_value,
                       a.actor_id, u.display_name AS actor_name, a.created_at
                  FROM task_activities a
                  LEFT JOIN users u ON u.id = a.actor_id
                 WHERE a.project_id = :projectId AND a.task_id = :taskId
                 ORDER BY a.created_at %1$s, a.id %1$s
                 LIMIT :limit OFFSET :offset
                """.formatted(order))
                .param("projectId", projectId)
                .param("taskId", taskId)
                .param("limit", size)
                .param("offset", PageResult.offset(page, size))
                .query((rs, rowNum) -> map(rs))
                .list();
        return new PageResult<>(items, page, size, total);
    }

    private static TaskActivityView map(ResultSet rs) throws SQLException {
        String field = rs.getString("field");
        UUID actorId = JdbcValues.getUuid(rs, "actor_id");
        return new TaskActivityView(JdbcValues.getUuid(rs, "id"), JdbcValues.getUuid(rs, "task_id"),
                TaskActivityType.valueOf(rs.getString("type")), TaskActivityCause.valueOf(rs.getString("cause")),
                field == null ? null : TaskActivityField.valueOf(field), JdbcValues.getUuid(rs, "custom_field_id"),
                rs.getString("old_value"), rs.getString("new_value"),
                actorId == null ? null : new UserRef(actorId, rs.getString("actor_name")),
                JdbcValues.getInstant(rs, "created_at"));
    }

    private String json(Object value) {
        return value == null ? null : jsonMapper.writeValueAsString(value);
    }
}
