package com.taskflow.security;

import static com.taskflow.support.api.ProjectWorld.createProject;
import static com.taskflow.support.api.ProjectWorld.createWorkspace;
import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import com.taskflow.collaboration.application.CommentSettings;
import com.taskflow.collaboration.application.JsonStringBytes;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.CommentApi;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.support.web.TestSupportController;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * 댓글 목록의 대댓글 바이트 응답 상한을 실제 HTTP(Tomcat, 무작위 포트)로 본다 (D-106 — P8-T01 요구사항 F4·AC4). 예산은 컨텍스트의
 * {@link CommentSettings} 빈 값 — 기본 {@value CommentSettings#DEFAULT_REPLY_PREVIEW_BYTES}바이트(1 MiB). 클래스 단위 설정 덮어쓰기가 없어
 * 다른 {@code RANDOM_PORT} 보안 테스트와 같은 캐시된 컨텍스트를 쓴다(testing-strategy E-7 — P8-FIX-B9). 고정물은 한 응답에 실릴 대댓글
 * 본문이 그 예산을 넘게 만든다(가장 비싼 대댓글 다섯의 스레드 넷만 1,200,000바이트). 64 KiB 경계의 자르는 모양은
 * {@code CommentQueryServiceByteBudgetTest} 가 본다.
 *
 * <ul>
 *   <li>응답에 실린 대댓글 본문의 바이트(응답 원문에서 그 본문이 JSON 으로 쓰인 그대로) 합 ≤ 예산. 각 본문은 앱의 {@code JsonMapper}(Spring MVC
 *       변환기가 쓰는 빈)가 쓰는 바이트 그대로 원문에 있고, 그 길이는 {@link JsonStringBytes} 의 값과 같다.</li>
 *   <li>자르는 모양: 들어가지 않는 첫 대댓글에서 그 스레드를 끊고(앞쪽부터 이어진 일부), 뒤 스레드는 남은 예산으로 작은 대댓글을 담고, 0건인
 *       스레드도 {@code replyCount} 는 전체 수. {@code listCommentReplies} 는 잘린 스레드의 대댓글을 전부 준다.</li>
 *   <li>요구사항 F4 의 문자 목록에서 도우미 = 앱의 매퍼. 짝 없는 서로게이트는 본문으로 저장될 수 없다(입력 계층이 400 으로 거부).</li>
 * </ul>
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ActiveProfiles(TestSupportController.PROFILE)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CommentReplyPreviewBudgetHttpSecurityTest extends IntegrationTest {

    /** 요구사항 F4 의 문자 목록(U+0001 · 줄바꿈 · 탭 · U+007F · 큰따옴표 · 백슬래시 · 슬래시 · ASCII · 한글 · 보조 평면 · U+2028). */
    private static final List<String> F4_CHARACTERS = List.of("\u0001", "\n", "\t", "\u007f", "\"", "\\", "/", "a", "Z",
            "한", "😀", " ");
    /** 가장 비싼 본문 — 10,000 코드 포인트 × 6바이트(U+0001 은 백슬래시-u 이스케이프) = 60,000. */
    private static final String WORST = "\u0001".repeat(10_000);
    /** 가장 비싼 본문 다섯(미리보기 수 = 기본 {@value CommentSettings#DEFAULT_REPLY_PREVIEW_SIZE}) — 스레드 하나에 300,000. */
    private static final String[] FIVE_WORST = Collections.nCopies(5, WORST).toArray(String[]::new);
    /** 첫 답글이 큰 스레드 C 의 첫 본문 — 10,000 코드 포인트 × 3바이트 = 30,000. */
    private static final String LARGE_HANGUL = "가".repeat(10_000);
    /** F4 의 문자를 모두 담은 본문(앞의 x 는 공백뿐인 본문이 되지 않게) — 한 번에 29바이트 × 100. */
    private static final String MIXED = ("x" + String.join("", F4_CHARACTERS)).repeat(100);

    @LocalServerPort
    int port;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JsonMapper jsonMapper;

    @Autowired
    CommentSettings settings;

    private RegisteredUser member;
    private String task;
    /** 스레드(최상위 댓글 ID, 페이지 순서) → 만든 대댓글 ID(작성순). */
    private final Map<String, List<String>> threads = new LinkedHashMap<>();
    /** 자르지 않았다면 한 응답에 실렸을 대댓글 본문 바이트 — 스레드마다 미리보기 수까지, 앱의 매퍼가 쓰는 길이(따옴표 제외). */
    private long uncut;

    @BeforeAll
    void createWorld() {
        member = new TestApi(mockMvc).register("p8t01-budget");
        String workspace = createWorkspace(member, "p8t01b W");
        String project = createProject(member, workspace, "p8t01b P");
        task = TaskApi.createTask(member, project, "p8t01 바이트 상한");
        // 예산 1,048,576
        thread("A1 가장 비싼 답글 다섯", FIVE_WORST);              // 300,000 다 들어감 → 남은 748,576
        thread("A2 가장 비싼 답글 다섯", FIVE_WORST);              // 300,000 → 남은 448,576
        thread("A3 가장 비싼 답글 다섯", FIVE_WORST);              // 300,000 → 남은 148,576
        thread("A4 가장 비싼 답글 다섯", FIVE_WORST);              // 둘 120,000 들어가고 셋째에서 끊김 → 남은 28,576
        thread("B 문자 목록", MIXED, "짧은 답글");                 // 2,900 + 13 → 남은 25,663
        thread("C 첫 답글이 큼", LARGE_HANGUL, "작은");            // 30,000 > 25,663 → 0건, 뒤의 작은 것도 없음
        thread("D 작은 답글", "작은 답글 하나", "작은 답글 둘");      // 남은 예산으로 둘 다
        thread("E 답글 없음");
    }

    @Test
    void theRepliesOfOneResponseCarryAtMostTheBudgetOfBodyBytes() {
        long budget = settings.replyPreviewBytes();
        assertThat(budget).as("전제: 공용 컨텍스트의 기본 예산(설정 덮어쓰기 없음)")
                .isEqualTo(CommentSettings.DEFAULT_REPLY_PREVIEW_BYTES);
        assertThat(uncut).as("전제: 고정물의 대댓글 본문이 한 응답에서 예산을 넘는다").isGreaterThan(budget)
                .isEqualTo(4 * 300_000 + 2_913 + 30_006 + 37);
        RealHttpBrowser.Response response = RealHttpBrowser.sameSessionAs(port, member.browser())
                .get(CommentApi.commentsPath(task) + "?size=100");
        assertThat(response.status()).as(response.abbreviated()).isEqualTo(200);
        String raw = response.text();
        List<Map<String, Object>> items = items(response);

        long carried = 0;
        SoftAssertions softly = new SoftAssertions();
        for (Map<String, Object> thread : items) {
            for (Map<String, Object> reply : replies(thread)) {
                String body = (String) reply.get("body");
                byte[] written = jsonMapper.writeValueAsBytes(body);
                String asWritten = new String(written, StandardCharsets.UTF_8);
                softly.assertThat(raw.contains("\"body\":" + asWritten)).as("본문이 매퍼가 쓴 그대로 응답 원문에 있다")
                        .isTrue();
                softly.assertThat(JsonStringBytes.of(body)).as("도우미 = 응답 원문의 바이트(따옴표 제외)")
                        .isEqualTo(written.length - 2L);
                carried += written.length - 2L;
            }
        }
        softly.assertAll();
        assertThat(carried).as("실린 대댓글 본문 바이트의 합 ≤ 예산").isLessThanOrEqualTo(budget)
                .as("예산이 실제로 걸렸다(A1~A3 다섯씩 + A4 의 앞 둘 + B 둘 + D 둘)")
                .isEqualTo(3 * 300_000 + 120_000 + 2_900 + 13 + 20 + 17);
        assertThat((long) raw.getBytes(StandardCharsets.UTF_8).length)
                .as("자르지 않았다면 대댓글 본문만 %d 바이트 — 응답 전체가 그보다 작다", uncut).isLessThan(uncut);
    }

    @Test
    void threadsAreCutAtTheFirstReplyThatDoesNotFitAndKeepTheirReplyCount() {
        List<Map<String, Object>> items = JsonPath.read(RealHttpBrowser.sameSessionAs(port, member.browser())
                .get(CommentApi.commentsPath(task) + "?size=100").text(), "$.items");
        List<String> parents = new ArrayList<>(threads.keySet());
        assertThat(items).extracting(thread -> thread.get("id")).as("최상위 전부, 페이지 순서").containsExactlyElementsOf(parents);
        SoftAssertions softly = new SoftAssertions();
        for (int a = 0; a < 3; a++) {
            softly.assertThat(CommentApi.replyIds(items.get(a))).as("A%d — 다섯 다 들어간다", a + 1)
                    .containsExactlyElementsOf(threads.get(parents.get(a)));
        }
        softly.assertThat(CommentApi.replyIds(items.get(3))).as("A4 — 셋째에서 끊긴 앞쪽 일부(둘)")
                .containsExactlyElementsOf(threads.get(parents.get(3)).subList(0, 2));
        softly.assertThat(CommentApi.replyIds(items.get(4))).as("B — 둘 다").containsExactlyElementsOf(threads.get(parents.get(4)));
        softly.assertThat(CommentApi.replyIds(items.get(5))).as("C — 0건(뒤의 작은 답글도 담지 않는다)").isEmpty();
        softly.assertThat(CommentApi.replyIds(items.get(6))).as("D — 뒤 스레드는 남은 예산으로")
                .containsExactlyElementsOf(threads.get(parents.get(6)));
        softly.assertThat(CommentApi.replyIds(items.get(7))).as("E").isEmpty();
        softly.assertThat(items).extracting(thread -> thread.get("replyCount")).as("replyCount 는 자르기 전 전체 수")
                .containsExactly(5, 5, 5, 5, 2, 2, 2, 0);
        softly.assertAll();
    }

    @Test
    void listCommentRepliesStillReturnsEveryReplyOfACutThread() {
        List<String> parents = new ArrayList<>(threads.keySet());
        Map<String, String> firstBodies = Map.of(parents.get(3), WORST, parents.get(5), LARGE_HANGUL);
        firstBodies.forEach((parent, firstBody) -> {
            RealHttpBrowser.Response page = RealHttpBrowser.sameSessionAs(port, member.browser())
                    .get(CommentApi.repliesPath(parent) + "?size=100");
            assertThat(page.status()).as(page.abbreviated()).isEqualTo(200);
            assertThat(JsonPath.<List<String>>read(page.text(), "$.items[*].id")).as("대댓글 목록에는 바이트 상한이 없다")
                    .containsExactlyElementsOf(threads.get(parent));
            assertThat(JsonPath.<String>read(page.text(), "$.items[0].body")).isEqualTo(firstBody);
        });
    }

    @Test
    void theHelperEqualsTheAppMapperForTheCharactersOfTheRequirement() {
        SoftAssertions softly = new SoftAssertions();
        for (String character : F4_CHARACTERS) {
            for (String text : List.of(character, character.repeat(10_000), "x" + character + "x")) {
                softly.assertThat(JsonStringBytes.of(text)).as("U+%04X × %d", character.codePointAt(0), text.length())
                        .isEqualTo(jsonMapper.writeValueAsBytes(text).length - 2L);
            }
        }
        softly.assertThat(JsonStringBytes.of(MIXED)).isEqualTo(jsonMapper.writeValueAsBytes(MIXED).length - 2L)
                .isEqualTo(2_900);
        softly.assertThat(JsonStringBytes.of(WORST)).isEqualTo(jsonMapper.writeValueAsBytes(WORST).length - 2L)
                .isEqualTo(60_000);
        softly.assertAll();
    }

    /** 짝 없는 서로게이트: 저장될 수 없다(입력 계층이 거부) — 도우미는 매퍼가 쓰는 것 이상으로 센다(매퍼가 쓰지 못하면 그것으로 충분하다). */
    @Test
    void unpairedSurrogatesCannotBeStoredAndAreNeverUndercounted() {
        String parent = threads.keySet().iterator().next();
        String json = "{\"body\":\"x\\ud83d\",\"parentCommentId\":\"" + parent + "\"}";
        RealHttpBrowser.Response refused = RealHttpBrowser.sameSessionAs(port, member.browser())
                .post(CommentApi.commentsPath(task), "application/json", true, json.getBytes(StandardCharsets.UTF_8));
        assertThat(refused.status()).as(refused.abbreviated()).isEqualTo(400);
        for (String lone : List.of("\ud83d", "\ude00", "x\ud83dx")) {
            long written;
            try {
                written = jsonMapper.writeValueAsBytes(lone).length - 2L;
            } catch (JacksonException e) {
                written = 0;
            }
            assertThat(JsonStringBytes.of(lone)).as("짝 없는 서로게이트 길이 %d", lone.length())
                    .isGreaterThanOrEqualTo(written);
        }
    }

    private void thread(String topBody, String... replyBodies) {
        String parent = CommentApi.createComment(member, task, topBody);
        List<String> ids = new ArrayList<>();
        for (String body : replyBodies) {
            if (ids.size() < settings.replyPreviewSize()) {
                uncut += jsonMapper.writeValueAsBytes(body).length - 2L;
            }
            ids.add(CommentApi.reply(member, task, parent, body));
        }
        threads.put(parent, ids);
    }

    /**
     * 응답의 {@code items} — 앱의 매퍼로 읽는다. JsonPath 의 기본 파서(json-smart, 관대 모드)는 이스케이프되지 않은 제어 문자(U+007F)를
     * 지우므로 본문 바이트를 셀 때는 쓰지 않는다.
     */
    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> items(RealHttpBrowser.Response response) {
        return (List<Map<String, Object>>) jsonMapper.readValue(response.body(), Map.class).get("items");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> replies(Map<String, Object> thread) {
        return (List<Map<String, Object>>) thread.get("replies");
    }
}
