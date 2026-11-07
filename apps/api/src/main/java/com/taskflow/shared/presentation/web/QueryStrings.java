package com.taskflow.shared.presentation.web;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/**
 * 원래 쿼리 문자열({@code HttpServletRequest#getQueryString} — 퍼센트 인코딩 그대로)을 서블릿 컨테이너가 파라미터로 해석할 수 있는지
 * 판정한다 (D-086 P7-S-01 — {@link QueryDecodingFilter} 가 쓴다). 규칙은 Tomcat 11 의 쿼리 해석({@code org.apache.tomcat.util.http.Parameters}·
 * {@code org.apache.tomcat.util.buf.UDecoder} — 11.0.27 바이트코드로 확인)과 같다. 컨테이너가 거부할 쿼리는 모두 거부하고 받아들일 쿼리는
 * 모두 받아들인다:
 * <ul>
 *   <li>{@code &} 로 조각을 나누고 조각의 첫 {@code =} 앞이 이름, 뒤가 값이다(값 안의 {@code =} 는 값). 빈 조각({@code a&&b}·끝의
 *       {@code &})은 건너뛰고, 값 없는 이름({@code ?a})은 빈 값이다. <b>이름 없는 값</b>({@code ?=1}·{@code a=1&=2})은 해석할 수 없다.</li>
 *   <li>{@code +} 는 공백, {@code %XX} 는 16진 두 자리({@code 0-9a-fA-F})의 한 바이트다. 16진이 아니거나({@code %ZZ}·{@code %u0041})
 *       두 자리가 모자라면({@code %}·{@code %E}) 해석할 수 없다.</li>
 *   <li>이름·값의 바이트는 UTF-8 로 <b>엄격하게</b> 디코딩한다(대체 문자로 바꾸지 않는다 — Tomcat 의 {@code CodingErrorAction.REPORT}). 잘못된
 *       바이트({@code %FF}), 초과 길이 부호화({@code %C0%AF}), 서로게이트의 부호화({@code %ED%A0%80} — 짝 없는 서로게이트의 CESU-8 꼴),
 *       끊긴 다바이트({@code %E2%82}), U+10FFFF 초과({@code %F4%90%80%80})는 해석할 수 없다. {@code %00}·{@code %0A} 같은 제어 문자는
 *       올바른 UTF-8 이라 받는다(값의 검사는 각 파라미터의 몫).</li>
 * </ul>
 * 파라미터 수 상한({@code server.tomcat.max-parameter-count})은 여기서 세지 않는다 — 필터가 컨테이너 해석을 함께 강제해 그 판정을 그대로
 * 쓴다. 실제 원래 쿼리는 ASCII 다(Tomcat 은 요청 줄의 ASCII 밖 바이트를 앱 전에 400 으로 거부한다). 다른 경로(MockMvc 등)로 ASCII 밖 문자가
 * 오면 그 문자를 UTF-8 로 바꿔 판정한다.
 */
public final class QueryStrings {

    private QueryStrings() {
    }

    /** 컨테이너가 해석할 수 있는 쿼리면 true — null·빈 문자열(쿼리 없음)도 true. */
    public static boolean isDecodable(String rawQuery) {
        if (rawQuery == null || rawQuery.isEmpty()) {
            return true;
        }
        byte[] bytes = rawQuery.getBytes(StandardCharsets.UTF_8);
        int start = 0;
        while (start <= bytes.length) {
            int end = indexOf(bytes, (byte) '&', start, bytes.length);
            if (end < 0) {
                end = bytes.length;
            }
            if (!isDecodableChunk(bytes, start, end)) {
                return false;
            }
            start = end + 1;
        }
        return true;
    }

    /** 조각 하나({@code name[=value]}). 빈 조각은 건너뛴다(Tomcat 과 같다 — 오류가 아니다). */
    private static boolean isDecodableChunk(byte[] bytes, int start, int end) {
        if (start >= end) {
            return true;
        }
        int equals = indexOf(bytes, (byte) '=', start, end);
        int nameEnd = equals < 0 ? end : equals;
        if (nameEnd == start) {
            return false; // "=value" — 이름 없는 값
        }
        return decodes(bytes, start, nameEnd) && (equals < 0 || decodes(bytes, equals + 1, end));
    }

    /** {@code +} → 공백, {@code %XX} → 바이트로 바꾼 뒤 엄격한 UTF-8 디코딩이 되는가. */
    private static boolean decodes(byte[] bytes, int start, int end) {
        byte[] decoded = new byte[end - start];
        int length = 0;
        for (int index = start; index < end; index++) {
            byte current = bytes[index];
            if (current == '+') {
                decoded[length++] = ' ';
            } else if (current != '%') {
                decoded[length++] = current;
            } else {
                if (index + 2 >= end) {
                    return false; // 두 자리가 모자란다
                }
                int high = hexValue(bytes[index + 1]);
                int low = hexValue(bytes[index + 2]);
                if (high < 0 || low < 0) {
                    return false;
                }
                decoded[length++] = (byte) ((high << 4) | low);
                index += 2;
            }
        }
        CharsetDecoder utf8 = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        try {
            utf8.decode(ByteBuffer.wrap(decoded, 0, length));
            return true;
        } catch (CharacterCodingException notUtf8) {
            return false;
        }
    }

    private static int hexValue(byte digit) {
        if (digit >= '0' && digit <= '9') {
            return digit - '0';
        }
        if (digit >= 'a' && digit <= 'f') {
            return digit - 'a' + 10;
        }
        if (digit >= 'A' && digit <= 'F') {
            return digit - 'A' + 10;
        }
        return -1;
    }

    private static int indexOf(byte[] bytes, byte target, int start, int end) {
        for (int index = start; index < end; index++) {
            if (bytes[index] == target) {
                return index;
            }
        }
        return -1;
    }
}
