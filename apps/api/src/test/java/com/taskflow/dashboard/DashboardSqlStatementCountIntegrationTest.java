package com.taskflow.dashboard;

import static com.taskflow.support.api.ProjectWorld.addProjectMember;
import static com.taskflow.support.api.ProjectWorld.addWorkspaceMember;
import static com.taskflow.support.api.ProjectWorld.createProject;
import static com.taskflow.support.api.ProjectWorld.createWorkspace;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.SqlStatementCounter;
import com.taskflow.support.SqlStatementCounter.Measured;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.DashboardApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.support.api.WorkflowApi;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 대시보드의 SQL 수가 결과 행·프로젝트·상태·담당자 수에 비례하지 않는다 (NFR-124 "N+1 없음", 테스트 전략 E-19 — 방법은
 * {@code ListSqlStatementCountIntegrationTest} 와 같다: 요청 하나가 실행한 SQL 문장 수(세션 저장소 문장 제외)를 비교한다).
 *
 * <ul>
 *   <li>{@code listMyTasks}·{@code listOverdueTasks}: 같은 범위를 {@code size=20}·{@code size=100} 으로 — 항목마다 프로젝트·상태·담당자·부모·
 *       하위 수·마일스톤이 붙는다(하위 수는 프로젝트를 가로지르는 한 문장, 마일스톤은 SPI 한 번).</li>
 *   <li>{@code getDashboardOverview}: 프로젝트 1개·담당자 1명인 워크스페이스와 프로젝트 12개·담당자 16명인 워크스페이스로 좁혀 — 고정 문장 수.</li>
 *   <li>{@code getProjectDashboard}: 상태 4개·담당자 1명·Task 2개인 프로젝트와 상태 14개·담당자 16명·Task 수십 개인 프로젝트 — 고정 문장 수.</li>
 * </ul>
 * 픽스처(클래스당 한 번): 사용자·워크스페이스·프로젝트·상태·구성원은 공개 API, 대량 Task·하위 Task·마일스톤 연결은 SQL(앱이 만들 수 있는 값만 —
 * DI-4 예외, {@code MilestoneListSqlStatementCountIntegrationTest} 와 같다). 내 Task 는 모두 지난 마감(2000년)이라 지연이다.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Tag("NFR-124")
@Tag("D-081")
class DashboardSqlStatementCountIntegrationTest extends IntegrationTest {

    private static final int FEW = 20;
    private static final int MANY = 100;
    private static final int MY_TASKS = 130;
    private static final int BIG_PROJECTS = 12;
    private static final int CROWD = 15;
    private static final int EXTRA_STATUSES = 10;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private RegisteredUser me;
    private String smallWorkspace;
    private String bigWorkspace;
    private String smallProject;
    private String crowdedProject;
    private long position = 1_000_000L;

    @BeforeAll
    void createFixture() {
        TestApi api = new TestApi(mockMvc);
        me = api.register("dcount-me", "ko", "dcount 나");
        bigWorkspace = createWorkspace(me, "dcount 큰 W");
        smallWorkspace = createWorkspace(me, "dcount 작은 W");
        List<String> bigProjects = IntStream.range(0, BIG_PROJECTS)
                .mapToObj(i -> createProject(me, bigWorkspace, "dcount 큰 프로젝트 %02d".formatted(i))).toList();
        crowdedProject = bigProjects.getFirst();
        smallProject = createProject(me, smallWorkspace, "dcount 작은 프로젝트");
        List<RegisteredUser> crowd = IntStream.range(0, CROWD)
                .mapToObj(i -> api.register("dcount-crowd", "ko", "dcount 담당 %02d".formatted(i))).toList();
        for (RegisteredUser person : crowd) {
            addWorkspaceMember(me, bigWorkspace, person, "MEMBER");
            addProjectMember(me, crowdedProject, person, "MEMBER");
        }
        List<Status> crowdedStatuses = new ArrayList<>();
        for (int i = 0; i < EXTRA_STATUSES; i++) {
            String category = i % 2 == 0 ? "NOT_STARTED" : "IN_PROGRESS";
            crowdedStatuses.add(new Status(UUID.fromString(WorkflowApi.createStatus(me, crowdedProject, category,
                    "dcount 상태 %02d".formatted(i))), category));
        }

        // 내 지연 Task 130개 — 마감이 가장 이른 20개는 첫 프로젝트에만, 나머지는 12개 프로젝트에 나눈다(20행 페이지 = 프로젝트 1개,
        // 100행 페이지 = 프로젝트 12개 — 프로젝트마다 도는 조회도 잡힌다). 10개마다 하위 Task 하나, 셋에 하나는 그 프로젝트의 마일스톤에 연결.
        Map<UUID, UUID> milestones = new HashMap<>();
        bigProjects.forEach(project -> milestones.put(UUID.fromString(project), milestone(UUID.fromString(project))));
        Map<UUID, UUID> lastParent = new HashMap<>();
        for (int i = 0; i < MY_TASKS; i++) {
            UUID project = UUID.fromString(bigProjects.get(i < FEW ? 0 : i % BIG_PROJECTS));
            LocalDate due = i < FEW ? LocalDate.of(2000, 1, 1) : LocalDate.of(2000, 1, 2).plusDays(i % 20);
            UUID parent = i % 10 == 9 ? lastParent.get(project) : null;
            UUID task = insertTask(project, todo(project), "NOT_STARTED", me.id(), due, parent,
                    i % 4 == 0 ? "HIGH" : "NONE");
            if (parent == null) {
                lastParent.put(project, task);
            }
            if (i % 3 == 0) {
                link(project, milestones.get(project), task);
            }
        }
        // 붐비는 프로젝트: 담당자 15명 × 상태 둘(추가 상태), 담당자 없음 몇 개.
        UUID crowded = UUID.fromString(crowdedProject);
        for (int i = 0; i < crowd.size(); i++) {
            for (Status status : List.of(crowdedStatuses.get(i % EXTRA_STATUSES),
                    crowdedStatuses.get((i + 1) % EXTRA_STATUSES))) {
                insertTask(crowded, status.id(), status.category(), crowd.get(i).id(), LocalDate.of(2000, 2, 1), null,
                        "NONE");
            }
        }
        for (int i = 0; i < 3; i++) {
            insertTask(crowded, todo(crowded), "NOT_STARTED", null, null, null, "NONE");
        }
        // 작은 프로젝트: 상태 4개(기본), 내 Task 하나 + 담당자 없음 하나.
        UUID small = UUID.fromString(smallProject);
        insertTask(small, todo(small), "NOT_STARTED", me.id(), LocalDate.of(2000, 3, 1), null, "NONE");
        insertTask(small, todo(small), "NOT_STARTED", null, null, null, "NONE");
    }

    @Test
    void myTasksPagesRunTheSameStatementsForTwentyAndAHundredRows() throws Exception {
        ApiResponse few = me.browser().get(DashboardApi.MY_TASKS + "?size=" + FEW).expectStatus(200);
        assertThat(few.<List<String>>json("$.items[*].projectId")).as("20행 페이지 — 프로젝트 하나").containsOnly(crowdedProject);
        ApiResponse many = assertConstant("listMyTasks", DashboardApi.MY_TASKS + "?size=" + FEW,
                DashboardApi.MY_TASKS + "?size=" + MANY);
        List<Map<String, Object>> items = DashboardApi.items(many);
        assertThat(items).hasSize(MANY);
        assertThat(items.stream().map(item -> item.get("projectId")).distinct()).as("100행 페이지 — 프로젝트 12개")
                .hasSize(BIG_PROJECTS);
        assertThat(items).as("마일스톤이 붙은 항목이 있다").anySatisfy(item -> assertThat(item.get("milestone")).isNotNull());
        assertThat(items).as("하위 Task 수가 붙은 항목이 있다").anySatisfy(item -> assertThat(item.get("subtaskCount")).isEqualTo(1));
        assertThat(items).as("부모가 붙은 항목이 있다").anySatisfy(item -> assertThat(item.get("parentTask")).isNotNull());
    }

    @Test
    void overduePagesRunTheSameStatementsForTwentyAndAHundredRows() throws Exception {
        ApiResponse many = assertConstant("listOverdueTasks", DashboardApi.OVERDUE + "?size=" + FEW,
                DashboardApi.OVERDUE + "?size=" + MANY);
        assertThat(DashboardApi.items(many)).hasSize(MANY);
        assertThat(DashboardApi.items(many).stream().map(item -> item.get("projectId")).distinct())
                .as("100행 페이지 — 프로젝트 12개").hasSize(BIG_PROJECTS);
        assertThat(DashboardApi.items(many)).allSatisfy(item -> assertThat(item).containsEntry("overdue", true));
    }

    @Test
    void overviewRunsAFixedNumberOfStatementsWhateverTheProjectAndAssigneeCounts() throws Exception {
        ApiResponse big = assertConstant("getDashboardOverview", DashboardApi.OVERVIEW + "?workspaceId=" + smallWorkspace,
                DashboardApi.OVERVIEW + "?workspaceId=" + bigWorkspace);
        assertThat(big.<Integer>json("$.projectCount")).isEqualTo(BIG_PROJECTS);
        assertThat(big.<Integer>json("$.allTasks.total")).isEqualTo(MY_TASKS + CROWD * 2 + 3);
        assertThat(big.<Integer>json("$.myTasks.total")).isEqualTo(MY_TASKS);
    }

    @Test
    void projectDashboardRunsAFixedNumberOfStatementsWhateverTheStatusAndAssigneeCounts() throws Exception {
        ApiResponse crowded = assertConstant("getProjectDashboard", DashboardApi.projectDashboardPath(smallProject),
                DashboardApi.projectDashboardPath(crowdedProject));
        assertThat(crowded.<List<Object>>json("$.byStatus")).hasSize(4 + EXTRA_STATUSES);
        assertThat(crowded.<List<Object>>json("$.byAssignee")).as("담당자 15명 + 나 + 담당자 없음").hasSize(CROWD + 2);
    }

    /**
     * P8-T08 ③(D-090): 프로젝트 대시보드는 상태 목록을 <b>수 없이</b> 읽는다 — workflow {@code list} 안의 상태별 Task 수 문장
     * ({@code … COUNT(*) AS task_count FROM tasks …})이 없고, Task 를 세는 문장은 (상태, 담당자)별 집계 하나뿐이다. 응답은 그대로다 — 상태는
     * 상태 목록 API({@code listWorkflowStatuses} 활성)와 같은 상태·같은 순서·같은 표시 값이고, 상태별 수는 그 API 가 따로 센
     * {@code taskCount}(세는 경로)와 같다.
     */
    @Test
    void projectDashboardReadsItsStatusesWithoutCountingTasksPerStatusAgain() throws Exception {
        String path = DashboardApi.projectDashboardPath(crowdedProject);
        me.browser().get(path).expectStatus(200);
        Measured<ApiResponse> measured = SqlStatementCounter.measure(() -> me.browser().get(path));
        ApiResponse dashboard = measured.result().expectStatus(200);
        List<String> statements = withoutSessionStore(measured.statements());
        System.out.printf("E-19 getProjectDashboard (P8-T08 ③) %d문장: %s%n", statements.size(), statements);
        assertThat(statements).as("상태별 Task 수(workflow list 의 taskCount) 문장이 없다%n%s", statements)
                .noneMatch(sql -> sql.contains("AS task_count"));
        assertThat(statements).as("Task 집계는 (상태, 담당자)별 한 문장%n%s", statements)
                .filteredOn(sql -> sql.startsWith("SELECT t.status_id, t.assignee_id")).hasSize(1);

        List<Map<String, Object>> listed = WorkflowApi.activeStatuses(me, crowdedProject);
        assertThat(listed).as("전제: 상태 14개, 수가 있는 상태와 0 인 상태가 섞여 있다").hasSize(4 + EXTRA_STATUSES)
                .anySatisfy(status -> assertThat(status.get("taskCount")).isEqualTo(0))
                .anySatisfy(status -> assertThat((Integer) status.get("taskCount")).isGreaterThan(0));
        for (String field : List.of("id", "category", "nameKo", "nameEn", "color")) {
            assertThat(dashboard.<List<Object>>json("$.byStatus[*].status." + field)).as("byStatus[].status.%s", field)
                    .containsExactlyElementsOf(listed.stream().map(status -> status.get(field)).toList());
        }
        assertThat(dashboard.<List<Integer>>json("$.byStatus[*].count")).as("상태별 수 = 상태 목록 API 의 taskCount")
                .containsExactlyElementsOf(listed.stream().map(status -> (Integer) status.get("taskCount")).toList());
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────

    /** 두 요청이 같은 수의 SQL(세션 저장소 문장 제외)을 실행한다 — 다르면 문장별 실행 횟수를 보여 준다. */
    private ApiResponse assertConstant(String operation, String fewPath, String manyPath) throws Exception {
        me.browser().get(fewPath).expectStatus(200);
        me.browser().get(manyPath).expectStatus(200);
        Measured<ApiResponse> few = SqlStatementCounter.measure(() -> me.browser().get(fewPath));
        Measured<ApiResponse> many = SqlStatementCounter.measure(() -> me.browser().get(manyPath));
        few.result().expectStatus(200);
        many.result().expectStatus(200);
        List<String> fewQueries = withoutSessionStore(few.statements());
        List<String> manyQueries = withoutSessionStore(many.statements());
        System.out.printf("E-19 %-24s 적은 쪽 %d문장 · 많은 쪽 %d문장 (세션 포함 %d · %d)%n", operation, fewQueries.size(),
                manyQueries.size(), few.count(), many.count());
        assertThat(manyQueries).as("%s — SQL 수가 결과·프로젝트·상태·담당자 수에 비례한다(N+1)%n적은 쪽: %s%n많은 쪽: %s",
                operation, few.histogram(), many.histogram()).hasSameSizeAs(fewQueries);
        return many.result();
    }

    private static List<String> withoutSessionStore(List<String> statements) {
        return statements.stream().filter(sql -> !sql.toUpperCase(Locale.ROOT).contains("SPRING_SESSION")).toList();
    }

    private record Status(UUID id, String category) {
    }

    private UUID todo(UUID projectId) {
        return jdbc.sql("""
                SELECT id FROM workflow_statuses WHERE project_id = :p AND category = 'NOT_STARTED' AND is_default = 1
                """).param("p", projectId).query(UUID.class).single();
    }

    private UUID insertTask(UUID projectId, UUID statusId, String category, UUID assigneeId, LocalDate due,
            UUID parentId, String priority) {
        UUID id = UUID.randomUUID();
        LocalDateTime now = LocalDateTime.of(2026, 11, 7, 3, 0);
        jdbc.sql("""
                INSERT INTO tasks (id, project_id, parent_task_id, depth, parent_depth, status_id, status_category, title,
                                   assignee_id, priority, due_date, position, created_by, created_at, updated_at)
                VALUES (:id, :p, :parent, :depth, 0, :s, :category, :title, :assignee, :priority, :due, :pos, :u, :now,
                        :now)
                """)
                .param("id", id).param("p", projectId).param("parent", parentId).param("depth", parentId == null ? 0 : 1)
                .param("s", statusId).param("category", category).param("title", "dcount Task " + position)
                .param("assignee", assigneeId).param("priority", priority).param("due", due).param("pos", position++)
                .param("u", me.id()).param("now", now).update();
        return id;
    }

    private UUID milestone(UUID projectId) {
        UUID id = UUID.randomUUID();
        LocalDateTime now = LocalDateTime.of(2026, 11, 7, 3, 0);
        jdbc.sql("""
                INSERT INTO milestones (id, project_id, name, due_date, created_at, updated_at)
                VALUES (:id, :p, 'dcount 마일스톤', :due, :now, :now)
                """).param("id", id).param("p", projectId).param("due", LocalDate.of(2000, 6, 1)).param("now", now)
                .update();
        return id;
    }

    private void link(UUID projectId, UUID milestoneId, UUID taskId) {
        jdbc.sql("""
                INSERT INTO milestone_tasks (task_id, milestone_id, project_id, created_at)
                VALUES (:t, :m, :p, :now)
                """).param("t", taskId).param("m", milestoneId).param("p", projectId)
                .param("now", LocalDateTime.of(2026, 11, 7, 3, 0)).update();
    }
}
