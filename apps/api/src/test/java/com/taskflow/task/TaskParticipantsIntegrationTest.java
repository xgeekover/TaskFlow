package com.taskflow.task;

import static com.taskflow.support.api.ProjectWorld.addProjectMember;
import static com.taskflow.support.api.TaskApi.createTask;
import static com.taskflow.support.api.TaskApi.taskPath;
import static com.taskflow.task.TaskCreateIntegrationTest.assertField;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 참여자 전체 교체 (계약 {@code replaceTaskParticipants}, AC-183~AC-186, D-020·D-047) — 참여자는 프로젝트 구성원(역할 무관), 참여는
 * 권한을 주지 않는다, 최대 50명, 목록 안 중복 400, 전체 교체·멱등.
 */
class TaskParticipantsIntegrationTest extends IntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private TestApi api;

    @BeforeEach
    void setUp() {
        api = new TestApi(mockMvc);
    }

    /** AC-183: 목록 안 중복 400(DUPLICATE, 변화 없음) · 같은 집합을 두 번 — 둘 다 200, 두 번째는 변경 없음(version 유지). */
    @Test
    @Tag("TS-03")
    @Tag("AC-183")
    void duplicatesAreRejectedAndReplacingIsIdempotent() {
        ProjectWorld world = ProjectWorld.create(api, "pdup");
        String t1 = TaskApi.createTask(world.pmember1(), world.p1(), "T1");
        String viewer = world.viewer1().id().toString();
        String member = world.pmember1().id().toString();

        assertField(TaskApi.put(world.pmember1(), t1, Map.of("version", 0, "participantIds", List.of(viewer, viewer))),
                "participantIds", "DUPLICATE");
        assertThat(TaskApi.version(world.pmember1(), t1)).isZero();

        ApiResponse first = TaskApi.put(world.pmember1(), t1, Map.of("version", 0,
                "participantIds", List.of(viewer, member))).expectStatus(200);
        assertThat(first.<List<String>>json("$.participantIds")).containsExactlyInAnyOrder(viewer, member);
        assertThat(first.<Integer>json("$.version")).isEqualTo(1);
        ApiResponse second = TaskApi.put(world.pmember1(), t1, Map.of("version", 1,
                "participantIds", List.of(member, viewer))).expectStatus(200);
        assertThat(second.<Integer>json("$.version")).as("같은 집합 — 변경 없음").isEqualTo(1);
        assertThat(second.<List<String>>json("$.participantIds")).containsExactlyInAnyOrder(viewer, member);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM task_participants WHERE task_id = :t")
                .param("t", UUID.fromString(t1)).query(Long.class).single()).isEqualTo(2);

        // 참여자 목록·표시 요약은 같은 순서(표시 이름 → id)
        List<String> ids = second.json("$.participantIds");
        List<String> summaryIds = second.json("$.participants[*].id");
        assertThat(summaryIds).isEqualTo(ids);

        // 빈 배열 = 모두 제거
        assertThat(TaskApi.put(world.pmember1(), t1, Map.of("version", 1, "participantIds", List.of()))
                .expectStatus(200).<List<String>>json("$.participantIds")).isEmpty();
    }

    /**
     * AC-184: 비구성원 422 · 51명 400(TOO_LONG) · 명시적 구성원 50명인 프로젝트에서 정확히 50명 200 · VIEWER 도 참여자 가능 — 실패한
     * 요청은 모두 변화 없음. 50명 경계 픽스처는 SQL 로 준비한다(DI-4 예외).
     */
    @Test
    @Tag("TS-03")
    @Tag("AC-184")
    void participantsMustBeMembersAndAtMostFifty() {
        ProjectWorld world = ProjectWorld.create(api, "pfifty");
        String t1 = TaskApi.createTask(world.pmember1(), world.p1(), "T1");

        TaskApi.put(world.pmember1(), t1, Map.of("version", 0,
                "participantIds", List.of(world.wsmember2().id().toString()))).expectProblem(422, "PARTICIPANT_NOT_ALLOWED");
        TaskApi.put(world.pmember1(), t1, Map.of("version", 0,
                "participantIds", List.of(world.owner1().id().toString()))).expectProblem(422, "PARTICIPANT_NOT_ALLOWED");
        List<String> fiftyOne = IntStream.range(0, 51).mapToObj(i -> UUID.randomUUID().toString()).toList();
        assertField(TaskApi.put(world.pmember1(), t1, Map.of("version", 0, "participantIds", fiftyOne)),
                "participantIds", "TOO_LONG");
        assertThat(TaskApi.version(world.pmember1(), t1)).isZero();
        TaskApi.put(world.pmember1(), t1, Map.of("version", 0,
                "participantIds", List.of(world.viewer1().id().toString()))).expectStatus(200);

        // 명시적 구성원 50명(manager1·pmember1·viewer1 + 47명)
        List<String> fifty = new ArrayList<>(List.of(world.manager1().id().toString(), world.pmember1().id().toString(),
                world.viewer1().id().toString()));
        for (int i = 0; i < 47; i++) {
            fifty.add(insertProjectMember(world, i).toString());
        }
        String t50 = TaskApi.createTask(world.pmember1(), world.p1(), "T50");
        ApiResponse full = TaskApi.put(world.pmember1(), t50, Map.of("version", 0, "participantIds", fifty))
                .expectStatus(200);
        assertThat(full.<List<String>>json("$.participantIds")).hasSize(50).containsExactlyInAnyOrderElementsOf(fifty);
        assertThat(full.<List<Object>>json("$.participants")).hasSize(50);
    }

    /** AC-185: 담당 지정만으로 참여자가 되지 않는다 · 담당자와 겹치는 참여자 허용. 활동 이력 PARTICIPANTS(이전/이후 목록). */
    @Test
    @Tag("AC-185")
    void assigneesAreNotParticipantsAutomaticallyButMayAlsoParticipate() throws Exception {
        ProjectWorld world = ProjectWorld.create(api, "passign");
        String t1 = createTask(world.pmember1(), world.p1(), "T1", Map.of("assigneeId",
                world.pmember1().id().toString())).json("$.id");
        assertThat(TaskApi.get(world.pmember1(), t1).<List<String>>json("$.participantIds")).isEmpty();

        TaskApi.replaceParticipants(world.pmember1(), t1, List.of(world.pmember1().id(), world.viewer1().id()))
                .expectStatus(200);
        TaskApi.replaceParticipants(world.pmember1(), t1, List.of(world.viewer1().id())).expectStatus(200);

        List<Map<String, Object>> rows = jdbc.sql("""
                SELECT cause, old_value, new_value FROM task_activities
                 WHERE task_id = :t AND field = 'PARTICIPANTS' ORDER BY id
                """).param("t", UUID.fromString(t1)).query().listOfRows();
        assertThat(rows).hasSize(2).allSatisfy(row -> assertThat(row.get("cause")).isEqualTo("USER"));
        JsonNode firstOld = JSON.readTree(rows.get(0).get("old_value").toString());
        JsonNode firstNew = JSON.readTree(rows.get(0).get("new_value").toString());
        JsonNode secondNew = JSON.readTree(rows.get(1).get("new_value").toString());
        assertThat(firstOld.isArray() && firstOld.isEmpty()).isTrue();
        assertThat(firstNew.size()).isEqualTo(2);
        assertThat(secondNew.size()).isEqualTo(1);
        assertThat(secondNew.get(0).get("id").stringValue()).isEqualTo(world.viewer1().id().toString());
        assertThat(secondNew.get(0).get("displayName").stringValue()).isEqualTo(world.viewer1().displayName());
    }

    /** AC-186: 참여는 권한이 아니다 — 프로젝트에서 제거되면 참여자 목록에서 빠지고 조회는 404. */
    @Test
    @Tag("AC-186")
    void participationGrantsNoAccess() {
        ProjectWorld world = ProjectWorld.create(api, "paccess");
        String t1 = TaskApi.createTask(world.pmember1(), world.p1(), "T1");
        TaskApi.replaceParticipants(world.pmember1(), t1, List.of(world.viewer1().id())).expectStatus(200);
        TaskApi.get(world.viewer1(), t1);

        world.manager1().browser().delete("/api/v1/projects/" + world.p1() + "/members/" + world.viewer1().id())
                .expectStatus(204);
        assertThat(TaskApi.get(world.pmember1(), t1).<List<String>>json("$.participantIds")).isEmpty();
        world.viewer1().browser().get(taskPath(t1)).expectProblem(404, "RESOURCE_NOT_FOUND");
    }

    /** AC-347 · AC-052: version 없으면 400, 오래된 version 409, 보관된 Task 409, VIEWER 403, 비구성원 404. */
    @Test
    @Tag("AC-347")
    @Tag("AC-346")
    void replacingRequiresTheVersionAndAWritableTask() {
        ProjectWorld world = ProjectWorld.create(api, "pguard");
        String t1 = TaskApi.createTask(world.pmember1(), world.p1(), "T1");
        assertField(TaskApi.put(world.pmember1(), t1, Map.of("participantIds", List.of())), "version", "REQUIRED");
        assertField(TaskApi.put(world.pmember1(), t1, Map.of("version", 0)), "participantIds", "REQUIRED");
        ApiResponse stale = TaskApi.put(world.pmember1(), t1, Map.of("version", 7, "participantIds", List.of()))
                .expectProblem(409, "VERSION_CONFLICT");
        assertThat(stale.<Integer>json("$.currentVersion")).isZero();
        TaskApi.put(world.viewer1(), t1, Map.of("version", 0, "participantIds", List.of()))
                .expectProblem(403, "ACCESS_DENIED");
        TaskApi.put(world.wsmember2(), t1, Map.of("version", 0, "participantIds", List.of()))
                .expectProblem(404, "RESOURCE_NOT_FOUND");
        TaskApi.archive(world.pmember1(), t1).expectStatus(200);
        TaskApi.put(world.pmember1(), t1, Map.of("version", 1, "participantIds", List.of()))
                .expectProblem(409, "TASK_ARCHIVED");
        addProjectMember(world.manager1(), world.p1(), world.wsmember2(), "VIEWER");
        TaskApi.put(world.wsmember2(), t1, Map.of("version", 1, "participantIds", List.of()))
                .expectProblem(403, "ACCESS_DENIED");
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────

    /** 사용자·워크스페이스 멤버십·프로젝트 멤버십을 SQL 로 만든다(로그인하지 않는 상한 경계 픽스처). */
    private UUID insertProjectMember(ProjectWorld world, int index) {
        UUID user = UUID.randomUUID();
        LocalDateTime now = LocalDateTime.of(2026, 10, 25, 3, 0);
        jdbc.sql("""
                INSERT INTO users (id, email, password_hash, display_name, locale, time_zone, version, created_at, updated_at)
                VALUES (:id, :email, '{bcrypt}fixture', :name, 'ko', 'Asia/Seoul', 0, :now, :now)
                """).param("id", user).param("email", "fifty-" + user + "@example.com")
                .param("name", "참여자 " + index).param("now", now).update();
        jdbc.sql("""
                INSERT INTO workspace_members (workspace_id, user_id, workspace_type, role, version, joined_at, updated_at)
                VALUES (:w, :u, 'TEAM', 'MEMBER', 0, :now, :now)
                """).param("w", world.w1Id()).param("u", user).param("now", now).update();
        jdbc.sql("""
                INSERT INTO project_members (project_id, user_id, workspace_id, role, version, joined_at, updated_at)
                VALUES (:p, :u, :w, 'VIEWER', 0, :now, :now)
                """).param("p", world.p1Id()).param("u", user).param("w", world.w1Id()).param("now", now).update();
        return user;
    }
}
