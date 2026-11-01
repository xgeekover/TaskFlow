package com.taskflow.support.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.support.contract.ContractValidator;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockPart;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/**
 * 첨부 오퍼레이션을 <b>실제 API 로</b> 부르는 테스트 단계(P6-T01) + 형식별 표본 바이트({@link Samples}). 업로드·목록·삭제 응답은
 * {@link Client} 가 계약으로 검증한다. 미리보기·다운로드의 <b>성공</b> 응답은 바이너리라 계약 검증기(JSON 스키마 검증)를 거칠 수 없어
 * ({@code ContractValidator} 는 본문을 JSON 으로 본다) {@link Binary} 로 받고, 계약이 정한 헤더 네 개({@code Content-Disposition}·
 * {@code X-Content-Type-Options}·{@code Content-Security-Policy}·{@code Cache-Control})가 있는지를 여기서 대신 본다 — 오류(problem)
 * 응답은 그대로 계약 검증을 거친다. 댓글 첨부(P6-T02)는 경로만 다르고 같은 형식이다({@link #commentAttachmentsPath}).
 */
public final class AttachmentApi {

    /** 계약 {@code previewAttachment}·{@code downloadAttachment} 의 200 응답 헤더. */
    public static final List<String> CONTENT_RESPONSE_HEADERS = List.of("Content-Disposition", "X-Content-Type-Options",
            "Content-Security-Policy", "Cache-Control");

    private AttachmentApi() {
    }

    public static String taskAttachmentsPath(String taskId) {
        return "/api/v1/tasks/" + taskId + "/attachments";
    }

    public static String commentAttachmentsPath(String commentId) {
        return "/api/v1/comments/" + commentId + "/attachments";
    }

    public static String attachmentPath(String attachmentId) {
        return "/api/v1/attachments/" + attachmentId;
    }

    public static String previewPath(String attachmentId) {
        return attachmentPath(attachmentId) + "/preview";
    }

    public static String downloadPath(String attachmentId) {
        return attachmentPath(attachmentId) + "/download";
    }

    // ── 업로드 ───────────────────────────────────────────────────────────────────

    /** {@code file} 파트 하나 — 파트의 Content-Type 은 {@code application/octet-stream}(서버는 보지 않는다). 상태는 단언하지 않는다. */
    public static ApiResponse upload(Client browser, String path, String fileName, byte[] content) {
        return upload(browser, path, fileName, MediaType.APPLICATION_OCTET_STREAM_VALUE, content);
    }

    /** 파트의 Content-Type 을 정해(위조 시험) 업로드. */
    public static ApiResponse upload(Client browser, String path, String fileName, String partContentType,
            byte[] content) {
        return send(browser, path, filePart("file", fileName, partContentType, content));
    }

    /**
     * multipart 요청을 파트로 꾸며 보낸다(파트 여러 개·이름 다른 파트·텍스트 파트 등) — 쿠키·CSRF 헤더·원격 주소·계약 검증은
     * {@link Client} 가 한다. 요청은 보통의 MockMvc 요청에 {@code multipart/form-data} Content-Type 과 서블릿 {@code Part} 를 붙인 것이라
     * 서버에서는 운영과 같은 Spring 경로({@code StandardServletMultipartResolver} → {@code StandardMultipartHttpServletRequest} — 파트의
     * {@code Content-Disposition} 헤더를 Spring 이 해석)를 탄다. 크기 상한은 서블릿 컨테이너가 강제하므로 MockMvc 에는 없다(실제 HTTP
     * 테스트 — 테스트 전략 E-10).
     */
    public static ApiResponse send(Client browser, String path, MockPart... parts) {
        return browser.perform(HttpMethod.POST, multipartRequest(path, parts));
    }

    /** 파트를 붙인 POST 요청(보내지 않음) — 상태·헤더를 직접 다루는 시험용. */
    public static MockHttpServletRequestBuilder multipartRequest(String path, MockPart... parts) {
        return MockMvcRequestBuilders.post(path)
                .contentType(MediaType.MULTIPART_FORM_DATA_VALUE + "; boundary=taskflow-test-boundary")
                .with(request -> {
                    for (MockPart part : parts) {
                        request.addPart(part);
                    }
                    return request;
                });
    }

    /**
     * 파일 파트 — {@code Content-Disposition: form-data; name="<name>"; filename*=UTF-8''<퍼센트 인코딩>}(RFC 5987 — 제어 문자·따옴표·
     * 서식 문자도 그대로 서버에 닿는다). {@code fileName} 이 null 이면 파일명 없는 파트(= 텍스트 필드로 해석된다).
     */
    public static MockPart filePart(String name, String fileName, String contentType, byte[] content) {
        MockPart part = new MockPart(name, null, content);
        String disposition = "form-data; name=\"" + name + "\"";
        if (fileName != null) {
            disposition += "; filename*=UTF-8''" + percentEncode(fileName);
        }
        part.getHeaders().set("Content-Disposition", disposition);
        part.getHeaders().setContentType(MediaType.parseMediaType(contentType));
        return part;
    }

    /** 텍스트 필드 파트(파일명 없음) — 예: {@code _csrf}. */
    public static MockPart textPart(String name, String value) {
        MockPart part = new MockPart(name, value.getBytes(StandardCharsets.UTF_8));
        part.getHeaders().setContentType(MediaType.TEXT_PLAIN);
        return part;
    }

    /** RFC 5987 퍼센트 인코딩(UTF-8 바이트마다, attr-char 만 그대로). */
    public static String percentEncode(String value) {
        StringBuilder encoded = new StringBuilder();
        for (byte raw : value.getBytes(StandardCharsets.UTF_8)) {
            int b = raw & 0xFF;
            boolean attrChar = (b >= 'a' && b <= 'z') || (b >= 'A' && b <= 'Z') || (b >= '0' && b <= '9')
                    || "!#$&+-.^_`|~".indexOf(b) >= 0;
            encoded.append(attrChar ? String.valueOf((char) b) : String.format("%%%02X", b));
        }
        return encoded.toString();
    }

    /** Task 에 업로드하고(201 단언) 첨부 ID 를 돌려준다. */
    public static String uploadToTask(RegisteredUser actor, String taskId, String fileName, byte[] content) {
        return upload(actor.browser(), taskAttachmentsPath(taskId), fileName, content).expectStatus(201).json("$.id");
    }

    /** 댓글에 업로드(응답은 단언하지 않는다 — P6-T02). */
    public static ApiResponse uploadToComment(Client browser, String commentId, String fileName, byte[] content) {
        return upload(browser, commentAttachmentsPath(commentId), fileName, content);
    }

    /** 댓글에 업로드하고(201 단언) 첨부 ID 를 돌려준다(P6-T02). */
    public static String uploadToComment(RegisteredUser actor, String commentId, String fileName, byte[] content) {
        return uploadToComment(actor.browser(), commentId, fileName, content).expectStatus(201).json("$.id");
    }

    // ── 목록·삭제 ─────────────────────────────────────────────────────────────────

    /** {@code listTaskAttachments} 의 {@code items}(200 단언). */
    public static List<Map<String, Object>> list(RegisteredUser viewer, String taskId) {
        return viewer.browser().get(taskAttachmentsPath(taskId)).expectStatus(200).json("$.items");
    }

    /** 삭제(상태는 단언하지 않는다). */
    public static ApiResponse delete(Client browser, String attachmentId) {
        return browser.delete(attachmentPath(attachmentId));
    }

    // ── 미리보기·다운로드 (바이너리) ─────────────────────────────────────────────────────

    public static Binary preview(Client browser, String attachmentId) {
        return fetch(browser, previewPath(attachmentId));
    }

    public static Binary download(Client browser, String attachmentId) {
        return fetch(browser, downloadPath(attachmentId));
    }

    /** GET 바이너리 — 성공은 계약 헤더 네 개가 있는지, 실패는 problem 이 계약을 지키는지 본다. */
    public static Binary fetch(Client browser, String path) {
        MvcResult result = browser.performOutsideContract(HttpMethod.GET, MockMvcRequestBuilders.get(path));
        MockHttpServletResponse raw = result.getResponse();
        Binary binary = new Binary(raw.getStatus(), raw.getContentAsByteArray(), raw);
        if (binary.isProblem()) {
            ContractValidator.shared().assertConforms("GET", path, raw.getStatus(), raw.getContentType(),
                    binary.text(), raw::getHeader);
        } else if (raw.getStatus() == 200) {
            for (String header : CONTENT_RESPONSE_HEADERS) {
                assertThat(raw.getHeaders(header)).as("계약 응답 헤더 %s — %s", header, path).hasSize(1);
            }
        }
        return binary;
    }

    /** 미리보기·다운로드 응답. */
    public record Binary(int status, byte[] body, MockHttpServletResponse raw) {

        public String header(String name) {
            return raw.getHeader(name);
        }

        public List<String> headers(String name) {
            return raw.getHeaders(name);
        }

        public String contentType() {
            return raw.getContentType();
        }

        public boolean isProblem() {
            String type = raw.getContentType();
            return type != null && type.startsWith(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        }

        public String text() {
            return new String(body, StandardCharsets.UTF_8);
        }

        /** problem 의 {@code code}(problem 이 아니면 null). */
        public String code() {
            return isProblem() ? JsonPath.read(text(), "$.code") : null;
        }

        /** problem 본문(`traceId`·`instance` 제외) — problem 이 아니면 빈 맵(비교가 "없음"으로 실패하게). */
        public Map<String, Object> problemWithoutTraceAndInstance() {
            if (!isProblem()) {
                return Map.of();
            }
            Map<String, Object> problem = new LinkedHashMap<>(JsonPath.<Map<String, Object>>read(text(), "$"));
            problem.remove("traceId");
            problem.remove("instance");
            return problem;
        }

        public Binary expectProblem(int expectedStatus, String expectedCode) {
            assertThat(status).as("응답 상태 — 본문: %s", text()).isEqualTo(expectedStatus);
            assertThat(code()).as("problem code — 본문: %s", text()).isEqualTo(expectedCode);
            return this;
        }

        public Binary expectOk() {
            assertThat(status).as("응답 상태 — 본문: %s", isProblem() ? text() : "(바이너리)").isEqualTo(200);
            return this;
        }
    }

    // ── 형식별 표본 ────────────────────────────────────────────────────────────────

    /** 형식별 최소 표본 — 서버는 이미지를 디코드하지 않으므로 시그니처·구조만 맞으면 된다(실제 1×1 이미지·OOXML 목록). */
    public static final class Samples {

        private Samples() {
        }

        /** 실제 1×1 PNG. */
        public static byte[] png() {
            return Base64.getDecoder().decode(
                    "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNkYAAAAAYAAjCB0C8AAAAASUVORK5CYII=");
        }

        public static byte[] jpeg() {
            return concat(new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0x00, 0x10},
                    ascii("JFIF"), new byte[] {0x00, 0x01, 0x01, 0x00, 0x00, 0x01, 0x00, 0x01, 0x00, 0x00,
                        (byte) 0xFF, (byte) 0xD9});
        }

        /** 실제 1×1 GIF. */
        public static byte[] gif() {
            return Base64.getDecoder().decode("R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7");
        }

        public static byte[] webp() {
            byte[] chunk = concat(ascii("VP8L"), new byte[] {5, 0, 0, 0, 0x2F, 0, 0, 0, 0, 0});
            return concat(ascii("RIFF"), le32(4 + chunk.length), ascii("WEBP"), chunk);
        }

        public static byte[] pdf() {
            return ascii("%PDF-1.4\n1 0 obj << /Type /Catalog >> endobj\ntrailer << /Root 1 0 R >>\n%%EOF\n");
        }

        public static byte[] text(String content) {
            return content.getBytes(StandardCharsets.UTF_8);
        }

        public static byte[] zip() {
            return zipOf(Map.of("readme.txt", "hello", "data/values.csv", "a,b\n1,2\n"));
        }

        public static byte[] docx() {
            return zipOf(Map.of("[Content_Types].xml", "<Types/>", "_rels/.rels", "<Relationships/>",
                    "word/document.xml", "<w:document/>"));
        }

        public static byte[] xlsx() {
            return zipOf(Map.of("[Content_Types].xml", "<Types/>", "_rels/.rels", "<Relationships/>",
                    "xl/workbook.xml", "<workbook/>"));
        }

        public static byte[] pptx() {
            return zipOf(Map.of("[Content_Types].xml", "<Types/>", "_rels/.rels", "<Relationships/>",
                    "ppt/presentation.xml", "<p:presentation/>"));
        }

        /** 항목 이름 → 내용(UTF-8)으로 실제 ZIP 을 만든다(순서는 이름순 — 결정적). */
        public static byte[] zipOf(Map<String, String> entries) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
                for (String name : entries.keySet().stream().sorted().toList()) {
                    zip.putNextEntry(new ZipEntry(name));
                    zip.write(entries.get(name).getBytes(StandardCharsets.UTF_8));
                    zip.closeEntry();
                }
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return bytes.toByteArray();
        }

        public static byte[] ascii(String text) {
            return text.getBytes(StandardCharsets.US_ASCII);
        }

        public static byte[] concat(byte[]... parts) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            for (byte[] part : parts) {
                bytes.writeBytes(part);
            }
            return bytes.toByteArray();
        }

        private static byte[] le32(int value) {
            return new byte[] {(byte) value, (byte) (value >> 8), (byte) (value >> 16), (byte) (value >> 24)};
        }
    }
}
