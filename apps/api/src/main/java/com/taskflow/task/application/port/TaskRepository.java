package com.taskflow.task.application.port;

import com.taskflow.task.application.TaskViews.UserRef;
import com.taskflow.task.domain.Task;
import com.taskflow.workflow.domain.StatusCategory;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;

/**
 * {@code tasks}·{@code task_participants} 영속성 포트 — 쓰기와 쓰기에 필요한 잠금·조회. 잠금은 {@code SELECT … FOR UPDATE} 이고
 * 호출자 트랜잭션이 끝날 때까지 남는다(잠금 순서: projects → 상태 행 → Task 행. Task 끼리는 보관·복원 연쇄가 부모 → 하위, 부모 변경은
 * 자기·새 부모를 {@link #lockByIds} 한 문장으로, 여러 개면 {@code id} 오름차순 — ADR-011 §3.4, 경로별 표는 {@code TaskService}).
 */
public interface TaskRepository {

    /** 그 Task 의 프로젝트 — 잠그지 않는다({@code project_id} 는 불변). 없으면 비어 있다. */
    Optional<UUID> findProjectId(UUID taskId);

    /** 잠그지 않고 읽는다(사전 판정용 — 결정은 잠근 뒤 다시 한다). */
    Optional<Task> findById(UUID taskId);

    /**
     * {@code taskIds} 중 그 프로젝트의 Task 인 것 — 잠그지 않는 일관 읽기라 다른 트랜잭션이 쥔 행 잠금을 기다리지 않는다. 요청이 준 ID 를
     * 잠그기 <b>전에</b> 소속을 판정하는 데 쓴다(D-069 P5-S-02 — 소속 확인 없이 잠그면 읽을 수 없는 Task 의 잠금을 기다린다). 없는 ID·다른
     * 프로젝트의 ID 는 빠진다.
     */
    Set<UUID> idsInProject(UUID projectId, Collection<UUID> taskIds);

    /** 그 프로젝트의 Task 행을 {@code FOR UPDATE} 로 잠그고 읽는다. 없거나 다른 프로젝트면 비어 있다. */
    Optional<Task> lockById(UUID projectId, UUID taskId);

    /**
     * 그 프로젝트의 Task 행들을 {@code id} 오름차순으로 {@code FOR UPDATE} — 한 문장이 그 기본 키들만 오름차순으로 읽으며 잠그므로 잠그는
     * 순서도 {@code id} 오름차순이고, 같은 프로젝트의 다른 행은 건드리지 않는다. 없는 ID 는 빠진다.
     */
    List<Task> lockByIds(UUID projectId, Collection<UUID> taskIds);

    /** 하위 Task(잠그지 않음) — {@code createdAt} → {@code id} 순. */
    List<Task> findChildren(UUID projectId, UUID parentTaskId, ChildScope scope);

    /** 하위 Task 를 {@code id} 오름차순으로 {@code FOR UPDATE} — 부모 행을 먼저 잠근 뒤에 부른다. */
    List<Task> lockChildren(UUID projectId, UUID parentTaskId, ChildScope scope);

    /** 그 부모의 하위 Task 수 — <b>보관된 것 포함</b>(D-049 상한의 계수 기준). */
    int countChildren(UUID projectId, UUID parentTaskId);

    /** 그 상태(칸반 열)의 보관되지 않은 Task 중 가장 큰 {@code position}. 없으면 비어 있다. */
    OptionalLong maxPosition(UUID projectId, UUID statusId);

    /**
     * 형제 묶음의 {@code wbs_position} 최댓값 — 같은 부모({@code parentTaskId} null = 최상위)의 Task, <b>보관된 것 포함</b>(D-130). 형제가
     * 없으면 비어 있다. 잠그지 않는다(동시 생성 둘이 같은 값을 얻을 수 있다 — 순서는 ({@code wbs_position}, {@code id})라 합법).
     */
    OptionalLong maxWbsPosition(UUID projectId, UUID parentTaskId);

    /**
     * 그 상태의 <b>보관되지 않은</b> Task ID — {@code id} 오름차순, 잠그지 않는다(상태 보관의 일괄 이동 대상 — D-046: 보관된 Task 는
     * 원래 상태를 유지한다). 잠금은 이 목록으로 {@link #lockByIds} 를 부른다(기본 키 범위만 잠근다 — ADR-011 §3.4 ④).
     */
    List<UUID> activeTaskIdsInStatus(UUID projectId, UUID statusId);

    void insert(Task task);

    /**
     * 행 전체를 {@code task} 의 값으로 바꾸고 {@code version} 을 1 올린다 — {@code WHERE id = ? AND version = ?}(D-009). 0행이면 false.
     */
    boolean update(Task task, long expectedVersion, Instant updatedAt);

    /** 그 사람이 담당자인 Task(보관 포함) — {@code id} 오름차순. 구성원 정리용(D-019a). */
    List<UUID> taskIdsAssignedTo(UUID projectId, UUID userId);

    /** 그 사람이 참여자인 Task(보관 포함) — {@code id} 오름차순. */
    List<UUID> taskIdsParticipatedBy(UUID projectId, UUID userId);

    /** 참여자 — 표시 이름 → 사용자 {@code id} 순. */
    List<UserRef> participants(UUID projectId, UUID taskId);

    void addParticipants(UUID projectId, UUID taskId, Collection<UUID> userIds, Instant addedAt);

    void removeParticipants(UUID projectId, UUID taskId, Collection<UUID> userIds);

    /** 사용자 표시 이름(활동 이력 스냅샷용). 없는 사용자는 빠진다. */
    Map<UUID, String> displayNames(Collection<UUID> userIds);

    /** 그 프로젝트의 상태 정보(보관 여부 포함 — 활동 이력 스냅샷용). 잠그지 않는다. 없는 상태는 빠진다. */
    Map<UUID, StatusSnapshot> statuses(UUID projectId, Collection<UUID> statusIds);

    /**
     * {@link #statuses} 와 같되 상태 행을 {@code id} 오름차순으로 <b>공유 잠금</b>({@code LOCK IN SHARE MODE})해 읽는다 — 복원이 "그
     * 상태가 보관됐는가"를 잠긴 값으로 판정하게(상태 보관과 직렬화, D-048 A-07·ADR-011 §3.4: 상태 행 공유 잠금은 Task 행보다 먼저).
     */
    Map<UUID, StatusSnapshot> lockStatusesForShare(UUID projectId, Collection<UUID> statusIds);

    /** 그 프로젝트의 Task 제목(활동 이력 {@code PARENT_TASK} 스냅샷용). 없는 Task 는 빠진다. */
    Map<UUID, String> titles(UUID projectId, Collection<UUID> taskIds);

    /** 하위 Task 범위. */
    enum ChildScope {
        /** 보관되지 않은 하위 Task — 부모 보관 때 함께 보관할 대상. */
        ACTIVE,
        /** 부모 경유로 보관된 하위 Task({@code archived_via_parent = 1}) — 부모 복원 때 함께 복원할 대상. */
        ARCHIVED_VIA_PARENT
    }

    /** 상태의 표시 정보와 보관 여부. */
    record StatusSnapshot(UUID id, StatusCategory category, String nameKo, String nameEn, boolean archived) {
    }
}
