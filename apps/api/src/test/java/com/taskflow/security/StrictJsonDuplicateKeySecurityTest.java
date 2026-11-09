package com.taskflow.security;

import static com.taskflow.support.api.ProjectWorld.createProject;
import static com.taskflow.support.api.ProjectWorld.createWorkspace;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.Client;
import com.taskflow.support.api.CommentApi;
import com.taskflow.support.api.CustomFieldApi;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * <b>P8-S-03 회귀</b>(P8-T21 ③ — D-063 엄격 JSON 계열, P6-9.4 #2): 요청 본문 JSON 의 같은 키는 어디에 있든 400 {@code MALFORMED_REQUEST}
 * (계약에 이미 있는 "본문을 해석할 수 없음" 코드 — 필드 오류 없음)이고 아무것도 만들거나 바꾸지 않는다. 고치기 전에는 Jackson 기본값대로 마지막
 * 값이 이겼다 — 앱 안의 판정·사용은 같은 해석 결과라 우회는 없었지만, 앞단(감사·WAF)이 첫 값을 보면 둘이 어긋난다. 이제 공유 JSON 팩토리의
 * {@code StreamReadFeature.STRICT_DUPLICATE_DETECTION}({@code JsonInputConfiguration})이 파서 단계에서 거부한다 — 요청 DTO 의 최상위·배열
 * 항목·중첩 객체, 그리고 JSON 트리로 받는 값(사용자 정의 필드 값) 안의 객체까지. 대조: 같은 본문에서 중복만 빼면 평소대로 받는다.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class StrictJsonDuplicateKeySecurityTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JsonMapper jsonMapper;

    private RegisteredUser lead;
    private String project;
    private String task;
    private String textField;

    @BeforeAll
    void createWorld() {
        lead = new TestApi(mockMvc).register("p8t21-dup");
        String workspace = createWorkspace(lead, "p8t21dup W");
        project = createProject(lead, workspace, "p8t21dup P");
        task = TaskApi.createTask(lead, project, "p8t21dup 원래 제목");
        textField = CustomFieldApi.createField(lead, project, "p8t21text", "TEXT");
    }

    /**
     * 오퍼레이션 4곳(댓글 작성·Task 수정·Task 생성·사용자 정의 필드 생성) × 위치(최상위 — 값이 같아도·{@code version}, 배열 항목 안, 중첩 객체
     * {@code settings}, JSON 트리 값 안의 객체) → 모두 400 {@code MALFORMED_REQUEST}, 필드 오류·내부 정보 없음, Task 는 그대로.
     */
    @Test
    void duplicateKeysAnywhereInARequestBodyAreAMalformedRequest() {
        Client client = lead.browser();
        String comments = CommentApi.commentsPath(task);
        String taskPath = TaskApi.taskPath(task);
        long version = TaskApi.version(lead, task);
        String item = "{\"fieldId\":\"" + textField + "\",\"fieldType\":\"TEXT\",";
        Map<String, ApiResponse> rejected = new LinkedHashMap<>();
        rejected.put("댓글 작성 — 최상위", client.perform(HttpMethod.POST, comments,
                "{\"body\":\"첫 값\",\"body\":\"둘째 값\"}"));
        rejected.put("댓글 작성 — 최상위(같은 값)", client.perform(HttpMethod.POST, comments,
                "{\"body\":\"같음\",\"body\":\"같음\"}"));
        rejected.put("Task 수정 — 최상위", client.perform(HttpMethod.PATCH, taskPath,
                "{\"version\":" + version + ",\"title\":\"p8t21 a\",\"title\":\"p8t21 b\"}"));
        rejected.put("Task 수정 — 최상위 version", client.perform(HttpMethod.PATCH, taskPath,
                "{\"version\":99,\"version\":" + version + ",\"title\":\"p8t21 a\"}"));
        rejected.put("Task 수정 — 배열 항목 안", client.perform(HttpMethod.PATCH, taskPath,
                "{\"version\":" + version + ",\"customFieldValues\":[" + item + "\"value\":\"a\",\"value\":\"b\"}]}"));
        rejected.put("Task 수정 — JSON 트리 값 안의 객체", client.perform(HttpMethod.PATCH, taskPath,
                "{\"version\":" + version + ",\"customFieldValues\":[" + item + "\"value\":{\"k\":1,\"k\":2}}]}"));
        rejected.put("Task 생성 — 최상위", client.perform(HttpMethod.POST, TaskApi.tasksPath(project),
                "{\"title\":\"p8t21-first\",\"title\":\"p8t21-second\"}"));
        rejected.put("사용자 정의 필드 생성 — 중첩 객체 settings", client.perform(HttpMethod.POST,
                CustomFieldApi.fieldsPath(project), numberField("p8t21dupnum", "{\"decimalPlaces\":1,\"decimalPlaces\":2}")));
        SoftAssertions softly = new SoftAssertions();
        rejected.forEach((label, response) -> {
            softly.assertThat(response.status()).as("%s — %s", label, response.body()).isEqualTo(400);
            softly.assertThat(response.code()).as(label).isEqualTo("MALFORMED_REQUEST");
            softly.assertThat(response.status() == 400 ? response.<List<Object>>json("$.fieldErrors") : List.of())
                    .as("%s — 필드 오류 없음", label).isEmpty();
            softly.assertThat(response.body()).as("%s — 내부 정보 없음", label).doesNotContain("Duplicate")
                    .doesNotContainIgnoringCase("jackson");
        });
        softly.assertThat(TaskApi.version(lead, task)).as("Task 가 바뀌지 않는다").isEqualTo(version);
        softly.assertAll();
    }

    /** 대조 — 같은 본문에서 중복만 빼면 평소 판정이다(거부의 이유가 중복 키다). */
    @Test
    void theSameBodiesWithoutTheDuplicateAreReadAsUsual() {
        Client client = lead.browser();
        String control = TaskApi.createTask(lead, project, "p8t21dup 대조");
        String item = "{\"fieldId\":\"" + textField + "\",\"fieldType\":\"TEXT\",";
        SoftAssertions softly = new SoftAssertions();
        softly.assertThat(client.perform(HttpMethod.POST, CommentApi.commentsPath(control), "{\"body\":\"둘째 값\"}")
                .status()).as("댓글 작성").isEqualTo(201);
        ApiResponse patched = client.perform(HttpMethod.PATCH, TaskApi.taskPath(control), "{\"version\":"
                + TaskApi.version(lead, control) + ",\"customFieldValues\":[" + item + "\"value\":\"b\"}]}");
        softly.assertThat(patched.status()).as("Task 수정 — %s", patched.body()).isEqualTo(200);
        ApiResponse tree = client.perform(HttpMethod.PATCH, TaskApi.taskPath(control), "{\"version\":"
                + TaskApi.version(lead, control) + ",\"customFieldValues\":[" + item + "\"value\":{\"k\":1,\"j\":2}}]}");
        softly.assertThat(tree.code()).as("JSON 트리 값의 객체(키가 다름) — TEXT 형식 판정").isEqualTo("VALIDATION_FAILED");
        ApiResponse field = client.perform(HttpMethod.POST, CustomFieldApi.fieldsPath(project),
                numberField("p8t21num", "{\"decimalPlaces\":2}"));
        softly.assertThat(field.status()).as("사용자 정의 필드 생성 — %s", field.body()).isEqualTo(201);
        softly.assertAll();
    }

    /** 배선 — Boot 가 만든 JsonMapper(Spring MVC 변환기가 쓰는 것)의 파서가 중복 키를 거부한다. */
    @Test
    void theAutoConfiguredJsonMapperRejectsDuplicateKeys() {
        assertThat(jsonMapper.isEnabled(StreamReadFeature.STRICT_DUPLICATE_DETECTION)).isTrue();
    }

    private static String numberField(String fieldKey, String settings) {
        return "{\"name\":\"" + fieldKey + "\",\"fieldKey\":\"" + fieldKey + "\",\"fieldType\":\"NUMBER\",\"settings\":"
                + settings + "}";
    }
}
