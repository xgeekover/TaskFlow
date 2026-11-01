package com.taskflow.shared.presentation.web;

import java.beans.PropertyEditorSupport;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.InitBinder;
import org.springframework.web.context.request.WebRequest;

/**
 * 쿼리 파라미터의 불리언은 계약 {@code type: boolean} 의 두 철자 {@code true}·{@code false}(소문자 그대로)만 받는다 — 모든 컨트롤러·모든
 * 오퍼레이션(D-069 P5-S-03: D-063 의 "JSON 은 계약의 유형 그대로만" 원칙을 쿼리로 넓힌 것). 그 밖의 값({@code yes}·{@code on}·{@code 1}·
 * {@code TRUE}·{@code maybe} …)과 빈 값은 400 {@code VALIDATION_FAILED}({@code INVALID_FORMAT}, 위치 = 파라미터 이름 — 형식 불일치가
 * {@code MethodArgumentTypeMismatchException} 으로 {@code shared.presentation.rest.RequestErrors} 에 간다).
 *
 * <ul>
 *   <li>Spring 기본은 넓다: 변환 서비스의 {@code StringToBooleanConverter} 와 기본 편집기 {@code CustomBooleanEditor} 가
 *       {@code true/on/yes/1}·{@code false/off/no/0} 을 대소문자 없이 받는다. 변환 서비스에 변환기를 더하는 것으로는 부족하다 — 변환이 실패하면
 *       기본 편집기로 다시 시도한다({@link UuidBindingAdvice} 와 같은 이유). 그래서 바인더마다 편집기를 등록한다(편집기가 먼저 쓰인다).</li>
 *   <li><b>빈 값</b>: {@code @RequestParam(defaultValue = …)} 는 빈 값({@code ?archived=})을 변환 <b>전에</b> 기본값으로 바꿔 편집기는
 *       기본값 글자만 받는다. 그래서 편집기는 요청의 원래 값({@code getParameterValues} — {@code @RequestParam} 의 바인더 이름은 파라미터
 *       이름이다)으로 판정하고, 원래 값이 없을 때(파라미터를 보내지 않음)만 받은 글자(= 기본값)를 판정한다.</li>
 *   <li><b>같은 파라미터를 두 번</b> 주면 첫 값이다({@code archived=true&archived=false} = true) — Spring 기본(변환 서비스의 배열 → 단일
 *       값 변환)과 같게 둔다(D-069 — 기록만). 첫 값이 두 철자가 아니면 400.</li>
 *   <li>본문(JSON)의 불리언은 Jackson 이 다루므로 이 편집기와 무관하다(D-063 — 이미 엄격). 경로 변수·헤더의 불리언은 계약에 없다.</li>
 * </ul>
 */
@ControllerAdvice
public class QueryBooleanBindingAdvice {

    @InitBinder
    void strictBooleans(WebDataBinder binder, WebRequest request) {
        String name = binder.getObjectName();
        StrictBooleanEditor editor = new StrictBooleanEditor(name == null ? null : request.getParameterValues(name));
        binder.registerCustomEditor(boolean.class, editor);
        binder.registerCustomEditor(Boolean.class, editor);
    }

    /** {@code true}·{@code false} 만 — 요청의 원래 첫 값이 있으면 그것을, 없으면 받은 글자(기본값)를 판정한다. */
    static final class StrictBooleanEditor extends PropertyEditorSupport {

        private final String[] requestValues;

        StrictBooleanEditor(String[] requestValues) {
            this.requestValues = requestValues;
        }

        @Override
        public void setAsText(String text) {
            String value = requestValues != null && requestValues.length > 0 ? requestValues[0] : text;
            if ("true".equals(value)) {
                setValue(Boolean.TRUE);
            } else if ("false".equals(value)) {
                setValue(Boolean.FALSE);
            } else {
                throw new IllegalArgumentException("not true or false");
            }
        }

        @Override
        public String getAsText() {
            return getValue() instanceof Boolean value ? value.toString() : "";
        }
    }
}
