package com.taskflow.collaboration.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * 댓글 도메인 규칙 (TS-11 단위 — D-024·D-046·D-048 A-01·D-049, FR-202~FR-205): 엔터티 불변식(DB CHECK 와 같은 식), 부모 판정(같은 Task
 * 의 최상위 — 없음·다른 Task·대댓글을 구분하지 않는다), 삭제 = 본문 제거, 대댓글 500 경계, 수정·삭제 권한, 본문이 {@code toString} 에
 * 나오지 않음(D-046).
 */
class CommentDomainTest {

    private static final UUID TASK = UUID.fromString("0192f1a0-0000-7000-8000-00000000000a");
    private static final UUID OTHER_TASK = UUID.fromString("0192f1a0-0000-7000-8000-00000000000b");
    private static final UUID AUTHOR = UUID.fromString("0192f1a0-0000-7000-8000-0000000000a1");
    private static final UUID STRANGER = UUID.fromString("0192f1a0-0000-7000-8000-0000000000a2");
    private static final Instant NOW = Instant.parse("2026-10-25T03:00:00Z");
    private static final String CANARY = "CANARY-domain-비밀 메모";

    // ── 불변식 ─────────────────────────────────────────────────────────────────────

    @Test
    @Tag("TS-11")
    void aNewCommentStartsUnchangedWithTheGivenBodyVerbatim() {
        Comment comment = Comment.write(UUID.randomUUID(), TASK, null, AUTHOR, "  원문 그대로 <b>x</b>  ", NOW);

        assertThat(comment.body()).as("앞뒤 공백·태그를 바꾸지 않는다(AC-203)").isEqualTo("  원문 그대로 <b>x</b>  ");
        assertThat(comment.version()).isZero();
        assertThat(comment.editedAt()).isNull();
        assertThat(comment.deleted()).isFalse();
        assertThat(comment.isReply()).isFalse();
        assertThat(comment.createdAt()).isEqualTo(NOW).isEqualTo(comment.updatedAt());
    }

    @Test
    @Tag("D-046")
    void deletingRemovesTheBodyAndRecordsWhoAndWhen() {
        Comment comment = Comment.write(UUID.randomUUID(), TASK, null, AUTHOR, CANARY, NOW);
        Instant later = NOW.plusSeconds(60);

        Comment deleted = comment.delete(STRANGER, later);

        assertThat(deleted.body()).as("본문을 지운다(DB 에도 남지 않게)").isNull();
        assertThat(deleted.deleted()).isTrue();
        assertThat(deleted.deletedAt()).isEqualTo(later);
        assertThat(deleted.deletedBy()).isEqualTo(STRANGER);
        assertThat(deleted.updatedAt()).isEqualTo(later);
        assertThat(deleted.authorId()).as("작성자는 남는다(자리 표시)").isEqualTo(AUTHOR);
        assertThatThrownBy(() -> deleted.delete(AUTHOR, later)).as("두 번 삭제하지 않는다(서비스가 멱등 204 로 먼저 끝낸다)")
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> deleted.edit("되살리기", later)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void editingKeepsIdentityAndMarksTheEdit() {
        Comment comment = Comment.write(UUID.randomUUID(), TASK, null, AUTHOR, "처음", NOW);
        Instant later = NOW.plusSeconds(5);

        Comment edited = comment.edit("고침", later);

        assertThat(edited.body()).isEqualTo("고침");
        assertThat(edited.editedAt()).isEqualTo(later);
        assertThat(edited.updatedAt()).isEqualTo(later);
        assertThat(edited.createdAt()).isEqualTo(NOW);
        assertThat(edited.id()).isEqualTo(comment.id());
        assertThat(edited.version()).as("version 은 저장소의 조건 UPDATE 가 올린다").isEqualTo(comment.version());
        assertThat(comment.hasBody("처음")).isTrue();
        assertThat(comment.hasBody("처음 ")).as("공백 하나도 다른 본문").isFalse();
    }

    /** DB CHECK 와 같은 식 — 삭제됨 ⇔ 본문 null, 삭제 짝, 자기 자신이 부모가 아님, 본문 1~10,000 코드 포인트(공백뿐 금지). */
    @Test
    @Tag("TS-11")
    void theEntityRefusesStatesTheSchemaRefuses() {
        UUID id = UUID.randomUUID();
        assertThatThrownBy(() -> new Comment(id, TASK, null, AUTHOR, CANARY, null, NOW, STRANGER, 1, NOW, NOW))
                .as("삭제됐는데 본문이 남음").isInstanceOf(IllegalArgumentException.class)
                .hasMessageNotContaining(CANARY);
        assertThatThrownBy(() -> new Comment(id, TASK, null, AUTHOR, null, null, null, null, 0, NOW, NOW))
                .as("삭제되지 않았는데 본문 없음").isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Comment(id, TASK, null, AUTHOR, null, null, NOW, null, 0, NOW, NOW))
                .as("삭제 시각만 있음").isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Comment(id, TASK, id, AUTHOR, "x", null, null, null, 0, NOW, NOW))
                .as("자기 자신의 답글").isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Comment.write(id, TASK, null, AUTHOR, " \t\n　 ", NOW))
                .as("유니코드 공백뿐").isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Comment.write(id, TASK, null, AUTHOR, "a".repeat(10_001), NOW))
                .as("10,001자").isInstanceOf(IllegalArgumentException.class);
        assertThatCode(() -> Comment.write(id, TASK, null, AUTHOR, "a".repeat(10_000), NOW)).as("정확히 10,000자")
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> new Comment(id, TASK, null, AUTHOR, "x", null, null, null, -1, NOW, NOW))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Comment(id, TASK, null, AUTHOR, "", null, null, null, 0, NOW, NOW))
                .as("빈 본문(CHAR_LENGTH 0)").isInstanceOf(IllegalArgumentException.class);
    }

    /**
     * 생성자는 DB CHECK 와 같은 식만 본다 — DB 가 받아 준 행(예: SQL 로 넣은 공백뿐 본문)은 읽기에서 터지지 않는다. "공백뿐 금지"는 새 본문을
     * 쓰는 {@code write}·{@code edit} 의 규칙이다.
     */
    @Test
    void storedRowsThatTheSchemaAcceptsAreAlwaysReadable() {
        UUID id = UUID.randomUUID();
        Comment stored = new Comment(id, TASK, null, AUTHOR, "   ", null, null, null, 0, NOW, NOW);

        assertThat(stored.body()).isEqualTo("   ");
        assertThatThrownBy(() -> stored.edit("　", NOW)).isInstanceOf(IllegalArgumentException.class);
        assertThat(stored.edit("고친 본문", NOW).body()).isEqualTo("고친 본문");
        assertThat(CommentPolicies.isStorableBody("   ")).isTrue();
        assertThat(CommentPolicies.isValidBody("   ")).isFalse();
        assertThat(CommentPolicies.isStorableBody("😀".repeat(10_000))).isTrue();
        assertThat(CommentPolicies.isStorableBody("😀".repeat(10_001))).isFalse();
    }

    /** 길이는 코드 포인트로 센다(계약 maxLength = JSON Schema 문자 수, DB CHAR_LENGTH) — 보조 평면 문자는 UTF-16 두 단위지만 한 글자. */
    @Test
    void bodyLengthCountsCodePointsNotUtf16Units() {
        String tenThousandEmoji = "😀".repeat(10_000);
        assertThat(tenThousandEmoji.length()).isEqualTo(20_000);

        assertThat(CommentPolicies.isValidBody(tenThousandEmoji)).isTrue();
        assertThat(CommentPolicies.isValidBody(tenThousandEmoji + "😀")).isFalse();
        assertThat(CommentPolicies.isValidBody("")).isFalse();
        assertThat(CommentPolicies.isValidBody(null)).isFalse();
        assertThat(CommentPolicies.isValidBody("﻿ ")).as("BOM·공백뿐").isFalse();
        assertThat(CommentPolicies.isValidBody(" . ")).isTrue();
    }

    // ── 부모 판정 ─────────────────────────────────────────────────────────────────────

    /** 없음·다른 Task·대댓글 → 같은 422(셋을 구분하지 않는다). 삭제 여부는 보지 않는다 — 참조 판정이 먼저(D-065 원칙). */
    @Test
    @Tag("TS-11")
    void aParentMustBeATopLevelCommentOfTheSameTask() {
        Comment topLevel = Comment.write(UUID.randomUUID(), TASK, null, AUTHOR, "부모", NOW);
        Comment reply = Comment.write(UUID.randomUUID(), TASK, topLevel.id(), AUTHOR, "답글", NOW);
        Comment otherTask = Comment.write(UUID.randomUUID(), OTHER_TASK, null, AUTHOR, "남의 Task", NOW);
        Comment deletedTopLevel = topLevel.delete(AUTHOR, NOW);
        Comment deletedReply = reply.delete(AUTHOR, NOW);
        Comment deletedOtherTask = otherTask.delete(AUTHOR, NOW);

        assertThatCode(() -> CommentPolicies.requireValidParent(topLevel, TASK)).doesNotThrowAnyException();
        assertThatCode(() -> CommentPolicies.requireValidParent(deletedTopLevel, TASK))
                .as("삭제는 다음 단계(409)에서 본다").doesNotThrowAnyException();
        for (Comment invalid : new Comment[] {null, reply, otherTask, deletedReply, deletedOtherTask}) {
            assertThatThrownBy(() -> CommentPolicies.requireValidParent(invalid, TASK))
                    .isInstanceOfSatisfying(DomainException.class, e -> {
                        assertThat(e.errorCode()).isEqualTo(ErrorCode.INVALID_PARENT_COMMENT);
                        assertThat(e.detail()).isEqualTo(ErrorCode.INVALID_PARENT_COMMENT.defaultDetail());
                    });
        }
        assertThatThrownBy(() -> CommentPolicies.requireNotDeleted(deletedTopLevel))
                .isInstanceOfSatisfying(DomainException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.COMMENT_DELETED));
        assertThatCode(() -> CommentPolicies.requireNotDeleted(topLevel)).doesNotThrowAnyException();
    }

    /** 대댓글 500(삭제 포함 — 호출자가 센 값): 499 개면 하나 더 된다(500번째), 500 이면 422. */
    @Test
    @Tag("L-13")
    void aThreadHoldsAtMostFiveHundredReplies() {
        assertThatCode(() -> CommentPolicies.requireRoomForReply(0)).doesNotThrowAnyException();
        assertThatCode(() -> CommentPolicies.requireRoomForReply(499)).doesNotThrowAnyException();
        assertThatThrownBy(() -> CommentPolicies.requireRoomForReply(500))
                .isInstanceOfSatisfying(DomainException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.LIMIT_EXCEEDED));
        assertThatThrownBy(() -> CommentPolicies.requireRoomForReply(501)).isInstanceOf(DomainException.class);
    }

    // ── 권한 ─────────────────────────────────────────────────────────────────────

    /** 수정은 작성자만(MANAGER 도 아님), 삭제는 작성자 또는 MANAGER(D-013). */
    @Test
    @Tag("TS-11")
    void onlyTheAuthorEditsAndTheAuthorOrAManagerDeletes() {
        assertThat(CommentPolicies.canEdit(AUTHOR, AUTHOR)).isTrue();
        assertThat(CommentPolicies.canEdit(AUTHOR, STRANGER)).isFalse();

        assertThat(CommentPolicies.canDelete(AUTHOR, AUTHOR, false)).isTrue();
        assertThat(CommentPolicies.canDelete(AUTHOR, STRANGER, true)).as("MANAGER").isTrue();
        assertThat(CommentPolicies.canDelete(AUTHOR, STRANGER, false)).isFalse();
    }

    // ── 본문 비노출 ──────────────────────────────────────────────────────────────────

    /** {@code toString} 은 본문 대신 길이만 — 로그·예외 메시지로 새지 않는다(D-046). */
    @Test
    @Tag("D-046")
    void theBodyNeverAppearsInToString() {
        Comment comment = Comment.write(UUID.randomUUID(), TASK, null, AUTHOR, CANARY, NOW);

        assertThat(comment.toString()).doesNotContain(CANARY).contains("code points");
        assertThat(CommentPolicies.describeBody(CANARY)).doesNotContain(CANARY);
        assertThat(CommentPolicies.describeBody(null)).isEqualTo("null");
    }
}
