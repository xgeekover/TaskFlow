package com.taskflow.task.infrastructure.persistence;

import com.taskflow.shared.application.PageResult;
import com.taskflow.shared.domain.SortDirection;
import com.taskflow.shared.infrastructure.persistence.JdbcValues;
import com.taskflow.task.application.TaskViews.TaskSort;
import com.taskflow.task.application.TaskViews.TaskSortField;
import com.taskflow.task.application.port.TaskQueryRepository;
import com.taskflow.task.domain.Priority;
import com.taskflow.task.domain.TaskTree;
import com.taskflow.workflow.domain.StatusCategory;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.StringJoiner;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Task 표현·집계 JDBC 어댑터 — 표시에 필요한 프로젝트 이름·상태 이름·사용자 이름을 한 SQL 로 함께 읽는다(N+1 없음). 하위 모듈
 * 테이블({@code projects}·{@code workflow_statuses}·{@code users})은 읽기 전용 조인만 한다(overview §3.4 R1). 마일스톤 테이블은 읽지
 * 않는다(상위 모듈 — 마일스톤 필터는 {@link TaskScope#onlyTaskIds()} 로 온다, D-064).
 *
 * <h2>목록·보드·타임라인 (계약 {@code listTasks}·{@code getBoard}·{@code getTimeline}, 스키마 명세 §3 Q2·Q3·Q3b·Q12)</h2>
 * 접근 판정은 서비스가 먼저 했고, 조건은 셋 다 {@link TaskFilterSql} 하나로 만든다(같은 필터 = 같은 SQL — 뷰 간 일관성). 정렬 열은
 * 허용 목록의 열만 문자열로 들어간다(사용자 입력 없음). 리스트 기본 정렬 {@code createdAt,desc → id desc} 는
 * {@code ix_tasks__project_id_archived_at_created_at} 이 받친다(D-051). 보드·타임라인은 응답 상한(2,000 — D-011)만큼만 읽는다.
 *
 * <h2>집계 (계약 {@code TaskCounts})</h2>
 * 프로젝트별({@link #countsByProject})과 Task 별({@link #countsByTask} — 마일스톤 묶음의 재료)이 판정식 하나({@link #COUNT_COLUMNS})와
 * 문장 하나({@link #counts})를 함께 쓴다 — 묶음 키만 다르다. 대시보드(P7-T01)의 담당자별({@link #countsByAssignee})도 같은 문장이고,
 * (상태, 담당자)별({@link #countsByStatusAndAssignee})은 같은 판정식을 두 키로 묶는다.
 */
@Repository
public class JdbcTaskQueryRepository implements TaskQueryRepository {

    /**
     * 요약 열 — 하위 Task 수는 넣지 않는다(D-069 P5-S-05): 행마다 도는 상관 서브쿼리는 하위 Task 인덱스 통계에 따라(부모 없는 Task 가 많으면
     * {@code innodb_stats_method=nulls_equal} 아래 NULL 한 묶음 — 카디널리티 2~5) 행마다 tasks 를 전부 훑는 계획이 되어 보드·타임라인·리스트가
     * 활성 2만 Task 에서 수십 초였다. 수는 프로젝트 범위 읽기면 골격({@link #skeleton} — D-130), 쓰기 응답이면
     * {@link #activeChildren}, 대시보드면 {@link #activeSubtaskCountsAcrossProjects} 가 센다.
     */
    private static final String SUMMARY_COLUMNS = """
            t.id, t.project_id, p.name AS project_name, p.workspace_id, t.parent_task_id, pt.title AS parent_title,
            pt.status_category AS parent_status_category, pt.archived_at AS parent_archived_at, t.status_id,
            t.status_category, s.name_ko AS status_name_ko, s.name_en AS status_name_en, s.color AS status_color,
            t.title, t.assignee_id, au.display_name AS assignee_name, t.priority, t.start_date, t.due_date,
            t.completed_at, t.archived_at, t.version, t.created_at, t.updated_at""";

    /** 요약의 표시 재료 조인 — {@code FROM tasks t}(인덱스 힌트가 붙을 수 있다 — {@link #dashboardPage}) 바로 뒤에 온다. */
    private static final String SUMMARY_JOINS = """
              JOIN projects p ON p.id = t.project_id
              JOIN workflow_statuses s ON s.project_id = t.project_id AND s.id = t.status_id
              LEFT JOIN tasks pt ON pt.project_id = t.project_id AND pt.id = t.parent_task_id
              LEFT JOIN users au ON au.id = t.assignee_id
            """;

    private static final String SUMMARY_FROM = "  FROM tasks t\n" + SUMMARY_JOINS;

    // ── 판정식 — SQL 글자로 한 벌(D-083: 집계와 목록 필터가 같은 조각을 조립한다) ─────────────────────────────
    // 조각은 AND 로만 잇는다(바깥 괄호 없음 — OR 로 이으려면 괄호로 감싼다). Task 하나의 overdue·dueSoon 표시(TaskSummary)는 같은 규칙의
    // Java 식 TaskPolicies.isOpen·isOverdue·isDueSoon 이다.

    /** "끝나지 않음"(D-015 — DONE·CANCELLED 제외): 지연·임박 판정의 대상. 카테고리는 Task 의 상태 카테고리 사본(이름 무관). */
    private static final String OPEN_CATEGORY = "t.status_category IN ('NOT_STARTED', 'IN_PROGRESS')";

    /**
     * <b>지연</b> = 끝나지 않음 AND {@code due_date < today}(D-026a). 집계 {@link #COUNT_COLUMNS} 의 {@code overdue} 와 목록 필터
     * ({@link #dashboardPage} 의 {@link DueState#OVERDUE})가 이 조각 하나를 쓴다. {@code due_date} 가 NULL 이면 식이 NULL(집계는 건너뛰고
     * 목록에서는 빠진다).
     */
    private static final String OVERDUE_CONDITION = OPEN_CATEGORY + " AND t.due_date < :today";

    /**
     * <b>마감 임박</b> = 끝나지 않음 AND {@code today ≤ due_date ≤ dueSoonUntil}(경계 포함 — 지연과 겹치지 않는다, D-026a). 집계의
     * {@code due_soon} 과 목록 필터({@link DueState#DUE_SOON})가 이 조각 하나를 쓴다.
     */
    private static final String DUE_SOON_CONDITION = OPEN_CATEGORY + " AND t.due_date BETWEEN :today AND :dueSoonUntil";

    /**
     * <b>집계 판정식의 한 곳</b>(계약 {@code TaskCounts} — D-015·D-026a·D-064·D-083): {@code Project.taskCounts}({@link #countsByProject}),
     * {@code Milestone.taskCounts}·{@code Timeline.milestones[].taskCounts}({@link #countsByTask} → application 의 묶음별 합), 대시보드의
     * 담당자별·(상태, 담당자)별이 이 조각을 함께 쓴다. 카테고리 수는 상태 카테고리 사본으로, 지연·임박은 위 조각({@link #OVERDUE_CONDITION}·
     * {@link #DUE_SOON_CONDITION})을 그대로 {@code SUM} 한다 — 목록 필터와 글자가 같다. 식이 NULL 이면 {@code SUM} 이 건너뛴다(묶음 전체가
     * NULL 이면 {@code SUM} 이 NULL → {@code getInt} 0). 세는 행(보관되지 않은 Task)은 {@link #counts} 가 정한다.
     */
    private static final String COUNT_COLUMNS = """
            SUM(t.status_category = 'NOT_STARTED') AS not_started,
            SUM(t.status_category = 'IN_PROGRESS') AS in_progress,
            SUM(t.status_category = 'DONE') AS done,
            SUM(t.status_category = 'CANCELLED') AS cancelled,
            """
            + "SUM(" + OVERDUE_CONDITION + ") AS overdue,\n"
            + "SUM(" + DUE_SOON_CONDITION + ") AS due_soon";

    private final JdbcClient jdbc;

    public JdbcTaskQueryRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<TaskDetailRow> findDetail(UUID taskId) {
        return jdbc.sql("SELECT " + SUMMARY_COLUMNS + """
                ,
                       t.description, t.archived_by, ab.display_name AS archived_by_name, t.archived_via_parent,
                       t.created_by, cb.display_name AS created_by_name
                """ + SUMMARY_FROM + """
                  LEFT JOIN users ab ON ab.id = t.archived_by
                  JOIN users cb ON cb.id = t.created_by
                 WHERE t.id = :id
                """)
                .param("id", taskId)
                .query((rs, rowNum) -> new TaskDetailRow(mapSummary(rs), rs.getString("description"),
                        JdbcValues.getUuid(rs, "archived_by"), rs.getString("archived_by_name"),
                        rs.getBoolean("archived_via_parent"), JdbcValues.getUuid(rs, "created_by"),
                        rs.getString("created_by_name")))
                .optional();
    }

    @Override
    public List<TaskSummaryRow> findSubtasks(UUID projectId, UUID parentTaskId) {
        return jdbc.sql("SELECT " + SUMMARY_COLUMNS + SUMMARY_FROM + """
                 WHERE t.project_id = :projectId AND t.parent_task_id = :parentId
                 ORDER BY t.wbs_position, t.id
                """)
                .param("projectId", projectId)
                .param("parentId", parentTaskId)
                .query((rs, rowNum) -> mapSummary(rs))
                .list();
    }

    /** 단계마다 기본 키 점 읽기 한 문장 — 그 행의 {@code TaskRef} 재료와 다음 부모를 함께 읽는다. 순환 방어 상한은 깊이 5 의 여유분. */
    @Override
    public List<AncestorRow> findAncestors(UUID projectId, UUID parentTaskId) {
        ArrayDeque<AncestorRow> chain = new ArrayDeque<>();
        Set<UUID> seen = new HashSet<>();
        UUID current = parentTaskId;
        while (current != null) {
            if (!seen.add(current) || seen.size() > MAX_ANCESTOR_STEPS) {
                throw new IllegalStateException("Task 부모 사슬에 순환이 있거나 너무 깊다: " + parentTaskId);
            }
            UUID[] next = new UUID[1];
            List<AncestorRow> row = jdbc.sql("""
                    SELECT id, parent_task_id, title, status_category, archived_at FROM tasks
                     WHERE project_id = :projectId AND id = :id
                    """)
                    .param("projectId", projectId)
                    .param("id", current)
                    .query((rs, rowNum) -> {
                        next[0] = JdbcValues.getUuid(rs, "parent_task_id");
                        return new AncestorRow(JdbcValues.getUuid(rs, "id"), rs.getString("title"),
                                StatusCategory.valueOf(rs.getString("status_category")),
                                JdbcValues.getInstant(rs, "archived_at"));
                    })
                    .list();
            if (row.isEmpty()) {
                break; // 정상 경로에서는 없다 — Task 는 지워지지 않는다
            }
            chain.addFirst(row.getFirst());
            current = next[0];
        }
        return List.copyOf(chain);
    }

    /** {@link #findAncestors} 의 순환 방어 상한 — 트리는 5단계(D-128)라 정상 경로에서는 닿지 않는다. */
    private static final int MAX_ANCESTOR_STEPS = 64;

    /**
     * 리스트 기본 정렬(스키마 명세 §3 Q12 — 계약 {@code listTasks} 기본 {@code createdAt,desc} → {@code id desc})을 받치는 인덱스(D-051).
     * InnoDB 보조 인덱스는 끝에 기본 키가 붙어 {@code (project_id, archived_at, created_at, id)} 순서라, 그 프로젝트의 보관되지 않은 범위를
     * 역방향으로 앞에서부터 {@code OFFSET + LIMIT} 건만 읽는다(정렬 없음). 고정하지 않으면 옵티마이저가 같은 범위의 다른
     * {@code (project_id, archived_at, …)} 인덱스로 그 프로젝트의 보관되지 않은 Task 를 전부 읽고 정렬했다(D-084 — 대표 규모에서 고정하면
     * 20행·0.04 ms, D-069·D-071 "통계에 기대지 않는다"). 조건이 범위뿐일 때만({@link TaskFilterSql#activeScopeOnly}) 고정한다 — 필터가
     * 있으면 맞는 인덱스(담당자·상태·마감 등)가 필터마다 달라 옵티마이저에 맡긴다(D-087 의 {@code listMyTasks} 와 같은 이유).
     */
    static final String LIST_DEFAULT_SORT_INDEX = "FORCE INDEX (ix_tasks__project_id_archived_at_created_at)";

    /**
     * 페이지: 조건({@link TaskFilterSql} — 보드·타임라인과 같은 빌더) → 정렬 → 마지막 키 {@code t.id}(방향은 마지막 정렬 키 — D-048
     * A-22). 개수와 항목은 같은 조건이다.
     */
    @Override
    public PageResult<TaskSummaryRow> page(TaskScope scope, int page, int size, List<TaskSort> sort) {
        TaskFilterSql filter = TaskFilterSql.of(scope);
        long total = filter.bind(jdbc.sql(pageCountSql(filter)))
                .query(Long.class)
                .single();
        List<TaskSummaryRow> items = filter.bind(jdbc.sql(pageItemsSql(filter, sort)))
                .param("limit", size)
                .param("offset", PageResult.offset(page, size))
                .query((rs, rowNum) -> mapSummary(rs))
                .list();
        return new PageResult<>(items, page, size, total);
    }

    /**
     * 프로젝트 하나의 개수 문장의 고정 — 리스트 개수({@link #pageCountSql})와 프로젝트 대시보드의 (상태, 담당자) 집계
     * ({@link #STATUS_ASSIGNEE_COUNTS_SQL}) (P8-FIX-B13 — DEF-20261120-01, D-069·D-071 "통계에 기대지 않는다"). 고정하지 않은 두 문장은
     * 대표 규모 P101(활성 2,500)에서 InnoDB 통계 표본에 따라 그 프로젝트의 행만 읽는 ref(작업자 실행 A·B·C —
     * {@code ix_tasks__project_id_parent_task_id_parent_depth}(V11 전 부모 인덱스) 2,778행)와 <b>모든 테넌트의</b> {@code tasks} 전체 훑기(Queen 재측정 —
     * {@code type=ALL} 20,000행)를 오갔다(전체 실행 3 중 1). 인덱스는 대표 규모의 EXPLAIN ANALYZE 로 골랐다(같은 문장·같은 값, 프로젝트로
     * 시작하는 기존 인덱스 넷 — {@code RepresentativeScalePerformanceTest} Order 7, 3회 중 최소 ms): 앞부분 {@code (project_id, archived_at)}
     * 이 조건의 범위({@code project_id = ? AND archived_at IS NULL} / {@code IS NOT NULL}) 그대로인 셋은 그 프로젝트의 보관되지 않은(보관된)
     * Task 만 읽어(2,500) 부모 인덱스(보관된 행까지 2,778)보다 적게 읽는다. 셋은 잡음 안에서 같다 — 차이 0.5 ms 이하, 전체 실행 포함
     * (표적 실행 두 번, 필터 개수 둘·집계 순서로 이것 1.65 · 1.75 · 3.62 / 1.40 · 1.52 · 3.83 ms ↔ 마감일 인덱스 1.97 · 2.23 · 3.72 /
     * 1.73 · 1.78 · 4.06 ↔ 상태 인덱스 1.74 · 1.86 · 3.59 / 1.44 · 1.61 · 3.87, 전체 실행의 집계 3.76 ↔ 3.65 ↔ 3.60 — 같은 계획
     * 두 번이 1.28 · 1.54). 가장 빠르다는 근거는 없다(리뷰 B13 R2). 이것을 고른 까닭은 리스트 기본 정렬 페이지(Q12)와 같은 인덱스를
     * 나눠 쓰는 것이다. 다른 필터(상태·범주·담당자·우선순위·마감·검색·마일스톤)는
     * 행마다 거른다 — 비용 상한은 그 프로젝트의 크기다(필터 없는 개수와 같다, 새 인덱스 없음 — D-099).
     */
    static final String PROJECT_COUNT_INDEX = "FORCE INDEX (ix_tasks__project_id_archived_at_created_at)";

    /** 페이지 개수 문장 — 조건이 무엇이든 {@link #PROJECT_COUNT_INDEX} 로 고정한다(P8-FIX-B13). */
    static String pageCountSql(TaskFilterSql filter) {
        return "SELECT COUNT(*) FROM tasks t " + PROJECT_COUNT_INDEX + filter.where();
    }

    /**
     * 페이지 항목 문장(자리 {@code :limit}·{@code :offset} + {@code filter} 의 값) — 조건이 범위뿐이고 정렬이 리스트 기본
     * ({@code createdAt,desc} 하나)이면 {@link #LIST_DEFAULT_SORT_INDEX} 로 고정한다(Q12). 그 밖의 조합은 고정 전과 글자까지 같은 문장이다.
     */
    static String pageItemsSql(TaskFilterSql filter, List<TaskSort> sort) {
        String tasksIndex = filter.activeScopeOnly() && isListDefaultSort(sort) ? " " + LIST_DEFAULT_SORT_INDEX : "";
        return "SELECT " + SUMMARY_COLUMNS + "  FROM tasks t" + tasksIndex + "\n" + SUMMARY_JOINS + filter.where()
                + orderBy(sort) + " LIMIT :limit OFFSET :offset";
    }

    /** 정렬이 {@code createdAt,desc} 하나인가(마지막 키 {@code t.id DESC} 는 {@link #sortKeys} 가 붙인다) — 인덱스 순서의 역방향과 같다. */
    private static boolean isListDefaultSort(List<TaskSort> sort) {
        return sort.size() == 1 && sort.getFirst().field() == TaskSortField.CREATED_AT
                && sort.getFirst().direction() == SortDirection.DESC;
    }

    /** 보드 열 개수 — 리스트와 같은 조건 + 열(활성 상태) 범위, 상태별 {@code COUNT(*)}(잘린 응답이어도 실제 개수 — D-011). */
    @Override
    public Map<UUID, Integer> countByStatus(TaskScope scope, Collection<UUID> statusIds) {
        Map<UUID, Integer> counts = new HashMap<>();
        if (statusIds.isEmpty()) {
            return counts;
        }
        TaskFilterSql filter = TaskFilterSql.of(scope).withinStatuses(statusIds);
        filter.bind(jdbc.sql(boardCountSql(filter)))
                .query((ResultSet rs) -> {
                    counts.put(JdbcValues.getUuid(rs, "status_id"), rs.getInt("task_count"));
                });
        return counts;
    }

    /** 보드 열 개수 문장 — {@link #STATUS_SCOPE_INDEX} 로 고정(P8-FIX-B13). */
    static String boardCountSql(TaskFilterSql filter) {
        return "SELECT t.status_id, COUNT(*) AS task_count FROM tasks t " + STATUS_SCOPE_INDEX + filter.where()
                + " GROUP BY t.status_id";
    }

    /**
     * 보드 카드 — 리스트와 같은 조건 + 열 범위, 열 순서(상태 {@code position} → {@code id}, 계약 {@code Board.columns}) → 열 안 정렬
     * (계약 {@code BoardSort}) → {@code t.id} 로 앞에서부터 {@code limit} 건. 열 순서로 먼저 정렬하므로 잘릴 때 앞 열부터 채워진다(D-011).
     */
    @Override
    public List<TaskSummaryRow> boardRows(TaskScope scope, Collection<UUID> statusIds, List<TaskSort> sort, int limit) {
        if (statusIds.isEmpty()) {
            return List.of();
        }
        TaskFilterSql filter = TaskFilterSql.of(scope).withinStatuses(statusIds);
        return filter.bind(jdbc.sql("SELECT " + SUMMARY_COLUMNS + SUMMARY_FROM + filter.where()
                        + " ORDER BY s.position ASC, s.id ASC, " + sortKeys(sort) + " LIMIT :limit"))
                .param("limit", limit)
                .query((rs, rowNum) -> mapSummary(rs))
                .list();
    }

    /**
     * 타임라인 후보 ID — 리스트와 같은 조건({@link TaskFilterSql}), {@code id} 만, 순서 없음(D-130 "id 만 거른 문장"). 조건이 무엇이든 그
     * 프로젝트의 보관되지 않은 범위 인덱스({@link #PROJECT_COUNT_INDEX} — 리스트 개수와 같은 고정, 통계에 기대지 않는다 D-069·D-071)로
     * 고정한다 — 범위뿐이면 인덱스만 읽고(기본 키가 인덱스 끝에 있다), 다른 필터는 행마다 거른다(비용 상한은 그 프로젝트의 크기).
     */
    @Override
    public List<UUID> timelineIds(TaskScope scope) {
        TaskFilterSql filter = TaskFilterSql.of(scope);
        return filter.bind(jdbc.sql(timelineIdsSql(filter)))
                .query((rs, rowNum) -> JdbcValues.getUuid(rs, "id"))
                .list();
    }

    /** 타임라인 후보 ID 문장 — {@link #PROJECT_COUNT_INDEX} 로 고정. */
    static String timelineIdsSql(TaskFilterSql filter) {
        return "SELECT t.id FROM tasks t " + PROJECT_COUNT_INDEX + filter.where();
    }

    /**
     * ID 묶음의 요약 행 — 기본 키로 고정(읽는 행 = 묶음 크기 — 묶음이 {@code eq_range_index_dive_limit} 200 을 넘으면 계획이 통계로 정해지므로,
     * {@link #countsByTask} 와 같은 이유 — D-071). 타임라인·트리의 창(전위 앞 2,000)을 읽는다. 보관 조건을 다시 건다 — ID 문장(골격)과 이
     * 문장 사이에 보관된 Task 가 창에 나오지 않는다(WBS-07 리뷰 R1).
     */
    @Override
    public List<TaskSummaryRow> summariesByIds(UUID projectId, Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("SELECT " + SUMMARY_COLUMNS + "  FROM tasks t FORCE INDEX (PRIMARY)\n" + SUMMARY_JOINS
                        + " WHERE t.project_id = :projectId AND t.id IN (:ids) AND t.archived_at IS NULL")
                .param("projectId", projectId)
                .param("ids", List.copyOf(ids))
                .query((rs, rowNum) -> mapSummary(rs))
                .list();
    }

    /** 골격 인덱스(V11 — D-130): {@code (project_id, archived_at, parent_task_id, wbs_position)}. */
    static final String SKELETON_INDEX = "FORCE INDEX (ix_tasks__project_id_archived_at_parent_task_id_wbs_position)";

    /**
     * 골격 문장(D-130 그대로) — 골격 인덱스의 그 프로젝트·보관되지 않은 범위. {@code status_category} 는 인덱스에 없어 행마다 기본 키 조회가
     * 들지만 대표 규모에서 30 ms 아래였다(WBS-02 측정 — {@code RepresentativeScalePerformanceTest} "WBS 골격 문장").
     */
    static final String SKELETON_SQL = "SELECT id, parent_task_id, wbs_position, status_category FROM tasks " + SKELETON_INDEX
            + " WHERE project_id = :projectId AND archived_at IS NULL";

    @Override
    public List<TaskTree.Node> skeleton(UUID projectId) {
        return jdbc.sql(SKELETON_SQL)
                .param("projectId", projectId)
                .query((rs, rowNum) -> mapNode(rs))
                .list();
    }

    /** 부모 인덱스(V11 — 부모 FK 자식 + 형제 순서): {@code (project_id, parent_task_id, wbs_position)}. */
    static final String PARENT_INDEX = "FORCE INDEX (ix_tasks__project_id_parent_task_id_wbs_position)";

    /**
     * 그 부모들의 보관되지 않은 자식 — 부모 인덱스 고정(묶음이 커도 통계에 기대지 않는다 — D-069 P5-S-05: 고정하지 않으면 부모 없는 Task 가
     * 많은 표에서 전체 훑기를 골랐다). 일은 묶음의 ID 수 + 그 자식 수에 비례한다.
     */
    @Override
    public List<TaskTree.Node> activeChildren(UUID projectId, Collection<UUID> parentTaskIds) {
        if (parentTaskIds.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("SELECT id, parent_task_id, wbs_position, status_category FROM tasks " + PARENT_INDEX
                        + " WHERE project_id = :projectId AND parent_task_id IN (:ids) AND archived_at IS NULL")
                .param("projectId", projectId)
                .param("ids", List.copyOf(parentTaskIds))
                .query((rs, rowNum) -> mapNode(rs))
                .list();
    }

    /**
     * 사슬의 Task 마다 앞선 보관되지 않은 형제 수 — 한 문장, 단계마다 스칼라 하위 쿼리 하나: 그 Task 자신({@code me} — 기본 키 점 읽기)의
     * 부모·{@code wbs_position}·{@code id} 로 형제 범위({@code s} — 부모 인덱스 고정, ({@code wbs_position}, {@code id}) 가 앞선 것)를 센다.
     * 읽는 행은 앞선 형제 수에 비례한다(최상위는 앞선 최상위 Task 수 — 프로젝트 크기가 아니다, D-131·NFR-238). 최상위는
     * {@code parent_task_id <=> NULL}(= {@code IS NULL}) 이라 같은 식이다.
     */
    @Override
    public List<Integer> siblingRanks(UUID projectId, List<UUID> chain) {
        if (chain.isEmpty()) {
            return List.of();
        }
        StringJoiner columns = new StringJoiner(",\n       ", "SELECT ", "");
        Map<String, Object> params = new HashMap<>();
        params.put("projectId", projectId);
        for (int i = 0; i < chain.size(); i++) {
            columns.add(siblingRankSubquery(i) + " AS rank_" + i);
            params.put("task" + i, chain.get(i));
        }
        return jdbc.sql(columns.toString())
                .params(params)
                .query((rs, rowNum) -> {
                    List<Integer> ranks = new java.util.ArrayList<>();
                    for (int i = 0; i < chain.size(); i++) {
                        ranks.add(rs.getInt("rank_" + i));
                    }
                    return ranks;
                })
                .single();
    }

    /** {@link #siblingRanks} 의 한 단계 — 자리 {@code :task<i>}. */
    static String siblingRankSubquery(int i) {
        return "(SELECT COUNT(*) FROM tasks me STRAIGHT_JOIN tasks s " + PARENT_INDEX
                + " ON s.project_id = me.project_id AND s.parent_task_id <=> me.parent_task_id"
                + " AND (s.wbs_position < me.wbs_position OR (s.wbs_position = me.wbs_position AND s.id < me.id))"
                + " WHERE me.project_id = :projectId AND me.id = :task" + i + " AND s.archived_at IS NULL)";
    }

    private static TaskTree.Node mapNode(ResultSet rs) throws SQLException {
        return new TaskTree.Node(JdbcValues.getUuid(rs, "id"), JdbcValues.getUuid(rs, "parent_task_id"),
                rs.getLong("wbs_position"), StatusCategory.valueOf(rs.getString("status_category")));
    }

    /**
     * 프로젝트 묶음 범위({@code t.project_id IN (…)})의 집계가 쓰는 인덱스 — 앞부분 {@code (project_id, archived_at)} 이 곧 "그 프로젝트들의
     * 보관되지 않은 Task" 범위다. 고정하지 않으면 접근 가능한 행이 표의 큰 몫일 때(대표 규모 24% — 4,878 / 20,000) 옵티마이저가 {@code tasks}
     * 전체 훑기({@code type=ALL} + 임시 표·정렬)를 골라 비용이 접근 범위가 아니라 <b>모든 테넌트의 Task 수</b>에 비례했다(DEF-20261107-01 —
     * D-069·D-071 "통계에 기대지 않는다"). 고정하면 읽는 행 = 범위 안 보관되지 않은 Task(대표 규모 4,390). 대시보드 지연 목록의 두 문장도 같은
     * 이유로 이것을 쓴다({@link #dashboardPage} — D-087).
     */
    private static final String PROJECT_SCOPE_INDEX = "FORCE INDEX (ix_tasks__project_id_archived_at_due_date)";

    /**
     * 상태별 개수의 고정 — 그 프로젝트의 보관되지 않은 범위를 상태 순서로 담은 인덱스 {@code (project_id, archived_at, status_id, position)}
     * (P8-FIX-B13, D-069·D-071 "통계에 기대지 않는다"). 범위뿐이면 이 인덱스가 문장을 덮어 표의 행을 읽지 않고 상태 순서 그대로 묶는다(임시
     * 표·정렬 없음 — 대표 규모 P101 2,500행 {@code Using index}). 고정 전에도 대표 규모의 전체 실행 셋(작업자 A·B, Queen 재측정 — P8-T09
     * 2단계)이 모두 이것을 골랐다 — 고정은 통계 표본이 바뀌어도 그대로이게 한다(같은 실행에서 고정하지 않은 같은 범위의 개수 문장들이
     * {@code tasks} 전체 훑기로 뒤집혔다 — DEF-20261120-01). 보드 필터(담당자·우선순위·검색 등)가 붙으면 같은 범위를 읽고 행마다 거른다 —
     * 비용 상한은 그 프로젝트의 크기다. 보드 열 개수({@link #boardCountSql})와 상태 사용 수({@link #ACTIVE_TASK_COUNTS_BY_STATUS_SQL})가 쓴다.
     */
    static final String STATUS_SCOPE_INDEX = "FORCE INDEX (ix_tasks__project_id_archived_at_status_id_position)";

    /** 프로젝트별 — {@link #COUNT_COLUMNS} 를 {@code t.project_id} 로 묶는다(계약 {@code Project.taskCounts}). */
    @Override
    public Map<UUID, TaskCountsRow> countsByProject(Collection<UUID> projectIds, LocalDate today,
            LocalDate dueSoonUntil) {
        if (projectIds.isEmpty()) {
            return new HashMap<>();
        }
        return counts("t.project_id", PROJECT_SCOPE_INDEX, "t.project_id IN (:ids)",
                Map.of("ids", List.copyOf(projectIds)), today, dueSoonUntil);
    }

    /**
     * Task 별 — 같은 {@link #COUNT_COLUMNS} 를 {@code t.id} 로 묶는다(한 행 = Task 하나, 값은 0·1). 묶음(마일스톤의 연결 Task)별 합은
     * application 이 한다 — 이 SQL 은 {@code milestone_tasks} 를 읽지 않는다(R1, D-064). 범위는 ID 묶음이라 기본 키로 고정한다 — 읽는 행 =
     * 묶음 크기(묶음이 {@code eq_range_index_dive_limit} 200 을 넘으면 계획이 통계로 정해진다 — 대표 규모에서는 통계에 따라
     * {@code uq_tasks__project_id_id} 와 기본 키 사이를 오갔다, D-071).
     */
    @Override
    public Map<UUID, TaskCountsRow> countsByTask(UUID projectId, Collection<UUID> taskIds, LocalDate today,
            LocalDate dueSoonUntil) {
        if (taskIds.isEmpty()) {
            return new HashMap<>();
        }
        return counts("t.id", "FORCE INDEX (PRIMARY)", "t.project_id = :projectId AND t.id IN (:ids)",
                Map.of("projectId", projectId, "ids", List.copyOf(taskIds)), today, dueSoonUntil);
    }

    /**
     * 집계 한 문장 — {@code groupKey} 별 {@link #COUNT_COLUMNS}, 세는 행은 {@code scope} 안의 <b>보관되지 않은</b> Task(D-018). 범위에 맞는
     * 인덱스는 호출자가 고정해 넘긴다(통계에 기대지 않는다 — D-069·D-071). 묶음 키·인덱스·범위는 이 클래스의 상수 문자열이다(사용자 입력이 SQL 에
     * 들어가지 않는다 — 값은 바인딩).
     */
    private Map<UUID, TaskCountsRow> counts(String groupKey, String index, String scope, Map<String, ?> params,
            LocalDate today, LocalDate dueSoonUntil) {
        Map<UUID, TaskCountsRow> counts = new HashMap<>();
        jdbc.sql("SELECT " + groupKey + " AS group_key, " + COUNT_COLUMNS
                        + " FROM tasks t " + index + " WHERE " + scope + " AND t.archived_at IS NULL GROUP BY " + groupKey)
                .params(params)
                .param("today", today)
                .param("dueSoonUntil", dueSoonUntil)
                .query((ResultSet rs) -> {
                    counts.put(JdbcValues.getUuid(rs, "group_key"), new TaskCountsRow(rs.getInt("not_started"),
                            rs.getInt("in_progress"), rs.getInt("done"), rs.getInt("cancelled"), rs.getInt("overdue"),
                            rs.getInt("due_soon")));
                });
        return counts;
    }

    /** 상태 사용 수 문장 — {@link #STATUS_SCOPE_INDEX} 로 고정(P8-FIX-B13 — 범위뿐이라 늘 덮는 인덱스). */
    static final String ACTIVE_TASK_COUNTS_BY_STATUS_SQL = "SELECT status_id, COUNT(*) AS task_count FROM tasks "
            + STATUS_SCOPE_INDEX + """

                 WHERE project_id = :projectId AND archived_at IS NULL
                 GROUP BY status_id
                """;

    @Override
    public Map<UUID, Integer> activeTaskCountsByStatus(UUID projectId) {
        Map<UUID, Integer> counts = new HashMap<>();
        jdbc.sql(ACTIVE_TASK_COUNTS_BY_STATUS_SQL)
                .param("projectId", projectId)
                .query((ResultSet rs) -> {
                    counts.put(JdbcValues.getUuid(rs, "status_id"), rs.getInt("task_count"));
                });
        return counts;
    }

    // ── 알림(notification)이 쓰는 조회 (P6-T03) ────────────────────────────────────────────

    @Override
    public Map<UUID, TaskReferenceRow> references(Collection<UUID> taskIds) {
        Map<UUID, TaskReferenceRow> references = new HashMap<>();
        if (taskIds.isEmpty()) {
            return references;
        }
        jdbc.sql("""
                SELECT t.id, t.title, t.status_category, t.archived_at, t.project_id, p.name AS project_name,
                       p.workspace_id
                  FROM tasks t
                  JOIN projects p ON p.id = t.project_id
                 WHERE t.id IN (:ids)
                """)
                .param("ids", List.copyOf(taskIds))
                .query((ResultSet rs) -> {
                    UUID id = JdbcValues.getUuid(rs, "id");
                    references.put(id, new TaskReferenceRow(id, rs.getString("title"),
                            StatusCategory.valueOf(rs.getString("status_category")),
                            JdbcValues.getInstant(rs, "archived_at"), JdbcValues.getUuid(rs, "project_id"),
                            rs.getString("project_name"), JdbcValues.getUuid(rs, "workspace_id")));
                });
        return references;
    }

    @Override
    public Optional<TaskAudienceRow> audience(UUID projectId, UUID taskId) {
        List<Optional<UUID>> task = jdbc.sql("SELECT assignee_id FROM tasks WHERE project_id = :projectId AND id = :id")
                .param("projectId", projectId)
                .param("id", taskId)
                .query((rs, rowNum) -> Optional.ofNullable(JdbcValues.getUuid(rs, "assignee_id")))
                .list();
        if (task.isEmpty()) {
            return Optional.empty();
        }
        List<UUID> participants = jdbc.sql("""
                SELECT user_id FROM task_participants
                 WHERE project_id = :projectId AND task_id = :taskId
                 ORDER BY user_id
                """)
                .param("projectId", projectId)
                .param("taskId", taskId)
                .query((rs, rowNum) -> JdbcValues.getUuid(rs, "user_id"))
                .list();
        return Optional.of(new TaskAudienceRow(task.getFirst().orElse(null), participants));
    }

    /**
     * 마감 후보 키셋의 이어 읽기 조건 — 자리 {@code (afterDue, afterId)} 보다 뒤({@code (due_date, id)} 순). 같은 마감일의 동점은 {@code id}
     * 로 가른다. 후보 인덱스의 범위가 자리에서 시작한다(보조 인덱스 끝의 기본 키까지 범위에 쓴다 — 자리 앞의 같은 날짜 행을 읽고 버리지
     * 않는다).
     */
    static final String DUE_KEYSET_CONTINUATION =
            "(t.due_date > :afterDue OR (t.due_date = :afterDue AND t.id > :afterId))";

    /**
     * 한 끝나지 않은 카테고리의 창을 {@code (due_date, id)} 키셋으로(P8-T08 ②, D-087) — 계획 전체를 고정한다(D-069·D-071 "통계에 기대지
     * 않는다"):
     * <ul>
     *   <li>{@code tasks} 는 후보 인덱스 {@code ix_tasks__archived_at_status_category_due_date}(ADR-012 §3.6 의 "범위 조회") — 앞 두 열이
     *       등호라 그 범위 안의 순서가 {@code (due_date, id)} 순(보조 인덱스 끝의 기본 키)이고 {@link #DUE_KEYSET_CONTINUATION} 은 그 범위의
     *       시작이다. 그래서 {@code ORDER BY t.due_date, t.id LIMIT} 이 정렬 없이 {@code limit} 건에서 멈춘다(P6-S-02: 예전 문장은 창 전체를
     *       범위로 읽어 청크마다 {@code id} 로 다시 정렬했다). 쌍(카테고리, 마감일)마다 읽던 D-087 의 고정 26문장이 카테고리 2 로 준다.</li>
     *   <li>조인은 {@code tasks} 다음 차례로({@code STRAIGHT_JOIN}) 기본 키 한 행씩({@code FORCE INDEX (PRIMARY)} — eq_ref) — 사용자·프로젝트
     *       표가 작으면 옵티마이저가 그 표를 통째로 읽는 블록 조인(BNL)을 골라 행 순서가 깨지고 범위 전체를 임시 표에 넣어 정렬했다(실측: 한
     *       쌍 40,000 건에서 청크마다 남은 쌍 전부 39,500 행 · 41 ms → 고정하면 500 행 · 0.4 ms).</li>
     * </ul>
     */
    @Override
    public List<DueCandidateRow> dueCandidates(StatusCategory category, LocalDate dueFrom, LocalDate dueTo,
            LocalDate afterDueDate, UUID afterTaskId, int limit) {
        if ((afterDueDate == null) != (afterTaskId == null)) {
            throw new IllegalArgumentException("자리는 마감일과 id 를 함께 준다: " + afterDueDate + " " + afterTaskId);
        }
        return jdbc.sql(dueCandidatesSql(afterTaskId != null))
                .param("category", category.name())
                .param("dueFrom", dueFrom)
                .param("dueTo", dueTo)
                .param("afterDue", afterDueDate)
                .param("afterId", afterTaskId)
                .param("limit", limit)
                .query((rs, rowNum) -> new DueCandidateRow(JdbcValues.getUuid(rs, "id"),
                        JdbcValues.getUuid(rs, "project_id"), JdbcValues.getUuid(rs, "assignee_id"),
                        JdbcValues.getLocalDate(rs, "due_date"), StatusCategory.valueOf(rs.getString("status_category")),
                        rs.getString("time_zone")))
                .list();
    }

    /** {@link #dueCandidates} 의 문장 — {@code continuing} 이면 {@link #DUE_KEYSET_CONTINUATION} 을 붙인다(계획 테스트가 같은 글자를 본다). */
    static String dueCandidatesSql(boolean continuing) {
        return """
                SELECT t.id, t.project_id, t.assignee_id, t.due_date, t.status_category, u.time_zone
                  FROM tasks t FORCE INDEX (ix_tasks__archived_at_status_category_due_date)
                  STRAIGHT_JOIN projects p FORCE INDEX (PRIMARY) ON p.id = t.project_id
                  STRAIGHT_JOIN users u FORCE INDEX (PRIMARY) ON u.id = t.assignee_id
                 WHERE t.archived_at IS NULL
                   AND t.status_category = :category
                   AND t.due_date BETWEEN :dueFrom AND :dueTo
                   AND t.assignee_id IS NOT NULL
                   AND p.archived_at IS NULL
                """ + (continuing ? "   AND " + DUE_KEYSET_CONTINUATION + "\n" : "") + """
                 ORDER BY t.due_date, t.id
                 LIMIT :limit
                """;
    }

    // ── 대시보드(dashboard)가 쓰는 조회 (P7-T01, D-081) ─────────────────────────────────────────
    // 범위는 호출자가 정한 프로젝트 ID 묶음(접근 가능·보관되지 않은 프로젝트 — R2: 역할 규칙을 여기서 다시 쓰지 않는다)이고, 세는 행·목록
    // 행은 그 안의 보관되지 않은 Task 다(D-018). 집계는 COUNT_COLUMNS, 목록의 마감 필터는 OVERDUE_CONDITION·DUE_SOON_CONDITION — 같은
    // 판정식 조각이다(위 "판정식" 절).

    /**
     * 담당자별 — {@link #COUNT_COLUMNS} 를 {@code t.assignee_id} 로 묶는다(담당자 없음 = {@code null} 키, 계약 overview). 범위가
     * {@link #countsByProject} 와 같아 같은 인덱스로 고정한다(DEF-20261107-01 — overview 도 고정 전에는 {@code tasks} 전체 훑기였다).
     */
    @Override
    public Map<UUID, TaskCountsRow> countsByAssignee(Collection<UUID> projectIds, LocalDate today,
            LocalDate dueSoonUntil) {
        if (projectIds.isEmpty()) {
            return new HashMap<>();
        }
        return counts("t.assignee_id", PROJECT_SCOPE_INDEX, "t.project_id IN (:ids)",
                Map.of("ids", List.copyOf(projectIds)), today, dueSoonUntil);
    }

    /**
     * (상태, 담당자) 별 집계 문장 — {@link #PROJECT_COUNT_INDEX} 로 고정한다(P8-FIX-B13 — DEF-20261120-01: 고정 전 Queen 재측정에서
     * {@code tasks} 전체 훑기 20,000행 + 임시 표·정렬, 근거와 후보 비교는 그 상수). 묶음 {@code (status_id, assignee_id)} 순서를 주는 기존
     * 인덱스는 없어 어느 후보로도 임시 표로 묶는다(대표 규모 후보 다섯 모두 — 새 인덱스는 만들지 않는다, D-099).
     */
    static final String STATUS_ASSIGNEE_COUNTS_SQL = "SELECT t.status_id, t.assignee_id, au.display_name AS assignee_name, "
            + COUNT_COLUMNS + "\n  FROM tasks t " + PROJECT_COUNT_INDEX + """

              LEFT JOIN users au ON au.id = t.assignee_id
             WHERE t.project_id = :projectId AND t.archived_at IS NULL
             GROUP BY t.status_id, t.assignee_id, au.display_name
             ORDER BY t.assignee_id IS NULL, au.display_name, t.assignee_id, t.status_id
            """;

    /**
     * (상태, 담당자) 별 — 같은 판정식, 행 순서는 담당자 표시 이름(DB 콜레이션 uca1400_ai_ci — 구성원·참여자 목록의 {@code ORDER BY
     * u.display_name, u.id} 와 같은 정렬) → 담당자 {@code id}, 담당자 없음은 마지막 → 상태 {@code id}. 표시 이름은 하위 모듈 테이블
     * {@code users} 를 읽기 전용으로 조인한다(R1). 문장은 {@link #STATUS_ASSIGNEE_COUNTS_SQL}.
     */
    @Override
    public List<StatusAssigneeCountsRow> countsByStatusAndAssignee(UUID projectId, LocalDate today,
            LocalDate dueSoonUntil) {
        return jdbc.sql(STATUS_ASSIGNEE_COUNTS_SQL)
                .param("projectId", projectId)
                .param("today", today)
                .param("dueSoonUntil", dueSoonUntil)
                .query((rs, rowNum) -> new StatusAssigneeCountsRow(JdbcValues.getUuid(rs, "status_id"),
                        JdbcValues.getUuid(rs, "assignee_id"), rs.getString("assignee_name"), countsRow(rs)))
                .list();
    }

    /**
     * 대시보드 페이지 — 조건은 프로젝트 묶음 범위 + 보관되지 않음 + 담당자·카테고리·마감 범위·마감 판정({@link #OVERDUE_CONDITION}·
     * {@link #DUE_SOON_CONDITION}), 정렬은 리스트와 같은 {@link #orderBy}. 표시 재료는 리스트와 같은 한 문장({@link #SUMMARY_JOINS}).
     * 조건 문자열은 이 클래스의 상수뿐이고 값은 모두 바인딩한다.
     *
     * <p><b>지연 목록</b>({@link DueState#OVERDUE} — {@code listOverdueTasks})은 개수·항목 두 문장 모두 {@link #PROJECT_SCOPE_INDEX} 로 고정한다
     * (D-087 — DEF-20261107-01 과 같은 원칙, D-069·D-071): 고정하지 않으면 개수 문장이 마감 후보 인덱스
     * {@code (archived_at, status_category, due_date)} 의 "끝나지 않음 · 오늘 전" 범위, 곧 <b>모든 테넌트의 열린 지연 Task</b>(대표 규모
     * 996행)를 읽고 접근 범위로 거른다 — 비용이 보는 사람의 범위가 아니라 서비스 전체의 지연 수에 비례한다. 고정하면 읽는 행 = 범위 안 프로젝트의
     * 보관되지 않은 마감 지난 Task("내 담당만"·프로젝트로 좁힘도 같은 인덱스). 내 업무({@code DUE_SOON}·마감 판정 없음)는 고정하지 않는다 —
     * 담당자 = 나 라서 담당자 인덱스와 프로젝트 인덱스 중 무엇이 나은지가 필터 조합(프로젝트로 좁힘·범주·임박)에 달렸다.
     *
     * <p>P8-FIX-B13 (DEF-20261120-01 과 함께 본 것 — 대표 규모 EXPLAIN ANALYZE, {@code RepresentativeScalePerformanceTest} Order 7): 내 업무
     * <b>개수</b>는 세 전체 실행 모두 담당자 인덱스 범위(기본 513행)였고 프로젝트 고정은 4,390행이라 고정하지 않는다. 내 업무 <b>항목</b>은
     * 실행마다 프로젝트 범위 인덱스 둘({@code …archived_at_due_date} ↔ {@code …archived_at_status_id_position})을 오갔지만 둘 다 범위가
     * {@code (project_id, archived_at)} 로 같아 읽는 행(프로젝트마다 365.83)·시간(3.6 ~ 4.3 ms)이 같다 — 전체 훑기가 아니고 고정해도
     * 나아지지 않아 고정하지 않는다. 담당자 인덱스 고정은 대표 규모 M 에서 더 빨랐지만(0.69 · 1.18 ms) 위 D-087 의 이유(필터 조합)를
     * 다시 여는 일이라 이 수정에 넣지 않았다(Queen 에게 남긴 발견).
     */
    @Override
    public PageResult<TaskSummaryRow> dashboardPage(DashboardTaskScope scope, int page, int size, List<TaskSort> sort) {
        if (scope.projectIds().isEmpty()) {
            return new PageResult<>(List.of(), page, size, 0);
        }
        StringBuilder where = new StringBuilder(" WHERE t.project_id IN (:projectIds) AND t.archived_at IS NULL");
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("projectIds", List.copyOf(scope.projectIds()));
        if (!scope.assigneeIds().isEmpty()) {
            where.append(" AND t.assignee_id IN (:assigneeIds)");
            params.put("assigneeIds", List.copyOf(scope.assigneeIds()));
        }
        if (!scope.statusCategories().isEmpty()) {
            where.append(" AND t.status_category IN (:statusCategories)");
            params.put("statusCategories", scope.statusCategories().stream().map(StatusCategory::name).sorted()
                    .toList());
        }
        if (scope.dueBefore() != null) {
            where.append(" AND t.due_date <= :dueBefore");
            params.put("dueBefore", scope.dueBefore());
        }
        if (scope.dueAfter() != null) {
            where.append(" AND t.due_date >= :dueAfter");
            params.put("dueAfter", scope.dueAfter());
        }
        String tasksIndex = "";
        if (scope.dueState() == DueState.OVERDUE) {
            where.append(" AND ").append(OVERDUE_CONDITION);
            params.put("today", scope.today());
            tasksIndex = " " + PROJECT_SCOPE_INDEX;
        } else if (scope.dueState() == DueState.DUE_SOON) {
            where.append(" AND ").append(DUE_SOON_CONDITION);
            params.put("today", scope.today());
            params.put("dueSoonUntil", scope.dueSoonUntil());
        }
        long total = jdbc.sql("SELECT COUNT(*) FROM tasks t" + tasksIndex + where)
                .params(params)
                .query(Long.class)
                .single();
        List<TaskSummaryRow> items = jdbc.sql("SELECT " + SUMMARY_COLUMNS + "  FROM tasks t" + tasksIndex + "\n"
                        + SUMMARY_JOINS + where + orderBy(sort) + " LIMIT :limit OFFSET :offset")
                .params(params)
                .param("limit", size)
                .param("offset", PageResult.offset(page, size))
                .query((rs, rowNum) -> mapSummary(rs))
                .list();
        return new PageResult<>(items, page, size, total);
    }

    /**
     * 프로젝트를 가로지르는 하위 Task 수 — 그 부모의 보관되지 않은 자식을 세는 판정, {@link #activeChildren} 과 같은
     * {@code FORCE INDEX}(통계에 기대지 않는다 — D-069·D-071). 범위는 {@code (project_id = ? AND parent_task_id IN (…))} 를 프로젝트마다
     * {@code OR} 로 잇는다 — 인덱스 {@code (project_id, parent_task_id, wbs_position)} 의 (프로젝트, 부모) 점 범위들이 된다(부모 ID 수만큼,
     * 프로젝트 × 부모의 곱이 아니다). 자리 이름은 이 메서드가 만든 번호뿐이다(값은 바인딩).
     */
    @Override
    public Map<UUID, Integer> activeSubtaskCountsAcrossProjects(
            Map<UUID, ? extends Collection<UUID>> parentTaskIdsByProject) {
        Map<UUID, Integer> counts = new HashMap<>();
        StringJoiner ranges = new StringJoiner(" OR ", "(", ")");
        Map<String, Object> params = new LinkedHashMap<>();
        int index = 0;
        for (Map.Entry<UUID, ? extends Collection<UUID>> project : parentTaskIdsByProject.entrySet()) {
            if (project.getValue().isEmpty()) {
                continue;
            }
            ranges.add("(project_id = :project" + index + " AND parent_task_id IN (:parents" + index + "))");
            params.put("project" + index, project.getKey());
            params.put("parents" + index, List.copyOf(project.getValue()));
            index++;
        }
        if (index == 0) {
            return counts;
        }
        jdbc.sql("""
                SELECT parent_task_id, COUNT(*) AS subtask_count
                  FROM tasks FORCE INDEX (ix_tasks__project_id_parent_task_id_wbs_position)
                 WHERE\s""" + ranges + """

                   AND archived_at IS NULL
                 GROUP BY parent_task_id
                """)
                .params(params)
                .query((ResultSet rs) -> {
                    counts.put(JdbcValues.getUuid(rs, "parent_task_id"), rs.getInt("subtask_count"));
                });
        return counts;
    }

    /** {@link #COUNT_COLUMNS} 의 한 행 → 카테고리별·지연·임박 수({@link #counts} 와 같은 열). */
    private static TaskCountsRow countsRow(ResultSet rs) throws SQLException {
        return new TaskCountsRow(rs.getInt("not_started"), rs.getInt("in_progress"), rs.getInt("done"),
                rs.getInt("cancelled"), rs.getInt("overdue"), rs.getInt("due_soon"));
    }

    /** 리스트 정렬 — {@code " ORDER BY "} + {@link #sortKeys}. */
    static String orderBy(List<TaskSort> sort) {
        return " ORDER BY " + sortKeys(sort);
    }

    /**
     * 정렬 키 — 허용 목록(계약 {@code TaskSort}·{@code BoardSort})의 열만. {@code priority} 는 랭크 식(NONE < … < URGENT — 코드의
     * 알파벳 순과 다르다), {@code status} 는 상태의 {@code position}, 날짜의 null 은 방향과 관계없이 마지막. 마지막 키는 {@code t.id}
     * (마지막 정렬 키의 방향 — D-048 A-22).
     */
    static String sortKeys(List<TaskSort> sort) {
        StringJoiner order = new StringJoiner(", ");
        SortDirection last = SortDirection.ASC;
        for (TaskSort key : sort) {
            String direction = key.direction() == SortDirection.DESC ? " DESC" : " ASC";
            switch (key.field()) {
                case TITLE -> order.add("t.title" + direction);
                case PRIORITY -> order.add(priorityRank() + direction);
                case STATUS -> order.add("s.position" + direction);
                case START_DATE -> order.add("t.start_date IS NULL").add("t.start_date" + direction);
                case DUE_DATE -> order.add("t.due_date IS NULL").add("t.due_date" + direction);
                case CREATED_AT -> order.add("t.created_at" + direction);
                case UPDATED_AT -> order.add("t.updated_at" + direction);
                default -> throw new IllegalArgumentException("정렬 필드: " + key.field());
            }
            last = key.direction();
        }
        order.add("t.id" + (last == SortDirection.DESC ? " DESC" : " ASC"));
        return order.toString();
    }

    /** 계약 {@code Priority} 의 나열 순서 랭크(D-016). */
    private static String priorityRank() {
        StringBuilder rank = new StringBuilder("CASE t.priority");
        for (Priority priority : Priority.values()) {
            rank.append(" WHEN '").append(priority.name()).append("' THEN ").append(priority.rank());
        }
        return rank.append(" END").toString();
    }

    private static TaskSummaryRow mapSummary(ResultSet rs) throws SQLException {
        String parentCategory = rs.getString("parent_status_category");
        return new TaskSummaryRow(JdbcValues.getUuid(rs, "id"), JdbcValues.getUuid(rs, "project_id"),
                rs.getString("project_name"), JdbcValues.getUuid(rs, "workspace_id"),
                JdbcValues.getUuid(rs, "parent_task_id"), rs.getString("parent_title"),
                parentCategory == null ? null : StatusCategory.valueOf(parentCategory),
                JdbcValues.getInstant(rs, "parent_archived_at"), JdbcValues.getUuid(rs, "status_id"),
                StatusCategory.valueOf(rs.getString("status_category")), rs.getString("status_name_ko"),
                rs.getString("status_name_en"), rs.getString("status_color"), rs.getString("title"),
                JdbcValues.getUuid(rs, "assignee_id"), rs.getString("assignee_name"),
                Priority.valueOf(rs.getString("priority")), JdbcValues.getLocalDate(rs, "start_date"),
                JdbcValues.getLocalDate(rs, "due_date"), JdbcValues.getInstant(rs, "completed_at"),
                JdbcValues.getInstant(rs, "archived_at"), rs.getLong("version"),
                JdbcValues.getInstant(rs, "created_at"), JdbcValues.getInstant(rs, "updated_at"));
    }
}
