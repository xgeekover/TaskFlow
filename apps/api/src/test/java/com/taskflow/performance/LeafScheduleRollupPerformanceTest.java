package com.taskflow.performance;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.DocumentContext;
import com.taskflow.performance.PerformanceSeed.ProjectTasks;
import com.taskflow.performance.PerformanceSeed.TaskRow;
import com.taskflow.support.MariaDbTestContainer;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

/**
 * AC-389 일부 (WBS-06 — D-129·D-133): 활성 2,000 Task 를 5단계 트리 하나로 묶은 프로젝트에서 <b>깊이 4 잎의 일정 변경</b>
 * ({@code changeTaskSchedule}) p95 &lt; 200 ms(응답 조립 포함). 일정 변경은 집계할 사슬(뿌리 → 부모 — 4행)을 자기보다 먼저 잠그고, 같은
 * 트랜잭션에서 조상마다 보관되지 않은 자식에 대한 집계 한 문장(부모 인덱스 {@code FORCE INDEX})으로 요약 넷의 날짜를 다시 계산해 바뀐 요약만
 * 쓴다(version +1·활동 {@code SUBTASK_ROLLUP}). WBS-13 이 {@code perfTest} 전체를 한 번 돈다 — 이 클래스는 WBS-06 의 시나리오만 잰다.
 *
 * <p><b>준비</b>: 새 프로젝트에 활성 Task 2,000 — 뿌리 1 → 10 → 40 → 200 → 잎 1,749(3단계 부모에 돌아가며, 부모마다 8~9 —
 * {@code SubtreeCascadePerformanceTest} 와 같은 모양). 잎은 날짜를 돌아가며(둘 다·시작만·마감만·없음), 요약의 날짜는 시드가 아래에서 위로
 * 집계한 값(D-129 — 앱이 만들 값과 같다). 행은 SQL({@link PerformanceSeed}).
 *
 * <p><b>측정</b>(실제 HTTP · 순차): 회마다 깊이 4 잎 L 의 마감을 하루씩 늦춘다(시작 2027-03-01, 마감 2027-03-10 + 회차) — 트리의 다른 어떤
 * 날짜보다 늦어 회마다 조상 넷의 마감이 모두 바뀐다(가장 비싼 경우: 요약 넷 모두 쓰기). 회마다 DB 로 확인(시간 밖): 조상 넷의 마감 = L 의
 * 마감. 계획 가드: 일정 변경 하나가 보낸 {@code tasks} SELECT 의 계획(ANALYZE) — 전체 훑기 0, 고정한 인덱스 그대로.
 *
 * <p><b>WBS-07(AC-388·AC-389 — D-131)</b>: 응답({@code Task})의 {@code depth}·{@code wbsCode}·{@code progress} 를 회마다 확인하고(깊이 4 ·
 * 시드에서 계산한 코드 · 잎이라 null), 쓰기 응답은 골격 문장을 내지 않는다 — 사슬의 형제 순번 한 문장({@code STRAIGHT_JOIN tasks s} — 계획
 * 가드가 본다)만 더해진다(잎이라 하위 트리 단계 문장 없음).
 */
@Tag("performance")
@Tag("AC-389")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class LeafScheduleRollupPerformanceTest extends PerformanceTestBase {

    private static final int WARMUP = 2;
    private static final int RUNS = 20;
    private static final double TARGET_P95_MS = 200;
    private static final int TREE = 2_000;
    private static final int[] FAN_OUT = {10, 4, 5};
    private static final List<String> CATEGORIES = List.of("NOT_STARTED", "IN_PROGRESS", "DONE");
    private static final Instant SEED_START = Instant.parse("2026-11-01T00:00:00Z");
    private static final LocalDate SEED_DAY = LocalDate.of(2026, 12, 1);
    private static final LocalDate MEASURE_START = LocalDate.of(2027, 3, 1);
    private static final LocalDate MEASURE_DUE = LocalDate.of(2027, 3, 10);

    private UUID projectId;
    private UUID leafId;
    /** L 의 WBS 코드 — 형제는 만든 순서(시드가 형제 묶음 맨 뒤에 붙인다 — D-130). */
    private String leafCode;
    /** L 의 사슬 — 뿌리 → 깊이 3 부모. */
    private final List<UUID> chain = new ArrayList<>();
    private HttpBrowser browser;
    private QueryPlans plans;
    private int calls;

    @BeforeAll
    void seedTree() {
        report = new PerformanceReport(getClass().getSimpleName(),
                "깊이 4 잎 일정 변경 — 요약 넷 집계, 2,000 노드 5단계 (WBS-06, AC-389 일부)");
        report.environment(PerformanceEnvironment.describe(jdbcTemplate));
        TestApi api = new TestApi(mockMvc);
        RegisteredUser owner = api.register("perf-rollup-owner", "ko", "집계 소유자");
        RegisteredUser measurer = api.register("perf-rollup-measurer", "ko", "집계 측정자");
        String workspace = ProjectWorld.createWorkspace(owner, "집계 성능 W");
        ProjectWorld.addWorkspaceMember(owner, workspace, measurer, "MEMBER");
        String project = ProjectWorld.createProject(owner, workspace, "집계 2,000");
        ProjectWorld.addProjectMember(owner, project, measurer, "MEMBER");
        projectId = UUID.fromString(project);

        long started = System.nanoTime();
        // 모양을 먼저 정하고(부모가 하위보다 앞 번호) 잎 날짜에서 요약 날짜를 아래에서 위로 집계한 뒤 위에서부터 넣는다
        List<Integer> parents = new ArrayList<>();
        List<Integer> depths = new ArrayList<>();
        parents.add(-1);
        depths.add(0);
        List<Integer> level = List.of(0);
        for (int depth = 1; depth <= FAN_OUT.length; depth++) {
            List<Integer> next = new ArrayList<>();
            for (int parent : level) {
                for (int i = 0; i < FAN_OUT[depth - 1]; i++) {
                    parents.add(parent);
                    depths.add(depth);
                    next.add(parents.size() - 1);
                }
            }
            level = next;
        }
        int leafStart = parents.size();
        for (int i = 0; leafStart + i < TREE; i++) {
            parents.add(level.get(i % level.size()));
            depths.add(4);
        }
        LocalDate[] starts = new LocalDate[TREE];
        LocalDate[] dues = new LocalDate[TREE];
        for (int n = leafStart; n < TREE; n++) {
            LocalDate start = SEED_DAY.plusDays(n % 60);
            LocalDate due = start.plusDays(n % 7);
            switch (n % 4) {
                case 0 -> { // 날짜 없음
                }
                case 1 -> starts[n] = start;
                case 2 -> dues[n] = due;
                default -> {
                    starts[n] = start;
                    dues[n] = due;
                }
            }
        }
        for (int n = TREE - 1; n > 0; n--) { // 자식은 부모보다 뒤 번호 — 거꾸로 돌면 아래에서 위로
            LocalDate low = starts[n] != null ? starts[n] : dues[n];
            LocalDate high = dues[n] != null ? dues[n] : starts[n];
            int p = parents.get(n);
            if (low != null) {
                starts[p] = starts[p] == null || low.isBefore(starts[p]) ? low : starts[p];
                dues[p] = dues[p] == null || high.isAfter(dues[p]) ? high : dues[p];
            }
        }
        PerformanceSeed seed = seed();
        ProjectTasks tasks = seed.project(projectId, owner.id(), SEED_START);
        List<TaskRow> rows = new ArrayList<>();
        for (int n = 0; n < TREE; n++) {
            UUID parentId = parents.get(n) < 0 ? null : rows.get(parents.get(n)).id();
            rows.add(tasks.add(CATEGORIES.get(n % CATEGORIES.size()), parentId, "집계 " + n, null, "MEDIUM", starts[n],
                    dues[n], null));
        }
        tasks.insert();
        seed.analyze();
        int leaf = TREE - 1;
        leafId = rows.get(leaf).id();
        Map<Integer, Integer> ranks = new HashMap<>();
        String[] codes = new String[TREE];
        for (int n = 0; n < TREE; n++) {
            int p = parents.get(n);
            int rank = ranks.merge(p, 1, Integer::sum);
            codes[n] = p < 0 ? Integer.toString(rank) : codes[p] + "." + rank;
        }
        leafCode = codes[leaf];
        for (int n = parents.get(leaf); n >= 0; n = parents.get(n)) {
            chain.addFirst(rows.get(n).id());
        }
        assertThat(depths.get(leaf)).as("전제: 깊이 4 잎").isEqualTo(4);
        assertThat(chain).as("전제: 사슬 넷(뿌리 → 깊이 3)").hasSize(4);
        assertThat(seed.count("SELECT COUNT(*) FROM tasks WHERE project_id = ? AND archived_at IS NULL", projectId))
                .as("전제: 활성 Task 2,000").isEqualTo(TREE);
        report.seed(String.format(Locale.ROOT, "프로젝트 하나에 활성 Task %,d — 5단계 트리 하나(1 / 10 / 40 / 200 / %,d), 잎 날짜는 둘 다·"
                        + "시작만·마감만·없음을 돌아가며, 요약 날짜는 시드가 집계(D-129) · 같은 perfTest DB(다른 성능 클래스의 시드와 함께) — %.1f s",
                TREE, TREE - leafStart, (System.nanoTime() - started) / 1e9));
        browser = login(measurer);
        plans = new QueryPlans(MariaDbTestContainer.started().getDatabaseName());
    }

    @AfterAll
    void writeReport() {
        if (report != null) {
            report.write();
        }
    }

    @Test
    @Order(1)
    void recordsADepthFourLeafScheduleChangeThatRollsUpFourSummaries() {
        standardTable("기록 — 깊이 4 잎 changeTaskSchedule (요약 넷 집계, 목표 p95 < 200 ms)");
        List<Long> rolledUp = new ArrayList<>();
        List<String> fields = new ArrayList<>();
        Sample sample = measure("changeTaskSchedule (깊이 4 잎 — 조상 넷 마감 변경)", WARMUP, RUNS, 200, i -> {
            HttpBrowser.Response response = changeSchedule();
            LocalDate due = MEASURE_DUE.plusDays(calls);
            rolledUp.add(chain.stream().filter(id -> due.equals(dueDate(id))).count());
            DocumentContext json = response.json();
            fields.add(json.read("$.depth", Integer.class) + " " + json.read("$.wbsCode", String.class) + " "
                    + json.read("$.progress", Object.class) + " " + json.read("$.ancestors.length()", Integer.class));
            return response;
        });
        String verdict = sample.latency().p95() < TARGET_P95_MS ? "목표 충족(p95 < 200 ms)" : "목표 미달(p95 ≥ 200 ms)";
        record("2,000 노드 5단계", sample, verdict, "회마다 DB: 조상 넷의 마감 = L 의 마감(요약 넷 쓰기) · 응답 depth 4 · wbsCode "
                + leafCode + " · progress null · 조상 4 (WBS-07)");
        report.note(String.format(Locale.ROOT, "깊이 4 잎 일정 변경 p50 %s ms · p95 %s ms · 최대 %s ms (목표 p95 < %.0f ms — AC-389)."
                        + " 회마다 요약 넷의 마감이 바뀌어 version +1·활동 DUE_DATE(SUBTASK_ROLLUP) 넷.",
                PerformanceReport.ms(sample.latency().p50()), PerformanceReport.ms(sample.latency().p95()),
                PerformanceReport.ms(sample.latency().max()), TARGET_P95_MS));
        assertThat(rolledUp).as("회마다 조상 넷 모두 집계").containsOnly(4L);
        assertThat(fields).as("회마다 응답의 계층 값(WBS-07 — 사슬 문장, D-131): depth wbsCode progress 조상 수")
                .containsOnly("4 " + leafCode + " null 4");
        assertThat(sample.latency().p95()).as("AC-389: 깊이 4 잎 일정 변경 p95 < 200 ms").isLessThan(TARGET_P95_MS);
    }

    /** 계획 가드(D-129·D-130 고정 규칙 — 전체 훑기 0): 일정 변경 하나가 보낸 {@code tasks} SELECT(집계 문장 넷 포함). */
    @Test
    @Order(2)
    void theRollupStatementsReadOnlyTheParentIndexRange() throws SQLException {
        List<String> statements = plans.captureAll(this::changeSchedule);
        SoftAssertions softly = new SoftAssertions();
        int aggregates = 0;
        int siblingRanks = 0;
        for (String sql : statements) {
            String head = sql.stripLeading().toUpperCase(Locale.ROOT);
            if (QueryPlans.taskAliases(sql).isEmpty() || !head.startsWith("SELECT")) {
                continue;
            }
            if (head.contains("MIN(START_DATE)") && head.contains("GROUP BY PARENT_TASK_ID")) {
                aggregates++; // 집계 문장(TaskRepository.activeChildSchedules) — 응답 조립(쓰기 응답 — D-131)의 문장은 세지 않는다
            }
            if (sql.contains("STRAIGHT_JOIN tasks s")) {
                siblingRanks++; // 쓰기 응답의 WBS 코드 — 사슬의 형제 순번 한 문장(WBS-07)
            }
            softly.assertThat(sql).as("쓰기 응답은 골격 문장을 내지 않는다(D-131·AC-388)")
                    .doesNotContain("ix_tasks__project_id_archived_at_parent_task_id_wbs_position");
            QueryPlans.Plan plan = plans.plan(sql);
            String label = QueryPlans.abbreviate(sql, 140);
            report.note("일정 변경 SELECT: " + label + " — " + plan.taskAccess());
            softly.assertThat(plan.fullTaskScans()).as("tasks 전체 훑기 없음: %s", label).isEmpty();
            softly.assertThat(plan.largeFullScans()).as("큰 전체 훑기 없음: %s", label).isEmpty();
            softly.assertThat(plan.forcedTaskIndexMismatches()).as("고정한 인덱스 그대로: %s", label).isEmpty();
        }
        softly.assertThat(aggregates).as("조상마다 집계 한 문장 — 넷").isEqualTo(4);
        softly.assertThat(siblingRanks).as("형제 순번 한 문장(WBS-07 — 사슬 길이와 무관)").isEqualTo(1);
        softly.assertAll();
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────

    /** L 의 마감을 하루 늦춘다 — 회마다 트리에서 가장 늦은 마감이라 조상 넷이 모두 바뀐다. */
    private HttpBrowser.Response changeSchedule() {
        calls++;
        long version = jdbcTemplate.queryForObject("SELECT version FROM tasks WHERE id = ?", Long.class, leafId);
        return browser.patchJson("/api/v1/tasks/" + leafId + "/schedule", "{\"version\":" + version + ",\"startDate\":\""
                + MEASURE_START + "\",\"dueDate\":\"" + MEASURE_DUE.plusDays(calls) + "\"}").expect(200);
    }

    private LocalDate dueDate(UUID taskId) {
        return jdbcTemplate.queryForObject("SELECT due_date FROM tasks WHERE id = ?", LocalDate.class, taskId);
    }
}
