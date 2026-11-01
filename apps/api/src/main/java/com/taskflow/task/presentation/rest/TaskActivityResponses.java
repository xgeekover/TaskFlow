package com.taskflow.task.presentation.rest;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.fasterxml.jackson.annotation.JsonRawValue;
import com.taskflow.task.application.TaskViews.TaskActivityView;
import com.taskflow.task.domain.TaskActivityCause;
import com.taskflow.task.domain.TaskActivityField;
import com.taskflow.task.domain.TaskActivityType;
import com.taskflow.task.presentation.rest.TaskResponses.UserSummaryResponse;
import java.time.Instant;
import java.util.UUID;

/** 활동 이력 응답 본문 — 계약 {@code TaskActivity} 와 필드명·nullable 이 같다(필드는 항상 존재, 값이 없으면 null — D-028). */
final class TaskActivityResponses {

    private TaskActivityResponses() {
    }

    /**
     * 계약 {@code TaskActivity}. {@code oldValue}·{@code newValue} 는 저장된 스냅샷 JSON 원문을 그대로 싣는다({@link JsonRawValue} —
     * 문자열로 감싸지 않는다, null 이면 JSON null). 원문은 서버가 쓴 유효한 JSON 이다(컬럼 {@code JSON} — {@code json_valid} CHECK).
     */
    @JsonPropertyOrder({"id", "taskId", "type", "cause", "field", "customFieldId", "oldValue", "newValue", "actor",
            "createdAt"})
    record TaskActivityResponse(UUID id, UUID taskId, TaskActivityType type, TaskActivityCause cause,
            TaskActivityField field, UUID customFieldId, @JsonRawValue String oldValue, @JsonRawValue String newValue,
            UserSummaryResponse actor, Instant createdAt) {

        static TaskActivityResponse from(TaskActivityView view) {
            UserSummaryResponse actor = view.actor() == null ? null
                    : new UserSummaryResponse(view.actor().id(), view.actor().displayName());
            return new TaskActivityResponse(view.id(), view.taskId(), view.type(), view.cause(), view.field(),
                    view.customFieldId(), view.oldValueJson(), view.newValueJson(), actor, view.createdAt());
        }
    }
}
