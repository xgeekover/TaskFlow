# ADR-002: Clean Architecture 와 모듈 의존성 규칙

| 항목 | 내용 |
|---|---|
| 날짜 | 2026-10-25 |
| 근거 결정 | D-029(모듈·계층·ArchUnit), D-005(JdbcClient), D-006(IdGenerator), D-007(Clock), D-026(같은 트랜잭션 알림), D-038(D-029a `shared` 예외·D-007a `MicrosecondClock`·D-012a 보강), D-045(P-17 ArchUnit 실행 확인), D-047(보안 필터 체인 위치·`ArchitectureRulesTest`), D-049(백엔드 규약 — wrapper+`@NotNull`, UUID 형식), CLAUDE.md §2 |
| 관련 | ADR-001, `architecture-overview.md` §3~§5·§11, 실제 코드 `apps/api/src/test/java/com/taskflow/architecture/ArchitectureRulesTest.java`(규칙의 정본) |
| 갱신 | 2026-10-25 P0-T08-ADR — P1-T06 이식본과 다르게 옮긴 6건(§3.3.1), 보안 설정 위치(§3.1), P1-T06 규약(§3.5) 반영 · 2026-10-31 P4-T06 — §8 조회 SPI 목록에 `CustomFieldUserLookup`(D-062) |

## 1. 상태

**Accepted** — 계층 구조와 "모듈 간에는 application 공개 API(+domain 값 타입)만, 순환 금지"(D-029), `shared` 는 같은 계층에서 어느 모듈이든 쓰고 다른 모듈에 의존하지 않음(D-038 D-029a), 보안 필터 체인 = `identity.infrastructure.security`·테스트 파일 = `ArchitectureRulesTest`(D-047).
**Accepted(구현 채택)** — AR-01 ~ AR-16(§3.3, `@ArchTest` 21개 — AR-16a·b 는 Phase 6 P6-FIX-B1 에서 추가, D-079): Queen 이 P1-T06 에 배정한 이식으로 실제 코드가 됐고 `./gradlew test` 에서 위반하면 빌드가 실패한다. 이로써 이 ADR 초안이 정했던 범위 — 포트의 모듈 비공개(AR-05·AR-06), presentation 의 domain 사용 범위(AR-05b), 모듈 허용 목록(AR-07), 이벤트 리스너 규칙(AR-11), 시간·ID 규칙(AR-14), **상향 조회 SPI 패키지(`application.spi`)와 그 규칙(AR-15)** — 이 빌드 규칙으로 채택됐다. 결정 로그에 별도 D-번호는 없다(Queen 등록 대상).
**Proposed** — "현재 사용자"를 포트가 아닌 명시적 `actorId` 로 전달(§3.1 — application 코드가 생기는 Phase 2 에 확정), 대상이 생긴 뒤 `allowEmptyShould`·`optionalLayer` 해제(§3.3.1).

## 2. 문맥과 문제

D-029 는 **무엇을** 지킬지 정했지만, ArchUnit 으로 옮길 때 다음 빈틈이 생긴다.

1. **같은 계층끼리의 모듈 간 접근**: `layeredArchitecture()` 는 같은 계층 사이 접근을 항상 허용한다. `task.infrastructure → identity.infrastructure` 는 계층 규칙만으로는 통과한다 [실측: §3.4].
2. **포트 우회**: 포트(`application.port`)도 application 패키지라 "application 만 허용"이면 다른 모듈이 `ProjectRepository` 를 직접 불러 검증·권한을 건너뛸 수 있다. 같은 모듈의 컨트롤러도 마찬가지다.
3. **"domain 값 타입"의 경계**가 모호하다 — 엔티티·정책 클래스까지 다른 모듈이 쓰면 캡슐화가 무너진다.
4. 원본 §5 의 예시 구조는 `domain/repository` 에 저장소를 두지만, D-029 는 포트를 application 에 둔다(정본은 D-029).
5. 순환을 끊는 이벤트(overview §4)가 비동기·새 트랜잭션으로 바뀌면 원자성이 조용히 깨진다.
6. `Instant.now()` 한 줄이 JVM 기본 시간대(이 Mac: Asia/Seoul)·비결정 테스트를 끌어들인다.
7. 계약이 하위 모듈의 응답에 상위 모듈 데이터를 **필수로** 요구하는 곳이 4개 있다(`CurrentUser.personalWorkspaceId`, `Project.taskCounts`, `WorkflowStatus.taskCount`, `TaskSummary.milestone`·`Timeline.milestones` — overview §3.3). import 하면 순환, SQL 로 상위 테이블을 조인하면 ArchUnit 이 못 잡는 숨은 역의존이다. 의존을 뒤집는 조회 인터페이스(SPI)를 두되, 구현이 소유 모듈을 되부르면 실행 시 재귀가 생기는데 **허용 목록(AR-07)은 이 되부름을 허용**한다 [실측: §3.4].

## 3. 선택한 결정

### 3.1 모듈 안 패키지 구조

```
com.taskflow
├─ TaskflowApplication                 @SpringBootApplication — 루트에 하나(AR-01 의 유일한 예외)
└─ <module>
   ├─ domain/          model/, policy/, exception/      순수 Java
   ├─ application/     *Service, command/, query/, event/, spi/(상향 조회 — 공개), port/(경계 — 비공개)
   ├─ infrastructure/  persistence/(JdbcClient 어댑터), storage/, mail/, scheduling/, config/, security/(identity 만)
   └─ presentation/    rest/(controller, request, response), web/(shared 만 — 서블릿 필터·바인딩)
```

[구현] Phase 1 골격에 실제로 있는 패키지(P1-T01·P1-T06): `identity.infrastructure.security`(`SecurityConfiguration`·`HeaderOnlyCsrfTokenRequestHandler`·`ProblemSecurityHandler`), `shared.domain`(`ErrorCode`·`FieldErrorCode`·`DomainException`·`FieldViolation`·`IdGenerator`·`UuidV7Generator`), `shared.infrastructure.config`(`SharedKernelConfiguration`·`MicrosecondClock`·`ProductionSettingsInitializer`), `shared.infrastructure.persistence`(`JdbcValues`·`MariaDbSqlExceptionTranslator`·`PersistenceConfiguration`), `shared.presentation.rest`(`GlobalExceptionHandler`·`Problems`·`ApiProblem`·`ApiFieldError`·`FieldErrorCodes`·`RequestErrors`·`ProblemErrorController`), `shared.presentation.web`(`TraceIdFilter`·`WebFilterConfiguration`·`UuidBindingAdvice`·`UuidFormatConfiguration`). application 계층 클래스는 아직 없다(Phase 2 부터).

| 놓을 것 | 위치 | 비고 |
|---|---|---|
| 엔티티·값 객체·불변식·도메인 예외 | `domain` | 다른 모듈에 내보낼 값은 `enum`·`record` 로 만든다 |
| 유스케이스(트랜잭션 경계·권한 검사·조율) | `application` 의 `*Service` | 구현이 하나면 인터페이스 없이 클래스(D-029) |
| 명령·조회 결과 | `application` 의 record | 다른 모듈이 받는 반환 타입도 이것 |
| 이벤트 | `application.event` 의 record | 공개 API 의 일부 — 상위 모듈이 구독 |
| 상향 조회 SPI | `application.spi` 의 인터페이스·결과 record | 공개 API 의 일부 — **상위 모듈이 구현**(overview §4.2 E8). 읽기 전용, ID 묶음 단위. 계약의 상향 필드 4곳에만(overview §3.3 표) |
| 포트 | `application.port` | **경계에만**: 영속성 `*Repository`, `FileStorage`, `EmailSender`. 모듈 비공개 |
| 포트 구현·SQL·RowMapper | `infrastructure.persistence` | `JdbcClient` 는 여기서만(AR-12) |
| 스케줄 트리거 | `infrastructure.scheduling` | `@Scheduled` 메서드는 application 서비스를 부르기만 한다 |
| 컨트롤러·요청/응답 DTO | `presentation.rest` | Bean Validation 은 요청 DTO 에. 필수 필드는 wrapper + `@NotNull`(§3.5, D-049) |
| 보안 필터 체인·CSRF 핸들러·보안 진입점 | `identity.infrastructure.security` | **프레임워크 설정은 infrastructure**(D-047 — 실제 코드가 정본, 초안의 `identity.presentation.security` 를 대체). 진입점(`ProblemSecurityHandler`)은 problem 을 직접 만들지 않고 `HandlerExceptionResolver` 로 전역 예외 처리기에 넘긴다 — infrastructure 가 presentation 을 import 하지 않아 AR-03 을 지킨다 |
| 오류 코드·도메인 예외 | `shared.domain` | `ErrorCode`(계약 56개 — 코드마다 HTTP 상태·고정 제목을 가진 순수 Java 값), `FieldErrorCode`(8개), `DomainException` |
| problem 작성·전역 예외 처리·필드 오류 매핑 | `shared.presentation.rest` | `GlobalExceptionHandler`(`@RestControllerAdvice`)·`Problems`·`FieldErrorCodes`·`RequestErrors`, 컨테이너 ERROR 디스패치용 `ProblemErrorController` — 모든 모듈이 공유 |
| traceId 필터·UUID 바인딩 | `shared.presentation.web` | `TraceIdFilter`(order `HIGHEST_PRECEDENCE + 10` — 보안 체인보다 앞), `UuidBindingAdvice`(`@ControllerAdvice` — AR-13 대상)·`UuidFormatConfiguration` |
| JDBC 예외 번역 | `shared.infrastructure.persistence` | `MariaDbSqlExceptionTranslator` — MariaDB 1020 → `OptimisticLockingFailureException`(→ 409, overview §11) |

- **포트는 경계에만**(D-029): 시계는 `java.time.Clock` 빈을 그대로 주입한다(포트 불필요). "현재 사용자"는 presentation 이 `SecurityContext` 에서 꺼내 `actorId` 로 **명시적으로** 넘긴다 — application 에 현재 사용자 포트를 두지 않는다 **[Proposed]**. 이벤트 리스너·스케줄 작업처럼 HTTP 요청이 없는 경로에서도 같은 서비스를 그대로 쓰기 위해서다.
- 원본 §5 의 `domain/repository` 대신 영속성 포트는 `application.port` 에 둔다(D-029). 도메인은 저장 방식의 존재를 모르고, 단위 테스트는 도메인 객체만으로 끝난다.

### 3.2 의존 규칙 (요약)

| from \ to | 같은 모듈 domain | 같은 모듈 application | 같은 모듈 infra | 같은 모듈 presentation | 다른 모듈 | shared |
|---|---|---|---|---|---|---|
| domain | ✓ | ✗ | ✗ | ✗ | domain 의 enum·record 만 | `shared.domain` |
| application | ✓ | ✓ | ✗ | ✗ | application(포트 제외), domain enum·record — 허용 목록 안에서 | `shared.domain`·`shared.application` |
| infrastructure | ✓ | ✓(포트 구현) | ✓ | ✗ | 위와 같음 | + `shared.infrastructure` |
| presentation | enum·record 만 | ✓(포트 제외) | ✗ | ✓ | 위와 같음 | + `shared.presentation` |

"허용 목록"은 ADR-001 §3.3 · overview §3.2 의 DAG 다. `shared` 열의 의미(D-038 D-029a): 다른 모듈은 `shared` 의 어느 클래스든 쓸 수 있지만(AR-06 의 공개 API 에 `shared` 전부) 계층 방향은 `shared` 에도 적용되고(AR-03), `shared` 는 어떤 모듈에도 의존하지 않는다(AR-07 — `fromModule("shared")` 없음).

### 3.3 ArchUnit 규칙 — 정확한 표현

위치: `apps/api/src/test/java/com/taskflow/architecture/ArchitectureRulesTest.java`(D-047 — P1-T06 이식본, **규칙의 정본은 이 코드**),
`@AnalyzeClasses(packages = "com.taskflow", importOptions = ImportOption.DoNotIncludeTests.class)` — 운영 코드만 검사한다(통합 테스트·테스트 전용 컨트롤러가 규칙에 걸리지 않게).
`./gradlew test` 에 포함되므로 위반하면 빌드가 실패한다(D-029). ArchUnit 1.5.1(`archunit-junit5`, D-002) — JUnit 6 환경에서 실제로 실행됨(D-045 P-17).

아래는 이식본의 규칙 본문이다(`.as(…)` 설명과 주석 일부 생략). 초안과 다르게 옮긴 곳은 §3.3.1 표에 모았다.

```java
@AnalyzeClasses(packages = "com.taskflow", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureRulesTest {

    static final String MODULES = "shared|identity|workspace|team|project|workflow|customfield"
        + "|task|milestone|collaboration|attachment|notification|dashboard|wiki";

    // AR-01 모든 클래스는 com.taskflow.<모듈>.<계층>.. 안에 있다 (진입점 @SpringBootApplication 하나만 예외)
    @ArchTest static final ArchRule AR01_every_class_in_module_layer = classes()
        .that().resideInAPackage("com.taskflow..")
        .and().areNotAnnotatedWith(SpringBootApplication.class)
        .should().haveNameMatching("com\\.taskflow\\.(" + MODULES + ")\\.(domain|application|infrastructure|presentation)\\..+");

    // AR-02 도메인 순수성 (§3.3.1 ② — Flyway·Hikari 추가)
    @ArchTest static final ArchRule AR02_domain_is_pure = noClasses()
        .that().resideInAPackage("com.taskflow.*.domain..")
        .should().dependOnClassesThat().resideInAnyPackage(
            "org.springframework..", "jakarta..", "java.sql..", "javax.sql..",
            "tools.jackson..", "com.fasterxml.jackson..", "org.slf4j..", "org.mariadb..",
            "org.flywaydb..", "com.zaxxer..");

    // AR-03 계층 방향 (같은 계층끼리는 ArchUnit 이 항상 허용 → 모듈 간은 AR-06 이 막는다)
    // Application 은 optionalLayer (§3.3.1 ③ — application 클래스는 Phase 2 부터)
    @ArchTest static final ArchRule AR03_layer_direction = layeredArchitecture()
        .consideringOnlyDependenciesInLayers()
        .layer("Domain").definedBy("com.taskflow.*.domain..")
        .optionalLayer("Application").definedBy("com.taskflow.*.application..")
        .layer("Infrastructure").definedBy("com.taskflow.*.infrastructure..")
        .layer("Presentation").definedBy("com.taskflow.*.presentation..")
        .whereLayer("Presentation").mayNotBeAccessedByAnyLayer()
        .whereLayer("Infrastructure").mayNotBeAccessedByAnyLayer()
        .whereLayer("Application").mayOnlyBeAccessedByLayers("Presentation", "Infrastructure");

    // AR-04 application 은 웹·HTTP·JDBC 를 모른다
    @ArchTest static final ArchRule AR04_application_has_no_web_or_jdbc = noClasses()
        .that().resideInAPackage("com.taskflow.*.application..")
        .should().dependOnClassesThat().resideInAnyPackage(
            "jakarta.servlet..", "org.springframework.web..", "org.springframework.http..",
            "org.springframework.jdbc..", "java.sql..", "javax.sql..")
        .allowEmptyShould(true);   // §3.3.1 ④

    // AR-05 presentation 은 포트를 쓰지 않는다 (같은 모듈 포함 — 권한 검사 우회 차단)
    @ArchTest static final ArchRule AR05_presentation_does_not_use_ports = noClasses()
        .that().resideInAPackage("com.taskflow.*.presentation..")
        .should().dependOnClassesThat().resideInAPackage("com.taskflow.*.application.port..");

    // AR-05b presentation 이 보는 domain 은 enum·record 뿐 (shared.domain 은 예외 — DomainException 등)
    @ArchTest static final ArchRule AR05b_presentation_sees_only_domain_values = noClasses()
        .that().resideInAPackage("com.taskflow.*.presentation..")
        .should().dependOnClassesThat(resideInAPackage("com.taskflow.*.domain..")
            .and(not(resideInAPackage("com.taskflow.shared.domain..")))
            .and(not(ENUMS)).and(not(RECORDS)));

    // AR-06 모듈 사이는 공개 API 로만: shared 전부, 다른 모듈의 application(포트 제외), domain 의 enum·record
    static final DescribedPredicate<JavaClass> PUBLIC_API_OF_A_MODULE =
        resideInAPackage("com.taskflow.shared..")
            .or(resideInAPackage("com.taskflow.*.application..")
                .and(not(resideInAPackage("com.taskflow.*.application.port.."))))
            .or(resideInAPackage("com.taskflow.*.domain..").and(ENUMS.or(RECORDS)))
            .as("shared 의 클래스, 또는 다른 모듈의 application(포트 제외), 또는 domain 의 enum·record");

    @ArchTest static final ArchRule AR06_modules_meet_only_through_public_api = modules()
        .definedByPackages("com.taskflow.(*)..")
        .derivingNameFromPattern("$1")
        .should().onlyDependOnEachOtherThroughClassesThat(PUBLIC_API_OF_A_MODULE);

    // AR-07 모듈 의존 허용 목록 (ADR-001 §3.3 표와 글자 그대로 같아야 한다)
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

    @ArchTest static final ArchRule AR07_modules_respect_allowed_dependencies = modules()
        .definedByPackages("com.taskflow.(*)..")
        .derivingNameFromPattern("$1")
        .should().respectTheirAllowedDependencies(ALLOWED, ModuleDependencyScope.consideringOnlyDependenciesBetweenModules());

    // AR-08 모듈 순환 금지 (AR-07 이 비순환이어도 허용 목록 실수를 잡고 순환 경로를 그대로 보여 준다)
    @ArchTest static final ArchRule AR08_modules_are_free_of_cycles = slices()
        .matching("com.taskflow.(*)..")
        .should().beFreeOfCycles();

    // AR-10 트랜잭션 경계는 application 에만
    @ArchTest static final ArchRule AR10a_transactional_classes_only_in_application = noClasses()
        .that().resideOutsideOfPackage("com.taskflow.*.application..")
        .should().beAnnotatedWith(Transactional.class)
        .orShould().dependOnClassesThat().haveFullyQualifiedName("jakarta.transaction.Transactional");

    @ArchTest static final ArchRule AR10b_transactional_methods_only_in_application = noMethods()
        .that().areDeclaredInClassesThat().resideOutsideOfPackage("com.taskflow.*.application..")
        .should().beAnnotatedWith(Transactional.class);

    // AR-11 순환을 끊는 리스너는 발행자 트랜잭션에 동기로 합류한다 (overview §4 규칙 E3·E7)
    static final ArchCondition<JavaMethod> JOIN_CALLER_TRANSACTION =
        new ArchCondition<>("@Transactional(propagation = MANDATORY) 를 가진다") {
            @Override public void check(JavaMethod method, ConditionEvents events) {
                boolean mandatory = method.tryGetAnnotationOfType(Transactional.class)
                    .map(tx -> tx.propagation() == Propagation.MANDATORY).orElse(false);
                if (!mandatory) {
                    events.add(SimpleConditionEvent.violated(method,
                        method.getFullName() + " 는 발행자 트랜잭션에 합류하지 않는다(MANDATORY 아님)"));
                }
            }
        };

    @ArchTest static final ArchRule AR11a_event_listeners_join_caller_tx = methods()
        .that().areAnnotatedWith(EventListener.class)
        .should().beDeclaredInClassesThat().resideInAPackage("com.taskflow.*.application..")
        .andShould(JOIN_CALLER_TRANSACTION)
        .allowEmptyShould(true);   // §3.3.1 ④ — 리스너는 Phase 2(가입 → 개인 워크스페이스)부터

    @ArchTest static final ArchRule AR11b_event_listeners_are_synchronous = noMethods()
        .that().areAnnotatedWith(EventListener.class)
        .should().beAnnotatedWith(Async.class)
        .allowEmptyShould(true);

    @ArchTest static final ArchRule AR11c_after_commit_listeners_only_in_infrastructure = methods()
        .that().areAnnotatedWith(TransactionalEventListener.class)
        .should().beDeclaredInClassesThat().resideInAPackage("com.taskflow.*.infrastructure..")
        .allowEmptyShould(true);   // 커밋 뒤 작업(재설정 메일 등)은 Phase 2 부터

    // AR-12 JDBC 는 infrastructure 에만
    @ArchTest static final ArchRule AR12_jdbc_only_in_infrastructure = noClasses()
        .that().resideOutsideOfPackage("com.taskflow.*.infrastructure..")
        .should().dependOnClassesThat().resideInAnyPackage("org.springframework.jdbc..", "java.sql..", "javax.sql..");

    // AR-13 웹 진입점은 presentation 에만 — @Controller·@ControllerAdvice 메타 애너테이션 기준(§3.3.1 ⑤)
    @ArchTest static final ArchRule AR13_web_entry_points_in_presentation = classes()
        .that().areMetaAnnotatedWith(Controller.class).or().areMetaAnnotatedWith(ControllerAdvice.class)
        .should().resideInAPackage("com.taskflow.*.presentation..");

    // AR-14 시간·ID 는 주입된 Clock·IdGenerator 로만 (D-006, D-007)
    @ArchTest static final ArchRule AR14_time_and_ids_are_injected = noClasses()
        .that().resideInAPackage("com.taskflow..")
        .should().callMethodWhere(target(name("now"))
            .and(target(owner(resideInAPackage("java.time"))))
            .and(not(target(rawParameterTypes(Clock.class))))
            .as("java.time 의 now(…) 중 Clock 을 받지 않는 것"))
        .orShould().callMethod(System.class, "currentTimeMillis")
        .orShould().callMethod(ZoneId.class, "systemDefault")
        .orShould().callMethod(TimeZone.class, "getDefault")
        .orShould().callMethod(UUID.class, "randomUUID");

    // AR-15 상향 조회 SPI (overview §4.2 E8)
    //   15a: SPI 구현은 SPI 소유 모듈을 spi 패키지(·domain 값 타입) 밖으로 되부르지 않는다 — 실행 시 재귀 방지.
    //        AR-07 은 milestone -> task 같은 상위 -> 하위 의존을 허용하므로 이 되부름을 잡지 못한다.
    static final ArchCondition<JavaClass> NOT_CALL_BACK_INTO_SPI_OWNER =
        new ArchCondition<>("SPI 소유 모듈을 spi 패키지 밖으로 되부르지 않는다") {
            @Override public void check(JavaClass impl, ConditionEvents events) {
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

    @ArchTest static final ArchRule AR15a_spi_implementations_do_not_call_back = classes()
        .that().implement(resideInAPackage("com.taskflow.*.application.spi.."))
        .should(NOT_CALL_BACK_INTO_SPI_OWNER)
        .allowEmptyShould(true);   // §3.3.1 ④ — 조회 SPI 4종은 Phase 2~5 에서 생긴다(§8)

    //   15b: spi 패키지에는 인터페이스와 결과 record 만 (구현·상태를 두지 않는다)
    @ArchTest static final ArchRule AR15b_spi_packages_hold_only_interfaces_and_records = classes()
        .that().resideInAPackage("com.taskflow.*.application.spi..")
        .should().beInterfaces().orShould().beRecords()
        .allowEmptyShould(true);
}
```

정적 import(검증한 실제 위치): `ArchRuleDefinition.{classes, noClasses, methods, noMethods}`, `Architectures.layeredArchitecture`, `SlicesRuleDefinition.slices`, `library.modules.syntax.ModuleRuleDefinition.modules`, `library.modules.syntax.{AllowedModuleDependencies, ModuleDependencyScope}`, `JavaClass.Predicates.{resideInAPackage, ENUMS, RECORDS}`, `DescribedPredicate.not`, `JavaCall.Predicates.target`, `HasName.Predicates.name`, `HasOwner.Predicates.With.owner`, `HasParameterTypes.Predicates.rawParameterTypes`. 애너테이션은 Spring 것(`org.springframework.transaction.annotation.Transactional`, `org.springframework.context.event.EventListener`, `org.springframework.transaction.event.TransactionalEventListener`, `org.springframework.scheduling.annotation.Async`, `org.springframework.stereotype.Controller`, `org.springframework.web.bind.annotation.ControllerAdvice`).

**AR-16 스케줄 작업의 자리**(Phase 6 추가 — ADR-012 §8, D-079 — 코드가 정본 `ArchitectureRulesTest`): 16a `@Scheduled` 메서드는 `<모듈>.infrastructure.scheduling` 에만, 16b 그 패키지의 클래스는 같은 모듈 application·`shared`(domain·application)·JDK·Spring 스케줄링/컨텍스트·slf4j·`org.springframework.boot.autoconfigure.condition`(`@ConditionalOnBooleanProperty` 스위치 — D-074)에만 의존. 가드: 다른 패키지의 임시 `@Scheduled` → 16a 만 빨강, 스케줄 패키지의 JDBC·다른 모듈 직접 사용 → 16b 만 빨강(AR-07·AR-12 는 못 잡던 것).

AR-15 는 추가로 `JavaClass.getAllRawInterfaces()`·`getDirectDependenciesFromSelf()`, `core.domain.Dependency`, `ClassesThat.implement(DescribedPredicate)`, `ClassesShould.beInterfaces()/beRecords()` 를 쓴다(모두 1.5.1 에 있음을 확인).

AR-09 번호는 비워 두었다(초안의 "shared 는 아무 모듈에도 의존하지 않는다"가 AR-07 에 흡수됨 — `shared` 는 `fromModule` 항목이 없어 어떤 모듈에도 의존할 수 없다). 규칙 수: `@ArchTest` 19개(AR-01·02·03·04·05·05b·06·07·08·10a·10b·11a·11b·11c·12·13·14·15a·15b).

#### 3.3.1 초안과 다르게 이식한 6건 (P1-T06 백엔드 보고, 코드로 확인 — D-047 "실제 코드가 정본")

| # | 이 ADR 초안 | 이식본(`ArchitectureRulesTest`) | 이유·영향 |
|---|---|---|---|
| ① | 파일·클래스 `ArchitectureTest` | `ArchitectureRulesTest` | D-047. 테스트 전략 §9·overview §14 도 이 이름을 쓴다 |
| ② | AR-02 금지 패키지 8종 | + `org.flywaydb..`, `com.zaxxer..` | P1-T01 규칙에서 유지 — domain 이 마이그레이션 도구·커넥션 풀(Hikari)을 알 이유가 없다. 더 엄격해질 뿐 허용 범위는 줄지 않는다 |
| ③ | AR-03 Application 을 `layer` 로 정의 | `optionalLayer` | ArchUnit 1.x 는 빈 계층을 실패로 본다. application 클래스가 아직 없다(Phase 2 부터) — 생기면 그대로 검사 대상이다 |
| ④ | (빈 대상 처리 없음) | AR-04·AR-11a·AR-11b·AR-11c·AR-15a·AR-15b 에 **규칙별** `allowEmptyShould(true)` | ArchUnit 1.x 는 `should` 대상이 비면 실패한다(`failOnEmptyShould` 기본 true). 대상(application 클래스·리스너·SPI)이 아직 없다. 전역 설정(`archunit.properties`) 대신 규칙별로 둬서 **나머지 규칙의 빈 대상 실수(패키지 오타 등)는 계속 실패로 잡힌다** |
| ⑤ | AR-13: `@RestController`·`@RestControllerAdvice` 직접 표기 | `@Controller`·`@ControllerAdvice` **메타 애너테이션** 기준 | 범위가 넓어졌다 — 일반 `@Controller`·`@ControllerAdvice`(예: `shared.presentation.web.UuidBindingAdvice`)와 두 애너테이션을 메타로 가진 사용자 정의 스테레오타입도 presentation 에만 둔다. `@RestController`·`@RestControllerAdvice` 는 그대로 포함된다 |
| ⑥ | 보안 필터 체인 `identity.presentation.security`(§3.1 표) | `identity.infrastructure.security` | D-047(검토 B-26) — 프레임워크 설정은 infrastructure, 실제 코드가 정본. 이 배치를 막는 규칙은 없다(AR-13 은 컨트롤러만 본다). 진입점이 `HandlerExceptionResolver` 로 위임해 infrastructure → presentation 의존이 생기지 않는다(AR-03 통과) |

- **해제 조건 [Proposed]**: ③·④ 는 "아직 대상이 없다"는 임시 사정이다. 대상이 생기는 단계(application 클래스·리스너 — Phase 2, 조회 SPI — Phase 2~5)에서 `optionalLayer`·`allowEmptyShould(true)` 를 지워, 패키지 이름 실수로 규칙이 아무것도 검사하지 않게 되는 일을 빌드가 잡게 한다. 그 전까지는 테스트 전략 §9 의 "실행된 규칙 수 = 19" 확인이 안전망이다.

### 3.4 규칙 자체의 검증 [실측]

2026-10-25 스크래치 하네스(ArchUnit 1.5.1, Spring 7.0.10 애너테이션, JDK 17 컴파일)로 위 규칙을 그대로 실행했다(백엔드 골격 작성 전이라 실제 코드가 아닌 픽스처 대상).

| 대상 | 결과 |
|---|---|
| 규칙을 지키는 픽스처 23개 클래스(가입 이벤트·MANDATORY 리스너·포트·JDBC 어댑터·컨트롤러·조회 SPI 와 그 구현 등) | 19개 규칙(AR-15a·b 포함) 모두 PASS |
| `identity.application → workspace.application` | AR-07 `Module Dependency [identity -> workspace]`, AR-08 `Cycle detected: identity -> workspace -> identity` |
| `task.infrastructure → identity.infrastructure` | **AR-03 은 통과**(같은 계층), AR-06 이 잡음 |
| `task.presentation → project.application.port` | AR-05, AR-06 |
| `notification.application → task.domain.TaskPolicy`(enum·record 아님) | AR-06 |
| `task.presentation → task.domain.TaskPolicy` | AR-05b |
| `task.application → identity.infrastructure`, `org.springframework.http.HttpStatus` | AR-03, AR-04, AR-06 |
| domain 의 `java.sql.Connection`, `Instant.now()`, `LocalDate.now(ZoneId)`, `UUID.randomUUID()` | AR-02, AR-12, AR-14 |
| 컨트롤러 메서드의 `@Transactional` | AR-10b |
| `@EventListener @Async @Transactional`(REQUIRED) | AR-11a(MANDATORY 아님), AR-11b |
| application 의 `@TransactionalEventListener` | AR-11c |
| `com.taskflow.task.misc.BadPackage` | AR-01 |
| `milestone.application` 의 `TaskMilestoneLookup` 구현이 `task.application.TaskQueryService` 를 주입받아 호출 | **AR-07 은 통과**(milestone → task 허용), AR-15a 가 잡음 |
| `task.application.spi` 의 일반 클래스 | AR-15b |

구현 후에는 실제 코드베이스에서 규칙마다 위반 클래스를 일부러 넣어 빨간불을 확인하고 원복한다(D-030). 위반 픽스처를 테스트 소스에 상주시키려면 `@RestController` 같은 스테레오타입을 붙이지 말 것 — `@SpringBootTest` 컴포넌트 스캔에 잡혀 엔드포인트가 생긴다.

[구현] P1-T06 에서 위 19개 규칙이 운영 코드 대상으로 이식됐다(§3.3 — `ArchitectureRulesTest`). 규칙별 깨뜨려 보기는 P1-T06 완료 조건이고(테스트 전략 §9) 결과는 작업 보고·`current-status.md` 에 남는다 — 이 ADR 작업(P0-T08-ADR)에서는 빌드를 실행하지 않았다.

### 3.5 P1-T06 에서 정한 백엔드 규약 — 오류 처리의 계층 배치 (D-049)

| 규약 | 내용 | 위치 |
|---|---|---|
| 필수 요청 필드 | primitive(`int`) 대신 **wrapper + `@NotNull`**(`Integer`). Jackson 3 은 `FAIL_ON_NULL_FOR_PRIMITIVES`(기본 켜짐) 때문에 primitive 의 null·누락을 타입 불일치와 같은 예외로 알려 `REQUIRED` 가 아니라 `INVALID_FORMAT` 이 된다 | 각 모듈 `presentation.rest` 의 요청 DTO |
| 오류 코드 → HTTP 상태 | `ErrorCode` enum 이 코드마다 HTTP 상태·고정 제목을 가진다(순수 Java 값 — AR-02 통과). 계약과의 일치(이름 집합 + 코드별 상태)는 `ContractDriftTest`(D-028 ④)가 검사한다. overview 초안의 "presentation 의 `ErrorCode → HttpStatus` 완전 switch"[Proposed]는 이 구현으로 대체됐다 | `shared.domain` |
| 필드 오류 코드 | Bean Validation 제약 이름을 그대로 내보내지 않고 계약 `FieldErrorCode` 8종으로 매핑한다(표는 overview §11) | `shared.presentation.rest.FieldErrorCodes` |
| UUID 형식 | 8-4-4-4-12 16진수만(JDK `UUID.fromString` 의 짧은 형식·Jackson 의 Base64 거부). 경로 형식 오류 → 404, 쿼리·본문 → 400 `VALIDATION_FAILED`(fieldErrors `INVALID_FORMAT`) | `shared.presentation.web`(`UuidBindingAdvice`·`UuidFormatConfiguration`) |
| DB 오류 번역 | MariaDB 1020 → `OptimisticLockingFailureException` → 409 `VERSION_CONFLICT`(`currentVersion` = null). 다른 SQL 오류는 Spring 기본 번역 | `shared.infrastructure.persistence`(JDBC 는 infrastructure 에만 — AR-12) → `shared.presentation.rest` |
| 보안 단계 오류 | 401·403(CSRF 포함)을 `HandlerExceptionResolver` 로 전역 예외 처리기에 넘겨 같은 problem 으로 | `identity.infrastructure.security.ProblemSecurityHandler` |

## 4. 대안

| 대안 | 기각 이유 |
|---|---|
| 원본 §5 의 `domain/repository`(도메인에 저장소 인터페이스) | D-029 가 포트를 application 에 둔다. 도메인은 저장 존재를 몰라도 되고, 포트가 한 곳(application.port)에 모여 "모듈 비공개" 규칙(AR-05·AR-06)을 패키지 하나로 걸 수 있다 |
| 유스케이스마다 인터페이스 + 구현(입력 포트) | 구현이 하나뿐인 인터페이스는 D-029 가 금지. 테스트는 클래스를 직접 쓰거나 Mockito 로 충분 |
| `layeredArchitecture()` 하나로 끝내기 | 같은 계층끼리의 모듈 간 접근을 못 잡는다(§3.4 실측) |
| 슬라이스 순환 검사만 | 비순환이지만 의도하지 않은 새 의존(예: workflow → identity)을 못 잡는다. 허용 목록(AR-07)이 리뷰를 강제한다 |
| Spring Modulith `ApplicationModules.verify()`·jMolecules | 기술 스택 밖(사용자 승인 필요). ArchUnit 1.5.1 의 `ModuleRuleDefinition` 으로 같은 검증이 된다 |
| Gradle 서브프로젝트로 컴파일 시 강제 | ADR-001 §4 |

## 5. 장점과 단점

| 장점 | 단점 |
|---|---|
| 경계 위반이 리뷰가 아니라 **빌드 실패**로 드러난다 | 규칙이 문자열 패턴이라 패키지 이름을 바꾸면 규칙도 함께 바꿔야 한다 |
| 포트 비공개·presentation 의 포트 금지로 권한 검사 우회 경로가 구조적으로 없다 | 다른 모듈에 줄 값은 enum·record 로 설계해야 한다(엔티티 직접 노출 불가) |
| 리스너 MANDATORY 규칙으로 이벤트의 원자성이 설정 실수로 깨지지 않는다 | 규칙이 막지 못하는 것도 있다: 테이블 쓰기 소유권(SQL 문자열), 리스너 안의 외부 호출 — 리뷰와 통합 테스트 몫 |
| Clock·ID 규칙으로 시간대·비결정 테스트 버그가 원천 차단된다 | 테스트 코드는 대상이 아니다(`DoNotIncludeTests`) — 테스트에서의 `Instant.now()` 는 자유 |

## 6. 보안 및 운영 영향

- **보안**: AR-05·AR-06(포트 비공개)과 overview §10 의 접근 서비스 일원화가 합쳐져 "권한 검사 없이 저장소에 닿는 경로"를 구조적으로 없앤다. AR-04·AR-02 는 웹 DTO·HTTP 개념이 도메인 판단에 섞이는 것을 막는다.
- **데이터 일관성**: AR-10(트랜잭션 위치)·AR-11(리스너 합류)이 "부분 커밋" 버그 부류를 막는다.
- **운영**: 테스트 시간 증가는 수 초 수준(클래스 임포트 1회 캐시). 규칙 위반 메시지에 클래스·메서드·줄 번호가 나와 수정이 빠르다.

## 7. 변경 시 마이그레이션 영향

| 변경 | 영향 |
|---|---|
| 허용 목록에 화살표 추가 | ADR-001 §3.3 표 + overview §3.1·§3.2 + `ArchitectureRulesTest` 의 AR-07 동시 수정, Queen 승인. 순환이 생기면 AR-08 이 실패하므로 이벤트로 설계를 바꾼다 |
| 규칙 본문 변경 | `ArchitectureRulesTest`(정본)와 이 ADR §3.3 코드 블록·§3.3.1 표를 같은 변경에서 고친다 — 다르게 옮긴 것은 §3.3.1 에 이유와 함께 남긴다 |
| 새 규칙 추가 시 기존 위반이 많다 | 한 번에 고치거나 ArchUnit `FreezingArchRule` 로 기존 위반을 동결하고 새 위반만 막는다(동결 파일은 커밋하고 줄여 나간다) |
| 모듈 이름 변경·추가 | AR-01 정규식의 `MODULES`, AR-07 목록 |
| 포트를 다른 모듈에 공개해야 하는 상황 | 포트를 공개하지 말고 그 모듈의 application 서비스에 필요한 메서드를 추가한다 |
| 계약에 새 상향 필드(하위 응답에 상위 데이터)가 생김 | 계약 담당과 프런트 조합으로 풀 수 있는지 먼저 본다. 안 되면 하위 모듈 `application.spi` 에 조회 SPI 를 추가하고 overview §3.3 표에 등록 — AR-15 가 구현의 되부름을 막는다 |

## 8. 구현 시 확인할 항목

- [x] `ArchitectureRulesTest` 에 AR-01~AR-08, AR-10~AR-15(`@ArchTest` 19개)가 있다 — P1-T06 이식본, 소스로 확인(§3.3).
- [ ] 그 19개가 `./gradlew test` 에서 실행·통과한다 — Phase 1 게이트(P1-T05)의 Gradle 테스트 보고서로 실행 수 확인("실행 0개인데 성공" 방지, 테스트 전략 §9).
- [ ] 조회 SPI 5종(`PersonalWorkspaceLookup`·`ProjectTaskStatistics`·`StatusUsageLookup`·`TaskMilestoneLookup`·`CustomFieldUserLookup`)이 각각 구현 빈 정확히 하나를 가진다(둘 이상이면 기동 실패 — 의도된 단일 제공자). 구현은 ID 묶음 단위로 조회하고 쓰기를 하지 않는다. `customfield.application.spi.CustomFieldUserLookup`(USER 값의 표시 이름 — customfield → identity 는 AR-07 허용 목록 밖)은 D-062 로 추가됐고 구현은 `task.application.CustomFieldUserLookupProvider`(`TaskRepository.displayNames` 한 문장)다 — 상향 조회가 아니라 허용 목록 밖 모듈의 데이터라는 점만 다르고 AR-15 규칙은 같다(overview §3.3). 현재 구현이 있는 것은 `TaskMilestoneLookup`(Phase 5) 을 뺀 4종.
- [x] AR-07 의 `ALLOWED` 가 ADR-001 §3.3 표와 글자 그대로 같다 — P0-T08-ADR 스크립트로 간선 42개·`MODULES` 정규식 일치 확인. 위키 카드 W3 에서 `wiki`(`MODULES` 와 간선 4개)를 더해 간선 46개로 다시 대조했다.
- [ ] 규칙마다 위반을 일부러 넣어 실패를 확인하고 원복했다 — P1-T06 완료 조건, 결과를 `current-status.md` 에 기록(D-030).
- [ ] 대상이 생긴 규칙에서 `optionalLayer`·`allowEmptyShould(true)` 를 지웠다(§3.3.1 해제 조건 — Phase 2~5).
- [ ] 메인 클래스에 `@SpringBootApplication` 이 있고 AR-01 이 그것만 예외로 둔다.
- [ ] 영속성 포트가 모두 `<m>.application.port` 에 있고, 구현은 `<m>.infrastructure.persistence` 에 있다.
- [ ] 컨트롤러가 application 서비스에 `actorId` 를 명시적으로 넘긴다. application 에 `SecurityContextHolder` 참조가 없다(AR-04 가 web 은 막지만 `org.springframework.security.core.context` 는 안 막는다 → 리뷰 또는 규칙 추가 검토).
- [ ] 다른 모듈로 내보내는 domain 타입이 enum·record 뿐이다(AR-06 통과).
- [x] `Clock` 빈이 UTC 다 — [구현] `SharedKernelConfiguration` 의 `new MicrosecondClock(Clock.systemUTC())`(마이크로초로 끊어 `DATETIME(6)` 왕복 값이 같게, JDK 21 `Clock.tick(…, 1µs).millis()` 0 나눗셈 버그 회피 — D-038 D-007a). `IdGenerator` 도 이 시계를 쓴다(`UuidV7Generator`).
- [ ] 테스트가 `Clock` 빈을 고정(흐르는) 시계로 바꿔 끼운다(D-045 P-05/P-06 — 통합 테스트는 고정 기준 시각에서 흐르게).
