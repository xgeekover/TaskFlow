package com.taskflow.milestone;

import static com.taskflow.support.api.MilestoneApi.createMilestone;
import static com.taskflow.support.api.MilestoneApi.milestonePath;
import static com.taskflow.support.api.MilestoneApi.milestonesPath;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.MilestoneApi;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 마일스톤 생성·수정·보관·복원·목록 (계약 {@code createMilestone}·{@code updateMilestone}·{@code archiveMilestone}·
 * {@code restoreMilestone}·{@code listMilestones}, D-023·D-047·D-048 A-18·D-055, FR-121~FR-123). 권한 행렬·존재 은닉은
 * {@link MilestoneAccessIntegrationTest}, 상한은 {@link MilestoneLimitIntegrationTest}, 연결은 {@link MilestoneTaskLinkIntegrationTest}.
 * 모든 응답은 계약 스키마로 검증된다({@code Client}).
 */
class MilestoneIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    private TestApi api;

    @BeforeEach
    void setUp() {
        api = new TestApi(mockMvc);
    }

    // ── 생성 ─────────────────────────────────────────────────────────────────────

    /** 새 마일스톤은 항상 OPEN·version 0, 이름은 앞뒤 공백을 지우고, 연결 Task 가 없으니 집계는 0·진행률 null(A-08). */
    @Test
    @Tag("AC-121")
    void aNewMilestoneStartsOpenAtVersionZeroWithEmptyCounts() {
        ProjectWorld world = ProjectWorld.create(api, "mscreate");
        ApiResponse created = createMilestone(world.manager1(), world.p1(), "  베타 출시  ", "2026-12-01",
                Map.of("description", "  첫 공개  "));
        Map<String, Object> body = created.jsonMap();
        assertThat(body).containsEntry("projectId", world.p1()).containsEntry("name", "베타 출시")
                .containsEntry("description", "첫 공개").containsEntry("dueDate", "2026-12-01")
                .containsEntry("status", "OPEN").containsEntry("archived", false).containsEntry("archivedAt", null)
                .containsEntry("version", 0);
        assertThat(body.get("createdAt")).isEqualTo(body.get("updatedAt"));
        assertThat(created.<Map<String, Object>>json("$.taskCounts")).isEqualTo(zeroCounts());
        assertThat(MilestoneApi.active(world.viewer1(), world.p1())).extracting(item -> item.get("id"))
                .containsExactly(created.<String>json("$.id"));
    }

    /** 생성 요청에 {@code status} 가 없다 — 보내면 400 UNKNOWN_FIELD(D-048 A-18). 아무것도 만들어지지 않는다. */
    @Test
    @Tag("AC-121")
    void sendingStatusOnCreateIsAnUnknownField() {
        ProjectWorld world = ProjectWorld.create(api, "msstatus");
        for (String status : List.of("OPEN", "COMPLETED")) {
            ApiResponse response = world.manager1().browser().post(milestonesPath(world.p1()),
                    Map.of("name", "상태 보냄", "dueDate", "2026-12-01", "status", status));
            response.expectProblem(400, "VALIDATION_FAILED");
            assertThat(response.<String>json("$.fieldErrors[0].field")).isEqualTo("status");
            assertThat(response.<String>json("$.fieldErrors[0].code")).isEqualTo("UNKNOWN_FIELD");
        }
        assertThat(MilestoneApi.active(world.manager1(), world.p1())).isEmpty();
    }

    /** 본문 검증(400) — 이름·목표일 필수, 길이(코드 포인트), 날짜 형식·범위(D-063). 형식이 맞는 남의 프로젝트 ID 여도 본문 오류가 먼저다. */
    @Test
    void createValidatesTheBody() {
        ProjectWorld world = ProjectWorld.create(api, "msvalid");
        String path = milestonesPath(world.p1());
        record Case(String label, Map<String, Object> body, String field, String code) {
        }
        Map<String, Object> nullName = new HashMap<>(Map.of("dueDate", "2026-12-01"));
        nullName.put("name", null);
        Map<String, Object> nullDue = new HashMap<>(Map.of("name", "이름"));
        nullDue.put("dueDate", null);
        List<Case> cases = List.of(
                new Case("이름 없음", Map.of("dueDate", "2026-12-01"), "name", "REQUIRED"),
                new Case("이름 null", nullName, "name", "REQUIRED"),
                new Case("이름 공백뿐(유니코드 공백 포함)", Map.of("name", " 　 ", "dueDate", "2026-12-01"), "name",
                        "REQUIRED"),
                new Case("이름 101자", Map.of("name", "가".repeat(101), "dueDate", "2026-12-01"), "name", "TOO_LONG"),
                new Case("설명 2001자", Map.of("name", "이름", "description", "a".repeat(2001), "dueDate", "2026-12-01"),
                        "description", "TOO_LONG"),
                new Case("목표일 없음", Map.of("name", "이름"), "dueDate", "REQUIRED"),
                new Case("목표일 null", nullDue, "dueDate", "REQUIRED"),
                new Case("목표일 형식", Map.of("name", "이름", "dueDate", "2026-13-01"), "dueDate", "INVALID_FORMAT"),
                new Case("목표일에 시각", Map.of("name", "이름", "dueDate", "2026-12-01T10:00:00"), "dueDate",
                        "INVALID_FORMAT"),
                new Case("목표일 범위 밖", Map.of("name", "이름", "dueDate", "0999-12-31"), "dueDate", "OUT_OF_RANGE"),
                new Case("이름이 숫자", Map.of("name", 123, "dueDate", "2026-12-01"), "name", "INVALID_FORMAT"),
                new Case("알 수 없는 필드", Map.of("name", "이름", "dueDate", "2026-12-01", "version", 0), "version",
                        "UNKNOWN_FIELD"));
        for (Case c : cases) {
            ApiResponse response = world.manager1().browser().post(path, c.body());
            response.expectProblem(400, "VALIDATION_FAILED");
            assertThat(response.<List<Map<String, Object>>>json("$.fieldErrors")).as(c.label())
                    .anySatisfy(error -> assertThat(error).containsEntry("field", c.field())
                            .containsEntry("code", c.code()));
        }
        world.manager1().browser().post(path, "{\"name\":").expectProblem(400, "MALFORMED_REQUEST");
        // 경계 — 100 코드 포인트(한글·이모지)·1000-01-01·9999-12-31 은 받는다
        createMilestone(world.manager1(), world.p1(), "😀".repeat(100), "1000-01-01");
        createMilestone(world.manager1(), world.p1(), "가".repeat(100), "9999-12-31",
                Map.of("description", "b".repeat(2000)));
        assertThat(MilestoneApi.active(world.manager1(), world.p1())).hasSize(2);
        // 본문 오류는 리소스 접근(404)보다 먼저다(README §2.2 — 경로 → 쿼리 → 본문 → 접근)
        world.outsider().browser().post(milestonesPath(world.p1()), Map.of("name", "이름"))
                .expectProblem(400, "VALIDATION_FAILED");
        world.manager1().browser().post(milestonesPath(UUID.randomUUID().toString()),
                Map.of("name", "이름", "dueDate", "2026-12-01")).expectProblem(404, "RESOURCE_NOT_FOUND");
    }

    /** 설명은 앞뒤 공백을 지우고 비면 null 로 저장한다(프로젝트 설명과 같다). */
    @Test
    void aBlankDescriptionIsStoredAsNull() {
        ProjectWorld world = ProjectWorld.create(api, "msdesc");
        ApiResponse created = createMilestone(world.manager1(), world.p1(), "설명 공백", "2026-12-01",
                Map.of("description", "   "));
        assertThat(created.<String>json("$.description")).isNull();
    }

    // ── 목록 ─────────────────────────────────────────────────────────────────────

    /** 기본은 보관되지 않은 것만, {@code archived=true} 는 보관된 것만 — 순서는 {@code dueDate} 오름차순 → {@code id}(D-045 P-09). */
    @Test
    void theListIsOrderedByDueDateThenIdAndSplitsArchived() {
        ProjectWorld world = ProjectWorld.create(api, "mslist");
        String late = createMilestone(world.manager1(), world.p1(), "늦음", "2027-03-01");
        String sameDayFirst = createMilestone(world.manager1(), world.p1(), "같은 날 1", "2026-12-15");
        String early = createMilestone(world.manager1(), world.p1(), "이름", "2026-11-20");
        String sameDaySecond = createMilestone(world.manager1(), world.p1(), "같은 날 2", "2026-12-15");
        String archivedLate = createMilestone(world.manager1(), world.p1(), "보관 늦음", "2027-01-01");
        String archivedEarly = createMilestone(world.manager1(), world.p1(), "보관 이름", "2026-01-01");
        MilestoneApi.archive(world.manager1(), world.p1(), archivedLate).expectStatus(200);
        MilestoneApi.archive(world.manager1(), world.p1(), archivedEarly).expectStatus(200);

        assertThat(MilestoneApi.active(world.viewer1(), world.p1())).extracting(item -> item.get("id"))
                .containsExactly(early, sameDayFirst, sameDaySecond, late);
        assertThat(sameDayFirst.compareTo(sameDaySecond)).as("UUIDv7 — 먼저 만든 것이 작다").isNegative();
        assertThat(MilestoneApi.archived(world.viewer1(), world.p1())).extracting(item -> item.get("id"))
                .containsExactly(archivedEarly, archivedLate);
        assertThat(world.viewer1().browser().get(milestonesPath(world.p1()) + "?archived=false").expectStatus(200)
                .<List<String>>json("$.items[*].id")).containsExactly(early, sameDayFirst, sameDaySecond, late);
        ApiResponse badQuery = world.viewer1().browser().get(milestonesPath(world.p1()) + "?archived=maybe");
        badQuery.expectProblem(400, "VALIDATION_FAILED");
        assertThat(badQuery.<String>json("$.fieldErrors[0].field")).isEqualTo("archived");
        assertThat(badQuery.<String>json("$.fieldErrors[0].code")).isEqualTo("INVALID_FORMAT");
        // 다른 프로젝트의 마일스톤은 섞이지 않는다
        String other = ProjectWorld.createProject(world.manager1(), world.w1(), "다른 프로젝트");
        createMilestone(world.manager1(), other, "남의 것", "2026-11-01");
        assertThat(MilestoneApi.active(world.viewer1(), world.p1())).hasSize(4);
    }

    // ── 수정 ─────────────────────────────────────────────────────────────────────

    /** 보낸 항목만 바뀌고 version 이 1 오른다. 설명 null 은 비운다. 연결된 Task 가 끝나지 않았어도 COMPLETED 로 바꿀 수 있다(FR-122). */
    @Test
    @Tag("AC-122")
    void updateChangesOnlyTheSentFields() {
        ProjectWorld world = ProjectWorld.create(api, "msupdate");
        String milestone = createMilestone(world.manager1(), world.p1(), "원래 이름", "2026-12-01",
                Map.of("description", "설명")).json("$.id");
        String unfinished = TaskApi.createTask(world.pmember1(), world.p1(), "아직 안 끝남");
        MilestoneApi.link(world.pmember1(), milestone, unfinished).expectStatus(200);

        ApiResponse renamed = MilestoneApi.update(world.manager1(), world.p1(), milestone,
                Map.of("name", "  새 이름  "));
        renamed.expectStatus(200);
        assertThat(renamed.jsonMap()).containsEntry("name", "새 이름").containsEntry("description", "설명")
                .containsEntry("dueDate", "2026-12-01").containsEntry("status", "OPEN").containsEntry("version", 1);
        assertThat(renamed.<String>json("$.updatedAt")).isNotEqualTo(renamed.json("$.createdAt"));

        Map<String, Object> clear = new HashMap<>();
        clear.put("description", null);
        clear.put("dueDate", "2027-01-15");
        clear.put("status", "COMPLETED");
        ApiResponse completed = MilestoneApi.update(world.manager1(), world.p1(), milestone, clear);
        completed.expectStatus(200);
        assertThat(completed.jsonMap()).containsEntry("description", null).containsEntry("dueDate", "2027-01-15")
                .containsEntry("status", "COMPLETED").containsEntry("version", 2);
        assertThat(completed.<Integer>json("$.taskCounts.notStarted")).as("연결된 미완료 Task 가 있어도 완료").isEqualTo(1);

        ApiResponse reopened = MilestoneApi.update(world.manager1(), world.p1(), milestone, Map.of("status", "OPEN"));
        reopened.expectStatus(200);
        assertThat(reopened.jsonMap()).containsEntry("status", "OPEN").containsEntry("version", 3);
    }

    /** 같은 값의 수정은 변경이 아니다 — version·updatedAt 그대로(D-055). 이름은 공백을 지운 값으로 비교한다. */
    @Test
    void aSameValueUpdateKeepsTheVersion() {
        ProjectWorld world = ProjectWorld.create(api, "mssame");
        ApiResponse created = createMilestone(world.manager1(), world.p1(), "이름", "2026-12-01",
                Map.of("description", "설명"));
        String milestone = created.json("$.id");
        ApiResponse same = MilestoneApi.update(world.manager1(), world.p1(), milestone,
                Map.of("name", " 이름 ", "description", "설명", "dueDate", "2026-12-01", "status", "OPEN"));
        same.expectStatus(200);
        assertThat(same.<Integer>json("$.version")).isZero();
        assertThat(same.<String>json("$.updatedAt")).isEqualTo(created.json("$.updatedAt"));
    }

    /** 수정 본문 검증(400) — version 만 보내면 객체 전체 오류, nullable 이 아닌 항목의 null·잘못된 enum·version 형식. */
    @Test
    void updateValidatesTheBody() {
        ProjectWorld world = ProjectWorld.create(api, "msuvalid");
        String milestone = createMilestone(world.manager1(), world.p1(), "이름", "2026-12-01");
        String path = milestonePath(milestone);
        ApiResponse onlyVersion = world.manager1().browser().patch(path, Map.of("version", 0));
        onlyVersion.expectProblem(400, "VALIDATION_FAILED");
        assertThat(onlyVersion.<String>json("$.fieldErrors[0].field")).isNull();
        assertThat(onlyVersion.<String>json("$.fieldErrors[0].code")).isEqualTo("REQUIRED");
        record Case(Map<String, Object> body, String field, String code) {
        }
        List<Case> cases = List.of(
                new Case(withNull("name"), "name", "REQUIRED"),
                new Case(withNull("dueDate"), "dueDate", "REQUIRED"),
                new Case(withNull("status"), "status", "REQUIRED"),
                new Case(Map.of("version", 0, "status", "DONE"), "status", "INVALID_VALUE"),
                new Case(Map.of("version", 0, "name", "  "), "name", "REQUIRED"),
                new Case(Map.of("version", 0, "description", "a".repeat(2001)), "description", "TOO_LONG"),
                new Case(Map.of("version", 0, "dueDate", "10000-01-01"), "dueDate", "INVALID_FORMAT"),
                new Case(Map.of("version", "0", "name", "x"), "version", "INVALID_FORMAT"),
                new Case(Map.of("name", "x"), "version", "REQUIRED"),
                new Case(Map.of("version", -1, "name", "x"), "version", "OUT_OF_RANGE"),
                new Case(Map.of("version", 0, "projectId", UUID.randomUUID().toString()), "projectId", "UNKNOWN_FIELD"));
        for (Case c : cases) {
            ApiResponse response = world.manager1().browser().patch(path, c.body());
            response.expectProblem(400, "VALIDATION_FAILED");
            assertThat(response.<List<Map<String, Object>>>json("$.fieldErrors")).as(c.body().toString())
                    .anySatisfy(error -> assertThat(error).containsEntry("field", c.field())
                            .containsEntry("code", c.code()));
        }
        assertThat(MilestoneApi.version(world.manager1(), world.p1(), milestone)).isZero();
    }

    /** 오래된 version — 수정·보관·복원 모두 409 VERSION_CONFLICT + currentVersion, 조용히 덮어쓰지 않는다(D-009). */
    @Test
    @Tag("TS-09")
    @Tag("AC-346")
    void aStaleVersionIsAConflict() {
        ProjectWorld world = ProjectWorld.create(api, "msstale");
        String milestone = createMilestone(world.manager1(), world.p1(), "이름", "2026-12-01");
        MilestoneApi.update(world.manager1(), world.p1(), milestone, Map.of("name", "먼저 바꿈")).expectStatus(200);

        ApiResponse update = world.admin1().browser().patch(milestonePath(milestone),
                Map.of("version", 0, "name", "나중 바꿈"));
        update.expectProblem(409, "VERSION_CONFLICT");
        assertThat(update.<Integer>json("$.currentVersion")).isEqualTo(1);
        world.admin1().browser().post(milestonePath(milestone) + "/archive", Map.of("version", 0))
                .expectProblem(409, "VERSION_CONFLICT");
        assertThat(MilestoneApi.milestone(world.viewer1(), world.p1(), milestone)).containsEntry("name", "먼저 바꿈")
                .containsEntry("archived", false).containsEntry("version", 1);

        MilestoneApi.archive(world.manager1(), world.p1(), milestone).expectStatus(200);
        ApiResponse restore = world.admin1().browser().post(milestonePath(milestone) + "/restore",
                Map.of("version", 1));
        restore.expectProblem(409, "VERSION_CONFLICT");
        assertThat(restore.<Integer>json("$.currentVersion")).isEqualTo(2);
    }

    // ── 보관·복원 ──────────────────────────────────────────────────────────────────

    /**
     * 보관·복원은 멱등 — 이미 그 상태면 변경 없이 200(version 검사도 하지 않는다, README §5). 보관하면 기본 목록에서 빠지고 보관된 목록에
     * 나온다. 보관된 마일스톤은 수정할 수 없다(409 MILESTONE_ARCHIVED — version 이 맞아도).
     */
    @Test
    @Tag("AC-123")
    void archiveAndRestoreAreIdempotentAndArchivedMilestonesAreReadOnly() {
        ProjectWorld world = ProjectWorld.create(api, "msarchive");
        String milestone = createMilestone(world.manager1(), world.p1(), "보관 대상", "2026-12-01");
        ApiResponse archived = MilestoneApi.archive(world.manager1(), world.p1(), milestone);
        archived.expectStatus(200);
        assertThat(archived.jsonMap()).containsEntry("archived", true).containsEntry("version", 1);
        assertThat(archived.<String>json("$.archivedAt")).isNotNull();

        ApiResponse again = world.manager1().browser().post(milestonePath(milestone) + "/archive",
                Map.of("version", 0));
        again.expectStatus(200);
        assertThat(again.<Integer>json("$.version")).as("멱등 — 오래된 version 이어도 그대로").isEqualTo(1);
        assertThat(again.<String>json("$.archivedAt")).isEqualTo(archived.json("$.archivedAt"));
        assertThat(MilestoneApi.active(world.viewer1(), world.p1())).isEmpty();
        assertThat(MilestoneApi.archived(world.viewer1(), world.p1())).extracting(item -> item.get("id"))
                .containsExactly(milestone);

        world.manager1().browser().patch(milestonePath(milestone), Map.of("version", 1, "name", "보관 중 수정"))
                .expectProblem(409, "MILESTONE_ARCHIVED");
        // MILESTONE_ARCHIVED 가 VERSION_CONFLICT 보다 먼저다(보관된 자신의 수정 — 원칙 ③)
        world.manager1().browser().patch(milestonePath(milestone), Map.of("version", 0, "name", "보관 중 수정"))
                .expectProblem(409, "MILESTONE_ARCHIVED");

        ApiResponse restored = MilestoneApi.restore(world.manager1(), world.p1(), milestone);
        restored.expectStatus(200);
        assertThat(restored.jsonMap()).containsEntry("archived", false).containsEntry("archivedAt", null)
                .containsEntry("version", 2);
        ApiResponse restoreAgain = world.manager1().browser().post(milestonePath(milestone) + "/restore",
                Map.of("version", 0));
        restoreAgain.expectStatus(200);
        assertThat(restoreAgain.<Integer>json("$.version")).isEqualTo(2);
        assertThat(MilestoneApi.archived(world.viewer1(), world.p1())).isEmpty();
    }

    /**
     * 보관된 프로젝트는 읽기 전용 — 마일스톤 쓰기 7종 중 쓰기 6종은 409 PROJECT_ARCHIVED(마일스톤의 상태·멱등 판정보다 먼저 —
     * README §2.2 "바깥부터"), 목록은 읽힌다.
     */
    @Test
    @Tag("TS-12")
    void anArchivedProjectFreezesItsMilestones() {
        ProjectWorld world = ProjectWorld.create(api, "msproj");
        String open = createMilestone(world.manager1(), world.p1(), "열림", "2026-12-01");
        String archived = createMilestone(world.manager1(), world.p1(), "보관", "2026-12-02");
        String linked = TaskApi.createTask(world.pmember1(), world.p1(), "연결됨");
        String loose = TaskApi.createTask(world.pmember1(), world.p1(), "연결 안 됨");
        MilestoneApi.link(world.pmember1(), open, linked).expectStatus(200);
        MilestoneApi.archive(world.manager1(), world.p1(), archived).expectStatus(200);
        world.manager1().browser().post("/api/v1/projects/" + world.p1() + "/archive", Map.of("version", 0))
                .expectStatus(200);

        world.manager1().browser().post(milestonesPath(world.p1()), Map.of("name", "새것", "dueDate", "2026-12-03"))
                .expectProblem(409, "PROJECT_ARCHIVED");
        world.manager1().browser().patch(milestonePath(open), Map.of("version", 0, "name", "x"))
                .expectProblem(409, "PROJECT_ARCHIVED");
        world.manager1().browser().patch(milestonePath(archived), Map.of("version", 1, "name", "x"))
                .expectProblem(409, "PROJECT_ARCHIVED");
        world.manager1().browser().post(milestonePath(open) + "/archive", Map.of("version", 0))
                .expectProblem(409, "PROJECT_ARCHIVED");
        world.manager1().browser().post(milestonePath(archived) + "/archive", Map.of("version", 1))
                .expectProblem(409, "PROJECT_ARCHIVED");
        world.owner1().browser().post(milestonePath(archived) + "/restore", Map.of("version", 1))
                .expectProblem(409, "PROJECT_ARCHIVED");
        world.pmember1().browser().post(MilestoneApi.tasksPath(open), Map.of("taskIds", List.of(loose)))
                .expectProblem(409, "PROJECT_ARCHIVED");
        world.pmember1().browser().delete(MilestoneApi.taskPath(open, linked)).expectProblem(409, "PROJECT_ARCHIVED");
        world.pmember1().browser().delete(MilestoneApi.taskPath(open, loose)).expectProblem(409, "PROJECT_ARCHIVED");

        assertThat(MilestoneApi.active(world.viewer1(), world.p1())).singleElement()
                .satisfies(item -> assertThat(item).containsEntry("id", open).containsEntry("version", 0)
                        .containsEntry("name", "열림"));
        assertThat(MilestoneApi.archived(world.viewer1(), world.p1())).extracting(item -> item.get("id"))
                .containsExactly(archived);
        assertThat(MilestoneApi.taskCounts(world.viewer1(), world.p1(), open)).containsEntry("total", 1);
    }

    /** 경로 ID 가 UUID 형식이 아니거나 없는 마일스톤이면 404(fieldErrors 없음 — README §3). */
    @Test
    void malformedOrUnknownMilestoneIdsAreNotFound() {
        ProjectWorld world = ProjectWorld.create(api, "msbadid");
        String random = UUID.randomUUID().toString();
        for (String id : List.of("not-a-uuid", random)) {
            world.manager1().browser().patch(milestonePath(id), Map.of("version", 0, "name", "x"))
                    .expectProblem(404, "RESOURCE_NOT_FOUND");
            world.manager1().browser().post(milestonePath(id) + "/archive", Map.of("version", 0))
                    .expectProblem(404, "RESOURCE_NOT_FOUND");
            world.manager1().browser().post(milestonePath(id) + "/restore", Map.of("version", 0))
                    .expectProblem(404, "RESOURCE_NOT_FOUND");
            world.manager1().browser().post(MilestoneApi.tasksPath(id), Map.of("taskIds", List.of(random)))
                    .expectProblem(404, "RESOURCE_NOT_FOUND");
            world.manager1().browser().delete(MilestoneApi.taskPath(id, random)).expectProblem(404, "RESOURCE_NOT_FOUND");
        }
        String milestone = createMilestone(world.manager1(), world.p1(), "있음", "2026-12-01");
        world.manager1().browser().delete(MilestoneApi.taskPath(milestone, "not-a-uuid"))
                .expectProblem(404, "RESOURCE_NOT_FOUND");
        world.manager1().browser().get("/api/v1/projects/not-a-uuid/milestones").expectProblem(404, "RESOURCE_NOT_FOUND");
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────

    private static Map<String, Object> zeroCounts() {
        Map<String, Object> counts = new LinkedHashMap<>(Map.of("total", 0, "notStarted", 0, "inProgress", 0, "done", 0,
                "cancelled", 0, "overdue", 0, "dueSoon", 0));
        counts.put("progress", null);
        return counts;
    }

    private static Map<String, Object> withNull(String field) {
        Map<String, Object> body = new HashMap<>(Map.of("version", 0));
        body.put(field, null);
        return body;
    }
}
