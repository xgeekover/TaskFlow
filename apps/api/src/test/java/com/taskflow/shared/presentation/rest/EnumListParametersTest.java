package com.taskflow.shared.presentation.rest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.domain.FieldErrorCode;
import com.taskflow.shared.domain.FieldViolation;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

/** 반복 쿼리 enum 목록(계약 {@code style: form, explode: true}, {@code maxItems}, {@code uniqueItems}) — 400 판정. */
class EnumListParametersTest {

    enum Color {
        RED,
        GREEN,
        BLUE
    }

    @Test
    void readsRepeatedValuesInRequestOrder() {
        assertThat(read("BLUE", "RED")).containsExactly(Color.BLUE, Color.RED);
        assertThat(read()).isEmpty();
    }

    @Test
    void rejectsUnknownEmptyLowercaseAndCommaJoinedValues() {
        for (String bad : List.of("PURPLE", "", "red", "RED,GREEN")) {
            assertViolation(() -> read(bad), FieldErrorCode.INVALID_VALUE);
        }
    }

    @Test
    void rejectsDuplicatesAndTooManyValues() {
        assertViolation(() -> read("RED", "RED"), FieldErrorCode.DUPLICATE);
        assertViolation(() -> EnumListParameters.read(request("RED", "GREEN", "BLUE"), "color", Color.class, 2),
                FieldErrorCode.TOO_LONG);
    }

    private static List<Color> read(String... values) {
        return EnumListParameters.read(request(values), "color", Color.class, 3);
    }

    private static MockHttpServletRequest request(String... values) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        if (values.length > 0) {
            request.addParameter("color", values);
        }
        return request;
    }

    private static void assertViolation(Runnable call, FieldErrorCode code) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(DomainException.class, e -> {
            assertThat(e.errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
            assertThat(e.fieldViolations()).extracting(FieldViolation::field).containsOnly("color");
            assertThat(e.fieldViolations()).extracting(FieldViolation::code).contains(code);
        });
    }
}
