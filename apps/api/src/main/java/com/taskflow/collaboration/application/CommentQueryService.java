package com.taskflow.collaboration.application;

import com.taskflow.attachment.application.AttachmentViews.AttachmentView;
import com.taskflow.collaboration.application.CommentViews.CommentThreadView;
import com.taskflow.collaboration.application.CommentViews.CommentView;
import com.taskflow.collaboration.application.port.CommentRepository;
import com.taskflow.collaboration.application.port.CommentRepository.CommentLocation;
import com.taskflow.collaboration.application.port.CommentRepository.CommentRow;
import com.taskflow.collaboration.application.port.CommentRepository.PreviewedReply;
import com.taskflow.shared.application.PageResult;
import com.taskflow.shared.domain.SortDirection;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 댓글 조회 (계약 {@code listComments}·{@code listCommentReplies}, D-024·D-080, FR-201) — 소속 프로젝트를 읽을 수 있으면(VIEWER 포함,
 * <b>보관된 Task·보관된 프로젝트 포함</b> — D-018 읽기 허용). 대상이 없거나 읽을 수 없으면 404 이고 두 경우의 본문이 같다(D-010 — 경로마다
 * 한 문장: Task 경로는 {@code Task was not found.}, 댓글 경로는 {@code Comment was not found.}).
 *
 * <p><b>목록</b>({@code listComments})은 최상위 댓글의 페이지(작성순 기본 — {@code createdAt} → {@code id}, 같은 방향) + 각 최상위 댓글의
 * 대댓글 <b>앞쪽 {@link CommentSettings#replyPreviewSize()} 건</b>(항상 {@code createdAt} 오름차순 → {@code id}, 삭제 자리 표시 포함) +
 * 대댓글 전체 수 {@code replyCount} 다 — 응답 상한이지 데이터 상한이 아니다(D-080, P6-S-04: 대댓글 전부를 실으면 한 페이지가 최상위 100
 * × 대댓글 500 × 본문 10,000자까지 커졌다). 나머지 대댓글은 <b>{@code listCommentReplies}</b> 가 페이지로 준다(작성순 고정, 대댓글의 ID
 * 면 빈 페이지, 삭제된 최상위 댓글의 대댓글도). {@code totalElements} 는 목록이면 최상위 댓글 수, 대댓글 목록이면 그 스레드의 대댓글 수다.
 * 삭제된 댓글은 자리를 지킨다({@code deleted=true}, {@code body=null}, {@code attachments=[]}).
 *
 * <p><b>바이트 응답 상한</b>(D-106 — P8-T01): 한 응답의 대댓글 본문 합은 {@link CommentSettings#replyPreviewBytes()} 를 넘지 않는다.
 * 예산은 응답 하나에 하나, 최상위 댓글은 언제나 돌려주고 예산을 쓰지 않는다. 페이지 순서대로 스레드를 채우고, 스레드 안에서는 작성순으로
 * 들어가는 동안만 담다가 <b>들어가지 않는 첫 대댓글에서 그 스레드를 끊는다</b>(그래서 {@code replies} 는 언제나 앞쪽부터 이어진 일부 —
 * 0건일 수 있다). 남은 예산은 뒤 스레드가 이어 쓴다. 비용은 본문이 JSON 응답에 실리는 바이트({@link JsonStringBytes}), 삭제 자리 표시는 0,
 * 다른 필드는 세지 않는다. {@code replyCount} 는 자르기 전의 전체 수 그대로이고, 첨부는 자른 <b>뒤</b>의 댓글에 대해서만 묻는다.
 * 대댓글 목록({@code listCommentReplies})에는 이 상한이 없다.
 *
 * <p>문장 수는 결과 행 수와 무관하다(NFR-124 — N+1 없음): 목록 = 위치·접근 판정 + 개수 1 + 페이지 1 + 대댓글 미리보기 1(전체 수를 같은
 * 문장의 창 함수로 — 본문은 실리는 행만 읽는다) + 첨부 1(+ 올린 사람 이름 1), 대댓글 목록 = 위치·접근 판정 + 개수 1 + 페이지 1 + 첨부 1.
 * 첨부는 응답에 실린 삭제되지 않은 댓글에 대해서만 묻는다. 작성자 이름은 같은 문장의 조인이다.
 */
@Service
public class CommentQueryService {

    private final CommentRepository comments;
    private final CommentReader reader;
    private final CommentSettings settings;

    CommentQueryService(CommentRepository comments, CommentReader reader, CommentSettings settings) {
        this.comments = comments;
        this.reader = reader;
        this.settings = settings;
    }

    @Transactional(readOnly = true)
    public PageResult<CommentThreadView> listByTask(UUID viewerId, UUID taskId, int page, int size,
            SortDirection direction) {
        reader.locateTask(viewerId, taskId);
        long total = comments.countTopLevel(taskId);
        List<CommentRow> topLevel = comments.pageTopLevel(taskId, page, size, direction);
        Map<UUID, List<CommentRow>> previews = new LinkedHashMap<>();
        topLevel.forEach(row -> previews.put(row.comment().id(), new ArrayList<>()));
        Map<UUID, Integer> replyCounts = new HashMap<>();
        for (PreviewedReply reply : comments.replyPreviews(taskId, previews.keySet(), settings.replyPreviewSize())) {
            UUID parentId = reply.row().comment().parentCommentId();
            List<CommentRow> thread = previews.get(parentId);
            if (thread != null) {
                thread.add(reply.row());
                replyCounts.put(parentId, reply.threadReplyCount());
            }
        }
        List<CommentRow> loaded = new ArrayList<>(topLevel);
        long remaining = settings.replyPreviewBytes();
        for (List<CommentRow> thread : previews.values()) { // 페이지 순서(LinkedHashMap — topLevel 순)
            remaining = trimToBudget(thread, remaining);
            loaded.addAll(thread);
        }
        Map<UUID, List<AttachmentView>> attachments = reader.attachmentsOf(taskId, loaded);
        List<CommentThreadView> items = topLevel.stream()
                .map(row -> new CommentThreadView(view(row, attachments),
                        previews.get(row.comment().id()).stream().map(reply -> view(reply, attachments)).toList(),
                        replyCounts.getOrDefault(row.comment().id(), 0)))
                .toList();
        return new PageResult<>(items, page, size, total);
    }

    /**
     * 최상위 댓글 하나의 대댓글 페이지 (계약 {@code listCommentReplies}) — 권한은 {@link #listByTask} 와 같다(읽을 수 있으면 VIEWER 포함,
     * 보관된 Task·프로젝트 포함). 댓글이 없거나 그 Task 의 프로젝트를 읽을 수 없으면(다른 워크스페이스·비구성원·접근을 잃은 사람) 무작위
     * ID 와 같은 404. 삭제된 최상위 댓글도 대댓글을 그대로 돌려준다(자리 표시는 대댓글 구조를 지키려고 남는다 — D-024). 대댓글의 ID 면 빈
     * 페이지({@code totalElements} 0 — 대댓글에는 대댓글이 없다).
     */
    @Transactional(readOnly = true)
    public PageResult<CommentView> listReplies(UUID viewerId, UUID commentId, int page, int size) {
        CommentLocation location = reader.locateComment(viewerId, commentId).location();
        long total = comments.countReplies(location.taskId(), commentId);
        List<CommentRow> replies = comments.pageReplies(location.taskId(), commentId, page, size);
        Map<UUID, List<AttachmentView>> attachments = reader.attachmentsOf(location.taskId(), replies);
        return new PageResult<>(replies.stream().map(reply -> view(reply, attachments)).toList(), page, size, total);
    }

    /**
     * 스레드 하나({@code createdAt} 오름차순 → {@code id})를 남은 예산 안의 앞쪽 일부로 줄이고 남은 예산을 돌려준다 — 들어가지 않는 첫
     * 대댓글에서 끊는다(뒤의 작은 대댓글도 담지 않는다 — 앞쪽부터 이어진 일부).
     */
    private static long trimToBudget(List<CommentRow> thread, long budget) {
        long remaining = budget;
        int kept = 0;
        for (CommentRow reply : thread) {
            long cost = JsonStringBytes.of(reply.comment().body());
            if (cost > remaining) {
                break;
            }
            remaining -= cost;
            kept++;
        }
        thread.subList(kept, thread.size()).clear();
        return remaining;
    }

    private static CommentView view(CommentRow row, Map<UUID, List<AttachmentView>> attachments) {
        return CommentView.of(row, attachments.getOrDefault(row.comment().id(), List.of()));
    }
}
