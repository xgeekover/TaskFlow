package com.taskflow.attachment.domain;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

/**
 * 바이트 기반 형식 판별 — 자체 시그니처 판별기(D-073 — 추가 의존성 없음, ADR-008 §3.4 표·§4 "Tika 기각"). 클라이언트가 보낸
 * {@code Content-Type}·확장자는 보지 않는다(D-025). 허용 목록({@link FileKind}) 밖이면 비어 있다 → 415 {@code FILE_TYPE_NOT_ALLOWED}.
 *
 * <table>
 *   <caption>판별 순서 — 앞에서 맞는 것이 이긴다(다중 형식 GIF+JS 는 GIF)</caption>
 *   <tr><th>형식</th><th>판별</th></tr>
 *   <tr><td>PNG</td><td>{@code 89 50 4E 47 0D 0A 1A 0A}</td></tr>
 *   <tr><td>JPEG</td><td>{@code FF D8 FF}</td></tr>
 *   <tr><td>GIF</td><td>{@code GIF87a}·{@code GIF89a}</td></tr>
 *   <tr><td>WebP</td><td>{@code RIFF????WEBP}</td></tr>
 *   <tr><td>PDF</td><td>{@code %PDF-}</td></tr>
 *   <tr><td>DOCX·XLSX·PPTX</td><td>ZIP 로컬 헤더 {@code PK 03 04} + 중앙 디렉터리에 {@code [Content_Types].xml} 과 최상위
 *       {@code word/}·{@code xl/}·{@code ppt/} 중 <b>정확히 하나</b>의 항목 — 압축을 풀지 않고 목록(이름)만 읽는다</td></tr>
 *   <tr><td>ZIP</td><td>{@code PK 03 04} 인데 위 셋이 아님(중앙 디렉터리를 찾지 못하거나 깨졌어도 ZIP — 서버는 내용을 해석하지 않는다)</td></tr>
 *   <tr><td>TEXT</td><td>위 시그니처가 없고 전체가 유효한 UTF-8(초과 길이·서로게이트·U+10FFFF 초과 거부) + NUL 바이트 없음</td></tr>
 * </table>
 * 그 밖(실행 파일 MZ·ELF, NUL 이 섞인 바이너리, UTF-8 이 아닌 텍스트 …)은 비어 있다. SVG·HTML·스크립트는 텍스트로 판별되지만 확장자가
 * {@code txt}·{@code csv} 가 아니면 {@link FileTypePolicy} 가 거부한다(이중 검사 — D-050).
 *
 * <p>읽는 양: 머리 16바이트, ZIP 이면 끝 64KB + 중앙 디렉터리(64KB 창으로), 텍스트 후보면 전체를 64KB 씩 한 번. 파일 전체를 메모리에
 * 올리지 않는다.
 */
public final class FileKindDetector {

    private static final byte[] PNG_SIGNATURE = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
    private static final byte[] JPEG_SIGNATURE = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};
    private static final byte[] GIF87A_SIGNATURE = ascii("GIF87a");
    private static final byte[] GIF89A_SIGNATURE = ascii("GIF89a");
    private static final byte[] RIFF_SIGNATURE = ascii("RIFF");
    private static final byte[] WEBP_SIGNATURE = ascii("WEBP");
    private static final byte[] PDF_SIGNATURE = ascii("%PDF-");
    private static final byte[] ZIP_LOCAL_HEADER = {'P', 'K', 3, 4};

    private static final int EOCD_SIGNATURE = 0x06054b50;
    private static final int EOCD_LENGTH = 22;
    private static final int MAX_ZIP_COMMENT = 0xFFFF;
    private static final int ZIP64_LOCATOR_SIGNATURE = 0x07064b50;
    private static final int ZIP64_LOCATOR_LENGTH = 20;
    private static final int ZIP64_EOCD_SIGNATURE = 0x06064b50;
    private static final int CENTRAL_HEADER_SIGNATURE = 0x02014b50;
    private static final int CENTRAL_HEADER_LENGTH = 46;

    private static final byte[] CONTENT_TYPES_PART = ascii("[Content_Types].xml");
    private static final byte[] WORD_PREFIX = ascii("word/");
    private static final byte[] EXCEL_PREFIX = ascii("xl/");
    private static final byte[] POWERPOINT_PREFIX = ascii("ppt/");

    private static final int HEAD_LENGTH = 16;
    private static final int WINDOW = 64 * 1024;

    private FileKindDetector() {
    }

    /** 판별한 형식 — 허용 목록 밖이면 비어 있다. */
    public static Optional<FileKind> detect(ByteSource content) throws IOException {
        byte[] head = readFully(content, 0, (int) Math.min(HEAD_LENGTH, content.size()));
        if (startsWith(head, 0, PNG_SIGNATURE)) {
            return Optional.of(FileKind.PNG);
        }
        if (startsWith(head, 0, JPEG_SIGNATURE)) {
            return Optional.of(FileKind.JPEG);
        }
        if (startsWith(head, 0, GIF87A_SIGNATURE) || startsWith(head, 0, GIF89A_SIGNATURE)) {
            return Optional.of(FileKind.GIF);
        }
        if (startsWith(head, 0, RIFF_SIGNATURE) && startsWith(head, 8, WEBP_SIGNATURE)) {
            return Optional.of(FileKind.WEBP);
        }
        if (startsWith(head, 0, PDF_SIGNATURE)) {
            return Optional.of(FileKind.PDF);
        }
        if (startsWith(head, 0, ZIP_LOCAL_HEADER)) {
            return Optional.of(classifyZip(content));
        }
        return isUtf8WithoutNul(content) ? Optional.of(FileKind.TEXT) : Optional.empty();
    }

    // ── ZIP · OOXML ──────────────────────────────────────────────────────────────

    /** OOXML(DOCX·XLSX·PPTX) 인가, 그 밖의 ZIP 인가 — 중앙 디렉터리의 항목 이름만 본다. */
    static FileKind classifyZip(ByteSource content) throws IOException {
        CentralDirectory directory = centralDirectory(content);
        if (directory == null) {
            return FileKind.ZIP;
        }
        Window window = new Window(content);
        boolean contentTypes = false;
        boolean word = false;
        boolean excel = false;
        boolean powerPoint = false;
        long position = directory.offset();
        long end = directory.offset() + directory.size();
        for (long entry = 0; entry < directory.entries(); entry++) {
            if (position + CENTRAL_HEADER_LENGTH > end
                    || window.int32(position) != CENTRAL_HEADER_SIGNATURE) {
                return FileKind.ZIP; // 깨진 목록 — OOXML 로 보지 않는다
            }
            int nameLength = window.uint16(position + 28);
            int extraLength = window.uint16(position + 30);
            int commentLength = window.uint16(position + 32);
            long namePosition = position + CENTRAL_HEADER_LENGTH;
            if (namePosition + nameLength > end) {
                return FileKind.ZIP;
            }
            contentTypes |= window.equalsAt(namePosition, nameLength, CONTENT_TYPES_PART);
            word |= window.startsWithAt(namePosition, nameLength, WORD_PREFIX);
            excel |= window.startsWithAt(namePosition, nameLength, EXCEL_PREFIX);
            powerPoint |= window.startsWithAt(namePosition, nameLength, POWERPOINT_PREFIX);
            position = namePosition + nameLength + extraLength + commentLength;
        }
        int families = (word ? 1 : 0) + (excel ? 1 : 0) + (powerPoint ? 1 : 0);
        if (!contentTypes || families != 1) {
            return FileKind.ZIP; // OOXML 이 아니거나 둘 이상이 섞여 정할 수 없다
        }
        return word ? FileKind.DOCX : excel ? FileKind.XLSX : FileKind.PPTX;
    }

    /** 중앙 디렉터리의 위치·크기·항목 수(ZIP64 포함) — 찾지 못하거나 범위가 맞지 않으면 null. */
    private static CentralDirectory centralDirectory(ByteSource content) throws IOException {
        long size = content.size();
        if (size < EOCD_LENGTH) {
            return null;
        }
        int tailLength = (int) Math.min(size, EOCD_LENGTH + MAX_ZIP_COMMENT);
        long tailStart = size - tailLength;
        byte[] tail = readFully(content, tailStart, tailLength);
        for (int i = tailLength - EOCD_LENGTH; i >= 0; i--) {
            if (int32(tail, i) != EOCD_SIGNATURE || i + EOCD_LENGTH + uint16(tail, i + 20) > tailLength) {
                continue;
            }
            long eocdPosition = tailStart + i;
            long entries = uint16(tail, i + 10);
            long directorySize = uint32(tail, i + 12);
            long directoryOffset = uint32(tail, i + 16);
            long limit = eocdPosition;
            if (entries == 0xFFFF || directorySize == 0xFFFFFFFFL || directoryOffset == 0xFFFFFFFFL) {
                long locator = eocdPosition - ZIP64_LOCATOR_LENGTH;
                if (locator < 0) {
                    return null;
                }
                byte[] locatorBytes = readFully(content, locator, ZIP64_LOCATOR_LENGTH);
                if (locatorBytes.length < ZIP64_LOCATOR_LENGTH || int32(locatorBytes, 0) != ZIP64_LOCATOR_SIGNATURE) {
                    return null;
                }
                long zip64Position = int64(locatorBytes, 8);
                if (zip64Position < 0 || zip64Position + 56 > locator) {
                    return null;
                }
                byte[] zip64 = readFully(content, zip64Position, 56);
                if (zip64.length < 56 || int32(zip64, 0) != ZIP64_EOCD_SIGNATURE) {
                    return null;
                }
                entries = int64(zip64, 32);
                directorySize = int64(zip64, 40);
                directoryOffset = int64(zip64, 48);
                limit = zip64Position;
            }
            if (entries < 0 || directorySize < 0 || directoryOffset < 0 || directoryOffset + directorySize > limit
                    || entries > directorySize / CENTRAL_HEADER_LENGTH) {
                return null;
            }
            return new CentralDirectory(directoryOffset, directorySize, entries);
        }
        return null;
    }

    private record CentralDirectory(long offset, long size, long entries) {
    }

    /** 64KB 창으로 위치 지정 읽기를 묶는다 — 중앙 디렉터리 항목마다 시스템 호출을 하지 않게. */
    private static final class Window {

        private final ByteSource source;
        private final byte[] buffer = new byte[WINDOW];
        private long start = -1;
        private int length;

        Window(ByteSource source) {
            this.source = source;
        }

        private int byteAt(long position) throws IOException {
            if (start < 0 || position < start || position >= start + length) {
                start = position;
                length = Math.max(0, fill(source, position, buffer));
                if (length == 0) {
                    return -1;
                }
            }
            return buffer[(int) (position - start)] & 0xFF;
        }

        int uint16(long position) throws IOException {
            return byteAt(position) | (byteAt(position + 1) << 8);
        }

        int int32(long position) throws IOException {
            return uint16(position) | (uint16(position + 2) << 16);
        }

        boolean equalsAt(long position, int length, byte[] expected) throws IOException {
            return length == expected.length && startsWithAt(position, length, expected);
        }

        boolean startsWithAt(long position, int length, byte[] prefix) throws IOException {
            if (length < prefix.length) {
                return false;
            }
            for (int i = 0; i < prefix.length; i++) {
                if (byteAt(position + i) != (prefix[i] & 0xFF)) {
                    return false;
                }
            }
            return true;
        }
    }

    // ── 텍스트 (UTF-8 · NUL 없음) ───────────────────────────────────────────────────

    /**
     * 전체가 엄격한 UTF-8 인가(RFC 3629 — 초과 길이 부호화·서로게이트 U+D800–U+DFFF·U+10FFFF 초과·끊긴 시퀀스 거부)이고 NUL(0x00)이 없는가.
     * BOM(EF BB BF)은 유효한 UTF-8 이다.
     */
    static boolean isUtf8WithoutNul(ByteSource content) throws IOException {
        byte[] buffer = new byte[WINDOW];
        long position = 0;
        int pending = 0; // 남은 연속 바이트 수
        int lower = 0x80; // 다음 연속 바이트의 허용 범위(첫 연속 바이트만 좁아진다)
        int upper = 0xBF;
        long size = content.size();
        while (position < size) {
            int read = fill(content, position, buffer);
            if (read <= 0) {
                return false; // 길이만큼 읽지 못했다
            }
            for (int i = 0; i < read; i++) {
                int b = buffer[i] & 0xFF;
                if (pending > 0) {
                    if (b < lower || b > upper) {
                        return false;
                    }
                    pending--;
                    lower = 0x80;
                    upper = 0xBF;
                    continue;
                }
                if (b == 0x00) {
                    return false;
                }
                if (b < 0x80) {
                    continue;
                }
                if (b >= 0xC2 && b <= 0xDF) {
                    pending = 1;
                } else if (b == 0xE0) {
                    pending = 2;
                    lower = 0xA0;
                } else if (b >= 0xE1 && b <= 0xEC || b == 0xEE || b == 0xEF) {
                    pending = 2;
                } else if (b == 0xED) {
                    pending = 2;
                    upper = 0x9F; // 서로게이트 금지
                } else if (b == 0xF0) {
                    pending = 3;
                    lower = 0x90;
                } else if (b >= 0xF1 && b <= 0xF3) {
                    pending = 3;
                } else if (b == 0xF4) {
                    pending = 3;
                    upper = 0x8F; // U+10FFFF 까지
                } else {
                    return false; // 연속 바이트로 시작, C0·C1(초과 길이), F5 이상
                }
            }
            position += read;
        }
        return pending == 0;
    }

    // ── 바이트 도구 ───────────────────────────────────────────────────────────────

    /** {@code position} 부터 {@code length} 바이트(끝에 닿으면 그보다 짧다). */
    private static byte[] readFully(ByteSource source, long position, int length) throws IOException {
        byte[] bytes = new byte[length];
        int filled = 0;
        while (filled < length) {
            int read = source.read(position + filled, bytes, filled, length - filled);
            if (read <= 0) {
                byte[] shorter = new byte[filled];
                System.arraycopy(bytes, 0, shorter, 0, filled);
                return shorter;
            }
            filled += read;
        }
        return bytes;
    }

    /** 버퍼를 채울 수 있는 만큼 읽는다 — 읽은 바이트 수(끝이면 0). */
    private static int fill(ByteSource source, long position, byte[] buffer) throws IOException {
        long remaining = source.size() - position;
        if (remaining <= 0) {
            return 0;
        }
        int wanted = (int) Math.min(buffer.length, remaining);
        int filled = 0;
        while (filled < wanted) {
            int read = source.read(position + filled, buffer, filled, wanted - filled);
            if (read <= 0) {
                break;
            }
            filled += read;
        }
        return filled;
    }

    private static boolean startsWith(byte[] bytes, int offset, byte[] prefix) {
        if (bytes.length < offset + prefix.length) {
            return false;
        }
        for (int i = 0; i < prefix.length; i++) {
            if (bytes[offset + i] != prefix[i]) {
                return false;
            }
        }
        return true;
    }

    private static int uint16(byte[] bytes, int offset) {
        return (bytes[offset] & 0xFF) | ((bytes[offset + 1] & 0xFF) << 8);
    }

    private static int int32(byte[] bytes, int offset) {
        return uint16(bytes, offset) | (uint16(bytes, offset + 2) << 16);
    }

    private static long uint32(byte[] bytes, int offset) {
        return int32(bytes, offset) & 0xFFFFFFFFL;
    }

    /** 부호 있는 64비트 — 2^63 이상이면 음수(범위 검사에서 거부된다). */
    private static long int64(byte[] bytes, int offset) {
        return uint32(bytes, offset) | (uint32(bytes, offset + 4) << 32);
    }

    private static byte[] ascii(String text) {
        return text.getBytes(StandardCharsets.US_ASCII);
    }
}
