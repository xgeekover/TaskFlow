package com.taskflow.wiki;

import static com.taskflow.support.api.WikiApi.createPage;
import static com.taskflow.support.api.WikiApi.list;
import static com.taskflow.support.api.WikiApi.move;
import static com.taskflow.support.api.WikiApi.pagePath;
import static com.taskflow.support.api.WikiApi.purge;
import static com.taskflow.support.api.WikiApi.rename;
import static com.taskflow.support.api.WikiApi.restore;
import static com.taskflow.support.api.WikiApi.trash;
import static com.taskflow.support.api.WikiApi.trashList;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.wiki.domain.WikiTreeRules;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 위키 휴지통 — 보내기·목록·복원·영구 삭제 (카드 W5, AC-360, FR-354·FR-365, ADR-013 §3.3, README §17.5). 묶음 = 뿌리와 그 살아 있는 자손,
 * 복원 자리(원래 부모 / 루트의 맨 뒤), 영구 삭제 순서(다른 묶음 떼기 → 잎부터 → 뿌리), 감사 행, {@code version} 불변, 멱등 아님(재요청 404).
 */
class WikiTrashIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private ProjectWorld world;

    @BeforeEach
    void setUp() {
        world = ProjectWorld.create(new TestApi(mockMvc), "wikitrash");
    }

    /**
     * AC-360: 자손이 3단계인 페이지를 보내면 자손까지 모두 숨고(목록·GET 404) 남은 형제가 다시 매겨진다. 휴지통 목록에는 뿌리 하나(pageCount 4).
     * 복원은 원래 부모 아래 맨 뒤로 — 묶음 모양 그대로, 어느 페이지의 version·updatedAt·updatedBy 도 바뀌지 않는다(README §17.5). 감사 행 둘.
     */
    @Test
    @Tag("AC-360")
    void trashHidesTheSubtreeAndRestoreReturnsItUnderTheOriginalParent() {
        RegisteredUser member = world.wsmember2();
        String w = world.w1();
        String parent = createPage(member, w, "부모");
        String a = createPage(member, w, "A", parent, null);
        String a1 = createPage(member, w, "A1", a, null);
        String a2 = createPage(member, w, "A2", a1, null);
        String a3 = createPage(member, w, "A3", a2, null);
        String sibling = createPage(member, w, "형제", parent, a);
        String other = createPage(member, w, "형제 2", parent, sibling);
        List<Map<String, Object>> before = list(member, w);

        ApiResponse trashed = trash(member, a, 0).expectStatus(200);
        assertThat(trashed.<String>json("$.id")).isEqualTo(a);
        assertThat(trashed.<String>json("$.title")).isEqualTo("A");
        assertThat(trashed.<Integer>json("$.pageCount")).isEqualTo(4);
        assertThat(trashed.<String>json("$.deletedBy.id")).isEqualTo(member.id().toString());
        assertThat(trashed.<String>json("$.deletedAt")).isNotBlank();

        assertThat(list(member, w)).extracting(item -> item.get("id")).doesNotContain(a, a1, a2, a3).contains(parent, sibling, other);
        for (String hidden : List.of(a, a1, a2, a3)) {
            member.browser().get(pagePath(hidden)).expectProblem(404, "RESOURCE_NOT_FOUND");
        }
        assertThat(positionOf(sibling)).as("남은 형제는 0..n−1").isZero();
        assertThat(positionOf(other)).isEqualTo(1);
        assertThat(trashList(member, w)).singleElement().satisfies(entry -> {
            assertThat(entry).containsEntry("id", a).containsEntry("pageCount", 4).containsEntry("title", "A");
            assertThat(entry.keySet()).containsExactly("id", "title", "deletedAt", "deletedBy", "pageCount");
        });
        assertThat(count("SELECT COUNT(*) FROM wiki_pages WHERE trash_root_id = :id", a)).isEqualTo(4);

        ApiResponse restored = restore(member, a).expectStatus(200);
        assertThat(restored.<String>json("$.parentId")).isEqualTo(parent);
        assertThat(restored.<Integer>json("$.position")).as("원래 부모의 맨 뒤").isEqualTo(2);
        assertThat(trashList(member, w)).isEmpty();
        assertThat(member.browser().get(pagePath(a3)).expectStatus(200).<String>json("$.parentId")).isEqualTo(a2);
        assertThat(count("SELECT COUNT(*) FROM wiki_pages WHERE workspace_id = :id AND deleted_at IS NULL", w)).isEqualTo(7);

        // version·updatedAt·updatedBy 는 어느 페이지에서도 그대로(자리만 바뀐 a·sibling·other 포함) — README §17.5
        Map<Object, Map<String, Object>> after = byId(list(member, w));
        for (Map<String, Object> page : before) {
            Map<String, Object> now = after.get(page.get("id"));
            assertThat(now).as("페이지 %s", page.get("title"))
                    .containsEntry("version", page.get("version"))
                    .containsEntry("updatedAt", page.get("updatedAt"))
                    .containsEntry("updatedBy", page.get("updatedBy"));
        }
        assertThat(rename(member, a, 0, "A 새 이름").expectStatus(200).<Integer>json("$.version"))
                .as("복원 전의 version 으로 저장된다").isEqualTo(1);

        assertThat(auditRows("WIKI_PAGE_TRASHED", a)).singleElement().satisfies(row -> {
            assertThat(row).containsEntry("actor_id", member.id().toString()).containsEntry("workspace_id", w)
                    .containsEntry("target_type", "WIKI_PAGE");
            assertThat(row).containsEntry("page_count", "4");
            assertThat((String) row.get("details")).doesNotContain("A1").doesNotContain("부모").doesNotContain("\"A\"");
        });
        assertThat(auditRows("WIKI_PAGE_RESTORED", a)).singleElement()
                .satisfies(row -> assertThat(row).containsEntry("to_root", "0").containsEntry("page_count", "4"));
    }

    /** R4(README §17.5): 멱등이 아니다 — 다시 보내기·다시 복원은 404. 낡은 version 은 409 + currentVersion, 아무것도 바뀌지 않는다. */
    @Test
    @Tag("AC-360")
    void trashAndRestoreAreNotIdempotentAndTrashChecksTheVersion() {
        RegisteredUser member = world.wsmember2();
        String w = world.w1();
        String page = createPage(member, w, "판");
        rename(member, page, 0, "판 1").expectStatus(200);

        ApiResponse stale = trash(member, page, 0).expectProblem(409, "VERSION_CONFLICT");
        assertThat(stale.<Integer>json("$.currentVersion")).isEqualTo(1);
        assertThat(trashList(member, w)).isEmpty();
        member.browser().post(pagePath(page) + "/trash", Map.of()).expectProblem(400, "VALIDATION_FAILED");

        trash(member, page, 1).expectStatus(200);
        trash(member, page, 1).expectProblem(404, "RESOURCE_NOT_FOUND");
        restore(member, page).expectStatus(200);
        restore(member, page).expectProblem(404, "RESOURCE_NOT_FOUND");
        assertThat(auditRows("WIKI_PAGE_TRASHED", page)).hasSize(1);
        assertThat(auditRows("WIKI_PAGE_RESTORED", page)).hasSize(1);
    }

    /**
     * AC-360: 복원 대체 위치 — 원래 부모가 그사이 휴지통에 갔으면 루트의 맨 뒤, 원래 부모가 살아 있어도 결과 깊이가 10 을 넘으면 루트의 맨 뒤.
     * 먼저 따로 보낸 아래 묶음은 위 묶음에 섞이지 않는다(목록에 둘, 각각의 pageCount).
     */
    @Test
    @Tag("AC-360")
    void restoreFallsBackToTheEndOfTheRootLevel() {
        RegisteredUser owner = world.owner1();
        String w = ProjectWorld.createWorkspace(owner, "복원 자리");
        String first = createPage(owner, w, "루트 1");
        String parent = createPage(owner, w, "부모");
        String child = createPage(owner, w, "자식", parent, null);
        String grandchild = createPage(owner, w, "손자", child, null);
        trash(owner, child, 0).expectStatus(200);
        trash(owner, parent, 0).expectStatus(200);
        assertThat(trashList(owner, w)).as("최근 것 먼저 — 따로 보낸 묶음은 따로")
                .extracting(entry -> entry.get("id"), entry -> entry.get("pageCount"))
                .containsExactly(org.assertj.core.groups.Tuple.tuple(parent, 1), org.assertj.core.groups.Tuple.tuple(child, 2));

        ApiResponse toRoot = restore(owner, child).expectStatus(200);
        assertThat(toRoot.<String>json("$.parentId")).as("부모가 휴지통 — 루트로").isNull();
        assertThat(toRoot.<Integer>json("$.position")).as("루트의 맨 뒤").isEqualTo(1);
        assertThat(owner.browser().get(pagePath(grandchild)).expectStatus(200).<String>json("$.parentId")).isEqualTo(child);
        assertThat(auditRows("WIKI_PAGE_RESTORED", child)).singleElement()
                .satisfies(row -> assertThat(row).containsEntry("to_root", "1").containsEntry("page_count", "2"));
        assertThat(restore(owner, parent).expectStatus(200).<Integer>json("$.position")).isEqualTo(2);
        assertThat(positionOf(first)).isZero();

        // 깊이: 부모 D5(깊이 5) 아래 높이 5 의 묶음 → 부모를 깊이 7 로 옮긴 뒤 복원하면 12 > 10 이라 루트로
        List<String> chain = chain(owner, w, null, 5, "D");
        List<String> bundle = chain(owner, w, chain.getLast(), 5, "B");
        trash(owner, bundle.getFirst(), 0).expectStatus(200);
        String e2 = createPage(owner, w, "E2", createPage(owner, w, "E1"), null);
        move(owner, chain.getFirst(), e2, null).expectStatus(200);
        ApiResponse tooDeep = restore(owner, bundle.getFirst()).expectStatus(200);
        assertThat(tooDeep.<String>json("$.parentId")).as("깊이 7 + 5 > " + WikiTreeRules.MAX_DEPTH + " — 루트로").isNull();
        assertThat(owner.browser().get(pagePath(bundle.getLast())).expectStatus(200).<String>json("$.parentId"))
                .isEqualTo(bundle.get(3));

        // 깊이가 맞으면 원래 부모로: 다시 보내고 부모를 루트 가까이 되돌린 뒤
        move(owner, bundle.getFirst(), chain.getLast(), null).expectProblem(422, "LIMIT_EXCEEDED");
        move(owner, chain.getFirst(), null, null).expectStatus(200);
        move(owner, bundle.getFirst(), chain.getLast(), null).expectStatus(200);
        trash(owner, bundle.getFirst(), 0).expectStatus(200);
        assertThat(restore(owner, bundle.getFirst()).expectStatus(200).<String>json("$.parentId")).isEqualTo(chain.getLast());
    }

    /**
     * AC-360: MEMBER(보낸 사람이어도) 영구 삭제 403, ADMIN 204 이고 행이 없어진다. 부모가 영구 삭제된 다른 휴지통 묶음은 {@code parent_id} NULL(그
     * 묶음은 휴지통에 남고, 복원하면 루트로). 감사 행 {@code WIKI_PAGE_PURGED}. 다시 영구 삭제·복원은 404.
     */
    @Test
    @Tag("AC-360")
    void purgeIsForAdminsDeletesTheRowsAndDetachesOtherBundles() {
        RegisteredUser member = world.wsmember2();
        RegisteredUser admin = world.admin1();
        String w = world.w1();
        String root = createPage(member, w, "지울 뿌리");
        String child = createPage(member, w, "지울 자식", root, null);
        createPage(member, w, "지울 손자", child, null);
        String separate = createPage(member, w, "따로 보낸", child, null);
        String separateChild = createPage(member, w, "따로 보낸 자식", separate, null);
        trash(member, separate, 0).expectStatus(200);
        trash(member, root, 0).expectStatus(200);

        purge(member, root).expectProblem(403, "ACCESS_DENIED");
        assertThat(count("SELECT COUNT(*) FROM wiki_pages WHERE trash_root_id = :id", root)).isEqualTo(3);

        purge(admin, root).expectStatus(204);
        assertThat(count("SELECT COUNT(*) FROM wiki_pages WHERE trash_root_id = :id", root)).isZero();
        assertThat(count("SELECT COUNT(*) FROM wiki_pages WHERE id = :id", root)).isZero();
        assertThat(count("SELECT COUNT(*) FROM wiki_pages WHERE id = :id AND parent_id IS NULL AND trash_root_id = id", separate))
                .as("부모가 영구 삭제된 다른 묶음은 루트로(휴지통에 남는다)").isEqualTo(1);
        assertThat(trashList(member, w)).extracting(entry -> entry.get("id")).containsExactly(separate);
        assertThat(auditRows("WIKI_PAGE_PURGED", root)).singleElement().satisfies(row -> {
            assertThat(row).containsEntry("actor_id", admin.id().toString()).containsEntry("target_type", "WIKI_PAGE");
            assertThat(row).containsEntry("page_count", "3").containsEntry("detached", "1");
            assertThat((String) row.get("details")).doesNotContain("지울");
        });
        purge(admin, root).expectProblem(404, "RESOURCE_NOT_FOUND");
        restore(admin, root).expectProblem(404, "RESOURCE_NOT_FOUND");

        ApiResponse restored = restore(member, separate).expectStatus(200);
        assertThat(restored.<String>json("$.parentId")).isNull();
        assertThat(member.browser().get(pagePath(separateChild)).expectStatus(200).<String>json("$.parentId")).isEqualTo(separate);
    }

    /** AC-360: 10단계 묶음도 FK 오류 없이 잎부터 지워진다(RESTRICT 자기 FK — INV-48). 한도까지 찬 깊이 10 사슬. */
    @Test
    @Tag("AC-360")
    void aTenLevelBundlePurgesLeafFirstWithoutForeignKeyErrors() {
        RegisteredUser owner = world.owner1();
        String w = ProjectWorld.createWorkspace(owner, "깊은 묶음");
        List<String> chain = chain(owner, w, null, WikiTreeRules.MAX_DEPTH, "깊이");
        String sibling = createPage(owner, w, "깊이 3 의 형제", chain.get(1), chain.get(2));
        trash(owner, chain.getFirst(), 0).expectStatus(200);
        assertThat(trashList(owner, w)).singleElement().satisfies(entry -> assertThat(entry).containsEntry("pageCount", 11));

        purge(owner, chain.getFirst()).expectStatus(204);
        assertThat(count("SELECT COUNT(*) FROM wiki_pages WHERE workspace_id = :id", w)).isZero();
        assertThat(sibling).isNotBlank();
        assertThat(auditRows("WIKI_PAGE_PURGED", chain.getFirst())).singleElement()
                .satisfies(row -> assertThat(row).containsEntry("page_count", "11").containsEntry("detached", "0"));
    }

    private List<String> chain(RegisteredUser actor, String workspaceId, String parentId, int length, String prefix) {
        List<String> ids = new ArrayList<>();
        String parent = parentId;
        for (int i = 1; i <= length; i++) {
            parent = createPage(actor, workspaceId, prefix + i, parent, null);
            ids.add(parent);
        }
        return ids;
    }

    private int positionOf(String pageId) {
        return jdbc.sql("SELECT position FROM wiki_pages WHERE id = :id").param("id", UUID.fromString(pageId)).query(Integer.class)
                .single();
    }

    private int count(String sql, String id) {
        return jdbc.sql(sql).param("id", UUID.fromString(id)).query(Integer.class).single();
    }

    private List<Map<String, Object>> auditRows(String eventType, String targetId) {
        return jdbc.sql("""
                SELECT CAST(actor_id AS CHAR) AS actor_id, CAST(workspace_id AS CHAR) AS workspace_id, target_type,
                       CAST(details AS CHAR) AS details, JSON_VALUE(details, '$.pageCount') AS page_count,
                       JSON_VALUE(details, '$.toRoot') AS to_root /* JSON true/false → '1'/'0' (MariaDB) */, JSON_VALUE(details, '$.detachedBundles') AS detached
                  FROM audit_logs WHERE event_type = :type AND target_id = :target
                """).param("type", eventType).param("target", UUID.fromString(targetId)).query().listOfRows();
    }

    private static Map<Object, Map<String, Object>> byId(List<Map<String, Object>> items) {
        Map<Object, Map<String, Object>> map = new java.util.HashMap<>();
        items.forEach(item -> map.put(item.get("id"), item));
        return map;
    }
}
