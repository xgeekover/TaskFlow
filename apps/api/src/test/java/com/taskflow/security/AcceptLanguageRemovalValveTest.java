package com.taskflow.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import com.taskflow.shared.infrastructure.config.AcceptLanguageRemovalValve;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import org.apache.catalina.connector.Connector;
import org.apache.catalina.connector.Request;
import org.apache.catalina.connector.Response;
import org.apache.catalina.valves.ValveBase;
import org.apache.tomcat.util.http.MimeHeaders;
import org.junit.jupiter.api.Test;

/**
 * P8-FIX-B1 — {@link AcceptLanguageRemovalValve} 단위: 다음 밸브가 보는 요청에는 {@code Accept-Language} 가 한 줄도 없고(이름의 대소문자·
 * 줄 수와 무관), 다른 헤더는 그대로이며, 로캘은 서버 기본값이다. 실제 동작(내장 Tomcat·모든 엔드포인트)은
 * {@code AcceptLanguageHttpSecurityTest}.
 */
class AcceptLanguageRemovalValveTest {

    private static final String ELEVEN = "en, ko;q=0.9, fr;q=0.8, de;q=0.7, es;q=0.6, it;q=0.5, ja;q=0.4, zh;q=0.3, pt;q=0.2, "
            + "ru;q=0.1, nl;q=0.05";

    /** 이 밸브가 지키는 Tomcat 11.0.27 동작 — 로캘이 커넥터 상한(기본 10)을 넘으면 첫 {@code getLocale()} 이 던진다. */
    @Test
    void withoutTheValveTomcatRefusesMoreThanTenLocales() {
        Request request = request("Accept-Language", ELEVEN);
        assertThatIllegalArgumentException().isThrownBy(request::getLocale).withMessageContaining("[10]");
    }

    @Test
    void theNextValveSeesNoAcceptLanguageLineAndEveryOtherHeader() throws Exception {
        Request request = request("Accept-Language", "en, ko;q=0.9, fr;q=0.8, de;q=0.7, es;q=0.6, it;q=0.5",
                "Accept", "application/json",
                "accept-language", "ja;q=0.4, zh;q=0.3, pt;q=0.2, ru;q=0.1, nl;q=0.05",
                "Cookie", "a=b",
                "ACCEPT-LANGUAGE", "ko");
        Probe next = new Probe();
        AcceptLanguageRemovalValve valve = new AcceptLanguageRemovalValve();
        valve.setNext(next);

        valve.invoke(request, new Response(new org.apache.coyote.Response()));

        assertThat(next.invocations).isEqualTo(1);
        assertThat(next.acceptLanguage).as("Accept-Language 줄이 하나도 없다").isEmpty();
        assertThat(next.headerNames).as("다른 헤더는 그대로").containsExactly("Accept", "Cookie");
        assertThat(next.locale).as("헤더가 없으면 서버 기본 로캘").isEqualTo(Locale.getDefault());
    }

    @Test
    void aRequestWithoutTheHeaderPassesUnchanged() throws Exception {
        Request request = request("Accept", "application/json");
        Probe next = new Probe();
        AcceptLanguageRemovalValve valve = new AcceptLanguageRemovalValve();
        valve.setNext(next);

        valve.invoke(request, new Response(new org.apache.coyote.Response()));

        assertThat(next.invocations).isEqualTo(1);
        assertThat(next.headerNames).containsExactly("Accept");
        assertThat(next.locale).isEqualTo(Locale.getDefault());
    }

    @Test
    void declaresAsyncSupport() {
        assertThat(new AcceptLanguageRemovalValve().isAsyncSupported())
                .as("비동기 지원 — 아니면 엔진의 모든 요청이 비동기 불가가 된다").isTrue();
    }

    /** 헤더(이름, 값 …)를 받은 순서대로 담은 Tomcat 요청 — 커넥터는 기본값(로캘 상한 10). */
    private static Request request(String... namesAndValues) {
        org.apache.coyote.Request coyote = new org.apache.coyote.Request();
        MimeHeaders headers = coyote.getMimeHeaders();
        for (int i = 0; i < namesAndValues.length; i += 2) {
            headers.addValue(namesAndValues[i]).setString(namesAndValues[i + 1]);
        }
        return new Request(new Connector(), coyote);
    }

    /** 다음 밸브 — 받은 요청의 {@code Accept-Language} 값·헤더 이름·로캘을 적어 둔다. */
    private static final class Probe extends ValveBase {

        int invocations;
        List<String> acceptLanguage;
        List<String> headerNames;
        Locale locale;

        Probe() {
            super(true);
        }

        @Override
        public void invoke(Request request, Response response) {
            invocations++;
            acceptLanguage = Collections.list(request.getHeaders("Accept-Language"));
            headerNames = Collections.list(request.getHeaderNames());
            locale = request.getLocale();
        }
    }
}
