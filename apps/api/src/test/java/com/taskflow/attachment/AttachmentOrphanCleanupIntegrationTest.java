package com.taskflow.attachment;

import static com.taskflow.support.api.AttachmentApi.uploadToTask;
import static com.taskflow.support.api.WikiFileApi.uploadToPage;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskflow.attachment.application.OrphanCleanupSettings;
import com.taskflow.attachment.application.OrphanFileCleanupService;
import com.taskflow.attachment.application.OrphanFileCleanupService.OrphanCleanupReport;
import com.taskflow.attachment.application.port.ActiveStorageKeys;
import com.taskflow.attachment.domain.StorageKeys;
import com.taskflow.attachment.infrastructure.persistence.JdbcAttachmentRepository;
import com.taskflow.attachment.infrastructure.scheduling.OrphanCleanupTrigger;
import com.taskflow.attachment.infrastructure.storage.LocalFileStorage;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.MariaDbTestContainer;
import com.taskflow.support.api.AttachmentApi;
import com.taskflow.support.api.AttachmentApi.Samples;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.WikiApi;
import com.taskflow.support.api.WikiFileApi;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.mariadb.MariaDBContainer;

/**
 * 고아 첨부 파일 정리 (P8-T22) — 실제 MariaDB 의 행(살아 있는 첨부·소프트 삭제된 첨부)과 실제 JDBC 어댑터({@link ActiveStorageKeys})로 본다.
 * 정리는 <b>이 테스트만의 임시 저장소</b>({@code @TempDir} — 통합 테스트 공용 저장소·{@code ./data/attachments} 가 아니다)에서 돌린다: 업로드로
 * 만든 행의 저장 키 자리에 파일을 놓고, 행이 없는 키의 파일·임시 파일도 놓는다. 로그에는 저장 키만 있고 원래 파일명(카나리)은 없다.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@ExtendWith(OutputCaptureExtension.class)
class AttachmentOrphanCleanupIntegrationTest extends IntegrationTest {

    private static final Instant NOW = Instant.parse("2026-11-13T03:30:00Z");
    private static final Instant OLD = NOW.minus(Duration.ofDays(2));
    private static final Duration GRACE = Duration.ofHours(24);
    /** 빈 표 브레이크용 버리는 DB(같은 Testcontainers 서버) — 공용 통합 DB 의 {@code attachments} 는 다른 테스트의 행이 있어 비울 수 없다. */
    private static final String BRAKE_DATABASE = "taskflow_orphan_brake_check";

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    ActiveStorageKeys activeStorageKeys;

    @Autowired
    OrphanCleanupSettings contextSettings;

    @Autowired
    OrphanFileCleanupService contextService;

    @Autowired
    ApplicationContext context;

    private ProjectWorld world;

    @BeforeAll
    void createWorld() {
        world = ProjectWorld.create(new TestApi(mockMvc), "att-orph");
    }

    /**
     * 살아 있는 첨부의 오래된 파일은 남고, 소프트 삭제된 첨부의 파일(D-079 의 지우기가 실패했거나 지우기 전에 종료된 경우)·행이 없는 키의 파일
     * (이동 ↔ 커밋 사이 종료 — D-076)·오래된 임시 파일은 지운다. 먼저 드라이런은 같은 3개를 보고만 한다. 로그에는 키만, 원래 파일명은 없다.
     */
    @Test
    void liveFilesStayAndFilesOfSoftDeletedOrMissingRowsGo(@TempDir Path temp, CapturedOutput output) throws IOException {
        String canary = "canary" + UUID.randomUUID().toString().substring(0, 8);
        Rows rows = rows(canary);
        LocalFileStorage storage = new LocalFileStorage(temp.resolve("store"));
        Path liveFile = place(storage, rows.live());
        Path softDeletedFile = place(storage, rows.softDeleted());
        Path noRowFile = place(storage, rows.missing());
        Path staging = touch(Files.write(storage.root().resolve(LocalFileStorage.STAGING_DIRECTORY)
                .resolve("upload-123456.part"), new byte[] {1}));

        OrphanCleanupReport preview = service(storage, true).run();
        assertThat(preview.wouldDelete()).isEqualTo(3);
        assertThat(preview.keptActive()).isEqualTo(1);
        assertThat(List.of(liveFile, softDeletedFile, noRowFile, staging)).allSatisfy(path -> assertThat(path).exists());

        OrphanCleanupReport report = service(storage, false).run();

        assertThat(liveFile).as("살아 있는 첨부의 파일").exists();
        assertThat(softDeletedFile).as("소프트 삭제된 행만 있는 키 — 고아").doesNotExist();
        assertThat(noRowFile).as("행이 없는 키 — 고아").doesNotExist();
        assertThat(staging).doesNotExist();
        assertThat(report).isEqualTo(new OrphanCleanupReport(false, false, false, NOW.minus(GRACE), 4, 1, 0, 3, 0, 0, 0, 0));
        assertThat(AttachmentApi.download(world.pmember1().browser(), rows.liveId()).expectOk().body())
                .as("공용 저장소의 살아 있는 첨부는 그대로 내려받힌다").isEqualTo(Samples.pdf());
        assertThat(output.getAll()).contains(rows.softDeleted()).contains(rows.missing())
                .contains("orphan-cleanup run: dryRun=true").contains("orphan-cleanup run: dryRun=false")
                .as("로그에 원래 파일명 없음").doesNotContain(canary);
    }

    /**
     * 위키 파일(카드 W7 — AC-366 · AC-W15, ADR-013 §3.8 ②): 같은 저장소·같은 키 모양이라 정리는 두 표({@code attachments} ∪ {@code wiki_files})를
     * 함께 본다. 정리를 켜고(트리거가 부르는 것과 같은 서비스 실행) 드라이런을 끈 실행에서 살아 있는 위키 파일·살아 있는 첨부의 오래된 파일은 남고,
     * 소프트 삭제된 위키 파일의 파일(지우기 실패로 남은 것)·행이 없는 키의 파일은 지운다. 가드: 어댑터의 {@code UNION} 을 빼면 살아 있는 위키 파일이
     * 고아로 지워져 빨갛다.
     */
    @Test
    @Tag("AC-366")
    void liveWikiFilesStayAndRealOrphansGoWhenTheCleanupRunsForReal(@TempDir Path temp) throws IOException {
        String canary = "wikicanary" + UUID.randomUUID().toString().substring(0, 8);
        Rows attachment = rows(canary);
        String page = WikiApi.createPage(world.pmember1(), world.w1(), "고아 정리 위키 " + canary);
        String liveWikiId = uploadToPage(world.pmember1(), page, canary + "-위키 그림.png", Samples.png());
        String goneWikiId = uploadToPage(world.pmember1(), page, canary + "-지운 위키.txt", Samples.text("지운 것"));
        WikiFileApi.delete(world.pmember1().browser(), goneWikiId).expectStatus(204);
        String liveWiki = wikiStorageKey(liveWikiId);
        String goneWiki = wikiStorageKey(goneWikiId);
        LocalFileStorage storage = new LocalFileStorage(temp.resolve("store"));
        Path liveWikiFile = place(storage, liveWiki);
        Path goneWikiFile = place(storage, goneWiki);
        Path liveAttachmentFile = place(storage, attachment.live());
        Path noRowFile = place(storage, attachment.missing());

        assertThat(activeStorageKeys.activeAmong(List.of(liveWiki, goneWiki, attachment.live(), attachment.missing())))
                .as("두 표의 활성 키").containsExactlyInAnyOrder(liveWiki, attachment.live());
        OrphanCleanupReport report = service(storage, false).run();

        assertThat(liveWikiFile).as("살아 있는 위키 파일").exists();
        assertThat(liveAttachmentFile).as("살아 있는 첨부").exists();
        assertThat(goneWikiFile).as("소프트 삭제된 위키 파일 — 고아").doesNotExist();
        assertThat(noRowFile).as("행이 없는 키 — 고아").doesNotExist();
        assertThat(report.dryRun()).isFalse();
        assertThat(report.keptActive()).isEqualTo(2);
        assertThat(report.deleted()).isEqualTo(2);
        assertThat(WikiFileApi.download(world.pmember1().browser(), liveWikiId).expectOk().body())
                .as("공용 저장소의 살아 있는 위키 파일은 그대로 내려받힌다").isEqualTo(Samples.png());
    }

    /** JDBC 어댑터: 활성 행이 있는 키만(소프트 삭제·행 없음은 빠진다), 쿼리 하나에 500개까지, 비어 있으면 묻지 않는다. */
    @Test
    void theAdapterReturnsOnlyKeysWithAnActiveRow() {
        Rows rows = rows("adapter" + UUID.randomUUID().toString().substring(0, 8));

        assertThat(activeStorageKeys.activeAmong(List.of(rows.live(), rows.softDeleted(), rows.missing())))
                .containsExactly(rows.live());
        assertThat(activeStorageKeys.activeAmong(List.of())).isEmpty();
        List<String> full = new ArrayList<>(List.of(rows.live()));
        while (full.size() < ActiveStorageKeys.MAX_BATCH) {
            full.add(StorageKeys.forAttachment(UUID.randomUUID()));
        }
        assertThat(activeStorageKeys.activeAmong(full)).as("500개 한 묶음").isEqualTo(Set.of(rows.live()));
        full.add(StorageKeys.forAttachment(UUID.randomUUID()));
        assertThatThrownBy(() -> activeStorageKeys.activeAmong(full)).isInstanceOf(IllegalArgumentException.class);
    }

    /** 행 500개를 넘는 고아 — 여러 묶음의 실제 쿼리로 살아 있는 키 하나만 남기고 모두 지운다. */
    @Test
    void manyOrphansAcrossBatchesAreCheckedAgainstTheDatabase(@TempDir Path temp) throws IOException {
        Rows rows = rows("batch" + UUID.randomUUID().toString().substring(0, 8));
        LocalFileStorage storage = new LocalFileStorage(temp.resolve("store"));
        Path liveFile = place(storage, rows.live());
        List<Path> orphans = new ArrayList<>();
        for (int i = 0; i < 1100; i++) {
            orphans.add(place(storage, StorageKeys.forAttachment(UUID.randomUUID())));
        }
        orphans.add(place(storage, rows.softDeleted()));

        OrphanCleanupReport report = new OrphanFileCleanupService(storage, activeStorageKeys,
                new OrphanCleanupSettings(false, GRACE, 5000), Clock.fixed(NOW, ZoneOffset.UTC)).run();

        assertThat(report.deleted()).isEqualTo(1101);
        assertThat(report.keptActive()).isEqualTo(1);
        assertThat(liveFile).exists();
        assertThat(orphans).allSatisfy(path -> assertThat(path).doesNotExist());
    }

    /**
     * 빈 표 브레이크(P8-FIX-B8 — T22 리뷰 R1)를 실제 MariaDB 로: 처음부터 마이그레이션한 버리는 DB 의 빈 {@code attachments} 에 JDBC 어댑터는
     * "행 없음"이라 답하고, 드라이런이 아닌 실행도 오래된 고아 저장 파일·임시 파일을 지우지 않고 보고만 한다. 소프트 삭제된 행 하나(그 고아의
     * 키 — 활성 행은 아니다)를 넣으면 "행 있음"이 되고 같은 실행이 둘 다 지운다. 공용 통합 DB 에는 행이 있다(대조).
     */
    @Test
    void theAdapterAnswersOnTheRealTableAndTheBrakeHoldsUntilASoftDeletedRowExists(@TempDir Path temp)
            throws IOException, SQLException {
        rows("brake" + UUID.randomUUID().toString().substring(0, 8));
        assertThat(activeStorageKeys.hasAnyRow()).as("공용 통합 DB — 행이 있다").isTrue();
        MariaDBContainer container = MariaDbTestContainer.started();
        try (Connection root = DriverManager.getConnection(MariaDbTestContainer.serverUrl(), "root", container.getPassword());
                Statement admin = root.createStatement()) {
            admin.execute("DROP DATABASE IF EXISTS " + BRAKE_DATABASE);
            admin.execute("CREATE DATABASE " + BRAKE_DATABASE + " CHARACTER SET utf8mb4 COLLATE utf8mb4_uca1400_ai_ci");
            admin.execute("GRANT ALL PRIVILEGES ON " + BRAKE_DATABASE + ".* TO '" + container.getUsername() + "'@'%'");
            try {
                String url = MariaDbTestContainer.serverUrlWithoutOptions() + BRAKE_DATABASE
                        + "?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true&preserveInstants=true&"
                        + MariaDbTestContainer.DRIVER_SAFETY_OPTIONS;
                Flyway.configure().dataSource(url, container.getUsername(), container.getPassword())
                        .locations("classpath:db/migration").load().migrate();
                JdbcAttachmentRepository adapter = new JdbcAttachmentRepository(JdbcClient.create(
                        new DriverManagerDataSource(url, container.getUsername(), container.getPassword())));
                LocalFileStorage storage = new LocalFileStorage(temp.resolve("store"));
                String orphanKey = StorageKeys.forAttachment(UUID.randomUUID());
                Path orphan = place(storage, orphanKey);
                Path staging = touch(Files.write(storage.root().resolve(LocalFileStorage.STAGING_DIRECTORY)
                        .resolve("upload-777.part"), new byte[] {1}));

                assertThat(adapter.hasAnyRow()).as("빈 표").isFalse();
                OrphanCleanupReport refused = service(storage, adapter, false).run();

                assertThat(orphan).as("빈 표 — 지우지 않는다").exists();
                assertThat(staging).exists();
                assertThat(refused).isEqualTo(new OrphanCleanupReport(false, true, false, NOW.minus(GRACE), 2, 0, 0, 0, 2, 0, 0, 0));

                admin.execute("SET FOREIGN_KEY_CHECKS = 0"); // 이 버리는 DB 의 행 하나만 — 작업·사용자 행 없이
                // 위키 파일 행만 있어도 "행 있음"이다(카드 W7 — AC-366): hasAnyRow 가 wiki_files 를 센다. 확인한 뒤 지워 빈 표로 되돌린다
                admin.executeUpdate("INSERT INTO " + BRAKE_DATABASE + ".wiki_files (id, workspace_id, page_id, uploaded_by,"
                        + " file_name, storage_key, content_type, size_bytes, sha256, deleted_at, deleted_by, created_at)"
                        + " VALUES (UUID(), UUID(), UUID(), UUID(), 'wiki.txt', '" + StorageKeys.forAttachment(UUID.randomUUID())
                        + "', 'text/plain', 1, UNHEX(SHA2('wiki', 256)), NULL, NULL, '2026-10-01 00:00:00')");
                assertThat(adapter.hasAnyRow()).as("위키 파일 행 하나만").isTrue();
                admin.executeUpdate("DELETE FROM " + BRAKE_DATABASE + ".wiki_files");
                assertThat(adapter.hasAnyRow()).as("다시 빈 표").isFalse();
                admin.executeUpdate("INSERT INTO " + BRAKE_DATABASE + ".attachments (id, task_id, comment_id, uploaded_by,"
                        + " file_name, storage_key, content_type, size_bytes, sha256, deleted_at, deleted_by, created_at)"
                        + " VALUES (UUID(), UUID(), NULL, UUID(), 'gone.txt', '" + orphanKey + "', 'text/plain', 1,"
                        + " UNHEX(SHA2('gone', 256)), '2026-11-01 00:00:00', UUID(), '2026-10-01 00:00:00')");
                admin.execute("SET FOREIGN_KEY_CHECKS = 1");

                assertThat(adapter.hasAnyRow()).as("소프트 삭제된 행 하나").isTrue();
                assertThat(adapter.activeAmong(List.of(orphanKey))).as("활성 행은 아니다").isEmpty();
                OrphanCleanupReport report = service(storage, adapter, false).run();

                assertThat(orphan).doesNotExist();
                assertThat(staging).doesNotExist();
                assertThat(report).isEqualTo(new OrphanCleanupReport(false, false, false, NOW.minus(GRACE), 2, 0, 0, 2, 0, 0, 0, 0));
            } finally {
                admin.execute("DROP DATABASE IF EXISTS " + BRAKE_DATABASE);
            }
        }
    }

    /**
     * 실제 컨텍스트의 정리 서비스는 안전한 기본값으로 만들어진다 — 드라이런·24시간·500(Queen 승인). 트리거는 없다(기본 꺼짐 — 통합 테스트가
     * 따로 끄지 않아도). 여기서 돌리지는 않는다(공용 저장소).
     */
    @Test
    void theApplicationContextBuildsTheServiceWithTheSafeDefaultsAndNoTrigger() {
        assertThat(contextService).isNotNull();
        assertThat(context.getBeansOfType(OrphanCleanupTrigger.class)).isEmpty();
        assertThat(contextSettings).isEqualTo(OrphanCleanupSettings.defaults());
        assertThat(contextSettings.dryRun()).isTrue();
    }

    // ── 픽스처 ─────────────────────────────────────────────────────────────────────

    /** 살아 있는 첨부·소프트 삭제된 첨부(API 로 올리고 지운다 — 원래 파일명에 카나리), 행이 없는 키. */
    private Rows rows(String canary) {
        String task = TaskApi.createTask(world.manager1(), world.p1(), "고아 정리 " + canary);
        String live = uploadToTask(world.pmember1(), task, canary + "-살아 있는 보고서.pdf", Samples.pdf());
        String gone = uploadToTask(world.pmember1(), task, canary + "-지운 메모.txt", Samples.text("지운 것"));
        AttachmentApi.delete(world.pmember1().browser(), gone).expectStatus(204);
        return new Rows(live, storageKey(live), storageKey(gone), StorageKeys.forAttachment(UUID.randomUUID()));
    }

    private record Rows(String liveId, String live, String softDeleted, String missing) {
    }

    private OrphanFileCleanupService service(LocalFileStorage storage, boolean dryRun) {
        return service(storage, activeStorageKeys, dryRun);
    }

    private static OrphanFileCleanupService service(LocalFileStorage storage, ActiveStorageKeys keys, boolean dryRun) {
        return new OrphanFileCleanupService(storage, keys, new OrphanCleanupSettings(dryRun, GRACE, 500),
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static Path place(LocalFileStorage storage, String key) throws IOException {
        Path path = storage.root().resolve(key);
        Files.createDirectories(path.getParent());
        return touch(Files.write(path, new byte[] {1, 2, 3}));
    }

    private static Path touch(Path path) throws IOException {
        Files.setLastModifiedTime(path, FileTime.from(OLD));
        return path;
    }

    private String wikiStorageKey(String wikiFileId) {
        return jdbc.sql("SELECT storage_key FROM wiki_files WHERE id = ?").param(UUID.fromString(wikiFileId))
                .query(String.class).single();
    }

    private String storageKey(String attachmentId) {
        return jdbc.sql("SELECT storage_key FROM attachments WHERE id = ?").param(attachmentId).query(String.class)
                .single();
    }
}
