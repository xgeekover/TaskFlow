package com.taskflow.shared.application;

/**
 * 요청이 어디서 왔는가 — 감사 로그(ip·user agent·{@code details.traceId})와 IP 기준 레이트 리밋에 쓴다.
 * presentation 이 HTTP 요청에서 만들어 application 에 명시적으로 넘긴다(application 은 Servlet 을 모른다 — AR-04).
 *
 * @param ipAddress 컨테이너가 정한 클라이언트 IP({@code getRemoteAddr()}) — prod 는 신뢰 프록시({@code TASKFLOW_TRUSTED_PROXIES})에서
 *                  온 연결일 때만 Tomcat {@code RemoteIpValve} 가 {@code X-Forwarded-For} 로 정하고, 그 밖에는 소켓 상대 주소다
 *                  (P8-T25). 앱 코드는 수신 헤더를 직접 읽지 않는다(ADR-005 §3.6). 요청이 없는 실행 경로(리스너·스케줄 작업)면 null
 * @param userAgent {@code User-Agent} 헤더(감사 컬럼 길이 500자로 자른 값) 또는 null
 * @param traceId   요청 추적 ID(D-033) 또는 null
 */
public record RequestOrigin(String ipAddress, String userAgent, String traceId) {

    /** 감사 컬럼 {@code audit_logs.user_agent} 의 길이. */
    public static final int MAX_USER_AGENT_LENGTH = 500;
    /** 감사 컬럼 {@code audit_logs.ip_address} 의 길이(IPv6 표기 최대). */
    public static final int MAX_IP_ADDRESS_LENGTH = 45;

    public RequestOrigin {
        ipAddress = truncate(ipAddress, MAX_IP_ADDRESS_LENGTH);
        userAgent = truncate(userAgent, MAX_USER_AGENT_LENGTH);
    }

    /** HTTP 요청이 없는 실행 경로. */
    public static RequestOrigin none() {
        return new RequestOrigin(null, null, null);
    }

    private static String truncate(String value, int maxCodePoints) {
        if (value == null || value.isEmpty()) {
            return null;
        }
        if (value.codePointCount(0, value.length()) <= maxCodePoints) {
            return value;
        }
        return value.substring(0, value.offsetByCodePoints(0, maxCodePoints));
    }
}
