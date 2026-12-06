package com.taskflow.migration;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.UUID;

/**
 * 제약 테스트용 최소 데이터 생성기 — 한 연결(한 트랜잭션) 안에서 행을 만든다. 모든 값은 마이그레이션의 CHECK 를 통과하는
 * "올바른 데이터"이고, 테스트는 여기서 만든 세계에 잘못된 행을 하나씩 넣어 본다.
 *
 * <p>ID 는 무작위 UUID(제약은 버전을 보지 않는다), 이메일은 ID 로 유일하게 만든다 — 같은 싱글턴 DB 를 쓰는 다른 테스트와
 * 겹치지 않게. 시각은 고정 문자열(UTC 의미)이다.
 */
final class Fixture {

    static final String TS = "2026-10-25 00:00:00";
    /** {@code position}·{@code wbs_position} 의 간격(명세 §4·D-130) — 픽스처는 두 컬럼에 같은 값을 넣는다(형제 순서 = 만든 순서). */
    static final long POSITION_GAP = 65_536L;

    private final Connection connection;
    private long nextPosition = POSITION_GAP;

    Fixture(Connection connection) {
        this.connection = connection;
    }

    static UUID newId() {
        return UUID.randomUUID();
    }

    int exec(String sql, Object... args) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            bind(statement, args);
            return statement.executeUpdate();
        }
    }

    long count(String sql, Object... args) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            bind(statement, args);
            try (ResultSet rs = statement.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    static void bind(PreparedStatement statement, Object... args) throws SQLException {
        for (int i = 0; i < args.length; i++) {
            Object value = args[i];
            if (value == null) {
                statement.setNull(i + 1, Types.NULL);
            } else if (value instanceof UUID uuid) {
                statement.setString(i + 1, uuid.toString());
            } else {
                statement.setObject(i + 1, value);
            }
        }
    }

    // ---------------------------------------------------------------- identity · workspace · team

    UUID user() throws SQLException {
        UUID id = newId();
        exec("INSERT INTO users (id, email, password_hash, display_name, created_at, updated_at) VALUES (?, ?, '{bcrypt}x', 'Tester', ?, ?)",
                id, "u-" + id + "@example.com", TS, TS);
        return id;
    }

    /** PERSONAL 워크스페이스만 만든다(구성원 없음). */
    UUID personalWorkspaceWithoutMember(UUID owner) throws SQLException {
        UUID id = newId();
        exec("INSERT INTO workspaces (id, type, name, created_by, created_at, updated_at) VALUES (?, 'PERSONAL', 'Personal', ?, ?, ?)",
                id, owner, TS, TS);
        return id;
    }

    /** 가입 트랜잭션처럼 PERSONAL 워크스페이스 + 소유자 OWNER 멤버십. */
    UUID personalWorkspace(UUID owner) throws SQLException {
        UUID id = personalWorkspaceWithoutMember(owner);
        exec("INSERT INTO workspace_members (workspace_id, user_id, workspace_type, role, joined_at, updated_at) VALUES (?, ?, 'PERSONAL', 'OWNER', ?, ?)",
                id, owner, TS, TS);
        return id;
    }

    UUID teamWorkspace(UUID owner) throws SQLException {
        UUID id = newId();
        exec("INSERT INTO workspaces (id, type, name, created_by, created_at, updated_at) VALUES (?, 'TEAM', 'Team', ?, ?, ?)",
                id, owner, TS, TS);
        exec("INSERT INTO workspace_members (workspace_id, user_id, workspace_type, role, joined_at, updated_at) VALUES (?, ?, 'TEAM', 'OWNER', ?, ?)",
                id, owner, TS, TS);
        return id;
    }

    void addWorkspaceMember(UUID workspace, UUID user, String role) throws SQLException {
        exec("INSERT INTO workspace_members (workspace_id, user_id, workspace_type, role, joined_at, updated_at) VALUES (?, ?, 'TEAM', ?, ?, ?)",
                workspace, user, role, TS, TS);
    }

    UUID team(UUID workspace, UUID createdBy) throws SQLException {
        UUID id = newId();
        exec("INSERT INTO teams (id, workspace_id, name, created_by, created_at, updated_at) VALUES (?, ?, 'Team', ?, ?, ?)",
                id, workspace, createdBy, TS, TS);
        return id;
    }

    void addTeamMember(UUID team, UUID workspace, UUID user) throws SQLException {
        exec("INSERT INTO team_members (team_id, user_id, workspace_id, joined_at) VALUES (?, ?, ?, ?)", team, user, workspace, TS);
    }

    // ---------------------------------------------------------------- project · workflow

    /** 프로젝트 생성 트랜잭션처럼 프로젝트 + 소유자 MANAGER 멤버십 + 설정 행. */
    UUID project(UUID workspace, UUID owner) throws SQLException {
        UUID id = newId();
        exec("INSERT INTO projects (id, workspace_id, name, owner_id, created_at, updated_at) VALUES (?, ?, 'Project', ?, ?, ?)",
                id, workspace, owner, TS, TS);
        addProjectMember(id, workspace, owner, "MANAGER");
        exec("INSERT INTO project_settings (project_id, created_at, updated_at) VALUES (?, ?, ?)", id, TS, TS);
        return id;
    }

    void addProjectMember(UUID project, UUID workspace, UUID user, String role) throws SQLException {
        exec("INSERT INTO project_members (project_id, user_id, workspace_id, role, joined_at, updated_at) VALUES (?, ?, ?, ?, ?, ?)",
                project, user, workspace, role, TS, TS);
    }

    UUID status(UUID project, String category, boolean isDefault, int position) throws SQLException {
        UUID id = newId();
        exec("INSERT INTO workflow_statuses (id, project_id, category, name_ko, name_en, position, is_default, created_at, updated_at) "
                        + "VALUES (?, ?, ?, '상태', 'Status', ?, ?, ?, ?)",
                id, project, category, position, isDefault, TS, TS);
        return id;
    }

    // ---------------------------------------------------------------- task

    UUID task(UUID project, UUID status, String category, UUID createdBy) throws SQLException {
        UUID id = newId();
        long position = nextPosition();
        exec("INSERT INTO tasks (id, project_id, status_id, status_category, title, position, wbs_position, completed_at, created_by, created_at, updated_at) "
                        + "VALUES (?, ?, ?, ?, 'Task', ?, ?, ?, ?, ?, ?)",
                id, project, status, category, position, position, "DONE".equals(category) ? TS : null, createdBy, TS, TS);
        return id;
    }

    UUID subtask(UUID project, UUID parent, UUID status, String category, UUID createdBy) throws SQLException {
        UUID id = newId();
        long position = nextPosition();
        exec("INSERT INTO tasks (id, project_id, parent_task_id, status_id, status_category, title, position, wbs_position, completed_at, created_by, created_at, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?, 'Subtask', ?, ?, ?, ?, ?, ?)",
                id, project, parent, status, category, position, position, "DONE".equals(category) ? TS : null, createdBy, TS, TS);
        return id;
    }

    long nextPosition() {
        long value = nextPosition;
        nextPosition += POSITION_GAP;
        return value;
    }

    // ---------------------------------------------------------------- custom fields · milestone · comments

    UUID field(UUID project, String fieldKey, String fieldType) throws SQLException {
        UUID id = newId();
        exec("INSERT INTO custom_field_definitions (id, project_id, field_key, name, field_type, position, created_at, updated_at) "
                        + "VALUES (?, ?, ?, 'Field', ?, 0, ?, ?)",
                id, project, fieldKey, fieldType, TS, TS);
        return id;
    }

    UUID option(UUID field) throws SQLException {
        UUID id = newId();
        exec("INSERT INTO custom_field_options (id, field_id, label, position, created_at, updated_at) VALUES (?, ?, 'Option', 0, ?, ?)",
                id, field, TS, TS);
        return id;
    }

    UUID milestone(UUID project) throws SQLException {
        UUID id = newId();
        exec("INSERT INTO milestones (id, project_id, name, due_date, created_at, updated_at) VALUES (?, ?, 'Milestone', '2026-12-01', ?, ?)",
                id, project, TS, TS);
        return id;
    }

    UUID comment(UUID task, UUID author, UUID parentComment) throws SQLException {
        UUID id = newId();
        exec("INSERT INTO task_comments (id, task_id, parent_comment_id, author_id, body, created_at, updated_at) VALUES (?, ?, ?, ?, '댓글', ?, ?)",
                id, task, parentComment, author, TS, TS);
        return id;
    }
}
