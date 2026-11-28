package com.taskflow.shared.presentation.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskflow.identity.infrastructure.security.SecurityConfiguration;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.Part;
import java.io.BufferedReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.web.header.HeaderWriter;
import org.springframework.security.web.header.writers.CompositeHeaderWriter;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.multipart.support.StandardServletMultipartResolver;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.ModelAndView;

/**
 * {@link MultipartGateFilter} 단위 회귀(P8-FIX-B12 — 리뷰 c2 R2: 처리기의 DEBUG 표식에 기대지 않는다). 요청은 {@link TrapRequest} — 파라미터·
 * 파트·본문 스트림을 읽으면 바로 실패한다(Tomcat 의 {@code Request} 는 {@code getParameter*} 에서 multipart 를 {@code parseParts(false)} 로,
 * {@code getParts}·{@code getPart} 에서 직접 해석한다 — 그 자리를 대신한다). 응답은 {@link NoSendErrorResponse} — {@code sendError} 를 부르면
 * 실패한다(ERROR 디스패치가 같은 본문을 다시 만난다). 실제 Tomcat 위의 판정 순서·해석 표식은 {@code Phase8Stage2RequestBodyHttpSecurityTest}.
 */
class MultipartGateFilterTest {

    private static final String MULTIPART = "multipart/form-data; boundary=p8b12";
    private static final String UPLOAD = "/api/v1/tasks/0190f7a2-1c00-7000-8000-000000000001/attachments";
    private static final HeaderWriter SECURITY_HEADERS =
            new CompositeHeaderWriter(SecurityConfiguration.securityHeaderWriters());

    @ParameterizedTest
    @ValueSource(strings = {UPLOAD, "/api/v1/comments/0190f7a2-1c00-7000-8000-000000000002/attachments",
        "/api/v1/tasks/not-a-uuid/attachments", "/api/v1/comments/x/attachments",
        "/api/v1/wiki/pages/0190f7a2-1c00-7000-8000-000000000003/files", "/api/v1/wiki/pages/not-a-uuid/files"})
    void aRequestDispatchPostToAnUploadPathIsPassedOnUntouched(String path) throws Exception {
        TrapRequest request = new TrapRequest("POST", path, MULTIPART, DispatcherType.REQUEST);
        Outcome outcome = run(request);
        assertThat(outcome.forwarded()).as("원래 요청 그대로 — D-052(핸들러 선택 전 해석)").isSameAs(request);
        assertThat(outcome.resolved()).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({
        "POST, /api/v1/auth/login", "POST, /api/v1/auth/register", "POST, /api/v1/auth/password-reset/confirm",
        "GET, /api/v1/auth/csrf", "HEAD, /api/v1/auth/csrf", "OPTIONS, /api/v1/auth/login", "PUT, /api/v1/auth/login",
        "PATCH, /api/v1/auth/login", "DELETE, /api/v1/auth/logout", "GET, /api/v1/tasks/x/attachments",
        "PUT, /api/v1/tasks/x/attachments", "PATCH, /api/v1/comments/x/attachments", "post, /api/v1/tasks/x/attachments",
        "POST, /api/v1/tasks/x/attachments/", "POST, /api/v1/tasks//attachments", "POST, /api/v1/tasks/a/b/attachments",
        "POST, /api/v1/projects/x/attachments", "POST, /api/v1/tasks/x/attachments/y", "POST, /api/v1/tasks/x/comments",
        "POST, /api/v1/no-such-endpoint", "GET, /actuator/health", "GET, /actuator/health/liveness", "GET, /actuator/info",
        "POST, /error", "POST, /v1/tasks/x/attachments",
        // 위키 파일(카드 W7) — POST /api/v1/wiki/pages/{id}/files 만 열린다. 그 옆의 경로·다른 메서드는 닫힌 채다
        "GET, /api/v1/wiki/pages/x/files", "PUT, /api/v1/wiki/pages/x/files", "post, /api/v1/wiki/pages/x/files",
        "POST, /api/v1/wiki/pages/x/files/", "POST, /api/v1/wiki/pages/x/files/y", "POST, /api/v1/wiki/pages//files",
        "POST, /api/v1/wiki/pages/a/b/files", "POST, /api/v1/wiki/pages/x", "POST, /api/v1/wiki/files/x/preview",
        "POST, /api/v1/wiki/pages/x/content", "DELETE, /api/v1/wiki/files/x", "POST, /api/v1/wiki/files/x"})
    void anyOtherMethodOrPathInTheRequestDispatchIsRefusedWith415BeforeTheBodyIsRead(String method, String path)
            throws Exception {
        assertRefused(new TrapRequest(method, path, MULTIPART, DispatcherType.REQUEST));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Multipart/Form-Data; boundary=p8b12", "MULTIPART/mixed; boundary=p8b12", "multipart/related",
        " multipart/form-data; boundary=p8b12", "multipart/form-data", "multipart/"})
    void everyMultipartSpellingIsJudgedCaseInsensitively(String contentType) throws Exception {
        assertRefused(new TrapRequest("POST", "/api/v1/auth/login", contentType, DispatcherType.REQUEST));
        TrapRequest upload = new TrapRequest("POST", UPLOAD, contentType, DispatcherType.REQUEST);
        assertThat(run(upload).forwarded()).as("업로드 경로는 같은 형식을 그대로 넘긴다").isSameAs(upload);
    }

    @ParameterizedTest
    @ValueSource(strings = {"text/plain", "application/json", "application/x-www-form-urlencoded", "application/multipart",
        "multipart", "text/plain; boundary=multipart/"})
    void aNonMultipartBodyIsNotTheGatesBusiness(String contentType) throws Exception {
        for (DispatcherType dispatch : DispatcherType.values()) {
            TrapRequest request = new TrapRequest("POST", "/api/v1/auth/login", contentType, dispatch);
            Outcome outcome = run(request);
            assertThat(outcome.forwarded()).as("%s %s", dispatch, contentType).isSameAs(request);
            assertThat(outcome.resolved()).isEmpty();
        }
        TrapRequest noBody = new TrapRequest("GET", "/api/v1/auth/csrf", null, DispatcherType.REQUEST);
        assertThat(run(noBody).forwarded()).isSameAs(noBody);
    }

    /**
     * ERROR·FORWARD·INCLUDE·ASYNC 디스패치는 업로드 경로에서도 해석하지 않는다 — Spring resolver 의 {@code isMultipart} 가 거짓이고, 파라미터·파트
     * 질의가 Tomcat 의 요청으로 가지 않는다(가면 {@link TrapRequest} 가 실패한다). 응답은 건드리지 않는다(원래 오류 그대로).
     */
    @ParameterizedTest
    @EnumSource(value = DispatcherType.class, names = {"ERROR", "FORWARD", "INCLUDE", "ASYNC"})
    void otherDispatchTypesNeverParseMultipartNotEvenOnAnUploadPath(DispatcherType dispatch) throws Exception {
        for (String path : List.of(UPLOAD, "/error", "/api/v1/auth/login")) {
            TrapRequest request = new TrapRequest("POST", path, MULTIPART, dispatch);
            Outcome outcome = run(request);
            assertThat(outcome.forwarded()).as("%s %s — 감싼 요청", dispatch, path).isNotSameAs(request).isNotNull();
            assertHidden(outcome.forwarded());
            assertThat(outcome.forwarded().getHeader("X-Trace-Probe")).as("다른 머리는 그대로").isEqualTo("kept");
            assertThat(outcome.forwarded().getRequestURI()).isEqualTo(path);
            assertThat(outcome.resolved()).as("응답을 쓰지 않는다").isEmpty();
            assertThat(outcome.response().getStatus()).isEqualTo(200);
        }
    }

    @Test
    void theRefusalIsWrittenWithoutSendErrorEvenWhenNoResolverAnswers() throws Exception {
        NoSendErrorResponse response = new NoSendErrorResponse();
        List<Exception> resolved = new ArrayList<>();
        HandlerExceptionResolver nobody = (request, ignored, handler, ex) -> {
            resolved.add(ex);
            return null;
        };
        boolean[] passed = {false};
        new MultipartGateFilter(nobody, SECURITY_HEADERS).doFilter(
                new TrapRequest("GET", "/api/v1/auth/csrf", MULTIPART, DispatcherType.REQUEST), response,
                (request, ignored) -> passed[0] = true);
        assertThat(passed[0]).isFalse();
        assertThat(resolved).singleElement().isInstanceOf(HttpMediaTypeNotSupportedException.class);
        assertThat(response.getStatus()).isEqualTo(415);
        assertThat(response.getHeader("Cross-Origin-Resource-Policy")).isEqualTo("same-origin");
    }

    // ── 도우미 ───────────────────────────────────────────────────────────────────

    private static void assertRefused(TrapRequest request) throws Exception {
        Outcome outcome = run(request);
        String shape = request.getDispatcherType() + " " + request.getMethod() + " " + request.getRequestURI() + " "
                + request.getContentType();
        assertThat(outcome.forwarded()).as("%s — 뒤로 넘기지 않는다", shape).isNull();
        assertThat(outcome.resolved()).as(shape).singleElement().isInstanceOf(HttpMediaTypeNotSupportedException.class);
        MockHttpServletResponse response = outcome.response();
        assertThat(response.getStatus()).as(shape).isEqualTo(415);
        assertThat(response.getHeader("Cross-Origin-Resource-Policy")).as("%s — CORP", shape).isEqualTo("same-origin");
        assertThat(response.getHeader("X-Content-Type-Options")).as("%s — nosniff", shape).isEqualTo("nosniff");
        assertThat(response.getHeader("X-Frame-Options")).as(shape).isEqualTo("DENY");
        assertThat(response.getHeader("Cache-Control")).as(shape).contains("no-store");
        assertHidden(outcome.resolverRequest());
    }

    /** multipart 가 보이지 않고, 파라미터·파트 질의가 Tomcat 의 요청(여기서는 {@link TrapRequest})으로 가지 않는다. */
    private static void assertHidden(HttpServletRequest request) throws Exception {
        assertThat(request.getContentType()).isNull();
        assertThat(request.getHeader("Content-Type")).isNull();
        assertThat(request.getHeader("content-type")).isNull();
        assertThat(Collections.list(request.getHeaders("Content-Type"))).isEmpty();
        assertThat(Collections.list(request.getHeaderNames())).noneMatch("Content-Type"::equalsIgnoreCase).contains("X-Trace-Probe");
        assertThat(new StandardServletMultipartResolver().isMultipart(request)).as("Spring resolver").isFalse();
        StandardServletMultipartResolver strict = new StandardServletMultipartResolver();
        strict.setStrictServletCompliance(true);
        assertThat(strict.isMultipart(request)).as("Spring resolver (strict)").isFalse();
        assertThat(request.getParameter("file")).isNull();
        assertThat(request.getParameterMap()).isEmpty();
        assertThat(Collections.list(request.getParameterNames())).isEmpty();
        assertThat(request.getParameterValues("file")).isNull();
        assertThatThrownBy(request::getParts).isInstanceOf(ServletException.class);
        assertThatThrownBy(() -> request.getPart("file")).isInstanceOf(ServletException.class);
    }

    private static Outcome run(TrapRequest request) throws Exception {
        NoSendErrorResponse response = new NoSendErrorResponse();
        List<Exception> resolved = new ArrayList<>();
        HttpServletRequest[] resolverRequest = {null};
        HandlerExceptionResolver resolver = (seen, written, handler, ex) -> {
            resolved.add(ex);
            resolverRequest[0] = seen;
            written.setStatus(415);
            return new ModelAndView();
        };
        HttpServletRequest[] forwarded = {null};
        new MultipartGateFilter(resolver, SECURITY_HEADERS).doFilter(request, response,
                (passedOn, ignored) -> forwarded[0] = (HttpServletRequest) passedOn);
        return new Outcome(forwarded[0], resolved, resolverRequest[0], response);
    }

    private record Outcome(HttpServletRequest forwarded, List<Exception> resolved,
            HttpServletRequest resolverRequest, MockHttpServletResponse response) {
    }

    /** 파라미터·파트·본문을 읽으면 실패하는 요청 — Tomcat 이 본문을 해석하는 자리를 대신한다. */
    private static final class TrapRequest extends MockHttpServletRequest {

        TrapRequest(String method, String path, String contentType, DispatcherType dispatch) {
            super(method, path);
            setServletPath(path);
            setDispatcherType(dispatch);
            if (contentType != null) {
                setContentType(contentType);
            }
            addHeader("X-Trace-Probe", "kept");
        }

        private static AssertionError touched(String what) {
            return new AssertionError("the request body was touched through " + what);
        }

        @Override
        public String getParameter(String name) {
            throw touched("getParameter");
        }

        @Override
        public Map<String, String[]> getParameterMap() {
            throw touched("getParameterMap");
        }

        @Override
        public Enumeration<String> getParameterNames() {
            throw touched("getParameterNames");
        }

        @Override
        public String[] getParameterValues(String name) {
            throw touched("getParameterValues");
        }

        @Override
        public Collection<Part> getParts() {
            throw touched("getParts");
        }

        @Override
        public Part getPart(String name) {
            throw touched("getPart");
        }

        @Override
        public ServletInputStream getInputStream() {
            throw touched("getInputStream");
        }

        @Override
        public BufferedReader getReader() {
            throw touched("getReader");
        }
    }

    /** {@code sendError} 를 부르면 실패하는 응답. */
    private static final class NoSendErrorResponse extends MockHttpServletResponse {

        @Override
        public void sendError(int status, String errorMessage) throws IOException {
            throw new AssertionError("sendError(" + status + ") — would start an ERROR dispatch");
        }

        @Override
        public void sendError(int status) throws IOException {
            throw new AssertionError("sendError(" + status + ") — would start an ERROR dispatch");
        }
    }
}
