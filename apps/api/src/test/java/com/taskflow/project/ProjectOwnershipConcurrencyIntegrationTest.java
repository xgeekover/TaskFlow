package com.taskflow.project;

import static com.taskflow.support.api.ProjectWorld.addProjectMember;
import static com.taskflow.support.api.ProjectWorld.addWorkspaceMember;
import static com.taskflow.support.api.ProjectWorld.createProject;
import static com.taskflow.support.api.ProjectWorld.createWorkspace;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.project.application.ProjectMemberService;
import com.taskflow.project.application.ProjectService;
import com.taskflow.project.application.ProjectService.ProjectChange;
import com.taskflow.project.domain.ProjectRole;
import com.taskflow.shared.application.RequestOrigin;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.workspace.application.WorkspaceMemberService;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 집합 불변식 "프로젝트 소유자는 항상 명시적 MANAGER"(D-019b)의 경쟁 (ADR-011 §3.4 "소유권 이전 경쟁", NFR-044). 소유권 이전
 * ({@code projects} 행 UPDATE)과 새 소유자의 강등({@code project_members} 행 UPDATE)은 서로 다른 행이라 낙관적 잠금이 못 잡는다 —
 * 둘 다 프로젝트 행을 {@code FOR UPDATE} 로 먼저 잠가 직렬화되고, 뒤에 온 쪽이 바뀐 상태를 보고 422 가 된다. 매 라운드 끝에
 * "소유자의 명시적 역할 = MANAGER" 를 단언한다.
 */
class ProjectOwnershipConcurrencyIntegrationTest extends IntegrationTest {

    private static final int ROUNDS = 6;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    ProjectService projects;

    @Autowired
    ProjectMemberService members;

    @Autowired
    WorkspaceMemberService workspaceMembers;

    @Autowired
    JdbcClient jdbc;

    private ExecutorService pool;
    private TestApi api;

    @BeforeEach
    void setUp() {
        pool = Executors.newFixedThreadPool(2);
        api = new TestApi(mockMvc);
    }

    @AfterEach
    void tearDown() {
        pool.shutdownNow();
    }

    /** A(소유자)가 B 에게 소유권을 넘기는 동안 A 가 B 를 MEMBER 로 강등 — 한쪽만 성공한다. */
    @Test
    void transferringOwnershipRacesWithDemotingTheNewOwner() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            Setup s = setup("demote", round);
            List<String> outcomes = race(
                    () -> projects.update(s.ownerA(), s.project(), transferTo(s.managerB())),
                    () -> members.changeRole(s.ownerA(), s.project(), s.managerB(), ProjectRole.MEMBER, 0,
                            RequestOrigin.none()));
            assertThat(outcomes).as("라운드 %d", round).containsExactlyInAnyOrder("OK", "PROJECT_OWNER_NOT_MANAGER");
            assertOwnerIsExplicitManager(s.project());
        }
    }

    /** B 에게 소유권을 넘기는 동안 B 를 프로젝트에서 제거 — 한쪽만 성공한다(이전 먼저면 제거 422, 제거 먼저면 이전 422). */
    @Test
    void transferringOwnershipRacesWithRemovingTheNewOwnerFromTheProject() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            Setup s = setup("remove", round);
            List<String> outcomes = race(
                    () -> projects.update(s.ownerA(), s.project(), transferTo(s.managerB())),
                    () -> {
                        members.remove(s.ownerA(), s.project(), s.managerB(), RequestOrigin.none());
                        return null;
                    });
            assertThat(outcomes).as("라운드 %d", round).containsExactlyInAnyOrder("OK", "PROJECT_OWNER_NOT_MANAGER");
            assertOwnerIsExplicitManager(s.project());
        }
    }

    /**
     * B 에게 소유권을 넘기는 동안 워크스페이스 OWNER 가 B 를 워크스페이스에서 제거 — 제거 연쇄는 워크스페이스 행 → 프로젝트 행 순서로
     * 잠그고 프로젝트 행을 잠근 <b>뒤</b> 소유자를 다시 보므로, 이전이 먼저 커밋되면 제거가 422(전체 롤백), 제거가 먼저면 이전이 422.
     */
    @Test
    void transferringOwnershipRacesWithRemovingTheNewOwnerFromTheWorkspace() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            Setup s = setup("wsremove", round);
            List<String> outcomes = race(
                    () -> projects.update(s.ownerA(), s.project(), transferTo(s.managerB())),
                    () -> {
                        workspaceMembers.remove(s.ownerA(), s.workspace(), s.managerB(), RequestOrigin.none());
                        return null;
                    });
            assertThat(outcomes).as("라운드 %d", round).containsExactlyInAnyOrder("OK", "PROJECT_OWNER_NOT_MANAGER");
            assertOwnerIsExplicitManager(s.project());
            long bInWorkspace = jdbc.sql("SELECT COUNT(*) FROM workspace_members WHERE workspace_id = :w AND user_id = :u")
                    .param("w", s.workspace()).param("u", s.managerB()).query(Long.class).single();
            UUID owner = jdbc.sql("SELECT owner_id FROM projects WHERE id = :p").param("p", s.project())
                    .query(UUID.class).single();
            assertThat(owner.equals(s.managerB())).as("B 가 소유자면 B 는 워크스페이스에 남아 있다")
                    .isEqualTo(bInWorkspace == 1);
        }
    }

    private record Setup(UUID workspace, UUID project, UUID ownerA, UUID managerB) {
    }

    /** A 가 TEAM 워크스페이스 OWNER 이자 프로젝트 소유자, B 는 워크스페이스 MEMBER 이자 명시적 MANAGER(구성원 version 0). */
    private Setup setup(String tag, int round) {
        RegisteredUser a = api.register("race-" + tag + "-a");
        RegisteredUser b = api.register("race-" + tag + "-b");
        String workspace = createWorkspace(a, "경쟁 " + tag + " " + round);
        addWorkspaceMember(a, workspace, b, "MEMBER");
        String project = createProject(a, workspace, "경쟁 프로젝트");
        addProjectMember(a, project, b, "MANAGER");
        return new Setup(UUID.fromString(workspace), UUID.fromString(project), a.id(), b.id());
    }

    private static ProjectChange transferTo(UUID newOwner) {
        return new ProjectChange(0, null, false, null, false, null, null, false, null, false, null, newOwner);
    }

    private List<String> race(Callable<Object> one, Callable<Object> other) throws Exception {
        CyclicBarrier barrier = new CyclicBarrier(2);
        List<Future<String>> futures = new ArrayList<>();
        for (Callable<Object> task : List.of(one, other)) {
            futures.add(pool.submit(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                try {
                    task.call();
                    return "OK";
                } catch (DomainException e) {
                    return e.errorCode().name();
                }
            }));
        }
        List<String> outcomes = new ArrayList<>();
        for (Future<String> future : futures) {
            outcomes.add(future.get(30, TimeUnit.SECONDS));
        }
        return outcomes;
    }

    private void assertOwnerIsExplicitManager(UUID project) {
        Map<String, Object> row = jdbc.sql("""
                SELECT p.owner_id, pm.role FROM projects p
                  LEFT JOIN project_members pm ON pm.project_id = p.id AND pm.user_id = p.owner_id
                 WHERE p.id = :p
                """).param("p", project).query().singleRow();
        assertThat(row.get("role")).as("소유자 %s 의 명시적 역할", row.get("owner_id")).isEqualTo("MANAGER");
    }
}
