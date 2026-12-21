package com.taskflow.identity.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.taskflow.identity.application.SystemAdminPolicy;
import com.taskflow.identity.application.SystemAdminPolicy.ConfigurationSummary;
import com.taskflow.identity.application.port.UserRepository;
import com.taskflow.identity.domain.SystemAdminEmails;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * 시스템 관리자 목록의 배선 (D-147) — DB 없는 작은 컨텍스트로 본다(공용 통합 테스트 컨텍스트를 가르지 않는다 — E-7).
 *
 * <ul>
 *   <li>AC7: 형식이 틀린 항목이 있으면 기동이 실패하고, 실패 메시지에는 위치만 있고 값은 없다.</li>
 *   <li>AC8: 기동 보고 한 줄은 설정된 수와 계정이 없는 수를 말하고 {@code @} 를 담지 않는다.</li>
 *   <li>AC9: {@code application.yml} 이 환경 변수를 명시적 자리 표시자로 잇고, {@code application-prod.yml} 은 그 변수를 요구하지 않는다.</li>
 * </ul>
 */
@ExtendWith(OutputCaptureExtension.class)
class SystemAdminConfigurationTest {

    private static final Path RESOURCES = Path.of("src/main/resources");

    /** 실제 {@code application.yml} + identity 설정(관리자 목록 빈은 여기서 만든다). */
    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withUserConfiguration(IdentityConfiguration.class);
    }

    @Test
    void aMalformedEntryStopsTheStartupNamingOnlyItsPosition() {
        runner().withPropertyValues("taskflow.system-admin.emails=ok@example.com, not-an-address-value ,x@example.com")
                .run(context -> {
                    assertThat(context).hasFailed();
                    Throwable failure = context.getStartupFailure();
                    assertThat(failure).rootCause().isInstanceOf(IllegalArgumentException.class)
                            .hasMessageContaining("entry 2");
                    for (Throwable t = failure; t != null; t = t.getCause()) {
                        assertThat(String.valueOf(t.getMessage())).as("실패 메시지에 값이 없다")
                                .doesNotContain("not-an-address-value").doesNotContain("ok@example.com");
                    }
                    assertThat(failure).hasStackTraceContaining("taskflow.system-admin.emails");
                });
    }

    @Test
    void theApplicationYmlDefaultIsNoSystemAdministrator() {
        runner().run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(SystemAdminEmails.class).isEmpty()).isTrue();
        });
    }

    @Test
    void theEnvironmentVariableReachesThePropertyThroughTheExplicitPlaceholder() {
        // 자리 표시자 ${TASKFLOW_SYSTEM_ADMIN_EMAILS:} 는 모든 속성 원천에서 풀린다 — 시스템 속성으로 같은 이름을 준다(환경 변수 대신).
        runner().withSystemProperties("TASKFLOW_SYSTEM_ADMIN_EMAILS= Admin@Example.com ,second@example.com")
                .run(context -> assertThat(context.getBean(SystemAdminEmails.class).addresses())
                        .containsExactlyInAnyOrder("admin@example.com", "second@example.com"));
    }

    @Test
    void applicationYmlWiresTheVariableAndTheProdProfileDoesNotRequireIt() throws IOException {
        String applicationYml = Files.readString(RESOURCES.resolve("application.yml"), StandardCharsets.UTF_8);
        String prodYml = Files.readString(RESOURCES.resolve("application-prod.yml"), StandardCharsets.UTF_8);

        assertThat(applicationYml).contains("${TASKFLOW_SYSTEM_ADMIN_EMAILS:}");
        assertThat(prodYml).doesNotContain("TASKFLOW_SYSTEM_ADMIN_EMAILS");
    }

    @Test
    void theStartupReportStatesBothCountsWithoutAnyAddress(CapturedOutput output) {
        UserRepository users = mock(UserRepository.class);
        when(users.existsByEmail(anyString())).thenAnswer(call -> call.getArgument(0).equals("first@example.com"));
        SystemAdminPolicy policy = new SystemAdminPolicy(users,
                SystemAdminEmails.parse("First@Example.com, unregistered-one@example.com, unregistered-two@example.com"));

        new SystemAdminStartupReport(policy).report();

        List<String> lines = Arrays.stream(output.getAll().split("\\R"))
                .filter(line -> line.contains("System administrators")).toList();
        assertThat(lines).singleElement().satisfies(line -> assertThat(line)
                .contains("3 configured entries", "2 without an account", "WARN")
                .doesNotContain("@"));
    }

    @Test
    void theReportLineHasNoAddressInEveryCase() {
        for (ConfigurationSummary summary : List.of(new ConfigurationSummary(0, 0), new ConfigurationSummary(2, 0),
                new ConfigurationSummary(2, 1))) {
            String line = SystemAdminStartupReport.line(summary);
            assertThat(line).as("%s", summary)
                    .contains(summary.configured() + " configured entries", summary.withoutAccount() + " without an account")
                    .doesNotContain("@");
        }
    }
}
