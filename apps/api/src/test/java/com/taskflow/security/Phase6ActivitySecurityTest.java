package com.taskflow.security;

import static com.taskflow.support.api.CustomFieldApi.setValues;
import static com.taskflow.support.api.CustomFieldApi.value;
import static com.taskflow.support.api.NotificationApi.activitiesPath;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.AttachmentApi;
import com.taskflow.support.api.AttachmentApi.Samples;
import com.taskflow.support.api.Client;
import com.taskflow.support.api.CustomFieldApi;
import com.taskflow.support.api.MilestoneApi;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.support.api.WorkflowApi;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * P6-T06 — 활동 이력 조회({@code listTaskActivities}, 테스트 전략 §6.2 M-15, D-027·D-044·D-046·D-048 A-02) 반증. 구현 작업자의
 * {@code task.TaskActivityListIntegrationTest} 는 OTHER·NONMEM 의 활성 Task 하나와 기본 정렬을 덮었다 — 여기서는 접근을 잃은 세 종류(프로젝트
 * 제거·워크스페이스 제거·ADMIN 강등) × 대상 상태(보관 Task·하위 Task·보관 프로젝트) × 다른 종류의 ID, 설명 본문 카나리, 그리고 <b>스냅샷이
 * 같은 프로젝트의 것만 담는지</b>(P5-T06 제안 — {@code DEPENDENCY_*}·{@code MILESTONE}·{@code PARENT_TASK}·{@code ASSIGNEE}·
 * {@code CUSTOM_FIELD}·첨부)를 본다.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class Phase6ActivitySecurityTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private TestApi api;
    private SecurityWorld world;
    /** 풍부한 이력을 가진 Task — 여러 테스트가 읽기만 한다. */
    private String rich;
    private History history;

    @BeforeAll
    void createWorld() {
        api = new TestApi(mockMvc);
        world = SecurityWorld.create(api, "p6act");
        history = buildRichHistory();
        rich = history.task();
    }

    // ── M-15 · IDOR ──────────────────────────────────────────────────────────────

    /**
     * 읽을 수 없는 사람(다른 워크스페이스·같은 워크스페이스 비구성원·<b>프로젝트에서 제거된 이전 구성원·워크스페이스에서 제거된 이전 구성원·강등된
     * 워크스페이스 ADMIN</b>)에게 활동 이력은 대상 상태(활성·보관 Task·하위 Task·보관 프로젝트의 활성/보관 Task)와 무관하게 무작위 UUID 와
     * problem 필드 단위로 같은 404 이고, 다른 종류의 ID(첨부·프로젝트·마일스톤·의존성·상태·사용자·워크스페이스)를 Task 자리에 넣어도 같다.
     * 읽을 수 있는 사람(VIEWER·참여자 VIEWER·MEMBER·MANAGER·암묵적 MANAGER 둘)은 같은 대상을 모두 200 으로 읽는다(보관 포함 — 계약).
     * 비인증은 401.
     */
    @Test
    @Tag("M-15")
    void historyIsHiddenExactlyLikeARandomIdFromEveryoneWhoCannotReadIt() {
        RegisteredUser removed = joinProject("removed");
        RegisteredUser departed = joinProject("departed");
        RegisteredUser formerAdmin = api.register("p6act-former-admin");
        ProjectWorld.addWorkspaceMember(world.owner, world.w1, formerAdmin, "ADMIN");
        Map<String, String> tasks = new LinkedHashMap<>();
        tasks.put("풍부한 이력", rich);
        String archived = TaskApi.createTask(world.member, world.project, "secret-보관될 업무");
        TaskApi.archive(world.member, archived).expectStatus(200);
        tasks.put("보관 Task", archived);
        tasks.put("하위 Task", TaskApi.createSubtask(world.member, world.project, rich, "secret-하위"));
        String closed = world.freshProject(world.uniqueName("secret-보관 프로젝트"), false);
        String closedActive = TaskApi.createTask(world.member, closed, "secret-보관 프로젝트 활성");
        String closedArchived = TaskApi.createTask(world.member, closed, "secret-보관 프로젝트 보관");
        TaskApi.archive(world.member, closedArchived).expectStatus(200);
        world.manager.browser().post("/api/v1/projects/" + closed + "/archive",
                Map.of("version", ProjectWorld.projectVersion(world.manager, closed))).expectStatus(200);
        tasks.put("보관 프로젝트 활성 Task", closedActive);
        tasks.put("보관 프로젝트 보관 Task", closedArchived);
        Map<String, String> kinds = new LinkedHashMap<>();
        kinds.put("첨부 ID", history.attachment());
        kinds.put("프로젝트 ID", world.project);
        kinds.put("마일스톤 ID", history.milestone());
        kinds.put("의존성 ID", history.dependency());
        kinds.put("상태 ID", WorkflowApi.statusId(world.manager, world.project, "In Progress"));
        kinds.put("사용자 ID", world.member.id().toString());
        kinds.put("워크스페이스 ID", world.w1);

        world.manager.browser().delete("/api/v1/projects/" + world.project + "/members/" + removed.id()).expectStatus(204);
        world.owner.browser().delete("/api/v1/workspaces/" + world.w1 + "/members/" + departed.id()).expectStatus(204);
        changeWorkspaceRole(formerAdmin, "MEMBER");

        SoftAssertions softly = new SoftAssertions();
        for (RegisteredUser stranger : List.of(world.outsider, world.nonMember, removed, departed, formerAdmin)) {
            Client browser = stranger.browser();
            Map<String, Object> absent = browser.get(activitiesPath(UUID.randomUUID().toString()))
                    .expectProblem(404, "RESOURCE_NOT_FOUND").problemWithoutTraceAndInstance();
            Map<String, String> probes = new LinkedHashMap<>(tasks);
            probes.putAll(kinds);
            probes.forEach((label, id) -> {
                ApiResponse response = browser.get(activitiesPath(id));
                softly.assertThat(response.code() == null ? Map.of() : response.problemWithoutTraceAndInstance())
                        .as("%s × %s", stranger.displayName(), label).isEqualTo(absent);
                softly.assertThat(response.body()).as("%s × %s — 이름 없음", stranger.displayName(), label)
                        .doesNotContain("secret-");
            });
        }
        for (RegisteredUser reader : List.of(world.viewer, world.member, world.manager, world.admin, world.owner)) {
            tasks.forEach((label, id) -> softly.assertThat(reader.browser().get(activitiesPath(id)).status())
                    .as("%s × %s", reader.displayName(), label).isEqualTo(200));
        }
        softly.assertThat(api.anonymous().get(activitiesPath(rich)).code()).isEqualTo("AUTHENTICATION_REQUIRED");
        softly.assertAll();
    }

    /**
     * 쿼리 판정(정렬 허용 목록·페이지 범위)은 리소스 접근보다 먼저다 — 읽을 수 없는 사람에게도, 무작위 UUID 에도 같은 400 이라 쿼리로 존재를
     * 캐지 못한다(D-071 방식). 정렬은 {@code createdAt}·{@code createdAt,asc|desc} 하나뿐(대문자 방향·다른 열·세 번째 조각·SQL 조각·인코딩된
     * 쉼표·빈 값 400), 크기 1~100, 아주 먼 페이지는 빈 페이지(500 아님).
     */
    @Test
    @Tag("V-03")
    void historyQueriesAreCheckedBeforeAccessAndBoundTheWork() {
        List<String> bad = List.of("sort=createdAt,DESC", "sort=CreatedAt", "sort=createdAt,desc,id", "sort=createdAt;drop",
                "sort=", "sort=createdAt%2Cdesc", "sort=createdAt&sort=createdAt", "sort=id", "size=0", "size=101",
                "size=1.5", "page=-1", "page=2147483648");
        String random = UUID.randomUUID().toString();
        SoftAssertions softly = new SoftAssertions();
        for (String query : bad) {
            ApiResponse reader = world.viewer.browser().get(activitiesPath(rich) + "?" + query);
            softly.assertThat(reader.code()).as("읽는 사람 %s", query).isEqualTo("VALIDATION_FAILED");
            ApiResponse stranger = world.outsider.browser().get(activitiesPath(rich) + "?" + query);
            ApiResponse absent = world.outsider.browser().get(activitiesPath(random) + "?" + query);
            softly.assertThat(stranger.problemWithoutTraceAndInstance()).as("외부인 %s — 400 이 404 보다 먼저", query)
                    .isEqualTo(absent.problemWithoutTraceAndInstance()).isEqualTo(reader.problemWithoutTraceAndInstance());
        }
        softly.assertThat(world.viewer.browser().get(activitiesPath(rich) + "?page=2147483647&size=100").expectStatus(200)
                .<List<Object>>json("$.items")).isEmpty();
        softly.assertAll();
    }

    // ── 노출 (D-044·D-046, 계약 TaskActivity) ────────────────────────────────────────────

    /**
     * Task 설명은 이력에 들어가지 않는다 — 생성·두 번의 설명 변경 뒤 {@code DESCRIPTION} 항목의 이전/이후 값은 둘 다 null 이고, 설명 본문
     * 카나리가 활동 이력 응답 어디에도 없다(D-044). DB 의 {@code task_activities} 행에도 없다.
     */
    @Test
    @Tag("D-044")
    void descriptionTextNeverEntersTheHistory() {
        List<Map<String, Object>> items = activities(world.viewer, rich);
        List<Map<String, Object>> descriptions = items.stream().filter(item -> "DESCRIPTION".equals(item.get("field")))
                .toList();
        assertThat(descriptions).as("설명 변경 두 번").hasSize(2).allSatisfy(item -> {
            assertThat(item.get("oldValue")).isNull();
            assertThat(item.get("newValue")).isNull();
        });
        assertThat(world.viewer.browser().get(activitiesPath(rich) + "?size=100").body()).doesNotContain(history.canary());
        assertThat(jdbc.sql("SELECT COUNT(*) FROM task_activities WHERE task_id = ? AND (old_value LIKE ? OR new_value LIKE ?)")
                .param(rich).param("%" + history.canary() + "%").param("%" + history.canary() + "%").query(Integer.class)
                .single()).as("DB 에도 없다").isZero();
    }

    /**
     * 스냅샷(이전/이후 값)이 가리키는 모든 엔터티 — Task·마일스톤·상태·의존성·첨부·사용자 정의 필드 — 는 <b>그 Task 의 프로젝트</b>의 것이고,
     * 사람은 그 프로젝트에서 행동했거나 배정·참여·값으로 지정됐던 사람뿐이다(다른 프로젝트·워크스페이스의 정보가 섞이지 않는다 — 의존성·
     * 마일스톤·부모·담당자·참여자·사용자 정의 필드는 같은 프로젝트를 복합 FK 가 강제한다, D-019). 이메일은 어디에도 없다(UserSummary).
     *
     * <p>기록(결함 아님 — 계약 {@code TaskActivity} 표대로): 스냅샷은 그 시점의 표시 값이라 <b>지운 첨부의 파일명</b>과 <b>프로젝트에서 제거된
     * 사람의 표시 이름</b>이 이력에 남고, 나중에 들어온 VIEWER 도 그것을 읽는다.
     */
    @Test
    @Tag("P5-T06")
    void snapshotsOnlyEverNameEntitiesOfTheSameProject() {
        ApiResponse page = world.viewer.browser().get(activitiesPath(rich) + "?size=100").expectStatus(200);
        List<Map<String, Object>> items = page.json("$.items");
        Set<String> referenced = new LinkedHashSet<>();
        Set<String> users = new LinkedHashSet<>();
        Set<String> dependencies = new LinkedHashSet<>();
        for (Map<String, Object> item : items) {
            collect(item.get("oldValue"), item.get("field"), referenced, users, dependencies);
            collect(item.get("newValue"), item.get("field"), referenced, users, dependencies);
            if (item.get("actor") instanceof Map<?, ?> actor) {
                users.add((String) actor.get("id"));
            }
            if (item.get("customFieldId") != null) {
                referenced.add((String) item.get("customFieldId"));
            }
        }
        SoftAssertions softly = new SoftAssertions();
        softly.assertThat(items).extracting(item -> (String) item.get("type")).as("이력의 종류")
                .contains("CREATED", "UPDATED", "DEPENDENCY_ADDED", "DEPENDENCY_REMOVED", "ATTACHMENT_ADDED",
                        "ATTACHMENT_DELETED");
        softly.assertThat(items).extracting(item -> (String) item.get("field")).as("바뀐 항목")
                .contains("TITLE", "DESCRIPTION", "STATUS", "ASSIGNEE", "PARTICIPANTS", "PARENT_TASK", "MILESTONE",
                        "CUSTOM_FIELD");
        for (String id : referenced) {
            softly.assertThat(projectOf(id)).as("스냅샷이 가리키는 %s 의 프로젝트", id).isEqualTo(world.project);
        }
        softly.assertThat(users).as("사람은 이 프로젝트의 행위자·배정·참여·값의 사람뿐")
                .isSubsetOf(history.people());
        softly.assertThat(dependencies).as("의존성 ID 는 이 Task 의 것(삭제되면 행은 없다 — 상대 Task 는 위에서 같은 프로젝트로 확인)")
                .containsExactly(history.dependency());
        softly.assertThat(page.body()).as("이메일 없음").doesNotContain("@example.com");
        softly.assertThat(page.body()).as("기록 — 지운 첨부의 파일명이 남는다(계약)").contains(history.deletedFileName());
        softly.assertThat(page.body()).as("기록 — 제거된 사람의 표시 이름이 남는다(계약)")
                .contains(history.removedDisplayName());
        softly.assertThat(page.body()).as("다른 프로젝트의 미끼 제목 없음").doesNotContain(history.decoy());
        softly.assertAll();
    }

    // ── 이력 만들기 ────────────────────────────────────────────────────────────────

    private record History(String task, String attachment, String milestone, String dependency, String canary,
            String deletedFileName, String removedDisplayName, String decoy, Set<String> people) {
    }

    /**
     * 공유 프로젝트의 Task 하나에 이력 종류를 고루 남긴다: 생성(설명 카나리) → 설명 변경 → 제목 → 상태 → 담당자(나중에 제거될 사람) → 참여자 →
     * 부모 지정·해제 → 마일스톤 연결·해제 → 의존성 추가·삭제 → USER 필드 값(그 사람) → 첨부 추가·삭제 → 그 사람을 프로젝트에서 제거(담당·값
     * 해제 — {@code MEMBER_REMOVED}). 미끼: 같은 워크스페이스의 다른 프로젝트에 비슷한 Task·마일스톤.
     */
    private History buildRichHistory() {
        String canary = "canary-설명-" + UUID.randomUUID().toString().substring(0, 8);
        RegisteredUser assignee = joinProject("assignee");
        String decoy = "decoy-" + UUID.randomUUID().toString().substring(0, 8);
        String elsewhere = world.freshProject(world.uniqueName("미끼"), false);
        String decoyTask = TaskApi.createTask(world.manager, elsewhere, decoy);
        MilestoneApi.createMilestone(world.manager, elsewhere, decoy, "2030-01-01");
        AttachmentApi.uploadToTask(world.manager, decoyTask, decoy + ".png", Samples.png());

        String task = TaskApi.createTask(world.manager, world.project, "이력 제목",
                Map.of("description", canary + " 처음")).json("$.id");
        TaskApi.patch(world.manager, task, Map.of("description", canary + " 두 번째")).expectStatus(200);
        TaskApi.patch(world.manager, task, Map.of("description", canary + " 세 번째")).expectStatus(200);
        TaskApi.patch(world.manager, task, Map.of("title", "이력 제목 2")).expectStatus(200);
        TaskApi.changeStatus(world.manager, task, WorkflowApi.statusId(world.manager, world.project, "In Progress"))
                .expectStatus(200);
        TaskApi.patch(world.manager, task, Map.of("assigneeId", assignee.id().toString())).expectStatus(200);
        TaskApi.replaceParticipants(world.manager, task, List.of(world.viewer.id())).expectStatus(200);
        String parent = TaskApi.createTask(world.manager, world.project, "부모");
        TaskApi.patch(world.manager, task, Map.of("parentTaskId", parent)).expectStatus(200);
        Map<String, Object> noParent = new HashMap<>();
        noParent.put("parentTaskId", null);
        TaskApi.patch(world.manager, task, noParent).expectStatus(200);
        String milestone = MilestoneApi.createMilestone(world.manager, world.project, "이력 마일스톤", "2030-01-01");
        MilestoneApi.link(world.manager, milestone, task).expectStatus(200);
        MilestoneApi.unlink(world.manager, milestone, task).expectStatus(204);
        String predecessor = TaskApi.createTask(world.manager, world.project, "선행");
        String dependency = TaskApi.dependency(world.manager, predecessor, task);
        world.manager.browser().delete(TaskApi.dependencyPath(task, dependency)).expectStatus(204);
        String reviewer = CustomFieldApi.createField(world.manager, world.project, "reviewer_" + UUID.randomUUID()
                .toString().substring(0, 6), "USER");
        setValues(world.manager, task, List.of(value(reviewer, "USER", assignee.id().toString()))).expectStatus(200);
        String deletedName = "지운-" + UUID.randomUUID().toString().substring(0, 8) + ".png";
        String attachment = AttachmentApi.uploadToTask(world.member, task, deletedName, Samples.png());
        AttachmentApi.delete(world.member.browser(), attachment).expectStatus(204);
        world.manager.browser().delete("/api/v1/projects/" + world.project + "/members/" + assignee.id())
                .expectStatus(204);

        Set<String> people = new LinkedHashSet<>(List.of(world.manager.id().toString(), world.member.id().toString(),
                world.viewer.id().toString(), assignee.id().toString()));
        return new History(task, attachment, milestone, dependency, canary, deletedName, assignee.displayName(), decoy,
                people);
    }

    /**
     * 스냅샷 값에서 엔터티 ID 를 모은다 — 사람 ID({@code ASSIGNEE}·{@code PARTICIPANTS}·USER 필드 값)와 의존성 ID(삭제되면 행이 없다)는 따로.
     */
    private static void collect(Object value, Object field, Set<String> entities, Set<String> users,
            Set<String> dependencies) {
        if (value instanceof Map<?, ?> map) {
            boolean person = "ASSIGNEE".equals(field) || "PARTICIPANTS".equals(field);
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                String key = (String) entry.getKey();
                Object inner = entry.getValue();
                if (inner instanceof String text && isUuid(text)) {
                    if (person && key.equals("id")) {
                        users.add(text);
                    } else if (key.equals("dependencyId")) {
                        dependencies.add(text);
                    } else if ("CUSTOM_FIELD".equals(field) && key.equals("value")) {
                        users.add(text); // USER 필드의 값 = 사용자 ID
                    } else {
                        entities.add(text);
                    }
                } else if (inner instanceof Map<?, ?> || inner instanceof List<?>) {
                    collect(inner, key.equals("task") ? "TASK" : field, entities, users, dependencies);
                }
            }
        } else if (value instanceof List<?> list) {
            for (Object element : list) {
                collect(element, field, entities, users, dependencies);
            }
        }
    }

    private static boolean isUuid(String text) {
        return text.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    }

    /** 엔터티 ID 의 프로젝트 — Task·마일스톤·상태·의존성·첨부(Task 를 거쳐)·사용자 정의 필드. 어디에도 없으면 null. */
    private String projectOf(String id) {
        List<String> found = new ArrayList<>();
        for (String sql : List.of("SELECT project_id FROM tasks WHERE id = ?",
                "SELECT project_id FROM milestones WHERE id = ?",
                "SELECT project_id FROM workflow_statuses WHERE id = ?",
                "SELECT project_id FROM task_dependencies WHERE id = ?",
                "SELECT t.project_id FROM attachments a JOIN tasks t ON t.id = a.task_id WHERE a.id = ?",
                "SELECT project_id FROM custom_field_definitions WHERE id = ?")) {
            found.addAll(jdbc.sql(sql).param(id).query(String.class).list());
        }
        return found.size() == 1 ? found.getFirst() : "찾은 수 " + found.size();
    }

    private static List<Map<String, Object>> activities(RegisteredUser viewer, String task) {
        return viewer.browser().get(activitiesPath(task) + "?size=100").expectStatus(200).json("$.items");
    }

    private RegisteredUser joinProject(String purpose) {
        RegisteredUser user = api.register("p6act-" + purpose);
        ProjectWorld.addWorkspaceMember(world.owner, world.w1, user, "MEMBER");
        ProjectWorld.addProjectMember(world.manager, world.project, user, "MEMBER");
        return user;
    }

    private void changeWorkspaceRole(RegisteredUser user, String role) {
        long version = jdbc.sql("SELECT version FROM workspace_members WHERE workspace_id = :w AND user_id = :u")
                .param("w", UUID.fromString(world.w1)).param("u", user.id()).query(Long.class).single();
        world.owner.browser().patch("/api/v1/workspaces/" + world.w1 + "/members/" + user.id(),
                Map.of("role", role, "version", version)).expectStatus(200);
    }
}
