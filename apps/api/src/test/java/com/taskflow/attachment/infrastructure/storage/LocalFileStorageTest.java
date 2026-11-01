package com.taskflow.attachment.infrastructure.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.taskflow.attachment.application.port.FileStorage.StagedFile;
import com.taskflow.attachment.application.port.FileStorage.StoredFile;
import com.taskflow.attachment.domain.StorageKeys;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 로컬 파일 시스템 저장소 (D-025·D-073, ADR-008 §3.1~§3.3) — 경로 재확인·심볼릭 링크 탈출·덮어쓰기 금지·임시 파일 정리·권한. */
class LocalFileStorageTest {

    @TempDir
    Path temp;

    @Test
    void stagesWithSizeAndDigestAndAllowsPositionalReads() throws Exception {
        LocalFileStorage storage = new LocalFileStorage(temp.resolve("root"));
        byte[] content = "0123456789".getBytes(StandardCharsets.US_ASCII);

        try (StagedFile staged = storage.stage(new ByteArrayInputStream(content), 100)) {
            assertThat(staged.size()).isEqualTo(10);
            assertThat(staged.sha256()).isEqualTo(MessageDigest.getInstance("SHA-256").digest(content));
            byte[] buffer = new byte[4];
            assertThat(staged.read(6, buffer, 0, 4)).isEqualTo(4);
            assertThat(new String(buffer, StandardCharsets.US_ASCII)).isEqualTo("6789");
            assertThat(stagingFiles(storage)).hasSize(1);
        }
        assertThat(stagingFiles(storage)).as("옮기지 않은 임시 파일은 닫을 때 지운다").isEmpty();
    }

    @Test
    void stagingStopsOneByteAfterTheLimit() throws Exception {
        LocalFileStorage storage = new LocalFileStorage(temp.resolve("root"));
        CountingStream content = new CountingStream(1_000);

        try (StagedFile staged = storage.stage(content, 10)) {
            assertThat(staged.size()).as("상한 + 1 까지만 읽어 넘었음을 안다").isEqualTo(11);
        }
        assertThat(content.read).as("나머지는 읽지 않는다").isLessThan(1_000);
    }

    @Test
    void commitMovesTheStagedFileToTheKeyAndLeavesNoTemporaryFile() throws Exception {
        LocalFileStorage storage = new LocalFileStorage(temp.resolve("root"));
        String key = StorageKeys.forAttachment(UUID.fromString("0192f1a0-5b7c-7e3a-9c41-3d2f8b6a1e20"));

        try (StagedFile staged = storage.stage(new ByteArrayInputStream(new byte[] {1, 2, 3}), 100)) {
            storage.commit(staged, key);
        }

        Path stored = storage.root().resolve(key);
        assertThat(Files.readAllBytes(stored)).containsExactly(1, 2, 3);
        assertThat(stagingFiles(storage)).isEmpty();
        StoredFile opened = storage.open(key);
        try (InputStream in = opened.content()) {
            assertThat(opened.size()).isEqualTo(3);
            assertThat(in.readAllBytes()).containsExactly(1, 2, 3);
        }
        storage.delete(key);
        assertThat(stored).doesNotExist();
        storage.delete(key); // 없어도 조용히
    }

    @Test
    void neverOverwritesAnExistingFile() throws Exception {
        LocalFileStorage storage = new LocalFileStorage(temp.resolve("root"));
        String key = StorageKeys.forAttachment(UUID.fromString("0192f1a0-5b7c-7e3a-9c41-3d2f8b6a1e21"));
        try (StagedFile first = storage.stage(new ByteArrayInputStream(new byte[] {1}), 10)) {
            storage.commit(first, key);
        }

        try (StagedFile second = storage.stage(new ByteArrayInputStream(new byte[] {2}), 10)) {
            assertThatThrownBy(() -> storage.commit(second, key)).isInstanceOf(FileAlreadyExistsException.class);
        }
        assertThat(Files.readAllBytes(storage.root().resolve(key))).containsExactly(1);
        assertThat(stagingFiles(storage)).isEmpty();
    }

    @Test
    void keysOutsideTheFormatOrTheRootAreRejected() throws Exception {
        LocalFileStorage storage = new LocalFileStorage(temp.resolve("root"));

        for (String key : new String[] {"../escape", "a/../../escape", "/etc/passwd", ".staging/upload.part", ""}) {
            assertThatThrownBy(() -> storage.resolve(key)).as(key).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> storage.open(key)).as(key).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> storage.delete(key)).as(key).isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(storage.resolve("ab/cd/x").startsWith(storage.root())).isTrue();
    }

    /** {@code root.resolve(key).normalize()} 재확인은 키 형식 검사와 따로 동작한다(형식 규칙이 느슨해져도 루트 밖을 막는 두 번째 방어선). */
    @Test
    void normalisedPathMustStayInsideTheRootIndependentlyOfTheKeyFormat() {
        LocalFileStorage storage = new LocalFileStorage(temp.resolve("root"));
        Path root = storage.root();

        for (String escape : new String[] {"../escape", "ab/../../escape", "ab/../..", ".", ".staging/upload.part",
            "ab/../.staging/x"}) {
            assertThatThrownBy(() -> storage.contained(root.resolve(escape))).as(escape)
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> storage.contained(temp.resolve("outside/ab/cd/x")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(storage.contained(root.resolve("ab/./cd/x"))).isEqualTo(root.resolve("ab/cd/x"));
    }

    /** 이중 방어 — 키 형식이 맞아도 실제 경로(심볼릭 링크를 따라간 뒤)가 루트 밖이면 쓰지도 읽지도 않는다. */
    @Test
    void symbolicLinksThatLeaveTheRootAreRejected() throws Exception {
        LocalFileStorage storage = new LocalFileStorage(temp.resolve("root"));
        Path outside = Files.createDirectories(temp.resolve("outside"));
        Files.createSymbolicLink(storage.root().resolve("ab"), outside);
        String key = "ab/cd/" + UUID.fromString("0192f1a0-5b7c-7e3a-9c41-3d2f8b6aabcd");

        try (StagedFile staged = storage.stage(new ByteArrayInputStream(new byte[] {9}), 10)) {
            assertThatThrownBy(() -> storage.commit(staged, key)).isInstanceOf(IOException.class)
                    .hasMessageContaining("밖");
        }
        try (Stream<Path> escaped = Files.walk(outside)) {
            assertThat(escaped.filter(path -> !path.equals(outside)).toList())
                    .as("루트 밖에 파일도 디렉터리도 생기지 않는다").isEmpty();
        }
        Files.createDirectories(outside.resolve("cd"));
        Files.write(outside.resolve("cd").resolve(key.substring(6)), new byte[] {7});
        assertThatThrownBy(() -> storage.open(key)).isInstanceOf(IOException.class);
        assertThat(stagingFiles(storage)).isEmpty();
    }

    @Test
    void missingFileIsReportedAsNoSuchFile() {
        LocalFileStorage storage = new LocalFileStorage(temp.resolve("root"));
        assertThatThrownBy(() -> storage.open("ab/cd/missing")).isInstanceOf(NoSuchFileException.class);
    }

    /**
     * 연 파일은 그 뒤 키가 지워져도(커밋 뒤 첨부 삭제 — D-078) 끝까지 읽히고 크기도 연 파일의 것이다(POSIX — 지운 경로의 파일은 닫을 때까지
     * 남는다). 이미 내려받기 시작한 사람은 온전한 내용을 받는다.
     */
    @Test
    void anOpenedFileIsReadToTheEndEvenIfItsKeyIsDeletedMeanwhile() throws Exception {
        assumeTrue(FileSystems.getDefault().supportedFileAttributeViews().contains("posix"));
        LocalFileStorage storage = new LocalFileStorage(temp.resolve("root"));
        String key = StorageKeys.forAttachment(UUID.fromString("0192f1a0-5b7c-7e3a-9c41-3d2f8b6a1e23"));
        byte[] content = "0123456789".getBytes(StandardCharsets.US_ASCII);
        try (StagedFile staged = storage.stage(new ByteArrayInputStream(content), 100)) {
            storage.commit(staged, key);
        }

        StoredFile opened = storage.open(key);
        storage.delete(key);

        assertThat(storage.root().resolve(key)).doesNotExist();
        try (InputStream in = opened.content()) {
            assertThat(opened.size()).isEqualTo(content.length);
            assertThat(in.readAllBytes()).isEqualTo(content);
        }
    }

    /** 지우기가 실패하는 모양(키 자리에 비어 있지 않은 디렉터리) — 예외로 알린다(호출자가 로그만 남긴다 — D-078). */
    @Test
    void deletingAKeyThatIsANonEmptyDirectoryFails() throws Exception {
        LocalFileStorage storage = new LocalFileStorage(temp.resolve("root"));
        String key = StorageKeys.forAttachment(UUID.fromString("0192f1a0-5b7c-7e3a-9c41-3d2f8b6a1e24"));
        Path blocked = Files.createDirectories(storage.root().resolve(key));
        Files.write(blocked.resolve("inside"), new byte[] {1});

        assertThatThrownBy(() -> storage.delete(key)).isInstanceOf(IOException.class);
        assertThat(blocked.resolve("inside")).exists();
    }

    @Test
    void createdDirectoriesAndFilesAreOwnerOnlyOnPosix() throws Exception {
        assumeTrue(FileSystems.getDefault().supportedFileAttributeViews().contains("posix"));
        LocalFileStorage storage = new LocalFileStorage(temp.resolve("fresh-root"));
        String key = StorageKeys.forAttachment(UUID.fromString("0192f1a0-5b7c-7e3a-9c41-3d2f8b6a1e22"));
        try (StagedFile staged = storage.stage(new ByteArrayInputStream(new byte[] {1}), 10)) {
            storage.commit(staged, key);
        }

        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(storage.root()))).isEqualTo("rwx------");
        Path stored = storage.root().resolve(key);
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(stored.getParent())))
                .isEqualTo("rwx------");
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(stored))).isEqualTo("rw-------");
    }

    @Test
    void stagedFilesFromAnotherStorageAreRefused() throws Exception {
        LocalFileStorage one = new LocalFileStorage(temp.resolve("one"));
        LocalFileStorage other = new LocalFileStorage(temp.resolve("other"));
        try (StagedFile staged = one.stage(new ByteArrayInputStream(new byte[] {1}), 10)) {
            assertThatThrownBy(() -> other.commit(staged, "ab/cd/x")).isInstanceOf(IllegalArgumentException.class);
        }
    }

    private static java.util.List<Path> stagingFiles(LocalFileStorage storage) throws IOException {
        try (Stream<Path> files = Files.list(storage.root().resolve(LocalFileStorage.STAGING_DIRECTORY))) {
            return files.toList();
        }
    }

    /** 끝없이 'x' 를 주되 읽은 양을 센다. */
    private static final class CountingStream extends InputStream {

        private final int length;
        private int read;

        CountingStream(int length) {
            this.length = length;
        }

        @Override
        public int read() {
            if (read >= length) {
                return -1;
            }
            read++;
            return 'x';
        }
    }
}
