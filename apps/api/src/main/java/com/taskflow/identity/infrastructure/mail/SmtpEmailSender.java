package com.taskflow.identity.infrastructure.mail;

import com.taskflow.identity.application.port.EmailSender;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

/**
 * SMTP 메일 발송 — 개발은 Mailpit({@code TASKFLOW_MAIL_HOST}·{@code TASKFLOW_MAIL_PORT}, D-036), 운영 SMTP 인증은 Phase 6 전에
 * 정한다(D-036). 일반 텍스트 메일. 본문(재설정 링크)을 로그에 남기지 않는다.
 */
@Component
public class SmtpEmailSender implements EmailSender {

    private final JavaMailSender mailSender;
    private final String from;

    public SmtpEmailSender(JavaMailSender mailSender, @Value("${taskflow.mail.from}") String from) {
        this.mailSender = mailSender;
        this.from = from;
    }

    @Override
    public void send(EmailMessage message) {
        SimpleMailMessage mail = new SimpleMailMessage();
        mail.setFrom(from);
        mail.setTo(message.to());
        mail.setSubject(message.subject());
        mail.setText(message.body());
        mailSender.send(mail);
    }
}
