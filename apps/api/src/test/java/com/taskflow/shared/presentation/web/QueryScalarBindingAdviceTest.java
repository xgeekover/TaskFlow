package com.taskflow.shared.presentation.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskflow.shared.presentation.web.QueryScalarBindingAdvice.StrictDateEditor;
import com.taskflow.shared.presentation.web.QueryScalarBindingAdvice.StrictIntegerEditor;
import com.taskflow.shared.presentation.web.RejectedQueryValueException.Reason;
import java.beans.PropertyEditorSupport;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.TypeMismatchException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.context.request.ServletWebRequest;

/**
 * 쿼리 정수·날짜 편집기(D-086 P7-S-03·P7-S-05)와 UUID 편집기의 빈 값(P7-S-02) — 원래 요청 값으로 판정, 빈 값·범위 밖 날짜는 사유를 밝힌 거부
 * ({@link RejectedQueryValueException}), 그 밖의 위반은 형식 오류({@link IllegalArgumentException}). 전 오퍼레이션 회귀는
 * {@code security.QueryScalarStrictnessSecurityTest}·{@code security.Phase7DashboardInputSecurityTest#p7s0…}.
 */
class QueryScalarBindingAdviceTest {

    @ParameterizedTest(name = "정수 받음: {0}")
    @ValueSource(strings = {"0", "7", "-1", "-0", "007", "2147483647", "-2147483648"})
    void decimalIntegersAreAccepted(String text) {
        assertThat(parse(new StrictIntegerEditor(null, false), text)).isEqualTo(Integer.parseInt(text));
    }

    @ParameterizedTest(name = "정수 거부: [{0}]")
    @ValueSource(strings = {"0x10", "0X0A", "#10", "+1", " 1", "1 ", "1 0", "1e1", "1.0", "1_000", "１０", "٣", "abc",
        "--1", "-", "2147483648", "-2147483649"})
    void anythingButAsciiDecimalDigitsIsAFormatError(String text) {
        assertThatThrownBy(() -> parse(new StrictIntegerEditor(null, false), text)).as(text)
                .isInstanceOf(IllegalArgumentException.class).isNotInstanceOf(RejectedQueryValueException.class);
    }

    @Test
    void longsHaveTheirOwnRange() {
        assertThat(parse(new StrictIntegerEditor(null, true), "9223372036854775807")).isEqualTo(Long.MAX_VALUE);
        assertThatThrownBy(() -> parse(new StrictIntegerEditor(null, true), "9223372036854775808"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> parse(new StrictIntegerEditor(null, true), "+1")).isInstanceOf(IllegalArgumentException.class);
    }

    /** {@code @RequestParam(defaultValue = "20")} 는 빈 값을 변환 전에 "20" 으로 바꾼다 — 편집기는 원래 값("")을 본다. */
    @Test
    void theOriginalRequestValueIsJudgedNotTheSubstitutedDefault() {
        assertRejected(() -> parse(new StrictIntegerEditor(new String[] {""}, false), "20"), Reason.EMPTY);
        assertRejected(() -> parse(new StrictIntegerEditor(new String[] {null}, false), "20"), Reason.EMPTY);
        assertThat(parse(new StrictIntegerEditor(null, false), "20")).as("파라미터 없음 — 기본값").isEqualTo(20);
        assertRejected(() -> parse(new StrictDateEditor(new String[] {""}), ""), Reason.EMPTY);
        assertRejected(() -> parse(new StrictIntegerEditor(null, false), ""), Reason.EMPTY);
    }

    /** 반복 값은 Spring 이 쉼표로 이어 넘긴다 — 원래 첫 값으로 판정(Spring 기본 "첫 값"과 같다). */
    @Test
    void repeatedValuesUseTheFirstOne() {
        assertThat(parse(new StrictIntegerEditor(new String[] {"5", "abc"}, false), "5,abc")).isEqualTo(5);
        assertThatThrownBy(() -> parse(new StrictIntegerEditor(new String[] {"abc", "5"}, false), "abc,5"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(parse(new StrictDateEditor(new String[] {"2026-11-07", "x"}), "2026-11-07,x"))
                .isEqualTo(LocalDate.of(2026, 11, 7));
    }

    @ParameterizedTest(name = "날짜 받음: {0}")
    @ValueSource(strings = {"2026-11-07", "1000-01-01", "9999-12-31", "2024-02-29"})
    void strictIsoDatesAreAccepted(String text) {
        assertThat(parse(new StrictDateEditor(null), text)).isEqualTo(LocalDate.parse(text));
    }

    @ParameterizedTest(name = "날짜 형식 거부: [{0}]")
    @ValueSource(strings = {"+10000-01-01", "10000-01-01", "+999999999-12-31", "-0001-01-01", "-999999999-01-01",
        "2026-10-25Z", "2026-10-25+09:00", "2026-10-25-12:00", "2026-10-25T00:00:00", "2026-10-25T00:00:00Z",
        "2026-02-30", "2025-02-29", "20261107", "2026-W45-6", "+2026-11-07", " 2026-11-07", "2026-11-07 ", "2026-1-7",
        "２０２６-11-07", "yesterday"})
    void datesOutsideTheStrictFormIsAFormatError(String text) {
        assertThatThrownBy(() -> parse(new StrictDateEditor(null), text)).as(text)
                .isInstanceOf(IllegalArgumentException.class).isNotInstanceOf(RejectedQueryValueException.class);
    }

    @ParameterizedTest(name = "날짜 범위 밖: {0}")
    @ValueSource(strings = {"0999-12-31", "0000-01-01", "0001-01-01"})
    void yearsBeforeOneThousandAreOutOfRange(String text) {
        assertRejected(() -> parse(new StrictDateEditor(null), text), Reason.OUT_OF_RANGE);
    }

    /** UUID 의 빈 값은 "주지 않음"이 아니다(P7-S-02) — 공백뿐인 값은 형식 오류. */
    @Test
    void anEmptyUuidIsRejectedAndABlankOneIsAFormatError() {
        assertRejected(() -> parse(new UuidFormatConfiguration.StrictUuidEditor(), ""), Reason.EMPTY);
        assertThatThrownBy(() -> parse(new UuidFormatConfiguration.StrictUuidEditor(), "   "))
                .isInstanceOf(IllegalArgumentException.class).isNotInstanceOf(RejectedQueryValueException.class);
        UUID id = UUID.randomUUID();
        assertThat(parse(new UuidFormatConfiguration.StrictUuidEditor(), id.toString().toUpperCase())).isEqualTo(id);
    }

    /** 바인더 등록 — 원시·래퍼 정수, long, 날짜 모두 바인더 이름(= {@code @RequestParam} 이름)의 원래 값으로. */
    @Test
    void theAdviceRegistersEveryEditorUsingTheBinderName() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addParameter("size", "");
        WebDataBinder size = new WebDataBinder(null, "size");
        new QueryScalarBindingAdvice().strictScalars(size, new ServletWebRequest(request));
        for (Class<?> type : new Class<?>[] {int.class, Integer.class, long.class, Long.class, LocalDate.class}) {
            assertThatThrownBy(() -> size.convertIfNecessary("20", type)).as(type.getName())
                    .isInstanceOf(TypeMismatchException.class).cause().isInstanceOf(RejectedQueryValueException.class);
        }
        WebDataBinder absent = new WebDataBinder(null, "page");
        new QueryScalarBindingAdvice().strictScalars(absent, new ServletWebRequest(request));
        assertThat(absent.convertIfNecessary("0", int.class)).isEqualTo(0);
        assertThatThrownBy(() -> absent.convertIfNecessary("0x1", Integer.class)).isInstanceOf(TypeMismatchException.class);
        assertThatThrownBy(() -> absent.convertIfNecessary("+10000-01-01", LocalDate.class))
                .isInstanceOf(TypeMismatchException.class);
    }

    private static Object parse(PropertyEditorSupport editor, String text) {
        editor.setAsText(text);
        return editor.getValue();
    }

    private static void assertRejected(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, Reason reason) {
        assertThatThrownBy(call).isInstanceOfSatisfying(RejectedQueryValueException.class,
                rejected -> assertThat(rejected.reason()).isEqualTo(reason));
    }
}
