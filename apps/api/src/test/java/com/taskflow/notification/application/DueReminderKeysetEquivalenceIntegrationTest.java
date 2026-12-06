package com.taskflow.notification.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.notification.application.DueReminderService.DueReminderRun;
import com.taskflow.notification.domain.DueReminderPolicy;
import com.taskflow.shared.domain.IdGenerator;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.SqlStatementCounter;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TestApi;
import com.taskflow.task.application.TaskNotificationQueries;
import com.taskflow.task.application.TaskNotificationQueries.DueCandidate;
import com.taskflow.task.application.TaskNotificationQueries.DueCandidateChunk;
import com.taskflow.task.application.TaskNotificationQueries.DueCursor;
import com.taskflow.task.application.TaskSettings;
import java.sql.ResultSet;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;
import java.util.UUID;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 마감 후보 읽기를 (카테고리, 마감일) 쌍마다의 키셋(D-087 — 창의 날짜 13 × 카테고리 2 = 고정 26문장)에서 <b>카테고리별 {@code (due_date, id)}
 * 키셋</b>(P8-T08 ②)으로 바꾼 것의 동등성. 같은 경계 데이터에서 옛 쌍 모양의 문장(이 테스트 안에만 둔 기준 {@link #PAIR_SHAPE_SQL} — main
 * 에는 없다)으로 채운 청크와 task 공개 API({@link TaskNotificationQueries#dueCandidates})의 청크가 <b>청크마다 같은 후보·같은 순서·같은
 * 자리</b>이고, 마감 작업이 만드는 <b>알림 집합</b>이 그 기준 후보로 직접 계산한 집합(담당자 시간대의 오늘 — D-007·D-026a·D-073)과 같다.
 * 읽기 문장은 꽉 찬 청크 수 + 2 다(카테고리 2 — 창의 날짜 수와 무관, 실행의 청크 수 + 2 이하).
 *
 * <p>경계 데이터: 같은 마감일의 동점(청크 경계가 동점 한가운데·500 동점), 청크 크기의 정확한 배수(카테고리 끝·창 끝이 청크 끝 — 다음 호출은
 * 빈 청크), 빈 카테고리·빈 창, 그리고 후보가 아닌 행(DONE·CANCELLED·담당자 없음·보관된 Task·보관된 프로젝트의 Task·지운 Task·창 밖 마감일·
 * 마감일 없음)이 후보와 같은 날짜에 섞인다. 후보는 늦은 마감일부터 넣어 한 카테고리 안의 id 순서가 {@code (due_date, id)} 순서와 어긋난다
 * (청크 경계 뒤에 자리보다 id 가 작은 늦은 마감일 후보 — id 만 보는 키셋을 가른다, {@link #fill}). 담당자 둘 중 매니저는 로스앤젤레스
 * 시간대(실행 시각 03:00 UTC 에 오늘 = U − 1). 창은 DB 전체를
 * 보므로 테스트마다 다른 먼 미래의 해(2451~2454 — 다른 테스트가 쓰지 않는 해)를 쓴다.
 */
@Tag("P8-T08")
@Tag("D-087")
@Tag("ADR-012")
class DueReminderKeysetEquivalenceIntegrationTest extends IntegrationTest {

    /**
     * 옛 쌍 모양(D-087 — main {@code 32e923e} 의 {@code JdbcTaskQueryRepository.dueCandidates} 와 글자가 같다): 한 (카테고리, 마감일) 쌍을
     * {@code id} 순으로, 이어 읽기는 {@link #PAIR_CONTINUATION} 을 덧붙인다.
     */
    private static final String PAIR_SHAPE_SQL = """
            SELECT t.id, t.project_id, t.assignee_id, t.due_date, t.status_category, u.time_zone
              FROM tasks t FORCE INDEX (ix_tasks__archived_at_status_category_due_date)
              STRAIGHT_JOIN projects p FORCE INDEX (PRIMARY) ON p.id = t.project_id
              STRAIGHT_JOIN users u FORCE INDEX (PRIMARY) ON u.id = t.assignee_id
             WHERE t.archived_at IS NULL
               AND t.status_category = :category
               AND t.due_date = :dueDate
               AND t.assignee_id IS NOT NULL
               AND p.archived_at IS NULL
            """;
    private static final String PAIR_CONTINUATION = "   AND t.id > :afterId\n";
    private static final String PAIR_ORDER = """
             ORDER BY t.id
             LIMIT :limit
            """;
    private static final List<String> OPEN_CATEGORIES = List.of("NOT_STARTED", "IN_PROGRESS");
    private static final DateTimeFormatter SQL_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSSSSS");
    private static final String LOS_ANGELES = "America/Los_Angeles";
    /** 지연 알림 회수 창(일) — D-073(마감 후 7일 안). */
    private static final int OVERDUE_WINDOW_DAYS = 7;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    IdGenerator ids;

    @Autowired
    DueReminderService dueReminders;

    @Autowired
    TaskNotificationQueries taskQueries;

    @Autowired
    TaskSettings taskSettings;

    private ProjectWorld world;
    private UUID archivedProject;
    private final Map<UUID, Map<String, UUID>> statuses = new HashMap<>();
    /** 넣은 후보(보관되지 않은 프로젝트·Task, 끝나지 않음, 담당자 있음, 창 안의 마감일). */
    private final Set<UUID> candidates = new LinkedHashSet<>();
    private long position = 2_000_000_000L;
    private int sequence;

    @BeforeEach
    void setUp() {
        world = ProjectWorld.create(new TestApi(mockMvc), "nkeyset");
        archivedProject = UUID.fromString(ProjectWorld.createProject(world.manager1(), world.w1(), "nkeyset 보관 P2"));
        statuses.put(world.p1Id(), statuses(world.p1Id()));
        statuses.put(archivedProject, statuses(archivedProject));
        jdbc.sql("UPDATE users SET time_zone = :zone WHERE id = :id").param("zone", LOS_ANGELES)
                .param("id", world.manager1().id()).update();
        assertThat(taskSettings.dueSoonDays()).as("기본 컨텍스트 — 임박 3일(창 [U − 8, U + 4], 쌍 26)").isEqualTo(3);
    }

    /**
     * 두 카테고리 모두 동점 — 청크 5 에서 NOT_STARTED 20(= 5 × 4, 카테고리 끝이 청크 끝)·IN_PROGRESS 15(청크 경계가 7 동점과 8 동점의
     * 가운데), 합 35(= 5 × 7 = 7 × 5, 창 끝이 청크 끝). 청크 1(경계마다)·20(카테고리 끝만)·35·500(한 청크)도 같다.
     */
    @Test
    void tiesAndExactChunkMultiplesAcrossBothCategoriesGiveTheSameNotifications() throws Exception {
        LocalDate u = LocalDate.of(2451, 4, 15);
        fill(u, new int[] {5, 0, 10, 0, 0, 3, 0, 0, 2, 0, 0, 0, 0}, new int[] {0, 0, 0, 0, 0, 0, 7, 0, 0, 8, 0, 0, 0});
        noise(u);
        assertThat(candidates).hasSize(35);

        assertSameAsPairShape(u, 1, 5, 7, 20, 35, 500);
    }

    /** NOT_STARTED 가 비고 IN_PROGRESS 의 한 날짜에 500 동점 + 창 끝 1 — 청크 500(동점이 정확히 한 청크)·250·167(501 = 167 × 3). */
    @Test
    void anEmptyCategoryAndAFiveHundredTieGiveTheSameNotifications() throws Exception {
        LocalDate u = LocalDate.of(2452, 6, 1);
        fill(u, new int[13], new int[] {0, 0, 0, 0, 0, 0, 0, 0, 500, 0, 0, 0, 1});
        noise(u);
        assertThat(candidates).hasSize(501);

        assertSameAsPairShape(u, 500, 250, 167);
    }

    /** IN_PROGRESS 가 비고 NOT_STARTED 만(창의 처음·가운데·끝) — 청크 7·14 는 창 끝이 청크 끝, 3·1 은 동점 안의 경계. */
    @Test
    void theOtherCategoryEmptyGivesTheSameNotifications() throws Exception {
        LocalDate u = LocalDate.of(2453, 8, 20);
        fill(u, new int[] {1, 0, 0, 0, 6, 0, 0, 0, 0, 0, 0, 0, 7}, new int[13]);
        noise(u);
        assertThat(candidates).hasSize(14);

        assertSameAsPairShape(u, 1, 3, 7, 14, 500);
    }

    /** 후보 없는 창(후보가 아닌 행만) — 빈 청크 하나, 알림 없음, 읽기는 카테고리마다 한 문장. */
    @Test
    void anEmptyWindowGivesNoNotifications() throws Exception {
        LocalDate u = LocalDate.of(2454, 10, 5);
        noise(u);
        assertThat(candidates).isEmpty();

        assertSameAsPairShape(u, 1, 500);
    }

    // ── 확인 ────────────────────────────────────────────────────────────────────────

    /**
     * 청크 크기마다: 기준(옛 쌍 모양) 청크 = 공개 API 청크(후보 id 순서·자리), 마감 작업의 알림 집합 = 기준 후보로 계산한 집합, 읽기 문장 =
     * 꽉 찬 청크 + 2(공개 API 를 이어 읽을 때와 작업 한 번 모두). 문장 수는 모아서 본다(크기마다 실제 값을 출력한다).
     */
    private void assertSameAsPairShape(LocalDate u, int... chunkSizes) throws Exception {
        LocalDate from = DueReminderPolicy.candidateFrom(u);
        LocalDate to = DueReminderPolicy.candidateTo(u, taskSettings.dueSoonDays());
        Instant now = Instant.parse(u + "T03:00:00Z");
        SoftAssertions counts = new SoftAssertions();
        int crossingBoundaries = 0;
        for (int size : chunkSizes) {
            List<PairShapeChunk> oracle = pairShapeChunks(from, to, size);
            List<PairShapeRow> oracleRows = oracle.stream().flatMap(chunk -> chunk.rows().stream()).toList();
            assertThat(oracleRows).extracting(PairShapeRow::taskId).as("기준 — 넣은 후보 한 번씩")
                    .doesNotHaveDuplicates().containsExactlyInAnyOrderElementsOf(candidates);
            int full = (int) oracle.stream().filter(chunk -> chunk.rows().size() == size).count();
            int crossing = 0;
            for (int i = 0; i + 1 < oracle.size(); i++) {
                // 마지막이 아닌 기준 청크는 꽉 찼다 — 자리가 있다
                if (laterDueWithSmallerId(oracle.get(i).next()) > 0) {
                    crossing++;
                }
            }
            crossingBoundaries += crossing;

            SqlStatementCounter.Measured<List<DueCandidateChunk>> keyset = SqlStatementCounter.measure(
                    () -> keysetChunks(now, from, to, size));
            assertThat(keyset.result()).as("청크 %d — 청크 수", size).hasSameSizeAs(oracle);
            for (int i = 0; i < oracle.size(); i++) {
                assertThat(keyset.result().get(i).candidates()).extracting(DueCandidate::taskId)
                        .as("청크 %d 의 %d번째 — 후보·순서", size, i + 1)
                        .containsExactlyElementsOf(oracle.get(i).rows().stream().map(PairShapeRow::taskId).toList());
                assertThat(keyset.result().get(i).next()).as("청크 %d 의 %d번째 — 자리", size, i + 1)
                        .isEqualTo(oracle.get(i).next());
            }

            clearDueNotifications();
            SqlStatementCounter.Measured<DueReminderRun> measured = SqlStatementCounter.measure(
                    () -> dueReminders.run(now, size));
            DueReminderRun run = measured.result();
            Map<UUID, List<String>> expected = expectedKeys(oracleRows, now);
            assertThat(run.failedChunks()).isZero();
            assertThat(run.candidates()).isEqualTo(oracleRows.size());
            assertThat(run.chunks()).as("빈 청크는 세지 않는다").isEqualTo(oracleRows.isEmpty() ? 0
                    : (int) oracle.stream().filter(chunk -> !chunk.rows().isEmpty()).count());
            assertThat(notificationKeys()).as("청크 %d — 알림 집합 = 옛 쌍 모양의 후보로 계산한 집합", size)
                    .isEqualTo(expected);
            assertThat(run.created()).isEqualTo(expected.size());

            long apiReads = candidateReads(keyset);
            long jobReads = candidateReads(measured);
            System.out.printf("D-087 카테고리 키셋 · %s · 청크 %d: 후보 %d · 청크 %d(꽉 찬 %d) · 읽기 %d문장(공개 API) · %d문장(작업)"
                    + " · id 가 어긋난 경계 %d%n", u, size, oracleRows.size(), run.chunks(), full, apiReads, jobReads,
                    crossing);
            counts.assertThat(apiReads).as("청크 %d — 공개 API 읽기 = 꽉 찬 청크 %d + 2", size, full).isEqualTo(full + 2);
            counts.assertThat(jobReads).as("청크 %d — 작업 읽기 = 꽉 찬 청크 %d + 2", size, full).isEqualTo(full + 2);
            counts.assertThat(jobReads).as("청크 %d — 작업 읽기 ≤ 청크 %d + 2", size, run.chunks())
                    .isLessThanOrEqualTo(run.chunks() + 2L);
        }
        if (!candidates.isEmpty()) {
            assertThat(crossingBoundaries)
                    .as("경계 데이터 — 자리보다 id 가 작은 늦은 마감일 후보가 뒤에 남는 청크 경계가 있다(리뷰 R1, id 만 보는 키셋을 가른다)")
                    .isPositive();
        }
        counts.assertAll();
    }

    /**
     * 자리 뒤에 남은 같은 카테고리의 후보 중 마감일이 더 늦은데 id 가 자리보다 작은 것의 수(DB 의 id 순서로) — id 만으로 이어 읽으면
     * ({@code t.id > :afterId}) 빠뜨릴 후보다.
     */
    private long laterDueWithSmallerId(DueCursor cursor) {
        return jdbc.sql("""
                SELECT COUNT(*) FROM tasks
                 WHERE id IN (:candidates) AND status_category = :category AND due_date > :afterDue AND id < :afterId
                """)
                .param("candidates", List.copyOf(candidates))
                .param("category", cursor.statusCategory())
                .param("afterDue", cursor.dueDate())
                .param("afterId", cursor.lastTaskId())
                .query(Long.class)
                .single();
    }

    /** 공개 API 를 창 끝까지 — 청크가 limit 보다 적으면 끝(DueReminderService 와 같은 규칙). */
    private List<DueCandidateChunk> keysetChunks(Instant now, LocalDate from, LocalDate to, int limit) {
        List<DueCandidateChunk> chunks = new ArrayList<>();
        DueCursor after = null;
        for (int guard = 0; guard < 2_000; guard++) {
            DueCandidateChunk chunk = taskQueries.dueCandidates(now, from, to, after, limit);
            chunks.add(chunk);
            if (chunk.candidates().size() < limit) {
                return chunks;
            }
            after = chunk.next();
        }
        throw new AssertionError("청크가 끝나지 않는다 — 자리가 나아가지 않는다: " + after);
    }

    // ── 기준: 옛 쌍 모양(D-087) ─────────────────────────────────────────────────────────

    private record PairShapeRow(UUID taskId, LocalDate dueDate, String timeZone) {
    }

    private record PairShapeChunk(List<PairShapeRow> rows, DueCursor next) {
    }

    private List<PairShapeChunk> pairShapeChunks(LocalDate from, LocalDate to, int limit) {
        List<PairShapeChunk> chunks = new ArrayList<>();
        DueCursor after = null;
        for (int guard = 0; guard < 2_000; guard++) {
            PairShapeChunk chunk = pairShapeChunk(from, to, after, limit);
            chunks.add(chunk);
            if (chunk.rows().size() < limit) {
                return chunks;
            }
            after = chunk.next();
        }
        throw new AssertionError("기준 청크가 끝나지 않는다: " + after);
    }

    /** 옛 {@code TaskNotificationQueries.dueCandidates} 의 쌍 순회 그대로 — 쌍(카테고리 enum 순 × 마감일 오름차순)마다 남은 수만큼. */
    private PairShapeChunk pairShapeChunk(LocalDate from, LocalDate to, DueCursor after, int limit) {
        List<DueCursor> pairs = new ArrayList<>();
        for (String category : OPEN_CATEGORIES) {
            for (LocalDate day = from; !day.isAfter(to); day = day.plusDays(1)) {
                pairs.add(new DueCursor(category, day, new UUID(0, 0)));
            }
        }
        int start = after == null ? 0 : pairs.indexOf(new DueCursor(after.statusCategory(), after.dueDate(),
                new UUID(0, 0)));
        assertThat(start).as("기준의 자리는 창 안").isNotNegative();
        List<PairShapeRow> rows = new ArrayList<>();
        DueCursor next = null;
        for (int i = start; i < pairs.size() && rows.size() < limit; i++) {
            DueCursor pair = pairs.get(i);
            UUID afterTaskId = after != null && i == start ? after.lastTaskId() : null;
            List<PairShapeRow> read = jdbc.sql(PAIR_SHAPE_SQL + (afterTaskId == null ? "" : PAIR_CONTINUATION)
                    + PAIR_ORDER)
                    .param("category", pair.statusCategory())
                    .param("dueDate", pair.dueDate())
                    .param("afterId", afterTaskId)
                    .param("limit", limit - rows.size())
                    .query((rs, rowNum) -> new PairShapeRow(rs.getObject("id", UUID.class),
                            rs.getObject("due_date", LocalDate.class), rs.getString("time_zone")))
                    .list();
            rows.addAll(read);
            if (!read.isEmpty()) {
                next = new DueCursor(pair.statusCategory(), pair.dueDate(), read.getLast().taskId());
            }
        }
        return new PairShapeChunk(rows, next);
    }

    /**
     * 기준 후보마다 담당자 시간대의 오늘로: {@code 오늘 ≤ 마감 ≤ 오늘 + dueSoonDays} 면 {@code due_soon:<id>:<마감>},
     * {@code 오늘 − 7 ≤ 마감 ≤ 오늘 − 1} 이면 {@code overdue:<id>:<마감>}, 아니면 없음(D-026a·D-073).
     */
    private Map<UUID, List<String>> expectedKeys(List<PairShapeRow> rows, Instant now) {
        Map<UUID, List<String>> expected = new HashMap<>();
        for (PairShapeRow row : rows) {
            LocalDate today = LocalDate.ofInstant(now, ZoneId.of(row.timeZone()));
            LocalDate due = row.dueDate();
            if (!due.isBefore(today) && !due.isAfter(today.plusDays(taskSettings.dueSoonDays()))) {
                expected.put(row.taskId(), List.of("due_soon:" + row.taskId() + ":" + due));
            } else if (due.isBefore(today) && !due.isBefore(today.minusDays(OVERDUE_WINDOW_DAYS))) {
                expected.put(row.taskId(), List.of("overdue:" + row.taskId() + ":" + due));
            }
        }
        return expected;
    }

    // ── 픽스처 ─────────────────────────────────────────────────────────────────────

    /**
     * P1 의 창 [U − 8, U + 4] 날짜마다 그 수만큼 — 담당자는 MEMBER(서울)·MANAGER(로스앤젤레스)를 날짜마다 번갈아. 날짜는 <b>늦은 것부터</b>
     * 넣는다(리뷰 R1): UUIDv7 id 는 넣은 순서로 엄격히 커지므로({@code UuidV7Generator}) 한 카테고리 안에서 id 순서가 마감일 순서와
     * 반대다 — 늦은 마감일의 행일수록 id 가 작고, 같은 날짜의 동점끼리만 넣은 순서 = id 순서다. 그래서 카테고리 끝이 아닌 청크 경계마다
     * 자리보다 id 가 작은 늦은 마감일의 후보가 남아 있어, id 만으로 이어 읽는 문장({@code t.id > :afterId})이면 그 후보를 빠뜨리고 앞
     * 날짜의 후보를 다시 읽는다. 기준(쌍 모양)은 날짜마다 따로 읽으므로 넣은 순서와 무관하다. 다른 마감 테스트
     * ({@code DueReminderChunkingIntegrationTest} 등)는 날짜 오름차순 그대로라 두 방향을 모두 본다.
     */
    private void fill(LocalDate u, int[] notStarted, int[] inProgress) {
        for (int day = 12; day >= 0; day--) {
            LocalDate due = u.minusDays(8).plusDays(day);
            insert(world.p1Id(), "NOT_STARTED", due, day % 2 == 0 ? world.pmember1().id() : world.manager1().id(),
                    notStarted[day], false);
            insert(world.p1Id(), "IN_PROGRESS", due, day % 2 == 0 ? world.manager1().id() : world.pmember1().id(),
                    inProgress[day], false);
        }
    }

    /**
     * 후보가 아닌 행 — 후보와 같은 날짜(U − 6·U − 2·U)와 창의 바로 바깥(U − 9·U + 5)에: DONE·CANCELLED·담당자 없음·보관된 Task·지운 Task·
     * 마감일 없음·보관된 프로젝트(P2)의 끝나지 않은 Task(보조 인덱스의 같은 범위에 들어 있다가 조인에서 빠진다). 마지막에 P2 를 보관한다.
     */
    private void noise(LocalDate u) {
        UUID member = world.pmember1().id();
        UUID manager = world.manager1().id();
        insert(world.p1Id(), "DONE", u.minusDays(6), member, 3, false);
        insert(world.p1Id(), "CANCELLED", u, manager, 2, false);
        insert(world.p1Id(), "NOT_STARTED", u.minusDays(6), null, 2, false);
        insert(world.p1Id(), "IN_PROGRESS", u.minusDays(2), member, 2, true);
        insert(world.p1Id(), "NOT_STARTED", u.minusDays(6), manager, 2, true);
        candidates.removeAll(insert(world.p1Id(), "NOT_STARTED", u.minusDays(9), member, 2, false));
        candidates.removeAll(insert(world.p1Id(), "IN_PROGRESS", u.plusDays(5), manager, 2, false));
        insert(world.p1Id(), "NOT_STARTED", null, member, 2, false);
        List<UUID> deleted = insert(world.p1Id(), "IN_PROGRESS", u, member, 3, false);
        jdbc.sql("DELETE FROM tasks WHERE id IN (:ids)").param("ids", deleted).update();
        candidates.removeAll(deleted);
        candidates.removeAll(insert(archivedProject, "NOT_STARTED", u.minusDays(6), manager, 3, false));
        candidates.removeAll(insert(archivedProject, "IN_PROGRESS", u.minusDays(2), manager, 2, false));
        candidates.removeAll(insert(archivedProject, "IN_PROGRESS", u, manager, 2, false));
        jdbc.sql("UPDATE projects SET archived_at = :at WHERE id = :id")
                .param("at", LocalDateTime.of(2026, 10, 2, 0, 0)).param("id", archivedProject).update();
    }

    /**
     * 그 프로젝트·카테고리·마감일의 최상위 Task {@code count} 개(담당자 없음·마감일 없음 = null, {@code archived} 면 보관) — 앱이 만들 수
     * 있는 행: 같은 프로젝트의 활성 상태와 카테고리 사본, DONE 이면 완료 시각, 보관이면 보관한 사람, 만든 사람 = MANAGER. 넣은 ID 를 돌려준다.
     */
    private List<UUID> insert(UUID project, String category, LocalDate due, UUID assignee, int count,
            boolean archived) {
        List<UUID> inserted = new ArrayList<>();
        List<String> rows = new ArrayList<>();
        LocalDateTime base = LocalDateTime.of(2026, 10, 1, 0, 0);
        UUID manager = world.manager1().id();
        for (int i = 0; i < count; i++) {
            UUID id = ids.newId();
            String at = "'" + SQL_TIME.format(base.plusNanos(1_000L * sequence++)) + "'";
            position += 65_536L;
            rows.add("('%s', '%s', '%s', '%s', '키셋 %s %s', %s, %s, %d, %d, %s, '%s', %s, %s, %s, %s)".formatted(id, project,
                    statuses.get(project).get(category), category, category, due,
                    assignee == null ? "NULL" : "'" + assignee + "'", due == null ? "NULL" : "'" + due + "'", position, position,
                    category.equals("DONE") ? at : "NULL", manager, at, at, archived ? at : "NULL",
                    archived ? "'" + manager + "'" : "NULL"));
            inserted.add(id);
            if (OPEN_CATEGORIES.contains(category) && assignee != null && due != null && !archived) {
                // 창 밖 마감일·보관된 프로젝트는 부르는 쪽(noise)이 다시 뺀다
                candidates.add(id);
            }
        }
        if (!rows.isEmpty()) {
            StringJoiner values = new StringJoiner(", ");
            rows.forEach(values::add);
            jdbc.sql("""
                    INSERT INTO tasks (id, project_id, status_id, status_category, title, assignee_id, due_date, position,
                                       wbs_position, completed_at, created_by, created_at, updated_at, archived_at, archived_by)
                    VALUES\s""" + values).update();
        }
        return inserted;
    }

    private Map<String, UUID> statuses(UUID projectId) {
        Map<String, UUID> byCategory = new LinkedHashMap<>();
        jdbc.sql("SELECT id, category FROM workflow_statuses WHERE project_id = :p AND archived_at IS NULL ORDER BY position")
                .param("p", projectId)
                .query((rs, rowNum) -> Map.entry(rs.getString("category"), rs.getObject("id", UUID.class)))
                .list()
                .forEach(entry -> byCategory.putIfAbsent(entry.getKey(), entry.getValue()));
        return byCategory;
    }

    /** 이 테스트의 두 프로젝트 Task 에 생긴 마감 알림을 지운다 — 청크 크기마다 같은 데이터로 처음부터 다시 만든다. */
    private void clearDueNotifications() {
        jdbc.sql("""
                DELETE n FROM notifications n JOIN tasks t ON t.id = n.task_id
                 WHERE t.project_id IN (:projects) AND n.type IN ('TASK_DUE_SOON', 'TASK_OVERDUE')
                """).param("projects", List.of(world.p1Id(), archivedProject)).update();
    }

    /** 이 테스트의 두 프로젝트 Task 에 생긴 마감 알림의 키(Task 마다). */
    private Map<UUID, List<String>> notificationKeys() {
        Map<UUID, List<String>> keys = new HashMap<>();
        jdbc.sql("""
                SELECT n.task_id, n.dedupe_key FROM notifications n JOIN tasks t ON t.id = n.task_id
                 WHERE t.project_id IN (:projects) AND n.type IN ('TASK_DUE_SOON', 'TASK_OVERDUE')
                """)
                .param("projects", List.of(world.p1Id(), archivedProject))
                .query((ResultSet rs) -> {
                    keys.computeIfAbsent(rs.getObject("task_id", UUID.class), task -> new ArrayList<>())
                            .add(rs.getString("dedupe_key"));
                });
        return keys;
    }

    /** 후보 조회 문장 수(담당자 시간대를 읽는 문장 — 삽입·개수 문장은 빼고). */
    private static long candidateReads(SqlStatementCounter.Measured<?> measured) {
        return measured.statements().stream().filter(sql -> sql.contains("u.time_zone")).count();
    }
}
