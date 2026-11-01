package com.taskflow.attachment.domain;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 바이트로 판별한 파일 형식 — <b>허용 목록 그 자체</b>다(D-025·D-050, ADR-008 §3.4 표). {@link FileKindDetector} 는 이 값 중 하나를
 * 돌려주거나 "모름"(허용 목록 밖 → 415 {@code FILE_TYPE_NOT_ALLOWED})을 돌려준다.
 *
 * <p>저장하는 {@code content_type} 은 소문자·매개변수 없는 MIME 이다(DB CHECK {@code ck_attachments__content_type_format}, 계약
 * {@code Attachment.contentType} 최대 127자, D-073 — {@code ; charset=utf-8} 은 저장값이 아니다). 텍스트는 바이트로 {@code text/plain}·
 * {@code text/csv} 를 가를 수 없어 확장자가 정한다({@link FileTypePolicy}).
 */
public enum FileKind {
    PNG("image/png", true),
    JPEG("image/jpeg", true),
    GIF("image/gif", true),
    WEBP("image/webp", true),
    PDF("application/pdf", false),
    DOCX("application/vnd.openxmlformats-officedocument.wordprocessingml.document", false),
    XLSX("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", false),
    PPTX("application/vnd.openxmlformats-officedocument.presentationml.presentation", false),
    ZIP("application/zip", false),
    /** 시그니처가 없고 전체가 유효한 UTF-8 이며 NUL 바이트가 없다 — {@code .txt}(text/plain)·{@code .csv}(text/csv). */
    TEXT(null, false);

    /** 미리보기(인라인)를 허용하는 래스터 이미지의 MIME — 계약 {@code Attachment.previewable}(FR-225). */
    private static final Set<String> PREVIEWABLE_MEDIA_TYPES = Arrays.stream(values())
            .filter(kind -> kind.previewable)
            .map(kind -> kind.mediaType)
            .collect(Collectors.toUnmodifiableSet());

    private final String mediaType;
    private final boolean previewable;

    FileKind(String mediaType, boolean previewable) {
        this.mediaType = mediaType;
        this.previewable = previewable;
    }

    /** 저장할 MIME — 텍스트는 확장자로 정하므로 null. */
    public String mediaType() {
        return mediaType;
    }

    public boolean previewable() {
        return previewable;
    }

    /** 저장된 {@code content_type} 이 미리보기할 수 있는 래스터 이미지인가(PNG·JPEG·GIF·WebP). */
    public static boolean isPreviewable(String contentType) {
        return PREVIEWABLE_MEDIA_TYPES.contains(contentType);
    }
}
