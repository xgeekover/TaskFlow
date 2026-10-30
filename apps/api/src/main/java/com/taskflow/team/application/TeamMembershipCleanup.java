package com.taskflow.team.application;

import com.taskflow.team.application.port.TeamMemberRepository;
import com.taskflow.workspace.application.event.WorkspaceMemberRemoving;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 워크스페이스 구성원 제거 연쇄의 team 단계 (overview §4.3·§4.4 T4, FR-008): {@link WorkspaceMemberRemoving} → 그 워크스페이스의
 * 모든 팀에서 그 사람을 뺀다 — {@code fk_team_members__workspace_members}(RESTRICT) 때문에 워크스페이스 멤버십보다 먼저.
 * 발행자 트랜잭션에 동기로 합류한다(AR-11) — 이 단계나 다른 리스너가 실패하면 제거 전체가 롤백된다. project 의 리스너와 독립이다.
 */
@Component
public class TeamMembershipCleanup {

    private final TeamMemberRepository members;

    public TeamMembershipCleanup(TeamMemberRepository members) {
        this.members = members;
    }

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void onWorkspaceMemberRemoving(WorkspaceMemberRemoving event) {
        members.deleteAllInWorkspace(event.workspaceId(), event.userId());
    }
}
