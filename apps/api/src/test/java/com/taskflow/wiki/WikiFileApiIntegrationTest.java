package com.taskflow.wiki;

import static com.taskflow.support.api.AttachmentApi.Samples.ascii;
import static com.taskflow.support.api.WikiApi.createPage;
import static com.taskflow.support.api.WikiApi.restore;
import static com.taskflow.support.api.WikiApi.trash;
import static com.taskflow.support.api.WikiFileApi.delete;
import static com.taskflow.support.api.WikiFileApi.download;
import static com.taskflow.support.api.WikiFileApi.list;
import static com.taskflow.support.api.WikiFileApi.pageFilesPath;
import static com.taskflow.support.api.WikiFileApi.preview;
import static com.taskflow.support.api.WikiFileApi.upload;
import static com.taskflow.support.api.WikiFileApi.uploadToPage;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.attachment.StorageFiles;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.AttachmentApi;
import com.taskflow.support.api.AttachmentApi.Binary;
import com.taskflow.support.api.AttachmentApi.Samples;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 위키 파일 다섯 오퍼레이션 — ADR-008 §8 체크리스트를 위키 경로로 옮긴 것(AC-365 · AC-W14, 카드 W7, ADR-013 §3.8, FR-361~365). 파일 규칙(바이트
 * 판별·형식 이중 검사·파일명 정규화·응답 헤더)은 Task 첨부와 <b>같은 결과</b>여야 하므로 같은 입력을 두 경로에 보내 비교하는 대조도 둔다. 실제
 * HTTP 로만 보이는 것(20 MB 경계·multipart {@code _csrf} 필드·multipart 오류와 경로 404 의 순서)은 {@code WikiFileUploadHttpIntegrationTest},
 * 개수 상한·경쟁·잠금은 {@code WikiFileLimitIntegrationTest}.
 */
class WikiFileApiIntegrationTest extends IntegrationTest {

    private static final String RANDOM = "0192f1a0-0000-7000-8000-00000000abcd";

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private ProjectWorld world;
    private RegisteredUser member;
    private String page;

    @BeforeEach
    void setUp() {
        world = ProjectWorld.create(new TestApi(mockMvc), "wikifile");
        member = world.pmember1();
        page = createPage(member, world.w1(), "파일 페이지");
    }

    /** 올리기 201(계약 {@code WikiFile} 모양) → 목록(최신순) → 내려받기·미리보기(계약 헤더·바이트 그대로). */
    @Test
    @Tag("AC-365")
    void uploadListDownloadAndPreviewFollowTheContract() throws Exception {
        byte[] png = Samples.png();
        ApiResponse uploaded = upload(member.browser(), page, "그림.png", png).expectStatus(201);
        assertThat(uploaded.jsonMap().keySet()).containsExactly("id", "pageId", "fileName", "contentType", "sizeBytes",
                "previewable", "uploadedBy", "createdAt");
        assertThat(uploaded.<String>json("$.pageId")).isEqualTo(page);
        assertThat(uploaded.<String>json("$.fileName")).isEqualTo("그림.png");
        assertThat(uploaded.<String>json("$.contentType")).isEqualTo("image/png");
        assertThat(uploaded.<Integer>json("$.sizeBytes")).isEqualTo(png.length);
        assertThat(uploaded.<Boolean>json("$.previewable")).isTrue();
        assertThat(uploaded.<String>json("$.uploadedBy.id")).isEqualTo(member.id().toString());
        String image = uploaded.json("$.id");
        String pdf = uploadToPage(member, page, "보고서.pdf", Samples.pdf());
        assertThat(Files.readAllBytes(StorageFiles.of(storageKey(image)))).as("저장 키의 바이트").isEqualTo(png);
        assertThat(storageKey(image)).as("저장 키는 서버 생성 — 파일명과 무관").doesNotContain("그림").endsWith(image);

        assertThat(list(world.wsmember2(), page)).extracting(item -> item.get("id")).containsExactly(pdf, image);

        Binary downloaded = download(world.wsmember2().browser(), image).expectOk();
        assertThat(downloaded.body()).isEqualTo(png);
        assertThat(downloaded.header("Content-Disposition")).isEqualTo("attachment; filename*=UTF-8''%EA%B7%B8%EB%A6%BC.png");
        assertContentHeaders(downloaded);
        Binary previewed = preview(world.wsmember2().browser(), image).expectOk();
        assertThat(previewed.contentType()).isEqualTo("image/png");
        assertThat(previewed.header("Content-Disposition")).isEqualTo("inline; filename*=UTF-8''%EA%B7%B8%EB%A6%BC.png");
        assertContentHeaders(previewed);

        preview(member.browser(), pdf).expectProblem(422, "PREVIEW_NOT_SUPPORTED");
        assertThat(download(member.browser(), pdf).expectOk().contentType()).isEqualTo("application/pdf");
    }

    /** HTML·SVG·PDF 를 {@code .png} 라 불러도, HTML·SVG 를 제 이름으로 올려도 415 — Task 첨부와 같은 판정. 행·파일은 남지 않는다. */
    @Test
    @Tag("AC-365")
    void disguisedHtmlSvgAndPdfAre415AndHtmlSvgAreRejectedAsForTaskAttachments() {
        byte[] html = ascii("<!doctype html><html><script>alert(1)</script></html>");
        byte[] svg = ascii("<svg xmlns=\"http://www.w3.org/2000/svg\" onload=\"alert(1)\"/>");
        Map<String, byte[]> rejected = new LinkedHashMap<>();
        rejected.put("page.png", html);
        rejected.put("vector.png", svg);
        rejected.put("photo.png", Samples.pdf());
        rejected.put("page.html", html);
        rejected.put("vector.svg", svg);
        rejected.put("setup.exe", Samples.pdf());
        String task = TaskApi.createTask(world.manager1(), world.p1(), "대조");
        Set<String> before = StorageFiles.all();

        rejected.forEach((name, bytes) -> {
            ApiResponse wiki = AttachmentApi.upload(member.browser(), pageFilesPath(page), name, MediaType.IMAGE_PNG_VALUE, bytes)
                    .expectProblem(415, "FILE_TYPE_NOT_ALLOWED");
            ApiResponse taskUpload = AttachmentApi.upload(member.browser(), AttachmentApi.taskAttachmentsPath(task), name,
                    MediaType.IMAGE_PNG_VALUE, bytes);
            assertThat(wiki.problemWithoutTraceAndInstance()).as("Task 첨부와 같은 본문 — %s", name)
                    .isEqualTo(taskUpload.problemWithoutTraceAndInstance());
        });
        upload(member.browser(), page, "빈.png", new byte[0]).expectProblem(400, "VALIDATION_FAILED");

        assertThat(fileRows(page)).isZero();
        assertThat(StorageFiles.all()).as("파일·임시 파일 없음").isEqualTo(before);
    }

    /** 파일명 정규화(경로 구분자 {@code ../}·RTLO 같은 서식 문자 제거) — 결과가 Task 첨부와 같고, 응답·저장 키 어디에도 원래 모양이 없다. */
    @Test
    @Tag("AC-365")
    void fileNamesAreNormalizedLikeTaskAttachments() {
        String task = TaskApi.createTask(world.manager1(), world.p1(), "이름 대조");
        for (String raw : List.of("../../etc/passwd.txt", "..\\..\\boot.ini.txt", "report‮fdp.txt", " 앞뒤 공백 .txt")) {
            String wikiName = upload(member.browser(), page, raw, Samples.text("x")).expectStatus(201).json("$.fileName");
            String taskName = AttachmentApi.upload(member.browser(), AttachmentApi.taskAttachmentsPath(task), raw,
                    Samples.text("x")).expectStatus(201).json("$.fileName");
            assertThat(wikiName).as(raw).isEqualTo(taskName).doesNotContain("/", "\\", "‮").doesNotStartWith(" ");
        }
        assertThat(jdbc.sql("SELECT COUNT(*) FROM wiki_files WHERE page_id = :p AND (storage_key LIKE '%passwd%'"
                + " OR storage_key LIKE '%..%')").param("p", UUID.fromString(page)).query(Integer.class).single()).isZero();
    }

    /**
     * 비구성원(다른 워크스페이스의 OWNER 포함) 404 는 무작위 ID 와 같은 본문 — 다섯 오퍼레이션 모두. 다른 워크스페이스의 파일 ID 를 들고 와도 404.
     * 아무것도 바뀌지 않는다.
     */
    @Test
    @Tag("AC-365")
    void nonMembersAndCrossWorkspaceIdsGetTheSame404AsARandomId() {
        String file = uploadToPage(member, page, "비밀.png", Samples.png());
        RegisteredUser outsider = world.outsider();
        String otherPage = createPage(outsider, world.w2(), "남의 페이지");
        String otherFile = uploadToPage(outsider, otherPage, "남의.png", Samples.png());

        assertSame404(outsider.browser().get(pageFilesPath(page)), member.browser().get(pageFilesPath(RANDOM)));
        assertSame404(upload(outsider.browser(), page, "a.png", Samples.png()), upload(member.browser(), RANDOM, "a.png",
                Samples.png()));
        assertSame404(download(outsider.browser(), file), download(member.browser(), RANDOM));
        assertSame404(preview(outsider.browser(), file), preview(member.browser(), RANDOM));
        assertSame404(delete(outsider.browser(), file), delete(member.browser(), RANDOM));
        // W1 구성원이 W2 의 파일 ID 로 — 404(같은 본문)
        assertSame404(download(member.browser(), otherFile), download(member.browser(), RANDOM));
        assertSame404(preview(member.browser(), otherFile), preview(member.browser(), RANDOM));
        assertSame404(delete(world.owner1().browser(), otherFile), delete(world.owner1().browser(), RANDOM));
        assertSame404(member.browser().get(pageFilesPath(otherPage)), member.browser().get(pageFilesPath(RANDOM)));

        assertThat(fileRows(page)).isEqualTo(1);
        assertThat(activeRows(otherPage)).isEqualTo(1);
    }

    /** 휴지통 페이지: 목록·올리기·내려받기·미리보기·지우기 모두 404. 복원하면 다시 보인다(파일은 그대로였다). */
    @Test
    @Tag("AC-365")
    void filesOfATrashedPageAre404UntilThePageIsRestored() {
        String file = uploadToPage(member, page, "휴지통.png", Samples.png());
        trash(member, page, 0).expectStatus(200);

        member.browser().get(pageFilesPath(page)).expectProblem(404, "RESOURCE_NOT_FOUND");
        upload(member.browser(), page, "새.png", Samples.png()).expectProblem(404, "RESOURCE_NOT_FOUND");
        download(member.browser(), file).expectProblem(404, "RESOURCE_NOT_FOUND");
        preview(member.browser(), file).expectProblem(404, "RESOURCE_NOT_FOUND");
        delete(world.owner1().browser(), file).expectProblem(404, "RESOURCE_NOT_FOUND");
        assertThat(activeRows(page)).isEqualTo(1);

        restore(member, page).expectStatus(200);
        assertThat(download(member.browser(), file).expectOk().body()).isEqualTo(Samples.png());
    }

    /**
     * 지우기: 다른 사람의 파일을 MEMBER 가 지우면 403(바뀌는 것 없음), 올린 사람·ADMIN 은 204. 지운 파일은 목록에서 빠지고 내려받기·미리보기 404,
     * 다시 지우면 404. 저장 파일은 커밋 뒤 지워진다(D-078). 감사 {@code WIKI_FILE_DELETED} — 페이지 ID 만, 파일명 없음.
     */
    @Test
    @Tag("AC-365")
    void onlyTheUploaderOrAnAdminDeletesAndADeletedFileIs404() throws Exception {
        String own = uploadToPage(member, page, "내 것-카나리.png", Samples.png());
        String others = uploadToPage(world.wsmember2(), page, "남의 것.txt", Samples.text("남"));
        String ownKey = storageKey(own);

        delete(member.browser(), others).expectProblem(403, "ACCESS_DENIED");
        assertThat(activeRows(page)).isEqualTo(2);
        delete(world.admin1().browser(), others).expectStatus(204);
        delete(member.browser(), own).expectStatus(204);

        assertThat(list(member, page)).isEmpty();
        download(member.browser(), own).expectProblem(404, "RESOURCE_NOT_FOUND");
        preview(member.browser(), own).expectProblem(404, "RESOURCE_NOT_FOUND");
        delete(member.browser(), own).expectProblem(404, "RESOURCE_NOT_FOUND");
        assertThat(Files.exists(StorageFiles.of(ownKey))).as("커밋 뒤 저장 파일 삭제").isFalse();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM wiki_files WHERE id = :id AND deleted_by = :by AND deleted_at IS NOT NULL")
                .param("id", UUID.fromString(own)).param("by", member.id()).query(Integer.class).single()).isEqualTo(1);

        List<Map<String, Object>> audits = jdbc.sql("""
                SELECT CAST(actor_id AS CHAR) AS actor_id, CAST(workspace_id AS CHAR) AS workspace_id, target_type,
                       CAST(details AS CHAR) AS details
                  FROM audit_logs WHERE event_type = 'WIKI_FILE_DELETED' AND target_id = :id
                """).param("id", UUID.fromString(own)).query().listOfRows();
        assertThat(audits).singleElement().satisfies(row -> {
            assertThat(row).containsEntry("actor_id", member.id().toString()).containsEntry("workspace_id", world.w1())
                    .containsEntry("target_type", "WIKI_FILE");
            assertThat((String) row.get("details")).contains(page).doesNotContain("카나리");
        });
    }

    /**
     * CSRF 는 헤더로만 — 헤더 없는 올리기·지우기는 403 {@code CSRF_INVALID}, multipart {@code _csrf} 필드는 읽지 않는다(D-012a). ⚠ MockMvc 는 multipart
     * 텍스트 파트를 요청 파라미터로 만들지 않아, 헤더 전용 처리기를 파라미터도 읽는 처리기로 바꿔도 여기서는 녹색이다(가드 깨뜨려 보기 W7) — 그
     * 가드는 실제 컨테이너가 파트를 해석하는 {@code WikiFileUploadHttpIntegrationTest} 가 잡는다.
     */
    @Test
    @Tag("AC-365")
    void csrfIsJudgedFromTheHeaderOnly() {
        String file = uploadToPage(member, page, "a.png", Samples.png());
        AttachmentApi.send(member.browser().withoutCsrfHeader(), pageFilesPath(page),
                AttachmentApi.textPart("_csrf", member.browser().csrfToken()),
                AttachmentApi.filePart("file", "b.png", MediaType.IMAGE_PNG_VALUE, Samples.png()))
                .expectProblem(403, "CSRF_INVALID");
        delete(member.browser().withoutCsrfHeader(), file).expectProblem(403, "CSRF_INVALID");
        assertThat(activeRows(page)).isEqualTo(1);
    }

    // ── 도구 ──────────────────────────────────────────────────────────────────────

    private static void assertContentHeaders(Binary response) {
        assertThat(response.headers("X-Content-Type-Options")).containsExactly("nosniff");
        assertThat(response.headers("Content-Security-Policy")).containsExactly("sandbox; default-src 'none'");
        assertThat(response.headers("Cache-Control")).containsExactly("private, no-store");
    }

    private static void assertSame404(ApiResponse actual, ApiResponse random) {
        actual.expectProblem(404, "RESOURCE_NOT_FOUND");
        assertThat(actual.problemWithoutTraceAndInstance()).isEqualTo(random.expectProblem(404, "RESOURCE_NOT_FOUND")
                .problemWithoutTraceAndInstance());
    }

    private static void assertSame404(Binary actual, Binary random) {
        actual.expectProblem(404, "RESOURCE_NOT_FOUND");
        assertThat(actual.problemWithoutTraceAndInstance()).isEqualTo(random.expectProblem(404, "RESOURCE_NOT_FOUND")
                .problemWithoutTraceAndInstance());
    }

    private String storageKey(String fileId) {
        return jdbc.sql("SELECT storage_key FROM wiki_files WHERE id = :id").param("id", UUID.fromString(fileId))
                .query(String.class).single();
    }

    private int fileRows(String pageId) {
        return jdbc.sql("SELECT COUNT(*) FROM wiki_files WHERE page_id = :p").param("p", UUID.fromString(pageId))
                .query(Integer.class).single();
    }

    private int activeRows(String pageId) {
        return jdbc.sql("SELECT COUNT(*) FROM wiki_files WHERE page_id = :p AND deleted_at IS NULL")
                .param("p", UUID.fromString(pageId)).query(Integer.class).single();
    }
}
