package com.taskflow.task.presentation.rest;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.taskflow.task.application.TaskDependencyService.TaskDependencyListView;
import com.taskflow.task.application.TaskDependencyService.TaskDependencyView;
import com.taskflow.task.application.TaskViews.TaskRef;
import com.taskflow.task.domain.DependencyType;
import com.taskflow.task.presentation.rest.TaskResponses.TaskRefResponse;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** 의존성 응답 본문 — 계약 {@code TaskDependency}·{@code TaskDependencyList} 와 필드명·nullable 이 같다(D-028). */
final class TaskDependencyResponses {

    private TaskDependencyResponses() {
    }

    /** 계약 {@code TaskDependency}. */
    @JsonPropertyOrder({"id", "type", "predecessorTaskId", "successorTaskId", "predecessor", "successor",
            "scheduleConflict", "createdAt"})
    record TaskDependencyResponse(UUID id, DependencyType type, UUID predecessorTaskId, UUID successorTaskId,
            TaskRefResponse predecessor, TaskRefResponse successor, boolean scheduleConflict, Instant createdAt) {

        static TaskDependencyResponse from(TaskDependencyView view) {
            return new TaskDependencyResponse(view.id(), view.type(), view.predecessorTaskId(), view.successorTaskId(),
                    ref(view.predecessor()), ref(view.successor()), view.scheduleConflict(), view.createdAt());
        }

        private static TaskRefResponse ref(TaskRef ref) {
            return new TaskRefResponse(ref.id(), ref.title(), ref.statusCategory(), ref.archived());
        }
    }

    /** 계약 {@code TaskDependencyList}. */
    @JsonPropertyOrder({"predecessors", "successors"})
    record TaskDependencyListResponse(List<TaskDependencyResponse> predecessors,
            List<TaskDependencyResponse> successors) {

        static TaskDependencyListResponse from(TaskDependencyListView view) {
            return new TaskDependencyListResponse(
                    view.predecessors().stream().map(TaskDependencyResponse::from).toList(),
                    view.successors().stream().map(TaskDependencyResponse::from).toList());
        }
    }
}
