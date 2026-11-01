package com.taskflow.attachment;

import static com.taskflow.support.api.AttachmentApi.filePart;
import static com.taskflow.support.api.AttachmentApi.taskAttachmentsPath;
import static com.taskflow.support.api.AttachmentApi.textPart;
import static com.taskflow.support.api.AttachmentApi.upload;
import static com.taskflow.support.api.AttachmentApi.Samples.ascii;
import static com.taskflow.support.api.AttachmentApi.Samples.concat;
import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import com.taskflow.attachment.application.AttachmentQueryService;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.SqlStatementCounter;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.AttachmentApi;
import com.taskflow.support.api.AttachmentApi.Binary;
import com.taskflow.support.api.AttachmentApi.Samples;
import com.taskflow.support.api.Client;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.text.Normalizer;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/**
 * 업로드 — 형식별 판별·저장·응답·활동 이력·저장소, 공격 입력(테스트 전략 U-01~U-07·U-10·U-17·U-18), multipart 모양(계약
 * {@code AttachmentUploadForm} — {@code file} 하나). 크기 경계(U-08·U-09)·깨진 multipart 는 실제 HTTP
 * ({@link AttachmentUploadLimitHttpIntegrationTest}). 거부된 요청은 행·파일·임시 파일을 남기지 않는다.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AttachmentUploadIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    AttachmentQueryService queries;

    private ProjectWorld world;

    @BeforeAll
    void createWorld() {
        world = ProjectWorld.create(new TestApi(mockMvc), "att-upload");
    }

    // ── 정상 경로 ──────────────────────────────────────────────────────────────────

    @Test
    void memberUploadsAPngAndGetsTheContractRepresentationWithoutStorageDetails() throws Exception {
        String task = task("첨부 받을 업무");
        long taskVersion = TaskApi.version(world.pmember1(), task);
        byte[] png = Samples.png();
        Set<String> before = StorageFiles.all();

        ApiResponse response = upload(member(), taskAttachmentsPath(task), "사진.png", png).expectStatus(201);

        String id = response.json("$.id");
        assertThat(response.<String>json("$.taskId")).isEqualTo(task);
        assertThat((Object) response.json("$.commentId")).isNull();
        assertThat(response.<String>json("$.fileName")).isEqualTo("사진.png");
        assertThat(response.<String>json("$.contentType")).isEqualTo("image/png");
        assertThat(response.<Integer>json("$.sizeBytes")).isEqualTo(png.length);
        assertThat(response.<Boolean>json("$.previewable")).isTrue();
        assertThat(response.<String>json("$.uploadedBy.id")).isEqualTo(world.pmember1().id().toString());
        assertThat(response.<String>json("$.uploadedBy.displayName")).isEqualTo(world.pmember1().displayName());
        assertThat(response.jsonMap()).containsOnlyKeys("id", "taskId", "commentId", "fileName", "contentType",
                "sizeBytes", "previewable", "uploadedBy", "createdAt");

        Map<String, Object> row = jdbc.sql("SELECT storage_key, content_type, size_bytes, sha256, uploaded_by"
                + " FROM attachments WHERE id = ?").param(id).query().singleRow();
        String key = (String) row.get("storage_key");
        assertThat(key).isEqualTo(id.substring(32, 34) + "/" + id.substring(34, 36) + "/" + id);
        assertThat(response.body()).as("저장 키·경로는 응답에 없다").doesNotContain(key).doesNotContain("storage")
                .doesNotContain(StorageFiles.root().toString());
        assertThat((byte[]) row.get("sha256")).isEqualTo(MessageDigest.getInstance("SHA-256").digest(png));
        assertThat(Files.readAllBytes(StorageFiles.of(key))).isEqualTo(png);
        Set<String> created = new TreeSet<>(StorageFiles.all());
        created.removeAll(before);
        assertThat(created).as("파일은 서버 키 위치 하나뿐").containsExactly(key);
        assertThat(StorageFiles.staging()).isEmpty();

        assertThat(TaskApi.version(world.pmember1(), task)).as("Task 행은 바뀌지 않는다(증분 연산)").isEqualTo(taskVersion);
        List<Map<String, Object>> activities = attachmentActivities(task);
        assertThat(activities).hasSize(1);
        assertThat(activities.getFirst()).containsEntry("type", "ATTACHMENT_ADDED").containsEntry("cause", "USER")
                .containsEntry("actor_id", world.pmember1().id().toString());
        assertThat((Object) activities.getFirst().get("old_value")).isNull();
        Map<String, Object> newValue = JsonPath.read((String) activities.getFirst().get("new_value"), "$");
        assertThat(newValue).containsExactly(Map.entry("attachmentId", id), Map.entry("fileName", "사진.png"));

        assertThat(AttachmentApi.list(world.viewer1(), task)).extracting(item -> item.get("id")).containsExactly(id);
    }

    @Test
    void listingIsAConstantNumberOfStatementsWhateverTheNumberOfAttachmentsAndUploaders() throws Exception {
        String few = task("목록 1건");
        upload(member(), taskAttachmentsPath(few), "one.txt", Samples.text("1")).expectStatus(201);
        String many = task("목록 여러 건");
        for (int i = 0; i < 6; i++) {
            Client uploader = i % 2 == 0 ? member() : world.manager1().browser();
            upload(uploader, taskAttachmentsPath(many), i + ".txt", Samples.text("x")).expectStatus(201);
        }

        int one = SqlStatementCounter.measure(() -> queries.listByTask(world.viewer1().id(), UUID.fromString(few)))
                .count();
        int six = SqlStatementCounter.measure(() -> queries.listByTask(world.viewer1().id(), UUID.fromString(many)))
                .count();

        assertThat(six).as("첨부·올린 사람 수와 상관없이 같은 문장 수(N+1 없음 — 이름은 한 문장)").isEqualTo(one);
    }

    @Test
    void everyAllowedFormatIsStoredWithItsDetectedType() {
        String task = task("형식별");
        Map<String, Object[]> samples = new java.util.LinkedHashMap<>();
        samples.put("a.jpg", new Object[] {Samples.jpeg(), "image/jpeg", true});
        samples.put("b.JPEG", new Object[] {Samples.jpeg(), "image/jpeg", true});
        samples.put("c.gif", new Object[] {Samples.gif(), "image/gif", true});
        samples.put("d.webp", new Object[] {Samples.webp(), "image/webp", true});
        samples.put("e.pdf", new Object[] {Samples.pdf(), "application/pdf", false});
        samples.put("f.txt", new Object[] {Samples.text("메모\n"), "text/plain", false});
        samples.put("g.csv", new Object[] {Samples.text("이름,점수\n가,1\n"), "text/csv", false});
        samples.put("h.docx", new Object[] {Samples.docx(),
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document", false});
        samples.put("i.xlsx", new Object[] {Samples.xlsx(),
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", false});
        samples.put("j.pptx", new Object[] {Samples.pptx(),
            "application/vnd.openxmlformats-officedocument.presentationml.presentation", false});
        samples.put("k.zip", new Object[] {Samples.zip(), "application/zip", false});
        samples.put("L.PNG", new Object[] {Samples.png(), "image/png", true});
        samples.put("photo.exe.png", new Object[] {Samples.png(), "image/png", true});

        samples.forEach((name, expected) -> {
            ApiResponse response = upload(member(), taskAttachmentsPath(task), name, (byte[]) expected[0])
                    .expectStatus(201);
            assertThat(response.<String>json("$.contentType")).as(name).isEqualTo(expected[1]);
            assertThat(response.<Boolean>json("$.previewable")).as(name).isEqualTo(expected[2]);
            assertThat(response.<String>json("$.fileName")).as(name).isEqualTo(name);
        });
    }

    // ── 형식 거부 (U-01~U-04, 이중 검사) ─────────────────────────────────────────────────

    @Test
    void disguisedAndForbiddenFilesAre415FileTypeNotAllowed() {
        String task = task("형식 거부");
        byte[] html = ascii("<!doctype html><script>alert(1)</script>");
        Map<String, byte[]> rejected = new java.util.LinkedHashMap<>();
        rejected.put("photo.png", html);                                    // U-01 확장자 위조
        rejected.put("image.svg", ascii("<svg onload=alert(1)></svg>"));    // U-03
        rejected.put("vector.png", ascii("<svg onload=alert(1)></svg>"));
        rejected.put("page.html", html);                                    // U-04
        rejected.put("page.htm", html);
        rejected.put("app.js", ascii("alert(1)"));
        rejected.put("run.sh", ascii("#!/bin/sh\nrm -rf /\n"));
        rejected.put("setup.exe", concat(ascii("MZ"), new byte[] {(byte) 0x90, 0, 3, 0}));
        rejected.put("binary", concat(new byte[] {0x7F}, ascii("ELF"), new byte[] {2, 1, 1, 0}));
        rejected.put("report.pdf.exe", Samples.pdf());                      // 이중 확장자
        rejected.put("report‮fdp.exe", Samples.pdf());                  // RTLO — 정규화 뒤 .exe
        rejected.put("photo", Samples.png());                               // 확장자 없음
        rejected.put("tool.jar", Samples.zip());                            // ZIP 바이트라도 .zip 만
        rejected.put("app.apk", Samples.zip());
        rejected.put("doc.docx", Samples.zip());                            // OOXML 위장 ZIP
        rejected.put("archive.zip", Samples.docx());                        // OOXML 을 .zip 으로
        rejected.put("sheet.docx", Samples.xlsx());
        rejected.put("notes.txt", new byte[] {'a', 0, 'b'});                // NUL — 텍스트 아님
        rejected.put("legacy.txt", "가나다".getBytes(java.nio.charset.Charset.forName("EUC-KR")));
        Set<String> before = StorageFiles.all();

        rejected.forEach((name, bytes) -> {
            ApiResponse response = upload(member(), taskAttachmentsPath(task), name, bytes);
            response.expectProblem(415, "FILE_TYPE_NOT_ALLOWED");
            assertThat(response.<List<Object>>json("$.fieldErrors")).as(name).isEmpty();
        });

        assertThat(rows(task)).isZero();
        assertThat(StorageFiles.all()).as("거부된 업로드는 파일을 남기지 않는다").isEqualTo(before);
    }

    @Test
    void clientContentTypeIsIgnoredAndTheDetectedTypeIsStored() {
        // U-02: 파트 Content-Type 을 image/png 로 위조한 PDF — 저장 형식은 판별값 PDF, 미리보기는 422
        String task = task("Content-Type 위조");
        ApiResponse response = upload(member(), taskAttachmentsPath(task), "report.pdf", MediaType.IMAGE_PNG_VALUE,
                Samples.pdf()).expectStatus(201);

        assertThat(response.<String>json("$.contentType")).isEqualTo("application/pdf");
        assertThat(response.<Boolean>json("$.previewable")).isFalse();
        AttachmentApi.preview(world.viewer1().browser(), response.json("$.id"))
                .expectProblem(422, "PREVIEW_NOT_SUPPORTED");
    }

    /**
     * ADR-008 체크리스트 #3 — 클라이언트가 붙인 이름·형식을 믿지 않는다(U-01·U-02): PDF 바이트를 {@code photo.png} 로, HTML·SVG·PDF 를
     * {@code .png} 이름과 파트 {@code Content-Type: image/png} 로 보내도 415 {@code FILE_TYPE_NOT_ALLOWED} 이고 행·파일(임시 영역 포함)이
     * 남지 않는다. 위 거부 표({@link #disguisedAndForbiddenFilesAre415FileTypeNotAllowed})는 도우미 기본 파트 형식
     * ({@code application/octet-stream})이라 형식을 위조하지 않는다 — 여기서 위조한다. 같은 바이트를 맞는 이름으로 보내면 받는다(대조).
     */
    @Test
    void namesAndPartTypesClaimedByTheClientCannotSmuggleAType() {
        String task = task("이름·형식 위조");
        String path = taskAttachmentsPath(task);
        byte[] html = ascii("<!doctype html><html><script>alert(1)</script></html>");
        byte[] svg = ascii("<svg xmlns=\"http://www.w3.org/2000/svg\" onload=\"alert(1)\"/>");
        Set<String> before = StorageFiles.all();

        upload(member(), path, "photo.png", Samples.pdf()).expectProblem(415, "FILE_TYPE_NOT_ALLOWED");
        Map<String, byte[]> disguised = new java.util.LinkedHashMap<>();
        disguised.put("photo.png", Samples.pdf());
        disguised.put("page.png", html);
        disguised.put("vector.png", svg);
        disguised.put("page.html", html);
        disguised.put("vector.svg", svg);
        disguised.forEach((name, bytes) -> {
            ApiResponse response = upload(member(), path, name, MediaType.IMAGE_PNG_VALUE, bytes);
            response.expectProblem(415, "FILE_TYPE_NOT_ALLOWED");
            assertThat(response.<List<Object>>json("$.fieldErrors")).as(name).isEmpty();
        });

        assertThat(rows(task)).as("행 없음").isZero();
        assertThat(StorageFiles.all()).as("파일·임시 파일 없음").isEqualTo(before);
        assertThat(upload(member(), path, "real.pdf", MediaType.IMAGE_PNG_VALUE, Samples.pdf()).expectStatus(201)
                .<String>json("$.contentType")).as("대조: 맞는 이름이면 받고 형식은 판별값").isEqualTo("application/pdf");
    }

    /**
     * ADR-008 체크리스트 #7 — 미리보기는 래스터 이미지만: ZIP(과 PDF·DOCX·TXT)의 미리보기 요청은 422 {@code PREVIEW_NOT_SUPPORTED}
     * problem 이고 인라인으로 서빙되지 않는다 — {@code Content-Disposition}(inline) 헤더가 없고 본문에 파일 바이트가 없다(problem JSON 뿐).
     * 다운로드는 그대로 된다(대조).
     */
    @Test
    void nonRasterPreviewsAre422WithoutServingTheBytesInline() {
        String task = task("미리보기 거부");
        Map<String, byte[]> files = new java.util.LinkedHashMap<>();
        files.put("archive.zip", Samples.zip());
        files.put("report.pdf", Samples.pdf());
        files.put("letter.docx", Samples.docx());
        files.put("notes.txt", Samples.text("미리보기 금지 본문"));

        files.forEach((name, bytes) -> {
            String id = AttachmentApi.uploadToTask(world.pmember1(), task, name, bytes);
            Binary preview = AttachmentApi.preview(world.viewer1().browser(), id).expectProblem(422,
                    "PREVIEW_NOT_SUPPORTED");
            assertThat(preview.header("Content-Disposition")).as("%s — inline 으로 서빙하지 않는다", name).isNull();
            assertThat(preview.contentType()).as(name).startsWith(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
            assertThat(Collections.indexOfSubList(bytesOf(preview.body()), bytesOf(bytes)))
                    .as("%s — 본문에 파일 바이트가 없다", name).isEqualTo(-1);
            assertThat(AttachmentApi.download(world.viewer1().browser(), id).expectOk().body()).as("대조 — %s", name)
                    .isEqualTo(bytes);
        });
    }

    private static List<Byte> bytesOf(byte[] bytes) {
        List<Byte> list = new java.util.ArrayList<>(bytes.length);
        for (byte b : bytes) {
            list.add(b);
        }
        return list;
    }

    @Test
    void polyglotIsServedOnlyBehindTheProtectiveHeaders() {
        // U-05: GIF + JS — GIF 로 판별돼 허용되지만 응답은 nosniff·CSP sandbox, 다운로드는 attachment
        String task = task("다중 형식");
        byte[] polyglot = concat(Samples.gif(), ascii("*/=1;alert(document.domain)//"));
        String id = upload(member(), taskAttachmentsPath(task), "anim.gif", polyglot).expectStatus(201).json("$.id");

        Binary preview = AttachmentApi.preview(world.viewer1().browser(), id).expectOk();
        assertThat(preview.contentType()).isEqualTo("image/gif");
        assertThat(preview.header("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(preview.header("Content-Security-Policy")).isEqualTo("sandbox; default-src 'none'");
        assertThat(preview.header("Content-Disposition")).isEqualTo("inline; filename*=UTF-8''anim.gif");
        assertThat(preview.header("Cache-Control")).isEqualTo("private, no-store");
        Binary download = AttachmentApi.download(world.viewer1().browser(), id).expectOk();
        assertThat(download.header("Content-Disposition")).isEqualTo("attachment; filename*=UTF-8''anim.gif");
        assertThat(download.body()).isEqualTo(polyglot);
    }

    // ── 파일명 (U-06·U-07·U-18) ──────────────────────────────────────────────────────

    @Test
    void fileNamesAreNormalisedAndNeverReachTheStoragePath() {
        String task = task("파일명 정규화");
        Map<String, String> expected = new java.util.LinkedHashMap<>();
        expected.put("../../etc/passwd.txt", "....etcpasswd.txt");
        expected.put("..\\..\\notes.txt", "....notes.txt");
        expected.put("/abs/a.txt", "absa.txt");
        expected.put("a\u0000b.txt", "ab.txt");
        expected.put("a\r\nSet-Cookie: x=y.png", "aSet-Cookie: x=y.png");
        expected.put("in‪vo​i﻿ce.pdf", "invoice.pdf");
        expected.put("  　공백.txt  ", "공백.txt");
        expected.put(Normalizer.normalize("한글.txt", Normalizer.Form.NFD), "한글.txt");
        expected.put("a".repeat(300) + ".txt", "a".repeat(251) + ".txt");
        expected.put("😀".repeat(300) + ".txt", "😀".repeat(251) + ".txt");
        Set<String> before = StorageFiles.all();

        expected.forEach((submitted, normalized) -> {
            byte[] content = submitted.endsWith(".png") ? Samples.png()
                    : submitted.endsWith(".pdf") ? Samples.pdf() : Samples.text("본문");
            ApiResponse response = upload(member(), taskAttachmentsPath(task), submitted, content).expectStatus(201);
            String fileName = response.json("$.fileName");
            assertThat(fileName).as(submitted).isEqualTo(normalized);
            assertThat(fileName).doesNotContain("/", "\\", "\r", "\n", "\u0000", "‮");
            String key = jdbc.sql("SELECT storage_key FROM attachments WHERE id = ?").param(response.<String>json("$.id"))
                    .query(String.class).single();
            assertThat(key).as("저장 키는 파일명과 무관").doesNotContain("etc").doesNotContain("passwd")
                    .matches("[0-9a-f]{2}/[0-9a-f]{2}/[0-9a-f-]{36}");
            Binary download = AttachmentApi.download(member(), response.json("$.id")).expectOk();
            assertThat(download.headers("Content-Disposition")).hasSize(1);
            assertThat(download.header("Content-Disposition")).doesNotContain("\r", "\n", "\"");
        });

        Set<String> created = new TreeSet<>(StorageFiles.all());
        created.removeAll(before);
        assertThat(created).as("저장소 루트 밖·임시 영역에 생긴 파일 없음, 키 위치에만").hasSize(expected.size())
                .allMatch(path -> path.matches("[0-9a-f]{2}/[0-9a-f]{2}/[0-9a-f-]{36}"));
    }

    @Test
    void namesThatBecomeEmptyAre400InvalidValue() {
        String task = task("빈 파일명");
        for (String submitted : List.of("   ", "///", "\\\\", "\u0007", "‮​", "")) {
            ApiResponse response = upload(member(), taskAttachmentsPath(task), submitted, Samples.text("x"))
                    .expectProblem(400, "VALIDATION_FAILED");
            assertThat(response.<String>json("$.fieldErrors[0].field")).as("[%s]", submitted).isEqualTo("file");
            assertThat(response.<String>json("$.fieldErrors[0].code")).as("[%s]", submitted).isEqualTo("INVALID_VALUE");
        }
        assertThat(rows(task)).isZero();
    }

    // ── multipart 모양 (U-10·U-17, 계약 AttachmentUploadForm) ─────────────────────────────────

    @Test
    void emptyFileAndMissingFilePartAre400Required() {
        String task = task("빈 파일");
        String path = taskAttachmentsPath(task);
        assertRequired(upload(member(), path, "empty.png", new byte[0]));
        assertRequired(AttachmentApi.send(member(), path));
        assertRequired(AttachmentApi.send(member(), path, textPart("file", "파일명 없는 파트는 파일이 아니다")));
        assertRequired(AttachmentApi.send(member(), path, filePart("other", "a.png", "image/png", Samples.png()),
                textPart("note", "x")).expectStatus(400));
        assertThat(rows(task)).isZero();
    }

    @Test
    void exactlyOneFilePartIsAccepted() {
        String task = task("파트 개수");
        String path = taskAttachmentsPath(task);

        ApiResponse two = AttachmentApi.send(member(), path, filePart("file", "a.png", "image/png", Samples.png()),
                filePart("file", "b.png", "image/png", Samples.png())).expectProblem(400, "VALIDATION_FAILED");
        assertThat(two.<String>json("$.fieldErrors[0].field")).isEqualTo("file");
        assertThat(two.<String>json("$.fieldErrors[0].code")).isEqualTo("INVALID_FORMAT");

        ApiResponse unknown = AttachmentApi.send(member(), path, filePart("file", "a.png", "image/png", Samples.png()),
                filePart("extra", "b.png", "image/png", Samples.png())).expectProblem(400, "VALIDATION_FAILED");
        assertThat(unknown.<String>json("$.fieldErrors[0].field")).isEqualTo("extra");
        assertThat(unknown.<String>json("$.fieldErrors[0].code")).isEqualTo("UNKNOWN_FIELD");
        assertThat(rows(task)).isZero();

        // 텍스트 파트는 쿼리 파라미터처럼 읽지 않는다 — _csrf 필드가 있어도(헤더가 있으면) 업로드는 된다(D-012a)
        AttachmentApi.send(member(), path, textPart("_csrf", "ignored"),
                filePart("file", "a.png", "image/png", Samples.png())).expectStatus(201);
    }

    @Test
    void requestThatIsNotMultipartIs415UnsupportedMediaType() {
        String task = task("JSON 업로드");
        member().post(taskAttachmentsPath(task), Map.of("file", "x")).expectProblem(415, "UNSUPPORTED_MEDIA_TYPE");
        member().perform(HttpMethod.POST, MockMvcRequestBuilders.post(taskAttachmentsPath(task))
                .contentType(MediaType.TEXT_PLAIN).content("x")).expectProblem(415, "UNSUPPORTED_MEDIA_TYPE");
        assertThat(rows(task)).isZero();
    }

    @Test
    void uploadWithoutTheCsrfHeaderIsRejectedBeforeAnything() {
        String task = task("CSRF");
        AttachmentApi.send(member().withoutCsrfHeader(), taskAttachmentsPath(task), textPart("_csrf",
                member().csrfToken()), filePart("file", "a.png", "image/png", Samples.png()))
                .expectProblem(403, "CSRF_INVALID");
        assertThat(rows(task)).isZero();
    }

    // ── 도구 ──────────────────────────────────────────────────────────────────────

    private static void assertRequired(ApiResponse response) {
        response.expectProblem(400, "VALIDATION_FAILED");
        assertThat(response.<String>json("$.fieldErrors[0].field")).isEqualTo("file");
        assertThat(response.<String>json("$.fieldErrors[0].code")).isEqualTo("REQUIRED");
    }

    private Client member() {
        return world.pmember1().browser();
    }

    private String task(String title) {
        return TaskApi.createTask(world.pmember1(), world.p1(), title);
    }

    private int rows(String task) {
        return jdbc.sql("SELECT COUNT(*) FROM attachments WHERE task_id = ?").param(task).query(Integer.class).single();
    }

    private List<Map<String, Object>> attachmentActivities(String task) {
        return jdbc.sql("SELECT type, cause, CAST(actor_id AS CHAR) AS actor_id, old_value, new_value FROM task_activities"
                        + " WHERE task_id = ? AND type LIKE 'ATTACHMENT%' ORDER BY created_at, id")
                .param(task).query().listOfRows();
    }
}
