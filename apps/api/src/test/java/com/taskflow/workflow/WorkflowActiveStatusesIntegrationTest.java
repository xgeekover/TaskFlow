package com.taskflow.workflow;

import static com.taskflow.support.api.WorkflowApi.archiveStatus;
import static com.taskflow.support.api.WorkflowApi.createStatus;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.SqlStatementCounter;
import com.taskflow.support.SqlStatementCounter.Measured;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.workflow.application.WorkflowQueryService;
import com.taskflow.workflow.application.WorkflowViews.StatusRef;
import com.taskflow.workflow.application.WorkflowViews.WorkflowStatusView;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

/**
 * workflow 공개 API {@code WorkflowQueryService.activeStatuses} (P8-T08 ③, D-090) — {@code list(actor, project, false)} 와 같은 상태·같은
 * 순서·같은 접근 판정을 <b>상태별 Task 수 없이</b> 준다(프로젝트 대시보드가 수를 두 번 세지 않게). 기존 {@code list} 는 그대로다.
 */
class WorkflowActiveStatusesIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    WorkflowQueryService workflow;

    @Test
    void givesListsActiveStatusesInTheSameOrderAndRunsOnlyTheStatusStatementsOfList() throws Exception {
        ProjectWorld world = ProjectWorld.create(new TestApi(mockMvc), "wfactive");
        String added = createStatus(world.manager1(), world.p1(), "IN_PROGRESS", "추가한 상태");
        String archived = createStatus(world.manager1(), world.p1(), "DONE", "보관할 상태");
        archiveStatus(world.manager1(), world.p1(), archived, null).expectStatus(200);
        TaskApi.createTask(world.pmember1(), world.p1(), "세어질 Task");
        UUID project = world.p1Id();
        UUID viewer = world.viewer1().id();

        Measured<List<WorkflowStatusView>> listed = SqlStatementCounter.measure(() -> workflow.list(viewer, project,
                false));
        Measured<List<StatusRef>> active = SqlStatementCounter.measure(() -> workflow.activeStatuses(viewer, project));

        assertThat(active.result()).extracting(StatusRef::id, StatusRef::projectId, StatusRef::category,
                StatusRef::nameKo, StatusRef::nameEn, StatusRef::color)
                .as("list(…, false) 와 같은 상태·같은 순서·같은 표시 값")
                .containsExactlyElementsOf(listed.result().stream().map(status -> tuple(status.id(), status.projectId(),
                        status.category(), status.nameKo(), status.nameEn(), status.color())).toList());
        assertThat(active.result()).extracting(StatusRef::id).as("활성만 — 보관한 상태는 없다")
                .hasSize(5).contains(UUID.fromString(added)).doesNotContain(UUID.fromString(archived));
        assertThat(listed.result()).as("전제: list 는 이 프로젝트의 Task 를 센다")
                .anySatisfy(status -> assertThat(status.taskCount()).isEqualTo(1));

        assertThat(active.statements()).as("Task 를 읽지 않는다%n%s", active.statements())
                .noneMatch(sql -> sql.contains("FROM tasks"));
        List<String> listWithoutCount = new ArrayList<>(listed.statements());
        assertThat(listWithoutCount.removeIf(sql -> sql.contains("AS task_count FROM tasks")))
                .as("전제: list 는 상태별 수 문장을 실행한다%n%s", listed.statements()).isTrue();
        assertThat(active.statements()).as("list 의 문장에서 상태별 수 문장 하나만 빠진다%nlist: %s%nactiveStatuses: %s",
                listed.statements(), active.statements()).containsExactlyElementsOf(listWithoutCount);
    }

    @Test
    void cannotReadStatusesOfAProjectTheActorCannotRead() {
        ProjectWorld world = ProjectWorld.create(new TestApi(mockMvc), "wfactive404");
        for (Map.Entry<String, Runnable> call : Map.<String, Runnable>of(
                "다른 워크스페이스 사용자", () -> workflow.activeStatuses(world.outsider().id(), world.p1Id()),
                "프로젝트 구성원이 아닌 워크스페이스 구성원", () -> workflow.activeStatuses(world.wsmember2().id(), world.p1Id()),
                "없는 프로젝트", () -> workflow.activeStatuses(world.manager1().id(), UUID.randomUUID())).entrySet()) {
            assertThatThrownBy(call.getValue()::run).as(call.getKey()).isInstanceOfSatisfying(DomainException.class,
                    e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));
        }
    }
}
