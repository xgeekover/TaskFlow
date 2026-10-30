package com.taskflow.team.domain;

/** 팀 규칙 상수 — 개수 상한(D-048 A-23). 팀은 삭제·보관하지 않으므로 모든 팀이 센다(D-044). */
public final class TeamPolicies {

    /** 워크스페이스당 팀 — {@code createTeam}(넘으면 422 {@code LIMIT_EXCEEDED}). 페이지 없는 {@code listTeams} 의 크기를 묶는다. */
    public static final int MAX_TEAMS_PER_WORKSPACE = 200;

    private TeamPolicies() {
    }
}
