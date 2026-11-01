package com.taskflow.shared.presentation.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskflow.shared.presentation.web.QueryBooleanBindingAdvice.StrictBooleanEditor;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.TypeMismatchException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.context.request.ServletWebRequest;

/**
 * 쿼리 불리언 편집기(D-069 P5-S-03) — {@code true}·{@code false} 만, 요청의 원래 첫 값으로 판정(빈 값을 기본값으로 바꾼 뒤에도), 원래 값이
 * 없으면 받은 글자(기본값). 업무 오퍼레이션 전체의 회귀는 {@code security.Phase5InputSecurityTest#p5s03…}.
 */
class QueryBooleanBindingAdviceTest {

    @Test
    void onlyTheTwoLowercaseSpellingsAreAccepted() {
        assertThat(parse(null, "true")).isTrue();
        assertThat(parse(null, "false")).isFalse();
        for (String spelling : List.of("TRUE", "True", "yes", "on", "1", "no", "off", "0", "FALSE", "", " true",
                "false ", "t", "true,false")) {
            assertThatThrownBy(() -> parse(null, spelling)).as(spelling).isInstanceOf(IllegalArgumentException.class);
        }
    }

    /** {@code @RequestParam(defaultValue = "false")} 는 빈 값을 변환 전에 "false" 로 바꾼다 — 편집기는 원래 값("")을 본다. */
    @Test
    void theOriginalRequestValueIsJudgedNotTheSubstitutedDefault() {
        assertThatThrownBy(() -> parse(new String[] {""}, "false")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> parse(new String[] {null}, "false")).as("값 없는 이름(?archived)")
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(parse(null, "false")).as("파라미터 없음 — 기본값").isFalse();
    }

    /** 반복 값은 Spring 이 쉼표로 이어 넘긴다 — 원래 첫 값으로 판정(Spring 기본 "첫 값"과 같다). */
    @Test
    void repeatedValuesUseTheFirstOne() {
        assertThat(parse(new String[] {"true", "false"}, "true,false")).isTrue();
        assertThat(parse(new String[] {"false", "yes"}, "false,yes")).isFalse();
        assertThatThrownBy(() -> parse(new String[] {"yes", "true"}, "yes,true"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    /** 바인더 등록 — 원시·래퍼 모두, 바인더 이름(= {@code @RequestParam} 이름)의 원래 값으로. */
    @Test
    void theAdviceRegistersTheEditorForBothBooleanTypesUsingTheBinderName() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addParameter("archived", "");
        WebDataBinder binder = new WebDataBinder(null, "archived");
        new QueryBooleanBindingAdvice().strictBooleans(binder, new ServletWebRequest(request));
        assertThatThrownBy(() -> binder.convertIfNecessary("false", boolean.class))
                .isInstanceOf(TypeMismatchException.class);
        assertThatThrownBy(() -> binder.convertIfNecessary("false", Boolean.class))
                .isInstanceOf(TypeMismatchException.class);

        WebDataBinder absent = new WebDataBinder(null, "unassigned");
        new QueryBooleanBindingAdvice().strictBooleans(absent, new ServletWebRequest(request));
        assertThat(absent.convertIfNecessary("false", boolean.class)).isEqualTo(false);
        assertThatThrownBy(() -> absent.convertIfNecessary("yes", Boolean.class))
                .isInstanceOf(TypeMismatchException.class);
    }

    private static Boolean parse(String[] requestValues, String text) {
        StrictBooleanEditor editor = new StrictBooleanEditor(requestValues);
        editor.setAsText(text);
        return (Boolean) editor.getValue();
    }
}
