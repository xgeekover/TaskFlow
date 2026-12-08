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
import org.springframework.core.env.Environment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.json.JsonMapper;

/**
 * NFR-121 ~ NFR-123 — <b>대표 규모 시드</b>({@code database/seed/representative-seed.sql}) 위의 조회 성능 (P7-T03 1·2단계 · P8-T09 1단계,
 * 테스트 전략 §12, D-081·D-084·D-087·D-098).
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
 * (대표 400 · 활성 2,500, size 20·100, 활성 2,500 의 마지막 페이지 — Q12 고정의 가장 큰 OFFSET, 필터+정렬, 제목 검색 Q3b 흔한 말·없는 말), {@code getTask}(서로 다른 Task 220개를 돌아가며),
 * {@code listProjects}, {@code listNotifications}(전체·미읽음), <b>대시보드 4 오퍼레이션</b>(2단계 — {@code getDashboardOverview} 범위 없음·
 * {@code workspaceId}, {@code listMyTasks} 기본·{@code dueSoon}·범주 없음·정렬 변형·size 20·100, {@code listOverdueTasks} 기본·size 100·
 * "내 담당만", {@code getProjectDashboard} 활성 2,500·대표 400·활성 2,000). NFR-123 &lt; 1,000 ms — 활성 2,000·2,500 의 {@code getBoard}·
 * {@code getTimeline}(2,500 은 {@code truncated} · 열 {@code taskCount} = 실제 수). 응답마다 내용을 시드에서 따로 계산한 값과 맞춘다
 * (대시보드는 {@link DashboardOracle} — 원시 행을 Java 로 센 기대값, 앱의 SQL 을 다시 쓰지 않는다).
 *
 * <p><b>기록</b>: 실행 계획(앱이 보낸 SQL 의 ANALYZE — {@link QueryPlans}; 대시보드 SQL 은 {@code tasks} 전체 훑기·전역 인덱스 범위·고정한
 * 인덱스의 실제 사용을 본다), 수정안 비교(이미 고정한 문장은 "힌트를 뺀 변형 = 고정 전" 과, 고정하지 않은 문장은 "힌트를 넣은 후보" 와 —
 * 앱 코드는 그대로, 덮는 인덱스 후보는 결정성 확인용 DB 에서만), 순환 판정 문턱 32 의 대표 규모 재확인(D-072 — 권고만), 마감 작업 1회 실행
 * 시간·문장 수(P6-S-02 수정 뒤 — 1단계 기준선과 나란히, 새 알림 수는 따로 센 기대값과), 시드 결정성(두 번째 DB 에 다시 적재 → 표 36개의 행
 * 수·검사합 비교), 접근 프로젝트 수 축(P7-S-04 — 워크스페이스 OWNER 가 1,000·5,000·10,000 프로젝트에 접근, 판정 아님 —
 * {@link AccessAxisFixture}, 측정 DB 에 시드 뒤 더하므로 조회 측정의 마지막). 그 뒤 P8-T09 1단계: 덮는 인덱스 후보의 쓰기 비용·읽기 영향
 * (측정 DB 에만 만들었다 지운다 — {@link CoveringIndexCandidate}), 토큰 상한 근처 트리 값의 보존량(P8-FIX-B3 R5 — {@link TokenLimitRetention}).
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
    /** 덮는 인덱스 후보(D-087 보류) — 집계 판정식의 열을 모두 덮는 인덱스. 결정성 확인용 DB 에만 만든다. */
    private static final String CANDIDATE_INDEX = "ix_tasks__project_id_archived_at_status_category_due_date";

    /** 마감 작업 1단계 기준선(P6-S-02 수정 전 — D-084, 작업자 실행 B `cb8e7d1`). */
    private static final int BASELINE_CHUNKS = 3;
    private static final int BASELINE_CANDIDATES = 1_241;
    private static final int BASELINE_CREATED = 928;
    private static final int BASELINE_STATEMENTS = 9;
    private static final int BASELINE_CANDIDATE_STATEMENTS = 3;
    /** D-087 (카테고리, 마감일) 쌍 키셋의 대표 규모 기록(P7-T03 2단계 A·B — testing-strategy §12) — P8-T08 ② 전. */
    private static final int PAIR_KEYSET_STATEMENTS = 34;
    private static final int PAIR_KEYSET_CANDIDATE_STATEMENTS = 28;
    /** 마감 후보 조회 문장의 표지 — {@code JdbcTaskQueryRepository.dueCandidatesSql} 의 FROM 절(같은 글자, 공백만 줄임). */
    private static final String DUE_CANDIDATE_FROM =
            "FROM tasks t FORCE INDEX (ix_tasks__archived_at_status_category_due_date)";
    /** 리스트 기본 정렬의 고정(P8-T08 ①, Q12 — {@code JdbcTaskQueryRepository.LIST_DEFAULT_SORT_INDEX} 와 같은 글자). */
    private static final String LIST_DEFAULT_SORT_HINT = "FORCE INDEX (ix_tasks__project_id_archived_at_created_at)";
    /** 상태별 개수의 고정(P8-FIX-B13 — {@code JdbcTaskQueryRepository.STATUS_SCOPE_INDEX} 와 같은 글자). */
    private static final String STATUS_SCOPE_HINT = "FORCE INDEX (ix_tasks__project_id_archived_at_status_id_position)";
    /**
     * P8-FIX-B13 (DEF-20261120-01) 의 결정적 가드 — 문장 글자(공백 줄임)의 고정 표지. 리스트 개수({@code pageCountSql})·보드 열 개수
     * ({@code boardCountSql})·상태 사용 수·프로젝트 대시보드 (상태, 담당자) 집계. 통계가 우연히 맞는 계획을 골라도 힌트가 빠지면 빨강.
     */
    private static final String LIST_COUNT_PINNED = "SELECT COUNT(*) FROM tasks t " + LIST_DEFAULT_SORT_HINT + " WHERE";
    /** 리스트 개수 문장의 모양 — 힌트가 있든 없든({@code pageCountSql}). 그 문장의 번호로 고정 사용을 본다(P8-FIX-B14 ⑦). */
    private static final String LIST_COUNT_STATEMENT = "SELECT COUNT(*) FROM tasks t ";
    private static final String BOARD_COUNT_PINNED = "SELECT t.status_id, COUNT(*) AS task_count FROM tasks t "
            + STATUS_SCOPE_HINT + " WHERE";
    private static final String STATUS_USAGE_PINNED = "SELECT status_id, COUNT(*) AS task_count FROM tasks "
            + STATUS_SCOPE_HINT + " WHERE";
    private static final String STATUS_ASSIGNEE_PINNED = "FROM tasks t " + LIST_DEFAULT_SORT_HINT
            + " LEFT JOIN users au ON au.id = t.assignee_id";
    /**
     * WBS-07 의 고정 표지(D-130·D-131 — 문장 글자, 공백 줄임): 골격 문장({@code JdbcTaskQueryRepository.SKELETON_SQL} — 프로젝트 범위 읽기
     * 응답마다 정확히 하나 — 일반 로그의 문장이라 값이 들어 있어 앞부분과 끝으로 본다), 타임라인의 "id 만 거른 문장"({@code timelineIdsSql} — 리스트 개수와 같은 고정)과 창의 행 문장({@code summariesByIds}
     * — 기본 키 고정).
     */
    private static final String SKELETON_PINNED = "SELECT id, parent_task_id, wbs_position, status_category FROM tasks"
            + " FORCE INDEX (ix_tasks__project_id_archived_at_parent_task_id_wbs_position) WHERE project_id = ";
    private static final String TIMELINE_IDS_PINNED = "SELECT t.id FROM tasks t " + LIST_DEFAULT_SORT_HINT + " WHERE";
    private static final String TIMELINE_WINDOW_PINNED = "FROM tasks t FORCE INDEX (PRIMARY)";
    /** 골격 문장을 내는 1단계 요청의 표지 앞부분(프로젝트 범위 읽기 — 리스트·보드·타임라인·상세). */
    private static final List<String> SKELETON_REQUESTS = List.of("listTasks ", "getBoard ", "getTimeline ", "getTask");
    /** Order 6 의 프로젝트 대시보드 요청 표지의 앞부분 — 그 계획을 이름으로 고른다(P8-FIX-B14 ⑦). */
    private static final String PROJECT_DASHBOARD_LABEL = "getProjectDashboard ";
    /** 고정 후보(P8-FIX-B13 — 프로젝트로 시작하는 기존 인덱스, 새 인덱스 없음 D-099): 안정 실행이 고른 부모 인덱스와 (project_id, archived_at, …) 셋. */
    private static final List<String> PROJECT_PREFIXED_CANDIDATES = List.of(
            "FORCE INDEX (ix_tasks__project_id_parent_task_id_wbs_position)", PROJECT_SCOPE_HINT, LIST_DEFAULT_SORT_HINT,
            STATUS_SCOPE_HINT);
    /** 내 업무 항목의 후보(F3) — 프로젝트 범위 둘(A·B ↔ Queen 이 오간 것) + 담당자 인덱스. */
    private static final List<String> MY_TASKS_CANDIDATES = List.of(PROJECT_SCOPE_HINT, STATUS_SCOPE_HINT,
            "FORCE INDEX (ix_tasks__assignee_id_archived_at_status_category_due_date)");

    /** 덮는 인덱스 후보(P8-T09 1단계) — 읽기는 기록이라 회수를 줄인다(계획 비교가 주 증거). 묶음 쓰기 문장은 단계마다 이만큼(중앙값). */
    private static final int CANDIDATE_READ_WARMUP = 10;
    private static final int CANDIDATE_READ_RUNS = 100;
    private static final int CANDIDATE_BULK_REPEATS = 5;
    /**
     * 토큰 상한 보존량(P8-FIX-B3 R5)의 동시 요청 수. 1단계의 둘째 열(낮춘 상한 후보 20,000)은 P8-T21 ⑦ 로 설정된 상한과 같아져 뺐다(D-102 —
     * {@link #recordsTheHeapRetainedByATreeValueNearTheTokenLimit}).
     */
    private static final int RETENTION_CONCURRENCY = 16;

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

    @Autowired
    JsonMapper jsonMapper;

    @Autowired
    Environment environment;

    private RepresentativeSeedDatabase database;
    private QueryPlans plans;
    private PerformanceReport explain;
    private DashboardOracle oracle;
    private final List<String> planSummary = new ArrayList<>();
    /** 수정안 비교에서 잡은 문장(앱이 보낸 그대로) — 덮는 인덱스 후보 비교의 재료(이름 → SQL). */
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
        report = new PerformanceReport(getClass().getSimpleName(), "대표 규모 성능 — NFR-121·122·123 (P7-T03 1·2단계 · P8-T09 1·2단계)");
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
        checkTheSeedHierarchy();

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

    /**
     * 시드의 WBS 계층(WBS-13 — D-128·D-129·D-130): {@code representative-seed-check.sql} 의 계층 세 문장을 적재 직후의 측정 DB 에서 돌려
     * 모양을 시드 줄에 남기고, 규칙마다 위반 0(깊이 0..4·순환 없음[재진술]·같은 프로젝트 부모[재진술]·보관된 부모 아래 활성 자식 없음·자식
     * 200·자손 1,999·3단계 이상 프로젝트의 조상–자손 의존성 없음(D-131 — WBS-13 리뷰 R4)·{@code wbs_position} 순위 — 9줄)과 요약 날짜
     * 집계 일치 0행을 단언한다 — 아래 쓰기 측정(Order 12 의 보관·복원)이 날짜를 바꾸지 않는 전제다. 모양도 단언한다(WBS-13 리뷰 R5 —
     * {@code testing-strategy.md} 의 시드 계층): 3단계 프로젝트 6·5단계 프로젝트 2, 깊이 4 에 닿는 뿌리 1개 이상(그 프로젝트 수 = 5단계
     * 프로젝트 수).
     */
    private void checkTheSeedHierarchy() {
        RepresentativeSeedDatabase.HierarchyCheck hierarchy = RepresentativeSeedDatabase.hierarchyCheck(database.name);
        hierarchy.stats().forEach((name, value) -> report.seed("계층 (representative-seed-check.sql ①): " + name + " = " + value));
        report.seed("계층 규칙 위반 수 (②): " + hierarchy.violations().entrySet().stream()
                .map(entry -> entry.getKey() + " " + entry.getValue()).collect(Collectors.joining(" · "))
                + " — 요약 날짜 집계 어긋남 (③) " + hierarchy.rollupViolations().size() + "행");
        assertThat(hierarchy.stats()).as("계층 모양 문장(①)을 읽었다").isNotEmpty();
        assertThat(hierarchy.violations()).as("계층 규칙(②) 아홉 줄을 읽었다").hasSize(9);
        SoftAssertions soft = new SoftAssertions();
        Map<Integer, Long> levels = hierarchy.projectsByLevels();
        soft.assertThat(levels).as("단계 수 → 프로젝트 수 (①) — 3단계 6").containsEntry(3, 6L);
        soft.assertThat(levels).as("단계 수 → 프로젝트 수 (①) — 5단계 2").containsEntry(5, 2L);
        soft.assertThat(levels.keySet()).as("단계 수는 1..5 (①)").allSatisfy(level -> assertThat(level).isBetween(1, 5));
        long[] depth4 = hierarchy.depth4RootsAndProjects();
        soft.assertThat(depth4[0]).as("깊이 4 에 닿는 뿌리 (①)").isPositive();
        soft.assertThat(depth4[1]).as("깊이 4 에 닿는 트리의 프로젝트 수 = 5단계 프로젝트 수 (①)").isEqualTo(levels.get(5));
        hierarchy.violations().forEach((rule, violations) -> soft.assertThat(violations).as("계층 규칙 위반 — %s", rule).isZero());
        soft.assertThat(hierarchy.rollupViolations()).as("요약 날짜 = 자식 집계 (D-129 — ③ 0행)").isEmpty();
        soft.assertAll();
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
        // 마지막 페이지(D-098 → P8-T09): Q12 고정(P8-T08 ①)은 인덱스 역방향으로 OFFSET + LIMIT 건을 읽는다 — 가장 먼 페이지가 최악이다.
        List<UUID> defaultOrder = listDefaultOrder(p101);
        for (int size : new int[] {20, 100}) {
            int last = lastPage(p101, size);
            Sample tail = measure("listTasks size=" + size + " 마지막 페이지 page=" + last + " (Q12 고정 — OFFSET "
                    + PerformanceReport.number((long) last * size) + ")", WARMUP, RUNS, 200,
                    i -> m.get(tasks + "?size=" + size + "&page=" + last));
            record("활성 2,500 (P101)", tail, verdict(tail, NFR_122_P95_MS), checkPage(tail.last(), active,
                    (int) (active - (long) last * size)) + "; " + checkPageIds(tail.last(), defaultOrder, last, size));
            samples.add(tail);
        }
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
        List<RequestPlan> listDefault = new ArrayList<>();
        List<RequestPlan> firstStage = new ArrayList<>();
        listDefault.add(explainRequest("listTasks P103 size=20 (Q12 기본 정렬 — 고정)", m, t103 + "?size=20"));
        firstStage.add(explainRequest("listTasks P103 q=" + SEARCH_COMMON + " (Q3b)", m, t103 + "?" + Q_COMMON + "&size=20"));
        listDefault.add(explainRequest("listTasks P101 size=20 (Q12 — 고정)", m, t101 + "?size=20"));
        listDefault.add(explainRequest("listTasks P101 size=20 마지막 페이지 page=" + lastPage(p101, 20) + " (Q12 — 고정)", m,
                t101 + "?size=20&page=" + lastPage(p101, 20)));
        firstStage.add(explainRequest("listTasks P101 상태 분류 + 우선순위 + sort=priority,desc&dueDate,asc", m,
                t101 + "?statusCategory=NOT_STARTED&statusCategory=IN_PROGRESS&priority=HIGH&priority=URGENT"
                        + "&sort=priority,desc&sort=dueDate,asc&size=100"));
        firstStage.add(explainRequest("listTasks P101 q=" + SEARCH_COMMON + " (Q3b)", m, t101 + "?" + Q_COMMON + "&size=20"));
        firstStage.add(explainRequest("listTasks P101 q=" + SEARCH_RARE + " (Q3b 일치 없음)", m, t101 + "?" + Q_RARE + "&size=20"));
        List<RequestPlan> listFiltered = List.copyOf(firstStage); // 필터가 있는 listTasks 4 요청(P103 q · P101 필터·q 둘)
        RequestPlan board = explainRequest("getBoard P101 (Q13 기본 정렬)", m, TaskApi.boardPath(p101.toString()));
        firstStage.add(board);
        firstStage.add(explainRequest("getTimeline P101", m, TaskApi.timelinePath(p101.toString())));
        firstStage.add(explainRequest("getTask", m, TaskApi.taskPath(detailTargets(1).getFirst().toString())));
        firstStage.add(explainRequest("listProjects", m, "/api/v1/projects"));
        firstStage.add(explainRequest("listNotifications", m, "/api/v1/notifications"));
        firstStage.add(explainRequest("listNotifications unreadOnly=true", m, "/api/v1/notifications?unreadOnly=true"));
        firstStage.addAll(listDefault);
        // 가드(P8-T08 ① 뒤): 리스트 기본 정렬 페이지는 D-051 인덱스를 고정하고 계획이 그것을 쓴다(개수 문장 밖의 문장 — 개수 문장도 같은
        // 인덱스를 고정하므로 그 번호는 빼고 본다, P8-FIX-B15 — usesQ12Pin) · 1단계 요청 전부 — 앱이 고정한 인덱스를 계획이 쓴다(어기면 빨강).
        SoftAssertions.assertSoftly(soft -> {
            listDefault.forEach(plan -> soft.assertThat(usesQ12Pin(plan))
                    .as(plan.label() + " — Q12 고정 (P8-T08 ①) — 개수 문장 밖 (P8-FIX-B15)").isTrue());
            firstStage.forEach(plan -> soft.assertThat(plan.forcedMismatches())
                    .as(plan.label() + " — 고정한 인덱스(FORCE INDEX)를 계획이 쓴다").isEmpty());
        });
        // 가드(P8-FIX-B13 — DEF-20261120-01: 고정하지 않은 개수 문장이 통계 표본에 따라 전체 훑기로 뒤집혔다): 1단계 요청 전부 tasks 전체
        // 훑기 없음(대시보드 요청과 같은 단언) · listTasks 7 요청의 개수 문장은 힌트 글자(결정적 — 계획이 우연히 맞아도 힌트가 빠지면 빨강)와
        // 그 인덱스 사용 · 보드의 상태별 개수 둘도 힌트 글자. 대시보드 단언과 한 묶음으로 메서드 끝에서 보고한다(여기서 빨강이어도 대시보드
        // 요청의 계획을 기록하고 단언한다). 개수 문장은 모양({@code LIST_COUNT_STATEMENT})으로 찾아 <b>그 문장 번호</b>의 고정 사용을 본다
        // (P8-FIX-B14 ⑦ — 리뷰 B13 R6 (b)): 기본 정렬 세 요청은 Q12 항목 문장도 같은 인덱스를 고정하므로, "그 인덱스를 쓰는 문장이 있다" 는
        // 개수 문장이 다른 인덱스를 써도 맞는다.
        List<RequestPlan> listRequests = new ArrayList<>(listFiltered);
        listRequests.addAll(listDefault);
        SoftAssertions guard = new SoftAssertions();
        {
            SoftAssertions soft = guard;
            firstStage.forEach(plan -> soft.assertThat(plan.fullTaskScans())
                    .as(plan.label() + " — tasks 전체 훑기(type=ALL)").isEmpty());
            listRequests.forEach(plan -> {
                soft.assertThat(plan.compactSql()).as(plan.label() + " — 개수 문장의 고정 글자 (P8-FIX-B13)")
                        .anyMatch(sql -> sql.startsWith(LIST_COUNT_PINNED));
                List<Integer> counts = statementNumbers(plan, LIST_COUNT_STATEMENT);
                // 개수 문장이 꼭 하나 — 아래 번호별 단언이 빈 목록으로 지나가지 않게(모양이 바뀌면 0개라 빨강 — P8-FIX-B15 ③ 가드로 확인).
                soft.assertThat(counts.size()).as(plan.label() + " — 개수 문장(" + LIST_COUNT_STATEMENT + "…) 하나 (P8-FIX-B14)")
                        .isEqualTo(1);
                counts.forEach(number -> soft.assertThat(plan.forced())
                        .as(plan.label() + " — 개수 문장 #" + number + " 이 고정한 인덱스를 쓴다 (P8-FIX-B13·B14)")
                        .contains("#" + number + " t ix_tasks__project_id_archived_at_created_at ✓"));
            });
            soft.assertThat(board.compactSql()).as(board.label() + " — 보드 열 개수의 고정 글자 (P8-FIX-B13)")
                    .anyMatch(sql -> sql.startsWith(BOARD_COUNT_PINNED));
            soft.assertThat(board.compactSql()).as(board.label() + " — 상태 사용 수의 고정 글자 (P8-FIX-B13)")
                    .anyMatch(sql -> sql.startsWith(STATUS_USAGE_PINNED));
            // 가드(WBS-07 — D-130): 프로젝트 범위 읽기 요청마다 골격 문장이 정확히 하나(고정 글자 — 결정적), 타임라인은 id 문장·창 문장의 고정 글자.
            firstStage.stream().filter(plan -> SKELETON_REQUESTS.stream().anyMatch(plan.label()::startsWith)).forEach(plan -> soft
                    .assertThat(plan.compactSql().stream().filter(sql -> sql.startsWith(SKELETON_PINNED)
                            && sql.endsWith(" AND archived_at IS NULL")).count())
                    .as(plan.label() + " — 골격 문장의 고정 글자 정확히 하나 (WBS-07, D-130)").isEqualTo(1));
            firstStage.stream().filter(plan -> plan.label().startsWith("getTimeline ")).forEach(plan -> {
                soft.assertThat(plan.compactSql()).as(plan.label() + " — id 만 거른 문장의 고정 글자 (WBS-07, D-130)")
                        .anyMatch(sql -> sql.startsWith(TIMELINE_IDS_PINNED));
                soft.assertThat(plan.compactSql()).as(plan.label() + " — 창의 행 문장의 고정 글자 (WBS-07)")
                        .anyMatch(sql -> sql.contains(TIMELINE_WINDOW_PINNED));
            });
        }
        // 개수 고정 글자는 센 값이다(P8-FIX-B14 ⑤ — 리뷰 B13 R4: 빨강인 실행의 기록이 "모두" 라고 쓰지 않게).
        long pinnedListCounts = listRequests.stream()
                .filter(plan -> plan.compactSql().stream().anyMatch(sql -> sql.startsWith(LIST_COUNT_PINNED))).count();
        // Q12 고정 사용도 센 값이다(P8-FIX-B15 ⑥ — 리뷰 B14 R6): 개수 문장 밖의 문장이 그 인덱스를 고정하고 계획이 쓴 요청 수.
        long q12PinnedRequests = listDefault.stream().filter(RepresentativeScalePerformanceTest::usesQ12Pin).count();
        planSummary.add(String.format(Locale.ROOT, "1단계 요청 계획(요청 %d · SELECT %d): tasks 전체 훑기 %d · 고정한 인덱스 %d 곳 중"
                        + " 실제로 쓰지 않은 것 %d · 리스트 기본 정렬 Q12 고정 사용 %d/%d 요청 (P8-T08 ①) · listTasks 개수 고정 글자"
                        + " %d/%d 요청 (P8-FIX-B13)", firstStage.size(),
                firstStage.stream().mapToInt(RequestPlan::statements).sum(),
                firstStage.stream().mapToInt(plan -> plan.fullTaskScans().size()).sum(),
                firstStage.stream().mapToLong(plan -> plan.forced().size()).sum(),
                firstStage.stream().mapToInt(plan -> plan.forcedMismatches().size()).sum(), q12PinnedRequests,
                listDefault.size(), pinnedListCounts, listRequests.size()));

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
        dashboard.add(explainRequest(PROJECT_DASHBOARD_LABEL + "P101 (활성 2,500)", m,
                DashboardApi.projectDashboardPath(p101.toString())));
        dashboard.add(explainRequest(PROJECT_DASHBOARD_LABEL + "P103 (대표 400)", m, DashboardApi.projectDashboardPath(p103.toString())));

        long forcedStatements = dashboard.stream().mapToLong(plan -> plan.forced().size()).sum();
        planSummary.add(String.format(Locale.ROOT, "대시보드 SQL 계획(요청 %d · SELECT %d): tasks 전체 훑기 %d · 1,000행 넘는 전체 훑기 %d ·"
                        + " 전역 인덱스 범위 %d · 고정한 인덱스 %d 곳 중 실제로 쓰지 않은 것 %d",
                dashboard.size(), dashboard.stream().mapToInt(RequestPlan::statements).sum(),
                dashboard.stream().mapToInt(plan -> plan.fullTaskScans().size()).sum(),
                dashboard.stream().mapToInt(plan -> plan.largeScans().size()).sum(),
                dashboard.stream().mapToInt(plan -> plan.globalRanges().size()).sum(), forcedStatements,
                dashboard.stream().mapToInt(plan -> plan.forcedMismatches().size()).sum()));
        // 프로젝트 대시보드 두 요청은 이름(요청 표지)으로 고른다 — 요청 순서에 기대지 않는다(P8-FIX-B14 ⑦ — 리뷰 B13 R6 (a)).
        List<RequestPlan> projectDashboards = dashboard.stream()
                .filter(plan -> plan.label().startsWith(PROJECT_DASHBOARD_LABEL)).toList();
        {
            SoftAssertions soft = guard;
            dashboard.forEach(plan -> {
                soft.assertThat(plan.fullTaskScans()).as(plan.label() + " — tasks 전체 훑기(type=ALL)").isEmpty();
                soft.assertThat(plan.forcedMismatches()).as(plan.label() + " — 고정한 인덱스(FORCE INDEX, D-087)를 계획이 쓴다")
                        .isEmpty();
            });
            soft.assertThat(projectDashboards.size()).as(PROJECT_DASHBOARD_LABEL + "요청 둘 — 이름으로 고름 (P8-FIX-B14)")
                    .isEqualTo(2);
            // 가드(P8-FIX-B13 — DEF-20261120-01 의 그 문장): (상태, 담당자) 집계의 고정 글자 — 결정적.
            projectDashboards.forEach(plan -> soft.assertThat(plan.compactSql())
                    .as(plan.label() + " — (상태, 담당자) 집계의 고정 글자 (P8-FIX-B13)")
                    .anyMatch(sql -> sql.contains(STATUS_ASSIGNEE_PINNED)));
        }
        guard.assertAll();
    }

    // ── 기록 — 수정안 비교 ──────────────────────────────────────────────────────────

    /**
     * 같은 DB·같은 값으로 문장의 변형을 잰다(앱 코드는 그대로 — 수정은 backend 카드, 새 인덱스는 결정성 확인용 DB 에서만 —
     * {@link #seedLoadIsDeterministic}). 앱이 <b>이미 고정한</b> 문장(D-087)은 힌트를 뺀 변형(= 고정 전, 옵티마이저가 통계로 고른 계획)과
     * 비교해 고정이 무엇을 막는지 남기고, <b>고정하지 않은</b> 문장은 인덱스를 고정한 후보와 비교한다(내 업무 개수 — D-087 이 고정하지 않음).
     * Q12 리스트 기본 정렬은 P8-T08 ① 로 고정됐다 — page 0 과 마지막 페이지(OFFSET 이 가장 큰 곳, D-098 → P8-T09)를 "고정 ↔ 힌트 뺌" 으로
     * 비교하고, 고정이 빠지면 빨강이다.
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
        assertThat(page).as("Q12 — 리스트 기본 정렬 page 0 은 D-051 인덱스로 고정 (P8-T08 ①)").contains(LIST_DEFAULT_SORT_HINT);
        compare("리스트 page 0 기본 정렬 — listTasks P101 size=20 (Q12 — P8-T08 ① 고정, JdbcTaskQueryRepository.pageItemsSql)", page,
                "FROM tasks t", LIST_DEFAULT_SORT_HINT);
        String lastPage = statement(plans.capture(() -> m.get(TaskApi.tasksPath(p101.toString()) + "?size=20&page="
                + lastPage(p101, 20)).expect(200)), "ORDER BY t.created_at DESC, t.id DESC LIMIT");
        assertThat(lastPage).as("Q12 — 마지막 페이지도 같은 고정 (P8-T08 ①)").contains(LIST_DEFAULT_SORT_HINT);
        compare("리스트 마지막 페이지 기본 정렬 — listTasks P101 size=20 page=" + lastPage(p101, 20) + " (Q12 고정 — OFFSET "
                + PerformanceReport.number(lastPage(p101, 20) * 20L) + ", D-098 → P8-T09)", lastPage, "FROM tasks t",
                LIST_DEFAULT_SORT_HINT);
        String lastPage100 = statement(plans.capture(() -> m.get(TaskApi.tasksPath(p101.toString()) + "?size=100&page="
                + lastPage(p101, 100)).expect(200)), "ORDER BY t.created_at DESC, t.id DESC LIMIT");
        assertThat(lastPage100).as("Q12 — size 100 마지막 페이지도 같은 고정 (P8-T08 ① — 1단계 리뷰 R1)")
                .contains(LIST_DEFAULT_SORT_HINT);
        compare("리스트 마지막 페이지 기본 정렬 — listTasks P101 size=100 page=" + lastPage(p101, 100) + " (Q12 고정 — OFFSET "
                + PerformanceReport.number(lastPage(p101, 100) * 100L) + ")", lastPage100, "FROM tasks t", LIST_DEFAULT_SORT_HINT);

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

        // P8-FIX-B13 (DEF-20261120-01): 고정 인덱스를 고른 근거 — 같은 문장에서 앱의 힌트를 빼고 프로젝트로 시작하는 기존 인덱스마다 고정한
        // 변형(F1·F2), 그리고 고정하지 않은 내 업무 항목의 후보(F3).
        String projectDashboard = DashboardApi.projectDashboardPath(p101.toString());
        compareCandidates("(상태, 담당자) 집계 — getProjectDashboard P101 (countsByStatusAndAssignee — DEF-20261120-01)",
                statement(plans.capture(() -> m.get(projectDashboard).expect(200)), "GROUP BY t.status_id, t.assignee_id"),
                LIST_DEFAULT_SORT_HINT, PROJECT_PREFIXED_CANDIDATES);
        String filtered = TaskApi.tasksPath(p101.toString()) + "?statusCategory=NOT_STARTED&statusCategory=IN_PROGRESS"
                + "&priority=HIGH&priority=URGENT&sort=priority,desc&sort=dueDate,asc&size=100";
        compareCandidates("리스트 개수 — listTasks P101 상태 분류 2 + 우선순위 2 (pageCountSql)",
                statement(plans.capture(() -> m.get(filtered).expect(200)), "SELECT COUNT(*) FROM tasks t", "t.priority IN"),
                LIST_DEFAULT_SORT_HINT, PROJECT_PREFIXED_CANDIDATES);
        String search = TaskApi.tasksPath(p101.toString()) + "?" + Q_COMMON + "&size=20";
        compareCandidates("리스트 개수 — listTasks P101 q=" + SEARCH_COMMON + " (pageCountSql)",
                statement(plans.capture(() -> m.get(search).expect(200)), "SELECT COUNT(*) FROM tasks t", "t.title LIKE"),
                LIST_DEFAULT_SORT_HINT, PROJECT_PREFIXED_CANDIDATES);
        compareCandidates("내 업무 항목 — listMyTasks 진행 전·중 size=20 (dashboardPage SELECT — 고정 안 함, F3)",
                statement(plans.capture(() -> m.get(DashboardApi.MY_TASKS + "?" + OPEN_FILTER).expect(200)),
                        "p.name AS project_name", "t.status_category IN"), null, MY_TASKS_CANDIDATES);
        compareCandidates("내 업무 항목 — listMyTasks 범주 필터 없음 size=100 (dashboardPage SELECT — 고정 안 함, F3)",
                statement(plans.capture(() -> m.get(DashboardApi.MY_TASKS + "?size=100").expect(200)),
                        "p.name AS project_name", "LIMIT"), null, MY_TASKS_CANDIDATES);
    }

    /**
     * 후보 인덱스 비교(P8-FIX-B13) — 앱의 힌트({@code appHint}, 없으면 {@code null})를 뺀 문장(옵티마이저 선택)과 후보마다
     * {@code FROM tasks t} 뒤에 고정한 변형을 같은 값으로 ANALYZE 한다(3회 중 최소 ms). 기록 — 단언은 Order 6(앱 문장의 계획·글자).
     */
    private void compareCandidates(String label, String sql, String appHint, List<String> candidates) {
        String base = appHint == null ? sql : QueryPlans.withoutHint(sql, appHint);
        Map<String, String> variants = new LinkedHashMap<>();
        variants.put(appHint == null ? "앱 그대로 (고정 안 함)" : "힌트 뺌 (옵티마이저 선택)", base);
        candidates.forEach(hint -> variants.put("+ " + hint + (hint.equals(appHint) ? " — 앱 그대로 (고정)" : ""),
                QueryPlans.withHint(base, "FROM tasks t", hint)));
        List<String> summary = new ArrayList<>();
        variants.forEach((name, variant) -> {
            Plan plan = plans.plan(variant);
            double best = IntStream.range(0, 3).mapToDouble(run -> plans.analyzedMillis(variant)).min().orElseThrow();
            report.row(label, name, access(plan), plan.filesort() ? "예" : "아니오", plan.temporary() ? "예" : "아니오",
                    String.format(Locale.ROOT, "%.2f", best));
            summary.add(name + " " + access(plan).replace("<br>", "; ") + String.format(Locale.ROOT, " (%.2f ms)", best));
        });
        planSummary.add("후보 인덱스 비교 (P8-FIX-B13) — " + label + ": " + String.join(" ↔ ", summary));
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
     * 마감 작업 1회 실행({@code DueReminderService.run} 직접 — 같은 시각 3번). P8-T08 ② 뒤에는 후보를 끝나지 않은 카테고리마다
     * {@code (due_date, id)} 키셋으로 읽는다({@code JdbcTaskQueryRepository.dueCandidatesSql} — 앞 두 열이 등호인 후보 인덱스의 한 범위,
     * 이어 읽기는 {@code (t.due_date > ? OR (t.due_date = ? AND t.id > ?))}) — 한 실행의 후보 조회 문장 수는 <b>꽉 찬 청크 수 + 2</b>(창의
     * 날짜 수와 무관 — 단언한다)이고, 청크마다 창 전체를 다시 읽어 정렬하지 않는다(정렬·임시 표 없음·고정 인덱스 사용 — 단언한다). 1단계(P6-S-02
     * 수정 전)와 D-087 (카테고리, 마감일) 쌍 키셋(P7-T03 2단계)을 같은 표에 기록값으로 둔다. 후보 수·새 알림 수는 원시 행으로 따로 센 기대값과
     * 맞춘다(만드는 알림 집합이 수정 전과 같아야 한다 — 1단계도 928).
     */
    @Test
    @Order(9)
    void recordsTheDueReminderJobAfterTheP6S02Fix() throws Exception {
        report.table("기록 — 마감 작업 1회 실행 (DueReminderService.run — P8-T08 ② 카테고리별 (due_date, id) 키셋 · 1단계 기준선(P6-S-02"
                        + " 수정 전)·D-087 쌍 키셋(P7-T03 2단계)과 나란히, 대표 규모)", "실행", "청크", "후보", "새 알림", "실패 청크",
                "SQL 문장", "후보 조회 문장", "시간 ms", "load 1분 전→후");
        report.row("1단계 기준선 — 첫 실행 (수정 전 · 작업자 실행 B · D-084 기록값)", BASELINE_CHUNKS,
                PerformanceReport.number(BASELINE_CANDIDATES), BASELINE_CREATED, 0, BASELINE_STATEMENTS,
                BASELINE_CANDIDATE_STATEMENTS, "64.6", "(1단계 B)");
        report.row("1단계 기준선 — 2·3번째 (수정 전 · 새 알림 0)", BASELINE_CHUNKS, PerformanceReport.number(BASELINE_CANDIDATES), 0,
                0, BASELINE_STATEMENTS, BASELINE_CANDIDATE_STATEMENTS, "41.1~42.9", "(1단계 B)");
        report.row("D-087 쌍 키셋 — 첫 실행 (P7-T03 2단계 A / B 기록값)", BASELINE_CHUNKS, PerformanceReport.number(BASELINE_CANDIDATES),
                BASELINE_CREATED, 0, PAIR_KEYSET_STATEMENTS, PAIR_KEYSET_CANDIDATE_STATEMENTS, "76.7 / 73.6", "(2단계 A·B)");
        report.row("D-087 쌍 키셋 — 2·3번째 (새 알림 0)", BASELINE_CHUNKS, PerformanceReport.number(BASELINE_CANDIDATES), 0, 0,
                PAIR_KEYSET_STATEMENTS, PAIR_KEYSET_CANDIDATE_STATEMENTS, "48.0~48.2 / 46.5~55.4", "(2단계 A·B)");
        Instant now = clock.instant();
        DueExpectation expected = dueExpectation(now);
        int expectedCandidateStatements = expected.candidates() / DueReminderService.CHUNK_SIZE + 2;
        List<Integer> statementCounts = new ArrayList<>();
        for (int run = 1; run <= 3; run++) {
            LoadAverage.Wait wait = LoadAverage.awaitQuiet();
            System.gc();
            long started = System.nanoTime();
            SqlStatementCounter.Measured<DueReminderRun> measured = SqlStatementCounter.measure(() -> dueReminders.run(now));
            double millis = (System.nanoTime() - started) / 1e6;
            DueReminderRun result = measured.result();
            long candidateStatements = measured.statements().stream().filter(sql -> sql.contains(DUE_CANDIDATE_FROM)).count();
            statementCounts.add(measured.count());
            report.row(run == 1 ? "P8-T08 ② — 첫 실행 (같은 시각)" : "P8-T08 ② — " + run + "번째 (같은 시각 — 새 알림 0)",
                    result.chunks(), PerformanceReport.number(result.candidates()), result.created(), result.failedChunks(),
                    measured.count(), candidateStatements, PerformanceReport.ms(millis), String.format(Locale.ROOT,
                            "%.2f→%.2f", wait.after().one(), LoadAverage.read().one()));
            assertThat(result.failedChunks()).as("마감 작업 실패 청크").isZero();
            assertThat(result.candidates()).as("후보 = 창 안의 끝나지 않은·담당자 있는 Task(원시 행으로 센 기대값)")
                    .isEqualTo(expected.candidates());
            assertThat(candidateStatements).as("후보 조회 문장 = 꽉 찬 청크 %d + 2 (P8-T08 ② — 창의 날짜 수와 무관)",
                    expected.candidates() / DueReminderService.CHUNK_SIZE).isEqualTo(expectedCandidateStatements);
            if (run == 1) {
                assertThat(result.created()).as("첫 실행 새 알림 = 담당자 시간대로 판정한 기대값(임박 + 7일 안 지연)")
                        .isEqualTo(expected.notifications());
            } else {
                assertThat(result.created()).as("같은 시각 재실행은 새 알림이 없다(dedupe)").isZero();
            }
        }
        planSummary.add(String.format(Locale.ROOT, "마감 작업(P8-T08 ②): 후보 %,d = 기대값 · 첫 실행 새 알림 %,d = 기대값 (1단계 %,d — %s) ·"
                        + " SQL %s문장 (1단계 %d · D-087 쌍 키셋 %d) · 후보 조회 %d문장 = 꽉 찬 청크 %d + 2 (D-087 쌍 키셋 %d)",
                expected.candidates(), expected.notifications(), BASELINE_CREATED,
                expected.notifications() == BASELINE_CREATED ? "같음" : "다름", statementCounts.stream().map(String::valueOf)
                        .distinct().collect(Collectors.joining("·")), BASELINE_STATEMENTS, PAIR_KEYSET_STATEMENTS,
                expectedCandidateStatements, expected.candidates() / DueReminderService.CHUNK_SIZE,
                PAIR_KEYSET_CANDIDATE_STATEMENTS));

        // 계획: 앱이 보낸 SQL(일반 로그 — 드라이버가 값을 넣은 최종 문장, 이어 읽기의 (마감일, id) 자리 포함)을 같은 DB 에서 ANALYZE 한다.
        List<String> statements = plans.capture(() -> dueReminders.run(now));
        List<String> candidates = statements.stream().filter(sql -> sql.contains(DUE_CANDIDATE_FROM)).toList();
        assertThat(candidates).as("후보 조회 문장 (일반 로그)").hasSize(expectedCandidateStatements);
        List<String> continuations = candidates.stream().filter(sql -> sql.contains("t.id >")).toList();
        assertThat(continuations).as("청크 경계에서 이어 읽는 문장 — (마감일, id) 자리가 값으로 들어갔다")
                .isNotEmpty()
                .allSatisfy(sql -> assertThat(sql).doesNotContain("?").doesNotContain(":afterDue").doesNotContain(":afterId")
                        .containsPattern("t\\.due_date > '\\d{4}-\\d{2}-\\d{2}' OR \\(t\\.due_date = '\\d{4}-\\d{2}-\\d{2}' AND t\\.id > '"));
        explain.table("마감 작업 — 후보 조회 (JdbcTaskQueryRepository.dueCandidates — P8-T08 ② 카테고리별 (due_date, id) 키셋)", "문장",
                "SQL", "id", "select_type", "table", "type", "key", "rows", "r_rows", "Extra");
        SoftAssertions soft = new SoftAssertions();
        for (int i = 0; i < candidates.size(); i++) {
            String sql = candidates.get(i);
            Plan plan = plans.plan(sql);
            String label = (sql.contains("t.id >") ? "이어 읽기 " : "카테고리 처음부터 ") + (i + 1) + "/" + candidates.size()
                    + (sql.contains("'NOT_STARTED'") ? " NOT_STARTED" : sql.contains("'IN_PROGRESS'") ? " IN_PROGRESS" : "");
            plan.rows().forEach(row -> explain.row(label, QueryPlans.abbreviate(sql, 400), row.id(), row.selectType(), row.table(),
                    row.type(), row.key(), row.rows(), row.actualRows(), row.extra()));
            soft.assertThat(plan.filesort() || plan.temporary()).as(label + " — 정렬·임시 표 없음 (P6-S-02)").isFalse();
            soft.assertThat(plan.forcedTaskIndexMismatches()).as(label + " — 고정한 후보 인덱스를 계획이 쓴다").isEmpty();
            planSummary.add("마감 작업 후보 조회 " + label + ": " + access(plan).replace("<br>", "; ")
                    + (plan.temporary() ? " · **Using temporary**" : "") + (plan.filesort() ? " · **Using filesort**" : " · 정렬 없음")
                    + " · 고정 " + String.join(", ", plan.forcedTaskIndexUse()));
        }
        soft.assertAll();
        planSummary.add("마감 작업 후보 조회 문장 " + candidates.size() + "개 (꽉 찬 청크 " + continuations.size()
                + " 의 이어 읽기 + 카테고리 2 — D-087 쌍 키셋은 " + PAIR_KEYSET_CANDIDATE_STATEMENTS + ") — 어느 문장도 정렬·임시 표 없음"
                + " (P6-S-02 의 \"청크마다 창 전체 재정렬\" 해소, 단언)");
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
     * 같은 기준 날짜로 새 DB 에 다시 적재해 표 36개의 행 수·검사합을 측정 DB 의 적재 직후 값과 비교한다. 그 DB 는 버리기 전에 집계 문장의
     * 덮는 인덱스 후보(D-087 — Queen 승인 전이라 마이그레이션이 아니다)를 만들어 계획을 본다 — 측정 DB 의 스키마는 그대로 둔다.
     */
    @Test
    @Order(10)
    void seedLoadIsDeterministic() throws SQLException {
        RepresentativeSeedDatabase twin = RepresentativeSeedDatabase.load(RepresentativeSeedDatabase.TWIN);
        try {
            report.table("기록 — 시드 결정성: 같은 기준 날짜로 새 DB(" + twin.name + ")에 다시 적재 → 표 36개 비교", "표", "행 수 (측정 DB)",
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
     * 덮는 인덱스 후보(D-087 보류) — 집계 판정식의 열을 모두 덮는 인덱스. 다시 적재한 DB 에만 만들고 그 DB 와 함께 지운다. 앱 문장은 이미 기존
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
            admin.execute("CREATE INDEX " + CANDIDATE_INDEX + " ON tasks (project_id, archived_at, status_category, due_date)");
            admin.execute("ANALYZE TABLE tasks");
        }
        report.table("기록 — 덮는 인덱스 후보 " + CANDIDATE_INDEX + " (project_id, archived_at, status_category, due_date) — 다시 적재한 DB 에서만"
                        + " (D-087 보류의 재료)", "문장", "변형", "접근 (별칭 type/key rows→r_rows)", "filesort", "temporary",
                "ANALYZE ms (3회 중 최소)");
        String candidateHint = "FORCE INDEX (" + CANDIDATE_INDEX + ")";
        for (Map.Entry<String, String> entry : fixStatements.entrySet()) {
            String name = entry.getKey();
            String sql = entry.getValue();
            Plan old = before.get(name);
            report.row(name, "인덱스 없음 (마이그레이션 그대로) — 앱 그대로", access(old), old.filesort() ? "예" : "아니오",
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
                planSummary.add(String.format(Locale.ROOT, "덮는 인덱스 후보(%s) — %s: %s (%.2f ms) → %s (%.2f ms) (다시 적재한 DB — 측정 DB"
                                + " 스키마는 마이그레이션 그대로)", CANDIDATE_INDEX, name, old.taskAccess(), beforeMillis.get(name),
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

    // ── 기록 — 덮는 인덱스 후보의 쓰기 비용·읽기 영향 (P8-T09 1단계 — Queen 결정 자료) ──────────────────────

    /**
     * 덮는 인덱스 후보 {@value CoveringIndexCandidate#NAME} {@value CoveringIndexCandidate#COLUMNS} 를 <b>측정 DB 에만</b> 만들었다 지우며(마이그레이션
     * 아님 — 3단계는 Queen 승인 뒤) 같은 요청을 세 단계로 잰다: <b>A 없음 → B 있음 → A′ 없음(다시)</b>. 단계마다 같은 대상·같은 순서이고 쓰기는
     * 단계 안에서 되돌린다(재지 않음) — 그래서 단계마다 읽는 데이터가 같고(응답이 A 와 같은지 단언), 추정값 B − (A + A′)/2 가 단계 사이의 일정한
     * 흐름(load·캐시)을 지운다. A 와 A′ 의 차이가 곧 잡음의 크기다.
     * <p>쓰기 되돌리기는 단계 안(재고 난 바로 뒤)과 {@code finally}(best effort — {@link #revertBestEffort}, 1단계 리뷰 R2) 두 곳에서 한다:
     * 단언이 단계 중간에 던져도 그 단계의 쓰기(마감일·상태·만든 P103 Task·보관한 부모)를 되돌린 뒤 덮는 인덱스 후보를 지운다. finally 의 되돌리기마저
     * 실패하면(앱이 응답하지 않는 등 — 보고서 메모에 남긴다) 측정 DB {@code taskflow_representative} 는 그 단계의 쓰기가 남은 채다 — 같은
     * 실행의 Order 13 은 새로 읽은 version 과 손대지 않은 TEXT 필드를 써 영향이 없고, 다음 실행이 DB 를 지우고 다시 만든다.
     * <ul>
     *   <li>쓰기(HTTP — 측정 사용자 M, 활성 2,500 P101): Task 생성(대표 400 P103 — 만든 것은 재지 않고 바로 보관해 읽기 범위에 넣지 않는다)·수정
     *       ({@code dueDate} +1일 — 인덱스 열)·상태 변경(진행 전 ↔ 진행 중 — {@code status_category})·보관 연쇄(하위 Task 가 있는 부모 — 매번
     *       복원 뒤 보관). 요청 하나의 문장 수(일반 로그 — SELECT·INSERT·UPDATE·DELETE)도 단계마다 센다(인덱스는 문장 수를 바꾸지 않는다 —
     *       단언).</li>
     *   <li>쓰기의 서버 쪽 몫(JDBC 직접 — {@link CoveringIndexCandidate#bulk}, 트랜잭션 안에서 실행 후 되돌림): P101 의 활성 행 전부를 바꾸는
     *       묶음 문장 4개 — 행당 µs 의 차이가 인덱스 하나의 유지 비용이다.</li>
     *   <li>읽기: 고정하지 않은 문장이 후보 인덱스를 고르는지(계획 — 단계마다 ANALYZE) · 그 요청들의 HTTP p50/p95 · B 에서도 고정한 인덱스를 계획이 쓰고
     *       {@code tasks} 전체 훑기가 없는지(가드 — 단언). 고정 힌트를 후보 인덱스로 <b>바꾼</b> 변형의 이득(D-087 의 수치 재확인)은
     *       {@link #seedLoadIsDeterministic} 의 결정성 확인용 DB 에서 잰다(앱 코드는 그대로라 후보 인덱스를 쓰려면 힌트를 바꿔야 한다).</li>
     * </ul>
     * 판정 아님(기록) — 접근 프로젝트 수 축 뒤라 W01 에 빈 프로젝트 1만 개가 더해진 상태다: 쓰기 경로의 접근 판정은 프로젝트 하나씩이라 무관하고,
     * M 의 대시보드 읽기는 구경꾼 비용(+수 ms)이 세 단계에 똑같이 든다.
     */
    @Test
    @Order(12)
    void recordsTheCoveringIndexCandidateWriteCostAndReadEffect() {
        CoveringIndexCandidate candidate = new CoveringIndexCandidate(database.name);
        assertThat(candidate.exists()).as("측정 DB 에 덮는 인덱스 후보가 아직 없다 (마이그레이션 그대로)").isFalse();
        List<String> secondary = candidate.secondaryIndexes();
        CandidateTargets targets = candidateTargets();
        // 보관 연쇄 대상 부모의 날짜는 시드가 이미 자식 집계다(D-129 — 적재 직후 lookUpTheSeed 가 representative-seed-check.sql ③ 0행을
        // 단언한다). 그래서 복원(복원된 하위 트리의 요약 날짜를 다시 계산 — WBS-06)이 날짜를 바꾸지 않고 B·A′ 읽기 응답이 A 와 같다.
        // WBS-07 이 단계 A 전에 넣었던 부모마다의 보관·복원 맞추기는 시드가 D-129 를 어겨서였다 — WBS-13 이 시드를 고치며 뺐다(followups R6).
        report.seed(String.format(Locale.ROOT, "덮는 인덱스 후보 측정(P8-T09 1단계): tasks 보조 인덱스 %d개(마이그레이션 그대로) → 후보를 더하면 %d개 · 쓰기 대상 P101 —"
                        + " 수정(마감일 있음) %d · 상태 변경(진행 전·중) %d · 보관 연쇄 부모 %d (하위 활성 합 %d, 부모당 최대 %d) · 생성은 P103",
                secondary.size(), secondary.size() + 1, targets.updates().size(), targets.statuses().size(),
                targets.parents().size(), targets.parents().values().stream().mapToInt(Integer::intValue).sum(),
                targets.parents().values().stream().mapToInt(Integer::intValue).max().orElse(0)));
        List<ReadOp> reads = candidateReads();
        List<String> phases = List.of("A 인덱스 없음", "B 후보 있음", "A′ 인덱스 없음 (다시)");
        Map<String, Map<String, Sample>> samples = new LinkedHashMap<>();
        Map<String, Map<String, String>> verbs = new LinkedHashMap<>();
        Map<String, Map<String, CoveringIndexCandidate.Bulk>> bulks = new LinkedHashMap<>();
        Map<String, Map<String, List<String>>> readPlans = new LinkedHashMap<>();
        Map<String, String> fingerprints = new LinkedHashMap<>();
        List<String> candidatePicks = new ArrayList<>();
        Duration created = Duration.ZERO;
        Duration dropped = Duration.ZERO;
        Map<String, Long> pages = Map.of();
        standardTable("기록 — 덮는 인덱스 후보 " + CoveringIndexCandidate.NAME + " 의 쓰기·읽기 HTTP (측정 DB 에서만 — 단계 A 없음 → B 있음 → A′ 없음,"
                + " 같은 대상·같은 순서, 쓰기 워밍업 " + WARMUP + " + 순차 " + RUNS + " · 읽기 워밍업 " + CANDIDATE_READ_WARMUP + " + 순차 "
                + CANDIDATE_READ_RUNS + ")");
        SoftAssertions soft = new SoftAssertions();
        List<Runnable> reverts = new ArrayList<>();
        List<String> revertFailures = new ArrayList<>();
        try {
            for (String phase : phases) {
                if (phase.startsWith("A ")) {
                    candidate.analyze();
                } else if (phase.startsWith("B ")) {
                    created = candidate.create();
                    pages = candidate.indexPages();
                    assertThat(candidate.exists()).as("B — 후보가 있다").isTrue();
                } else {
                    dropped = candidate.drop();
                    assertThat(candidate.exists()).as("A′ — 후보를 지웠다").isFalse();
                }
                boolean present = phase.startsWith("B ");
                for (ReadOp read : reads) {
                    Sample sample = measure(read.operation(), CANDIDATE_READ_WARMUP, CANDIDATE_READ_RUNS, 200,
                            i -> read.browser().get(read.path()));
                    String fingerprint = read.fingerprint().apply(sample.last());
                    String first = fingerprints.putIfAbsent(read.operation(), fingerprint);
                    soft.assertThat(fingerprint).as(phase + " — " + read.operation() + " 응답 = A 단계 응답 (인덱스는 결과를 바꾸지 않는다)")
                            .isEqualTo(first == null ? fingerprint : first);
                    record(phase, sample, "기록", first == null ? "기준 응답" : fingerprint.equals(first) ? "응답 = A" : "**응답 다름**");
                    samples.computeIfAbsent(read.operation(), key -> new LinkedHashMap<>()).put(phase, sample);
                    List<String> statements = plans.capture(() -> read.browser().get(read.path()).expect(200));
                    List<String> access = new ArrayList<>();
                    for (int s = 0; s < statements.size(); s++) {
                        Plan plan = plans.plan(statements.get(s));
                        if (plan.taskAliases().isEmpty()) {
                            continue;
                        }
                        boolean picked = plan.rows().stream().anyMatch(row -> CoveringIndexCandidate.NAME.equals(row.key()));
                        access.add("#" + (s + 1) + " " + plan.taskAccess() + (plan.filesort() ? " · filesort" : "")
                                + (picked ? " · **후보**" : ""));
                        if (present) {
                            if (picked) {
                                candidatePicks.add(read.operation() + " #" + (s + 1) + " " + plan.taskAccess());
                            }
                            soft.assertThat(plan.fullTaskScans()).as(phase + " " + read.operation() + " #" + (s + 1)
                                    + " — tasks 전체 훑기 없음").isEmpty();
                            soft.assertThat(plan.forcedTaskIndexMismatches()).as(phase + " " + read.operation() + " #" + (s + 1)
                                    + " — 고정한 인덱스를 후보 인덱스가 있어도 쓴다").isEmpty();
                        }
                    }
                    readPlans.computeIfAbsent(read.operation(), key -> new LinkedHashMap<>()).put(phase, access);
                }
                List<WriteOp> writes = candidateWrites(targets, phase);
                reverts.clear();
                writes.forEach(write -> reverts.add(write.revert()));
                for (WriteOp write : writes) {
                    Sample sample = measure(write.operation(), WARMUP, RUNS, write.status(), write.call());
                    String check = write.check().apply(sample.last());
                    write.revert().run();
                    Runnable single = write.single().get();
                    List<String> statements = plans.captureAll(single);
                    write.revert().run();
                    Map<String, Integer> counted = QueryPlans.verbs(statements);
                    String summary = counted.entrySet().stream().map(entry -> entry.getKey() + " " + entry.getValue())
                            .collect(Collectors.joining(" · "));
                    String firstSummary = verbs.computeIfAbsent(write.operation(), key -> new LinkedHashMap<>()).values().stream()
                            .findFirst().orElse(summary);
                    verbs.get(write.operation()).put(phase, summary);
                    soft.assertThat(summary).as(phase + " — " + write.operation() + " 문장 수 = A 단계 (인덱스는 문장을 바꾸지 않는다)")
                            .isEqualTo(firstSummary);
                    record(phase, sample, "기록", check + "; 요청 하나의 문장: " + summary);
                    samples.computeIfAbsent(write.operation(), key -> new LinkedHashMap<>()).put(phase, sample);
                }
                for (Map.Entry<String, String> bulk : candidateBulkStatements(candidate, targets).entrySet()) {
                    Object[] params = bulk.getKey().startsWith("상태") ? new Object[] {targets.inProgress(), targets.notStarted(),
                            targets.inProgress(), p101} : bulk.getKey().startsWith("보관") ? new Object[] {
                            JdbcValues.utc(RepresentativeSeedDatabase.SEED_NOW), p101} : new Object[] {p101};
                    LoadAverage.awaitQuiet();
                    bulks.computeIfAbsent(bulk.getKey(), key -> new LinkedHashMap<>()).put(phase,
                            candidate.bulk(bulk.getValue(), CANDIDATE_BULK_REPEATS, params));
                }
            }
        } finally {
            try {
                revertBestEffort(reverts, revertFailures);
            } finally {
                if (candidate.exists()) {
                    candidate.drop();
                }
            }
        }
        assertThat(revertFailures).as("끝 — finally 의 쓰기 되돌리기 (성공 경로에서는 바꿀 것이 없다) 실패 없음").isEmpty();
        assertThat(candidate.exists()).as("끝 — 측정 DB 의 tasks 인덱스는 마이그레이션 그대로").isFalse();
        assertThat(candidate.secondaryIndexes()).as("끝 — 보조 인덱스 목록이 처음과 같다").isEqualTo(secondary);
        candidateSummary(samples, verbs, bulks, readPlans, candidatePicks, phases, created, dropped, pages, candidate.pageSize());
        soft.assertAll();
    }

    /** 쓰기 대상(P101 — 같은 목록을 세 단계가 같은 순서로 쓴다)과 상태 ID. */
    private record CandidateTargets(List<UUID> updates, List<UUID> statuses, Map<UUID, Integer> parents, UUID notStarted,
            UUID inProgress) {
    }

    private CandidateTargets candidateTargets() {
        int needed = WARMUP + RUNS + 1;
        // 마감일을 고치는 대상은 자식 없는 최상위 Task 다 — 요약의 날짜는 자식에서 파생되어 PATCH 하면 422 SCHEDULE_DERIVED 이고(D-129 — WBS-06),
        // 부모가 있는 잎은 조상 집계 쓰기가 더해진다(D-129) — 최상위 잎이면 WBS 전과 같은 쓰기다(WBS-07 perfTest 에서 고침).
        List<UUID> updates = jdbcTemplate.queryForList("SELECT t.id FROM tasks t WHERE t.project_id = ? AND t.archived_at IS NULL"
                + " AND t.due_date IS NOT NULL AND t.parent_task_id IS NULL AND NOT EXISTS (SELECT 1 FROM tasks c"
                + " WHERE c.project_id = t.project_id AND c.parent_task_id = t.id AND c.archived_at IS NULL)"
                + " ORDER BY t.id LIMIT ?", UUID.class, p101, needed);
        assertThat(updates).as("전제: 마감일이 있는 최상위 잎 %d 개", needed).hasSize(needed);
        List<UUID> statuses = jdbcTemplate.queryForList("SELECT id FROM tasks WHERE project_id = ? AND archived_at IS NULL"
                + " AND status_category IN ('NOT_STARTED', 'IN_PROGRESS') ORDER BY id DESC LIMIT ?", UUID.class, p101, needed);
        Map<UUID, Integer> parents = new LinkedHashMap<>();
        jdbcTemplate.query("""
                SELECT t.id, COUNT(*) AS children FROM tasks t
                  JOIN tasks c ON c.project_id = t.project_id AND c.parent_task_id = t.id AND c.archived_at IS NULL
                 WHERE t.project_id = ? AND t.archived_at IS NULL AND t.parent_task_id IS NULL
                 GROUP BY t.id ORDER BY t.id
                """, rs -> {
                    parents.put(rs.getObject("id", UUID.class), rs.getInt("children"));
                }, p101);
        assertThat(updates).as("수정 대상").hasSize(needed);
        assertThat(statuses).as("상태 변경 대상").hasSize(needed);
        assertThat(parents).as("보관 연쇄 대상 — 하위 Task 가 있는 부모").isNotEmpty();
        UUID notStarted = uuid("SELECT id FROM workflow_statuses WHERE project_id = ? AND category = 'NOT_STARTED'"
                + " AND archived_at IS NULL ORDER BY position, id LIMIT 1", p101);
        UUID inProgress = uuid("SELECT id FROM workflow_statuses WHERE project_id = ? AND category = 'IN_PROGRESS'"
                + " AND archived_at IS NULL ORDER BY position, id LIMIT 1", p101);
        return new CandidateTargets(updates, statuses, parents, notStarted, inProgress);
    }

    /** 읽기 요청 하나 — 응답의 지문(단계마다 같아야 한다 — 버전·수정 시각처럼 되돌린 쓰기가 남기는 값은 넣지 않는다). */
    private record ReadOp(String operation, HttpBrowser browser, String path,
            java.util.function.Function<HttpBrowser.Response, String> fingerprint) {
    }

    /**
     * 후보 인덱스가 있을 때 계획이 바뀔 수 있는 고정하지 않은 {@code tasks} 문장이 든 요청(listTasks 필터의 항목·내 업무 둘·보드 열 항목) + 대조:
     * 지연 목록(두 문장 고정)과 프로젝트 대시보드(P8-FIX-B13 부터 (상태, 담당자) 집계 — 그 요청의 {@code tasks} 문장 — 를 고정). 표지의
     * 괄호가 P8-FIX-B13 뒤의 고정 상태다(리뷰 B13 R5 — listTasks 필터의 개수와 보드 열 개수·상태 사용 수도 그때부터 고정).
     */
    private List<ReadOp> candidateReads() {
        java.util.function.Function<HttpBrowser.Response, String> page = response -> "totalElements "
                + response.json().read("$.totalElements") + " · ids " + response.json().read("$.items[*].id");
        return List.of(
                new ReadOp("listTasks P101 상태 분류 2 + 우선순위 2 + sort size=100 (항목 고정 안 함 — 개수는 P8-FIX-B13 부터 고정)", m, TaskApi.tasksPath(p101.toString())
                        + "?statusCategory=NOT_STARTED&statusCategory=IN_PROGRESS&priority=HIGH&priority=URGENT"
                        + "&sort=priority,desc&sort=dueDate,asc&size=100", page),
                new ReadOp("listMyTasks 기본 (진행 전·중 — 고정 안 함)", m, DashboardApi.MY_TASKS + "?" + OPEN_FILTER, page),
                new ReadOp("listMyTasks dueSoon=true (고정 안 함)", m, DashboardApi.MY_TASKS + "?dueSoon=true", page),
                new ReadOp("getProjectDashboard P101 (대조 — 집계 고정, P8-FIX-B13 부터)", m, DashboardApi.projectDashboardPath(p101.toString()),
                        HttpBrowser.Response::text),
                new ReadOp("getBoard P101 (열 항목 고정 안 함 — 개수 둘은 P8-FIX-B13 부터 고정)", m, TaskApi.boardPath(p101.toString()), response -> "taskCount "
                        + response.json().read("$.columns[*].taskCount") + " · ids " + response.json().read("$.columns[*].tasks[*].id")),
                new ReadOp("listOverdueTasks (대조 — 고정)", m, DashboardApi.OVERDUE, page));
    }

    /**
     * 쓰기 요청 하나 — 재는 호출, 잰 뒤 되돌리기, 문장 수를 셀 한 번(준비 — 버전 조회 등 — 를 한 뒤 HTTP 만 보내는 {@code Runnable} 을
     * 돌려준다: 일반 로그는 서버 전역이라 준비 조회가 섞이지 않게), 마지막 응답 확인.
     */
    private record WriteOp(String operation, int status, java.util.function.IntFunction<HttpBrowser.Response> call,
            java.util.function.Supplier<Runnable> single, Runnable revert,
            java.util.function.Function<HttpBrowser.Response, String> check) {
    }

    /**
     * 마지막으로 시작한 단계의 쓰기 되돌리기를 모두 한 번 더(1단계 리뷰 R2) — 되돌리기는 조건부라(단계 시작에 읽은 원래 값과 다를 때만
     * PATCH, 아직 활성인 "후보 측정" Task 만 보관, 보관된 부모만 복원) 성공 경로에서는 읽기만 하고, 단계 중간에 실패한 실행에서는 그 단계의
     * 쓰기를 되돌린다. 실패는 <b>되돌리기 묶음마다</b> 잡는다(2단계 리뷰 R2): 묶음 하나(마감일·상태·부모 복원·만든 Task 보관 — 각각 대상
     * 전부를 차례로 고치는 반복)가 실패해도 다음 묶음을 하지만, 묶음 안에서는 첫 실패에서 멈춰 그 묶음의 나머지 대상은 되돌리지 않은 채 남을 수
     * 있다. 앱이 죽지 않고 멈춰 있으면 묶음마다 {@link HttpBrowser} 의 제한 시간까지 기다린 뒤 원래 실패가 나온다. 원래 실패를 가리지 않는다(실패는
     * 모아 보고서 메모로 — 성공 경로에서는 단언).
     */
    private void revertBestEffort(List<Runnable> reverts, List<String> failures) {
        for (Runnable revert : reverts) {
            try {
                revert.run();
            } catch (RuntimeException | AssertionError e) {
                failures.add(e.getClass().getSimpleName() + ": " + QueryPlans.abbreviate(String.valueOf(e.getMessage()), 200));
            }
        }
        failures.forEach(failure -> report.note("덮는 인덱스 후보 기록 — finally 의 쓰기 되돌리기 실패 (측정 DB 가 바뀐 채 남을 수 있다): " + failure));
    }

    private List<WriteOp> candidateWrites(CandidateTargets targets, String phase) {
        String tag = phase.substring(0, phase.indexOf(' '));
        String p103Tasks = TaskApi.tasksPath(p103.toString());
        LocalDate due = RepresentativeSeedDatabase.SEED_TODAY.plusDays(60);
        Runnable archiveCreated = () -> jdbcTemplate.queryForList("SELECT id FROM tasks WHERE project_id = ? AND archived_at IS NULL"
                + " AND title LIKE '후보 측정 %'", UUID.class, p103).forEach(id -> m.postJson(TaskApi.taskPath(id.toString())
                + "/archive", "{\"version\":" + taskVersion(id) + "}").expect(200));
        List<UUID> updates = targets.updates();
        Map<UUID, LocalDate> originalDue = new HashMap<>();
        updates.forEach(id -> originalDue.put(id, jdbcTemplate.queryForObject("SELECT due_date FROM tasks WHERE id = ?",
                LocalDate.class, id)));
        Runnable revertDue = () -> updates.forEach(id -> {
            LocalDate original = originalDue.get(id);
            if (!original.equals(jdbcTemplate.queryForObject("SELECT due_date FROM tasks WHERE id = ?", LocalDate.class, id))) {
                m.patchJson(TaskApi.taskPath(id.toString()), "{\"version\":" + taskVersion(id) + ",\"dueDate\":\"" + original + "\"}")
                        .expect(200);
            }
        });
        List<UUID> statuses = targets.statuses();
        Map<UUID, UUID> originalStatus = new HashMap<>();
        statuses.forEach(id -> originalStatus.put(id, uuid("SELECT status_id FROM tasks WHERE id = ?", id)));
        Runnable revertStatus = () -> statuses.forEach(id -> {
            UUID original = originalStatus.get(id);
            if (!original.equals(uuid("SELECT status_id FROM tasks WHERE id = ?", id))) {
                m.patchJson(TaskApi.statusPath(id.toString()), "{\"version\":" + taskVersion(id) + ",\"statusId\":\"" + original
                        + "\"}").expect(200);
            }
        });
        List<UUID> parents = List.copyOf(targets.parents().keySet());
        Runnable restoreParents = () -> parents.forEach(this::restoreIfArchived);
        java.util.function.IntFunction<HttpBrowser.Response> archive = i -> {
            UUID parent = parents.get(i % parents.size());
            restoreIfArchived(parent);
            return m.postJson(TaskApi.taskPath(parent.toString()) + "/archive", "{\"version\":" + taskVersion(parent) + "}");
        };
        return List.of(
                new WriteOp("createTask (P103 — 제목 + 마감일)", 201, i -> m.postJson(p103Tasks, "{\"title\":\"후보 측정 " + tag + " "
                        + i + "\",\"dueDate\":\"" + due + "\"}"), () -> () -> m.postJson(p103Tasks, "{\"title\":\"후보 측정 " + tag
                        + " 문장\",\"dueDate\":\"" + due + "\"}").expect(201), archiveCreated,
                        response -> "만든 Task 의 마감일 = " + response.json().read("$.dueDate") + " (잰 뒤 보관 — 읽기 범위 밖)"),
                new WriteOp("updateTask dueDate +1일 (P101)", 200, i -> {
                    UUID id = updates.get(i);
                    return m.patchJson(TaskApi.taskPath(id.toString()), "{\"version\":" + taskVersion(id) + ",\"dueDate\":\""
                            + originalDue.get(id).plusDays(1) + "\"}");
                }, () -> {
                    UUID id = updates.getLast();
                    String body = "{\"version\":" + taskVersion(id) + ",\"dueDate\":\"" + originalDue.get(id).plusDays(1) + "\"}";
                    return () -> m.patchJson(TaskApi.taskPath(id.toString()), body).expect(200);
                }, revertDue, response -> "dueDate = 원래 + 1일 (" + response.json().read("$.dueDate") + ", 잰 뒤 되돌림)"),
                new WriteOp("changeTaskStatus 진행 전 ↔ 진행 중 (P101)", 200, i -> statusFlip(statuses.get(i), targets), () -> {
                    String body = statusFlipBody(statuses.getLast(), targets);
                    return () -> m.patchJson(TaskApi.statusPath(statuses.getLast().toString()), body).expect(200);
                }, revertStatus,
                        response -> "status.category → " + response.json().read("$.status.category") + " (잰 뒤 되돌림)"),
                new WriteOp("archiveTask 부모 + 하위 연쇄 (P101 — 매번 복원 뒤)", 200, archive, () -> {
                    restoreIfArchived(parents.getFirst());
                    String body = "{\"version\":" + taskVersion(parents.getFirst()) + "}";
                    return () -> m.postJson(TaskApi.taskPath(parents.getFirst().toString()) + "/archive", body).expect(200);
                }, restoreParents, response -> {
                    UUID id = UUID.fromString(response.json().read("$.id", String.class));
                    long via = count("SELECT COUNT(*) FROM tasks WHERE parent_task_id = ? AND archived_via_parent = 1", id);
                    assertThat(via).as("보관 연쇄 — 하위 활성 Task 가 함께 보관됐다").isEqualTo(targets.parents().get(id).longValue());
                    return "부모 보관 + 하위 " + via + "개 연쇄 (문장 셈은 첫 부모 — 하위 " + targets.parents().get(parents.getFirst())
                            + "개; 잰 뒤 복원)";
                }));
    }

    private HttpBrowser.Response statusFlip(UUID task, CandidateTargets targets) {
        return m.patchJson(TaskApi.statusPath(task.toString()), statusFlipBody(task, targets));
    }

    /** 진행 전 ↔ 진행 중 — 지금 상태의 반대 끝나지 않은 상태로(최신 version 과 함께). */
    private String statusFlipBody(UUID task, CandidateTargets targets) {
        UUID current = uuid("SELECT status_id FROM tasks WHERE id = ?", task);
        UUID next = current.equals(targets.notStarted()) ? targets.inProgress() : current.equals(targets.inProgress())
                ? targets.notStarted() : null;
        if (next == null) {
            String category = jdbcTemplate.queryForObject("SELECT status_category FROM tasks WHERE id = ?", String.class, task);
            next = "NOT_STARTED".equals(category) ? targets.inProgress() : targets.notStarted();
        }
        return "{\"version\":" + taskVersion(task) + ",\"statusId\":\"" + next + "\"}";
    }

    private void restoreIfArchived(UUID task) {
        if (count("SELECT COUNT(*) FROM tasks WHERE id = ? AND archived_at IS NOT NULL", task) > 0) {
            m.postJson(TaskApi.taskPath(task.toString()) + "/restore", "{\"version\":" + taskVersion(task) + "}").expect(200);
        }
    }

    private long taskVersion(UUID task) {
        return count("SELECT version FROM tasks WHERE id = ?", task);
    }

    /** 서버 쪽 몫 — P101 의 활성 행 전부를 바꾸는 묶음 문장(트랜잭션 안에서 실행 후 되돌림). 자리는 호출자가 이름으로 고른다. */
    private Map<String, String> candidateBulkStatements(CoveringIndexCandidate candidate, CandidateTargets targets) {
        Map<String, String> statements = new LinkedHashMap<>();
        statements.put("생성 — 활성 행 복사 INSERT (새 UUIDv7 — 보조 인덱스마다 한 항목)", candidate.copyActiveTasksSql());
        statements.put("수정 — due_date +1일 (인덱스 열)", "UPDATE tasks SET due_date = due_date + INTERVAL 1 DAY"
                + " WHERE project_id = ? AND archived_at IS NULL AND due_date IS NOT NULL");
        // 대입은 왼쪽부터 — 둘째 식은 바뀐 status_id 를 본다(MariaDB 기본, SIMULTANEOUS_ASSIGNMENT 꺼짐). 복합 FK (project_id, status_id,
        // status_category) 가 짝을 확인한다.
        statements.put("상태 — 진행 전 ↔ 진행 중 (status_id·status_category)", "UPDATE tasks SET status_id = IF(status_category ="
                + " 'NOT_STARTED', ?, ?), status_category = IF(status_id = ?, 'IN_PROGRESS', 'NOT_STARTED') WHERE project_id = ?"
                + " AND archived_at IS NULL AND status_category IN ('NOT_STARTED', 'IN_PROGRESS')");
        statements.put("보관 — archived_at 설정 (프로젝트의 활성 행 전부)", "UPDATE tasks SET archived_at = ?, archived_by = created_by"
                + " WHERE project_id = ? AND archived_at IS NULL");
        return statements;
    }

    private void candidateSummary(Map<String, Map<String, Sample>> samples, Map<String, Map<String, String>> verbs,
            Map<String, Map<String, CoveringIndexCandidate.Bulk>> bulks, Map<String, Map<String, List<String>>> readPlans,
            List<String> candidatePicks, List<String> phases, Duration created, Duration dropped, Map<String, Long> pages,
            long pageSize) {
        String a = phases.get(0);
        String b = phases.get(1);
        String a2 = phases.get(2);
        report.table("기록 — 덮는 인덱스 후보 요약: HTTP p50 · p95 (ms) — A 없음 / B 있음 / A′ 없음, 추정 = B − (A + A′)/2 (A·A′ 의 차이 = 잡음)",
                "오퍼레이션", "요청 하나의 문장", "p50 A / B / A′", "p50 추정", "p95 A / B / A′", "p95 추정", "|A − A′| p95");
        samples.forEach((operation, byPhase) -> {
            Latency la = byPhase.get(a).latency();
            Latency lb = byPhase.get(b).latency();
            Latency la2 = byPhase.get(a2).latency();
            String statementText = verbs.containsKey(operation) ? verbs.get(operation).get(a) : "(읽기 — 계획 표)";
            report.row(operation, statementText, triple(la.p50(), lb.p50(), la2.p50()), signed(lb.p50() - (la.p50() + la2.p50()) / 2),
                    triple(la.p95(), lb.p95(), la2.p95()), signed(lb.p95() - (la.p95() + la2.p95()) / 2),
                    PerformanceReport.ms(Math.abs(la.p95() - la2.p95())));
            planSummary.add(String.format(Locale.ROOT, "덮는 인덱스 후보 — %s: p50 %.2f / %.2f / %.2f · p95 %.2f / %.2f / %.2f ms (A / B / A′)"
                            + " → p95 추정 %+.2f ms (|A − A′| %.2f)", operation, la.p50(), lb.p50(), la2.p50(), la.p95(), lb.p95(),
                    la2.p95(), lb.p95() - (la.p95() + la2.p95()) / 2, Math.abs(la.p95() - la2.p95())));
        });
        report.table("기록 — 덮는 인덱스 후보 쓰기의 서버 쪽 몫: P101 활성 행 전부를 바꾸는 묶음 문장 (JDBC 직접, 트랜잭션 안에서 실행 후 ROLLBACK — "
                        + CANDIDATE_BULK_REPEATS + "회의 중앙값 (최소))", "문장", "행", "A 없음 ms", "B 있음 ms", "A′ 없음 ms", "추정 ms",
                "행당 µs A / B / A′", "행당 µs 추정");
        bulks.forEach((label, byPhase) -> {
            CoveringIndexCandidate.Bulk ba = byPhase.get(a);
            CoveringIndexCandidate.Bulk bb = byPhase.get(b);
            CoveringIndexCandidate.Bulk ba2 = byPhase.get(a2);
            report.row(label, PerformanceReport.number(ba.rows()), bulkText(ba), bulkText(bb), bulkText(ba2),
                    signed(bb.median() - (ba.median() + ba2.median()) / 2), String.format(Locale.ROOT, "%.1f / %.1f / %.1f",
                            ba.microsPerRow(), bb.microsPerRow(), ba2.microsPerRow()), String.format(Locale.ROOT, "%+.1f",
                            bb.microsPerRow() - (ba.microsPerRow() + ba2.microsPerRow()) / 2));
            planSummary.add(String.format(Locale.ROOT, "덮는 인덱스 후보 묶음 — %s (%,d행): 중앙값 %.1f / %.1f / %.1f ms (A / B / A′) — 행당 %+.1f µs",
                    label, ba.rows(), ba.median(), bb.median(), ba2.median(), bb.microsPerRow() - (ba.microsPerRow()
                            + ba2.microsPerRow()) / 2));
        });
        long candidatePages = pages.getOrDefault(CoveringIndexCandidate.NAME, 0L);
        long otherPages = pages.entrySet().stream().filter(entry -> !entry.getKey().equals(CoveringIndexCandidate.NAME)
                && !entry.getKey().equals("PRIMARY")).mapToLong(Map.Entry::getValue).sum();
        report.seed(String.format(Locale.ROOT, "덮는 인덱스 후보 DDL(측정 DB — tasks %,d행): CREATE INDEX %.0f ms · DROP INDEX %.0f ms · 크기 %,d 페이지"
                        + " (%.2f MiB — 페이지 %d B) · 다른 보조 인덱스 합 %,d 페이지 (%.2f MiB) · PRIMARY %,d 페이지",
                count("SELECT COUNT(*) FROM tasks"), created.toNanos() / 1e6, dropped.toNanos() / 1e6, candidatePages,
                candidatePages * pageSize / 1048576.0, pageSize, otherPages, otherPages * pageSize / 1048576.0,
                pages.getOrDefault("PRIMARY", 0L)));
        report.table("기록 — 덮는 인덱스 후보가 있을 때 요청의 계획 (고정 상태는 요청 표지의 괄호 — 요청이 보낸 SELECT 의 tasks 접근, ANALYZE,"
                + " 단계마다)", "요청",
                "A 없음", "B 후보 있음", "A′ 없음");
        readPlans.forEach((operation, byPhase) -> report.row(operation, String.join("<br>", byPhase.get(a)),
                String.join("<br>", byPhase.get(b)), String.join("<br>", byPhase.get(a2))));
        planSummary.add("덮는 인덱스 후보가 있을 때 후보 인덱스를 고른 문장 " + candidatePicks.size() + "개" + (candidatePicks.isEmpty()
                ? " — 고정하지 않은 문장도 계획이 그대로다" : ": " + String.join("; ", candidatePicks)));
    }

    private static String triple(double first, double second, double third) {
        return String.format(Locale.ROOT, "%.2f / %.2f / %.2f", first, second, third);
    }

    private static String signed(double value) {
        return String.format(Locale.ROOT, "%+.2f", value);
    }

    private static String bulkText(CoveringIndexCandidate.Bulk bulk) {
        return String.format(Locale.ROOT, "%.1f (%.1f)", bulk.median(), bulk.min());
    }

    // ── 기록 — 토큰 상한 근처의 트리 값 보존량 (P8-FIX-B3 리뷰 R5 → P8-T09, 측정만) ─────────────────────────

    /**
     * 로그인한 사용자 하나가 사용자 정의 필드 값({@code customFieldValues[].value} — 앱이 {@code JsonNode} 트리로 받는다)에 토큰 상한 근처의
     * 트리를 넣으면 요청 하나가 힙에 얼마나 붙잡는가(P8-FIX-B3 R5 — "몇 MB 로 추정", 미검증). 모양마다 <b>설정된</b> 토큰 상한 하나(봉투 포함
     * {@code JsonInputConfiguration.MAX_TOKENS} — 리플렉션으로 읽는다, P8-T21 ⑦ 뒤 20,000)에서 잰다({@link TokenLimitRetention} — 앱의
     * {@link JsonMapper}·실제 HTTP). 1단계(상한 100,000 시절)는 "상한 그대로 · 낮춘 후보 20,000" 두 열이었는데 ⑦ 뒤 두 열이 같은 20,000 을
     * 재게 돼(D-102) 둘째 열을 뺐다: 100,000 토큰 문서는 앱의 매퍼가 더는 읽지 않아(HTTP 도 {@code MALFORMED_REQUEST}) 그 열을 남기려면 이
     * 실험만의 매퍼(Jackson 내부 필드를 바꾸는 리플렉션)가 필요하고, 그 수치는 1단계 기록(할당·보존은 결정적 — 실행 A = B)에 있다. HTTP 는
     * TEXT 필드에 트리를 보내 400 {@code VALIDATION_FAILED} 로 거부되는 경로다(트리는 거부 전에 다 만들어진다 — 데이터는 바뀌지 않는다).
     * 상한 + 1 토큰은 400 {@code MALFORMED_REQUEST} 여야 한다(상한이 이 컨텍스트에서 켜져 있다는 대조 — 단언). 끝으로 가장 큰 모양
     * {@value #RETENTION_CONCURRENCY} 개를 동시에 보내 OOM 이 없는지와 GC 를 본다(판정 아님).
     */
    @Test
    @Order(13)
    void recordsTheHeapRetainedByATreeValueNearTheTokenLimit() throws Exception {
        long maxTokens = jsonInputLimit("MAX_TOKENS");
        long maxDocumentBytes = jsonInputLimit("MAX_DOCUMENT_BYTES");
        long maxStringChars = jsonInputLimit("MAX_STRING_CHARS");
        UUID task = uuid("SELECT id FROM tasks WHERE project_id = ? AND archived_at IS NULL AND parent_task_id IS NULL ORDER BY id"
                + " LIMIT 1", p101);
        UUID field = uuid("SELECT id FROM custom_field_definitions WHERE project_id = ? AND field_type = 'TEXT'"
                + " AND archived_at IS NULL ORDER BY id LIMIT 1", p101);
        String path = TaskApi.taskPath(task.toString());
        Class<?> requestType = TokenLimitRetention.updateRequestType();
        report.table("기록 — 토큰 상한 근처의 트리 값 보존량 (P8-FIX-B3 R5, 측정만 — 문서 상한 " + PerformanceReport.number(maxDocumentBytes)
                        + " B·문자열 " + PerformanceReport.number(maxStringChars) + "·깊이 32·토큰 "
                        + PerformanceReport.number(maxTokens) + " = 설정된 상한 MAX_TOKENS (P8-T21 ⑦ — 1단계의 100,000 열은 §12 1단계 기록,"
                        + " D-102); JVM 최대 힙 " + PerformanceReport.number(TokenLimitRetention.maxHeap()
                        / 1048576) + " MiB)", "모양", "문서 토큰", "본문 B", "읽기 할당 MB (앱 매퍼 → 요청 DTO — 그 스레드)",
                "요청 DTO 보존 MB (GC 뒤 ÷ " + TokenLimitRetention.HELD + ")", "읽기 ms (최소)", "HTTP 상태 · code", "HTTP ms (중앙값)",
                "HTTP 한 번의 JVM 전체 할당 MB (최소 — 클라이언트 포함)");
        long version = taskVersion(task);
        HttpOutcome baseline = httpAllocation(path, TokenLimitRetention.updateBody(version, field.toString(), "[]"), 400);
        report.row("(기준) 값 [] — 봉투 + 2 토큰", TokenLimitRetention.ENVELOPE_TOKENS + 2, 2, "-", "-", "-",
                baseline.status() + " " + baseline.code(), String.format(Locale.ROOT, "%.1f", baseline.medianMillis()),
                mb(baseline.allocated()));
        long worstRetained = 0;
        String worstShape = "";
        byte[] worstBody = null;
        int valueTokens = (int) (maxTokens - TokenLimitRetention.ENVELOPE_TOKENS);
        long valueBytes = maxDocumentBytes - TokenLimitRetention.updateBody(version, field.toString(), "")
                .getBytes(StandardCharsets.UTF_8).length;
        List<TokenLimitRetention.Shape> shapes = TokenLimitRetention.shapes(valueBytes, maxStringChars, valueTokens);
        for (TokenLimitRetention.Shape shape : shapes) {
            String value = shape.json().apply(valueTokens);
            String body = TokenLimitRetention.updateBody(version, field.toString(), value);
            long tokens = TokenLimitRetention.tokens(jsonMapper, body);
            assertThat(tokens).as(shape.name() + " — 문서 토큰 ≤ 상한").isLessThanOrEqualTo(maxTokens);
            TokenLimitRetention.Measured measured = TokenLimitRetention.measure(jsonMapper, body, requestType);
            if (shape.fillLength() > 0) {
                // 원소마다 한 글자 더 길면 문서 상한을 넘는다(= 설정된 상한에서 문서를 채우는 최대) — 문자열 상한에 먼저 닿았으면 그 길이
                assertThat(measured.documentBytes() + (valueTokens - 2L) > maxDocumentBytes || shape.fillLength() == maxStringChars)
                        .as(shape.name() + " — 본문 " + measured.documentBytes() + " B 가 문서 상한 " + maxDocumentBytes
                                + " B 를 채운다 (2단계 리뷰 R1)").isTrue();
            }
            HttpOutcome http = httpAllocation(path, body, 400);
            assertThat(http.code()).as(shape.name() + " — 상한 안의 문서는 읽힌다(형식 오류가 아니다)").isNotEqualTo("MALFORMED_REQUEST");
            report.row(shape.name(), PerformanceReport.number(tokens), PerformanceReport.number(measured.documentBytes()),
                    mb(measured.allocated()), mb(measured.retained()), String.format(Locale.ROOT, "%.1f", measured.parseMillis()),
                    http.status() + " " + http.code(), String.format(Locale.ROOT, "%.1f", http.medianMillis()), mb(http.allocated()));
            if (measured.retained() > worstRetained) {
                worstRetained = measured.retained();
                worstShape = shape.name();
                worstBody = body.getBytes(StandardCharsets.UTF_8);
            }
        }
        String over = TokenLimitRetention.updateBody(version, field.toString(), shapes.getFirst().json().apply(valueTokens + 1));
        HttpOutcome rejected = httpAllocation(path, over, 400);
        assertThat(rejected.code()).as("상한 + 1 토큰 → 400 MALFORMED_REQUEST (P8-FIX-B3 상한이 켜져 있다)").isEqualTo("MALFORMED_REQUEST");
        report.row("(대조) 정수 배열 — 상한 + 1 토큰", PerformanceReport.number(maxTokens + 1), PerformanceReport.number(over.length()),
                "-", "-", "-", rejected.status() + " " + rejected.code(), String.format(Locale.ROOT, "%.1f", rejected.medianMillis()),
                mb(rejected.allocated()));
        assertThat(count("SELECT version FROM tasks WHERE id = ?", task)).as("거부된 요청은 Task 를 바꾸지 않는다").isEqualTo(version);

        int threads = Integer.parseInt(environment.getProperty("server.tomcat.threads.max", "200"));
        long heap = TokenLimitRetention.maxHeap();
        long used = TokenLimitRetention.usedAfterGc();
        report.seed(String.format(Locale.ROOT, "토큰 상한 보존량(P8-FIX-B3 R5): 가장 큰 모양 = %s — 요청 하나 %.1f MB · 요청 스레드 상한 %d (server.tomcat"
                        + ".threads.max) × %.1f MB = %.0f MB ↔ 이 JVM 최대 힙 %.0f MiB (GC 뒤 사용 %.0f MiB) · 남은 힙을 채우는 동시 요청 ≈ %d",
                worstShape, worstRetained / 1e6, threads, worstRetained / 1e6, threads * worstRetained / 1e6, heap / 1048576.0,
                used / 1048576.0, worstRetained == 0 ? 0 : (heap - used) / worstRetained));
        if (worstBody != null) {
            concurrentRetention(path, worstBody, worstShape);
        }
    }

    /** 요청 하나를 {@value TokenLimitRetention#TIMED} 번 — 상태·code(같아야 한다)·시간 중앙값·JVM 전체 할당(최소). */
    private HttpOutcome httpAllocation(String path, String body, int status) {
        List<Double> millis = new ArrayList<>();
        long allocated = Long.MAX_VALUE;
        String code = null;
        for (int run = 0; run < TokenLimitRetention.TIMED; run++) {
            long before = TokenLimitRetention.totalAllocated();
            HttpBrowser.Response response = m.patchJson(path, body).expect(status);
            allocated = Math.min(allocated, TokenLimitRetention.totalAllocated() - before);
            millis.add(response.millis());
            String current = response.json().read("$.code", String.class);
            assertThat(code == null ? current : code).as("같은 요청은 같은 code").isEqualTo(current);
            code = current;
        }
        List<Double> sorted = millis.stream().sorted().toList();
        return new HttpOutcome(status, code, sorted.get((sorted.size() - 1) / 2), allocated);
    }

    private record HttpOutcome(int status, String code, double medianMillis, long allocated) {
    }

    /** 가장 큰 모양 {@value #RETENTION_CONCURRENCY} 개를 같은 세션으로 동시에 — 모두 400·OOM 없음, 걸린 시간·GC·Old 영역 최대(판정 아님). */
    private void concurrentRetention(String path, byte[] body, String shape) throws Exception {
        List<java.lang.management.MemoryPoolMXBean> heapPools = java.lang.management.ManagementFactory.getMemoryPoolMXBeans()
                .stream().filter(pool -> pool.getType() == java.lang.management.MemoryType.HEAP).toList();
        List<java.lang.management.GarbageCollectorMXBean> collectors =
                java.lang.management.ManagementFactory.getGarbageCollectorMXBeans();
        long usedBefore = TokenLimitRetention.usedAfterGc();
        heapPools.forEach(java.lang.management.MemoryPoolMXBean::resetPeakUsage);
        long gcCount = collectors.stream().mapToLong(java.lang.management.GarbageCollectorMXBean::getCollectionCount).sum();
        long gcMillis = collectors.stream().mapToLong(java.lang.management.GarbageCollectorMXBean::getCollectionTime).sum();
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(RETENTION_CONCURRENCY);
        long started = System.nanoTime();
        List<Integer> statuses;
        try {
            java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1);
            List<java.util.concurrent.Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < RETENTION_CONCURRENCY; i++) {
                futures.add(pool.submit(() -> {
                    go.await();
                    return m.sendJsonWithoutCookieUpdate("PATCH", path, body).status();
                }));
            }
            go.countDown();
            statuses = new ArrayList<>();
            for (java.util.concurrent.Future<Integer> future : futures) {
                statuses.add(future.get(3, java.util.concurrent.TimeUnit.MINUTES));
            }
        } finally {
            pool.shutdownNow();
        }
        double wall = (System.nanoTime() - started) / 1e6;
        String peaks = heapPools.stream().map(heapPool -> heapPool.getName() + " 최대 " + PerformanceReport.number(heapPool
                .getPeakUsage().getUsed() / 1048576) + " MiB").collect(Collectors.joining(" · "));
        long gcAfter = collectors.stream().mapToLong(java.lang.management.GarbageCollectorMXBean::getCollectionCount).sum();
        long gcMillisAfter = collectors.stream().mapToLong(java.lang.management.GarbageCollectorMXBean::getCollectionTime).sum();
        assertThat(statuses).as("동시 " + RETENTION_CONCURRENCY + " — 모두 400 (OOM·500 없음)").containsOnly(400);
        report.seed(String.format(Locale.ROOT, "토큰 상한 동시 %d (%s — 같은 세션, 동시에 시작): 모두 400 · %.0f ms · GC %d회 %d ms · 시작 전 GC 뒤"
                        + " 힙 %.0f MiB · %s", RETENTION_CONCURRENCY, shape, wall, gcAfter - gcCount, gcMillisAfter - gcMillis,
                usedBefore / 1048576.0, peaks));
    }

    /** 앱의 JSON 읽기 상한 하나({@code JsonInputConfiguration} 의 패키지 전용 상수 — 리플렉션, 정수형은 long 으로 넓힌다). */
    private static long jsonInputLimit(String name) throws ReflectiveOperationException {
        var limit = Class.forName("com.taskflow.shared.presentation.web.JsonInputConfiguration").getDeclaredField(name);
        limit.setAccessible(true);
        return limit.getLong(null);
    }

    private static String mb(long bytes) {
        return String.format(Locale.ROOT, "%.2f", bytes / 1e6);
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

    /** 기본 정렬의 마지막 페이지 번호(0부터) — 그 프로젝트의 활성 Task 수로. */
    private int lastPage(UUID project, int size) {
        return (int) ((activeTasks(Set.of(project)) - 1) / size);
    }

    /**
     * 리스트 기본 정렬의 기대 순서 — 계약 {@code TaskSort} 기본 {@code createdAt,desc} → 마지막 키 {@code id} 같은 방향(D-048 A-22). 앱의
     * SQL 을 다시 쓰지 않는다: 활성 행을 {@code ORDER BY id} 로 읽어 순번을 매기고(UUID 비교를 가정하지 않음 — {@link DashboardOracle} 와
     * 같은 방식) Java 로 정렬한다.
     */
    private List<UUID> listDefaultOrder(UUID project) {
        record Row(UUID id, Instant created, int rank) {
        }
        List<Row> rows = jdbcTemplate.query("SELECT id, created_at FROM tasks WHERE project_id = ? AND archived_at IS NULL"
                + " ORDER BY id", (rs, n) -> new Row(rs.getObject("id", UUID.class), JdbcValues.getInstant(rs, "created_at"), n),
                project);
        return rows.stream().sorted(Comparator.comparing(Row::created).thenComparingInt(Row::rank).reversed())
                .map(Row::id).toList();
    }

    /** 페이지 항목 = 기대 순서의 그 구간(순서까지). */
    private static String checkPageIds(HttpBrowser.Response response, List<UUID> order, int page, int size) {
        List<String> ids = response.json().read("$.items[*].id");
        List<String> expected = order.subList(page * size, Math.min(order.size(), (page + 1) * size)).stream()
                .map(UUID::toString).toList();
        assertThat(ids).as("page %d 항목 = 기본 정렬(createdAt desc → id desc)의 그 구간", page).containsExactlyElementsOf(expected);
        return "항목 = 기대 순서 [" + PerformanceReport.number((long) page * size) + ", "
                + PerformanceReport.number((long) page * size + ids.size()) + ")";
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
     * 타임라인 — Task 는 WBS 전위 순서(D-131 — WBS-07 전에는 {@code startDate} 순, 기대값은 {@link #wbsPreorder}) 앞에서부터 상한까지(잘리면
     * 전위 앞부분), 간선은 양끝이 응답에 있는 것을 {@code id} 순으로 상한까지, 경고 = 그중 일정이 어긋난 것, 마일스톤 = 보관되지 않은 것,
     * {@code today} = 시드 기준.
     */
    private String checkTimeline(HttpBrowser.Response response, UUID project) {
        record Row(UUID id, UUID parent, long wbsPosition, LocalDate start, LocalDate due) {
        }
        List<Row> rows = jdbcTemplate.query("SELECT id, parent_task_id, wbs_position, start_date, due_date FROM tasks"
                        + " WHERE project_id = ? AND archived_at IS NULL", (rs, n) -> new Row(rs.getObject("id", UUID.class),
                        rs.getObject("parent_task_id", UUID.class), rs.getLong("wbs_position"),
                        JdbcValues.getLocalDate(rs, "start_date"), JdbcValues.getLocalDate(rs, "due_date")), project);
        List<Row> ordered = wbsPreorder(rows, Row::id, Row::parent, Row::wbsPosition);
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
        assertThat(ids).as("타임라인 Task — WBS 전위 앞에서부터(D-131)")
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
        return new RequestPlan(label, statements.size(), fullTaskScans, largeScans, globalRanges, forced, mismatches,
                statements.stream().map(sql -> sql.replaceAll("\\s+", " ")).toList());
    }

    /** 요청이 보낸 문장 중 {@code prefix} 로 시작하는 것의 번호 — 계획 표·{@link RequestPlan#forced} 의 {@code #n} 과 같이 1부터. */
    private static List<Integer> statementNumbers(RequestPlan plan, String prefix) {
        return IntStream.range(0, plan.compactSql().size()).filter(i -> plan.compactSql().get(i).startsWith(prefix))
                .mapToObj(i -> i + 1).toList();
    }

    /**
     * 리스트 기본 정렬 요청이 Q12 고정(P8-T08 ① — 항목 문장의 D-051 인덱스)을 실제로 쓰는가 — 개수 문장({@link #LIST_COUNT_STATEMENT}
     * 모양)이 아닌 문장의 고정 사용만 본다. 개수 문장도 같은 인덱스를 고정하므로(P8-FIX-B13) 그것까지 세면 항목 문장의 고정이 빠져도
     * 맞는다(P8-FIX-B15 ⑥).
     */
    private static boolean usesQ12Pin(RequestPlan plan) {
        List<String> countNumbers = statementNumbers(plan, LIST_COUNT_STATEMENT).stream().map(n -> "#" + n + " ").toList();
        return plan.forced().stream().anyMatch(use -> use.contains(" t ix_tasks__project_id_archived_at_created_at ✓")
                && countNumbers.stream().noneMatch(use::startsWith));
    }

    /** 요청 하나의 계획 요약 — {@code compactSql} 은 보낸 문장(공백 줄임, 힌트 글자 단언용 — P8-FIX-B13). */
    private record RequestPlan(String label, int statements, List<String> fullTaskScans, List<String> largeScans,
            List<String> globalRanges, List<String> forced, List<String> forcedMismatches, List<String> compactSql) {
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

    /**
     * WBS-02 기록(D-130) — 골격 문장(프로젝트 범위 읽기 응답마다 한 번, 카드 WBS-07 이 쓴다)을 대표 규모에서 V11 의 골격 인덱스로 실행한
     * 계획과 시간. {@code status_category} 는 골격 인덱스에 없어 행마다 기본 키 조회가 든다 — 같은 문장에서 그 열을 뺀(인덱스만 읽는) 변형과
     * 나란히 잰다. D-130: 30 ms 를 넘으면 V11 을 병합하기 전에 골격 인덱스에 {@code status_category} 를 더한다. 계획 가드: 골격 인덱스의
     * 범위(ref/range)이고 전체 훑기 0.
     */
    @Test
    @Order(14)
    void recordsTheWbsSkeletonStatementAtRepresentativeScale() {
        String skeleton = "SELECT id, parent_task_id, wbs_position, status_category FROM tasks"
                + " FORCE INDEX (ix_tasks__project_id_archived_at_parent_task_id_wbs_position)"
                + " WHERE project_id = '%s' AND archived_at IS NULL";
        String indexOnly = "SELECT id, parent_task_id, wbs_position FROM tasks"
                + " FORCE INDEX (ix_tasks__project_id_archived_at_parent_task_id_wbs_position)"
                + " WHERE project_id = '%s' AND archived_at IS NULL";
        UUID largest = uuid("SELECT project_id FROM tasks WHERE archived_at IS NULL GROUP BY project_id ORDER BY COUNT(*) DESC, project_id"
                + " LIMIT 1");
        Map<String, UUID> projects = new LinkedHashMap<>();
        projects.put("P101", p101);
        projects.put("P102", p102);
        projects.put("활성 최다", largest);
        report.table("기록 — WBS 골격 문장 (D-130, 카드 WBS-02 — V11 골격 인덱스, 30 ms 기준)", "프로젝트", "활성 Task",
                "열", "type · key · rows → r_rows · Extra", "ANALYZE 서버 ms", "왕복 ms (3회 중 최소)");
        for (Map.Entry<String, UUID> project : projects.entrySet()) {
            long active = count("SELECT COUNT(*) FROM tasks WHERE project_id = ? AND archived_at IS NULL", project.getValue());
            for (Map.Entry<String, String> variant : Map.of("+ status_category (골격)", skeleton, "인덱스만 (status_category 뺌)",
                    indexOnly).entrySet().stream().sorted(Map.Entry.comparingByKey()).toList()) {
                String sql = variant.getValue().formatted(project.getValue());
                Plan plan = plans.plan(sql);
                assertThat(plan.fullTaskScans()).as("골격 문장의 전체 훑기 — %s", sql).isEmpty();
                assertThat(plan.rows()).as("골격 인덱스를 쓴다 — %s", plan.rows())
                        .allSatisfy(row -> assertThat(row.key()).isEqualTo("ix_tasks__project_id_archived_at_parent_task_id_wbs_position"));
                String shape = plan.rows().stream().map(row -> row.type() + " · " + row.key() + " · " + row.rows() + " → "
                        + row.actualRows() + " · " + row.extra()).collect(Collectors.joining(" / "));
                double server = plans.analyzedMillis(sql);
                double roundTrip = roundTrip(sql);
                report.row(project.getKey(), PerformanceReport.number(active), variant.getKey(), shape,
                        String.format(Locale.ROOT, "%.2f", server), String.format(Locale.ROOT, "%.2f", roundTrip));
                explain.note("WBS 골격 " + project.getKey() + " " + variant.getKey() + ": " + shape + " — 서버 "
                        + String.format(Locale.ROOT, "%.2f", server) + " ms, 왕복 " + String.format(Locale.ROOT, "%.2f", roundTrip) + " ms");
            }
        }
    }

    /**
     * WBS-02 기록(D-130 — "가장 쓰기가 잦은 테이블에 인덱스 둘이 늘어나는 쓰기 비용은 WBS-02·WBS-07 이 잰다"): V11 의 골격 인덱스
     * {@value #SKELETON_INDEX} 가 흔한 Task 쓰기에 더하는 서버 쪽 몫. <b>측정 DB 에서만</b> 그 인덱스를 지웠다 다시 만든다 — 단계 A 있음(V11
     * 그대로) → B 없음 → A′ 있음(다시), 같은 묶음 문장(P101 의 활성 행 1,000 — 트랜잭션 안에서 실행 후 ROLLBACK, {@value #CANDIDATE_BULK_REPEATS}회
     * 중앙값). 부모 FK 자식 인덱스 {@code ix_tasks__project_id_parent_task_id_wbs_position} 은 재지 않는다 — 지우면 InnoDB 가 FK 를 위해
     * 같은 앞부분의 인덱스를 스스로 만든다(그 전 V5 의 부모 인덱스를 잇는 것이라 늘어난 인덱스가 아니다).
     */
    @Test
    @Order(15)
    void recordsTheWbsSkeletonIndexWriteCost() throws SQLException {
        assertThat(database.name).as("측정 DB 에서만 인덱스를 지운다").startsWith(RepresentativeSeedDatabase.MEASUREMENT);
        CoveringIndexCandidate bulkRunner = new CoveringIndexCandidate(database.name);
        UUID notStarted = uuid("SELECT id FROM workflow_statuses WHERE project_id = ? AND category = 'NOT_STARTED' AND archived_at IS NULL"
                + " ORDER BY position LIMIT 1", p101);
        UUID inProgress = uuid("SELECT id FROM workflow_statuses WHERE project_id = ? AND category = 'IN_PROGRESS' AND archived_at IS NULL"
                + " ORDER BY position LIMIT 1", p101);
        String batch = " WHERE project_id = ? AND archived_at IS NULL ORDER BY id LIMIT 1000";
        String copyColumns = String.join(", ", bulkRunner.insertableTaskColumns());
        String copySelect = bulkRunner.insertableTaskColumns().stream().map(column -> switch (column) {
            case "id" -> "UUID_v7()";
            case "version" -> "0";
            default -> column;
        }).collect(Collectors.joining(", "));
        Map<String, Object[]> statements = new LinkedHashMap<>();
        statements.put("생성 — createTask 모양 INSERT 1,000 (활성 행 복사, 새 UUIDv7 — 보조 인덱스마다 한 항목)", new Object[] {
            "INSERT INTO tasks (" + copyColumns + ") SELECT " + copySelect + " FROM tasks" + batch, p101});
        statements.put("수정 — 제목", new Object[] {"UPDATE tasks SET title = CONCAT(LEFT(title, 190), ' ·')" + batch, p101});
        statements.put("수정 — 시작·마감 +1일", new Object[] {"UPDATE tasks SET start_date = start_date + INTERVAL 1 DAY,"
                + " due_date = due_date + INTERVAL 1 DAY" + batch, p101});
        // 대입은 왼쪽부터 — 둘째 식은 바뀐 status_id 를 본다(Order 12 와 같은 문장 모양). 복합 FK 가 (상태, 카테고리) 짝을 확인한다.
        statements.put("상태 — 진행 전 ↔ 진행 중", new Object[] {"UPDATE tasks SET status_id = IF(status_category = 'NOT_STARTED', ?, ?),"
                + " status_category = IF(status_id = ?, 'IN_PROGRESS', 'NOT_STARTED') WHERE project_id = ? AND archived_at IS NULL"
                + " AND status_category IN ('NOT_STARTED', 'IN_PROGRESS') ORDER BY id LIMIT 1000", inProgress, notStarted, inProgress, p101});
        statements.put("보관 — archived_at 설정 (골격 인덱스 키가 바뀐다)", new Object[] {"UPDATE tasks SET archived_at = '2026-11-30 00:00:00',"
                + " archived_by = created_by" + batch, p101});
        List<String> phases = List.of("A 골격 인덱스 있음 (V11)", "B 없음", "A′ 있음 (다시)");
        Map<String, Map<String, CoveringIndexCandidate.Bulk>> bulks = new LinkedHashMap<>();
        try {
            for (String phase : phases) {
                if (phase.startsWith("B ")) {
                    skeletonIndexDdl("DROP INDEX " + SKELETON_INDEX + " ON tasks");
                } else if (phase.startsWith("A′")) {
                    skeletonIndexDdl("CREATE INDEX " + SKELETON_INDEX + " ON tasks (project_id, archived_at, parent_task_id, wbs_position)");
                }
                assertThat(count("SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'tasks'"
                        + " AND index_name = ?", SKELETON_INDEX)).as(phase).isEqualTo(phase.startsWith("B ") ? 0 : 1);
                for (Map.Entry<String, Object[]> statement : statements.entrySet()) {
                    Object[] spec = statement.getValue();
                    Object[] params = java.util.Arrays.copyOfRange(spec, 1, spec.length);
                    bulks.computeIfAbsent(statement.getKey(), key -> new LinkedHashMap<>())
                            .put(phase, bulkRunner.bulk((String) spec[0], CANDIDATE_BULK_REPEATS, params));
                }
            }
        } finally {
            if (count("SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'tasks'"
                    + " AND index_name = ?", SKELETON_INDEX) == 0) {
                skeletonIndexDdl("CREATE INDEX " + SKELETON_INDEX + " ON tasks (project_id, archived_at, parent_task_id, wbs_position)");
            }
        }
        report.table("기록 — WBS 골격 인덱스의 쓰기 비용 (D-130, 카드 WBS-02 — 측정 DB 에서만 A 있음 → B 없음 → A′ 있음, P101 활성 행 1,000 묶음 문장,"
                        + " JDBC 직접·트랜잭션 안에서 실행 후 ROLLBACK, " + CANDIDATE_BULK_REPEATS + "회 중앙값)", "문장", "행",
                "A 있음 ms", "B 없음 ms", "A′ 있음 ms", "인덱스 몫 ms = (A + A′)/2 − B", "비율 (몫 / B)", "행당 µs A / B / A′");
        bulks.forEach((label, byPhase) -> {
            CoveringIndexCandidate.Bulk a = byPhase.get(phases.get(0));
            CoveringIndexCandidate.Bulk b = byPhase.get(phases.get(1));
            CoveringIndexCandidate.Bulk a2 = byPhase.get(phases.get(2));
            double share = (a.median() + a2.median()) / 2 - b.median();
            report.row(label, a.rows(), PerformanceReport.ms(a.median()), PerformanceReport.ms(b.median()), PerformanceReport.ms(a2.median()),
                    String.format(Locale.ROOT, "%+.2f", share), String.format(Locale.ROOT, "%+.1f%%", 100 * share / b.median()),
                    String.format(Locale.ROOT, "%.2f / %.2f / %.2f", a.microsPerRow(), b.microsPerRow(), a2.microsPerRow()));
            explain.note(String.format(Locale.ROOT, "WBS 골격 인덱스 쓰기 비용 — %s: 행 %d · 중앙값 A %.2f / B %.2f / A′ %.2f ms → 몫 %+.2f ms (%+.1f%%)"
                    + " · 전체 %s / %s / %s", label, a.rows(), a.median(), b.median(), a2.median(), share, 100 * share / b.median(),
                    a.millis(), b.millis(), a2.millis()));
        });
    }

    private static final String SKELETON_INDEX = "ix_tasks__project_id_archived_at_parent_task_id_wbs_position";

    /** 측정 DB 의 골격 인덱스 DDL — 뒤에 통계를 다시 잰다(단계마다 같은 조건). */
    private void skeletonIndexDdl(String ddl) throws SQLException {
        try (Connection root = RepresentativeSeedDatabase.rootOn(database.name); Statement statement = root.createStatement()) {
            statement.execute(ddl);
            statement.execute("ANALYZE TABLE tasks");
        }
    }

    private static double seconds(Duration duration) {
        return duration.toNanos() / 1e9;
    }
}
