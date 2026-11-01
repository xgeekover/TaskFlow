package com.taskflow.attachment.application;

import com.taskflow.attachment.application.AttachmentViews.AttachmentView;
import com.taskflow.attachment.application.AttachmentViews.UploaderView;
import com.taskflow.attachment.application.port.AttachmentRepository;
import com.taskflow.attachment.domain.Attachment;
import com.taskflow.project.application.ProjectAccess;
import com.taskflow.project.application.ProjectAccessService;
import com.taskflow.task.application.TaskAttachments;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 경로 리소스(첨부·Task)의 위치 찾기와 읽기 권한 판정, 응답 표현 조립 — 잠그지 않는다. 권한은 소속 Task 의 프로젝트 권한이다(D-013·D-025 —
 * VIEWER 포함 읽기, 참여자 등록·팀 소속은 권한을 주지 않는다). 결과를 캐시하지 않는다(역할이 바뀌면 다음 요청부터 반영 — 권한 회수 즉시).
 */
@Component
class AttachmentReader {

    private final AttachmentRepository attachments;
    private final TaskAttachments tasks;
    private final ProjectAccessService projectAccess;

    AttachmentReader(AttachmentRepository attachments, TaskAttachments tasks, ProjectAccessService projectAccess) {
        this.attachments = attachments;
        this.tasks = tasks;
        this.projectAccess = projectAccess;
    }

    /**
     * 경로의 첨부와 그 프로젝트에 대한 요청자의 판정 — 첨부가 없음·삭제됨·소속 프로젝트를 읽을 수 없음은 모두 같은 404(존재·삭제 여부를
     * 숨김, D-010·D-048 A-17). 형식(미리보기 가능 여부)보다 먼저다 — 읽을 수 없으면 PDF 미리보기도 422 가 아니라 404(TS-10).
     */
    @Transactional(readOnly = true)
    public Located locate(UUID actorId, UUID attachmentId) {
        Attachment attachment = attachments.findActive(attachmentId).orElseThrow(AttachmentErrors::attachmentNotFound);
        UUID projectId = tasks.projectIdOf(attachment.taskId()).orElseThrow(AttachmentErrors::attachmentNotFound);
        ProjectAccess access = projectAccess.access(actorId, projectId)
                .orElseThrow(AttachmentErrors::attachmentNotFound);
        return new Located(attachment, access);
    }

    /** 경로의 Task 를 읽을 수 있으면 그 프로젝트 판정 — Task 가 없음·읽을 수 없음은 같은 404. */
    @Transactional(readOnly = true)
    public ProjectAccess locateTask(UUID actorId, UUID taskId) {
        UUID projectId = tasks.projectIdOf(taskId).orElseThrow(AttachmentErrors::taskNotFound);
        return projectAccess.access(actorId, projectId).orElseThrow(AttachmentErrors::taskNotFound);
    }

    /** 응답 표현 — 올린 사람의 표시 이름은 한 문장으로 묶어 읽는다(N+1 없음). 순서는 받은 그대로. */
    @Transactional(readOnly = true)
    public List<AttachmentView> views(List<Attachment> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        Set<UUID> uploaders = new LinkedHashSet<>();
        list.forEach(attachment -> uploaders.add(attachment.uploadedBy()));
        Map<UUID, String> names = tasks.displayNames(uploaders);
        return list.stream().map(attachment -> view(attachment, names)).toList();
    }

    @Transactional(readOnly = true)
    public AttachmentView view(Attachment attachment) {
        return views(List.of(attachment)).getFirst();
    }

    private static AttachmentView view(Attachment attachment, Map<UUID, String> names) {
        String displayName = names.get(attachment.uploadedBy());
        if (displayName == null) {
            // 사용자는 물리 삭제되지 않는다(FK RESTRICT) — 없으면 데이터 결함이다
            throw new IllegalStateException("첨부를 올린 사용자가 없다: " + attachment.id());
        }
        return new AttachmentView(attachment.id(), attachment.taskId(), attachment.commentId(), attachment.fileName(),
                attachment.contentType(), attachment.sizeBytes(), attachment.previewable(),
                new UploaderView(attachment.uploadedBy(), displayName), attachment.createdAt());
    }

    /** 위치를 찾은 첨부와 요청자의 프로젝트 판정. */
    record Located(Attachment attachment, ProjectAccess access) {
    }
}
