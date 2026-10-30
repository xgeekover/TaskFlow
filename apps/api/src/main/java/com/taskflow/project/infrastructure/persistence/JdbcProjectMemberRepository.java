package com.taskflow.project.infrastructure.persistence;

import com.taskflow.project.application.ProjectViews.ProjectMemberView;
import com.taskflow.project.application.port.ProjectMemberRepository;
import com.taskflow.project.domain.ProjectMember;
import com.taskflow.project.domain.ProjectRole;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.infrastructure.persistence.JdbcValues;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * {@code project_members} JDBC 어댑터 (스키마 명세 §2.11). 구성원 표현의 이메일·표시 이름은 하위 모듈(identity) 테이블
 * {@code users} 를 읽기 전용으로 조인한다(overview §3.4 R1).
 */
@Repository
public class JdbcProjectMemberRepository implements ProjectMemberRepository {

    private static final String MEMBER_COLUMNS = "project_id, user_id, workspace_id, role, version, joined_at, updated_at";
    private static final String VIEW_SELECT = """
            SELECT pm.user_id, u.email, u.display_name, pm.role, pm.joined_at, pm.version
              FROM project_members pm
              JOIN users u ON u.id = pm.user_id
            """;
    /** 한 번에 묶어 보내는 IN 목록의 크기(팀 일괄 추가 — 팀 구성원은 워크스페이스 구성원 1,000 이하). */
    private static final int IN_CHUNK = 500;

    private final JdbcClient jdbc;

    public JdbcProjectMemberRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void insert(ProjectMember member) {
        try {
            jdbc.sql("""
                    INSERT INTO project_members (project_id, user_id, workspace_id, role, version, joined_at, updated_at)
                    VALUES (:projectId, :userId, :workspaceId, :role, :version, :joinedAt, :updatedAt)
                    """)
                    .param("projectId", member.projectId())
                    .param("userId", member.userId())
                    .param("workspaceId", member.workspaceId())
                    .param("role", member.role().name())
                    .param("version", member.version())
                    .param("joinedAt", JdbcValues.utc(member.joinedAt()))
                    .param("updatedAt", JdbcValues.utc(member.updatedAt()))
                    .update();
        } catch (DataIntegrityViolationException e) {
            // 프로젝트 행 잠금 뒤에 검사하므로 정상 경로에서는 오지 않는다 — 방어(기본 키 = 같은 사람의 중복 멤버십).
            String message = e.getMostSpecificCause().getMessage();
            if (message != null && message.contains("PRIMARY")) {
                throw new DomainException(ErrorCode.MEMBER_ALREADY_EXISTS, ErrorCode.MEMBER_ALREADY_EXISTS.defaultDetail());
            }
            throw e;
        }
    }

    @Override
    public Optional<ProjectMember> find(UUID projectId, UUID userId) {
        return jdbc.sql("SELECT " + MEMBER_COLUMNS + " FROM project_members WHERE project_id = :projectId AND user_id = :userId")
                .param("projectId", projectId)
                .param("userId", userId)
                .query(JdbcProjectMemberRepository::mapMember)
                .optional();
    }

    @Override
    public int count(UUID projectId) {
        return jdbc.sql("SELECT COUNT(*) FROM project_members WHERE project_id = :projectId")
                .param("projectId", projectId)
                .query(Integer.class)
                .single();
    }

    @Override
    public Set<UUID> memberIdsAmong(UUID projectId, Collection<UUID> userIds) {
        Set<UUID> found = new HashSet<>();
        List<UUID> ids = List.copyOf(userIds);
        for (int from = 0; from < ids.size(); from += IN_CHUNK) {
            List<UUID> chunk = ids.subList(from, Math.min(ids.size(), from + IN_CHUNK));
            found.addAll(jdbc.sql("""
                    SELECT user_id FROM project_members WHERE project_id = :projectId AND user_id IN (:userIds)
                    """)
                    .param("projectId", projectId)
                    .param("userIds", chunk)
                    .query((rs, rowNum) -> JdbcValues.getUuid(rs, "user_id"))
                    .list());
        }
        return found;
    }

    @Override
    public boolean updateRole(UUID projectId, UUID userId, ProjectRole role, long expectedVersion, Instant updatedAt) {
        return jdbc.sql("""
                UPDATE project_members
                   SET role = :role, version = version + 1, updated_at = :updatedAt
                 WHERE project_id = :projectId AND user_id = :userId AND version = :version
                """)
                .param("role", role.name())
                .param("updatedAt", JdbcValues.utc(updatedAt))
                .param("projectId", projectId)
                .param("userId", userId)
                .param("version", expectedVersion)
                .update() == 1;
    }

    @Override
    public boolean delete(UUID projectId, UUID userId) {
        return jdbc.sql("DELETE FROM project_members WHERE project_id = :projectId AND user_id = :userId")
                .param("projectId", projectId)
                .param("userId", userId)
                .update() == 1;
    }

    @Override
    public List<UUID> projectIdsOf(UUID workspaceId, UUID userId) {
        return jdbc.sql("""
                SELECT project_id FROM project_members
                 WHERE workspace_id = :workspaceId AND user_id = :userId
                 ORDER BY project_id
                """)
                .param("workspaceId", workspaceId)
                .param("userId", userId)
                .query((rs, rowNum) -> JdbcValues.getUuid(rs, "project_id"))
                .list();
    }

    @Override
    public Optional<ProjectMemberView> findView(UUID projectId, UUID userId) {
        return jdbc.sql(VIEW_SELECT + " WHERE pm.project_id = :projectId AND pm.user_id = :userId")
                .param("projectId", projectId)
                .param("userId", userId)
                .query(JdbcProjectMemberRepository::mapView)
                .optional();
    }

    @Override
    public List<ProjectMemberView> list(UUID projectId) {
        return jdbc.sql(VIEW_SELECT + " WHERE pm.project_id = :projectId ORDER BY u.display_name, pm.user_id")
                .param("projectId", projectId)
                .query(JdbcProjectMemberRepository::mapView)
                .list();
    }

    private static ProjectMember mapMember(ResultSet rs, int rowNum) throws SQLException {
        return new ProjectMember(JdbcValues.getUuid(rs, "project_id"), JdbcValues.getUuid(rs, "user_id"),
                JdbcValues.getUuid(rs, "workspace_id"), ProjectRole.valueOf(rs.getString("role")), rs.getLong("version"),
                JdbcValues.getInstant(rs, "joined_at"), JdbcValues.getInstant(rs, "updated_at"));
    }

    private static ProjectMemberView mapView(ResultSet rs, int rowNum) throws SQLException {
        return new ProjectMemberView(JdbcValues.getUuid(rs, "user_id"), rs.getString("email"),
                rs.getString("display_name"), ProjectRole.valueOf(rs.getString("role")),
                JdbcValues.getInstant(rs, "joined_at"), rs.getLong("version"));
    }
}
