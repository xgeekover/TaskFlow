package com.taskflow.collaboration.application.port;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * 댓글이 달리는 Task 를 <b>읽기만</b> 하는 포트 — {@code tasks} 는 task 모듈 소유라 쓰지 않는다(overview §3.4 W1). collaboration → task 는
 * 허용 방향이라 하위 모듈 테이블의 읽기 전용 조회(R1)다. task 의 공개 application API 에 "Task 의 프로젝트·보관 판정 + 행 공유 잠금"이
 * 없어서(P6-T02 1단계 — task 파일을 고치지 않는 범위) 여기 둔다. 판정식은 스키마 그대로다: 보관 = {@code archived_at IS NOT NULL}(D-018).
 */
public interface CommentedTaskRepository {

    /** 그 Task 의 프로젝트 — 잠그지 않는다({@code project_id} 는 불변). 없으면 비어 있다. */
    Optional<UUID> findProjectId(UUID taskId);

    /**
     * 그 프로젝트의 그 Task 행을 <b>공유 잠금</b>({@code LOCK IN SHARE MODE}, 기본 키로 그 행만 — ADR-011 §3.4 ④)하고 보관 여부를 읽는다. 잠금은
     * 호출자 트랜잭션이 끝날 때까지 남아 Task 보관·복원(Task 행 {@code FOR UPDATE})과 직렬화된다 — 보관되는 순간에 댓글 쓰기가 커밋되는
     * 경쟁이 없다. 공유 잠금끼리는 막지 않으므로 같은 Task 의 댓글 쓰기끼리는 직렬화되지 않는다. 없거나 다른 프로젝트면 비어 있다.
     */
    Optional<CommentedTask> lockForShare(UUID projectId, UUID taskId);

    /** 잠근 Task 의 상태 — 보관됐으면 댓글 쓰기는 409 {@code TASK_ARCHIVED}(D-018, FR-206). */
    record CommentedTask(UUID taskId, UUID projectId, boolean archived) {

        public CommentedTask {
            Objects.requireNonNull(taskId, "taskId");
            Objects.requireNonNull(projectId, "projectId");
        }
    }
}
