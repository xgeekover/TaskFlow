package com.taskflow.milestone;

import static com.taskflow.support.api.MilestoneApi.createMilestone;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.milestone.application.TaskMilestoneLookupProvider;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.SqlStatementCounter;
import com.taskflow.support.api.MilestoneApi;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.task.application.spi.TaskMilestoneLookup;
import com.taskflow.task.application.spi.TaskMilestoneRef;
import com.taskflow.task.application.spi.TaskMilestoneSnapshot;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 상향 조회 SPI {@link TaskMilestoneLookup} 의 milestone 구현 (overview §3.3 T9·§4.2 E8, D-064) — task 가 {@code TaskSummary.milestone}
 * ·{@code Timeline.milestones}·{@code milestoneId} 필터를 이것으로 채운다(배선은 {@code task.TaskMilestoneWiringIntegrationTest}). 구현은
 * 정확히 하나, ID 묶음 단위(문장 수가 묶음 크기와 무관), 보관된 마일스톤의 연결도 돌려주고(연결 유지 — FR-123), 프로젝트 범위 메서드는
 * 다른 프로젝트의 마일스톤 ID 에 빈 결과다(존재 비노출).
 */
class TaskMilestoneLookupProviderIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    TaskMilestoneLookup lookup;

    private TestApi api;

    @BeforeEach
    void setUp() {
        api = new TestApi(mockMvc);
    }

    @Test
    void theOnlyImplementationIsTheMilestoneModulesBean() {
        assertThat(lookup).isInstanceOf(TaskMilestoneLookupProvider.class);
    }

    /**
     * Task ID 묶음 → 연결된 마일스톤(이름 포함) — 보관된 마일스톤·보관된 Task 의 연결도 그대로, 연결 없는 Task·없는 ID 는 빠진다. 여러
     * 프로젝트가 섞여도 된다. 묶음 크기와 무관하게 한 문장.
     */
    @Test
    void milestonesByTaskIdsIncludesArchivedMilestones() throws Exception {
        ProjectWorld world = ProjectWorld.create(api, "msspiref");
        String open = createMilestone(world.manager1(), world.p1(), "열린 마일스톤", "2026-12-01");
        String archived = createMilestone(world.manager1(), world.p1(), "보관된 마일스톤", "2026-12-02");
        String linked = TaskApi.createTask(world.pmember1(), world.p1(), "열린 쪽");
        String inArchived = TaskApi.createTask(world.pmember1(), world.p1(), "보관된 쪽");
        String archivedTask = TaskApi.createTask(world.pmember1(), world.p1(), "보관된 Task");
        String loose = TaskApi.createTask(world.pmember1(), world.p1(), "연결 없음");
        MilestoneApi.link(world.pmember1(), open, linked, archivedTask).expectStatus(200);
        MilestoneApi.link(world.pmember1(), archived, inArchived).expectStatus(200);
        MilestoneApi.archive(world.manager1(), world.p1(), archived).expectStatus(200);
        TaskApi.archive(world.pmember1(), archivedTask).expectStatus(200);
        String other = ProjectWorld.createProject(world.manager1(), world.w1(), "다른 프로젝트");
        String otherMilestone = createMilestone(world.manager1(), other, "다른 프로젝트 마일스톤", "2026-12-03");
        String otherTask = TaskApi.createTask(world.manager1(), other, "다른 프로젝트 Task");
        MilestoneApi.link(world.manager1(), otherMilestone, otherTask).expectStatus(200);

        Map<UUID, TaskMilestoneRef> refs = lookup.milestonesByTaskIds(
                ids(linked, inArchived, archivedTask, loose, otherTask, UUID.randomUUID().toString()));
        assertThat(refs).containsOnlyKeys(ids(linked, inArchived, archivedTask, otherTask));
        assertThat(refs.get(UUID.fromString(linked))).isEqualTo(new TaskMilestoneRef(UUID.fromString(open),
                "열린 마일스톤"));
        assertThat(refs.get(UUID.fromString(inArchived))).as("보관된 마일스톤도 그대로 보인다(FR-123)")
                .isEqualTo(new TaskMilestoneRef(UUID.fromString(archived), "보관된 마일스톤"));
        assertThat(refs.get(UUID.fromString(otherTask)).id()).isEqualTo(UUID.fromString(otherMilestone));
        assertThat(lookup.milestonesByTaskIds(List.of())).isEmpty();

        List<UUID> few = ids(linked);
        List<UUID> many = IntStream.range(0, 50).mapToObj(i -> UUID.randomUUID()).toList();
        assertThat(SqlStatementCounter.measure(() -> lookup.milestonesByTaskIds(few)).count())
                .isEqualTo(SqlStatementCounter.measure(() -> lookup.milestonesByTaskIds(many)).count()).isEqualTo(1);
    }

    /** (프로젝트, 마일스톤) → 연결된 Task ID — 보관된 마일스톤·보관된 Task 포함, 다른 프로젝트의 마일스톤·없는 ID 는 빈 집합. */
    @Test
    void linkedTaskIdsAreScopedToTheProject() {
        ProjectWorld world = ProjectWorld.create(api, "msspiids");
        String milestone = createMilestone(world.manager1(), world.p1(), "대상", "2026-12-01");
        String first = TaskApi.createTask(world.pmember1(), world.p1(), "첫째");
        String second = TaskApi.createTask(world.pmember1(), world.p1(), "둘째");
        MilestoneApi.link(world.pmember1(), milestone, first, second).expectStatus(200);
        TaskApi.archive(world.pmember1(), second).expectStatus(200);
        MilestoneApi.archive(world.manager1(), world.p1(), milestone).expectStatus(200);
        String other = ProjectWorld.createProject(world.manager1(), world.w1(), "다른 프로젝트");

        assertThat(lookup.linkedTaskIds(world.p1Id(), UUID.fromString(milestone)))
                .containsExactlyInAnyOrderElementsOf(ids(first, second));
        assertThat(lookup.linkedTaskIds(UUID.fromString(other), UUID.fromString(milestone)))
                .as("다른 프로젝트 범위로는 보이지 않는다").isEmpty();
        assertThat(lookup.linkedTaskIds(world.p1Id(), UUID.randomUUID())).isEmpty();
    }

    /**
     * 프로젝트 → 보관되지 않은 마일스톤({@code dueDate} → {@code id}) + 마일스톤마다 연결 Task ID(보관 Task 포함) — {@code Timeline.milestones}
     * 표현에 필요한 필드가 그대로다(상태 코드 문자열·version·시각).
     */
    @Test
    void activeMilestonesAreOrderedAndCarryTheirTaskIds() {
        ProjectWorld world = ProjectWorld.create(api, "msspiactive");
        String late = createMilestone(world.manager1(), world.p1(), "늦음", "2027-02-01");
        String early = createMilestone(world.manager1(), world.p1(), "이름", "2026-11-15",
                Map.of("description", "설명")).json("$.id");
        String archived = createMilestone(world.manager1(), world.p1(), "보관", "2026-10-01");
        String task = TaskApi.createTask(world.pmember1(), world.p1(), "연결");
        String archivedTask = TaskApi.createTask(world.pmember1(), world.p1(), "보관 Task");
        MilestoneApi.link(world.pmember1(), early, task, archivedTask).expectStatus(200);
        TaskApi.archive(world.pmember1(), archivedTask).expectStatus(200);
        MilestoneApi.archive(world.manager1(), world.p1(), archived).expectStatus(200);
        MilestoneApi.update(world.manager1(), world.p1(), late, Map.of("status", "COMPLETED")).expectStatus(200);

        List<TaskMilestoneSnapshot> active = lookup.activeMilestones(world.p1Id());
        assertThat(active).extracting(TaskMilestoneSnapshot::id).containsExactlyElementsOf(ids(early, late));
        TaskMilestoneSnapshot first = active.getFirst();
        assertThat(first.projectId()).isEqualTo(world.p1Id());
        assertThat(first.name()).isEqualTo("이름");
        assertThat(first.description()).isEqualTo("설명");
        assertThat(first.dueDate()).isEqualTo(LocalDate.of(2026, 11, 15));
        assertThat(first.status()).isEqualTo("OPEN");
        assertThat(first.archivedAt()).isNull();
        assertThat(first.taskIds()).containsExactlyInAnyOrderElementsOf(ids(task, archivedTask));
        assertThat(active.getLast().status()).isEqualTo("COMPLETED");
        assertThat(active.getLast().version()).isEqualTo(1);
        assertThat(active.getLast().taskIds()).isEmpty();
        String empty = ProjectWorld.createProject(world.manager1(), world.w1(), "마일스톤 없음");
        assertThat(lookup.activeMilestones(UUID.fromString(empty))).isEmpty();
    }

    private static List<UUID> ids(String... values) {
        return java.util.Arrays.stream(values).map(UUID::fromString).toList();
    }
}
