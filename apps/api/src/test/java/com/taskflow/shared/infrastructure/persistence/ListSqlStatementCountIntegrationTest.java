package com.taskflow.shared.infrastructure.persistence;

import static com.taskflow.support.api.ProjectWorld.addTeamMember;
import static com.taskflow.support.api.ProjectWorld.addWorkspaceMember;
import static com.taskflow.support.api.ProjectWorld.createProject;
import static com.taskflow.support.api.ProjectWorld.createTeam;
import static com.taskflow.support.api.ProjectWorld.createWorkspace;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.shared.domain.IdGenerator;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.SqlStatementCounter;
import com.taskflow.support.SqlStatementCounter.Measured;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.MilestoneApi;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 목록 SQL 수가 결과 행 수에 비례하지 않는다 (NFR-124 "N+1 없음", 테스트 전략 E-19 — §12·§13.4). 같은 요청을 결과 20행·100행으로
 * 보내고 요청 하나가 실행한 SQL 문장 수({@link SqlStatementCounter} — 요청 스레드 기준)가 같은지 본다. 인증·접근 판정처럼 요청마다
 * 일정한 문장은 빼지 않는다 — 두 수에 똑같이 들어 있다. 행마다 붙는 정보(담당자 이름·상태·부모·하위 수·Task 집계·구성원 수)가
 * 행마다 조회되면 100행 쪽이 커진다. 측정 전에 같은 요청을 한 번씩 보내 둔다(예열).
 *
 * <p>⚠ 세션 저장소(Spring Session JDBC, {@code SPRING_SESSION*})의 문장만은 비교에서 뺀다 — 행 수가 아니라 <b>응답 크기</b>에 따라
 * 한 번 더 실행된다. 응답 본문이 버퍼(MockMvc 4KB, Tomcat 기본 8KB)를 넘으면 {@code SessionRepositoryFilter} 가 응답 확정 시점에
 * 세션을 먼저 저장하고(요청 세션 캐시를 비운다) 필터 끝에서 한 번 더 커밋하며 요청 세션을 다시 읽는다(세션 SELECT +1). 실측: 20행
 * 응답이 4KB 미만인 구성원 목록 셋에서 100행 쪽만 세션 SELECT 가 2번(나머지 목록은 20행부터 4KB 를 넘어 둘 다 2번). 행이 더 늘어도
 * +1 에서 멈추므로 N+1 이 아니다. 출력에는 세션 문장을 포함한 전체 수도 함께 남긴다.
 *
 * <p>페이지가 있는 목록({@code listProjects}·{@code listTasks}·{@code listWorkspaceMembers})은 101건 이상인 같은 범위를
 * {@code size=20}·{@code size=100} 으로, 페이지 없는 목록({@code listProjectMembers}·{@code listTeams}·{@code listTeamMembers})은 20건·
 * 100건인 두 범위로 잰다. 보드·타임라인({@code getBoard}·{@code getTimeline} — 페이지 없는 구조화 응답, P5-T01)은 Task 20개인 "프로젝트 20"
 * 과 "프로젝트 100" 을 같은 검색어({@code q=crowd-task-0} — 각각 20·100건)로 잰다(카드·막대마다 담당자·상태·부모·하위 수·마일스톤,
 * 타임라인은 의존성 간선·경고와 {@code Timeline.milestones} 의 집계까지). 두 프로젝트의 그 20·100건은 모두 마일스톤 하나에 연결돼 있어
 * ({@code TaskSummary.milestone}·집계가 행마다 조회되면 100 쪽이 커진다 — P5-T02 2단계) 같은 마일스톤의 {@code milestoneId} 필터로도
 * 리스트·보드·타임라인을 잰다(필터의 Task ID 집합 20·100). 픽스처는 공개 API 로 만든다(DI-4 — 사용자 101명·팀 120개·프로젝트 100개·
 * Task 130개·의존성 36개·마일스톤 2개(연결 20·100), 클래스당 한 번).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Tag("NFR-124")
class ListSqlStatementCountIntegrationTest extends IntegrationTest {

    private static final int FEW = 20;
    private static final int MANY = 100;
    private static final int TASKS = 110;
    private static final int MEMBER_ADDS_PER_ACTOR = 30;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    IdGenerator ids;

    private RegisteredUser owner;
    private RegisteredUser lead;
    private String workspace;
    private String smallWorkspace;
    private String bigTeam;
    private String smallTeam;
    private String bigProject;
    private String smallProject;
    private String bigMilestone;
    private String smallMilestone;

    /**
     * 워크스페이스 W: OWNER + ADMIN 3명·MEMBER 97명(구성원 101), 팀 100개(그중 "팀 100" 은 100명·"팀 20" 은 20명), 프로젝트 100개(그중
     * "프로젝트 100" 은 구성원 100명·Task 110개 — 담당자·참여자·상태 둘·우선순위 둘·마감일·하위 Task 10개, "프로젝트 20" 은 구성원
     * 20명, 열 개 중 하나에 Task 1개). 워크스페이스 W20: 팀 20개.
     */
    @BeforeAll
    void createCrowd() {
        TestApi api = new TestApi(mockMvc);
        owner = api.register("crowd-owner");
        workspace = createWorkspace(owner, "군중 W");
        List<RegisteredUser> people = IntStream.range(0, MANY)
                .mapToObj(i -> api.register("crowd", "ko", "군중 %03d".formatted(i))).toList();
        // 레이트 리밋 member-add:actor 는 행위자당 10분에 30회(D-047 기본값 그대로) — 행위자를 나눈다(DI-7): OWNER 가 처음 30명(그중
        // 셋은 ADMIN)을, 그 ADMIN 셋이 나머지를 30명씩 추가한다.
        List<RegisteredUser> adders = List.of(owner, people.get(0), people.get(1), people.get(2));
        for (int i = 0; i < MANY; i++) {
            addWorkspaceMember(adders.get(i / MEMBER_ADDS_PER_ACTOR), workspace, people.get(i), i < 3 ? "ADMIN" : "MEMBER");
        }

        bigTeam = createTeam(owner, workspace, "팀 100");
        smallTeam = createTeam(owner, workspace, "팀 20");
        for (int i = 2; i < MANY; i++) {
            createTeam(owner, workspace, "팀 %03d".formatted(i));
        }
        people.forEach(person -> addTeamMember(owner, bigTeam, person));
        people.subList(0, FEW).forEach(person -> addTeamMember(owner, smallTeam, person));
        smallWorkspace = createWorkspace(owner, "군중 W20");
        for (int i = 0; i < FEW; i++) {
            createTeam(owner, smallWorkspace, "작은 팀 %02d".formatted(i));
        }

        lead = people.getFirst();
        bigProject = createProject(lead, workspace, "프로젝트 100");
        smallProject = createProject(lead, workspace, "프로젝트 20");
        addFromTeam(bigProject, bigTeam);
        addFromTeam(smallProject, smallTeam);
        for (int i = 2; i < MANY; i++) {
            String project = createProject(owner, workspace, "프로젝트 %03d".formatted(i));
            if (i % 10 == 0) {
                TaskApi.createTask(owner, project, "집계용 Task");
            }
        }
        List<String> bigTopLevel = createTasks(people);
        List<String> smallAll = new ArrayList<>();
        List<String> smallTopLevel = createSmallProjectTasks(people, smallAll);
        for (int i = 0; i < 30; i++) {
            TaskApi.dependency(lead, bigTopLevel.get(i), bigTopLevel.get(i + 1));
        }
        for (int i = 0; i < 6; i++) {
            TaskApi.dependency(lead, smallTopLevel.get(i), smallTopLevel.get(i + 1));
        }
        // 보드·타임라인이 재는 crowd-task-0xx 전부(20·100)를 마일스톤 하나에 — 연결 요청 한 번에 최대 100개(계약)
        smallMilestone = MilestoneApi.createMilestone(lead, smallProject, "crowd 20", "2026-12-01");
        MilestoneApi.link(lead, smallMilestone, smallAll).expectStatus(200);
        bigMilestone = MilestoneApi.createMilestone(lead, bigProject, "crowd 100", "2026-12-01");
        MilestoneApi.link(lead, bigMilestone, bigTopLevel).expectStatus(200);
    }

    @Test
    void listProjectsWithTaskCounts() throws Exception {
        String path = "/api/v1/projects?workspaceId=" + workspace;
        assertConstant("listProjects (taskCounts)", owner, path + "&size=" + FEW, path + "&size=" + MANY);
        assertConstant("listProjects (sort=dueDate,desc)", owner, path + "&sort=dueDate,desc&size=" + FEW,
                path + "&sort=dueDate,desc&size=" + MANY);
    }

    @Test
    void listTasks() throws Exception {
        String path = "/api/v1/projects/" + bigProject + "/tasks?";
        assertConstant("listTasks (기본 정렬)", lead, path + "size=" + FEW, path + "size=" + MANY);
        String filtered = path + "priority=HIGH&priority=LOW&statusCategory=NOT_STARTED&statusCategory=IN_PROGRESS"
                + "&q=crowd&sort=dueDate,asc&sort=title,desc&size=";
        assertConstant("listTasks (필터 4종 + q + 정렬 2키)", lead, filtered + FEW, filtered + MANY);
    }

    @Test
    void listProjectMembers() throws Exception {
        assertConstant("listProjectMembers", lead, "/api/v1/projects/" + smallProject + "/members",
                "/api/v1/projects/" + bigProject + "/members");
    }

    @Test
    void listTeams() throws Exception {
        assertConstant("listTeams (memberCount)", owner, "/api/v1/workspaces/" + smallWorkspace + "/teams",
                "/api/v1/workspaces/" + workspace + "/teams");
    }

    @Test
    void listTeamMembers() throws Exception {
        assertConstant("listTeamMembers", owner, "/api/v1/teams/" + smallTeam + "/members",
                "/api/v1/teams/" + bigTeam + "/members");
    }

    @Test
    void listWorkspaceMembers() throws Exception {
        String path = "/api/v1/workspaces/" + workspace + "/members?size=";
        assertConstant("listWorkspaceMembers", owner, path + FEW, path + MANY);
    }

    /** 보드 — 카드(열의 합) 20·100. 기본 정렬, 그리고 필터 2종 + 정렬 2키. 열·전환 규칙 조회는 요청마다 일정하다. */
    @Test
    void getBoard() throws Exception {
        String query = "/board?q=crowd-task-0";
        assertConstant("getBoard (기본 정렬)", lead, projectPath(smallProject) + query, projectPath(bigProject) + query,
                "$.columns[*].tasks[*]");
        String filtered = query + "&priority=HIGH&priority=LOW&unassigned=false&sort=dueDate,asc&sort=title,desc";
        assertConstant("getBoard (필터 + 정렬 2키)", lead, projectPath(smallProject) + filtered,
                projectPath(bigProject) + filtered, "$.columns[*].tasks[*]");
    }

    /** 타임라인 — 막대 20·100, 의존성 간선(6·30)과 경고는 한 번 읽은 간선으로 메모리에서 거른다. */
    @Test
    void getTimeline() throws Exception {
        String query = "/timeline?q=crowd-task-0";
        assertConstant("getTimeline (간선·경고)", lead, projectPath(smallProject) + query, projectPath(bigProject) + query,
                "$.tasks[*]");
    }

    /**
     * 연결이 많은 타임라인 — 막대 20·100 이 전부 마일스톤에 연결돼 있다: 막대마다 {@code TaskSummary.milestone}(ID 묶음 한 번), 마일스톤의
     * {@code taskCounts} 는 연결 20·100건의 집계(SPI 2문장 + 집계 1문장 — 연결 수와 무관).
     */
    @Test
    void getTimelineWithManyMilestoneLinks() throws Exception {
        String query = "/timeline?q=crowd-task-0";
        List<ApiResponse> responses = assertConstant("getTimeline (연결 20·100 + 마일스톤 집계)", lead,
                projectPath(smallProject) + query, projectPath(bigProject) + query, "$.tasks[*]");
        for (int i = 0; i < 2; i++) {
            ApiResponse timeline = responses.get(i);
            String milestone = i == 0 ? smallMilestone : bigMilestone;
            int linked = i == 0 ? FEW : MANY;
            assertThat(timeline.<List<String>>json("$.milestones[*].id")).containsExactly(milestone);
            assertThat(timeline.<Integer>json("$.milestones[0].taskCounts.total")).as("연결 %d건의 집계", linked)
                    .isEqualTo(linked);
            assertThat(timeline.<List<String>>json("$.tasks[*].milestone.id")).as("막대마다 연결된 마일스톤")
                    .hasSize(linked).containsOnly(milestone);
        }
    }

    /**
     * 마일스톤 필터({@code milestoneId} — SPI 가 준 Task ID 20·100건으로 거른다, D-064)가 있는 리스트·보드·타임라인. 리스트는 같은
     * 마일스톤(연결 100)을 {@code size=20}·{@code size=100} 으로, 보드·타임라인은 두 프로젝트의 마일스톤(연결 20·100)으로 잰다.
     */
    @Test
    void milestoneFilteredViews() throws Exception {
        String list = projectPath(bigProject) + "/tasks?milestoneId=" + bigMilestone + "&size=";
        assertConstant("listTasks (milestoneId)", lead, list + FEW, list + MANY);
        assertConstant("getBoard (milestoneId)", lead, projectPath(smallProject) + "/board?milestoneId=" + smallMilestone,
                projectPath(bigProject) + "/board?milestoneId=" + bigMilestone, "$.columns[*].tasks[*]");
        List<ApiResponse> timelines = assertConstant("getTimeline (milestoneId)", lead,
                projectPath(smallProject) + "/timeline?milestoneId=" + smallMilestone,
                projectPath(bigProject) + "/timeline?milestoneId=" + bigMilestone, "$.tasks[*]");
        assertThat(timelines.getLast().<List<String>>json("$.tasks[*].milestone.id")).containsOnly(bigMilestone);
    }

    /**
     * AC-388 (WBS-07 — D-130·D-131): Task 20·100·2,000 개를 5단계 트리로 묶은 세 프로젝트에서 같은 요청이 같은 수의 문장을 낸다 — 읽기
     * ({@code listTasks}·{@code getBoard}·{@code getTimeline}·깊이 4 잎의 {@code getTask}·WBS-08 의 {@code getTaskTree} 와 {@code rootTaskId}·
     * {@code leafOnly} 필터)는 골격 문장이 정확히 하나, 깊이 4 잎의 쓰기 응답
     * ({@code changeTaskSchedule}·{@code moveTask})은 골격도 프로젝트 범위 훑기도 없다(사슬 문장만). 사슬(뿌리 → 깊이 4 잎 L, 그 형제 L2)은
     * API 로, 나머지(날짜 없는 Task — 요약 날짜 불변식을 깨지 않는다)는 빠르게 SQL 로 넣는다(앱이 만들 수 있는 행 — 깊이 ≤ 4, 자식 4, 자손
     * 340 — DI-4). 쓰기는 같은 순서로 세 프로젝트에 같은 일을 한다(예열 한 번 뒤 측정).
     */
    @Test
    @Tag("AC-388")
    void theSameStatementCountAt20_100And2000TasksIncludingWriteResponses() throws Exception {
        int[] sizes = {20, 100, 2_000};
        Map<String, List<Integer>> counts = new LinkedHashMap<>();
        Map<String, List<List<String>>> statements = new LinkedHashMap<>();
        for (int size : sizes) {
            TreeProject tree = treeProject(size);
            String path = projectPath(tree.project());
            Map<String, java.util.function.Supplier<ApiResponse>> reads = new LinkedHashMap<>();
            reads.put("listTasks", () -> lead.browser().get(path + "/tasks?size=20"));
            reads.put("getBoard", () -> lead.browser().get(path + "/board"));
            reads.put("getTimeline", () -> lead.browser().get(path + "/timeline"));
            reads.put("getTask (깊이 4)", () -> TaskApi.get(lead, tree.leaf()));
            // WBS-08: 트리(필터 없음 — 전체, q — 맞는 깊이 4 형제 + 조상 맥락 넷), rootTaskId·leafOnly 를 건 리스트·보드·타임라인
            reads.put("getTaskTree", () -> lead.browser().get(path + "/task-tree"));
            reads.put("getTaskTree (q 맥락)", () -> lead.browser().get(path + "/task-tree?q=" + "형제"));
            reads.put("listTasks (rootTaskId·leafOnly)", () -> lead.browser().get(path + "/tasks?size=20&rootTaskId="
                    + tree.root() + "&leafOnly=true"));
            reads.put("getBoard (rootTaskId)", () -> lead.browser().get(path + "/board?rootTaskId=" + tree.root()));
            reads.put("getTimeline (leafOnly)", () -> lead.browser().get(path + "/timeline?leafOnly=true"));
            for (Map.Entry<String, java.util.function.Supplier<ApiResponse>> read : reads.entrySet()) {
                read.getValue().get().expectStatus(200);
                record(counts, statements, read.getKey(), SqlStatementCounter.measure(() -> read.getValue().get()));
            }
            scheduleBody(tree.leaf(), "2026-12-01", "2026-12-03").get().expectStatus(200);
            java.util.function.Supplier<ApiResponse> schedule = scheduleBody(tree.leaf(), "2026-12-02", "2026-12-05");
            Measured<ApiResponse> scheduled = SqlStatementCounter.measure(schedule::get);
            assertThat(scheduled.result().<Integer>json("$.depth")).isEqualTo(4);
            assertThat(scheduled.result().<String>json("$.wbsCode")).isEqualTo("1.1.1.1.1");
            assertThat(scheduled.result().<Object>json("$.progress")).isNull();
            record(counts, statements, "changeTaskSchedule (깊이 4 잎)", scheduled);
            moveBody(tree.leaf(), tree.sibling()).get().expectStatus(200);
            java.util.function.Supplier<ApiResponse> move = moveBody(tree.leaf(), null);
            Measured<ApiResponse> moved = SqlStatementCounter.measure(move::get);
            assertThat(moved.result().<String>json("$.wbsCode")).as("맨 앞으로").isEqualTo("1.1.1.1.1");
            assertThat(moved.result().<Integer>json("$.depth")).isEqualTo(4);
            record(counts, statements, "moveTask (깊이 4 잎)", moved);
            assertThat(TaskApi.get(lead, tree.root()).<Map<String, Object>>json("$.progress"))
                    .as("전제: 뿌리의 진척은 골격 전체를 센다 — 크기 %d", size).isNotNull();
        }
        for (Map.Entry<String, List<Integer>> entry : counts.entrySet()) {
            String operation = entry.getKey();
            List<List<String>> measured = statements.get(operation);
            System.out.printf("AC-388 %-30s 20 · 100 · 2,000 Task → %s문장%n", operation, entry.getValue());
            assertThat(entry.getValue()).as("%s — 세 크기의 문장 수가 같다(AC-388)%n20: %s%n2,000: %s", operation,
                    measured.getFirst(), measured.getLast()).containsOnly(entry.getValue().getFirst());
            boolean write = operation.startsWith("changeTaskSchedule") || operation.startsWith("moveTask");
            for (List<String> sqls : measured) {
                List<String> scans = sqls.stream()
                        .filter(sql -> PROJECT_SCAN.matcher(sql).matches() || sql.contains(SKELETON_INDEX)).toList();
                if (write) {
                    assertThat(scans).as("%s — 쓰기 응답은 골격·프로젝트 범위 훑기가 없다(D-131)", operation).isEmpty();
                } else {
                    assertThat(scans).as("%s — 골격 문장 정확히 하나(D-130)", operation).hasSize(1)
                            .allSatisfy(sql -> assertThat(sql).contains(SKELETON_INDEX));
                }
            }
        }
    }

    private static void record(Map<String, List<Integer>> counts, Map<String, List<List<String>>> statements,
            String operation, Measured<ApiResponse> measured) {
        assertThat(measured.result().status()).as(operation + " — " + measured.result().body()).isEqualTo(200);
        List<String> sqls = withoutSessionStore(measured.statements());
        counts.computeIfAbsent(operation, key -> new ArrayList<>()).add(sqls.size());
        statements.computeIfAbsent(operation, key -> new ArrayList<>()).add(sqls);
    }

    /** 일정 변경 요청 — version 은 측정 밖에서 미리 읽는다(읽기 요청의 문장이 섞이지 않게). */
    private java.util.function.Supplier<ApiResponse> scheduleBody(String taskId, String startDate, String dueDate) {
        Map<String, Object> body = Map.of("version", TaskApi.version(lead, taskId), "startDate", startDate,
                "dueDate", dueDate);
        return () -> lead.browser().patch(TaskApi.schedulePath(taskId), body);
    }

    /** 같은 부모 안의 이동 요청 — version·부모는 측정 밖에서 미리 읽는다. */
    private java.util.function.Supplier<ApiResponse> moveBody(String taskId, String afterTaskId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("version", TaskApi.version(lead, taskId));
        body.put("parentTaskId", jdbc.sql("SELECT parent_task_id FROM tasks WHERE id = :id")
                .param("id", UUID.fromString(taskId)).query(UUID.class).single().toString());
        body.put("afterTaskId", afterTaskId);
        return () -> lead.browser().post(TaskApi.taskPath(taskId) + "/move", body);
    }

    /** 프로젝트 범위만 거는 {@code tasks} 문장(골격 — D-130 — 같은 모양). {@code TaskMoveIntegrationTest} 와 같은 식. */
    private static final java.util.regex.Pattern PROJECT_SCAN = java.util.regex.Pattern.compile(
            "(?i).*\\bFROM tasks\\b( FORCE INDEX \\([^)]*\\))? WHERE project_id = \\?( AND archived_at IS NULL)?( ORDER BY [^?]*)?$");
    private static final String SKELETON_INDEX = "ix_tasks__project_id_archived_at_parent_task_id_wbs_position";

    private record TreeProject(String project, String root, String leaf, String sibling) {
    }

    /**
     * Task {@code size} 개 프로젝트 — API 로 뿌리 R → A → B → C → 깊이 4 잎 L 과 L 의 형제 L2(6개, R 이 최상위 첫째라 L 의 코드는
     * {@code 1.1.1.1.1}), 나머지는 SQL 로: 최상위 아래 4갈래 5단계 묶음(한 묶음 1 + 4 + 16 + 64 + 256 = 341)을 앞에서부터 채운다 — 상태는
     * 할 일·완료(완료 시각)·취소가 섞이고 날짜는 없다.
     */
    private TreeProject treeProject(int size) {
        String project = createProject(lead, workspace, "트리 " + size);
        List<String> chain = new ArrayList<>();
        String parent = null;
        for (int depth = 0; depth < 5; depth++) {
            Map<String, Object> fields = new LinkedHashMap<>();
            if (parent != null) {
                fields.put("parentTaskId", parent);
            }
            parent = TaskApi.createTask(lead, project, "사슬 " + depth, fields).json("$.id");
            chain.add(parent);
        }
        String sibling = TaskApi.createTask(lead, project, "사슬 형제", Map.of("parentTaskId", chain.get(3))).json("$.id");
        UUID projectId = UUID.fromString(project);
        Map<String, UUID> statuses = new LinkedHashMap<>();
        jdbc.sql("SELECT id, category FROM workflow_statuses WHERE project_id = :p AND archived_at IS NULL ORDER BY position")
                .param("p", projectId)
                .query((rs, rowNum) -> Map.entry(rs.getString("category"), JdbcValues.getUuid(rs, "id")))
                .list()
                .forEach(status -> statuses.putIfAbsent(status.getKey(), status.getValue()));
        int bulk = size - chain.size() - 1;
        List<UUID> made = new ArrayList<>();
        List<String> rows = new ArrayList<>();
        for (int n = 0; n < bulk; n++) {
            int inTree = n % 341;
            UUID id = ids.newId();
            UUID parentId = inTree == 0 ? null : made.get(n - inTree + (inTree - 1) / 4);
            long wbsPosition = 65_536L * (inTree == 0 ? n / 341 + 2 : (inTree - 1) % 4 + 1);
            String category = List.of("NOT_STARTED", "DONE", "NOT_STARTED", "CANCELLED").get(n % 4);
            String at = "'2026-10-01 00:00:00.000000'";
            rows.add("('%s', '%s', %s, '%s', '%s', '트리 %04d', %d, %d, %s, '%s', %s, %s)".formatted(id, projectId,
                    parentId == null ? "NULL" : "'" + parentId + "'", statuses.get(category), category, n,
                    65_536L * (n + 1), wbsPosition, category.equals("DONE") ? at : "NULL", lead.id(), at, at));
            made.add(id);
        }
        for (int from = 0; from < rows.size(); from += 500) {
            jdbc.sql("""
                    INSERT INTO tasks (id, project_id, parent_task_id, status_id, status_category, title, position, wbs_position,
                                       completed_at, created_by, created_at, updated_at)
                    VALUES\s""" + String.join(", ", rows.subList(from, Math.min(from + 500, rows.size())))).update();
        }
        assertThat(jdbc.sql("SELECT COUNT(*) FROM tasks WHERE project_id = :p").param("p", projectId).query(Long.class)
                .single()).as("전제: Task %d개", size).isEqualTo(size);
        return new TreeProject(project, chain.getFirst(), chain.getLast(), sibling);
    }

    // ── 측정 ───────────────────────────────────────────────────────────────────────

    /** 결과 20행·100행 요청이 같은 수의 SQL(세션 저장소 문장 제외)을 실행한다 — 다르면 문장별 실행 횟수를 보여 준다. */
    private List<ApiResponse> assertConstant(String operation, RegisteredUser viewer, String fewPath, String manyPath)
            throws Exception {
        return assertConstant(operation, viewer, fewPath, manyPath, "$.items");
    }

    /**
     * @param rowsPath 응답에서 "행"을 고르는 JsonPath(목록은 {@code $.items}, 보드는 열의 카드, 타임라인은 막대)
     * @return 측정한 두 응답(20행, 100행 순)
     */
    private List<ApiResponse> assertConstant(String operation, RegisteredUser viewer, String fewPath, String manyPath,
            String rowsPath) throws Exception {
        viewer.browser().get(fewPath).expectStatus(200);
        viewer.browser().get(manyPath).expectStatus(200);
        Measured<ApiResponse> few = SqlStatementCounter.measure(() -> viewer.browser().get(fewPath));
        Measured<ApiResponse> many = SqlStatementCounter.measure(() -> viewer.browser().get(manyPath));
        assertThat(few.result().expectStatus(200).<List<Object>>json(rowsPath)).as("전제: 20행").hasSize(FEW);
        assertThat(many.result().expectStatus(200).<List<Object>>json(rowsPath)).as("전제: 100행").hasSize(MANY);
        List<String> fewQueries = withoutSessionStore(few.statements());
        List<String> manyQueries = withoutSessionStore(many.statements());
        System.out.printf("E-19 %-36s 20행 %d문장(+세션 %d) · 100행 %d문장(+세션 %d) | 100행 순서: %s%n", operation,
                fewQueries.size(), few.count() - fewQueries.size(), manyQueries.size(),
                many.count() - manyQueries.size(), many.statements().stream().map(sql -> sql.substring(0,
                        Math.min(sql.length(), 40))).toList());
        assertThat(manyQueries).as("%s — SQL 수가 결과 행 수에 비례한다(N+1)%n20행: %s%n100행: %s", operation,
                few.histogram(), many.histogram()).hasSameSizeAs(fewQueries);
        return List.of(few.result(), many.result());
    }

    /** 세션 저장소(Spring Session JDBC) 문장을 뺀다 — 응답 크기에 따라 흔들린다(클래스 설명). */
    private static List<String> withoutSessionStore(List<String> statements) {
        return statements.stream().filter(sql -> !sql.toUpperCase(Locale.ROOT).contains("SPRING_SESSION")).toList();
    }

    // ── 픽스처 ─────────────────────────────────────────────────────────────────────

    private void addFromTeam(String project, String team) {
        lead.browser().post("/api/v1/projects/" + project + "/members/from-team",
                Map.of("teamId", team, "role", "MEMBER")).expectStatus(200);
    }

    private static String projectPath(String projectId) {
        return "/api/v1/projects/" + projectId;
    }

    /**
     * 프로젝트 100 의 Task 110개 — 담당자·참여자 둘·상태(시작 전/진행 중)·우선순위(HIGH/LOW)·마감일(열에 하나는 없음)·하위 10. 최상위
     * 100개의 ID 를 생성 순으로 돌려준다.
     */
    private List<String> createTasks(List<RegisteredUser> people) {
        Map<String, UUID> statuses = new LinkedHashMap<>();
        jdbc.sql("SELECT id, category FROM workflow_statuses WHERE project_id = :p AND archived_at IS NULL ORDER BY position")
                .param("p", UUID.fromString(bigProject))
                .query((rs, rowNum) -> Map.entry(rs.getString("category"), JdbcValues.getUuid(rs, "id")))
                .list()
                .forEach(status -> statuses.putIfAbsent(status.getKey(), status.getValue()));
        List<String> topLevel = new ArrayList<>();
        for (int i = 0; i < TASKS; i++) {
            Map<String, Object> fields = new LinkedHashMap<>();
            fields.put("assigneeId", people.get(i % MANY).id().toString());
            fields.put("participantIds", List.of(people.get((i + 1) % MANY).id().toString(),
                    people.get((i + 2) % MANY).id().toString()));
            fields.put("priority", i % 2 == 0 ? "HIGH" : "LOW");
            fields.put("statusId", statuses.get(i % 2 == 0 ? "NOT_STARTED" : "IN_PROGRESS").toString());
            if (i % 10 != 9) {
                fields.put("dueDate", LocalDate.of(2026, 11, 1).plusDays(i % 30).toString());
            }
            if (i >= MANY) {
                fields.put("parentTaskId", topLevel.get(i - MANY));
            }
            String id = TaskApi.createTask(lead, bigProject, "crowd-task-%03d".formatted(i), fields).json("$.id");
            if (i < MANY) {
                topLevel.add(id);
            }
        }
        return topLevel;
    }

    /**
     * 프로젝트 20 의 Task 20개(보드·타임라인 E-19 의 "20행") — 제목 {@code crowd-task-000~019}, 프로젝트 100 과 같은 모양(담당자·참여자·
     * 상태 둘·우선순위 HIGH/LOW·마감일·일부 시작일)에 하위 4개(부모 = 처음 넷). 최상위 16개의 ID 를 생성 순으로 돌려주고, 20개 전부는
     * {@code all} 에 담는다.
     */
    private List<String> createSmallProjectTasks(List<RegisteredUser> people, List<String> all) {
        Map<String, UUID> statuses = new LinkedHashMap<>();
        jdbc.sql("SELECT id, category FROM workflow_statuses WHERE project_id = :p AND archived_at IS NULL ORDER BY position")
                .param("p", UUID.fromString(smallProject))
                .query((rs, rowNum) -> Map.entry(rs.getString("category"), JdbcValues.getUuid(rs, "id")))
                .list()
                .forEach(status -> statuses.putIfAbsent(status.getKey(), status.getValue()));
        List<String> topLevel = new ArrayList<>();
        for (int i = 0; i < FEW; i++) {
            Map<String, Object> fields = new LinkedHashMap<>();
            fields.put("assigneeId", people.get(i % FEW).id().toString());
            fields.put("participantIds", List.of(people.get((i + 1) % FEW).id().toString()));
            fields.put("priority", i % 2 == 0 ? "HIGH" : "LOW");
            fields.put("statusId", statuses.get(i % 2 == 0 ? "NOT_STARTED" : "IN_PROGRESS").toString());
            fields.put("dueDate", LocalDate.of(2026, 11, 10).plusDays(i).toString());
            if (i % 3 == 0) {
                fields.put("startDate", LocalDate.of(2026, 11, 1).plusDays(i % 9).toString());
            }
            if (i >= 16) {
                fields.put("parentTaskId", topLevel.get(i - 16));
            }
            String id = TaskApi.createTask(lead, smallProject, "crowd-task-%03d".formatted(i), fields).json("$.id");
            all.add(id);
            if (i < 16) {
                topLevel.add(id);
            }
        }
        return topLevel;
    }
}
