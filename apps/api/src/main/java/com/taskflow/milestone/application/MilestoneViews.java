package com.taskflow.milestone.application;

import com.taskflow.milestone.domain.Milestone;
import com.taskflow.milestone.domain.MilestoneStatus;
import com.taskflow.task.application.TaskMilestoneCounts;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

/** milestone 의 공개 조회 결과·요청 모양 (application 공개 API). */
public final class MilestoneViews {

    private MilestoneViews() {
    }

    /** 계약 {@code Milestone} — {@code taskCounts} 는 연결된 Task 의 집계(task 가 센다 — D-064). */
    public record MilestoneView(UUID id, UUID projectId, String name, String description, LocalDate dueDate,
            MilestoneStatus status, TaskMilestoneCounts taskCounts, Instant archivedAt, long version, Instant createdAt,
            Instant updatedAt) {

        static MilestoneView of(Milestone milestone, TaskMilestoneCounts taskCounts) {
            return new MilestoneView(milestone.id(), milestone.projectId(), milestone.name(), milestone.description(),
                    milestone.dueDate(), milestone.status(), taskCounts, milestone.archivedAt(), milestone.version(),
                    milestone.createdAt(), milestone.updatedAt());
        }
    }

    /** 생성 요청(계약 {@code CreateMilestoneRequest}) — 형식 검사(400)는 끝났다. {@code status} 는 없다(항상 OPEN — D-048 A-18). */
    public record NewMilestone(String name, String description, LocalDate dueDate) {

        public NewMilestone {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(dueDate, "dueDate");
        }
    }

    /**
     * 수정 요청(계약 {@code UpdateMilestoneRequest}) — 보낸 항목만 바뀐다. 이름·목표일·상태는 nullable 이 아니라 null 이면 "보내지 않음",
     * 설명은 nullable 이라 {@code descriptionSent} 로 생략과 null(비움)을 가른다.
     */
    public record MilestoneChange(long version, String name, boolean descriptionSent, String description,
            LocalDate dueDate, MilestoneStatus status) {
    }
}
