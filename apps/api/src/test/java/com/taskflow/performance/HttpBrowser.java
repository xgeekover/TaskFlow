package com.taskflow.performance;

import com.jayway.jsonpath.DocumentContext;
import com.jayway.jsonpath.JsonPath;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.HttpCookie;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.StringJoiner;

/**
 * 실제 HTTP 브라우저 한 개 — JDK {@link HttpClient}(HTTP/1.1, 연결 재사용)로 무작위 포트의 내장 Tomcat 에 요청한다(테스트 전략 §12·E-10).
 * 쿠키(세션 {@code TASKFLOW_SESSION}·{@code XSRF-TOKEN})를 보관하고, GET 이 아닌 요청에는 {@code XSRF-TOKEN} 쿠키 값을
 * {@code X-XSRF-TOKEN} 헤더로 되돌려 보낸다(SPA 의 double submit — D-012, {@code support.web.SpaCsrf}·{@code support.api.Client} 와 같은
 * 흐름). 로그인은 실제 {@code GET /auth/csrf} → {@code POST /auth/login} 이다(인증·CSRF 우회 없음 — E-9).
 *
 * <p>시간은 요청을 보내기 직전부터 <b>응답 본문의 마지막 바이트를 받을 때까지</b>다(직렬화·전송 포함 — 화면이 기다리는 시간).
 */
final class HttpBrowser {

    static final String SESSION_COOKIE = "TASKFLOW_SESSION";
    static final String CSRF_COOKIE = "XSRF-TOKEN";
    static final String CSRF_HEADER = "X-XSRF-TOKEN";

    private final HttpClient http;
    private final String base;
    private final Map<String, String> cookies = new LinkedHashMap<>();

    private HttpBrowser(int port) {
        this.http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        this.base = "http://localhost:" + port;
    }

    /** 실제 로그인 — CSRF 쿠키를 받고 로그인한 뒤, 인증으로 바뀐 토큰을 다시 받는다(다음 쓰기 요청용). */
    static HttpBrowser loggedIn(int port, String email, String password) {
        HttpBrowser browser = new HttpBrowser(port);
        browser.get("/api/v1/auth/csrf").expect(200);
        browser.postJson("/api/v1/auth/login",
                "{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}").expect(200);
        if (!browser.cookies.containsKey(SESSION_COOKIE)) {
            throw new IllegalStateException("로그인 응답에 세션 쿠키가 없다: " + browser.cookies.keySet());
        }
        browser.get("/api/v1/auth/csrf").expect(200);
        return browser;
    }

    Response get(String path) {
        return send(HttpRequest.newBuilder(URI.create(base + path)).GET());
    }

    Response postJson(String path, String json) {
        return send(jsonRequest("POST", path, HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8)));
    }

    Response patchJson(String path, String json) {
        return send(jsonRequest("PATCH", path, HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8)));
    }

    /**
     * 쿠키 표를 바꾸지 않는 JSON 요청(본문 바이트 그대로) — 같은 세션으로 여러 스레드가 동시에 보낼 때 쓴다(쿠키는 읽기만 한다 — 응답의
     * {@code Set-Cookie} 는 반영하지 않는다).
     */
    Response sendJsonWithoutCookieUpdate(String method, String path, byte[] json) {
        return send(jsonRequest(method, path, HttpRequest.BodyPublishers.ofByteArray(json)), false);
    }

    private HttpRequest.Builder jsonRequest(String method, String path, HttpRequest.BodyPublisher body) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(base + path))
                .header("Content-Type", "application/json")
                .method(method, body);
        String token = cookies.get(CSRF_COOKIE);
        if (token != null) {
            builder.header(CSRF_HEADER, token);
        }
        return builder;
    }

    private Response send(HttpRequest.Builder builder) {
        return send(builder, true);
    }

    private Response send(HttpRequest.Builder builder, boolean updateCookies) {
        builder.timeout(Duration.ofMinutes(3));
        if (!cookies.isEmpty()) {
            StringJoiner header = new StringJoiner("; ");
            cookies.forEach((name, value) -> header.add(name + "=" + value));
            builder.header("Cookie", header.toString());
        }
        HttpRequest request = builder.build();
        try {
            long start = System.nanoTime();
            HttpResponse<byte[]> response = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
            long elapsed = System.nanoTime() - start;
            if (updateCookies) {
                absorbCookies(response);
            }
            return new Response(request.method() + " " + request.uri().getRawPath()
                    + (request.uri().getRawQuery() == null ? "" : "?" + request.uri().getRawQuery()),
                    response.statusCode(), response.body(), elapsed);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /** Set-Cookie 를 순서대로 반영한다 — 지우는 쿠키(Max-Age=0·빈 값)는 뺀다. */
    private void absorbCookies(HttpResponse<?> response) {
        for (String header : response.headers().allValues("Set-Cookie")) {
            for (HttpCookie cookie : HttpCookie.parse(header)) {
                if (cookie.getMaxAge() == 0 || cookie.getValue().isEmpty()) {
                    cookies.remove(cookie.getName());
                } else {
                    cookies.put(cookie.getName(), cookie.getValue());
                }
            }
        }
    }

    /**
     * 응답 하나.
     *
     * @param request 메서드와 경로(질의 포함)
     * @param nanos   요청 직전 → 본문 끝까지 받은 시간
     */
    record Response(String request, int status, byte[] body, long nanos) {

        Response expect(int expected) {
            if (status != expected) {
                throw new AssertionError(request + " → " + status + " (기대 " + expected + "): "
                        + text().substring(0, Math.min(400, text().length())));
            }
            return this;
        }

        String text() {
            return new String(body, StandardCharsets.UTF_8);
        }

        /** JSON 문서(한 번 파싱해 여러 경로를 읽는다). */
        DocumentContext json() {
            return JsonPath.parse(text());
        }

        double millis() {
            return nanos / 1e6;
        }
    }
}
