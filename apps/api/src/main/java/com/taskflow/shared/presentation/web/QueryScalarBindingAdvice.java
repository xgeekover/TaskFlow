package com.taskflow.shared.presentation.web;

import com.taskflow.shared.domain.DateTimeTexts;
import com.taskflow.shared.domain.FieldErrorCode;
import java.beans.PropertyEditorSupport;
import java.time.LocalDate;
import java.util.regex.Pattern;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.InitBinder;
import org.springframework.web.context.request.WebRequest;

/**
 * 쿼리 파라미터의 정수·날짜는 계약의 표기 그대로만 받는다 — 모든 컨트롤러·모든 오퍼레이션 (D-086 P7-S-03·P7-S-05: D-071 의 쿼리 불리언 원칙을
 * 넓힌 것). 쿼리 스칼라 규칙은 이 클래스와 {@link QueryBooleanBindingAdvice}(불리언 {@code true}·{@code false} 만)·{@link UuidBindingAdvice}
 * (UUID 8-4-4-4-12 — 빈 값도 형식 오류)가 함께 정한다. 위반은 400 {@code VALIDATION_FAILED}(위치 = 파라미터 이름 —
 * {@code shared.presentation.rest.RequestErrors}).
 *
 * <ul>
 *   <li><b>정수</b>({@code int}·{@code Integer}·{@code long}·{@code Long} — {@code page}·{@code size}·댓글 삭제의 {@code version}):
 *       {@code -?[0-9]+}(ASCII 숫자)만 — 16진수({@code 0x10}·{@code #10}), 공백({@code " 20"}·{@code "1 0"}), {@code +} 부호,
 *       소수·지수, 전각·다른 문자 체계의 숫자는 {@code INVALID_FORMAT}. Spring 기본({@code NumberUtils.parseNumber})은 이것들을 받았다
 *       (P7-S-05). 형의 범위를 넘으면 {@code INVALID_FORMAT}(전과 같다), 계약 범위({@code @Min}·{@code @Max})는 그대로
 *       {@code OUT_OF_RANGE}.</li>
 *   <li><b>날짜</b>({@code LocalDate} — {@code dueBefore}·{@code dueAfter}): 본문 날짜와 같은 STRICT 판정 {@link DateTimeTexts#date}
 *       ({@code YYYY-MM-DD}, 4자리 연도, 달력에 있는 날) — 오프셋·시각 꼬리({@code 2026-10-25Z}·{@code +09:00})·부호 있는 확장 연도
 *       ({@code +10000-01-01} — DB 비교에서 이른 날짜처럼 읽혀 필터가 뒤집혔다, P7-S-03)는 {@code INVALID_FORMAT}, 0000~0999 년은
 *       {@code OUT_OF_RANGE}(D-063). {@code @DateTimeFormat(iso = DATE)} 는 이 편집기가 있으면 쓰이지 않는다(바인더의 편집기가 변환
 *       서비스보다 먼저다) — 그것만으로는 {@code +10000} 이 통과한다.</li>
 *   <li><b>빈 값</b>({@code ?size=}·이름만 {@code ?size}): {@link RejectedQueryValueException.Reason#EMPTY} — 기본값 있는·선택 파라미터는
 *       {@code INVALID_FORMAT}({@code @RequestParam(defaultValue)} 가 변환 전에 기본값으로 바꾸므로 요청의 원래 값으로 판정한다),
 *       필수(기본값 없음) 파라미터는 보내지 않은 것과 같은 {@code REQUIRED}.</li>
 *   <li><b>같은 파라미터를 두 번</b> 주면 첫 값이다(Spring 기본 — 반복 값은 쉼표로 이어 편집기에 오므로 원래 첫 값으로 판정한다).</li>
 * </ul>
 * 바인더 이름은 {@code @RequestParam} 의 HTTP 이름이다. 다른 바인더(경로 변수·본문)에도 등록되지만 그 형식(UUID·JSON)에는 쓰이지 않는다 —
 * 정수·날짜 경로 변수·헤더는 계약에 없다. 본문(JSON)의 정수·날짜는 Jackson 이 다룬다(D-063 — 이미 엄격).
 */
@ControllerAdvice
public class QueryScalarBindingAdvice {

    @InitBinder
    void strictScalars(WebDataBinder binder, WebRequest request) {
        String name = binder.getObjectName();
        String[] requestValues = name == null ? null : request.getParameterValues(name);
        StrictIntegerEditor integers = new StrictIntegerEditor(requestValues, false);
        binder.registerCustomEditor(int.class, integers);
        binder.registerCustomEditor(Integer.class, integers);
        StrictIntegerEditor longs = new StrictIntegerEditor(requestValues, true);
        binder.registerCustomEditor(long.class, longs);
        binder.registerCustomEditor(Long.class, longs);
        binder.registerCustomEditor(LocalDate.class, new StrictDateEditor(requestValues));
    }

    /** 요청의 원래 첫 값 — 없으면(파라미터를 보내지 않음) 받은 글자(= 기본값). */
    static String original(String[] requestValues, String text) {
        return requestValues != null && requestValues.length > 0 ? requestValues[0] : text;
    }

    /** {@code -?[0-9]+} 만. */
    static final class StrictIntegerEditor extends PropertyEditorSupport {

        private static final Pattern DECIMAL = Pattern.compile("-?[0-9]+");

        private final String[] requestValues;
        private final boolean wide;

        StrictIntegerEditor(String[] requestValues, boolean wide) {
            this.requestValues = requestValues;
            this.wide = wide;
        }

        @Override
        public void setAsText(String text) {
            String value = original(requestValues, text);
            if (value == null || value.isEmpty()) {
                throw new RejectedQueryValueException(RejectedQueryValueException.Reason.EMPTY);
            }
            if (!DECIMAL.matcher(value).matches()) {
                throw new IllegalArgumentException("not a decimal integer");
            }
            try {
                setValue(wide ? (Object) Long.parseLong(value) : (Object) Integer.parseInt(value));
            } catch (NumberFormatException beyondTheType) {
                throw new IllegalArgumentException("integer beyond the parameter type");
            }
        }

        @Override
        public String getAsText() {
            return getValue() == null ? "" : getValue().toString();
        }
    }

    /** {@link DateTimeTexts#date} — 형식 위반 {@code INVALID_FORMAT}, 0000~0999 년 {@code OUT_OF_RANGE}. */
    static final class StrictDateEditor extends PropertyEditorSupport {

        private final String[] requestValues;

        StrictDateEditor(String[] requestValues) {
            this.requestValues = requestValues;
        }

        @Override
        public void setAsText(String text) {
            String value = original(requestValues, text);
            if (value == null || value.isEmpty()) {
                throw new RejectedQueryValueException(RejectedQueryValueException.Reason.EMPTY);
            }
            DateTimeTexts.Parsed<LocalDate> parsed = DateTimeTexts.date(value);
            if (parsed.violation() == FieldErrorCode.OUT_OF_RANGE) {
                throw new RejectedQueryValueException(RejectedQueryValueException.Reason.OUT_OF_RANGE);
            }
            if (!parsed.isAccepted()) {
                throw new IllegalArgumentException("not a date in YYYY-MM-DD form");
            }
            setValue(parsed.value());
        }

        @Override
        public String getAsText() {
            return getValue() == null ? "" : getValue().toString();
        }
    }
}
