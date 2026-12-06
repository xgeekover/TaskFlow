package com.taskflow.task.application.port;

import com.taskflow.task.application.TaskViews.UserRef;
import com.taskflow.task.domain.Task;
import com.taskflow.workflow.domain.StatusCategory;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;

/**
 * {@code tasks}·{@code task_participants} 영속성 포트 — 쓰기와 쓰기에 필요한 잠금·조회. 잠금은 {@code SELECT … FOR UPDATE} 이고
 * 호출자 트랜잭션이 끝날 때까지 남는다(잠금 순서: projects → 상태 행 → Task 행. Task 끼리는 (깊이, {@code id}) 순 — 사슬·연쇄는 조상 →
 * 자손 단계마다 한 문장, 여러 행 잠금은 깊이 단계마다 {@link #lockByIds} 한 문장(D-133 — ADR-011 §3.4 WBS 부록). 단계를 나누는 일은
 * {@code TaskHierarchyLocks} 가 하고, 경로별 표는 {@code TaskService}).
 */
public interface TaskRepository {

    /** 그 Task 의 프로젝트 — 잠그지 않는다({@code project_id} 는 불변). 없으면 비어 있다. */
    Optional<UUID> findProjectId(UUID taskId);

    /** 잠그지 않고 읽는다(사전 판정용 — 결정은 잠근 뒤 다시 한다). */
    Optional<Task> findById(UUID taskId);

    /**
     * 그 프로젝트의 Task 행들을 잠그지 않고 한 문장({@code id IN (…)})으로 읽는다 — {@code id} 오름차순. 없는 ID·다른 프로젝트의 ID 는
     * 빠진다. 요약 집계가 단계·사슬의 요약을 한 번에 읽는 데 쓴다({@code TaskRollups} — 행은 호출자가 이미 잠갔거나 {@code projects} 행
     * 배타 잠금 아래라 READ COMMITTED 의 최신 커밋이다, D-133).
     */
    List<Task> findByIds(UUID projectId, Collection<UUID> taskIds);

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
     *
     * <p>⚠ 넘긴 순서와 상관없이 기본 키 순으로 잠근다 — <b>한 번에 한 깊이의 행만</b> 넘긴다(D-133). 옮겨져 조상 {@code id} 가 자손보다
     * 큰 쌍을 한 목록에 담으면 자손을 먼저 잠가 조상 → 자손 경로(사슬·연쇄)와 엇갈린다. 여러 깊이의 행은
     * {@code TaskHierarchyLocks.lockByDepth} 가 깊이 단계마다 이 메서드를 부른다. 그 밖의 호출자는 한 행이거나 {@code projects} 행 배타
     * 잠금 아래다(면제 목록은 {@code TaskHierarchyLocks}).
     */
    List<Task> lockByIds(UUID projectId, Collection<UUID> taskIds);

    /**
     * 부모 링크(잠그지 않는 일관 읽기 — 다른 트랜잭션의 행 잠금을 기다리지 않는다): {@code taskIds} 중 그 프로젝트의 Task 마다
     * {@code id} → {@code parent_task_id}(최상위면 값이 null). 없는 ID·다른 프로젝트의 ID 는 빠진다. 깊이·사슬을 잠그기 전에 구하는 데
     * 쓴다(깊이는 저장하지 않는다 — D-128).
     */
    Map<UUID, UUID> parentIds(UUID projectId, Collection<UUID> taskIds);

    /**
     * 한 단계의 자식(잠그지 않는 일관 읽기): 부모가 {@code parentTaskIds} 중 하나이고 {@code scope} 에 드는 Task 의 (id, 부모, 상태) —
     * {@code id} 오름차순. 연쇄가 다음 단계에서 잠글 행을 고르는 데 쓴다(잠금은 이 ID 로 {@link #lockByIds} — 기본 키 범위, ADR-011
     * §3.4 ④). 부모들을 이미 잠갔으면 그 아래로 새로 들어오는 자식은 없다(생성·부모 변경·복원은 부모 행을 잠근다) — 결과는 잠근 뒤
     * 걸러야 할 상위 집합이다.
     */
    List<ChildRow> findChildRows(UUID projectId, Collection<UUID> parentTaskIds, ChildScope scope);

    /**
     * 한 단계의 자식 <b>전부</b>(보관 포함, 잠그지 않는 일관 읽기): 부모가 {@code parentTaskIds} 중 하나인 Task 의 (id, 부모, 보관 여부) —
     * {@code id} 오름차순. 하위 트리 걷기(높이·보관되지 않은 행 수·ID 집합 — 부모 변경의 깊이·자손·의존성 규칙, D-128·D-131)와 뿌리의
     * 보관되지 않은 자손 수(생성의 자손 한도)에 쓴다 — 단계마다 한 문장(재귀 CTE 없음, D-130). 부모 인덱스를 {@code FORCE INDEX} 로 고정한다.
     */
    List<NodeRow> findChildNodes(UUID projectId, Collection<UUID> parentTaskIds);

    /**
     * 요약 집계의 입력(D-129) — 부모마다 <b>보관되지 않은</b> 자식의 {@code MIN/MAX(start_date)}·{@code MIN/MAX(due_date)}. 부모 FK
     * 인덱스의 (프로젝트, 부모) 점 범위를 {@code FORCE INDEX} 로 고정한 집계 한 문장({@code GROUP BY parent_task_id}). 보관되지 않은 자식이
     * 없는 부모(잎)는 결과에 없다. 잠그지 않는다(호출자가 사슬·하위 트리를 잠갔다 — D-133).
     */
    Map<UUID, ChildSchedules> activeChildSchedules(UUID projectId, Collection<UUID> parentTaskIds);

    /** 보관되지 않은 자식이 있는가(요약 Task 인가 — D-128 용어) — 부모 FK 인덱스 점 범위의 첫 행. 잠그지 않는다. */
    boolean hasActiveChildren(UUID projectId, UUID taskId);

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
     * 형제 묶음({@code parentTaskId} null = 최상위, <b>보관 포함</b> — D-130)에서 ({@code wbs_position}, {@code id}) 순으로
     * {@code after} 바로 뒤 형제({@code after} 가 null 이면 첫 형제). {@code excludedId}(옮기는 Task)는 묶음에서 뺀다. 없으면 비어 있다.
     * 잠그지 않는다({@code moveTask} 는 {@code projects} 행 배타 잠금 아래라 묶음이 얼어 있다 — D-133).
     */
    Optional<SiblingRow> nextSibling(UUID projectId, UUID parentTaskId, SiblingRow after, UUID excludedId);

    /**
     * 같은 형제 묶음에서 ({@code wbs_position}, {@code id}) 순으로 {@code of} 바로 앞의 <b>보관되지 않은</b> 형제 — {@code moveTask} 의 "같은
     * 자리" 판정(D-131 — 보이는 순서). 없으면(보이는 형제 가운데 맨 앞) 비어 있다. 잠그지 않는다.
     */
    Optional<UUID> previousActiveSibling(UUID projectId, UUID parentTaskId, SiblingRow of);

    /**
     * 형제 묶음 전체({@code excludedId} 빼고, 보관 포함)를 ({@code wbs_position}, {@code id}) 순서 그대로 65,536 × 순위(1부터)로 다시
     * 매긴다 — {@code wbs_position} 만(version·{@code updated_at}·활동 없음 — D-130). 한 문장. 바꾼 행 수.
     */
    int renumberWbsPositions(UUID projectId, UUID parentTaskId, UUID excludedId);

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

    /**
     * 연쇄 보관 한 단계 — 묶음 UPDATE 한 문장: 그 프로젝트의 {@code taskIds} 중 보관되지 않은 행에 {@code archived_at}·
     * {@code archived_by}·{@code archived_via_parent = 1}, {@code version} +1, {@code updated_at}(D-128 — 행마다 version+1). 호출자가 행을
     * 잠갔다. 바꾼 행 수를 돌려준다.
     */
    int archiveViaParent(UUID projectId, Collection<UUID> taskIds, UUID archivedBy, Instant at);

    /**
     * 연쇄 복원 한 단계 — 묶음 UPDATE 한 문장: 그 프로젝트의 {@code taskIds} 중 부모 경유로 보관된 행의 보관 표시를 지우고
     * {@code version} +1, {@code updated_at}. {@code fallbackPositions} 에 든 행(상태가 그사이 보관된 Task — D-046)은 같은 문장에서
     * {@code fallback} 상태의 그 위치로 옮기고 {@code completed_at} 을 새 카테고리에 맞춘다({@code TaskPolicies.completedAt} 과 같은
     * 규칙). 호출자가 행을 잠갔다. 바꾼 행 수를 돌려준다.
     *
     * @param fallback          옮길 상태(옮길 행이 없으면 null)
     * @param fallbackPositions 옮길 행 → 새 열 안 위치(비어 있을 수 있다)
     */
    int restoreViaParent(UUID projectId, Collection<UUID> taskIds, StatusTarget fallback,
            Map<UUID, Long> fallbackPositions, Instant at);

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

    /** 한 단계 연쇄가 잠그기 전에 읽는 자식 행 — 상태는 복원이 상태 행을 Task 행보다 먼저 공유 잠금하는 데 쓴다. */
    record ChildRow(UUID id, UUID parentTaskId, UUID statusId) {
    }

    /** 한 부모의 보관되지 않은 자식 집계 — {@link #activeChildSchedules}. 날짜 값은 NULL 을 뺀 집계라 모두 null 일 수 있다. */
    record ChildSchedules(UUID parentTaskId, LocalDate minStart, LocalDate maxStart, LocalDate minDue, LocalDate maxDue) {
    }

    /** 형제 순서의 열쇠 — ({@code wbs_position}, {@code id}). */
    record SiblingRow(UUID id, long wbsPosition) {
    }

    /** 하위 트리 걷기의 한 행 — {@link #findChildNodes}. */
    record NodeRow(UUID id, UUID parentTaskId, boolean archived) {
    }

    /** 옮겨 갈 상태(복원의 기본 상태 대체 — D-046). */
    record StatusTarget(UUID id, StatusCategory category) {
    }

    /** 상태의 표시 정보와 보관 여부. */
    record StatusSnapshot(UUID id, StatusCategory category, String nameKo, String nameEn, boolean archived) {
    }
}
