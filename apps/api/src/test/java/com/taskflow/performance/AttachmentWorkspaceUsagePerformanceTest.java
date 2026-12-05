package com.taskflow.performance;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.attachment.application.port.AttachmentRepository;
import com.taskflow.attachment.domain.StorageKeys;
import com.taskflow.shared.domain.IdGenerator;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.WikiApi;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 워크스페이스 첨부 용량의 합 쿼리(D-092, P8-T02 F3·AC4 — {@code JdbcAttachmentRepository#sumActiveSizeByWorkspace}) — 계획(EXPLAIN·
 * ANALYZE)과 시간을 현실적인 크기에서 기록한다: 대상 워크스페이스 = 프로젝트 3·Task 60·첨부 행 5,000(삭제 1,000 포함),
 * 다른 워크스페이스(잡음) = Task 10·첨부 행 2,000 — 그리고 큰 데이터 점 하나(프로젝트 10·Task 500·첨부 행 50,000, 삭제 10,000 —
 * 리뷰 R3, {@code attachment-workspace-usage-50k.txt}). 첨부 행은 SQL 로 바로 넣는다(파일 없이 — 합은 파일을 읽지 않는다). 기록은
 * {@code build/reports/performance/attachment-workspace-usage.txt}. 게이트 아님({@code @Tag("performance")} — {@code ./gradlew perfTest}).
 * 단언은 합의 정확성과 "첨부 표를 처음부터 끝까지 훑지 않는다"뿐 — 시간은 기록이다.
 */
@Tag("performance")
class AttachmentWorkspaceUsagePerformanceTest extends IntegrationTest {

    private static final String SUM_SQL = """
            SELECT COALESCE(SUM(a.size_bytes), 0)
              FROM projects p
              JOIN tasks t ON t.project_id = p.id
              JOIN attachments a ON a.task_id = t.id
             WHERE p.workspace_id = ?
               AND a.deleted_at IS NULL""";

    /** {@code JdbcAttachmentRepository#sumActiveSizeByWorkspace} 의 W7 SQL(첨부 합 + 위키 파일 합) — 워크스페이스 자리표시자 둘. */
    private static final String WIKI_SUM_SQL = """
            SELECT (SELECT COALESCE(SUM(a.size_bytes), 0)
                      FROM projects p
                      JOIN tasks t ON t.project_id = p.id
                      JOIN attachments a ON a.task_id = t.id
                     WHERE p.workspace_id = ?
                       AND a.deleted_at IS NULL)
                 + (SELECT COALESCE(SUM(f.size_bytes), 0)
                      FROM wiki_files f
                     WHERE f.workspace_id = ?
                       AND f.deleted_at IS NULL)""";

    private static final int WARMUP = 10;
    private static final int RUNS = 100;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    DataSource dataSource;

    @Autowired
    IdGenerator ids;

    @Autowired
    AttachmentRepository attachments;

    @Test
    void sumOfActiveBytesAtAFewThousandRows() throws Exception {
        record("perf-quota", 3, 20, 5_000, 1_000, "attachment-workspace-usage.txt");
    }

    /**
     * 큰 데이터 점(P8-T02 리뷰 R3): 프로젝트 10·Task 500·첨부 행 50,000(삭제 10,000 포함 — Task 하나에 활성 80, 개수 상한 100 안).
     * 다음 단계(덮는 인덱스 또는 사용량 표)를 언제 해야 하는지 정하는 기록이다.
     */
    @Test
    void sumOfActiveBytesAtFiftyThousandRows() throws Exception {
        record("perf-quota50k", 10, 50, 50_000, 10_000, "attachment-workspace-usage-50k.txt");
    }

    /**
     * 위키 파일이 더해진 공유 할당량 합(W7 R2 → W14): {@code sumActiveSizeByWorkspace} 는 W7 부터 {@code wiki_files} 의 합을 더하고
     * 워크스페이스 FOR UPDATE 잠금 아래에서 돈다. 대상 워크스페이스 = 위키 페이지 40·위키 파일 행 150,000(삭제 30,000)·첨부 행 1,000,
     * 다른 워크스페이스(잡음) = 위키 파일 행 20,000. 저장소의 실제 SQL(두 부분합) 그대로 계획과 시간을 기록한다
     * ({@code attachment-workspace-usage-wiki150k.txt}). 단언은 합의 정확성뿐 — 계획과 시간은 기록이다.
     */
    @Test
    void sumWithWikiFilesAtOneHundredFiftyThousandRows() throws Exception {
        ProjectWorld world = ProjectWorld.create(new TestApi(mockMvc), "perf-wiki150k");
        List<String> tasks = new ArrayList<>();
        for (int t = 0; t < 10; t++) {
            tasks.add(TaskApi.createTask(world.manager1(), world.p1(), "perf " + t));
        }
        List<String> pages = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            pages.add(WikiApi.createPage(world.manager1(), world.w1(), "perf page " + i));
        }
        String noisePage = WikiApi.createPage(world.outsider(), world.w2(), "noise page");
        long expected = insertRows(tasks, world.manager1().id(), 1_000, 0)
                + insertWikiFiles(world.w1(), pages, world.manager1().id(), 150_000, 30_000);
        insertWikiFiles(world.w2(), List.of(noisePage), world.outsider().id(), 20_000, 0);
        execute("ANALYZE TABLE projects, tasks, attachments, wiki_files");

        UUID workspaceId = world.w1Id();
        assertThat(attachments.sumActiveSizeByWorkspace(workspaceId)).isEqualTo(expected);
        List<String> explain = rows("EXPLAIN " + WIKI_SUM_SQL, workspaceId, workspaceId);
        List<String> analyze = rows("ANALYZE " + WIKI_SUM_SQL, workspaceId, workspaceId);
        for (int i = 0; i < WARMUP; i++) {
            attachments.sumActiveSizeByWorkspace(workspaceId);
        }
        long[] nanos = new long[RUNS];
        for (int i = 0; i < RUNS; i++) {
            long started = System.nanoTime();
            attachments.sumActiveSizeByWorkspace(workspaceId);
            nanos[i] = System.nanoTime() - started;
        }
        Arrays.sort(nanos);
        List<String> report = new ArrayList<>();
        report.add("shared quota sum with wiki files — wiki_files: target 150000 (30000 deleted) on 40 pages, noise 20000;"
                + " attachments: target 1000 on 10 tasks");
        report.add("sum(active bytes) = " + expected);
        report.add(String.format("timing ms (JdbcClient call, %d runs after %d warm-up): median %.3f, p95 %.3f, max %.3f",
                RUNS, WARMUP, nanos[RUNS / 2] / 1e6, nanos[(int) (RUNS * 0.95) - 1] / 1e6, nanos[RUNS - 1] / 1e6));
        report.add("EXPLAIN:");
        report.addAll(explain);
        report.add("ANALYZE:");
        report.addAll(analyze);
        String text = String.join(System.lineSeparator(), report) + System.lineSeparator();
        System.out.println(text);
        write("attachment-workspace-usage-wiki150k.txt", text);

        // 계획은 단언하지 않는다: 대상 워크스페이스가 위키 파일 행의 88 % 를 가진 이 분포에서 MariaDB 는 (workspace_id, page_id, created_at)
        // 인덱스 대신 표 전체 훑기를 고른다(2026-12-05 실측 — 그 편이 싸다). 기록하는 것은 시간이고, 덮는 인덱스
        // (workspace_id, deleted_at, size_bytes)가 필요한지는 이 기록으로 정한다(ADR-013 §3.3).
        assertThat(explain).as("계획을 기록했다").anyMatch(row -> row.contains("table=f "));
    }

    /** {@code total} 개의 위키 파일 행(그중 {@code deleted} 는 삭제됨)을 페이지들에 고르게 넣고, 살아 있는 행의 바이트 합을 돌려준다. */
    private long insertWikiFiles(String workspaceId, List<String> pageIds, UUID uploader, int total, int deleted)
            throws SQLException {
        long active = 0;
        String now = "2026-12-05 00:00:00.000000";
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try (PreparedStatement insert = connection.prepareStatement("""
                    INSERT INTO wiki_files (id, workspace_id, page_id, uploaded_by, file_name, storage_key, content_type,
                                            size_bytes, sha256, deleted_at, deleted_by, created_at)
                    VALUES (?, ?, ?, ?, 'perf.txt', ?, 'text/plain', ?, ?, ?, ?, ?)""")) {
                for (int i = 0; i < total; i++) {
                    UUID id = ids.newId();
                    long size = 1_000 + (i % 89) * 10_000L;
                    boolean isDeleted = i < deleted;
                    insert.setString(1, id.toString());
                    insert.setString(2, workspaceId);
                    insert.setString(3, pageIds.get(i % pageIds.size()));
                    insert.setString(4, uploader.toString());
                    insert.setString(5, "perf-wiki/" + id);
                    insert.setLong(6, size);
                    insert.setBytes(7, new byte[32]);
                    insert.setString(8, isDeleted ? now : null);
                    insert.setString(9, isDeleted ? uploader.toString() : null);
                    insert.setString(10, now);
                    insert.addBatch();
                    if (i % 5_000 == 4_999) {
                        insert.executeBatch();
                    }
                    if (!isDeleted) {
                        active += size;
                    }
                }
                insert.executeBatch();
            }
            connection.commit();
        }
        return active;
    }

    /**
     * 대상 워크스페이스(프로젝트 {@code projects}·프로젝트마다 Task {@code tasksPerProject}·첨부 행 {@code rows}, 그중 {@code deleted}
     * 삭제) + 다른 워크스페이스(Task 10·첨부 행 2,000)를 만들고 합 쿼리의 계획과 시간을 기록한다.
     */
    private void record(String prefix, int projects, int tasksPerProject, int rows, int deleted, String reportName)
            throws Exception {
        ProjectWorld world = ProjectWorld.create(new TestApi(mockMvc), prefix);
        List<String> tasks = new ArrayList<>();
        for (int p = 0; p < projects; p++) {
            String project = p == 0 ? world.p1() : ProjectWorld.createProject(world.manager1(), world.w1(), "perf P" + p);
            for (int t = 0; t < tasksPerProject; t++) {
                tasks.add(TaskApi.createTask(world.manager1(), project, "perf " + p + "-" + t));
            }
        }
        String noiseProject = ProjectWorld.createProject(world.outsider(), world.w2(), "perf noise");
        List<String> noiseTasks = new ArrayList<>();
        for (int t = 0; t < 10; t++) {
            noiseTasks.add(TaskApi.createTask(world.outsider(), noiseProject, "noise " + t));
        }
        long expected = insertRows(tasks, world.manager1().id(), rows, deleted);
        insertRows(noiseTasks, world.outsider().id(), 2_000, 0);
        execute("ANALYZE TABLE projects, tasks, attachments");

        UUID workspaceId = world.w1Id();
        assertThat(attachments.sumActiveSizeByWorkspace(workspaceId)).isEqualTo(expected);
        List<String> explain = rows("EXPLAIN " + SUM_SQL, workspaceId);
        List<String> analyze = rows("ANALYZE " + SUM_SQL, workspaceId);
        for (int i = 0; i < WARMUP; i++) {
            attachments.sumActiveSizeByWorkspace(workspaceId);
        }
        long[] nanos = new long[RUNS];
        for (int i = 0; i < RUNS; i++) {
            long started = System.nanoTime();
            attachments.sumActiveSizeByWorkspace(workspaceId);
            nanos[i] = System.nanoTime() - started;
        }
        Arrays.sort(nanos);

        List<String> report = new ArrayList<>();
        report.add(String.format("attachment workspace usage sum — rows: target %d (%d deleted), noise 2000; tasks %d + 10",
                rows, deleted, tasks.size()));
        report.add("sum(active bytes) = " + expected);
        report.add(String.format("timing ms (JdbcClient call, %d runs after %d warm-up): median %.3f, p95 %.3f, max %.3f",
                RUNS, WARMUP, nanos[RUNS / 2] / 1e6, nanos[(int) (RUNS * 0.95) - 1] / 1e6, nanos[RUNS - 1] / 1e6));
        report.add("EXPLAIN:");
        report.addAll(explain);
        report.add("ANALYZE:");
        report.addAll(analyze);
        String text = String.join(System.lineSeparator(), report) + System.lineSeparator();
        System.out.println(text);
        write(reportName, text);

        assertThat(explain).as("첨부 표를 처음부터 끝까지 훑지 않는다")
                .noneMatch(row -> row.contains("table=a ") && row.contains("type=ALL "));
    }

    /** {@code total} 행(그중 {@code deleted} 는 삭제됨)을 Task 들에 고르게 넣고, 삭제되지 않은 행의 바이트 합을 돌려준다. */
    private long insertRows(List<String> taskIds, UUID uploader, int total, int deleted) throws SQLException {
        long active = 0;
        String now = "2026-11-18 00:00:00.000000"; // 픽스처 시각(UTC 문자열 — 시간대 변환 없음)
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try (PreparedStatement insert = connection.prepareStatement("""
                    INSERT INTO attachments (id, task_id, comment_id, uploaded_by, file_name, storage_key, content_type,
                                             size_bytes, sha256, deleted_at, deleted_by, created_at)
                    VALUES (?, ?, NULL, ?, 'perf.txt', ?, 'text/plain', ?, ?, ?, ?, ?)""")) {
                for (int i = 0; i < total; i++) {
                    UUID id = ids.newId();
                    long size = 1_000 + (i % 97) * 10_000L;
                    boolean isDeleted = i < deleted;
                    insert.setString(1, id.toString());
                    insert.setString(2, taskIds.get(i % taskIds.size()));
                    insert.setString(3, uploader.toString());
                    insert.setString(4, StorageKeys.forAttachment(id));
                    insert.setLong(5, size);
                    insert.setBytes(6, new byte[32]);
                    insert.setString(7, isDeleted ? now : null);
                    insert.setString(8, isDeleted ? uploader.toString() : null);
                    insert.setString(9, now);
                    insert.addBatch();
                    if (!isDeleted) {
                        active += size;
                    }
                }
                insert.executeBatch();
            }
            connection.commit();
        }
        return active;
    }

    private void execute(String sql) throws SQLException {
        try (Connection connection = dataSource.getConnection();
                PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.execute();
        }
    }

    /** 한 문장의 결과 행을 "열=값 " 줄로. */
    private List<String> rows(String sql, UUID... workspaceIds) throws SQLException {
        List<String> lines = new ArrayList<>();
        try (Connection connection = dataSource.getConnection();
                PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < workspaceIds.length; i++) {
                statement.setString(i + 1, workspaceIds[i].toString());
            }
            try (ResultSet resultSet = statement.executeQuery()) {
                ResultSetMetaData meta = resultSet.getMetaData();
                while (resultSet.next()) {
                    StringBuilder line = new StringBuilder();
                    for (int c = 1; c <= meta.getColumnCount(); c++) {
                        line.append(meta.getColumnLabel(c)).append('=').append(resultSet.getString(c)).append(' ');
                    }
                    lines.add(line.toString());
                }
            }
        }
        return lines;
    }

    private static void write(String name, String text) throws IOException {
        String dir = System.getProperty("taskflow.perf.report-dir");
        if (dir == null) {
            return;
        }
        Path file = Path.of(dir, name);
        Files.createDirectories(file.getParent());
        Files.writeString(file, text, StandardCharsets.UTF_8);
    }
}
