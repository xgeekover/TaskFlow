package com.taskflow.notification.application;

import com.taskflow.notification.application.port.NotificationRepository;
import com.taskflow.notification.domain.DueReminderPolicy;
import com.taskflow.notification.domain.NewNotification;
import com.taskflow.notification.domain.NotificationKeys;
import com.taskflow.notification.domain.NotificationType;
import com.taskflow.shared.domain.IdGenerator;
import com.taskflow.task.application.TaskNotificationQueries;
import com.taskflow.task.application.TaskNotificationQueries.DueCandidate;
import com.taskflow.task.application.TaskNotificationQueries.DueCandidateChunk;
import com.taskflow.task.application.TaskNotificationQueries.DueCursor;
import com.taskflow.task.application.TaskSettings;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 마감 임박·지연 알림 작업 (ADR-012 §3.6, D-026·D-026a·D-032·D-073) — {@code @Scheduled} 트리거
 * ({@code notification.infrastructure.scheduling})가 {@link #run}({@code clock.instant()})을 부른다. 테스트는 트리거를 끄고 이것을 직접
 * 부른다(테스트 전략 E-14).
 *
 * <ol>
 *   <li>후보: 보관되지 않은 Task·프로젝트, 끝나지 않은 카테고리, 담당자 있음, 마감일이 UTC 날짜 U 기준 {@code [U − 8, U + dueSoonDays + 1]}
 *       (어떤 시간대의 오늘도 담는 창 — {@link DueReminderPolicy}). task 공개 API 가 최대 {@value #CHUNK_SIZE}건의 청크로 준다 — 창을
 *       끝나지 않은 카테고리마다 {@code (마감일, Task id)} 순 키셋으로 채우므로 한 실행의 읽기가 창의 Task 수에 비례하고(P6-S-02) 읽기
 *       문장은 꽉 찬 청크 수 + 2 다(P8-T08 ②, D-087). 다음 청크는 앞 청크가 돌려준 자리({@code DueCursor})부터다.</li>
 *   <li>Task 마다 <b>담당자 시간대의 오늘</b>로 임박·지연(task 가 Task 요약과 같은 규칙으로 판정 — {@code dueSoonDays} 는 대시보드와 같은
 *       설정 {@link TaskSettings}) → {@code TASK_DUE_SOON}, 또는 마감 후 7일 안의 지연이면 {@code TASK_OVERDUE}.</li>
 *   <li>중복 무시 삽입(키 {@code due_soon:<taskId>:<dueDate>}·{@code overdue:<taskId>:<dueDate>}) — <b>청크({@value #CHUNK_SIZE}건)마다
 *       트랜잭션</b>. 한 청크가 실패해도 그 청크만 롤백되고 다음 청크로 간다(실패는 결과에 남기고 트리거가 기록한다) — 다음 실행이 다시
 *       시도한다.</li>
 * </ol>
 * 멱등: 같은 시각에 두 번 돌거나 두 인스턴스가 동시에 돌아도 결과가 같다({@code UNIQUE(recipient_id, dedupe_key)}). 마감일이 바뀌면 키가
 * 달라 새 알림이 생긴다. 알림의 {@code createdAt} 은 실제 생성 시각({@link Clock}), "오늘"은 인자 {@code now} 로 정한다.
 */
@Service
public class DueReminderService {

    /** 청크 크기 — 청크마다 트랜잭션 하나(ADR-012 §3.6). */
    public static final int CHUNK_SIZE = 500;

    private final TaskNotificationQueries tasks;
    private final TaskSettings taskSettings;
    private final NotificationRepository notifications;
    private final TransactionTemplate transactions;
    private final IdGenerator idGenerator;
    private final Clock clock;

    DueReminderService(TaskNotificationQueries tasks, TaskSettings taskSettings, NotificationRepository notifications,
            TransactionTemplate transactions, IdGenerator idGenerator, Clock clock) {
        this.tasks = tasks;
        this.taskSettings = taskSettings;
        this.notifications = notifications;
        this.transactions = transactions;
        this.idGenerator = idGenerator;
        this.clock = clock;
    }

    /**
     * 실패한 청크 하나 — 오류의 종류만 남긴다(메시지는 SQL·값을 담을 수 있어 남기지 않는다).
     *
     * @param chunk 1부터 센 청크 번호
     */
    public record ChunkFailure(int chunk, UUID firstTaskId, UUID lastTaskId, String errorType) {
    }

    /**
     * 실행 결과(작업 지표 — ADR-012 §6).
     *
     * @param chunks     읽은 청크 수
     * @param candidates 후보 Task 수
     * @param created    새로 만든 알림 수(이미 있던 키는 세지 않는다 — 같은 시각 두 번째 실행은 0)
     * @param failures   실패한 청크(그 청크의 알림은 롤백됐다)
     */
    public record DueReminderRun(int chunks, int candidates, int created, List<ChunkFailure> failures) {

        public DueReminderRun {
            failures = List.copyOf(failures);
        }

        public int failedChunks() {
            return failures.size();
        }
    }

    /**
     * {@code now} 기준으로 한 번 돈다(청크 {@value #CHUNK_SIZE}건). 후보 읽기가 실패하거나 읽은 자리가 나아가지 않으면 예외 — 다음 실행에서
     * 다시 시도된다.
     */
    public DueReminderRun run(Instant now) {
        return run(now, CHUNK_SIZE);
    }

    /** 청크 크기를 정해 돈다 — 청크 경계를 작은 데이터로 확인하는 테스트용(운영은 {@link #run(Instant)}). */
    DueReminderRun run(Instant now, int chunkSize) {
        Objects.requireNonNull(now, "now");
        if (chunkSize < 1) {
            throw new IllegalArgumentException("chunkSize ≥ 1: " + chunkSize);
        }
        LocalDate utcToday = LocalDate.ofInstant(now, ZoneOffset.UTC);
        LocalDate from = DueReminderPolicy.candidateFrom(utcToday);
        LocalDate to = DueReminderPolicy.candidateTo(utcToday, taskSettings.dueSoonDays());
        int chunks = 0;
        int candidates = 0;
        int created = 0;
        List<ChunkFailure> failures = new ArrayList<>();
        DueCursor after = null;
        while (true) {
            DueCandidateChunk chunk = tasks.dueCandidates(now, from, to, after, chunkSize);
            List<DueCandidate> batch = chunk.candidates();
            if (batch.isEmpty()) {
                break;
            }
            if (chunk.next().equals(after)) {
                // 자리가 나아가지 않으면 같은 청크를 끝없이 다시 읽는다(키셋이 깨졌다) — 이 실행을 멈추고 트리거가 기록한다.
                throw new IllegalStateException("마감 후보의 읽은 자리가 나아가지 않았다");
            }
            chunks++;
            candidates += batch.size();
            after = chunk.next();
            List<NewNotification> rows = notificationsFor(batch);
            if (!rows.isEmpty()) {
                try {
                    created += insertChunk(rows);
                } catch (RuntimeException e) {
                    failures.add(new ChunkFailure(chunks, batch.getFirst().taskId(), batch.getLast().taskId(),
                            e.getClass().getName()));
                }
            }
            if (batch.size() < chunkSize) {
                break;
            }
        }
        return new DueReminderRun(chunks, candidates, created, failures);
    }

    /** 청크 하나 = 트랜잭션 하나 — 중복 무시 삽입 뒤 실제로 새로 들어간 수(새로 만든 ID 가 남아 있는 수)를 센다. */
    private int insertChunk(List<NewNotification> rows) {
        Integer inserted = transactions.execute(status -> {
            notifications.insertIgnoringDuplicates(rows);
            return notifications.countExisting(rows.stream().map(NewNotification::id).toList());
        });
        return inserted == null ? 0 : inserted;
    }

    private List<NewNotification> notificationsFor(List<DueCandidate> batch) {
        Instant createdAt = clock.instant();
        List<NewNotification> rows = new ArrayList<>();
        for (DueCandidate candidate : batch) {
            Optional<NotificationType> type = DueReminderPolicy.decide(candidate.dueSoon(), candidate.overdue(),
                    candidate.dueDate(), candidate.assigneeToday());
            type.ifPresent(kind -> rows.add(new NewNotification(idGenerator.newId(), candidate.assigneeId(), kind, null,
                    candidate.projectId(), candidate.taskId(), null, key(kind, candidate), createdAt)));
        }
        return rows;
    }

    private static String key(NotificationType type, DueCandidate candidate) {
        return type == NotificationType.TASK_DUE_SOON
                ? NotificationKeys.dueSoon(candidate.taskId(), candidate.dueDate())
                : NotificationKeys.overdue(candidate.taskId(), candidate.dueDate());
    }
}
