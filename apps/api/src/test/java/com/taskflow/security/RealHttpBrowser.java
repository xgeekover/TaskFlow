package com.taskflow.security;

import com.jayway.jsonpath.JsonPath;
import com.taskflow.support.api.Client;
import java.io.ByteArrayOutputStream;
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
 * 실제 HTTP(무작위 포트의 내장 Tomcat) 브라우저 — multipart 해석·크기 상한·파트 헤더·URL 정규화는 서블릿 컨테이너가 하므로 MockMvc 로는
 * 증명할 수 없다(테스트 전략 E-10). JDK {@link HttpClient}(HTTP/1.1).
 *
 * <p><b>로그인하지 않는다</b>: MockMvc 로 가입한 사용자의 {@link Client} 쿠키(세션 {@code TASKFLOW_SESSION}·{@code XSRF-TOKEN})를 그대로
 * 옮겨 쓴다 — 같은 애플리케이션 컨텍스트의 Spring Session JDBC 저장소라 같은 세션이다. 실제 HTTP 요청은 모두 127.0.0.1 에서 오므로 실제
 * 로그인을 쓰면 같은 JVM 의 다른 실제 HTTP 테스트와 {@code login:ip} 레이트 리밋(20회/10분 — D-047)을 나눠 쓰게 된다. 쓰기 요청에는
 * 쿠키의 CSRF 토큰을 {@code X-XSRF-TOKEN} 헤더로 붙인다(끌 수 있다 — 위조 요청 흉내). 본문은 바이트 그대로 만든다(깨진 multipart·파트 헤더
 * 조작).
 */
final class RealHttpBrowser {

    static final String BOUNDARY = "taskflow-security-boundary-41d9";

    private final HttpClient http = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    private final String base;
    private final Map<String, String> cookies = new LinkedHashMap<>();

    private RealHttpBrowser(int port) {
        this.base = "http://localhost:" + port;
    }

    /** MockMvc 브라우저의 쿠키(세션·CSRF)를 옮겨 받은 실제 HTTP 브라우저 — 같은 사용자·같은 세션. */
    static RealHttpBrowser sameSessionAs(int port, Client browser) {
        RealHttpBrowser real = new RealHttpBrowser(port);
        browser.csrfToken(); // 토큰 쿠키가 없으면 먼저 받아 둔다
        real.cookies.putAll(browser.cookies());
        return real;
    }

    /** 세션 없는 브라우저 — CSRF 쿠키만 받는다(쓰기가 403 이 아니라 401 을 보게). */
    static RealHttpBrowser anonymous(int port) {
        RealHttpBrowser real = new RealHttpBrowser(port);
        real.get("/api/v1/auth/csrf");
        return real;
    }

    String csrfToken() {
        return cookies.get(Client.CSRF_COOKIE);
    }

    Response get(String rawPath) {
        return send("GET", rawPath, Map.of(), null, false);
    }

    Response get(String rawPath, Map<String, String> headers) {
        return send("GET", rawPath, headers, null, false);
    }

    Response head(String rawPath) {
        return send("HEAD", rawPath, Map.of(), null, false);
    }

    /** multipart POST — {@code boundary=BOUNDARY}, CSRF 헤더 포함. */
    Response postMultipart(String rawPath, byte[]... body) {
        return send("POST", rawPath, Map.of("Content-Type", "multipart/form-data; boundary=" + BOUNDARY), concat(body),
                true);
    }

    /** Content-Type·CSRF 헤더를 정해 보내는 POST. */
    Response post(String rawPath, String contentType, boolean csrfHeader, byte[]... body) {
        Map<String, String> headers = contentType == null ? Map.of() : Map.of("Content-Type", contentType);
        return send("POST", rawPath, headers, concat(body), csrfHeader);
    }

    Response delete(String rawPath, boolean csrfHeader) {
        return send("DELETE", rawPath, Map.of(), null, csrfHeader);
    }

    /** 임의 요청. {@code csrfHeader} 면 쿠키의 토큰을 {@code X-XSRF-TOKEN} 으로 붙인다. */
    Response send(String method, String rawPath, Map<String, String> headers, byte[] body, boolean csrfHeader) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(base + rawPath)).timeout(Duration.ofMinutes(2));
        headers.forEach(builder::header);
        if (csrfHeader && cookies.containsKey(Client.CSRF_COOKIE)) {
            builder.header(Client.CSRF_HEADER, cookies.get(Client.CSRF_COOKIE));
        }
        if (!cookies.isEmpty()) {
            StringJoiner cookieHeader = new StringJoiner("; ");
            cookies.forEach((name, value) -> cookieHeader.add(name + "=" + value));
            builder.header("Cookie", cookieHeader.toString());
        }
        builder.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofByteArray(body));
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
            return new Response(method + " " + rawPath, response.statusCode(), response.headers(), response.body());
        } catch (IOException e) {
            throw new UncheckedIOException(method + " " + rawPath, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    // ── multipart 본문 조각 ─────────────────────────────────────────────────────────

    /** 파트의 머리(경계 + 헤더 + 빈 줄) — {@code dispositionTail} 은 {@code name="file"; filename="…"} 처럼 그대로 붙인다. */
    static byte[] partHead(String dispositionTail, String contentType) {
        return ("--" + BOUNDARY + "\r\n"
                + "Content-Disposition: form-data; " + dispositionTail + "\r\n"
                + "Content-Type: " + contentType + "\r\n\r\n").getBytes(StandardCharsets.UTF_8);
    }

    /** {@code name="file"; filename="<raw>"} 파일 파트 머리 — 파일명은 UTF-8 바이트 그대로(브라우저와 같다). */
    static byte[] filePartHead(String rawFileName) {
        return partHead("name=\"file\"; filename=\"" + rawFileName + "\"", "application/octet-stream");
    }

    /** 다음 파트 앞의 줄바꿈. */
    static byte[] partEnd() {
        return "\r\n".getBytes(StandardCharsets.US_ASCII);
    }

    /** 파트 끝 + 닫는 경계. */
    static byte[] closing() {
        return ("\r\n--" + BOUNDARY + "--\r\n").getBytes(StandardCharsets.US_ASCII);
    }

    static byte[] concat(byte[]... parts) {
        if (parts.length == 0) {
            return null;
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        for (byte[] part : parts) {
            bytes.writeBytes(part);
        }
        return bytes.toByteArray();
    }

    /** 응답 하나. */
    record Response(String request, int status, HttpHeaders headers, byte[] body) {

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

        /** problem 본문(`traceId`·`instance` 제외) — problem 이 아니면 빈 맵(비교가 "없음"으로 실패하게). */
        Map<String, Object> problemWithoutTraceAndInstance() {
            if (!isProblem()) {
                return Map.of();
            }
            Map<String, Object> problem = new LinkedHashMap<>(JsonPath.<Map<String, Object>>read(text(), "$"));
            problem.remove("traceId");
            problem.remove("instance");
            return problem;
        }

        @Override
        public String toString() {
            return request + " → " + status + " " + abbreviated();
        }
    }
}
