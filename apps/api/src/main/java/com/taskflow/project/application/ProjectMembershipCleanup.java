package com.taskflow.project.application;

import com.taskflow.workspace.application.event.WorkspaceMemberRemoving;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 워크스페이스 구성원 제거 연쇄의 project 단계 (overview §4.3·§4.4 T4, FR-008): {@link WorkspaceMemberRemoving} → 그 워크스페이스의
 * 모든 프로젝트(보관 포함)에서 구성원 제거 절차({@link ProjectMemberService#removeFromWorkspace}) — 프로젝트마다
 * {@code ProjectMemberRemoving} 연쇄(task 정리), 소유자면 422 로 전체 거부. 발행자 트랜잭션에 동기로 합류한다(AR-11). team 의
 * 리스너와 독립이다.
 */
@Component
public class ProjectMembershipCleanup {

    private final ProjectMemberService members;

    public ProjectMembershipCleanup(ProjectMemberService members) {
        this.members = members;
    }

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void onWorkspaceMemberRemoving(WorkspaceMemberRemoving event) {
        members.removeFromWorkspace(event.workspaceId(), event.userId(), event.actorId());
    }
}
