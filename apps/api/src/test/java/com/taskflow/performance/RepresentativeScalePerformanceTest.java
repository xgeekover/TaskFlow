package com.taskflow.performance;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.DocumentContext;
import com.taskflow.notification.application.DueReminderService;
import com.taskflow.notification.application.DueReminderService.DueReminderRun;
import com.taskflow.performance.QueryPlans.Plan;
import com.taskflow.performance.QueryPlans.PlanRow;
import com.taskflow.performance.RepresentativeSeedDatabase.TableSnapshot;
import com.taskflow.shared.infrastructure.persistence.JdbcValues;
import com.taskflow.support.SqlStatementCounter;
import com.taskflow.support.api.TaskApi;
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
 * NFR-121 ~ NFR-123 — <b>대표 규모 시드</b>({@code database/seed/representative-seed.sql}) 위의 조회 성능 (P7-T03 1단계, 테스트 전략 §12,
 * D-081). 2단계(대시보드 4 오퍼레이션 · P6-S-02 수정 뒤 마감 작업)는 P7-T01 병합 뒤 이 클래스에 더한다.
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
 * {@code listProjects}, {@code listNotifications}(전체·미읽음). NFR-123 &lt; 1,000 ms — 활성 2,000·2,500 의 {@code getBoard}·{@code getTimeline}
 * (2,500 은 {@code truncated} · 열 {@code taskCount} = 실제 수). 응답마다 내용을 시드에서 따로 계산한 값과 맞춘다.
 *
 * <p><b>기록</b>: 실행 계획(앱이 보낸 SQL 의 ANALYZE — {@link QueryPlans}), 계획에서 나온 전체 훑기·전체 정렬 문장의 수정안 비교(인덱스를
 * 고정한 변형 — 앱 코드는 그대로, V10 후보 인덱스는 결정성 확인용 DB 에서만), 순환 판정 문턱 32 의 대표 규모 재확인(D-072 — 권고만), 마감
 * 작업 1회 실행 시간·문장 수(P6-S-02 수정 전 기준선), 시드 결정성(두 번째 DB 에 다시 적재 → 표 34개의 행 수·검사합 비교).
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

    private RepresentativeSeedDatabase database;
    private QueryPlans plans;
    private PerformanceReport explain;
    private final List<String> planSummary = new ArrayList<>();
    /** listProjects 의 집계 문장(앱이 보낸 그대로) — 수정안·V10 후보 비교의 재료. */
    private String countsStatement;

    private UUID measurer;
    private UUID bigMeasurer;
    private Set<UUID> accessible;
    private UUID p101;
    private UUID p102;
    private UUID p103;
    private HttpBrowser m;
    private HttpBrowser b;

    @BeforeAll
    void lookUpTheSeed() {
        database = RepresentativeSeedDatabase.measurement();
        plans = new QueryPlans(database.name);
        report = new PerformanceReport(getClass().getSimpleName(), "대표 규모 성능 — NFR-121·122·123 (P7-T03 1단계)");
        explain = new PerformanceReport(getClass().getSimpleName() + "-plans",
                "대표 규모 — 측정한 요청이 보낸 SQL 의 실행 계획 (P7-T03 1단계)");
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

    // ── 기록 — 실행 계획 ────────────────────────────────────────────────────────────

    @Test
    @Order(4)
    void recordsTheQueryPlansOfTheMeasuredRequests() {
        report.table("기록 — 실행 계획: 측정한 요청이 보낸 SELECT 의 tasks 접근 (ANALYZE — 예상 rows→실제 r_rows, 상세는 "
                        + explainFileName() + ")", "요청", "SELECT 수", "tasks 접근 (별칭 type/key rows→r_rows)",
                "filesort", "temporary", "tasks 전체 훑기 (type=ALL)", "1,000행 넘는 전체 훑기");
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
    }

    // ── 기록 — 수정안 비교 ──────────────────────────────────────────────────────────

    /**
     * 실행 계획에서 나온 전체 훑기·전체 정렬 문장에 인덱스 고정(D-071 의 방식 — 통계에 기대지 않는다)을 넣은 변형을 같은 DB·같은 값으로 잰다.
     * 앱 코드는 바꾸지 않는다(수정은 backend 카드 — 결함 보고). 새 인덱스 후보는 측정 DB 가 아니라 결정성 확인용 DB 에서 본다
     * ({@link #seedLoadIsDeterministic}).
     */
    @Test
    @Order(5)
    void recordsFixCandidatesForTheScansFoundInThePlans() {
        report.table("기록 — 수정안 비교: 전체 훑기·전체 정렬이 나온 문장 vs 인덱스를 고정한 변형 (같은 DB·같은 값, ANALYZE)",
                "문장 (요청)", "변형", "접근 (별칭 type/key rows→r_rows)", "filesort", "temporary", "ANALYZE ms (3회 중 최소)");
        countsStatement = statement(plans.capture(() -> m.get("/api/v1/projects").expect(200)), "AS group_key",
                "t.project_id IN");
        compare("Project.taskCounts 집계 — listProjects (JdbcTaskQueryRepository.countsByProject)", countsStatement,
                "FROM tasks t", "FORCE INDEX (ix_tasks__project_id_archived_at_due_date)");
        String links = statement(plans.capture(() -> m.get(TaskApi.boardPath(p101.toString())).expect(200)),
                "FROM milestone_tasks mt");
        compare("Task 의 마일스톤 — getBoard P101, 응답 Task 2,000개 (milestone 의 연결 조회)", links, "FROM milestone_tasks mt",
                "FORCE INDEX (PRIMARY)");
        String page = statement(plans.capture(() -> m.get(TaskApi.tasksPath(p101.toString()) + "?size=20").expect(200)),
                "ORDER BY t.created_at DESC, t.id DESC LIMIT");
        compare("리스트 page 0 기본 정렬 — listTasks P101 size=20 (Q12, JdbcTaskQueryRepository.page)", page, "FROM tasks t",
                "FORCE INDEX (ix_tasks__project_id_archived_at_created_at)");
    }

    private void compare(String label, String sql, String anchor, String hint) {
        List<String> variants = List.of(sql, QueryPlans.withHint(sql, anchor, hint));
        for (int i = 0; i < variants.size(); i++) {
            String variant = variants.get(i);
            Plan plan = plans.plan(variant);
            double best = IntStream.range(0, 3).mapToDouble(run -> plans.analyzedMillis(variant)).min().orElseThrow();
            report.row(label, i == 0 ? "앱 그대로" : hint, access(plan), plan.filesort() ? "예" : "아니오",
                    plan.temporary() ? "예" : "아니오", String.format(Locale.ROOT, "%.2f", best));
        }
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
    @Order(6)
    void recordsTheCycleCheckThresholdAtRepresentativeScale() throws ReflectiveOperationException {
        int threshold = stepwiseLevels();
        report.table("기록 — 순환 판정 문턱 " + threshold + " 재확인 (D-072 — 대표 규모 그래프에서 addTaskDependency 순환 거부 422,"
                        + " 쓰기 없음)", "프로젝트", "간선 · 간선 있는 Task", "단계 수 분포 (Task 마다 후행 너비 우선 — p50 / p95 / 최대)",
                "문턱 넘는 Task", "사례", "판정 문장 (단계 + 전체)", "회수", "p50 ms", "p95 ms", "최대 ms",
                "시작 · load 1분 전→후");
        cycleCase(p101, m, "활성 2,500 (P101)", threshold);
        cycleCase(p102, b, "활성 2,000 (P102)", threshold);
    }

    // ── 기록 — 마감 작업 (P6-S-02 수정 전 기준선) ─────────────────────────────────────

    @Test
    @Order(7)
    void recordsTheDueReminderJobBaselineBeforeTheP6S02Fix() throws Exception {
        report.table("기록 — 마감 작업 1회 실행 (DueReminderService.run — P6-S-02 수정 전 기준선, 대표 규모)", "실행", "청크",
                "후보", "새 알림", "실패 청크", "SQL 문장", "후보 조회 문장", "시간 ms", "load 1분 전→후");
        Instant now = clock.instant();
        for (int run = 1; run <= 3; run++) {
            LoadAverage.Wait wait = LoadAverage.awaitQuiet();
            System.gc();
            long started = System.nanoTime();
            SqlStatementCounter.Measured<DueReminderRun> measured = SqlStatementCounter.measure(() -> dueReminders.run(now));
            double millis = (System.nanoTime() - started) / 1e6;
            DueReminderRun result = measured.result();
            long candidateStatements = measured.statements().stream().filter(sql -> sql.contains("FORCE INDEX")).count();
            report.row(run == 1 ? "첫 실행 (같은 시각)" : run + "번째 (같은 시각 — 새 알림 0)", result.chunks(), result.candidates(),
                    result.created(), result.failedChunks(), measured.count(), candidateStatements,
                    PerformanceReport.ms(millis), String.format(Locale.ROOT, "%.2f→%.2f", wait.after().one(),
                            LoadAverage.read().one()));
            assertThat(result.failedChunks()).as("마감 작업 실패 청크").isZero();
            if (run > 1) {
                assertThat(result.created()).as("같은 시각 재실행은 새 알림이 없다(dedupe)").isZero();
            }
        }
        List<String> statements = plans.capture(() -> dueReminders.run(now));
        List<String> candidates = statements.stream().filter(sql -> sql.contains("FORCE INDEX")).toList();
        assertThat(candidates).as("후보 조회 문장").isNotEmpty();
        explain.table("마감 작업 — 후보 조회 (JdbcTaskQueryRepository.dueCandidates)", "문장", "SQL", "id", "select_type", "table",
                "type", "key", "rows", "r_rows", "Extra");
        int index = 0;
        for (String sql : List.of(candidates.getFirst(), candidates.getLast())) {
            index++;
            Plan plan = plans.plan(sql);
            plan.rows().forEach(row -> explain.row(candidates.indexOf(sql) + 1 + "/" + candidates.size(),
                    QueryPlans.abbreviate(sql, 400), row.id(), row.selectType(), row.table(), row.type(), row.key(),
                    row.rows(), row.actualRows(), row.extra()));
            planSummary.add("마감 작업 후보 조회 " + (index == 1 ? "첫 청크" : "마지막 청크") + ": " + plan.taskAccess()
                    + (plan.temporary() ? " · Using temporary" : "") + (plan.filesort() ? " · Using filesort" : "")
                    + " — 청크마다 창 전체를 다시 읽어 정렬(P6-S-02)");
        }
    }

    // ── 기록 — 시드 결정성 ──────────────────────────────────────────────────────────

    /**
     * 같은 기준 날짜로 새 DB 에 다시 적재해 표 34개의 행 수·검사합을 측정 DB 의 적재 직후 값과 비교한다. 그 DB 는 버리기 전에 집계 문장의
     * 덮는 인덱스 후보(V10 제안 — Queen 승인 전이라 마이그레이션이 아니다)를 만들어 계획을 본다 — 측정 DB 의 스키마는 그대로 둔다.
     */
    @Test
    @Order(8)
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
            if (countsStatement != null) {
                recordCoveringIndexCandidate(twin.name);
            }
            soft.assertAll();
        } finally {
            RepresentativeSeedDatabase.drop(RepresentativeSeedDatabase.TWIN);
        }
    }

    /** V10 후보 — 집계 판정식의 열을 모두 덮는 인덱스. 다시 적재한 DB 에만 만들고 그 DB 와 함께 지운다. */
    private void recordCoveringIndexCandidate(String twinName) throws SQLException {
        String index = "ix_tasks__project_id_archived_at_status_category_due_date";
        QueryPlans twinPlans = new QueryPlans(twinName);
        Plan before = twinPlans.plan(countsStatement);
        double beforeMillis = IntStream.range(0, 3).mapToDouble(i -> twinPlans.analyzedMillis(countsStatement)).min().orElseThrow();
        try (Connection root = RepresentativeSeedDatabase.rootOn(twinName); Statement admin = root.createStatement()) {
            admin.execute("CREATE INDEX " + index + " ON tasks (project_id, archived_at, status_category, due_date)");
            admin.execute("ANALYZE TABLE tasks");
        }
        Plan after = twinPlans.plan(countsStatement);
        double afterMillis = IntStream.range(0, 3).mapToDouble(i -> twinPlans.analyzedMillis(countsStatement)).min().orElseThrow();
        report.table("기록 — V10 후보 인덱스 " + index + " (project_id, archived_at, status_category, due_date) — 다시 적재한 DB 에서만,"
                        + " listProjects 집계 문장 그대로", "DB", "인덱스", "접근 (별칭 type/key rows→r_rows)", "filesort", "temporary",
                "ANALYZE ms (3회 중 최소)");
        report.row(twinName, "없음 (V1~V9)", access(before), before.filesort() ? "예" : "아니오", before.temporary() ? "예" : "아니오",
                String.format(Locale.ROOT, "%.2f", beforeMillis));
        report.row(twinName, "후보 추가", access(after), after.filesort() ? "예" : "아니오", after.temporary() ? "예" : "아니오",
                String.format(Locale.ROOT, "%.2f", afterMillis));
        planSummary.add("V10 후보(" + index + "): listProjects 집계가 " + before.taskAccess() + " → " + after.taskAccess()
                + " (다시 적재한 DB — 측정 DB 스키마는 V1~V9 그대로)");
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

    // ── 실행 계획 ───────────────────────────────────────────────────────────────────

    private void explainRequest(String label, HttpBrowser browser, String path) {
        List<String> statements = plans.capture(() -> browser.get(path).expect(200));
        explain.table(label + " — " + path, "#", "SQL (공백 줄임, 앞 400자)", "id", "select_type", "table", "type", "key", "rows",
                "r_rows", "Extra");
        List<String> taskAccess = new ArrayList<>();
        List<String> fullTaskScans = new ArrayList<>();
        List<String> largeScans = new ArrayList<>();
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
            plan.largeFullScans().forEach(row -> largeScans.add(number + row.table() + " rows " + row.rows()));
        }
        report.row(label, statements.size(), taskAccess.isEmpty() ? "-" : String.join("<br>", taskAccess),
                filesort ? "예" : "아니오", temporary ? "예" : "아니오", fullTaskScans.isEmpty() ? "없음" : String.join(", ", fullTaskScans),
                largeScans.isEmpty() ? "없음" : String.join(", ", largeScans));
        if (!fullTaskScans.isEmpty()) {
            planSummary.add("**tasks 전체 훑기** — " + label + ": " + String.join(", ", fullTaskScans));
        }
        if (!largeScans.isEmpty()) {
            planSummary.add("**1,000행 넘는 전체 훑기(표 ALL·인덱스 index)** — " + label + ": " + String.join(", ", largeScans));
        }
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
        return values.stream().map(value -> "?").collect(Collectors.joining(", "));
    }

    private static Object[] prepend(Object first, java.util.Collection<?> rest) {
        List<Object> all = new ArrayList<>();
        all.add(first);
        all.addAll(rest);
        return all.toArray();
    }

    private static double seconds(Duration duration) {
        return duration.toNanos() / 1e9;
    }
}
