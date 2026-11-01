package com.taskflow.task.presentation.rest;

import com.taskflow.shared.application.AuthenticatedUser;
import com.taskflow.shared.presentation.web.Actors;
import com.taskflow.task.application.TaskDependencyService;
import com.taskflow.task.presentation.rest.TaskDependencyResponses.TaskDependencyListResponse;
import com.taskflow.task.presentation.rest.TaskDependencyResponses.TaskDependencyResponse;
import com.taskflow.task.presentation.rest.TaskRequests.AddTaskDependencyRequest;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Task 의존성 (계약 {@code listTaskDependencies}·{@code addTaskDependency}·{@code removeTaskDependency}, D-022). 경로의 Task 가 후행,
 * 본문의 {@code predecessorTaskId} 가 선행이다. 추가·삭제는 증분 연산이라 {@code version} 을 받지 않는다(README §5).
 *
 * <p>핸들러 인자는 경로 → 본문 순서로 둔다(README §2.2 — 경로 ID 형식 오류 404 가 본문 오류 400 보다 먼저).
 */
@RestController
@RequestMapping("/api/v1")
public class TaskDependencyController {

    private final TaskDependencyService dependencies;

    public TaskDependencyController(TaskDependencyService dependencies) {
        this.dependencies = dependencies;
    }

    /** 목록 — 소속 프로젝트를 읽을 수 있으면(VIEWER 포함). 선행·후행 합쳐 최대 100건(D-049). */
    @GetMapping("/tasks/{taskId}/dependencies")
    TaskDependencyListResponse listTaskDependencies(@AuthenticationPrincipal AuthenticatedUser actor,
            @PathVariable UUID taskId) {
        return TaskDependencyListResponse.from(dependencies.list(Actors.require(actor).userId(), taskId));
    }

    /** 추가 — MEMBER 이상. 판정 순서는 {@link TaskDependencyService}. */
    @PostMapping("/tasks/{taskId}/dependencies")
    @ResponseStatus(HttpStatus.CREATED)
    TaskDependencyResponse addTaskDependency(@AuthenticationPrincipal AuthenticatedUser actor,
            @PathVariable UUID taskId, @Valid @RequestBody AddTaskDependencyRequest body) {
        return TaskDependencyResponse.from(dependencies.add(Actors.require(actor).userId(), taskId,
                body.predecessorTaskId(), body.type()));
    }

    /** 삭제 — MEMBER 이상. 경로의 Task 가 선행·후행인 의존성만(아니면 404). */
    @DeleteMapping("/tasks/{taskId}/dependencies/{dependencyId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void removeTaskDependency(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID taskId,
            @PathVariable UUID dependencyId) {
        dependencies.remove(Actors.require(actor).userId(), taskId, dependencyId);
    }
}
