package com.taskflow.security;

import static com.taskflow.support.api.ProjectWorld.addProjectMember;
import static com.taskflow.support.api.ProjectWorld.addWorkspaceMember;
import static com.taskflow.support.api.ProjectWorld.createProject;
import static com.taskflow.support.api.ProjectWorld.createWorkspace;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.support.web.TestSupportController;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.boot.web.servlet.ServletContextInitializer;
import org.springframework.boot.web.servlet.ServletContextInitializerBeans;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.filter.FormContentFilter;

/**
 * P7-FIX-B1 중 발견(Queen 승인 — P7-S-01 과 같은 종류): Spring Boot 기본 {@code FormContentFilter}(보안 체인 앞, order -9900)가 PUT·PATCH·
 * DELETE 의 폼 본문({@code application/x-www-form-urlencoded})을 해석하다 깨진 퍼센트 이스케이프({@code %ZZ}·{@code %} — {@code URLDecoder}
 * 의 {@code IllegalArgumentException})에서 터져 <b>비로그인·CSRF 토큰 없이</b> 500 + ERROR 로그 두 건(스택 약 90줄, 이스케이프 뒤 두 글자)이
 * 났다. 계약의 요청 본문은 JSON·multipart 뿐이라(폼 본문을 받는 오퍼레이션이 없다) {@code spring.mvc.formcontent.filter.enabled=false} 로
 * 끈다. 이제 그런 요청은 보안 체인(403 CSRF·401 인증)과 핸들러(415 — JSON 만 받는다, 404)가 평소대로 답하고 ERROR 로그가 없다. 정상 JSON
 * 쓰기는 그대로다. POST 폼 본문(Tomcat 이 해석)은 {@code MalformedQueryHttpSecurityTest} 가 400 을 지킨다.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ActiveProfiles(TestSupportController.PROFILE)
@ExtendWith(OutputCaptureExtension.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class FormContentHttpSecurityTest extends IntegrationTest {

    private static final String FORM = "application/x-www-form-urlencoded";
    /** 고치기 전에 요청마다 남던 ERROR 두 건(Tomcat 의 서블릿 예외 + 오류 디스패치)의 문장. */
    private static final List<String> ERROR_MARKERS = List.of("Unhandled exception", "threw exception");
    private static final List<String> BROKEN_BODIES = List.of("title=%ZZ", "x=%", "x=%E", "%ZZ=1", "x=%u0041");

    @LocalServerPort
    int port;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    ListableBeanFactory beanFactory;

    private RegisteredUser member;
    private String task;

    @BeforeAll
    void createWorld() {
        TestApi api = new TestApi(mockMvc);
        RegisteredUser lead = api.register("p7fc-lead");
        member = api.register("p7fc-member");
        String workspace = createWorkspace(lead, "p7fc W");
        addWorkspaceMember(lead, workspace, member, "MEMBER");
        String project = createProject(lead, workspace, "p7fc P");
        addProjectMember(lead, project, member, "MEMBER");
        task = TaskApi.createTask(lead, project, "p7fc 원래 제목");
    }

    @Test
    void theFormContentFilterIsNotRegistered() {
        List<String> formFilters = new java.util.ArrayList<>();
        for (ServletContextInitializer initializer : new ServletContextInitializerBeans(beanFactory)) {
            if (initializer instanceof FilterRegistrationBean<?> registration
                    && registration.getFilter() instanceof FormContentFilter filter) {
                formFilters.add(filter.getClass().getName());
            }
        }
        assertThat(formFilters).isEmpty();
    }

    /**
     * 깨진 이스케이프 5종 × PATCH·PUT·DELETE × 행위자 3(쿠키 없음 — CSRF 토큰도 없음, 비로그인 + CSRF 토큰, 로그인 + CSRF 토큰): 500 이 하나도
     * 없고 ERROR 로그가 없다. 응답은 각 단계의 평소 판정 — 403 {@code CSRF_INVALID} → 401 → 415(JSON 본문만)·404(없는 댓글). 아무것도 바뀌지
     * 않는다.
     */
    @Test
    void brokenEscapesInPutPatchAndDeleteFormBodiesAreNever500AndLeaveNoErrorLog(CapturedOutput output) throws Exception {
        RealHttpBrowser anonymous = RealHttpBrowser.anonymous(port);
        RealHttpBrowser browser = RealHttpBrowser.sameSessionAs(port, member.browser());
        Map<String, String> targets = new LinkedHashMap<>();
        targets.put("PATCH", "/api/v1/tasks/" + task);
        targets.put("PUT", "/api/v1/tasks/" + task + "/participants");
        targets.put("DELETE", "/api/v1/comments/" + UUID.randomUUID() + "?version=0");
        Map<String, Integer> signedIn = Map.of("PATCH", 415, "PUT", 415, "DELETE", 404);
        int errorsBefore = errors(output);
        SoftAssertions softly = new SoftAssertions();
        HttpClient cookieless = HttpClient.newHttpClient();
        for (String body : BROKEN_BODIES) {
            byte[] bytes = body.getBytes(StandardCharsets.US_ASCII);
            targets.forEach((method, path) -> {
                String label = method + " " + path + " ← " + body;
                softly.assertThat(send(cookieless, method, path, bytes)).as("쿠키 없음 — %s", label).isEqualTo(403);
                RealHttpBrowser.Response csrfOnly = anonymous.send(method, path, Map.of("Content-Type", FORM), bytes, true);
                softly.assertThat(csrfOnly.status()).as("비로그인 + CSRF — %s", label).isEqualTo(401);
                RealHttpBrowser.Response user = browser.send(method, path, Map.of("Content-Type", FORM), bytes, true);
                softly.assertThat(user.status()).as("로그인 — %s (%s)", label, user.abbreviated())
                        .isEqualTo(signedIn.get(method));
            });
        }
        softly.assertThat(errors(output) - errorsBefore).as("ERROR 로그 없음").isZero();
        softly.assertThat(jdbc.sql("SELECT title FROM tasks WHERE id = :id").param("id", UUID.fromString(task))
                .query(String.class).single()).as("Task 가 바뀌지 않는다").isEqualTo("p7fc 원래 제목");
        softly.assertAll();
    }

    /** 대조 — 정상 JSON 쓰기(PATCH·PUT)는 그대로 200 이고 값이 바뀐다. */
    @Test
    void jsonWritesAreUnaffected() {
        String fresh = TaskApi.createTask(member, projectOf(task), "p7fc JSON 원래");
        RealHttpBrowser browser = RealHttpBrowser.sameSessionAs(port, member.browser());
        RealHttpBrowser.Response patch = browser.send("PATCH", "/api/v1/tasks/" + fresh,
                Map.of("Content-Type", "application/json"),
                "{\"title\":\"p7fc JSON 바뀜\",\"version\":0}".getBytes(StandardCharsets.UTF_8), true);
        assertThat(patch.status()).as(patch.abbreviated()).isEqualTo(200);
        assertThat(patch.<String>json("$.title")).isEqualTo("p7fc JSON 바뀜");
        RealHttpBrowser.Response put = browser.send("PUT", "/api/v1/tasks/" + fresh + "/participants",
                Map.of("Content-Type", "application/json"),
                ("{\"participantIds\":[\"" + member.id() + "\"],\"version\":1}").getBytes(StandardCharsets.UTF_8), true);
        assertThat(put.status()).as(put.abbreviated()).isEqualTo(200);
        assertThat(put.<List<String>>json("$.participantIds")).containsExactly(member.id().toString());
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────────

    /** 쿠키·CSRF 헤더 없는 요청(비로그인 위조 흉내)의 상태. */
    private int send(HttpClient client, String method, String path, byte[] body) {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Content-Type", FORM).method(method, HttpRequest.BodyPublishers.ofByteArray(body)).build();
        try {
            return client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private String projectOf(String taskId) {
        return jdbc.sql("SELECT project_id FROM tasks WHERE id = :id").param("id", UUID.fromString(taskId))
                .query(UUID.class).single().toString();
    }

    private static int errors(CapturedOutput output) {
        String all = output.getAll();
        int count = 0;
        for (String marker : ERROR_MARKERS) {
            for (int index = all.indexOf(marker); index >= 0; index = all.indexOf(marker, index + marker.length())) {
                count++;
            }
        }
        return count;
    }
}
