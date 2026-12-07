package com.taskflow.task;

import static com.taskflow.support.api.TaskApi.createTask;
import static com.taskflow.support.api.TaskApi.dependency;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.shared.domain.IdGenerator;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 보드·타임라인 <b>응답</b> 상한 2,000 (D-011·D-048 A-04, 테스트 전략 L-11·§13.6, AC-068). 데이터 상한이 아니다 — 2,001번째 생성·복원은
 * 201·200 이고, 응답만 정렬 순서로 앞에서부터 2,000건을 담고 {@code truncated=true}. 보드 열의 {@code taskCount} 는 실제 개수.
 *
 * <p>대량 Given(활성 2,000건)은 속도를 위해 SQL 로 넣는다 — 앱이 만들 수 있는 행(같은 프로젝트의 활성 상태·카테고리 사본·DONE 이면
 * 완료 시각, 테스트 전략 DI-4 의 "불가능한 상황 금지"는 지킨다). 경계를 넘는 2,001번째와 보관·복원은 실제 API 로 한다.
 */
@Tag("L-11")
class TaskViewLimitIntegrationTest extends IntegrationTest {

    private static final int LIMIT = 2_000;
    private static final DateTimeFormatter SQL_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSSSSS");

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    IdGenerator ids;

    /**
     * AC-068: 활성 2,000(할 일 1,000 · 진행 중 600 · 완료 300 · 취소 100)에 1개 더 생성 → 201 · 보드 카드 2,000, {@code truncated=true}, 열
     * {@code taskCount} 는 실제(1,001 · 600 · 300 · 100, 합 2,001) — 열 순서 → 열 안 정렬로 앞에서부터 채워 마지막 열의 마지막 카드 하나가
     * 빠진다 · 타임라인 2,000 + {@code truncated}(정렬 순서의 마지막 — 가장 늦게 만든 Task — 와 그 간선이 빠진다) · 하나를 보관해 2,000이
     * 되면 둘 다 {@code truncated=false} · 복원(200)하면 다시 잘린다.
     */
    @Test
    @Tag("AC-068")
    void boardsAndTimelinesCapTheirResponseNotTheData() {
        TestApi api = new TestApi(mockMvc);
        ProjectWorld world = ProjectWorld.create(api, "limit");
        Map<String, UUID> statuses = statuses(world.p1Id());
        insertTasks(world, statuses, Map.of("NOT_STARTED", 1_000, "IN_PROGRESS", 600, "DONE", 300, "CANCELLED", 100));
        String first = taskId(world.p1Id(), "대량 0000");
        String second = taskId(world.p1Id(), "대량 0001");

        String last = createTask(world.pmember1(), world.p1(), "마지막");
        String kept = dependency(world.pmember1(), first, second);
        String cut = dependency(world.pmember1(), first, last);

        ApiResponse board = TaskApi.board(world.viewer1(), world.p1());
        assertThat(board.<Boolean>json("$.truncated")).isTrue();
        assertThat(board.<List<Integer>>json("$.columns[*].taskCount")).containsExactly(1_001, 600, 300, 100);
        assertThat(sizes(board.json("$.columns[*].tasks"))).containsExactly(1_001, 600, 300, 99);
        assertThat(board.<List<String>>json("$.columns[3].tasks[*].title")).as("마지막 열의 열 안 정렬 마지막(가장 늦게 생성)이 빠진다")
                .doesNotContain("대량 1999").contains("대량 1998");
        assertThat(board.<List<String>>json("$.columns[0].tasks[*].id")).contains(last);

        ApiResponse timeline = TaskApi.timeline(world.viewer1(), world.p1());
        assertThat(timeline.<Boolean>json("$.truncated")).isTrue();
        assertThat(timeline.<List<String>>json("$.tasks[*].id")).hasSize(LIMIT).doesNotContain(last)
                .startsWith(first, second);
        assertThat(timeline.<List<String>>json("$.dependencies[*].id")).as("응답에서 빠진 Task 의 간선은 빠진다")
                .containsExactly(kept).doesNotContain(cut);

        TaskApi.archive(world.pmember1(), last).expectStatus(200);
        ApiResponse full = TaskApi.board(world.viewer1(), world.p1());
        assertThat(full.<Boolean>json("$.truncated")).as("정확히 2,000이면 잘리지 않는다").isFalse();
        assertThat(sizes(full.json("$.columns[*].tasks"))).containsExactly(1_000, 600, 300, 100);
        assertThat(full.<List<Integer>>json("$.columns[*].taskCount")).containsExactly(1_000, 600, 300, 100);
        ApiResponse fullTimeline = TaskApi.timeline(world.viewer1(), world.p1());
        assertThat(fullTimeline.<Boolean>json("$.truncated")).isFalse();
        assertThat(fullTimeline.<List<Object>>json("$.tasks")).hasSize(LIMIT);

        TaskApi.restore(world.pmember1(), last).expectStatus(200);
        assertThat(TaskApi.board(world.viewer1(), world.p1()).<Boolean>json("$.truncated")).as("복원도 막지 않는다(L-11)")
                .isTrue();
        assertThat(TaskApi.timeline(world.viewer1(), world.p1()).<Boolean>json("$.truncated")).isTrue();
    }

    /**
     * AC-386(b) (WBS-07 — D-130·D-131): 잘린 타임라인은 <b>WBS 전위의 앞부분</b>이다 — 시작일·생성 순이 아니다. 최상위 2,000(SQL)에 첫 Task
     * 아래 하위 하나(API — 가장 늦게 만들고 시작일도 가장 늦다)를 더하면 2,001 → 하위는 전위 둘째(코드 {@code 1.1}·깊이 1)로 응답에 있고,
     * 빠지는 것은 전위의 마지막인 최상위 마지막({@code 대량 1999})과 그 간선이다. 보드는 열 순서 그대로(카드 순서는 바뀌지 않는다).
     */
    @Test
    @Tag("AC-386")
    void aTruncatedTimelineKeepsTheHeadOfTheWbsPreOrder() {
        TestApi api = new TestApi(mockMvc);
        ProjectWorld world = ProjectWorld.create(api, "limitwbs");
        insertTasks(world, statuses(world.p1Id()), Map.of("NOT_STARTED", 2_000));
        String first = taskId(world.p1Id(), "대량 0000");
        String second = taskId(world.p1Id(), "대량 0001");
        String lastTop = taskId(world.p1Id(), "대량 1999");
        String child = TaskApi.createTask(world.pmember1(), world.p1(), "첫 Task 의 하위",
                Map.of("parentTaskId", first, "startDate", "2030-01-01")).json("$.id");
        String kept = dependency(world.pmember1(), second, child);
        String cut = dependency(world.pmember1(), second, lastTop);

        ApiResponse timeline = TaskApi.timeline(world.viewer1(), world.p1());
        assertThat(timeline.<Boolean>json("$.truncated")).isTrue();
        List<String> ids = timeline.json("$.tasks[*].id");
        assertThat(ids).hasSize(LIMIT).startsWith(first, child, second).doesNotContain(lastTop);
        assertThat(ids.getLast()).as("전위 2,000번째 = 최상위 1,999번째").isEqualTo(taskId(world.p1Id(), "대량 1998"));
        assertThat(timeline.<List<String>>json("$.tasks[0:3].wbsCode")).containsExactly("1", "1.1", "2");
        assertThat(timeline.<List<Integer>>json("$.tasks[0:3].depth")).containsExactly(0, 1, 0);
        assertThat(timeline.<String>json("$.tasks[1999].wbsCode")).isEqualTo("1999");
        assertThat(timeline.<List<String>>json("$.dependencies[*].id")).as("잘린 Task 의 간선은 빠진다")
                .containsExactly(kept).doesNotContain(cut);

        ApiResponse board = TaskApi.board(world.viewer1(), world.p1());
        assertThat(board.<Boolean>json("$.truncated")).isTrue();
        assertThat(board.<List<String>>json("$.columns[0].tasks[*].title")).as("보드 열 안 순서는 그대로(D-131) — 하위는 열 끝")
                .hasSize(LIMIT).startsWith("대량 0000", "대량 0001").doesNotContain("첫 Task 의 하위");
    }

    /** 필터로 2,000 이하가 되면 잘리지 않는다 — 응답 상한은 "필터에 맞는 Task" 기준이다(계약 {@code getBoard}). */
    @Test
    void aNarrowerFilterFitsUnderTheCap() {
        TestApi api = new TestApi(mockMvc);
        ProjectWorld world = ProjectWorld.create(api, "limitfilter");
        insertTasks(world, statuses(world.p1Id()), Map.of("NOT_STARTED", 2_001));
        createTask(world.pmember1(), world.p1(), "골라낼 Task", Map.of("priority", "URGENT"));

        ApiResponse urgent = world.viewer1().browser().get(TaskApi.boardPath(world.p1()) + "?priority=URGENT")
                .expectStatus(200);
        assertThat(urgent.<Boolean>json("$.truncated")).isFalse();
        assertThat(urgent.<List<String>>json("$.columns[*].tasks[*].title")).containsExactly("골라낼 Task");
        assertThat(urgent.<List<Integer>>json("$.columns[*].taskCount")).containsExactly(1, 0, 0, 0);
        ApiResponse all = TaskApi.board(world.viewer1(), world.p1());
        assertThat(all.<Boolean>json("$.truncated")).isTrue();
        assertThat(all.<List<Integer>>json("$.columns[*].taskCount")).containsExactly(2_002, 0, 0, 0);
        assertThat(all.<String>json("$.columns[0].tasks[0].title")).as("우선순위 높은 것이 먼저").isEqualTo("골라낼 Task");
    }

    // ── 픽스처 ─────────────────────────────────────────────────────────────────────

    /** 카테고리 → 그 프로젝트의 시드 상태 ID. */
    private Map<String, UUID> statuses(UUID projectId) {
        Map<String, UUID> byCategory = new LinkedHashMap<>();
        jdbc.sql("SELECT id, category FROM workflow_statuses WHERE project_id = :p AND archived_at IS NULL ORDER BY position")
                .param("p", projectId)
                .query((rs, rowNum) -> Map.entry(rs.getString("category"), rs.getObject("id", UUID.class)))
                .list()
                .forEach(entry -> byCategory.putIfAbsent(entry.getKey(), entry.getValue()));
        return byCategory;
    }

    /**
     * 카테고리별 개수만큼 보관되지 않은 최상위 Task 를 SQL 로 넣는다 — 제목 {@code 대량 0000} 부터 순서대로(카테고리는 {@code counts} 를
     * 할 일 → 진행 중 → 완료 → 취소 순으로 채운다), 생성 시각은 2026-10-01 부터 1초씩(실제 API 로 만든 Task 보다 앞선다), DONE 은 완료 시각.
     */
    private void insertTasks(ProjectWorld world, Map<String, UUID> statuses, Map<String, Integer> counts) {
        List<String> rows = new ArrayList<>();
        LocalDateTime base = LocalDateTime.of(2026, 10, 1, 0, 0);
        int n = 0;
        for (String category : List.of("NOT_STARTED", "IN_PROGRESS", "DONE", "CANCELLED")) {
            int count = counts.getOrDefault(category, 0);
            for (int i = 0; i < count; i++, n++) {
                String at = "'" + SQL_TIME.format(base.plusSeconds(n)) + "'";
                rows.add("('%s', '%s', '%s', '%s', '대량 %04d', %d, %d, %s, '%s', %s, %s)".formatted(ids.newId(), world.p1Id(),
                        statuses.get(category), category, n, 65_536L * (i + 1), 65_536L * (n + 1),
                        category.equals("DONE") ? at : "NULL",
                        world.pmember1().id(), at, at));
            }
        }
        for (int from = 0; from < rows.size(); from += 500) {
            StringJoiner values = new StringJoiner(", ");
            rows.subList(from, Math.min(from + 500, rows.size())).forEach(values::add);
            jdbc.sql("""
                    INSERT INTO tasks (id, project_id, status_id, status_category, title, position, wbs_position, completed_at,
                                       created_by, created_at, updated_at)
                    VALUES\s""" + values).update();
        }
    }

    private String taskId(UUID projectId, String title) {
        return jdbc.sql("SELECT id FROM tasks WHERE project_id = :p AND title = :t").param("p", projectId)
                .param("t", title).query(UUID.class).single().toString();
    }

    private static List<Integer> sizes(List<List<Object>> columns) {
        return columns.stream().map(List::size).toList();
    }
}
