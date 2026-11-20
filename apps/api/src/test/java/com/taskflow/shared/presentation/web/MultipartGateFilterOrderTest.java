package com.taskflow.shared.presentation.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.web.servlet.DelegatingFilterProxyRegistrationBean;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.boot.web.servlet.ServletContextInitializer;
import org.springframework.boot.web.servlet.ServletContextInitializerBeans;

/**
 * {@link MultipartGateFilter} 의 자리(P8-FIX-B12 — 리뷰 c2 R4 (a)): 서블릿 컨테이너에 등록되는 실제 필터 순서({@link ServletContextInitializerBeans}
 * — 내장 Tomcat 이 쓰는 정렬)에서 보안 체인({@code FilterChainProxy} 위임 프록시) <b>뒤</b>다. 그래서 방화벽 400·인증 401·CSRF 403 이 multipart
 * 415 보다 먼저다(실행 증거 — {@code Phase8Stage2RequestBodyHttpSecurityTest}). 체인 앞에 두면 방화벽이 거부할 {@code ;}·{@code //} 모양도
 * 415 가 된다 — 이 명세는 그 길을 고르지 않았다.
 */
class MultipartGateFilterOrderTest extends IntegrationTest {

    private static final String PROXY = "proxy:";

    @Autowired
    ListableBeanFactory beanFactory;

    @Test
    void theGateRunsAfterTheSecurityChain() {
        List<String> filters = new ArrayList<>();
        for (ServletContextInitializer initializer : new ServletContextInitializerBeans(beanFactory)) {
            if (initializer instanceof FilterRegistrationBean<?> registration && registration.getFilter() != null) {
                filters.add(registration.getFilter().getClass().getName());
            } else if (initializer instanceof DelegatingFilterProxyRegistrationBean proxy) {
                filters.add(PROXY + proxy.getFilterName());
            }
        }
        List<Integer> security = new ArrayList<>();
        for (int i = 0; i < filters.size(); i++) {
            if (filters.get(i).startsWith(PROXY) && filters.get(i).contains("ecurity")) {
                security.add(i);
            }
        }
        int gate = filters.indexOf(MultipartGateFilter.class.getName());
        assertThat(security).as("보안 체인 위임 프록시 %s", filters).hasSize(1);
        assertThat(gate).as("게이트 등록 %s", filters).isGreaterThan(security.getFirst());
        assertThat(filters.lastIndexOf(MultipartGateFilter.class.getName())).as("한 번만 등록").isEqualTo(gate);
    }
}
