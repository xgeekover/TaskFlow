package com.taskflow.task.application.port;

import com.taskflow.project.application.spi.ProjectTaskCounts;
import com.taskflow.shared.application.PageResult;
import com.taskflow.task.application.TaskViews.TaskPageQuery;
import com.taskflow.task.domain.Priority;
import com.taskflow.workflow.domain.StatusCategory;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Task 표현·집계 조회 포트 — 표시에 필요한 프로젝트·상태·사용자 이름을 한 SQL 로 함께 읽는다(N+1 금지, overview §3.4 R1: 하위
 * 모듈 테이블은 표시 목적으로 읽기 전용 조인). 접근 판정은 호출자가 먼저 했다.
 */
public interface TaskQueryRepository {

    /** 상세 재료 — 없으면 비어 있다. */
    Optional<TaskDetailRow> findDetail(UUID taskId);

    /** 하위 Task 요약 — 보관된 것 포함, {@code createdAt} 오름차순 → {@code id}(계약 {@code Task.subtasks}). */
    List<TaskSummaryRow> findSubtasks(UUID projectId, UUID parentTaskId);

    /** 프로젝트의 Task 페이지 — 필터·정렬(허용 목록의 열만 SQL 에 들어간다)·마지막 키 {@code id}. */
    PageResult<TaskSummaryRow> page(TaskPageQuery query);

    /**
     * 프로젝트별 <b>보관되지 않은</b> Task 집계(계약 {@code TaskCounts} — {@code ProjectTaskStatistics} 구현용). Task 가 없는 프로젝트는
     * 빠진다.
     *
     * @param dueSoonUntil 마감 임박의 끝(포함) = {@code today + dueSoonDays}
     */
    Map<UUID, ProjectTaskCounts> countsByProject(Collection<UUID> projectIds, LocalDate today, LocalDate dueSoonUntil);

    /** 그 프로젝트의 상태별 보관되지 않은 Task 수(계약 {@code WorkflowStatus.taskCount}). Task 가 없는 상태는 빠진다. */
    Map<UUID, Integer> activeTaskCountsByStatus(UUID projectId);

    /**
     * 계약 {@code TaskSummary} 재료 — {@code overdue}·{@code dueSoon} 은 요청자의 "오늘"로 서비스가 계산한다.
     *
     * @param subtaskCount 보관되지 않은 하위 Task 수
     */
    record TaskSummaryRow(UUID id, UUID projectId, String projectName, UUID workspaceId, UUID parentTaskId,
            String parentTitle, StatusCategory parentStatusCategory, Instant parentArchivedAt, UUID statusId,
            StatusCategory statusCategory, String statusNameKo, String statusNameEn, String statusColor, String title,
            UUID assigneeId, String assigneeName, Priority priority, LocalDate startDate, LocalDate dueDate,
            Instant completedAt, int subtaskCount, Instant archivedAt, long version, Instant createdAt,
            Instant updatedAt) {
    }

    /** 계약 {@code Task}(상세) 재료. */
    record TaskDetailRow(TaskSummaryRow summary, String description, UUID archivedById, String archivedByName,
            boolean archivedViaParent, UUID createdById, String createdByName) {
    }
}
