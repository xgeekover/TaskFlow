package com.taskflow.project.application;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * 프로젝트 설정 한 행 ({@code project_settings} — 스키마 명세 §2.12, 프로젝트와 1:1). project 의 공개 조회 결과다 — workflow 가 전환
 * 규칙(계약 {@code WorkflowTransitionConfig})의 강제 여부와 {@code version} 으로 쓴다(D-015·D-041 C-01).
 *
 * @param enforceTransitions true 면 {@code workflow_transitions} 에 있는 전환만 허용(D-015, 기본 false)
 * @param version            낙관적 잠금(D-009) — 전환 규칙 전체 교체 요청의 {@code version}
 */
public record ProjectSettings(UUID projectId, boolean enforceTransitions, long version, Instant updatedAt) {

    public ProjectSettings {
        Objects.requireNonNull(projectId, "projectId");
        Objects.requireNonNull(updatedAt, "updatedAt");
        if (version < 0) {
            throw new IllegalArgumentException("version ≥ 0: " + version);
        }
    }
}
