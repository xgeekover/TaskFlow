package com.taskflow.identity.infrastructure.mail;

import com.taskflow.identity.application.event.PasswordResetMailRequested;
import com.taskflow.identity.application.port.EmailSender.EmailMessage;
import com.taskflow.identity.domain.Language;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.support.ResourceBundleMessageSource;
import org.springframework.stereotype.Component;

/**
 * 재설정 메일 작성 — 수신자 언어(ko/en — D-043, ADR-007 §3.7)의 메시지 번들({@code mail/password-reset_*.properties}, UTF-8)과
 * 일반 텍스트 본문. 보간 값은 서버가 만든 링크와 유효 시간(분)뿐 — 사용자 입력은 넣지 않는다(헤더 주입 걱정이 없게).
 *
 * <p>링크: {@code ${TASKFLOW_APP_BASE_URL}/password-reset/confirm#token=<토큰>} — 토큰은 <b>URL fragment</b> 에만 있다(D-044:
 * 브라우저가 서버로 보내지 않아 접근 로그·프록시·Referer 에 남지 않는다). 토큰은 base64url 이라 그대로 넣어도 안전하다.
 * 프런트 경로는 {@code apps/web} 라우트 {@code password-reset/confirm} 과 같다.
 */
@Component
public class PasswordResetMailComposer {

    static final String CONFIRM_PATH = "/password-reset/confirm";

    private final ResourceBundleMessageSource messages;
    private final String appBaseUrl;

    public PasswordResetMailComposer(@Value("${taskflow.app.base-url}") String appBaseUrl) {
        this.appBaseUrl = appBaseUrl.endsWith("/") ? appBaseUrl.substring(0, appBaseUrl.length() - 1) : appBaseUrl;
        this.messages = new ResourceBundleMessageSource();
        this.messages.setBasename("mail/password-reset");
        this.messages.setDefaultEncoding("UTF-8");
        this.messages.setFallbackToSystemLocale(false);
    }

    public EmailMessage compose(PasswordResetMailRequested request) {
        Locale locale = localeOf(request.language());
        String link = appBaseUrl + CONFIRM_PATH + "#token=" + request.token().value();
        String minutes = Long.toString(request.validity().toMinutes());
        String subject = messages.getMessage("password-reset.subject", null, locale);
        String body = messages.getMessage("password-reset.body", new Object[] {link, minutes}, locale);
        return new EmailMessage(request.email(), subject, body);
    }

    private static Locale localeOf(Language language) {
        return switch (language) {
            case KO -> Locale.KOREAN;
            case EN -> Locale.ENGLISH;
        };
    }
}
