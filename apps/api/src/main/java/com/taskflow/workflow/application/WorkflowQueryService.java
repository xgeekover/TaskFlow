package com.taskflow.workflow.application;

import com.taskflow.project.application.ProjectAccessService;
import com.taskflow.shared.domain.DomainException;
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
 * 워크플로 상태 조회 — 계약 {@code listWorkflowStatuses}(상태 편집은 {@link WorkflowStatusService}) + workflow 의 <b>공개 application
 * API</b>(task 가 Task 의 상태를 정하고 검증할 때 쓴다: {@link #defaultStatus}·{@link #requireActiveStatus}). 두 API 는 상태 행
 * <b>한 행만</b> 공유 잠금한다 — 상태 보관(상태 행 배타 잠금)과 지정 쓰기가 직렬화되고(D-048 A-07), 다른 상태 행의 배타 잠금은 기다리지
 * 않는다(D-059). 요청이 준 상태 ID 는 잠그기 <b>전에</b> 이 프로젝트의 것인지 본다 — 다른 프로젝트·워크스페이스의 상태 행 잠금도
 * 기다리지 않는다(D-071).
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
     * 프로젝트를 읽을 수 있으면(아니면 404) <b>활성</b> 상태 — {@link #list}{@code (actorId, projectId, false)} 와 같은 상태·같은 순서
     * ({@code position} → {@code id})이지만 상태별 Task 수를 세지 않는다(D-090: 수가 필요 없는 호출자 — 프로젝트 대시보드는 수를 task 의
     * 집계 한 문장으로 따로 센다). 문장은 접근 판정 + 상태 목록 한 문장(상태 수와 무관).
     */
    @Transactional(readOnly = true)
    public List<StatusRef> activeStatuses(UUID actorId, UUID projectId) {
        projectAccess.requireRead(actorId, projectId);
        return statuses.list(projectId, false).stream().map(WorkflowQueryService::toRef).toList();
    }

    /**
     * 그 프로젝트의 기본 상태 — Task 를 상태 없이 만들 때(계약 {@code CreateTaskRequest.statusId} 생략)와 복원할 Task 의 상태가 보관됐을
     * 때(D-046). 기본 상태 행 하나만 공유 잠금으로 읽는다(상태를 지정하는 쓰기 — ADR-011 §3.4: 상태 행 공유 잠금 → Task 행 쓰기 순서,
     * D-059: 다른 상태 행을 잠그며 훑지 않는다). 호출자 트랜잭션 안에서만, 권한 판정은 호출자가 먼저 한다.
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
     * (D-048 A-07 — Task 행을 쓰기 <b>전에</b> 부른다). 호출자 트랜잭션 안에서만. Task 의 생성·수정·상태 변경({@code statusId})과 상태
     * 보관의 대체 상태({@link WorkflowStatusService#archive})가 이것을 쓴다.
     *
     * <p><b>소속은 잠그기 전에</b> 잠그지 않는 읽기로 판정한다(D-071 — D-069 P5-S-02 와 같은 종류): 요청의 ID 를 그대로 공유 잠금하면
     * 기본 키로 남의 상태 행을 찾아 잠금을 요청한 뒤에 프로젝트로 거르므로, 다른 워크스페이스에서 그 상태를 수정·보관하는 동안(행 배타
     * 잠금) 기다렸다(그 상태가 있고 지금 쓰이는 중이라는 오라클). 상태는 프로젝트를 옮기지도 지워지지도 않으므로 사전 판정이 소속의 최종
     * 판정이고, 잠금은 확인된(= 이 프로젝트의) 상태 한 행만 한다. 보관 여부는 잠근 값으로 판정한다(A-07 — 사전 판정은 보관 전의 값을 볼
     * 수 있다).
     *
     * @throws DomainException 422 {@code INVALID_STATUS}
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public StatusRef requireActiveStatus(UUID projectId, UUID statusId) {
        if (statuses.findProjectId(statusId).filter(projectId::equals).isEmpty()) {
            throw WorkflowErrors.invalidStatus();
        }
        return statuses.findActiveForShare(projectId, statusId).map(WorkflowQueryService::toRef)
                .orElseThrow(WorkflowErrors::invalidStatus);
    }

    private static WorkflowStatusView toView(WorkflowStatus status, int taskCount) {
        return WorkflowStatusService.view(status, taskCount);
    }

    private static StatusRef toRef(WorkflowStatus status) {
        return new StatusRef(status.id(), status.projectId(), status.category(), status.nameKo(), status.nameEn(),
                status.color());
    }
}
