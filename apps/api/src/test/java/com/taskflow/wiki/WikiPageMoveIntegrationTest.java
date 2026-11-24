package com.taskflow.wiki;

import static com.taskflow.support.api.WikiApi.create;
import static com.taskflow.support.api.WikiApi.createPage;
import static com.taskflow.support.api.WikiApi.list;
import static com.taskflow.support.api.WikiApi.move;
import static com.taskflow.support.api.WikiApi.pagePath;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.wiki.domain.WikiTreeRules;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 위키 페이지 옮기기 (계약 {@code moveWikiPage}, 카드 W4, AC-358, FR-353·FR-355, ADR-013 §3.3) — 다시 매기기, 422/409, 판정 순서(Queen 결정
 * R2·R3 — README §17.5). 동시 순환 경쟁은 {@link WikiPageLockIntegrationTest}.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class WikiPageMoveIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private ProjectWorld world;
    private RegisteredUser member;

    @BeforeAll
    void createWorld() {
        world = ProjectWorld.create(new TestApi(mockMvc), "wikimove");
        member = world.wsmember2();
    }

    /** 맨 앞(null)·다른 부모 아래·같은 부모 안 — 원래·대상 형제 모두 0..n−1, 어느 페이지의 version·updatedAt·updatedBy 도 그대로. */
    @Test
    @Tag("AC-358")
    void movesRenumberBothSiblingListsWithoutTouchingVersions() {
        String w = createWorkspaceWithMember("이동 순서");
        String a = createPage(member, w, "A");
        String b = createPage(member, w, "B");
        String c = createPage(member, w, "C");
        String a1 = createPage(member, w, "A1", a, null);
        String a2 = createPage(member, w, "A2", a, null);
        Map<String, Object> before = itemById(w, c);

        ApiResponse front = move(world.owner1(), c, null, null).expectStatus(200);
        assertThat(front.jsonMap()).containsEntry("position", 0).containsEntry("parentId", null)
                .containsEntry("version", 0).containsEntry("updatedAt", before.get("updatedAt"))
                .containsEntry("updatedBy", before.get("updatedBy")).containsEntry("createdBy", before.get("createdBy"))
                .doesNotContainKey("doc");
        assertThat(tree(w)).isEqualTo(Map.of(c, "root:0", a, "root:1", b, "root:2", a1, a + ":0", a2, a + ":1"));

        move(member, a2, null, c).expectStatus(200);
        assertThat(tree(w)).isEqualTo(Map.of(c, "root:0", a2, "root:1", a, "root:2", b, "root:3", a1, a + ":0"));

        move(member, b, a, a1).expectStatus(200);
        assertThat(tree(w)).isEqualTo(Map.of(c, "root:0", a2, "root:1", a, "root:2", a1, a + ":0", b, a + ":1"));

        move(member, a1, a, b).expectStatus(200);
        assertThat(tree(w)).as("같은 부모 안에서 뒤로").isEqualTo(
                Map.of(c, "root:0", a2, "root:1", a, "root:2", b, a + ":0", a1, a + ":1"));
        move(member, a1, a, b).expectStatus(200);
        assertThat(tree(w)).as("이미 그 자리면 그대로").isEqualTo(
                Map.of(c, "root:0", a2, "root:1", a, "root:2", b, a + ":0", a1, a + ":1"));
        assertThat(list(member, w)).extracting(item -> item.get("version")).as("이동은 version 을 바꾸지 않는다").containsOnly(0);
    }

    /** AC-358: 자기 아래·자손 아래·자기 뒤(R3) 422 {@code WIKI_MOVE_INVALID}, 결과 깊이 11 은 422 {@code LIMIT_EXCEEDED}, 낡은 afterPageId 409. */
    @Test
    @Tag("AC-358")
    void invalidMovesAreRejectedAndLeaveTheTreeUnchanged() {
        String w = createWorkspaceWithMember("이동 거부");
        String a = createPage(member, w, "A");
        String a1 = createPage(member, w, "A1", a, null);
        String a11 = createPage(member, w, "A11", a1, null);
        String b = createPage(member, w, "B");
        Map<String, String> original = tree(w);

        move(member, a, a, null).expectProblem(422, "WIKI_MOVE_INVALID");
        move(member, a, a11, null).expectProblem(422, "WIKI_MOVE_INVALID");
        move(member, a, null, a).expectProblem(422, "WIKI_MOVE_INVALID");
        move(member, a1, a, a1).expectProblem(422, "WIKI_MOVE_INVALID");

        ApiResponse stale = move(member, b, a, a11).expectProblem(409, "VERSION_CONFLICT");
        assertThat(stale.<Integer>json("$.currentVersion")).as("옮기는 페이지의 지금 version(README §17.5-5)").isZero();
        move(member, b, null, a11).expectProblem(409, "VERSION_CONFLICT");
        move(member, b, a, UUID.randomUUID().toString()).expectProblem(409, "VERSION_CONFLICT");

        move(member, b, UUID.randomUUID().toString(), null).expectProblem(404, "RESOURCE_NOT_FOUND");
        String foreign = createPage(world.outsider(), world.w2(), "다른 워크스페이스");
        move(member, b, foreign, null).expectProblem(404, "RESOURCE_NOT_FOUND");
        move(member, UUID.randomUUID().toString(), null, null).expectProblem(404, "RESOURCE_NOT_FOUND");
        assertThat(tree(w)).isEqualTo(original);

        // 결과 깊이: 높이 2 인 A1 하위 트리를 깊이 9 아래로 → 9 + 2 = 11
        String deep = chain(w, b, WikiTreeRules.MAX_DEPTH - 2);
        move(member, a1, deep, null).expectProblem(422, "LIMIT_EXCEEDED");
        assertThat(move(member, a11, deep, null).expectStatus(200).<String>json("$.parentId")).as("잎은 깊이 10 까지 된다")
                .isEqualTo(deep);
    }

    /** 판정 순서(R2): 404 부모 → 409 afterPageId → 422 WIKI_MOVE_INVALID → 422 LIMIT_EXCEEDED — 이동과 생성 모두. 요청 형식 400 이 맨 앞. */
    @Test
    @Tag("AC-358")
    void checksRunInTheDecidedOrder() {
        String w = createWorkspaceWithMember("판정 순서");
        String a = createPage(member, w, "A");
        String b = createPage(member, w, "B");
        String deepUnderA = chain(w, a, WikiTreeRules.MAX_DEPTH - 1);
        String random = UUID.randomUUID().toString();

        move(member, b, random, random).expectProblem(404, "RESOURCE_NOT_FOUND");
        move(member, a, deepUnderA, b).expectProblem(409, "VERSION_CONFLICT");
        // 순환이면서 깊이 초과 — 순환이 먼저
        move(member, a, deepUnderA, null).expectProblem(422, "WIKI_MOVE_INVALID");
        // 자기 뒤인데 대상 부모의 자식이 아님 — 409 가 먼저(R2)
        move(member, b, a, b).expectProblem(409, "VERSION_CONFLICT");

        create(member, w, "새 페이지", random, random).expectProblem(404, "RESOURCE_NOT_FOUND");
        ApiResponse createConflict = create(member, w, "새 페이지", deepUnderA, a).expectProblem(409, "VERSION_CONFLICT");
        assertThat(createConflict.<Integer>json("$.currentVersion")).as("생성의 409 는 0(README §17.5-5)").isZero();
        create(member, w, "새 페이지", deepUnderA, null).expectProblem(422, "LIMIT_EXCEEDED");

        Map<String, Object> missing = new HashMap<>();
        missing.put("afterPageId", null);
        ApiResponse noParent = member.browser().post(pagePath(a) + "/move", missing).expectProblem(400, "VALIDATION_FAILED");
        assertThat(noParent.<List<String>>json("$.fieldErrors[*].field")).containsExactly("parentId");
        // 요청 형식 400 이 접근 404 보다 먼저
        ApiResponse empty = world.outsider().browser().post(pagePath(a) + "/move", Map.of())
                .expectProblem(400, "VALIDATION_FAILED");
        assertThat(empty.<List<String>>json("$.fieldErrors[*].code")).containsExactly("REQUIRED", "REQUIRED");
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────

    private String createWorkspaceWithMember(String name) {
        String w = ProjectWorld.createWorkspace(world.owner1(), name);
        ProjectWorld.addWorkspaceMember(world.owner1(), w, member, "MEMBER");
        return w;
    }

    /** {@code parent} 아래로 {@code length} 단계 사슬을 만들고 맨 끝 페이지 ID 를 돌려준다. */
    private String chain(String w, String parent, int length) {
        String current = parent;
        for (int i = 0; i < length; i++) {
            current = createPage(member, w, "사슬 " + i, current, null);
        }
        return current;
    }

    private Map<String, Object> itemById(String w, String id) {
        return list(member, w).stream().filter(item -> id.equals(item.get("id"))).findFirst().orElseThrow();
    }

    /** 살아 있는 페이지 → "부모:position"(DB 값) — 사슬 페이지는 빼지 않는다(호출자가 비교할 범위만 만든다). */
    private Map<String, String> tree(String w) {
        return jdbc.sql("""
                SELECT id, parent_id, position FROM wiki_pages
                 WHERE workspace_id = :w AND deleted_at IS NULL AND title NOT LIKE '사슬 %'
                """).param("w", UUID.fromString(w))
                .query((rs, rowNum) -> Map.entry(rs.getString("id"),
                        (rs.getString("parent_id") == null ? "root" : rs.getString("parent_id")) + ":" + rs.getInt("position")))
                .list().stream().collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }
}
