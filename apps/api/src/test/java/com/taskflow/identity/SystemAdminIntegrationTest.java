package com.taskflow.identity;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.Client;
import com.taskflow.support.api.SystemAdmins;
import com.taskflow.support.api.SystemAdmins.SignIn;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 현재 사용자의 {@code systemAdmin} (계약 {@code CurrentUser.systemAdmin}, D-147, AC5) — 목록({@code IntegrationTest} 의
 * {@code taskflow.system-admin.emails} = {@link SystemAdmins#CONFIGURED})에 있는 주소를 다른 대소문자로 가입한 계정은 관리자이고, 목록 밖은
 * 아니다. 가입·로그인·조회·계정 설정 수정 응답이 모두 이 값을 싣고, 어떤 요청 본문으로도 바꿀 수 없다.
 */
class SystemAdminIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    private TestApi api;

    @BeforeEach
    void setUp() {
        api = new TestApi(mockMvc);
    }

    @Test
    void anAccountRegisteredWithADifferentlyCasedListedAddressIsASystemAdministrator() {
        SignIn admin = SystemAdmins.signIn(api);

        // 가입(201) 또는 로그인(200) 응답 — 같은 클래스 묶음에서 먼저 가입했으면 로그인이다
        assertThat((Boolean) admin.response().json("$.systemAdmin")).isTrue();
        assertThat((String) admin.response().json("$.email")).as("정규화돼 저장")
                .isEqualTo(SystemAdmins.PRIMARY_EMAIL)
                .isNotEqualTo(SystemAdmins.PRIMARY_SIGN_IN_SPELLING)
                .isNotEqualTo(SystemAdmins.CONFIGURED.strip());
        assertThat((Boolean) admin.user().browser().get("/api/v1/auth/me").json("$.systemAdmin")).isTrue();

        // 다른 철자로 새 브라우저에서 로그인 — 로그인 응답도 true
        Client again = api.anonymous();
        ApiResponse login = again.post("/api/v1/auth/login",
                Map.of("email", "sysadmin-primary@EXAMPLE.COM", "password", admin.user().password())).expectStatus(200);
        assertThat((Boolean) login.json("$.systemAdmin")).isTrue();
        assertThat((Boolean) again.get("/api/v1/auth/me").json("$.systemAdmin")).isTrue();
    }

    @Test
    void anUnlistedAccountIsNotASystemAdministratorInRegisterLoginAndMeResponses() {
        Client browser = api.anonymous();
        String email = TestApi.uniqueEmail("notadmin");
        ApiResponse registered = browser.post("/api/v1/auth/register", Map.of("email", email,
                "password", TestApi.DEFAULT_PASSWORD_PREFIX + "x1", "displayName", "일반", "locale", "ko")).expectStatus(201);
        assertThat(registered.jsonMap()).containsEntry("systemAdmin", false);

        assertThat(browser.get("/api/v1/auth/me").jsonMap()).containsEntry("systemAdmin", false);

        ApiResponse login = api.anonymous().post("/api/v1/auth/login",
                Map.of("email", email, "password", TestApi.DEFAULT_PASSWORD_PREFIX + "x1")).expectStatus(200);
        assertThat(login.jsonMap()).containsEntry("systemAdmin", false);
    }

    @Test
    void aSimilarButDifferentAddressIsNotListed() {
        // 목록 주소의 앞뒤를 바꾼 주소 — 부분 일치·접두 일치가 아니다
        Client browser = api.anonymous();
        ApiResponse registered = browser.post("/api/v1/auth/register", Map.of(
                "email", "x" + SystemAdmins.PRIMARY_EMAIL, "password", TestApi.DEFAULT_PASSWORD_PREFIX + "x2",
                "displayName", "닮은 주소", "locale", "en")).expectStatus(201);
        assertThat(registered.jsonMap()).containsEntry("systemAdmin", false);
    }

    @Test
    void theFlagCannotBeSetThroughTheAccountSettingsRequest() {
        RegisteredUser user = api.register("selfpromote");
        int version = user.browser().get("/api/v1/auth/me").json("$.version");

        ApiResponse rejected = user.browser().patch("/api/v1/auth/me",
                Map.of("systemAdmin", true, "displayName", "올리기", "version", version)).expectProblem(400, "VALIDATION_FAILED");
        List<Map<String, Object>> errors = rejected.json("$.fieldErrors");
        assertThat(errors).anySatisfy(error -> {
            assertThat(error.get("field")).isEqualTo("systemAdmin");
            assertThat(error.get("code")).isEqualTo("UNKNOWN_FIELD");
        });

        Map<String, Object> me = user.browser().get("/api/v1/auth/me").jsonMap();
        assertThat(me).containsEntry("systemAdmin", false).containsEntry("version", version);

        // 정상 수정의 응답도 값을 싣는다(바뀌지 않는다)
        ApiResponse updated = user.browser().patch("/api/v1/auth/me", Map.of("displayName", "바뀐 이름", "version", version))
                .expectStatus(200);
        assertThat(updated.jsonMap()).containsEntry("systemAdmin", false);
    }

    @Test
    void anAdministratorKeepsTheFlagAfterAnAccountSettingsUpdate() {
        SignIn admin = SystemAdmins.signIn(api);
        int version = admin.user().browser().get("/api/v1/auth/me").json("$.version");

        ApiResponse updated = admin.user().browser().patch("/api/v1/auth/me", Map.of("timeZone", "Asia/Seoul",
                "version", version)).expectStatus(200);

        assertThat(updated.jsonMap()).containsEntry("systemAdmin", true);
    }
}
