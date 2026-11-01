package com.taskflow.milestone.application;

import com.taskflow.milestone.application.MilestoneViews.MilestoneView;
import com.taskflow.milestone.application.port.MilestoneLinkRepository;
import com.taskflow.milestone.application.port.MilestoneRepository;
import com.taskflow.milestone.domain.Milestone;
import com.taskflow.project.application.ProjectAccessService;
import com.taskflow.task.application.TaskMilestoneCounts;
import com.taskflow.task.application.TaskMilestoneStatistics;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * milestone 서비스들이 함께 쓰는 판정·조립 — 경로에 프로젝트가 없는 마일스톤의 위치 찾기(존재 은닉 404)와 {@code Milestone.taskCounts}
 * (연결된 Task ID 를 task 의 공개 집계 API 에 넘긴다 — D-064: task 가 센다, 같은 판정식).
 */
@Component
class MilestoneReader {

    private final MilestoneRepository milestones;
    private final MilestoneLinkRepository links;
    private final ProjectAccessService projectAccess;
    private final TaskMilestoneStatistics statistics;

    MilestoneReader(MilestoneRepository milestones, MilestoneLinkRepository links, ProjectAccessService projectAccess,
            TaskMilestoneStatistics statistics) {
        this.milestones = milestones;
        this.links = links;
        this.projectAccess = projectAccess;
        this.statistics = statistics;
    }

    /**
     * 마일스톤의 프로젝트를 찾고 그 프로젝트를 읽을 수 있는지 본다 — 마일스톤이 없거나 읽을 수 없으면 같은 404(존재·보관 여부를 숨김 —
     * D-010). 역할·보관 판정은 호출자가 이어서 한다.
     */
    UUID locate(UUID actorId, UUID milestoneId) {
        UUID projectId = milestones.findProjectId(milestoneId).orElseThrow(MilestoneErrors::notFound);
        if (projectAccess.access(actorId, projectId).isEmpty()) {
            throw MilestoneErrors.notFound();
        }
        return projectId;
    }

    /** 한 마일스톤의 표현 — 연결된 Task 의 집계를 포함한다. */
    MilestoneView view(UUID viewerId, Milestone milestone) {
        Set<UUID> taskIds = links.taskIdsOf(milestone.projectId(), milestone.id());
        return MilestoneView.of(milestone, statistics.counts(viewerId, milestone.projectId(), taskIds));
    }

    /**
     * 같은 프로젝트의 마일스톤 여럿 — 연결 조회 1문장 + 집계 1문장(마일스톤 수와 무관 — N+1 없음, NFR-124). 순서는 받은 그대로.
     */
    List<MilestoneView> views(UUID viewerId, UUID projectId, List<Milestone> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        List<UUID> ids = list.stream().map(Milestone::id).toList();
        Map<UUID, Set<UUID>> linked = links.taskIdsByMilestone(projectId, ids);
        Map<UUID, Set<UUID>> groups = new LinkedHashMap<>();
        ids.forEach(id -> groups.put(id, linked.getOrDefault(id, Set.of())));
        Map<UUID, TaskMilestoneCounts> counts = statistics.countsByGroup(viewerId, projectId, groups);
        return list.stream()
                .map(milestone -> MilestoneView.of(milestone,
                        counts.getOrDefault(milestone.id(), TaskMilestoneCounts.NONE)))
                .toList();
    }
}
