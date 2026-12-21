package com.taskflow.shared.presentation.rest.validation;

import static java.lang.annotation.ElementType.ANNOTATION_TYPE;
import static java.lang.annotation.ElementType.FIELD;
import static java.lang.annotation.ElementType.METHOD;
import static java.lang.annotation.ElementType.PARAMETER;
import static java.lang.annotation.ElementType.TYPE_USE;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

import com.taskflow.shared.domain.AttachmentCeilings;
import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import java.lang.annotation.Documented;
import java.lang.annotation.Retention;
import java.lang.annotation.Target;

/**
 * 첨부 한도 설정값의 정적 범위 (D-148) — 계약 {@code AttachmentLimitBytes}: 1 MiB(1,048,576바이트) 이상, 1 TiB 이하, 1 MiB 의 배수. 위반은
 * {@code fieldErrors[].code = OUT_OF_RANGE}(400 {@code VALIDATION_FAILED}). 상위 값(서버 값·워크스페이스 값)과의 비교는 서비스의 422 다.
 * {@code null}(설정 지움)은 통과시킨다.
 */
@Documented
@Target({FIELD, METHOD, PARAMETER, TYPE_USE, ANNOTATION_TYPE})
@Retention(RUNTIME)
@Constraint(validatedBy = AttachmentLimitBytes.Validator.class)
public @interface AttachmentLimitBytes {

    String message() default "must be a multiple of 1 MiB between 1 MiB and 1 TiB";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    final class Validator implements ConstraintValidator<AttachmentLimitBytes, Long> {

        @Override
        public boolean isValid(Long value, ConstraintValidatorContext context) {
            return value == null || (value >= AttachmentCeilings.SETTING_UNIT_BYTES
                    && value <= AttachmentCeilings.SETTING_MAX_BYTES && value % AttachmentCeilings.SETTING_UNIT_BYTES == 0);
        }
    }
}
