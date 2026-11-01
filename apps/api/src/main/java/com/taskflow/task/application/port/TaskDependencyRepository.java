package com.taskflow.task.application.port;

import com.taskflow.task.domain.DependencyGraph;
import com.taskflow.task.domain.DependencyType;
import com.taskflow.task.domain.TaskDependency;
import com.taskflow.workflow.domain.StatusCategory;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * {@code task_dependencies} 영속성 포트 (D-022, 스키마 명세 §2.18) — 추가·삭제만(버전 없음). 잠그지 않는다: 의존성 추가·삭제의 직렬화는
 * 호출자가 프로젝트 행 배타 잠금으로 한다(ADR-009 §3.2·D-069 — 잠근 <b>뒤</b> 읽으면 READ COMMITTED 라 최신 커밋을 본다, D-042).
 *
 * <p>추가의 판정용 읽기는 판정에 필요한 간선의 두 열(선행·후행)만 읽는다(D-069 P5-S-04 — 행 전체 매핑 없음): 두 Task 에 닿는 간선
 * ({@link #edgesTouching} — 중복·개수), 순환 판정의 한 단계({@link #successorsOf}), 단계 수 상한을 넘었을 때의 나머지
 * ({@link #edgesOf}). 셋 다 보관된 Task 의 간선을 포함한다(순환 판정·Task 당 개수의 정본 집합 — ADR-009 §3.2 ⑤).
 */
public interface TaskDependencyRepository {

    /** 양끝 중 하나가 {@code taskIds} 의 Task 인 간선(두 열 — 한 간선은 한 번). */
    List<DependencyGraph.Edge> edgesTouching(UUID projectId, Collection<UUID> taskIds);

    /** {@code predecessorIds} 가 선행인 간선의 후행 Task(중복 없음) — 순환 판정의 한 단계. */
    Set<UUID> successorsOf(UUID projectId, Collection<UUID> predecessorIds);

    /** 프로젝트의 간선 <b>전부</b>(두 열) — 순환 판정이 단계 수 상한을 넘었을 때 남은 탐색을 메모리에서 잇는 데만 쓴다. */
    List<DependencyGraph.Edge> edgesOf(UUID projectId);

    /**
     * 양끝이 모두 {@code taskIds} 안인 간선 — {@code id} 오름차순(= 생성 순)으로 앞에서부터 최대 {@code limit} 건(타임라인 — 응답 상한
     * 판정은 호출자가 {@code limit} 을 하나 크게 줘서 같은 문장으로 한다, D-066·D-069).
     */
    List<TaskDependency> listAmong(UUID projectId, Collection<UUID> taskIds, int limit);

    /**
     * 그 Task 가 선행 또는 후행인 의존성(상대가 보관된 것 포함 — 계약 {@code listTaskDependencies}) — 두 Task 의 표시 정보와 함께,
     * {@code id} 오름차순.
     */
    List<DependencyRow> listByTask(UUID projectId, UUID taskId);

    /** 그 의존성이 이 프로젝트에 있고 그 Task 가 선행 또는 후행이면(아니면 비어 있다 — 다른 Task 의 의존성 ID 는 없는 것과 같다). */
    Optional<DependencyRow> findForTask(UUID projectId, UUID taskId, UUID dependencyId);

    /**
     * 추가 — 같은 쌍이 이미 있으면(UNIQUE {@code uq_task_dependencies__predecessor_task_id_successor_task_id}) 409
     * {@code DEPENDENCY_ALREADY_EXISTS}. 프로젝트 행 잠금 뒤에 먼저 판정하므로 정상 경로에서는 오지 않는다 — 최후 방어선(500 금지).
     */
    void insert(TaskDependency dependency);

    /** 삭제 — 지웠으면 true(그 사이 다른 요청이 지웠으면 false). */
    boolean delete(UUID projectId, UUID dependencyId);

    /** 의존성 한 건과 두 Task 의 표시 정보(계약 {@code TaskDependency} 재료). */
    record DependencyRow(UUID id, DependencyType type, End predecessor, End successor, Instant createdAt) {
    }

    /**
     * 의존성의 한쪽 Task — 계약 {@code TaskRef}(제목·카테고리·보관 여부)와 일정 충돌 판정의 날짜(선행은 마감일, 후행은 시작일을 쓴다).
     */
    record End(UUID id, String title, StatusCategory statusCategory, Instant archivedAt, LocalDate startDate,
            LocalDate dueDate) {

        public boolean archived() {
            return archivedAt != null;
        }
    }
}
