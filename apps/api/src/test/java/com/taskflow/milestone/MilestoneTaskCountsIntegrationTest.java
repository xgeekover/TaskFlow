package com.taskflow.milestone;

import static com.taskflow.support.api.MilestoneApi.createMilestone;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.MilestoneApi;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.support.api.WorkflowApi;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

/**
 * {@code Milestone.taskCounts} (TS-07·AC-125, D-015·D-026a·D-055·D-064) — task 가 {@code Project.taskCounts} 와 같은 판정식으로 센다:
 * 보관된 Task 제외, 완료(DONE)와 취소(CANCELLED)를 섞지 않음, 이름이 "완료"여도 IN_PROGRESS 면 진행 중, 진행률 = done ÷ (total −
 * cancelled) — 분모 0 이면 null(A-08), 지연·임박은 DONE·CANCELLED 제외이고 "오늘"은 <b>요청자의 시간대</b>(D-007). 같은 시드에서
 * {@code Project.taskCounts}·{@code Timeline.milestones[].taskCounts} 와 같은 값이다(셋을 경계 시드로 묶는 것은
 * {@code task.TaskCountsConsistencyIntegrationTest}).
 */
class MilestoneTaskCountsIntegrationTest extends IntegrationTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    @Autowired
    MockMvc mockMvc;

    private TestApi api;

    @BeforeEach
    void setUp() {
        api = new TestApi(mockMvc);
    }

    /**
     * AC-125 시드 — DONE 2 · CANCELLED 1 · IN_PROGRESS 2(그중 하나는 이름이 "완료") · 보관 1 → 진행률 0.5. 지연 1(진행 중의 어제)·임박 1
     * (진행 중의 모레) — 완료의 지난 마감·취소의 내일 마감·보관 Task 는 세지 않는다. 같은 시드의 {@code Project.taskCounts} 와 같다.
     */
    @Test
    @Tag("TS-07")
    @Tag("AC-125")
    void countsSeparateDoneFromCancelledAndMatchTheProjectCounts() {
        ProjectWorld world = ProjectWorld.create(api, "mscounts");
        LocalDate today = LocalDate.now(SEOUL);
        String done = WorkflowApi.statusId(world.manager1(), world.p1(), "Done");
        String cancelled = WorkflowApi.statusId(world.manager1(), world.p1(), "Cancelled");
        String doing = WorkflowApi.statusId(world.manager1(), world.p1(), "In Progress");
        String namedDone = WorkflowApi.createStatus(world.manager1(), world.p1(), "IN_PROGRESS", "완료");
        String milestone = createMilestone(world.manager1(), world.p1(), "AC-125", "2026-12-01");

        List<String> tasks = List.of(
                task(world, "완료 1", done, today.minusDays(5)),
                task(world, "완료 2", done, null),
                task(world, "취소", cancelled, today.plusDays(1)),
                task(world, "진행 중(지연)", doing, today.minusDays(1)),
                task(world, "이름만 완료(임박)", namedDone, today.plusDays(2)),
                task(world, "보관될 Task", doing, today.minusDays(3)));
        ApiResponse linked = MilestoneApi.link(world.pmember1(), milestone, tasks);
        linked.expectStatus(200);
        TaskApi.archive(world.pmember1(), tasks.getLast()).expectStatus(200);

        Map<String, Object> expected = counts(5, 0, 2, 2, 1, 1, 1, 0.5);
        assertThat(MilestoneApi.taskCounts(world.viewer1(), world.p1(), milestone)).isEqualTo(expected);
        assertThat(projectCounts(world.viewer1(), world.p1())).as("같은 시드의 Project.taskCounts 와 같다")
                .isEqualTo(expected);
        assertThat(timelineCounts(world.viewer1(), world.p1(), milestone)).as("같은 시드의 Timeline.milestones[].taskCounts")
                .isEqualTo(expected);
        assertThat(linked.<Map<String, Object>>json("$.taskCounts")).as("연결 응답(보관 전 — 보관 Task 도 진행 중·지연)")
                .isEqualTo(counts(6, 0, 3, 2, 1, 2, 1, 0.4));
        // 수정·보관·복원 응답도 같은 집계를 싣는다
        ApiResponse renamed = MilestoneApi.update(world.manager1(), world.p1(), milestone, Map.of("name", "바뀐 이름"));
        assertThat(renamed.<Map<String, Object>>json("$.taskCounts")).isEqualTo(expected);
        assertThat(MilestoneApi.archive(world.manager1(), world.p1(), milestone).<Map<String, Object>>json(
                "$.taskCounts")).isEqualTo(expected);
        assertThat(MilestoneApi.restore(world.manager1(), world.p1(), milestone).<Map<String, Object>>json(
                "$.taskCounts")).isEqualTo(expected);
    }

    /** 진행률 분모가 0 이면 null — Task 없음, 연결된 Task 가 전부 CANCELLED, 연결된 Task 가 전부 보관(A-08). 전부 DONE 이면 1. */
    @Test
    @Tag("TS-07")
    void progressIsNullWhenNothingCountsAndOneWhenEverythingIsDone() {
        ProjectWorld world = ProjectWorld.create(api, "msprogress");
        String done = WorkflowApi.statusId(world.manager1(), world.p1(), "Done");
        String cancelled = WorkflowApi.statusId(world.manager1(), world.p1(), "Cancelled");
        String empty = createMilestone(world.manager1(), world.p1(), "비어 있음", "2026-12-01");
        String allCancelled = createMilestone(world.manager1(), world.p1(), "전부 취소", "2026-12-02");
        String allArchived = createMilestone(world.manager1(), world.p1(), "전부 보관", "2026-12-03");
        String allDone = createMilestone(world.manager1(), world.p1(), "전부 완료", "2026-12-04");
        MilestoneApi.link(world.pmember1(), allCancelled, task(world, "취소 1", cancelled, null),
                task(world, "취소 2", cancelled, null)).expectStatus(200);
        String archived = TaskApi.createTask(world.pmember1(), world.p1(), "보관");
        MilestoneApi.link(world.pmember1(), allArchived, archived).expectStatus(200);
        TaskApi.archive(world.pmember1(), archived).expectStatus(200);
        MilestoneApi.link(world.pmember1(), allDone, task(world, "완료 1", done, null),
                task(world, "완료 2", done, null)).expectStatus(200);

        Map<String, Map<String, Object>> byName = new HashMap<>();
        MilestoneApi.active(world.viewer1(), world.p1()).forEach(item -> {
            @SuppressWarnings("unchecked")
            Map<String, Object> counts = (Map<String, Object>) item.get("taskCounts");
            byName.put((String) item.get("name"), counts);
        });
        assertThat(byName.get("비어 있음")).isEqualTo(counts(0, 0, 0, 0, 0, 0, 0, null));
        assertThat(byName.get("전부 취소")).isEqualTo(counts(2, 0, 0, 0, 2, 0, 0, null));
        assertThat(byName.get("전부 보관")).isEqualTo(counts(0, 0, 0, 0, 0, 0, 0, null));
        assertThat(byName.get("전부 완료")).isEqualTo(counts(2, 0, 0, 2, 0, 0, 0, 1.0));
        assertThat(empty).isNotNull();
    }

    /**
     * 지연·임박의 "오늘"은 요청한 사람의 시간대다 — 같은 Task(파고파고(UTC−11)의 오늘 마감)가 파고파고 사용자에게는 임박, 키리티마티(UTC+14)
     * 사용자에게는 지연이다(두 곳의 날짜는 늘 하루 이상 다르다). 두 사람 모두 {@code Project.taskCounts} 와 같은 값을 본다.
     */
    @Test
    void overdueAndDueSoonUseTheViewersTimeZone() {
        ProjectWorld world = ProjectWorld.create(api, "mszone");
        RegisteredUser west = world.pmember1();
        RegisteredUser east = world.viewer1();
        setTimeZone(west, "Pacific/Pago_Pago");
        setTimeZone(east, "Pacific/Kiritimati");
        String milestone = createMilestone(world.manager1(), world.p1(), "시간대", "2026-12-01");
        for (int attempt = 0; attempt < 2; attempt++) {
            LocalDate westToday = LocalDate.now(ZoneId.of("Pacific/Pago_Pago"));
            String task = task(world, "파고파고 오늘 마감 " + attempt, null, westToday);
            MilestoneApi.link(world.pmember1(), milestone, task).expectStatus(200);
            Map<String, Object> westCounts = MilestoneApi.taskCounts(west, world.p1(), milestone);
            Map<String, Object> eastCounts = MilestoneApi.taskCounts(east, world.p1(), milestone);
            Map<String, Object> westProject = projectCounts(west, world.p1());
            Map<String, Object> eastProject = projectCounts(east, world.p1());
            Map<String, Object> westTimeline = timelineCounts(west, world.p1(), milestone);
            Map<String, Object> eastTimeline = timelineCounts(east, world.p1(), milestone);
            if (!westToday.equals(LocalDate.now(ZoneId.of("Pacific/Pago_Pago")))) {
                MilestoneApi.unlink(world.pmember1(), milestone, task).expectStatus(204);
                TaskApi.archive(world.pmember1(), task).expectStatus(200);
                continue; // 측정 중에 날짜가 바뀌었다 — 한 번 더
            }
            assertThat(westCounts).containsEntry("dueSoon", 1).containsEntry("overdue", 0);
            assertThat(eastCounts).containsEntry("dueSoon", 0).containsEntry("overdue", 1);
            assertThat(westCounts).isEqualTo(westProject).isEqualTo(westTimeline);
            assertThat(eastCounts).isEqualTo(eastProject).isEqualTo(eastTimeline);
            return;
        }
        throw new AssertionError("두 번 모두 측정 중에 날짜가 바뀌었다");
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────

    /** 상태·마감을 정해 Task 를 만든다(null 이면 기본 상태·마감 없음). */
    private static String task(ProjectWorld world, String title, String statusId, LocalDate dueDate) {
        Map<String, Object> extra = new HashMap<>();
        if (statusId != null) {
            extra.put("statusId", statusId);
        }
        if (dueDate != null) {
            extra.put("dueDate", dueDate.toString());
        }
        return TaskApi.createTask(world.pmember1(), world.p1(), title, extra).json("$.id");
    }

    private static Map<String, Object> counts(int total, int notStarted, int inProgress, int done, int cancelled,
            int overdue, int dueSoon, Double progress) {
        Map<String, Object> counts = new HashMap<>(Map.of("total", total, "notStarted", notStarted, "inProgress",
                inProgress, "done", done, "cancelled", cancelled, "overdue", overdue, "dueSoon", dueSoon));
        counts.put("progress", progress);
        return counts;
    }

    private static Map<String, Object> projectCounts(RegisteredUser viewer, String projectId) {
        return viewer.browser().get("/api/v1/projects/" + projectId).expectStatus(200).json("$.taskCounts");
    }

    /** 타임라인의 그 마일스톤 항목의 {@code taskCounts}(요청자 시간대의 오늘 — 응답 {@code today} 와 같은 기준). */
    private static Map<String, Object> timelineCounts(RegisteredUser viewer, String projectId, String milestoneId) {
        List<Map<String, Object>> milestones = TaskApi.timeline(viewer, projectId).json("$.milestones");
        @SuppressWarnings("unchecked")
        Map<String, Object> counts = (Map<String, Object>) milestones.stream()
                .filter(item -> milestoneId.equals(item.get("id"))).findFirst()
                .orElseThrow(() -> new AssertionError("타임라인에 없는 마일스톤: " + milestoneId)).get("taskCounts");
        return counts;
    }

    private static void setTimeZone(RegisteredUser user, String zone) {
        long version = ((Number) user.browser().get("/api/v1/auth/me").expectStatus(200).json("$.version"))
                .longValue();
        user.browser().patch("/api/v1/auth/me", Map.of("version", version, "timeZone", zone)).expectStatus(200);
    }
}
