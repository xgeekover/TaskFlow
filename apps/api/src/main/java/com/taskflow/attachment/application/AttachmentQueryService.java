package com.taskflow.attachment.application;

import com.taskflow.attachment.application.AttachmentViews.AttachmentView;
import com.taskflow.attachment.application.port.AttachmentRepository;
import com.taskflow.attachment.domain.Attachment;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 첨부 목록 (계약 {@code listTaskAttachments}) + collaboration 이 쓰는 댓글별 첨부 묶음 조회({@link #listByComments} — 계약
 * {@code Comment.attachments}, D-073).
 */
@Service
public class AttachmentQueryService {

    private final AttachmentRepository attachments;
    private final AttachmentReader reader;

    AttachmentQueryService(AttachmentRepository attachments, AttachmentReader reader) {
        this.attachments = attachments;
        this.reader = reader;
    }

    /**
     * Task 와 그 댓글들의 삭제되지 않은 첨부 전체(댓글 첨부는 {@code commentId} 로 구분) — {@code createdAt} 내림차순 → {@code id}
     * 내림차순. 소속 프로젝트를 읽을 수 있으면(VIEWER 포함, 보관된 Task·프로젝트 포함) 200, 아니면 Task 가 없는 것과 같은 404. 최대 100건
     * — Task 첨부 100(댓글 첨부 포함)을 업로드가 강제한다(D-048 A-23).
     */
    @Transactional(readOnly = true)
    public List<AttachmentView> listByTask(UUID actorId, UUID taskId) {
        reader.locateTask(actorId, taskId);
        return reader.views(attachments.listActiveByTask(taskId));
    }

    /**
     * 댓글별 삭제되지 않은 첨부 — collaboration 의 댓글 목록이 부른다(N+1 없음: 댓글 수와 상관없이 첨부 한 문장 + 올린 사람 이름 한 문장). 그
     * Task 의 댓글 첨부 전부(최대 100 — Task 첨부 100 이 댓글 첨부를 포함)를 한 번 읽어 요청한 댓글로 나눈다 — 댓글 ID 가 수천 개여도
     * {@code IN} 목록이 커지지 않는다. 다른 Task 의 댓글 ID 를 넣어도 그 Task 의 첨부만 나온다(같은 Task 범위로만 읽는다).
     *
     * <p>권한 판정은 하지 않는다 — 호출자가 그 Task 를 읽을 수 있음을 이미 판정했다. 삭제된 댓글의 첨부는 연쇄로 소프트 삭제되므로 여기에
     * 나오지 않는다(호출자는 삭제된 댓글에 빈 배열을 내보낸다 — 계약).
     *
     * @param commentIds 그 Task 의 댓글 ID
     * @return 요청한 댓글마다 그 첨부({@code createdAt} 오름차순 → {@code id} 오름차순 — 계약 {@code Comment.attachments}), 없으면 빈 목록.
     *         요청 순서를 지키고 모든 요청 ID 가 키로 있다
     */
    @Transactional(readOnly = true)
    public Map<UUID, List<AttachmentView>> listByComments(UUID taskId, Collection<UUID> commentIds) {
        Set<UUID> wanted = new LinkedHashSet<>(commentIds);
        Map<UUID, List<AttachmentView>> grouped = new LinkedHashMap<>();
        wanted.forEach(commentId -> grouped.put(commentId, new ArrayList<>()));
        if (wanted.isEmpty()) {
            return grouped;
        }
        List<Attachment> relevant = attachments.listActiveCommentAttachments(taskId).stream()
                .filter(attachment -> wanted.contains(attachment.commentId()))
                .toList();
        for (AttachmentView view : reader.views(relevant)) {
            grouped.get(view.commentId()).add(view);
        }
        Map<UUID, List<AttachmentView>> result = new LinkedHashMap<>();
        grouped.forEach((commentId, views) -> result.put(commentId, List.copyOf(views)));
        return result;
    }
}
