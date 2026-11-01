package com.taskflow.task.application.port;

import com.taskflow.workflow.domain.StatusCategory;
import java.time.LocalDate;
import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Task ID 묶음 집계용 영속성 포트 ({@code TaskMilestoneStatistics} — 계약 {@code TaskCounts}, D-064). 잠그지 않는다(조회만).
 *
 * <p>판정식은 {@code TaskQueryRepository.countsByProject}(계약 {@code Project.taskCounts})와 같다: 보관되지 않은 Task 만, 카테고리는
 * Task 의 상태 카테고리 사본({@code status_category}), 지연 = {@code NOT_STARTED·IN_PROGRESS AND due_date < today}, 마감 임박 =
 * {@code NOT_STARTED·IN_PROGRESS AND due_date BETWEEN today AND dueSoonUntil}. (P5-T02 2단계에서 한 곳으로 합칠 수 있으면 합친다.)
 */
public interface TaskMilestoneCountRepository {

    /**
     * 그 프로젝트의 <b>보관되지 않은</b> Task 중 {@code taskIds} 에 있는 것의 집계 재료. 다른 프로젝트의 Task·없는 ID·보관된 Task 는
     * 빠진다(세지 않는다).
     *
     * @return Task ID → 카테고리·지연·임박
     */
    Map<UUID, CountFlags> countFlags(UUID projectId, Collection<UUID> taskIds, LocalDate today,
            LocalDate dueSoonUntil);

    /** Task 하나의 집계 재료 — {@code overdue}·{@code dueSoon} 은 동시에 참이 되지 않는다(경계가 겹치지 않는다). */
    record CountFlags(StatusCategory category, boolean overdue, boolean dueSoon) {

        public CountFlags {
            Objects.requireNonNull(category, "category");
        }
    }
}
