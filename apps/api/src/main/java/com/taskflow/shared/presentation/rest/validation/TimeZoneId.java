package com.taskflow.shared.presentation.rest.validation;

import static java.lang.annotation.ElementType.ANNOTATION_TYPE;
import static java.lang.annotation.ElementType.FIELD;
import static java.lang.annotation.ElementType.METHOD;
import static java.lang.annotation.ElementType.PARAMETER;
import static java.lang.annotation.ElementType.TYPE_USE;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import java.lang.annotation.Documented;
import java.lang.annotation.Retention;
import java.lang.annotation.Target;
import java.time.ZoneId;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * IANA 지역 시간대 ID 만 받는다 — 계약 {@code timeZone} 의 패턴 + "서버가 알려진 ID 목록으로 검사 — 고정 오프셋 불가"
 * (계약 {@code UpdateCurrentUserRequest.timeZone}, 테스트 전략 V-17). 목록은 JDK tzdb 의 지역 ID
 * ({@link ZoneId#getAvailableZoneIds()}) — {@code +09:00}·{@code Z} 같은 오프셋 표기는 목록에 없다. 위반은 {@code INVALID_FORMAT}.
 * {@code null}·빈 문자열은 통과시킨다(필수·길이는 다른 제약이 판정한다).
 */
@Documented
@Target({FIELD, METHOD, PARAMETER, TYPE_USE, ANNOTATION_TYPE})
@Retention(RUNTIME)
@Constraint(validatedBy = TimeZoneId.Validator.class)
public @interface TimeZoneId {

    String message() default "must be an IANA time zone region ID";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    final class Validator implements ConstraintValidator<TimeZoneId, CharSequence> {

        /** 계약의 문자 집합(DB {@code ck_users__time_zone_format} 과 같은 범위). */
        private static final Pattern CONTRACT_PATTERN = Pattern.compile("^[A-Za-z][A-Za-z0-9_+-]*(/[A-Za-z0-9_+-]+)*$");
        private static final Set<String> REGION_IDS = Set.copyOf(ZoneId.getAvailableZoneIds());

        @Override
        public boolean isValid(CharSequence value, ConstraintValidatorContext context) {
            if (value == null || value.isEmpty()) {
                return true;
            }
            String id = value.toString();
            return CONTRACT_PATTERN.matcher(id).matches() && REGION_IDS.contains(id);
        }
    }
}
