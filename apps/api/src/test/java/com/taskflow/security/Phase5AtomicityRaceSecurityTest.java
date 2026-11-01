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
 *   <li><b>P5-S-01 수정 회귀(D-069)</b>: 의존성 삭제가 프로젝트 행 배타 잠금으로 Task 보관(공유 잠금)과 직렬화된다 — 두 순서 모두 보관된
 *       Task 의 의존성이 지워지거나 보관 뒤에 이력이 남지 않는다(보관이 먼저면 409, 삭제가 먼저면 보관이 그 뒤에 커밋). 고치기 전에는 둘이
 *       공유 잠금만 잡아(D-066 남긴 위험) 보관된 Task 의 의존성이 지워지고 보관 뒤에 이력이 남았다.</li>
 *   <li><b>P5-S-02 수정 회귀(D-069)</b>: 연결·Task 생성의 부모는 요청한 ID 의 소속을 잠그기 <b>전에</b> 잠그지 않는 읽기로 판정해, 읽을 수
 *       없는 프로젝트의 Task 행에 걸린 잠금을 기다리지 않고 곧바로 422 다(고치기 전에는 기다렸다 — 다른 워크스페이스 Task 의 존재·쓰기 중
 *       여부 오라클). 이 프로젝트의 Task 는 여전히 잠근다(대조군).</li>
 * </ul>
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class Phase5AtomicityRaceSecurityTest extends IntegrationTest {

    private static final long RESPONSE_TIMEOUT_SECONDS = 90;

    /** 잠금을 기다리지 않아야 하는 요청의 넉넉한 상한 — 기다리면 잡은 행을 놓을 때까지(이 상한보다 오래) 끝나지 않는다. */
    private static final long NO_WAIT_SECONDS = 15;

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
     * <b>P5-S-01 (LOW) 수정 회귀 — 보관이 먼저 커밋되면 삭제는 409(D-069).</b> 의존성 삭제도 프로젝트 행을 {@code FOR UPDATE} 로 잡아 Task
     * 보관(프로젝트 행 공유 잠금)과 직렬화한다. 후행 Task 행을 다른 연결이 잡아 보관을 프로젝트 공유 잠금을 쥔 채 멈춰 두고 삭제를 보내면,
     * 삭제는 프로젝트 행 배타 잠금에서 보관을 기다리고(대기 2개 — 고치기 전에는 기다리지 않고 곧바로 204 였다), 보관이 커밋된 뒤 잠근 값으로
     * 다시 읽어 409 {@code TASK_ARCHIVED} 다 — 의존성은 그대로, 보관 뒤 이력은 없다.
     */
    @Test
    void p5s01ARemovalQueuedBehindAnArchiveSeesTheArchivedTaskAndIsRejected() throws Exception {
        String project = world.freshProject(world.uniqueName("P5-S-01 보관 먼저"), false);
        String predecessor = createTask(world.member, project, "선행");
        String successor = createTask(world.member, project, "보관될 후행");
        String id = dependency(world.member, predecessor, successor);

        ApiResponse archive;
        ApiResponse removal;
        try (HeldRow held = HeldRow.lock(dataSource, "SELECT id FROM tasks WHERE id = ? FOR UPDATE", successor)) {
            Future<ApiResponse> archiving = pool.submit(() -> TaskApi.archive(world.manager, successor));
            LockWaits.awaitAtLeast(1, "보관이 프로젝트 공유 잠금을 쥔 채 후행 Task 행을 기다려야 한다");
            Future<ApiResponse> remove = pool.submit(() -> world.member.browser().delete(dependencyPath(predecessor, id)));
            LockWaits.awaitAtLeast(2, "삭제가 프로젝트 행 배타 잠금에서 보관을 기다려야 한다(D-069 P5-S-01)");
            assertThat(remove.isDone()).as("보관이 끝나기 전에는 삭제가 끝나지 않는다").isFalse();
            held.release();
            archive = archiving.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            removal = remove.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        }
        archive.expectStatus(200);
        removal.expectProblem(409, "TASK_ARCHIVED");
        assertThat(count("SELECT COUNT(*) FROM task_dependencies WHERE id = :t", id)).as("보관된 Task 의 의존성은 그대로")
                .isEqualTo(1);
        assertThat(activityTypes(successor)).as("보관 뒤 의존성 이력이 없다").endsWith("ARCHIVED")
                .doesNotContain("DEPENDENCY_REMOVED");
        assertThat(activityTypes(predecessor)).doesNotContain("DEPENDENCY_REMOVED");
    }

    /**
     * <b>P5-S-01 수정 회귀 — 삭제가 먼저면 보관은 삭제가 커밋된 뒤에.</b> 의존성 행을 다른 연결이 잡아 삭제를 프로젝트 행 배타 잠금을 쥔 채
     * DELETE 에서 멈춰 두고 후행 Task 를 보관하면, 보관은 프로젝트 공유 잠금에서 삭제를 기다린다(고치기 전에는 막히지 않고 먼저 커밋돼, 삭제가
     * 보관된 Task 의 의존성을 지우고 {@code ARCHIVED} <b>뒤에</b> {@code DEPENDENCY_REMOVED} 를 남겼다). 놓으면 삭제 204 → 보관 200, 이력은
     * {@code DEPENDENCY_REMOVED → ARCHIVED} 순서다.
     */
    @Test
    void p5s01AnArchiveQueuedBehindARemovalCommitsAfterIt() throws Exception {
        String project = world.freshProject(world.uniqueName("P5-S-01 삭제 먼저"), false);
        String predecessor = createTask(world.member, project, "선행");
        String successor = createTask(world.member, project, "보관될 후행");
        String id = dependency(world.member, predecessor, successor);

        ApiResponse removal;
        ApiResponse archive;
        try (HeldRow held = HeldRow.lock(dataSource, "SELECT id FROM task_dependencies WHERE id = ? FOR UPDATE", id)) {
            Future<ApiResponse> remove = pool.submit(() -> world.member.browser().delete(dependencyPath(predecessor, id)));
            LockWaits.awaitAtLeast(1, "삭제가 프로젝트 행을 잠근 채 DELETE 에서 의존성 행을 기다려야 한다");
            Future<ApiResponse> archiving = pool.submit(() -> TaskApi.archive(world.manager, successor));
            LockWaits.awaitAtLeast(2, "보관이 프로젝트 공유 잠금에서 삭제를 기다려야 한다(D-069 P5-S-01)");
            assertThat(archiving.isDone()).as("삭제가 끝나기 전에는 보관이 끝나지 않는다").isFalse();
            held.release();
            removal = remove.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            archive = archiving.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        }
        removal.expectStatus(204);
        archive.expectStatus(200);
        assertThat(count("SELECT COUNT(*) FROM task_dependencies WHERE id = :t", id)).isZero();
        assertThat(activityTypes(successor)).as("삭제 이력이 보관보다 먼저").endsWith("DEPENDENCY_REMOVED", "ARCHIVED");
        assertThat(TaskApi.get(world.manager, successor).<String>json("$.archivedAt")).isNotNull();
    }

    /**
     * <b>P5-S-02 (LOW) 수정 회귀 — 연결은 소속을 잠그기 전에 판정한다(D-069).</b> MEMBER 가 자기 마일스톤에 <b>다른 워크스페이스</b>의 Task
     * ID 를 섞어 연결을 요청하면, 그 Task 행을 다른 연결이 잡고 있어도 기다리지 않고 곧바로 422 {@code TASK_NOT_IN_PROJECT}(없는 ID 와 같은
     * 본문)다 — 고치기 전에는 요청한 ID 를 기본 키로 훑으며 잠근 뒤 프로젝트로 걸러 그 잠금을 기다렸다("그 ID 가 있고 지금 쓰이는 중"
     * 오라클). 남의 ID 가 하나라도 있으면 내 Task 행도 잠그지 않는다(내 Task 행이 잡혀 있어도 곧바로 422). 대조군: 모두 내 Task 면 잠금은
     * 그대로다(D-064 — 잡힌 내 Task 행을 기다린 뒤 200).
     */
    @Test
    void p5s02LinkingRejectsForeignTasksWithoutWaitingForAnyRowLock() throws Exception {
        String project = world.freshProject(world.uniqueName("P5-S-02"), false);
        String milestone = createMilestone(world.manager, project, "잠금 마일스톤", "2026-12-01");
        String foreign = createTask(world.outsider, world.outsiderProject, "남의 Task(먼저 만들어 ID 가 작다)");
        String own = createTask(world.member, project, "내 Task");

        try (HeldRow held = HeldRow.lock(dataSource, "SELECT id FROM tasks WHERE id = ? FOR UPDATE", foreign)) {
            Future<ApiResponse> link = pool.submit(() -> MilestoneApi.link(world.member, milestone, own, foreign));
            link.get(NO_WAIT_SECONDS, TimeUnit.SECONDS).expectProblem(422, "TASK_NOT_IN_PROJECT");
        }
        String foreignTwo = createTask(world.outsider, world.outsiderProject, "남의 Task 2");
        String ownTwo = createTask(world.member, project, "내 Task 2");
        try (HeldRow held = HeldRow.lock(dataSource, "SELECT id FROM tasks WHERE id = ? FOR UPDATE", ownTwo)) {
            Future<ApiResponse> link = pool.submit(() -> MilestoneApi.link(world.member, milestone, ownTwo, foreignTwo));
            link.get(NO_WAIT_SECONDS, TimeUnit.SECONDS).expectProblem(422, "TASK_NOT_IN_PROJECT");
        }
        assertThat(count("SELECT COUNT(*) FROM milestone_tasks WHERE milestone_id = :t", milestone)).isZero();

        // 대조군 — 이 프로젝트의 Task 만이면 확인된 행을 잠근다(잡힌 행을 기다린 뒤 연결)
        try (HeldRow held = HeldRow.lock(dataSource, "SELECT id FROM tasks WHERE id = ? FOR UPDATE", ownTwo)) {
            Future<ApiResponse> link = pool.submit(() -> MilestoneApi.link(world.member, milestone, own, ownTwo));
            LockWaits.awaitAtLeast(1, "연결이 확인된 내 Task 행을 잠그며 기다려야 한다");
            assertThat(link.isDone()).isFalse();
            held.release();
            link.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS).expectStatus(200);
        }
        assertThat(count("SELECT COUNT(*) FROM milestone_tasks WHERE milestone_id = :t", milestone)).isEqualTo(2);
    }

    /**
     * <b>P5-S-02 와 같은 자리(D-069 "요청 ID 를 그대로 잠그는 다른 곳") — Task 생성의 {@code parentTaskId}.</b> 생성은 새 부모 행을
     * {@code FOR UPDATE} 로 잠근 뒤 판정했는데 요청의 ID 를 그대로 잠가(기본 키 const 읽기 → 프로젝트 불일치) 다른 워크스페이스 Task 의 행
     * 잠금을 기다렸다(실측 — 놓은 뒤 422). 이제 잠그기 전에 잠그지 않는 읽기로 소속을 보므로 곧바로 422 {@code INVALID_PARENT_TASK} 다.
     * 대조군: 이 프로젝트의 부모는 여전히 잠근다(하위 200 상한·부모 보관과의 경쟁 — ADR-011 §3.4).
     */
    @Test
    void creatingUnderAForeignParentIsRejectedWithoutWaitingForItsRowLock() throws Exception {
        String project = world.freshProject(world.uniqueName("부모 잠금"), false);
        String foreign = createTask(world.outsider, world.outsiderProject, "남의 부모");
        String parent = createTask(world.member, project, "내 부모");
        try (HeldRow held = HeldRow.lock(dataSource, "SELECT id FROM tasks WHERE id = ? FOR UPDATE", foreign)) {
            Future<ApiResponse> create = pool.submit(() -> world.member.browser().post(TaskApi.tasksPath(project),
                    Map.of("title", "하위", "parentTaskId", foreign)));
            create.get(NO_WAIT_SECONDS, TimeUnit.SECONDS).expectProblem(422, "INVALID_PARENT_TASK");
        }
        try (HeldRow held = HeldRow.lock(dataSource, "SELECT id FROM tasks WHERE id = ? FOR UPDATE", parent)) {
            Future<ApiResponse> create = pool.submit(() -> world.member.browser().post(TaskApi.tasksPath(project),
                    Map.of("title", "하위", "parentTaskId", parent)));
            LockWaits.awaitAtLeast(1, "생성이 확인된 부모 행을 잠그며 기다려야 한다");
            assertThat(create.isDone()).isFalse();
            held.release();
            create.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS).expectStatus(201);
        }
        assertThat(count("SELECT COUNT(*) FROM tasks WHERE parent_task_id = :t", foreign)).isZero();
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

    /** 그 Task 의 활동 이력 종류 — 기록 순서. */
    private List<String> activityTypes(String taskId) {
        return jdbc.sql("SELECT type FROM task_activities WHERE task_id = :t ORDER BY created_at, id")
                .param("t", UUID.fromString(taskId)).query(String.class).list();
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
