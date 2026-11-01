package com.taskflow.milestone.presentation.rest;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.taskflow.milestone.application.MilestoneViews.MilestoneView;
import com.taskflow.milestone.domain.MilestoneStatus;
import com.taskflow.task.application.TaskMilestoneCounts;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** milestone 응답 표현 — 계약 스키마의 필드는 항상 존재한다(값이 없으면 null — D-028). */
final class MilestoneResponses {

    private MilestoneResponses() {
    }

    /** 계약 {@code TaskCounts} — {@code progress} 는 0~1 비율, 분모 0 이면 null. */
    @JsonPropertyOrder({"total", "notStarted", "inProgress", "done", "cancelled", "overdue", "dueSoon", "progress"})
    record TaskCountsResponse(int total, int notStarted, int inProgress, int done, int cancelled, int overdue,
            int dueSoon, Double progress) {

        static TaskCountsResponse from(TaskMilestoneCounts counts) {
            return new TaskCountsResponse(counts.total(), counts.notStarted(), counts.inProgress(), counts.done(),
                    counts.cancelled(), counts.overdue(), counts.dueSoon(), counts.progress());
        }
    }

    /** 계약 {@code Milestone}. */
    @JsonPropertyOrder({"id", "projectId", "name", "description", "dueDate", "status", "taskCounts", "archived",
            "archivedAt", "version", "createdAt", "updatedAt"})
    record MilestoneResponse(UUID id, UUID projectId, String name, String description, LocalDate dueDate,
            MilestoneStatus status, TaskCountsResponse taskCounts, boolean archived, Instant archivedAt, long version,
            Instant createdAt, Instant updatedAt) {

        static MilestoneResponse from(MilestoneView view) {
            return new MilestoneResponse(view.id(), view.projectId(), view.name(), view.description(), view.dueDate(),
                    view.status(), TaskCountsResponse.from(view.taskCounts()), view.archivedAt() != null,
                    view.archivedAt(), view.version(), view.createdAt(), view.updatedAt());
        }
    }

    /** 계약 {@code MilestoneList} — 페이지 없이 {@code items}(활성은 프로젝트당 최대 500). */
    record MilestoneListResponse(List<MilestoneResponse> items) {
    }
}
