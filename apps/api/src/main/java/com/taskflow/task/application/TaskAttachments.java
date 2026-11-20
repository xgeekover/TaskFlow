package com.taskflow.task.application;

import com.taskflow.identity.application.RateLimitKey;
import com.taskflow.identity.application.RateLimiter;
import com.taskflow.shared.domain.IdGenerator;
import com.taskflow.task.application.port.TaskActivityRepository;
import com.taskflow.task.application.port.TaskRepository;
import com.taskflow.task.domain.Task;
import com.taskflow.task.domain.TaskActivity;
import com.taskflow.task.domain.TaskActivityCause;
import com.taskflow.task.domain.TaskActivityType;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * attachment 가 쓰는 task 의 공개 application API (D-073 — D-064 의 milestone 선례: 새 파일, attachment 는 {@code task.domain} 엔터티를
 * 직접 다루지 않는다 — 잠근 Task 는 불투명한 {@link LockedTask} 로만 오간다). {@code task_activities} 는 task 가 쓴다(overview §3.4 W1).
 *
 * <ul>
 *   <li><b>프로젝트·보관 판정</b>: {@link #projectIdOf}(잠그지 않음 — {@code project_id} 는 불변) 로 프로젝트를 찾고, 읽기·역할 판정은
 *       호출자가 {@code ProjectAccessService} 로 한다. 쓰기는 {@link #lockForAttachmentWrite} — 보관된 Task 는 409 {@code TASK_ARCHIVED}
 *       (D-018: 보관 Task 의 첨부 업로드·삭제 거부, 미리보기·다운로드는 허용).</li>
 *   <li><b>잠금</b>(ADR-011 §3.4): 호출자가 {@code requireWritable}(프로젝트 행 공유 잠금 + 409 {@code PROJECT_ARCHIVED})을 쥔 <b>뒤</b>
 *       Task 행 하나를 {@code FOR UPDATE} — Task 첨부 100(댓글 첨부 포함)의 개수 판정·Task 보관과의 경쟁을 이 행이 직렬화한다. 댓글 행은
 *       그다음(잠금 순서 tasks → task_comments). <b>소속을 잠그기 전에</b> 잠그지 않는 읽기로 판정한다(D-069·D-071 — 다른 프로젝트·
 *       워크스페이스 Task 의 행 잠금을 기다리지 않는다).</li>
 *   <li><b>활동 이력</b>(D-027, ADR-011 §3.6, 계약 {@code TaskActivity}): {@code ATTACHMENT_ADDED}(new)·{@code ATTACHMENT_DELETED}(old)
 *       에 {@code {"attachmentId","fileName"}} — 원인 {@code USER}, 호출자 트랜잭션에서({@code MANDATORY}) 원 변경과 함께 커밋·롤백된다.
 *       Task 행은 바꾸지 않는다({@code version}·{@code updatedAt} 그대로 — 첨부는 관계 행만 바꾸는 증분 연산, D-064 와 같은 이유).
 *       {@code TaskActivityRecorder} 를 거치지 않고 포트로 직접 쓴다(같은 형식·같은 저장소 — P6-T03 이 그 파일을 고치는 중이라 건드리지
 *       않는다, D-073 지시).</li>
 * </ul>
 */
@Service
public class TaskAttachments {

    private final TaskRepository tasks;
    private final TaskActivityRepository activities;
    private final IdGenerator idGenerator;
    private final RateLimiter rateLimiter;

    TaskAttachments(TaskRepository tasks, TaskActivityRepository activities, IdGenerator idGenerator,
            RateLimiter rateLimiter) {
        this.tasks = tasks;
        this.activities = activities;
        this.idGenerator = idGenerator;
        this.rateLimiter = rateLimiter;
    }

    /** 그 Task 의 프로젝트 — 잠그지 않는다. 없으면 비어 있다(호출자는 "Task 없음"과 "읽을 수 없음"을 같은 404 로). */
    @Transactional(readOnly = true)
    public Optional<UUID> projectIdOf(UUID taskId) {
        return tasks.findProjectId(taskId);
    }

    /**
     * 첨부 쓰기(업로드·삭제)를 위해 Task 행을 잠그고 판정한다 — 호출자가 그 프로젝트의 {@code requireWritable} 을 먼저 불렀다. 판정 순서:
     * 그 프로젝트의 Task 가 아니면(잠그기 전, 잠그지 않는 읽기로) 404 → Task 행 {@code FOR UPDATE}(기본 키 한 행) → 보관이면 409
     * {@code TASK_ARCHIVED}. 잠금은 호출자 트랜잭션이 끝날 때까지 남는다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public LockedTask lockForAttachmentWrite(UUID projectId, UUID taskId) {
        if (!tasks.idsInProject(projectId, List.of(taskId)).contains(taskId)) {
            throw TaskErrors.notFound(); // 다른 프로젝트의 Task 행은 잠그지 않는다
        }
        List<Task> locked = tasks.lockByIds(projectId, List.of(taskId));
        if (locked.isEmpty()) {
            throw TaskErrors.notFound(); // 방어 — Task 는 지워지지도 프로젝트를 옮기지도 않는다
        }
        if (locked.getFirst().archived()) {
            throw TaskErrors.archived();
        }
        return new LockedTask(projectId, taskId);
    }

    /**
     * 첨부 올리기 한도 {@code attachment-upload:user}(D-093, P8-T02 — 기본 10회/1분) — Task 첨부·댓글 첨부 두 업로드가 <b>한 한도를 함께</b>
     * 쓰는 사용자별 카운터를 센다. attachment 의 업로드 트랜잭션이 메타데이터 INSERT <b>바로 앞</b>에 부른다 — 잠금·보관 409·개수 상한 422·
     * 워크스페이스 첨부 용량 422 뒤, 판정 순서의 마지막이라 다른 이유로 거절된 업로드는 세지 않는다. 트랜잭션이 커밋되지 않으면 되돌린다
     * ({@link RateLimiter#acquireForWrite}). 429 면 호출자의 트랜잭션이 롤백되고 옮긴 파일은 호출자의 실패 정리가 지운다.
     *
     * <p><b>task 모듈에 있는 이유</b>: attachment 는 identity 에 의존할 수 없다(AR-07 — ADR-001 §3.3 허용 목록 {@code attachment → task,
     * project, shared}). task → identity 는 허용이고, 두 업로드가 이미 자기 트랜잭션 안에서 이 클래스({@link #lockForAttachmentWrite})를
     * 거친다. 리미터를 shared 로 옮기는 정리는 별도 카드(P8-T02 Queen 결정 A1).
     *
     * @throws com.taskflow.shared.domain.RateLimitExceededException 한도에 찼을 때(429 {@code RATE_LIMITED} + {@code Retry-After})
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void acquireUploadPermit(UUID actorId) {
        rateLimiter.acquireForWrite(RateLimitKey.ATTACHMENT_UPLOAD_USER, actorId.toString());
    }

    /**
     * 첨부 올리기 한도의 <b>세지 않는</b> 이른 판정 (P8-T02 리뷰 R2, {@link RateLimiter#check}) — attachment 의 두 업로드가 <b>아무 일도 하기
     * 전에</b>(애플리케이션이 파일을 임시 파일로 옮기고 해시·판별하기 전 — 서블릿 컨테이너는 multipart 본문을 이미 읽었다, D-052 — 404·403 판정·워크스페이스 행 잠금 전) 트랜잭션 밖에서 부른다. 지금 창이 이미 찼을 때만 429 를
     * 던지고 아무것도 세지 않는다 — 세는 것은 여전히 트랜잭션 안의 마지막 판정 {@link #acquireUploadPermit} 이다. 그래서 한도를 다 쓴
     * 사용자의 업로드는 애플리케이션의 파일 복사·해시·워크스페이스 잠금·합 쿼리를 하지 않는다. 트랜잭션을 열지 않는다(파일 I/O 앞이다 — D-073). task
     * 모듈에 있는 이유는 {@link #acquireUploadPermit} 과 같다(AR-07).
     *
     * @throws com.taskflow.shared.domain.RateLimitExceededException 지금 창이 이미 찼을 때(429 {@code RATE_LIMITED} + {@code Retry-After})
     */
    public void checkUploadLimit(UUID actorId) {
        rateLimiter.check(RateLimitKey.ATTACHMENT_UPLOAD_USER, actorId.toString());
    }

    /** {@code ATTACHMENT_ADDED} 한 건 — 이 트랜잭션이 잠근 Task 에만({@link #lockForAttachmentWrite}). */
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordAttachmentAdded(LockedTask task, UUID attachmentId, String fileName, UUID actorId, Instant at) {
        Objects.requireNonNull(task, "task");
        activities.insert(new TaskActivity(idGenerator.newId(), task.projectId(), task.taskId(), actorId,
                TaskActivityType.ATTACHMENT_ADDED, null, null, TaskActivityCause.USER, null,
                snapshot(attachmentId, fileName), at));
    }

    /**
     * {@code ATTACHMENT_DELETED} 한 건. 첨부 삭제({@code deleteAttachment})는 {@link #lockForAttachmentWrite} 로 잠근 Task 에, 댓글 삭제에
     * 따른 연쇄(collaboration → attachment)는 그 호출자가 판정·잠근 Task 에 남긴다 — 그래서 핸들 대신 ID 를 받는다. Task 가 그 프로젝트에
     * 없으면 DB 복합 FK 가 거부한다(최후 방어선).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordAttachmentDeleted(UUID projectId, UUID taskId, UUID attachmentId, String fileName, UUID actorId,
            Instant at) {
        activities.insert(new TaskActivity(idGenerator.newId(), projectId, taskId, actorId,
                TaskActivityType.ATTACHMENT_DELETED, null, null, TaskActivityCause.USER,
                snapshot(attachmentId, fileName), null, at));
    }

    /** 사용자 표시 이름 — 첨부 응답의 {@code uploadedBy}(계약 {@code UserSummary}). 한 문장, 없는 사용자는 빠진다. */
    @Transactional(readOnly = true)
    public Map<UUID, String> displayNames(Collection<UUID> userIds) {
        return userIds.isEmpty() ? Map.of() : tasks.displayNames(userIds);
    }

    /** 계약 {@code TaskActivity} — {@code ATTACHMENT_ADDED}·{@code ATTACHMENT_DELETED}: {@code {"attachmentId","fileName"}}. */
    private static Map<String, Object> snapshot(UUID attachmentId, String fileName) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("attachmentId", Objects.requireNonNull(attachmentId, "attachmentId").toString());
        value.put("fileName", Objects.requireNonNull(fileName, "fileName"));
        return value;
    }

    /**
     * 이 트랜잭션이 {@code FOR UPDATE} 로 잠그고 판정(보관 아님)을 통과한 Task — 호출자에게는 ID 만 보인다. 잠금은 트랜잭션이 끝날 때까지
     * 유효하므로 그 트랜잭션 안에서만 쓴다.
     */
    public static final class LockedTask {

        private final UUID projectId;
        private final UUID taskId;

        private LockedTask(UUID projectId, UUID taskId) {
            this.projectId = projectId;
            this.taskId = taskId;
        }

        public UUID projectId() {
            return projectId;
        }

        public UUID taskId() {
            return taskId;
        }
    }
}
