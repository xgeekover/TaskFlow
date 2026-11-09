package com.taskflow.security;

import static com.taskflow.support.api.ProjectWorld.createProject;
import static com.taskflow.support.api.ProjectWorld.createWorkspace;
import static org.assertj.core.api.Assertions.assertThat;

import com.sun.management.ThreadMXBean;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.CustomFieldApi;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.support.api.WorkflowApi;
import com.taskflow.support.web.TestSupportController;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;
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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.core.JsonParser;
import tools.jackson.core.StreamReadConstraints;
import tools.jackson.databind.json.JsonMapper;

/**
 * <b>P8-S-01 회귀</b>(P8-FIX-B3, HIGH — P8-T20 1단계): JSON 요청 본문에 읽기 상한이 없어 <b>비로그인</b> 요청 하나가 본문 전체를 문자열로
 * 만든 뒤에야 Bean Validation 이 길이를 거부했다 — 8 MiB 이메일 본문 하나가 요청 스레드에 160 MB(19.1배)를 할당했고, 16 MiB 본문 8개
 * 동시 요청이 512 MiB 힙에서 {@code OutOfMemoryError}(운영 이미지는 {@code -XX:+ExitOnOutOfMemoryError} → API 종료)를 냈다. 이제
 * {@code JsonInputConfiguration} 의 JSON 팩토리 읽기 제약(문서 바이트·문자열 문자·중첩 깊이·토큰 수)이 상한에서 읽기를 멈추고, 계약에 이미
 * 있는 400 {@code MALFORMED_REQUEST} 로 답한다(로그에 값·스택 없음).
 *
 * <p>실제 HTTP(무작위 포트의 내장 Tomcat)로 보낸다 — Spring MVC 의 변환기가 쓰는 JsonMapper 에 제약이 걸렸는지는 따로 만든 매퍼가 아니라
 * 실제 요청으로만 증명된다. 요청 스레드 할당은 Tomcat 요청 스레드({@code -exec-})들의 누적 할당 바이트 차이(응답 뒤 남은 본문 버리기까지
 * 끝난 뒤)다. 상한을 넘는 본문은 Tomcat 이 남은 본문을 다 버리고 연결을 유지하도록 상한 + 2 MiB({@code maxSwallowSize} 기본값) 안쪽으로
 * 만든다.
 *
 * <p>상한 값은 이 테스트가 따로 적는다(고치기 전 기준에서도 컴파일되어 빨강을 기록할 수 있게) — 근거는 {@code JsonInputConfiguration}.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ActiveProfiles(TestSupportController.PROFILE)
@ExtendWith(OutputCaptureExtension.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class JsonBodyReadLimitsHttpSecurityTest extends IntegrationTest {

    static final int MAX_DOCUMENT_BYTES = 2 * 1024 * 1024;
    static final int MAX_STRING_CHARS = 64 * 1024;
    static final int MAX_NESTING_DEPTH = 32;
    /** 토큰 수 상한(P8-T21 ⑦ — 100,000 → 20,000, 근거는 {@code JsonInputConfiguration}). */
    static final int MAX_TOKENS = 20_000;
    /**
     * 상한을 넘는 본문 하나가 (작은 깨진 본문보다) 요청 스레드에 더 할당해도 되는 양 — 문자열 상한 × 32 = 2 MiB. 고치기 전에는 1.5 MiB
     * 문자열 하나가 수십 MB 를 할당했다(P8-T20 실측 19.1배).
     */
    static final long ALLOCATION_ALLOWANCE = 32L * MAX_STRING_CHARS;
    /**
     * (a) 문서 바이트 상한 초과에만 쓰는 더 좁은 허용량 512 KiB(P8-T21 ⑧ — FIX-B3 리뷰 R2). 상한 뒤의 값은 읽히면 1 MiB 넘게 할당한다(로그인 후
     * 쓰기 — JSON 트리로 받는 값에 32,000자 문자열 32개), 상한에서 멈추면 공백만 지나가 약 0.1 MB 다(FIX-B3 실측 108 KB). 그래서 이 허용량은
     * 고친 동작만 지나가고 상한을 빼면 빨강이다 — {@link #ALLOCATION_ALLOWANCE}(2 MiB)는 고치기 전에도 (a) 를 지나갔다.
     */
    static final long DOCUMENT_ALLOCATION_ALLOWANCE = 512L * 1024;
    /** 읽기 상한이 없는 매퍼(Jackson 기본값) — 본문의 토큰 수를 센다. */
    private static final JsonMapper UNLIMITED = JsonMapper.builder().build();
    /** 공격 본문의 문자열 값 — 응답·로그에 나오면 값이 샌 것이다. */
    private static final String CANARY = "p8b3canary";
    private static final Pattern REQUEST_THREAD_WARN_OR_ERROR = Pattern.compile("(?m)^.*\\s(WARN|ERROR)\\s.*-exec-.*$");
    private static final Pattern STACK_LINE = Pattern.compile("(?m)^\\s+at [a-zA-Z_$][\\w$.]*\\(");

    @LocalServerPort
    int port;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JsonMapper jsonMapper;

    private RegisteredUser lead;
    private String project;
    private String task;
    private final List<String> textFields = new ArrayList<>();

    /** 공격 대상 하나 — {@code prefix} 는 다른 필드(유효), {@code field} 는 공격 값을 싣는 필드. */
    private record Target(String label, String method, String path, String prefix, String field, boolean signedIn) {
    }

    @BeforeAll
    void createWorld() {
        TestApi api = new TestApi(mockMvc);
        lead = api.register("p8b3-lead");
        String workspace = createWorkspace(lead, "p8b3 W");
        project = createProject(lead, workspace, "p8b3 P");
        task = TaskApi.createTask(lead, project, "p8b3 원래 제목");
        for (int i = 1; i <= 50; i++) { // 프로젝트당 활성 필드 최대 50개(D-021a) — 모두 TEXT
            textFields.add(CustomFieldApi.createField(lead, project, String.format("b3text%02d", i), "TEXT"));
        }
    }

    private List<Target> targets() {
        long version = TaskApi.version(lead, task);
        String secret = "\"p8b3-not-a-secret\"";
        return List.of(
                new Target("비로그인 로그인", "POST", "/api/v1/auth/login", "\"password\":" + secret + ",", "email", false),
                new Target("비로그인 가입", "POST", "/api/v1/auth/register",
                        "\"password\":" + secret + ",\"displayName\":\"B3\",", "email", false),
                new Target("비로그인 재설정 요청", "POST", "/api/v1/auth/password-reset/request", "", "email", false),
                new Target("비로그인 재설정 확정", "POST", "/api/v1/auth/password-reset/confirm",
                        "\"newPassword\":" + secret + ",", "token", false),
                new Target("로그인 후 Task 수정", "PATCH", TaskApi.taskPath(task), "\"version\":" + version + ",",
                        "description", true));
    }

    // ── AC1: 상한을 넘는 본문 4종 × 대상 5곳 ─────────────────────────────────────────────

    /**
     * 비로그인 4곳(로그인·가입·재설정 요청/확정)과 로그인 후 JSON 쓰기 1곳 × (a) 문서 바이트 상한 초과 (b) 문자열 하나가 문자 상한 초과
     * (c) 중첩 깊이 상한 초과 (d) 토큰 수 상한 초과 → 400 {@code MALFORMED_REQUEST} problem(필드 오류 없음, 값·내부 정보 없음). (a)~(c) 는
     * 요청 스레드 할당이 작은 깨진 본문({@code {}) 대비 {@link #ALLOCATION_ALLOWANCE} 안이다 — 상한 뒤의 바이트는 읽지 않는다. 그동안 요청
     * 스레드의 WARN·ERROR 로그, 스택, 본문 값이 없고 Task 는 바뀌지 않는다.
     *
     * <p>(c) 의 예외: 비로그인 본문은 필드가 모두 문자열이라 깊은 배열은 <b>첫 배열에서</b> 타입 불일치로 거부되고 파서가 더 내려가지 않는다
     * (고치기 전과 같은 400 {@code VALIDATION_FAILED}/{@code INVALID_FORMAT} — 비용 없음, 할당은 기준과 같다). 깊이 상한이 실제로 일하는
     * 곳은 JSON 트리로 받는 값(사용자 정의 필드 값)이라 로그인 후 쓰기는 그 값 안에 중첩한다.
     */
    @Test
    void overLimitJsonBodiesStopAtTheLimitAndAnswerMalformedRequest(CapturedOutput output) {
        int logStart = output.getAll().length();
        RealHttpBrowser anonymous = RealHttpBrowser.anonymous(port);
        RealHttpBrowser signedIn = RealHttpBrowser.sameSessionAs(port, lead.browser());
        long versionBefore = TaskApi.version(lead, task);
        SoftAssertions softly = new SoftAssertions();
        for (Target target : targets()) {
            RealHttpBrowser browser = target.signedIn() ? signedIn : anonymous;
            Measured baseline = measure(() -> send(browser, target, "{"));
            softly.assertThat(baseline.response().code()).as("%s — 기준(깨진 본문)", target.label())
                    .isEqualTo("MALFORMED_REQUEST");
            Map<String, String> bodies = Map.of(
                    "(a) 문서 바이트 상한 초과", overLongDocument(target),
                    "(b) 문자열 문자 상한 초과", overLongString(target),
                    "(c) 중첩 깊이 상한 초과", nested(target, MAX_NESTING_DEPTH + 1),
                    "(d) 토큰 수 상한 초과", manyTokens(target));
            for (String kind : List.of("(a) 문서 바이트 상한 초과", "(b) 문자열 문자 상한 초과", "(c) 중첩 깊이 상한 초과",
                    "(d) 토큰 수 상한 초과")) {
                String label = target.label() + " " + kind;
                Measured measured = measure(() -> send(browser, target, bodies.get(kind)));
                if (kind.startsWith("(c)") && !target.signedIn()) {
                    // 문자열 필드는 첫 배열에서 타입 불일치로 멈춘다 — 파서가 내려가지 않는다(기존 판정 그대로)
                    assertRejectedAtTheFirstArray(softly, label, target, measured.response());
                } else {
                    assertMalformed(softly, label, measured.response());
                }
                if (!kind.startsWith("(d)")) {
                    softly.assertThat(measured.allocated() - baseline.allocated())
                            .as("%s — 요청 스레드 추가 할당(B), 기준 %,d B", label, baseline.allocated())
                            .isLessThanOrEqualTo(kind.startsWith("(a)") ? DOCUMENT_ALLOCATION_ALLOWANCE : ALLOCATION_ALLOWANCE);
                }
            }
        }
        String log = output.getAll().substring(logStart);
        softly.assertThat(REQUEST_THREAD_WARN_OR_ERROR.matcher(log).results().map(m -> m.group()).toList())
                .as("요청 스레드의 WARN·ERROR 로그 없음").isEmpty();
        softly.assertThat(STACK_LINE.matcher(log).find()).as("스택 없음").isFalse();
        softly.assertThat(log).as("본문 값이 로그에 없음").doesNotContain(CANARY);
        softly.assertThat(TaskApi.version(lead, task)).as("Task 가 바뀌지 않는다").isEqualTo(versionBefore);
        softly.assertAll();
    }

    /**
     * 경계 — 상한과 같으면 JSON 으로 읽혀 평소 판정(400 {@code VALIDATION_FAILED})을 받고, 하나 넘으면 400 {@code MALFORMED_REQUEST}.
     * 문서 바이트·문자열 문자는 비로그인 로그인 본문(이메일 형식·길이 위반), 중첩 깊이·토큰 수는 로그인 후 Task 수정의 사용자 정의 필드
     * 값(JSON 트리 — TEXT 필드에 배열이라 형식 위반). 토큰 수 경계는 P8-T21 ⑦(20,000 — 옛 상한 100,000 이면 상한 + 1 이 읽혀 빨강).
     */
    @Test
    void limitsAreExactAtTheBoundary() {
        RealHttpBrowser anonymous = RealHttpBrowser.anonymous(port);
        RealHttpBrowser signedIn = RealHttpBrowser.sameSessionAs(port, lead.browser());
        Target login = targets().getFirst();
        Target patch = targets().getLast();
        SoftAssertions softly = new SoftAssertions();
        record Boundary(String kind, RealHttpBrowser browser, Target target, String atLimit, String overLimit) {
        }
        List<Boundary> cases = List.of(
                new Boundary("문서 바이트", anonymous, login, documentOfExactly(login, MAX_DOCUMENT_BYTES),
                        documentOfExactly(login, MAX_DOCUMENT_BYTES + 1)),
                new Boundary("문자열 문자", anonymous, login, stringOf(login, MAX_STRING_CHARS),
                        stringOf(login, MAX_STRING_CHARS + 1)),
                new Boundary("중첩 깊이", signedIn, patch, nested(patch, MAX_NESTING_DEPTH),
                        nested(patch, MAX_NESTING_DEPTH + 1)),
                new Boundary("토큰 수", signedIn, patch, tokensOfExactly(patch, MAX_TOKENS),
                        tokensOfExactly(patch, MAX_TOKENS + 1)));
        assertThat(tokens(cases.getLast().atLimit())).as("전제 — 상한과 같은 토큰 수").isEqualTo(MAX_TOKENS);
        assertThat(tokens(cases.getLast().overLimit())).as("전제 — 상한 + 1 토큰").isEqualTo(MAX_TOKENS + 1);
        for (Boundary c : cases) {
            RealHttpBrowser.Response atLimit = send(c.browser(), c.target(), c.atLimit());
            softly.assertThat(atLimit.status()).as("%s 상한과 같음 — %s", c.kind(), atLimit.abbreviated()).isEqualTo(400);
            softly.assertThat(atLimit.code()).as("%s 상한과 같음", c.kind()).isEqualTo("VALIDATION_FAILED");
            assertMalformed(softly, c.kind() + " 상한 + 1", send(c.browser(), c.target(), c.overLimit()));
        }
        softly.assertAll();
    }

    // ── AC3: 대조 — 계약의 정상 최대 요청 ──────────────────────────────────────────────────

    /**
     * 대조 — 계약이 받는 가장 큰 요청은 그대로다(실제 HTTP): (1) 20,000자 설명(이모지 — 4바이트 UTF-8, UTF-16 40,000자) 수정 200,
     * (2) 계약의 가장 큰 JSON 문서 — 제목 200자 + 설명 20,000자 + TEXT 사용자 정의 필드 50개 × 5,000자(모두 이모지) Task 생성 201
     * (1 MiB 를 넘는다), (3) 전환 규칙 1,000개(계약 maxItems) 교체는 JSON 으로 읽혀 평소 판정을 받는다 — 활성 상태가 최대 30개라 서로 다른
     * 전환은 870개가 최대여서 1,000개가 모두 유효할 수는 없다(여기서는 프로젝트에 없는 상태 ID → 고치기 전과 같은 422 INVALID_STATUS).
     * 전환 1,000개는 계약에서 <b>토큰이 가장 많은</b> 요청이다 — 봉투 9 + 1,000 × 6 = 6,009 토큰(P8-T21 ⑦ — 토큰 상한 20,000 은 그 3.3배).
     */
    @Test
    void theContractsLargestRequestsStillSucceed() {
        RealHttpBrowser browser = RealHttpBrowser.sameSessionAs(port, lead.browser());
        String emoji20k = "😀".repeat(20_000);
        String description = "{\"version\":" + TaskApi.version(lead, task) + ",\"description\":\"" + emoji20k + "\"}";
        RealHttpBrowser.Response patched = browser.send("PATCH", TaskApi.taskPath(task), json(), utf8(description), true);
        assertThat(patched.status()).as("20,000자 설명 수정 — %s", patched.abbreviated()).isEqualTo(200);
        assertThat(patched.<String>json("$.description")).isEqualTo(emoji20k);

        StringBuilder largest = new StringBuilder("{\"title\":\"").append("😀".repeat(200))
                .append("\",\"description\":\"").append(emoji20k).append("\",\"customFieldValues\":[");
        String emoji5k = "😀".repeat(5_000);
        for (int i = 0; i < textFields.size(); i++) {
            largest.append(i == 0 ? "" : ",").append("{\"fieldId\":\"").append(textFields.get(i))
                    .append("\",\"fieldType\":\"TEXT\",\"value\":\"").append(emoji5k).append("\"}");
        }
        byte[] largestBody = utf8(largest.append("]}").toString());
        assertThat(largestBody.length).as("계약의 가장 큰 JSON 문서(B)").isGreaterThan(1024 * 1024)
                .isLessThan(MAX_DOCUMENT_BYTES);
        RealHttpBrowser.Response created = browser.send("POST", TaskApi.tasksPath(project), json(), largestBody, true);
        assertThat(created.status()).as("가장 큰 문서 %,d B — %s", largestBody.length, created.abbreviated())
                .isEqualTo(201);
        assertThat(created.<List<Object>>json("$.customFieldValues")).hasSize(50);

        StringBuilder transitions = new StringBuilder("{\"version\":")
                .append(WorkflowApi.transitionsVersion(lead, project)).append(",\"enforceTransitions\":true,\"transitions\":[");
        String toStatus = (String) WorkflowApi.activeStatuses(lead, project).getFirst().get("id");
        for (int i = 0; i < 1000; i++) {
            transitions.append(i == 0 ? "" : ",").append("{\"fromStatusId\":\"").append(UUID.randomUUID())
                    .append("\",\"toStatusId\":\"").append(toStatus).append("\"}");
        }
        String transitionsBody = transitions.append("]}").toString();
        assertThat(tokens(transitionsBody)).as("계약에서 토큰이 가장 많은 요청 — 전환 1,000개").isEqualTo(6_009)
                .isLessThanOrEqualTo(MAX_TOKENS / 3);
        RealHttpBrowser.Response replaced = browser.send("PUT", WorkflowApi.transitionsPath(project), json(),
                utf8(transitionsBody), true);
        assertThat(replaced.status()).as("전환 1,000개 — %s", replaced.abbreviated()).isEqualTo(422);
        assertThat(replaced.code()).as("전환 1,000개 — JSON 으로 읽혀 평소 판정").isEqualTo("INVALID_STATUS");
    }

    /** 배선 — Boot 가 만든 JsonMapper(Spring MVC 변환기가 쓰는 것)의 JSON 팩토리가 이 상한을 갖는다. */
    @Test
    void theAutoConfiguredJsonMapperCarriesTheReadLimits() {
        StreamReadConstraints constraints = jsonMapper.tokenStreamFactory().streamReadConstraints();
        assertThat(constraints.getMaxDocumentLength()).isEqualTo(MAX_DOCUMENT_BYTES);
        assertThat(constraints.getMaxStringLength()).isEqualTo(MAX_STRING_CHARS);
        assertThat(constraints.getMaxNestingDepth()).isEqualTo(MAX_NESTING_DEPTH);
        assertThat(constraints.getMaxTokenCount()).isEqualTo(MAX_TOKENS);
    }

    // ── 본문 ───────────────────────────────────────────────────────────────────────

    /**
     * (a) 문서 바이트 상한 초과 — 앞부분은 상한까지 공백(파서가 할당 없이 지나간다), 그 뒤에 읽히면 판정·할당이 달라지는 값(P8-T21 ⑧ — FIX-B3
     * 리뷰 R2: 전에는 같은 필드의 32,000자 값 32개였는데 고치기 전에도 할당이 허용량 안이었고, ③ 뒤로는 둘째 값에서 중복 키로 멈춰 상한을
     * 빼도 가르지 못한다). 로그인 후 쓰기는 JSON 트리로 받는 사용자 정의 필드 값에 32,000자 문자열 32개(1 MiB — 각각은 문자열 상한 안, 키
     * 중복 없음): 읽히면 요청 스레드가 1 MiB 넘게 할당해 {@link #DOCUMENT_ALLOCATION_ALLOWANCE} 를 넘고 형식 판정(400
     * {@code VALIDATION_FAILED})이 나온다. 비로그인 본문은 필드가 모두 알려진 문자열이라 값 하나만 실을 수 있다 — 32,000자 값 하나: 읽히면
     * 형식·길이 판정이 나와 응답이 상한을 가른다(할당은 작아 가르지 못한다). 이제 상한에서 멈추고 뒤의 값은 읽지 않는다.
     */
    private String overLongDocument(Target target) {
        StringBuilder body = new StringBuilder(MAX_DOCUMENT_BYTES + 1_100_000).append('{').append(target.prefix())
                .append(" ".repeat(MAX_DOCUMENT_BYTES));
        if (!target.signedIn()) {
            return body.append('"').append(target.field()).append("\":\"").append(text(32_000)).append("\"}").toString();
        }
        body.append("\"customFieldValues\":[{\"fieldId\":\"").append(textFields.getFirst())
                .append("\",\"fieldType\":\"TEXT\",\"value\":[");
        for (int i = 0; i < 32; i++) {
            body.append(i == 0 ? "" : ",").append('"').append(text(32_000)).append('"');
        }
        return body.append("]}]}").toString();
    }

    /** (b) 문자열 하나가 1.5 MiB(문자 상한의 24배) — P8-T20 의 공격 본문과 같은 모양. */
    private static String overLongString(Target target) {
        return stringOf(target, 3 * 512 * 1024);
    }

    private static String stringOf(Target target, int chars) {
        return "{" + target.prefix() + "\"" + target.field() + "\":\"" + text(chars) + "\"}";
    }

    /**
     * 전체 깊이 {@code depth}(최상위 객체 = 1)의 본문. 비로그인 대상은 공격 필드 값으로 배열을 겹치고, 로그인 후 Task 수정은 JSON 트리로
     * 받는 사용자 정의 필드 값({@code customFieldValues[0].value} — 깊이 3 의 항목 객체 안)에 겹친다.
     */
    private String nested(Target target, int depth) {
        if (target.signedIn()) {
            int arrays = depth - 3;
            return "{" + target.prefix() + "\"customFieldValues\":[{\"fieldId\":\"" + textFields.getFirst()
                    + "\",\"fieldType\":\"TEXT\",\"value\":" + "[".repeat(arrays) + "]".repeat(arrays) + "}]}";
        }
        int arrays = depth - 1;
        return "{" + target.prefix() + "\"" + target.field() + "\":" + "[".repeat(arrays) + "]".repeat(arrays) + "}";
    }

    /**
     * (d) 토큰 상한보다 많은 토큰 — 로그인 후 쓰기는 JSON 트리로 받는 사용자 정의 필드 값에 빈 문자열 {@link #MAX_TOKENS} + 1 개(키 중복
     * 없음 — 토큰 상한이 멈춘다). 비로그인 본문은 필드가 모두 알려진 문자열이라 같은 키를 되풀이하지 않고는 토큰을 늘릴 수 없다 — 그 본문(같은
     * 필드의 빈 문자열 반복)은 이제 둘째 키에서 중복 키로 멈춘다(P8-T21 ③ — 같은 400 {@code MALFORMED_REQUEST}, 토큰 상한까지 가지 않는다).
     */
    private String manyTokens(Target target) {
        if (target.signedIn()) {
            return "{" + target.prefix() + "\"customFieldValues\":[{\"fieldId\":\"" + textFields.getFirst()
                    + "\",\"fieldType\":\"TEXT\",\"value\":[" + "\"\",".repeat(MAX_TOKENS) + "\"\"]}]}";
        }
        String pair = "\"" + target.field() + "\":\"\"";
        StringBuilder body = new StringBuilder("{").append(target.prefix()).append(pair);
        for (int i = 0; i <= MAX_TOKENS / 2; i++) {
            body.append(',').append(pair);
        }
        return body.append('}').toString();
    }

    /** 토큰이 정확히 {@code tokens} 개인 로그인 후 Task 수정 본문 — 봉투 16 토큰 + 사용자 정의 필드 값(정수 배열)의 원소. */
    private String tokensOfExactly(Target target, int tokens) {
        return "{" + target.prefix() + "\"customFieldValues\":[{\"fieldId\":\"" + textFields.getFirst()
                + "\",\"fieldType\":\"TEXT\",\"value\":[" + "0,".repeat(tokens - 17) + "0]}]}";
    }

    /** Jackson 이 세는 토큰 수(속성 이름 포함 — 상한이 넘는 토큰에서 거부하는 것과 같은 수) — 읽기 상한 없는 매퍼로 끝까지 센다. */
    private static long tokens(String json) {
        long count = 0;
        try (JsonParser parser = UNLIMITED.createParser(json)) {
            while (parser.nextToken() != null) {
                count++;
            }
        }
        return count;
    }

    /** 정확히 {@code bytes} 바이트 — 공백을 채운 로그인 본문(이메일 형식 위반). */
    private static String documentOfExactly(Target target, int bytes) {
        String head = "{" + target.prefix();
        String tail = "\"" + target.field() + "\":\"x\"}";
        return head + " ".repeat(bytes - head.length() - tail.length()) + tail;
    }

    private static String text(int chars) {
        StringBuilder text = new StringBuilder(chars + CANARY.length());
        while (text.length() < chars) {
            text.append(CANARY);
        }
        text.setLength(chars);
        return text.toString();
    }

    // ── 보내기·측정·단언 ─────────────────────────────────────────────────────────────

    private static RealHttpBrowser.Response send(RealHttpBrowser browser, Target target, String body) {
        return browser.send(target.method(), target.path(), json(), utf8(body), true);
    }

    private static Map<String, String> json() {
        return Map.of("Content-Type", "application/json");
    }

    private static byte[] utf8(String body) {
        return body.getBytes(StandardCharsets.UTF_8);
    }

    private static void assertMalformed(SoftAssertions softly, String label, RealHttpBrowser.Response response) {
        softly.assertThat(response.status()).as("%s — %s", label, response.abbreviated()).isEqualTo(400);
        softly.assertThat(response.isProblem()).as("%s — problem+json", label).isTrue();
        softly.assertThat(response.code()).as(label).isEqualTo("MALFORMED_REQUEST");
        Object fieldErrors = response.problemWithoutTraceAndInstance().get("fieldErrors");
        softly.assertThat(fieldErrors == null || ((List<?>) fieldErrors).isEmpty()).as("%s — 필드 오류 없음", label)
                .isTrue();
        softly.assertThat(response.text()).as("%s — 값·내부 정보 없음", label)
                .doesNotContain(CANARY, "StreamReadConstraints", "exceeds", "jackson");
    }

    /** 문자열 필드에 배열 — 첫 배열에서 그 필드의 {@code INVALID_FORMAT} 하나(기존 판정), 값·내부 정보 없음. */
    private static void assertRejectedAtTheFirstArray(SoftAssertions softly, String label, Target target,
            RealHttpBrowser.Response response) {
        softly.assertThat(response.status()).as("%s — %s", label, response.abbreviated()).isEqualTo(400);
        softly.assertThat(response.code()).as(label).isEqualTo("VALIDATION_FAILED");
        softly.assertThat(response.isProblem() ? response.<List<String>>json("$.fieldErrors[*].field") : List.of())
                .as("%s — 필드", label).containsExactly(target.field());
        softly.assertThat(response.isProblem() ? response.<List<String>>json("$.fieldErrors[*].code") : List.of())
                .as("%s — 코드", label).containsExactly("INVALID_FORMAT");
    }

    /** 응답 하나와 그동안 Tomcat 요청 스레드들이 할당한 바이트. */
    private record Measured(RealHttpBrowser.Response response, long allocated) {
    }

    /**
     * 요청을 보내고, 요청 스레드들의 할당이 멈출 때까지(응답 뒤의 남은 본문 버리기·정리 포함) 기다려 그 차이를 잰다. 테스트 스레드와
     * HTTP 클라이언트 스레드의 할당(본문 만들기)은 세지 않는다.
     */
    private static Measured measure(Supplier<RealHttpBrowser.Response> request) {
        Map<Long, Long> before = requestThreadAllocations();
        RealHttpBrowser.Response response = request.get();
        long allocated = -1;
        for (int i = 0; i < 100; i++) {
            long now = allocatedSince(before);
            if (now == allocated) {
                break;
            }
            allocated = now;
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
        return new Measured(response, allocated);
    }

    private static long allocatedSince(Map<Long, Long> before) {
        long total = 0;
        for (Map.Entry<Long, Long> entry : requestThreadAllocations().entrySet()) {
            total += entry.getValue() - before.getOrDefault(entry.getKey(), 0L);
        }
        return total;
    }

    private static Map<Long, Long> requestThreadAllocations() {
        ThreadMXBean threads = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        Map<Long, Long> allocations = new HashMap<>();
        for (Thread thread : Thread.getAllStackTraces().keySet()) {
            if (thread.getName().contains("-exec-")) {
                long bytes = threads.getThreadAllocatedBytes(thread.threadId());
                if (bytes >= 0) {
                    allocations.put(thread.threadId(), bytes);
                }
            }
        }
        return allocations;
    }
}
