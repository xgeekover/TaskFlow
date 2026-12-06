package com.taskflow.task.application;

import com.taskflow.task.application.port.TaskRepository;
import com.taskflow.task.application.port.TaskRepository.ChildRow;
import com.taskflow.task.application.port.TaskRepository.ChildScope;
import com.taskflow.task.domain.Task;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * 다단계 Task 트리의 행 잠금 도우미 (D-133 — ADR-011 §3.4 WBS 부록 ⓑ·ⓒ). 모든 Task 행 잠금이 <b>(깊이, {@code id})</b> 하나의 전체 순서를
 * 따르게 한다: 사슬은 단계마다 한 행, 연쇄는 단계마다 한 문장, 여러 행 잠금은 깊이 단계마다 한 문장(얕은 단계부터, 한 문장 안은 기본 키
 * 순). 깊이는 저장하지 않으므로(D-128) 잠그기 <b>전에</b> 잠그지 않는 읽기로 부모 사슬을 따라 구한다.
 *
 * <h2>사슬이 안정한 이유</h2>
 * 잠그지 않고 읽은 사슬은 이 쓰기가 도는 동안 바뀌지 않는다고 본다 — 모양 변경(부모 변경·이동)이 {@code projects} 행 배타 잠금을 첫
 * 잠금으로 쥐고(WBS-04·WBS-05, D-133 ⓐ) 다른 Task 쓰기는 같은 행을 공유 잠금하기 때문이다. WBS-04 전(이 카드)에는 앱 규칙이 깊이 1 이라
 * 부모 변경은 자식이 없는 Task 만 옮기고, 그 Task 의 사슬 위쪽(부모)은 바뀌지 않는다. 연쇄의 아래쪽은 부모를 잠근 뒤 읽으므로 새로
 * 들어오는 자식이 없다(생성·부모 변경·복원은 부모 행을 잠근다) — 잠근 뒤 다시 걸러 빠져나간 행만 뺀다.
 *
 * <h2>여러 행 잠금 호출자 (2026-12-06 — {@code grep -rn 'lockByIds\|lockByDepth' apps/api/src/main})</h2>
 * <table>
 *   <caption>여러 행 잠금과 D-133</caption>
 *   <tr><th>호출자</th><th>잠그는 행</th><th>할 일</th></tr>
 *   <tr><td>{@code TaskMilestoneLinks.lockForLinking}</td><td>요청한 여러 Task(호출자는 {@code projects} 행 공유)</td>
 *       <td><b>깊이 단계마다</b> — {@link #lockByDepth}</td></tr>
 *   <tr><td>보관·복원 연쇄({@code TaskService})</td><td>한 단계의 자식들</td>
 *       <td><b>단계마다 한 문장</b> — {@link #lockChildLevel}</td></tr>
 *   <tr><td>{@code TaskStatusArchivingHandler.onWorkflowStatusArchiving}</td><td>그 상태의 활성 Task</td>
 *       <td>면제 — 발행자 {@code WorkflowStatusService.archive} 가 {@code projects} 행 {@code FOR UPDATE}</td></tr>
 *   <tr><td>{@code TaskMembershipCleanup.onProjectMemberRemoving}·{@code onProjectMemberRoleChanged}</td>
 *       <td>그 사람의 담당·참여 Task</td><td>면제 — 발행자 {@code ProjectMemberService.remove}·{@code removeFromWorkspace}·
 *       {@code changeRole} 이 {@code projects} 행 {@code FOR UPDATE}</td></tr>
 *   <tr><td>{@code TaskAttachments.lockForAttachmentWrite}·{@code TaskMilestoneLinks.lockForUnlinking}</td><td>한 행</td>
 *       <td>면제 — 한 행</td></tr>
 *   <tr><td>{@code TaskService.lockSelfAndNewParent}({@code updateTask} 부모 변경)</td><td>자기·새 부모 두 행(부모가 그대로면
 *       자기 한 행 — {@code lockById})</td>
 *       <td><b>깊이 단계마다</b> — {@link #lockByDepth}(최상위끼리는 한 문장 {@code id} 순 — P3-S-01 그대로, 하위 Task 를 최상위
 *       아래로 옮기면 새 부모 → 자기). WBS-04 가 부모 변경을 {@code projects} 행 {@code FOR UPDATE} 아래로 옮긴다</td></tr>
 * </table>
 * {@code projects} 행 배타 잠금 아래의 호출자는 다른 Task 쓰기가 모두 그 행을 공유 잠금하므로 끼어들 수 없어 면제다. 앞으로 생기는
 * 여러 행 호출자는 배타 잠금 아래가 아니면 {@link #lockByDepth} 를 쓴다. 깊이와 상관없이 여러 행을 한 문장({@code id} 순)으로 잠그면
 * 깊이 단계별로 잠그는 호출자와 엇갈린다 — 부모 변경이 그랬다(자기 {@code id} 가 새 부모보다 작은 하위 Task 를 최상위 새 부모 아래로
 * 옮기기 ∥ 마일스톤 연결 {새 부모, 자기} → 1213, WBS-03 cycle 1 리뷰 R1 — {@code TaskLockOrderIntegrationTest}). 부모 변경이 잠그기
 * 전에 읽은 깊이는 같은 Task 를 옮기는 다른 부모 변경과 겹칠 때만 낡을 수 있고, 그때는 잠근 뒤의 부모 판정이 422 로 거른다 — 그
 * 창은 WBS-04 의 {@code projects} 행 배타 잠금이 닫는다.
 */
@Component
public class TaskHierarchyLocks {

    /**
     * 사슬을 따라 올라가는 단계의 상한 — 순환 방어. 트리는 5단계(D-128)이고 순환은 잠금 아래 앱 불변식이라 정상 경로에서는 닿지 않는다
     * (닿으면 데이터가 깨진 것 — 500).
     */
    static final int MAX_CHAIN_STEPS = 64;

    private final TaskRepository tasks;

    TaskHierarchyLocks(TaskRepository tasks) {
        this.tasks = tasks;
    }

    /**
     * 부모 사슬(잠그지 않음) — 뿌리 → … → 부모 순서의 ID. {@code parentTaskId} 가 null(최상위 Task)이면 빈 목록. 단계마다 한 문장.
     *
     * @param parentTaskId 사슬을 구할 Task 의 부모
     */
    public List<UUID> ancestorIds(UUID projectId, UUID parentTaskId) {
        Deque<UUID> chain = new ArrayDeque<>();
        UUID current = parentTaskId;
        while (current != null) {
            if (chain.contains(current) || chain.size() >= MAX_CHAIN_STEPS) {
                throw new IllegalStateException("Task 부모 사슬에 순환이 있거나 너무 깊다: " + parentTaskId);
            }
            chain.addFirst(current);
            current = tasks.parentIds(projectId, List.of(current)).get(current);
        }
        return List.copyOf(chain);
    }

    /**
     * 그 Task 의 사슬을 조상 → 자손으로 잠근다 — 사슬을 잠그지 않고 읽고(D-133 ⓑ) 뿌리부터 부모까지 단계마다 한 행 {@code FOR UPDATE}.
     * 자기 행은 잠그지 않는다(호출자가 이어서 잠근다). 최상위 Task 면 아무것도 잠그지 않는다.
     *
     * @return 잠근 조상 행(뿌리 → 부모). 사슬의 행이 없어졌으면(정상 경로에서는 없다 — Task 는 지워지지 않는다) 그 행은 빠진다
     */
    public List<Task> lockAncestors(UUID projectId, UUID taskId) {
        UUID parentId = tasks.parentIds(projectId, List.of(taskId)).get(taskId);
        List<Task> locked = new ArrayList<>();
        for (UUID ancestorId : ancestorIds(projectId, parentId)) {
            tasks.lockById(projectId, ancestorId).ifPresent(locked::add);
        }
        return locked;
    }

    /**
     * 연쇄의 다음 단계를 잠근다 — 부모가 {@code parentIds}(이미 잠근 앞 단계) 중 하나이고 {@code scope} 에 드는 자식을 잠그지 않고 찾아
     * <b>한 문장</b>으로 기본 키 순 {@code FOR UPDATE}({@link TaskRepository#lockByIds} — ADR-011 §3.4 ④: 부모 인덱스를 훑으며 잠그면
     * 잠그는 순서가 {@code id} 가 아니라 형제 순서이고 무관한 행까지 기다린다). 잠근 값으로 다시 걸러 그사이 다른 부모로 옮겨 갔거나
     * 범위를 벗어난 행은 뺀다(잠금은 트랜잭션 끝까지 남지만 쓰지 않는다).
     *
     * @return 이 단계에서 잠근, {@code scope} 에 드는 자식 행({@code id} 오름차순). 없으면 빈 목록 — 연쇄의 끝
     */
    public List<Task> lockChildLevel(UUID projectId, Collection<UUID> parentIds, ChildScope scope) {
        List<ChildRow> candidates = tasks.findChildRows(projectId, parentIds, scope);
        if (candidates.isEmpty()) {
            return List.of();
        }
        Set<UUID> parents = new HashSet<>(parentIds);
        return tasks.lockByIds(projectId, candidates.stream().map(ChildRow::id).toList()).stream()
                .filter(row -> row.parentTaskId() != null && parents.contains(row.parentTaskId()))
                .filter(row -> switch (scope) {
                    case ACTIVE -> !row.archived();
                    case ARCHIVED_VIA_PARENT -> row.archived() && row.archivedViaParent();
                })
                .toList();
    }

    /**
     * 여러 Task 행을 (깊이, {@code id}) 오름차순으로 잠근다 — 잠그지 않고 사슬로 깊이를 구해 묶고, <b>깊이 단계마다 한 문장</b>으로
     * {@link TaskRepository#lockByIds} 를 부른다(얕은 단계부터, 한 문장 안은 기본 키 순 — D-133 ⓒ). 여러 깊이를 한 {@code IN} 목록에
     * 담지 않는다: 그 문장은 넘긴 순서와 상관없이 기본 키 순으로 잠그므로, 옮겨져 조상 {@code id} 가 자손보다 큰 쌍이면 자손을 먼저 잠가
     * 조상 → 자손 경로(보관 연쇄·집계 사슬)와 엇갈린다(1213). 없는 ID·다른 프로젝트의 ID 는 빠진다 — 호출자가 잠그기 전에 소속을
     * 판정한다(D-069 P5-S-02).
     *
     * @return 잠근 행 — 잠근 순서((깊이, {@code id}))
     */
    public List<Task> lockByDepth(UUID projectId, Collection<UUID> taskIds) {
        Set<UUID> requested = new LinkedHashSet<>(taskIds);
        if (requested.isEmpty()) {
            return List.of();
        }
        Map<UUID, Integer> depths = depths(projectId, requested);
        TreeMap<Integer, List<UUID>> levels = new TreeMap<>();
        for (UUID taskId : requested) {
            Integer depth = depths.get(taskId);
            if (depth != null) {
                levels.computeIfAbsent(depth, ignored -> new ArrayList<>()).add(taskId);
            }
        }
        List<Task> locked = new ArrayList<>();
        for (List<UUID> level : levels.values()) {
            locked.addAll(tasks.lockByIds(projectId, level));
        }
        return locked;
    }

    /**
     * 깊이(0 = 최상위) — 잠그지 않고 부모 사슬을 단계마다 한 문장으로 따라 올라가 구한다(모든 Task 의 부모를 한 단계씩 함께). 그 프로젝트에
     * 없는 ID 는 빠진다.
     */
    Map<UUID, Integer> depths(UUID projectId, Collection<UUID> taskIds) {
        Map<UUID, UUID> parentOf = new HashMap<>();
        Set<UUID> frontier = new LinkedHashSet<>(taskIds);
        for (int step = 0; !frontier.isEmpty(); step++) {
            if (step > MAX_CHAIN_STEPS) {
                throw new IllegalStateException("Task 부모 사슬에 순환이 있거나 너무 깊다: " + frontier);
            }
            Map<UUID, UUID> parents = tasks.parentIds(projectId, frontier);
            parentOf.putAll(parents);
            frontier = new LinkedHashSet<>();
            for (UUID parentId : parents.values()) {
                if (parentId != null && !parentOf.containsKey(parentId)) {
                    frontier.add(parentId);
                }
            }
        }
        Map<UUID, Integer> depths = new HashMap<>();
        for (UUID taskId : taskIds) {
            if (!parentOf.containsKey(taskId)) {
                continue; // 그 프로젝트의 Task 가 아니다
            }
            int depth = 0;
            UUID current = parentOf.get(taskId);
            while (current != null && parentOf.containsKey(current)) {
                if (++depth > MAX_CHAIN_STEPS) {
                    throw new IllegalStateException("Task 부모 사슬에 순환이 있다: " + taskId);
                }
                current = parentOf.get(current);
            }
            depths.put(taskId, depth);
        }
        return depths;
    }
}
