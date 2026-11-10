package com.taskflow.security;

import static com.taskflow.security.RealHttpBrowser.closing;
import static com.taskflow.security.RealHttpBrowser.filePartHead;
import static com.taskflow.support.api.DashboardApi.MY_TASKS;
import static com.taskflow.support.api.DashboardApi.projectDashboardPath;
import static com.taskflow.support.api.ProjectWorld.addProjectMember;
import static com.taskflow.support.api.ProjectWorld.addWorkspaceMember;
import static com.taskflow.support.api.ProjectWorld.createProject;
import static com.taskflow.support.api.ProjectWorld.createWorkspace;

import com.jayway.jsonpath.JsonPath;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.AttachmentApi;
import com.taskflow.support.api.Client;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.support.web.TestSupportController;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.StringJoiner;
import java.util.UUID;
import java.util.function.Function;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/**
 * P7-FIX-B1 — 해석할 수 없는 쿼리의 실제 HTTP 회귀 (D-086 P7-S-01; 처음 재현 두 개는 {@code Phase7QueryDecodingHttpSecurityTest#p7s01…} 가
 * 뒤집혀 지킨다). 실제 Tomcat 11 만 쿼리를 디코딩하므로 실제 HTTP 로 친다(테스트 전략 E-10 — MockMvc 는 쿼리를 다시 인코딩한다). 컨텍스트는
 * 다른 실제 HTTP 보안 테스트와 같은 구성이라 공유한다.
 *
 * <p>보안 체인 앞의 {@code shared.presentation.web.QueryDecodingFilter} 가 쿼리 해석을 강제한다: 해석할 수 없으면(잘못된 퍼센트 인코딩·
 * UTF-8, 이름 없는 값, 컨테이너의 파라미터 수 상한 초과) 어느 경로·메서드·인증 상태든 같은 400 {@code MALFORMED_REQUEST} problem 이고, 세션·
 * CSRF 토큰·인증·핸들러 선택보다 먼저라 쿠키를 심지 않고 401·403·404 를 앞지른다. 로그는 값 없는 INFO 한 줄 — 값의 CR/LF 로 줄을 위조할 수
 * 없다. JDK {@code HttpClient}(URI)가 거부하는 깨진 이스케이프({@code %ZZ}·{@code %}·{@code %E}·{@code %u0041})는 원시 소켓(HTTP/1.0)으로
 * 보낸다.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ActiveProfiles(TestSupportController.PROFILE)
@ExtendWith(OutputCaptureExtension.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class MalformedQueryHttpSecurityTest extends IntegrationTest {

    private static final String PROJECTS = "/api/v1/projects";
    /** 거부의 로그 한 줄(GlobalExceptionHandler — INFO, 메서드·경로만). */
    private static final String REJECTED = "Rejected a request whose parameters cannot be decoded: ";
    private static final String UNHANDLED = "Unhandled exception";
    /**
     * 보안 체인이 붙이는 헤더 — 체인 앞의 거부도 같아야 한다(HSTS 는 보안 연결에서만 — 여기서는 둘 다 없다). CORP 포함(P8-FIX-B5 ① — P8-T21
     * 리뷰 R1: 체인 앞 필터의 작성기 사본에는 없었다 — 이제 체인과 같은 작성기).
     */
    private static final List<String> SECURITY_HEADERS = List.of("Cache-Control", "Pragma", "Expires",
            "X-Content-Type-Options", "X-Frame-Options", "X-XSS-Protection", "Strict-Transport-Security",
            "Cross-Origin-Resource-Policy");
    /** 문법은 올바른 이스케이프지만 UTF-8 이 아니다 — 짝 없는 서로게이트(CESU 꼴)·잘못된 바이트·초과 길이·끊김·U+10FFFF 초과. */
    private static final List<String> MALFORMED_UTF8 = List.of("%ED%A0%80", "%ED%B0%80", "%ED%BF%BF", "%FF", "%80",
            "%C0%AF", "%C1%BF", "%E0%80%AF", "%F0%80%80%AF", "%E2%82", "%F4%90%80%80", "%F5%80%80%80", "%D8%00");
    /** URI 문법이 거부해 원시 소켓으로만 보내는 깨진 이스케이프. */
    private static final List<String> BROKEN_ESCAPES = List.of("%ZZ", "%", "%E", "%u0041", "%G0");

    @LocalServerPort
    int port;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private RegisteredUser member;
    private String project;
    private String task;

    @BeforeAll
    void createWorld() {
        TestApi api = new TestApi(mockMvc);
        RegisteredUser lead = api.register("p7mq-lead");
        member = api.register("p7mq-member");
        String workspace = createWorkspace(lead, "p7mq W");
        addWorkspaceMember(lead, workspace, member, "MEMBER");
        project = createProject(lead, workspace, "p7mq P");
        addProjectMember(lead, project, member, "MEMBER");
        task = TaskApi.createTask(lead, project, "p7mq 원래 제목");
    }

    /**
     * 인코딩(잘못된 UTF-8 13종 + 깨진 이스케이프 5종 + 이름 없는 값) × 위치(값·이름·올바른 파라미터 뒤·값 가운데) × 경로(대시보드·목록·
     * 프로젝트 대시보드·Task 상세·내 정보 — 계약상 쿼리가 없는 오퍼레이션 포함) × 메서드(GET·POST·PATCH·DELETE·multipart) — 모두 같은 400
     * {@code MALFORMED_REQUEST} problem({@code fieldErrors} 없음, {@code instance} = 쿼리를 뺀 경로, {@code traceId} = 응답 헤더, 보안 헤더,
     * 값·내부 정보 없음)이고, 쓰기는 아무것도 만들거나 바꾸지 않는다. 요청마다 INFO 한 줄, ERROR 0.
     */
    @Test
    void everyUndecodableQueryIsOneMalformedRequestWhateverTheEncodingPositionRouteOrMethod(CapturedOutput output) {
        RealHttpBrowser browser = RealHttpBrowser.sameSessionAs(port, member.browser());
        SoftAssertions softly = new SoftAssertions();
        int rejectedBefore = count(output, REJECTED);
        int unhandledBefore = count(output, UNHANDLED);
        int sent = 0;

        List<String> queries = new ArrayList<>();
        for (String bad : MALFORMED_UTF8) {
            queries.addAll(List.of("x=" + bad, bad + "=1", "size=1&x=" + bad, "q=ok" + bad + "ok"));
        }
        queries.addAll(List.of("=1", "=", "a=1&=2", "&=x"));
        List<String> routes = List.of(MY_TASKS, PROJECTS, TaskApi.tasksPath(project), projectDashboardPath(project),
                "/api/v1/tasks/" + task, "/api/v1/auth/me");
        for (String route : routes) {
            for (String query : queries) {
                RealHttpBrowser.Response response = browser.get(route + "?" + query);
                assertMalformed(softly, route + "?" + query, route, response.status(), response.text(), response::first);
                sent++;
            }
        }
        for (String route : List.of(MY_TASKS, "/api/v1/tasks/" + task)) {
            for (String broken : BROKEN_ESCAPES) {
                for (String query : List.of("x=" + broken, broken + "=1", "x=a" + broken)) {
                    RawResponse response = raw("GET", route + "?" + query, sessionOf(member.browser(), false), null);
                    assertMalformed(softly, "원시 " + route + "?" + query, route, response.status(), response.body(),
                            response::header);
                    sent++;
                }
            }
        }

        long workspacesBefore = rows("SELECT COUNT(*) FROM workspace_members WHERE user_id = :value", member.id());
        long attachmentsBefore = rows("SELECT COUNT(*) FROM attachments WHERE task_id = :value",
                UUID.fromString(task));
        Map<String, RealHttpBrowser.Response> writes = new LinkedHashMap<>();
        writes.put("/api/v1/workspaces", browser.send("POST", "/api/v1/workspaces?x=%ED%A0%80",
                Map.of("Content-Type", "application/json"), utf8("{\"name\":\"p7mq 만들어지면 안 됨\"}"), true));
        writes.put("/api/v1/tasks/" + task, browser.send("PATCH", "/api/v1/tasks/" + task + "?x=%FF",
                Map.of("Content-Type", "application/json"), utf8("{\"title\":\"p7mq 바뀌면 안 됨\",\"version\":0}"), true));
        writes.put(AttachmentApi.taskAttachmentsPath(task), browser.postMultipart(AttachmentApi.taskAttachmentsPath(task)
                + "?x=%C0%AF", filePartHead("p7mq.txt"), utf8("p7mq"), closing()));
        String commentPath = "/api/v1/comments/" + UUID.randomUUID();
        writes.put(commentPath, browser.send("DELETE", commentPath + "?version=%E2%82", Map.of(), null, true));
        writes.forEach((path, response) -> assertMalformed(softly, response.request(), path, response.status(),
                response.text(), response::first));
        RawResponse rawPost = raw("POST", "/api/v1/workspaces?x=%ZZ", withJson(sessionOf(member.browser(), true)),
                utf8("{\"name\":\"p7mq 원시도 안 됨\"}"));
        assertMalformed(softly, "원시 POST workspaces", "/api/v1/workspaces", rawPost.status(), rawPost.body(),
                rawPost::header);
        sent += writes.size() + 1;

        softly.assertThat(rows("SELECT COUNT(*) FROM workspace_members WHERE user_id = :value", member.id()))
                .as("워크스페이스가 생기지 않는다").isEqualTo(workspacesBefore);
        softly.assertThat(jdbc.sql("SELECT title FROM tasks WHERE id = :id").param("id", UUID.fromString(task))
                .query(String.class).single()).as("Task 가 바뀌지 않는다").isEqualTo("p7mq 원래 제목");
        softly.assertThat(rows("SELECT COUNT(*) FROM attachments WHERE task_id = :value", UUID.fromString(task)))
                .as("첨부가 생기지 않는다").isEqualTo(attachmentsBefore);
        softly.assertThat(count(output, REJECTED) - rejectedBefore).as("요청마다 INFO 한 줄").isEqualTo(sent);
        softly.assertThat(count(output, UNHANDLED) - unhandledBefore).as("ERROR 없음").isZero();
        softly.assertAll();
    }

    /**
     * 판정 순서(D-086 — "쿼리 해석 실패가 인증·CSRF 판정보다 먼저"): 쿠키 없는 요청의 해석할 수 없는 쿼리는 공개 경로(health·info·CSRF 토큰·
     * 로그인·가입·로그아웃·재설정 요청), 보호된 경로(401 앞), CSRF 가 필요한 쓰기(403 앞), 없는 API 경로·{@code /api} 밖 경로(핸들러 선택·
     * {@code denyAll} 앞), 남의 업로드(multipart 본문 해석 앞)에서 모두 같은 400 이고 <b>쿠키를 하나도 심지 않는다</b>(세션·CSRF 토큰을 만들기
     * 전 — 보안 체인을 지나지 않았다). 인코딩은 올바르지만 컨테이너의 파라미터 수 상한을 넘는 쿼리도 같다(필터가 컨테이너 해석을 강제한다 —
     * 핸들러 단계의 같은 400 에 맡기면 401·403 이 먼저가 된다). 대조: 해석할 수 있는 쿼리면 각 단계가 평소대로 200·401·403 이고 보안 체인이
     * CSRF 쿠키를 심는다.
     */
    @Test
    void undecodableQueriesAreRejectedBeforeTheSessionCsrfAuthenticationAndHandlerSelection() {
        byte[] login = utf8("{\"email\":\"p7mq-nobody@example.com\",\"password\":\"Passw0rd!nobody\"}");
        byte[] register = utf8("{\"email\":\"p7mq-new@example.com\",\"password\":\"Passw0rd!new-p7mq\",\"displayName\":\"새\"}");
        byte[] reset = utf8("{\"email\":\"p7mq-nobody@example.com\"}");
        Map<String, String> json = Map.of("Content-Type", "application/json");
        Map<String, RawResponse> rejected = new LinkedHashMap<>();
        rejected.put("health", raw("GET", "/actuator/health?x=%FF", Map.of(), null));
        rejected.put("info", raw("GET", "/actuator/info?%ED%A0%80=1", Map.of(), null));
        rejected.put("CSRF 토큰", raw("GET", "/api/v1/auth/csrf?x=%ZZ", Map.of(), null));
        rejected.put("로그인(CSRF 없음)", raw("POST", "/api/v1/auth/login?x=%FF", json, login));
        rejected.put("가입(CSRF 없음)", raw("POST", "/api/v1/auth/register?x=%C0%AF", json, register));
        rejected.put("로그아웃(CSRF 없음)", raw("POST", "/api/v1/auth/logout?x=%", Map.of(), null));
        rejected.put("재설정 요청(CSRF 없음)", raw("POST", "/api/v1/auth/password-reset/request?=1", json, reset));
        rejected.put("보호된 GET", raw("GET", MY_TASKS + "?x=%E2%82", Map.of(), null));
        rejected.put("없는 API 경로", raw("GET", "/api/v1/no-such-thing?x=%FF", Map.of(), null));
        rejected.put("/api 밖", raw("GET", "/anything?x=%FF", Map.of(), null));
        rejected.put("남의 업로드(multipart)", raw("POST", AttachmentApi.taskAttachmentsPath(task) + "?x=%FF",
                Map.of("Content-Type", "multipart/form-data; boundary=" + RealHttpBrowser.BOUNDARY),
                RealHttpBrowser.concat(filePartHead("p7mq.txt"), utf8("p7mq"), closing())));
        // 파라미터 수 상한(1,000) 초과 — 인코딩은 올바르지만 컨테이너가 해석하지 못한다: 필터가 컨테이너 해석을 강제하므로 401·403 보다 먼저
        String overLimit = "a&".repeat(1000) + "a";
        rejected.put("파라미터 1,001개(보호된 GET)", raw("GET", MY_TASKS + "?" + overLimit, Map.of(), null));
        rejected.put("파라미터 1,001개(CSRF 없는 로그인)", raw("POST", "/api/v1/auth/login?" + overLimit, json, login));
        SoftAssertions softly = new SoftAssertions();
        rejected.forEach((label, response) -> {
            softly.assertThat(response.status()).as(label).isEqualTo(400);
            softly.assertThat(response.code()).as(label).isEqualTo("MALFORMED_REQUEST");
            softly.assertThat(response.header("Set-Cookie")).as("%s — 쿠키(세션·CSRF 토큰)를 심지 않는다", label).isNull();
            softly.assertThat(response.header("X-Content-Type-Options")).as(label).isEqualTo("nosniff");
        });
        softly.assertThat(rows("SELECT COUNT(*) FROM users WHERE email = :value", "p7mq-new@example.com"))
                .as("가입은 일어나지 않는다").isZero();

        softly.assertThat(raw("GET", "/actuator/health?x=1", Map.of(), null).status()).as("대조 — health").isEqualTo(200);
        RawResponse token = raw("GET", "/api/v1/auth/csrf?x=1", Map.of(), null);
        softly.assertThat(token.status()).as("대조 — CSRF 토큰").isEqualTo(200);
        softly.assertThat(token.header("Set-Cookie")).as("대조 — CSRF 쿠키").startsWith(Client.CSRF_COOKIE + "=");
        softly.assertThat(raw("POST", "/api/v1/auth/login?x=1", json, login).status()).as("대조 — CSRF 없는 로그인")
                .isEqualTo(403);
        RawResponse unauthenticated = raw("GET", MY_TASKS + "?x=1", Map.of(), null);
        softly.assertThat(unauthenticated.status()).as("대조 — 보호된 GET").isEqualTo(401);
        softly.assertThat(unauthenticated.header("Set-Cookie")).as("대조 — 보안 체인은 CSRF 쿠키를 심는다")
                .startsWith(Client.CSRF_COOKIE + "=");
        softly.assertThat(raw("GET", "/api/v1/no-such-thing?x=1", Map.of(), null).status()).as("대조 — 없는 API 경로")
                .isEqualTo(401);
        softly.assertThat(raw("GET", MY_TASKS + "?" + "a&".repeat(999) + "a", Map.of(), null).status())
                .as("대조 — 파라미터 1,000개(상한 안)면 보호된 GET 은 401").isEqualTo(401);
        softly.assertAll();
    }

    /**
     * 로그(CWE-117 — P7-S-01 ③④): 거부된 요청마다 그 요청의 {@code traceId} 를 단 로그 줄은 <b>정확히 하나</b>이고 INFO 다 — 메서드와 쿼리를
     * 뺀 경로뿐(쿼리·값·이름·예외 메시지·스택 없음). 값·이름에 {@code %0A}·{@code %0D%0A} 로 "진짜처럼 보이는 줄"을 넣어도 그 글자는 출력
     * 어디에도 없다(값을 남기지 않으므로 이스케이프가 필요 없다 — 로그 전반의 CR/LF 이스케이프는 Phase 8 운영 로깅). 처리기·필터의 WARN·ERROR 0.
     */
    @Test
    void theRejectionLeavesOneValueFreeInfoLineThatCannotBeForged(CapturedOutput output) {
        RealHttpBrowser browser = RealHttpBrowser.sameSessionAs(port, member.browser());
        String marker = "P7MQ-FORGED-" + UUID.randomUUID().toString().substring(0, 8);
        String fakeLine = "2026-01-01T00:00:00.000%2B09:00%20%20INFO%201%20---%20%5Btaskflow-api%5D%20" + marker;
        Map<String, String> traceIdToRequest = new LinkedHashMap<>();
        SoftAssertions softly = new SoftAssertions();
        List<String> targets = List.of(MY_TASKS + "?x=%FF%0A" + fakeLine, MY_TASKS + "?%0A" + fakeLine + "%ED%A0%80=1",
                PROJECTS + "?q=%0D%0A" + fakeLine + "%E2%82", PROJECTS + "?size=1&=%0A" + fakeLine);
        for (String target : targets) {
            RealHttpBrowser.Response response = browser.get(target);
            softly.assertThat(response.status()).as(target).isEqualTo(400);
            traceIdToRequest.put(response.first("X-Trace-Id"), "GET " + target.substring(0, target.indexOf('?')));
        }
        RealHttpBrowser.Response write = browser.send("POST", "/api/v1/workspaces?x=%C0%AF%0A" + fakeLine,
                Map.of("Content-Type", "application/json"), utf8("{\"name\":\"p7mq 위조\"}"), true);
        softly.assertThat(write.status()).isEqualTo(400);
        traceIdToRequest.put(write.first("X-Trace-Id"), "POST /api/v1/workspaces");
        RawResponse anonymous = raw("GET", "/actuator/health?x=%ZZ%0A" + fakeLine, Map.of(), null);
        softly.assertThat(anonymous.status()).isEqualTo(400);
        traceIdToRequest.put(anonymous.header("X-Trace-Id"), "GET /actuator/health");

        String all = output.getAll();
        softly.assertThat(all).as("위조한 글자가 출력 어디에도 없다").doesNotContain(marker).doesNotContain("P7MQ-FORGED");
        traceIdToRequest.forEach((traceId, request) -> {
            List<String> lines = all.lines().filter(line -> line.contains(traceId)).toList();
            softly.assertThat(lines).as("traceId %s(%s) 의 로그 줄", traceId, request).hasSize(1);
            for (String line : lines) {
                softly.assertThat(line).as(request).contains(" INFO ").contains(REJECTED + request)
                        .endsWith(REJECTED + request).doesNotContain("?").doesNotContain("%");
            }
        });
        softly.assertThat(all.lines().filter(line -> (line.contains("GlobalExceptionHandler")
                || line.contains("QueryDecodingFilter")) && (line.contains(" WARN ") || line.contains(" ERROR "))))
                .as("처리기·필터의 WARN·ERROR 없음").isEmpty();
        softly.assertAll();
    }

    /**
     * 퍼센트 인코딩 밖의 컨테이너 규칙도 500 이 아니라 400 이다(고치기 전에는 모두 Tomcat {@code InvalidParameterException} → 500):
     * 파라미터 수 상한({@code server.tomcat.max-parameter-count} 기본 1,000 — 쿼리 + 본문) 1,001개(필터가 컨테이너 해석을 강제해 잡는다,
     * 1,000개는 200), 이름 없는 값({@code ?=1}·{@code ?size=1&=2}). 필터가 컨테이너 해석을 강제하지 않는 경로 — multipart 요청의 수 상한
     * 초과(본문 해석이 인증 앞으로 오지 않게 부르지 않는다)와 POST 폼 본문의 잘못된 인코딩(Tomcat 이 본문을 파라미터로 해석한다) — 은
     * 핸들러 단계에서 같은 400 이고 아무것도 바꾸지 않는다. ERROR 0.
     */
    @Test
    void containerParameterRulesBeyondPercentEncodingAre400Not500(CapturedOutput output) {
        RealHttpBrowser browser = RealHttpBrowser.sameSessionAs(port, member.browser());
        SoftAssertions softly = new SoftAssertions();
        int unhandledBefore = count(output, UNHANDLED);
        String thousand = "a&".repeat(999) + "a";
        softly.assertThat(browser.get(MY_TASKS + "?" + thousand).status()).as("파라미터 1,000개 — 상한 안").isEqualTo(200);
        RealHttpBrowser.Response overLimit = browser.get(MY_TASKS + "?" + thousand + "&a");
        assertMalformed(softly, "파라미터 1,001개", MY_TASKS, overLimit.status(), overLimit.text(), overLimit::first);
        for (String query : List.of("=1", "size=1&=2")) {
            RealHttpBrowser.Response noName = browser.get(MY_TASKS + "?" + query);
            assertMalformed(softly, "이름 없는 값 " + query, MY_TASKS, noName.status(), noName.text(), noName::first);
        }

        String uploadPath = AttachmentApi.taskAttachmentsPath(task);
        long attachmentsBefore = rows("SELECT COUNT(*) FROM attachments WHERE task_id = :value", UUID.fromString(task));
        RealHttpBrowser.Response upload = browser.postMultipart(uploadPath + "?" + thousand + "&a",
                filePartHead("p7mq-limit.txt"), utf8("p7mq"), closing());
        softly.assertThat(upload.status()).as("multipart + 파라미터 1,001개 — %s", upload.abbreviated()).isEqualTo(400);
        softly.assertThat(upload.code()).isEqualTo("MALFORMED_REQUEST");
        softly.assertThat(rows("SELECT COUNT(*) FROM attachments WHERE task_id = :value", UUID.fromString(task)))
                .as("첨부가 생기지 않는다").isEqualTo(attachmentsBefore);

        String archivePath = "/api/v1/tasks/" + task + "/archive";
        RealHttpBrowser.Response form = browser.post(archivePath, "application/x-www-form-urlencoded", true,
                "x=%FF".getBytes(StandardCharsets.US_ASCII));
        assertMalformed(softly, "POST 폼 본문 %FF", archivePath, form.status(), form.text(), form::first);
        softly.assertThat(jdbc.sql("SELECT archived_at IS NULL FROM tasks WHERE id = :id").param("id", UUID.fromString(task))
                .query(Boolean.class).single()).as("보관되지 않는다").isTrue();
        softly.assertThat(count(output, UNHANDLED) - unhandledBefore).as("ERROR 없음").isZero();
        softly.assertAll();
    }

    /**
     * 대조 — 해석할 수 있는 쿼리는 지금까지처럼 앱에 닿는다: 한글·이모지·{@code +}(공백)·{@code %2B}·{@code %25}·{@code %26}·{@code %3D}·
     * {@code %7F}·빈 조각({@code &&}·끝의 {@code &})·제어 문자가 든 모르는 이름은 200, 값이 틀린 쿼리는 앱의 400 {@code VALIDATION_FAILED}
     * (이름만 보낸 불리언 — D-071, 이모지 정렬)이다. 이 요청들은 거부 로그를 남기지 않는다.
     */
    @Test
    void decodableQueriesStillReachTheApplication(CapturedOutput output) {
        RealHttpBrowser browser = RealHttpBrowser.sameSessionAs(port, member.browser());
        SoftAssertions softly = new SoftAssertions();
        int rejectedBefore = count(output, REJECTED);
        for (String query : List.of("q=%ED%95%9C%EA%B8%80", "q=%F0%9F%98%80", "q=a+b", "q=a%2Bb", "q=100%25",
                "q=a%26b%3Dc", "q=%7F", "size=1&&page=0&", "%0Aunknown=1", "%F0%9F%98%80=1")) {
            softly.assertThat(browser.get(PROJECTS + "?" + query).status()).as(query).isEqualTo(200);
        }
        RealHttpBrowser.Response nameOnly = browser.get(PROJECTS + "?archived");
        softly.assertThat(nameOnly.status()).as("이름만 보낸 불리언").isEqualTo(400);
        softly.assertThat(nameOnly.code()).isEqualTo("VALIDATION_FAILED");
        softly.assertThat(nameOnly.text()).contains("\"field\":\"archived\"");
        RealHttpBrowser.Response emojiSort = browser.get(MY_TASKS + "?sort=%F0%9F%98%80");
        softly.assertThat(emojiSort.code()).as("이모지 정렬 — 앱의 400").isEqualTo("VALIDATION_FAILED");
        softly.assertThat(count(output, REJECTED) - rejectedBefore).as("거부 로그 없음").isZero();
        softly.assertAll();
    }

    /**
     * 보안 체인 앞의 거부도 체인을 지난 응답과 같은 보안 헤더를 단다(캐시 금지·{@code nosniff}·프레임 금지·XSS 보호 끔 — Spring Security
     * 기본값, {@code Cross-Origin-Resource-Policy: same-origin} — P8-FIX-B5 ①): 로그인한 사용자의 앞단 400 ↔ 체인 안의 400
     * ({@code sort=bogus})·404, 비로그인의 앞단 400 ↔ 체인의 401.
     */
    @Test
    void theEarlyRejectionCarriesTheSameSecurityHeadersAsTheSecurityChain() {
        RealHttpBrowser browser = RealHttpBrowser.sameSessionAs(port, member.browser());
        RealHttpBrowser anonymous = RealHttpBrowser.anonymous(port);
        RealHttpBrowser.Response early = browser.get(MY_TASKS + "?x=%FF");
        RealHttpBrowser.Response chain = browser.get(MY_TASKS + "?sort=bogus");
        RealHttpBrowser.Response anonymousEarly = anonymous.get(MY_TASKS + "?x=%FF");
        RealHttpBrowser.Response anonymousChain = anonymous.get(MY_TASKS);
        RealHttpBrowser.Response notFound = browser.get("/api/v1/p8-fix-b5-no-such-resource");
        SoftAssertions softly = new SoftAssertions();
        softly.assertThat(early.code()).isEqualTo("MALFORMED_REQUEST");
        softly.assertThat(chain.code()).isEqualTo("VALIDATION_FAILED");
        softly.assertThat(anonymousEarly.code()).isEqualTo("MALFORMED_REQUEST");
        softly.assertThat(anonymousChain.code()).isEqualTo("AUTHENTICATION_REQUIRED");
        for (String header : SECURITY_HEADERS) {
            softly.assertThat(early.all(header)).as("로그인 — %s", header).isEqualTo(chain.all(header));
            softly.assertThat(anonymousEarly.all(header)).as("비로그인 — %s", header).isEqualTo(anonymousChain.all(header));
            softly.assertThat(early.all(header)).as("404 와 — %s", header).isEqualTo(notFound.all(header));
        }
        softly.assertThat(notFound.status()).isEqualTo(404);
        softly.assertThat(early.first("X-Content-Type-Options")).isEqualTo("nosniff");
        softly.assertThat(early.first("Cache-Control")).contains("no-store");
        softly.assertThat(early.first("Cross-Origin-Resource-Policy")).isEqualTo("same-origin");
        softly.assertThat(anonymousEarly.first("Cross-Origin-Resource-Policy")).isEqualTo("same-origin");
        softly.assertAll();
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────────

    private static void assertMalformed(SoftAssertions softly, String label, String path, int status, String body,
            Function<String, String> header) {
        softly.assertThat(status).as(label).isEqualTo(400);
        String contentType = header.apply("Content-Type");
        boolean problem = contentType != null && contentType.startsWith("application/problem+json");
        softly.assertThat(problem).as("%s — problem (%s)", label, contentType).isTrue();
        if (!problem) {
            return;
        }
        softly.assertThat(JsonPath.<String>read(body, "$.code")).as(label).isEqualTo("MALFORMED_REQUEST");
        softly.assertThat(JsonPath.<List<Object>>read(body, "$.fieldErrors")).as(label).isEmpty();
        softly.assertThat(JsonPath.<String>read(body, "$.instance")).as("%s — 쿼리를 뺀 경로", label).isEqualTo(path);
        softly.assertThat(JsonPath.<String>read(body, "$.traceId")).as(label).isEqualTo(header.apply("X-Trace-Id"));
        softly.assertThat(body).as("%s — 값·내부 정보 없음", label).doesNotContain("%").doesNotContain("Exception")
                .doesNotContainIgnoringCase("tomcat").doesNotContain("�");
        softly.assertThat(header.apply("X-Content-Type-Options")).as(label).isEqualTo("nosniff");
        softly.assertThat(header.apply("Cache-Control")).as(label).contains("no-store");
    }

    /** MockMvc 브라우저의 쿠키(세션·CSRF)를 원시 요청 헤더로 — {@code csrf} 면 {@code X-XSRF-TOKEN} 도. */
    private static Map<String, String> sessionOf(Client browser, boolean csrf) {
        String token = browser.csrfToken();
        Map<String, String> headers = new LinkedHashMap<>();
        StringJoiner cookies = new StringJoiner("; ");
        browser.cookies().forEach((name, value) -> cookies.add(name + "=" + value));
        headers.put("Cookie", cookies.toString());
        if (csrf) {
            headers.put(Client.CSRF_HEADER, token);
        }
        return headers;
    }

    private static Map<String, String> withJson(Map<String, String> headers) {
        Map<String, String> copy = new LinkedHashMap<>(headers);
        copy.put("Content-Type", "application/json");
        return copy;
    }

    /**
     * 원시 HTTP/1.0 요청 — 요청 줄을 바이트 그대로 보낸다(JDK {@code HttpClient} 는 {@code URI} 가 거부하는 깨진 이스케이프를 보내지 못한다).
     * HTTP/1.0 이라 응답 본문은 연결이 닫힐 때까지다(청크 인코딩 없음).
     */
    private RawResponse raw(String method, String target, Map<String, String> headers, byte[] body) {
        try (Socket socket = new Socket("127.0.0.1", port)) {
            socket.setSoTimeout(30_000);
            StringBuilder head = new StringBuilder(method).append(' ').append(target).append(" HTTP/1.0\r\n")
                    .append("Host: localhost:").append(port).append("\r\n");
            headers.forEach((name, value) -> head.append(name).append(": ").append(value).append("\r\n"));
            if (body != null) {
                head.append("Content-Length: ").append(body.length).append("\r\n");
            }
            head.append("\r\n");
            OutputStream out = socket.getOutputStream();
            out.write(head.toString().getBytes(StandardCharsets.US_ASCII));
            if (body != null) {
                out.write(body);
            }
            out.flush();
            return RawResponse.parse(socket.getInputStream().readAllBytes());
        } catch (IOException e) {
            throw new UncheckedIOException(method + " " + target, e);
        }
    }

    /** 원시 응답 — 헤더 이름은 소문자로(같은 이름은 첫 값). */
    record RawResponse(int status, Map<String, String> headers, String body) {

        static RawResponse parse(byte[] bytes) {
            String text = new String(bytes, StandardCharsets.UTF_8);
            int split = text.indexOf("\r\n\r\n");
            String head = split < 0 ? text : text.substring(0, split);
            String[] lines = head.split("\r\n");
            Map<String, String> headers = new LinkedHashMap<>();
            for (int i = 1; i < lines.length; i++) {
                int colon = lines[i].indexOf(':');
                if (colon > 0) {
                    headers.putIfAbsent(lines[i].substring(0, colon).trim().toLowerCase(Locale.ROOT),
                            lines[i].substring(colon + 1).trim());
                }
            }
            return new RawResponse(Integer.parseInt(lines[0].split(" ")[1]), headers,
                    split < 0 ? "" : text.substring(split + 4));
        }

        String header(String name) {
            return headers.get(name.toLowerCase(Locale.ROOT));
        }

        String code() {
            String type = header("Content-Type");
            return type != null && type.startsWith("application/problem+json") ? JsonPath.read(body, "$.code") : null;
        }
    }

    /** {@code COUNT(*)} 한 값 — 자리표시자는 {@code :value}. */
    private long rows(String sql, Object value) {
        return jdbc.sql(sql).param("value", value).query(Long.class).single();
    }

    private static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static int count(CapturedOutput output, String needle) {
        String all = output.getAll();
        int count = 0;
        for (int index = all.indexOf(needle); index >= 0; index = all.indexOf(needle, index + needle.length())) {
            count++;
        }
        return count;
    }
}
