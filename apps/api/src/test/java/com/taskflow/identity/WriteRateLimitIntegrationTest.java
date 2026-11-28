package com.taskflow.identity;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.identity.application.RateLimitRules;
import com.taskflow.identity.application.RateLimiter;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.IntegrationTestBoundaries;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.AttachmentApi;
import com.taskflow.support.api.CommentApi;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.support.api.WikiApi;
import com.taskflow.support.api.WikiFileApi;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 사용자별 쓰기 한도 (D-093, P8-T02 AC2) — 실제 HTTP 경로로 댓글 작성·첨부 올리기(두 업로드 공용)·Task 생성·프로젝트 생성의 한도를
 * 검증한다.
 *
 * <p>이 클래스는 자기 컨텍스트를 쓴다: 리미터를 <b>실제 기본 한도</b>({@link RateLimitRules#defaults()} — 통합 테스트 베이스가 올린
 * 쓰기 한도를 쓰지 않는다)와 <b>정할 수 있는 시계</b>({@link LimiterClock} — 리미터에만, 잠들지 않고 창을 넘긴다)로 바꾼다. 다른 빈의
 * 시계(생성 시각·UUID)는 그대로다. 사용자는 테스트마다 새로 만들므로 카운터가 테스트 사이에 섞이지 않는다.
 *
 * <p>각 테스트: 다른 이유(400·403·404·422)로 거절된 요청을 먼저 여러 번 보낸다 → 그래도 한도만큼 성공한다(세지 않았다) → 한도+1 은
 * 429 {@code RATE_LIMITED} + {@code Retry-After} ≥ 1 이고 아무것도 쓰지 않는다 → 다른 사용자는 영향 없다 → 창이 지나면 다시 된다.
 */
@Import({IntegrationTestBoundaries.class, WriteRateLimitIntegrationTest.LimiterClockConfiguration.class})
class WriteRateLimitIntegrationTest extends IntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private LimiterClock limiterClock;

    private TestApi api;

    @BeforeEach
    void setUp() {
        api = new TestApi(mockMvc);
    }

    /** {@code comment-create:user} 20회/1분 — 답글 포함, 404·400·422 는 세지 않는다. */
    @Test
    @Tag("AC2")
    void commentCreateLimitIsPerUserSkipsRefusedRequestsAndResetsWithTheWindow() {
        ProjectWorld world = ProjectWorld.create(api, "rlcomment");
        String task = TaskApi.createTask(world.manager1(), world.p1(), "댓글 한도");
        RegisteredUser actor = world.pmember1();
        for (int i = 0; i < 3; i++) {
            CommentApi.create(actor, UUID.randomUUID().toString(), "없는 Task").expectStatus(404);
            CommentApi.create(actor, task, "").expectStatus(400);
            CommentApi.createReply(actor, task, UUID.randomUUID().toString(), "없는 부모")
                    .expectProblem(422, "INVALID_PARENT_COMMENT");
        }
        String parent = CommentApi.createComment(actor, task, "부모");
        for (int i = 1; i < 20; i++) {
            CommentApi.createReply(actor, task, parent, "답글 " + i).expectStatus(201);
        }
        long written = countComments(task);
        assertThat(written).isEqualTo(20);

        assertLimited(CommentApi.create(actor, task, "21번째"), 60);
        assertLimited(CommentApi.createReply(actor, task, parent, "21번째 답글"), 60);
        // 세지 않는 이른 판정(리뷰 R2): 한도가 찼으면 아무 일도 하기 전에 429 — 원래 404·422 였을 요청도
        assertLimited(CommentApi.create(actor, UUID.randomUUID().toString(), "없는 Task"), 60);
        assertLimited(CommentApi.createReply(actor, task, UUID.randomUUID().toString(), "없는 부모"), 60);
        assertThat(countComments(task)).isEqualTo(written);

        CommentApi.create(world.viewer1(), task, "다른 사용자").expectStatus(201);
        limiterClock.advance(Duration.ofMinutes(1));
        CommentApi.create(actor, task, "새 창").expectStatus(201);
    }

    /** {@code task-create:user} 60회/1분 — 빠른 추가({@code QuickAddTask}: 제목 + 자기 담당)·하위 Task 도 같은 한도, 403·404·400·422 는 세지 않는다. */
    @Test
    @Tag("AC2")
    void taskCreateLimitCoversEveryCreateBodySkipsRefusedRequestsAndResetsWithTheWindow() {
        ProjectWorld world = ProjectWorld.create(api, "rltask");
        RegisteredUser actor = world.pmember1();
        String readOnly = ProjectWorld.createProject(world.manager1(), world.w1(), "읽기 전용");
        ProjectWorld.addProjectMember(world.manager1(), readOnly, actor, "VIEWER");
        String parent = TaskApi.createTask(world.manager1(), world.p1(), "부모");
        for (int i = 0; i < 3; i++) {
            actor.browser().post(TaskApi.tasksPath(readOnly), Map.of("title", "VIEWER")).expectStatus(403);
            actor.browser().post(TaskApi.tasksPath(UUID.randomUUID().toString()), Map.of("title", "없음"))
                    .expectStatus(404);
            actor.browser().post(TaskApi.tasksPath(world.p1()), Map.of("title", "")).expectStatus(400);
            actor.browser().post(TaskApi.tasksPath(world.p1()),
                            Map.of("title", "일정", "startDate", "2026-05-10", "dueDate", "2026-05-01"))
                    .expectProblem(422, "INVALID_SCHEDULE");
        }
        long before = countTasks(world.p1());
        for (int i = 0; i < 60; i++) {
            switch (i % 3) {
                case 0 -> TaskApi.createTask(actor, world.p1(), "빠른 추가 " + i, Map.of("assigneeId", actor.id()));
                case 1 -> TaskApi.createTask(actor, world.p1(), "하위 " + i, Map.of("parentTaskId", parent));
                default -> TaskApi.createTask(actor, world.p1(), "모달 " + i, Map.of("priority", "HIGH"));
            }
        }
        assertThat(countTasks(world.p1())).isEqualTo(before + 60);

        assertLimited(actor.browser().post(TaskApi.tasksPath(world.p1()),
                Map.of("title", "61번째", "assigneeId", actor.id())), 60);
        assertLimited(actor.browser().post(TaskApi.tasksPath(world.p1()),
                Map.of("title", "61번째 하위", "parentTaskId", parent)), 60);
        // 세지 않는 이른 판정(리뷰 R2): 한도가 찼으면 판정·잠금·INSERT 전에 429 — 원래 403·404·422 였을 요청도
        assertLimited(actor.browser().post(TaskApi.tasksPath(readOnly), Map.of("title", "VIEWER")), 60);
        assertLimited(actor.browser().post(TaskApi.tasksPath(UUID.randomUUID().toString()), Map.of("title", "없음")),
                60);
        assertLimited(actor.browser().post(TaskApi.tasksPath(world.p1()),
                Map.of("title", "일정", "startDate", "2026-05-10", "dueDate", "2026-05-01")), 60);
        assertThat(countTasks(world.p1())).isEqualTo(before + 60);

        TaskApi.createTask(world.manager1(), world.p1(), "다른 사용자");
        limiterClock.advance(Duration.ofMinutes(1));
        TaskApi.createTask(actor, world.p1(), "새 창");
    }

    /** {@code project-create:user} 20회/1시간 — 가입·워크스페이스 생성의 기본 프로젝트는 세지 않는다, 404·400·422 도 세지 않는다. */
    @Test
    @Tag("AC2")
    void projectCreateLimitIsPerUserSkipsRefusedRequestsAndResetsWithTheWindow() {
        RegisteredUser owner = api.register("rlproject");
        String workspace = ProjectWorld.createWorkspace(owner, "프로젝트 한도");
        for (int i = 0; i < 3; i++) {
            owner.browser().post("/api/v1/projects",
                    Map.of("workspaceId", UUID.randomUUID().toString(), "name", "없음")).expectStatus(404);
            owner.browser().post("/api/v1/projects", Map.of("workspaceId", workspace, "name", "")).expectStatus(400);
            owner.browser().post("/api/v1/projects", Map.of("workspaceId", workspace, "name", "일정",
                    "startDate", "2026-05-10", "dueDate", "2026-05-01")).expectProblem(422, "INVALID_SCHEDULE");
        }
        long before = countProjects(workspace);
        for (int i = 0; i < 20; i++) {
            ProjectWorld.createProject(owner, workspace, "프로젝트 " + i);
        }
        assertThat(countProjects(workspace)).isEqualTo(before + 20);

        assertLimited(owner.browser().post("/api/v1/projects", Map.of("workspaceId", workspace, "name", "21번째")),
                3600);
        // 세지 않는 이른 판정(리뷰 R2): 한도가 찼으면 워크스페이스 잠금·INSERT 전에 429 — 원래 404·422 였을 요청도
        assertLimited(owner.browser().post("/api/v1/projects",
                Map.of("workspaceId", UUID.randomUUID().toString(), "name", "없음")), 3600);
        assertLimited(owner.browser().post("/api/v1/projects", Map.of("workspaceId", workspace, "name", "일정",
                "startDate", "2026-05-10", "dueDate", "2026-05-01")), 3600);
        assertThat(countProjects(workspace)).isEqualTo(before + 20);

        RegisteredUser member = api.register("rlprojectm");
        ProjectWorld.addWorkspaceMember(owner, workspace, member, "MEMBER");
        ProjectWorld.createProject(member, workspace, "다른 사용자");
        limiterClock.advance(Duration.ofHours(1));
        ProjectWorld.createProject(owner, workspace, "새 창");
    }

    /**
     * {@code attachment-upload:user} 10회/1분 — Task 첨부·댓글 첨부가 <b>한 한도를 함께</b> 쓴다. 403(남의 댓글)·404·400(빈 파일)·
     * 415(거부 형식)·422(댓글 첨부 10개 상한)는 세지 않는다. 429 면 메타데이터도 저장 파일도 남지 않는다(옮긴 파일은 다른 거절처럼 지운다).
     */
    @Test
    @Tag("AC2")
    void attachmentUploadLimitIsSharedByBothUploadsSkipsRefusedRequestsAndResetsWithTheWindow() {
        ProjectWorld world = ProjectWorld.create(api, "rlupload");
        RegisteredUser actor = world.pmember1();
        String task = TaskApi.createTask(world.manager1(), world.p1(), "올리기 한도");
        String full = CommentApi.createComment(actor, task, "가득 찰 댓글");
        String open = CommentApi.createComment(actor, task, "올릴 댓글");
        String others = CommentApi.createComment(world.viewer1(), task, "남의 댓글");
        String taskPath = AttachmentApi.taskAttachmentsPath(task);

        // 첫 창: 댓글 첨부 10개로 한도를 다 쓴다 → Task 첨부도 댓글 첨부도 429(한 한도), 아무것도 남지 않는다
        for (int i = 0; i < 10; i++) {
            AttachmentApi.uploadToComment(actor.browser(), full, "c" + i + ".txt", TEXT).expectStatus(201);
        }
        long attachments = countAttachments(task);
        Set<String> files = storedFiles();
        assertLimited(AttachmentApi.upload(actor.browser(), taskPath, "t.txt", TEXT), 60);
        assertLimited(AttachmentApi.uploadToComment(actor.browser(), open, "c.txt", TEXT), 60);
        // 세지 않는 이른 판정(리뷰 R2): 한도가 찼으면 애플리케이션이 파일을 임시 저장·해시·판별하기 전에 429(multipart 본문은 컨테이너가 이미
        // 읽었다 — D-052) — 원래 415·404·403·422 였을 업로드도(파일을 판별하지 않아
        // 형식도 모른다, 리소스 판정도 하지 않는다). 저장소(임시 영역 포함)는 그대로다
        assertLimited(AttachmentApi.upload(actor.browser(), taskPath, "run.exe", TEXT), 60);
        assertLimited(AttachmentApi.upload(actor.browser(),
                AttachmentApi.taskAttachmentsPath(UUID.randomUUID().toString()), "없음.txt", TEXT), 60);
        assertLimited(AttachmentApi.uploadToComment(actor.browser(), others, "남.txt", TEXT), 60);
        assertLimited(AttachmentApi.uploadToComment(actor.browser(), full, "11.txt", TEXT), 60);
        assertThat(countAttachments(task)).isEqualTo(attachments);
        assertThat(storedFiles()).isEqualTo(files);
        AttachmentApi.upload(world.manager1().browser(), taskPath, "다른 사용자.txt", TEXT).expectStatus(201);

        // 새 창: 다른 이유로 거절된 업로드는 세지 않는다 → 그 뒤에도 섞어서 10개가 되고, 11번째는 429
        limiterClock.advance(Duration.ofMinutes(1));
        for (int i = 0; i < 2; i++) {
            AttachmentApi.uploadToComment(actor.browser(), others, "남.txt", TEXT).expectStatus(403);
            AttachmentApi.upload(actor.browser(), AttachmentApi.taskAttachmentsPath(UUID.randomUUID().toString()),
                    "없음.txt", TEXT).expectStatus(404);
            AttachmentApi.upload(actor.browser(), taskPath, "빈.txt", new byte[0]).expectStatus(400);
            AttachmentApi.upload(actor.browser(), taskPath, "run.exe", TEXT).expectStatus(415);
            AttachmentApi.uploadToComment(actor.browser(), full, "11.txt", TEXT).expectProblem(422, "LIMIT_EXCEEDED");
        }
        for (int i = 0; i < 5; i++) {
            AttachmentApi.upload(actor.browser(), taskPath, "t" + i + ".txt", TEXT).expectStatus(201);
            AttachmentApi.uploadToComment(actor.browser(), open, "o" + i + ".txt", TEXT).expectStatus(201);
        }
        attachments = countAttachments(task);
        files = storedFiles();
        assertLimited(AttachmentApi.upload(actor.browser(), taskPath, "11.txt", TEXT), 60);
        assertThat(countAttachments(task)).isEqualTo(attachments);
        assertThat(storedFiles()).isEqualTo(files);

        limiterClock.advance(Duration.ofMinutes(1));
        AttachmentApi.upload(actor.browser(), taskPath, "새 창.txt", TEXT).expectStatus(201);
    }

    /**
     * 위키 파일 업로드(카드 W7 — AC-365, D-093·D-125)도 같은 {@code attachment-upload:user} 한도를 Task·댓글 첨부와 <b>함께</b> 쓴다: 위키 5개 +
     * Task 5개로 창이 차면 위키·Task 업로드 모두 429 이고(원래 404 였을 없는 페이지도 — 세지 않는 이른 판정) 행·파일이 남지 않는다. 415 는 세지
     * 않는다. 다른 사용자·새 창은 영향 없음.
     */
    @Test
    @Tag("AC-365")
    void wikiFileUploadsShareTheAttachmentUploadLimit() {
        ProjectWorld world = ProjectWorld.create(api, "rlwiki");
        RegisteredUser actor = world.pmember1();
        String task = TaskApi.createTask(world.manager1(), world.p1(), "위키 올리기 한도");
        String page = WikiApi.createPage(actor, world.w1(), "올리기 한도 페이지");
        String taskPath = AttachmentApi.taskAttachmentsPath(task);

        WikiFileApi.upload(actor.browser(), page, "run.exe", TEXT).expectStatus(415);
        for (int i = 0; i < 5; i++) {
            WikiFileApi.upload(actor.browser(), page, "w" + i + ".txt", TEXT).expectStatus(201);
            AttachmentApi.upload(actor.browser(), taskPath, "t" + i + ".txt", TEXT).expectStatus(201);
        }
        long wikiFiles = countWikiFiles(page);
        Set<String> files = storedFiles();
        assertLimited(WikiFileApi.upload(actor.browser(), page, "11.txt", TEXT), 60);
        assertLimited(WikiFileApi.upload(actor.browser(), UUID.randomUUID().toString(), "없음.txt", TEXT), 60);
        assertLimited(AttachmentApi.upload(actor.browser(), taskPath, "11.txt", TEXT), 60);
        assertThat(countWikiFiles(page)).isEqualTo(wikiFiles);
        assertThat(storedFiles()).isEqualTo(files);
        WikiFileApi.upload(world.manager1().browser(), page, "다른 사용자.txt", TEXT).expectStatus(201);

        limiterClock.advance(Duration.ofMinutes(1));
        WikiFileApi.upload(actor.browser(), page, "새 창.txt", TEXT).expectStatus(201);
    }

    private long countWikiFiles(String pageId) {
        return jdbc.sql("SELECT COUNT(*) FROM wiki_files WHERE page_id = :p AND deleted_at IS NULL")
                .param("p", UUID.fromString(pageId)).query(Long.class).single();
    }

    private static final byte[] TEXT = "rate limit".getBytes(StandardCharsets.UTF_8);

    private long countAttachments(String taskId) {
        return jdbc.sql("SELECT COUNT(*) FROM attachments WHERE task_id = :t AND deleted_at IS NULL")
                .param("t", UUID.fromString(taskId)).query(Long.class).single();
    }

    /** 저장소의 모든 파일(임시 영역 포함) — 통합 테스트는 한 JVM 에서 차례로 돈다(E-13)라 앞뒤 비교가 결정적이다. */
    private static Set<String> storedFiles() {
        Path root = IntegrationTest.attachmentStorageRoot();
        try (Stream<Path> paths = Files.walk(root)) {
            return paths.filter(Files::isRegularFile).map(path -> root.relativize(path).toString())
                    .collect(Collectors.toCollection(TreeSet::new));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void assertLimited(ApiResponse response, long windowSeconds) {
        response.expectProblem(429, "RATE_LIMITED");
        assertThat(Long.parseLong(response.header("Retry-After"))).isBetween(1L, windowSeconds);
    }

    private long countComments(String taskId) {
        return jdbc.sql("SELECT COUNT(*) FROM task_comments WHERE task_id = :t").param("t", UUID.fromString(taskId))
                .query(Long.class).single();
    }

    private long countTasks(String projectId) {
        return jdbc.sql("SELECT COUNT(*) FROM tasks WHERE project_id = :p").param("p", UUID.fromString(projectId))
                .query(Long.class).single();
    }

    private long countProjects(String workspaceId) {
        return jdbc.sql("SELECT COUNT(*) FROM projects WHERE workspace_id = :w")
                .param("w", UUID.fromString(workspaceId)).query(Long.class).single();
    }

    /** 이 컨텍스트의 리미터 — 실제 기본 한도와 정할 수 있는 시계(테스트 전략 R-06 과 같은 방식, 리미터에만). */
    @TestConfiguration(proxyBeanMethods = false)
    static class LimiterClockConfiguration {

        @Bean
        LimiterClock writeRateLimitClock() {
            return new LimiterClock(Instant.parse("2026-11-18T00:00:00Z"));
        }

        @Bean
        @Primary
        RateLimiter writeRateLimitTestLimiter(LimiterClock writeRateLimitClock) {
            return new RateLimiter(writeRateLimitClock, RateLimitRules.defaults());
        }
    }

    /** 리미터 전용 시계 — 테스트가 앞으로만 움직인다. */
    static final class LimiterClock extends Clock {

        private final AtomicReference<Instant> now;

        LimiterClock(Instant start) {
            this.now = new AtomicReference<>(start);
        }

        void advance(Duration duration) {
            now.updateAndGet(instant -> instant.plus(duration));
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now.get();
        }
    }
}
