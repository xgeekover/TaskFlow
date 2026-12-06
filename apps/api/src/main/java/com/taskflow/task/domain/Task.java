package com.taskflow.task.domain;

import com.taskflow.workflow.domain.StatusCategory;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

/**
 * Task — 개인 Todo·팀 Task 의 단일 정식 모델 (D-014, 스키마 명세 §2.16). 리스트·칸반·타임라인은 같은 Task 의 다른 투영이다.
 *
 * <p>불변식(DB CHECK 와 같다 — 앱이 먼저 지킨다):
 * <ul>
 *   <li>{@code completedAt} 은 DONE 카테고리일 때만, DONE 이면 반드시({@code ck_tasks__completed_at_matches_category}, D-015)</li>
 *   <li>{@code archivedAt}·{@code archivedBy} 는 함께 설정/해제({@code ck_tasks__archived_pair}), {@code archivedViaParent} 는
 *       보관된 하위 Task 에만({@code ck_tasks__archived_via_parent_scope}, D-018)</li>
 *   <li>자기 자신을 부모로 두지 않는다, 일정은 시작일 ≤ 마감일(D-017·D-022)</li>
 * </ul>
 * 같은 프로젝트 부모·같은 프로젝트 상태·담당자 구성원은 복합 FK 가 최후 방어선이고, 친절한 오류는 application 이 판정한다. 계층
 * 깊이는 V11 부터 DB 가 아니라 application 의 불변식이다(D-128 — 지금은 깊이 1 규칙, {@code TaskService}). {@code statusCategory} 는 상태 카테고리의 사본(D-041 P-02 — 상태 카테고리는 불변, D-015a).
 *
 * @param position 칸반 열(같은 상태) 안 순서 — API 에 노출하지 않고 서버만 채운다(D-041 C-02)
 * @param wbsPosition 형제(같은 프로젝트·같은 부모, 보관 포함) 사이 순서 — 간격 65,536, 순서는 ({@code wbsPosition}, {@code id})이고 같은
 *     값도 합법이다. API 에 노출하지 않고 서버만 채운다(D-130, 스키마 명세 §2.16.1 — {@code ck_tasks__wbs_position_range})
 */
public record Task(UUID id, UUID projectId, UUID parentTaskId, UUID statusId, StatusCategory statusCategory,
        String title, String description, UUID assigneeId, Priority priority, LocalDate startDate, LocalDate dueDate,
        long position, long wbsPosition, Instant completedAt, Instant archivedAt, UUID archivedBy, boolean archivedViaParent,
        UUID createdBy, long version, Instant createdAt, Instant updatedAt) {

    public Task {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(projectId, "projectId");
        Objects.requireNonNull(statusId, "statusId");
        Objects.requireNonNull(statusCategory, "statusCategory");
        Objects.requireNonNull(title, "title");
        Objects.requireNonNull(priority, "priority");
        Objects.requireNonNull(createdBy, "createdBy");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
        if ((statusCategory == StatusCategory.DONE) != (completedAt != null)) {
            throw new IllegalArgumentException("completedAt 은 DONE 일 때만, DONE 이면 반드시 (ck_tasks__completed_at_matches_category)");
        }
        if ((archivedAt == null) != (archivedBy == null)) {
            throw new IllegalArgumentException("archivedAt·archivedBy 는 함께 설정한다 (ck_tasks__archived_pair)");
        }
        if (archivedViaParent && (archivedAt == null || parentTaskId == null)) {
            throw new IllegalArgumentException("archivedViaParent 는 보관된 하위 Task 에만 (ck_tasks__archived_via_parent_scope)");
        }
        if (id.equals(parentTaskId)) {
            throw new IllegalArgumentException("자기 자신을 부모로 둘 수 없다 (ck_tasks__not_own_parent)");
        }
        if (!TaskPolicies.isValidSchedule(startDate, dueDate)) {
            throw new IllegalArgumentException("시작일 ≤ 마감일 (ck_tasks__schedule)");
        }
        if (version < 0) {
            throw new IllegalArgumentException("version ≥ 0: " + version);
        }
    }

    public boolean archived() {
        return archivedAt != null;
    }

    /** 하위 Task 인가(깊이 1 — D-017). */
    public boolean isSubtask() {
        return parentTaskId != null;
    }

    public Task withTitle(String newTitle) {
        return new Task(id, projectId, parentTaskId, statusId, statusCategory, newTitle, description, assigneeId,
                priority, startDate, dueDate, position, wbsPosition, completedAt, archivedAt, archivedBy, archivedViaParent,
                createdBy, version, createdAt, updatedAt);
    }

    public Task withDescription(String newDescription) {
        return new Task(id, projectId, parentTaskId, statusId, statusCategory, title, newDescription, assigneeId,
                priority, startDate, dueDate, position, wbsPosition, completedAt, archivedAt, archivedBy, archivedViaParent,
                createdBy, version, createdAt, updatedAt);
    }

    public Task withAssignee(UUID newAssigneeId) {
        return new Task(id, projectId, parentTaskId, statusId, statusCategory, title, description, newAssigneeId,
                priority, startDate, dueDate, position, wbsPosition, completedAt, archivedAt, archivedBy, archivedViaParent,
                createdBy, version, createdAt, updatedAt);
    }

    public Task withPriority(Priority newPriority) {
        return new Task(id, projectId, parentTaskId, statusId, statusCategory, title, description, assigneeId,
                newPriority, startDate, dueDate, position, wbsPosition, completedAt, archivedAt, archivedBy, archivedViaParent,
                createdBy, version, createdAt, updatedAt);
    }

    /** 일정 — 판정({@link TaskPolicies#requireValidSchedule})은 호출자가 먼저 한다. */
    public Task withSchedule(LocalDate newStartDate, LocalDate newDueDate) {
        return new Task(id, projectId, parentTaskId, statusId, statusCategory, title, description, assigneeId,
                priority, newStartDate, newDueDate, position, wbsPosition, completedAt, archivedAt, archivedBy, archivedViaParent,
                createdBy, version, createdAt, updatedAt);
    }

    /**
     * 부모 변경(null = 최상위로) — 새 형제 묶음의 맨 뒤 {@code newWbsPosition} 과 함께(D-130). 부모 규칙(D-017)은 호출자가 먼저
     * 판정한다.
     */
    public Task withParent(UUID newParentTaskId, long newWbsPosition) {
        return new Task(id, projectId, newParentTaskId, statusId, statusCategory, title, description, assigneeId,
                priority, startDate, dueDate, position, newWbsPosition, completedAt, archivedAt, archivedBy, archivedViaParent,
                createdBy, version, createdAt, updatedAt);
    }

    /**
     * 다른 상태로 — 카테고리 사본·완료 시각(D-015)·열 안 위치(새 열의 끝)를 함께 바꾼다(스키마 명세 §2.16 비고). 같은 상태면 그대로다.
     */
    public Task movedTo(UUID newStatusId, StatusCategory newCategory, long newPosition, Instant now) {
        if (newStatusId.equals(statusId)) {
            return this;
        }
        return new Task(id, projectId, parentTaskId, newStatusId, newCategory, title, description, assigneeId,
                priority, startDate, dueDate, newPosition, wbsPosition,
                TaskPolicies.completedAt(statusCategory, completedAt, newCategory, now), archivedAt, archivedBy,
                archivedViaParent, createdBy, version, createdAt, updatedAt);
    }

    /** 보관 — {@code viaParent} 는 부모 보관에 딸려 보관될 때(하위 Task 만, D-018). */
    public Task archive(UUID by, Instant at, boolean viaParent) {
        return new Task(id, projectId, parentTaskId, statusId, statusCategory, title, description, assigneeId,
                priority, startDate, dueDate, position, wbsPosition, completedAt, at, by, viaParent, createdBy, version, createdAt,
                updatedAt);
    }

    /** 복원 — 보관 표시를 모두 지운다(위치는 그대로 — 스키마 명세 §4). */
    public Task restore() {
        return new Task(id, projectId, parentTaskId, statusId, statusCategory, title, description, assigneeId,
                priority, startDate, dueDate, position, wbsPosition, completedAt, null, null, false, createdBy, version, createdAt,
                updatedAt);
    }
}
