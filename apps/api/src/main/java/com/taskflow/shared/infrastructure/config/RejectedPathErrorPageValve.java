package com.taskflow.shared.infrastructure.config;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Objects;
import org.apache.catalina.Context;
import org.apache.catalina.connector.Request;
import org.apache.catalina.connector.Response;
import org.apache.catalina.valves.ValveBase;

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
 * <p>오류 페이지로 보내기 전에 요청의 {@code Cookie} 헤더를 지운다 — 거부된 요청의 자격 증명으로 오류 응답을 만들지 않는다. 그래서 세션
 * 저장소에 닿지 않고(남겨 두면 {@code DispatcherServlet} 의 플래시 맵 조회가 세션을 읽고 마지막 접근 시각을 갱신한다 — 거부된 요청이 세션을
 * 연장한다), 로그인한 호출자와 비로그인 호출자가 같은 답을 받는다.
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
 * <p>비동기를 지원한다고 알린다 — 호스트 파이프라인의 밸브 하나라도 지원하지 않으면 Tomcat 이 그 호스트의 모든 요청을 비동기 불가로
 * 표시한다.
 */
public final class RejectedPathErrorPageValve extends ValveBase {

    private final Context context;

    public RejectedPathErrorPageValve(Context context) {
        super(true);
        this.context = Objects.requireNonNull(context, "context");
    }

    @Override
    public void invoke(Request request, Response response) throws IOException, ServletException {
        if (isRejectedPath(request, response)) {
            request.getCoyoteRequest().getMimeHeaders().removeHeader("Cookie");
            request.getMappingData().context = context;
        }
        getNext().invoke(request, response);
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
