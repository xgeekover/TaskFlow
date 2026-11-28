package com.taskflow.shared.presentation.web;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.Part;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.security.web.header.HeaderWriter;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.servlet.HandlerExceptionResolver;

/**
 * multipart 본문은 <b>업로드 세 경로에서만</b> 해석한다 (P8-FIX-B12 — P8-S-07, D-052 를 업로드 경로 밖에서 바꾼 사용자 승인 2026-11-20).
 * 해석을 허락하는 것은 REQUEST 디스패치 ∧ {@code POST} ∧ {@code /api/v1/tasks/{id}/attachments}·{@code /api/v1/comments/{id}/attachments}
 * ·{@code /api/v1/wiki/pages/{id}/files}(위키 파일 — 카드 W7, D-125) ({@code {id}} = 비어 있지 않은 경로 조각 하나 — UUID 인지 보지 않는다, UUID 판정은 지금처럼 핸들러 쪽 404)뿐이다. 그 세 경로 안의 D-052 순서
 * (크기 초과 413·깨진 multipart 400 이 경로 ID 404 보다 먼저 — {@code resolve-lazily: false})는 그대로다.
 *
 * <ul>
 *   <li><b>판정 기준</b>: {@code Content-Type} 의 앞뒤 공백을 뗀 값이 {@code multipart/} 로 시작하면(대소문자 무시, 매개변수 무관) 대상이다 —
 *       Spring {@code StandardServletMultipartResolver.isMultipart}({@code multipart/} 접두사, 대소문자 무시)와 Tomcat
 *       {@code Request.parseParameters}(앞뒤 공백을 떼고 소문자로 바꾼 {@code multipart/form-data} — tomcat-embed-core 11.0.27
 *       {@code MediaType.parseMediaTypeOnly}, 리뷰 B12 R5)가 해석할 값을 모두 덮는다.</li>
 *   <li><b>REQUEST 디스패치</b>: 허락되지 않은 메서드·경로면 본문을 읽기 전에 415 {@code UNSUPPORTED_MEDIA_TYPE} problem 을 쓴다. 쓰는 방식은
 *       {@link QueryDecodingFilter} 와 같다 — MVC 예외 처리기({@link HttpMediaTypeNotSupportedException} → 핸들러 선택의 415 와 같은 본문) +
 *       보안 체인과 같은 보안 헤더 작성기(CORP 포함 — 이 필터는 체인의 응답 래퍼 안이라 체인도 쓰지만, 직접 부르는 것이 무해하고 자리를 옮겨도
 *       맞다 — 리뷰 c3 R2). {@code sendError} 는 쓰지 않는다 — ERROR 디스패치가 같은 본문을 다시 만나기 때문이다. 상태만 쓰는
 *       {@code setStatus(415)} 는 어느 처리기도 답하지 않을 때(처리기가 {@code null})의 대비다. 예외 처리기 자신이 실패하면(예: 클라이언트가
 *       {@code image/png} 만 받는다) 기본 처리기({@code DefaultHandlerExceptionResolver})의 {@code sendError(415)} 로 떨어질 수 있다 —
 *       그 ERROR 디스패치도 multipart 를 숨긴 요청을 받으므로(아래) 해석되지 않는다({@link QueryDecodingFilter} 도 같다. Spring 의 일반
 *       동작을 읽은 것이고 실행하지 않았다 — 리뷰 B12 R2).</li>
 *   <li><b>그 밖의 디스패치(ERROR·FORWARD·INCLUDE·ASYNC)는 어떤 경우에도 해석하지 않는다</b>: 응답은 원래 오류 그대로(예: 방화벽 거부의
 *       400 {@code MALFORMED_REQUEST})이고, 뒤로는 multipart 를 숨긴 요청({@link MultipartHiddenRequest})을 넘긴다. 해석하는 자리 둘을 함께
 *       닫는다: ⓐ {@code DispatcherServlet.checkMultipart} → resolver 의 {@code isMultipart}(래퍼의 {@code Content-Type} 이 없다),
 *       ⓑ Tomcat 자신 — {@code Request.parseParameters} 는 {@code multipart/form-data} 면 메서드 판정 전에 {@code parseParts(false)} 를
 *       부르므로(tomcat-embed-core 11.0.27 — 리뷰 c2 R2) 래퍼는 {@code getParameter*}·{@code getParts}·{@code getPart} 를 Tomcat 의
 *       요청으로 넘기지 않는다({@code getContentType} 만 숨기면 Tomcat 은 자기 요청을 읽어 ⓑ 가 남는다).</li>
 * </ul>
 *
 * <p><b>자리 — 보안 체인({@code FilterChainProxy}) 뒤, DispatcherServlet 앞</b>({@link WebFilterConfiguration#MULTIPART_GATE_FILTER_ORDER}). 그래서
 * 방화벽 거부(400 — {@code ;}·{@code //} 모양 포함), 인증 401, CSRF 403 이 지금처럼 먼저다. 체인의 필터는 파라미터·파트를 읽지 않는다(CSRF
 * 토큰은 머리로만 — D-012a). 이 필터는 {@code OncePerRequestFilter} 가 아니다 — 그것은 기본값으로 ASYNC·ERROR 디스패치를 건너뛰고, 처리 중
 * 표시가 남은 동안의 중첩 FORWARD·INCLUDE 도 건너뛴다. 모든 디스패치에서 매번 판정한다(두 번 감싸도 같다).
 *
 * <p><b>경로 — 디코드된 서블릿 경로</b>({@code getServletPath()} + {@code getPathInfo()}), 원래 {@code getRequestURI()} 가 아니다(리뷰 c3 R4).
 * Spring 의 경로 매칭도 디코드된 경로 조각을 보므로, 허락되는 요청은 업로드 처리기가 받을 요청과 같다(보통 문자의 퍼센트 인코딩
 * {@code %61ttachments} 도 업로드 처리기로 가므로 허락한다 — 해석 자리가 새로 열리지 않는다). 원래 URI 를 맞추면 그런 변종이 415 가 될 뿐
 * 안전 차이는 없다. {@code ;}·{@code //}·{@code %2F}·{@code %00} 은 방화벽·컨테이너가 이 판정 전에 거부한다.
 */
public final class MultipartGateFilter extends HttpFilter {

    /**
     * 업로드 세 경로 — Task·댓글 첨부와 위키 파일({@code /api/v1/wiki/pages/{id}/files} — 카드 W7, D-125). {@code {id}} 는 비어 있지 않은 경로
     * 조각 하나(UUID 검사 없음). 끝 슬래시는 매핑되지 않으므로 맞지 않는다.
     */
    static final Pattern UPLOAD_PATH = Pattern.compile(
            "/api/v1/(?:(?:tasks|comments)/[^/]+/attachments|wiki/pages/[^/]+/files)");

    private static final String MULTIPART_PREFIX = "multipart/";

    private final transient HandlerExceptionResolver handlerExceptionResolver;

    /** 보안 체인이 쓰는 보안 헤더 작성기 그대로 — {@link QueryDecodingFilter} 와 같은 빈. */
    private final transient HeaderWriter securityHeaders;

    public MultipartGateFilter(HandlerExceptionResolver handlerExceptionResolver, HeaderWriter securityHeaders) {
        this.handlerExceptionResolver = handlerExceptionResolver;
        this.securityHeaders = securityHeaders;
    }

    @Override
    protected void doFilter(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        if (!isMultipart(request)) {
            chain.doFilter(request, response);
            return;
        }
        if (request.getDispatcherType() != DispatcherType.REQUEST) {
            chain.doFilter(new MultipartHiddenRequest(request), response); // ERROR·FORWARD·INCLUDE·ASYNC — 해석하지 않는다
            return;
        }
        if (isUploadRequest(request)) {
            chain.doFilter(request, response); // D-052 그대로 — DispatcherServlet 이 핸들러를 고르기 전에 해석한다
            return;
        }
        reject(new MultipartHiddenRequest(request), response);
    }

    /** 어느 해석기(Spring·Tomcat)든 multipart 로 볼 수 있는 {@code Content-Type} 인가 — 넓게 본다. */
    static boolean isMultipart(HttpServletRequest request) {
        String contentType = request.getContentType();
        return contentType != null
                && contentType.trim().regionMatches(true, 0, MULTIPART_PREFIX, 0, MULTIPART_PREFIX.length());
    }

    /** REQUEST 디스패치에서 해석을 허락하는 요청 — {@code POST} ∧ 업로드 세 경로(디코드된 서블릿 경로). */
    static boolean isUploadRequest(HttpServletRequest request) {
        return "POST".equals(request.getMethod()) && UPLOAD_PATH.matcher(decodedPath(request)).matches();
    }

    private static String decodedPath(HttpServletRequest request) {
        String servletPath = request.getServletPath();
        String pathInfo = request.getPathInfo();
        return (servletPath == null ? "" : servletPath) + (pathInfo == null ? "" : pathInfo);
    }

    private void reject(HttpServletRequest request, HttpServletResponse response) throws IOException {
        if (response.isCommitted()) {
            return;
        }
        securityHeaders.writeHeaders(request, response);
        HttpMediaTypeNotSupportedException refused =
                new HttpMediaTypeNotSupportedException("multipart is accepted only on the attachment upload paths");
        if (handlerExceptionResolver.resolveException(request, response, null, refused) == null) {
            response.setStatus(HttpServletResponse.SC_UNSUPPORTED_MEDIA_TYPE); // sendError 아님 — ERROR 디스패치를 만들지 않는다
        }
    }

    private static boolean isContentType(String headerName) {
        return "Content-Type".equalsIgnoreCase(headerName);
    }

    /**
     * multipart 를 숨긴 요청 — {@code Content-Type} 이 없고, 파라미터는 비어 있으며 파트는 없다(multipart 요청이 아니라는 서블릿 규약대로
     * {@link ServletException}). 어느 메서드도 Tomcat 의 요청으로 넘기지 않으므로 Tomcat 이 본문을 파라미터·파트로 해석하지 않는다. 본문
     * 스트림({@code getInputStream})은 숨기지 않는다 — 바이트를 읽는 것은 해석이 아니다.
     */
    static final class MultipartHiddenRequest extends HttpServletRequestWrapper {

        private static final String NOT_MULTIPART = "multipart is not parsed for this request";

        MultipartHiddenRequest(HttpServletRequest request) {
            super(request);
        }

        @Override
        public String getContentType() {
            return null;
        }

        @Override
        public String getHeader(String name) {
            return isContentType(name) ? null : super.getHeader(name);
        }

        @Override
        public Enumeration<String> getHeaders(String name) {
            return isContentType(name) ? Collections.emptyEnumeration() : super.getHeaders(name);
        }

        @Override
        public Enumeration<String> getHeaderNames() {
            Enumeration<String> names = super.getHeaderNames();
            if (names == null) {
                return null;
            }
            List<String> kept = new ArrayList<>();
            for (String name : Collections.list(names)) {
                if (!isContentType(name)) {
                    kept.add(name);
                }
            }
            return Collections.enumeration(kept);
        }

        @Override
        public String getParameter(String name) {
            return null;
        }

        @Override
        public Map<String, String[]> getParameterMap() {
            return Map.of();
        }

        @Override
        public Enumeration<String> getParameterNames() {
            return Collections.emptyEnumeration();
        }

        @Override
        public String[] getParameterValues(String name) {
            return null;
        }

        @Override
        public Collection<Part> getParts() throws ServletException {
            throw new ServletException(NOT_MULTIPART);
        }

        @Override
        public Part getPart(String name) throws ServletException {
            throw new ServletException(NOT_MULTIPART);
        }
    }
}
