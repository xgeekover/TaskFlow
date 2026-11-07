package com.taskflow.shared.presentation.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.SqlStatementCounter;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.Client;
import com.taskflow.support.api.DashboardApi;
import com.taskflow.support.api.TestApi;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.web.servlet.DelegatingFilterProxyRegistrationBean;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.boot.web.servlet.ServletContextInitializer;
import org.springframework.boot.web.servlet.ServletContextInitializerBeans;
import org.springframework.http.HttpMethod;
import org.springframework.session.web.http.SessionRepositoryFilter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.web.filter.CharacterEncodingFilter;

/**
 * {@link QueryDecodingFilter} 의 자리(D-086 P7-S-01 — "쿼리 해석 실패가 인증·CSRF 판정보다 먼저"): 서블릿 컨테이너에 등록되는 실제 필터
 * 순서({@link ServletContextInitializerBeans} — 내장 Tomcat 이 쓰는 정렬)에서 문자 인코딩 → traceId → <b>쿼리 판정</b> → Spring Session →
 * 보안 체인 순이고, 그래서 거부된 요청은 세션 조회를 포함해 <b>SQL 을 하나도 실행하지 않는다</b>(MockMvc — 같은 필터 체인, 같은 스레드에서
 * 문장을 센다). 쿼리를 다시 인코딩하는 MockMvc 에서 원래 쿼리를 바꿔 넣어 필터만 시험한다(실제 디코딩은 {@code MalformedQueryHttpSecurityTest}).
 */
class QueryDecodingFilterOrderTest extends IntegrationTest {

    private static final String PROXY = "proxy:";

    @Autowired
    MockMvc mockMvc;

    @Autowired
    ListableBeanFactory beanFactory;

    @Test
    void theFilterRunsAfterEncodingAndTraceIdAndBeforeSpringSessionAndTheSecurityChain() {
        List<String> filters = new ArrayList<>();
        for (ServletContextInitializer initializer : new ServletContextInitializerBeans(beanFactory)) {
            if (initializer instanceof FilterRegistrationBean<?> registration && registration.getFilter() != null) {
                filters.add(registration.getFilter().getClass().getName());
            } else if (initializer instanceof DelegatingFilterProxyRegistrationBean proxy) {
                filters.add(PROXY + proxy.getFilterName()); // Boot 4 는 보안 체인과 Spring Session 필터를 위임 프록시로 등록한다
            }
        }
        int encoding = indexOf(filters, CharacterEncodingFilter.class);
        int traceId = filters.indexOf(TraceIdFilter.class.getName());
        int query = filters.indexOf(QueryDecodingFilter.class.getName());
        int session = Math.max(indexOf(filters, SessionRepositoryFilter.class), proxyIndex(filters, "ession"));
        int security = proxyIndex(filters, "ecurity");
        assertThat(List.of(encoding, traceId, query, session, security)).as("등록 순서 %s", filters)
                .doesNotContain(-1).isSorted();
    }

    @Test
    void aRejectedRequestRunsNoSqlNotEvenTheSessionLookup() throws Exception {
        Client client = new TestApi(mockMvc).register("p7mq-order").browser();
        SqlStatementCounter.Measured<ApiResponse> rejected = SqlStatementCounter.measure(() -> client.perform(
                HttpMethod.GET, MockMvcRequestBuilders.get(DashboardApi.MY_TASKS).with(rawQuery("x=%ED%A0%80"))));
        assertThat(rejected.result().status()).isEqualTo(400);
        assertThat(rejected.result().<String>json("$.code")).isEqualTo("MALFORMED_REQUEST");
        assertThat(rejected.statements()).as("세션 조회도 하지 않는다").isEmpty();

        SqlStatementCounter.Measured<ApiResponse> accepted = SqlStatementCounter.measure(() -> client.perform(
                HttpMethod.GET, MockMvcRequestBuilders.get(DashboardApi.MY_TASKS).with(rawQuery("size=1"))));
        assertThat(accepted.result().status()).isEqualTo(200);
        assertThat(accepted.statements()).as("대조 — 해석할 수 있으면 세션부터 읽는다(측정이 둔하지 않다)")
                .anyMatch(sql -> sql.contains("SPRING_SESSION"));
    }

    /** MockMvc 가 URI 에서 만든 원래 쿼리를 그대로 바꿔 넣는다(필터는 원래 쿼리를 본다). */
    private static RequestPostProcessor rawQuery(String query) {
        return request -> {
            request.setQueryString(query);
            return request;
        };
    }

    /** 이름에 {@code fragment} 가 든 위임 프록시 등록의 자리(하나뿐이어야 한다), 없으면 -1. */
    private static int proxyIndex(List<String> filters, String fragment) {
        List<Integer> found = new ArrayList<>();
        for (int i = 0; i < filters.size(); i++) {
            if (filters.get(i).startsWith(PROXY) && filters.get(i).contains(fragment)) {
                found.add(i);
            }
        }
        assertThat(found).as("'%s' 위임 프록시 %s", fragment, filters).hasSizeLessThanOrEqualTo(1);
        return found.isEmpty() ? -1 : found.getFirst();
    }

    private static int indexOf(List<String> filters, Class<?> type) {
        for (int i = 0; i < filters.size(); i++) {
            try {
                if (type.isAssignableFrom(Class.forName(filters.get(i)))) {
                    return i;
                }
            } catch (ClassNotFoundException notAClass) {
                // "proxy:…" 항목
            }
        }
        return -1;
    }
}
