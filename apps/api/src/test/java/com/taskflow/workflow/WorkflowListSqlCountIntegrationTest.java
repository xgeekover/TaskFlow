package com.taskflow.workflow;

import static com.taskflow.support.api.ProjectWorld.createProject;
import static com.taskflow.support.api.TaskApi.createTask;
import static com.taskflow.support.api.WorkflowApi.allStatuses;
import static com.taskflow.support.api.WorkflowApi.archiveStatus;
import static com.taskflow.support.api.WorkflowApi.createStatus;
import static com.taskflow.support.api.WorkflowApi.replaceTransitions;
import static com.taskflow.support.api.WorkflowApi.statusesPath;
import static com.taskflow.support.api.WorkflowApi.transition;
import static com.taskflow.support.api.WorkflowApi.transitionsPath;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.SqlStatementCounter;
import com.taskflow.support.SqlStatementCounter.Measured;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.support.api.WorkflowApi.Rule;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 워크플로 목록의 SQL 수가 항목 수에 비례하지 않는다 (NFR-124 "N+1 없음", 테스트 전략 E-19 — §13.5). 상태 4개인 프로젝트와 활성 30개 +
 * 보관 5개(상태마다 Task — {@code taskCount} 가 상태마다 조회되면 커진다)인 프로젝트의 {@code listWorkflowStatuses?includeArchived=true},
 * 규칙 0개와 60개인 {@code getWorkflowTransitions} 를 같은 요청 스레드 기준으로 잰다({@link SqlStatementCounter}). 세션 저장소 문장은
 * 응답 크기에 따라 +1 될 수 있어 비교에서 뺀다({@code ListSqlStatementCountIntegrationTest} 와 같은 이유).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Tag("NFR-124")
class WorkflowListSqlCountIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    private RegisteredUser owner;
    private String small;
    private String big;

    @BeforeAll
    void createProjects() {
        TestApi api = new TestApi(mockMvc);
        owner = api.register("wfcount-owner");
        small = createProject(owner, owner.personalWorkspaceId().toString(), "상태 4개");
        big = createProject(owner, owner.personalWorkspaceId().toString(), "상태 35개");
        for (int i = 0; i < 5; i++) {
            String gone = createStatus(owner, big, "IN_PROGRESS", "보관 " + i);
            archiveStatus(owner, big, gone, null).expectStatus(200);
        }
        for (int i = 4; i < 30; i++) {
            createStatus(owner, big, i % 2 == 0 ? "IN_PROGRESS" : "DONE", "상태 " + i);
        }
        List<Map<String, Object>> statuses = allStatuses(owner, big);
        List<String> active = statuses.stream().filter(status -> Boolean.FALSE.equals(status.get("archived")))
                .map(status -> (String) status.get("id")).toList();
        assertThat(active).hasSize(30);
        for (String status : active) {
            createTask(owner, big, "Task " + status, Map.of("statusId", status));
        }
        List<Rule> rules = new ArrayList<>();
        for (int i = 0; i + 1 < active.size(); i++) {
            rules.add(transition(active.get(i), active.get(i + 1)));
            rules.add(transition(active.get(i + 1), active.get(i)));
        }
        replaceTransitions(owner, big, true, rules.subList(0, 58)).expectStatus(200);
        createTask(owner, small, "작은 프로젝트 Task");
    }

    @Test
    void listWorkflowStatusesRunsTheSameNumberOfStatementsForFourOrThirtyFiveStatuses() throws Exception {
        assertConstant("listWorkflowStatuses", statusesPath(small) + "?includeArchived=true",
                statusesPath(big) + "?includeArchived=true", 4, 35);
    }

    @Test
    void getWorkflowTransitionsRunsTheSameNumberOfStatementsForZeroOrManyRules() throws Exception {
        assertConstant("getWorkflowTransitions", transitionsPath(small), transitionsPath(big), 0, 58);
    }

    private void assertConstant(String operation, String fewPath, String manyPath, int fewItems, int manyItems)
            throws Exception {
        owner.browser().get(fewPath).expectStatus(200);
        owner.browser().get(manyPath).expectStatus(200);
        Measured<ApiResponse> few = SqlStatementCounter.measure(() -> owner.browser().get(fewPath));
        Measured<ApiResponse> many = SqlStatementCounter.measure(() -> owner.browser().get(manyPath));
        assertThat(items(few.result().expectStatus(200))).as("전제: 적은 쪽").hasSize(fewItems);
        assertThat(items(many.result().expectStatus(200))).as("전제: 많은 쪽").hasSize(manyItems);
        List<String> fewQueries = withoutSessionStore(few.statements());
        List<String> manyQueries = withoutSessionStore(many.statements());
        System.out.printf("E-19 %-24s %d개 %d문장 · %d개 %d문장%n", operation, fewItems, fewQueries.size(), manyItems,
                manyQueries.size());
        assertThat(manyQueries).as("%s — SQL 수가 항목 수에 비례한다(N+1)%n적은 쪽: %s%n많은 쪽: %s", operation,
                few.histogram(), many.histogram()).hasSameSizeAs(fewQueries);
    }

    private static List<Object> items(ApiResponse response) {
        return response.body().contains("\"items\"") ? response.json("$.items") : response.json("$.transitions");
    }

    private static List<String> withoutSessionStore(List<String> statements) {
        return statements.stream().filter(sql -> !sql.toUpperCase(Locale.ROOT).contains("SPRING_SESSION")).toList();
    }
}
