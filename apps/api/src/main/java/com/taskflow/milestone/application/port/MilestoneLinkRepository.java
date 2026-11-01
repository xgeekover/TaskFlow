package com.taskflow.milestone.application.port;

import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * {@code milestone_tasks} 영속성 포트 (스키마 명세 §2.31) — 마일스톤 ↔ Task 연결, Task 당 1개(기본 키 {@code task_id} — D-023). 잠그지
 * 않는다: 같은 Task 의 연결·해제는 호출자가 그 Task 행을 {@code FOR UPDATE} 로 쥔 뒤에 읽고 쓰므로 직렬화된다(D-064). 읽기는 READ
 * COMMITTED 의 최신 커밋을 본다(D-042).
 */
public interface MilestoneLinkRepository {

    /**
     * 연결을 넣는다. 그 Task 에 이미 연결이 있으면(기본 키 위반 — 잠금을 거치지 않은 경쟁의 최후 방어선) 409
     * {@code TASK_ALREADY_IN_MILESTONE}(D-064 — 500 이 아니다).
     *
     * @throws com.taskflow.shared.domain.DomainException 409 {@code TASK_ALREADY_IN_MILESTONE}
     */
    void insert(UUID projectId, UUID milestoneId, UUID taskId, Instant createdAt);

    /** 그 마일스톤의 그 Task 연결을 지운다. 지웠으면 true. */
    boolean delete(UUID projectId, UUID milestoneId, UUID taskId);

    /** 그 프로젝트에서 그 Task 들이 연결된 마일스톤 — Task ID → 마일스톤 ID. 연결이 없는 Task 는 빠진다. */
    Map<UUID, UUID> milestoneIdsOfTasks(UUID projectId, Collection<UUID> taskIds);

    /** 그 프로젝트의 그 마일스톤에 연결된 Task ID({@code task_id} 순). 다른 프로젝트의 마일스톤이면 빈 집합. */
    Set<UUID> taskIdsOf(UUID projectId, UUID milestoneId);

    /** 그 프로젝트의 마일스톤들에 연결된 Task ID — 마일스톤 ID → Task ID({@code task_id} 순). 연결이 없는 마일스톤은 빠진다. */
    Map<UUID, Set<UUID>> taskIdsByMilestone(UUID projectId, Collection<UUID> milestoneIds);

    /**
     * Task 마다 연결된 마일스톤의 ID·이름(보관된 마일스톤 포함) — 상향 조회 SPI {@code TaskMilestoneLookup} 용. 자기 두 테이블만
     * 조인한다. 연결이 없는 Task 는 빠진다.
     */
    Map<UUID, LinkedMilestone> milestonesOfTasks(Collection<UUID> taskIds);

    /** 연결된 마일스톤의 요약. */
    record LinkedMilestone(UUID id, String name) {
    }
}
