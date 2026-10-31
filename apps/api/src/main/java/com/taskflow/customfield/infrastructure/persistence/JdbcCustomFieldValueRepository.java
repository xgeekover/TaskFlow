package com.taskflow.customfield.infrastructure.persistence;

import com.taskflow.customfield.application.port.CustomFieldValueRepository;
import com.taskflow.customfield.domain.CustomFieldType;
import com.taskflow.shared.infrastructure.persistence.JdbcValues;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 값 테이블 8종 JDBC 어댑터 (스키마 명세 §2.22~§2.29). 테이블마다 {@code field_type} 이 고정이고(CHECK) 복합 FK
 * {@code (project_id, field_id, field_type) → custom_field_definitions(project_id, id, field_type)}·
 * {@code (project_id, task_id) → tasks(project_id, id)} 가 같은 프로젝트·같은 유형을 강제한다(D-019) — 쓰기는 {@code field_type} 을
 * 명시해 그 FK 가 실제로 검사되게 한다. NUMBER 는 {@code BigDecimal} 로 그대로 바인딩한다(double 경유 금지 — D-021b), DATETIME 은
 * {@link JdbcValues#utc} 로(Connector/J 의 {@code Instant} 바인딩은 JVM 시간대로 저장한다 — D-007a).
 *
 * <p>조회는 8개 테이블을 <b>한 문장</b>({@code UNION ALL})으로 읽는다 — 문장 수가 Task 수와 무관하다(N+1 금지, E-19).
 */
@Repository
public class JdbcCustomFieldValueRepository implements CustomFieldValueRepository {

    /** 유형 → (테이블, 값 컬럼). */
    private static final Map<CustomFieldType, Table> TABLES = tables();

    /** {@code UNION ALL} 결과의 값 열 — 갈래마다 자기 열만 채우고 나머지는 NULL(결과 유형은 모든 갈래로 정해진다). */
    private static final List<String> VALUE_COLUMNS = List.of("text_value", "number_value", "date_value",
            "datetime_value", "boolean_value", "option_id", "option_archived", "option_position", "user_id");

    private final JdbcClient jdbc;

    public JdbcCustomFieldValueRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    private record Table(String name, String column) {
    }

    private static Map<CustomFieldType, Table> tables() {
        Map<CustomFieldType, Table> tables = new EnumMap<>(CustomFieldType.class);
        tables.put(CustomFieldType.TEXT, new Table("task_field_text_values", "text_value"));
        tables.put(CustomFieldType.NUMBER, new Table("task_field_number_values", "number_value"));
        tables.put(CustomFieldType.DATE, new Table("task_field_date_values", "date_value"));
        tables.put(CustomFieldType.DATETIME, new Table("task_field_datetime_values", "datetime_value"));
        tables.put(CustomFieldType.BOOLEAN, new Table("task_field_boolean_values", "boolean_value"));
        tables.put(CustomFieldType.SINGLE_SELECT, new Table("task_field_option_values", "option_id"));
        tables.put(CustomFieldType.MULTI_SELECT, new Table("task_field_multi_option_values", "option_id"));
        tables.put(CustomFieldType.USER, new Table("task_field_user_values", "user_id"));
        return tables;
    }

    // ── 조회 ─────────────────────────────────────────────────────────────────────

    @Override
    public List<StoredValue> findValues(Collection<UUID> taskIds, boolean activeFieldsOnly) {
        if (taskIds.isEmpty()) {
            return List.of();
        }
        String multiJoin = " JOIN custom_field_options o ON o.field_id = v.field_id AND o.id = v.option_id";
        String sql = String.join("\nUNION ALL\n", List.of(
                branch(CustomFieldType.TEXT, Map.of("text_value", "v.text_value"), "", activeFieldsOnly),
                branch(CustomFieldType.NUMBER, Map.of("number_value", "v.number_value"), "", activeFieldsOnly),
                branch(CustomFieldType.DATE, Map.of("date_value", "v.date_value"), "", activeFieldsOnly),
                branch(CustomFieldType.DATETIME, Map.of("datetime_value", "v.datetime_value"), "", activeFieldsOnly),
                branch(CustomFieldType.BOOLEAN, Map.of("boolean_value", "v.boolean_value"), "", activeFieldsOnly),
                branch(CustomFieldType.SINGLE_SELECT, Map.of("option_id", "v.option_id"), "", activeFieldsOnly),
                branch(CustomFieldType.MULTI_SELECT, Map.of("option_id", "v.option_id",
                        "option_archived", "(o.archived_at IS NOT NULL)", "option_position", "o.position"), multiJoin,
                        activeFieldsOnly),
                branch(CustomFieldType.USER, Map.of("user_id", "v.user_id"), "", activeFieldsOnly)))
                + "\nORDER BY task_id, field_position, field_id, option_archived, option_position, option_id";
        List<Row> rows = jdbc.sql(sql)
                .param("taskIds", List.copyOf(new LinkedHashSet<>(taskIds)))
                .query(JdbcCustomFieldValueRepository::row)
                .list();
        return collect(rows);
    }

    /**
     * 한 테이블의 SELECT — 모든 갈래가 같은 열을 같은 순서·같은 별칭으로 낸다({@link #VALUE_COLUMNS}). 결과 열 이름은 첫 갈래의 것이고
     * 유형은 모든 갈래로 정해진다(NULL 은 다른 갈래의 유형을 따른다).
     *
     * @param values 이 갈래가 채우는 값 열 → 식
     */
    private static String branch(CustomFieldType type, Map<String, String> values, String extraJoin,
            boolean activeFieldsOnly) {
        StringBuilder select = new StringBuilder("SELECT v.task_id AS task_id, v.field_id AS field_id,"
                + " d.field_key AS field_key, d.name AS field_name, d.field_type AS field_type,"
                + " d.position AS field_position");
        for (String column : VALUE_COLUMNS) {
            select.append(", ").append(values.getOrDefault(column, "NULL")).append(" AS ").append(column);
        }
        return select + " FROM " + TABLES.get(type).name() + " v"
                + " JOIN custom_field_definitions d ON d.id = v.field_id" + extraJoin
                + " WHERE v.task_id IN (:taskIds)" + (activeFieldsOnly ? " AND d.archived_at IS NULL" : "");
    }

    /** 조회 한 행(MULTI_SELECT 는 옵션마다 한 행). */
    private record Row(UUID taskId, UUID fieldId, String fieldKey, String fieldName, CustomFieldType type,
            Object value) {
    }

    private static Row row(ResultSet rs, int rowNum) throws SQLException {
        CustomFieldType type = CustomFieldType.valueOf(rs.getString("field_type"));
        Object value = switch (type) {
            case TEXT -> rs.getString("text_value");
            case NUMBER -> rs.getBigDecimal("number_value");
            case DATE -> JdbcValues.getLocalDate(rs, "date_value");
            case DATETIME -> JdbcValues.getInstant(rs, "datetime_value");
            case BOOLEAN -> rs.getBoolean("boolean_value");
            case SINGLE_SELECT, MULTI_SELECT -> JdbcValues.getUuid(rs, "option_id");
            case USER -> JdbcValues.getUuid(rs, "user_id");
        };
        return new Row(JdbcValues.getUuid(rs, "task_id"), JdbcValues.getUuid(rs, "field_id"),
                rs.getString("field_key"), rs.getString("field_name"), type, value);
    }

    /** MULTI_SELECT 의 옵션 행들을 한 값(순서 있는 목록)으로 묶는다 — 같은 Task·필드의 행은 정렬상 이어져 있다. */
    private static List<StoredValue> collect(List<Row> rows) {
        List<StoredValue> values = new ArrayList<>();
        int index = 0;
        while (index < rows.size()) {
            Row first = rows.get(index);
            if (first.type() != CustomFieldType.MULTI_SELECT) {
                values.add(new StoredValue(first.taskId(), first.fieldId(), first.fieldKey(), first.fieldName(),
                        first.type(), first.value()));
                index++;
                continue;
            }
            List<UUID> options = new ArrayList<>();
            while (index < rows.size() && rows.get(index).taskId().equals(first.taskId())
                    && rows.get(index).fieldId().equals(first.fieldId())) {
                options.add((UUID) rows.get(index).value());
                index++;
            }
            values.add(new StoredValue(first.taskId(), first.fieldId(), first.fieldKey(), first.fieldName(),
                    CustomFieldType.MULTI_SELECT, List.copyOf(options)));
        }
        return values;
    }

    @Override
    public List<StoredValue> findUserValuesOf(UUID projectId, UUID userId) {
        return jdbc.sql("""
                SELECT v.task_id, v.field_id, d.field_key, d.name AS field_name, v.user_id
                  FROM task_field_user_values v
                  JOIN custom_field_definitions d ON d.id = v.field_id
                 WHERE v.project_id = :projectId AND v.user_id = :userId
                 ORDER BY v.task_id, d.position, v.field_id
                """)
                .param("projectId", projectId)
                .param("userId", userId)
                .query((rs, rowNum) -> new StoredValue(JdbcValues.getUuid(rs, "task_id"),
                        JdbcValues.getUuid(rs, "field_id"), rs.getString("field_key"), rs.getString("field_name"),
                        CustomFieldType.USER, JdbcValues.getUuid(rs, "user_id")))
                .list();
    }

    @Override
    public int deleteUserValuesOf(UUID projectId, UUID userId) {
        return jdbc.sql("DELETE FROM task_field_user_values WHERE project_id = :projectId AND user_id = :userId")
                .param("projectId", projectId)
                .param("userId", userId)
                .update();
    }

    // ── 쓰기 ─────────────────────────────────────────────────────────────────────

    @Override
    public void insert(UUID projectId, UUID taskId, UUID fieldId, CustomFieldType type, Object value) {
        Objects.requireNonNull(value, "value");
        if (type == CustomFieldType.MULTI_SELECT) {
            insertOptions(projectId, taskId, fieldId, options(value));
            return;
        }
        Table table = TABLES.get(type);
        jdbc.sql("INSERT INTO " + table.name() + " (task_id, field_id, project_id, field_type, " + table.column() + ")"
                        + " VALUES (:taskId, :fieldId, :projectId, :fieldType, :value)")
                .param("taskId", taskId)
                .param("fieldId", fieldId)
                .param("projectId", projectId)
                .param("fieldType", type.name())
                .param("value", bindable(type, value))
                .update();
    }

    @Override
    public void replace(UUID projectId, UUID taskId, UUID fieldId, CustomFieldType type, Object oldValue,
            Object newValue) {
        Objects.requireNonNull(newValue, "newValue");
        if (type == CustomFieldType.MULTI_SELECT) {
            Set<UUID> before = new LinkedHashSet<>(options(oldValue));
            Set<UUID> after = new LinkedHashSet<>(options(newValue));
            List<UUID> removed = before.stream().filter(option -> !after.contains(option)).toList();
            List<UUID> added = after.stream().filter(option -> !before.contains(option)).toList();
            if (!removed.isEmpty()) {
                jdbc.sql("""
                        DELETE FROM task_field_multi_option_values
                         WHERE task_id = :taskId AND field_id = :fieldId AND option_id IN (:options)
                        """)
                        .param("taskId", taskId)
                        .param("fieldId", fieldId)
                        .param("options", removed)
                        .update();
            }
            insertOptions(projectId, taskId, fieldId, added);
            return;
        }
        Table table = TABLES.get(type);
        jdbc.sql("UPDATE " + table.name() + " SET " + table.column() + " = :value"
                        + " WHERE task_id = :taskId AND field_id = :fieldId")
                .param("value", bindable(type, newValue))
                .param("taskId", taskId)
                .param("fieldId", fieldId)
                .update();
    }

    @Override
    public void delete(UUID taskId, UUID fieldId, CustomFieldType type) {
        jdbc.sql("DELETE FROM " + TABLES.get(type).name() + " WHERE task_id = :taskId AND field_id = :fieldId")
                .param("taskId", taskId)
                .param("fieldId", fieldId)
                .update();
    }

    /** MULTI_SELECT 행 여러 개를 한 문장으로. */
    private void insertOptions(UUID projectId, UUID taskId, UUID fieldId, List<UUID> options) {
        if (options.isEmpty()) {
            return;
        }
        StringBuilder sql = new StringBuilder(
                "INSERT INTO task_field_multi_option_values (task_id, field_id, project_id, field_type, option_id) VALUES ");
        for (int i = 0; i < options.size(); i++) {
            sql.append(i == 0 ? "" : ", ").append("(:taskId, :fieldId, :projectId, :fieldType, :option").append(i)
                    .append(')');
        }
        JdbcClient.StatementSpec statement = jdbc.sql(sql.toString())
                .param("taskId", taskId)
                .param("fieldId", fieldId)
                .param("projectId", projectId)
                .param("fieldType", CustomFieldType.MULTI_SELECT.name());
        for (int i = 0; i < options.size(); i++) {
            statement = statement.param("option" + i, options.get(i));
        }
        statement.update();
    }

    /** 바인딩 값 — DATETIME 은 UTC {@code LocalDateTime}(D-007a), 나머지는 그대로. */
    private static Object bindable(CustomFieldType type, Object value) {
        return switch (type) {
            case DATETIME -> JdbcValues.utc((Instant) value);
            case NUMBER -> (BigDecimal) value;
            case DATE -> (LocalDate) value;
            default -> value;
        };
    }

    @SuppressWarnings("unchecked")
    private static List<UUID> options(Object value) {
        return List.copyOf((Collection<UUID>) value);
    }
}
