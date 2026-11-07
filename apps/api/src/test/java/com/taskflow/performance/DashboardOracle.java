package com.taskflow.performance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.jayway.jsonpath.DocumentContext;
import com.taskflow.shared.infrastructure.persistence.JdbcValues;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 대시보드 응답의 <b>기대값</b> (P7-T03 2단계 — 응답 내용 검증, 테스트 전략 §12 "틀린 응답을 잰 수치가 아니게"). 앱의 SQL·판정식 조각을
 * 다시 쓰지 않는다: 원시 행(프로젝트·멤버십·Task)을 단순한 SQL 로 읽어 Java 로 센다 — <b>정의만 같다</b>.
 *
 * <ul>
 *   <li>범위(D-013·D-018): 보관되지 않은 프로젝트 중 그 사용자가 명시적 구성원이거나 그 워크스페이스의 OWNER·ADMIN 인 것 — 앱의
 *       {@code VIEWER_FROM}·{@code ACCESSIBLE}(조인 + EXISTS)과 다른 모양(합집합)의 같은 정의.</li>
 *   <li>세는 행: 범위 안 보관되지 않은 Task. 카테고리는 Task 의 상태 카테고리 사본(D-015). 지연 = 끝나지 않음 ∧ 마감 &lt; 오늘, 임박 = 끝나지
 *       않음 ∧ 오늘 ≤ 마감 ≤ 오늘 + {@code dueSoonDays}(D-026a — 경계 포함). {@code progress} = 완료 ÷ (전체 − 취소), 분모 0 이면 null.</li>
 *   <li>정렬: 우선순위 랭크는 계약 {@code Priority} 의 나열 순서(NONE &lt; LOW &lt; MEDIUM &lt; HIGH &lt; URGENT — D-016), 날짜의 없음은 방향과
 *       관계없이 뒤, 마지막 키 {@code id} 는 마지막 정렬 키의 방향(D-048 A-22). {@code id} 순서는 DB 의 UUID 순서 그대로다(행을
 *       {@code ORDER BY t.id} 로 읽어 순번을 매긴다 — UUID 문자열·Java {@code UUID.compareTo} 와 다를 수 있는 비교를 가정하지 않는다).</li>
 *   <li>프로젝트 대시보드의 담당자 순서(D-083): 표시 이름(DB 콜레이션) → 사용자 {@code id}, 담당자 없음은 마지막 — 순서는 사용자 표에서
 *       {@code ORDER BY display_name, id} 로 따로 읽는다.</li>
 * </ul>
 */
final class DashboardOracle {

    /** 계약 {@code Priority} 의 나열 순서(D-016) — 앱의 {@code Priority.rank()} 를 쓰지 않고 따로 적는다. */
    private static final Map<String, Integer> PRIORITY_RANK = Map.of("NONE", 0, "LOW", 1, "MEDIUM", 2, "HIGH", 3,
            "URGENT", 4);
    private static final Set<String> OPEN = Set.of("NOT_STARTED", "IN_PROGRESS");

    private final JdbcTemplate jdbc;

    DashboardOracle(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Task 한 행(보관되지 않은 것만 읽는다).
     *
     * @param idRank DB 의 {@code ORDER BY t.id} 순번(0부터) — {@code id} 정렬 키
     */
    record TaskRow(UUID id, UUID projectId, UUID workspaceId, UUID statusId, String category, UUID assigneeId,
            String priority, LocalDate dueDate, Instant updatedAt, int idRank) {

        boolean open() {
            return OPEN.contains(category);
        }

        boolean overdue(LocalDate today) {
            return open() && dueDate != null && dueDate.isBefore(today);
        }

        boolean dueSoon(LocalDate today, int dueSoonDays) {
            return open() && dueDate != null && !dueDate.isBefore(today) && !dueDate.isAfter(today.plusDays(dueSoonDays));
        }

        int priorityRank() {
            return PRIORITY_RANK.get(priority);
        }
    }

    /** 계약 {@code TaskCounts} 의 기대값. */
    record Counts(int total, int notStarted, int inProgress, int done, int cancelled, int overdue, int dueSoon,
            Double progress) {

        static Counts of(Collection<TaskRow> rows, LocalDate today, int dueSoonDays) {
            int notStarted = count(rows, row -> row.category().equals("NOT_STARTED"));
            int inProgress = count(rows, row -> row.category().equals("IN_PROGRESS"));
            int done = count(rows, row -> row.category().equals("DONE"));
            int cancelled = count(rows, row -> row.category().equals("CANCELLED"));
            int total = rows.size();
            Double progress = total - cancelled == 0 ? null : (double) done / (total - cancelled);
            return new Counts(total, notStarted, inProgress, done, cancelled, count(rows, row -> row.overdue(today)),
                    count(rows, row -> row.dueSoon(today, dueSoonDays)), progress);
        }

        private static int count(Collection<TaskRow> rows, Predicate<TaskRow> test) {
            return (int) rows.stream().filter(test).count();
        }

        /** 응답의 {@code TaskCounts} 객체({@code path} — 예: {@code $.myTasks})가 이 기대값과 같은지 — 다르면 실패. */
        void assertMatches(DocumentContext json, String path, String what) {
            Map<String, Object> actual = json.read(path);
            assertThat(number(actual, "total")).as(what + " total").isEqualTo(total);
            assertThat(number(actual, "notStarted")).as(what + " notStarted").isEqualTo(notStarted);
            assertThat(number(actual, "inProgress")).as(what + " inProgress").isEqualTo(inProgress);
            assertThat(number(actual, "done")).as(what + " done").isEqualTo(done);
            assertThat(number(actual, "cancelled")).as(what + " cancelled").isEqualTo(cancelled);
            assertThat(number(actual, "overdue")).as(what + " overdue").isEqualTo(overdue);
            assertThat(number(actual, "dueSoon")).as(what + " dueSoon").isEqualTo(dueSoon);
            Object value = actual.get("progress");
            if (progress == null) {
                assertThat(value).as(what + " progress (분모 0 → null)").isNull();
            } else {
                assertThat(value).as(what + " progress").isNotNull();
                assertThat(((Number) value).doubleValue()).as(what + " progress").isCloseTo(progress, within(1e-12));
            }
        }

        String brief() {
            return String.format(java.util.Locale.ROOT, "전체 %,d (진행 전 %,d·중 %,d·완료 %,d·취소 %,d) · 지연 %,d · 임박 %,d · 진행률 %s",
                    total, notStarted, inProgress, done, cancelled, overdue, dueSoon,
                    progress == null ? "null" : String.format(java.util.Locale.ROOT, "%.4f", progress));
        }

        private static int number(Map<String, Object> map, String key) {
            Object value = map.get(key);
            if (value == null) {
                throw new AssertionError("응답에 " + key + " 가 없다: " + map);
            }
            return ((Number) value).intValue();
        }
    }

    // ── 범위 ─────────────────────────────────────────────────────────────────────

    /** 그 사용자의 집계 범위 — 접근 가능하고 보관되지 않은 프로젝트(D-013·D-018). 앱과 다른 모양(합집합)의 같은 정의. */
    Set<UUID> scope(UUID viewer) {
        return new LinkedHashSet<>(jdbc.queryForList("""
                SELECT p.id FROM projects p
                 WHERE p.archived_at IS NULL
                   AND (p.id IN (SELECT pm.project_id FROM project_members pm WHERE pm.user_id = ?)
                        OR p.workspace_id IN (SELECT wm.workspace_id FROM workspace_members wm
                                               WHERE wm.user_id = ? AND wm.role IN ('OWNER', 'ADMIN')))
                 ORDER BY p.id
                """, UUID.class, viewer, viewer));
    }

    /** 그 프로젝트들 중 워크스페이스가 {@code workspaceId} 인 것. */
    Set<UUID> inWorkspace(Set<UUID> projects, UUID workspaceId) {
        if (projects.isEmpty()) {
            return Set.of();
        }
        return new LinkedHashSet<>(jdbc.queryForList("SELECT id FROM projects WHERE workspace_id = ? AND id IN ("
                + placeholders(projects) + ") ORDER BY id", UUID.class, prepend(workspaceId, projects)));
    }

    // ── Task 행 ──────────────────────────────────────────────────────────────────

    /** 프로젝트 묶음의 보관되지 않은 Task 전부 — DB 의 {@code id} 순서로 읽어 순번을 매긴다. */
    List<TaskRow> activeTasks(Collection<UUID> projects) {
        if (projects.isEmpty()) {
            return List.of();
        }
        List<TaskRow> rows = new ArrayList<>();
        jdbc.query("""
                SELECT t.id, t.project_id, p.workspace_id, t.status_id, t.status_category, t.assignee_id, t.priority,
                       t.due_date, t.updated_at
                  FROM tasks t JOIN projects p ON p.id = t.project_id
                 WHERE t.archived_at IS NULL AND p.archived_at IS NULL AND t.project_id IN (""" + placeholders(projects) + """
                )
                 ORDER BY t.id
                """, rs -> {
                    rows.add(new TaskRow(rs.getObject("id", UUID.class), rs.getObject("project_id", UUID.class),
                            rs.getObject("workspace_id", UUID.class), rs.getObject("status_id", UUID.class),
                            rs.getString("status_category"), rs.getObject("assignee_id", UUID.class),
                            rs.getString("priority"), JdbcValues.getLocalDate(rs, "due_date"),
                            JdbcValues.getInstant(rs, "updated_at"), rows.size()));
                }, projects.toArray());
        return rows;
    }

    // ── 정렬 (계약 MyTaskSort·OverdueSort) ───────────────────────────────────────────

    /** 내 업무 기본 정렬 — {@code dueDate,asc}(없음은 뒤) → {@code priority,desc} → {@code id} 내림차순(마지막 키의 방향). */
    static Comparator<TaskRow> myTasksDefault() {
        return dueDateAscendingNullsLast().thenComparing(Comparator.comparingInt(TaskRow::priorityRank).reversed())
                .thenComparing(Comparator.comparingInt(TaskRow::idRank).reversed());
    }

    /** {@code sort=dueDate,desc} — 마감 내림차순(없음은 뒤) → {@code id} 내림차순. */
    static Comparator<TaskRow> dueDateDescending() {
        return Comparator.comparing((TaskRow row) -> row.dueDate() == null)
                .thenComparing(TaskRow::dueDate, Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(Comparator.comparingInt(TaskRow::idRank).reversed());
    }

    /** {@code sort=priority,desc&sort=updatedAt,desc} — 우선순위 랭크 내림차순 → 수정 시각 내림차순 → {@code id} 내림차순. */
    static Comparator<TaskRow> priorityThenUpdatedDescending() {
        return Comparator.comparingInt(TaskRow::priorityRank).reversed()
                .thenComparing(TaskRow::updatedAt, Comparator.reverseOrder())
                .thenComparing(Comparator.comparingInt(TaskRow::idRank).reversed());
    }

    /** 지연 업무 기본 정렬 — {@code dueDate,asc} → {@code id} 오름차순. */
    static Comparator<TaskRow> overdueDefault() {
        return dueDateAscendingNullsLast().thenComparingInt(TaskRow::idRank);
    }

    private static Comparator<TaskRow> dueDateAscendingNullsLast() {
        return Comparator.comparing((TaskRow row) -> row.dueDate() == null)
                .thenComparing(TaskRow::dueDate, Comparator.nullsLast(Comparator.naturalOrder()));
    }

    /** 첫 페이지의 기대 항목 — 조건에 맞는 행을 정렬해 앞에서 {@code size} 개. */
    static List<String> firstPage(Collection<TaskRow> rows, Predicate<TaskRow> filter, Comparator<TaskRow> order,
            int size) {
        return rows.stream().filter(filter).sorted(order).limit(size).map(row -> row.id().toString()).toList();
    }

    // ── 프로젝트 대시보드 ────────────────────────────────────────────────────────────

    /** 프로젝트의 활성 상태 — {@code position} → {@code id}(계약 {@code ProjectDashboard.byStatus} 의 순서). */
    List<UUID> activeStatuses(UUID project) {
        return jdbc.queryForList("SELECT id FROM workflow_statuses WHERE project_id = ? AND archived_at IS NULL"
                + " ORDER BY position, id", UUID.class, project);
    }

    /** 담당자 순서 — 표시 이름(DB 콜레이션) → {@code id}. */
    List<UUID> assigneeOrder(Collection<UUID> users) {
        if (users.isEmpty()) {
            return List.of();
        }
        return jdbc.queryForList("SELECT id FROM users WHERE id IN (" + placeholders(users) + ") ORDER BY display_name, id",
                UUID.class, users.toArray());
    }

    /**
     * 프로젝트 대시보드 응답 전체를 기대값과 맞춘다 — {@code taskCounts}, 상태별(활성 상태 전부·순서·0 포함), 담당자별(순서·담당자 없음
     * 마지막·각 {@code TaskCounts}), 한 시점 일관성(Σ 상태별 = Σ 담당자별 = 전체).
     *
     * @return 확인한 것의 요약(보고서 칸)
     */
    String assertProjectDashboard(DocumentContext json, UUID project, LocalDate today, int dueSoonDays) {
        List<TaskRow> rows = activeTasks(Set.of(project));
        Counts expected = Counts.of(rows, today, dueSoonDays);
        expected.assertMatches(json, "$.taskCounts", "프로젝트 대시보드 taskCounts");
        assertThat(json.read("$.project.id", String.class)).isEqualTo(project.toString());

        List<UUID> statuses = activeStatuses(project);
        Map<UUID, Integer> perStatus = new HashMap<>();
        rows.forEach(row -> perStatus.merge(row.statusId(), 1, Integer::sum));
        List<String> statusIds = json.read("$.byStatus[*].status.id");
        List<Integer> statusCounts = json.read("$.byStatus[*].count");
        assertThat(statusIds).as("byStatus — 활성 상태 전부, position → id")
                .containsExactlyElementsOf(statuses.stream().map(UUID::toString).toList());
        assertThat(statusCounts).as("byStatus 수(0 포함)")
                .containsExactlyElementsOf(statuses.stream().map(id -> perStatus.getOrDefault(id, 0)).toList());

        Map<UUID, List<TaskRow>> byAssignee = new LinkedHashMap<>();
        List<TaskRow> unassigned = new ArrayList<>();
        rows.forEach(row -> {
            if (row.assigneeId() == null) {
                unassigned.add(row);
            } else {
                byAssignee.computeIfAbsent(row.assigneeId(), id -> new ArrayList<>()).add(row);
            }
        });
        List<String> expectedAssignees = new ArrayList<>(assigneeOrder(byAssignee.keySet()).stream().map(UUID::toString)
                .toList());
        if (!unassigned.isEmpty()) {
            expectedAssignees.add(null);
        }
        List<String> assigneeIds = json.read("$.byAssignee[*].assignee.id");
        int groups = json.read("$.byAssignee.length()");
        List<String> actualAssignees = new ArrayList<>();
        for (int i = 0; i < groups; i++) {
            Object assignee = json.read("$.byAssignee[" + i + "].assignee");
            actualAssignees.add(assignee == null ? null : json.read("$.byAssignee[" + i + "].assignee.id", String.class));
        }
        assertThat(assigneeIds).as("담당자 있는 묶음 수").hasSize(byAssignee.size());
        assertThat(actualAssignees).as("byAssignee — 표시 이름 → id, 담당자 없음 마지막")
                .containsExactlyElementsOf(expectedAssignees);
        for (int i = 0; i < groups; i++) {
            String id = actualAssignees.get(i);
            List<TaskRow> group = id == null ? unassigned : byAssignee.get(UUID.fromString(id));
            Counts.of(group, today, dueSoonDays).assertMatches(json, "$.byAssignee[" + i + "].taskCounts",
                    "byAssignee[" + (id == null ? "담당자 없음" : id) + "]");
        }

        int total = json.read("$.taskCounts.total");
        int sumByStatus = statusCounts.stream().mapToInt(Integer::intValue).sum();
        List<Integer> assigneeTotals = json.read("$.byAssignee[*].taskCounts.total");
        int sumByAssignee = assigneeTotals.stream().mapToInt(Integer::intValue).sum();
        assertThat(sumByStatus).as("Σ byStatus.count = taskCounts.total (한 시점)").isEqualTo(total);
        assertThat(sumByAssignee).as("Σ byAssignee.taskCounts.total = taskCounts.total (한 시점)").isEqualTo(total);
        return String.format(java.util.Locale.ROOT, "taskCounts = DB 기대값 (%s) · 상태 %d (Σ %,d) · 담당자 %d%s (Σ %,d) · today %s",
                expected.brief(), statuses.size(), sumByStatus, byAssignee.size(), unassigned.isEmpty() ? "" : " + 없음",
                sumByAssignee, json.read("$.today", String.class));
    }

    // ── 목록 ────────────────────────────────────────────────────────────────────

    /**
     * 페이지 응답(첫 페이지)을 기대값과 맞춘다 — {@code totalElements}, 항목 수, 항목 순서(정렬 정의), 각 항목의 {@code overdue}·
     * {@code dueSoon} 표시.
     *
     * @return 확인한 것의 요약
     */
    static String assertFirstPage(DocumentContext json, Collection<TaskRow> rows, Predicate<TaskRow> filter,
            Comparator<TaskRow> order, int size, LocalDate today, int dueSoonDays) {
        long expectedTotal = rows.stream().filter(filter).count();
        List<String> expectedIds = firstPage(rows, filter, order, size);
        Number totalElements = json.read("$.totalElements");
        List<String> ids = json.read("$.items[*].id");
        assertThat(totalElements.longValue()).as("totalElements = DB 로 센 기대값").isEqualTo(expectedTotal);
        assertThat(ids).as("첫 페이지 항목·순서 = 정렬 정의로 계산한 것").containsExactlyElementsOf(expectedIds);
        Map<String, TaskRow> byId = rows.stream().collect(Collectors.toMap(row -> row.id().toString(), row -> row));
        List<Boolean> overdue = json.read("$.items[*].overdue");
        List<Boolean> dueSoon = json.read("$.items[*].dueSoon");
        for (int i = 0; i < ids.size(); i++) {
            TaskRow row = Objects.requireNonNull(byId.get(ids.get(i)));
            assertThat(overdue.get(i)).as("items[%d].overdue", i).isEqualTo(row.overdue(today));
            assertThat(dueSoon.get(i)).as("items[%d].dueSoon", i).isEqualTo(row.dueSoon(today, dueSoonDays));
        }
        return String.format(java.util.Locale.ROOT, "totalElements %,d = DB 기대값 · items %d · 순서 = 정렬 정의", expectedTotal,
                ids.size());
    }

    static String placeholders(Collection<?> values) {
        return values.stream().map(value -> "?").collect(Collectors.joining(", "));
    }

    static Object[] prepend(Object first, Collection<?> rest) {
        List<Object> all = new ArrayList<>();
        all.add(first);
        all.addAll(rest);
        return all.toArray();
    }
}
