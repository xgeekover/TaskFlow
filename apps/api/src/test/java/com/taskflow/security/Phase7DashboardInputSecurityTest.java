package com.taskflow.security;

import static com.taskflow.support.api.DashboardApi.MY_TASKS;
import static com.taskflow.support.api.DashboardApi.OVERDUE;
import static com.taskflow.support.api.DashboardApi.OVERVIEW;
import static com.taskflow.support.api.DashboardApi.projectDashboardPath;
import static com.taskflow.support.api.ProjectWorld.addProjectMember;
import static com.taskflow.support.api.ProjectWorld.addWorkspaceMember;
import static com.taskflow.support.api.ProjectWorld.createProject;
import static com.taskflow.support.api.ProjectWorld.createWorkspace;
import static com.taskflow.support.api.ProjectWorld.projectVersion;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.SqlStatementCounter;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.Client;
import com.taskflow.support.api.DashboardApi;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.support.api.WorkflowApi;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/**
 * P7-T05 — 대시보드 쿼리의 입력 엄격성·비용 상한·존재 오라클(테스트 전략 V-01 ~ V-03·V-11·V-19, README §3·§4, D-011·D-055·D-069·D-071·
 * D-081). 구현 작업자의 {@code dashboard.DashboardApiIntegrationTest} 는 형식 400 의 대표 사례를 덮는다 — 여기서는 그 밖을 친다: 빈 값·공백,
 * 범위 밖·오프셋 붙은 날짜, 주입 모양의 정렬, 반복 수 상한과 그 비용(거부된 요청은 {@code tasks} 를 읽지 않는다), 거부 본문의 값 반사,
 * 캐시 헤더, "있지만 읽을 수 없음"과 "없음"이 같은 SQL 을 실행하는가(응답 시간 오라클의 기준 — P3-S-02), 컨테이너를 건너뛴 짝 없는
 * 서로게이트.
 *
 * <p>결함 재현은 <b>현재 동작을 단언한 녹색</b>이다(이름·Javadoc 에 결함 ID — 고치는 작업자가 뒤집는다): P7-S-02(빈 범위 파라미터가 범위를
 * 넓힌다), P7-S-03(쿼리 날짜가 저장 범위 밖·오프셋을 받고 연도 10000 이상에서 결과가 뒤집힌다).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class Phase7DashboardInputSecurityTest extends IntegrationTest {

    private static final String PROJECTS = "/api/v1/projects";

    @Autowired
    MockMvc mockMvc;

    private TestApi api;
    private RegisteredUser lead;
    private RegisteredUser user;
    private RegisteredUser outsider;
    private String workspace;
    private String project;
    private String hiddenProject;
    private String archivedHiddenProject;
    private String otherWorkspaceProject;
    private String otherWorkspace;
    private LocalDate today;
    private String pastTask;
    private String soonTask;

    @BeforeAll
    void createWorld() {
        api = new TestApi(mockMvc);
        lead = api.register("p7in-lead");
        user = api.register("p7in-user");
        outsider = api.register("p7in-outsider");
        workspace = createWorkspace(lead, "p7in W");
        addWorkspaceMember(lead, workspace, user, "MEMBER");
        project = createProject(lead, workspace, "p7in P");
        addProjectMember(lead, project, user, "MEMBER");
        hiddenProject = createProject(lead, workspace, "secret-p7in 비구성원");
        archivedHiddenProject = createProject(lead, workspace, "secret-p7in 보관 비구성원");
        lead.browser().post(PROJECTS + "/" + archivedHiddenProject + "/archive",
                Map.of("version", projectVersion(lead, archivedHiddenProject))).expectStatus(200);
        otherWorkspace = createWorkspace(outsider, "p7in W2");
        otherWorkspaceProject = createProject(outsider, otherWorkspace, "secret-p7in 다른 워크스페이스");
        today = LocalDate.parse(DashboardApi.overview(user).json("$.today"));
        pastTask = task(project, "지난", today.minusDays(2));
        soonTask = task(project, "곧", today.plusDays(1));
        task(project, "마감 없음", null);
        TaskApi.createTask(lead, hiddenProject, "secret-p7in 숨은 지연", Map.of("dueDate", today.minusDays(4).toString()));
    }

    private String task(String projectId, String title, LocalDate due) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("assigneeId", user.id().toString());
        fields.put("statusId", WorkflowApi.statusId(lead, projectId, "To Do"));
        if (due != null) {
            fields.put("dueDate", due.toString());
        }
        return TaskApi.createTask(lead, projectId, title, fields).json("$.id");
    }

    // ── P7-S-02 — 빈 범위 파라미터 ─────────────────────────────────────────────────────────

    /**
     * <b>P7-S-02 재현(현재 동작 — 고치면 뒤집는다)</b>: 단일 UUID 쿼리 파라미터의 빈 값·공백({@code workspaceId=}·{@code projectId=}·
     * {@code "  "})은 400 이 아니라 <b>"주지 않음"</b>으로 읽혀 범위가 넓어진다 — 응답은 범위 없는 요청과 같고 {@code workspaceId} 는 null.
     * 계약은 {@code format: uuid}(README §3 — 형식 오류 400)이고, 같은 요청의 다른 빈 값({@code assigneeId=}·{@code statusCategory=}·
     * {@code sort=}·{@code dueSoon=})은 400 이다(D-071 이 불리언에서 정한 원칙). 범위 밖 데이터는 나오지 않는다(요청자가 읽을 수 있는 것만 —
     * 기밀성 영향 없음). 같은 편집기({@code UuidFormatConfiguration.StrictUuidEditor} — "빈 값은 null")라 {@code listProjects} 의
     * {@code workspaceId}·{@code teamId} 와 {@code milestoneId} 도 같다. 빈 {@code dueBefore=} 도 "주지 않음"이다.
     */
    @Test
    @Tag("V-14")
    void p7s02EmptyRangeParametersAreReadAsAbsentAndWidenTheRange() {
        Client client = user.browser();
        SoftAssertions softly = new SoftAssertions();
        Map<String, Object> unscopedOverview = client.get(OVERVIEW).expectStatus(200).jsonMap();
        for (String blank : List.of("", " ", "   ")) {
            ApiResponse overview = client.perform(HttpMethod.GET,
                    MockMvcRequestBuilders.get(OVERVIEW).param("workspaceId", blank));
            softly.assertThat(overview.status()).as("overview workspaceId='%s' — 지금은 200", blank).isEqualTo(200);
            softly.assertThat(overview.status() == 200 ? overview.jsonMap() : Map.of())
                    .as("overview workspaceId='%s' — 범위 없는 요청과 같다(넓어짐)", blank).isEqualTo(unscopedOverview);
            for (String list : List.of(MY_TASKS, OVERDUE)) {
                Map<String, Object> unscoped = client.get(list).expectStatus(200).jsonMap();
                for (String parameter : List.of("workspaceId", "projectId")) {
                    ApiResponse widened = client.perform(HttpMethod.GET,
                            MockMvcRequestBuilders.get(list).param(parameter, blank));
                    softly.assertThat(widened.status()).as("%s %s='%s'", list, parameter, blank).isEqualTo(200);
                    softly.assertThat(widened.status() == 200 ? widened.jsonMap() : Map.of())
                            .as("%s %s='%s' — 범위 없는 요청과 같다", list, parameter, blank).isEqualTo(unscoped);
                }
            }
        }
        Map<String, Object> unscopedProjects = client.get(PROJECTS).expectStatus(200).jsonMap();
        softly.assertThat(client.get(PROJECTS + "?workspaceId=").expectStatus(200).jsonMap())
                .as("listProjects workspaceId= — 같은 편집기라 같다").isEqualTo(unscopedProjects);
        softly.assertThat(client.get(PROJECTS + "?teamId=").expectStatus(200).jsonMap()).as("listProjects teamId=")
                .isEqualTo(unscopedProjects);
        softly.assertThat(client.get(MY_TASKS + "?dueBefore=").expectStatus(200).jsonMap()).as("dueBefore= 도 '없음'")
                .isEqualTo(client.get(MY_TASKS).expectStatus(200).jsonMap());

        Map<String, String> rejectedBlanks = Map.of(OVERDUE + "?assigneeId=", "assigneeId",
                MY_TASKS + "?statusCategory=", "statusCategory", MY_TASKS + "?sort=", "sort",
                MY_TASKS + "?dueSoon=", "dueSoon");
        rejectedBlanks.forEach((path, field) -> {
            ApiResponse rejected = client.get(path);
            softly.assertThat(rejected.status()).as("대조 — %s 의 빈 값은 400", path).isEqualTo(400);
            softly.assertThat(SecurityWorld.fieldErrorPaths(rejected)).as(path).containsExactly(field);
        });
        softly.assertAll();
    }

    // ── P7-S-03 — 쿼리 날짜 ─────────────────────────────────────────────────────────────

    /**
     * <b>P7-S-03 재현(현재 동작 — 고치면 뒤집는다)</b>: 쿼리 날짜 {@code dueBefore}·{@code dueAfter}({@code listMyTasks}·{@code listTasks} —
     * 계약 {@code format: date})는 Spring {@code ISO.DATE} 로 해석돼 ① 저장할 수 있는 범위(1000-01-01 ~ 9999-12-31 — 본문은 D-063
     * P4-S-02 로 400 {@code OUT_OF_RANGE}) 밖을 받고 ② 오프셋 꼬리({@code +09:00}·{@code Z}·{@code -12:00})를 받아 버린다. ③ 연도 10000 이상은
     * DB 비교에서 이른 날짜처럼 읽혀 <b>필터가 뒤집힌다</b>: {@code dueBefore=+10000-01-01} 은 마감일 있는 Task 를 하나도 내지 않고(모두
     * 내야 한다), {@code dueAfter=+10000-01-01} 은 전부 낸다(없어야 한다). 오류는 없다(200 — 500 아님). 권한 영향 없음 — 요청자 범위 안의
     * 결과가 틀릴 뿐이다.
     */
    @Test
    void p7s03QueryDatesAcceptOutOfRangeYearsAndOffsetsAndYear10000InvertsTheFilter() {
        Client client = user.browser();
        Set<String> dated = Set.of(pastTask, soonTask);
        SoftAssertions softly = new SoftAssertions();
        softly.assertThat(myTasks(client, "dueBefore", "9999-12-31")).as("대조 — 9999-12-31 이전 = 마감일 있는 전부")
                .isEqualTo(dated);
        softly.assertThat(myTasks(client, "dueAfter", "1000-01-01")).as("대조 — 1000-01-01 이후 = 전부").isEqualTo(dated);
        softly.assertThat(myTasks(client, "dueBefore", "+10000-01-01")).as("③ dueBefore=+10000 — 지금은 빈 결과(뒤집힘)")
                .isEmpty();
        softly.assertThat(myTasks(client, "dueAfter", "+10000-01-01")).as("③ dueAfter=+10000 — 지금은 전부(뒤집힘)")
                .isEqualTo(dated);
        softly.assertThat(myTasks(client, "dueAfter", "+999999999-12-31")).as("③ 최대 연도도 같다").isEqualTo(dated);
        for (String outOfRange : List.of("0999-12-31", "0000-01-01", "-0001-01-01", "-999999999-01-01")) {
            softly.assertThat(status(client, MY_TASKS, "dueBefore", outOfRange)).as("① %s 를 받는다(400 아님)", outOfRange)
                    .isEqualTo(200);
        }
        String day = today.minusDays(2).toString();
        Set<String> plain = myTasks(client, "dueBefore", day);
        softly.assertThat(plain).as("대조").containsExactly(pastTask);
        for (String suffix : List.of("+09:00", "Z", "-12:00", "+14:00")) {
            softly.assertThat(myTasks(client, "dueBefore", day + suffix)).as("② 오프셋 %s 를 받고 버린다", suffix)
                    .isEqualTo(plain);
        }
        String listTasks = TaskApi.tasksPath(project);
        softly.assertThat(ids(client.perform(HttpMethod.GET, MockMvcRequestBuilders.get(listTasks)
                .param("dueBefore", "+10000-01-01")))).as("listTasks 도 같다 — dueBefore=+10000 빈 결과").isEmpty();
        softly.assertThat(ids(client.perform(HttpMethod.GET, MockMvcRequestBuilders.get(listTasks)
                .param("dueAfter", "+10000-01-01")))).as("listTasks dueAfter=+10000 — 전부").containsAll(dated);
        softly.assertThat(status(client, listTasks, "dueBefore", day + "Z")).as("listTasks 오프셋").isEqualTo(200);
        for (String malformed : List.of("2026-02-30", "20261107", "2026-W45-6", "+2026-11-07", " " + day, "yesterday")) {
            ApiResponse rejected = client.perform(HttpMethod.GET, MockMvcRequestBuilders.get(MY_TASKS)
                    .param("dueBefore", malformed));
            softly.assertThat(rejected.status()).as("대조 — 형식 밖 '%s' 는 400", malformed).isEqualTo(400);
            softly.assertThat(SecurityWorld.fieldErrorCodes(rejected)).as(malformed).containsExactly("INVALID_FORMAT");
        }
        softly.assertAll();
    }

    private Set<String> myTasks(Client client, String parameter, String value) {
        return Set.copyOf(ids(client.perform(HttpMethod.GET, MockMvcRequestBuilders.get(MY_TASKS + "?size=100")
                .param(parameter, value)).expectStatus(200)));
    }

    private static int status(Client client, String path, String parameter, String value) {
        return client.perform(HttpMethod.GET, MockMvcRequestBuilders.get(path).param(parameter, value)).status();
    }

    private static List<String> ids(ApiResponse page) {
        return page.status() == 200 ? page.json("$.items[*].id") : List.of();
    }

    // ── 정렬·필터·페이지 — 허용 목록·개수 상한·비용 ──────────────────────────────────────────────

    /**
     * 정렬은 허용 목록(계약 {@code MyTaskSort} 6개·{@code OverdueSort} 3개)만, 키 3개까지 — 그 밖(다른 오퍼레이션의 필드·열 이름·주입
     * 모양·대문자 방향·빈 방향·4개)은 400 {@code sort}, 그리고 <b>거부된 요청은 {@code tasks} 를 읽는 SQL 을 실행하지 않는다</b>(주입이
     * SQL 에 닿지 않고 비용도 없다). 허용된 정렬의 SQL 은 허용 목록의 열 이름뿐이다. {@code statusCategory} 는 4개·중복 금지·대문자 그대로,
     * {@code assigneeId} 는 50개·중복 금지 — 반복 1,000개도 400 이고 {@code tasks} 를 읽지 않는다(비용 상한). {@code size} 1 ~ 100,
     * {@code page} 는 int32(끝 값은 빈 페이지 — 500 아님).
     */
    @Test
    @Tag("V-03")
    void sortFiltersAndPagesAreStrictAndRejectedOnesNeverReachTheTaskSql() throws Exception {
        Client client = user.browser();
        SoftAssertions softly = new SoftAssertions();
        for (String field : List.of("title", "priority", "startDate", "dueDate", "createdAt", "updatedAt")) {
            softly.assertThat(client.get(MY_TASKS + "?sort=" + field + ",desc").status()).as("my-tasks %s", field)
                    .isEqualTo(200);
        }
        for (String field : List.of("dueDate", "priority", "updatedAt")) {
            softly.assertThat(client.get(OVERDUE + "?sort=" + field).status()).as("overdue %s", field).isEqualTo(200);
        }
        Map<String, List<String>> rejectedSorts = new LinkedHashMap<>();
        rejectedSorts.put(MY_TASKS, List.of("status", "id", "assigneeId", "projectId", "t.title", "title;DROP TABLE tasks",
                "(select 1)", "priority,DESC", "priority,asc,desc", "dueDate,", ",asc", "DUEDATE", "title asc",
                "CASE WHEN 1=1 THEN title END"));
        rejectedSorts.put(OVERDUE, List.of("title", "createdAt", "startDate", "status", "dueDate,ASC", "due_date"));
        rejectedSorts.forEach((path, values) -> {
            for (String value : values) {
                SqlStatementCounter.Measured<ApiResponse> measured = measure(() -> client.perform(HttpMethod.GET,
                        MockMvcRequestBuilders.get(path).param("sort", value)));
                ApiResponse response = measured.result();
                softly.assertThat(response.status()).as("%s sort=%s", path, value).isEqualTo(400);
                softly.assertThat(SecurityWorld.fieldErrorPaths(response)).as("%s sort=%s", path, value)
                        .containsExactly("sort");
                softly.assertThat(taskStatements(measured)).as("%s sort=%s — tasks SQL 없음", path, value).isEmpty();
            }
        });
        ApiResponse tooMany = client.get(MY_TASKS + "?sort=title&sort=priority&sort=dueDate&sort=createdAt");
        softly.assertThat(SecurityWorld.fieldErrorCodes(tooMany)).as("정렬 키 4개").contains("TOO_LONG");
        softly.assertThat(taskStatements(measure(() -> client.get(MY_TASKS + "?sort=title,desc"))))
                .as("대조 — 허용된 정렬은 tasks 를 읽는다(측정이 둔하지 않다)").isNotEmpty();

        softly.assertThat(client.get(MY_TASKS + "?statusCategory=NOT_STARTED&statusCategory=IN_PROGRESS"
                + "&statusCategory=DONE&statusCategory=CANCELLED").status()).as("카테고리 4개").isEqualTo(200);
        Map<String, String> rejectedCategories = new LinkedHashMap<>();
        rejectedCategories.put("statusCategory=done", "INVALID_VALUE");
        rejectedCategories.put("statusCategory=DONE,CANCELLED", "INVALID_VALUE");
        rejectedCategories.put("statusCategory=OVERDUE", "INVALID_VALUE");
        rejectedCategories.put("statusCategory=DONE&statusCategory=DONE", "DUPLICATE");
        rejectedCategories.put("statusCategory=NOT_STARTED&statusCategory=IN_PROGRESS&statusCategory=DONE"
                + "&statusCategory=CANCELLED&statusCategory=NOT_STARTED", "TOO_LONG");
        rejectedCategories.forEach((query, code) -> {
            ApiResponse response = client.get(MY_TASKS + "?" + query);
            softly.assertThat(response.status()).as(query).isEqualTo(400);
            softly.assertThat(SecurityWorld.fieldErrorCodes(response)).as(query).contains(code);
        });

        StringBuilder fifty = new StringBuilder(OVERDUE + "?size=100");
        for (int i = 0; i < 50; i++) {
            fifty.append("&assigneeId=").append(UUID.randomUUID());
        }
        ApiResponse atLimit = client.get(fifty.toString());
        softly.assertThat(atLimit.status()).as("담당자 50개").isEqualTo(200);
        softly.assertThat(DashboardApi.totalElements(atLimit)).as("모르는 담당자 = 빈 결과").isZero();
        ApiResponse over = client.get(fifty + "&assigneeId=" + UUID.randomUUID());
        softly.assertThat(SecurityWorld.fieldErrorCodes(over)).as("담당자 51개").contains("TOO_LONG");
        String repeated = UUID.randomUUID().toString();
        softly.assertThat(SecurityWorld.fieldErrorCodes(client.get(OVERDUE + "?assigneeId=" + repeated + "&assigneeId="
                + repeated.toUpperCase(java.util.Locale.ROOT)))).as("대소문자만 다른 같은 담당자 = 중복").contains("DUPLICATE");
        var flood = MockMvcRequestBuilders.get(OVERDUE);
        for (int i = 0; i < 1_000; i++) {
            flood.param("assigneeId", UUID.randomUUID().toString());
        }
        SqlStatementCounter.Measured<ApiResponse> flooded = measure(() -> client.perform(HttpMethod.GET, flood));
        softly.assertThat(flooded.result().status()).as("담당자 1,000개").isEqualTo(400);
        softly.assertThat(taskStatements(flooded)).as("반복 1,000개 — tasks SQL 없음(비용 상한)").isEmpty();

        Map<String, String> pages = new LinkedHashMap<>();
        pages.put("size=0", "size");
        pages.put("size=101", "size");
        pages.put("size=-1", "size");
        pages.put("size=abc", "size");
        pages.put("size=1e2", "size");
        pages.put("page=-1", "page");
        pages.put("page=2147483648", "page");
        pages.put("page=1.5", "page");
        pages.put("size=0x65", "size");
        for (String list : List.of(MY_TASKS, OVERDUE)) {
            pages.forEach((query, field) -> {
                ApiResponse response = client.get(list + "?" + query);
                softly.assertThat(response.status()).as("%s?%s", list, query).isEqualTo(400);
                softly.assertThat(SecurityWorld.fieldErrorPaths(response)).as("%s?%s", list, query).containsExactly(field);
            });
            ApiResponse last = client.get(list + "?page=2147483647&size=100").expectStatus(200);
            softly.assertThat(DashboardApi.itemIds(last)).as("%s 끝 페이지 — 빈 결과(OFFSET 은 long)", list).isEmpty();
            softly.assertThat(client.get(list + "?size=100").status()).as("%s size=100", list).isEqualTo(200);
        }
        softly.assertAll();
    }

    /**
     * <b>P7-S-05 재현(현재 동작 — 고치면 뒤집는다)</b>: 쿼리 정수({@code page}·{@code size} — 계약 {@code type: integer})를 Spring 의
     * {@code NumberUtils.parseNumber} 가 해석해 16진수({@code 0x64}·{@code #64})·내부 공백({@code "1 0"} → 10)·{@code +} 부호를 받는다 —
     * D-069 P5-S-03(쿼리 불리언은 계약의 두 철자만)과 같은 부류의 관대함. 범위 검사({@code @Min}·{@code @Max})는 해석한 값에 그대로 걸려
     * 우회는 없다({@code 0x65} = 101 → 400). 모든 오퍼레이션의 정수 쿼리(삭제의 {@code version} 포함)가 같은 변환을 쓴다(코드로 확인).
     */
    @Test
    void p7s05QueryIntegersAcceptHexInnerWhitespaceAndAPlusSign() {
        Client client = user.browser();
        SoftAssertions softly = new SoftAssertions();
        Map<String, Integer> sizes = new LinkedHashMap<>();
        sizes.put("0x64", 100);
        sizes.put("#64", 100);
        sizes.put("0X0A", 10);
        sizes.put("1 0", 10);
        sizes.put("+20", 20);
        sizes.put(" 5 ", 5);
        sizes.forEach((raw, parsed) -> {
            ApiResponse response = client.perform(HttpMethod.GET, MockMvcRequestBuilders.get(MY_TASKS).param("size", raw));
            softly.assertThat(response.status()).as("size='%s' — 지금은 받는다", raw).isEqualTo(200);
            softly.assertThat(response.status() == 200 ? response.<Integer>json("$.size") : null)
                    .as("size='%s' → %d", raw, parsed).isEqualTo(parsed);
        });
        ApiResponse hexPage = client.perform(HttpMethod.GET, MockMvcRequestBuilders.get(OVERDUE).param("page", "0x10"));
        softly.assertThat(hexPage.status()).as("page=0x10 — 지금은 받는다").isEqualTo(200);
        softly.assertThat(hexPage.status() == 200 ? hexPage.<Integer>json("$.page") : null).isEqualTo(16);
        ApiResponse bounded = client.perform(HttpMethod.GET, MockMvcRequestBuilders.get(MY_TASKS).param("size", "0x65"));
        softly.assertThat(SecurityWorld.fieldErrorCodes(bounded)).as("범위 검사는 해석한 값에 — 0x65 = 101 → 400")
                .containsExactly("OUT_OF_RANGE");
        softly.assertAll();
    }

    // ── 거부 본문·캐시 헤더 ────────────────────────────────────────────────────────────────

    /**
     * 거부(400·404·401) 본문은 보낸 값을 되돌려주지 않고(반사 XSS·정보 노출의 재료 없음) 내부 정보가 없다. 대시보드 응답은 성공·실패 모두
     * {@code Cache-Control: no-store}·{@code X-Content-Type-Options: nosniff} — 사용자마다 다른 집계가 공유 캐시에 남지 않는다.
     */
    @Test
    @Tag("V-12")
    void rejectionsNeverEchoTheValueAndDashboardResponsesAreNeverCached() {
        Client client = user.browser();
        SoftAssertions softly = new SoftAssertions();
        String canary = "CANARY7<script>alert(1)</script>";
        List<String[]> parameters = List.of(new String[] {OVERVIEW, "workspaceId"}, new String[] {MY_TASKS, "projectId"},
                new String[] {MY_TASKS, "sort"}, new String[] {MY_TASKS, "statusCategory"},
                new String[] {MY_TASKS, "dueBefore"}, new String[] {OVERDUE, "assigneeId"},
                new String[] {OVERDUE, "workspaceId"});
        for (String[] pair : parameters) {
            ApiResponse response = client.perform(HttpMethod.GET, MockMvcRequestBuilders.get(pair[0])
                    .param(pair[1], canary));
            softly.assertThat(response.status()).as("%s %s", pair[0], pair[1]).isEqualTo(400);
            softly.assertThat(response.body()).as("%s %s — 값 반사 없음", pair[0], pair[1]).doesNotContain("CANARY7")
                    .doesNotContain("<script>");
            SecurityWorld.assertNoInternals(pair[0], response);
        }
        List<ApiResponse> responses = List.of(client.get(OVERVIEW), client.get(MY_TASKS), client.get(OVERDUE),
                client.get(projectDashboardPath(project)), client.get(projectDashboardPath(hiddenProject)),
                client.get(MY_TASKS + "?sort=bogus"), api.anonymous().get(OVERVIEW));
        for (ApiResponse response : responses) {
            softly.assertThat(response.header("Cache-Control")).as("%d %s", response.status(), response.body())
                    .contains("no-store");
            softly.assertThat(response.header("X-Content-Type-Options")).as("%d", response.status()).isEqualTo("nosniff");
        }
        softly.assertAll();
    }

    // ── 존재 오라클 — "있지만 읽을 수 없음" ↔ "없음" ─────────────────────────────────────────────

    /**
     * 응답 시간 존재 오라클의 기준(P3-S-02 — "있지만 읽을 수 없는" 404 가 SQL 을 더 실행하면 시간 차이로 존재를 캘 수 있다): 프로젝트
     * 대시보드·{@code projectId}·{@code workspaceId} 의 "있지만 읽을 수 없음"(같은 워크스페이스 비구성원·보관된 비구성원·다른 워크스페이스·
     * 다른 사람의 개인 워크스페이스)이 무작위 UUID 와 <b>같은 SQL 문장을 같은 순서로</b> 실행한다(세션 문장 포함 — 접근 판정 한 문장 뒤
     * 404). 실제 HTTP 응답 시간 측정은 기계에 달려 테스트로 고정하지 않는다(security-review P7 절 — 차이 없음).
     */
    @Test
    @Tag("V-11")
    void existingButUnreadableRangesRunExactlyTheSameSqlAsUnknownOnes() throws Exception {
        Client client = user.browser();
        String random = UUID.randomUUID().toString();
        Map<String, List<String>> targets = new LinkedHashMap<>();
        targets.put("/api/v1/dashboard/projects/", List.of(hiddenProject, archivedHiddenProject, otherWorkspaceProject));
        targets.put(MY_TASKS + "?projectId=", List.of(hiddenProject, archivedHiddenProject, otherWorkspaceProject));
        targets.put(OVERDUE + "?projectId=", List.of(hiddenProject, otherWorkspaceProject));
        targets.put(OVERVIEW + "?workspaceId=", List.of(otherWorkspace, outsider.personalWorkspaceId().toString()));
        targets.put(MY_TASKS + "?workspaceId=", List.of(otherWorkspace));
        SoftAssertions softly = new SoftAssertions();
        for (Map.Entry<String, List<String>> target : targets.entrySet()) {
            String prefix = target.getKey();
            client.get(prefix + random);
            SqlStatementCounter.Measured<ApiResponse> unknown = measure(() -> client.get(prefix + random));
            softly.assertThat(unknown.result().status()).as(prefix).isEqualTo(404);
            softly.assertThat(appStatements(unknown)).as("%s — 접근 판정 문장이 있다(측정이 둔하지 않다)", prefix)
                    .isNotEmpty();
            for (String value : target.getValue()) {
                client.get(prefix + value);
                SqlStatementCounter.Measured<ApiResponse> existing = measure(() -> client.get(prefix + value));
                softly.assertThat(existing.result().status()).as("%s%s", prefix, value).isEqualTo(404);
                softly.assertThat(appStatements(existing)).as("%s%s — 없는 ID 와 같은 SQL(수·순서·모양)", prefix, value)
                        .isEqualTo(appStatements(unknown));
            }
        }
        softly.assertAll();
    }

    /** 세션 저장소(Spring Session JDBC) 문장을 뺀 앱의 문장 — 요청마다 같은 세션 문장은 비교의 소음이다. */
    private static List<String> appStatements(SqlStatementCounter.Measured<?> measured) {
        return measured.statements().stream().filter(sql -> !sql.contains("SPRING_SESSION")).toList();
    }

    // ── 컨테이너를 건너뛴 짝 없는 서로게이트 (Phase 6 인계 — 앱 계층) ─────────────────────────────

    /**
     * 짝 없는 서로게이트가 쿼리 값으로 앱에 닿으면(서블릿 컨테이너가 그대로 넘긴다고 가정 — MockMvc {@code param}) 대시보드의 UUID·enum·
     * 정렬·날짜·담당자 파라미터는 400 이고 500 이 아니다. 실제 Tomcat 은 그런 값을 넘기지 않는다 — 잘못된 UTF-8 퍼센트 인코딩은 앱 전에
     * 디코딩 실패(P7-S-01 — {@code Phase7QueryDecodingHttpSecurityTest}). <b>관찰</b>: 검색어 {@code q}({@code listProjects}·{@code listTasks})
     * 의 짝 없는 서로게이트는 거부되지 않고 드라이버가 {@code ?}(0x3F)로 바꿔 {@code LIKE} 에 쓴다(P6-S-06 과 같은 기제 — 본문만 고쳤다)
     * — "a?b" 이름이 맞는다. 컨테이너가 넘기지 않아 실제 영향은 없다(지금 동작을 고정한다).
     */
    @Test
    void unpairedSurrogatesThatReachQueryParametersAreRejectedOrObservedButNever500() {
        Client client = user.browser();
        SoftAssertions softly = new SoftAssertions();
        Map<String, String> rejected = new LinkedHashMap<>();
        rejected.put(OVERVIEW, "workspaceId");
        rejected.put(MY_TASKS, "projectId");
        rejected.put(MY_TASKS + "?a=1", "sort");
        rejected.put(MY_TASKS + "?b=1", "statusCategory");
        rejected.put(MY_TASKS + "?c=1", "dueBefore");
        rejected.put(OVERDUE, "assigneeId");
        for (String value : List.of("\uD800", "a\uDC00b", "\uDBFF")) {
            rejected.forEach((path, parameter) -> {
                ApiResponse response = client.perform(HttpMethod.GET, MockMvcRequestBuilders.get(path)
                        .param(parameter, value));
                softly.assertThat(response.status()).as("%s %s=%s", path, parameter, escape(value)).isEqualTo(400);
                softly.assertThat(SecurityWorld.fieldErrorPaths(response)).as(path).containsExactly(parameter);
            });
        }
        String marker = "p7in-srg-" + UUID.randomUUID().toString().substring(0, 6);
        String question = createProject(lead, workspace, marker + " a?b");
        String plain = createProject(lead, workspace, marker + " ab");
        addProjectMember(lead, question, user, "VIEWER");
        addProjectMember(lead, plain, user, "VIEWER");
        ApiResponse search = client.perform(HttpMethod.GET, MockMvcRequestBuilders.get(PROJECTS)
                .param("q", marker + " a\uD800b"));
        softly.assertThat(search.status()).as("q 에 짝 없는 서로게이트 — 500 아님").isEqualTo(200);
        softly.assertThat(search.<List<String>>json("$.items[*].id")).as("관찰 — 검색어가 'a?b' 로 바뀌어 맞는다")
                .containsExactly(question);
        softly.assertAll();
    }

    private static String escape(String value) {
        StringBuilder out = new StringBuilder();
        value.chars().forEach(c -> out.append(c < 0x80 ? String.valueOf((char) c) : String.format("\\u%04X", c)));
        return out.toString();
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────────

    private static <T> SqlStatementCounter.Measured<T> measure(SqlStatementCounter.ThrowingSupplier<T> action) {
        try {
            return SqlStatementCounter.measure(action);
        } catch (Exception e) {
            throw e instanceof RuntimeException runtime ? runtime : new IllegalStateException(e);
        }
    }

    /** 측정한 문장 중 {@code tasks} 를 읽는 것. */
    private static List<String> taskStatements(SqlStatementCounter.Measured<?> measured) {
        List<String> statements = new ArrayList<>();
        for (String sql : measured.statements()) {
            if (sql.contains(" tasks ") || sql.contains("FROM tasks")) {
                statements.add(sql);
            }
        }
        return statements;
    }
}
