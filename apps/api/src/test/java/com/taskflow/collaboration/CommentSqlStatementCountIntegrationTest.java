package com.taskflow.collaboration;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.SqlStatementCounter;
import com.taskflow.support.SqlStatementCounter.Measured;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.AttachmentApi;
import com.taskflow.support.api.AttachmentApi.Samples;
import com.taskflow.support.api.CommentApi;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 댓글 목록·대댓글 목록의 SQL 수가 결과 행 수에 비례하지 않는다 (NFR-124, testing-strategy E-19) — 같은 요청을 20행·100행으로 보내고 요청
 * 하나가 실행한 문장 수({@link SqlStatementCounter})를 비교한다. 행마다 붙는 작성자 이름·대댓글 미리보기·전체 수·첨부가 행마다 조회되면
 * 100행 쪽이 커진다. 세션 저장소 문장은 응답 크기에 따라 달라질 수 있어 뺀다(notification·milestone 의 같은 테스트와 같은 이유).
 *
 * <p>픽스처(클래스당 한 번, 공개 API): 최상위 댓글 110개 — 작성자 넷(manager1·pmember1·viewer1·owner1)을 돌려 쓰고, 셋 중 하나에는 다른
 * 작성자의 답글 2개, 다섯 중 하나는 삭제(자리 표시도 같은 문장으로 나온다). 첨부(P6-T02 2단계): 셋 중 하나의 최상위 댓글과 여섯 중 하나의
 * 첫 답글에 작성자가 파일 하나씩 — 올린 사람이 넷으로 섞인다(Task 첨부 100 안). 대댓글 목록(D-080 {@code listCommentReplies})용으로 그 뒤에
 * 대댓글 110개짜리 스레드 하나 — 작성자 넷, 넷 중 하나에 첨부, 일곱 중 하나는 삭제(최상위 목록의 앞 100행에는 들어가지 않는다).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Tag("NFR-124")
class CommentSqlStatementCountIntegrationTest extends IntegrationTest {

    private static final int FEW = 20;
    private static final int MANY = 100;
    private static final int ROWS = 110;

    @Autowired
    MockMvc mockMvc;

    private RegisteredUser viewer;
    private String task;
    private String crowdedThread;

    @BeforeAll
    void createCrowd() {
        ProjectWorld world = ProjectWorld.create(new TestApi(mockMvc), "csql");
        task = TaskApi.createTask(world.manager1(), world.p1(), "많은 댓글");
        List<RegisteredUser> authors = List.of(world.manager1(), world.pmember1(), world.viewer1(), world.owner1());
        for (int i = 0; i < ROWS; i++) {
            RegisteredUser author = authors.get(i % authors.size());
            String comment = CommentApi.createComment(author, task, "댓글 %03d".formatted(i));
            if (i % 3 == 1) {
                AttachmentApi.uploadToComment(author, comment, "첨부 %03d.txt".formatted(i), Samples.text("a" + i));
            }
            if (i % 3 == 0) {
                RegisteredUser replier = authors.get((i + 1) % authors.size());
                String first = CommentApi.reply(replier, task, comment, "답글 1");
                CommentApi.reply(authors.get((i + 2) % authors.size()), task, comment, "답글 2");
                if (i % 6 == 0) {
                    AttachmentApi.uploadToComment(replier, first, "답글 첨부 %03d.txt".formatted(i), Samples.text("r"));
                }
            }
            if (i % 5 == 0) {
                CommentApi.delete(author, comment, 0).expectStatus(204);
            }
        }
        crowdedThread = CommentApi.createComment(world.pmember1(), task, "대댓글 많은 스레드");
        for (int i = 0; i < ROWS; i++) {
            RegisteredUser author = authors.get(i % authors.size());
            String reply = CommentApi.reply(author, task, crowdedThread, "대댓글 %03d".formatted(i));
            if (i % 4 == 1) {
                AttachmentApi.uploadToComment(author, reply, "대댓글 첨부 %03d.txt".formatted(i), Samples.text("d"));
            }
            if (i % 7 == 0) {
                CommentApi.delete(author, reply, 0).expectStatus(204);
            }
        }
        viewer = world.viewer1();
    }

    @Test
    void listComments() throws Exception {
        String path = CommentApi.commentsPath(task) + "?size=";
        assertConstant("listComments", path + FEW, path + MANY);
        assertConstant("listComments (최신순)", path + FEW + "&sort=createdAt,desc", path + MANY + "&sort=createdAt,desc");
    }

    /** D-080 — 대댓글 목록도 페이지 크기와 무관한 문장 수(작성자 이름은 같은 문장, 첨부는 한 번). */
    @Test
    void listCommentReplies() throws Exception {
        String path = CommentApi.repliesPath(crowdedThread) + "?size=";
        assertConstant("listCommentReplies", path + FEW, path + MANY);
    }

    /** 결과 20행·100행 요청이 같은 수의 SQL(세션 저장소 문장 제외)을 실행한다 — 다르면 문장별 실행 횟수를 보여 준다. */
    private void assertConstant(String operation, String fewPath, String manyPath) throws Exception {
        viewer.browser().get(fewPath).expectStatus(200);
        viewer.browser().get(manyPath).expectStatus(200);
        Measured<ApiResponse> few = SqlStatementCounter.measure(() -> viewer.browser().get(fewPath));
        Measured<ApiResponse> many = SqlStatementCounter.measure(() -> viewer.browser().get(manyPath));
        assertThat(few.result().expectStatus(200).<List<Object>>json("$.items")).as("전제: 20행").hasSize(FEW);
        assertThat(many.result().expectStatus(200).<List<Object>>json("$.items")).as("전제: 100행").hasSize(MANY);
        if (operation.startsWith("listComments")) { // 최상위 목록 — 스레드마다 대댓글 미리보기
            assertThat(many.result().<List<Object>>json("$.items[*].replies[*]")).as("전제: 답글도 담겼다")
                    .hasSizeGreaterThan(50);
            assertThat(many.result().<List<Object>>json("$.items[*].replies[*].attachments[*]")).as("전제: 답글 첨부도")
                    .hasSizeGreaterThan(5);
        } else {
            assertThat(many.result().<List<Object>>json("$.items[?(@.deleted == true)]")).as("전제: 자리 표시도 담겼다")
                    .hasSizeGreaterThan(10);
        }
        assertThat(many.result().<List<Object>>json("$.items[*].attachments[*]")).as("전제: 첨부도 담겼다")
                .hasSizeGreaterThan(20);
        List<String> fewQueries = withoutSessionStore(few.statements());
        List<String> manyQueries = withoutSessionStore(many.statements());
        System.out.printf("E-19 %-34s 20행 %d문장(+세션 %d) · 100행 %d문장(+세션 %d)%n", operation, fewQueries.size(),
                few.count() - fewQueries.size(), manyQueries.size(), many.count() - manyQueries.size());
        assertThat(manyQueries).as("%s — SQL 수가 결과 행 수에 비례한다(N+1)%n20행: %s%n100행: %s", operation,
                few.histogram(), many.histogram()).hasSameSizeAs(fewQueries);
    }

    private static List<String> withoutSessionStore(List<String> statements) {
        return statements.stream().filter(sql -> !sql.toUpperCase(Locale.ROOT).contains("SPRING_SESSION")).toList();
    }
}
