package com.taskflow.task.application.spi;

import java.util.Objects;
import java.util.UUID;

/**
 * {@link TaskMilestoneLookup#milestonesByTaskIds} 의 결과 — 계약 {@code MilestoneRef}({@code {id, name}}, {@code TaskSummary.milestone}).
 * 보관된 마일스톤이어도 같은 모양이다(계약 {@code MilestoneRef} 에 보관 여부가 없다).
 */
public record TaskMilestoneRef(UUID id, String name) {

    public TaskMilestoneRef {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(name, "name");
    }
}
