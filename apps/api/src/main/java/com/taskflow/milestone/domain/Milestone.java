package com.taskflow.milestone.domain;

import com.taskflow.shared.domain.Texts;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

/**
 * 마일스톤 — 프로젝트 안의 날짜 표지 (D-023, 스키마 명세 §2.30). 연결된 Task 는 {@code milestone_tasks} 가 따로 갖는다(Task 당 1개 —
 * D-023 {@code UNIQUE(task_id)}).
 *
 * <p>불변식(DB 와 같다 — 앱이 먼저 지킨다): 이름은 공백뿐이 아니다({@code ck_milestones__name_not_blank} — 앱은 유니코드 공백까지),
 * 목표일 필수({@code due_date NOT NULL} — 간트 마커 위치), 상태는 {@link MilestoneStatus}. 보관은 {@code archivedAt} 하나로 표현한다
 * (보관된 마일스톤은 수정·새 연결 불가 — 409 {@code MILESTONE_ARCHIVED}, 해제는 허용, D-018·FR-123).
 */
public record Milestone(UUID id, UUID projectId, String name, String description, LocalDate dueDate,
        MilestoneStatus status, Instant archivedAt, long version, Instant createdAt, Instant updatedAt) {

    public Milestone {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(projectId, "projectId");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(dueDate, "dueDate");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
        if (Texts.isBlank(name)) {
            throw new IllegalArgumentException("이름은 공백뿐일 수 없다 (ck_milestones__name_not_blank)");
        }
        if (version < 0) {
            throw new IllegalArgumentException("version ≥ 0: " + version);
        }
    }

    /** 새 마일스톤 — 항상 {@code OPEN}·{@code version 0}·보관 안 됨(D-048 A-18). */
    public static Milestone open(UUID id, UUID projectId, String name, String description, LocalDate dueDate,
            Instant now) {
        return new Milestone(id, projectId, name, description, dueDate, MilestoneStatus.OPEN, null, 0, now, now);
    }

    public boolean archived() {
        return archivedAt != null;
    }

    public Milestone withName(String newName) {
        return new Milestone(id, projectId, newName, description, dueDate, status, archivedAt, version, createdAt,
                updatedAt);
    }

    public Milestone withDescription(String newDescription) {
        return new Milestone(id, projectId, name, newDescription, dueDate, status, archivedAt, version, createdAt,
                updatedAt);
    }

    public Milestone withDueDate(LocalDate newDueDate) {
        return new Milestone(id, projectId, name, description, newDueDate, status, archivedAt, version, createdAt,
                updatedAt);
    }

    public Milestone withStatus(MilestoneStatus newStatus) {
        return new Milestone(id, projectId, name, description, dueDate, newStatus, archivedAt, version, createdAt,
                updatedAt);
    }

    /** 보관 — 연결은 그대로 남는다(FR-123). */
    public Milestone archive(Instant at) {
        Objects.requireNonNull(at, "at");
        return new Milestone(id, projectId, name, description, dueDate, status, at, version, createdAt, updatedAt);
    }

    public Milestone restore() {
        return new Milestone(id, projectId, name, description, dueDate, status, null, version, createdAt, updatedAt);
    }

    /**
     * 사용자가 바꿀 수 있는 값(이름·설명·목표일·상태·보관 여부)이 같은가 — 같으면 수정이 아니다({@code version}·{@code updatedAt} 유지,
     * D-055).
     */
    public boolean sameContentAs(Milestone other) {
        return name.equals(other.name) && Objects.equals(description, other.description)
                && dueDate.equals(other.dueDate) && status == other.status
                && Objects.equals(archivedAt, other.archivedAt);
    }
}
