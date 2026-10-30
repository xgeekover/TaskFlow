package com.taskflow.task.infrastructure.persistence;

import com.taskflow.project.application.spi.ProjectTaskCounts;
import com.taskflow.shared.application.PageResult;
import com.taskflow.shared.domain.SortDirection;
import com.taskflow.shared.infrastructure.persistence.JdbcValues;
import com.taskflow.task.application.TaskViews.TaskPageQuery;
import com.taskflow.task.application.TaskViews.TaskSort;
import com.taskflow.task.application.port.TaskQueryRepository;
import com.taskflow.task.domain.Priority;
import com.taskflow.workflow.domain.StatusCategory;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.StringJoiner;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Task 표현·집계 JDBC 어댑터 — 표시에 필요한 프로젝트 이름·상태 이름·사용자 이름을 한 SQL 로 함께 읽는다(N+1 없음). 하위 모듈
 * 테이블({@code projects}·{@code workflow_statuses}·{@code users})은 읽기 전용 조인만 한다(overview §3.4 R1).
 *
 * <h2>목록 (계약 {@code listTasks}, 스키마 명세 §3 Q2·Q3·Q3b·Q12)</h2>
 * 접근 판정은 서비스가 먼저 했고(프로젝트 범위), 여기서는 {@code t.project_id = ?} 로 그 프로젝트만 본다. 필터는 모두 SQL 의 WHERE
 * — 값은 바인딩하고 정렬 열은 허용 목록의 열만 문자열로 들어간다(사용자 입력 없음). 기본 정렬 {@code createdAt,desc → id desc} 는
 * {@code ix_tasks__project_id_archived_at_created_at} 이 받친다(D-051). {@code q} 는 제목 콜레이션(uca1400_ai_ci — 대소문자·악센트
 * 무시) LIKE 이고 {@code \ % _} 를 이스케이프한다(스키마 명세 §5).
 */
@Repository
public class JdbcTaskQueryRepository implements TaskQueryRepository {

    private static final String SUMMARY_COLUMNS = """
            t.id, t.project_id, p.name AS project_name, p.workspace_id, t.parent_task_id, pt.title AS parent_title,
            pt.status_category AS parent_status_category, pt.archived_at AS parent_archived_at, t.status_id,
            t.status_category, s.name_ko AS status_name_ko, s.name_en AS status_name_en, s.color AS status_color,
            t.title, t.assignee_id, au.display_name AS assignee_name, t.priority, t.start_date, t.due_date,
            t.completed_at,
            (SELECT COUNT(*) FROM tasks c
              WHERE c.project_id = t.project_id AND c.parent_task_id = t.id AND c.parent_depth = 0
                AND c.archived_at IS NULL) AS subtask_count,
            t.archived_at, t.version, t.created_at, t.updated_at""";

    private static final String SUMMARY_FROM = """
              FROM tasks t
              JOIN projects p ON p.id = t.project_id
              JOIN workflow_statuses s ON s.project_id = t.project_id AND s.id = t.status_id
              LEFT JOIN tasks pt ON pt.project_id = t.project_id AND pt.id = t.parent_task_id
              LEFT JOIN users au ON au.id = t.assignee_id
            """;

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
                 WHERE t.project_id = :projectId AND t.parent_task_id = :parentId AND t.parent_depth = 0
                 ORDER BY t.created_at, t.id
                """)
                .param("projectId", projectId)
                .param("parentId", parentTaskId)
                .query((rs, rowNum) -> mapSummary(rs))
                .list();
    }

    /**
     * 페이지: 프로젝트·보관 범위 + 필터(상태·카테고리·담당자/미배정·우선순위·마감 범위·제목) → 정렬 → 마지막 키 {@code t.id}(방향은
     * 마지막 정렬 키 — D-048 A-22). 마일스톤 필터는 마일스톤 연결이 생기기 전(Phase 5)이라 일치하는 Task 가 없다 — 쿼리 없이 빈 페이지.
     */
    @Override
    public PageResult<TaskSummaryRow> page(TaskPageQuery query) {
        if (query.milestoneId() != null) {
            return new PageResult<>(List.of(), query.page(), query.size(), 0);
        }
        StringBuilder where = new StringBuilder(" WHERE t.project_id = :projectId")
                .append(query.archived() ? " AND t.archived_at IS NOT NULL" : " AND t.archived_at IS NULL");
        if (!query.statusIds().isEmpty()) {
            where.append(" AND t.status_id IN (:statusIds)");
        }
        if (!query.statusCategories().isEmpty()) {
            where.append(" AND t.status_category IN (:statusCategories)");
        }
        if (!query.assigneeIds().isEmpty() && query.unassigned()) {
            where.append(" AND (t.assignee_id IN (:assigneeIds) OR t.assignee_id IS NULL)");
        } else if (!query.assigneeIds().isEmpty()) {
            where.append(" AND t.assignee_id IN (:assigneeIds)");
        } else if (query.unassigned()) {
            where.append(" AND t.assignee_id IS NULL");
        }
        if (!query.priorities().isEmpty()) {
            where.append(" AND t.priority IN (:priorities)");
        }
        if (query.dueBefore() != null) {
            where.append(" AND t.due_date <= :dueBefore");
        }
        if (query.dueAfter() != null) {
            where.append(" AND t.due_date >= :dueAfter");
        }
        String pattern = null;
        if (query.search() != null) {
            where.append(" AND t.title LIKE :pattern");
            pattern = "%" + escapeLike(query.search()) + "%";
        }
        long total = bind(jdbc.sql("SELECT COUNT(*) FROM tasks t" + where), query, pattern)
                .query(Long.class)
                .single();
        List<TaskSummaryRow> items = bind(jdbc.sql("SELECT " + SUMMARY_COLUMNS + SUMMARY_FROM + where
                        + orderBy(query.sort()) + " LIMIT :limit OFFSET :offset"), query, pattern)
                .param("limit", query.size())
                .param("offset", PageResult.offset(query.page(), query.size()))
                .query((rs, rowNum) -> mapSummary(rs))
                .list();
        return new PageResult<>(items, query.page(), query.size(), total);
    }

    @Override
    public Map<UUID, ProjectTaskCounts> countsByProject(Collection<UUID> projectIds, LocalDate today,
            LocalDate dueSoonUntil) {
        Map<UUID, ProjectTaskCounts> counts = new HashMap<>();
        if (projectIds.isEmpty()) {
            return counts;
        }
        jdbc.sql("""
                SELECT project_id,
                       SUM(status_category = 'NOT_STARTED') AS not_started,
                       SUM(status_category = 'IN_PROGRESS') AS in_progress,
                       SUM(status_category = 'DONE') AS done,
                       SUM(status_category = 'CANCELLED') AS cancelled,
                       SUM(status_category IN ('NOT_STARTED', 'IN_PROGRESS') AND due_date < :today) AS overdue,
                       SUM(status_category IN ('NOT_STARTED', 'IN_PROGRESS')
                           AND due_date BETWEEN :today AND :dueSoonUntil) AS due_soon
                  FROM tasks
                 WHERE project_id IN (:projectIds) AND archived_at IS NULL
                 GROUP BY project_id
                """)
                .param("projectIds", List.copyOf(projectIds))
                .param("today", today)
                .param("dueSoonUntil", dueSoonUntil)
                .query((ResultSet rs) -> {
                    counts.put(JdbcValues.getUuid(rs, "project_id"), new ProjectTaskCounts(rs.getInt("not_started"),
                            rs.getInt("in_progress"), rs.getInt("done"), rs.getInt("cancelled"), rs.getInt("overdue"),
                            rs.getInt("due_soon")));
                });
        return counts;
    }

    @Override
    public Map<UUID, Integer> activeTaskCountsByStatus(UUID projectId) {
        Map<UUID, Integer> counts = new HashMap<>();
        jdbc.sql("""
                SELECT status_id, COUNT(*) AS task_count FROM tasks
                 WHERE project_id = :projectId AND archived_at IS NULL
                 GROUP BY status_id
                """)
                .param("projectId", projectId)
                .query((ResultSet rs) -> {
                    counts.put(JdbcValues.getUuid(rs, "status_id"), rs.getInt("task_count"));
                });
        return counts;
    }

    private static JdbcClient.StatementSpec bind(JdbcClient.StatementSpec statement, TaskPageQuery query,
            String pattern) {
        statement = statement.param("projectId", query.projectId());
        if (!query.statusIds().isEmpty()) {
            statement = statement.param("statusIds", List.copyOf(query.statusIds()));
        }
        if (!query.statusCategories().isEmpty()) {
            statement = statement.param("statusCategories",
                    query.statusCategories().stream().map(StatusCategory::name).toList());
        }
        if (!query.assigneeIds().isEmpty()) {
            statement = statement.param("assigneeIds", List.copyOf(query.assigneeIds()));
        }
        if (!query.priorities().isEmpty()) {
            statement = statement.param("priorities", query.priorities().stream().map(Priority::name).toList());
        }
        if (query.dueBefore() != null) {
            statement = statement.param("dueBefore", query.dueBefore());
        }
        if (query.dueAfter() != null) {
            statement = statement.param("dueAfter", query.dueAfter());
        }
        if (pattern != null) {
            statement = statement.param("pattern", pattern);
        }
        return statement;
    }

    /**
     * 정렬 — 허용 목록(계약 {@code TaskSort})의 열만. {@code priority} 는 랭크 식(NONE < … < URGENT — 코드의 알파벳 순과 다르다),
     * {@code status} 는 상태의 {@code position}, 날짜의 null 은 방향과 관계없이 마지막. 마지막 키는 {@code t.id}(마지막 정렬 키의
     * 방향).
     */
    static String orderBy(List<TaskSort> sort) {
        StringJoiner order = new StringJoiner(", ", " ORDER BY ", "");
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

    /** LIKE 의 특수 문자({@code \ % _})를 기본 이스케이프 문자({@code \})로 감싼다. */
    static String escapeLike(String text) {
        return text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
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
                rs.getInt("subtask_count"), JdbcValues.getInstant(rs, "archived_at"), rs.getLong("version"),
                JdbcValues.getInstant(rs, "created_at"), JdbcValues.getInstant(rs, "updated_at"));
    }
}
