package com.taskflow.support.api;

import com.taskflow.support.api.TestApi.RegisteredUser;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 통합 테스트의 시스템 관리자 (D-147). 목록({@link #CONFIGURED})은 {@code IntegrationTest} 의 {@code @DynamicPropertySource} 한 곳에서
 * {@code taskflow.system-admin.emails} 로 넣는다 — 모든 통합 테스트가 같은 값이라 공용 Spring 컨텍스트가 갈라지지 않는다.
 *
 * <p>관리자 계정은 JVM 하나에 하나({@link #PRIMARY_EMAIL})이고 여러 테스트 클래스가 함께 쓰므로 {@link #signIn} 은 "가입, 이미 있으면 로그인"
 * 이다(Testcontainers DB 는 JVM 마다 새로 뜨지만 같은 JVM 의 클래스들은 같은 DB 를 본다). 가입·로그인 모두 목록과 대소문자·공백이 다른 철자
 * ({@link #PRIMARY_SIGN_IN_SPELLING})를 쓴다 — 정규화 비교를 늘 함께 시험한다. 성공한 로그인은 계정 레이트 리밋을 쓰지 않는다(환불).
 * 다른 테스트의 이메일은 {@code TestApi.uniqueEmail}({@code <목적>-<순번>-<난수>@example.com})이라 이 주소와 겹치지 않는다.
 */
public final class SystemAdmins {

    /** 정규화한 관리자 주소 — 테스트 전용({@code example.com} — 계약 검증기의 {@code format: email} 이 IANA 최상위 도메인을 요구한다). */
    public static final String PRIMARY_EMAIL = "sysadmin-primary@example.com";

    /** 설정값 — 앞뒤 공백·대소문자·빈 항목을 일부러 섞는다(해석 규칙을 실제 기동 경로로도 지난다). */
    public static final String CONFIGURED = " Sysadmin-Primary@EXAMPLE.com ,, ";

    /** 가입·로그인에 쓰는 철자 — 목록의 철자와도, 정규화한 값과도 대소문자가 다르다. */
    public static final String PRIMARY_SIGN_IN_SPELLING = "SysAdmin-PRIMARY@Example.Com";

    /** 테스트 전용 비밀번호(비밀이 아니다 — 정책 8~64자를 지키는 자리 표시 값). */
    static final String PASSWORD = TestApi.DEFAULT_PASSWORD_PREFIX + "sysadmin";

    static final String DISPLAY_NAME = "시스템 관리자";

    private SystemAdmins() {
    }

    /** 관리자로 로그인한 새 브라우저 — 처음이면 가입(201), 이미 있으면 로그인(200). 응답은 {@link SignIn#response()}. */
    public static SignIn signIn(TestApi api) {
        Client browser = api.anonymous();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("email", PRIMARY_SIGN_IN_SPELLING);
        body.put("password", PASSWORD);
        body.put("displayName", DISPLAY_NAME);
        body.put("locale", "ko");
        ApiResponse response = browser.post("/api/v1/auth/register", body);
        boolean registered = response.status() == 201;
        if (!registered) {
            response.expectProblem(409, "EMAIL_ALREADY_REGISTERED");
            response = browser.post("/api/v1/auth/login",
                    Map.of("email", PRIMARY_SIGN_IN_SPELLING, "password", PASSWORD)).expectStatus(200);
        }
        RegisteredUser user = new RegisteredUser(browser, UUID.fromString(response.json("$.id")), PRIMARY_EMAIL, PASSWORD,
                DISPLAY_NAME, UUID.fromString(response.json("$.personalWorkspaceId")));
        return new SignIn(user, response, registered);
    }

    /**
     * @param user       관리자 계정과 로그인한 브라우저
     * @param response   가입(201) 또는 로그인(200) 응답 — 계약 {@code CurrentUser}
     * @param registered 이번에 가입했으면 true
     */
    public record SignIn(RegisteredUser user, ApiResponse response, boolean registered) {
    }
}
