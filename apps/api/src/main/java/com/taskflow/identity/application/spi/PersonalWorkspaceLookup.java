package com.taskflow.identity.application.spi;

import java.util.Optional;
import java.util.UUID;

/**
 * 상향 조회 SPI (overview §3.3·§4.2 E8): identity 응답({@code CurrentUser.personalWorkspaceId})에 필요한 workspace 의 데이터.
 * identity 가 정의하고 {@code workspace.application} 이 구현한다 — 컴파일 의존은 workspace → identity 그대로라 순환이 없다.
 * 조회만(쓰기·이벤트 발행 금지), 호출자 트랜잭션 안에서, 구현은 identity 를 spi 밖으로 되부르지 않는다(AR-15a).
 */
public interface PersonalWorkspaceLookup {

    /** 그 사용자의 PERSONAL 워크스페이스 ID(가입 트랜잭션이 만든다 — 사용자당 정확히 1개). */
    Optional<UUID> personalWorkspaceIdOf(UUID userId);
}
