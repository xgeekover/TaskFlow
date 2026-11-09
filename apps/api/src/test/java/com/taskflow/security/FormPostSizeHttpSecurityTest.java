package com.taskflow.security;

import static com.taskflow.support.api.ProjectWorld.createProject;
import static com.taskflow.support.api.ProjectWorld.createWorkspace;
import static org.assertj.core.api.Assertions.assertThat;

import com.sun.management.ThreadMXBean;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.CommentApi;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.support.web.TestSupportController;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;
import org.apache.catalina.connector.Connector;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.tomcat.TomcatWebServer;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/**
 * P8-T21 ⑥ (P8-FIX-B3 리뷰 R6) — {@code server.tomcat.max-http-form-post-size} 8KB. 계약의 요청 본문은 JSON 과 multipart(파일 파트 하나)뿐이라
 * 폼 파라미터({@code application/x-www-form-urlencoded} 본문·multipart 의 파일 아닌 파트)를 받는 오퍼레이션이 없다. 그래도 컨테이너는 앱이
 * 파라미터를 처음 읽을 때(경로 변수 바인더의 {@code @InitBinder} — {@code QueryBooleanBindingAdvice}) POST 폼 본문을 상한까지 요청 스레드에서
 * 끝까지 읽어 해석한다 — Tomcat 기본 2MB 면 로그인한 사용자의 1.5 MiB 폼 POST 하나가 본문 바이트 배열 + 파라미터 문자열을 만든 뒤 415 였다.
 * 이제 상한을 넘으면 Tomcat 이 본문을 읽지 않고 버리고({@code max-swallow-size} 2MB 안 — 연결 유지) 그 파라미터 해석 실패가 고치기 전 2MB 초과와
 * 같은 400 {@code MALFORMED_REQUEST}(D-086 — 전역 예외 처리기)다. 실제 HTTP(실제 Tomcat 커넥터)로만 증명된다.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ActiveProfiles(TestSupportController.PROFILE)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class FormPostSizeHttpSecurityTest extends IntegrationTest {

    /** 폼 파라미터 상한(8KB — 근거는 {@code application.yml}). 고치기 전 기준에서도 컴파일되게 이 테스트가 따로 적는다. */
    static final int MAX_FORM_POST_BYTES = 8 * 1024;
    /** 상한을 넘는 폼 본문 하나가 작은 폼 본문보다 요청 스레드에 더 할당해도 되는 양 — 읽지 않으면 본문 크기와 무관하다. */
    static final long ALLOCATION_ALLOWANCE = 256L * 1024;
    private static final String FORM = "application/x-www-form-urlencoded";

    @LocalServerPort
    int port;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    WebServerApplicationContext webServerContext;

    private RegisteredUser member;
    private String task;

    @BeforeAll
    void createWorld() {
        member = new TestApi(mockMvc).register("p8t21-form");
        String workspace = createWorkspace(member, "p8t21f W");
        String project = createProject(member, workspace, "p8t21f P");
        task = TaskApi.createTask(member, project, "p8t21f 대상");
    }

    /** 배선 — 실제 커넥터의 폼 상한. */
    @Test
    void theConnectorCarriesTheFormPostLimit() {
        Connector connector = ((TomcatWebServer) webServerContext.getWebServer()).getTomcat().getConnector();
        assertThat(connector.getMaxPostSize()).isEqualTo(MAX_FORM_POST_BYTES);
    }

    /**
     * 로그인 + CSRF 헤더의 댓글 작성(경로 변수가 있는 JSON 오퍼레이션)에 폼 본문: 작은 본문·상한과 같은 본문은 읽혀 평소 판정(415 — JSON 만
     * 받는다), 상한 + 1 과 1.5 MiB(옛 기본 2MB 안)는 400 {@code MALFORMED_REQUEST} problem 이고, 1.5 MiB 의 요청 스레드 할당이 작은 본문 대비
     * {@link #ALLOCATION_ALLOWANCE} 안이다(본문을 읽지 않는다 — 옛 기본값이면 본문 크기 넘게 할당한다).
     */
    @Test
    void formBodiesOverTheLimitAreRejectedWithoutBeingRead() {
        RealHttpBrowser browser = RealHttpBrowser.sameSessionAs(port, member.browser());
        send(browser, form(64)); // 데우기 — 첫 요청의 일회성 할당(클래스 적재 등)을 기준에서 뺀다
        Measured small = measure(() -> send(browser, form(64)));
        Measured atLimit = measure(() -> send(browser, form(MAX_FORM_POST_BYTES)));
        Measured overByOne = measure(() -> send(browser, form(MAX_FORM_POST_BYTES + 1)));
        Measured large = measure(() -> send(browser, form(3 * 512 * 1024)));
        System.out.printf("P8-T21 ⑥ 요청 스레드 할당 — 작은 본문 %,d B, 상한 %,d B, 상한 + 1 %,d B, 1.5 MiB %,d B%n", small.allocated(),
                atLimit.allocated(), overByOne.allocated(), large.allocated());
        SoftAssertions softly = new SoftAssertions();
        softly.assertThat(small.response().status()).as("작은 폼 본문 — %s", small.response().abbreviated()).isEqualTo(415);
        softly.assertThat(atLimit.response().status()).as("상한과 같음 — %s", atLimit.response().abbreviated()).isEqualTo(415);
        for (Map.Entry<String, Measured> over : Map.of("상한 + 1", overByOne, "1.5 MiB", large).entrySet()) {
            RealHttpBrowser.Response response = over.getValue().response();
            softly.assertThat(response.status()).as("%s — %s", over.getKey(), response.abbreviated()).isEqualTo(400);
            softly.assertThat(response.isProblem()).as("%s — problem+json", over.getKey()).isTrue();
            softly.assertThat(response.code()).as(over.getKey()).isEqualTo("MALFORMED_REQUEST");
        }
        softly.assertThat(large.allocated() - small.allocated()).as("1.5 MiB 폼 본문의 요청 스레드 추가 할당(B)")
                .isLessThanOrEqualTo(ALLOCATION_ALLOWANCE);
        softly.assertAll();
    }

    private RealHttpBrowser.Response send(RealHttpBrowser browser, byte[] body) {
        return browser.send("POST", CommentApi.commentsPath(task), Map.of("Content-Type", FORM), body, true);
    }

    /** 정확히 {@code bytes} 바이트의 폼 본문 {@code body=aaa…}. */
    private static byte[] form(int bytes) {
        return ("body=" + "a".repeat(bytes - 5)).getBytes(StandardCharsets.US_ASCII);
    }

    private record Measured(RealHttpBrowser.Response response, long allocated) {
    }

    /** 요청을 보내고 Tomcat 요청 스레드({@code -exec-})들의 할당이 멈출 때까지 기다려 그 차이를 잰다(JsonBodyReadLimitsHttpSecurityTest 와 같은 방식). */
    private static Measured measure(Supplier<RealHttpBrowser.Response> request) {
        Map<Long, Long> before = requestThreadAllocations();
        RealHttpBrowser.Response response = request.get();
        long allocated = -1;
        for (int i = 0; i < 100; i++) {
            long now = 0;
            for (Map.Entry<Long, Long> entry : requestThreadAllocations().entrySet()) {
                now += entry.getValue() - before.getOrDefault(entry.getKey(), 0L);
            }
            if (now == allocated) {
                break;
            }
            allocated = now;
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
        return new Measured(response, allocated);
    }

    private static Map<Long, Long> requestThreadAllocations() {
        ThreadMXBean threads = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        Map<Long, Long> allocations = new HashMap<>();
        for (Thread thread : Thread.getAllStackTraces().keySet()) {
            if (thread.getName().contains("-exec-")) {
                long bytes = threads.getThreadAllocatedBytes(thread.threadId());
                if (bytes >= 0) {
                    allocations.put(thread.threadId(), bytes);
                }
            }
        }
        return allocations;
    }
}
