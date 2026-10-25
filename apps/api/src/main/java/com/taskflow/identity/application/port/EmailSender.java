package com.taskflow.identity.application.port;

import java.util.Objects;

/**
 * 메일 발송 포트 (D-012) — 개발: SMTP(Mailpit), 테스트: 가짜 구현(받은 메일을 보관). 호출자는 커밋 뒤 비동기 경로뿐이다
 * (재설정 메일 — D-044).
 */
public interface EmailSender {

    void send(EmailMessage message);

    /**
     * 일반 텍스트 메일 한 통. 본문에는 재설정 링크(비밀)가 들어 있을 수 있으므로 {@link #toString()} 이 수신자·본문을 가린다.
     */
    record EmailMessage(String to, String subject, String body) {

        public EmailMessage {
            Objects.requireNonNull(to, "to");
            Objects.requireNonNull(subject, "subject");
            Objects.requireNonNull(body, "body");
        }

        @Override
        public String toString() {
            return "EmailMessage[subject=" + subject + ", to=****, body=****]";
        }
    }
}
