package com.taskflow.milestone.application;

import com.taskflow.milestone.application.port.MilestoneLinkRepository;
import com.taskflow.milestone.application.port.MilestoneLinkRepository.LinkedMilestone;
import com.taskflow.milestone.application.port.MilestoneRepository;
import com.taskflow.milestone.domain.Milestone;
import com.taskflow.task.application.spi.TaskMilestoneLookup;
import com.taskflow.task.application.spi.TaskMilestoneRef;
import com.taskflow.task.application.spi.TaskMilestoneSnapshot;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * 상향 조회 SPI {@link TaskMilestoneLookup} 의 구현(정확히 하나 — overview §3.3 T9·§4.2 E8, D-064) → 계약 {@code TaskSummary.milestone}·
 * {@code Timeline.milestones}·{@code milestoneId} 필터. 자기 포트({@code milestones}·{@code milestone_tasks})만 읽는다.
 *
 * <p>AR-15a: task 를 {@code spi} 패키지 밖으로 되부르지 않는다 — 그래서 {@code taskCounts} 는 여기서 세지 않고 연결된 Task ID 만 넘긴다
 * (task 가 같은 판정식으로 센다). 조회만, 호출자 트랜잭션 안에서(자체 트랜잭션 없음). 문장 수는 묶음 크기와 무관하다(각 메서드 1~2문장).
 */
@Component
public class TaskMilestoneLookupProvider implements TaskMilestoneLookup {

    private final MilestoneRepository milestones;
    private final MilestoneLinkRepository links;

    public TaskMilestoneLookupProvider(MilestoneRepository milestones, MilestoneLinkRepository links) {
        this.milestones = milestones;
        this.links = links;
    }

    @Override
    public Map<UUID, TaskMilestoneRef> milestonesByTaskIds(Collection<UUID> taskIds) {
        if (taskIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, TaskMilestoneRef> refs = new LinkedHashMap<>();
        for (Map.Entry<UUID, LinkedMilestone> entry : links.milestonesOfTasks(taskIds).entrySet()) {
            refs.put(entry.getKey(), new TaskMilestoneRef(entry.getValue().id(), entry.getValue().name()));
        }
        return refs;
    }

    @Override
    public Set<UUID> linkedTaskIds(UUID projectId, UUID milestoneId) {
        return links.taskIdsOf(projectId, milestoneId);
    }

    @Override
    public List<TaskMilestoneSnapshot> activeMilestones(UUID projectId) {
        List<Milestone> active = milestones.list(projectId, false);
        if (active.isEmpty()) {
            return List.of();
        }
        Map<UUID, Set<UUID>> linked = links.taskIdsByMilestone(projectId, active.stream().map(Milestone::id).toList());
        return active.stream()
                .map(milestone -> new TaskMilestoneSnapshot(milestone.id(), milestone.projectId(), milestone.name(),
                        milestone.description(), milestone.dueDate(), milestone.status().name(),
                        milestone.archivedAt(), milestone.version(), milestone.createdAt(), milestone.updatedAt(),
                        linked.getOrDefault(milestone.id(), Set.of())))
                .toList();
    }
}
