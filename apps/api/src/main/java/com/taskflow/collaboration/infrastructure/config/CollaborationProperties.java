package com.taskflow.collaboration.infrastructure.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

/**
 * collaboration 설정값 ({@code application.yml} 의 {@code taskflow.collaboration.*}). 값이 없으면 결정 로그의 기본값을 쓴다.
 *
 * <ul>
 *   <li>{@code reply-preview-size} — 댓글 목록이 스레드마다 싣는 대댓글 수(D-080 응답 상한, 기본 5 — 환경 변수
 *       {@code TASKFLOW_COLLABORATION_REPLYPREVIEWSIZE}). 범위 밖이면 기동하지 않는다({@code CommentSettings}).</li>
 *   <li>{@code reply-preview-bytes} — 댓글 목록 한 응답에 싣는 대댓글 본문의 바이트 합 상한(D-106 바이트 응답 상한, 기본 1 MiB —
 *       {@code DataSize} 표기 {@code 1MB} = 1,048,576바이트, 단위 없는 숫자는 바이트, 환경 변수
 *       {@code TASKFLOW_COLLABORATION_REPLYPREVIEWBYTES}). 64 KiB ~ 16 MiB 밖이면 기동하지 않는다({@code CommentSettings}).</li>
 * </ul>
 */
@ConfigurationProperties("taskflow.collaboration")
public record CollaborationProperties(Integer replyPreviewSize, DataSize replyPreviewBytes) {
}
