package com.taskflow.performance;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.collaboration.domain.CommentPolicies;
import com.taskflow.performance.PerformanceSeed.ProjectTasks;
import com.taskflow.support.api.CommentApi;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.HttpCookie;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.UUID;
import java.util.function.Function;
import java.util.zip.GZIPInputStream;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;

/**
 * P8-T01 F6 — 응답 압축의 전송 바이트와 지연 (D-106). 판정 없는 기록이다: 같은 요청을 {@code Accept-Encoding} 없이와 {@code gzip} 으로
 * 보내 <b>전송 바이트</b>(선 위의 본문 — JDK {@link HttpClient} 는 스스로 풀지 않으므로 받은 본문 길이가 곧 전송 길이다), 풀린 바이트, p50·p95
 * (워밍업 {@value #WARMUP}회 뒤 순차 {@value #RUNS}회, 요청 직전 → 본문 끝)와 측정 앞뒤 load average 를 남긴다.
 *
 * <ul>
 *   <li>오퍼레이션: 활성 2,000 Task 프로젝트의 {@code getBoard}·{@code getTimeline}, 그리고 댓글 최악 경우 — 최상위 댓글 100개 × 대댓글 5개,
 *       본문 10,000 코드 포인트(한 번은 한글, 한 번은 JSON 이스케이프가 가장 긴 제어 문자 — 백슬래시 + {@code u00XX}, 6바이트), {@code listComments}
 *       {@code size=20} 과 {@code size=100}. 본문은 고정 시드의 난수다.</li>
 *   <li>{@link HttpBrowser} 는 요청 헤더를 붙이거나 응답 헤더를 돌려주지 않으므로 이 클래스는 자기 JDK 클라이언트를 쓴다({@link CookieManager}
 *       로 세션·{@code XSRF-TOKEN} 쿠키를 보관하고 로그인 POST 에 {@code X-XSRF-TOKEN} 헤더를 붙인다 — 인증·CSRF 우회 없음).</li>
 *   <li>gzip 응답마다 {@code Content-Encoding: gzip}·{@code 1f 8b} 를 보고, 마지막 응답을 풀어 압축 없는 응답과 바이트가 같은지 본다 —
 *       틀린 응답을 잰 수치가 아니게. 시간에는 클라이언트의 풀기가 들어가지 않는다(전송까지).</li>
 *   <li>다른 개발자가 같은 컴퓨터에서 빌드하는 중에도 잰다(load 를 기다리지 않는다 — 기록만). 서버 설정(압축 절·대댓글 미리보기 설정)은
 *       환경 줄에 남는다 — 첫 실행(압축만)과 둘째 실행(압축 + 바이트 예산)을 같은 클래스로 구분한다.</li>
 * </ul>
 */
@Tag("performance")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ResponseCompressionPerformanceTest extends PerformanceTestBase {

    private static final int WARMUP = 5;
    private static final int RUNS = 30;
    private static final int TOP_LEVEL_COMMENTS = 100;
    private static final int REPLIES_PER_COMMENT = 5;
    private static final int BODY_CODE_POINTS = CommentPolicies.MAX_BODY_LENGTH;
    private static final long FIXED_SEED = 20_261_114L;
    private static final List<String> CATEGORIES = List.of("NOT_STARTED", "IN_PROGRESS", "DONE", "CANCELLED");
    private static final List<String> PRIORITIES = List.of("NONE", "LOW", "MEDIUM", "HIGH", "URGENT");
    private static final Instant SEED_START = Instant.parse("2026-09-01T00:00:00Z");
    /** JSON 이 백슬래시 + {@code u00XX}(6바이트)로 쓰는 제어 문자 가운데 공백이 아닌 것({@code Texts.isBlankCodePoint} 밖 — 본문 검사를 지난다). */
    private static final int[] WORST_ESCAPING = {0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07, 0x0E, 0x0F, 0x10, 0x11, 0x12,
            0x13, 0x14, 0x15, 0x16, 0x17, 0x18, 0x19, 0x1A, 0x1B};

    @Autowired
    Environment environment;

    private RegisteredUser owner;
    private String boardProject;
    private String koreanTask;
    private String controlTask;
    private WireClient client;
    private final SoftAssertions checks = new SoftAssertions();

    @BeforeAll
    void seedEverythingBeforeMeasuring() {
        report = new PerformanceReport(getClass().getSimpleName(), "응답 압축 — 전송 바이트·지연, gzip 없음/있음 (P8-T01 F6)");
        report.environment(PerformanceEnvironment.describe(jdbcTemplate));
        report.environment(List.of(
                "서버 압축 절: enabled=" + setting("server.compression.enabled") + " · mime-types="
                        + setting("server.compression.mime-types") + " · min-response-size="
                        + setting("server.compression.min-response-size"),
                "대댓글 미리보기: reply-preview-size=" + setting("taskflow.collaboration.reply-preview-size")
                        + " · reply-preview-bytes=" + setting("taskflow.collaboration.reply-preview-bytes"),
                "측정 시작 load(1/5/15분): " + loadText(LoadAverage.read())));
        long started = System.nanoTime();
        TestApi api = new TestApi(mockMvc);
        owner = api.register("perf-gzip-owner", "ko", "압축 측정자");
        String workspace = ProjectWorld.createWorkspace(owner, "압축 성능 W");
        boardProject = ProjectWorld.createProject(owner, workspace, "압축 대표 2,000");
        String commentProject = ProjectWorld.createProject(owner, workspace, "압축 댓글 최악");
        Random random = new Random(FIXED_SEED);
        int active = seedBoardProject(UUID.fromString(boardProject), random);
        koreanTask = TaskApi.createTask(owner, commentProject, "댓글 최악 — 한글 본문");
        controlTask = TaskApi.createTask(owner, commentProject, "댓글 최악 — 제어 문자 본문");
        seedComments(koreanTask, random, ResponseCompressionPerformanceTest::hangul);
        seedComments(controlTask, random, ResponseCompressionPerformanceTest::worstEscaping);
        seed().analyze();
        report.seed(String.format(Locale.ROOT, "%s: 활성 %,d Task (하위 200) — SQL 배치", "압축 대표 2,000", active));
        report.seed(String.format(Locale.ROOT, "댓글 최악: Task 2개 × 최상위 %d × 대댓글 %d, 본문 %,d 코드 포인트(한글 U+AC00~U+D7A3 /"
                        + " 제어 문자 %d종), 고정 시드 %d — 공개 API", TOP_LEVEL_COMMENTS, REPLIES_PER_COMMENT, BODY_CODE_POINTS,
                WORST_ESCAPING.length, FIXED_SEED));
        report.seed(String.format(Locale.ROOT, "합계: tasks %,d행 · task_comments %,d행 — 시드 %.1f s",
                seed().count("SELECT COUNT(*) FROM tasks"), seed().count("SELECT COUNT(*) FROM task_comments"),
                (System.nanoTime() - started) / 1e9));
        client = WireClient.loggedIn(port, owner);
    }

    @AfterAll
    void writeReport() {
        if (report != null) {
            report.write();
        }
    }

    @Test
    @Order(1)
    void boardAndTimelineOfA2000ActiveTaskProject() {
        table("기록 — 활성 2,000 Task: getBoard · getTimeline");
        measurePair("getBoard", TaskApi.boardPath(boardProject));
        measurePair("getTimeline", TaskApi.timelinePath(boardProject));
        checks.assertAll();
    }

    @Test
    @Order(2)
    void commentWorstCaseKoreanAndControlCharacterBodies() {
        table("기록 — 댓글 최악: 최상위 100 × 대댓글 5, 본문 10,000 코드 포인트");
        for (int size : new int[] {20, 100}) {
            measurePair("listComments 한글 size=" + size, CommentApi.commentsPath(koreanTask) + "?size=" + size);
        }
        for (int size : new int[] {20, 100}) {
            measurePair("listComments 제어 문자 size=" + size, CommentApi.commentsPath(controlTask) + "?size=" + size);
        }
        checks.assertAll();
    }

    // ── 측정 ─────────────────────────────────────────────────────────────────────

    private void table(String heading) {
        report.table(heading, "오퍼레이션", "Accept-Encoding", "회수(워밍업+측정)", "전송 B", "풀린 B", "전송/풀린",
                "Content-Encoding", "Vary", "p50 ms", "p95 ms", "최대 ms", "시작 · load 1/5/15 전 → 후", "확인");
    }

    /** 압축 없이 한 묶음, gzip 으로 한 묶음 — 같은 경로. */
    private void measurePair(String operation, String path) {
        Batch identity = batch(path, false);
        Batch gzip = batch(path, true);
        byte[] plain = identity.last().body();
        byte[] unzipped = gunzip(gzip.last().body());
        boolean same = Arrays.equals(plain, unzipped);
        checks.assertThat(identity.last().header("Content-Encoding")).as("%s — 압축 없음", operation).isEqualTo("-");
        checks.assertThat(gzip.last().header("Content-Encoding")).as("%s — gzip", operation).isEqualTo("gzip");
        checks.assertThat(same).as("%s — 풀면 압축 없는 응답과 같은 바이트", operation).isTrue();
        row(operation, "없음", identity, plain.length, "기준");
        row(operation, "gzip", gzip, unzipped.length, same ? "풀면 압축 없는 응답과 같은 바이트" : "풀린 본문이 다르다");
    }

    private void row(String operation, String encoding, Batch batch, long decoded, String check) {
        Latency latency = batch.latency();
        long wire = batch.last().body().length;
        report.row(operation, encoding, WARMUP + "+" + latency.runs(), PerformanceReport.number(wire),
                PerformanceReport.number(decoded), String.format(Locale.ROOT, "%.3f", wire / (double) decoded),
                batch.last().header("Content-Encoding"), batch.last().header("Vary"), PerformanceReport.ms(latency.p50()),
                PerformanceReport.ms(latency.p95()), PerformanceReport.ms(latency.max()),
                batch.startedAt() + " · " + loadText(batch.loadBefore()) + " → " + loadText(batch.loadAfter()), check);
    }

    /** 워밍업 뒤 순차 측정 — 모든 응답이 200 이고, gzip 묶음은 모든 응답이 {@code 1f 8b} 로 시작한다(load 는 기다리지 않고 기록만). */
    private Batch batch(String path, boolean gzip) {
        LoadAverage before = LoadAverage.read();
        System.gc();
        String startedAt = PerformanceEnvironment.clock();
        long[] nanos = new long[RUNS];
        Wire last = null;
        for (int i = 0; i < WARMUP + RUNS; i++) {
            Wire response = client.get(path, gzip).expect(200);
            if (gzip && !response.startsWithGzipMagic()) {
                throw new AssertionError(response.request() + " — gzip 요청인데 본문이 1f 8b 로 시작하지 않는다");
            }
            if (i >= WARMUP) {
                nanos[i - WARMUP] = response.nanos();
            }
            last = response;
        }
        return new Batch(Latency.of(nanos), last, before, LoadAverage.read(), startedAt);
    }

    private record Batch(Latency latency, Wire last, LoadAverage loadBefore, LoadAverage loadAfter, String startedAt) {
    }

    // ── 시드 ─────────────────────────────────────────────────────────────────────

    /** 활성 2,000 Task(최상위 1,800 + 하위 200 — 부모는 앞 50개), 상태 4종·우선순위 5종·일정 섞임·담당 측정자 또는 미배정. */
    private int seedBoardProject(UUID projectId, Random random) {
        ProjectTasks tasks = seed().project(projectId, owner.id(), SEED_START);
        List<String> pool = new ArrayList<>();
        int[] counts = {600, 511, 778, 111};
        for (int c = 0; c < CATEGORIES.size(); c++) {
            pool.addAll(Collections.nCopies(counts[c], CATEGORIES.get(c)));
        }
        Collections.shuffle(pool, random);
        int subtasks = 200;
        int top = pool.size() - subtasks;
        List<PerformanceSeed.TaskRow> parents = new ArrayList<>();
        for (int i = 0; i < top; i++) {
            PerformanceSeed.TaskRow row = addTask(tasks, pool.get(i), null, "압축 업무 %05d".formatted(i), random);
            if (parents.size() < 50) {
                parents.add(row);
            }
        }
        for (int j = 0; j < subtasks; j++) {
            addTask(tasks, pool.get(top + j), parents.get(j % parents.size()).id(), "압축 하위 업무 %05d".formatted(j),
                    random);
        }
        tasks.insert();
        int active = (int) seed().count("SELECT COUNT(*) FROM tasks WHERE project_id = ? AND archived_at IS NULL", projectId);
        assertThat(active).as("시드 — 활성 수").isEqualTo(pool.size());
        return active;
    }

    private PerformanceSeed.TaskRow addTask(ProjectTasks tasks, String category, UUID parentId, String title,
            Random random) {
        LocalDate start = null;
        LocalDate due = null;
        double draw = random.nextDouble();
        LocalDate today = today();
        if (draw < 0.65) {
            start = today.minusDays(60).plusDays(random.nextInt(121));
            due = start.plusDays(random.nextInt(31));
        } else if (draw < 0.75) {
            due = today.minusDays(30).plusDays(random.nextInt(61));
        } else if (draw < 0.80) {
            start = today.minusDays(30).plusDays(random.nextInt(61));
        }
        UUID assignee = random.nextDouble() < 0.4 ? owner.id() : null;
        return tasks.add(category, parentId, title, assignee, PRIORITIES.get(random.nextInt(PRIORITIES.size())), start, due,
                null);
    }

    private void seedComments(String task, Random random, Function<Random, String> body) {
        for (int i = 0; i < TOP_LEVEL_COMMENTS; i++) {
            String parent = CommentApi.createComment(owner, task, body.apply(random));
            for (int r = 0; r < REPLIES_PER_COMMENT; r++) {
                CommentApi.reply(owner, task, parent, body.apply(random));
            }
        }
    }

    private static String hangul(Random random) {
        StringBuilder text = new StringBuilder(BODY_CODE_POINTS);
        for (int i = 0; i < BODY_CODE_POINTS; i++) {
            text.append((char) (0xAC00 + random.nextInt(0xD7A3 - 0xAC00 + 1)));
        }
        return text.toString();
    }

    private static String worstEscaping(Random random) {
        StringBuilder text = new StringBuilder(BODY_CODE_POINTS);
        for (int i = 0; i < BODY_CODE_POINTS; i++) {
            text.append((char) WORST_ESCAPING[random.nextInt(WORST_ESCAPING.length)]);
        }
        return text.toString();
    }

    // ── 도움 ─────────────────────────────────────────────────────────────────────

    private String setting(String key) {
        String value = environment.getProperty(key);
        return value == null ? "(없음)" : value;
    }

    private static String loadText(LoadAverage load) {
        return String.format(Locale.ROOT, "%.2f %.2f %.2f", load.one(), load.five(), load.fifteen());
    }

    private static byte[] gunzip(byte[] body) {
        try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(body))) {
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * 이 클래스의 실제 HTTP 클라이언트 — JDK {@link HttpClient}(HTTP/1.1, 연결 재사용, 응답을 풀지 않는다) + {@link CookieManager}. 로그인은
     * 실제 {@code GET /auth/csrf} → {@code POST /auth/login}({@code X-XSRF-TOKEN}) → {@code GET /auth/csrf} 다.
     */
    private static final class WireClient {

        private final CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
        private final HttpClient http;
        private final String base;

        private WireClient(int port) {
            this.http = HttpClient.newBuilder()
                    .version(HttpClient.Version.HTTP_1_1)
                    .connectTimeout(Duration.ofSeconds(10))
                    .followRedirects(HttpClient.Redirect.NEVER)
                    .cookieHandler(cookies)
                    .build();
            this.base = "http://localhost:" + port;
        }

        static WireClient loggedIn(int port, RegisteredUser user) {
            WireClient client = new WireClient(port);
            client.get("/api/v1/auth/csrf", false).expect(200);
            client.postJson("/api/v1/auth/login",
                    "{\"email\":\"" + user.email() + "\",\"password\":\"" + user.password() + "\"}").expect(200);
            if (client.cookie(HttpBrowser.SESSION_COOKIE) == null) {
                throw new IllegalStateException("로그인 응답 뒤 세션 쿠키가 없다");
            }
            client.get("/api/v1/auth/csrf", false).expect(200);
            return client;
        }

        Wire get(String path, boolean gzip) {
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(base + path)).GET();
            if (gzip) {
                builder.header("Accept-Encoding", "gzip");
            }
            return send(builder);
        }

        private Wire postJson(String path, String json) {
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(base + path))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8));
            String token = cookie(HttpBrowser.CSRF_COOKIE);
            if (token != null) {
                builder.header(HttpBrowser.CSRF_HEADER, token);
            }
            return send(builder);
        }

        private String cookie(String name) {
            return cookies.getCookieStore().getCookies().stream().filter(cookie -> cookie.getName().equals(name))
                    .map(HttpCookie::getValue).reduce((first, second) -> second).orElse(null);
        }

        private Wire send(HttpRequest.Builder builder) {
            HttpRequest request = builder.timeout(Duration.ofMinutes(3)).build();
            try {
                long start = System.nanoTime();
                HttpResponse<byte[]> response = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
                long elapsed = System.nanoTime() - start;
                return new Wire(request.method() + " " + request.uri().getRawPath()
                        + (request.uri().getRawQuery() == null ? "" : "?" + request.uri().getRawQuery()),
                        response.statusCode(), response.headers(), response.body(), elapsed);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
    }

    /** 응답 하나 — 본문은 선 위의 바이트 그대로(풀지 않았다). */
    private record Wire(String request, int status, HttpHeaders headers, byte[] body, long nanos) {

        Wire expect(int expected) {
            if (status != expected) {
                throw new AssertionError(request + " → " + status + " (기대 " + expected + ")");
            }
            return this;
        }

        String header(String name) {
            List<String> values = headers.allValues(name);
            return values.isEmpty() ? "-" : String.join(", ", values);
        }

        boolean startsWithGzipMagic() {
            return body.length >= 2 && (body[0] & 0xFF) == 0x1f && (body[1] & 0xFF) == 0x8b;
        }
    }
}
