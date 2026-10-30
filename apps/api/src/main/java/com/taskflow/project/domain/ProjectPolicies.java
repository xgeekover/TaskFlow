package com.taskflow.project.domain;

import com.taskflow.identity.domain.Language;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.workspace.domain.WorkspaceRole;
import java.time.LocalDate;
import java.util.Optional;

/** 프로젝트 규칙 — 유효 역할(D-013), 일정(D-022), 개수 상한(D-048 A-23), 가입 때 만드는 기본 프로젝트 이름(FR-328). */
public final class ProjectPolicies {

    /** 프로젝트 구성원(명시적) — {@code addProjectMember}·{@code addProjectMembersFromTeam}(넘으면 422 {@code LIMIT_EXCEEDED}). */
    public static final int MAX_MEMBERS_PER_PROJECT = 1_000;

    private ProjectPolicies() {
    }

    /**
     * 유효 프로젝트 역할 (D-013, 요구사항 FR-028). 워크스페이스 구성원이 아니면 없다(워크스페이스에서 빠지면 그 워크스페이스의 모든
     * 프로젝트 접근을 잃는다). 워크스페이스 {@code OWNER}·{@code ADMIN} 은 명시적 역할과 관계없이 암묵적 {@code MANAGER} 다. 그 밖에는
     * 명시적 역할이고, 명시적 구성원이 아니면 없다(워크스페이스 MEMBER 라도 프로젝트 비구성원이면 404).
     *
     * <p>목록 SQL 의 접근 조건({@code JdbcProjectRepository})이 이 규칙과 같은 판정이다 — 둘을 함께 바꾼다.
     *
     * @param workspaceRole 그 프로젝트가 속한 워크스페이스에서의 역할(구성원이 아니면 null)
     * @param explicitRole  명시적 프로젝트 역할(구성원 행이 없으면 null)
     */
    public static Optional<ProjectRole> effectiveRole(WorkspaceRole workspaceRole, ProjectRole explicitRole) {
        if (workspaceRole == null) {
            return Optional.empty();
        }
        if (workspaceRole.isAtLeast(WorkspaceRole.ADMIN)) {
            return Optional.of(ProjectRole.MANAGER);
        }
        return Optional.ofNullable(explicitRole);
    }

    /**
     * 일정 (D-022, 계약 {@code INVALID_SCHEDULE}): 둘 다 있으면 시작일 ≤ 마감일. 같은 날은 허용(AC-023). 두 날짜를 모두 요청에 보내도
     * 422 다(승인된 예외 E-3 — D-049).
     *
     * @throws DomainException 422 {@code INVALID_SCHEDULE}
     */
    public static void requireValidSchedule(LocalDate startDate, LocalDate dueDate) {
        if (startDate != null && dueDate != null && startDate.isAfter(dueDate)) {
            throw new DomainException(ErrorCode.INVALID_SCHEDULE, ErrorCode.INVALID_SCHEDULE.defaultDetail());
        }
    }

    /**
     * 가입 때 PERSONAL 워크스페이스에 만드는 기본 프로젝트의 이름 — 가입 언어로 한 번 저장한다(FR-328, A-30: 나중에 언어를 바꿔도
     * 다시 번역하지 않는다 — 사용자가 이름을 바꿨을 수 있다).
     */
    public static String defaultProjectName(Language language) {
        return switch (language) {
            case KO -> "내 할 일";
            case EN -> "My Tasks";
        };
    }
}
