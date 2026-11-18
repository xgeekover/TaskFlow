package com.taskflow.identity.application;

/**
 * 레이트 리밋 키 11종 (D-031·D-044·D-047·D-013a·D-093, 계약 README §1.3). 카운터 키 = {@code <code>:<대상>}.
 *
 * <p>계정 키(로그인·재설정)의 대상은 <b>정규화한 제출 이메일</b>이다 — 가입 여부와 무관하게 센다(D-049: 429 가 나오는 시점으로
 * 가입 여부가 드러나지 않게, 대소문자·공백만 바꾼 우회도 같은 카운터). IP 키의 대상은 컨테이너가 정한 클라이언트 IP
 * ({@code getRemoteAddr()} — prod 는 신뢰 프록시({@code TASKFLOW_TRUSTED_PROXIES})에서 온 연결일 때만 Tomcat {@code RemoteIpValve} 가
 * {@code X-Forwarded-For} 로 정한다, 그 밖에는 소켓 상대 주소 — P8-T25).
 *
 * <p>쓰기 키 넷({@code *:user} — D-093, P8-T02)의 대상은 <b>요청한 사용자 ID</b> 다. 다른 모듈의 쓰기 서비스가
 * {@link RateLimiter#acquireForWrite} 로 <b>판정 순서의 마지막</b>에 센다(다른 이유로 거절된 요청은 세지 않고, 쓰기가 롤백되면 되돌린다).
 * 올리기 키는 Task 첨부·댓글 첨부 두 오퍼레이션이 함께 쓴다.
 */
public enum RateLimitKey {
    LOGIN_IP("login:ip"),
    LOGIN_ACCOUNT("login:account"),
    REGISTER_IP("register:ip"),
    RESET_IP("reset:ip"),
    RESET_ACCOUNT("reset:account"),
    PASSWORD_CHANGE_ACCOUNT("password-change:account"),
    MEMBER_ADD_ACTOR("member-add:actor"),
    COMMENT_CREATE_USER("comment-create:user"),
    ATTACHMENT_UPLOAD_USER("attachment-upload:user"),
    TASK_CREATE_USER("task-create:user"),
    PROJECT_CREATE_USER("project-create:user");

    private final String code;

    RateLimitKey(String code) {
        this.code = code;
    }

    /** 결정 로그·계약이 쓰는 키 이름. */
    public String code() {
        return code;
    }
}
