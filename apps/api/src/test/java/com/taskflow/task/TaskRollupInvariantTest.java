package com.taskflow.task;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.task.domain.TaskPolicies;
import com.taskflow.task.domain.TaskPolicies.DateRange;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 요약 날짜 집계의 무작위 불변식 테스트 (AC-383 — 속성 테스트, D-129 · 카드 WBS-06 위험 "집계 어긋남"). 고정 시드로 연산 ≥ 500 개 — 부모가
 * 있는·없는 생성(날짜 없음·시작만·마감만·둘 다), 잎의 일정 변경, 날짜를 담은 {@code PATCH}(요약이면 422 {@code SCHEDULE_DERIVED}),
 * {@code moveTask}(다른 부모·최상위 — 순환·깊이로 거부되는 것도 섞임), {@code PATCH parentTaskId}(부모 변경 — 잎은 날짜를 함께 보내기도
 * 하고, 날짜를 담은 요약은 422 {@code SCHEDULE_DERIVED}), 보관, 복원 — 를 API 로 보내고 <b>매 연산 뒤</b> 프로젝트의 모든 요약
 * (보관되지 않은 자식이 있는 보관되지 않은 Task)의 저장된 날짜가 보관되지 않은 자식에서 새로 계산한 값({@link TaskPolicies#summaryRange})과
 * 같은지 본다. 5xx 는 하나도 없어야 한다.
 */
class TaskRollupInvariantTest extends IntegrationTest {

    private static final int OPERATIONS = 520;
    private static final long SEED = 20_261_206L;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    @Test
    @Tag("AC-383")
    void storedSummaryDatesAlwaysEqualTheRecomputedRangeAcrossRandomWrites() {
        ProjectWorld world = ProjectWorld.create(new TestApi(mockMvc), "rollinv");
        RegisteredUser actor = world.pmember1();
        Random random = new Random(SEED);
        Map<String, Integer> outcomes = new TreeMap<>();

        for (int op = 0; op < OPERATIONS; op++) {
            Map<String, Row> rows = rows(world.p1());
            List<Row> active = rows.values().stream().filter(row -> !row.archived()).toList();
            List<Row> archived = rows.values().stream().filter(Row::archived).toList();
            int dice = random.nextInt(100);
            String label;
            ApiResponse response;
            if (active.size() < 6 || dice < 32) {
                Map<String, Object> body = new LinkedHashMap<>(randomDates(random));
                body.put("title", "무작위 " + op);
                List<Row> parents = active.stream().filter(row -> depth(rows, row) < 4).toList();
                if (!parents.isEmpty() && random.nextInt(4) != 0) {
                    body.put("parentTaskId", parents.get(random.nextInt(parents.size())).id());
                }
                label = "생성";
                response = actor.browser().post(TaskApi.tasksPath(world.p1()), body);
            } else if (dice < 55) {
                List<Row> leaves = active.stream().filter(row -> !hasActiveChild(rows, row)).toList();
                Row leaf = leaves.get(random.nextInt(leaves.size()));
                Map<String, Object> body = new HashMap<>();
                DateRange range = randomRange(random);
                body.put("version", leaf.version());
                body.put("startDate", range.start() == null ? null : range.start().toString());
                body.put("dueDate", range.due() == null ? null : range.due().toString());
                label = "잎 일정";
                response = actor.browser().patch(TaskApi.schedulePath(leaf.id()), body);
                assertThat(response.status()).as("연산 %d 잎 일정 — %s", op, response.body()).isEqualTo(200);
            } else if (dice < 65) {
                Row any = active.get(random.nextInt(active.size()));
                Map<String, Object> body = new LinkedHashMap<>(randomDates(random));
                body.putIfAbsent("dueDate", null);
                body.put("version", any.version());
                boolean summary = hasActiveChild(rows, any);
                label = summary ? "요약 PATCH" : "잎 PATCH";
                response = actor.browser().patch(TaskApi.taskPath(any.id()), body);
                if (summary) {
                    // 요약 — 한쪽 날짜만 보내도, 일정이 어긋나도 SCHEDULE_DERIVED 가 먼저(일정 422 자리의 앞 — D-129)
                    assertThat(response.status()).as("연산 %d %s — %s", op, label, response.body()).isEqualTo(422);
                    assertThat(response.code()).isEqualTo("SCHEDULE_DERIVED");
                } else if (response.status() == 422) {
                    // 잎 — 마감만 보내면 저장된 시작과 견주므로(변경 후 값) 어긋날 수 있다
                    assertThat(response.code()).as("연산 %d %s — %s", op, label, response.body()).isEqualTo("INVALID_SCHEDULE");
                } else {
                    assertThat(response.status()).as("연산 %d %s — %s", op, label, response.body()).isEqualTo(200);
                }
            } else if (dice < 75) {
                Row moving = active.get(random.nextInt(active.size()));
                List<Row> targets = active.stream().filter(row -> !row.id().equals(moving.id())).toList();
                String target = random.nextInt(5) == 0 ? null : targets.get(random.nextInt(targets.size())).id();
                label = "이동";
                response = actor.browser().post(TaskMoveIntegrationTest.movePath(moving.id()),
                        TaskMoveIntegrationTest.body(moving.version(), target, null));
                assertThat(response.status()).as("연산 %d 이동 — %s", op, response.body()).isIn(200, 422);
            } else if (dice < 82) {
                // updateTask 의 부모 변경(WBS-06 리뷰 c1 R3 — 옛 사슬·새 사슬 집계). 최상위로 보내기도 하고(null — 늘 맞는 모양),
                // 순환·깊이로 거부되는 대상도 섞인다(422 INVALID_PARENT_TASK).
                Row moving = active.get(random.nextInt(active.size()));
                List<Row> targets = active.stream().filter(row -> !row.id().equals(moving.id())).toList();
                String target = random.nextInt(4) == 0 ? null : targets.get(random.nextInt(targets.size())).id();
                boolean summary = hasActiveChild(rows, moving);
                Map<String, Object> body = new HashMap<>();
                body.put("version", moving.version());
                body.put("parentTaskId", target);
                boolean datesSent = random.nextInt(summary ? 4 : 2) == 0;
                if (datesSent) {
                    body.putAll(randomDates(random));
                    body.putIfAbsent("dueDate", null); // 날짜 필드가 늘 본문에 있다
                }
                label = "PATCH 부모";
                response = actor.browser().patch(TaskApi.taskPath(moving.id()), body);
                if (response.status() != 200) {
                    assertThat(response.status()).as("연산 %d %s — %s", op, label, response.body()).isEqualTo(422);
                    assertThat(response.code()).as("연산 %d %s — %s", op, label, response.body())
                            .isIn(summary && datesSent ? List.of("SCHEDULE_DERIVED", "INVALID_PARENT_TASK")
                                    : datesSent ? List.of("INVALID_SCHEDULE", "INVALID_PARENT_TASK")
                                    : List.of("INVALID_PARENT_TASK"));
                }
                if (summary && datesSent) {
                    // 요약에 날짜 — 늘 거부된다. 최상위로 보내기는 모양 규칙을 통과하므로 그 거부는 SCHEDULE_DERIVED 다(D-129)
                    assertThat(response.status()).as("연산 %d %s(요약 + 날짜) — %s", op, label, response.body()).isEqualTo(422);
                    if (target == null) {
                        assertThat(response.code()).as("연산 %d %s — %s", op, label, response.body())
                                .isEqualTo("SCHEDULE_DERIVED");
                    }
                }
            } else if (dice < 92 || archived.isEmpty()) {
                Row target = active.get(random.nextInt(active.size()));
                label = "보관";
                response = actor.browser().post(TaskApi.taskPath(target.id()) + "/archive", Map.of("version", target.version()));
                assertThat(response.status()).as("연산 %d 보관 — %s", op, response.body()).isEqualTo(200);
            } else {
                Row target = archived.get(random.nextInt(archived.size()));
                label = "복원";
                response = actor.browser().post(TaskApi.taskPath(target.id()) + "/restore", Map.of("version", target.version()));
                assertThat(response.status()).as("연산 %d 복원 — %s", op, response.body()).isIn(200, 409);
            }
            assertThat(response.status()).as("연산 %d %s — 5xx 없음: %s", op, label, response.body()).isLessThan(500);
            outcomes.merge(label + " " + response.status(), 1, Integer::sum);
            assertInvariant(world.p1(), op, label);
        }
        System.out.println("집계 불변식 연산 분포(" + OPERATIONS + "): " + outcomes); // 기록용
        assertThat(outcomes.keySet()).as("연산 종류가 고루 돌았다")
                .contains("생성 201", "잎 일정 200", "요약 PATCH 422", "잎 PATCH 200", "이동 200", "PATCH 부모 200", "보관 200",
                        "복원 200");
        long summaries = rows(world.p1()).values().stream().filter(row -> !row.archived())
                .filter(row -> hasActiveChild(rows(world.p1()), row)).count();
        assertThat(summaries).as("끝에 요약이 여럿 있다").isGreaterThan(3);
    }

    private void assertInvariant(String projectId, int op, String label) {
        Map<String, Row> rows = rows(projectId);
        Map<String, List<DateRange>> children = new HashMap<>();
        for (Row row : rows.values()) {
            if (!row.archived() && row.parentId() != null) {
                children.computeIfAbsent(row.parentId(), ignored -> new ArrayList<>()).add(row.range());
            }
        }
        children.forEach((parentId, ranges) -> {
            Row parent = rows.get(parentId);
            if (!parent.archived()) {
                assertThat(parent.range()).as("연산 %d(%s) 뒤 요약 %s = 자식 %s 의 집계", op, label, parentId, ranges)
                        .isEqualTo(TaskPolicies.summaryRange(ranges));
            }
        });
    }

    private static boolean hasActiveChild(Map<String, Row> rows, Row row) {
        return rows.values().stream().anyMatch(other -> !other.archived() && row.id().equals(other.parentId()));
    }

    private static int depth(Map<String, Row> rows, Row row) {
        int depth = 0;
        for (Row cursor = row; cursor.parentId() != null; cursor = rows.get(cursor.parentId())) {
            depth++;
        }
        return depth;
    }

    private static Map<String, Object> randomDates(Random random) {
        DateRange range = randomRange(random);
        Map<String, Object> dates = new LinkedHashMap<>();
        if (range.start() != null) {
            dates.put("startDate", range.start().toString());
        }
        if (range.due() != null) {
            dates.put("dueDate", range.due().toString());
        }
        return dates;
    }

    /** 날짜 없음·시작만·마감만·둘 다(시작 ≤ 마감)를 고루. */
    private static DateRange randomRange(Random random) {
        LocalDate a = LocalDate.of(2026, 12, 1 + random.nextInt(28));
        LocalDate b = LocalDate.of(2026, 12, 1 + random.nextInt(28));
        LocalDate start = a.isBefore(b) ? a : b;
        LocalDate due = a.isBefore(b) ? b : a;
        return switch (random.nextInt(4)) {
            case 0 -> DateRange.NONE;
            case 1 -> new DateRange(start, null);
            case 2 -> new DateRange(null, due);
            default -> new DateRange(start, due);
        };
    }

    private Map<String, Row> rows(String projectId) {
        Map<String, Row> rows = new LinkedHashMap<>();
        jdbc.sql("SELECT id, parent_task_id, archived_at, start_date, due_date, version FROM tasks WHERE project_id = :p")
                .param("p", UUID.fromString(projectId))
                .query((rs, rowNum) -> {
                    java.sql.Date start = rs.getDate("start_date");
                    java.sql.Date due = rs.getDate("due_date");
                    String parent = rs.getString("parent_task_id");
                    return new Row(rs.getString("id"), parent, rs.getObject("archived_at") != null,
                            new DateRange(start == null ? null : start.toLocalDate(), due == null ? null : due.toLocalDate()),
                            rs.getLong("version"));
                }).list().forEach(row -> rows.put(row.id(), row));
        return rows;
    }

    private record Row(String id, String parentId, boolean archived, DateRange range, long version) {
    }
}
