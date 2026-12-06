package com.taskflow.task.application;

import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.task.application.port.TaskRepository;
import com.taskflow.task.domain.Task;
import com.taskflow.task.domain.TaskActivityCause;
import com.taskflow.task.domain.TaskActivityField;
import java.time.Instant;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * milestone 이 Task 를 연결·해제할 때 쓰는 task 의 공개 application API (D-064 — overview §3.4 W1: {@code milestone_tasks} 는 milestone
 * 이, {@code tasks}·{@code task_activities} 는 task 가 쓴다. milestone 은 {@code task.domain} 엔터티를 직접 다루지 않는다 — 잠근 Task 는
 * 불투명한 {@link LockedTasks} 로만 오간다).
 *
 * <ul>
 *   <li><b>잠금</b>(ADR-011 §3.4·D-064·D-133): 호출자가 프로젝트 행 공유 잠금 → 마일스톤 행 {@code FOR UPDATE} 를 쥔 <b>뒤에</b>
 *       부른다 — 연결의 여러 Task 행은 (깊이, {@code id}) 오름차순: 깊이 단계마다 한 문장으로 {@code id} 오름차순 {@code FOR UPDATE}
 *       ({@link TaskHierarchyLocks#lockByDepth} → {@code TaskRepository.lockByIds} — 기본 키만 잠근다, §3.4 ④). 여러 깊이를 한 문장에
 *       담으면 옮겨져 조상 {@code id} 가 자손보다 큰 쌍에서 자손을 먼저 잠가 보관 연쇄(조상 → 자손)와 교착한다(AC-381(c)). 해제는 한
 *       행이라 그대로 {@code lockByIds}. 잠그는
 *       ID 는 이 프로젝트의 Task 로 확인된 것뿐이다(연결은 잠그기 전 소속 판정 — D-069 P5-S-02, 해제는 호출자가 연결을 먼저 확인). 같은
 *       Task 를 건드리는 연결·해제·보관·수정이 여기서 직렬화되므로, 호출자는 잠근 <b>뒤에</b> 기존 연결을 다시 읽고 판정한다.</li>
 *   <li><b>Task 행은 바꾸지 않는다</b>(D-064): 연결·해제는 관계 행만 바꾸는 증분 연산이라 {@code version}·{@code updatedAt} 이 그대로다.
 *       기록은 활동 이력 {@code UPDATED}·{@code MILESTONE}(값 {@code {"id","name"}} 또는 null — 계약 {@code TaskActivity} 표, ADR-011
 *       §3.6)뿐이고, 이력은 이 트랜잭션이 잠근 Task 에만 남길 수 있다({@link #recordMilestoneChange} 가 {@link LockedTasks} 를 받는다).</li>
 *   <li>호출자 트랜잭션 안에서만({@code MANDATORY}) — 판정 실패(4xx)는 그 트랜잭션 전체를 되돌린다(전부 성공 또는 전부 실패).</li>
 * </ul>
 */
@Service
public class TaskMilestoneLinks {

    private final TaskRepository tasks;
    private final TaskHierarchyLocks hierarchy;
    private final TaskActivityRecorder activities;

    public TaskMilestoneLinks(TaskRepository tasks, TaskHierarchyLocks hierarchy, TaskActivityRecorder activities) {
        this.tasks = tasks;
        this.hierarchy = hierarchy;
        this.activities = activities;
    }

    /**
     * 연결할 Task 를 판정하고 잠근다 — 판정 순서: 하나라도 이 프로젝트의 Task 가 아니면 422 {@code TASK_NOT_IN_PROJECT}(없음·다른 프로젝트를
     * 구분하지 않는다 — 다른 프로젝트 Task 의 존재·보관 여부를 드러내지 않게 보관 판정보다 먼저) → 하나라도 보관됐으면 409
     * {@code TASK_ARCHIVED}(D-018). 잠금은 호출자 트랜잭션이 끝날 때까지 남는다.
     *
     * <p><b>소속은 잠그기 전에</b> 잠그지 않는 읽기로 판정한다(D-069 P5-S-02): 요청한 ID 를 그대로 {@code FOR UPDATE} 하면 기본 키로 훑으며
     * 잠근 뒤에 프로젝트로 거르므로 다른 워크스페이스 Task 의 행 잠금을 기다렸다(그 Task 가 있고 지금 쓰이는 중이라는 오라클). Task 는
     * 프로젝트를 옮기지 않으므로 사전 판정이 곧 최종 판정이고, 잠금은 확인된(= 이 프로젝트의) ID 만 (깊이, {@code id}) 순으로 깊이
     * 단계마다 한 문장에 한다(D-133). 보관 판정은 잠근 값으로 한다.
     *
     * @param taskIds 요청의 Task ID(중복은 presentation 이 400 으로 먼저 거른다)
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public LockedTasks lockForLinking(UUID projectId, Collection<UUID> taskIds) {
        Set<UUID> requested = new LinkedHashSet<>(taskIds);
        if (!tasks.idsInProject(projectId, requested).containsAll(requested)) {
            throw notInProject();
        }
        List<Task> locked = hierarchy.lockByDepth(projectId, requested);
        if (locked.size() != requested.size()) {
            throw notInProject(); // 방어 — Task 는 지워지지도 프로젝트를 옮기지도 않는다
        }
        if (locked.stream().anyMatch(Task::archived)) {
            throw taskArchived();
        }
        return new LockedTasks(projectId, locked);
    }

    /**
     * 연결을 끊을 Task 한 행을 잠그고 판정한다 — 보관됐으면 409 {@code TASK_ARCHIVED}(D-018). 호출자는 연결이 있음을 먼저 확인했다(그러면
     * FK 때문에 Task 는 이 프로젝트에 있다 — 없으면 방어로 404).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public LockedTasks lockForUnlinking(UUID projectId, UUID taskId) {
        List<Task> locked = tasks.lockByIds(projectId, List.of(taskId));
        if (locked.isEmpty()) {
            throw new DomainException(ErrorCode.RESOURCE_NOT_FOUND, "Task was not found.");
        }
        if (locked.getFirst().archived()) {
            throw taskArchived();
        }
        return new LockedTasks(projectId, locked);
    }

    /**
     * 연결·해제한 Task 마다 활동 이력 {@code UPDATED}·{@code MILESTONE} 한 건씩(원인 {@code USER}, {@code id} 순) — Task 행은 바꾸지 않는다
     * (D-064). 새로 잠그지 않는다 — 이 트랜잭션이 {@code locked} 로 잠근 Task 에만 남긴다.
     *
     * @param taskIds 바뀐 Task — {@code locked} 의 부분집합(이미 이 마일스톤에 있던 Task 는 빼고 넘긴다)
     * @param before  바뀌기 전 연결(연결이면 null)
     * @param after   바뀐 뒤 연결(해제면 null)
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordMilestoneChange(LockedTasks locked, Collection<UUID> taskIds, MilestoneValue before,
            MilestoneValue after, UUID actorId, Instant at) {
        if (before == null && after == null) {
            throw new IllegalArgumentException("연결 전·후가 모두 비었다");
        }
        for (UUID taskId : new LinkedHashSet<>(taskIds).stream().sorted().toList()) {
            Task task = locked.tasks.get(taskId);
            if (task == null) {
                throw new IllegalArgumentException("이 트랜잭션이 잠그지 않은 Task 다: " + taskId);
            }
            activities.updated(task, TaskActivityField.MILESTONE, snapshot(before), snapshot(after), actorId,
                    TaskActivityCause.USER, at);
        }
    }

    private static Map<String, Object> snapshot(MilestoneValue milestone) {
        if (milestone == null) {
            return null;
        }
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("id", milestone.id().toString());
        value.put("name", milestone.name());
        return value;
    }

    private static DomainException taskArchived() {
        return new DomainException(ErrorCode.TASK_ARCHIVED, ErrorCode.TASK_ARCHIVED.defaultDetail());
    }

    private static DomainException notInProject() {
        return new DomainException(ErrorCode.TASK_NOT_IN_PROJECT, ErrorCode.TASK_NOT_IN_PROJECT.defaultDetail());
    }

    /** 활동 이력에 남기는 그 시점의 마일스톤(계약 {@code TaskActivity} — {@code MILESTONE}: {@code {"id","name"}}). */
    public record MilestoneValue(UUID id, String name) {

        public MilestoneValue {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(name, "name");
        }
    }

    /**
     * 이 트랜잭션이 {@code FOR UPDATE} 로 잠그고 판정을 통과한 Task — 호출자에게는 ID 만 보인다({@code task.domain} 엔터티를 넘기지
     * 않는다). 잠금은 트랜잭션이 끝날 때까지 유효하므로 그 트랜잭션 안에서만 쓴다.
     */
    public static final class LockedTasks {

        private final UUID projectId;
        private final Map<UUID, Task> tasks;

        private LockedTasks(UUID projectId, List<Task> locked) {
            this.projectId = projectId;
            Map<UUID, Task> byId = new LinkedHashMap<>();
            locked.stream().sorted(Comparator.comparing(Task::id)).forEach(task -> byId.put(task.id(), task));
            this.tasks = byId;
        }

        public UUID projectId() {
            return projectId;
        }

        /** 잠근 Task ID({@code id} 오름차순 — 잠근 순서는 (깊이, {@code id})). */
        public Set<UUID> ids() {
            return Collections.unmodifiableSet(new LinkedHashSet<>(tasks.keySet()));
        }
    }
}
