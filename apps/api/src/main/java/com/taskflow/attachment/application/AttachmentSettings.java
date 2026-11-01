package com.taskflow.attachment.application;

import java.util.List;

/**
 * 첨부 설정값 ({@code application.yml} 의 {@code taskflow.attachment.*} — infrastructure 가 만든다).
 *
 * @param maxFileSizeBytes   파일 하나의 상한(D-025 — 기본 20MB, 정확히 상한은 허용, 넘으면 413). 컨테이너(multipart 설정)도 같은 값으로
 *                           먼저 막고, 앱은 실제로 읽은 길이로 다시 확인한다.
 * @param deniedExtensions   확장자 거부 목록(설정 — 계약 최소 목록은 설정과 무관하게 늘 들어간다, {@code FileTypePolicy})
 */
public record AttachmentSettings(long maxFileSizeBytes, List<String> deniedExtensions) {

    /** D-025 기본값 20MB. */
    public static final long DEFAULT_MAX_FILE_SIZE_BYTES = 20L * 1024 * 1024;

    public AttachmentSettings {
        if (maxFileSizeBytes < 1) {
            throw new IllegalArgumentException("taskflow.attachment.max-file-size 는 1바이트 이상: " + maxFileSizeBytes);
        }
        deniedExtensions = deniedExtensions == null ? List.of() : List.copyOf(deniedExtensions);
    }

    public static AttachmentSettings defaults() {
        return new AttachmentSettings(DEFAULT_MAX_FILE_SIZE_BYTES, List.of());
    }
}
