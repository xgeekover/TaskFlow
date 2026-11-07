package com.taskflow.security;

import static com.taskflow.support.api.DashboardApi.MY_TASKS;
import static com.taskflow.support.api.DashboardApi.OVERDUE;
import static com.taskflow.support.api.DashboardApi.OVERVIEW;
import static com.taskflow.support.api.ProjectWorld.addProjectMember;
import static com.taskflow.support.api.ProjectWorld.addWorkspaceMember;
import static com.taskflow.support.api.ProjectWorld.createProject;
import static com.taskflow.support.api.ProjectWorld.createWorkspace;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.Client;
import com.taskflow.support.api.CommentApi;
import com.taskflow.support.api.DashboardApi;
import com.taskflow.support.api.NotificationApi;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.support.api.WorkflowApi;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/**
 * P7-FIX-B1 — 쿼리 스칼라 엄격화의 전 오퍼레이션 회귀 (D-086 P7-S-02·P7-S-03·P7-S-05 — D-071 의 쿼리 불리언 원칙을 UUID·날짜·정수로 넓힌 것;
 * 대시보드 재현 셋은 {@code Phase7DashboardInputSecurityTest#p7s0…} 가 뒤집혀 지킨다). 전역 바인딩 한 곳({@code QueryScalarBindingAdvice}·
 * {@code UuidFormatConfiguration})이라 모든 오퍼레이션이 같은 규칙이다:
 * <ul>
 *   <li>정수({@code page}·{@code size}·{@code version})는 ASCII 10진 숫자만, 빈 값은 기본값 있는 파라미터면 {@code INVALID_FORMAT} — 필수인
 *       {@code version} 의 빈 값은 전처럼 {@code REQUIRED}(보내지 않은 것과 같다), 계약 범위는 전처럼 {@code OUT_OF_RANGE}.</li>
 *   <li>같은 스칼라를 두 번 주면 첫 값(전과 같다 — UUID 는 전처럼 400), 반복 목록 파라미터({@code statusCategory}·{@code assigneeId}·
 *       {@code statusId}·{@code priority}·{@code sort})는 전과 같다.</li>
 *   <li>쿼리 판정이 리소스 접근보다 먼저다 — 읽을 수 없는 프로젝트·없는 프로젝트·읽을 수 있는 프로젝트가 같은 400 이다(존재 오라클 없음).</li>
 * </ul>
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class QueryScalarStrictnessSecurityTest extends IntegrationTest {

    private static final String PROJECTS = "/api/v1/projects";
    /** 정수 쿼리에서 거부되는 표기 — 빈 값·16진수·부호·공백·전각 숫자·소수. */
    private static final List<String> NON_DECIMAL = List.of("", "0x1", "+1", " 1", "1 ", "#1", "１", "1.0");

    @Autowired
    MockMvc mockMvc;

    private RegisteredUser lead;
    private RegisteredUser member;
    private String workspace;
    private String project;
    private String hiddenProject;
    private String task;
    private String comment;

    @BeforeAll
    void createWorld() {
        TestApi api = new TestApi(mockMvc);
        lead = api.register("p7qs-lead");
        member = api.register("p7qs-member");
        RegisteredUser outsider = api.register("p7qs-outsider");
        workspace = createWorkspace(lead, "p7qs W");
        addWorkspaceMember(lead, workspace, member, "MEMBER");
        project = createProject(lead, workspace, "p7qs P");
        addProjectMember(lead, project, member, "MEMBER");
        hiddenProject = createProject(lead, workspace, "secret-p7qs 비구성원");
        createProject(outsider, createWorkspace(outsider, "p7qs W2"), "secret-p7qs 다른 워크스페이스");
        task = TaskApi.createTask(lead, project, "p7qs T");
        comment = CommentApi.createComment(member, task, "p7qs 댓글");
    }

    /** 페이지 목록 9개 × {@code page}·{@code size} × 거부 표기 8종 — 모두 400 {@code INVALID_FORMAT}(위치 = 파라미터). 대조: 10진 숫자는 200. */
    @Test
    void everyPagedListTakesOnlyDecimalPageAndSize() {
        Client client = member.browser();
        List<String> lists = List.of(PROJECTS, "/api/v1/workspaces/" + workspace + "/members", TaskApi.tasksPath(project),
                CommentApi.commentsPath(task), CommentApi.repliesPath(comment), NotificationApi.NOTIFICATIONS,
                NotificationApi.activitiesPath(task), MY_TASKS, OVERDUE);
        SoftAssertions softly = new SoftAssertions();
        for (String list : lists) {
            for (String parameter : List.of("page", "size")) {
                for (String raw : NON_DECIMAL) {
                    ApiResponse response = client.perform(HttpMethod.GET,
                            MockMvcRequestBuilders.get(list).param(parameter, raw));
                    softly.assertThat(response.status()).as("%s %s='%s'", list, parameter, raw).isEqualTo(400);
                    softly.assertThat(SecurityWorld.fieldErrorPaths(response)).as("%s %s='%s'", list, parameter, raw)
                            .containsExactly(parameter);
                    softly.assertThat(SecurityWorld.fieldErrorCodes(response)).as("%s %s='%s'", list, parameter, raw)
                            .containsExactly("INVALID_FORMAT");
                }
            }
            ApiResponse plain = client.get(list + "?page=0&size=1");
            softly.assertThat(plain.status()).as("대조 — %s", list).isEqualTo(200);
            softly.assertThat(plain.status() == 200 ? plain.<Integer>json("$.size") : null).as(list).isEqualTo(1);
        }
        softly.assertAll();
    }

    /**
     * 필수 정수 {@code version}(댓글 삭제 — 쿼리): 빈 값은 전처럼 {@code REQUIRED}(보내지 않은 것과 같다 — 필수 파라미터의 빈 값), 16진수·
     * 부호·공백은 이제 {@code INVALID_FORMAT}, 음수는 전처럼 {@code OUT_OF_RANGE}. 모두 리소스 판정 전이라 없는 댓글도 같은 400 이고, 아무것도
     * 지우지 않는다.
     */
    @Test
    void theRequiredDeleteVersionKeepsRequiredForAnEmptyValueAndIsStrictOtherwise() {
        Client client = member.browser();
        Map<String, String> expected = new LinkedHashMap<>();
        expected.put("", "REQUIRED");
        expected.put("+0", "INVALID_FORMAT");
        expected.put("0x0", "INVALID_FORMAT");
        expected.put(" 0", "INVALID_FORMAT");
        expected.put("0 ", "INVALID_FORMAT");
        expected.put("-1", "OUT_OF_RANGE");
        SoftAssertions softly = new SoftAssertions();
        for (String target : List.of(comment, UUID.randomUUID().toString())) {
            expected.forEach((raw, code) -> {
                ApiResponse response = client.perform(HttpMethod.DELETE,
                        MockMvcRequestBuilders.delete(CommentApi.commentPath(target)).param("version", raw));
                softly.assertThat(response.status()).as("%s version='%s'", target, raw).isEqualTo(400);
                softly.assertThat(SecurityWorld.fieldErrorPaths(response)).as(raw).containsExactly("version");
                softly.assertThat(SecurityWorld.fieldErrorCodes(response)).as(raw).containsExactly(code);
            });
        }
        softly.assertThat(CommentApi.find(member, task, comment)).as("지우지 않는다").containsEntry("deleted", false);
        softly.assertAll();
    }

    /**
     * 같은 스칼라를 두 번 주면 첫 값(정수·날짜·불리언 — Spring 기본과 같다), 첫 값이 틀리면 400. UUID 스칼라의 반복은 전처럼 400(쉼표로 이어져
     * 형식 오류). 반복 목록 파라미터는 전과 같다.
     */
    @Test
    void repeatedScalarsKeepTheFirstValueAndRepeatedListsBehaveAsBefore() {
        Client client = member.browser();
        SoftAssertions softly = new SoftAssertions();
        ApiResponse firstSize = client.get(MY_TASKS + "?size=5&size=abc");
        softly.assertThat(firstSize.status()).as("size=5&size=abc").isEqualTo(200);
        softly.assertThat(firstSize.status() == 200 ? firstSize.<Integer>json("$.size") : null).isEqualTo(5);
        softly.assertThat(SecurityWorld.fieldErrorCodes(client.get(MY_TASKS + "?size=abc&size=5"))).as("첫 값이 틀림")
                .containsExactly("INVALID_FORMAT");
        String later = LocalDate.parse(DashboardApi.overview(member).json("$.today")).plusDays(30).toString();
        softly.assertThat(client.get(MY_TASKS + "?dueBefore=" + later + "&dueBefore=bogus").status())
                .as("dueBefore 첫 값").isEqualTo(200);
        softly.assertThat(SecurityWorld.fieldErrorCodes(client.get(MY_TASKS + "?dueBefore=bogus&dueBefore=" + later)))
                .as("dueBefore 첫 값이 틀림").containsExactly("INVALID_FORMAT");
        softly.assertThat(client.get(PROJECTS + "?archived=true&archived=false").status()).as("불리언 첫 값")
                .isEqualTo(200);
        softly.assertThat(SecurityWorld.fieldErrorCodes(client.get(OVERVIEW + "?workspaceId=" + workspace
                + "&workspaceId=" + workspace))).as("UUID 스칼라 반복 — 전처럼 400").containsExactly("INVALID_FORMAT");

        String todo = WorkflowApi.statusId(lead, project, "To Do");
        String done = WorkflowApi.statusId(lead, project, "Done");
        for (String repeated : List.of(MY_TASKS + "?statusCategory=NOT_STARTED&statusCategory=IN_PROGRESS",
                OVERDUE + "?assigneeId=" + member.id() + "&assigneeId=" + lead.id(),
                TaskApi.tasksPath(project) + "?priority=HIGH&priority=LOW&statusId=" + todo + "&statusId=" + done,
                MY_TASKS + "?sort=title&sort=dueDate,desc")) {
            softly.assertThat(client.get(repeated).status()).as("반복 목록 — %s", repeated).isEqualTo(200);
        }
        softly.assertAll();
    }

    /**
     * 쿼리 판정이 리소스 접근보다 먼저(README §2.2·D-071 — 존재 오라클 없음): 읽을 수 없는 프로젝트·없는 프로젝트·읽을 수 있는 프로젝트에
     * 같은 잘못된 쿼리 스칼라(빈 날짜·16진수 크기·빈 마일스톤·범위 밖 날짜)를 보내면 모두 같은 400 problem 이다({@code traceId}·{@code instance}
     * 제외). 범위 파라미터({@code projectId})가 읽을 수 없는 것이어도 다른 파라미터의 형식 400 이 404 보다 먼저다.
     */
    @Test
    void queryScalarsAreJudgedBeforeTheResourceSoHiddenAndUnknownLookTheSame() {
        Client client = member.browser();
        String random = UUID.randomUUID().toString();
        SoftAssertions softly = new SoftAssertions();
        String[][] queries = {{"dueBefore", ""}, {"size", "0x1"}, {"milestoneId", ""}, {"dueAfter", "0999-12-31"},
            {"page", "+1"}};
        for (String[] query : queries) {
            String label = query[0] + "='" + query[1] + "'";
            Map<String, Object> readable = get(client, TaskApi.tasksPath(project), query).problemWithoutTraceAndInstance();
            softly.assertThat(readable).as("읽을 수 있는 프로젝트 — %s", label).containsEntry("status", 400);
            for (String other : List.of(hiddenProject, random)) {
                softly.assertThat(get(client, TaskApi.tasksPath(other), query).problemWithoutTraceAndInstance())
                        .as("%s — %s", other.equals(random) ? "없는 프로젝트" : "읽을 수 없는 프로젝트", label)
                        .isEqualTo(readable);
            }
        }
        for (String view : List.of("/board", "/timeline")) {
            softly.assertThat(SecurityWorld.fieldErrorPaths(get(client, "/api/v1/projects/" + hiddenProject + view,
                    new String[] {"milestoneId", ""}))).as("읽을 수 없는 프로젝트의 %s", view).containsExactly("milestoneId");
        }
        softly.assertThat(SecurityWorld.fieldErrorPaths(client.perform(HttpMethod.GET, MockMvcRequestBuilders.get(MY_TASKS)
                .param("projectId", hiddenProject).param("size", "+1")))).as("읽을 수 없는 범위 + 형식 오류 → 400 이 먼저")
                .containsExactly("size");
        softly.assertThat(SecurityWorld.fieldErrorCodes(client.perform(HttpMethod.GET, MockMvcRequestBuilders.get(MY_TASKS)
                .param("projectId", random).param("dueAfter", "0999-12-31")))).as("없는 범위 + 범위 밖 날짜 → 400 이 먼저")
                .containsExactly("OUT_OF_RANGE");
        softly.assertThat(client.get(MY_TASKS + "?projectId=" + hiddenProject).status()).as("대조 — 읽을 수 없는 범위 404")
                .isEqualTo(404);
        softly.assertAll();
    }

    /** {@code path} 에 파라미터 하나({@code {이름, 값}} — 값은 MockMvc 가 다시 인코딩하지 않게 그대로). */
    private static ApiResponse get(Client client, String path, String[] parameter) {
        return client.perform(HttpMethod.GET, MockMvcRequestBuilders.get(path).param(parameter[0], parameter[1]));
    }
}
