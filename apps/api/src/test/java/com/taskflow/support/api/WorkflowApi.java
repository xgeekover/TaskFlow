package com.taskflow.support.api;

import com.taskflow.support.api.TestApi.RegisteredUser;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpMethod;

/**
 * 워크플로 오퍼레이션을 <b>실제 API 로</b> 부르는 테스트 단계(P4-T01) — 응답은 {@link Client} 가 계약으로 검증한다. 성공을 기대하는
 * 단계만 상태를 단언하고, 오류를 보려는 테스트는 {@code browser()} 로 직접 부른다. 상태 하나를 읽는 오퍼레이션은 계약에 없으므로
 * ({@code /workflow-statuses/{statusId}} 는 PATCH 뿐) 상태의 현재 값은 {@code listWorkflowStatuses?includeArchived=true} 에서 찾는다.
 */
public final class WorkflowApi {

    private WorkflowApi() {
    }

    public static String statusesPath(String projectId) {
        return "/api/v1/projects/" + projectId + "/workflow-statuses";
    }

    public static String statusPath(String statusId) {
        return "/api/v1/workflow-statuses/" + statusId;
    }

    public static String transitionsPath(String projectId) {
        return "/api/v1/projects/" + projectId + "/workflow-transitions";
    }

    /** 활성 상태(활성 먼저 → position → id). */
    public static List<Map<String, Object>> activeStatuses(RegisteredUser viewer, String projectId) {
        return viewer.browser().get(statusesPath(projectId)).expectStatus(200).json("$.items");
    }

    /** 보관된 상태까지(활성 먼저 → position → id). */
    public static List<Map<String, Object>> allStatuses(RegisteredUser viewer, String projectId) {
        return viewer.browser().get(statusesPath(projectId) + "?includeArchived=true").expectStatus(200).json("$.items");
    }

    /** 상태 하나의 현재 표현(보관 포함). */
    public static Map<String, Object> status(RegisteredUser viewer, String projectId, String statusId) {
        return allStatuses(viewer, projectId).stream().filter(status -> statusId.equals(status.get("id"))).findFirst()
                .orElseThrow(() -> new AssertionError("프로젝트에 없는 상태: " + statusId));
    }

    /** 영어 이름으로 찾은 상태 ID — 시드 4종("To Do"·"In Progress"·"Done"·"Cancelled")이나 테스트가 만든 상태(보관 포함). */
    public static String statusId(RegisteredUser viewer, String projectId, String nameEn) {
        return allStatuses(viewer, projectId).stream().filter(status -> nameEn.equals(status.get("nameEn")))
                .map(status -> (String) status.get("id")).findFirst()
                .orElseThrow(() -> new AssertionError("이름이 " + nameEn + " 인 상태가 없다"));
    }

    /** 상태의 현재 {@code version}. */
    public static long statusVersion(RegisteredUser viewer, String projectId, String statusId) {
        return ((Number) status(viewer, projectId, statusId).get("version")).longValue();
    }

    /** 상태를 추가하고 ID 를 돌려준다(201 단언). 이름은 한·영 같은 값. */
    public static String createStatus(RegisteredUser actor, String projectId, String category, String name) {
        return createStatus(actor, projectId, category, name, Map.of()).json("$.id");
    }

    /** 추가 필드를 함께 보내 상태를 추가한다(201 단언). */
    public static ApiResponse createStatus(RegisteredUser actor, String projectId, String category, String name,
            Map<String, Object> extra) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("category", category);
        body.put("nameKo", name);
        body.put("nameEn", name);
        body.putAll(extra);
        return actor.browser().post(statusesPath(projectId), body).expectStatus(201);
    }

    /** 최신 version 과 함께 PATCH(응답은 단언하지 않는다). */
    public static ApiResponse updateStatus(RegisteredUser actor, String projectId, String statusId,
            Map<String, Object> changes) {
        Map<String, Object> body = new LinkedHashMap<>(changes);
        body.putIfAbsent("version", statusVersion(actor, projectId, statusId));
        return actor.browser().patch(statusPath(statusId), body);
    }

    /** 최신 version 과 함께 보관(대체 상태는 null 가능 — 응답은 단언하지 않는다). */
    public static ApiResponse archiveStatus(RegisteredUser actor, String projectId, String statusId,
            String replacementStatusId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("version", statusVersion(actor, projectId, statusId));
        body.put("replacementStatusId", replacementStatusId);
        return actor.browser().post(statusPath(statusId) + "/archive", body);
    }

    public static ApiResponse transitions(RegisteredUser viewer, String projectId) {
        return viewer.browser().get(transitionsPath(projectId)).expectStatus(200);
    }

    /** 전환 규칙 설정의 현재 {@code version}(프로젝트 설정). */
    public static long transitionsVersion(RegisteredUser viewer, String projectId) {
        return ((Number) transitions(viewer, projectId).json("$.version")).longValue();
    }

    /**
     * 최신 version 과 함께 전환 규칙을 전체 교체한다(응답은 단언하지 않는다).
     *
     * @param pairs 허용할 전환
     */
    public static ApiResponse replaceTransitions(RegisteredUser actor, String projectId, boolean enforce,
            List<Rule> pairs) {
        return replaceTransitions(actor, projectId, transitionsVersion(actor, projectId), enforce, pairs);
    }

    public static ApiResponse replaceTransitions(RegisteredUser actor, String projectId, long version, boolean enforce,
            List<Rule> pairs) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("version", version);
        body.put("enforceTransitions", enforce);
        body.put("transitions", pairs.stream()
                .map(pair -> Map.of("fromStatusId", pair.fromStatusId(), "toStatusId", pair.toStatusId())).toList());
        return actor.browser().perform(HttpMethod.PUT, transitionsPath(projectId), body);
    }

    /** 전환 쌍 하나. */
    public static Rule transition(String fromStatusId, String toStatusId) {
        return new Rule(fromStatusId, toStatusId);
    }

    /** 허용 전환 (from → to) — 요청 본문의 {@code WorkflowTransition}. */
    public record Rule(String fromStatusId, String toStatusId) {
    }
}
