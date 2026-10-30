package com.taskflow.project;

import static com.taskflow.support.api.ProjectWorld.addProjectMember;
import static com.taskflow.support.api.ProjectWorld.createProject;
import static com.taskflow.support.api.ProjectWorld.projectVersion;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskflow.project.application.ProjectAccess;
import com.taskflow.project.application.ProjectAccessService;
import com.taskflow.project.domain.ProjectRole;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TestApi;
import com.taskflow.workflow.application.WorkflowQueryService;
import com.taskflow.workflow.application.WorkflowViews.StatusRef;
import com.taskflow.workflow.domain.StatusCategory;
import com.taskflow.workspace.domain.WorkspaceType;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * P3-T02(task 모듈)가 쓰는 공개 API 의 계약 — {@link ProjectAccessService}(유효 역할·404/403/409·잠금·담당/참여 자격)와
 * {@link WorkflowQueryService}(기본 상태·활성 상태 검증). 서비스를 직접 부른다(트랜잭션이 필요한 메서드는 {@link TransactionTemplate}).
 */
class ProjectPublicApiIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    ProjectAccessService access;

    @Autowired
    WorkflowQueryService workflow;

    @Autowired
    TransactionTemplate transactions;

    private TestApi api;

    @BeforeEach
    void setUp() {
        api = new TestApi(mockMvc);
    }

    @Test
    void requireReadAndRoleFollowTheEffectiveRole() {
        ProjectWorld world = ProjectWorld.create(api, "acc");
        UUID p1 = world.p1Id();

        ProjectAccess manager = access.requireRead(world.manager1().id(), p1);
        assertThat(manager.role()).isEqualTo(ProjectRole.MANAGER);
        assertThat(manager.explicitRole()).isEqualTo(ProjectRole.MANAGER);
        assertThat(manager.ownerId()).isEqualTo(world.manager1().id());
        assertThat(manager.workspaceId()).isEqualTo(world.w1Id());
        assertThat(manager.workspaceType()).isEqualTo(WorkspaceType.TEAM);
        assertThat(manager.archived()).isFalse();

        ProjectAccess admin = access.requireRole(world.admin1().id(), p1, ProjectRole.MANAGER);
        assertThat(admin.role()).as("워크스페이스 ADMIN = 암묵적 MANAGER").isEqualTo(ProjectRole.MANAGER);
        assertThat(admin.explicitRole()).as("구성원 행 없음").isNull();

        assertThat(access.requireRole(world.pmember1().id(), p1, ProjectRole.MEMBER).role()).isEqualTo(ProjectRole.MEMBER);
        assertCode(() -> access.requireRole(world.viewer1().id(), p1, ProjectRole.MEMBER), ErrorCode.ACCESS_DENIED);
        assertCode(() -> access.requireRole(world.pmember1().id(), p1, ProjectRole.MANAGER), ErrorCode.ACCESS_DENIED);
        assertCode(() -> access.requireRead(world.wsmember2().id(), p1), ErrorCode.RESOURCE_NOT_FOUND);
        assertCode(() -> access.requireRead(world.outsider().id(), p1), ErrorCode.RESOURCE_NOT_FOUND);
        assertCode(() -> access.requireRead(world.manager1().id(), UUID.randomUUID()), ErrorCode.RESOURCE_NOT_FOUND);
        assertThat(access.access(world.wsmember2().id(), p1)).isEmpty();
    }

    @Test
    void accessibleProjectIdsMatchesRequireRead() {
        ProjectWorld world = ProjectWorld.create(api, "accids");
        String p2 = createProject(world.manager1(), world.w1(), "P2");
        String w2Project = createProject(world.outsider(), world.w2(), "P3");

        assertThat(access.accessibleProjectIds(world.admin1().id())).contains(world.p1Id(), UUID.fromString(p2))
                .doesNotContain(UUID.fromString(w2Project));
        assertThat(access.accessibleProjectIds(world.pmember1().id())).contains(world.p1Id())
                .doesNotContain(UUID.fromString(p2));
        assertThat(access.accessibleProjectIds(world.wsmember2().id())).doesNotContain(world.p1Id(), UUID.fromString(p2));
        // 규칙의 두 구현(SQL 접근 조건 ↔ 단건 판정)이 같은 답을 내는가
        for (var user : List.of(world.owner1(), world.admin1(), world.manager1(), world.pmember1(), world.viewer1(),
                world.wsmember2(), world.outsider())) {
            Set<UUID> ids = access.accessibleProjectIds(user.id());
            for (UUID project : List.of(world.p1Id(), UUID.fromString(p2), UUID.fromString(w2Project))) {
                assertThat(ids.contains(project)).as("%s → %s", user.displayName(), project)
                        .isEqualTo(access.access(user.id(), project).isPresent());
            }
        }
    }

    @Test
    void assigneeAndParticipantEligibilityUseExplicitMembershipOnly() {
        ProjectWorld world = ProjectWorld.create(api, "assign");
        UUID p1 = world.p1Id();

        assertThat(access.isAssignable(p1, world.manager1().id())).isTrue();
        assertThat(access.isAssignable(p1, world.pmember1().id())).isTrue();
        assertThat(access.isAssignable(p1, world.viewer1().id())).as("VIEWER 불가(D-020)").isFalse();
        assertThat(access.isAssignable(p1, world.owner1().id())).as("암묵적 MANAGER 불가").isFalse();
        assertThat(access.isAssignable(p1, world.outsider().id())).isFalse();
        assertThat(access.explicitRole(p1, world.viewer1().id())).contains(ProjectRole.VIEWER);
        assertThat(access.explicitRole(p1, world.admin1().id())).isEmpty();
        assertThat(access.explicitMemberIds(p1, List.of(world.manager1().id(), world.viewer1().id(),
                world.owner1().id(), world.wsmember2().id(), UUID.randomUUID())))
                .containsExactlyInAnyOrder(world.manager1().id(), world.viewer1().id());
        assertThat(access.explicitMemberIds(p1, List.of())).isEmpty();
    }

    @Test
    void requireWritableJoinsTheCallerTransactionAndRejectsArchivedProjects() {
        ProjectWorld world = ProjectWorld.create(api, "writable");
        UUID p1 = world.p1Id();

        assertThatThrownBy(() -> access.requireWritable(world.pmember1().id(), p1, ProjectRole.MEMBER))
                .as("트랜잭션 밖 호출은 즉시 실패(MANDATORY)").isInstanceOf(IllegalTransactionStateException.class);
        assertThat(inTransaction(() -> access.requireWritable(world.pmember1().id(), p1, ProjectRole.MEMBER)).role())
                .isEqualTo(ProjectRole.MEMBER);
        assertCode(() -> inTransaction(() -> access.requireWritable(world.viewer1().id(), p1, ProjectRole.MEMBER)),
                ErrorCode.ACCESS_DENIED);
        assertCode(() -> inTransaction(() -> access.requireWritable(world.wsmember2().id(), p1, ProjectRole.VIEWER)),
                ErrorCode.RESOURCE_NOT_FOUND);

        world.manager1().browser().post("/api/v1/projects/" + world.p1() + "/archive",
                Map.of("version", projectVersion(world.manager1(), world.p1()))).expectStatus(200);
        assertCode(() -> inTransaction(() -> access.requireWritable(world.pmember1().id(), p1, ProjectRole.MEMBER)),
                ErrorCode.PROJECT_ARCHIVED);
        assertThat(access.requireRead(world.viewer1().id(), p1).archived()).as("보관돼도 읽을 수 있다").isTrue();
    }

    /**
     * {@code requireWritable} 의 공유 잠금은 호출자 트랜잭션이 끝날 때까지 프로젝트 보관(배타 잠금)을 막는다 — 쓰기가 끝나기 전에 보관이
     * 커밋되어 보관된 프로젝트에 쓰기가 남는 경쟁이 없다(D-018).
     */
    @Test
    void requireWritableHoldsAShareLockThatSerializesWithArchiving() throws Exception {
        ProjectWorld world = ProjectWorld.create(api, "writelock");
        UUID p1 = world.p1Id();
        long version = projectVersion(world.manager1(), world.p1());
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> writer = pool.submit(() -> transactions.executeWithoutResult(status -> {
                access.requireWritable(world.pmember1().id(), p1, ProjectRole.MEMBER);
                locked.countDown();
                await(release);
            }));
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
            Future<?> archiver = pool.submit(() -> world.manager1().browser()
                    .post("/api/v1/projects/" + world.p1() + "/archive", Map.of("version", version)).expectStatus(200));
            Thread.sleep(300);
            assertThat(archiver.isDone()).as("쓰기 트랜잭션이 끝날 때까지 보관은 기다린다").isFalse();
            assertThat(jdbc.sql("SELECT archived_at FROM projects WHERE id = :p").param("p", p1)
                    .query(LocalDateTime.class).optional()).isEmpty();
            release.countDown();
            writer.get(10, TimeUnit.SECONDS);
            archiver.get(10, TimeUnit.SECONDS);
            assertThat(access.requireRead(world.pmember1().id(), p1).archived()).isTrue();
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void lockForUpdateRequiresATransactionAndAnExistingProject() {
        ProjectWorld world = ProjectWorld.create(api, "lockfu");
        assertThatThrownBy(() -> access.lockForUpdate(world.p1Id())).isInstanceOf(IllegalTransactionStateException.class);
        transactions.executeWithoutResult(status -> access.lockForUpdate(world.p1Id()));
        assertCode(() -> transactions.executeWithoutResult(status -> access.lockForUpdate(UUID.randomUUID())),
                ErrorCode.RESOURCE_NOT_FOUND);
    }

    @Test
    void workflowGivesTheDefaultStatusAndValidatesActiveStatuses() {
        ProjectWorld world = ProjectWorld.create(api, "wfapi");
        UUID p1 = world.p1Id();
        String p2 = createProject(world.manager1(), world.w1(), "다른 프로젝트");

        StatusRef defaultStatus = inTransaction(() -> workflow.defaultStatus(p1));
        assertThat(defaultStatus.category()).isEqualTo(StatusCategory.NOT_STARTED);
        assertThat(defaultStatus.nameKo()).isEqualTo("할 일");
        assertThat(defaultStatus.projectId()).isEqualTo(p1);

        UUID done = jdbc.sql("SELECT id FROM workflow_statuses WHERE project_id = :p AND category = 'DONE'")
                .param("p", p1).query(UUID.class).single();
        assertThat(inTransaction(() -> workflow.requireActiveStatus(p1, done)).category()).isEqualTo(StatusCategory.DONE);
        UUID otherProjects = jdbc.sql("SELECT id FROM workflow_statuses WHERE project_id = :p AND category = 'DONE'")
                .param("p", UUID.fromString(p2)).query(UUID.class).single();
        assertCode(() -> inTransaction(() -> workflow.requireActiveStatus(p1, otherProjects)), ErrorCode.INVALID_STATUS);
        assertCode(() -> inTransaction(() -> workflow.requireActiveStatus(p1, UUID.randomUUID())), ErrorCode.INVALID_STATUS);

        // 보관된 상태도 INVALID_STATUS(원칙 ④) — 상태 보관 API 는 Phase 4 라 SQL 로 보관한다
        jdbc.sql("UPDATE workflow_statuses SET archived_at = :at WHERE id = :id")
                .param("at", LocalDateTime.of(2026, 10, 25, 0, 0)).param("id", done).update();
        assertCode(() -> inTransaction(() -> workflow.requireActiveStatus(p1, done)), ErrorCode.INVALID_STATUS);
        assertThatThrownBy(() -> workflow.requireActiveStatus(p1, done)).isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void addingAMemberMakesThemEligibleImmediately() {
        ProjectWorld world = ProjectWorld.create(api, "eligible");
        assertThat(access.isAssignable(world.p1Id(), world.wsmember2().id())).isFalse();
        addProjectMember(world.manager1(), world.p1(), world.wsmember2(), "MEMBER");
        assertThat(access.isAssignable(world.p1Id(), world.wsmember2().id())).isTrue();
    }

    private <T> T inTransaction(Supplier<T> work) {
        return transactions.execute(status -> work.get());
    }

    private static void assertCode(Runnable call, ErrorCode code) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(DomainException.class,
                e -> assertThat(e.errorCode()).isEqualTo(code));
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
