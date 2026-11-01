package com.taskflow.milestone.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** 마일스톤 도메인 규칙 (D-023·D-048 A-18·A-23·D-055) — 순수 Java 단위 테스트. */
class MilestoneDomainTest {

    private static final Instant NOW = Instant.parse("2026-11-01T00:00:00Z");
    private static final UUID PROJECT = UUID.fromString("01a19400-0000-7000-8000-000000000001");

    private static Milestone sample() {
        return Milestone.open(UUID.fromString("01a19400-0000-7000-8000-000000000002"), PROJECT, "베타", "설명",
                LocalDate.of(2026, 12, 1), NOW);
    }

    @Test
    void aNewMilestoneIsOpenAtVersionZeroAndNotArchived() {
        Milestone milestone = sample();
        assertThat(milestone.status()).isEqualTo(MilestoneStatus.OPEN);
        assertThat(milestone.version()).isZero();
        assertThat(milestone.archived()).isFalse();
        assertThat(milestone.createdAt()).isEqualTo(milestone.updatedAt()).isEqualTo(NOW);
    }

    @Test
    void invariantsMatchTheSchema() {
        assertThatThrownBy(() -> Milestone.open(UUID.randomUUID(), PROJECT, " 　", null, LocalDate.of(2026, 1, 1),
                NOW)).as("유니코드 공백뿐인 이름").isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Milestone.open(UUID.randomUUID(), PROJECT, "이름", null, null, NOW))
                .as("목표일 필수(due_date NOT NULL)").isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new Milestone(UUID.randomUUID(), PROJECT, "이름", null, LocalDate.of(2026, 1, 1),
                MilestoneStatus.OPEN, null, -1, NOW, NOW)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Milestone(UUID.randomUUID(), PROJECT, "이름", null, LocalDate.of(2026, 1, 1), null,
                null, 0, NOW, NOW)).isInstanceOf(NullPointerException.class);
    }

    /** 같은 값이면 변경이 아니다(D-055) — 이름·설명·목표일·상태·보관 중 하나라도 다르면 변경. version·시각은 비교하지 않는다. */
    @Test
    void sameContentComparesOnlyUserEditableValues() {
        Milestone milestone = sample();
        assertThat(milestone.withName("베타").sameContentAs(milestone)).isTrue();
        assertThat(new Milestone(milestone.id(), PROJECT, "베타", "설명", milestone.dueDate(), MilestoneStatus.OPEN, null,
                7, NOW.plusSeconds(5), NOW.plusSeconds(9)).sameContentAs(milestone)).isTrue();
        assertThat(milestone.withName("정식").sameContentAs(milestone)).isFalse();
        assertThat(milestone.withDescription(null).sameContentAs(milestone)).isFalse();
        assertThat(milestone.withDueDate(LocalDate.of(2026, 12, 2)).sameContentAs(milestone)).isFalse();
        assertThat(milestone.withStatus(MilestoneStatus.COMPLETED).sameContentAs(milestone)).isFalse();
        assertThat(milestone.archive(NOW).sameContentAs(milestone)).isFalse();
    }

    @Test
    void archiveAndRestoreToggleOnlyTheArchiveTime() {
        Milestone archived = sample().archive(NOW.plusSeconds(60));
        assertThat(archived.archived()).isTrue();
        assertThat(archived.archivedAt()).isEqualTo(NOW.plusSeconds(60));
        Milestone restored = archived.restore();
        assertThat(restored.archived()).isFalse();
        assertThat(restored.sameContentAs(sample())).isTrue();
    }

    /** 활성 500 — 499 까지는 하나 더 둘 수 있고 500 이면 422 LIMIT_EXCEEDED(D-048 A-23). */
    @Test
    void theActiveLimitIsFiveHundred() {
        assertThat(MilestonePolicies.MAX_ACTIVE_PER_PROJECT).isEqualTo(500);
        assertThatCode(() -> MilestonePolicies.requireBelowActiveLimit(499)).doesNotThrowAnyException();
        assertThatThrownBy(() -> MilestonePolicies.requireBelowActiveLimit(500)).isInstanceOf(DomainException.class)
                .satisfies(e -> assertThat(((DomainException) e).errorCode()).isEqualTo(ErrorCode.LIMIT_EXCEEDED));
        assertThatThrownBy(() -> MilestonePolicies.requireBelowActiveLimit(501)).isInstanceOf(DomainException.class);
    }

    @Test
    void statusCodesMatchTheContract() {
        assertThat(MilestoneStatus.values()).extracting(Enum::name).containsExactly("OPEN", "COMPLETED");
    }
}
