package com.taskflow.workflow.application;

import com.taskflow.project.application.ProjectSettingsService;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.workflow.application.port.WorkflowTransitionRepository;
import com.taskflow.workflow.domain.WorkflowTransition;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 상태 전환 규칙 판정 — workflow 의 <b>공개 application API</b>(overview §3.1 {@code TransitionPolicy.assertAllowed}). task 가 사용자의
 * 상태 변경(계약 {@code updateTask} 의 {@code statusId}, Phase 5 {@code changeTaskStatus})에서 부른다. Task 생성과 상태 보관의 일괄
 * 이동에는 적용하지 않는다(계약 — 호출하지 않는다).
 *
 * <p>호출자 트랜잭션 안에서만 — 호출자가 프로젝트 행을 공유 잠금한 채({@code requireWritable}) 부르므로 전환 규칙 교체(프로젝트 행 배타
 * 잠금)와 직렬화되어, 판정하는 동안 규칙이 바뀌지 않는다.
 */
@Service
public class TransitionPolicy {

    private final ProjectSettingsService projectSettings;
    private final WorkflowTransitionRepository transitions;

    TransitionPolicy(ProjectSettingsService projectSettings, WorkflowTransitionRepository transitions) {
        this.projectSettings = projectSettings;
        this.transitions = transitions;
    }

    /**
     * {@code enforceTransitions=false}(기본)면 모든 전환을, {@code true} 면 등록된 (from → to) 전환만 허용한다(D-015). 같은 상태로의
     * "전환"은 변경이 아니라 판정하지 않는다.
     *
     * @throws DomainException 422 {@code TRANSITION_NOT_ALLOWED}
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void assertAllowed(UUID projectId, UUID fromStatusId, UUID toStatusId) {
        if (fromStatusId.equals(toStatusId) || !projectSettings.get(projectId).enforceTransitions()) {
            return;
        }
        if (!transitions.exists(projectId, new WorkflowTransition(fromStatusId, toStatusId))) {
            throw WorkflowErrors.transitionNotAllowed();
        }
    }
}
