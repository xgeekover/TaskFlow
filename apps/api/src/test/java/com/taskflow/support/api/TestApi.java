package com.taskflow.support.api;

import com.taskflow.support.contract.ContractValidator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 업무 오퍼레이션 통합 테스트의 공용 진입점 (테스트 전략 E-8) — MockMvc 위의 "브라우저"({@link Client})를 만든다. 모든 응답이 계약
 * 검증(게이트 ③·P-20)을 거치고 관측한 오류 코드가 모인다(P-21). 테스트 데이터는 매번 고유하다(DI-1 — 이메일 {@code @example.com}:
 * 계약 검증기의 {@code format: email} 이 IANA 최상위 도메인을 요구해 {@code .test} 를 형식 위반으로 본다).
 */
public final class TestApi {

    public static final String DEFAULT_PASSWORD_PREFIX = "Passw0rd!";

    private static final AtomicLong SEQUENCE = new AtomicLong();

    private final MockMvc mockMvc;
    private final ContractValidator contract;

    public TestApi(MockMvc mockMvc) {
        this.mockMvc = mockMvc;
        this.contract = ContractValidator.shared();
    }

    /** 로그인하지 않은 새 브라우저(고유 원격 주소). */
    public Client anonymous() {
        return new Client(mockMvc, contract, uniqueAddress());
    }

    /** 새 사용자를 가입시키고(자동 로그인된 브라우저 포함) 돌려준다 — 언어 ko. */
    public RegisteredUser register(String purpose) {
        return register(purpose, "ko");
    }

    public RegisteredUser register(String purpose, String locale) {
        return register(purpose, locale, purpose + " " + SEQUENCE.incrementAndGet());
    }

    /** 표시 이름을 정해 가입(목록 정렬·검색 시험용). */
    public RegisteredUser register(String purpose, String locale, String displayName) {
        Client browser = anonymous();
        String email = uniqueEmail(purpose);
        String password = DEFAULT_PASSWORD_PREFIX + Long.toHexString(SEQUENCE.incrementAndGet());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("email", email);
        body.put("password", password);
        body.put("displayName", displayName);
        body.put("locale", locale);
        ApiResponse response = browser.post("/api/v1/auth/register", body).expectStatus(201);
        return new RegisteredUser(browser, UUID.fromString(response.json("$.id")), email, password, displayName,
                UUID.fromString(response.json("$.personalWorkspaceId")));
    }

    /** 같은 계정으로 새 브라우저에서 로그인한다(세션 여러 개 — 무효화 확인용). */
    public Client login(RegisteredUser user) {
        Client browser = anonymous();
        browser.post("/api/v1/auth/login", Map.of("email", user.email(), "password", user.password()))
                .expectStatus(200);
        return browser;
    }

    /** 고유 이메일 {@code <purpose>-<seq>-<rand>@example.com}(소문자). */
    public static String uniqueEmail(String purpose) {
        return (purpose + "-" + SEQUENCE.incrementAndGet() + "-"
                + Integer.toHexString(ThreadLocalRandom.current().nextInt(0x100000, 0xFFFFFF)) + "@example.com")
                .toLowerCase(Locale.ROOT);
    }

    /** 문서용 IPv6 대역(2001:db8::/32 — RFC 3849)의 고유 주소. */
    public static String uniqueAddress() {
        long n = SEQUENCE.incrementAndGet();
        return String.format("2001:db8::%x:%x", (n >> 16) & 0xFFFF, n & 0xFFFF);
    }

    /** 가입한 사용자와 그 브라우저(가입 = 자동 로그인 세션). */
    public record RegisteredUser(Client browser, UUID id, String email, String password, String displayName,
            UUID personalWorkspaceId) {
    }
}
