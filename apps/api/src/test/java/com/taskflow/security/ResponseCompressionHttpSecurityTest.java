package com.taskflow.security;

import static com.taskflow.support.api.ProjectWorld.createProject;
import static com.taskflow.support.api.ProjectWorld.createWorkspace;
import static java.nio.charset.StandardCharsets.ISO_8859_1;
import static java.nio.charset.StandardCharsets.US_ASCII;
import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.AttachmentApi;
import com.taskflow.support.api.AttachmentApi.Samples;
import com.taskflow.support.api.Client;
import com.taskflow.support.api.CommentApi;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.support.web.TestSupportController;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.HttpCookie;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.StringJoiner;
import java.util.UUID;
import java.util.zip.CRC32;
import java.util.zip.GZIPInputStream;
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
 * P8-T01 (D-106) — 응답 압축을 실제 Tomcat 11.0.27 에서 고정한다({@code server.compression}: {@code application/json}·
 * {@code application/problem+json}, {@code min-response-size} 2KB).
 *
 * <ul>
 *   <li><b>AC1</b>: {@code Accept-Encoding: gzip} 이면 2 KB 를 넘는 JSON 성공 응답과 MVC 가 만든 problem+json(404·400)이
 *       {@code Content-Encoding: gzip} 이고 본문이 {@code 1f 8b} 로 시작하며, 풀면 같은 요청의 압축 없는 응답과 같은 JSON 이다(요청마다 다른
 *       {@code traceId}·{@code instance} 제외). {@code Vary} 에 {@code accept-encoding} 이 있다. 보내지 않으면 아무것도 인코딩하지 않는다.</li>
 *   <li><b>AC2</b>: 첨부 본문(텍스트 다운로드·PNG 다운로드·PNG 미리보기 — 2 KB 보다 커서 크기가 아니라 mime 목록이 빼는 것을 본다)은
 *       바이트·{@code Content-Length} 그대로다. {@code GET /api/v1/auth/csrf} 는 {@code Accept-Encoding: gzip} 에도 {@code TE: gzip} 에도
 *       압축되지 않고(BREACH 겹방어 — 장치는 제외 필터가 아니라 Tomcat 의 크기 규칙이다: 처리기가 본문 객체를 바로 반환해 선언되는
 *       {@code Content-Length} 76 이 {@code min-response-size} 2 KB 아래라서 압축을 거절한다), {@code Content-Length} 가 본문 길이이고, 본문의
 *       토큰은 {@code XSRF-TOKEN} 쿠키와 같으며, {@code Set-Cookie} 이름과 보안 헤더는 {@code Accept-Encoding: gzip} 을 보낸 응답과 보내지 않은
 *       응답이 같다(보안 헤더는 다른 JSON 응답 — 로그인 {@code /auth/me} — 과도 같다). 퍼센트 인코딩한 csrf 경로는 핸들러에 닿지
 *       않거나 압축 없이 답한다.</li>
 * </ul>
 * {@code TE} 는 JDK 클라이언트가 응답의 {@code Transfer-Encoding: gzip} 을 풀지 못하므로 소켓으로 보낸다(대조: 같은 소켓 요청이 다른 JSON
 * 경로에서는 {@code Transfer-Encoding: gzip} 을 받는다 — 탐침이 볼 수 있는 것을 보는지). 토큰·쿠키 값은 출력하지 않는다(길이만).
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ActiveProfiles(TestSupportController.PROFILE)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ResponseCompressionHttpSecurityTest extends IntegrationTest {

    private static final String CSRF = "/api/v1/auth/csrf";
    private static final String ME = "/api/v1/auth/me";
    private static final Map<String, String> GZIP = Map.of("Accept-Encoding", "gzip");
    /** 보안 체인이 붙이는 헤더 — {@code Accept-Encoding: gzip} 이 있든 없든 같아야 한다(HSTS 는 HTTP 라 없다 — 없음도 같아야 한다). */
    private static final List<String> SECURITY_HEADERS = List.of("Cache-Control", "Pragma", "Expires",
            "X-Content-Type-Options", "X-Frame-Options", "X-XSS-Protection", "Strict-Transport-Security",
            "Cross-Origin-Resource-Policy");
    /** 첫 측정(F1a)에서 본 비로그인 첫 {@code GET /auth/csrf} 의 {@code Set-Cookie} 이름 — {@code Accept-Encoding: gzip} 이 있든 없든 같다. */
    private static final List<String> FRESH_CSRF_SET_COOKIE_NAMES = List.of(Client.CSRF_COOKIE);

    @LocalServerPort
    int port;

    @Autowired
    MockMvc mockMvc;

    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NEVER).build();

    private RegisteredUser member;
    private String task;
    private byte[] text;
    private byte[] png;
    private String textAttachment;
    private String pngAttachment;

    @BeforeAll
    void createWorld() {
        member = new TestApi(mockMvc).register("p8t01-gzip");
        String workspace = createWorkspace(member, "p8t01 W");
        String project = createProject(member, workspace, "p8t01 P");
        task = TaskApi.createTask(member, project, "p8t01 압축 대상");
        CommentApi.createComment(member, task, "p8t01 큰 JSON " + "가나다 abc ".repeat(400));
        text = Samples.text("p8t01 첨부 텍스트 — 압축 목록 밖(text/plain)\n".repeat(120));
        png = pngWithTextChunk(4096);
        textAttachment = AttachmentApi.uploadToTask(member, task, "p8t01.txt", text);
        pngAttachment = AttachmentApi.uploadToTask(member, task, "p8t01.png", png);
    }

    // ── AC1 ─────────────────────────────────────────────────────────────────────────

    @Test
    void jsonSuccessAboveTwoKilobytesIsGzippedAndEqualsTheIdentityResponse() {
        RealHttpBrowser session = RealHttpBrowser.sameSessionAs(port, member.browser());
        String path = CommentApi.commentsPath(task);
        RealHttpBrowser.Response identity = session.get(path);
        RealHttpBrowser.Response gzipped = session.get(path, GZIP);
        SoftAssertions softly = new SoftAssertions();
        softly.assertThat(identity.status()).as(identity.toString()).isEqualTo(200);
        softly.assertThat(identity.body().length).as("압축 없는 본문 > 2 KB").isGreaterThan(2048);
        softly.assertThat(identity.all("Content-Encoding")).as("압축 없음").isEmpty();
        softly.assertThat(gzipped.status()).isEqualTo(200);
        softly.assertThat(gzipped.all("Content-Encoding")).containsExactly("gzip");
        softly.assertThat(startsWithGzipMagic(gzipped.body())).as("본문이 1f 8b 로 시작").isTrue();
        softly.assertThat(vary(gzipped)).as("Vary").contains("accept-encoding");
        softly.assertAll();
        assertThat(JsonPath.<Object>read(new String(gunzip(gzipped.body()), StandardCharsets.UTF_8), "$"))
                .as("풀면 압축 없는 응답과 같은 JSON").isEqualTo(JsonPath.read(identity.text(), "$"));
    }

    @Test
    void mvcProblemJsonIsGzippedAndEqualsTheIdentityProblem() {
        RealHttpBrowser session = RealHttpBrowser.sameSessionAs(port, member.browser());
        Map<String, String> paths = new LinkedHashMap<>();
        paths.put("404 없는 프로젝트", "/api/v1/projects/" + UUID.randomUUID());
        paths.put("400 size 범위 밖", CommentApi.commentsPath(task) + "?size=101");
        Map<String, Integer> statuses = Map.of("404 없는 프로젝트", 404, "400 size 범위 밖", 400);
        SoftAssertions softly = new SoftAssertions();
        paths.forEach((label, path) -> {
            RealHttpBrowser.Response identity = session.get(path);
            RealHttpBrowser.Response gzipped = session.get(path, GZIP);
            softly.assertThat(identity.status()).as("%s — %s", label, identity).isEqualTo(statuses.get(label));
            softly.assertThat(identity.isProblem()).as("%s — problem+json", label).isTrue();
            softly.assertThat(identity.all("Content-Encoding")).as("%s — 압축 없음", label).isEmpty();
            softly.assertThat(gzipped.status()).as(label).isEqualTo(statuses.get(label));
            softly.assertThat(gzipped.all("Content-Encoding")).as("%s — gzip", label).containsExactly("gzip");
            softly.assertThat(startsWithGzipMagic(gzipped.body())).as("%s — 1f 8b", label).isTrue();
            softly.assertThat(vary(gzipped)).as("%s — Vary", label).contains("accept-encoding");
            if (startsWithGzipMagic(gzipped.body())) {
                RealHttpBrowser.Response unzipped = new RealHttpBrowser.Response(gzipped.request(), gzipped.status(),
                        gzipped.headers(), gunzip(gzipped.body()));
                softly.assertThat(unzipped.problemWithoutTraceAndInstance()).as("%s — 풀면 같은 problem", label)
                        .isNotEmpty().isEqualTo(identity.problemWithoutTraceAndInstance());
            }
        });
        softly.assertAll();
    }

    @Test
    void withoutAcceptEncodingNothingIsEncoded() {
        RealHttpBrowser session = RealHttpBrowser.sameSessionAs(port, member.browser());
        RealHttpBrowser anonymous = RealHttpBrowser.anonymous(port);
        Map<String, RealHttpBrowser.Response> responses = new LinkedHashMap<>();
        responses.put("작은 JSON /auth/me", session.get(ME));
        responses.put("큰 JSON 댓글 목록", session.get(CommentApi.commentsPath(task)));
        responses.put("MVC 404", session.get("/api/v1/projects/" + UUID.randomUUID()));
        responses.put("보안 401", anonymous.get(ME));
        responses.put("csrf", anonymous.get(CSRF));
        SoftAssertions softly = new SoftAssertions();
        responses.forEach((label, response) -> {
            softly.assertThat(response.all("Content-Encoding")).as("%s — %s", label, response).isEmpty();
            softly.assertThat(response.all("Transfer-Encoding")).as(label).noneMatch(value -> value.contains("gzip"));
            softly.assertThat(startsWithGzipMagic(response.body())).as("%s — 평문", label).isFalse();
        });
        softly.assertAll();
    }

    // ── AC2 ─────────────────────────────────────────────────────────────────────────

    @Test
    void attachmentBodiesAreNotCompressedAndKeepTheirExactBytesAndLength() {
        RealHttpBrowser session = RealHttpBrowser.sameSessionAs(port, member.browser());
        Map<String, RealHttpBrowser.Response> responses = new LinkedHashMap<>();
        responses.put("텍스트 다운로드", session.get(AttachmentApi.downloadPath(textAttachment), GZIP));
        responses.put("PNG 다운로드", session.get(AttachmentApi.downloadPath(pngAttachment), GZIP));
        responses.put("PNG 미리보기", session.get(AttachmentApi.previewPath(pngAttachment), GZIP));
        Map<String, byte[]> expected = Map.of("텍스트 다운로드", text, "PNG 다운로드", png, "PNG 미리보기", png);
        SoftAssertions softly = new SoftAssertions();
        responses.forEach((label, response) -> {
            byte[] bytes = expected.get(label);
            softly.assertThat(bytes.length).as("%s — 표본이 2 KB 보다 크다(크기 아닌 mime 으로 빠지는 것을 본다)", label)
                    .isGreaterThan(2048);
            softly.assertThat(response.status()).as("%s — %s", label, response.request()).isEqualTo(200);
            softly.assertThat(response.all("Content-Encoding")).as("%s — 압축 없음", label).isEmpty();
            softly.assertThat(response.all("Transfer-Encoding")).as(label).noneMatch(value -> value.contains("gzip"));
            softly.assertThat(response.body()).as("%s — 바이트 그대로", label).isEqualTo(bytes);
            softly.assertThat(response.first("Content-Length")).as("%s — Content-Length", label)
                    .isEqualTo(String.valueOf(bytes.length));
        });
        softly.assertAll();
    }

    @Test
    void csrfTokenResponseIsNotCompressedForAcceptEncodingGzip() {
        RealHttpBrowser.Response fresh = fresh(CSRF, GZIP);
        RealHttpBrowser.Response freshIdentity = fresh(CSRF, Map.of());
        RealHttpBrowser.Response baseline = RealHttpBrowser.sameSessionAs(port, member.browser()).get(ME, GZIP);
        SoftAssertions softly = new SoftAssertions();
        softly.assertThat(fresh.status()).isEqualTo(200);
        softly.assertThat(fresh.all("Content-Encoding")).as("csrf — Content-Encoding 없음").isEmpty();
        softly.assertThat(startsWithGzipMagic(fresh.body())).as("csrf — 평문 본문").isFalse();
        softly.assertThat(fresh.first("Content-Length")).as("csrf — Content-Length = 본문 길이")
                .isEqualTo(String.valueOf(fresh.body().length));
        softly.assertThat(fresh.all("Transfer-Encoding")).as("csrf — chunked 아님").isEmpty();
        softly.assertThat(setCookieNames(fresh)).as("csrf — Set-Cookie 이름(Accept-Encoding 없는 응답과 같다)")
                .containsExactlyElementsOf(FRESH_CSRF_SET_COOKIE_NAMES);
        softly.assertThat(setCookieNames(freshIdentity)).as("대조 — Accept-Encoding 없는 첫 csrf")
                .containsExactlyElementsOf(FRESH_CSRF_SET_COOKIE_NAMES);
        softly.assertThat(fresh.isProblem()).isFalse();
        if (fresh.status() == 200 && !startsWithGzipMagic(fresh.body())) {
            softly.assertThat(fresh.<String>json("$.token")).as("본문 토큰 = XSRF-TOKEN 쿠키")
                    .isNotBlank().isEqualTo(setCookieValue(fresh, Client.CSRF_COOKIE));
        }
        softly.assertThat(securityHeaders(fresh)).as("csrf 의 보안 헤더 = 다른 JSON 응답(로그인 /auth/me)의 보안 헤더")
                .isEqualTo(securityHeaders(baseline));
        softly.assertThat(securityHeaders(fresh)).as("Accept-Encoding 과 무관").isEqualTo(securityHeaders(freshIdentity));
        softly.assertThat(securityHeaders(fresh).get("X-Content-Type-Options")).containsExactly("nosniff");

        RealHttpBrowser session = RealHttpBrowser.sameSessionAs(port, member.browser());
        RealHttpBrowser.Response loggedIn = session.get(CSRF, GZIP);
        softly.assertThat(loggedIn.status()).isEqualTo(200);
        softly.assertThat(loggedIn.all("Content-Encoding")).as("로그인 csrf — 압축 없음").isEmpty();
        softly.assertThat(loggedIn.first("Content-Length")).as("로그인 csrf — Content-Length")
                .isEqualTo(String.valueOf(loggedIn.body().length));
        if (!startsWithGzipMagic(loggedIn.body())) {
            softly.assertThat(loggedIn.<String>json("$.token")).as("로그인 csrf — 본문 토큰 = 쿠키")
                    .isEqualTo(session.csrfToken());
        }
        softly.assertAll();
    }

    @Test
    void csrfTokenResponseHasNoTransferEncodingGzipForTe() {
        RawResponse csrf = raw(CSRF, Map.of("TE", "gzip", "Accept-Encoding", "gzip"));
        RawResponse control = raw(CommentApi.commentsPath(task),
                Map.of("TE", "gzip", "Cookie", cookieHeader(member.browser().cookies())));
        SoftAssertions softly = new SoftAssertions();
        softly.assertThat(control.status()).as("대조 — 로그인 큰 JSON listComments").isEqualTo(200);
        softly.assertThat(control.all("transfer-encoding")).as("대조 — 탐침은 Transfer-Encoding: gzip 을 본다")
                .anyMatch(value -> value.toLowerCase(Locale.ROOT).contains("gzip"));
        softly.assertThat(csrf.status()).isEqualTo(200);
        softly.assertThat(csrf.all("transfer-encoding")).as("csrf — Transfer-Encoding: gzip 없음")
                .noneMatch(value -> value.toLowerCase(Locale.ROOT).contains("gzip"));
        softly.assertThat(csrf.all("content-encoding")).as("csrf — Content-Encoding 없음").isEmpty();
        softly.assertThat(csrf.all("content-length")).as("csrf — Content-Length = 본문 길이")
                .containsExactly(String.valueOf(csrf.body().length));
        softly.assertAll();
    }

    /**
     * MVC 의 {@code PathPattern} 은 조각을 디코딩해 맞추므로 {@code %63srf} 같은 모양이 csrf 핸들러에 닿을 수 있다 — 닿으면 압축 없이,
     * 닿지 않으면(200 아님) 토큰이 없다. 어느 쪽이든 본문에 토큰이 gzip 으로 실리지 않는다.
     */
    @Test
    void percentEncodedCsrfPathsAreNotRoutedToTheHandlerOrAnsweredUncompressed() {
        List<String> variants = List.of("/api/v1/auth/%63srf", "/api/v1/auth/%63%73%72%66", "/api/v1/%61uth/csrf",
                "/api/%761/auth/csrf", "/api/v1/auth/c%73rf", "/%61pi/v1/auth/csrf", "/api/v1/auth/csrf/",
                "/api/v1/auth/CSRF");
        SoftAssertions softly = new SoftAssertions();
        int routed = 0;
        for (String variant : variants) {
            RealHttpBrowser.Response response = fresh(variant, GZIP);
            if (response.status() == 200) {
                routed++;
                softly.assertThat(response.all("Content-Encoding")).as("%s — 핸들러에 닿으면 압축 없음", variant).isEmpty();
                softly.assertThat(response.first("Content-Length")).as("%s — Content-Length", variant)
                        .isEqualTo(String.valueOf(response.body().length));
            } else {
                softly.assertThat(response.body().length == 0 || !new String(response.body(), ISO_8859_1)
                        .contains("\"token\"")).as("%s — 닿지 않으면 토큰 없음", variant).isTrue();
            }
        }
        softly.assertThat(routed).as("기록 — 핸들러에 닿은 인코딩 모양 수(%%63srf 는 닿는다 — MVC 가 디코딩해 맞춘다)")
                .isGreaterThanOrEqualTo(0);
        softly.assertAll();
    }

    // ── 첫 측정(F1a) 표 — 헤더 기록. 단언은 상태 코드뿐(표는 progress.md 로 옮긴다) ──────────────────────────

    @Test
    void headerTableOfTheMeasuredResponses() {
        RealHttpBrowser session = RealHttpBrowser.sameSessionAs(port, member.browser());
        Map<String, String> sessionPaths = new LinkedHashMap<>();
        sessionPaths.put("작은 JSON GET /auth/me", ME);
        sessionPaths.put("큰 JSON GET listComments", CommentApi.commentsPath(task));
        sessionPaths.put("MVC 404 problem", "/api/v1/projects/" + UUID.randomUUID());
        sessionPaths.put("MVC 400 problem", CommentApi.commentsPath(task) + "?size=101");
        sessionPaths.put("첨부 다운로드 텍스트", AttachmentApi.downloadPath(textAttachment));
        sessionPaths.put("첨부 다운로드 PNG", AttachmentApi.downloadPath(pngAttachment));
        sessionPaths.put("첨부 미리보기 PNG", AttachmentApi.previewPath(pngAttachment));
        sessionPaths.put("로그인 csrf", CSRF);
        StringBuilder table = new StringBuilder("\nP8T01-TABLE-BEGIN\n")
                .append("| probe | Accept-Encoding | status | Content-Encoding | Content-Length | Transfer-Encoding | Vary | body bytes |\n")
                .append("|---|---|---|---|---|---|---|---|\n");
        for (boolean gzip : new boolean[] {false, true}) {
            Map<String, String> headers = gzip ? GZIP : Map.of();
            row(table, "비로그인 첫 csrf", gzip, fresh(CSRF, headers));
            row(table, "보안 401 GET /auth/me", gzip, fresh(ME, headers));
            row(table, "보안 403 POST 토큰 없음", gzip,
                    RealHttpBrowser.sameSessionAs(port, member.browser()).send("POST", "/api/v1/auth/logout", headers,
                            null, false));
            sessionPaths.forEach((label, path) -> row(table, label, gzip, session.get(path, headers)));
        }
        RawResponse te = raw(CSRF, Map.of("TE", "gzip"));
        RawResponse teControl = raw(ME, Map.of("TE", "gzip", "Cookie", cookieHeader(member.browser().cookies())));
        RawResponse teLarge = raw(CommentApi.commentsPath(task),
                Map.of("TE", "gzip", "Cookie", cookieHeader(member.browser().cookies())));
        RawResponse teLargeBoth = raw(CommentApi.commentsPath(task), Map.of("TE", "gzip", "Accept-Encoding", "gzip",
                "Cookie", cookieHeader(member.browser().cookies())));
        RawResponse teCsrfBoth = raw(CSRF, Map.of("TE", "gzip", "Accept-Encoding", "gzip"));
        table.append("\n| raw socket | status | Content-Encoding | Content-Length | Transfer-Encoding | Vary |\n|---|---|---|---|---|---|\n");
        Map<String, RawResponse> rawRows = new LinkedHashMap<>();
        rawRows.put("csrf TE: gzip", te);
        rawRows.put("csrf TE: gzip + Accept-Encoding: gzip", teCsrfBoth);
        rawRows.put("로그인 /auth/me TE: gzip", teControl);
        rawRows.put("로그인 listComments TE: gzip", teLarge);
        rawRows.put("로그인 listComments TE: gzip + Accept-Encoding: gzip", teLargeBoth);
        for (Map.Entry<String, RawResponse> entry : rawRows.entrySet()) {
            RawResponse r = entry.getValue();
            table.append("| ").append(entry.getKey()).append(" | ").append(r.status()).append(" | ")
                    .append(r.all("content-encoding")).append(" | ").append(r.all("content-length")).append(" | ")
                    .append(r.all("transfer-encoding")).append(" | ").append(r.all("vary")).append(" |\n");
        }
        RealHttpBrowser.Response freshCsrf = fresh(CSRF, GZIP);
        table.append("\ncsrf header names (Accept-Encoding: gzip): ").append(freshCsrf.headers().map().keySet())
                .append("\ncsrf Set-Cookie names: ").append(setCookieNames(freshCsrf))
                .append("\ncsrf security headers = /auth/me 200 security headers: ")
                .append(securityHeaders(freshCsrf).equals(securityHeaders(session.get(ME))))
                .append("\ncsrf token length: ").append(freshCsrf.status() == 200 && !startsWithGzipMagic(freshCsrf.body())
                        ? freshCsrf.<String>json("$.token").length() : -1);
        for (String variant : List.of("/api/v1/auth/%63srf", "/api/v1/auth/%63%73%72%66", "/api/v1/auth/csrf/")) {
            RealHttpBrowser.Response response = fresh(variant, GZIP);
            table.append("\nvariant ").append(variant).append(" → ").append(response.status()).append(" CE=")
                    .append(response.all("Content-Encoding")).append(" CL=").append(response.all("Content-Length"));
        }
        table.append("\nP8T01-TABLE-END\n");
        System.out.println(table);
        assertThat(table).contains("| 비로그인 첫 csrf |");
    }

    // ── 도우미 ──────────────────────────────────────────────────────────────────────

    private static void row(StringBuilder table, String label, boolean gzip, RealHttpBrowser.Response r) {
        table.append("| ").append(label).append(" | ").append(gzip ? "gzip" : "-").append(" | ").append(r.status())
                .append(" | ").append(r.all("Content-Encoding")).append(" | ").append(r.all("Content-Length"))
                .append(" | ").append(r.all("Transfer-Encoding")).append(" | ").append(r.all("Vary")).append(" | ")
                .append(r.body().length).append(" |\n");
    }

    /** 쿠키 없는 새 클라이언트의 GET — 첫 csrf 응답의 {@code Set-Cookie} 를 보려면 쿠키가 없어야 한다. */
    private RealHttpBrowser.Response fresh(String rawPath, Map<String, String> headers) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + rawPath))
                .timeout(Duration.ofMinutes(1)).GET();
        headers.forEach(builder::header);
        try {
            HttpResponse<byte[]> response = http.send(builder.build(), HttpResponse.BodyHandlers.ofByteArray());
            return new RealHttpBrowser.Response("GET " + rawPath, response.statusCode(), response.headers(),
                    response.body());
        } catch (IOException e) {
            throw new UncheckedIOException(rawPath, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /** 소켓으로 보낸 GET 하나({@code Connection: TE, close}) — 머리만 해석하고 본문은 바이트 그대로 둔다. */
    private RawResponse raw(String rawPath, Map<String, String> headers) {
        StringBuilder request = new StringBuilder("GET ").append(rawPath).append(" HTTP/1.1\r\nHost: localhost:")
                .append(port).append("\r\nConnection: TE, close\r\n");
        headers.forEach((name, value) -> request.append(name).append(": ").append(value).append("\r\n"));
        request.append("\r\n");
        try (Socket socket = new Socket("localhost", port)) {
            socket.setSoTimeout(30_000);
            socket.getOutputStream().write(request.toString().getBytes(US_ASCII));
            socket.getOutputStream().flush();
            byte[] all = socket.getInputStream().readAllBytes();
            int end = indexOf(all, "\r\n\r\n".getBytes(US_ASCII));
            assertThat(end).as("응답 머리의 끝 — %s", rawPath).isPositive();
            String[] lines = new String(all, 0, end, ISO_8859_1).split("\r\n");
            Map<String, List<String>> parsed = new LinkedHashMap<>();
            for (int i = 1; i < lines.length; i++) {
                int colon = lines[i].indexOf(':');
                parsed.computeIfAbsent(lines[i].substring(0, colon).trim().toLowerCase(Locale.ROOT),
                        name -> new ArrayList<>()).add(lines[i].substring(colon + 1).trim());
            }
            return new RawResponse(Integer.parseInt(lines[0].split(" ")[1]), parsed,
                    Arrays.copyOfRange(all, end + 4, all.length));
        } catch (IOException e) {
            throw new UncheckedIOException(rawPath, e);
        }
    }

    private record RawResponse(int status, Map<String, List<String>> headers, byte[] body) {

        List<String> all(String lowerCaseName) {
            return headers.getOrDefault(lowerCaseName, List.of());
        }
    }

    private static String cookieHeader(Map<String, String> cookies) {
        StringJoiner header = new StringJoiner("; ");
        cookies.forEach((name, value) -> header.add(name + "=" + value));
        return header.toString();
    }

    private static int indexOf(byte[] haystack, byte[] needle) {
        outer:
        for (int i = 0; i + needle.length <= haystack.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (haystack[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }

    private static List<String> setCookieNames(RealHttpBrowser.Response response) {
        List<String> names = new ArrayList<>();
        response.all("Set-Cookie").forEach(header -> HttpCookie.parse(header).forEach(c -> names.add(c.getName())));
        return names;
    }

    private static String setCookieValue(RealHttpBrowser.Response response, String name) {
        for (String header : response.all("Set-Cookie")) {
            for (HttpCookie cookie : HttpCookie.parse(header)) {
                if (cookie.getName().equals(name)) {
                    return cookie.getValue();
                }
            }
        }
        return null;
    }

    private static Map<String, List<String>> securityHeaders(RealHttpBrowser.Response response) {
        Map<String, List<String>> headers = new LinkedHashMap<>();
        SECURITY_HEADERS.forEach(name -> headers.put(name, response.all(name)));
        return headers;
    }

    private static String vary(RealHttpBrowser.Response response) {
        return String.join(",", response.all("Vary")).toLowerCase(Locale.ROOT);
    }

    private static boolean startsWithGzipMagic(byte[] body) {
        return body.length >= 2 && body[0] == (byte) 0x1f && body[1] == (byte) 0x8b;
    }

    private static byte[] gunzip(byte[] body) {
        try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(body))) {
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException("gunzip", e);
        }
    }

    /** 실제 1×1 PNG 의 IHDR 뒤에 {@code tEXt} 조각(CRC 맞춤)을 넣어 2 KB 보다 크게 만든 PNG. */
    private static byte[] pngWithTextChunk(int textLength) {
        byte[] base = Samples.png();
        int afterHeader = 8 + 4 + 4 + 13 + 4;
        byte[] data = new byte[textLength];
        byte[] keyword = "Comment\0".getBytes(US_ASCII);
        System.arraycopy(keyword, 0, data, 0, keyword.length);
        Arrays.fill(data, keyword.length, data.length, (byte) 'p');
        byte[] type = "tEXt".getBytes(US_ASCII);
        CRC32 crc = new CRC32();
        crc.update(type);
        crc.update(data);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(base, 0, afterHeader);
        out.writeBytes(ByteBuffer.allocate(4).putInt(data.length).array());
        out.writeBytes(type);
        out.writeBytes(data);
        out.writeBytes(ByteBuffer.allocate(4).putInt((int) crc.getValue()).array());
        out.write(base, afterHeader, base.length - afterHeader);
        return out.toByteArray();
    }
}
