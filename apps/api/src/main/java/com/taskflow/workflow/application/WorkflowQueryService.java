package com.taskflow.workflow.application;

import com.taskflow.project.application.ProjectAccessService;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.workflow.application.WorkflowViews.StatusRef;
import com.taskflow.workflow.application.WorkflowViews.WorkflowStatusView;
import com.taskflow.workflow.application.port.WorkflowStatusRepository;
import com.taskflow.workflow.application.spi.StatusUsageLookup;
import com.taskflow.workflow.domain.WorkflowStatus;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 워크플로 상태 조회 — 계약 {@code listWorkflowStatuses}(읽기 전용 — 상태 편집은 Phase 4) + workflow 의 <b>공개 application API</b>
 * (task 가 Task 의 상태를 정하고 검증할 때 쓴다: {@link #defaultStatus}·{@link #requireActiveStatus}).
 */
@Service
public class WorkflowQueryService {

    private final WorkflowStatusRepository statuses;
    private final ProjectAccessService projectAccess;
    private final ObjectProvider<StatusUsageLookup> usage;

    public WorkflowQueryService(WorkflowStatusRepository statuses, ProjectAccessService projectAccess,
            ObjectProvider<StatusUsageLookup> usage) {
        this.statuses = statuses;
        this.projectAccess = projectAccess;
        this.usage = usage;
    }

    /**
     * 프로젝트를 읽을 수 있으면(아니면 404) 상태 목록 — 기본은 활성만, {@code includeArchived} 면 보관된 것도. 활성 먼저 →
     * {@code position} → {@code id}. {@code taskCount} 는 상향 조회 SPI {@link StatusUsageLookup}(task 구현 — 없으면 0).
     */
    @Transactional(readOnly = true)
    public List<WorkflowStatusView> list(UUID actorId, UUID projectId, boolean includeArchived) {
        projectAccess.requireRead(actorId, projectId);
        StatusUsageLookup lookup = usage.getIfAvailable();
        Map<UUID, Integer> taskCounts = lookup == null ? Map.of() : lookup.activeTaskCountsByStatus(projectId);
        return statuses.list(projectId, includeArchived).stream()
                .map(status -> toView(status, taskCounts.getOrDefault(status.id(), 0)))
                .toList();
    }

    /**
     * 그 프로젝트의 기본 상태 — Task 를 상태 없이 만들 때(계약 {@code CreateTaskRequest.statusId} 생략). 상태 행을 공유 잠금으로 읽는다
     * (상태를 지정하는 쓰기 — ADR-011 §3.4: 상태 행 공유 잠금 → Task 행 쓰기 순서). 호출자 트랜잭션 안에서만, 권한 판정은 호출자가
     * 먼저 한다.
     *
     * @throws IllegalStateException 기본 상태가 없을 때 — 프로젝트 생성 시드(D-015)와 기본 상태 불변식이 막으므로 정상 경로에서는 없다
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public StatusRef defaultStatus(UUID projectId) {
        return statuses.findDefaultForShare(projectId).map(WorkflowQueryService::toRef)
                .orElseThrow(() -> new IllegalStateException("프로젝트에 기본 상태가 없다: " + projectId));
    }

    /**
     * 지정한 상태가 그 프로젝트의 <b>활성</b> 상태인지 확인하고 돌려준다 — 없음·다른 프로젝트·보관됨을 구분하지 않고 422
     * {@code INVALID_STATUS}(D-015·D-019, 원칙 ④ — 존재를 드러내지 않는다). 상태 행을 공유 잠금으로 읽어 상태 보관과 직렬화된다
     * (D-048 A-07 — Task 행을 쓰기 <b>전에</b> 부른다). 호출자 트랜잭션 안에서만.
     *
     * @throws DomainException 422 {@code INVALID_STATUS}
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public StatusRef requireActiveStatus(UUID projectId, UUID statusId) {
        return statuses.findActiveForShare(projectId, statusId).map(WorkflowQueryService::toRef)
                .orElseThrow(() -> new DomainException(ErrorCode.INVALID_STATUS, ErrorCode.INVALID_STATUS.defaultDetail()));
    }

    private static WorkflowStatusView toView(WorkflowStatus status, int taskCount) {
        return new WorkflowStatusView(status.id(), status.projectId(), status.category(), status.nameKo(),
                status.nameEn(), status.color(), status.position(), status.isDefault(), taskCount, status.archivedAt(),
                status.version(), status.createdAt(), status.updatedAt());
    }

    private static StatusRef toRef(WorkflowStatus status) {
        return new StatusRef(status.id(), status.projectId(), status.category(), status.nameKo(), status.nameEn(),
                status.color());
    }
}
