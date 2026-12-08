package com.taskflow.performance;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.performance.PerformanceSeed.ProjectTasks;
import com.taskflow.performance.PerformanceSeed.TaskRow;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * AC-389 일부 (WBS-03 — D-128·D-133): <b>2,000 노드 하위 트리의 보관·복원</b> 시간 기록(목표 &lt; 3 s — 판정이 아니라 기록, CI 게이트 아님).
 * WBS-13 이 대표 규모 시드 위에서 {@code perfTest} 전체를 한 번 돈다 — 이 클래스는 WBS-03 의 시나리오만 잰다.
 *
 * <p><b>준비</b>: 새 프로젝트(활성 Task 2,000)를 5단계 트리 하나로 — 뿌리 1 → 1단계 10 → 2단계 40(부모마다 4) → 3단계 200(부모마다 5) → 4단계
 * 1,749(3단계 부모에 돌아가며 — 부모마다 8~9). 뿌리를 포함한 하위 트리 2,000 = 자손 한도(D-128)와 같다. 행은 SQL({@link PerformanceSeed} —
 * 앱이 만들 수 있는 값만, 부모가 하위보다 먼저), 상태는 카테고리 셋을 돌아가며.
 *
 * <p><b>측정</b>(실제 HTTP · 순차): 한 회 = 뿌리 {@code archiveTask} → 뿌리 {@code restoreTask}. 워밍업 {@value #WARMUP}회(버림) 뒤
 * {@value #RUNS}회. 회마다 응답 뒤에 DB 로 결과를 확인한다(시간 밖): 보관 뒤 자손 1,999 가 모두 {@code archived_via_parent=1}, 복원 뒤 보관된
 * 행 0. 연쇄는 단계마다 묶음 UPDATE 한 문장·묶음 활동 INSERT 한 문장이다(문장 수는 {@code TaskSubtreeCascadeIntegrationTest} 가 본다).
 */
@Tag("performance")
class SubtreeCascadePerformanceTest extends PerformanceTestBase {

    private static final int WARMUP = 1;
    private static final int RUNS = 5;
    private static final double TARGET_MS = 3_000;
    private static final int SUBTREE = 2_000;
    private static final int[] FAN_OUT = {10, 4, 5};
    private static final List<String> CATEGORIES = List.of("NOT_STARTED", "IN_PROGRESS", "DONE");
    private static final Instant SEED_START = Instant.parse("2026-11-01T00:00:00Z");

    private UUID projectId;
    private UUID rootId;
    private HttpBrowser browser;

    @BeforeAll
    void seedTree() {
        report = new PerformanceReport(getClass().getSimpleName(), "하위 트리 보관·복원 연쇄 — 2,000 노드 5단계 (WBS-03, AC-389 일부)");
        report.environment(PerformanceEnvironment.describe(jdbcTemplate));
        TestApi api = new TestApi(mockMvc);
        RegisteredUser owner = api.register("perf-cascade-owner", "ko", "연쇄 소유자");
        RegisteredUser measurer = api.register("perf-cascade-measurer", "ko", "연쇄 측정자");
        String workspace = ProjectWorld.createWorkspace(owner, "연쇄 성능 W");
        ProjectWorld.addWorkspaceMember(owner, workspace, measurer, "MEMBER");
        String project = ProjectWorld.createProject(owner, workspace, "연쇄 2,000");
        ProjectWorld.addProjectMember(owner, project, measurer, "MEMBER");
        projectId = UUID.fromString(project);

        long started = System.nanoTime();
        PerformanceSeed seed = seed();
        ProjectTasks tasks = seed.project(projectId, owner.id(), SEED_START);
        int[] counter = {0};
        TaskRow root = add(tasks, null, counter);
        List<UUID> level = List.of(root.id());
        int[] perLevel = new int[5];
        perLevel[0] = 1;
        for (int depth = 1; depth <= FAN_OUT.length; depth++) {
            List<UUID> next = new ArrayList<>();
            for (UUID parent : level) {
                for (int i = 0; i < FAN_OUT[depth - 1]; i++) {
                    next.add(add(tasks, parent, counter).id());
                }
            }
            perLevel[depth] = next.size();
            level = next;
        }
        int leaves = SUBTREE - counter[0];
        for (int i = 0; i < leaves; i++) {
            add(tasks, level.get(i % level.size()), counter);
        }
        perLevel[4] = leaves;
        tasks.insert();
        seed.analyze();
        rootId = root.id();
        assertThat(seed.count("SELECT COUNT(*) FROM tasks WHERE project_id = ? AND archived_at IS NULL", projectId))
                .as("전제: 활성 Task 2,000").isEqualTo(SUBTREE);
        report.seed(String.format(Locale.ROOT, "프로젝트 하나에 활성 Task %,d — 5단계 트리 하나(단계별 %d / %d / %d / %d / %,d), 뿌리를 포함한"
                + " 하위 트리 %,d — %.1f s", counter[0], perLevel[0], perLevel[1], perLevel[2], perLevel[3], perLevel[4],
                SUBTREE, (System.nanoTime() - started) / 1e9));
        report.seed("정리하지 않는다: 이 프로젝트(Task 2,000)는 perfTest 의 Testcontainers DB 에 남는다 — 같은 DB 를 쓰는 성능 클래스가 뒤에"
                + " 돌면 tasks 표가 그만큼 크다(대표 규모 시드 DB 는 따로라 영향 없음). (WBS-13)");
        browser = login(measurer);
    }

    @AfterAll
    void writeReport() {
        if (report != null) {
            report.write();
        }
    }

    @Test
    void recordsArchivingAndRestoringATwoThousandNodeSubtree() {
        standardTable("기록 — 2,000 노드 하위 트리: 뿌리 보관 → 복원 (목표 < 3 s, 판정 아님)");
        LoadAverage.Wait wait = LoadAverage.awaitQuiet();
        System.gc();
        String startedAt = PerformanceEnvironment.clock();
        long[] archiveNanos = new long[RUNS];
        long[] restoreNanos = new long[RUNS];
        HttpBrowser.Response lastArchive = null;
        HttpBrowser.Response lastRestore = null;
        long version = currentVersion();
        for (int i = 0; i < WARMUP + RUNS; i++) {
            lastArchive = browser.postJson("/api/v1/tasks/" + rootId + "/archive", "{\"version\":" + version + "}")
                    .expect(200);
            version = ((Number) lastArchive.json().read("$.version")).longValue();
            assertThat(count("archived_at IS NOT NULL AND archived_via_parent = 1")).as("회 %d 보관: 자손 모두", i)
                    .isEqualTo(SUBTREE - 1);
            lastRestore = browser.postJson("/api/v1/tasks/" + rootId + "/restore", "{\"version\":" + version + "}")
                    .expect(200);
            version = ((Number) lastRestore.json().read("$.version")).longValue();
            assertThat(count("archived_at IS NOT NULL")).as("회 %d 복원: 보관된 행 없음", i).isZero();
            if (i >= WARMUP) {
                archiveNanos[i - WARMUP] = lastArchive.nanos();
                restoreNanos[i - WARMUP] = lastRestore.nanos();
            }
        }
        LoadAverage after = LoadAverage.read();
        Sample archive = new Sample("archiveTask (뿌리 — 자손 1,999 연쇄)", WARMUP, Latency.of(archiveNanos), lastArchive,
                wait, after, startedAt);
        Sample restore = new Sample("restoreTask (뿌리 — 자손 1,999 연쇄)", WARMUP, Latency.of(restoreNanos), lastRestore,
                wait, after, startedAt);
        String checks = "회마다 DB: 보관 뒤 archived_via_parent 1,999 · 복원 뒤 보관 0";
        record("2,000 노드 5단계", archive, verdict(archive), checks);
        record("2,000 노드 5단계", restore, verdict(restore), checks);
        report.note(String.format(Locale.ROOT, "보관 p50 %s ms · 최대 %s ms, 복원 p50 %s ms · 최대 %s ms (목표 < %,.0f ms — 기록)",
                PerformanceReport.ms(archive.latency().p50()), PerformanceReport.ms(archive.latency().max()),
                PerformanceReport.ms(restore.latency().p50()), PerformanceReport.ms(restore.latency().max()), TARGET_MS));
    }

    private TaskRow add(ProjectTasks tasks, UUID parentId, int[] counter) {
        int n = counter[0]++;
        return tasks.add(CATEGORIES.get(n % CATEGORIES.size()), parentId, "연쇄 " + n, null, "MEDIUM", null, null, null);
    }

    private long currentVersion() {
        return jdbcTemplate.queryForObject("SELECT version FROM tasks WHERE id = ?", Long.class, rootId);
    }

    private long count(String where) {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM tasks WHERE project_id = ? AND " + where, Long.class,
                projectId);
    }

    private static String verdict(Sample sample) {
        return sample.latency().max() < TARGET_MS ? "목표 충족(최대 < 3 s)" : "목표 미달(최대 ≥ 3 s)";
    }
}
