package com.taskflow.task.application;

import com.taskflow.task.application.port.TaskRepository;
import com.taskflow.task.application.port.TaskRepository.ChildSchedules;
import com.taskflow.task.domain.Task;
import com.taskflow.task.domain.TaskActivityCause;
import com.taskflow.task.domain.TaskActivityField;
import com.taskflow.task.domain.TaskPolicies;
import com.taskflow.task.domain.TaskPolicies.DateRange;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * 요약 Task 날짜 집계의 한 진입점 (D-129 — 쓰기 쪽, 카드 WBS-06). 요약의 입력을 바꾸는 모든 쓰기 — 부모가 있는 생성, 일정 변경(날짜를
 * 담은 {@code updateTask}·{@code changeTaskSchedule}), 이동(옛 사슬과 새 사슬 — {@code moveTask} 와 {@code updateTask} 의 부모 변경),
 * 보관, 복원 — 가 <b>같은 트랜잭션</b>에서 이것을 부른다. 상태 보관에 따른 이동({@code TaskStatusArchivingHandler})은 날짜를 바꾸지 않아
 * 부르지 않는다.
 *
 * <h2>계산</h2>
 * 요약의 시작·마감 = 보관되지 않은 자식들 구간의 최소·최대({@link TaskPolicies#summaryRange} — 날짜 하나 = 하루, 날짜 없음 무시, 날짜 있는
 * 자식이 없으면 둘 다 null). 아래에서 위로: 사슬이면 조상마다 집계 한 문장(부모 인덱스 {@code FORCE INDEX} —
 * {@link TaskRepository#activeChildSchedules}), 복원된 하위 트리면 단계마다 한 문장. 보관되지 않은 자식이 없는 Task(잎 — 마지막 자식이
 * 보관되거나 옮겨 나가 요약이 아니게 된 Task 포함)는 건드리지 않는다 — 마지막 값이 그 Task 의 편집할 수 있는 날짜로 남는다(D-129).
 * 잎이 첫 자식을 얻으면(생성·이동해 들어옴·복원) 자식들의 범위(또는 null)를 갖는다 — 같은 규칙이다.
 *
 * <h2>읽기 (WBS-06 리뷰 c1 R1 — 요약마다 따로 읽지 않는다)</h2>
 * 견줄 요약 행은 {@link TaskRepository#findByIds} 한 문장으로 읽는다: 사슬이면 사슬(여러 사슬이면 합친 것) 전체를 집계 전에 한 번,
 * 복원된 하위 트리면 단계마다 그 단계의 집계 결과에 나온 요약만(없으면 읽지 않는다). 사슬의 요약 행은 그 요약 자신을 계산할 때만 쓰므로
 * 먼저 읽어 둔 값이 그때까지 그대로다. 잠금 도우미가 돌려준 행을 다시 쓰지 않는 이유: 복원 연쇄는 잠근 뒤 그 행들을 UPDATE 해
 * {@code version} 이 이미 올랐고, 이동·부모 변경의 사슬은 잠그지 않고 읽은 ID 뿐이다 — 한 문장 다시 읽기가 더 단순하고 늘 맞다.
 * 그래서 한 번의 호출은 사슬이면 읽기 한 문장 + 조상마다 집계 한 문장, 복원된 하위 트리면 단계마다 집계 한 문장 + 읽기 많아야 한
 * 문장(그다음 사슬)이다. <b>순서 불변식(WBS-06 리뷰 c2 I2)</b>: 집계 쓰기는 읽은 행을 통째로 다시 쓰는 행 전체 UPDATE 이고
 * {@code wbs_position} 다시 매기기(형제 묶음 — D-130)는 {@code version} 을 올리지 않는다 — 그래서 {@code findByIds} 읽기는 호출자의
 * <b>모든</b> 쓰기(이동·다시 매기기·보관·복원의 UPDATE)보다 뒤에 있어야 한다. 앞에서 읽으면 낙관적 잠금 조건은 통과하면서 다시 매긴
 * {@code wbs_position} 같은 값을 옛 값으로 되돌린다.
 *
 * <h2>쓰기</h2>
 * 값이 <b>실제로 다를 때만</b> 그 요약 행을 쓴다: {@code version} +1·새 {@code updatedAt}·활동 {@code UPDATED}/{@code START_DATE}·
 * {@code DUE_DATE}(원인 {@link TaskActivityCause#SUBTASK_ROLLUP}, 행위자 = 연쇄를 일으킨 사람). 같으면 아무것도 올리지 않는다(D-055).
 * 쓰기는 <b>바뀐 요약마다 UPDATE 한 문장</b>이다 — 행마다 기대 {@code version}(낙관적 잠금 조건)과 새 날짜가 달라 묶지 않는다. 바뀐
 * 요약 수만큼이고, 같은 값이면 문장이 없다. 알림은 만들지 않는다(D-129 — 마감 알림은 저장된 {@code due_date} 를 다른 Task 처럼
 * 읽는다). 활동 행은 한 번의 호출마다 묶음 INSERT 한 문장.
 *
 * <h2>잠금 (D-133)</h2>
 * 이것은 잠그지 않는다 — 호출자가 집계할 행을 이미 쥐고 있다: 생성·일정 변경·보관·복원은 사슬(뿌리 → 부모)을 단계마다 한 행
 * ({@link TaskHierarchyLocks})으로 자기보다 먼저, 복원은 그다음 자손을 단계마다. 이동·부모 변경은 {@code projects} 행 배타 잠금 아래라
 * 다른 Task 쓰기가 돌지 않는다(쓰는 UPDATE 가 행 잠금을 얻는다). 그래서 쓰기 전에 다시 읽는 값({@code findByIds})은 최신 커밋이고
 * (READ COMMITTED — D-042) 낙관적 잠금 UPDATE 가 실패할 수 없다(실패하면 불변식이 깨진 것 — 500).
 */
@Component
public class TaskRollups {

    private final TaskRepository tasks;
    private final TaskActivityRecorder activities;

    TaskRollups(TaskRepository tasks, TaskActivityRecorder activities) {
        this.tasks = tasks;
        this.activities = activities;
    }

    /**
     * 사슬들의 요약을 아래에서 위로 다시 계산한다. 사슬은 뿌리 → … → 부모 순서의 ID(목록 안 위치 = 깊이)이고, 여러 사슬(이동의 옛 사슬과 새
     * 사슬)은 합쳐 깊이가 깊은 것부터 한 번씩 계산한다 — 공통 조상은 두 갈래가 모두 끝난 뒤 한 번. 요약 행 읽기는 합친 사슬 전체에 한
     * 문장, 집계는 조상마다 한 문장.
     *
     * @return 날짜가 바뀐 요약 수
     */
    public int recomputeChains(UUID projectId, Collection<List<UUID>> chains, UUID actorId, Instant now) {
        Map<UUID, Integer> depths = new HashMap<>();
        for (List<UUID> chain : chains) {
            for (int depth = 0; depth < chain.size(); depth++) {
                Integer previous = depths.putIfAbsent(chain.get(depth), depth);
                if (previous != null && previous != depth) {
                    throw new IllegalStateException("두 사슬에서 깊이가 다른 Task: " + chain.get(depth));
                }
            }
        }
        List<UUID> bottomUp = new ArrayList<>(depths.keySet());
        bottomUp.sort(Comparator.comparing((UUID id) -> depths.get(id)).reversed().thenComparing(Comparator.naturalOrder()));
        Map<UUID, Task> summaries = read(projectId, bottomUp); // 사슬 전체를 한 문장 — 각 행은 자기 차례에만 쓴다
        TaskActivityRecorder.Batch batch = activities.batch();
        int changed = 0;
        for (UUID ancestorId : bottomUp) {
            changed += apply(tasks.activeChildSchedules(projectId, List.of(ancestorId)), summaries, actorId, now, batch);
        }
        batch.insert();
        return changed;
    }

    /**
     * 복원의 집계(D-129): 복원된 하위 트리의 요약을 아래에서 위로(가장 깊은 복원 단계부터 복원된 노드까지 — 단계마다 집계 한 문장과, 그
     * 단계에 요약이 있으면 그 요약들의 읽기 한 문장) 먼저 다시 계산하고, 그다음 조상 사슬. 보관된 동안 낡았을 수 있는 날짜(예: V11 전에
     * 보관된 부모)를 바로잡는다.
     *
     * @param restoredLevels 복원 연쇄의 단계(0 = 복원한 Task, 다음은 그 단계에서 복원된 자식들)
     * @param chain          복원한 Task 의 사슬(뿌리 → 부모)
     * @return 날짜가 바뀐 요약 수
     */
    public int recomputeRestoredSubtree(UUID projectId, List<List<UUID>> restoredLevels, List<UUID> chain,
            UUID actorId, Instant now) {
        TaskActivityRecorder.Batch batch = activities.batch();
        int changed = 0;
        for (int level = restoredLevels.size() - 1; level >= 0; level--) {
            List<UUID> parents = restoredLevels.get(level);
            if (!parents.isEmpty()) {
                Map<UUID, ChildSchedules> schedules = tasks.activeChildSchedules(projectId, parents);
                changed += apply(schedules, read(projectId, schedules.keySet()), actorId, now, batch);
            }
        }
        batch.insert();
        return changed + recomputeChains(projectId, List.of(chain), actorId, now);
    }

    /** 요약 행들을 한 문장으로 읽는다 — 없으면 문장도 없다. */
    private Map<UUID, Task> read(UUID projectId, Collection<UUID> summaryIds) {
        Map<UUID, Task> rows = new HashMap<>();
        tasks.findByIds(projectId, summaryIds).forEach(task -> rows.put(task.id(), task));
        return rows;
    }

    /**
     * 집계 결과를 요약마다 견주어 다를 때만 쓴다(바뀐 요약마다 UPDATE 한 문장). 결과에 없는 부모는 잎이라 그대로 둔다. {@code summaries} 는
     * 이미 읽어 둔 요약 행 — 여기서는 읽지 않는다.
     */
    private int apply(Map<UUID, ChildSchedules> schedules, Map<UUID, Task> summaries, UUID actorId, Instant now,
            TaskActivityRecorder.Batch batch) {
        int changed = 0;
        List<ChildSchedules> ordered = new ArrayList<>(schedules.values());
        ordered.sort(Comparator.comparing(ChildSchedules::parentTaskId));
        for (ChildSchedules children : ordered) {
            DateRange range = TaskPolicies.summaryRange(children.minStart(), children.maxStart(), children.minDue(),
                    children.maxDue());
            Task current = summaries.get(children.parentTaskId());
            if (current == null) {
                throw new IllegalStateException("집계할 요약이 없다: " + children.parentTaskId());
            }
            if (Objects.equals(current.startDate(), range.start()) && Objects.equals(current.dueDate(), range.due())) {
                continue; // 같은 값 — version·updatedAt·활동 그대로(D-055)
            }
            Task next = current.withSchedule(range.start(), range.due());
            if (!tasks.update(next, current.version(), now)) {
                throw new IllegalStateException("잠근 요약의 version 이 바뀌었다: " + current.id());
            }
            if (!Objects.equals(current.startDate(), range.start())) {
                batch.updated(next, TaskActivityField.START_DATE, TaskActivityRecorder.date(current.startDate()),
                        TaskActivityRecorder.date(range.start()), actorId, TaskActivityCause.SUBTASK_ROLLUP, now);
            }
            if (!Objects.equals(current.dueDate(), range.due())) {
                batch.updated(next, TaskActivityField.DUE_DATE, TaskActivityRecorder.date(current.dueDate()),
                        TaskActivityRecorder.date(range.due()), actorId, TaskActivityCause.SUBTASK_ROLLUP, now);
            }
            changed++;
        }
        return changed;
    }
}
