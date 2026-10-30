package com.taskflow.project.application;

import com.taskflow.project.application.event.ProjectCreated;
import com.taskflow.project.application.port.ProjectMemberRepository;
import com.taskflow.project.application.port.ProjectRepository;
import com.taskflow.project.domain.Project;
import com.taskflow.project.domain.ProjectMember;
import com.taskflow.project.domain.ProjectPolicies;
import com.taskflow.project.domain.ProjectRole;
import com.taskflow.project.domain.ProjectStatus;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.domain.IdGenerator;
import com.taskflow.shared.domain.Texts;
import com.taskflow.team.application.TeamQueryService;
import com.taskflow.workspace.application.WorkspaceAccessService;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 프로젝트를 만드는 <b>유일한 경로</b> — 일반 생성({@code createProject})과 가입 연쇄의 기본 프로젝트(D-053)가 같은 불변식을 지키게
 * 한 곳에 둔다: 생성자 = 소유자 + 명시적 MANAGER(D-019b), 프로젝트 설정 행(1:1, {@code enforceTransitions = false}),
 * {@link ProjectCreated} 발행(→ workflow 기본 상태 4종). 호출자 트랜잭션에 합류한다({@code MANDATORY}).
 */
@Component
public class ProjectCreator {

    /** 만들 프로젝트의 내용 — 이름·설명은 앞뒤 공백을 지워 저장한다. {@code status} 가 null 이면 {@code ACTIVE}. */
    public record ProjectDraft(UUID workspaceId, String name, String description, UUID teamId, ProjectStatus status,
            LocalDate startDate, LocalDate dueDate) {

        public ProjectDraft {
            Objects.requireNonNull(workspaceId, "workspaceId");
            Objects.requireNonNull(name, "name");
        }
    }

    private final ProjectRepository projects;
    private final ProjectMemberRepository members;
    private final WorkspaceAccessService workspaceAccess;
    private final TeamQueryService teams;
    private final ApplicationEventPublisher events;
    private final IdGenerator idGenerator;
    private final Clock clock;

    public ProjectCreator(ProjectRepository projects, ProjectMemberRepository members,
            WorkspaceAccessService workspaceAccess, TeamQueryService teams, ApplicationEventPublisher events,
            IdGenerator idGenerator, Clock clock) {
        this.projects = projects;
        this.members = members;
        this.workspaceAccess = workspaceAccess;
        this.teams = teams;
        this.events = events;
        this.idGenerator = idGenerator;
        this.clock = clock;
    }

    /**
     * 판정 순서: 일정 422 {@code INVALID_SCHEDULE} → 팀 422 {@code TEAM_NOT_IN_WORKSPACE}(없는 팀·다른 워크스페이스 팀) →
     * (워크스페이스 행 공유 잠금 — 워크스페이스 구성원 제거와 직렬화: 소유자 FK {@code fk_projects__workspace_members}) 생성자가 아직
     * 구성원인지 다시 확인(아니면 404) → INSERT → {@link ProjectCreated}. 호출자가 먼저 워크스페이스 접근(404)을 판정한다.
     *
     * @return 새 프로젝트 ID
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID create(UUID creatorId, ProjectDraft draft) {
        ProjectPolicies.requireValidSchedule(draft.startDate(), draft.dueDate());
        if (draft.teamId() != null && !teams.belongsTo(draft.teamId(), draft.workspaceId())) {
            throw new DomainException(ErrorCode.TEAM_NOT_IN_WORKSPACE, ErrorCode.TEAM_NOT_IN_WORKSPACE.defaultDetail());
        }
        workspaceAccess.lockForShare(draft.workspaceId());
        workspaceAccess.requireMember(creatorId, draft.workspaceId());

        Instant now = clock.instant();
        Project project = new Project(idGenerator.newId(), draft.workspaceId(), draft.teamId(), Texts.strip(draft.name()),
                Texts.stripToNull(draft.description()), draft.status() != null ? draft.status() : ProjectStatus.DEFAULT,
                draft.startDate(), draft.dueDate(), creatorId, null, 0, now, now);
        projects.insertWithSettings(project);
        members.insert(new ProjectMember(project.id(), creatorId, project.workspaceId(), ProjectRole.MANAGER, 0, now, now));
        events.publishEvent(new ProjectCreated(project.id(), project.workspaceId(), creatorId));
        return project.id();
    }
}
