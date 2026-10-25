package com.taskflow.support;

import com.taskflow.workspace.application.event.WorkspaceCreated;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.context.event.EventListener;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 이벤트 동기성 탐침 (overview §4.6·§14 "테스트 리스너가 발행자와 같은 스레드·같은 트랜잭션에서 실행"): {@link WorkspaceCreated} 를
 * 받은 스레드 이름과 그때 트랜잭션이 활성이었는지 기록한다. 누가 {@code applicationEventMulticaster} 에 실행기를 걸어 리스너를
 * 조용히 비동기로 만들면 이 기록이 달라진다.
 */
public class EventProbe {

    /** 워크스페이스 ID → 관측. */
    public record Observation(String threadName, boolean transactionActive, String transactionName) {
    }

    private final Map<UUID, Observation> observations = new ConcurrentHashMap<>();

    @EventListener
    void onWorkspaceCreated(WorkspaceCreated event) {
        observations.put(event.workspaceId(), new Observation(Thread.currentThread().getName(),
                TransactionSynchronizationManager.isActualTransactionActive(),
                TransactionSynchronizationManager.getCurrentTransactionName()));
    }

    public Observation observed(UUID workspaceId) {
        return observations.get(workspaceId);
    }
}
