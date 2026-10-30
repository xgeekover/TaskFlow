package com.taskflow.task.infrastructure.config;

import com.taskflow.task.application.TaskSettings;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** task 의 설정값 → application 이 쓰는 값(D-026a). */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(TaskProperties.class)
public class TaskConfiguration {

    @Bean
    TaskSettings taskSettings(TaskProperties properties) {
        return properties.dueSoonDays() == null ? TaskSettings.defaults() : new TaskSettings(properties.dueSoonDays());
    }
}
