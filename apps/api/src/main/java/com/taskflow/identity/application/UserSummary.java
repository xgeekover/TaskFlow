package com.taskflow.identity.application;

import com.taskflow.identity.domain.Language;
import java.util.UUID;

/**
 * 다른 모듈이 보는 사용자 요약(identity 공개 API). 비밀번호 해시는 없다.
 *
 * @param email    정규화된 이메일 — 같은 워크스페이스 구성원에게만 보여 준다(계약 {@code WorkspaceMember.email})
 * @param timeZone IANA 지역 시간대 ID — 그 사용자 기준 "오늘"(지연·마감 임박, 계약 {@code TaskCounts}) 판정에 쓴다(D-007)
 */
public record UserSummary(UUID id, String email, String displayName, Language language, String timeZone) {
}
