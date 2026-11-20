package com.taskflow.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.taskflow.TaskflowApplication;
import com.taskflow.identity.infrastructure.security.SessionCookieConfiguration;
import com.taskflow.shared.infrastructure.config.ProductionSettingsInitializer;
import com.taskflow.shared.infrastructure.logging.ProductionContextLogging;
import com.taskflow.support.MariaDbTestContainer;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.Banner;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.session.MapSessionRepository;
import org.springframework.session.SessionRepository;
import org.springframework.session.web.http.DefaultCookieSerializer;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.WebApplicationContext;

/**
 * P8-FIX-B2 ⑫(P8-T26 리뷰 R3) — 서블릿 컨텍스트 매개변수({@code server.servlet.context-parameters.[…]})로 쿠키 이름·{@code secure} 를 바꾼
 * <b>실제 prod 프로필</b> 기동(내장 Tomcat, 임의 포트 — 매개변수는 Tomcat 이 서블릿 컨텍스트에 넣는다). Boot 는 Tomcat 을 만든 뒤에야 그 매개변수를
 * {@code servletContextInitParams} 원천(application-prod.yml 보다 앞)으로 채우므로, 기동 전에 도는 {@code ProductionSettingsInitializer} 의
 * {@code Binder} 검사는 보지 못한다. 확인한 것(1회차, 소비자 쪽 거부 없이): 앱이 뜨고 CSRF 저장소가 일반 이름 {@code XSRF-TOKEN} 을 썼다 — 고정이
 * 뚫렸다. 그래서 쿠키 빈(CSRF 저장소·Spring Session 직렬화기)이 받은 값을 prod 에서 다시 확인하고 빈 생성을 거부한다. 이 테스트: 매개변수마다
 * 기동이 실패하고 원인이 그 속성 이름의 거부다(받은 값은 오류에 없다). DB 는 공용 테스트 컨테이너로 URL 을 덮는다(D-112 — 받아들인 잔여 위험,
 * {@link ForwardedClientIpHttpSecurityTest} 와 같은 자리 값). 대조(같은 자리 값·덮지 않은 이름으로 prod 가 뜬다)는
 * {@code ProductionHostPrefixCookieHttpSecurityTest}. 매개변수마다 따로 단언한다(P8-FIX-B11 ③ — 하나가 실패해도 다른 것을 가리지 않는다).
 * 세 번째 소비자인 중복 쿠키 필터 빈도 prod 에서 받은 값을 확인한다(P8-FIX-B11 ④ — 아래 빈 메서드 직접 호출).
 */
class ProductionCookieNameContextParameterHttpSecurityTest {

    @TempDir
    Path storage;

    /** 덮는 서블릿 컨텍스트 매개변수(속성 → 일반 값) — 항목마다 따로 기동한다(P8-FIX-B11 ③). */
    static Stream<Arguments> cookieOverrides() {
        return Stream.of(
                Arguments.of(ProductionSettingsInitializer.CSRF_COOKIE_NAME_PROPERTY, "XSRF-TOKEN"),
                Arguments.of(ProductionSettingsInitializer.SESSION_COOKIE_SECURE_PROPERTY, "false"));
    }

    @ParameterizedTest(name = "context-parameters.[{0}] = {1}")
    @MethodSource("cookieOverrides")
    void aContextParameterThatOverridesACookieNameOrSecureStopsTheProductionStart(String property, String value) {
        Throwable failure = catchThrowable(() -> startProduction(
                "--server.servlet.context-parameters.[" + property + "]=" + value).close());

        assertThat(causeMessages(failure)).as("context-parameters.[%s] = '%s' — 기동 실패의 원인", property, value)
                .anySatisfy(message -> assertThat(message).startsWith(property + " 는 prod 에서 ")
                        .endsWith(CONSUMER_REFUSAL_END));
    }

    /** 소비자 쪽 거부 오류의 끝(P8-FIX-B2 ⑫). */
    private static final String CONSUMER_REFUSAL_END = "(P8-T26, P8-FIX-B2 ⑫ — 빈이 받은 값)";

    /** 고정 값이 아닌 중복 쿠키 필터 입력(세션 이름·CSRF 이름·Secure) — 항목마다 따로(P8-FIX-B11 ④). */
    static Stream<Arguments> uncheckedFilterInputs() {
        return Stream.of(
                Arguments.of(ProductionSettingsInitializer.SESSION_COOKIE_NAME_PROPERTY, "TASKFLOW_SESSION",
                        ProductionSettingsInitializer.PRODUCTION_CSRF_COOKIE_NAME, true),
                Arguments.of(ProductionSettingsInitializer.CSRF_COOKIE_NAME_PROPERTY, ProductionSettingsInitializer.PRODUCTION_SESSION_COOKIE_NAME,
                        "XSRF-TOKEN", true),
                Arguments.of(ProductionSettingsInitializer.SESSION_COOKIE_SECURE_PROPERTY,
                        ProductionSettingsInitializer.PRODUCTION_SESSION_COOKIE_NAME, ProductionSettingsInitializer.PRODUCTION_CSRF_COOKIE_NAME, false));
    }

    /**
     * P8-FIX-B11 ④(P8-FIX-B2 리뷰 R4) — 중복 쿠키 필터 빈은 같은 세 속성의 세 번째 소비자다. 오늘은 직렬화기처럼 Tomcat 시작 때(매개변수 원천보다
     * 먼저) 만들어져 실제 기동으로는 다른 값을 받지 못하므로, 빈 메서드를 prod 환경으로 직접 부른다(패키지 전용 — 리플렉션): 고정 값이 아닌 입력은
     * 그 속성 이름으로 거부(오류는 속성 이름과 받는 값으로만 짓는다 — {@code ProductionSettingsInitializer}). 대조: 고정 값은 필터를 만든다.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("uncheckedFilterInputs")
    void theDuplicateCookieFilterBeanRefusesAnUncheckedInputInProduction(String property, String sessionName, String csrfName,
            boolean secure) {
        Throwable refusal = catchThrowable(() -> duplicateCookieFilter(sessionName, csrfName, secure));

        assertThat(refusal).as("%s", property).isInstanceOf(IllegalStateException.class)
                .hasMessageStartingWith(property + " 는 prod 에서 ")
                .hasMessageEndingWith(CONSUMER_REFUSAL_END);
        assertThatCode(() -> duplicateCookieFilter(ProductionSettingsInitializer.PRODUCTION_SESSION_COOKIE_NAME,
                ProductionSettingsInitializer.PRODUCTION_CSRF_COOKIE_NAME, true)).as("대조 — 고정 값").doesNotThrowAnyException();
    }

    /** {@code SessionCookieConfiguration.duplicateCookieFilter} 를 prod 프로필 환경으로 부른다 — 거부는 그 예외 그대로. */
    private static Object duplicateCookieFilter(String sessionName, String csrfName, boolean secure) throws Throwable {
        Method bean = SessionCookieConfiguration.class.getDeclaredMethod("duplicateCookieFilter", DefaultCookieSerializer.class,
                SessionRepository.class, String.class, String.class, boolean.class, Environment.class);
        bean.setAccessible(true);
        MockEnvironment production = new MockEnvironment();
        production.setActiveProfiles(ProductionSettingsInitializer.PRODUCTION_PROFILE);
        try {
            return bean.invoke(new SessionCookieConfiguration(), new DefaultCookieSerializer(), new MapSessionRepository(new HashMap<>()),
                    sessionName, csrfName, secure, production);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    /**
     * 세션 쿠키 이름은 이 길로 바뀌지 않는다(2회차 실행으로 확인): Spring Session 직렬화기는 Tomcat 이 시작하며 필터 빈을 모을 때 — 매개변수가 속성
     * 원천이 되기 전에 — 만들어져 application-prod.yml 의 이름을 받는다. 기동하고, 서블릿 컨텍스트에는 일반 이름이 있지만(전제) 직렬화기는
     * {@code __Host-TASKFLOW_SESSION} 이다. 직렬화기의 소비자 쪽 거부는 빈 생성 순서가 바뀔 때를 위한 것이다.
     */
    @Test
    void aSessionCookieNameContextParameterDoesNotReachTheSessionSerializer() {
        try (ConfigurableApplicationContext context = startProduction("--server.servlet.context-parameters.["
                + ProductionSettingsInitializer.SESSION_COOKIE_NAME_PROPERTY + "]=TASKFLOW_SESSION")) {
            assertThat(((WebApplicationContext) context).getServletContext()
                    .getInitParameter(ProductionSettingsInitializer.SESSION_COOKIE_NAME_PROPERTY))
                    .as("전제 — 서블릿 컨텍스트 매개변수에 일반 세션 이름이 있다").isEqualTo("TASKFLOW_SESSION");
            assertThat(ReflectionTestUtils.getField(context.getBean(DefaultCookieSerializer.class), "cookieName"))
                    .as("Spring Session 직렬화기의 쿠키 이름").isEqualTo(ProductionSettingsInitializer.PRODUCTION_SESSION_COOKIE_NAME);
        }
    }

    /** prod 프로필의 앱 전체 — 자리 값은 {@link ForwardedClientIpHttpSecurityTest#production} 그대로, DB 는 공용 테스트 컨테이너. */
    private ConfigurableApplicationContext startProduction(String... extra) {
        Map<String, Object> values = new LinkedHashMap<>();
        MariaDbTestContainer.registerDataSourceProperties((name, supplier) -> values.put(name, supplier.get()));
        ForwardedClientIpHttpSecurityTest.production((name, supplier) -> values.put(name, supplier.get()));
        values.put(ForwardedClientIpHttpSecurityTest.TRUSTED_PROXIES, "192.0.2.1/32");
        values.put("taskflow.storage.dir", storage.toString());
        values.put("taskflow.notification.due-reminder.enabled", "false");
        values.put("server.port", "0");
        values.put("server.address", "127.0.0.1");
        List<String> arguments = new ArrayList<>();
        values.forEach((name, value) -> arguments.add("--" + name + "=" + value));
        arguments.addAll(List.of(extra));
        return ProductionContextLogging.withoutTouchingJvmLogging(() -> new SpringApplicationBuilder(TaskflowApplication.class)
                .profiles(ProductionSettingsInitializer.PRODUCTION_PROFILE)
                .bannerMode(Banner.Mode.OFF)
                .logStartupInfo(false)
                .registerShutdownHook(false)
                .run(arguments.toArray(String[]::new)));
    }

    private static List<String> causeMessages(Throwable failure) {
        List<String> messages = new ArrayList<>();
        for (Throwable cause = failure; cause != null && messages.size() < 30; cause = cause.getCause()) {
            messages.add(String.valueOf(cause.getMessage()));
        }
        return messages;
    }
}
