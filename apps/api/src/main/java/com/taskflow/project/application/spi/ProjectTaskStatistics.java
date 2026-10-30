package com.taskflow.project.application.spi;

import java.time.LocalDate;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/**
 * 상향 조회 SPI — 계약 {@code Project.taskCounts} (overview §3.3 T11·§4.2 E8, AR-15). project 응답이 상위 모듈(task)의 데이터를
 * 필요로 하므로 project 가 인터페이스를 정의하고 <b>task 모듈이 구현한다</b>(P3-T02 — Spring 빈 정확히 하나).
 *
 * <p>구현 규칙(AR-15a·b): 조회만(쓰기·이벤트 발행 금지), 호출자 트랜잭션 안에서 실행, 구현 클래스는 project 를 이 {@code spi}
 * 패키지·{@code project.domain} 밖으로 되부르지 않는다(실행 시 재귀 방지). 자기 테이블({@code tasks} — 상태 카테고리 사본
 * {@code status_category} 포함)과 자기 하위 모듈만 읽는다.
 *
 * <p>구현이 없으면(P3-T02 이전) project 는 모든 프로젝트를 "Task 없음"(전부 0, {@code progress = null})으로 응답한다.
 */
public interface ProjectTaskStatistics {

    /**
     * 프로젝트별 <b>보관되지 않은</b> Task 집계(계약 {@code TaskCounts} — 보관된 Task 는 세지 않는다, D-018).
     *
     * @param projectIds 집계할 프로젝트(한 번에 묶어서 — N+1 금지). 호출자가 접근 권한을 이미 확인했다.
     * @param today      요청한 사용자의 시간대 기준 "오늘"(D-007) — {@code overdue}: {@code dueDate < today},
     *                   {@code dueSoon}: {@code today ≤ dueDate ≤ today + dueSoonDays}(기본 3, 서버 설정 — D-026a). 둘 다
     *                   DONE·CANCELLED 카테고리는 제외하고, 동시에 참이 되지 않는다.
     * @return 프로젝트 ID → 집계. Task 가 없는 프로젝트는 빠져도 된다(호출자가 0 으로 본다).
     */
    Map<UUID, ProjectTaskCounts> countsByProject(Collection<UUID> projectIds, LocalDate today);
}
