package com.taskflow.support;

import com.taskflow.project.application.event.ProjectCreated;
import com.taskflow.project.application.event.ProjectMemberRemoving;
import com.taskflow.project.application.event.ProjectMemberRoleChanged;
import com.taskflow.workspace.application.event.WorkspaceCreated;
import com.taskflow.workspace.application.event.WorkspaceMemberRemoving;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 이벤트 동기성·발행 시점 탐침 (overview §4.6·§14 "테스트 리스너가 발행자와 같은 스레드·같은 트랜잭션에서 실행"). 이벤트를 받은 스레드
 * 이름과 그때 트랜잭션이 활성이었는지 기록한다. 누가 {@code applicationEventMulticaster} 에 실행기를 걸어 리스너를 조용히 비동기로
 * 만들면 이 기록이 달라진다.
 *
 * <p>제거형 이벤트({@code …Removing})는 발행 시점에 대상 멤버십이 <b>아직 있는지</b>도 기록한다(E4 — 제거형 사실은 쓰기 전에 발행:
 * 구독자가 복합 FK 로 묶인 행을 먼저 정리할 수 있어야 한다). 같은 트랜잭션·같은 연결로 읽으므로 미커밋 상태가 보인다. 관찰만 하고
 * 동작을 바꾸지 않는다.
 */
public class EventProbe {

    /** 워크스페이스·프로젝트 생성 이벤트 관측. */
    public record Observation(String threadName, boolean transactionActive, String transactionName) {
    }

    /** {@link ProjectMemberRemoving} 관측 — {@code membershipPresent}: 발행 시점에 {@code project_members} 행이 있었는가. */
    public record MemberRemoving(UUID projectId, UUID userId, UUID actorId, boolean membershipPresent,
            String threadName, boolean transactionActive) {
    }

    /** {@link WorkspaceMemberRemoving} 관측 — {@code membershipPresent}: 발행 시점에 {@code workspace_members} 행이 있었는가. */
    public record WorkspaceRemoving(UUID workspaceId, UUID userId, UUID actorId, boolean membershipPresent) {
    }

    private final JdbcClient jdbc;
    private final Map<UUID, Observation> observations = new ConcurrentHashMap<>();
    private final Map<UUID, Observation> projectCreations = new ConcurrentHashMap<>();
    private final List<MemberRemoving> memberRemovals = new CopyOnWriteArrayList<>();
    private final List<ProjectMemberRoleChanged> roleChanges = new CopyOnWriteArrayList<>();
    private final List<WorkspaceRemoving> workspaceRemovals = new CopyOnWriteArrayList<>();

    public EventProbe(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @EventListener
    void onWorkspaceCreated(WorkspaceCreated event) {
        observations.put(event.workspaceId(), observeNow());
    }

    @EventListener
    void onProjectCreated(ProjectCreated event) {
        projectCreations.put(event.projectId(), observeNow());
    }

    @EventListener
    void onProjectMemberRemoving(ProjectMemberRemoving event) {
        boolean present = jdbc.sql("SELECT COUNT(*) FROM project_members WHERE project_id = :p AND user_id = :u")
                .param("p", event.projectId()).param("u", event.userId()).query(Long.class).single() > 0;
        memberRemovals.add(new MemberRemoving(event.projectId(), event.userId(), event.actorId(), present,
                Thread.currentThread().getName(), TransactionSynchronizationManager.isActualTransactionActive()));
    }

    @EventListener
    void onProjectMemberRoleChanged(ProjectMemberRoleChanged event) {
        roleChanges.add(event);
    }

    @EventListener
    void onWorkspaceMemberRemoving(WorkspaceMemberRemoving event) {
        boolean present = jdbc.sql("SELECT COUNT(*) FROM workspace_members WHERE workspace_id = :w AND user_id = :u")
                .param("w", event.workspaceId()).param("u", event.userId()).query(Long.class).single() > 0;
        workspaceRemovals.add(new WorkspaceRemoving(event.workspaceId(), event.userId(), event.actorId(), present));
    }

    public Observation observed(UUID workspaceId) {
        return observations.get(workspaceId);
    }

    public Observation observedProjectCreation(UUID projectId) {
        return projectCreations.get(projectId);
    }

    /** 그 사용자에 대한 {@link ProjectMemberRemoving} 관측(발행 순서). */
    public List<MemberRemoving> memberRemovalsOf(UUID userId) {
        return memberRemovals.stream().filter(removal -> removal.userId().equals(userId)).toList();
    }

    /** 그 프로젝트의 {@link ProjectMemberRoleChanged}(발행 순서). */
    public List<ProjectMemberRoleChanged> roleChangesIn(UUID projectId) {
        return roleChanges.stream().filter(change -> change.projectId().equals(projectId)).toList();
    }

    /** 그 사용자에 대한 {@link WorkspaceMemberRemoving} 관측(발행 순서). */
    public List<WorkspaceRemoving> workspaceRemovalsOf(UUID userId) {
        return workspaceRemovals.stream().filter(removal -> removal.userId().equals(userId)).toList();
    }

    private static Observation observeNow() {
        return new Observation(Thread.currentThread().getName(),
                TransactionSynchronizationManager.isActualTransactionActive(),
                TransactionSynchronizationManager.getCurrentTransactionName());
    }
}
