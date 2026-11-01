package com.taskflow.collaboration.application;

import com.taskflow.collaboration.application.CommentViews.CommentThreadView;
import com.taskflow.collaboration.application.CommentViews.CommentView;
import com.taskflow.collaboration.application.port.CommentRepository;
import com.taskflow.collaboration.application.port.CommentRepository.CommentRow;
import com.taskflow.shared.application.PageResult;
import com.taskflow.shared.domain.SortDirection;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 댓글 조회 (계약 {@code listComments}, D-024, FR-201) — 소속 프로젝트를 읽을 수 있으면(VIEWER 포함, <b>보관된 Task·보관된 프로젝트
 * 포함</b> — D-018 읽기 허용). Task 가 없거나 읽을 수 없으면 404 이고 두 경우의 본문이 같다(D-010).
 *
 * <p>응답은 <b>최상위 댓글의 페이지</b>(작성순 기본 — {@code createdAt} → {@code id}, 같은 방향) + 각 최상위 댓글의 대댓글 전부(항상
 * {@code createdAt} 오름차순 → {@code id}, 삭제 포함 최대 500 — README §4). {@code totalElements} 는 최상위 댓글 수다. 삭제된 댓글은 자리를
 * 지킨다({@code deleted=true}, {@code body=null}). 문장 수는 결과 행 수와 무관하다(위치·접근 판정 + 개수 1 + 페이지 1 + 대댓글 1 —
 * 작성자 이름은 같은 문장의 조인, N+1 없음 — NFR-124).
 */
@Service
public class CommentQueryService {

    private final CommentRepository comments;
    private final CommentReader reader;

    CommentQueryService(CommentRepository comments, CommentReader reader) {
        this.comments = comments;
        this.reader = reader;
    }

    @Transactional(readOnly = true)
    public PageResult<CommentThreadView> listByTask(UUID viewerId, UUID taskId, int page, int size,
            SortDirection direction) {
        reader.locateTask(viewerId, taskId);
        long total = comments.countTopLevel(taskId);
        List<CommentRow> topLevel = comments.pageTopLevel(taskId, page, size, direction);
        Map<UUID, List<CommentView>> replies = new LinkedHashMap<>();
        topLevel.forEach(row -> replies.put(row.comment().id(), new ArrayList<>()));
        for (CommentRow reply : comments.repliesOf(taskId, replies.keySet())) {
            List<CommentView> thread = replies.get(reply.comment().parentCommentId());
            if (thread != null) {
                thread.add(CommentView.of(reply));
            }
        }
        List<CommentThreadView> items = topLevel.stream()
                .map(row -> new CommentThreadView(CommentView.of(row), replies.get(row.comment().id())))
                .toList();
        return new PageResult<>(items, page, size, total);
    }
}
