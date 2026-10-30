package com.taskflow.shared.application;

import com.taskflow.shared.domain.AuditEventType;
import com.taskflow.shared.domain.AuditTargetType;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * 감사 로그 한 건의 내용(스키마 명세 §2.5). 시각·ID·요청 출처({@code ip_address}·{@code user_agent}·{@code details.traceId})는
 * {@link AuditLogService} 가 채운다.
 *
 * <p>{@code details} 에는 비밀번호·토큰·세션 ID·쿠키·재설정 링크·입력한 이메일 문자열·본문을 넣지 않는다(D-027, ADR-005 §3.9).
 * 값은 문자열·숫자·불리언만 쓴다.
 */
public record AuditEntry(AuditEventType eventType, UUID actorId, UUID workspaceId, UUID projectId,
        AuditTargetType targetType, UUID targetId, Map<String, Object> details) {

    public AuditEntry {
        Objects.requireNonNull(eventType, "eventType");
        if ((targetType == null) != (targetId == null)) {
            throw new IllegalArgumentException("targetType 과 targetId 는 함께 설정한다 (ck_audit_logs__target_pair)");
        }
        details = Collections.unmodifiableMap(new LinkedHashMap<>(details == null ? Map.of() : details));
    }

    /** 행위자만 있는 이벤트(행위자가 없으면 null — 예: 존재하지 않는 계정의 로그인 실패). */
    public static AuditEntry of(AuditEventType eventType, UUID actorId) {
        return new AuditEntry(eventType, actorId, null, null, null, null, Map.of());
    }

    public AuditEntry inWorkspace(UUID workspace) {
        return new AuditEntry(eventType, actorId, workspace, projectId, targetType, targetId, details);
    }

    /** 프로젝트 범위 이벤트(구성원·보관 — 스키마 명세 §2.5 "구성원·프로젝트 범위 이벤트는 {@code project_id} 도 채운다"). */
    public AuditEntry inProject(UUID project) {
        return new AuditEntry(eventType, actorId, workspaceId, project, targetType, targetId, details);
    }

    public AuditEntry target(AuditTargetType type, UUID id) {
        return new AuditEntry(eventType, actorId, workspaceId, projectId, type, id, details);
    }

    /** 이벤트별 추가 정보 하나. {@code traceId} 는 서비스가 넣는다. */
    public AuditEntry with(String key, Object value) {
        if ("traceId".equals(key)) {
            throw new IllegalArgumentException("traceId 는 요청 출처에서 채운다");
        }
        Map<String, Object> next = new LinkedHashMap<>(details);
        next.put(Objects.requireNonNull(key, "key"), Objects.requireNonNull(value, "value"));
        return new AuditEntry(eventType, actorId, workspaceId, projectId, targetType, targetId, next);
    }
}
