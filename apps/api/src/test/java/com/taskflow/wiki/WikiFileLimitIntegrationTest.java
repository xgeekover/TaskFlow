package com.taskflow.wiki;

import static com.taskflow.support.api.AttachmentApi.taskAttachmentsPath;
import static com.taskflow.support.api.WikiApi.createPage;
import static com.taskflow.support.api.WikiApi.move;
import static com.taskflow.support.api.WikiFileApi.delete;
import static com.taskflow.support.api.WikiFileApi.upload;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.attachment.StorageFiles;
import com.taskflow.attachment.domain.AttachmentPolicies;
import com.taskflow.attachment.domain.StorageKeys;
import com.taskflow.shared.domain.IdGenerator;
import com.taskflow.shared.infrastructure.persistence.JdbcValues;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.LockWaits;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.AttachmentApi;
import com.taskflow.support.api.AttachmentApi.Samples;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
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
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 위키 파일의 상한·용량·잠금 순서 (AC-365 · AC-W14, 카드 W7, ADR-013 §3.8). 작은 워크스페이스 용량({@value #QUOTA}바이트 —
 * {@code AttachmentWorkspaceQuotaIntegrationTest} 와 같은 값이라 컨텍스트를 공유한다):
 * <ul>
 *   <li>페이지당 살아 있는 파일 {@value AttachmentPolicies#MAX_PER_WIKI_PAGE}개 — 다음은 422 {@code LIMIT_EXCEEDED}, 소프트 삭제된 파일은 세지 않는다. 99 개에서
 *       겹친 업로드 둘은 하나만 들어간다(워크스페이스 행 → 페이지 행 잠금이 개수 판정을 직렬화한다).</li>
 *   <li>워크스페이스 첨부 용량은 Task·댓글 첨부와 <b>한 용량</b>(D-092 — Queen 결정 W7): 위키 파일이 용량을 채우면 Task 업로드도, Task 첨부가
 *       채우면 위키 업로드도 422. 지운 위키 파일의 바이트는 다시 쓸 수 있다.</li>
 *   <li>잠금 순서(L3a): 업로드의 첫 행 잠금은 워크스페이스 행 배타 잠금이고 페이지 행은 그 뒤다 — 이동(워크스페이스 배타 → 살아 있는 페이지 행 전부)과
 *       같은 순서라, 이동 뒤에 줄 선 업로드는 아무 행도 쥐지 않고 기다린다. 순서가 거꾸로면(페이지 행을 먼저) 이동이 페이지 행을, 업로드가 워크스페이스
 *       행을 서로 기다려 교착(1213 → 500)이다.</li>
 * </ul>
 * 고정 행은 SQL 픽스처(파일 없이 — 개수·용량 판정은 다른 파일을 읽지 않는다).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestPropertySource(properties = "taskflow.attachment.workspace-quota=" + WikiFileLimitIntegrationTest.QUOTA + "B")
class WikiFileLimitIntegrationTest extends IntegrationTest {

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

    private final AtomicInteger spaces = new AtomicInteger();
    private ProjectWorld world;
    private ExecutorService pool;

    @BeforeAll
    void createWorld() {
        world = ProjectWorld.create(new TestApi(mockMvc), "wikifile-limit");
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
    @Tag("AC-365")
    void aPageTakesOneHundredLiveFilesAndSoftDeletedOnesDoNotCount() {
        Space space = space();
        RegisteredUser member = world.pmember1();
        for (int i = 0; i < AttachmentPolicies.MAX_PER_WIKI_PAGE - 1; i++) {
            insertWikiRow(space, space.page(), 1, false);
        }
        insertWikiRow(space, space.page(), 1, true);
        String last = upload(member.browser(), space.page(), "백 번째.txt", Samples.text("x")).expectStatus(201).json("$.id");
        assertThat(liveRows(space.page())).isEqualTo(AttachmentPolicies.MAX_PER_WIKI_PAGE);
        Set<String> files = StorageFiles.all();

        upload(member.browser(), space.page(), "넘침.txt", Samples.text("x")).expectProblem(422, "LIMIT_EXCEEDED");
        assertThat(liveRows(space.page())).as("거부 뒤 행 증가 없음").isEqualTo(AttachmentPolicies.MAX_PER_WIKI_PAGE);
        assertThat(StorageFiles.all()).as("거부된 업로드의 파일은 지워진다").isEqualTo(files);
        assertThat(StorageFiles.staging()).isEmpty();
        upload(member.browser(), space.other(), "다른 페이지.txt", Samples.text("x")).expectStatus(201); // 상한은 페이지마다

        delete(member.browser(), last).expectStatus(204);
        upload(member.browser(), space.page(), "다시.txt", Samples.text("x")).expectStatus(201);
    }

    /**
     * AC-W14 — 살아 있는 파일 99 개인 페이지에 두 사람이 <b>동시에</b> 올린다: 정확히 하나만 201, 다른 하나는 422 {@code LIMIT_EXCEEDED},
     * 살아 있는 행은 정확히 100, 거부된 업로드의 파일은 남지 않는다. 겹침은 타이밍 운이 아니다 — 별도 연결이 두 업로더의 {@code users} 행을
     * {@code FOR UPDATE} 로 쥐고 있어, INSERT 의 FK 검사(공유 잠금)가 거기서 멈춘다. 둘 다 잠금 대기에 들어간 것을 본 뒤에 놓는다:
     * <ul>
     *   <li>지금 코드: 앞 요청이 워크스페이스·페이지 행을 쥔 채 99 를 세고 INSERT 의 FK 검사에서, 뒤 요청은 워크스페이스 행에서 기다린다. 놓으면
     *       앞 요청이 커밋하고 뒤 요청은 100 을 센다 → 422.</li>
     *   <li>가드: {@code lockForUpload} 의 직렬화(워크스페이스 행 {@code FOR UPDATE} + 페이지 행 {@code FOR UPDATE})를 빼면 두 요청이 모두
     *       99 를 센 뒤 FK 검사에서 기다리고, 놓으면 둘 다 201 — 살아 있는 행 101.</li>
     * </ul>
     * 업로더가 둘인 것은 올리기 한도(사용자별 10회/1분 — 이 클래스의 다른 테스트도 pmember1 로 올린다)가 판정에 끼지 않게 하려는 것이다.
     */
    @Test
    @Tag("AC-365")
    void twoConcurrentUploadsAtNinetyNineLiveFilesLetExactlyOneIn() throws Exception {
        Space space = space();
        for (int i = 0; i < AttachmentPolicies.MAX_PER_WIKI_PAGE - 1; i++) {
            insertWikiRow(space, space.page(), 1, false);
        }
        Set<String> filesBefore = StorageFiles.all();
        List<RegisteredUser> uploaders = List.of(world.manager1(), world.pmember1());
        List<ApiResponse> responses = new ArrayList<>();
        try (HeldLock blocker = HeldLock.usersForUpdate(dataSource, uploaders)) {
            List<Future<ApiResponse>> uploads = new ArrayList<>();
            for (RegisteredUser uploader : uploaders) {
                uploads.add(pool.submit(() -> upload(uploader.browser(), space.page(), "경쟁.txt", Samples.text("x"))));
            }
            LockWaits.awaitAtLeast(2, "두 업로드가 모두 잠금을 기다려야 한다(지금 코드: FK 검사·워크스페이스 행, 가드를 빼면: 둘 다 FK 검사)");
            assertThat(uploads).as("잠금을 놓기 전에는 끝나지 않는다").noneMatch(Future::isDone);
            blocker.release();
            for (Future<ApiResponse> upload : uploads) {
                responses.add(upload.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS));
            }
        }

        assertThat(responses).extracting(ApiResponse::status).as("정확히 하나만 들어간다: %s",
                responses.stream().map(ApiResponse::body).toList()).containsExactlyInAnyOrder(201, 422);
        ApiResponse accepted = responses.stream().filter(response -> response.status() == 201).findFirst().orElseThrow();
        responses.stream().filter(response -> response.status() != 201).forEach(
                rejected -> rejected.expectProblem(422, "LIMIT_EXCEEDED"));
        assertThat(liveRows(space.page())).as("살아 있는 행은 정확히 상한").isEqualTo(AttachmentPolicies.MAX_PER_WIKI_PAGE);
        Set<String> expectedFiles = new TreeSet<>(filesBefore);
        expectedFiles.add(StorageKeys.forAttachment(UUID.fromString(accepted.json("$.id"))));
        assertThat(StorageFiles.all()).as("들어간 업로드의 파일 하나만 늘고, 거부된 업로드의 파일은 지워진다").isEqualTo(expectedFiles);
        assertThat(StorageFiles.staging()).isEmpty();
    }

    @Test
    @Tag("AC-365")
    void wikiFilesShareTheWorkspaceQuotaWithTaskAndCommentAttachments() {
        Space space = space();
        RegisteredUser member = world.pmember1();
        insertWikiRow(space, space.other(), QUOTA - 600, false);
        insertAttachmentRow(space, 590);

        String fits = upload(member.browser(), space.page(), "fits.txt", bytes(10)).expectStatus(201).json("$.id");
        assertThat(usage(space)).as("정확히 용량 — 위키 + 첨부").isEqualTo(QUOTA);
        Set<String> files = StorageFiles.all();

        upload(member.browser(), space.page(), "over.txt", bytes(1)).expectProblem(422, "LIMIT_EXCEEDED");
        AttachmentApi.upload(member.browser(), taskAttachmentsPath(space.task()), "over.txt", bytes(1))
                .expectProblem(422, "LIMIT_EXCEEDED"); // 위키 파일의 바이트를 Task 업로드도 센다
        assertThat(usage(space)).isEqualTo(QUOTA);
        assertThat(StorageFiles.all()).isEqualTo(files);

        delete(member.browser(), fits).expectStatus(204);
        AttachmentApi.upload(member.browser(), taskAttachmentsPath(space.task()), "again.txt", bytes(10)).expectStatus(201);
        assertThat(usage(space)).as("지운 위키 파일의 바이트는 다시 쓸 수 있다").isEqualTo(QUOTA);
        upload(member.browser(), space.page(), "over again.txt", bytes(1)).expectProblem(422, "LIMIT_EXCEEDED");

        Space other = space();
        upload(member.browser(), other.page(), "whole.txt", bytes((int) QUOTA)).expectStatus(201); // 다른 워크스페이스는 자기 합만
    }

    /**
     * L3a — 이동이 워크스페이스 행을 기다리는 뒤에 업로드가 줄 선다(둘 다 별도 연결의 워크스페이스 행 공유 잠금 뒤). 놓으면 이동이 워크스페이스
     * 행 → 살아 있는 페이지 행 전부를 잠그고 끝나고, 업로드는 그 뒤에 워크스페이스 행 → 페이지 행을 잠근다: 200·201, 교착(1213 → 500) 없음.
     * 가드: 업로드가 페이지 행을 먼저 잠그면 이동이 그 페이지 행을, 업로드가 이동이 쥔 워크스페이스 행을 기다려 교착이다.
     */
    @Test
    @Tag("AC-365")
    void anUploadQueuedBehindAMoveNeverDeadlocks() throws Exception {
        Space space = space();
        RegisteredUser owner = world.manager1();
        ApiResponse moved;
        ApiResponse uploaded;
        try (HeldLock blocker = HeldLock.workspaceShare(dataSource, space.workspace())) {
            Future<ApiResponse> move = pool.submit(() -> move(owner, space.other(), space.page(), null));
            LockWaits.awaitAtLeast(1, "이동이 워크스페이스 행 배타 잠금을 기다려야 한다");
            Future<ApiResponse> upload = pool.submit(() -> upload(world.pmember1().browser(), space.page(), "이동 중.png",
                    Samples.png()));
            LockWaits.awaitAtLeast(2, "업로드도 워크스페이스 행에서 기다려야 한다(페이지 행을 쥐지 않고)");
            assertThat(move.isDone() || upload.isDone()).as("워크스페이스 행을 놓기 전에는 끝나지 않는다").isFalse();
            blocker.release();
            moved = move.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            uploaded = upload.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        }

        assertThat(moved.status()).as("이동 — 교착(1213 → 500) 없음: %s", moved.body()).isEqualTo(200);
        assertThat(uploaded.status()).as("업로드 — 교착(1213 → 500) 없음: %s", uploaded.body()).isEqualTo(201);
        assertThat(liveRows(space.page())).isEqualTo(1);
        assertThat(jdbc.sql("SELECT CAST(parent_id AS CHAR) FROM wiki_pages WHERE id = :id")
                .param("id", UUID.fromString(space.other())).query(String.class).single()).isEqualTo(space.page());
    }

    // ── 준비 ──────────────────────────────────────────────────────────────────────

    /** 테스트마다 새 워크스페이스(합이 섞이지 않게) — manager1 OWNER, pmember1 MEMBER(프로젝트 MEMBER), Task 하나, 위키 페이지 둘. */
    private record Space(String workspace, String task, String page, String other) {
    }

    private Space space() {
        String tag = "wikifile limit " + spaces.incrementAndGet();
        String workspace = ProjectWorld.createWorkspace(world.manager1(), tag);
        ProjectWorld.addWorkspaceMember(world.manager1(), workspace, world.pmember1(), "MEMBER");
        String project = ProjectWorld.createProject(world.manager1(), workspace, tag + " P");
        ProjectWorld.addProjectMember(world.manager1(), project, world.pmember1(), "MEMBER");
        return new Space(workspace, TaskApi.createTask(world.manager1(), project, tag + " T"),
                createPage(world.manager1(), workspace, tag + " 페이지"), createPage(world.manager1(), workspace, tag + " 다른 페이지"));
    }

    private static byte[] bytes(int count) {
        return Samples.text("x".repeat(count));
    }

    /** 위키 파일 행 하나(파일 없이) — {@code deleted} 면 소프트 삭제된 파일. */
    private void insertWikiRow(Space space, String pageId, long sizeBytes, boolean deleted) {
        UUID id = ids.newId();
        UUID uploader = world.manager1().id();
        jdbc.sql("""
                INSERT INTO wiki_files (id, workspace_id, page_id, uploaded_by, file_name, storage_key, content_type,
                                        size_bytes, sha256, deleted_at, deleted_by, created_at)
                VALUES (:id, :workspaceId, :pageId, :uploader, 'fixture.txt', :storageKey, 'text/plain', :size, :sha256,
                        :deletedAt, :deletedBy, :createdAt)
                """)
                .param("id", id)
                .param("workspaceId", UUID.fromString(space.workspace()))
                .param("pageId", UUID.fromString(pageId))
                .param("uploader", uploader)
                .param("storageKey", StorageKeys.forAttachment(id))
                .param("size", sizeBytes)
                .param("sha256", new byte[32])
                .param("deletedAt", deleted ? JdbcValues.utc(clock.instant()) : null)
                .param("deletedBy", deleted ? uploader : null)
                .param("createdAt", JdbcValues.utc(clock.instant()))
                .update();
    }

    /** Task 첨부 행 하나(파일 없이). */
    private void insertAttachmentRow(Space space, long sizeBytes) {
        UUID id = ids.newId();
        jdbc.sql("""
                INSERT INTO attachments (id, task_id, comment_id, uploaded_by, file_name, storage_key, content_type,
                                         size_bytes, sha256, deleted_at, deleted_by, created_at)
                VALUES (:id, :taskId, NULL, :uploader, 'fixture.txt', :storageKey, 'text/plain', :size, :sha256, NULL, NULL,
                        :createdAt)
                """)
                .param("id", id)
                .param("taskId", UUID.fromString(space.task()))
                .param("uploader", world.manager1().id())
                .param("storageKey", StorageKeys.forAttachment(id))
                .param("size", sizeBytes)
                .param("sha256", new byte[32])
                .param("createdAt", JdbcValues.utc(clock.instant()))
                .update();
    }

    private int liveRows(String pageId) {
        return jdbc.sql("SELECT COUNT(*) FROM wiki_files WHERE page_id = :p AND deleted_at IS NULL")
                .param("p", UUID.fromString(pageId)).query(Integer.class).single();
    }

    /** 이 워크스페이스의 살아 있는 Task·댓글 첨부 + 위키 파일 바이트 합 — 앱의 쿼리와 따로 쓴 검산. */
    private long usage(Space space) {
        UUID workspace = UUID.fromString(space.workspace());
        long attachments = jdbc.sql("""
                SELECT COALESCE(SUM(size_bytes), 0) FROM attachments
                 WHERE deleted_at IS NULL
                   AND task_id IN (SELECT t.id FROM tasks t JOIN projects p ON p.id = t.project_id WHERE p.workspace_id = :w)
                """).param("w", workspace).query(Long.class).single();
        long wiki = jdbc.sql("SELECT COALESCE(SUM(size_bytes), 0) FROM wiki_files WHERE deleted_at IS NULL AND workspace_id = :w")
                .param("w", workspace).query(Long.class).single();
        return attachments + wiki;
    }

    /** 행 잠금을 쥔 별도 연결. 닫으면 롤백한다(단언이 실패해도 요청들이 끝나게). */
    private static final class HeldLock implements AutoCloseable {

        private final Connection connection;

        private HeldLock(Connection connection) {
            this.connection = connection;
        }

        /** 워크스페이스 행의 공유 잠금. */
        static HeldLock workspaceShare(DataSource dataSource, String workspaceId) throws SQLException {
            return hold(dataSource, "SELECT id FROM workspaces WHERE id = ? LOCK IN SHARE MODE", List.of(workspaceId));
        }

        /** 사용자 행들의 배타 잠금 — 그 사용자가 {@code uploaded_by} 인 INSERT 의 FK 검사(공유 잠금)가 여기서 기다린다. */
        static HeldLock usersForUpdate(DataSource dataSource, List<RegisteredUser> users) throws SQLException {
            String placeholders = String.join(", ", users.stream().map(user -> "?").toList());
            return hold(dataSource, "SELECT id FROM users WHERE id IN (" + placeholders + ") FOR UPDATE",
                    users.stream().map(user -> user.id().toString()).toList());
        }

        private static HeldLock hold(DataSource dataSource, String sql, List<String> ids) throws SQLException {
            Connection connection = dataSource.getConnection();
            connection.setAutoCommit(false);
            HeldLock lock = new HeldLock(connection);
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                for (int i = 0; i < ids.size(); i++) {
                    statement.setString(i + 1, ids.get(i));
                }
                int rows = 0;
                try (ResultSet resultSet = statement.executeQuery()) {
                    while (resultSet.next()) {
                        rows++;
                    }
                }
                assertThat(rows).as("잠근 행 수").isEqualTo(ids.size());
            } catch (SQLException | RuntimeException | AssertionError e) {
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
