package com.taskflow.task.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.shared.domain.IdGenerator;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TestApi;
import com.taskflow.task.application.port.TaskQueryRepository;
import com.taskflow.task.application.port.TaskQueryRepository.DueCandidateRow;
import com.taskflow.workflow.domain.StatusCategory;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 마감 후보의 카테고리별 {@code (due_date, id)} 키셋 문장(P8-T08 ②, D-087 — {@link JdbcTaskQueryRepository#dueCandidatesSql})의 계획: 처음
 * 읽기·이어 읽기 모두 {@code tasks} 를 후보 인덱스의 범위로 맨 앞에서 읽고(정렬·임시 표 없음 — 인덱스 순서가 곧 {@code (due_date, id)}),
 * 프로젝트·사용자는 기본 키 한 행씩(eq_ref). 이어 읽기는 같은 마감일 동점 한가운데의 자리에서 범위가 시작한다 — 자리 앞의 행을 읽고 버리지
 * 않는다({@code ANALYZE} 의 실제 읽은 행 수). 계획은 힌트({@code FORCE INDEX}·{@code STRAIGHT_JOIN})로 고정돼 있어 공용 테스트 DB 의
 * 통계와 무관하다. 창은 다른 테스트가 쓰지 않는 먼 미래의 해(2455)다.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Tag("P8-T08")
@Tag("D-087")
class DueCandidateKeysetPlanIntegrationTest extends IntegrationTest {

    private static final String CANDIDATE_INDEX = "ix_tasks__archived_at_status_category_due_date";
    private static final DateTimeFormatter SQL_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSSSSS");
    private static final LocalDate DUE = LocalDate.of(2455, 2, 10);
    private static final LocalDate FROM = DUE.minusDays(8);
    private static final LocalDate TO = DUE.plusDays(4);
    private static final int TIE = 300;
    private static final int LIMIT = 10;
    private static final Pattern TASKS_R_ROWS = Pattern.compile(
            "\"table_name\":\\s*\"t\"[^}]*?\"r_rows\":\\s*([0-9.]+)", Pattern.DOTALL);

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    IdGenerator ids;

    @Autowired
    TaskQueryRepository repository;

    private ProjectWorld world;
    private Map<String, UUID> statuses;
    private long position = 3_000_000_000L;
    private int sequence;

    /**
     * 데이터는 한 번만 — 두 테스트가 같은 창을 본다(테스트마다 넣으면 다른 테스트의 동점이 같은 범위에 섞인다). 다음 마감일(DUE + 1)의
     * 5건을 <b>먼저</b> 넣는다(리뷰 R1): UUIDv7 id 가 동점 300 의 어느 id 보다 작아서, 동점 끝의 자리 뒤를 id 만으로 이어 읽으면
     * ({@code t.id > :afterId}) 그 5건을 빠뜨린다 — {@code (due_date, id)} 키셋만 다음 마감일로 넘어간다.
     */
    @BeforeAll
    void setUp() {
        world = ProjectWorld.create(new TestApi(mockMvc), "nkplan");
        statuses = statuses(world.p1Id());
        insert("NOT_STARTED", DUE.plusDays(1), 5);
        insert("NOT_STARTED", DUE.minusDays(1), 5);
        insert("NOT_STARTED", DUE, TIE);
        insert("IN_PROGRESS", DUE, 5);
    }

    @Test
    void bothShapesReadTheCandidateIndexRangeInKeyOrderWithoutSortingAndJoinByPrimaryKey() {
        for (boolean continuing : List.of(false, true)) {
            List<Map<String, Object>> plan = jdbc.sql("EXPLAIN " + JdbcTaskQueryRepository.dueCandidatesSql(continuing))
                    .param("category", "NOT_STARTED").param("dueFrom", FROM).param("dueTo", TO)
                    .param("afterDue", DUE).param("afterId", new UUID(0, 0)).param("limit", LIMIT)
                    .query().listOfRows();
            System.out.println("D-087 카테고리 키셋 계획(" + (continuing ? "이어 읽기" : "처음") + "): " + plan);
            assertThat(plan).extracting(row -> row.get("table")).as("맨 앞 tasks → projects → users")
                    .containsExactly("t", "p", "u");
            assertThat(plan.get(0)).as("후보 인덱스의 범위").containsEntry("key", CANDIDATE_INDEX)
                    .containsEntry("type", "range");
            assertThat(String.valueOf(plan.get(0).get("Extra"))).as("정렬·임시 표 없음")
                    .doesNotContain("filesort").doesNotContain("temporary");
            for (Map<String, Object> joined : plan.subList(1, 3)) {
                assertThat(joined).as("기본 키 한 행씩").containsEntry("type", "eq_ref").containsEntry("key", "PRIMARY");
                assertThat(String.valueOf(joined.get("Extra"))).doesNotContain("join buffer");
            }
        }
    }

    @Test
    void theContinuationStartsAtTheCursorInsideATieAndReadsOnlyThePage() {
        List<UUID> tie = jdbc.sql("""
                SELECT id FROM tasks WHERE project_id = :p AND status_category = 'NOT_STARTED' AND due_date = :due ORDER BY id
                """).param("p", world.p1Id()).param("due", DUE).query(UUID.class).list();
        assertThat(tie).hasSize(TIE);
        UUID cursor = tie.get(199);

        List<DueCandidateRow> page = repository.dueCandidates(StatusCategory.NOT_STARTED, FROM, TO, DUE, cursor, LIMIT);
        assertThat(page).extracting(DueCandidateRow::taskId).as("동점의 자리 다음 10건 — (due_date, id) 순")
                .containsExactlyElementsOf(tie.subList(200, 200 + LIMIT));
        List<DueCandidateRow> tail = repository.dueCandidates(StatusCategory.NOT_STARTED, FROM, TO, DUE,
                tie.getLast(), LIMIT);
        assertThat(tail).extracting(DueCandidateRow::dueDate).as("동점 끝의 자리 → 다음 마감일").containsOnly(DUE.plusDays(1));
        assertThat(tail).as("다음 마감일 5건 전부 — id 가 자리보다 작아도").hasSize(5);

        double continuing = tasksRowsRead(true, cursor);
        double start = tasksRowsRead(false, null);
        System.out.printf("D-087 카테고리 키셋 실제 읽은 tasks 행: 처음 %.0f · 동점 %d 의 200번째 뒤 %.0f (limit %d)%n", start, TIE,
                continuing, LIMIT);
        assertThat(continuing).as("자리 앞의 동점 200행을 읽고 버리지 않는다").isLessThanOrEqualTo(LIMIT + 1);
        assertThat(start).isLessThanOrEqualTo(LIMIT + 1);
    }

    /** {@code ANALYZE FORMAT=JSON} 으로 실제로 실행해 {@code tasks} 에서 읽은 행 수({@code r_rows}). */
    private double tasksRowsRead(boolean continuing, UUID cursor) {
        String json = jdbc.sql("ANALYZE FORMAT=JSON " + JdbcTaskQueryRepository.dueCandidatesSql(continuing))
                .param("category", "NOT_STARTED").param("dueFrom", FROM).param("dueTo", TO)
                .param("afterDue", continuing ? DUE : null).param("afterId", cursor).param("limit", LIMIT)
                .query(String.class).single();
        Matcher matcher = TASKS_R_ROWS.matcher(json);
        assertThat(matcher.find()).as("ANALYZE 의 tasks r_rows: %s", json).isTrue();
        return Double.parseDouble(matcher.group(1));
    }

    private void insert(String category, LocalDate due, int count) {
        List<String> rows = new ArrayList<>();
        LocalDateTime base = LocalDateTime.of(2026, 10, 1, 0, 0);
        UUID manager = world.manager1().id();
        for (int i = 0; i < count; i++) {
            String at = "'" + SQL_TIME.format(base.plusNanos(1_000L * sequence++)) + "'";
            position += 65_536L;
            rows.add("('%s', '%s', '%s', '%s', '계획 %s %s', '%s', '%s', %d, %d, NULL, '%s', %s, %s)".formatted(ids.newId(),
                    world.p1Id(), statuses.get(category), category, category, due, world.pmember1().id(), due, position, position,
                    manager, at, at));
        }
        StringJoiner values = new StringJoiner(", ");
        rows.forEach(values::add);
        jdbc.sql("""
                INSERT INTO tasks (id, project_id, status_id, status_category, title, assignee_id, due_date, position,
                                   wbs_position, completed_at, created_by, created_at, updated_at)
                VALUES\s""" + values).update();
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
}
