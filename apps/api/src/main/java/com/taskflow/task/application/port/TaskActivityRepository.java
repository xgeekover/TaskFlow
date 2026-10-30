package com.taskflow.task.application.port;

import com.taskflow.task.domain.TaskActivity;

/** {@code task_activities} 영속성 포트 — 추가 전용(D-027). 조회 API 는 Phase 6. */
public interface TaskActivityRepository {

    void insert(TaskActivity activity);
}
