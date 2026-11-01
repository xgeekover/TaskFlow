package com.taskflow.milestone.application;

import com.taskflow.milestone.application.MilestoneViews.MilestoneView;
import com.taskflow.milestone.application.port.MilestoneRepository;
import com.taskflow.project.application.ProjectAccessService;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 마일스톤 목록 (계약 {@code listMilestones}) — 프로젝트를 읽을 수 있으면 누구나(VIEWER 포함 — M-34), 읽을 수 없으면 404(존재 은닉).
 * 페이지 없이 {@code {items}}: 기본은 보관되지 않은 것(활성 최대 500 — D-048 A-23), {@code archived=true} 면 보관된 것만(개수 제한 없음 —
 * D-049 위험 수용). 순서는 {@code dueDate} 오름차순 → {@code id}. 항목마다 {@code taskCounts} — SQL 은 항목 수와 무관하게 일정하다
 * (연결 1문장 + 집계 1문장 — NFR-124).
 */
@Service
public class MilestoneQueryService {

    private final MilestoneRepository milestones;
    private final MilestoneReader reader;
    private final ProjectAccessService projectAccess;

    MilestoneQueryService(MilestoneRepository milestones, MilestoneReader reader, ProjectAccessService projectAccess) {
        this.milestones = milestones;
        this.reader = reader;
        this.projectAccess = projectAccess;
    }

    @Transactional(readOnly = true)
    public List<MilestoneView> list(UUID actorId, UUID projectId, boolean archived) {
        projectAccess.requireRead(actorId, projectId);
        return reader.views(actorId, projectId, milestones.list(projectId, archived));
    }
}
