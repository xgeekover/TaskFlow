package com.taskflow.workspace.application;

import com.taskflow.identity.application.UserQueryService;
import com.taskflow.identity.application.UserSummary;
import com.taskflow.identity.application.event.UserRegistered;
import com.taskflow.shared.domain.IdGenerator;
import com.taskflow.workspace.application.event.WorkspaceCreated;
import com.taskflow.workspace.application.port.WorkspaceMemberRepository;
import com.taskflow.workspace.application.port.WorkspaceRepository;
import com.taskflow.workspace.domain.Workspace;
import com.taskflow.workspace.domain.WorkspaceMember;
import com.taskflow.workspace.domain.WorkspacePolicies;
import com.taskflow.workspace.domain.WorkspaceRole;
import com.taskflow.workspace.domain.WorkspaceType;
import java.time.Clock;
import java.time.Instant;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 가입 연쇄의 workspace 단계 (overview §4.3·§4.4 T1): {@link UserRegistered} → PERSONAL 워크스페이스 + OWNER 멤버십 →
 * {@link WorkspaceCreated} 발행(Phase 3 에서 project 가 기본 프로젝트로 이어 받는다).
 *
 * <p>가입 트랜잭션에 동기로 합류한다({@code MANDATORY} — AR-11a, {@code @Async} 금지 — AR-11b). 예외는 감싸지 않고 발행자에게
 * 전파되어 가입 전체를 롤백한다(E5) — 사용자는 있는데 개인 워크스페이스가 없는 상태가 생기지 않는다(FR-001 "같은 트랜잭션").
 * '사용자당 PERSONAL 최대 1개'·'PERSONAL 구성원 = OWNER 1명'은 DB 도 강제한다(부분 유니크·CHECK — D-041 P-05).
 */
@Component
public class PersonalWorkspaceInitializer {

    private final UserQueryService users;
    private final WorkspaceRepository workspaces;
    private final WorkspaceMemberRepository members;
    private final ApplicationEventPublisher events;
    private final IdGenerator idGenerator;
    private final Clock clock;

    public PersonalWorkspaceInitializer(UserQueryService users, WorkspaceRepository workspaces,
            WorkspaceMemberRepository members, ApplicationEventPublisher events, IdGenerator idGenerator, Clock clock) {
        this.users = users;
        this.workspaces = workspaces;
        this.members = members;
        this.events = events;
        this.idGenerator = idGenerator;
        this.clock = clock;
    }

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void onUserRegistered(UserRegistered event) {
        UserSummary owner = users.findById(event.userId()).orElseThrow(
                () -> new IllegalStateException("가입 트랜잭션 안에서 사용자를 찾지 못했다: " + event.userId()));
        Instant now = clock.instant();
        Workspace workspace = new Workspace(idGenerator.newId(), WorkspaceType.PERSONAL,
                WorkspacePolicies.personalWorkspaceName(owner.language()), null, null, null, owner.id(), 0, now, now);
        workspaces.insert(workspace);
        members.insert(new WorkspaceMember(workspace.id(), owner.id(), WorkspaceType.PERSONAL, WorkspaceRole.OWNER, 0,
                now, now));
        events.publishEvent(new WorkspaceCreated(workspace.id(), WorkspaceType.PERSONAL, owner.id()));
    }
}
