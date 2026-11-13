package com.taskflow.attachment.infrastructure.scheduling;

import com.taskflow.attachment.application.OrphanFileCleanupService;
import com.taskflow.shared.domain.IdGenerator;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 고아 첨부 파일 정리의 스케줄 구성 (P8-T22, D-074 방식 — AR-16a·b). {@code taskflow.attachment.orphan-cleanup.enabled} 가 {@code true}
 * 일 때만 이 구성 전체가 등록된다 — 트리거 빈도, <b>자기 {@code @EnableScheduling}</b> 도(마감 알림의 것은 그 작업을 끄면 함께 빠지므로
 * 기대지 않는다). <b>기본은 꺼짐</b>(환경 변수 {@code TASKFLOW_ATTACHMENT_ORPHANCLEANUP_ENABLED=true} 로 켠다) — 통합 테스트·E2E
 * ({@code start-api.ts})·compose 풀스택은 꺼진 채 뜬다. 켜도 기본은 드라이런이다({@code dry-run: true}).
 *
 * <p>단일 인스턴스 가정이다 — 같은 저장소를 두 인스턴스가 정리하면 서로 경쟁한다(지원하지 않는다, Phase 8 은 API 하나). cron 작업은 끝난
 * 뒤에 다음 실행을 잡으므로 자기 자신과 겹치지 않는다. 스케줄러 스레드는 Boot 기본(1개 — 마감 알림과 나눠 쓴다).
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnBooleanProperty(name = OrphanCleanupScheduling.ENABLED_PROPERTY)
public class OrphanCleanupScheduling {

    /** 켜고 끄는 설정(기본 false — 없으면 꺼짐). 환경 변수로는 {@code TASKFLOW_ATTACHMENT_ORPHANCLEANUP_ENABLED}. */
    public static final String ENABLED_PROPERTY = "taskflow.attachment.orphan-cleanup.enabled";

    @Bean
    OrphanCleanupTrigger orphanCleanupTrigger(OrphanFileCleanupService cleanup, IdGenerator idGenerator) {
        return new OrphanCleanupTrigger(cleanup, idGenerator);
    }
}
