package com.taskflow.task.application.port;

import com.taskflow.shared.application.PageResult;
import com.taskflow.shared.domain.SortDirection;
import com.taskflow.task.application.TaskViews.TaskActivityView;
import com.taskflow.task.domain.TaskActivity;
import java.util.List;
import java.util.UUID;

/** {@code task_activities} 영속성 포트 — 쓰기는 추가 전용(D-027), 읽기는 Task 하나의 이력 페이지(계약 {@code listTaskActivities}). */
public interface TaskActivityRepository {

    void insert(TaskActivity activity);

    /**
     * 여러 행을 묶음 INSERT 로 — 연쇄 한 단계의 활동 행(D-128 — 단계마다 묶음 활동 INSERT). 행 순서대로 넣는다. 아주 큰 묶음은
     * {@link #MAX_ROWS_PER_INSERT} 행씩 나눠 여러 문장이 된다. 보관 연쇄 한 단계는 Task 마다 활동 한 행이라 한 문장에 든다 — 지금 한
     * 단계를 묶는 것은 하위 200 규칙(D-049 — WBS-04 전 앱 규칙은 깊이 1)이고, 자손 1,999 한도는 WBS-04 가 강제한다. 복원 한 단계는 상태
     * 대체(D-046) 행마다 활동 두 행(복원 + 상태 변경)이라 대체 행이 1,000 을 넘으면 INSERT 두 문장 이상으로 나뉜다.
     */
    void insertAll(List<TaskActivity> activities);

    /** 묶음 INSERT 한 문장의 최대 행 수 — 하위 트리 한도({@code MAX_VIEW_TASKS} 2,000)와 같다. */
    int MAX_ROWS_PER_INSERT = 2_000;

    /**
     * 그 Task 의 활동 이력 페이지 — {@code createdAt} → 마지막 키 {@code id}, 둘 다 {@code direction}(D-048 A-22). 행위자 표시 이름은 같은
     * 문장으로 읽는다(N+1 없음 — 페이지·개수 두 문장). 접근 판정은 호출자가 먼저 했다.
     */
    PageResult<TaskActivityView> page(UUID projectId, UUID taskId, int page, int size, SortDirection direction);
}
