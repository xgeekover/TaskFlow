package com.taskflow.workflow;

import static com.taskflow.support.api.ProjectWorld.addProjectMember;
import static com.taskflow.support.api.ProjectWorld.createProject;
import static com.taskflow.support.api.ProjectWorld.projectVersion;
import static com.taskflow.support.api.WorkflowApi.activeStatuses;
import static com.taskflow.support.api.WorkflowApi.allStatuses;
import static com.taskflow.support.api.WorkflowApi.archiveStatus;
import static com.taskflow.support.api.WorkflowApi.createStatus;
import static com.taskflow.support.api.WorkflowApi.status;
import static com.taskflow.support.api.WorkflowApi.statusId;
import static com.taskflow.support.api.WorkflowApi.statusPath;
import static com.taskflow.support.api.WorkflowApi.statusesPath;
import static com.taskflow.support.api.WorkflowApi.updateStatus;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.Client;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TestApi;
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
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 워크플로 상태 추가·수정 (계약 {@code createWorkflowStatus}·{@code updateWorkflowStatus}, D-015·D-015a·D-048 A-23·D-055, FR-145·FR-146·
 * FR-149, AC-146·AC-147·AC-150·AC-151·AC-153 — 테스트 전략 §13.5·L-06·TS-09). 상태를 바꾸는 테스트는 저마다 새 프로젝트를 쓴다(manager1
 * 소유, pmember1=MEMBER, viewer1=VIEWER).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class WorkflowStatusWriteIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private ProjectWorld world;

    @BeforeAll
    void createWorld() {
        world = ProjectWorld.create(new TestApi(mockMvc), "wfwrite");
    }

    // ── 생성 ─────────────────────────────────────────────────────────────────────

    /** AC-146: 추가하면 201·맨 끝, 이름은 앞뒤 공백을 지워 저장, {@code nameEn} 이 비면 400. */
    @Test
    @Tag("AC-146")
    void managerAddsAStatusAtTheEndAndBothNamesAreRequired() {
        String project = freshProject("추가");
        ApiResponse created = createStatus(world.manager1(), project, "IN_PROGRESS", "검토",
                Map.of("nameKo", "  검토 ", "nameEn", "Review"));
        assertThat(created.jsonMap()).containsEntry("projectId", project).containsEntry("category", "IN_PROGRESS")
                .containsEntry("nameKo", "검토").containsEntry("nameEn", "Review").containsEntry("color", null)
                .containsEntry("position", 4).containsEntry("isDefault", false).containsEntry("taskCount", 0)
                .containsEntry("archived", false).containsEntry("archivedAt", null).containsEntry("version", 0);
        assertThat(activeStatuses(world.viewer1(), project)).extracting(status -> status.get("nameEn"))
                .containsExactly("To Do", "In Progress", "Done", "Cancelled", "Review");

        for (Object blank : new Object[] {"", "   ", "　"}) {
            ApiResponse rejected = world.manager1().browser().post(statusesPath(project),
                    Map.of("category", "IN_PROGRESS", "nameKo", "검토2", "nameEn", blank))
                    .expectProblem(400, "VALIDATION_FAILED");
            assertThat(rejected.<List<String>>json("$.fieldErrors[*].field")).containsExactly("nameEn");
            assertThat(rejected.<List<String>>json("$.fieldErrors[*].code")).containsExactly("REQUIRED");
        }
        ApiResponse missing = world.manager1().browser().post(statusesPath(project),
                Map.of("category", "IN_PROGRESS", "nameEn", "Review 2")).expectProblem(400, "VALIDATION_FAILED");
        assertThat(missing.<List<String>>json("$.fieldErrors[*].field")).containsExactly("nameKo");
        assertThat(activeStatuses(world.viewer1(), project)).hasSize(5);
    }

    /** 요청 형식: 이름 51자·색 형식·음수 위치·카테고리 밖·명시적 null·알 수 없는 필드(서버가 정하는 값 포함) → 400, 아무것도 생기지 않는다. */
    @Test
    void createRequestsAreValidatedAgainstTheContract() {
        String project = freshProject("생성 형식");
        record Case(String label, Map<String, Object> body, String field, String code) {
        }
        List<Case> cases = List.of(
                new Case("이름 51자", with(body("IN_PROGRESS", "x"), "nameKo", "가".repeat(51)), "nameKo", "TOO_LONG"),
                new Case("색 형식", with(body("IN_PROGRESS", "x"), "color", "red"), "color", "INVALID_FORMAT"),
                new Case("색 3자리", with(body("IN_PROGRESS", "x"), "color", "#abc"), "color", "INVALID_FORMAT"),
                new Case("음수 위치", with(body("IN_PROGRESS", "x"), "position", -1), "position", "OUT_OF_RANGE"),
                new Case("카테고리 밖", body("REVIEW", "x"), "category", "INVALID_VALUE"),
                new Case("카테고리 없음", Map.of("nameKo", "x", "nameEn", "x"), "category", "REQUIRED"),
                new Case("isDefault null", with(body("IN_PROGRESS", "x"), "isDefault", null), "isDefault", "REQUIRED"),
                new Case("position null", with(body("IN_PROGRESS", "x"), "position", null), "position", "REQUIRED"),
                new Case("서버가 정하는 값", with(body("IN_PROGRESS", "x"), "taskCount", 3), "taskCount", "UNKNOWN_FIELD"),
                new Case("보관 시각", with(body("IN_PROGRESS", "x"), "archivedAt", "2026-10-31T00:00:00Z"), "archivedAt",
                        "UNKNOWN_FIELD"));
        for (Case c : cases) {
            ApiResponse rejected = world.manager1().browser().post(statusesPath(project), c.body())
                    .expectProblem(400, "VALIDATION_FAILED");
            assertThat(rejected.<List<String>>json("$.fieldErrors[*].field")).as(c.label()).containsExactly(c.field());
            assertThat(rejected.<List<String>>json("$.fieldErrors[*].code")).as(c.label()).containsExactly(c.code());
        }
        Map<String, Object> colored = with(body("IN_PROGRESS", "색 있음"), "color", "#A1b2C3");
        assertThat(world.manager1().browser().post(statusesPath(project), colored).expectStatus(201)
                .<String>json("$.color")).as("대소문자 허용").isEqualTo("#A1b2C3");
        assertThat(activeStatuses(world.viewer1(), project)).hasSize(5);
    }

    /** {@code position} 으로 끼우면 뒤의 형제를 한 칸씩 민다 — 형제의 {@code version} 은 그대로(계약 README §5), 개수보다 크면 맨 뒤. */
    @Test
    void insertingAtAPositionShiftsSiblingsWithoutTouchingTheirVersions() {
        String project = freshProject("끼우기");
        String review = createStatus(world.manager1(), project, "IN_PROGRESS", "Review", Map.of("position", 1))
                .json("$.id");
        List<Map<String, Object>> statuses = activeStatuses(world.viewer1(), project);
        assertThat(statuses).extracting(status -> status.get("nameEn"))
                .containsExactly("To Do", "Review", "In Progress", "Done", "Cancelled");
        assertThat(statuses).extracting(status -> status.get("position")).containsExactly(0, 1, 2, 3, 4);
        assertThat(statuses).extracting(status -> status.get("version")).containsOnly(0);
        assertThat(status(world.viewer1(), project, review)).containsEntry("position", 1);

        createStatus(world.manager1(), project, "DONE", "Shipped", Map.of("position", 99));
        assertThat(activeStatuses(world.viewer1(), project)).extracting(status -> status.get("nameEn"))
                .containsExactly("To Do", "Review", "In Progress", "Done", "Cancelled", "Shipped");
    }

    // ── 기본 상태 ──────────────────────────────────────────────────────────────────

    /**
     * AC-147: "진행 중"을 기본으로 → 200, 이전 기본 "할 일"의 {@code isDefault=false}·{@code version} 증가(기본 정확히 1개) · 저장된
     * DONE 을 기본으로 → 422 {@code INVALID_DEFAULT_STATUS}, 변화 없음 · CANCELLED + {@code isDefault=true} 로 생성 → 400
     * ({@code isDefault} — 요청만으로 판정, D-049), 상태 미생성 · NOT_STARTED + {@code isDefault=true} 로 생성 → 새 기본.
     */
    @Test
    @Tag("AC-147")
    void exactlyOneDefaultStatusAndOnlyOpenCategoriesCanBeIt() {
        String project = freshProject("기본 상태");
        String toDo = statusId(world.manager1(), project, "To Do");
        String inProgress = statusId(world.manager1(), project, "In Progress");
        String done = statusId(world.manager1(), project, "Done");

        ApiResponse promoted = updateStatus(world.manager1(), project, inProgress, Map.of("isDefault", true))
                .expectStatus(200);
        assertThat(promoted.jsonMap()).containsEntry("isDefault", true).containsEntry("version", 1);
        assertThat(status(world.viewer1(), project, toDo)).containsEntry("isDefault", false).containsEntry("version", 1);
        assertThat(defaultCount(project)).isEqualTo(1);

        Map<String, Object> doneBefore = status(world.viewer1(), project, done);
        updateStatus(world.manager1(), project, done, Map.of("isDefault", true))
                .expectProblem(422, "INVALID_DEFAULT_STATUS");
        assertThat(status(world.viewer1(), project, done)).isEqualTo(doneBefore);
        assertThat(status(world.viewer1(), project, inProgress)).containsEntry("isDefault", true);

        ApiResponse combination = world.manager1().browser().post(statusesPath(project),
                Map.of("nameKo", "보류", "nameEn", "On hold", "category", "CANCELLED", "isDefault", true))
                .expectProblem(400, "VALIDATION_FAILED");
        assertThat(combination.<List<String>>json("$.fieldErrors[*].field")).containsExactly("isDefault");
        assertThat(combination.<List<String>>json("$.fieldErrors[*].code")).containsExactly("INVALID_VALUE");
        assertThat(allStatuses(world.viewer1(), project)).extracting(status -> status.get("nameEn"))
                .doesNotContain("On hold");

        ApiResponse newDefault = createStatus(world.manager1(), project, "NOT_STARTED", "Backlog",
                Map.of("isDefault", true));
        assertThat(newDefault.jsonMap()).containsEntry("isDefault", true).containsEntry("position", 4);
        assertThat(status(world.viewer1(), project, inProgress)).containsEntry("isDefault", false)
                .containsEntry("version", 2);
        assertThat(defaultCount(project)).isEqualTo(1);

        // 기본은 해제(false)를 보낼 수 없다 — 다른 상태를 기본으로 지정한다(const true)
        ApiResponse unset = updateStatus(world.manager1(), project, newDefault.json("$.id"), Map.of("isDefault", false))
                .expectProblem(400, "VALIDATION_FAILED");
        assertThat(unset.<List<String>>json("$.fieldErrors[*].code")).containsExactly("INVALID_VALUE");
        // 이미 기본인 상태를 다시 기본으로 — 같은 값, version 그대로
        assertThat(updateStatus(world.manager1(), project, newDefault.json("$.id"), Map.of("isDefault", true))
                .expectStatus(200).<Integer>json("$.version")).isZero();
    }

    // ── 수정 ─────────────────────────────────────────────────────────────────────

    /** 보낸 항목만 바뀐다 — 이름 한쪽, 색 지정·해제(null), 위치 이동(형제 version 그대로), 같은 값이면 version 유지(D-055). */
    @Test
    void updateChangesOnlyWhatWasSent() {
        String project = freshProject("수정");
        String done = statusId(world.manager1(), project, "Done");

        ApiResponse renamed = updateStatus(world.manager1(), project, done, Map.of("nameKo", " 끝 ")).expectStatus(200);
        assertThat(renamed.jsonMap()).containsEntry("nameKo", "끝").containsEntry("nameEn", "Done")
                .containsEntry("category", "DONE").containsEntry("version", 1);
        assertThat(renamed.<String>json("$.updatedAt")).isNotEqualTo(renamed.<String>json("$.createdAt"));

        assertThat(updateStatus(world.manager1(), project, done, Map.of("color", "#00AA11")).expectStatus(200)
                .jsonMap()).containsEntry("color", "#00AA11").containsEntry("version", 2);
        Map<String, Object> clearColor = new HashMap<>();
        clearColor.put("color", null);
        assertThat(updateStatus(world.manager1(), project, done, clearColor).expectStatus(200).jsonMap())
                .containsEntry("color", null).containsEntry("version", 3);

        ApiResponse moved = updateStatus(world.manager1(), project, done, Map.of("position", 0)).expectStatus(200);
        assertThat(moved.jsonMap()).containsEntry("position", 0).containsEntry("version", 4);
        List<Map<String, Object>> statuses = activeStatuses(world.viewer1(), project);
        assertThat(statuses).extracting(status -> status.get("nameEn"))
                .containsExactly("Done", "To Do", "In Progress", "Cancelled");
        assertThat(statuses).extracting(status -> status.get("position")).containsExactly(0, 1, 2, 3);
        assertThat(statuses.subList(1, 4)).extracting(status -> status.get("version")).containsOnly(0);

        // 범위를 넘는 위치는 맨 뒤
        assertThat(updateStatus(world.manager1(), project, done, Map.of("position", 50)).expectStatus(200)
                .<Integer>json("$.position")).isEqualTo(3);

        Map<String, Object> before = status(world.viewer1(), project, done);
        ApiResponse same = updateStatus(world.manager1(), project, done,
                Map.of("nameKo", "끝", "nameEn", "Done", "position", 3)).expectStatus(200);
        assertThat(same.jsonMap()).as("같은 값 — version·updatedAt 유지").containsEntry("version", before.get("version"))
                .containsEntry("updatedAt", before.get("updatedAt"));
    }

    /** AC-151: 카테고리는 바꿀 수 없다 — 수정 스키마에 없어 400 {@code UNKNOWN_FIELD}(D-015a). {@code version} 만 보내면 400(객체 오류). */
    @Test
    @Tag("AC-151")
    void categoryIsImmutableAndAnUpdateMustChangeSomething() {
        String project = freshProject("카테고리");
        String review = createStatus(world.manager1(), project, "IN_PROGRESS", "검토");

        ApiResponse category = world.manager1().browser().patch(statusPath(review),
                Map.of("version", 0, "category", "DONE")).expectProblem(400, "VALIDATION_FAILED");
        assertThat(category.<List<String>>json("$.fieldErrors[*].field")).containsExactly("category");
        assertThat(category.<List<String>>json("$.fieldErrors[*].code")).containsExactly("UNKNOWN_FIELD");
        assertThat(status(world.viewer1(), project, review)).containsEntry("category", "IN_PROGRESS")
                .containsEntry("version", 0);

        ApiResponse nothing = world.manager1().browser().patch(statusPath(review), Map.of("version", 0))
                .expectProblem(400, "VALIDATION_FAILED");
        assertThat(nothing.<List<Object>>json("$.fieldErrors[*].field")).containsExactly((Object) null);
        assertThat(nothing.<List<String>>json("$.fieldErrors[*].code")).containsExactly("REQUIRED");
        ApiResponse noVersion = world.manager1().browser().patch(statusPath(review), Map.of("nameKo", "x"))
                .expectProblem(400, "VALIDATION_FAILED");
        assertThat(noVersion.<List<String>>json("$.fieldErrors[*].field")).containsExactly("version");
        assertThat(noVersion.<List<String>>json("$.fieldErrors[*].code")).containsExactly("REQUIRED");
        for (String field : List.of("nameKo", "nameEn", "position")) {
            Map<String, Object> nullBody = new HashMap<>();
            nullBody.put("version", 0);
            nullBody.put(field, null);
            ApiResponse rejected = world.manager1().browser().patch(statusPath(review), nullBody)
                    .expectProblem(400, "VALIDATION_FAILED");
            assertThat(rejected.<List<String>>json("$.fieldErrors[*].field")).as(field).containsExactly(field);
        }
    }

    /**
     * TS-09·AC-143(d): 오래된 {@code version} → 409 {@code VERSION_CONFLICT} + {@code currentVersion}, 아무것도 바뀌지 않는다. 보관된
     * 상태 자체의 수정 → 409 {@code STATUS_ARCHIVED}(오래된 version 이어도 보관이 먼저 — 지정은 422 {@code INVALID_STATUS} 와 다르다).
     */
    @Test
    @Tag("TS-09")
    @Tag("AC-143")
    @Tag("AC-346")
    void staleVersionsConflictAndArchivedStatusesCannotBeEdited() {
        String project = freshProject("충돌");
        String review = createStatus(world.manager1(), project, "IN_PROGRESS", "검토");
        updateStatus(world.manager1(), project, review, Map.of("nameKo", "검토 1")).expectStatus(200);

        ApiResponse conflict = world.manager1().browser().patch(statusPath(review),
                Map.of("version", 0, "nameKo", "덮어쓰기")).expectProblem(409, "VERSION_CONFLICT");
        assertThat(conflict.<Integer>json("$.currentVersion")).isEqualTo(1);
        assertThat(status(world.viewer1(), project, review)).containsEntry("nameKo", "검토 1");
        assertThat(world.manager1().browser().patch(statusPath(review), Map.of("version", 1, "nameKo", "검토 2"))
                .expectStatus(200).<Integer>json("$.version")).as("최신 version 으로 다시 하면 된다").isEqualTo(2);

        archiveStatus(world.manager1(), project, review, null).expectStatus(200);
        Map<String, Object> archived = status(world.viewer1(), project, review);
        ApiResponse edit = world.manager1().browser().patch(statusPath(review),
                Map.of("version", ((Number) archived.get("version")).longValue(), "nameKo", "보관 뒤"))
                .expectProblem(409, "STATUS_ARCHIVED");
        assertThat(edit.<Object>json("$.currentVersion")).isNull();
        world.manager1().browser().patch(statusPath(review), Map.of("version", 0, "nameKo", "보관 뒤"))
                .expectProblem(409, "STATUS_ARCHIVED");
        assertThat(status(world.viewer1(), project, review)).isEqualTo(archived);
    }

    // ── 상한 ─────────────────────────────────────────────────────────────────────

    /**
     * AC-153·L-06: 활성 상태 30개(보관된 상태 2개 별도)면 추가 → 422 {@code LIMIT_EXCEEDED}, 상태 수 그대로 · 하나를 보관해 29개가 되면
     * 201 — 보관된 상태는 세지 않는다. 보관분은 목록 상한이 없다({@code includeArchived=true} 200).
     */
    @Test
    @Tag("AC-153")
    void aProjectHasAtMostThirtyActiveStatusesAndArchivedOnesDoNotCount() {
        String project = freshProject("상한");
        for (int i = 0; i < 2; i++) {
            String gone = createStatus(world.manager1(), project, "IN_PROGRESS", "보관될 " + i);
            archiveStatus(world.manager1(), project, gone, null).expectStatus(200);
        }
        for (int i = activeStatuses(world.viewer1(), project).size(); i < 30; i++) {
            createStatus(world.manager1(), project, "IN_PROGRESS", "상태 " + i);
        }
        assertThat(activeStatuses(world.viewer1(), project)).hasSize(30);

        world.manager1().browser().post(statusesPath(project), body("IN_PROGRESS", "서른하나"))
                .expectProblem(422, "LIMIT_EXCEEDED");
        assertThat(activeStatuses(world.viewer1(), project)).hasSize(30);
        assertThat(allStatuses(world.viewer1(), project)).hasSize(32);

        archiveStatus(world.manager1(), project, statusId(world.manager1(), project, "상태 29"), null).expectStatus(200);
        createStatus(world.manager1(), project, "IN_PROGRESS", "서른");
        assertThat(activeStatuses(world.viewer1(), project)).hasSize(30);
        assertThat(allStatuses(world.viewer1(), project)).as("활성 30 + 보관 3").hasSize(33);
    }

    // ── 권한·보관 프로젝트 ─────────────────────────────────────────────────────────────

    /**
     * AC-150: MEMBER·VIEWER → 403, 비구성원·다른 워크스페이스 → 404(없는 프로젝트·상태와 같은 본문), 워크스페이스 ADMIN(암묵적 MANAGER)
     * → 성공. 상태가 바뀌지 않는다. 보안 매트릭스 전체는 {@code security.WorkflowStatusAccessSecurityTest}.
     */
    @Test
    @Tag("AC-150")
    void onlyManagersEditStatuses() {
        String project = freshProject("권한");
        String done = statusId(world.manager1(), project, "Done");
        Map<String, Object> before = status(world.viewer1(), project, done);
        for (Client client : List.of(world.pmember1().browser(), world.viewer1().browser())) {
            client.post(statusesPath(project), body("IN_PROGRESS", "x")).expectProblem(403, "ACCESS_DENIED");
            client.patch(statusPath(done), Map.of("version", 0, "nameKo", "x")).expectProblem(403, "ACCESS_DENIED");
        }
        ApiResponse missingProject = world.outsider().browser()
                .post(statusesPath(UUID.randomUUID().toString()), body("IN_PROGRESS", "x"));
        ApiResponse missingStatus = world.outsider().browser()
                .patch(statusPath(UUID.randomUUID().toString()), Map.of("version", 0, "nameKo", "x"));
        for (Client client : List.of(world.wsmember2().browser(), world.outsider().browser())) {
            assertThat(client.post(statusesPath(project), body("IN_PROGRESS", "x")).expectProblem(404, "RESOURCE_NOT_FOUND")
                    .problemWithoutTraceAndInstance()).isEqualTo(missingProject.problemWithoutTraceAndInstance());
            assertThat(client.patch(statusPath(done), Map.of("version", 0, "nameKo", "x"))
                    .expectProblem(404, "RESOURCE_NOT_FOUND").problemWithoutTraceAndInstance())
                    .isEqualTo(missingStatus.problemWithoutTraceAndInstance());
        }
        assertThat(status(world.viewer1(), project, done)).isEqualTo(before);
        assertThat(activeStatuses(world.viewer1(), project)).hasSize(4);

        createStatus(world.admin1(), project, "IN_PROGRESS", "암묵적 MANAGER");
        updateStatus(world.owner1(), project, done, Map.of("nameKo", "완료됨")).expectStatus(200);
    }

    /** 보관된 프로젝트는 읽기 전용 — 상태 추가·수정 409 {@code PROJECT_ARCHIVED}(역할 403 이 먼저), 읽기는 된다. */
    @Test
    @Tag("TS-12")
    void archivedProjectsRejectStatusWrites() {
        String project = freshProject("보관 프로젝트");
        String done = statusId(world.manager1(), project, "Done");
        world.manager1().browser().post("/api/v1/projects/" + project + "/archive",
                Map.of("version", projectVersion(world.manager1(), project))).expectStatus(200);

        world.manager1().browser().post(statusesPath(project), body("IN_PROGRESS", "x"))
                .expectProblem(409, "PROJECT_ARCHIVED");
        world.manager1().browser().patch(statusPath(done), Map.of("version", 0, "nameKo", "x"))
                .expectProblem(409, "PROJECT_ARCHIVED");
        // 오래된 version 이어도 보관(바깥)이 먼저
        world.manager1().browser().patch(statusPath(done), Map.of("version", 7, "nameKo", "x"))
                .expectProblem(409, "PROJECT_ARCHIVED");
        world.pmember1().browser().patch(statusPath(done), Map.of("version", 0, "nameKo", "x"))
                .expectProblem(403, "ACCESS_DENIED");
        assertThat(activeStatuses(world.viewer1(), project)).hasSize(4);
        assertThat(status(world.viewer1(), project, done)).containsEntry("version", 0).containsEntry("nameKo", "완료");
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────

    private String freshProject(String name) {
        String project = createProject(world.manager1(), world.w1(), name + " " + UUID.randomUUID().toString().substring(0, 8));
        addProjectMember(world.manager1(), project, world.pmember1(), "MEMBER");
        addProjectMember(world.manager1(), project, world.viewer1(), "VIEWER");
        return project;
    }

    private long defaultCount(String project) {
        return jdbc.sql("SELECT COUNT(*) FROM workflow_statuses WHERE project_id = :p AND is_default = 1")
                .param("p", UUID.fromString(project)).query(Long.class).single();
    }

    private static Map<String, Object> body(String category, String name) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("category", category);
        body.put("nameKo", name);
        body.put("nameEn", name);
        return body;
    }

    private static Map<String, Object> with(Map<String, Object> body, String key, Object value) {
        Map<String, Object> copy = new LinkedHashMap<>(body);
        copy.put(key, value);
        return copy;
    }
}
