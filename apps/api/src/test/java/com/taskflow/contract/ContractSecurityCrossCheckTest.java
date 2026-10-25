package com.taskflow.contract;

import static com.taskflow.support.web.SpaCsrf.validToken;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

import com.jayway.jsonpath.JsonPath;
import com.taskflow.support.IntegrationTest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * 계약의 보안 선언과 실제 보안 체인을 실제 요청으로 대조한다 (테스트 전략 P-18 의 기본형, 문서 검토 A-03).
 *
 * <ul>
 *   <li>보안 대안 중 세션 없는 것이 있는 오퍼레이션(= 인증 불필요: csrf·register·login·logout·password-reset)은 세션 없이
 *       CSRF 토큰만으로 호출할 때 401 이 아니다 — 공개 경로 집합이 계약보다 좁지 않다.</li>
 *   <li>모든 대안이 세션을 요구하는 오퍼레이션은 세션 없이 호출하면 401 AUTHENTICATION_REQUIRED — 공개 경로 집합이 계약보다
 *       넓지 않다.</li>
 *   <li>GET 이 아닌 모든 오퍼레이션은 CSRF 토큰이 없으면(공개 오퍼레이션 포함) 403 CSRF_INVALID — CSRF 는 인증보다 먼저다.</li>
 * </ul>
 * 경로 변수에는 존재하지 않는 UUID 를 넣는다. 아직 구현되지 않은 공개 오퍼레이션은 404(핸들러 없음)가 정상이다.
 */
class ContractSecurityCrossCheckTest extends IntegrationTest {

    private static final String NON_EXISTENT_ID = "0192f1a0-0000-7000-8000-000000000000";
    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS");

    @Autowired
    MockMvc mockMvc;

    @Test
    void operationsWithoutSessionRequirementAreReachableWithoutASession() throws Exception {
        List<OpenApiContract.Operation> publicOperations = operations().stream()
                .filter(operation -> !operation.sessionRequired()).toList();
        // 계약 공개 오퍼레이션이 사라지면(계약 변경) 이 테스트가 아무것도 검사하지 않게 되는 것을 막는다.
        assertThat(publicOperations).extracting(OpenApiContract.Operation::endpoint)
                .contains("GET /api/v1/auth/csrf", "POST /api/v1/auth/login", "POST /api/v1/auth/logout");

        SoftAssertions softly = new SoftAssertions();
        for (OpenApiContract.Operation operation : publicOperations) {
            MvcResult result = perform(operation, true);
            softly.assertThat(result.getResponse().getStatus())
                    .as("%s — 계약상 세션 없이 호출 가능(공개 경로여야 함)", operation.endpoint())
                    .isNotIn(401, 403);
        }
        softly.assertAll();
    }

    @Test
    void operationsRequiringASessionAre401WithoutOne() throws Exception {
        List<OpenApiContract.Operation> protectedOperations = operations().stream()
                .filter(OpenApiContract.Operation::sessionRequired).toList();
        assertThat(protectedOperations).isNotEmpty();

        SoftAssertions softly = new SoftAssertions();
        for (OpenApiContract.Operation operation : protectedOperations) {
            MvcResult result = perform(operation, true);
            softly.assertThat(result.getResponse().getStatus())
                    .as("%s — 계약상 세션 필요", operation.endpoint()).isEqualTo(401);
            softly.assertThat(code(result)).as("%s", operation.endpoint()).isEqualTo("AUTHENTICATION_REQUIRED");
        }
        softly.assertAll();
    }

    @Test
    void stateChangingOperationsRequireTheCsrfHeaderEvenWhenPublic() throws Exception {
        SoftAssertions softly = new SoftAssertions();
        for (OpenApiContract.Operation operation : operations()) {
            if (SAFE_METHODS.contains(operation.method())) {
                continue;
            }
            MvcResult result = perform(operation, false);
            softly.assertThat(result.getResponse().getStatus())
                    .as("%s — CSRF 헤더 없음", operation.endpoint()).isEqualTo(403);
            softly.assertThat(code(result)).as("%s", operation.endpoint()).isEqualTo("CSRF_INVALID");
        }
        softly.assertAll();
    }

    private static List<OpenApiContract.Operation> operations() throws IOException {
        List<OpenApiContract.Operation> operations = OpenApiContract.loadOrSkip().operationDetails();
        assertThat(operations).as("계약 오퍼레이션").isNotEmpty();
        return operations;
    }

    private MvcResult perform(OpenApiContract.Operation operation, boolean withCsrfToken) throws Exception {
        String path = operation.path().replace("{}", NON_EXISTENT_ID);
        MockHttpServletRequestBuilder request = request(HttpMethod.valueOf(operation.method()), path);
        if (withCsrfToken) {
            request.with(validToken());
        }
        return mockMvc.perform(request).andReturn();
    }

    private static String code(MvcResult result) throws Exception {
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        return body.isEmpty() ? null : JsonPath.read(body, "$.code");
    }
}
