package com.taskflow.shared.presentation.rest;

import static com.taskflow.shared.domain.FieldErrorCode.DUPLICATE;
import static com.taskflow.shared.domain.FieldErrorCode.INVALID_FORMAT;
import static com.taskflow.shared.domain.FieldErrorCode.INVALID_VALUE;
import static com.taskflow.shared.domain.FieldErrorCode.OUT_OF_RANGE;
import static com.taskflow.shared.domain.FieldErrorCode.REQUIRED;
import static com.taskflow.shared.domain.FieldErrorCode.TOO_LONG;
import static com.taskflow.shared.domain.FieldErrorCode.TOO_SHORT;
import static java.util.Map.entry;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.shared.domain.FieldErrorCode;
import jakarta.validation.Constraint;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import jakarta.validation.constraints.Size;
import java.time.DayOfWeek;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.hibernate.validator.constraints.CodePointLength;
import org.hibernate.validator.constraints.Length;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** {@link FieldErrorCodes} 매핑 표 — 표의 모든 항목과 경계 규칙(README §2.1·§17-2). */
class FieldErrorCodesTest {

    /** 기대 표 — 코드의 표와 정확히 같아야 한다(항목을 빠뜨리거나 더하면 실패). */
    private static final Map<String, FieldErrorCode> EXPECTED = Map.ofEntries(
            entry("NotNull", REQUIRED), entry("NotBlank", REQUIRED), entry("NotEmpty", REQUIRED),
            entry("required", REQUIRED),
            entry("Min", OUT_OF_RANGE), entry("Max", OUT_OF_RANGE), entry("DecimalMin", OUT_OF_RANGE),
            entry("DecimalMax", OUT_OF_RANGE), entry("Positive", OUT_OF_RANGE), entry("PositiveOrZero", OUT_OF_RANGE),
            entry("Negative", OUT_OF_RANGE), entry("NegativeOrZero", OUT_OF_RANGE), entry("Digits", OUT_OF_RANGE),
            entry("Range", OUT_OF_RANGE), entry("Past", OUT_OF_RANGE), entry("PastOrPresent", OUT_OF_RANGE),
            entry("Future", OUT_OF_RANGE), entry("FutureOrPresent", OUT_OF_RANGE),
            entry("Pattern", INVALID_FORMAT), entry("Email", INVALID_FORMAT), entry("URL", INVALID_FORMAT),
            entry("UUID", INVALID_FORMAT), entry("typeMismatch", INVALID_FORMAT),
            entry("UniqueElements", DUPLICATE),
            // 이 프로젝트의 제약 (P2-T01)
            entry("NotBlankText", REQUIRED), entry("EmailAddress", INVALID_FORMAT), entry("TimeZoneId", INVALID_FORMAT),
            // 첨부 한도 설정값의 정적 범위 — 1 MiB 의 배수, 1 MiB~1 TiB (D-148, 계약 AttachmentLimitBytes)
            entry("AttachmentLimitBytes", OUT_OF_RANGE));

    /** Spring 이 만드는 오류 코드(제약 애너테이션이 아님). */
    private static final Set<String> SPRING_CODES = Set.of("required", "typeMismatch");
    private static final List<String> CONSTRAINT_PACKAGES = List.of("jakarta.validation.constraints.",
            "org.hibernate.validator.constraints.", "com.taskflow.shared.presentation.rest.validation.");

    private static ValidatorFactory factory;
    private static Validator validator;

    @BeforeAll
    static void createValidator() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void closeValidator() {
        factory.close();
    }

    @Test
    void tableIsExactlyTheDocumentedMapping() {
        assertThat(FieldErrorCodes.BY_CONSTRAINT).containsExactlyInAnyOrderEntriesOf(EXPECTED);
        assertThat(FieldErrorCodes.LENGTH_CONSTRAINTS).containsOnlyKeys("Size", "Length", "CodePointLength");
    }

    static Set<String> constraintNames() {
        return EXPECTED.keySet();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("constraintNames")
    void eachEntryMapsAsDocumentedAndNamesARealConstraint(String constraint) throws Exception {
        assertThat(FieldErrorCodes.forConstraint(constraint, null)).isEqualTo(EXPECTED.get(constraint));
        if (!SPRING_CODES.contains(constraint)) {
            // 오타 방지: 표의 이름은 실제 Bean Validation 제약 애너테이션의 단순 이름이어야 한다.
            assertThat(CONSTRAINT_PACKAGES).anySatisfy(pkg -> assertThat(isConstraint(pkg + constraint)).isTrue());
        }
    }

    @Test
    void unknownOrMissingConstraintIsInvalidValue() {
        assertThat(FieldErrorCodes.forConstraint("AssertTrue", null)).isEqualTo(INVALID_VALUE);
        assertThat(FieldErrorCodes.forConstraint("SomeCustomRule", null)).isEqualTo(INVALID_VALUE);
        assertThat(FieldErrorCodes.forConstraint(null, null)).isEqualTo(INVALID_VALUE);
    }

    @Test
    void sizeFamilyDependsOnTheViolatedBound() {
        assertThat(code("Size", new Sized("a", List.of("x"), new int[] {1}, Map.of("k", 1)), "text")).isEqualTo(TOO_SHORT);
        assertThat(code("Size", new Sized("abcdef", List.of("x"), new int[] {1}, Map.of("k", 1)), "text")).isEqualTo(TOO_LONG);
        assertThat(code("Size", new Sized("abc", List.of(), new int[] {1}, Map.of("k", 1)), "list")).isEqualTo(TOO_SHORT);
        assertThat(code("Size", new Sized("abc", List.of("a", "b", "c"), new int[] {1}, Map.of("k", 1)), "list"))
                .isEqualTo(TOO_LONG);
        assertThat(code("Size", new Sized("abc", List.of("x"), new int[] {}, Map.of("k", 1)), "array")).isEqualTo(TOO_SHORT);
        assertThat(code("Size", new Sized("abc", List.of("x"), new int[] {1}, Map.of()), "map")).isEqualTo(TOO_SHORT);
        assertThat(code("Length", new Lengths("a", "abc"), "length")).isEqualTo(TOO_SHORT);
        assertThat(code("Length", new Lengths("abcdef", "abc"), "length")).isEqualTo(TOO_LONG);
        // 코드 포인트로 센다: 이모지 1개(UTF-16 2자)는 min 2 보다 짧다
        assertThat(code("CodePointLength", new Lengths("abc", "😀"), "codePoints")).isEqualTo(TOO_SHORT);
        assertThat(code("CodePointLength", new Lengths("abc", "😀😀😀😀"), "codePoints")).isEqualTo(TOO_LONG);
    }

    @Test
    void sizeWithoutTheOriginalViolationCannotPickABound() {
        assertThat(FieldErrorCodes.forConstraint("Size", null)).isEqualTo(INVALID_VALUE);
    }

    @Test
    void typeMismatchIsInvalidFormatExceptForEnums() {
        assertThat(FieldErrorCodes.forTypeMismatch(UUID.class)).isEqualTo(INVALID_FORMAT);
        assertThat(FieldErrorCodes.forTypeMismatch(Integer.class)).isEqualTo(INVALID_FORMAT);
        assertThat(FieldErrorCodes.forTypeMismatch(null)).isEqualTo(INVALID_FORMAT);
        assertThat(FieldErrorCodes.forTypeMismatch(DayOfWeek.class)).isEqualTo(INVALID_VALUE);
    }

    @Test
    void everyCodeHasADefaultMessageWithoutValues() {
        for (FieldErrorCode code : FieldErrorCode.values()) {
            assertThat(FieldErrorCodes.defaultMessage(code)).as("%s", code).isNotBlank().endsWith(".");
        }
    }

    record Sized(@Size(min = 2, max = 5) String text, @Size(min = 1, max = 2) List<String> list,
            @Size(min = 1) int[] array, @Size(min = 1) Map<String, Integer> map) {
    }

    record Lengths(@Length(min = 2, max = 5) String length, @CodePointLength(min = 2, max = 3) String codePoints) {
    }

    private static FieldErrorCode code(String constraint, Object bean, String property) {
        Set<ConstraintViolation<Object>> violations = validator.validateProperty(bean, property);
        assertThat(violations).as("%s 위반", property).singleElement();
        ConstraintViolation<Object> violation = violations.iterator().next();
        assertThat(violation.getConstraintDescriptor().getAnnotation().annotationType().getSimpleName())
                .isEqualTo(constraint);
        return FieldErrorCodes.forConstraint(constraint, violation);
    }

    private static boolean isConstraint(String className) {
        try {
            return Class.forName(className).isAnnotationPresent(Constraint.class);
        } catch (ClassNotFoundException notThere) {
            return false;
        }
    }
}
