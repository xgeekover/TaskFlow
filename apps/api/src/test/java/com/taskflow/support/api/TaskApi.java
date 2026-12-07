package com.taskflow.support.api;

import com.taskflow.support.api.TestApi.RegisteredUser;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpMethod;

/**
 * Task 오퍼레이션을 <b>실제 API 로</b> 부르는 테스트 단계(P3-T02, Phase 5 의 상태·일정 변경·보드·타임라인·의존성은 P5-T01) — 응답은
 * {@link Client} 가 계약으로 검증한다. 성공을 기대하는 단계만 상태를 단언하고, 오류를 보려는 테스트는 {@code browser()} 로 직접 부른다.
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

    // ── Phase 5 — 상태·일정 변경, 보드·타임라인, 의존성 (P5-T01) ─────────────────────────────

    public static String statusPath(String taskId) {
        return taskPath(taskId) + "/status";
    }

    public static String schedulePath(String taskId) {
        return taskPath(taskId) + "/schedule";
    }

    public static String boardPath(String projectId) {
        return "/api/v1/projects/" + projectId + "/board";
    }

    public static String timelinePath(String projectId) {
        return "/api/v1/projects/" + projectId + "/timeline";
    }

    public static String treePath(String projectId) {
        return "/api/v1/projects/" + projectId + "/task-tree";
    }

    public static String dependenciesPath(String taskId) {
        return taskPath(taskId) + "/dependencies";
    }

    public static String dependencyPath(String taskId, String dependencyId) {
        return dependenciesPath(taskId) + "/" + dependencyId;
    }

    /** 최신 version 과 함께 상태 변경(응답은 단언하지 않는다). */
    public static ApiResponse changeStatus(RegisteredUser actor, String taskId, String statusId) {
        return actor.browser().patch(statusPath(taskId), Map.of("version", version(actor, taskId), "statusId", statusId));
    }

    /** 최신 version 과 함께 일정 변경(날짜는 {@code null} 가능 — 응답은 단언하지 않는다). */
    public static ApiResponse changeSchedule(RegisteredUser actor, String taskId, String startDate, String dueDate) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("version", version(actor, taskId));
        body.put("startDate", startDate);
        body.put("dueDate", dueDate);
        return actor.browser().patch(schedulePath(taskId), body);
    }

    /** 선행 → 후행(경로) 의존성 추가 요청(응답은 단언하지 않는다). */
    public static ApiResponse addDependency(RegisteredUser actor, String successorId, String predecessorId) {
        return actor.browser().post(dependenciesPath(successorId), Map.of("predecessorTaskId", predecessorId));
    }

    /** 선행 → 후행 의존성을 만들고 ID 를 돌려준다(201 단언). */
    public static String dependency(RegisteredUser actor, String predecessorId, String successorId) {
        return addDependency(actor, successorId, predecessorId).expectStatus(201).json("$.id");
    }

    public static ApiResponse dependencies(RegisteredUser viewer, String taskId) {
        return viewer.browser().get(dependenciesPath(taskId)).expectStatus(200);
    }

    public static ApiResponse board(RegisteredUser viewer, String projectId) {
        return viewer.browser().get(boardPath(projectId)).expectStatus(200);
    }

    public static ApiResponse timeline(RegisteredUser viewer, String projectId) {
        return viewer.browser().get(timelinePath(projectId)).expectStatus(200);
    }

    public static ApiResponse tree(RegisteredUser viewer, String projectId) {
        return viewer.browser().get(treePath(projectId)).expectStatus(200);
    }
}
