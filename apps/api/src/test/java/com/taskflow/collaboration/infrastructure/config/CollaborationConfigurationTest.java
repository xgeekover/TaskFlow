package com.taskflow.collaboration.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.collaboration.application.CommentSettings;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/**
 * {@code taskflow.collaboration.reply-preview-size}(D-080 — 댓글 목록의 대댓글 응답 상한)의 배선 — 실제 {@code application.yml} 의 값과
 * 잘못된 값의 기동 거부를 DB 없는 작은 컨텍스트로 본다(공용 통합 테스트 컨텍스트를 가르지 않는다 — E-7).
 */
class CollaborationConfigurationTest {

    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer()) // 실제 application.yml
                .withUserConfiguration(CollaborationConfiguration.class);
    }

    @Test
    void applicationYmlSetsAPreviewOfFiveReplies() {
        runner().run(context -> assertThat(context.getBean(CommentSettings.class).replyPreviewSize()).isEqualTo(5));
    }

    @Test
    void outOfRangeValuesStopTheStartup() {
        for (String invalid : List.of("0", "-1", "101")) {
            runner().withPropertyValues("taskflow.collaboration.reply-preview-size=" + invalid).run(context -> {
                assertThat(context).as(invalid).hasFailed();
                assertThat(context.getStartupFailure()).as(invalid).rootCause()
                        .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("reply-preview-size");
            });
        }
        for (String valid : List.of("1", "100")) {
            runner().withPropertyValues("taskflow.collaboration.reply-preview-size=" + valid).run(context ->
                    assertThat(context.getBean(CommentSettings.class).replyPreviewSize()).isEqualTo(Integer.parseInt(valid)));
        }
    }

    @Test
    void aMissingValueFallsBackToTheDecisionLogDefault() {
        new ApplicationContextRunner().withUserConfiguration(CollaborationConfiguration.class)
                .run(context -> assertThat(context.getBean(CommentSettings.class).replyPreviewSize())
                        .isEqualTo(CommentSettings.DEFAULT_REPLY_PREVIEW_SIZE));
    }
}
