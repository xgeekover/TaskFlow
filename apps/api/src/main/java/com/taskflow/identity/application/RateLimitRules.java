package com.taskflow.identity.application;

import java.time.Duration;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;

/**
 * 키별 고정 창 한도 — 설정값(D-031·D-047). 기본값은 {@link #defaults()} = D-047 표. 설정 바인딩은 infrastructure 가 한다
 * ({@code taskflow.rate-limit.*} — E2E 처럼 한도를 올려야 하는 실행은 환경 변수로 바꾼다).
 *
 * @param maxTrackedKeys 메모리에 둘 카운터 키 수의 상한(무작위 이메일·IP 로 키를 무한히 만드는 공격 대비 — ADR-005 §3.6)
 */
public record RateLimitRules(Map<RateLimitKey, Rule> rules, int maxTrackedKeys) {

    /** 창 하나에서 허용하는 요청 수와 창의 길이. */
    public record Rule(int limit, Duration window) {

        public Rule {
            Objects.requireNonNull(window, "window");
            if (limit < 1 || window.isNegative() || window.isZero()) {
                throw new IllegalArgumentException("한도는 1 이상, 창은 양수여야 한다: " + limit + " / " + window);
            }
        }
    }

    public RateLimitRules {
        Map<RateLimitKey, Rule> copy = new EnumMap<>(RateLimitKey.class);
        copy.putAll(Objects.requireNonNull(rules, "rules"));
        for (RateLimitKey key : RateLimitKey.values()) {
            if (!copy.containsKey(key)) {
                throw new IllegalArgumentException("레이트 리밋 규칙이 없다: " + key.code());
            }
        }
        if (maxTrackedKeys < 1) {
            throw new IllegalArgumentException("maxTrackedKeys 는 1 이상: " + maxTrackedKeys);
        }
        rules = Collections.unmodifiableMap(copy);
    }

    public Rule rule(RateLimitKey key) {
        return rules.get(key);
    }

    /** D-047 표의 기본 한도 + 쓰기 한도 넷(D-093 — 계약 README §1.3). */
    public static RateLimitRules defaults() {
        Map<RateLimitKey, Rule> rules = new EnumMap<>(RateLimitKey.class);
        rules.put(RateLimitKey.LOGIN_IP, new Rule(20, Duration.ofMinutes(10)));
        rules.put(RateLimitKey.LOGIN_ACCOUNT, new Rule(5, Duration.ofMinutes(15)));
        rules.put(RateLimitKey.REGISTER_IP, new Rule(10, Duration.ofHours(1)));
        rules.put(RateLimitKey.RESET_IP, new Rule(10, Duration.ofHours(1)));
        rules.put(RateLimitKey.RESET_ACCOUNT, new Rule(3, Duration.ofHours(1)));
        rules.put(RateLimitKey.PASSWORD_CHANGE_ACCOUNT, new Rule(5, Duration.ofMinutes(15)));
        rules.put(RateLimitKey.MEMBER_ADD_ACTOR, new Rule(30, Duration.ofMinutes(10)));
        rules.put(RateLimitKey.COMMENT_CREATE_USER, new Rule(20, Duration.ofMinutes(1)));
        rules.put(RateLimitKey.ATTACHMENT_UPLOAD_USER, new Rule(10, Duration.ofMinutes(1)));
        rules.put(RateLimitKey.TASK_CREATE_USER, new Rule(60, Duration.ofMinutes(1)));
        rules.put(RateLimitKey.PROJECT_CREATE_USER, new Rule(20, Duration.ofHours(1)));
        return new RateLimitRules(rules, DEFAULT_MAX_TRACKED_KEYS);
    }

    public static final int DEFAULT_MAX_TRACKED_KEYS = 100_000;
}
