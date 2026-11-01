package com.taskflow.milestone.presentation.rest;

import com.taskflow.milestone.application.MilestoneQueryService;
import com.taskflow.milestone.application.MilestoneService;
import com.taskflow.milestone.application.MilestoneTaskService;
import com.taskflow.milestone.application.MilestoneViews.MilestoneChange;
import com.taskflow.milestone.application.MilestoneViews.NewMilestone;
import com.taskflow.milestone.presentation.rest.MilestoneRequests.CreateMilestoneRequest;
import com.taskflow.milestone.presentation.rest.MilestoneRequests.LinkMilestoneTasksRequest;
import com.taskflow.milestone.presentation.rest.MilestoneRequests.UpdateMilestoneRequest;
import com.taskflow.milestone.presentation.rest.MilestoneRequests.VersionRequest;
import com.taskflow.milestone.presentation.rest.MilestoneResponses.MilestoneListResponse;
import com.taskflow.milestone.presentation.rest.MilestoneResponses.MilestoneResponse;
import com.taskflow.shared.application.AuthenticatedUser;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.domain.FieldErrorCode;
import com.taskflow.shared.domain.FieldViolation;
import com.taskflow.shared.presentation.web.Actors;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 마일스톤 (계약 {@code listMilestones}·{@code createMilestone}·{@code updateMilestone}·{@code archiveMilestone}·
 * {@code restoreMilestone}·{@code linkMilestoneTasks}·{@code unlinkMilestoneTask}). 목록·생성은 프로젝트 아래, 나머지는 경로에 프로젝트가
 * 없다({@code /milestones/{milestoneId}…} — 권한은 마일스톤의 프로젝트로 판정하고, 읽을 수 없으면 없는 ID 와 같은 404).
 *
 * <p>핸들러 인자는 경로 → 쿼리 → 본문 순서로 둔다 — Spring 이 선언 순서대로 해석하므로 그것이 오류 판정 순서가 된다(README §2.2 — 경로
 * ID 형식 오류 404 가 본문 오류 400 보다 먼저).
 */
@RestController
@RequestMapping("/api/v1")
public class MilestoneController {

    private final MilestoneQueryService queryService;
    private final MilestoneService milestoneService;
    private final MilestoneTaskService taskService;

    public MilestoneController(MilestoneQueryService queryService, MilestoneService milestoneService,
            MilestoneTaskService taskService) {
        this.queryService = queryService;
        this.milestoneService = milestoneService;
        this.taskService = taskService;
    }

    /** 프로젝트를 읽을 수 있으면 — 기본은 보관되지 않은 것, {@code archived=true} 면 보관된 것만. {@code dueDate} → {@code id}. */
    @GetMapping("/projects/{projectId}/milestones")
    MilestoneListResponse listMilestones(@AuthenticationPrincipal AuthenticatedUser actor,
            @PathVariable UUID projectId, @RequestParam(defaultValue = "false") boolean archived) {
        return new MilestoneListResponse(queryService.list(Actors.require(actor).userId(), projectId, archived)
                .stream().map(MilestoneResponse::from).toList());
    }

    /** 생성 — MANAGER. 항상 {@code OPEN}·{@code version 0}. {@code status} 를 보내면 400 {@code UNKNOWN_FIELD}(D-048 A-18). */
    @PostMapping("/projects/{projectId}/milestones")
    @ResponseStatus(HttpStatus.CREATED)
    MilestoneResponse createMilestone(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID projectId,
            @Valid @RequestBody CreateMilestoneRequest body) {
        NewMilestone draft = new NewMilestone(body.name(), body.description(), body.dueDate());
        return MilestoneResponse.from(milestoneService.create(Actors.require(actor).userId(), projectId, draft));
    }

    /** 수정 — MANAGER, {@code version} 필수. {@code version} 만 보내면 400(객체 전체 오류 — {@code minProperties: 2}). */
    @PatchMapping("/milestones/{milestoneId}")
    MilestoneResponse updateMilestone(@AuthenticationPrincipal AuthenticatedUser actor,
            @PathVariable UUID milestoneId, @Valid @RequestBody UpdateMilestoneRequest body) {
        if (!body.hasChanges()) {
            throw new DomainException(ErrorCode.VALIDATION_FAILED, ErrorCode.VALIDATION_FAILED.defaultDetail(),
                    List.of(new FieldViolation(null, FieldErrorCode.REQUIRED,
                            "At least one of name, description, dueDate, status is required.")));
        }
        MilestoneChange change = new MilestoneChange(body.version(), body.name(), body.descriptionSent(),
                body.description(), body.dueDate(), body.status());
        return MilestoneResponse.from(milestoneService.update(Actors.require(actor).userId(), milestoneId, change));
    }

    /** 보관 — MANAGER, {@code version} 필수, 이미 보관이면 200(멱등). */
    @PostMapping("/milestones/{milestoneId}/archive")
    MilestoneResponse archiveMilestone(@AuthenticationPrincipal AuthenticatedUser actor,
            @PathVariable UUID milestoneId, @Valid @RequestBody VersionRequest body) {
        return MilestoneResponse.from(milestoneService.archive(Actors.require(actor).userId(), milestoneId,
                body.version()));
    }

    /** 복원 — MANAGER, {@code version} 필수, 보관되지 않았으면 200(멱등). 활성 500 을 넘으면 422. */
    @PostMapping("/milestones/{milestoneId}/restore")
    MilestoneResponse restoreMilestone(@AuthenticationPrincipal AuthenticatedUser actor,
            @PathVariable UUID milestoneId, @Valid @RequestBody VersionRequest body) {
        return MilestoneResponse.from(milestoneService.restore(Actors.require(actor).userId(), milestoneId,
                body.version()));
    }

    /** 연결 — MEMBER 이상, 전부 성공 또는 전부 실패. 응답은 집계가 갱신된 마일스톤(200). */
    @PostMapping("/milestones/{milestoneId}/tasks")
    MilestoneResponse linkMilestoneTasks(@AuthenticationPrincipal AuthenticatedUser actor,
            @PathVariable UUID milestoneId, @Valid @RequestBody LinkMilestoneTasksRequest body) {
        return MilestoneResponse.from(taskService.link(Actors.require(actor).userId(), milestoneId, body.taskIds()));
    }

    /** 해제 — MEMBER 이상. 이 마일스톤에 연결돼 있지 않으면 404, 보관된 마일스톤에서도 된다. */
    @DeleteMapping("/milestones/{milestoneId}/tasks/{taskId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void unlinkMilestoneTask(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID milestoneId,
            @PathVariable UUID taskId) {
        taskService.unlink(Actors.require(actor).userId(), milestoneId, taskId);
    }
}
