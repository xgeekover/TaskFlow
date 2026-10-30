package com.taskflow.workflow.application;

import com.taskflow.project.application.event.ProjectCreated;
import com.taskflow.shared.domain.IdGenerator;
import com.taskflow.workflow.application.port.WorkflowStatusRepository;
import com.taskflow.workflow.domain.DefaultStatuses;
import com.taskflow.workflow.domain.WorkflowStatus;
import java.time.Clock;
import java.time.Instant;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 프로젝트 생성 연쇄의 workflow 단계 (overview §4.3 T2·§4.4 T1, D-015, FR-141): {@link ProjectCreated} → 기본 상태 4종
 * ({@link DefaultStatuses} — 할 일/To Do(NOT_STARTED, 기본) · 진행 중/In Progress · 완료/Done · 취소/Cancelled)을 순서대로 만든다.
 * 일반 프로젝트 생성과 가입 연쇄의 기본 프로젝트 모두 이 경로를 탄다.
 *
 * <p>발행자 트랜잭션에 동기로 합류한다({@code MANDATORY} — AR-11). 실패하면 프로젝트 생성(가입이면 가입 전체)이 롤백된다 — 상태가
 * 없는 프로젝트(Task 를 만들 수 없다)가 생기지 않는다.
 */
@Component
public class DefaultStatusSeeder {

    private final WorkflowStatusRepository statuses;
    private final IdGenerator idGenerator;
    private final Clock clock;

    public DefaultStatusSeeder(WorkflowStatusRepository statuses, IdGenerator idGenerator, Clock clock) {
        this.statuses = statuses;
        this.idGenerator = idGenerator;
        this.clock = clock;
    }

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void onProjectCreated(ProjectCreated event) {
        Instant now = clock.instant();
        int position = 0;
        for (DefaultStatuses.Seed seed : DefaultStatuses.SEEDS) {
            statuses.insert(new WorkflowStatus(idGenerator.newId(), event.projectId(), seed.category(), seed.nameKo(),
                    seed.nameEn(), position++, null, seed.isDefault(), null, 0, now, now));
        }
    }
}
