package com.taskflow.project.application.port;

import com.taskflow.project.application.ProjectSettings;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * {@code project_settings} 읽기·수정 영속성 포트 (스키마 명세 §2.12). 행은 프로젝트를 만들 때 {@link ProjectRepository#insertWithSettings}
 * 가 함께 만든다(1:1) — 이 포트는 만들거나 지우지 않는다.
 */
public interface ProjectSettingsRepository {

    /** 그 프로젝트의 설정 — 잠그지 않는다. 프로젝트가 없으면 비어 있다. */
    Optional<ProjectSettings> find(UUID projectId);

    /**
     * {@code enforce_transitions} 를 바꾸고(같은 값이어도) {@code version} 을 1 올린다 — {@code WHERE project_id = ? AND version = ?}
     * (D-009). 0행이면 false.
     */
    boolean updateEnforceTransitions(UUID projectId, boolean enforceTransitions, long expectedVersion,
            Instant updatedAt);
}
