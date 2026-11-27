package com.taskflow.wiki.presentation.rest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * 상한 있는 판독 (AC-361 — 카드 W6): 서버는 상한 + 1 바이트보다 많이 읽지 않는다. 끝없는 본문과 거짓 {@code Content-Length} 로 본다.
 * 가드 깨뜨려 보기: {@code readNBytes(MAX_BODY_BYTES + 1)} 를 {@code readAllBytes()} 로 바꾸면 {@link #readsAtMostTheLimitPlusOneByte} 가 실패한다
 * (current-status W6 기록).
 */
class WikiContentBodyTest {

    private static final int LIMIT = WikiContentBody.MAX_BODY_BYTES;

    /** 끝없이 'a' 를 내주며 읽힌 바이트를 센다. */
    static final class EndlessCountingStream extends InputStream {
        long served;

        @Override
        public int read() {
            served++;
            return 'a';
        }

        @Override
        public int read(byte[] buffer, int offset, int length) {
            java.util.Arrays.fill(buffer, offset, offset + length, (byte) 'a');
            served += length;
            return length;
        }
    }

    @Test
    @Tag("AC-361")
    void readsAtMostTheLimitPlusOneByte() {
        EndlessCountingStream endless = new EndlessCountingStream();
        assertThatThrownBy(() -> WikiContentBody.read(endless, -1))
                .isInstanceOfSatisfying(DomainException.class, e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.PAYLOAD_TOO_LARGE));
        assertThat(endless.served).isEqualTo(LIMIT + 1L);
    }

    @Test
    @Tag("AC-361")
    void declaredLengthAboveTheLimitIsRejectedWithoutReading() {
        EndlessCountingStream endless = new EndlessCountingStream();
        assertThatThrownBy(() -> WikiContentBody.read(endless, LIMIT + 1L))
                .isInstanceOfSatisfying(DomainException.class, e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.PAYLOAD_TOO_LARGE));
        assertThat(endless.served).isZero();
    }

    @Test
    @Tag("AC-361")
    void exactlyTheLimitIsReadWhole() throws Exception {
        byte[] body = new byte[LIMIT];
        assertThat(WikiContentBody.read(new ByteArrayInputStream(body), LIMIT)).hasSize(LIMIT);
        assertThat(WikiContentBody.read(new ByteArrayInputStream(new byte[0]), 0)).isEmpty();
        assertThatThrownBy(() -> WikiContentBody.read(new ByteArrayInputStream(new byte[LIMIT + 1]), -1))
                .isInstanceOf(DomainException.class);
    }
}
