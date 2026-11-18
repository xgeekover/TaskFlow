package com.taskflow.identity.infrastructure.config;

import com.taskflow.identity.application.PasswordResetService;
import com.taskflow.identity.application.RateLimitKey;
import com.taskflow.identity.application.RateLimitRules;
import java.util.EnumMap;
import java.util.Map;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.DelegatingPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

/** identity 의 설정값 → application 이 쓰는 값·빈 (D-012·D-031·D-047·D-093). */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(IdentityProperties.class)
public class IdentityConfiguration {

    /**
     * {@code DelegatingPasswordEncoder} — 기본 {@code {bcrypt}}, 강도는 설정값(기본 12 — D-012). 저장 값은 {@code {bcrypt}$2a$…}
     * 처럼 알고리즘 접두어를 가져 나중에 강도·알고리즘을 바꿔도 기존 해시를 그대로 검증한다(ADR-005 §7). 다른 알고리즘
     * (특히 {@code noop})은 등록하지 않는다. {@code PasswordEncoderFactories} 기본값(강도 10)을 쓰지 않는 이유다.
     */
    @Bean
    PasswordEncoder passwordEncoder(IdentityProperties properties) {
        return new DelegatingPasswordEncoder("bcrypt",
                Map.of("bcrypt", new BCryptPasswordEncoder(properties.bcryptStrength())));
    }

    @Bean
    RateLimitRules rateLimitRules(IdentityProperties properties) {
        RateLimitRules defaults = RateLimitRules.defaults();
        IdentityProperties.RateLimit configured = properties.rateLimit();
        if (configured == null) {
            return defaults;
        }
        Map<RateLimitKey, RateLimitRules.Rule> rules = new EnumMap<>(RateLimitKey.class);
        rules.put(RateLimitKey.LOGIN_IP, merge(configured.loginIp(), defaults.rule(RateLimitKey.LOGIN_IP)));
        rules.put(RateLimitKey.LOGIN_ACCOUNT, merge(configured.loginAccount(), defaults.rule(RateLimitKey.LOGIN_ACCOUNT)));
        rules.put(RateLimitKey.REGISTER_IP, merge(configured.registerIp(), defaults.rule(RateLimitKey.REGISTER_IP)));
        rules.put(RateLimitKey.RESET_IP, merge(configured.resetIp(), defaults.rule(RateLimitKey.RESET_IP)));
        rules.put(RateLimitKey.RESET_ACCOUNT, merge(configured.resetAccount(), defaults.rule(RateLimitKey.RESET_ACCOUNT)));
        rules.put(RateLimitKey.PASSWORD_CHANGE_ACCOUNT,
                merge(configured.passwordChangeAccount(), defaults.rule(RateLimitKey.PASSWORD_CHANGE_ACCOUNT)));
        rules.put(RateLimitKey.MEMBER_ADD_ACTOR,
                merge(configured.memberAddActor(), defaults.rule(RateLimitKey.MEMBER_ADD_ACTOR)));
        rules.put(RateLimitKey.COMMENT_CREATE_USER,
                merge(configured.commentCreateUser(), defaults.rule(RateLimitKey.COMMENT_CREATE_USER)));
        rules.put(RateLimitKey.ATTACHMENT_UPLOAD_USER,
                merge(configured.attachmentUploadUser(), defaults.rule(RateLimitKey.ATTACHMENT_UPLOAD_USER)));
        rules.put(RateLimitKey.TASK_CREATE_USER,
                merge(configured.taskCreateUser(), defaults.rule(RateLimitKey.TASK_CREATE_USER)));
        rules.put(RateLimitKey.PROJECT_CREATE_USER,
                merge(configured.projectCreateUser(), defaults.rule(RateLimitKey.PROJECT_CREATE_USER)));
        int maxTrackedKeys = configured.maxTrackedKeys() != null ? configured.maxTrackedKeys()
                : RateLimitRules.DEFAULT_MAX_TRACKED_KEYS;
        return new RateLimitRules(rules, maxTrackedKeys);
    }

    @Bean
    PasswordResetService.Settings passwordResetSettings(IdentityProperties properties) {
        return new PasswordResetService.Settings(properties.resetTokenValidity());
    }

    private static RateLimitRules.Rule merge(IdentityProperties.Rule configured, RateLimitRules.Rule fallback) {
        if (configured == null) {
            return fallback;
        }
        return new RateLimitRules.Rule(configured.limit() != null ? configured.limit() : fallback.limit(),
                configured.window() != null ? configured.window() : fallback.window());
    }
}
