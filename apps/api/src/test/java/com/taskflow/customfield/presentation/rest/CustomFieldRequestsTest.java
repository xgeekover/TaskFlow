package com.taskflow.customfield.presentation.rest;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.customfield.domain.CustomFieldPolicies;
import org.junit.jupiter.api.Test;

/**
 * 요청 검증 상수 = 도메인 규칙 — presentation 은 도메인의 정책 클래스를 쓰지 않으므로(AR-05b — domain 은 enum·record 만) 같은 값을
 * 따로 두고, 여기서 어긋남을 막는다(계약 {@code fieldKey} 패턴·처음 옵션 {@code maxItems: 100} = 필드당 활성 옵션 상한).
 */
class CustomFieldRequestsTest {

    @Test
    void requestConstantsMatchTheDomainRules() {
        assertThat(CustomFieldRequests.FIELD_KEY_PATTERN).isEqualTo(CustomFieldPolicies.FIELD_KEY_PATTERN);
        assertThat(CustomFieldRequests.MAX_INITIAL_OPTIONS).isEqualTo(CustomFieldPolicies.MAX_ACTIVE_OPTIONS_PER_FIELD);
    }
}
