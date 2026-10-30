package com.taskflow.support.api;

import com.taskflow.support.api.TestApi.RegisteredUser;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpMethod;

/**
 * Task 오퍼레이션을 <b>실제 API 로</b> 부르는 테스트 단계(P3-T02) — 응답은 {@link Client} 가 계약으로 검증한다. 성공을 기대하는
 * 단계만 상태를 단언하고, 오류를 보려는 테스트는 {@code browser()} 로 직접 부른다.
 */
public final class TaskApi {

    private TaskApi() {
    }

    public static String tasksPath(String projectId) {
        return "/api/v1/projects/" + projectId + "/tasks";
    }

    public static String taskPath(String taskId) {
        return "/api/v1/tasks/" + taskId;
    }

    /** 제목만으로 Task 를 만들고 ID 를 돌려준다(201 단언). */
    public static String createTask(RegisteredUser actor, String projectId, String title) {
        return createTask(actor, projectId, title, Map.of()).json("$.id");
    }

    /** 추가 필드를 함께 보내 Task 를 만든다(201 단언). */
    public static ApiResponse createTask(RegisteredUser actor, String projectId, String title,
            Map<String, Object> extra) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("title", title);
        body.putAll(extra);
        return actor.browser().post(tasksPath(projectId), body).expectStatus(201);
    }

    /** 하위 Task 를 만든다(201 단언). */
    public static String createSubtask(RegisteredUser actor, String projectId, String parentId, String title) {
        return createTask(actor, projectId, title, Map.of("parentTaskId", parentId)).json("$.id");
    }

    public static ApiResponse get(RegisteredUser viewer, String taskId) {
        return viewer.browser().get(taskPath(taskId)).expectStatus(200);
    }

    /** 현재 {@code version}. */
    public static long version(RegisteredUser viewer, String taskId) {
        return ((Number) get(viewer, taskId).json("$.version")).longValue();
    }

    /** 최신 version 과 함께 PATCH(응답은 단언하지 않는다). */
    public static ApiResponse patch(RegisteredUser actor, String taskId, Map<String, Object> changes) {
        Map<String, Object> body = new LinkedHashMap<>(changes);
        body.putIfAbsent("version", version(actor, taskId));
        return actor.browser().patch(taskPath(taskId), body);
    }

    public static ApiResponse archive(RegisteredUser actor, String taskId) {
        return actor.browser().post(taskPath(taskId) + "/archive", Map.of("version", version(actor, taskId)));
    }

    public static ApiResponse restore(RegisteredUser actor, String taskId) {
        return actor.browser().post(taskPath(taskId) + "/restore", Map.of("version", version(actor, taskId)));
    }

    /** 참여자 전체 교체 — 최신 version 과 함께. */
    public static ApiResponse replaceParticipants(RegisteredUser actor, String taskId, List<UUID> participantIds) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("version", version(actor, taskId));
        body.put("participantIds", participantIds.stream().map(UUID::toString).toList());
        return put(actor, taskId, body);
    }

    /** {@code PUT /tasks/{taskId}/participants} — 본문 그대로. */
    public static ApiResponse put(RegisteredUser actor, String taskId, Object body) {
        return actor.browser().perform(HttpMethod.PUT, taskPath(taskId) + "/participants", body);
    }
}
