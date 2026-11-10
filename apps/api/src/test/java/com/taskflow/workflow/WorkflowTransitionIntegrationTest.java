package com.taskflow.workflow;

import static com.taskflow.support.api.ProjectWorld.addProjectMember;
import static com.taskflow.support.api.ProjectWorld.createProject;
import static com.taskflow.support.api.ProjectWorld.projectVersion;
import static com.taskflow.support.api.TaskApi.createTask;
import static com.taskflow.support.api.TaskApi.tasksPath;
import static com.taskflow.support.api.WorkflowApi.archiveStatus;
import static com.taskflow.support.api.WorkflowApi.createStatus;
import static com.taskflow.support.api.WorkflowApi.replaceTransitions;
import static com.taskflow.support.api.WorkflowApi.statusId;
import static com.taskflow.support.api.WorkflowApi.transition;
import static com.taskflow.support.api.WorkflowApi.transitions;
import static com.taskflow.support.api.WorkflowApi.transitionsVersion;
import static com.taskflow.support.api.WorkflowApi.transitionsPath;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.Client;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.WorkflowApi.Rule;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 전환 규칙 조회·전체 교체와 강제 (계약 {@code getWorkflowTransitions}·{@code replaceWorkflowTransitions}·{@code updateTask} 의 상태 변경,
 * D-015·D-041 C-01, FR-148, AC-149 — 테스트 전략 §13.5·TS-09). {@code version} 은 프로젝트 설정의 version 이다. 강제 중이면 등록된 전환만
 * 허용(422 {@code TRANSITION_NOT_ALLOWED})하고, Task 생성·상태 보관의 일괄 이동에는 적용하지 않는다.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class WorkflowTransitionIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private ProjectWorld world;

    @BeforeAll
    void createWorld() {
        world = ProjectWorld.create(new TestApi(mockMvc), "wftrans");
    }

    /** 새 프로젝트는 강제하지 않는다(기본 — 모든 전환 허용), 규칙 없음, version 0. 프로젝트를 읽을 수 있으면 조회, 아니면 404. */
    @Test
    void aNewProjectAllowsEveryTransitionAndReadersSeeTheConfig() {
        String project = freshProject("기본 설정");
        for (Client reader : List.of(world.viewer1().browser(), world.pmember1().browser(), world.admin1().browser())) {
            assertThat(reader.get(transitionsPath(project)).expectStatus(200).jsonMap())
                    .containsEntry("projectId", project).containsEntry("version", 0)
                    .containsEntry("enforceTransitions", false).containsEntry("transitions", List.of());
        }
        ApiResponse missing = world.outsider().browser().get(transitionsPath(UUID.randomUUID().toString()))
                .expectProblem(404, "RESOURCE_NOT_FOUND");
        for (Client stranger : List.of(world.outsider().browser(), world.wsmember2().browser())) {
            assertThat(stranger.get(transitionsPath(project)).expectProblem(404, "RESOURCE_NOT_FOUND")
                    .problemWithoutTraceAndInstance()).isEqualTo(missing.problemWithoutTraceAndInstance());
        }
        String task = createTask(world.pmember1(), project, "아무 데로나");
        TaskApi.patch(world.pmember1(), task, Map.of("statusId", statusId(world.viewer1(), project, "Done")))
                .expectStatus(200);
    }

    /**
     * AC-149: 강제 + (할 일 → 진행 중) 만 → T1(할 일) "완료"로 422 {@code TRANSITION_NOT_ALLOWED}(변화 없음) · "진행 중"으로 200 · 강제를
     * 끄면(교체 200, version 증가) "완료"로 200 · 옛 version 으로 다시 교체 → 409 {@code VERSION_CONFLICT}(D-041 C-01, TS-09).
     */
    @Test
    @Tag("AC-149")
    @Tag("TS-09")
    @Tag("AC-346")
    void enforcedTransitionsAllowOnlyRegisteredMovesAndTheConfigIsVersioned() {
        String project = freshProject("AC-149");
        String toDo = statusId(world.viewer1(), project, "To Do");
        String inProgress = statusId(world.viewer1(), project, "In Progress");
        String done = statusId(world.viewer1(), project, "Done");
        List<Rule> rules = List.of(transition(toDo, inProgress));

        ApiResponse enforced = replaceTransitions(world.manager1(), project, 0, true, rules).expectStatus(200);
        assertThat(enforced.jsonMap()).containsEntry("version", 1).containsEntry("enforceTransitions", true)
                .containsEntry("transitions", List.of(Map.of("fromStatusId", toDo, "toStatusId", inProgress)));
        assertThat(transitions(world.viewer1(), project).jsonMap()).isEqualTo(enforced.jsonMap());

        String t1 = createTask(world.pmember1(), project, "T1");
        world.pmember1().browser().patch(TaskApi.taskPath(t1), Map.of("version", 0, "statusId", done))
                .expectProblem(422, "TRANSITION_NOT_ALLOWED");
        assertThat(TaskApi.get(world.pmember1(), t1).jsonMap()).containsEntry("statusId", toDo)
                .containsEntry("version", 0).containsEntry("completedAt", null);
        TaskApi.patch(world.pmember1(), t1, Map.of("statusId", inProgress)).expectStatus(200);

        ApiResponse relaxed = replaceTransitions(world.manager1(), project, 1, false, rules).expectStatus(200);
        assertThat(relaxed.jsonMap()).containsEntry("version", 2).containsEntry("enforceTransitions", false);
        TaskApi.patch(world.pmember1(), t1, Map.of("statusId", done)).expectStatus(200);

        ApiResponse stale = replaceTransitions(world.manager1(), project, 1, true, List.of())
                .expectProblem(409, "VERSION_CONFLICT");
        assertThat(stale.<Integer>json("$.currentVersion")).isEqualTo(2);
        assertThat(transitions(world.viewer1(), project).jsonMap()).isEqualTo(relaxed.jsonMap());
    }

    /**
     * 강제는 기존 Task 의 상태 <b>변경</b>에만 — 규칙이 없어도 어느 활성 상태로든 생성(기본 상태 포함), 상태를 건드리지 않는 수정·같은 상태
     * 지정은 200, 상태 보관의 일괄 이동도 규칙과 무관하게 된다. 다른 상태로 바꾸면 422.
     */
    @Test
    void enforcementAppliesOnlyToStatusChangesOfExistingTasks() {
        String project = freshProject("적용 범위");
        String toDo = statusId(world.viewer1(), project, "To Do");
        String inProgress = statusId(world.viewer1(), project, "In Progress");
        String done = statusId(world.viewer1(), project, "Done");
        String review = createStatus(world.manager1(), project, "IN_PROGRESS", "검토");
        replaceTransitions(world.manager1(), project, true, List.of()).expectStatus(200);

        String finished = createTask(world.pmember1(), project, "처음부터 완료", Map.of("statusId", done)).json("$.id");
        assertThat(TaskApi.get(world.pmember1(), finished).<String>json("$.completedAt")).isNotNull();
        String plain = createTask(world.pmember1(), project, "기본 상태");
        String inReview = createTask(world.pmember1(), project, "검토 중", Map.of("statusId", review)).json("$.id");

        TaskApi.patch(world.pmember1(), plain, Map.of("title", "제목만")).expectStatus(200);
        assertThat(TaskApi.patch(world.pmember1(), plain, Map.of("statusId", toDo)).expectStatus(200)
                .<Integer>json("$.version")).as("같은 상태 — 변경 없음").isEqualTo(1);
        TaskApi.patch(world.pmember1(), plain, Map.of("statusId", inProgress)).expectProblem(422, "TRANSITION_NOT_ALLOWED");

        archiveStatus(world.manager1(), project, review, done).expectStatus(200);
        assertThat(TaskApi.get(world.pmember1(), inReview).<String>json("$.statusId")).as("보관 이동은 규칙 미적용")
                .isEqualTo(done);
    }

    /** 같은 내용(순서만 다름)으로 교체하면 변경 없이 200·version 그대로(멱등). 바뀐 만큼만 지우고 넣는다 — 남는 규칙의 행은 그대로. */
    @Test
    void replacingWithTheSameContentKeepsTheVersionAndKeptRulesStay() {
        String project = freshProject("멱등");
        String toDo = statusId(world.viewer1(), project, "To Do");
        String inProgress = statusId(world.viewer1(), project, "In Progress");
        String done = statusId(world.viewer1(), project, "Done");
        replaceTransitions(world.manager1(), project, 0, true,
                List.of(transition(toDo, inProgress), transition(inProgress, done))).expectStatus(200);
        Object keptCreatedAt = ruleCreatedAt(project, toDo, inProgress);

        ApiResponse same = replaceTransitions(world.manager1(), project, 1, true,
                List.of(transition(inProgress, done), transition(toDo, inProgress))).expectStatus(200);
        assertThat(same.<Integer>json("$.version")).isEqualTo(1);

        ApiResponse changed = replaceTransitions(world.manager1(), project, 1, true,
                List.of(transition(toDo, inProgress), transition(toDo, done))).expectStatus(200);
        assertThat(changed.<Integer>json("$.version")).isEqualTo(2);
        assertThat(changed.<List<Map<String, Object>>>json("$.transitions")).containsExactlyInAnyOrder(
                Map.of("fromStatusId", toDo, "toStatusId", inProgress), Map.of("fromStatusId", toDo, "toStatusId", done));
        assertThat(ruleCreatedAt(project, toDo, inProgress)).as("남는 규칙의 행은 그대로").isEqualTo(keptCreatedAt);
        assertThat(replaceTransitions(world.manager1(), project, 2, true, List.of()).expectStatus(200)
                .<List<Object>>json("$.transitions")).isEmpty();
    }

    /**
     * 각 전환의 두 상태는 이 프로젝트의 <b>활성</b> 상태 — 없음·다른 프로젝트(요청자가 읽을 수 있어도)·보관됨 → 422 {@code INVALID_STATUS}
     * (같은 본문 — 존재 은닉), 아무것도 바뀌지 않는다.
     */
    @Test
    void transitionsMustConnectActiveStatusesOfThisProject() {
        String project = freshProject("상태 검사");
        String toDo = statusId(world.viewer1(), project, "To Do");
        String gone = createStatus(world.manager1(), project, "IN_PROGRESS", "보관됨");
        archiveStatus(world.manager1(), project, gone, null).expectStatus(200);
        String foreign = statusId(world.manager1(), freshProject("다른 프로젝트"), "Done");
        long version = transitionsVersion(world.viewer1(), project);

        ApiResponse missing = replaceTransitions(world.manager1(), project, version, true,
                List.of(transition(toDo, UUID.randomUUID().toString()))).expectProblem(422, "INVALID_STATUS");
        for (Rule rule : List.of(transition(toDo, foreign), transition(foreign, toDo), transition(gone, toDo),
                transition(toDo, gone))) {
            assertThat(replaceTransitions(world.manager1(), project, version, true, List.of(rule))
                    .expectProblem(422, "INVALID_STATUS").problemWithoutTraceAndInstance())
                    .isEqualTo(missing.problemWithoutTraceAndInstance());
        }
        assertThat(transitions(world.viewer1(), project).jsonMap()).containsEntry("version", (int) version)
                .containsEntry("enforceTransitions", false).containsEntry("transitions", List.of());
    }

    /**
     * 요청만으로 판정되는 400(접근 판정보다 먼저 — 남의·없는 프로젝트여도 400): 같은 상태 사이의 전환({@code INVALID_VALUE}), 목록 안 중복
     * ({@code DUPLICATE}), 필수 셋, 알 수 없는 필드, 1,000개 초과({@code TOO_LONG}).
     */
    @Test
    void theRequestShapeIsValidatedFirst() {
        String project = freshProject("형식");
        String toDo = statusId(world.viewer1(), project, "To Do");
        String done = statusId(world.viewer1(), project, "Done");
        Client manager = world.manager1().browser();

        ApiResponse self = replaceTransitions(world.manager1(), project, 0, true,
                List.of(transition(toDo, done), transition(done, done))).expectProblem(400, "VALIDATION_FAILED");
        assertThat(self.<List<String>>json("$.fieldErrors[*].field")).containsExactly("transitions[1].toStatusId");
        assertThat(self.<List<String>>json("$.fieldErrors[*].code")).containsExactly("INVALID_VALUE");
        ApiResponse duplicate = replaceTransitions(world.manager1(), project, 0, true,
                List.of(transition(toDo, done), transition(toDo, done))).expectProblem(400, "VALIDATION_FAILED");
        assertThat(duplicate.<List<String>>json("$.fieldErrors[*].field")).containsExactly("transitions");
        assertThat(duplicate.<List<String>>json("$.fieldErrors[*].code")).containsExactly("DUPLICATE");

        record Case(String label, Object body, String field, String code) {
        }
        Map<String, Object> noTo = new LinkedHashMap<>(Map.of("version", 0, "enforceTransitions", true));
        noTo.put("transitions", List.of(Map.of("fromStatusId", toDo)));
        Map<String, Object> nullList = new HashMap<>(Map.of("version", 0, "enforceTransitions", true));
        nullList.put("transitions", null);
        List<Map<String, String>> tooMany = new ArrayList<>();
        for (int i = 0; i <= 1000; i++) {
            tooMany.add(Map.of("fromStatusId", UUID.randomUUID().toString(), "toStatusId", toDo));
        }
        List<Case> cases = List.of(
                new Case("version 없음", Map.of("enforceTransitions", true, "transitions", List.of()), "version", "REQUIRED"),
                new Case("강제 여부 없음", Map.of("version", 0, "transitions", List.of()), "enforceTransitions", "REQUIRED"),
                new Case("목록 없음", Map.of("version", 0, "enforceTransitions", true), "transitions", "REQUIRED"),
                new Case("목록 null", nullList, "transitions", "REQUIRED"),
                new Case("도착 없음", noTo, "transitions[0].toStatusId", "REQUIRED"),
                new Case("알 수 없는 필드", Map.of("version", 0, "enforceTransitions", true, "transitions", List.of(),
                        "projectId", project), "projectId", "UNKNOWN_FIELD"),
                new Case("1,001개", Map.of("version", 0, "enforceTransitions", true, "transitions", tooMany),
                        "transitions", "TOO_LONG"));
        for (Case c : cases) {
            ApiResponse rejected = manager.perform(HttpMethod.PUT, transitionsPath(project), c.body())
                    .expectProblem(400, "VALIDATION_FAILED");
            assertThat(rejected.<List<String>>json("$.fieldErrors[*].field")).as(c.label()).containsExactly(c.field());
            assertThat(rejected.<List<String>>json("$.fieldErrors[*].code")).as(c.label()).containsExactly(c.code());
        }
        String random = UUID.randomUUID().toString();
        world.outsider().browser().perform(HttpMethod.PUT, transitionsPath(random), Map.of("version", 0,
                        "enforceTransitions", true, "transitions", List.of(Map.of("fromStatusId", random, "toStatusId", random))))
                .expectProblem(400, "VALIDATION_FAILED");
        assertThat(transitions(world.viewer1(), project).<Integer>json("$.version")).isZero();
    }

    /** MANAGER 만 교체(MEMBER·VIEWER 403, 비구성원·다른 워크스페이스 404, 워크스페이스 ADMIN 은 암묵적 MANAGER), 보관 프로젝트 409. */
    @Test
    @Tag("AC-150")
    void onlyManagersReplaceTransitionsAndArchivedProjectsAreReadOnly() {
        String project = freshProject("권한");
        String toDo = statusId(world.viewer1(), project, "To Do");
        String done = statusId(world.viewer1(), project, "Done");
        List<Rule> rules = List.of(transition(toDo, done));
        replaceTransitions(world.pmember1(), project, 0, true, rules).expectProblem(403, "ACCESS_DENIED");
        replaceTransitions(world.viewer1(), project, 0, true, rules).expectProblem(403, "ACCESS_DENIED");
        replaceTransitions(world.wsmember2(), project, 0, true, rules).expectProblem(404, "RESOURCE_NOT_FOUND");
        replaceTransitions(world.outsider(), project, 0, true, rules).expectProblem(404, "RESOURCE_NOT_FOUND");
        assertThat(transitions(world.viewer1(), project).<Integer>json("$.version")).isZero();
        replaceTransitions(world.admin1(), project, 0, true, rules).expectStatus(200);

        world.manager1().browser().post("/api/v1/projects/" + project + "/archive",
                Map.of("version", projectVersion(world.manager1(), project))).expectStatus(200);
        replaceTransitions(world.manager1(), project, 1, false, List.of()).expectProblem(409, "PROJECT_ARCHIVED");
        replaceTransitions(world.manager1(), project, 0, false, List.of()).expectProblem(409, "PROJECT_ARCHIVED");
        replaceTransitions(world.pmember1(), project, 1, false, List.of()).expectProblem(403, "ACCESS_DENIED");
        assertThat(transitions(world.viewer1(), project).jsonMap()).containsEntry("version", 1)
                .containsEntry("enforceTransitions", true);
        world.pmember1().browser().get(tasksPath(project)).expectStatus(200);
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────

    private String freshProject(String name) {
        String project = createProject(world.manager1(), world.w1(), name + " " + UUID.randomUUID().toString().substring(0, 8));
        addProjectMember(world.manager1(), project, world.pmember1(), "MEMBER");
        addProjectMember(world.manager1(), project, world.viewer1(), "VIEWER");
        return project;
    }

    private Object ruleCreatedAt(String project, String from, String to) {
        return jdbc.sql("""
                SELECT created_at FROM workflow_transitions
                 WHERE project_id = :p AND from_status_id = :f AND to_status_id = :t
                """).param("p", UUID.fromString(project)).param("f", UUID.fromString(from))
                .param("t", UUID.fromString(to)).query().singleValue();
    }
}
