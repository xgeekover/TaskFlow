package com.taskflow.workspace.domain;

import com.taskflow.identity.domain.Language;

/** 워크스페이스 규칙 상수 — 개수 상한(D-048 A-23·D-049)과 PERSONAL 워크스페이스 기본 이름. */
public final class WorkspacePolicies {

    /** 사용자당 소속 워크스페이스(PERSONAL 포함) — {@code createWorkspace}(생성자)·{@code addWorkspaceMember}(추가되는 사용자). */
    public static final int MAX_WORKSPACES_PER_USER = 100;
    /** 워크스페이스 구성원 — {@code addWorkspaceMember}. */
    public static final int MAX_MEMBERS_PER_WORKSPACE = 1_000;

    private WorkspacePolicies() {
    }

    /**
     * 가입 때 만드는 PERSONAL 워크스페이스의 이름 — 가입 언어로(D-043). UI 는 {@code type} 을 보고 번역된 이름을 따로 보여 줘도
     * 된다(계약 {@code Workspace.name}).
     */
    public static String personalWorkspaceName(Language language) {
        return switch (language) {
            case KO -> "개인 워크스페이스";
            case EN -> "Personal workspace";
        };
    }
}
