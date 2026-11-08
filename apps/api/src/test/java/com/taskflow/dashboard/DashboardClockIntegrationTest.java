package com.taskflow.dashboard;

import com.taskflow.project.application.ProjectAccessService;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.IntegrationTestBoundaries;
import com.taskflow.workflow.application.WorkflowQueryService;
import com.taskflow.workflow.application.WorkflowViews;
import com.taskflow.workflow.application.WorkflowViews.WorkflowStatusView;
import com.taskflow.workflow.application.port.WorkflowStatusRepository;
import com.taskflow.workflow.application.spi.StatusUsageLookup;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;

/**
 * 대시보드의 "오늘"을 테스트가 정하는 통합 테스트 베이스 — 주입 {@link Clock}(D-007)을 정할 수 있는 시계로 바꾸고({@code @Primary}),
 * 임박 창 {@code taskflow.task.due-soon-days} 를 기본(3)과 다른 {@value #DUE_SOON_DAYS} 로 둔다(ADR-012 §8 #4 — 설정을 바꾸면 대시보드와
 * 마감 알림이 함께 따른다).
 *
 * <p>⚠ E-7 "컨텍스트 하나" 원칙의 예외 — 공유 컨텍스트를 <b>하나만</b> 더 쓴다: 설정 속성은 기동 시 바인딩되고 공용 시계는 시스템 시계라 같은
 * 컨텍스트로는 볼 수 없다. 이 베이스를 상속하는 클래스({@link DashboardAggregationIntegrationTest}·{@link DashboardDueSoonWindowIntegrationTest}·
 * {@link DashboardSnapshotIntegrationTest})는 구성이 같아 컨텍스트 하나를 함께 쓴다(보고서에 기록). 같은 컨텍스트에 workflow 조회를
 * 감싼 {@link InterleavingWorkflowQueryService} 도 둔다(끼어들 일을 정하지 않으면 원래와 같다).
 *
 * <p>시계는 <b>대시보드를 읽는 동안만</b> 정한다({@link #at}) — 시드(사용자·Task 생성)는 실제 시계로 만들어 행의 {@code created_at}·UUIDv7 ID 가
 * 미래로 밀리지 않게 한다(같은 DB 를 쓰는 다른 테스트에 영향이 없게). 끝나면 실제 시계로 되돌린다.
 */
@SpringBootTest(properties = "taskflow.task.due-soon-days=" + DashboardClockIntegrationTest.DUE_SOON_DAYS)
@AutoConfigureMockMvc
@Import({IntegrationTestBoundaries.class, DashboardClockIntegrationTest.SettableClockConfiguration.class})
abstract class DashboardClockIntegrationTest extends IntegrationTest {

    /** 이 컨텍스트의 임박 창(일) — 기본 3 과 다르게. */
    static final int DUE_SOON_DAYS = 5;

    @Autowired
    SettableClock settableClock;

    @Autowired
    InterleavingWorkflowQueryService interleavingWorkflow;

    @AfterEach
    void useTheRealClockAgain() {
        settableClock.reset();
        interleavingWorkflow.afterNextList(null);
    }

    /** {@code instant} 를 "지금"으로 두고 {@code action} 을 돈다 — 끝나면(실패해도) 실제 시계로 되돌린다. */
    <T> T at(Instant instant, java.util.function.Supplier<T> action) {
        settableClock.set(instant);
        try {
            return action.get();
        } finally {
            settableClock.reset();
        }
    }

    /**
     * 이 컨텍스트의 경계 가짜 — 주입 시계({@link SettableClock})와, 활성 상태 목록을 읽은 직후에 끼어들 수 있는 workflow 조회
     * ({@link InterleavingWorkflowQueryService} — 끼어들 일을 정하지 않으면 원래와 같다).
     */
    @TestConfiguration(proxyBeanMethods = false)
    static class SettableClockConfiguration {

        @Bean
        @Primary
        SettableClock dashboardSettableClock() {
            return new SettableClock(new AtomicReference<>(), ZoneOffset.UTC);
        }

        @Bean
        @Primary
        InterleavingWorkflowQueryService interleavingWorkflowQueryService(WorkflowStatusRepository statuses,
                ProjectAccessService projectAccess, ObjectProvider<StatusUsageLookup> usage) {
            return new InterleavingWorkflowQueryService(statuses, projectAccess, usage);
        }
    }

    /**
     * 상태 목록을 읽은 <b>직후</b> 정해 둔 일을 한 번 돈다 — 프로젝트 대시보드가 "상태 목록"과 "집계"를 한 스냅샷에서 읽는지(D-081 —
     * {@code REPEATABLE_READ}) 결정적으로 보려고 그 사이에 다른 트랜잭션의 커밋을 끼워 넣는다. 정한 일이 없으면 원래 서비스 그대로다.
     */
    static class InterleavingWorkflowQueryService extends WorkflowQueryService {

        private final AtomicReference<Runnable> afterNextList = new AtomicReference<>();

        InterleavingWorkflowQueryService(WorkflowStatusRepository statuses, ProjectAccessService projectAccess,
                ObjectProvider<StatusUsageLookup> usage) {
            super(statuses, projectAccess, usage);
        }

        /**
         * 다음 상태 목록 읽기({@link #list} 또는 프로젝트 대시보드가 쓰는 {@link #activeStatuses} — D-090)가 상태를 읽은 뒤 {@code action} 을
         * 한 번 돈다.
         */
        void afterNextList(Runnable action) {
            afterNextList.set(action);
        }

        @Override
        public List<WorkflowStatusView> list(UUID actorId, UUID projectId, boolean includeArchived) {
            List<WorkflowStatusView> statuses = super.list(actorId, projectId, includeArchived);
            runInterleaving();
            return statuses;
        }

        @Override
        public List<WorkflowViews.StatusRef> activeStatuses(UUID actorId, UUID projectId) {
            List<WorkflowViews.StatusRef> statuses = super.activeStatuses(actorId, projectId);
            runInterleaving();
            return statuses;
        }

        private void runInterleaving() {
            Runnable action = afterNextList.getAndSet(null);
            if (action != null) {
                action.run();
            }
        }
    }

    /**
     * 테스트가 "지금"을 정할 수 있는 UTC 시계 — 정하지 않았으면 실제 시계(운영과 같이 마이크로초로 끊는다 — DATETIME(6) 왕복).
     * {@link #withZone} 은 같은 "지금"을 공유한다(요청자 시간대의 오늘 — {@code LocalDate.now(clock.withZone(zone))}).
     */
    static final class SettableClock extends Clock {

        private final AtomicReference<Instant> fixed;
        private final ZoneId zone;

        SettableClock(AtomicReference<Instant> fixed, ZoneId zone) {
            this.fixed = fixed;
            this.zone = zone;
        }

        void set(Instant instant) {
            fixed.set(instant.truncatedTo(ChronoUnit.MICROS));
        }

        void reset() {
            fixed.set(null);
        }

        @Override
        public ZoneId getZone() {
            return zone;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return zone.equals(this.zone) ? this : new SettableClock(fixed, zone);
        }

        @Override
        public Instant instant() {
            Instant now = fixed.get();
            return now != null ? now : Clock.systemUTC().instant().truncatedTo(ChronoUnit.MICROS);
        }

        @Override
        public long millis() {
            return instant().toEpochMilli();
        }
    }
}
