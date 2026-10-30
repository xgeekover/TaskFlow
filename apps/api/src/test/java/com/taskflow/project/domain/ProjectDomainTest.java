package com.taskflow.project.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskflow.identity.domain.Language;
import com.taskflow.project.application.ProjectViews.TaskCountsView;
import com.taskflow.project.application.spi.ProjectTaskCounts;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.workspace.domain.WorkspaceRole;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** 프로젝트 도메인 규칙 — 유효 역할(D-013), 일정(D-022), 담당 자격(D-020), 기본 이름(FR-328), 진행률(D-015). */
class ProjectDomainTest {

    @ParameterizedTest(name = "워크스페이스 {0} + 명시 {1} → {2}")
    @CsvSource(nullValues = "-", value = {
            // 워크스페이스 OWNER·ADMIN 은 명시적 역할과 무관하게 암묵적 MANAGER
            "OWNER, -, MANAGER",
            "ADMIN, -, MANAGER",
            "OWNER, VIEWER, MANAGER",
            "ADMIN, MEMBER, MANAGER",
            // 워크스페이스 MEMBER 는 명시적 역할 그대로, 비구성원이면 접근 없음
            "MEMBER, MANAGER, MANAGER",
            "MEMBER, MEMBER, MEMBER",
            "MEMBER, VIEWER, VIEWER",
            "MEMBER, -, -",
            // 워크스페이스 구성원이 아니면 명시적 행이 있어도 접근 없음(FK 가 막는 상태지만 규칙으로도 닫는다)
            "-, MANAGER, -",
            "-, -, -"})
    void effectiveRoleFollowsD013(WorkspaceRole workspaceRole, ProjectRole explicitRole, ProjectRole expected) {
        assertThat(ProjectPolicies.effectiveRole(workspaceRole, explicitRole).orElse(null)).isEqualTo(expected);
    }

    @Test
    void roleRanksAndAssigneeEligibility() {
        assertThat(ProjectRole.MANAGER.isAtLeast(ProjectRole.MEMBER)).isTrue();
        assertThat(ProjectRole.MEMBER.isAtLeast(ProjectRole.MEMBER)).isTrue();
        assertThat(ProjectRole.VIEWER.isAtLeast(ProjectRole.MEMBER)).isFalse();
        assertThat(ProjectRole.MEMBER.isAtLeast(ProjectRole.MANAGER)).isFalse();
        assertThat(ProjectRole.MANAGER.canBeAssignee()).isTrue();
        assertThat(ProjectRole.MEMBER.canBeAssignee()).isTrue();
        assertThat(ProjectRole.VIEWER.canBeAssignee()).as("VIEWER 는 담당자가 될 수 없다(D-020)").isFalse();
    }

    @Test
    void scheduleRequiresStartNotAfterDue() {
        LocalDate day = LocalDate.of(2026, 11, 1);
        ProjectPolicies.requireValidSchedule(day, day); // 같은 날 허용(AC-023)
        ProjectPolicies.requireValidSchedule(null, day);
        ProjectPolicies.requireValidSchedule(day, null);
        ProjectPolicies.requireValidSchedule(null, null);
        assertThatThrownBy(() -> ProjectPolicies.requireValidSchedule(day.plusDays(1), day))
                .isInstanceOf(DomainException.class)
                .extracting(e -> ((DomainException) e).errorCode()).isEqualTo(ErrorCode.INVALID_SCHEDULE);
    }

    @Test
    void projectRecordRejectsAnInvalidSchedule() {
        Instant now = Instant.parse("2026-10-25T03:00:00Z");
        assertThatThrownBy(() -> new Project(UUID.randomUUID(), UUID.randomUUID(), null, "p", null, ProjectStatus.ACTIVE,
                LocalDate.of(2026, 12, 1), LocalDate.of(2026, 11, 1), UUID.randomUUID(), null, 0, now, now))
                .isInstanceOf(DomainException.class);
    }

    @Test
    void sameContentComparesOnlyUserEditableFields() {
        Instant now = Instant.parse("2026-10-25T03:00:00Z");
        UUID owner = UUID.randomUUID();
        Project base = new Project(UUID.randomUUID(), UUID.randomUUID(), null, "이름", "설명", ProjectStatus.ACTIVE, null,
                null, owner, null, 3, now, now);
        Project sameButMeta = new Project(base.id(), base.workspaceId(), null, "이름", "설명", ProjectStatus.ACTIVE, null,
                null, owner, now, 9, now.plusSeconds(5), now.plusSeconds(9));
        assertThat(base.sameContentAs(sameButMeta)).as("version·시각·보관은 내용이 아니다").isTrue();
        assertThat(base.sameContentAs(new Project(base.id(), base.workspaceId(), null, "이름", null,
                ProjectStatus.ACTIVE, null, null, owner, null, 3, now, now))).isFalse();
        assertThat(base.sameContentAs(new Project(base.id(), base.workspaceId(), null, "이름", "설명",
                ProjectStatus.ACTIVE, null, null, UUID.randomUUID(), null, 3, now, now))).as("소유자").isFalse();
    }

    @Test
    void defaultProjectNameFollowsTheSignUpLanguage() {
        assertThat(ProjectPolicies.defaultProjectName(Language.KO)).isEqualTo("내 할 일");
        assertThat(ProjectPolicies.defaultProjectName(Language.EN)).isEqualTo("My Tasks");
    }

    @Test
    void projectStatusOrderIsTheContractOrderAndDefaultIsActive() {
        assertThat(ProjectStatus.values()).containsExactly(ProjectStatus.PLANNED, ProjectStatus.ACTIVE,
                ProjectStatus.ON_HOLD, ProjectStatus.COMPLETED, ProjectStatus.CANCELLED);
        assertThat(ProjectStatus.DEFAULT).isEqualTo(ProjectStatus.ACTIVE);
    }

    /** 진행률 = DONE ÷ (전체 − CANCELLED), 분모 0 이면 null(D-015, A-08) — 완료와 취소를 섞지 않는다. */
    @Test
    void taskCountsTotalAndProgress() {
        TaskCountsView none = TaskCountsView.of(ProjectTaskCounts.NONE);
        assertThat(none.total()).isZero();
        assertThat(none.progress()).as("Task 없음").isNull();

        TaskCountsView allCancelled = TaskCountsView.of(new ProjectTaskCounts(0, 0, 0, 3, 0, 0));
        assertThat(allCancelled.total()).isEqualTo(3);
        assertThat(allCancelled.progress()).as("전부 CANCELLED").isNull();

        TaskCountsView mixed = TaskCountsView.of(new ProjectTaskCounts(1, 1, 2, 4, 1, 1));
        assertThat(mixed.total()).isEqualTo(8);
        assertThat(mixed.progress()).as("2 ÷ (8 − 4)").isEqualTo(0.5);
        assertThat(mixed.overdue()).isEqualTo(1);
        assertThat(mixed.dueSoon()).isEqualTo(1);

        assertThat(TaskCountsView.of(new ProjectTaskCounts(0, 0, 3, 0, 0, 0)).progress()).isEqualTo(1.0);
        assertThatThrownBy(() -> new ProjectTaskCounts(-1, 0, 0, 0, 0, 0)).isInstanceOf(IllegalArgumentException.class);
    }
}
