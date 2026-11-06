package com.taskflow.dashboard.application;

import com.taskflow.project.application.ProjectViews.TaskCountsView;
import com.taskflow.task.application.TaskDashboardQueries.AssigneeCounts;
import com.taskflow.task.application.TaskViews.ProjectRef;
import com.taskflow.task.application.TaskViews.StatusRef;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * dashboard 의 조회 결과 (계약 {@code DashboardOverview}·{@code ProjectDashboard}·{@code StatusTaskCount}) — 수치는 task 가 세고
 * ({@code TaskDashboardQueries}), dashboard 는 범위·조합만 한다(D-081). Task 목록은 task 의 {@code TaskSummaryView} 그대로다.
 */
public final class DashboardViews {

    private DashboardViews() {
    }

    /**
     * 계약 {@code DashboardOverview}.
     *
     * @param workspaceId  범위를 좁힌 워크스페이스, 아니면 null(전체)
     * @param projectCount 집계 대상(접근 가능·보관되지 않은) 프로젝트 수
     */
    public record OverviewView(LocalDate today, int dueSoonDays, UUID workspaceId, int projectCount,
            TaskCountsView myTasks, TaskCountsView allTasks) {

        public OverviewView {
            Objects.requireNonNull(today, "today");
            Objects.requireNonNull(myTasks, "myTasks");
            Objects.requireNonNull(allTasks, "allTasks");
        }
    }

    /** 계약 {@code StatusTaskCount} — 활성 상태 하나와 그 상태의 보관되지 않은 Task 수(0 포함). */
    public record StatusCountView(StatusRef status, int count) {

        public StatusCountView {
            Objects.requireNonNull(status, "status");
        }
    }

    /**
     * 계약 {@code ProjectDashboard}.
     *
     * @param byStatus   활성 상태마다 하나({@code position} → {@code id}, 0건 포함)
     * @param byAssignee Task 가 1건 이상인 담당자마다 하나(표시 이름 → 사용자 {@code id}), 담당자 없음은 있으면 마지막
     */
    public record ProjectDashboardView(ProjectRef project, LocalDate today, int dueSoonDays, TaskCountsView taskCounts,
            List<StatusCountView> byStatus, List<AssigneeCounts> byAssignee) {

        public ProjectDashboardView {
            Objects.requireNonNull(project, "project");
            Objects.requireNonNull(today, "today");
            Objects.requireNonNull(taskCounts, "taskCounts");
            byStatus = List.copyOf(byStatus);
            byAssignee = List.copyOf(byAssignee);
        }
    }
}
