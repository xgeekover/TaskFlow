package com.taskflow.task.application.port;

import com.taskflow.shared.application.PageResult;
import com.taskflow.shared.domain.SortDirection;
import com.taskflow.task.application.TaskViews.TaskActivityView;
import com.taskflow.task.domain.TaskActivity;
import java.util.UUID;

/** {@code task_activities} 영속성 포트 — 쓰기는 추가 전용(D-027), 읽기는 Task 하나의 이력 페이지(계약 {@code listTaskActivities}). */
public interface TaskActivityRepository {

    void insert(TaskActivity activity);

    /**
     * 그 Task 의 활동 이력 페이지 — {@code createdAt} → 마지막 키 {@code id}, 둘 다 {@code direction}(D-048 A-22). 행위자 표시 이름은 같은
     * 문장으로 읽는다(N+1 없음 — 페이지·개수 두 문장). 접근 판정은 호출자가 먼저 했다.
     */
    PageResult<TaskActivityView> page(UUID projectId, UUID taskId, int page, int size, SortDirection direction);
}
