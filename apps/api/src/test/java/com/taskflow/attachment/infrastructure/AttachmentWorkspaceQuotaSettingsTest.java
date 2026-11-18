package com.taskflow.attachment.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskflow.attachment.application.AttachmentSettings;
import com.taskflow.attachment.infrastructure.config.AttachmentConfiguration;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/**
 * 워크스페이스 첨부 용량 설정(D-092, P8-T02 F3) — 기본 2 GiB(2,147,483,648바이트), {@code taskflow.attachment.workspace-quota} 로 바꾸며,
 * 1바이트보다 작으면 기동하지 않는다({@code AttachmentSettings} 와 같은 기동 검사).
 */
class AttachmentWorkspaceQuotaSettingsTest {

    @TempDir
    Path storage;

    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner()
                .withUserConfiguration(AttachmentConfiguration.class)
                .withPropertyValues("taskflow.storage.dir=" + storage);
    }

    @Test
    void theDefaultIsTwoGibibytes() {
        assertThat(AttachmentSettings.DEFAULT_WORKSPACE_QUOTA_BYTES).isEqualTo(2_147_483_648L);
        assertThat(AttachmentSettings.defaults().workspaceQuotaBytes()).isEqualTo(2_147_483_648L);
        runner().run(context -> assertThat(context.getBean(AttachmentSettings.class).workspaceQuotaBytes())
                .isEqualTo(2_147_483_648L));
        runner().withPropertyValues("taskflow.attachment.workspace-quota=2GB")
                .run(context -> assertThat(context.getBean(AttachmentSettings.class).workspaceQuotaBytes())
                        .as("application.yml 의 기본값 표기").isEqualTo(2_147_483_648L));
    }

    @Test
    void theQuotaIsConfigurable() {
        runner().withPropertyValues("taskflow.attachment.workspace-quota=1000B")
                .run(context -> assertThat(context.getBean(AttachmentSettings.class).workspaceQuotaBytes())
                        .isEqualTo(1_000L));
    }

    @Test
    void aQuotaBelowOneByteStopsTheStartUp() {
        runner().withPropertyValues("taskflow.attachment.workspace-quota=0B").run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).rootCause().hasMessageContaining("workspace-quota");
        });
        assertThatThrownBy(() -> new AttachmentSettings(AttachmentSettings.DEFAULT_MAX_FILE_SIZE_BYTES, List.of(), -1))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("workspace-quota");
    }
}
