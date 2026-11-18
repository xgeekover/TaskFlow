package com.taskflow.performance;

import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.IntFunction;
import tools.jackson.databind.json.JsonMapper;

/**
 * JSON 요청 본문의 토큰 상한(P8-FIX-B3 — {@code JsonInputConfiguration.MAX_TOKENS}: 처음 100,000, P8-T21 ⑦ 뒤 20,000 — 테스트는 값을
 * 리플렉션으로 읽어 설정된 상한에서 잰다) 근처에서 <b>트리로 받는 값</b>(사용자 정의 필드
 * 값 {@code customFieldValues[].value} — {@code JsonNode})이 힙에 얼마나 남는가(FIX-B3 리뷰 R5 → P8-T09, 측정만 — 상한을 바꾸는 것은
 * P8-T21·Queen 결정).
 *
 * <p>모양마다 토큰 수 {@code n} 의 값 트리를 만든다(문서 2 MiB·문자열 65,536자·깊이 32 상한 안 — 토큰 수만 상한에 닿게). 토큰은 Jackson 이
 * 세는 그대로다: 배열·객체의 시작·끝, 속성 이름, 값 하나하나. 앱의 {@link JsonMapper}(같은 읽기 상한·같은 역직렬화기)로 본문 전체를 앱의
 * 요청 DTO({@code TaskRequests.UpdateTaskRequest} — 값은 {@code ExactJsonValueDeserializer} 가 트리로 만든다, Spring MVC 가 하는 그대로)로
 * 읽어
 * <ul>
 *   <li>할당: 읽는 스레드의 할당 바이트({@code ThreadMXBean.getCurrentThreadAllocatedBytes} 차이 — 다 읽는 동안 만든 것 전부),</li>
 *   <li>보존: 트리 {@value #HELD} 개를 붙잡은 채 GC 뒤 힙 사용량 − 놓은 뒤 GC 뒤 힙 사용량, 나누기 {@value #HELD}(요청 하나가 끝날 때까지 붙잡는
 *       양 — 요청 DTO 가 트리를 쥐고 검증·응답까지 간다),</li>
 *   <li>시간: 읽기 {@value #TIMED} 회 중 최소</li>
 * </ul>
 * 를 잰다. GC 뒤 사용량은 JVM 전체라 수백 KB 의 잡음이 있다 — 그래서 여러 개를 붙잡아 나눈다.
 */
final class TokenLimitRetention {

    static final int HELD = 8;
    static final int TIMED = 5;
    /** 값 트리 밖의 봉투 토큰 — {"version":N,"customFieldValues":[{"fieldId":"…","fieldType":"TEXT","value":<트리>}]} 의 시작·끝·이름·값 14개. */
    static final int ENVELOPE_TOKENS = 14;

    private static final MemoryMXBean MEMORY = ManagementFactory.getMemoryMXBean();
    private static final com.sun.management.ThreadMXBean THREADS =
            (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();

    private TokenLimitRetention() {
    }

    /** 값 트리의 모양 — 이름과, 토큰 수 n 에 가장 가까운(넘지 않는) 트리 JSON. */
    record Shape(String name, IntFunction<String> json) {
    }

    /** 잴 모양들 — 작은 노드를 많이 만드는 것(상한이 막으려는 것)과 문서 크기 상한에 걸리는 긴 문자열. */
    static List<Shape> shapes() {
        return List.of(
                new Shape("정수 배열 [100000, 100001, …] (IntNode — 캐시 밖 값)", n -> array(n - 2, i -> Integer.toString(100_000 + i))),
                new Shape("짧은 문자열 배열 [\"s00000\", …] (TextNode 6자)", n -> array(n - 2, i -> "\"s" + String.format(Locale.ROOT, "%05d", i
                        % 100_000) + "\"")),
                new Shape("긴 문자열 배열 [\"s…17자\", …] (문서 2 MiB 에 맞춘 최대 길이)", n -> array(n - 2, i -> "\"" + longText(i) + "\"")),
                new Shape("빈 객체 배열 [{}, {}, …] (ObjectNode)", n -> array((n - 2) / 2, i -> "{}")),
                new Shape("한 속성 객체 배열 [{\"a\":100000}, …]", n -> array((n - 2) / 4, i -> "{\"a\":" + (100_000 + i) + "}")),
                new Shape("빈 배열의 배열 [[], [], …] (ArrayNode)", n -> array((n - 2) / 2, i -> "[]")),
                new Shape("넓은 객체 {\"k000000\":100000, …} (속성 이름이 모두 다름)", n -> object((n - 2) / 2,
                        i -> "\"k" + String.format(Locale.ROOT, "%06d", i) + "\":" + (100_000 + i))));
    }

    /** TEXT 사용자 정의 필드 하나에 값 트리를 넣은 Task 수정 본문(봉투 {@value #ENVELOPE_TOKENS} 토큰 — 트리는 TEXT 가 아니라 400). */
    static String updateBody(long version, String fieldId, String valueJson) {
        return "{\"version\":" + version + ",\"customFieldValues\":[{\"fieldId\":\"" + fieldId
                + "\",\"fieldType\":\"TEXT\",\"value\":" + valueJson + "}]}";
    }

    /** 앱의 매퍼로 문서의 토큰 수를 센다(상한과 같은 셈 — 시작·끝·이름·값). */
    static long tokens(JsonMapper mapper, String json) {
        long count = 0;
        try (tools.jackson.core.JsonParser parser = mapper.createParser(json)) {
            while (parser.nextToken() != null) {
                count++;
            }
        }
        return count;
    }

    /** 앱의 Task 수정 요청 DTO(패키지 전용 — 이름으로 찾는다, Jackson 은 앱에서처럼 접근 제한을 넘어 만든다). */
    static Class<?> updateRequestType() throws ClassNotFoundException {
        return Class.forName("com.taskflow.task.presentation.rest.TaskRequests$UpdateTaskRequest");
    }

    /** 한 모양·한 토큰 수의 측정 — 본문 전체를 요청 DTO 로 읽는다. */
    static Measured measure(JsonMapper mapper, String body, Class<?> requestType) {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        mapper.readValue(bytes, requestType); // 클래스·역직렬화기 준비(첫 읽기의 일회성 할당을 빼려고)
        long allocated = Long.MAX_VALUE;
        double best = Double.MAX_VALUE;
        for (int run = 0; run < TIMED; run++) {
            long before = THREADS.getCurrentThreadAllocatedBytes();
            long started = System.nanoTime();
            Object request = mapper.readValue(bytes, requestType);
            best = Math.min(best, (System.nanoTime() - started) / 1e6);
            allocated = Math.min(allocated, THREADS.getCurrentThreadAllocatedBytes() - before);
            if (request == null) {
                throw new IllegalStateException("요청 DTO 가 없다");
            }
        }
        long base = usedAfterGc();
        List<Object> held = new ArrayList<>();
        for (int i = 0; i < HELD; i++) {
            held.add(mapper.readValue(bytes, requestType));
        }
        long holding = usedAfterGc();
        java.lang.ref.Reference.reachabilityFence(held);
        held.clear();
        return new Measured(bytes.length, allocated, (holding - base) / HELD, best);
    }

    /** JVM 전체 할당 바이트(모든 스레드 — 요청 하나의 서버·클라이언트 몫을 함께 본다). */
    static long totalAllocated() {
        return THREADS.getTotalThreadAllocatedBytes();
    }

    /** 명시적 GC 를 몇 번 부른 뒤의 힙 사용량. */
    static long usedAfterGc() {
        for (int i = 0; i < 3; i++) {
            System.gc();
            try {
                Thread.sleep(30);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        return MEMORY.getHeapMemoryUsage().getUsed();
    }

    static long maxHeap() {
        return MEMORY.getHeapMemoryUsage().getMax();
    }

    /**
     * 측정 하나.
     *
     * @param documentBytes 본문 JSON 의 UTF-8 바이트
     * @param allocated     읽는 동안 그 스레드가 할당한 바이트({@value #TIMED} 회 중 최소)
     * @param retained      요청 DTO 하나(트리 포함)가 붙잡는 힙(GC 뒤 차이 ÷ {@value #HELD})
     * @param parseMillis   읽기 시간({@value #TIMED} 회 중 최소)
     */
    record Measured(int documentBytes, long allocated, long retained, double parseMillis) {
    }

    private static String array(int elements, IntFunction<String> element) {
        StringBuilder json = new StringBuilder(elements * 8 + 2).append('[');
        for (int i = 0; i < elements; i++) {
            if (i > 0) {
                json.append(',');
            }
            json.append(element.apply(i));
        }
        return json.append(']').toString();
    }

    private static String object(int members, IntFunction<String> member) {
        StringBuilder json = new StringBuilder(members * 16 + 2).append('{');
        for (int i = 0; i < members; i++) {
            if (i > 0) {
                json.append(',');
            }
            json.append(member.apply(i));
        }
        return json.append('}').toString();
    }

    /** 17자 ASCII — 앞 6자리는 번호(값마다 다른 문자열). 100,000 개 × (17 + 따옴표 2 + 쉼표 1) ≈ 2.0 MB 로 문서 상한 2 MiB 안. */
    private static String longText(int i) {
        return "s" + String.format(Locale.ROOT, "%06d", i) + "abcdefghij";
    }
}
