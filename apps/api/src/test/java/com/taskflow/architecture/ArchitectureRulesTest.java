package com.taskflow.architecture;

import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaCall.Predicates.target;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.ENUMS;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.RECORDS;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.core.domain.properties.HasName.Predicates.name;
import static com.tngtech.archunit.core.domain.properties.HasOwner.Predicates.With.owner;
import static com.tngtech.archunit.core.domain.properties.HasParameterTypes.Predicates.rawParameterTypes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noMethods;
import static com.tngtech.archunit.library.Architectures.layeredArchitecture;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;
import static com.tngtech.archunit.library.modules.syntax.ModuleRuleDefinition.modules;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.Dependency;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTag;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import com.tngtech.archunit.library.modules.syntax.AllowedModuleDependencies;
import com.tngtech.archunit.library.modules.syntax.ModuleDependencyScope;
import java.time.Clock;
import java.time.ZoneId;
import java.util.Set;
import java.util.TimeZone;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.annotation.Schedules;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.bind.annotation.ControllerAdvice;

/**
 * D-029 모듈·계층 규칙 — ADR-002 §3.3 의 AR-01 ~ AR-15 (AR-09 는 AR-07 에 흡수되어 번호가 비어 있다). 위반하면 빌드가
 * 실패한다. 운영 코드만 검사한다(테스트 소스 제외 — 통합 테스트·테스트 전용 컨트롤러가 규칙에 걸리지 않게).
 *
 * <p>ADR-002 와 다르게 옮긴 것(ADR 갱신용, P1-T06 보고서에도 같은 목록):
 * <ul>
 *   <li>AR-02: 금지 패키지에 {@code org.flywaydb..}, {@code com.zaxxer..} 추가(P1-T01 규칙에서 유지).</li>
 *   <li>AR-03: Application 계층을 {@code optionalLayer} 로 — application 클래스가 아직 없다(Phase 2 부터).</li>
 *   <li>AR-04·AR-11a·b·c·AR-15a·b: {@code allowEmptyShould(true)} — 대상 클래스·메서드가 아직 없다(규칙별 주석).</li>
 *   <li>AR-13: {@code @RestController}·{@code @RestControllerAdvice} 직접 표기 대신 {@code @Controller}·
 *       {@code @ControllerAdvice} 의 메타 애너테이션까지 — 일반 {@code @Controller} 도 presentation 에만.</li>
 *   <li>보안 필터 체인 위치: ADR §3.1 표의 {@code identity.presentation.security} 가 아니라 실제 코드의
 *       {@code identity.infrastructure.security} 가 정본(Queen 결정 B-26). 이 배치를 막는 규칙은 없다 — 프레임워크 설정은
 *       infrastructure 이고, problem 응답은 presentation 을 직접 부르지 않고 {@code HandlerExceptionResolver} 로 위임한다.</li>
 *   <li>AR-16a·b(스케줄 트리거의 자리·의존 — ADR-012 체크리스트 #10): P6-FIX-B1 에서 더했다, ADR-002 §3.3 에 요약 — D-079.</li>
 *   <li>문서화된 예외 — 빈 이름 상수 하나(P8-FIX-B6 ② — P8-FIX-B5 리뷰 R3): {@code shared.presentation.web.WebFilterConfiguration} 이
 *       {@code @Qualifier(SecurityConfiguration.SECURITY_HEADER_WRITER)}({@code identity.infrastructure.security})로 보안 체인의 헤더 작성기 빈을
 *       받는다(P8-FIX-B5 ① — 체인 앞 이른 400 도 같은 헤더). 아래 AR-07(shared 는 어떤 모듈에도 의존하지 않는다)·AR-03(presentation 은
 *       infrastructure 를 부르지 않는다)에 걸리는 {@code shared → identity.infrastructure} 소스 의존이고, main 소스에서 shared 가 다른 모듈을
 *       가져오는 곳은 이것뿐이다(P8-FIX-B6 에서 grep — P8-FIX-B7 ③ 부터 {@link SharedSourceModuleReferencesTest} 가 소스를 읽어 이 목록을 정확히
 *       고정한다: 새 참조가 생기면 빨강). 컴파일 시간 상수라 javac 가 값을 애너테이션에 복사해 바이트코드에 클래스 참조가 남지
 *       않으므로 두 규칙이 보지 못한다 — 규칙은 그대로이고 무시 설정도 더하지 않았다. 실행 시 의존(그 빈)은 이름이 어긋나면 기동 실패로
 *       드러난다. 그 클래스의 메서드·타입을 쓰면 바이트코드에 남아 AR-07 이 실패한다(그래서 빈으로 받는다).</li>
 * </ul>
 * D-029a {@code shared} 예외: 다른 모듈은 shared 의 어느 클래스든 쓸 수 있지만(AR-06 공개 API 에 shared 전부), 계층 방향은
 * shared 에도 적용되고(AR-03 — 예: {@code task.infrastructure → shared.infrastructure} 는 같은 계층이라 허용,
 * {@code task.domain → shared.infrastructure} 는 금지), shared 는 다른 어떤 모듈에도 의존하지 않는다(AR-07 — 허용 목록에
 * {@code fromModule("shared")} 가 없다).
 */
@AnalyzeClasses(packages = "com.taskflow", importOptions = ImportOption.DoNotIncludeTests.class)
@ArchTag("AC-355") // the wiki module and its allowed dependencies (W3) — P-12 tag
class ArchitectureRulesTest {

    static final String MODULES = "shared|identity|workspace|team|project|workflow|customfield"
            + "|task|milestone|collaboration|attachment|notification|dashboard|wiki";

    // AR-01 모든 클래스는 com.taskflow.<모듈>.<계층>.. 안에 있다 (진입점 @SpringBootApplication 하나만 예외)
    @ArchTest
    static final ArchRule AR01_every_class_in_module_layer = classes()
            .that().resideInAPackage("com.taskflow..")
            .and().areNotAnnotatedWith(SpringBootApplication.class)
            .should().haveNameMatching("com\\.taskflow\\.(" + MODULES + ")\\.(domain|application|infrastructure|presentation)\\..+")
            .as("AR-01 클래스는 com.taskflow.<모듈>.<domain|application|infrastructure|presentation> 아래에 둔다");

    // AR-02 도메인 순수성
    @ArchTest
    static final ArchRule AR02_domain_is_pure = noClasses()
            .that().resideInAPackage("com.taskflow.*.domain..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "org.springframework..", "jakarta..", "java.sql..", "javax.sql..",
                    "tools.jackson..", "com.fasterxml.jackson..", "org.slf4j..", "org.mariadb..",
                    "org.flywaydb..", "com.zaxxer..")
            .as("AR-02 domain 은 순수 Java — Spring·Jakarta·JDBC·Jackson·로깅·DB 드라이버에 의존하지 않는다");

    // AR-03 계층 방향 (같은 계층끼리는 ArchUnit 이 항상 허용 → 모듈 간은 AR-06 이 막는다)
    @ArchTest
    static final ArchRule AR03_layer_direction = layeredArchitecture()
            .consideringOnlyDependenciesInLayers()
            .layer("Domain").definedBy("com.taskflow.*.domain..")
            // 빈 계층 허용: application 클래스는 Phase 2 부터 생긴다. 생기면 그대로 검사 대상이 된다.
            .optionalLayer("Application").definedBy("com.taskflow.*.application..")
            .layer("Infrastructure").definedBy("com.taskflow.*.infrastructure..")
            .layer("Presentation").definedBy("com.taskflow.*.presentation..")
            .whereLayer("Presentation").mayNotBeAccessedByAnyLayer()
            .whereLayer("Infrastructure").mayNotBeAccessedByAnyLayer()
            .whereLayer("Application").mayOnlyBeAccessedByLayers("Presentation", "Infrastructure")
            .as("AR-03 presentation → application → domain, infrastructure → application + domain");

    // AR-04 application 은 웹·HTTP·JDBC 를 모른다
    @ArchTest
    static final ArchRule AR04_application_has_no_web_or_jdbc = noClasses()
            .that().resideInAPackage("com.taskflow.*.application..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "jakarta.servlet..", "org.springframework.web..", "org.springframework.http..",
                    "org.springframework.jdbc..", "java.sql..", "javax.sql..")
            .as("AR-04 application 은 Servlet·Spring Web·HTTP·JDBC 에 의존하지 않는다")
            // 빈 대상 허용: application 클래스는 Phase 2 부터 생긴다.
            .allowEmptyShould(true);

    // AR-05 presentation 은 포트를 쓰지 않는다 (같은 모듈 포함 — 권한 검사 우회 차단)
    @ArchTest
    static final ArchRule AR05_presentation_does_not_use_ports = noClasses()
            .that().resideInAPackage("com.taskflow.*.presentation..")
            .should().dependOnClassesThat().resideInAPackage("com.taskflow.*.application.port..")
            .as("AR-05 presentation 은 application.port(영속성·파일·메일 경계)를 직접 쓰지 않는다");

    // AR-05b presentation 이 보는 domain 은 enum·record 뿐 (shared.domain 은 예외 — DomainException·ErrorCode 등)
    @ArchTest
    static final ArchRule AR05b_presentation_sees_only_domain_values = noClasses()
            .that().resideInAPackage("com.taskflow.*.presentation..")
            .should().dependOnClassesThat(resideInAPackage("com.taskflow.*.domain..")
                    .and(not(resideInAPackage("com.taskflow.shared.domain..")))
                    .and(not(ENUMS)).and(not(RECORDS)))
            .as("AR-05b presentation 이 쓰는 domain 타입은 enum·record 뿐(shared.domain 제외)");

    // AR-06 모듈 사이는 공개 API 로만: shared 전부(D-029a), 다른 모듈의 application(포트 제외), domain 의 enum·record
    static final DescribedPredicate<JavaClass> PUBLIC_API_OF_A_MODULE =
            resideInAPackage("com.taskflow.shared..")
                    .or(resideInAPackage("com.taskflow.*.application..")
                            .and(not(resideInAPackage("com.taskflow.*.application.port.."))))
                    .or(resideInAPackage("com.taskflow.*.domain..").and(ENUMS.or(RECORDS)))
                    .as("shared 의 클래스, 또는 다른 모듈의 application(포트 제외), 또는 domain 의 enum·record");

    @ArchTest
    static final ArchRule AR06_modules_meet_only_through_public_api = modules()
            .definedByPackages("com.taskflow.(*)..")
            .derivingNameFromPattern("$1")
            .should().onlyDependOnEachOtherThroughClassesThat(PUBLIC_API_OF_A_MODULE)
            .as("AR-06 모듈 사이는 공개 API(shared, application(포트 제외), domain 의 enum·record)로만 만난다");

    // AR-07 모듈 의존 허용 목록 (ADR-001 §3.3 표와 글자 그대로 같아야 한다). shared 는 항목이 없어 어떤 모듈에도 의존 불가.
    static final AllowedModuleDependencies ALLOWED = AllowedModuleDependencies.allow()
            .fromModule("identity").toModules("shared")
            .fromModule("workspace").toModules("identity", "shared")
            .fromModule("team").toModules("workspace", "identity", "shared")
            .fromModule("project").toModules("team", "workspace", "identity", "shared")
            .fromModule("workflow").toModules("project", "shared")
            .fromModule("customfield").toModules("project", "shared")
            .fromModule("task").toModules("workflow", "customfield", "project", "identity", "shared")
            .fromModule("milestone").toModules("task", "project", "shared")
            .fromModule("attachment").toModules("task", "project", "shared")
            .fromModule("collaboration").toModules("attachment", "task", "project", "identity", "shared")
            .fromModule("notification").toModules("collaboration", "task", "project", "identity", "shared")
            .fromModule("dashboard").toModules("milestone", "task", "workflow", "project", "workspace", "identity", "shared")
            .fromModule("wiki").toModules("attachment", "workspace", "identity", "shared");

    @ArchTest
    static final ArchRule AR07_modules_respect_allowed_dependencies = modules()
            .definedByPackages("com.taskflow.(*)..")
            .derivingNameFromPattern("$1")
            .should().respectTheirAllowedDependencies(ALLOWED, ModuleDependencyScope.consideringOnlyDependenciesBetweenModules())
            .as("AR-07 모듈 의존은 허용 목록(ADR-001 §3.3)만 — shared 는 어떤 모듈에도 의존하지 않는다(D-029a)");

    // AR-08 모듈 순환 금지 (AR-07 이 비순환이어도 허용 목록 실수를 잡고 순환 경로를 그대로 보여 준다)
    @ArchTest
    static final ArchRule AR08_modules_are_free_of_cycles = slices()
            .matching("com.taskflow.(*)..")
            .should().beFreeOfCycles()
            .as("AR-08 모듈 간 순환 금지");

    // AR-09 — 비어 있음: 초안의 "shared 는 아무 모듈에도 의존하지 않는다"가 AR-07 에 흡수됐다(ADR-002 §3.3).

    // AR-10 트랜잭션 경계는 application 에만
    @ArchTest
    static final ArchRule AR10a_transactional_classes_only_in_application = noClasses()
            .that().resideOutsideOfPackage("com.taskflow.*.application..")
            .should().beAnnotatedWith(Transactional.class)
            .orShould().dependOnClassesThat().haveFullyQualifiedName("jakarta.transaction.Transactional")
            .as("AR-10a @Transactional 클래스는 application 에만, jakarta.transaction.Transactional 은 쓰지 않는다");

    @ArchTest
    static final ArchRule AR10b_transactional_methods_only_in_application = noMethods()
            .that().areDeclaredInClassesThat().resideOutsideOfPackage("com.taskflow.*.application..")
            .should().beAnnotatedWith(Transactional.class)
            .as("AR-10b @Transactional 메서드는 application 에만");

    // AR-11 순환을 끊는 리스너는 발행자 트랜잭션에 동기로 합류한다 (overview §4 규칙 E3·E7)
    static final ArchCondition<JavaMethod> JOIN_CALLER_TRANSACTION =
            new ArchCondition<>("@Transactional(propagation = MANDATORY) 를 가진다") {
                @Override
                public void check(JavaMethod method, ConditionEvents events) {
                    boolean mandatory = method.tryGetAnnotationOfType(Transactional.class)
                            .map(tx -> tx.propagation() == Propagation.MANDATORY).orElse(false);
                    if (!mandatory) {
                        events.add(SimpleConditionEvent.violated(method,
                                method.getFullName() + " 는 발행자 트랜잭션에 합류하지 않는다(MANDATORY 아님)"));
                    }
                }
            };

    @ArchTest
    static final ArchRule AR11a_event_listeners_join_caller_tx = methods()
            .that().areAnnotatedWith(EventListener.class)
            .should().beDeclaredInClassesThat().resideInAPackage("com.taskflow.*.application..")
            .andShould(JOIN_CALLER_TRANSACTION)
            .as("AR-11a @EventListener 는 application 에, 발행자 트랜잭션에 MANDATORY 로 합류")
            // 빈 대상 허용: 모듈 간 이벤트 리스너는 Phase 2(가입 → 개인 워크스페이스) 부터 생긴다.
            .allowEmptyShould(true);

    @ArchTest
    static final ArchRule AR11b_event_listeners_are_synchronous = noMethods()
            .that().areAnnotatedWith(EventListener.class)
            .should().beAnnotatedWith(Async.class)
            .as("AR-11b @EventListener 는 @Async 가 아니다(같은 트랜잭션의 동기 리스너)")
            // 빈 대상 허용: 리스너가 아직 없다(AR-11a 와 같음).
            .allowEmptyShould(true);

    @ArchTest
    static final ArchRule AR11c_after_commit_listeners_only_in_infrastructure = methods()
            .that().areAnnotatedWith(TransactionalEventListener.class)
            .should().beDeclaredInClassesThat().resideInAPackage("com.taskflow.*.infrastructure..")
            .as("AR-11c 커밋 뒤 리스너(@TransactionalEventListener)는 infrastructure 에만")
            // 빈 대상 허용: 커밋 뒤 작업(재설정 메일 비동기 발송 등)은 Phase 2 부터 생긴다.
            .allowEmptyShould(true);

    // AR-12 JDBC 는 infrastructure 에만
    @ArchTest
    static final ArchRule AR12_jdbc_only_in_infrastructure = noClasses()
            .that().resideOutsideOfPackage("com.taskflow.*.infrastructure..")
            .should().dependOnClassesThat().resideInAnyPackage("org.springframework.jdbc..", "java.sql..", "javax.sql..")
            .as("AR-12 JDBC(Spring JDBC·java.sql·javax.sql)는 infrastructure 에서만 쓴다");

    // AR-13 웹 진입점은 presentation 에만 (ADR 의 @RestController·@RestControllerAdvice 를 메타 애너테이션까지 확장)
    @ArchTest
    static final ArchRule AR13_web_entry_points_in_presentation = classes()
            .that().areMetaAnnotatedWith(Controller.class).or().areMetaAnnotatedWith(ControllerAdvice.class)
            .should().resideInAPackage("com.taskflow.*.presentation..")
            .as("AR-13 컨트롤러·컨트롤러 어드바이스(@RestController·@RestControllerAdvice 포함)는 presentation 에만");

    // AR-14 시간·ID 는 주입된 Clock·IdGenerator 로만 (D-006, D-007)
    @ArchTest
    static final ArchRule AR14_time_and_ids_are_injected = noClasses()
            .that().resideInAPackage("com.taskflow..")
            .should().callMethodWhere(target(name("now"))
                    .and(target(owner(resideInAPackage("java.time"))))
                    .and(not(target(rawParameterTypes(Clock.class))))
                    .as("java.time 의 now(…) 중 Clock 을 받지 않는 것"))
            .orShould().callMethod(System.class, "currentTimeMillis")
            .orShould().callMethod(ZoneId.class, "systemDefault")
            .orShould().callMethod(TimeZone.class, "getDefault")
            .orShould().callMethod(UUID.class, "randomUUID")
            .as("AR-14 시간·ID 는 주입된 Clock·IdGenerator 로만 만든다(now()·currentTimeMillis·기본 시간대·randomUUID 금지)");

    // AR-15 상향 조회 SPI (overview §4.2 E8)
    //   15a: SPI 구현은 SPI 소유 모듈을 spi 패키지(·domain 값 타입) 밖으로 되부르지 않는다 — 실행 시 재귀 방지.
    //        AR-07 은 milestone -> task 같은 상위 -> 하위 의존을 허용하므로 이 되부름을 잡지 못한다.
    static final ArchCondition<JavaClass> NOT_CALL_BACK_INTO_SPI_OWNER =
            new ArchCondition<>("SPI 소유 모듈을 spi 패키지 밖으로 되부르지 않는다") {
                @Override
                public void check(JavaClass impl, ConditionEvents events) {
                    Set<String> owners = impl.getAllRawInterfaces().stream()
                            .map(JavaClass::getPackageName)
                            .filter(p -> p.matches("com\\.taskflow\\.[a-z]+\\.application\\.spi(\\..+)?"))
                            .map(p -> p.split("\\.")[2])
                            .collect(Collectors.toSet());
                    for (Dependency d : impl.getDirectDependenciesFromSelf()) {
                        String target = d.getTargetClass().getPackageName();
                        for (String owner : owners) {
                            String base = "com.taskflow." + owner;
                            boolean intoOwner = target.equals(base) || target.startsWith(base + ".");
                            boolean allowed = target.startsWith(base + ".application.spi") || target.startsWith(base + ".domain");
                            if (intoOwner && !allowed) {
                                events.add(SimpleConditionEvent.violated(d,
                                        impl.getName() + " 가 SPI 소유 모듈 " + owner + " 를 되부른다 — " + d.getDescription()));
                            }
                        }
                    }
                }
            };

    @ArchTest
    static final ArchRule AR15a_spi_implementations_do_not_call_back = classes()
            .that().implement(resideInAPackage("com.taskflow.*.application.spi.."))
            .should(NOT_CALL_BACK_INTO_SPI_OWNER)
            .as("AR-15a 상향 조회 SPI 구현은 SPI 소유 모듈을 spi·domain 밖으로 되부르지 않는다")
            // 빈 대상 허용: 상향 조회 SPI 4종은 Phase 2~5 에서 생긴다(ADR-002 §8).
            .allowEmptyShould(true);

    //   15b: spi 패키지에는 인터페이스와 결과 record 만 (구현·상태를 두지 않는다)
    @ArchTest
    static final ArchRule AR15b_spi_packages_hold_only_interfaces_and_records = classes()
            .that().resideInAPackage("com.taskflow.*.application.spi..")
            .should().beInterfaces().orShould().beRecords()
            .as("AR-15b application.spi 에는 인터페이스와 record 만")
            // 빈 대상 허용: spi 패키지가 아직 없다(AR-15a 와 같음).
            .allowEmptyShould(true);

    // AR-16 스케줄 작업의 자리 (ADR-012 §8·체크리스트 #10, D-032·D-073 — P6-FIX-B1 에서 추가, ADR-002 §3.3 에 요약 — D-079)
    //   16a: @Scheduled 메서드는 <모듈>.infrastructure.scheduling 에만 — 트리거는 프레임워크 진입점일 뿐이고 일은 application 서비스가 한다
    //        (트랜잭션 경계는 application 에 — AR-10).
    @ArchTest
    static final ArchRule AR16a_scheduled_methods_only_in_infrastructure_scheduling = methods()
            .that().areAnnotatedWith(Scheduled.class).or().areAnnotatedWith(Schedules.class)
            .should().beDeclaredInClassesThat().resideInAPackage("com.taskflow.*.infrastructure.scheduling..")
            .as("AR-16a @Scheduled 메서드는 <모듈>.infrastructure.scheduling 에만");

    //   16b: infrastructure.scheduling 은 같은 모듈의 application·shared(domain·application)·JDK·Spring 스케줄링/컨텍스트·SLF4J 에만
    //        의존한다 — 저장소 어댑터·JDBC·웹·다른 모듈을 직접 부르지 않는다(AR-07·AR-12 는 infrastructure 의 이런 호출을 막지 않는다).
    //        켜고 끄는 조건(Boot autoconfigure.condition — D-074 의 @ConditionalOnBooleanProperty)도 허용한다.
    static final ArchCondition<JavaClass> ONLY_CALL_ITS_OWN_APPLICATION =
            new ArchCondition<>("같은 모듈 application·shared(domain·application)·JDK·Spring 스케줄링/컨텍스트(+조건)·SLF4J 에만 의존한다") {
                @Override
                public void check(JavaClass trigger, ConditionEvents events) {
                    String module = trigger.getPackageName().split("\\.")[2];
                    for (Dependency d : trigger.getDirectDependenciesFromSelf()) {
                        JavaClass target = d.getTargetClass().getBaseComponentType();
                        if (!target.isPrimitive() && !allowedFromScheduling(target.getPackageName(), module)) {
                            events.add(SimpleConditionEvent.violated(d, trigger.getName()
                                    + " 가 스케줄 트리거에 허용되지 않은 것에 의존한다 — " + d.getDescription()));
                        }
                    }
                }
            };

    private static boolean allowedFromScheduling(String target, String module) {
        String own = "com.taskflow." + module;
        return target.startsWith("java.")
                || inPackage(target, own + ".application") || inPackage(target, own + ".infrastructure.scheduling")
                || inPackage(target, "com.taskflow.shared.domain") || inPackage(target, "com.taskflow.shared.application")
                || inPackage(target, "org.springframework.scheduling") || inPackage(target, "org.springframework.context")
                || inPackage(target, "org.springframework.boot.autoconfigure.condition")
                || inPackage(target, "org.slf4j");
    }

    private static boolean inPackage(String target, String base) {
        return target.equals(base) || target.startsWith(base + ".");
    }

    @ArchTest
    static final ArchRule AR16b_scheduling_only_calls_its_own_application = classes()
            .that().resideInAPackage("com.taskflow.*.infrastructure.scheduling..")
            .should(ONLY_CALL_ITS_OWN_APPLICATION)
            .as("AR-16b infrastructure.scheduling 은 같은 모듈 application·shared(domain·application)·JDK·Spring 스케줄링/"
                    + "컨텍스트(+조건 스위치)·SLF4J 에만 의존한다");
}
