package com.taskflow.attachment.infrastructure.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.taskflow.attachment.application.port.FileStorage.StagedFile;
import com.taskflow.attachment.application.port.StorageInventory.Area;
import com.taskflow.attachment.application.port.StorageInventory.Entry;
import com.taskflow.attachment.application.port.StorageInventory.Removal;
import com.taskflow.attachment.application.port.StorageInventory.Visitor;
import com.taskflow.attachment.domain.StorageKeys;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 저장소 둘러보기·정리 ({@link LocalFileStorage} 의 {@code StorageInventory} — 고아 파일 정리 P8-T22). 링크를 따라가지 않는다, 저장소가 만들 수
 * 있는 이름만 알린다(나머지는 이름 없이 건너뜀), 지우기 직전에 형식·루트 안·중간 링크 없음·일반 파일·오래됨을 다시 본다. 임시 디렉터리만 쓴다.
 */
class LocalFileStorageInventoryTest {

    private static final Instant NOW = Instant.parse("2026-11-13T12:00:00Z");
    private static final Instant OLD = NOW.minus(Duration.ofDays(3));
    private static final Instant CUTOFF = NOW.minus(Duration.ofHours(24));

    @TempDir
    Path temp;

    @Test
    void scanReportsStoredKeysAndUploadTemporaryFilesWithTheirModificationTime() throws Exception {
        LocalFileStorage storage = new LocalFileStorage(temp.resolve("root"));
        String key = StorageKeys.forAttachment(UUID.fromString("0192f1a0-5b7c-7e3a-9c41-3d2f8b6a1e20"));
        try (StagedFile staged = storage.stage(new ByteArrayInputStream(new byte[] {1}), 10)) {
            storage.commit(staged, key);
        }
        touch(storage.root().resolve(key), OLD);
        Path leftover = Files.createFile(staging(storage).resolve("upload-1234567890.part"));
        touch(leftover, OLD);

        Collected scan = scan(storage);

        assertThat(scan.files).containsExactlyInAnyOrder(new Entry(Area.STORED, key, OLD),
                new Entry(Area.STAGING, "upload-1234567890.part", OLD));
        assertThat(scan.skipped).isZero();
    }

    /**
     * 링크 파일·링크 디렉터리(루트 밖을 가리킨다)는 따라가지도 알리지도 않는다 — 그 대상은 그대로. 키 형식이 아닌 이름(대문자·점으로 시작·
     * 임시 영역의 모르는 이름)·키 깊이의 디렉터리·임시 영역의 하위 디렉터리도 건너뛴다. 키 깊이보다 깊은 곳은 내려가지 않는다.
     */
    @Test
    void scanNeverFollowsLinksAndSkipsEverythingTheStorageCouldNotHaveWritten() throws Exception {
        LocalFileStorage storage = new LocalFileStorage(temp.resolve("root"));
        Path root = storage.root();
        Path outside = Files.createDirectories(temp.resolve("outside"));
        Path outsideFile = touch(Files.write(outside.resolve("victim"), new byte[] {9}), OLD);
        Path outsideTree = Files.createDirectories(outside.resolve("tree"));
        String linkedDirKey = StorageKeys.forAttachment(UUID.fromString("0192f1a0-5b7c-7e3a-9c41-3d2f8b6acdef"));
        Path behindLink = touch(Files.write(Files.createDirectories(outsideTree.resolve("ef"))
                .resolve(linkedDirKey.substring(6)), new byte[] {8}), OLD); // cd/ef/<id> 가 링크 너머로 가리킬 자리

        String linkKey = StorageKeys.forAttachment(UUID.fromString("0192f1a0-5b7c-7e3a-9c41-3d2f8b6a1111"));
        Files.createDirectories(root.resolve(linkKey).getParent());
        Files.createSymbolicLink(root.resolve(linkKey), outsideFile); // 1: 키 자리의 링크 파일
        Files.createSymbolicLink(root.resolve("cd"), outsideTree); // 2: 루트 밖 디렉터리로 가는 링크
        Files.write(root.resolve("README.TXT"), new byte[] {1}); // 3: 대문자 — 키 형식 아님
        Files.write(root.resolve(".DS_Store"), new byte[] {1}); // 4: 점으로 시작
        Files.createDirectories(root.resolve("ab/cd/not-a-file")); // 5: 키 깊이의 디렉터리
        Files.write(Files.createDirectories(root.resolve("ab/cd/deeper")).resolve("x"), new byte[] {1}); // (6: 디렉터리) 안은 안 본다
        Files.write(staging(storage).resolve("notes.txt"), new byte[] {1}); // 7: 임시 영역의 모르는 이름
        Files.createDirectories(staging(storage).resolve("upload-1.part")); // 8: 임시 영역의 디렉터리
        Files.createSymbolicLink(staging(storage).resolve("upload-2.part"), outsideFile); // 9: 임시 영역의 링크

        Collected scan = scan(storage);

        assertThat(scan.files).as("알릴 것이 없다 — 링크 너머의 키 형식 파일도").isEmpty();
        assertThat(scan.skipped).isEqualTo(9);
        assertThat(outsideFile).exists();
        assertThat(behindLink).exists();
    }

    /** 임시 영역 자리가 루트 밖으로 가는 링크면 열지 않는다(건너뜀 하나) — 그 안의 업로드 임시 파일 모양도 알리지 않는다. */
    @Test
    void aStagingAreaReplacedByALinkIsNotListed() throws Exception {
        LocalFileStorage storage = new LocalFileStorage(temp.resolve("root"));
        Path outside = Files.createDirectories(temp.resolve("outside"));
        Path victim = touch(Files.write(outside.resolve("upload-7.part"), new byte[] {1}), OLD);
        Files.delete(staging(storage));
        Files.createSymbolicLink(staging(storage), outside);

        Collected scan = scan(storage);

        assertThat(scan.files).isEmpty();
        assertThat(scan.skipped).as("링크인 .staging 하나").isEqualTo(1);
        assertThat(storage.removeIfOlder(new Entry(Area.STAGING, "upload-7.part", OLD), CUTOFF))
                .as("직접 불러도 링크 너머는 지우지 않는다").isEqualTo(Removal.REFUSED);
        assertThat(victim).exists();
    }

    @Test
    void removeIfOlderDeletesAnOldRegularFileAndKeepsAYoungOne() throws Exception {
        LocalFileStorage storage = new LocalFileStorage(temp.resolve("root"));
        String oldKey = stored(storage, "0192f1a0-5b7c-7e3a-9c41-3d2f8b6a0001", OLD);
        String youngKey = stored(storage, "0192f1a0-5b7c-7e3a-9c41-3d2f8b6a0002", CUTOFF.plusSeconds(1));
        String edgeKey = stored(storage, "0192f1a0-5b7c-7e3a-9c41-3d2f8b6a0003", CUTOFF);
        Path oldStaging = touch(Files.createFile(staging(storage).resolve("upload-11.part")), OLD);
        Path youngStaging = touch(Files.createFile(staging(storage).resolve("upload-12.part")), NOW);

        assertThat(storage.removeIfOlder(new Entry(Area.STORED, oldKey, OLD), CUTOFF)).isEqualTo(Removal.DELETED);
        assertThat(storage.removeIfOlder(new Entry(Area.STORED, youngKey, OLD), CUTOFF))
                .as("둘러본 뒤 바뀌었다(속성을 다시 읽는다)").isEqualTo(Removal.CHANGED);
        assertThat(storage.removeIfOlder(new Entry(Area.STORED, edgeKey, OLD), CUTOFF))
                .as("기준 시각과 같으면 남긴다(전만 지운다)").isEqualTo(Removal.CHANGED);
        assertThat(storage.removeIfOlder(new Entry(Area.STAGING, "upload-11.part", OLD), CUTOFF))
                .isEqualTo(Removal.DELETED);
        assertThat(storage.removeIfOlder(new Entry(Area.STAGING, "upload-12.part", OLD), CUTOFF))
                .isEqualTo(Removal.CHANGED);
        assertThat(storage.removeIfOlder(new Entry(Area.STORED, oldKey, OLD), CUTOFF)).isEqualTo(Removal.GONE);
        assertThat(storage.removeIfOlder(new Entry(Area.STORED, "zz/zz/missing", OLD), CUTOFF))
                .as("상위 디렉터리도 없다").isEqualTo(Removal.GONE);

        assertThat(storage.root().resolve(oldKey)).doesNotExist();
        assertThat(oldStaging).doesNotExist();
        assertThat(storage.root().resolve(youngKey)).exists();
        assertThat(storage.root().resolve(edgeKey)).exists();
        assertThat(youngStaging).exists();
    }

    /**
     * 루트 밖으로 이어지는 것은 지우지 않는다: 키 자리의 링크(링크도 대상도 남는다), 중간 디렉터리가 루트 밖 링크로 바뀐 자리(대상 디렉터리의 같은
     * 이름 파일이 남는다), 키·임시 파일 형식이 아닌 이름(경로 탐색·대문자·임시 영역 안을 가리키는 키).
     */
    @Test
    void removeIfOlderRefusesLinksSwappedParentsAndNamesOutsideTheFormat() throws Exception {
        LocalFileStorage storage = new LocalFileStorage(temp.resolve("root"));
        Path root = storage.root();
        Path outside = Files.createDirectories(temp.resolve("outside"));
        Path outsideFile = touch(Files.write(outside.resolve("victim"), new byte[] {9}), OLD);

        String linkKey = StorageKeys.forAttachment(UUID.fromString("0192f1a0-5b7c-7e3a-9c41-3d2f8b6a2222"));
        Files.createDirectories(root.resolve(linkKey).getParent());
        Path link = Files.createSymbolicLink(root.resolve(linkKey), outsideFile);

        String swappedKey = StorageKeys.forAttachment(UUID.fromString("0192f1a0-5b7c-7e3a-9c41-3d2f8b6a3333"));
        Path outsideTarget = touch(Files.write(outside.resolve(swappedKey.substring(6)), new byte[] {7}), OLD);
        Files.createDirectories(root.resolve(swappedKey).getParent().getParent());
        Files.createSymbolicLink(root.resolve(swappedKey).getParent(), outside); // 33/33 → 루트 밖

        assertThat(storage.removeIfOlder(new Entry(Area.STORED, linkKey, OLD), CUTOFF)).isEqualTo(Removal.REFUSED);
        assertThat(storage.removeIfOlder(new Entry(Area.STORED, swappedKey, OLD), CUTOFF)).isEqualTo(Removal.REFUSED);
        for (String name : List.of("../outside/victim", "ab/../../outside/victim", "AB/CD/x", ".staging/upload-1.part",
                "/etc/passwd", "")) {
            assertThat(storage.removeIfOlder(new Entry(Area.STORED, name, OLD), CUTOFF)).as(name)
                    .isEqualTo(Removal.REFUSED);
        }
        for (String name : List.of("../../outside/victim", "../victim", "notes.txt", "upload-1.part/x")) {
            assertThat(storage.removeIfOlder(new Entry(Area.STAGING, name, OLD), CUTOFF)).as(name)
                    .isEqualTo(Removal.REFUSED);
        }

        assertThat(link).isSymbolicLink();
        assertThat(outsideFile).exists();
        assertThat(outsideTarget).exists();
        try (Stream<Path> left = Files.list(outside)) {
            assertThat(left).hasSize(2);
        }
    }

    // ── 픽스처 ─────────────────────────────────────────────────────────────────────

    private static String stored(LocalFileStorage storage, String id, Instant modified) throws IOException {
        String key = StorageKeys.forAttachment(UUID.fromString(id));
        Path path = storage.root().resolve(key);
        Files.createDirectories(path.getParent());
        touch(Files.write(path, new byte[] {1}), modified);
        return key;
    }

    private static Path staging(LocalFileStorage storage) {
        return storage.root().resolve(LocalFileStorage.STAGING_DIRECTORY);
    }

    private static Path touch(Path path, Instant modified) throws IOException {
        Files.setLastModifiedTime(path, FileTime.from(modified));
        return path;
    }

    /**
     * 루트 자체를 읽지 못하면(P8-FIX-B8 — T22 리뷰 R4) 빈 저장소처럼 끝나지 않는다: {@code rootUnreadable} 하나만, 파일·건너뜀 없음, 예외 없음.
     * 생성 뒤 지워진 루트.
     */
    @Test
    void aRemovedRootIsSignalledOnceInsteadOfLookingEmpty() throws Exception {
        LocalFileStorage storage = new LocalFileStorage(temp.resolve("root"));
        stored(storage, "0192f1a0-5b7c-7e3a-9c41-3d2f8b6a1e20", OLD);
        deleteTree(storage.root());

        Collected scan = scan(storage);

        assertThat(scan.rootUnreadable).isEqualTo(1);
        assertThat(scan.files).isEmpty();
        assertThat(scan.skipped).isZero();
    }

    /** 루트 자리가 일반 파일·링크(다른 저장소의 오래된 임시 파일을 가리킨다)로 바뀌었다 — 열지 않고 신호만. 링크 너머의 임시 영역도 보지 않는다. */
    @Test
    void aRootReplacedByAFileOrALinkIsSignalledAndNotOpened() throws Exception {
        LocalFileStorage replacedByFile = new LocalFileStorage(temp.resolve("file-root"));
        deleteTree(replacedByFile.root());
        Files.write(replacedByFile.root(), new byte[] {1});
        LocalFileStorage replacedByLink = new LocalFileStorage(temp.resolve("link-root"));
        Path elsewhere = new LocalFileStorage(temp.resolve("elsewhere")).root();
        touch(Files.write(staging(new LocalFileStorage(elsewhere)).resolve("upload-1.part"), new byte[] {1}), OLD);
        deleteTree(replacedByLink.root());
        Files.createSymbolicLink(replacedByLink.root(), elsewhere);

        for (LocalFileStorage storage : List.of(replacedByFile, replacedByLink)) {
            Collected scan = scan(storage);
            assertThat(scan.rootUnreadable).isEqualTo(1);
            assertThat(scan.files).isEmpty();
            assertThat(scan.skipped).isZero();
        }
    }

    /** 루트의 목록 권한이 없다 — 신호 하나, 임시 영역(경로로는 닿는다)도 보지 않는다. 권한을 돌리면 다시 보인다(대조). */
    @Test
    void anUnlistableRootIsSignalledAndItsStagingAreaIsNotRead() throws Exception {
        assumeTrue(FileSystems.getDefault().supportedFileAttributeViews().contains("posix"));
        LocalFileStorage storage = new LocalFileStorage(temp.resolve("root"));
        touch(Files.write(staging(storage).resolve("upload-2.part"), new byte[] {1}), OLD);
        Collected locked;
        Files.setPosixFilePermissions(storage.root(), PosixFilePermissions.fromString("-wx------"));
        try {
            assumeFalse(Files.isReadable(storage.root()), "목록 권한을 뺄 수 없다(관리자 실행)");
            locked = scan(storage);
        } finally {
            Files.setPosixFilePermissions(storage.root(), PosixFilePermissions.fromString("rwx------"));
        }

        assertThat(locked.rootUnreadable).isEqualTo(1);
        assertThat(locked.files).isEmpty();
        assertThat(locked.skipped).isZero();
        Collected readable = scan(storage);
        assertThat(readable.rootUnreadable).isZero();
        assertThat(readable.files).containsExactly(new Entry(Area.STAGING, "upload-2.part", OLD));
    }

    private static void deleteTree(Path root) throws IOException {
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(path);
            }
        }
    }

    private static Collected scan(LocalFileStorage storage) throws IOException {
        Collected collected = new Collected();
        storage.scan(collected);
        return collected;
    }

    private static final class Collected implements Visitor {

        final List<Entry> files = new ArrayList<>();
        int skipped;
        int rootUnreadable;

        @Override
        public void file(Entry entry) {
            files.add(entry);
        }

        @Override
        public void skipped() {
            skipped++;
        }

        @Override
        public void rootUnreadable() {
            rootUnreadable++;
        }
    }
}
