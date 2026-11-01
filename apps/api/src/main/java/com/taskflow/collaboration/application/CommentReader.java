package com.taskflow.collaboration.application;

import com.taskflow.collaboration.application.CommentViews.CommentView;
import com.taskflow.collaboration.application.port.CommentRepository;
import com.taskflow.collaboration.application.port.CommentRepository.CommentLocation;
import com.taskflow.collaboration.application.port.CommentedTaskRepository;
import com.taskflow.project.application.ProjectAccess;
import com.taskflow.project.application.ProjectAccessService;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * collaboration 서비스들이 함께 쓰는 위치 찾기(존재 은닉 404)와 한 댓글의 표현 — milestone 의 {@code MilestoneReader} 와 같은 역할.
 * 권한 판정은 {@link ProjectAccessService} 만 본다(유효 역할 규칙을 다시 쓰지 않는다 — overview §3.4 R2). 참여자 등록은 권한을 주지
 * 않는다(D-020).
 */
@Component
class CommentReader {

    private final CommentRepository comments;
    private final CommentedTaskRepository tasks;
    private final ProjectAccessService projectAccess;

    CommentReader(CommentRepository comments, CommentedTaskRepository tasks, ProjectAccessService projectAccess) {
        this.comments = comments;
        this.tasks = tasks;
        this.projectAccess = projectAccess;
    }

    /**
     * Task 의 프로젝트를 찾고 그 프로젝트를 읽을 수 있는지 본다 — Task 가 없거나 읽을 수 없으면 같은 404(존재·보관 여부를 숨김 — D-010).
     * 보관된 Task·프로젝트도 읽기는 된다(D-018). 잠그지 않는다.
     */
    UUID locateTask(UUID actorId, UUID taskId) {
        UUID projectId = tasks.findProjectId(taskId).orElseThrow(CommentErrors::taskNotFound);
        if (projectAccess.access(actorId, projectId).isEmpty()) {
            throw CommentErrors.taskNotFound();
        }
        return projectId;
    }

    /**
     * 경로에 프로젝트가 없는 {@code /comments/{commentId}} 의 위치 — 댓글이 없거나 그 Task 의 프로젝트를 읽을 수 없으면 같은 404(삭제된
     * 댓글·보관된 Task 의 댓글도 읽을 수 있는 사람에게는 있는 리소스다). 잠그지 않는다. 역할·보관 판정은 호출자가 이어서 한다.
     */
    LocatedComment locateComment(UUID actorId, UUID commentId) {
        CommentLocation location = comments.locate(commentId).orElseThrow(CommentErrors::notFound);
        ProjectAccess access = projectAccess.access(actorId, location.projectId())
                .orElseThrow(CommentErrors::notFound);
        return new LocatedComment(location, access);
    }

    /** 방금 쓰거나 잠근 댓글의 표현(작성자 이름 포함 — 한 문장). */
    CommentView view(UUID commentId) {
        return comments.findRow(commentId).map(CommentView::of)
                .orElseThrow(() -> new IllegalStateException("방금 다룬 댓글이 없다: " + commentId));
    }

    /** 위치 + 그 프로젝트에 대한 행위자의 (잠그기 전) 접근 판정. */
    record LocatedComment(CommentLocation location, ProjectAccess access) {
    }
}
