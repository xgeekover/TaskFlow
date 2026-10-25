package com.taskflow.shared.application;

import java.io.Serializable;
import java.security.Principal;
import java.util.Objects;
import java.util.UUID;

/**
 * 세션에 저장되는 인증 주체 — 사용자 ID 하나뿐이다(ADR-005 §3.1, D-044).
 *
 * <ul>
 *   <li>{@link Principal#getName()} 이 사용자 ID 문자열이다. Spring Security 의 {@code Authentication.getName()} 이 이 값을
 *       돌려주고, Spring Session 이 그것을 {@code SPRING_SESSION.PRINCIPAL_NAME} 색인에 넣는다 → "그 사용자의 모든 세션
 *       무효화"의 키가 이메일 변경과 무관하고 세션 테이블에 개인정보가 남지 않는다.</li>
 *   <li>세션 속성은 Java 직렬화로 저장된다. <b>필드를 추가하거나 이름을 바꾸지 않는다</b> — 배포 뒤 기존 세션을 역직렬화하지
 *       못한다(바꿔야 하면 배포 때 모든 세션을 무효화한다 — ADR-005 §6). record 의 직렬화는 정규 생성자를 거친다.</li>
 * </ul>
 * presentation 이 이 값에서 행위자 ID 를 꺼내 application 에 명시적으로 넘긴다(overview §6 — application 에는 "현재 사용자"
 * 조회 포트가 없다).
 */
public record AuthenticatedUser(UUID userId) implements Principal, Serializable {

    public AuthenticatedUser {
        Objects.requireNonNull(userId, "userId");
    }

    @Override
    public String getName() {
        return userId.toString();
    }
}
