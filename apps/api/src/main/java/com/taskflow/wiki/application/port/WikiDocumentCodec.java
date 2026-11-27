package com.taskflow.wiki.application.port;

import java.util.Set;
import java.util.UUID;

/**
 * 위키 본문 JSON 의 판독 경계 (ADR-013 §3.5·§3.6, D-124 — 카드 W6). 구현은 Jackson 스트리밍 파서를 쓰는 {@code wiki.infrastructure.content} 에
 * 있다 — Jackson 은 domain 에 들어오지 않는다(AR-02), application 은 이 포트로만 본다. 전체 JSON 트리를 만들지 않는다(요청당 메모리는 문서 크기에
 * 비례 — NFR-W04).
 */
public interface WikiDocumentCodec {

    /**
     * 검증한 저장 요청.
     *
     * @param version      요청의 {@code version}(≥ 0)
     * @param canonicalDoc 정규형 {@code doc} JSON(≤ 1,048,576 UTF-8 바이트)
     * @param fileIds      href·src 의 위키 파일 경로에서 모은 파일 ID(중복 없음)
     */
    record ParsedContent(long version, String canonicalDoc, Set<UUID> fileIds) {

        public ParsedContent {
            fileIds = Set.copyOf(fileIds);
        }

        @Override
        public String toString() {
            return "ParsedContent[version=" + version + ", doc=<" + canonicalDoc.length() + " chars>, fileIds="
                    + fileIds.size() + "]";
        }
    }

    /**
     * 요청 본문 전체({@code {version, doc}} — 이미 1 MiB 이하로 읽은 바이트)를 판독·검증하고 정규형으로 옮긴다.
     *
     * @throws com.taskflow.shared.domain.DomainException 400 {@code MALFORMED_REQUEST}(JSON 이 아님) · 400 {@code VALIDATION_FAILED}(필드 경로
     *                                                    {@code version}·{@code doc…}) · 413 {@code PAYLOAD_TOO_LARGE}(정규형 {@code doc} 초과)
     */
    ParsedContent parseRequest(byte[] body);

    /**
     * 저장된 정규형 본문이 참조하는 위키 파일 ID(링크 href·이미지 src 만 — 글 속의 같은 문자열은 세지 않는다). 저장된 본문이 지금 허용 목록을
     * 지나지 못하면(나중에 표가 좁아진 경우) 빈 집합 — 그러면 모든 참조를 새 참조로 판정한다(실패하면 닫힘).
     */
    Set<UUID> referencedFileIds(String storedDoc);
}
