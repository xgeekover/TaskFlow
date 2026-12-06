package com.taskflow.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import com.taskflow.shared.domain.IdGenerator;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.SqlStatementCounter;
import com.taskflow.support.SqlStatementCounter.Measured;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.WorkflowApi;
import com.taskflow.task.domain.TaskPolicies;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * P5-T06 반증 — 자원 소모: 보드·타임라인의 응답 상한(D-011·D-048 A-04)이 응답 크기를 실제로 묶는가.
 *
 * <p><b>P5-S-04 (MEDIUM) 수정 회귀 — D-069.</b> 고치기 전에는 상한이 {@code Timeline.tasks} 만 묶어 {@code dependencies}·{@code warnings}
 * 가 응답에 든 Task 사이의 간선 전부였다 — Task 당 100(D-049)만큼, 즉 응답 Task 수의 최대 50배(Task 2,000 이면 간선·경고 각 98,725, 응답
 * 40.8 MB, 기본 512 MB 힙의 테스트 JVM 이 두 번째 요청 근처에서 죽었다 — security-review.md P5-3). 이제 간선도 <b>응답 상한
 * 5,000</b>({@link TaskPolicies#MAX_TIMELINE_DEPENDENCIES})이다: 응답에 담긴 Task 사이의 간선을 의존성 {@code id} 순으로 앞에서부터
 * 5,000 건, 넘으면 {@code truncated=true}, 경고는 담긴 간선에서만. 여기서는 앱이 그대로 만들 수 있는 그래프(각 Task 의 의존성 ≤ 100,
 * 순환 없음 — API 로도 받아들여짐을 확인)를 SQL 로 빨리 깔고 Task 200개(간선 8,726 — Task 상한 아래)로 본다. 경계(5,001 → 잘림,
 * 5,000 → 안 잘림)는 같은 그래프에서 뒤쪽 간선을 지워 본다.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class Phase5ResourceBoundsSecurityTest extends IntegrationTest {

    private static final int TASKS = 200;
    private static final int FORWARD_NEIGHBOURS = 50;
    private static final int CAP = TaskPolicies.MAX_TIMELINE_DEPENDENCIES;
    /** {@code SqlStatementCounter} 는 문장 앞 160자만 남긴다 — 인덱스 이름 앞부분까지. */
    private static final String PINNED_EDGE_INDEX = "FROM task_dependencies FORCE INDEX (ix_task_dependencies__project_id";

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
    void p5s04TimelineEdgesAndWarningsStopAtTheEdgeResponseCap() throws Exception {
        assertThat(CAP).as("D-069 — 간선 응답 상한").isEqualTo(5_000);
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
                INSERT INTO tasks (id, project_id, status_id, status_category, title, priority, position, wbs_position,
                                   created_by, start_date, due_date, version, created_at, updated_at)
                VALUES (?, ?, ?, 'NOT_STARTED', ?, 'NONE', ?, 65536, ?, ?, ?, 0, ?, ?)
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
        List<String> byId = edgeIds(projectId);
        assertThat(byId).as("전제: 간선이 상한보다 많다").hasSize(edges.size() + 1).hasSizeGreaterThan(CAP);

        Measured<Map<String, Object>> measured = SqlStatementCounter.measure(() -> timeline(project));
        Map<String, Object> timeline = measured.result();
        assertThat(measured.statements().stream().filter(sql -> sql.contains("FROM task_dependencies")))
                .as("간선은 응답 Task 사이의 것만 한 문장으로 — 선행 쪽 인덱스를 고정(통계로 기본 키 순서 전체 훑기를 고르지 않게)")
                .singleElement().satisfies(sql -> assertThat(sql).contains(PINNED_EDGE_INDEX));
        assertThat(timeline.get("truncated")).as("간선이 상한을 넘었다 — Task 는 상한 아래여도 잘린 응답").isEqualTo(true);
        assertThat((List<?>) timeline.get("tasks")).hasSize(TASKS);
        assertThat(ids(timeline, "dependencies", "id")).as("응답 Task 사이의 간선을 의존성 id 순으로 앞에서부터 5,000건")
                .containsExactlyElementsOf(byId.subList(0, CAP));
        assertThat(ids(timeline, "warnings", "dependencyId")).as("경고는 담긴 간선에서만(여기서는 담긴 간선 모두가 충돌), 간선 순서")
                .containsExactlyElementsOf(byId.subList(0, CAP));

        // 경계 — 상한 + 1 이면 잘리고, 상한이면 안 잘린다(같은 문장으로 상한 + 1 을 읽어 판정 — D-066 원칙)
        keepFirstEdges(projectId, CAP + 1);
        Map<String, Object> overByOne = timeline(project);
        assertThat(overByOne.get("truncated")).as("간선 5,001").isEqualTo(true);
        assertThat(ids(overByOne, "dependencies", "id")).containsExactlyElementsOf(byId.subList(0, CAP));
        keepFirstEdges(projectId, CAP);
        Map<String, Object> atCap = timeline(project);
        assertThat(atCap.get("truncated")).as("간선 5,000 — 잘리지 않았다").isEqualTo(false);
        assertThat(ids(atCap, "dependencies", "id")).containsExactlyElementsOf(byId.subList(0, CAP));
    }

    /** 타임라인 응답(VIEWER — {@code Client} 가 계약 스키마로 검증한다). 본문 크기는 간선·경고 상한으로 묶인다. */
    private Map<String, Object> timeline(String project) {
        String body = TaskApi.timeline(world.viewer, project).body();
        assertThat(body.length()).as("Task 200 + 간선 5,000 + 경고 5,000 — 2.5 MB 아래").isLessThan(2_500_000);
        return JsonPath.read(body, "$");
    }

    private List<String> edgeIds(UUID projectId) {
        return jdbc.sql("SELECT id FROM task_dependencies WHERE project_id = :p ORDER BY id").param("p", projectId)
                .query(String.class).list();
    }

    /** id 순으로 앞의 {@code keep} 개만 남긴다. */
    private void keepFirstEdges(UUID projectId, int keep) {
        List<String> current = edgeIds(projectId);
        List<Object[]> doomed = new ArrayList<>();
        for (String id : current.subList(keep, current.size())) {
            doomed.add(new Object[] {id});
        }
        jdbcTemplate.batchUpdate("DELETE FROM task_dependencies WHERE id = ?", doomed);
        assertThat(edgeIds(projectId)).hasSize(keep);
    }

    @SuppressWarnings("unchecked")
    private static List<String> ids(Map<String, Object> timeline, String array, String field) {
        List<Map<String, Object>> items = (List<Map<String, Object>>) timeline.get(array);
        List<String> values = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Map<String, Object> item : items) {
            String value = (String) item.get(field);
            assertThat(seen.add(value)).as("%s 의 %s 가 겹치지 않는다", array, field).isTrue();
            values.add(value);
        }
        return values;
    }
}
