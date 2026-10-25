package com.taskflow.identity.application;

import com.taskflow.shared.application.AuditEntry;
import com.taskflow.shared.application.AuditLogService;
import com.taskflow.shared.application.RequestOrigin;
import com.taskflow.shared.domain.AuditEventType;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 로그아웃 감사 기록 (D-027a). 로그아웃은 인증이 필요 없는 공개·멱등 오퍼레이션이고(D-048 A-03), <b>로그인 상태였을 때만</b>
 * {@code LOGOUT} 을 남긴다(스키마 명세 §2.5 — 세션 없는 204 는 기록하지 않음). 세션 무효화 자체는 presentation(서블릿 세션)의 일이다.
 */
@Service
public class LogoutService {

    private final AuditLogService audit;

    public LogoutService(AuditLogService audit) {
        this.audit = audit;
    }

    @Transactional
    public void recordLogout(UUID userId, RequestOrigin origin) {
        audit.record(AuditEntry.of(AuditEventType.LOGOUT, userId), origin);
    }
}
