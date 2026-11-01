package com.taskflow.task.presentation.rest;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.project.application.ProjectViews.TaskCountsView;
import com.taskflow.project.application.spi.ProjectTaskCounts;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.contract.ContractValidator;
import com.taskflow.task.application.TaskViews.TimelineMilestoneView;
import com.taskflow.task.application.TaskViews.TimelineView;
import com.taskflow.task.presentation.rest.TaskViewResponses.TimelineResponse;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.json.JsonMapper;

/**
 * 타임라인 마일스톤 응답 모양의 계약 대조 — 앱의 {@link JsonMapper}(응답과 같은 설정)로 항목이 있는 타임라인(진행률 0.5·null, 상태 두
 * 가지)을 직렬화해 계약 {@code Timeline} 스키마({@code Milestone} — {@code taskCounts} 포함)로 검증한다. 배선(P5-T02 2단계) 뒤에는 실제
 * 응답도 응답 검증 게이트를 지나지만({@code task.TaskMilestoneWiringIntegrationTest} 등), 이 테스트는 검증기가 항목을 실제로 본다는 것
 * (잘못된 상태 코드 → 위반)까지 고정한다.
 */
class TaskViewResponsesContractTest extends IntegrationTest {

    @Autowired
    JsonMapper jsonMapper;

    @Test
    void aTimelineWithMilestonesMatchesTheContract() {
        UUID project = UUID.fromString("0192f1a0-5b7c-7e3a-9c41-3d2f8b6a1e20");
        Instant at = Instant.parse("2026-10-25T03:00:00.123456Z");
        TimelineMilestoneView open = new TimelineMilestoneView(UUID.fromString("0192f1a0-6c2d-7b11-8e55-9a0b1c2d3e4f"),
                project, "베타 출시", null, LocalDate.of(2026, 11, 30), "OPEN",
                TaskCountsView.of(new ProjectTaskCounts(1, 1, 2, 1, 1, 0)), null, 0, at, at);
        TimelineMilestoneView empty = new TimelineMilestoneView(UUID.fromString("0192f1a0-6c2d-7b11-8e55-9a0b1c2d3e50"),
                project, "정식 출시", "설명", LocalDate.of(2026, 12, 31), "COMPLETED", TaskCountsView.of(ProjectTaskCounts.NONE),
                null, 3, at, at);
        TimelineView view = new TimelineView(project, LocalDate.of(2026, 10, 25), List.of(), List.of(),
                List.of(open, empty), List.of(), false);

        String json = jsonMapper.writeValueAsString(TimelineResponse.from(view));
        assertThat(ContractValidator.shared().schemaViolations("Timeline", json)).as(json).isEmpty();
        assertThat(json).contains("\"progress\":0.5").contains("\"progress\":null").contains("\"archived\":false");
        assertThat(ContractValidator.shared().schemaViolations("Timeline", json.replace("\"OPEN\"", "\"DONE\"")))
                .as("검증이 실제로 항목을 본다(잘못된 상태 코드)").isNotEmpty();
    }
}
