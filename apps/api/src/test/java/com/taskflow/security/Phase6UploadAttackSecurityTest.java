package com.taskflow.security;

import static com.taskflow.support.api.AttachmentApi.Samples.ascii;
import static com.taskflow.support.api.AttachmentApi.Samples.concat;
import static com.taskflow.support.api.AttachmentApi.attachmentPath;
import static com.taskflow.support.api.AttachmentApi.taskAttachmentsPath;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.attachment.domain.AttachmentPolicies;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.AttachmentApi;
import com.taskflow.support.api.AttachmentApi.Binary;
import com.taskflow.support.api.AttachmentApi.Samples;
import com.taskflow.support.api.Client;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockPart;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/**
 * P6-T06 — 업로드 공격 입력(테스트 전략 §6.7 U-01 ~ U-19 의 빈 곳, D-025·D-050·D-073·D-076) — 구현 작업자의
 * {@code attachment.AttachmentUploadIntegrationTest} 가 덮지 않은 것: <b>파트 헤더의 파일명 해석</b>(RFC 5987 {@code filename*} 의 깨진
 * 퍼센트 인코딩·모르는 문자 집합, RFC 2047 인코딩 단어, {@code filename}·{@code filename*} 동시 — Spring 이 해석한 이름이 곧 검사·저장되는
 * 이름인지), <b>다운로드 헤더 문법</b>(어떤 이름이든 RFC 5987 값 하나 — 헤더 주입 없음), <b>다형식·바이트 경계</b>(이미지 + HTML/SVG/ZIP,
 * BOM 붙은 HTML, UTF-8 경계, OOXML 위장), CSRF 의 쿼리·다른 세션 토큰, <b>디스크 사용의 상한</b>(P6-S-01 재현), 로그 카나리(V-12).
 *
 * <p>MockMvc 의 multipart 요청은 운영과 같은 Spring 경로({@code StandardServletMultipartResolver} → {@code StandardMultipartHttpServletRequest}
 * 가 파트의 {@code Content-Disposition} 을 해석)를 탄다 — 파트 이름은 MockPart 가 정하므로 이름 해석·크기 상한은
 * {@link Phase6UploadHttpSecurityTest}(실제 Tomcat)가 본다.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@ExtendWith(OutputCaptureExtension.class)
class Phase6UploadAttackSecurityTest extends IntegrationTest {

    /** RFC 6266/5987 — {@code <disposition>; filename*=UTF-8''<attr-char 또는 %XX>} 하나뿐(ASCII {@code filename=} 대체 없음). */
    private static final Pattern STRICT_DISPOSITION =
            Pattern.compile("^(inline|attachment); filename\\*=UTF-8''(?:[A-Za-z0-9!#$&+\\-.^_`|~]|%[0-9A-F]{2})+$");

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private TestApi api;
    private SecurityWorld world;

    @BeforeAll
    void createWorld() {
        api = new TestApi(mockMvc);
        world = SecurityWorld.create(api, "p6up");
    }

    // ── 파트 헤더의 파일명 해석 (U-06·U-07·U-18) ────────────────────────────────────────────

    /**
     * 파트 {@code Content-Disposition} 의 파일명 표기를 비튼다. 해석할 수 없는 표기(깨진 퍼센트 인코딩·모르는 문자 집합·모양이 틀린
     * {@code filename*})는 multipart 해석 실패 → 400 {@code MALFORMED_REQUEST}(500 아님, 파일 없음 — D-049). 해석되는 표기(RFC 2047
     * 인코딩 단어 {@code =?UTF-8?B?…?=}, ISO-8859-1 {@code filename*})는 디코드된 이름이 그대로 정규화·이중 검사를 거친다 — 그래서 인코딩으로
     * {@code .exe}·CR/LF 를 숨겨도 415·제거된다. {@code filename} 과 {@code filename*} 이 함께 오면 {@code filename*} 이 이기고, 검사한
     * 이름이 곧 저장된 이름이다(어느 쪽으로도 {@code .exe} 가 저장되지 않는다).
     */
    @Test
    @Tag("U-06")
    void fileNameHeaderTricksNeverAnswer500AndTheCheckedNameIsTheStoredName() {
        String task = TaskApi.createTask(world.member, world.project, "파일명 헤더");
        String path = taskAttachmentsPath(task);
        record Case(String disposition, int status, String code, String storedName) {
        }
        String b64Exe = Base64.getEncoder().encodeToString("evil.exe".getBytes(StandardCharsets.UTF_8));
        String b64Crlf = Base64.getEncoder().encodeToString("ok\r\nX-Injected: y.png".getBytes(StandardCharsets.UTF_8));
        List<Case> cases = List.of(
                new Case("form-data; name=\"file\"; filename*=UTF-8''a%ZZ.png", 400, "MALFORMED_REQUEST", null),
                new Case("form-data; name=\"file\"; filename*=UTF-8''a%.png", 400, "MALFORMED_REQUEST", null),
                new Case("form-data; name=\"file\"; filename*=x-unknown''a.png", 400, "MALFORMED_REQUEST", null),
                new Case("form-data; name=\"file\"; filename*=a b''a.png", 400, "MALFORMED_REQUEST", null),
                new Case("form-data; name=\"file\"; filename*=UTF-8'a.png", 400, "MALFORMED_REQUEST", null),
                new Case("form-data; name=\"file\"; filename=\"=?x-nope?B?YQ==?=\"", 400, "MALFORMED_REQUEST", null),
                new Case("form-data; name=\"file\"; filename=\"=?UTF-8?B?" + b64Exe + "?=\"", 415, "FILE_TYPE_NOT_ALLOWED",
                        null),
                new Case("form-data; name=\"file\"; filename=\"=?UTF-8?B?" + b64Crlf + "?=\"", 201, null,
                        "okX-Injected: y.png"),
                new Case("form-data; name=\"file\"; filename=\"=?UTF-8?Q?a=0D=0Ab.png?=\"", 201, null, "ab.png"),
                new Case("form-data; name=\"file\"; filename*=UTF-8''a%E2%80.png", 201, null, "a�.png"),
                new Case("form-data; name=\"file\"; filename*=ISO-8859-1''caf%E9.png", 201, null, "café.png"),
                new Case("form-data; name=\"file\"; filename*=UTF-8''%E2%80%AEgnp.exe", 415, "FILE_TYPE_NOT_ALLOWED",
                        null),
                new Case("form-data; name=\"file\"; filename=\"safe.png\"; filename*=UTF-8''evil.exe", 415,
                        "FILE_TYPE_NOT_ALLOWED", null),
                new Case("form-data; name=\"file\"; filename*=UTF-8''safe.png; filename=\"evil.exe\"", 201, null,
                        "safe.png"),
                new Case("form-data; name=\"file\"; filename=\"a.exe\"; filename=\"a.png\"", 415, "FILE_TYPE_NOT_ALLOWED",
                        null),
                new Case("form-data; name=\"file\"; filename=\"a\\\"b.png\"", 201, null, "a\"b.png"),
                new Case("form-data; name=\"file\"; filename=\"\"", 400, "VALIDATION_FAILED", null));
        Snapshot before = snapshot(task);
        int created = 0;

        SoftAssertions softly = new SoftAssertions();
        for (Case c : cases) {
            ApiResponse response = AttachmentApi.send(world.member.browser(), path, part(c.disposition(), Samples.png()));
            softly.assertThat(response.status()).as("%s — %s", c.disposition(), response.body()).isEqualTo(c.status());
            softly.assertThat(response.code()).as(c.disposition()).isEqualTo(c.code());
            if (c.status() == 201) {
                created++;
                String id = response.json("$.id");
                String stored = jdbc.sql("SELECT file_name FROM attachments WHERE id = ?").param(id).query(String.class)
                        .single();
                softly.assertThat(stored).as("검사한 이름 = 저장된 이름 = 응답 이름 — %s", c.disposition())
                        .isEqualTo(c.storedName()).isEqualTo(response.<String>json("$.fileName"));
                softly.assertThat(stored).as("확장자는 판별 형식과 맞는다").endsWith(".png")
                        .doesNotContain("\r", "\n", "/", "\\", "‮");
            }
            softly.assertThat(staging()).as("임시 파일이 남지 않는다 — %s", c.disposition()).isEmpty();
        }
        Snapshot after = snapshot(task);
        softly.assertThat(after.rows()).as("201 만 행을 남긴다").isEqualTo(before.rows() + created);
        softly.assertThat(after.files()).as("201 만 파일을 남긴다").isEqualTo(before.files() + created);
        softly.assertAll();
    }

    /**
     * 관찰(결함 아님 — 기록): Spring 의 multipart 해석 실패 분류({@code StandardMultipartHttpServletRequest#handleParseFailure})는 예외
     * 문자열에 {@code exceed}·{@code limit}·{@code size} 같은 낱말이 있으면 크기 초과로 본다. 모르는 문자 집합 이름은 예외 메시지에 그대로
     * 실리므로 {@code filename*=exceed-limit-size''a.png} 처럼 그 낱말을 넣은 68바이트 요청이 413 {@code PAYLOAD_TOO_LARGE} 를 받는다 —
     * 요청자가 자기 요청의 400 ↔ 413 을 고를 수 있을 뿐 권한·존재·저장에는 영향이 없다(파일 없음). 현재 동작을 고정한다.
     */
    @Test
    void observationMultipartFailureClassificationFollowsTheExceptionWording() {
        String task = TaskApi.createTask(world.member, world.project, "분류 관찰");
        Snapshot before = snapshot(task);
        AttachmentApi.send(world.member.browser(), taskAttachmentsPath(task),
                part("form-data; name=\"file\"; filename*=exceed-limit-size''a.png", Samples.png()))
                .expectProblem(413, "PAYLOAD_TOO_LARGE");
        AttachmentApi.send(world.member.browser(), taskAttachmentsPath(task),
                part("form-data; name=\"file\"; filename*=plain-unknown''a.png", Samples.png()))
                .expectProblem(400, "MALFORMED_REQUEST");
        assertThat(snapshot(task)).isEqualTo(before);
    }

    // ── 다운로드 헤더 문법 (U-07·U-12, TS-10) ──────────────────────────────────────────────

    /**
     * 어떤 파일명이든 미리보기·다운로드의 {@code Content-Disposition} 은 <b>하나</b>이고 {@code <inline|attachment>; filename*=UTF-8''…}
     * 의 RFC 5987 값(attr-char 와 {@code %XX} 만)이다 — 따옴표·세미콜론·쉼표·역슬래시·{@code %}·CR/LF·인코딩 단어 흉내가 헤더를 깨거나 두 번째
     * {@code filename=} 을 만들지 못한다. 퍼센트 디코드한 값은 저장된 파일명과 정확히 같다(U-12 — 한글·이모지·U+2028 포함).
     */
    @Test
    @Tag("U-07")
    void contentDispositionIsOneStrictRfc5987ValueThatDecodesToTheStoredName() {
        String task = TaskApi.createTask(world.member, world.project, "헤더 문법");
        List<String> names = List.of("a\"b.png", "a;b=c.png", "a'b.png", "a%41b.png", "a b.png", "a,b.png", "a+b.png",
                "x\"; filename=\"evil.exe.png", "=?UTF-8?B?ZXZpbC5leGU=?=.png", "한글 파일.png", "😀.png", "a b.png",
                "a\tb\r\nSet-Cookie: s=1.png", "a\\b.png", "..png");
        SoftAssertions softly = new SoftAssertions();
        for (String name : names) {
            ApiResponse uploaded = AttachmentApi.upload(world.member.browser(), taskAttachmentsPath(task), name,
                    Samples.png()).expectStatus(201);
            String id = uploaded.json("$.id");
            String stored = uploaded.json("$.fileName");
            for (Binary content : List.of(AttachmentApi.preview(world.viewer.browser(), id),
                    AttachmentApi.download(world.viewer.browser(), id))) {
                List<String> dispositions = content.headers("Content-Disposition");
                softly.assertThat(dispositions).as("[%s] Content-Disposition 하나", name).hasSize(1);
                String header = dispositions.getFirst();
                softly.assertThat(STRICT_DISPOSITION.matcher(header).matches()).as("[%s] 엄격한 RFC 5987 값: %s", name, header)
                        .isTrue();
                softly.assertThat(decodeRfc5987(header.substring(header.indexOf("''") + 2)))
                        .as("[%s] 디코드 = 저장된 이름", name).isEqualTo(stored);
                softly.assertThat(header).as("[%s] 두 번째 매개변수 없음", name).doesNotContain("filename=");
            }
        }
        softly.assertAll();
    }

    // ── 다형식·바이트 경계 (U-01·U-02·U-04·U-05) ───────────────────────────────────────────

    /**
     * 래스터 시그니처로 시작하는 다형식(PNG·JPEG·WebP + HTML, PNG + SVG, GIF + ZIP)은 받아들이지만 <b>그 이미지 형식으로만</b>, 보호 헤더 뒤에서
     * 내보낸다 — 미리보기 {@code Content-Type} 은 판별한 이미지 형식, {@code nosniff}·CSP {@code sandbox}·{@code inline}·{@code private,
     * no-store}. HTML 이 앞에 오면(시그니처가 아님) 415. BOM 붙은 HTML·SVG 를 {@code .txt}·{@code .csv} 로 올리면 텍스트로 받되 미리보기는 422,
     * 다운로드는 {@code text/plain;charset=UTF-8}·{@code attachment} — 어떤 응답도 HTML·SVG·XML·스크립트 형식으로 나가지 않는다.
     */
    @Test
    @Tag("U-05")
    void polyglotsAreServedOnlyAsTheirDetectedTypeBehindTheProtectiveHeaders() {
        String task = TaskApi.createTask(world.member, world.project, "다형식");
        byte[] html = ascii("<html><body><script>alert(document.domain)</script></body></html>");
        byte[] svg = ascii("<svg xmlns=\"http://www.w3.org/2000/svg\" onload=\"alert(1)\"/>");
        Map<String, String> images = new LinkedHashMap<>();
        Map<String, byte[]> contents = new LinkedHashMap<>();
        contents.put("png-html.png", concat(Samples.png(), html));
        images.put("png-html.png", "image/png");
        contents.put("jpeg-html.jpg", concat(Samples.jpeg(), html));
        images.put("jpeg-html.jpg", "image/jpeg");
        contents.put("webp-html.webp", concat(Samples.webp(), html));
        images.put("webp-html.webp", "image/webp");
        contents.put("png-svg.png", concat(Samples.png(), svg));
        images.put("png-svg.png", "image/png");
        contents.put("gifar.gif", concat(Samples.gif(), Samples.zip()));
        images.put("gifar.gif", "image/gif");
        SoftAssertions softly = new SoftAssertions();
        contents.forEach((name, bytes) -> {
            ApiResponse uploaded = AttachmentApi.upload(world.member.browser(), taskAttachmentsPath(task), name, bytes)
                    .expectStatus(201);
            softly.assertThat(uploaded.<String>json("$.contentType")).as(name).isEqualTo(images.get(name));
            Binary preview = AttachmentApi.preview(world.viewer.browser(), uploaded.json("$.id")).expectOk();
            assertProtected(softly, name, preview, images.get(name), "inline");
            softly.assertThat(preview.body()).as("%s — 바이트 그대로(가공 없음)", name).isEqualTo(bytes);
        });
        AttachmentApi.upload(world.member.browser(), taskAttachmentsPath(task), "html-png.png", concat(html, Samples.png()))
                .expectProblem(415, "FILE_TYPE_NOT_ALLOWED");

        Map<String, byte[]> texts = new LinkedHashMap<>();
        texts.put("bom-html.txt", concat(new byte[] {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF}, html));
        texts.put("svg.csv", svg);
        texts.forEach((name, bytes) -> {
            ApiResponse uploaded = AttachmentApi.upload(world.member.browser(), taskAttachmentsPath(task), name, bytes)
                    .expectStatus(201);
            String id = uploaded.json("$.id");
            softly.assertThat(uploaded.<Boolean>json("$.previewable")).as(name).isFalse();
            AttachmentApi.preview(world.viewer.browser(), id).expectProblem(422, "PREVIEW_NOT_SUPPORTED");
            Binary download = AttachmentApi.download(world.viewer.browser(), id).expectOk();
            String expected = name.endsWith(".csv") ? "text/csv;charset=UTF-8" : "text/plain;charset=UTF-8";
            assertProtected(softly, name, download, expected, "attachment");
        });
        ApiResponse docx = AttachmentApi.upload(world.member.browser(), taskAttachmentsPath(task), "html-inside.docx",
                Samples.zipOf(Map.of("[Content_Types].xml", "<Types/>", "word/x.html", "<script>alert(1)</script>")))
                .expectStatus(201);
        assertProtected(softly, "html-inside.docx", AttachmentApi.download(world.viewer.browser(), docx.json("$.id"))
                .expectOk(), "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "attachment");
        softly.assertAll();
    }

    /**
     * 텍스트 판별은 엄격한 UTF-8(초과 길이·서로게이트·U+10FFFF 초과·끊긴 시퀀스·NUL·UTF-16 은 415, BOM 만 있는 파일과 4바이트 최댓값은
     * 텍스트), OOXML 판별은 {@code [Content_Types].xml}(정확히 그 이름) + {@code word/}·{@code xl/}·{@code ppt/} 중 정확히 하나 — 그 밖의 ZIP 을
     * OOXML 확장자로 올리면 415, {@code .zip} 이면 ZIP. 앞이 PDF 시그니처면 뒤에 ZIP 이 붙어도 PDF 다(확장자 {@code .zip} 은 415). 끝의 {@code .}·
     * 맨 앞 {@code .}·키릴 문자 확장자·NTFS 스트림 표기는 확장자가 맞지 않아 415.
     */
    @Test
    @Tag("U-01")
    void textAndArchiveEdgeCasesFollowTheByteRules() {
        String task = TaskApi.createTask(world.member, world.project, "바이트 경계");
        Map<String, byte[]> rejected = new LinkedHashMap<>();
        rejected.put("overlong.txt", new byte[] {'a', (byte) 0xC0, (byte) 0xAF});
        rejected.put("surrogate.txt", new byte[] {'a', (byte) 0xED, (byte) 0xA0, (byte) 0x80});
        rejected.put("beyond.txt", new byte[] {'a', (byte) 0xF4, (byte) 0x90, (byte) 0x80, (byte) 0x80});
        rejected.put("cut.txt", new byte[] {'a', (byte) 0xE2, (byte) 0x80});
        rejected.put("nul-at-end.txt", new byte[] {'a', 'b', 0});
        rejected.put("utf16.txt", new byte[] {(byte) 0xFF, (byte) 0xFE, 'a', 0});
        rejected.put("types-only.docx", Samples.zipOf(Map.of("[Content_Types].xml", "<Types/>")));
        rejected.put("lowercase-types.docx", Samples.zipOf(Map.of("[content_types].xml", "<T/>", "word/a.xml", "x")));
        rejected.put("two-families.docx", Samples.zipOf(Map.of("[Content_Types].xml", "<T/>", "word/a.xml", "x",
                "xl/b.xml", "y")));
        rejected.put("header-only.docx", new byte[] {'P', 'K', 3, 4});
        rejected.put("pdf-then-zip.zip", concat(Samples.pdf(), Samples.zip()));
        rejected.put("trailing-dot.png.", Samples.png());
        rejected.put(".png", Samples.png());
        rejected.put("cyrillic.ехе", Samples.png());
        rejected.put("stream.txt::$DATA", Samples.text("x"));
        rejected.put("archive.svgz", Samples.zip());
        Map<String, String> accepted = new LinkedHashMap<>();
        accepted.put("bom-only.txt", "text/plain");
        accepted.put("max-code-point.txt", "text/plain");
        accepted.put("types-only.zip", "application/zip");
        accepted.put("header-only.zip", "application/zip");
        accepted.put("zip-then-pdf.zip", "application/zip");
        accepted.put("pdf-then-zip.pdf", "application/pdf");
        accepted.put("..png", "image/png");
        Map<String, byte[]> acceptedBytes = Map.of(
                "bom-only.txt", new byte[] {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF},
                "max-code-point.txt", new byte[] {'a', (byte) 0xF4, (byte) 0x8F, (byte) 0xBF, (byte) 0xBF},
                "types-only.zip", Samples.zipOf(Map.of("[Content_Types].xml", "<Types/>")),
                "header-only.zip", new byte[] {'P', 'K', 3, 4},
                "zip-then-pdf.zip", concat(Samples.zip(), Samples.pdf()),
                "pdf-then-zip.pdf", concat(Samples.pdf(), Samples.zip()),
                "..png", Samples.png());
        Snapshot before = snapshot(task);

        SoftAssertions softly = new SoftAssertions();
        rejected.forEach((name, bytes) -> {
            ApiResponse response = AttachmentApi.upload(world.member.browser(), taskAttachmentsPath(task), name, bytes);
            softly.assertThat(response.status()).as("%s — %s", name, response.body()).isEqualTo(415);
            softly.assertThat(response.code()).as(name).isEqualTo("FILE_TYPE_NOT_ALLOWED");
        });
        softly.assertThat(snapshot(task)).as("415 는 아무것도 남기지 않는다").isEqualTo(before);
        accepted.forEach((name, type) -> {
            ApiResponse response = AttachmentApi.upload(world.member.browser(), taskAttachmentsPath(task), name,
                    acceptedBytes.get(name));
            softly.assertThat(response.status()).as("%s — %s", name, response.body()).isEqualTo(201);
            if (response.status() == 201) {
                softly.assertThat(response.<String>json("$.contentType")).as(name).isEqualTo(type);
            }
        });
        softly.assertThat(staging()).isEmpty();
        softly.assertAll();
    }

    // ── CSRF (C-06, D-012a) ────────────────────────────────────────────────────────

    /**
     * 실재 대상에 대한 첨부 쓰기 — 업로드·삭제를 헤더 없이 {@code ?_csrf=<쿠키 값>} 쿼리로, multipart {@code _csrf} 필드로, <b>다른 세션의
     * 토큰</b>을 헤더에, 틀린 토큰을 헤더에 보내면 모두 403 {@code CSRF_INVALID} 이고 아무것도 바뀌지 않는다(D-012a — 토큰은 헤더로만, 그
     * 세션의 쿠키 값과 같아야). 대조군: 자기 헤더면 201·204.
     */
    @Test
    @Tag("C-06")
    void csrfTokensCountOnlyInTheHeaderAndOnlyForTheirOwnSession() {
        String task = TaskApi.createTask(world.member, world.project, "CSRF 첨부");
        String victim = AttachmentApi.uploadToTask(world.member, task, "지킬 것.png", Samples.png());
        Client noHeader = world.member.browser().withoutCsrfHeader();
        String ownToken = world.member.browser().csrfToken();
        String otherToken = world.viewer.browser().csrfToken();
        Snapshot before = snapshot(task);

        List<ApiResponse> forged = new ArrayList<>();
        forged.add(noHeader.perform(HttpMethod.POST, AttachmentApi.multipartRequest(
                taskAttachmentsPath(task) + "?_csrf=" + ownToken, filePart())));
        forged.add(noHeader.perform(HttpMethod.POST, AttachmentApi.multipartRequest(taskAttachmentsPath(task),
                AttachmentApi.textPart("_csrf", ownToken), filePart())));
        forged.add(noHeader.perform(HttpMethod.POST, AttachmentApi.multipartRequest(taskAttachmentsPath(task), filePart())
                .header(Client.CSRF_HEADER, otherToken)));
        forged.add(noHeader.perform(HttpMethod.POST, AttachmentApi.multipartRequest(taskAttachmentsPath(task), filePart())
                .header(Client.CSRF_HEADER, ownToken + "x")));
        forged.add(noHeader.perform(HttpMethod.DELETE, MockMvcRequestBuilders.delete(attachmentPath(victim) + "?_csrf="
                + ownToken)));
        forged.add(noHeader.perform(HttpMethod.DELETE, MockMvcRequestBuilders.delete(attachmentPath(victim))
                .header(Client.CSRF_HEADER, otherToken)));
        forged.add(noHeader.perform(HttpMethod.DELETE, MockMvcRequestBuilders.delete(attachmentPath(victim))
                .contentType(MediaType.APPLICATION_FORM_URLENCODED).content("_csrf=" + ownToken)));

        SoftAssertions softly = new SoftAssertions();
        forged.forEach(response -> softly.assertThat(response.code()).as(response.body()).isEqualTo("CSRF_INVALID"));
        softly.assertThat(snapshot(task)).as("위조 요청은 아무것도 바꾸지 않는다").isEqualTo(before);
        softly.assertThat(AttachmentApi.send(world.member.browser(), taskAttachmentsPath(task), filePart()).status())
                .as("대조군 — 자기 헤더").isEqualTo(201);
        softly.assertThat(AttachmentApi.delete(world.member.browser(), victim).status()).as("대조군 — 자기 헤더")
                .isEqualTo(204);
        softly.assertAll();
    }

    // ── 디스크 사용의 상한 (P6-S-01) ───────────────────────────────────────────────────

    /**
     * <b>P6-S-01 회귀 — 고친 동작(D-078)</b>: 처음에는 "지운 첨부의 파일이 남는다"를 고정한 재현이었다(삭제는 메타데이터만 소프트 삭제 — 그런데
     * 개수 상한(Task 100 — D-048 A-23)은 <b>삭제되지 않은</b> 첨부만 세서, 올리고 지우기를 되풀이하면 한 Task 에 상한을 넘는 파일이 쌓였다).
     * 이제 삭제가 커밋되면 그 바이너리를 지운다 — 같은 공격(가입만 하면 생기는 개인 워크스페이스, 다른 권한 불필요)을 {@value #CYCLES} 번
     * (상한 100 초과) 해도 디스크에 남는 지운 첨부의 파일·바이트는 0 이고, 메타데이터 행은 소프트 삭제로 남는다. 남은 경로(Task 를 늘려
     * Task 당 100 × 20MB 씩 쌓기 — 사용자·워크스페이스 용량 상한·업로드 레이트 리밋)는 Phase 8(D-078).
     */
    @Test
    @Tag("P6-S-01")
    void p6s01DeletedAttachmentBytesLeaveTheDiskOnceTheDeletionCommits() {
        RegisteredUser anyone = api.register("p6s01-anyone");
        String personalProject = anyone.browser().get("/api/v1/projects?workspaceId=" + anyone.personalWorkspaceId())
                .expectStatus(200).<List<String>>json("$.items[*].id").getFirst();
        String task = TaskApi.createTask(anyone, personalProject, "디스크");
        long bytes = 0;
        for (int i = 0; i < CYCLES; i++) {
            byte[] content = concat(Samples.png(), ascii("cycle-" + i));
            String id = AttachmentApi.uploadToTask(anyone, task, "cycle-" + i + ".png", content);
            AttachmentApi.delete(anyone.browser(), id).expectStatus(204);
            bytes += content.length;
        }

        List<String> keys = jdbc.sql("SELECT storage_key FROM attachments WHERE task_id = ?").param(task)
                .query(String.class).list();
        long stillOnDisk = keys.stream().filter(key -> Files.exists(attachmentStorageRoot().resolve(key))).count();
        long diskBytes = keys.stream().mapToLong(key -> size(attachmentStorageRoot().resolve(key))).sum();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM attachments WHERE task_id = ? AND deleted_at IS NULL").param(task)
                .query(Integer.class).single()).as("남은(삭제되지 않은) 첨부 — 상한 판정이 보는 수").isZero();
        assertThat(keys).as("메타데이터는 소프트 삭제 — 행은 %d 개 그대로(상한 %d 초과)", CYCLES, AttachmentPolicies.MAX_PER_TASK)
                .hasSize(CYCLES);
        assertThat(bytes).as("올린 바이트(대조)").isPositive();
        assertThat(stillOnDisk).as("P6-S-01 고침(D-078): 지운 첨부의 파일은 디스크에 하나도 남지 않는다").isZero();
        assertThat(diskBytes).as("그 바이트도 0").isZero();
        String more = AttachmentApi.upload(anyone.browser(), taskAttachmentsPath(task), "more.png", Samples.png())
                .expectStatus(201).json("$.id");
        String moreKey = jdbc.sql("SELECT storage_key FROM attachments WHERE id = ?").param(more).query(String.class)
                .single();
        assertThat(attachmentStorageRoot().resolve(moreKey)).as("살아 있는 첨부의 파일은 있다(대조)").exists();
    }

    private static final int CYCLES = AttachmentPolicies.MAX_PER_TASK + 5;

    // ── 로그 (V-12, ADR-008 §6) ─────────────────────────────────────────────────────

    /**
     * 업로드·목록·미리보기·다운로드·거부(415·404·422)·삭제, 그리고 저장 파일이 사라진 500 동안 캡처한 로그에 <b>파일명·파일 내용</b>이 없다
     * (ADR-008 §6 — 로그에는 ID·키만, NFR-010). 감사 로그 {@code details} 에도 파일명이 없다(D-076).
     */
    @Test
    @Tag("V-12")
    void uploadAndDownloadFlowsNeverLogFileNamesOrContents(CapturedOutput output) throws IOException {
        String canary = "canary" + UUID.randomUUID().toString().substring(0, 8);
        String task = TaskApi.createTask(world.member, world.project, "로그");
        String name = canary + "-보고서.txt";
        byte[] content = ("CONTENT-" + canary + " 비밀 본문").getBytes(StandardCharsets.UTF_8);
        String id = AttachmentApi.uploadToTask(world.member, task, name, content);
        world.viewer.browser().get(taskAttachmentsPath(task)).expectStatus(200);
        AttachmentApi.preview(world.viewer.browser(), id).expectProblem(422, "PREVIEW_NOT_SUPPORTED");
        AttachmentApi.download(world.viewer.browser(), id).expectOk();
        AttachmentApi.download(world.outsider.browser(), id).expectProblem(404, "RESOURCE_NOT_FOUND");
        AttachmentApi.upload(world.member.browser(), taskAttachmentsPath(task), canary + "-실행.exe", content)
                .expectProblem(415, "FILE_TYPE_NOT_ALLOWED");
        String gone = AttachmentApi.uploadToTask(world.member, task, canary + "-사라질.txt", content);
        String key = jdbc.sql("SELECT storage_key FROM attachments WHERE id = ?").param(gone).query(String.class).single();
        Files.delete(attachmentStorageRoot().resolve(key));
        AttachmentApi.download(world.viewer.browser(), gone).expectProblem(500, "INTERNAL_ERROR");
        AttachmentApi.delete(world.member.browser(), id).expectStatus(204);

        assertThat(output.getAll()).as("로그에 파일명·내용 없음").doesNotContain(canary);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM audit_logs WHERE event_type = 'ATTACHMENT_DELETED' AND target_id = ?"
                + " AND JSON_SEARCH(details, 'one', CONCAT('%', ?, '%')) IS NOT NULL").param(id).param(canary)
                .query(Integer.class).single()).as("감사 details 에 파일명 없음").isZero();
    }

    // ── 도구 ──────────────────────────────────────────────────────────────────────

    private static MockPart part(String disposition, byte[] content) {
        MockPart part = new MockPart("file", null, content);
        part.getHeaders().set("Content-Disposition", disposition);
        part.getHeaders().setContentType(MediaType.APPLICATION_OCTET_STREAM);
        return part;
    }

    private static MockPart filePart() {
        return AttachmentApi.filePart("file", "위조.png", MediaType.IMAGE_PNG_VALUE, Samples.png());
    }

    private static void assertProtected(SoftAssertions softly, String label, Binary response, String contentType,
            String disposition) {
        softly.assertThat(response.contentType()).as("%s — Content-Type", label).isEqualToIgnoringCase(contentType);
        softly.assertThat(response.contentType()).as("%s — 문서·스크립트 형식이 아니다", label)
                .doesNotContainIgnoringCase("html").doesNotContainIgnoringCase("svg").doesNotContainIgnoringCase("xml+")
                .doesNotContainIgnoringCase("javascript");
        softly.assertThat(response.headers("X-Content-Type-Options")).as(label).containsExactly("nosniff");
        softly.assertThat(response.headers("Content-Security-Policy")).as(label)
                .containsExactly("sandbox; default-src 'none'");
        softly.assertThat(response.headers("Cache-Control")).as(label).containsExactly("private, no-store");
        softly.assertThat(response.header("Content-Disposition")).as(label).startsWith(disposition + "; filename*=UTF-8''");
    }

    /** RFC 5987 값의 퍼센트 디코드(UTF-8, {@code +} 는 그대로 — {@code URLDecoder} 와 다르다). */
    private static String decodeRfc5987(String value) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '%') {
                bytes.write(Integer.parseInt(value.substring(i + 1, i + 3), 16));
                i += 2;
            } else {
                bytes.write(c);
            }
        }
        return bytes.toString(StandardCharsets.UTF_8);
    }

    /** 대상 Task 의 첨부 행 수와 저장소 파일 수. */
    private record Snapshot(int rows, int files) {
    }

    private Snapshot snapshot(String task) {
        return new Snapshot(jdbc.sql("SELECT COUNT(*) FROM attachments WHERE task_id = ?").param(task).query(Integer.class)
                .single(), Phase6AttachmentAccessSecurityTest.storedFiles());
    }

    /** 저장소 임시 영역의 파일 — 요청이 끝나면 늘 비어 있다. */
    private static List<Path> staging() {
        Path staging = attachmentStorageRoot().resolve(".staging");
        if (!Files.isDirectory(staging)) {
            return List.of();
        }
        try (Stream<Path> paths = Files.list(staging)) {
            return paths.toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static long size(Path path) {
        try {
            return Files.exists(path) ? Files.size(path) : 0;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
