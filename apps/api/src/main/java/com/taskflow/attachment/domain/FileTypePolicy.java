package com.taskflow.attachment.domain;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 형식 이중 검사 (D-025·D-050, 계약 {@code uploadTaskAttachment}, ADR-008 §3.4) — 셋 다 만족해야 저장할 {@code contentType} 이 나오고,
 * 하나라도 어기면 비어 있다(호출자가 415 {@code FILE_TYPE_NOT_ALLOWED}).
 *
 * <ol>
 *   <li><b>바이트로 판별한</b> 형식이 허용 목록에 있다 — {@link FileKindDetector} 결과가 있음({@link FileKind} 가 곧 허용 목록).</li>
 *   <li><b>정규화한</b> 파일명({@link AttachmentFileNames} — 서식 문자를 지운 뒤라 RTLO 위장이 드러난다)의 확장자가 거부 목록에 없다.</li>
 *   <li>확장자가 판별 형식과 맞는다 — {@code png}=PNG, {@code jpg}·{@code jpeg}=JPEG, {@code gif}=GIF, {@code webp}=WebP,
 *       {@code pdf}=PDF, {@code docx}·{@code xlsx}·{@code pptx}=각 OOXML, {@code zip}=ZIP(ZIP 바이트라도 {@code .zip} 만 —
 *       {@code .jar}·{@code .apk} 거부), 텍스트 바이트는 {@code txt}(→ {@code text/plain})·{@code csv}(→ {@code text/csv}). 대소문자를
 *       구분하지 않고, 확장자가 없으면 맞지 않는 것으로 본다.</li>
 * </ol>
 * 확장자 = 마지막 {@code .} 뒤(맨 앞 {@code .} 제외) — 이중 확장자 {@code a.pdf.exe} 의 확장자는 {@code exe} 다.
 *
 * <p>거부 목록은 서버 설정(계약 "전체 목록은 서버 설정")이고 {@link #MINIMUM_DENIED_EXTENSIONS}(계약에 적힌 것)는 설정과 상관없이 늘 들어간다
 * — 설정으로 더할 수는 있어도 뺄 수는 없다. 지금의 대응 표(③)로는 거부 목록에 있는 확장자가 허용될 수 없지만, 대응 표가 늘어날 때의
 * 실수를 막는 두 번째 방어선이라 따로 검사한다.
 */
public final class FileTypePolicy {

    /** 계약 {@code uploadTaskAttachment} 에 적힌 거부 목록 — 설정과 무관하게 항상 거부한다. */
    public static final Set<String> MINIMUM_DENIED_EXTENSIONS = Set.of("exe", "msi", "bat", "cmd", "com", "scr", "ps1",
            "sh", "js", "mjs", "jar", "apk", "app", "dmg", "pkg", "vbs", "wsf", "html", "htm", "xhtml", "svg");

    /** 확장자 → 그 확장자가 뜻하는 형식(③). */
    private static final Map<String, FileKind> EXTENSION_KINDS = Map.ofEntries(
            Map.entry("png", FileKind.PNG),
            Map.entry("jpg", FileKind.JPEG),
            Map.entry("jpeg", FileKind.JPEG),
            Map.entry("gif", FileKind.GIF),
            Map.entry("webp", FileKind.WEBP),
            Map.entry("pdf", FileKind.PDF),
            Map.entry("docx", FileKind.DOCX),
            Map.entry("xlsx", FileKind.XLSX),
            Map.entry("pptx", FileKind.PPTX),
            Map.entry("zip", FileKind.ZIP),
            Map.entry("txt", FileKind.TEXT),
            Map.entry("csv", FileKind.TEXT));

    private final Set<String> deniedExtensions;

    /**
     * @param configuredDeniedExtensions 설정의 거부 목록(대소문자·앞의 점 무시) — {@link #MINIMUM_DENIED_EXTENSIONS} 에 더해진다
     */
    public FileTypePolicy(Collection<String> configuredDeniedExtensions) {
        Set<String> denied = new LinkedHashSet<>(MINIMUM_DENIED_EXTENSIONS);
        for (String extension : configuredDeniedExtensions) {
            String normalized = extension.strip().toLowerCase(Locale.ROOT);
            if (normalized.startsWith(".")) {
                normalized = normalized.substring(1);
            }
            if (!normalized.isEmpty()) {
                denied.add(normalized);
            }
        }
        this.deniedExtensions = Set.copyOf(denied);
    }

    /**
     * 이중 검사를 통과하면 저장할 MIME(소문자·매개변수 없음).
     *
     * @param detected           바이트로 판별한 형식 — 허용 목록 밖이면 null
     * @param normalizedFileName {@link AttachmentFileNames#normalize} 를 거친 이름
     */
    public Optional<String> contentTypeOf(FileKind detected, String normalizedFileName) {
        if (detected == null) {
            return Optional.empty(); // ① 허용 목록 밖
        }
        String extension = AttachmentFileNames.extension(normalizedFileName);
        if (extension.isEmpty() || deniedExtensions.contains(extension)) {
            return Optional.empty(); // 확장자 없음 · ② 거부 목록
        }
        if (EXTENSION_KINDS.get(extension) != detected) {
            return Optional.empty(); // ③ 확장자 ↔ 판별 형식 불일치
        }
        if (detected == FileKind.TEXT) {
            return Optional.of(extension.equals("csv") ? "text/csv" : "text/plain");
        }
        return Optional.of(detected.mediaType());
    }

    /** 적용되는 거부 목록(최소 목록 + 설정). */
    public Set<String> deniedExtensions() {
        return deniedExtensions;
    }
}
