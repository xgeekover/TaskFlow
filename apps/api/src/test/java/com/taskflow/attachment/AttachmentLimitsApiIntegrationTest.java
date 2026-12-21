package com.taskflow.attachment;

import static com.taskflow.support.api.AttachmentApi.commentAttachmentsPath;
import static com.taskflow.support.api.AttachmentApi.taskAttachmentsPath;
import static com.taskflow.support.api.ProjectWorld.addProjectMember;
import static com.taskflow.support.api.ProjectWorld.addWorkspaceMember;
import static com.taskflow.support.api.ProjectWorld.createProject;
import static com.taskflow.support.api.ProjectWorld.createWorkspace;
import static com.taskflow.support.api.ProjectWorld.projectVersion;
import static org.assertj.core.api.Assertions.assertThat;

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
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 유효 첨부 한도 읽기 (계약 {@code getWorkspaceAttachmentLimits}·{@code getProjectAttachmentLimits}, D-148 AC11 — F7). 서버 값은 테스트
 * 기본값(파일 20 MiB·용량 2 GiB). 응답은 모든 요청에서 계약 스키마로 검증된다({@code Client}). 캐시가 없으므로 수정 직후 값이 바로 보인다.
 */
@Tag("AC11")
class AttachmentLimitsApiIntegrationTest extends IntegrationTest {

    private static final long MIB = 1_048_576L;
    private static final long SERVER_FILE = 20 * MIB;
    private static final long SERVER_QUOTA = 2048 * MIB;

    @Autowired
    MockMvc mockMvc;

    private TestApi api;
    private RegisteredUser owner;
    private String workspaceId;
    private String projectId;

    @BeforeEach
    void setUp() {
        api = new TestApi(mockMvc);
        owner = api.register("limitsapiowner");
        String tag = UUID.randomUUID().toString().substring(0, 8);
        workspaceId = createWorkspace(owner, "한도 읽기 " + tag);
        projectId = createProject(owner, workspaceId, "한도 읽기 P " + tag);
    }

    /**
     * 워크스페이스 구성원(MEMBER) 누구나 — 위키 파일의 파일 상한·유효 용량·쓰는 양(Task·댓글 첨부와 위키 파일의 합)·서버 값. 워크스페이스 수정 직후
     * 값이 바뀌고, 프로젝트 값(시스템 관리자)은 이 값에 들어가지 않는다. 비구성원·없는 워크스페이스는 404, 익명은 401.
     */
    @Test
    void workspaceMembersReadTheWikiLimitTheQuotaAndTheUsage() {
        RegisteredUser member = api.register("limitsapimember");
        addWorkspaceMember(owner, workspaceId, member, "MEMBER");
        assertThat(limits(member.browser(), workspacePath(workspaceId)))
                .isEqualTo(expected(SERVER_FILE, SERVER_QUOTA, 0));

        String task = TaskApi.createTask(owner, projectId, "쓰는 양");
        String comment = CommentApi.createComment(owner, task, "쓰는 양 댓글");
        String page = WikiApi.createPage(owner, workspaceId, "쓰는 양 위키");
        AttachmentApi.upload(owner.browser(), taskAttachmentsPath(task), "a.txt", bytes(100)).expectStatus(201);
        AttachmentApi.upload(owner.browser(), commentAttachmentsPath(comment), "b.txt", bytes(200)).expectStatus(201);
        WikiFileApi.upload(owner.browser(), page, "c.txt", bytes(300)).expectStatus(201);
        assertThat(limits(member.browser(), workspacePath(workspaceId)))
                .isEqualTo(expected(SERVER_FILE, SERVER_QUOTA, 600));

        patchWorkspace(Map.of("attachmentMaxFileSizeBytes", 5 * MIB, "attachmentQuotaBytes", 512 * MIB));
        assertThat(limits(member.browser(), workspacePath(workspaceId)))
                .isEqualTo(expected(5 * MIB, 512 * MIB, 600));
        setOverride(2 * MIB);
        assertThat(limits(member.browser(), workspacePath(workspaceId))).as("위키 값 — 프로젝트 값을 쓰지 않는다")
                .isEqualTo(expected(5 * MIB, 512 * MIB, 600));

        RegisteredUser outsider = api.register("limitsapioutsider");
        outsider.browser().get(workspacePath(workspaceId)).expectProblem(404, "RESOURCE_NOT_FOUND");
        member.browser().get(workspacePath(UUID.randomUUID().toString())).expectProblem(404, "RESOURCE_NOT_FOUND");
        api.anonymous().get(workspacePath(workspaceId)).expectStatus(401);
    }

    /**
     * 프로젝트를 읽을 수 있는 사람 누구나(VIEWER 포함) — Task·댓글 첨부의 파일 상한(시스템 관리자의 프로젝트 값 포함), 용량·쓰는 양은 워크스페이스
     * 기준. 워크스페이스 수정·관리자 수정 직후 값이 바뀐다. 읽을 수 없는 사람(비구성원·구성원이 아닌 시스템 관리자)·없는 프로젝트는 404.
     */
    @Test
    void projectReadersReadTheTaskAndCommentLimitIncludingTheOverride() {
        RegisteredUser viewer = api.register("limitsapiviewer");
        addWorkspaceMember(owner, workspaceId, viewer, "MEMBER");
        addProjectMember(owner, projectId, viewer, "VIEWER");
        assertThat(limits(viewer.browser(), projectPath(projectId))).isEqualTo(expected(SERVER_FILE, SERVER_QUOTA, 0));

        patchWorkspace(Map.of("attachmentMaxFileSizeBytes", 5 * MIB, "attachmentQuotaBytes", 512 * MIB));
        assertThat(limits(viewer.browser(), projectPath(projectId))).isEqualTo(expected(5 * MIB, 512 * MIB, 0));

        setOverride(2 * MIB);
        assertThat(limits(viewer.browser(), projectPath(projectId))).isEqualTo(expected(2 * MIB, 512 * MIB, 0));
        assertThat(limits(viewer.browser(), workspacePath(workspaceId))).isEqualTo(expected(5 * MIB, 512 * MIB, 0));

        // 워크스페이스 파일 상한을 지우면(서버 값) 프로젝트 값만 남는다
        Map<String, Object> cleared = new HashMap<>();
        cleared.put("attachmentMaxFileSizeBytes", null);
        patchWorkspace(cleared);
        assertThat(limits(viewer.browser(), projectPath(projectId))).isEqualTo(expected(2 * MIB, 512 * MIB, 0));
        setOverride(null);
        assertThat(limits(viewer.browser(), projectPath(projectId))).isEqualTo(expected(SERVER_FILE, 512 * MIB, 0));

        RegisteredUser outsider = api.register("limitsapinonreader");
        outsider.browser().get(projectPath(projectId)).expectProblem(404, "RESOURCE_NOT_FOUND");
        admin().get(projectPath(projectId)).expectProblem(404, "RESOURCE_NOT_FOUND");
        viewer.browser().get(projectPath(UUID.randomUUID().toString())).expectProblem(404, "RESOURCE_NOT_FOUND");
        api.anonymous().get(projectPath(projectId)).expectStatus(401);
    }

    // ── 준비 ──────────────────────────────────────────────────────────────────────

    private Client admin;

    private Client admin() {
        if (admin == null) {
            admin = SystemAdmins.signIn(api).user().browser();
        }
        return admin;
    }

    private static String workspacePath(String workspace) {
        return "/api/v1/workspaces/" + workspace + "/attachment-limits";
    }

    private static String projectPath(String project) {
        return "/api/v1/projects/" + project + "/attachment-limits";
    }

    /** 응답 다섯 칸 — 숫자 크기(int/long)에 상관없이 long 으로 비교한다. */
    private static Map<String, Long> limits(Client browser, String path) {
        ApiResponse response = browser.get(path).expectStatus(200);
        Map<String, Long> values = new LinkedHashMap<>();
        response.jsonMap().forEach((key, value) -> values.put(key, ((Number) value).longValue()));
        return values;
    }

    private static Map<String, Long> expected(long maxFileSize, long quota, long used) {
        Map<String, Long> values = new LinkedHashMap<>();
        values.put("maxFileSizeBytes", maxFileSize);
        values.put("quotaBytes", quota);
        values.put("usedBytes", used);
        values.put("serverMaxFileSizeBytes", SERVER_FILE);
        values.put("serverQuotaBytes", SERVER_QUOTA);
        return values;
    }

    private void patchWorkspace(Map<String, Object> changes) {
        String path = "/api/v1/workspaces/" + workspaceId;
        Map<String, Object> body = new HashMap<>(changes);
        body.put("version", ((Number) owner.browser().get(path).json("$.version")).longValue());
        owner.browser().patch(path, body).expectStatus(200);
    }

    private void setOverride(Long maxFileSizeBytes) {
        Map<String, Object> body = new HashMap<>();
        body.put("version", projectVersion(owner, projectId));
        body.put("maxFileSizeBytes", maxFileSizeBytes);
        admin().put("/api/v1/admin/projects/" + projectId + "/attachment-limits", body).expectStatus(200);
    }

    private static byte[] bytes(int count) {
        byte[] content = new byte[count];
        Arrays.fill(content, (byte) 'a');
        return content;
    }
}
