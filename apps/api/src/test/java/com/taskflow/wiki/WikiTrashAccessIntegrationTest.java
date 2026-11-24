package com.taskflow.wiki;

import static com.taskflow.support.api.WikiApi.createPage;
import static com.taskflow.support.api.WikiApi.list;
import static com.taskflow.support.api.WikiApi.pagePath;
import static com.taskflow.support.api.WikiApi.purge;
import static com.taskflow.support.api.WikiApi.restore;
import static com.taskflow.support.api.WikiApi.trash;
import static com.taskflow.support.api.WikiApi.trashEntryPath;
import static com.taskflow.support.api.WikiApi.trashList;
import static com.taskflow.support.api.WikiApi.trashListPath;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiFunction;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 위키 휴지통의 역할 표와 접근 (카드 W5, AC-361·AC-356, FR-364, ADR-013 §3.4, D-010). 보내기 = 만든 사람 또는 ADMIN/OWNER, 복원 = 보낸 사람 또는
 * ADMIN/OWNER, 영구 삭제 = ADMIN/OWNER, 목록 = 구성원. 비구성원은 네 엔드포인트 모두 무작위 UUID 와 같은 404, 휴지통 경로에 살아 있는 페이지·묶음 안의
 * 뿌리가 아닌 페이지를 주면 404. CSRF 헤더 없는 쓰기 403. 403 은 아무것도 바꾸지 않고 제목을 내주지 않는다.
 *
 * <p>가드 깨뜨려 보기(CLAUDE.md §5 — 작업자 보고에 기록): {@code WikiTrashService} 의 {@code requireMayTrash}·{@code requireMayRestore}·
 * {@code requireMayPurge} 를 하나씩 빼면 {@link #theRoleTableDecidesWhoMayTrashRestoreAndPurge} 가, 비구성원 판정을 빼면
 * {@link #nonMembersGetTheSameNotFoundAsARandomIdOnEveryTrashEndpoint} 가, 휴지통 경로를 CSRF 에서 빼면
 * {@link #trashWritesNeedTheCsrfHeader} 가 빨갛다.
 */
class WikiTrashAccessIntegrationTest extends IntegrationTest {

    private static final String SECRET = "비밀 휴지통 W5";

    @Autowired
    MockMvc mockMvc;

    private ProjectWorld world;

    @BeforeEach
    void setUp() {
        world = ProjectWorld.create(new TestApi(mockMvc), "wikitrashacl");
    }

    /** AC-361: 역할 표(FR-364) — 403 · 200 · 403 · 허용. */
    @Test
    @Tag("AC-361")
    void theRoleTableDecidesWhoMayTrashRestoreAndPurge() {
        String w = world.w1();
        RegisteredUser creator = world.wsmember2();
        RegisteredUser otherMember = world.pmember1();
        RegisteredUser admin = world.admin1();
        RegisteredUser owner = world.owner1();

        // 보내기: 남이 만든 페이지는 MEMBER 403(제목 비노출·그대로), 만든 사람 200, ADMIN·OWNER 는 남의 페이지도 200
        String page = createPage(creator, w, SECRET);
        ApiResponse denied = trash(otherMember, page, 0).expectProblem(403, "ACCESS_DENIED");
        assertThat(denied.body()).doesNotContain("비밀");
        assertThat(list(creator, w)).extracting(item -> item.get("id")).contains(page);
        trash(creator, page, 0).expectStatus(200);
        String byAdmin = createPage(creator, w, "ADMIN 이 보낼 페이지");
        assertThat(trash(admin, byAdmin, 0).expectStatus(200).<String>json("$.deletedBy.id")).isEqualTo(admin.id().toString());
        String byOwner = createPage(otherMember, w, "OWNER 가 보낼 페이지");
        trash(owner, byOwner, 0).expectStatus(200);

        // 복원: 보내지 않은 MEMBER 403(만든 사람이어도 — 보낸 사람이 ADMIN), 보낸 MEMBER 200, ADMIN·OWNER 는 남이 보낸 묶음도 200
        restore(otherMember, page).expectProblem(403, "ACCESS_DENIED");
        restore(creator, byAdmin).expectProblem(403, "ACCESS_DENIED");
        restore(creator, page).expectStatus(200);
        trash(creator, page, 0).expectStatus(200);
        restore(admin, page).expectStatus(200);
        trash(creator, page, 0).expectStatus(200);
        restore(owner, page).expectStatus(200);
        restore(admin, byOwner).expectStatus(200);

        // 영구 삭제: MEMBER 는 보낸 사람이어도 403, ADMIN·OWNER 204
        trash(creator, page, 0).expectStatus(200);
        purge(creator, page).expectProblem(403, "ACCESS_DENIED");
        purge(otherMember, page).expectProblem(403, "ACCESS_DENIED");
        assertThat(trashList(otherMember, w)).as("목록은 구성원 누구나").extracting(entry -> entry.get("id")).contains(page, byAdmin);
        purge(admin, page).expectStatus(204);
        purge(owner, byAdmin).expectStatus(204);
        assertThat(trashList(creator, w)).isEmpty();
    }

    /** AC-356(W5 엔드포인트): 비구성원 — 네 엔드포인트 모두 404 이고 무작위 UUID 와 같은 problem, 제목이 응답에 없다, 아무것도 바뀌지 않는다. */
    @Test
    @Tag("AC-356")
    void nonMembersGetTheSameNotFoundAsARandomIdOnEveryTrashEndpoint() {
        String w = world.w1();
        RegisteredUser member = world.wsmember2();
        String live = createPage(member, w, SECRET + " 살아 있음");
        String trashed = createPage(member, w, SECRET + " 휴지통");
        trash(member, trashed, 0).expectStatus(200);
        RegisteredUser outsider = world.outsider(); // W2 의 OWNER — W1 비구성원

        Map<String, BiFunction<String, String[], ApiResponse>> calls = new LinkedHashMap<>();
        calls.put("trashWikiPage", (workspaceId, ids) -> trash(outsider, ids[0], 0));
        calls.put("listWikiTrash", (workspaceId, ids) -> outsider.browser().get(trashListPath(workspaceId)));
        calls.put("restoreWikiPage", (workspaceId, ids) -> restore(outsider, ids[1]));
        calls.put("purgeWikiPage", (workspaceId, ids) -> purge(outsider, ids[1]));
        String[] randomIds = {UUID.randomUUID().toString(), UUID.randomUUID().toString()};
        SoftAssertions softly = new SoftAssertions();
        calls.forEach((operation, call) -> {
            ApiResponse hidden = call.apply(w, new String[] {live, trashed}).expectProblem(404, "RESOURCE_NOT_FOUND");
            ApiResponse absent = call.apply(UUID.randomUUID().toString(), randomIds).expectProblem(404, "RESOURCE_NOT_FOUND");
            softly.assertThat(hidden.problemWithoutTraceAndInstance()).as("%s — 무작위 UUID 와 같은 problem", operation)
                    .isEqualTo(absent.problemWithoutTraceAndInstance());
            softly.assertThat(hidden.body()).as("%s — 제목이 새지 않는다", operation).doesNotContain("비밀");
        });
        softly.assertAll();
        assertThat(list(member, w)).extracting(item -> item.get("id")).contains(live);
        assertThat(trashList(member, w)).extracting(item -> item.get("id")).containsExactly(trashed);
    }

    /** FR-354·README §17.5-4: 휴지통 경로는 묶음의 뿌리만 — 살아 있는 페이지, 묶음 안의 뿌리가 아닌 페이지는 무작위 ID 와 같은 404. */
    @Test
    void trashEndpointsOnlyAcceptBundleRoots() {
        String w = world.w1();
        RegisteredUser admin = world.admin1();
        String live = createPage(admin, w, "살아 있는 페이지");
        String root = createPage(admin, w, "뿌리");
        String member = createPage(admin, w, "묶음 안", root, null);
        trash(admin, root, 0).expectStatus(200);
        Map<String, Object> random = restore(admin, UUID.randomUUID().toString()).expectProblem(404, "RESOURCE_NOT_FOUND")
                .problemWithoutTraceAndInstance();

        for (String id : new String[] {live, member}) {
            assertThat(restore(admin, id).expectProblem(404, "RESOURCE_NOT_FOUND").problemWithoutTraceAndInstance()).isEqualTo(random);
            assertThat(purge(admin, id).expectProblem(404, "RESOURCE_NOT_FOUND").problemWithoutTraceAndInstance()).isEqualTo(random);
        }
        trash(admin, member, 0).expectProblem(404, "RESOURCE_NOT_FOUND");
        purge(admin, "not-a-uuid").expectProblem(404, "RESOURCE_NOT_FOUND");
        assertThat(admin.browser().get(pagePath(live)).expectStatus(200).<String>json("$.title")).isEqualTo("살아 있는 페이지");
        assertThat(trashList(admin, w)).singleElement().satisfies(entry -> assertThat(entry).containsEntry("pageCount", 2));
    }

    /** CSRF(D-012a): 헤더 없는 보내기·복원·영구 삭제는 403 {@code CSRF_INVALID} — 아무것도 바뀌지 않는다. */
    @Test
    void trashWritesNeedTheCsrfHeader() {
        String w = world.w1();
        RegisteredUser owner = world.owner1();
        String live = createPage(owner, w, "CSRF 살아 있음");
        String trashed = createPage(owner, w, "CSRF 휴지통");
        trash(owner, trashed, 0).expectStatus(200);

        owner.browser().withoutCsrfHeader().post(pagePath(live) + "/trash", Map.of("version", 0)).expectProblem(403, "CSRF_INVALID");
        owner.browser().withoutCsrfHeader().post(trashEntryPath(trashed) + "/restore").expectProblem(403, "CSRF_INVALID");
        owner.browser().withoutCsrfHeader().delete(trashEntryPath(trashed)).expectProblem(403, "CSRF_INVALID");
        assertThat(list(owner, w)).extracting(item -> item.get("id")).contains(live).doesNotContain(trashed);
        assertThat(trashList(owner, w)).extracting(item -> item.get("id")).containsExactly(trashed);
    }
}
