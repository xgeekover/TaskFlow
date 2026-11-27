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

    public static String contentPath(String pageId) {
        return pagePath(pageId) + "/content";
    }

    /** {@code replaceWikiPageContent} — {@code doc} 은 JSON 원문 그대로 싣는다(정규형 왕복 시험). */
    public static ApiResponse saveContent(RegisteredUser actor, String pageId, long version, String docJson) {
        return actor.browser().put(contentPath(pageId), "{\"version\":" + version + ",\"doc\":" + docJson + "}");
    }

    public static String trashListPath(String workspaceId) {
        return "/api/v1/workspaces/" + workspaceId + "/wiki/trash";
    }

    public static String trashEntryPath(String pageId) {
        return "/api/v1/wiki/trash/" + pageId;
    }

    /** {@code trashWikiPage} — 뿌리 페이지의 {@code version} 과 함께(카드 W5). */
    public static ApiResponse trash(RegisteredUser actor, String pageId, long version) {
        return actor.browser().post(pagePath(pageId) + "/trash", Map.of("version", version));
    }

    /** {@code restoreWikiPage} — 본문 없음. */
    public static ApiResponse restore(RegisteredUser actor, String pageId) {
        return actor.browser().post(trashEntryPath(pageId) + "/restore");
    }

    /** {@code purgeWikiPage}. */
    public static ApiResponse purge(RegisteredUser actor, String pageId) {
        return actor.browser().delete(trashEntryPath(pageId));
    }

    /** 휴지통 묶음 뿌리 목록의 항목들(응답 순서 그대로). */
    public static List<Map<String, Object>> trashList(RegisteredUser actor, String workspaceId) {
        return actor.browser().get(trashListPath(workspaceId)).expectStatus(200).json("$.items");
    }

    /** 살아 있는 페이지 목록의 항목들(응답 순서 그대로). */
    public static List<Map<String, Object>> list(RegisteredUser actor, String workspaceId) {
        return actor.browser().get(pagesPath(workspaceId)).expectStatus(200).json("$.items");
    }
}
