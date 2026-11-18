package com.taskflow.attachment.application;

import java.util.List;

/**
 * 첨부 설정값 ({@code application.yml} 의 {@code taskflow.attachment.*} — infrastructure 가 만든다).
 *
 * @param maxFileSizeBytes    파일 하나의 상한(D-025 — 기본 20MB, 정확히 상한은 허용, 넘으면 413). 컨테이너(multipart 설정)도 같은 값으로
 *                            먼저 막고, 앱은 실제로 읽은 길이로 다시 확인한다.
 * @param deniedExtensions    확장자 거부 목록(설정 — 계약 최소 목록은 설정과 무관하게 늘 들어간다, {@code FileTypePolicy})
 * @param workspaceQuotaBytes 워크스페이스 첨부 용량(D-092·P8-T02 F3 — 기본 2 GiB = 2,147,483,648바이트): 그 워크스페이스의 모든
 *                            프로젝트(보관 포함)의 삭제되지 않은 첨부 바이트 합 + 올리는 파일이 이 값 이하여야 한다(정확히 이 값은 허용,
 *                            넘으면 422 {@code LIMIT_EXCEEDED}). 1바이트보다 작으면 기동하지 않는다.
 */
public record AttachmentSettings(long maxFileSizeBytes, List<String> deniedExtensions, long workspaceQuotaBytes) {

    /** D-025 기본값 20MB. */
    public static final long DEFAULT_MAX_FILE_SIZE_BYTES = 20L * 1024 * 1024;

    /** D-092 기본값 2 GiB(2,147,483,648바이트). */
    public static final long DEFAULT_WORKSPACE_QUOTA_BYTES = 2L * 1024 * 1024 * 1024;

    public AttachmentSettings {
        if (maxFileSizeBytes < 1) {
            throw new IllegalArgumentException("taskflow.attachment.max-file-size 는 1바이트 이상: " + maxFileSizeBytes);
        }
        if (workspaceQuotaBytes < 1) {
            throw new IllegalArgumentException(
                    "taskflow.attachment.workspace-quota 는 1바이트 이상: " + workspaceQuotaBytes);
        }
        deniedExtensions = deniedExtensions == null ? List.of() : List.copyOf(deniedExtensions);
    }

    /** 워크스페이스 첨부 용량은 기본값(2 GiB). */
    public AttachmentSettings(long maxFileSizeBytes, List<String> deniedExtensions) {
        this(maxFileSizeBytes, deniedExtensions, DEFAULT_WORKSPACE_QUOTA_BYTES);
    }

    public static AttachmentSettings defaults() {
        return new AttachmentSettings(DEFAULT_MAX_FILE_SIZE_BYTES, List.of(), DEFAULT_WORKSPACE_QUOTA_BYTES);
    }
}
