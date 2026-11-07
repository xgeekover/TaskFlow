package com.taskflow.performance;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.DocumentContext;
import com.taskflow.notification.application.DueReminderService;
import com.taskflow.notification.application.DueReminderService.DueReminderRun;
import com.taskflow.performance.DashboardOracle.Counts;
import com.taskflow.performance.DashboardOracle.TaskRow;
import com.taskflow.performance.QueryPlans.Plan;
import com.taskflow.performance.QueryPlans.PlanRow;
import com.taskflow.performance.RepresentativeSeedDatabase.TableSnapshot;
import com.taskflow.shared.infrastructure.persistence.JdbcValues;
import com.taskflow.support.SqlStatementCounter;
import com.taskflow.support.api.DashboardApi;
import com.taskflow.support.api.TaskApi;
import com.taskflow.task.application.TaskSettings;
import com.taskflow.task.domain.TaskPolicies;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * NFR-121 ~ NFR-123 — <b>대표 규모 시드</b>({@code database/seed/representative-seed.sql}) 위의 조회 성능 (P7-T03 1·2단계, 테스트 전략 §12,
 * D-081·D-084·D-087).
 *
 * <p><b>준비</b>: 같은 Testcontainers 컨테이너에 새 DB {@value RepresentativeSeedDatabase#MEASUREMENT} → Flyway → 시드(소요 시간 기록) —
 * 앱 컨텍스트가 뜨기 전에({@code @DynamicPropertySource}) 끝내고 앱은 그 DB 를 쓴다. 다른 성능 클래스의 컨텍스트·DB 와 섞이지 않는다
 * (DB 이름·시계가 달라 컨텍스트가 따로다 — E-7 의 예외, 이유: 시드 DB 와 시드 기준 시각). 앱 시계는 시드의 "지금"
 * ({@value RepresentativeSeedDatabase#SEED_NOW_TEXT})에서 흐른다 — 실행 날짜와 무관하게 같은 분포·같은 응답.
 *
 * <p><b>측정 사용자 배치</b>(§12): M = {@code seed-user-001}(W01·W02 의 MEMBER + 개인 — 프로젝트 12개, Task 4,878 접근, 소음 15,122 —
 * 같은 워크스페이스의 비구성원 프로젝트 포함), B = {@code seed-user-002}(활성 2,000 프로젝트 P102 의 MEMBER — M 에게는 소음).
 *
 * <p><b>판정</b>(실제 HTTP · 워밍업 {@value #WARMUP} 뒤 순차 {@value #RUNS}회 · p95 — §12 기준표): NFR-122 &lt; 500 ms — {@code listTasks}
 * (대표 400 · 활성 2,500, size 20·100, 필터+정렬, 제목 검색 Q3b 흔한 말·없는 말), {@code getTask}(서로 다른 Task 220개를 돌아가며),
 * {@code listProjects}, {@code listNotifications}(전체·미읽음), <b>대시보드 4 오퍼레이션</b>(2단계 — {@code getDashboardOverview} 범위 없음·
 * {@code workspaceId}, {@code listMyTasks} 기본·{@code dueSoon}·범주 없음·정렬 변형·size 20·100, {@code listOverdueTasks} 기본·size 100·
 * "내 담당만", {@code getProjectDashboard} 활성 2,500·대표 400·활성 2,000). NFR-123 &lt; 1,000 ms — 활성 2,000·2,500 의 {@code getBoard}·
 * {@code getTimeline}(2,500 은 {@code truncated} · 열 {@code taskCount} = 실제 수). 응답마다 내용을 시드에서 따로 계산한 값과 맞춘다
 * (대시보드는 {@link DashboardOracle} — 원시 행을 Java 로 센 기대값, 앱의 SQL 을 다시 쓰지 않는다).
 *
 * <p><b>기록</b>: 실행 계획(앱이 보낸 SQL 의 ANALYZE — {@link QueryPlans}; 대시보드 SQL 은 {@code tasks} 전체 훑기·전역 인덱스 범위·고정한
 * 인덱스의 실제 사용을 본다), 수정안 비교(이미 고정한 문장은 "힌트를 뺀 변형 = 고정 전" 과, 고정하지 않은 문장은 "힌트를 넣은 후보" 와 —
 * 앱 코드는 그대로, V10 후보 인덱스는 결정성 확인용 DB 에서만), 순환 판정 문턱 32 의 대표 규모 재확인(D-072 — 권고만), 마감 작업 1회 실행
 * 시간·문장 수(P6-S-02 수정 뒤 — 1단계 기준선과 나란히, 새 알림 수는 따로 센 기대값과), 시드 결정성(두 번째 DB 에 다시 적재 → 표 34개의 행
 * 수·검사합 비교), 접근 프로젝트 수 축(P7-S-04 — 워크스페이스 OWNER 가 1,000·5,000·10,000 프로젝트에 접근, 판정 아님 —
 * {@link AccessAxisFixture}, 측정 DB 에 시드 뒤 더하므로 마지막).
 */
@Tag("performance")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class RepresentativeScalePerformanceTest extends PerformanceTestBase {

    static final double NFR_122_P95_MS = 500;
    static final double NFR_123_P95_MS = 1_000;

    private static final int WARMUP = 20;
    private static final int RUNS = 200;
    private static final int CYCLE_WARMUP = 3;
    private static final int CYCLE_RUNS = 20;
    /** 제목 검색(Q3b) — 흔한 말(대표 제목 8종 중 하나)과 어디에도 없는 말(일치 없음 — 활성 Task 전부를 훑는다). */
    private static final String SEARCH_COMMON = "회의";
    private static final String SEARCH_RARE = "없는검색어";
    private static final String Q_COMMON = "q=" + URLEncoder.encode(SEARCH_COMMON, StandardCharsets.UTF_8);
    private static final String Q_RARE = "q=" + URLEncoder.encode(SEARCH_RARE, StandardCharsets.UTF_8);
    private static final String MEASURER = "seed-user-001@example.com";
    private static final String BIG_MEASURER = "seed-user-002@example.com";

    /** SCR-05 "내 업무" 의 기본 요청 — 끝나지 않은 범주(계약 {@code listMyTasks}, D-082). */
    private static final String OPEN_FILTER = "statusCategory=NOT_STARTED&statusCategory=IN_PROGRESS";
    /** 계약 {@code TaskCounts} 의 수 필드 — overview 의 "myTasks ≤ allTasks"(D-081 한 시점) 확인. */
    private static final List<String> COUNT_FIELDS = List.of("total", "notStarted", "inProgress", "done", "cancelled",
            "overdue", "dueSoon");
    /** 프로젝트 묶음 범위 집계·지연 목록의 고정(D-087 — {@code JdbcTaskQueryRepository.PROJECT_SCOPE_INDEX} 와 같은 글자). */
    private static final String PROJECT_SCOPE_HINT = "FORCE INDEX (ix_tasks__project_id_archived_at_due_date)";
    /** V10 후보(D-087 보류) — 집계 판정식의 열을 모두 덮는 인덱스. 결정성 확인용 DB 에만 만든다. */
    private static final String V10_INDEX = "ix_tasks__project_id_archived_at_status_category_due_date";

    /** 마감 작업 1단계 기준선(P6-S-02 수정 전 — D-084, 작업자 실행 B `cb8e7d1`). */
    private static final int BASELINE_CHUNKS = 3;
    private static final int BASELINE_CANDIDATES = 1_241;
    private static final int BASELINE_CREATED = 928;
    private static final int BASELINE_STATEMENTS = 9;
    private static final int BASELINE_CANDIDATE_STATEMENTS = 3;

    /** 접근 프로젝트 수 축(P7-S-04) — 피해자 V 의 접근 프로젝트 총수. */
    private static final int[] AXIS_TARGETS = {1_000, 5_000, 10_000};
    /** 축은 기록(판정 아님)이라 회수를 줄인다 — 10,000 개에서 요청 하나가 수백 ms 라 §12 의 200회는 축 하나에 수 분이 든다. */
    private static final int AXIS_WARMUP = 10;
    private static final int AXIS_RUNS = 100;
    /** 피해자 — W01 의 OWNER(암묵 MANAGER — 워크스페이스의 모든 프로젝트가 범위). */
    private static final String AXIS_VICTIM = "seed-user-003@example.com";
    /** 내부자 — W01 의 MEMBER(프로젝트를 만든다). */
    private static final String AXIS_INSIDER = "seed-user-006@example.com";

    @DynamicPropertySource
    static void representativeDatabase(DynamicPropertyRegistry registry) {
        RepresentativeSeedDatabase database = RepresentativeSeedDatabase.measurement();
        registry.add("spring.datasource.url", database::applicationUrl);
    }

    /** 시드 기준 시각에서 흐르는 시계 — 앱의 모든 "지금"·"오늘"(사용자 시간대)·UUIDv7 시각이 이것을 쓴다. */
    @TestConfiguration(proxyBeanMethods = false)
    static class SeedClockConfiguration {

        @Bean
        @Primary
        Clock representativeSeedClock() {
            return RepresentativeSeedDatabase.seedClock();
        }
    }

    @Autowired
    DueReminderService dueReminders;

    @Autowired
    TaskSettings taskSettings;

    private RepresentativeSeedDatabase database;
    private QueryPlans plans;
    private PerformanceReport explain;
    private DashboardOracle oracle;
    private final List<String> planSummary = new ArrayList<>();
    /** 수정안 비교에서 잡은 문장(앱이 보낸 그대로) — V10 후보 비교의 재료(이름 → SQL). */
    private final Map<String, String> fixStatements = new LinkedHashMap<>();

    private int dueSoonDays;
    private UUID measurer;
    private UUID bigMeasurer;
    private Set<UUID> accessible;
    private UUID p101;
    private UUID p102;
    private UUID p103;
    private UUID w01;
    private HttpBrowser m;
    private HttpBrowser b;

    @BeforeAll
    void lookUpTheSeed() {
        database = RepresentativeSeedDatabase.measurement();
        plans = new QueryPlans(database.name);
        oracle = new DashboardOracle(jdbcTemplate);
        dueSoonDays = taskSettings.dueSoonDays();
        report = new PerformanceReport(getClass().getSimpleName(), "대표 규모 성능 — NFR-121·122·123 (P7-T03 1·2단계)");
        explain = new PerformanceReport(getClass().getSimpleName() + "-plans",
                "대표 규모 — 측정한 요청이 보낸 SQL 의 실행 계획 (P7-T03 1·2단계)");
        report.environment(PerformanceEnvironment.describe(jdbcTemplate));
        explain.environment(List.of("시각: " + PerformanceEnvironment.now(), "DB: " + database.name
                + " (시드 기준 " + RepresentativeSeedDatabase.SEED_TODAY + ")"));

        assertThat(jdbcTemplate.queryForObject("SELECT DATABASE()", String.class)).as("앱이 시드 DB 에 붙었다")
                .isEqualTo(RepresentativeSeedDatabase.MEASUREMENT);
        assertThat(clock.instant()).as("앱 시계 = 시드 기준 시각에서 흐른다")
                .isBetween(RepresentativeSeedDatabase.SEED_NOW, RepresentativeSeedDatabase.SEED_NOW.plus(Duration.ofHours(6)));
        assertThat(today()).isEqualTo(RepresentativeSeedDatabase.SEED_TODAY);

        report.seed(String.format(Locale.ROOT, "DB %s — 같은 Testcontainers 컨테이너의 새 데이터베이스, 기준 날짜 @seed_today = %s"
                        + " (앱 시계 %s 에서 흐름)", database.name, RepresentativeSeedDatabase.SEED_TODAY,
                RepresentativeSeedDatabase.SEED_NOW_TEXT));
        report.seed(String.format(Locale.ROOT, "적재 시간: Flyway %d개 %.1f s → 시드(%s) %.1f s — 합 %.1f s",
                database.migrations, seconds(database.migration), RepresentativeSeedDatabase.seedFile().getFileName(),
                seconds(database.seed), seconds(database.migration.plus(database.seed))));
        report.seed("행 수: " + database.snapshot.entrySet().stream().filter(entry -> entry.getValue().rows() > 0)
                .map(entry -> entry.getKey() + " " + PerformanceReport.number(entry.getValue().rows()))
                .collect(Collectors.joining(" · ")));

        measurer = uuid("SELECT id FROM users WHERE email = ?", MEASURER);
        bigMeasurer = uuid("SELECT id FROM users WHERE email = ?", BIG_MEASURER);
        accessible = new LinkedHashSet<>(jdbcTemplate.queryForList(
                "SELECT project_id FROM project_members WHERE user_id = ? ORDER BY project_id", UUID.class, measurer));
        p101 = project("시드 P101 %");
        p102 = project("시드 P102 %");
        p103 = project("시드 P103 %");
        w01 = uuid("SELECT workspace_id FROM projects WHERE id = ?", p101);
        long mine = count("SELECT COUNT(*) FROM tasks WHERE project_id IN (" + placeholders(accessible) + ")",
                accessible.toArray());
        long noise = count("SELECT COUNT(*) FROM tasks") - mine;
        report.seed(String.format(Locale.ROOT, "측정 사용자 배치: M 프로젝트 %d개 · Task %,d (활성 %,d, M 담당 활성 %,d) · 소음 %,d"
                        + " · M 알림 %,d (미읽음 %,d) · 마감 작업 후보(UTC [오늘−8, 오늘+4], 담당자 있음) %,d",
                accessible.size(), mine, activeTasks(accessible), count("SELECT COUNT(*) FROM tasks WHERE assignee_id = ?"
                        + " AND archived_at IS NULL", measurer), noise,
                count("SELECT COUNT(*) FROM notifications WHERE recipient_id = ?", measurer),
                count("SELECT COUNT(*) FROM notifications WHERE recipient_id = ? AND read_at IS NULL", measurer),
                count("""
                        SELECT COUNT(*) FROM tasks t JOIN projects p ON p.id = t.project_id
                         WHERE t.archived_at IS NULL AND t.status_category IN ('NOT_STARTED', 'IN_PROGRESS')
                           AND t.assignee_id IS NOT NULL AND p.archived_at IS NULL AND t.due_date BETWEEN ? AND ?
                        """, RepresentativeSeedDatabase.SEED_TODAY.minusDays(8),
                        RepresentativeSeedDatabase.SEED_TODAY.plusDays(4))));
        report.seed("임박 창 dueSoonDays = " + dueSoonDays + " (taskflow.task.due-soon-days — 대시보드·마감 알림이 같은 값, ADR-012 §8 #4)");
        assertThat(accessible).as("§12 — 측정 사용자 프로젝트 약 12개").hasSize(12);
        assertThat(accessible).contains(p101, p103).doesNotContain(p102);
        assertThat(count("SELECT COUNT(*) FROM project_members WHERE project_id = ? AND user_id = ? AND role = 'MEMBER'", p102,
                bigMeasurer)).as("B 는 활성 2,000 프로젝트의 MEMBER").isEqualTo(1);

        m = HttpBrowser.loggedIn(port, MEASURER, RepresentativeSeedDatabase.PASSWORD);
        b = HttpBrowser.loggedIn(port, BIG_MEASURER, RepresentativeSeedDatabase.PASSWORD);
    }

    @AfterAll
    void writeReports() {
        if (report != null) {
            planSummary.forEach(report::note);
            report.write();
        }
        if (explain != null) {
            explain.write();
        }
    }

    // ── 판정 — NFR-122 ──────────────────────────────────────────────────────────────

    @Test
    @Order(1)
    void nfr122ListDetailProjectAndNotificationReadsStayUnder500msAtP95() {
        standardTable("판정 — NFR-122: 측정 사용자의 목록·상세·프로젝트·알림 (p95 < 500 ms)");
        String tasks = TaskApi.tasksPath(p103.toString());
        long active = activeTasks(Set.of(p103));
        List<Sample> samples = new ArrayList<>();

        Sample size20 = measure("listTasks size=20", WARMUP, RUNS, 200, i -> m.get(tasks + "?size=20"));
        record("대표 400 (P103)", size20, verdict(size20, NFR_122_P95_MS), checkPage(size20.last(), active, 20)
                + "; " + checkCreatedAtDescending(size20.last()));
        samples.add(size20);
        Sample size100 = measure("listTasks size=100", WARMUP, RUNS, 200, i -> m.get(tasks + "?size=100"));
        record("대표 400 (P103)", size100, verdict(size100, NFR_122_P95_MS), checkPage(size100.last(), active, 100));
        samples.add(size100);
        String filter = "?statusCategory=NOT_STARTED&statusCategory=IN_PROGRESS&assigneeId=" + measurer
                + "&sort=dueDate,asc&size=100";
        long filtered = count("SELECT COUNT(*) FROM tasks WHERE project_id = ? AND archived_at IS NULL"
                + " AND status_category IN ('NOT_STARTED', 'IN_PROGRESS') AND assignee_id = ?", p103, measurer);
        Sample filterSort = measure("listTasks 상태 분류 2 + 담당자 + sort=dueDate,asc size=100", WARMUP, RUNS, 200,
                i -> m.get(tasks + filter));
        record("대표 400 (P103)", filterSort, verdict(filterSort, NFR_122_P95_MS),
                checkPage(filterSort.last(), filtered, 100) + "; " + checkDueDateAscending(filterSort.last()));
        samples.add(filterSort);
        Sample search = measure("listTasks q=" + SEARCH_COMMON + " size=20 (Q3b)", WARMUP, RUNS, 200,
                i -> m.get(tasks + "?" + Q_COMMON + "&size=20"));
        record("대표 400 (P103)", search, verdict(search, NFR_122_P95_MS),
                checkPage(search.last(), titleMatches(p103, SEARCH_COMMON), 20) + "; " + checkTitles(search.last()));
        samples.add(search);

        List<UUID> details = detailTargets(WARMUP + RUNS);
        Map<UUID, Integer> fieldValues = fieldValueCounts(details);
        Sample detail = measure("getTask (서로 다른 Task " + details.size() + "개를 차례로)", WARMUP, RUNS, 200,
                i -> m.get(TaskApi.taskPath(details.get(i).toString())));
        record("M 접근 Task", detail, verdict(detail, NFR_122_P95_MS), checkDetail(detail.last(), details.getLast(),
                fieldValues.getOrDefault(details.getLast(), 0)));
        samples.add(detail);

        Sample projects = measure("listProjects", WARMUP, RUNS, 200, i -> m.get("/api/v1/projects"));
        record("M 프로젝트 12", projects, verdict(projects, NFR_122_P95_MS), checkProjects(projects.last()));
        samples.add(projects);

        long notifications = count("SELECT COUNT(*) FROM notifications WHERE recipient_id = ? AND project_id IN ("
                + placeholders(accessible) + ")", prepend(measurer, accessible));
        long unread = count("SELECT COUNT(*) FROM notifications WHERE recipient_id = ? AND read_at IS NULL"
                + " AND project_id IN (" + placeholders(accessible) + ")", prepend(measurer, accessible));
        Sample all = measure("listNotifications", WARMUP, RUNS, 200, i -> m.get("/api/v1/notifications"));
        record("M 알림", all, verdict(all, NFR_122_P95_MS), checkNotifications(all.last(), notifications));
        samples.add(all);
        Sample unreadOnly = measure("listNotifications unreadOnly=true", WARMUP, RUNS, 200,
                i -> m.get("/api/v1/notifications?unreadOnly=true"));
        record("M 알림", unreadOnly, verdict(unreadOnly, NFR_122_P95_MS), checkNotifications(unreadOnly.last(), unread));
        samples.add(unreadOnly);

        assertAllUnder(samples, NFR_122_P95_MS, "NFR-122");
    }

    @Test
    @Order(2)
    void nfr122ListTasksOfThe2500ActiveTaskProjectStaysUnder500msAtP95() {
        standardTable("판정 — NFR-122: 활성 2,500 프로젝트(P101)의 listTasks (p95 < 500 ms — §12 마지막 줄)");
        String tasks = TaskApi.tasksPath(p101.toString());
        long active = activeTasks(Set.of(p101));
        List<Sample> samples = new ArrayList<>();
        Sample size20 = measure("listTasks size=20", WARMUP, RUNS, 200, i -> m.get(tasks + "?size=20"));
        record("활성 2,500 (P101)", size20, verdict(size20, NFR_122_P95_MS), checkPage(size20.last(), active, 20)
                + "; " + checkCreatedAtDescending(size20.last()));
        samples.add(size20);
        Sample size100 = measure("listTasks size=100", WARMUP, RUNS, 200, i -> m.get(tasks + "?size=100"));
        record("활성 2,500 (P101)", size100, verdict(size100, NFR_122_P95_MS), checkPage(size100.last(), active, 100));
        samples.add(size100);
        String filter = "?statusCategory=NOT_STARTED&statusCategory=IN_PROGRESS&priority=HIGH&priority=URGENT"
                + "&sort=priority,desc&sort=dueDate,asc&size=100";
        long filtered = count("SELECT COUNT(*) FROM tasks WHERE project_id = ? AND archived_at IS NULL"
                + " AND status_category IN ('NOT_STARTED', 'IN_PROGRESS') AND priority IN ('HIGH', 'URGENT')", p101);
        Sample filterSort = measure("listTasks 상태 분류 2 + 우선순위 2 + sort=priority,desc&dueDate,asc size=100", WARMUP,
                RUNS, 200, i -> m.get(tasks + filter));
        record("활성 2,500 (P101)", filterSort, verdict(filterSort, NFR_122_P95_MS),
                checkPage(filterSort.last(), filtered, 100));
        samples.add(filterSort);
        Sample search = measure("listTasks q=" + SEARCH_COMMON + " size=20 (Q3b)", WARMUP, RUNS, 200,
                i -> m.get(tasks + "?" + Q_COMMON + "&size=20"));
        record("활성 2,500 (P101)", search, verdict(search, NFR_122_P95_MS),
                checkPage(search.last(), titleMatches(p101, SEARCH_COMMON), 20) + "; " + checkTitles(search.last()));
        samples.add(search);
        Sample rare = measure("listTasks q=" + SEARCH_RARE + " size=20 (Q3b — 일치 없음: 활성 전부를 훑는다)", WARMUP, RUNS, 200,
                i -> m.get(tasks + "?" + Q_RARE + "&size=20"));
        record("활성 2,500 (P101)", rare, verdict(rare, NFR_122_P95_MS), checkPage(rare.last(), 0, 20));
        samples.add(rare);
        assertAllUnder(samples, NFR_122_P95_MS, "NFR-122 (활성 2,500)");
    }

    // ── 판정 — NFR-123 ──────────────────────────────────────────────────────────────

    @Test
    @Order(3)
    void nfr123BoardsAndTimelinesOfThe2000And2500ActiveTaskProjectsStayUnderOneSecondAtP95() {
        standardTable("판정 — NFR-123: 활성 2,000(P102 — B)·2,500(P101 — M) 의 보드·타임라인 (p95 < 1,000 ms)");
        List<Sample> samples = new ArrayList<>();
        Sample board2000 = measure("getBoard", WARMUP, RUNS, 200, i -> b.get(TaskApi.boardPath(p102.toString())));
        record("활성 2,000 (P102)", board2000, verdict(board2000, NFR_123_P95_MS), checkBoard(board2000.last(), p102));
        samples.add(board2000);
        Sample timeline2000 = measure("getTimeline", WARMUP, RUNS, 200, i -> b.get(TaskApi.timelinePath(p102.toString())));
        record("활성 2,000 (P102)", timeline2000, verdict(timeline2000, NFR_123_P95_MS),
                checkTimeline(timeline2000.last(), p102));
        samples.add(timeline2000);
        Sample board2500 = measure("getBoard (Q13 기본 정렬)", WARMUP, RUNS, 200, i -> m.get(TaskApi.boardPath(p101.toString())));
        record("활성 2,500 (P101)", board2500, verdict(board2500, NFR_123_P95_MS), checkBoard(board2500.last(), p101));
        samples.add(board2500);
        Sample timeline2500 = measure("getTimeline", WARMUP, RUNS, 200, i -> m.get(TaskApi.timelinePath(p101.toString())));
        record("활성 2,500 (P101)", timeline2500, verdict(timeline2500, NFR_123_P95_MS),
                checkTimeline(timeline2500.last(), p101));
        samples.add(timeline2500);
        assertAllUnder(samples, NFR_123_P95_MS, "NFR-123");
    }

    // ── 판정 — NFR-122 대시보드 (2단계) ────────────────────────────────────────────────

    /**
     * 대시보드 요약·내 업무·지연 업무 — M 의 범위(프로젝트 12 · Task 4,878, 같은 워크스페이스의 비구성원 프로젝트가 소음). 응답마다 기대값
     * ({@link DashboardOracle} — 원시 행을 Java 로 센 것)과 맞추고, 끝에 목록 총수 = 요약의 지연·임박 수(같은 판정식 — D-083·D-087)를 본다.
     */
    @Test
    @Order(4)
    void nfr122DashboardSummaryAndTaskListsStayUnder500msAtP95() {
        standardTable("판정 — NFR-122: 대시보드 요약·내 업무·지연 업무 (M — 범위 12 프로젝트, p95 < 500 ms)");
        LocalDate today = RepresentativeSeedDatabase.SEED_TODAY;
        Set<UUID> scope = oracle.scope(measurer);
        assertThat(scope).as("기대값의 범위 = M 의 접근 가능·보관되지 않은 프로젝트 12").containsExactlyInAnyOrderElementsOf(accessible);
        List<TaskRow> rows = oracle.activeTasks(scope);
        List<TaskRow> mine = rows.stream().filter(row -> measurer.equals(row.assigneeId())).toList();
        Counts all = Counts.of(rows, today, dueSoonDays);
        Counts my = Counts.of(mine, today, dueSoonDays);
        Set<UUID> w01Scope = oracle.inWorkspace(scope, w01);
        List<TaskRow> w01Rows = rows.stream().filter(row -> w01.equals(row.workspaceId())).toList();
        List<Sample> samples = new ArrayList<>();
        String scenario = "M 범위 12 (Task 활성 " + PerformanceReport.number(rows.size()) + " · 담당 "
                + PerformanceReport.number(mine.size()) + ")";

        Sample overview = measure("getDashboardOverview", WARMUP, RUNS, 200, i -> m.get(DashboardApi.OVERVIEW));
        record(scenario, overview, verdict(overview, NFR_122_P95_MS), checkOverview(overview.last(), null, scope, all, my));
        samples.add(overview);
        Sample narrowed = measure("getDashboardOverview workspaceId=W01", WARMUP, RUNS, 200,
                i -> m.get(DashboardApi.OVERVIEW + "?workspaceId=" + w01));
        record("M — W01 로 좁힘 (" + w01Scope.size() + " 프로젝트)", narrowed, verdict(narrowed, NFR_122_P95_MS),
                checkOverview(narrowed.last(), w01, w01Scope, Counts.of(w01Rows, today, dueSoonDays),
                        Counts.of(w01Rows.stream().filter(row -> measurer.equals(row.assigneeId())).toList(), today,
                                dueSoonDays)));
        samples.add(narrowed);

        List<ListVariant> myTaskVariants = List.of(
                new ListVariant("listMyTasks 기본 (SCR-05 — 진행 전·중) size=20", "?" + OPEN_FILTER, TaskRow::open,
                        DashboardOracle.myTasksDefault(), 20),
                new ListVariant("listMyTasks 기본 size=100", "?" + OPEN_FILTER + "&size=100", TaskRow::open,
                        DashboardOracle.myTasksDefault(), 100),
                new ListVariant("listMyTasks dueSoon=true (SCR-04 마감 임박) size=20", "?dueSoon=true",
                        row -> row.dueSoon(today, dueSoonDays), DashboardOracle.myTasksDefault(), 20),
                new ListVariant("listMyTasks 범주 필터 없음 (완료·취소 포함) size=20", "", row -> true,
                        DashboardOracle.myTasksDefault(), 20),
                new ListVariant("listMyTasks 범주 필터 없음 size=100", "?size=100", row -> true,
                        DashboardOracle.myTasksDefault(), 100),
                new ListVariant("listMyTasks 진행 전·중 + sort=dueDate,desc size=20", "?" + OPEN_FILTER + "&sort=dueDate,desc",
                        TaskRow::open, DashboardOracle.dueDateDescending(), 20),
                new ListVariant("listMyTasks sort=priority,desc&sort=updatedAt,desc size=100",
                        "?sort=priority,desc&sort=updatedAt,desc&size=100", row -> true,
                        DashboardOracle.priorityThenUpdatedDescending(), 100));
        Map<String, Sample> lists = new LinkedHashMap<>();
        for (ListVariant variant : myTaskVariants) {
            Sample sample = measure(variant.operation(), WARMUP, RUNS, 200, i -> m.get(DashboardApi.MY_TASKS + variant.query()));
            record(scenario, sample, verdict(sample, NFR_122_P95_MS), DashboardOracle.assertFirstPage(sample.last().json(), mine,
                    variant.filter(), variant.order(), variant.size(), today, dueSoonDays) + "; 항목 담당자 = M");
            assertThat(sample.last().json().<List<String>>read("$.items[*].assigneeId")).as("내 업무 — 담당자 = 나")
                    .allMatch(measurer.toString()::equals);
            lists.put(variant.operation(), sample);
            samples.add(sample);
        }

        List<ListVariant> overdueVariants = List.of(
                new ListVariant("listOverdueTasks 기본 size=20", "", row -> row.overdue(today), DashboardOracle.overdueDefault(),
                        20),
                new ListVariant("listOverdueTasks size=100", "?size=100", row -> row.overdue(today),
                        DashboardOracle.overdueDefault(), 100),
                new ListVariant("listOverdueTasks assigneeId=M (내 담당만)", "?assigneeId=" + measurer,
                        row -> row.overdue(today) && measurer.equals(row.assigneeId()), DashboardOracle.overdueDefault(), 20));
        for (ListVariant variant : overdueVariants) {
            Sample sample = measure(variant.operation(), WARMUP, RUNS, 200, i -> m.get(DashboardApi.OVERDUE + variant.query()));
            record(scenario, sample, verdict(sample, NFR_122_P95_MS), DashboardOracle.assertFirstPage(sample.last().json(), rows,
                    variant.filter(), variant.order(), variant.size(), today, dueSoonDays));
            lists.put(variant.operation(), sample);
            samples.add(sample);
        }

        DocumentContext summary = overview.last().json();
        SoftAssertions.assertSoftly(soft -> {
            soft.assertThat(total(lists.get("listOverdueTasks 기본 size=20"))).as("지연 목록 총수 = overview.allTasks.overdue")
                    .isEqualTo(summary.read("$.allTasks.overdue", Integer.class).longValue());
            soft.assertThat(total(lists.get("listOverdueTasks assigneeId=M (내 담당만)"))).as("내 담당 지연 총수 = myTasks.overdue")
                    .isEqualTo(summary.read("$.myTasks.overdue", Integer.class).longValue());
            soft.assertThat(total(lists.get("listMyTasks dueSoon=true (SCR-04 마감 임박) size=20")))
                    .as("마감 임박 목록 총수 = myTasks.dueSoon").isEqualTo(summary.read("$.myTasks.dueSoon", Integer.class).longValue());
            soft.assertThat(total(lists.get("listMyTasks 범주 필터 없음 (완료·취소 포함) size=20"))).as("내 업무 총수 = myTasks.total")
                    .isEqualTo(summary.read("$.myTasks.total", Integer.class).longValue());
            soft.assertThat(total(lists.get("listMyTasks 기본 (SCR-05 — 진행 전·중) size=20")))
                    .as("내 업무 기본 총수 = myTasks.notStarted + inProgress").isEqualTo(
                            summary.read("$.myTasks.notStarted", Integer.class).longValue()
                                    + summary.read("$.myTasks.inProgress", Integer.class));
        });
        planSummary.add(String.format(Locale.ROOT, "대시보드 교차 확인(M): 지연 목록 총수 %,d = allTasks.overdue · 내 담당 지연 %,d ="
                        + " myTasks.overdue · 마감 임박 %,d = myTasks.dueSoon · 내 업무 %,d = myTasks.total (같은 판정식 — D-083·D-087)",
                total(lists.get("listOverdueTasks 기본 size=20")), total(lists.get("listOverdueTasks assigneeId=M (내 담당만)")),
                total(lists.get("listMyTasks dueSoon=true (SCR-04 마감 임박) size=20")),
                total(lists.get("listMyTasks 범주 필터 없음 (완료·취소 포함) size=20"))));
        assertAllUnder(samples, NFR_122_P95_MS, "NFR-122 (대시보드)");
    }

    /** 프로젝트 대시보드 — 활성 2,500(P101)·대표 400(P103)은 M, 활성 2,000(P102)은 B. 응답 전체를 기대값과 맞춘다(Σ 일관성 포함). */
    @Test
    @Order(5)
    void nfr122ProjectDashboardsStayUnder500msAtP95() {
        standardTable("판정 — NFR-122: getProjectDashboard — 활성 2,500(P101)·대표 400(P103) (M) · 활성 2,000(P102 — B)"
                + " (p95 < 500 ms)");
        LocalDate today = RepresentativeSeedDatabase.SEED_TODAY;
        List<Sample> samples = new ArrayList<>();
        Sample big = measure("getProjectDashboard", WARMUP, RUNS, 200,
                i -> m.get(DashboardApi.projectDashboardPath(p101.toString())));
        record("활성 2,500 (P101 — M)", big, verdict(big, NFR_122_P95_MS),
                oracle.assertProjectDashboard(big.last().json(), p101, today, dueSoonDays));
        samples.add(big);
        Sample typical = measure("getProjectDashboard", WARMUP, RUNS, 200,
                i -> m.get(DashboardApi.projectDashboardPath(p103.toString())));
        record("대표 400 (P103 — M)", typical, verdict(typical, NFR_122_P95_MS),
                oracle.assertProjectDashboard(typical.last().json(), p103, today, dueSoonDays));
        samples.add(typical);
        Sample other = measure("getProjectDashboard", WARMUP, RUNS, 200,
                i -> b.get(DashboardApi.projectDashboardPath(p102.toString())));
        record("활성 2,000 (P102 — B)", other, verdict(other, NFR_122_P95_MS),
                oracle.assertProjectDashboard(other.last().json(), p102, today, dueSoonDays));
        samples.add(other);
        assertAllUnder(samples, NFR_122_P95_MS, "NFR-122 (프로젝트 대시보드)");
    }

    // ── 기록 — 실행 계획 ────────────────────────────────────────────────────────────

    /**
     * 측정한 요청이 보낸 SELECT 의 계획. 대시보드 요청(2단계)은 기록에 더해 <b>회귀 가드</b>로 본다: {@code tasks} 전체 훑기({@code type=ALL})가
     * 없고, 앱이 고정한 인덱스(D-087 — {@code FORCE INDEX})를 계획이 실제로 쓴다. 전역 인덱스 범위(모든 테넌트의 같은 상태·날짜)와 1,000행
     * 넘는 인덱스 전체 훑기는 기록한다(고정하지 않은 문장 — 통계에 따라 바뀔 수 있다).
     */
    @Test
    @Order(6)
    void recordsTheQueryPlansOfTheMeasuredRequests() {
        planTable("기록 — 실행 계획 (1단계 요청): 측정한 요청이 보낸 SELECT 의 tasks 접근 (ANALYZE — 예상 rows→실제 r_rows, 상세는 "
                + explainFileName() + ")");
        String t103 = TaskApi.tasksPath(p103.toString());
        String t101 = TaskApi.tasksPath(p101.toString());
        explainRequest("listTasks P103 size=20 (Q12 기본 정렬)", m, t103 + "?size=20");
        explainRequest("listTasks P103 q=" + SEARCH_COMMON + " (Q3b)", m, t103 + "?" + Q_COMMON + "&size=20");
        explainRequest("listTasks P101 size=20 (Q12)", m, t101 + "?size=20");
        explainRequest("listTasks P101 상태 분류 + 우선순위 + sort=priority,desc&dueDate,asc", m,
                t101 + "?statusCategory=NOT_STARTED&statusCategory=IN_PROGRESS&priority=HIGH&priority=URGENT"
                        + "&sort=priority,desc&sort=dueDate,asc&size=100");
        explainRequest("listTasks P101 q=" + SEARCH_COMMON + " (Q3b)", m, t101 + "?" + Q_COMMON + "&size=20");
        explainRequest("listTasks P101 q=" + SEARCH_RARE + " (Q3b 일치 없음)", m, t101 + "?" + Q_RARE + "&size=20");
        explainRequest("getBoard P101 (Q13 기본 정렬)", m, TaskApi.boardPath(p101.toString()));
        explainRequest("getTimeline P101", m, TaskApi.timelinePath(p101.toString()));
        explainRequest("getTask", m, TaskApi.taskPath(detailTargets(1).getFirst().toString()));
        explainRequest("listProjects", m, "/api/v1/projects");
        explainRequest("listNotifications", m, "/api/v1/notifications");
        explainRequest("listNotifications unreadOnly=true", m, "/api/v1/notifications?unreadOnly=true");

        planTable("기록 — 실행 계획 (2단계 — 대시보드): 요청이 보낸 SELECT 의 tasks 접근 · 전체 훑기 · 전역 인덱스 범위 · 고정한 인덱스의 실제"
                + " 사용 (ANALYZE, 상세는 " + explainFileName() + ")");
        List<RequestPlan> dashboard = new ArrayList<>();
        dashboard.add(explainRequest("getDashboardOverview", m, DashboardApi.OVERVIEW));
        dashboard.add(explainRequest("getDashboardOverview workspaceId=W01", m, DashboardApi.OVERVIEW + "?workspaceId=" + w01));
        dashboard.add(explainRequest("listMyTasks 기본 (진행 전·중) size=20", m, DashboardApi.MY_TASKS + "?" + OPEN_FILTER));
        dashboard.add(explainRequest("listMyTasks dueSoon=true", m, DashboardApi.MY_TASKS + "?dueSoon=true"));
        dashboard.add(explainRequest("listMyTasks 범주 필터 없음 size=100", m, DashboardApi.MY_TASKS + "?size=100"));
        dashboard.add(explainRequest("listMyTasks 진행 전·중 + sort=dueDate,desc", m,
                DashboardApi.MY_TASKS + "?" + OPEN_FILTER + "&sort=dueDate,desc"));
        dashboard.add(explainRequest("listMyTasks sort=priority,desc&sort=updatedAt,desc size=100", m,
                DashboardApi.MY_TASKS + "?sort=priority,desc&sort=updatedAt,desc&size=100"));
        dashboard.add(explainRequest("listOverdueTasks", m, DashboardApi.OVERDUE));
        dashboard.add(explainRequest("listOverdueTasks size=100", m, DashboardApi.OVERDUE + "?size=100"));
        dashboard.add(explainRequest("listOverdueTasks assigneeId=M", m, DashboardApi.OVERDUE + "?assigneeId=" + measurer));
        dashboard.add(explainRequest("getProjectDashboard P101 (활성 2,500)", m, DashboardApi.projectDashboardPath(p101.toString())));
        dashboard.add(explainRequest("getProjectDashboard P103 (대표 400)", m, DashboardApi.projectDashboardPath(p103.toString())));

        long forcedStatements = dashboard.stream().mapToLong(plan -> plan.forced().size()).sum();
        planSummary.add(String.format(Locale.ROOT, "대시보드 SQL 계획(요청 %d · SELECT %d): tasks 전체 훑기 %d · 1,000행 넘는 전체 훑기 %d ·"
                        + " 전역 인덱스 범위 %d · 고정한 인덱스 %d 곳 중 실제로 쓰지 않은 것 %d",
                dashboard.size(), dashboard.stream().mapToInt(RequestPlan::statements).sum(),
                dashboard.stream().mapToInt(plan -> plan.fullTaskScans().size()).sum(),
                dashboard.stream().mapToInt(plan -> plan.largeScans().size()).sum(),
                dashboard.stream().mapToInt(plan -> plan.globalRanges().size()).sum(), forcedStatements,
                dashboard.stream().mapToInt(plan -> plan.forcedMismatches().size()).sum()));
        SoftAssertions.assertSoftly(soft -> dashboard.forEach(plan -> {
            soft.assertThat(plan.fullTaskScans()).as(plan.label() + " — tasks 전체 훑기(type=ALL)").isEmpty();
            soft.assertThat(plan.forcedMismatches()).as(plan.label() + " — 고정한 인덱스(FORCE INDEX, D-087)를 계획이 쓴다")
                    .isEmpty();
        }));
    }

    // ── 기록 — 수정안 비교 ──────────────────────────────────────────────────────────

    /**
     * 같은 DB·같은 값으로 문장의 변형을 잰다(앱 코드는 그대로 — 수정은 backend 카드, 새 인덱스는 결정성 확인용 DB 에서만 —
     * {@link #seedLoadIsDeterministic}). 앱이 <b>이미 고정한</b> 문장(D-087)은 힌트를 뺀 변형(= 고정 전, 옵티마이저가 통계로 고른 계획)과
     * 비교해 고정이 무엇을 막는지 남기고, <b>고정하지 않은</b> 문장은 인덱스를 고정한 후보와 비교한다(Q12 — Phase 8 후보 등).
     */
    @Test
    @Order(7)
    void recordsFixCandidatesForTheScansFoundInThePlans() {
        report.table("기록 — 수정안 비교: 고정한 문장은 \"힌트 뺀 변형(고정 전)\" ↔ \"앱 그대로(고정)\", 고정하지 않은 문장은 \"앱 그대로\" ↔ \"힌트"
                        + " 넣은 후보\" (같은 DB·같은 값, ANALYZE)", "문장 (요청)", "변형", "접근 (별칭 type/key rows→r_rows)", "filesort",
                "temporary", "ANALYZE ms (3회 중 최소)");
        String counts = statement(plans.capture(() -> m.get("/api/v1/projects").expect(200)), "AS group_key",
                "t.project_id IN");
        fixStatements.put("listProjects 집계 (countsByProject)", counts);
        compare("Project.taskCounts 집계 — listProjects (JdbcTaskQueryRepository.countsByProject — DEF-20261107-01)", counts,
                "FROM tasks t", PROJECT_SCOPE_HINT);
        String links = statement(plans.capture(() -> m.get(TaskApi.boardPath(p101.toString())).expect(200)),
                "FROM milestone_tasks mt");
        compare("Task 의 마일스톤 — getBoard P101, 응답 Task 2,000개 (milestone 의 연결 조회 — DEF-20261107-02)", links,
                "FROM milestone_tasks mt", "FORCE INDEX (PRIMARY)");
        String page = statement(plans.capture(() -> m.get(TaskApi.tasksPath(p101.toString()) + "?size=20").expect(200)),
                "ORDER BY t.created_at DESC, t.id DESC LIMIT");
        compare("리스트 page 0 기본 정렬 — listTasks P101 size=20 (Q12, JdbcTaskQueryRepository.page — Phase 8 후보)", page,
                "FROM tasks t", "FORCE INDEX (ix_tasks__project_id_archived_at_created_at)");

        String byAssignee = statement(plans.capture(() -> m.get(DashboardApi.OVERVIEW).expect(200)), "AS group_key",
                "GROUP BY t.assignee_id");
        fixStatements.put("overview 집계 (countsByAssignee)", byAssignee);
        compare("대시보드 요약 집계 — getDashboardOverview (countsByAssignee)", byAssignee, "FROM tasks t", PROJECT_SCOPE_HINT);
        List<String> overdue = plans.capture(() -> m.get(DashboardApi.OVERDUE).expect(200));
        String overdueCount = statement(overdue, "SELECT COUNT(*) FROM tasks t", "t.due_date <");
        String overdueItems = statement(overdue, "t.due_date <", "LIMIT");
        fixStatements.put("지연 목록 COUNT", overdueCount);
        fixStatements.put("지연 목록 SELECT", overdueItems);
        compare("지연 목록 개수 — listOverdueTasks (dashboardPage COUNT — D-087)", overdueCount, "FROM tasks t", PROJECT_SCOPE_HINT);
        compare("지연 목록 항목 — listOverdueTasks (dashboardPage SELECT — D-087)", overdueItems, "FROM tasks t", PROJECT_SCOPE_HINT);
        String mineOverdue = statement(plans.capture(() -> m.get(DashboardApi.OVERDUE + "?assigneeId=" + measurer).expect(200)),
                "SELECT COUNT(*) FROM tasks t", "t.assignee_id IN");
        compare("지연 목록 \"내 담당만\" 개수 — listOverdueTasks assigneeId=M (D-087 이 받아들인 대가)", mineOverdue, "FROM tasks t",
                PROJECT_SCOPE_HINT);
        String dueSoon = statement(plans.capture(() -> m.get(DashboardApi.MY_TASKS + "?dueSoon=true").expect(200)),
                "SELECT COUNT(*) FROM tasks t", "BETWEEN");
        compare("마감 임박 개수 — listMyTasks dueSoon=true (고정 안 함 — D-087)", dueSoon, "FROM tasks t", PROJECT_SCOPE_HINT);
        String openMine = statement(plans.capture(() -> m.get(DashboardApi.MY_TASKS + "?" + OPEN_FILTER).expect(200)),
                "SELECT COUNT(*) FROM tasks t", "t.status_category IN");
        compare("내 업무 기본 개수 — listMyTasks 진행 전·중 (고정 안 함 — D-087)", openMine, "FROM tasks t", PROJECT_SCOPE_HINT);
    }

    private void compare(String label, String sql, String anchor, String hint) {
        boolean fixed = sql.contains(hint);
        List<String> variants = fixed ? List.of(QueryPlans.withoutHint(sql, hint), sql)
                : List.of(sql, QueryPlans.withHint(sql, anchor, hint));
        List<String> names = fixed ? List.of("힌트 뺌 — 고정 전 (옵티마이저 선택)", "앱 그대로 — " + hint + " (고정)")
                : List.of("앱 그대로 (고정 안 함)", "+ " + hint + " (후보)");
        List<Plan> measured = new ArrayList<>();
        for (int i = 0; i < variants.size(); i++) {
            String variant = variants.get(i);
            Plan plan = plans.plan(variant);
            measured.add(plan);
            double best = IntStream.range(0, 3).mapToDouble(run -> plans.analyzedMillis(variant)).min().orElseThrow();
            report.row(label, names.get(i), access(plan), plan.filesort() ? "예" : "아니오",
                    plan.temporary() ? "예" : "아니오", String.format(Locale.ROOT, "%.2f", best));
        }
        planSummary.add("수정안 비교 — " + label + ": " + names.get(0) + " " + access(measured.get(0)).replace("<br>", "; ")
                + " ↔ " + names.get(1) + " " + access(measured.get(1)).replace("<br>", "; "));
    }

    private static String access(Plan plan) {
        return plan.rows().stream().filter(row -> !row.table().isEmpty())
                .map(row -> row.table() + " " + row.type() + "/" + (row.key().isEmpty() ? "-" : row.key()) + " " + row.rows()
                        + (row.actualRows().isEmpty() ? "" : "→" + row.actualRows()))
                .collect(Collectors.joining("<br>"));
    }

    private static String statement(List<String> statements, String... needles) {
        return statements.stream().filter(sql -> java.util.Arrays.stream(needles).allMatch(sql::contains)).findFirst()
                .orElseThrow(() -> new IllegalStateException("문장을 찾지 못했다 " + java.util.Arrays.toString(needles)
                        + " — 앱의 SQL 이 바뀌었다"));
    }

    // ── 기록 — 순환 판정 문턱 (D-072) ───────────────────────────────────────────────

    @Test
    @Order(8)
    void recordsTheCycleCheckThresholdAtRepresentativeScale() throws ReflectiveOperationException {
        int threshold = stepwiseLevels();
        report.table("기록 — 순환 판정 문턱 " + threshold + " 재확인 (D-072 — 대표 규모 그래프에서 addTaskDependency 순환 거부 422,"
                        + " 쓰기 없음)", "프로젝트", "간선 · 간선 있는 Task", "단계 수 분포 (Task 마다 후행 너비 우선 — p50 / p95 / 최대)",
                "문턱 넘는 Task", "사례", "판정 문장 (단계 + 전체)", "회수", "p50 ms", "p95 ms", "최대 ms",
                "시작 · load 1분 전→후");
        cycleCase(p101, m, "활성 2,500 (P101)", threshold);
        cycleCase(p102, b, "활성 2,000 (P102)", threshold);
    }

    // ── 기록 — 마감 작업 (P6-S-02 수정 뒤 — 1단계 기준선과 나란히) ──────────────────────

    /**
     * 마감 작업 1회 실행({@code DueReminderService.run} 직접 — 같은 시각 3번). P6-S-02 수정(D-087) 뒤에는 후보를 (카테고리, 마감일) 쌍마다
     * {@code id} 키셋으로 읽는다 — 문장 수가 쌍 수(2 × 창 13일 = 26) + 청크 경계에서 이어 읽는 수로 고정이고, 청크마다 창 전체를 다시 읽어
     * 정렬하지 않는다. 1단계(수정 전) 기준선을 같은 표에 기록값으로 둔다. 후보 수·새 알림 수는 원시 행으로 따로 센 기대값과 맞춘다(만드는 알림
     * 집합이 수정 전과 같아야 한다 — 1단계도 928).
     */
    @Test
    @Order(9)
    void recordsTheDueReminderJobAfterTheP6S02Fix() throws Exception {
        report.table("기록 — 마감 작업 1회 실행 (DueReminderService.run — P6-S-02 수정 뒤 = D-087 (카테고리, 마감일) 쌍 키셋 · 1단계 기준선(수정"
                        + " 전)과 나란히, 대표 규모)", "실행", "청크", "후보", "새 알림", "실패 청크", "SQL 문장", "후보 조회 문장", "시간 ms",
                "load 1분 전→후");
        report.row("1단계 기준선 — 첫 실행 (수정 전 · 작업자 실행 B · D-084 기록값)", BASELINE_CHUNKS,
                PerformanceReport.number(BASELINE_CANDIDATES), BASELINE_CREATED, 0, BASELINE_STATEMENTS,
                BASELINE_CANDIDATE_STATEMENTS, "64.6", "(1단계 B)");
        report.row("1단계 기준선 — 2·3번째 (수정 전 · 새 알림 0)", BASELINE_CHUNKS, PerformanceReport.number(BASELINE_CANDIDATES), 0,
                0, BASELINE_STATEMENTS, BASELINE_CANDIDATE_STATEMENTS, "41.1~42.9", "(1단계 B)");
        Instant now = clock.instant();
        DueExpectation expected = dueExpectation(now);
        List<Integer> statementCounts = new ArrayList<>();
        for (int run = 1; run <= 3; run++) {
            LoadAverage.Wait wait = LoadAverage.awaitQuiet();
            System.gc();
            long started = System.nanoTime();
            SqlStatementCounter.Measured<DueReminderRun> measured = SqlStatementCounter.measure(() -> dueReminders.run(now));
            double millis = (System.nanoTime() - started) / 1e6;
            DueReminderRun result = measured.result();
            long candidateStatements = measured.statements().stream().filter(sql -> sql.contains("FORCE INDEX")).count();
            statementCounts.add(measured.count());
            report.row(run == 1 ? "수정 뒤 — 첫 실행 (같은 시각)" : "수정 뒤 — " + run + "번째 (같은 시각 — 새 알림 0)", result.chunks(),
                    PerformanceReport.number(result.candidates()), result.created(), result.failedChunks(), measured.count(),
                    candidateStatements, PerformanceReport.ms(millis), String.format(Locale.ROOT, "%.2f→%.2f",
                            wait.after().one(), LoadAverage.read().one()));
            assertThat(result.failedChunks()).as("마감 작업 실패 청크").isZero();
            assertThat(result.candidates()).as("후보 = 창 안의 끝나지 않은·담당자 있는 Task(원시 행으로 센 기대값)")
                    .isEqualTo(expected.candidates());
            if (run == 1) {
                assertThat(result.created()).as("첫 실행 새 알림 = 담당자 시간대로 판정한 기대값(임박 + 7일 안 지연)")
                        .isEqualTo(expected.notifications());
            } else {
                assertThat(result.created()).as("같은 시각 재실행은 새 알림이 없다(dedupe)").isZero();
            }
        }
        planSummary.add(String.format(Locale.ROOT, "마감 작업(수정 뒤): 후보 %,d = 기대값 · 첫 실행 새 알림 %,d = 기대값 (1단계 %,d — %s) ·"
                        + " SQL %s문장 (1단계 %d)", expected.candidates(), expected.notifications(), BASELINE_CREATED,
                expected.notifications() == BASELINE_CREATED ? "같음" : "다름", statementCounts.stream().map(String::valueOf)
                        .distinct().collect(Collectors.joining("·")), BASELINE_STATEMENTS));

        List<String> statements = plans.capture(() -> dueReminders.run(now));
        List<String> candidates = statements.stream().filter(sql -> sql.contains("FORCE INDEX")).toList();
        assertThat(candidates).as("후보 조회 문장").isNotEmpty();
        explain.table("마감 작업 — 후보 조회 (JdbcTaskQueryRepository.dueCandidates — D-087 쌍 키셋)", "문장", "SQL", "id",
                "select_type", "table", "type", "key", "rows", "r_rows", "Extra");
        Map<String, String> picked = new LinkedHashMap<>();
        picked.put("첫 쌍", candidates.getFirst());
        candidates.stream().filter(sql -> sql.contains("t.id >")).findFirst().ifPresent(sql -> picked.put("청크 경계에서 이어 읽기", sql));
        picked.put("마지막 쌍", candidates.getLast());
        boolean anySort = false;
        for (Map.Entry<String, String> entry : picked.entrySet()) {
            String sql = entry.getValue();
            Plan plan = plans.plan(sql);
            plan.rows().forEach(row -> explain.row(entry.getKey() + " " + (candidates.indexOf(sql) + 1) + "/" + candidates.size(),
                    QueryPlans.abbreviate(sql, 400), row.id(), row.selectType(), row.table(), row.type(), row.key(),
                    row.rows(), row.actualRows(), row.extra()));
            anySort |= plan.filesort() || plan.temporary();
            planSummary.add("마감 작업 후보 조회 " + entry.getKey() + ": " + access(plan).replace("<br>", "; ")
                    + (plan.temporary() ? " · Using temporary" : "") + (plan.filesort() ? " · Using filesort" : " · 정렬 없음")
                    + " · 고정 " + String.join(", ", plan.forcedTaskIndexUse()));
        }
        planSummary.add("마감 작업 후보 조회 문장 " + candidates.size() + "개 (쌍 2 × 13일 = 26 + 청크 경계에서 이어 읽기) — "
                + (anySort ? "**정렬·임시 표가 남았다**" : "어느 문장도 정렬·임시 표 없음 (P6-S-02 의 \"청크마다 창 전체 재정렬\" 해소)"));
    }

    /** 마감 작업의 기대값 — 원시 행(후보 창 [U − 8, U + dueSoonDays + 1] 의 끝나지 않은·담당자 있는 Task)과 담당자 시간대로 센다. */
    private DueExpectation dueExpectation(Instant now) {
        LocalDate utcToday = LocalDate.ofInstant(now, java.time.ZoneOffset.UTC);
        record Candidate(LocalDate due, String zone) {
        }
        List<Candidate> rows = jdbcTemplate.query("""
                SELECT t.due_date, u.time_zone FROM tasks t
                  JOIN projects p ON p.id = t.project_id
                  JOIN users u ON u.id = t.assignee_id
                 WHERE t.archived_at IS NULL AND p.archived_at IS NULL AND t.status_category IN ('NOT_STARTED', 'IN_PROGRESS')
                   AND t.due_date BETWEEN ? AND ?
                """, (rs, n) -> new Candidate(JdbcValues.getLocalDate(rs, "due_date"), rs.getString("time_zone")),
                utcToday.minusDays(8), utcToday.plusDays(dueSoonDays + 1L));
        int notifications = 0;
        for (Candidate candidate : rows) {
            LocalDate today = LocalDate.ofInstant(now, ZoneId.of(candidate.zone()));
            boolean dueSoon = !candidate.due().isBefore(today) && !candidate.due().isAfter(today.plusDays(dueSoonDays));
            boolean recentOverdue = candidate.due().isBefore(today) && !candidate.due().isBefore(today.minusDays(7));
            if (dueSoon || recentOverdue) {
                notifications++;
            }
        }
        return new DueExpectation(rows.size(), notifications);
    }

    private record DueExpectation(int candidates, int notifications) {
    }

    // ── 기록 — 시드 결정성 ──────────────────────────────────────────────────────────

    /**
     * 같은 기준 날짜로 새 DB 에 다시 적재해 표 34개의 행 수·검사합을 측정 DB 의 적재 직후 값과 비교한다. 그 DB 는 버리기 전에 집계 문장의
     * 덮는 인덱스 후보(V10 제안 — Queen 승인 전이라 마이그레이션이 아니다)를 만들어 계획을 본다 — 측정 DB 의 스키마는 그대로 둔다.
     */
    @Test
    @Order(10)
    void seedLoadIsDeterministic() throws SQLException {
        RepresentativeSeedDatabase twin = RepresentativeSeedDatabase.load(RepresentativeSeedDatabase.TWIN);
        try {
            report.table("기록 — 시드 결정성: 같은 기준 날짜로 새 DB(" + twin.name + ")에 다시 적재 → 표 34개 비교", "표", "행 수 (측정 DB)",
                    "행 수 (다시 적재)", "CHECKSUM (측정 DB — 적재 직후)", "CHECKSUM (다시 적재)", "같음");
            SoftAssertions soft = new SoftAssertions();
            for (Map.Entry<String, TableSnapshot> entry : database.snapshot.entrySet()) {
                TableSnapshot first = entry.getValue();
                TableSnapshot second = twin.snapshot.get(entry.getKey());
                boolean same = first.equals(second);
                if (first.rows() > 0 || !same) {
                    report.row(entry.getKey(), PerformanceReport.number(first.rows()), PerformanceReport.number(second.rows()),
                            first.checksum(), second.checksum(), same ? "예" : "**아니오**");
                }
                soft.assertThat(second).as("결정성 — " + entry.getKey()).isEqualTo(first);
            }
            report.seed(String.format(Locale.ROOT, "다시 적재(결정성 확인): Flyway %.1f s → 시드 %.1f s", seconds(twin.migration),
                    seconds(twin.seed)));
            if (!fixStatements.isEmpty()) {
                recordCoveringIndexCandidate(twin.name);
            }
            soft.assertAll();
        } finally {
            RepresentativeSeedDatabase.drop(RepresentativeSeedDatabase.TWIN);
        }
    }

    /**
     * V10 후보(D-087 보류) — 집계 판정식의 열을 모두 덮는 인덱스. 다시 적재한 DB 에만 만들고 그 DB 와 함께 지운다. 앱 문장은 이미 기존
     * 인덱스로 고정돼 있어(D-087) 인덱스만 더하면 계획이 그대로다 — 그래서 고정 힌트를 후보로 <b>바꾼</b> 변형을 함께 잰다.
     */
    private void recordCoveringIndexCandidate(String twinName) throws SQLException {
        QueryPlans twinPlans = new QueryPlans(twinName);
        Map<String, Plan> before = new LinkedHashMap<>();
        Map<String, Double> beforeMillis = new LinkedHashMap<>();
        fixStatements.forEach((name, sql) -> {
            before.put(name, twinPlans.plan(sql));
            beforeMillis.put(name, best(twinPlans, sql));
        });
        try (Connection root = RepresentativeSeedDatabase.rootOn(twinName); Statement admin = root.createStatement()) {
            admin.execute("CREATE INDEX " + V10_INDEX + " ON tasks (project_id, archived_at, status_category, due_date)");
            admin.execute("ANALYZE TABLE tasks");
        }
        report.table("기록 — V10 후보 인덱스 " + V10_INDEX + " (project_id, archived_at, status_category, due_date) — 다시 적재한 DB 에서만"
                        + " (D-087 보류의 재료)", "문장", "변형", "접근 (별칭 type/key rows→r_rows)", "filesort", "temporary",
                "ANALYZE ms (3회 중 최소)");
        String candidateHint = "FORCE INDEX (" + V10_INDEX + ")";
        for (Map.Entry<String, String> entry : fixStatements.entrySet()) {
            String name = entry.getKey();
            String sql = entry.getValue();
            Plan old = before.get(name);
            report.row(name, "인덱스 없음 (V1~V9) — 앱 그대로", access(old), old.filesort() ? "예" : "아니오",
                    old.temporary() ? "예" : "아니오", String.format(Locale.ROOT, "%.2f", beforeMillis.get(name)));
            Plan same = twinPlans.plan(sql);
            report.row(name, "후보 추가 — 앱 그대로 (기존 인덱스 고정이라 안 쓴다)", access(same), same.filesort() ? "예" : "아니오",
                    same.temporary() ? "예" : "아니오", String.format(Locale.ROOT, "%.2f", best(twinPlans, sql)));
            if (sql.contains(PROJECT_SCOPE_HINT)) {
                String swapped = QueryPlans.replaceHint(sql, PROJECT_SCOPE_HINT, candidateHint);
                Plan after = twinPlans.plan(swapped);
                double afterMillis = best(twinPlans, swapped);
                report.row(name, "후보 추가 — 힌트를 후보로 바꿈", access(after), after.filesort() ? "예" : "아니오",
                        after.temporary() ? "예" : "아니오", String.format(Locale.ROOT, "%.2f", afterMillis));
                planSummary.add(String.format(Locale.ROOT, "V10 후보(%s) — %s: %s (%.2f ms) → %s (%.2f ms) (다시 적재한 DB — 측정 DB"
                                + " 스키마는 V1~V9 그대로)", V10_INDEX, name, old.taskAccess(), beforeMillis.get(name),
                        after.taskAccess(), afterMillis));
            }
        }
    }

    private static double best(QueryPlans on, String sql) {
        return IntStream.range(0, 3).mapToDouble(run -> on.analyzedMillis(sql)).min().orElseThrow();
    }

    // ── 기록 — 접근 프로젝트 수 축 (P7-S-04 — 판정 아님) ────────────────────────────────────

    /**
     * 워크스페이스 OWNER(V — 암묵 MANAGER)가 프로젝트 1,000·5,000·10,000 개에 접근할 때의 대시보드 비용(D-086 P7-S-04 — 기록만). 같은
     * 워크스페이스 MEMBER(내부자)가 빈 프로젝트를 만든 상태를 시드 뒤에 측정 DB 에 더한다({@link AccessAxisFixture} — 앱의 생성 연쇄 모양,
     * 시드 파일·검사합은 그대로). 잰다: V 의 요약·내 업무 기본·마감 임박·지연·프로젝트 목록(SCR-04 카드), 범위와 무관한 대조로 V 의 프로젝트
     * 대시보드(P101), 같은 워크스페이스의 MEMBER 구경꾼(M)의 요약. 응답은 기대값과 맞춘다(새 프로젝트는 비어 있어 수는 그대로, 범위 수만 는다).
     * 크기마다 범위 조회·집계·지연 개수 문장의 계획과 SQL 길이를 남긴다(`IN` 목록이 {@code in_predicate_conversion_threshold} 를 넘으면
     * MariaDB 가 값 목록을 서브쿼리로 바꾼다).
     */
    @Test
    @Order(11)
    void recordsTheDashboardCostAlongTheAccessibleProjectCount() throws Exception {
        LocalDate today = RepresentativeSeedDatabase.SEED_TODAY;
        UUID victim = uuid("SELECT id FROM users WHERE email = ?", AXIS_VICTIM);
        UUID insider = uuid("SELECT id FROM users WHERE email = ?", AXIS_INSIDER);
        assertThat(count("SELECT COUNT(*) FROM workspace_members WHERE workspace_id = ? AND user_id = ? AND role = 'OWNER'", w01,
                victim)).as("V = W01 의 OWNER").isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM workspace_members WHERE workspace_id = ? AND user_id = ? AND role = 'MEMBER'", w01,
                insider)).as("내부자 = W01 의 MEMBER").isEqualTo(1);
        Set<UUID> base = oracle.scope(victim);
        List<TaskRow> victimRows = oracle.activeTasks(base);
        List<TaskRow> victimMine = victimRows.stream().filter(row -> victim.equals(row.assigneeId())).toList();
        Counts victimAll = Counts.of(victimRows, today, dueSoonDays);
        Counts victimMy = Counts.of(victimMine, today, dueSoonDays);
        Counts bystanderAll = Counts.of(oracle.activeTasks(accessible), today, dueSoonDays);
        Counts bystanderMy = Counts.of(oracle.activeTasks(accessible).stream().filter(row -> measurer.equals(row.assigneeId()))
                .toList(), today, dueSoonDays);
        Map<String, Object> server = jdbcTemplate.queryForMap(
                "SELECT @@max_allowed_packet AS max_packet, @@in_predicate_conversion_threshold AS in_threshold");
        HttpBrowser v = HttpBrowser.loggedIn(port, AXIS_VICTIM, RepresentativeSeedDatabase.PASSWORD);
        AccessAxisFixture fixture = new AccessAxisFixture(database.name, w01, insider,
                RepresentativeSeedDatabase.SEED_NOW.minus(Duration.ofDays(1)));
        report.seed(String.format(Locale.ROOT, "접근 프로젝트 수 축(P7-S-04): V = %s (W01 OWNER — 시드 범위 %d 프로젝트 · 활성 Task %,d · V 담당"
                        + " %,d), 내부자 = %s (W01 MEMBER — 빈 프로젝트를 만든다), 구경꾼 = M (W01 MEMBER). 서버 max_allowed_packet %s B ·"
                        + " in_predicate_conversion_threshold %s", AXIS_VICTIM, base.size(), victimRows.size(), victimMine.size(),
                AXIS_INSIDER, server.get("max_packet"), server.get("in_threshold")));

        standardTable("기록 — 접근 프로젝트 수 축 (P7-S-04 — D-086, 판정 아님): W01 OWNER 의 대시보드 — 같은 워크스페이스 MEMBER 가 빈 프로젝트를"
                + " 만든 상태 (워밍업 " + AXIS_WARMUP + " + 순차 " + AXIS_RUNS + ")");
        List<String[]> planRows = new ArrayList<>();
        for (int target : AXIS_TARGETS) {
            Duration took = fixture.add(target - base.size() - fixture.added());
            Set<UUID> scope = oracle.scope(victim);
            assertThat(scope).as("V 의 접근 프로젝트 = 목표").hasSize(target);
            String scenario = String.format(Locale.ROOT, "V 접근 %,d (빈 프로젝트 누적 %,d — 이번 적재 %.1f s)", target,
                    fixture.added(), seconds(took));
            Sample overview = measure("getDashboardOverview", AXIS_WARMUP, AXIS_RUNS, 200, i -> v.get(DashboardApi.OVERVIEW));
            record(scenario, overview, "기록", checkOverview(overview.last(), null, scope, victimAll, victimMy));
            Sample myOpen = measure("listMyTasks 기본 (진행 전·중)", AXIS_WARMUP, AXIS_RUNS, 200,
                    i -> v.get(DashboardApi.MY_TASKS + "?" + OPEN_FILTER));
            record(scenario, myOpen, "기록", DashboardOracle.assertFirstPage(myOpen.last().json(), victimMine, TaskRow::open,
                    DashboardOracle.myTasksDefault(), 20, today, dueSoonDays));
            Sample dueSoon = measure("listMyTasks dueSoon=true", AXIS_WARMUP, AXIS_RUNS, 200,
                    i -> v.get(DashboardApi.MY_TASKS + "?dueSoon=true"));
            record(scenario, dueSoon, "기록", DashboardOracle.assertFirstPage(dueSoon.last().json(), victimMine,
                    row -> row.dueSoon(today, dueSoonDays), DashboardOracle.myTasksDefault(), 20, today, dueSoonDays));
            Sample overdue = measure("listOverdueTasks", AXIS_WARMUP, AXIS_RUNS, 200, i -> v.get(DashboardApi.OVERDUE));
            record(scenario, overdue, "기록", DashboardOracle.assertFirstPage(overdue.last().json(), victimRows,
                    row -> row.overdue(today), DashboardOracle.overdueDefault(), 20, today, dueSoonDays));
            Sample projects = measure("listProjects (SCR-04 카드 — size 20)", AXIS_WARMUP, AXIS_RUNS, 200,
                    i -> v.get("/api/v1/projects?size=20"));
            Number projectTotal = projects.last().json().read("$.totalElements");
            assertThat(projectTotal.longValue()).as("listProjects totalElements = 접근 프로젝트").isEqualTo(target);
            record(scenario, projects, "기록", "totalElements " + PerformanceReport.number(projectTotal.longValue()) + " = 접근 프로젝트");
            Sample control = measure("getProjectDashboard P101 (대조 — 범위 무관)", AXIS_WARMUP, AXIS_RUNS, 200,
                    i -> v.get(DashboardApi.projectDashboardPath(p101.toString())));
            record(scenario, control, "기록", oracle.assertProjectDashboard(control.last().json(), p101, today, dueSoonDays));
            Sample bystander = measure("getDashboardOverview — 구경꾼 M (W01 MEMBER)", AXIS_WARMUP, AXIS_RUNS, 200,
                    i -> m.get(DashboardApi.OVERVIEW));
            record(scenario, bystander, "기록", checkOverview(bystander.last(), null, accessible, bystanderAll, bystanderMy));

            planRows.add(axisPlan(target, "범위 조회 — V (accessibleScope)", v, DashboardApi.OVERVIEW,
                    "SELECT p.id, p.workspace_id, p.archived_at"));
            planRows.add(axisPlan(target, "범위 조회 — 구경꾼 M", m, DashboardApi.OVERVIEW, "SELECT p.id, p.workspace_id, p.archived_at"));
            planRows.add(axisPlan(target, "요약 집계 (countsByAssignee — 고정)", v, DashboardApi.OVERVIEW, "AS group_key",
                    "GROUP BY t.assignee_id"));
            planRows.add(axisPlan(target, "지연 개수 (dashboardPage COUNT — 고정)", v, DashboardApi.OVERDUE,
                    "SELECT COUNT(*) FROM tasks t", "t.due_date <"));
            planRows.add(axisPlan(target, "지연 항목 (dashboardPage SELECT — 고정)", v, DashboardApi.OVERDUE, "t.due_date <", "LIMIT"));
            planRows.add(axisPlan(target, "내 업무 기본 개수 (dashboardPage COUNT — 고정 안 함)", v,
                    DashboardApi.MY_TASKS + "?" + OPEN_FILTER, "SELECT COUNT(*) FROM tasks t", "t.status_category IN"));
            planRows.add(axisPlan(target, "내 업무 기본 항목 (dashboardPage SELECT — 고정 안 함)", v,
                    DashboardApi.MY_TASKS + "?" + OPEN_FILTER, "t.assignee_id IN", "LIMIT"));
            planRows.add(axisPlan(target, "마감 임박 개수 (dashboardPage COUNT — 고정 안 함)", v, DashboardApi.MY_TASKS + "?dueSoon=true",
                    "SELECT COUNT(*) FROM tasks t", "BETWEEN"));
        }
        report.table("기록 — 접근 프로젝트 수 축의 실행 계획: 크기마다 범위 조회·집계·목록 문장 — 계획(ANALYZE)과 서버 시간의 구성(EXPLAIN 왕복 ="
                        + " 해석 + 최적화, 실행 왕복 = 해석 + 최적화 + 실행 + 전송 — 같은 문장을 JDBC 로 직접, 3회 중 최소)", "접근 프로젝트",
                "문장", "SQL 길이 (문자)", "접근 (별칭 type/key rows→r_rows)", "고정 힌트 → 실제 key", "ANALYZE 실행 ms",
                "EXPLAIN 왕복 ms", "실행 왕복 ms");
        planRows.forEach(row -> report.row((Object[]) row));
    }

    /**
     * 접근 축의 문장 하나 — 길이·계획·서버 시간. ANALYZE 의 {@code r_total_time_ms} 는 실행만 잰다(해석·최적화 빠짐) — 큰 {@code IN} 목록은
     * 해석과 범위 최적화(목록 원소 × 인덱스 후보)가 비용이라 EXPLAIN 왕복(해석 + 최적화)과 실행 왕복을 따로 잰다.
     */
    private String[] axisPlan(int target, String label, HttpBrowser browser, String path, String... needles) {
        String sql = statement(plans.capture(() -> browser.get(path).expect(200)), needles);
        Plan plan = plans.plan(sql);
        List<String> forced = plan.forcedTaskIndexUse();
        return new String[] {PerformanceReport.number(target), label, PerformanceReport.number(sql.length()), access(plan),
                forced.isEmpty() ? "-" : String.join("<br>", forced), String.format(Locale.ROOT, "%.2f", best(plans, sql)),
                String.format(Locale.ROOT, "%.2f", roundTrip("EXPLAIN " + sql)), String.format(Locale.ROOT, "%.2f", roundTrip(sql))};
    }

    /** 문장 하나를 측정 DB 에 JDBC 로 보내 결과를 다 받기까지(3회 중 최소, ms) — 해석·최적화·실행·전송이 모두 든다. */
    private double roundTrip(String sql) {
        try (Connection connection = RepresentativeSeedDatabase.rootOn(database.name);
             Statement statement = connection.createStatement()) {
            statement.execute("SET time_zone = '+00:00'");
            double best = Double.MAX_VALUE;
            for (int run = 0; run < 3; run++) {
                long started = System.nanoTime();
                try (java.sql.ResultSet rs = statement.executeQuery(sql)) {
                    while (rs.next()) {
                        rs.getObject(1);
                    }
                }
                best = Math.min(best, (System.nanoTime() - started) / 1e6);
            }
            return best;
        } catch (SQLException e) {
            throw new IllegalStateException("왕복 시간을 재지 못했다: " + QueryPlans.abbreviate(sql, 300), e);
        }
    }

    // ── 확인 ────────────────────────────────────────────────────────────────────────

    private static String verdict(Sample sample, double limit) {
        return sample.latency().p95() < limit ? "통과 (p95 < " + PerformanceReport.number((long) limit) + ")"
                : "**미달** (p95 ≥ " + PerformanceReport.number((long) limit) + ")";
    }

    private static void assertAllUnder(List<Sample> samples, double limit, String requirement) {
        SoftAssertions.assertSoftly(soft -> samples.forEach(sample -> soft.assertThat(sample.latency().p95())
                .as(requirement + " " + sample.operation() + " p95 (ms)").isLessThan(limit)));
    }

    /**
     * 대시보드 요약 — {@code today}·{@code dueSoonDays}·{@code workspaceId}·{@code projectCount}, 두 {@code TaskCounts} = 기대값, 한 시점
     * ({@code myTasks} 의 각 수 ≤ {@code allTasks} 의 같은 수 — D-081).
     */
    private String checkOverview(HttpBrowser.Response response, UUID workspaceId, Set<UUID> scope, Counts all, Counts mine) {
        DocumentContext json = response.json();
        assertThat(json.read("$.today", String.class)).as("today = 시드 기준(요청자 시간대)")
                .isEqualTo(RepresentativeSeedDatabase.SEED_TODAY.toString());
        assertThat(json.read("$.dueSoonDays", Integer.class)).as("dueSoonDays = 설정(마감 알림과 같은 값)").isEqualTo(dueSoonDays);
        assertThat(json.read("$.workspaceId", String.class)).as("workspaceId")
                .isEqualTo(workspaceId == null ? null : workspaceId.toString());
        assertThat(json.read("$.projectCount", Integer.class)).as("projectCount = 접근 가능·보관되지 않은 프로젝트")
                .isEqualTo(scope.size());
        all.assertMatches(json, "$.allTasks", "allTasks");
        mine.assertMatches(json, "$.myTasks", "myTasks");
        for (String field : COUNT_FIELDS) {
            assertThat(json.read("$.myTasks." + field, Integer.class)).as("myTasks.%s ≤ allTasks.%s (한 시점)", field, field)
                    .isLessThanOrEqualTo(json.read("$.allTasks." + field, Integer.class));
        }
        return String.format(Locale.ROOT, "projectCount %,d · allTasks = DB 기대값 (%s) · myTasks = DB 기대값 (%s) · myTasks ≤ allTasks",
                scope.size(), all.brief(), mine.brief());
    }

    private static long total(Sample sample) {
        Number total = sample.last().json().read("$.totalElements");
        return total.longValue();
    }

    private static String checkPage(HttpBrowser.Response response, long total, int size) {
        DocumentContext json = response.json();
        Number totalElements = json.read("$.totalElements");
        int items = json.read("$.items.length()");
        assertThat(totalElements.longValue()).as("totalElements").isEqualTo(total);
        assertThat(items).as("items").isEqualTo((int) Math.min(total, size));
        return String.format(Locale.ROOT, "totalElements %,d · items %d", totalElements.longValue(), items);
    }

    private static String checkCreatedAtDescending(HttpBrowser.Response response) {
        List<String> createdAt = response.json().read("$.items[*].createdAt");
        List<Instant> instants = createdAt.stream().map(Instant::parse).toList();
        assertThat(instants).as("기본 정렬 createdAt 내림차순").isSortedAccordingTo(Comparator.reverseOrder());
        return "createdAt 내림차순";
    }

    private static String checkDueDateAscending(HttpBrowser.Response response) {
        List<String> dueDates = response.json().read("$.items[*].dueDate");
        List<LocalDate> dates = dueDates.stream().map(value -> value == null ? null : LocalDate.parse(value)).toList();
        assertThat(dates).as("dueDate 오름차순(없음은 뒤)")
                .isSortedAccordingTo(Comparator.nullsLast(Comparator.naturalOrder()));
        return "dueDate 오름차순·없음 뒤";
    }

    private static String checkTitles(HttpBrowser.Response response) {
        List<String> titles = response.json().read("$.items[*].title");
        assertThat(titles).as("제목에 검색어").allSatisfy(title -> assertThat(title).contains(SEARCH_COMMON));
        return "제목 모두 '" + SEARCH_COMMON + "' 포함";
    }

    private String checkDetail(HttpBrowser.Response response, UUID taskId, int fieldValues) {
        DocumentContext json = response.json();
        assertThat(json.read("$.id", String.class)).isEqualTo(taskId.toString());
        assertThat(accessible).contains(UUID.fromString(json.read("$.projectId", String.class)));
        int values = json.read("$.customFieldValues.length()");
        int subtasks = json.read("$.subtasks.length()");
        int participants = json.read("$.participants.length()");
        assertThat(values).as("필드 값 수 = 시드의 값 있는 필드 수").isEqualTo(fieldValues);
        return String.format(Locale.ROOT, "마지막 Task: 필드 값 %d · 하위 %d · 참여자 %d", values, subtasks, participants);
    }

    private String checkProjects(HttpBrowser.Response response) {
        DocumentContext json = response.json();
        Number total = json.read("$.totalElements");
        List<Integer> counts = json.read("$.items[*].taskCounts.total");
        long sum = counts.stream().mapToLong(Integer::longValue).sum();
        assertThat(total.longValue()).as("접근 가능한 프로젝트").isEqualTo(accessible.size());
        assertThat(sum).as("Σ taskCounts.total = 접근 가능한 활성 Task").isEqualTo(activeTasks(accessible));
        return String.format(Locale.ROOT, "프로젝트 %d · Σ taskCounts.total %,d", total.longValue(), sum);
    }

    private static String checkNotifications(HttpBrowser.Response response, long expected) {
        DocumentContext json = response.json();
        Number total = json.read("$.totalElements");
        List<String> createdAt = json.read("$.items[*].createdAt");
        assertThat(total.longValue()).as("알림 totalElements").isEqualTo(expected);
        assertThat(createdAt.stream().map(Instant::parse).toList()).as("createdAt 내림차순")
                .isSortedAccordingTo(Comparator.reverseOrder());
        return String.format(Locale.ROOT, "totalElements %,d · items %d", total.longValue(), createdAt.size());
    }

    /** 보드 — 열 {@code taskCount} = 상태별 실제 활성 수(잘려도), 카드 = 앞 열부터 상한까지, {@code truncated}. */
    private String checkBoard(HttpBrowser.Response response, UUID project) {
        List<Integer> expected = jdbcTemplate.queryForList("""
                SELECT (SELECT COUNT(*) FROM tasks t WHERE t.project_id = s.project_id AND t.status_id = s.id
                                                       AND t.archived_at IS NULL)
                  FROM workflow_statuses s
                 WHERE s.project_id = ? AND s.archived_at IS NULL
                 ORDER BY s.position, s.id
                """, Integer.class, project);
        int total = expected.stream().mapToInt(Integer::intValue).sum();
        DocumentContext json = response.json();
        List<Integer> counts = json.read("$.columns[*].taskCount");
        int columns = json.read("$.columns.length()");
        List<Integer> cards = IntStream.range(0, columns).mapToObj(i -> (Integer) json.read("$.columns[" + i + "].tasks.length()"))
                .toList();
        boolean truncated = json.read("$.truncated", Boolean.class);
        assertThat(counts).as("열 taskCount = 실제 개수(잘려도 — L-11)").containsExactlyElementsOf(expected);
        assertThat(cards.stream().mapToInt(Integer::intValue).sum()).as("카드 수")
                .isEqualTo(Math.min(total, TaskPolicies.MAX_VIEW_TASKS));
        assertThat(truncated).as("truncated").isEqualTo(total > TaskPolicies.MAX_VIEW_TASKS);
        return "열 taskCount " + counts + " · 카드 " + cards + " · truncated=" + truncated;
    }

    /**
     * 타임라인 — Task 는 ({@code startDate} 없음은 뒤 → {@code startDate} → {@code createdAt} → {@code id}) 순 앞에서부터 상한까지, 간선은
     * 양끝이 응답에 있는 것을 {@code id} 순으로 상한까지, 경고 = 그중 일정이 어긋난 것, 마일스톤 = 보관되지 않은 것, {@code today} = 시드 기준.
     */
    private String checkTimeline(HttpBrowser.Response response, UUID project) {
        record Row(UUID id, LocalDate start, LocalDate due, Instant created) {
        }
        List<Row> rows = jdbcTemplate.query("SELECT id, start_date, due_date, created_at FROM tasks WHERE project_id = ?"
                        + " AND archived_at IS NULL", (rs, n) -> new Row(rs.getObject("id", UUID.class),
                        JdbcValues.getLocalDate(rs, "start_date"), JdbcValues.getLocalDate(rs, "due_date"),
                        JdbcValues.getInstant(rs, "created_at")), project);
        List<Row> ordered = rows.stream().sorted(Comparator.comparing((Row row) -> row.start() == null)
                .thenComparing(Row::start, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(Row::created).thenComparing(row -> row.id().toString())).toList();
        List<Row> shown = ordered.subList(0, Math.min(ordered.size(), TaskPolicies.MAX_VIEW_TASKS));
        Map<UUID, Row> byId = new HashMap<>();
        shown.forEach(row -> byId.put(row.id(), row));
        List<UUID[]> edges = jdbcTemplate.query("SELECT predecessor_task_id, successor_task_id FROM task_dependencies"
                + " WHERE project_id = ? ORDER BY id", (rs, n) -> new UUID[] {rs.getObject(1, UUID.class),
                        rs.getObject(2, UUID.class)}, project);
        List<UUID[]> among = edges.stream().filter(edge -> byId.containsKey(edge[0]) && byId.containsKey(edge[1])).toList();
        List<UUID[]> kept = among.subList(0, Math.min(among.size(), TaskPolicies.MAX_TIMELINE_DEPENDENCIES));
        long conflicts = kept.stream().filter(edge -> TaskPolicies.isScheduleConflict(byId.get(edge[0]).due(),
                byId.get(edge[1]).start())).count();
        long milestones = count("SELECT COUNT(*) FROM milestones WHERE project_id = ? AND archived_at IS NULL", project);
        boolean truncated = ordered.size() > shown.size() || among.size() > kept.size();

        DocumentContext json = response.json();
        List<String> ids = json.read("$.tasks[*].id");
        int dependencies = json.read("$.dependencies.length()");
        int warnings = json.read("$.warnings.length()");
        int responseMilestones = json.read("$.milestones.length()");
        assertThat(json.read("$.today", String.class)).as("today = 시드 기준(사용자 시간대)")
                .isEqualTo(RepresentativeSeedDatabase.SEED_TODAY.toString());
        assertThat(ids).as("타임라인 Task — 정렬 순서로 앞에서부터")
                .containsExactlyElementsOf(shown.stream().map(row -> row.id().toString()).toList());
        assertThat(dependencies).as("간선 — 양끝이 응답 안, 상한 5,000").isEqualTo(kept.size());
        assertThat(warnings).as("경고 — 담긴 간선 중 일정 어긋남").isEqualTo((int) conflicts);
        assertThat(responseMilestones).as("보관되지 않은 마일스톤").isEqualTo((int) milestones);
        assertThat(json.read("$.truncated", Boolean.class)).as("truncated").isEqualTo(truncated);
        return String.format(Locale.ROOT, "Task %,d / 활성 %,d · 간선 %,d · 경고 %,d · 마일스톤 %d · truncated=%s · today %s",
                ids.size(), ordered.size(), dependencies, warnings, responseMilestones, truncated,
                json.read("$.today", String.class));
    }

    /** 목록 오퍼레이션의 변형 하나 — 쿼리 문자열과 기대값을 만드는 정의(조건·정렬·페이지 크기). */
    private record ListVariant(String operation, String query, Predicate<TaskRow> filter, Comparator<TaskRow> order,
            int size) {
    }

    // ── 실행 계획 ───────────────────────────────────────────────────────────────────

    private void planTable(String heading) {
        report.table(heading, "요청", "SELECT 수", "tasks 접근 (별칭 type/key rows→r_rows)", "filesort", "temporary",
                "tasks 전체 훑기 (type=ALL)", "1,000행 넘는 전체 훑기", "모든 테넌트 범위 (전역 인덱스)", "고정 힌트 → 실제 key");
    }

    /**
     * 요청 하나가 보낸 SELECT 의 계획을 상세(plans 보고서)와 요약(현재 표의 한 줄)으로 남긴다.
     *
     * @return 판정·요약용 — 전체 훑기·1,000행 넘는 전체 훑기·전역 인덱스 범위·고정 인덱스 사용
     */
    private RequestPlan explainRequest(String label, HttpBrowser browser, String path) {
        List<String> statements = plans.capture(() -> browser.get(path).expect(200));
        explain.table(label + " — " + path, "#", "SQL (공백 줄임, 앞 400자)", "id", "select_type", "table", "type", "key", "rows",
                "r_rows", "Extra");
        List<String> taskAccess = new ArrayList<>();
        List<String> fullTaskScans = new ArrayList<>();
        List<String> largeScans = new ArrayList<>();
        List<String> globalRanges = new ArrayList<>();
        List<String> forced = new ArrayList<>();
        List<String> mismatches = new ArrayList<>();
        boolean filesort = false;
        boolean temporary = false;
        for (int i = 0; i < statements.size(); i++) {
            String sql = statements.get(i);
            Plan plan = plans.plan(sql);
            for (PlanRow row : plan.rows()) {
                explain.row(i + 1, QueryPlans.abbreviate(sql, 400), row.id(), row.selectType(), row.table(), row.type(),
                        row.key(), row.rows(), row.actualRows(), row.extra());
            }
            if (!plan.taskAliases().isEmpty()) {
                taskAccess.add("#" + (i + 1) + " " + plan.taskAccess());
                filesort |= plan.filesort();
                temporary |= plan.temporary();
            }
            String number = "#" + (i + 1) + " ";
            plan.fullTaskScans().forEach(row -> fullTaskScans.add(number + row.table() + " rows " + row.rows()));
            plan.largeFullScans().forEach(row -> largeScans.add(number + row.table() + " " + row.type() + " rows " + row.rows()));
            plan.globalTaskRanges().forEach(row -> globalRanges.add(number + row.table() + " " + row.type() + " rows "
                    + row.rows() + (row.actualRows().isEmpty() ? "" : "→" + row.actualRows())));
            plan.forcedTaskIndexUse().forEach(use -> forced.add(number + use));
            plan.forcedTaskIndexMismatches().forEach(use -> mismatches.add(number + use));
        }
        report.row(label, statements.size(), taskAccess.isEmpty() ? "-" : String.join("<br>", taskAccess),
                filesort ? "예" : "아니오", temporary ? "예" : "아니오", fullTaskScans.isEmpty() ? "없음" : String.join(", ", fullTaskScans),
                largeScans.isEmpty() ? "없음" : String.join(", ", largeScans),
                globalRanges.isEmpty() ? "없음" : String.join(", ", globalRanges), forced.isEmpty() ? "-" : String.join("<br>", forced));
        if (!fullTaskScans.isEmpty()) {
            planSummary.add("**tasks 전체 훑기** — " + label + ": " + String.join(", ", fullTaskScans));
        }
        if (!largeScans.isEmpty()) {
            planSummary.add("**1,000행 넘는 전체 훑기(표 ALL·인덱스 index)** — " + label + ": " + String.join(", ", largeScans));
        }
        if (!globalRanges.isEmpty()) {
            planSummary.add("**모든 테넌트 범위(전역 인덱스 " + QueryPlans.GLOBAL_TASK_INDEX + ")** — " + label + ": "
                    + String.join(", ", globalRanges));
        }
        if (!mismatches.isEmpty()) {
            planSummary.add("**고정한 인덱스를 쓰지 않음** — " + label + ": " + String.join(", ", mismatches));
        }
        return new RequestPlan(label, statements.size(), fullTaskScans, largeScans, globalRanges, forced, mismatches);
    }

    /** 요청 하나의 계획 요약. */
    private record RequestPlan(String label, int statements, List<String> fullTaskScans, List<String> largeScans,
            List<String> globalRanges, List<String> forced, List<String> forcedMismatches) {
    }

    private String explainFileName() {
        return getClass().getSimpleName() + "-plans.md";
    }

    // ── 순환 판정 ───────────────────────────────────────────────────────────────────

    /**
     * 그 프로젝트의 간선으로 Task 마다 후행 방향 너비 우선의 단계 수({@code DependencyGraph.wouldCreateCycle} 의 {@code of} 호출 수 — 도달
     * 없음까지)를 세고, 가장 깊은 Task 에서 가장 먼 Task 를 선행으로 넣는 순환(422)과 중간 깊이의 순환을 실제 HTTP 로 잰다.
     */
    private void cycleCase(UUID project, HttpBrowser browser, String label, int threshold) {
        Map<UUID, List<UUID>> next = new HashMap<>();
        List<UUID[]> edges = jdbcTemplate.query("SELECT predecessor_task_id, successor_task_id FROM task_dependencies"
                + " WHERE project_id = ?", (rs, n) -> new UUID[] {rs.getObject(1, UUID.class), rs.getObject(2, UUID.class)},
                project);
        Set<UUID> touched = new HashSet<>();
        edges.forEach(edge -> {
            next.computeIfAbsent(edge[0], id -> new ArrayList<>()).add(edge[1]);
            touched.add(edge[0]);
            touched.add(edge[1]);
        });
        Map<UUID, Walk> walks = new LinkedHashMap<>();
        touched.stream().sorted(Comparator.comparing(UUID::toString)).forEach(task -> walks.put(task, walk(next, task)));
        List<Integer> calls = walks.values().stream().map(Walk::calls).sorted().toList();
        int p50 = calls.get(Math.max(0, (int) Math.ceil(0.50 * calls.size()) - 1));
        int p95 = calls.get(Math.max(0, (int) Math.ceil(0.95 * calls.size()) - 1));
        int max = calls.getLast();
        long over = calls.stream().filter(value -> value > threshold).count();
        String shape = String.format(Locale.ROOT, "%,d · %,d", edges.size(), touched.size());
        String distribution = p50 + " / " + p95 + " / " + max;

        Map.Entry<UUID, Walk> deepest = walks.entrySet().stream().max(Comparator.comparingInt(
                (Map.Entry<UUID, Walk> entry) -> entry.getValue().calls()).thenComparing(entry -> entry.getKey().toString()))
                .orElseThrow();
        Map.Entry<UUID, Walk> middle = walks.entrySet().stream().filter(entry -> entry.getValue().depth() >= 2)
                .min(Comparator.comparingInt((Map.Entry<UUID, Walk> entry) -> Math.abs(entry.getValue().calls() - p95))
                        .thenComparing(entry -> entry.getKey().toString()))
                .orElse(deepest);
        for (Map.Entry<UUID, Walk> target : List.of(deepest, middle)) {
            UUID successor = target.getKey();
            UUID predecessor = target.getValue().farthest();
            int depth = target.getValue().depth();
            String path = TaskApi.dependenciesPath(successor.toString());
            String body = "{\"predecessorTaskId\":\"" + predecessor + "\"}";
            Sample sample = measure("순환 거부", CYCLE_WARMUP, CYCLE_RUNS, 422, i -> browser.postJson(path, body));
            assertThat(sample.last().json().read("$.code", String.class)).isEqualTo("DEPENDENCY_CYCLE");
            Latency latency = sample.latency();
            report.row(label, shape, distribution, over, (target == deepest ? "가장 깊은 후행" : "p95 근처 후행") + " → 가장 먼 Task"
                            + " (깊이 " + depth + ")", Math.min(depth, threshold) + " + " + (depth > threshold ? 1 : 0),
                    sample.warmup() + "+" + latency.runs(), PerformanceReport.ms(latency.p50()),
                    PerformanceReport.ms(latency.p95()), PerformanceReport.ms(latency.max()), load(sample));
        }
        planSummary.add(String.format(Locale.ROOT, "순환 판정(D-072) %s: 간선 %,d, 단계 수 p50 %d · p95 %d · 최대 %d — 문턱 %d 을 넘는"
                + " Task %d 개%s", label, edges.size(), p50, p95, max, threshold, over,
                over == 0 ? " (대표 규모에서는 전체 읽기가 일어나지 않는다)" : ""));
    }

    /** 후행 방향 너비 우선 — {@code calls} = 단계 조회 수(빈 단계까지), {@code depth} = 가장 먼 단계, {@code farthest} = 그 단계의 Task 하나. */
    private static Walk walk(Map<UUID, List<UUID>> next, UUID start) {
        Set<UUID> seen = new HashSet<>();
        seen.add(start);
        Deque<UUID> frontier = new ArrayDeque<>(List.of(start));
        int calls = 0;
        int depth = 0;
        UUID farthest = start;
        while (!frontier.isEmpty()) {
            calls++;
            List<UUID> reached = new ArrayList<>();
            for (UUID from : frontier) {
                for (UUID to : next.getOrDefault(from, List.of())) {
                    if (seen.add(to)) {
                        reached.add(to);
                    }
                }
            }
            if (!reached.isEmpty()) {
                depth = calls;
                farthest = reached.stream().min(Comparator.comparing(UUID::toString)).orElseThrow();
            }
            frontier = new ArrayDeque<>(reached);
        }
        return new Walk(calls, depth, farthest);
    }

    private record Walk(int calls, int depth, UUID farthest) {
    }

    private static int stepwiseLevels() throws ReflectiveOperationException {
        var field = Class.forName("com.taskflow.task.application.ReachableSuccessors").getDeclaredField("STEPWISE_LEVELS");
        field.setAccessible(true);
        return field.getInt(null);
    }

    // ── 시드 조회 ───────────────────────────────────────────────────────────────────

    /** getTask 대상 — M 이 접근하는 Task 를 id 순으로 고르게 {@code size} 개(보관 포함 — 상세는 보관된 것도 읽는다). */
    private List<UUID> detailTargets(int size) {
        List<UUID> all = jdbcTemplate.queryForList("SELECT id FROM tasks WHERE project_id IN (" + placeholders(accessible)
                + ") ORDER BY id", UUID.class, accessible.toArray());
        int step = Math.max(1, all.size() / size);
        return IntStream.range(0, size).mapToObj(i -> all.get(Math.min(all.size() - 1, i * step))).toList();
    }

    /** Task 마다 값이 있는 필드 수(값 표 8종 — 다중 선택은 필드 하나). */
    private Map<UUID, Integer> fieldValueCounts(List<UUID> taskIds) {
        Map<UUID, Integer> counts = new HashMap<>();
        jdbcTemplate.query("""
                SELECT task_id, COUNT(DISTINCT field_id) AS n FROM (
                  SELECT task_id, field_id FROM task_field_text_values UNION ALL
                  SELECT task_id, field_id FROM task_field_number_values UNION ALL
                  SELECT task_id, field_id FROM task_field_date_values UNION ALL
                  SELECT task_id, field_id FROM task_field_datetime_values UNION ALL
                  SELECT task_id, field_id FROM task_field_boolean_values UNION ALL
                  SELECT task_id, field_id FROM task_field_option_values UNION ALL
                  SELECT task_id, field_id FROM task_field_multi_option_values UNION ALL
                  SELECT task_id, field_id FROM task_field_user_values) v
                 WHERE task_id IN (""" + placeholders(taskIds) + ") GROUP BY task_id", rs -> {
                    counts.put(rs.getObject("task_id", UUID.class), rs.getInt("n"));
                }, taskIds.toArray());
        return counts;
    }

    private long activeTasks(Set<UUID> projects) {
        return count("SELECT COUNT(*) FROM tasks WHERE archived_at IS NULL AND project_id IN (" + placeholders(projects) + ")",
                projects.toArray());
    }

    /** 제목 일치 수 — 제목 콜레이션(uca1400_ai_ci)의 LIKE 그대로(검색어에 이스케이프할 문자는 없다). */
    private long titleMatches(UUID project, String term) {
        return count("SELECT COUNT(*) FROM tasks WHERE project_id = ? AND archived_at IS NULL"
                + " AND title LIKE CONCAT('%', ?, '%')", project, term);
    }

    private UUID project(String namePattern) {
        return uuid("SELECT id FROM projects WHERE name LIKE ?", namePattern);
    }

    private UUID uuid(String sql, Object... args) {
        return jdbcTemplate.queryForObject(sql, UUID.class, args);
    }

    private long count(String sql, Object... args) {
        Long value = jdbcTemplate.queryForObject(sql, Long.class, args);
        return value == null ? 0 : value;
    }

    private static String placeholders(java.util.Collection<?> values) {
        return DashboardOracle.placeholders(values);
    }

    private static Object[] prepend(Object first, java.util.Collection<?> rest) {
        return DashboardOracle.prepend(first, rest);
    }

    private static double seconds(Duration duration) {
        return duration.toNanos() / 1e9;
    }
}
