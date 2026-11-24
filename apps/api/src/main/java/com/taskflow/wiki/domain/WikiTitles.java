package com.taskflow.wiki.domain;

import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.domain.FieldErrorCode;
import com.taskflow.shared.domain.FieldViolation;
import com.taskflow.shared.domain.Texts;
import java.util.List;
import java.util.Optional;

/**
 * 위키 페이지 제목 정규화와 판정 (FR-350, 계약 {@code WikiPageTitle}) — 순수 Java(D-029). 앞뒤 공백(유니코드 공백까지 — {@link Texts#strip})을
 * 걷은 값을 저장한다. 걷은 뒤 1~{@value #MAX_CODE_POINTS} 코드 포인트이고 제어 문자(Cc)가 없어야 한다 — 아니면 400 {@code VALIDATION_FAILED}.
 * DB 는 {@code title VARCHAR(200)} 과 {@code ck_wiki_pages__title_not_blank}(ASCII 공백 기준) 까지만 본다.
 */
public final class WikiTitles {

    /** 걷은 뒤의 최대 길이(코드 포인트) — {@code wiki_pages.title VARCHAR(200)}. */
    public static final int MAX_CODE_POINTS = 200;

    private WikiTitles() {
    }

    /** 앞뒤 공백을 걷은 제목. null 이면 null. */
    public static String normalize(String raw) {
        return Texts.strip(raw);
    }

    /**
     * 걷은 제목이 저장할 수 있는 값이 아니면 그 이유 — 없음(null·공백뿐) {@code REQUIRED}, {@value #MAX_CODE_POINTS} 코드 포인트 초과
     * {@code TOO_LONG}, 제어 문자(Cc — 탭·줄바꿈 포함) {@code INVALID_FORMAT}. 저장할 수 있으면 empty.
     */
    public static Optional<FieldErrorCode> violationOf(String normalized) {
        if (normalized == null || normalized.isEmpty()) {
            return Optional.of(FieldErrorCode.REQUIRED);
        }
        if (normalized.codePointCount(0, normalized.length()) > MAX_CODE_POINTS) {
            return Optional.of(FieldErrorCode.TOO_LONG);
        }
        if (normalized.codePoints().anyMatch(codePoint -> Character.getType(codePoint) == Character.CONTROL)) {
            return Optional.of(FieldErrorCode.INVALID_FORMAT);
        }
        return Optional.empty();
    }

    /**
     * 요청의 제목을 걷고 판정해 저장할 값을 돌려준다.
     *
     * @param field 응답 {@code fieldErrors[].field} 에 쓸 요청 필드 이름(보통 {@code title})
     * @throws DomainException 400 {@code VALIDATION_FAILED} — {@link #violationOf} 의 코드 하나
     */
    public static String requireValid(String raw, String field) {
        String normalized = normalize(raw);
        Optional<FieldErrorCode> violation = violationOf(normalized);
        if (violation.isPresent()) {
            throw new DomainException(ErrorCode.VALIDATION_FAILED, ErrorCode.VALIDATION_FAILED.defaultDetail(),
                    List.of(new FieldViolation(field, violation.get(), message(violation.get()))));
        }
        return normalized;
    }

    private static String message(FieldErrorCode code) {
        return switch (code) {
            case REQUIRED -> "Title must not be blank.";
            case TOO_LONG -> "Title must be at most " + MAX_CODE_POINTS + " characters.";
            default -> "Title must not contain control characters.";
        };
    }
}
