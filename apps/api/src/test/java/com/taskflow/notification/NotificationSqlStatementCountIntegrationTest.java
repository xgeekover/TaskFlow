package com.taskflow.notification;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.SqlStatementCounter;
import com.taskflow.support.SqlStatementCounter.Measured;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.NotificationApi;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 알림 목록·활동 이력의 SQL 수가 결과 행 수에 비례하지 않는다 (NFR-124, testing-strategy E-19). 같은 요청을 결과 20행·100행으로 보내고
 * 요청 하나가 실행한 문장 수({@link SqlStatementCounter})를 비교한다 — 행마다 붙는 행위자 이름·Task 제목·프로젝트 이름이 행마다 조회되면
 * 100행 쪽이 커진다. 세션 저장소 문장은 응답 크기에 따라 +1 이 되므로 뺀다({@code ListSqlStatementCountIntegrationTest} 와 같은 이유).
 *
 * <p>픽스처(클래스당 한 번, 공개 API): 수신자 pmember1 에게 Task 110개를 배정 — 행위자 둘(manager1·owner1)·프로젝트 둘로 섞는다
 * (알림 110건). 활동 이력은 Task 하나의 제목을 110번 바꾼다(이력 111건).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Tag("NFR-124")
class NotificationSqlStatementCountIntegrationTest extends IntegrationTest {

    private static final int FEW = 20;
    private static final int MANY = 100;
    private static final int ROWS = 110;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private RegisteredUser recipient;
    private RegisteredUser historyViewer;
    private String historyTask;

    @BeforeAll
    void createCrowd() {
        ProjectWorld world = ProjectWorld.create(new TestApi(mockMvc), "nsql");
        recipient = world.pmember1();
        String p2 = ProjectWorld.createProject(world.manager1(), world.w1(), "nsql P2");
        ProjectWorld.addProjectMember(world.manager1(), p2, recipient, "MEMBER");
        for (int i = 0; i < ROWS; i++) {
            RegisteredUser actor = i % 2 == 0 ? world.manager1() : world.owner1();
            TaskApi.createTask(actor, i % 3 == 0 ? p2 : world.p1(), "알림 %03d".formatted(i),
                    Map.of("assigneeId", recipient.id().toString()));
        }
        historyTask = TaskApi.createTask(world.manager1(), world.p1(), "이력 0");
        for (int i = 1; i <= ROWS; i++) {
            TaskApi.patch(world.manager1(), historyTask, Map.of("title", "이력 " + i)).expectStatus(200);
        }
        historyViewer = world.viewer1();
    }

    @Test
    void listNotifications() throws Exception {
        assertConstant("listNotifications", recipient, NotificationApi.NOTIFICATIONS + "?size=" + FEW,
                NotificationApi.NOTIFICATIONS + "?size=" + MANY);
        assertConstant("listNotifications (unreadOnly)", recipient,
                NotificationApi.NOTIFICATIONS + "?unreadOnly=true&size=" + FEW,
                NotificationApi.NOTIFICATIONS + "?unreadOnly=true&size=" + MANY);
    }

    @Test
    void listTaskActivities() throws Exception {
        String path = NotificationApi.activitiesPath(historyTask) + "?size=";
        assertConstant("listTaskActivities", historyViewer, path + FEW, path + MANY);
    }

    /**
     * ADR-012 체크리스트 #9 — 미읽음 수는 카운터 컬럼이 아니라 목록과 같은 필터의 {@code COUNT(*)} 다(§3.4): {@code GET
     * /notifications/unread-count} 가 실행한 SQL(세션 저장소 제외) 중 {@code notifications} 를 건드리는 것은 {@code SELECT COUNT(*) FROM
     * notifications …} 하나뿐이고, 쓰는 문장은 없다(읽기가 카운터를 고치지 않는다). 스키마에도 미읽음 카운터 컬럼이 없다.
     */
    @Test
    @Tag("ADR-012")
    void unreadCountIsACountOfTheRowsNotAStoredCounter() throws Exception {
        recipient.browser().get(NotificationApi.UNREAD_COUNT).expectStatus(200);
        Measured<ApiResponse> measured = SqlStatementCounter.measure(
                () -> recipient.browser().get(NotificationApi.UNREAD_COUNT));

        assertThat(measured.result().expectStatus(200).<Integer>json("$.count")).as("배정 알림 %d건 모두 미읽음", ROWS)
                .isEqualTo(ROWS);
        List<String> queries = withoutSessionStore(measured.statements());
        assertThat(queries.stream().filter(sql -> sql.toLowerCase(Locale.ROOT).matches(".*\\bnotifications\\b.*")))
                .as("notifications 를 건드리는 문장 — %s", queries).singleElement()
                .satisfies(sql -> assertThat(sql).startsWithIgnoringCase("SELECT COUNT(*) FROM notifications")
                        .containsIgnoringCase("read_at IS NULL"));
        assertThat(queries).as("읽기 요청은 아무것도 쓰지 않는다 — %s", queries)
                .noneMatch(sql -> sql.toUpperCase(Locale.ROOT).matches("^(INSERT|UPDATE|DELETE|REPLACE)\\b.*"));
        assertThat(jdbc.sql("""
                SELECT COUNT(*) FROM information_schema.COLUMNS
                 WHERE TABLE_SCHEMA = DATABASE() AND (LOWER(COLUMN_NAME) LIKE '%unread%'
                       OR LOWER(COLUMN_NAME) LIKE '%notification%count%')
                """).query(Integer.class).single()).as("미읽음 카운터 컬럼 없음").isZero();
    }

    /** 결과 20행·100행 요청이 같은 수의 SQL(세션 저장소 문장 제외)을 실행한다 — 다르면 문장별 실행 횟수를 보여 준다. */
    private void assertConstant(String operation, RegisteredUser viewer, String fewPath, String manyPath)
            throws Exception {
        viewer.browser().get(fewPath).expectStatus(200);
        viewer.browser().get(manyPath).expectStatus(200);
        Measured<ApiResponse> few = SqlStatementCounter.measure(() -> viewer.browser().get(fewPath));
        Measured<ApiResponse> many = SqlStatementCounter.measure(() -> viewer.browser().get(manyPath));
        assertThat(few.result().expectStatus(200).<List<Object>>json("$.items")).as("전제: 20행").hasSize(FEW);
        assertThat(many.result().expectStatus(200).<List<Object>>json("$.items")).as("전제: 100행").hasSize(MANY);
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
