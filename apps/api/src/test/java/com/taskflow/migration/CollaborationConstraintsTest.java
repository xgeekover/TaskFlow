package com.taskflow.migration;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 마일스톤·댓글·첨부·알림·활동 이력 불변식 (erd-v1 §4 INV-23~28, 31, 34, 37, 39~43). */
class CollaborationConstraintsTest extends ConstraintTestSupport {

    private static final String TS = Fixture.TS;
    private static final String INSERT_ATTACHMENT = "INSERT INTO attachments (id, task_id, comment_id, uploaded_by, file_name, storage_key, content_type, size_bytes, sha256, created_at) "
            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
    private static final String INSERT_NOTIFICATION = "INSERT INTO notifications (id, recipient_id, type, actor_id, project_id, task_id, comment_id, dedupe_key, created_at) "
            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)";
    private static final String INSERT_ACTIVITY = "INSERT INTO task_activities (id, project_id, task_id, actor_id, type, field, custom_field_id, cause, old_value, new_value, created_at) "
            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
    private static final String INSERT_COMMENT = "INSERT INTO task_comments (id, task_id, author_id, body, deleted_at, deleted_by, created_at, updated_at) "
            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)";
    /** 사람이 직접 한 변경(계약 {@code TaskActivityCause.USER}) — 연쇄 변경이 아닌 활동 행의 원인. */
    private static final String USER = "USER";

    @Test
    @DisplayName("INV-23: 마일스톤 연결은 같은 프로젝트, Task 당 최대 1개 (D-023)")
    void milestoneLinkRules() throws Exception {
        World w = world();
        UUID task = fx.task(w.project(), w.todo(), "NOT_STARTED", w.owner());
        UUID beta = fx.milestone(w.project());
        UUID ga = fx.milestone(w.project());
        UUID foreign = fx.milestone(w.otherProject());
        String sql = "INSERT INTO milestone_tasks (task_id, milestone_id, project_id, created_at) VALUES (?, ?, ?, ?)";

        ok(sql, task, beta, w.project(), TS);
        rejects(DUPLICATE_KEY, "PRIMARY", sql, task, ga, w.project(), TS);
        UUID other = fx.task(w.project(), w.todo(), "NOT_STARTED", w.owner());
        rejects(NO_REFERENCED_ROW, "fk_milestone_tasks__milestones", sql, other, foreign, w.project(), TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_milestones__status", "UPDATE milestones SET status = 'DONE' WHERE id = ?", beta);
    }

    @Test
    @DisplayName("INV-24: 대댓글의 부모 댓글은 같은 Task (D-024)")
    void replyParentIsOnTheSameTask() throws Exception {
        World w = world();
        UUID task = fx.task(w.project(), w.todo(), "NOT_STARTED", w.owner());
        UUID otherTask = fx.task(w.project(), w.todo(), "NOT_STARTED", w.owner());
        UUID top = fx.comment(task, w.member(), null);

        fx.comment(task, w.owner(), top);
        rejects(NO_REFERENCED_ROW, "fk_task_comments__task_comments__parent",
                "INSERT INTO task_comments (id, task_id, parent_comment_id, author_id, body, created_at, updated_at) VALUES (?, ?, ?, ?, 'reply', ?, ?)",
                Fixture.newId(), otherTask, top, w.owner(), TS, TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_task_comments__not_own_parent",
                "UPDATE task_comments SET parent_comment_id = id WHERE id = ?", top);
    }

    @Test
    @DisplayName("INV-25: 댓글 첨부는 같은 Task 의 댓글 (D-025)")
    void commentAttachmentIsOnTheSameTask() throws Exception {
        World w = world();
        UUID task = fx.task(w.project(), w.todo(), "NOT_STARTED", w.owner());
        UUID otherTask = fx.task(w.project(), w.todo(), "NOT_STARTED", w.owner());
        UUID comment = fx.comment(task, w.member(), null);

        ok(INSERT_ATTACHMENT, Fixture.newId(), task, comment, w.member(), "report.pdf", "2026/10/" + Fixture.newId(), "application/pdf", 2048, new byte[32], TS);
        ok(INSERT_ATTACHMENT, Fixture.newId(), task, null, w.member(), "스크린샷 1.png", "2026/10/" + Fixture.newId(), "image/png", 1024, new byte[32], TS);
        rejects(NO_REFERENCED_ROW, "fk_attachments__task_comments",
                INSERT_ATTACHMENT, Fixture.newId(), otherTask, comment, w.member(), "x.pdf", "2026/10/" + Fixture.newId(), "application/pdf", 1, new byte[32], TS);
    }

    @Test
    @DisplayName("INV-26: 저장 키는 유일하고 경로가 안전하다, MIME 은 소문자 type/subtype (크기는 INV-43)")
    void storageKeyAndContentTypeRules() throws Exception {
        World w = world();
        UUID task = fx.task(w.project(), w.todo(), "NOT_STARTED", w.owner());
        String key = "2026/10/" + Fixture.newId();

        ok(INSERT_ATTACHMENT, Fixture.newId(), task, null, w.owner(), "doc.docx", key,
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document", 10, new byte[32], TS);
        rejects(DUPLICATE_KEY, "uq_attachments__storage_key",
                INSERT_ATTACHMENT, Fixture.newId(), task, null, w.owner(), "dup.png", key, "image/png", 1, new byte[32], TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_attachments__storage_key_format",
                INSERT_ATTACHMENT, Fixture.newId(), task, null, w.owner(), "evil.png", "2026/../../etc/passwd", "image/png", 1, new byte[32], TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_attachments__storage_key_format",
                INSERT_ATTACHMENT, Fixture.newId(), task, null, w.owner(), "abs.png", "/var/data/x", "image/png", 1, new byte[32], TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_attachments__content_type_format",
                INSERT_ATTACHMENT, Fixture.newId(), task, null, w.owner(), "ct.png", "2026/10/" + Fixture.newId(), "Image/PNG; charset=x", 1, new byte[32], TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_attachments__file_name_not_blank",
                INSERT_ATTACHMENT, Fixture.newId(), task, null, w.owner(), "  ", "2026/10/" + Fixture.newId(), "image/png", 1, new byte[32], TS);
    }

    @Test
    @DisplayName("INV-27: 알림은 (수신자, dedupe_key) 로 중복 생성되지 않는다 (D-026)")
    void notificationDedupe() throws Exception {
        World w = world();
        UUID task = fx.task(w.project(), w.todo(), "NOT_STARTED", w.owner());
        String key = "due_soon:" + task + ":2026-10-26";

        ok(INSERT_NOTIFICATION, Fixture.newId(), w.member(), "TASK_DUE_SOON", null, w.project(), task, null, key, TS);
        rejects(DUPLICATE_KEY, "uq_notifications__recipient_id_dedupe_key",
                INSERT_NOTIFICATION, Fixture.newId(), w.member(), "TASK_DUE_SOON", null, w.project(), task, null, key, TS);
        ok(INSERT_NOTIFICATION, Fixture.newId(), w.owner(), "TASK_DUE_SOON", null, w.project(), task, null, key, TS);
    }

    @Test
    @DisplayName("INV-28: 알림 참조 정합 — 댓글 ∈ Task ∈ 프로젝트, 유형별 필수 참조")
    void notificationReferences() throws Exception {
        World w = world();
        UUID task = fx.task(w.project(), w.todo(), "NOT_STARTED", w.owner());
        UUID otherTask = fx.task(w.project(), w.todo(), "NOT_STARTED", w.owner());
        UUID comment = fx.comment(task, w.owner(), null);

        ok(INSERT_NOTIFICATION, Fixture.newId(), w.member(), "TASK_COMMENTED", w.owner(), w.project(), task, comment, "commented:" + comment, TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_notifications__comment_types_have_comment",
                INSERT_NOTIFICATION, Fixture.newId(), w.member(), "COMMENT_REPLIED", w.owner(), w.project(), task, null, "replied:x", TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_notifications__task_types_have_task",
                INSERT_NOTIFICATION, Fixture.newId(), w.member(), "TASK_OVERDUE", null, null, null, null, "overdue:x", TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_notifications__task_requires_project",
                INSERT_NOTIFICATION, Fixture.newId(), w.member(), "TASK_ASSIGNED", w.owner(), null, task, null, "assigned:y", TS);
        rejects(NO_REFERENCED_ROW, "fk_notifications__task_comments",
                INSERT_NOTIFICATION, Fixture.newId(), w.member(), "TASK_COMMENTED", w.owner(), w.project(), otherTask, comment, "commented:z", TS);
        rejects(NO_REFERENCED_ROW, "fk_notifications__tasks",
                INSERT_NOTIFICATION, Fixture.newId(), w.member(), "TASK_ASSIGNED", w.owner(), w.otherProject(), task, null, "assigned:z", TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_notifications__type",
                INSERT_NOTIFICATION, Fixture.newId(), w.member(), "task_assigned", w.owner(), w.project(), task, null, "assigned:w", TS);
    }

    @Test
    @DisplayName("INV-31: 소프트 삭제 정보는 짝으로 (댓글·첨부)")
    void softDeleteColumnsAreConsistent() throws Exception {
        World w = world();
        UUID task = fx.task(w.project(), w.todo(), "NOT_STARTED", w.owner());
        UUID comment = fx.comment(task, w.member(), null);
        UUID attachment = Fixture.newId();
        ok(INSERT_ATTACHMENT, attachment, task, null, w.member(), "a.png", "2026/10/" + Fixture.newId(), "image/png", 1, new byte[32], TS);

        // 본문은 지운 채(INV-42 를 만족시키고) 삭제자만 빠뜨린다 — 짝 규칙 하나만 어기게.
        rejects(CHECK_CONSTRAINT_FAILED, "ck_task_comments__deleted_pair", "UPDATE task_comments SET deleted_at = ?, body = NULL WHERE id = ?", TS, comment);
        ok("UPDATE task_comments SET deleted_at = ?, deleted_by = ?, body = NULL, version = version + 1 WHERE id = ?", TS, w.member(), comment);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_attachments__deleted_pair", "UPDATE attachments SET deleted_by = ? WHERE id = ?", w.owner(), attachment);
        ok("UPDATE attachments SET deleted_at = ?, deleted_by = ? WHERE id = ?", TS, w.owner(), attachment);
    }

    @Test
    @DisplayName("INV-34: 댓글 본문은 1~10,000자 (삭제되지 않은 댓글 — 삭제된 댓글은 INV-42)")
    void commentBodyLength() throws Exception {
        World w = world();
        UUID task = fx.task(w.project(), w.todo(), "NOT_STARTED", w.owner());
        String sql = "INSERT INTO task_comments (id, task_id, author_id, body, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?)";

        ok(sql, Fixture.newId(), task, w.owner(), "😀".repeat(10_000), TS, TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_task_comments__body_matches_deleted", sql, Fixture.newId(), task, w.owner(), "a".repeat(10_001), TS, TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_task_comments__body_matches_deleted", sql, Fixture.newId(), task, w.owner(), "", TS, TS);
    }

    @Test
    @DisplayName("INV-37: 활동 이력 — field = CUSTOM_FIELD ⇔ custom_field_id, 코드는 UPPER_SNAKE, 값은 JSON")
    void activityFieldRules() throws Exception {
        World w = world();
        UUID task = fx.task(w.project(), w.todo(), "NOT_STARTED", w.owner());
        UUID field = fx.field(w.project(), "estimate", "NUMBER");

        ok(INSERT_ACTIVITY, Fixture.newId(), w.project(), task, w.owner(), "CREATED", null, null, USER, null, null, TS);
        ok(INSERT_ACTIVITY, Fixture.newId(), w.project(), task, w.owner(), "UPDATED", "CUSTOM_FIELD", field, USER, "12.5", "13", TS);
        ok(INSERT_ACTIVITY, Fixture.newId(), w.project(), task, w.owner(), "UPDATED", "TITLE", null, USER, "\"a\"", "\"b\"", TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_task_activities__custom_field_pair",
                INSERT_ACTIVITY, Fixture.newId(), w.project(), task, w.owner(), "UPDATED", "CUSTOM_FIELD", null, USER, null, null, TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_task_activities__custom_field_pair",
                INSERT_ACTIVITY, Fixture.newId(), w.project(), task, w.owner(), "UPDATED", "TITLE", field, USER, null, null, TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_task_activities__custom_field_pair",
                INSERT_ACTIVITY, Fixture.newId(), w.project(), task, w.owner(), "CREATED", null, field, USER, null, null, TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_task_activities__field_format",
                INSERT_ACTIVITY, Fixture.newId(), w.project(), task, w.owner(), "UPDATED", "title", null, USER, null, null, TS);
        // field 없는 소문자 유형 — 'updated' + field 였다면 INV-41(field ⇔ UPDATED)도 함께 어겨 어느 제약이 막았는지 흐려진다.
        rejects(CHECK_CONSTRAINT_FAILED, "ck_task_activities__type_format",
                INSERT_ACTIVITY, Fixture.newId(), w.project(), task, w.owner(), "created", null, null, USER, null, null, TS);
        rejects(CHECK_CONSTRAINT_FAILED, "old_value",
                INSERT_ACTIVITY, Fixture.newId(), w.project(), task, w.owner(), "UPDATED", "TITLE", null, USER, "not json", null, TS);
        rejects(NO_REFERENCED_ROW, "fk_task_activities__tasks",
                INSERT_ACTIVITY, Fixture.newId(), w.otherProject(), task, w.owner(), "CREATED", null, null, USER, null, null, TS);
    }

    @Test
    @DisplayName("INV-39: 활동 원인 cause 는 계약 TaskActivityCause 6값 중 하나 — NOT NULL, 생략하면 USER, 대소문자·끝 공백까지 정확 (D-048 A-02)")
    void activityCauseIsAContractCode() throws Exception {
        World w = world();
        UUID task = fx.task(w.project(), w.todo(), "NOT_STARTED", w.owner());
        String assignee = "{\"id\":\"" + w.member() + "\",\"displayName\":\"Tester\"}";

        ok(INSERT_ACTIVITY, Fixture.newId(), w.project(), task, w.owner(), "UPDATED", "TITLE", null, USER, "\"a\"", "\"b\"", TS);
        ok(INSERT_ACTIVITY, Fixture.newId(), w.project(), task, w.owner(), "UPDATED", "ASSIGNEE", null, "MEMBER_REMOVED", assignee, "null", TS);
        ok(INSERT_ACTIVITY, Fixture.newId(), w.project(), task, w.owner(), "UPDATED", "ASSIGNEE", null, "ROLE_CHANGED", assignee, "null", TS);
        ok(INSERT_ACTIVITY, Fixture.newId(), w.project(), task, w.owner(), "UPDATED", "STATUS", null, "STATUS_ARCHIVED", null, null, TS);
        ok(INSERT_ACTIVITY, Fixture.newId(), w.project(), task, w.owner(), "ARCHIVED", null, null, "PARENT_ARCHIVED", null, null, TS);
        ok(INSERT_ACTIVITY, Fixture.newId(), w.project(), task, w.owner(), "RESTORED", null, null, "PARENT_RESTORED", null, null, TS);

        UUID implicit = Fixture.newId();
        ok("INSERT INTO task_activities (id, project_id, task_id, actor_id, type, created_at) VALUES (?, ?, ?, ?, 'CREATED', ?)",
                implicit, w.project(), task, w.owner(), TS);
        assertThat(count("SELECT COUNT(*) FROM task_activities WHERE id = ? AND cause = 'USER'", implicit)).as("생략하면 USER").isEqualTo(1);

        rejects(COLUMN_CANNOT_BE_NULL, "cause",
                INSERT_ACTIVITY, Fixture.newId(), w.project(), task, w.owner(), "CREATED", null, null, null, null, null, TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_task_activities__cause",
                INSERT_ACTIVITY, Fixture.newId(), w.project(), task, w.owner(), "CREATED", null, null, "SYSTEM", null, null, TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_task_activities__cause",   // P1-T02 명세 초안의 이름 — 계약은 ROLE_CHANGED
                INSERT_ACTIVITY, Fixture.newId(), w.project(), task, w.owner(), "UPDATED", "ASSIGNEE", null, "ROLE_CHANGED_TO_VIEWER", null, null, TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_task_activities__cause",
                INSERT_ACTIVITY, Fixture.newId(), w.project(), task, w.owner(), "UPDATED", "ASSIGNEE", null, "member_removed", null, null, TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_task_activities__cause",
                INSERT_ACTIVITY, Fixture.newId(), w.project(), task, w.owner(), "CREATED", null, null, "USER ", null, null, TS);
    }

    @Test
    @DisplayName("INV-40: 설명(DESCRIPTION) 변경 이력은 값 없이 기록한다 (D-044)")
    void descriptionActivityHasNoValues() throws Exception {
        World w = world();
        UUID task = fx.task(w.project(), w.todo(), "NOT_STARTED", w.owner());

        ok(INSERT_ACTIVITY, Fixture.newId(), w.project(), task, w.owner(), "UPDATED", "DESCRIPTION", null, USER, null, null, TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_task_activities__description_without_values",
                INSERT_ACTIVITY, Fixture.newId(), w.project(), task, w.owner(), "UPDATED", "DESCRIPTION", null, USER, "\"old body\"", "\"new body\"", TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_task_activities__description_without_values",
                INSERT_ACTIVITY, Fixture.newId(), w.project(), task, w.owner(), "UPDATED", "DESCRIPTION", null, USER, null, "\"new body\"", TS);
    }

    @Test
    @DisplayName("INV-41: 활동 field 는 type = UPDATED 일 때만 있고, UPDATED 면 반드시 있다 (D-048 A-21, 계약 TaskActivity.field)")
    void activityFieldOnlyForUpdated() throws Exception {
        World w = world();
        UUID task = fx.task(w.project(), w.todo(), "NOT_STARTED", w.owner());
        UUID other = fx.task(w.project(), w.todo(), "NOT_STARTED", w.owner());
        String dependency = "{\"dependencyId\":\"" + Fixture.newId() + "\",\"role\":\"SUCCESSOR\",\"task\":{\"id\":\"" + other + "\",\"title\":\"Task\"}}";

        ok(INSERT_ACTIVITY, Fixture.newId(), w.project(), task, w.owner(), "UPDATED", "PRIORITY", null, USER, "\"NONE\"", "\"HIGH\"", TS);
        ok(INSERT_ACTIVITY, Fixture.newId(), w.project(), task, w.owner(), "CREATED", null, null, USER, null, null, TS);
        ok(INSERT_ACTIVITY, Fixture.newId(), w.project(), task, w.owner(), "DEPENDENCY_ADDED", null, null, USER, null, dependency, TS);

        rejects(CHECK_CONSTRAINT_FAILED, "ck_task_activities__field_matches_type",   // UPDATED 인데 무엇이 바뀌었는지 없음
                INSERT_ACTIVITY, Fixture.newId(), w.project(), task, w.owner(), "UPDATED", null, null, USER, "\"a\"", "\"b\"", TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_task_activities__field_matches_type",   // UPDATED 가 아닌데 field 있음
                INSERT_ACTIVITY, Fixture.newId(), w.project(), task, w.owner(), "ARCHIVED", "STATUS", null, "PARENT_ARCHIVED", null, null, TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_task_activities__field_matches_type",
                INSERT_ACTIVITY, Fixture.newId(), w.project(), task, w.owner(), "ATTACHMENT_ADDED", "TITLE", null, USER, null, null, TS);
    }

    @Test
    @DisplayName("INV-42: 삭제되지 않은 댓글의 본문은 1~10,000자, 삭제된 댓글의 본문은 NULL — 삭제하면 본문을 지운다 (D-046·D-048 A-01)")
    void deletedCommentHasNoBody() throws Exception {
        World w = world();
        UUID task = fx.task(w.project(), w.todo(), "NOT_STARTED", w.owner());

        // 행 단위: 살아 있는 댓글의 NULL 본문은 거부 — CHECK 는 UNKNOWN 을 통과시키므로 식에 'body IS NOT NULL' 이 있어야 잡힌다.
        rejects(CHECK_CONSTRAINT_FAILED, "ck_task_comments__body_matches_deleted",
                INSERT_COMMENT, Fixture.newId(), task, w.member(), null, null, null, TS, TS);
        ok(INSERT_COMMENT, Fixture.newId(), task, w.member(), null, TS, w.member(), TS, TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_task_comments__body_matches_deleted",
                INSERT_COMMENT, Fixture.newId(), task, w.member(), "남은 본문", TS, w.member(), TS, TS);

        // 삭제 흐름: 본문을 지우지 않은 소프트 삭제는 거부, 지우면 통과 — 행과 대댓글은 남는다.
        UUID top = fx.comment(task, w.member(), null);
        fx.comment(task, w.owner(), top);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_task_comments__body_matches_deleted",
                "UPDATE task_comments SET deleted_at = ?, deleted_by = ?, version = version + 1 WHERE id = ?", TS, w.member(), top);
        assertThat(ok("UPDATE task_comments SET deleted_at = ?, deleted_by = ?, body = NULL, version = version + 1 WHERE id = ?",
                TS, w.member(), top)).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM task_comments WHERE id = ? AND body IS NULL AND deleted_at IS NOT NULL", top)).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM task_comments WHERE parent_comment_id = ?", top)).as("대댓글 유지").isEqualTo(1);

        // 삭제된 댓글에 본문을 다시 쓰거나, 본문 없이 되살릴 수 없다.
        rejects(CHECK_CONSTRAINT_FAILED, "ck_task_comments__body_matches_deleted", "UPDATE task_comments SET body = ? WHERE id = ?", "되살린 본문", top);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_task_comments__body_matches_deleted",
                "UPDATE task_comments SET deleted_at = NULL, deleted_by = NULL WHERE id = ?", top);
    }

    @Test
    @DisplayName("INV-43: 첨부 크기는 1바이트 이상 — 빈 파일 거부 (D-048 A-20, 계약 Attachment.sizeBytes minimum 1)")
    void attachmentIsNeverEmpty() throws Exception {
        World w = world();
        UUID task = fx.task(w.project(), w.todo(), "NOT_STARTED", w.owner());

        ok(INSERT_ATTACHMENT, Fixture.newId(), task, null, w.owner(), "one-byte.txt", "2026/10/" + Fixture.newId(), "text/plain", 1, new byte[32], TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_attachments__size_positive",
                INSERT_ATTACHMENT, Fixture.newId(), task, null, w.owner(), "empty.txt", "2026/10/" + Fixture.newId(), "text/plain", 0, new byte[32], TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_attachments__size_positive",
                INSERT_ATTACHMENT, Fixture.newId(), task, null, w.owner(), "neg.png", "2026/10/" + Fixture.newId(), "image/png", -1, new byte[32], TS);
    }
}
