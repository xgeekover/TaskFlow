package com.taskflow.migration;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 워크플로·Task·계층·참여자·의존성 불변식 (erd-v1 §4 INV-08~16, 31, 33~35, 38). */
class TaskConstraintsTest extends ConstraintTestSupport {

    private static final String TS = Fixture.TS;
    private static final String INSERT_TASK = "INSERT INTO tasks (id, project_id, status_id, status_category, title, position, wbs_position, created_by, created_at, updated_at) "
            + "VALUES (?, ?, ?, ?, ?, ?, 65536, ?, ?, ?)";

    @Test
    @DisplayName("INV-08: 프로젝트당 기본 상태 최대 1개, 기본은 활성·미완료 카테고리 — 교체는 해제 후 지정")
    void defaultStatusRules() throws Exception {
        World w = world();

        rejects(DUPLICATE_KEY, "uq_workflow_statuses__project_id_default_marker",
                "UPDATE workflow_statuses SET is_default = 1 WHERE id = ?", w.doing());
        rejects(CHECK_CONSTRAINT_FAILED, "ck_workflow_statuses__default_active_open",
                "INSERT INTO workflow_statuses (id, project_id, category, name_ko, name_en, position, is_default, created_at, updated_at) "
                        + "VALUES (?, ?, 'DONE', '완료2', 'Done2', 9, 1, ?, ?)",
                Fixture.newId(), fx.project(w.workspace(), w.owner()), TS, TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_workflow_statuses__default_active_open",
                "UPDATE workflow_statuses SET archived_at = ? WHERE id = ?", TS, w.todo());

        ok("UPDATE workflow_statuses SET is_default = 0 WHERE id = ?", w.todo());
        ok("UPDATE workflow_statuses SET is_default = 1 WHERE id = ?", w.doing());
    }

    @Test
    @DisplayName("INV-09: 전환 규칙의 두 상태는 같은 프로젝트, 자기 전환·중복 금지")
    void transitionRules() throws Exception {
        World w = world();
        String sql = "INSERT INTO workflow_transitions (project_id, from_status_id, to_status_id, created_at) VALUES (?, ?, ?, ?)";

        ok(sql, w.project(), w.todo(), w.doing(), TS);
        rejects(DUPLICATE_KEY, "PRIMARY", sql, w.project(), w.todo(), w.doing(), TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_workflow_transitions__not_self", sql, w.project(), w.todo(), w.todo(), TS);
        rejects(NO_REFERENCED_ROW, "fk_workflow_transitions__workflow_statuses__to", sql, w.project(), w.todo(), w.otherTodo(), TS);
        rejects(NO_REFERENCED_ROW, "fk_workflow_transitions__workflow_statuses__from", sql, w.project(), w.otherTodo(), w.todo(), TS);
    }

    @Test
    @DisplayName("INV-10: Task 의 상태는 그 프로젝트의 상태다 (필수 시나리오 4)")
    void taskStatusBelongsToItsProject() throws Exception {
        World w = world();

        ok(INSERT_TASK, Fixture.newId(), w.project(), w.todo(), "NOT_STARTED", "ok", 1, w.owner(), TS, TS);
        rejects(NO_REFERENCED_ROW, "fk_tasks__workflow_statuses",
                INSERT_TASK, Fixture.newId(), w.project(), w.otherTodo(), "NOT_STARTED", "other project status", 1, w.owner(), TS, TS);
    }

    @Test
    @DisplayName("INV-11: tasks.status_category 는 상태의 category 사본 — 참조되는 동안 상태 category 는 불변")
    void statusCategoryCopyAndImmutability() throws Exception {
        World w = world();
        fx.task(w.project(), w.cancelled(), "CANCELLED", w.owner());

        rejects(NO_REFERENCED_ROW, "fk_tasks__workflow_statuses",
                INSERT_TASK, Fixture.newId(), w.project(), w.todo(), "IN_PROGRESS", "wrong copy", 1, w.owner(), TS, TS);
        rejects(ROW_IS_REFERENCED, "fk_tasks__workflow_statuses",
                "UPDATE workflow_statuses SET category = 'DONE' WHERE id = ?", w.cancelled());
        ok("UPDATE workflow_statuses SET category = 'DONE' WHERE id = ?", w.doing());
    }

    @Test
    @DisplayName("INV-12: completed_at 은 DONE 일 때만, DONE 이면 반드시")
    void completedAtMatchesDone() throws Exception {
        World w = world();
        UUID task = fx.task(w.project(), w.todo(), "NOT_STARTED", w.owner());

        rejects(CHECK_CONSTRAINT_FAILED, "ck_tasks__completed_at_matches_category",
                "UPDATE tasks SET status_id = ?, status_category = 'DONE' WHERE id = ?", w.done(), task);
        ok("UPDATE tasks SET status_id = ?, status_category = 'DONE', completed_at = ?, version = version + 1 WHERE id = ?", w.done(), TS, task);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_tasks__completed_at_matches_category",
                "UPDATE tasks SET status_id = ?, status_category = 'IN_PROGRESS' WHERE id = ?", w.doing(), task);
        ok("UPDATE tasks SET status_id = ?, status_category = 'CANCELLED', completed_at = NULL, version = version + 1 WHERE id = ?", w.cancelled(), task);
    }

    @Test
    @DisplayName("INV-13: 주 담당자는 그 프로젝트의 구성원 (D-019·D-020)")
    void assigneeIsAProjectMember() throws Exception {
        World w = world();
        UUID task = fx.task(w.project(), w.todo(), "NOT_STARTED", w.owner());

        ok("UPDATE tasks SET assignee_id = ? WHERE id = ?", w.member(), task);
        ok("UPDATE tasks SET assignee_id = NULL WHERE id = ?", task);
        rejects(NO_REFERENCED_ROW, "fk_tasks__project_members", "UPDATE tasks SET assignee_id = ? WHERE id = ?", w.workspaceOnly(), task);
        rejects(NO_REFERENCED_ROW, "fk_tasks__project_members", "UPDATE tasks SET assignee_id = ? WHERE id = ?", w.outsider(), task);

        UUID otherProjectTask = fx.task(w.otherProject(), w.otherTodo(), "NOT_STARTED", w.owner());
        rejects(NO_REFERENCED_ROW, "fk_tasks__project_members", "UPDATE tasks SET assignee_id = ? WHERE id = ?", w.member(), otherProjectTask);
    }

    @Test
    @DisplayName("INV-14: 부모 Task 는 같은 프로젝트의 Task, 자기 자신은 부모가 될 수 없다 — 깊이·순환은 V11 부터 앱 불변식 (D-128·D-133)")
    void parentIsATaskOfTheSameProject() throws Exception {
        World w = world();
        UUID parent = fx.task(w.project(), w.todo(), "NOT_STARTED", w.owner());
        UUID other = fx.task(w.project(), w.todo(), "NOT_STARTED", w.owner());
        UUID child = fx.subtask(w.project(), parent, w.todo(), "NOT_STARTED", w.owner());
        String subtask = "INSERT INTO tasks (id, project_id, parent_task_id, status_id, status_category, title, position, wbs_position, created_by, created_at, updated_at) "
                + "VALUES (?, ?, ?, ?, 'NOT_STARTED', 's', 1, 65536, ?, ?, ?)";

        rejects(NO_REFERENCED_ROW, "fk_tasks__tasks__parent", subtask, Fixture.newId(), w.otherProject(), parent, w.otherTodo(), w.owner(), TS, TS);
        rejects(NO_REFERENCED_ROW, "fk_tasks__tasks__parent", subtask, Fixture.newId(), w.project(), Fixture.newId(), w.todo(), w.owner(), TS, TS);
        rejects(NO_REFERENCED_ROW, "fk_tasks__tasks__parent",
                "UPDATE tasks SET project_id = ?, status_id = ? WHERE id = ?", w.otherProject(), w.otherTodo(), child);
        rejects(ROW_IS_REFERENCED, "fk_tasks__tasks__parent",
                "UPDATE tasks SET project_id = ?, status_id = ? WHERE id = ?", w.otherProject(), w.otherTodo(), parent);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_tasks__not_own_parent", "UPDATE tasks SET parent_task_id = id WHERE id = ?", other);
        UUID self = Fixture.newId();
        rejects(CHECK_CONSTRAINT_FAILED, "ck_tasks__not_own_parent", subtask, self, w.project(), self, w.todo(), w.owner(), TS, TS);

        // V11 이 깊이 1 장치(depth·parent_depth·복합 FK)를 지웠다 — 하위의 하위, 하위가 있는 Task 를 하위로 바꾸기는 DB 가 받는다.
        // 깊이 ≤ 5·순환 없음은 잠금 아래 앱이 판정한다(D-128·D-133, 지금은 TaskService.requireValidParent 의 깊이 1 규칙).
        ok(subtask, Fixture.newId(), w.project(), child, w.todo(), w.owner(), TS, TS);
        ok("UPDATE tasks SET parent_task_id = ? WHERE id = ?", other, parent);
        ok("UPDATE tasks SET parent_task_id = NULL WHERE id = ?", parent);
        assertThat(count("SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'tasks' "
                + "AND COLUMN_NAME IN ('depth', 'parent_depth')")).as("깊이 컬럼은 V11 에서 지워졌다").isZero();
    }

    @Test
    @DisplayName("INV-15: 참여자는 중복 없이, 그 프로젝트 구성원만, 같은 프로젝트 Task 에 (필수 시나리오 3)")
    void participantRules() throws Exception {
        World w = world();
        UUID task = fx.task(w.project(), w.todo(), "NOT_STARTED", w.owner());
        UUID otherTask = fx.task(w.otherProject(), w.otherTodo(), "NOT_STARTED", w.owner());
        String sql = "INSERT INTO task_participants (task_id, user_id, project_id, created_at) VALUES (?, ?, ?, ?)";

        ok(sql, task, w.member(), w.project(), TS);
        ok(sql, task, w.owner(), w.project(), TS);
        rejects(DUPLICATE_KEY, "PRIMARY", sql, task, w.member(), w.project(), TS);
        rejects(NO_REFERENCED_ROW, "fk_task_participants__project_members", sql, task, w.workspaceOnly(), w.project(), TS);
        rejects(NO_REFERENCED_ROW, "fk_task_participants__project_members", sql, otherTask, w.member(), w.otherProject(), TS);
        rejects(NO_REFERENCED_ROW, "fk_task_participants__tasks", sql, otherTask, w.member(), w.project(), TS);
    }

    @Test
    @DisplayName("INV-16: 의존성은 같은 프로젝트, 중복·자기 참조 금지 (D-022)")
    void dependencyRules() throws Exception {
        World w = world();
        UUID a = fx.task(w.project(), w.todo(), "NOT_STARTED", w.owner());
        UUID b = fx.task(w.project(), w.todo(), "NOT_STARTED", w.owner());
        UUID foreign = fx.task(w.otherProject(), w.otherTodo(), "NOT_STARTED", w.owner());
        String sql = "INSERT INTO task_dependencies (id, project_id, predecessor_task_id, successor_task_id, created_by, created_at) VALUES (?, ?, ?, ?, ?, ?)";

        ok(sql, Fixture.newId(), w.project(), a, b, w.owner(), TS);
        rejects(DUPLICATE_KEY, "uq_task_dependencies__predecessor_task_id_successor_task_id", sql, Fixture.newId(), w.project(), a, b, w.owner(), TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_task_dependencies__not_self", sql, Fixture.newId(), w.project(), a, a, w.owner(), TS);
        rejects(NO_REFERENCED_ROW, "fk_task_dependencies__tasks__successor", sql, Fixture.newId(), w.project(), a, foreign, w.owner(), TS);
    }

    @Test
    @DisplayName("INV-31: 보관 정보는 짝으로, archived_via_parent 는 보관된 하위 Task 에만 (D-018)")
    void archiveColumnsAreConsistent() throws Exception {
        World w = world();
        UUID parent = fx.task(w.project(), w.todo(), "NOT_STARTED", w.owner());
        UUID child = fx.subtask(w.project(), parent, w.todo(), "NOT_STARTED", w.owner());

        rejects(CHECK_CONSTRAINT_FAILED, "ck_tasks__archived_pair", "UPDATE tasks SET archived_at = ? WHERE id = ?", TS, parent);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_tasks__archived_via_parent_scope",
                "UPDATE tasks SET archived_at = ?, archived_by = ?, archived_via_parent = 1 WHERE id = ?", TS, w.owner(), parent);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_tasks__archived_via_parent_scope",
                "UPDATE tasks SET archived_via_parent = 1 WHERE id = ?", child);
        ok("UPDATE tasks SET archived_at = ?, archived_by = ?, archived_via_parent = 1 WHERE id = ?", TS, w.owner(), child);
        ok("UPDATE tasks SET archived_at = ?, archived_by = ? WHERE id = ?", TS, w.owner(), parent);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_tasks__archived_via_parent_bool", "UPDATE tasks SET archived_via_parent = 2 WHERE id = ?", child);
    }

    @Test
    @DisplayName("INV-33: 시작일 ≤ 마감일 (Task·프로젝트)")
    void scheduleOrder() throws Exception {
        World w = world();
        UUID task = fx.task(w.project(), w.todo(), "NOT_STARTED", w.owner());

        ok("UPDATE tasks SET start_date = '2026-11-01', due_date = '2026-11-01' WHERE id = ?", task);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_tasks__schedule", "UPDATE tasks SET start_date = '2026-11-02', due_date = '2026-11-01' WHERE id = ?", task);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_projects__schedule",
                "UPDATE projects SET start_date = '2026-12-01', due_date = '2026-11-01' WHERE id = ?", w.project());
    }

    @Test
    @DisplayName("INV-34: 텍스트 길이 상한·공백만 금지·JSON 객체 (Task 제목·상태 이름·뷰 설정)")
    void textAndJsonRules() throws Exception {
        World w = world();

        rejects(CHECK_CONSTRAINT_FAILED, "ck_tasks__title_not_blank",
                INSERT_TASK, Fixture.newId(), w.project(), w.todo(), "NOT_STARTED", "   ", 1, w.owner(), TS, TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_workflow_statuses__name_ko_not_blank",
                "INSERT INTO workflow_statuses (id, project_id, category, name_ko, name_en, position, created_at, updated_at) VALUES (?, ?, 'IN_PROGRESS', ' ', 'Review', 5, ?, ?)",
                Fixture.newId(), w.project(), TS, TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_project_views__config_object",
                "INSERT INTO project_views (id, project_id, name, view_type, config, created_by, created_at, updated_at) VALUES (?, ?, 'V', 'LIST', '[1]', ?, ?, ?)",
                Fixture.newId(), w.project(), w.owner(), TS, TS);
        rejects(CHECK_CONSTRAINT_FAILED, "config",
                "INSERT INTO project_views (id, project_id, name, view_type, config, created_by, created_at, updated_at) VALUES (?, ?, 'V', 'LIST', '{bad', ?, ?, ?)",
                Fixture.newId(), w.project(), w.owner(), TS, TS);
        ok("INSERT INTO project_views (id, project_id, name, view_type, config, created_by, created_at, updated_at) VALUES (?, ?, 'V', 'LIST', '{\"filters\":{}}', ?, ?, ?)",
                Fixture.newId(), w.project(), w.owner(), TS, TS);
    }

    @Test
    @DisplayName("INV-35: Task position·wbs_position 은 JS 안전 정수 범위 (±2^53−1 — wbs_position 은 V11, D-130)")
    void positionStaysJsonSafe() throws Exception {
        World w = world();
        UUID task = fx.task(w.project(), w.todo(), "NOT_STARTED", w.owner());

        ok("UPDATE tasks SET position = ? WHERE id = ?", 9_007_199_254_740_991L, task);
        ok("UPDATE tasks SET position = ? WHERE id = ?", -9_007_199_254_740_991L, task);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_tasks__position_range", "UPDATE tasks SET position = ? WHERE id = ?", 9_007_199_254_740_992L, task);

        ok("UPDATE tasks SET wbs_position = ? WHERE id = ?", 9_007_199_254_740_991L, task);
        ok("UPDATE tasks SET wbs_position = ? WHERE id = ?", -9_007_199_254_740_991L, task);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_tasks__wbs_position_range", "UPDATE tasks SET wbs_position = ? WHERE id = ?", 9_007_199_254_740_992L, task);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_tasks__wbs_position_range", "UPDATE tasks SET wbs_position = ? WHERE id = ?", -9_007_199_254_740_992L, task);
        rejects(COLUMN_CANNOT_BE_NULL, "wbs_position", "UPDATE tasks SET wbs_position = NULL WHERE id = ?", task);
    }

    @Test
    @DisplayName("INV-38: 의존성 유형은 FINISH_TO_START 만, 색은 #rrggbb(대소문자), Task 설명은 20,000자 이하")
    void contractAlignedRules() throws Exception {
        World w = world();
        UUID a = fx.task(w.project(), w.todo(), "NOT_STARTED", w.owner());
        UUID b = fx.task(w.project(), w.todo(), "NOT_STARTED", w.owner());

        ok("INSERT INTO task_dependencies (id, project_id, predecessor_task_id, successor_task_id, created_by, created_at) VALUES (?, ?, ?, ?, ?, ?)",
                Fixture.newId(), w.project(), a, b, w.owner(), TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_task_dependencies__type",
                "INSERT INTO task_dependencies (id, project_id, predecessor_task_id, successor_task_id, type, created_by, created_at) VALUES (?, ?, ?, ?, 'START_TO_START', ?, ?)",
                Fixture.newId(), w.project(), b, a, w.owner(), TS);

        ok("UPDATE workflow_statuses SET color = '#1A2b3C' WHERE id = ?", w.todo());
        rejects(CHECK_CONSTRAINT_FAILED, "ck_workflow_statuses__color_format", "UPDATE workflow_statuses SET color = '#12345g' WHERE id = ?", w.todo());
        rejects(CHECK_CONSTRAINT_FAILED, "ck_workflow_statuses__color_format", "UPDATE workflow_statuses SET color = 'red' WHERE id = ?", w.todo());

        ok("UPDATE tasks SET description = ? WHERE id = ?", "😀".repeat(20_000), a);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_tasks__description_length", "UPDATE tasks SET description = ? WHERE id = ?", "가".repeat(20_001), a);
    }

    @Test
    @DisplayName("INV-32: Task·상태 코드도 대소문자까지 정확히")
    void taskCodesAreCaseExact() throws Exception {
        World w = world();

        rejects(CHECK_CONSTRAINT_FAILED, "ck_workflow_statuses__category",
                "INSERT INTO workflow_statuses (id, project_id, category, name_ko, name_en, position, created_at, updated_at) VALUES (?, ?, 'in_progress', '검토', 'Review', 5, ?, ?)",
                Fixture.newId(), w.project(), TS, TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_tasks__priority",
                "INSERT INTO tasks (id, project_id, status_id, status_category, title, priority, position, wbs_position, created_by, created_at, updated_at) VALUES (?, ?, ?, 'NOT_STARTED', 't', 'high', 1, 1, ?, ?, ?)",
                Fixture.newId(), w.project(), w.todo(), w.owner(), TS, TS);
    }
}
