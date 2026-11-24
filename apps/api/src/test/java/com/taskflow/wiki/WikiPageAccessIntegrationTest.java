package com.taskflow.wiki;

import static com.taskflow.support.api.WikiApi.create;
import static com.taskflow.support.api.WikiApi.createPage;
import static com.taskflow.support.api.WikiApi.list;
import static com.taskflow.support.api.WikiApi.move;
import static com.taskflow.support.api.WikiApi.pagePath;
import static com.taskflow.support.api.WikiApi.pagesPath;
import static com.taskflow.support.api.WikiApi.rename;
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
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 위키 트리 접근 (카드 W4, AC-356, FR-364, D-010). 구현된 위키 엔드포인트 전부(W4 의 다섯)에서 비구성원은 있는 페이지·워크스페이스 ID 로도 404
 * {@code RESOURCE_NOT_FOUND} 이고 본문이 무작위 UUID 의 것과 같다({@code traceId}·{@code instance} 만 다르다). 다른 워크스페이스의 ID 는 제목을 내주지
 * 않는다. 구성원(MEMBER)은 다섯 오퍼레이션을 모두 쓴다. CSRF 는 실제 쿠키 + 헤더 흐름({@code Client} — {@code SpaCsrf} 와 같은 double submit).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class WikiPageAccessIntegrationTest extends IntegrationTest {

    private static final String SECRET_TITLE = "비밀 계획 W4";

    @Autowired
    MockMvc mockMvc;

    private ProjectWorld world;
    private String page;
    private String child;

    @BeforeAll
    void createWorld() {
        world = ProjectWorld.create(new TestApi(mockMvc), "wikiaccess");
        page = createPage(world.wsmember2(), world.w1(), SECRET_TITLE);
        child = createPage(world.wsmember2(), world.w1(), SECRET_TITLE + " 자식", page, null);
    }

    /** AC-356: 비구성원 — 다섯 엔드포인트 모두 404 이고 무작위 UUID 와 같은 problem, 제목이 응답에 없다. */
    @Test
    @Tag("AC-356")
    void nonMembersGetTheSameNotFoundAsARandomIdOnEveryEndpoint() {
        RegisteredUser outsider = world.outsider();
        Map<String, BiFunction<String, String, ApiResponse>> calls = new LinkedHashMap<>();
        calls.put("listWikiPages", (workspaceId, pageId) -> outsider.browser().get(pagesPath(workspaceId)));
        calls.put("createWikiPage", (workspaceId, pageId) -> create(outsider, workspaceId, "침입", null, null));
        calls.put("getWikiPage", (workspaceId, pageId) -> outsider.browser().get(pagePath(pageId)));
        calls.put("updateWikiPage", (workspaceId, pageId) -> rename(outsider, pageId, 0, "침입"));
        calls.put("moveWikiPage", (workspaceId, pageId) -> move(outsider, pageId, null, null));

        String randomWorkspace = UUID.randomUUID().toString();
        String randomPage = UUID.randomUUID().toString();
        SoftAssertions softly = new SoftAssertions();
        calls.forEach((operation, call) -> {
            ApiResponse hidden = call.apply(world.w1(), page).expectProblem(404, "RESOURCE_NOT_FOUND");
            ApiResponse absent = call.apply(randomWorkspace, randomPage).expectProblem(404, "RESOURCE_NOT_FOUND");
            softly.assertThat(hidden.problemWithoutTraceAndInstance()).as("%s — 무작위 UUID 와 같은 problem", operation)
                    .isEqualTo(absent.problemWithoutTraceAndInstance());
            softly.assertThat(hidden.body()).as("%s — 제목이 새지 않는다", operation).doesNotContain("비밀");
        });
        softly.assertAll();
        assertThat(list(world.wsmember2(), world.w1())).extracting(item -> item.get("title"))
                .as("비구성원의 요청은 아무것도 바꾸지 않았다").contains(SECRET_TITLE, SECRET_TITLE + " 자식").doesNotContain("침입");
    }

    /** AC-356: 다른 워크스페이스의 페이지 ID 를 부모·afterPageId·이동 대상으로 써도 제목이 새지 않는다(404·409 — 없는 ID 와 같다). */
    @Test
    @Tag("AC-356")
    void idsFromAnotherWorkspaceNeverLeakTitles() {
        RegisteredUser outsider = world.outsider();
        String own = createPage(outsider, world.w2(), "남의 페이지");
        String random = UUID.randomUUID().toString();

        ApiResponse foreignParent = create(outsider, world.w2(), "x", page, null).expectProblem(404, "RESOURCE_NOT_FOUND");
        ApiResponse randomParent = create(outsider, world.w2(), "x", random, null).expectProblem(404, "RESOURCE_NOT_FOUND");
        assertThat(foreignParent.problemWithoutTraceAndInstance()).isEqualTo(randomParent.problemWithoutTraceAndInstance());

        ApiResponse foreignAfter = create(outsider, world.w2(), "x", null, child).expectProblem(409, "VERSION_CONFLICT");
        ApiResponse randomAfter = create(outsider, world.w2(), "x", null, random).expectProblem(409, "VERSION_CONFLICT");
        assertThat(foreignAfter.problemWithoutTraceAndInstance()).isEqualTo(randomAfter.problemWithoutTraceAndInstance());

        ApiResponse foreignMoveParent = move(outsider, own, page, null).expectProblem(404, "RESOURCE_NOT_FOUND");
        ApiResponse randomMoveParent = move(outsider, own, random, null).expectProblem(404, "RESOURCE_NOT_FOUND");
        assertThat(foreignMoveParent.problemWithoutTraceAndInstance()).isEqualTo(randomMoveParent.problemWithoutTraceAndInstance());

        for (ApiResponse response : new ApiResponse[] {foreignParent, foreignAfter, foreignMoveParent}) {
            assertThat(response.body()).doesNotContain("비밀");
        }
        assertThat(world.outsider().browser().get(pagePath(own)).expectStatus(200).<String>json("$.parentId")).isNull();
    }

    /** FR-364: MEMBER 는 다섯 오퍼레이션 모두 — 역할 403 없음(viewer 도 워크스페이스에선 MEMBER). CSRF 헤더 없는 쓰기는 403. */
    @Test
    void workspaceMembersUseAllFiveOperationsAndWritesNeedTheCsrfHeader() {
        RegisteredUser viewer = world.viewer1();
        String mine = createPage(viewer, world.w1(), "뷰어의 페이지", page, null);
        assertThat(rename(viewer, mine, 0, "뷰어가 바꿈").expectStatus(200).<Integer>json("$.version")).isEqualTo(1);
        assertThat(move(viewer, mine, null, null).expectStatus(200).<Integer>json("$.position")).isZero();
        assertThat(viewer.browser().get(pagePath(mine)).expectStatus(200).<String>json("$.title")).isEqualTo("뷰어가 바꿈");

        world.wsmember2().browser().withoutCsrfHeader().post(pagesPath(world.w1()), Map.of("title", "CSRF 없음"))
                .expectProblem(403, "CSRF_INVALID");
        world.wsmember2().browser().withoutCsrfHeader().patch(pagePath(mine), Map.of("version", 1, "title", "CSRF 없음"))
                .expectProblem(403, "CSRF_INVALID");
        world.wsmember2().browser().withoutCsrfHeader().post(pagePath(mine) + "/move",
                java.util.Collections.singletonMap("parentId", null)).expectProblem(403, "CSRF_INVALID");
        world.wsmember2().browser().get("/api/v1/wiki/pages/not-a-uuid").expectProblem(404, "RESOURCE_NOT_FOUND");
        assertThat(list(world.wsmember2(), world.w1())).extracting(item -> item.get("title")).doesNotContain("CSRF 없음");
    }
}
