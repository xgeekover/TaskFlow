package com.taskflow.shared.presentation.rest;

import static org.assertj.core.api.Assertions.assertThat;

import org.apache.tomcat.util.http.InvalidParameterException;
import org.junit.jupiter.api.Test;

/**
 * 전역 처리기가 컨테이너의 파라미터 해석 실패를 알아보는 규칙(D-086 P7-S-01 — 필터가 강제하지 않는 폼·multipart 경로의 안전망): Tomcat 의
 * {@code InvalidParameterException} 은 클래스 이름으로 본다(운영 코드는 Tomcat 에 컴파일 의존하지 않는다 — 이 시험만 실제 클래스를 쓴다).
 * 이름이 바뀌면(Tomcat 판올림) 이 시험이 먼저 깨진다.
 */
class ContainerParameterFailureTest {

    @Test
    void tomcatsParameterFailureIsRecognisedDirectlyOrWrapped() {
        assertThat(InvalidParameterException.class.getName()).isEqualTo(GlobalExceptionHandler.TOMCAT_INVALID_PARAMETER);
        InvalidParameterException failure = new InvalidParameterException("Character decoding failed");
        assertThat(GlobalExceptionHandler.isContainerParameterFailure(failure)).isTrue();
        assertThat(GlobalExceptionHandler.isContainerParameterFailure(new IllegalStateException("wrapped", failure)))
                .isTrue();
    }

    @Test
    void otherFailuresStayUnexpected() {
        assertThat(GlobalExceptionHandler.isContainerParameterFailure(new IllegalStateException("boom"))).isFalse();
        assertThat(GlobalExceptionHandler.isContainerParameterFailure(new IllegalArgumentException("x"))).isFalse();
        RuntimeException cycle = new RuntimeException("cycle");
        assertThat(GlobalExceptionHandler.isContainerParameterFailure(cycle)).isFalse();
    }
}
