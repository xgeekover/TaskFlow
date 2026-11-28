package com.taskflow.attachment;

import static com.taskflow.attachment.AttachmentHttp.closing;
import static com.taskflow.attachment.AttachmentHttp.filePartHead;
import static com.taskflow.attachment.AttachmentHttp.partEnd;
import static com.taskflow.attachment.AttachmentHttp.partHead;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.AttachmentApi.Samples;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.WikiApi;
import com.taskflow.support.api.WikiFileApi;
import com.taskflow.support.web.TestSupportController;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 위키 파일 업로드({@code POST /api/v1/wiki/pages/{pageId}/files} — 카드 W7, AC-365 · AC-W14) 중 <b>실제 HTTP</b>(무작위 포트의 내장 Tomcat)로만
 * 보이는 것: 정확히 20 MB 는 201·1바이트 넘으면 413(남는 것 없음), multipart {@code _csrf} 필드만으로는 403(D-012a — 컨테이너가 파트를 해석해도
 * 읽지 않는다), 그리고 D-052 순서 — 이 경로도 {@code MultipartGateFilter} 의 업로드 경로라 크기 초과 413·깨진 multipart 400 이 경로 ID 404 보다
 * 먼저고, 본문이 멀쩡하면 README §2.2 의 일반 순서(경로 형식 404 → 본문 415 → 리소스 404)다. 컨텍스트는
 * {@link AttachmentUploadLimitHttpIntegrationTest} 와 같은 구성이라 공유된다.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ActiveProfiles(TestSupportController.PROFILE)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class WikiFileUploadHttpIntegrationTest extends IntegrationTest {

    private static final int MAX = 20 * 1024 * 1024;
    private static final String RANDOM_PAGE = "0192f1a0-0000-7000-8000-00000000beef";

    @LocalServerPort
    int port;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private ProjectWorld world;
    private AttachmentHttp member;

    @BeforeAll
    void createWorld() {
        world = ProjectWorld.create(new TestApi(mockMvc), "wikifile-http");
        member = AttachmentHttp.loggedIn(port, world.pmember1().email(), world.pmember1().password());
    }

    @Test
    @Tag("AC-365")
    void exactlyTwentyMegabytesIsAcceptedAndOneByteMoreIs413LeavingNothingBehind() throws Exception {
        String page = page("20MB 경계");
        byte[] content = filled(MAX, Samples.png());

        AttachmentHttp.Response accepted = member.postMultipart(path(page), filePartHead("경계.png"), content, closing());

        accepted.expect(201);
        assertThat(accepted.<Integer>json("$.sizeBytes")).isEqualTo(MAX);
        String key = jdbc.sql("SELECT storage_key FROM wiki_files WHERE id = ?").param(accepted.<String>json("$.id"))
                .query(String.class).single();
        assertThat(Files.size(StorageFiles.of(key))).as("파일 전체가 저장됐다").isEqualTo(MAX);
        assertThat(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(StorageFiles.of(key))))
                .isEqualTo(MessageDigest.getInstance("SHA-256").digest(content));

        Set<String> before = StorageFiles.all();
        AttachmentHttp.Response over = member.postMultipart(path(page), filePartHead("넘침.png"), filled(MAX + 1, Samples.png()),
                closing());
        assertProblem(over, 413, "PAYLOAD_TOO_LARGE");
        assertThat(over.<String>json("$.instance")).isEqualTo(path(page));
        assertThat(rows(page)).as("20 MB 하나만").isEqualTo(1);
        assertThat(StorageFiles.all()).as("저장소에 아무것도 생기지 않는다").isEqualTo(before);
        assertThat(StorageFiles.staging()).isEmpty();
    }

    /** D-052 — 크기·구조 오류가 경로 오류보다 먼저(이 경로도 업로드 경로다). 본문이 멀쩡하면 일반 순서. README §2.2 의 예외 항목과 같다. */
    @Test
    @Tag("AC-365")
    void multipartSizeAndStructureErrorsComeBeforePathErrorsOnTheWikiUploadPath() {
        byte[] oversized = filled(MAX + 1, Samples.png());
        byte[] png = Samples.png();

        assertProblem(member.postMultipart("/api/v1/wiki/pages/not-a-uuid/files", filePartHead("a.png"), oversized, closing()),
                413, "PAYLOAD_TOO_LARGE");
        assertProblem(member.postMultipart(path(RANDOM_PAGE), filePartHead("a.png"), oversized, closing()), 413,
                "PAYLOAD_TOO_LARGE");
        assertProblem(member.postMultipart("/api/v1/wiki/pages/not-a-uuid/files", filePartHead("a.png"), png), 400,
                "MALFORMED_REQUEST");
        assertProblem(member.postMultipart(path(RANDOM_PAGE), filePartHead("a.png"), png), 400, "MALFORMED_REQUEST");

        assertProblem(member.postMultipart("/api/v1/wiki/pages/not-a-uuid/files", filePartHead("a.exe"), png, closing()), 404,
                "RESOURCE_NOT_FOUND");
        assertProblem(member.postMultipart(path(RANDOM_PAGE), filePartHead("a.exe"), png, closing()), 415,
                "FILE_TYPE_NOT_ALLOWED");
        assertProblem(member.postMultipart(path(RANDOM_PAGE), filePartHead("a.png"), png, closing()), 404,
                "RESOURCE_NOT_FOUND");
        // 업로드 경로의 모양이 아니면(끝 슬래시·파일 경로) multipart 는 해석하지 않는다 — 415(P8-FIX-B12)
        assertProblem(member.postMultipart(path(RANDOM_PAGE) + "/", filePartHead("a.png"), png, closing()), 415,
                "UNSUPPORTED_MEDIA_TYPE");
        assertProblem(member.postMultipart(WikiFileApi.filePath(RANDOM_PAGE), filePartHead("a.png"), png, closing()), 415,
                "UNSUPPORTED_MEDIA_TYPE");
    }

    /** D-012a — 쿠키와 같은 값을 multipart {@code _csrf} 필드로만 보내면 403, 익명은 401. 행은 생기지 않는다. */
    @Test
    @Tag("AC-365")
    void theCsrfTokenIsReadFromTheHeaderOnlyOverRealHttp() {
        String page = page("CSRF");
        String token = member.get("/api/v1/auth/csrf").expect(200).json("$.token");

        AttachmentHttp.Response tossed = member.postMultipart(path(page), "multipart/form-data; boundary=" + AttachmentHttp.BOUNDARY,
                false, partHead("name=\"_csrf\"", "text/plain"), token.getBytes(StandardCharsets.US_ASCII), partEnd(),
                filePartHead("a.png"), Samples.png(), closing());
        assertProblem(tossed, 403, "CSRF_INVALID");
        assertProblem(AttachmentHttp.anonymous(port).postMultipart(path(page), filePartHead("a.png"), Samples.png(), closing()),
                401, "AUTHENTICATION_REQUIRED");
        assertThat(rows(page)).isZero();

        member.postMultipart(path(page), filePartHead("a.png"), Samples.png(), closing()).expect(201); // 대조 — 헤더면 된다
        assertThat(rows(page)).isEqualTo(1);
    }

    // ── 도구 ──────────────────────────────────────────────────────────────────────

    private static void assertProblem(AttachmentHttp.Response response, int status, String code) {
        assertThat(response.status()).as("%s — %s", response.request(), response.abbreviated()).isEqualTo(status);
        assertThat(response.code()).as("%s — %s", response.request(), response.abbreviated()).isEqualTo(code);
    }

    private String page(String title) {
        return WikiApi.createPage(world.pmember1(), world.w1(), title);
    }

    private static String path(String pageId) {
        return WikiFileApi.pageFilesPath(pageId);
    }

    private int rows(String pageId) {
        return jdbc.sql("SELECT COUNT(*) FROM wiki_files WHERE page_id = ?").param(UUID.fromString(pageId)).query(Integer.class)
                .single();
    }

    /** {@code size} 바이트 — 앞은 {@code head}(시그니처), 나머지는 같은 바이트. */
    private static byte[] filled(int size, byte[] head) {
        byte[] bytes = new byte[size];
        Arrays.fill(bytes, (byte) 0x2A);
        System.arraycopy(head, 0, bytes, 0, head.length);
        return bytes;
    }
}
