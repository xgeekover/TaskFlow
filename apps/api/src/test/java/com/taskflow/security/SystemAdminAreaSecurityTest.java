package com.taskflow.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.jayway.jsonpath.JsonPath;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.Client;
import com.taskflow.support.api.SystemAdmins;
import com.taskflow.support.api.TestApi;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * 시스템 관리 영역 {@code /api/v1/admin/**} 의 문지기 (D-147, AC6 의 부정 쪽) — 보안 체인의 {@code SystemAdminAreaFilter} 와
 * {@code AdminProjectQueryService} 의 두 번째 확인. 관리자가 아닌 로그인 사용자는 영역의 모든 요청에 404 {@code RESOURCE_NOT_FOUND}(없는 경로와
 * 같은 본문), 그 404 는 쿼리 형식 400·없는 메서드 405 보다 먼저다. 비로그인은 401, CSRF 토큰 없는 POST 는 403 이 먼저다. 관리자에게는 같은
 * 요청이 400·405 라는 대조로 "가드가 먼저"임을 보인다(가드를 부수면 이 대조가 깨진다).
 */
@Tag("AC6")
class SystemAdminAreaSecurityTest extends IntegrationTest {

    private static final String LIST = "/api/v1/admin/projects";

    @Autowired
    MockMvc mockMvc;

    private TestApi api;

    @BeforeEach
    void setUp() {
        api = new TestApi(mockMvc);
    }

    @Test
    void anAuthenticatedNonAdministratorGets404OnTheListing() {
        Client member = api.register("adminareamember").browser();

        member.get(LIST).expectProblem(404, "RESOURCE_NOT_FOUND");
        member.get(LIST + "?page=0&size=20").expectProblem(404, "RESOURCE_NOT_FOUND");
    }

    @Test
    void theGuardPrecedesQueryValidationForNonAdministrators() {
        Client member = api.register("adminareaquery").browser();
        Client admin = SystemAdmins.signIn(api).user().browser();

        member.get(LIST + "?page=abc").expectProblem(404, "RESOURCE_NOT_FOUND");
        member.get(LIST + "?size=1000").expectProblem(404, "RESOURCE_NOT_FOUND");
        // 같은 요청이 관리자에게는 400 — 404 는 가드에서 왔다
        admin.get(LIST + "?page=abc").expectProblem(400, "VALIDATION_FAILED");
        admin.get(LIST + "?size=1000").expectProblem(400, "VALIDATION_FAILED");
    }

    @Test
    void unknownAdminPathsAndMethodsGetTheSame404BodyAsAnUnknownResource() throws Exception {
        Client member = api.register("adminareaunknown").browser();
        Client admin = SystemAdmins.signIn(api).user().browser();

        MvcResult guarded = member.performOutsideContract(HttpMethod.GET, get("/api/v1/admin/does-not-exist"));
        MvcResult bare = member.performOutsideContract(HttpMethod.GET, get("/api/v1/admin"));
        MvcResult unknownForAdmin = admin.performOutsideContract(HttpMethod.GET, get("/api/v1/admin/does-not-exist"));
        ApiResponse listing = member.get(LIST).expectProblem(404, "RESOURCE_NOT_FOUND");

        for (MvcResult result : new MvcResult[] {guarded, bare, unknownForAdmin}) {
            assertThat(result.getResponse().getStatus()).isEqualTo(404);
            assertThat(code(result)).isEqualTo("RESOURCE_NOT_FOUND");
            String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
            for (String field : new String[] {"$.type", "$.title", "$.detail"}) {
                assertThat((Object) JsonPath.read(body, field)).as(field)
                        .isEqualTo(listing.json(field));
            }
        }

        // 없는 메서드: 관리자가 아니면 404(가드), 관리자면 405
        MvcResult postByMember = member.performOutsideContract(HttpMethod.POST, post(LIST));
        assertThat(postByMember.getResponse().getStatus()).isEqualTo(404);
        assertThat(code(postByMember)).isEqualTo("RESOURCE_NOT_FOUND");
        MvcResult postByAdmin = admin.performOutsideContract(HttpMethod.POST, post(LIST));
        assertThat(postByAdmin.getResponse().getStatus()).isEqualTo(405);
    }

    @Test
    void anonymousRequestsGet401AndMissingCsrfGets403First() throws Exception {
        api.anonymous().get(LIST).expectProblem(401, "AUTHENTICATION_REQUIRED");
        api.anonymous().get(LIST + "?page=abc").expectProblem(401, "AUTHENTICATION_REQUIRED");
        MvcResult anonymousUnknown = api.anonymous().performOutsideContract(HttpMethod.GET,
                get("/api/v1/admin/does-not-exist"));
        assertThat(anonymousUnknown.getResponse().getStatus()).isEqualTo(401);

        Client member = api.register("adminareacsrf").browser().withoutCsrfHeader();
        MvcResult noCsrf = member.performOutsideContract(HttpMethod.POST, post(LIST));
        assertThat(noCsrf.getResponse().getStatus()).isEqualTo(403);
        assertThat(code(noCsrf)).isEqualTo("CSRF_INVALID");
        Client admin = SystemAdmins.signIn(api).user().browser().withoutCsrfHeader();
        MvcResult adminNoCsrf = admin.performOutsideContract(HttpMethod.POST, post(LIST));
        assertThat(adminNoCsrf.getResponse().getStatus()).isEqualTo(403);
        assertThat(code(adminNoCsrf)).isEqualTo("CSRF_INVALID");
    }

    @Test
    void theAccountSettingsBodyCannotOpenTheArea() {
        Client member = api.register("adminareaself").browser();
        int version = member.get("/api/v1/auth/me").json("$.version");
        member.patch("/api/v1/auth/me", Map.of("systemAdmin", true, "version", version))
                .expectProblem(400, "VALIDATION_FAILED");

        member.get(LIST).expectProblem(404, "RESOURCE_NOT_FOUND");
    }

    private static String code(MvcResult result) throws Exception {
        return JsonPath.read(result.getResponse().getContentAsString(StandardCharsets.UTF_8), "$.code");
    }
}
