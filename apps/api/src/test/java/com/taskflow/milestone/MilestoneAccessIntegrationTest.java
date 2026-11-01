package com.taskflow.milestone;

import static com.taskflow.support.api.MilestoneApi.createMilestone;
import static com.taskflow.support.api.MilestoneApi.milestonePath;
import static com.taskflow.support.api.MilestoneApi.milestonesPath;
import static com.taskflow.support.api.MilestoneApi.taskPath;
import static com.taskflow.support.api.MilestoneApi.tasksPath;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.Client;
import com.taskflow.support.api.MilestoneApi;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 마일스톤 권한·존재 은닉 (testing-strategy §6.2 M-34~M-37, §6.1 규칙 1~5, D-010·D-013·D-047). 행위자는 {@link ProjectWorld}:
 * MANAGER = manager1(명시), WS-ADMIN = admin1·WS-OWNER = owner1(구성원 행 없는 암묵적 MANAGER — MANAGER 와 같아야 한다), MEMBER =
 * pmember1, VIEWER = viewer1, NONMEM = wsmember2(같은 워크스페이스 비구성원), OTHER = outsider(다른 워크스페이스), ANON = 세션 없음(CSRF
 * 토큰은 가짐 — 401 을 본다).
 *
 * <p>경로에 프로젝트가 없는 {@code /milestones/{id}}·{@code /milestones/{id}/tasks/{taskId}} 는 대상 상태(활성·보관 마일스톤·보관 프로젝트의
 * 마일스톤·다른 종류의 ID) × OTHER·NONMEM 에서 무작위 UUID 와 problem 이 필드 단위로 같은 404 다(P4-T05 방식 — {@code traceId}·
 * {@code instance} 제외). 거부된 요청은 아무것도 바꾸지 않는다(§6.1 규칙 3).
 */
class MilestoneAccessIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private TestApi api;

    @BeforeEach
    void setUp() {
        api = new TestApi(mockMvc);
    }

    // ── M-35·M-36: 생성·수정·보관·복원 = MANAGER ─────────────────────────────────────────

    /** 생성 — MANAGER·WS-ADMIN·WS-OWNER 201, MEMBER·VIEWER 403, NONMEM·OTHER 404, ANON 401. 거부되면 만들어지지 않는다. */
    @Test
    @Tag("M-35")
    void onlyManagersCreateMilestones() {
        ProjectWorld world = ProjectWorld.create(api, "msacreate");
        Map<String, Object> body = Map.of("name", "권한 확인", "dueDate", "2026-12-01");
        String path = milestonesPath(world.p1());
        SoftAssertions softly = new SoftAssertions();
        expect(softly, "ANON", api.anonymous().post(path, body), 401, "AUTHENTICATION_REQUIRED");
        expect(softly, "OTHER", world.outsider().browser().post(path, body), 404, "RESOURCE_NOT_FOUND");
        expect(softly, "NONMEM", world.wsmember2().browser().post(path, body), 404, "RESOURCE_NOT_FOUND");
        expect(softly, "VIEWER", world.viewer1().browser().post(path, body), 403, "ACCESS_DENIED");
        expect(softly, "MEMBER", world.pmember1().browser().post(path, body), 403, "ACCESS_DENIED");
        softly.assertThat(MilestoneApi.active(world.manager1(), world.p1())).as("거부된 생성은 남지 않는다").isEmpty();
        for (RegisteredUser manager : List.of(world.manager1(), world.admin1(), world.owner1())) {
            expect(softly, manager.displayName(), manager.browser().post(path, body), 201, null);
        }
        softly.assertAll();
        assertThat(MilestoneApi.active(world.viewer1(), world.p1())).hasSize(3);
    }

    /** 수정·보관·복원 — 같은 행렬. 거부(401·403·404) 뒤 마일스톤의 version·내용은 그대로이고, 대조군(암묵적 MANAGER 포함)은 성공한다. */
    @Test
    @Tag("M-36")
    void onlyManagersUpdateArchiveAndRestore() {
        ProjectWorld world = ProjectWorld.create(api, "msaupdate");
        String milestone = createMilestone(world.manager1(), world.p1(), "원래", "2026-12-01");
        record Op(String name, HttpMethod method, String suffix, Function<Long, Object> body) {
        }
        List<Op> ops = List.of(
                new Op("updateMilestone", HttpMethod.PATCH, "", version -> Map.of("version", version, "name", "바뀜")),
                new Op("archiveMilestone", HttpMethod.POST, "/archive", version -> Map.of("version", version)),
                new Op("restoreMilestone", HttpMethod.POST, "/restore", version -> Map.of("version", version)));
        SoftAssertions softly = new SoftAssertions();
        for (Op op : ops) {
            String path = milestonePath(milestone) + op.suffix();
            Map<String, Object> before = MilestoneApi.milestone(world.manager1(), world.p1(), milestone);
            long version = ((Number) before.get("version")).longValue();
            Object body = op.body().apply(version);
            expect(softly, op.name() + " ANON", api.anonymous().perform(op.method(), path, body), 401,
                    "AUTHENTICATION_REQUIRED");
            expect(softly, op.name() + " OTHER", world.outsider().browser().perform(op.method(), path, body), 404,
                    "RESOURCE_NOT_FOUND");
            expect(softly, op.name() + " NONMEM", world.wsmember2().browser().perform(op.method(), path, body), 404,
                    "RESOURCE_NOT_FOUND");
            expect(softly, op.name() + " VIEWER", world.viewer1().browser().perform(op.method(), path, body), 403,
                    "ACCESS_DENIED");
            expect(softly, op.name() + " MEMBER", world.pmember1().browser().perform(op.method(), path, body), 403,
                    "ACCESS_DENIED");
            softly.assertThat(MilestoneApi.milestone(world.manager1(), world.p1(), milestone)).as(op.name() + " 거부 뒤 그대로")
                    .isEqualTo(before);
        }
        // 대조군 — MANAGER·WS-ADMIN·WS-OWNER 가 차례로 수정·보관·복원(같은 결과)
        int round = 0;
        for (RegisteredUser manager : List.of(world.manager1(), world.admin1(), world.owner1())) {
            round++;
            MilestoneApi.update(manager, world.p1(), milestone, Map.of("name", "바뀜 " + round)).expectStatus(200);
            MilestoneApi.archive(manager, world.p1(), milestone).expectStatus(200);
            MilestoneApi.restore(manager, world.p1(), milestone).expectStatus(200);
        }
        softly.assertAll();
        assertThat(MilestoneApi.milestone(world.viewer1(), world.p1(), milestone)).containsEntry("name", "바뀜 3")
                .containsEntry("archived", false).containsEntry("version", 9);
    }

    // ── M-37: 연결·해제 = MEMBER 이상 ──────────────────────────────────────────────

    /** 연결·해제 — MEMBER·MANAGER·WS-ADMIN 2xx, VIEWER 403, NONMEM·OTHER 404, ANON 401. 거부되면 연결이 그대로다. */
    @Test
    @Tag("M-37")
    void membersAndAboveLinkAndUnlink() {
        ProjectWorld world = ProjectWorld.create(api, "msalink");
        String milestone = createMilestone(world.manager1(), world.p1(), "연결 권한", "2026-12-01");
        String task = TaskApi.createTask(world.pmember1(), world.p1(), "대상 Task");
        Map<String, Object> body = Map.of("taskIds", List.of(task));
        SoftAssertions softly = new SoftAssertions();
        expect(softly, "link ANON", api.anonymous().post(tasksPath(milestone), body), 401, "AUTHENTICATION_REQUIRED");
        expect(softly, "link OTHER", world.outsider().browser().post(tasksPath(milestone), body), 404,
                "RESOURCE_NOT_FOUND");
        expect(softly, "link NONMEM", world.wsmember2().browser().post(tasksPath(milestone), body), 404,
                "RESOURCE_NOT_FOUND");
        expect(softly, "link VIEWER", world.viewer1().browser().post(tasksPath(milestone), body), 403,
                "ACCESS_DENIED");
        softly.assertThat(linkCount(task)).as("거부된 연결은 남지 않는다").isZero();

        for (RegisteredUser actor : List.of(world.pmember1(), world.manager1(), world.admin1())) {
            expect(softly, "link " + actor.displayName(), actor.browser().post(tasksPath(milestone), body), 200, null);
            String unlinkPath = taskPath(milestone, task);
            expect(softly, "unlink ANON", api.anonymous().delete(unlinkPath), 401, "AUTHENTICATION_REQUIRED");
            expect(softly, "unlink OTHER", world.outsider().browser().delete(unlinkPath), 404, "RESOURCE_NOT_FOUND");
            expect(softly, "unlink NONMEM", world.wsmember2().browser().delete(unlinkPath), 404, "RESOURCE_NOT_FOUND");
            expect(softly, "unlink VIEWER", world.viewer1().browser().delete(unlinkPath), 403, "ACCESS_DENIED");
            softly.assertThat(linkCount(task)).as("거부된 해제 뒤 연결 그대로").isEqualTo(1);
            expect(softly, "unlink " + actor.displayName(), actor.browser().delete(unlinkPath), 204, null);
        }
        softly.assertAll();
    }

    // ── M-34: 목록 = 읽기 권한 ────────────────────────────────────────────────────

    /** 목록 — 프로젝트를 읽을 수 있으면(VIEWER 포함) 200, NONMEM·OTHER 는 무작위 프로젝트 ID 와 같은 404, ANON 401. */
    @Test
    @Tag("M-34")
    void anyProjectRoleCanListMilestones() {
        ProjectWorld world = ProjectWorld.create(api, "msalist");
        String milestone = createMilestone(world.manager1(), world.p1(), "secret-목록", "2026-12-01");
        for (RegisteredUser reader : List.of(world.viewer1(), world.pmember1(), world.manager1(), world.admin1(),
                world.owner1())) {
            assertThat(MilestoneApi.active(reader, world.p1())).extracting(item -> item.get("id"))
                    .as(reader.displayName()).containsExactly(milestone);
        }
        String randomPath = milestonesPath(UUID.randomUUID().toString());
        for (RegisteredUser stranger : List.of(world.wsmember2(), world.outsider())) {
            for (String query : List.of("", "?archived=true")) {
                ApiResponse hidden = stranger.browser().get(milestonesPath(world.p1()) + query);
                ApiResponse absent = stranger.browser().get(randomPath + query);
                hidden.expectProblem(404, "RESOURCE_NOT_FOUND");
                assertThat(hidden.problemWithoutTraceAndInstance()).isEqualTo(absent.problemWithoutTraceAndInstance());
                assertThat(hidden.body()).doesNotContain("secret");
            }
        }
        api.anonymous().get(milestonesPath(world.p1())).expectProblem(401, "AUTHENTICATION_REQUIRED");
    }

    // ── 경로에 프로젝트가 없는 엔드포인트의 존재 은닉 ───────────────────────────────────────

    /**
     * {@code /milestones/{id}} 쓰기 5종 × 대상 상태(활성·보관된 마일스톤, 보관된 프로젝트의 활성·보관 마일스톤, Task·프로젝트 ID) ×
     * OTHER·NONMEM → 무작위 UUID 와 필드 단위로 같은 404, 이름이 본문에 없다. 해제는 경로의 Task 부분도(연결된 Task·다른 프로젝트 Task·
     * 무작위) 바꿔 본다. 읽을 수 있는 VIEWER 는 대상 상태와 무관하게 403 이 먼저, MEMBER 는 MANAGER 전용 3종에 403·연결·해제에서 보관된
     * 프로젝트면 409, MANAGER 는 보관된 프로젝트에서 409 {@code PROJECT_ARCHIVED} 가 마일스톤 상태보다 먼저다. DB 는 그대로다.
     */
    @Test
    @Tag("TS-01")
    void pathlessMilestoneEndpointsHideEveryTargetStateExactlyLikeRandomIds() {
        ProjectWorld world = ProjectWorld.create(api, "msaidor");
        String active = createMilestone(world.manager1(), world.p1(), "secret-활성", "2026-12-01");
        String archived = createMilestone(world.manager1(), world.p1(), "secret-보관", "2026-12-02");
        String linkedTask = TaskApi.createTask(world.pmember1(), world.p1(), "secret-연결 Task");
        String looseTask = TaskApi.createTask(world.pmember1(), world.p1(), "secret-연결 안 된 Task");
        MilestoneApi.link(world.pmember1(), active, linkedTask).expectStatus(200);
        MilestoneApi.link(world.pmember1(), archived, looseTask).expectStatus(200);
        MilestoneApi.archive(world.manager1(), world.p1(), archived).expectStatus(200);

        String closed = ProjectWorld.createProject(world.manager1(), world.w1(), "secret-보관 프로젝트");
        ProjectWorld.addProjectMember(world.manager1(), closed, world.pmember1(), "MEMBER");
        ProjectWorld.addProjectMember(world.manager1(), closed, world.viewer1(), "VIEWER");
        String closedActive = createMilestone(world.manager1(), closed, "secret-보관 프로젝트 활성", "2026-12-03");
        String closedArchived = createMilestone(world.manager1(), closed, "secret-보관 프로젝트 보관", "2026-12-04");
        String closedTask = TaskApi.createTask(world.manager1(), closed, "secret-보관 프로젝트 Task");
        MilestoneApi.link(world.manager1(), closedActive, closedTask).expectStatus(200);
        MilestoneApi.archive(world.manager1(), closed, closedArchived).expectStatus(200);
        world.manager1().browser().post("/api/v1/projects/" + closed + "/archive", Map.of("version", 0))
                .expectStatus(200);

        record Target(String label, String id, String project) {
        }
        List<Target> milestones = List.of(new Target("활성 마일스톤", active, world.p1()),
                new Target("보관된 마일스톤", archived, world.p1()),
                new Target("보관 프로젝트의 마일스톤", closedActive, closed),
                new Target("보관 프로젝트의 보관 마일스톤", closedArchived, closed));
        List<Target> probes = new ArrayList<>(milestones);
        probes.add(new Target("Task ID", linkedTask, world.p1()));
        probes.add(new Target("프로젝트 ID", world.p1(), world.p1()));

        record Write(String operationId, HttpMethod method, Function<String, String> path, Object body,
                boolean managerOnly) {
        }
        List<Write> writes = List.of(
                new Write("updateMilestone", HttpMethod.PATCH, id -> milestonePath(id), Map.of("version", 0, "name", "x"),
                        true),
                new Write("archiveMilestone", HttpMethod.POST, id -> milestonePath(id) + "/archive", Map.of("version", 0),
                        true),
                new Write("restoreMilestone", HttpMethod.POST, id -> milestonePath(id) + "/restore", Map.of("version", 0),
                        true),
                new Write("linkMilestoneTasks", HttpMethod.POST, id -> tasksPath(id),
                        Map.of("taskIds", List.of(looseTask)), false),
                new Write("unlinkMilestoneTask", HttpMethod.DELETE, id -> taskPath(id, linkedTask), null, false));
        Map<String, Object> before = snapshot(world.p1(), closed);

        SoftAssertions softly = new SoftAssertions();
        for (Write write : writes) {
            String random = UUID.randomUUID().toString();
            for (RegisteredUser stranger : List.of(world.outsider(), world.wsmember2())) {
                Client browser = stranger.browser();
                ApiResponse absent = browser.perform(write.method(), write.path().apply(random), write.body());
                softly.assertThat(absent.status()).as("%s × 무작위", write.operationId()).isEqualTo(404);
                for (Target target : probes) {
                    String cell = write.operationId() + " × " + stranger.displayName() + " × " + target.label();
                    ApiResponse response = browser.perform(write.method(), write.path().apply(target.id()), write.body());
                    softly.assertThat(response.status()).as("%s — %s", cell, response.body()).isEqualTo(404);
                    softly.assertThat(response.problemWithoutTraceAndInstance()).as("%s — 무작위 UUID 와 같은 problem", cell)
                            .isEqualTo(absent.problemWithoutTraceAndInstance());
                    softly.assertThat(response.body()).as(cell).doesNotContain("secret");
                }
            }
            for (Target target : milestones) {
                boolean closedProject = target.project().equals(closed);
                ApiResponse viewer = world.viewer1().browser().perform(write.method(), write.path().apply(target.id()),
                        write.body());
                softly.assertThat(viewer.code()).as("%s × VIEWER × %s — 역할이 먼저", write.operationId(), target.label())
                        .isEqualTo("ACCESS_DENIED");
                // MEMBER 는 MANAGER 전용 3종에 403, 연결·해제는 보관된 프로젝트에서만 본다(활성 프로젝트에서는 실제로 성공하므로)
                if (write.managerOnly() || closedProject) {
                    ApiResponse member = world.pmember1().browser().perform(write.method(),
                            write.path().apply(target.id()), write.body());
                    softly.assertThat(member.code()).as("%s × MEMBER × %s", write.operationId(), target.label())
                            .isEqualTo(write.managerOnly() ? "ACCESS_DENIED" : "PROJECT_ARCHIVED");
                }
                if (closedProject) {
                    for (RegisteredUser manager : List.of(world.manager1(), world.owner1())) {
                        ApiResponse response = manager.browser().perform(write.method(),
                                write.path().apply(target.id()), write.body());
                        softly.assertThat(response.code()).as("%s × %s × %s — 바깥(프로젝트)부터", write.operationId(),
                                manager.displayName(), target.label()).isEqualTo("PROJECT_ARCHIVED");
                    }
                }
            }
        }
        // 해제 경로의 Task 부분 — 비구성원에게는 Task 가 무엇이든(연결됨·다른 프로젝트·무작위) 같은 404
        String foreignTask = TaskApi.createTask(world.outsider(), ProjectWorld.createProject(world.outsider(),
                world.w2(), "secret-남의 프로젝트"), "secret-남의 Task");
        for (RegisteredUser stranger : List.of(world.outsider(), world.wsmember2())) {
            ApiResponse absent = stranger.browser().delete(taskPath(UUID.randomUUID().toString(),
                    UUID.randomUUID().toString()));
            for (String task : List.of(linkedTask, closedTask, foreignTask, UUID.randomUUID().toString())) {
                for (String milestone : List.of(active, closedActive)) {
                    ApiResponse response = stranger.browser().delete(taskPath(milestone, task));
                    softly.assertThat(response.problemWithoutTraceAndInstance())
                            .as("unlink %s × %s × %s", stranger.displayName(), milestone, task)
                            .isEqualTo(absent.problemWithoutTraceAndInstance());
                }
            }
        }
        softly.assertAll();
        assertThat(snapshot(world.p1(), closed)).as("거부된 요청으로 바뀐 것 없음").isEqualTo(before);
    }

    // ── 권한 변경 즉시 반영·CSRF ───────────────────────────────────────────────────

    /** 역할이 바뀌면 같은 세션의 다음 요청부터 새 권한(§6.1 규칙 5) — MEMBER → VIEWER 강등 직후 연결 403. */
    @Test
    void aDemotionTakesEffectOnTheNextRequest() {
        ProjectWorld world = ProjectWorld.create(api, "msademote");
        String milestone = createMilestone(world.manager1(), world.p1(), "강등", "2026-12-01");
        String first = TaskApi.createTask(world.pmember1(), world.p1(), "첫째");
        String second = TaskApi.createTask(world.pmember1(), world.p1(), "둘째");
        MilestoneApi.link(world.pmember1(), milestone, first).expectStatus(200);
        long version = ProjectWorld.memberVersion(world.manager1(), world.p1(), world.pmember1().id());
        world.manager1().browser().patch("/api/v1/projects/" + world.p1() + "/members/" + world.pmember1().id(),
                Map.of("role", "VIEWER", "version", version)).expectStatus(200);
        MilestoneApi.link(world.pmember1(), milestone, second).expectProblem(403, "ACCESS_DENIED");
        MilestoneApi.unlink(world.pmember1(), milestone, first).expectProblem(403, "ACCESS_DENIED");
        assertThat(linkCount(first)).isEqualTo(1);
        assertThat(linkCount(second)).isZero();
    }

    /** CSRF — 토큰 헤더 없는 쓰기는 403 CSRF_INVALID 이고 아무것도 바뀌지 않는다(D-012·D-012a). 같은 요청에 헤더가 있으면 성공한다. */
    @Test
    void writesWithoutTheCsrfHeaderAreRejected() {
        ProjectWorld world = ProjectWorld.create(api, "msacsrf");
        String milestone = createMilestone(world.manager1(), world.p1(), "CSRF", "2026-12-01");
        String task = TaskApi.createTask(world.pmember1(), world.p1(), "CSRF Task");
        Client forged = world.manager1().browser().withoutCsrfHeader();
        forged.post(milestonesPath(world.p1()), Map.of("name", "위조", "dueDate", "2026-12-01"))
                .expectProblem(403, "CSRF_INVALID");
        forged.patch(milestonePath(milestone), Map.of("version", 0, "name", "위조")).expectProblem(403, "CSRF_INVALID");
        forged.post(milestonePath(milestone) + "/archive", Map.of("version", 0)).expectProblem(403, "CSRF_INVALID");
        forged.post(milestonePath(milestone) + "/restore", Map.of("version", 0)).expectProblem(403, "CSRF_INVALID");
        forged.post(tasksPath(milestone), Map.of("taskIds", List.of(task))).expectProblem(403, "CSRF_INVALID");
        forged.delete(taskPath(milestone, task)).expectProblem(403, "CSRF_INVALID");
        assertThat(MilestoneApi.active(world.manager1(), world.p1())).singleElement()
                .satisfies(item -> assertThat(item).containsEntry("name", "CSRF").containsEntry("version", 0));
        assertThat(linkCount(task)).isZero();
        MilestoneApi.link(world.manager1(), milestone, task).expectStatus(200);
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────

    private static void expect(SoftAssertions softly, String label, ApiResponse response, int status, String code) {
        softly.assertThat(response.status()).as("%s — %s", label, response.body()).isEqualTo(status);
        if (code != null) {
            softly.assertThat(response.code()).as(label).isEqualTo(code);
        }
    }

    private long linkCount(String taskId) {
        return jdbc.sql("SELECT COUNT(*) FROM milestone_tasks WHERE task_id = :t").param("t", UUID.fromString(taskId))
                .query(Long.class).single();
    }

    /** 두 프로젝트의 마일스톤·연결·마일스톤 활동 이력 — 거부된 요청 전후 비교용. */
    private Map<String, Object> snapshot(String... projects) {
        Map<String, Object> state = new LinkedHashMap<>();
        for (String project : projects) {
            UUID id = UUID.fromString(project);
            state.put(project + ".milestones", jdbc.sql("""
                    SELECT id, name, status, archived_at, version, updated_at FROM milestones WHERE project_id = :p ORDER BY id
                    """).param("p", id).query().listOfRows().toString());
            state.put(project + ".links", jdbc.sql("""
                    SELECT task_id, milestone_id FROM milestone_tasks WHERE project_id = :p ORDER BY task_id
                    """).param("p", id).query().listOfRows().toString());
            state.put(project + ".activities", jdbc.sql("""
                    SELECT COUNT(*) FROM task_activities WHERE project_id = :p AND field = 'MILESTONE'
                    """).param("p", id).query(Long.class).single());
        }
        return state;
    }
}
