package com.taskflow.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import com.taskflow.shared.infrastructure.config.RejectedPathErrorPageValve;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import org.apache.catalina.Context;
import org.apache.catalina.connector.Connector;
import org.apache.catalina.connector.Request;
import org.apache.catalina.connector.Response;
import org.apache.catalina.core.StandardContext;
import org.apache.catalina.valves.ValveBase;
import org.apache.tomcat.util.http.MimeHeaders;
import org.junit.jupiter.api.Test;

/**
 * P8-T07 리뷰 R5 — {@link RejectedPathErrorPageValve} 는 {@code MappingData.context} 만 정하므로 루트 컨텍스트에서만 맞다. 컨텍스트 경로가
 * 있는 컨텍스트(예: {@code server.servlet.context-path} 를 설정)에 붙이면 생성자가 거부해 기동이 실패한다 — 조용히 틀린 답을 내지 않는다.
 * 실제 동작은 {@code ContainerPathRejectionHttpSecurityTest}(내장 Tomcat).
 *
 * <p>P8-FIX-B2 ④(P8-FIX-B1 리뷰 R1) — {@code normalise()} 의 {@code Accept-Language} 제거(이중 방어)를 <b>이 테스트 혼자</b> 지킨다: 엔진의
 * {@code AcceptLanguageRemovalValve} 없이 이 밸브만 부른다(실제 HTTP 테스트에서는 엔진 밸브가 먼저 지워 이 줄을 빼도 녹색이다). 가드:
 * 그 줄을 빼면 {@link #aRejectedPathRequestReachesTheNextValveWithoutAcceptLanguage} 가 빨강이다.
 */
class RejectedPathErrorPageValveTest {

    /** 로캘 11개(커넥터 기본 상한 10 초과)를 두 줄로 — 줄마다는 상한 안이지만 합치면 넘는다. */
    private static final String FIRST_LINE = "en, ko;q=0.9, fr;q=0.8, de;q=0.7, es;q=0.6, it;q=0.5";
    private static final String SECOND_LINE = "ja;q=0.4, zh;q=0.3, pt;q=0.2, ru;q=0.1, nl;q=0.05";
    /** 컨테이너가 경로의 뜻(인코딩된 슬래시)으로 거부하는 경로 — 퍼센트 이스케이프 문법은 올바르다. */
    private static final String REJECTED_PATH = "/api/v1/tasks/a%2Fb";

    @Test
    void acceptsTheRootContextAndDeclaresAsyncSupport() {
        RejectedPathErrorPageValve valve = new RejectedPathErrorPageValve(context(""));
        assertThat(valve.isAsyncSupported()).as("비동기 지원 — 아니면 호스트의 모든 요청이 비동기 불가가 된다").isTrue();
    }

    @Test
    void refusesAContextWithAPath() {
        assertThatIllegalArgumentException().isThrownBy(() -> new RejectedPathErrorPageValve(context("/taskflow")))
                .withMessageContaining("root context").withMessageContaining("/taskflow");
    }

    @Test
    void aRejectedPathRequestReachesTheNextValveWithoutAcceptLanguage() throws Exception {
        assertThatIllegalArgumentException().as("전제 — 같은 요청을 정리 없이 읽으면 Tomcat 이 로캘 11개를 거부한다")
                .isThrownBy(() -> rejectedRequest().getLocale()).withMessageContaining("[10]");
        Request request = rejectedRequest();
        Response response = rejected(request);
        Context root = context("");
        RejectedPathErrorPageValve valve = new RejectedPathErrorPageValve(root);
        Probe next = new Probe();
        valve.setNext(next);

        valve.invoke(request, response);

        assertThat(next.invocations).isEqualTo(1);
        assertThat(next.context).as("거부된 경로의 요청 → 앱 컨텍스트가 붙는다(오류 페이지로)").isSameAs(root);
        assertThat(next.acceptLanguage).as("Accept-Language 줄이 하나도 없다(두 줄 다)").isEmpty();
        assertThat(next.localeFailure).as("getLocale() 이 던지지 않는다").isNull();
        assertThat(next.locale).as("헤더가 없으면 서버 기본 로캘").isEqualTo(Locale.getDefault());
        assertThat(next.headerNames).as("자격 증명·본문 형식도 지우고 그 밖의 헤더는 그대로").containsExactly("Accept");
    }

    @Test
    void aRequestTheContainerDidNotRejectPassesUnchanged() throws Exception {
        Request request = request("Accept-Language", "ko", "Cookie", "a=b");
        request.getCoyoteRequest().method().setString("GET");
        request.getCoyoteRequest().requestURI().setString("/api/v1/tasks");
        RejectedPathErrorPageValve valve = new RejectedPathErrorPageValve(context(""));
        Probe next = new Probe();
        valve.setNext(next);

        valve.invoke(request, new Response(new org.apache.coyote.Response()));

        assertThat(next.invocations).isEqualTo(1);
        assertThat(next.context).as("오류가 아닌 요청 — 컨텍스트를 붙이지 않는다").isNull();
        assertThat(next.acceptLanguage).as("정리하지 않는다(정리는 거부된 경로에만)").containsExactly("ko");
        assertThat(next.headerNames).containsExactly("Accept-Language", "Cookie");
    }

    /** 컨테이너가 경로를 거부한 요청 — 요청 줄 온전, 컨텍스트 없음, 로캘 11개(두 줄)·쿠키·본문 형식. */
    private static Request rejectedRequest() {
        Request request = request("Accept-Language", FIRST_LINE,
                "Accept", "application/json",
                "Cookie", "SESSION=placeholder",
                "accept-language", SECOND_LINE,
                "Content-Type", "application/json; charset=UTF-8");
        request.getCoyoteRequest().method().setString("GET");
        request.getCoyoteRequest().requestURI().setString(REJECTED_PATH);
        return request;
    }

    /** {@code CoyoteAdapter} 의 {@code sendError(400)} 직후처럼 — 상태 400, 오류 보고가 필요한 응답. */
    private static Response rejected(Request request) {
        org.apache.coyote.Response coyote = new org.apache.coyote.Response();
        coyote.setStatus(400);
        coyote.setError();
        Response response = new Response(coyote);
        response.setRequest(request);
        return response;
    }

    /** 헤더(이름, 값 …)를 받은 순서대로 담은 Tomcat 요청 — 커넥터는 기본값(로캘 상한 10), 엔진 밸브 없음. */
    private static Request request(String... namesAndValues) {
        org.apache.coyote.Request coyote = new org.apache.coyote.Request();
        MimeHeaders headers = coyote.getMimeHeaders();
        for (int i = 0; i < namesAndValues.length; i += 2) {
            headers.addValue(namesAndValues[i]).setString(namesAndValues[i + 1]);
        }
        return new Request(new Connector(), coyote);
    }

    private static StandardContext context(String path) {
        StandardContext context = new StandardContext();
        context.setPath(path);
        return context;
    }

    /** 다음 밸브 — 받은 요청의 컨텍스트·{@code Accept-Language} 값·헤더 이름·로캘(또는 로캘 해석 실패)을 적어 둔다. */
    private static final class Probe extends ValveBase {

        int invocations;
        Context context;
        List<String> acceptLanguage;
        List<String> headerNames;
        Locale locale;
        IllegalArgumentException localeFailure;

        Probe() {
            super(true);
        }

        @Override
        public void invoke(Request request, Response response) {
            invocations++;
            context = request.getContext();
            acceptLanguage = Collections.list(request.getHeaders("Accept-Language"));
            headerNames = Collections.list(request.getHeaderNames());
            try {
                locale = request.getLocale();
            } catch (IllegalArgumentException e) {
                localeFailure = e;
            }
        }
    }
}
