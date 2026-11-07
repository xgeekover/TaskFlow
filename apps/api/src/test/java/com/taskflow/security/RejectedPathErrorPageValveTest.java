package com.taskflow.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import com.taskflow.shared.infrastructure.config.RejectedPathErrorPageValve;
import org.apache.catalina.core.StandardContext;
import org.junit.jupiter.api.Test;

/**
 * P8-T07 리뷰 R5 — {@link RejectedPathErrorPageValve} 는 {@code MappingData.context} 만 정하므로 루트 컨텍스트에서만 맞다. 컨텍스트 경로가
 * 있는 컨텍스트(예: {@code server.servlet.context-path} 를 설정)에 붙이면 생성자가 거부해 기동이 실패한다 — 조용히 틀린 답을 내지 않는다.
 * 실제 동작은 {@code ContainerPathRejectionHttpSecurityTest}(내장 Tomcat).
 */
class RejectedPathErrorPageValveTest {

    @Test
    void acceptsTheRootContextAndDeclaresAsyncSupport() {
        RejectedPathErrorPageValve valve = new RejectedPathErrorPageValve(context(""));
        assertThat(valve.isAsyncSupported()).as("비동기 지원 — 아니면 호스트의 모든 요청이 비동기 불가가 된다").isTrue();
    }

    @Test
    void refusesAContextWithAPath() {
        assertThatIllegalArgumentException().isThrownBy(() -> new RejectedPathErrorPageValve(context("/taskflow")))
                .withMessageContaining("root context").withMessageContaining("/taskflow");
    }

    private static StandardContext context(String path) {
        StandardContext context = new StandardContext();
        context.setPath(path);
        return context;
    }
}
