package com.taskflow.attachment;

import static com.taskflow.support.api.AttachmentApi.commentAttachmentsPath;
import static com.taskflow.support.api.AttachmentApi.taskAttachmentsPath;
import static com.taskflow.support.api.AttachmentApi.upload;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.attachment.application.AttachmentSettings;
import com.taskflow.attachment.domain.StorageKeys;
import com.taskflow.shared.domain.IdGenerator;
import com.taskflow.shared.infrastructure.persistence.JdbcValues;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.LockWaits;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.AttachmentApi;
import com.taskflow.support.api.AttachmentApi.Samples;
import com.taskflow.support.api.CommentApi;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 워크스페이스 첨부 용량 (D-092, P8-T02 F3 — AC3·AC4). 작은 용량({@value #QUOTA}바이트 — 설정 {@code taskflow.attachment.workspace-quota},
 * 2 GiB 의 데이터를 만들지 않는다)으로: 정확히 용량은 통과·1바이트 넘으면 422 {@code LIMIT_EXCEEDED}(행·파일 증가 없음, 두 업로드 경로),
 * 삭제된 첨부는 세지 않고 보관된 프로젝트의 첨부는 센다, 다른 워크스페이스는 영향 없음. 경쟁: 한 워크스페이스의 <b>두 Task</b> 에 동시에
 * 올려도 하나만 들어간다 — 결정적으로(D-059): 다른 연결이 두 업로더의 {@code users} 행을 배타 잠금한 채 보내면 메타데이터 INSERT 의 FK
 * 검사(업로더 {@code users} 행 공유 잠금)가 용량 판정 <b>뒤</b>에서 멈춘다. 워크스페이스 행 직렬화가 있으면 한쪽은 그 행에서, 다른 쪽은
 * INSERT 에서 기다리고(대기 2), 없으면 둘 다 용량을 통과한 채 INSERT 에서 기다린다(대기 2) — 놓으면 앞의 경우만 201·422 다(가드).
 * 교착 없음: 업로드 ∥ 워크스페이스 구성원 제거(같은 워크스페이스 행을 배타 잠금하는 경로)를 두 순서로. 고정 행은 SQL 픽스처(앱이 만들 수
 * 있는 값, 파일 없이 — 용량 판정은 다른 첨부의 파일을 읽지 않는다).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestPropertySource(properties = "taskflow.attachment.workspace-quota=" + AttachmentWorkspaceQuotaIntegrationTest.QUOTA + "B")
class AttachmentWorkspaceQuotaIntegrationTest extends IntegrationTest {

    static final long QUOTA = 1_000;

    private static final int RESPONSE_TIMEOUT_SECONDS = 60;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    DataSource dataSource;

    @Autowired
    IdGenerator ids;

    @Autowired
    Clock clock;

    @Autowired
    AttachmentSettings settings;

    private final AtomicInteger spaces = new AtomicInteger();
    private ProjectWorld world;
    private ExecutorService pool;

    @BeforeAll
    void createWorld() {
        world = ProjectWorld.create(new TestApi(mockMvc), "att-quota");
    }

    @BeforeEach
    void startPool() {
        pool = Executors.newFixedThreadPool(2);
    }

    @AfterEach
    void stopPool() {
        pool.shutdownNow();
    }

    @Test
    void anUploadThatFitsExactlyPassesAndOneByteMoreIsRefusedOnBothUploadPaths() {
        assertThat(settings.workspaceQuotaBytes()).as("이 컨텍스트의 작은 용량").isEqualTo(QUOTA);
        Space space = space();
        insertRow(space.taskA(), 600, false);
        insertRow(space.taskA(), QUOTA - 600 - 10, false);

        String fits = upload(world.manager1().browser(), taskAttachmentsPath(space.taskB()), "fits.txt", bytes(10))
                .expectStatus(201).json("$.id");
        assertThat(usage(space)).as("정확히 용량").isEqualTo(QUOTA);
        String comment = CommentApi.create(world.manager1(), space.taskB(), "용량 댓글").expectStatus(201).json("$.id");
        int rows = activeRows(space);
        Set<String> files = StorageFiles.all();

        upload(world.manager1().browser(), taskAttachmentsPath(space.taskA()), "over.txt", bytes(1))
                .expectProblem(422, "LIMIT_EXCEEDED");
        upload(world.manager1().browser(), commentAttachmentsPath(comment), "over.txt", bytes(1))
                .expectProblem(422, "LIMIT_EXCEEDED");

        assertThat(activeRows(space)).as("거부 뒤 행 증가 없음").isEqualTo(rows);
        assertThat(usage(space)).isEqualTo(QUOTA);
        assertThat(StorageFiles.all()).as("거부된 업로드의 파일은 지워진다").isEqualTo(files);
        assertThat(StorageFiles.staging()).isEmpty();

        AttachmentApi.delete(world.manager1().browser(), fits).expectStatus(204);
        upload(world.manager1().browser(), commentAttachmentsPath(comment), "again.txt", bytes(10)).expectStatus(201);
        assertThat(usage(space)).as("지운 첨부의 바이트는 다시 쓸 수 있다").isEqualTo(QUOTA);
    }

    @Test
    void deletedAttachmentsDoNotCountArchivedProjectsDoAndAnotherWorkspaceIsUnaffected() {
        Space space = space();
        String archived = ProjectWorld.createProject(world.manager1(), space.workspace(), "quota 보관 프로젝트");
        String archivedTask = TaskApi.createTask(world.manager1(), archived, "보관될 Task");
        insertRow(archivedTask, QUOTA - 5, false);
        insertRow(space.taskA(), 500, true);
        world.manager1().browser().post("/api/v1/projects/" + archived + "/archive",
                Map.of("version", ProjectWorld.projectVersion(world.manager1(), archived))).expectStatus(200);

        upload(world.manager1().browser(), taskAttachmentsPath(space.taskB()), "five.txt", bytes(5))
                .expectStatus(201); // 삭제된 500바이트를 세면 넘는다
        upload(world.manager1().browser(), taskAttachmentsPath(space.taskA()), "one.txt", bytes(1))
                .expectProblem(422, "LIMIT_EXCEEDED"); // 보관된 프로젝트의 첨부를 세지 않으면 통과한다
        assertThat(usage(space)).isEqualTo(QUOTA);

        Space other = space();
        upload(world.manager1().browser(), taskAttachmentsPath(other.taskA()), "whole.txt", bytes((int) QUOTA))
                .expectStatus(201); // 꽉 찬 워크스페이스와 무관 — 다른 워크스페이스는 자기 합만 본다
        assertThat(usage(other)).isEqualTo(QUOTA);
        assertThat(usage(space)).isEqualTo(QUOTA);
    }

    /** AC3 — 한 워크스페이스의 두 Task 에 경계에서 동시에: 정확히 201 하나·422 하나, 합은 용량을 넘지 않는다(여러 번). */
    @RepeatedTest(3)
    void twoConcurrentUploadsToTwoTasksOfOneWorkspaceAtTheEdgeLetExactlyOneIn() throws Exception {
        Space space = space();
        insertRow(space.taskA(), QUOTA - 10, false);
        Set<String> before = StorageFiles.all();

        List<ApiResponse> responses;
        try (RowLock blocker = RowLock.lock(dataSource, "SELECT id FROM users WHERE id IN (?, ?) FOR UPDATE",
                world.manager1().id().toString(), world.pmember1().id().toString())) {
            Future<ApiResponse> first = pool.submit(() -> upload(world.manager1().browser(),
                    taskAttachmentsPath(space.taskA()), "first.txt", bytes(10)));
            Future<ApiResponse> second = pool.submit(() -> upload(world.pmember1().browser(),
                    taskAttachmentsPath(space.taskB()), "second.txt", bytes(10)));
            LockWaits.awaitAtLeast(2, "한 업로드는 INSERT 의 FK(users) 에서, 다른 하나는 워크스페이스 행에서 기다려야 한다");
            assertThat(first.isDone() || second.isDone()).as("users 행을 놓기 전에는 끝나지 않는다").isFalse();
            blocker.release();
            responses = List.of(first.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS),
                    second.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS));
        }

        assertThat(responses).extracting(ApiResponse::status).containsExactlyInAnyOrder(201, 422);
        assertThat(responses).filteredOn(response -> response.status() == 422).singleElement()
                .satisfies(response -> assertThat(response.code()).isEqualTo("LIMIT_EXCEEDED"));
        assertThat(usage(space)).as("합은 용량을 넘지 않는다").isEqualTo(QUOTA);
        Set<String> created = new TreeSet<>(StorageFiles.all());
        created.removeAll(before);
        assertThat(created).as("진 쪽이 옮긴 파일은 지워지고 이긴 쪽 하나만 남는다").hasSize(1);
        assertThat(StorageFiles.staging()).isEmpty();
    }

    /** AC4 ① — 업로드가 워크스페이스 행(과 프로젝트·Task 행)을 쥔 채 멈춘 사이 구성원 제거: 제거는 워크스페이스 행에서 기다리고 둘 다 끝난다. */
    @Test
    void anUploadHoldingTheWorkspaceRowAndAMemberRemovalBothComplete() throws Exception {
        Space space = space();
        assign(space.taskA(), world.pmember1().id());

        ApiResponse uploaded;
        ApiResponse removed;
        try (RowLock blocker = RowLock.lock(dataSource, "SELECT id FROM users WHERE id = ? FOR UPDATE",
                world.manager1().id().toString())) {
            Future<ApiResponse> upload = pool.submit(() -> upload(world.manager1().browser(),
                    taskAttachmentsPath(space.taskA()), "a.txt", bytes(10)));
            LockWaits.awaitAtLeast(1, "업로드가 워크스페이스·프로젝트·Task 행을 쥔 채 INSERT 의 FK(users) 에서 기다려야 한다");
            Future<ApiResponse> removal = pool.submit(() -> removeMember(space, world.pmember1().id()));
            LockWaits.awaitAtLeast(2, "구성원 제거가 워크스페이스 행에서 업로드를 기다려야 한다");
            blocker.release();
            uploaded = upload.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            removed = removal.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        }

        assertThat(uploaded.status()).as("업로드 — 교착(1213 → 500) 없음").isEqualTo(201);
        assertThat(removed.status()).as("구성원 제거 — 교착(1213 → 500) 없음").isEqualTo(204);
        assertThat(unassigned(space.taskA())).as("제거 연쇄가 배정을 풀었다").isTrue();
    }

    /** AC4 ② — 구성원 제거가 워크스페이스 행을 쥔 채 배정된 Task 행에서 멈춘 사이 업로드: 업로드는 아무 행도 쥐지 않고 워크스페이스 행에서 기다린다. */
    @Test
    void aMemberRemovalHoldingTheWorkspaceRowAndAnUploadBothComplete() throws Exception {
        Space space = space();
        assign(space.taskA(), world.pmember1().id());

        ApiResponse uploaded;
        ApiResponse removed;
        try (RowLock blocker = RowLock.lock(dataSource, "SELECT id FROM tasks WHERE id = ? FOR UPDATE",
                space.taskA())) {
            Future<ApiResponse> removal = pool.submit(() -> removeMember(space, world.pmember1().id()));
            LockWaits.awaitAtLeast(1, "구성원 제거가 워크스페이스 행을 쥔 채 배정된 Task 행에서 기다려야 한다");
            Future<ApiResponse> upload = pool.submit(() -> upload(world.manager1().browser(),
                    taskAttachmentsPath(space.taskA()), "b.txt", bytes(10)));
            LockWaits.awaitAtLeast(2, "업로드가 워크스페이스 행에서 구성원 제거를 기다려야 한다");
            blocker.release();
            removed = removal.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            uploaded = upload.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        }

        assertThat(removed.status()).as("구성원 제거 — 교착(1213 → 500) 없음").isEqualTo(204);
        assertThat(uploaded.status()).as("업로드 — 교착(1213 → 500) 없음").isEqualTo(201);
        assertThat(unassigned(space.taskA())).isTrue();
    }

    // ── 준비 ──────────────────────────────────────────────────────────────────────

    /** 테스트마다 새 워크스페이스(합이 섞이지 않게) — manager1 OWNER, admin1 ADMIN, pmember1 MEMBER(프로젝트 MEMBER), Task 둘. */
    private record Space(String workspace, String project, String taskA, String taskB) {
    }

    private Space space() {
        String tag = "quota " + spaces.incrementAndGet();
        String workspace = ProjectWorld.createWorkspace(world.manager1(), tag);
        ProjectWorld.addWorkspaceMember(world.manager1(), workspace, world.admin1(), "ADMIN");
        ProjectWorld.addWorkspaceMember(world.manager1(), workspace, world.pmember1(), "MEMBER");
        String project = ProjectWorld.createProject(world.manager1(), workspace, tag + " P");
        ProjectWorld.addProjectMember(world.manager1(), project, world.pmember1(), "MEMBER");
        return new Space(workspace, project, TaskApi.createTask(world.manager1(), project, tag + " A"),
                TaskApi.createTask(world.manager1(), project, tag + " B"));
    }

    private ApiResponse removeMember(Space space, UUID userId) {
        return world.admin1().browser().delete("/api/v1/workspaces/" + space.workspace() + "/members/" + userId);
    }

    private static byte[] bytes(int count) {
        return Samples.text("x".repeat(count));
    }

    /** 첨부 행 하나(파일 없이) — {@code deleted} 면 삭제된 첨부. */
    private void insertRow(String taskId, long sizeBytes, boolean deleted) {
        UUID id = ids.newId();
        UUID uploader = world.manager1().id();
        jdbc.sql("""
                INSERT INTO attachments (id, task_id, comment_id, uploaded_by, file_name, storage_key, content_type,
                                         size_bytes, sha256, deleted_at, deleted_by, created_at)
                VALUES (:id, :taskId, NULL, :uploader, 'fixture.txt', :storageKey, 'text/plain', :size, :sha256,
                        :deletedAt, :deletedBy, :createdAt)
                """)
                .param("id", id)
                .param("taskId", UUID.fromString(taskId))
                .param("uploader", uploader)
                .param("storageKey", StorageKeys.forAttachment(id))
                .param("size", sizeBytes)
                .param("sha256", new byte[32])
                .param("deletedAt", deleted ? JdbcValues.utc(clock.instant()) : null)
                .param("deletedBy", deleted ? uploader : null)
                .param("createdAt", JdbcValues.utc(clock.instant()))
                .update();
    }

    private void assign(String taskId, UUID userId) {
        assertThat(jdbc.sql("UPDATE tasks SET assignee_id = :userId WHERE id = :taskId")
                .param("userId", userId).param("taskId", UUID.fromString(taskId)).update()).isEqualTo(1);
    }

    private boolean unassigned(String taskId) {
        return jdbc.sql("SELECT COUNT(*) FROM tasks WHERE id = :taskId AND assignee_id IS NULL")
                .param("taskId", UUID.fromString(taskId))
                .query(Integer.class)
                .single() == 1;
    }

    /** 이 워크스페이스의 삭제되지 않은 첨부 바이트 합 — 앱의 쿼리와 따로 쓴 검산. */
    private long usage(Space space) {
        return jdbc.sql("""
                SELECT COALESCE(SUM(size_bytes), 0) FROM attachments
                 WHERE deleted_at IS NULL
                   AND task_id IN (SELECT t.id FROM tasks t JOIN projects p ON p.id = t.project_id
                                    WHERE p.workspace_id = :workspaceId)
                """)
                .param("workspaceId", UUID.fromString(space.workspace()))
                .query(Long.class)
                .single();
    }

    private int activeRows(Space space) {
        return jdbc.sql("""
                SELECT COUNT(*) FROM attachments
                 WHERE deleted_at IS NULL
                   AND task_id IN (SELECT t.id FROM tasks t JOIN projects p ON p.id = t.project_id
                                    WHERE p.workspace_id = :workspaceId)
                """)
                .param("workspaceId", UUID.fromString(space.workspace()))
                .query(Integer.class)
                .single();
    }

    /** 결정적 잠금 테스트의 앞쪽 트랜잭션 — 별도 연결이 행을 잠근 채 둔다. 닫으면 롤백한다. */
    private static final class RowLock implements AutoCloseable {

        private final Connection connection;

        private RowLock(Connection connection) {
            this.connection = connection;
        }

        static RowLock lock(DataSource dataSource, String sql, String... ids) throws SQLException {
            Connection connection = dataSource.getConnection();
            connection.setAutoCommit(false);
            RowLock lock = new RowLock(connection);
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                for (int i = 0; i < ids.length; i++) {
                    statement.setString(i + 1, ids[i]);
                }
                int locked = 0;
                try (ResultSet resultSet = statement.executeQuery()) {
                    while (resultSet.next()) {
                        locked++;
                    }
                }
                assertThat(locked).as("잠근 행: %s", sql).isEqualTo(ids.length);
            } catch (SQLException | RuntimeException | Error e) {
                lock.close();
                throw e;
            }
            return lock;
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
