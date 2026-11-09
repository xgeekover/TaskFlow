package com.taskflow.security;

import static com.taskflow.support.api.ProjectWorld.createProject;
import static com.taskflow.support.api.ProjectWorld.createWorkspace;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.AttachmentApi;
import com.taskflow.support.api.AttachmentApi.Samples;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.support.web.TestSupportController;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/**
 * P8-T21 ②·⑤ — 보안 헤더(실제 Tomcat 11.0.27 — 컨텍스트는 다른 실제 HTTP 보안 테스트와 같은 구성이라 공유한다).
 *
 * <ul>
 *   <li><b>② P8-S-04</b>: 보안 체인을 지나는 응답(로그인 200·비로그인 401·로그인 404·공개 200·첨부 다운로드)은
 *       {@code Cross-Origin-Resource-Policy: same-origin} 을 단다 — SPA 와 API 는 같은 출처(개발 Vite 프록시·E2E·풀스택 nginx)라 SPA 의 요청은
 *       영향이 없고, 다른 출처(형제 서브도메인 포함)는 응답을 하위 리소스로 끌어 쓰지 못한다.</li>
 *   <li><b>⑤ P8-S-05</b>: 방화벽 거부({@code //}·{@code ;})와 컨테이너 경로 거부({@code %2F}·{@code %00}·루트 위 {@code %2e%2e})의 ERROR 디스패치
 *       400 {@code MALFORMED_REQUEST} 도 401·404 와 <b>같은 보안 헤더 집합</b>을 단다. 고치기 전에는 하나도 없었다 — Spring Security 의
 *       {@code HeaderWriterFilter} 가 {@code OncePerRequestFilter} 의 기본값대로 ERROR 디스패치를 건너뛰었다(7.1.2 바이트코드).</li>
 * </ul>
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ActiveProfiles(TestSupportController.PROFILE)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SecurityHeadersHttpSecurityTest extends IntegrationTest {

    private static final String ME = "/api/v1/auth/me";
    private static final String CORP = "Cross-Origin-Resource-Policy";
    /** 보안 체인이 붙이는 헤더 — HSTS 는 보안 연결에서만이라 여기(HTTP)서는 모두 없다(같다). */
    private static final List<String> SECURITY_HEADERS = List.of("Cache-Control", "Pragma", "Expires",
            "X-Content-Type-Options", "X-Frame-Options", "X-XSS-Protection", "Strict-Transport-Security", CORP);

    @LocalServerPort
    int port;

    @Autowired
    MockMvc mockMvc;

    private RegisteredUser member;
    private String attachment;

    @BeforeAll
    void createWorld() {
        member = new TestApi(mockMvc).register("p8t21-headers");
        String workspace = createWorkspace(member, "p8t21h W");
        String project = createProject(member, workspace, "p8t21h P");
        String task = TaskApi.createTask(member, project, "p8t21h 첨부 대상");
        attachment = AttachmentApi.uploadToTask(member, task, "p8t21.png", Samples.png());
    }

    /** ② — 보안 체인을 지나는 응답마다 {@code Cross-Origin-Resource-Policy: same-origin} 하나. */
    @Test
    void p8s04SecuredResponsesAreSameOriginResources() {
        RealHttpBrowser anonymous = RealHttpBrowser.anonymous(port);
        RealHttpBrowser session = RealHttpBrowser.sameSessionAs(port, member.browser());
        Map<String, RealHttpBrowser.Response> responses = new LinkedHashMap<>();
        responses.put("로그인 200 /auth/me", session.get(ME));
        responses.put("비로그인 401 /auth/me", anonymous.get(ME));
        responses.put("로그인 404 없는 프로젝트", session.get("/api/v1/projects/" + UUID.randomUUID()));
        responses.put("공개 200 /auth/csrf", anonymous.get("/api/v1/auth/csrf"));
        responses.put("첨부 다운로드 200", session.get("/api/v1/attachments/" + attachment + "/download"));
        Map<String, Integer> statuses = Map.of("로그인 200 /auth/me", 200, "비로그인 401 /auth/me", 401,
                "로그인 404 없는 프로젝트", 404, "공개 200 /auth/csrf", 200, "첨부 다운로드 200", 200);
        SoftAssertions softly = new SoftAssertions();
        responses.forEach((label, response) -> {
            softly.assertThat(response.status()).as("%s — %s", label, response.abbreviated()).isEqualTo(statuses.get(label));
            softly.assertThat(response.all(CORP)).as("%s — CORP", label).containsExactly("same-origin");
        });
        softly.assertThat(responses.get("첨부 다운로드 200").all("X-Content-Type-Options")).as("대조 — 첨부의 nosniff")
                .containsExactly("nosniff");
        softly.assertAll();
    }

    /**
     * ⑤ — 방화벽·컨테이너 경로 거부(비로그인·로그인)의 400 {@code MALFORMED_REQUEST} 는 401·404 와 같은 보안 헤더(이름·값)를 단다. 기준인
     * 401 은 {@code nosniff}·{@code DENY}·{@code no-store}·CORP 를 가진다(헤더를 읽는 방식이 맞다).
     */
    @Test
    void p8s05FirewallAndErrorDispatchRejectionsCarryTheSameSecurityHeadersAs401And404() {
        RealHttpBrowser anonymous = RealHttpBrowser.anonymous(port);
        RealHttpBrowser session = RealHttpBrowser.sameSessionAs(port, member.browser());
        RealHttpBrowser.Response unauthorized = anonymous.get(ME);
        RealHttpBrowser.Response notFound = session.get("/api/v1/projects/" + UUID.randomUUID());
        Map<String, List<String>> expected = securityHeaders(unauthorized);
        SoftAssertions softly = new SoftAssertions();
        softly.assertThat(unauthorized.status()).isEqualTo(401);
        softly.assertThat(notFound.status()).isEqualTo(404);
        softly.assertThat(expected.get("X-Content-Type-Options")).as("기준 401").containsExactly("nosniff");
        softly.assertThat(expected.get("X-Frame-Options")).as("기준 401").containsExactly("DENY");
        softly.assertThat(expected.get("Cache-Control")).as("기준 401").anyMatch(value -> value.contains("no-store"));
        softly.assertThat(expected.get(CORP)).as("기준 401").containsExactly("same-origin");
        softly.assertThat(securityHeaders(notFound)).as("404 는 401 과 같은 보안 헤더").isEqualTo(expected);

        Map<String, RealHttpBrowser.Response> rejected = new LinkedHashMap<>();
        rejected.put("비로그인 방화벽 //", anonymous.get("/api/v1//auth/me"));
        rejected.put("로그인 방화벽 //", session.get("/api/v1//auth/me"));
        rejected.put("비로그인 방화벽 ;", anonymous.get(ME + ";p8t21=1"));
        rejected.put("로그인 방화벽 ;", session.get(ME + ";p8t21=1"));
        rejected.put("비로그인 컨테이너 %2F", anonymous.get("/api/v1/auth%2Fme"));
        rejected.put("로그인 컨테이너 %00", session.get(ME + "%00"));
        rejected.put("비로그인 컨테이너 루트 위 %2e%2e", anonymous.get("/%2e%2e/api/v1/auth/me"));
        rejected.forEach((label, response) -> {
            softly.assertThat(response.status()).as("%s — %s", label, response.abbreviated()).isEqualTo(400);
            softly.assertThat(response.code()).as(label).isEqualTo("MALFORMED_REQUEST");
            softly.assertThat(securityHeaders(response)).as("%s — 401 과 같은 보안 헤더", label).isEqualTo(expected);
        });
        softly.assertAll();
    }

    private static Map<String, List<String>> securityHeaders(RealHttpBrowser.Response response) {
        Map<String, List<String>> headers = new LinkedHashMap<>();
        for (String header : SECURITY_HEADERS) {
            headers.put(header, response.all(header));
        }
        return headers;
    }
}
