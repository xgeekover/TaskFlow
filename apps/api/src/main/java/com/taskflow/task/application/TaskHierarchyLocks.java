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
 * 잠그지 않고 읽은 사슬은 이 쓰기가 도는 동안 바뀌지 않는다 — 모양 변경({@code updateTask} 의 부모 변경 — WBS-04, {@code moveTask} —
 * WBS-05)이 {@code projects} 행 배타 잠금을 첫 잠금으로 쥐고(D-133 ⓐ) 다른 Task 쓰기는 모두 같은 행을 공유 잠금하기 때문이다(공유
 * 잠금을 쥔 동안에는 어떤 Task 의 부모도 바뀌지 않는다). 연쇄의 아래쪽은 부모를 잠근 뒤 읽으므로 새로 들어오는 자식이 없다(생성·복원은
 * 부모 사슬을 잠근다 — 부모 변경은 배타 잠금 아래라 끼어들지 못한다) — 잠근 뒤 다시 걸러 빠져나간 행만 뺀다.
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
 *   <tr><td>{@code TaskService.update} 부모 변경(WBS-04)·{@code TaskService.move}({@code moveTask} — WBS-05)</td>
 *       <td>자기 한 행({@code lockById}). 그리고 그 뒤 <b>옛·새 사슬의 요약 집계 쓰기</b>({@code TaskRollups.recomputeChains} —
 *       WBS-06): 잠그지 않고 읽은 조상 행을 아래에서 위로 UPDATE 해 행 배타 잠금을 얻는다((깊이, {@code id}) 순이 아니다). 이동은
 *       다시 매길 때 대상 형제 묶음 UPDATE 한 문장도</td>
 *       <td>면제 — 첫 잠금이 {@code projects} 행 {@code FOR UPDATE}(D-133 ⓐ — WBS-03 의 {@code lockByDepth} 두 행 잠금을 대신한다).
 *       새 부모·사슬·하위 트리는 잠그지 않고 읽는다(얼어 있는 트리). 집계 쓰기가 안전한 근거도 이 배타 잠금뿐이다 — 다른 Task 행
 *       쓰기는 모두 {@code projects} 행을 먼저 잠근다({@code requireWritable} 공유 또는 {@code FOR UPDATE}). 그 잠금을 건너뛰는 새
 *       Task 행 쓰기는 이 집계 쓰기와 교착할 수 있다(WBS-06 리뷰 c1 R5)</td></tr>
 *   <tr><td>{@code TaskService.create}(부모가 있는 생성 — WBS-04)</td><td>사슬 뿌리 → … → 부모</td>
 *       <td><b>단계마다 한 행</b> — {@link #lockChain}(뿌리를 먼저 잠가 같은 트리의 생성끼리 자손 1,999 판정을 직렬화)</td></tr>
 * </table>
 * {@code projects} 행 배타 잠금 아래의 호출자는 다른 Task 쓰기가 모두 그 행을 공유 잠금하므로 끼어들 수 없어 면제다. 앞으로 생기는
 * 여러 행 호출자는 배타 잠금 아래가 아니면 {@link #lockByDepth} 를 쓴다. 깊이와 상관없이 여러 행을 한 문장({@code id} 순)으로 잠그면
 * 깊이 단계별로 잠그는 호출자와 엇갈린다 — 부모 변경이 그랬다(자기 {@code id} 가 새 부모보다 작은 하위 Task 를 최상위 새 부모 아래로
 * 옮기기 ∥ 마일스톤 연결 {새 부모, 자기} → 1213, WBS-03 cycle 1 리뷰 R1 — {@code TaskLockOrderIntegrationTest}).
 *
 * <h2>잠그기 전에 읽은 깊이가 낡는 창 (WBS-03 리뷰 c2 N1 — WBS-04 에서 닫힘)</h2>
 * WBS-03 까지는 부모 변경이 {@code projects} 행을 공유로만 쥐고 자기·새 부모를 (깊이, {@code id}) 순으로 잠갔다. 그래서 잠그기 전에 읽은
 * 깊이는 그 Task <b>또는</b> 새 부모를 옮기는 다른 부모 변경과 겹치면 낡을 수 있었고, 여러 행 잠금(마일스톤 연결)이 끼면 세 요청이
 * 1213 으로 끝날 수 있었다 — T2 "X → 최상위" 가 X 를 쥠, T1 "X → Q" 가 낡은 깊이로 Q·X 순서를 계획, T2 커밋, T3 연결 {Q, X} 가 새 깊이(X
 * 깊이 0)로 X·Q 를 한 문장에 잠금. WBS-04 부터 부모 변경은 {@code projects} 행 <b>배타</b> 잠금을 첫 잠금으로 쥐므로 그 창이 닫혔다: 공유
 * 잠금을 쥔 쓰기(생성·보관·복원·일정 변경·마일스톤 연결 {@code lockForLinking})가 깊이를 읽는 동안에는 어떤 부모도 바뀌지 않고, 부모
 * 변경 자신은 다른 Task 쓰기가 모두 빠진 뒤에 트리를 읽는다({@code TaskHierarchyConcurrencyIntegrationTest} 가 그 세 요청을 그대로
 * 재현한다 — 1213·5xx 없음). 남는 것: {@code lockForLinking}·{@link #lockByDepth} 는 여전히 {@code projects} 행을 <b>공유</b>로만 쥔 채
 * 깊이를 잠금 없이 구한다 — 그 깊이가 낡지 않는 근거는 오직 "모양 변경은 배타 잠금" 이라는 규칙이다. {@code moveTask}(WBS-05)를 비롯해
 * 부모를 바꾸는 새 경로는 반드시 {@code projects} 행 배타 잠금을 첫 잠금으로 쥐어야 한다(D-133).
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
        return lockChain(projectId, tasks.parentIds(projectId, List.of(taskId)).get(taskId));
    }

    /**
     * {@code nodeId} 까지의 사슬(뿌리 → … → {@code nodeId}, 자기 포함)을 조상 → 자손으로 잠근다 — 잠그지 않고 읽고 단계마다 한 행
     * {@code FOR UPDATE}(D-133 ⓑ). 부모가 있는 생성이 새 부모까지의 사슬을 잠그는 데 쓴다 — 뿌리를 먼저 잠가 같은 트리 아래의 생성끼리
     * 자손 1,999 판정을, 부모 행으로 자식 200 판정을 직렬화한다. {@code nodeId} 가 null 이면 아무것도 잠그지 않는다.
     *
     * @return 잠근 행(뿌리 → {@code nodeId}). 사슬의 행이 없어졌으면(정상 경로에서는 없다) 그 행은 빠진다
     */
    public List<Task> lockChain(UUID projectId, UUID nodeId) {
        List<Task> locked = new ArrayList<>();
        for (UUID ancestorId : ancestorIds(projectId, nodeId)) {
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
