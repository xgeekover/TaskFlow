package com.taskflow.shared.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** 첨부 한도의 유효 값 규칙 (D-148, AC6) — Task·댓글 {@code min(S, W_f ?? S, P_f ?? S)}, 위키 {@code min(S, W_f ?? S)}, 용량 {@code min(Q, W_q ?? Q)}. */
class AttachmentCeilingsTest {

    private static final long MIB = 1_048_576L;
    private static final long S = 20 * MIB;
    private static final long Q = 2048 * MIB;
    private final AttachmentCeilings ceilings = new AttachmentCeilings(S, Q);

    @Test
    void nullSettingsInheritTheServerValues() {
        assertThat(ceilings.effectiveTaskCommentFileLimit(null, null)).isEqualTo(S);
        assertThat(ceilings.workspaceFileLimit(null)).isEqualTo(S);
        assertThat(ceilings.effectiveQuota(null)).isEqualTo(Q);
        assertThat(ceilings.effectiveTaskCommentFileLimit(10 * MIB, null)).as("프로젝트 null → 워크스페이스 값").isEqualTo(10 * MIB);
        assertThat(ceilings.effectiveTaskCommentFileLimit(null, 5 * MIB)).as("워크스페이스 null → 서버 값과 프로젝트 값 중 작은 값")
                .isEqualTo(5 * MIB);
    }

    @Test
    void aProjectValueLowerThanTheWorkspaceValueApplies() {
        assertThat(ceilings.effectiveTaskCommentFileLimit(10 * MIB, 3 * MIB)).isEqualTo(3 * MIB);
    }

    @Test
    void aProjectValueHigherThanTheWorkspaceValueIsClamped() {
        assertThat(ceilings.effectiveTaskCommentFileLimit(10 * MIB, 15 * MIB)).isEqualTo(10 * MIB);
        assertThat(ceilings.effectiveTaskCommentFileLimit(null, 40 * MIB)).as("프로젝트 값이 서버 값보다 커도 서버 값").isEqualTo(S);
    }

    @Test
    void aWorkspaceValueHigherThanTheServerValueIsClamped() {
        assertThat(ceilings.workspaceFileLimit(100 * MIB)).isEqualTo(S);
        assertThat(ceilings.effectiveTaskCommentFileLimit(100 * MIB, null)).isEqualTo(S);
        assertThat(ceilings.effectiveQuota(4096 * MIB)).isEqualTo(Q);
    }

    @Test
    void theWikiLimitIgnoresTheProjectValue() {
        // 위키 파일은 워크스페이스 단위 — workspaceFileLimit 은 프로젝트 값을 받지 않는다
        assertThat(ceilings.workspaceFileLimit(10 * MIB)).isEqualTo(10 * MIB);
        assertThat(ceilings.effectiveTaskCommentFileLimit(10 * MIB, 2 * MIB)).isEqualTo(2 * MIB);
        assertThat(ceilings.workspaceFileLimit(10 * MIB)).as("프로젝트 값이 있어도 위키 값은 그대로").isEqualTo(10 * MIB);
    }

    @Test
    void theQuotaIsTheSmallerOfServerAndWorkspace() {
        assertThat(ceilings.effectiveQuota(MIB)).isEqualTo(MIB);
        assertThat(ceilings.effectiveQuota(Q - MIB)).isEqualTo(Q - MIB);
    }

    @Test
    void valuesExactlyAtABoundAreAllowedAndOneUnitAboveIsNot() {
        assertThat(ceilings.allowsWorkspaceFileSetting(S)).isTrue();
        assertThat(ceilings.allowsWorkspaceFileSetting(S + MIB)).isFalse();
        assertThat(ceilings.allowsWorkspaceFileSetting(null)).as("지움은 늘 허용").isTrue();
        assertThat(ceilings.allowsWorkspaceQuotaSetting(Q)).isTrue();
        assertThat(ceilings.allowsWorkspaceQuotaSetting(Q + MIB)).isFalse();
        assertThat(ceilings.allowsWorkspaceQuotaSetting(null)).isTrue();
        assertThat(ceilings.allowsProjectFileSetting(10 * MIB, 10 * MIB)).as("워크스페이스 값과 같음").isTrue();
        assertThat(ceilings.allowsProjectFileSetting(11 * MIB, 10 * MIB)).isFalse();
        assertThat(ceilings.allowsProjectFileSetting(S, null)).as("워크스페이스 null → 서버 값까지").isTrue();
        assertThat(ceilings.allowsProjectFileSetting(S + MIB, null)).isFalse();
        assertThat(ceilings.allowsProjectFileSetting(S, 100 * MIB)).as("워크스페이스 값이 서버 값보다 크면 서버 값까지").isTrue();
        assertThat(ceilings.allowsProjectFileSetting(S + MIB, 100 * MIB)).isFalse();
        assertThat(ceilings.allowsProjectFileSetting(null, MIB)).isTrue();
        assertThat(ceilings.effectiveTaskCommentFileLimit(S, S)).isEqualTo(S);
    }

    @Test
    void serverValuesMustBePositive() {
        assertThatThrownBy(() -> new AttachmentCeilings(0, Q)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AttachmentCeilings(S, 0)).isInstanceOf(IllegalArgumentException.class);
    }
}
