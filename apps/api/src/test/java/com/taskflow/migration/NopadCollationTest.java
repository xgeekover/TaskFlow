package com.taskflow.migration;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * D-041 P-08 재검증 — 정확 일치 컬럼은 {@code utf8mb4_nopad_bin}. {@code utf8mb4_bin} 은 PAD SPACE 라 끝 공백을 무시해서
 * {@code 'OWNER '} 가 {@code IN ('OWNER')} CHECK 를 통과하고 {@code 'k'}·{@code 'k '} 가 같은 키로 취급됐다(P0-T04 실측).
 */
class NopadCollationTest extends ConstraintTestSupport {

    private static final String TS = Fixture.TS;

    @Test
    @DisplayName("INV-32 (nopad): 끝 공백이 붙은 코드 값은 CHECK 가 거부한다 — utf8mb4_bin 이었다면 통과했던 값")
    void trailingSpaceCodesAreRejected() throws Exception {
        World w = world();
        UUID stranger = fx.user();

        rejects(CHECK_CONSTRAINT_FAILED, "ck_workspace_members__role",
                "INSERT INTO workspace_members (workspace_id, user_id, workspace_type, role, joined_at, updated_at) VALUES (?, ?, 'TEAM', 'OWNER ', ?, ?)",
                w.workspace(), stranger, TS, TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_workflow_statuses__category",
                "INSERT INTO workflow_statuses (id, project_id, category, name_ko, name_en, position, created_at, updated_at) VALUES (?, ?, 'DONE ', '완료', 'Done', 9, ?, ?)",
                Fixture.newId(), w.project(), TS, TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_tasks__priority",
                "INSERT INTO tasks (id, project_id, status_id, status_category, title, priority, position, wbs_position, created_by, created_at, updated_at) VALUES (?, ?, ?, 'NOT_STARTED', 't', 'HIGH ', 1, 1, ?, ?, ?)",
                Fixture.newId(), w.project(), w.todo(), w.owner(), TS, TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_users__locale",
                "UPDATE users SET locale = 'ko ' WHERE id = ?", stranger);
        UUID task = fx.task(w.project(), w.todo(), "NOT_STARTED", w.owner());
        UUID note = fx.field(w.project(), "note", "TEXT");
        rejects(CHECK_CONSTRAINT_FAILED, "ck_task_field_text_values__field_type",
                "INSERT INTO task_field_text_values (task_id, field_id, project_id, field_type, text_value) VALUES (?, ?, ?, 'TEXT ', 'v')",
                task, note, w.project());
    }

    @Test
    @DisplayName("INV-27 (nopad): 끝 공백만 다른 키는 다른 값 — UNIQUE 도, = 비교도 구분한다")
    void trailingSpaceKeysAreDistinct() throws Exception {
        World w = world();
        UUID task = fx.task(w.project(), w.todo(), "NOT_STARTED", w.owner());
        String insert = "INSERT INTO notifications (id, recipient_id, type, project_id, task_id, dedupe_key, created_at) VALUES (?, ?, 'TASK_DUE_SOON', ?, ?, ?, ?)";

        ok(insert, Fixture.newId(), w.member(), w.project(), task, "due_soon:k", TS);
        ok(insert, Fixture.newId(), w.member(), w.project(), task, "due_soon:k ", TS);
        assertThat(count("SELECT COUNT(*) FROM notifications WHERE recipient_id = ? AND dedupe_key = 'due_soon:k'", w.member())).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM notifications WHERE recipient_id = ? AND dedupe_key LIKE 'due_soon:k%'", w.member())).isEqualTo(2);
    }

    @Test
    @DisplayName("nopad: 같은 비교가 utf8mb4_bin(PAD SPACE)에서는 같고 utf8mb4_nopad_bin 에서는 다르다 — 서버 동작 고정")
    void serverPadBehaviourIsAsMeasured() throws Exception {
        try (PreparedStatement s = connection.prepareStatement(
                "SELECT 'OWNER ' = 'OWNER' COLLATE utf8mb4_bin, 'OWNER ' = 'OWNER' COLLATE utf8mb4_nopad_bin, 'owner' = 'OWNER' COLLATE utf8mb4_nopad_bin");
             ResultSet rs = s.executeQuery()) {
            rs.next();
            assertThat(rs.getInt(1)).as("utf8mb4_bin 은 끝 공백 무시").isEqualTo(1);
            assertThat(rs.getInt(2)).as("utf8mb4_nopad_bin 은 끝 공백 구분").isZero();
            assertThat(rs.getInt(3)).as("대소문자 구분").isZero();
        }
    }
}
