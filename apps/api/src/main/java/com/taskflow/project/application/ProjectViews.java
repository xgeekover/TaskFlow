package com.taskflow.project.application;

import com.taskflow.project.application.spi.ProjectTaskCounts;
import com.taskflow.project.domain.ProjectRole;
import com.taskflow.project.domain.ProjectStatus;
import com.taskflow.shared.domain.SortDirection;
import com.taskflow.workspace.domain.WorkspaceType;
import java.time.Instant;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** project 의 공개 조회 결과·조건 (application 공개 API — 다른 모듈도 쓴다). */
public final class ProjectViews {

    private ProjectViews() {
    }

    /** 계약 {@code WorkspaceRef}. */
    public record WorkspaceRef(UUID id, String name, WorkspaceType type) {
    }

    /** 계약 {@code TeamRef}. */
    public record TeamRef(UUID id, String name) {
    }

    /** 계약 {@code UserSummary} — 이메일 없음. */
    public record UserRef(UUID id, String displayName) {
    }

    /**
     * 계약 {@code TaskCounts} — 보관되지 않은 Task 의 집계. {@code total} = 네 카테고리의 합, {@code progress} =
     * {@code done ÷ (total − cancelled)}(0~1 비율), 분모가 0 이면(Task 없음·전부 CANCELLED) null(D-015, A-08).
     */
    public record TaskCountsView(int total, int notStarted, int inProgress, int done, int cancelled, int overdue,
            int dueSoon, Double progress) {

        public static TaskCountsView of(ProjectTaskCounts counts) {
            int total = counts.notStarted() + counts.inProgress() + counts.done() + counts.cancelled();
            int denominator = total - counts.cancelled();
            Double progress = denominator == 0 ? null : (double) counts.done() / denominator;
            return new TaskCountsView(total, counts.notStarted(), counts.inProgress(), counts.done(), counts.cancelled(),
                    counts.overdue(), counts.dueSoon(), progress);
        }
    }

    /** 계약 {@code Project} — 요청한 사용자 기준의 유효 역할({@code myRole})과 Task 집계를 담는다. */
    public record ProjectView(UUID id, WorkspaceRef workspace, TeamRef team, String name, String description,
            ProjectStatus status, LocalDate startDate, LocalDate dueDate, UserRef owner, ProjectRole myRole,
            int memberCount, TaskCountsView taskCounts, Instant archivedAt, long version, Instant createdAt,
            Instant updatedAt) {
    }

    /** 계약 {@code ProjectMember} — 명시적 구성원만(암묵적 MANAGER 는 나오지 않는다). */
    public record ProjectMemberView(UUID userId, String email, String displayName, ProjectRole role, Instant joinedAt,
            long version) {
    }

    /** 계약 {@code AddProjectMembersFromTeamResult}. */
    public record FromTeamResult(int added, int skipped) {
    }

    /** 프로젝트 목록 정렬 필드(계약 {@code ProjectSort} 허용 목록). */
    public enum ProjectSortField {
        NAME,
        STATUS,
        START_DATE,
        DUE_DATE,
        CREATED_AT,
        UPDATED_AT
    }

    public record ProjectSort(ProjectSortField field, SortDirection direction) {

        public ProjectSort {
            Objects.requireNonNull(field, "field");
            Objects.requireNonNull(direction, "direction");
        }
    }

    /**
     * 프로젝트 목록 조회 조건(계약 {@code listProjects}). 정렬이 비면 {@code name,asc}. 마지막 키는 항상 {@code id} 이고 방향은 마지막
     * 정렬 키를 따른다(D-048 A-22).
     *
     * @param workspaceId 범위 파라미터 — 접근할 수 없으면 404(서비스가 판정). null 이면 접근 가능한 모든 워크스페이스.
     * @param teamId      일반 필터 — 일치하는 것이 없으면 빈 결과. null 이면 무시.
     * @param statuses    프로젝트 상태 OR 필터. 비면 무시.
     * @param archived    false = 보관되지 않은 것만, true = 보관된 것만(D-018).
     * @param search      프로젝트 이름 부분 일치(대소문자 무시) 또는 null.
     */
    public record ProjectPageQuery(UUID workspaceId, UUID teamId, Set<ProjectStatus> statuses, boolean archived,
            String search, int page, int size, List<ProjectSort> sort) {

        public static final List<ProjectSort> DEFAULT_SORT =
                List.of(new ProjectSort(ProjectSortField.NAME, SortDirection.ASC));

        public ProjectPageQuery {
            statuses = statuses == null || statuses.isEmpty() ? Set.of() : Set.copyOf(EnumSet.copyOf(statuses));
            sort = sort == null || sort.isEmpty() ? DEFAULT_SORT : List.copyOf(sort);
            if (page < 0 || size < 1) {
                throw new IllegalArgumentException("page ≥ 0, size ≥ 1: " + page + "/" + size);
            }
        }
    }
}
