package com.taskflow.workspace.domain;

/**
 * 계약 {@code WorkspaceType}: {@code PERSONAL} = 가입 때 자동으로 만들어지는 1인 워크스페이스(구성원 추가·역할 변경·제거 불가 —
 * DB 도 강제, D-041 P-05), {@code TEAM} = 협업 워크스페이스(D-013). 만든 뒤 바뀌지 않는다.
 */
public enum WorkspaceType {
    PERSONAL,
    TEAM
}
