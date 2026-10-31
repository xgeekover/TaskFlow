package com.taskflow.customfield.infrastructure.persistence;

import com.taskflow.customfield.application.port.CustomFieldRepository;
import com.taskflow.customfield.domain.CustomFieldDefinition;
import com.taskflow.customfield.domain.CustomFieldOption;
import com.taskflow.customfield.domain.CustomFieldSettings;
import com.taskflow.customfield.domain.CustomFieldType;
import com.taskflow.shared.infrastructure.persistence.JdbcValues;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code custom_field_definitions}·{@code custom_field_options} JDBC 어댑터 (스키마 명세 §2.20·§2.21). {@code settings} 는 유형에 맞는
 * 키만 담은 JSON 객체다 — TEXT {@code {"multiline": false}}, NUMBER {@code {"decimalPlaces": 2}} 또는 {@code {}}, 그 밖의 유형
 * {@code {}}(명세 §2.20 비고). 고정 순서는 "활성 먼저 → {@code position} → {@code id}"(README §4).
 */
@Repository
public class JdbcCustomFieldRepository implements CustomFieldRepository {

    private static final String FIELD_COLUMNS = """
            id, project_id, field_key, name, field_type, required, position, settings, archived_at, version, created_at,
            updated_at""";
    private static final String OPTION_COLUMNS = """
            id, field_id, label, color, position, archived_at, version, created_at, updated_at""";
    private static final String FIELD_ORDER = " ORDER BY archived_at IS NOT NULL, position, id";

    private final JdbcClient jdbc;
    private final JsonMapper json;

    public JdbcCustomFieldRepository(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    // ── 필드 정의 ──────────────────────────────────────────────────────────────────

    @Override
    public Optional<CustomFieldDefinition> findById(UUID fieldId) {
        return jdbc.sql("SELECT " + FIELD_COLUMNS + " FROM custom_field_definitions WHERE id = :id")
                .param("id", fieldId)
                .query(this::mapField)
                .optional();
    }

    @Override
    public Optional<CustomFieldDefinition> lockById(UUID fieldId) {
        return jdbc.sql("SELECT " + FIELD_COLUMNS + " FROM custom_field_definitions WHERE id = :id FOR UPDATE")
                .param("id", fieldId)
                .query(this::mapField)
                .optional();
    }

    @Override
    public List<CustomFieldDefinition> list(UUID projectId, boolean includeArchived) {
        return jdbc.sql("SELECT " + FIELD_COLUMNS + " FROM custom_field_definitions WHERE project_id = :projectId"
                        + (includeArchived ? "" : " AND archived_at IS NULL") + FIELD_ORDER)
                .param("projectId", projectId)
                .query(this::mapField)
                .list();
    }

    @Override
    public List<CustomFieldDefinition> findForValues(UUID projectId, Collection<UUID> fieldIds) {
        if (fieldIds.isEmpty()) {
            return list(projectId, false);
        }
        return jdbc.sql("SELECT " + FIELD_COLUMNS + " FROM custom_field_definitions"
                        + " WHERE project_id = :projectId AND (archived_at IS NULL OR id IN (:ids))" + FIELD_ORDER)
                .param("projectId", projectId)
                .param("ids", List.copyOf(fieldIds))
                .query(this::mapField)
                .list();
    }

    @Override
    public boolean existsKey(UUID projectId, String fieldKey) {
        return jdbc.sql("SELECT COUNT(*) FROM custom_field_definitions WHERE project_id = :projectId AND field_key = :key")
                .param("projectId", projectId)
                .param("key", fieldKey)
                .query(Long.class)
                .single() > 0;
    }

    @Override
    public void insert(CustomFieldDefinition field) {
        jdbc.sql("""
                INSERT INTO custom_field_definitions (id, project_id, field_key, name, field_type, required, position,
                                                      settings, archived_at, version, created_at, updated_at)
                VALUES (:id, :projectId, :fieldKey, :name, :fieldType, :required, :position, :settings, :archivedAt,
                        :version, :createdAt, :updatedAt)
                """)
                .param("id", field.id())
                .param("projectId", field.projectId())
                .param("fieldKey", field.fieldKey())
                .param("name", field.name())
                .param("fieldType", field.fieldType().name())
                .param("required", field.required())
                .param("position", field.position())
                .param("settings", settingsJson(field.fieldType(), field.settings()))
                .param("archivedAt", JdbcValues.utc(field.archivedAt()))
                .param("version", field.version())
                .param("createdAt", JdbcValues.utc(field.createdAt()))
                .param("updatedAt", JdbcValues.utc(field.updatedAt()))
                .update();
    }

    @Override
    public boolean update(CustomFieldDefinition field, long expectedVersion, Instant updatedAt) {
        return jdbc.sql("""
                UPDATE custom_field_definitions
                   SET name = :name, required = :required, position = :position, settings = :settings,
                       archived_at = :archivedAt, version = version + 1, updated_at = :updatedAt
                 WHERE id = :id AND version = :version
                """)
                .param("name", field.name())
                .param("required", field.required())
                .param("position", field.position())
                .param("settings", settingsJson(field.fieldType(), field.settings()))
                .param("archivedAt", JdbcValues.utc(field.archivedAt()))
                .param("updatedAt", JdbcValues.utc(updatedAt))
                .param("id", field.id())
                .param("version", expectedVersion)
                .update() == 1;
    }

    @Override
    public void updatePositions(Map<UUID, Integer> positions) {
        positions.forEach((id, position) -> jdbc.sql("UPDATE custom_field_definitions SET position = :position WHERE id = :id")
                .param("position", position)
                .param("id", id)
                .update());
    }

    // ── 옵션 ──────────────────────────────────────────────────────────────────────

    @Override
    public Optional<CustomFieldOption> findOptionById(UUID optionId) {
        return jdbc.sql("SELECT " + OPTION_COLUMNS + " FROM custom_field_options WHERE id = :id")
                .param("id", optionId)
                .query(JdbcCustomFieldRepository::mapOption)
                .optional();
    }

    @Override
    public List<CustomFieldOption> listOptions(Collection<UUID> fieldIds) {
        if (fieldIds.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("SELECT " + OPTION_COLUMNS + " FROM custom_field_options WHERE field_id IN (:fieldIds)"
                        + " ORDER BY field_id, archived_at IS NOT NULL, position, id")
                .param("fieldIds", List.copyOf(fieldIds))
                .query(JdbcCustomFieldRepository::mapOption)
                .list();
    }

    @Override
    public void insertOption(CustomFieldOption option) {
        jdbc.sql("""
                INSERT INTO custom_field_options (id, field_id, label, color, position, archived_at, version, created_at,
                                                  updated_at)
                VALUES (:id, :fieldId, :label, :color, :position, :archivedAt, :version, :createdAt, :updatedAt)
                """)
                .param("id", option.id())
                .param("fieldId", option.fieldId())
                .param("label", option.label())
                .param("color", option.color())
                .param("position", option.position())
                .param("archivedAt", JdbcValues.utc(option.archivedAt()))
                .param("version", option.version())
                .param("createdAt", JdbcValues.utc(option.createdAt()))
                .param("updatedAt", JdbcValues.utc(option.updatedAt()))
                .update();
    }

    @Override
    public boolean updateOption(CustomFieldOption option, long expectedVersion, Instant updatedAt) {
        return jdbc.sql("""
                UPDATE custom_field_options
                   SET label = :label, color = :color, position = :position, archived_at = :archivedAt,
                       version = version + 1, updated_at = :updatedAt
                 WHERE id = :id AND version = :version
                """)
                .param("label", option.label())
                .param("color", option.color())
                .param("position", option.position())
                .param("archivedAt", JdbcValues.utc(option.archivedAt()))
                .param("updatedAt", JdbcValues.utc(updatedAt))
                .param("id", option.id())
                .param("version", expectedVersion)
                .update() == 1;
    }

    @Override
    public void updateOptionPositions(Map<UUID, Integer> positions) {
        positions.forEach((id, position) -> jdbc.sql("UPDATE custom_field_options SET position = :position WHERE id = :id")
                .param("position", position)
                .param("id", id)
                .update());
    }

    // ── 매핑 ──────────────────────────────────────────────────────────────────────

    private CustomFieldDefinition mapField(ResultSet rs, int rowNum) throws SQLException {
        CustomFieldType type = CustomFieldType.valueOf(rs.getString("field_type"));
        return new CustomFieldDefinition(JdbcValues.getUuid(rs, "id"), JdbcValues.getUuid(rs, "project_id"),
                rs.getString("field_key"), rs.getString("name"), type, rs.getBoolean("required"), rs.getInt("position"),
                settings(type, rs.getString("settings")), JdbcValues.getInstant(rs, "archived_at"), rs.getLong("version"),
                JdbcValues.getInstant(rs, "created_at"), JdbcValues.getInstant(rs, "updated_at"));
    }

    private static CustomFieldOption mapOption(ResultSet rs, int rowNum) throws SQLException {
        return new CustomFieldOption(JdbcValues.getUuid(rs, "id"), JdbcValues.getUuid(rs, "field_id"),
                rs.getString("label"), rs.getString("color"), rs.getInt("position"),
                JdbcValues.getInstant(rs, "archived_at"), rs.getLong("version"), JdbcValues.getInstant(rs, "created_at"),
                JdbcValues.getInstant(rs, "updated_at"));
    }

    /** 저장 형식 — 유형에 속한 키만(null 인 {@code decimalPlaces} 는 키를 두지 않는다). */
    private String settingsJson(CustomFieldType type, CustomFieldSettings settings) {
        Map<String, Object> stored = new LinkedHashMap<>();
        if (CustomFieldSettings.Key.MULTILINE.belongsTo(type)) {
            stored.put(CustomFieldSettings.Key.MULTILINE.jsonName(), Boolean.TRUE.equals(settings.multiline()));
        }
        if (CustomFieldSettings.Key.DECIMAL_PLACES.belongsTo(type) && settings.decimalPlaces() != null) {
            stored.put(CustomFieldSettings.Key.DECIMAL_PLACES.jsonName(), settings.decimalPlaces());
        }
        return json.writeValueAsString(stored);
    }

    /** 읽기 — 유형에 속하지 않는 키는 무시한다(응답에서 null). TEXT 의 {@code multiline} 이 없으면 false. */
    private CustomFieldSettings settings(CustomFieldType type, String text) {
        JsonNode node = text == null ? null : json.readTree(text);
        Boolean multiline = null;
        Integer decimalPlaces = null;
        if (CustomFieldSettings.Key.MULTILINE.belongsTo(type)) {
            JsonNode value = node == null ? null : node.get(CustomFieldSettings.Key.MULTILINE.jsonName());
            multiline = value != null && value.isBoolean() && value.booleanValue();
        }
        if (CustomFieldSettings.Key.DECIMAL_PLACES.belongsTo(type)) {
            JsonNode value = node == null ? null : node.get(CustomFieldSettings.Key.DECIMAL_PLACES.jsonName());
            decimalPlaces = value != null && value.isIntegralNumber() ? value.intValue() : null;
        }
        return new CustomFieldSettings(multiline, decimalPlaces);
    }
}
