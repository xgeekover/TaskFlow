package com.taskflow.shared.infrastructure.config;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.util.StringUtils;

/**
 * 운영(prod) 프로필은 D-036 의 접속·비밀 변수를 반드시 주입받아야 한다 — 기동 전에 한 번에 검사하고, 빠진 이름을 모두
 * 알려 준 뒤 기동을 거부한다(값은 출력하지 않는다).
 *
 * <p>필요한 이유: Spring Boot 의 설정 바인딩({@code @ConfigurationProperties})은 해석하지 못한 {@code ${...}} 자리표시자를
 * 오류 없이 문자 그대로 남긴다. 그래서 변수가 빠지면 JDBC URL 에 "${TASKFLOW_DB_PORT}" 가 들어가 엉뚱한 오류로 죽거나,
 * 아직 소비자가 없는 값(저장 경로 등)은 나중에 "${TASKFLOW_STORAGE_DIR}" 같은 문자열로 조용히 쓰인다.
 *
 * <p>목록은 {@code application-prod.yml} 의 기본값 없는 자리표시자와 같아야 한다 — 테스트가 강제한다.
 * {@code META-INF/spring.factories} 로 등록된다.
 *
 * <p>DB TLS 변수(P8-T04)는 빈 값도 위험하다: MariaDB Connector/J 3.5.11 은 빈 옵션 값({@code sslMode=})을 옵션이 없는 것으로 보고
 * 기본값 {@code disable}(평문)로 연결한다. 그래서 "없음"과 같이 "비어 있음"도 거부한다(아래 {@code hasText}).
 *
 * <p>신뢰 프록시 대역 {@code TASKFLOW_TRUSTED_PROXIES}(P8-T25 — {@code server.tomcat.remoteip.internal-proxies})는 배포 망에 따라
 * 다르므로 기본값을 두지 않는다. 빈 값이면 Tomcat 은 아무도 믿지 않아 안전하지만 모든 사용자가 프록시 IP 의 레이트 리밋을 함께 쓰게 되므로
 * 역시 거부한다.
 *
 * <p>그 값은 <b>CIDR 목록</b>이어야 한다(P8-FIX-B2 ⑩ — P8-T25 리뷰 R1): 쉼표로 나눈 항목마다(앞뒤 공백은 무시) IPv4·IPv6 리터럴
 * {@code 주소/접두사 길이}, 길이는 1 이상이고 주소 길이(32·128) 이하. Tomcat 11.0.27 {@code RemoteIpValve.setInternalProxies} 는 값의
 * 첫 글자 뒤에 {@code /} 가 없으면({@code indexOf('/') > 0} 이 아니면 — {@code /} 로 시작하는 값 포함) 값 전체를 <b>정규식</b>으로 받으므로
 * ({@code .*} = 누구나 믿음) {@code /} 없는 항목·주소 없는 항목을 거부하고, 접두사 길이 0({@code 0.0.0.0/0}·{@code ::/0} = 모든 주소)도
 * 거부한다 — 둘 다 Tomcat 은 오류 없이 받아 누구나 {@code X-Forwarded-For} 로 IP 를 위조하게 된다. 빈 항목·주소가 아닌 것(호스트 이름 포함 —
 * Tomcat 의 {@code NetMask} 는 이름을 DNS 로 풀지만 여기서는 풀지 않는다)도 거부한다. 오류에는 변수·속성 이름·항목 번호·이유만 적는다(값은
 * 적지 않는다).
 *
 * <p>이름 해석기에 닿지 않는다(P8-FIX-B5 ④ — P8-FIX-B2 리뷰 R1): JDK 21 {@code InetAddress.getAllByName} 은 첫 글자가 16진 숫자나
 * {@code :} 일 때만 리터럴로 읽고(실패하면 {@code UnknownHostException} — 해석기를 부르지 않는다), 그 밖의 값은 플랫폼 해석기
 * ({@code getaddrinfo})로 보낸다. 그래서 IPv6 꼴 항목은 첫 글자부터 검사해 {@code ..:/8}·{@code .1::1/128} 같은 값을 해석 전에 거부한다.
 *
 * <p>검사하는 값은 둘이다(P8-FIX-B5 ④ — P8-FIX-B2 리뷰 R3): 변수 {@code TASKFLOW_TRUSTED_PROXIES} 와, Tomcat 이 실제로 받는 속성
 * {@code server.tomcat.remoteip.internal-proxies}(application-prod.yml 이 변수를 넣는다 — 운영자가 속성을 직접 덮어쓰면 다른 값이 된다).
 * 속성이 없으면 Spring Boot 4.1.2 기본값(사설·루프백·링크 로컬 대역 전부)을 믿게 되므로 그것도 거부한다.
 */
public class ProductionSettingsInitializer implements ApplicationContextInitializer<ConfigurableApplicationContext> {

    public static final String PRODUCTION_PROFILE = "prod";

    public static final String TRUSTED_PROXIES = "TASKFLOW_TRUSTED_PROXIES";

    /** Tomcat {@code RemoteIpValve} 가 실제로 받는 신뢰 대역 속성(application-prod.yml = {@code ${TASKFLOW_TRUSTED_PROXIES}}). */
    public static final String INTERNAL_PROXIES_PROPERTY = "server.tomcat.remoteip.internal-proxies";

    public static final List<String> REQUIRED_IN_PRODUCTION = List.of(
            "TASKFLOW_DB_HOST", "TASKFLOW_DB_PORT", "TASKFLOW_DB_NAME", "TASKFLOW_DB_USERNAME", "TASKFLOW_DB_PASSWORD",
            "TASKFLOW_DB_SSL_MODE", "TASKFLOW_DB_SSL_CA",
            "TASKFLOW_MAIL_HOST", "TASKFLOW_MAIL_PORT", "TASKFLOW_MAIL_FROM",
            "TASKFLOW_APP_BASE_URL", "TASKFLOW_STORAGE_DIR",
            TRUSTED_PROXIES);

    private static final Pattern IPV4 = Pattern.compile(
            "(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)(\\.(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)){3}");
    /**
     * IPv6 리터럴에 올 수 있는 글자만(끝의 IPv4 표기 포함), 첫 글자는 16진 숫자나 {@code :} — 이 꼴만 {@link InetAddress} 가 리터럴로만 읽고
     * 이름 해석기를 부르지 않는다(JDK 21 {@code getAllByName} 의 첫 글자 판정).
     */
    private static final Pattern IPV6_CHARACTERS = Pattern.compile("(?=.*:)[0-9A-Fa-f:][0-9A-Fa-f:.]*");
    /** {@link InetAddress} 가 리터럴 경로로 읽는 첫 글자(16진 숫자·{@code :}). */
    private static final Pattern LITERAL_FIRST_CHARACTER = Pattern.compile("[0-9A-Fa-f:]");
    private static final Pattern PREFIX = Pattern.compile("\\d+");

    @Override
    public void initialize(ConfigurableApplicationContext context) {
        ConfigurableEnvironment environment = context.getEnvironment();
        if (!environment.matchesProfiles(PRODUCTION_PROFILE)) {
            return;
        }
        List<String> missing = REQUIRED_IN_PRODUCTION.stream()
                .filter(name -> !StringUtils.hasText(environment.getProperty(name)))
                .toList();
        if (!missing.isEmpty()) {
            throw new IllegalStateException(
                    "prod 프로필에 필요한 환경 변수가 없거나 비어 있다 (D-036): " + String.join(", ", missing));
        }
        String trustedProxies = environment.getProperty(TRUSTED_PROXIES);
        trustedProxiesProblem(trustedProxies).ifPresent(problem -> {
            throw notACidrList(TRUSTED_PROXIES, problem);
        });
        String internalProxies = environment.getProperty(INTERNAL_PROXIES_PROPERTY);
        if (internalProxies == null) {
            throw new IllegalStateException(INTERNAL_PROXIES_PROPERTY + " 가 없다 — Spring Boot 기본값(사설·루프백 대역 전부)을 믿게 된다. "
                    + "application-prod.yml 의 " + TRUSTED_PROXIES + " 자리표시자를 지우지 않는다 (P8-FIX-B5)");
        }
        if (!internalProxies.equals(trustedProxies)) {
            trustedProxiesProblem(internalProxies).ifPresent(problem -> {
                throw notACidrList(INTERNAL_PROXIES_PROPERTY, problem);
            });
        }
    }

    private static IllegalStateException notACidrList(String name, String problem) {
        return new IllegalStateException(name + " 는 쉼표로 구분한 CIDR 목록이어야 한다(항목마다 주소/접두사 길이 — "
                + "IPv4 1~32·IPv6 1~128, 예: 172.30.0.10/32) (P8-FIX-B2): " + problem);
    }

    /** 신뢰 대역 값(변수·속성)의 첫 문제(항목 번호와 이유 — 값은 넣지 않는다), 문제가 없으면 빈 값. */
    static Optional<String> trustedProxiesProblem(String value) {
        String[] items = value.split(",", -1);
        for (int i = 0; i < items.length; i++) {
            Optional<String> problem = cidrProblem(items[i].trim());
            if (problem.isPresent()) {
                return Optional.of((i + 1) + "번째 항목 — " + problem.get());
            }
        }
        return Optional.empty();
    }

    private static Optional<String> cidrProblem(String item) {
        if (item.isEmpty()) {
            return Optional.of("빈 항목");
        }
        int slash = item.indexOf('/');
        if (slash < 0) {
            return Optional.of("'/접두사 길이' 가 없다(Tomcat 은 '/' 없는 값을 정규식으로 읽는다 — 주소 하나도 /32·/128)");
        }
        String address = item.substring(0, slash);
        if (!address.isEmpty() && !LITERAL_FIRST_CHARACTER.matcher(address.substring(0, 1)).matches()) {
            return Optional.of("IPv4·IPv6 주소 리터럴이 아니다(첫 글자가 16진 숫자나 ':' 가 아니다 — 이름 해석기에 보내지 않는다)");
        }
        int addressBits = addressBits(address);
        if (addressBits == 0) {
            return Optional.of("IPv4·IPv6 주소 리터럴이 아니다");
        }
        String prefix = item.substring(slash + 1);
        if (!PREFIX.matcher(prefix).matches()) {
            return Optional.of("접두사 길이가 0 이상의 정수가 아니다");
        }
        String digits = prefix.replaceFirst("^0+(?=\\d)", "");
        int length = digits.length() > 3 ? Integer.MAX_VALUE : Integer.parseInt(digits);
        if (length == 0) {
            return Optional.of("접두사 길이 0 — 모든 주소를 믿게 된다");
        }
        if (length > addressBits) {
            return Optional.of("접두사 길이가 주소 길이(" + addressBits + ")보다 크다");
        }
        return Optional.empty();
    }

    /** 주소 리터럴의 비트 수(IPv4 32·IPv6 128 — IPv4 대응 IPv6 는 Tomcat 처럼 32), 리터럴이 아니면 0. 이름을 풀지 않는다. */
    private static int addressBits(String address) {
        if (IPV4.matcher(address).matches()) {
            return 32;
        }
        if (!IPV6_CHARACTERS.matcher(address).matches()) {
            return 0;
        }
        try {
            return InetAddress.getByName(address).getAddress().length * 8;
        } catch (UnknownHostException | IllegalArgumentException e) {
            return 0;
        }
    }
}
