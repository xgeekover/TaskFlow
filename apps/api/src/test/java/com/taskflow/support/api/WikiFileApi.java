package com.taskflow.support.api;

import com.taskflow.support.api.AttachmentApi.Binary;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.util.List;
import java.util.Map;

/**
 * 위키 파일 오퍼레이션을 <b>실제 API 로</b> 부르는 테스트 단계(카드 W7). 업로드는 {@link AttachmentApi#upload} 와 같은 multipart 요청이고, 미리보기·
 * 다운로드의 성공 응답은 {@link AttachmentApi#fetch} 가 계약 헤더 네 개를 본다(오류는 계약 검증).
 */
public final class WikiFileApi {

    private WikiFileApi() {
    }

    public static String pageFilesPath(String pageId) {
        return "/api/v1/wiki/pages/" + pageId + "/files";
    }

    public static String filePath(String fileId) {
        return "/api/v1/wiki/files/" + fileId;
    }

    public static String downloadPath(String fileId) {
        return filePath(fileId) + "/download";
    }

    public static String previewPath(String fileId) {
        return filePath(fileId) + "/preview";
    }

    /** 페이지에 올린다(상태는 단언하지 않는다). */
    public static ApiResponse upload(Client browser, String pageId, String fileName, byte[] content) {
        return AttachmentApi.upload(browser, pageFilesPath(pageId), fileName, content);
    }

    /** 페이지에 올리고(201 단언) 위키 파일 ID 를 돌려준다. */
    public static String uploadToPage(RegisteredUser actor, String pageId, String fileName, byte[] content) {
        return upload(actor.browser(), pageId, fileName, content).expectStatus(201).json("$.id");
    }

    public static List<Map<String, Object>> list(RegisteredUser actor, String pageId) {
        return actor.browser().get(pageFilesPath(pageId)).expectStatus(200).json("$.items");
    }

    public static ApiResponse delete(Client browser, String fileId) {
        return browser.delete(filePath(fileId));
    }

    public static Binary download(Client browser, String fileId) {
        return AttachmentApi.fetch(browser, downloadPath(fileId));
    }

    public static Binary preview(Client browser, String fileId) {
        return AttachmentApi.fetch(browser, previewPath(fileId));
    }
}
