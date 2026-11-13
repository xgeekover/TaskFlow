package com.taskflow.shared.infrastructure.logging;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * P8-FIX-B5 ⑤ (P8-FIX-B2 리뷰 R5) — prod 프로필 컨텍스트를 띄우는 테스트는 모두 {@link ProductionContextLogging} 을 쓴다(또는 아래의
 * 문서화된 예외). 지키지 않으면 prod 절의 JSON Appender 가 남아 캐시된 다른 컨텍스트의 로그 형식이 실행 순서에 따라 바뀐다(P8-T05 에서 실제로
 * 새었다) — 그 테스트가 생길 때가 아니라 나중에 다른 테스트가 빨개지므로, 여기서 소스를 훑어 미리 막는다.
 *
 * <p>검사(테스트 소스 {@code src/test/java} 의 {@code .java} — 주석은 빼고, 문자열은 그대로):
 * <ul>
 *   <li>{@code @ActiveProfiles(…)} 의 인자에 {@code "prod"} 나 {@code PRODUCTION_PROFILE} → 같은 파일에
 *       {@code @ExtendWith(… ProductionContextLogging.Extension.class …)}.</li>
 *   <li>그 밖의 프로필 스위치 — {@code .profiles(…)}({@code SpringApplicationBuilder})·{@code setActiveProfiles}·
 *       {@code addActiveProfile}·{@code setDefaultProfiles}·{@code setAdditionalProfiles}({@code SpringApplication} — P8-FIX-B6 ③) 의 인자,
 *       {@code spring.profiles.active|include|default} 속성 문자열에 prod(같은 줄 40자 안의 낱말 {@code prod}), 또는 그 속성 이름 뒤 같은 식
 *       ({@code ;}·{@code )} 앞 160자 안 — 줄바꿈 포함)의 {@code "prod"}·{@code PRODUCTION_PROFILE}(P8-FIX-B6 ③ — 상수를 이어 붙인
 *       {@code "spring.profiles.active=" + PRODUCTION_PROFILE}, {@code System.setProperty("spring.profiles.active", PRODUCTION_PROFILE)},
 *       {@code Map.of("spring.profiles.include", "prod")}) → 같은 파일이 {@code ProductionContextLogging.withoutTouchingJvmLogging(} 이나
 *       {@code .Extension} 을 쓴다. 속성 이름 자리에는 그 값을 담은 공개 상수도 같다(P8-FIX-B7 ④ — P8-FIX-B6 리뷰 R4):
 *       {@code AbstractEnvironment.ACTIVE_PROFILES_PROPERTY_NAME}·{@code DEFAULT_PROFILES_PROPERTY_NAME}·
 *       {@code Profiles.INCLUDE_PROFILES_PROPERTY_NAME}(정적 import 로 이름만 써도), 예: {@code System.setProperty(
 *       AbstractEnvironment.ACTIVE_PROFILES_PROPERTY_NAME, "prod")}.</li>
 * </ul>
 * 못 보는 꼴(소스 검사의 한계 — P8-FIX-B5 리뷰 R4 뒤 정리): 다른 이름의 상수·변수로 값을 넘기는 것({@code String name = "prod";} 뒤
 * {@code setAdditionalProfiles(name)} — 스크래치 트리 가드가 "못 본다"로 고정한다), 속성 이름을 다른 이름의 상수·변수에 담아 넘기는 것
 * ({@code String key = AbstractEnvironment.ACTIVE_PROFILES_PROPERTY_NAME;} 뒤 {@code System.setProperty(key, "prod")} — P8-FIX-B7 ④, 같은
 * 가드가 "못 본다"로 고정한다), 다른 파일의 도우미가 프로필을 켜는 것(그 도우미 파일 자체가
 * 걸린다), 속성 이름을 쪼개 이어 붙인 것({@code "spring.profiles." + "active"}), 값이 {@code ;}·{@code )} 뒤나 160자 밖에 오는 것, 환경 변수
 * {@code SPRING_PROFILES_ACTIVE}(테스트 JVM 의 환경 변수는 실행 중에 바꿀 수 없고, 컨테이너에 넘기는 값은 다른 JVM 이라 이 보호의 대상이 아니다).
 */
class ProductionProfileTestsAreProtectedTest {

    static final Path TEST_SOURCES = Path.of("src/test/java");

    /** 이것 대신 다른 방법을 쓰는 곳 — 이유와 함께(경로는 {@link #TEST_SOURCES} 기준). */
    static final Map<String, String> DOCUMENTED_EXCEPTIONS = Map.of(
            "com/taskflow/shared/infrastructure/logging/ProductionLoggingIntegrationTest.java",
            "prod 로그 형식 자체를 검사한다 — prod 로깅이 필요해 BootLogging 으로 구성하고 끝나면 기본 형식으로 되돌린다",
            "com/taskflow/shared/infrastructure/logging/BootLogging.java",
            "ProductionLoggingIntegrationTest 의 로깅 구성 도우미(위와 같은 예외)",
            "com/taskflow/shared/infrastructure/config/ProductionSettingsInitializerTest.java",
            "환경 객체(MockEnvironment·StandardEnvironment)에 프로필만 켠다 — 컨텍스트를 시작하지 않는다");

    /** 이 검사가 알아보아야 하는 지금의 사용처 — 못 찾으면 검사가 헛돈다(작업 디렉터리·패턴 오류). */
    private static final List<String> KNOWN_PROTECTED_USERS = List.of(
            "com/taskflow/security/ForwardedClientIpHttpSecurityTest.java",
            "com/taskflow/shared/infrastructure/persistence/ProductionDatabaseTlsSupport.java");

    private static final Pattern PROD = Pattern.compile("\"prod\"|\\bPRODUCTION_PROFILE\\b");
    private static final Pattern ACTIVE_PROFILES = Pattern.compile("@ActiveProfiles\\s*\\(([^)]*)\\)");
    private static final Pattern OTHER_SWITCH_CALL = Pattern.compile(
            "(?:\\.profiles|\\bsetActiveProfiles|\\baddActiveProfile|\\bsetDefaultProfiles|\\bsetAdditionalProfiles)\\s*\\(([^)]*)\\)");
    /**
     * 프로필 속성 이름 — 문자열 {@code spring.profiles.active|include|default} 또는 그 값을 담은 Spring·Boot 의 공개 상수(P8-FIX-B7 ④ — P8-FIX-B6
     * 리뷰 R4): {@code AbstractEnvironment.ACTIVE_PROFILES_PROPERTY_NAME}·{@code DEFAULT_PROFILES_PROPERTY_NAME},
     * {@code Profiles.INCLUDE_PROFILES_PROPERTY_NAME}(Boot 4.1.2 jar 에서 값 확인 — 정적 import 로 이름만 써도 걸린다).
     */
    private static final String PROFILE_PROPERTY_NAME = "(?:spring\\.profiles\\.(?:active|include|default)"
            + "|\\b(?:ACTIVE|DEFAULT|INCLUDE)_PROFILES_PROPERTY_NAME\\b)";
    private static final Pattern PROFILE_PROPERTY = Pattern.compile(
            PROFILE_PROPERTY_NAME + "[^\\n;]{0,40}?\\bprod\\b");
    /** 속성 이름 뒤 같은 식({@code ;}·{@code )} 앞, 줄바꿈 허용)의 값 {@code "prod"}·{@code PRODUCTION_PROFILE} — 상수 이어 붙이기·별도 인자(P8-FIX-B6 ③). */
    private static final Pattern PROFILE_PROPERTY_VALUE = Pattern.compile(
            PROFILE_PROPERTY_NAME + "\\b[^;)]{0,160}?(?:" + PROD.pattern() + ")");
    private static final Pattern EXTENSION = Pattern.compile(
            "@ExtendWith\\s*\\([^)]*\\bProductionContextLogging\\.Extension\\.class");
    private static final Pattern GUARDED_START = Pattern.compile(
            "\\bProductionContextLogging\\.(?:withoutTouchingJvmLogging\\s*\\(|Extension\\b)");

    @Test
    void everyTestThatStartsAProdProfileContextUsesProductionContextLoggingOrIsADocumentedException() {
        assertThat(TEST_SOURCES.resolve("com/taskflow")).as("작업 디렉터리 = apps/api").isDirectory();
        Map<String, String> users = prodProfileUsers(TEST_SOURCES);

        assertThat(users).as("지금의 사용처를 알아본다(검사가 헛돌지 않는다)").containsKeys(KNOWN_PROTECTED_USERS.toArray(String[]::new));
        assertThat(violations(TEST_SOURCES)).as("ProductionContextLogging 을 쓰지 않는 prod 프로필 테스트(경로 → 무엇이 빠졌나)")
                .isEmpty();
    }

    @Test
    void documentedExceptionsStillExistAndStillSwitchToProd() {
        Map<String, String> users = prodProfileUsers(TEST_SOURCES);
        assertThat(users).as("예외 목록이 낡지 않았다 — 파일이 있고 여전히 prod 를 켠다")
                .containsKeys(DOCUMENTED_EXCEPTIONS.keySet().toArray(String[]::new));
    }

    /** 가드 — 보호 없는 가짜 prod 프로필 테스트(임시 사본 트리)는 걸리고, 보호한 것·주석의 언급은 걸리지 않는다. */
    @Test
    void theScanFlagsUnprotectedProdProfileTestsInAScratchTree(@TempDir Path scratch) throws IOException {
        write(scratch, "x/UnprotectedAnnotationTest.java", """
                @SpringBootTest
                @ActiveProfiles("prod")
                class UnprotectedAnnotationTest {
                }
                """);
        write(scratch, "x/UnprotectedConstantInArrayTest.java", """
                @ActiveProfiles({TestSupportController.PROFILE, ProductionSettingsInitializer.PRODUCTION_PROFILE})
                class UnprotectedConstantInArrayTest {
                }
                """);
        write(scratch, "x/UnprotectedBuilder.java", """
                class UnprotectedBuilder {
                    String accept = "*/*"; // 문자열 안의 주석 꼴이 검사를 흐리지 않는다
                    Object start() {
                        return new SpringApplicationBuilder(Object.class).profiles("prod").run();
                    }
                }
                """);
        write(scratch, "x/UnprotectedPropertyTest.java", """
                @SpringBootTest(properties = "spring.profiles.active=prod")
                class UnprotectedPropertyTest {
                }
                """);
        write(scratch, "x/ProtectedAnnotationTest.java", """
                @ActiveProfiles(ProductionSettingsInitializer.PRODUCTION_PROFILE)
                @ExtendWith({OutputCaptureExtension.class, ProductionContextLogging.Extension.class})
                class ProtectedAnnotationTest {
                }
                """);
        write(scratch, "x/ProtectedBuilder.java", """
                class ProtectedBuilder {
                    Object start() {
                        return ProductionContextLogging.withoutTouchingJvmLogging(
                                () -> new SpringApplicationBuilder(Object.class).profiles("prod").run());
                    }
                }
                """);
        write(scratch, "x/OnlyMentionedInComments.java", """
                /** 예: {@code @ActiveProfiles("prod")} 를 쓰는 테스트는 … */
                class OnlyMentionedInComments {
                    // .profiles("prod") 는 쓰지 않는다
                    @ActiveProfiles("test")
                    static class Development {
                    }
                }
                """);
        write(scratch, "x/AnnotationProtectionOnlyInAComment.java", """
                // @ExtendWith(ProductionContextLogging.Extension.class) 를 달아야 한다
                @ActiveProfiles("prod")
                class AnnotationProtectionOnlyInAComment {
                }
                """);

        assertThat(violations(scratch).keySet()).containsExactlyInAnyOrder("x/UnprotectedAnnotationTest.java",
                "x/UnprotectedConstantInArrayTest.java", "x/UnprotectedBuilder.java", "x/UnprotectedPropertyTest.java",
                "x/AnnotationProtectionOnlyInAComment.java");
        assertThat(prodProfileUsers(scratch)).doesNotContainKey("x/OnlyMentionedInComments.java");
    }

    /**
     * 가드(P8-FIX-B6 ③ — P8-FIX-B5 리뷰 R4) — {@code SpringApplication#setAdditionalProfiles(…)}·상수를 이어 붙인 프로필 속성·
     * {@code System.setProperty(…)} 의 별도 인자(줄바꿈 포함)도 걸린다. 같은 꼴이라도 prod 가 아니거나 식이 끝난 뒤({@code ;}·{@code )})에 나온 상수는
     * 걸리지 않고, Javadoc 의 한계(다른 이름의 상수)는 못 보는 것으로 고정한다.
     */
    @Test
    void theScanAlsoFlagsAdditionalProfilesAndProfilePropertiesBuiltFromTheConstant(@TempDir Path scratch) throws IOException {
        write(scratch, "x/UnprotectedAdditionalProfiles.java", """
                class UnprotectedAdditionalProfiles {
                    Object start() {
                        SpringApplication application = new SpringApplication(Object.class);
                        application.setAdditionalProfiles("prod");
                        return application.run();
                    }
                }
                """);
        write(scratch, "x/UnprotectedAdditionalProfilesFromConstant.java", """
                class UnprotectedAdditionalProfilesFromConstant {
                    void configure(SpringApplication application) {
                        application.setAdditionalProfiles(TestSupportController.PROFILE,
                                ProductionSettingsInitializer.PRODUCTION_PROFILE);
                    }
                }
                """);
        write(scratch, "x/UnprotectedPropertyFromConstantTest.java", """
                @SpringBootTest(properties = "spring.profiles.active=" + ProductionSettingsInitializer.PRODUCTION_PROFILE)
                class UnprotectedPropertyFromConstantTest {
                }
                """);
        write(scratch, "x/UnprotectedSystemProperty.java", """
                class UnprotectedSystemProperty {
                    void start() {
                        System.setProperty("spring.profiles.active", PRODUCTION_PROFILE);
                    }
                }
                """);
        write(scratch, "x/UnprotectedMultiLineProperty.java", """
                class UnprotectedMultiLineProperty {
                    Map<String, Object> properties() {
                        return Map.of(
                                "spring.profiles.include",
                                "prod");
                    }
                }
                """);
        write(scratch, "x/ProtectedAdditionalProfiles.java", """
                class ProtectedAdditionalProfiles {
                    Object start() {
                        SpringApplication application = new SpringApplication(Object.class);
                        application.setAdditionalProfiles(ProductionSettingsInitializer.PRODUCTION_PROFILE);
                        return ProductionContextLogging.withoutTouchingJvmLogging(application::run);
                    }
                }
                """);
        write(scratch, "x/OtherProfilesOnly.java", """
                @SpringBootTest(properties = "spring.profiles.active=" + TestSupportController.PROFILE)
                class OtherProfilesOnly {
                    void start(SpringApplication application) {
                        System.setProperty("spring.profiles.active", TestSupportController.PROFILE);
                        application.setAdditionalProfiles("test");
                        String unrelated = ProductionSettingsInitializer.PRODUCTION_PROFILE;
                    }
                }
                """);
        write(scratch, "x/KnownLimitOtherConstantName.java", """
                class KnownLimitOtherConstantName {
                    static final String NAME = "prod";
                    void start(SpringApplication application) {
                        application.setAdditionalProfiles(NAME);
                    }
                }
                """);

        assertThat(violations(scratch).keySet()).containsExactlyInAnyOrder("x/UnprotectedAdditionalProfiles.java",
                "x/UnprotectedAdditionalProfilesFromConstant.java", "x/UnprotectedPropertyFromConstantTest.java",
                "x/UnprotectedSystemProperty.java", "x/UnprotectedMultiLineProperty.java");
        Map<String, String> users = prodProfileUsers(scratch);
        assertThat(users).as("보호한 setAdditionalProfiles 도 사용처로 알아본다").containsKey("x/ProtectedAdditionalProfiles.java");
        assertThat(users).as("prod 가 아닌 같은 꼴 — ';'·')' 뒤의 상수는 이 식이 아니다").doesNotContainKey("x/OtherProfilesOnly.java");
        assertThat(users).as("Javadoc 의 한계 — 다른 이름의 상수는 못 본다").doesNotContainKey("x/KnownLimitOtherConstantName.java");
    }

    /**
     * 가드(P8-FIX-B7 ④ — P8-FIX-B6 리뷰 R4) — 속성 이름을 Spring·Boot 의 상수로 넘기는 꼴({@code ACTIVE_/DEFAULT_PROFILES_PROPERTY_NAME}·
     * {@code INCLUDE_PROFILES_PROPERTY_NAME}, 클래스 이름을 붙이든 정적 import 든)도 걸린다. 같은 상수라도 값이 prod 가 아니면 걸리지 않고, 보호한
     * 것은 사용처로만 알아보며, Javadoc 의 한계(이름을 다른 변수에 담아 넘기는 것)는 못 보는 것으로 고정한다.
     */
    @Test
    void theScanAlsoFlagsProfilePropertyNamesPassedAsConstants(@TempDir Path scratch) throws IOException {
        write(scratch, "x/UnprotectedActiveConstant.java", """
                class UnprotectedActiveConstant {
                    void start() {
                        System.setProperty(AbstractEnvironment.ACTIVE_PROFILES_PROPERTY_NAME, "prod");
                    }
                }
                """);
        write(scratch, "x/UnprotectedDefaultConstantWithProductionProfile.java", """
                class UnprotectedDefaultConstantWithProductionProfile {
                    Map<String, Object> properties() {
                        return Map.of(AbstractEnvironment.DEFAULT_PROFILES_PROPERTY_NAME,
                                ProductionSettingsInitializer.PRODUCTION_PROFILE);
                    }
                }
                """);
        write(scratch, "x/UnprotectedStaticImportedIncludeConstant.java", """
                import static org.springframework.boot.context.config.Profiles.INCLUDE_PROFILES_PROPERTY_NAME;

                @SpringBootTest(properties = INCLUDE_PROFILES_PROPERTY_NAME + "=prod")
                class UnprotectedStaticImportedIncludeConstant {
                }
                """);
        write(scratch, "x/ProtectedActiveConstant.java", """
                class ProtectedActiveConstant {
                    Object start(SpringApplicationBuilder builder) {
                        System.setProperty(AbstractEnvironment.ACTIVE_PROFILES_PROPERTY_NAME, PRODUCTION_PROFILE);
                        return ProductionContextLogging.withoutTouchingJvmLogging(builder::run);
                    }
                }
                """);
        write(scratch, "x/OtherProfileThroughTheConstant.java", """
                class OtherProfileThroughTheConstant {
                    void start() {
                        System.setProperty(AbstractEnvironment.ACTIVE_PROFILES_PROPERTY_NAME, TestSupportController.PROFILE);
                        String unrelated = ProductionSettingsInitializer.PRODUCTION_PROFILE;
                    }
                }
                """);
        write(scratch, "x/KnownLimitNameInAVariable.java", """
                class KnownLimitNameInAVariable {
                    void start() {
                        String key = AbstractEnvironment.ACTIVE_PROFILES_PROPERTY_NAME;
                        System.setProperty(key, "prod");
                    }
                }
                """);

        assertThat(violations(scratch).keySet()).containsExactlyInAnyOrder("x/UnprotectedActiveConstant.java",
                "x/UnprotectedDefaultConstantWithProductionProfile.java", "x/UnprotectedStaticImportedIncludeConstant.java");
        Map<String, String> users = prodProfileUsers(scratch);
        assertThat(users).as("보호한 상수 꼴도 사용처로 알아본다").containsKey("x/ProtectedActiveConstant.java");
        assertThat(users).as("prod 가 아닌 같은 꼴 — ';' 뒤의 상수는 이 식이 아니다").doesNotContainKey("x/OtherProfileThroughTheConstant.java");
        assertThat(users).as("Javadoc 의 한계 — 속성 이름을 다른 변수에 담으면 못 본다").doesNotContainKey("x/KnownLimitNameInAVariable.java");
    }

    // ── 검사 ─────────────────────────────────────────────────────────────────────────

    /** 보호가 없는 prod 프로필 사용처(상대 경로 → 빠진 것) — 문서화된 예외는 뺀다. */
    static Map<String, String> violations(Path root) {
        Map<String, String> violations = new TreeMap<>();
        prodProfileUsers(root).forEach((path, code) -> {
            if (DOCUMENTED_EXCEPTIONS.containsKey(path) || path.endsWith("/" + ProductionContextLogging.class.getSimpleName() + ".java")) {
                return;
            }
            if (switchesByAnnotation(code) && !EXTENSION.matcher(code).find()) {
                violations.put(path, "@ActiveProfiles(prod) 에 @ExtendWith(ProductionContextLogging.Extension.class) 가 없다");
            } else if (switchesOtherwise(code) && !GUARDED_START.matcher(code).find()) {
                violations.put(path, "prod 프로필로 시작하는 곳이 ProductionContextLogging.withoutTouchingJvmLogging 을 쓰지 않는다");
            }
        });
        return violations;
    }

    /** prod 프로필을 켜는 파일(상대 경로 → 주석을 뺀 소스). 이 검사 파일 자신은 뺀다. */
    static Map<String, String> prodProfileUsers(Path root) {
        Map<String, String> users = new TreeMap<>();
        try (Stream<Path> files = Files.walk(root)) {
            for (Path file : files.filter(path -> path.toString().endsWith(".java")).toList()) {
                String path = root.relativize(file).toString().replace('\\', '/');
                if (path.endsWith("/" + ProductionProfileTestsAreProtectedTest.class.getSimpleName() + ".java")) {
                    continue;
                }
                String code = withoutComments(Files.readString(file, StandardCharsets.UTF_8));
                if (switchesByAnnotation(code) || switchesOtherwise(code)) {
                    users.put(path, code);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return users;
    }

    private static boolean switchesByAnnotation(String code) {
        return argumentsMention(ACTIVE_PROFILES.matcher(code));
    }

    private static boolean switchesOtherwise(String code) {
        return argumentsMention(OTHER_SWITCH_CALL.matcher(code)) || PROFILE_PROPERTY.matcher(code).find()
                || PROFILE_PROPERTY_VALUE.matcher(code).find();
    }

    private static boolean argumentsMention(Matcher calls) {
        while (calls.find()) {
            if (PROD.matcher(calls.group(1)).find()) {
                return true;
            }
        }
        return false;
    }

    /** Java 주석(줄·블록)을 지운다 — 문자열·문자·텍스트 블록 안의 {@code //}·{@code /*} 는 그대로 둔다. */
    static String withoutComments(String source) {
        StringBuilder code = new StringBuilder(source.length());
        int i = 0;
        while (i < source.length()) {
            char c = source.charAt(i);
            if (source.startsWith("//", i)) {
                int end = source.indexOf('\n', i);
                i = end < 0 ? source.length() : end;
            } else if (source.startsWith("/*", i)) {
                int end = source.indexOf("*/", i + 2);
                i = end < 0 ? source.length() : end + 2;
                code.append(' ');
            } else if (source.startsWith("\"\"\"", i)) {
                int end = source.indexOf("\"\"\"", i + 3);
                end = end < 0 ? source.length() : end + 3;
                code.append(source, i, end);
                i = end;
            } else if (c == '"' || c == '\'') {
                int end = i + 1;
                while (end < source.length() && source.charAt(end) != c && source.charAt(end) != '\n') {
                    end += source.charAt(end) == '\\' ? 2 : 1;
                }
                end = Math.min(end + 1, source.length());
                code.append(source, i, end);
                i = end;
            } else {
                code.append(c);
                i++;
            }
        }
        return code.toString();
    }

    private static void write(Path root, String path, String content) throws IOException {
        Path file = root.resolve(path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content, StandardCharsets.UTF_8);
    }
}
