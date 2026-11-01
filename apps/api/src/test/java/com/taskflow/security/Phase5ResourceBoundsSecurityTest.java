package com.taskflow.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

import com.jayway.jsonpath.JsonPath;
import com.taskflow.shared.domain.IdGenerator;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.WorkflowApi;
import java.nio.charset.StandardCharsets;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * P5-T06 반증 — 자원 소모: 보드·타임라인의 "응답 상한 2,000"(D-011·D-048 A-04)이 응답 크기를 실제로 묶는가.
 *
 * <p><b>P5-S-04 (MEDIUM) 현재 동작 고정.</b> 상한은 {@code Timeline.tasks} 만 묶는다 — {@code dependencies}·{@code warnings} 는 응답에
 * 든 Task 사이의 간선 전부라 Task 당 100(D-049)만큼, 즉 응답 Task 수의 최대 50배까지 커진다(계약 {@code Timeline} 에 상한 없음). 여기서는
 * 앱이 그대로 만들 수 있는 그래프(각 Task 의 의존성 ≤ 100, 순환 없음 — API 로도 받아들여짐을 확인)를 SQL 로 빨리 깔고 Task 200개로
 * 비율을 보인다: 간선 8,726 · 경고 8,726(SQL 8,725 + API 1) = Task 의 87배 항목. Task 2,000개(상한)면 간선·경고 각 98,725 — 스크래치 측정(커밋하지 않음 —
 * security-review.md P5-3)에서 응답 40.8 MB, 요청 하나의 할당 약 0.72 GB, 기본 512 MB 힙의 테스트 JVM 이 두 번째 요청 근처에서 죽었다.
 * 고치면(간선·경고 상한 또는 프로젝트 간선 상한) 이 테스트의 기대를 바꾼다.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class Phase5ResourceBoundsSecurityTest extends IntegrationTest {

    private static final int TASKS = 200;
    private static final int FORWARD_NEIGHBOURS = 50;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    IdGenerator ids;

    private SecurityWorld world;

    @BeforeAll
    void createWorld() {
        world = SecurityWorld.create(new TestApi(mockMvc), "p5res");
    }

    @Test
    void p5s04TimelineEdgesAndWarningsGrowFiftyfoldBeyondTheTaskCount() throws Exception {
        String project = world.freshProject(world.uniqueName("자원 상한"), false);
        UUID projectId = UUID.fromString(project);
        UUID status = UUID.fromString(WorkflowApi.statusId(world.manager, project, "To Do"));
        Timestamp created = Timestamp.valueOf(LocalDateTime.of(2026, 10, 1, 0, 0));

        // 일정이 모두 겹친다(후행 시작 1/1 < 선행 마감 12/31) → 모든 간선이 경고도 된다
        List<UUID> tasks = new ArrayList<>();
        List<Object[]> taskRows = new ArrayList<>();
        for (int i = 0; i < TASKS; i++) {
            UUID id = ids.newId();
            tasks.add(id);
            taskRows.add(new Object[] {id.toString(), project, status.toString(), "부하 " + i, (long) (i + 1) * 1024,
                    world.member.id().toString(), Date.valueOf(LocalDate.of(2026, 1, 1)),
                    Date.valueOf(LocalDate.of(2026, 12, 31)), created, created});
        }
        jdbcTemplate.batchUpdate("""
                INSERT INTO tasks (id, project_id, status_id, status_category, title, priority, position, created_by,
                                   start_date, due_date, version, created_at, updated_at)
                VALUES (?, ?, ?, 'NOT_STARTED', ?, 'NONE', ?, ?, ?, ?, 0, ?, ?)
                """, taskRows);
        List<Object[]> edges = new ArrayList<>();
        for (int i = 0; i < TASKS; i++) {
            for (int j = i + 1; j <= i + FORWARD_NEIGHBOURS && j < TASKS; j++) {
                edges.add(new Object[] {ids.newId().toString(), project, tasks.get(i).toString(), tasks.get(j).toString(),
                        world.member.id().toString(), created});
            }
        }
        jdbcTemplate.batchUpdate("""
                INSERT INTO task_dependencies (id, project_id, predecessor_task_id, successor_task_id, type, created_by,
                                               created_at)
                VALUES (?, ?, ?, ?, 'FINISH_TO_START', ?, ?)
                """, edges);
        Long maxPerTask = jdbc.sql("""
                SELECT MAX(n) FROM (SELECT t.id, COUNT(d.id) AS n FROM tasks t
                  JOIN task_dependencies d ON d.predecessor_task_id = t.id OR d.successor_task_id = t.id
                 WHERE t.project_id = :p GROUP BY t.id) x
                """).param("p", projectId).query(Long.class).single();
        assertThat(maxPerTask).as("전제: 앱이 만들 수 있는 그래프 — Task 당 의존성 ≤ 100(D-049)").isLessThanOrEqualTo(100);
        // 전제: API 도 같은 모양을 받아들인다 — 두 끝이 100 미만인 간선 하나 더(순환 아님)
        TaskApi.addDependency(world.member, tasks.get(TASKS - 1).toString(), tasks.get(0).toString()).expectStatus(201);

        MvcResult result = world.viewer.browser().performOutsideContract(HttpMethod.GET,
                request(HttpMethod.GET, TaskApi.timelinePath(project)));
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        Map<String, Object> timeline = JsonPath.read(body, "$");
        List<?> shownTasks = (List<?>) timeline.get("tasks");
        List<?> dependencies = (List<?>) timeline.get("dependencies");
        List<?> warnings = (List<?>) timeline.get("warnings");
        int expectedEdges = edges.size() + 1;
        assertThat(timeline.get("truncated")).as("Task 는 상한 아래").isEqualTo(false);
        assertThat(shownTasks).hasSize(TASKS);
        // 현재 동작(P5-S-04): 간선·경고는 Task 상한과 무관하게 전부 — Task 의 약 87배 항목
        assertThat(dependencies).as("간선 전부(상한 없음)").hasSize(expectedEdges);
        assertThat(warnings).as("경고 전부(상한 없음 — API 로 더한 간선도 같은 날짜 범위라 충돌)").hasSize(expectedEdges);
        assertThat(dependencies.size() + warnings.size()).as("Task 수의 50배를 넘는 항목")
                .isGreaterThan(TASKS * 50);
        assertThat(body.length()).as("Task 200개 응답이 1.5 MB 를 넘는다").isGreaterThan(1_500_000);
    }
}
