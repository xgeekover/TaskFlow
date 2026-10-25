package com.taskflow.contract;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.domain.FieldErrorCode;
import com.taskflow.support.IntegrationTest;
import java.io.IOException;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * 계약 드리프트 게이트 (D-028 ①②④). 정본은 {@code contracts/openapi.yaml}.
 *
 * <ol>
 *   <li>① 구현된 /api/v1 엔드포인트(메서드+경로) ⊆ 계약</li>
 *   <li>② 계약의 {@code x-taskflow-status: implemented} 오퍼레이션 ⊆ 실제 매핑</li>
 *   <li>④ 백엔드 {@link ErrorCode} = 계약 {@code components.schemas.ErrorCode.enum} — 이름 집합과 코드별 HTTP 상태(스키마 설명
 *       표), 그리고 {@link FieldErrorCode} = 계약 {@code FieldErrorCode.enum}</li>
 * </ol>
 * 경로 변수 이름 차이는 {@code {}} 로 정규화한다. 계약 파일이 없으면 통과가 아니라 <b>건너뜀</b>(assumption)으로 끝난다.
 * 테스트 전용 컨트롤러는 별도 프로필에서만 등록되므로 이 테스트의 컨텍스트에는 없다. 게이트 로직 자체는
 * {@link ContractDriftGateTest} 가 샘플 계약으로 검증한다.
 */
class ContractDriftTest extends IntegrationTest {

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping handlerMapping;

    @Test
    void implementedEndpointsAreDeclaredInTheContract() throws IOException {
        OpenApiContract contract = OpenApiContract.loadOrSkip();

        Set<String> undeclared = new TreeSet<>(ImplementedEndpoints.of(handlerMapping));
        undeclared.removeAll(contract.operations());

        assertThat(undeclared)
                .as("계약(contracts/openapi.yaml)에 없는 엔드포인트가 구현돼 있다 — 계약에 먼저 추가해야 한다(Queen 승인)")
                .isEmpty();
    }

    @Test
    void operationsMarkedImplementedAreActuallyMapped() throws IOException {
        OpenApiContract contract = OpenApiContract.loadOrSkip();

        Set<String> missing = new TreeSet<>(contract.implementedOperations());
        missing.removeAll(ImplementedEndpoints.of(handlerMapping));

        assertThat(missing).as("계약에 x-taskflow-status: implemented 로 표시됐지만 실제 매핑이 없다").isEmpty();
    }

    /**
     * 게이트 ② 역방향(테스트 전략 P-03): 실제로 매핑된 오퍼레이션이 계약에서 아직 {@code planned} 면 표시 갱신 누락이다 — 구현한
     * 작업이 같은 변경에서 {@code implemented} 로 바꿔야 한다(README §12).
     */
    @Test
    void mappedOperationsAreMarkedImplemented() throws IOException {
        OpenApiContract contract = OpenApiContract.loadOrSkip();

        Set<String> unmarked = new TreeSet<>(ImplementedEndpoints.of(handlerMapping));
        unmarked.retainAll(contract.operations());
        unmarked.removeAll(contract.implementedOperations());

        assertThat(unmarked).as("매핑돼 있는데 계약은 x-taskflow-status: planned — implemented 로 바꿔야 한다").isEmpty();
    }

    @Test
    void errorCodesMatchTheContract() throws IOException {
        OpenApiContract contract = OpenApiContract.loadOrSkip();
        assertThat(contract.errorCodes()).as("계약에 components.schemas.ErrorCode.enum 이 있어야 한다 (D-010)").isNotNull();
        Set<String> backend = Arrays.stream(ErrorCode.values()).map(Enum::name)
                .collect(Collectors.toCollection(TreeSet::new));

        Set<String> onlyInContract = new TreeSet<>(contract.errorCodes());
        onlyInContract.removeAll(backend);
        Set<String> onlyInBackend = new TreeSet<>(backend);
        onlyInBackend.removeAll(contract.errorCodes());

        // 양방향 차이를 한 번에 보고한다.
        assertSoftly(softly -> {
            softly.assertThat(onlyInContract).as("계약에만 있는 ErrorCode (%d개)", onlyInContract.size()).isEmpty();
            softly.assertThat(onlyInBackend).as("백엔드에만 있는 ErrorCode (%d개)", onlyInBackend.size()).isEmpty();
        });
    }

    @Test
    void errorCodeHttpStatusesMatchTheContractTable() throws IOException {
        OpenApiContract contract = OpenApiContract.loadOrSkip();
        // 표 자체가 enum 과 어긋나면 상태 비교가 의미 없다 — 계약 쪽 결함으로 먼저 드러낸다.
        assertThat(contract.errorCodeStatuses().keySet())
                .as("계약 ErrorCode 설명 표의 코드 = enum (계약 결함이면 계약 담당에게)")
                .containsExactlyInAnyOrderElementsOf(contract.errorCodes());

        Map<String, Integer> backend = new TreeMap<>();
        for (ErrorCode code : ErrorCode.values()) {
            backend.put(code.name(), code.httpStatus());
        }
        assertThat(backend).as("코드별 HTTP 상태 — 계약 ErrorCode 표 기준(코드마다 상태는 하나로 고정)")
                .containsExactlyInAnyOrderEntriesOf(new TreeMap<>(contract.errorCodeStatuses()));
    }

    @Test
    void fieldErrorCodesMatchTheContract() throws IOException {
        OpenApiContract contract = OpenApiContract.loadOrSkip();
        assertThat(contract.fieldErrorCodes()).as("계약에 components.schemas.FieldErrorCode.enum 이 있어야 한다").isNotNull();

        assertThat(Arrays.stream(FieldErrorCode.values()).map(Enum::name).toList())
                .as("fieldErrors[].code 값 = 계약 FieldErrorCode")
                .containsExactlyInAnyOrderElementsOf(contract.fieldErrorCodes());
    }

    @Test
    void problemTypesFollowTheContractUrnPattern() throws IOException {
        OpenApiContract contract = OpenApiContract.loadOrSkip();
        String pattern = ProblemContract.of(contract).typePattern();

        assertSoftly(softly -> {
            for (ErrorCode code : ErrorCode.values()) {
                softly.assertThat(code.type()).as("%s 의 type", code).matches(pattern)
                        .isEqualTo("urn:taskflow:problem:" + code.name().toLowerCase().replace('_', '-'));
                softly.assertThat(code.title()).as("%s 의 title", code).isNotBlank().hasSizeLessThanOrEqualTo(200);
                softly.assertThat(code.defaultDetail()).as("%s 의 기본 detail", code).isNotBlank()
                        .hasSizeLessThanOrEqualTo(2000);
            }
        });
    }
}
