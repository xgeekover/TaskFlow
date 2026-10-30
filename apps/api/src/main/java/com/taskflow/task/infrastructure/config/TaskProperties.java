package com.taskflow.task.infrastructure.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * task 설정값 ({@code application.yml} 의 {@code taskflow.task.*}). 값이 없으면 결정 로그의 기본값을 쓴다.
 *
 * <ul>
 *   <li>{@code taskflow.task.due-soon-days} — 마감 임박 범위 "오늘부터 N일 이내"(D-026a, 기본 3).</li>
 * </ul>
 */
@ConfigurationProperties("taskflow.task")
public record TaskProperties(Integer dueSoonDays) {
}
