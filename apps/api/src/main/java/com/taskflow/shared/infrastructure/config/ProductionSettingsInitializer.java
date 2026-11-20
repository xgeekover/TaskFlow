package com.taskflow.shared.infrastructure.config;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.boot.context.properties.bind.BindException;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.web.server.autoconfigure.ServerProperties.ForwardHeadersStrategy;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.Environment;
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
 * <p>{@code TASKFLOW_DB_SSL_MODE} 는 prod 에서 서버를 <b>검증하는</b> 모드만 받는다(P8-FIX-B2 ⑤ — D-097 = A). Connector/J 3.5.11
 * {@code org.mariadb.jdbc.export.SslMode.from} 은 값을 대소문자를 가리지 않고 모드의 값·enum 이름·별칭과 맞춘다(jar 의 정적 초기화 — javap):
 * {@code verify-full}(이름 {@code VERIFY_FULL}, 별칭 {@code VERIFY_IDENTITY}·{@code 1}·{@code true} — 서명 + 호스트 이름),
 * {@code verify-ca}(이름·별칭 {@code VERIFY_CA} — 서명만)는 받고, {@code trust}(별칭 {@code REQUIRED} — 서버를 확인하지 않음)·{@code allow}
 * (TLS 없는 서버면 평문)·{@code disable}(별칭 {@code DISABLED}·{@code 0}·{@code false} — 평문)과 드라이버가 모르는 값은 모두 거부한다.
 * 받는 값은 {@link #VERIFYING_SSL_MODES}(대소문자만 무시하고 <b>값 그대로</b> 맞춘다 — P8-FIX-B11 ②: application-prod.yml 은 자르지 않은
 * 값을 {@code sslMode=} 에 넣고 드라이버도 자르지 않으므로 앞뒤 공백이 붙은 값은 첫 DB 연결에서 드라이버 오류(값을 담는다)로 늦게 실패한다 —
 * 같은 클래스의 쿠키 고정처럼 기동 전에 거부한다). 읽는 값은 application-prod.yml 의 {@code sslMode=${TASKFLOW_DB_SSL_MODE}} 자리표시자가 풀리는
 * 값과 같다({@code environment.getProperty} — 환경 변수·명령줄 모두). 오류에는 변수 이름과 받는 값만 적는다(받지 않은 값은 적지 않는다).
 *
 * <p>JDBC URL 에 그대로 들어가는 변수 {@link #DB_URL_VARIABLES} 는 prod 에서 정해진 모양만 받는다(P8-FIX-B11 ① — P8-FIX-B2 리뷰 R1,
 * P8-FIX-B11 리뷰 c1 R1·R4, D-112). 이유: 값이 URL 의 구조를 바꾸면 위 {@code sslMode} 검사를 비켜 간다 — Connector/J 3.5.11 은 {@code ?} 뒤
 * 옵션을 {@code &} 로 나눠 같은 이름의 뒤 옵션이 이기고({@code serverSslCert=${TASKFLOW_DB_SSL_CA}} 에 {@code &sslMode=trust} 를 덧붙이면 trust),
 * 호스트 부분은 {@code ,} 로 나눈 주소마다 {@code address=(host=…)(port=…)(sslMode=…)} 를 받아 그 주소의 {@code sslMode} 가 URL 옵션보다
 * 앞선다({@code TASKFLOW_DB_HOST=address=(host=db)(port=3306)(sslMode=disable),db} 면 평문, 포트 뒤에 {@code ,address=(…)} 를 붙여도 둘째
 * 주소가 생긴다 — 테스트가 드라이버의 해석을 전제로 단언한다). 그래서:
 * {@code TASKFLOW_DB_HOST} 는 호스트 이름·IPv4(점으로 나눈 비지 않은 이름표마다 글자·숫자·{@code -})나 대괄호 IPv6 리터럴
 * ({@code [}16진 숫자·{@code :}·{@code .}{@code ]})만, {@code TASKFLOW_DB_PORT} 는 1~65535 의 십진 숫자만(허용 목록 — 쉼표·괄호·{@code =}·
 * {@code @}·공백·{@code :} 는 모두 밖이다), {@code TASKFLOW_DB_NAME}·{@code TASKFLOW_DB_SSL_CA} 는 {@link #URL_DELIMITERS} 를 받지 않는다
 * ({@code ?}·{@code &} 는 옵션 구분자, {@code #}·{@code ;} 는 이 드라이버에는 뜻이 없지만 URL 에서 구분자로 쓰이는 문자라 조심으로 거부 — 그런
 * 이름의 CA 파일 경로도 거부된다). 배포 값(compose 풀스택·env 예시 — 테스트가 그 파일에서 읽는다)과 테스트 값은 이 모양이다. 오류에는 변수
 * 이름만 적는다(값은 적지 않는다). URL 전체를 덮는 {@code spring.datasource.url}(예: {@code SPRING_DATASOURCE_URL})은 이 검사도 닿지 않는
 * 받아들인 잔여 위험 그대로다(D-112).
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
 * <p>CIDR 검사를 받는 값은 둘이다(P8-FIX-B5 ④ — P8-FIX-B2 리뷰 R3): 변수 {@code TASKFLOW_TRUSTED_PROXIES} 와, Tomcat 이 실제로 받는 속성
 * {@code server.tomcat.remoteip.internal-proxies}(application-prod.yml 이 변수를 넣는다 — 운영자가 속성을 직접 덮어쓰면 다른 값이 된다).
 * 속성이 없으면 Spring Boot 4.1.2 기본값(사설·루프백·링크 로컬 대역 전부)을 믿게 되므로 그것도 거부한다. 신뢰 대역에 닿는 세 번째 길인 형제 속성
 * {@code trusted-proxies} 는 아래처럼 두지 못하게 한다.
 *
 * <p>형제 속성 {@code server.tomcat.remoteip.trusted-proxies} 는 prod 에서 <b>있기만 해도</b>(빈 값 포함) 거부한다(P8-FIX-B6 ① — P8-FIX-B5
 * 리뷰 R1). 쓰임(javap 로 확인): Boot 4.1.2 {@code TomcatWebServerFactoryCustomizer.customizeRemoteIpValve} 는 밸브를 붙일 때 이 값을 조건
 * 없이 {@code RemoteIpValve.setTrustedProxies} 에 넘긴다(Boot 기본값 없음 = null). Tomcat 11.0.27 {@code setTrustedProxies} 는
 * {@code setInternalProxies} 와 같은 규칙으로 읽고(null·빈 값 = 없음, {@code indexOf('/') > 0} 이면 CIDR, 아니면 <b>정규식</b>),
 * {@code RemoteIpValve.invoke} 는 TCP 상대 주소가 {@code isInternalProxy || isTrustedProxy} 이면 {@code X-Forwarded-For} 를 읽고 그 헤더를
 * 오른쪽부터 읽으며 두 목록의 주소를 모두 건너뛴다. 곧 이 속성은 {@code internal-proxies} 와 같은 힘의 두 번째 신뢰 대역이다(다른 점은 건너뛴 주소가
 * {@code X-Forwarded-By} 에 남는 것뿐) — 운영자가 {@code SERVER_TOMCAT_REMOTEIP_TRUSTEDPROXIES=.*} 처럼 덮으면 위 검사를 거치지 않고 누구나 IP 를
 * 위조한다. 같은 CIDR 검사가 아니라 거부를 고른 이유: 배포는 nginx 한 단이라 신뢰 대역은 하나({@code TASKFLOW_TRUSTED_PROXIES})이고
 * application-prod.yml(주석 "trusted-proxies 는 두지 않는다")·compose 풀스택·env 예시 어디에도 이 속성이 없다 — 받을 정당한 값이 없는데 모양만
 * 검사하면 검사를 통과한 CIDR 이 검토 없이 신뢰 대역을 넓힌다. 빈 값은 Tomcat 에는 "없음" 이지만 지울 기본값이 없으니 둘 이유도 없다.
 * 있는지만 보므로({@code containsProperty} — 실제 기동의 완화 바인딩 이름, 예: 환경 변수 {@code SERVER_TOMCAT_REMOTEIP_TRUSTEDPROXIES}·옛 철자
 * {@code SERVER_TOMCAT_REMOTEIP_TRUSTED_PROXIES}·소문자 꼴도 같다 — P8-FIX-B7 ②, 테스트가 Boot 가 묶는 철자마다 확인한다) 값을 풀지 않고, 오류에는
 * 속성 이름과 이유만 적는다(값은 적지 않는다).
 *
 * <p>{@code server.forward-headers-strategy} 는 prod 에서 Boot 가 묶은 값이 {@code NATIVE} 일 때만 기동한다(P8-FIX-B7 ① — P8-FIX-B6 리뷰 R2).
 * 신뢰 대역에 닿지 않고 X-Forwarded-For 를 믿게 하는 길이다(javap 로 확인, Boot 4.1.2): {@code FRAMEWORK} 이면
 * {@code ServletWebServerConfiguration} 이 Spring {@code ForwardedHeaderFilter} 를 등록하고({@code @ConditionalOnProperty} 의
 * {@code havingValue = "framework"} — 대소문자 무시) 그 필터는 상대 주소를 가리지 않고 {@code Forwarded}·{@code X-Forwarded-*} 를 믿는다(ADR-005 는
 * 쓰지 않는다 — D-099 에서 위조 헤더가 통과한 기록). {@code NONE}·없음(null)은 {@code TomcatWebServerFactoryCustomizer} 에서 NATIVE 가 아닌
 * 것으로 읽혀(없음은 클라우드 플랫폼 추정) 배포된 값이 아니다(D-099 T25 R3 — 밸브는 {@code remote-ip-header} 만으로도 붙는다). 그래서
 * NATIVE 밖은 모두 거부한다. 읽는 법은 Boot 와 같다: {@link Binder} 와 Boot 의 {@link ForwardHeadersStrategy} — 완화 바인딩 이름(환경 변수
 * {@code SERVER_FORWARDHEADERSSTRATEGY} 등)과 완화 enum 변환(앞뒤 공백을 자르고, 대소문자를 가리지 않고 글자·숫자 밖의 문자를 무시 — {@code NATIVE}·
 * {@code Na-tive} 도 NATIVE, 빈 값은 없음). 없음·빈 값(application-prod.yml 의 {@code native} 를 지웠다)·묶이지 않는 값도 거부한다. 오류에는 속성
 * 이름과 이유만 적고 값은 적지 않는다(묶기 실패의 원인 예외도 값을 담으므로 붙이지 않는다).
 *
 * <p>쿠키 이름과 {@code Secure} 는 prod 에서 정해진 값일 때만 기동한다(P8-T26 — D-100 = A): 세션 쿠키 {@code server.servlet.session.cookie.name}
 * = {@code __Host-TASKFLOW_SESSION}, CSRF 쿠키 {@code taskflow.security.csrf-cookie-name} = {@code __Host-XSRF-TOKEN},
 * {@code server.servlet.session.cookie.secure} = true(application-prod.yml 의 값). {@code __Host-} 쿠키는 {@code Secure}·{@code Path=/}·Domain 없음일
 * 때만 브라우저가 받으므로 형제·상위 도메인이 그 이름을 심을 수 없다 — 이름을 덮으면 그 방어가 사라지고, {@code Secure} 를 끄면 브라우저가 쿠키를
 * 버려 로그인이 조용히 깨진다. 그래서 기동에서 막는다. P8-FIX-B7 ① 처럼 Boot 가 <b>묶는 값</b>을 본다 — 같은 {@link Binder}(완화 바인딩 이름:
 * 환경 변수 {@code SERVER_SERVLET_SESSION_COOKIE_NAME}·{@code SERVER_SERVLET_SESSION_COOKIE_SECURE}·{@code TASKFLOW_SECURITY_CSRFCOOKIENAME} 와
 * 옛 철자·소문자 꼴, 명령줄의 다른 표기; boolean 은 Boot 의 변환 — {@code true}·{@code on}·{@code yes}·{@code 1} 이 참). 소비자
 * ({@code @Value} — {@code SessionCookieConfiguration}·{@code SecurityConfiguration})는 Boot 가 붙인 같은 완화 이름 원천으로 읽는다. 없음·빈 값·
 * 묶이지 않는 값도 거부한다. 오류에는 속성 이름과 받는 값만 적는다(쿠키 이름은 비밀이 아니다 — 덮어쓴 값은 적지 않는다).
 */
public class ProductionSettingsInitializer implements ApplicationContextInitializer<ConfigurableApplicationContext> {

    public static final String PRODUCTION_PROFILE = "prod";

    public static final String TRUSTED_PROXIES = "TASKFLOW_TRUSTED_PROXIES";

    /** Tomcat {@code RemoteIpValve} 가 실제로 받는 신뢰 대역 속성(application-prod.yml = {@code ${TASKFLOW_TRUSTED_PROXIES}}). */
    public static final String INTERNAL_PROXIES_PROPERTY = "server.tomcat.remoteip.internal-proxies";

    /** {@code RemoteIpValve.setTrustedProxies} 로 가는 두 번째 신뢰 대역 — prod 에서는 두지 않는다(P8-FIX-B6). */
    public static final String TRUSTED_PROXIES_PROPERTY = "server.tomcat.remoteip.trusted-proxies";

    /** Boot {@code ServerProperties.forwardHeadersStrategy} — prod 는 {@code NATIVE} 만(application-prod.yml = {@code native}, P8-FIX-B7). */
    public static final String FORWARD_HEADERS_STRATEGY_PROPERTY = "server.forward-headers-strategy";

    /** 세션 쿠키 이름(Boot {@code server.servlet.session.cookie.*} — {@code SessionCookieConfiguration} 이 읽는다, P8-T26). */
    public static final String SESSION_COOKIE_NAME_PROPERTY = "server.servlet.session.cookie.name";

    /** CSRF 쿠키 이름(P8-T26) — 소비자 {@code SecurityConfiguration.CSRF_COOKIE_NAME_PROPERTY} 가 이 상수를 그대로 쓴다(P8-FIX-B11 ⑤). */
    public static final String CSRF_COOKIE_NAME_PROPERTY = "taskflow.security.csrf-cookie-name";

    /** 세션·CSRF 쿠키의 {@code Secure}(두 쿠키 모두 이 값을 쓴다 — prod 는 true 만, D-012·P8-T26). */
    public static final String SESSION_COOKIE_SECURE_PROPERTY = "server.servlet.session.cookie.secure";

    /** prod 세션 쿠키 이름(D-100 = A, application-prod.yml). */
    public static final String PRODUCTION_SESSION_COOKIE_NAME = "__Host-TASKFLOW_SESSION";

    /** prod CSRF 쿠키 이름(D-100 = A, application-prod.yml). */
    public static final String PRODUCTION_CSRF_COOKIE_NAME = "__Host-XSRF-TOKEN";

    /** application-prod.yml 이 JDBC URL 의 {@code sslMode} 에 넣는 변수(P8-T04) — prod 는 검증 모드만(P8-FIX-B2 ⑤). */
    public static final String DB_SSL_MODE = "TASKFLOW_DB_SSL_MODE";

    /**
     * prod 가 받는 {@code sslMode} 철자(대소문자 무시) — Connector/J 3.5.11 {@code SslMode} 의 {@code VERIFY_FULL}(값·이름·별칭)과
     * {@code VERIFY_CA}(값·이름). 테스트가 철자마다 드라이버의 {@code SslMode.from} 을 전제로 단언한다.
     */
    public static final List<String> VERIFYING_SSL_MODES = List.of(
            "verify-full", "VERIFY_FULL", "VERIFY_IDENTITY", "1", "true",
            "verify-ca", "VERIFY_CA");

    /**
     * application-prod.yml 이 JDBC URL 에 값 그대로 넣는 변수 중 {@code TASKFLOW_DB_SSL_MODE}({@link #VERIFYING_SSL_MODES} 로 본다) 밖의 넷
     * (P8-FIX-B11 ①) — 호스트·포트는 허용 목록, DB 이름·CA 경로는 {@link #URL_DELIMITERS} 거부(클래스 설명).
     */
    public static final List<String> DB_URL_VARIABLES = List.of(
            "TASKFLOW_DB_HOST", "TASKFLOW_DB_PORT", "TASKFLOW_DB_NAME", "TASKFLOW_DB_SSL_CA");

    /**
     * DB 이름·CA 경로에서 거부하는 문자 — {@code ?}(옵션 시작)·{@code &}(옵션 사이)는 Connector/J 3.5.11 의 구분자, {@code #}·{@code ;} 는 이
     * 드라이버에 뜻이 없지만 조심으로 거부한다(P8-FIX-B11 ① — 리뷰 c1 R4).
     */
    public static final String URL_DELIMITERS = "&?#;";

    /** prod 의 {@code TASKFLOW_DB_HOST} — 호스트 이름·IPv4(비지 않은 이름표마다 ASCII 글자·숫자·{@code -}, 점으로 잇는다). */
    private static final Pattern DB_HOST_NAME = Pattern.compile("[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)*");
    /** prod 의 {@code TASKFLOW_DB_HOST} — 대괄호 IPv6 리터럴(드라이버가 주소로 읽는 꼴, 영역 ID {@code %…} 는 받지 않는다). */
    private static final Pattern DB_HOST_IPV6 = Pattern.compile("\\[[0-9A-Fa-f:.]+\\]");
    /** prod 의 {@code TASKFLOW_DB_PORT} — 십진 숫자 1~5자리(범위 1~65535 는 따로 본다). */
    private static final Pattern DB_PORT = Pattern.compile("[0-9]{1,5}");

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
        List<String> urlBreaking = DB_URL_VARIABLES.stream()
                .filter(name -> !acceptableDbUrlValue(name, environment.getProperty(name)))
                .toList();
        if (!urlBreaking.isEmpty()) {
            throw new IllegalStateException("prod 프로필의 JDBC URL 변수 값이 받는 모양이 아니다: " + String.join(", ", urlBreaking)
                    + " — application-prod.yml 은 이 값을 JDBC URL 에 그대로 넣으므로 다른 모양은 옵션·주소(예: sslMode, address=(…))를 덧붙여 TLS "
                    + "검사를 비켜 갈 수 있다. TASKFLOW_DB_HOST 는 호스트 이름·IPv4(글자·숫자·'-'·'.')나 대괄호 IPv6 리터럴, TASKFLOW_DB_PORT 는 "
                    + "1~65535 의 숫자, TASKFLOW_DB_NAME·TASKFLOW_DB_SSL_CA 는 & ? # ; 없이 (D-112, P8-FIX-B11 ①)");
        }
        String sslMode = environment.getProperty(DB_SSL_MODE);
        if (VERIFYING_SSL_MODES.stream().noneMatch(sslMode::equalsIgnoreCase)) {
            throw new IllegalStateException(DB_SSL_MODE + " 는 prod 에서 DB 서버 인증서를 검증하는 TLS 모드만 받는다 — verify-full(같은 뜻: "
                    + "VERIFY_FULL·VERIFY_IDENTITY·1·true) 또는 verify-ca(VERIFY_CA), 대소문자 무관. 다른 값은 서버를 확인하지 않거나 평문 연결을 "
                    + "허용하므로 기동하지 않는다 (D-097, P8-FIX-B2 ⑤)");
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
        if (environment.containsProperty(TRUSTED_PROXIES_PROPERTY)) {
            throw new IllegalStateException(TRUSTED_PROXIES_PROPERTY + " 는 prod 에서 두지 않는다(빈 값 포함) — Tomcat RemoteIpValve 는 "
                    + "상대 주소가 " + INTERNAL_PROXIES_PROPERTY + " 나 이 목록에 들면 X-Forwarded-For 를 믿는다('/' 없는 값은 정규식). "
                    + "신뢰 대역은 " + TRUSTED_PROXIES + "(" + INTERNAL_PROXIES_PROPERTY + ") 하나로 정한다 (P8-FIX-B6)");
        }
        if (boundForwardHeadersStrategy(environment) != ForwardHeadersStrategy.NATIVE) {
            throw new IllegalStateException(FORWARD_HEADERS_STRATEGY_PROPERTY + " 는 prod 에서 native 만 받는다(없음·빈 값·읽을 수 없는 값 포함 거부) — "
                    + "다른 전략은 Spring ForwardedHeaderFilter 로 아무 클라이언트의 Forwarded·X-Forwarded-For 를 믿거나, 신뢰 대역("
                    + INTERNAL_PROXIES_PROPERTY + ")만 보는 Tomcat RemoteIpValve 배선(ADR-005)을 벗어난다. "
                    + "application-prod.yml 의 값을 덮어쓰지 않는다 (P8-FIX-B7)");
        }
        requireBoundValue(environment, SESSION_COOKIE_NAME_PROPERTY, String.class, PRODUCTION_SESSION_COOKIE_NAME);
        requireBoundValue(environment, CSRF_COOKIE_NAME_PROPERTY, String.class, PRODUCTION_CSRF_COOKIE_NAME);
        requireBoundValue(environment, SESSION_COOKIE_SECURE_PROPERTY, Boolean.class, Boolean.TRUE);
    }

    /** JDBC URL 변수 값이 prod 가 받는 모양인지(P8-FIX-B11 ① — 클래스 설명). */
    private static boolean acceptableDbUrlValue(String name, String value) {
        return switch (name) {
            case "TASKFLOW_DB_HOST" -> DB_HOST_NAME.matcher(value).matches() || DB_HOST_IPV6.matcher(value).matches();
            case "TASKFLOW_DB_PORT" -> DB_PORT.matcher(value).matches() && Integer.parseInt(value) >= 1 && Integer.parseInt(value) <= 65535;
            default -> value.chars().noneMatch(c -> URL_DELIMITERS.indexOf(c) >= 0);
        };
    }

    /**
     * Boot 가 묶는 값이 {@code required} 가 아니면(없음·빈 값·묶이지 않는 값 포함) 거부한다(P8-T26). 오류에는 속성 이름과 받는 값만 — 덮어쓴 값과
     * 묶기 실패의 원인 예외(값을 담는다)는 넣지 않는다.
     */
    private static <T> void requireBoundValue(ConfigurableEnvironment environment, String property, Class<T> type, T required) {
        T bound;
        try {
            bound = Binder.get(environment).bind(property, type).orElse(null);
        } catch (BindException e) {
            bound = null;
        }
        if (!required.equals(bound)) {
            throw cookiePinRefusal(property, required, "(P8-T26)");
        }
    }

    /**
     * 소비자 쪽 고정(P8-FIX-B2 ⑫ — P8-T26 리뷰 R3): prod 에서 쿠키 빈이 받은 값({@code @Value})이 {@code required} 가 아니면 빈 생성을 거부한다.
     * 이 초기화기의 {@link Binder} 검사는 기동 전에 돌아 서블릿 컨텍스트 매개변수({@code server.servlet.context-parameters.[…]})를 보지 못한다 —
     * Boot 는 내장 Tomcat 을 만든 뒤에야 그 매개변수를 {@code servletContextInitParams} 원천(application-prod.yml 보다 앞)으로 채우고, 그 뒤에
     * 만들어지는 빈의 {@code @Value} 는 그 값을 받는다(실제 prod 기동으로 확인 — {@code ProductionCookieNameContextParameterHttpSecurityTest}).
     * 오류에는 속성 이름과 받는 값만 적는다(받은 값은 적지 않는다). 쿠키 설정 전용이다 — 오류 문구가 쿠키 고정의 것이다(P8-FIX-B11 ⑤ — 이름도
     * 그래서 쿠키 전용, P8-FIX-B2 리뷰 R5). 부르는 곳: 세션 직렬화기·CSRF 저장소·중복 쿠키 필터(세 소비자 모두 — P8-FIX-B11 ④).
     */
    public static <T> T requireProductionCookieSetting(Environment environment, String property, T value, T required) {
        if (environment.matchesProfiles(PRODUCTION_PROFILE) && !required.equals(value)) {
            throw cookiePinRefusal(property, required, "(P8-T26, P8-FIX-B2 ⑫ — 빈이 받은 값)");
        }
        return value;
    }

    private static IllegalStateException cookiePinRefusal(String property, Object required, String reference) {
        return new IllegalStateException(property + " 는 prod 에서 " + required + " 만 받는다(없음·빈 값·다른 값 거부) — 운영 세션·CSRF 쿠키는 "
                + "__Host- 접두사 이름이고 항상 Secure 다(D-100). __Host- 쿠키는 Secure·Path=/·Domain 없음일 때만 브라우저가 받는다 — 이름을 "
                + "바꾸면 형제·상위 도메인이 심은 쿠키를 막지 못하고, Secure 를 끄면 브라우저가 쿠키를 버려 로그인이 깨진다. "
                + "application-prod.yml 의 값을 덮어쓰지 않는다 " + reference);
    }

    /**
     * Boot 가 {@code ServerProperties} 에 묶을 값 — 같은 {@link Binder}(완화 이름·완화 enum 변환), 없음·빈 값은 null. 묶이지 않는 값도 null 로
     * 돌려 거부하게 한다(Boot 도 그 값으로는 기동하지 못한다 — {@link BindException} 의 원인은 값을 담으므로 버린다).
     */
    private static ForwardHeadersStrategy boundForwardHeadersStrategy(ConfigurableEnvironment environment) {
        try {
            return Binder.get(environment).bind(FORWARD_HEADERS_STRATEGY_PROPERTY, ForwardHeadersStrategy.class).orElse(null);
        } catch (BindException e) {
            return null;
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
