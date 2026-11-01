package com.taskflow.attachment.infrastructure.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 첨부 바이너리 저장소 ({@code application.yml} 의 {@code taskflow.storage.*}, D-036 {@code TASKFLOW_STORAGE_DIR}).
 *
 * @param dir 로컬 파일 시스템 저장소 루트 — 웹 루트·정적 서빙 경로 밖. 개발 기본 {@code ./data/attachments}(git 이 무시), 운영은 필수
 *            (기본값 없음 — {@code ProductionSettingsInitializer})
 */
@ConfigurationProperties("taskflow.storage")
public record StorageProperties(String dir) {
}
