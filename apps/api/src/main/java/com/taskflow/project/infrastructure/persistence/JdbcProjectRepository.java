package com.taskflow.project.infrastructure.persistence;

import com.taskflow.project.application.ProjectViews.ProjectPageQuery;
import com.taskflow.project.application.ProjectViews.ProjectSort;
import com.taskflow.project.application.port.ProjectRepository;
import com.taskflow.project.domain.Project;
import com.taskflow.project.domain.ProjectRole;
import com.taskflow.project.domain.ProjectStatus;
import com.taskflow.shared.application.PageResult;
import com.taskflow.shared.domain.SortDirection;
import com.taskflow.shared.infrastructure.persistence.JdbcValues;
import com.taskflow.workspace.domain.WorkspaceRole;
import com.taskflow.workspace.domain.WorkspaceType;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.StringJoiner;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * {@code projects}·{@code project_settings} JDBC 어댑터 (스키마 명세 §2.10·§2.12). 표현에 필요한 워크스페이스·팀 이름·소유자 표시
 * 이름은 하위 모듈(workspace·team·identity) 테이블을 읽기 전용으로 조인한다(overview §3.4 R1).
 *
 * <h2>접근 조건 — 유효 역할 규칙의 SQL 판 (D-013)</h2>
 * 요청자의 워크스페이스 멤버십({@code vm})으로 프로젝트를 조인하고(워크스페이스 구성원이 아니면 행이 없다), 워크스페이스 OWNER·ADMIN
 * 이거나 명시적 프로젝트 구성원인 행만 남긴다 — {@code ProjectPolicies.effectiveRole} 과 같은 판정이다(둘을 함께 바꾼다). 요청자의
 * 멤버십({@code ix_workspace_members__user_id})에서 출발해 그 워크스페이스의 프로젝트({@code uq_projects__workspace_id_id} 접두)만
 * 보므로 전체 프로젝트를 훑지 않는다.
 */
@Repository
public class JdbcProjectRepository implements ProjectRepository {

    private static final String COLUMNS = """
            p.id, p.workspace_id, p.team_id, p.name, p.description, p.status, p.start_date, p.due_date, p.owner_id,
            p.archived_at, p.version, p.created_at, p.updated_at""";

    /** 요청자({@code :viewerId})의 워크스페이스 멤버십으로 프로젝트를 제한하는 FROM 절. */
    private static final String VIEWER_FROM = """
              FROM projects p
              JOIN workspace_members vm ON vm.workspace_id = p.workspace_id AND vm.user_id = :viewerId
            """;

    /** 유효 역할이 있는가 — 워크스페이스 OWNER·ADMIN(암묵적 MANAGER) 또는 명시적 구성원. */
    private static final String ACCESSIBLE = """
            (vm.role IN ('OWNER', 'ADMIN')
             OR EXISTS (SELECT 1 FROM project_members ap WHERE ap.project_id = p.id AND ap.user_id = :viewerId))""";

    private static final String ROW_SELECT = "SELECT " + COLUMNS + """
            ,
                   w.name AS workspace_name, w.type AS workspace_type, t.name AS team_name,
                   o.display_name AS owner_name,
                   (SELECT COUNT(*) FROM project_members c WHERE c.project_id = p.id) AS member_count,
                   vm.role AS viewer_workspace_role,
                   (SELECT vp.role FROM project_members vp WHERE vp.project_id = p.id AND vp.user_id = :viewerId)
                       AS viewer_project_role
            """ + VIEWER_FROM + """
              JOIN workspaces w ON w.id = p.workspace_id
              JOIN users o ON o.id = p.owner_id
              LEFT JOIN teams t ON t.workspace_id = p.workspace_id AND t.id = p.team_id
            """;

    private final JdbcClient jdbc;

    public JdbcProjectRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void insertWithSettings(Project project) {
        jdbc.sql("""
                INSERT INTO projects (id, workspace_id, team_id, name, description, status, start_date, due_date,
                                      owner_id, archived_at, version, created_at, updated_at)
                VALUES (:id, :workspaceId, :teamId, :name, :description, :status, :startDate, :dueDate, :ownerId,
                        :archivedAt, :version, :createdAt, :updatedAt)
                """)
                .param("id", project.id())
                .param("workspaceId", project.workspaceId())
                .param("teamId", project.teamId())
                .param("name", project.name())
                .param("description", project.description())
                .param("status", project.status().name())
                .param("startDate", project.startDate())
                .param("dueDate", project.dueDate())
                .param("ownerId", project.ownerId())
                .param("archivedAt", JdbcValues.utc(project.archivedAt()))
                .param("version", project.version())
                .param("createdAt", JdbcValues.utc(project.createdAt()))
                .param("updatedAt", JdbcValues.utc(project.updatedAt()))
                .update();
        jdbc.sql("""
                INSERT INTO project_settings (project_id, enforce_transitions, version, created_at, updated_at)
                VALUES (:projectId, 0, 0, :createdAt, :updatedAt)
                """)
                .param("projectId", project.id())
                .param("createdAt", JdbcValues.utc(project.createdAt()))
                .param("updatedAt", JdbcValues.utc(project.updatedAt()))
                .update();
    }

    @Override
    public Optional<Project> findById(UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM projects p WHERE p.id = :id")
                .param("id", id)
                .query((rs, rowNum) -> mapProject(rs))
                .optional();
    }

    @Override
    public OptionalLong findVersion(UUID id) {
        return jdbc.sql("SELECT version FROM projects WHERE id = :id")
                .param("id", id)
                .query(Long.class)
                .optional()
                .map(OptionalLong::of)
                .orElse(OptionalLong.empty());
    }

    @Override
    public boolean lockForUpdate(UUID id) {
        return jdbc.sql("SELECT id FROM projects WHERE id = :id FOR UPDATE")
                .param("id", id)
                .query((rs, rowNum) -> JdbcValues.getUuid(rs, "id"))
                .optional()
                .isPresent();
    }

    @Override
    public boolean lockForShare(UUID id) {
        return jdbc.sql("SELECT id FROM projects WHERE id = :id LOCK IN SHARE MODE")
                .param("id", id)
                .query((rs, rowNum) -> JdbcValues.getUuid(rs, "id"))
                .optional()
                .isPresent();
    }

    @Override
    public boolean update(Project changed, long expectedVersion, Instant updatedAt) {
        return jdbc.sql("""
                UPDATE projects
                   SET team_id = :teamId, name = :name, description = :description, status = :status,
                       start_date = :startDate, due_date = :dueDate, owner_id = :ownerId,
                       version = version + 1, updated_at = :updatedAt
                 WHERE id = :id AND version = :version
                """)
                .param("teamId", changed.teamId())
                .param("name", changed.name())
                .param("description", changed.description())
                .param("status", changed.status().name())
                .param("startDate", changed.startDate())
                .param("dueDate", changed.dueDate())
                .param("ownerId", changed.ownerId())
                .param("updatedAt", JdbcValues.utc(updatedAt))
                .param("id", changed.id())
                .param("version", expectedVersion)
                .update() == 1;
    }

    @Override
    public boolean updateArchivedAt(UUID id, Instant archivedAt, long expectedVersion, Instant updatedAt) {
        return jdbc.sql("""
                UPDATE projects
                   SET archived_at = :archivedAt, version = version + 1, updated_at = :updatedAt
                 WHERE id = :id AND version = :version
                """)
                .param("archivedAt", JdbcValues.utc(archivedAt))
                .param("updatedAt", JdbcValues.utc(updatedAt))
                .param("id", id)
                .param("version", expectedVersion)
                .update() == 1;
    }

    @Override
    public Optional<AccessRow> findAccess(UUID projectId, UUID userId) {
        return jdbc.sql("""
                SELECT p.id, p.workspace_id, w.type AS workspace_type, p.name, p.owner_id, p.archived_at,
                       wm.role AS workspace_role, pm.role AS project_role
                  FROM projects p
                  JOIN workspaces w ON w.id = p.workspace_id
                  LEFT JOIN workspace_members wm ON wm.workspace_id = p.workspace_id AND wm.user_id = :userId
                  LEFT JOIN project_members pm ON pm.project_id = p.id AND pm.user_id = :userId
                 WHERE p.id = :projectId
                """)
                .param("projectId", projectId)
                .param("userId", userId)
                .query((rs, rowNum) -> new AccessRow(JdbcValues.getUuid(rs, "id"), JdbcValues.getUuid(rs, "workspace_id"),
                        WorkspaceType.valueOf(rs.getString("workspace_type")), rs.getString("name"),
                        JdbcValues.getUuid(rs, "owner_id"), JdbcValues.getInstant(rs, "archived_at"),
                        workspaceRole(rs.getString("workspace_role")), projectRole(rs.getString("project_role"))))
                .optional();
    }

    @Override
    public Set<UUID> accessibleIds(UUID userId) {
        return new HashSet<>(jdbc.sql("SELECT p.id " + VIEWER_FROM + " WHERE " + ACCESSIBLE)
                .param("viewerId", userId)
                .query((rs, rowNum) -> JdbcValues.getUuid(rs, "id"))
                .list());
    }

    /** {@link #accessibleIds} 와 같은 FROM·WHERE({@code VIEWER_FROM}·{@code ACCESSIBLE}) — 열만 더 읽는다(P7-T01). */
    @Override
    public List<ScopeRow> accessibleScope(UUID userId) {
        return jdbc.sql("SELECT p.id, p.workspace_id, p.archived_at " + VIEWER_FROM + " WHERE " + ACCESSIBLE)
                .param("viewerId", userId)
                .query((rs, rowNum) -> new ScopeRow(JdbcValues.getUuid(rs, "id"), JdbcValues.getUuid(rs, "workspace_id"),
                        JdbcValues.getInstant(rs, "archived_at")))
                .list();
    }

    @Override
    public Optional<ProjectRow> findRow(UUID projectId, UUID viewerId) {
        return jdbc.sql(ROW_SELECT + " WHERE p.id = :projectId AND " + ACCESSIBLE)
                .param("projectId", projectId)
                .param("viewerId", viewerId)
                .query((rs, rowNum) -> mapRow(rs))
                .optional();
    }

    /**
     * 페이지: 접근 조건 + 필터(워크스페이스·팀·상태·보관·이름 부분 일치) → 정렬(허용 목록의 열만 SQL 에 들어간다 — 문자열 결합에
     * 사용자 입력 없음) → 마지막 키 {@code p.id}(방향은 마지막 정렬 키를 따른다 — D-048 A-22). 날짜 정렬의 null 은 방향과 관계없이
     * 마지막. {@code q} 는 이름 콜레이션(uca1400_ai_ci — 대소문자 무시) LIKE, 특수 문자는 이스케이프한다.
     */
    @Override
    public PageResult<ProjectRow> page(UUID viewerId, ProjectPageQuery query) {
        StringBuilder where = new StringBuilder(" WHERE ").append(ACCESSIBLE)
                .append(query.archived() ? " AND p.archived_at IS NOT NULL" : " AND p.archived_at IS NULL");
        if (query.workspaceId() != null) {
            where.append(" AND p.workspace_id = :workspaceId");
        }
        if (query.teamId() != null) {
            where.append(" AND p.team_id = :teamId");
        }
        if (!query.statuses().isEmpty()) {
            where.append(" AND p.status IN (:statuses)");
        }
        String pattern = null;
        if (query.search() != null) {
            where.append(" AND p.name LIKE :pattern");
            pattern = "%" + escapeLike(query.search()) + "%";
        }
        long total = bind(jdbc.sql("SELECT COUNT(*) " + VIEWER_FROM + where), viewerId, query, pattern)
                .query(Long.class)
                .single();
        List<ProjectRow> items = bind(jdbc.sql(ROW_SELECT + where + orderBy(query.sort())
                        + " LIMIT :limit OFFSET :offset"), viewerId, query, pattern)
                .param("limit", query.size())
                .param("offset", PageResult.offset(query.page(), query.size()))
                .query((rs, rowNum) -> mapRow(rs))
                .list();
        return new PageResult<>(items, query.page(), query.size(), total);
    }

    @Override
    public List<UUID> idsOwnedBy(UUID workspaceId, UUID userId) {
        return jdbc.sql("SELECT id FROM projects WHERE workspace_id = :workspaceId AND owner_id = :userId ORDER BY id")
                .param("workspaceId", workspaceId)
                .param("userId", userId)
                .query((rs, rowNum) -> JdbcValues.getUuid(rs, "id"))
                .list();
    }

    /**
     * 시스템 관리 목록(D-147): 접근 조건 없이 모든 프로젝트 — 워크스페이스·소유자 표시 이름은 읽기 전용 조인(overview §3.4 R1). 순서 고정
     * (워크스페이스 이름 → 워크스페이스 ID — 이름이 같은 개인 워크스페이스의 프로젝트를 섞지 않게 → 프로젝트 이름 → 프로젝트 ID, 마지막 키 ID —
     * README §4). 호출자가 먼저 시스템 관리자인지 확인한다.
     */
    @Override
    public PageResult<AdminProjectRow> adminPage(int page, int size) {
        long total = jdbc.sql("SELECT COUNT(*) FROM projects").query(Long.class).single();
        List<AdminProjectRow> items = jdbc.sql(ADMIN_SELECT + """
                 ORDER BY w.name ASC, w.id ASC, p.name ASC, p.id ASC
                 LIMIT :limit OFFSET :offset""")
                .param("limit", size)
                .param("offset", PageResult.offset(page, size))
                .query(JdbcProjectRepository::mapAdminRow)
                .list();
        return new PageResult<>(items, page, size, total);
    }

    @Override
    public Optional<AdminProjectRow> adminRow(UUID projectId) {
        return jdbc.sql(ADMIN_SELECT + " WHERE p.id = :id")
                .param("id", projectId)
                .query(JdbcProjectRepository::mapAdminRow)
                .optional();
    }

    @Override
    public Optional<AttachmentLimitRow> findAttachmentLimitRow(UUID projectId) {
        return jdbc.sql("""
                SELECT p.id, p.workspace_id, p.version, p.attachment_max_file_size_bytes AS project_max_file_size,
                       w.attachment_max_file_size_bytes AS workspace_max_file_size, w.attachment_quota_bytes AS workspace_quota
                  FROM projects p
                  JOIN workspaces w ON w.id = p.workspace_id
                 WHERE p.id = :id""")
                .param("id", projectId)
                .query((rs, rowNum) -> new AttachmentLimitRow(JdbcValues.getUuid(rs, "id"),
                        JdbcValues.getUuid(rs, "workspace_id"), rs.getLong("version"),
                        nullableLong(rs, "project_max_file_size"), nullableLong(rs, "workspace_max_file_size"),
                        nullableLong(rs, "workspace_quota")))
                .optional();
    }

    @Override
    public OptionalLong maxAttachmentMaxFileSizeInWorkspace(UUID workspaceId) {
        // 집계 한 행 — 설정한 프로젝트가 없으면 MAX 는 NULL(행 매퍼가 null 을 돌려주므로 single() 대신 list())
        List<Long> max = jdbc.sql("""
                SELECT MAX(attachment_max_file_size_bytes) FROM projects WHERE workspace_id = :workspaceId""")
                .param("workspaceId", workspaceId)
                .query((rs, rowNum) -> nullableLong(rs, 1))
                .list();
        return max.isEmpty() || max.get(0) == null ? OptionalLong.empty() : OptionalLong.of(max.get(0));
    }

    @Override
    public boolean updateAttachmentMaxFileSize(UUID id, Long attachmentMaxFileSizeBytes, long expectedVersion,
            Instant updatedAt) {
        return jdbc.sql("""
                UPDATE projects
                   SET attachment_max_file_size_bytes = :maxFileSize, version = version + 1, updated_at = :updatedAt
                 WHERE id = :id AND version = :version""")
                .param("maxFileSize", attachmentMaxFileSizeBytes)
                .param("updatedAt", JdbcValues.utc(updatedAt))
                .param("id", id)
                .param("version", expectedVersion)
                .update() == 1;
    }

    /** 시스템 관리 목록 한 행 — 워크스페이스 설정값은 하위 모듈 테이블 읽기(ADR-001 §3.4, D-148 — 행마다 추가 조회 없음). */
    private static final String ADMIN_SELECT = """
            SELECT p.id, p.name, p.archived_at, p.version, p.attachment_max_file_size_bytes AS project_max_file_size,
                   w.id AS workspace_id, w.name AS workspace_name, w.type AS workspace_type,
                   w.attachment_max_file_size_bytes AS workspace_max_file_size,
                   o.id AS owner_id, o.display_name AS owner_name
              FROM projects p
              JOIN workspaces w ON w.id = p.workspace_id
              JOIN users o ON o.id = p.owner_id
            """;

    private static AdminProjectRow mapAdminRow(ResultSet rs, int rowNum) throws SQLException {
        return new AdminProjectRow(JdbcValues.getUuid(rs, "id"), rs.getString("name"),
                JdbcValues.getInstant(rs, "archived_at"), JdbcValues.getUuid(rs, "workspace_id"),
                rs.getString("workspace_name"), WorkspaceType.valueOf(rs.getString("workspace_type")),
                JdbcValues.getUuid(rs, "owner_id"), rs.getString("owner_name"), rs.getLong("version"),
                nullableLong(rs, "project_max_file_size"), nullableLong(rs, "workspace_max_file_size"));
    }

    private static Long nullableLong(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    private static Long nullableLong(ResultSet rs, int column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    private static JdbcClient.StatementSpec bind(JdbcClient.StatementSpec statement, UUID viewerId,
            ProjectPageQuery query, String pattern) {
        statement = statement.param("viewerId", viewerId);
        if (query.workspaceId() != null) {
            statement = statement.param("workspaceId", query.workspaceId());
        }
        if (query.teamId() != null) {
            statement = statement.param("teamId", query.teamId());
        }
        if (!query.statuses().isEmpty()) {
            statement = statement.param("statuses", query.statuses().stream().map(ProjectStatus::name).toList());
        }
        if (pattern != null) {
            statement = statement.param("pattern", pattern);
        }
        return statement;
    }

    static String orderBy(List<ProjectSort> sort) {
        StringJoiner order = new StringJoiner(", ", " ORDER BY ", "");
        SortDirection last = SortDirection.ASC;
        for (ProjectSort key : sort) {
            String direction = key.direction() == SortDirection.DESC ? " DESC" : " ASC";
            switch (key.field()) {
                case NAME -> order.add("p.name" + direction);
                case STATUS -> order.add(statusRank() + direction);
                case START_DATE -> order.add("p.start_date IS NULL").add("p.start_date" + direction);
                case DUE_DATE -> order.add("p.due_date IS NULL").add("p.due_date" + direction);
                case CREATED_AT -> order.add("p.created_at" + direction);
                case UPDATED_AT -> order.add("p.updated_at" + direction);
                default -> throw new IllegalArgumentException("정렬 필드: " + key.field());
            }
            last = key.direction();
        }
        order.add("p.id" + (last == SortDirection.DESC ? " DESC" : " ASC"));
        return order.toString();
    }

    /** 계약 {@code ProjectStatus} 의 나열 순서(PLANNED < ACTIVE < ON_HOLD < COMPLETED < CANCELLED). */
    private static String statusRank() {
        StringBuilder rank = new StringBuilder("CASE p.status");
        for (ProjectStatus status : ProjectStatus.values()) {
            rank.append(" WHEN '").append(status.name()).append("' THEN ").append(status.ordinal());
        }
        return rank.append(" END").toString();
    }

    /** LIKE 의 특수 문자(\ % _)를 기본 이스케이프 문자(\)로 감싼다. */
    static String escapeLike(String text) {
        return text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private static Project mapProject(ResultSet rs) throws SQLException {
        return new Project(JdbcValues.getUuid(rs, "id"), JdbcValues.getUuid(rs, "workspace_id"),
                JdbcValues.getUuid(rs, "team_id"), rs.getString("name"), rs.getString("description"),
                ProjectStatus.valueOf(rs.getString("status")), JdbcValues.getLocalDate(rs, "start_date"),
                JdbcValues.getLocalDate(rs, "due_date"), JdbcValues.getUuid(rs, "owner_id"),
                JdbcValues.getInstant(rs, "archived_at"), rs.getLong("version"), JdbcValues.getInstant(rs, "created_at"),
                JdbcValues.getInstant(rs, "updated_at"));
    }

    private static ProjectRow mapRow(ResultSet rs) throws SQLException {
        return new ProjectRow(mapProject(rs), rs.getString("workspace_name"),
                WorkspaceType.valueOf(rs.getString("workspace_type")), rs.getString("team_name"),
                rs.getString("owner_name"), rs.getInt("member_count"),
                workspaceRole(rs.getString("viewer_workspace_role")), projectRole(rs.getString("viewer_project_role")));
    }

    private static WorkspaceRole workspaceRole(String value) {
        return value == null ? null : WorkspaceRole.valueOf(value);
    }

    private static ProjectRole projectRole(String value) {
        return value == null ? null : ProjectRole.valueOf(value);
    }
}
