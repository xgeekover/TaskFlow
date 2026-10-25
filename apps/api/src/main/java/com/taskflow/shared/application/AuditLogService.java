package com.taskflow.shared.application;

import com.taskflow.shared.application.port.AuditLogRepository;
import com.taskflow.shared.application.port.AuditLogRepository.AuditLogRecord;
import com.taskflow.shared.domain.IdGenerator;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 감사 로그 기록 (D-027·D-027a, ADR-011 §3.7). 두 가지 쓰기 방식이 있다:
 *
 * <ul>
 *   <li>{@link #record} — {@code MANDATORY}: 호출자 트랜잭션에 합류한다. 변경과 운명을 같이해야 할 때(역할 변경이 롤백되면 그
 *       기록도 없어야 한다). 트랜잭션 밖에서 부르면 즉시 실패한다.</li>
 *   <li>{@link #recordIndependently} — {@code REQUIRES_NEW}: 거부와 함께 남겨야 하는 기록(로그인 실패 등). 거부 예외의 롤백에
 *       휩쓸리지 않는다(D-012, Forge 교훈). 바깥 트랜잭션이 없는 경로(로그인 성공)도 이것을 쓴다. 호출자와 다른 빈이어야
 *       프록시를 거쳐 새 트랜잭션이 생긴다 — 그래서 이 서비스는 따로 있다.</li>
 * </ul>
 * 공통으로 채우는 것: ID(UUIDv7), 시각(주입된 {@link Clock}), 요청 출처의 IP·User-Agent, {@code details.traceId}.
 */
@Service
public class AuditLogService {

    private final AuditLogRepository repository;
    private final IdGenerator idGenerator;
    private final Clock clock;

    public AuditLogService(AuditLogRepository repository, IdGenerator idGenerator, Clock clock) {
        this.repository = repository;
        this.idGenerator = idGenerator;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void record(AuditEntry entry, RequestOrigin origin) {
        repository.insert(toRecord(entry, origin));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordIndependently(AuditEntry entry, RequestOrigin origin) {
        repository.insert(toRecord(entry, origin));
    }

    private AuditLogRecord toRecord(AuditEntry entry, RequestOrigin origin) {
        RequestOrigin source = origin == null ? RequestOrigin.none() : origin;
        Map<String, Object> details = new LinkedHashMap<>();
        if (source.traceId() != null) {
            details.put("traceId", source.traceId());
        }
        details.putAll(entry.details());
        return new AuditLogRecord(idGenerator.newId(), entry.eventType(), entry.actorId(), entry.workspaceId(),
                entry.projectId(), entry.targetType(), entry.targetId(), source.ipAddress(), source.userAgent(),
                details.isEmpty() ? null : details, clock.instant());
    }
}
