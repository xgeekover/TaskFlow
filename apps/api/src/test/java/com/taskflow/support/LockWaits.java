package com.taskflow.support;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import org.testcontainers.mariadb.MariaDBContainer;

/**
 * 결정적 동시성 테스트의 관찰 도구 — 다른 세션이 InnoDB 행 잠금을 기다리는 상태(LOCK WAIT)에 들어갈 때까지 root 관찰 연결로
 * 기다린다. "뒤쪽 요청이 실제로 잠금을 기다린다"를 확인한 뒤에 앞쪽 잠금을 놓아야 경쟁 순서가 타이밍 운에 기대지 않는다.
 *
 * <p>⚠ {@code information_schema.INNODB_TRX} 는 InnoDB 의 캐시({@code trx0i_s.cc} 의 {@code trx_i_s_cache})에서 나온다. 캐시는
 * <b>마지막으로 읽힌 지 100ms</b>({@code CACHE_MIN_IDLE_TIME_NS})가 지나야 다시 채워지고, 읽을 때마다 "마지막으로 읽힌 시각"이
 * 갱신된다. 그래서 100ms 보다 자주 물으면 첫 조회 때의 상태가 계속 돌아온다. 실측(MariaDB 12.3.3, 잠금 대기를 만든 직후부터 3초
 * 폴링, 간격마다 2회): 0·10·25·50·75·90ms 간격은 한 번도 대기를 못 봤고 120·200ms 간격은 첫 조회에서 봤다(P3-T05 에서는 25ms
 * 간격이 60초 동안 못 봤다). 매 조회 <b>전에</b> {@link #POLL_INTERVAL}(100ms 보다 넉넉히)만큼 쉰다 — 첫 조회도 쉬고 묻는다, 직전
 * 호출의 마지막 조회와도 100ms 이상 떨어지게.
 *
 * <p>세는 것은 서버 전체의 LOCK WAIT 트랜잭션이다 — 테스트 JVM 하나가 컨테이너 하나를 쓰고(D-030 싱글턴) 테스트는 차례로 돈다.
 */
public final class LockWaits {

    /** 조회 간격 — InnoDB 캐시의 최소 유휴 시간(100ms)의 두 배. */
    static final Duration POLL_INTERVAL = Duration.ofMillis(200);

    /** 이만큼 기다려도 대기가 보이지 않으면 실패 — 잠금 순서 가정이 바뀌었거나 요청이 이미 끝났다. */
    static final Duration TIMEOUT = Duration.ofSeconds(30);

    private static final String COUNT_WAITING = """
            SELECT COUNT(*) FROM information_schema.INNODB_TRX WHERE trx_state = 'LOCK WAIT'""";

    private LockWaits() {
    }

    /**
     * 지금 잠금을 기다리는 트랜잭션 수(한 번 본다) — "기다리지 않는다"를 단언하는 테스트가 요청이 도는 동안 0 인지 본다(WBS-04 리뷰 R1).
     */
    public static long current() throws SQLException {
        MariaDBContainer container = MariaDbTestContainer.started();
        try (Connection root = DriverManager.getConnection(MariaDbTestContainer.serverUrl(), "root", container.getPassword());
             PreparedStatement waiting = root.prepareStatement(COUNT_WAITING);
             ResultSet rs = waiting.executeQuery()) {
            rs.next();
            return rs.getLong(1);
        }
    }

    /**
     * 잠금을 기다리는 트랜잭션이 {@code count} 개 이상이 될 때까지 기다린다.
     *
     * @param expectation 실패 메시지에 넣을 기대(무엇이 무엇을 기다려야 하는가)
     * @throws AssertionError {@link #TIMEOUT} 안에 대기가 보이지 않을 때
     */
    public static void awaitAtLeast(int count, String expectation) throws InterruptedException, SQLException {
        MariaDBContainer container = MariaDbTestContainer.started();
        String url = MariaDbTestContainer.serverUrl(); // LOCAL INFILE 끔 — 앱 URL 과 같다(D-078 P6-S-03)
        Instant deadline = Instant.now().plus(TIMEOUT);
        long seen = 0;
        try (Connection root = DriverManager.getConnection(url, "root", container.getPassword());
             PreparedStatement waiting = root.prepareStatement(COUNT_WAITING)) {
            while (Instant.now().isBefore(deadline)) {
                Thread.sleep(POLL_INTERVAL);
                try (ResultSet rs = waiting.executeQuery()) {
                    rs.next();
                    seen = rs.getLong(1);
                }
                if (seen >= count) {
                    return;
                }
            }
        }
        throw new AssertionError("%d초 안에 잠금 대기(LOCK WAIT)가 %d개가 되지 않았다(마지막 관찰 %d개) — %s"
                .formatted(TIMEOUT.toSeconds(), count, seen, expectation));
    }
}
