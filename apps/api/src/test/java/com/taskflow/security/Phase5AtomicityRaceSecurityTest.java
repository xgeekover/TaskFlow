package com.taskflow.security;

import static com.taskflow.support.api.MilestoneApi.createMilestone;
import static com.taskflow.support.api.TaskApi.createTask;
import static com.taskflow.support.api.TaskApi.dependency;
import static com.taskflow.support.api.TaskApi.dependencyPath;
import static com.taskflow.support.api.TaskApi.schedulePath;
import static com.taskflow.support.api.TaskApi.statusPath;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.FailureTrigger;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.LockWaits;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.MilestoneApi;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.support.api.WorkflowApi;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * P5-T06 반증 — Phase 5 쓰기의 원자성(테스트 전략 E-17·V-09: 여러 행을 쓰는 동작의 한 단계를 DB 트리거로 실패시키면 아무것도 남지 않고
 * 500 본문은 내부 정보를 숨긴다)과 경쟁(잠금으로 직렬화되는가 — D-064·D-066).
 *
 * <ul>
 *   <li>E-17: 의존성 추가·삭제(두 Task 의 이력 중 두 번째), 연결(세 번째 연결 행·두 번째 이력), 해제(이력), 상태·일정 변경(이력 — 일정은 두
 *       번째 필드), 마일스톤 수정·보관(행 UPDATE).</li>
 *   <li>경쟁(결정적 — 행을 잡아 두고 {@link LockWaits} 로 대기를 확인한 뒤 놓는다): Task 당 100 상한에서 두 추가, 세 Task 순환을 닫는 두
 *       추가 → 매번 하나만 201.</li>
 *   <li><b>P5-S-01 재현(현재 동작 고정)</b>: 의존성 삭제와 Task 보관이 둘 다 프로젝트 공유 잠금만 잡아(D-066 남긴 위험) 보관된 Task 의
 *       의존성이 지워지고 보관 뒤에 이력이 남는다.</li>
 *   <li><b>P5-S-02 재현(현재 동작 고정)</b>: 연결은 요청한 ID 를 프로젝트 소속 확인 <b>전에</b> 기본 키로 잠그며 훑어, 읽을 수 없는
 *       프로젝트의 Task 행에 걸린 잠금을 기다린다(다른 워크스페이스 Task 의 존재·쓰기 중 여부 오라클). 조건에 맞지 않는 행의 잠금은 바로
 *       놓는다(READ COMMITTED) — 잡고 있지는 않다.</li>
 * </ul>
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class Phase5AtomicityRaceSecurityTest extends IntegrationTest {

    private static final long RESPONSE_TIMEOUT_SECONDS = 90;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    DataSource dataSource;

    private SecurityWorld world;
    private ExecutorService pool;

    @BeforeAll
    void createWorld() {
        world = SecurityWorld.create(new TestApi(mockMvc), "p5atom");
    }

    @BeforeEach
    void startPool() {
        pool = Executors.newFixedThreadPool(2);
    }

    @AfterEach
    void stopPool() {
        pool.shutdownNow();
    }

    // ── E-17 — 원자성 ─────────────────────────────────────────────────────────────

    /** 의존성 추가 — 두 번째 이력(선행 Task 쪽) INSERT 가 실패하면 의존성 행도 첫 이력도 남지 않는다. */
    @Test
    @Tag("E-17")
    void addingADependencyIsAllOrNothingWithBothActivities() {
        String project = world.freshProject(world.uniqueName("E-17 의존성 추가"), false);
        String predecessor = createTask(world.member, project, "선행");
        String successor = createTask(world.member, project, "후행");
        Map<String, Object> before = snapshot(project);
        try (FailureTrigger trigger = FailureTrigger.arm(jdbc, "BEFORE INSERT", "task_activities",
                "NEW.task_id = '" + predecessor + "' AND NEW.type = 'DEPENDENCY_ADDED'")) {
            trigger.assertConcealedFailure(TaskApi.addDependency(world.member, successor, predecessor));
        }
        assertThat(snapshot(project)).as("의존성 행·후행 쪽 이력 모두 되돌려졌다").isEqualTo(before);
        TaskApi.addDependency(world.member, successor, predecessor).expectStatus(201);
    }

    /** 의존성 삭제 — 두 번째 이력 INSERT 가 실패하면 의존성은 그대로이고 이력도 없다. */
    @Test
    @Tag("E-17")
    void removingADependencyIsAllOrNothingWithBothActivities() {
        String project = world.freshProject(world.uniqueName("E-17 의존성 삭제"), false);
        String predecessor = createTask(world.member, project, "선행");
        String successor = createTask(world.member, project, "후행");
        String id = dependency(world.member, predecessor, successor);
        Map<String, Object> before = snapshot(project);
        try (FailureTrigger trigger = FailureTrigger.arm(jdbc, "BEFORE INSERT", "task_activities",
                "NEW.task_id = '" + predecessor + "' AND NEW.type = 'DEPENDENCY_REMOVED'")) {
            trigger.assertConcealedFailure(world.member.browser().delete(dependencyPath(successor, id)));
        }
        assertThat(snapshot(project)).as("의존성이 그대로다").isEqualTo(before);
        world.member.browser().delete(dependencyPath(successor, id)).expectStatus(204);
    }

    /**
     * 여러 Task 연결 — 세 번째 연결 행 INSERT 가 실패하거나, 연결 행은 모두 들어간 뒤 두 번째 Task 의 {@code MILESTONE} 이력이 실패하면
     * 아무것도 연결되지 않고 이력도 없다(전부 성공 또는 전부 실패 — 계약 {@code linkMilestoneTasks}).
     */
    @Test
    @Tag("E-17")
    void linkingSeveralTasksIsAllOrNothingIncludingActivities() {
        String project = world.freshProject(world.uniqueName("E-17 연결"), false);
        String milestone = createMilestone(world.manager, project, "연결 대상", "2026-12-01");
        String first = createTask(world.member, project, "첫째");
        String second = createTask(world.member, project, "둘째");
        String third = createTask(world.member, project, "셋째");
        Map<String, Object> before = snapshot(project);
        try (FailureTrigger trigger = FailureTrigger.arm(jdbc, "BEFORE INSERT", "milestone_tasks",
                "NEW.task_id = '" + third + "'")) {
            trigger.assertConcealedFailure(MilestoneApi.link(world.member, milestone, first, second, third));
        }
        assertThat(snapshot(project)).as("세 번째 연결 실패 — 앞의 두 연결도 없다").isEqualTo(before);
        try (FailureTrigger trigger = FailureTrigger.arm(jdbc, "BEFORE INSERT", "task_activities",
                "NEW.task_id = '" + second + "' AND NEW.field = 'MILESTONE'")) {
            trigger.assertConcealedFailure(MilestoneApi.link(world.member, milestone, first, second, third));
        }
        assertThat(snapshot(project)).as("두 번째 이력 실패 — 연결 행·첫 이력 모두 없다").isEqualTo(before);
        MilestoneApi.link(world.member, milestone, first, second, third).expectStatus(200);
    }

    /** 해제 — 이력 INSERT 가 실패하면 연결은 그대로다. */
    @Test
    @Tag("E-17")
    void unlinkingIsAllOrNothingWithItsActivity() {
        String project = world.freshProject(world.uniqueName("E-17 해제"), false);
        String milestone = createMilestone(world.manager, project, "해제 대상", "2026-12-01");
        String task = createTask(world.member, project, "연결된 Task");
        MilestoneApi.link(world.member, milestone, task).expectStatus(200);
        Map<String, Object> before = snapshot(project);
        try (FailureTrigger trigger = FailureTrigger.arm(jdbc, "BEFORE INSERT", "task_activities",
                "NEW.task_id = '" + task + "' AND NEW.field = 'MILESTONE'")) {
            trigger.assertConcealedFailure(MilestoneApi.unlink(world.member, milestone, task));
        }
        assertThat(snapshot(project)).as("연결이 그대로다").isEqualTo(before);
        MilestoneApi.unlink(world.member, milestone, task).expectStatus(204);
    }

    /**
     * 상태 변경(이력 실패) · 일정 변경(두 번째 필드 {@code DUE_DATE} 의 이력 실패 — 앞의 {@code START_DATE} 이력과 Task 행 UPDATE 가
     * 이미 실행된 뒤) → Task 행(상태·{@code completedAt}·날짜·{@code version}·{@code updatedAt})이 그대로다.
     */
    @Test
    @Tag("E-17")
    void statusAndScheduleChangesAreAllOrNothingWithTheirActivities() {
        String project = world.freshProject(world.uniqueName("E-17 상태 일정"), false);
        String done = WorkflowApi.statusId(world.manager, project, "Done");
        String task = createTask(world.member, project, "바뀔 Task");
        Map<String, Object> before = snapshot(project);
        try (FailureTrigger trigger = FailureTrigger.arm(jdbc, "BEFORE INSERT", "task_activities",
                "NEW.task_id = '" + task + "' AND NEW.field = 'STATUS'")) {
            trigger.assertConcealedFailure(world.member.browser().patch(statusPath(task),
                    Map.of("version", 0, "statusId", done)));
        }
        assertThat(snapshot(project)).as("상태 변경 실패 — Task 그대로(completedAt 포함)").isEqualTo(before);
        try (FailureTrigger trigger = FailureTrigger.arm(jdbc, "BEFORE INSERT", "task_activities",
                "NEW.task_id = '" + task + "' AND NEW.field = 'DUE_DATE'")) {
            trigger.assertConcealedFailure(world.member.browser().patch(schedulePath(task),
                    Map.of("version", 0, "startDate", "2026-12-01", "dueDate", "2026-12-09")));
        }
        assertThat(snapshot(project)).as("일정 변경 실패 — 시작일·START_DATE 이력도 없다").isEqualTo(before);
        world.member.browser().patch(schedulePath(task),
                Map.of("version", 0, "startDate", "2026-12-01", "dueDate", "2026-12-09")).expectStatus(200);
    }

    /** 마일스톤 수정·보관 — 행 UPDATE 가 실패하면 500(내부 정보 없음)이고 그대로다. */
    @Test
    @Tag("E-17")
    void milestoneWritesFailClosedAndConcealed() {
        String project = world.freshProject(world.uniqueName("E-17 마일스톤"), false);
        String milestone = createMilestone(world.manager, project, "그대로 둘 마일스톤", "2026-12-01");
        Map<String, Object> before = snapshot(project);
        try (FailureTrigger trigger = FailureTrigger.arm(jdbc, "BEFORE UPDATE", "milestones",
                "NEW.id = '" + milestone + "'")) {
            trigger.assertConcealedFailure(world.manager.browser().patch(MilestoneApi.milestonePath(milestone),
                    Map.of("version", 0, "name", "바뀐 이름", "status", "COMPLETED")));
            trigger.assertConcealedFailure(world.manager.browser().post(MilestoneApi.milestonePath(milestone)
                    + "/archive", Map.of("version", 0)));
        }
        assertThat(snapshot(project)).isEqualTo(before);
    }

    // ── 경쟁 — 잠금으로 직렬화되는가 ─────────────────────────────────────────────────────

    /**
     * Task 당 의존성 100 상한(D-049)의 경쟁 — 후행 S 가 의존성 99개일 때 두 선행을 동시에 걸면(둘 다 프로젝트 행을 기다리게 한 뒤 놓는다)
     * 하나만 201, 다른 하나는 잠근 뒤 센 100 으로 422 {@code LIMIT_EXCEEDED}. 세 Task 순환을 닫는 두 추가(A→B 가 있을 때 B→C 와 C→A)도
     * 하나만 201, 다른 하나는 422 {@code DEPENDENCY_CYCLE}(ADR-009 §3.2 — 잠근 뒤 그래프).
     */
    @Test
    @Tag("L-14")
    @Tag("TS-08")
    void theLimitAndThreeTaskCyclesHoldUnderConcurrentAdds() throws Exception {
        String project = world.freshProject(world.uniqueName("경쟁 상한"), false);
        RegisteredUser member = world.member;
        String successor = createTask(member, project, "꽉 찰 후행");
        for (int i = 0; i < 99; i++) {
            dependency(member, createTask(member, project, "선행 " + i), successor);
        }
        String one = createTask(member, project, "마지막 자리 1");
        String two = createTask(member, project, "마지막 자리 2");
        List<ApiResponse> limit = whileProjectRowIsHeld(project,
                () -> TaskApi.addDependency(member, successor, one),
                () -> TaskApi.addDependency(world.manager, successor, two));
        assertThat(limit).extracting(ApiResponse::status).containsExactlyInAnyOrder(201, 422);
        assertThat(limit).filteredOn(response -> response.status() == 422).singleElement()
                .satisfies(response -> assertThat(response.code()).isEqualTo("LIMIT_EXCEEDED"));
        assertThat(count("SELECT COUNT(*) FROM task_dependencies WHERE successor_task_id = :t OR predecessor_task_id = :t",
                successor)).as("100을 넘지 않는다").isEqualTo(100);

        String a = createTask(member, project, "순환 A");
        String b = createTask(member, project, "순환 B");
        String c = createTask(member, project, "순환 C");
        dependency(member, a, b);
        List<ApiResponse> cycle = whileProjectRowIsHeld(project,
                () -> TaskApi.addDependency(member, c, b), // B → C
                () -> TaskApi.addDependency(world.manager, a, c)); // C → A
        assertThat(cycle).extracting(ApiResponse::status).containsExactlyInAnyOrder(201, 422);
        assertThat(cycle).filteredOn(response -> response.status() == 422).singleElement()
                .satisfies(response -> assertThat(response.code()).isEqualTo("DEPENDENCY_CYCLE"));
    }

    /**
     * <b>P5-S-01 (LOW) 재현 — 현재 동작을 고정한다(D-066 남긴 위험의 실제 영향).</b> 의존성 삭제가 보관 판정을 지나 DELETE 에서 기다리는 사이
     * (의존성 행을 다른 연결이 잡고 있게 한다) 그 의존성의 후행 Task 를 보관하면 — 보관은 프로젝트 공유 잠금 + Task 행만 잡으므로 막히지
     * 않는다 — 삭제가 이어서 커밋된다: <b>보관된 Task 의 의존성이 지워지고</b>(계약: "둘 중 하나라도 보관된 Task 면 409 TASK_ARCHIVED") 그
     * Task 에 {@code DEPENDENCY_REMOVED} 이력이 {@code ARCHIVED} <b>뒤에</b> 남는다. 무결성(고아 간선 없음)·권한(MEMBER 의 정당한 삭제)은
     * 그대로다. 고치면(예: 삭제 직전 두 Task 행을 공유 잠금하고 다시 판정) 이 테스트의 기대를 409 로 바꾼다.
     */
    @Test
    void p5s01ADependencyRemovalCommitsOnATaskArchivedWhileItWaited() throws Exception {
        String project = world.freshProject(world.uniqueName("P5-S-01"), false);
        String predecessor = createTask(world.member, project, "선행");
        String successor = createTask(world.member, project, "보관될 후행");
        String id = dependency(world.member, predecessor, successor);

        ApiResponse removal;
        try (HeldRow held = HeldRow.lock(dataSource, "SELECT id FROM task_dependencies WHERE id = ? FOR UPDATE", id)) {
            Future<ApiResponse> remove = pool.submit(() -> world.member.browser().delete(dependencyPath(predecessor, id)));
            LockWaits.awaitAtLeast(1, "삭제가 보관 판정을 지나 DELETE 에서 의존성 행을 기다려야 한다");
            TaskApi.archive(world.manager, successor).expectStatus(200); // 막히지 않는다 — 공유 잠금 + Task 행
            assertThat(remove.isDone()).as("삭제는 아직 기다리는 중").isFalse();
            held.release();
            removal = remove.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        }
        // 현재 동작(P5-S-01): 204 — 기대(계약)는 409 TASK_ARCHIVED
        removal.expectStatus(204);
        assertThat(count("SELECT COUNT(*) FROM task_dependencies WHERE id = :t", id)).as("의존성이 지워졌다").isZero();
        List<String> types = jdbc.sql("""
                SELECT type FROM task_activities WHERE task_id = :t ORDER BY created_at, id
                """).param("t", UUID.fromString(successor)).query(String.class).list();
        assertThat(types).as("보관된 Task 에 보관 뒤의 의존성 삭제 이력").endsWith("ARCHIVED", "DEPENDENCY_REMOVED");
        assertThat(TaskApi.get(world.manager, successor).<String>json("$.archivedAt")).isNotNull();
    }

    /**
     * <b>P5-S-02 (LOW) 재현 — 현재 동작을 고정한다.</b> MEMBER 가 자기 마일스톤에 <b>다른 워크스페이스</b>의 Task ID 를 섞어 연결을 요청하면,
     * 그 Task 행을 다른 연결이 잡고 있는 동안 요청이 그 잠금을 기다린다({@code TaskRepository.lockByIds} 는 {@code FORCE INDEX (PRIMARY)}
     * 로 요청한 ID 를 훑으며 잠근 뒤 {@code project_id} 로 거른다 — 소속 확인 전 잠금). 결과는 422(없음과 같은 본문)지만 응답이 늦어지는
     * 것으로 "그 ID 가 있고 지금 쓰이는 중"임을 알 수 있다(D-059 응답 시간 오라클보다 결정적). 조건에 맞지 않는 행의 잠금은 READ COMMITTED
     * 라 바로 놓는다 — 내 Task 를 기다리는 동안 남의 Task 행은 잡혀 있지 않다(뒷부분). 고치면(잠그기 전에 잠그지 않는 읽기로 소속을 먼저
     * 판정) 앞부분의 대기가 사라진다 — 그때 이 테스트를 "기다리지 않고 422" 로 바꾼다.
     */
    @Test
    void p5s02LinkingLocksRowsOfTasksTheCallerCannotReadBeforeCheckingTheProject() throws Exception {
        String project = world.freshProject(world.uniqueName("P5-S-02"), false);
        String milestone = createMilestone(world.manager, project, "잠금 마일스톤", "2026-12-01");
        String foreign = createTask(world.outsider, world.outsiderProject, "남의 Task(먼저 만들어 ID 가 작다)");
        String own = createTask(world.member, project, "내 Task");

        ApiResponse waited;
        try (HeldRow held = HeldRow.lock(dataSource, "SELECT id FROM tasks WHERE id = ? FOR UPDATE", foreign)) {
            Future<ApiResponse> link = pool.submit(() -> MilestoneApi.link(world.member, milestone, own, foreign));
            LockWaits.awaitAtLeast(1, "현재 동작: 연결이 읽을 수 없는 Task 의 행 잠금을 기다린다");
            assertThat(link.isDone()).as("남의 Task 잠금을 놓기 전에는 끝나지 않는다").isFalse();
            held.release();
            waited = link.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        }
        waited.expectProblem(422, "TASK_NOT_IN_PROJECT");

        // 잡고 있지는 않다 — 내 Task 행에서 기다리는 동안 남의 Task 행은 바로 잠글 수 있다(READ COMMITTED 의 조건 불일치 행 해제)
        String foreignTwo = createTask(world.outsider, world.outsiderProject, "남의 Task 2");
        String ownTwo = createTask(world.member, project, "내 Task 2");
        try (HeldRow held = HeldRow.lock(dataSource, "SELECT id FROM tasks WHERE id = ? FOR UPDATE", ownTwo)) {
            Future<ApiResponse> link = pool.submit(() -> MilestoneApi.link(world.member, milestone, ownTwo, foreignTwo));
            LockWaits.awaitAtLeast(1, "연결이 내 Task 행을 기다린다");
            assertThat(lockableWithoutWaiting(foreignTwo)).as("남의 Task 행 잠금은 남아 있지 않다").isTrue();
            held.release();
            link.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS).expectProblem(422, "TASK_NOT_IN_PROJECT");
        }
        assertThat(count("SELECT COUNT(*) FROM milestone_tasks WHERE milestone_id = :t", milestone)).isZero();
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────

    private interface Request {
        ApiResponse send() throws Exception;
    }

    /** 프로젝트 행을 잡아 두고 두 요청이 모두 그 잠금을 기다리게 한 뒤 놓는다 — 응답 두 개(500 없음). */
    private List<ApiResponse> whileProjectRowIsHeld(String project, Request first, Request second) throws Exception {
        try (HeldRow held = HeldRow.lock(dataSource, "SELECT id FROM projects WHERE id = ? FOR UPDATE", project)) {
            Future<ApiResponse> one = pool.submit(first::send);
            LockWaits.awaitAtLeast(1, "첫 요청이 프로젝트 행을 기다려야 한다");
            Future<ApiResponse> two = pool.submit(second::send);
            LockWaits.awaitAtLeast(2, "두 번째 요청도 프로젝트 행을 기다려야 한다");
            held.release();
            List<ApiResponse> responses = List.of(one.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS),
                    two.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS));
            for (ApiResponse response : responses) {
                assertThat(response.status()).as("500 없음 — %s", response.body()).isLessThan(500);
            }
            return responses;
        }
    }

    /** 다른 연결이 그 Task 행을 기다리지 않고 잠글 수 있는가({@code NOWAIT} — 잠겨 있으면 곧바로 오류). */
    private boolean lockableWithoutWaiting(String taskId) throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT id FROM tasks WHERE id = ? FOR UPDATE NOWAIT")) {
                statement.setString(1, taskId);
                try (ResultSet rs = statement.executeQuery()) {
                    return rs.next();
                }
            } catch (SQLException lockedNow) {
                return false;
            } finally {
                connection.rollback();
            }
        }
    }

    private long count(String sql, String id) {
        return jdbc.sql(sql).param("t", UUID.fromString(id)).query(Long.class).single();
    }

    /** 프로젝트의 Phase 5 상태 — 실패 전후 비교용. */
    private Map<String, Object> snapshot(String project) {
        UUID id = UUID.fromString(project);
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("tasks", jdbc.sql("""
                SELECT id, status_id, status_category, start_date, due_date, completed_at, position, archived_at, version,
                       updated_at
                  FROM tasks WHERE project_id = :p ORDER BY id
                """).param("p", id).query().listOfRows());
        state.put("dependencies", jdbc.sql("""
                SELECT id, predecessor_task_id, successor_task_id FROM task_dependencies WHERE project_id = :p ORDER BY id
                """).param("p", id).query().listOfRows());
        state.put("milestones", jdbc.sql("""
                SELECT id, name, description, due_date, status, archived_at, version, updated_at
                  FROM milestones WHERE project_id = :p ORDER BY id
                """).param("p", id).query().listOfRows());
        state.put("links", jdbc.sql("""
                SELECT task_id, milestone_id FROM milestone_tasks WHERE project_id = :p ORDER BY task_id
                """).param("p", id).query().listOfRows());
        state.put("activities", jdbc.sql("""
                SELECT task_id, type, field FROM task_activities WHERE project_id = :p ORDER BY id
                """).param("p", id).query().listOfRows());
        return state;
    }

    /** 행 하나를 {@code FOR UPDATE} 로 쥔 별도 연결(앱 풀 — READ COMMITTED). 닫으면 롤백한다(단언이 실패해도 요청들이 끝나게). */
    private static final class HeldRow implements AutoCloseable {

        private final Connection connection;

        private HeldRow(Connection connection) {
            this.connection = connection;
        }

        static HeldRow lock(DataSource dataSource, String sql, String id) throws SQLException {
            Connection connection = dataSource.getConnection();
            connection.setAutoCommit(false);
            HeldRow held = new HeldRow(connection);
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setString(1, id);
                try (ResultSet rs = statement.executeQuery()) {
                    assertThat(rs.next()).as("잡을 행이 있다: %s", sql).isTrue();
                }
            } catch (SQLException | RuntimeException e) {
                held.close();
                throw e;
            }
            return held;
        }

        void release() throws SQLException {
            connection.commit();
        }

        @Override
        public void close() throws SQLException {
            try {
                connection.rollback();
            } finally {
                connection.close();
            }
        }
    }
}
