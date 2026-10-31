package com.taskflow.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.api.ApiResponse;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 실패 주입 (테스트 전략 E-17·V-09) — 테스트 전용 DB 트리거({@code SIGNAL SQLSTATE '45000'})로 여러 행을 바꾸는 동작의 한 단계를
 * 실패시킨다. 운영 코드에는 훅이 없다. 조건은 <b>그 테스트가 만든 고유 ID 에만</b> 맞게 쓴다 — 같은 테이블을 쓰는 다른 테스트에 영향이
 * 없다. 메시지는 카나리 문자열이고 응답에 새지 않아야 한다({@link #assertConcealedFailure}). 닫으면 트리거를 지운다(try-with-resources
 * — 단언이 실패해도). 트리거 생성 권한은 Phase 1·2 에서 실측했다(앱 계정, 기존 가입·구성원 제거 원자성 테스트).
 */
public final class FailureTrigger implements AutoCloseable {

    /**
     * 500 본문에 있으면 안 되는 내부 정보(D-010, V-09) — 예외·SQL·드라이버·패키지·트리거. (SQLSTATE 숫자는 넣지 않는다 — 본문의
     * {@code traceId}·경로의 UUID 같은 16진수에 우연히 나올 수 있다.)
     */
    private static final Pattern INTERNALS = Pattern.compile(
            "(?i)exception|sqlstate|signal|trigger|jdbc|deadlock|stack ?trace|\\bat (com|org|java)\\.|com\\.taskflow"
                    + "|org\\.springframework|org\\.mariadb|select .* from|insert into|update .* set|delete from");
    private static final AtomicLong SEQUENCE = new AtomicLong();

    private final JdbcClient jdbc;
    private final String name;
    private final String canary;

    private FailureTrigger(JdbcClient jdbc, String name, String canary) {
        this.jdbc = jdbc;
        this.name = name;
        this.canary = canary;
    }

    /**
     * {@code event}({@code BEFORE INSERT}·{@code BEFORE UPDATE}·{@code BEFORE DELETE}) 의 행 트리거를 만든다.
     *
     * @param condition 트리거 안 {@code IF} 조건 — {@code NEW.}/{@code OLD.} 를 쓰고 그 테스트의 고유 ID 를 반드시 넣는다(값은 테스트가
     *                  만든 UUID 뿐이라 따옴표 안에 그대로 넣는다)
     */
    public static FailureTrigger arm(JdbcClient jdbc, String event, String table, String condition) {
        String name = "trg_test_e17_" + Long.toHexString(System.nanoTime()) + "_" + SEQUENCE.incrementAndGet();
        String canary = "CANARY-" + UUID.randomUUID();
        jdbc.sql("CREATE TRIGGER " + name + " " + event + " ON " + table + " FOR EACH ROW BEGIN IF " + condition
                + " THEN SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = '" + canary + "'; END IF; END").update();
        return new FailureTrigger(jdbc, name, canary);
    }

    /** 실패한 응답 — 500 {@code INTERNAL_ERROR} + {@code traceId} 뿐, 카나리·트리거 이름·SQL·예외·내부 경로 없음(V-09). */
    public ApiResponse assertConcealedFailure(ApiResponse response) {
        response.expectProblem(500, "INTERNAL_ERROR");
        assertThat(response.<String>json("$.traceId")).as("traceId 로만 추적한다").isNotBlank();
        assertThat(response.body()).as("트리거 메시지(카나리)·이름이 새지 않는다").doesNotContain(canary).doesNotContain(name);
        assertThat(INTERNALS.matcher(response.body()).find()).as("내부 정보 없음 — 본문: %s", response.body()).isFalse();
        return response;
    }

    @Override
    public void close() {
        jdbc.sql("DROP TRIGGER IF EXISTS " + name).update();
    }
}
