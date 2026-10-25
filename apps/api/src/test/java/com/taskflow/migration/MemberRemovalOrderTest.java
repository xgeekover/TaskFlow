package com.taskflow.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.sql.SQLException;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 구성원 제거 절차(D-019a + D-041 P-03)와 그것을 막는 FK (erd-v1 §6.3). 복합 FK 는 SET NULL 을 쓸 수 없어(실측) 앱이
 * 정리 단계를 먼저 밟아야 한다 — 여기서는 각 단계를 빠뜨리면 DB 가 1451 로 막고, 모두 밟으면 지워짐을 확인한다.
 */
class MemberRemovalOrderTest extends ConstraintTestSupport {

    private static final String TS = Fixture.TS;

    @Test
    @DisplayName("INV-13·INV-15·INV-21: 프로젝트 구성원 제거 — 담당(보관된 Task 포함)·참여·USER 값을 모두 정리해야 멤버십이 지워진다")
    void projectMemberRemovalNeedsAllCleanupSteps() throws Exception {
        World w = world();
        UUID u = w.member();
        UUID task = fx.task(w.project(), w.todo(), "NOT_STARTED", w.owner());
        UUID reviewer = fx.field(w.project(), "reviewer", "USER");
        ok("UPDATE tasks SET assignee_id = ? WHERE id = ?", u, task);
        ok("INSERT INTO task_participants (task_id, user_id, project_id, created_at) VALUES (?, ?, ?, ?)", task, u, w.project(), TS);
        ok("INSERT INTO task_field_user_values (task_id, field_id, project_id, user_id) VALUES (?, ?, ?, ?)", task, reviewer, w.project(), u);
        ok("UPDATE tasks SET archived_at = ?, archived_by = ? WHERE id = ?", TS, w.owner(), task); // 보관된 Task 도 참조를 쥔다
        UUID comment = fx.comment(task, u, null); // users 참조 — 멤버십 제거를 막지 않는다

        String removeMembership = "DELETE FROM project_members WHERE project_id = ? AND user_id = ?";
        rejectsRemoval(removeMembership, w.project(), u);

        assertThat(ok("UPDATE tasks SET assignee_id = NULL, version = version + 1 WHERE project_id = ? AND assignee_id = ?", w.project(), u)).isEqualTo(1);
        rejectsRemoval(removeMembership, w.project(), u);

        assertThat(ok("DELETE FROM task_participants WHERE project_id = ? AND user_id = ?", w.project(), u)).isEqualTo(1);
        rejects(ROW_IS_REFERENCED, "fk_task_field_user_values__project_members", removeMembership, w.project(), u);

        assertThat(ok("DELETE FROM task_field_user_values WHERE project_id = ? AND user_id = ?", w.project(), u)).isEqualTo(1);
        assertThat(ok(removeMembership, w.project(), u)).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM task_comments WHERE id = ? AND author_id = ?", comment, u)).isEqualTo(1);
    }

    @Test
    @DisplayName("INV-06·INV-04·INV-07: 워크스페이스 구성원 제거 — 프로젝트 멤버십·소유권·팀 소속을 먼저 정리해야 한다")
    void workspaceMemberRemovalNeedsProjectOwnershipAndTeamCleanup() throws Exception {
        World w = world();
        UUID u = w.member();
        UUID owned = fx.project(w.workspace(), u);            // u 가 소유자 + MANAGER
        fx.addProjectMember(owned, w.workspace(), w.owner(), "MANAGER");
        UUID team = fx.team(w.workspace(), w.owner());
        fx.addTeamMember(team, w.workspace(), u);

        String removeMembership = "DELETE FROM workspace_members WHERE workspace_id = ? AND user_id = ?";
        rejects(ROW_IS_REFERENCED, null, removeMembership, w.workspace(), u);

        ok("DELETE FROM project_members WHERE workspace_id = ? AND user_id = ?", w.workspace(), u);
        SQLException stillBlocked = catchThrowableOfType(SQLException.class, () -> fx.exec(removeMembership, w.workspace(), u));
        assertThat((Throwable) stillBlocked).as("소유권·팀 소속이 남아 있으면 막혀야 한다").isNotNull();
        assertThat(stillBlocked.getErrorCode()).isEqualTo(ROW_IS_REFERENCED);
        assertThat(stillBlocked.getMessage()).containsAnyOf("fk_projects__workspace_members", "fk_team_members__workspace_members");

        ok("UPDATE projects SET owner_id = ?, version = version + 1 WHERE workspace_id = ? AND owner_id = ?", w.owner(), w.workspace(), u);
        rejects(ROW_IS_REFERENCED, "fk_team_members__workspace_members", removeMembership, w.workspace(), u);
        ok("INSERT INTO team_members (team_id, user_id, workspace_id, joined_at) VALUES (?, ?, ?, ?)", team, w.owner(), w.workspace(), TS);

        ok("DELETE FROM team_members WHERE workspace_id = ? AND user_id = ?", w.workspace(), u);
        assertThat(ok(removeMembership, w.workspace(), u)).isEqualTo(1);
    }

    /** InnoDB 는 막고 있는 FK 중 하나만 보고한다 — 셋 중 무엇이든 1451 이면 된다(오류 메시지로 남은 단계를 판단하지 않는다). */
    private void rejectsRemoval(String sql, Object... args) {
        SQLException error = catchThrowableOfType(SQLException.class, () -> fx.exec(sql, args));
        assertThat((Throwable) error).as("멤버십 삭제가 막혀야 한다").isNotNull();
        assertThat(error.getErrorCode()).isEqualTo(ROW_IS_REFERENCED);
        assertThat(error.getMessage()).containsAnyOf("fk_tasks__project_members", "fk_task_participants__project_members",
                "fk_task_field_user_values__project_members");
    }
}
