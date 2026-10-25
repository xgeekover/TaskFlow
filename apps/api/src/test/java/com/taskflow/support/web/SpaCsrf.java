package com.taskflow.support.web;

import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.UUID;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * 브라우저 SPA 의 CSRF 흐름을 그대로 흉내 낸다: JS 가 읽은 {@code XSRF-TOKEN} 쿠키 값을 {@code X-XSRF-TOKEN} 헤더로
 * 되돌려 보낸다(double submit, D-012).
 *
 * <p>spring-security-test 의 {@code SecurityMockMvcRequestPostProcessors.csrf()} 를 쓰지 않는 이유: 그 후처리기는
 * 공유 {@code CsrfFilter} 의 저장소를 리플렉션으로 {@code TestCsrfTokenRepository(new HttpSessionCsrfTokenRepository())}
 * 로 <b>영구 교체</b>한다(spring-security-test 7.1.2 소스 확인). 캐시된 Spring 컨텍스트 전체가 그 뒤로 세션 기반 저장소를
 * 쓰게 되어 쿠키 저장소 동작을 검증할 수 없고, 익명 요청도 세션을 만들며, 결과가 테스트 순서에 따라 달라진다.
 */
public final class SpaCsrf {

    public static final String COOKIE = "XSRF-TOKEN";
    public static final String HEADER = "X-XSRF-TOKEN";
    /** Spring Security 의 기본 CSRF 파라미터 이름 — 이 서버는 읽지 않아야 한다 (D-012a). */
    public static final String PARAMETER = "_csrf";

    private static final SecureRandom RANDOM = new SecureRandom();

    private SpaCsrf() {
    }

    /**
     * 공격자 관점: 자신이 심은 쿠키 값으로 Spring 의 XOR 마스킹 형식({@code base64url(random ‖ random⊕token)})을 직접
     * 만든다 — {@code XorCsrfTokenRequestAttributeHandler} 와 같은 알고리즘. 마스킹은 cookie tossing 을 막지 못함을
     * 보이기 위한 테스트 입력이다.
     */
    public static String xorMasked(String token) {
        byte[] tokenBytes = token.getBytes(StandardCharsets.UTF_8);
        byte[] randomBytes = new byte[tokenBytes.length];
        RANDOM.nextBytes(randomBytes);
        byte[] combined = new byte[tokenBytes.length * 2];
        System.arraycopy(randomBytes, 0, combined, 0, randomBytes.length);
        for (int i = 0; i < tokenBytes.length; i++) {
            combined[tokenBytes.length + i] = (byte) (tokenBytes[i] ^ randomBytes[i]);
        }
        return Base64.getUrlEncoder().encodeToString(combined);
    }

    /** 쿠키와 헤더에 같은 토큰을 싣는다 — CSRF 검사를 통과한다. */
    public static RequestPostProcessor validToken() {
        String token = UUID.randomUUID().toString();
        return request -> {
            request.setCookies(new Cookie(COOKIE, token));
            request.addHeader(HEADER, token);
            return request;
        };
    }

    /** 헤더 값이 쿠키와 다르다 — CSRF 검사에 실패한다. */
    public static RequestPostProcessor mismatchedToken() {
        return request -> {
            request.setCookies(new Cookie(COOKIE, UUID.randomUUID().toString()));
            request.addHeader(HEADER, UUID.randomUUID().toString());
            return request;
        };
    }
}
