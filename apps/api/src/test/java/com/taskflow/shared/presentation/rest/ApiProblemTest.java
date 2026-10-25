package com.taskflow.shared.presentation.rest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.domain.FieldErrorCode;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 계약 Problem·FieldError 의 불변식 — 직렬화 형태와 길이 상한. */
class ApiProblemTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void serializesAllNineFieldsIncludingNulls() {
        ApiProblem problem = new ApiProblem(ErrorCode.RESOURCE_NOT_FOUND, null, "/api/v1/tasks/x", List.of(), "abc", null);

        JsonNode json = JSON.valueToTree(problem);

        assertThat(json.propertyNames()).containsExactly("type", "title", "status", "detail", "instance", "code",
                "fieldErrors", "traceId", "currentVersion");
        assertThat(json.get("detail").isNull()).isTrue();
        assertThat(json.get("currentVersion").isNull()).isTrue();
        assertThat(json.get("fieldErrors").isArray()).isTrue();
        assertThat(json.get("type").asString()).isEqualTo("urn:taskflow:problem:resource-not-found");
    }

    @Test
    void currentVersionIsOnlyForVersionConflict() {
        assertThat(new ApiProblem(ErrorCode.VERSION_CONFLICT, "d", "/x", List.of(), "t", 7L).getCurrentVersion())
                .isEqualTo(7L);
        assertThatThrownBy(() -> new ApiProblem(ErrorCode.TASK_ARCHIVED, "d", "/x", List.of(), "t", 7L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ApiProblem(ErrorCode.VERSION_CONFLICT, "d", "/x", List.of(), "t", -1L))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void fieldErrorIsNormalizedToTheContract() {
        ApiFieldError emptyField = new ApiFieldError("", FieldErrorCode.UNKNOWN_FIELD, " ");
        assertThat(emptyField.field()).isNull(); // minLength 1 — 빈 이름은 "특정 필드 아님"
        assertThat(emptyField.message()).isEqualTo("Unknown field.");

        // 길이는 코드 포인트로 자르고 서로게이트 쌍을 가르지 않는다.
        ApiFieldError longOne = new ApiFieldError("😀".repeat(250), FieldErrorCode.TOO_LONG, "m".repeat(600));
        assertThat(longOne.field().codePointCount(0, longOne.field().length())).isEqualTo(200);
        assertThat(longOne.field()).isEqualTo("😀".repeat(200));
        assertThat(longOne.message()).hasSize(500);

        String json = JSON.writeValueAsString(new ApiFieldError(null, FieldErrorCode.REQUIRED, null));
        assertThat(json).isEqualTo("{\"field\":null,\"code\":\"REQUIRED\",\"message\":\"Value is required.\"}");
    }

    @Test
    void detailIsCutToTheContractLength() {
        ApiProblem problem = new ApiProblem(ErrorCode.VALIDATION_FAILED, "d".repeat(2500), "/x", List.of(), "t", null);
        assertThat(problem.getDetail()).hasSize(ApiProblem.MAX_DETAIL_LENGTH);
    }
}
