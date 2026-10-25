package com.taskflow.migration;

import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 사용자 정의 필드 불변식 (erd-v1 §4 INV-17~22, 35) — 타입별 값 테이블과 (project_id, field_id, field_type) 복합 FK. */
class CustomFieldConstraintsTest extends ConstraintTestSupport {

    private static final String TS = Fixture.TS;

    @Test
    @DisplayName("INV-17: field_key 는 프로젝트 안에서 보관 포함 유일, 형식 ^[a-z][a-z0-9_]{1,49}$")
    void fieldKeyRules() throws Exception {
        World w = world();
        UUID note = fx.field(w.project(), "note", "TEXT");
        ok("UPDATE custom_field_definitions SET archived_at = ?, version = version + 1 WHERE id = ?", TS, note);
        String sql = "INSERT INTO custom_field_definitions (id, project_id, field_key, name, field_type, position, created_at, updated_at) VALUES (?, ?, ?, 'F', 'TEXT', 1, ?, ?)";

        rejects(DUPLICATE_KEY, "uq_custom_field_definitions__project_id_field_key", sql, Fixture.newId(), w.project(), "note", TS, TS);
        ok(sql, Fixture.newId(), w.otherProject(), "note", TS, TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_custom_field_definitions__field_key_format", sql, Fixture.newId(), w.project(), "Note-2", TS, TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_custom_field_definitions__field_key_format", sql, Fixture.newId(), w.project(), "a", TS, TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_custom_field_definitions__field_type",
                "INSERT INTO custom_field_definitions (id, project_id, field_key, name, field_type, position, created_at, updated_at) VALUES (?, ?, 'rich', 'F', 'RICH_TEXT', 1, ?, ?)",
                Fixture.newId(), w.project(), TS, TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_custom_field_definitions__settings_object",
                "INSERT INTO custom_field_definitions (id, project_id, field_key, name, field_type, position, settings, created_at, updated_at) VALUES (?, ?, 'cfg', 'F', 'TEXT', 1, '\"str\"', ?, ?)",
                Fixture.newId(), w.project(), TS, TS);
    }

    @Test
    @DisplayName("INV-18: 필드 값의 Task 와 필드는 같은 프로젝트 (필수 시나리오 5)")
    void valueTaskAndFieldShareTheProject() throws Exception {
        World w = world();
        UUID task = fx.task(w.project(), w.todo(), "NOT_STARTED", w.owner());
        UUID field = fx.field(w.project(), "note", "TEXT");
        UUID foreignField = fx.field(w.otherProject(), "note", "TEXT");
        String sql = "INSERT INTO task_field_text_values (task_id, field_id, project_id, text_value) VALUES (?, ?, ?, 'v')";

        ok(sql, task, field, w.project());
        rejects(NO_REFERENCED_ROW, "fk_task_field_text_values__custom_field_definitions", sql, task, foreignField, w.project());
        rejects(NO_REFERENCED_ROW, "fk_task_field_text_values__tasks", sql, task, foreignField, w.otherProject());
    }

    @Test
    @DisplayName("INV-19: 값 테이블의 타입 = 필드 타입 (필수 시나리오 13) — 위장 타입 거부, 값이 있으면 field_type 불변")
    void valueTableTypeMatchesFieldType() throws Exception {
        World w = world();
        UUID task = fx.task(w.project(), w.todo(), "NOT_STARTED", w.owner());
        UUID text = fx.field(w.project(), "note", "TEXT");
        UUID number = fx.field(w.project(), "estimate", "NUMBER");
        UUID multi = fx.field(w.project(), "labels", "MULTI_SELECT");
        UUID multiOption = fx.option(multi);

        rejects(NO_REFERENCED_ROW, "fk_task_field_text_values__custom_field_definitions",
                "INSERT INTO task_field_text_values (task_id, field_id, project_id, text_value) VALUES (?, ?, ?, 'not a number')", task, number, w.project());
        rejects(CHECK_CONSTRAINT_FAILED, "ck_task_field_text_values__field_type",
                "INSERT INTO task_field_text_values (task_id, field_id, project_id, field_type, text_value) VALUES (?, ?, ?, 'NUMBER', 'spoofed')", task, number, w.project());
        rejects(NO_REFERENCED_ROW, "fk_task_field_option_values__custom_field_definitions",
                "INSERT INTO task_field_option_values (task_id, field_id, project_id, option_id) VALUES (?, ?, ?, ?)", task, multi, w.project(), multiOption);

        ok("INSERT INTO task_field_number_values (task_id, field_id, project_id, number_value) VALUES (?, ?, ?, ?)", task, number, w.project(), new BigDecimal("12.5"));
        ok("INSERT INTO task_field_text_values (task_id, field_id, project_id, text_value) VALUES (?, ?, ?, 'hello')", task, text, w.project());
        rejects(ROW_IS_REFERENCED, "fk_task_field_text_values__custom_field_definitions",
                "UPDATE custom_field_definitions SET field_type = 'NUMBER' WHERE id = ?", text);
        ok("UPDATE custom_field_definitions SET archived_at = ?, version = version + 1 WHERE id = ?", TS, text);
    }

    @Test
    @DisplayName("INV-20: 선택 값의 옵션은 그 필드의 옵션")
    void optionBelongsToTheField() throws Exception {
        World w = world();
        UUID task = fx.task(w.project(), w.todo(), "NOT_STARTED", w.owner());
        UUID severity = fx.field(w.project(), "severity", "SINGLE_SELECT");
        UUID labels = fx.field(w.project(), "labels", "MULTI_SELECT");
        UUID low = fx.option(severity);
        UUID bug = fx.option(labels);

        ok("INSERT INTO task_field_option_values (task_id, field_id, project_id, option_id) VALUES (?, ?, ?, ?)", task, severity, w.project(), low);
        ok("INSERT INTO task_field_multi_option_values (task_id, field_id, project_id, option_id) VALUES (?, ?, ?, ?)", task, labels, w.project(), bug);
        rejects(NO_REFERENCED_ROW, "fk_task_field_multi_option_values__custom_field_options",
                "INSERT INTO task_field_multi_option_values (task_id, field_id, project_id, option_id) VALUES (?, ?, ?, ?)", task, labels, w.project(), low);
        UUID other = fx.task(w.project(), w.todo(), "NOT_STARTED", w.owner());
        rejects(NO_REFERENCED_ROW, "fk_task_field_option_values__custom_field_options",
                "INSERT INTO task_field_option_values (task_id, field_id, project_id, option_id) VALUES (?, ?, ?, ?)", other, severity, w.project(), bug);
    }

    @Test
    @DisplayName("INV-21: USER 값은 그 프로젝트의 구성원")
    void userValueIsAProjectMember() throws Exception {
        World w = world();
        UUID task = fx.task(w.project(), w.todo(), "NOT_STARTED", w.owner());
        UUID reviewer = fx.field(w.project(), "reviewer", "USER");
        String sql = "INSERT INTO task_field_user_values (task_id, field_id, project_id, user_id) VALUES (?, ?, ?, ?)";

        rejects(NO_REFERENCED_ROW, "fk_task_field_user_values__project_members", sql, task, reviewer, w.project(), w.workspaceOnly());
        ok(sql, task, reviewer, w.project(), w.member());
    }

    @Test
    @DisplayName("INV-22: Task 당 필드 값 1개, MULTI_SELECT 는 같은 옵션 중복 없음")
    void oneValuePerTaskAndField() throws Exception {
        World w = world();
        UUID task = fx.task(w.project(), w.todo(), "NOT_STARTED", w.owner());
        UUID severity = fx.field(w.project(), "severity", "SINGLE_SELECT");
        UUID low = fx.option(severity);
        UUID high = fx.option(severity);
        UUID labels = fx.field(w.project(), "labels", "MULTI_SELECT");
        UUID bug = fx.option(labels);
        UUID ui = fx.option(labels);
        String single = "INSERT INTO task_field_option_values (task_id, field_id, project_id, option_id) VALUES (?, ?, ?, ?)";
        String multi = "INSERT INTO task_field_multi_option_values (task_id, field_id, project_id, option_id) VALUES (?, ?, ?, ?)";

        ok(single, task, severity, w.project(), low);
        rejects(DUPLICATE_KEY, "PRIMARY", single, task, severity, w.project(), high);
        ok(multi, task, labels, w.project(), bug);
        ok(multi, task, labels, w.project(), ui);
        rejects(DUPLICATE_KEY, "PRIMARY", multi, task, labels, w.project(), bug);
    }

    @Test
    @DisplayName("INV-35: NUMBER 값은 DECIMAL(38,9) 범위 — 정수부 30자리 이상 거부")
    void numberValueRange() throws Exception {
        World w = world();
        UUID task = fx.task(w.project(), w.todo(), "NOT_STARTED", w.owner());
        UUID other = fx.task(w.project(), w.todo(), "NOT_STARTED", w.owner());
        UUID estimate = fx.field(w.project(), "estimate", "NUMBER");
        String sql = "INSERT INTO task_field_number_values (task_id, field_id, project_id, number_value) VALUES (?, ?, ?, ?)";

        ok(sql, task, estimate, w.project(), new BigDecimal("99999999999999999999999999999.999999999"));
        rejects(OUT_OF_RANGE, "number_value", sql, other, estimate, w.project(), new BigDecimal("100000000000000000000000000000"));
    }

    @Test
    @DisplayName("INV-34: TEXT 값은 1~5,000자, BOOLEAN 값은 0/1")
    void textAndBooleanValueRules() throws Exception {
        World w = world();
        UUID task = fx.task(w.project(), w.todo(), "NOT_STARTED", w.owner());
        UUID note = fx.field(w.project(), "note", "TEXT");
        UUID flag = fx.field(w.project(), "flag", "BOOLEAN");

        rejects(CHECK_CONSTRAINT_FAILED, "ck_task_field_text_values__text_value_length",
                "INSERT INTO task_field_text_values (task_id, field_id, project_id, text_value) VALUES (?, ?, ?, '')", task, note, w.project());
        rejects(CHECK_CONSTRAINT_FAILED, "ck_task_field_text_values__text_value_length",
                "INSERT INTO task_field_text_values (task_id, field_id, project_id, text_value) VALUES (?, ?, ?, ?)", task, note, w.project(), "가".repeat(5_001));
        ok("INSERT INTO task_field_text_values (task_id, field_id, project_id, text_value) VALUES (?, ?, ?, ?)", task, note, w.project(), "😀".repeat(5_000));
        rejects(CHECK_CONSTRAINT_FAILED, "ck_task_field_boolean_values__boolean_value_bool",
                "INSERT INTO task_field_boolean_values (task_id, field_id, project_id, boolean_value) VALUES (?, ?, ?, 7)", task, flag, w.project());
        ok("INSERT INTO task_field_boolean_values (task_id, field_id, project_id, boolean_value) VALUES (?, ?, ?, 0)", task, flag, w.project());
    }
}
