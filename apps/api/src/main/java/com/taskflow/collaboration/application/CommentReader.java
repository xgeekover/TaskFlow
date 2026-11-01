package com.taskflow.collaboration.application;

import com.taskflow.attachment.application.AttachmentQueryService;
import com.taskflow.attachment.application.AttachmentViews.AttachmentView;
import com.taskflow.collaboration.application.CommentViews.CommentView;
import com.taskflow.collaboration.application.port.CommentRepository;
import com.taskflow.collaboration.application.port.CommentRepository.CommentLocation;
import com.taskflow.collaboration.application.port.CommentRepository.CommentRow;
import com.taskflow.project.application.ProjectAccess;
import com.taskflow.project.application.ProjectAccessService;
import com.taskflow.task.application.TaskComments;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * collaboration 서비스들이 함께 쓰는 위치 찾기(존재 은닉 404)와 댓글 표현 조립 — milestone 의 {@code MilestoneReader} 와 같은 역할. 권한
 * 판정은 {@link ProjectAccessService} 만 본다(유효 역할 규칙을 다시 쓰지 않는다 — overview §3.4 R2). 참여자 등록은 권한을 주지 않는다
 * (D-020). Task 의 프로젝트는 task 의 공개 API {@link TaskComments} 로 찾는다.
 *
 * <p>댓글의 첨부(계약 {@code Comment.attachments})는 attachment 의 {@link AttachmentQueryService#listByComments} 를 응답마다 <b>한 번</b>
 * 부른다(댓글 수와 무관 — N+1 없음). 그 API 는 권한을 판정하지 않으므로 호출 전에 Task 읽기 권한이 확인돼 있어야 한다(위치 찾기가 먼저).
 * 삭제된 댓글은 묻지 않고 빈 배열이다(계약 — 삭제 연쇄로 그 첨부도 소프트 삭제돼 있다).
 */
@Component
class CommentReader {

    private final CommentRepository comments;
    private final TaskComments tasks;
    private final ProjectAccessService projectAccess;
    private final AttachmentQueryService attachments;

    CommentReader(CommentRepository comments, TaskComments tasks, ProjectAccessService projectAccess,
            AttachmentQueryService attachments) {
        this.comments = comments;
        this.tasks = tasks;
        this.projectAccess = projectAccess;
        this.attachments = attachments;
    }

    /**
     * Task 의 프로젝트를 찾고 그 프로젝트를 읽을 수 있는지 본다 — Task 가 없거나 읽을 수 없으면 같은 404(존재·보관 여부를 숨김 — D-010).
     * 보관된 Task·프로젝트도 읽기는 된다(D-018). 잠그지 않는다.
     */
    UUID locateTask(UUID actorId, UUID taskId) {
        UUID projectId = tasks.projectIdOf(taskId).orElseThrow(CommentErrors::taskNotFound);
        if (projectAccess.access(actorId, projectId).isEmpty()) {
            throw CommentErrors.taskNotFound();
        }
        return projectId;
    }

    /**
     * 경로에 프로젝트가 없는 {@code /comments/{commentId}…} 의 위치 — 댓글이 없거나 그 Task 의 프로젝트를 읽을 수 없으면 같은 404(삭제된
     * 댓글·보관된 Task 의 댓글도 읽을 수 있는 사람에게는 있는 리소스다). 잠그지 않는다. 역할·보관 판정은 호출자가 이어서 한다.
     */
    LocatedComment locateComment(UUID actorId, UUID commentId) {
        CommentLocation location = comments.locate(commentId).orElseThrow(CommentErrors::notFound);
        ProjectAccess access = projectAccess.access(actorId, location.projectId())
                .orElseThrow(CommentErrors::notFound);
        return new LocatedComment(location, access);
    }

    /** 방금 쓰거나 잠근 댓글 하나의 표현 — 작성자 이름(같은 문장)과 첨부(삭제되지 않았으면 한 번). */
    CommentView view(UUID commentId) {
        CommentRow row = comments.findRow(commentId)
                .orElseThrow(() -> new IllegalStateException("방금 다룬 댓글이 없다: " + commentId));
        Map<UUID, List<AttachmentView>> byComment = attachmentsOf(row.comment().taskId(), List.of(row));
        return CommentView.of(row, byComment.getOrDefault(commentId, List.of()));
    }

    /**
     * 같은 Task 의 댓글들의 첨부 — 삭제되지 않은 댓글만 묻는다(한 번 — 묻을 것이 없으면 문장 없음). 결과에 없는 댓글(삭제됨)은 빈 배열로
     * 쓴다.
     */
    Map<UUID, List<AttachmentView>> attachmentsOf(UUID taskId, Collection<CommentRow> rows) {
        List<UUID> live = rows.stream().filter(row -> !row.comment().deleted()).map(row -> row.comment().id()).toList();
        return live.isEmpty() ? Map.of() : attachments.listByComments(taskId, live);
    }

    /** 위치 + 그 프로젝트에 대한 행위자의 (잠그기 전) 접근 판정. */
    record LocatedComment(CommentLocation location, ProjectAccess access) {
    }
}
