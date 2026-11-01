package com.taskflow.workflow.application;

import com.taskflow.project.application.ProjectAccess;
import com.taskflow.project.application.ProjectAccessService;
import com.taskflow.project.application.ProjectSettings;
import com.taskflow.project.application.ProjectSettingsService;
import com.taskflow.project.domain.ProjectRole;
import com.taskflow.shared.domain.IdGenerator;
import com.taskflow.shared.domain.Texts;
import com.taskflow.workflow.application.WorkflowViews.WorkflowStatusView;
import com.taskflow.workflow.application.event.WorkflowStatusArchiving;
import com.taskflow.workflow.application.port.WorkflowStatusRepository;
import com.taskflow.workflow.application.port.WorkflowTransitionRepository;
import com.taskflow.workflow.application.spi.StatusUsageLookup;
import com.taskflow.workflow.domain.StatusCategory;
import com.taskflow.workflow.domain.WorkflowPolicies;
import com.taskflow.workflow.domain.WorkflowStatus;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 워크플로 상태 추가·수정·보관 (계약 {@code createWorkflowStatus}·{@code updateWorkflowStatus}·{@code archiveWorkflowStatus},
 * D-015·D-015a·D-046·D-048 A-07·A-23, FR-145~FR-150).
 *
 * <h2>판정 순서 (README §2.2)</h2>
 * 요청만으로 판정되는 400(생성의 {@code isDefault} + DONE/CANCELLED, 보관의 자기 자신 대체 — presentation) → 상태 없음·프로젝트를 읽을 수
 * 없음 404(같은 본문 — 경로에 프로젝트가 없는 {@code /workflow-statuses/{statusId}} 는 상태의 프로젝트로 판정) → 역할 403(MANAGER —
 * 워크스페이스 OWNER·ADMIN 은 암묵적 MANAGER) → 보관된 프로젝트 409 {@code PROJECT_ARCHIVED} → (수정) 보관된 상태 409
 * {@code STATUS_ARCHIVED} / (보관) 이미 보관이면 변경 없이 200(멱등 — version 검사 없음) → {@code version} 409 → 422.
 *
 * <h2>잠금 (ADR-011 §3.4)</h2>
 * 셋 다 프로젝트 행을 {@code FOR UPDATE} 로 잠근 뒤 판정한다 — 기본 상태 정확히 1개·활성 상태 최소 1개·활성 30개(집합 규칙)와 형제의
 * 위치 다시 매기기가 같은 프로젝트의 상태 쓰기끼리 직렬화되고, 프로젝트 행을 공유 잠금하는 Task 쓰기({@code requireWritable})와도
 * 직렬화된다. 그다음 바꿀 상태 행 {@code FOR UPDATE}, (보관) 대체 상태 행 공유 잠금, 그다음 Task 행(보관 이벤트 구독자) 순서다 — 상태
 * 행은 어느 경로에서도 Task 행보다 먼저 잠긴다. 상태를 지정하는 쓰기(Task 생성·상태 변경·복원)는 상태 행을 공유 잠금으로 다시 읽는다
 * (D-048 A-07 의 짝 — {@link WorkflowQueryService}). 요청이 준 대체 상태는 그 판정({@link WorkflowQueryService#requireActiveStatus})을
 * 그대로 쓴다 — 이 프로젝트의 상태인지 잠그기 전에 보므로 남의 상태 행 잠금을 기다리지 않는다(D-071).
 *
 * <h2>위치</h2>
 * 활성 상태의 {@code position} 은 조밀한 0..n-1 로 유지한다 — 끼우기·옮기기·보관마다 나머지를 다시 매기되 그 상태들의 {@code version} 은
 * 그대로다(계약 README §5). 바뀌는 것이 없는 수정(같은 값)은 {@code version}·{@code updatedAt} 을 그대로 둔다(D-055).
 */
@Service
public class WorkflowStatusService {

    /**
     * 생성 요청(계약 {@code CreateWorkflowStatusRequest}) — 형식 검사(400)는 끝났다. 이름은 앞뒤 공백을 지워 저장한다.
     *
     * @param position 목표 위치 — null 이거나 개수보다 크면 맨 뒤
     */
    public record NewStatus(StatusCategory category, String nameKo, String nameEn, String color, Integer position,
            boolean isDefault) {

        public NewStatus {
            Objects.requireNonNull(category, "category");
            Objects.requireNonNull(nameKo, "nameKo");
            Objects.requireNonNull(nameEn, "nameEn");
        }
    }

    /**
     * 수정 요청(계약 {@code UpdateWorkflowStatusRequest}) — 보낸 항목만 바뀐다. 이름·위치는 nullable 이 아니라 null 이면 "보내지 않음",
     * 색은 nullable 이라 {@code colorSent} 로 생략과 null(기본 색)을 가른다. {@code makeDefault} 는 {@code isDefault: true} 를 보냈는가
     * (해제는 보낼 수 없다 — 다른 상태를 기본으로 지정한다).
     */
    public record StatusChange(long version, String nameKo, String nameEn, boolean colorSent, String color,
            Integer position, boolean makeDefault) {
    }

    private final WorkflowStatusRepository statuses;
    private final WorkflowTransitionRepository transitions;
    private final WorkflowQueryService workflowQuery;
    private final ProjectAccessService projectAccess;
    private final ProjectSettingsService projectSettings;
    private final ObjectProvider<StatusUsageLookup> usage;
    private final ApplicationEventPublisher events;
    private final IdGenerator idGenerator;
    private final Clock clock;

    WorkflowStatusService(WorkflowStatusRepository statuses, WorkflowTransitionRepository transitions,
            WorkflowQueryService workflowQuery, ProjectAccessService projectAccess,
            ProjectSettingsService projectSettings, ObjectProvider<StatusUsageLookup> usage,
            ApplicationEventPublisher events, IdGenerator idGenerator, Clock clock) {
        this.statuses = statuses;
        this.transitions = transitions;
        this.workflowQuery = workflowQuery;
        this.projectAccess = projectAccess;
        this.projectSettings = projectSettings;
        this.usage = usage;
        this.events = events;
        this.idGenerator = idGenerator;
        this.clock = clock;
    }

    // ── 생성 ─────────────────────────────────────────────────────────────────────

    /**
     * 추가 — MANAGER. 판정 순서: 404 → 403 → 409 {@code PROJECT_ARCHIVED} → 활성 30개 422 {@code LIMIT_EXCEEDED}(보관된 상태는 세지
     * 않는다). {@code isDefault} 면 이전 기본 상태를 먼저 해제한다(그 {@code version} 증가 — 부분 유니크가 "해제 → 지정" 순서를 요구한다,
     * 스키마 명세 §2.14). 목표 위치 뒤의 형제를 한 칸씩 민다.
     */
    @Transactional
    public WorkflowStatusView create(UUID actorId, UUID projectId, NewStatus draft) {
        lockProjectForStatusWrite(actorId, projectId);
        List<WorkflowStatus> active = statuses.list(projectId, false);
        WorkflowPolicies.requireBelowActiveLimit(active.size());

        Instant now = clock.instant();
        UUID id = idGenerator.newId();
        int index = WorkflowPolicies.insertionIndex(draft.position(), active.size());
        if (draft.isDefault()) {
            clearDefault(active, id, now);
        }
        renumberSiblings(projectId, active, WorkflowPolicies.placed(ids(active), id, index), id);
        statuses.insert(new WorkflowStatus(id, projectId, draft.category(), Texts.strip(draft.nameKo()),
                Texts.strip(draft.nameEn()), index, draft.color(), draft.isDefault(), null, 0, now, now));
        return view(reload(projectId, id), 0);
    }

    // ── 수정 ─────────────────────────────────────────────────────────────────────

    /**
     * 수정 — MANAGER, {@code version} 필수. 판정 순서: 404 → 403 → 409 {@code PROJECT_ARCHIVED} → 409 {@code STATUS_ARCHIVED} → 409
     * {@code VERSION_CONFLICT} → 422 {@code INVALID_DEFAULT_STATUS}(저장된 DONE/CANCELLED 를 기본으로 — 원칙 ②). 카테고리는 바꿀 수
     * 없다(요청 스키마에 없어 400 — D-015a).
     */
    @Transactional
    public WorkflowStatusView update(UUID actorId, UUID statusId, StatusChange change) {
        UUID projectId = locate(actorId, statusId);
        lockProjectForStatusWrite(actorId, projectId);
        WorkflowStatus current = statuses.lockById(projectId, statusId).orElseThrow(WorkflowErrors::statusNotFound);
        if (current.archived()) {
            throw WorkflowErrors.statusArchived();
        }
        if (current.version() != change.version()) {
            throw WorkflowErrors.statusVersionConflict(current.version());
        }
        if (change.makeDefault()) {
            WorkflowPolicies.requireCanBeDefault(current.category());
        }

        List<WorkflowStatus> active = statuses.list(projectId, false);
        WorkflowStatus next = current;
        if (change.nameKo() != null || change.nameEn() != null) {
            next = next.withNames(change.nameKo() != null ? Texts.strip(change.nameKo()) : current.nameKo(),
                    change.nameEn() != null ? Texts.strip(change.nameEn()) : current.nameEn());
        }
        if (change.colorSent()) {
            next = next.withColor(change.color());
        }
        List<UUID> order = ids(active);
        if (change.position() != null) {
            order = WorkflowPolicies.placed(order, statusId,
                    WorkflowPolicies.moveIndex(change.position(), active.size()));
            next = next.withPosition(order.indexOf(statusId));
        }
        boolean becomesDefault = change.makeDefault() && !current.isDefault();
        if (becomesDefault) {
            next = next.withDefault(true);
        }
        if (next.sameContentAs(current)) {
            return view(current, taskCount(projectId, statusId)); // 같은 값 — version·updatedAt 유지(D-055)
        }

        Instant now = clock.instant();
        if (becomesDefault) {
            clearDefault(active, statusId, now);
        }
        if (!statuses.update(next, current.version(), now)) {
            throw conflictAfterLock(projectId, statusId);
        }
        if (change.position() != null) {
            renumberSiblings(projectId, active, order, statusId);
        }
        return view(reload(projectId, statusId), taskCount(projectId, statusId));
    }

    // ── 보관 ─────────────────────────────────────────────────────────────────────

    /**
     * 보관(대체 상태 지정) — MANAGER, {@code version} 필수, 이미 보관이면 변경 없이 200(멱등). 판정 순서: 404 → 403 → 409
     * {@code PROJECT_ARCHIVED} → (멱등 200) → 409 {@code VERSION_CONFLICT} → 422 {@code LAST_ACTIVE_STATUS} → 422
     * {@code INVALID_DEFAULT_STATUS} → 대체 상태가 이 프로젝트의 다른 활성 상태가 아니면 422 {@code INVALID_STATUS} → 보관되지 않은 Task 가
     * 남았는데 대체 상태가 없으면 422 {@code STATUS_REPLACEMENT_REQUIRED}.
     *
     * <p>그다음 {@link WorkflowStatusArchiving} 을 발행한다(보관 UPDATE <b>전</b> — task 가 보관되지 않은 Task 를 아직 활성인 대체 상태로
     * 옮긴다: 전환 규칙 미적용, Task 마다 {@code version}·{@code completedAt}·활동 이력 {@code cause = STATUS_ARCHIVED}. 보관된 Task 는
     * 원래 상태 그대로 — D-046) → 상태 보관 → 이 상태가 들어간 전환 규칙 행 삭제(있었으면 프로젝트 설정 {@code version} 증가 — 전환 규칙
     * 표현이 바뀌었다) → 남은 활성 상태의 위치를 다시 매긴다. 한 트랜잭션이라 어느 단계가 실패해도 전부 되돌려진다.
     */
    @Transactional
    public WorkflowStatusView archive(UUID actorId, UUID statusId, long version, UUID replacementStatusId) {
        UUID projectId = locate(actorId, statusId);
        lockProjectForStatusWrite(actorId, projectId);
        WorkflowStatus current = statuses.lockById(projectId, statusId).orElseThrow(WorkflowErrors::statusNotFound);
        if (current.archived()) {
            return view(current, taskCount(projectId, statusId));
        }
        if (current.version() != version) {
            throw WorkflowErrors.statusVersionConflict(current.version());
        }
        List<WorkflowStatus> active = statuses.list(projectId, false);
        WorkflowPolicies.requireArchivable(current, active.size());
        if (statusId.equals(replacementStatusId)) {
            throw new IllegalArgumentException("자기 자신을 대체 상태로 — presentation 이 400 으로 먼저 거른다");
        }
        if (replacementStatusId != null) {
            // 이 프로젝트의 다른 활성 상태여야 한다 — 소속을 잠그기 전에 본 뒤 그 한 행만 공유 잠금(422 INVALID_STATUS — D-071)
            workflowQuery.requireActiveStatus(projectId, replacementStatusId);
        }
        if (replacementStatusId == null && taskCount(projectId, statusId) > 0) {
            throw WorkflowErrors.replacementRequired();
        }

        Instant now = clock.instant();
        events.publishEvent(new WorkflowStatusArchiving(projectId, statusId, replacementStatusId, actorId));
        if (!statuses.update(current.archive(now), current.version(), now)) {
            throw conflictAfterLock(projectId, statusId);
        }
        if (transitions.deleteInvolving(projectId, statusId) > 0) {
            touchTransitionSettings(projectId, now);
        }
        List<WorkflowStatus> remaining = active.stream().filter(status -> !status.id().equals(statusId)).toList();
        renumberSiblings(projectId, remaining, ids(remaining), statusId);
        return view(reload(projectId, statusId), taskCount(projectId, statusId));
    }

    // ── 내부 ─────────────────────────────────────────────────────────────────────

    /** 상태의 프로젝트를 찾고 그 프로젝트를 읽을 수 있는지 본다 — 둘 중 하나라도 아니면 같은 404(존재를 숨김). */
    private UUID locate(UUID actorId, UUID statusId) {
        UUID projectId = statuses.findProjectId(statusId).orElseThrow(WorkflowErrors::statusNotFound);
        if (projectAccess.access(actorId, projectId).isEmpty()) {
            throw WorkflowErrors.statusNotFound();
        }
        return projectId;
    }

    /**
     * 상태 쓰기의 공통 앞부분: 404 → 403(MANAGER) → 프로젝트 행 배타 잠금 → 다시 판정 → 보관 409 {@code PROJECT_ARCHIVED}. 잠근 뒤의
     * 읽기가 최신 커밋을 본다(READ COMMITTED — D-042).
     */
    private ProjectAccess lockProjectForStatusWrite(UUID actorId, UUID projectId) {
        projectAccess.requireRole(actorId, projectId, ProjectRole.MANAGER);
        projectAccess.lockForUpdate(projectId);
        ProjectAccess access = projectAccess.requireRole(actorId, projectId, ProjectRole.MANAGER);
        if (access.archived()) {
            throw WorkflowErrors.projectArchived();
        }
        return access;
    }

    /** 지금 기본 상태(들 — 정상이면 하나)를 해제한다({@code version} 증가). 새 기본 상태를 쓰기 <b>전에</b> 부른다. */
    private void clearDefault(List<WorkflowStatus> active, UUID newDefaultId, Instant now) {
        for (WorkflowStatus status : active) {
            if (status.isDefault() && !status.id().equals(newDefaultId)) {
                if (!statuses.update(status.withDefault(false), status.version(), now)) {
                    throw conflictAfterLock(status.projectId(), status.id());
                }
            }
        }
    }

    /**
     * 새 순서대로 형제의 {@code position} 을 0.. 으로 다시 매긴다 — {@code self}(이 요청이 직접 쓰는 상태)는 빼고, 값이 바뀌는 것만.
     * 형제의 {@code version} 은 그대로다(계약 README §5).
     */
    private void renumberSiblings(UUID projectId, List<WorkflowStatus> current, List<UUID> order, UUID self) {
        Map<UUID, Integer> positions = new LinkedHashMap<>();
        current.forEach(status -> positions.put(status.id(), status.position()));
        Map<UUID, Integer> changes = new LinkedHashMap<>();
        for (int index = 0; index < order.size(); index++) {
            UUID id = order.get(index);
            Integer position = positions.get(id);
            if (!id.equals(self) && (position == null || position != index)) {
                changes.put(id, index);
            }
        }
        if (!changes.isEmpty()) {
            statuses.updatePositions(projectId, changes);
        }
    }

    /** 상태 보관이 전환 규칙 행을 지웠다 — 강제 여부는 그대로 두고 프로젝트 설정 {@code version} 만 올린다(프로젝트 행 잠금 아래). */
    private void touchTransitionSettings(UUID projectId, Instant now) {
        ProjectSettings settings = projectSettings.get(projectId);
        if (!projectSettings.updateEnforceTransitions(projectId, settings.enforceTransitions(), settings.version(),
                now)) {
            throw new IllegalStateException("프로젝트 행을 잠근 뒤 읽은 설정 version 이 바뀌었다: " + projectId);
        }
    }

    private int taskCount(UUID projectId, UUID statusId) {
        StatusUsageLookup lookup = usage.getIfAvailable();
        return lookup == null ? 0 : lookup.activeTaskCountsByStatus(projectId).getOrDefault(statusId, 0);
    }

    private WorkflowStatus reload(UUID projectId, UUID statusId) {
        return statuses.lockById(projectId, statusId)
                .orElseThrow(() -> new IllegalStateException("방금 쓴 상태가 없다: " + statusId));
    }

    /** 잠금을 쥔 뒤의 버전 조건 UPDATE 가 0행 — 정상 경로에서는 오지 않는다(방어). 최신 version 으로 409 또는 404. */
    private RuntimeException conflictAfterLock(UUID projectId, UUID statusId) {
        return statuses.lockById(projectId, statusId)
                .<RuntimeException>map(latest -> WorkflowErrors.statusVersionConflict(latest.version()))
                .orElseGet(WorkflowErrors::statusNotFound);
    }

    private static List<UUID> ids(List<WorkflowStatus> statuses) {
        return statuses.stream().map(WorkflowStatus::id).toList();
    }

    static WorkflowStatusView view(WorkflowStatus status, int taskCount) {
        return new WorkflowStatusView(status.id(), status.projectId(), status.category(), status.nameKo(),
                status.nameEn(), status.color(), status.position(), status.isDefault(), taskCount, status.archivedAt(),
                status.version(), status.createdAt(), status.updatedAt());
    }
}
