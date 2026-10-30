package com.taskflow.team.infrastructure.persistence;

import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.infrastructure.persistence.JdbcValues;
import com.taskflow.team.application.TeamViews.TeamMemberView;
import com.taskflow.team.application.port.TeamMemberRepository;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * {@code team_members} JDBC 어댑터 (스키마 명세 §2.9). 구성원 표현의 이메일·표시 이름은 하위 모듈(identity) 테이블 {@code users}
 * 를 읽기 전용으로 조인한다(overview §3.4 R1).
 */
@Repository
public class JdbcTeamMemberRepository implements TeamMemberRepository {

    private static final String VIEW_SELECT = """
            SELECT tm.user_id, u.email, u.display_name, tm.joined_at
              FROM team_members tm
              JOIN users u ON u.id = tm.user_id
            """;

    private final JdbcClient jdbc;

    public JdbcTeamMemberRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void insert(UUID teamId, UUID userId, UUID workspaceId, Instant joinedAt) {
        try {
            jdbc.sql("""
                    INSERT INTO team_members (team_id, user_id, workspace_id, joined_at)
                    VALUES (:teamId, :userId, :workspaceId, :joinedAt)
                    """)
                    .param("teamId", teamId)
                    .param("userId", userId)
                    .param("workspaceId", workspaceId)
                    .param("joinedAt", JdbcValues.utc(joinedAt))
                    .update();
        } catch (DataIntegrityViolationException e) {
            // 미리 본 중복 검사를 지나친 동시 추가 — 기본 키(같은 팀·같은 사람) 위반만 409 로 바꾼다.
            String message = e.getMostSpecificCause().getMessage();
            if (message != null && message.contains("PRIMARY")) {
                throw new DomainException(ErrorCode.MEMBER_ALREADY_EXISTS, ErrorCode.MEMBER_ALREADY_EXISTS.defaultDetail());
            }
            throw e;
        }
    }

    @Override
    public boolean exists(UUID teamId, UUID userId) {
        return jdbc.sql("SELECT COUNT(*) FROM team_members WHERE team_id = :teamId AND user_id = :userId")
                .param("teamId", teamId)
                .param("userId", userId)
                .query(Integer.class)
                .single() > 0;
    }

    @Override
    public boolean delete(UUID teamId, UUID userId) {
        return jdbc.sql("DELETE FROM team_members WHERE team_id = :teamId AND user_id = :userId")
                .param("teamId", teamId)
                .param("userId", userId)
                .update() == 1;
    }

    @Override
    public int deleteAllInWorkspace(UUID workspaceId, UUID userId) {
        return jdbc.sql("DELETE FROM team_members WHERE workspace_id = :workspaceId AND user_id = :userId")
                .param("workspaceId", workspaceId)
                .param("userId", userId)
                .update();
    }

    @Override
    public Optional<TeamMemberView> findView(UUID teamId, UUID userId) {
        return jdbc.sql(VIEW_SELECT + " WHERE tm.team_id = :teamId AND tm.user_id = :userId")
                .param("teamId", teamId)
                .param("userId", userId)
                .query(JdbcTeamMemberRepository::mapView)
                .optional();
    }

    @Override
    public List<TeamMemberView> list(UUID teamId) {
        return jdbc.sql(VIEW_SELECT + " WHERE tm.team_id = :teamId ORDER BY u.display_name, tm.user_id")
                .param("teamId", teamId)
                .query(JdbcTeamMemberRepository::mapView)
                .list();
    }

    @Override
    public List<UUID> memberIds(UUID teamId) {
        return jdbc.sql("SELECT user_id FROM team_members WHERE team_id = :teamId ORDER BY user_id")
                .param("teamId", teamId)
                .query((rs, rowNum) -> JdbcValues.getUuid(rs, "user_id"))
                .list();
    }

    private static TeamMemberView mapView(ResultSet rs, int rowNum) throws SQLException {
        return new TeamMemberView(JdbcValues.getUuid(rs, "user_id"), rs.getString("email"), rs.getString("display_name"),
                JdbcValues.getInstant(rs, "joined_at"));
    }
}
