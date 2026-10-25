package com.taskflow.identity.infrastructure.security;

import static com.taskflow.support.web.SpaCsrf.mismatchedToken;
import static com.taskflow.support.web.SpaCsrf.validToken;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.web.SpaCsrf;
import com.taskflow.support.web.TestSupportController;
import jakarta.servlet.http.Cookie;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

/** 기본 보안 체인 (D-012): 인가 규칙 순서, 401/403 problem, SPA CSRF. 부정 테스트 위주. */
@ActiveProfiles(TestSupportController.PROFILE)
class SecurityChainTest extends IntegrationTest {

    private static final String PROTECTED_GET = TestSupportController.BASE_PATH + "/time";
    private static final String PROTECTED_POST = TestSupportController.BASE_PATH + "/echo";

    @Autowired
    MockMvc mockMvc;

    @Test
    void anonymousApiRequestIs401ProblemWithoutCreatingASession() throws Exception {
        MvcResult result = expectProblem(mockMvc.perform(get(PROTECTED_GET)), 401, "AUTHENTICATION_REQUIRED")
                // Spring Security 기본 보안 헤더 유지
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("X-Frame-Options", "DENY"))
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andReturn();
        // request cache 비활성 — 익명 요청이 세션을 만들지 않는다(JDBC 세션 행이 쌓이지 않게).
        assertThat(result.getRequest().getSession(false)).isNull();
    }

    @Test
    void csrfTokenCookieIsIssuedReadableByJavaScript() throws Exception {
        // 토큰을 요청마다 즉시 로드한다 — 쿠키가 없는 응답이면 어느 요청에서든 XSRF-TOKEN 을 심는다.
        mockMvc.perform(get(PROTECTED_GET))
                .andExpect(cookie().exists(SpaCsrf.COOKIE))
                .andExpect(cookie().httpOnly(SpaCsrf.COOKIE, false))
                .andExpect(cookie().secure(SpaCsrf.COOKIE, false))
                .andExpect(cookie().sameSite(SpaCsrf.COOKIE, "Lax"))
                .andExpect(cookie().path(SpaCsrf.COOKIE, "/"));
    }

    @Test
    void pathsOutsideTheApiAreDeniedForAnonymousUsers() throws Exception {
        expectProblem(mockMvc.perform(get("/anything")), 401, "AUTHENTICATION_REQUIRED");
        expectProblem(mockMvc.perform(get("/index.html")), 401, "AUTHENTICATION_REQUIRED");
    }

    @Test
    @WithMockUser
    void pathsOutsideTheApiAreDeniedEvenForAuthenticatedUsers() throws Exception {
        expectProblem(mockMvc.perform(get("/anything")), 403, "ACCESS_DENIED");
        // 오류 컨트롤러는 컨테이너 ERROR 디스패치로만 쓰인다 — 직접 요청은 거부.
        expectProblem(mockMvc.perform(get("/error")), 403, "ACCESS_DENIED");
    }

    @Test
    @WithMockUser
    void authenticatedApiRequestIsAllowed() throws Exception {
        mockMvc.perform(get(PROTECTED_GET)).andExpect(status().isOk());
    }

    @Test
    @WithMockUser
    void postWithoutCsrfTokenIsRejected() throws Exception {
        expectProblem(mockMvc.perform(post(PROTECTED_POST)), 403, "CSRF_INVALID");
    }

    @Test
    @WithMockUser
    void postWithCsrfHeaderNotMatchingCookieIsRejected() throws Exception {
        expectProblem(mockMvc.perform(post(PROTECTED_POST).with(mismatchedToken())), 403, "CSRF_INVALID");
    }

    @Test
    @WithMockUser
    void postWithCsrfCookieButNoHeaderIsRejected() throws Exception {
        // 쿠키는 브라우저가 자동으로 보낸다 — 헤더가 없으면(교차 사이트 위조 요청) 거부돼야 한다.
        expectProblem(mockMvc.perform(post(PROTECTED_POST)
                        .cookie(new Cookie(SpaCsrf.COOKIE, "cookie-only-token"))),
                403, "CSRF_INVALID");
    }

    @Test
    @WithMockUser
    void postWithMatchingCookieAndHeaderTokenPasses() throws Exception {
        mockMvc.perform(post(PROTECTED_POST).with(validToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result").value("ok"));
    }

    // ── D-012a: 토큰은 X-XSRF-TOKEN 헤더에서만 — cookie tossing 부정 테스트 ─────────────────────────
    // 같은 사이트의 다른 출처가 XSRF-TOKEN 쿠키를 심고, preflight 없는 폼·multipart POST 의 _csrf 필드에 같은 값을 넣는다.
    // 원문과 Spring XOR 마스킹 형식 모두 시도한다(마스킹 값은 쿠키 값을 아는 공격자가 직접 만들 수 있다).

    @Test
    @WithMockUser
    void csrfTokenInFormFieldIsIgnoredEvenWhenItMatchesTheCookie() throws Exception {
        String tossed = "tossed-cookie-value";
        for (String field : List.of(tossed, SpaCsrf.xorMasked(tossed))) {
            expectProblem(mockMvc.perform(post(PROTECTED_POST)
                            .cookie(new Cookie(SpaCsrf.COOKIE, tossed))
                            .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                            .param(SpaCsrf.PARAMETER, field)),
                    403, "CSRF_INVALID");
        }
    }

    @Test
    @WithMockUser
    void csrfTokenInMultipartFieldIsIgnoredEvenWhenItMatchesTheCookie() throws Exception {
        String tossed = "tossed-cookie-value";
        for (String field : List.of(tossed, SpaCsrf.xorMasked(tossed))) {
            expectProblem(mockMvc.perform(multipart(PROTECTED_POST)
                            .cookie(new Cookie(SpaCsrf.COOKIE, tossed))
                            .param(SpaCsrf.PARAMETER, field)),
                    403, "CSRF_INVALID");
        }
    }

    @Test
    void anonymousCookieTossingAgainstPublicLoginIsRejected() throws Exception {
        // 통과했다면 폼 본문이라 415 가 됐을 것이다 — 403 CSRF_INVALID 여야 한다.
        String tossed = "tossed-cookie-value";
        for (String field : List.of(tossed, SpaCsrf.xorMasked(tossed))) {
            expectProblem(mockMvc.perform(post("/api/v1/auth/login")
                            .cookie(new Cookie(SpaCsrf.COOKIE, tossed))
                            .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                            .param(SpaCsrf.PARAMETER, field)),
                    403, "CSRF_INVALID");
        }
    }

    @Test
    void csrfHeaderMatchingTheCookiePassesTheCsrfCheck() throws Exception {
        // CSRF 는 통과하고, 그 뒤의 이유(본문 없음 → 400 MALFORMED_REQUEST / 인증 필요 401)로 거절된다.
        expectProblem(mockMvc.perform(post("/api/v1/auth/login")
                        .cookie(new Cookie(SpaCsrf.COOKIE, "header-token"))
                        .header(SpaCsrf.HEADER, "header-token")),
                400, "MALFORMED_REQUEST");
        expectProblem(mockMvc.perform(post(PROTECTED_POST)
                        .cookie(new Cookie(SpaCsrf.COOKIE, "header-token"))
                        .header(SpaCsrf.HEADER, "header-token")),
                401, "AUTHENTICATION_REQUIRED");
    }

    @Test
    void corsIsDisabledSoCrossOriginPreflightIsNotApproved() throws Exception {
        // 교차 출처 스크립트가 X-XSRF-TOKEN 헤더를 붙이려면 preflight 승인이 필요하다 — CORS 를 켜지 않는다(D-012/D-012a).
        for (String path : List.of("/api/v1/auth/login", PROTECTED_POST)) {
            mockMvc.perform(options(path)
                            .header("Origin", "http://localhost:3000")
                            .header("Access-Control-Request-Method", "POST")
                            .header("Access-Control-Request-Headers", SpaCsrf.HEADER))
                    .andExpect(header().doesNotExist("Access-Control-Allow-Origin"))
                    .andExpect(header().doesNotExist("Access-Control-Allow-Headers"));
        }
    }

    @Test
    void anonymousPostWithValidCsrfToProtectedApiIs401() throws Exception {
        expectProblem(mockMvc.perform(post(PROTECTED_POST).with(validToken())), 401, "AUTHENTICATION_REQUIRED");
    }

    @Test
    void publicAuthEndpointsStillRequireCsrfForPost() throws Exception {
        expectProblem(mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content("{}")),
                403, "CSRF_INVALID");
        expectProblem(mockMvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON).content("{}")),
                403, "CSRF_INVALID");
    }

    @Test
    void publicAuthEndpointsArePermittedWithoutAuthentication() throws Exception {
        // 인가는 통과한다(401/403 아님) — 본문이 없는 요청은 그 뒤 요청 형식 단계에서 400 MALFORMED_REQUEST 로 거절된다.
        mockMvc.perform(get("/api/v1/auth/csrf")).andExpect(status().isOk());
        expectProblem(mockMvc.perform(post("/api/v1/auth/login").with(validToken())), 400, "MALFORMED_REQUEST");
        expectProblem(mockMvc.perform(post("/api/v1/auth/register").with(validToken())), 400, "MALFORMED_REQUEST");
        expectProblem(mockMvc.perform(post("/api/v1/auth/password-reset/request").with(validToken())), 400,
                "MALFORMED_REQUEST");
        expectProblem(mockMvc.perform(post("/api/v1/auth/password-reset/confirm").with(validToken())), 400,
                "MALFORMED_REQUEST");
        mockMvc.perform(post("/api/v1/auth/logout").with(validToken())).andExpect(status().isNoContent());
    }

    @Test
    void otherAuthPathsAreNotPublic() throws Exception {
        expectProblem(mockMvc.perform(get("/api/v1/auth/me")), 401, "AUTHENTICATION_REQUIRED");
        expectProblem(mockMvc.perform(post("/api/v1/auth/me").with(validToken())), 401, "AUTHENTICATION_REQUIRED");
    }

    // ── 문서 검토 A-03: 로그아웃은 세션 없이도 호출하는 멱등 오퍼레이션(계약 204, 401 없음) — 공개 경로, CSRF 는 그대로 ──

    @Test
    void sessionlessLogoutWithCsrfTokenIsNotRejectedAsUnauthenticated() throws Exception {
        // 인가는 통과한다(401 아님) — 세션이 없어도 멱등 204(D-048 A-03).
        MvcResult result = mockMvc.perform(post("/api/v1/auth/logout").with(validToken()))
                .andExpect(status().isNoContent())
                .andReturn();
        assertThat(result.getResponse().getStatus()).isNotEqualTo(401);
        assertThat(result.getResponse().getContentAsString()).isEmpty();
    }

    @Test
    void logoutWithoutCsrfTokenIsRejected() throws Exception {
        expectProblem(mockMvc.perform(post("/api/v1/auth/logout")), 403, "CSRF_INVALID");
        // 쿠키만 있고 헤더가 없으면(교차 사이트 위조 로그아웃) 거부
        expectProblem(mockMvc.perform(post("/api/v1/auth/logout")
                        .cookie(new Cookie(SpaCsrf.COOKIE, "cookie-only-token"))),
                403, "CSRF_INVALID");
    }

    @Test
    void logoutPathIsPublicOnlyForTheExactPath() throws Exception {
        // 공개 패턴은 하위 경로를 열지 않는다.
        expectProblem(mockMvc.perform(post("/api/v1/auth/logout/extra").with(validToken())), 401,
                "AUTHENTICATION_REQUIRED");
    }

    @Test
    void defaultLogoutEndpointIsDisabled() throws Exception {
        // Spring Security 기본 /logout 필터가 꺼져 있으면 인가 규칙(denyAll)에 걸린다 — 302 리다이렉트가 아니다.
        expectProblem(mockMvc.perform(post("/logout").with(validToken())), 401, "AUTHENTICATION_REQUIRED");
    }

    private ResultActions expectProblem(ResultActions actions, int status, String code) throws Exception {
        return actions
                .andExpect(status().is(status))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.status").value(status))
                .andExpect(jsonPath("$.traceId").isNotEmpty())
                .andExpect(header().exists("X-Trace-Id"));
    }
}
