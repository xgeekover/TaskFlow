package com.taskflow.support.api;

import com.taskflow.support.api.TestApi.RegisteredUser;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 마일스톤 오퍼레이션을 <b>실제 API 로</b> 부르는 테스트 단계(P5-T02) — 응답은 {@link Client} 가 계약으로 검증한다. 성공을 기대하는
 * 단계만 상태를 단언하고, 오류를 보려는 테스트는 {@code browser()} 로 직접 부르거나 단언하지 않는 단계({@link #update} 등)를 쓴다.
 * 마일스톤 하나를 읽는 오퍼레이션은 계약에 없으므로 현재 값은 목록({@code archived=false}·{@code true})에서 찾는다. Task 쪽 단계는
 * {@link TaskApi}.
 */
public final class MilestoneApi {

    private MilestoneApi() {
    }

    public static String milestonesPath(String projectId) {
        return "/api/v1/projects/" + projectId + "/milestones";
    }

    public static String milestonePath(String milestoneId) {
        return "/api/v1/milestones/" + milestoneId;
    }

    public static String tasksPath(String milestoneId) {
        return milestonePath(milestoneId) + "/tasks";
    }

    public static String taskPath(String milestoneId, String taskId) {
        return tasksPath(milestoneId) + "/" + taskId;
    }

    // ── 생성·조회 ─────────────────────────────────────────────────────────────────

    /** 이름·목표일로 마일스톤을 만들고 ID 를 돌려준다(201 단언). */
    public static String createMilestone(RegisteredUser actor, String projectId, String name, String dueDate) {
        return createMilestone(actor, projectId, name, dueDate, Map.of()).json("$.id");
    }

    /** 추가 항목(설명 등)을 함께 보내 마일스톤을 만든다(201 단언). */
    public static ApiResponse createMilestone(RegisteredUser actor, String projectId, String name, String dueDate,
            Map<String, Object> extra) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("dueDate", dueDate);
        body.putAll(extra);
        return actor.browser().post(milestonesPath(projectId), body).expectStatus(201);
    }

    /** 보관되지 않은 마일스톤(기본 목록 — {@code dueDate} → {@code id}). */
    public static List<Map<String, Object>> active(RegisteredUser viewer, String projectId) {
        return viewer.browser().get(milestonesPath(projectId)).expectStatus(200).json("$.items");
    }

    /** 보관된 마일스톤만({@code archived=true}). */
    public static List<Map<String, Object>> archived(RegisteredUser viewer, String projectId) {
        return viewer.browser().get(milestonesPath(projectId) + "?archived=true").expectStatus(200).json("$.items");
    }

    /** 마일스톤 하나의 현재 표현(보관 포함 — 두 목록에서 찾는다). */
    public static Map<String, Object> milestone(RegisteredUser viewer, String projectId, String milestoneId) {
        List<Map<String, Object>> all = new ArrayList<>(active(viewer, projectId));
        all.addAll(archived(viewer, projectId));
        return all.stream().filter(item -> milestoneId.equals(item.get("id"))).findFirst()
                .orElseThrow(() -> new AssertionError("프로젝트에 없는 마일스톤: " + milestoneId));
    }

    /** 마일스톤의 현재 {@code version}. */
    public static long version(RegisteredUser viewer, String projectId, String milestoneId) {
        return ((Number) milestone(viewer, projectId, milestoneId).get("version")).longValue();
    }

    /** 마일스톤의 현재 {@code taskCounts}. */
    public static Map<String, Object> taskCounts(RegisteredUser viewer, String projectId, String milestoneId) {
        @SuppressWarnings("unchecked")
        Map<String, Object> counts = (Map<String, Object>) milestone(viewer, projectId, milestoneId).get("taskCounts");
        return counts;
    }

    // ── 수정·보관·복원 (응답은 단언하지 않는다) ──────────────────────────────────────────

    /** 최신 version 과 함께 PATCH. */
    public static ApiResponse update(RegisteredUser actor, String projectId, String milestoneId,
            Map<String, Object> changes) {
        Map<String, Object> body = new LinkedHashMap<>(changes);
        body.putIfAbsent("version", version(actor, projectId, milestoneId));
        return actor.browser().patch(milestonePath(milestoneId), body);
    }

    /** 최신 version 과 함께 보관. */
    public static ApiResponse archive(RegisteredUser actor, String projectId, String milestoneId) {
        return actor.browser().post(milestonePath(milestoneId) + "/archive",
                Map.of("version", version(actor, projectId, milestoneId)));
    }

    /** 최신 version 과 함께 복원. */
    public static ApiResponse restore(RegisteredUser actor, String projectId, String milestoneId) {
        return actor.browser().post(milestonePath(milestoneId) + "/restore",
                Map.of("version", version(actor, projectId, milestoneId)));
    }

    // ── 연결·해제 (응답은 단언하지 않는다) ─────────────────────────────────────────────

    /** {@code taskIds} 를 연결한다. */
    public static ApiResponse link(RegisteredUser actor, String milestoneId, List<String> taskIds) {
        return actor.browser().post(tasksPath(milestoneId), Map.of("taskIds", taskIds));
    }

    public static ApiResponse link(RegisteredUser actor, String milestoneId, String... taskIds) {
        return link(actor, milestoneId, List.of(taskIds));
    }

    /** 한 Task 의 연결을 끊는다. */
    public static ApiResponse unlink(RegisteredUser actor, String milestoneId, String taskId) {
        return actor.browser().delete(taskPath(milestoneId, taskId));
    }
}
