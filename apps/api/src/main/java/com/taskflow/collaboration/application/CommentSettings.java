package com.taskflow.collaboration.application;

/**
 * collaboration 설정값 (application 이 쓰는 값 — 설정 바인딩은 infrastructure 가 한다).
 *
 * @param replyPreviewSize  댓글 목록({@code listComments})이 스레드마다 싣는 대댓글 수 — 작성순({@code createdAt} → {@code id}) 앞쪽부터,
 *                          삭제 자리 표시 포함(D-080 응답 상한, 기본 {@value #DEFAULT_REPLY_PREVIEW_SIZE}). 나머지는
 *                          {@code listCommentReplies} 가 페이지로 준다. 1 ~ {@value #MAX_REPLY_PREVIEW_SIZE} — 0 이하는 스레드가 비어 보이고,
 *                          {@value #MAX_REPLY_PREVIEW_SIZE} 를 넘기면 응답 상한이 대댓글 상한 500 쪽으로 되돌아가므로(P6-S-04 의 증폭) 기동하지
 *                          않는다
 * @param replyPreviewBytes 댓글 목록 <b>한 응답</b>에 싣는 대댓글 본문의 바이트 합 상한(D-106 바이트 응답 상한, 기본
 *                          {@value #DEFAULT_REPLY_PREVIEW_BYTES} = 1 MiB) — 비용은 본문이 JSON 응답에 실리는 바이트({@link JsonStringBytes}),
 *                          삭제 자리 표시는 0. {@value #MIN_REPLY_PREVIEW_BYTES} ~ {@value #MAX_REPLY_PREVIEW_BYTES}(64 KiB ~ 16 MiB, 양 끝
 *                          포함) — 최솟값은 가장 큰 대댓글 하나(10,000 코드 포인트 × 6바이트 = 60,000)보다 커서 페이지의 첫 대댓글은 언제나
 *                          들어간다. 밖이면 기동하지 않는다
 */
public record CommentSettings(int replyPreviewSize, long replyPreviewBytes) {

    public static final int DEFAULT_REPLY_PREVIEW_SIZE = 5;

    /** 미리보기 상한 — {@code listCommentReplies} 한 페이지의 최대 크기(계약 {@code Size.maximum})와 같다. */
    public static final int MAX_REPLY_PREVIEW_SIZE = 100;

    /** 1 MiB — 보통 사용(몇 KB 짜리 대댓글 100개 이하)에서는 걸리지 않는다(D-106). */
    public static final long DEFAULT_REPLY_PREVIEW_BYTES = 1_048_576L;

    /** 64 KiB. */
    public static final long MIN_REPLY_PREVIEW_BYTES = 65_536L;

    /** 16 MiB. */
    public static final long MAX_REPLY_PREVIEW_BYTES = 16_777_216L;

    public CommentSettings {
        if (replyPreviewSize < 1 || replyPreviewSize > MAX_REPLY_PREVIEW_SIZE) {
            throw new IllegalArgumentException("taskflow.collaboration.reply-preview-size 는 1 ~ "
                    + MAX_REPLY_PREVIEW_SIZE + " 이어야 한다 (D-080): " + replyPreviewSize);
        }
        if (replyPreviewBytes < MIN_REPLY_PREVIEW_BYTES || replyPreviewBytes > MAX_REPLY_PREVIEW_BYTES) {
            throw new IllegalArgumentException("taskflow.collaboration.reply-preview-bytes 는 " + MIN_REPLY_PREVIEW_BYTES
                    + " ~ " + MAX_REPLY_PREVIEW_BYTES + " 바이트(64 KiB ~ 16 MiB)여야 한다 (D-106): " + replyPreviewBytes);
        }
    }

    /** 바이트 상한은 기본값({@value #DEFAULT_REPLY_PREVIEW_BYTES}). */
    public CommentSettings(int replyPreviewSize) {
        this(replyPreviewSize, DEFAULT_REPLY_PREVIEW_BYTES);
    }

    public static CommentSettings defaults() {
        return new CommentSettings(DEFAULT_REPLY_PREVIEW_SIZE, DEFAULT_REPLY_PREVIEW_BYTES);
    }
}
