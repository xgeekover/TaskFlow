package com.taskflow.workflow.application.spi;

import java.util.Map;
import java.util.UUID;

/**
 * 상향 조회 SPI — 계약 {@code WorkflowStatus.taskCount} (overview §3.3 T12·§4.2 E8, AR-15). workflow 응답이 상위 모듈(task)의
 * 데이터를 필요로 하므로 workflow 가 인터페이스를 정의하고 <b>task 모듈이 구현한다</b>(P3-T02 — Spring 빈 정확히 하나).
 *
 * <p>구현 규칙(AR-15a·b): 조회만, 호출자 트랜잭션 안에서, 구현 클래스는 workflow 를 이 {@code spi}·{@code workflow.domain} 밖으로
 * 되부르지 않는다. 구현이 없으면(P3-T02 이전) 모든 상태의 {@code taskCount} 는 0 이다.
 */
public interface StatusUsageLookup {

    /**
     * 그 프로젝트의 상태별 <b>보관되지 않은</b> Task 수(상태 보관 때 대체 상태 선택 안내용 — 계약 {@code taskCount}).
     *
     * @return 상태 ID → Task 수. Task 가 없는 상태는 빠져도 된다(호출자가 0 으로 본다).
     */
    Map<UUID, Integer> activeTaskCountsByStatus(UUID projectId);
}
