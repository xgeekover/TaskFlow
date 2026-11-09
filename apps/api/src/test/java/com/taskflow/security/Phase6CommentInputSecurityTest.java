package com.taskflow.security;

import static com.taskflow.support.api.AttachmentApi.commentAttachmentsPath;
import static com.taskflow.support.api.CommentApi.commentPath;
import static com.taskflow.support.api.CommentApi.commentsPath;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.AttachmentApi;
import com.taskflow.support.api.AttachmentApi.Samples;
import com.taskflow.support.api.Client;
import com.taskflow.support.api.CommentApi;
import com.taskflow.support.api.CustomFieldApi;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.support.mail.RecordingEmailSender;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * P6-T06 2단계 — 댓글 쓰기의 입력·요청 면: CSRF 우회 방식, 서버 소유 필드(수정), 본문 경계(코드 포인트·정규화 없음), 짝 없는 서로게이트
 * (<b>P6-S-06</b>), DEBUG 웹 로그의 거부 값(<b>P6-S-05</b>), Task 첨부 100 상한의 경로 간 경쟁(D-049 "댓글 첨부 포함"). 구현 작업자 테스트가
 * 덮은 것(헤더 없는 CSRF·multipart {@code _csrf}, 작성의 서버 소유 필드 10개, 빈 본문·10,001자·이모지 경계, 정상 경로의 DEBUG 로그 본문,
 * 댓글 하나의 첨부 10 경쟁)은 되풀이하지 않는다.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@ExtendWith(OutputCaptureExtension.class)
class Phase6CommentInputSecurityTest extends IntegrationTest {

    private static final Pattern RESET_TOKEN = Pattern.compile("#token=([A-Za-z0-9_-]+)");

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    RecordingEmailSender mail;

    private TestApi api;
    private SecurityWorld world;
    private ExecutorService pool;

    @BeforeAll
    void createWorld() {
        api = new TestApi(mockMvc);
        world = SecurityWorld.create(api, "p6cin");
        pool = Executors.newFixedThreadPool(3);
    }

    @AfterAll
    void stopPool() {
        pool.shutdownNow();
    }

    // ── CSRF (D-012a — 헤더로만, 자기 세션 토큰만) ───────────────────────────────────────────────

    /**
     * 실재 대상(자기 Task·자기 댓글)에 쓰기 4종 × 위조 방식 — 헤더 없이 {@code ?_csrf=} 쿼리, 헤더 없이 폼 본문 {@code _csrf}, <b>다른 세션의
     * 토큰</b>을 헤더에, 틀린 토큰 — 모두 403 {@code CSRF_INVALID} 이고 아무것도 바뀌지 않는다. 대조군: 자기 토큰을 헤더로 보내면 같은 요청이
     * 성공한다(위조가 다른 이유로 실패한 것이 아님).
     */
    @Test
    @Tag("C-01")
    void csrfTokensCountOnlyInTheHeaderAndOnlyForTheirOwnSession() {
        String task = TaskApi.createTask(world.member, world.project, "CSRF 대상");
        String comment = CommentApi.createComment(world.member, task, "CSRF 대상 댓글");
        Client member = world.member.browser();
        String own = member.csrfToken();
        String others = world.viewer.browser().csrfToken();
        assertThat(others).as("전제: 다른 세션의 토큰은 다르다").isNotEqualTo(own);
        Client forged = member.withoutCsrfHeader();
        Map<String, Object> before = state(task, comment);

        Map<String, Write> writes = new LinkedHashMap<>();
        writes.put("createComment", new Write(HttpMethod.POST, () -> json(MockMvcRequestBuilders.post(commentsPath(task)),
                "{\"body\":\"위조\"}"), true));
        writes.put("updateComment", new Write(HttpMethod.PATCH, () -> json(MockMvcRequestBuilders.patch(
                commentPath(comment)), "{\"version\":0,\"body\":\"위조\"}"), true));
        writes.put("deleteComment", new Write(HttpMethod.DELETE, () -> MockMvcRequestBuilders.delete(
                CommentApi.deletePath(comment, 0)), false));
        writes.put("uploadCommentAttachment", new Write(HttpMethod.POST, () -> AttachmentApi.multipartRequest(
                commentAttachmentsPath(comment), AttachmentApi.filePart("file", "위조.png", "image/png", Samples.png())),
                false));

        SoftAssertions softly = new SoftAssertions();
        writes.forEach((operation, write) -> {
            Map<String, ApiResponse> attempts = new LinkedHashMap<>();
            attempts.put("?_csrf 쿼리", forged.perform(write.method(), write.request().get().queryParam("_csrf", own)));
            attempts.put("다른 세션 토큰", forged.perform(write.method(), write.request().get()
                    .header(Client.CSRF_HEADER, others)));
            attempts.put("틀린 토큰", forged.perform(write.method(), write.request().get().header(Client.CSRF_HEADER,
                    own.substring(1) + "x")));
            if (write.formBody()) {
                attempts.put("폼 본문 _csrf", forged.perform(write.method(), write.request().get()
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED).content("_csrf=" + own + "&body=x")));
            }
            attempts.forEach((how, response) -> {
                softly.assertThat(response.status()).as("%s × %s — %s", operation, how, response.body()).isEqualTo(403);
                softly.assertThat(response.code()).as("%s × %s", operation, how).isEqualTo("CSRF_INVALID");
            });
        });
        softly.assertAll();
        assertThat(state(task, comment)).as("위조 요청은 아무것도 바꾸지 않는다").isEqualTo(before);

        // 대조군 — 같은 요청에 자기 토큰을 헤더로
        assertThat(member.perform(HttpMethod.POST, writes.get("createComment").request().get()).status()).isEqualTo(201);
        assertThat(member.perform(HttpMethod.PATCH, writes.get("updateComment").request().get()).status()).isEqualTo(200);
        assertThat(member.perform(HttpMethod.POST, writes.get("uploadCommentAttachment").request().get()).status())
                .isEqualTo(201);
        assertThat(member.perform(HttpMethod.DELETE, MockMvcRequestBuilders.delete(CommentApi.deletePath(comment, 1)))
                .status()).isEqualTo(204);
    }

    /** 쓰기 요청 하나 — 메서드·새 요청 빌더·폼 본문으로도 보내 볼 수 있는가(JSON 본문 오퍼레이션). */
    private record Write(HttpMethod method, Supplier<MockHttpServletRequestBuilder> request, boolean formBody) {
    }

    // ── 서버 소유 필드 · 중복 키 ──────────────────────────────────────────────────────────

    /**
     * 수정 요청에 서버 소유·다른 리소스 필드(부모·Task·작성자·삭제·시각·첨부·답글·id)를 넣으면 그 위치의 400 {@code UNKNOWN_FIELD} 이고 댓글은
     * 그대로다 — 수정으로 답글을 다른 부모·다른 Task 로 옮기거나 작성자를 바꾸거나 삭제 흔적을 지울 수 없다(계약 {@code UpdateCommentRequest}
     * {@code additionalProperties: false}). 작성의 나머지 서버 소유 필드도 같다.
     */
    @Test
    @Tag("TS-11")
    void serverOwnedFieldsCannotBeWrittenThroughEditOrCreate() {
        String task = TaskApi.createTask(world.member, world.project, "대량 할당");
        String otherTask = TaskApi.createTask(world.member, world.project, "다른 업무");
        String parent = CommentApi.createComment(world.member, task, "부모");
        String reply = CommentApi.reply(world.member, task, parent, "답글 원문");
        Map<String, Object> forged = new LinkedHashMap<>();
        forged.put("parentCommentId", CommentApi.createComment(world.member, otherTask, "다른 부모"));
        forged.put("taskId", otherTask);
        forged.put("authorId", world.manager.id().toString());
        forged.put("author", Map.of("id", world.manager.id().toString(), "displayName", "위조"));
        forged.put("deleted", true);
        forged.put("deletedAt", "2020-01-01T00:00:00Z");
        forged.put("deletedBy", world.manager.id().toString());
        forged.put("editedAt", null);
        forged.put("attachments", List.of());
        forged.put("replies", List.of());
        forged.put("id", UUID.randomUUID().toString());
        forged.put("createdAt", "2020-01-01T00:00:00Z");
        forged.put("updatedAt", "2020-01-01T00:00:00Z");
        Map<String, Object> before = state(task, reply);

        SoftAssertions softly = new SoftAssertions();
        forged.forEach((field, value) -> {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("version", 0);
            body.put("body", "고친 본문");
            body.put(field, value);
            ApiResponse response = world.member.browser().patch(commentPath(reply), body);
            softly.assertThat(response.status()).as("수정 + %s — %s", field, response.body()).isEqualTo(400);
            softly.assertThat(fieldErrors(response)).as("수정 + %s", field).containsExactly(field + ":UNKNOWN_FIELD");
        });
        for (String field : List.of("updatedAt", "deletedBy", "replies", "editedBy")) {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("body", "작성");
            body.put(field, field.equals("replies") ? List.of() : world.manager.id().toString());
            ApiResponse response = world.member.browser().post(commentsPath(task), body);
            softly.assertThat(fieldErrors(response)).as("작성 + %s", field).containsExactly(field + ":UNKNOWN_FIELD");
        }
        softly.assertAll();
        assertThat(state(task, reply)).as("거부된 요청은 아무것도 바꾸지 않는다").isEqualTo(before);
        assertThat(jdbc.sql("SELECT CAST(parent_comment_id AS CHAR) FROM task_comments WHERE id = :c")
                .param("c", UUID.fromString(reply)).query(String.class).single()).isEqualTo(parent);
    }

    /**
     * JSON 의 같은 키가 두 번 오면 400 {@code MALFORMED_REQUEST} 이고 아무것도 만들거나 바꾸지 않는다(P8-T21 ③ — D-063 엄격 JSON 계열,
     * {@code StreamReadFeature.STRICT_DUPLICATE_DETECTION}). 고치기 전에는 마지막 값을 썼다(P6-9.4 #2 관찰 — 다른 Task 의 부모를 보낸 뒤
     * {@code null} 로 덮으면 최상위 댓글이 됐고, {@code version} 을 두 번 보내면 마지막 값으로 판정했다) — 앞단(WAF·감사 프록시)이 첫 값을
     * 본다면 둘이 어긋날 본문이 이제 들어오지 않는다.
     */
    @Test
    void duplicateJsonKeysAreRejectedAsMalformedRequests() {
        String task = TaskApi.createTask(world.member, world.project, "중복 키");
        String foreign = CommentApi.createComment(world.member, TaskApi.createTask(world.member, world.project, "남의"),
                "남의 부모");
        String comment = CommentApi.createComment(world.member, task, "중복 키 원래 본문");
        Map<String, Object> before = state(task, comment);
        Client member = world.member.browser();
        ApiResponse body = member.perform(HttpMethod.POST, commentsPath(task), "{\"body\":\"첫 값\",\"body\":\"둘째 값\"}");
        assertThat(body.status()).isEqualTo(400);
        assertThat(body.code()).isEqualTo("MALFORMED_REQUEST");
        ApiResponse parent = member.perform(HttpMethod.POST, commentsPath(task),
                "{\"body\":\"x\",\"parentCommentId\":\"" + foreign + "\",\"parentCommentId\":null}");
        assertThat(parent.status()).isEqualTo(400);
        assertThat(parent.code()).isEqualTo("MALFORMED_REQUEST");
        ApiResponse version = member.perform(HttpMethod.PATCH, commentPath(comment),
                "{\"version\":5,\"version\":0,\"body\":\"고침\"}");
        assertThat(version.status()).as("version 두 번 — 판정하지 않는다").isEqualTo(400);
        assertThat(version.code()).isEqualTo("MALFORMED_REQUEST");
        assertThat(state(task, comment)).as("거부된 요청은 아무것도 바꾸지 않는다").isEqualTo(before);
    }

    // ── 본문 경계 ─────────────────────────────────────────────────────────────────────

    /**
     * 본문은 받은 그대로(정규화·잘림 없음 — D-077) 코드 포인트로 센다: 결합 문자(e + U+0301) 5,000쌍 = 10,000 코드 포인트 201(NFC 로 합치지
     * 않는다), 한 쌍 더 400 {@code TOO_LONG}. 공백 코드 포인트뿐(NBSP·BOM·LS·PS·NNBSP·FS·전각 공백 섞음)은 400 {@code REQUIRED}, 공백이
     * 아닌 보이지 않는 문자(ZWSP·ZWJ·RTLO·WJ·한글 채움 문자)뿐이면 201 — 계약 {@code pattern: '\S'} 와 같다(FS 는 계약의 {@code \s} 밖이지만
     * Java 공백이라 서버가 더 엄격 — 관찰). 제어 문자(NUL·ESC·CR·LF·TAB·DEL)·RTLO 가 섞인 본문도 그대로 저장·반환한다(본문은 텍스트로
     * 렌더링 — D-024, 파일명과 달리 Cf 를 지우지 않는다).
     */
    @Test
    @Tag("AC-203")
    @Tag("AC-204")
    void bodiesAreStoredExactlyAsSentAndCountedInCodePoints() {
        String task = TaskApi.createTask(world.member, world.project, "본문 경계");
        RegisteredUser member = world.member;
        String combining = "é".repeat(5_000);
        assertThat(combining.codePointCount(0, combining.length())).isEqualTo(10_000);
        verbatim(member, task, combining);
        ApiResponse over = CommentApi.create(member, task, combining + "é");
        assertThat(fieldErrors(over)).as("10,002 코드 포인트").containsExactly("body:TOO_LONG");

        SoftAssertions softly = new SoftAssertions();
        for (String blank : List.of(" ", "﻿", " ", " ", " ", "\u001C", " 　﻿ ")) {
            ApiResponse rejected = CommentApi.create(member, task, blank);
            softly.assertThat(fieldErrors(rejected)).as("공백뿐 %s", codePoints(blank)).containsExactly("body:REQUIRED");
        }
        softly.assertAll();
        for (String invisible : List.of("​", "‍", "‮", "⁠", "ㅤ")) {
            verbatim(member, task, invisible);
        }
        verbatim(member, task, "a\u0000b\u001B[31m빨강\u001B[0m\r\n\t\u007F끝 ‮gnp.exe");
    }

    /**
     * 보낸 본문 = 응답 본문 = DB 본문. 응답은 Jackson 으로 읽는다 — 테스트 도구 JsonPath(json-smart)는 이스케이프({@code \t}·{@code \n})
     * 바로 뒤의 DEL(U+007F)을 버린다(서버는 그대로 보낸다 — 응답 바이트 {@code 5C 74 7F} 실측, 도구의 가공물).
     */
    private void verbatim(RegisteredUser author, String task, String body) {
        ApiResponse created = CommentApi.create(author, task, body);
        assertThat(created.status()).as("%s — %s", codePoints(body), created.body()).isEqualTo(201);
        JsonNode response = JSON.readTree(created.body());
        assertThat(response.path("body").asString()).as("응답 = 보낸 값 %s", codePoints(body)).isEqualTo(body);
        assertThat(jdbc.sql("SELECT body FROM task_comments WHERE id = :c").param("c", UUID.fromString(
                response.path("id").asString())).query(String.class).single()).as("DB = 보낸 값").isEqualTo(body);
    }

    private static final JsonMapper JSON = JsonMapper.builder().build();

    // ── P6-S-06: 짝 없는 서로게이트 ───────────────────────────────────────────────────────────

    /**
     * <b>P6-S-06 (LOW) 회귀 — D-080, P6-FIX-B2 가 재현을 뒤집었다(옛 이름 {@code p6s06UnpairedSurrogatesAreSilentlyReplacedInEveryTextField}).</b>
     * 고치기 전에는 JSON 문자열의 짝 없는 서로게이트 이스케이프({@code \ud800})를 Jackson 이 그대로 받아 검증(길이·공백)을 통과시키고, 저장할 때
     * 드라이버의 UTF-8 인코딩이 {@code ?} 로 바꿨다(검증한 값 ≠ 저장한 값 — 댓글·Task 제목·프로젝트 이름 등, 비밀번호는 {@code \ud800}·
     * {@code ?}·{@code \udfff} 가 같은 값). 이제 본문의 어떤 문자열이든(상위만·하위만·끝에 남은 상위·뒤집힌 짝) 400 {@code VALIDATION_FAILED}
     * ({@code INVALID_FORMAT}, 위치 = 그 속성 경로)이고 아무것도 만들거나 바꾸지 않는다 — 댓글 작성·수정, Task 제목·설명, 프로젝트·워크스페이스
     * 이름, 표시 이름, 가입·로그인 비밀번호(로그인은 자격 판정 전에 400 — 401 이 아니다), 사용자 정의 필드 TEXT 값(트리로 받는 값 — 위치는
     * 그 항목의 {@code value}), enum 값(허용 목록 밖과 구별해 형식 오류). 대조군: 짝이 맞는 서로게이트(이모지)는 그대로 받아 그대로 저장한다
     * (DB 의 UTF-8 4바이트).
     */
    @Test
    @Tag("P6-S-06")
    void p6s06UnpairedSurrogatesAreRejectedInEveryTextField() {
        String task = TaskApi.createTask(world.member, world.project, "서로게이트");
        String comment = CommentApi.createComment(world.member, task, "원래 본문");
        String field = CustomFieldApi.createField(world.manager, world.project, "note_" + UUID.randomUUID().toString()
                .substring(0, 8).replace('-', '_'), "TEXT");
        Client member = world.member.browser();
        Map<String, Object> before = state(task, comment);
        long tasksBefore = rows("SELECT COUNT(*) FROM tasks");
        long projectsBefore = rows("SELECT COUNT(*) FROM projects");
        long usersBefore = rows("SELECT COUNT(*) FROM users");

        Map<String, Rejected> rejected = new LinkedHashMap<>();
        rejected.put("댓글 작성 — 상위만", new Rejected(member, HttpMethod.POST, commentsPath(task),
                "{\"body\":\"a\\ud800b\"}", "body"));
        rejected.put("댓글 작성 — 끝에 남은 상위", new Rejected(member, HttpMethod.POST, commentsPath(task),
                "{\"body\":\"끝\\ud83d\"}", "body"));
        rejected.put("댓글 수정 — 하위만", new Rejected(member, HttpMethod.PATCH, commentPath(comment),
                "{\"version\":0,\"body\":\"\\udfff\"}", "body"));
        rejected.put("댓글 수정 — 뒤집힌 짝", new Rejected(member, HttpMethod.PATCH, commentPath(comment),
                "{\"version\":0,\"body\":\"\\ude00\\ud83d\"}", "body"));
        rejected.put("Task 제목", new Rejected(member, HttpMethod.POST, TaskApi.tasksPath(world.project),
                "{\"title\":\"제목\\udfff끝\"}", "title"));
        rejected.put("Task 설명", new Rejected(member, HttpMethod.POST, TaskApi.tasksPath(world.project),
                "{\"title\":\"멀쩡한 제목\",\"description\":\"설명\\udbff\"}", "description"));
        rejected.put("Task enum(우선순위)", new Rejected(member, HttpMethod.POST, TaskApi.tasksPath(world.project),
                "{\"title\":\"멀쩡한 제목\",\"priority\":\"HIGH\\ud800\"}", "priority"));
        rejected.put("사용자 정의 필드 TEXT 값(트리)", new Rejected(member, HttpMethod.POST, TaskApi.tasksPath(world.project),
                "{\"title\":\"멀쩡한 제목\",\"customFieldValues\":[{\"fieldId\":\"" + field
                        + "\",\"fieldType\":\"TEXT\",\"value\":\"값\\ud800\"}]}", "customFieldValues[0].value"));
        rejected.put("프로젝트 이름", new Rejected(world.manager.browser(), HttpMethod.POST, "/api/v1/projects",
                "{\"workspaceId\":\"" + world.w1 + "\",\"name\":\"서로게이트 \\ud800 " + UUID.randomUUID() + "\"}", "name"));
        rejected.put("워크스페이스 이름", new Rejected(world.manager.browser(), HttpMethod.POST, "/api/v1/workspaces",
                "{\"name\":\"서로게이트 \\udc00 워크스페이스\"}", "name"));
        rejected.put("표시 이름", new Rejected(world.viewer.browser(), HttpMethod.PATCH, "/api/v1/auth/me",
                "{\"version\":0,\"displayName\":\"이름\\ud800\"}", "displayName"));
        String email = TestApi.uniqueEmail("p6cin-surrogate");
        rejected.put("가입 비밀번호", new Rejected(api.anonymous(), HttpMethod.POST, "/api/v1/auth/register",
                "{\"email\":\"" + email + "\",\"password\":\"Passw0rd\\ud800x\",\"displayName\":\"s\"}", "password"));
        rejected.put("로그인 비밀번호", new Rejected(api.anonymous(), HttpMethod.POST, "/api/v1/auth/login",
                "{\"email\":\"" + world.viewer.email() + "\",\"password\":\"Passw0rd\\udfffx\"}", "password"));

        SoftAssertions softly = new SoftAssertions();
        rejected.forEach((label, attempt) -> {
            ApiResponse response = attempt.client().perform(attempt.method(), attempt.path(), attempt.json());
            softly.assertThat(response.status()).as("%s — %s", label, response.body()).isEqualTo(400);
            softly.assertThat(response.code()).as(label).isEqualTo("VALIDATION_FAILED");
            softly.assertThat(fieldErrors(response)).as(label).containsExactly(attempt.field() + ":INVALID_FORMAT");
        });
        softly.assertAll();
        assertThat(state(task, comment)).as("거부된 요청은 댓글을 만들거나 바꾸지 않는다").isEqualTo(before);
        assertThat(rows("SELECT COUNT(*) FROM tasks")).as("Task 없음").isEqualTo(tasksBefore);
        assertThat(rows("SELECT COUNT(*) FROM projects")).as("프로젝트 없음").isEqualTo(projectsBefore);
        assertThat(rows("SELECT COUNT(*) FROM users")).as("가입 없음").isEqualTo(usersBefore);
        assertThat(api.anonymous().post("/api/v1/auth/login", Map.of("email", email, "password", "Passw0rd?x"))
                .status()).as("? 로 바꿔 만든 계정도 없다").isEqualTo(401);

        // 대조군 — 짝이 맞는 서로게이트(보조 평면 문자)는 그대로
        ApiResponse emoji = member.perform(HttpMethod.POST, commentsPath(task), "{\"body\":\"a\\ud83d\\ude00b 😀\"}");
        assertThat(emoji.status()).as(emoji.body()).isEqualTo(201);
        assertThat(emoji.<String>json("$.body")).isEqualTo("a😀b 😀");
        assertThat(jdbc.sql("SELECT HEX(body) FROM task_comments WHERE id = :c").param("c", UUID.fromString(
                emoji.json("$.id"))).query(String.class).single()).as("DB 는 UTF-8 4바이트 그대로")
                .isEqualTo("61F09F988062" + "20F09F9880");
    }

    /** 거부될 요청 하나 — 보낼 JSON 원문(이스케이프 그대로 — 테스트 쪽 문자열 인코딩이 서로게이트를 바꾸지 않게)과 기대 위치. */
    private record Rejected(Client client, HttpMethod method, String path, String json, String field) {
    }

    private long rows(String sql) {
        return jdbc.sql(sql).query(Long.class).single();
    }

    // ── P6-S-05: DEBUG 웹 로그의 거부 값 ──────────────────────────────────────────────────────────

    /**
     * <b>P6-S-05 (LOW) 회귀 — D-080, P6-FIX-B2 가 재현을 뒤집었다(옛 이름 {@code p6s05RejectedSecretsReachTheDebugWebLogVerbatim}).</b>
     * 고치기 전에는 {@code org.springframework.web} 을 DEBUG 로 켜면 Spring 의 {@code ExceptionHandlerExceptionResolver} "Resolved […]"(검증
     * 예외의 {@code rejected value […]})와 {@code HandlerMethod} "Could not resolve parameter …"(Jackson 예외 메시지)가 <b>거부된 입력값</b>을
     * 그대로 남겼다 — 정책 위반 비밀번호(가입·변경·재설정), 128자를 넘긴 재설정 토큰(진짜 토큰 뒤에 무엇이 붙은 값이면 <b>진짜 토큰</b>이
     * 남고 그 토큰은 여전히 유효 — 로그 열람자의 계정 탈취 경로), 따옴표 없는 비밀번호(JSON 오류 토큰), 숫자 비밀번호, 10,000자를 넘는 댓글
     * 본문(D-046), 그리고 {@code GET /auth/csrf} 응답 "Writing […]" 의 CSRF 토큰(= {@code XSRF-TOKEN} 쿠키 값 — D-033). 이제 두 로거는
     * {@code application.yml} 에서 INFO 로 고정이라 부모({@code org.springframework.web}, 그리고 {@code org.springframework} 전체)를 DEBUG 로
     * 켜도 어느 것도 남지 않고, {@code CsrfTokenResponse.toString} 은 토큰을 가린다. 기본 INFO 에서도 없다. 대조군: 로그에 없을 뿐 그 재설정
     * 토큰은 살아 있다(128자 초과 요청은 400 이라 소비되지 않는다) — 고정이 빠지면 로그 열람자가 이 토큰으로 계정을 넘겨받는다.
     */
    @Test
    @Tag("P6-S-05")
    void p6s05RejectedSecretsAndCsrfTokensStayOutOfTheDebugWebLog(CapturedOutput output) {
        RegisteredUser victim = api.register("p6cin-reset");
        String task = TaskApi.createTask(world.member, world.project, "DEBUG 거부 값");
        LoggingSystem logging = LoggingSystem.get(getClass().getClassLoader());

        Map<String, String> atInfo = rejectEverything(task, victim, "INFO");
        String infoLogs = output.getAll();
        for (Map.Entry<String, String> canary : atInfo.entrySet()) {
            assertThat(infoLogs).as("기본 INFO — %s 없음", canary.getKey()).doesNotContain(canary.getValue());
        }

        api.anonymous().post("/api/v1/auth/password-reset/request", Map.of("email", victim.email())).expectStatus(202);
        Matcher matcher = RESET_TOKEN.matcher(mail.awaitMessageTo(victim.email(), 1, Duration.ofSeconds(10))
                .orElseThrow().body());
        assertThat(matcher.find()).isTrue();
        String token = matcher.group(1);
        SoftAssertions softly = new SoftAssertions();
        for (String parent : List.of("org.springframework.web", "org.springframework")) {
            int start = output.getAll().length();
            Map<String, String> atDebug;
            String csrfToken;
            logging.setLogLevel(parent, LogLevel.DEBUG);
            try {
                atDebug = rejectEverything(task, victim, "DEBUG");
                api.anonymous().post("/api/v1/auth/password-reset/confirm", Map.of("token", token + "~".repeat(100),
                        "newPassword", "Reset-Valid-Pass!9")).expectProblem(400, "VALIDATION_FAILED");
                csrfToken = api.anonymous().get("/api/v1/auth/csrf").expectStatus(200).json("$.token");
            } finally {
                logging.setLogLevel(parent, null);
            }
            String debugLogs = output.getAll().substring(start);
            assertThat(debugLogs).as("전제(%s DEBUG): DEBUG 가 실제로 켜졌다 — 본문 바인딩 로그", parent)
                    .contains("Read \"application/json");
            for (Map.Entry<String, String> canary : atDebug.entrySet()) {
                softly.assertThat(debugLogs).as("P6-S-05(%s DEBUG) — 거부 값 없음: %s", parent, canary.getKey())
                        .doesNotContain(canary.getValue());
            }
            softly.assertThat(debugLogs).as("P6-S-05(%s DEBUG) — 128자를 넘긴 요청 속 진짜 재설정 토큰 없음", parent)
                    .doesNotContain(token);
            softly.assertThat(debugLogs).as("P6-S-05(%s DEBUG) — CSRF 토큰(= XSRF-TOKEN 쿠키 값) 없음", parent)
                    .doesNotContain(csrfToken);
        }
        softly.assertAll();
        api.anonymous().post("/api/v1/auth/password-reset/confirm", Map.of("token", token, "newPassword",
                "Reset-Valid-Pass!9")).expectStatus(204);
        assertThat(api.anonymous().post("/api/v1/auth/login", Map.of("email", victim.email(), "password",
                "Reset-Valid-Pass!9")).status()).as("대조군 — 그 토큰은 살아 있었다(로그에만 없다)").isEqualTo(200);
    }

    /** 거부될 요청 6종 — 값마다 고유 카나리(라벨 → 카나리). */
    private Map<String, String> rejectEverything(String task, RegisteredUser victim, String level) {
        String tag = level + UUID.randomUUID().toString().substring(0, 6);
        Map<String, String> canaries = new LinkedHashMap<>();
        canaries.put("10,000자를 넘는 댓글 본문", "BodyCanary" + tag);
        canaries.put("가입 — 짧은 비밀번호", "S" + tag.substring(tag.length() - 6));
        canaries.put("변경 — 짧은 새 비밀번호", "N" + tag.substring(tag.length() - 5));
        canaries.put("로그인 — 따옴표 없는 비밀번호", "UnquotedPw" + tag);
        canaries.put("가입 — 숫자 비밀번호", Long.toString(7_000_000_000L + Math.abs(tag.hashCode())));
        canaries.put("재설정 확정 — 짧은 새 비밀번호", "R" + tag.substring(tag.length() - 5));
        CommentApi.create(world.member, task, canaries.get("10,000자를 넘는 댓글 본문") + "x".repeat(10_000))
                .expectProblem(400, "VALIDATION_FAILED");
        api.anonymous().post("/api/v1/auth/register", Map.of("email", TestApi.uniqueEmail("p6cin-short"), "password",
                canaries.get("가입 — 짧은 비밀번호"), "displayName", "짧은 비밀번호")).expectProblem(400, "VALIDATION_FAILED");
        victim.browser().post("/api/v1/auth/me/password", Map.of("currentPassword", victim.password(), "newPassword",
                canaries.get("변경 — 짧은 새 비밀번호"))).expectProblem(400, "VALIDATION_FAILED");
        api.anonymous().perform(HttpMethod.POST, "/api/v1/auth/login", "{\"email\":\"" + victim.email()
                + "\",\"password\":" + canaries.get("로그인 — 따옴표 없는 비밀번호") + "}").expectProblem(400,
                "MALFORMED_REQUEST");
        api.anonymous().perform(HttpMethod.POST, "/api/v1/auth/register", "{\"email\":\""
                + TestApi.uniqueEmail("p6cin-number") + "\",\"password\":" + canaries.get("가입 — 숫자 비밀번호")
                + ",\"displayName\":\"n\"}").expectProblem(400, "VALIDATION_FAILED");
        api.anonymous().post("/api/v1/auth/password-reset/confirm", Map.of("token", "x".repeat(43), "newPassword",
                canaries.get("재설정 확정 — 짧은 새 비밀번호"))).expectProblem(400, "VALIDATION_FAILED");
        return canaries;
    }

    /**
     * 받아들여진 요청의 비밀은 DEBUG 에서도 남지 않는다(P6-S-05 를 고친 뒤에도 녹색이어야 하는 기준선): {@code org.springframework} 전체·
     * {@code com.taskflow} 를 DEBUG 로 켜고 가입·로그인·비밀번호 변경·재설정 확정·댓글 작성·수정·답글을 해도 비밀번호·재설정 토큰·세션 ID·
     * 세션 쿠키·댓글 본문이 로그에 없다 — 요청 객체의 {@code toString} 이 값을 가리고(D-046·D-027), Spring Security·Session 은 쿠키를
     * 찍지 않는다. CSRF 토큰은 여기서 보지 않는다 — {@code GET /auth/csrf} 응답의 "Writing […]" 이 토큰을 싣는다(P6-S-05 재현이 고정).
     * (TRACE 의 {@code org.springframework.jdbc.core.StatementCreatorUtils} 는 바인딩 값을 남긴다 — 운영 금지 수준, P6-S-05 권고에 적었다.)
     */
    @Test
    @Tag("D-027")
    void acceptedSecretsStayOutOfDebugLogs(CapturedOutput output) {
        LoggingSystem logging = LoggingSystem.get(getClass().getClassLoader());
        String tag = UUID.randomUUID().toString().substring(0, 8);
        String password = "Accepted-Pass!" + tag;
        String changed = "Changed-Pass!" + tag;
        String reset = "Reset-Pass!" + tag;
        String email = TestApi.uniqueEmail("p6cin-accepted");
        List<String> secrets = new ArrayList<>(List.of(password, changed, reset));
        int start = output.getAll().length();
        logging.setLogLevel("org.springframework", LogLevel.DEBUG);
        logging.setLogLevel("com.taskflow", LogLevel.DEBUG);
        try {
            Client browser = api.anonymous();
            browser.post("/api/v1/auth/register", Map.of("email", email, "password", password, "displayName", "수락"))
                    .expectStatus(201);
            secrets.add(browser.cookie(Client.SESSION_COOKIE));
            secrets.add(new String(Base64.getDecoder().decode(browser.cookie(Client.SESSION_COOKIE))));
            Client second = api.anonymous();
            second.post("/api/v1/auth/login", Map.of("email", email, "password", password)).expectStatus(200);
            second.post("/api/v1/auth/me/password", Map.of("currentPassword", password, "newPassword", changed))
                    .expectStatus(204);
            // 변경이 세션 ID 를 다시 바꾼다 — 살아 있는(바뀐 뒤의) ID 만 본다(바뀌기 전 ID 는 관찰 테스트 참고)
            secrets.add(second.cookie(Client.SESSION_COOKIE));
            secrets.add(new String(Base64.getDecoder().decode(second.cookie(Client.SESSION_COOKIE))));
            api.anonymous().post("/api/v1/auth/password-reset/request", Map.of("email", email)).expectStatus(202);
            Matcher matcher = RESET_TOKEN.matcher(mail.awaitMessageTo(email, 1, Duration.ofSeconds(10)).orElseThrow()
                    .body());
            assertThat(matcher.find()).isTrue();
            secrets.add(matcher.group(1));
            api.anonymous().post("/api/v1/auth/password-reset/confirm", Map.of("token", matcher.group(1), "newPassword",
                    reset)).expectStatus(204);
            String task = TaskApi.createTask(world.member, world.project, "DEBUG 수락");
            String body = "AcceptedBody-" + tag;
            secrets.add(body);
            String comment = CommentApi.createComment(world.member, task, body);
            CommentApi.update(world.member, comment, 0, body + "-edited").expectStatus(200);
            CommentApi.reply(world.viewer, task, comment, body + "-reply");
            CommentApi.threads(world.viewer, task);
        } finally {
            logging.setLogLevel("org.springframework", null);
            logging.setLogLevel("com.taskflow", null);
        }
        String logs = output.getAll().substring(start);
        assertThat(logs).as("전제: DEBUG 가 실제로 켜졌다").contains("Read \"application/json");
        for (String secret : secrets) {
            assertThat(logs).as("DEBUG 로그에 받아들여진 비밀 없음").doesNotContain(secret);
        }
    }

    /**
     * 관찰(영향 없음 — 확인): {@code org.springframework.security} DEBUG 의 {@code ChangeSessionIdAuthenticationStrategy} 는 세션 고정 방지
     * 교체(로그인·가입·비밀번호 변경 — {@code SecurityConfiguration}) 때 <b>교체 전</b> 세션 ID 를 남긴다("Changed session id from …").
     * 그 ID 는 교체와 함께 죽는다 — 로그에 남은 ID 의 쿠키로 다시 요청하면 401, 교체 뒤의 살아 있는 ID 는 로그에 없다. D-033 의 "세션 ID
     * 로그 금지"와 문면은 어긋나므로 P6-S-05 의 로거 고정 권고에 함께 넣었다.
     */
    @Test
    @Tag("D-033")
    void observationRotatedSessionIdsReachSecurityDebugButAreAlreadyDead(CapturedOutput output) {
        RegisteredUser user = api.register("p6cin-rotate");
        Client browser = api.login(user);
        String oldCookie = browser.cookie(Client.SESSION_COOKIE);
        String oldId = new String(Base64.getDecoder().decode(oldCookie));
        LoggingSystem logging = LoggingSystem.get(getClass().getClassLoader());
        int start = output.getAll().length();
        logging.setLogLevel("org.springframework.security", LogLevel.DEBUG);
        try {
            browser.post("/api/v1/auth/me/password", Map.of("currentPassword", user.password(), "newPassword",
                    "Rotated-Pass!" + UUID.randomUUID().toString().substring(0, 6))).expectStatus(204);
        } finally {
            logging.setLogLevel("org.springframework.security", null);
        }
        String logs = output.getAll().substring(start);
        String newId = new String(Base64.getDecoder().decode(browser.cookie(Client.SESSION_COOKIE)));
        assertThat(newId).as("전제: 비밀번호 변경이 세션 ID 를 바꿨다").isNotEqualTo(oldId);
        assertThat(logs).as("교체 전 ID 는 DEBUG 에 남는다").contains("Changed session id from " + oldId);
        assertThat(logs).as("살아 있는 새 ID 는 남지 않는다").doesNotContain(newId);
        Client replay = api.anonymous();
        replay.setCookie(Client.SESSION_COOKIE, oldCookie);
        replay.get("/api/v1/auth/me").expectProblem(401, "AUTHENTICATION_REQUIRED");
        assertThat(browser.get("/api/v1/auth/me").status()).as("대조군 — 새 ID 는 살아 있다").isEqualTo(200);
    }

    // ── Task 첨부 100 상한 — 경로 간 경쟁 (D-049 "댓글 첨부 포함") ────────────────────────────────────

    /**
     * Task 첨부 99개(Task 첨부 97 + 두 댓글에 하나씩)에 <b>세 경로</b>가 동시에 올린다 — MEMBER 의 Task 첨부, VIEWER 의 자기 댓글 첨부(D-044),
     * MEMBER 의 자기 댓글 첨부: 정확히 하나만 201, 나머지 422 {@code LIMIT_EXCEEDED}, 500 없음, 살아 있는 첨부는 100(Task 행 배타 잠금이
     * 경로를 가리지 않고 직렬화 — D-076). 이긴 것을 지워 99 로 되돌리고 {@value #RACE_ROUNDS}번 되풀이한다.
     */
    @Test
    @Tag("L-10")
    void theTaskAttachmentLimitHoldsAcrossTaskAndCommentUploadsUnderRace() throws Exception {
        String task = TaskApi.createTask(world.member, world.project, "첨부 100 경쟁");
        String viewerComment = CommentApi.createComment(world.viewer, task, "뷰어 댓글");
        String memberComment = CommentApi.createComment(world.member, task, "멤버 댓글");
        AttachmentApi.uploadToComment(world.viewer, viewerComment, "v-0.txt", Samples.text("v"));
        AttachmentApi.uploadToComment(world.member, memberComment, "m-0.txt", Samples.text("m"));
        for (int i = 0; i < 97; i++) {
            AttachmentApi.uploadToTask(world.member, task, "t-" + i + ".txt", Samples.text("t" + i));
        }
        assertThat(liveAttachments(task)).isEqualTo(99);
        for (int round = 0; round < RACE_ROUNDS; round++) {
            List<ApiResponse> responses = race(
                    () -> AttachmentApi.upload(world.member.browser(), AttachmentApi.taskAttachmentsPath(task),
                            "race-task.txt", Samples.text("a")),
                    () -> AttachmentApi.upload(world.viewer.browser(), commentAttachmentsPath(viewerComment),
                            "race-viewer.txt", Samples.text("b")),
                    () -> AttachmentApi.upload(world.member.browser(), commentAttachmentsPath(memberComment),
                            "race-member.txt", Samples.text("c")));
            assertThat(responses).as("round %d — 500 없음: %s", round, responses.stream().map(ApiResponse::body).toList())
                    .allSatisfy(response -> assertThat(response.status()).isLessThan(500));
            assertThat(responses).extracting(ApiResponse::status).as("round %d", round)
                    .containsExactlyInAnyOrder(201, 422, 422);
            assertThat(responses).filteredOn(response -> response.status() == 422).extracting(ApiResponse::code)
                    .containsOnly("LIMIT_EXCEEDED");
            assertThat(liveAttachments(task)).as("round %d — 상한 그대로", round).isEqualTo(100);
            int winner = responses.indexOf(responses.stream().filter(r -> r.status() == 201).findFirst().orElseThrow());
            RegisteredUser uploader = winner == 1 ? world.viewer : world.member;
            AttachmentApi.delete(uploader.browser(), responses.get(winner).json("$.id")).expectStatus(204);
            assertThat(liveAttachments(task)).isEqualTo(99);
        }
    }

    private static final int RACE_ROUNDS = 4;

    @SafeVarargs
    private List<ApiResponse> race(Callable<ApiResponse>... requests) throws Exception {
        CyclicBarrier barrier = new CyclicBarrier(requests.length);
        List<Future<ApiResponse>> futures = new ArrayList<>();
        for (Callable<ApiResponse> request : requests) {
            futures.add(pool.submit(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                return request.call();
            }));
        }
        List<ApiResponse> responses = new ArrayList<>();
        for (Future<ApiResponse> future : futures) {
            responses.add(future.get(90, TimeUnit.SECONDS));
        }
        return responses;
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder builder, String body) {
        return builder.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    /** 그 Task 의 댓글 행 전부(본문·version·수정·삭제)·첨부 행 수 — 거부 전후 비교용. */
    private Map<String, Object> state(String task, String comment) {
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("comments", jdbc.sql("""
                SELECT CAST(id AS CHAR) AS id, CAST(parent_comment_id AS CHAR) AS parent, CAST(author_id AS CHAR) AS author,
                       body, version, CAST(edited_at AS CHAR) AS edited, CAST(deleted_at AS CHAR) AS deleted
                  FROM task_comments WHERE task_id = :t ORDER BY id
                """).param("t", UUID.fromString(task)).query().listOfRows());
        state.put("attachments", jdbc.sql("SELECT COUNT(*) FROM attachments WHERE comment_id = :c")
                .param("c", UUID.fromString(comment)).query(Long.class).single());
        return state;
    }

    private long liveAttachments(String task) {
        return jdbc.sql("SELECT COUNT(*) FROM attachments WHERE task_id = :t AND deleted_at IS NULL")
                .param("t", UUID.fromString(task)).query(Long.class).single();
    }

    private static List<String> fieldErrors(ApiResponse response) {
        if (response.code() == null) {
            return List.of();
        }
        List<String> fields = response.json("$.fieldErrors[*].field");
        List<String> codes = response.json("$.fieldErrors[*].code");
        List<String> pairs = new ArrayList<>();
        for (int i = 0; i < fields.size(); i++) {
            pairs.add(fields.get(i) + ":" + codes.get(i));
        }
        return pairs;
    }

    private static String codePoints(String text) {
        StringBuilder hex = new StringBuilder("[");
        text.codePoints().limit(8).forEach(cp -> hex.append(String.format("U+%04X ", cp)));
        return hex.append(text.codePointCount(0, text.length()) > 8 ? "…]" : "]").toString();
    }
}
