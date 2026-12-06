package com.taskflow.task;

import static com.taskflow.support.api.MilestoneApi.createMilestone;
import static com.taskflow.support.api.TaskApi.tasksPath;
import static com.taskflow.support.api.TaskApi.timelinePath;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.MilestoneApi;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.support.api.WorkflowApi;
import com.taskflow.task.application.TaskSettings;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

/**
 * {@code taskCounts} 3곳 일치 (D-064 — 판정식·"오늘"이 task 안 한 곳, TS-07·AC-125): 같은 시드에서 {@code Project.taskCounts}
 * ({@code getProject}·{@code listProjects}) = {@code Milestone.taskCounts}({@code listMilestones}) = {@code Timeline.milestones[].taskCounts}
 * 이고, 그 값이 시드로 손계산한 기대값(이 테스트의 오라클 — 제품 코드를 쓰지 않는다)과 같다. 같은 Task 들의 {@code TaskSummary}
 * (상태 카테고리·{@code overdue}·{@code dueSoon} — Task 하나의 Java 판정 {@code TaskPolicies})를 더한 값도 같다(집계 SQL 과 같은 규칙).
 *
 * <p>시드 — 프로젝트의 <b>비보관 Task 전부</b>를 마일스톤 하나에 연결: 카테고리 4종(이름이 "완료"인 IN_PROGRESS 상태 포함), 지연(어제·
 * 5일 전)·임박 경계(오늘·오늘+3)·임박 밖(오늘+4)·마감 없음, 완료의 지난 마감과 취소의 내일 마감(지연·임박 아님), 하위 Task, 연결 뒤
 * 보관한 Task(세지 않음). "오늘"은 요청자 시간대다 — 시간대가 다른 두 요청자(서울·파고파고 UTC−11)가 각자의 오늘로 셋에서 같은 값을
 * 본다. 측정 중에 어느 쪽 날짜가 바뀌면 다시 읽는다.
 */
@Tag("TS-07")
class TaskCountsConsistencyIntegrationTest extends IntegrationTest {

    private static final int DUE_SOON_DAYS = TaskSettings.DEFAULT_DUE_SOON_DAYS;
    private static final Set<String> OPEN = Set.of("NOT_STARTED", "IN_PROGRESS");

    @Autowired
    MockMvc mockMvc;

    private TestApi api;

    @BeforeEach
    void setUp() {
        api = new TestApi(mockMvc);
    }

    @Test
    void projectMilestoneAndTimelineTaskCountsAgree() {
        ProjectWorld world = ProjectWorld.create(api, "count3");
        setTimeZone(world.admin1(), "Pacific/Pago_Pago");
        RegisteredUser member = world.pmember1();
        String todo = WorkflowApi.statusId(world.manager1(), world.p1(), "To Do");
        String doing = WorkflowApi.statusId(world.manager1(), world.p1(), "In Progress");
        String done = WorkflowApi.statusId(world.manager1(), world.p1(), "Done");
        String cancelled = WorkflowApi.statusId(world.manager1(), world.p1(), "Cancelled");
        String namedDone = WorkflowApi.createStatus(world.manager1(), world.p1(), "IN_PROGRESS", "완료");
        LocalDate t = LocalDate.now(ZoneId.of("Asia/Seoul"));

        List<Seeded> seeds = new ArrayList<>();
        // 요약: 저장된 마감은 어제(지연)였지만 "하위 진행 중"(오늘+2)을 얻으면 집계된 마감이 오늘+2 라 임박으로 센다(D-129 — WBS-06)
        Seeded overdueParent = seed(seeds, world, "지연(어제) → 요약(오늘+2)", todo, "NOT_STARTED", t.minusDays(1), null);
        seed(seeds, world, "임박(오늘)", todo, "NOT_STARTED", t, null);
        seed(seeds, world, "임박(오늘+3)", todo, "NOT_STARTED", t.plusDays(DUE_SOON_DAYS), null);
        seed(seeds, world, "임박 밖(오늘+4)", todo, "NOT_STARTED", t.plusDays(DUE_SOON_DAYS + 1L), null);
        seed(seeds, world, "마감 없음", todo, "NOT_STARTED", null, null);
        seed(seeds, world, "진행 중 지연", doing, "IN_PROGRESS", t.minusDays(5), null);
        seed(seeds, world, "이름만 완료(임박)", namedDone, "IN_PROGRESS", t.plusDays(1), null);
        seed(seeds, world, "완료의 지난 마감", done, "DONE", t.minusDays(5), null);
        seed(seeds, world, "완료", done, "DONE", null, null);
        seed(seeds, world, "취소의 내일 마감", cancelled, "CANCELLED", t.plusDays(1), null);
        seed(seeds, world, "하위 진행 중", doing, "IN_PROGRESS", t.plusDays(2), overdueParent.id());
        // 요약의 지연(D-129 — WBS-06): 마감 없이 만든 요약이 지난 마감의 하위를 얻으면 집계된 마감(오늘−2)으로 지연에 든다. 하위는
        // 완료라 스스로는 지연이 아니다(집계는 상태와 무관 — 보관되지 않은 자식 전부). 완료 하나를 더해 진척이 3/12 = 0.25 로 짧은
        // 소수다(긴 소수는 JSON 파서가 BigDecimal 로 읽어 Double 오라클과 같지 않다).
        Seeded overdueSummary = seed(seeds, world, "마감 없음 → 요약(오늘−2, 지연)", todo, "NOT_STARTED", null, null);
        seed(seeds, world, "하위 완료(지난 마감)", done, "DONE", t.minusDays(2), overdueSummary.id());
        Seeded toArchive = seed(seeds, world, "보관될 지연", doing, "IN_PROGRESS", t.minusDays(1), null);

        String milestone = createMilestone(world.manager1(), world.p1(), "전부", "2026-12-01");
        String empty = createMilestone(world.manager1(), world.p1(), "빈 마일스톤", "2026-12-02");
        String archivedMilestone = createMilestone(world.manager1(), world.p1(), "보관된 마일스톤", "2026-11-01");
        MilestoneApi.link(member, milestone, seeds.stream().map(Seeded::id).toList()).expectStatus(200);
        TaskApi.archive(member, toArchive.id()).expectStatus(200);
        MilestoneApi.archive(world.manager1(), world.p1(), archivedMilestone).expectStatus(200);
        List<Seeded> counted = seeds.stream().filter(seed -> seed != toArchive).toList();

        for (RegisteredUser viewer : List.of(world.viewer1(), world.admin1())) {
            Map<String, Map<String, Object>> seen = readUntilStable(world, viewer, milestone, counted);
            Map<String, Object> expected = seen.remove("oracle");
            assertThat(seen).as("%s(%s) 가 보는 세 곳의 taskCounts", viewer.displayName(), zone(viewer))
                    .allSatisfy((where, counts) -> assertThat(counts).as(where).isEqualTo(expected));
            assertThat(expected.get("overdue")).as("시드가 지연을 포함한다").isNotEqualTo(0);
            assertThat(expected.get("dueSoon")).as("시드가 임박을 포함한다").isNotEqualTo(0);

            Map<String, Object> none = counts(0, 0, 0, 0, 0, 0, 0, null);
            assertThat(MilestoneApi.taskCounts(viewer, world.p1(), empty)).isEqualTo(none);
            assertThat(timelineCounts(viewer, world.p1(), "", empty)).isEqualTo(none);
            assertThat(TaskApi.timeline(viewer, world.p1()).<List<String>>json("$.milestones[*].id"))
                    .as("보관된 마일스톤은 타임라인에 없다").containsExactly(milestone, empty);
        }
    }

    // ── 읽기 ───────────────────────────────────────────────────────────────────────

    /**
     * 세 곳(+ 타임라인 필터 둘)을 읽고 그 요청자의 오늘로 오라클을 만든다 — 읽는 동안 요청자 시간대의 날짜가 바뀌면 다시 읽는다. 결과의
     * {@code "oracle"} 키가 기대값이다.
     */
    private static Map<String, Map<String, Object>> readUntilStable(ProjectWorld world, RegisteredUser viewer,
            String milestone, List<Seeded> counted) {
        ZoneId zone = ZoneId.of(zone(viewer));
        for (int attempt = 0; attempt < 3; attempt++) {
            LocalDate before = LocalDate.now(zone);
            Map<String, Map<String, Object>> seen = new LinkedHashMap<>();
            seen.put("Project.taskCounts(getProject)", viewer.browser().get("/api/v1/projects/" + world.p1())
                    .expectStatus(200).json("$.taskCounts"));
            List<Map<String, Object>> projects = viewer.browser().get("/api/v1/projects?workspaceId=" + world.w1())
                    .expectStatus(200).json("$.items");
            seen.put("Project.taskCounts(listProjects)", taskCountsOf(projects, world.p1()));
            seen.put("Milestone.taskCounts(listMilestones)", MilestoneApi.taskCounts(viewer, world.p1(), milestone));
            seen.put("Timeline.milestones[].taskCounts", timelineCounts(viewer, world.p1(), "", milestone));
            seen.put("Timeline.milestones[].taskCounts(?priority=URGENT)",
                    timelineCounts(viewer, world.p1(), "priority=URGENT", milestone));
            seen.put("Timeline.milestones[].taskCounts(?q=지연)",
                    timelineCounts(viewer, world.p1(), "q=" + "지연", milestone));
            seen.put("TaskSummary 의 합(listTasks?milestoneId=)", summarySum(viewer, world.p1(), milestone));
            if (before.equals(LocalDate.now(zone))) {
                seen.put("oracle", oracle(counted, before));
                return seen;
            }
        }
        throw new AssertionError("세 번 모두 측정 중에 날짜가 바뀌었다");
    }

    private static Map<String, Object> timelineCounts(RegisteredUser viewer, String projectId, String query,
            String milestoneId) {
        List<Map<String, Object>> milestones = viewer.browser().get(timelinePath(projectId) + "?" + query)
                .expectStatus(200).json("$.milestones");
        return taskCountsOf(milestones, milestoneId);
    }

    /**
     * 리스트(마일스톤 필터 — 비보관 연결 Task 전부)의 {@code TaskSummary} 를 더한다: 카테고리는 {@code status.category}, 지연·임박은
     * 표시({@code overdue}·{@code dueSoon}) 그대로.
     */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> summarySum(RegisteredUser viewer, String projectId, String milestoneId) {
        List<Map<String, Object>> items = viewer.browser()
                .get(tasksPath(projectId) + "?size=100&milestoneId=" + milestoneId).expectStatus(200).json("$.items");
        return tally(items.stream()
                .map(item -> new Flags((String) ((Map<String, Object>) item.get("status")).get("category"),
                        (Boolean) item.get("overdue"), (Boolean) item.get("dueSoon")))
                .toList());
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> taskCountsOf(List<Map<String, Object>> items, String id) {
        return (Map<String, Object>) items.stream().filter(item -> id.equals(item.get("id"))).findFirst()
                .orElseThrow(() -> new AssertionError("목록에 없다: " + id)).get("taskCounts");
    }

    // ── 오라클 (계약 TaskCounts·TaskSummary.overdue/dueSoon 정의 그대로 — 제품 코드를 쓰지 않는다) ─────────────

    /** 시드의 카테고리·마감일과 요청자의 오늘로 Task 마다 판정한 뒤 더한다. */
    private static Map<String, Object> oracle(List<Seeded> counted, LocalDate today) {
        return tally(counted.stream().map(seed -> {
            boolean open = OPEN.contains(seed.category());
            boolean overdue = open && seed.due() != null && seed.due().isBefore(today);
            boolean dueSoon = open && seed.due() != null && !seed.due().isBefore(today)
                    && !seed.due().isAfter(today.plusDays(DUE_SOON_DAYS));
            return new Flags(seed.category(), overdue, dueSoon);
        }).toList());
    }

    /** Task 하나의 판정 — 카테고리·지연·임박. */
    private record Flags(String category, boolean overdue, boolean dueSoon) {
    }

    /** 계약 {@code TaskCounts} 정의대로 더한다 — total = 네 카테고리의 합, progress = done ÷ (total − cancelled), 분모 0 이면 null. */
    private static Map<String, Object> tally(List<Flags> tasks) {
        Map<String, Integer> byCategory = new HashMap<>(Map.of("NOT_STARTED", 0, "IN_PROGRESS", 0, "DONE", 0,
                "CANCELLED", 0));
        int overdue = 0;
        int dueSoon = 0;
        for (Flags task : tasks) {
            byCategory.merge(task.category(), 1, Integer::sum);
            overdue += task.overdue() ? 1 : 0;
            dueSoon += task.dueSoon() ? 1 : 0;
        }
        int done = byCategory.get("DONE");
        int cancelled = byCategory.get("CANCELLED");
        int total = byCategory.values().stream().mapToInt(Integer::intValue).sum();
        Double progress = total - cancelled == 0 ? null : (double) done / (total - cancelled);
        return counts(total, byCategory.get("NOT_STARTED"), byCategory.get("IN_PROGRESS"), done, cancelled, overdue,
                dueSoon, progress);
    }

    private static Map<String, Object> counts(int total, int notStarted, int inProgress, int done, int cancelled,
            int overdue, int dueSoon, Double progress) {
        Map<String, Object> counts = new HashMap<>(Map.of("total", total, "notStarted", notStarted, "inProgress",
                inProgress, "done", done, "cancelled", cancelled, "overdue", overdue, "dueSoon", dueSoon));
        counts.put("progress", progress);
        return counts;
    }

    // ── 시드 ───────────────────────────────────────────────────────────────────────

    /** 만든 Task 하나 — 오라클의 재료(카테고리·마감일). */
    private record Seeded(String id, String category, LocalDate due) {
    }

    private static Seeded seed(List<Seeded> seeds, ProjectWorld world, String title, String statusId, String category,
            LocalDate due, String parentId) {
        Map<String, Object> fields = new HashMap<>();
        fields.put("statusId", statusId);
        if (due != null) {
            fields.put("dueDate", due.toString());
        }
        if (parentId != null) {
            fields.put("parentTaskId", parentId);
        }
        Seeded seed = new Seeded(TaskApi.createTask(world.pmember1(), world.p1(), title, fields).json("$.id"), category,
                due);
        if (parentId != null) {
            // 요약의 지연·임박(D-129 — WBS-06): 부모는 요약이 되어 마감을 자식에서 집계하고(저장), 세 곳의 taskCounts 는 다른 Task 처럼
            // 그 저장된 마감을 읽는다 — 오라클도 집계된 마감을 쓴다.
            Seeded parent = seeds.stream().filter(candidate -> candidate.id().equals(parentId)).findFirst().orElseThrow();
            String rolledUp = TaskApi.get(world.pmember1(), parentId).json("$.dueDate");
            assertThat(rolledUp).as("요약의 마감 = 유일한 자식의 마감").isEqualTo(due == null ? null : due.toString());
            seeds.set(seeds.indexOf(parent), new Seeded(parent.id(), parent.category(),
                    rolledUp == null ? null : LocalDate.parse(rolledUp)));
        }
        seeds.add(seed);
        return seed;
    }

    private static String zone(RegisteredUser user) {
        return user.browser().get("/api/v1/auth/me").expectStatus(200).json("$.timeZone");
    }

    private static void setTimeZone(RegisteredUser user, String zone) {
        long version = ((Number) user.browser().get("/api/v1/auth/me").expectStatus(200).json("$.version"))
                .longValue();
        user.browser().patch("/api/v1/auth/me", Map.of("version", version, "timeZone", zone)).expectStatus(200);
    }
}
