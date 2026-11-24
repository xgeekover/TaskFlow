package com.taskflow.wiki;

import static com.taskflow.support.api.WikiApi.create;
import static com.taskflow.support.api.WikiApi.createPage;
import static com.taskflow.support.api.WikiApi.list;
import static com.taskflow.support.api.WikiApi.pagePath;
import static com.taskflow.support.api.WikiApi.pagesPath;
import static com.taskflow.support.api.WikiApi.rename;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.SqlStatementCounter;
import com.taskflow.support.SqlStatementCounter.Measured;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.wiki.application.WikiPageService;
import com.taskflow.wiki.domain.WikiTreeRules;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 위키 트리 — 생성·목록·조회·이름 바꾸기와 한도 (계약 {@code createWikiPage}·{@code listWikiPages}·{@code getWikiPage}·{@code updateWikiPage},
 * 카드 W4, AC-357·AC-359, FR-350~352·FR-355·FR-356, NFR-227, ADR-013 §3.3).
 */
class WikiPageTreeIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JdbcTemplate jdbcTemplate;

    private TestApi api;

    @BeforeEach
    void setUp() {
        api = new TestApi(mockMvc);
    }

    /** AC-357: 맨 뒤·{@code afterPageId} 뒤 생성, 형제 0..n−1 다시 매기기(형제 version 그대로), 목록은 부모(루트 먼저) → position → id. */
    @Test
    @Tag("AC-357")
    void createInsertsAfterTheGivenSiblingAndRenumbersDensely() {
        ProjectWorld world = ProjectWorld.create(api, "wikitree");
        RegisteredUser member = world.wsmember2();
        String w = world.w1();

        String a = createPage(member, w, "A");
        String b = createPage(member, w, "B");
        String c = createPage(world.owner1(), w, "C");
        String d = createPage(member, w, "D", null, a);
        String a1 = createPage(member, w, "A1", a, null);
        String a2 = createPage(member, w, "A2", a, null);
        String a0 = createPage(member, w, "A0", a, a1);

        List<Map<String, Object>> items = list(member, w);
        assertThat(items).extracting(item -> item.get("id")).as("루트(부모 null) 먼저 → position, 그다음 A 의 자식")
                .containsExactly(a, d, b, c, a1, a0, a2);
        assertThat(items).extracting(item -> item.get("position")).containsExactly(0, 1, 2, 3, 0, 1, 2);
        assertThat(items).extracting(item -> item.get("version")).as("다시 매기기는 형제의 version 을 바꾸지 않는다")
                .containsOnly(0);
        Map<String, Object> first = items.getFirst();
        assertThat(first).containsEntry("title", "A").containsEntry("parentId", null)
                .containsEntry("createdBy", Map.of("id", member.id().toString(), "displayName", member.displayName()))
                .containsEntry("updatedBy", Map.of("id", member.id().toString(), "displayName", member.displayName()))
                .doesNotContainKey("doc");
        assertThat(items.get(3)).as("다른 사람이 만든 페이지 — createdBy 는 그 사람(R7)")
                .containsEntry("createdBy", Map.of("id", world.owner1().id().toString(), "displayName", world.owner1().displayName()));
        assertThat(positionsInDb(world.w1Id())).as("DB 의 형제 position 도 빽빽하다").isEqualTo(Map.of(
                UUID.fromString(a), 0, UUID.fromString(d), 1, UUID.fromString(b), 2, UUID.fromString(c), 3,
                UUID.fromString(a1), 0, UUID.fromString(a0), 1, UUID.fromString(a2), 2));
    }

    /** 생성 응답·조회는 빈 문서를 그대로(서버가 쓴 정규형 — R1), 제목은 걷어서, PERSONAL 워크스페이스에도 위키가 있다. */
    @Test
    @Tag("AC-357")
    void createdPageStartsWithTheCanonicalEmptyDocument() {
        RegisteredUser user = api.register("wikiempty");
        String w = user.personalWorkspaceId().toString();
        ApiResponse created = create(user, w, "  　첫 페이지 ", null, null).expectStatus(201);
        assertThat(created.jsonMap()).containsEntry("title", "첫 페이지").containsEntry("workspaceId", w)
                .containsEntry("parentId", null).containsEntry("position", 0).containsEntry("version", 0)
                .containsEntry("doc", Map.of("type", "doc", "content", List.of(Map.of("type", "paragraph"))));
        String id = created.json("$.id");
        ApiResponse got = user.browser().get(pagePath(id)).expectStatus(200);
        assertThat(got.body()).contains("\"doc\":" + WikiPageService.EMPTY_DOCUMENT);
        assertThat(jdbc.sql("SELECT content FROM wiki_pages WHERE id = :id").param("id", UUID.fromString(id))
                .query(String.class).single()).isEqualTo(WikiPageService.EMPTY_DOCUMENT);
    }

    /** AC-357: 낡은 version 의 이름 바꾸기는 409(+ currentVersion) 이고 제목이 그대로다. 바뀌면 version + 1, 같은 제목은 그대로 200. */
    @Test
    @Tag("AC-357")
    void renameChecksTheVersionAndNeverOverwritesSilently() {
        ProjectWorld world = ProjectWorld.create(api, "wikiren");
        String page = createPage(world.wsmember2(), world.w1(), "처음");

        ApiResponse renamed = rename(world.admin1(), page, 0, "  바뀐 이름 ").expectStatus(200);
        assertThat(renamed.jsonMap()).containsEntry("title", "바뀐 이름").containsEntry("version", 1)
                .containsEntry("createdBy", Map.of("id", world.wsmember2().id().toString(),
                        "displayName", world.wsmember2().displayName()))
                .containsEntry("updatedBy", Map.of("id", world.admin1().id().toString(),
                        "displayName", world.admin1().displayName()))
                .doesNotContainKey("doc");

        ApiResponse stale = rename(world.wsmember2(), page, 0, "덮어쓰기").expectProblem(409, "VERSION_CONFLICT");
        assertThat(stale.<Integer>json("$.currentVersion")).isEqualTo(1);
        assertThat(world.wsmember2().browser().get(pagePath(page)).expectStatus(200).jsonMap())
                .as("409 는 아무것도 바꾸지 않는다").containsEntry("title", "바뀐 이름").containsEntry("version", 1);

        assertThat(rename(world.wsmember2(), page, 1, "바뀐 이름").expectStatus(200).<Integer>json("$.version"))
                .as("같은 제목은 변화 없음 — version 그대로").isEqualTo(1);
        assertThat(rename(world.wsmember2(), page, 1, "세 번째").expectStatus(200).<Integer>json("$.version")).isEqualTo(2);
    }

    /** 제목 규칙(FR-350)과 요청 형식 400 이 리소스 접근 404 보다 먼저(README §2.2). */
    @Test
    void titlesAreValidatedBeforeAccess() {
        ProjectWorld world = ProjectWorld.create(api, "wikititle");
        String w = world.w1();
        String page = createPage(world.wsmember2(), w, "제목");
        assertField(create(world.wsmember2(), w, " \t ", null, null), "title", "REQUIRED");
        assertField(create(world.wsmember2(), w, "가".repeat(201), null, null), "title", "TOO_LONG");
        assertField(create(world.wsmember2(), w, "줄\n바꿈", null, null), "title", "INVALID_FORMAT");
        assertThat(createPage(world.wsmember2(), w, "😀".repeat(200))).as("200 코드 포인트(서로게이트 쌍 400 char)는 된다").isNotBlank();
        assertField(world.wsmember2().browser().post(pagesPath(w), Map.of("parentId", page)), "title", "REQUIRED");
        assertField(rename(world.wsmember2(), page, 0, "   "), "title", "REQUIRED");
        assertField(world.wsmember2().browser().patch(pagePath(page), Map.of("title", "x")), "version", "REQUIRED");
        assertThat(world.wsmember2().browser().post(pagesPath(w), Map.of("title", "x", "unknown", 1)).status())
                .as("알 수 없는 속성은 400 (additionalProperties: false)").isEqualTo(400);
        assertField(create(world.outsider(), w, " ", null, null), "title", "REQUIRED");
        assertField(rename(world.outsider(), page, 0, " "), "title", "REQUIRED");
        assertThat(list(world.wsmember2(), w)).extracting(item -> item.get("title")).containsExactly("제목", "😀".repeat(200));
    }

    /** AC-359: 휴지통 포함 2,000 번째는 201, 2,001 번째는 422 {@code LIMIT_EXCEEDED}(살아 있는 페이지가 2,000 보다 적어도). */
    @Test
    @Tag("AC-359")
    void theTwoThousandAndFirstPageIsRejectedCountingTrashedPages() {
        RegisteredUser owner = api.register("wikilimit");
        String w = ProjectWorld.createWorkspace(owner, "위키 한도");
        int trashed = 300;
        insertBulkPages(UUID.fromString(w), owner.id(), WikiTreeRules.MAX_PAGES_PER_WORKSPACE - 1, trashed);

        String last = createPage(owner, w, "2,000 번째");
        assertThat(list(owner, w)).as("살아 있는 페이지는 2,000 − 휴지통").hasSize(WikiTreeRules.MAX_PAGES_PER_WORKSPACE - trashed);
        create(owner, w, "2,001 번째", null, null).expectProblem(422, "LIMIT_EXCEEDED");
        create(owner, w, "2,001 번째 자식", last, null).expectProblem(422, "LIMIT_EXCEEDED");
        assertThat(jdbc.sql("SELECT COUNT(*) FROM wiki_pages WHERE workspace_id = :w").param("w", UUID.fromString(w))
                .query(Integer.class).single()).isEqualTo(WikiTreeRules.MAX_PAGES_PER_WORKSPACE);
    }

    /** AC-359 보조(FR-355): 깊이 10(루트 = 1)까지는 만들고 11 은 422 {@code LIMIT_EXCEEDED}. */
    @Test
    @Tag("AC-359")
    void pagesCannotBeCreatedDeeperThanTenLevels() {
        RegisteredUser owner = api.register("wikidepth");
        String w = owner.personalWorkspaceId().toString();
        List<String> chain = new ArrayList<>();
        String parent = null;
        for (int depth = 1; depth <= WikiTreeRules.MAX_DEPTH; depth++) {
            parent = createPage(owner, w, "깊이 " + depth, parent, null);
            chain.add(parent);
        }
        create(owner, w, "깊이 11", chain.getLast(), null).expectProblem(422, "LIMIT_EXCEEDED");
        assertThat(createPage(owner, w, "깊이 10 의 형제", chain.get(8), null)).isNotBlank();
    }

    /**
     * NFR-227: 목록은 페이지 수와 관계없이 같은 문장 수(N+1 없음) — 같은 문장이 두 번 나오지 않는다. 큰 워크스페이스의 페이지는 서로 다른 만든
     * 사람 4명·고친 사람 3명이 돌아가며 맡는다(W4 리뷰 R5 — 사용자마다 따로 읽는 N+1 도 드러나게).
     */
    @Test
    void listingUsesTheSameStatementsForAnyNumberOfPages() throws Exception {
        RegisteredUser owner = api.register("wikisql");
        String small = ProjectWorld.createWorkspace(owner, "작은 위키");
        String large = ProjectWorld.createWorkspace(owner, "큰 위키");
        for (int i = 0; i < 3; i++) {
            createPage(owner, small, "작은 " + i);
        }
        List<RegisteredUser> creators = List.of(owner, api.register("wikisql-c2"), api.register("wikisql-c3"), api.register("wikisql-c4"));
        List<RegisteredUser> updaters = List.of(api.register("wikisql-u1"), api.register("wikisql-u2"), creators.get(1));
        insertBulkPages(UUID.fromString(large), creators.stream().map(RegisteredUser::id).toList(),
                updaters.stream().map(RegisteredUser::id).toList(), 60);
        String child = createPage(owner, large, "자식", jdbc.sql("SELECT id FROM wiki_pages WHERE workspace_id = :w AND position = 0")
                .param("w", UUID.fromString(large)).query(String.class).single(), null);
        assertThat(child).isNotBlank();

        Measured<List<Map<String, Object>>> few = SqlStatementCounter.measure(() -> list(owner, small));
        Measured<List<Map<String, Object>>> many = SqlStatementCounter.measure(() -> list(owner, large));
        assertThat(few.result()).hasSize(3);
        assertThat(many.result()).hasSize(61);
        // 세션 저장소(Spring Session JDBC)의 문장은 마지막 접근 시각 갱신 주기에 따라 달라 빼고 센다 — 요청이 하는 일의 문장만.
        List<String> fewWork = withoutSessionStatements(few.statements());
        List<String> manyWork = withoutSessionStatements(many.statements());
        assertThat(manyWork).as("문장이 페이지 수에 따라 늘지 않는다(N+1 없음): %s", manyWork).isEqualTo(fewWork).doesNotHaveDuplicates();
        assertThat(manyWork).filteredOn(sql -> sql.contains("created_by_name")).as("페이지 목록은 한 문장").hasSize(1);
        assertThat(many.result()).extracting(item -> nameOf(item, "createdBy")).as("만든 사람 4명이 모두 이름으로 온다")
                .containsAll(creators.stream().map(RegisteredUser::displayName).toList());
        assertThat(many.result()).extracting(item -> nameOf(item, "updatedBy")).as("고친 사람 3명(+자식을 만든 소유자)이 모두 이름으로 온다")
                .containsAll(updaters.stream().map(RegisteredUser::displayName).toList());
    }

    @SuppressWarnings("unchecked")
    private static Object nameOf(Map<String, Object> item, String field) {
        return ((Map<String, Object>) item.get(field)).get("displayName");
    }

    private static List<String> withoutSessionStatements(List<String> statements) {
        return statements.stream().filter(sql -> !sql.contains("SPRING_SESSION")).toList();
    }

    private Map<UUID, Integer> positionsInDb(UUID workspaceId) {
        Map<UUID, Integer> positions = new java.util.HashMap<>();
        jdbc.sql("SELECT id, position FROM wiki_pages WHERE workspace_id = :w AND deleted_at IS NULL").param("w", workspaceId)
                .query((rs, rowNum) -> positions.put(rs.getObject("id", UUID.class), rs.getInt("position"))).list();
        return positions;
    }

    /** 루트 페이지 {@code count} 개를 SQL 로 넣는다 — 그중 앞의 {@code trashed} 개는 휴지통 묶음 뿌리(살아 있는 형제는 0..n−1 빽빽하게). */
    private void insertBulkPages(UUID workspaceId, UUID actorId, int count, int trashed) {
        insertBulkPages(workspaceId, List.of(actorId), List.of(actorId), count, trashed);
    }

    /** 살아 있는 루트 페이지 {@code count} 개 — i 번째 페이지는 {@code creators[i % n]} 가 만들고 {@code updaters[i % m]} 가 고쳤다. */
    private void insertBulkPages(UUID workspaceId, List<UUID> creators, List<UUID> updaters, int count) {
        insertBulkPages(workspaceId, creators, updaters, count, 0);
    }

    private void insertBulkPages(UUID workspaceId, List<UUID> creators, List<UUID> updaters, int count, int trashed) {
        Timestamp now = Timestamp.valueOf(LocalDateTime.of(2026, 11, 24, 0, 0));
        List<Object[]> rows = new ArrayList<>();
        int livePosition = 0;
        for (int i = 0; i < count; i++) {
            String id = UUID.randomUUID().toString();
            boolean inTrash = i < trashed;
            String createdBy = creators.get(i % creators.size()).toString();
            rows.add(new Object[] {id, workspaceId.toString(), inTrash ? i : livePosition++, "대량 " + i,
                    WikiPageService.EMPTY_DOCUMENT, createdBy, updaters.get(i % updaters.size()).toString(), inTrash ? now : null,
                    inTrash ? createdBy : null, inTrash ? id : null, now, now});
        }
        jdbcTemplate.batchUpdate("""
                INSERT INTO wiki_pages (id, workspace_id, parent_id, position, title, content, content_schema, created_by, updated_by,
                                        deleted_at, deleted_by, trash_root_id, version, created_at, updated_at)
                VALUES (?, ?, NULL, ?, ?, ?, 1, ?, ?, ?, ?, ?, 0, ?, ?)
                """, rows);
    }

    private static void assertField(ApiResponse response, String field, String code) {
        response.expectProblem(400, "VALIDATION_FAILED");
        assertThat(response.<List<Map<String, Object>>>json("$.fieldErrors")).singleElement()
                .satisfies(error -> assertThat(error).containsEntry("field", field).containsEntry("code", code));
    }
}
