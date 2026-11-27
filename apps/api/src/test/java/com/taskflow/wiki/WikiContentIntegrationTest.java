package com.taskflow.wiki;

import static com.taskflow.support.api.WikiApi.contentPath;
import static com.taskflow.support.api.WikiApi.createPage;
import static com.taskflow.support.api.WikiApi.pagePath;
import static com.taskflow.support.api.WikiApi.saveContent;
import static com.taskflow.support.api.WikiApi.trash;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.shared.infrastructure.persistence.JdbcValues;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.wiki.application.WikiPageService;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.json.JsonMapper;

/**
 * 위키 본문 저장 {@code replaceWikiPageContent} (카드 W6 — AC-361·AC-362·AC-364, ADR-013 §3.6·§3.7, D-124). 판정 순서 415 → 413 → 400 →
 * 404 → 409 → 422 → version 조건 UPDATE 와 그 겹침, 정규형 왕복(GET 이 같은 JSON), 파일 참조(새 참조만 — 다른 워크스페이스·무작위 422, 이미 있던 참조는
 * 그 파일이 지워져도 저장). 위키 파일 행은 W7 전이라 JDBC 로 넣는다. 응답은 모두 계약 검증({@code Client} — P-21 보고에 오류 코드가 모인다).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class WikiContentIntegrationTest extends IntegrationTest {

    private static final int LIMIT = 1_048_576;
    private static final String EMPTY = WikiPageService.EMPTY_DOCUMENT;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private ProjectWorld world;
    private ProjectWorld other;
    private RegisteredUser member;

    @BeforeAll
    void createWorld() {
        TestApi api = new TestApi(mockMvc);
        world = ProjectWorld.create(api, "wikicontent");
        other = ProjectWorld.create(api, "wikicontent2");
        member = world.wsmember2();
    }

    static String json(String singleQuoted) {
        return singleQuoted.replace('\'', '"');
    }

    static String doc(String... blocks) {
        return "{\"type\":\"doc\",\"content\":[" + String.join(",", blocks) + "]}";
    }

    static String linkParagraph(String href) {
        return json("{'type':'paragraph','content':[{'type':'text','marks':[{'type':'link','attrs':{'href':'" + href
                + "','target':null,'rel':null,'class':null}}],'text':'파일'}]}");
    }

    static String imageBlock(String fileId) {
        return json("{'type':'image','attrs':{'src':'/api/v1/wiki/files/" + fileId
                + "/preview','alt':'그림','title':null,'width':null,'height':null}}");
    }

    static String linkTo(String href) {
        return doc(linkParagraph(href));
    }

    static String imageOf(String fileId) {
        return doc(imageBlock(fileId));
    }

    static String download(String fileId) {
        return "/api/v1/wiki/files/" + fileId + "/download";
    }

    private String docOf(String pageId) {
        return jdbc.sql("SELECT content FROM wiki_pages WHERE id = :id").param("id", UUID.fromString(pageId)).query(String.class).single();
    }

    private long versionOf(String pageId) {
        return jdbc.sql("SELECT version FROM wiki_pages WHERE id = :id").param("id", UUID.fromString(pageId)).query(Long.class).single();
    }

    /** W7 전 — 위키 파일 행을 직접 넣는다(같은 워크스페이스의 페이지에 묶인다 — 복합 FK). */
    private String insertWikiFile(String workspaceId, String pageId, UUID uploader, boolean deleted) {
        UUID id = UUID.randomUUID();
        Instant now = Instant.parse("2026-11-24T00:00:00Z");
        jdbc.sql("""
                INSERT INTO wiki_files (id, workspace_id, page_id, uploaded_by, file_name, storage_key, content_type, size_bytes,
                                        sha256, deleted_at, deleted_by, created_at)
                VALUES (:id, :workspaceId, :pageId, :uploadedBy, 'a.png', :storageKey, 'image/png', 10, :sha, :deletedAt, :deletedBy,
                        :createdAt)
                """)
                .param("id", id)
                .param("workspaceId", UUID.fromString(workspaceId))
                .param("pageId", UUID.fromString(pageId))
                .param("uploadedBy", uploader)
                .param("storageKey", "wiki/" + id)
                .param("sha", new byte[32])
                .param("deletedAt", deleted ? JdbcValues.utc(now) : null)
                .param("deletedBy", deleted ? uploader : null)
                .param("createdAt", JdbcValues.utc(now))
                .update();
        return id.toString();
    }

    private ApiResponse putRaw(RegisteredUser actor, String pageId, String contentType, byte[] body) {
        MockHttpServletRequestBuilder builder = MockMvcRequestBuilders.put(contentPath(pageId)).content(body);
        if (contentType != null) {
            builder.contentType(contentType);
        }
        return actor.browser().perform(HttpMethod.PUT, builder);
    }

    /** 요청 본문 전체가 정확히 {@code size} 바이트인 유효한 저장 요청(긴 문단 하나). */
    static byte[] bodyOfSize(long version, int size) {
        String head = "{\"version\":" + version + ",\"doc\":{\"type\":\"doc\",\"content\":[{\"type\":\"paragraph\",\"content\":"
                + "[{\"type\":\"text\",\"text\":\"";
        String tail = "\"}]}]}}";
        byte[] body = (head + "a".repeat(size - head.length() - tail.length()) + tail).getBytes(StandardCharsets.UTF_8);
        assertThat(body).hasSize(size);
        return body;
    }

    /** AC-362: 제목·중첩 목록·링크·병합 셀 표·같은 워크스페이스 파일의 링크와 이미지 — 200, 새 version, GET 이 같은 정규형 JSON. */
    @Test
    @Tag("AC-362")
    void savesARichDocumentAndGetReturnsTheSameCanonicalJson() {
        String page = createPage(member, world.w1(), "본문");
        String fileA = insertWikiFile(world.w1(), page, member.id(), false);
        String fileB = insertWikiFile(world.w1(), page, member.id(), false);
        String doc = json("{'type':'doc','content':["
                + "{'type':'heading','attrs':{'level':2},'content':[{'type':'text','text':'제목'}]},"
                + "{'type':'bulletList','content':[{'type':'listItem','content':[{'type':'paragraph','content':[{'type':'text','text':'하나'}]},"
                + "{'type':'bulletList','content':[{'type':'listItem','content':[{'type':'paragraph','content':[{'type':'text',"
                + "'marks':[{'type':'link','attrs':{'href':'https://example.com/x','target':'_blank','rel':'noopener noreferrer nofollow',"
                + "'class':null}}],'text':'링크'}]}]}]}]}]},"
                + "{'type':'paragraph','content':[{'type':'text','marks':[{'type':'link','attrs':{'href':'" + download(fileA)
                + "','target':null,'rel':null,'class':null}}],'text':'파일'}]},"
                + "{'type':'table','content':[{'type':'tableRow','content':[{'type':'tableHeader','attrs':{'colspan':2,'rowspan':1,"
                + "'colwidth':null},'content':[{'type':'paragraph'}]}]},{'type':'tableRow','content':[{'type':'tableCell','attrs':"
                + "{'colspan':1,'rowspan':2,'colwidth':null},'content':[{'type':'paragraph'}]},{'type':'tableCell','attrs':{'colspan':1,"
                + "'rowspan':1,'colwidth':null},'content':[{'type':'paragraph'}]}]}]},"
                + "{'type':'image','attrs':{'src':'/api/v1/wiki/files/" + fileB + "/preview','alt':'그림','title':null,'width':null,"
                + "'height':null}}]}");

        ApiResponse saved = saveContent(member, page, 0, doc);
        assertThat(saved.status()).as(saved.body()).isEqualTo(200);
        assertThat(saved.<Integer>json("$.version")).isEqualTo(1);
        assertThat(saved.<String>json("$.updatedBy.id")).isEqualTo(member.id().toString());
        assertThat(docOf(page)).isEqualTo(doc);
        ApiResponse got = member.browser().get(pagePath(page));
        assertThat(got.body()).contains("\"doc\":" + doc + ",");

        JsonMapper mapper = JsonMapper.builder().build();
        String spaced = mapper.writerWithDefaultPrettyPrinter().writeValueAsString(mapper.readTree(doc));
        assertThat(spaced).isNotEqualTo(doc).contains("\n");
        assertThat(saveContent(member, page, 1, spaced).status()).isEqualTo(200);
        assertThat(docOf(page)).isEqualTo(doc);
        assertThat(versionOf(page)).isEqualTo(2);
    }

    /** AC-361: 낡은 version 409 — 본문 그대로. */
    @Test
    @Tag("AC-361")
    void staleVersionIs409AndLeavesTheContentUnchanged() {
        String page = createPage(member, world.w1(), "낡은 판");
        String first = linkTo("https://example.com/1");
        assertThat(saveContent(member, page, 0, first).status()).isEqualTo(200);
        ApiResponse stale = saveContent(member, page, 0, linkTo("https://example.com/2"));
        assertThat(stale.status()).isEqualTo(409);
        assertThat(stale.code()).isEqualTo("VERSION_CONFLICT");
        assertThat(stale.<Integer>json("$.currentVersion")).isEqualTo(1);
        assertThat(docOf(page)).isEqualTo(first);
        assertThat(versionOf(page)).isEqualTo(1);
    }

    /** AC-361: 요청 본문 1 MiB 는 받고 1 MiB + 1 은 413(선언 길이가 넘으면 읽지 않는다) — 본문 그대로. */
    @Test
    @Tag("AC-361")
    void bodyOverOneMebibyteIs413() {
        String page = createPage(member, world.w1(), "큰 본문");
        ApiResponse exact = putRaw(member, page, MediaType.APPLICATION_JSON_VALUE, bodyOfSize(0, LIMIT));
        assertThat(exact.status()).as(exact.body()).isEqualTo(200);
        assertThat(docOf(page).length()).isGreaterThan(LIMIT - 200);

        ApiResponse over = putRaw(member, page, MediaType.APPLICATION_JSON_VALUE, bodyOfSize(1, LIMIT + 1));
        assertThat(over.status()).isEqualTo(413);
        assertThat(over.code()).isEqualTo("PAYLOAD_TOO_LARGE");
        assertThat(versionOf(page)).isEqualTo(1);
    }

    /** AC-361: JSON 이 아닌 Content-Type(없음 포함) 415 · CSRF 헤더 없음 403 · 휴지통·없음·비구성원 404. */
    @Test
    @Tag("AC-361")
    void rejectsWrongMediaTypeMissingCsrfAndUnreadablePages() {
        String page = createPage(member, world.w1(), "형식");
        byte[] valid = ("{\"version\":0,\"doc\":" + EMPTY + "}").getBytes(StandardCharsets.UTF_8);
        for (String type : new String[] {MediaType.TEXT_PLAIN_VALUE, "application/x-www-form-urlencoded", "application/merge-patch+json", null}) {
            ApiResponse response = putRaw(member, page, type, valid);
            assertThat(response.status()).as(String.valueOf(type)).isEqualTo(415);
            assertThat(response.code()).isEqualTo("UNSUPPORTED_MEDIA_TYPE");
        }
        assertThat(putRaw(member, page, "application/json;charset=UTF-8", valid).status()).isEqualTo(200);

        ApiResponse noCsrf = member.browser().withoutCsrfHeader().put(contentPath(page), "{\"version\":1,\"doc\":" + EMPTY + "}");
        assertThat(noCsrf.status()).isEqualTo(403);
        assertThat(noCsrf.code()).isEqualTo("CSRF_INVALID");

        ApiResponse outsider = saveContent(world.outsider(), page, 1, EMPTY);
        ApiResponse random = saveContent(member, UUID.randomUUID().toString(), 0, EMPTY);
        assertThat(outsider.status()).isEqualTo(404);
        assertThat(random.status()).isEqualTo(404);
        assertThat(outsider.code()).isEqualTo("RESOURCE_NOT_FOUND");

        assertThat(trash(member, page, 1).status()).isEqualTo(200);
        ApiResponse trashed = saveContent(member, page, 1, linkTo("https://example.com/after-trash"));
        assertThat(trashed.status()).isEqualTo(404);
        assertThat(trashed.code()).isEqualTo("RESOURCE_NOT_FOUND");
        assertThat(versionOf(page)).isEqualTo(1);
    }

    /** AC-362: 허용 목록 위반은 API 에서도 400 VALIDATION_FAILED 와 doc… 경로 — 본문 그대로. */
    @Test
    @Tag("AC-362")
    void allowlistViolationsAre400WithADocPath() {
        String page = createPage(member, world.w1(), "허용 목록");
        Map<String, String> cases = Map.of(
                json("{'type':'doc','content':[{'type':'script'}]}"), "doc.content[0].type",
                linkTo("javascript:alert(1)"), "doc.content[0].content[0].marks[0].attrs.href",
                json("{'type':'doc','content':[{'type':'paragraph','content':[{'type':'text','text':''}]}]}"), "doc.content[0].content[0].text",
                json("{'type':'doc','content':[{'type':'heading','attrs':{'level':1,'level':2}}]}"), "doc.content[0].attrs",
                imageOf("0192a3b4-c5d6-7e8f-9a0b-1c2d3e4f5a6b").replace("/preview", "/download"), "doc.content[0].attrs.src");
        cases.forEach((doc, field) -> {
            ApiResponse response = saveContent(member, page, 0, doc);
            assertThat(response.status()).as(field).isEqualTo(400);
            assertThat(response.code()).isEqualTo("VALIDATION_FAILED");
            assertThat(response.<String>json("$.fieldErrors[0].field")).isEqualTo(field);
        });
        ApiResponse malformed = saveContent(member, page, 0, "{\"type\":");
        assertThat(malformed.status()).isEqualTo(400);
        assertThat(malformed.code()).isEqualTo("MALFORMED_REQUEST");
        assertThat(docOf(page)).isEqualTo(EMPTY);
        assertThat(versionOf(page)).isZero();
    }

    /**
     * AC-364 · P-21: 새로 넣은 참조가 다른 워크스페이스의 위키 파일이거나 무작위 UUID 면 422 WIKI_FILE_REFERENCE_INVALID(링크·이미지 모두).
     * 같은 워크스페이스의 지운 파일은 상태 무관이라 받는다.
     */
    @Test
    @Tag("AC-364")
    void newlyIntroducedReferencesMustBeWikiFilesOfTheSameWorkspace() {
        String page = createPage(member, world.w1(), "참조");
        String otherPage = createPage(other.wsmember2(), other.w1(), "다른 곳");
        String foreign = insertWikiFile(other.w1(), otherPage, other.wsmember2().id(), false);
        String random = UUID.randomUUID().toString();
        for (String doc : List.of(linkTo(download(foreign)), imageOf(foreign), linkTo(download(random)), imageOf(random),
                linkTo("/api/v1/wiki/files/" + foreign + "/preview"))) {
            ApiResponse response = saveContent(member, page, 0, doc);
            assertThat(response.status()).as(doc).isEqualTo(422);
            assertThat(response.code()).isEqualTo("WIKI_FILE_REFERENCE_INVALID");
        }
        assertThat(docOf(page)).isEqualTo(EMPTY);

        String softDeleted = insertWikiFile(world.w1(), page, member.id(), true);
        assertThat(saveContent(member, page, 0, imageOf(softDeleted)).status()).isEqualTo(200);
    }

    /** AC-364: 이미 저장된 참조는 그 파일이 영구 삭제된 뒤에도 저장된다 — 같은 참조에 새 참조를 더하면 새 것만 본다. */
    @Test
    @Tag("AC-364")
    void anAlreadyStoredReferenceStaysSaveableAfterItsFileIsPurged() {
        String page = createPage(member, world.w1(), "죽은 링크");
        String file = insertWikiFile(world.w1(), page, member.id(), false);
        assertThat(saveContent(member, page, 0, linkTo(download(file))).status()).isEqualTo(200);
        jdbc.sql("DELETE FROM wiki_files WHERE id = :id").param("id", UUID.fromString(file)).update();

        String both = doc(linkParagraph(download(file)), imageBlock(file));
        assertThat(saveContent(member, page, 1, both).status()).as("same id, other form — already stored").isEqualTo(200);
        String plusRandom = doc(linkParagraph(download(file)), imageBlock(file), imageBlock(UUID.randomUUID().toString()));
        ApiResponse withNew = saveContent(member, page, 2, plusRandom);
        assertThat(withNew.status()).isEqualTo(422);
        assertThat(withNew.code()).isEqualTo("WIKI_FILE_REFERENCE_INVALID");
        assertThat(saveContent(member, page, 2, linkTo(download(file))).status()).isEqualTo(200);
    }

    /** 글 속의 파일 경로는 참조가 아니다 — 그것을 다음 저장에서 링크로 바꾸면 새 참조로 판정한다(우회 없음). */
    @Test
    @Tag("AC-364")
    void aFilePathWrittenAsTextDoesNotCountAsAStoredReference() {
        String page = createPage(member, world.w1(), "글 속 경로");
        String random = UUID.randomUUID().toString();
        String asText = json("{'type':'doc','content':[{'type':'paragraph','content':[{'type':'text','text':'" + download(random) + "'}]}]}");
        assertThat(saveContent(member, page, 0, asText).status()).isEqualTo(200);
        assertThat(saveContent(member, page, 1, linkTo(download(random))).status()).isEqualTo(422);
    }

    /**
     * 판정 순서(ADR-013 §3.6, README §2.2): 415 가 413 보다 먼저 · 413·400 이 경로 404 보다 먼저(요청 형식 → 리소스) · 낡은 version 409 가 무효 참조
     * 422 보다 먼저 · 형식이 틀린 경로 ID 는 인자 바인딩(본문 판독 전)에서 404.
     */
    @Test
    @Tag("AC-361")
    void checkOrderIsMediaTypeSizeFormatAccessVersionThenReferences() {
        String page = createPage(member, world.w1(), "순서");
        String random = UUID.randomUUID().toString();
        byte[] oversized = bodyOfSize(0, LIMIT + 1);

        assertThat(putRaw(member, page, MediaType.TEXT_PLAIN_VALUE, oversized).status()).isEqualTo(415);
        assertThat(putRaw(member, random, MediaType.APPLICATION_JSON_VALUE, oversized).status()).isEqualTo(413);
        ApiResponse invalidOnMissing = saveContent(member, random, 0, linkTo("javascript:x"));
        assertThat(invalidOnMissing.status()).isEqualTo(400);
        assertThat(invalidOnMissing.code()).isEqualTo("VALIDATION_FAILED");
        assertThat(saveContent(world.outsider(), page, 5, linkTo(download(random))).status()).isEqualTo(404);

        assertThat(saveContent(member, page, 0, EMPTY).status()).isEqualTo(200);
        ApiResponse staleAndInvalid = saveContent(member, page, 0, linkTo(download(random)));
        assertThat(staleAndInvalid.status()).isEqualTo(409);
        assertThat(staleAndInvalid.code()).isEqualTo("VERSION_CONFLICT");
        assertThat(saveContent(member, page, 1, linkTo(download(random))).code()).isEqualTo("WIKI_FILE_REFERENCE_INVALID");

        ApiResponse badPathId = member.browser().put("/api/v1/wiki/pages/not-a-uuid/content", "{\"version\":0,\"doc\":{}}");
        assertThat(badPathId.status()).isEqualTo(404);
    }
}
