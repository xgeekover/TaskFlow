package com.taskflow.support.web;

import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.domain.FieldErrorCode;
import com.taskflow.shared.domain.FieldViolation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.hibernate.validator.constraints.UniqueElements;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 테스트 소스에만 있는 컨트롤러 — 오류 응답·보안 체인을 실제 /api/v1 경로에서 검증하려고 둔다.
 *
 * <p>{@value #PROFILE} 프로필에서만 등록된다. 그래서 프로필을 켜지 않은 컨텍스트(계약 드리프트 테스트 포함)와
 * 개발 실행({@code bootTestRun} — 테스트 클래스도 컴포넌트 스캔 범위에 들어간다)에는 나타나지 않는다.
 */
@RestController
@Profile(TestSupportController.PROFILE)
@RequestMapping(TestSupportController.BASE_PATH)
public class TestSupportController {

    public static final String PROFILE = "test-support";
    public static final String BASE_PATH = "/api/v1/test-support";

    private final JdbcClient jdbc;

    public TestSupportController(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record CreateRequest(@NotBlank String name, @Min(1) int count) {
    }

    public record TimeView(Instant at, LocalDate date, String text) {
    }

    public enum Color { RED, GREEN }

    public record NestedRequest(@NotBlank String label) {
    }

    public record ItemRequest(@NotBlank String name) {
    }

    /** FieldErrorCode 매핑을 요청 본문으로 확인하는 DTO — 필드마다 다른 제약·타입을 둔다. */
    public record ConstraintsRequest(
            @NotNull Integer requiredNumber,
            @NotEmpty List<String> tags,
            @Size(min = 2, max = 5) String code,
            @Size(min = 1, max = 2) List<String> labels,
            @Max(100) Integer size,
            @Digits(integer = 3, fraction = 2) BigDecimal amount,
            @Pattern(regexp = "^[a-z]+$") String key,
            @Email String email,
            UUID ownerId,
            Color color,
            @UniqueElements List<UUID> participantIds,
            @Valid NestedRequest nested,
            List<@Valid ItemRequest> items,
            @AssertTrue Boolean accepted) {
    }

    /**
     * 전역 JSON 입력 규칙(D-063 — 스칼라 강제 변환 금지, {@code LocalDate} 형식·범위)을 대상 타입마다 확인하는 DTO. 모두 nullable 이라
     * 생략·null 은 받는다 — 받은 값을 그대로 돌려줘 값이 바뀌지 않았음을 확인한다.
     */
    public record ScalarsRequest(Long count, Integer position, Boolean flag, String text, Color color, LocalDate day,
            BigDecimal amount, List<Long> numbers, List<String> words, @Valid NestedRequest nested) {
    }

    /**
     * 짝 없는 서로게이트 거부(D-080 P6-S-06)를 업무 요청에 없는 모양(맵의 키·값, 배열, JSON 트리)으로 확인하는 DTO — 받은 값을 그대로
     * 돌려준다.
     */
    public record TextsRequest(Map<String, String> labels, String[] tags, tools.jackson.databind.JsonNode tree) {
    }

    @PostMapping("/validation")
    CreateRequest validate(@Valid @RequestBody CreateRequest request) {
        return request;
    }

    @PostMapping("/texts")
    TextsRequest texts(@RequestBody TextsRequest request) {
        return request;
    }

    @PostMapping("/scalars")
    ScalarsRequest scalars(@Valid @RequestBody ScalarsRequest request) {
        return request;
    }

    @PostMapping("/constraints")
    Map<String, String> constraints(@Valid @RequestBody ConstraintsRequest request) {
        return Map.of("result", "ok");
    }

    @GetMapping("/params")
    Map<String, Integer> params(@RequestParam @Min(1) int size) {
        return Map.of("size", size);
    }

    /** 쿼리 파라미터 규칙(README §3·§4, 테스트 전략 V-01~V-03·V-06) — field 는 HTTP 이름. */
    @GetMapping("/query")
    Map<String, String> query(
            @RequestParam UUID projectId,
            @RequestParam(required = false) Color color,
            @RequestParam(required = false) List<Color> colors,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            @RequestParam(required = false) @Pattern(regexp = "^[a-z]+$") String tag,
            @RequestParam(name = "q", required = false) @Size(max = 5) String searchText) {
        return Map.of("projectId", projectId.toString());
    }

    /** UUID 경로 변수 — 형식이 아니면 404 (D-045). */
    @GetMapping("/items/{itemId}")
    Map<String, String> item(@PathVariable UUID itemId) {
        return Map.of("id", itemId.toString());
    }

    /** 제약이 붙은 경로 변수 — 위반도 404 (형식 정보를 드러내지 않는다). */
    @GetMapping("/codes/{code}")
    Map<String, String> code(@PathVariable @Size(max = 3) String code) {
        return Map.of("code", code);
    }

    @GetMapping("/not-found")
    void notFound() {
        throw new DomainException(ErrorCode.RESOURCE_NOT_FOUND, "Task was not found.");
    }

    @GetMapping("/conflict")
    void conflict() {
        throw DomainException.versionConflict("Task was modified by another request.", 3);
    }

    /** 도메인 규칙이 필드를 가리키는 오류(계약: CUSTOM_FIELD_REQUIRED 는 fieldErrors 에 빠진 필드). */
    @GetMapping("/domain-field-error")
    void domainFieldError() {
        throw new DomainException(ErrorCode.CUSTOM_FIELD_REQUIRED, "Required custom field values are missing.",
                List.of(new FieldViolation("customFieldValues.risk_level", FieldErrorCode.REQUIRED, null),
                        new FieldViolation("customFieldValues.due_reason", FieldErrorCode.REQUIRED,
                                "Required custom field is missing.")));
    }

    /**
     * MariaDB 오류 1020 을 실제 서버·드라이버·{@code JdbcClient} 경로로 일으킨다 — {@code SIGNAL} 은 저장 프로그램 밖에서도
     * 쓸 수 있다(12.3 실측). 실제 경쟁(REPEATABLE READ 스냅샷)에서 나는 1020 은 영속성 테스트가 따로 재현한다.
     */
    @GetMapping("/record-changed")
    void recordChanged() {
        jdbc.sql("SIGNAL SQLSTATE 'HY000' SET MYSQL_ERRNO = 1020, "
                + "MESSAGE_TEXT = 'Record has changed since last read in table ''tasks''; try restarting transaction'")
                .update();
    }

    @GetMapping("/boom")
    void boom() {
        throw new IllegalStateException("INTERNAL-DETAIL select * from users where id = 42");
    }

    @GetMapping("/time")
    TimeView time() {
        return new TimeView(Instant.parse("2026-10-25T08:00:00.123456Z"), LocalDate.of(2026, 10, 25), "한글 응답");
    }

    @PostMapping("/echo")
    Map<String, String> echo() {
        return Map.of("result", "ok");
    }
}
