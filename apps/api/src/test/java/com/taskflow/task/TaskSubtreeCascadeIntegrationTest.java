package com.taskflow.task;

import static com.taskflow.support.TaskTreeFixture.idBefore;
import static com.taskflow.support.TaskTreeFixture.reparent;
import static com.taskflow.support.api.TaskApi.createSubtask;
import static com.taskflow.support.api.TaskApi.createTask;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.SqlStatementCounter;
import com.taskflow.support.SqlStatementCounter.Measured;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.support.api.WorkflowApi;
import com.taskflow.task.application.port.TaskRepository;
import com.taskflow.task.application.port.TaskRepository.StatusTarget;
import com.taskflow.workflow.domain.StatusCategory;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 어느 깊이든 하위 트리 보관·복원 연쇄 (WBS-03 — D-128·D-133, AC-382(a)). AC-389 의 2,000 노드 보관·복원 시간은 perfTest 기록
 * ({@code SubtreeCascadePerformanceTest} — PERF 는 태그 대상이 아니다, 테스트 전략 §5.6). 수용 기준의 글자 그대로의 시나리오는
 * {@code TaskArchiveAcceptanceIntegrationTest}, 잠금 순서 경쟁은 {@code TaskLockOrderIntegrationTest}, 중간 실패 원자성은
 * {@code TaskAtomicityIntegrationTest}. 여기서는 연쇄의 세부를 본다.
 *
 * <ul>
 *   <li>단계마다 묶음 UPDATE 한 문장·묶음 활동 INSERT 한 문장({@link SqlStatementCounter}), 행마다 version+1, 감사 이벤트 하나.</li>
 *   <li>옮겨져 조상 {@code id} 가 자손보다 큰 트리에서도 단계 순서로 끝까지 간다.</li>
 *   <li>스스로 보관된 노드에서 멈춤, 가운데 단계의 보관은 아래로만, 부모가 보관된 깊은 Task 의 단독 복원 409.</li>
 *   <li>깊은 단계에서 상태가 그사이 보관된 Task 는 같은 묶음 문장에서 기본 상태 열 끝으로(D-046) — 위치·{@code completed_at}·활동.
 *       옮길 상태가 DONE 카테고리인 갈래(기본 상태로는 닿지 않는다)는 포트를 직접 불러 본다.</li>
 * </ul>
 * 트리는 API 로 만든 Task 를 SQL 로 엮는다({@code TaskTreeFixture} — 앱 규칙은 WBS-04 전 깊이 1, V11 은 막지 않는다).
 */
class TaskSubtreeCascadeIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TaskRepository taskRepository;

    private ProjectWorld world;
    private RegisteredUser actor;

    @BeforeEach
    void setUp() {
        world = ProjectWorld.create(new TestApi(mockMvc), "cascade" + UUID.randomUUID().toString().substring(0, 6));
        actor = world.pmember1();
    }

    /**
     * 옮겨진 5단계 트리: root(0) → a1(1) → b2(2) → c3(3) → d4(4), a1 아래 x2(2, 사용자가 먼저 보관) → y3(3), root 아래 sib1(1). c3·d4
     * 는 root 보다 먼저 만들어 {@code id} 가 조상보다 작다. root 보관 — UPDATE tasks 다섯 문장(자기 + 단계 넷), 활동 INSERT 다섯
     * 문장, 보관되지 않았던 자손 다섯은 {@code archived_via_parent=1}·version 1·같은 보관 시각·보관한 사람·활동 하나({@code PARENT_ARCHIVED}),
     * x2·y3 는 그대로, 감사는 root 하나. 복원도 같은 문장 수로 바로 그 행들만 되돌리고 x2 에서 멈춘다. 이어서 x2 복원은 y3 를 데려온다.
     */
    @Test
    @Tag("AC-382")
    void archiveAndRestoreWalkAMovedFiveLevelTreeOneBatchPerLevelAndStopAtASelfArchivedNode() throws Exception {
        String d4 = createTask(actor, world.p1(), "d4");
        String c3 = createTask(actor, world.p1(), "c3");
        String root = createTask(actor, world.p1(), "root");
        String a1 = createSubtask(actor, world.p1(), root, "a1");
        String sib1 = createSubtask(actor, world.p1(), root, "sib1");
        String b2 = createTask(actor, world.p1(), "b2");
        String x2 = createTask(actor, world.p1(), "x2");
        String y3 = createTask(actor, world.p1(), "y3");
        reparent(jdbc, b2, a1);
        reparent(jdbc, x2, a1);
        reparent(jdbc, c3, b2);
        reparent(jdbc, d4, c3);
        reparent(jdbc, y3, x2);
        assertThat(idBefore(jdbc, d4, root) && idBefore(jdbc, c3, b2)).as("전제: 옮겨진 트리 — 자손 id 가 조상보다 작다").isTrue();
        TaskApi.archive(actor, x2).expectStatus(200);
        List<String> cascaded = List.of(a1, sib1, b2, c3, d4);
        Map<String, Map<String, Object>> stopped = rows(List.of(x2, y3));
        assertThat(stopped.get(y3)).as("전제: y3 는 x2 를 따라 보관(깊은 연쇄)").containsEntry("archived_via_parent", true);

        Measured<ApiResponse> archived = SqlStatementCounter.measure(() -> TaskApi.archive(actor, root));
        archived.result().expectStatus(200);

        assertThat(statements(archived, "UPDATE tasks")).as("자기 + 단계마다 묶음 UPDATE 한 문장: %s", archived.statements())
                .isEqualTo(5);
        assertThat(statements(archived, "INSERT INTO task_activities")).as("자기 + 단계마다 묶음 활동 INSERT 한 문장").isEqualTo(5);
        Map<String, Object> rootRow = rows(List.of(root)).get(root);
        Map<String, Map<String, Object>> after = rows(cascaded);
        for (String id : cascaded) {
            assertThat(after.get(id)).as("연쇄 보관 — %s", id)
                    .containsEntry("archived_via_parent", true)
                    .containsEntry("version", 1L)
                    .containsEntry("archived_at", rootRow.get("archived_at"))
                    .containsEntry("archived_by", actor.id().toString());
            assertThat(activities(id)).as("활동 — %s", id).containsExactly("CREATED:USER", "ARCHIVED:PARENT_ARCHIVED");
        }
        assertThat(rootRow).containsEntry("archived_via_parent", false).containsEntry("version", 1L);
        assertThat(rows(List.of(x2, y3))).as("스스로 보관된 x2 와 그 하위 트리는 그대로").isEqualTo(stopped);
        assertThat(audits("TASK_ARCHIVED", root, a1, sib1, b2, c3, d4)).as("감사는 요청한 Task 하나").containsExactly(root);

        Measured<ApiResponse> restored = SqlStatementCounter.measure(() -> TaskApi.restore(actor, root));
        restored.result().expectStatus(200);

        assertThat(statements(restored, "UPDATE tasks")).as("복원도 단계마다 한 문장: %s", restored.statements()).isEqualTo(5);
        assertThat(statements(restored, "INSERT INTO task_activities")).isEqualTo(5);
        for (Map.Entry<String, Map<String, Object>> row : rows(cascaded).entrySet()) {
            assertThat(row.getValue()).as("연쇄 복원 — %s", row.getKey()).containsEntry("archived_at", null)
                    .containsEntry("archived_by", null).containsEntry("archived_via_parent", false)
                    .containsEntry("version", 2L);
            assertThat(activities(row.getKey())).last().isEqualTo("RESTORED:PARENT_RESTORED");
        }
        assertThat(rows(List.of(x2, y3))).as("복원은 스스로 보관된 x2 에서 멈춘다").isEqualTo(stopped);
        assertThat(audits("TASK_RESTORED", root, a1, sib1, b2, c3, d4)).containsExactly(root);

        TaskApi.restore(actor, x2).expectStatus(200);
        assertThat(rows(List.of(y3)).get(y3)).as("x2 복원이 y3 를 데려온다").containsEntry("archived_at", null)
                .containsEntry("version", 2L);
    }

    /**
     * 가운데 단계 보관은 아래로만: 사슬 r → a → b → c → d 에서 b 를 보관하면 c·d 만 함께, r·a 는 그대로(version 0). 부모가 보관된 c·d
     * 의 단독 복원은 409 {@code PARENT_ARCHIVED}(변화 없음), 다시 보관하면 멱등 200(변화 없음), b 복원은 c·d 를 되돌린다.
     */
    @Test
    @Tag("AC-382")
    void archivingAMiddleLevelCascadesOnlyDownwardAndADeepTaskUnderAnArchivedParentCannotBeRestoredAlone() {
        String r = createTask(actor, world.p1(), "r");
        String a = createSubtask(actor, world.p1(), r, "a");
        String b = createTask(actor, world.p1(), "b");
        String c = createTask(actor, world.p1(), "c");
        String d = createTask(actor, world.p1(), "d");
        reparent(jdbc, b, a);
        reparent(jdbc, c, b);
        reparent(jdbc, d, c);

        TaskApi.archive(actor, b).expectStatus(200);

        assertThat(rows(List.of(r, a))).allSatisfy((id, row) -> assertThat(row).as("사슬 위쪽은 그대로 — %s", id)
                .containsEntry("archived_at", null).containsEntry("version", 0L));
        assertThat(rows(List.of(c, d))).allSatisfy((id, row) -> assertThat(row).as("아래로 연쇄 — %s", id)
                .containsEntry("archived_via_parent", true).containsEntry("version", 1L));
        Map<String, Map<String, Object>> archived = rows(List.of(b, c, d));
        for (String deep : List.of(c, d)) {
            ApiResponse alone = actor.browser().post(TaskApi.taskPath(deep) + "/restore", Map.of("version", 1));
            assertThat(alone.status()).as("부모가 보관된 %s 단독 복원 — 본문: %s", deep, alone.body()).isEqualTo(409);
            assertThat(alone.code()).isEqualTo("PARENT_ARCHIVED");
        }
        actor.browser().post(TaskApi.taskPath(b) + "/archive", Map.of("version", 99)).expectStatus(200);
        assertThat(rows(List.of(b, c, d))).as("거부·멱등 보관은 변화 없음").isEqualTo(archived);

        TaskApi.restore(actor, b).expectStatus(200);
        assertThat(rows(List.of(b, c, d))).allSatisfy((id, row) -> assertThat(row).as("복원 — %s", id)
                .containsEntry("archived_at", null).containsEntry("version", 2L));
    }

    /**
     * 깊은 단계의 상태 대체(D-046): r → a → {s1, s2, keep}. s1·s2 는 DONE 카테고리 상태 S(완료 시각 있음), keep 은 기본 상태. r 보관 뒤 S 를
     * 보관하고 r 복원 — 2단계 묶음 UPDATE 한 문장에서 s1·s2 는 기본 상태 열 끝(복원 전 열의 최댓값보다 뒤, 서로 다른 위치 — {@code id} 순)으로
     * 옮겨지고 {@code completed_at} 은 기본 상태 카테고리를 따른다. 활동은 s1·s2 만 {@code UPDATED}/{@code STATUS}·{@code STATUS_ARCHIVED}, 셋
     * 모두 {@code RESTORED}/{@code PARENT_RESTORED}·version 2.
     */
    @Test
    void restoringMovesDeepDescendantsWhoseStatusWasArchivedMeanwhileInTheSameBatch() throws Exception {
        String doneStatus = WorkflowApi.createStatus(world.manager1(), world.p1(), "DONE", "WBS 완료 " + UUID.randomUUID());
        String r = createTask(actor, world.p1(), "r");
        String a = createSubtask(actor, world.p1(), r, "a");
        String s1 = createTask(actor, world.p1(), "s1");
        String s2 = createTask(actor, world.p1(), "s2");
        String keep = createTask(actor, world.p1(), "keep");
        for (String child : List.of(s1, s2, keep)) {
            reparent(jdbc, child, a);
        }
        TaskApi.changeStatus(actor, s1, doneStatus).expectStatus(200);
        TaskApi.changeStatus(actor, s2, doneStatus).expectStatus(200);
        TaskApi.archive(actor, r).expectStatus(200);
        WorkflowApi.archiveStatus(world.manager1(), world.p1(), doneStatus, null).expectStatus(200);
        Map<String, Object> fallback = jdbc.sql("""
                SELECT id, category FROM workflow_statuses WHERE project_id = :p AND is_default = 1
                """).param("p", UUID.fromString(world.p1())).query().singleRow();
        String fallbackId = fallback.get("id").toString();
        long columnMax = jdbc.sql("""
                SELECT COALESCE(MAX(position), 0) FROM tasks WHERE project_id = :p AND archived_at IS NULL AND status_id = :s
                """).param("p", UUID.fromString(world.p1())).param("s", UUID.fromString(fallbackId)).query(Long.class).single();

        Measured<ApiResponse> restored = SqlStatementCounter.measure(() -> TaskApi.restore(actor, r));
        restored.result().expectStatus(200);

        assertThat(statements(restored, "UPDATE tasks")).as("자기 + 단계 둘 — 대체도 같은 묶음 문장: %s", restored.statements())
                .isEqualTo(3);
        Map<String, Map<String, Object>> moved = jdbc.sql("""
                SELECT id, status_id, status_category, position, completed_at, version FROM tasks WHERE id IN (:ids) ORDER BY id
                """).param("ids", List.of(UUID.fromString(s1), UUID.fromString(s2))).query().listOfRows().stream()
                .collect(LinkedHashMap::new, (map, row) -> map.put(row.get("id").toString(), row), Map::putAll);
        List<Long> positions = moved.values().stream().map(row -> ((Number) row.get("position")).longValue()).toList();
        assertThat(positions).as("열 끝 — 서로 다르고 {id} 순으로 커진다").isSorted().doesNotHaveDuplicates()
                .allSatisfy(position -> assertThat(position).isGreaterThan(columnMax));
        boolean fallbackDone = "DONE".equals(fallback.get("category"));
        for (Map<String, Object> row : moved.values()) {
            assertThat(row.get("status_id").toString()).isEqualTo(fallbackId);
            assertThat(row.get("status_category")).isEqualTo(fallback.get("category"));
            assertThat(row.get("completed_at") != null).as("completed_at 은 새 카테고리를 따른다").isEqualTo(fallbackDone);
            assertThat(((Number) row.get("version")).longValue()).as("상태 변경 1 → 연쇄 보관 2 → 연쇄 복원(+대체) 3").isEqualTo(3L);
        }
        for (String id : List.of(s1, s2)) {
            assertThat(activities(id)).as("대체된 Task 의 활동 — %s", id).endsWith("RESTORED:PARENT_RESTORED",
                    "UPDATED:STATUS_ARCHIVED");
        }
        assertThat(activities(keep)).as("상태가 살아 있는 Task 는 복원만").endsWith("ARCHIVED:PARENT_ARCHIVED",
                "RESTORED:PARENT_RESTORED");
        assertThat(rows(List.of(keep)).get(keep)).containsEntry("archived_at", null).containsEntry("version", 2L);
    }

    /**
     * 묶음 복원의 상태 대체에서 옮길 상태가 DONE 카테고리일 때의 {@code completed_at}(WBS-03 cycle 1 리뷰 R2 —
     * {@code JdbcTaskRepository.restoreViaParent} 의 {@code CASE WHEN status_category = 'DONE' AND completed_at IS NOT NULL THEN
     * completed_at ELSE :at END}). 이 결과는 SET 평가 순서에 기대지 않는다 — V5 {@code ck_tasks__completed_at_matches_category} 가
     * DONE 카테고리의 행은 늘 완료 시각이 있고 그 밖은 없게 하므로 옛 카테고리와 옛 완료 시각이 같은 정보다(WBS-03 리뷰 c2 N2).
     * 프로젝트 기본 상태는 API({@code StatusCategory.canBeDefault})로도 DB({@code ck_workflow_statuses__default_active_open})로도
     * DONE 카테고리가 될 수 없어 이 갈래는 HTTP 로 닿지 않는다 — 그래서 포트를
     * 직접 부르고 활성 DONE 상태를 옮길 상태로 넘긴다. r → a → {wasDone(DONE 상태 — 완료 시각 있음), wasOpen(IN_PROGRESS — 없음),
     * stays(기본 상태 — 옮기지 않음)} 를 API 로 보관한 뒤 a 의 자식 단계를 한 문장으로 복원: wasDone 은 완료 시각을 그대로 두고(옛
     * 카테고리 DONE), wasOpen 은 복원 시각을 받고, 둘 다 옮길 상태·카테고리·위치로. stays 는 상태·위치·완료 시각이 그대로. 셋 모두 보관
     * 표시가 지워지고 version +1.
     */
    @Test
    void batchRestoreFallbackToADoneCategoryStatusKeepsCompletedAtOfPreviouslyDoneRowsAndStampsTheOthers() {
        String archivedDone = WorkflowApi.createStatus(world.manager1(), world.p1(), "DONE", "옛 완료 " + UUID.randomUUID());
        String archivedOpen = WorkflowApi.createStatus(world.manager1(), world.p1(), "IN_PROGRESS",
                "옛 진행 " + UUID.randomUUID());
        String doneTarget = WorkflowApi.createStatus(world.manager1(), world.p1(), "DONE", "대체 완료 " + UUID.randomUUID());
        String r = createTask(actor, world.p1(), "r");
        String a = createSubtask(actor, world.p1(), r, "a");
        String wasDone = createTask(actor, world.p1(), "wasDone");
        String wasOpen = createTask(actor, world.p1(), "wasOpen");
        String stays = createTask(actor, world.p1(), "stays");
        for (String child : List.of(wasDone, wasOpen, stays)) {
            reparent(jdbc, child, a);
        }
        TaskApi.changeStatus(actor, wasDone, archivedDone).expectStatus(200);
        TaskApi.changeStatus(actor, wasOpen, archivedOpen).expectStatus(200);
        TaskApi.archive(actor, r).expectStatus(200);
        Map<String, Map<String, Object>> before = statusRows(List.of(wasDone, wasOpen, stays));
        assertThat(before.get(wasDone).get("completed_at")).as("전제: wasDone 은 DONE — 완료 시각 있음").isNotNull();
        assertThat(before.get(wasOpen)).as("전제: wasOpen 은 DONE 이 아니다").containsEntry("completed_at", null)
                .containsEntry("status_category", "IN_PROGRESS");
        assertThat(before.values()).as("전제: 셋 다 부모 경유 보관")
                .allSatisfy(row -> assertThat(row).containsEntry("archived_via_parent", true));
        Instant at = Instant.parse("2031-03-04T05:06:07.123456Z");
        Map<UUID, Long> fallbackPositions = new LinkedHashMap<>();
        fallbackPositions.put(UUID.fromString(wasDone), 65_536L);
        fallbackPositions.put(UUID.fromString(wasOpen), 131_072L);

        int updated = taskRepository.restoreViaParent(UUID.fromString(world.p1()),
                List.of(UUID.fromString(wasDone), UUID.fromString(wasOpen), UUID.fromString(stays)),
                new StatusTarget(UUID.fromString(doneTarget), StatusCategory.DONE), fallbackPositions, at);

        assertThat(updated).isEqualTo(3);
        LocalDateTime stamped = LocalDateTime.ofInstant(at, ZoneOffset.UTC);
        Map<String, Map<String, Object>> after = statusRows(List.of(wasDone, wasOpen, stays));
        assertThat(after.get(wasDone)).as("옛 카테고리 DONE — 완료 시각 유지")
                .containsEntry("status_id", doneTarget).containsEntry("status_category", "DONE")
                .containsEntry("position", 65_536L).containsEntry("completed_at", before.get(wasDone).get("completed_at"));
        assertThat(after.get(wasOpen)).as("옛 카테고리 IN_PROGRESS — 복원 시각")
                .containsEntry("status_id", doneTarget).containsEntry("status_category", "DONE")
                .containsEntry("position", 131_072L).containsEntry("completed_at", stamped);
        assertThat(after.get(stays)).as("옮기지 않는 행 — 상태·위치·완료 시각 그대로")
                .containsEntry("status_id", before.get(stays).get("status_id"))
                .containsEntry("status_category", before.get(stays).get("status_category"))
                .containsEntry("position", before.get(stays).get("position")).containsEntry("completed_at", null);
        for (String id : List.of(wasDone, wasOpen, stays)) {
            assertThat(after.get(id)).as("보관 표시 지움·version +1 — %s", id).containsEntry("archived_at", null)
                    .containsEntry("archived_via_parent", false).containsEntry("updated_at", stamped)
                    .containsEntry("version", (Long) before.get(id).get("version") + 1);
        }
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────

    /** Task 행의 상태·위치·완료 시각·보관 표시·version(DB, 시각은 UTC {@code LocalDateTime}) — {@code id} 별. */
    private Map<String, Map<String, Object>> statusRows(List<String> taskIds) {
        Map<String, Map<String, Object>> rows = new LinkedHashMap<>();
        for (String id : taskIds) {
            rows.put(id, jdbc.sql("""
                    SELECT status_id, status_category, position, completed_at, archived_at, archived_via_parent, version,
                           updated_at
                      FROM tasks WHERE id = :t
                    """).param("t", UUID.fromString(id)).query((rs, rowNum) -> {
                        Map<String, Object> row = new LinkedHashMap<>();
                        row.put("status_id", rs.getObject("status_id", UUID.class).toString());
                        row.put("status_category", rs.getString("status_category"));
                        row.put("position", rs.getLong("position"));
                        row.put("completed_at", rs.getObject("completed_at", LocalDateTime.class));
                        row.put("archived_at", rs.getObject("archived_at", LocalDateTime.class));
                        row.put("archived_via_parent", rs.getBoolean("archived_via_parent"));
                        row.put("version", rs.getLong("version"));
                        row.put("updated_at", rs.getObject("updated_at", LocalDateTime.class));
                        return row;
                    }).single());
        }
        return rows;
    }

    private static long statements(Measured<ApiResponse> measured, String prefix) {
        return measured.statements().stream().filter(sql -> sql.startsWith(prefix)).count();
    }

    /** Task 행의 보관 표시·version(DB) — {@code id} 별. */
    private Map<String, Map<String, Object>> rows(List<String> taskIds) {
        Map<String, Map<String, Object>> rows = new LinkedHashMap<>();
        for (String id : taskIds) {
            Map<String, Object> row = jdbc.sql("""
                    SELECT archived_at, archived_by, archived_via_parent, version, updated_at FROM tasks WHERE id = :t
                    """).param("t", UUID.fromString(id)).query().singleRow();
            Map<String, Object> normalized = new LinkedHashMap<>();
            normalized.put("archived_at", row.get("archived_at"));
            normalized.put("archived_by", row.get("archived_by") == null ? null : row.get("archived_by").toString());
            normalized.put("archived_via_parent", toBoolean(row.get("archived_via_parent")));
            normalized.put("version", ((Number) row.get("version")).longValue());
            normalized.put("updated_at", row.get("updated_at"));
            rows.put(id, normalized);
        }
        return rows;
    }

    private static boolean toBoolean(Object value) {
        return value instanceof Boolean flag ? flag : ((Number) value).intValue() != 0;
    }

    /** 그 Task 의 활동 "type:cause"(만든 순서). */
    private List<String> activities(String taskId) {
        return jdbc.sql("SELECT type, cause FROM task_activities WHERE task_id = :t ORDER BY created_at, id")
                .param("t", UUID.fromString(taskId))
                .query((rs, rowNum) -> rs.getString("type") + ":" + rs.getString("cause")).list();
    }

    /** 그 이벤트의 감사 대상 중 {@code taskIds} 에 든 것. */
    private List<String> audits(String eventType, String... taskIds) {
        return jdbc.sql("SELECT target_id FROM audit_logs WHERE event_type = :e AND target_id IN (:ids) ORDER BY id")
                .param("e", eventType)
                .param("ids", java.util.Arrays.stream(taskIds).map(UUID::fromString).toList())
                .query((rs, rowNum) -> rs.getObject(1, UUID.class).toString()).list();
    }
}
