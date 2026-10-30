package com.taskflow.team.application.port;

import com.taskflow.team.application.TeamViews.TeamView;
import com.taskflow.team.domain.Team;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;

/** {@code teams} 영속성 포트. */
public interface TeamRepository {

    void insert(Team team);

    Optional<Team> findById(UUID id);

    /** 그 워크스페이스의 팀 수(보관 개념 없음 — 모든 팀, D-044). */
    int countInWorkspace(UUID workspaceId);

    /** 이름·설명을 {@code version} 조건으로 바꾸고 version 을 1 올린다. 0행이면 false. */
    boolean update(UUID id, String name, String description, long expectedVersion, Instant updatedAt);

    OptionalLong findVersion(UUID id);

    Optional<TeamView> findView(UUID id);

    /** 그 워크스페이스의 팀 — 이름 오름차순 → {@code id}(계약 {@code listTeams}). */
    List<TeamView> listInWorkspace(UUID workspaceId);
}
