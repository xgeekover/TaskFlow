package com.taskflow.attachment;

import static com.taskflow.support.api.AttachmentApi.commentAttachmentsPath;
import static com.taskflow.support.api.AttachmentApi.taskAttachmentsPath;
import static com.taskflow.support.api.ProjectWorld.addProjectMember;
import static com.taskflow.support.api.ProjectWorld.addWorkspaceMember;
import static com.taskflow.support.api.ProjectWorld.createProject;
import static com.taskflow.support.api.ProjectWorld.createWorkspace;
import static com.taskflow.support.api.ProjectWorld.projectVersion;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.attachment.domain.StorageKeys;
import com.taskflow.identity.application.RateLimitKey;
import com.taskflow.identity.application.RateLimiter;
import com.taskflow.shared.domain.IdGenerator;
import com.taskflow.shared.infrastructure.persistence.JdbcValues;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.AttachmentApi;
import com.taskflow.support.api.Client;
import com.taskflow.support.api.CommentApi;
import com.taskflow.support.api.SystemAdmins;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.support.api.WikiApi;
import com.taskflow.support.api.WikiFileApi;
import java.time.Clock;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 설정할 수 있는 첨부 한도의 업로드 판정 (D-148 AC10 — F5·F6). 서버 값은 테스트 기본값(파일 20 MiB·용량 2 GiB — 공용 컨텍스트, 따로 띄우지
 * 않는다). 워크스페이스 값은 OWNER 의 {@code updateWorkspace}, 프로젝트 값은 시스템 관리자의 {@code updateAdminProjectAttachmentLimit} 로 둔다.
 * API 가 거절하는 값(부모보다 큰 저장값 — 운영자가 서버 값을 나중에 낮춘 경우)은 SQL 로 직접 써서 업로드가 여전히 깎는지 본다(안전망).
 *
 * <p>판정 순서: 404·403·409 → 유효 파일 상한 413 → 개수 422 → 유효 용량 422 → 올리기 한도. 413·422 로 거절된 업로드는 행·저장 파일을 남기지
 * 않는다. 용량 고정 행은 SQL 픽스처(파일 없이 — 용량 판정은 다른 첨부의 파일을 읽지 않는다).
 */
@Tag("AC10")
class AttachmentConfigurableLimitsIntegrationTest extends IntegrationTest {

    private static final long MIB = 1_048_576L;
    private static final long SERVER_FILE = 20 * MIB;
    private static final long SERVER_QUOTA = 2048 * MIB;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    IdGenerator ids;

    @Autowired
    Clock clock;

    @Autowired
    RateLimiter rateLimiter;

    private final AtomicInteger spaces = new AtomicInteger();
    private TestApi api;
    private Client admin;

    @BeforeEach
    void setUp() {
        api = new TestApi(mockMvc);
    }

    // ── 파일 상한 ────────────────────────────────────────────────────────────────────

    /** 워크스페이스 값이 세 업로드 경로 모두의 상한 — 정확히 상한은 201, 1바이트 더는 413(행·파일 증가 없음). */
    @Test
    void uploadsExactlyAtTheWorkspaceLimitPassAndOneByteMoreIs413OnAllThreePaths() {
        Space space = space();
        patchWorkspace(space, Map.of("attachmentMaxFileSizeBytes", MIB));

        task(space, bytes(MIB)).expectStatus(201);
        comment(space, bytes(MIB)).expectStatus(201);
        wiki(space, bytes(MIB)).expectStatus(201);
        long rows = activeRows(space);
        long used = usage(space);
        Set<String> files = StorageFiles.all();

        task(space, bytes(MIB + 1)).expectProblem(413, "PAYLOAD_TOO_LARGE");
        comment(space, bytes(MIB + 1)).expectProblem(413, "PAYLOAD_TOO_LARGE");
        wiki(space, bytes(MIB + 1)).expectProblem(413, "PAYLOAD_TOO_LARGE");

        assertThat(activeRows(space)).as("거부 뒤 행 증가 없음").isEqualTo(rows);
        assertThat(usage(space)).isEqualTo(used).isEqualTo(3 * MIB);
        assertThat(StorageFiles.all()).as("거부된 업로드의 파일은 지워진다").isEqualTo(files);
        assertThat(StorageFiles.staging()).isEmpty();
    }

    /** 프로젝트 값(시스템 관리자)은 Task·댓글 첨부에만 — 위키 파일은 워크스페이스 값을 쓴다. 지우면 워크스페이스 값으로 돌아간다. */
    @Test
    void theProjectOverrideAppliesToTaskAndCommentAttachmentsButNotToWikiFiles() {
        Space space = space();
        patchWorkspace(space, Map.of("attachmentMaxFileSizeBytes", 2 * MIB));
        setOverride(space, MIB);

        task(space, bytes(MIB)).expectStatus(201);
        comment(space, bytes(MIB)).expectStatus(201);
        task(space, bytes(MIB + 1)).expectProblem(413, "PAYLOAD_TOO_LARGE");
        comment(space, bytes(MIB + 1)).expectProblem(413, "PAYLOAD_TOO_LARGE");

        wiki(space, bytes(MIB + 1)).expectStatus(201); // 프로젝트 값을 쓰면 413
        wiki(space, bytes(2 * MIB)).expectStatus(201);
        wiki(space, bytes(2 * MIB + 1)).expectProblem(413, "PAYLOAD_TOO_LARGE");

        setOverride(space, null);
        task(space, bytes(MIB + 1)).expectStatus(201);
        comment(space, bytes(2 * MIB)).expectStatus(201);
        task(space, bytes(2 * MIB + 1)).expectProblem(413, "PAYLOAD_TOO_LARGE");
    }

    /**
     * 안전망(F5) — API 로는 저장할 수 없는 값을 SQL 로 직접 쓴다. 프로젝트 값이 워크스페이스 값보다 크면 워크스페이스 값이, 워크스페이스 값이 서버 값보다
     * 크면 서버 값이 걸린다(서버 값을 넘는 파일은 본문 판정의 413 이 먼저 막는다 — 같은 413, 같은 경계).
     */
    @Test
    void storedValuesAboveTheirParentsStillClampAtUpload() {
        Space space = space();
        patchWorkspace(space, Map.of("attachmentMaxFileSizeBytes", MIB));
        sqlProjectOverride(space, 5 * MIB);

        task(space, bytes(MIB + 1)).expectProblem(413, "PAYLOAD_TOO_LARGE");
        comment(space, bytes(MIB + 1)).expectProblem(413, "PAYLOAD_TOO_LARGE");
        task(space, bytes(MIB)).expectStatus(201);

        sqlWorkspace(space, "attachment_max_file_size_bytes", 40 * MIB); // 서버 값(20 MiB)보다 크다
        task(space, bytes(5 * MIB + 1)).expectProblem(413, "PAYLOAD_TOO_LARGE"); // 가장 작은 값 — 프로젝트 5 MiB
        comment(space, bytes(5 * MIB)).expectStatus(201);
        sqlProjectOverride(space, null);
        task(space, bytes(SERVER_FILE)).expectStatus(201);
        task(space, bytes(SERVER_FILE + 1)).expectProblem(413, "PAYLOAD_TOO_LARGE");
        wiki(space, bytes(SERVER_FILE + 1)).expectProblem(413, "PAYLOAD_TOO_LARGE");

        // 용량: 저장값(4 GiB)이 서버 값(2 GiB)보다 크면 서버 값이 용량이다
        Space quota = space();
        sqlWorkspace(quota, "attachment_quota_bytes", 2 * SERVER_QUOTA);
        insertRow(quota, SERVER_QUOTA - usage(quota) - 10);
        task(quota, bytes(10)).expectStatus(201);
        assertThat(usage(quota)).isEqualTo(SERVER_QUOTA);
        task(quota, bytes(1)).expectProblem(422, "LIMIT_EXCEEDED");
        wiki(quota, bytes(1)).expectProblem(422, "LIMIT_EXCEEDED");
    }

    // ── 용량 ───────────────────────────────────────────────────────────────────────

    /** 워크스페이스 용량 — 정확히 채우면 201, 1바이트 더는 422 {@code LIMIT_EXCEEDED}(세 경로, Task·댓글·위키의 한 합). */
    @Test
    void theWorkspaceQuotaExactlyReachedPassesAndOneByteMoreIs422() {
        Space space = space();
        patchWorkspace(space, Map.of("attachmentQuotaBytes", MIB));
        insertRow(space, MIB - 30);

        task(space, bytes(10)).expectStatus(201);
        comment(space, bytes(10)).expectStatus(201);
        wiki(space, bytes(10)).expectStatus(201);
        assertThat(usage(space)).as("정확히 용량").isEqualTo(MIB);
        Set<String> files = StorageFiles.all();

        task(space, bytes(1)).expectProblem(422, "LIMIT_EXCEEDED");
        comment(space, bytes(1)).expectProblem(422, "LIMIT_EXCEEDED");
        wiki(space, bytes(1)).expectProblem(422, "LIMIT_EXCEEDED");

        assertThat(usage(space)).isEqualTo(MIB);
        assertThat(StorageFiles.all()).isEqualTo(files);
        assertThat(StorageFiles.staging()).isEmpty();
    }

    /** 용량을 지금 쓰는 양보다 낮춰도 저장된다 — 새 업로드는 422, 삭제(첨부·위키 파일)는 그대로 된다. */
    @Test
    void aQuotaBelowTheUsageRefusesNewUploadsWhileDeletesStillWork() {
        Space space = space();
        String attachment = task(space, bytes(100)).expectStatus(201).json("$.id");
        String wikiFile = wiki(space, bytes(100)).expectStatus(201).json("$.id");
        insertRow(space, MIB + MIB / 2);
        patchWorkspace(space, Map.of("attachmentQuotaBytes", MIB));

        task(space, bytes(1)).expectProblem(422, "LIMIT_EXCEEDED");
        comment(space, bytes(1)).expectProblem(422, "LIMIT_EXCEEDED");
        wiki(space, bytes(1)).expectProblem(422, "LIMIT_EXCEEDED");

        AttachmentApi.delete(space.owner().browser(), attachment).expectStatus(204);
        WikiFileApi.delete(space.owner().browser(), wikiFile).expectStatus(204);
        assertThat(usage(space)).isEqualTo(MIB + MIB / 2);
        task(space, bytes(1)).expectProblem(422, "LIMIT_EXCEEDED"); // 여전히 용량보다 많이 쓴다
    }

    // ── 판정 순서 ──────────────────────────────────────────────────────────────────

    /**
     * 유효 파일 상한(서버 값보다 작은)을 넘는 파일도 권한 판정이 먼저다 — 비구성원 404(존재·설정을 숨김), 프로젝트 VIEWER 403, 남의 댓글 403,
     * 보관된 프로젝트 409. 413 이 먼저면 설정값이 새어 나간다.
     */
    @Test
    void notFoundForbiddenAndArchivedComeBeforeTheEffectiveLimit() {
        Space space = space();
        patchWorkspace(space, Map.of("attachmentMaxFileSizeBytes", MIB));
        byte[] over = bytes(2 * MIB);
        RegisteredUser outsider = api.register("cfglimitoutsider");
        RegisteredUser viewer = api.register("cfglimitviewer");
        addWorkspaceMember(space.owner(), space.workspace(), viewer, "MEMBER");
        addProjectMember(space.owner(), space.project(), viewer, "VIEWER");

        AttachmentApi.upload(outsider.browser(), taskAttachmentsPath(space.task()), "over.txt", over)
                .expectProblem(404, "RESOURCE_NOT_FOUND");
        AttachmentApi.upload(outsider.browser(), commentAttachmentsPath(space.comment()), "over.txt", over)
                .expectProblem(404, "RESOURCE_NOT_FOUND");
        WikiFileApi.upload(outsider.browser(), space.page(), "over.txt", over).expectProblem(404, "RESOURCE_NOT_FOUND");
        AttachmentApi.upload(viewer.browser(), taskAttachmentsPath(space.task()), "over.txt", over)
                .expectProblem(403, "ACCESS_DENIED");
        AttachmentApi.upload(viewer.browser(), commentAttachmentsPath(space.comment()), "over.txt", over)
                .expectProblem(403, "ACCESS_DENIED");

        space.owner().browser().post("/api/v1/projects/" + space.project() + "/archive",
                Map.of("version", projectVersion(space.owner(), space.project()))).expectStatus(200);
        task(space, over).expectProblem(409, "PROJECT_ARCHIVED");
        assertThat(activeRows(space)).isZero();
        assertThat(StorageFiles.staging()).isEmpty();
    }

    /**
     * 유효 파일 상한의 413 은 올리기 한도({@code attachment-upload:user})를 쓰지 않는다. 결정적으로: 그 사용자의 창을 한도 − 1 까지 채운 뒤 세 경로의
     * 413 을 보내고, 그다음 업로드가 마지막 한 번을 써서 201, 그다음은 429. 413 이 한 번이라도 셌으면 201 자리가 429 다. (판정 순서 자체 —
     * 한도 판정보다 앞 — 는 {@code AttachmentServiceTest} 가 고정한다. 여기서는 바깥에서 보이는 결과를 본다.)
     */
    @Test
    void anEffectiveLimit413DoesNotUseTheUploadPermit() {
        Space space = space();
        patchWorkspace(space, Map.of("attachmentMaxFileSizeBytes", MIB));
        int limit = rateLimiter.rules().rule(RateLimitKey.ATTACHMENT_UPLOAD_USER).limit();
        for (int i = 0; i < limit - 1; i++) {
            rateLimiter.acquire(RateLimitKey.ATTACHMENT_UPLOAD_USER, space.owner().id().toString());
        }

        task(space, bytes(MIB + 1)).expectProblem(413, "PAYLOAD_TOO_LARGE");
        comment(space, bytes(MIB + 1)).expectProblem(413, "PAYLOAD_TOO_LARGE");
        wiki(space, bytes(MIB + 1)).expectProblem(413, "PAYLOAD_TOO_LARGE");

        task(space, bytes(10)).expectStatus(201);
        task(space, bytes(10)).expectProblem(429, "RATE_LIMITED");
    }

    // ── 준비 ──────────────────────────────────────────────────────────────────────

    /** 테스트마다 새 OWNER·워크스페이스(합·한도가 섞이지 않게) — 프로젝트·Task·OWNER 의 댓글·위키 페이지 하나씩. */
    private record Space(RegisteredUser owner, String workspace, String project, String task, String comment,
            String page) {
    }

    private Space space() {
        String tag = "cfglimit " + spaces.incrementAndGet() + " " + UUID.randomUUID().toString().substring(0, 8);
        RegisteredUser owner = api.register("cfglimitowner");
        String workspace = createWorkspace(owner, tag);
        String project = createProject(owner, workspace, tag + " P");
        String task = TaskApi.createTask(owner, project, tag + " T");
        String comment = CommentApi.createComment(owner, task, "한도 댓글");
        String page = WikiApi.createPage(owner, workspace, tag + " 위키");
        return new Space(owner, workspace, project, task, comment, page);
    }

    private ApiResponse task(Space space, byte[] content) {
        return AttachmentApi.upload(space.owner().browser(), taskAttachmentsPath(space.task()), "file.txt", content);
    }

    private ApiResponse comment(Space space, byte[] content) {
        return AttachmentApi.upload(space.owner().browser(), commentAttachmentsPath(space.comment()), "file.txt",
                content);
    }

    private ApiResponse wiki(Space space, byte[] content) {
        return WikiFileApi.upload(space.owner().browser(), space.page(), "file.txt", content);
    }

    private void patchWorkspace(Space space, Map<String, Object> changes) {
        String path = "/api/v1/workspaces/" + space.workspace();
        Map<String, Object> body = new HashMap<>(changes);
        body.put("version", ((Number) space.owner().browser().get(path).json("$.version")).longValue());
        space.owner().browser().patch(path, body).expectStatus(200);
    }

    private void setOverride(Space space, Long maxFileSizeBytes) {
        if (admin == null) {
            admin = SystemAdmins.signIn(api).user().browser();
        }
        Map<String, Object> body = new HashMap<>();
        body.put("version", projectVersion(space.owner(), space.project()));
        body.put("maxFileSizeBytes", maxFileSizeBytes);
        admin.put("/api/v1/admin/projects/" + space.project() + "/attachment-limits", body).expectStatus(200);
    }

    /** API 가 거절하는 값을 직접 쓴다(운영자가 서버 값을 낮춘 뒤 남은 값의 재현) — DB CHECK(1 MiB 배수)는 지킨다. */
    private void sqlWorkspace(Space space, String column, long value) {
        assertThat(column).isIn("attachment_max_file_size_bytes", "attachment_quota_bytes");
        assertThat(jdbc.sql("UPDATE workspaces SET " + column + " = :value WHERE id = :id")
                .param("value", value).param("id", UUID.fromString(space.workspace())).update()).isEqualTo(1);
    }

    private void sqlProjectOverride(Space space, Long value) {
        assertThat(jdbc.sql("UPDATE projects SET attachment_max_file_size_bytes = :value WHERE id = :id")
                .param("value", value).param("id", UUID.fromString(space.project())).update()).isEqualTo(1);
    }

    private static byte[] bytes(long count) {
        byte[] content = new byte[Math.toIntExact(count)];
        Arrays.fill(content, (byte) 'a');
        return content;
    }

    /** 첨부 행 하나(파일 없이) — 그 워크스페이스의 Task 에. */
    private void insertRow(Space space, long sizeBytes) {
        UUID id = ids.newId();
        jdbc.sql("""
                INSERT INTO attachments (id, task_id, comment_id, uploaded_by, file_name, storage_key, content_type,
                                         size_bytes, sha256, deleted_at, deleted_by, created_at)
                VALUES (:id, :taskId, NULL, :uploader, 'fixture.txt', :storageKey, 'text/plain', :size, :sha256,
                        NULL, NULL, :createdAt)
                """)
                .param("id", id)
                .param("taskId", UUID.fromString(space.task()))
                .param("uploader", space.owner().id())
                .param("storageKey", StorageKeys.forAttachment(id))
                .param("size", sizeBytes)
                .param("sha256", new byte[32])
                .param("createdAt", JdbcValues.utc(clock.instant()))
                .update();
    }

    /** 이 워크스페이스의 삭제되지 않은 Task·댓글 첨부와 위키 파일 바이트 합 — 앱의 쿼리와 따로 쓴 검산. */
    private long usage(Space space) {
        return jdbc.sql("""
                SELECT (SELECT COALESCE(SUM(a.size_bytes), 0) FROM attachments a
                          JOIN tasks t ON t.id = a.task_id JOIN projects p ON p.id = t.project_id
                         WHERE a.deleted_at IS NULL AND p.workspace_id = :workspaceId)
                     + (SELECT COALESCE(SUM(f.size_bytes), 0) FROM wiki_files f
                         WHERE f.deleted_at IS NULL AND f.workspace_id = :workspaceId)
                """)
                .param("workspaceId", UUID.fromString(space.workspace()))
                .query(Long.class)
                .single();
    }

    private long activeRows(Space space) {
        return jdbc.sql("""
                SELECT (SELECT COUNT(*) FROM attachments a
                          JOIN tasks t ON t.id = a.task_id JOIN projects p ON p.id = t.project_id
                         WHERE a.deleted_at IS NULL AND p.workspace_id = :workspaceId)
                     + (SELECT COUNT(*) FROM wiki_files f WHERE f.deleted_at IS NULL AND f.workspace_id = :workspaceId)
                """)
                .param("workspaceId", UUID.fromString(space.workspace()))
                .query(Long.class)
                .single();
    }
}
