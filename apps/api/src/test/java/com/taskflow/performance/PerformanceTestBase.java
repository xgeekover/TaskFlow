package com.taskflow.performance;

import com.taskflow.shared.domain.IdGenerator;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.task.domain.TaskTree;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.ToLongFunction;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 성능 점검 기반 (테스트 전략 §12·§4.1 — {@code @Tag("performance")}: 기본 {@code test} 에서 빠지고 {@code ./gradlew perfTest} 로만 돈다, P-14).
 *
 * <ul>
 *   <li><b>측정은 실제 HTTP</b> — 무작위 포트의 내장 Tomcat 에 JDK {@code HttpClient} 로({@link HttpBrowser} — 실제 로그인 세션·CSRF). MockMvc 는
 *       서블릿 컨테이너·소켓 전송을 건너뛰므로 측정에 쓰지 않는다(E-10). 클라이언트와 서버가 같은 JVM 이라 클라이언트 비용(본문 수신)도 시간에
 *       들어간다 — 브라우저가 기다리는 시간에 가깝다.</li>
 *   <li><b>준비(Given)</b> — 사용자·워크스페이스·프로젝트·상태·마일스톤은 공개 API({@code support.api.TestApi} — MockMvc, 행위자마다 고유 원격
 *       주소라 레이트 리밋 키가 갈린다 — DI-7), 대량 Task·간선·연결은 SQL({@link PerformanceSeed} — 앱이 만들 수 있는 값만, DI-4).</li>
 *   <li>통합 테스트와 같은 DB·설정({@link IntegrationTest} — Testcontainers 싱글턴 MariaDB 12.3·정본 cnf, BCrypt 강도 4, 경계 가짜). 컨텍스트만
 *       RANDOM_PORT 로 따로다. {@code perfTest} 는 별도 JVM 이라 컨테이너도 따로 뜬다 — DB 에는 성능 시드만 있다(§12 의 "새 데이터베이스"를
 *       JVM 단위로 만족, DI-6).</li>
 *   <li>클래스 단위 공유 픽스처(PER_CLASS + {@code @BeforeAll})는 조회 측정 동안 읽기 전용이다(DI-2). 쓰기 측정(의존성 추가)은 매번 새 Task 를
 *       선행으로 쓴다.</li>
 *   <li>측정마다 앞뒤 load average 를 남기고, 1분 평균이 {@link LoadAverage#QUIET} 를 넘으면 최대 {@link LoadAverage#MAX_WAIT} 기다린다(같은
 *       컴퓨터의 다른 빌드). 측정 묶음 전에 GC 를 한 번 부른다(앞 묶음의 쓰레기가 다음 묶음 중간에 치워지지 않게).</li>
 * </ul>
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@Tag("performance")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
abstract class PerformanceTestBase extends IntegrationTest {

    @LocalServerPort
    int port;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    IdGenerator ids;

    @Autowired
    Clock clock;

    PerformanceReport report;

    PerformanceSeed seed() {
        return new PerformanceSeed(jdbcTemplate, ids);
    }

    /** 실제 HTTP 로그인 세션. */
    HttpBrowser login(RegisteredUser user) {
        return HttpBrowser.loggedIn(port, user.email(), user.password());
    }

    /**
     * WBS 전위 순서(D-130·D-131 — 타임라인 {@code tasks} 순서의 기대값, 카드 WBS-07): 보관되지 않은 행 {@code rows} 의 뿌리(부모 없음 또는 부모가
     * 목록에 없음)부터 깊이 우선, 형제는 ({@code wbsPosition}, {@code id} 부호 없는 바이트 — {@link TaskTree#ID_ORDER}) 순. 앱의
     * {@link TaskTree} 와 따로 쓴 기대값이다(재귀 — 깊이 ≤ 5).
     */
    static <T> List<T> wbsPreorder(Collection<T> rows, Function<T, UUID> id, Function<T, UUID> parent,
            ToLongFunction<T> wbsPosition) {
        Map<UUID, T> byId = new HashMap<>();
        rows.forEach(row -> byId.put(id.apply(row), row));
        Comparator<T> siblings = Comparator.comparingLong(wbsPosition).thenComparing(id, TaskTree.ID_ORDER);
        Map<UUID, List<T>> children = new HashMap<>();
        List<T> roots = new ArrayList<>();
        for (T row : rows) {
            UUID parentId = parent.apply(row);
            if (parentId != null && byId.containsKey(parentId)) {
                children.computeIfAbsent(parentId, key -> new ArrayList<>()).add(row);
            } else {
                roots.add(row);
            }
        }
        List<T> ordered = new ArrayList<>(rows.size());
        roots.stream().sorted(siblings).forEach(root -> visit(root, id, children, siblings, ordered));
        return ordered;
    }

    private static <T> void visit(T row, Function<T, UUID> id, Map<UUID, List<T>> children, Comparator<T> siblings,
            List<T> ordered) {
        ordered.add(row);
        children.getOrDefault(id.apply(row), List.of()).stream().sorted(siblings)
                .forEach(child -> visit(child, id, children, siblings, ordered));
    }

    /** 요청자의 "오늘" — 가입 기본 시간대 Asia/Seoul(D-007, 시드의 지연·임박 분포용). */
    LocalDate today() {
        return LocalDate.now(clock.withZone(ZoneId.of("Asia/Seoul")));
    }

    /**
     * 측정 한 묶음 — (load 가 높으면 잠시 기다린 뒤) 워밍업 {@code warmup} 회(버림) → 순차 {@code runs} 회. 모든 응답이 {@code status} 여야
     * 한다(틀린 응답을 잰 수치는 의미가 없다). {@code call} 은 회차 번호(워밍업 포함 0부터)를 받는다 — 쓰기 측정이 회차마다 새 대상을 고른다.
     */
    Sample measure(String operation, int warmup, int runs, int status, IntFunction<HttpBrowser.Response> call) {
        LoadAverage.Wait wait = LoadAverage.awaitQuiet();
        System.gc();
        String startedAt = PerformanceEnvironment.clock();
        long[] nanos = new long[runs];
        HttpBrowser.Response last = null;
        for (int i = 0; i < warmup + runs; i++) {
            HttpBrowser.Response response = call.apply(i).expect(status);
            if (i >= warmup) {
                nanos[i - warmup] = response.nanos();
            }
            last = response;
        }
        return new Sample(operation, warmup, Latency.of(nanos), last, wait, LoadAverage.read(), startedAt);
    }

    /** 표준 측정 표(조회·쓰기 공통 열). */
    void standardTable(String heading) {
        report.table(heading, "시나리오", "오퍼레이션", "회수(워밍업+측정)", "p50 ms", "p95 ms", "최대 ms", "평균 ms", "응답 B",
                "판정", "시작 · load 1분 전→후", "확인한 응답");
    }

    void record(String scenario, Sample sample, String verdict, String checks) {
        Latency latency = sample.latency();
        report.row(scenario, sample.operation(), sample.warmup() + "+" + latency.runs(), PerformanceReport.ms(latency.p50()),
                PerformanceReport.ms(latency.p95()), PerformanceReport.ms(latency.max()),
                PerformanceReport.ms(latency.mean()), PerformanceReport.number(sample.last().body().length), verdict,
                load(sample), checks);
    }

    /** 측정 시작 시각과 1분 load(대기했으면 처음 값·대기 시간, 기준을 넘으면 표시). */
    static String load(Sample sample) {
        LoadAverage.Wait wait = sample.loadBefore();
        String text = String.format(java.util.Locale.ROOT, "%s · %.2f→%.2f", sample.startedAt(), wait.after().one(),
                sample.loadAfter().one());
        if (wait.waitedSeconds() > 0) {
            text += String.format(java.util.Locale.ROOT, " (대기 %ds, 처음 %.2f)", wait.waitedSeconds(), wait.before().one());
        }
        if (wait.stillHigh() || sample.loadAfter().one() > LoadAverage.QUIET) {
            text += " [load>" + (int) LoadAverage.QUIET + "]";
        }
        return text;
    }

    /**
     * 측정 한 묶음의 결과.
     *
     * @param last 마지막 응답(내용 확인용 — 모든 응답의 상태는 이미 확인했다)
     */
    record Sample(String operation, int warmup, Latency latency, HttpBrowser.Response last, LoadAverage.Wait loadBefore,
            LoadAverage loadAfter, String startedAt) {
    }
}
