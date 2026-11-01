package com.taskflow.milestone.application;

import com.taskflow.milestone.application.MilestoneViews.MilestoneView;
import com.taskflow.milestone.application.port.MilestoneLinkRepository;
import com.taskflow.milestone.application.port.MilestoneRepository;
import com.taskflow.milestone.domain.Milestone;
import com.taskflow.project.application.ProjectAccessService;
import com.taskflow.project.domain.ProjectRole;
import com.taskflow.task.application.TaskMilestoneLinks;
import com.taskflow.task.application.TaskMilestoneLinks.LockedTasks;
import com.taskflow.task.application.TaskMilestoneLinks.MilestoneValue;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 마일스톤 ↔ Task 연결·해제 (계약 {@code linkMilestoneTasks}·{@code unlinkMilestoneTask}, D-023·D-047·D-064, FR-124). 권한은 유효
 * {@code MEMBER} 이상(VIEWER 403 — D-013a·D-047). 연결·해제는 증분 연산이라 {@code version} 을 받지 않고, <b>Task 행과 마일스톤 행의
 * {@code version}·{@code updatedAt} 을 바꾸지 않는다</b>(관계 행만 — 잃어버릴 동시 변경이 없다, README §5·D-064). 기록은 Task 마다 활동
 * 이력 {@code UPDATED}·{@code MILESTONE} 뿐이다(task 의 공개 API 가 쓴다 — W1).
 *
 * <h2>판정 순서 (README §2.2 — 계약이 정하지 않은 부분은 바깥부터·참조 해석이 상태 판정보다 먼저)</h2>
 * <ul>
 *   <li>연결: 400(presentation — {@code taskIds} 필수·1~100개·중복·형식) → 404(마일스톤) → 403 → 409 {@code PROJECT_ARCHIVED} → 409
 *       {@code MILESTONE_ARCHIVED} → 422 {@code TASK_NOT_IN_PROJECT}(하나라도 — 없음·다른 프로젝트를 구분하지 않는다) → 409
 *       {@code TASK_ARCHIVED}(하나라도) → 409 {@code TASK_ALREADY_IN_MILESTONE}(하나라도 다른 마일스톤에 연결됨 — 자동으로 옮기지 않는다,
 *       D-047). 이 마일스톤에 이미 연결된 Task 는 그대로 둔다(멱등 — 이력 없음). 하나라도 걸리면 아무것도 바뀌지 않는다(한 트랜잭션).</li>
 *   <li>해제: 404(마일스톤) → 403 → 409 {@code PROJECT_ARCHIVED} → 404(그 Task 가 이 마일스톤에 연결돼 있지 않음) → 409
 *       {@code TASK_ARCHIVED}. 보관된 마일스톤에서도 해제할 수 있다(FR-123).</li>
 * </ul>
 *
 * <h2>잠금 (ADR-011 §3.4·D-064)</h2>
 * 프로젝트 행 공유 잠금({@code requireWritable}) → 마일스톤 행 {@code FOR UPDATE}(보관과 직렬화 — {@code MILESTONE_ARCHIVED} 판정이
 * 경쟁에 안전) → Task 행 {@code FOR UPDATE}({@code id} 순 한 문장) → <b>기존 연결을 잠근 뒤 다시 읽어</b> 판정 → INSERT/DELETE. 같은
 * Task 의 연결·해제는 Task 행에서 직렬화되므로 "같은 Task 를 서로 다른 마일스톤 둘에 동시에"는 하나만 200 이고 다른 하나는 잠근 뒤 본
 * 연결로 409 다. 잠금을 거치지 않는 경쟁이 남아도 {@code milestone_tasks} 기본 키({@code task_id}) 위반이 409
 * {@code TASK_ALREADY_IN_MILESTONE} 으로 바뀐다(최후 방어선 — 500 이 아니다, NFR-043).
 */
@Service
public class MilestoneTaskService {

    private final MilestoneRepository milestones;
    private final MilestoneLinkRepository links;
    private final MilestoneReader reader;
    private final ProjectAccessService projectAccess;
    private final TaskMilestoneLinks taskLinks;
    private final Clock clock;

    MilestoneTaskService(MilestoneRepository milestones, MilestoneLinkRepository links, MilestoneReader reader,
            ProjectAccessService projectAccess, TaskMilestoneLinks taskLinks, Clock clock) {
        this.milestones = milestones;
        this.links = links;
        this.reader = reader;
        this.projectAccess = projectAccess;
        this.taskLinks = taskLinks;
        this.clock = clock;
    }

    /**
     * 여러 Task 를 한 번에 연결한다 — 전부 성공하거나 전부 실패한다. 응답은 집계가 갱신된 마일스톤이다.
     *
     * @param taskIds 요청의 {@code taskIds}(1~100개, 중복 없음 — presentation 이 400 으로 먼저 거른다)
     */
    @Transactional
    public MilestoneView link(UUID actorId, UUID milestoneId, List<UUID> taskIds) {
        UUID projectId = reader.locate(actorId, milestoneId);
        projectAccess.requireWritable(actorId, projectId, ProjectRole.MEMBER);
        Milestone milestone = milestones.lockById(projectId, milestoneId).orElseThrow(MilestoneErrors::notFound);
        if (milestone.archived()) {
            throw MilestoneErrors.archived();
        }
        Set<UUID> requested = new LinkedHashSet<>(taskIds);
        LockedTasks locked = taskLinks.lockForLinking(projectId, requested);

        // 잠근 뒤 다시 읽은 연결로 판정한다 — 그 사이 다른 요청이 같은 Task 를 연결했으면 여기서 보인다(D-064)
        Map<UUID, UUID> current = links.milestoneIdsOfTasks(projectId, locked.ids());
        List<UUID> added = new ArrayList<>();
        for (UUID taskId : locked.ids()) {
            UUID linkedTo = current.get(taskId);
            if (linkedTo == null) {
                added.add(taskId);
            } else if (!linkedTo.equals(milestoneId)) {
                throw MilestoneErrors.taskAlreadyInMilestone();
            }
        }
        if (!added.isEmpty()) {
            Instant now = clock.instant();
            for (UUID taskId : added) {
                links.insert(projectId, milestoneId, taskId, now);
            }
            taskLinks.recordMilestoneChange(locked, added, null, value(milestone), actorId, now);
        }
        return reader.view(actorId, milestone);
    }

    /** 한 Task 의 연결을 끊는다(응답 본문 없음 — 204). */
    @Transactional
    public void unlink(UUID actorId, UUID milestoneId, UUID taskId) {
        UUID projectId = reader.locate(actorId, milestoneId);
        projectAccess.requireWritable(actorId, projectId, ProjectRole.MEMBER);
        Milestone milestone = milestones.lockById(projectId, milestoneId).orElseThrow(MilestoneErrors::notFound);
        if (!isLinked(projectId, milestoneId, taskId)) {
            throw MilestoneErrors.linkNotFound(); // 잠그기 전 판정 — 없는 연결로는 Task 행을 잠그지 않는다
        }
        LockedTasks locked = taskLinks.lockForUnlinking(projectId, taskId);
        if (!isLinked(projectId, milestoneId, taskId) || !links.delete(projectId, milestoneId, taskId)) {
            throw MilestoneErrors.linkNotFound(); // 잠근 뒤 다시 본 값 — 그 사이 다른 요청이 끊었다
        }
        taskLinks.recordMilestoneChange(locked, List.of(taskId), value(milestone), null, actorId, clock.instant());
    }

    private boolean isLinked(UUID projectId, UUID milestoneId, UUID taskId) {
        return milestoneId.equals(links.milestoneIdsOfTasks(projectId, List.of(taskId)).get(taskId));
    }

    private static MilestoneValue value(Milestone milestone) {
        return new MilestoneValue(milestone.id(), milestone.name());
    }
}
