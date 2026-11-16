package com.taskflow.collaboration.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.taskflow.attachment.application.AttachmentViews.AttachmentView;
import com.taskflow.attachment.application.AttachmentViews.UploaderView;
import com.taskflow.collaboration.application.CommentViews.CommentThreadView;
import com.taskflow.collaboration.application.CommentViews.CommentView;
import com.taskflow.collaboration.application.port.CommentRepository;
import com.taskflow.collaboration.application.port.CommentRepository.CommentRow;
import com.taskflow.collaboration.application.port.CommentRepository.PreviewedReply;
import com.taskflow.collaboration.domain.Comment;
import com.taskflow.shared.application.PageResult;
import com.taskflow.shared.domain.SortDirection;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * 댓글 목록의 대댓글 바이트 응답 상한(D-106 — {@code DEC} §4 의 규칙 1~6, 요구사항 F4·AC4): 예산은 응답 하나에 하나, 최상위 댓글은 공짜,
 * 페이지 순서대로 스레드를 채우고 스레드 안에서는 들어가지 않는 첫 대댓글에서 끊는다(앞쪽부터 이어진 일부), 남은 예산은 뒤 스레드가 쓴다,
 * {@code replyCount} 는 그대로, 삭제 자리 표시는 0, 첨부는 자른 뒤의 댓글만. 저장소는 목(mock)이다 — 실제 SQL·HTTP 는
 * {@code CommentReplyPreviewBudgetHttpSecurityTest}.
 */
class CommentQueryServiceByteBudgetTest {

    private static final Instant NOW = Instant.parse("2026-11-14T00:00:00Z");
    private static final UUID TASK = UUID.randomUUID();
    private static final UUID AUTHOR = UUID.randomUUID();
    private static final UUID VIEWER = UUID.randomUUID();
    private static final long BUDGET_64_KIB = 64 * 1024;

    private final CommentRepository comments = mock(CommentRepository.class);
    private final CommentReader reader = mock(CommentReader.class);

    /**
     * 64 KiB: A(20,000 × 3 — é · 큰따옴표 · 백슬래시 각 10,000자 — + 6,000 + 3) 는 넷째에서 끊겨 앞 셋(뒤의 3바이트짜리도 담지 않는다), B(첫 대댓글 6,000 &gt; 남은 5,536)는 0건이지만
     * {@code replyCount} 는 7, C(작은 대댓글 둘)는 둘 다, D 는 대댓글 없음. 저장소가 스레드를 섞어 돌려줘도 채우는 순서는 페이지 순서다.
     * 첨부는 자른 뒤 남은 댓글에 대해서만 묻는다.
     */
    @Test
    @SuppressWarnings("unchecked")
    void threadsAreFilledInPageOrderAndCutAtTheFirstReplyThatDoesNotFit() {
        CommentRow a = top("A");
        CommentRow b = top("B");
        CommentRow c = top("C");
        CommentRow d = top("D");
        CommentRow a1 = reply(a, "é".repeat(10_000));
        CommentRow a2 = reply(a, "\"".repeat(10_000));
        CommentRow a3 = reply(a, "\\".repeat(10_000));
        CommentRow a4 = reply(a, "w".repeat(6_000));
        CommentRow a5 = reply(a, "작");
        CommentRow b1 = reply(b, "v".repeat(6_000));
        CommentRow b2 = reply(b, "ok");
        CommentRow c1 = reply(c, "짧은 답글");
        CommentRow c2 = reply(c, "\"인용\" \\ / 끝");
        assertThat(List.of(a1, a2, a3)).as("전제: 20,000바이트씩").allSatisfy(row ->
                assertThat(JsonStringBytes.of(row.comment().body())).isEqualTo(20_000));
        page(List.of(a, b, c, d), List.of(new PreviewedReply(c1, 2), new PreviewedReply(b1, 7),
                new PreviewedReply(a1, 12), new PreviewedReply(a2, 12), new PreviewedReply(c2, 2),
                new PreviewedReply(a3, 12), new PreviewedReply(b2, 7), new PreviewedReply(a4, 12),
                new PreviewedReply(a5, 12)));
        AttachmentView onKept = attachment(a1);
        AttachmentView onTrimmed = attachment(a4);
        when(reader.attachmentsOf(eq(TASK), anyCollection()))
                .thenReturn(Map.of(id(a1), List.of(onKept), id(a4), List.of(onTrimmed)));

        List<CommentThreadView> threads = service(BUDGET_64_KIB).listByTask(VIEWER, TASK, 0, 20, SortDirection.ASC).items();

        assertThat(threads).extracting(thread -> thread.comment().id()).as("최상위는 예산과 관계없이 전부")
                .containsExactly(id(a), id(b), id(c), id(d));
        assertThat(replyIds(threads.get(0))).as("A — 넷째(6,000 > 남은 5,536)에서 끊긴 앞쪽 일부")
                .containsExactly(id(a1), id(a2), id(a3));
        assertThat(threads.get(0).replyCount()).as("A — 전체 수").isEqualTo(12);
        assertThat(threads.get(0).replies().getFirst().attachments()).containsExactly(onKept);
        assertThat(threads.get(1).replies()).as("B — 첫 대댓글이 들어가지 않아 0건(뒤의 2바이트도 담지 않는다)").isEmpty();
        assertThat(threads.get(1).replyCount()).as("B — 0건이어도 전체 수 그대로").isEqualTo(7);
        assertThat(replyIds(threads.get(2))).as("C — 뒤 스레드는 남은 예산으로 작은 대댓글을 담는다")
                .containsExactly(id(c1), id(c2));
        assertThat(threads.get(3).replies()).isEmpty();
        assertThat(threads.get(3).replyCount()).isZero();
        long carried = threads.stream().flatMap(thread -> thread.replies().stream())
                .mapToLong(reply -> JsonStringBytes.of(reply.body())).sum();
        assertThat(carried).as("실린 대댓글 본문의 합 ≤ 예산").isLessThanOrEqualTo(BUDGET_64_KIB);

        ArgumentCaptor<Collection<CommentRow>> loaded = ArgumentCaptor.forClass(Collection.class);
        verify(reader).attachmentsOf(eq(TASK), loaded.capture());
        assertThat(loaded.getValue()).as("첨부는 자른 뒤의 댓글만 — 잘린 a4·a5·b1·b2 는 묻지 않는다")
                .containsExactlyInAnyOrder(a, b, c, d, a1, a2, a3, c1, c2);
    }

    /**
     * 삭제 자리 표시는 0 이고 경계는 포함이다: 60,000(U+0001 × 10,000) + 자리 표시 셋 + 5,536 = 정확히 64 KiB → 다섯 다. 다음 스레드는 남은
     * 예산 0 — 맨 앞 자리 표시(0바이트)는 들어가고 1바이트 대댓글에서 끊긴다.
     */
    @Test
    void deletedPlaceholdersCostNothingAndAnExactFitIsKept() {
        CommentRow a = top("A");
        CommentRow b = top("B");
        CommentRow a1 = reply(a, "\u0001".repeat(10_000));
        CommentRow a2 = deleted(a);
        CommentRow a3 = deleted(a);
        CommentRow a4 = deleted(a);
        CommentRow a5 = reply(a, "x".repeat(5_536));
        CommentRow b1 = deleted(b);
        CommentRow b2 = reply(b, "x");
        CommentRow b3 = deleted(b);
        assertThat(JsonStringBytes.of(a1.comment().body()) + JsonStringBytes.of(a5.comment().body()))
                .as("전제: 실리는 본문 합 = 예산").isEqualTo(BUDGET_64_KIB);
        page(List.of(a, b), List.of(new PreviewedReply(a1, 5), new PreviewedReply(a2, 5), new PreviewedReply(a3, 5),
                new PreviewedReply(a4, 5), new PreviewedReply(a5, 5), new PreviewedReply(b1, 3),
                new PreviewedReply(b2, 3), new PreviewedReply(b3, 3)));
        when(reader.attachmentsOf(eq(TASK), anyCollection())).thenReturn(Map.of());

        List<CommentThreadView> threads = service(BUDGET_64_KIB).listByTask(VIEWER, TASK, 0, 20, SortDirection.ASC).items();

        assertThat(replyIds(threads.get(0))).as("정확히 예산만큼 — 다섯 다").containsExactly(id(a1), id(a2), id(a3), id(a4), id(a5));
        assertThat(replyIds(threads.get(1))).as("남은 예산 0 — 자리 표시만, 1바이트에서 끊김").containsExactly(id(b1));
        assertThat(threads.get(1).replyCount()).isEqualTo(3);
    }

    /** 예산 안에 드는 페이지는 지금과 같다 — 기본 1 MiB 의 결과 = 16 MiB 의 결과 = 미리보기 행 전부, 첨부도 전부에 대해 묻는다. */
    @Test
    @SuppressWarnings("unchecked")
    void aPageThatFitsIsReturnedAsBefore() {
        CommentRow a = top("A");
        CommentRow b = top("B");
        List<PreviewedReply> previews = new ArrayList<>();
        List<CommentRow> expectedLoaded = new ArrayList<>(List.of(a, b));
        for (int i = 0; i < 5; i++) {
            CommentRow onA = reply(a, "가나다 답글 " + i + " " + "본문 ".repeat(500));
            CommentRow onB = i == 2 ? deleted(b) : reply(b, "답글 " + i);
            previews.add(new PreviewedReply(onA, 9));
            previews.add(new PreviewedReply(onB, 5));
            expectedLoaded.add(onA);
            expectedLoaded.add(onB);
        }
        page(List.of(a, b), previews);
        when(reader.attachmentsOf(eq(TASK), anyCollection())).thenReturn(Map.of());

        PageResult<CommentThreadView> byDefault = new CommentQueryService(comments, reader,
                new CommentSettings(CommentSettings.DEFAULT_REPLY_PREVIEW_SIZE, CommentSettings.DEFAULT_REPLY_PREVIEW_BYTES))
                .listByTask(VIEWER, TASK, 0, 20, SortDirection.ASC);
        PageResult<CommentThreadView> unbounded = service(CommentSettings.MAX_REPLY_PREVIEW_BYTES)
                .listByTask(VIEWER, TASK, 0, 20, SortDirection.ASC);

        assertThat(byDefault).isEqualTo(unbounded);
        assertThat(byDefault.items()).allSatisfy(thread -> assertThat(thread.replies()).hasSize(5));
        assertThat(byDefault.items()).extracting(CommentThreadView::replyCount).containsExactly(9, 5);
        ArgumentCaptor<Collection<CommentRow>> loaded = ArgumentCaptor.forClass(Collection.class);
        verify(reader, org.mockito.Mockito.times(2)).attachmentsOf(eq(TASK), loaded.capture());
        assertThat(loaded.getAllValues().getFirst()).containsExactlyInAnyOrderElementsOf(expectedLoaded);
    }

    @Test
    void theByteBudgetMustStayWithinSixtyFourKibibytesAndSixteenMebibytes() {
        assertThat(CommentSettings.DEFAULT_REPLY_PREVIEW_BYTES).isEqualTo(1_048_576L);
        assertThat(CommentSettings.DEFAULT_REPLY_PREVIEW_SIZE).isEqualTo(5);
        assertThat(new CommentSettings(3, CommentSettings.DEFAULT_REPLY_PREVIEW_BYTES).replyPreviewBytes())
                .as("기본 바이트 상한은 정본 생성자가 그대로 받는다").isEqualTo(1_048_576L);
        for (long valid : List.of(65_536L, 1_048_576L, 16_777_216L)) {
            assertThat(new CommentSettings(5, valid).replyPreviewBytes()).isEqualTo(valid);
        }
        for (long invalid : List.of(-1L, 0L, 60_000L, 65_535L, 16_777_217L, Long.MAX_VALUE)) {
            assertThatIllegalArgumentException().isThrownBy(() -> new CommentSettings(5, invalid)).as("%d", invalid)
                    .withMessageContaining("reply-preview-bytes");
        }
    }

    private CommentQueryService service(long budget) {
        return new CommentQueryService(comments, reader, new CommentSettings(5, budget));
    }

    private void page(List<CommentRow> topLevel, List<PreviewedReply> previews) {
        when(reader.locateTask(VIEWER, TASK)).thenReturn(UUID.randomUUID());
        when(comments.countTopLevel(TASK)).thenReturn((long) topLevel.size());
        when(comments.pageTopLevel(TASK, 0, 20, SortDirection.ASC)).thenReturn(topLevel);
        when(comments.replyPreviews(eq(TASK), anyCollection(), eq(5))).thenReturn(previews);
    }

    private static List<UUID> replyIds(CommentThreadView thread) {
        return thread.replies().stream().map(CommentView::id).toList();
    }

    private static CommentRow top(String body) {
        return new CommentRow(Comment.write(UUID.randomUUID(), TASK, null, AUTHOR, body, NOW), "작성자");
    }

    private static CommentRow reply(CommentRow parent, String body) {
        return new CommentRow(Comment.write(UUID.randomUUID(), TASK, id(parent), AUTHOR, body, NOW), "답글 작성자");
    }

    private static CommentRow deleted(CommentRow parent) {
        Comment written = Comment.write(UUID.randomUUID(), TASK, id(parent), AUTHOR, "지워질 본문 ".repeat(100), NOW);
        return new CommentRow(written.delete(AUTHOR, NOW.plusSeconds(1)), "답글 작성자");
    }

    private static UUID id(CommentRow row) {
        return row.comment().id();
    }

    private static AttachmentView attachment(CommentRow comment) {
        return new AttachmentView(UUID.randomUUID(), TASK, id(comment), "a.txt", "text/plain", 1, false,
                new UploaderView(AUTHOR, "작성자"), NOW);
    }
}
