package com.taskflow.attachment.domain;

import java.io.IOException;

/**
 * 형식 판별({@link FileKindDetector})이 읽는 바이트 — 위치를 지정해 읽는다(ZIP 의 중앙 디렉터리는 파일 끝에 있다). 파일 전체를 메모리에
 * 올리지 않게 하는 경계다: 운영은 저장소 임시 파일({@code FileStorage} 의 임시 파일 — 위치 지정 읽기), 단위 테스트는 바이트 배열.
 */
public interface ByteSource {

    /** 전체 길이(바이트). */
    long size();

    /**
     * {@code position} 부터 최대 {@code length} 바이트를 {@code buffer[offset…]} 에 읽는다.
     *
     * @return 읽은 바이트 수 — 끝이면 0 이하
     */
    int read(long position, byte[] buffer, int offset, int length) throws IOException;

    /** 메모리의 바이트 — 단위 테스트와 작은 입력용. */
    static ByteSource of(byte[] bytes) {
        byte[] copy = bytes.clone();
        return new ByteSource() {
            @Override
            public long size() {
                return copy.length;
            }

            @Override
            public int read(long position, byte[] buffer, int offset, int length) {
                if (position >= copy.length) {
                    return -1;
                }
                int count = (int) Math.min(length, copy.length - position);
                System.arraycopy(copy, (int) position, buffer, offset, count);
                return count;
            }
        };
    }
}
