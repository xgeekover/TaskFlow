package com.taskflow.task;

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
import java.util.ArrayList;
import java.util.Arrays;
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
 * 요약 Task 날짜 집계 — 쓰기 쪽 (D-129, 카드 WBS-06 — {@code TaskRollups}). 요약의 시작·마감 = 보관되지 않은 자식 구간의 최소·최대(날짜
 * 하나 = 하루, 날짜 없음 무시, 날짜 있는 자식이 없으면 null)를 요약의 입력을 바꾸는 모든 쓰기 — 부모가 있는 생성, 일정 변경, 이동(옛
 * 사슬과 새 사슬 — {@code moveTask}·{@code updateTask} 부모 변경), 보관, 복원 — 가 같은 트랜잭션에서 뿌리까지 다시 계산한다. 값이 바뀐
 * 요약만 version +1·활동 {@code UPDATED}/{@code START_DATE}·{@code DUE_DATE}(원인 {@code SUBTASK_ROLLUP}, 행위자 = 요청한 사람)이고 알림은
 * 없다. 요약에 날짜를 보낸 {@code updateTask} 는 422 {@code SCHEDULE_DERIVED}(값이 같아도 — {@code changeTaskSchedule} 은
 * {@code TaskScheduleChangeIntegrationTest}). AC-382(b)·AC-383·AC-385(b).
 */
class TaskRollupIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private ProjectWorld world;
    private RegisteredUser actor;

    @BeforeEach
    void setUp() {
        world = ProjectWorld.create(new TestApi(mockMvc), "rollup" + UUID.randomUUID().toString().substring(0, 6));
        actor = world.pmember1();
    }

    /**
     * AC-383: 5단계 사슬 r(0) → a(1) → b(2) → c(3) → leaf(4)에서 깊이 4 잎의 일정 변경 — 조상 넷의 시작·마감이 같은 요청에서 잎의 구간이
     * 되고, 넷 다 version +1·활동 두 행(원인 {@code SUBTASK_ROLLUP}, 행위자 = 요청한 사람)이다. 알림 행은 그대로. 같은 값으로 다시 보내면
     * 아무 요약도 바뀌지 않는다(version 그대로).
     */
    @Test
    @Tag("AC-383")
    void aDepthFourLeafScheduleChangeRollsUpAllFourAncestors() {
        List<String> chain = chain(5);
        String leaf = chain.get(4);
        Map<String, Long> versions = versions(chain.subList(0, 4));
        long notifications = count("SELECT COUNT(*) FROM notifications");

        TaskApi.changeSchedule(world.manager1(), leaf, "2026-12-01", "2026-12-05").expectStatus(200);

        for (String ancestor : chain.subList(0, 4)) {
            assertThat(dates(ancestor)).as("조상 %d", chain.indexOf(ancestor)).containsExactly("2026-12-01", "2026-12-05");
            assertThat(version(ancestor)).as("바뀐 요약은 version +1").isEqualTo(versions.get(ancestor) + 1);
            assertThat(rollupActivities(ancestor)).as("활동 START_DATE·DUE_DATE — 원인 SUBTASK_ROLLUP, 행위자 = 요청한 사람")
                    .containsExactly("START_DATE null→2026-12-01 " + world.manager1().id(),
                            "DUE_DATE null→2026-12-05 " + world.manager1().id());
        }
        assertThat(count("SELECT COUNT(*) FROM notifications")).as("집계는 알림 행을 만들지 않는다").isEqualTo(notifications);

        Map<String, Long> after = versions(chain.subList(0, 4));
        TaskApi.changeSchedule(world.manager1(), leaf, "2026-12-01", "2026-12-05").expectStatus(200);
        assertThat(versions(chain.subList(0, 4))).as("같은 값 — 요약도 그대로(D-055)").isEqualTo(after);

        // 한쪽만 바뀌면 그 활동 한 행만
        TaskApi.changeSchedule(world.manager1(), leaf, "2026-12-01", "2026-12-08").expectStatus(200);
        assertThat(dates(chain.getFirst())).containsExactly("2026-12-01", "2026-12-08");
        assertThat(rollupActivities(chain.getFirst())).hasSize(3).last().asString().startsWith("DUE_DATE 2026-12-05→2026-12-08");
    }

    /**
     * AC-383: 깊이 3 Task 아래 날짜 있는 자식 생성 — 새 자식의 사슬(깊이 3 → 뿌리)이 다시 계산된다. 날짜 있는 잎 c3 은 첫 자식을 얻어
     * 자기 날짜 대신 자식의 구간을 갖는다. 형제의 구간과 합쳐지는 조상은 최소·최대.
     */
    @Test
    @Tag("AC-383")
    void creatingADatedChildUnderADepthThreeTaskRollsUpItsChain() {
        List<String> chain = chain(4);
        String c3 = chain.get(3);
        TaskApi.changeSchedule(actor, c3, "2026-12-10", "2026-12-12").expectStatus(200);
        createTask(actor, world.p1(), "a1 의 다른 자식", Map.of("parentTaskId", chain.get(1), "dueDate", "2026-12-20"));
        assertThat(dates(chain.getFirst())).containsExactly("2026-12-10", "2026-12-20");

        createTask(actor, world.p1(), "깊이 4 자식", Map.of("parentTaskId", c3, "startDate", "2026-12-01", "dueDate",
                "2026-12-03"));

        assertThat(dates(c3)).as("잎이 요약이 됨 — 자식의 구간").containsExactly("2026-12-01", "2026-12-03");
        assertThat(dates(chain.get(2))).containsExactly("2026-12-01", "2026-12-03");
        assertThat(dates(chain.get(1))).as("형제의 마감(날짜 하나 = 하루)과 합침").containsExactly("2026-12-01", "2026-12-20");
        assertThat(dates(chain.getFirst())).containsExactly("2026-12-01", "2026-12-20");

        // 날짜 없는 자식을 더해도 집계 값이 같으면 요약은 그대로 — version·활동 없음(D-055)
        long c3Version = version(c3);
        int c3Activities = rollupActivities(c3).size();
        createSubtask(actor, world.p1(), c3, "날짜 없는 형제");
        assertThat(dates(c3)).containsExactly("2026-12-01", "2026-12-03");
        assertThat(version(c3)).as("값이 같으면 version 그대로").isEqualTo(c3Version);
        assertThat(rollupActivities(c3)).hasSize(c3Activities);
    }

    /**
     * AC-383·D-129 "잎이 요약이 되면": 날짜 있는 잎이 첫 자식을 얻는다 — 날짜 없는 자식(생성)이면 둘 다 null, 날짜 있는 자식(생성)이면 그
     * 구간, 이동해 들어온 자식({@code moveTask})·부모 변경({@code updateTask})도 같다. 바뀌면 활동 원인 {@code SUBTASK_ROLLUP}.
     */
    @Test
    @Tag("AC-383")
    void aDatedLeafThatGetsItsFirstChildTakesTheChildrensRangeOrNoDates() {
        Map<String, Object> dated = Map.of("startDate", "2026-11-10", "dueDate", "2026-11-20");
        String undatedChildLeaf = createTask(actor, world.p1(), "날짜 없는 첫 자식", dated).json("$.id");
        createSubtask(actor, world.p1(), undatedChildLeaf, "날짜 없음");
        assertThat(dates(undatedChildLeaf)).as("생성 — 날짜 없는 자식뿐이면 null").containsExactly(null, null);
        assertThat(rollupActivities(undatedChildLeaf)).containsExactly("START_DATE 2026-11-10→null " + actor.id(),
                "DUE_DATE 2026-11-20→null " + actor.id());

        String datedChildLeaf = createTask(actor, world.p1(), "날짜 있는 첫 자식", dated).json("$.id");
        createTask(actor, world.p1(), "자식", Map.of("parentTaskId", datedChildLeaf, "startDate", "2026-11-12"));
        assertThat(dates(datedChildLeaf)).as("생성 — 시작만 있는 자식 = 그날 하루").containsExactly("2026-11-12", "2026-11-12");

        String moveTarget = createTask(actor, world.p1(), "이동으로 첫 자식", dated).json("$.id");
        String mover = createTask(actor, world.p1(), "옮겨 올 Task", Map.of("dueDate", "2026-11-30")).json("$.id");
        world.admin1().browser().post(TaskMoveIntegrationTest.movePath(mover),
                TaskMoveIntegrationTest.body(0, moveTarget, null)).expectStatus(200);
        assertThat(dates(moveTarget)).as("moveTask — 자식의 구간").containsExactly("2026-11-30", "2026-11-30");

        String patchTarget = createTask(actor, world.p1(), "부모 변경으로 첫 자식", dated).json("$.id");
        String patched = createTask(actor, world.p1(), "부모를 바꿀 Task");
        TaskApi.patch(actor, patched, Map.of("parentTaskId", patchTarget)).expectStatus(200);
        assertThat(dates(patchTarget)).as("updateTask 부모 변경 — 날짜 없는 자식뿐이면 null").containsExactly(null, null);
    }

    /**
     * AC-383·WBS-05 리뷰 R8: 날짜 있는 하위 트리 S 를 다른 부모 아래로 옮기면 옛 사슬과 새 사슬이 다시 계산된다 — {@code moveTask} 와
     * {@code updateTask} 의 부모 변경 둘 다. 옛 부모는 남은 자식의 구간, 마지막 자식을 잃은 옛 부모는 마지막 값을 지닌 채 잎이 되어 다시
     * 편집할 수 있다. 공통 조상은 두 갈래가 끝난 뒤 한 번 계산된다(같은 뿌리 안의 이동).
     */
    @Test
    @Tag("AC-383")
    void movingADatedSubtreeRecomputesTheOldAndTheNewChain() {
        String root = createTask(actor, world.p1(), "뿌리");
        String oldParent = createSubtask(actor, world.p1(), root, "옛 부모");
        String stay = createTask(actor, world.p1(), "남는 자식", Map.of("parentTaskId", oldParent, "startDate", "2026-12-01",
                "dueDate", "2026-12-02")).json("$.id");
        String s = createSubtask(actor, world.p1(), oldParent, "옮길 S");
        createTask(actor, world.p1(), "S 의 자식", Map.of("parentTaskId", s, "startDate", "2026-12-20", "dueDate",
                "2026-12-25"));
        String otherRoot = createTask(actor, world.p1(), "다른 뿌리");
        String newParent = createSubtask(actor, world.p1(), otherRoot, "새 부모");
        assertThat(dates(oldParent)).containsExactly("2026-12-01", "2026-12-25");
        assertThat(dates(root)).containsExactly("2026-12-01", "2026-12-25");

        world.admin1().browser().post(TaskMoveIntegrationTest.movePath(s),
                TaskMoveIntegrationTest.body(version(s), newParent, null)).expectStatus(200);

        assertThat(dates(oldParent)).as("옛 사슬 — 남은 자식의 구간").containsExactly("2026-12-01", "2026-12-02");
        assertThat(dates(root)).containsExactly("2026-12-01", "2026-12-02");
        assertThat(dates(newParent)).as("새 사슬 — 들어온 하위 트리의 구간").containsExactly("2026-12-20", "2026-12-25");
        assertThat(dates(otherRoot)).containsExactly("2026-12-20", "2026-12-25");
        assertThat(rollupActivities(newParent)).hasSize(2);

        // updateTask 의 부모 변경도 옛·새 사슬 — 같은 뿌리 안으로 되돌리기(공통 조상 root)
        TaskApi.patch(actor, s, Map.of("parentTaskId", oldParent)).expectStatus(200);
        assertThat(dates(oldParent)).containsExactly("2026-12-01", "2026-12-25");
        assertThat(dates(root)).containsExactly("2026-12-01", "2026-12-25");
        assertThat(dates(newParent)).as("마지막 자식을 잃은 옛 부모 — 마지막 값이 남는다").containsExactly("2026-12-20",
                "2026-12-25");
        assertThat(dates(otherRoot)).as("다른 뿌리는 아직 요약(날짜 없는 자식 새 부모가 아니라 마지막 값을 지닌 새 부모)")
                .containsExactly("2026-12-20", "2026-12-25");
        ApiResponse editable = TaskApi.changeSchedule(actor, newParent, "2027-01-04", "2027-01-05").expectStatus(200);
        assertThat(editable.jsonMap()).as("잎이 된 옛 부모는 다시 편집할 수 있다").containsEntry("startDate", "2027-01-04");
        assertThat(dates(otherRoot)).as("그 편집도 사슬을 집계").containsExactly("2027-01-04", "2027-01-05");

        // 같은 부모 안에서 순서만 바꾸는 이동은 날짜를 바꾸지 않는다
        long rootVersion = version(root);
        world.admin1().browser().post(TaskMoveIntegrationTest.movePath(stay),
                TaskMoveIntegrationTest.body(version(stay), oldParent, s)).expectStatus(200);
        assertThat(version(root)).isEqualTo(rootVersion);
        assertThat(dates(oldParent)).containsExactly("2026-12-01", "2026-12-25");
    }

    /**
     * AC-383: 날짜 있는 유일한 자식 보관 → 부모는 남은(날짜 없는) 자식의 범위 = null, 다시 복원 → 그 자식의 구간. 보관·복원은 그 Task 의
     * 사슬을 다시 계산한다. 유일한 자식을 보관하면 부모는 요약이 아니게 되어 마지막 값을 지닌다.
     */
    @Test
    @Tag("AC-383")
    void archivingAndRestoringTheOnlyDatedChildRecomputesTheChain() {
        String root = createTask(actor, world.p1(), "뿌리");
        String parent = createSubtask(actor, world.p1(), root, "부모");
        createSubtask(actor, world.p1(), parent, "날짜 없는 자식");
        String dated = createTask(actor, world.p1(), "날짜 있는 자식", Map.of("parentTaskId", parent, "startDate",
                "2026-12-03", "dueDate", "2026-12-04")).json("$.id");
        assertThat(dates(parent)).containsExactly("2026-12-03", "2026-12-04");

        TaskApi.archive(actor, dated).expectStatus(200);
        assertThat(dates(parent)).as("보관 뒤 — 남은 자식의 범위(날짜 없음)").containsExactly(null, null);
        assertThat(dates(root)).containsExactly(null, null);

        TaskApi.restore(actor, dated).expectStatus(200);
        assertThat(dates(parent)).as("복원 — 다시 그 자식의 구간").containsExactly("2026-12-03", "2026-12-04");
        assertThat(dates(root)).containsExactly("2026-12-03", "2026-12-04");

        String lonelyParent = createTask(actor, world.p1(), "자식 하나뿐인 부모");
        String only = createTask(actor, world.p1(), "유일한 자식", Map.of("parentTaskId", lonelyParent, "dueDate",
                "2026-12-09")).json("$.id");
        TaskApi.archive(actor, only).expectStatus(200);
        assertThat(dates(lonelyParent)).as("요약이 아니게 됨 — 마지막 값").containsExactly("2026-12-09", "2026-12-09");
    }

    /**
     * AC-382(b): 저장된 날짜가 함께 보관된 자식들과 맞지 않는 보관된 요약 P(그 하위 트리 안의 요약 Q 도 맞지 않음 — V11 전 데이터처럼 SQL
     * 픽스처)를 복원 — 같은 요청에서 복원된 하위 트리가 아래에서 위로(Q 먼저, 그다음 P) 다시 계산되고 그다음 P 의 조상 사슬. 끝에 Q·P·뿌리의
     * 저장된 날짜 = 새로 계산한 값, 바뀐 요약마다 활동 원인 {@code SUBTASK_ROLLUP}.
     */
    @Test
    @Tag("AC-382")
    void restoringAnArchivedSummaryRecomputesTheRestoredSubtreeBottomUpThenTheChain() {
        String root = createTask(actor, world.p1(), "뿌리 R");
        createTask(actor, world.p1(), "R 의 다른 자식 K", Map.of("parentTaskId", root, "startDate", "2026-12-20",
                "dueDate", "2026-12-21"));
        String p = createSubtask(actor, world.p1(), root, "요약 P");
        String q = createSubtask(actor, world.p1(), p, "요약 Q");
        createTask(actor, world.p1(), "Q 의 잎 G", Map.of("parentTaskId", q, "startDate", "2026-12-05", "dueDate",
                "2026-12-06"));
        createTask(actor, world.p1(), "P 의 잎 H", Map.of("parentTaskId", p, "startDate", "2026-12-01", "dueDate",
                "2026-12-02"));
        TaskApi.archive(actor, p).expectStatus(200);
        assertThat(dates(root)).as("보관 — 조상 사슬만 다시 계산").containsExactly("2026-12-20", "2026-12-21");
        // V11 전 데이터처럼 낡은 요약 날짜(활동·version 없이)
        jdbc.sql("UPDATE tasks SET start_date = '2027-01-01', due_date = '2027-01-02' WHERE id = :id")
                .param("id", UUID.fromString(p)).update();
        jdbc.sql("UPDATE tasks SET start_date = '2027-02-01', due_date = '2027-02-02' WHERE id = :id")
                .param("id", UUID.fromString(q)).update();
        long qVersion = version(q);
        long pVersion = version(p);

        TaskApi.restore(actor, p).expectStatus(200);

        assertThat(dates(q)).as("가장 깊은 복원 단계부터 — Q = G").containsExactly("2026-12-05", "2026-12-06");
        assertThat(dates(p)).as("그다음 P = H ∪ (새로 계산한) Q").containsExactly("2026-12-01", "2026-12-06");
        assertThat(dates(root)).as("그다음 조상 사슬 — R = K ∪ P").containsExactly("2026-12-01", "2026-12-21");
        assertThat(version(q)).as("복원 +1, 집계 +1").isEqualTo(qVersion + 2);
        assertThat(version(p)).isEqualTo(pVersion + 2);
        assertThat(rollupActivities(q)).as("G 생성 때 두 행, 복원 집계 때 두 행").hasSize(4).endsWith(
                "START_DATE 2027-02-01→2026-12-05 " + actor.id(), "DUE_DATE 2027-02-02→2026-12-06 " + actor.id());
        assertThat(rollupActivities(p)).last().asString().startsWith("DUE_DATE 2027-01-02→2026-12-06");
        assertThat(rollupActivities(root)).last().asString().startsWith("START_DATE 2026-12-20→2026-12-01");
    }

    /**
     * AC-382(b)·WBS-06 리뷰 c1 R1 — 복원 집계의 SQL 문장 수({@link SqlStatementCounter}): 뿌리 R → 보관된 요약 P → 요약 Q₁…Qₖ → 날짜 있는
     * 잎(Qᵢ 마다 하나), P·Qᵢ 의 저장된 날짜는 낡음(SQL 픽스처). P 를 복원하면 복원된 단계(P, Q 들, 잎들)마다 집계 한 문장 + 그 단계에
     * 요약이 있으면 요약 읽기 한 문장, 그다음 사슬(R)은 읽기 한 문장 + 집계 한 문장 — 요약마다 따로 읽는 {@code SELECT} 가 없다:
     * k = 1 과 k = 3 의 Task 행 읽기 수가 같다. 쓰기는 바뀐 요약마다 UPDATE 한 문장(k + 1).
     */
    @Test
    @Tag("AC-382")
    void restoreRollUpReadsEachRestoredLevelsSummariesInOneStatementNotOnePerSummary() throws Exception {
        Measured<ApiResponse> one = restoreWithStaleSummaries(1);
        Measured<ApiResponse> three = restoreWithStaleSummaries(3);

        for (Map.Entry<Integer, Measured<ApiResponse>> run : Map.of(1, one, 3, three).entrySet()) {
            int k = run.getKey();
            List<String> statements = run.getValue().statements();
            assertThat(count(statements, AGGREGATE)).as("k=%d: 복원된 단계 셋 + 사슬 조상 하나 — 집계 넷: %s", k, statements)
                    .isEqualTo(4);
            List<String> rollup = rollupWindow(statements);
            assertThat(count(rollup, TASK_ROW_READ))
                    .as("k=%d: 요약 읽기 = 요약이 있는 복원 단계 둘(Q 들, P) + 사슬 하나 — 복원 단계 셋 + 1 이하: %s", k, rollup)
                    .isEqualTo(3);
            assertThat(count(rollup, "UPDATE tasks")).as("k=%d: 바뀐 요약마다 UPDATE 한 문장(Q 들 + P)", k).isEqualTo(k + 1);
        }
        assertThat(count(three.statements(), TASK_ROW_READ)).as("요약마다 따로 읽지 않는다 — 요청 전체의 Task 행 읽기 수가 k 와 무관")
                .isEqualTo(count(one.statements(), TASK_ROW_READ));
    }

        /**
     * AC-383·D-129 Q1: 요약에 {@code startDate}·{@code dueDate} 를 담은 {@code PATCH /tasks/{요약}} 은 422 {@code SCHEDULE_DERIVED} —
     * 지금과 같은 값·한쪽만·비움(null) 모두, 다른 필드와 함께 보내도 아무것도 바뀌지 않는다. 날짜를 보내지 않는 수정은 200.
     */
    @Test
    @Tag("AC-383")
    void patchingASummaryWithADateFieldIsRefusedEvenWithTheSameValue() {
        String summary = createTask(actor, world.p1(), "요약");
        createTask(actor, world.p1(), "자식", Map.of("parentTaskId", summary, "startDate", "2026-12-01", "dueDate",
                "2026-12-05"));
        long version = version(summary);

        Map<String, Object> clearDue = new LinkedHashMap<>();
        clearDue.put("dueDate", null);
        for (Map<String, Object> change : List.of(Map.<String, Object>of("startDate", "2026-12-01"),
                Map.<String, Object>of("dueDate", "2026-12-05", "startDate", "2026-12-01"), clearDue,
                Map.<String, Object>of("title", "이름도 바꿈", "dueDate", "2026-12-31"))) {
            ApiResponse refused = TaskApi.patch(actor, summary, change).expectStatus(422);
            assertThat(refused.code()).as("본문 %s", change).isEqualTo("SCHEDULE_DERIVED");
        }
        assertThat(TaskApi.get(actor, summary).jsonMap()).as("변화 없음").containsEntry("version", (int) version)
                .containsEntry("title", "요약").containsEntry("startDate", "2026-12-01").containsEntry("dueDate", "2026-12-05");

        assertThat(TaskApi.patch(actor, summary, Map.of("title", "요약 2")).expectStatus(200).jsonMap())
                .containsEntry("title", "요약 2").containsEntry("startDate", "2026-12-01");
    }

    /**
     * AC-385(b): 관계없는 두 요약 사이 간선의 {@code scheduleConflict} 는 집계된 날짜로 계산된다(D-131 — {@code TaskPolicies
     * .isScheduleConflict}) — 선행 요약의 집계된 마감이 후행 요약의 집계된 시작보다 늦으면 참, 자식 일정이 바뀌어 풀리면 거짓.
     */
    @Test
    @Tag("AC-385")
    void theScheduleConflictOfADependencyBetweenSummariesUsesTheRolledUpDates() {
        String first = createTask(actor, world.p1(), "선행 요약");
        String firstChild = createTask(actor, world.p1(), "선행 자식", Map.of("parentTaskId", first, "startDate",
                "2026-12-01", "dueDate", "2026-12-10")).json("$.id");
        String second = createTask(actor, world.p1(), "후행 요약");
        createTask(actor, world.p1(), "후행 자식", Map.of("parentTaskId", second, "startDate", "2026-12-05", "dueDate",
                "2026-12-15"));

        assertThat(TaskApi.addDependency(actor, second, first).expectStatus(201).<Boolean>json("$.scheduleConflict"))
                .as("후행의 집계된 시작 12-05 < 선행의 집계된 마감 12-10").isTrue();

        TaskApi.changeSchedule(actor, firstChild, "2026-12-01", "2026-12-04").expectStatus(200);
        assertThat(TaskApi.dependencies(actor, second).<List<Boolean>>json("$.predecessors[*].scheduleConflict"))
                .as("자식 일정이 바뀌어 집계된 마감 12-04 — 어긋남 풀림").containsExactly(false);
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────

    /** 길이 {@code levels} 의 사슬(뿌리 → 깊이 levels−1) — API 로 만든다(WBS-04 — 5단계까지). 모두 날짜 없음. */
    private List<String> chain(int levels) {
        String[] ids = new String[levels];
        ids[0] = createTask(actor, world.p1(), "깊이 0");
        for (int depth = 1; depth < levels; depth++) {
            ids[depth] = createSubtask(actor, world.p1(), ids[depth - 1], "깊이 " + depth);
        }
        return List.of(ids);
    }

    /** {@link #restoreRollUpReadsEachRestoredLevelsSummariesInOneStatementNotOnePerSummary} 의 집계 문장(TaskRepository.activeChildSchedules). */
    private static final String AGGREGATE = "SELECT parent_task_id, MIN(start_date)";

    /** Task 행 전체 읽기 — findById·lockById·lockByIds·findByIds 가 같은 열 목록으로 시작한다(문장 앞 160자만 남는다). */
    private static final String TASK_ROW_READ = "SELECT id, project_id, parent_task_id, status_id, status_category";

    /**
     * R → P(요약) → Q₁…Qₖ(요약) → 잎 Lᵢ(2026-12-0{2i}~2026-12-1{i}) 을 만들고 P 를 보관한 뒤 P·Qᵢ 의 날짜를 SQL 로 낡게 하고 P 복원 요청
     * 하나(version 은 측정 밖에서 읽는다)를 잰다. 끝 값도 확인한다 — Qᵢ = Lᵢ, P = 잎들의 범위, R 은 그대로.
     */
    private Measured<ApiResponse> restoreWithStaleSummaries(int summaries) throws Exception {
        String root = createTask(actor, world.p1(), "뿌리 R" + summaries);
        String p = createSubtask(actor, world.p1(), root, "요약 P");
        List<String> qs = new ArrayList<>();
        for (int i = 1; i <= summaries; i++) {
            String q = createSubtask(actor, world.p1(), p, "요약 Q" + i);
            createTask(actor, world.p1(), "잎 L" + i, Map.of("parentTaskId", q, "startDate", "2026-12-0" + (2 * i),
                    "dueDate", "2026-12-1" + i));
            qs.add(q);
        }
        String expectedDue = "2026-12-1" + summaries;
        assertThat(dates(p)).containsExactly("2026-12-02", expectedDue);
        TaskApi.archive(actor, p).expectStatus(200);
        for (String stale : concat(qs, p)) {
            jdbc.sql("UPDATE tasks SET start_date = '2027-03-01', due_date = '2027-03-02' WHERE id = :id")
                    .param("id", UUID.fromString(stale)).update();
        }
        long rootVersion = version(root);
        long pVersion = version(p);

        Measured<ApiResponse> restored = SqlStatementCounter.measure(() -> actor.browser()
                .post(TaskApi.taskPath(p) + "/restore", Map.of("version", pVersion)));
        restored.result().expectStatus(200);

        for (int i = 1; i <= summaries; i++) {
            assertThat(dates(qs.get(i - 1))).as("Q%d = L%d", i, i).containsExactly("2026-12-0" + (2 * i), "2026-12-1" + i);
        }
        assertThat(dates(p)).as("P = 잎들의 범위").containsExactly("2026-12-02", expectedDue);
        assertThat(dates(root)).containsExactly("2026-12-02", expectedDue);
        assertThat(version(root)).as("R 은 값이 같아 쓰지 않는다").isEqualTo(rootVersion);
        return restored;
    }

    /** 집계 구간 — 첫 집계 문장부터 마지막 집계 문장까지(복원 연쇄가 끝난 뒤, 응답 조립 전). */
    private static List<String> rollupWindow(List<String> statements) {
        int first = -1;
        int last = -1;
        for (int i = 0; i < statements.size(); i++) {
            if (statements.get(i).startsWith(AGGREGATE)) {
                first = first < 0 ? i : first;
                last = i;
            }
        }
        assertThat(first).as("집계 문장이 있다: %s", statements).isNotNegative();
        return statements.subList(first, last + 1);
    }

    private static long count(List<String> statements, String prefix) {
        return statements.stream().filter(sql -> sql.startsWith(prefix)).count();
    }

    private static List<String> concat(List<String> ids, String id) {
        List<String> all = new ArrayList<>(ids);
        all.add(id);
        return all;
    }

    /** 저장된 [시작, 마감](ISO 날짜 글 — 없으면 null). */
    private List<String> dates(String taskId) {
        return jdbc.sql("SELECT start_date, due_date FROM tasks WHERE id = :t").param("t", UUID.fromString(taskId))
                .query((rs, rowNum) -> {
                    java.sql.Date start = rs.getDate("start_date");
                    java.sql.Date due = rs.getDate("due_date");
                    return Arrays.asList(start == null ? null : start.toLocalDate().toString(),
                            due == null ? null : due.toLocalDate().toString());
                }).single();
    }

    private long version(String taskId) {
        return jdbc.sql("SELECT version FROM tasks WHERE id = :t").param("t", UUID.fromString(taskId))
                .query(Long.class).single();
    }

    private Map<String, Long> versions(List<String> taskIds) {
        Map<String, Long> versions = new LinkedHashMap<>();
        taskIds.forEach(id -> versions.put(id, version(id)));
        return versions;
    }

    private long count(String sql) {
        return jdbc.sql(sql).query(Long.class).single();
    }

    /** 원인 {@code SUBTASK_ROLLUP} 활동 — "필드 이전→이후 행위자"(생성 순, 같은 시각이면 행 순서). */
    private List<String> rollupActivities(String taskId) {
        return jdbc.sql("""
                SELECT field, JSON_UNQUOTE(old_value) AS old_value, JSON_UNQUOTE(new_value) AS new_value, actor_id, type
                  FROM task_activities WHERE task_id = :t AND cause = 'SUBTASK_ROLLUP' ORDER BY created_at, id
                """).param("t", UUID.fromString(taskId))
                .query((rs, rowNum) -> {
                    assertThat(rs.getString("type")).isEqualTo("UPDATED");
                    String oldValue = rs.getString("old_value");
                    String newValue = rs.getString("new_value");
                    return rs.getString("field") + " " + (oldValue == null || "null".equals(oldValue) ? "null" : oldValue)
                            + "→" + (newValue == null || "null".equals(newValue) ? "null" : newValue) + " "
                            + rs.getString("actor_id");
                }).list();
    }
}
