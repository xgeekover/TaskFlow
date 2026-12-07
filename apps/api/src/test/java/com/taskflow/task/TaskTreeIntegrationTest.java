package com.taskflow.task;

import static com.taskflow.support.api.TaskApi.createSubtask;
import static com.taskflow.support.api.TaskApi.createTask;
import static com.taskflow.support.api.TaskApi.tasksPath;
import static com.taskflow.support.api.TaskApi.timelinePath;
import static com.taskflow.support.api.TaskApi.treePath;
import static com.taskflow.task.TaskDependencyIntegrationTest.assertField;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.shared.domain.IdGenerator;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.task.domain.TaskTree;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Task 트리 (계약 {@code getTaskTree} — WBS-08, D-130·D-131, AC-386(c)). 필터 없음 = 활성 트리의 전위 앞부분(모두 {@code matched}), 필터
 * 있음 = 맞는 노드 + 그 조상({@code matched=false}) 의 전위, 응답 상한 2,000 은 맥락 행도 센다({@code truncated}). {@code rootTaskId} 는
 * 골격의 하위 트리이고 없는·다른 프로젝트 ID 는 빈 결과(오라클 없음), {@code leafOnly} 는 보관되지 않은 자식이 없는 Task. 같은 필터가
 * 리스트·보드·타임라인에서 같은 의미인 것은 그 테스트들(WBS-08 필터 경우), 권한 셀은 {@code HierarchyAccessMatrixSecurityTest}, 문장 수는
 * {@code ListSqlStatementCountIntegrationTest}.
 */
@Tag("AC-386")
class TaskTreeIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    IdGenerator ids;

    private TestApi api;

    @BeforeEach
    void setUp() {
        api = new TestApi(mockMvc);
    }

    /**
     * 필터 없음: 1(A) → 1.1(A1) → 1.1.1(A1a), 1.2(A2), 2(B) — 보관된 C 는 없다. 노드는 리스트 항목(활성 필드 값 포함) + {@code matched=true},
     * 전위 순서, 깊이·코드·자식 수·진척은 리스트와 같은 값.
     */
    @Test
    void withoutFiltersTheTreeIsTheActiveTreeInPreOrderAndEveryNodeMatches() {
        ProjectWorld world = ProjectWorld.create(api, "trnone");
        RegisteredUser actor = world.pmember1();
        String a = createTask(actor, world.p1(), "A");
        String a1 = createSubtask(actor, world.p1(), a, "A1");
        String a2 = createSubtask(actor, world.p1(), a, "A2");
        String a1a = createSubtask(actor, world.p1(), a1, "A1a");
        String c = createTask(actor, world.p1(), "C 보관");
        String b = createTask(actor, world.p1(), "B");
        TaskApi.archive(actor, c).expectStatus(200);

        ApiResponse tree = TaskApi.tree(world.viewer1(), world.p1());
        assertThat(tree.<String>json("$.projectId")).isEqualTo(world.p1());
        assertThat(tree.<String>json("$.today")).isNotBlank();
        assertThat(tree.<Boolean>json("$.truncated")).isFalse();
        assertThat(tree.<List<String>>json("$.nodes[*].id")).containsExactly(a, a1, a1a, a2, b);
        assertThat(tree.<List<String>>json("$.nodes[*].wbsCode")).containsExactly("1", "1.1", "1.1.1", "1.2", "2");
        assertThat(tree.<List<Integer>>json("$.nodes[*].depth")).containsExactly(0, 1, 2, 1, 0);
        assertThat(tree.<List<Integer>>json("$.nodes[*].subtaskCount")).containsExactly(2, 1, 0, 0, 0);
        assertThat(tree.<List<Boolean>>json("$.nodes[*].matched")).containsOnly(true);
        assertThat(tree.<List<Object>>json("$.nodes[0].customFieldValues")).isEmpty();
        assertThat(tree.<Map<String, Object>>json("$.nodes[0].progress")).isEqualTo(Map.of("done", 0, "total", 2));
        List<Map<String, Object>> list = actor.browser().get(tasksPath(world.p1()) + "?size=100").expectStatus(200)
                .json("$.items");
        for (Map<String, Object> item : list) {
            Map<String, Object> node = tree.<List<Map<String, Object>>>json("$.nodes[?(@.id == '" + item.get("id") + "')]")
                    .getFirst();
            assertThat(node).as("리스트 항목과 같은 값 + matched").containsAllEntriesOf(item)
                    .containsEntry("matched", true);
        }
    }

    /**
     * AC-386(c)·WBS-07 리뷰 R4: 담당자 필터 — 부모 P(미배정)가 빠지고 자식 C(내 담당)가 맞으면 트리는 P(맥락, {@code matched=false}) → C →
     * 그 형제 S(내 담당) 순이고, 맞지 않는 손자 G·다른 뿌리 Q 는 없다. 리스트·타임라인에서도 C 는 자기 깊이·코드를 그대로 갖고 타임라인의
     * 전위 자리(S 앞)를 지킨다.
     */
    @Test
    void anAssigneeFilterReturnsTheMatchesWithTheirAncestorsAsUnmatchedContext() {
        ProjectWorld world = ProjectWorld.create(api, "trassignee");
        RegisteredUser actor = world.pmember1();
        String me = actor.id().toString();
        String q = createTask(actor, world.p1(), "Q 미배정");
        String p = createTask(actor, world.p1(), "P 미배정");
        String c = createTask(actor, world.p1(), "C 내 것", Map.of("parentTaskId", p, "assigneeId", me)).json("$.id");
        String g = createSubtask(actor, world.p1(), c, "G 미배정");
        String s = createTask(actor, world.p1(), "S 내 것", Map.of("parentTaskId", p, "assigneeId", me)).json("$.id");

        ApiResponse tree = actor.browser().get(treePath(world.p1()) + "?assigneeId=" + me).expectStatus(200);
        assertThat(tree.<List<String>>json("$.nodes[*].id")).containsExactly(p, c, s).doesNotContain(q, g);
        assertThat(tree.<List<Boolean>>json("$.nodes[*].matched")).containsExactly(false, true, true);
        assertThat(tree.<List<String>>json("$.nodes[*].wbsCode")).containsExactly("2", "2.1", "2.2");
        assertThat(tree.<List<Integer>>json("$.nodes[*].depth")).containsExactly(0, 1, 1);
        assertThat(tree.<Integer>json("$.nodes[1].subtaskCount")).as("C 의 자식 G 는 필터로 빠져도 센다").isEqualTo(1);
        assertThat(tree.<Boolean>json("$.truncated")).isFalse();

        ApiResponse timeline = actor.browser().get(timelinePath(world.p1()) + "?assigneeId=" + me).expectStatus(200);
        assertThat(timeline.<List<String>>json("$.tasks[*].id")).as("부모가 빠진 자식도 전위 자리").containsExactly(c, s);
        assertThat(timeline.<List<String>>json("$.tasks[*].wbsCode")).containsExactly("2.1", "2.2");
        assertThat(timeline.<List<Integer>>json("$.tasks[*].depth")).containsExactly(1, 1);
        ApiResponse list = actor.browser().get(tasksPath(world.p1()) + "?assigneeId=" + me + "&sort=title,asc")
                .expectStatus(200);
        assertThat(list.<List<String>>json("$.items[*].id")).containsExactly(c, s);
        assertThat(list.<List<String>>json("$.items[*].wbsCode")).containsExactly("2.1", "2.2");
        assertThat(list.<List<Integer>>json("$.items[*].depth")).containsExactly(1, 1);
    }

    /**
     * AC-386(c): {@code rootTaskId} = 그 Task 와 하위 트리(맞는 노드) + 그 조상(맥락). 같은 워크스페이스 다른 프로젝트의 Task·무작위 UUID·
     * 보관된 Task 는 같은 빈 트리(존재 오라클 없음 — 본문이 같다). {@code leafOnly} 와 함께 쓰면 하위 트리의 잎만 맞는다.
     */
    @Test
    void rootTaskIdNarrowsToTheSubtreeAndForeignIdsGiveTheSameEmptyTree() {
        ProjectWorld world = ProjectWorld.create(api, "trroot");
        RegisteredUser actor = world.pmember1();
        String a = createTask(actor, world.p1(), "A");
        String a1 = createSubtask(actor, world.p1(), a, "A1");
        String a1a = createSubtask(actor, world.p1(), a1, "A1a");
        String a1b = createSubtask(actor, world.p1(), a1, "A1b");
        String a2 = createSubtask(actor, world.p1(), a, "A2");
        String archived = createTask(actor, world.p1(), "보관");
        TaskApi.archive(actor, archived).expectStatus(200);
        String other = ProjectWorld.createProject(world.manager1(), world.w1(), "다른 프로젝트 trroot");
        String foreign = createTask(world.manager1(), other, "다른 프로젝트 Task");

        ApiResponse subtree = actor.browser().get(treePath(world.p1()) + "?rootTaskId=" + a1).expectStatus(200);
        assertThat(subtree.<List<String>>json("$.nodes[*].id")).containsExactly(a, a1, a1a, a1b).doesNotContain(a2);
        assertThat(subtree.<List<Boolean>>json("$.nodes[*].matched")).containsExactly(false, true, true, true);
        ApiResponse leaves = actor.browser().get(treePath(world.p1()) + "?rootTaskId=" + a1 + "&leafOnly=true")
                .expectStatus(200);
        assertThat(leaves.<List<String>>json("$.nodes[*].id")).containsExactly(a, a1, a1a, a1b);
        assertThat(leaves.<List<Boolean>>json("$.nodes[*].matched")).containsExactly(false, false, true, true);

        Map<String, Object> random = actor.browser().get(treePath(world.p1()) + "?rootTaskId=" + UUID.randomUUID())
                .expectStatus(200).json("$");
        assertThat(random).containsEntry("nodes", List.of()).containsEntry("truncated", false);
        for (String id : List.of(foreign, archived)) {
            assertThat(actor.browser().get(treePath(world.p1()) + "?rootTaskId=" + id).expectStatus(200)
                    .<Map<String, Object>>json("$")).as("rootTaskId %s — 무작위 UUID 와 같은 빈 트리", id).isEqualTo(random);
        }
    }

    /**
     * {@code leafOnly=true} — 보관되지 않은 자식이 없는 Task 만 맞는다(유일한 자식이 보관된 부모도 잎). 트리는 잎 + 그 조상(맥락).
     * {@code leafOnly=false} 는 조건이 아니다(필터 없음과 같은 트리). 불리언·UUID 쿼리는 엄격(D-069 P5-S-03 — 400 {@code INVALID_FORMAT}).
     */
    @Test
    void leafOnlyKeepsTasksWithoutActiveChildrenAndQueryValuesAreStrict() {
        ProjectWorld world = ProjectWorld.create(api, "trleaf");
        RegisteredUser actor = world.pmember1();
        String a = createTask(actor, world.p1(), "A");
        String a1 = createSubtask(actor, world.p1(), a, "A1");
        String b = createTask(actor, world.p1(), "B");
        String bGone = createSubtask(actor, world.p1(), b, "B 의 보관될 자식");
        TaskApi.archive(actor, bGone).expectStatus(200);

        ApiResponse leaves = actor.browser().get(treePath(world.p1()) + "?leafOnly=true").expectStatus(200);
        assertThat(leaves.<List<String>>json("$.nodes[*].id")).containsExactly(a, a1, b);
        assertThat(leaves.<List<Boolean>>json("$.nodes[*].matched")).containsExactly(false, true, true);
        assertThat(actor.browser().get(treePath(world.p1()) + "?leafOnly=false").expectStatus(200)
                .<List<Boolean>>json("$.nodes[*].matched")).containsExactly(true, true, true);

        String path = treePath(world.p1());
        for (String value : List.of("TRUE", "yes", "1", "")) {
            assertField(actor.browser().get(path + "?leafOnly=" + value), "leafOnly", "INVALID_FORMAT");
        }
        assertField(actor.browser().get(path + "?rootTaskId=nope"), "rootTaskId", "INVALID_FORMAT");
        assertField(actor.browser().get(path + "?rootTaskId="), "rootTaskId", "INVALID_FORMAT");
        assertField(actor.browser().get(path + "?statusCategory=LATER"), "statusCategory", "INVALID_VALUE");
        assertField(actor.browser().get(path + "?dueBefore=2026-13-01"), "dueBefore", "INVALID_FORMAT");
        assertField(actor.browser().get(path + "?q="), "q", "TOO_SHORT");
        for (String other : List.of(tasksPath(world.p1()), TaskApi.boardPath(world.p1()), timelinePath(world.p1()))) {
            assertField(actor.browser().get(other + "?leafOnly=on"), "leafOnly", "INVALID_FORMAT");
            assertField(actor.browser().get(other + "?rootTaskId=x"), "rootTaskId", "INVALID_FORMAT");
        }
    }

    /**
     * AC-386(c): 맞는 노드 1,800(뿌리 360 아래 자식 다섯씩, 내 담당)과 맥락 뿌리 360 이 합쳐 2,160 → 응답은 전위 앞부분 2,000 이고
     * {@code truncated} — 맞는 노드만으로는 상한 아래라 맥락 행도 센다는 것이 보인다. 앞부분은 뿌리 333 개의 묶음 전부(1,998) + 334번째
     * 뿌리와 그 첫 자식. 필터 없는 트리도 2,000 + {@code truncated}. 담당자 필터를 좁혀 맞는 노드 + 맥락이 상한 아래면 잘리지 않는다.
     */
    @Test
    void theCapOf2000CountsContextRowsAndKeepsThePreOrderHead() {
        ProjectWorld world = ProjectWorld.create(api, "trcap");
        RegisteredUser actor = world.pmember1();
        UUID project = world.p1Id();
        UUID todo = jdbc.sql("SELECT id FROM workflow_statuses WHERE project_id = :p AND category = 'NOT_STARTED'"
                        + " AND archived_at IS NULL ORDER BY position LIMIT 1")
                .param("p", project).query(UUID.class).single();
        List<String> rows = new ArrayList<>();
        int n = 0;
        for (int root = 0; root < 360; root++) {
            UUID rootId = ids.newId();
            rows.add(row(rootId, project, null, todo, "뿌리 %03d".formatted(root), n++, root + 1, null, actor));
            for (int child = 0; child < 5; child++) {
                rows.add(row(ids.newId(), project, rootId, todo, "자식 %03d-%d".formatted(root, child), n++, child + 1,
                        actor.id(), actor));
            }
        }
        for (int from = 0; from < rows.size(); from += 500) {
            StringJoiner values = new StringJoiner(", ");
            rows.subList(from, Math.min(from + 500, rows.size())).forEach(values::add);
            jdbc.sql("""
                    INSERT INTO tasks (id, project_id, parent_task_id, status_id, status_category, title, position, wbs_position,
                                       assignee_id, created_by, created_at, updated_at)
                    VALUES\s""" + values).update();
        }
        String me = actor.id().toString();

        ApiResponse capped = actor.browser().get(treePath(world.p1()) + "?assigneeId=" + me).expectStatus(200);
        List<Boolean> matched = capped.json("$.nodes[*].matched");
        assertThat(matched).as("맞는 노드 1,800 + 맥락 360 = 2,160 → 2,000").hasSize(2_000);
        assertThat(capped.<Boolean>json("$.truncated")).isTrue();
        assertThat(matched.stream().filter(value -> !value).count()).as("맥락 행(뿌리) 334 개도 2,000 에 든다").isEqualTo(334);
        assertThat(capped.<String>json("$.nodes[0].wbsCode")).isEqualTo("1");
        assertThat(capped.<Boolean>json("$.nodes[0].matched")).isFalse();
        assertThat(capped.<String>json("$.nodes[1998].wbsCode")).isEqualTo("334");
        assertThat(capped.<String>json("$.nodes[1999].wbsCode")).as("전위 앞부분의 끝").isEqualTo("334.1");
        assertThat(capped.<String>json("$.nodes[1999].title")).isEqualTo("자식 333-0");

        ApiResponse all = TaskApi.tree(actor, world.p1());
        assertThat(all.<List<Object>>json("$.nodes")).hasSize(2_000);
        assertThat(all.<Boolean>json("$.truncated")).isTrue();
        ApiResponse narrow = actor.browser().get(treePath(world.p1()) + "?assigneeId=" + me + "&q=333-")
                .expectStatus(200);
        assertThat(narrow.<List<String>>json("$.nodes[*].wbsCode")).as("맥락 뿌리 1 + 자식 5")
                .containsExactly("334", "334.1", "334.2", "334.3", "334.4", "334.5");
        assertThat(narrow.<Boolean>json("$.truncated")).isFalse();
    }

    /**
     * WBS-07 리뷰 R5: 같은 {@code wbs_position} 의 형제 둘(최상위 둘, 한 부모 아래 둘 — ID 는 앱의 UUIDv7)은 ({@code wbs_position},
     * {@code id}) 순서로 갈린다 — 읽기(골격의 {@link TaskTree#ID_ORDER})의 코드와 쓰기 응답(사슬 문장의 SQL {@code s.id < me.id})의 코드가
     * 같다. 기대 순서는 두 ID 의 부호 없는 바이트 비교로 정한다(같은 밀리초에 만든 v7 이라도 결정적이다).
     */
    @Test
    void siblingsWithTheSameWbsPositionGetTheSameCodeInReadsAndWriteResponses() {
        ProjectWorld world = ProjectWorld.create(api, "trtie");
        RegisteredUser actor = world.pmember1();
        String top1 = createTask(actor, world.p1(), "최상위 1");
        String top2 = createTask(actor, world.p1(), "최상위 2");
        String kid1 = createSubtask(actor, world.p1(), top1, "자식 1");
        String kid2 = createSubtask(actor, world.p1(), top1, "자식 2");
        for (List<String> pair : List.of(List.of(top1, top2), List.of(kid1, kid2))) {
            jdbc.sql("UPDATE tasks SET wbs_position = (SELECT p FROM (SELECT wbs_position AS p FROM tasks WHERE id = :a) x)"
                    + " WHERE id = :b").param("a", UUID.fromString(pair.get(0))).param("b", UUID.fromString(pair.get(1)))
                    .update();
        }
        boolean topInOrder = TaskTree.ID_ORDER.compare(UUID.fromString(top1), UUID.fromString(top2)) < 0;
        boolean kidInOrder = TaskTree.ID_ORDER.compare(UUID.fromString(kid1), UUID.fromString(kid2)) < 0;
        Map<String, String> expected = Map.of(top1, topInOrder ? "1" : "2", top2, topInOrder ? "2" : "1",
                kid1, (topInOrder ? "1" : "2") + (kidInOrder ? ".1" : ".2"),
                kid2, (topInOrder ? "1" : "2") + (kidInOrder ? ".2" : ".1"));

        ApiResponse tree = TaskApi.tree(actor, world.p1());
        List<String> order = tree.json("$.nodes[*].id");
        for (Map.Entry<String, String> entry : expected.entrySet()) {
            String id = entry.getKey();
            String read = tree.<List<String>>json("$.nodes[?(@.id == '" + id + "')].wbsCode").getFirst();
            assertThat(read).as("읽기 코드 %s", id).isEqualTo(entry.getValue());
            String written = TaskApi.patch(actor, id, Map.of("title", "고침 " + id.substring(0, 8))).expectStatus(200)
                    .json("$.wbsCode");
            assertThat(written).as("쓰기 응답 코드 = 읽기 코드 %s", id).isEqualTo(read);
            assertThat(TaskApi.get(actor, id).<String>json("$.wbsCode")).as("상세 코드 %s", id).isEqualTo(read);
        }
        assertThat(order.indexOf(top1) < order.indexOf(top2)).as("전위도 같은 순서").isEqualTo(topInOrder);
        assertThat(actor.browser().get(timelinePath(world.p1())).expectStatus(200).<List<String>>json("$.tasks[*].id"))
                .as("타임라인 전위 = 트리 전위").containsExactlyElementsOf(order);
    }

    private static String row(UUID id, UUID project, UUID parent, UUID status, String title, int n, int wbsRank,
            UUID assignee, RegisteredUser creator) {
        String at = "'2026-10-01 00:00:00.000000'";
        return "('%s', '%s', %s, '%s', 'NOT_STARTED', '%s', %d, %d, %s, '%s', %s, %s)".formatted(id, project,
                parent == null ? "NULL" : "'" + parent + "'", status, title, 65_536L * (n + 1), 65_536L * wbsRank,
                assignee == null ? "NULL" : "'" + assignee + "'", creator.id(), at, at);
    }
}
