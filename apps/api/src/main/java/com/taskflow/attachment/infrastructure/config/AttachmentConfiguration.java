package com.taskflow.attachment.infrastructure.config;

import com.taskflow.attachment.application.AttachmentSettings;
import com.taskflow.attachment.infrastructure.storage.LocalFileStorage;
import com.taskflow.shared.domain.AttachmentCeilings;
import jakarta.servlet.MultipartConfigElement;
import java.nio.file.Path;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * attachment 의 설정값 → application 이 쓰는 값(D-025·D-036), 로컬 파일 시스템 저장소.
 *
 * <p>기동할 때 서블릿 multipart 상한({@code spring.servlet.multipart.*} — 컨테이너가 본문을 해석하며 413 으로 막는 값)이 첨부 상한과 맞는지
 * 확인한다: 파일 상한은 첨부 상한 이상(작으면 상한보다 작은 파일이 컨테이너에서 이유 없이 413), 요청 상한은 첨부 상한보다 <b>커야</b>
 * 한다(봉투 오버헤드 — 같으면 정확히 상한 크기인 파일이 413, D-025). 어긋나면 기동하지 않는다(설정 실수가 경계 파일에서만 드러나지 않게).
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({AttachmentProperties.class, StorageProperties.class})
public class AttachmentConfiguration {

    @Bean
    AttachmentSettings attachmentSettings(AttachmentProperties properties,
            ObjectProvider<MultipartConfigElement> multipart) {
        long maxFileSize = properties.maxFileSize() == null ? AttachmentSettings.DEFAULT_MAX_FILE_SIZE_BYTES
                : properties.maxFileSize().toBytes();
        MultipartConfigElement container = multipart.getIfAvailable();
        if (container != null) {
            if (container.getMaxFileSize() >= 0 && container.getMaxFileSize() < maxFileSize) {
                throw new IllegalStateException("spring.servlet.multipart.max-file-size(" + container.getMaxFileSize()
                        + ") 는 taskflow.attachment.max-file-size(" + maxFileSize + ") 이상이어야 한다 (D-025)");
            }
            if (container.getMaxRequestSize() >= 0 && container.getMaxRequestSize() <= maxFileSize) {
                throw new IllegalStateException("spring.servlet.multipart.max-request-size("
                        + container.getMaxRequestSize() + ") 는 taskflow.attachment.max-file-size(" + maxFileSize
                        + ") 보다 커야 한다 — multipart 봉투 오버헤드 (D-025)");
            }
        }
        long workspaceQuota = properties.workspaceQuota() == null ? AttachmentSettings.DEFAULT_WORKSPACE_QUOTA_BYTES
                : properties.workspaceQuota().toBytes();
        return new AttachmentSettings(maxFileSize, properties.deniedExtensions(), workspaceQuota);
    }

    /**
     * 첨부 바이트 한도의 서버 값(D-148) — 같은 설정 한 곳({@link AttachmentSettings})에서 만든다(두 번 바인딩하지 않는다). workspace·project 는
     * 설정 저장 판정에, attachment 는 업로드 판정에 쓴다.
     */
    @Bean
    AttachmentCeilings attachmentCeilings(AttachmentSettings settings) {
        return new AttachmentCeilings(settings.maxFileSizeBytes(), settings.workspaceQuotaBytes());
    }

    @Bean
    LocalFileStorage localFileStorage(StorageProperties properties) {
        if (properties.dir() == null || properties.dir().isBlank()) {
            throw new IllegalStateException("taskflow.storage.dir(TASKFLOW_STORAGE_DIR) 가 필요하다 (D-036)");
        }
        return new LocalFileStorage(Path.of(properties.dir()));
    }
}
