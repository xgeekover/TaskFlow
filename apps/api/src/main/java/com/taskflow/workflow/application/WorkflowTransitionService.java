package com.taskflow.workflow.application;

import com.taskflow.project.application.ProjectAccess;
import com.taskflow.project.application.ProjectAccessService;
import com.taskflow.project.application.ProjectSettings;
import com.taskflow.project.application.ProjectSettingsService;
import com.taskflow.project.domain.ProjectRole;
import com.taskflow.workflow.application.WorkflowViews.TransitionConfigView;
import com.taskflow.workflow.application.port.WorkflowStatusRepository;
import com.taskflow.workflow.application.port.WorkflowTransitionRepository;
import com.taskflow.workflow.domain.WorkflowStatus;
import com.taskflow.workflow.domain.WorkflowTransition;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 전환 규칙 조회·전체 교체 (계약 {@code getWorkflowTransitions}·{@code replaceWorkflowTransitions}, D-015·D-041 C-01, FR-148). 강제 여부는
 * 프로젝트 설정({@code project_settings.enforce_transitions} — project 소유, {@link ProjectSettingsService} 로만 읽고 쓴다), 허용 전환은
 * {@code workflow_transitions} 다. 둘을 함께 하나의 {@code version}(프로젝트 설정의 version)으로 보호한다.
 *
 * <p>교체 판정 순서: 요청만으로 판정되는 400(같은 상태 사이의 전환·목록 안 중복 — presentation) → 404 → 403(MANAGER) → 409
 * {@code PROJECT_ARCHIVED} → 409 {@code VERSION_CONFLICT} → 422 {@code INVALID_STATUS}(전환의 상태가 이 프로젝트의 활성 상태가 아님 —
 * 없음·다른 프로젝트·보관됨을 구분하지 않는다). 프로젝트 행을 {@code FOR UPDATE} 로 잠근 뒤 판정해 상태 보관(같은 잠금)과 직렬화된다 —
 * 보관되는 상태로의 전환이 끼어들지 않는다. 같은 내용으로의 교체는 변경 없이 200({@code version} 유지 — 멱등, D-055).
 */
@Service
public class WorkflowTransitionService {

    private final WorkflowTransitionRepository transitions;
    private final WorkflowStatusRepository statuses;
    private final ProjectAccessService projectAccess;
    private final ProjectSettingsService projectSettings;
    private final Clock clock;

    WorkflowTransitionService(WorkflowTransitionRepository transitions, WorkflowStatusRepository statuses,
            ProjectAccessService projectAccess, ProjectSettingsService projectSettings, Clock clock) {
        this.transitions = transitions;
        this.statuses = statuses;
        this.projectAccess = projectAccess;
        this.projectSettings = projectSettings;
        this.clock = clock;
    }

    /** 프로젝트를 읽을 수 있으면(아니면 404) 전환 규칙 — {@code enforceTransitions=false} 면 {@code transitions} 는 참고용이다. */
    @Transactional(readOnly = true)
    public TransitionConfigView get(UUID actorId, UUID projectId) {
        projectAccess.requireRead(actorId, projectId);
        return config(projectId);
    }

    /**
     * 강제 여부와 허용 전환 목록을 <b>한 번에 전체 교체</b>한다 — MANAGER, {@code version}(프로젝트 설정) 필수. 사라진 전환은 지우고 새
     * 전환만 넣는다(남는 전환의 {@code createdAt} 유지). 전환 규칙은 Task 생성과 상태 보관의 일괄 이동에는 적용하지 않는다(계약).
     *
     * @param requested 형식 검사(400)를 마친 목록 — 자기 자신으로의 전환·중복 없음
     */
    @Transactional
    public TransitionConfigView replace(UUID actorId, UUID projectId, long version, boolean enforceTransitions,
            List<WorkflowTransition> requested) {
        projectAccess.requireRole(actorId, projectId, ProjectRole.MANAGER);
        projectAccess.lockForUpdate(projectId);
        ProjectAccess access = projectAccess.requireRole(actorId, projectId, ProjectRole.MANAGER);
        if (access.archived()) {
            throw WorkflowErrors.projectArchived();
        }
        ProjectSettings settings = projectSettings.get(projectId);
        if (settings.version() != version) {
            throw WorkflowErrors.transitionsVersionConflict(settings.version());
        }
        Set<UUID> active = statuses.list(projectId, false).stream().map(WorkflowStatus::id)
                .collect(Collectors.toSet());
        for (WorkflowTransition transition : requested) {
            if (!active.contains(transition.fromStatusId()) || !active.contains(transition.toStatusId())) {
                throw WorkflowErrors.invalidStatus();
            }
        }

        Set<WorkflowTransition> wanted = new LinkedHashSet<>(requested);
        Set<WorkflowTransition> existing = new LinkedHashSet<>(transitions.list(projectId));
        if (settings.enforceTransitions() == enforceTransitions && wanted.equals(existing)) {
            return config(projectId); // 같은 내용 — version 유지(D-055)
        }
        Instant now = clock.instant();
        transitions.delete(projectId, existing.stream().filter(transition -> !wanted.contains(transition)).toList());
        transitions.insert(projectId, wanted.stream().filter(transition -> !existing.contains(transition)).toList(), now);
        if (!projectSettings.updateEnforceTransitions(projectId, enforceTransitions, version, now)) {
            throw WorkflowErrors.transitionsVersionConflict(projectSettings.get(projectId).version());
        }
        return config(projectId);
    }

    private TransitionConfigView config(UUID projectId) {
        ProjectSettings settings = projectSettings.get(projectId);
        return new TransitionConfigView(projectId, settings.version(), settings.enforceTransitions(),
                transitions.list(projectId));
    }
}
