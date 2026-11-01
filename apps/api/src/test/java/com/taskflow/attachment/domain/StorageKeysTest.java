package com.taskflow.attachment.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/** 서버가 만드는 저장 키 {@code <aa>/<bb>/<attachmentId>} (D-073, ADR-008 §3.2) — DB CHECK 와 같은 형식. */
class StorageKeysTest {

    @Test
    void keyUsesTheRandomTailOfTheUuidForDirectories() {
        UUID id = UUID.fromString("0192f1a0-5b7c-7e3a-9c41-3d2f8b6a1e20");

        assertThat(StorageKeys.forAttachment(id)).isEqualTo("1e/20/0192f1a0-5b7c-7e3a-9c41-3d2f8b6a1e20");
        assertThat(StorageKeys.isValid(StorageKeys.forAttachment(id))).isTrue();
    }

    @Test
    void idsFromTheSameMillisecondSpreadAcrossDirectories() {
        // UUIDv7 의 앞 48비트는 시각 — 같은 순간의 ID 도 끝자리(무작위)로 디렉터리가 갈린다
        String first = StorageKeys.forAttachment(UUID.fromString("01a197a0-cf77-747d-b2d6-cebdbc95df78"));
        String second = StorageKeys.forAttachment(UUID.fromString("01a197a0-cf77-7480-96d3-cb7856c7feed"));

        assertThat(first.substring(0, 6)).isNotEqualTo(second.substring(0, 6));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"../escape", "a/../b", "/etc/passwd", ".staging/x", "A/b/c", "a b/c", "a\\b", "a/b/c%2e",
        "./a", "a/b/..", "😀"})
    void keysOutsideTheDatabaseFormatAreInvalid(String key) {
        assertThat(StorageKeys.isValid(key)).isFalse();
    }

    @Test
    void keysLongerThanTheColumnAreInvalid() {
        assertThat(StorageKeys.isValid("a".repeat(StorageKeys.MAX_LENGTH))).isTrue();
        assertThat(StorageKeys.isValid("a".repeat(StorageKeys.MAX_LENGTH + 1))).isFalse();
    }
}
