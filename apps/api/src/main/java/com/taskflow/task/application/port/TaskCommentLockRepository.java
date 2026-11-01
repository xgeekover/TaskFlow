package com.taskflow.task.application.port;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * 댓글 쓰기용 Task 행 잠금 포트 — {@code TaskComments}(collaboration 이 쓰는 task 공개 API, P6-T02 2단계)만 쓴다. 기존
 * {@link TaskRepository} 의 잠금은 배타({@code FOR UPDATE})뿐이라 공유 잠금을 따로 둔다(기존 포트·어댑터는 고치지 않는다).
 */
public interface TaskCommentLockRepository {

    /**
     * 그 프로젝트의 그 Task 행을 <b>공유 잠금</b>({@code LOCK IN SHARE MODE} — 기본 키로 그 행만, ADR-011 §3.4 ④)하고 읽는다. 잠금은 호출자
     * 트랜잭션이 끝날 때까지 남는다. 없거나 다른 프로젝트면 비어 있다.
     */
    Optional<SharedTaskLock> lockForShare(UUID projectId, UUID taskId);

    /** 공유 잠금으로 읽은 Task 의 상태. */
    record SharedTaskLock(UUID taskId, boolean archived) {

        public SharedTaskLock {
            Objects.requireNonNull(taskId, "taskId");
        }
    }
}
