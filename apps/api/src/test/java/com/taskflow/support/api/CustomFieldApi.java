package com.taskflow.support.api;

import com.taskflow.support.api.TestApi.RegisteredUser;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 사용자 정의 필드 오퍼레이션을 <b>실제 API 로</b> 부르는 테스트 단계(P4-T02) — 응답은 {@link Client} 가 계약으로 검증한다. 성공을
 * 기대하는 단계만 상태를 단언하고, 오류를 보려는 테스트는 {@code browser()} 로 직접 부른다. Task 쪽 단계는 {@link TaskApi}.
 */
public final class CustomFieldApi {

    private CustomFieldApi() {
    }

    public static String fieldsPath(String projectId) {
        return "/api/v1/projects/" + projectId + "/custom-fields";
    }

    public static String fieldPath(String fieldId) {
        return "/api/v1/custom-fields/" + fieldId;
    }

    public static String optionsPath(String fieldId) {
        return fieldPath(fieldId) + "/options";
    }

    public static String optionPath(String optionId) {
        return "/api/v1/custom-field-options/" + optionId;
    }

    // ── 필드 정의 ──────────────────────────────────────────────────────────────────

    /** 필드를 만들고 ID 를 돌려준다(201 단언). */
    public static String createField(RegisteredUser actor, String projectId, String fieldKey, String fieldType) {
        return createField(actor, projectId, fieldKey, fieldType, Map.of()).json("$.id");
    }

    /** 추가 항목(이름 기본 = fieldKey)을 함께 보내 필드를 만든다(201 단언). */
    public static ApiResponse createField(RegisteredUser actor, String projectId, String fieldKey, String fieldType,
            Map<String, Object> extra) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("fieldKey", fieldKey);
        body.put("name", fieldKey + " 이름");
        body.put("fieldType", fieldType);
        body.putAll(extra);
        return actor.browser().post(fieldsPath(projectId), body).expectStatus(201);
    }

    /** 선택형 필드를 처음 옵션과 함께 만든다(201 단언) — 응답의 {@code options[*].id} 가 나열 순서다. */
    public static ApiResponse createSelectField(RegisteredUser actor, String projectId, String fieldKey,
            String fieldType, List<String> labels) {
        return createField(actor, projectId, fieldKey, fieldType,
                Map.of("options", labels.stream().map(label -> Map.of("label", label)).toList()));
    }

    /** 필드 응답의 옵션 ID(응답 순서 — 활성 먼저 → position → id). */
    public static List<String> optionIds(ApiResponse field) {
        return field.json("$.options[*].id");
    }

    /** 프로젝트의 필드 목록(보관 포함). */
    public static List<Map<String, Object>> listAll(RegisteredUser viewer, String projectId) {
        return viewer.browser().get(fieldsPath(projectId) + "?includeArchived=true").expectStatus(200).json("$.items");
    }

    /** 필드 정의 한 개(보관 포함 목록에서) — 단건 조회 오퍼레이션은 계약에 없다. */
    public static Map<String, Object> field(RegisteredUser viewer, String projectId, String fieldId) {
        return listAll(viewer, projectId).stream().filter(item -> fieldId.equals(item.get("id"))).findFirst()
                .orElseThrow(() -> new AssertionError("필드가 목록에 없다: " + fieldId));
    }

    /** 필드의 현재 {@code version}. */
    public static long fieldVersion(RegisteredUser viewer, String projectId, String fieldId) {
        return ((Number) field(viewer, projectId, fieldId).get("version")).longValue();
    }

    /** 최신 version 과 함께 PATCH(응답은 단언하지 않는다). */
    public static ApiResponse patchField(RegisteredUser actor, String projectId, String fieldId,
            Map<String, Object> changes) {
        Map<String, Object> body = new LinkedHashMap<>(changes);
        body.putIfAbsent("version", fieldVersion(actor, projectId, fieldId));
        return actor.browser().patch(fieldPath(fieldId), body);
    }

    public static ApiResponse archiveField(RegisteredUser actor, String projectId, String fieldId) {
        return actor.browser().post(fieldPath(fieldId) + "/archive",
                Map.of("version", fieldVersion(actor, projectId, fieldId)));
    }

    public static ApiResponse restoreField(RegisteredUser actor, String projectId, String fieldId) {
        return actor.browser().post(fieldPath(fieldId) + "/restore",
                Map.of("version", fieldVersion(actor, projectId, fieldId)));
    }

    // ── 옵션 ──────────────────────────────────────────────────────────────────────

    /** 옵션을 추가하고 ID 를 돌려준다(201 단언). */
    public static String addOption(RegisteredUser actor, String fieldId, String label) {
        return actor.browser().post(optionsPath(fieldId), Map.of("label", label)).expectStatus(201).json("$.id");
    }

    /** 옵션 한 개(필드 정의의 {@code options} 에서). */
    public static Map<String, Object> option(RegisteredUser viewer, String projectId, String fieldId,
            String optionId) {
        List<Map<String, Object>> options = (List<Map<String, Object>>) field(viewer, projectId, fieldId)
                .get("options");
        return options.stream().filter(item -> optionId.equals(item.get("id"))).findFirst()
                .orElseThrow(() -> new AssertionError("옵션이 없다: " + optionId));
    }

    public static long optionVersion(RegisteredUser viewer, String projectId, String fieldId, String optionId) {
        return ((Number) option(viewer, projectId, fieldId, optionId).get("version")).longValue();
    }

    public static ApiResponse archiveOption(RegisteredUser actor, String projectId, String fieldId,
            String optionId) {
        return actor.browser().post(optionPath(optionId) + "/archive",
                Map.of("version", optionVersion(actor, projectId, fieldId, optionId)));
    }

    // ── 값 ───────────────────────────────────────────────────────────────────────

    /** 계약 {@code CustomFieldValueInput} 한 항목 — {@code value} 는 null 가능(값 삭제). */
    public static Map<String, Object> value(String fieldId, String fieldType, Object value) {
        Map<String, Object> input = new HashMap<>();
        input.put("fieldId", fieldId);
        input.put("fieldType", fieldType);
        input.put("value", value);
        return input;
    }

    /** 최신 version 과 함께 값만 PATCH(응답은 단언하지 않는다). */
    public static ApiResponse setValues(RegisteredUser actor, String taskId, List<Map<String, Object>> values) {
        return TaskApi.patch(actor, taskId, Map.of("customFieldValues", values));
    }

    /** Task 응답의 {@code customFieldValues}. */
    public static List<Map<String, Object>> values(ApiResponse task) {
        return task.json("$.customFieldValues");
    }

    /** Task 응답에서 그 필드의 {@code value}(없으면 null). */
    public static Object valueOf(ApiResponse task, String fieldId) {
        return values(task).stream().filter(item -> fieldId.equals(item.get("fieldId"))).findFirst()
                .map(item -> item.get("value")).orElse(null);
    }
}
