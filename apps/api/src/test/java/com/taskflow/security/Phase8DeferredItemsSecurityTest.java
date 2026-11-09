package com.taskflow.security;

import static com.taskflow.support.api.ProjectWorld.createProject;
import static com.taskflow.support.api.ProjectWorld.createWorkspace;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.SqlStatementCounter;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.AttachmentApi;
import com.taskflow.support.api.AttachmentApi.Samples;
import com.taskflow.support.api.Client;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

/**
 * P8-T20 1단계 — Phase 3~7 이 Phase 8 로 미룬 항목 중 MockMvc 로 구조를 증명할 수 있는 것(security-review "Phase 8 — 1단계").
 *
 * <ul>
 *   <li><b>P3-S-02</b>(D-059·D-063 수용 — 응답 시간 존재 오라클): 경로에 프로젝트가 없는 읽기는 "있지만 읽을 수 없는" ID 에서 없는 ID 보다
 *       SQL 을 <b>더</b> 실행한다(소속 프로젝트 조회 → 접근 판정). 응답 시간은 기계에 달려 재지 않고 문장 수·순서로 구조를 고정한다 — 고치면
 *       (조인 1회) 단언을 "같다"로 뒤집는다. 경로에 프로젝트가 있는 읽기는 이미 같다(대조군).</li>
 *   <li><b>P8-S-03</b>(JSON 중복 키): 같은 키가 두 번 오면 400 {@code MALFORMED_REQUEST} 다(P8-T21 ③ 으로 고침 — 전에는 마지막 값이
 *       이겼다).</li>
 *   <li><b>P8-S-04</b>(P6-3 관찰 9 — {@code Cross-Origin-Resource-Policy}): API·첨부 미리보기·다운로드 응답이 {@code same-origin} 을 단다
 *       (P8-T21 ② 로 고침 — 전에는 없었다). 같은 응답의 {@code nosniff} 도 그대로다(대조).</li>
 * </ul>
 * 결함 재현은 <b>현재 동작을 단언한 녹색</b>이다(Phase 5~7 관례 — 이름에 ID). 고치는 카드가 단언을 뒤집는다. 같은 단계에서 찾은
 * P8-S-01(JSON 요청 본문 상한 없음 — HIGH)의 회귀 테스트는 수정 카드 P8-FIX-B3 가 가진다(여기에 두지 않는다).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class Phase8DeferredItemsSecurityTest extends IntegrationTest {

    private static final String CORP = "Cross-Origin-Resource-Policy";

    @Autowired
    MockMvc mockMvc;

    private TestApi api;
    private RegisteredUser user;
    private RegisteredUser outsider;
    private String project;
    private String outsiderProject;
    private String outsiderTask;
    private String outsiderAttachment;
    private String ownAttachment;

    @BeforeAll
    void createWorld() {
        api = new TestApi(mockMvc);
        user = api.register("p8t20-user");
        outsider = api.register("p8t20-outsider");
        String workspace = createWorkspace(user, "p8t20 W1");
        project = createProject(user, workspace, "p8t20 P1");
        String otherWorkspace = createWorkspace(outsider, "p8t20 W2");
        outsiderProject = createProject(outsider, otherWorkspace, "secret-p8t20 외부");
        outsiderTask = TaskApi.createTask(outsider, outsiderProject, "secret-p8t20 외부 Task");
        outsiderAttachment = AttachmentApi.uploadToTask(outsider, outsiderTask, "secret-p8t20.png", Samples.png());
        String ownTask = TaskApi.createTask(user, project, "p8t20 내 Task");
        ownAttachment = AttachmentApi.uploadToTask(user, ownTask, "p8t20.png", Samples.png());
    }

    // ── P3-S-02: 응답 시간 존재 오라클의 구조 ──────────────────────────────────────────────

    /**
     * P3-S-02(D-059 수용, 현재 동작) — 다른 워크스페이스의 실재 Task·첨부 ID 로 읽으면 404 본문은 무작위 ID 와 같지만, 앱이 실행하는 SQL
     * 은 무작위 ID 의 문장 <b>뒤에</b> 문장이 더 붙는다(Task → 프로젝트 ID 를 찾은 뒤 접근 판정). 대조군: 경로에 프로젝트가 있는
     * {@code getProject} 는 같은 문장이다. 수는 출력에 남긴다(security-review Phase 8 절의 근거).
     */
    @Test
    void p3s02ExistingButUnreadableIdsRunMoreSqlThanUnknownIdsOnPathsWithoutAProject() {
        Client client = user.browser();
        String random = UUID.randomUUID().toString();
        Map<String, String> prefixes = new LinkedHashMap<>();
        prefixes.put("/api/v1/tasks/%s", outsiderTask);
        prefixes.put("/api/v1/tasks/%s/comments", outsiderTask);
        prefixes.put("/api/v1/tasks/%s/attachments", outsiderTask);
        prefixes.put("/api/v1/tasks/%s/activities", outsiderTask);
        prefixes.put("/api/v1/attachments/%s/preview", outsiderAttachment);
        SoftAssertions softly = new SoftAssertions();
        for (Map.Entry<String, String> entry : prefixes.entrySet()) {
            String template = entry.getKey();
            List<String> unknown = appStatements(client, template.formatted(random));
            List<String> existing = appStatements(client, template.formatted(entry.getValue()));
            System.out.printf("P3-S-02 %s — 없는 ID %d문장, 있지만 읽을 수 없는 ID %d문장%n", template, unknown.size(),
                    existing.size());
            softly.assertThat(unknown).as("%s — 측정이 둔하지 않다", template).isNotEmpty();
            softly.assertThat(existing.size()).as("%s — 실재 ID 는 문장이 더 많다(P3-S-02 현재 동작)", template)
                    .isGreaterThan(unknown.size());
            softly.assertThat(existing.subList(0, Math.min(unknown.size(), existing.size())))
                    .as("%s — 앞부분(소속 조회)은 같은 문장", template).isEqualTo(unknown);
        }
        List<String> unknownProject = appStatements(client, "/api/v1/projects/" + random);
        List<String> existingProject = appStatements(client, "/api/v1/projects/" + outsiderProject);
        System.out.printf("P3-S-02 대조 /api/v1/projects/%%s — 없는 ID %d문장, 읽을 수 없는 ID %d문장%n",
                unknownProject.size(), existingProject.size());
        softly.assertThat(existingProject).as("대조군 — 경로에 프로젝트가 있으면 같은 SQL").isEqualTo(unknownProject);
        softly.assertAll();
    }

    /** 두 번째 요청의 앱 문장(세션 저장소 문장 제외) — 첫 요청은 캐시·지연 초기화를 데운다. 둘 다 404 여야 한다. */
    private static List<String> appStatements(Client client, String path) {
        assertThat(client.get(path).status()).as(path).isEqualTo(404);
        SqlStatementCounter.Measured<ApiResponse> measured = measure(() -> client.get(path));
        assertThat(measured.result().status()).as(path).isEqualTo(404);
        return measured.statements().stream().filter(sql -> !sql.contains("SPRING_SESSION")).toList();
    }

    // ── P8-S-03: JSON 중복 키 ──────────────────────────────────────────────────────────

    /**
     * P8-S-03(P6-9.4 #2 — P8-T21 ③ 으로 고침) — 요청 본문의 같은 키는 400 {@code MALFORMED_REQUEST} 다(전에는 마지막 값이 이겼다). 앞단에
     * JSON 을 해석하는 계층(감사·WAF)을 두어도 해석기 차이로 판정을 우회할 본문이 들어오지 않는다.
     */
    @Test
    void p8s03DuplicateJsonKeysAreRejectedAsMalformedRequests() {
        ApiResponse created = user.browser().post(TaskApi.tasksPath(project),
                "{\"title\":\"p8t20-first\",\"title\":\"p8t20-second\"}");
        assertThat(created.status()).isEqualTo(400);
        assertThat(created.code()).isEqualTo("MALFORMED_REQUEST");
    }

    // ── P8-S-04: Cross-Origin-Resource-Policy ────────────────────────────────────────

    /**
     * P8-S-04(P6-3 관찰 9 — P8-T21 ② 로 고침) — API JSON·첨부 미리보기·다운로드 응답이 {@code Cross-Origin-Resource-Policy: same-origin}
     * 을 단다 — 같은 사이트(형제 서브도메인)도 응답을 하위 리소스로 끌어 쓰지 못한다(전에는 없었고 {@code SameSite=Lax} 만 교차 사이트를
     * 막았다). 같은 응답의 {@code nosniff} 도 그대로다(대조 — 헤더를 읽는 방식이 맞다).
     */
    @Test
    void p8s04ApiAndAttachmentResponsesAreSameOriginResources() {
        Client client = user.browser();
        ApiResponse me = client.get("/api/v1/auth/me");
        AttachmentApi.Binary preview = AttachmentApi.preview(client, ownAttachment);
        AttachmentApi.Binary download = AttachmentApi.download(client, ownAttachment);
        SoftAssertions softly = new SoftAssertions();
        softly.assertThat(me.status()).isEqualTo(200);
        softly.assertThat(preview.status()).isEqualTo(200);
        softly.assertThat(download.status()).isEqualTo(200);
        softly.assertThat(me.header(CORP)).as("/auth/me").isEqualTo("same-origin");
        softly.assertThat(preview.raw().getHeaders(CORP)).as("미리보기").containsExactly("same-origin");
        softly.assertThat(download.raw().getHeaders(CORP)).as("다운로드").containsExactly("same-origin");
        softly.assertThat(me.header("X-Content-Type-Options")).as("대조").isEqualTo("nosniff");
        softly.assertThat(preview.raw().getHeader("X-Content-Type-Options")).as("대조").isEqualTo("nosniff");
        softly.assertAll();
    }

    private static <T> SqlStatementCounter.Measured<T> measure(SqlStatementCounter.ThrowingSupplier<T> action) {
        try {
            return SqlStatementCounter.measure(action);
        } catch (Exception e) {
            throw e instanceof RuntimeException runtime ? runtime : new IllegalStateException(e);
        }
    }
}
