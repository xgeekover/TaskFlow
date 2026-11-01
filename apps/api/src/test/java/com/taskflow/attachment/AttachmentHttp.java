package com.taskflow.attachment;

import com.jayway.jsonpath.JsonPath;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.HttpCookie;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;

/**
 * 실제 HTTP 브라우저 한 개(테스트 전략 E-10 — multipart 크기 상한·본문 해석은 서블릿 컨테이너가 하므로 MockMvc 로는 증명할 수 없다).
 * JDK {@link HttpClient}(HTTP/1.1)로 무작위 포트의 내장 Tomcat 에 보낸다. 쿠키(세션·{@code XSRF-TOKEN})를 보관하고, 쓰기 요청에는
 * {@code XSRF-TOKEN} 쿠키 값을 {@code X-XSRF-TOKEN} 헤더로 되돌려 보낸다(SPA 의 double submit — D-012). 로그인은 실제
 * {@code GET /auth/csrf} → {@code POST /auth/login}(인증·CSRF 우회 없음 — E-9). multipart 본문은 바이트 그대로 만든다(파트 헤더·경계를
 * 직접 다룰 수 있게 — 깨진 multipart 시험).
 */
final class AttachmentHttp {

    static final String BOUNDARY = "taskflow-http-boundary-7c1f";

    private final HttpClient http = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    private final String base;
    private final Map<String, String> cookies = new LinkedHashMap<>();

    private AttachmentHttp(int port) {
        this.base = "http://localhost:" + port;
    }

    /** 로그인하지 않은 브라우저 — CSRF 쿠키만 받아 둔다(쓰기 요청이 401 을 보게 — 403 CSRF 가 아니라). */
    static AttachmentHttp anonymous(int port) {
        AttachmentHttp browser = new AttachmentHttp(port);
        browser.get("/api/v1/auth/csrf").expect(200);
        return browser;
    }

    /** 실제 로그인 — CSRF 쿠키 → 로그인 → 인증으로 바뀐 토큰을 다시 받는다. */
    static AttachmentHttp loggedIn(int port, String email, String password) {
        AttachmentHttp browser = anonymous(port);
        browser.send(browser.request("/api/v1/auth/login", true)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(
                        "{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}"))).expect(200);
        browser.get("/api/v1/auth/csrf").expect(200);
        return browser;
    }

    Response get(String path) {
        return send(request(path, false).GET());
    }

    /** {@code Range} 같은 헤더를 붙인 GET. */
    Response get(String path, String headerName, String headerValue) {
        return send(request(path, false).header(headerName, headerValue).GET());
    }

    /** multipart POST — {@code Content-Type: multipart/form-data; boundary=BOUNDARY}, CSRF 헤더 포함. */
    Response postMultipart(String path, byte[]... body) {
        return postMultipart(path, "multipart/form-data; boundary=" + BOUNDARY, true, body);
    }

    /** Content-Type·CSRF 헤더를 정해 보내는 POST(본문 조각을 이어 붙인다 — 큰 파일을 한 배열로 다시 복사하지 않게). */
    Response postMultipart(String path, String contentType, boolean csrfHeader, byte[]... body) {
        List<byte[]> chunks = List.of(body);
        return send(request(path, csrfHeader).header("Content-Type", contentType)
                .POST(HttpRequest.BodyPublishers.ofByteArrays(chunks)));
    }

    // ── multipart 본문 조각 ─────────────────────────────────────────────────────────

    /** 파일 파트의 머리(경계 + 헤더 + 빈 줄) — {@code dispositionTail} 은 {@code name="file"; filename="…"} 처럼 그대로 붙인다. */
    static byte[] partHead(String dispositionTail, String contentType) {
        return ("--" + BOUNDARY + "\r\n"
                + "Content-Disposition: form-data; " + dispositionTail + "\r\n"
                + "Content-Type: " + contentType + "\r\n\r\n").getBytes(StandardCharsets.UTF_8);
    }

    /** {@code name="file"; filename="<raw>"} 파일 파트 머리 — 파일명은 UTF-8 바이트 그대로(브라우저와 같다). */
    static byte[] filePartHead(String rawFileName) {
        return partHead("name=\"file\"; filename=\"" + rawFileName + "\"", "application/octet-stream");
    }

    /** 파트 끝 + 닫는 경계. */
    static byte[] closing() {
        return ("\r\n--" + BOUNDARY + "--\r\n").getBytes(StandardCharsets.US_ASCII);
    }

    /** 다음 파트 앞의 줄바꿈(파트 여러 개를 이을 때). */
    static byte[] partEnd() {
        return "\r\n".getBytes(StandardCharsets.US_ASCII);
    }

    // ── 보내기 ────────────────────────────────────────────────────────────────────

    private HttpRequest.Builder request(String path, boolean csrfHeader) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(base + path)).timeout(Duration.ofMinutes(2));
        if (csrfHeader && cookies.containsKey("XSRF-TOKEN")) {
            builder.header("X-XSRF-TOKEN", cookies.get("XSRF-TOKEN"));
        }
        return builder;
    }

    private Response send(HttpRequest.Builder builder) {
        if (!cookies.isEmpty()) {
            StringJoiner header = new StringJoiner("; ");
            cookies.forEach((name, value) -> header.add(name + "=" + value));
            builder.header("Cookie", header.toString());
        }
        HttpRequest request = builder.build();
        try {
            HttpResponse<byte[]> response = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
            for (String header : response.headers().allValues("Set-Cookie")) {
                for (HttpCookie cookie : HttpCookie.parse(header)) {
                    if (cookie.getMaxAge() == 0 || cookie.getValue().isEmpty()) {
                        cookies.remove(cookie.getName());
                    } else {
                        cookies.put(cookie.getName(), cookie.getValue());
                    }
                }
            }
            return new Response(request.method() + " " + request.uri().getRawPath(), response.statusCode(),
                    response.headers(), response.body());
        } catch (IOException e) {
            throw new UncheckedIOException(request.method() + " " + request.uri().getRawPath(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /** 응답 하나. */
    record Response(String request, int status, HttpHeaders headers, byte[] body) {

        Response expect(int expected) {
            if (status != expected) {
                throw new AssertionError(request + " → " + status + " (기대 " + expected + "): " + abbreviated());
            }
            return this;
        }

        String text() {
            return new String(body, StandardCharsets.UTF_8);
        }

        String abbreviated() {
            String text = text();
            return text.length() <= 400 ? text : text.substring(0, 400) + "…";
        }

        boolean isProblem() {
            return headers.firstValue("Content-Type").map(type -> type.startsWith("application/problem+json"))
                    .orElse(false);
        }

        String code() {
            return isProblem() ? JsonPath.read(text(), "$.code") : null;
        }

        <T> T json(String path) {
            return JsonPath.read(text(), path);
        }

        List<String> all(String header) {
            return new ArrayList<>(headers.allValues(header));
        }

        String first(String header) {
            return headers.firstValue(header).orElse(null);
        }

        /** problem 본문(`traceId`·`instance` 제외). */
        Map<String, Object> problemWithoutTraceAndInstance() {
            if (!isProblem()) {
                return Map.of();
            }
            Map<String, Object> problem = new LinkedHashMap<>(JsonPath.<Map<String, Object>>read(text(), "$"));
            problem.remove("traceId");
            problem.remove("instance");
            return problem;
        }
    }
}
