package com.taskflow.security;

import static com.taskflow.security.RealHttpBrowser.closing;
import static com.taskflow.security.RealHttpBrowser.concat;
import static com.taskflow.support.api.DashboardApi.MY_TASKS;
import static com.taskflow.support.api.DashboardApi.OVERDUE;
import static com.taskflow.support.api.DashboardApi.OVERVIEW;
import static com.taskflow.support.api.DashboardApi.projectDashboardPath;
import static com.taskflow.support.api.ProjectWorld.addProjectMember;
import static com.taskflow.support.api.ProjectWorld.addWorkspaceMember;
import static com.taskflow.support.api.ProjectWorld.createProject;
import static com.taskflow.support.api.ProjectWorld.createWorkspace;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.AttachmentApi;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.support.web.TestSupportController;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
 * P7-T05 — 실제 HTTP(무작위 포트의 내장 Tomcat)로만 보이는 쿼리·multipart 디코딩 면(Phase 6 인계 — 짝 없는 서로게이트의 쿼리 문자열·
 * multipart 파일명·파트 경로, P6-S-06 의 남은 UNVERIFIED). MockMvc 는 쿼리를 서블릿 컨테이너처럼 디코딩하지 않으므로 이 판정은 실제
 * 컨테이너에서만 한다(테스트 전략 E-10). 컨텍스트는 다른 실제 HTTP 보안 테스트와 같은 구성(RANDOM_PORT + test-support 프로필)이라
 * 공유되고, 로그인은 MockMvc 세션을 옮겨 쓴다({@link RealHttpBrowser} — 127.0.0.1 레이트 리밋을 쓰지 않는다).
 *
 * <p><b>P7-S-01 재현은 현재 동작을 단언한 녹색</b>이다(고치는 작업자가 뒤집는다): 잘못된 UTF-8 퍼센트 인코딩(짝 없는 서로게이트의 CESU 꼴
 * {@code %ED%A0%80} 포함)이 쿼리 어디에든(값·이름) 있으면 Tomcat 11 이 파라미터를 처음 읽을 때 {@code InvalidParameterException} 을 던지고
 * 앱이 그것을 처리하지 못해 <b>500</b> 이 되며, ERROR 로그에 스택과 함께 <b>손상된 값</b>이 남는다(값의 CR/LF 로 로그 줄을 위조할 수 있다).
 * 비로그인도 닿는다({@code /actuator/health}, CSRF 토큰을 받은 로그인·가입).
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ActiveProfiles(TestSupportController.PROFILE)
@ExtendWith(OutputCaptureExtension.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class Phase7QueryDecodingHttpSecurityTest extends IntegrationTest {

    private static final String PROJECTS = "/api/v1/projects";
    private static final String UNHANDLED = "Unhandled exception on ";

    @LocalServerPort
    int port;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private TestApi api;
    private RegisteredUser lead;
    private RegisteredUser member;
    private String project;
    private String hiddenProject;
    private String task;

    @BeforeAll
    void createWorld() {
        api = new TestApi(mockMvc);
        lead = api.register("p7dec-lead");
        member = api.register("p7dec-member");
        String workspace = createWorkspace(lead, "p7dec W");
        addWorkspaceMember(lead, workspace, member, "MEMBER");
        project = createProject(lead, workspace, "p7dec P");
        addProjectMember(lead, project, member, "MEMBER");
        hiddenProject = createProject(lead, workspace, "secret-p7dec 비구성원");
        task = TaskApi.createTask(lead, project, "p7dec 첨부 대상");
    }

    // ── P7-S-01 — 쿼리 디코딩 실패 ─────────────────────────────────────────────────────────

    /**
     * <b>P7-S-01 재현(현재 동작 — 고치면 400 으로 뒤집는다)</b>: 로그인한 사용자의 대시보드·목록 요청에서 쿼리 값·이름의 잘못된 UTF-8
     * ({@code %ED%A0%80} — 짝 없는 서로게이트 U+D800 의 CESU 꼴, {@code %ED%B0%80}, {@code %FF}, {@code %C0%AF}(초과 길이), {@code %E2%82}
     * (끊김), {@code %D8%00})은 500 {@code INTERNAL_ERROR} 이고, 요청마다 ERROR 로그 "Unhandled exception on …" 한 건 + Tomcat
     * {@code InvalidParameterException} 스택(값 포함)이 남는다. 응답 본문은 고정 문장뿐이다(내부 정보 없음). 쓰기 요청은 아무것도 만들지
     * 않는다(인자 해석에서 실패). 대조: 올바른 UTF-8(이모지)은 평소처럼 400·200.
     */
    @Test
    void p7s01MalformedPercentEncodingAnywhereInTheQueryAnswers500AndLogsTheValue(CapturedOutput output) {
        RealHttpBrowser browser = RealHttpBrowser.sameSessionAs(port, member.browser());
        SoftAssertions softly = new SoftAssertions();
        List<String> targets = List.of(MY_TASKS + "?sort=%ED%A0%80", MY_TASKS + "?statusCategory=%ED%B0%80",
                OVERVIEW + "?workspaceId=%FF", OVERDUE + "?assigneeId=%C0%AF", MY_TASKS + "?dueBefore=%E2%82",
                OVERVIEW + "?%ED%A0%80=1", PROJECTS + "?q=a%D8%00b", TaskApi.tasksPath(project) + "?q=%ED%A0%80",
                projectDashboardPath(project) + "?x=%FF");
        int unhandledBefore = count(output, UNHANDLED);
        for (String target : targets) {
            RealHttpBrowser.Response response = browser.get(target);
            softly.assertThat(response.status()).as("%s — 지금은 500", target).isEqualTo(500);
            softly.assertThat(response.code()).as(target).isEqualTo("INTERNAL_ERROR");
            assertFixedProblem(softly, target, response);
        }
        softly.assertThat(count(output, UNHANDLED) - unhandledBefore).as("요청마다 ERROR 한 건").isEqualTo(targets.size());
        softly.assertThat(output.getAll()).as("Tomcat 의 디코딩 실패가 그대로 로그에(값 포함)")
                .contains("InvalidParameterException: Character decoding failed. Parameter [sort] with value");

        long workspacesBefore = workspaces(member.id());
        RealHttpBrowser.Response write = browser.send("POST", "/api/v1/workspaces?x=%FF",
                Map.of("Content-Type", "application/json"),
                "{\"name\":\"p7dec 만들어지면 안 됨\"}".getBytes(StandardCharsets.UTF_8), true);
        softly.assertThat(write.status()).as("쓰기 + 디코딩 실패 — 지금은 500").isEqualTo(500);
        softly.assertThat(workspaces(member.id())).as("쓰기는 일어나지 않는다").isEqualTo(workspacesBefore);

        softly.assertThat(browser.get(MY_TASKS + "?sort=%F0%9F%98%80").status()).as("대조 — 올바른 UTF-8 은 400")
                .isEqualTo(400);
        softly.assertThat(browser.get(OVERVIEW + "?%F0%9F%98%80=1").status()).as("대조 — 모르는 이름은 무시").isEqualTo(200);
        softly.assertAll();
    }

    /**
     * <b>P7-S-01 재현 — 비로그인 도달과 로그 위조(현재 동작)</b>: 공개 경로 {@code GET /actuator/health} 와, 누구나 받는 CSRF 토큰을 붙인
     * {@code POST /api/v1/auth/login}·{@code /auth/register} 에 {@code ?x=%FF} 를 붙이면 500 + ERROR 로그(스택 포함 — 요청 하나에 로그 수십
     * 줄)다. 값에 {@code %0A} 를 넣으면 공격자가 고른 글자가 <b>새 로그 줄의 처음부터</b> 찍힌다(CWE-117 — 위조한 줄이 진짜 로그처럼 보인다).
     * 처리기({@code GlobalExceptionHandler.handleUnexpected})는 "쿼리 문자열에는 토큰이 실릴 수 있어 경로만 남긴다"고 의도했지만 예외
     * 메시지가 값을 싣는다. 대조: 보호된 GET 은 인증(401)이, CSRF 토큰 없는 POST 는 CSRF(403)가 먼저라 파라미터를 읽지 않는다.
     */
    @Test
    void p7s01AnonymousRequestsReachTheSame500AndCanForgeLogLines(CapturedOutput output) {
        RealHttpBrowser anonymous = RealHttpBrowser.anonymous(port);
        SoftAssertions softly = new SoftAssertions();
        int unhandledBefore = count(output, UNHANDLED);
        RealHttpBrowser.Response health = anonymous.get("/actuator/health?x=%FF");
        softly.assertThat(health.status()).as("익명 health — 지금은 500").isEqualTo(500);
        assertFixedProblem(softly, "health", health);
        byte[] login = "{\"email\":\"p7dec-nobody@example.com\",\"password\":\"Passw0rd!nobody\"}"
                .getBytes(StandardCharsets.UTF_8);
        RealHttpBrowser.Response loginResponse = anonymous.send("POST", "/api/v1/auth/login?x=%FF",
                Map.of("Content-Type", "application/json"), login, true);
        softly.assertThat(loginResponse.status()).as("익명 로그인(CSRF 토큰 있음) — 지금은 500").isEqualTo(500);
        softly.assertThat(count(output, UNHANDLED) - unhandledBefore).as("익명 요청도 ERROR 를 남긴다").isEqualTo(2);

        softly.assertThat(anonymous.get(OVERVIEW + "?workspaceId=%FF").status()).as("대조 — 보호된 GET 은 401 이 먼저")
                .isEqualTo(401);
        softly.assertThat(anonymous.send("POST", "/api/v1/auth/login?x=%FF", Map.of("Content-Type", "application/json"),
                login, false).status()).as("대조 — CSRF 토큰 없는 POST 는 403 이 먼저").isEqualTo(403);

        String forged = "P7S01-FORGED " + UUID.randomUUID().toString().substring(0, 8);
        anonymous.get("/actuator/health?x=%FF%0A2026-01-01T00:00:00.000%2B09:00%20%20INFO%201%20---%20%5Btaskflow-api%5D%20"
                + forged.replace(" ", "%20"));
        List<String> forgedLines = new ArrayList<>();
        for (String line : output.getAll().split("\n")) {
            if (line.contains(forged)) {
                forgedLines.add(line);
            }
        }
        softly.assertThat(forgedLines).as("위조한 글자가 새 로그 줄의 처음부터 — 지금 동작").isNotEmpty()
                .allMatch(line -> line.startsWith("2026-01-01T00:00:00.000+09:00  INFO 1 --- [taskflow-api] " + forged));
        softly.assertAll();
    }

    // ── multipart 파일명·파트 (Phase 6 인계) ─────────────────────────────────────────────────

    /**
     * 짝 없는 서로게이트를 실은 multipart 파일명은 어떤 표기로 와도 <b>짝 없는 서로게이트로 저장되지 않는다</b>: RFC 5987 {@code filename*} 의
     * CESU 바이트·따옴표 안의 원시 바이트·RFC 2047 인코딩 단어(UTF-8 B·Q, UTF-16, UTF-16BE)는 디코더가 U+FFFD 로 바꾸고, CESU-8 인코딩
     * 단어는 앱 안에 진짜 짝 없는 서로게이트를 만들지만 파일명 정규화({@code AttachmentFileNames} — Cs 제거)가 지운다. 201 이면 응답의
     * {@code fileName} = DB 의 {@code file_name} = 다운로드 {@code Content-Disposition} 을 디코드한 이름이고 그 안에 서로게이트·{@code ?} 가
     * 없다(검증한 값 = 저장한 값 — P6-S-06 의 파일명 판). 해석할 수 없는 표기({@code filename*=UTF-16''…})는 400. 텍스트 파트의 깨진 값·이름은
     * 무시되고(201), 이름이 깨진 파일 파트는 400 {@code UNKNOWN_FIELD} 다. 어느 경우도 500·ERROR 로그가 없다.
     */
    @Test
    void surrogateBytesInMultipartFileNamesAndPartsNeverReachStorageAsLoneSurrogates(CapturedOutput output) {
        RealHttpBrowser browser = RealHttpBrowser.sameSessionAs(port, member.browser());
        String path = AttachmentApi.taskAttachmentsPath(task);
        byte[] content = "p7dec".getBytes(StandardCharsets.UTF_8);
        Map<String, byte[]> dispositions = new LinkedHashMap<>();
        dispositions.put("filename* CESU", ascii("name=\"file\"; filename*=UTF-8''a%ED%A0%80b.txt"));
        dispositions.put("filename* CESU 쌍", ascii("name=\"file\"; filename*=UTF-8''a%ED%A0%BD%ED%B8%80b.txt"));
        dispositions.put("원시 CESU", concat(ascii("name=\"file\"; filename=\"a"), bytes(0xED, 0xA0, 0x80), ascii("b.txt\"")));
        dispositions.put("RFC 2047 UTF-8 B", ascii("name=\"file\"; filename=\"=?UTF-8?B?" + base64(concat(ascii("a"),
                bytes(0xED, 0xA0, 0x80), ascii("b.txt"))) + "?=\""));
        dispositions.put("RFC 2047 UTF-8 Q", ascii("name=\"file\"; filename=\"=?UTF-8?Q?a=ED=A0=80b.txt?=\""));
        // 짝이 깨진 단위는 다음 단위를 함께 삼킨다(U+FFFD 하나) — 확장자가 남게 희생 글자 b 를 둔다(탐색에서 확인)
        dispositions.put("RFC 2047 UTF-16BE", ascii("name=\"file\"; filename=\"=?UTF-16BE?B?" + base64(bytes(0x00, 'a',
                0xD8, 0x00, 0x00, 'b', 0x00, '.', 0x00, 't', 0x00, 'x', 0x00, 't')) + "?=\""));
        dispositions.put("RFC 2047 UTF-16", ascii("name=\"file\"; filename=\"=?UTF-16?B?" + base64(bytes(0xFE, 0xFF,
                0x00, 'a', 0xD8, 0x00, 0x00, 'b', 0x00, '.', 0x00, 't', 0x00, 'x', 0x00, 't')) + "?=\""));
        dispositions.put("RFC 2047 CESU-8", ascii("name=\"file\"; filename=\"=?CESU-8?B?" + base64(concat(ascii("a"),
                bytes(0xED, 0xA0, 0x80), ascii("b.txt"))) + "?=\""));
        int unhandledBefore = count(output, UNHANDLED);
        SoftAssertions softly = new SoftAssertions();
        for (Map.Entry<String, byte[]> entry : dispositions.entrySet()) {
            RealHttpBrowser.Response response = browser.postMultipart(path, head(entry.getValue()), content, closing());
            softly.assertThat(response.status()).as("%s — %s", entry.getKey(), response.abbreviated()).isEqualTo(201);
            if (response.status() != 201) {
                continue;
            }
            String id = response.json("$.id");
            String name = response.json("$.fileName");
            String stored = jdbc.sql("SELECT file_name FROM attachments WHERE id = :id").param("id", UUID.fromString(id))
                    .query(String.class).single();
            softly.assertThat(stored).as("%s — 저장한 이름 = 응답한 이름", entry.getKey()).isEqualTo(name);
            softly.assertThat(name.chars().noneMatch(c -> Character.isSurrogate((char) c))).as("%s — 서로게이트 없음: %s",
                    entry.getKey(),
                    name).isTrue();
            softly.assertThat(name).as(entry.getKey()).doesNotContain("?");
            String disposition = browser.get(AttachmentApi.downloadPath(id)).first("Content-Disposition");
            softly.assertThat(disposition).as(entry.getKey()).startsWith("attachment; filename*=UTF-8''");
            if (disposition != null && disposition.startsWith("attachment; filename*=UTF-8''")) {
                softly.assertThat(URLDecoder.decode(disposition.substring("attachment; filename*=UTF-8''".length()),
                        StandardCharsets.UTF_8)).as("%s — 다운로드 이름 = 저장한 이름", entry.getKey()).isEqualTo(stored);
            }
        }
        RealHttpBrowser.Response cesuWord = browser.postMultipart(path, head(dispositions.get("RFC 2047 CESU-8")), content,
                closing());
        softly.assertThat(cesuWord.status() == 201 ? cesuWord.<String>json("$.fileName") : null)
                .as("CESU-8 인코딩 단어 — 앱 안의 짝 없는 서로게이트를 정규화가 지운다").isEqualTo("ab.txt");

        RealHttpBrowser.Response utf16 = browser.postMultipart(path,
                head(ascii("name=\"file\"; filename*=UTF-16''%D8%00.txt")), content, closing());
        softly.assertThat(utf16.code()).as("filename*=UTF-16 — 해석 불가 400").isEqualTo("MALFORMED_REQUEST");

        byte[] okHead = head(ascii("name=\"file\"; filename=\"ok.txt\""));
        RealHttpBrowser.Response textValue = browser.postMultipart(path, okHead, content, ascii("\r\n--"
                + RealHttpBrowser.BOUNDARY + "\r\nContent-Disposition: form-data; name=\"note\"\r\n\r\na"),
                bytes(0xED, 0xA0, 0x80), closing());
        softly.assertThat(textValue.status()).as("텍스트 파트의 깨진 값 — 무시").isEqualTo(201);
        RealHttpBrowser.Response textName = browser.postMultipart(path, okHead, content, concat(ascii("\r\n--"
                + RealHttpBrowser.BOUNDARY + "\r\nContent-Disposition: form-data; name=\"n"), bytes(0xED, 0xA0, 0x80),
                ascii("\"\r\n\r\nv")), closing());
        softly.assertThat(textName.status()).as("텍스트 파트의 깨진 이름 — 무시").isEqualTo(201);
        RealHttpBrowser.Response fileName = browser.postMultipart(path, okHead, content, concat(ascii("\r\n--"
                + RealHttpBrowser.BOUNDARY + "\r\nContent-Disposition: form-data; name=\"f"), bytes(0xED, 0xA0, 0x80),
                ascii("\"; filename=\"x.txt\"\r\nContent-Type: text/plain\r\n\r\nzz")), closing());
        softly.assertThat(fileName.code()).as("이름이 깨진 파일 파트 — 400 UNKNOWN_FIELD").isEqualTo("VALIDATION_FAILED");
        softly.assertThat(count(output, UNHANDLED) - unhandledBefore).as("multipart 경로에는 처리되지 않은 예외가 없다")
                .isZero();
        softly.assertAll();
    }

    // ── 경로·HEAD·반복 상한 ─────────────────────────────────────────────────────────────────

    /**
     * 경로 세그먼트의 잘못된 UTF-8 은 앱 전에 컨테이너가 400 으로 막는다(problem 형식이 아님 — Phase 6 관찰 3 과 같다, 서버 버전·스택 없음).
     * {@code HEAD} 는 읽을 수 없는 프로젝트의 대시보드에 무작위 UUID 와 같은 상태·{@code Content-Length} 이고 본문이 없다. 반복 파라미터는
     * 51개면 앱의 400 {@code TOO_LONG}, 요청 줄이 헤더 상한(8 KB)을 넘으면 컨테이너 400 — 어느 쪽도 500·느린 처리가 없다.
     */
    @Test
    void pathsHeadAndRepetitionAreBoundedBeforeTheApplicationDoesAnyWork(CapturedOutput output) {
        RealHttpBrowser browser = RealHttpBrowser.sameSessionAs(port, member.browser());
        SoftAssertions softly = new SoftAssertions();
        for (String segment : List.of("%ED%A0%80", "%FF", "%C0%AF")) {
            RealHttpBrowser.Response response = browser.get("/api/v1/dashboard/projects/" + segment);
            softly.assertThat(response.status()).as("경로 %s", segment).isEqualTo(400);
            softly.assertThat(response.text()).as("경로 %s — 서버 정보·스택 없음", segment).doesNotContainIgnoringCase("tomcat")
                    .doesNotContain("Exception").doesNotContain("at org.");
        }
        RealHttpBrowser.Response hidden = browser.head(projectDashboardPath(hiddenProject));
        RealHttpBrowser.Response random = browser.head(projectDashboardPath(UUID.randomUUID().toString()));
        RealHttpBrowser.Response readable = browser.head(projectDashboardPath(project));
        softly.assertThat(hidden.status()).isEqualTo(404);
        softly.assertThat(random.status()).isEqualTo(404);
        softly.assertThat(hidden.first("Content-Length")).as("HEAD — 읽을 수 없음 = 없음의 길이")
                .isEqualTo(random.first("Content-Length"));
        softly.assertThat(hidden.body()).as("HEAD 본문 없음").isEmpty();
        softly.assertThat(readable.status()).isEqualTo(200);
        softly.assertThat(readable.body()).isEmpty();

        StringBuilder fiftyOne = new StringBuilder(OVERDUE + "?size=1");
        for (int i = 0; i < 51; i++) {
            fiftyOne.append("&assigneeId=").append(UUID.randomUUID());
        }
        RealHttpBrowser.Response tooMany = browser.get(fiftyOne.toString());
        softly.assertThat(tooMany.status()).as("담당자 51개 — 앱 400").isEqualTo(400);
        softly.assertThat(tooMany.text()).as("TOO_LONG").contains("TOO_LONG");
        StringBuilder flood = new StringBuilder(OVERDUE + "?size=1");
        for (int i = 0; i < 300; i++) {
            flood.append("&assigneeId=").append(UUID.randomUUID());
        }
        int unhandledBefore = count(output, UNHANDLED);
        long start = System.nanoTime();
        RealHttpBrowser.Response flooded = browser.get(flood.toString());
        long millis = (System.nanoTime() - start) / 1_000_000;
        softly.assertThat(flooded.status()).as("요청 줄 약 11 KB — 컨테이너 400 (%d ms)", millis).isEqualTo(400);
        softly.assertThat(count(output, UNHANDLED) - unhandledBefore).as("반복 상한 초과는 ERROR 가 아니다").isZero();
        softly.assertAll();
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────────

    /** 500 problem 은 고정 문장과 traceId 뿐 — 예외 이름·Tomcat·값이 없다. */
    private static void assertFixedProblem(SoftAssertions softly, String label, RealHttpBrowser.Response response) {
        softly.assertThat(response.isProblem()).as("%s — problem 형식", label).isTrue();
        softly.assertThat(response.text()).as("%s — 내부 정보 없음", label).doesNotContain("Exception")
                .doesNotContainIgnoringCase("tomcat").doesNotContain("Character decoding").doesNotContain("�");
    }

    private long workspaces(UUID userId) {
        return jdbc.sql("SELECT COUNT(*) FROM workspace_members WHERE user_id = :u").param("u", userId)
                .query(Long.class).single();
    }

    private static int count(CapturedOutput output, String needle) {
        String all = output.getAll();
        int count = 0;
        for (int index = all.indexOf(needle); index >= 0; index = all.indexOf(needle, index + needle.length())) {
            count++;
        }
        return count;
    }

    private static byte[] head(byte[] dispositionTail) {
        return concat(ascii("--" + RealHttpBrowser.BOUNDARY + "\r\nContent-Disposition: form-data; "), dispositionTail,
                ascii("\r\nContent-Type: text/plain\r\n\r\n"));
    }

    private static byte[] ascii(String text) {
        return text.getBytes(StandardCharsets.US_ASCII);
    }

    private static byte[] bytes(int... values) {
        byte[] out = new byte[values.length];
        for (int i = 0; i < values.length; i++) {
            out[i] = (byte) values[i];
        }
        return out;
    }

    private static String base64(byte[] value) {
        return Base64.getEncoder().encodeToString(value);
    }
}
