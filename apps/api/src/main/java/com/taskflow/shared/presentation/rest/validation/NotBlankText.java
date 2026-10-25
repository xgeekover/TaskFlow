package com.taskflow.shared.presentation.rest.validation;

import static java.lang.annotation.ElementType.ANNOTATION_TYPE;
import static java.lang.annotation.ElementType.FIELD;
import static java.lang.annotation.ElementType.METHOD;
import static java.lang.annotation.ElementType.PARAMETER;
import static java.lang.annotation.ElementType.TYPE_USE;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

import com.taskflow.shared.domain.Texts;
import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import java.lang.annotation.Documented;
import java.lang.annotation.Retention;
import java.lang.annotation.Target;

/**
 * 비어 있거나 공백 문자만으로 된 문자열 금지 — 유니코드 공백까지({@link Texts#isBlank}). 계약의 {@code pattern: '\S'}
 * (표시 이름·워크스페이스 이름 등)에 대응하고, 위반은 {@code fieldErrors[].code = REQUIRED}("공백뿐")다.
 * {@code null} 은 통과시킨다 — 필수 여부는 {@code @NotNull} 이 따로 판정한다(같은 필드에 오류가 둘 나지 않게).
 *
 * <p>Bean Validation 의 {@code @NotBlank} 는 {@code trim()} 기준이라 U+3000·U+00A0 같은 공백만 있는 값을 통과시킨다.
 */
@Documented
@Target({FIELD, METHOD, PARAMETER, TYPE_USE, ANNOTATION_TYPE})
@Retention(RUNTIME)
@Constraint(validatedBy = NotBlankText.Validator.class)
public @interface NotBlankText {

    String message() default "must not be blank";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    final class Validator implements ConstraintValidator<NotBlankText, CharSequence> {

        @Override
        public boolean isValid(CharSequence value, ConstraintValidatorContext context) {
            return value == null || !Texts.isBlank(value.toString());
        }
    }
}
