package com.taskflow.workspace.infrastructure.persistence;

import com.taskflow.shared.application.PageResult;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.domain.SortDirection;
import com.taskflow.shared.infrastructure.persistence.JdbcValues;
import com.taskflow.workspace.application.WorkspaceViews.MemberPageQuery;
import com.taskflow.workspace.application.WorkspaceViews.MemberSort;
import com.taskflow.workspace.application.WorkspaceViews.WorkspaceMemberView;
import com.taskflow.workspace.application.port.WorkspaceMemberRepository;
import com.taskflow.workspace.domain.WorkspaceMember;
import com.taskflow.workspace.domain.WorkspaceRole;
import com.taskflow.workspace.domain.WorkspaceType;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.StringJoiner;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * {@code workspace_members} JDBC 어댑터 (스키마 명세 §2.7). 구성원 표현의 이메일·표시 이름은 하위 모듈(identity) 테이블
 * {@code users} 를 읽기 전용으로 조인한다(overview §3.4 R1 — 표시·필터·정렬 목적).
 */
@Repository
public class JdbcWorkspaceMemberRepository implements WorkspaceMemberRepository {

    private static final String MEMBER_COLUMNS = "workspace_id, user_id, workspace_type, role, version, joined_at, updated_at";
    private static final String VIEW_SELECT = """
            SELECT wm.user_id, u.email, u.display_name, wm.role, wm.joined_at, wm.version
              FROM workspace_members wm
              JOIN users u ON u.id = wm.user_id
            """;

    private final JdbcClient jdbc;

    public JdbcWorkspaceMemberRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void insert(WorkspaceMember member) {
        try {
            jdbc.sql("""
                    INSERT INTO workspace_members (workspace_id, user_id, workspace_type, role, version, joined_at,
                                                   updated_at)
                    VALUES (:workspaceId, :userId, :workspaceType, :role, :version, :joinedAt, :updatedAt)
                    """)
                    .param("workspaceId", member.workspaceId())
                    .param("userId", member.userId())
                    .param("workspaceType", member.workspaceType().name())
                    .param("role", member.role().name())
                    .param("version", member.version())
                    .param("joinedAt", JdbcValues.utc(member.joinedAt()))
                    .param("updatedAt", JdbcValues.utc(member.updatedAt()))
                    .update();
        } catch (DataIntegrityViolationException e) {
            // 워크스페이스 행 잠금 뒤에 검사하므로 정상 경로에서는 오지 않는다 — 방어(기본 키 = 같은 사람의 중복 멤버십).
            String message = e.getMostSpecificCause().getMessage();
            if (message != null && message.contains("PRIMARY")) {
                throw new DomainException(ErrorCode.MEMBER_ALREADY_EXISTS, ErrorCode.MEMBER_ALREADY_EXISTS.defaultDetail());
            }
            throw e;
        }
    }

    @Override
    public Optional<WorkspaceMember> find(UUID workspaceId, UUID userId) {
        return jdbc.sql("SELECT " + MEMBER_COLUMNS
                        + " FROM workspace_members WHERE workspace_id = :workspaceId AND user_id = :userId")
                .param("workspaceId", workspaceId)
                .param("userId", userId)
                .query(JdbcWorkspaceMemberRepository::mapMember)
                .optional();
    }

    @Override
    public int countMembers(UUID workspaceId) {
        return jdbc.sql("SELECT COUNT(*) FROM workspace_members WHERE workspace_id = :workspaceId")
                .param("workspaceId", workspaceId)
                .query(Integer.class)
                .single();
    }

    @Override
    public int countOwners(UUID workspaceId) {
        return jdbc.sql("SELECT COUNT(*) FROM workspace_members WHERE workspace_id = :workspaceId AND role = 'OWNER'")
                .param("workspaceId", workspaceId)
                .query(Integer.class)
                .single();
    }

    @Override
    public int countWorkspacesOf(UUID userId) {
        return jdbc.sql("SELECT COUNT(*) FROM workspace_members WHERE user_id = :userId")
                .param("userId", userId)
                .query(Integer.class)
                .single();
    }

    @Override
    public Set<UUID> workspaceIdsOf(UUID userId) {
        return new HashSet<>(jdbc.sql("SELECT workspace_id FROM workspace_members WHERE user_id = :userId")
                .param("userId", userId)
                .query((rs, rowNum) -> JdbcValues.getUuid(rs, "workspace_id"))
                .list());
    }

    @Override
    public boolean updateRole(UUID workspaceId, UUID userId, WorkspaceRole role, long expectedVersion,
            Instant updatedAt) {
        return jdbc.sql("""
                UPDATE workspace_members
                   SET role = :role, version = version + 1, updated_at = :updatedAt
                 WHERE workspace_id = :workspaceId AND user_id = :userId AND version = :version
                """)
                .param("role", role.name())
                .param("updatedAt", JdbcValues.utc(updatedAt))
                .param("workspaceId", workspaceId)
                .param("userId", userId)
                .param("version", expectedVersion)
                .update() == 1;
    }

    @Override
    public boolean delete(UUID workspaceId, UUID userId) {
        return jdbc.sql("DELETE FROM workspace_members WHERE workspace_id = :workspaceId AND user_id = :userId")
                .param("workspaceId", workspaceId)
                .param("userId", userId)
                .update() == 1;
    }

    @Override
    public Optional<WorkspaceMemberView> findView(UUID workspaceId, UUID userId) {
        return jdbc.sql(VIEW_SELECT + " WHERE wm.workspace_id = :workspaceId AND wm.user_id = :userId")
                .param("workspaceId", workspaceId)
                .param("userId", userId)
                .query(JdbcWorkspaceMemberRepository::mapView)
                .optional();
    }

    /**
     * 페이지: {@code q} 는 표시 이름(콜레이션 uca1400_ai_ci — 대소문자·악센트 무시)과 이메일(소문자 저장 — 검색어도 소문자로) 부분
     * 일치, LIKE 특수 문자는 이스케이프한다. 정렬은 허용 목록의 열만 SQL 에 들어가고(문자열 결합에 사용자 입력 없음) 마지막 키는
     * 사용자 ID — 방향은 마지막 정렬 키를 따른다(D-048 A-22).
     */
    @Override
    public PageResult<WorkspaceMemberView> page(UUID workspaceId, MemberPageQuery query) {
        String where = " WHERE wm.workspace_id = :workspaceId";
        String pattern = null;
        String emailPattern = null;
        if (query.search() != null) {
            where += " AND (u.display_name LIKE :pattern OR u.email LIKE :emailPattern)";
            String escaped = escapeLike(query.search());
            pattern = "%" + escaped + "%";
            emailPattern = "%" + escaped.toLowerCase(Locale.ROOT) + "%";
        }
        long total = bind(jdbc.sql("SELECT COUNT(*) FROM workspace_members wm JOIN users u ON u.id = wm.user_id" + where),
                workspaceId, pattern, emailPattern)
                .query(Long.class)
                .single();
        List<WorkspaceMemberView> items = bind(jdbc.sql(VIEW_SELECT + where + orderBy(query.sort())
                        + " LIMIT :limit OFFSET :offset"), workspaceId, pattern, emailPattern)
                .param("limit", query.size())
                .param("offset", PageResult.offset(query.page(), query.size()))
                .query(JdbcWorkspaceMemberRepository::mapView)
                .list();
        return new PageResult<>(items, query.page(), query.size(), total);
    }

    private static JdbcClient.StatementSpec bind(JdbcClient.StatementSpec statement, UUID workspaceId, String pattern,
            String emailPattern) {
        statement = statement.param("workspaceId", workspaceId);
        if (pattern != null) {
            statement = statement.param("pattern", pattern).param("emailPattern", emailPattern);
        }
        return statement;
    }

    static String orderBy(List<MemberSort> sort) {
        StringJoiner order = new StringJoiner(", ", " ORDER BY ", "");
        SortDirection last = SortDirection.ASC;
        for (MemberSort key : sort) {
            String column = switch (key.field()) {
                case DISPLAY_NAME -> "u.display_name";
                case EMAIL -> "u.email";
                case JOINED_AT -> "wm.joined_at";
            };
            order.add(column + (key.direction() == SortDirection.DESC ? " DESC" : " ASC"));
            last = key.direction();
        }
        order.add("wm.user_id" + (last == SortDirection.DESC ? " DESC" : " ASC"));
        return order.toString();
    }

    /** LIKE 의 특수 문자(\ % _)를 기본 이스케이프 문자(\)로 감싼다. */
    static String escapeLike(String text) {
        return text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private static WorkspaceMember mapMember(ResultSet rs, int rowNum) throws SQLException {
        return new WorkspaceMember(JdbcValues.getUuid(rs, "workspace_id"), JdbcValues.getUuid(rs, "user_id"),
                WorkspaceType.valueOf(rs.getString("workspace_type")), WorkspaceRole.valueOf(rs.getString("role")),
                rs.getLong("version"), JdbcValues.getInstant(rs, "joined_at"), JdbcValues.getInstant(rs, "updated_at"));
    }

    private static WorkspaceMemberView mapView(ResultSet rs, int rowNum) throws SQLException {
        return new WorkspaceMemberView(JdbcValues.getUuid(rs, "user_id"), rs.getString("email"),
                rs.getString("display_name"), WorkspaceRole.valueOf(rs.getString("role")),
                JdbcValues.getInstant(rs, "joined_at"), rs.getLong("version"));
    }
}
