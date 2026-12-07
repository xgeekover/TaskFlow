package com.taskflow.task;

import static com.taskflow.support.api.ProjectWorld.createProject;
import static com.taskflow.support.api.TaskApi.createSubtask;
import static com.taskflow.support.api.TaskApi.createTask;
import static com.taskflow.support.api.TaskApi.taskPath;
import static com.taskflow.support.api.TaskApi.tasksPath;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.SqlStatementCounter;
import com.taskflow.support.SqlStatementCounter.Measured;
import com.taskflow.support.TaskTreeFixture;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * {@code moveTask} — 부모 바꾸기 + 순서 바꾸기(WBS-05, D-130·D-131·D-133, AC-380(b)(c)·AC-381(b)). 들여쓰기·내어쓰기·순서 조합,
 * {@code afterTaskId} 뒤·null = 맨 앞·마지막 뒤, 보관된 형제를 이웃으로 셈, 같은 값 두 형제 사이 = 묶음 전체 다시 매김(부모 아래·최상위),
 * 하위 트리가 따라옴, 같은 자리는 아무것도 안 함, 거부(깊이·순환·자기 자신·{@code afterTaskId}·다른 프로젝트·낡은 version)는 변화 없음,
 * 자손 1,999 는 다른 뿌리로 들어갈 때만, 새 조상–하위 트리 의존성, 보관·생성과의 경쟁 50회, 쓰기 응답의 사슬만 읽는 문장(WBS-04 리뷰 R2),
 * 두 실패가 함께일 때의 트리 규칙 순서(WBS-05 리뷰 R2). 보관 연쇄 ∥ 일정 변경 ∥ 마일스톤 연결과의 경쟁은
 * {@code TaskLockOrderIntegrationTest}(AC-381(b)).
 */
class TaskMoveIntegrationTest extends IntegrationTest {

    private static final long STEP = 65_536L;
    private static final int RACE_ROUNDS = 50;
    /** 쓰기 응답의 조상 문장({@code JdbcTaskQueryRepository.findAncestors}) — 사슬 한 단계에 한 문장. */
    private static final String ANCESTOR_STATEMENT = "SELECT id, parent_task_id, title, status_category, archived_at FROM tasks";
    /** 프로젝트 전체를 훑는 {@code tasks} 문장(골격 — D-130 — 이나 프로젝트 범위만 거는 문장). */
    private static final Pattern PROJECT_SCAN = Pattern.compile(
            "(?i).*\\bFROM tasks\\b( FORCE INDEX \\([^)]*\\))? WHERE project_id = \\?( AND archived_at IS NULL)?( ORDER BY [^?]*)?$");
    private static final String SKELETON_INDEX = "ix_tasks__project_id_archived_at_parent_task_id_wbs_position";

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private TestApi api;
    private ExecutorService pool;

    @BeforeEach
    void setUp() {
        api = new TestApi(mockMvc);
        pool = Executors.newFixedThreadPool(3);
    }

    @AfterEach
    void stopPool() {
        pool.shutdownNow();
    }

    /**
     * AC-380(c): 다른 부모 아래 {@code afterTaskId} 뒤로(들여쓰기) · null = 맨 앞 · 같은 부모 안 순서만 · 마지막 뒤 · 최상위로(내어쓰기).
     * 옮긴 Task 는 {@code afterTaskId} 바로 뒤이고 version+1, 부모가 바뀐 이동만 활동 {@code PARENT_TASK}. 하위 트리가 따라오고 자손 행은
     * 그대로(version·부모).
     */
    @Test
    @Tag("AC-380")
    void movesPlaceTheTaskRightAfterAfterTaskIdAndTheSubtreeFollows() {
        ProjectWorld world = ProjectWorld.create(api, "mvplace");
        String a = createTask(world.pmember1(), world.p1(), "A");
        String a1 = createSubtask(world.pmember1(), world.p1(), a, "A1");
        String a2 = createSubtask(world.pmember1(), world.p1(), a, "A2");
        String a3 = createSubtask(world.pmember1(), world.p1(), a, "A3");
        String b = createTask(world.pmember1(), world.p1(), "B");
        String b1 = createSubtask(world.pmember1(), world.p1(), b, "B1");
        String c = createTask(world.pmember1(), world.p1(), "C");

        ApiResponse indented = move(world.pmember1(), b, a, a1).expectStatus(200);
        assertThat(indented.jsonMap()).containsEntry("parentTaskId", a).containsEntry("version", 1);
        assertThat(indented.<List<String>>json("$.ancestors[*].id")).containsExactly(a);
        assertThat(indented.<List<String>>json("$.subtasks[*].id")).as("하위 트리가 따라온다").containsExactly(b1);
        assertThat(subtaskTitles(world, a)).containsExactly("A1", "B", "A2", "A3");
        assertThat(activityCount(b, "PARENT_TASK")).isEqualTo(1);
        ApiResponse child = TaskApi.get(world.viewer1(), b1);
        assertThat(child.jsonMap()).as("자손 행은 그대로").containsEntry("parentTaskId", b).containsEntry("version", 0);
        assertThat(child.<List<String>>json("$.ancestors[*].id")).containsExactly(a, b);

        ApiResponse first = move(world.pmember1(), a3, a, null).expectStatus(200);
        assertThat(first.jsonMap()).containsEntry("version", 1);
        assertThat(subtaskTitles(world, a)).as("null = 맨 앞").containsExactly("A3", "A1", "B", "A2");
        assertThat(wbsPosition(a3)).isEqualTo(wbsPosition(a1) - STEP);
        assertThat(activityCount(a3, "PARENT_TASK")).as("순서만 — 활동 없음").isZero();

        move(world.pmember1(), a1, a, a2).expectStatus(200);
        assertThat(subtaskTitles(world, a)).as("마지막 뒤").containsExactly("A3", "B", "A2", "A1");
        assertThat(wbsPosition(a1)).isEqualTo(wbsPosition(a2) + STEP);
        move(world.pmember1(), a1, a, a3).expectStatus(200);
        assertThat(subtaskTitles(world, a)).as("가운데").containsExactly("A3", "A1", "B", "A2");
        assertThat(wbsPosition(a1)).isBetween(wbsPosition(a3) + 1, wbsPosition(b) - 1);
        assertThat(activityCount(a1, "PARENT_TASK")).isZero();
        assertThat(TaskApi.version(world.pmember1(), a1)).isEqualTo(2);

        ApiResponse outdented = move(world.pmember1(), b, null, a).expectStatus(200);
        assertThat(outdented.jsonMap()).containsEntry("parentTaskId", null).containsEntry("version", 2);
        assertThat(outdented.<List<Object>>json("$.ancestors")).isEmpty();
        assertThat(wbsPosition(b)).as("최상위 A 와 C 사이").isBetween(wbsPosition(a) + 1, wbsPosition(c) - 1);
        assertThat(subtaskTitles(world, a)).containsExactly("A3", "A1", "A2");
        assertThat(activityCount(b, "PARENT_TASK")).isEqualTo(2);
        assertThat(TaskApi.get(world.viewer1(), b1).jsonMap()).containsEntry("parentTaskId", b).containsEntry("version", 0);
    }

    /**
     * 같은 자리(D-131 — 보이는 순서): 같은 부모이고 {@code afterTaskId} = 보관되지 않은 바로 앞 형제(맨 앞이면 null)면 200·version·위치·
     * 활동 그대로 — 둘 사이에 보관된 형제가 있어도. 낡은 version + 같은 자리는 409. 보관된 형제는 이웃으로 센다(D-130) — 그 앞에 놓으면 그
     * 형제와의 가운데. 보관된 형제를 {@code afterTaskId} 로 주면 422(위치 {@code afterTaskId}).
     */
    @Test
    @Tag("AC-380")
    void theSamePlaceIsANoOpAndArchivedSiblingsCountAsNeighbours() {
        ProjectWorld world = ProjectWorld.create(api, "mvsame");
        String p = createTask(world.pmember1(), world.p1(), "P");
        String c1 = createSubtask(world.pmember1(), world.p1(), p, "C1");
        String z = createSubtask(world.pmember1(), world.p1(), p, "Z");
        String c2 = createSubtask(world.pmember1(), world.p1(), p, "C2");
        TaskApi.archive(world.pmember1(), z).expectStatus(200);
        long c2Position = wbsPosition(c2);

        ApiResponse same = move(world.pmember1(), c2, p, c1).expectStatus(200);
        assertThat(same.jsonMap()).as("보관된 Z 를 건너 보이는 바로 앞 = C1").containsEntry("version", 0);
        assertThat(wbsPosition(c2)).isEqualTo(c2Position);
        move(world.pmember1(), c1, p, null).expectStatus(200);
        assertThat(TaskApi.version(world.pmember1(), c1)).as("맨 앞 그대로").isZero();
        world.pmember1().browser().post(movePath(c2), body(5, p, c1)).expectProblem(409, "VERSION_CONFLICT");
        assertThat(activityRows(c1) + activityRows(c2)).as("UPDATED 활동 없음").isZero();

        String c3 = createSubtask(world.pmember1(), world.p1(), p, "C3");
        move(world.pmember1(), c3, p, c1).expectStatus(200);
        assertThat(wbsPosition(c3)).as("C1 과 보관된 Z 사이(Z 도 이웃)")
                .isEqualTo(wbsPosition(c1) + (wbsPosition(z) - wbsPosition(c1)) / 2);
        ApiResponse archivedAfter = world.pmember1().browser().post(movePath(c3), body(1, p, z))
                .expectProblem(422, "INVALID_PARENT_TASK");
        assertThat(archivedAfter.<List<String>>json("$.fieldErrors[*].field")).containsExactly("afterTaskId");
    }

    /**
     * D-130 다시 매기기: 같은 값 두 형제 사이에 놓으면 그 형제 묶음 <b>전체</b>(보관 포함, 옮기는 Task 빼고)를 (wbs_position, id) 순서
     * 그대로 65,536 × 순위로 다시 매긴 뒤 가운데 — 다른 형제의 version·활동은 그대로. 부모 아래와 최상위 모두.
     */
    @Test
    @Tag("AC-380")
    void placingBetweenTwoEqualPositionsRenumbersTheWholeGroup() {
        ProjectWorld world = ProjectWorld.create(api, "mvrenum");
        String p = createTask(world.pmember1(), world.p1(), "P");
        String c1 = createSubtask(world.pmember1(), world.p1(), p, "C1");
        String c2 = createSubtask(world.pmember1(), world.p1(), p, "C2");
        String c3 = createSubtask(world.pmember1(), world.p1(), p, "C3");
        String c4 = createSubtask(world.pmember1(), world.p1(), p, "C4");
        TaskApi.archive(world.pmember1(), c1).expectStatus(200);
        jdbc.sql("UPDATE tasks SET wbs_position = 7 WHERE id IN (:ids)")
                .param("ids", List.of(UUID.fromString(c2), UUID.fromString(c3))).update();
        String low = TaskTreeFixture.idBefore(jdbc, c2, c3) ? c2 : c3;
        String high = low.equals(c2) ? c3 : c2;

        move(world.pmember1(), c4, p, low).expectStatus(200);
        assertThat(List.of(wbsPosition(low), wbsPosition(high), wbsPosition(c1)))
                .as("묶음 전체 다시 매김 — (7, low) < (7, high) < (C1 원래 값)")
                .containsExactly(STEP, 2 * STEP, 3 * STEP);
        assertThat(wbsPosition(c4)).isEqualTo(STEP + STEP / 2);
        assertThat(versions(low, high)).as("다른 형제의 version 그대로").containsOnly(0L);
        assertThat(TaskApi.version(world.pmember1(), c1)).isEqualTo(1);
        assertThat(TaskApi.version(world.pmember1(), c4)).isEqualTo(1);

        String project = createProject(world.manager1(), world.w1(), "최상위 다시 매기기 " + UUID.randomUUID());
        String t1 = createTask(world.manager1(), project, "T1");
        String t2 = createTask(world.manager1(), project, "T2");
        String t3 = createTask(world.manager1(), project, "T3");
        jdbc.sql("UPDATE tasks SET wbs_position = -3 WHERE id IN (:ids)")
                .param("ids", List.of(UUID.fromString(t1), UUID.fromString(t2))).update();
        String first = TaskTreeFixture.idBefore(jdbc, t1, t2) ? t1 : t2;
        move(world.manager1(), t3, null, first).expectStatus(200);
        assertThat(wbsPosition(first)).isEqualTo(STEP);
        assertThat(wbsPosition(t3)).isEqualTo(STEP + STEP / 2);
        assertThat(wbsPosition(first.equals(t1) ? t2 : t1)).isEqualTo(2 * STEP);
    }

    /**
     * AC-380(b): 높이 2 하위 트리를 깊이 3 Task 아래로 · 자기 자손 아래로 · 자기 자신 아래로 · {@code afterTaskId} = {@code taskId} · 다른
     * 부모의 자식인 {@code afterTaskId} · 다른 프로젝트 {@code afterTaskId}(무작위 UUID 와 같은 본문) · 낡은 version + 다른 프로젝트 부모
     * (409 가 아니라 422) · 낡은 version + 자기 자신 부모(409 — 자기 자신은 트리 규칙의 순환 판정이라 409 뒤, WBS-04 리뷰 R4) · 보관된
     * 대상 부모 409 · 빠진 속성 400(그 속성 위치에 {@code REQUIRED} — 계약 {@code MoveTaskRequest}). 모두 변화 없음.
     */
    @Test
    @Tag("AC-380")
    void rejectedMovesChangeNothing() {
        ProjectWorld world = ProjectWorld.create(api, "mvreject");
        String r = createTask(world.pmember1(), world.p1(), "R");
        String d1 = createSubtask(world.pmember1(), world.p1(), r, "D1");
        String d2 = createSubtask(world.pmember1(), world.p1(), d1, "D2");
        String d3 = createSubtask(world.pmember1(), world.p1(), d2, "D3");
        String h = createTask(world.pmember1(), world.p1(), "H");
        String h1 = createSubtask(world.pmember1(), world.p1(), h, "H1");
        createSubtask(world.pmember1(), world.p1(), h1, "H2");
        String other = createTask(world.pmember1(), world.p1(), "Other");
        String archivedParent = createTask(world.pmember1(), world.p1(), "보관된 부모");
        TaskApi.archive(world.pmember1(), archivedParent).expectStatus(200);
        String foreign = createTask(world.manager1(), createProject(world.manager1(), world.w1(), "남의 P2"), "F");
        String random = UUID.randomUUID().toString();
        long hPosition = wbsPosition(h);

        expectInvalid(world, h, body(0, d3, null), null, "깊이 3 아래 높이 2 — 깊이 6");
        expectInvalid(world, h, body(0, h1, null), null, "자기 자손 아래");
        expectInvalid(world, h, body(0, h, null), null, "자기 자신 아래");
        expectInvalid(world, h, body(0, null, h), "afterTaskId", "afterTaskId = taskId");
        expectInvalid(world, h, body(0, null, d1), "afterTaskId", "다른 부모의 자식");
        ApiResponse foreignAfter = expectInvalid(world, h, body(0, null, foreign), "afterTaskId", "다른 프로젝트 afterTaskId");
        ApiResponse randomAfter = expectInvalid(world, h, body(0, null, random), "afterTaskId", "없는 afterTaskId");
        assertThat(foreignAfter.problemWithoutTraceAndInstance()).isEqualTo(randomAfter.problemWithoutTraceAndInstance());
        ApiResponse foreignParent = expectInvalid(world, h, body(9, foreign, null), null, "낡은 version + 다른 프로젝트 부모");
        ApiResponse randomParent = expectInvalid(world, h, body(9, random, null), null, "낡은 version + 없는 부모");
        assertThat(foreignParent.problemWithoutTraceAndInstance()).isEqualTo(randomParent.problemWithoutTraceAndInstance());
        world.pmember1().browser().post(movePath(h), body(9, other, null)).expectProblem(409, "VERSION_CONFLICT");
        world.pmember1().browser().post(movePath(h), body(9, h, null)).expectProblem(409, "VERSION_CONFLICT");
        world.pmember1().browser().post(movePath(h), body(0, archivedParent, null)).expectProblem(409, "PARENT_ARCHIVED");
        world.pmember1().browser().post(movePath(archivedParent), body(1, null, null)).expectProblem(409, "TASK_ARCHIVED");
        expectRequired(world.pmember1().browser().post(movePath(h), Map.of("version", 0, "afterTaskId", other)),
                "parentTaskId");
        expectRequired(world.pmember1().browser().post(movePath(h), Map.of("version", 0, "parentTaskId", other)),
                "afterTaskId");
        expectRequired(world.pmember1().browser().post(movePath(h), Map.of("version", 0)), "parentTaskId", "afterTaskId");

        assertThat(TaskApi.get(world.pmember1(), h).jsonMap()).containsEntry("parentTaskId", null)
                .containsEntry("version", 0);
        assertThat(wbsPosition(h)).isEqualTo(hPosition);
        assertThat(activityRows(h)).isZero();
    }

    /**
     * 트리 규칙 안의 순서 — 두 실패가 함께일 때(D-131, WBS-05 cycle 1 리뷰 R2): 모양(자기 자신·순환·깊이 — 위치 없음) → {@code afterTaskId}
     * (위치 {@code afterTaskId}) → 보관된 대상 부모 409 → 자식 200 422 {@code LIMIT_EXCEEDED}. (a) 보관된 대상 부모 + 잘못된
     * {@code afterTaskId}(그 부모의 보관된 자식·다른 부모의 자식) → 422@{@code afterTaskId}, 409 {@code PARENT_ARCHIVED} 가 아니다. (b) 자식
     * 200 인 대상 부모 + 다른 부모의 자식인 {@code afterTaskId} → 422@{@code afterTaskId}, {@code LIMIT_EXCEEDED} 가 아니다. (c) 깊이·순환·
     * 자기 자신 + 잘못된 {@code afterTaskId} → 422 위치 없음. 대조: 같은 대상 부모에 {@code afterTaskId} 가 null 이거나 맞으면 409·422
     * {@code LIMIT_EXCEEDED}. 모두 변화 없음.
     */
    @Test
    @Tag("AC-380")
    void treeRulesReportTheShapeThenTheAfterTaskThenTheRoomWhenTwoFailAtOnce() {
        ProjectWorld world = ProjectWorld.create(api, "mvorder");
        String r = createTask(world.pmember1(), world.p1(), "R");
        String d1 = createSubtask(world.pmember1(), world.p1(), r, "D1");
        String d2 = createSubtask(world.pmember1(), world.p1(), d1, "D2");
        String d3 = createSubtask(world.pmember1(), world.p1(), d2, "D3");
        String h = createTask(world.pmember1(), world.p1(), "H");
        String h1 = createSubtask(world.pmember1(), world.p1(), h, "H1");
        createSubtask(world.pmember1(), world.p1(), h1, "H2");
        String archivedParent = createTask(world.pmember1(), world.p1(), "보관된 부모");
        String archivedChild = createSubtask(world.pmember1(), world.p1(), archivedParent, "함께 보관된 자식");
        TaskApi.archive(world.pmember1(), archivedParent).expectStatus(200);
        String fullRoot = createTask(world.pmember1(), world.p1(), "자식 200 의 뿌리");
        String full = TaskTreeFixture.insertActiveDescendants(jdbc, fullRoot, 200).getFirst(); // 깊이 1, 자식 199
        String lastChild = createSubtask(world.pmember1(), world.p1(), full, "200번째 자식");
        assertThat(jdbc.sql("SELECT COUNT(*) FROM tasks WHERE parent_task_id = :p").param("p", UUID.fromString(full))
                .query(Long.class).single()).as("전제: 대상 부모의 자식 200").isEqualTo(200);
        long hPosition = wbsPosition(h);

        // 대조 — afterTaskId 가 null 이거나 맞으면 자리 규칙이 답한다
        world.pmember1().browser().post(movePath(h), body(0, archivedParent, null)).expectProblem(409, "PARENT_ARCHIVED");
        world.pmember1().browser().post(movePath(h), body(0, full, null)).expectProblem(422, "LIMIT_EXCEEDED");
        world.pmember1().browser().post(movePath(h), body(0, full, lastChild)).expectProblem(422, "LIMIT_EXCEEDED");

        expectInvalid(world, h, body(0, archivedParent, archivedChild), "afterTaskId", "(a) 보관된 대상 부모 + 그 보관된 자식");
        expectInvalid(world, h, body(0, archivedParent, d1), "afterTaskId", "(a) 보관된 대상 부모 + 다른 부모의 자식");
        expectInvalid(world, h, body(0, full, d1), "afterTaskId", "(b) 자식 200 + 다른 부모의 자식");
        expectInvalid(world, h, body(0, d3, d1), null, "(c) 깊이 6 + 다른 부모의 자식");
        expectInvalid(world, h, body(0, h1, d1), null, "(c) 순환 + 다른 부모의 자식");
        expectInvalid(world, h, body(0, h, h), null, "(c) 자기 자신 + afterTaskId = taskId");

        assertThat(TaskApi.get(world.pmember1(), h).jsonMap()).containsEntry("parentTaskId", null)
                .containsEntry("version", 0);
        assertThat(wbsPosition(h)).isEqualTo(hPosition);
        assertThat(activityRows(h)).isZero();
        assertThat(TaskApi.get(world.pmember1(), full).<Integer>json("$.subtaskCount")).isEqualTo(200);
    }

    /**
     * AC-380(b)(c) — 자손 1,999 는 하위 트리가 <b>다른 뿌리</b>의 트리로 들어갈 때만(D-128): 보관되지 않은 자손이 1,999 인 뿌리 R 의 자손
     * S(와 자식)를 R 안의 다른 부모 아래로 {@code moveTask} → 200, R 은 1,999 그대로. 같은 S 를 자손 1,999 인 다른 뿌리 R2 의 부모(자식
     * &lt; 200, 깊이가 맞음 — WBS-01 L1) 아래로 → 422 {@code LIMIT_EXCEEDED}.
     */
    @Test
    @Tag("AC-380")
    void theDescendantLimitAppliesOnlyWhenTheSubtreeEntersAnotherRoot() {
        ProjectWorld world = ProjectWorld.create(api, "mvlimit");
        String r = createTask(world.pmember1(), world.p1(), "R");
        String s = createSubtask(world.pmember1(), world.p1(), r, "S");
        createSubtask(world.pmember1(), world.p1(), s, "S1");
        List<String> rParents = TaskTreeFixture.insertActiveDescendants(jdbc, r, 1_999 - 2);
        String r2 = createTask(world.pmember1(), world.p1(), "R2");
        List<String> r2Parents = TaskTreeFixture.insertActiveDescendants(jdbc, r2, 1_999);
        assertThat(activeDescendants(r)).isEqualTo(1_999);

        move(world.pmember1(), s, rParents.getFirst(), null).expectStatus(200);
        assertThat(activeDescendants(r)).as("같은 뿌리 안 — 그대로").isEqualTo(1_999);
        assertThat(TaskApi.get(world.pmember1(), s).<List<String>>json("$.ancestors[*].id"))
                .containsExactly(r, rParents.getFirst());

        world.pmember1().browser().post(movePath(s), body(1, r2Parents.getLast(), null))
                .expectProblem(422, "LIMIT_EXCEEDED");
        assertThat(TaskApi.get(world.pmember1(), s).jsonMap()).containsEntry("parentTaskId", rParents.getFirst())
                .containsEntry("version", 1);
        assertThat(activeDescendants(r2)).isEqualTo(1_999);
    }

    /**
     * 의존성 규칙(D-131): 새로 조상이 되는 Task 와 옮기는 하위 트리(깊은 자손 포함) 사이의 간선은 422 {@code INVALID_PARENT_TASK} — 하위
     * 트리 안의 간선과 그대로 남는 조상과의 간선은 막지 않는다.
     */
    @Test
    void aDependencyBetweenANewAncestorAndTheMovedSubtreeIsRejected() {
        ProjectWorld world = ProjectWorld.create(api, "mvdep");
        String a = createTask(world.pmember1(), world.p1(), "A");
        String b = createTask(world.pmember1(), world.p1(), "B");
        String b1 = createSubtask(world.pmember1(), world.p1(), b, "B1");
        String b2 = createSubtask(world.pmember1(), world.p1(), b1, "B2");
        String b3 = createSubtask(world.pmember1(), world.p1(), b, "B3");
        String c = createTask(world.pmember1(), world.p1(), "C");
        TaskApi.addDependency(world.pmember1(), b2, a).expectStatus(201); // A → B2(깊은 자손)
        TaskApi.addDependency(world.pmember1(), b3, b1).expectStatus(201); // 하위 트리 안의 간선(형제)

        world.pmember1().browser().post(movePath(b), body(0, a, null)).expectProblem(422, "INVALID_PARENT_TASK");
        assertThat(TaskApi.get(world.pmember1(), b).jsonMap()).containsEntry("parentTaskId", null).containsEntry("version", 0);
        move(world.pmember1(), b, c, null).expectStatus(200); // 새 조상 C 와는 간선이 없다 — 안의 간선은 막지 않는다
        assertThat(TaskApi.get(world.pmember1(), b).jsonMap()).containsEntry("parentTaskId", c);
        world.pmember1().browser().post(movePath(c), body(0, a, null)).expectProblem(422, "INVALID_PARENT_TASK");
        TaskApi.addDependency(world.pmember1(), c, a).expectStatus(201); // 이제 C(조상)와 A 사이 — A 를 C 아래로는?
        world.pmember1().browser().post(movePath(a), body(0, c, null)).expectProblem(422, "INVALID_PARENT_TASK");
    }

    /**
     * AC-381(b) {@code moveTask} 경로: 매회 새 P → c, Q. "c 를 Q 아래로" ∥ "Q 보관" ∥ "Q 아래 자식 생성" 50회 — 500·1213 없음, 보관은 늘
     * 200, 이동·생성은 보관보다 먼저면 200·201, 뒤면 409 {@code PARENT_ARCHIVED}. 끝에 보관된 Q 아래 보관되지 않은 자식이 없다.
     */
    @Test
    @Tag("AC-381")
    void moveArchiveAndCreateUnderTheSameParentNeverLeaveAnActiveChildUnderAnArchivedParent() throws Exception {
        ProjectWorld world = ProjectWorld.create(api, "mvrace");
        Map<String, Integer> outcomes = new TreeMap<>();
        for (int round = 0; round < RACE_ROUNDS; round++) {
            String p = createTask(world.pmember1(), world.p1(), "P " + round);
            String c = createSubtask(world.pmember1(), world.p1(), p, "c " + round);
            String q = createTask(world.pmember1(), world.p1(), "Q " + round);
            List<ApiResponse> responses = race(round,
                    () -> world.pmember1().browser().post(movePath(c), body(0, q, null)),
                    () -> world.manager1().browser().post(taskPath(q) + "/archive", Map.of("version", 0)),
                    () -> world.owner1().browser().post(tasksPath(world.p1()), Map.of("title", "새 " + c,
                            "parentTaskId", q)));
            SoftAssertions softly = new SoftAssertions();
            softly.assertThat(responses).extracting(ApiResponse::status).as("라운드 %d — 500·1213 없음", round)
                    .allMatch(status -> status < 500);
            softly.assertThat(responses.get(0).status()).as("이동 %s", responses.get(0).body()).isIn(200, 409);
            softly.assertThat(responses.get(1).status()).as("보관 %s", responses.get(1).body()).isEqualTo(200);
            softly.assertThat(responses.get(2).status()).as("생성 %s", responses.get(2).body()).isIn(201, 409);
            for (ApiResponse response : List.of(responses.get(0), responses.get(2))) {
                if (response.status() == 409) {
                    softly.assertThat(response.code()).isEqualTo("PARENT_ARCHIVED");
                }
            }
            softly.assertAll();
            assertThat(jdbc.sql("SELECT COUNT(*) FROM tasks WHERE parent_task_id = :q AND archived_at IS NULL")
                    .param("q", UUID.fromString(q)).query(Long.class).single())
                    .as("라운드 %d — 보관된 Q 아래 보관되지 않은 자식 없음", round).isZero();
            outcomes.merge("이동 " + responses.get(0).status() + " · 생성 " + responses.get(2).status(), 1, Integer::sum);
        }
        System.out.println("moveTask ∥ 보관 ∥ 생성 결과(" + RACE_ROUNDS + "회): " + outcomes);
    }

    /**
     * WBS-04 리뷰 R2 — 쓰기 응답은 사슬만 읽는다(D-131, AC-388 앞당김): 깊이 3 Task 의 {@code getTask}·그 Task 를 만드는
     * {@code createTask}·깊이 3 으로 옮기는 {@code moveTask} 응답은 조상 문장이 정확히 3 개이고, 두 쓰기 응답은 프로젝트 범위를 훑는
     * {@code tasks} 문장이 없다(골격 인덱스도 없음 — WBS-07 부터 형제 순번 한 문장). 읽기인 {@code getTask} 는 WBS-07 부터 골격 정확히 하나.
     */
    @Test
    @Tag("AC-388")
    void writeResponsesReadOnlyTheParentChain() throws Exception {
        ProjectWorld world = ProjectWorld.create(api, "mvchain");
        String r = createTask(world.pmember1(), world.p1(), "R");
        String d1 = createSubtask(world.pmember1(), world.p1(), r, "D1");
        String d2 = createSubtask(world.pmember1(), world.p1(), d1, "D2");
        String loose = createTask(world.pmember1(), world.p1(), "옮길 Task");

        Measured<ApiResponse> created = SqlStatementCounter.measure(() -> world.pmember1().browser()
                .post(tasksPath(world.p1()), Map.of("title", "깊이 3", "parentTaskId", d2)));
        assertThat(created.result().status()).isEqualTo(201);
        String depth3 = created.result().json("$.id");
        Measured<ApiResponse> read = SqlStatementCounter.measure(() -> world.viewer1().browser().get(taskPath(depth3)));
        Measured<ApiResponse> moved = SqlStatementCounter.measure(() -> world.pmember1().browser()
                .post(movePath(loose), body(0, d2, depth3)));
        assertThat(moved.result().status()).as(moved.result().body()).isEqualTo(200);

        // WBS-07: 쓰기 응답(createTask·moveTask)은 depth·wbsCode·progress 를 사슬 문장으로 채워도 골격·프로젝트 범위 훑기가 없다(D-131).
        // 문장 수: 예전 자식 수 집계(activeSubtaskCounts — 응답마다 1)가 빠지고 형제 순번 한 문장(siblingRanks — 1)이 들어와 잎의 쓰기
        // 응답은 같은 수다(하위 트리 단계 문장은 첫 단계가 이미 읽은 subtasks 를 쓰므로 잎이면 0, 요약이면 첫 단계 아래 단계마다 1). 조상
        // 문장은 그대로 3. getTask 는 읽기라 골격 한 문장으로 채운다(D-130 — 예전 집계 1 → 골격 1, 수는 같다; WBS-07 이 이 고정을 "getTask 도
        // 골격 없음"에서 "골격 정확히 하나, 조상은 그대로 사슬 3"으로 바꿨다). 세 프로젝트 크기(20·100·2,000)에서 문장 수가 같은지는
        // ListSqlStatementCountIntegrationTest(AC-388 — changeTaskSchedule·moveTask 쓰기 응답 포함)가 본다.
        SoftAssertions softly = new SoftAssertions();
        for (Map.Entry<String, Measured<ApiResponse>> entry : Map.of("createTask", created, "getTask", read,
                "moveTask", moved).entrySet()) {
            List<String> statements = entry.getValue().statements();
            softly.assertThat(statements.stream().filter(sql -> sql.startsWith(ANCESTOR_STATEMENT)))
                    .as("%s — 조상 문장 3개: %s", entry.getKey(), statements).hasSize(3);
            List<String> projectScans = statements.stream()
                    .filter(sql -> PROJECT_SCAN.matcher(sql).matches() || sql.contains(SKELETON_INDEX)).toList();
            if (entry.getKey().equals("getTask")) {
                softly.assertThat(projectScans).as("getTask — 골격 문장 정확히 하나(D-130)").hasSize(1)
                        .allSatisfy(sql -> assertThat(sql).contains(SKELETON_INDEX));
            } else {
                softly.assertThat(projectScans).as("%s — 프로젝트 범위 훑기·골격 없음(D-131)", entry.getKey()).isEmpty();
                softly.assertThat(statements.stream().filter(sql -> sql.contains("STRAIGHT_JOIN tasks s")))
                        .as("%s — 형제 순번(wbsCode) 한 문장(D-131): %s", entry.getKey(), statements).hasSize(1);
            }
            softly.assertThat(statements).as("%s — 예전 자식 수 집계(activeSubtaskCounts)는 없다", entry.getKey())
                    .noneMatch(sql -> sql.startsWith("SELECT parent_task_id, COUNT(*) AS subtask_count"));
            softly.assertThat(entry.getValue().result().<List<String>>json("$.ancestors[*].id"))
                    .as(entry.getKey()).containsExactly(r, d1, d2);
            softly.assertThat(entry.getValue().result().<Integer>json("$.depth")).as(entry.getKey()).isEqualTo(3);
        }
        softly.assertThat(created.result().<String>json("$.wbsCode")).as("쓰기 응답의 코드 = 읽기의 코드")
                .isEqualTo(read.result().<String>json("$.wbsCode")).matches("\\d+\\.1\\.1\\.1");
        softly.assertThat(moved.result().<String>json("$.wbsCode")).as("깊이 3 Task 뒤 — 형제 둘째")
                .matches("\\d+\\.1\\.1\\.2");
        softly.assertAll();
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────

    static String movePath(String taskId) {
        return taskPath(taskId) + "/move";
    }

    static Map<String, Object> body(long version, String parentTaskId, String afterTaskId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("version", version);
        body.put("parentTaskId", parentTaskId);
        body.put("afterTaskId", afterTaskId);
        return body;
    }

    /** 최신 version 으로 옮긴다(응답은 단언하지 않는다). */
    private static ApiResponse move(RegisteredUser actor, String taskId, String parentTaskId, String afterTaskId) {
        return actor.browser().post(movePath(taskId), body(TaskApi.version(actor, taskId), parentTaskId, afterTaskId));
    }

    private ApiResponse expectInvalid(ProjectWorld world, String taskId, Map<String, Object> body, String field,
            String label) {
        ApiResponse response = world.pmember1().browser().post(movePath(taskId), body);
        assertThat(response.status()).as("%s — %s", label, response.body()).isEqualTo(422);
        assertThat(response.code()).as(label).isEqualTo("INVALID_PARENT_TASK");
        List<String> fields = response.body().contains("fieldErrors") ? response.json("$.fieldErrors[*].field") : List.of();
        assertThat(fields).as("%s — 위치", label).isEqualTo(field == null ? List.of() : List.of(field));
        return response;
    }

    /** 400 {@code VALIDATION_FAILED} 이고 {@code fieldErrors} 가 정확히 {@code fields} 각각의 {@code REQUIRED} 다(WBS-05 리뷰 R4). */
    private static void expectRequired(ApiResponse response, String... fields) {
        response.expectProblem(400, "VALIDATION_FAILED");
        List<Map<String, Object>> errors = response.json("$.fieldErrors");
        assertThat(errors).as("fieldErrors — 본문: %s", response.body())
                .extracting(error -> error.get("field") + " " + error.get("code"))
                .containsExactlyInAnyOrder(java.util.Arrays.stream(fields).map(field -> field + " REQUIRED")
                        .toArray(String[]::new));
    }

    private List<String> subtaskTitles(ProjectWorld world, String parentId) {
        return TaskApi.get(world.viewer1(), parentId).<List<String>>json("$.subtasks[*].title").stream()
                .filter(title -> !title.startsWith("픽스처")).toList();
    }

    private long wbsPosition(String taskId) {
        return jdbc.sql("SELECT wbs_position FROM tasks WHERE id = :t").param("t", UUID.fromString(taskId))
                .query(Long.class).single();
    }

    private List<Long> versions(String... taskIds) {
        return jdbc.sql("SELECT version FROM tasks WHERE id IN (:ids)")
                .param("ids", java.util.Arrays.stream(taskIds).map(UUID::fromString).toList()).query(Long.class).list();
    }

    private long activityCount(String taskId, String field) {
        return jdbc.sql("SELECT COUNT(*) FROM task_activities WHERE task_id = :t AND type = 'UPDATED' AND field = :f")
                .param("t", UUID.fromString(taskId)).param("f", field).query(Long.class).single();
    }

    private long activityRows(String taskId) {
        return jdbc.sql("SELECT COUNT(*) FROM task_activities WHERE task_id = :t AND type = 'UPDATED'")
                .param("t", UUID.fromString(taskId)).query(Long.class).single();
    }

    /** 뿌리의 보관되지 않은 자손 수 — 단계별로 센다(깊이 ≤ 4). */
    private long activeDescendants(String rootId) {
        long count = 0;
        List<UUID> level = List.of(UUID.fromString(rootId));
        for (int depth = 0; depth < 5 && !level.isEmpty(); depth++) {
            level = jdbc.sql("SELECT id FROM tasks WHERE parent_task_id IN (:ids) AND archived_at IS NULL")
                    .param("ids", level).query(UUID.class).list();
            count += level.size();
        }
        return count;
    }

    @SafeVarargs
    private List<ApiResponse> race(int round, Callable<ApiResponse>... requests) throws Exception {
        CyclicBarrier barrier = new CyclicBarrier(requests.length);
        List<Future<ApiResponse>> futures = new ArrayList<>();
        for (int i = 0; i < requests.length; i++) {
            Callable<ApiResponse> request = requests[i];
            long stagger = (long) ((i + round) % requests.length) * 3;
            futures.add(pool.submit(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                Thread.sleep(stagger);
                return request.call();
            }));
        }
        List<ApiResponse> responses = new ArrayList<>();
        for (Future<ApiResponse> future : futures) {
            responses.add(future.get(90, TimeUnit.SECONDS));
        }
        return responses;
    }
}
