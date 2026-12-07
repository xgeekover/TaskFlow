package com.taskflow.task.infrastructure.persistence;

import com.taskflow.task.application.TaskViews.TaskFilter;
import com.taskflow.task.application.port.TaskQueryRepository.TaskScope;
import com.taskflow.task.domain.Priority;
import com.taskflow.workflow.domain.StatusCategory;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Task 조건 SQL(WHERE) — 리스트·보드·타임라인·트리가 <b>함께 쓰는 하나의 조건 빌더</b>(뷰 간 일관성: 같은 필터면 같은 SQL 이라 같은 Task
 * 집합 — Phase 5 게이트, {@code TaskViewConsistencyIntegrationTest}). 별칭 {@code t} 는 {@code tasks}.
 *
 * <ul>
 *   <li>범위: {@code t.project_id = ?} + 보관 범위(false = 보관되지 않은 것만, true = 보관된 것만 — D-018). 접근 판정은 서비스가 먼저
 *       했다.</li>
 *   <li>마일스톤 필터: 조회 SPI 가 준 Task ID 집합({@link TaskScope#onlyTaskIds()})으로 {@code t.id IN (…)} — 비면 {@code FALSE}(결과
 *       없음). task 의 SQL 은 마일스톤 테이블을 읽지 않는다(D-064, overview §3.4 R1).</li>
 *   <li>{@code rootTaskId}(D-131): 골격에서 구한 하위 트리 ID 집합({@link TaskScope#subtreeTaskIds()})으로 {@code t.id IN (…)} — 비면
 *       {@code FALSE}. {@code leafOnly}: 보관되지 않은 자식이 없는 행만 — 부모 인덱스 고정 {@code LIMIT 1} 스칼라 하위 쿼리({@link #LEAF_ONLY} —
 *       뜻은 {@code NOT EXISTS}, 상관 하위 쿼리는 계획이 뒤집힌 적이 있다, D-069 P5-S-05).</li>
 *   <li>필터끼리는 AND, 같은 필터의 여러 값은 {@code IN}(OR). {@code unassigned} 는 담당자 필터와 같은 차원의 OR(FR-082). 마감 범위는
 *       경계 포함이고 마감일 없는 Task 를 뺀다. {@code q} 는 제목 콜레이션(uca1400_ai_ci — 대소문자·악센트 무시) LIKE 이고
 *       {@code \ % _} 를 이스케이프한다(스키마 명세 §5).</li>
 * </ul>
 * 값은 모두 바인딩한다(SQL 문자열에 사용자 입력이 들어가지 않는다).
 */
final class TaskFilterSql {

    /**
     * {@code leafOnly=true} 조건 — 보관되지 않은 자식이 없다(뜻은 {@code NOT EXISTS}). 자식 읽기는 부모 인덱스
     * {@code (project_id, parent_task_id, wbs_position)} 로 고정한다(D-069 P5-S-05·D-130 고정 규칙 — 행마다 그 Task 의 자식 범위 하나를 보고
     * 첫 행에서 멈춘다). <b>{@code NOT EXISTS} 로 쓰지 않는다</b>: MariaDB 는 상관 {@code NOT EXISTS} 를 {@code NOT IN} 으로 바꾸고
     * (exists_to_in) 그 하위 쿼리를 구체화(MATERIALIZED)해 {@code FORCE INDEX} 를 버리고 {@code tasks} 전체(모든 테넌트)를 읽었다 —
     * perfTest 계획 가드가 잡았다(WBS-08, 5단계 2,000 프로젝트 · rows 35,098). {@code LIMIT 1} 스칼라 하위 쿼리는 그렇게 바뀌지 않고
     * 종속 하위 쿼리로 돌아 고정한 인덱스를 지킨다({@link JdbcTaskQueryRepository#siblingRankSubquery} 와 같은 모양).
     */
    static final String LEAF_ONLY = " AND (SELECT 1 FROM tasks c FORCE INDEX"
            + " (ix_tasks__project_id_parent_task_id_wbs_position) WHERE c.project_id = t.project_id"
            + " AND c.parent_task_id = t.id AND c.archived_at IS NULL LIMIT 1) IS NULL";

    private final StringBuilder where = new StringBuilder();
    private final Map<String, Object> params = new LinkedHashMap<>();
    /** 보관되지 않은 범위({@code archived=false})의 범위 조건이 끝나는 자리 — 보관된 범위면 -1. {@link #activeScopeOnly} 가 쓴다. */
    private int activeScopeEnd = -1;

    private TaskFilterSql() {
    }

    static TaskFilterSql of(TaskScope scope) {
        TaskFilterSql sql = new TaskFilterSql();
        TaskFilter filter = scope.filter();
        sql.where.append(" WHERE t.project_id = :projectId")
                .append(filter.archived() ? " AND t.archived_at IS NOT NULL" : " AND t.archived_at IS NULL");
        sql.params.put("projectId", scope.projectId());
        if (!filter.archived()) {
            sql.activeScopeEnd = sql.where.length();
        }
        if (scope.onlyTaskIds() != null) {
            if (scope.onlyTaskIds().isEmpty()) {
                sql.where.append(" AND FALSE");
            } else {
                sql.where.append(" AND t.id IN (:onlyTaskIds)");
                sql.params.put("onlyTaskIds", List.copyOf(scope.onlyTaskIds()));
            }
        }
        if (scope.subtreeTaskIds() != null) {
            if (scope.subtreeTaskIds().isEmpty()) {
                sql.where.append(" AND FALSE");
            } else {
                sql.where.append(" AND t.id IN (:subtreeTaskIds)");
                sql.params.put("subtreeTaskIds", List.copyOf(scope.subtreeTaskIds()));
            }
        }
        if (filter.leafOnly()) {
            sql.where.append(LEAF_ONLY);
        }
        if (!filter.statusIds().isEmpty()) {
            sql.where.append(" AND t.status_id IN (:statusIds)");
            sql.params.put("statusIds", List.copyOf(filter.statusIds()));
        }
        if (!filter.statusCategories().isEmpty()) {
            sql.where.append(" AND t.status_category IN (:statusCategories)");
            sql.params.put("statusCategories", filter.statusCategories().stream().map(StatusCategory::name).toList());
        }
        if (!filter.assigneeIds().isEmpty() && filter.unassigned()) {
            sql.where.append(" AND (t.assignee_id IN (:assigneeIds) OR t.assignee_id IS NULL)");
        } else if (!filter.assigneeIds().isEmpty()) {
            sql.where.append(" AND t.assignee_id IN (:assigneeIds)");
        } else if (filter.unassigned()) {
            sql.where.append(" AND t.assignee_id IS NULL");
        }
        if (!filter.assigneeIds().isEmpty()) {
            sql.params.put("assigneeIds", List.copyOf(filter.assigneeIds()));
        }
        if (!filter.priorities().isEmpty()) {
            sql.where.append(" AND t.priority IN (:priorities)");
            sql.params.put("priorities", filter.priorities().stream().map(Priority::name).toList());
        }
        if (filter.dueBefore() != null) {
            sql.where.append(" AND t.due_date <= :dueBefore");
            sql.params.put("dueBefore", filter.dueBefore());
        }
        if (filter.dueAfter() != null) {
            sql.where.append(" AND t.due_date >= :dueAfter");
            sql.params.put("dueAfter", filter.dueAfter());
        }
        if (filter.search() != null) {
            sql.where.append(" AND t.title LIKE :pattern");
            sql.params.put("pattern", "%" + escapeLike(filter.search()) + "%");
        }
        return sql;
    }

    /**
     * 보드의 열 범위 — 열(활성 상태)에 속한 Task 만. 보관되지 않은 Task 의 상태는 늘 활성 상태라(D-048 A-07 — 상태 보관이 옮긴다) 같은
     * 데이터에서는 리스트와 같은 집합이다. 열 목록과 카드를 서로 다른 문장으로 읽는 사이 상태가 바뀌어도 열 밖 카드가 섞이지 않게 둔다.
     */
    TaskFilterSql withinStatuses(Collection<?> statusIds) {
        where.append(" AND t.status_id IN (:viewStatusIds)");
        params.put("viewStatusIds", List.copyOf(statusIds));
        return this;
    }

    /**
     * 조건이 범위뿐인가 — 그 프로젝트의 <b>보관되지 않은</b> Task 전부이고 마일스톤·상태·범주·담당자·우선순위·마감·검색·열 조건이 하나도
     * 없다(범위 뒤에 덧붙은 조건이 없다). 리스트 기본 정렬의 계획 고정(Q12 — {@code JdbcTaskQueryRepository#pageItemsSql})이 이때만 쓴다.
     */
    boolean activeScopeOnly() {
        return activeScopeEnd == where.length();
    }

    /** {@code " WHERE …"} — 앞에 공백. */
    String where() {
        return where.toString();
    }

    JdbcClient.StatementSpec bind(JdbcClient.StatementSpec statement) {
        return statement.params(params);
    }

    /** LIKE 의 특수 문자({@code \ % _})를 기본 이스케이프 문자({@code \})로 감싼다. */
    static String escapeLike(String text) {
        return text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
