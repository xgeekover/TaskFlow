package com.taskflow.task.application;

import com.taskflow.task.application.port.TaskCommentLockRepository;
import com.taskflow.task.application.port.TaskCommentLockRepository.SharedTaskLock;
import com.taskflow.task.application.port.TaskRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * collaboration 이 쓰는 task 의 공개 application API (P6-T02 2단계 — D-064·D-073·D-076 원칙: 다른 모듈은 {@code tasks} 행을 직접 잠그지
 * 않고 task 의 공개 API 로 판정·잠금한다. 첨부 전용 {@code TaskAttachments} 와 따로 둔다). 댓글은 Task 활동 이력이 아니므로(D-051) 이력
 * 쓰기는 없다.
 *
 * <ul>
 *   <li><b>프로젝트 찾기</b>: {@link #projectIdOf}(잠그지 않음 — {@code project_id} 는 불변). 읽기·역할 판정은 호출자가
 *       {@code ProjectAccessService} 로 한다.</li>
 *   <li><b>댓글 쓰기 잠금</b>: {@link #lockForCommentWrite} — 호출자가 그 프로젝트의 {@code requireWritable}(프로젝트 행 공유 잠금 + 409
 *       {@code PROJECT_ARCHIVED})을 쥔 <b>뒤</b>, 댓글 행보다 <b>먼저</b>(잠금 순서 projects → tasks → task_comments — ADR-011 §3.4).
 *       Task 행 <b>공유</b> 잠금이라 같은 Task 의 댓글 쓰기끼리는 막지 않고, Task 보관·복원·수정·첨부 쓰기({@code FOR UPDATE})와는
 *       직렬화된다 — 보관되는 순간에 댓글 쓰기가 커밋되는 경쟁이 없다. ⚠ 같은 트랜잭션에서 이 Task 행을 다시 배타로 잠그지 않는다(공유를
 *       쥔 둘이 배타로 올리면 교착 — 댓글 삭제의 첨부 연쇄 {@code softDeleteByComment} 는 Task 행을 다시 잠그지 않는다).</li>
 * </ul>
 */
@Service
public class TaskComments {

    private final TaskRepository tasks;
    private final TaskCommentLockRepository locks;

    TaskComments(TaskRepository tasks, TaskCommentLockRepository locks) {
        this.tasks = tasks;
        this.locks = locks;
    }

    /** 그 Task 의 프로젝트 — 잠그지 않는다. 없으면 비어 있다(호출자는 "Task 없음"과 "읽을 수 없음"을 같은 404 로). */
    @Transactional(readOnly = true)
    public Optional<UUID> projectIdOf(UUID taskId) {
        return tasks.findProjectId(taskId);
    }

    /**
     * 댓글 쓰기(작성·답글·수정·삭제)를 위해 Task 행을 공유 잠금하고 판정한다. 판정 순서: 그 프로젝트의 Task 가 아니면 404(잠그기 <b>전</b>,
     * 잠그지 않는 읽기로 — 다른 프로젝트·워크스페이스 Task 의 행 잠금을 기다리지 않는다, D-069·D-071) → Task 행 공유 잠금 → 보관이면 409
     * {@code TASK_ARCHIVED}(D-018 — 잠근 값으로). 잠금은 호출자 트랜잭션이 끝날 때까지 남는다.
     *
     * @throws com.taskflow.shared.domain.DomainException 404 {@code RESOURCE_NOT_FOUND} · 409 {@code TASK_ARCHIVED}
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockForCommentWrite(UUID projectId, UUID taskId) {
        if (!tasks.idsInProject(projectId, List.of(taskId)).contains(taskId)) {
            throw TaskErrors.notFound(); // 다른 프로젝트의 Task 행은 잠그지 않는다
        }
        SharedTaskLock task = locks.lockForShare(projectId, taskId).orElseThrow(TaskErrors::notFound);
        if (task.archived()) {
            throw TaskErrors.archived();
        }
    }
}
