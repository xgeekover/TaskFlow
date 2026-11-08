package com.taskflow.shared.infrastructure.config;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import org.apache.catalina.Context;
import org.apache.catalina.connector.Request;
import org.apache.catalina.connector.Response;
import org.apache.catalina.valves.ValveBase;
import org.apache.tomcat.util.http.MimeHeaders;

/**
 * 컨테이너가 <b>경로</b>를 앱보다 먼저 거부한 요청을 앱의 오류 페이지로 보낸다 (P8-T07 — security-review P6-3 관찰 3, D-089 가 남긴 것).
 *
 * <p>Tomcat 11.0.27 의 {@code CoyoteAdapter} 는 경로의 인코딩된 슬래시({@code %2F})·역슬래시({@code %5C})·NUL({@code %00})·잘못된 UTF-8·
 * 루트 위로 올라가는 {@code ..} 를 {@code sendError(400)} 으로 거부하고, 그 경로를 매퍼에 넘기지 않는다(호스트만 고르고 컨텍스트는 null).
 * 그러면 호스트의 {@code ErrorReportValve} 가 HTML 400 을 쓴다 — 앱의 problem 형식·{@code traceId} 가 없다. 이 밸브는 그런 요청(이미 오류이고
 * 컨텍스트가 없는 400)에 이 앱의 컨텍스트만 붙인다. 그다음 {@code StandardHostValve} 는 이미 오류인 요청을 <b>앱 파이프라인(필터·서블릿·
 * 핸들러)에 넘기지 않고</b> 앱의 오류 페이지({@code /error} ERROR 디스패치)만 찾으므로, 방화벽이 거부한 URL 과 같은
 * {@code ProblemErrorController} 가 400 {@code MALFORMED_REQUEST} problem 을 쓴다. 거부 자체는 바뀌지 않는다(상태 400, 핸들러에 닿지 않음).
 * 래퍼(서블릿)는 고르지 않는다.
 *
 * <p><b>REQUEST 디스패치를 거치지 않은 ERROR 디스패치다</b> — 방화벽 거부와 달리 이 요청은 REQUEST 디스패치 필터를 한 번도 지나지 않았다:
 * 문자 인코딩 필터(요청 charset 을 UTF-8 로 강제 — ERROR 디스패치에서는 돌지 않는다), {@code QueryDecodingFilter}(쿼리 판정 — REQUEST 에만
 * 등록), {@code TraceIdFilter} 의 첫 실행(ERROR 디스패치에서 새 traceId 를 만든다). 또 Tomcat 이 <b>처음 쓸 때 해석하는</b> 요청 값(쿠키·
 * {@code Content-Type} 의 charset·로캘·파라미터)은 보통 REQUEST 디스패치에서 처음 해석되지만, 이 경로에서는 오류 페이지 안에서 처음
 * 해석된다 — 해석이 실패하면 오류 페이지 자체가 실패한다(HTML 400 + ERROR 스택). 그래서 오류 페이지로 보내기 전에 앱이 정리했을 요청
 * 상태를 여기서 정리한다:
 * <ul>
 *   <li>{@code Cookie} 헤더를 지운다 — 거부된 요청의 자격 증명으로 오류 응답을 만들지 않는다. 남겨 두면 {@code DispatcherServlet} 의
 *       플래시 맵 조회가 세션을 읽고 마지막 접근 시각을 갱신한다(거부된 요청이 세션을 연장). 로그인·비로그인 호출자가 같은 답을 받는다.</li>
 *   <li>{@code Content-Type} 헤더를 지운다 — 오류 응답에는 요청 본문이 필요 없다. 본문(multipart·폼)을 해석하려는 시도가 없어지고,
 *       클라이언트가 준 charset 이름이 남지 않는다.</li>
 *   <li>요청 문자 인코딩을 UTF-8 로 정한다(방화벽 경로의 문자 인코딩 필터와 같은 값). 남겨 두면 응답을 쓸 때 Spring MVC 의 RFD 검사가
 *       클라이언트가 준 charset 이름({@code charset=*})으로 경로를 디코딩하다 {@code IllegalCharsetNameException} 을 던진다(500 + 그 이름이 든
 *       ERROR 로그).</li>
 *   <li>{@code Accept-Language} 헤더를 지운다 — API 는 이 헤더로 응답을 바꾸지 않는다(ADR-007, problem 본문은 로캘과 무관). 남겨 두면
 *       오류 디스패치의 {@code RequestContextFilter} 가 {@code getLocale()} 을 처음 부르고, Tomcat 11.0.27 은 로캘이 상한
 *       ({@code maxLocaleCount} 10)을 넘으면 {@code IllegalArgumentException} 을 던진다(오류 페이지 실패 → HTML 400 + ERROR 스택 2건).
 *       상한을 올리는 것은 해결이 아니다(어떤 상한이든 넘을 수 있다). 지금은 엔진 파이프라인의 {@link AcceptLanguageRemovalValve} 가 모든
 *       요청에서 이 헤더를 먼저 지운다(P8-FIX-B1) — 여기서 한 번 더 지우는 것은 <b>이중 방어</b>로 남긴다: 이 밸브가 오류 페이지로 보내는
 *       요청은 그 밸브의 등록·순서에 기대지 않고 맞다(그 밸브가 빠지거나 이 밸브만 다른 구성에 붙어도). 한 줄이고 멱등이다.</li>
 * </ul>
 * 쿼리는 그대로 둔다 — 오류 디스패치에서 파라미터를 읽는 곳이 없다(테스트가 해석할 수 없는 쿼리도 같은 400 임을 고정한다).
 *
 * <p>다루지 않는 것(컨테이너의 응답 그대로):
 * <ul>
 *   <li>요청 줄 문법 오류(리터럴 {@code \}·{@code {}·비 ASCII 바이트) — {@code Http11Processor} 가 요청 줄을 다 읽기 전에 거부해 메서드·경로가
 *       없을 수 있다(그런 요청을 앱으로 보내면 {@code instance} 가 없고, 메서드가 없으면 서블릿이 실패한다).</li>
 *   <li>퍼센트 이스케이프의 문법 오류({@code %}·{@code %ZZ}·{@code %2}) — 그 경로는 problem 의 {@code instance}(계약 {@code uri-reference})가
 *       될 수 없고, Spring MVC 의 RFD 검사가 응답을 쓸 때 원래 경로의 마지막 세그먼트를 디코딩하다 실패한다(500 + ERROR 로그).</li>
 *   <li>400 이 아닌 컨테이너 거부(예: {@code CONNECT} 501).</li>
 * </ul>
 *
 * <p>루트 컨텍스트에서만 쓴다: {@code MappingData.context} 만 정하므로(컨텍스트 경로·래퍼는 정하지 않는다) 컨텍스트 경로가 있으면 맞지 않고,
 * 그 밖의 경로를 거부한 응답까지 앱이 쓰게 된다 — 생성자가 루트가 아닌 컨텍스트를 거부한다(기동 실패로 드러난다).
 *
 * <p>Tomcat 결합: {@code CoyoteAdapter.postParseRequest}(경로 거부 → {@code sendError(400)} → 경로 recycle → 컨텍스트 없음)와
 * {@code StandardHostValve.invoke}(오류 보고가 필요한 요청은 앱 파이프라인을 건너뛰고 오류 페이지만)에 기댄다 — 11.0.27 바이트코드로 확인했다.
 * Tomcat 을 올릴 때(패치 포함) {@code ContainerPathRejectionHttpSecurityTest} 를 먼저 돌려 이 동작을 다시 확인한다.
 *
 * <p>비동기를 지원한다고 알린다 — 호스트 파이프라인의 밸브 하나라도 지원하지 않으면 Tomcat 이 그 호스트의 모든 요청을 비동기 불가로
 * 표시한다.
 */
public final class RejectedPathErrorPageValve extends ValveBase {

    private final Context context;

    public RejectedPathErrorPageValve(Context context) {
        super(true);
        this.context = Objects.requireNonNull(context, "context");
        if (!context.getPath().isEmpty()) {
            throw new IllegalArgumentException(
                    "RejectedPathErrorPageValve supports only the root context, not '" + context.getPath() + "'");
        }
    }

    @Override
    public void invoke(Request request, Response response) throws IOException, ServletException {
        if (isRejectedPath(request, response)) {
            normalise(request);
            request.getMappingData().context = context;
        }
        getNext().invoke(request, response);
    }

    /** REQUEST 디스패치 필터가 했을 정리 — 자격 증명·본문 형식·로캘을 지우고 문자 인코딩을 UTF-8 로(클래스 설명). */
    private static void normalise(Request request) {
        MimeHeaders headers = request.getCoyoteRequest().getMimeHeaders();
        headers.removeHeader("Cookie");
        headers.removeHeader("Content-Type");
        headers.removeHeader("Accept-Language"); // 보통은 엔진의 AcceptLanguageRemovalValve 가 이미 지웠다 — 이중 방어(클래스 설명)
        request.setCharacterEncoding(StandardCharsets.UTF_8);
    }

    /**
     * 컨테이너가 400 을 이미 정했고(오류 보고 전) 컨텍스트를 고르지 않은 요청 중, 요청 줄이 온전하고(메서드·경로) 경로의 퍼센트
     * 이스케이프가 문법상 올바른 것 — 경로의 <b>뜻</b>(슬래시·역슬래시·NUL·UTF-8·{@code ..})을 이유로 거부된 요청.
     */
    static boolean isRejectedPath(Request request, Response response) {
        String uri = request.getRequestURI();
        return request.getContext() == null
                && response.isErrorReportRequired()
                && response.getStatus() == HttpServletResponse.SC_BAD_REQUEST
                && request.getMethod() != null
                && uri != null
                && hasWellFormedEscapes(uri);
    }

    /** 모든 {@code %} 뒤에 16진수 두 자리가 있는가(RFC 3986 pct-encoded 문법 — 디코딩한 값은 보지 않는다). */
    static boolean hasWellFormedEscapes(String uri) {
        for (int i = 0; i < uri.length(); i++) {
            if (uri.charAt(i) == '%') {
                if (i + 2 >= uri.length() || !isHexDigit(uri.charAt(i + 1)) || !isHexDigit(uri.charAt(i + 2))) {
                    return false;
                }
                i += 2;
            }
        }
        return true;
    }

    private static boolean isHexDigit(char c) {
        return (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
    }
}
