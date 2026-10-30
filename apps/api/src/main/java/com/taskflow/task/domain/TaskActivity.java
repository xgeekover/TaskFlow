package com.taskflow.task.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Task 활동 이력 한 건 (D-027·D-044, 스키마 명세 §2.19, 계약 {@code TaskActivity}). 원 변경과 같은 트랜잭션에서 기록하고 추가만 한다.
 *
 * <p>{@code oldValue}·{@code newValue} 는 그 시점의 <b>표시용 스냅샷</b>이다 — JSON 으로 저장될 수 있는 값({@code String}·
 * {@code Map<String, Object>}·{@code List<…>}) 또는 null. 형식은 계약 {@code TaskActivity} 설명 표를 따른다(예: STATUS 는
 * {@code {"id","category","nameKo","nameEn"}}, ASSIGNEE 는 {@code {"id","displayName"}} 또는 null).
 *
 * <p>불변식(DB CHECK 와 같다): {@code field} 는 {@code UPDATED} 일 때만 있고 {@code UPDATED} 면 반드시 있다(D-048 A-21·D-051),
 * {@code customFieldId} 는 {@code field = CUSTOM_FIELD} 일 때만, 설명({@code DESCRIPTION}) 변경은 값 없이(D-044 — 본문을 두 벌
 * 저장하지 않는다).
 *
 * @param actorId 행위자 — 연쇄 변경이면 그 연쇄를 일으킨 사용자, 사용자 없는 시스템 작업이면 null
 */
public record TaskActivity(UUID id, UUID projectId, UUID taskId, UUID actorId, TaskActivityType type,
        TaskActivityField field, UUID customFieldId, TaskActivityCause cause, Object oldValue, Object newValue,
        Instant createdAt) {

    public TaskActivity {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(projectId, "projectId");
        Objects.requireNonNull(taskId, "taskId");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(cause, "cause");
        Objects.requireNonNull(createdAt, "createdAt");
        if ((type == TaskActivityType.UPDATED) != (field != null)) {
            throw new IllegalArgumentException("field 는 UPDATED 일 때만, UPDATED 면 반드시 (ck_task_activities__field_matches_type)");
        }
        if ((field == TaskActivityField.CUSTOM_FIELD) != (customFieldId != null)) {
            throw new IllegalArgumentException("customFieldId 는 CUSTOM_FIELD 일 때만 (ck_task_activities__custom_field_pair)");
        }
        if (field == TaskActivityField.DESCRIPTION && (oldValue != null || newValue != null)) {
            throw new IllegalArgumentException("설명 변경은 값 없이 (ck_task_activities__description_without_values, D-044)");
        }
    }
}
