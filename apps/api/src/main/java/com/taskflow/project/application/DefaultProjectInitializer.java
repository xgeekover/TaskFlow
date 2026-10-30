package com.taskflow.project.application;

import com.taskflow.identity.application.UserQueryService;
import com.taskflow.identity.application.UserSummary;
import com.taskflow.project.application.ProjectCreator.ProjectDraft;
import com.taskflow.project.domain.ProjectPolicies;
import com.taskflow.project.domain.ProjectStatus;
import com.taskflow.workspace.application.event.WorkspaceCreated;
import com.taskflow.workspace.domain.WorkspaceType;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 가입 연쇄의 project 단계 (overview §4.3·§4.4 T1, D-053 — Phase 3 에서 완성): {@link WorkspaceCreated}({@code PERSONAL}) →
 * 기본 프로젝트("내 할 일"/"My Tasks" — 소유자의 가입 언어, FR-328) + 소유자를 명시적 MANAGER 로 → {@code ProjectCreated}(→ workflow
 * 기본 상태 4종). TEAM 워크스페이스 생성에는 반응하지 않는다.
 *
 * <p>가입 트랜잭션에 동기로 합류한다({@code MANDATORY} — AR-11). 예외는 감싸지 않고 전파되어 가입 전체를 롤백한다(E5, FR-001 "가입과
 * 같은 트랜잭션") — 사용자·워크스페이스는 있는데 기본 프로젝트·상태가 없는 상태가 생기지 않는다.
 */
@Component
public class DefaultProjectInitializer {

    private final UserQueryService users;
    private final ProjectCreator creator;

    public DefaultProjectInitializer(UserQueryService users, ProjectCreator creator) {
        this.users = users;
        this.creator = creator;
    }

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void onWorkspaceCreated(WorkspaceCreated event) {
        if (event.type() != WorkspaceType.PERSONAL) {
            return;
        }
        UserSummary owner = users.findById(event.ownerId()).orElseThrow(
                () -> new IllegalStateException("가입 트랜잭션 안에서 사용자를 찾지 못했다: " + event.ownerId()));
        creator.create(owner.id(), new ProjectDraft(event.workspaceId(),
                ProjectPolicies.defaultProjectName(owner.language()), null, null, ProjectStatus.DEFAULT, null, null));
    }
}
