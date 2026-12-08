package com.taskflow.support;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.Future;
import javax.sql.DataSource;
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
    public static final Duration POLL_INTERVAL = Duration.ofMillis(200);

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
     * 일이 끝날 때까지(최대 {@code limit}) 잠금 대기 수의 가장 큰 값을 본다 — "기다리지 않는다"를 단언하는 테스트용(WBS-14 리뷰 R1).
     * 매 조회 <b>전에</b> {@link #POLL_INTERVAL} 만큼 쉰다: 위의 캐시 때문에 간격이 100ms 보다 짧으면 첫 조회(요청이 아직 기다리기 전)의
     * 0 이 계속 돌아온다. 예전 50ms 루프가 대기를 본 것은 조회마다 root 연결을 여는 시간이 간격을 늘려 준 덕일 뿐이다(WBS-15 실측 — 가드를
     * 지운 GB1 에서 옛 루프와 이 루프 모두 대기 1 을 봤다). 일이 기다리면 blocker 를 놓을 때까지 끝나지 않으므로 첫 조회({@code POLL_INTERVAL}
     * 뒤)부터 대기가 보인다. 상한을 넘기면 그때의 조회(역시 쉬고 물은 값)까지 넣고 돌려준다 — 끝났는지는 호출자가 {@code work} 로 본다.
     */
    public static long maxUntilDone(Future<?> work, Duration limit) throws InterruptedException, SQLException {
        long deadline = System.nanoTime() + limit.toNanos();
        long max = 0;
        while (!work.isDone()) {
            Thread.sleep(POLL_INTERVAL);
            max = Math.max(max, current());
            if (System.nanoTime() - deadline >= 0) {
                break;
            }
        }
        return max;
    }

    /**
     * 앱 연결이 보는 {@code innodb_lock_wait_timeout} 이 {@code limit} 보다 긴지 확인한다 — 풀 연결 하나의 세션 값({@code @@SESSION} — 따로
     * 정하지 않았으면 전역 값)과 전역 값({@code @@GLOBAL} — 새 연결과 {@code DEFAULT} 로 되돌린 세션이 받는 값) 둘 다. 짧으면 남의 행 잠금을
     * 기다린 요청이 상한 안에 1205 로 끝나 "곧바로 끝났다"처럼 보이고, {@link #maxUntilDone} 의 상한도 의미가 없다.
     *
     * <p>⚠ 세션 값은 풀 연결마다 다를 수 있다 — Hikari 는 돌려받은 연결의 자동 커밋·격리 수준은 되돌리지만 세션 변수는 되돌리지 않는다. 그래서
     * 연결 하나의 세션 값만으로는 요청이 쓸 모든 연결을 보장하지 못하고, 전역 값도 본다. {@code src/main} 은 이 값을 정하지 않는다. 세션 값을
     * 바꾸는 테스트({@code ParentFkConcurrencyTest} 의 20초)는 연결을 풀에 돌려주기 전에 {@code DEFAULT} 로 되돌린다(WBS-15 리뷰 L3).
     */
    public static void assertLockWaitTimeoutOutlasts(DataSource dataSource, Duration limit) throws SQLException {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT @@SESSION.innodb_lock_wait_timeout, @@GLOBAL.innodb_lock_wait_timeout");
             ResultSet rs = statement.executeQuery()) {
            rs.next();
            requireLonger("세션", rs.getLong(1), limit);
            requireLonger("전역", rs.getLong(2), limit);
        }
    }

    private static void requireLonger(String scope, long seconds, Duration limit) {
        if (seconds <= limit.toSeconds()) {
            throw new AssertionError("%s innodb_lock_wait_timeout %d초가 상한 %d초보다 길어야 한다 — 기다린 요청이 상한 안에 1205 로 끝나면 "
                    .formatted(scope, seconds, limit.toSeconds()) + "'곧바로'로 보인다");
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
