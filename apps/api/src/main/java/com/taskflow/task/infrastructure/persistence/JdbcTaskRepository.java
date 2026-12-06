package com.taskflow.task.infrastructure.persistence;

import com.taskflow.shared.infrastructure.persistence.JdbcValues;
import com.taskflow.task.application.TaskViews.UserRef;
import com.taskflow.task.application.port.TaskRepository;
import com.taskflow.task.domain.Priority;
import com.taskflow.task.domain.Task;
import com.taskflow.task.domain.TaskPolicies;
import com.taskflow.workflow.domain.StatusCategory;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * {@code tasks}·{@code task_participants} JDBC 어댑터 (스키마 명세 §2.16·§2.17). 쓰기는 이 두 테이블만 한다(W1). 활동 이력 스냅샷에
 * 필요한 사용자 이름·상태 이름은 하위 모듈 테이블({@code users}·{@code workflow_statuses})을 읽기만 한다(overview §3.4 R1).
 *
 * <p>잠금은 {@code SELECT … FOR UPDATE}(행 배타 잠금) — 여러 행이면 기본 키 범위를 {@code ORDER BY id} 로 같은 순서로 잠근다(한
 * 문장에 한 깊이 — D-133). 하위 Task 와 형제 묶음은 {@code (project_id, parent_task_id)} 로 찾는다 — 부모 FK 인덱스
 * ({@code ix_tasks__project_id_parent_task_id_wbs_position}, V11)의 앞부분. 연쇄의 자식은 잠그지 않고 찾은 뒤 기본 키로 잠근다
 * ({@link #findChildRows} → {@link #lockByIds}).
 */
@Repository
public class JdbcTaskRepository implements TaskRepository {

    private static final String COLUMNS = """
            id, project_id, parent_task_id, status_id, status_category, title, description, assignee_id, priority,
            start_date, due_date, position, wbs_position, completed_at, archived_at, archived_by, archived_via_parent, created_by,
            version, created_at, updated_at""";

    private final JdbcClient jdbc;

    public JdbcTaskRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<UUID> findProjectId(UUID taskId) {
        return jdbc.sql("SELECT project_id FROM tasks WHERE id = :id")
                .param("id", taskId)
                .query((rs, rowNum) -> JdbcValues.getUuid(rs, "project_id"))
                .optional();
    }

    @Override
    public Optional<Task> findById(UUID taskId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM tasks WHERE id = :id")
                .param("id", taskId)
                .query((rs, rowNum) -> map(rs))
                .optional();
    }

    @Override
    public List<Task> findByIds(UUID projectId, Collection<UUID> taskIds) {
        if (taskIds.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("SELECT " + COLUMNS + " FROM tasks WHERE project_id = :projectId AND id IN (:ids) ORDER BY id")
                .param("projectId", projectId)
                .param("ids", List.copyOf(taskIds))
                .query((rs, rowNum) -> map(rs))
                .list();
    }

    @Override
    public Set<UUID> idsInProject(UUID projectId, Collection<UUID> taskIds) {
        Set<UUID> ids = new HashSet<>();
        if (taskIds.isEmpty()) {
            return ids;
        }
        jdbc.sql("SELECT id FROM tasks WHERE project_id = :projectId AND id IN (:ids)")
                .param("projectId", projectId)
                .param("ids", List.copyOf(taskIds))
                .query((ResultSet rs) -> {
                    ids.add(JdbcValues.getUuid(rs, "id"));
                });
        return ids;
    }

    @Override
    public Optional<Task> lockById(UUID projectId, UUID taskId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM tasks WHERE project_id = :projectId AND id = :id FOR UPDATE")
                .param("projectId", projectId)
                .param("id", taskId)
                .query((rs, rowNum) -> map(rs))
                .optional();
    }

    /**
     * {@code FORCE INDEX (PRIMARY)} — 기본 키 범위({@code id IN (…)})를 오름차순으로 읽어 <b>그 행들만</b> {@code id} 순서로 잠근다
     * (P3-S-01 — 부모 변경의 "자기 + 새 부모" 잠금). 같은 조건이라도 {@code project_id} 앞부분만 쓰는 계획은 그 프로젝트의 Task 를
     * 훑는다 — 인덱스 조건 푸시다운이 없는 계획(덮는 인덱스 {@code ref}·전체 훑기)은 읽는 행마다 잠금을 얻은 뒤 거르므로(READ
     * COMMITTED 에서도) 다른 요청이 쥔 무관한 행(예: 보관 중인 이전 부모)을 기다리고 잠금 순서가 어긋난다. 실측(MariaDB 12.3.3): 선택
     * 열이 {@code id} 뿐인 같은 조건은 Task 2~3개 프로젝트에서 {@code uq_tasks__project_id_id} 의 {@code ref}(Using index)를 골라 다른
     * 연결이 잠근 무관한 행에서 1205 까지 기다렸다. 지금 열 목록은 힌트 없이도 기본 키 범위지만, 잠금 집합이 비용 계산에 따라 바뀌지
     * 않게 고정한다({@code TaskLockOrderIntegrationTest} 가 잠금 집합을 행동으로 확인한다).
     */
    @Override
    public List<Task> lockByIds(UUID projectId, Collection<UUID> taskIds) {
        if (taskIds.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("SELECT " + COLUMNS + " FROM tasks FORCE INDEX (PRIMARY)"
                        + " WHERE project_id = :projectId AND id IN (:ids) ORDER BY id FOR UPDATE")
                .param("projectId", projectId)
                .param("ids", List.copyOf(taskIds))
                .query((rs, rowNum) -> map(rs))
                .list();
    }

    @Override
    public Map<UUID, UUID> parentIds(UUID projectId, Collection<UUID> taskIds) {
        Map<UUID, UUID> parents = new HashMap<>();
        if (taskIds.isEmpty()) {
            return parents;
        }
        jdbc.sql("SELECT id, parent_task_id FROM tasks WHERE project_id = :projectId AND id IN (:ids)")
                .param("projectId", projectId)
                .param("ids", List.copyOf(taskIds))
                .query((ResultSet rs) -> {
                    parents.put(JdbcValues.getUuid(rs, "id"), JdbcValues.getUuid(rs, "parent_task_id"));
                });
        return parents;
    }

    /**
     * 부모 FK 인덱스({@code ix_tasks__project_id_parent_task_id_wbs_position})의 (프로젝트, 부모) 점 범위들 — 잠그지 않는 일관 읽기라
     * 다른 트랜잭션이 쥔 행 잠금을 기다리지 않는다(잠금은 호출자가 이 ID 로 기본 키 범위만 — ADR-011 §3.4 ④).
     */
    @Override
    public List<ChildRow> findChildRows(UUID projectId, Collection<UUID> parentTaskIds, ChildScope scope) {
        if (parentTaskIds.isEmpty()) {
            return List.of();
        }
        String filter = switch (scope) {
            case ACTIVE -> " AND archived_at IS NULL";
            case ARCHIVED_VIA_PARENT -> " AND archived_at IS NOT NULL AND archived_via_parent = 1";
        };
        return jdbc.sql("SELECT id, parent_task_id, status_id FROM tasks"
                        + " WHERE project_id = :projectId AND parent_task_id IN (:parentIds)" + filter + " ORDER BY id")
                .param("projectId", projectId)
                .param("parentIds", List.copyOf(parentTaskIds))
                .query((rs, rowNum) -> new ChildRow(JdbcValues.getUuid(rs, "id"), JdbcValues.getUuid(rs, "parent_task_id"),
                        JdbcValues.getUuid(rs, "status_id")))
                .list();
    }

    /**
     * 부모 FK 인덱스({@code ix_tasks__project_id_parent_task_id_wbs_position})의 (프로젝트, 부모) 점 범위들 — {@code FORCE INDEX} 로 고정
     * (D-130 고정 규칙 — 한 단계가 자식 수천 행일 수 있다). 잠그지 않는다.
     */
    @Override
    public List<NodeRow> findChildNodes(UUID projectId, Collection<UUID> parentTaskIds) {
        if (parentTaskIds.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("SELECT id, parent_task_id, archived_at FROM tasks"
                        + " FORCE INDEX (ix_tasks__project_id_parent_task_id_wbs_position)"
                        + " WHERE project_id = :projectId AND parent_task_id IN (:parentIds) ORDER BY id")
                .param("projectId", projectId)
                .param("parentIds", List.copyOf(parentTaskIds))
                .query((rs, rowNum) -> new NodeRow(JdbcValues.getUuid(rs, "id"), JdbcValues.getUuid(rs, "parent_task_id"),
                        JdbcValues.getInstant(rs, "archived_at") != null))
                .list();
    }

    /**
     * 부모 FK 인덱스({@code ix_tasks__project_id_parent_task_id_wbs_position})의 (프로젝트, 부모) 점 범위들을 {@code FORCE INDEX} 로 고정한
     * 집계 한 문장(D-129·D-130 고정 규칙). 사슬은 조상마다 부모 하나로, 복원된 하위 트리는 단계마다 그 단계의 부모 전부로 부른다.
     */
    @Override
    public Map<UUID, ChildSchedules> activeChildSchedules(UUID projectId, Collection<UUID> parentTaskIds) {
        Map<UUID, ChildSchedules> schedules = new HashMap<>();
        if (parentTaskIds.isEmpty()) {
            return schedules;
        }
        jdbc.sql("SELECT parent_task_id, MIN(start_date) AS min_start, MAX(start_date) AS max_start,"
                        + " MIN(due_date) AS min_due, MAX(due_date) AS max_due FROM tasks " + SIBLING_INDEX
                        + " WHERE project_id = :projectId AND parent_task_id IN (:parentIds) AND archived_at IS NULL"
                        + " GROUP BY parent_task_id")
                .param("projectId", projectId)
                .param("parentIds", List.copyOf(parentTaskIds))
                .query((ResultSet rs) -> {
                    UUID parentId = JdbcValues.getUuid(rs, "parent_task_id");
                    schedules.put(parentId, new ChildSchedules(parentId,
                            rs.getObject("min_start", LocalDate.class), rs.getObject("max_start", LocalDate.class),
                            rs.getObject("min_due", LocalDate.class), rs.getObject("max_due", LocalDate.class)));
                });
        return schedules;
    }

    @Override
    public boolean hasActiveChildren(UUID projectId, UUID taskId) {
        return !jdbc.sql("SELECT 1 FROM tasks " + SIBLING_INDEX
                        + " WHERE project_id = :projectId AND parent_task_id = :parentId AND archived_at IS NULL LIMIT 1")
                .param("projectId", projectId)
                .param("parentId", taskId)
                .query((rs, rowNum) -> rs.getInt(1))
                .list().isEmpty();
    }

    @Override
    public int countChildren(UUID projectId, UUID parentTaskId) {
        return jdbc.sql("""
                SELECT COUNT(*) FROM tasks
                 WHERE project_id = :projectId AND parent_task_id = :parentId
                """)
                .param("projectId", projectId)
                .param("parentId", parentTaskId)
                .query(Integer.class)
                .single();
    }

    @Override
    public OptionalLong maxPosition(UUID projectId, UUID statusId) {
        // 집계 행은 항상 하나다(빈 열이면 MAX 가 NULL) — single() 은 NULL 값을 거부하므로 목록으로 받는다.
        List<Long> max = jdbc.sql("""
                SELECT MAX(position) FROM tasks
                 WHERE project_id = :projectId AND archived_at IS NULL AND status_id = :statusId
                """)
                .param("projectId", projectId)
                .param("statusId", statusId)
                .query((rs, rowNum) -> rs.getObject(1, Long.class))
                .list();
        return max.isEmpty() || max.getFirst() == null ? OptionalLong.empty() : OptionalLong.of(max.getFirst());
    }

    /**
     * {@code ix_tasks__project_id_parent_task_id_wbs_position} 의 (프로젝트, 부모) 점 범위 끝 — 최상위 묶음은 {@code parent_task_id IS NULL}
     * (등호는 NULL 을 고르지 않는다). 보관된 형제도 센다(D-130).
     */
    @Override
    public OptionalLong maxWbsPosition(UUID projectId, UUID parentTaskId) {
        // 집계 행은 항상 하나다(빈 묶음이면 MAX 가 NULL) — single() 은 NULL 값을 거부하므로 목록으로 받는다.
        JdbcClient.StatementSpec statement = jdbc.sql("SELECT MAX(wbs_position) FROM tasks WHERE project_id = :projectId AND "
                        + (parentTaskId == null ? "parent_task_id IS NULL" : "parent_task_id = :parentId"))
                .param("projectId", projectId);
        if (parentTaskId != null) {
            statement = statement.param("parentId", parentTaskId);
        }
        List<Long> max = statement.query((rs, rowNum) -> rs.getObject(1, Long.class)).list();
        return max.isEmpty() || max.getFirst() == null ? OptionalLong.empty() : OptionalLong.of(max.getFirst());
    }

    /**
     * 형제 순서 인덱스 — {@code ix_tasks__project_id_parent_task_id_wbs_position}(보조 인덱스 끝에 기본 키가 붙어 ({@code project_id},
     * {@code parent_task_id}, {@code wbs_position}, {@code id}) 순서). (프로젝트, 부모) 점 범위 안을 인덱스 순서로 읽어 정렬 없이 첫 행에서
     * 멈춘다 — 최상위 묶음이 수천 행이어도 몇 행만 읽는다(D-130 고정 규칙 — {@code FORCE INDEX}, perfTest 계획 가드).
     */
    static final String SIBLING_INDEX = "FORCE INDEX (ix_tasks__project_id_parent_task_id_wbs_position)";

    private static String siblingGroup(UUID parentTaskId) {
        return parentTaskId == null ? "parent_task_id IS NULL" : "parent_task_id = :parentId";
    }

    private static JdbcClient.StatementSpec bindGroup(JdbcClient.StatementSpec statement, UUID projectId, UUID parentTaskId) {
        statement = statement.param("projectId", projectId);
        return parentTaskId == null ? statement : statement.param("parentId", parentTaskId);
    }

    @Override
    public Optional<SiblingRow> nextSibling(UUID projectId, UUID parentTaskId, SiblingRow after, UUID excludedId) {
        String range = after == null ? ""
                : " AND (wbs_position > :afterPosition OR (wbs_position = :afterPosition AND id > :afterId))";
        JdbcClient.StatementSpec statement = bindGroup(jdbc.sql("SELECT id, wbs_position FROM tasks " + SIBLING_INDEX
                        + " WHERE project_id = :projectId AND " + siblingGroup(parentTaskId) + range
                        + " AND id <> :excludedId ORDER BY wbs_position, id LIMIT 1"), projectId, parentTaskId)
                .param("excludedId", excludedId);
        if (after != null) {
            statement = statement.param("afterPosition", after.wbsPosition()).param("afterId", after.id());
        }
        return statement.query((rs, rowNum) -> new SiblingRow(JdbcValues.getUuid(rs, "id"), rs.getLong("wbs_position")))
                .optional();
    }

    @Override
    public Optional<UUID> previousActiveSibling(UUID projectId, UUID parentTaskId, SiblingRow of) {
        return bindGroup(jdbc.sql("SELECT id FROM tasks " + SIBLING_INDEX + " WHERE project_id = :projectId AND "
                        + siblingGroup(parentTaskId) + " AND archived_at IS NULL"
                        + " AND (wbs_position < :position OR (wbs_position = :position AND id < :id))"
                        + " ORDER BY wbs_position DESC, id DESC LIMIT 1"), projectId, parentTaskId)
                .param("position", of.wbsPosition())
                .param("id", of.id())
                .query((rs, rowNum) -> JdbcValues.getUuid(rs, "id"))
                .optional();
    }

    /**
     * 형제 묶음 다시 매기기 — V11 의 채움과 같은 모양(순위를 매긴 파생 표와 기본 키로 잇는 UPDATE 한 문장). 파생 표는 형제 순서 인덱스의
     * (프로젝트, 부모) 범위만 읽는다({@link #SIBLING_INDEX}). 최상위 묶음은 상한이 없다(D-130 — 수용, NFR-238 기록).
     */
    @Override
    public int renumberWbsPositions(UUID projectId, UUID parentTaskId, UUID excludedId) {
        return bindGroup(jdbc.sql("UPDATE tasks t JOIN (SELECT id, ROW_NUMBER() OVER (ORDER BY wbs_position, id) AS sibling_rank"
                        + " FROM tasks " + SIBLING_INDEX + " WHERE project_id = :projectId AND " + siblingGroup(parentTaskId)
                        + " AND id <> :excludedId) ranked ON ranked.id = t.id"
                        + " SET t.wbs_position = ranked.sibling_rank * " + TaskPolicies.WBS_POSITION_STEP
                        + " WHERE t.project_id = :projectId"), projectId, parentTaskId)
                .param("excludedId", excludedId)
                .update();
    }

    /** {@code ix_tasks__project_id_archived_at_status_id_position} 접두로 보관되지 않은 그 상태의 Task 만 읽는다(잠그지 않음). */
    @Override
    public List<UUID> activeTaskIdsInStatus(UUID projectId, UUID statusId) {
        return jdbc.sql("""
                SELECT id FROM tasks
                 WHERE project_id = :projectId AND archived_at IS NULL AND status_id = :statusId
                 ORDER BY id
                """)
                .param("projectId", projectId)
                .param("statusId", statusId)
                .query((rs, rowNum) -> JdbcValues.getUuid(rs, "id"))
                .list();
    }

    @Override
    public void insert(Task task) {
        jdbc.sql("""
                INSERT INTO tasks (id, project_id, parent_task_id, status_id, status_category, title, description,
                                   assignee_id, priority, start_date, due_date, position, wbs_position, completed_at,
                                   archived_at, archived_by, archived_via_parent, created_by, version, created_at, updated_at)
                VALUES (:id, :projectId, :parentTaskId, :statusId, :statusCategory, :title, :description,
                        :assigneeId, :priority, :startDate, :dueDate, :position, :wbsPosition, :completedAt,
                        :archivedAt, :archivedBy, :archivedViaParent, :createdBy, :version, :createdAt, :updatedAt)
                """)
                .param("id", task.id())
                .param("projectId", task.projectId())
                .param("parentTaskId", task.parentTaskId())
                .param("statusId", task.statusId())
                .param("statusCategory", task.statusCategory().name())
                .param("title", task.title())
                .param("description", task.description())
                .param("assigneeId", task.assigneeId())
                .param("priority", task.priority().name())
                .param("startDate", task.startDate())
                .param("dueDate", task.dueDate())
                .param("position", task.position())
                .param("wbsPosition", task.wbsPosition())
                .param("completedAt", JdbcValues.utc(task.completedAt()))
                .param("archivedAt", JdbcValues.utc(task.archivedAt()))
                .param("archivedBy", task.archivedBy())
                .param("archivedViaParent", task.archivedViaParent())
                .param("createdBy", task.createdBy())
                .param("version", task.version())
                .param("createdAt", JdbcValues.utc(task.createdAt()))
                .param("updatedAt", JdbcValues.utc(task.updatedAt()))
                .update();
    }

    @Override
    public boolean update(Task task, long expectedVersion, Instant updatedAt) {
        return jdbc.sql("""
                UPDATE tasks
                   SET parent_task_id = :parentTaskId, wbs_position = :wbsPosition, status_id = :statusId,
                       status_category = :statusCategory, title = :title, description = :description,
                       assignee_id = :assigneeId, priority = :priority, start_date = :startDate, due_date = :dueDate,
                       position = :position, completed_at = :completedAt, archived_at = :archivedAt,
                       archived_by = :archivedBy, archived_via_parent = :archivedViaParent,
                       version = version + 1, updated_at = :updatedAt
                 WHERE id = :id AND version = :version
                """)
                .param("parentTaskId", task.parentTaskId())
                .param("wbsPosition", task.wbsPosition())
                .param("statusId", task.statusId())
                .param("statusCategory", task.statusCategory().name())
                .param("title", task.title())
                .param("description", task.description())
                .param("assigneeId", task.assigneeId())
                .param("priority", task.priority().name())
                .param("startDate", task.startDate())
                .param("dueDate", task.dueDate())
                .param("position", task.position())
                .param("completedAt", JdbcValues.utc(task.completedAt()))
                .param("archivedAt", JdbcValues.utc(task.archivedAt()))
                .param("archivedBy", task.archivedBy())
                .param("archivedViaParent", task.archivedViaParent())
                .param("updatedAt", JdbcValues.utc(updatedAt))
                .param("id", task.id())
                .param("version", expectedVersion)
                .update() == 1;
    }

    @Override
    public int archiveViaParent(UUID projectId, Collection<UUID> taskIds, UUID archivedBy, Instant at) {
        if (taskIds.isEmpty()) {
            return 0;
        }
        return jdbc.sql("""
                UPDATE tasks
                   SET archived_at = :at, archived_by = :archivedBy, archived_via_parent = 1,
                       version = version + 1, updated_at = :at
                 WHERE project_id = :projectId AND id IN (:ids) AND archived_at IS NULL
                """)
                .param("at", JdbcValues.utc(at))
                .param("archivedBy", archivedBy)
                .param("projectId", projectId)
                .param("ids", List.copyOf(taskIds))
                .update();
    }

    /**
     * 옮길 행이 있으면 같은 문장의 {@code CASE} 로 상태·위치·{@code completed_at} 을 바꾼다. ⚠ MariaDB 의 단일 테이블 UPDATE 는 SET 을
     * 왼쪽부터 평가하고 뒤의 식이 앞에서 바꾼 값을 본다 — 옛 카테고리를 읽는 {@code completed_at} 을 {@code status_category} 보다 먼저
     * 쓴다({@code SIMULTANEOUS_ASSIGNMENT} 모드여도 결과가 같다).
     */
    @Override
    public int restoreViaParent(UUID projectId, Collection<UUID> taskIds, StatusTarget fallback,
            Map<UUID, Long> fallbackPositions, Instant at) {
        if (taskIds.isEmpty()) {
            return 0;
        }
        StringBuilder set = new StringBuilder();
        Map<String, Object> params = new HashMap<>();
        if (!fallbackPositions.isEmpty()) {
            if (fallback == null) {
                throw new IllegalArgumentException("옮길 행이 있는데 옮길 상태가 없다");
            }
            String completedAt = fallback.category() == StatusCategory.DONE
                    ? "CASE WHEN status_category = 'DONE' AND completed_at IS NOT NULL THEN completed_at ELSE :at END"
                    : "NULL";
            set.append("completed_at = CASE WHEN id IN (:moved) THEN ").append(completedAt).append(" ELSE completed_at END,\n");
            set.append("position = CASE id");
            int index = 0;
            for (Map.Entry<UUID, Long> moved : fallbackPositions.entrySet()) {
                set.append(" WHEN :movedId").append(index).append(" THEN :movedPosition").append(index);
                params.put("movedId" + index, moved.getKey());
                params.put("movedPosition" + index, moved.getValue());
                index++;
            }
            set.append(" ELSE position END,\n");
            set.append("status_id = CASE WHEN id IN (:moved) THEN :fallbackStatusId ELSE status_id END,\n");
            set.append("status_category = CASE WHEN id IN (:moved) THEN :fallbackCategory ELSE status_category END,\n");
            params.put("moved", List.copyOf(fallbackPositions.keySet()));
            params.put("fallbackStatusId", fallback.id());
            params.put("fallbackCategory", fallback.category().name());
        }
        return jdbc.sql("UPDATE tasks SET " + set + """
                       archived_at = NULL, archived_by = NULL, archived_via_parent = 0,
                       version = version + 1, updated_at = :at
                 WHERE project_id = :projectId AND id IN (:ids) AND archived_at IS NOT NULL AND archived_via_parent = 1
                """)
                .params(params)
                .param("at", JdbcValues.utc(at))
                .param("projectId", projectId)
                .param("ids", List.copyOf(taskIds))
                .update();
    }

    @Override
    public List<UUID> taskIdsAssignedTo(UUID projectId, UUID userId) {
        return jdbc.sql("SELECT id FROM tasks WHERE project_id = :projectId AND assignee_id = :userId ORDER BY id")
                .param("projectId", projectId)
                .param("userId", userId)
                .query((rs, rowNum) -> JdbcValues.getUuid(rs, "id"))
                .list();
    }

    @Override
    public List<UUID> taskIdsParticipatedBy(UUID projectId, UUID userId) {
        return jdbc.sql("""
                SELECT task_id FROM task_participants WHERE project_id = :projectId AND user_id = :userId ORDER BY task_id
                """)
                .param("projectId", projectId)
                .param("userId", userId)
                .query((rs, rowNum) -> JdbcValues.getUuid(rs, "task_id"))
                .list();
    }

    @Override
    public List<UserRef> participants(UUID projectId, UUID taskId) {
        return jdbc.sql("""
                SELECT u.id, u.display_name
                  FROM task_participants tp
                  JOIN users u ON u.id = tp.user_id
                 WHERE tp.project_id = :projectId AND tp.task_id = :taskId
                 ORDER BY u.display_name, u.id
                """)
                .param("projectId", projectId)
                .param("taskId", taskId)
                .query((rs, rowNum) -> new UserRef(JdbcValues.getUuid(rs, "id"), rs.getString("display_name")))
                .list();
    }

    @Override
    public void addParticipants(UUID projectId, UUID taskId, Collection<UUID> userIds, Instant addedAt) {
        for (UUID userId : userIds) {
            jdbc.sql("""
                    INSERT INTO task_participants (task_id, user_id, project_id, created_at)
                    VALUES (:taskId, :userId, :projectId, :createdAt)
                    """)
                    .param("taskId", taskId)
                    .param("userId", userId)
                    .param("projectId", projectId)
                    .param("createdAt", JdbcValues.utc(addedAt))
                    .update();
        }
    }

    @Override
    public void removeParticipants(UUID projectId, UUID taskId, Collection<UUID> userIds) {
        if (userIds.isEmpty()) {
            return;
        }
        jdbc.sql("DELETE FROM task_participants WHERE project_id = :projectId AND task_id = :taskId AND user_id IN (:ids)")
                .param("projectId", projectId)
                .param("taskId", taskId)
                .param("ids", List.copyOf(userIds))
                .update();
    }

    @Override
    public Map<UUID, String> displayNames(Collection<UUID> userIds) {
        Map<UUID, String> names = new HashMap<>();
        if (userIds.isEmpty()) {
            return names;
        }
        jdbc.sql("SELECT id, display_name FROM users WHERE id IN (:ids)")
                .param("ids", List.copyOf(userIds))
                .query((ResultSet rs) -> {
                    names.put(JdbcValues.getUuid(rs, "id"), rs.getString("display_name"));
                });
        return names;
    }

    @Override
    public Map<UUID, StatusSnapshot> statuses(UUID projectId, Collection<UUID> statusIds) {
        return readStatuses(projectId, statusIds, "");
    }

    @Override
    public Map<UUID, StatusSnapshot> lockStatusesForShare(UUID projectId, Collection<UUID> statusIds) {
        return readStatuses(projectId, statusIds, " ORDER BY id LOCK IN SHARE MODE");
    }

    /** 상태 행 읽기 — 공유 잠금은 MariaDB 문법 {@code LOCK IN SHARE MODE}({@code FOR SHARE} 는 12.3 에서 1064 — D-052). */
    private Map<UUID, StatusSnapshot> readStatuses(UUID projectId, Collection<UUID> statusIds, String suffix) {
        Map<UUID, StatusSnapshot> statuses = new HashMap<>();
        if (statusIds.isEmpty()) {
            return statuses;
        }
        jdbc.sql("""
                SELECT id, category, name_ko, name_en, archived_at FROM workflow_statuses
                 WHERE project_id = :projectId AND id IN (:ids)""" + suffix)
                .param("projectId", projectId)
                .param("ids", List.copyOf(statusIds))
                .query((ResultSet rs) -> {
                    UUID id = JdbcValues.getUuid(rs, "id");
                    statuses.put(id, new StatusSnapshot(id, StatusCategory.valueOf(rs.getString("category")),
                            rs.getString("name_ko"), rs.getString("name_en"),
                            JdbcValues.getInstant(rs, "archived_at") != null));
                });
        return statuses;
    }

    @Override
    public Map<UUID, String> titles(UUID projectId, Collection<UUID> taskIds) {
        Map<UUID, String> titles = new HashMap<>();
        if (taskIds.isEmpty()) {
            return titles;
        }
        jdbc.sql("SELECT id, title FROM tasks WHERE project_id = :projectId AND id IN (:ids)")
                .param("projectId", projectId)
                .param("ids", List.copyOf(taskIds))
                .query((ResultSet rs) -> {
                    titles.put(JdbcValues.getUuid(rs, "id"), rs.getString("title"));
                });
        return titles;
    }

    static Task map(ResultSet rs) throws SQLException {
        return new Task(JdbcValues.getUuid(rs, "id"), JdbcValues.getUuid(rs, "project_id"),
                JdbcValues.getUuid(rs, "parent_task_id"), JdbcValues.getUuid(rs, "status_id"),
                StatusCategory.valueOf(rs.getString("status_category")), rs.getString("title"),
                rs.getString("description"), JdbcValues.getUuid(rs, "assignee_id"),
                Priority.valueOf(rs.getString("priority")), JdbcValues.getLocalDate(rs, "start_date"),
                JdbcValues.getLocalDate(rs, "due_date"), rs.getLong("position"), rs.getLong("wbs_position"),
                JdbcValues.getInstant(rs, "completed_at"), JdbcValues.getInstant(rs, "archived_at"),
                JdbcValues.getUuid(rs, "archived_by"), rs.getBoolean("archived_via_parent"),
                JdbcValues.getUuid(rs, "created_by"), rs.getLong("version"), JdbcValues.getInstant(rs, "created_at"),
                JdbcValues.getInstant(rs, "updated_at"));
    }
}
