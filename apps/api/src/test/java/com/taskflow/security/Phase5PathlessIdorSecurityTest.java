package com.taskflow.security;

import static com.taskflow.security.SecurityWorld.Actor.MANAGER;
import static com.taskflow.security.SecurityWorld.Actor.MEMBER;
import static com.taskflow.security.SecurityWorld.Actor.NONMEM;
import static com.taskflow.security.SecurityWorld.Actor.OTHER;
import static com.taskflow.security.SecurityWorld.Actor.VIEWER;
import static com.taskflow.security.SecurityWorld.Actor.WS_OWNER;
import static com.taskflow.support.api.MilestoneApi.createMilestone;
import static com.taskflow.support.api.TaskApi.boardPath;
import static com.taskflow.support.api.TaskApi.createSubtask;
import static com.taskflow.support.api.TaskApi.createTask;
import static com.taskflow.support.api.TaskApi.dependenciesPath;
import static com.taskflow.support.api.TaskApi.dependency;
import static com.taskflow.support.api.TaskApi.dependencyPath;
import static com.taskflow.support.api.TaskApi.schedulePath;
import static com.taskflow.support.api.TaskApi.statusPath;
import static com.taskflow.support.api.TaskApi.tasksPath;
import static com.taskflow.support.api.TaskApi.timelinePath;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.security.SecurityWorld.Actor;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.Client;
import com.taskflow.support.api.MilestoneApi;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.support.api.WorkflowApi;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Pattern;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * P5-T06 반증 — <b>경로에 프로젝트가 없는</b> Phase 5 Task 엔드포인트({@code /tasks/{id}/status}·{@code /schedule}·
 * {@code /dependencies}(GET·POST)·{@code /dependencies/{dependencyId}})를 구현 작업자의 테스트가 덮지 않은 대상 상태로 치고, 다른
 * 프로젝트·워크스페이스·종류의 ID 를 <b>참조</b>로 보내 존재·보관 여부가 새는지 본다(D-010, D-065·D-066 — 참조 판정이 보관 판정보다 먼저).
 *
 * <ul>
 *   <li>대상 상태: 활성·보관된 Task, 하위 Task, 의존성이 있는 Task, <b>보관된 프로젝트</b>의 활성·보관 Task, 다른 종류 엔터티의 ID(마일스톤·
 *       상태·의존성·프로젝트·사용자). OTHER·NONMEM 응답 = 무작위 UUID 의 problem(필드 단위), 이름 없음, 부작용 없음.</li>
 *   <li>참조: 선행 Task·연결 Task·대상 상태·해제할 Task·삭제할 의존성 ID 에 다른 프로젝트(읽을 수 있는 곳 포함)·워크스페이스·보관 프로젝트
 *       의 활성/보관 Task, 다른 마일스톤에 연결된 남의 Task, 다른 종류의 ID — 모두 "없음"과 같은 problem.</li>
 *   <li>{@code milestoneId} 필터(리스트·보드·타임라인): 남의 마일스톤(읽을 수 있는 프로젝트·보관·보관 프로젝트 포함) = 무작위 UUID 와
 *       같은 응답 전체.</li>
 *   <li>오류 본문은 다른 엔터티의 이름·ID 를 담지 않는다({@code TASK_ALREADY_IN_MILESTONE} 등 — D-065).</li>
 * </ul>
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class Phase5PathlessIdorSecurityTest extends IntegrationTest {

    private static final Pattern UUID_TEXT =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private SecurityWorld world;

    @BeforeAll
    void createWorld() {
        world = SecurityWorld.create(new TestApi(mockMvc), "p5idor");
    }

    // ── 경로에 프로젝트가 없는 Task 엔드포인트 × 대상 상태 ─────────────────────────────────

    /**
     * @param dependency 삭제 경로에 넣을 의존성 — 그 Task 가 선행·후행인 것이면 {@code owned}. 아니면 다른 Task 의 의존성(읽을 수 없는
     *                   사람에게는 Task 단계에서 같은 404 다)
     */
    private record Target(String label, String task, String dependency, boolean owned, String project) {
    }

    private record Op(String operationId, HttpMethod method, Function<Target, String> path, Object body,
            boolean write) {
    }

    /**
     * 경로에 프로젝트가 없는 Task 엔드포인트 5종 × 대상 상태 11종 × OTHER·NONMEM → 404 {@code RESOURCE_NOT_FOUND} 이고 problem 이 무작위
     * UUID 의 것과 필드 단위로 같다(존재·보관 여부·종류를 알 수 없다). 본문에 이름이 없고 DB 는 그대로다. 같은 대상에 읽을 수 있는 VIEWER 의
     * 쓰기는 대상 상태와 무관하게 403(역할이 먼저), MEMBER·MANAGER·암묵적 MANAGER 는 보관 프로젝트에서 409 {@code PROJECT_ARCHIVED},
     * 활성 프로젝트의 보관 Task 에서 409 {@code TASK_ARCHIVED} 다(README §2.2 — 바깥부터).
     */
    @Test
    @Tag("TS-01")
    void pathlessTaskEndpointsHideEveryTargetStateExactlyLikeRandomIds() {
        RegisteredUser member = world.member;
        String project = world.freshProject(world.uniqueName("IDOR"), false);
        String inProgress = WorkflowApi.statusId(world.manager, project, "In Progress");
        String active = createTask(member, project, "secret-활성");
        String archived = createTask(member, project, "secret-보관");
        TaskApi.archive(member, archived).expectStatus(200);
        String parent = createTask(member, project, "secret-부모");
        String subtask = createSubtask(member, project, parent, "secret-하위");
        String predecessor = createTask(member, project, "secret-선행");
        String successor = createTask(member, project, "secret-후행");
        String ownDependency = dependency(member, predecessor, successor);
        String archivedEnd = createTask(member, project, "secret-보관될 후행");
        String archivedEndDependency = dependency(member, predecessor, archivedEnd);
        TaskApi.archive(member, archivedEnd).expectStatus(200);
        String milestone = createMilestone(world.manager, project, "secret-마일스톤", "2026-12-01");

        String closed = world.freshProject(world.uniqueName("IDOR 보관 프로젝트"), false);
        String closedActive = createTask(member, closed, "secret-보관 프로젝트 활성");
        String closedArchived = createTask(member, closed, "secret-보관 프로젝트 보관");
        String closedPredecessor = createTask(member, closed, "secret-보관 프로젝트 선행");
        String closedDependency = dependency(member, closedPredecessor, closedActive);
        String closedArchivedDependency = dependency(member, closedPredecessor, closedArchived);
        TaskApi.archive(member, closedArchived).expectStatus(200);
        world.manager.browser().post("/api/v1/projects/" + closed + "/archive", Map.of("version", 0)).expectStatus(200);

        List<Target> tasks = List.of(
                new Target("활성 Task", active, ownDependency, false, project),
                new Target("보관된 Task", archived, ownDependency, false, project),
                new Target("하위 Task", subtask, ownDependency, false, project),
                new Target("의존성이 있는 Task", successor, ownDependency, true, project),
                new Target("보관된 후행(의존성 있음)", archivedEnd, archivedEndDependency, true, project),
                new Target("보관 프로젝트의 활성 Task", closedActive, closedDependency, true, closed),
                new Target("보관 프로젝트의 보관 Task", closedArchived, closedArchivedDependency, true, closed));
        List<Target> probes = new ArrayList<>(tasks);
        probes.add(new Target("마일스톤 ID", milestone, ownDependency, false, project));
        probes.add(new Target("상태 ID", inProgress, ownDependency, false, project));
        probes.add(new Target("의존성 ID", ownDependency, ownDependency, false, project));
        probes.add(new Target("프로젝트 ID", project, ownDependency, false, project));
        probes.add(new Target("사용자 ID", member.id().toString(), ownDependency, false, project));

        List<Op> ops = List.of(
                new Op("changeTaskStatus", HttpMethod.PATCH, t -> statusPath(t.task()),
                        Map.of("version", 0, "statusId", inProgress), true),
                new Op("changeTaskSchedule", HttpMethod.PATCH, t -> schedulePath(t.task()),
                        Map.of("version", 0, "startDate", "2026-12-01", "dueDate", "2026-12-02"), true),
                new Op("listTaskDependencies", HttpMethod.GET, t -> dependenciesPath(t.task()), null, false),
                new Op("addTaskDependency", HttpMethod.POST, t -> dependenciesPath(t.task()),
                        Map.of("predecessorTaskId", active), true),
                new Op("removeTaskDependency", HttpMethod.DELETE, t -> dependencyPath(t.task(), t.dependency()), null,
                        true));
        Map<String, Object> before = snapshot(project, closed);

        SoftAssertions softly = new SoftAssertions();
        for (Op op : ops) {
            for (Actor actor : List.of(OTHER, NONMEM)) {
                Client browser = world.client(actor);
                ApiResponse absent = browser.perform(op.method(),
                        op.path().apply(new Target("무작위", UUID.randomUUID().toString(), ownDependency, false, project)),
                        op.body());
                softly.assertThat(absent.status()).as("%s × %s 무작위 UUID", op.operationId(), actor).isEqualTo(404);
                for (Target target : probes) {
                    String cell = op.operationId() + " × " + actor + " × " + target.label();
                    ApiResponse response = browser.perform(op.method(), op.path().apply(target), op.body());
                    softly.assertThat(response.status()).as("%s — %s", cell, response.body()).isEqualTo(404);
                    softly.assertThat(response.code()).as(cell).isEqualTo("RESOURCE_NOT_FOUND");
                    softly.assertThat(problemOf(response)).as("%s — 무작위 UUID 와 같은 problem", cell)
                            .isEqualTo(absent.problemWithoutTraceAndInstance());
                    softly.assertThat(response.body()).as("%s — 이름 없음", cell).doesNotContain("secret");
                    SecurityWorld.assertNoInternals(cell, response);
                }
                // 삭제 경로의 의존성 부분도 바꿔 본다 — 읽을 수 없는 Task 경로에 그 Task 의 실제 의존성·무작위 의존성
                if (op.operationId().equals("removeTaskDependency")) {
                    for (Target target : tasks) {
                        ApiResponse random = browser.delete(dependencyPath(target.task(), UUID.randomUUID().toString()));
                        softly.assertThat(problemOf(random))
                                .as("remove × %s × %s × 무작위 의존성", actor, target.label())
                                .isEqualTo(absent.problemWithoutTraceAndInstance());
                    }
                }
            }
            if (!op.write()) {
                for (Actor actor : List.of(VIEWER, MEMBER, MANAGER)) {
                    for (Target target : tasks) {
                        softly.assertThat(world.client(actor).perform(op.method(), op.path().apply(target), null)
                                .status()).as("%s × %s × %s — 읽기는 된다(보관 포함)", op.operationId(), actor,
                                target.label()).isEqualTo(200);
                    }
                }
                continue;
            }
            for (Target target : tasks) {
                if (op.operationId().equals("removeTaskDependency") && !target.owned()) {
                    continue; // 그 Task 의 의존성이 아니면 읽을 수 있는 사람에게도 404 가 먼저다(D-066 — 리소스 → 역할)
                }
                ApiResponse viewer = world.client(VIEWER).perform(op.method(), op.path().apply(target), op.body());
                softly.assertThat(viewer.code()).as("%s × VIEWER × %s — 역할이 보관 판정보다 먼저: %s", op.operationId(),
                        target.label(), viewer.body()).isEqualTo("ACCESS_DENIED");
                boolean closedProject = target.project().equals(closed);
                boolean archivedTask = target.task().equals(archived) || target.task().equals(archivedEnd);
                if (closedProject || archivedTask) {
                    for (Actor actor : List.of(MEMBER, MANAGER, WS_OWNER)) {
                        ApiResponse response = world.client(actor).perform(op.method(), op.path().apply(target),
                                op.body());
                        softly.assertThat(response.status()).as("%s × %s × %s — %s", op.operationId(), actor,
                                target.label(), response.body()).isEqualTo(409);
                        softly.assertThat(response.code()).as("%s × %s × %s", op.operationId(), actor, target.label())
                                .isEqualTo(closedProject ? "PROJECT_ARCHIVED" : "TASK_ARCHIVED");
                    }
                }
            }
        }
        softly.assertAll();
        assertThat(snapshot(project, closed)).as("거부된 요청으로 바뀐 것 없음").isEqualTo(before);
    }

    // ── 참조: 다른 프로젝트·워크스페이스·종류의 ID ───────────────────────────────────────

    /** 참조로 보낼 남의 엔터티 한 벌 — {@code member} 가 읽을 수 있는 프로젝트(P2·보관 P4)와 읽을 수 없는 곳(P3·W2)에 걸쳐. */
    private record Foreign(Map<String, String> tasks, Map<String, String> milestones, Map<String, String> statuses,
            Map<String, String> dependencies) {
    }

    private Foreign foreignWorld(String project) {
        RegisteredUser member = world.member;
        Map<String, String> tasks = new LinkedHashMap<>();
        Map<String, String> milestones = new LinkedHashMap<>();
        Map<String, String> statuses = new LinkedHashMap<>();
        Map<String, String> dependencies = new LinkedHashMap<>();

        // P2 — 같은 워크스페이스, member 가 MEMBER 로 읽을 수 있다
        String p2 = world.freshProject(world.uniqueName("참조 P2"), false);
        String p2Active = createTask(member, p2, "secret-P2 활성");
        String p2Archived = createTask(member, p2, "secret-P2 보관");
        String p2Linked = createTask(member, p2, "secret-P2 연결됨");
        String p2Milestone = createMilestone(world.manager, p2, "secret-P2 마일스톤", "2026-12-01");
        MilestoneApi.link(member, p2Milestone, p2Linked, p2Archived).expectStatus(200);
        TaskApi.archive(member, p2Archived).expectStatus(200);
        String p2ArchivedMilestone = createMilestone(world.manager, p2, "secret-P2 보관 마일스톤", "2026-12-02");
        MilestoneApi.link(member, p2ArchivedMilestone, p2Active).expectStatus(200);
        MilestoneApi.archive(world.manager, p2, p2ArchivedMilestone).expectStatus(200);
        dependencies.put("P2 의존성", dependency(member, p2Active, p2Linked));
        String p2Status = WorkflowApi.statusId(world.manager, p2, "In Progress");
        String p2ArchivedStatus = WorkflowApi.createStatus(world.manager, p2, "IN_PROGRESS", "secret-P2 보관 상태");
        WorkflowApi.archiveStatus(world.manager, p2, p2ArchivedStatus, null).expectStatus(200);
        tasks.put("P2(읽을 수 있음) 활성", p2Active);
        tasks.put("P2 보관", p2Archived);
        tasks.put("P2 다른 마일스톤에 연결됨", p2Linked);
        milestones.put("P2 마일스톤(연결 있음)", p2Milestone);
        milestones.put("P2 보관 마일스톤(연결 있음)", p2ArchivedMilestone);
        statuses.put("P2 상태", p2Status);
        statuses.put("P2 보관 상태", p2ArchivedStatus);

        // P3 — 같은 워크스페이스, member 는 구성원이 아니다
        String p3 = ProjectWorld.createProject(world.manager, world.w1, world.uniqueName("참조 P3"));
        String p3Active = createTask(world.manager, p3, "secret-P3 활성");
        String p3Archived = createTask(world.manager, p3, "secret-P3 보관");
        String p3Milestone = createMilestone(world.manager, p3, "secret-P3 마일스톤", "2026-12-03");
        MilestoneApi.link(world.manager, p3Milestone, p3Active).expectStatus(200);
        dependencies.put("P3 의존성", dependency(world.manager, p3Active, p3Archived));
        TaskApi.archive(world.manager, p3Archived).expectStatus(200);
        tasks.put("P3(읽을 수 없음) 활성·연결됨", p3Active);
        tasks.put("P3 보관", p3Archived);
        milestones.put("P3 마일스톤", p3Milestone);
        statuses.put("P3 상태", WorkflowApi.statusId(world.manager, p3, "In Progress"));

        // W2 — 다른 워크스페이스
        String w2Active = createTask(world.outsider, world.outsiderProject, "secret-W2 활성");
        String w2Archived = createTask(world.outsider, world.outsiderProject, "secret-W2 보관");
        String w2Milestone = createMilestone(world.outsider, world.outsiderProject, "secret-W2 마일스톤", "2026-12-04");
        MilestoneApi.link(world.outsider, w2Milestone, w2Active).expectStatus(200);
        dependencies.put("W2 의존성", dependency(world.outsider, w2Active, w2Archived));
        TaskApi.archive(world.outsider, w2Archived).expectStatus(200);
        tasks.put("W2 활성·연결됨", w2Active);
        tasks.put("W2 보관", w2Archived);
        milestones.put("W2 마일스톤", w2Milestone);
        statuses.put("W2 상태", WorkflowApi.statusId(world.outsider, world.outsiderProject, "In Progress"));

        // P4 — member 가 읽을 수 있는 보관된 프로젝트
        String p4 = world.freshProject(world.uniqueName("참조 P4 보관"), false);
        String p4Task = createTask(member, p4, "secret-P4 Task");
        String p4Milestone = createMilestone(world.manager, p4, "secret-P4 마일스톤", "2026-12-05");
        MilestoneApi.link(member, p4Milestone, p4Task).expectStatus(200);
        world.manager.browser().post("/api/v1/projects/" + p4 + "/archive", Map.of("version", 0)).expectStatus(200);
        tasks.put("보관 프로젝트 P4 의 Task", p4Task);
        milestones.put("보관 프로젝트 P4 의 마일스톤", p4Milestone);

        // 이 프로젝트(P1)의 다른 종류 ID
        String ownMilestone = createMilestone(world.manager, project, "secret-P1 마일스톤", "2026-12-06");
        tasks.put("P1 마일스톤 ID", ownMilestone);
        tasks.put("P1 상태 ID", WorkflowApi.statusId(world.manager, project, "Done"));
        tasks.put("P1 프로젝트 ID", project);
        tasks.put("사용자 ID", member.id().toString());
        return new Foreign(tasks, milestones, statuses, dependencies);
    }

    /**
     * 선행 Task({@code addTaskDependency})·연결 Task({@code linkMilestoneTasks})·대상 상태({@code changeTaskStatus})에 남의 ID 를 보내면
     * 없는 ID 와 같은 422 — 읽을 수 있는 다른 프로젝트의 것이어도, 보관된 Task(409 가 아니라 422 — D-065·D-066: 참조 판정이 보관 판정보다
     * 먼저)·다른 마일스톤에 연결된 Task(409 {@code TASK_ALREADY_IN_MILESTONE} 이 아니라 422)·보관 프로젝트의 Task·다른 종류의 ID 여도 problem
     * 이 필드 단위로 같다. 이 프로젝트의 Task 와 섞어도(보관됨·다른 마일스톤에 연결됨) 422 가 먼저이고 아무것도 연결되지 않는다. 해제할 Task·
     * 삭제할 의존성 ID 에 남의 것을 넣어도 없는 것과 같은 404. 거부 뒤 의존성·연결·이력 0.
     */
    @Test
    @Tag("TS-01")
    void foreignReferencesAreIndistinguishableFromMissingOnes() {
        RegisteredUser member = world.member;
        String project = world.freshProject(world.uniqueName("참조 P1"), false);
        Foreign foreign = foreignWorld(project);
        String successor = createTask(member, project, "secret-P1 후행");
        String predecessor = createTask(member, project, "secret-P1 선행");
        String ownDependency = dependency(member, predecessor, successor);
        String unrelated = createTask(member, project, "secret-P1 무관");
        String unrelatedDependency = dependency(member, unrelated, predecessor);
        String milestone = createMilestone(world.manager, project, "secret-P1 대상 마일스톤", "2026-12-07");
        String sibling = createMilestone(world.manager, project, "secret-P1 다른 마일스톤", "2026-12-08");
        String inSibling = createTask(member, project, "secret-P1 다른 마일스톤에 연결됨");
        MilestoneApi.link(member, sibling, inSibling).expectStatus(200);
        String linkedHere = createTask(member, project, "secret-P1 여기 연결됨");
        MilestoneApi.link(member, milestone, linkedHere).expectStatus(200);
        String ownArchived = createTask(member, project, "secret-P1 보관");
        TaskApi.archive(member, ownArchived).expectStatus(200);
        String free = createTask(member, project, "secret-P1 연결 가능");
        Map<String, Object> before = snapshot(project);
        Client browser = member.browser();
        SoftAssertions softly = new SoftAssertions();

        // ① 선행 Task
        Map<String, Object> missingPredecessor = TaskApi.addDependency(member, successor, UUID.randomUUID().toString())
                .expectProblem(422, "TASK_NOT_IN_PROJECT").problemWithoutTraceAndInstance();
        foreign.tasks().forEach((label, id) -> sameProblem(softly, "선행 = " + label,
                TaskApi.addDependency(member, successor, id), 422, missingPredecessor));
        foreign.milestones().forEach((label, id) -> sameProblem(softly, "선행 = " + label,
                TaskApi.addDependency(member, successor, id), 422, missingPredecessor));

        // ② 연결 Task — 하나씩, 그리고 이 프로젝트의 Task 와 섞어서
        Map<String, Object> missingTask = MilestoneApi.link(member, milestone, UUID.randomUUID().toString())
                .expectProblem(422, "TASK_NOT_IN_PROJECT").problemWithoutTraceAndInstance();
        foreign.tasks().forEach((label, id) -> sameProblem(softly, "연결 = " + label,
                MilestoneApi.link(member, milestone, id), 422, missingTask));
        foreign.tasks().forEach((label, id) -> sameProblem(softly, "연결 = P1 보관 + " + label,
                MilestoneApi.link(member, milestone, ownArchived, id), 422, missingTask));
        foreign.tasks().forEach((label, id) -> sameProblem(softly, "연결 = P1 다른 마일스톤 + " + label,
                MilestoneApi.link(member, milestone, inSibling, id), 422, missingTask));
        foreign.tasks().forEach((label, id) -> sameProblem(softly, "연결 = P1 연결 가능 + " + label,
                MilestoneApi.link(member, milestone, free, id), 422, missingTask));
        // 대조군 — 남의 ID 를 빼면 이 프로젝트의 판정(409)이 보인다
        MilestoneApi.link(member, milestone, ownArchived).expectProblem(409, "TASK_ARCHIVED");
        MilestoneApi.link(member, milestone, inSibling).expectProblem(409, "TASK_ALREADY_IN_MILESTONE");

        // ③ 대상 상태
        Map<String, Object> missingStatus = changeStatus(browser, successor, UUID.randomUUID().toString())
                .expectProblem(422, "INVALID_STATUS").problemWithoutTraceAndInstance();
        foreign.statuses().forEach((label, id) -> sameProblem(softly, "상태 = " + label,
                changeStatus(browser, successor, id), 422, missingStatus));
        sameProblem(softly, "상태 = Task ID", changeStatus(browser, successor, predecessor), 422, missingStatus);
        sameProblem(softly, "상태 = 마일스톤 ID", changeStatus(browser, successor, milestone), 422, missingStatus);

        // ④ 해제할 Task — 이 마일스톤에 연결되지 않은 것은 무엇이든 같은 404
        Map<String, Object> notLinked = MilestoneApi.unlink(member, milestone, UUID.randomUUID().toString())
                .expectProblem(404, "RESOURCE_NOT_FOUND").problemWithoutTraceAndInstance();
        foreign.tasks().forEach((label, id) -> sameProblem(softly, "해제 = " + label,
                MilestoneApi.unlink(member, milestone, id), 404, notLinked));
        for (String id : List.of(inSibling, ownArchived, free, milestone)) {
            sameProblem(softly, "해제 = P1 " + id, MilestoneApi.unlink(member, milestone, id), 404, notLinked);
        }

        // ⑤ 삭제할 의존성 — 경로 Task 의 것이 아니면 무엇이든 같은 404
        Map<String, Object> noDependency = browser.delete(dependencyPath(successor, UUID.randomUUID().toString()))
                .expectProblem(404, "RESOURCE_NOT_FOUND").problemWithoutTraceAndInstance();
        foreign.dependencies().forEach((label, id) -> sameProblem(softly, "의존성 = " + label,
                browser.delete(dependencyPath(successor, id)), 404, noDependency));
        for (String id : List.of(unrelatedDependency, milestone, successor, project)) {
            sameProblem(softly, "의존성 = P1 " + id, browser.delete(dependencyPath(successor, id)), 404, noDependency);
        }
        softly.assertAll();
        assertThat(snapshot(project)).as("거부된 참조로 바뀐 것 없음").isEqualTo(before);
        assertThat(ownDependency).isNotNull();
    }

    /**
     * {@code milestoneId} 필터에 남의 마일스톤(읽을 수 있는 다른 프로젝트의 활성·보관 마일스톤, 읽을 수 없는 프로젝트·다른 워크스페이스·보관
     * 프로젝트의 마일스톤 — 모두 연결된 Task 가 있다)이나 다른 종류의 ID 를 주면 리스트·보드·타임라인 응답 <b>전체</b>가 무작위 UUID 와 같다
     * (연결 Task·마일스톤 이름·집계가 새지 않는다 — D-064 SPI 의 프로젝트 범위). 타임라인의 {@code milestones} 는 이 프로젝트 것만.
     */
    @Test
    void milestoneFilterNeverRevealsForeignMilestones() {
        String project = world.freshProject(world.uniqueName("필터 P1"), false);
        Foreign foreign = foreignWorld(project);
        String own = createMilestone(world.manager, project, "secret-P1 필터 마일스톤", "2026-12-09");
        String task = createTask(world.member, project, "secret-P1 필터 Task");
        MilestoneApi.link(world.member, own, task).expectStatus(200);
        RegisteredUser viewer = world.viewer;

        Map<String, String> random = views(viewer, project, UUID.randomUUID().toString());
        SoftAssertions softly = new SoftAssertions();
        Map<String, String> probes = new LinkedHashMap<>(foreign.milestones());
        probes.put("다른 프로젝트의 Task ID", foreign.tasks().get("P2(읽을 수 있음) 활성"));
        probes.put("P1 Task ID", task);
        probes.put("P1 프로젝트 ID", project);
        probes.forEach((label, id) -> {
            Map<String, String> responses = views(viewer, project, id);
            responses.forEach((view, body) -> {
                softly.assertThat(body).as("%s × %s = 무작위 UUID", view, label).isEqualTo(random.get(view));
                softly.assertThat(body).as("%s × %s — 남의 이름 없음", view, label).doesNotContain("secret-P2")
                        .doesNotContain("secret-P3").doesNotContain("secret-W2").doesNotContain("secret-P4");
            });
        });
        softly.assertAll();
        assertThat(views(viewer, project, own).get("list")).as("대조군 — 이 프로젝트의 마일스톤은 거른다").contains(task);
        List<String> timelineMilestones = viewer.browser().get(timelinePath(project)).expectStatus(200)
                .json("$.milestones[*].projectId");
        assertThat(timelineMilestones).isNotEmpty().allMatch(project::equals);
    }

    // ── 오류 본문 ─────────────────────────────────────────────────────────────────

    /**
     * 거부 problem 은 다른 엔터티의 이름·ID 를 담지 않는다 — {@code detail} 은 고정 문장, {@code fieldErrors} 는 비어 있고
     * ({@code TASK_ALREADY_IN_MILESTONE}·{@code TASK_NOT_IN_PROJECT}·{@code TASK_ARCHIVED}·{@code MILESTONE_ARCHIVED}·
     * {@code DEPENDENCY_CYCLE}·{@code DEPENDENCY_ALREADY_EXISTS}·{@code INVALID_STATUS}), {@code traceId}·{@code instance} 밖에 UUID 가
     * 없다(D-065 — 어느 Task·마일스톤 때문인지 알리지 않는다).
     */
    @Test
    void rejectionBodiesNameNoOtherEntity() {
        RegisteredUser member = world.member;
        String project = world.freshProject(world.uniqueName("오류 본문"), false);
        String milestone = createMilestone(world.manager, project, "secret-대상", "2026-12-01");
        String other = createMilestone(world.manager, project, "secret-다른 마일스톤", "2026-12-02");
        String archivedMilestone = createMilestone(world.manager, project, "secret-보관 마일스톤", "2026-12-03");
        MilestoneApi.archive(world.manager, project, archivedMilestone).expectStatus(200);
        String a = createTask(member, project, "secret-A");
        String b = createTask(member, project, "secret-B");
        String c = createTask(member, project, "secret-C");
        String archived = createTask(member, project, "secret-보관");
        TaskApi.archive(member, archived).expectStatus(200);
        MilestoneApi.link(member, other, a).expectStatus(200);
        dependency(member, a, b);
        dependency(member, b, c);

        Map<String, ApiResponse> rejections = new LinkedHashMap<>();
        rejections.put("TASK_ALREADY_IN_MILESTONE", MilestoneApi.link(member, milestone, b, a)
                .expectProblem(409, "TASK_ALREADY_IN_MILESTONE"));
        rejections.put("TASK_NOT_IN_PROJECT", MilestoneApi.link(member, milestone, b, world.outsiderTask)
                .expectProblem(422, "TASK_NOT_IN_PROJECT"));
        rejections.put("TASK_ARCHIVED(연결)", MilestoneApi.link(member, milestone, b, archived)
                .expectProblem(409, "TASK_ARCHIVED"));
        rejections.put("MILESTONE_ARCHIVED", MilestoneApi.link(member, archivedMilestone, b)
                .expectProblem(409, "MILESTONE_ARCHIVED"));
        rejections.put("DEPENDENCY_CYCLE", TaskApi.addDependency(member, a, c).expectProblem(422, "DEPENDENCY_CYCLE"));
        rejections.put("DEPENDENCY_ALREADY_EXISTS", TaskApi.addDependency(member, b, a)
                .expectProblem(409, "DEPENDENCY_ALREADY_EXISTS"));
        rejections.put("TASK_NOT_IN_PROJECT(선행)", TaskApi.addDependency(member, a, world.outsiderTask)
                .expectProblem(422, "TASK_NOT_IN_PROJECT"));
        rejections.put("TASK_ARCHIVED(선행)", TaskApi.addDependency(member, a, archived)
                .expectProblem(409, "TASK_ARCHIVED"));
        rejections.put("INVALID_STATUS", changeStatus(member.browser(), a,
                WorkflowApi.statusId(world.outsider, world.outsiderProject, "Done")).expectProblem(422, "INVALID_STATUS"));

        SoftAssertions softly = new SoftAssertions();
        rejections.forEach((label, response) -> {
            String problem = response.problemWithoutTraceAndInstance().toString();
            softly.assertThat(UUID_TEXT.matcher(problem).find()).as("%s — traceId·instance 밖에 UUID 없음: %s", label,
                    problem).isFalse();
            softly.assertThat(problem).as(label).doesNotContain("secret");
            softly.assertThat(SecurityWorld.fieldErrorPaths(response)).as("%s — fieldErrors 비어 있음", label).isEmpty();
            SecurityWorld.assertNoInternals(label, response);
        });
        softly.assertAll();
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────

    private static void sameProblem(SoftAssertions softly, String label, ApiResponse response, int status,
            Map<String, Object> missing) {
        softly.assertThat(response.status()).as("%s — %s", label, response.body()).isEqualTo(status);
        softly.assertThat(problemOf(response)).as("%s — 없는 ID 와 같은 problem", label).isEqualTo(missing);
        softly.assertThat(response.body()).as("%s — 이름 없음", label).doesNotContain("secret");
        SecurityWorld.assertNoInternals(label, response);
    }

    /**
     * problem 본문(`traceId`·`instance` 제외) — problem 이 아니면(우회가 성공해 2xx·빈 본문이 온 경우) 빈 맵. 비교가 JsonPath 예외가 아니라
     * "기대 problem ↔ 실제 없음" 으로 실패하게 한다(P4-T05 의 {@code fieldErrorPaths} 와 같은 이유).
     */
    private static Map<String, Object> problemOf(ApiResponse response) {
        return response.code() == null ? Map.of() : response.problemWithoutTraceAndInstance();
    }

    private static ApiResponse changeStatus(Client browser, String taskId, String statusId) {
        return browser.patch(statusPath(taskId), Map.of("version", 0, "statusId", statusId));
    }

    /** 리스트·보드·타임라인의 {@code milestoneId} 필터 응답 본문. */
    private static Map<String, String> views(RegisteredUser viewer, String project, String milestoneId) {
        Map<String, String> bodies = new LinkedHashMap<>();
        bodies.put("list", viewer.browser().get(tasksPath(project) + "?milestoneId=" + milestoneId).expectStatus(200)
                .body());
        bodies.put("board", viewer.browser().get(boardPath(project) + "?milestoneId=" + milestoneId).expectStatus(200)
                .body());
        bodies.put("timeline", viewer.browser().get(timelinePath(project) + "?milestoneId=" + milestoneId)
                .expectStatus(200).body());
        return bodies;
    }

    /** 프로젝트들의 Phase 5 상태 — 거부 전후 비교용. */
    private Map<String, Object> snapshot(String... projects) {
        Map<String, Object> state = new LinkedHashMap<>();
        for (String project : projects) {
            UUID id = UUID.fromString(project);
            state.put(project + ".tasks", jdbc.sql("""
                    SELECT id, status_id, start_date, due_date, archived_at, version, updated_at
                      FROM tasks WHERE project_id = :p ORDER BY id
                    """).param("p", id).query().listOfRows());
            state.put(project + ".dependencies", jdbc.sql("""
                    SELECT id, predecessor_task_id, successor_task_id FROM task_dependencies WHERE project_id = :p ORDER BY id
                    """).param("p", id).query().listOfRows());
            state.put(project + ".links", jdbc.sql("""
                    SELECT task_id, milestone_id FROM milestone_tasks WHERE project_id = :p ORDER BY task_id
                    """).param("p", id).query().listOfRows());
            state.put(project + ".milestones", jdbc.sql("""
                    SELECT id, name, status, archived_at, version, updated_at FROM milestones WHERE project_id = :p ORDER BY id
                    """).param("p", id).query().listOfRows());
            state.put(project + ".activities", jdbc.sql("SELECT COUNT(*) FROM task_activities WHERE project_id = :p")
                    .param("p", id).query(Long.class).single());
        }
        return state;
    }
}
