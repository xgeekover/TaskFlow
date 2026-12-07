package com.taskflow.task;

import static com.taskflow.support.api.TaskApi.createSubtask;
import static com.taskflow.support.api.TaskApi.createTask;
import static com.taskflow.support.api.TaskApi.dependency;
import static com.taskflow.support.api.TaskApi.tasksPath;
import static com.taskflow.support.api.TaskApi.timelinePath;
import static com.taskflow.task.TaskDependencyIntegrationTest.assertField;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 타임라인 (계약 {@code getTimeline} — 간트, D-007·D-011·D-018·D-022·D-064, ADR-009 §3.3·§3.4, AC-101·AC-110, 테스트 전략 §3.2 사용자
 * 시간대·§13.6·M-38). 보관되지 않은 Task(일정 없는 Task 포함)를 {@code startDate}(null 은 마지막) → {@code createdAt} → {@code id} 순으로,
 * 양끝이 응답에 있는 의존성만, 어긋난 일정은 경고({@code DEPENDENCY_SCHEDULE_CONFLICT}), {@code today} 는 요청자 시간대. 마일스톤
 * ({@code Timeline.milestones}·{@code TaskSummary.milestone}·{@code milestoneId} 필터)은 {@code TaskMilestoneWiringIntegrationTest}·
 * {@code TaskCountsConsistencyIntegrationTest}. 응답 상한은 {@code TaskViewLimitIntegrationTest}.
 */
class TaskTimelineIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    private TestApi api;

    @BeforeEach
    void setUp() {
        api = new TestApi(mockMvc);
    }

    /**
     * AC-101: T1(10-26~10-30), T2(시작일만 10-28), T3(일정 없음), 보관 T4 → T1·T2·T3(T4 제외). 하위 Task 도 포함. <b>순서는 WBS
     * 전위</b>(D-131 — WBS-07 이 시작일 순(시작일 없으면 마지막 → 생성 순 → {@code id})을 바꿨다, AC-386(b)): 최상위는 형제 순서(만든 순서 —
     * 맨 뒤에 붙는다, D-130), 하위는 부모 바로 뒤. 날짜가 없거나 시작일이 늦어도 자리는 트리가 정한다.
     */
    @Test
    @Tag("AC-101")
    @Tag("AC-386")
    void theTimelineHoldsActiveTasksIncludingUnscheduledOnesInWbsPreOrder() {
        ProjectWorld world = ProjectWorld.create(api, "tlorder");
        RegisteredUser actor = world.pmember1();
        String t3 = createTask(actor, world.p1(), "T3 일정 없음");
        String t1 = createTask(actor, world.p1(), "T1", Map.of("startDate", "2026-10-26", "dueDate", "2026-10-30"))
                .json("$.id");
        String t2 = createTask(actor, world.p1(), "T2", Map.of("startDate", "2026-10-28")).json("$.id");
        String t4 = createTask(actor, world.p1(), "T4 보관", Map.of("startDate", "2026-10-20")).json("$.id");
        TaskApi.archive(actor, t4).expectStatus(200);
        String t5 = createTask(actor, world.p1(), "T5 같은 시작일", Map.of("startDate", "2026-10-26")).json("$.id");
        String t6 = createTask(actor, world.p1(), "T6 마감만", Map.of("dueDate", "2026-10-01")).json("$.id");
        // T1 은 하위를 얻어 요약이 되고 날짜를 자식에서 집계한다(D-129 — WBS-06): 하위에 T1 과 같은 구간을 주어 T1 의 자리를 지킨다.
        // 하위는 전위라 T1 바로 뒤다(시작일 순이던 WBS-07 전에는 시작일이 같은 T1·T5 뒤였다).
        String child = createTask(actor, world.p1(), "T1 하위",
                Map.of("parentTaskId", t1, "startDate", "2026-10-26", "dueDate", "2026-10-30")).json("$.id");

        ApiResponse timeline = TaskApi.timeline(world.viewer1(), world.p1());
        assertThat(timeline.<List<String>>json("$.tasks[*].id")).containsExactly(t3, t1, child, t2, t5, t6);
        assertThat(timeline.<List<String>>json("$.tasks[*].wbsCode")).containsExactly("1", "2", "2.1", "3", "4", "5");
        assertThat(timeline.<List<Integer>>json("$.tasks[*].depth")).containsExactly(0, 0, 1, 0, 0, 0);
        assertThat(timeline.<List<Object>>json("$.milestones")).as("마일스톤이 없는 프로젝트 — 빈 목록").isEmpty();
        assertThat(timeline.<Boolean>json("$.truncated")).isFalse();
        assertThat(timeline.<String>json("$.projectId")).isEqualTo(world.p1());
        assertThat(timeline.<Map<String, Object>>json("$.tasks[1]")).containsEntry("startDate", "2026-10-26")
                .containsEntry("dueDate", "2026-10-30").containsEntry("milestone", null).containsKey("overdue");
        assertThat(timeline.<String>json("$.tasks[2].parentTask.id")).isEqualTo(t1);
    }

    /**
     * 양끝이 응답에 있는 의존성만(계약 {@code DependencyEdge}) — 보관된 Task 와의 간선, 필터로 빠진 Task 와의 간선은 빠지고 그 경고도
     * 빠진다. 간선은 생성 순.
     */
    @Test
    void dependenciesNeedBothEndsInTheResponse() {
        ProjectWorld world = ProjectWorld.create(api, "tledges");
        RegisteredUser actor = world.pmember1();
        String me = actor.id().toString();
        String a = createTask(actor, world.p1(), "A", Map.of("assigneeId", me, "dueDate", "2026-11-10")).json("$.id");
        String b = createTask(actor, world.p1(), "B", Map.of("assigneeId", me, "startDate", "2026-11-01")).json("$.id");
        String c = createTask(actor, world.p1(), "C 보관될", Map.of("assigneeId", me)).json("$.id");
        String d = createTask(actor, world.p1(), "D 미배정", Map.of("startDate", "2026-11-02")).json("$.id");
        String ab = dependency(actor, a, b);
        String bc = dependency(actor, b, c);
        String ad = dependency(actor, a, d);
        TaskApi.archive(actor, c).expectStatus(200);

        ApiResponse all = TaskApi.timeline(actor, world.p1());
        assertThat(all.<List<String>>json("$.dependencies[*].id")).as("보관된 C 와의 간선은 빠진다")
                .containsExactly(ab, ad).doesNotContain(bc);
        assertThat(all.<Map<String, Object>>json("$.dependencies[0]")).isEqualTo(Map.of("id", ab,
                "type", "FINISH_TO_START", "predecessorTaskId", a, "successorTaskId", b));
        assertThat(all.<List<String>>json("$.warnings[*].dependencyId")).containsExactly(ab, ad);

        ApiResponse mine = actor.browser().get(timelinePath(world.p1()) + "?assigneeId=" + me).expectStatus(200);
        assertThat(mine.<List<String>>json("$.tasks[*].id")).containsExactlyInAnyOrder(a, b);
        assertThat(mine.<List<String>>json("$.dependencies[*].id")).as("필터로 빠진 D 와의 간선은 빠진다")
                .containsExactly(ab);
        assertThat(mine.<List<String>>json("$.warnings[*].dependencyId")).containsExactly(ab);
    }

    /**
     * AC-110·ADR-009 §3.3: 경고 = 후행의 시작일이 선행의 마감일보다 이르다. 같은 날·한쪽 날짜 없음은 경고 없음. 막지 않으므로 날짜는
     * 그대로다.
     */
    @Test
    @Tag("AC-110")
    void warningsFlagSuccessorsThatStartBeforeTheirPredecessorsAreDue() {
        ProjectWorld world = ProjectWorld.create(api, "tlwarn");
        RegisteredUser actor = world.pmember1();
        String a = createTask(actor, world.p1(), "A", Map.of("startDate", "2026-10-26", "dueDate", "2026-11-10"))
                .json("$.id");
        String early = createTask(actor, world.p1(), "이른 B", Map.of("startDate", "2026-11-05")).json("$.id");
        String sameDay = createTask(actor, world.p1(), "같은 날 C", Map.of("startDate", "2026-11-10")).json("$.id");
        String noStart = createTask(actor, world.p1(), "시작일 없는 D", Map.of("dueDate", "2026-11-01")).json("$.id");
        String undated = createTask(actor, world.p1(), "날짜 없는 E");
        String conflict = dependency(actor, a, early);
        dependency(actor, a, sameDay);
        dependency(actor, a, noStart);
        dependency(actor, undated, early);

        ApiResponse timeline = TaskApi.timeline(actor, world.p1());
        assertThat(timeline.<List<Object>>json("$.dependencies")).hasSize(4);
        assertThat(timeline.<List<Map<String, Object>>>json("$.warnings")).singleElement().isEqualTo(Map.of(
                "type", "DEPENDENCY_SCHEDULE_CONFLICT", "dependencyId", conflict, "predecessorTaskId", a,
                "successorTaskId", early));
        assertThat(TaskApi.get(actor, early).<String>json("$.startDate")).isEqualTo("2026-11-05");
    }

    /**
     * {@code today} 는 요청한 사용자의 시간대 기준 오늘(D-007 — 간트의 오늘 선, {@code overdue} 와 같은 기준). UTC+14 와 UTC−11 의 두
     * 사용자는 언제나 날짜가 다르다(25시간 차). 요청 앞뒤의 날짜 중 하나여야 한다(자정을 넘는 실행에도 결정적).
     */
    @Test
    void todayFollowsTheViewersTimeZone() {
        ProjectWorld world = ProjectWorld.create(api, "tltoday");
        setTimeZone(world.viewer1(), "Pacific/Kiritimati");
        setTimeZone(world.pmember1(), "Pacific/Pago_Pago");

        LocalDate eastBefore = LocalDate.now(ZoneId.of("Pacific/Kiritimati"));
        LocalDate westBefore = LocalDate.now(ZoneId.of("Pacific/Pago_Pago"));
        LocalDate east = LocalDate.parse(TaskApi.timeline(world.viewer1(), world.p1()).json("$.today"));
        LocalDate west = LocalDate.parse(TaskApi.timeline(world.pmember1(), world.p1()).json("$.today"));
        assertThat(east).isIn(eastBefore, LocalDate.now(ZoneId.of("Pacific/Kiritimati")));
        assertThat(west).isIn(westBefore, LocalDate.now(ZoneId.of("Pacific/Pago_Pago")));
        assertThat(east).isAfter(west);
        assertThat(LocalDate.parse(TaskApi.timeline(world.manager1(), world.p1()).json("$.today")))
                .as("기본 시간대 Asia/Seoul").isIn(LocalDate.now(ZoneId.of("Asia/Seoul")),
                        LocalDate.now(ZoneId.of("Asia/Seoul")).minusDays(1));
    }

    /** 필터는 리스트와 같은 의미(같은 쿼리의 Task 집합 = 리스트), 마일스톤 필터는 빈 결과(D-057). 쿼리 형식 오류는 리스트와 같은 400. */
    @Test
    void filtersMeanTheSameAsInTheList() {
        ProjectWorld world = ProjectWorld.create(api, "tlfilter");
        RegisteredUser actor = world.pmember1();
        String me = actor.id().toString();
        createTask(actor, world.p1(), "보고서 A", Map.of("assigneeId", me, "priority", "HIGH", "startDate", "2026-11-01"));
        createTask(actor, world.p1(), "회의 B");
        createTask(actor, world.p1(), "Report C", Map.of("priority", "URGENT"));
        for (String query : List.of("", "assigneeId=" + me, "unassigned=true", "priority=HIGH&priority=URGENT",
                "q=report", "q=보고서&priority=LOW")) {
            List<String> list = actor.browser().get(tasksPath(world.p1()) + "?size=100&" + query).expectStatus(200)
                    .json("$.items[*].id");
            assertThat(actor.browser().get(timelinePath(world.p1()) + "?" + query).expectStatus(200)
                    .<List<String>>json("$.tasks[*].id")).as("필터 [%s]", query).containsExactlyInAnyOrderElementsOf(list);
        }
        assertThat(actor.browser().get(timelinePath(world.p1()) + "?milestoneId=" + UUID.randomUUID())
                .expectStatus(200).<List<Object>>json("$.tasks")).isEmpty();

        String path = timelinePath(world.p1());
        assertField(actor.browser().get(path + "?assigneeId=nope"), "assigneeId", "INVALID_FORMAT");
        assertField(actor.browser().get(path + "?priority=HUGE"), "priority", "INVALID_VALUE");
        assertField(actor.browser().get(path + "?unassigned=maybe"), "unassigned", "INVALID_FORMAT");
        assertField(actor.browser().get(path + "?milestoneId=x"), "milestoneId", "INVALID_FORMAT");
        assertField(actor.browser().get(path + "?q="), "q", "TOO_SHORT");
    }

    /** M-38: 읽을 수 있으면 200(VIEWER·암묵적 MANAGER·보관된 프로젝트), 비구성원·다른 워크스페이스 404(없는 프로젝트와 같은 본문), 401. */
    @Test
    @Tag("M-38")
    void anyoneWhoCanReadTheProjectSeesTheTimeline() {
        ProjectWorld world = ProjectWorld.create(api, "tlauth");
        createTask(world.pmember1(), world.p1(), "막대");
        Map<String, Object> missing = world.wsmember2().browser().get(timelinePath(UUID.randomUUID().toString()))
                .expectProblem(404, "RESOURCE_NOT_FOUND").problemWithoutTraceAndInstance();

        for (RegisteredUser reader : List.of(world.viewer1(), world.pmember1(), world.admin1())) {
            assertThat(TaskApi.timeline(reader, world.p1()).<List<Object>>json("$.tasks")).hasSize(1);
        }
        for (RegisteredUser stranger : List.of(world.wsmember2(), world.outsider())) {
            assertThat(stranger.browser().get(timelinePath(world.p1())).expectProblem(404, "RESOURCE_NOT_FOUND")
                    .problemWithoutTraceAndInstance()).isEqualTo(missing);
        }
        api.anonymous().get(timelinePath(world.p1())).expectProblem(401, "AUTHENTICATION_REQUIRED");
        long version = ProjectWorld.projectVersion(world.manager1(), world.p1());
        world.manager1().browser().post("/api/v1/projects/" + world.p1() + "/archive", Map.of("version", version))
                .expectStatus(200);
        assertThat(TaskApi.timeline(world.viewer1(), world.p1()).<List<Object>>json("$.tasks")).hasSize(1);
    }

    private static void setTimeZone(RegisteredUser user, String zone) {
        int version = user.browser().get("/api/v1/auth/me").expectStatus(200).json("$.version");
        user.browser().patch("/api/v1/auth/me", Map.of("timeZone", zone, "version", version)).expectStatus(200);
    }

    /**
     * WBS-08 (D-131): 타임라인의 {@code rootTaskId}·{@code leafOnly} 는 리스트와 같은 Task 집합이고 순서는 그대로 WBS 전위다 — 부모가
     * 빠진 잎도 자기 코드·전위 자리를 지킨다(WBS-07 리뷰 R4). 없는 ID 는 빈 타임라인.
     */
    @Test
    @Tag("AC-386")
    void rootTaskIdAndLeafOnlyKeepTheWbsPreOrder() {
        ProjectWorld world = ProjectWorld.create(api, "tlroot");
        RegisteredUser actor = world.pmember1();
        String a = createTask(actor, world.p1(), "A");
        String a1 = createSubtask(actor, world.p1(), a, "A1");
        String a1a = createSubtask(actor, world.p1(), a1, "A1a");
        String a2 = createSubtask(actor, world.p1(), a, "A2");
        String b = createTask(actor, world.p1(), "B");
        ApiResponse leaves = actor.browser().get(timelinePath(world.p1()) + "?leafOnly=true").expectStatus(200);
        assertThat(leaves.<List<String>>json("$.tasks[*].id")).containsExactly(a1a, a2, b);
        assertThat(leaves.<List<String>>json("$.tasks[*].wbsCode")).containsExactly("1.1.1", "1.2", "2");
        assertThat(actor.browser().get(timelinePath(world.p1()) + "?rootTaskId=" + a1).expectStatus(200)
                .<List<String>>json("$.tasks[*].id")).containsExactly(a1, a1a);
        assertThat(actor.browser().get(timelinePath(world.p1()) + "?rootTaskId=" + a + "&leafOnly=true").expectStatus(200)
                .<List<String>>json("$.tasks[*].id")).containsExactly(a1a, a2);
        assertThat(actor.browser().get(timelinePath(world.p1()) + "?rootTaskId=" + UUID.randomUUID()).expectStatus(200)
                .<List<Object>>json("$.tasks")).isEmpty();
    }
}
