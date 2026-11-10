package com.taskflow.identity;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

/** 현재 사용자 조회·계정 설정 수정 (계약 {@code getCurrentUser}·{@code updateCurrentUser}, AC-312, D-041 C-01, V-17). */
class CurrentUserIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    private TestApi api;

    @BeforeEach
    void setUp() {
        api = new TestApi(mockMvc);
    }

    @Test
    void currentUserRequiresASession() {
        api.anonymous().get("/api/v1/auth/me").expectProblem(401, "AUTHENTICATION_REQUIRED");
    }

    @Test
    @Tag("AC-312")
    @Tag("AC-346")
    void updateCurrentUserAppliesOnlySentFieldsWithOptimisticLocking() {
        RegisteredUser user = api.register("settings");
        int version = user.browser().get("/api/v1/auth/me").json("$.version");

        ApiResponse updated = user.browser().patch("/api/v1/auth/me",
                Map.of("displayName", "  길동  ", "timeZone", "America/New_York", "version", version)).expectStatus(200);
        assertThat((String) updated.json("$.displayName")).isEqualTo("길동");
        assertThat((String) updated.json("$.timeZone")).isEqualTo("America/New_York");
        assertThat((String) updated.json("$.locale")).as("보내지 않은 항목은 그대로").isEqualTo("ko");
        assertThat((Integer) updated.json("$.version")).isEqualTo(version + 1);
        assertThat((String) user.browser().get("/api/v1/auth/me").json("$.timeZone")).isEqualTo("America/New_York");

        // 같은 옛 version 으로 다시 — 409 + currentVersion, 덮어쓰지 않음
        ApiResponse conflict = user.browser().patch("/api/v1/auth/me", Map.of("displayName", "다른 탭", "version", version))
                .expectProblem(409, "VERSION_CONFLICT");
        assertThat((Integer) conflict.json("$.currentVersion")).isEqualTo(version + 1);
        assertThat((String) user.browser().get("/api/v1/auth/me").json("$.displayName")).isEqualTo("길동");

        // 언어만
        ApiResponse english = user.browser().patch("/api/v1/auth/me", Map.of("locale", "en", "version", version + 1))
                .expectStatus(200);
        assertThat((String) english.json("$.locale")).isEqualTo("en");
        assertThat((String) english.json("$.displayName")).isEqualTo("길동");
    }

    @Test
    @Tag("AC-312")
    void invalidSettingsAreRejected() {
        RegisteredUser user = api.register("settingsinvalid");
        int version = user.browser().get("/api/v1/auth/me").json("$.version");

        assertField(user.browser().patch("/api/v1/auth/me", Map.of("timeZone", "Mars/Base", "version", version)),
                "timeZone", "INVALID_FORMAT");
        assertField(user.browser().patch("/api/v1/auth/me", Map.of("timeZone", "+09:00", "version", version)),
                "timeZone", "INVALID_FORMAT");
        assertField(user.browser().patch("/api/v1/auth/me", Map.of("displayName", "가".repeat(51), "version", version)),
                "displayName", "TOO_LONG");
        assertField(user.browser().patch("/api/v1/auth/me", Map.of("displayName", "홍")), "version", "REQUIRED");
        assertField(user.browser().patch("/api/v1/auth/me", Map.of("locale", "jp", "version", version)),
                "locale", "INVALID_VALUE");
        Map<String, Object> explicitNull = new HashMap<>();
        explicitNull.put("displayName", null);
        explicitNull.put("version", version);
        assertField(user.browser().patch("/api/v1/auth/me", explicitNull), "displayName", "REQUIRED");
        // 이메일은 이 오퍼레이션으로 바꿀 수 없다(계약에 없는 필드)
        assertField(user.browser().patch("/api/v1/auth/me", Map.of("email", "x@example.com", "version", version)),
                "email", "UNKNOWN_FIELD");
        // version 만 — 바꿀 항목 없음(객체 전체 오류)
        ApiResponse nothing = user.browser().patch("/api/v1/auth/me", Map.of("version", version))
                .expectProblem(400, "VALIDATION_FAILED");
        assertThat(nothing.<List<Map<String, Object>>>json("$.fieldErrors")).singleElement()
                .satisfies(error -> assertThat(error.get("field")).isNull());

        assertThat((Integer) user.browser().get("/api/v1/auth/me").json("$.version")).as("변화 없음").isEqualTo(version);
    }

    @Test
    void updateCurrentUserRequiresSessionAndCsrf() {
        RegisteredUser user = api.register("settingscsrf");
        user.browser().withoutCsrfHeader().patch("/api/v1/auth/me", Map.of("displayName", "x", "version", 0))
                .expectProblem(403, "CSRF_INVALID");
        api.anonymous().patch("/api/v1/auth/me", Map.of("displayName", "x", "version", 0))
                .expectProblem(401, "AUTHENTICATION_REQUIRED");
    }

    private static void assertField(ApiResponse response, String field, String code) {
        response.expectProblem(400, "VALIDATION_FAILED");
        List<Map<String, Object>> errors = response.json("$.fieldErrors");
        assertThat(errors).as(response.body()).anySatisfy(error -> {
            assertThat(error.get("field")).isEqualTo(field);
            assertThat(error.get("code")).isEqualTo(code);
        });
    }
}
