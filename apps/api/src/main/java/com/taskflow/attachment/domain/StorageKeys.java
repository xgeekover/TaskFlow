package com.taskflow.attachment.domain;

import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 첨부 바이너리의 저장 키 (D-025·D-073, ADR-008 §3.2) — 서버가 만든다: {@code <aa>/<bb>/<attachmentId>}. {@code aa}·{@code bb} 는 UUID
 * 문자열의 <b>끝</b> 4글자를 2글자씩 — UUIDv7 의 앞자리는 시각이라 디렉터리가 고르게 나뉘지 않고, 끝자리(rand_b)는 무작위다. 사용자
 * 파일명은 키 어디에도 쓰지 않는다(경로 탐색·덮어쓰기 방지). 키는 응답에 나가지 않는다.
 *
 * <p>형식은 DB CHECK {@code ck_attachments__storage_key_format}({@code ^[a-z0-9][a-z0-9/._-]*$} + {@code ..} 금지 — 경로 탐색의 최후
 * 방어선)과 같다. 저장소 어댑터는 이 형식을 다시 확인하고 {@code root.resolve(key).normalize()} 가 루트 안인지도 확인한다(이중 방어).
 * 키는 {@code .} 으로 시작할 수 없으므로 저장소의 임시 영역({@code .staging})과 겹치지 않는다.
 */
public final class StorageKeys {

    /** {@code attachments.storage_key} 길이. */
    public static final int MAX_LENGTH = 255;

    private static final Pattern FORMAT = Pattern.compile("[a-z0-9][a-z0-9/._-]*");

    private StorageKeys() {
    }

    /** 첨부 ID 의 저장 키 — 예: {@code 0192f1a0-5b7c-7e3a-9c41-3d2f8b6a1e20} → {@code 1e/20/0192f1a0-…-3d2f8b6a1e20}. */
    public static String forAttachment(UUID attachmentId) {
        String id = Objects.requireNonNull(attachmentId, "attachmentId").toString(); // 소문자 8-4-4-4-12
        return id.substring(32, 34) + "/" + id.substring(34, 36) + "/" + id;
    }

    /** DB CHECK 와 같은 형식인가 — 소문자·숫자·{@code /._-} 만, 첫 글자는 영숫자(절대 경로 불가), {@code ..} 없음. */
    public static boolean isValid(String key) {
        return key != null && !key.isEmpty() && key.length() <= MAX_LENGTH && FORMAT.matcher(key).matches()
                && !key.contains("..");
    }
}
