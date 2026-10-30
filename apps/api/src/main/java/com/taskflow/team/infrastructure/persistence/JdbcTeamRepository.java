package com.taskflow.team.infrastructure.persistence;

import com.taskflow.shared.infrastructure.persistence.JdbcValues;
import com.taskflow.team.application.TeamViews.TeamView;
import com.taskflow.team.application.port.TeamRepository;
import com.taskflow.team.domain.Team;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** {@code teams} JDBC 어댑터 (스키마 명세 §2.8). {@code archived_at} 은 P2 예약 컬럼이라 쓰지 않는다(D-044). */
@Repository
public class JdbcTeamRepository implements TeamRepository {

    private static final String COLUMNS = "id, workspace_id, name, description, created_by, version, created_at, updated_at";
    /** 팀 표현 + 구성원 수(PK {@code team_members (team_id, …)} 접두로 센다). */
    private static final String VIEW_SELECT = """
            SELECT t.id, t.workspace_id, t.name, t.description, t.version, t.created_at, t.updated_at,
                   (SELECT COUNT(*) FROM team_members m WHERE m.team_id = t.id) AS member_count
              FROM teams t
            """;

    private final JdbcClient jdbc;

    public JdbcTeamRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void insert(Team team) {
        jdbc.sql("""
                INSERT INTO teams (id, workspace_id, name, description, created_by, archived_at, version, created_at,
                                   updated_at)
                VALUES (:id, :workspaceId, :name, :description, :createdBy, NULL, :version, :createdAt, :updatedAt)
                """)
                .param("id", team.id())
                .param("workspaceId", team.workspaceId())
                .param("name", team.name())
                .param("description", team.description())
                .param("createdBy", team.createdBy())
                .param("version", team.version())
                .param("createdAt", JdbcValues.utc(team.createdAt()))
                .param("updatedAt", JdbcValues.utc(team.updatedAt()))
                .update();
    }

    @Override
    public Optional<Team> findById(UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM teams WHERE id = :id")
                .param("id", id)
                .query(JdbcTeamRepository::mapTeam)
                .optional();
    }

    @Override
    public int countInWorkspace(UUID workspaceId) {
        return jdbc.sql("SELECT COUNT(*) FROM teams WHERE workspace_id = :workspaceId")
                .param("workspaceId", workspaceId)
                .query(Integer.class)
                .single();
    }

    @Override
    public boolean update(UUID id, String name, String description, long expectedVersion, Instant updatedAt) {
        return jdbc.sql("""
                UPDATE teams
                   SET name = :name, description = :description, version = version + 1, updated_at = :updatedAt
                 WHERE id = :id AND version = :version
                """)
                .param("name", name)
                .param("description", description)
                .param("updatedAt", JdbcValues.utc(updatedAt))
                .param("id", id)
                .param("version", expectedVersion)
                .update() == 1;
    }

    @Override
    public OptionalLong findVersion(UUID id) {
        return jdbc.sql("SELECT version FROM teams WHERE id = :id")
                .param("id", id)
                .query(Long.class)
                .optional()
                .map(OptionalLong::of)
                .orElse(OptionalLong.empty());
    }

    @Override
    public Optional<TeamView> findView(UUID id) {
        return jdbc.sql(VIEW_SELECT + " WHERE t.id = :id")
                .param("id", id)
                .query(JdbcTeamRepository::mapView)
                .optional();
    }

    @Override
    public List<TeamView> listInWorkspace(UUID workspaceId) {
        return jdbc.sql(VIEW_SELECT + " WHERE t.workspace_id = :workspaceId ORDER BY t.name, t.id")
                .param("workspaceId", workspaceId)
                .query(JdbcTeamRepository::mapView)
                .list();
    }

    private static Team mapTeam(ResultSet rs, int rowNum) throws SQLException {
        return new Team(JdbcValues.getUuid(rs, "id"), JdbcValues.getUuid(rs, "workspace_id"), rs.getString("name"),
                rs.getString("description"), JdbcValues.getUuid(rs, "created_by"), rs.getLong("version"),
                JdbcValues.getInstant(rs, "created_at"), JdbcValues.getInstant(rs, "updated_at"));
    }

    private static TeamView mapView(ResultSet rs, int rowNum) throws SQLException {
        return new TeamView(JdbcValues.getUuid(rs, "id"), JdbcValues.getUuid(rs, "workspace_id"), rs.getString("name"),
                rs.getString("description"), rs.getInt("member_count"), rs.getLong("version"),
                JdbcValues.getInstant(rs, "created_at"), JdbcValues.getInstant(rs, "updated_at"));
    }
}
