package com.taskflow.performance;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.DocumentContext;
import com.taskflow.performance.PerformanceSeed.ProjectTasks;
import com.taskflow.performance.PerformanceSeed.TaskRow;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.task.application.port.TaskDependencyRepository;
import com.taskflow.task.domain.DependencyGraph;
import java.lang.management.ManagementFactory;
import java.lang.reflect.Field;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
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
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 의존성 추가({@code addTaskDependency}) 한 건의 비용 — 밀집 그래프·깊은 사슬에서의 순환 판정(D-069 P5-S-04 (b)·D-071, P5-T07 기록).
 *
 * <p>순환 판정({@code task.application.ReachableSuccessors})은 새 간선의 후행에서 너비 우선으로 단계마다 한 문장(후행 열 하나)을 묻고, 단계 수가
 * 문턱(현재 32 — {@code STEPWISE_LEVELS})을 넘으면 프로젝트 간선 전부(두 열)를 한 번 읽어 메모리에서 잇는다. 그래서 비용은 "단계 수 × 단계
 * 문장" 과 "프로젝트 간선 수" 사이에서 갈린다. 이 클래스는 둘을 다 잰다.
 *
 * <ul>
 *   <li><b>실제 HTTP</b>(워밍업 3 + 순차 20): 밀집 그래프(Task 2,000 × 앞 이웃 50 = 간선 98,725, 그 안에 가는 사슬 100)에서 일반(새 → 새)·
 *       최악(새 → t5: 도달 1,994·깊이 40)·순환 거부(깊이 28·31·32·33·40 — 문턱 전후)·가는 사슬(깊이 99), 사슬 3,000 의 새 → 머리(깊이 2,999)와
 *       순환 거부, 사슬 길이 8 ~ 128 의 새 → 머리(문턱 32 전후). 201 은 회차마다 새 선행 Task(SQL 로 미리 만든 간선 없는 Task)를 쓴다 — 후행의
 *       도달 집합은 그대로다(새 선행은 위쪽이다).</li>
 *   <li><b>문턱 모의</b>(서비스 밖, 같은 포트 문장): {@link TaskDependencyRepository#successorsOf}·{@link TaskDependencyRepository#edgesOf} 와
 *       {@link DependencyGraph#wouldCreateCycle} 로 {@code ReachableSuccessors} 와 같은 모양을 문턱만 바꿔(0 = 처음부터 전체 읽기 · 8 · 16 · 32 ·
 *       64 · 128 · 무제한 = 단계 조회만) 잰다 — 순환 판정 부분만의 시간·문장 수·읽은 행·할당. 운영 코드는 바꾸지 않는다. 트랜잭션·프로젝트
 *       잠금 밖(자동 커밋 SELECT)이라 HTTP 수치보다 판정 외 비용만큼 작다.</li>
 * </ul>
 * 시드: 그래프는 SQL(앱이 만들 수 있는 그래프 — 앞 → 뒤로만 이어 순환 없음, Task 당 의존성 ≤ 100), 사용자·프로젝트는 API.
 */
@Tag("performance")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class DependencyAddPerformanceTest extends PerformanceTestBase {

    private static final int WARMUP = 3;
    private static final int RUNS = 20;
    private static final int SIM_WARMUP = 2;
    private static final int SIM_RUNS = 15;
    private static final int[] CHAIN_LENGTHS = {8, 16, 24, 31, 32, 33, 34, 48, 64, 128};
    /** 모의할 문턱 — 0 = 첫 단계부터 전체 읽기, -1 = 무제한(단계 조회만). */
    private static final int[] THRESHOLDS = {0, 8, 16, 32, 64, 128, -1};
    private static final Instant SEED_START = Instant.parse("2026-09-01T00:00:00Z");

    @Autowired
    TaskDependencyRepository dependencies;

    private PerformanceSeed seed;
    private RegisteredUser owner;
    private RegisteredUser measurer;
    private HttpBrowser browser;
    private int currentThreshold;

    private Graph dense;
    private Graph longChain;
    private Graph chains;
    private final Map<Integer, UUID> chainHeads = new LinkedHashMap<>();
    private List<UUID> thinChain;

    @BeforeAll
    void seedGraphs() throws ReflectiveOperationException {
        report = new PerformanceReport(getClass().getSimpleName(), "의존성 추가 성능 — 밀집 그래프·깊은 사슬·순환 판정 문턱 (P5-T07)");
        report.environment(PerformanceEnvironment.describe(jdbcTemplate));
        currentThreshold = stepwiseLevels();
        report.seed("현재 문턱 ReachableSuccessors.STEPWISE_LEVELS = " + currentThreshold + " (리플렉션으로 읽음 — 코드 그대로)");
        seed = seed();
        TestApi api = new TestApi(mockMvc);
        owner = api.register("perf-dep-owner", "ko", "의존성 소유자");
        measurer = api.register("perf-dep-measurer", "ko", "의존성 측정자");
        String workspace = ProjectWorld.createWorkspace(owner, "의존성 성능 W");
        ProjectWorld.addWorkspaceMember(owner, workspace, measurer, "MEMBER");

        long started = System.nanoTime();
        dense = new Graph(project(workspace, "밀집 그래프"));
        List<UUID> grid = dense.tasks(2_000, "밀집");
        for (int i = 0; i < grid.size(); i++) {
            for (int j = i + 1; j <= i + 50 && j < grid.size(); j++) {
                dense.edge(grid.get(i), grid.get(j));
            }
        }
        thinChain = dense.tasks(100, "밀집 안 사슬");
        for (int i = 0; i + 1 < thinChain.size(); i++) {
            dense.edge(thinChain.get(i), thinChain.get(i + 1));
        }
        dense.fresh(100);
        dense.insert();
        dense.named.put("t", grid);
        report.seed(String.format(Locale.ROOT, "밀집 그래프: Task %,d (격자 2,000 + 가는 사슬 100 + 간선 없는 새 Task 100), 의존성 %,d"
                + " (격자 98,725 + 사슬 99) — %.1f s", dense.taskCount(), dense.edgeCount(), seconds(started)));

        started = System.nanoTime();
        longChain = new Graph(project(workspace, "사슬 3,000"));
        List<UUID> links = longChain.tasks(3_000, "사슬");
        for (int i = 0; i + 1 < links.size(); i++) {
            longChain.edge(links.get(i), links.get(i + 1));
        }
        longChain.fresh(30);
        longChain.insert();
        longChain.named.put("c", links);
        report.seed(String.format(Locale.ROOT, "사슬 3,000: Task %,d, 의존성 %,d — %.1f s", longChain.taskCount(),
                longChain.edgeCount(), seconds(started)));

        started = System.nanoTime();
        chains = new Graph(project(workspace, "사슬 모음"));
        for (int length : CHAIN_LENGTHS) {
            List<UUID> chain = chains.tasks(length, "사슬 " + length);
            for (int i = 0; i + 1 < chain.size(); i++) {
                chains.edge(chain.get(i), chain.get(i + 1));
            }
            chainHeads.put(length, chain.getFirst());
        }
        chains.fresh(CHAIN_LENGTHS.length * (WARMUP + RUNS) + 5);
        chains.insert();
        report.seed(String.format(Locale.ROOT, "사슬 모음(길이 %s, 서로 떨어짐): Task %,d, 의존성 %,d — %.1f s",
                java.util.Arrays.toString(CHAIN_LENGTHS), chains.taskCount(), chains.edgeCount(), seconds(started)));
        seed.analyze();
        browser = login(measurer);
    }

    @AfterAll
    void writeReport() {
        if (report != null) {
            report.write();
        }
    }

    // ── 실제 HTTP ────────────────────────────────────────────────────────────────

    @Test
    @Order(1)
    void recordsAddingADependencyOnTheDenseGraph() {
        httpTable("기록 — 밀집 그래프 (간선 98,725 + 사슬 99): addTaskDependency 한 건");
        List<UUID> t = dense.named.get("t");
        addsWithFreshPredecessors(dense, "일반 — 새 → 새 (도달 없음)", null);
        addsWithFreshPredecessors(dense, "최악 — 새 → t5 (도달 집합 최대)", t.get(5));
        addsWithFreshPredecessors(dense, "가는 사슬 — 새 → 사슬 머리 (깊이 99)", thinChain.getFirst());
        rejectsCycle(dense, "순환 거부 — t1999 → t0", t.get(1999), t.get(0));
        rejectsCycle(dense, "순환 거부 — t1500 → t100", t.get(1500), t.get(100));
        rejectsCycle(dense, "순환 거부 — t1999 → t449 (문턱 아래)", t.get(1999), t.get(449));
        rejectsCycle(dense, "순환 거부 — t1999 → t399 (문턱과 같음)", t.get(1999), t.get(399));
        rejectsCycle(dense, "순환 거부 — t1999 → t349 (문턱 위)", t.get(1999), t.get(349));
    }

    @Test
    @Order(2)
    void recordsAddingADependencyAlongDeepChains() {
        httpTable("기록 — 깊은 사슬: 사슬 3,000 과 길이 8 ~ 128 사슬 (문턱 전후)");
        List<UUID> c = longChain.named.get("c");
        addsWithFreshPredecessors(longChain, "사슬 3,000 — 새 → c0 (깊이 2,999)", c.getFirst());
        rejectsCycle(longChain, "사슬 3,000 — 순환 거부 c2999 → c0", c.getLast(), c.getFirst());
        for (int length : CHAIN_LENGTHS) {
            addsWithFreshPredecessors(chains, "사슬 " + length + " — 새 → 머리", chainHeads.get(length));
        }
    }

    // ── 문턱 모의 ─────────────────────────────────────────────────────────────────

    @Test
    @Order(3)
    void comparesCycleCheckThresholdsOnTheSameStatements() {
        report.table("기록 — 순환 판정 문턱 모의 (서비스 밖, 같은 포트 문장 — 판정 부분만, 워밍업 " + SIM_WARMUP + " + " + SIM_RUNS + ")",
                "사례", "of 호출 수 · 도달 · 깊이", "문턱", "문장 (단계 + 전체)", "읽은 행", "p50 ms", "p95 ms", "최대 ms",
                "할당 평균", "load 1분");
        List<UUID> t = dense.named.get("t");
        List<UUID> c = longChain.named.get("c");
        UUID outsider = dense.reserved();
        List<SimulationCase> cases = List.of(
                new SimulationCase("밀집 최악 — t5 에서 전부(순환 아님)", dense, outsider, t.get(5), false),
                new SimulationCase("밀집 — t449 에서 전부(순환 아님)", dense, outsider, t.get(449), false),
                new SimulationCase("밀집 순환 — t1999 → t349", dense, t.get(1999), t.get(349), true),
                new SimulationCase("밀집 안 가는 사슬 100", dense, outsider, thinChain.getFirst(), false),
                new SimulationCase("사슬 3,000", longChain, longChain.reserved(), c.getFirst(), false),
                new SimulationCase("사슬 33 (사슬 모음)", chains, chains.reserved(), chainHeads.get(33), false),
                new SimulationCase("사슬 128 (사슬 모음)", chains, chains.reserved(), chainHeads.get(128), false));
        for (SimulationCase simulation : cases) {
            Walk walk = simulation.graph.walk(simulation.predecessor, simulation.successor);
            assertThat(walk.cycle()).as("시드 전제 — 순환 여부: " + simulation.label).isEqualTo(simulation.cycle);
            double best = Double.MAX_VALUE;
            String bestThreshold = "";
            for (int threshold : THRESHOLDS) {
                boolean slow = threshold < 0 && walk.calls() > 1_000;
                Simulated result = simulate(simulation, threshold, slow ? 1 : SIM_WARMUP, slow ? 5 : SIM_RUNS);
                String name = thresholdName(threshold);
                report.row(simulation.label, walk.describe(), name, result.stepwise + " + " + result.wholeReads,
                        PerformanceReport.number(result.rows), PerformanceReport.ms(result.latency.p50()),
                        PerformanceReport.ms(result.latency.p95()), PerformanceReport.ms(result.latency.max()),
                        mib(result.allocated), String.format(Locale.ROOT, "%.2f", LoadAverage.read().one()));
                if (result.latency.p50() < best) {
                    best = result.latency.p50();
                    bestThreshold = name;
                }
            }
            report.note(String.format(Locale.ROOT, "모의 — %s: p50 이 가장 작은 문턱 = %s (%.1f ms)", simulation.label,
                    bestThreshold, best));
        }
    }

    // ── 측정 단계 ─────────────────────────────────────────────────────────────────

    private void httpTable(String heading) {
        report.table(heading, "사례", "응답", "of 호출 수 · 도달 · 깊이", "판정 문장 (문턱 " + currentThreshold + ")",
                "회수(워밍업+측정)", "p50 ms", "p95 ms", "최대 ms", "평균 ms", "시작 · load 1분 전→후");
    }

    /** 회차마다 새 선행 Task(간선 없음) → {@code successor}(없으면 새 후행도) — 201. */
    private void addsWithFreshPredecessors(Graph graph, String label, UUID successor) {
        Walk walk = successor == null ? new Walk(1, 0, 0, false) : graph.walk(graph.reserved(), successor);
        List<UUID[]> plan = new ArrayList<>();
        for (int i = 0; i < WARMUP + RUNS; i++) {
            plan.add(new UUID[] {graph.takeFresh(), successor == null ? graph.takeFresh() : successor});
        }
        Sample sample = measure(label, WARMUP, RUNS, 201,
                i -> browser.postJson(TaskApi.dependenciesPath(plan.get(i)[1].toString()),
                        "{\"predecessorTaskId\":\"" + plan.get(i)[0] + "\"}"));
        DocumentContext json = sample.last().json();
        assertThat(json.read("$.predecessorTaskId", String.class)).isEqualTo(plan.getLast()[0].toString());
        assertThat(json.read("$.successorTaskId", String.class)).isEqualTo(plan.getLast()[1].toString());
        row(label, "201", walk, sample);
    }

    /** 순환이 되는 추가 — 422 {@code DEPENDENCY_CYCLE}(쓰지 않으므로 같은 요청을 되풀이한다). */
    private void rejectsCycle(Graph graph, String label, UUID predecessor, UUID successor) {
        Walk walk = graph.walk(predecessor, successor);
        assertThat(walk.cycle()).as("시드 전제 — 순환: " + label).isTrue();
        String path = TaskApi.dependenciesPath(successor.toString());
        String body = "{\"predecessorTaskId\":\"" + predecessor + "\"}";
        Sample sample = measure(label, WARMUP, RUNS, 422, i -> browser.postJson(path, body));
        assertThat(sample.last().json().read("$.code", String.class)).isEqualTo("DEPENDENCY_CYCLE");
        row(label, "422 DEPENDENCY_CYCLE", walk, sample);
    }

    private void row(String label, String status, Walk walk, Sample sample) {
        Latency latency = sample.latency();
        report.row(label, status, walk.describe(), walk.statements(currentThreshold), sample.warmup() + "+" + latency.runs(),
                PerformanceReport.ms(latency.p50()), PerformanceReport.ms(latency.p95()),
                PerformanceReport.ms(latency.max()), PerformanceReport.ms(latency.mean()), load(sample));
    }

    private Simulated simulate(SimulationCase simulation, int threshold, int warmup, int runs) {
        long[] nanos = new long[runs];
        long allocated = 0;
        Simulated last = null;
        System.gc();
        for (int i = 0; i < warmup + runs; i++) {
            Simulated graph = new Simulated(simulation.graph.projectId, threshold);
            long a0 = allocatedBytes();
            long t0 = System.nanoTime();
            boolean cycle = DependencyGraph.wouldCreateCycle(graph, simulation.predecessor, simulation.successor);
            long t1 = System.nanoTime();
            long a1 = allocatedBytes();
            assertThat(cycle).as("모의 판정 = 시드 전제: " + simulation.label).isEqualTo(simulation.cycle);
            if (i >= warmup) {
                nanos[i - warmup] = t1 - t0;
                allocated += a1 - a0;
            }
            last = graph;
        }
        last.latency = Latency.of(nanos);
        last.allocated = allocated / runs;
        return last;
    }

    // ── 시드·도움 ─────────────────────────────────────────────────────────────────

    private String project(String workspace, String name) {
        String project = ProjectWorld.createProject(owner, workspace, "의존성 " + name);
        ProjectWorld.addProjectMember(owner, project, measurer, "MEMBER");
        return project;
    }

    private static int stepwiseLevels() throws ReflectiveOperationException {
        Field field = Class.forName("com.taskflow.task.application.ReachableSuccessors").getDeclaredField("STEPWISE_LEVELS");
        field.setAccessible(true);
        return field.getInt(null);
    }

    private static String thresholdName(int threshold) {
        return threshold < 0 ? "무제한(단계만)" : threshold == 0 ? "0(전체 먼저)" : String.valueOf(threshold);
    }

    private static long allocatedBytes() {
        return ((com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean()).getCurrentThreadAllocatedBytes();
    }

    private static String mib(long bytes) {
        return String.format(Locale.ROOT, "%.2f MiB", bytes / (1024.0 * 1024));
    }

    private static double seconds(long startedNanos) {
        return (System.nanoTime() - startedNanos) / 1e9;
    }

    private record SimulationCase(String label, Graph graph, UUID predecessor, UUID successor, boolean cycle) {
    }

    /**
     * 순환 판정의 모양 — {@code of} 호출 수(= 단계 문장 후보 수), 처음 닿은 Task 수, 깊이(가장 먼 단계), 순환 여부. {@code ReachableSuccessors}
     * 와 같은 너비 우선을 시드의 간선으로 메모리에서 돈다.
     */
    private record Walk(int calls, int reached, int depth, boolean cycle) {

        String describe() {
            return String.format(Locale.ROOT, "%,d · %,d · %,d%s", calls, reached, depth, cycle ? " (순환)" : "");
        }

        /** 그 문턱에서 판정이 쓰는 문장 — 단계 min(호출, 문턱) + 넘으면 전체 읽기 1. */
        String statements(int threshold) {
            int stepwise = Math.min(calls, threshold);
            return stepwise + " + " + (calls > threshold ? 1 : 0);
        }
    }

    /** {@code ReachableSuccessors} 와 같은 모양, 문턱만 다르게(-1 = 무제한) — 문장 수·읽은 행을 센다. */
    private final class Simulated implements DependencyGraph.Successors {

        private final UUID projectId;
        private final int threshold;
        private DependencyGraph.Successors whole;
        int stepwise;
        int wholeReads;
        long rows;
        Latency latency;
        long allocated;

        Simulated(UUID projectId, int threshold) {
            this.projectId = projectId;
            this.threshold = threshold;
        }

        @Override
        public Collection<UUID> of(Set<UUID> predecessors) {
            if (whole == null && (threshold < 0 || stepwise < threshold)) {
                stepwise++;
                Set<UUID> next = dependencies.successorsOf(projectId, predecessors);
                rows += next.size();
                return next;
            }
            if (whole == null) {
                List<DependencyGraph.Edge> edges = dependencies.edgesOf(projectId);
                wholeReads++;
                rows += edges.size();
                whole = DependencyGraph.inMemory(edges);
            }
            return whole.of(predecessors);
        }
    }

    /** 한 프로젝트의 그래프 — Task·간선을 쌓아 SQL 로 넣고, 메모리 인접 목록으로 순환 판정의 모양을 계산한다. */
    private final class Graph {

        final String project;
        final UUID projectId;
        final ProjectTasks tasks;
        final List<UUID[]> edges = new ArrayList<>();
        final Map<UUID, List<UUID>> next = new HashMap<>();
        final Map<String, List<UUID>> named = new HashMap<>();
        final Deque<UUID> fresh = new ArrayDeque<>();
        private UUID reserved;
        private int count;

        Graph(String project) {
            this.project = project;
            this.projectId = UUID.fromString(project);
            this.tasks = seed.project(projectId, owner.id(), SEED_START);
        }

        List<UUID> tasks(int size, String label) {
            List<UUID> ids = new ArrayList<>(size);
            for (int i = 0; i < size; i++) {
                TaskRow row = tasks.add("NOT_STARTED", null, label + " %04d".formatted(i), null, "NONE", null, null, null);
                ids.add(row.id());
            }
            count += size;
            return ids;
        }

        void edge(UUID predecessor, UUID successor) {
            edges.add(new UUID[] {predecessor, successor});
            next.computeIfAbsent(predecessor, id -> new ArrayList<>()).add(successor);
        }

        /** 간선 없는 새 Task — HTTP 추가의 새 선행(회차마다 하나)과 모의의 "닿지 않는 선행"(하나 따로). */
        void fresh(int size) {
            List<UUID> ids = tasks(size + 1, "새");
            reserved = ids.getFirst();
            fresh.addAll(ids.subList(1, ids.size()));
        }

        UUID takeFresh() {
            UUID id = fresh.pollFirst();
            if (id == null) {
                throw new IllegalStateException("새 Task 가 모자란다: " + project);
            }
            return id;
        }

        UUID reserved() {
            return reserved;
        }

        void insert() {
            tasks.insert();
            seed.insertDependencies(projectId, owner.id(), edges);
        }

        int taskCount() {
            return count;
        }

        int edgeCount() {
            return edges.size();
        }

        /** {@code DependencyGraph.wouldCreateCycle} 와 같은 너비 우선 — 호출 수·도달·깊이를 센다(시드 간선 기준). */
        Walk walk(UUID predecessor, UUID successor) {
            Set<UUID> seen = new HashSet<>();
            seen.add(successor);
            Set<UUID> frontier = Set.of(successor);
            int calls = 0;
            int depth = 0;
            while (!frontier.isEmpty()) {
                calls++;
                Set<UUID> reachedNow = new LinkedHashSet<>();
                for (UUID from : frontier) {
                    for (UUID to : next.getOrDefault(from, List.of())) {
                        if (to.equals(predecessor)) {
                            return new Walk(calls, seen.size(), calls, true); // 지금까지 닿은 것(후행 자신 제외) + 선행
                        }
                        if (seen.add(to)) {
                            reachedNow.add(to);
                        }
                    }
                }
                if (!reachedNow.isEmpty()) {
                    depth = calls;
                }
                frontier = reachedNow;
            }
            return new Walk(calls, seen.size() - 1, depth, false);
        }
    }
}
