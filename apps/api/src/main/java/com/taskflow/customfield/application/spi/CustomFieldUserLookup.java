package com.taskflow.customfield.application.spi;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/**
 * 조회 SPI — USER 필드 값의 표시 이름(계약 {@code UserCustomFieldValue.user}, 활동 이력 스냅샷의 {@code display}). customfield 는
 * 사용자 이름을 가진 identity 에 의존할 수 없으므로(AR-07 — customfield → project·shared 만) 인터페이스를 정의하고 <b>task 모듈이
 * 구현한다</b>(Spring 빈 정확히 하나). USER 값의 사용자는 항상 프로젝트의 명시적 구성원이다(복합 FK).
 *
 * <p>구현 규칙(AR-15a·b): 조회만, 호출자 트랜잭션 안에서, 구현 클래스는 customfield 를 이 {@code spi}·{@code customfield.domain}
 * 밖으로 되부르지 않는다.
 */
public interface CustomFieldUserLookup {

    /**
     * 사용자 표시 이름 — 한 번의 조회로(N+1 금지).
     *
     * @return 사용자 ID → 표시 이름. 없는 사용자는 빠진다
     */
    Map<UUID, String> displayNames(Collection<UUID> userIds);
}
