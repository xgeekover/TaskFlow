package com.taskflow.notification.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.notification.application.DueReminderService.DueReminderRun;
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
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 마감 작업의 청크 경계 (P6-S-02 — 후보를 끝나지 않은 카테고리마다 {@code (마감일, id)} 키셋으로 읽는다, ADR-012 §3.6·P8-T08 ②). 바꾼
 * 것은 읽는 방법뿐이라
 * <b>만드는 알림 집합은 같아야 한다</b> — 후보는 한 번씩만(마감일·카테고리·청크 경계에서 빠짐·중복 없음), 알림의 유형·dedupe 키는 담당자의 오늘로
 * 정한 규칙 그대로(테스트가 직접 계산한 기대값과 비교), 같은 시각 두 번째 실행은 새 알림 0.
 *
 * <p>Given 의 대량 Task 는 SQL 로 넣는다 — 앱이 만들 수 있는 행만(같은 프로젝트의 활성 상태와 그 카테고리 사본, 담당자 = 프로젝트 구성원
 * MEMBER·MANAGER, DONE 이면 완료 시각 — {@code TaskViewLimitIntegrationTest} 와 같은 방식, DI-4). 후보 창은 DB 전체 Task 를 보므로 테스트마다
 * 다른 먼 미래의 해(2440~2445)를 쓴다(그 창에는 그 테스트의 Task 만 있다 — {@code DueReminderServiceIntegrationTest} 와 같은 방식). 담당자는
 * 가입 기본 시간대(서울)이고 실행 시각은 그날 03:00 UTC(서울 12:00)라 담당자의 오늘 = UTC 날짜 U.
 *
 * <p>읽기 문장 수도 본다(E-19 처럼 결정적 — 창의 Task 수·날짜 수와 무관): 카테고리 수 2(빈 카테고리도 한 문장) + 꽉 찬 청크 수(다음
 * 청크가 자리의 카테고리를 한 번 더 읽는다). 예전 (카테고리, 마감일) 쌍 키셋(D-087)은 쌍 26 + 꽉 찬 청크였다.
 */
@Tag("P6-S-02")
@Tag("ADR-012")
class DueReminderChunkingIntegrationTest extends IntegrationTest {

    private static final DateTimeFormatter SQL_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSSSSS");
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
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
    private Map<String, UUID> statuses;
    /** 넣은 Task → 마감일(기대값 계산용). */
    private final Map<UUID, LocalDate> dueDates = new LinkedHashMap<>();
    private long position = 1_000_000_000L;
    private int sequence;

    @BeforeEach
    void setUp() {
        world = ProjectWorld.create(new TestApi(mockMvc), "nchunk");
        statuses = statuses(world.p1Id());
        assertThat(taskSettings.dueSoonDays()).as("기본 컨텍스트 — 임박 3일(창 [U − 8, U + 4], 쌍 26)").isEqualTo(3);
    }

    /**
     * 한 쌍의 청크 경계 — 정확히 500(꽉 찬 청크 하나, 다음 호출은 빈 청크), 501(500 + 1), 1,234(500·500·234). 후보는 한 번씩, 알림은 Task 마다
     * 하나(유형·키 = 기대값), 같은 시각 다시 돌면 새 알림 0.
     */
    @ParameterizedTest
    @CsvSource({
            "500, 2440, NOT_STARTED, 1, 1, 3",
            "501, 2441, NOT_STARTED, 1, 2, 3",
            "1234, 2442, IN_PROGRESS, -3, 3, 4"})
    void chunkBoundariesInsideOnePair(int size, int year, String category, int offset, int chunks, int reads)
            throws Exception {
        LocalDate u = LocalDate.of(year, 3, 10);
        insert(category, u.plusDays(offset), world.pmember1().id(), size);
        Instant now = Instant.parse(u + "T03:00:00Z");

        SqlStatementCounter.Measured<DueReminderRun> first = SqlStatementCounter.measure(() -> dueReminders.run(now));

        DueReminderRun run = first.result();
        assertThat(run.failedChunks()).isZero();
        assertThat(run.chunks()).as("청크 = ceil(%d / 500)", size).isEqualTo(chunks);
        assertThat(run.candidates()).as("후보는 한 번씩").isEqualTo(size);
        assertThat(run.created()).isEqualTo(size);
        assertThat(candidateReads(first)).as("읽기 문장 = 카테고리 2 + 꽉 찬 청크").isEqualTo(reads);
        assertThat(notificationKeys()).isEqualTo(expectedKeys(now));

        DueReminderRun again = dueReminders.run(now);
        assertThat(again.created()).as("같은 시각 두 번째 실행").isZero();
        assertThat(again.candidates()).isEqualTo(size);
        assertThat(again.failedChunks()).isZero();
    }

    /**
     * 여러 쌍(두 카테고리 × 창의 여러 날짜, 빈 쌍 섞임) — 청크 경계가 쌍 가운데(499 뒤), 다른 쌍 가운데(오늘 마감 500), 한 쌍(진행 중·오늘
     * 마감 600)이 두 경계를 품는 자리에 온다. 같은 날짜에 1,100건(두 카테고리). 창 안의 DONE·CANCELLED·담당자 없음은 후보가 아니다. 창의 양
     * 끝(U − 8 — 회수 창 밖, U + 4 — 임박 창 밖)은 후보지만 알림이 없다.
     */
    @Test
    void manyPairsAcrossBothCategoriesNeitherSkipNorRepeatAtPairOrChunkBoundaries() throws Exception {
        LocalDate u = LocalDate.of(2443, 5, 20);
        int[] notStarted = {3, 0, 499, 1, 0, 250, 0, 2, 500, 0, 7, 1, 30};
        int[] inProgress = {0, 1, 0, 0, 120, 0, 0, 0, 600, 5, 0, 2, 0};
        int candidates = fill(u, notStarted, inProgress);
        insert("DONE", u, world.pmember1().id(), 4);
        insert("CANCELLED", u.minusDays(1), world.pmember1().id(), 4);
        insert("NOT_STARTED", u.plusDays(1), null, 4);
        Instant now = Instant.parse(u + "T03:00:00Z");
        assertThat(candidates).isEqualTo(2_021);

        SqlStatementCounter.Measured<DueReminderRun> first = SqlStatementCounter.measure(() -> dueReminders.run(now));

        DueReminderRun run = first.result();
        assertThat(run.failedChunks()).isZero();
        assertThat(run.candidates()).as("후보는 한 번씩 — 쌍·청크 경계에서 빠짐·중복 없음").isEqualTo(candidates);
        assertThat(run.chunks()).isEqualTo(5);
        assertThat(run.created()).as("U − 8 의 3건·U + 4 의 30건은 알림 없음").isEqualTo(candidates - 33);
        assertThat(candidateReads(first)).as("카테고리 2 + 꽉 찬 청크 4").isEqualTo(6);
        assertThat(notificationKeys()).as("후보가 아닌 DONE·CANCELLED·담당자 없음에는 알림이 없다").isEqualTo(expectedKeys(now));

        DueReminderRun again = dueReminders.run(now);
        assertThat(again.created()).isZero();
        assertThat(again.candidates()).isEqualTo(candidates);
    }

    /**
     * 작은 청크(7)로 모든 종류의 경계를 — 쌍 크기 1·6·7·8·13·14·15, 청크가 쌍 끝에서 정확히 끝나는 자리(누적 7·14·35·49), 두 카테고리의
     * 창 양 끝 쌍. 청크마다 트랜잭션이 따로인 것은 {@code DueReminderServiceIntegrationTest#eachChunkIsItsOwnTransaction} 이 본다.
     */
    @Test
    void smallChunksCrossEveryKindOfBoundary() throws Exception {
        LocalDate u = LocalDate.of(2444, 7, 12);
        int[] notStarted = {0, 1, 6, 7, 8, 0, 13, 14, 15, 0, 0, 1, 0};
        int[] inProgress = {7, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 7};
        int candidates = fill(u, notStarted, inProgress);
        Instant now = Instant.parse(u + "T03:00:00Z");

        SqlStatementCounter.Measured<DueReminderRun> first = SqlStatementCounter.measure(() -> dueReminders.run(now, 7));

        DueReminderRun run = first.result();
        assertThat(run.failedChunks()).isZero();
        assertThat(run.candidates()).isEqualTo(candidates).isEqualTo(79);
        assertThat(run.chunks()).as("ceil(79 / 7)").isEqualTo(12);
        assertThat(run.created()).as("진행 중 U − 8·U + 4 의 14건은 알림 없음").isEqualTo(65);
        assertThat(candidateReads(first)).as("카테고리 2 + 꽉 찬 청크 11").isEqualTo(13);
        assertThat(notificationKeys()).isEqualTo(expectedKeys(now));
        assertThat(dueReminders.run(now, 7).created()).isZero();
    }

    /**
     * task 의 공개 API 그대로 — 청크를 이어 읽으면 쌍 순서(NOT_STARTED → IN_PROGRESS, 그 안에서 마감일 오름차순) → 쌍 안의 {@code id} 순으로
     * 모든 후보가 한 번씩 나오고, 각 청크의 자리는 그 청크의 마지막 후보다. 쌍 안의 기대 순서는 DB 의 {@code id} 순서({@code ORDER BY id}).
     */
    @Test
    void chunksFollowPairOrderThenIdAndResumeFromTheirCursor() {
        LocalDate u = LocalDate.of(2445, 9, 3);
        List<UUID> expected = new ArrayList<>();
        expected.addAll(byId(insert("NOT_STARTED", u.minusDays(8), world.pmember1().id(), 3)));
        expected.addAll(byId(insert("NOT_STARTED", u, world.manager1().id(), 9)));
        expected.addAll(byId(insert("IN_PROGRESS", u.minusDays(8), world.manager1().id(), 2)));
        expected.addAll(byId(insert("IN_PROGRESS", u.plusDays(4), world.pmember1().id(), 8)));
        Instant now = Instant.parse(u + "T03:00:00Z");

        List<DueCandidateChunk> chunks = new ArrayList<>();
        DueCursor after = null;
        for (int guard = 0; guard < 10; guard++) {
            DueCandidateChunk chunk = taskQueries.dueCandidates(now, u.minusDays(8), u.plusDays(4), after, 7);
            chunks.add(chunk);
            if (chunk.candidates().size() < 7) {
                break;
            }
            after = chunk.next();
        }

        assertThat(chunks).extracting(chunk -> chunk.candidates().size()).containsExactly(7, 7, 7, 1);
        assertThat(chunks.stream().flatMap(chunk -> chunk.candidates().stream()).map(DueCandidate::taskId).toList())
                .as("쌍 순서 → id, 한 번씩").containsExactlyElementsOf(expected);
        for (DueCandidateChunk chunk : chunks) {
            DueCandidate last = chunk.candidates().getLast();
            assertThat(chunk.next().lastTaskId()).isEqualTo(last.taskId());
            assertThat(chunk.next().dueDate()).isEqualTo(last.dueDate());
        }
        assertThat(chunks.get(1).next()).as("둘째 청크는 IN_PROGRESS U − 8 의 둘째(마지막) 행에서 끝난다")
                .isEqualTo(new DueCursor("IN_PROGRESS", u.minusDays(8), expected.get(13)));
    }

    // ── 픽스처 ─────────────────────────────────────────────────────────────────────

    /** 창 [U − 8, U + 4] 의 날짜마다 그 수만큼 — 담당자는 MEMBER·MANAGER 를 번갈아. 넣은 후보 수를 돌려준다. */
    private int fill(LocalDate u, int[] notStarted, int[] inProgress) {
        int total = 0;
        for (int day = 0; day < 13; day++) {
            LocalDate due = u.minusDays(8).plusDays(day);
            insert("NOT_STARTED", due, day % 2 == 0 ? world.pmember1().id() : world.manager1().id(), notStarted[day]);
            insert("IN_PROGRESS", due, day % 2 == 0 ? world.manager1().id() : world.pmember1().id(), inProgress[day]);
            total += notStarted[day] + inProgress[day];
        }
        return total;
    }

    /**
     * 그 카테고리·마감일의 보관되지 않은 최상위 Task {@code count} 개(담당자 없음 = null) — 앱이 만들 수 있는 행: 같은 프로젝트의 활성 상태와
     * 카테고리 사본, DONE 이면 완료 시각, 만든 사람 = MANAGER. 넣은 ID(넣은 순서)를 돌려준다.
     */
    private List<UUID> insert(String category, LocalDate due, UUID assignee, int count) {
        List<UUID> inserted = new ArrayList<>();
        List<String> rows = new ArrayList<>();
        LocalDateTime base = LocalDateTime.of(2026, 10, 1, 0, 0);
        for (int i = 0; i < count; i++) {
            UUID id = ids.newId();
            String at = "'" + SQL_TIME.format(base.plusNanos(1_000L * sequence++)) + "'";
            position += 65_536L;
            rows.add("('%s', '%s', '%s', '%s', '청크 %s %s', %s, '%s', %d, %d, %s, '%s', %s, %s)".formatted(id, world.p1Id(),
                    statuses.get(category), category, category, due, assignee == null ? "NULL" : "'" + assignee + "'", due,
                    position, position, category.equals("DONE") ? at : "NULL", world.manager1().id(), at, at));
            inserted.add(id);
            if (assignee != null && (category.equals("NOT_STARTED") || category.equals("IN_PROGRESS"))) {
                dueDates.put(id, due);
            }
        }
        for (int from = 0; from < rows.size(); from += 500) {
            StringJoiner values = new StringJoiner(", ");
            rows.subList(from, Math.min(from + 500, rows.size())).forEach(values::add);
            jdbc.sql("""
                    INSERT INTO tasks (id, project_id, status_id, status_category, title, assignee_id, due_date, position,
                                       wbs_position, completed_at, created_by, created_at, updated_at)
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

    /** 그 ID 들의 DB {@code id} 순서(쌍 안의 기대 순서 — 키셋 {@code id > ?} 와 같은 비교). */
    private List<UUID> byId(List<UUID> taskIds) {
        return jdbc.sql("SELECT id FROM tasks WHERE id IN (:ids) ORDER BY id").param("ids", taskIds)
                .query((rs, rowNum) -> rs.getObject("id", UUID.class)).list();
    }

    // ── 확인 ────────────────────────────────────────────────────────────────────────

    /**
     * 기대 알림 — 넣은 후보(끝나지 않음·담당자 있음)마다 서울 담당자의 오늘로: {@code 오늘 ≤ 마감 ≤ 오늘 + dueSoonDays} 면
     * {@code due_soon:<id>:<마감>}, {@code 오늘 − 7 ≤ 마감 ≤ 오늘 − 1} 이면 {@code overdue:<id>:<마감>}, 아니면 없음(D-026a·D-073).
     */
    private Map<UUID, List<String>> expectedKeys(Instant now) {
        LocalDate today = LocalDate.ofInstant(now, SEOUL);
        Map<UUID, List<String>> expected = new HashMap<>();
        dueDates.forEach((task, due) -> {
            if (!due.isBefore(today) && !due.isAfter(today.plusDays(taskSettings.dueSoonDays()))) {
                expected.put(task, List.of("due_soon:" + task + ":" + due));
            } else if (due.isBefore(today) && !due.isBefore(today.minusDays(OVERDUE_WINDOW_DAYS))) {
                expected.put(task, List.of("overdue:" + task + ":" + due));
            }
        });
        return expected;
    }

    /** 이 테스트 프로젝트의 Task 에 생긴 마감 알림의 키(Task 마다). */
    private Map<UUID, List<String>> notificationKeys() {
        Map<UUID, List<String>> keys = new HashMap<>();
        jdbc.sql("""
                SELECT n.task_id, n.dedupe_key FROM notifications n JOIN tasks t ON t.id = n.task_id
                 WHERE t.project_id = :p AND n.type IN ('TASK_DUE_SOON', 'TASK_OVERDUE')
                """)
                .param("p", world.p1Id())
                .query((ResultSet rs) -> {
                    keys.computeIfAbsent(rs.getObject("task_id", UUID.class), task -> new ArrayList<>())
                            .add(rs.getString("dedupe_key"));
                });
        return keys;
    }

    /** 실행이 보낸 후보 조회 문장 수(담당자 시간대를 읽는 문장 — 삽입·개수 문장은 빼고). */
    private static long candidateReads(SqlStatementCounter.Measured<?> measured) {
        return measured.statements().stream().filter(sql -> sql.contains("u.time_zone")).count();
    }
}
