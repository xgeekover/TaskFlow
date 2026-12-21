package com.taskflow.identity.infrastructure.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * identity 설정값 ({@code application.yml} 의 {@code taskflow.*}). 값이 없으면 결정 로그의 기본값을 쓴다.
 *
 * <ul>
 *   <li>{@code taskflow.rate-limit.<키>.limit / .window} — D-047 표 + 쓰기 한도 넷(D-093)(기본값). E2E 처럼 한도를 올려야 하는 실행은 환경 변수로
 *       바꾼다: Spring Boot 완화 바인딩이라 {@code TASKFLOW_RATELIMIT_LOGINACCOUNT_LIMIT=1000} 처럼(점 → {@code _}, 대시 제거,
 *       대문자). 운영 기본값은 D-047 그대로 둔다.</li>
 *   <li>{@code taskflow.security.bcrypt-strength} — 기본 12(D-012). 통합 테스트만 낮춘다(테스트 전략 P-07).</li>
 *   <li>{@code taskflow.password-reset.token-validity} — 기본 30분(D-012).</li>
 *   <li>{@code taskflow.system-admin.emails} — 시스템 관리자 이메일 목록(쉼표 구분 문자열 하나, D-147). 기본 비어 있음 = 관리자 없음.
 *       {@code application.yml} 이 환경 변수 {@code TASKFLOW_SYSTEM_ADMIN_EMAILS} 를 명시적 자리 표시자로 잇는다 — 완화 바인딩만으로는 그 변수가
 *       {@code taskflow.system.admin.emails} 를 가리켜 이 속성에 닿지 않는다. 해석은 {@code identity.domain.SystemAdminEmails}.</li>
 * </ul>
 */
@ConfigurationProperties("taskflow")
public record IdentityProperties(RateLimit rateLimit, Security security, PasswordReset passwordReset,
        SystemAdmin systemAdmin) {

    public static final int DEFAULT_BCRYPT_STRENGTH = 12;
    public static final Duration DEFAULT_RESET_TOKEN_VALIDITY = Duration.ofMinutes(30);

    /** 키 하나의 한도. 둘 중 하나가 비면 그 키의 기본값을 쓴다. */
    public record Rule(Integer limit, Duration window) {
    }

    public record RateLimit(Rule loginIp, Rule loginAccount, Rule registerIp, Rule resetIp, Rule resetAccount,
            Rule passwordChangeAccount, Rule memberAddActor, Rule commentCreateUser, Rule attachmentUploadUser,
            Rule taskCreateUser, Rule projectCreateUser, Integer maxTrackedKeys) {
    }

    public record Security(Integer bcryptStrength) {
    }

    public record PasswordReset(Duration tokenValidity) {
    }

    /** {@code taskflow.system-admin.*} — {@code emails} 는 해석 전의 원문(로그·예외 메시지에 싣지 않는다). */
    public record SystemAdmin(String emails) {

        @Override
        public String toString() {
            return "SystemAdmin[emails=****]";
        }
    }

    /** 시스템 관리자 이메일 목록의 원문 — 없으면 null(관리자 없음). */
    public String systemAdminEmails() {
        return systemAdmin != null ? systemAdmin.emails() : null;
    }

    public int bcryptStrength() {
        return security != null && security.bcryptStrength() != null ? security.bcryptStrength()
                : DEFAULT_BCRYPT_STRENGTH;
    }

    public Duration resetTokenValidity() {
        return passwordReset != null && passwordReset.tokenValidity() != null ? passwordReset.tokenValidity()
                : DEFAULT_RESET_TOKEN_VALIDITY;
    }
}
