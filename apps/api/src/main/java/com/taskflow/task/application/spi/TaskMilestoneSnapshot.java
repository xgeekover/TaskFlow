package com.taskflow.task.application.spi;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * {@link TaskMilestoneLookup#activeMilestones} 의 결과 한 행 — 계약 {@code Milestone} 표현에 필요한 마일스톤 필드 + 연결된 Task ID
 * ({@code Timeline.milestones[]}). {@code taskCounts} 는 담지 않는다 — task 가 {@code taskIds} 로 같은 판정식으로 센다(D-064).
 *
 * @param status     계약 {@code MilestoneStatus} 코드({@code OPEN}·{@code COMPLETED}) — task 는 milestone 의 enum 을 볼 수 없다(AR-07)
 * @param archivedAt 보관 시각 — {@code activeMilestones} 의 결과에서는 항상 null(그래도 표현을 그대로 옮기도록 둔다)
 * @param taskIds    연결된 Task ID(보관된 Task 포함 — 집계에서 빼는 것은 task)
 */
public record TaskMilestoneSnapshot(UUID id, UUID projectId, String name, String description, LocalDate dueDate,
        String status, Instant archivedAt, long version, Instant createdAt, Instant updatedAt, Set<UUID> taskIds) {

    public TaskMilestoneSnapshot {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(projectId, "projectId");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(dueDate, "dueDate");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
        taskIds = Set.copyOf(taskIds);
    }
}
