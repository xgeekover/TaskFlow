package com.taskflow.attachment.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.taskflow.attachment.application.OrphanFileCleanupService.OrphanCleanupReport;
import com.taskflow.attachment.application.port.ActiveStorageKeys;
import com.taskflow.attachment.domain.StorageKeys;
import com.taskflow.attachment.infrastructure.storage.LocalFileStorage;
import java.io.IOException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * 고아 첨부 파일 정리 (P8-T22) — 실제 로컬 파일 시스템 어댑터(임시 디렉터리만 — 실제 저장소·{@code ./data/attachments} 를 쓰지 않는다)와 활성
 * 키의 메모리 가짜. 파일마다 이름 → 유예 시간 → 활성 행 → 상한 → 드라이런/지우기 순서와 그 결과(디스크·보고·로그)를 본다. 실제 DB 의 행
 * (소프트 삭제 포함)·원래 파일명 카나리는 {@code AttachmentOrphanCleanupIntegrationTest}.
 *
 * <p>가드(AC2): 서비스의 유예 시간 검사를 빼면 {@link #aYoungOrphanIsKept} 가, 활성 행 검사를 빼면 {@link #theFileOfALiveAttachmentIsKept}
 * 가 빨강이다(작업자가 깨뜨려 확인 — 진행 메모).
 */
@ExtendWith(OutputCaptureExtension.class)
class OrphanFileCleanupServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-13T03:30:00Z");
    private static final Duration GRACE = Duration.ofHours(24);
    private static final Instant OLD = NOW.minus(GRACE).minusSeconds(1);
    private static final Instant YOUNG = NOW.minus(GRACE).plusSeconds(1);

    @TempDir
    Path temp;

    private final FakeActiveKeys activeKeys = new FakeActiveKeys();

    @Test
    void theFileOfALiveAttachmentIsKept() throws IOException {
        LocalFileStorage storage = storage();
        String oldLive = stored(storage, OLD);
        String youngLive = stored(storage, YOUNG);
        activeKeys.active.add(oldLive);
        activeKeys.active.add(youngLive);

        OrphanCleanupReport report = service(storage, deleting(500)).run();

        assertThat(file(storage, oldLive)).as("오래됐어도 활성 행이 있으면 남는다").exists();
        assertThat(file(storage, youngLive)).exists();
        assertThat(report.keptActive()).isEqualTo(1);
        assertThat(report.keptYoung()).isEqualTo(1);
        assertThat(report.deleted()).isZero();
        assertThat(activeKeys.batches).as("유예 안의 파일은 묻지 않는다").containsExactly(List.of(oldLive));
    }

    /** 유예 시간 안(기준 시각과 같음 포함)의 고아는 지우지도, 지울 것으로 보고하지도 않는다 — 진행 중인 업로드일 수 있다. 행도 묻지 않는다. */
    @Test
    void aYoungOrphanIsKept() throws IOException {
        LocalFileStorage storage = storage();
        String young = stored(storage, YOUNG);
        String edge = stored(storage, NOW.minus(GRACE));
        Path youngStaging = staged(storage, "upload-41.part", YOUNG);

        OrphanCleanupReport deleting = service(storage, deleting(500)).run();
        OrphanCleanupReport dryRun = service(storage, dryRun(500)).run();

        assertThat(file(storage, young)).exists();
        assertThat(file(storage, edge)).exists();
        assertThat(youngStaging).exists();
        for (OrphanCleanupReport report : List.of(deleting, dryRun)) {
            assertThat(report.keptYoung()).isEqualTo(3);
            assertThat(report.deleted() + report.wouldDelete() + report.skipped() + report.deferred()).isZero();
        }
        assertThat(activeKeys.batches).isEmpty();
    }

    /** 활성 행이 없는(행 없음·소프트 삭제만 — 활성 키 조회에서 빠진다) 오래된 저장 파일과 오래된 임시 파일은 지운다. 로그에는 키만. */
    @Test
    void oldOrphansAndOldStagingFilesAreDeleted(CapturedOutput output) throws IOException {
        LocalFileStorage storage = storage();
        String noRow = stored(storage, OLD);
        String softDeletedOnly = stored(storage, OLD.minus(Duration.ofDays(30)));
        String live = stored(storage, OLD);
        activeKeys.active.add(live);
        Path oldStaging = staged(storage, "upload-1234567890123.part", OLD);
        Path youngStaging = staged(storage, "upload-99.part", YOUNG);

        OrphanCleanupReport report = service(storage, deleting(500)).run();

        assertThat(file(storage, noRow)).doesNotExist();
        assertThat(file(storage, softDeletedOnly)).doesNotExist();
        assertThat(oldStaging).doesNotExist();
        assertThat(file(storage, live)).exists();
        assertThat(youngStaging).exists();
        assertThat(report).isEqualTo(new OrphanCleanupReport(false, false, false, NOW.minus(GRACE), 5, 1, 1, 3, 0, 0, 0, 0));
        assertThat(output.getAll()).contains("orphan-cleanup: deleted storage key " + noRow)
                .contains("orphan-cleanup: deleted storage key " + softDeletedOnly)
                .contains("orphan-cleanup: deleted staging file upload-1234567890123.part")
                .contains("orphan-cleanup run: dryRun=false").contains("deleted=3")
                .doesNotContain(live);
    }

    @Test
    void aDryRunDeletesNothingAndReportsWhatItWouldDelete(CapturedOutput output) throws IOException {
        LocalFileStorage storage = storage();
        String orphan = stored(storage, OLD);
        String live = stored(storage, OLD);
        activeKeys.active.add(live);
        Path oldStaging = staged(storage, "upload-7.part", OLD);

        OrphanCleanupReport report = service(storage, dryRun(500)).run();

        assertThat(file(storage, orphan)).exists();
        assertThat(file(storage, live)).exists();
        assertThat(oldStaging).exists();
        assertThat(report.dryRun()).isTrue();
        assertThat(report.wouldDelete()).isEqualTo(2);
        assertThat(report.deleted()).isZero();
        assertThat(report.keptActive()).isEqualTo(1);
        assertThat(output.getAll()).contains("orphan-cleanup: would delete storage key " + orphan + " (dry run)")
                .contains("orphan-cleanup: would delete staging file upload-7.part (dry run)")
                .contains("dryRun=true").contains("wouldDelete=2").doesNotContain("orphan-cleanup: deleted");
        assertThat(OrphanCleanupSettings.defaults().dryRun()).as("기본값은 드라이런").isTrue();
    }

    /** 상한 N 에서 멈춘다 — N 개만 손대고 나머지는 세서 미룬다(드라이런도 같은 상한). 다음 실행이 나머지를 가져간다. */
    @Test
    void theCapStopsAtNAndReportsTheRest() throws IOException {
        LocalFileStorage storage = storage();
        List<String> orphans = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            orphans.add(stored(storage, OLD));
        }
        activeKeys.softDeleted.add(key()); // 표에 행이 있다 — 빈 표 브레이크(P8-FIX-B8)가 걸리지 않게

        OrphanCleanupReport preview = service(storage, dryRun(2)).run();
        OrphanCleanupReport first = service(storage, deleting(2)).run();

        assertThat(preview.wouldDelete()).isEqualTo(2);
        assertThat(preview.deferred()).isEqualTo(3);
        assertThat(first.deleted()).isEqualTo(2);
        assertThat(first.deferred()).isEqualTo(3);
        assertThat(orphans.stream().filter(key -> Files.exists(file(storage, key)))).hasSize(3);

        OrphanCleanupReport second = service(storage, deleting(2)).run();
        OrphanCleanupReport third = service(storage, deleting(2)).run();
        assertThat(second.deleted()).isEqualTo(2);
        assertThat(second.deferred()).isEqualTo(1);
        assertThat(third.deleted()).isEqualTo(1);
        assertThat(third.deferred()).isZero();
        assertThat(orphans.stream().filter(key -> Files.exists(file(storage, key)))).isEmpty();
    }

    /**
     * 루트 안의 링크(루트 밖의 오래된 파일·디렉터리를 가리킨다)는 따라가지 않고 링크 자신도, 그 대상도 지우지 않는다 — 이름이 키 모양이고 행이
     * 없어도. 링크 디렉터리 너머의 키 모양 파일도 보지 않는다.
     */
    @Test
    void aLinkInsideTheRootIsNeitherFollowedNorDeletedNorItsTarget() throws IOException {
        LocalFileStorage storage = storage();
        Path outside = Files.createDirectories(temp.resolve("outside"));
        Path victim = touch(Files.write(outside.resolve("victim"), new byte[] {1}), OLD);
        String linkKey = keyWithPrefix("11/11/");
        Files.createDirectories(file(storage, linkKey).getParent());
        Path link = Files.createSymbolicLink(file(storage, linkKey), victim);
        String throughDirectory = keyWithPrefix("22/22/");
        Path outsideTree = Files.createDirectories(outside.resolve("tree").resolve(throughDirectory.substring(3, 5)));
        Path behind = touch(Files.write(outsideTree.resolve(throughDirectory.substring(6)), new byte[] {2}), OLD);
        Path linkedDirectory = file(storage, throughDirectory.substring(0, 2));
        Files.createSymbolicLink(linkedDirectory, outsideTree.getParent()); // 22 → 루트 밖 (22/22/<id> 가 그 너머)
        String orphan = stored(storage, keyWithPrefix("33/33/"), OLD);
        activeKeys.softDeleted.add(key()); // 표에 행이 있다 — 빈 표 브레이크(P8-FIX-B8)가 걸리지 않게

        OrphanCleanupReport report = service(storage, deleting(500)).run();

        assertThat(link).isSymbolicLink();
        assertThat(victim).exists();
        assertThat(behind).exists();
        assertThat(file(storage, orphan)).as("평범한 고아는 지운다(대조)").doesNotExist();
        assertThat(report.deleted()).isEqualTo(1);
        assertThat(report.skipped()).as("링크 파일 + 링크 디렉터리").isEqualTo(2);
        assertThat(activeKeys.batches.stream().flatMap(List::stream)).doesNotContain(linkKey, throughDirectory);
    }

    /** 저장소가 만든 적 없는 이름 — 형식은 맞아도 첨부 키 모양이 아니면(예: 소문자 {@code notes.txt}) 행이 없어도 지우지 않고 묻지도 않는다. */
    @Test
    void namesThatAreNotAttachmentKeysAreSkipped() throws IOException {
        LocalFileStorage storage = storage();
        Path root = storage.root();
        List<Path> foreign = List.of(
                root.resolve("notes.txt"),
                root.resolve("ab/cd/not-a-uuid"),
                root.resolve("ab/cd/0192f1a0-5b7c-7e3a-9c41-3d2f8b6a1e20"), // 앞 두 조각이 UUID 끝자리(1e/20)와 다르다
                root.resolve("1e/20/0192F1A0-5B7C-7E3A-9C41-3D2F8B6A1E20"), // 대문자 — 정규형이 아니다
                root.resolve("README"),
                root.resolve(".hidden"));
        for (Path path : foreign) {
            Files.createDirectories(path.getParent());
            touch(Files.write(path, new byte[] {1}), OLD);
        }
        Path foreignStaging = staged(storage, "upload-1.tmp", OLD);

        OrphanCleanupReport report = service(storage, deleting(500)).run();

        assertThat(foreign).allSatisfy(path -> assertThat(path).exists());
        assertThat(foreignStaging).exists();
        assertThat(report.skipped()).isEqualTo(foreign.size() + 1);
        assertThat(report.deleted()).isZero();
        assertThat(activeKeys.batches).isEmpty();
        assertThat(OrphanFileCleanupService.isAttachmentKey(key())).isTrue();
        assertThat(OrphanFileCleanupService.isAttachmentKey("0192f1a0-5b7c-7e3a-9c41-3d2f8b6a1e20")).isFalse();
    }

    /** 활성 행은 묶음마다 쿼리 하나 — 묶음 크기는 포트 상한(500) 이하. */
    @Test
    void activeRowsAreLookedUpInBatchesOfAtMostFiveHundred() throws IOException {
        LocalFileStorage storage = storage();
        for (int i = 0; i < 1001; i++) {
            stored(storage, OLD);
        }

        OrphanCleanupReport report = service(storage, dryRun(2000)).run();

        assertThat(activeKeys.batches).hasSize(3);
        assertThat(activeKeys.batches).allSatisfy(batch -> assertThat(batch).hasSizeLessThanOrEqualTo(500));
        assertThat(activeKeys.batches.stream().mapToInt(List::size).sum()).isEqualTo(1001);
        assertThat(report.wouldDelete()).isEqualTo(1001);
    }

    /** 지우기가 실패한 파일은 키·오류 종류만 남기고 다음 파일로 간다. */
    @Test
    void aFailedDeletionIsLoggedByKeyAndTheRunContinues(CapturedOutput output) throws IOException {
        assumeTrue(FileSystems.getDefault().supportedFileAttributeViews().contains("posix"));
        LocalFileStorage storage = storage();
        String stuck = stored(storage, keyWithPrefix("aa/aa/"), OLD);
        String other = stored(storage, keyWithPrefix("bb/bb/"), OLD);
        Path lockedDirectory = file(storage, stuck).getParent();
        activeKeys.softDeleted.add(key()); // 표에 행이 있다 — 빈 표 브레이크(P8-FIX-B8)가 걸리지 않게
        Files.setPosixFilePermissions(lockedDirectory, PosixFilePermissions.fromString("r-x------"));
        try {
            OrphanCleanupReport report = service(storage, deleting(500)).run();

            assertThat(report.failed()).isEqualTo(1);
            assertThat(report.deleted()).isEqualTo(1);
            assertThat(file(storage, stuck)).exists();
            assertThat(file(storage, other)).doesNotExist();
            assertThat(output.getAll()).contains("orphan-cleanup: failed to delete storage key " + stuck + " (java.nio.file.")
                    .contains("failed=1");
        } finally {
            Files.setPosixFilePermissions(lockedDirectory, PosixFilePermissions.fromString("rwx------"));
        }
    }

    /**
     * 빈 표 브레이크(P8-FIX-B8 — T22 리뷰 R1): {@code attachments} 표에 행이 하나도 없으면(잘못된·빈 DB) 드라이런이 아닌 실행도 아무것도 지우지
     * 않고 드라이런처럼 세고 보고만 한다 — 저장 파일과 임시 파일 모두, 상한도 그대로. 질의는 실행마다 한 번, WARN 은 한 줄(키·이름·경로 없음).
     */
    @Test
    void anEmptyAttachmentsTableRefusesDeletionAndOnlyReports(CapturedOutput output) throws IOException {
        LocalFileStorage storage = storage();
        String orphan = stored(storage, OLD);
        Path oldStaging = staged(storage, "upload-555.part", OLD);

        OrphanCleanupReport report = service(storage, deleting(500)).run();

        assertThat(file(storage, orphan)).as("빈 표 — 지우지 않는다").exists();
        assertThat(oldStaging).as("임시 파일도").exists();
        assertThat(report).isEqualTo(new OrphanCleanupReport(false, true, false, NOW.minus(GRACE), 2, 0, 0, 0, 2, 0, 0, 0));
        assertThat(activeKeys.rowQuestions).as("실행마다 한 번").isEqualTo(1);
        List<String> warnings = warnings(output);
        assertThat(warnings).hasSize(1);
        assertThat(warnings.getFirst()).contains("deletion refused").contains("attachments table has no row")
                .doesNotContain(orphan).doesNotContain("upload-555").doesNotContain(storage.root().toString())
                .doesNotContain(temp.toString());
        assertThat(output.getAll()).contains("orphan-cleanup: would delete storage key " + orphan + " (deletion refused)")
                .contains("orphan-cleanup: would delete staging file upload-555.part (deletion refused)")
                .contains("orphan-cleanup run: dryRun=false, deletionRefused=true").contains("wouldDelete=2")
                .doesNotContain("orphan-cleanup: deleted");

        OrphanCleanupReport capped = service(storage, deleting(1)).run();
        assertThat(capped.wouldDelete()).as("상한은 그대로").isEqualTo(1);
        assertThat(capped.deferred()).isEqualTo(1);
        assertThat(capped.deletionRefused()).isTrue();
        assertThat(file(storage, orphan)).exists();
        assertThat(oldStaging).exists();
    }

    /** 소프트 삭제된 행 하나만 있어도 표는 비어 있지 않다 — 지우기가 전과 같이 진행된다(WARN 없음). */
    @Test
    void aSoftDeletedRowAloneLetsDeletionProceed(CapturedOutput output) throws IOException {
        LocalFileStorage storage = storage();
        String orphan = stored(storage, OLD);
        Path oldStaging = staged(storage, "upload-556.part", OLD);
        activeKeys.softDeleted.add(key());

        OrphanCleanupReport report = service(storage, deleting(500)).run();

        assertThat(file(storage, orphan)).doesNotExist();
        assertThat(oldStaging).doesNotExist();
        assertThat(report).isEqualTo(new OrphanCleanupReport(false, false, false, NOW.minus(GRACE), 2, 0, 0, 2, 0, 0, 0, 0));
        assertThat(activeKeys.rowQuestions).isEqualTo(1);
        assertThat(warnings(output)).isEmpty();
        assertThat(output.getAll()).contains("orphan-cleanup run: dryRun=false, deletionRefused=false");
    }

    /** 드라이런은 지우지 않으니 묻지 않는다. 후보가 없는 실행도 묻지 않고 더 남기지 않는다. */
    @Test
    void aDryRunAndARunWithoutCandidatesDoNotAskForRows(CapturedOutput output) throws IOException {
        LocalFileStorage storage = storage();
        String orphan = stored(storage, OLD);
        Path oldStaging = staged(storage, "upload-557.part", OLD);

        OrphanCleanupReport dryRun = service(storage, dryRun(500)).run();

        assertThat(dryRun.wouldDelete()).isEqualTo(2);
        assertThat(dryRun.deletionRefused()).isFalse();
        assertThat(activeKeys.rowQuestions).as("드라이런").isZero();

        Files.delete(file(storage, orphan));
        Files.delete(oldStaging);
        String young = stored(storage, YOUNG);
        String live = stored(storage, OLD);
        activeKeys.active.add(live);

        OrphanCleanupReport noCandidate = service(storage, deleting(500)).run();

        assertThat(noCandidate.keptYoung()).isEqualTo(1);
        assertThat(noCandidate.keptActive()).isEqualTo(1);
        assertThat(noCandidate.deleted() + noCandidate.wouldDelete() + noCandidate.deferred()).isZero();
        assertThat(noCandidate.deletionRefused()).isFalse();
        assertThat(activeKeys.rowQuestions).as("후보 없음").isZero();
        assertThat(file(storage, young)).exists();
        assertThat(file(storage, live)).exists();
        assertThat(warnings(output)).isEmpty();
    }

    /** 브레이크 질의가 실패하면 DB 오류처럼 실행이 실패하고 아무것도 지우지 않는다(지우기 실패로 세지 않는다). */
    @Test
    void aFailingRowQuestionFailsTheRunAndDeletesNothing() throws IOException {
        LocalFileStorage storage = storage();
        String orphan = stored(storage, OLD);
        Path oldStaging = staged(storage, "upload-558.part", OLD);
        activeKeys.rowQuestionFails = true;

        assertThatThrownBy(() -> service(storage, deleting(500)).run()).isInstanceOf(IllegalStateException.class)
                .hasMessage("database down");

        assertThat(file(storage, orphan)).exists();
        assertThat(oldStaging).exists();
        assertThat(activeKeys.rowQuestions).isEqualTo(1);
    }

    /**
     * 저장소 루트가 사라졌다(P8-FIX-B8 — T22 리뷰 R4): 빈 저장소처럼 보이지 않는다 — WARN 한 줄("storage root unreadable", 경로 없음),
     * ERROR 없음, 정상 반환, 보고·요약에 {@code storageRootUnreadable=true}. 아무것도 둘러보지도 묻지도 지우지도 않는다.
     */
    @Test
    void aRemovedStorageRootGivesOneWarningAndAVisibleReportInsteadOfAnEmptyStore(CapturedOutput output)
            throws IOException {
        LocalFileStorage storage = storage();
        stored(storage, OLD);
        staged(storage, "upload-560.part", OLD);
        activeKeys.softDeleted.add(key());
        deleteTree(storage.root());

        OrphanCleanupReport report = service(storage, deleting(500)).run();

        assertThat(report).isEqualTo(new OrphanCleanupReport(false, false, true, NOW.minus(GRACE), 0, 0, 0, 0, 0, 0, 0, 0));
        List<String> warnings = warnings(output);
        assertThat(warnings).hasSize(1);
        String message = warnings.getFirst().substring(warnings.getFirst().indexOf("orphan-cleanup:"));
        assertThat(message).contains("storage root unreadable").as("경로 없음").doesNotContain("/");
        assertThat(output.getAll()).doesNotContain(" ERROR ")
                .contains("orphan-cleanup run: dryRun=false, deletionRefused=false, storageRootUnreadable=true");
        assertThat(activeKeys.batches).isEmpty();
        assertThat(activeKeys.rowQuestions).isZero();
    }

    /** 루트의 목록 권한이 없다 — 임시 영역은 경로로 닿지만 보지 않는다(아무것도 지우지 않는다). 관리자 실행이면 권한이 안 먹어 건너뛴다. */
    @Test
    void anUnlistableStorageRootDeletesNothingNotEvenTheStagingArea(CapturedOutput output) throws IOException {
        assumeTrue(FileSystems.getDefault().supportedFileAttributeViews().contains("posix"));
        LocalFileStorage storage = storage();
        String orphan = stored(storage, OLD);
        Path oldStaging = staged(storage, "upload-561.part", OLD);
        activeKeys.softDeleted.add(key());
        Path root = storage.root();
        OrphanCleanupReport report;
        Files.setPosixFilePermissions(root, PosixFilePermissions.fromString("-wx------"));
        try {
            assumeFalse(Files.isReadable(root), "목록 권한을 뺄 수 없다(관리자 실행)");
            report = service(storage, deleting(500)).run();
        } finally {
            Files.setPosixFilePermissions(root, PosixFilePermissions.fromString("rwx------"));
        }

        assertThat(report.storageRootUnreadable()).isTrue();
        assertThat(report.scanned() + report.deleted() + report.wouldDelete() + report.skipped() + report.failed()).isZero();
        assertThat(file(storage, orphan)).exists();
        assertThat(oldStaging).exists();
        assertThat(warnings(output)).singleElement().asString().contains("storage root unreadable");
        assertThat(output.getAll()).doesNotContain(" ERROR ");
    }

    @Test
    void settingsBelowTheMinimumsAreRejected() {
        assertThatThrownBy(() -> new OrphanCleanupSettings(true, Duration.ofMinutes(59), 500))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("grace-period");
        assertThatThrownBy(() -> new OrphanCleanupSettings(true, Duration.ofHours(-24), 500))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new OrphanCleanupSettings(true, GRACE, 0))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("max-deletions-per-run");
        assertThat(new OrphanCleanupSettings(false, Duration.ofHours(1), 1).maxDeletionsPerRun()).isEqualTo(1);
        assertThat(OrphanCleanupSettings.defaults())
                .isEqualTo(new OrphanCleanupSettings(true, Duration.ofHours(24), 500));
    }

    // ── 픽스처 ─────────────────────────────────────────────────────────────────────

    private LocalFileStorage storage() {
        return new LocalFileStorage(temp.resolve("root"));
    }

    private OrphanFileCleanupService service(LocalFileStorage storage, OrphanCleanupSettings settings) {
        return new OrphanFileCleanupService(storage, activeKeys, settings, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static OrphanCleanupSettings deleting(int cap) {
        return new OrphanCleanupSettings(false, GRACE, cap);
    }

    private static OrphanCleanupSettings dryRun(int cap) {
        return new OrphanCleanupSettings(true, GRACE, cap);
    }

    private static String key() {
        return StorageKeys.forAttachment(UUID.randomUUID());
    }

    /** {@code aa/bb/} 로 시작하는 첨부 키 — UUID 끝 4글자를 맞춘다. */
    private static String keyWithPrefix(String prefix) {
        String id = UUID.randomUUID().toString();
        String fixed = id.substring(0, 32) + prefix.charAt(0) + prefix.charAt(1) + prefix.charAt(3) + prefix.charAt(4);
        return StorageKeys.forAttachment(UUID.fromString(fixed));
    }

    private static String stored(LocalFileStorage storage, Instant modified) throws IOException {
        return stored(storage, key(), modified);
    }

    private static String stored(LocalFileStorage storage, String key, Instant modified) throws IOException {
        Path path = file(storage, key);
        Files.createDirectories(path.getParent());
        touch(Files.write(path, new byte[] {1, 2, 3}), modified);
        return key;
    }

    private static Path staged(LocalFileStorage storage, String name, Instant modified) throws IOException {
        Path path = storage.root().resolve(LocalFileStorage.STAGING_DIRECTORY).resolve(name);
        return touch(Files.write(path, new byte[] {1}), modified);
    }

    private static Path file(LocalFileStorage storage, String key) {
        return storage.root().resolve(key);
    }

    private static Path touch(Path path, Instant modified) throws IOException {
        Files.setLastModifiedTime(path, FileTime.from(modified));
        return path;
    }

    private static void deleteTree(Path root) throws IOException {
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(path);
            }
        }
    }

    /** 이 실행들이 남긴 WARN 줄(정리 서비스). */
    private static List<String> warnings(CapturedOutput output) {
        return output.getAll().lines().filter(line -> line.contains(" WARN ") && line.contains("orphan-cleanup")).toList();
    }

    /** 활성 키 가짜 — 물은 묶음과 "행이 있는가" 질문을 기록한다. 표의 행 = 활성 키({@link #active}) + 소프트 삭제된 키({@link #softDeleted}). */
    private static final class FakeActiveKeys implements ActiveStorageKeys {

        final Set<String> active = new HashSet<>();
        final Set<String> softDeleted = new HashSet<>();
        final List<List<String>> batches = new ArrayList<>();
        int rowQuestions;
        boolean rowQuestionFails;

        @Override
        public boolean hasAnyRow() {
            rowQuestions++;
            if (rowQuestionFails) {
                throw new IllegalStateException("database down");
            }
            return !active.isEmpty() || !softDeleted.isEmpty();
        }

        @Override
        public Set<String> activeAmong(Collection<String> storageKeys) {
            assertThat(storageKeys).hasSizeLessThanOrEqualTo(MAX_BATCH);
            batches.add(List.copyOf(storageKeys));
            Set<String> found = new HashSet<>(storageKeys);
            found.retainAll(active);
            return found;
        }
    }
}
