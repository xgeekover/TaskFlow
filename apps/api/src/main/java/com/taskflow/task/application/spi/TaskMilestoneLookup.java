package com.taskflow.task.application.spi;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 상향 조회 SPI — 계약 {@code TaskSummary.milestone}, {@code Timeline.milestones}, Task 조회({@code listTasks}·{@code getBoard}·
 * {@code getTimeline})의 {@code milestoneId} 필터 (overview §3.3 T9·§4.2 E8, D-064, AR-15). task 는 milestone 의 테이블을 읽지
 * 않는다(R1 — milestone → task 가 허용 방향이라 milestone 이 상위 모듈) — task 가 이 인터페이스를 정의하고 <b>milestone 모듈이
 * 구현한다</b>(Spring 빈 정확히 하나 — {@code milestone.application.TaskMilestoneLookupProvider}).
 *
 * <p>구현 규칙(E8 ①~⑤): 조회만(쓰기·이벤트 발행 금지), ID 묶음 단위(N+1 금지), 호출자 트랜잭션 안에서 실행, 구현은 task 를 이
 * {@code spi} 패키지·{@code task.domain} 밖으로 되부르지 않는다(AR-15a — 집계 {@code Milestone.taskCounts} 를 SPI 가 내지 않는 이유: 세는
 * 것은 task 의 일이다, D-064), 이 패키지에는 인터페이스와 record 만(AR-15b).
 *
 * <p>권한: 호출자(task)가 프로젝트 접근을 이미 확인했다. 구현은 받은 ID 를 그대로 믿지 않는다 — 프로젝트 범위 메서드는 그 프로젝트의
 * 행만 돌려준다(다른 프로젝트의 마일스톤 ID 로 걸러도 빈 결과 — 존재를 드러내지 않는다, README §3).
 */
public interface TaskMilestoneLookup {

    /**
     * Task 마다 연결된 마일스톤 — {@code TaskSummary.milestone}. <b>보관된 마일스톤도 포함한다</b>(연결은 보관 뒤에도 유지되고 그대로
     * 보인다 — FR-123·D-064). 보관된 Task 의 연결도 돌려준다(보관 여부는 Task 의 일이다).
     *
     * @param taskIds 묶어서 묻는 Task ID(여러 프로젝트가 섞여도 된다). 비면 빈 결과
     * @return Task ID → 연결된 마일스톤. 연결이 없는 Task 는 빠진다
     */
    Map<UUID, TaskMilestoneRef> milestonesByTaskIds(Collection<UUID> taskIds);

    /**
     * 그 프로젝트의 그 마일스톤에 연결된 Task ID — {@code milestoneId} 필터(D-064: SPI 가 돌려준 Task ID 집합으로 거른다). 마일스톤이
     * 보관됐어도 연결은 그대로 돌려준다. 보관된 Task 의 ID 도 들어 있다(조회의 보관 필터는 호출자가 건다).
     *
     * @return 없는 마일스톤·다른 프로젝트의 마일스톤이면 빈 집합(존재를 드러내지 않는다)
     */
    Set<UUID> linkedTaskIds(UUID projectId, UUID milestoneId);

    /**
     * 그 프로젝트의 <b>보관되지 않은</b> 마일스톤 — {@code Timeline.milestones}(계약: {@code dueDate} → {@code id} 순, 프로젝트당 최대 500
     * — D-048 A-23). 마일스톤마다 연결된 Task ID 가 함께 온다(보관된 Task 포함 — {@code taskCounts} 는 task 가 그 ID 로 센다, D-064).
     */
    List<TaskMilestoneSnapshot> activeMilestones(UUID projectId);
}
