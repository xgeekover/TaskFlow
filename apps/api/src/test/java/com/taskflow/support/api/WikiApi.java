package com.taskflow.support.api;

import com.taskflow.support.api.TestApi.RegisteredUser;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 위키 API 단계 (계약 tag {@code wiki} — 카드 W4~). 응답은 {@link Client} 가 계약으로 검증한다. */
public final class WikiApi {

    private WikiApi() {
    }

    public static String pagesPath(String workspaceId) {
        return "/api/v1/workspaces/" + workspaceId + "/wiki/pages";
    }

    public static String pagePath(String pageId) {
        return "/api/v1/wiki/pages/" + pageId;
    }

    /** 루트의 맨 뒤에 페이지를 만들고 ID 를 돌려준다. */
    public static String createPage(RegisteredUser actor, String workspaceId, String title) {
        return createPage(actor, workspaceId, title, null, null);
    }

    /** {@code parentId}(null = 루트) 아래 {@code afterPageId}(null = 맨 뒤) 뒤에 페이지를 만들고 ID 를 돌려준다. */
    public static String createPage(RegisteredUser actor, String workspaceId, String title, String parentId, String afterPageId) {
        return create(actor, workspaceId, title, parentId, afterPageId).expectStatus(201).json("$.id");
    }

    public static ApiResponse create(RegisteredUser actor, String workspaceId, String title, String parentId, String afterPageId) {
        Map<String, Object> body = new HashMap<>();
        body.put("title", title);
        if (parentId != null) {
            body.put("parentId", parentId);
        }
        if (afterPageId != null) {
            body.put("afterPageId", afterPageId);
        }
        return actor.browser().post(pagesPath(workspaceId), body);
    }

    /** {@code moveWikiPage} — 두 필드 모두 보낸다(null 그대로). */
    public static ApiResponse move(RegisteredUser actor, String pageId, String parentId, String afterPageId) {
        Map<String, Object> body = new HashMap<>();
        body.put("parentId", parentId);
        body.put("afterPageId", afterPageId);
        return actor.browser().post(pagePath(pageId) + "/move", body);
    }

    public static ApiResponse rename(RegisteredUser actor, String pageId, long version, String title) {
        return actor.browser().patch(pagePath(pageId), Map.of("version", version, "title", title));
    }

    /** 살아 있는 페이지 목록의 항목들(응답 순서 그대로). */
    public static List<Map<String, Object>> list(RegisteredUser actor, String workspaceId) {
        return actor.browser().get(pagesPath(workspaceId)).expectStatus(200).json("$.items");
    }
}
