package com.taskflow.collaboration.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.taskflow.attachment.application.AttachmentViews.AttachmentView;
import com.taskflow.attachment.application.AttachmentViews.UploaderView;
import com.taskflow.collaboration.application.CommentReader.LocatedComment;
import com.taskflow.collaboration.application.CommentViews.CommentThreadView;
import com.taskflow.collaboration.application.CommentViews.CommentView;
import com.taskflow.collaboration.application.port.CommentRepository;
import com.taskflow.collaboration.application.port.CommentRepository.CommentLocation;
import com.taskflow.collaboration.application.port.CommentRepository.CommentRow;
import com.taskflow.collaboration.application.port.CommentRepository.PreviewedReply;
import com.taskflow.collaboration.domain.Comment;
import com.taskflow.shared.application.PageResult;
import com.taskflow.shared.domain.SortDirection;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * 목록 조립(D-080 — P6-S-04): 미리보기 행은 저장소가 고른 것(부모마다 앞쪽 {@code reply-preview-size} 건 — 상한은 SQL 한 곳)을 그대로
 * 부모 아래에 두고, {@code replyCount} 는 저장소의 전체 수(미리보기가 없는 스레드는 0), 첨부는 <b>응답에 실린 댓글</b>(최상위 페이지 +
 * 미리보기, 대댓글 목록이면 그 페이지)에 대해서만 한 번 묻는다. 위치·권한 판정·SQL 은 통합 테스트({@code CommentReplyPreviewIntegrationTest})가
 * 본다.
 */
class CommentQueryServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-02T00:00:00Z");
    private static final UUID TASK = UUID.randomUUID();
    private static final UUID AUTHOR = UUID.randomUUID();
    private static final UUID VIEWER = UUID.randomUUID();

    private final CommentRepository comments = mock(CommentRepository.class);
    private final CommentReader reader = mock(CommentReader.class);
    private final CommentQueryService service = new CommentQueryService(comments, reader,
            new CommentSettings(3, CommentSettings.DEFAULT_REPLY_PREVIEW_BYTES));

    @Test
    @SuppressWarnings("unchecked")
    void threadsGetThePreviewRowsTheirTotalAndAttachmentsOnlyForWhatTheResponseCarries() {
        CommentRow first = top("첫 스레드");
        CommentRow quiet = top("답글 없는 스레드");
        CommentRow r1 = reply(first, "r1");
        CommentRow r2 = reply(first, "r2");
        when(reader.locateTask(VIEWER, TASK)).thenReturn(UUID.randomUUID());
        when(comments.countTopLevel(TASK)).thenReturn(2L);
        when(comments.pageTopLevel(TASK, 0, 20, SortDirection.ASC)).thenReturn(List.of(first, quiet));
        when(comments.replyPreviews(eq(TASK), anyCollection(), eq(3)))
                .thenReturn(List.of(new PreviewedReply(r1, 40), new PreviewedReply(r2, 40)));
        AttachmentView onReply = attachment(r2);
        when(reader.attachmentsOf(eq(TASK), anyCollection())).thenReturn(Map.of(id(r2), List.of(onReply)));

        PageResult<CommentThreadView> page = service.listByTask(VIEWER, TASK, 0, 20, SortDirection.ASC);

        ArgumentCaptor<Collection<UUID>> parents = ArgumentCaptor.forClass(Collection.class);
        verify(comments).replyPreviews(eq(TASK), parents.capture(), eq(3));
        assertThat(parents.getValue()).as("페이지의 최상위 댓글 전부가 부모").containsExactly(id(first), id(quiet));
        ArgumentCaptor<Collection<CommentRow>> loaded = ArgumentCaptor.forClass(Collection.class);
        verify(reader).attachmentsOf(eq(TASK), loaded.capture());
        assertThat(loaded.getValue()).as("첨부는 응답에 실린 댓글만").containsExactly(first, quiet, r1, r2);

        assertThat(page.totalElements()).isEqualTo(2);
        CommentThreadView thread = page.items().getFirst();
        assertThat(thread.replies()).extracting(CommentView::id).containsExactly(id(r1), id(r2));
        assertThat(thread.replyCount()).as("전체 수는 미리보기 길이가 아니라 저장소가 센 값").isEqualTo(40);
        assertThat(thread.replies().get(1).attachments()).containsExactly(onReply);
        assertThat(page.items().get(1).replies()).isEmpty();
        assertThat(page.items().get(1).replyCount()).isZero();
    }

    @Test
    @SuppressWarnings("unchecked")
    void aReplyPageAsksForAttachmentsOfThatPageOnly() {
        CommentRow parent = top("부모");
        CommentRow r6 = reply(parent, "r6");
        CommentRow r7 = reply(parent, "r7");
        UUID commentId = id(parent);
        when(reader.locateComment(VIEWER, commentId)).thenReturn(new LocatedComment(
                new CommentLocation(commentId, TASK, UUID.randomUUID(), AUTHOR), null));
        when(comments.countReplies(TASK, commentId)).thenReturn(7);
        when(comments.pageReplies(TASK, commentId, 1, 5)).thenReturn(List.of(r6, r7));
        when(reader.attachmentsOf(eq(TASK), any())).thenReturn(Map.of());

        PageResult<CommentView> page = service.listReplies(VIEWER, commentId, 1, 5);

        ArgumentCaptor<Collection<CommentRow>> loaded = ArgumentCaptor.forClass(Collection.class);
        verify(reader).attachmentsOf(eq(TASK), loaded.capture());
        assertThat(loaded.getValue()).containsExactly(r6, r7);
        assertThat(page.items()).extracting(CommentView::id).containsExactly(id(r6), id(r7));
        assertThat(page.totalElements()).as("그 스레드의 대댓글 수").isEqualTo(7);
        assertThat(page.totalPages()).isEqualTo(2);
    }

    @Test
    void thePreviewSizeMustStayWithinOnePageOfReplies() {
        assertThat(CommentSettings.DEFAULT_REPLY_PREVIEW_SIZE).isEqualTo(5);
        for (int valid : List.of(1, 5, 100)) {
            assertThat(new CommentSettings(valid, CommentSettings.DEFAULT_REPLY_PREVIEW_BYTES).replyPreviewSize())
                    .isEqualTo(valid);
        }
        for (int invalid : List.of(-1, 0, 101, 500)) {
            org.assertj.core.api.Assertions.assertThatIllegalArgumentException()
                    .isThrownBy(() -> new CommentSettings(invalid, CommentSettings.DEFAULT_REPLY_PREVIEW_BYTES))
                    .as("%d", invalid)
                    .withMessageContaining("reply-preview-size");
        }
    }

    private static CommentRow top(String body) {
        return new CommentRow(Comment.write(UUID.randomUUID(), TASK, null, AUTHOR, body, NOW), "작성자");
    }

    private static CommentRow reply(CommentRow parent, String body) {
        return new CommentRow(Comment.write(UUID.randomUUID(), TASK, id(parent), AUTHOR, body, NOW), "답글 작성자");
    }

    private static UUID id(CommentRow row) {
        return row.comment().id();
    }

    private static AttachmentView attachment(CommentRow comment) {
        return new AttachmentView(UUID.randomUUID(), TASK, id(comment), "a.txt", "text/plain", 1, false,
                new UploaderView(AUTHOR, "작성자"), NOW);
    }
}
