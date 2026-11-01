package com.taskflow.attachment.application;

import java.util.Objects;
import org.springframework.core.io.InputStreamSource;

/**
 * multipart 의 {@code file} 파트 하나 — presentation 이 웹 타입(Spring {@code MultipartFile})을 이것으로 옮겨 넘긴다(application 은
 * Servlet·Spring Web 을 모른다 — AR-04). {@code MultipartFile} 은 {@link InputStreamSource} 이므로 그대로 {@code content} 로 넘기면 된다.
 * 파트의 {@code Content-Type} 은 받지 않는다 — 형식은 바이트로 판별한다(D-025).
 *
 * @param submittedFileName 파트의 원래 파일명(정규화 전 — 없으면 null)
 * @param size              파트 크기(바이트) — 컨테이너가 이미 상한을 강제했다. 실제로 읽은 길이도 다시 확인한다.
 */
public record UploadedFile(String submittedFileName, long size, InputStreamSource content) {

    public UploadedFile {
        Objects.requireNonNull(content, "content");
    }
}
