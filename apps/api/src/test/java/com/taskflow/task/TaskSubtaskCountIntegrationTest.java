package com.taskflow.task;

import static com.taskflow.support.api.TaskApi.boardPath;
import static com.taskflow.support.api.TaskApi.createSubtask;
import static com.taskflow.support.api.TaskApi.createTask;
import static com.taskflow.support.api.TaskApi.taskPath;
import static com.taskflow.support.api.TaskApi.tasksPath;
import static com.taskflow.support.api.TaskApi.timelinePath;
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
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

/**
 * {@code TaskSummary.subtaskCount} — 보관되지 않은 자식 수(어느 깊이의 Task 든 — WBS-04, D-131)가 모든 Task 투영(리스트·보관 리스트·
 * 보드·타임라인·상세·상세의 하위 목록·쓰기 응답)에서 같다(D-069 P5-S-05). 수는 요약 행마다 도는 상관 서브쿼리가 아니라 응답의 Task 묶음에
 * 대한 집계 <b>한 문장</b>으로 센다: 고치기 전 서브쿼리는 하위 Task 인덱스 통계가 뭉개진 테이블(부모 없는 Task 다수)에서 행마다 tasks 를 전부
 * 훑어 활성 2만 Task 의 보드·타임라인·리스트가 수십 초였다(security-review.md P5-3, 측정은 P5-T07 성능 시나리오). 여기서는 값과 문장의
 * 모양을 고정한다 — 응답마다 집계 문장이 정확히 하나, 하위 Task 인덱스를 {@code FORCE INDEX} 로 고정(통계와 무관한 계획). 깊이 1 규칙(D-017)이
 * 걷혀(D-128) 하위 Task 의 상세도 자기와 자식의 수를 같은 한 문장으로 묻는다.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TaskSubtaskCountIntegrationTest extends IntegrationTest {

    private static final String AGGREGATE = "SELECT parent_task_id, COUNT(*) AS subtask_count FROM tasks";
    /** 골격 문장(D-130 — {@code JdbcTaskQueryRepository.SKELETON_SQL}). */
    private static final String SKELETON = "SELECT id, parent_task_id, wbs_position, status_category FROM tasks";
    private static final String SKELETON_INDEX = "FORCE INDEX (ix_tasks__project_id_archived_at_parent_task_id_wbs_position)";

    @Autowired
    MockMvc mockMvc;

    private ProjectWorld world;
    private RegisteredUser actor;
    /** Task → 기대하는 subtaskCount. */
    private final Map<String, Integer> expected = new LinkedHashMap<>();
    /** 보관된 Task(보드·타임라인에서 빠진다). */
    private final Set<String> archived = new HashSet<>();
    private String withThree;
    private String archivedParent;
    private String firstSubtask;
    /** 자식이 있는 하위 Task(깊이 1 — D-1, 자식 D-1-a). */
    private String subtaskWithChild;

    /**
     * 부모 A(하위 3 — 하나는 따로 보관 → 2), 부모 B(하위 1 — B 를 보관해 하위도 함께 보관 → 보관 리스트에서 0), 부모 D(하위 2, 하나는 다른
     * 상태 열), 하위 없는 C(0). 하위 Task 는 D-1(자식 D-1-a — 다단계, WBS-04) 말고는 모두 0.
     */
    @BeforeAll
    void seed() {
        world = ProjectWorld.create(new TestApi(mockMvc), "subcount");
        actor = world.pmember1();
        withThree = createTask(actor, world.p1(), "부모 A");
        firstSubtask = createSubtask(actor, world.p1(), withThree, "A-1");
        String second = createSubtask(actor, world.p1(), withThree, "A-2");
        String archivedSubtask = createSubtask(actor, world.p1(), withThree, "A-3 보관");
        TaskApi.archive(actor, archivedSubtask).expectStatus(200);
        archivedParent = createTask(actor, world.p1(), "부모 B");
        String archivedViaParent = createSubtask(actor, world.p1(), archivedParent, "B-1");
        TaskApi.archive(actor, archivedParent).expectStatus(200);
        String none = createTask(actor, world.p1(), "하위 없는 C");
        String withTwo = createTask(actor, world.p1(), "부모 D");
        String d1 = createSubtask(actor, world.p1(), withTwo, "D-1");
        String d2 = createSubtask(actor, world.p1(), withTwo, "D-2");
        subtaskWithChild = d1;
        String d1a = createSubtask(actor, world.p1(), d1, "D-1-a");
        TaskApi.changeStatus(actor, d2, WorkflowApi.statusId(world.manager1(), world.p1(), "In Progress"))
                .expectStatus(200);

        expected.put(withThree, 2);
        expected.put(firstSubtask, 0);
        expected.put(second, 0);
        expected.put(archivedSubtask, 0);
        expected.put(archivedParent, 0);
        expected.put(archivedViaParent, 0);
        expected.put(none, 0);
        expected.put(withTwo, 2);
        expected.put(d1, 1);
        expected.put(d1a, 0);
        expected.put(d2, 0);
        archived.addAll(List.of(archivedSubtask, archivedParent, archivedViaParent));
    }

    @Test
    void everyProjectionShowsTheSameActiveSubtaskCounts() {
        SoftAssertions softly = new SoftAssertions();
        Map<String, Integer> listed = counts(world.viewer1().browser().get(tasksPath(world.p1()) + "?size=100")
                .expectStatus(200).json("$.items"));
        listed.putAll(counts(world.viewer1().browser().get(tasksPath(world.p1()) + "?archived=true&size=100")
                .expectStatus(200).json("$.items")));
        softly.assertThat(listed).as("리스트(보관 안 됨 + 보관됨)").isEqualTo(expected);
        softly.assertThat(counts(TaskApi.board(world.viewer1(), world.p1()).json("$.columns[*].tasks[*]")))
                .as("보드").isEqualTo(active());
        softly.assertThat(counts(TaskApi.timeline(world.viewer1(), world.p1()).json("$.tasks"))).as("타임라인")
                .isEqualTo(active());

        ApiResponse detail = TaskApi.get(world.viewer1(), withThree);
        softly.assertThat(detail.<Integer>json("$.subtaskCount")).as("상세 — 보관된 하위 제외").isEqualTo(2);
        softly.assertThat(counts(detail.json("$.subtasks"))).as("상세의 하위 목록(보관 포함) — 모두 0")
                .containsOnlyKeys(subtasksOf(detail)).allSatisfy((id, count) -> assertThat(count).isZero());
        softly.assertThat(TaskApi.get(world.viewer1(), firstSubtask).<Integer>json("$.subtaskCount"))
                .as("하위 Task 의 상세").isZero();
        ApiResponse nested = TaskApi.get(world.viewer1(), subtaskWithChild);
        softly.assertThat(nested.<Integer>json("$.subtaskCount")).as("자식이 있는 하위 Task 의 상세(다단계)").isEqualTo(1);
        softly.assertThat(counts(nested.json("$.subtasks"))).as("그 자식 목록").containsOnlyKeys(subtasksOf(nested))
                .allSatisfy((id, count) -> assertThat(count).isZero());
        softly.assertThat(TaskApi.get(world.viewer1(), archivedParent).<Integer>json("$.subtaskCount"))
                .as("보관된 부모 — 함께 보관된 하위는 세지 않는다").isZero();
        softly.assertThat(TaskApi.patch(actor, withThree, Map.of("title", "부모 A 고침")).expectStatus(200)
                .<Integer>json("$.subtaskCount")).as("쓰기 응답(상세)").isEqualTo(2);
        softly.assertAll();
    }

    /**
     * 응답마다 자식 수를 세는 문장은 하나(묶음 크기와 무관 — E-19)이고 인덱스를 고정한다. WBS-07(D-130) 부터 프로젝트 범위 읽기(리스트·보드·
     * 타임라인·상세)는 그 문장이 <b>골격 문장</b>이다(골격 인덱스 고정 — 예전의 부모 인덱스 집계 {@code activeSubtaskCounts} 를 대신한다) —
     * 하위 Task 의 상세도 같다(다단계 트리라 어느 Task 든 자식이 있을 수 있다). 예전 집계 문장은 더 나오지 않는다.
     */
    @Test
    void eachResponseCountsSubtasksWithOnePinnedAggregate() throws Exception {
        SoftAssertions softly = new SoftAssertions();
        for (String path : List.of(tasksPath(world.p1()) + "?size=100", tasksPath(world.p1()) + "?archived=true",
                boardPath(world.p1()), timelinePath(world.p1()), taskPath(withThree), taskPath(firstSubtask),
                taskPath(subtaskWithChild))) {
            Measured<ApiResponse> measured = SqlStatementCounter.measure(() -> world.viewer1().browser().get(path));
            softly.assertThat(measured.result().status()).as(path).isEqualTo(200);
            List<String> skeletons = measured.statements().stream().filter(sql -> sql.startsWith(SKELETON)).toList();
            softly.assertThat(skeletons).as("%s — 골격 문장 하나", path).hasSize(1);
            softly.assertThat(skeletons).as("%s — 골격 인덱스 고정", path).allMatch(sql -> sql.contains(SKELETON_INDEX));
            softly.assertThat(measured.statements()).as("%s — 예전 자식 수 집계 없음", path)
                    .noneMatch(sql -> sql.startsWith(AGGREGATE));
        }
        softly.assertAll();
    }

    private Map<String, Integer> active() {
        Map<String, Integer> active = new LinkedHashMap<>(expected);
        active.keySet().removeAll(archived);
        return active;
    }

    private static List<String> subtasksOf(ApiResponse detail) {
        return detail.json("$.subtasks[*].id");
    }

    private static Map<String, Integer> counts(List<Map<String, Object>> items) {
        Map<String, Integer> counts = new HashMap<>();
        for (Map<String, Object> item : items) {
            counts.put((String) item.get("id"), ((Number) item.get("subtaskCount")).intValue());
        }
        return counts;
    }
}
