package com.taskflow.team.application;

import com.taskflow.team.application.port.TeamMemberRepository;
import com.taskflow.team.application.port.TeamRepository;
import com.taskflow.team.domain.Team;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 팀 조회 — team 의 공개 application API(project 가 쓴다: 프로젝트의 팀 검증 {@code TEAM_NOT_IN_WORKSPACE}, 팀 일괄 추가).
 * 권한 판정을 하지 않는다 — 호출자가 이미 프로젝트·워크스페이스 권한을 확인한 뒤에 쓴다.
 */
@Service
public class TeamQueryService {

    private final TeamRepository teams;
    private final TeamMemberRepository members;

    public TeamQueryService(TeamRepository teams, TeamMemberRepository members) {
        this.teams = teams;
        this.members = members;
    }

    /** 그 팀이 속한 워크스페이스(팀이 없으면 비어 있음). */
    @Transactional(readOnly = true)
    public Optional<UUID> workspaceIdOf(UUID teamId) {
        return teams.findById(teamId).map(Team::workspaceId);
    }

    /** 팀이 그 워크스페이스에 있는가 — 없는 팀도 false(계약 {@code TEAM_NOT_IN_WORKSPACE} 는 둘을 구분하지 않는다). */
    @Transactional(readOnly = true)
    public boolean belongsTo(UUID teamId, UUID workspaceId) {
        return workspaceIdOf(teamId).filter(workspaceId::equals).isPresent();
    }

    /** 팀 구성원 ID(사용자 {@code id} 오름차순) — 팀 구성원은 그 워크스페이스의 구성원이다(FK). */
    @Transactional(readOnly = true)
    public List<UUID> memberIds(UUID teamId) {
        return members.memberIds(teamId);
    }
}
