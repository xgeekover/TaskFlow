package com.taskflow.collaboration.infrastructure.config;

import com.taskflow.collaboration.application.CommentSettings;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** collaboration 의 설정값 → application 이 쓰는 값(D-080). 잘못된 값은 {@link CommentSettings} 가 거부해 기동이 멈춘다. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(CollaborationProperties.class)
public class CollaborationConfiguration {

    @Bean
    CommentSettings commentSettings(CollaborationProperties properties) {
        return properties.replyPreviewSize() == null ? CommentSettings.defaults()
                : new CommentSettings(properties.replyPreviewSize());
    }
}
