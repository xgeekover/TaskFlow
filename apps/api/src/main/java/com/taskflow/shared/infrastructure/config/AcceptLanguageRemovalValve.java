package com.taskflow.shared.infrastructure.config;

import jakarta.servlet.ServletException;
import java.io.IOException;
import org.apache.catalina.connector.Request;
import org.apache.catalina.connector.Response;
import org.apache.catalina.valves.ValveBase;

/**
 * 모든 요청에서 {@code Accept-Language} 헤더를 Tomcat 이 해석하기 전에 지운다 (P8-FIX-B1 — P8-T07 cycle-2 리뷰 N2, D-095).
 *
 * <p>API 는 이 헤더로 응답을 바꾸지 않는다(ADR-007 — 같은 요청은 언어와 무관하게 같은 응답이다). 그런데 Tomcat 11.0.27 은 요청의 첫
 * {@code getLocale()}·{@code getLocales()} 에서 이 헤더를 해석하고, 로캘이 커넥터의 상한({@code maxLocaleCount}, 기본 10)을 넘으면
 * {@code IllegalArgumentException} 을 던진다. Spring 의 {@code RequestContextFilter} 가 REQUEST 디스패치마다 그것을 부르므로 로캘
 * 11개짜리 헤더 하나로 어떤 엔드포인트든(공개 {@code /auth/csrf}·비로그인 요청 포함) 500 {@code INTERNAL_ERROR} + ERROR 스택 2건이었다
 * (P7-S-01 부류 — 비로그인 500·로그 증폭). 호스트의 {@code ErrorReportValve} 도 컨테이너가 직접 쓰는 오류 페이지의 언어를 고르려고 로캘을
 * 읽어, 같은 헤더면 본문·헤더 없는 응답이 됐다. 상한 안이라도 헤더는 응답을 바꿨다 — Bean Validation 이 요청 로캘로 표준 제약의
 * {@code fieldErrors[].message} 를 만든다({@code ko} → 한국어). 상한을 올리는 것은 해결이 아니다(어떤 상한이든 넘을 수 있다) — 쓰지 않는
 * 헤더를 지운다. 헤더가 없으면 요청 로캘은 서버 기본 로캘이다.
 *
 * <p><b>엔진</b> 파이프라인에 둔다({@link AcceptLanguageRemovalConfiguration}) — 커넥터가 넘긴 모든 요청이 호스트·컨텍스트를 고르기 전에
 * 지난다. 그래서 REQUEST 디스패치와 그 뒤의 ERROR 디스패치(같은 요청 객체)뿐 아니라, 비동기 재디스패치(엔진 파이프라인부터 다시 지난다 —
 * 지운 헤더는 그대로 없다), 호스트 파이프라인의 {@link RejectedPathErrorPageValve} 가 앱의 오류 페이지로 바로 보내는 요청(REQUEST 디스패치
 * 필터를 한 번도 지나지 않는다), 호스트의 {@code ErrorReportValve} 가 쓰는 컨테이너 오류 페이지까지 덮는다. 서블릿 필터는 컨텍스트 안의
 * 디스패치만 덮는다 — {@code ErrorReportValve} 는 덮지 못하고, REQUEST 에만 등록하면 그 밸브가 보낸 요청도 덮지 못한다. 호스트 밸브들보다
 * 늘 먼저이므로 호스트 파이프라인의 밸브 순서(컨텍스트 커스터마이저 등록 순서)와 무관하다.
 *
 * <p>Tomcat 결합: {@code MimeHeaders.removeHeader} 는 같은 이름(대소문자 무관)의 헤더 줄을 모두 지우고, 요청 로캘은 처음 읽을 때 한 번
 * 해석된다 — 엔진 파이프라인 앞({@code CoyoteAdapter})에서는 아무도 로캘을 읽지 않는다(11.0.27 바이트코드로 확인). Tomcat 을 올릴 때
 * (패치 포함) {@code AcceptLanguageHttpSecurityTest} 를 먼저 돌려 이 동작을 다시 확인한다.
 *
 * <p>비동기를 지원한다고 알린다 — 엔진 파이프라인의 밸브 하나라도 지원하지 않으면 Tomcat 이 모든 요청을 비동기 불가로 표시한다.
 */
public final class AcceptLanguageRemovalValve extends ValveBase {

    /** 지우는 헤더. */
    public static final String HEADER = "Accept-Language";

    public AcceptLanguageRemovalValve() {
        super(true);
    }

    @Override
    public void invoke(Request request, Response response) throws IOException, ServletException {
        request.getCoyoteRequest().getMimeHeaders().removeHeader(HEADER);
        getNext().invoke(request, response);
    }
}
