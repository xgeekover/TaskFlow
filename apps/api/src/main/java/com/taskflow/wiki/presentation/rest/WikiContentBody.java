package com.taskflow.wiki.presentation.rest;

import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import java.io.IOException;
import java.io.InputStream;

/**
 * 본문 저장 요청의 상한 있는 판독 (ADR-013 §3.6 ②, AC-W11 — 카드 W6). 요청 본문 전체({@code {version, doc}})를 최대
 * {@value #MAX_BODY_BYTES} + 1 바이트까지만 읽는다 — 그 한 바이트가 오면 413 {@code PAYLOAD_TOO_LARGE} 이고 그 이상 읽지 않는다. 선언된
 * {@code Content-Length} 가 이미 상한을 넘으면 한 바이트도 읽지 않고 413 이다. 전역 MVC JSON 변환기(2 MiB·64 Ki·깊이 32·토큰 20,000 — D-099)를
 * 거치지 않는다.
 */
final class WikiContentBody {

    /** 요청 본문 전체의 상한 — 1 MiB(1,048,576 바이트, 계약 {@code ReplaceWikiPageContentRequest}). */
    static final int MAX_BODY_BYTES = 1_048_576;

    private WikiContentBody() {
    }

    /**
     * @param declaredLength 요청의 {@code Content-Length}(모르면 −1)
     * @throws DomainException 413 — 상한 초과
     */
    static byte[] read(InputStream in, long declaredLength) throws IOException {
        if (declaredLength > MAX_BODY_BYTES) {
            throw tooLarge();
        }
        byte[] body = in.readNBytes(MAX_BODY_BYTES + 1);
        if (body.length > MAX_BODY_BYTES) {
            throw tooLarge();
        }
        return body;
    }

    private static DomainException tooLarge() {
        return new DomainException(ErrorCode.PAYLOAD_TOO_LARGE, "The request body exceeds 1,048,576 bytes.");
    }
}
