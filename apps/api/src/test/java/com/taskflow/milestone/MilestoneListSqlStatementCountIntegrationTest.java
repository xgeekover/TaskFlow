package com.taskflow.milestone;

import static com.taskflow.support.api.MilestoneApi.milestonesPath;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.SqlStatementCounter;
import com.taskflow.support.SqlStatementCounter.Measured;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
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
 * {@code listMilestones} 의 SQL 수가 항목 수에 비례하지 않는다 (NFR-124 "N+1 없음", 테스트 전략 E-19 — 방법은
 * {@code shared.infrastructure.persistence.ListSqlStatementCountIntegrationTest} 와 같다: 결과 20행·100행 요청의 SQL 문장 수(세션 저장소
 * 문장 제외)가 같다). 항목마다 {@code taskCounts} 가 있다 — 연결 조회 1문장 + 집계 1문장(D-064: task 가 센다). 같은 픽스처로
 * {@code getTimeline} 의 {@code Timeline.milestones}(20·100개 — 같은 집계)와 막대마다의 {@code TaskSummary.milestone} 도 잰다(P5-T02 2단계).
 *
 * <p>픽스처(클래스당 한 번, SQL — DI-4 예외): 마일스톤 20개·100개인 두 프로젝트, 마일스톤마다 연결 Task 2개(그중 하나 DONE). 보관 목록도
 * 같은 크기로 잰다.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Tag("NFR-124")
class MilestoneListSqlStatementCountIntegrationTest extends IntegrationTest {

    private static final int FEW = 20;
    private static final int MANY = 100;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private ProjectWorld world;
    private String fewProject;
    private String manyProject;

    @BeforeAll
    void createMilestonesWithTasks() {
        world = ProjectWorld.create(new TestApi(mockMvc), "mscount");
        fewProject = ProjectWorld.createProject(world.manager1(), world.w1(), "마일스톤 20개");
        manyProject = ProjectWorld.createProject(world.manager1(), world.w1(), "마일스톤 100개");
        for (String project : List.of(fewProject, manyProject)) {
            ProjectWorld.addProjectMember(world.manager1(), project, world.viewer1(), "VIEWER");
        }
        seed(UUID.fromString(fewProject), FEW);
        seed(UUID.fromString(manyProject), MANY);
    }

    @Test
    void listMilestonesWithTaskCounts() throws Exception {
        ApiResponse many = assertConstant("listMilestones (taskCounts)", milestonesPath(fewProject),
                milestonesPath(manyProject));
        List<Map<String, Object>> items = many.json("$.items");
        assertThat(items).hasSize(MANY).allSatisfy(item -> assertThat(item.get("taskCounts").toString())
                .contains("total=2").contains("done=1").contains("progress=0.5"));
    }

    /**
     * 타임라인 — 마일스톤 20·100개(마일스톤마다 연결 2 — 집계), 막대 80·400개(보관된 마일스톤의 Task 포함, 전부 연결돼 있어 막대마다
     * {@code milestone}). SPI 2문장 + 집계 1문장 + 막대의 마일스톤 1문장 — 마일스톤·막대 수와 무관.
     */
    @Test
    void timelineWithManyMilestones() throws Exception {
        ApiResponse many = assertConstant("getTimeline (Timeline.milestones)", TaskApi.timelinePath(fewProject),
                TaskApi.timelinePath(manyProject));
        List<Map<String, Object>> milestones = many.json("$.milestones");
        assertThat(milestones).hasSize(MANY).allSatisfy(item -> assertThat(item.get("taskCounts").toString())
                .contains("total=2").contains("done=1").contains("progress=0.5"));
        assertThat(many.<List<String>>json("$.tasks[*].milestone.id")).as("막대마다 연결된 마일스톤").hasSize(MANY * 4);
    }

    @Test
    void listArchivedMilestonesWithTaskCounts() throws Exception {
        ApiResponse many = assertConstant("listMilestones?archived=true", milestonesPath(fewProject) + "?archived=true",
                milestonesPath(manyProject) + "?archived=true");
        assertThat(many.<List<Object>>json("$.items")).hasSize(MANY);
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────

    /** 두 요청이 같은 수의 SQL(세션 저장소 문장 제외)을 실행한다 — 다르면 문장별 실행 횟수를 보여 준다. */
    private ApiResponse assertConstant(String operation, String fewPath, String manyPath) throws Exception {
        RegisteredUser viewer = world.viewer1();
        viewer.browser().get(fewPath).expectStatus(200);
        viewer.browser().get(manyPath).expectStatus(200);
        Measured<ApiResponse> few = SqlStatementCounter.measure(() -> viewer.browser().get(fewPath));
        Measured<ApiResponse> many = SqlStatementCounter.measure(() -> viewer.browser().get(manyPath));
        few.result().expectStatus(200);
        many.result().expectStatus(200);
        List<String> fewQueries = withoutSessionStore(few.statements());
        List<String> manyQueries = withoutSessionStore(many.statements());
        System.out.printf("E-19 %-36s 적은 쪽 %d문장 · 많은 쪽 %d문장%n", operation, fewQueries.size(), manyQueries.size());
        assertThat(manyQueries).as("%s — SQL 수가 결과 행 수에 비례한다(N+1)%n적은 쪽: %s%n많은 쪽: %s", operation,
                few.histogram(), many.histogram()).hasSameSizeAs(fewQueries);
        return many.result();
    }

    private static List<String> withoutSessionStore(List<String> statements) {
        return statements.stream().filter(sql -> !sql.toUpperCase(Locale.ROOT).contains("SPRING_SESSION")).toList();
    }

    /** 활성·보관 마일스톤을 {@code count} 개씩, 마일스톤마다 Task 2개(할 일 1·완료 1)를 연결한다. */
    private void seed(UUID projectId, int count) {
        UUID todo = statusId(projectId, "NOT_STARTED");
        UUID done = statusId(projectId, "DONE");
        LocalDateTime now = LocalDateTime.of(2026, 10, 25, 3, 0);
        long position = 1_000_000L;
        for (int i = 0; i < count * 2; i++) {
            boolean archived = i >= count;
            UUID milestone = UUID.randomUUID();
            jdbc.sql("""
                    INSERT INTO milestones (id, project_id, name, due_date, archived_at, created_at, updated_at)
                    VALUES (:id, :p, :name, :due, :archivedAt, :now, :now)
                    """)
                    .param("id", milestone).param("p", projectId).param("name", "마일스톤 " + i)
                    .param("due", LocalDate.of(2026, 12, 1).plusDays(i)).param("archivedAt", archived ? now : null)
                    .param("now", now).update();
            for (boolean finished : List.of(false, true)) {
                UUID task = UUID.randomUUID();
                jdbc.sql("""
                        INSERT INTO tasks (id, project_id, status_id, status_category, title, position, wbs_position,
                                           completed_at, created_by, created_at, updated_at)
                        VALUES (:id, :p, :s, :category, :title, :pos, :pos, :completedAt, :u, :now, :now)
                        """)
                        .param("id", task).param("p", projectId).param("s", finished ? done : todo)
                        .param("category", finished ? "DONE" : "NOT_STARTED").param("title", "Task " + i)
                        .param("pos", position++).param("completedAt", finished ? now : null)
                        .param("u", world.manager1().id()).param("now", now).update();
                jdbc.sql("""
                        INSERT INTO milestone_tasks (task_id, milestone_id, project_id, created_at)
                        VALUES (:t, :m, :p, :now)
                        """)
                        .param("t", task).param("m", milestone).param("p", projectId).param("now", now).update();
            }
        }
    }

    private UUID statusId(UUID projectId, String category) {
        return jdbc.sql("""
                SELECT id FROM workflow_statuses WHERE project_id = :p AND category = :c AND archived_at IS NULL
                 ORDER BY position LIMIT 1
                """).param("p", projectId).param("c", category).query(UUID.class).single();
    }
}
