package com.taskflow.performance;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.performance.PerformanceSeed.ProjectTasks;
import com.taskflow.performance.PerformanceSeed.TaskRow;
import com.taskflow.support.MariaDbTestContainer;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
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
 * AC-389 일부·NFR-238 (WBS-05 — D-130·D-131·D-133): 대표 규모 <b>20,000 Task 프로젝트</b>에서 최상위 형제 묶음 다시 매기기를 일으키는
 * {@code moveTask} 시간 기록(판정 아님 — 상한 없는 비용의 수용, CI 게이트 아님). 비교로 다시 매기지 않는 순서 바꾸기도 잰다. WBS-13 이
 * {@code perfTest} 전체를 한 번 돈다 — 이 클래스는 WBS-05 의 시나리오만 잰다.
 *
 * <p><b>준비</b>: 새 프로젝트에 Task 20,000 — 최상위 18,000(10번째마다 보관 — 대표 시드의 보관 10%), 앞 최상위 10개 아래 자식 200개씩
 * (2,000 — 자식 상한). 행은 SQL({@link PerformanceSeed} — 앱이 만들 수 있는 값만, 형제 순서 {@code wbs_position} 은 만든 순서대로 65,536
 * 간격). 최상위 묶음(보관 포함 — D-130) = 18,000 행.
 *
 * <p><b>측정</b>(실제 HTTP · 순차): 회마다 옮길 Task M(최상위 맨 뒤 근처)을 다른 최상위 앵커 A 바로 뒤로 옮긴다. 다시 매기기 경우는 회마다
 * 시간 밖에서 A 의 다음 형제 B 를 SQL 로 A + 1 에 두어(순서 그대로) 둘 사이에 정수가 없게 한다 — 그러면 앱은 최상위 묶음 전체(M 빼고
 * 17,999 행)를 65,536 × 순위로 다시 쓴 뒤 놓는다. 회마다 DB 로 확인(시간 밖): 최상위에서 65,536 의 배수가 아닌 행은 M 하나, M 은 A 와 B
 * 사이. 계획 가드: 다시 매기는 이동 하나가 보낸 {@code tasks} 문장의 계획(SELECT 는 ANALYZE, UPDATE 는 EXPLAIN 만) — {@code tasks} 전체
 * 훑기 0, 고정한 인덱스({@code FORCE INDEX})를 그대로 쓴다. WBS-04 리뷰 R6: 최상위 {@code createTask} 의 {@code maxWbsPosition}
 * ({@code parent_task_id IS NULL}) 계획도 같은 인덱스로 읽는다.
 */
@Tag("performance")
@Tag("AC-389")
@Tag("NFR-238")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class TaskMoveRenumberPerformanceTest extends PerformanceTestBase {

    private static final int WARMUP = 1;
    private static final int RUNS = 5;
    private static final long STEP = 65_536L;
    private static final int TOTAL = 20_000;
    private static final int PARENTS = 10;
    private static final int CHILDREN = 200;
    private static final int TOP_LEVEL = TOTAL - PARENTS * CHILDREN;
    private static final int ARCHIVE_EVERY = 10;
    private static final String SIBLING_INDEX = "ix_tasks__project_id_parent_task_id_wbs_position";
    private static final List<String> CATEGORIES = List.of("NOT_STARTED", "IN_PROGRESS", "DONE");
    private static final Instant SEED_START = Instant.parse("2026-11-01T00:00:00Z");

    private UUID projectId;
    private UUID mover;
    /** 앵커 후보 — 보관되지 않은 최상위(옮기는 Task 빼고), 만든 순서. */
    private final List<UUID> anchors = new ArrayList<>();
    private HttpBrowser browser;
    private QueryPlans plans;

    @BeforeAll
    void seedProject() {
        report = new PerformanceReport(getClass().getSimpleName(),
                "최상위 다시 매기기를 일으키는 moveTask — 20,000 Task 프로젝트 (WBS-05, AC-389 일부, NFR-238)");
        report.environment(PerformanceEnvironment.describe(jdbcTemplate));
        TestApi api = new TestApi(mockMvc);
        RegisteredUser owner = api.register("perf-move-owner", "ko", "이동 소유자");
        RegisteredUser measurer = api.register("perf-move-measurer", "ko", "이동 측정자");
        String workspace = ProjectWorld.createWorkspace(owner, "이동 성능 W");
        ProjectWorld.addWorkspaceMember(owner, workspace, measurer, "MEMBER");
        String project = ProjectWorld.createProject(owner, workspace, "이동 20,000");
        ProjectWorld.addProjectMember(owner, project, measurer, "MEMBER");
        projectId = UUID.fromString(project);

        long started = System.nanoTime();
        PerformanceSeed seed = seed();
        ProjectTasks tasks = seed.project(projectId, owner.id(), SEED_START);
        List<TaskRow> topLevel = new ArrayList<>();
        for (int i = 0; i < TOP_LEVEL; i++) {
            boolean archived = i >= PARENTS && i % ARCHIVE_EVERY == ARCHIVE_EVERY - 1;
            topLevel.add(tasks.add(CATEGORIES.get(i % CATEGORIES.size()), null, "최상위 " + i, null, "MEDIUM", null, null,
                    archived ? owner.id() : null));
        }
        for (int p = 0; p < PARENTS; p++) {
            for (int c = 0; c < CHILDREN; c++) {
                tasks.add(CATEGORIES.get(c % CATEGORIES.size()), topLevel.get(p).id(), "자식 " + p + "-" + c, null, "MEDIUM",
                        null, null, null);
            }
        }
        tasks.insert();
        seed.analyze();
        List<TaskRow> active = topLevel.stream().filter(row -> !row.archived()).toList();
        mover = active.get(active.size() - 3).id();
        active.stream().map(TaskRow::id).filter(id -> !id.equals(mover)).forEach(anchors::add);
        assertThat(count("1 = 1")).as("전제: Task 20,000").isEqualTo(TOTAL);
        assertThat(count("parent_task_id IS NULL")).as("전제: 최상위 묶음(보관 포함)").isEqualTo(TOP_LEVEL);
        report.seed(String.format(Locale.ROOT, "프로젝트 하나에 Task %,d — 최상위 %,d(보관 %,d — 보관 포함 한 형제 묶음, D-130) + 앞 최상위 %d개 아래"
                        + " 자식 %d개씩 · 같은 perfTest DB(다른 성능 클래스의 시드와 함께 — 이 프로젝트는 지우지 않는다) — %.1f s", TOTAL,
                TOP_LEVEL, count("parent_task_id IS NULL AND archived_at IS NOT NULL"), PARENTS, CHILDREN,
                (System.nanoTime() - started) / 1e9));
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
    void recordsAMoveThatRenumbersTheWholeTopLevelGroup() {
        standardTable("기록 — 20,000 Task 프로젝트의 최상위 moveTask (판정 아님 — NFR-238 수용 비용)");
        long[] version = {version(mover)};
        Sample plain = measure("moveTask (최상위 순서만 — 가운데 값, 다시 매기기 없음)", WARMUP, RUNS, 200, i -> {
            UUID anchor = anchors.get(1_000 + i * 97);
            HttpBrowser.Response response = move(anchor, version[0]);
            version[0] = ((Number) response.json().read("$.version")).longValue();
            return response;
        });
        assertThat(count("parent_task_id IS NULL AND MOD(wbs_position, " + STEP + ") <> 0")).as("다시 매기지 않았다 — M 만 가운데")
                .isEqualTo(1);
        record("최상위 18,000 묶음", plain, "기록", "회마다 200 · M 은 가운데 값");

        List<Long> renumbered = new ArrayList<>();
        Sample renumber = measure("moveTask (최상위 묶음 전체 다시 매기기 — 17,999 행)", WARMUP, RUNS, 200, i -> {
            UUID anchor = anchors.get(5_000 + i * 1_013);
            UUID next = makeNoRoomAfter(anchor);
            HttpBrowser.Response response = move(anchor, version[0]);
            version[0] = ((Number) response.json().read("$.version")).longValue();
            assertRenumbered(anchor, next, i);
            renumbered.add(count("parent_task_id IS NULL AND id <> '" + mover + "' AND MOD(wbs_position, " + STEP + ") = 0"));
            return response;
        });
        record("최상위 18,000 묶음", renumber, "기록(상한 없음 — 수용, D-130)",
                "회마다 DB: 최상위에서 65,536 배수가 아닌 행 = M 하나(B 를 A + 1 에 두었는데도) · A < M < B · M 밖 65,536 배수 행 "
                        + renumbered.getLast());
        report.note(String.format(Locale.ROOT, "다시 매기기 p50 %s ms · p95 %s ms · 최대 %s ms — 순서만(다시 매기기 없음) p50 %s ms ·"
                        + " p95 %s ms. 다시 매긴 뒤 M 밖 최상위 행 %,d 이 모두 65,536 × 순위 — 회마다 같다. version 은 M 만 오른다(다른 행은 wbs_position 만).",
                PerformanceReport.ms(renumber.latency().p50()), PerformanceReport.ms(renumber.latency().p95()),
                PerformanceReport.ms(renumber.latency().max()), PerformanceReport.ms(plain.latency().p50()),
                PerformanceReport.ms(plain.latency().p95()), renumbered.getLast()));
        assertThat(renumbered).as("다시 매긴 뒤 M 밖 최상위 행이 모두 65,536 배수").containsOnly((long) TOP_LEVEL - 1);
        assertThat(count("parent_task_id IS NULL AND version <> 0 AND id <> '" + mover + "'")).as("다른 행의 version 그대로")
                .isZero();
    }

    /**
     * 계획 가드(D-130 고정 규칙 — 전체 훑기 0): 다시 매기는 이동 하나가 보낸 {@code tasks} 문장, 그리고 최상위 {@code createTask} 의
     * {@code maxWbsPosition}(R6 — {@code parent_task_id IS NULL}).
     */
    @Test
    @Order(2)
    void theMoveAndTopLevelCreateStatementsReadOnlyTheirSiblingRange() throws SQLException {
        UUID anchor = anchors.get(9_000);
        makeNoRoomAfter(anchor);
        long current = version(mover);
        List<String> moveStatements = plans.captureAll(() -> move(anchor, current));
        List<String> createStatements = plans.captureAll(() -> browser.postJson("/api/v1/projects/" + projectId + "/tasks",
                "{\"title\":\"R6 최상위 생성\"}").expect(201));

        SoftAssertions softly = new SoftAssertions();
        List<String> taskSelects = new ArrayList<>();
        List<String> taskUpdates = new ArrayList<>();
        for (String sql : moveStatements) {
            String head = sql.stripLeading().toUpperCase(Locale.ROOT);
            if (QueryPlans.taskAliases(sql).isEmpty() && !head.startsWith("UPDATE TASKS")) {
                continue;
            }
            (head.startsWith("UPDATE") ? taskUpdates : taskSelects).add(sql);
        }
        softly.assertThat(taskUpdates.stream().filter(sql -> sql.contains("ROW_NUMBER()"))).as("다시 매기는 UPDATE 하나")
                .hasSize(1);
        for (String sql : taskSelects) {
            QueryPlans.Plan plan = plans.plan(sql);
            String label = QueryPlans.abbreviate(sql, 140);
            report.note("이동 SELECT: " + label + " — " + plan.taskAccess());
            softly.assertThat(plan.fullTaskScans()).as("tasks 전체 훑기 없음: %s", label).isEmpty();
            softly.assertThat(plan.largeFullScans()).as("큰 전체 훑기 없음: %s", label).isEmpty();
            softly.assertThat(plan.forcedTaskIndexMismatches()).as("고정한 인덱스 그대로: %s", label).isEmpty();
        }
        for (String sql : taskUpdates) {
            List<String[]> rows = explain(sql);
            String label = QueryPlans.abbreviate(sql, 140);
            report.note("이동 UPDATE(EXPLAIN): " + label + " — " + rows.stream()
                    .map(row -> row[0] + " " + row[1] + "/" + row[2] + " " + row[3]).toList());
            for (String[] row : rows) {
                boolean tasksRow = row[0].equals("t") || row[0].equals("tasks");
                softly.assertThat(tasksRow && ("ALL".equals(row[1]) || "index".equals(row[1])))
                        .as("tasks 전체 훑기 없음: %s — %s", label, String.join(" ", row)).isFalse();
            }
            if (sql.contains("ROW_NUMBER()")) {
                softly.assertThat(rows.stream().filter(row -> row[0].equals("tasks")).map(row -> row[2]))
                        .as("다시 매기기의 파생 표는 형제 순서 인덱스로 읽는다").containsOnly(SIBLING_INDEX);
            }
        }

        List<String> maxStatements = createStatements.stream()
                .filter(sql -> sql.stripLeading().toUpperCase(Locale.ROOT).startsWith("SELECT MAX(WBS_POSITION) FROM TASKS"))
                .toList();
        softly.assertThat(maxStatements).as("최상위 createTask 의 maxWbsPosition 한 문장(IS NULL)").hasSize(1)
                .allMatch(sql -> sql.contains("parent_task_id IS NULL"));
        for (String sql : maxStatements) {
            QueryPlans.Plan plan = plans.plan(sql);
            String access = plan.taskAccess();
            String extras = plan.rows().stream().map(QueryPlans.PlanRow::extra).toList().toString();
            report.note("R6 최상위 maxWbsPosition: " + QueryPlans.abbreviate(sql, 140) + " — " + access + " · " + extras);
            softly.assertThat(plan.fullTaskScans()).as("R6 — 전체 훑기 없음").isEmpty();
            softly.assertThat(access.contains(SIBLING_INDEX) || extras.contains("Select tables optimized away"))
                    .as("R6 — 형제 순서 인덱스로 끝 한 행(IS NULL 도 점 범위): %s %s", access, extras).isTrue();
        }
        softly.assertAll();
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────

    private HttpBrowser.Response move(UUID anchor, long version) {
        return browser.postJson("/api/v1/tasks/" + mover + "/move",
                "{\"version\":" + version + ",\"parentTaskId\":null,\"afterTaskId\":\"" + anchor + "\"}").expect(200);
    }

    /** 시간 밖: {@code anchor} 의 다음 최상위 형제(보관 포함, M 빼고)를 {@code anchor} + 1 에 둔다(순서 그대로 — 둘 사이에 정수 없음). */
    private UUID makeNoRoomAfter(UUID anchor) {
        long position = position(anchor);
        UUID next = jdbcTemplate.queryForObject("SELECT id FROM tasks WHERE project_id = ? AND parent_task_id IS NULL AND id <> ?"
                + " AND (wbs_position > ? OR (wbs_position = ? AND id > ?)) ORDER BY wbs_position, id LIMIT 1", UUID.class,
                projectId, mover, position, position, anchor);
        assertThat(position(next)).as("다음 형제는 앵커 + 2 이상(순서를 바꾸지 않는다)").isGreaterThan(position + 1);
        jdbcTemplate.update("UPDATE tasks SET wbs_position = ? WHERE id = ?", position + 1, next);
        return next;
    }

    private void assertRenumbered(UUID anchor, UUID next, int round) {
        long moved = position(mover);
        assertThat(count("parent_task_id IS NULL AND MOD(wbs_position, " + STEP + ") <> 0"))
                .as("회 %d — 최상위 묶음 전체를 다시 매겼다(65,536 배수가 아닌 행은 M 하나)", round).isEqualTo(1);
        assertThat(moved).as("회 %d — A < M < B", round).isGreaterThan(position(anchor)).isLessThan(position(next));
    }

    private List<String[]> explain(String sql) throws SQLException {
        List<String[]> rows = new ArrayList<>();
        try (Connection connection = RepresentativeSeedDatabase.rootOn(MariaDbTestContainer.started().getDatabaseName());
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("EXPLAIN " + sql)) {
            while (rs.next()) {
                rows.add(new String[] {String.valueOf(rs.getString("table")), String.valueOf(rs.getString("type")),
                        String.valueOf(rs.getString("key")), String.valueOf(rs.getString("rows"))});
            }
        }
        return rows;
    }

    private long position(UUID taskId) {
        return jdbcTemplate.queryForObject("SELECT wbs_position FROM tasks WHERE id = ?", Long.class, taskId);
    }

    private long version(UUID taskId) {
        return jdbcTemplate.queryForObject("SELECT version FROM tasks WHERE id = ?", Long.class, taskId);
    }

    private long count(String where) {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM tasks WHERE project_id = ? AND " + where, Long.class,
                projectId);
    }
}
