package com.taskflow.performance;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.DocumentContext;
import com.taskflow.performance.PerformanceSeed.ProjectTasks;
import com.taskflow.performance.PerformanceSeed.TaskRow;
import com.taskflow.support.MariaDbTestContainer;
import com.taskflow.support.api.MilestoneApi;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.task.domain.TaskPolicies;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.IntStream;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

/**
 * NFR-123 — 보드·타임라인 조회 성능 (테스트 전략 §12·§13.6, P5-T07).
 *
 * <p><b>판정</b>: 활성 2,000 Task 의 대표 프로젝트(상태 4종 · 담당자 7명 + 미배정 · 우선순위 5종 · 일정 있는/없는/한쪽만 · 하위 Task 200 ·
 * 보관 Task 222 · 대표 의존성 · 활성 마일스톤 8개 + 보관 1개)에서 {@code getBoard}·{@code getTimeline} 의 p95 &lt; 1,000 ms — 워밍업 20회 뒤
 * 순차 200회(NFR-122 의 방식 — NFR-123 "같은 조건"). 분포는 §12 의 대표 규모(진행 전 50% · 완료 35% · 취소 5% · 보관 10%, 하위 Task 10%,
 * 측정 사용자 담당 20%)를 따른다.
 *
 * <p><b>기록</b>(판정 없이 수치와 응답 확인 — 워밍업 5회 뒤 순차 30회): 활성 2,500(응답 2,000 + {@code truncated}, 열 {@code taskCount} 는
 * 실제 — L-11·D-048 A-04, 판정은 Phase 7), 활성 20,000(P5-S-05 회귀 — 수정 전 보드·타임라인·리스트 약 50 s, D-069), 간선 98,725 그래프의
 * 타임라인(간선 응답 상한 5,000 · {@code truncated} · 응답 크기 — P5-S-04), 연결 Task 1,000 인 마일스톤의 리스트·보드·목록·타임라인(D-064 SPI
 * 의 Task ID 집합 필터).
 *
 * <p>측정 사용자는 측정 프로젝트 모두의 MEMBER 다. 다른 워크스페이스의 소음 프로젝트(5,000 Task — 측정 사용자에게 보이지 않는다)와 다른 측정
 * 프로젝트가 같은 테이블에 있어(합계 약 3.4만 Task) 프로젝트 범위 조건이 앞단에서 걸리는지가 수치에 드러난다(§12 측정 사용자 배치). 시드는
 * 측정 전에 모두 넣고 {@code ANALYZE TABLE} 로 통계를 만든다. 응답마다 내용(개수·{@code truncated}·간선·경고·마일스톤 집계)을 시드에서 계산한
 * 기대값과 맞춰 본다 — 틀린 응답을 잰 수치가 아니게.
 *
 * <p><b>WBS-07(AC-389 일부 — D-130·D-131)</b>: 타임라인 {@code tasks} 는 WBS 전위 순서다(기대값은 {@link #wbsPreorder} — 앱의
 * {@code TaskTree} 와 따로 쓴 것). 5단계 트리로 묶은 활성 2,000 Task 프로젝트의 보드·타임라인(p95 &lt; 1,000 ms)·리스트(p95 &lt; 500 ms —
 * NFR-122)·깊이 4 잎 상세를 {@code depth}·{@code wbsCode}·{@code progress} 와 함께 재고, 계획 가드는 그 요청들과 활성 20,000 프로젝트의
 * 읽기가 보낸 {@code tasks} SELECT 를 본다 — 전체 훑기 0, 고정한 인덱스 그대로, 골격 문장 요청마다 하나.
 */
@Tag("performance")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class BoardTimelinePerformanceTest extends PerformanceTestBase {

    /** NFR-123 — 활성 2,000 Task 프로젝트의 보드·타임라인 p95 기준(ms). */
    static final double NFR_123_P95_MS = 1_000;
    /** NFR-122 — {@code listTasks} p95 기준(ms) — AC-389 의 5단계 트리 기록. */
    static final double NFR_122_P95_MS = 500;
    /** 골격 인덱스(D-130 — {@code JdbcTaskQueryRepository.SKELETON_INDEX}). */
    private static final String SKELETON_INDEX = "ix_tasks__project_id_archived_at_parent_task_id_wbs_position";
    /** 리스트 개수·타임라인 id 문장의 고정 인덱스({@code JdbcTaskQueryRepository.PROJECT_COUNT_INDEX}). */
    private static final String LIST_COUNT_INDEX = "ix_tasks__project_id_archived_at_created_at";
    /** 보드 열 개수 문장의 고정 인덱스({@code JdbcTaskQueryRepository.STATUS_SCOPE_INDEX}). */
    private static final String BOARD_COUNT_INDEX = "ix_tasks__project_id_archived_at_status_id_position";
    /**
     * {@code rootTaskId}(D-131)의 조건 — {@code TaskFilterSql} 이 범위({@code t.project_id = ? AND t.archived_at IS NULL}) 바로 뒤에 붙인다.
     * {@code summariesByIds}·{@code countsByTask} 의 {@code t.id IN} 은 보관 조건보다 앞이라 이 글자가 없다.
     * 마일스톤 필터({@code TaskScope.onlyTaskIds} — {@code AND t.id IN (:onlyTaskIds)})도 범위 바로 뒤에 붙어 같은 글자를 낸다:
     * 이 검사가 rootTaskId 만 가리키는 것은 계획 가드 요청에 마일스톤 필터가 없기 때문이다(WBS-13 리뷰).
     */
    private static final String SUBTREE_FILTER = " AND t.archived_at IS NULL AND t.id IN (";

    private static final int JUDGED_WARMUP = 20;
    private static final int JUDGED_RUNS = 200;
    private static final int RECORD_WARMUP = 5;
    private static final int RECORD_RUNS = 30;

    private static final List<String> CATEGORIES = List.of("NOT_STARTED", "IN_PROGRESS", "DONE", "CANCELLED");
    private static final List<String> PRIORITIES = List.of("NONE", "LOW", "MEDIUM", "HIGH", "URGENT");
    private static final Instant SEED_START = Instant.parse("2026-09-01T00:00:00Z");

    private PerformanceSeed seed;
    private RegisteredUser owner;
    private RegisteredUser measurer;
    private List<RegisteredUser> assignees;
    private HttpBrowser browser;

    private SeededProject judged;
    private SeededProject over;
    private SeededProject large;
    private SeededProject dense;
    private SeededProject linked;
    private String bigMilestone;
    private FiveLevelTree tree;

    @BeforeAll
    void seedEverythingBeforeMeasuring() {
        report = new PerformanceReport(getClass().getSimpleName(), "보드·타임라인 성능 — NFR-123 판정 + 기록 (P5-T07)");
        report.environment(PerformanceEnvironment.describe(jdbcTemplate));
        seed = seed();
        long started = System.nanoTime();
        TestApi api = new TestApi(mockMvc);
        owner = api.register("perf-owner", "ko", "성능 소유자");
        measurer = api.register("perf-measurer", "ko", "성능 측정자");
        assignees = IntStream.rangeClosed(1, 6).mapToObj(i -> api.register("perf-assignee" + i, "ko", "성능 담당자 " + i))
                .toList();
        String workspace = ProjectWorld.createWorkspace(owner, "성능 W");
        ProjectWorld.addWorkspaceMember(owner, workspace, measurer, "MEMBER");
        assignees.forEach(user -> ProjectWorld.addWorkspaceMember(owner, workspace, user, "MEMBER"));
        Random random = new Random(20_261_101L);

        judged = representative(project(workspace, "대표 2,000"), "대표 2,000",
                counts(600, 511, 778, 111), 200, 222, 0.5, 0.15, random);
        milestones(judged, 8, 120, 40, random);
        over = representative(project(workspace, "초과 2,500"), "초과 2,500", counts(1_000, 700, 600, 200), 250, 0, 0.5,
                0.1, random);
        large = representative(project(workspace, "대형 20,000"), "대형 20,000", counts(8_000, 6_000, 5_000, 1_000), 0,
                0, 0, 0, random);
        dense = dense(project(workspace, "밀집 그래프"));
        linked = representative(project(workspace, "마일스톤 1,000"), "마일스톤 1,000", counts(800, 600, 450, 150), 0, 0,
                0.3, 0, random);
        bigMilestone = milestones(linked, 5, 0, 0, random);
        tree = fiveLevel(project(workspace, "5단계 2,000"), random);
        noise(api, random);
        seed.analyze();
        report.seed(String.format(Locale.ROOT, "합계: tasks %,d행 · task_dependencies %,d행 · milestone_tasks %,d행 — 시드 %.1f s"
                        + " (API 준비 + SQL 배치 + ANALYZE)",
                seed.count("SELECT COUNT(*) FROM tasks"), seed.count("SELECT COUNT(*) FROM task_dependencies"),
                seed.count("SELECT COUNT(*) FROM milestone_tasks"), (System.nanoTime() - started) / 1e9));
        browser = login(measurer);
    }

    @AfterAll
    void writeReport() {
        if (report != null) {
            report.write();
        }
    }

    // ── 판정 ─────────────────────────────────────────────────────────────────────

    @Test
    @Order(1)
    @Tag("NFR-123")
    void nfr123BoardAndTimelineOfA2000ActiveTaskProjectStayUnderOneSecondAtP95() {
        standardTable("판정 — NFR-123: 활성 2,000 Task 대표 프로젝트 (p95 < 1,000 ms)");
        Sample board = measure("getBoard", JUDGED_WARMUP, JUDGED_RUNS, 200,
                i -> browser.get(TaskApi.boardPath(judged.project)));
        record(judged.label, board, verdict(board), checkBoard(board.last(), judged, row -> true, false));
        Sample timeline = measure("getTimeline", JUDGED_WARMUP, JUDGED_RUNS, 200,
                i -> browser.get(TaskApi.timelinePath(judged.project)));
        record(judged.label, timeline, verdict(timeline), checkTimeline(timeline.last(), judged, judged.active));

        SoftAssertions.assertSoftly(soft -> {
            soft.assertThat(board.latency().p95()).as("NFR-123 getBoard p95 (ms) — 활성 2,000").isLessThan(NFR_123_P95_MS);
            soft.assertThat(timeline.latency().p95()).as("NFR-123 getTimeline p95 (ms) — 활성 2,000")
                    .isLessThan(NFR_123_P95_MS);
        });
    }

    // ── 기록 ─────────────────────────────────────────────────────────────────────

    @Test
    @Order(2)
    void recordsA2500ActiveTaskProjectWhoseViewsAreTruncated() {
        standardTable("기록 — 활성 2,500: 응답 상한 2,000 초과 (L-11·D-048 A-04 — 판정은 Phase 7)");
        Sample board = measure("getBoard", RECORD_WARMUP, RECORD_RUNS, 200,
                i -> browser.get(TaskApi.boardPath(over.project)));
        record(over.label, board, reference(board), checkBoard(board.last(), over, row -> true, true));
        Sample timeline = measure("getTimeline", RECORD_WARMUP, RECORD_RUNS, 200,
                i -> browser.get(TaskApi.timelinePath(over.project)));
        record(over.label, timeline, reference(timeline), checkTimeline(timeline.last(), over, over.active));
    }

    @Test
    @Order(3)
    void records20000ActiveTaskProjectAsASubtaskCountRegression() {
        standardTable("기록 — 활성 20,000: P5-S-05 회귀 (수정 전 보드·타임라인·리스트 약 50 s — D-069)");
        Sample board = measure("getBoard", RECORD_WARMUP, RECORD_RUNS, 200,
                i -> browser.get(TaskApi.boardPath(large.project)));
        record(large.label, board, reference(board), checkBoard(board.last(), large, row -> true, true));
        Sample timeline = measure("getTimeline", RECORD_WARMUP, RECORD_RUNS, 200,
                i -> browser.get(TaskApi.timelinePath(large.project)));
        record(large.label, timeline, reference(timeline), checkTimeline(timeline.last(), large, large.active));
        for (int size : new int[] {20, 100}) {
            Sample list = measure("listTasks size=" + size, RECORD_WARMUP, RECORD_RUNS, 200,
                    i -> browser.get(TaskApi.tasksPath(large.project) + "?size=" + size));
            record(large.label, list, "기록 (NFR-122 대상 — Phase 7)", checkPage(list.last(), large.active.size(), size));
        }
        String filter = "?assigneeId=" + measurer.id() + "&sort=dueDate,asc&size=100";
        long mine = large.active.stream().filter(row -> measurer.id().equals(row.assigneeId())).count();
        Sample filtered = measure("listTasks 담당자+정렬 size=100", RECORD_WARMUP, RECORD_RUNS, 200,
                i -> browser.get(TaskApi.tasksPath(large.project) + filter));
        record(large.label, filtered, "기록 (NFR-122 대상 — Phase 7)", checkPage(filtered.last(), mine, 100));
    }

    @Test
    @Order(4)
    void recordsTheTimelineOfADenseDependencyGraph() {
        standardTable("기록 — 간선 98,725 그래프 (Task 2,000 × 앞 이웃 50): 간선 응답 상한 5,000 (P5-S-04 — D-069·D-071)");
        Sample timeline = measure("getTimeline", RECORD_WARMUP, RECORD_RUNS, 200,
                i -> browser.get(TaskApi.timelinePath(dense.project)));
        record(dense.label, timeline, "기록 (수정 전 HTTP 1,001 ms · 40.8 MB)",
                checkTimeline(timeline.last(), dense, dense.active));
        Sample board = measure("getBoard", RECORD_WARMUP, RECORD_RUNS, 200,
                i -> browser.get(TaskApi.boardPath(dense.project)));
        record(dense.label, board, reference(board), checkBoard(board.last(), dense, row -> true, false));
    }

    @Test
    @Order(5)
    void recordsAMilestoneWith1000LinkedTasks() {
        standardTable("기록 — 연결 Task 1,000 마일스톤 (D-064 — SPI 가 준 Task ID 집합으로 거른다)");
        Set<UUID> members = linked.tasksOf(bigMilestone);
        List<TaskRow> linkedRows = linked.active.stream().filter(row -> members.contains(row.id())).toList();
        String query = "?milestoneId=" + bigMilestone;
        for (int size : new int[] {20, 100}) {
            Sample list = measure("listTasks milestoneId size=" + size, RECORD_WARMUP, RECORD_RUNS, 200,
                    i -> browser.get(TaskApi.tasksPath(linked.project) + query + "&size=" + size));
            record(linked.label, list, "기록", checkPage(list.last(), linkedRows.size(), size));
        }
        Sample board = measure("getBoard milestoneId", RECORD_WARMUP, RECORD_RUNS, 200,
                i -> browser.get(TaskApi.boardPath(linked.project) + query));
        record(linked.label, board, reference(board),
                checkBoard(board.last(), linked, row -> members.contains(row.id()), false));
        Sample list = measure("listMilestones", RECORD_WARMUP, RECORD_RUNS, 200,
                i -> browser.get(MilestoneApi.milestonesPath(linked.project)));
        record(linked.label, list, "기록", checkMilestones(list.last(), "$.items", linkedRows.size()));
        Sample timeline = measure("getTimeline", RECORD_WARMUP, RECORD_RUNS, 200,
                i -> browser.get(TaskApi.timelinePath(linked.project)));
        record(linked.label, timeline, reference(timeline), checkTimeline(timeline.last(), linked, linked.active) + "; "
                + checkMilestones(timeline.last(), "$.milestones", linkedRows.size()));
        Sample filtered = measure("getTimeline milestoneId", RECORD_WARMUP, RECORD_RUNS, 200,
                i -> browser.get(TaskApi.timelinePath(linked.project) + query));
        record(linked.label, filtered, reference(filtered), checkTimeline(filtered.last(), linked, linkedRows));
    }

    /**
     * AC-389 일부 (WBS-07 — D-129·D-130·D-131): 활성 2,000 Task 를 5단계 트리 하나로 묶은 프로젝트(1 / 10 / 40 / 200 / 1,749)의 읽기 — 보드·
     * 타임라인 p95 &lt; 1,000 ms, {@code listTasks} p95 &lt; 500 ms(NFR-122), 깊이 4 잎 {@code getTask}. 응답마다 계층 값을 시드에서 따로
     * 계산한 값과 맞춘다: 타임라인은 전위 순서 그대로 모든 Task 의 {@code depth}, 뿌리의 {@code progress}(잎만, CANCELLED 제외), 깊이 4 잎의
     * {@code wbsCode}·{@code progress = null}.
     */
    @Test
    @Order(6)
    @Tag("AC-389")
    void recordsTheReadsOfA2000TaskFiveLevelTree() {
        standardTable("기록 — 5단계 트리 활성 2,000 (WBS-07, AC-389 일부: 보드·타임라인 p95 < 1,000 ms · listTasks p95 < 500 ms)");
        SeededProject project = tree.project();
        Sample board = measure("getBoard", RECORD_WARMUP, RECORD_RUNS, 200, i -> browser.get(TaskApi.boardPath(project.project)));
        record(project.label, board, verdict(board), checkBoard(board.last(), project, row -> true, false) + "; "
                + checkHierarchy(board.last(), "$.columns[*].tasks[*]"));
        Sample timeline = measure("getTimeline", RECORD_WARMUP, RECORD_RUNS, 200,
                i -> browser.get(TaskApi.timelinePath(project.project)));
        record(project.label, timeline, verdict(timeline), checkTimeline(timeline.last(), project, project.active) + "; "
                + checkTimelineDepths(timeline.last()) + "; " + checkHierarchy(timeline.last(), "$.tasks[*]"));
        Sample list = measure("listTasks size=100", RECORD_WARMUP, RECORD_RUNS, 200,
                i -> browser.get(TaskApi.tasksPath(project.project) + "?size=100"));
        record(project.label, list, list.latency().p95() < NFR_122_P95_MS ? "통과 (p95 < 500)" : "미달 (p95 ≥ 500)",
                checkPage(list.last(), project.active.size(), 100) + "; " + checkHierarchy(list.last(), "$.items[*]"));
        Sample detail = measure("getTask (깊이 4 잎)", RECORD_WARMUP, RECORD_RUNS, 200,
                i -> browser.get(TaskApi.taskPath(tree.leaf().toString())));
        DocumentContext leaf = detail.last().json();
        assertThat(leaf.read("$.depth", Integer.class)).as("깊이 4 잎 — depth").isEqualTo(4);
        assertThat(leaf.read("$.wbsCode", String.class)).as("깊이 4 잎 — wbsCode").isEqualTo(tree.leafCode());
        assertThat(leaf.read("$.progress", Object.class)).as("잎 — progress null").isNull();
        assertThat(leaf.read("$.ancestors.length()", Integer.class)).as("조상 넷").isEqualTo(4);
        record(project.label, detail, "기록", "depth 4 · wbsCode " + tree.leafCode() + " · progress null · 조상 4");
        // WBS-08 — getTaskTree: 필터 없음(활성 트리 전체 2,000 — 상한 그대로) · leafOnly=true(잎 + 조상 맥락 = 다시 2,000)
        Sample treeAll = measure("getTaskTree", RECORD_WARMUP, RECORD_RUNS, 200,
                i -> browser.get(TaskApi.treePath(project.project)));
        record(project.label, treeAll, verdict(treeAll), checkTree(treeAll.last(), false) + "; "
                + checkHierarchy(treeAll.last(), "$.nodes[*]"));
        Sample treeLeaves = measure("getTaskTree leafOnly=true", RECORD_WARMUP, RECORD_RUNS, 200,
                i -> browser.get(TaskApi.treePath(project.project) + "?leafOnly=true"));
        record(project.label, treeLeaves, verdict(treeLeaves), checkTree(treeLeaves.last(), true) + "; "
                + checkHierarchy(treeLeaves.last(), "$.nodes[*]"));
        report.note(String.format(Locale.ROOT, "5단계 트리 2,000 (WBS-08): getTaskTree p95 %s ms · getTaskTree leafOnly=true p95 %s ms"
                        + " — 골격 한 문장 + (필터면) id 문장 + 창의 행 문장 (D-130·D-131).",
                PerformanceReport.ms(treeAll.latency().p95()), PerformanceReport.ms(treeLeaves.latency().p95())));
        report.note(String.format(Locale.ROOT, "5단계 트리 2,000 (WBS-07): getBoard p95 %s ms · getTimeline p95 %s ms · listTasks size=100"
                        + " p95 %s ms · getTask(깊이 4 잎) p95 %s ms — 골격 문장 한 번으로 depth·wbsCode·progress·subtaskCount (D-130).",
                PerformanceReport.ms(board.latency().p95()), PerformanceReport.ms(timeline.latency().p95()),
                PerformanceReport.ms(list.latency().p95()), PerformanceReport.ms(detail.latency().p95())));
        SoftAssertions.assertSoftly(soft -> {
            soft.assertThat(board.latency().p95()).as("AC-389 getBoard p95 (ms) — 5단계 2,000").isLessThan(NFR_123_P95_MS);
            soft.assertThat(timeline.latency().p95()).as("AC-389 getTimeline p95 (ms) — 5단계 2,000").isLessThan(NFR_123_P95_MS);
            soft.assertThat(list.latency().p95()).as("AC-389 listTasks p95 (ms) — 5단계 2,000 (NFR-122)").isLessThan(NFR_122_P95_MS);
            soft.assertThat(treeAll.latency().p95()).as("AC-389 getTaskTree p95 (ms) — 5단계 2,000").isLessThan(NFR_123_P95_MS);
            soft.assertThat(treeLeaves.latency().p95()).as("AC-389 getTaskTree leafOnly p95 (ms) — 5단계 2,000")
                    .isLessThan(NFR_123_P95_MS);
        });
    }

    /**
     * 계획 가드 (AC-388·AC-389 — D-130 고정 규칙): 5단계 트리의 보드·타임라인·리스트·깊이 4 잎 상세와 활성 20,000 프로젝트의 보드·타임라인·
     * 리스트가 보낸 {@code tasks} SELECT 의 계획(ANALYZE) — 전체 훑기 0, 고정한 인덱스 그대로. 골격 문장(골격 인덱스 고정)은 요청마다 정확히
     * 하나, 타임라인의 "id 만 거른 문장"은 리스트 개수와 같은 인덱스를 고정하고 행 문장은 기본 키로 읽는다. {@code rootTaskId}(D-131)는
     * 뿌리를 주어 하위 트리 2,000 ID 전부가 {@code t.id IN (…)} 으로 가는 가장 큰 경우를 트리·보드·타임라인·리스트에서 본다(WBS-08 리뷰
     * R2 — 큰 IN 목록이 보드 계획을 뒤집지 않는지).
     */
    @Test
    @Order(7)
    @Tag("AC-388")
    @Tag("AC-389")
    void theReadStatementsOfTheTreeAndThe20000TaskProjectHaveNoFullScans() throws SQLException {
        QueryPlans plans = new QueryPlans(MariaDbTestContainer.started().getDatabaseName());
        Map<String, String> requests = new LinkedHashMap<>();
        String treeProject = tree.project().project;
        requests.put("5단계 2,000 getBoard", TaskApi.boardPath(treeProject));
        requests.put("5단계 2,000 getTimeline", TaskApi.timelinePath(treeProject));
        requests.put("5단계 2,000 listTasks size=100", TaskApi.tasksPath(treeProject) + "?size=100");
        requests.put("5단계 2,000 getTask (깊이 4 잎)", TaskApi.taskPath(tree.leaf().toString()));
        requests.put("5단계 2,000 getTaskTree", TaskApi.treePath(treeProject));
        requests.put("5단계 2,000 getTaskTree leafOnly", TaskApi.treePath(treeProject) + "?leafOnly=true");
        requests.put("5단계 2,000 listTasks rootTaskId·leafOnly", TaskApi.tasksPath(treeProject) + "?size=100&rootTaskId="
                + tree.root() + "&leafOnly=true");
        requests.put("5단계 2,000 getBoard leafOnly", TaskApi.boardPath(treeProject) + "?leafOnly=true");
        requests.put("5단계 2,000 getTaskTree rootTaskId", TaskApi.treePath(treeProject) + "?rootTaskId=" + tree.root());
        requests.put("5단계 2,000 getBoard rootTaskId", TaskApi.boardPath(treeProject) + "?rootTaskId=" + tree.root());
        requests.put("5단계 2,000 getTimeline rootTaskId", TaskApi.timelinePath(treeProject) + "?rootTaskId="
                + tree.root());
        requests.put("활성 20,000 getTaskTree", TaskApi.treePath(large.project));
        requests.put("활성 20,000 getTaskTree leafOnly", TaskApi.treePath(large.project) + "?leafOnly=true");
        requests.put("활성 20,000 getBoard", TaskApi.boardPath(large.project));
        requests.put("활성 20,000 getTimeline", TaskApi.timelinePath(large.project));
        requests.put("활성 20,000 listTasks size=100", TaskApi.tasksPath(large.project) + "?size=100");
        SoftAssertions softly = new SoftAssertions();
        int checked = 0;
        for (Map.Entry<String, String> request : requests.entrySet()) {
            List<String> statements = plans.capture(() -> browser.get(request.getValue()).expect(200));
            List<String> skeletons = statements.stream().filter(sql -> sql.contains(SKELETON_INDEX)).toList();
            softly.assertThat(skeletons).as("%s — 골격 문장(골격 인덱스 고정) 정확히 하나 (D-130)", request.getKey()).hasSize(1);
            if (request.getKey().contains("getTimeline")) {
                softly.assertThat(statements).as("%s — id 만 거른 문장은 리스트 개수와 같은 인덱스 고정", request.getKey())
                        .anyMatch(sql -> sql.startsWith("SELECT t.id FROM tasks t FORCE INDEX (" + LIST_COUNT_INDEX + ")"));
                softly.assertThat(statements).as("%s — 창의 행 문장은 기본 키 고정", request.getKey())
                        .anyMatch(sql -> sql.contains("FROM tasks t FORCE INDEX (PRIMARY)"));
            }
            if (request.getKey().contains("getTaskTree")) {
                softly.assertThat(statements).as("%s — 창의 행 문장은 기본 키 고정 (WBS-08)", request.getKey())
                        .anyMatch(sql -> sql.contains("FROM tasks t FORCE INDEX (PRIMARY)"));
                softly.assertThat(statements.stream().anyMatch(sql -> sql.startsWith("SELECT t.id FROM tasks t FORCE INDEX ("
                        + LIST_COUNT_INDEX + ")"))).as("%s — 필터가 있을 때만 id 문장", request.getKey())
                        .isEqualTo(request.getKey().contains("leafOnly") || request.getKey().contains("rootTaskId"));
            }
            // rootTaskId 의 t.id IN (…) 은 필터 문장(TaskFilterSql — id·개수 문장)의 조건이어야 한다. 창의 행 문장(summariesByIds)·마일스톤
            // 집계(countsByTask)도 t.id IN 을 쓰므로 "어느 문장에든 있다" 로는 부족하다(WBS-13 — WBS-08 c2): 그 문장의 머리와 범위 바로 뒤의
            // 글자(SUBTREE_FILTER)로 묶는다. rootTaskId 가 없는 요청에는 그 글자가 없다.
            softly.assertThat(statements.stream().anyMatch(sql -> sql.contains(SUBTREE_FILTER)))
                    .as("%s — 하위 트리 조건(범위 뒤 t.id IN)은 rootTaskId 가 있을 때만", request.getKey())
                    .isEqualTo(request.getKey().contains("rootTaskId"));
            if (request.getKey().contains("rootTaskId")) {
                String filterStatement = subtreeFilterStatement(request.getKey());
                softly.assertThat(statements).as("%s — 하위 트리는 필터 문장의 t.id IN (…) (D-131): %s…", request.getKey(),
                        filterStatement).anyMatch(sql -> sql.startsWith(filterStatement) && sql.contains(SUBTREE_FILTER));
            }
            if (request.getKey().contains("leafOnly")) {
                softly.assertThat(statements).as("%s — leafOnly 는 부모 인덱스 고정 스칼라 하위 쿼리 (D-069 P5-S-05)", request.getKey())
                        .anyMatch(sql -> sql.contains("(SELECT 1 FROM tasks c FORCE INDEX"
                                + " (ix_tasks__project_id_parent_task_id_wbs_position)") && sql.contains("LIMIT 1) IS NULL"));
            }
            for (String sql : statements) {
                if (QueryPlans.taskAliases(sql).isEmpty()) {
                    continue;
                }
                QueryPlans.Plan plan = plans.plan(sql);
                String label = request.getKey() + " · " + QueryPlans.abbreviate(sql, 120);
                report.note("계획 가드 (WBS-07): " + label + " — " + plan.taskAccess());
                softly.assertThat(plan.fullTaskScans()).as("tasks 전체 훑기 없음: %s", label).isEmpty();
                softly.assertThat(plan.forcedTaskIndexMismatches()).as("고정한 인덱스 그대로: %s", label).isEmpty();
                checked++;
            }
        }
        report.note(String.format(Locale.ROOT, "계획 가드 (WBS-07): 요청 %d · tasks SELECT %d — 전체 훑기·고정 어긋남은 위 줄마다.",
                requests.size(), checked));
        softly.assertAll();
    }

    /**
     * {@code rootTaskId} 요청에서 하위 트리 조건을 받는 필터 문장의 머리 — 보드는 열 개수({@code boardCountSql}), 리스트는 개수
     * ({@code pageCountSql}), 트리·타임라인은 id 만 거른 문장({@code timelineIdsSql}).
     */
    private static String subtreeFilterStatement(String request) {
        if (request.contains("getBoard")) {
            return "SELECT t.status_id, COUNT(*) AS task_count FROM tasks t FORCE INDEX (" + BOARD_COUNT_INDEX
                    + ") WHERE t.project_id = ";
        }
        if (request.contains("listTasks")) {
            return "SELECT COUNT(*) FROM tasks t FORCE INDEX (" + LIST_COUNT_INDEX + ") WHERE t.project_id = ";
        }
        return "SELECT t.id FROM tasks t FORCE INDEX (" + LIST_COUNT_INDEX + ") WHERE t.project_id = ";
    }

    // ── 판정·확인 ───────────────────────────────────────────────────────────────────

    private static String verdict(Sample sample) {
        return sample.latency().p95() < NFR_123_P95_MS ? "통과 (p95 < 1,000)" : "미달 (p95 ≥ 1,000)";
    }

    private static String reference(Sample sample) {
        return "기록 (참고: 같은 기준이면 " + (sample.latency().p95() < NFR_123_P95_MS ? "< 1,000" : "≥ 1,000 — 넘음") + ")";
    }

    /** 보드 — 열 {@code taskCount} = 실제 개수(잘려도), 카드 = 열 순서로 앞에서부터 상한까지, {@code truncated}. */
    private String checkBoard(HttpBrowser.Response response, SeededProject project, Predicate<TaskRow> filter,
            boolean truncated) {
        DocumentContext json = response.json();
        List<Integer> expected = project.columnCounts(filter);
        int total = expected.stream().mapToInt(Integer::intValue).sum();
        List<Integer> counts = json.read("$.columns[*].taskCount");
        List<Integer> cards = new ArrayList<>();
        int columns = json.read("$.columns.length()");
        for (int i = 0; i < columns; i++) {
            cards.add(json.read("$.columns[" + i + "].tasks.length()"));
        }
        assertThat(counts).as("열 taskCount = 실제 개수(잘려도 — L-11)").containsExactlyElementsOf(expected);
        assertThat(cards.stream().mapToInt(Integer::intValue).sum()).as("카드 수")
                .isEqualTo(Math.min(total, TaskPolicies.MAX_VIEW_TASKS));
        assertThat(json.read("$.truncated", Boolean.class)).as("truncated").isEqualTo(truncated);
        assertThat(total > TaskPolicies.MAX_VIEW_TASKS).as("시드 전제 — 잘림 여부").isEqualTo(truncated);
        return "열 taskCount " + counts + " · 카드 " + cards + " · truncated=" + truncated;
    }

    /**
     * 타임라인 — Task 는 WBS 전위 순서(D-131 — WBS-07 전에는 {@code startDate} 순) 앞에서부터 2,000(잘리면 전위 앞부분), 간선은 양끝이
     * 응답에 있는 것을 id 순으로 5,000 까지, 경고는 담긴 간선 중 일정이 어긋난 것, 마일스톤은 보관되지 않은 것. 전위는 프로젝트의 활성 트리
     * 전체로 정하고 {@code candidates}(필터에 맞는 것)만 남긴다.
     */
    private String checkTimeline(HttpBrowser.Response response, SeededProject project, List<TaskRow> candidates) {
        Set<UUID> matched = new HashSet<>(candidates.stream().map(TaskRow::id).toList());
        List<TaskRow> ordered = wbsPreorder(project.active, TaskRow::id, TaskRow::parentId, TaskRow::wbsPosition).stream()
                .filter(row -> matched.contains(row.id()))
                .toList();
        List<TaskRow> shown = ordered.subList(0, Math.min(ordered.size(), TaskPolicies.MAX_VIEW_TASKS));
        Map<UUID, TaskRow> byId = new LinkedHashMap<>();
        shown.forEach(row -> byId.put(row.id(), row));
        List<UUID[]> among = project.edges.stream().filter(pair -> byId.containsKey(pair[0]) && byId.containsKey(pair[1]))
                .toList();
        List<UUID[]> kept = among.subList(0, Math.min(among.size(), TaskPolicies.MAX_TIMELINE_DEPENDENCIES));
        long conflicts = kept.stream()
                .filter(pair -> TaskPolicies.isScheduleConflict(byId.get(pair[0]).dueDate(), byId.get(pair[1]).startDate()))
                .count();
        boolean truncated = ordered.size() > shown.size() || among.size() > kept.size();

        DocumentContext json = response.json();
        List<String> taskIds = json.read("$.tasks[*].id");
        int dependencies = json.read("$.dependencies.length()");
        int warnings = json.read("$.warnings.length()");
        int milestones = json.read("$.milestones.length()");
        assertThat(taskIds).as("타임라인 Task — WBS 전위 앞에서부터(D-131)")
                .containsExactlyElementsOf(shown.stream().map(row -> row.id().toString()).toList());
        assertThat(dependencies).as("간선 — 양끝이 응답에 있는 것, 상한 5,000").isEqualTo(kept.size());
        assertThat(warnings).as("경고 — 담긴 간선 중 일정 어긋남").isEqualTo((int) conflicts);
        assertThat(milestones).as("보관되지 않은 마일스톤").isEqualTo(project.activeMilestones);
        assertThat(json.read("$.truncated", Boolean.class)).as("truncated").isEqualTo(truncated);
        return String.format(Locale.ROOT, "Task %,d · 간선 %,d (양끝 응답 안 %,d) · 경고 %,d · 마일스톤 %d · truncated=%s",
                taskIds.size(), dependencies, among.size(), warnings, milestones, truncated);
    }

    /**
     * 계층 값(WBS-07) — 응답의 Task 마다 {@code depth}·{@code wbsCode}·{@code progress}·{@code subtaskCount} 를 시드에서 계산한 값과 맞춘다(보드
     * 카드·타임라인 막대·리스트 항목 — AC-384 의 "같은 값").
     */
    private String checkHierarchy(HttpBrowser.Response response, String items) {
        List<Map<String, Object>> tasks = response.json().read(items);
        int summaries = 0;
        for (Map<String, Object> task : tasks) {
            UUID id = UUID.fromString((String) task.get("id"));
            assertThat(task.get("depth")).as("depth %s", id).isEqualTo(tree.depths().get(id));
            assertThat(task.get("wbsCode")).as("wbsCode %s", id).isEqualTo(tree.codes().get(id));
            assertThat(task.get("subtaskCount")).as("subtaskCount %s", id).isEqualTo(tree.childCounts().getOrDefault(id, 0));
            int[] progress = tree.progress().get(id);
            assertThat(task.get("progress")).as("progress %s", id)
                    .isEqualTo(progress == null ? null : Map.of("done", progress[0], "total", progress[1]));
            summaries += progress == null ? 0 : 1;
        }
        int[] root = tree.progress().get(tree.root());
        return String.format(Locale.ROOT, "계층 값 %,d 건 일치 (요약 %,d · 뿌리 progress %d/%d)", tasks.size(), summaries, root[0], root[1]);
    }

    /**
     * 트리(WBS-08) — 노드 = 활성 2,000 전부(전위 순서의 depth), 잘리지 않음. {@code leafOnly} 면 맥락({@code matched=false}) = 요약 수(시드에서
     * 보관되지 않은 자식이 있는 Task), 아니면 모두 {@code matched}.
     */
    private String checkTree(HttpBrowser.Response response, boolean leafOnly) {
        DocumentContext json = response.json();
        List<Integer> depths = json.read("$.nodes[*].depth");
        List<Integer> expected = wbsPreorder(tree.project().active, TaskRow::id, TaskRow::parentId, TaskRow::wbsPosition).stream()
                .map(row -> tree.depths().get(row.id())).toList();
        assertThat(depths).as("트리 depth — 전위 순서").containsExactlyElementsOf(expected);
        assertThat(json.read("$.truncated", Boolean.class)).as("트리 truncated").isFalse();
        List<Boolean> matched = json.read("$.nodes[*].matched");
        long context = matched.stream().filter(value -> !value).count();
        assertThat(context).as("맥락 행").isEqualTo(leafOnly ? tree.progress().size() : 0);
        // 맞는 노드(와 맥락 노드)의 부모는 모두 응답에 있고 자기보다 앞에 있다(D-131 — 거른 트리도 조상을 맥락으로 싣는다, WBS-13).
        List<Map<String, Object>> nodes = json.read("$.nodes[*]");
        Set<Object> seen = new HashSet<>();
        for (Map<String, Object> node : nodes) {
            Object parent = node.get("parentTaskId");
            if (parent != null) {
                assertThat(seen).as("노드 %s 의 부모가 앞에 있다 (matched=%s)", node.get("id"), node.get("matched"))
                        .contains(parent);
            }
            seen.add(node.get("id"));
        }
        return String.format(Locale.ROOT, "노드 %,d 전위 일치 · 맥락 %,d · 부모 모두 앞", depths.size(), context);
    }

    /** 타임라인의 {@code depth} 열 — 전위 순서 그대로(시드의 깊이). */
    private String checkTimelineDepths(HttpBrowser.Response response) {
        List<Integer> depths = response.json().read("$.tasks[*].depth");
        List<Integer> expected = wbsPreorder(tree.project().active, TaskRow::id, TaskRow::parentId, TaskRow::wbsPosition).stream()
                .map(row -> tree.depths().get(row.id())).toList();
        assertThat(depths).as("타임라인 depth — 전위 순서").containsExactlyElementsOf(expected);
        return "depth 0..4 전위 순서 일치 (깊이 4 " + depths.stream().filter(depth -> depth == 4).count() + ")";
    }

    private static String checkPage(HttpBrowser.Response response, long total, int size) {
        DocumentContext json = response.json();
        Number totalElements = json.read("$.totalElements");
        int items = json.read("$.items.length()");
        assertThat(totalElements.longValue()).as("totalElements").isEqualTo(total);
        assertThat(items).as("items").isEqualTo((int) Math.min(total, size));
        return String.format(Locale.ROOT, "totalElements %,d · items %d", totalElements.longValue(), items);
    }

    /** 마일스톤 목록(또는 타임라인의 마일스톤) — 큰 마일스톤의 {@code taskCounts.total} 이 연결 Task 수. */
    private String checkMilestones(HttpBrowser.Response response, String array, int bigTotal) {
        DocumentContext json = response.json();
        int items = json.read(array + ".length()");
        List<Integer> totals = json.read(array + "[?(@.id == '" + bigMilestone + "')].taskCounts.total");
        assertThat(items).as("보관되지 않은 마일스톤 수").isEqualTo(linked.activeMilestones);
        assertThat(totals).as("큰 마일스톤의 taskCounts.total").containsExactly(bigTotal);
        return "마일스톤 " + items + " · 큰 마일스톤 taskCounts.total " + totals.getFirst();
    }

    // ── 시드 ─────────────────────────────────────────────────────────────────────

    private static Map<String, Integer> counts(int notStarted, int inProgress, int done, int cancelled) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        counts.put("NOT_STARTED", notStarted);
        counts.put("IN_PROGRESS", inProgress);
        counts.put("DONE", done);
        counts.put("CANCELLED", cancelled);
        return counts;
    }

    /** 소유자가 만든 프로젝트 — 측정 사용자·담당자 6명을 MEMBER 로(담당자 FK 는 프로젝트 구성원). */
    private String project(String workspace, String name) {
        String project = ProjectWorld.createProject(owner, workspace, "성능 " + name);
        ProjectWorld.addProjectMember(owner, project, measurer, "MEMBER");
        assignees.forEach(user -> ProjectWorld.addProjectMember(owner, project, user, "MEMBER"));
        return project;
    }

    /**
     * 대표 모양 — 카테고리별 활성 수(섞어서), 그중 하위 Task {@code subtasks} 개(앞 50개 최상위 Task 아래 고루 — 부모당 200 이하), 보관
     * {@code archived} 개(최상위, 고루 섞임), 의존성 = 만든 순서의 이웃(확률 {@code neighbourEdge}) + 가까운 뒤(2~20칸, 확률 {@code nearEdge})
     * — 앞 → 뒤로만 이어 순환이 없다.
     */
    private SeededProject representative(String project, String label, Map<String, Integer> counts, int subtasks,
            int archived, double neighbourEdge, double nearEdge, Random random) {
        long started = System.nanoTime();
        UUID projectId = UUID.fromString(project);
        ProjectTasks tasks = seed.project(projectId, owner.id(), SEED_START);
        List<String> pool = new ArrayList<>();
        CATEGORIES.forEach(category -> pool.addAll(Collections.nCopies(counts.getOrDefault(category, 0), category)));
        Collections.shuffle(pool, random);
        int top = pool.size() - subtasks;
        int archiveEvery = archived == 0 ? Integer.MAX_VALUE : Math.max(1, top / archived);
        int archivedLeft = archived;
        List<TaskRow> active = new ArrayList<>(pool.size());
        for (int i = 0; i < top; i++) {
            if (archivedLeft > 0 && i % archiveEvery == archiveEvery - 1) {
                addTask(tasks, CATEGORIES.get(random.nextInt(CATEGORIES.size())), null,
                        label + " 보관 업무 " + i, random, owner.id());
                archivedLeft--;
            }
            active.add(addTask(tasks, pool.get(i), null, label + " 업무 %05d".formatted(i), random, null));
        }
        for (; archivedLeft > 0; archivedLeft--) {
            addTask(tasks, CATEGORIES.get(random.nextInt(CATEGORIES.size())), null, label + " 보관 업무 끝", random,
                    owner.id());
        }
        int parents = Math.min(50, top);
        for (int j = 0; j < subtasks; j++) {
            TaskRow parent = active.get(j % parents);
            active.add(addTask(tasks, pool.get(top + j), parent.id(), label + " 하위 업무 %05d".formatted(j), random, null));
        }
        tasks.insert();
        assertThat(seed.count("SELECT COUNT(*) FROM tasks WHERE project_id = ? AND archived_at IS NULL", projectId))
                .as("시드 — 활성 수").isEqualTo(active.size());
        assertThat(seed.count("SELECT COUNT(*) FROM tasks WHERE project_id = ? AND archived_at IS NOT NULL", projectId))
                .as("시드 — 보관 수").isEqualTo(archived);
        assertThat(seed.count("SELECT COUNT(*) FROM tasks WHERE project_id = ? AND parent_task_id IS NOT NULL", projectId))
                .as("시드 — 하위 Task 수").isEqualTo(subtasks);
        List<UUID[]> pairs = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (int i = 0; i + 1 < active.size(); i++) {
            if (random.nextDouble() < neighbourEdge) {
                pair(pairs, seen, active.get(i), active.get(i + 1));
            }
            if (random.nextDouble() < nearEdge) {
                int j = i + 2 + random.nextInt(19);
                if (j < active.size()) {
                    pair(pairs, seen, active.get(i), active.get(j));
                }
            }
        }
        if (!pairs.isEmpty()) {
            seed.insertDependencies(projectId, owner.id(), pairs);
        }
        SeededProject seeded = new SeededProject(project, label, active, pairs);
        long conflicts = pairs.stream().filter(pair -> TaskPolicies.isScheduleConflict(seeded.row(pair[0]).dueDate(),
                seeded.row(pair[1]).startDate())).count();
        report.seed(String.format(Locale.ROOT, "%s: 활성 %,d (%s), 하위 %,d, 보관 %,d, 담당 측정자 %,d·미배정 %,d, 일정 둘 다 %,d·"
                        + "한쪽 %,d·없음 %,d, 의존성 %,d (일정 어긋남 %,d) — %.1f s",
                label, active.size(), seeded.columnCounts(row -> true), subtasks, archived,
                active.stream().filter(row -> measurer.id().equals(row.assigneeId())).count(),
                active.stream().filter(row -> row.assigneeId() == null).count(),
                active.stream().filter(row -> row.startDate() != null && row.dueDate() != null).count(),
                active.stream().filter(row -> (row.startDate() == null) != (row.dueDate() == null)).count(),
                active.stream().filter(row -> row.startDate() == null && row.dueDate() == null).count(), pairs.size(),
                conflicts, (System.nanoTime() - started) / 1e9));
        return seeded;
    }

    /** 간선 98,725 — Task 2,000(일정이 모두 겹친다 → 모든 간선이 경고 후보) × 앞 이웃 50(B1 측정과 같은 모양, 각 Task 의 의존성 ≤ 100). */
    private SeededProject dense(String project) {
        long started = System.nanoTime();
        UUID projectId = UUID.fromString(project);
        ProjectTasks tasks = seed.project(projectId, owner.id(), SEED_START);
        List<TaskRow> active = new ArrayList<>();
        for (int i = 0; i < 2_000; i++) {
            active.add(tasks.add("NOT_STARTED", null, "밀집 업무 %04d".formatted(i), null, "NONE", LocalDate.of(2026, 1, 1),
                    LocalDate.of(2026, 12, 31), null));
        }
        tasks.insert();
        List<UUID[]> pairs = new ArrayList<>();
        for (int i = 0; i < active.size(); i++) {
            for (int j = i + 1; j <= i + 50 && j < active.size(); j++) {
                pairs.add(new UUID[] {active.get(i).id(), active.get(j).id()});
            }
        }
        seed.insertDependencies(projectId, owner.id(), pairs);
        report.seed(String.format(Locale.ROOT, "밀집 그래프: 활성 %,d (모두 할 일·일정 2026-01-01~12-31), 의존성 %,d — %.1f s",
                active.size(), pairs.size(), (System.nanoTime() - started) / 1e9));
        return new SeededProject(project, "밀집 그래프", active, pairs);
    }

    /**
     * 마일스톤 {@code count} 개(API — MANAGER)를 만들고 섞은 활성 Task 를 SQL 로 연결한다: 첫 마일스톤(큰 것)에 {@code perMilestone} 이 0 이면
     * 1,000, 나머지는 {@code perMilestone} 이 0 이면 100. {@code archivedLinks} 가 있으면 마일스톤 하나를 더 만들어 연결한 뒤 보관한다(연결은
     * 유지 — FR-123). 큰 마일스톤의 ID 를 돌려준다.
     */
    private String milestones(SeededProject project, int count, int perMilestone, int archivedLinks, Random random) {
        long started = System.nanoTime();
        List<TaskRow> shuffled = new ArrayList<>(project.active);
        Collections.shuffle(shuffled, random);
        int cursor = 0;
        String first = null;
        UUID projectId = UUID.fromString(project.project);
        for (int i = 0; i < count; i++) {
            int size = perMilestone > 0 ? perMilestone : (i == 0 ? 1_000 : 100);
            String id = MilestoneApi.createMilestone(owner, project.project, project.label + " 마일스톤 " + (i + 1),
                    today().plusDays(7L * (i + 1)).toString());
            List<UUID> taskIds = shuffled.subList(cursor, cursor + size).stream().map(TaskRow::id).toList();
            seed.link(projectId, UUID.fromString(id), taskIds);
            project.link(id, taskIds);
            cursor += size;
            first = first == null ? id : first;
        }
        project.activeMilestones = count;
        if (archivedLinks > 0) {
            String archived = MilestoneApi.createMilestone(owner, project.project, project.label + " 지난 마일스톤",
                    today().minusDays(30).toString());
            List<UUID> taskIds = shuffled.subList(cursor, cursor + archivedLinks).stream().map(TaskRow::id).toList();
            seed.link(projectId, UUID.fromString(archived), taskIds);
            project.link(archived, taskIds);
            MilestoneApi.archive(owner, project.project, archived).expectStatus(200);
        }
        report.seed(String.format(Locale.ROOT, "%s 마일스톤: 활성 %d (연결 %s)%s — %.1f s", project.label, count,
                perMilestone > 0 ? "각 " + perMilestone : "1,000 + 나머지 각 100",
                archivedLinks > 0 ? " + 보관 1 (연결 " + archivedLinks + ")" : "", (System.nanoTime() - started) / 1e9));
        return Objects.requireNonNull(first);
    }

    /**
     * 5단계 트리(WBS-07 — {@code LeafScheduleRollupPerformanceTest} 와 같은 모양): 뿌리 1 → 10 → 40 → 200 → 잎 1,749(깊이 3 부모에 돌아가며).
     * 상태는 네 범주를 섞고(잎의 CANCELLED 는 진척에서 빠진다), 잎의 날짜는 {@link #schedule}, 요약의 날짜는 아래에서 위로 집계한 값(D-129 —
     * 앱이 만들 값과 같다). 기대값(깊이·WBS 코드·자식 수·진척)은 시드의 모양에서 따로 계산한다.
     */
    private FiveLevelTree fiveLevel(String project, Random random) {
        long started = System.nanoTime();
        int size = 2_000;
        int[] fanOut = {10, 4, 5};
        List<Integer> parents = new ArrayList<>(List.of(-1));
        List<Integer> depthOf = new ArrayList<>(List.of(0));
        List<Integer> level = List.of(0);
        for (int depth = 1; depth <= fanOut.length; depth++) {
            List<Integer> next = new ArrayList<>();
            for (int parent : level) {
                for (int i = 0; i < fanOut[depth - 1]; i++) {
                    parents.add(parent);
                    depthOf.add(depth);
                    next.add(parents.size() - 1);
                }
            }
            level = next;
        }
        for (int i = 0; parents.size() < size; i++) {
            parents.add(level.get(i % level.size()));
            depthOf.add(4);
        }
        Set<Integer> summaries = new HashSet<>(parents);
        LocalDate[] starts = new LocalDate[size];
        LocalDate[] dues = new LocalDate[size];
        for (int n = 0; n < size; n++) {
            if (!summaries.contains(n)) {
                LocalDate[] schedule = schedule(random);
                starts[n] = schedule[0];
                dues[n] = schedule[1];
            }
        }
        for (int n = size - 1; n > 0; n--) { // 자식은 부모보다 뒤 번호 — 거꾸로 돌면 아래에서 위로
            LocalDate low = starts[n] != null ? starts[n] : dues[n];
            LocalDate high = dues[n] != null ? dues[n] : starts[n];
            int p = parents.get(n);
            if (low != null) {
                starts[p] = starts[p] == null || low.isBefore(starts[p]) ? low : starts[p];
                dues[p] = dues[p] == null || high.isAfter(dues[p]) ? high : dues[p];
            }
        }
        ProjectTasks tasks = seed.project(UUID.fromString(project), owner.id(), SEED_START);
        List<TaskRow> rows = new ArrayList<>();
        for (int n = 0; n < size; n++) {
            UUID parentId = parents.get(n) < 0 ? null : rows.get(parents.get(n)).id();
            rows.add(tasks.add(CATEGORIES.get(n % CATEGORIES.size()), parentId, "5단계 업무 %04d".formatted(n),
                    assignee(random), PRIORITIES.get(random.nextInt(PRIORITIES.size())), starts[n], dues[n], null));
        }
        tasks.insert();
        Map<UUID, Integer> depths = new HashMap<>();
        Map<UUID, Integer> childCounts = new HashMap<>();
        Map<UUID, String> codes = new HashMap<>();
        Map<UUID, int[]> progress = new HashMap<>();
        Map<Integer, Integer> rank = new HashMap<>();
        for (int n = 0; n < size; n++) { // 형제는 만든 순서 = wbs_position 순(시드가 맨 뒤에 붙인다)
            UUID id = rows.get(n).id();
            int p = parents.get(n);
            depths.put(id, depthOf.get(n));
            int position = rank.merge(p, 1, Integer::sum);
            codes.put(id, p < 0 ? Integer.toString(position) : codes.get(rows.get(p).id()) + "." + position);
            if (p >= 0) {
                childCounts.merge(rows.get(p).id(), 1, Integer::sum);
            }
        }
        for (int n = size - 1; n >= 0; n--) { // 잎의 몫(CANCELLED 제외 total, DONE)을 조상마다 더한다
            if (summaries.contains(n)) {
                continue;
            }
            String category = rows.get(n).category();
            for (int p = parents.get(n); p >= 0; p = parents.get(p)) {
                int[] counts = progress.computeIfAbsent(rows.get(p).id(), id -> new int[2]);
                counts[0] += category.equals("DONE") ? 1 : 0;
                counts[1] += category.equals("CANCELLED") ? 0 : 1;
            }
        }
        int leaf = size - 1;
        assertThat(depthOf.get(leaf)).as("전제: 마지막 행은 깊이 4 잎").isEqualTo(4);
        assertThat(seed.count("SELECT COUNT(*) FROM tasks WHERE project_id = ? AND archived_at IS NULL", UUID.fromString(project)))
                .as("시드 — 활성 2,000").isEqualTo(size);
        SeededProject seeded = new SeededProject(project, "5단계 2,000", rows, List.of());
        report.seed(String.format(Locale.ROOT, "5단계 2,000: 활성 %,d — 5단계 트리 하나(1 / 10 / 40 / 200 / %,d), 상태 네 범주 섞음, 잎 날짜는"
                        + " 대표 분포 · 요약 날짜는 시드가 집계(D-129), 뿌리 진척 %d/%d — %.1f s", size, size - 251,
                progress.get(rows.getFirst().id())[0], progress.get(rows.getFirst().id())[1], (System.nanoTime() - started) / 1e9));
        return new FiveLevelTree(seeded, rows.getFirst().id(), rows.get(leaf).id(), codes.get(rows.get(leaf).id()), depths,
                codes, childCounts, progress);
    }

    /** 5단계 트리 시드와 그 기대값 — 깊이·WBS 코드·보관되지 않은 자식 수·요약의 진척 {done, total}(잎은 없음). */
    private record FiveLevelTree(SeededProject project, UUID root, UUID leaf, String leafCode, Map<UUID, Integer> depths,
            Map<UUID, String> codes, Map<UUID, Integer> childCounts, Map<UUID, int[]> progress) {
    }

    /** 다른 워크스페이스의 소음 — 측정 사용자는 구성원이 아니다(보이지 않아야 할 행). 10% 보관. */
    private void noise(TestApi api, Random random) {
        long started = System.nanoTime();
        RegisteredUser stranger = api.register("perf-stranger", "ko", "소음 소유자");
        String workspace = ProjectWorld.createWorkspace(stranger, "소음 W");
        String project = ProjectWorld.createProject(stranger, workspace, "소음 5,000");
        ProjectTasks tasks = seed.project(UUID.fromString(project), stranger.id(), SEED_START);
        for (int i = 0; i < 5_000; i++) {
            LocalDate[] schedule = schedule(random);
            tasks.add(CATEGORIES.get(random.nextInt(CATEGORIES.size())), null, "소음 업무 %04d".formatted(i),
                    random.nextBoolean() ? stranger.id() : null, PRIORITIES.get(random.nextInt(PRIORITIES.size())),
                    schedule[0], schedule[1], i % 10 == 9 ? stranger.id() : null);
        }
        tasks.insert();
        report.seed(String.format(Locale.ROOT, "소음(다른 워크스페이스, 측정 사용자 비구성원): Task 5,000 (보관 500) — %.1f s",
                (System.nanoTime() - started) / 1e9));
    }

    private TaskRow addTask(ProjectTasks tasks, String category, UUID parentId, String title, Random random,
            UUID archivedBy) {
        LocalDate[] schedule = schedule(random);
        return tasks.add(category, parentId, title, assignee(random), PRIORITIES.get(random.nextInt(PRIORITIES.size())),
                schedule[0], schedule[1], archivedBy);
    }

    /** 일정 — 65% 둘 다(오늘 −60 ~ +60일 시작, 0~30일 기간), 10% 마감만, 5% 시작만, 20% 없음 → 지연·임박이 섞인다. */
    private LocalDate[] schedule(Random random) {
        double draw = random.nextDouble();
        LocalDate today = today();
        if (draw < 0.65) {
            LocalDate start = today.minusDays(60).plusDays(random.nextInt(121));
            return new LocalDate[] {start, start.plusDays(random.nextInt(31))};
        }
        if (draw < 0.75) {
            return new LocalDate[] {null, today.minusDays(30).plusDays(random.nextInt(61))};
        }
        if (draw < 0.80) {
            return new LocalDate[] {today.minusDays(30).plusDays(random.nextInt(61)), null};
        }
        return new LocalDate[] {null, null};
    }

    /** 담당자 — 15% 미배정, 20% 측정 사용자, 나머지는 담당자 6명에 고루. */
    private UUID assignee(Random random) {
        double draw = random.nextDouble();
        if (draw < 0.15) {
            return null;
        }
        if (draw < 0.35) {
            return measurer.id();
        }
        return assignees.get(random.nextInt(assignees.size())).id();
    }

    private static void pair(List<UUID[]> pairs, Set<String> seen, TaskRow predecessor, TaskRow successor) {
        if (seen.add(predecessor.id() + ">" + successor.id())) {
            pairs.add(new UUID[] {predecessor.id(), successor.id()});
        }
    }

    /** 시드 결과 — 응답 기대값의 재료(활성 Task 는 만든 순서, 간선은 넣은 순서 = id 순). */
    private static final class SeededProject {

        final String project;
        final String label;
        final List<TaskRow> active;
        final List<UUID[]> edges;
        final Map<UUID, TaskRow> byId = new LinkedHashMap<>();
        final Map<String, Set<UUID>> milestoneTasks = new LinkedHashMap<>();
        int activeMilestones;

        SeededProject(String project, String label, List<TaskRow> active, List<UUID[]> edges) {
            this.project = project;
            this.label = label;
            this.active = List.copyOf(active);
            this.edges = List.copyOf(edges);
            active.forEach(row -> byId.put(row.id(), row));
        }

        TaskRow row(UUID id) {
            return byId.get(id);
        }

        void link(String milestoneId, Collection<UUID> taskIds) {
            milestoneTasks.computeIfAbsent(milestoneId, id -> new HashSet<>()).addAll(taskIds);
        }

        Set<UUID> tasksOf(String milestoneId) {
            return milestoneTasks.getOrDefault(milestoneId, Set.of());
        }

        /** 보드 열 순서(기본 상태 — 할 일·진행 중·완료·취소)의 카테고리별 활성 수. */
        List<Integer> columnCounts(Predicate<TaskRow> filter) {
            return CATEGORIES.stream()
                    .map(category -> (int) active.stream().filter(filter).filter(row -> row.category().equals(category))
                            .count())
                    .toList();
        }
    }
}
