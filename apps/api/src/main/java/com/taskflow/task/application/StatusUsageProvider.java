package com.taskflow.task.application;

import com.taskflow.task.application.port.TaskQueryRepository;
import com.taskflow.workflow.application.spi.StatusUsageLookup;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * 상향 조회 SPI {@link StatusUsageLookup} 의 구현(정확히 하나 — overview §3.3 T12) → 계약 {@code WorkflowStatus.taskCount}: 그
 * 상태의 보관되지 않은 Task 수. AR-15a: workflow 를 {@code spi} 패키지 밖으로 되부르지 않는다.
 */
@Component
public class StatusUsageProvider implements StatusUsageLookup {

    private final TaskQueryRepository queries;

    public StatusUsageProvider(TaskQueryRepository queries) {
        this.queries = queries;
    }

    @Override
    public Map<UUID, Integer> activeTaskCountsByStatus(UUID projectId) {
        return queries.activeTaskCountsByStatus(projectId);
    }
}
