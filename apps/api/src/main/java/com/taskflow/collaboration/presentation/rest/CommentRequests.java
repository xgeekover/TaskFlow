package com.taskflow.collaboration.presentation.rest;

import com.taskflow.shared.presentation.rest.validation.NotBlankText;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;
import org.hibernate.validator.constraints.CodePointLength;

/**
 * collaboration 요청 본문 — 계약 스키마와 같은 제약. 알 수 없는 속성은 전역 설정이 거부한다({@code additionalProperties: false} → 400
 * {@code UNKNOWN_FIELD} — 작성자({@code authorId} 등)는 클라이언트가 정할 수 없다, AC-201). 본문은 계약 {@code minLength: 1}·
 * {@code maxLength: 10000}(코드 포인트 — JSON Schema 문자 수, DB {@code CHAR_LENGTH})·{@code pattern: '\S'}(공백뿐 금지 → {@code REQUIRED}):
 * 빈 문자열·공백뿐은 {@code REQUIRED}, 10,001자는 {@code TOO_LONG}(AC-204). 받은 그대로 저장한다 — 앞뒤 공백을 지우지 않는다(AC-203 "원문
 * 그대로", 계약에 정규화 규칙 없음). 본문을 담는 요청은 {@code toString()} 에 본문을 싣지 않는다(D-046 — DEBUG 로그의 "Read … to […]"
 * 등으로 새지 않게).
 */
final class CommentRequests {

    /** 계약 {@code CreateCommentRequest.body.maxLength}(= domain {@code CommentPolicies.MAX_BODY_LENGTH}, DB CHECK). */
    static final int MAX_BODY = 10_000;

    private CommentRequests() {
    }

    /** 계약 {@code CreateCommentRequest} — 본문 필수, {@code parentCommentId} 는 생략·null 이면 최상위 댓글. */
    record CreateCommentRequest(
            @NotNull @NotBlankText @CodePointLength(max = MAX_BODY) String body,
            UUID parentCommentId) {

        @Override
        public String toString() {
            return "CreateCommentRequest[body=" + describe(body) + ", parentCommentId=" + parentCommentId + "]";
        }
    }

    /** 계약 {@code UpdateCommentRequest} — {@code version}·본문 둘 다 필수. */
    record UpdateCommentRequest(
            @NotNull @Min(0) Long version,
            @NotNull @NotBlankText @CodePointLength(max = MAX_BODY) String body) {

        @Override
        public String toString() {
            return "UpdateCommentRequest[version=" + version + ", body=" + describe(body) + "]";
        }
    }

    /** 본문 대신 길이만(D-046). */
    static String describe(String body) {
        return body == null ? "null" : "<" + body.codePointCount(0, body.length()) + " code points>";
    }
}
