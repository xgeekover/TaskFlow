package com.taskflow.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.web.TestSupportController;
import java.io.IOException;
import java.io.StringReader;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * 드리프트 게이트가 실제로 드리프트를 잡는지 확인하는 자체 테스트. 실제 계약이 아직 없어도 게이트 로직(계약 해석, 매핑
 * 추출, 경로 정규화)을 검증한다. 테스트 전용 엔드포인트가 있는 프로필 컨텍스트를 쓴다 — 그 컨텍스트에서만 /api/v1 매핑이
 * 존재하기 때문이다.
 */
@ActiveProfiles(TestSupportController.PROFILE)
class ContractDriftGateTest extends IntegrationTest {

    private static final String SAMPLE_CONTRACT = """
            openapi: 3.1.0
            info: {title: sample, version: 0.0.0}
            servers:
              - url: /api/v1
            paths:
              /test-support/time:
                get: {x-taskflow-status: implemented}
              /test-support/echo/:
                parameters: []
                post: {x-taskflow-status: planned}
              /test-support/not-mapped/{taskId}:
                get: {x-taskflow-status: implemented}
            components:
              schemas:
                ErrorCode:
                  type: string
                  enum: [VALIDATION_FAILED, SOMETHING_NEW]
            """;

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping handlerMapping;

    @Test
    void parsesOperationsRelativeToTheServerBasePath() throws IOException {
        OpenApiContract contract = OpenApiContract.parse(new StringReader(SAMPLE_CONTRACT));

        assertThat(contract.operations()).containsExactlyInAnyOrder(
                "GET /api/v1/test-support/time",
                "POST /api/v1/test-support/echo",
                "GET /api/v1/test-support/not-mapped/{}");
        assertThat(contract.implementedOperations()).containsExactlyInAnyOrder(
                "GET /api/v1/test-support/time",
                "GET /api/v1/test-support/not-mapped/{}");
        assertThat(contract.errorCodes()).containsExactly("SOMETHING_NEW", "VALIDATION_FAILED");
    }

    @Test
    void extractsMappedApiEndpointsWithNormalizedPaths() {
        Set<String> implemented = ImplementedEndpoints.of(handlerMapping);

        assertThat(implemented).contains(
                "GET /api/v1/test-support/time",
                "POST /api/v1/test-support/echo",
                "POST /api/v1/test-support/validation");
        assertThat(implemented).allMatch(endpoint -> endpoint.contains(" /api/v1/"));
        assertThat(implemented).noneMatch(endpoint -> endpoint.contains("/error") || endpoint.contains("/actuator"));
    }

    @Test
    void detectsUndeclaredEndpointsAndMissingImplementations() throws IOException {
        OpenApiContract contract = OpenApiContract.parse(new StringReader(SAMPLE_CONTRACT));
        Set<String> implemented = ImplementedEndpoints.of(handlerMapping);

        Set<String> undeclared = new TreeSet<>(implemented);
        undeclared.removeAll(contract.operations());
        Set<String> missing = new TreeSet<>(contract.implementedOperations());
        missing.removeAll(implemented);

        // ① 계약에 없는 구현
        assertThat(undeclared).contains("POST /api/v1/test-support/validation", "GET /api/v1/test-support/boom")
                .doesNotContain("GET /api/v1/test-support/time", "POST /api/v1/test-support/echo");
        // ② implemented 로 표시됐지만 매핑이 없음
        assertThat(missing).containsExactly("GET /api/v1/test-support/not-mapped/{}");
    }

    @Test
    void normalizesPathVariableNamesAndTrailingSlashes() {
        assertThat(OpenApiContract.normalize("/api/v1/projects/{projectId}/tasks/{taskId}/"))
                .isEqualTo(OpenApiContract.normalize("/api/v1/projects/{id}/tasks/{task}"))
                .isEqualTo("/api/v1/projects/{}/tasks/{}");
    }
}
