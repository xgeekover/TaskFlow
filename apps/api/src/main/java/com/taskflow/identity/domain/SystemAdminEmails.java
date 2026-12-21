package com.taskflow.identity.domain;

import com.taskflow.shared.domain.EmailAddresses;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 시스템 관리자 이메일 목록 (D-147) — 서버 설정 {@code taskflow.system-admin.emails}(환경 변수 {@code TASKFLOW_SYSTEM_ADMIN_EMAILS})의 값 하나를
 * 해석한 결과. 정규화한 주소의 바뀌지 않는 집합이다.
 *
 * <ul>
 *   <li>해석: {@code ,} 로 나누고 항목마다 앞뒤 공백을 지운다. 빈 항목은 건너뛴다(끝의 {@code ,}·{@code ,,} 허용). 나머지는
 *       {@link EmailAddresses#isValid} 여야 하고 {@link EmailAddresses#normalize}(소문자)로 바꿔 중복을 하나로 합친다.</li>
 *   <li>값이 없거나 비었으면 관리자가 없다(기본값).</li>
 *   <li>형식이 틀린 항목이 하나라도 있으면 {@link IllegalArgumentException} — 메시지는 항목의 <b>위치</b>(1부터, 빈 항목도 센다)만 담고 값은
 *       담지 않는다(기동 실패 로그에 주소가 남지 않게). {@link #toString()} 도 개수만 보여 준다.</li>
 * </ul>
 */
public final class SystemAdminEmails {

    private static final SystemAdminEmails NONE = new SystemAdminEmails(Set.of());

    private final Set<String> addresses;

    private SystemAdminEmails(Set<String> addresses) {
        this.addresses = Set.copyOf(addresses);
    }

    /** 관리자 없음. */
    public static SystemAdminEmails none() {
        return NONE;
    }

    /**
     * @param configured 설정값(null·빈 값·공백뿐이면 관리자 없음)
     * @throws IllegalArgumentException 형식이 틀린 항목이 있을 때 — 메시지에 위치만 있다
     */
    public static SystemAdminEmails parse(String configured) {
        if (configured == null || configured.isBlank()) {
            return NONE;
        }
        String[] entries = configured.split(",", -1);
        Set<String> addresses = new LinkedHashSet<>();
        for (int i = 0; i < entries.length; i++) {
            String entry = entries[i].strip();
            if (entry.isEmpty()) {
                continue;
            }
            if (!EmailAddresses.isValid(entry)) {
                throw new IllegalArgumentException("System administrator email list: entry " + (i + 1)
                        + " is not a valid email address (the value is not shown).");
            }
            addresses.add(EmailAddresses.normalize(entry));
        }
        return addresses.isEmpty() ? NONE : new SystemAdminEmails(addresses);
    }

    /** 정규화한 주소가 목록에 있는가. 인자도 정규화한다(null 이면 false). */
    public boolean contains(String email) {
        String normalized = EmailAddresses.normalize(email);
        return normalized != null && addresses.contains(normalized);
    }

    /** 정규화한 주소들(바뀌지 않는 집합). */
    public Set<String> addresses() {
        return addresses;
    }

    public int size() {
        return addresses.size();
    }

    public boolean isEmpty() {
        return addresses.isEmpty();
    }

    /** 주소를 싣지 않는다 — 개수만. */
    @Override
    public String toString() {
        return "SystemAdminEmails[" + addresses.size() + " entries]";
    }
}
