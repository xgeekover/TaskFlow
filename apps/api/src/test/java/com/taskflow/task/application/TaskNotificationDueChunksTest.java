package com.taskflow.task.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.taskflow.task.application.TaskNotificationQueries.DueCandidate;
import com.taskflow.task.application.TaskNotificationQueries.DueCandidateChunk;
import com.taskflow.task.application.TaskNotificationQueries.DueCursor;
import com.taskflow.task.application.port.TaskQueryRepository;
import com.taskflow.task.application.port.TaskQueryRepository.DueCandidateRow;
import com.taskflow.workflow.domain.StatusCategory;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * 마감 알림 후보의 청크 채우기 (P6-S-02 — {@link TaskNotificationQueries#dueCandidates}): 창을 끝나지 않은 카테고리마다 {@code (마감일, id)}
 * 키셋(자리 뒤)으로 읽고(P8-T08 ②, D-087), 한 청크를 {@code limit} 까지 채운다. 포트는 키셋을 흉내 내는 메모리 표(카테고리의 창 →
 * {@code (마감일, id)} 순 행)로 바꾼다 — 실제 SQL·인덱스는 통합 테스트({@code DueReminderChunkingIntegrationTest}·
 * {@code DueReminderKeysetEquivalenceIntegrationTest}·{@code DueCandidateKeysetPlanIntegrationTest})가 본다.
 *
 * <p>확인하는 것: 순서(카테고리 NOT_STARTED → IN_PROGRESS, 그 안에서 마감일 오름차순, 같은 마감일은 {@code id}), 마감일 경계·카테고리
 * 경계·청크 경계에서 빠짐·중복 없음, 다음 청크는 앞 청크의 자리에서 이어진다, 읽기 문장 수 = 카테고리 수 + 꽉 찬 청크 수(이어 읽을 때
 * 자리의 카테고리를 한 번 더 — 창의 Task 수·날짜 수와 무관), 다른 창의 자리는 거부.
 */
@Tag("P6-S-02")
class TaskNotificationDueChunksTest {

    private static final Instant NOW = Instant.parse("2026-10-25T03:00:00Z");
    /** 기본 창 [U − 8, U + 4] — 날짜 13개(예전 쌍 키셋은 × 끝나지 않은 카테고리 2 = 쌍 26 문장). */
    private static final LocalDate FROM = LocalDate.of(2026, 10, 17);
    private static final LocalDate TO = LocalDate.of(2026, 10, 29);
    /** 끝나지 않은 카테고리 수 — 빈 창의 읽기 문장 수(카테고리마다 한 번). */
    private static final int CATEGORIES = 2;

    private final TaskQueryRepository repository = mock(TaskQueryRepository.class);
    private final TaskNotificationQueries queries = new TaskNotificationQueries(repository, TaskSettings.defaults());
    /** (카테고리, 마감일) → 그 카테고리·마감일의 행({@code id} 순) — 포트 가짜는 카테고리의 창을 {@code (마감일, id)} 순으로 이어 붙인다. */
    private final Map<List<Object>, List<DueCandidateRow>> table = new HashMap<>();
    private final List<String> reads = new ArrayList<>();

    @BeforeEach
    void keysetFake() {
        when(repository.dueCandidates(any(), any(), any(), any(), any(), anyInt())).thenAnswer(invocation -> {
            StatusCategory category = invocation.getArgument(0);
            LocalDate dueFrom = invocation.getArgument(1);
            LocalDate dueTo = invocation.getArgument(2);
            LocalDate afterDue = invocation.getArgument(3);
            UUID afterId = invocation.getArgument(4);
            int limit = invocation.getArgument(5);
            reads.add(category + " " + dueFrom + ".." + dueTo + (afterId == null ? "" : " > " + afterDue + "/" + afterId)
                    + " limit " + limit);
            return table.entrySet().stream().filter(entry -> entry.getKey().getFirst() == category)
                    .flatMap(entry -> entry.getValue().stream())
                    .filter(row -> !row.dueDate().isBefore(dueFrom) && !row.dueDate().isAfter(dueTo))
                    .sorted(Comparator.comparing(DueCandidateRow::dueDate).thenComparing(DueCandidateRow::taskId))
                    .filter(row -> afterId == null || row.dueDate().isAfter(afterDue)
                            || row.dueDate().equals(afterDue) && row.taskId().compareTo(afterId) > 0)
                    .limit(limit).toList();
        });
    }

    /**
     * 쌍 크기가 들쭉날쭉한 창(빈 쌍·1·3·7 — 두 카테고리, 창의 처음·가운데·끝 날짜)을 청크 5로 끝까지 읽으면 청크 5·5·5·2, 순서는 쌍 순서 →
     * {@code id}, 빠짐·중복 없음. 읽기 문장은 카테고리 2 + 꽉 찬 청크 3(다음 청크가 자리의 카테고리를 다시 읽는다) = 5(예전 쌍 키셋 29).
     */
    @Test
    void chunksFillAcrossPairsInPairOrderWithoutGapsOrRepeats() {
        List<UUID> expected = new ArrayList<>();
        expected.addAll(put(StatusCategory.NOT_STARTED, FROM.plusDays(1), 3));
        expected.addAll(put(StatusCategory.NOT_STARTED, FROM.plusDays(2), 1));
        expected.addAll(put(StatusCategory.NOT_STARTED, FROM.plusDays(5), 7));
        expected.addAll(put(StatusCategory.IN_PROGRESS, FROM, 2));
        expected.addAll(put(StatusCategory.IN_PROGRESS, TO, 4));

        List<DueCandidateChunk> chunks = readAll(5);

        assertThat(chunks).extracting(chunk -> chunk.candidates().size()).containsExactly(5, 5, 5, 2);
        assertThat(chunks.stream().flatMap(chunk -> chunk.candidates().stream()).map(DueCandidate::taskId).toList())
                .as("쌍 순서(카테고리 enum 순 → 마감일) → id, 빠짐·중복 없음").containsExactlyElementsOf(expected);
        assertThat(chunks.getFirst().next()).as("첫 청크의 자리 = 마지막 후보(NOT_STARTED, 날짜 5의 첫 행)")
                .isEqualTo(new DueCursor("NOT_STARTED", FROM.plusDays(5), expected.get(4)));
        assertThat(chunks.get(2).next()).isEqualTo(new DueCursor("IN_PROGRESS", TO, expected.get(14)));
        assertThat(reads).as("카테고리 2 + 꽉 찬 청크 3").hasSize(CATEGORIES + 3);
        assertThat(reads.getFirst()).isEqualTo("NOT_STARTED " + FROM + ".." + TO + " limit 5");
        assertThat(reads.getLast()).as("마지막 청크는 자리의 카테고리를 자리(마감일, id) 뒤부터 — 남은 수만큼만 청한다")
                .isEqualTo("IN_PROGRESS " + FROM + ".." + TO + " > " + TO + "/" + expected.get(14) + " limit 5");
    }

    /** 청크 크기 500 의 경계: 한 쌍에 정확히 500 → 청크 1(꽉 참) + 빈 청크로 끝, 501 → 500 + 1, 1,234 → 500·500·234. */
    @Test
    void chunkBoundariesAtFiveHundred() {
        put(StatusCategory.IN_PROGRESS, FROM.plusDays(9), 500);
        assertThat(readAll(500)).extracting(chunk -> chunk.candidates().size()).containsExactly(500, 0);
        assertThat(reads).as("꽉 찬 청크 뒤에 자리의 카테고리부터 끝까지 한 번 더 — 카테고리 2 + 1").hasSize(CATEGORIES + 1);

        table.clear();
        reads.clear();
        List<UUID> pair = put(StatusCategory.IN_PROGRESS, FROM.plusDays(9), 501);
        List<DueCandidateChunk> chunks = readAll(500);
        assertThat(chunks).extracting(chunk -> chunk.candidates().size()).containsExactly(500, 1);
        assertThat(chunks.get(1).candidates()).extracting(DueCandidate::taskId).containsExactly(pair.get(500));
        assertThat(reads).hasSize(CATEGORIES + 1);

        table.clear();
        reads.clear();
        List<UUID> big = put(StatusCategory.NOT_STARTED, FROM, 1_234);
        List<DueCandidateChunk> three = readAll(500);
        assertThat(three).extracting(chunk -> chunk.candidates().size()).containsExactly(500, 500, 234);
        assertThat(three.stream().flatMap(chunk -> chunk.candidates().stream()).map(DueCandidate::taskId).toList())
                .containsExactlyElementsOf(big);
        assertThat(reads).hasSize(CATEGORIES + 2);
    }

    /** 빈 창은 카테고리마다 한 문장 — 2(창의 날짜 수와 무관 — 예전 쌍 키셋은 카테고리 2 × 날짜 13 = 26). 자리는 없다(null). */
    @Test
    void anEmptyWindowReadsEachCategoryOnce() {
        DueCandidateChunk chunk = queries.dueCandidates(NOW, FROM, TO, null, 500);

        assertThat(chunk.candidates()).isEmpty();
        assertThat(chunk.next()).isNull();
        assertThat(reads).hasSize(CATEGORIES).doesNotHaveDuplicates();
    }

    /** 자리는 그 창의 끝나지 않은 카테고리·창 안의 날짜여야 한다 — 다른 창의 자리·DONE 은 거부(조용히 처음부터 읽지 않는다). */
    @Test
    void aCursorFromAnotherWindowIsRejected() {
        UUID task = UUID.randomUUID();
        assertThatThrownBy(() -> queries.dueCandidates(NOW, FROM, TO, new DueCursor("NOT_STARTED", TO.plusDays(1), task),
                500)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> queries.dueCandidates(NOW, FROM, TO, new DueCursor("DONE", FROM, task), 500))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(reads).isEmpty();
    }

    // ── 도움 ─────────────────────────────────────────────────────────────────────

    /** 창 끝까지 — 청크가 limit 보다 적으면 끝(DueReminderService 와 같은 규칙). 끝없이 돌지 않게 횟수를 묶는다. */
    private List<DueCandidateChunk> readAll(int limit) {
        List<DueCandidateChunk> chunks = new ArrayList<>();
        DueCursor after = null;
        for (int guard = 0; guard < 100; guard++) {
            DueCandidateChunk chunk = queries.dueCandidates(NOW, FROM, TO, after, limit);
            chunks.add(chunk);
            if (chunk.candidates().size() < limit) {
                return chunks;
            }
            after = chunk.next();
        }
        throw new AssertionError("청크가 끝나지 않는다 — 자리가 나아가지 않는다: " + after);
    }

    /** 그 쌍에 행 {@code count} 개 — {@code id} 순으로 돌려준다(그 쌍 안의 기대 순서). */
    private List<UUID> put(StatusCategory category, LocalDate dueDate, int count) {
        List<DueCandidateRow> rows = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            rows.add(new DueCandidateRow(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), dueDate, category,
                    "Asia/Seoul"));
        }
        rows.sort(Comparator.comparing(DueCandidateRow::taskId));
        table.put(List.of(category, dueDate), List.copyOf(rows));
        return rows.stream().map(DueCandidateRow::taskId).toList();
    }
}
