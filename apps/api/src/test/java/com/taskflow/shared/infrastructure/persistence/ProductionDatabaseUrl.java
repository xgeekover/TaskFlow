package com.taskflow.shared.infrastructure.persistence;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;

/**
 * 테스트가 운영 JDBC URL 을 손으로 다시 적지 않게 한다 — {@code application-prod.yml}(또는 {@code application.yml})의
 * {@code spring.datasource.url} 을 그대로 읽고, Spring 과 같은 자리표시자 해석기로 값을 채운다. 그래서 파일에서 옵션을 빼거나 바꾸면 이
 * URL 로 연결하는 테스트가 함께 바뀐다(P8-T04 가드). OS 환경 변수·시스템 속성은 섞지 않는다(CI 의 TASKFLOW_* 가 결과를 흔들지 않게).
 */
final class ProductionDatabaseUrl {

    static final String PRODUCTION_FILE = "application-prod.yml";
    static final String DEVELOPMENT_FILE = "application.yml";
    private static final String URL_PROPERTY = "spring.datasource.url";

    private ProductionDatabaseUrl() {
    }

    /** 파일에 적힌 그대로의 URL(자리표시자 포함). */
    static String template(String file) {
        return String.valueOf(yaml(file).getProperty(URL_PROPERTY));
    }

    /** {@code application-prod.yml} 의 URL 에 값을 채운다 — 빠진 자리표시자가 있으면 예외(조용히 남기지 않는다). */
    static String resolve(Map<String, String> values) {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        environment.getPropertySources().addLast(new MapPropertySource("test-values", Map.copyOf(values)));
        environment.getPropertySources().addLast(yaml(PRODUCTION_FILE));
        return environment.getRequiredProperty(URL_PROPERTY);
    }

    /** {@code ?} 뒤의 옵션(순서 유지). 값은 그대로 — 자리표시자도 문자 그대로 남는다. */
    static Map<String, String> options(String url) {
        int query = url.indexOf('?');
        Map<String, String> options = new LinkedHashMap<>();
        if (query < 0) {
            return options;
        }
        for (String pair : url.substring(query + 1).split("&")) {
            int equals = pair.indexOf('=');
            String previous = equals < 0 ? options.put(pair, "") : options.put(pair.substring(0, equals),
                    pair.substring(equals + 1));
            if (previous != null) {
                throw new IllegalStateException("같은 옵션이 두 번 있다: " + pair + " in " + url);
            }
        }
        return options;
    }

    /** URL 의 한 옵션 값을 바꾼다(없으면 예외 — 바꾸려는 옵션이 실제로 있는지도 확인한다). */
    static String withOption(String url, String name, String value) {
        Map<String, String> options = options(url);
        if (!options.containsKey(name)) {
            throw new IllegalStateException("URL 에 " + name + " 옵션이 없다: " + url);
        }
        options.put(name, value);
        return url.substring(0, url.indexOf('?') + 1) + join(options);
    }

    /** URL 에서 옵션들을 뺀다(없으면 예외). */
    static String withoutOptions(String url, String... names) {
        Map<String, String> options = options(url);
        for (String name : names) {
            if (options.remove(name) == null) {
                throw new IllegalStateException("URL 에 " + name + " 옵션이 없다: " + url);
            }
        }
        return url.substring(0, url.indexOf('?') + 1) + join(options);
    }

    /** URL 의 호스트만 바꾼다(포트·데이터베이스·옵션 그대로). */
    static String withHost(String url, String host) {
        List<String> parts = Arrays.asList(url.split("/", 4)); // jdbc:mariadb: | "" | host:port | db?options
        int colon = parts.get(2).lastIndexOf(':');
        return parts.get(0) + "//" + host + parts.get(2).substring(colon) + "/" + parts.get(3);
    }

    private static String join(Map<String, String> options) {
        StringBuilder joined = new StringBuilder();
        options.forEach((name, value) -> joined.append(joined.isEmpty() ? "" : "&").append(name).append('=').append(value));
        return joined.toString();
    }

    private static PropertySource<?> yaml(String file) {
        try {
            List<PropertySource<?>> sources = new YamlPropertySourceLoader().load(file, new ClassPathResource(file));
            if (sources.size() != 1) {
                throw new IllegalStateException(file + " 의 YAML 문서 수가 1 이 아니다: " + sources.size());
            }
            return sources.get(0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
