package com.taskflow.shared.presentation.rest.validation;

import static java.lang.annotation.ElementType.ANNOTATION_TYPE;
import static java.lang.annotation.ElementType.FIELD;
import static java.lang.annotation.ElementType.METHOD;
import static java.lang.annotation.ElementType.PARAMETER;
import static java.lang.annotation.ElementType.TYPE_USE;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

import com.taskflow.shared.domain.EmailAddresses;
import com.taskflow.shared.domain.Texts;
import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import java.lang.annotation.Documented;
import java.lang.annotation.Retention;
import java.lang.annotation.Target;

/**
 * 계약 {@code format: email} — 앞뒤 공백을 지운 값을 검사한다(서버가 공백 제거·소문자화한 뒤 쓰므로 — 계약
 * {@code RegisterRequest.email}). 형식 규칙은 {@link EmailAddresses#isValid}. 위반은 {@code INVALID_FORMAT}.
 * {@code null}·공백뿐은 통과시킨다 — {@code @NotNull}·{@link NotBlankText} 가 판정한다.
 */
@Documented
@Target({FIELD, METHOD, PARAMETER, TYPE_USE, ANNOTATION_TYPE})
@Retention(RUNTIME)
@Constraint(validatedBy = EmailAddress.Validator.class)
public @interface EmailAddress {

    String message() default "must be an email address";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    final class Validator implements ConstraintValidator<EmailAddress, CharSequence> {

        @Override
        public boolean isValid(CharSequence value, ConstraintValidatorContext context) {
            if (value == null || Texts.isBlank(value.toString())) {
                return true;
            }
            return EmailAddresses.isValid(value.toString());
        }
    }
}
