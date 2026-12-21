package com.taskflow.support;

import com.taskflow.support.api.SystemAdmins;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.stream.Stream;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * 통합 테스트 베이스 — 실제 MariaDB(Testcontainers 싱글턴, H2 금지) + 전체 Spring 컨텍스트 + MockMvc (D-030).
 * 같은 설정을 쓰는 테스트 클래스는 Spring 컨텍스트 캐시를 공유한다.
 *
 * <ul>
 *   <li>경계 가짜: {@link IntegrationTestBoundaries}(메일 발송을 기록만 한다).</li>
 *   <li>BCrypt 강도 4 — 테스트마다 사용자를 만들므로 강도 12(운영 기본 — D-012)면 해시가 실행 시간을 지배한다(테스트 전략 E-12·
 *       P-07). 기본값 12 는 {@code IdentitySettingsDefaultsTest} 가 따로 지킨다. D-047 키의 레이트 리밋 한도는 바꾸지 않는다(기본값 그대로
 *       — 테스트는 행위자마다 고유 IP·이메일로 키를 나눈다, DI-7).</li>
 *   <li>쓰기 한도 넷({@code *-create-user}·{@code attachment-upload-user} — D-093, P8-T02)만 {@link #TEST_WRITE_RATE_LIMIT} 로 올린다
 *       ({@link #writeRateLimits} — 이 한 곳): 한 사용자로 댓글·첨부·Task·프로젝트를 많이 만드는 기존 테스트(개수 상한·시드·공격 시나리오)는
 *       한도와 무관한 것을 검증한다. 쓰기 한도 자체는 {@code WriteRateLimitIntegrationTest} 가 실제 기본값({@code RateLimitRules.defaults()})과
 *       정할 수 있는 시계로 검증한다(자기 컨텍스트).</li>
 *   <li>첨부 저장소({@code taskflow.storage.dir}) — 실제 로컬 파일 시스템 어댑터에 <b>JVM 하나에 임시 디렉터리 하나</b>(테스트 전략 E-7).
 *       모든 통합 테스트가 같은 값이라 컨텍스트가 갈라지지 않고, 개발 기본 경로({@code ./data/attachments})에 쓰지 않는다. JVM 이 끝나면
 *       지운다(P6-T01).</li>
 * </ul>
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(IntegrationTestBoundaries.class)
public abstract class IntegrationTest {

    /** 통합 테스트 컨텍스트의 BCrypt 강도(운영 12). */
    public static final int TEST_BCRYPT_STRENGTH = 4;

    @DynamicPropertySource
    static void mariaDb(DynamicPropertyRegistry registry) {
        MariaDbTestContainer.registerDataSourceProperties(registry);
        registry.add("taskflow.security.bcrypt-strength", () -> TEST_BCRYPT_STRENGTH);
        registry.add("taskflow.storage.dir", () -> attachmentStorageRoot().toString());
    }

    /** 통합 테스트의 첨부 저장소 루트(JVM 에 하나 — 모든 컨텍스트가 같다). */
    public static Path attachmentStorageRoot() {
        return AttachmentStorage.ROOT;
    }

    /** 통합 테스트 컨텍스트의 쓰기 한도(운영 기본값은 D-093 — 20·10·60회/1분, 20회/1시간). 유한한 값이라 리미터는 요청 경로에 남는다. */
    public static final int TEST_WRITE_RATE_LIMIT = 100_000;

    @DynamicPropertySource
    static void writeRateLimits(DynamicPropertyRegistry registry) {
        for (String key : new String[] {"comment-create-user", "attachment-upload-user", "task-create-user",
                "project-create-user"}) {
            registry.add("taskflow.rate-limit." + key + ".limit", () -> TEST_WRITE_RATE_LIMIT);
        }
    }

    /** 처음 쓸 때 만들고 JVM 종료 때 지운다. */
    private static final class AttachmentStorage {

        static final Path ROOT = create();

        private static Path create() {
            try {
                Path root = Files.createTempDirectory("taskflow-test-attachments-");
                Runtime.getRuntime().addShutdownHook(new Thread(() -> deleteRecursively(root)));
                return root;
            } catch (IOException e) {
                throw new UncheckedIOException("통합 테스트 첨부 저장소를 만들지 못했다", e);
            }
        }

        private static void deleteRecursively(Path root) {
            try (Stream<Path> paths = Files.walk(root)) {
                paths.sorted(Comparator.reverseOrder()).forEach(path -> path.toFile().delete());
            } catch (IOException ignored) {
                // JVM 종료 중 — 임시 디렉터리라 남아도 OS 가 정리한다
            }
        }
    }

    /**
     * 스케줄 작업은 테스트에서 자동으로 돌리지 않는다(테스트 전략 E-14 — 실행 시점이 비결정적이다): 마감 알림 트리거를 끄고
     * ({@code notification.infrastructure.scheduling} 구성이 빠진다) 테스트가 {@code DueReminderService} 를 직접 부른다(P6-T03).
     */
    @DynamicPropertySource
    static void scheduledJobs(DynamicPropertyRegistry registry) {
        registry.add("taskflow.notification.due-reminder.enabled", () -> false);
    }

    /**
     * 시스템 관리자 목록(D-147) — 테스트 전용 주소 하나({@link SystemAdmins}). 이 한 곳에서 넣어 모든 통합 테스트가 같은 값이다(공용 컨텍스트를
     * 가르지 않는다). 다른 테스트의 사용자는 고유 주소라 관리자가 아니다.
     */
    @DynamicPropertySource
    static void systemAdmins(DynamicPropertyRegistry registry) {
        registry.add("taskflow.system-admin.emails", () -> SystemAdmins.CONFIGURED);
    }
}
