package com.taskflow.shared.domain;

/**
 * 첨부 바이트 한도의 서버 값과 유효 값 규칙 (D-148). 서버 값은 운영자 설정({@code taskflow.attachment.max-file-size}·
 * {@code workspace-quota})이고, 워크스페이스·프로젝트의 설정값은 그 값을 넘지 않는 쪽으로만 낮춘다.
 *
 * <ul>
 *   <li>Task·댓글 첨부의 파일 상한 = {@code min(S, W_f ?? S, P_f ?? S)} — {@link #effectiveTaskCommentFileLimit}</li>
 *   <li>워크스페이스의 파일 상한(위키 파일의 유효 값이자 프로젝트 값이 넘을 수 없는 값) = {@code min(S, W_f ?? S)} —
 *       {@link #workspaceFileLimit}</li>
 *   <li>유효 용량 = {@code min(Q, W_q ?? Q)} — {@link #effectiveQuota}</li>
 * </ul>
 * 저장된 값이 나중에 낮아진 서버 값보다 커도 업로드는 늘 이 규칙으로 깎는다(안전망). 순수 값 — Spring·DB 를 모른다. attachment 의 설정 한 곳에서
 * 만들어 빈으로 내놓고(workspace·project·attachment 가 주입받는다), 모든 모듈이 쓸 수 있는 shared 에 둔다(ADR-001 §3.3).
 *
 * @param maxFileSizeBytes 서버의 파일 하나 상한 S(바이트, 1 이상)
 * @param quotaBytes       서버의 워크스페이스 첨부 용량 Q(바이트, 1 이상)
 */
public record AttachmentCeilings(long maxFileSizeBytes, long quotaBytes) {

    /** 설정값의 정적 하한·단위(1 MiB) — 계약 {@code AttachmentLimitBytes}, DB CHECK 와 같다. */
    public static final long SETTING_UNIT_BYTES = 1_048_576L;

    /** 설정값의 정적 상한(1 TiB) — 계약 {@code AttachmentLimitBytes.maximum}. */
    public static final long SETTING_MAX_BYTES = 1_099_511_627_776L;

    public AttachmentCeilings {
        if (maxFileSizeBytes < 1) {
            throw new IllegalArgumentException("maxFileSizeBytes 는 1 이상: " + maxFileSizeBytes);
        }
        if (quotaBytes < 1) {
            throw new IllegalArgumentException("quotaBytes 는 1 이상: " + quotaBytes);
        }
    }

    /** 워크스페이스의 파일 상한 {@code min(S, W_f ?? S)} — 위키 파일의 유효 값, 프로젝트 값의 상한. */
    public long workspaceFileLimit(Long workspaceMaxFileSizeBytes) {
        return workspaceMaxFileSizeBytes == null ? maxFileSizeBytes
                : Math.min(maxFileSizeBytes, workspaceMaxFileSizeBytes);
    }

    /** Task·댓글 첨부의 유효 파일 상한 {@code min(S, W_f ?? S, P_f ?? S)}. */
    public long effectiveTaskCommentFileLimit(Long workspaceMaxFileSizeBytes, Long projectMaxFileSizeBytes) {
        long workspace = workspaceFileLimit(workspaceMaxFileSizeBytes);
        return projectMaxFileSizeBytes == null ? workspace : Math.min(workspace, projectMaxFileSizeBytes);
    }

    /** 유효 워크스페이스 첨부 용량 {@code min(Q, W_q ?? Q)}. */
    public long effectiveQuota(Long workspaceQuotaBytes) {
        return workspaceQuotaBytes == null ? quotaBytes : Math.min(quotaBytes, workspaceQuotaBytes);
    }

    /** 워크스페이스 파일 상한 설정을 저장할 수 있는가 — null(지움) 이거나 S 이하. */
    public boolean allowsWorkspaceFileSetting(Long value) {
        return value == null || value <= maxFileSizeBytes;
    }

    /** 워크스페이스 용량 설정을 저장할 수 있는가 — null(지움) 이거나 Q 이하. */
    public boolean allowsWorkspaceQuotaSetting(Long value) {
        return value == null || value <= quotaBytes;
    }

    /** 프로젝트 파일 상한 설정을 저장할 수 있는가 — null(지움) 이거나 {@code min(S, W_f ?? S)} 이하. */
    public boolean allowsProjectFileSetting(Long value, Long workspaceMaxFileSizeBytes) {
        return value == null || value <= workspaceFileLimit(workspaceMaxFileSizeBytes);
    }
}
