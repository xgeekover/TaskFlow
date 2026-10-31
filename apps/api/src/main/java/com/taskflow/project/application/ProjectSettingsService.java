package com.taskflow.project.application;

import com.taskflow.project.application.port.ProjectSettingsRepository;
import com.taskflow.shared.domain.DomainException;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 프로젝트 설정 — project 의 <b>공개 application API</b> (overview §3.1 의 {@code ProjectSettingsQuery} 자리). {@code project_settings}
 * 는 project 가 소유하므로(쓰기 소유권 W1 — overview §3.4) 상위 모듈(workflow 의 전환 규칙 — D-015·D-041 C-01)은 이 API 로만 읽고
 * 바꾼다.
 *
 * <p>접근 판정·잠금을 하지 않는다 — 호출자가 먼저 {@link ProjectAccessService} 로 판정하고, 바꾸기 전에는 프로젝트 행을 배타 잠금한다
 * ({@link ProjectAccessService#lockForUpdate} — 잠금 순서 projects → 프로젝트 안의 설정 행, ADR-011 §3.4). 그러면 같은 프로젝트의
 * 설정 변경끼리, 그리고 프로젝트 행을 공유 잠금하는 Task 쓰기와 직렬화된다.
 */
@Service
public class ProjectSettingsService {

    private final ProjectSettingsRepository settings;

    public ProjectSettingsService(ProjectSettingsRepository settings) {
        this.settings = settings;
    }

    /**
     * 그 프로젝트의 설정.
     *
     * @throws DomainException 404 — 프로젝트(설정 행)가 없을 때(프로젝트와 함께 만들어지므로 정상 경로에서는 접근 판정이 먼저 404 다)
     */
    @Transactional(readOnly = true)
    public ProjectSettings get(UUID projectId) {
        return settings.find(projectId).orElseThrow(ProjectAccessService::notFound);
    }

    /**
     * 전환 규칙 강제 여부를 {@code version} 조건으로 바꾸고 {@code version} 을 1 올린다(D-009 — 같은 값이어도 올린다: 전환 목록만 바뀐
     * 교체·상태 보관에 따른 규칙 삭제도 설정 표현이 바뀐 것이다). 호출자 트랜잭션 안에서만.
     *
     * @return 0행(그 사이 다른 요청이 바꿈 — 프로젝트 행을 잠근 뒤라면 정상 경로에서는 없다)이면 false
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean updateEnforceTransitions(UUID projectId, boolean enforceTransitions, long expectedVersion,
            Instant updatedAt) {
        return settings.updateEnforceTransitions(projectId, enforceTransitions, expectedVersion, updatedAt);
    }
}
