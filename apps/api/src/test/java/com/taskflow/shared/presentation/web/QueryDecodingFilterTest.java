package com.taskflow.shared.presentation.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.identity.infrastructure.security.SecurityConfiguration;
import jakarta.servlet.FilterChain;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.web.header.HeaderWriter;
import org.springframework.security.web.header.writers.CompositeHeaderWriter;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.ModelAndView;

/**
 * {@link QueryDecodingFilter} 의 판정 경로(D-086 P7-S-01) — 서블릿 컨테이너 없이: 원래 쿼리 판정, 컨테이너 해석의 강제(안전망)와 그것을
 * 폼·multipart 요청에서 하지 않는 것(본문 해석이 인증 앞으로 오지 않게), 거부의 보안 헤더·MVC 예외 처리기 위임. 실제 Tomcat 의 판정은
 * {@code security.MalformedQueryHttpSecurityTest}, 필터 순서·SQL 은 {@code QueryDecodingFilterOrderTest}.
 */
class QueryDecodingFilterTest {

    /** 운영 배선과 같은 작성기 — 보안 체인의 정본 목록을 묶은 것(P8-FIX-B5 ① — {@code SecurityConfiguration#securityHeaderWriter}). */
    private static final HeaderWriter CHAIN_HEADERS = new CompositeHeaderWriter(SecurityConfiguration.securityHeaderWriters());

    @Test
    void aDecodableQueryPassesAfterTheContainerDecodedIt() throws Exception {
        RecordingRequest request = new RecordingRequest("x=%ED%95%9C&size=1", null);
        Outcome outcome = filter(request);
        assertThat(outcome.passed()).isTrue();
        assertThat(outcome.resolved()).isEmpty();
        assertThat(request.parameterMapCalls).as("컨테이너 해석을 강제한다").isEqualTo(1);
    }

    @Test
    void anUndecodableQueryIsRejectedBeforeTheContainerParsesIt() throws Exception {
        RecordingRequest request = new RecordingRequest("x=%ED%A0%80", null);
        Outcome outcome = filter(request);
        assertThat(outcome.passed()).isFalse();
        assertThat(outcome.resolved()).singleElement().isInstanceOf(MalformedQueryException.class);
        assertThat(request.parameterMapCalls).as("나쁜 값을 컨테이너가 해석하지 않는다(예외 메시지에 값이 실린다)").isZero();
    }

    /** 원래 쿼리는 통과했지만 컨테이너가 해석하지 못함(파라미터 수 상한 등 — Tomcat InvalidParameterException) → 거부. */
    @Test
    void aContainerThatCannotDecodeTheParametersRejectsTheRequest() throws Exception {
        RecordingRequest request = new RecordingRequest("a&a", null);
        request.failure = new IllegalStateException("More than the maximum number of request parameters");
        Outcome outcome = filter(request);
        assertThat(outcome.passed()).isFalse();
        assertThat(outcome.resolved()).singleElement().isInstanceOf(MalformedQueryException.class);
    }

    /** 폼·multipart 는 컨테이너가 본문까지 해석하므로 강제하지 않는다 — 원래 쿼리 판정만 한다. */
    @ParameterizedTest
    @ValueSource(strings = {"multipart/form-data; boundary=x", "Multipart/Form-Data;boundary=x", "multipart/mixed",
        "application/x-www-form-urlencoded", "application/x-www-form-urlencoded; charset=UTF-8",
        "APPLICATION/X-WWW-FORM-URLENCODED"})
    void formAndMultipartRequestsAreNotParsedBeforeTheSecurityChain(String contentType) throws Exception {
        RecordingRequest decodable = new RecordingRequest("x=1", contentType);
        decodable.failure = new IllegalStateException("must not be called");
        assertThat(filter(decodable).passed()).as(contentType).isTrue();
        assertThat(decodable.parameterMapCalls).as(contentType).isZero();

        RecordingRequest undecodable = new RecordingRequest("x=%FF", contentType);
        assertThat(filter(undecodable).passed()).as("%s — 원래 쿼리 판정은 한다", contentType).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"application/json", "text/plain", "application/problem+json"})
    void otherBodiesStillHaveTheContainerDecodeTheQuery(String contentType) throws Exception {
        RecordingRequest request = new RecordingRequest("x=1", contentType);
        assertThat(filter(request).passed()).isTrue();
        assertThat(request.parameterMapCalls).as(contentType).isEqualTo(1);
    }

    /** 보안 체인을 지나지 않으므로 체인의 보안 헤더를 직접 단다 — 체인과 같은 작성기(CORP 포함 — P8-FIX-B5 ①). */
    @Test
    void theRejectionCarriesTheSecurityChainsDefaultHeaders() throws Exception {
        Outcome outcome = filter(new RecordingRequest("=1", null));
        MockHttpServletResponse response = outcome.response();
        assertThat(response.getHeader("Cache-Control")).isEqualTo("no-cache, no-store, max-age=0, must-revalidate");
        assertThat(response.getHeader("Pragma")).isEqualTo("no-cache");
        assertThat(response.getHeader("Expires")).isEqualTo("0");
        assertThat(response.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(response.getHeader("X-Frame-Options")).isEqualTo("DENY");
        assertThat(response.getHeader("X-XSS-Protection")).isEqualTo("0");
        assertThat(response.getHeader("Strict-Transport-Security")).as("보안 연결이 아니면 HSTS 없음").isNull();
        assertThat(response.getHeader("Cross-Origin-Resource-Policy")).isEqualTo("same-origin");
    }

    /** 헤더는 주입받은 작성기만 쓴다 — 거부할 때 한 번, 통과시킬 때는 쓰지 않는다(체인이 쓴다). */
    @Test
    void theInjectedWriterIsUsedOnlyForTheRejection() throws Exception {
        List<String> written = new ArrayList<>();
        HeaderWriter recording = (req, res) -> written.add(req.getQueryString());
        HandlerExceptionResolver resolver = (req, res, handler, ex) -> new ModelAndView();
        FilterChain chain = (req, res) -> { };
        new QueryDecodingFilter(resolver, recording).doFilter(new RecordingRequest("=1", null), new MockHttpServletResponse(), chain);
        new QueryDecodingFilter(resolver, recording).doFilter(new RecordingRequest("x=1", null), new MockHttpServletResponse(), chain);
        assertThat(written).containsExactly("=1");
    }

    /** 처리기가 응답을 만들지 못하면(일어나지 않아야 한다) 컨테이너 오류 디스패치로 400 — 그래도 체인으로 보내지 않는다. */
    @Test
    void withoutAResolverAnswerTheRequestStillEndsAs400() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        List<Boolean> passed = new ArrayList<>();
        FilterChain chain = (req, res) -> passed.add(true);
        HandlerExceptionResolver nothing = (req, res, handler, ex) -> null;
        new QueryDecodingFilter(nothing, CHAIN_HEADERS).doFilter(new RecordingRequest("x=%", null), response, chain);
        assertThat(passed).isEmpty();
        assertThat(response.getStatus()).isEqualTo(400);
    }

    @Test
    void theRejectionCarriesNoTraceOfTheQuery() {
        MalformedQueryException exception = new MalformedQueryException();
        assertThat(exception.getMessage()).doesNotContain("%").doesNotContain("=");
        assertThat(exception.getStackTrace()).as("스택을 만들지 않는다(로그에 남길 것도 없다)").isEmpty();
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────────

    private record Outcome(boolean passed, List<Exception> resolved, MockHttpServletResponse response) {
    }

    private static Outcome filter(MockHttpServletRequest request) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        List<Exception> resolved = new ArrayList<>();
        List<Boolean> passed = new ArrayList<>();
        HandlerExceptionResolver resolver = (req, res, handler, ex) -> {
            resolved.add(ex);
            return new ModelAndView();
        };
        FilterChain chain = (req, res) -> passed.add(true);
        new QueryDecodingFilter(resolver, CHAIN_HEADERS).doFilter(request, response, chain);
        return new Outcome(!passed.isEmpty(), resolved, response);
    }

    /** {@code getParameterMap()} 호출을 세고, 실패를 흉내 낼 수 있는 요청. */
    private static final class RecordingRequest extends MockHttpServletRequest {

        int parameterMapCalls;
        RuntimeException failure;

        RecordingRequest(String query, String contentType) {
            super("GET", "/api/v1/dashboard/my-tasks");
            setQueryString(query);
            setContentType(contentType);
        }

        @Override
        public Map<String, String[]> getParameterMap() {
            parameterMapCalls++;
            if (failure != null) {
                throw failure;
            }
            return super.getParameterMap();
        }
    }
}
