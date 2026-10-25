package com.taskflow.shared.presentation.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.HexFormat;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.MDC;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 요청마다 traceId 를 만들어 MDC·요청 속성·응답 헤더 {@code X-Trace-Id} 에 싣는다 (D-033).
 *
 * <p>수신 헤더({@code X-Trace-Id}, {@code traceparent} 등)는 신뢰하지 않는다 — 로그 위조·추적 혼동을 막기 위해 항상
 * 서버가 생성한다. 같은 요청의 ERROR/ASYNC 디스패치는 요청 속성의 값을 다시 쓴다(오류 응답의 traceId 가 헤더와 같도록).
 * Spring Security 필터 체인보다 먼저 실행돼야 401/403 응답에도 traceId 가 들어간다 ({@link WebFilterConfiguration}).
 */
public final class TraceIdFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Trace-Id";
    public static final String MDC_KEY = "traceId";
    public static final String REQUEST_ATTRIBUTE = TraceIdFilter.class.getName() + ".TRACE_ID";

    private static final HexFormat HEX = HexFormat.of();

    /** 현재 요청의 traceId. 필터를 거치지 않은 요청이면 MDC 값(없으면 null). */
    public static String currentTraceId(HttpServletRequest request) {
        return request.getAttribute(REQUEST_ATTRIBUTE) instanceof String traceId ? traceId : MDC.get(MDC_KEY);
    }

    /**
     * 현재 요청의 traceId. 필터를 거치지 않은 요청(예: 필터 없는 MockMvc)이라 없으면 새로 만들어 요청 속성에 남긴다 —
     * problem 응답의 {@code traceId} 는 계약상 필수 문자열이다(같은 요청에서 다시 부르면 같은 값).
     */
    public static String currentOrNewTraceId(HttpServletRequest request) {
        String traceId = currentTraceId(request);
        if (traceId == null) {
            traceId = newTraceId();
            request.setAttribute(REQUEST_ATTRIBUTE, traceId);
        }
        return traceId;
    }

    @Override
    protected boolean shouldNotFilterAsyncDispatch() {
        return false;
    }

    @Override
    protected boolean shouldNotFilterErrorDispatch() {
        return false;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String traceId = request.getAttribute(REQUEST_ATTRIBUTE) instanceof String existing ? existing : newTraceId();
        request.setAttribute(REQUEST_ATTRIBUTE, traceId);
        if (!response.isCommitted()) {
            response.setHeader(HEADER, traceId);
        }
        String previous = MDC.get(MDC_KEY);
        MDC.put(MDC_KEY, traceId);
        try {
            chain.doFilter(request, response);
        } finally {
            if (previous == null) {
                MDC.remove(MDC_KEY);
            } else {
                MDC.put(MDC_KEY, previous);
            }
        }
    }

    /** W3C trace-id 와 같은 형식(소문자 hex 32자). 보안 토큰이 아니므로 비암호 난수로 충분하다. */
    static String newTraceId() {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        return HEX.toHexDigits(random.nextLong()) + HEX.toHexDigits(random.nextLong());
    }
}
