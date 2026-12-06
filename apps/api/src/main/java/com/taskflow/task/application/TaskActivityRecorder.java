package com.taskflow.task.application;

import com.taskflow.shared.domain.IdGenerator;
import com.taskflow.task.application.TaskViews.UserRef;
import com.taskflow.task.application.port.TaskActivityRepository;
import com.taskflow.task.domain.Priority;
import com.taskflow.task.domain.Task;
import com.taskflow.task.domain.TaskActivity;
import com.taskflow.task.domain.TaskActivityCause;
import com.taskflow.task.domain.TaskActivityField;
import com.taskflow.task.domain.TaskActivityType;
import com.taskflow.workflow.domain.StatusCategory;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Task 활동 이력 기록 (D-027·D-044, ADR-011 §3.6) — 원 변경과 <b>같은 트랜잭션</b>에서 호출자가 부른다(자체 트랜잭션 없음). 값은 그
 * 시점의 표시용 스냅샷이고 형식은 계약 {@code TaskActivity} 설명 표를 따른다 — 스냅샷을 만드는 정적 메서드가 그 표의 한 줄씩이다.
 * 비밀번호·토큰·파일 내용은 담지 않는다.
 */
@Component
public class TaskActivityRecorder {

    private final TaskActivityRepository activities;
    private final IdGenerator idGenerator;

    public TaskActivityRecorder(TaskActivityRepository activities, IdGenerator idGenerator) {
        this.activities = activities;
        this.idGenerator = idGenerator;
    }

    /**
     * {@code CREATED} — 값 없음, 원인은 항상 {@code USER}.
     *
     * @return 기록한 활동 행 ID(생성의 담당자 지정 알림 키 — {@code TaskAssigneeChanged.activityId})
     */
    public UUID created(Task task, UUID actorId, Instant at) {
        return record(task.projectId(), task.id(), actorId, TaskActivityType.CREATED, null, TaskActivityCause.USER, null,
                null, at);
    }

    /** {@code ARCHIVED} — 부모 연쇄면 {@code PARENT_ARCHIVED}. */
    public void archived(Task task, UUID actorId, TaskActivityCause cause, Instant at) {
        record(task.projectId(), task.id(), actorId, TaskActivityType.ARCHIVED, null, cause, null, null, at);
    }

    /** {@code RESTORED} — 부모 연쇄면 {@code PARENT_RESTORED}. */
    public void restored(Task task, UUID actorId, TaskActivityCause cause, Instant at) {
        record(task.projectId(), task.id(), actorId, TaskActivityType.RESTORED, null, cause, null, null, at);
    }

    /**
     * {@code UPDATED} 한 건 — 바뀐 항목 하나. 설명({@code DESCRIPTION})은 값을 남기지 않는다(D-044 — 호출자가 무엇을 넘기든 null 로
     * 기록).
     *
     * @return 기록한 활동 행 ID(담당자 변경이면 {@code TaskAssigneeChanged.activityId})
     */
    public UUID updated(Task task, TaskActivityField field, Object oldValue, Object newValue, UUID actorId,
            TaskActivityCause cause, Instant at) {
        Objects.requireNonNull(field, "field");
        boolean description = field == TaskActivityField.DESCRIPTION;
        return record(task.projectId(), task.id(), actorId, TaskActivityType.UPDATED, field, cause,
                description ? null : oldValue, description ? null : newValue, at);
    }

    /**
     * {@code UPDATED} + {@code CUSTOM_FIELD} 한 건 — 스냅샷({@code {"fieldKey","name","fieldType","value","display"}} 또는 null)은
     * customfield 가 만든다({@code CustomFieldValueService.ValueChange}).
     */
    public void customFieldUpdated(Task task, UUID customFieldId, Object oldValue, Object newValue, UUID actorId,
            TaskActivityCause cause, Instant at) {
        Objects.requireNonNull(customFieldId, "customFieldId");
        activities.insert(new TaskActivity(idGenerator.newId(), task.projectId(), task.id(), actorId,
                TaskActivityType.UPDATED, TaskActivityField.CUSTOM_FIELD, customFieldId, cause, oldValue, newValue, at));
    }

    /**
     * {@code DEPENDENCY_ADDED} 한 건 — new 에 {@code {"dependencyId","role","task":{"id","title"}}}(old 는 null). {@code role} 은 <b>상대
     * Task</b> 의 역할이다(계약 {@code TaskActivity} 표): 후행 Task 의 이력이면 상대 = 선행 → {@code PREDECESSOR}. 의존성 추가는 두 Task
     * 모두에 한 건씩 남긴다(D-064 — Task 행은 바꾸지 않는다). 원인은 항상 {@code USER}.
     */
    public void dependencyAdded(UUID projectId, UUID taskId, UUID dependencyId, DependencyRole counterpartRole,
            UUID counterpartId, String counterpartTitle, UUID actorId, Instant at) {
        record(projectId, taskId, actorId, TaskActivityType.DEPENDENCY_ADDED, null, TaskActivityCause.USER, null,
                dependency(dependencyId, counterpartRole, counterpartId, counterpartTitle), at);
    }

    /** {@code DEPENDENCY_REMOVED} 한 건 — old 에 {@link #dependencyAdded} 와 같은 형식(new 는 null). */
    public void dependencyRemoved(UUID projectId, UUID taskId, UUID dependencyId, DependencyRole counterpartRole,
            UUID counterpartId, String counterpartTitle, UUID actorId, Instant at) {
        record(projectId, taskId, actorId, TaskActivityType.DEPENDENCY_REMOVED, null, TaskActivityCause.USER,
                dependency(dependencyId, counterpartRole, counterpartId, counterpartTitle), null, at);
    }

    /**
     * 묶음 기록 — 연쇄 한 단계의 활동 행을 모아 {@link Batch#insert()} 에서 묶음 INSERT 로 넣는다(D-128 — 단계마다 묶음 활동 INSERT).
     * 행의 형식은 같은 이름의 한 건 메서드와 같다.
     */
    public Batch batch() {
        return new Batch();
    }

    private UUID record(UUID projectId, UUID taskId, UUID actorId, TaskActivityType type, TaskActivityField field,
            TaskActivityCause cause, Object oldValue, Object newValue, Instant at) {
        TaskActivity row = row(projectId, taskId, actorId, type, field, cause, oldValue, newValue, at);
        activities.insert(row);
        return row.id();
    }

    private TaskActivity row(UUID projectId, UUID taskId, UUID actorId, TaskActivityType type, TaskActivityField field,
            TaskActivityCause cause, Object oldValue, Object newValue, Instant at) {
        return new TaskActivity(idGenerator.newId(), projectId, taskId, actorId, type, field, null, cause, oldValue,
                newValue, at);
    }

    /** 모아 두었다 한 번에 넣는 활동 행 — 한 트랜잭션 안에서만 쓴다. */
    public final class Batch {

        private final List<TaskActivity> rows = new ArrayList<>();

        private Batch() {
        }

        /** {@code ARCHIVED} — {@link TaskActivityRecorder#archived} 와 같은 행. */
        public Batch archived(Task task, UUID actorId, TaskActivityCause cause, Instant at) {
            rows.add(row(task.projectId(), task.id(), actorId, TaskActivityType.ARCHIVED, null, cause, null, null, at));
            return this;
        }

        /** {@code RESTORED} — {@link TaskActivityRecorder#restored} 와 같은 행. */
        public Batch restored(Task task, UUID actorId, TaskActivityCause cause, Instant at) {
            rows.add(row(task.projectId(), task.id(), actorId, TaskActivityType.RESTORED, null, cause, null, null, at));
            return this;
        }

        /** {@code UPDATED} 한 건 — {@link TaskActivityRecorder#updated} 와 같은 행(설명은 값 없이). */
        public Batch updated(Task task, TaskActivityField field, Object oldValue, Object newValue, UUID actorId,
                TaskActivityCause cause, Instant at) {
            Objects.requireNonNull(field, "field");
            boolean description = field == TaskActivityField.DESCRIPTION;
            rows.add(row(task.projectId(), task.id(), actorId, TaskActivityType.UPDATED, field, cause,
                    description ? null : oldValue, description ? null : newValue, at));
            return this;
        }

        /** 모은 행 수. */
        public int size() {
            return rows.size();
        }

        /** 모은 행을 묶음 INSERT 로 넣고 비운다(없으면 아무것도 하지 않는다). */
        public void insert() {
            if (!rows.isEmpty()) {
                activities.insertAll(List.copyOf(rows));
                rows.clear();
            }
        }
    }

    // ── 스냅샷 (계약 TaskActivity 의 type/field 표) ──────────────────────────────────────

    /** {@code STATUS}: {@code {"id","category","nameKo","nameEn"}}. */
    public static Map<String, Object> status(UUID id, StatusCategory category, String nameKo, String nameEn) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("id", id.toString());
        value.put("category", category.name());
        value.put("nameKo", nameKo);
        value.put("nameEn", nameEn);
        return value;
    }

    /** {@code ASSIGNEE}: {@code {"id","displayName"}} 또는 null(미배정). */
    public static Map<String, Object> user(UUID id, String displayName) {
        if (id == null) {
            return null;
        }
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("id", id.toString());
        value.put("displayName", displayName);
        return value;
    }

    /** {@code PARTICIPANTS}: {@code [{"id","displayName"}]}(빈 목록 가능). */
    public static List<Map<String, Object>> users(List<UserRef> users) {
        return users.stream().map(user -> user(user.id(), user.displayName())).toList();
    }

    /** {@code PARENT_TASK}: {@code {"id","title"}} 또는 null(최상위). */
    public static Map<String, Object> parent(UUID id, String title) {
        if (id == null) {
            return null;
        }
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("id", id.toString());
        value.put("title", title);
        return value;
    }

    /** {@code START_DATE}·{@code DUE_DATE}: {@code YYYY-MM-DD} 또는 null. */
    public static String date(LocalDate date) {
        return date == null ? null : date.toString();
    }

    /** {@code PRIORITY}: {@code Priority} 문자열. */
    public static String priority(Priority priority) {
        return priority.name();
    }

    /** {@code DEPENDENCY_ADDED}·{@code DEPENDENCY_REMOVED}: {@code {"dependencyId","role","task":{"id","title"}}}. */
    public static Map<String, Object> dependency(UUID dependencyId, DependencyRole counterpartRole, UUID counterpartId,
            String counterpartTitle) {
        Map<String, Object> task = new LinkedHashMap<>();
        task.put("id", counterpartId.toString());
        task.put("title", counterpartTitle);
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("dependencyId", dependencyId.toString());
        value.put("role", counterpartRole.name());
        value.put("task", task);
        return value;
    }

    /** 의존성 이력 payload 의 {@code role} — 상대 Task 가 선행인가 후행인가(계약 {@code TaskActivity} 표). */
    public enum DependencyRole {
        PREDECESSOR,
        SUCCESSOR
    }
}
