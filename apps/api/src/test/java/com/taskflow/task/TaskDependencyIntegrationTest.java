package com.taskflow.task;

import static com.taskflow.support.api.ProjectWorld.createProject;
import static com.taskflow.support.api.TaskApi.addDependency;
import static com.taskflow.support.api.TaskApi.createTask;
import static com.taskflow.support.api.TaskApi.dependencies;
import static com.taskflow.support.api.TaskApi.dependenciesPath;
import static com.taskflow.support.api.TaskApi.dependency;
import static com.taskflow.support.api.TaskApi.dependencyPath;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.domain.IdGenerator;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.TaskTreeFixture;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.task.application.port.TaskDependencyRepository;
import com.taskflow.task.domain.DependencyType;
import com.taskflow.task.domain.TaskDependency;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Task 의존성 (계약 {@code listTaskDependencies}·{@code addTaskDependency}·{@code removeTaskDependency}, D-022·D-049·D-064,
 * ADR-009 §3, 테스트 전략 TS-08·L-14·M-13·M-14, AC-105~AC-110·AC-113). 잠금·경쟁은 {@code TaskDependencyLockIntegrationTest}.
 *
 * <p>판정 순서(추가): 400 → 404(경로 Task) → 403 → 409 {@code PROJECT_ARCHIVED} → 409 {@code TASK_ARCHIVED}(경로) → 422
 * {@code TASK_NOT_IN_PROJECT} → 409 {@code TASK_ARCHIVED}(선행) → 409 {@code DEPENDENCY_ALREADY_EXISTS} → 422 {@code DEPENDENCY_CYCLE}
 * (순환·자기 참조·조상–자손 간선 — D-131) → 422 {@code LIMIT_EXCEEDED}. 422 끼리는 <b>순환이 상한보다 먼저</b>(계약이 정하지 않은 순서 — 여기서 고정한다).
 */
@Tag("TS-08")
class TaskDependencyIntegrationTest extends IntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TaskDependencyRepository repository;

    @Autowired
    IdGenerator ids;

    private TestApi api;

    @BeforeEach
    void setUp() {
        api = new TestApi(mockMvc);
    }

    // ── 추가 ─────────────────────────────────────────────────────────────────────

    /**
     * AC-105: 경로의 Task(B)가 후행, 본문의 A 가 선행 — 201 과 계약 {@code TaskDependency}, 두 Task 의 의존성 목록과 타임라인에 나타난다.
     * 두 Task 모두 활동 이력 {@code DEPENDENCY_ADDED}(payload 의 {@code role} = 상대의 역할), Task 행의 {@code version}·
     * {@code updatedAt} 은 그대로(D-064 — 증분 연산). {@code type} 생략 = FINISH_TO_START.
     */
    @Test
    @Tag("AC-105")
    void addingADependencyLinksBothTasksWithoutTouchingTheTaskRows() {
        ProjectWorld world = ProjectWorld.create(api, "depadd");
        String a = createTask(world.pmember1(), world.p1(), "선행 A");
        String b = createTask(world.pmember1(), world.p1(), "후행 B");
        Map<String, Object> aBefore = TaskApi.get(world.pmember1(), a).jsonMap();
        Map<String, Object> bBefore = TaskApi.get(world.pmember1(), b).jsonMap();

        ApiResponse created = addDependency(world.pmember1(), b, a).expectStatus(201);
        assertThat(created.jsonMap()).containsEntry("type", "FINISH_TO_START").containsEntry("predecessorTaskId", a)
                .containsEntry("successorTaskId", b).containsEntry("scheduleConflict", false);
        assertThat(created.<Map<String, Object>>json("$.predecessor")).containsEntry("id", a)
                .containsEntry("title", "선행 A").containsEntry("statusCategory", "NOT_STARTED")
                .containsEntry("archived", false);
        assertThat(created.<String>json("$.successor.id")).isEqualTo(b);
        String dependencyId = created.json("$.id");

        assertThat(dependencies(world.viewer1(), b).<List<String>>json("$.predecessors[*].id"))
                .containsExactly(dependencyId);
        assertThat(dependencies(world.viewer1(), b).<List<Object>>json("$.successors")).isEmpty();
        assertThat(dependencies(world.viewer1(), a).<List<String>>json("$.successors[*].id"))
                .containsExactly(dependencyId);
        assertThat(TaskApi.timeline(world.viewer1(), world.p1()).<List<String>>json("$.dependencies[*].id"))
                .containsExactly(dependencyId);

        assertThat(TaskApi.get(world.pmember1(), a).jsonMap()).as("Task 행 불변 — version·updatedAt(D-064)")
                .isEqualTo(aBefore);
        assertThat(TaskApi.get(world.pmember1(), b).jsonMap()).isEqualTo(bBefore);

        assertDependencyActivity(b, "DEPENDENCY_ADDED", dependencyId, "PREDECESSOR", a, "선행 A", world.pmember1());
        assertDependencyActivity(a, "DEPENDENCY_ADDED", dependencyId, "SUCCESSOR", b, "후행 B", world.pmember1());
    }

    /** {@code type} 은 FINISH_TO_START 만, 명시적 null·다른 값은 400. 본문에 {@code version} 을 넣으면 400 {@code UNKNOWN_FIELD}. */
    @Test
    void theRequestBodyIsStrict() {
        ProjectWorld world = ProjectWorld.create(api, "depbody");
        String a = createTask(world.pmember1(), world.p1(), "A");
        String b = createTask(world.pmember1(), world.p1(), "B");
        RegisteredUser actor = world.pmember1();
        String path = dependenciesPath(b);

        assertField(actor.browser().post(path, Map.of("predecessorTaskId", a, "version", 0)), "version",
                "UNKNOWN_FIELD");
        assertField(actor.browser().post(path, Map.of()), "predecessorTaskId", "REQUIRED");
        Map<String, Object> nullType = new HashMap<>();
        nullType.put("predecessorTaskId", a);
        nullType.put("type", null);
        assertField(actor.browser().post(path, nullType), "type", "REQUIRED");
        assertField(actor.browser().post(path, Map.of("predecessorTaskId", a, "type", "START_TO_START")), "type",
                "INVALID_VALUE");
        assertField(actor.browser().post(path, Map.of("predecessorTaskId", "not-a-uuid")), "predecessorTaskId",
                "INVALID_FORMAT");
        actor.browser().post(path, "{").expectProblem(400, "MALFORMED_REQUEST");
        assertThat(dependencyCount(world.p1Id())).isZero();

        actor.browser().post(path, Map.of("predecessorTaskId", a, "type", "FINISH_TO_START")).expectStatus(201);
    }

    /** AC-106: A→B, B→C 에서 C→A · A→A 는 422 {@code DEPENDENCY_CYCLE}, 의존성 수 2 그대로 · 이력 없음. */
    @Test
    @Tag("AC-106")
    void cyclesAndSelfReferencesAreRejected() {
        ProjectWorld world = ProjectWorld.create(api, "depcycle");
        RegisteredUser actor = world.pmember1();
        String a = createTask(actor, world.p1(), "A");
        String b = createTask(actor, world.p1(), "B");
        String c = createTask(actor, world.p1(), "C");
        dependency(actor, a, b);
        dependency(actor, b, c);
        long activities = activityCount(world.p1Id());

        addDependency(actor, a, c).expectProblem(422, "DEPENDENCY_CYCLE");
        addDependency(actor, a, a).expectProblem(422, "DEPENDENCY_CYCLE");
        // B→A — 이미 있는 A→B 의 반대 방향은 2-순환
        addDependency(actor, a, b).expectProblem(422, "DEPENDENCY_CYCLE");
        assertThat(dependencyCount(world.p1Id())).isEqualTo(2);
        assertThat(activityCount(world.p1Id())).as("거부된 요청은 이력을 남기지 않는다").isEqualTo(activities);
    }

    /**
     * AC-385(a) (WBS-03 — D-131 계층 규칙): 트리 root → mid → leaf → deep(앞 둘은 API, 뒤 둘은 SQL 픽스처 — 앱 규칙은 WBS-04 전 깊이 1)
     * 에서 Task 와 그 조상·자손 사이의 간선은 방향과 상관없이 422 {@code DEPENDENCY_CYCLE} — 부모–자식(이웃 단계)도, 여러 단계 떨어진
     * 조상–자손(root ↔ deep)도. 거부는 의존성·이력을 남기지 않는다. 같은 트리 안이라도 조상–자손이 아닌 형제·사촌 사이는 201.
     */
    @Test
    @Tag("AC-385")
    void anEdgeBetweenATaskAndItsAncestorOrDescendantIsACycleInEitherDirection() {
        ProjectWorld world = ProjectWorld.create(api, "dephier");
        RegisteredUser actor = world.pmember1();
        String root = createTask(actor, world.p1(), "root");
        String mid = TaskApi.createSubtask(actor, world.p1(), root, "mid");
        String sibling = TaskApi.createSubtask(actor, world.p1(), root, "mid 의 형제");
        String leaf = createTask(actor, world.p1(), "leaf");
        String deep = createTask(actor, world.p1(), "deep");
        String cousin = createTask(actor, world.p1(), "leaf 의 사촌");
        TaskTreeFixture.reparent(jdbc, leaf, mid);
        TaskTreeFixture.reparent(jdbc, deep, leaf);
        TaskTreeFixture.reparent(jdbc, cousin, sibling);
        long activities = activityCount(world.p1Id());

        List<String[]> related = List.of(new String[] {root, mid}, new String[] {mid, leaf}, new String[] {leaf, deep},
                new String[] {root, leaf}, new String[] {root, deep}, new String[] {mid, deep});
        for (String[] pair : related) {
            String ancestor = pair[0];
            String descendant = pair[1];
            addDependency(actor, descendant, ancestor).expectProblem(422, "DEPENDENCY_CYCLE"); // 조상 → 자손
            addDependency(actor, ancestor, descendant).expectProblem(422, "DEPENDENCY_CYCLE"); // 자손 → 조상
        }
        assertThat(dependencyCount(world.p1Id())).as("거부는 간선을 만들지 않는다").isZero();
        assertThat(activityCount(world.p1Id())).as("거부는 이력을 남기지 않는다").isEqualTo(activities);

        addDependency(actor, sibling, mid).expectStatus(201); // 형제
        addDependency(actor, deep, cousin).expectStatus(201); // 사촌(깊이 다름)
        assertThat(dependencyCount(world.p1Id())).isEqualTo(2);
    }

    /**
     * AC-385(a): 서로 관계없는 두 요약(하위가 있는 Task) 사이의 의존성은 201 — 계층 규칙은 조상–자손만 막는다(요약에도 의존성을 건다,
     * D-131). 판정 순서: V11 전에 만든 부모–자식 간선(지우지 않고 남는다 — SQL 로 넣어 재현)과 같은 쌍은 409
     * {@code DEPENDENCY_ALREADY_EXISTS} 가 계층 규칙보다 먼저다.
     */
    @Test
    @Tag("AC-385")
    void summariesThatAreNotRelatedCanDependOnEachOtherAndALegacyParentEdgeStaysAndIsADuplicateFirst() {
        ProjectWorld world = ProjectWorld.create(api, "depsummary");
        RegisteredUser actor = world.pmember1();
        String first = createTask(actor, world.p1(), "요약 1");
        TaskApi.createSubtask(actor, world.p1(), first, "요약 1 의 하위");
        String second = createTask(actor, world.p1(), "요약 2");
        String secondChild = TaskApi.createSubtask(actor, world.p1(), second, "요약 2 의 하위");

        ApiResponse created = addDependency(actor, second, first).expectStatus(201);
        assertThat(created.jsonMap()).containsEntry("predecessorTaskId", first).containsEntry("successorTaskId", second);

        repository.insert(new TaskDependency(ids.newId(), world.p1Id(), UUID.fromString(second),
                UUID.fromString(secondChild), DependencyType.FINISH_TO_START, actor.id(),
                Instant.parse("2026-11-20T03:00:00Z"))); // V11 전 부모 → 하위 간선(그때는 허용)
        addDependency(actor, secondChild, second).expectProblem(409, "DEPENDENCY_ALREADY_EXISTS");
        addDependency(actor, second, secondChild).expectProblem(422, "DEPENDENCY_CYCLE");
        assertThat(dependencies(actor, secondChild).<List<String>>json("$.predecessors[*].predecessorTaskId"))
                .as("옛 간선은 남는다").containsExactly(second);
        assertThat(dependencyCount(world.p1Id())).isEqualTo(2);
    }

    /** TS-08: 다이아몬드(A→B, A→C, B→D, C→D)는 순환이 아니다 — 넷 다 201. */
    @Test
    void aDiamondIsAllowed() {
        ProjectWorld world = ProjectWorld.create(api, "depdiamond");
        RegisteredUser actor = world.pmember1();
        String a = createTask(actor, world.p1(), "A");
        String b = createTask(actor, world.p1(), "B");
        String c = createTask(actor, world.p1(), "C");
        String d = createTask(actor, world.p1(), "D");
        dependency(actor, a, b);
        dependency(actor, a, c);
        dependency(actor, b, d);
        dependency(actor, c, d);
        assertThat(dependencyCount(world.p1Id())).isEqualTo(4);
        assertThat(dependencies(actor, d).<List<String>>json("$.predecessors[*].predecessorTaskId"))
                .containsExactlyInAnyOrder(b, c);
    }

    /**
     * TS-08: 보관된 Task 를 지나는 순환도 막는다 — A→B, B→C 를 만든 뒤 B 를 보관하고 C→A 를 추가하면 422(그래프에 보관된 Task 의 간선이
     * 있다 — 허용하면 B 를 복원하는 순간 순환이 생긴다, ADR-009 §3.2). 복원한 뒤에도 그래프는 비순환이다.
     */
    @Test
    void aCycleThroughAnArchivedTaskIsStillACycle() {
        ProjectWorld world = ProjectWorld.create(api, "deparchcycle");
        RegisteredUser actor = world.pmember1();
        String a = createTask(actor, world.p1(), "A");
        String b = createTask(actor, world.p1(), "B");
        String c = createTask(actor, world.p1(), "C");
        dependency(actor, a, b);
        dependency(actor, b, c);
        TaskApi.archive(actor, b).expectStatus(200);

        addDependency(actor, a, c).expectProblem(422, "DEPENDENCY_CYCLE");
        TaskApi.restore(actor, b).expectStatus(200);
        assertThat(dependencyCount(world.p1Id())).isEqualTo(2);
    }

    /**
     * AC-108: 같은 쌍 재등록 409 {@code DEPENDENCY_ALREADY_EXISTS} · 다른 프로젝트(같은 사용자가 읽을 수 있음)·다른 워크스페이스·없는
     * UUID 의 선행 Task 는 같은 본문의 422 {@code TASK_NOT_IN_PROJECT}(존재 은닉) · 보관된 선행 409 {@code TASK_ARCHIVED}.
     */
    @Test
    @Tag("AC-108")
    void duplicatesForeignAndArchivedPredecessorsAreRejected() {
        ProjectWorld world = ProjectWorld.create(api, "depref");
        RegisteredUser actor = world.pmember1();
        String a = createTask(actor, world.p1(), "A");
        String b = createTask(actor, world.p1(), "B");
        String z = createTask(actor, world.p1(), "보관 Z");
        TaskApi.archive(actor, z).expectStatus(200);
        dependency(actor, a, b);
        String p2 = createProject(world.manager1(), world.w1(), "depref P2");
        ProjectWorld.addProjectMember(world.manager1(), p2, actor, "MEMBER");
        String x = createTask(actor, p2, "다른 프로젝트 X");
        String foreign = createTask(world.outsider(), ProjectWorld.createProject(world.outsider(), world.w2(), "W2 P"),
                "다른 워크스페이스");

        addDependency(actor, b, a).expectProblem(409, "DEPENDENCY_ALREADY_EXISTS");
        Map<String, Object> missing = addDependency(actor, b, UUID.randomUUID().toString())
                .expectProblem(422, "TASK_NOT_IN_PROJECT").problemWithoutTraceAndInstance();
        assertThat(addDependency(actor, b, x).expectProblem(422, "TASK_NOT_IN_PROJECT")
                .problemWithoutTraceAndInstance()).as("다른 프로젝트 = 없는 ID 와 같은 본문").isEqualTo(missing);
        assertThat(addDependency(actor, b, foreign).expectProblem(422, "TASK_NOT_IN_PROJECT")
                .problemWithoutTraceAndInstance()).as("다른 워크스페이스 = 없는 ID 와 같은 본문").isEqualTo(missing);
        addDependency(actor, b, z).expectProblem(409, "TASK_ARCHIVED");
        addDependency(actor, z, a).expectProblem(409, "TASK_ARCHIVED");
        assertThat(dependencyCount(world.p1Id())).isEqualTo(1);
    }

    /**
     * 같은 쌍의 최후 방어선 — 프로젝트 행 잠금 뒤 판정을 지나친 INSERT(정상 경로에서는 오지 않는다)도 500 이 아니라 409 다
     * ({@code uq_task_dependencies__predecessor_task_id_successor_task_id} → {@code DEPENDENCY_ALREADY_EXISTS}).
     */
    @Test
    void aDuplicatePairThatReachesTheDatabaseIsStillAConflict() {
        ProjectWorld world = ProjectWorld.create(api, "depunique");
        String a = createTask(world.pmember1(), world.p1(), "A");
        String b = createTask(world.pmember1(), world.p1(), "B");
        dependency(world.pmember1(), a, b);
        TaskDependency again = new TaskDependency(ids.newId(), world.p1Id(), UUID.fromString(a), UUID.fromString(b),
                DependencyType.FINISH_TO_START, world.pmember1().id(), Instant.parse("2026-10-25T03:00:00Z"));

        Assertions.assertThatThrownBy(() -> repository.insert(again)).isInstanceOfSatisfying(DomainException.class,
                e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.DEPENDENCY_ALREADY_EXISTS));
        assertThat(dependencyCount(world.p1Id())).isEqualTo(1);
    }

    /** AC-110: 일정이 어긋나도 만들고(201, {@code scheduleConflict=true}), 날짜는 그대로(자동 조정 없음). 같은 날 이어 시작은 충돌 아님. */
    @Test
    @Tag("AC-110")
    void conflictingSchedulesAreAllowedAndFlagged() {
        ProjectWorld world = ProjectWorld.create(api, "depsched");
        RegisteredUser actor = world.pmember1();
        String a = createTask(actor, world.p1(), "A", Map.of("startDate", "2026-10-26", "dueDate", "2026-11-10"))
                .json("$.id");
        String b = createTask(actor, world.p1(), "B", Map.of("startDate", "2026-11-05", "dueDate", "2026-11-20"))
                .json("$.id");
        String c = createTask(actor, world.p1(), "C", Map.of("startDate", "2026-11-10")).json("$.id");
        String d = createTask(actor, world.p1(), "D");

        assertThat(addDependency(actor, b, a).expectStatus(201).<Boolean>json("$.scheduleConflict")).isTrue();
        assertThat(addDependency(actor, c, a).expectStatus(201).<Boolean>json("$.scheduleConflict"))
                .as("같은 날 시작").isFalse();
        assertThat(addDependency(actor, d, a).expectStatus(201).<Boolean>json("$.scheduleConflict"))
                .as("후행 시작일 없음").isFalse();
        assertThat(TaskApi.get(actor, b).<String>json("$.startDate")).isEqualTo("2026-11-05");
        assertThat(TaskApi.get(actor, a).<String>json("$.dueDate")).isEqualTo("2026-11-10");
        assertThat(dependencies(actor, a).<List<Boolean>>json("$.successors[*].scheduleConflict"))
                .containsExactly(true, false, false);
    }

    // ── 목록 ─────────────────────────────────────────────────────────────────────

    /**
     * 목록 — 선행(이 Task 가 기다리는 것)과 후행, 생성 순. 보관된 상대도 포함({@code archived=true}), {@code scheduleConflict} 는 두 날짜만
     * 본다(보관 여부와 무관 — D-064). 보관된 Task 의 목록도 읽힌다.
     */
    @Test
    void theListShowsBothDirectionsIncludingArchivedCounterparts() {
        ProjectWorld world = ProjectWorld.create(api, "deplist");
        RegisteredUser actor = world.pmember1();
        String hub = createTask(actor, world.p1(), "허브", Map.of("startDate", "2026-11-01")).json("$.id");
        String p1 = createTask(actor, world.p1(), "선행 1", Map.of("dueDate", "2026-11-05")).json("$.id");
        String p2 = createTask(actor, world.p1(), "선행 2");
        String s1 = createTask(actor, world.p1(), "후행 1");
        String d1 = dependency(actor, p1, hub);
        String d2 = dependency(actor, p2, hub);
        String d3 = dependency(actor, hub, s1);
        TaskApi.archive(actor, p1).expectStatus(200);

        ApiResponse list = dependencies(world.viewer1(), hub);
        assertThat(list.<List<String>>json("$.predecessors[*].id")).containsExactly(d1, d2);
        assertThat(list.<List<String>>json("$.successors[*].id")).containsExactly(d3);
        assertThat(list.<List<Boolean>>json("$.predecessors[*].predecessor.archived")).containsExactly(true, false);
        assertThat(list.<List<Boolean>>json("$.predecessors[*].scheduleConflict"))
                .as("보관된 상대여도 날짜로만 판정").containsExactly(true, false);
        assertThat(dependencies(world.viewer1(), p1).<List<String>>json("$.successors[*].id"))
                .as("보관된 Task 의 목록").containsExactly(d1);
        assertThat(dependencies(world.viewer1(), createTask(actor, world.p1(), "외톨이")).jsonMap())
                .isEqualTo(Map.of("predecessors", List.of(), "successors", List.of()));
    }

    // ── 삭제 ─────────────────────────────────────────────────────────────────────

    /**
     * AC-109: 경로 Task 가 선행이든 후행이든 그 의존성이면 204 · 다른 Task 의 의존성 ID 는 404(없는 ID 와 같은 본문 — IDOR 은닉). 두 Task
     * 에 {@code DEPENDENCY_REMOVED}(old 에 payload), Task 행 불변. 이미 지운 것을 다시 지우면 404.
     */
    @Test
    @Tag("AC-109")
    void removingADependencyFromEitherEnd() {
        ProjectWorld world = ProjectWorld.create(api, "depremove");
        RegisteredUser actor = world.pmember1();
        String a = createTask(actor, world.p1(), "A");
        String b = createTask(actor, world.p1(), "B");
        String c = createTask(actor, world.p1(), "C");
        String e = createTask(actor, world.p1(), "E");
        String d1 = dependency(actor, a, b);
        String d2 = dependency(actor, c, e);
        String d3 = dependency(actor, a, c);
        Map<String, Object> aBefore = TaskApi.get(actor, a).jsonMap();

        Map<String, Object> random = actor.browser().delete(dependencyPath(b, UUID.randomUUID().toString()))
                .expectProblem(404, "RESOURCE_NOT_FOUND").problemWithoutTraceAndInstance();
        assertThat(actor.browser().delete(dependencyPath(b, d2)).expectProblem(404, "RESOURCE_NOT_FOUND")
                .problemWithoutTraceAndInstance()).as("다른 Task 의 의존성 = 없는 ID").isEqualTo(random);
        actor.browser().delete(dependencyPath(b, d1)).expectStatus(204);
        actor.browser().delete(dependencyPath(a, d3)).expectStatus(204);
        actor.browser().delete(dependencyPath(b, d1)).expectProblem(404, "RESOURCE_NOT_FOUND");

        assertThat(dependencies(actor, a).<List<Object>>json("$.successors")).isEmpty();
        assertThat(dependencies(actor, c).<List<String>>json("$.successors[*].id")).containsExactly(d2);
        assertThat(TaskApi.get(actor, a).jsonMap()).as("Task 행 불변(D-064)").isEqualTo(aBefore);
        assertDependencyActivity(b, "DEPENDENCY_REMOVED", d1, "PREDECESSOR", a, "A", actor);
        assertDependencyActivity(a, "DEPENDENCY_REMOVED", d1, "SUCCESSOR", b, "B", actor);
    }

    // ── 보관 (TS-12) ────────────────────────────────────────────────────────────────

    /**
     * 보관된 Task 가 끼면 추가·삭제 409 {@code TASK_ARCHIVED}, 보관된 프로젝트면 409 {@code PROJECT_ARCHIVED}(바깥이 먼저 — README
     * §2.2). 읽기는 된다. 거부된 요청은 아무것도 바꾸지 않는다.
     */
    @Test
    @Tag("TS-12")
    void archivedTasksAndProjectsAreReadOnly() {
        ProjectWorld world = ProjectWorld.create(api, "deparch");
        RegisteredUser actor = world.pmember1();
        String a = createTask(actor, world.p1(), "A");
        String b = createTask(actor, world.p1(), "B");
        String c = createTask(actor, world.p1(), "C");
        String ab = dependency(actor, a, b);
        TaskApi.archive(actor, b).expectStatus(200);

        actor.browser().delete(dependencyPath(a, ab)).expectProblem(409, "TASK_ARCHIVED");
        actor.browser().delete(dependencyPath(b, ab)).expectProblem(409, "TASK_ARCHIVED");
        addDependency(actor, b, c).expectProblem(409, "TASK_ARCHIVED");
        // 경로 Task 보관(409)이 선행 없음(422)보다 먼저
        addDependency(actor, b, UUID.randomUUID().toString()).expectProblem(409, "TASK_ARCHIVED");
        dependencies(world.viewer1(), b);

        String ac = dependency(actor, a, c);
        long version = ProjectWorld.projectVersion(world.manager1(), world.p1());
        world.manager1().browser().post("/api/v1/projects/" + world.p1() + "/archive", Map.of("version", version))
                .expectStatus(200);
        actor.browser().delete(dependencyPath(a, ac)).expectProblem(409, "PROJECT_ARCHIVED");
        // 보관 프로젝트 안 보관 Task — 바깥이 먼저
        actor.browser().delete(dependencyPath(a, ab)).expectProblem(409, "PROJECT_ARCHIVED");
        addDependency(actor, c, b).expectProblem(409, "PROJECT_ARCHIVED");
        dependencies(world.viewer1(), a);
        assertThat(dependencyCount(world.p1Id())).isEqualTo(2);
    }

    // ── 권한 (M-13 · M-14) ─────────────────────────────────────────────────────────

    /**
     * M-13·M-14: 목록은 VIEWER 이상, 추가·삭제는 MEMBER 이상(VIEWER 403 — AC-105). 비구성원·다른 워크스페이스는 404(없는 Task 와 같은
     * 본문). 워크스페이스 OWNER(암묵적 MANAGER)는 된다. VIEWER 의 403 은 존재하는 의존성 기준(리소스 접근이 역할보다 먼저).
     */
    @Test
    @Tag("M-13")
    @Tag("M-14")
    void onlyMembersAndAboveWriteDependencies() {
        ProjectWorld world = ProjectWorld.create(api, "depauth");
        String a = createTask(world.pmember1(), world.p1(), "A");
        String b = createTask(world.pmember1(), world.p1(), "B");
        String c = createTask(world.pmember1(), world.p1(), "C");
        String ab = dependency(world.pmember1(), a, b);
        Map<String, Object> missingTask = world.viewer1().browser()
                .get(dependenciesPath(UUID.randomUUID().toString())).expectProblem(404, "RESOURCE_NOT_FOUND")
                .problemWithoutTraceAndInstance();

        dependencies(world.viewer1(), a);
        addDependency(world.viewer1(), c, a).expectProblem(403, "ACCESS_DENIED");
        world.viewer1().browser().delete(dependencyPath(b, ab)).expectProblem(403, "ACCESS_DENIED");
        // 없는 의존성은 역할보다 먼저 404(리소스 접근 → 역할 — README §2.2)
        world.viewer1().browser().delete(dependencyPath(b, UUID.randomUUID().toString()))
                .expectProblem(404, "RESOURCE_NOT_FOUND");
        for (RegisteredUser stranger : List.of(world.wsmember2(), world.outsider())) {
            assertThat(stranger.browser().get(dependenciesPath(a)).expectProblem(404, "RESOURCE_NOT_FOUND")
                    .problemWithoutTraceAndInstance()).isEqualTo(missingTask);
            assertThat(addDependency(stranger, c, a).expectProblem(404, "RESOURCE_NOT_FOUND")
                    .problemWithoutTraceAndInstance()).isEqualTo(missingTask);
            assertThat(stranger.browser().delete(dependencyPath(b, ab)).expectProblem(404, "RESOURCE_NOT_FOUND")
                    .problemWithoutTraceAndInstance()).isEqualTo(missingTask);
        }
        api.anonymous().get(dependenciesPath(a)).expectProblem(401, "AUTHENTICATION_REQUIRED");
        assertThat(dependencyCount(world.p1Id())).isEqualTo(1);

        dependency(world.owner1(), a, c);
        world.manager1().browser().delete(dependencyPath(a, ab)).expectStatus(204);
        dependencies(world.admin1(), a);
    }

    // ── 상한 (L-14) ─────────────────────────────────────────────────────────────────

    /**
     * L-14·AC-113: Task 당 의존성(선행 + 후행, 보관된 상대 포함)은 100 — 선행 60 + 후행 40(그중 5 는 나중에 보관된 상대)인 Da 를 어느
     * 쪽으로든 하나 더 걸면 422 {@code LIMIT_EXCEEDED}(경로 쪽이든 선행 쪽이든 — 새 의존성은 양쪽 목록에 나타난다), 99개인 Db 에는
     * 201(100개가 된다) 그다음은 422. 거부 뒤 수는 그대로.
     *
     * <p>판정 순서도 여기서 고정한다(Da 가 상한에 있을 때): 같은 쌍 409 → 순환·자기 참조 422 {@code DEPENDENCY_CYCLE} → 상한 422 — 순환은
     * 자리를 비워도 만들 수 없는 간선이라 상한보다 먼저 알린다(계약이 정하지 않은 422 끼리의 순서 — ADR-009 §3.2·§8).
     */
    @Test
    @Tag("L-14")
    @Tag("AC-113")
    void aTaskHasAtMostOneHundredDependenciesCountingArchivedCounterparts() {
        ProjectWorld world = ProjectWorld.create(api, "deplimit");
        RegisteredUser actor = world.pmember1();
        String da = createTask(actor, world.p1(), "Da");
        String db = createTask(actor, world.p1(), "Db");
        String e = createTask(actor, world.p1(), "E");
        String f = createTask(actor, world.p1(), "F");
        String g = createTask(actor, world.p1(), "G");
        List<String> others = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            others.add(createTask(actor, world.p1(), "상대 " + i));
        }
        for (int i = 0; i < 60; i++) {
            dependency(actor, others.get(i), da);
        }
        for (int i = 60; i < 100; i++) {
            dependency(actor, da, others.get(i));
        }
        for (int i = 0; i < 99; i++) {
            dependency(actor, others.get(i), db);
        }
        for (int i = 0; i < 5; i++) {
            TaskApi.archive(actor, others.get(i)).expectStatus(200);
        }
        assertThat(degree(da)).isEqualTo(100);
        assertThat(degree(db)).isEqualTo(99);

        addDependency(actor, e, da).expectProblem(422, "LIMIT_EXCEEDED");
        addDependency(actor, da, g).expectProblem(422, "LIMIT_EXCEEDED");
        // 판정 순서: 같은 쌍(409) → 순환·자기 참조(422 DEPENDENCY_CYCLE) → 상한(422 LIMIT_EXCEEDED)
        addDependency(actor, da, others.get(10)).expectProblem(409, "DEPENDENCY_ALREADY_EXISTS");
        addDependency(actor, da, others.get(60)).expectProblem(422, "DEPENDENCY_CYCLE");
        addDependency(actor, da, da).expectProblem(422, "DEPENDENCY_CYCLE");
        assertThat(degree(da)).isEqualTo(100);
        assertThat(degree(e)).isZero();
        assertThat(degree(g)).isZero();

        addDependency(actor, f, db).expectStatus(201);
        assertThat(degree(db)).isEqualTo(100);
        addDependency(actor, g, db).expectProblem(422, "LIMIT_EXCEEDED");
        assertThat(dependencies(actor, da).<List<Object>>json("$.predecessors")).hasSize(60);
        assertThat(dependencies(actor, da).<List<Object>>json("$.successors")).hasSize(40);
        List<Boolean> archivedFlags = dependencies(actor, db).json("$.predecessors[*].predecessor.archived");
        assertThat(archivedFlags).as("보관된 상대도 목록·개수에 있다 — 선행 99(+ 후행 F 1)").hasSize(99);
        assertThat(archivedFlags).filteredOn(Boolean.TRUE::equals).hasSize(5);
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────

    /** 그 Task 에 그 의존성의 이력이 정확히 한 건 — 계약 {@code TaskActivity} 표의 payload 형식. */
    private void assertDependencyActivity(String taskId, String type, String dependencyId, String role,
            String counterpartId, String counterpartTitle, RegisteredUser actor) {
        boolean added = type.equals("DEPENDENCY_ADDED");
        List<Map<String, Object>> rows = jdbc.sql("""
                SELECT field, cause, actor_id, old_value, new_value FROM task_activities
                 WHERE task_id = :t AND type = :type ORDER BY id
                """).param("t", UUID.fromString(taskId)).param("type", type).query().listOfRows().stream()
                .filter(row -> JSON.readTree(row.get(added ? "new_value" : "old_value").toString())
                        .path("dependencyId").asString().equals(dependencyId))
                .toList();
        assertThat(rows).as("%s 의 %s(%s)", taskId, type, dependencyId).hasSize(1);
        Map<String, Object> row = rows.getFirst();
        assertThat(row.get("field")).isNull();
        assertThat(row.get("cause")).isEqualTo("USER");
        assertThat(row.get("actor_id").toString()).isEqualTo(actor.id().toString());
        assertThat(row.get(added ? "old_value" : "new_value")).isNull();
        JsonNode payload = JSON.readTree(row.get(added ? "new_value" : "old_value").toString());
        assertThat(payload.path("role").asString()).isEqualTo(role);
        assertThat(payload.path("task").path("id").asString()).isEqualTo(counterpartId);
        assertThat(payload.path("task").path("title").asString()).isEqualTo(counterpartTitle);
        assertThat(payload.propertyNames()).containsExactlyInAnyOrder("dependencyId", "role", "task");
        assertThat(payload.path("task").propertyNames()).containsExactlyInAnyOrder("id", "title");
    }

    /** 그 Task 의 의존성 수(선행 + 후행, 보관된 상대 포함). */
    private long degree(String taskId) {
        return jdbc.sql("""
                SELECT COUNT(*) FROM task_dependencies WHERE predecessor_task_id = :t OR successor_task_id = :t
                """).param("t", UUID.fromString(taskId)).query(Long.class).single();
    }

    private long dependencyCount(UUID projectId) {
        return jdbc.sql("SELECT COUNT(*) FROM task_dependencies WHERE project_id = :p").param("p", projectId)
                .query(Long.class).single();
    }

    private long activityCount(UUID projectId) {
        return jdbc.sql("SELECT COUNT(*) FROM task_activities WHERE project_id = :p").param("p", projectId)
                .query(Long.class).single();
    }

    static void assertField(ApiResponse response, String field, String code) {
        TaskCreateIntegrationTest.assertField(response, field, code);
    }
}
