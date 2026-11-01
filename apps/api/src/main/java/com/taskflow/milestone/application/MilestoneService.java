package com.taskflow.milestone.application;

import com.taskflow.milestone.application.MilestoneViews.MilestoneChange;
import com.taskflow.milestone.application.MilestoneViews.MilestoneView;
import com.taskflow.milestone.application.MilestoneViews.NewMilestone;
import com.taskflow.milestone.application.port.MilestoneRepository;
import com.taskflow.milestone.domain.Milestone;
import com.taskflow.milestone.domain.MilestonePolicies;
import com.taskflow.project.application.ProjectAccessService;
import com.taskflow.project.domain.ProjectRole;
import com.taskflow.shared.domain.IdGenerator;
import com.taskflow.shared.domain.Texts;
import com.taskflow.task.application.TaskMilestoneCounts;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 마일스톤 생성·수정·보관·복원 (계약 {@code createMilestone}·{@code updateMilestone}·{@code archiveMilestone}·{@code restoreMilestone},
 * D-023·D-047·D-048 A-18·A-23·D-049, FR-121~FR-123·FR-128).
 *
 * <h2>권한·판정 순서 (README §2.2)</h2>
 * 요청만으로 판정되는 400(presentation — {@code status} 를 보낸 생성은 {@code UNKNOWN_FIELD}) → 404(마일스톤 없음 또는 그 프로젝트를 읽을
 * 수 없음 — 같은 본문, 경로에 프로젝트가 없는 {@code /milestones/{id}} 는 마일스톤의 프로젝트로 판정) → 403(유효 {@code MANAGER} —
 * 워크스페이스 OWNER·ADMIN 의 암묵적 MANAGER 포함, D-013·D-047) → 409 {@code PROJECT_ARCHIVED} → (수정) 409 {@code MILESTONE_ARCHIVED} /
 * (보관·복원) 이미 그 상태면 변경 없이 200(멱등 — version 검사 없음, README §5) → 409 {@code VERSION_CONFLICT} → 422
 * {@code LIMIT_EXCEEDED}(생성·복원 — 활성 500).
 *
 * <h2>잠금 (ADR-011 §3.4, D-064)</h2>
 * 생성·복원 = 프로젝트 행 {@code FOR UPDATE}(활성 500 상한이 경쟁에서도 지켜진다 — 배타 잠금을 공유 잠금보다 먼저 얻는다: 공유 잠금을 쥔
 * 둘이 배타로 올리면 교착이다). 수정·보관 = 프로젝트 행 공유 잠금({@code requireWritable} — 프로젝트 보관과 직렬화) → 마일스톤 행
 * {@code FOR UPDATE}(같은 마일스톤의 수정·보관·연결이 직렬화). 결정(보관 여부·version·개수)은 잠근 <b>뒤</b> 다시 읽은 값으로 한다
 * (READ COMMITTED — D-042).
 *
 * <h2>같은 값·감사</h2>
 * 바뀌는 것이 없는 수정은 {@code version}·{@code updatedAt} 을 그대로 둔다(D-055). 마일스톤 쓰기는 감사 대상이 아니다(스키마 명세 §2.5 —
 * "마일스톤 보관 등은 감사 대상이 아니다").
 */
@Service
public class MilestoneService {

    private final MilestoneRepository milestones;
    private final MilestoneReader reader;
    private final ProjectAccessService projectAccess;
    private final IdGenerator idGenerator;
    private final Clock clock;

    MilestoneService(MilestoneRepository milestones, MilestoneReader reader, ProjectAccessService projectAccess,
            IdGenerator idGenerator, Clock clock) {
        this.milestones = milestones;
        this.reader = reader;
        this.projectAccess = projectAccess;
        this.idGenerator = idGenerator;
        this.clock = clock;
    }

    // ── 생성 ─────────────────────────────────────────────────────────────────────

    /**
     * 생성 — MANAGER. 항상 {@code OPEN}·{@code version 0}(D-048 A-18). 판정 순서: 404 → 403 → 409 {@code PROJECT_ARCHIVED} → 422
     * {@code LIMIT_EXCEEDED}(활성 500 — 보관된 마일스톤은 세지 않는다). 연결된 Task 가 없으므로 집계는 0 이다.
     */
    @Transactional
    public MilestoneView create(UUID actorId, UUID projectId, NewMilestone draft) {
        lockProjectForSetWrite(actorId, projectId);
        MilestonePolicies.requireBelowActiveLimit(milestones.countActive(projectId));
        Milestone milestone = Milestone.open(idGenerator.newId(), projectId, Texts.strip(draft.name()),
                Texts.stripToNull(draft.description()), draft.dueDate(), clock.instant());
        milestones.insert(milestone);
        return MilestoneView.of(milestone, TaskMilestoneCounts.NONE);
    }

    // ── 수정 ─────────────────────────────────────────────────────────────────────

    /**
     * 수정 — MANAGER, {@code version} 필수. 연결된 Task 가 끝나지 않았어도 {@code COMPLETED} 로 바꿀 수 있고(FR-122) 다시 {@code OPEN}
     * 으로도 바꿀 수 있다. 판정 순서: 404 → 403 → 409 {@code PROJECT_ARCHIVED} → 409 {@code MILESTONE_ARCHIVED} → 409
     * {@code VERSION_CONFLICT}. 같은 값이면 {@code version} 을 올리지 않는다(D-055).
     */
    @Transactional
    public MilestoneView update(UUID actorId, UUID milestoneId, MilestoneChange change) {
        Milestone current = lockMilestoneForWrite(actorId, milestoneId);
        if (current.archived()) {
            throw MilestoneErrors.archived();
        }
        requireVersion(current, change.version());
        Milestone next = current;
        if (change.name() != null) {
            next = next.withName(Texts.strip(change.name()));
        }
        if (change.descriptionSent()) {
            next = next.withDescription(Texts.stripToNull(change.description()));
        }
        if (change.dueDate() != null) {
            next = next.withDueDate(change.dueDate());
        }
        if (change.status() != null) {
            next = next.withStatus(change.status());
        }
        if (next.sameContentAs(current)) {
            return reader.view(actorId, current); // 같은 값 — version·updatedAt 유지(D-055)
        }
        return reader.view(actorId, write(next, current.version()));
    }

    // ── 보관·복원 ──────────────────────────────────────────────────────────────────

    /**
     * 보관 — MANAGER, {@code version} 필수, 이미 보관이면 변경 없이 200(멱등). 판정 순서: 404 → 403 → 409 {@code PROJECT_ARCHIVED} →
     * (멱등 200) → 409 {@code VERSION_CONFLICT}. Task 연결은 그대로 남는다(FR-123) — 새 연결만 409 {@code MILESTONE_ARCHIVED}, 해제는 된다.
     */
    @Transactional
    public MilestoneView archive(UUID actorId, UUID milestoneId, long version) {
        Milestone current = lockMilestoneForWrite(actorId, milestoneId);
        if (current.archived()) {
            return reader.view(actorId, current);
        }
        requireVersion(current, version);
        return reader.view(actorId, write(current.archive(clock.instant()), current.version()));
    }

    /**
     * 복원 — MANAGER, {@code version} 필수, 보관되지 않았으면 변경 없이 200(멱등). 판정 순서: 404 → 403 → 409 {@code PROJECT_ARCHIVED} →
     * (멱등 200) → 409 {@code VERSION_CONFLICT} → 422 {@code LIMIT_EXCEEDED}(복원하면 활성이 500 을 넘을 때 — D-049, {@code restoreCustomField}
     * 와 같은 방식). 프로젝트 행을 배타 잠금한 뒤 센다(생성과 직렬화).
     */
    @Transactional
    public MilestoneView restore(UUID actorId, UUID milestoneId, long version) {
        UUID projectId = reader.locate(actorId, milestoneId);
        lockProjectForSetWrite(actorId, projectId);
        Milestone current = milestones.lockById(projectId, milestoneId).orElseThrow(MilestoneErrors::notFound);
        if (!current.archived()) {
            return reader.view(actorId, current);
        }
        requireVersion(current, version);
        MilestonePolicies.requireBelowActiveLimit(milestones.countActive(projectId));
        return reader.view(actorId, write(current.restore(), current.version()));
    }

    // ── 잠금·판정 ──────────────────────────────────────────────────────────────────

    /**
     * 활성 개수에 영향을 주는 쓰기(생성·복원)의 앞부분 — 404 → 403(MANAGER) → 프로젝트 행 배타 잠금 → 다시 판정 → 409
     * {@code PROJECT_ARCHIVED}. 배타 잠금을 먼저 얻는다({@code requireWritable} 의 공유 잠금은 이미 쥔 배타 잠금 안에서 바로 얻어진다).
     */
    private void lockProjectForSetWrite(UUID actorId, UUID projectId) {
        projectAccess.requireRole(actorId, projectId, ProjectRole.MANAGER);
        projectAccess.lockForUpdate(projectId);
        projectAccess.requireWritable(actorId, projectId, ProjectRole.MANAGER);
    }

    /**
     * 마일스톤 하나의 쓰기(수정·보관)의 앞부분 — 404(마일스톤 위치·읽기) → 403(MANAGER) → 프로젝트 행 공유 잠금·409
     * {@code PROJECT_ARCHIVED}({@code requireWritable}) → 마일스톤 행 {@code FOR UPDATE} 로 다시 읽은 값.
     */
    private Milestone lockMilestoneForWrite(UUID actorId, UUID milestoneId) {
        UUID projectId = reader.locate(actorId, milestoneId);
        projectAccess.requireWritable(actorId, projectId, ProjectRole.MANAGER);
        return milestones.lockById(projectId, milestoneId).orElseThrow(MilestoneErrors::notFound);
    }

    private static void requireVersion(Milestone milestone, long version) {
        if (milestone.version() != version) {
            throw MilestoneErrors.versionConflict(milestone.version());
        }
    }

    /** 잠금 뒤의 버전 조건 UPDATE — 0행은 정상 경로에서 오지 않는다(방어: 최신 version 으로 409). 쓴 뒤 다시 읽은 값을 돌려준다. */
    private Milestone write(Milestone next, long expectedVersion) {
        if (!milestones.update(next, expectedVersion, clock.instant())) {
            long latest = milestones.lockById(next.projectId(), next.id()).map(Milestone::version)
                    .orElseThrow(MilestoneErrors::notFound);
            throw MilestoneErrors.versionConflict(latest);
        }
        return milestones.lockById(next.projectId(), next.id())
                .orElseThrow(() -> new IllegalStateException("방금 쓴 마일스톤이 없다: " + next.id()));
    }
}
