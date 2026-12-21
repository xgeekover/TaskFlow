package com.taskflow.migration;

import static org.assertj.core.api.Assertions.assertThat;

import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 계정·워크스페이스·팀·프로젝트 멤버십 불변식 (erd-v1 §4 INV-01~07, 29~32, 36). */
class IdentityWorkspaceConstraintsTest extends ConstraintTestSupport {

    private static final String TS = Fixture.TS;

    @Test
    @DisplayName("INV-01: 사용자당 PERSONAL 워크스페이스는 최대 1개, TEAM 은 여러 개")
    void onePersonalWorkspacePerUser() throws Exception {
        UUID user = fx.user();
        fx.personalWorkspace(user);
        fx.teamWorkspace(user);
        fx.teamWorkspace(user);

        rejects(DUPLICATE_KEY, "uq_workspaces__personal_owner_id",
                "INSERT INTO workspaces (id, type, name, created_by, created_at, updated_at) VALUES (?, 'PERSONAL', 'Again', ?, ?, ?)",
                Fixture.newId(), user, TS, TS);
    }

    @Test
    @DisplayName("INV-02: PERSONAL 워크스페이스 구성원은 OWNER 1명뿐 (2번째 구성원·타입 위장·비OWNER 거부)")
    void personalWorkspaceHasOnlyItsOwner() throws Exception {
        UUID owner = fx.user();
        UUID stranger = fx.user();
        UUID personal = fx.personalWorkspace(owner);

        rejects(DUPLICATE_KEY, "uq_workspace_members__personal_workspace_id",
                "INSERT INTO workspace_members (workspace_id, user_id, workspace_type, role, joined_at, updated_at) VALUES (?, ?, 'PERSONAL', 'OWNER', ?, ?)",
                personal, stranger, TS, TS);
        rejects(NO_REFERENCED_ROW, "fk_workspace_members__workspaces",
                "INSERT INTO workspace_members (workspace_id, user_id, workspace_type, role, joined_at, updated_at) VALUES (?, ?, 'TEAM', 'MEMBER', ?, ?)",
                personal, stranger, TS, TS);

        UUID emptyPersonal = fx.personalWorkspaceWithoutMember(stranger);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_workspace_members__personal_owner_only",
                "INSERT INTO workspace_members (workspace_id, user_id, workspace_type, role, joined_at, updated_at) VALUES (?, ?, 'PERSONAL', 'MEMBER', ?, ?)",
                emptyPersonal, stranger, TS, TS);
        ok("INSERT INTO workspace_members (workspace_id, user_id, workspace_type, role, joined_at, updated_at) VALUES (?, ?, 'PERSONAL', 'OWNER', ?, ?)",
                emptyPersonal, stranger, TS, TS);
    }

    @Test
    @DisplayName("INV-03: 구성원이 있는 워크스페이스의 type 은 바꿀 수 없다")
    void workspaceTypeIsFrozenWhileMembersExist() throws Exception {
        UUID owner = fx.user();
        UUID personal = fx.personalWorkspace(owner);
        UUID team = fx.teamWorkspace(owner);

        rejects(ROW_IS_REFERENCED, "fk_workspace_members__workspaces", "UPDATE workspaces SET type = 'TEAM' WHERE id = ?", personal);
        rejects(ROW_IS_REFERENCED, "fk_workspace_members__workspaces", "UPDATE workspaces SET type = 'PERSONAL' WHERE id = ?", team);
        ok("UPDATE workspaces SET name = 'Renamed', version = version + 1 WHERE id = ?", team);
    }

    @Test
    @DisplayName("INV-49: 첨부 한도 설정값(V12, D-148)은 NULL 이거나 1 MiB 이상·1 MiB 의 배수 — 워크스페이스 둘·프로젝트 하나")
    void attachmentLimitSettingsAreNullOrWholeMebibytes() throws Exception {
        UUID owner = fx.user();
        UUID workspace = fx.teamWorkspace(owner);
        UUID project = fx.project(workspace, owner);
        String[][] columns = {
                {"workspaces", "attachment_max_file_size_bytes", "ck_workspaces__attachment_max_file_size_bytes"},
                {"workspaces", "attachment_quota_bytes", "ck_workspaces__attachment_quota_bytes"},
                {"projects", "attachment_max_file_size_bytes", "ck_projects__attachment_max_file_size_bytes"}};
        for (String[] column : columns) {
            UUID id = "workspaces".equals(column[0]) ? workspace : project;
            String update = "UPDATE " + column[0] + " SET " + column[1] + " = ? WHERE id = ?";
            assertThat(count("SELECT COUNT(*) FROM " + column[0] + " WHERE id = ? AND " + column[1] + " IS NULL", id))
                    .as("기본값 NULL — 기존 행은 서버 값을 따른다").isEqualTo(1);
            rejects(CHECK_CONSTRAINT_FAILED, column[2], update, 1_048_575L, id);
            rejects(CHECK_CONSTRAINT_FAILED, column[2], update, 1_048_577L, id);
            rejects(CHECK_CONSTRAINT_FAILED, column[2], update, 0L, id);
            rejects(CHECK_CONSTRAINT_FAILED, column[2], update, -1_048_576L, id);
            ok(update, 1_048_576L, id);
            ok(update, 20L * 1_048_576L, id);
            ok("UPDATE " + column[0] + " SET " + column[1] + " = NULL WHERE id = ?", id);
        }
    }

    @Test
    @DisplayName("INV-04: 팀 구성원은 같은 워크스페이스의 구성원이어야 한다")
    void teamMembersBelongToTheTeamsWorkspace() throws Exception {
        UUID owner = fx.user();
        UUID member = fx.user();
        UUID outsider = fx.user();
        UUID workspace = fx.teamWorkspace(owner);
        fx.addWorkspaceMember(workspace, member, "MEMBER");
        UUID otherWorkspace = fx.teamWorkspace(outsider);
        UUID team = fx.team(workspace, owner);
        UUID otherTeam = fx.team(otherWorkspace, outsider);

        ok("INSERT INTO team_members (team_id, user_id, workspace_id, joined_at) VALUES (?, ?, ?, ?)", team, member, workspace, TS);
        rejects(NO_REFERENCED_ROW, "fk_team_members__workspace_members",
                "INSERT INTO team_members (team_id, user_id, workspace_id, joined_at) VALUES (?, ?, ?, ?)", team, outsider, workspace, TS);
        rejects(NO_REFERENCED_ROW, "fk_team_members__teams",
                "INSERT INTO team_members (team_id, user_id, workspace_id, joined_at) VALUES (?, ?, ?, ?)", otherTeam, member, workspace, TS);
    }

    @Test
    @DisplayName("INV-05: 프로젝트의 팀은 같은 워크스페이스의 팀 (team_id NULL 허용)")
    void projectTeamBelongsToTheSameWorkspace() throws Exception {
        UUID owner = fx.user();
        UUID workspace = fx.teamWorkspace(owner);
        UUID team = fx.team(workspace, owner);
        UUID otherOwner = fx.user();
        UUID otherTeam = fx.team(fx.teamWorkspace(otherOwner), otherOwner);

        ok("INSERT INTO projects (id, workspace_id, team_id, name, owner_id, created_at, updated_at) VALUES (?, ?, ?, 'P', ?, ?, ?)",
                Fixture.newId(), workspace, team, owner, TS, TS);
        ok("INSERT INTO projects (id, workspace_id, team_id, name, owner_id, created_at, updated_at) VALUES (?, ?, NULL, 'P', ?, ?, ?)",
                Fixture.newId(), workspace, owner, TS, TS);
        rejects(NO_REFERENCED_ROW, "fk_projects__teams",
                "INSERT INTO projects (id, workspace_id, team_id, name, owner_id, created_at, updated_at) VALUES (?, ?, ?, 'P', ?, ?, ?)",
                Fixture.newId(), workspace, otherTeam, owner, TS, TS);
    }

    @Test
    @DisplayName("INV-06: 프로젝트 소유자는 그 워크스페이스 구성원 — 소유자의 워크스페이스 멤버십은 지울 수 없다")
    void projectOwnerIsAWorkspaceMember() throws Exception {
        World w = world();

        rejects(NO_REFERENCED_ROW, "fk_projects__workspace_members",
                "INSERT INTO projects (id, workspace_id, name, owner_id, created_at, updated_at) VALUES (?, ?, 'P', ?, ?, ?)",
                Fixture.newId(), w.workspace(), w.outsider(), TS, TS);

        UUID ownedByMember = fx.project(w.workspace(), w.workspaceOnly());
        ok("DELETE FROM project_members WHERE project_id = ? AND user_id = ?", ownedByMember, w.workspaceOnly());
        rejects(ROW_IS_REFERENCED, "fk_projects__workspace_members",
                "DELETE FROM workspace_members WHERE workspace_id = ? AND user_id = ?", w.workspace(), w.workspaceOnly());
    }

    @Test
    @DisplayName("INV-07: 프로젝트 구성원은 그 워크스페이스 구성원 (D-019) — 비구성원·workspace_id 위장·남의 PERSONAL 프로젝트 거부")
    void projectMembersAreWorkspaceMembers() throws Exception {
        World w = world();

        ok("INSERT INTO project_members (project_id, user_id, workspace_id, role, joined_at, updated_at) VALUES (?, ?, ?, 'VIEWER', ?, ?)",
                w.project(), w.workspaceOnly(), w.workspace(), TS, TS);
        rejects(NO_REFERENCED_ROW, "fk_project_members__workspace_members",
                "INSERT INTO project_members (project_id, user_id, workspace_id, role, joined_at, updated_at) VALUES (?, ?, ?, 'MEMBER', ?, ?)",
                w.project(), w.outsider(), w.workspace(), TS, TS);

        UUID strangerWorkspace = fx.teamWorkspace(w.outsider());
        rejects(NO_REFERENCED_ROW, "fk_project_members__projects",
                "INSERT INTO project_members (project_id, user_id, workspace_id, role, joined_at, updated_at) VALUES (?, ?, ?, 'MEMBER', ?, ?)",
                w.project(), w.outsider(), strangerWorkspace, TS, TS);

        UUID personal = fx.personalWorkspace(w.owner());
        UUID personalProject = fx.project(personal, w.owner());
        rejects(NO_REFERENCED_ROW, "fk_project_members__workspace_members",
                "INSERT INTO project_members (project_id, user_id, workspace_id, role, joined_at, updated_at) VALUES (?, ?, ?, 'MEMBER', ?, ?)",
                personalProject, w.member(), personal, TS, TS);
    }

    @Test
    @DisplayName("INV-29: 재설정 토큰 해시는 유일한 32바이트, 만료는 발급 이후")
    void passwordResetTokenRules() throws Exception {
        UUID user = fx.user();
        byte[] hash = MessageDigest.getInstance("SHA-256").digest("token-1".getBytes(StandardCharsets.UTF_8));

        ok("INSERT INTO password_reset_tokens (id, user_id, token_hash, expires_at, created_at) VALUES (?, ?, ?, '2026-10-25 00:30:00', ?)",
                Fixture.newId(), user, hash, TS);
        rejects(DUPLICATE_KEY, "uq_password_reset_tokens__token_hash",
                "INSERT INTO password_reset_tokens (id, user_id, token_hash, expires_at, created_at) VALUES (?, ?, ?, '2026-10-25 00:30:00', ?)",
                Fixture.newId(), user, hash, TS);
        rejects(DATA_TOO_LONG, "token_hash",
                "INSERT INTO password_reset_tokens (id, user_id, token_hash, expires_at, created_at) VALUES (?, ?, ?, '2026-10-25 00:30:00', ?)",
                Fixture.newId(), user, new byte[33], TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_password_reset_tokens__expires_after_created",
                "INSERT INTO password_reset_tokens (id, user_id, token_hash, expires_at, created_at) VALUES (?, ?, ?, '2026-10-24 23:00:00', ?)",
                Fixture.newId(), user, new byte[32], TS);
    }

    @Test
    @DisplayName("INV-30: 이메일은 유일하고 정규화돼 있다 (대문자·공백 거부)")
    void emailIsUniqueAndNormalized() throws Exception {
        String sql = "INSERT INTO users (id, email, password_hash, display_name, created_at, updated_at) VALUES (?, ?, '{bcrypt}x', 'U', ?, ?)";
        ok(sql, Fixture.newId(), "alice@example.com", TS, TS);
        rejects(DUPLICATE_KEY, "uq_users__email", sql, Fixture.newId(), "alice@example.com", TS, TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_users__email_normalized", sql, Fixture.newId(), "Alice2@Example.com", TS, TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_users__email_normalized", sql, Fixture.newId(), " bob@example.com", TS, TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_users__email_normalized", sql, Fixture.newId(), "no-at-sign.example.com", TS, TS);
    }

    @Test
    @DisplayName("INV-31: PERSONAL 워크스페이스는 보관할 수 없다 (TEAM 은 컬럼만 있음 — P2)")
    void personalWorkspaceCannotBeArchived() throws Exception {
        UUID owner = fx.user();
        UUID personal = fx.personalWorkspace(owner);
        UUID team = fx.teamWorkspace(owner);

        rejects(CHECK_CONSTRAINT_FAILED, "ck_workspaces__personal_not_archived",
                "UPDATE workspaces SET archived_at = ? WHERE id = ?", TS, personal);
        ok("UPDATE workspaces SET archived_at = ? WHERE id = ?", TS, team);
    }

    @Test
    @DisplayName("INV-32: 코드 값은 허용 목록만, 대소문자까지 정확히 (계정·워크스페이스·역할·프로젝트)")
    void codeColumnsAreCaseExact() throws Exception {
        UUID owner = fx.user();
        UUID workspace = fx.teamWorkspace(owner);
        UUID other = fx.user();

        rejects(CHECK_CONSTRAINT_FAILED, "ck_users__locale",
                "INSERT INTO users (id, email, password_hash, display_name, locale, created_at, updated_at) VALUES (?, ?, '{bcrypt}x', 'U', 'ja', ?, ?)",
                Fixture.newId(), "ja-" + Fixture.newId() + "@example.com", TS, TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_users__time_zone_format",
                "INSERT INTO users (id, email, password_hash, display_name, time_zone, created_at, updated_at) VALUES (?, ?, '{bcrypt}x', 'U', 'Asia/Seoul; DROP', ?, ?)",
                Fixture.newId(), "tz-" + Fixture.newId() + "@example.com", TS, TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_workspaces__type",
                "INSERT INTO workspaces (id, type, name, created_by, created_at, updated_at) VALUES (?, 'personal', 'W', ?, ?, ?)",
                Fixture.newId(), other, TS, TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_workspace_members__role",
                "INSERT INTO workspace_members (workspace_id, user_id, workspace_type, role, joined_at, updated_at) VALUES (?, ?, 'TEAM', 'owner', ?, ?)",
                workspace, other, TS, TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_projects__status",
                "INSERT INTO projects (id, workspace_id, name, status, owner_id, created_at, updated_at) VALUES (?, ?, 'P', 'DONE', ?, ?, ?)",
                Fixture.newId(), workspace, owner, TS, TS);
        UUID project = fx.project(workspace, owner);
        fx.addWorkspaceMember(workspace, other, "MEMBER");
        rejects(CHECK_CONSTRAINT_FAILED, "ck_project_members__role",
                "INSERT INTO project_members (project_id, user_id, workspace_id, role, joined_at, updated_at) VALUES (?, ?, ?, 'GUEST', ?, ?)",
                project, other, workspace, TS, TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_project_views__view_type",
                "INSERT INTO project_views (id, project_id, name, view_type, created_by, created_at, updated_at) VALUES (?, ?, 'V', 'GANTT', ?, ?, ?)",
                Fixture.newId(), project, owner, TS, TS);
        ok("INSERT INTO project_views (id, project_id, name, view_type, created_by, created_at, updated_at) VALUES (?, ?, 'V', 'TIMELINE', ?, ?, ?)",
                Fixture.newId(), project, owner, TS, TS);
    }

    @Test
    @DisplayName("INV-36: Spring Session 세션을 지우면 속성도 지워진다 (공식 DDL 의 CASCADE)")
    void springSessionAttributesCascade() throws Exception {
        String primaryId = UUID.randomUUID().toString();
        ok("INSERT INTO SPRING_SESSION VALUES (?, ?, 1, 1, 3600, 9999999999999, ?)", primaryId, UUID.randomUUID().toString(), fx.user().toString());
        ok("INSERT INTO SPRING_SESSION_ATTRIBUTES VALUES (?, 'SPRING_SECURITY_CONTEXT', ?)", primaryId, new byte[] {1, 2, 3});
        ok("INSERT INTO SPRING_SESSION_ATTRIBUTES VALUES (?, 'org.springframework.security.web.csrf', ?)", primaryId, new byte[] {4});

        ok("DELETE FROM SPRING_SESSION WHERE PRIMARY_ID = ?", primaryId);
        assertThat(count("SELECT COUNT(*) FROM SPRING_SESSION_ATTRIBUTES WHERE SESSION_PRIMARY_ID = ?", primaryId)).isZero();
    }
}
