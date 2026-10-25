package com.taskflow.shared.domain;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 이메일 주소의 정규화와 형식 (D-012, 계약 {@code format: email}).
 *
 * <ul>
 *   <li>정규화: 앞뒤 공백 제거({@link Texts#strip}) + {@code toLowerCase(Locale.ROOT)} — 로캘에 따라 바뀌는 대소문자 변환
 *       (터키어 {@code I}) 함정을 피한다. 로그인·가입·재설정·구성원 추가·레이트 리밋 계정 키가 모두 이 값을 쓴다(D-031·D-049).</li>
 *   <li>형식: RFC 5321 의 dot-atom 로컬 부분(≤ 64자) + 점으로 이은 호스트 이름 라벨(라벨 ≤ 63자, 마지막 라벨은 문자로 시작).
 *       ASCII 만 받는다 — {@code format: email} 은 ASCII 주소다(국제화 주소는 {@code idn-email}). 최상위 도메인 목록은
 *       검사하지 않는다(예약 도메인 {@code .test} 도 형식상 유효).</li>
 * </ul>
 * DB 의 {@code ck_users__email_normalized}(ASCII 대문자·공백 없음 + {@code @})는 정규화 누락의 최후 방어선이다.
 */
public final class EmailAddresses {

    /** 로컬 부분 최대 길이(RFC 5321 §4.5.3.1.1). */
    public static final int MAX_LOCAL_PART_LENGTH = 64;

    private static final String ATOM = "[A-Za-z0-9!#$%&'*+/=?^_`{|}~-]+";
    private static final String LABEL = "[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?";
    private static final String LAST_LABEL = "[A-Za-z](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?";
    private static final Pattern ADDRESS = Pattern.compile(
            "(" + ATOM + "(?:\\." + ATOM + ")*)@((?:" + LABEL + "\\.)+" + LAST_LABEL + ")");

    private EmailAddresses() {
    }

    /** 앞뒤 공백 제거 + 소문자. null 이면 null. */
    public static String normalize(String raw) {
        String stripped = Texts.strip(raw);
        return stripped == null ? null : stripped.toLowerCase(Locale.ROOT);
    }

    /** 앞뒤 공백을 지운 값이 이메일 형식인가(대소문자 무관). */
    public static boolean isValid(String raw) {
        String stripped = Texts.strip(raw);
        if (stripped == null || stripped.isEmpty()) {
            return false;
        }
        var matcher = ADDRESS.matcher(stripped);
        return matcher.matches() && matcher.group(1).length() <= MAX_LOCAL_PART_LENGTH;
    }
}
