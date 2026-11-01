package com.taskflow.milestone.application.port;

import com.taskflow.milestone.domain.Milestone;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * {@code milestones} 영속성 포트 (스키마 명세 §2.30). 잠금은 호출자 트랜잭션이 끝날 때까지 남는다 — 순서 projects → 마일스톤 행 →
 * Task 행(ADR-011 §3.4·D-064). 마일스톤 행을 잠그는 문장은 기본 키로 그 행만 읽는다(§3.4 ④).
 */
public interface MilestoneRepository {

    void insert(Milestone milestone);

    /** 그 마일스톤의 프로젝트 — 잠그지 않는다({@code project_id} 는 불변). 없으면 비어 있다. */
    Optional<UUID> findProjectId(UUID milestoneId);

    /** 그 프로젝트의 마일스톤 행을 {@code FOR UPDATE} 로 잠그고 읽는다(보관 여부 무관). 없거나 다른 프로젝트면 비어 있다. */
    Optional<Milestone> lockById(UUID projectId, UUID milestoneId);

    /**
     * 그 프로젝트의 마일스톤 — {@code archived} 가 false 면 보관되지 않은 것만, true 면 보관된 것만(계약 {@code listMilestones}).
     * 순서: {@code dueDate} 오름차순 → {@code id}(README §4).
     */
    List<Milestone> list(UUID projectId, boolean archived);

    /** 그 프로젝트의 보관되지 않은 마일스톤 수(활성 500 상한 — 호출자가 프로젝트 행을 배타 잠금한 뒤 센다). */
    int countActive(UUID projectId);

    /**
     * 이름·설명·목표일·상태·보관 시각을 {@code milestone} 의 값으로 바꾸고 {@code version} 을 1 올린다 — {@code WHERE id = ? AND
     * version = ?}(D-009). 0행이면 false.
     */
    boolean update(Milestone milestone, long expectedVersion, Instant updatedAt);
}
