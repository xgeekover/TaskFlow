package com.taskflow.attachment.infrastructure.storage;

import com.taskflow.attachment.application.port.FileStorage;
import com.taskflow.attachment.application.port.StorageInventory;
import com.taskflow.attachment.domain.StorageKeys;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.DirectoryStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileSystems;
import java.nio.file.FileVisitOption;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.EnumSet;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 로컬 파일 시스템 저장소 (D-025, ADR-008 §3.1·§3.2) — 루트 {@code TASKFLOW_STORAGE_DIR}(웹 루트 밖, 정적 서빙 경로 아님).
 *
 * <ul>
 *   <li><b>경로</b>: 파일은 {@code <root>/<storageKey>}. 키는 서버가 만든 {@link StorageKeys} 형식만 받는다(형식 재확인) — 그리고
 *       {@code root.resolve(key).normalize()} 가 루트 안인지, 실제 경로({@code toRealPath} — 심볼릭 링크를 따라간 뒤)가 루트 안인지
 *       다시 본다(이중 방어 — 키가 서버 생성이어도). 사용자 파일명은 경로 어디에도 쓰지 않는다.</li>
 *   <li><b>임시 영역</b>: {@code <root>/.staging} — 같은 파일 시스템이라 저장 위치로의 이동이 원자적 rename 이다. 키는 영숫자로 시작하므로
 *       {@code .staging} 과 겹치지 않는다. 옮기지 않은 임시 파일은 닫을 때 지운다.</li>
 *   <li><b>권한</b>: POSIX 파일 시스템이면 새로 만드는 디렉터리 0700·파일 0600(비루트 서버 사용자 전용 — ADR-008 §3.2).</li>
 *   <li><b>덮어쓰지 않는다</b>: 저장 위치에 이미 파일이 있으면 실패한다(키는 첨부 ID 를 담아 겹치지 않는다 — DB UNIQUE 도 있다).</li>
 *   <li><b>둘러보기·정리</b>({@link StorageInventory} — 고아 파일 정리, P8-T22): 실제 루트에서 링크를 따라가지 않고 키 깊이(3)까지만
 *       본다. 알리는 것은 저장 키 형식의 일반 파일과 임시 영역의 업로드 임시 파일({@code upload-<n>.part})뿐이다. 지우기 직전에 이름 형식·
 *       루트 안·상위 디렉터리의 실제 경로 = 그 경로(중간 링크 없음)·일반 파일(링크 아님)·기준 시각보다 오래됨을 다시 본다.</li>
 * </ul>
 * 로그에는 키만 남긴다(파일명·내용 없음 — ADR-008 §6).
 */
public class LocalFileStorage implements FileStorage, StorageInventory {

    /** 저장소 안의 임시 영역 이름. */
    public static final String STAGING_DIRECTORY = ".staging";

    /** 업로드 임시 파일 이름 = 접두사 + 임의 수({@link Files#createTempFile}) + 접미사. */
    static final String STAGING_PREFIX = "upload-";
    static final String STAGING_SUFFIX = ".part";

    /** 정리가 알아보는 임시 파일 이름 — {@link Files#createTempFile} 이 만드는 모양만(접두사·영숫자·접미사). */
    private static final Pattern STAGING_NAME = Pattern.compile(
            Pattern.quote(STAGING_PREFIX) + "[0-9A-Za-z]{1,40}" + Pattern.quote(STAGING_SUFFIX));

    /** 저장 키 {@code <aa>/<bb>/<id>} 의 깊이 — 둘러보기는 루트에서 이보다 깊이 내려가지 않는다. */
    private static final int KEY_DEPTH = 3;

    private static final Logger log = LoggerFactory.getLogger(LocalFileStorage.class);
    private static final int COPY_BUFFER = 64 * 1024;
    private static final boolean POSIX = FileSystems.getDefault().supportedFileAttributeViews().contains("posix");

    private final Path root;
    private final Path realRoot;
    private final Path staging;
    private final Path realStaging;

    public LocalFileStorage(Path configuredRoot) {
        try {
            Path absolute = configuredRoot.toAbsolutePath().normalize();
            createDirectories(absolute);
            this.root = absolute;
            this.realRoot = absolute.toRealPath();
            this.staging = createDirectories(absolute.resolve(STAGING_DIRECTORY));
            this.realStaging = staging.toRealPath();
        } catch (IOException e) {
            throw new UncheckedIOException("첨부 저장소 디렉터리를 준비하지 못했다: " + configuredRoot, e);
        }
    }

    /** 저장소 루트(절대·정규화) — 운영 점검·테스트용. */
    public Path root() {
        return root;
    }

    @Override
    public StagedFile stage(InputStream content, long maxBytes) throws IOException {
        if (maxBytes < 0) {
            throw new IllegalArgumentException("maxBytes ≥ 0");
        }
        Path temp = POSIX
                ? Files.createTempFile(staging, STAGING_PREFIX, STAGING_SUFFIX, ownerOnly("rw-------"))
                : Files.createTempFile(staging, STAGING_PREFIX, STAGING_SUFFIX);
        MessageDigest digest = sha256();
        long limit = maxBytes == Long.MAX_VALUE ? Long.MAX_VALUE : maxBytes + 1;
        long total = 0;
        try (OutputStream out = Files.newOutputStream(temp, StandardOpenOption.WRITE,
                StandardOpenOption.TRUNCATE_EXISTING)) {
            byte[] buffer = new byte[COPY_BUFFER];
            while (total < limit) {
                int read = content.read(buffer, 0, (int) Math.min(buffer.length, limit - total));
                if (read < 0) {
                    break;
                }
                out.write(buffer, 0, read);
                digest.update(buffer, 0, read);
                total += read;
            }
        } catch (IOException | RuntimeException | Error e) {
            deleteQuietly(temp);
            throw e;
        }
        return new LocalStagedFile(temp, total, digest.digest());
    }

    @Override
    public void commit(StagedFile staged, String storageKey) throws IOException {
        if (!(staged instanceof LocalStagedFile file) || file.owner() != this) {
            throw new IllegalArgumentException("이 저장소가 만든 임시 파일이 아니다");
        }
        Path target = resolve(storageKey);
        requireInside(nearestExisting(target.getParent()).toRealPath()); // 루트 밖으로 이어진 링크 아래에 디렉터리를 만들지 않는다
        Path parent = createDirectories(target.getParent());
        requireInside(parent.toRealPath());
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            throw new FileAlreadyExistsException(storageKey);
        }
        file.moveTo(target);
    }

    @Override
    public void delete(String storageKey) throws IOException {
        Files.deleteIfExists(resolve(storageKey));
    }

    /**
     * 크기와 내용을 <b>연 파일 하나</b>에서 얻는다 — 연 뒤에 경로가 지워져도(커밋 뒤 첨부 삭제 — D-078) 그 내용을 끝까지 읽고 크기도 맞다
     * (POSIX). 크기를 읽다 실패하면 연 채널을 닫고 던진다(새지 않게).
     */
    @Override
    public StoredFile open(String storageKey) throws IOException {
        Path real = resolve(storageKey).toRealPath();
        requireInside(real);
        FileChannel channel = FileChannel.open(real, StandardOpenOption.READ);
        try {
            return new StoredFile(Channels.newInputStream(channel), channel.size());
        } catch (IOException | RuntimeException e) {
            channel.close();
            throw e;
        }
    }

    /**
     * 실제 루트({@code toRealPath})에서 링크를 따라가지 않고 키 깊이까지 둘러본 뒤 임시 영역의 바로 아래 파일을 본다. 루트의 임시 영역
     * 디렉터리는 저장 위치 둘러보기에서 빼고, 그 자리가 링크·일반 디렉터리가 아니면 임시 영역은 보지 않는다(건너뜀 하나). 루트 자체를 읽지
     * 못하면(없음·권한·디렉터리가 아님 — 생성 뒤 지워졌거나 마운트가 빠졌다) 둘러보기를 멈추고 임시 영역도 보지 않은 채
     * {@link Visitor#rootUnreadable()} 하나만 알린다 — 빈 저장소처럼 보이지 않게(P8-FIX-B8).
     */
    @Override
    public void scan(Visitor visitor) throws IOException {
        Path stagingDirectory = realRoot.resolve(STAGING_DIRECTORY);
        boolean[] rootUnreadable = {false};
        Files.walkFileTree(realRoot, EnumSet.noneOf(FileVisitOption.class), KEY_DEPTH, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path directory, BasicFileAttributes attributes) {
                return directory.equals(stagingDirectory) ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
                // FOLLOW_LINKS 없음 → 링크는 링크 자신의 속성(일반 파일 아님). 키 깊이의 디렉터리도 여기로 온다.
                if (file.equals(realRoot)) {
                    rootUnreadable[0] = true; // 루트가 디렉터리가 아니다(파일·링크로 바뀌었다) — 열지 않는다
                    return FileVisitResult.TERMINATE;
                }
                if (file.equals(stagingDirectory)) {
                    return FileVisitResult.CONTINUE; // 디렉터리가 아닌 임시 영역 자리 — 아래 scanStaging 이 센다
                }
                String key = keyOf(file);
                if (attributes.isRegularFile() && StorageKeys.isValid(key)) {
                    visitor.file(new Entry(Area.STORED, key, attributes.lastModifiedTime().toInstant()));
                } else {
                    visitor.skipped();
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException failure) {
                if (file.equals(realRoot)) {
                    rootUnreadable[0] = true; // 없음·목록 권한 없음
                    return FileVisitResult.TERMINATE;
                }
                visitor.skipped();
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path directory, IOException failure) {
                if (failure != null) {
                    visitor.skipped(); // 목록을 끝까지 읽지 못한 디렉터리
                }
                return FileVisitResult.CONTINUE;
            }
        });
        if (rootUnreadable[0]) {
            visitor.rootUnreadable();
            return;
        }
        scanStaging(stagingDirectory, visitor);
    }

    private void scanStaging(Path stagingDirectory, Visitor visitor) throws IOException {
        BasicFileAttributes directory;
        try {
            directory = Files.readAttributes(stagingDirectory, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        } catch (NoSuchFileException e) {
            return;
        }
        if (!directory.isDirectory()) {
            visitor.skipped(); // 링크로 바뀐 임시 영역 — 열지 않는다
            return;
        }
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(stagingDirectory)) {
            for (Path entry : entries) {
                String name = entry.getFileName().toString();
                BasicFileAttributes attributes;
                try {
                    attributes = Files.readAttributes(entry, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                } catch (IOException e) {
                    visitor.skipped();
                    continue;
                }
                if (attributes.isRegularFile() && STAGING_NAME.matcher(name).matches()) {
                    visitor.file(new Entry(Area.STAGING, name, attributes.lastModifiedTime().toInstant()));
                } else {
                    visitor.skipped();
                }
            }
        }
    }

    /**
     * 지우기 직전 재확인(둘러보기와 지우기 사이에 바뀌었을 수 있다): 이름 형식 → 루트(실제 경로) 안의 그 자리(저장 위치는 임시 영역 밖, 임시
     * 파일은 임시 영역 바로 아래) → 상위 디렉터리의 실제 경로가 그 경로 그대로(중간 링크가 루트 밖으로 이어지지 않는다) → 링크를 따라가지 않은
     * 속성이 일반 파일 → 수정 시각이 {@code cutoff} 전. 링크는 지우지 않는다(링크 자신도, 그 대상도).
     */
    @Override
    public Removal removeIfOlder(Entry entry, Instant cutoff) throws IOException {
        Path path = cleanupPath(entry);
        if (path == null) {
            return Removal.REFUSED;
        }
        Path parent = path.getParent();
        Path realParent;
        try {
            realParent = parent.toRealPath();
        } catch (NoSuchFileException e) {
            return Removal.GONE;
        }
        if (!realParent.equals(parent)) {
            return Removal.REFUSED;
        }
        BasicFileAttributes attributes;
        try {
            attributes = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        } catch (NoSuchFileException e) {
            return Removal.GONE;
        }
        if (!attributes.isRegularFile()) {
            return Removal.REFUSED;
        }
        if (!attributes.lastModifiedTime().toInstant().isBefore(cutoff)) {
            return Removal.CHANGED;
        }
        try {
            Files.delete(path);
        } catch (NoSuchFileException e) {
            return Removal.GONE;
        }
        return Removal.DELETED;
    }

    /** 정리할 항목의 경로(실제 루트 기준 — 정규화) — 형식이 아니거나 제자리 밖이면 null. */
    private Path cleanupPath(Entry entry) {
        Path stagingDirectory = realRoot.resolve(STAGING_DIRECTORY);
        String name = entry.name();
        Path candidate;
        if (entry.area() == Area.STAGING) {
            if (name == null || !STAGING_NAME.matcher(name).matches()) {
                return null;
            }
            candidate = stagingDirectory.resolve(name).normalize();
            return stagingDirectory.equals(candidate.getParent()) ? candidate : null;
        }
        if (!StorageKeys.isValid(name)) {
            return null;
        }
        candidate = realRoot.resolve(name).normalize();
        boolean inside = candidate.startsWith(realRoot) && !candidate.equals(realRoot)
                && !candidate.startsWith(stagingDirectory);
        return inside ? candidate : null;
    }

    /** 실제 루트 기준 상대 경로 — 구분자는 {@code /}(저장 키 형식). */
    private String keyOf(Path file) {
        Path relative = realRoot.relativize(file);
        StringBuilder key = new StringBuilder();
        for (Path part : relative) {
            if (!key.isEmpty()) {
                key.append('/');
            }
            key.append(part);
        }
        return key.toString();
    }

    /**
     * 키 → 파일 경로. 형식(DB CHECK 와 같음)을 다시 보고, 정규화한 경로가 루트 안(임시 영역 밖)인지 본다 — 어느 하나라도 아니면 거부한다.
     */
    Path resolve(String storageKey) {
        if (!StorageKeys.isValid(storageKey)) {
            throw new IllegalArgumentException("저장 키 형식이 아니다");
        }
        return contained(root.resolve(storageKey));
    }

    /**
     * {@code root.resolve(key).normalize()} 재확인(D-073 — 키 형식 검사와 따로 두는 두 번째 방어선): 정규화한 경로가 루트 안이고 루트 자신·
     * 임시 영역이 아니어야 한다. 형식 검사가 이미 {@code ..}·절대 경로를 막지만, 형식 규칙이 바뀌어도 루트 밖을 가리키지 못하게 한다.
     */
    Path contained(Path candidate) {
        Path normalized = candidate.toAbsolutePath().normalize();
        if (!normalized.startsWith(root) || normalized.equals(root) || normalized.startsWith(staging)) {
            throw new IllegalArgumentException("저장 키가 저장소 루트 밖을 가리킨다");
        }
        return normalized;
    }

    /** 이미 있는 가장 가까운 상위 디렉터리(루트는 늘 있다). */
    private Path nearestExisting(Path directory) {
        Path current = directory;
        while (current != null && !Files.exists(current)) {
            current = current.getParent();
        }
        return current == null ? root : current;
    }

    /** 실제 경로(심볼릭 링크를 따라간 뒤)가 루트 안이고 임시 영역 밖인가 — 아니면 거부한다. */
    private void requireInside(Path realPath) throws IOException {
        if (!realPath.startsWith(realRoot) || realPath.startsWith(realStaging)) {
            throw new IOException("저장 위치가 저장소 루트 밖이다");
        }
    }

    private static Path createDirectories(Path directory) throws IOException {
        return POSIX ? Files.createDirectories(directory, ownerOnly("rwx------")) : Files.createDirectories(directory);
    }

    private static FileAttribute<?> ownerOnly(String permissions) {
        return PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString(permissions));
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 을 쓸 수 없다", e); // 모든 JDK 가 제공한다
        }
    }

    private static void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException e) {
            log.warn("Failed to remove an upload staging file", e);
        }
    }

    /** 저장소 임시 영역의 파일 — 위치 지정 읽기(형식 판별), 저장 위치로 옮기기, 닫으면(옮기지 않았으면) 삭제. */
    private final class LocalStagedFile implements StagedFile {

        private final Path path;
        private final long size;
        private final byte[] sha256;
        private FileChannel channel;
        private boolean moved;
        private boolean closed;

        LocalStagedFile(Path path, long size, byte[] sha256) {
            this.path = path;
            this.size = size;
            this.sha256 = sha256;
        }

        LocalFileStorage owner() {
            return LocalFileStorage.this;
        }

        @Override
        public long size() {
            return size;
        }

        @Override
        public byte[] sha256() {
            return sha256.clone();
        }

        @Override
        public int read(long position, byte[] buffer, int offset, int length) throws IOException {
            if (moved || closed) {
                throw new IllegalStateException("이미 옮겼거나 닫은 임시 파일이다");
            }
            if (channel == null) {
                channel = FileChannel.open(path, StandardOpenOption.READ);
            }
            return channel.read(ByteBuffer.wrap(buffer, offset, length), position);
        }

        void moveTo(Path target) throws IOException {
            if (moved || closed) {
                throw new IllegalStateException("이미 옮겼거나 닫은 임시 파일이다");
            }
            closeChannel();
            Files.move(path, target, StandardCopyOption.ATOMIC_MOVE);
            moved = true;
        }

        @Override
        public void close() {
            if (closed) {
                return;
            }
            closed = true;
            closeChannel();
            if (!moved) {
                deleteQuietly(path);
            }
        }

        private void closeChannel() {
            if (channel != null) {
                try {
                    channel.close();
                } catch (IOException e) {
                    log.warn("Failed to close an upload staging file", e);
                }
                channel = null;
            }
        }
    }
}
