package com.taskflow.collaboration.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.collaboration.application.CommentSettings;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/**
 * {@code taskflow.collaboration.reply-preview-bytes}(D-106 — 댓글 목록 한 응답의 대댓글 본문 바이트 상한)의 배선 — 실제
 * {@code application.yml} 의 값({@code 1MB} = 1,048,576), 범위 밖 값의 기동 거부(64 KiB ~ 16 MiB, 양 끝 포함 — {@code reply-preview-size}
 * 와 같은 방식), 값이 없을 때의 기본값을 DB 없는 작은 컨텍스트로 본다(공용 통합 테스트 컨텍스트를 가르지 않는다 — E-7).
 */
class ReplyPreviewBytesConfigurationTest {

    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer()) // 실제 application.yml
                .withUserConfiguration(CollaborationConfiguration.class);
    }

    @Test
    void applicationYmlBindsOneMebibyte() {
        runner().run(context -> {
            CommentSettings settings = context.getBean(CommentSettings.class);
            assertThat(settings.replyPreviewBytes()).as("yml 의 1MB").isEqualTo(1_048_576L);
            assertThat(settings.replyPreviewSize()).as("옆의 건수 설정은 그대로").isEqualTo(5);
        });
    }

    @Test
    void outOfRangeValuesStopTheStartup() {
        for (String invalid : List.of("65535B", "63KB", "0", "-1KB", "16777217B", "17MB", "1GB")) {
            runner().withPropertyValues("taskflow.collaboration.reply-preview-bytes=" + invalid).run(context -> {
                assertThat(context).as(invalid).hasFailed();
                assertThat(context.getStartupFailure()).as(invalid).rootCause()
                        .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("reply-preview-bytes");
            });
        }
        Map<String, Long> valid = Map.of("64KB", 65_536L, "65536", 65_536L, "2MB", 2_097_152L, "16MB", 16_777_216L,
                "16777216B", 16_777_216L);
        valid.forEach((value, bytes) -> runner().withPropertyValues("taskflow.collaboration.reply-preview-bytes=" + value)
                .run(context -> assertThat(context.getBean(CommentSettings.class).replyPreviewBytes()).as(value)
                        .isEqualTo(bytes)));
    }

    @Test
    void aMissingValueFallsBackToTheDecisionLogDefault() {
        new ApplicationContextRunner().withUserConfiguration(CollaborationConfiguration.class).run(context -> {
            assertThat(context.getBean(CommentSettings.class).replyPreviewBytes())
                    .isEqualTo(CommentSettings.DEFAULT_REPLY_PREVIEW_BYTES).isEqualTo(1_048_576L);
            assertThat(context.getBean(CommentSettings.class).replyPreviewSize())
                    .isEqualTo(CommentSettings.DEFAULT_REPLY_PREVIEW_SIZE);
        });
        new ApplicationContextRunner().withUserConfiguration(CollaborationConfiguration.class)
                .withPropertyValues("taskflow.collaboration.reply-preview-size=7")
                .run(context -> assertThat(context.getBean(CommentSettings.class))
                        .isEqualTo(new CommentSettings(7, CommentSettings.DEFAULT_REPLY_PREVIEW_BYTES)));
    }
}
