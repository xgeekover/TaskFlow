package com.taskflow.identity.application;

import com.taskflow.identity.application.port.UserRepository;
import com.taskflow.identity.domain.SystemAdminEmails;
import com.taskflow.identity.domain.User;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 시스템 관리자 판정 — 하나뿐인 결정 지점 (D-147). identity 의 공개 application API 라 다른 모듈(project 의 관리 목록)도 이것으로만 묻는다.
 *
 * <p>규칙: 설정 목록({@link SystemAdminEmails} — 프로세스가 사는 동안 바뀌지 않는다)에 <b>지금</b> 저장된 그 사용자의 이메일(정규화된 값)이
 * 있으면 관리자다. 요청마다 사용자 행을 기본 키로 읽어 판정하고 세션에 넣지 않는다 — 세션 주체({@code AuthenticatedUser})는 사용자 ID 뿐이고
 * (Java 직렬화라 필드를 더하지 않는다), 목록에서 뺀 뒤 다시 시작하면 열린 세션도 바로 권한을 잃는다. 목록에 있지만 가입하지 않은 주소는 그
 * 주소로 계정이 생기는 순간부터 관리자다(사용자 결정 Q2 — 기동 보고가 그런 주소의 <b>수</b>만 알린다). 이메일 인증·계정 비활성·이메일 변경이
 * 생기면 이 규칙을 다시 본다.
 */
@Service
public class SystemAdminPolicy {

    private final UserRepository users;
    private final SystemAdminEmails emails;

    public SystemAdminPolicy(UserRepository users, SystemAdminEmails emails) {
        this.users = users;
        this.emails = emails;
    }

    /** 그 사용자가 시스템 관리자인가 — 없는 사용자·null 은 false. 목록이 비었으면 DB 를 읽지 않는다. */
    @Transactional(readOnly = true)
    public boolean isSystemAdmin(UUID userId) {
        if (userId == null || emails.isEmpty()) {
            return false;
        }
        return users.findById(userId).map(User::email).filter(emails::contains).isPresent();
    }

    /**
     * 관리 영역 서비스의 첫 문장(보안 체인의 관리 영역 필터 다음의 두 번째 방어).
     *
     * @throws DomainException 404 {@code RESOURCE_NOT_FOUND} — 관리자가 아니면(없는 리소스와 같은 응답 — 관리 영역의 존재를 숨긴다)
     */
    @Transactional(readOnly = true)
    public void requireSystemAdmin(UUID actorId) {
        if (!isSystemAdmin(actorId)) {
            throw new DomainException(ErrorCode.RESOURCE_NOT_FOUND, ErrorCode.RESOURCE_NOT_FOUND.defaultDetail());
        }
    }

    /** 이미 읽은 사용자 행의 이메일로 판정한다(추가 조회 없음 — {@code CurrentUser.systemAdmin}). */
    boolean isListed(String storedEmail) {
        return emails.contains(storedEmail);
    }

    /**
     * 기동 보고의 재료 — 설정된 주소 수와 그중 아직 계정이 없는 주소 수. 주소 자체는 돌려주지 않는다(로그에 남기지 않게).
     */
    @Transactional(readOnly = true)
    public ConfigurationSummary configurationSummary() {
        int withoutAccount = 0;
        for (String address : emails.addresses()) {
            if (!users.existsByEmail(address)) {
                withoutAccount++;
            }
        }
        return new ConfigurationSummary(emails.size(), withoutAccount);
    }

    /** 설정된 주소 수와 그중 계정이 없는 수. */
    public record ConfigurationSummary(int configured, int withoutAccount) {
    }
}
