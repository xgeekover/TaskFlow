package com.taskflow.dashboard;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.notification.application.DueReminderService;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.DashboardApi;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.task.application.TaskSettings;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 임박 창 하나 (ADR-012 §8 #4, D-081): {@code taskflow.task.due-soon-days} 를 바꾸면(이 컨텍스트는
 * {@value DashboardClockIntegrationTest#DUE_SOON_DAYS}) 대시보드의 {@code dueSoonDays}·{@code TaskCounts.dueSoon}·{@code TaskSummary.dueSoon}·
 * 마감 알림 후보가 <b>함께</b> 따른다. 시드는 오늘 + 3(기본 창에서도 임박)·오늘 + N(기본 3 이면 밖 — 바뀐 설정에서만 임박)·오늘 + N + 1(밖).
 *
 * <p>마감 알림 작업은 DB 전체 Task 를 보므로 다른 테스트와 겹치지 않는 먼 해(2482)를 쓴다(DueReminderServiceIntegrationTest 와 같은 방식).
 * 대시보드는 주입 시계를 {@link #NOW} 로 두고 읽고, 알림 작업은 같은 순간을 인자로 받는다.
 */
@Tag("ADR-012")
@Tag("D-081")
class DashboardDueSoonWindowIntegrationTest extends DashboardClockIntegrationTest {

    /** 서울 12:00 — 서울의 오늘 2482-06-10. */
    private static final Instant NOW = Instant.parse("2482-06-10T03:00:00Z");
    private static final LocalDate TODAY = LocalDate.of(2482, 6, 10);

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    DueReminderService dueReminders;

    @Autowired
    TaskSettings taskSettings;

    @Test
    void changingTheDueSoonWindowMovesTheDashboardTheTaskSummariesAndTheDueRemindersTogether() {
        assertThat(taskSettings.dueSoonDays()).as("이 컨텍스트의 설정 — 기본 3 과 다르다").isEqualTo(DUE_SOON_DAYS)
                .isNotEqualTo(TaskSettings.DEFAULT_DUE_SOON_DAYS);
        ProjectWorld world = ProjectWorld.create(new TestApi(mockMvc), "dwin");
        RegisteredUser member = world.pmember1();
        String inside = dueTask(member, world.p1(), "창 안(오늘 + 3)", TODAY.plusDays(3));
        String edge = dueTask(member, world.p1(), "창 끝(오늘 + N)", TODAY.plusDays(DUE_SOON_DAYS));
        String outside = dueTask(member, world.p1(), "창 밖(오늘 + N + 1)", TODAY.plusDays(DUE_SOON_DAYS + 1));

        Map<String, Object> overview = at(NOW, () -> DashboardApi.overview(member).jsonMap());
        assertThat(overview.get("today")).isEqualTo(TODAY.toString());
        assertThat(overview.get("dueSoonDays")).as("DashboardOverview.dueSoonDays").isEqualTo(DUE_SOON_DAYS);
        assertThat(countOf(overview, "myTasks", "dueSoon")).as("TaskCounts.dueSoon(myTasks)").isEqualTo(2);
        assertThat(countOf(overview, "allTasks", "dueSoon")).as("TaskCounts.dueSoon(allTasks)").isEqualTo(2);

        List<String> dueSoonList = at(NOW, () -> DashboardApi.itemIds(DashboardApi.myTasks(member, "?dueSoon=true")));
        assertThat(dueSoonList).as("listMyTasks?dueSoon=true").containsExactlyInAnyOrder(inside, edge);

        Map<String, Boolean> myFlags = at(NOW, () -> flags(DashboardApi.myTasks(member, "?size=100")));
        Map<String, Boolean> listFlags = at(NOW, () -> flags(member.browser()
                .get(TaskApi.tasksPath(world.p1()) + "?size=100").expectStatus(200)));
        for (Map<String, Boolean> seen : List.of(myFlags, listFlags)) {
            assertThat(seen).as("TaskSummary.dueSoon — 내 업무·Task 리스트").containsEntry(inside, true)
                    .containsEntry(edge, true).containsEntry(outside, false);
        }

        int projectDashboard = at(NOW, () -> DashboardApi.projectDashboard(member, world.p1())
                .<Integer>json("$.taskCounts.dueSoon"));
        int projectCounts = at(NOW, () -> member.browser().get("/api/v1/projects/" + world.p1()).expectStatus(200)
                .<Integer>json("$.taskCounts.dueSoon"));
        assertThat(projectDashboard).as("ProjectDashboard.taskCounts.dueSoon").isEqualTo(2);
        assertThat(projectCounts).as("Project.taskCounts.dueSoon").isEqualTo(2);

        assertThat(dueReminders.run(NOW).failedChunks()).isZero();
        assertThat(notificationTypes(inside)).as("마감 알림 — 창 안").containsExactly("TASK_DUE_SOON");
        assertThat(notificationTypes(edge)).as("마감 알림 — 창 끝(바뀐 설정)").containsExactly("TASK_DUE_SOON");
        assertThat(notificationTypes(outside)).as("마감 알림 — 창 밖").isEmpty();
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────

    /** 담당자 = 만든 사람(자기 배정 — 배정 알림 없음)인 마감 Task. */
    private static String dueTask(RegisteredUser assignee, String projectId, String title, LocalDate due) {
        return TaskApi.createTask(assignee, projectId, title, Map.of("dueDate", due.toString(), "assigneeId",
                assignee.id().toString())).json("$.id");
    }

    @SuppressWarnings("unchecked")
    private static int countOf(Map<String, Object> overview, String counts, String field) {
        return (Integer) ((Map<String, Object>) overview.get(counts)).get(field);
    }

    /** 페이지 항목의 Task ID → {@code dueSoon}. */
    private static Map<String, Boolean> flags(ApiResponse page) {
        return DashboardApi.items(page).stream().collect(Collectors.toMap(item -> (String) item.get("id"),
                item -> (Boolean) item.get("dueSoon")));
    }

    private List<String> notificationTypes(String taskId) {
        return jdbc.sql("SELECT type FROM notifications WHERE task_id = :t ORDER BY type")
                .param("t", UUID.fromString(taskId)).query(String.class).list();
    }
}
