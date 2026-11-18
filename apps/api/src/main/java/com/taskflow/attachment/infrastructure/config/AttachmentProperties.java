package com.taskflow.attachment.infrastructure.config;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

/**
 * 첨부 설정값 ({@code application.yml} 의 {@code taskflow.attachment.*}). 값이 없으면 결정 로그의 기본값을 쓴다.
 *
 * <ul>
 *   <li>{@code max-file-size} — 파일 하나의 상한(D-025, 기본 20MB — {@code TASKFLOW_ATTACHMENT_MAX_FILE_SIZE}). 정확히 상한은 허용.</li>
 *   <li>{@code denied-extensions} — 확장자 거부 목록(계약 "전체 목록은 서버 설정"). 계약에 적힌 최소 목록은 이 설정과 상관없이 늘
 *       거부한다({@code FileTypePolicy.MINIMUM_DENIED_EXTENSIONS}) — 설정은 더할 수만 있다.</li>
 *   <li>{@code workspace-quota} — 워크스페이스 첨부 용량(D-092·P8-T02 F3, 기본 2GB = 2 GiB — {@code TASKFLOW_ATTACHMENT_WORKSPACE_QUOTA}).
 *       정확히 상한은 허용. 1바이트보다 작으면 기동하지 않는다({@code AttachmentSettings}).</li>
 * </ul>
 */
@ConfigurationProperties("taskflow.attachment")
public record AttachmentProperties(DataSize maxFileSize, List<String> deniedExtensions, DataSize workspaceQuota) {
}
