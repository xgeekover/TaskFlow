package com.taskflow.support.mail;

import com.taskflow.identity.application.port.EmailSender;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 가짜 {@link EmailSender} — 보낸 메일을 보관한다(D-012 "테스트: 가짜 구현", 테스트 전략 E-7). 실제 SMTP 로 나가지 않는다.
 * 재설정 메일은 커밋 뒤 별도 실행기 스레드에서 오므로 {@link #awaitMessageTo} 로 기다린다. 스레드 안전.
 */
public final class RecordingEmailSender implements EmailSender {

    private final List<EmailMessage> sent = new CopyOnWriteArrayList<>();
    private final Set<String> failingRecipients = ConcurrentHashMap.newKeySet();

    @Override
    public void send(EmailMessage message) {
        if (failingRecipients.contains(message.to())) {
            throw new IllegalStateException("simulated SMTP failure");
        }
        sent.add(message);
    }

    /** 이 수신자에게 보낸 메일(보낸 순서). */
    public List<EmailMessage> messagesTo(String recipient) {
        List<EmailMessage> result = new ArrayList<>();
        for (EmailMessage message : sent) {
            if (message.to().equals(recipient)) {
                result.add(message);
            }
        }
        return result;
    }

    /** 이 수신자에게 {@code count} 번째 메일이 올 때까지 기다린다(없으면 빈 값). */
    public Optional<EmailMessage> awaitMessageTo(String recipient, int count, Duration timeout) {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            List<EmailMessage> messages = messagesTo(recipient);
            if (messages.size() >= count) {
                return Optional.of(messages.get(count - 1));
            }
            try {
                Thread.sleep(20);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return Optional.empty();
            }
        }
        return Optional.empty();
    }

    /** 이 수신자로의 발송을 실패시킨다(SMTP 장애 흉내). */
    public void failFor(String recipient) {
        failingRecipients.add(recipient);
    }
}
