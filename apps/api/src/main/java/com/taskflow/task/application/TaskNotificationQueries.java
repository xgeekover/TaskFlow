package com.taskflow.task.application;

import com.taskflow.task.application.port.TaskQueryRepository;
import com.taskflow.task.application.port.TaskQueryRepository.DueCandidateRow;
import com.taskflow.task.domain.TaskPolicies;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * notification 이 쓰는 Task 조회 — task 의 공개 application API (P6-T03, ADR-012 §3.3·§3.6·§3.7). 상위 모듈은 Task 데이터를 task 의
 * 공개 API 로 읽는다(milestone 의 {@code TaskMilestoneStatistics} 선례 — D-064). 판정식(끝나지 않음·지연·임박 — D-015·D-026a)과
 * {@code dueSoonDays} 설정은 task 한 곳에 둔다({@link TaskPolicies}·{@link TaskSettings}) — 대시보드·Task 요약·알림이 같은 규칙을 쓴다.
 *
 * <p>권한 판정은 하지 않는다 — 알림은 생성 때가 아니라 <b>조회 때</b> 접근 가능한 프로젝트로 거른다(ADR-012 §3.3·§3.7). 모든 메서드의
 * SQL 수는 묶음 크기와 무관하다(N+1 없음). 호출자 트랜잭션이 있으면 그 안에서(같은 트랜잭션의 미커밋 행도 보인다), 없으면 읽기 전용
 * 트랜잭션으로.
 */
@Service
public class TaskNotificationQueries {

    private final TaskQueryRepository queries;
    private final TaskSettings settings;

    TaskNotificationQueries(TaskQueryRepository queries, TaskSettings settings) {
        this.queries = queries;
        this.settings = settings;
    }

    /**
     * 알림 표시용 Task 요약과 그 프로젝트(계약 {@code Notification.task} = {@code TaskRef}, {@code project} = {@code ProjectRef}).
     * 상태 카테고리는 <b>코드 문자열</b>({@code NOT_STARTED}·{@code IN_PROGRESS}·{@code DONE}·{@code CANCELLED})로 준다 — 카테고리 enum 은
     * workflow 모듈의 것이고 notification 은 workflow 에 의존할 수 없다(AR-07 허용 목록, {@code TimelineMilestoneView.status} 와 같은 방식).
     *
     * @param archived Task 가 보관됐는가
     */
    public record TaskReference(UUID taskId, String title, String statusCategory, boolean archived, UUID projectId,
            String projectName, UUID workspaceId) {

        public TaskReference {
            Objects.requireNonNull(taskId, "taskId");
            Objects.requireNonNull(title, "title");
            Objects.requireNonNull(statusCategory, "statusCategory");
            Objects.requireNonNull(projectId, "projectId");
        }
    }

    /**
     * 댓글 알림({@code TASK_COMMENTED})의 수신자 재료 — 담당자와 참여자(D-020: 둘은 겹칠 수 있다).
     *
     * @param assigneeId     담당자 또는 null
     * @param participantIds 참여자({@code id} 순)
     */
    public record TaskAudience(UUID assigneeId, List<UUID> participantIds) {

        public TaskAudience {
            participantIds = List.copyOf(participantIds);
        }

        /** 담당자 + 참여자, 중복 없이(담당자 먼저 → 참여자 {@code id} 순). */
        public Set<UUID> members() {
            Set<UUID> members = new LinkedHashSet<>();
            if (assigneeId != null) {
                members.add(assigneeId);
            }
            members.addAll(participantIds);
            return members;
        }
    }

    /**
     * 마감 알림 후보 한 건 — {@code assigneeToday} 는 <b>담당자 시간대</b>({@code users.time_zone})로 본 {@code now} 의 날짜(D-007),
     * {@code dueSoon}·{@code overdue} 는 그 오늘로 판정한 Task 요약과 같은 규칙({@code TaskPolicies.isDueSoon}·{@code isOverdue} —
     * 둘은 동시에 참이 아니다, 둘 다 거짓일 수 있다).
     */
    public record DueCandidate(UUID taskId, UUID projectId, UUID assigneeId, LocalDate dueDate, LocalDate assigneeToday,
            boolean dueSoon, boolean overdue) {

        public DueCandidate {
            Objects.requireNonNull(taskId, "taskId");
            Objects.requireNonNull(projectId, "projectId");
            Objects.requireNonNull(assigneeId, "assigneeId");
            Objects.requireNonNull(dueDate, "dueDate");
            Objects.requireNonNull(assigneeToday, "assigneeToday");
            if (dueSoon && overdue) {
                throw new IllegalArgumentException("임박과 지연은 동시에 참이 아니다");
            }
        }
    }

    /** Task ID 묶음의 요약 + 프로젝트(보관된 Task·프로젝트 포함) — 없는 ID 는 빠진다. 한 문장(묶음이 비면 문장 없음). */
    @Transactional(readOnly = true)
    public Map<UUID, TaskReference> references(Collection<UUID> taskIds) {
        Map<UUID, TaskReference> references = new LinkedHashMap<>();
        queries.references(new LinkedHashSet<>(taskIds)).forEach((id, row) -> references.put(id, new TaskReference(
                row.id(), row.title(), row.statusCategory().name(), row.archivedAt() != null, row.projectId(),
                row.projectName(), row.workspaceId())));
        return references;
    }

    /** 그 프로젝트의 그 Task 의 담당자·참여자 — 그 프로젝트에 없는 Task 면 비어 있다. 두 문장. */
    @Transactional(readOnly = true)
    public Optional<TaskAudience> audience(UUID projectId, UUID taskId) {
        return queries.audience(projectId, taskId)
                .map(row -> new TaskAudience(row.assigneeId(), row.participantIds()));
    }

    /**
     * 마감 알림 후보(ADR-012 §3.6 ①②) — 보관되지 않은 Task·프로젝트, 끝나지 않은 카테고리, 담당자 있음, {@code dueFrom ≤ dueDate ≤
     * dueTo}. Task {@code id} 오름차순으로 {@code afterTaskId} 다음부터 최대 {@code limit} 건(청크 — 다음 청크는 마지막 {@code taskId}
     * 를 넘긴다). 한 문장.
     *
     * @param now 담당자마다 "오늘"을 정할 순간(작업 실행 시각)
     */
    @Transactional(readOnly = true)
    public List<DueCandidate> dueCandidates(Instant now, LocalDate dueFrom, LocalDate dueTo, UUID afterTaskId,
            int limit) {
        Objects.requireNonNull(now, "now");
        if (limit < 1 || dueFrom.isAfter(dueTo)) {
            throw new IllegalArgumentException("limit ≥ 1, dueFrom ≤ dueTo: " + limit + " " + dueFrom + ".." + dueTo);
        }
        return queries.dueCandidates(dueFrom, dueTo, afterTaskId, limit).stream().map(row -> candidate(row, now))
                .toList();
    }

    private DueCandidate candidate(DueCandidateRow row, Instant now) {
        LocalDate today = LocalDate.ofInstant(now, TaskCounting.zoneOrDefault(row.assigneeTimeZone()));
        return new DueCandidate(row.taskId(), row.projectId(), row.assigneeId(), row.dueDate(), today,
                TaskPolicies.isDueSoon(row.dueDate(), row.statusCategory(), today, settings.dueSoonDays()),
                TaskPolicies.isOverdue(row.dueDate(), row.statusCategory(), today));
    }
}
