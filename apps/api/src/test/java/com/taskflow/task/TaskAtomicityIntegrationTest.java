package com.taskflow.task;

import static com.taskflow.support.api.ProjectWorld.addProjectMember;
import static com.taskflow.support.api.ProjectWorld.addTeamMember;
import static com.taskflow.support.api.ProjectWorld.createProject;
import static com.taskflow.support.api.ProjectWorld.createTeam;
import static com.taskflow.support.api.ProjectWorld.memberVersion;
import static com.taskflow.support.api.ProjectWorld.projectVersion;
import static com.taskflow.support.api.TaskApi.createSubtask;
import static com.taskflow.support.api.TaskApi.createTask;
import static com.taskflow.support.api.TaskApi.taskPath;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.FailureTrigger;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.TaskTreeFixture;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.util.ArrayList;
import java.util.Collection;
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
 * 여러 행을 바꾸는 업무 동작의 원자성 (NFR-024·NFR-162, 테스트 전략 E-17·V-09 — §13.4). 동작마다 실제 코드의 <b>마지막 쓰기</b>를
 * 그 테스트의 고유 ID 에만 반응하는 DB 트리거({@link FailureTrigger})로 실패시키면, 응답은 500 {@code INTERNAL_ERROR}(카나리·SQL
 * 없음)이고 앞 단계의 쓰기가 모두 되돌려져 있다 — 요청 전후의 행을 SQL 로 통째로 비교한다. 트리거를 지운 뒤의 같은 요청은 성공하고
 * 실제로 행이 바뀐다(대조군 — 픽스처에 바뀔 행이 있었고 실패 원인은 트리거뿐이었다).
 *
 * <table>
 *   <caption>실패시킨 단계</caption>
 *   <tr><th>동작</th><th>앞 단계(되돌려져야 함)</th><th>실패시킨 마지막 단계</th></tr>
 *   <tr><td>{@code removeProjectMember}</td><td>Task 담당 해제·참여 삭제(보관 Task 포함)·version·활동 이력, 멤버십 삭제</td>
 *       <td>감사 {@code PROJECT_MEMBER_REMOVED} INSERT</td></tr>
 *   <tr><td>{@code removeWorkspaceMember}</td><td>두 프로젝트(보관 프로젝트 포함)의 위 정리·멤버십 삭제, 팀 멤버십 삭제,
 *       워크스페이스 멤버십 삭제</td><td>감사 {@code WORKSPACE_MEMBER_REMOVED} INSERT</td></tr>
 *   <tr><td>VIEWER 강등({@code updateProjectMember})</td><td>역할 UPDATE, 담당 해제(보관 Task 포함)·version·이력</td>
 *       <td>감사 {@code PROJECT_MEMBER_ROLE_CHANGED} INSERT</td></tr>
 *   <tr><td>{@code archiveTask}(하위 셋)</td><td>부모 보관·이력(하위 단계는 묶음 UPDATE 한 문장 — WBS-03)</td>
 *       <td>그 묶음 UPDATE 의 마지막 하위({@code id} 순 — 잠금 순서) 행</td></tr>
 *   <tr><td>{@code restoreTask}(하위 셋)</td><td>부모 복원·이력</td>
 *       <td>하위 묶음 복원 UPDATE 의 마지막 하위 행</td></tr>
 *   <tr><td>{@code archiveTask}(5단계 트리 — WBS-03)</td><td>뿌리 보관·이력, 1·2단계의 묶음 UPDATE·묶음 활동 INSERT</td>
 *       <td>3단계 묶음 UPDATE(그 단계의 한 행)</td></tr>
 *   <tr><td>{@code restoreTask}(5단계 트리 — WBS-03)</td><td>뿌리 복원·이력, 1단계 묶음 UPDATE·활동, 2단계 묶음 UPDATE</td>
 *       <td>2단계 묶음 활동 INSERT</td></tr>
 *   <tr><td>{@code updateTask}(세 항목)</td><td>Task UPDATE, 앞 항목 이력 둘</td>
 *       <td>마지막 활동 이력({@code DUE_DATE}) INSERT</td></tr>
 * </table>
 */
class TaskAtomicityIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private TestApi api;

    @BeforeEach
    void setUp() {
        api = new TestApi(mockMvc);
    }

    /**
     * {@code removeProjectMember}: pmember1 이 담당·참여한 Task 다섯(보관된 담당·보관된 참여 포함) — 감사 INSERT 실패 → 500, Task 의
     * 담당·참여·version·활동 이력·멤버십·감사가 요청 전과 같다.
     */
    @Test
    @Tag("NFR-024")
    @Tag("AC-027")
    void removingAProjectMemberRollsBackTheTaskCleanupWhenTheLastStepFails() {
        ProjectWorld world = ProjectWorld.create(api, "e17pm");
        RegisteredUser person = world.pmember1();
        List<String> tasks = involve(world.manager1(), world.p1(), person, world.viewer1());
        Map<String, Object> before = state(world.w1Id(), person.id(), tasks);
        String path = "/api/v1/projects/" + world.p1() + "/members/" + person.id();

        try (FailureTrigger trigger = FailureTrigger.arm(jdbc, "BEFORE INSERT", "audit_logs",
                "NEW.event_type = 'PROJECT_MEMBER_REMOVED' AND NEW.target_id = '" + person.id() + "'")) {
            trigger.assertConcealedFailure(world.manager1().browser().delete(path));
        }
        assertThat(state(world.w1Id(), person.id(), tasks)).as("부분 반영 없음").isEqualTo(before);

        world.manager1().browser().delete(path).expectStatus(204);
        assertCleanedUp(person, tasks);
        assertThat(count("SELECT COUNT(*) FROM project_members WHERE project_id = :x AND user_id = :u",
                world.p1Id(), person.id())).isZero();
        assertThat(count("SELECT COUNT(*) FROM audit_logs WHERE event_type = 'PROJECT_MEMBER_REMOVED' AND target_id = :u",
                person.id(), person.id())).isEqualTo(1);
    }

    /**
     * {@code removeWorkspaceMember}: P1(활성)과 보관된 P2 에 걸친 담당·참여 Task(보관 Task 포함)와 팀 멤버십 — 감사 INSERT 실패 → 500,
     * 두 프로젝트의 Task 정리·프로젝트 멤버십·팀 멤버십·워크스페이스 멤버십이 모두 요청 전과 같다. (마지막에서 둘째 단계 — 워크스페이스
     * 멤버십 DELETE — 실패는 {@code WorkspaceMemberRemovalIntegrationTest#removalIsAtomicWhenTheLastStepFails}.)
     */
    @Test
    @Tag("NFR-024")
    @Tag("AC-009")
    void removingAWorkspaceMemberRollsBackTheTaskCleanupInEveryProjectWhenTheLastStepFails() {
        ProjectWorld world = ProjectWorld.create(api, "e17ws");
        RegisteredUser person = world.pmember1();
        List<String> tasks = new ArrayList<>(involve(world.manager1(), world.p1(), person, world.viewer1()));
        String archivedProject = createProject(world.manager1(), world.w1(), "보관될 P2");
        addProjectMember(world.manager1(), archivedProject, person, "MEMBER");
        addProjectMember(world.manager1(), archivedProject, world.viewer1(), "VIEWER");
        tasks.addAll(involve(world.manager1(), archivedProject, person, world.viewer1()));
        world.manager1().browser().post("/api/v1/projects/" + archivedProject + "/archive",
                Map.of("version", projectVersion(world.manager1(), archivedProject))).expectStatus(200);
        String team = createTeam(world.owner1(), world.w1(), "원자성 팀");
        addTeamMember(world.owner1(), team, person);
        Map<String, Object> before = state(world.w1Id(), person.id(), tasks);
        assertThat(before.get("projectMembers").toString()).as("전제: 두 프로젝트의 구성원").contains(archivedProject);
        String path = "/api/v1/workspaces/" + world.w1() + "/members/" + person.id();

        try (FailureTrigger trigger = FailureTrigger.arm(jdbc, "BEFORE INSERT", "audit_logs",
                "NEW.event_type = 'WORKSPACE_MEMBER_REMOVED' AND NEW.target_id = '" + person.id() + "'")) {
            trigger.assertConcealedFailure(world.owner1().browser().delete(path));
        }
        assertThat(state(world.w1Id(), person.id(), tasks)).as("부분 반영 없음").isEqualTo(before);

        world.owner1().browser().delete(path).expectStatus(204);
        assertCleanedUp(person, tasks);
        Map<String, Object> after = state(world.w1Id(), person.id(), tasks);
        assertThat((List<?>) after.get("projectMembers")).isEmpty();
        assertThat((List<?>) after.get("teamMembers")).isEmpty();
        assertThat((List<?>) after.get("workspaceMember")).isEmpty();
    }

    /**
     * VIEWER 강등({@code updateProjectMember}): 담당 Task 셋(보관 포함) — 감사 INSERT 실패 → 500, 역할·구성원 version·담당·Task
     * version·활동 이력이 요청 전과 같다.
     */
    @Test
    @Tag("NFR-024")
    @Tag("AC-026")
    void demotingToViewerRollsBackTheUnassignmentWhenTheLastStepFails() {
        ProjectWorld world = ProjectWorld.create(api, "e17role");
        RegisteredUser person = world.pmember1();
        List<String> tasks = involve(world.manager1(), world.p1(), person, world.viewer1());
        Map<String, Object> before = state(world.w1Id(), person.id(), tasks);
        String path = "/api/v1/projects/" + world.p1() + "/members/" + person.id();
        Map<String, Object> demotion = Map.of("role", "VIEWER",
                "version", memberVersion(world.manager1(), world.p1(), person.id()));

        try (FailureTrigger trigger = FailureTrigger.arm(jdbc, "BEFORE INSERT", "audit_logs",
                "NEW.event_type = 'PROJECT_MEMBER_ROLE_CHANGED' AND NEW.target_id = '" + person.id() + "'")) {
            trigger.assertConcealedFailure(world.manager1().browser().patch(path, demotion));
        }
        assertThat(state(world.w1Id(), person.id(), tasks)).as("부분 반영 없음").isEqualTo(before);

        world.manager1().browser().patch(path, demotion).expectStatus(200);
        assertThat(count("SELECT COUNT(*) FROM tasks WHERE id IN (:x) AND assignee_id = :u", ids(tasks), person.id()))
                .as("대조군: 담당 해제(보관 포함)").isZero();
        assertThat(count("""
                SELECT COUNT(*) FROM task_activities WHERE task_id IN (:x) AND cause = 'ROLE_CHANGED' AND actor_id <> :u
                """, ids(tasks), person.id())).as("담당이던 셋(보관 하나 포함)").isEqualTo(3);
    }

    /**
     * {@code archiveTask}: 활성 하위 셋 + 따로 보관된 하위 하나 — 마지막 하위(잠그는 순서 = {@code id} 오름차순의 끝)의 보관 UPDATE 실패
     * → 500, 부모·모든 하위의 보관 표시·version 이 그대로, 활동 이력·감사 없음.
     */
    @Test
    @Tag("NFR-024")
    @Tag("NFR-162")
    void archivingAParentRollsBackEverySubtaskWhenTheLastSubtaskFails() {
        ProjectWorld world = ProjectWorld.create(api, "e17arch");
        RegisteredUser actor = world.pmember1();
        String parent = createTask(actor, world.p1(), "보관할 부모");
        String alreadyArchived = createSubtask(actor, world.p1(), parent, "따로 보관된 하위");
        List<String> children = List.of(createSubtask(actor, world.p1(), parent, "하위 1"),
                createSubtask(actor, world.p1(), parent, "하위 2"), createSubtask(actor, world.p1(), parent, "하위 3"));
        TaskApi.archive(actor, alreadyArchived).expectStatus(200);
        String last = children.getLast();
        assertThat(jdbc.sql("""
                SELECT id FROM tasks WHERE parent_task_id = :p AND archived_at IS NULL ORDER BY id DESC LIMIT 1
                """).param("p", UUID.fromString(parent)).query(UUID.class).single().toString())
                .as("전제: 하위 3 이 잠그는 순서의 마지막").isEqualTo(last);
        List<String> family = family(parent, children, alreadyArchived);
        Map<String, Object> before = taskState(family);

        try (FailureTrigger trigger = FailureTrigger.arm(jdbc, "BEFORE UPDATE", "tasks",
                "NEW.id = '" + last + "' AND OLD.archived_at IS NULL AND NEW.archived_at IS NOT NULL")) {
            trigger.assertConcealedFailure(TaskApi.archive(actor, parent));
        }
        assertThat(taskState(family)).as("부분 반영 없음").isEqualTo(before);

        TaskApi.archive(actor, parent).expectStatus(200);
        assertThat(count("SELECT COUNT(*) FROM tasks WHERE id IN (:x) AND archived_at IS NOT NULL AND archived_via_parent = :u",
                ids(children), true)).as("대조군: 하위 셋이 함께 보관").isEqualTo(3);
    }

    /**
     * {@code restoreTask}: 부모 경유로 보관된 하위 셋 + 따로 보관된 하위 하나 — 마지막 하위의 복원 UPDATE 실패 → 500, 부모·하위 모두
     * 보관된 채 version 그대로, 활동 이력·감사 없음.
     */
    @Test
    @Tag("NFR-024")
    @Tag("NFR-162")
    void restoringAParentRollsBackEverySubtaskWhenTheLastSubtaskFails() {
        ProjectWorld world = ProjectWorld.create(api, "e17rest");
        RegisteredUser actor = world.pmember1();
        String parent = createTask(actor, world.p1(), "복원할 부모");
        String aloneArchived = createSubtask(actor, world.p1(), parent, "따로 보관된 하위");
        List<String> children = List.of(createSubtask(actor, world.p1(), parent, "하위 1"),
                createSubtask(actor, world.p1(), parent, "하위 2"), createSubtask(actor, world.p1(), parent, "하위 3"));
        TaskApi.archive(actor, aloneArchived).expectStatus(200);
        TaskApi.archive(actor, parent).expectStatus(200);
        String last = children.getLast();
        assertThat(jdbc.sql("""
                SELECT id FROM tasks WHERE parent_task_id = :p AND archived_via_parent = 1 ORDER BY id DESC LIMIT 1
                """).param("p", UUID.fromString(parent)).query(UUID.class).single().toString())
                .as("전제: 하위 3 이 잠그는 순서의 마지막").isEqualTo(last);
        List<String> family = family(parent, children, aloneArchived);
        Map<String, Object> before = taskState(family);

        try (FailureTrigger trigger = FailureTrigger.arm(jdbc, "BEFORE UPDATE", "tasks",
                "NEW.id = '" + last + "' AND OLD.archived_at IS NOT NULL AND NEW.archived_at IS NULL")) {
            trigger.assertConcealedFailure(TaskApi.restore(actor, parent));
        }
        assertThat(taskState(family)).as("부분 반영 없음").isEqualTo(before);

        TaskApi.restore(actor, parent).expectStatus(200);
        assertThat(count("SELECT COUNT(*) FROM tasks WHERE id IN (:x) AND archived_at IS NULL AND archived_via_parent = :u",
                ids(children), false)).as("대조군: 하위 셋이 함께 복원").isEqualTo(3);
        assertThat(TaskApi.get(actor, aloneArchived).<Boolean>json("$.archived")).as("따로 보관된 하위는 그대로").isTrue();
    }

    /**
     * {@code archiveTask} 의 깊은 연쇄(WBS-03 — D-128): 사슬 root → a → b → c → d(+ a 아래 형제 a2, c 아래 형제 c2 — SQL 픽스처)에서 3단계
     * 묶음 UPDATE(c·c2 한 문장) 를 c 행에서 실패시킨다 — 그 전에 root UPDATE·활동, 1단계(a·a2)·2단계(b) 의 묶음 UPDATE 와 묶음 활동
     * INSERT 가 끝났다. 500, 모든 행의 보관 표시·version·updatedAt·활동 이력·감사가 요청 전과 같다(같은 트랜잭션 — NFR-024). 대조군:
     * 트리거 없이 같은 요청이 여섯 자손을 모두 보관.
     */
    @Test
    @Tag("NFR-024")
    @Tag("NFR-162")
    void archivingRollsBackEveryLevelWhenTheCascadeFailsInTheMiddle() {
        ProjectWorld world = ProjectWorld.create(api, "e17deep");
        RegisteredUser actor = world.pmember1();
        Map<String, String> tree = deepTree(actor, world.p1());
        List<String> family = List.copyOf(tree.values());
        List<String> descendants = family.subList(1, family.size());
        Map<String, Object> before = taskState(family);

        try (FailureTrigger trigger = FailureTrigger.arm(jdbc, "BEFORE UPDATE", "tasks",
                "NEW.id = '" + tree.get("c") + "' AND OLD.archived_at IS NULL AND NEW.archived_at IS NOT NULL")) {
            trigger.assertConcealedFailure(TaskApi.archive(actor, tree.get("root")));
        }
        assertThat(taskState(family)).as("부분 반영 없음 — 앞 단계의 묶음 UPDATE·활동 INSERT 까지").isEqualTo(before);

        TaskApi.archive(actor, tree.get("root")).expectStatus(200);
        assertThat(count("SELECT COUNT(*) FROM tasks WHERE id IN (:x) AND archived_at IS NOT NULL AND archived_via_parent = :u",
                ids(descendants), true)).as("대조군: 모든 단계의 자손이 함께 보관").isEqualTo(descendants.size());
    }

    /**
     * {@code restoreTask} 의 깊은 연쇄: 같은 트리를 보관한 뒤 복원하며 2단계(b)의 묶음 활동 INSERT 를 실패시킨다 — 2단계 묶음 UPDATE 는 이미
     * 끝났다(같은 단계의 UPDATE 와 활동이 함께 되돌려지는지 — NFR-162). 500, 모든 행이 보관된 채 version·활동·감사 그대로. 대조군: 트리거
     * 없이 모두 복원.
     */
    @Test
    @Tag("NFR-024")
    @Tag("NFR-162")
    void restoringRollsBackEveryLevelWhenALevelsActivityInsertFails() {
        ProjectWorld world = ProjectWorld.create(api, "e17deeprest");
        RegisteredUser actor = world.pmember1();
        Map<String, String> tree = deepTree(actor, world.p1());
        List<String> family = List.copyOf(tree.values());
        TaskApi.archive(actor, tree.get("root")).expectStatus(200);
        Map<String, Object> before = taskState(family);

        try (FailureTrigger trigger = FailureTrigger.arm(jdbc, "BEFORE INSERT", "task_activities",
                "NEW.task_id = '" + tree.get("b") + "' AND NEW.type = 'RESTORED'")) {
            trigger.assertConcealedFailure(TaskApi.restore(actor, tree.get("root")));
        }
        assertThat(taskState(family)).as("부분 반영 없음 — 같은 단계의 묶음 UPDATE 까지").isEqualTo(before);

        TaskApi.restore(actor, tree.get("root")).expectStatus(200);
        assertThat(count("SELECT COUNT(*) FROM tasks WHERE id IN (:x) AND archived_at IS NULL AND archived_via_parent = :u",
                ids(family), false)).as("대조군: 모두 복원").isEqualTo(family.size());
    }

    /**
     * {@code updateTask}: 제목·우선순위·마감일을 한 번에 — 활동 이력은 항목 순서(TITLE → PRIORITY → DUE_DATE)로 INSERT 되고 마지막
     * {@code DUE_DATE} INSERT 실패 → 500, Task 의 값·version·updatedAt 과 앞의 이력 둘이 모두 되돌려진다(NFR-162 의 반대 방향 — 이력이
     * 실패하면 원 변경도 없다).
     */
    @Test
    @Tag("NFR-024")
    @Tag("NFR-162")
    void updatingATaskRollsBackTheChangeWhenItsActivityCannotBeRecorded() {
        ProjectWorld world = ProjectWorld.create(api, "e17upd");
        RegisteredUser actor = world.pmember1();
        String task = createTask(actor, world.p1(), "원래 제목");
        List<String> family = List.of(task);
        Map<String, Object> before = taskState(family);
        Map<String, Object> change = Map.of("version", 0, "title", "바뀐 제목", "priority", "HIGH",
                "dueDate", "2026-12-01");

        try (FailureTrigger trigger = FailureTrigger.arm(jdbc, "BEFORE INSERT", "task_activities",
                "NEW.task_id = '" + task + "' AND NEW.field = 'DUE_DATE'")) {
            trigger.assertConcealedFailure(actor.browser().patch(taskPath(task), change));
        }
        assertThat(taskState(family)).as("부분 반영 없음").isEqualTo(before);

        actor.browser().patch(taskPath(task), change).expectStatus(200);
        assertThat(jdbc.sql("SELECT field FROM task_activities WHERE task_id = :t AND type = 'UPDATED' ORDER BY id")
                .param("t", UUID.fromString(task)).query(String.class).list())
                .as("대조군: 항목 순서대로 셋").containsExactly("TITLE", "PRIORITY", "DUE_DATE");
    }

    // ── 픽스처 ─────────────────────────────────────────────────────────────────────

    /**
     * {@code person} 이 담당·참여한 Task 다섯 — 담당, 참여({@code other} 와 함께), 담당+참여, 보관된 담당, 보관된 참여(§13.4 "보관된 Task
     * 의 담당·참여를 반드시"). 행동 전에 보관된 Task 의 담당·참여가 실제로 있음을 단언한다(전제 — §14.4).
     */
    private List<String> involve(RegisteredUser manager, String projectId, RegisteredUser person, RegisteredUser other) {
        String id = person.id().toString();
        String assigned = createTask(manager, projectId, "담당", Map.of("assigneeId", id)).json("$.id");
        String participating = createTask(manager, projectId, "참여",
                Map.of("participantIds", List.of(id, other.id().toString()))).json("$.id");
        String both = createTask(manager, projectId, "담당·참여",
                Map.of("assigneeId", id, "participantIds", List.of(id))).json("$.id");
        String archivedAssigned = createTask(manager, projectId, "보관된 담당", Map.of("assigneeId", id)).json("$.id");
        String archivedParticipating = createTask(manager, projectId, "보관된 참여",
                Map.of("participantIds", List.of(id))).json("$.id");
        TaskApi.archive(manager, archivedAssigned).expectStatus(200);
        TaskApi.archive(manager, archivedParticipating).expectStatus(200);
        assertThat(count("SELECT COUNT(*) FROM tasks WHERE id = :x AND assignee_id = :u AND archived_at IS NOT NULL",
                UUID.fromString(archivedAssigned), person.id())).as("전제: 보관된 Task 의 담당").isEqualTo(1);
        assertThat(count("""
                SELECT COUNT(*) FROM task_participants tp JOIN tasks t ON t.id = tp.task_id
                 WHERE tp.task_id = :x AND tp.user_id = :u AND t.archived_at IS NOT NULL
                """, UUID.fromString(archivedParticipating), person.id())).as("전제: 보관된 Task 의 참여").isEqualTo(1);
        return List.of(assigned, participating, both, archivedAssigned, archivedParticipating);
    }

    /**
     * 5단계 트리(이름 → ID, 뿌리 먼저): root → {a, a2}, a → b → {c, c2}, c → d. root·a·a2 는 API, 나머지는 SQL 픽스처(앱 규칙은 WBS-04 전
     * 깊이 1 — V11 은 막지 않는다).
     */
    private Map<String, String> deepTree(RegisteredUser actor, String projectId) {
        Map<String, String> tree = new LinkedHashMap<>();
        tree.put("root", createTask(actor, projectId, "root"));
        tree.put("a", createSubtask(actor, projectId, tree.get("root"), "a"));
        tree.put("a2", createSubtask(actor, projectId, tree.get("root"), "a2"));
        for (String name : List.of("b", "c", "c2", "d")) {
            tree.put(name, createTask(actor, projectId, name));
        }
        TaskTreeFixture.reparent(jdbc, tree.get("b"), tree.get("a"));
        TaskTreeFixture.reparent(jdbc, tree.get("c"), tree.get("b"));
        TaskTreeFixture.reparent(jdbc, tree.get("c2"), tree.get("b"));
        TaskTreeFixture.reparent(jdbc, tree.get("d"), tree.get("c"));
        return tree;
    }

    private static List<String> family(String parent, List<String> children, String other) {
        List<String> family = new ArrayList<>(children);
        family.add(parent);
        family.add(other);
        return family;
    }

    /** 대조군(트리거 없이 성공한 뒤): 그 사람을 가리키는 담당·참여가 없고, 담당·참여였던 Task 마다 MEMBER_REMOVED 이력이 있다. */
    private void assertCleanedUp(RegisteredUser person, List<String> tasks) {
        assertThat(count("SELECT COUNT(*) FROM tasks WHERE id IN (:x) AND assignee_id = :u", ids(tasks), person.id()))
                .as("대조군: 담당 해제(보관 Task 포함)").isZero();
        assertThat(count("SELECT COUNT(*) FROM task_participants WHERE task_id IN (:x) AND user_id = :u", ids(tasks),
                person.id())).as("대조군: 참여 삭제(보관 Task 포함)").isZero();
        assertThat(count("""
                SELECT COUNT(DISTINCT task_id) FROM task_activities WHERE task_id IN (:x) AND cause = 'MEMBER_REMOVED'
                   AND actor_id <> :u
                """, ids(tasks), person.id())).as("대조군: 바뀐 Task 마다 이력").isEqualTo(tasks.size());
    }

    // ── 상태 비교 ───────────────────────────────────────────────────────────────────

    /** Task 들과 그 사람의 멤버십·감사 — 요청 전후 비교용(행 전체). */
    private Map<String, Object> state(UUID workspaceId, UUID userId, Collection<String> taskIds) {
        Map<String, Object> state = taskState(taskIds);
        state.put("projectMembers", jdbc.sql("""
                SELECT project_id, role, version, updated_at FROM project_members
                 WHERE workspace_id = :ws AND user_id = :u ORDER BY project_id
                """).param("ws", workspaceId).param("u", userId).query().listOfRows());
        state.put("teamMembers", jdbc.sql("""
                SELECT team_id FROM team_members WHERE workspace_id = :ws AND user_id = :u ORDER BY team_id
                """).param("ws", workspaceId).param("u", userId).query().listOfRows());
        state.put("workspaceMember", jdbc.sql("""
                SELECT role, version, updated_at FROM workspace_members WHERE workspace_id = :ws AND user_id = :u
                """).param("ws", workspaceId).param("u", userId).query().listOfRows());
        state.put("userAudit", jdbc.sql("SELECT id, event_type FROM audit_logs WHERE target_id = :u ORDER BY id")
                .param("u", userId).query().listOfRows());
        return state;
    }

    /** Task 행(값·보관 표시·version·updatedAt)·참여자·활동 이력·감사. */
    private Map<String, Object> taskState(Collection<String> taskIds) {
        List<UUID> ids = ids(taskIds);
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("tasks", jdbc.sql("""
                SELECT id, parent_task_id, status_id, title, priority, due_date, assignee_id, completed_at, archived_at,
                       archived_by, archived_via_parent, version, updated_at
                  FROM tasks WHERE id IN (:ids) ORDER BY id
                """).param("ids", ids).query().listOfRows());
        state.put("participants", jdbc.sql("""
                SELECT task_id, user_id FROM task_participants WHERE task_id IN (:ids) ORDER BY task_id, user_id
                """).param("ids", ids).query().listOfRows());
        state.put("activities", jdbc.sql("""
                SELECT id, task_id, type, field, cause FROM task_activities WHERE task_id IN (:ids) ORDER BY id
                """).param("ids", ids).query().listOfRows());
        state.put("taskAudit", jdbc.sql("SELECT id, event_type FROM audit_logs WHERE target_id IN (:ids) ORDER BY id")
                .param("ids", ids).query().listOfRows());
        return state;
    }

    private long count(String sql, Object x, Object u) {
        return jdbc.sql(sql).param("x", x).param("u", u).query(Long.class).single();
    }

    private static List<UUID> ids(Collection<String> taskIds) {
        return taskIds.stream().map(UUID::fromString).toList();
    }
}
