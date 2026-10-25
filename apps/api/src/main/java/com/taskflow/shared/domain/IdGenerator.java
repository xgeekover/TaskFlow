package com.taskflow.shared.domain;

import java.util.UUID;

/**
 * 엔티티 ID 생성 포트 (D-006). 시간·난수라는 비결정적 경계를 감싸므로 {@code Clock} 과 같은 이유로 포트로 둔다
 * (D-029: 포트는 경계에만). 운영 구현은 {@link UuidV7Generator} 하나이고, 테스트는 람다로 고정 ID 를 줄 수 있다.
 */
@FunctionalInterface
public interface IdGenerator {

    UUID newId();
}
