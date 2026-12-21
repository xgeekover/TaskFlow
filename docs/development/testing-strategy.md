# TaskFlow 테스트 전략 (Testing Strategy)

> 작업 **P0-T06** (최초) · **P0-T08-QA** (P0-T07 일관성 검토·D-045 ~ D-049 반영) · 작성 qa-engineer · 상태 **Phase 0 검토 반영본** · 최종 갱신 2026-10-25
>
> - 교차 결정의 정본은 `docs/development/decision-log.md` 다. 이 문서가 그것과 어긋나면 결정 로그가 우선하고, 어긋남은 Queen 에 보고한다.
> - **오류 코드·경로·오퍼레이션·보안 선언의 정본은 `contracts/openapi.yaml`** 이다 (0.1.0-draft — 오퍼레이션 **88개** 전부 `planned`, `ErrorCode` **54종**, `FieldErrorCode` 8종, P0-T08 시점에 스크립트로 다시 확인함). 이 문서의 기대 오류 코드는 그 enum 이름·HTTP 상태와 **정확히 같다** (상태는 계약 `ErrorCode` 설명 표). 계약이 바뀌면 부록 A 와 해당 행을 함께 고친다.
> - **이 문서가 정한 테스트는 아직 실행된 것이 아니다.** Phase 1 골격이 만든 테스트 (§3·§4 에 "있음" 으로 표시) 외의 테스트 클래스·파일·명령은 *예정*이다. 명령은 그 Phase 에서 실제로 정의·실행된 뒤에야 "검증됨" 이 된다. E2E 는 Phase 1 스모크부터 단계별로 들어간다 (§5.3, D-047).
> - 원본 요구사항 §11·§12·§13 을 테스트 ID 와 단계로 옮겼다. 요구 세부는 `docs/requirements/requirements-v1.md` 의 FR·NFR·가정 (A-xx) 을, 수용 기준은 `docs/requirements/acceptance-criteria.md` 의 AC ID 를 따른다 (§16.3). 이전 판에서 계약과 요구사항이 어긋났던 곳은 D-039·D-044·D-045·D-047·D-048·D-049 로 모두 정리됐고 그 결과를 §16.2 에 남겼다.
> - "확인함" 은 2026-10-25 에 직접 확인한 사실 (레지스트리의 버전·라이선스, 그 시점의 파일 내용) 이다.

## 0. 표기

| 표기 | 뜻 |
|---|---|
| `TS-nn` | 원본 §12 필수 테스트 시나리오 15종 → §5.1 |
| `E2E-nn` | 원본 §12 E2E 필수 흐름 13종 → §5.3 (`E2E-00` 은 필수 외 스모크) |
| `M-` `W-` `N-` `C-` `S-` `R-` `U-` `V-` | 보안 부정 테스트 매트릭스의 행 → §6 |
| `E-n` · `DI-n` · `K-n` · `I-n` | 환경 요구 (§3.1) · 데이터 격리 규칙 (§3.3) · 키보드 흐름 (§11) · i18n 검사 (§10) |
| `AR-nn` | ArchUnit 규칙 — ADR-002 §3.3 의 번호를 그대로 쓴다 (§9) |
| `FR-nnn` · `NFR-nnn` · `A-nn` · `AC-nnn` | 요구사항의 기능 요구·비기능 요구·가정·수용 기준 (`acceptance-criteria.md`) |
| `D-048 A-nn` | 결정 로그 D-048 이 받아들인 데이터·계약 검토 (P0-T07-A) 항목. 요구사항 가정 `A-nn` 과 섞이지 않게 **항상 `D-048` 을 붙여** 쓴다 |
| `createTask` 같은 이름 | 계약의 `operationId` |
| `(D-nnn)` 이 붙은 기대값 | 계약 문구 외에 그 결정으로 확정된 값. 테스트 코드에 그 결정 ID 를 주석으로 남겨, 결정이 바뀌면 grep 으로 찾아 고친다 |
| `❓Q-nn` | 아직 확정되지 않은 질문. 확정 전에는 그 기대값을 테스트에 **추측으로 고정하지 않는다** → §16.1 |
| `P-nn` | 이 문서가 제안한 것 — P-01 ~ P-21 은 모두 수락됨 (D-045·D-047) → §15.1 |
| `G-nn` | 실제 설정과 이 전략의 차이 → §15.2 |
| `[미검증·Pn]` | 명령·설정을 Phase n 에서 정의·검증 예정 |

## 1. 원칙

1. **실행하지 않은 테스트를 통과로 쓰지 않는다.** 실행할 수 없으면 환경상 이유와 미검증 범위를 적는다 (D-030, 원본 §12).
2. **테스트가 결함을 잡는지 부숴서 확인한다.** 새 보안·무결성 테스트는 가드를 일부러 부숴 실패를 본 뒤 원복하고 기록한다 (§14.2).
3. **권한·제약·SQL·트랜잭션은 실제 MariaDB 로 증명한다.** Testcontainers MariaDB 12.3. H2·임베디드 DB 금지 (D-030, CLAUDE.md §6).
4. **재시도로 덮지 않는다.** 간헐 실패는 결정적 재현과 원인 수정이 먼저다 (§14.3).
5. **결정성**: 시간은 `Clock`, 시간대는 고정, 데이터는 테스트마다 고유, 정렬은 동률 깨기 키까지 (§3.2·§3.3).
6. **부정 테스트에는 대조군**: "거부됐다" 는 같은 요청이 권한 있는 행위자에게 성공할 때만 의미가 있다. 상태 코드와 계약의 오류 `code` 를 함께 단언한다 (§6.1).
7. **테스트도 계약을 따른다**: 기대 오류 코드는 계약 `ErrorCode`·`FieldErrorCode` 이름 그대로, 목 응답·픽스처는 생성된 API 타입과 계약 스키마로 만든다 — 계약이 바뀌면 테스트가 컴파일·실행에서 깨져야 한다 (D-028).
8. **E2E 는 적게, 깊게**: 사용자 흐름과 계층 사이 연결 (쿠키·CSRF·프록시·라우팅·드래그·다운로드) 만 E2E 로. 규칙의 경계값은 단위, 권한 전수는 통합.

## 2. 테스트 피라미드

### 2.1 계층·도구·버전 (버전 정본 D-002)

| 계층 | 검증 대상 | 도구 (버전) | 실행 환경 | 위치 (§4) |
|---|---|---|---|---|
| 백엔드 단위 | domain 규칙, application 유스케이스 (경계 포트는 가짜) | JUnit Jupiter 6.0.3 · AssertJ 3.27.7 · Mockito 5.23.0 (Boot 4.1.2 BOM 관리) | JVM 만 (Docker 불필요) | `com.taskflow.<module>.{domain,application}` |
| 백엔드 통합 | HTTP → application → SQL → MariaDB 전 구간: 권한, 제약, 트랜잭션, 직렬화, problem+json, 계약 응답 | Spring Boot Test 4.1.2 + MockMvc · Testcontainers 2.0.5 (`testcontainers-mariadb`) · 이미지 `mariadb:12.3` · Flyway 12.4.0 | Docker | `com.taskflow.<module>` |
| 보안 부정 | §6 매트릭스: 401/403/404, CSRF, 세션, 레이트 리밋, 업로드 공격, 정보 노출 | 통합과 동일 | Docker | `com.taskflow.security` |
| 마이그레이션 | 빈 DB 전체 적용, 스키마 규칙, DB 제약 부정 | Flyway 12.4.0 + `flyway-mysql`, Testcontainers | Docker | `com.taskflow.migration` |
| 아키텍처 | 계층·모듈 의존, 결정성 규칙 (ADR-002 AR-01 ~ AR-15) | ArchUnit 1.5.1 — JUnit 6 환경에서 실제 실행 확인됨 (D-045 P-17) | JVM 만 | `com.taskflow.architecture.ArchitectureRulesTest` |
| 계약 | D-028 게이트 ①~④ + 추가 검사 | JUnit + 계약 YAML 파서 (①②④·P-18·Problem 형식 — Phase 1 구현됨, P1-T06) + 응답 스키마 검증기 networknt `json-schema-validator` 3.0.8 (③ 전체, Phase 2 — D-045 P-16·D-047) | JVM / Docker | `com.taskflow.contract` |
| 프런트 단위·컴포넌트 | 순수 로직·훅·컴포넌트 동작, 폼 검증, 상태별 화면, 오류 코드 → 메시지, i18n 정합 | Vitest 5.0.5 · jsdom 30.1.3 · React Testing Library 16.3.3 · @testing-library/dom 10.4.2 · jest-dom 7.0.1 · user-event 14.6.8 | Node | `apps/web/tests/**` |
| 프런트 정적 | 타입 (생성된 계약 타입 포함)·린트·접근성 린트 | TypeScript 6.0.3 (`tsc -b`) · openapi-typescript 7.13.0 · ESLint 9.39.5 + typescript-eslint 8.72.0 + eslint-plugin-jsx-a11y 6.10.2 | Node | — |
| E2E | 사용자 흐름 (실제 백엔드 + MariaDB) | @playwright/test 1.64.1 — Chromium 전 흐름, Phase 8 에 Firefox·WebKit 스모크 (NFR-142) | 로컬 스택 (§3.4) | `apps/web/e2e/*.spec.ts` |
| 접근성 자동 점검 | WCAG 위반 자동 탐지 | @axe-core/playwright 4.14.0 (MPL-2.0, 테스트 전용) — 채택 (D-045 P-11, D-002 추가 — D-047). 설치는 frontend, Phase 5 에 E2E 에 연결 (§11) | E2E 안 | `apps/web/e2e/**` |
| 성능 점검 | NFR-121 ~ NFR-124 (§12) | JUnit + JDK `HttpClient`, `@Tag("performance")` | Docker, 별도 실행 | `com.taskflow.performance` |

### 2.2 무엇을 어느 계층에서 검증하나

| 검증 대상 | 주 계층 | 보조 | 이유 |
|---|---|---|---|
| 도메인 규칙: Task 트리 깊이 5·순환·하위 트리 높이·자식 200·자손 1,999 (D-128 — D-017 의 깊이 1 을 대신함, `TaskHierarchyTest`), `start ≤ due`, 완료/취소 판정, 지연·임박 판정, 순환 탐지, 필드 값 검증, 보관 연쇄 규칙, 레이트 리밋 창 | 단위 | 통합 (대표 값 1~2개) | 빠르고 경계값을 촘촘히 볼 수 있다 |
| 진행률 (`TaskCounts.progress` = `done ÷ (total − cancelled)`, 0~1 비율, 분모 0 이면 null) | 통합 (시드 오라클과 서버 값 비교) | 프런트 단위 (표시만: 정수 % 반올림, null → "—") | 계약이 서버 계산값 `TaskCounts.progress` 를 준다 — 계산 규칙은 서버가 지키고 화면은 표시만 한다 (README §6, A-08) |
| 권한 (404/403), 목록·집계의 접근 범위 | 통합 (MariaDB) | E2E-12 (대표 경로) | 접근 필터가 SQL 안에 있다 (D-013) — SQL 을 실행하지 않고는 증명되지 않는다 |
| DB 제약 (복합 FK·UNIQUE·CHECK) | 마이그레이션 | 통합 (앱 검증의 오류 코드) | 앱 검증 (친절한 오류) 과 DB 최후 방어선을 **각각** 증명 (D-019, NFR-021) |
| 낙관적 잠금·동시성 (`FOR UPDATE`)·중복 생성 경쟁·불변식 경쟁 | 통합 (커밋·다중 스레드) | RTL (409 화면) | 잠금과 트랜잭션은 실제 DB 에서만 드러난다 (NFR-041 ~ NFR-044) |
| 여러 행을 바꾸는 동작의 원자성 | 통합 + 실패 주입 (E-17) | — | NFR-024 |
| 직렬화 (날짜·UUID·nullable)·problem+json 형태·오퍼레이션별 허용 오류 코드 | 통합 + 계약 게이트 ③ + P-20 (둘 다 Phase 2 부터 — D-047) | — | |
| 계약 준수 | 계약 테스트 (D-028) | tsc 소진 검사 | |
| 모듈·계층 의존 | ArchUnit (D-029) | — | 위반하면 빌드 실패 |
| 화면 동작: 폼 검증, 로딩·빈 상태·오류·권한 없음·저장 성공·충돌 상태, 오류 코드 → 메시지, 포커스·키보드 | RTL | E2E | 백엔드 없이 빠르게 |
| i18n 키·오류 메시지 소진 | 프런트 단위 + tsc | E2E (en) | |
| 사용자 흐름과 계층 사이 연결 (쿠키·CSRF·프록시·라우팅·드래그·다운로드) | E2E | — | 단위·통합은 연결 결함을 보지 못한다 |
| 성능·N+1 | 성능 점검 + 통합 (SQL 수) | — | §12 |

### 2.3 배치 규칙 (하지 않을 것)

- 단위 테스트에서 저장소를 목으로 바꿔 놓고 "권한이 검증됐다" 고 하지 않는다.
- 권한 매트릭스를 E2E 로 전수 검사하지 않는다 (느리고 원인 파악이 어렵다). E2E-12 는 화면 동작 (404 화면, 편집 컨트롤 숨김) 과 대표 경로만.
- E2E 에서 서버 시계를 조작하지 않는다 — 시간 경계는 단위·통합 (`Clock`) 이 맡는다.
- 프런트 테스트용 목 데이터를 실제 서비스 데이터처럼 화면에 쓰지 않는다 (원본 §10). 목은 `apps/web/tests/**` 에만 둔다.
- 운영 코드 (`src/main`) 에 계약에 없는 테스트 전용 엔드포인트를 만들지 않는다 (게이트 ① 과 충돌). 공통 오류 형식 검증용으로 P1-T01 이 둔 **테스트 소스 전용** 컨트롤러 (`support.web.TestSupportController`, `test-support` 프로필에서만 등록) 는 운영 매핑에 없고 계약 드리프트 테스트 컨텍스트에서도 켜지지 않으므로 허용한다 — 업무 오퍼레이션의 검증에는 쓰지 않는다. 업무 오퍼레이션의 500 같은 실패 경로는 E-17 의 DB 트리거로 만든다.

## 3. 테스트 환경

### 3.1 백엔드 통합 — Testcontainers MariaDB 싱글턴 (D-030)

구현은 P1-T01 (backend-engineer) 소유다. 이름은 **실제 코드가 정본**이다 — P1-T01 이 만든 것 (확인함): 통합 베이스 `com.taskflow.support.IntegrationTest` (추상, `@SpringBootTest` + `@AutoConfigureMockMvc`), 싱글턴 컨테이너 `support.MariaDbTestContainer`, CSRF 헬퍼 `support.web.SpaCsrf` (쿠키 + 헤더). 아직 없는 지원 클래스 (`TestApi`·`Fixtures`·`ProblemAssertions`·`HttpIntegrationTestBase` 등) 는 권장 이름이며, 만들 때 이름이 달라지면 이 문서를 실제에 맞춘다. `apps/api/build.gradle` 의 `test` 태스크는 `useJUnitPlatform()` + 계약·MariaDB 설정 경로 시스템 속성 + `user.timezone=Asia/Seoul` (G-04 중 시간대 — 적용됨, `support.TestJvmDefaultTimeZoneTest` 가 지킨다) 을 갖는다. 성능 태그 분리·`perfTest` (G-04 나머지) 는 **적용됨** (P5-T07 — 공통 JVM 설정은 `tasks.withType(Test).configureEach`, `test` 는 `excludeTags 'performance'`, `perfTest` 는 `includeTags 'performance'`, §12).

| # | 요구 | 이유 |
|---|---|---|
| E-1 | 모든 통합 테스트는 추상 베이스 `com.taskflow.support.IntegrationTest` 를 상속한다. 컨테이너 (`MariaDbTestContainer`) 는 `static final` 로 **JVM 당 한 번** 기동하고 종료는 Testcontainers (Ryuk) 에 맡긴다. 상속되는 필드에 `@Testcontainers`/`@Container` 를 붙이지 않는다 | 클래스마다 컨테이너가 재기동되면 캐시된 Spring 컨텍스트가 죽은 컨테이너를 가리킨다 (Forge 함정 4) |
| E-2 | 이미지 `mariadb:12.3`, 서버 문자셋 `utf8mb4` / 콜레이션 `utf8mb4_uca1400_ai_ci` — **compose 와 같은 값** (D-002, D-035). Phase 1 에서 compose 이미지와 digest 를 비교해 기록 | 테스트 DB 가 개발 DB 와 다르면 테스트가 다른 것을 증명한다 |
| E-3 | 앱 커넥션의 세션 시간대 `+00:00` 은 **앱 설정**으로 건다 (컨테이너 기본값에 기대지 않음, D-007) | |
| E-4 | `MariaDbEnvironmentIntegrationTest`: `VERSION()` 이 `12.3` 으로 시작, `@@character_set_server`, `@@collation_server`, 앱 커넥션의 `@@session.time_zone`, Flyway 이력 전부 성공을 단언 | 환경 드리프트를 테스트가 먼저 잡는다 |
| E-5 | 4바이트 문자 왕복: 제목 `회의 준비 😀`·`👍한글` 저장·조회 동일 (NFR-025) | 3바이트 `utf8` 오설정 탐지 |
| E-6 | 컨테이너 재사용 (`withReuse(true)`) 을 쓰지 않는다 | 실행 사이에 데이터·마이그레이션 상태가 남는 숨은 결합 |
| E-7 | **컨텍스트 하나 원칙**: 통합 테스트는 같은 설정을 공유한다. 경계 가짜 (메일을 받아 두는 가짜 `EmailSender`, JVM 임시 디렉터리를 쓰는 실제 로컬 `FileStorage` 어댑터, §3.2 의 `Clock`, E-19 의 SQL 카운터) 는 공용 `@TestConfiguration` 에 둔다. 클래스별 `@MockitoBean`·`@TestPropertySource`·`@DirtiesContext` 금지 — 불가피하면 (예: S-01 의 `Secure` 쿠키 설정, 운영 프로필 기동 실패 검사) 클래스 주석과 작업 보고에 이유를 남긴다 | 컨텍스트가 갈라질 때마다 기동 시간·메모리가 늘어난다 |
| E-8 | 업무 오퍼레이션 테스트는 MockMvc 를 직접 쓰지 않고 공용 래퍼 `com.taskflow.support.TestApi` (Phase 2 첫 작업) 를 쓴다: 행위자별 쿠키 보관 (세션·`XSRF-TOKEN`), `GET /api/v1/auth/csrf` 로 받은 실제 토큰을 `X-XSRF-TOKEN` 헤더로 전송 (`SpaCsrf` 재사용), 본문은 `getContentAsString(StandardCharsets.UTF_8)`, 응답마다 계약 검증 (§7 게이트 ③·P-20 — Phase 2 부터), 관측한 오류 `code` 기록 (P-21) | 한글 이중 인코딩 (D-030, Forge 함정 10), 계약 드리프트 |
| E-9 | 통합 테스트에서 인증·CSRF 를 우회하는 지원 기능 (`@WithMockUser`, spring-security-test 의 `csrf()`) 을 쓰지 않는다. 실제 로그인 세션과 실제 토큰 (`SpaCsrf`) 으로 — `csrf()` 는 캐시된 컨텍스트의 CSRF 저장소를 바꿔 다른 테스트를 오염시킨다 (CLAUDE.md §4) | 우회하면 세션·CSRF 결함을 못 잡는다 |
| E-10 | 실제 HTTP (`webEnvironment = RANDOM_PORT`) 가 필요한 검증은 `HttpIntegrationTestBase` 로 모은다: **multipart 크기 상한** (서블릿 컨테이너가 강제한다 — MockMvc 는 적용하지 않는다), 컨테이너 동작에 의존하는 쿠키·리다이렉트, 성능 점검 | MockMvc 로는 "상한이 동작한다" 를 증명할 수 없다 |
| E-11 | Docker 29 ↔ Testcontainers 2.0.5 연결이 실패하면 **환경 결함**으로 기록하고, 해결은 Gradle `Test` 태스크의 환경 변수 (`DOCKER_API_VERSION`) 로 한다 — 셸 `export` 는 Gradle 데몬이 상속하지 않는다 | D-002 "실측으로 재확인", Forge 함정 3 |
| E-12 | 테스트마다 사용자를 새로 만들면 BCrypt 강도 12 해시가 실행 시간을 지배한다 → P-07 | |
| E-13 | Phase 1 은 순차 실행. 병렬 (`maxParallelForks`) 은 실행 시간이 문제가 될 때 — 싱글턴은 JVM (포크) 단위라 포크마다 컨테이너 하나. §3.3 원칙을 지키면 병렬이 가능하다. **D-137 메모**: 원격 Docker 호스트에서는 JDBC 왕복 시간이 실행 시간을 지배해 포크가 가장 큰 지렛대지만 아직 켜지 않는다 — 포크마다 싱글턴 하나(E-20 상한 1 GiB)가 함께 쓰는 호스트의 메모리 예산 안에 들어야 하고, P-21 오류 코드 보고(`support.contract.ObservedErrorCodes`)는 JVM 마다 한 파일을 쓰므로 포크들의 보고를 합치는 단계가 먼저 있어야 한다 | |
| E-14 | `@Scheduled` 작업 (D-032) 은 테스트에서 자동 실행하지 않고, 테스트가 작업 메서드를 직접 호출한다 | 실행 시점이 비결정적이다 |
| E-15 | 시간 컬럼 값은 앱이 `Clock` 으로 넣는다. DB 의 현재 시각 기본값에 기대면 테스트 시계 (§3.2) 와 어긋난다 → P-08 | |
| E-16 | Spring Session JDBC 의 기본 테이블 이름은 대문자 `SPRING_SESSION` 이고 D-008 은 소문자 snake_case 다. 리눅스 MariaDB 는 테이블 이름 대소문자를 구분하므로, "로그인 → 다음 요청에서 세션 조회" 통합 테스트로 Flyway DDL 과 세션 설정의 이름 일치를 증명한다 (D-012) | |
| E-17 | **실패 주입은 테스트 전용 DB 트리거로**: 여러 행을 바꾸는 동작 (가입 시 개인 워크스페이스 생성, 구성원 제거 연쇄, 상태 보관 대체, 보관 연쇄, 원 변경 + 활동 이력 + 알림) 의 "중간 실패 시 전부 원복" (NFR-024, NFR-162) 은, 테스트가 **그 테스트의 고유 ID 에만 반응하는** 트리거 (`SIGNAL SQLSTATE '45000'`) 를 만들어 마지막 단계를 실패시킨 뒤 응답이 500 `INTERNAL_ERROR` 이고 앞 단계가 되돌려졌는지 본다. 트리거 메시지에 카나리 문자열을 넣어 응답에 SQL·메시지가 새지 않는지 (V-09) 도 같이 본다. 운영 코드에 테스트용 훅을 넣지 않는다. 트리거 생성 권한은 Phase 1 에서 실측하고, 테스트 끝에 트리거를 지운다 | 실패 경로를 운영 코드 변경 없이 결정적으로 만든다. 고유 ID 조건이라 다른 테스트에 영향이 없다 |
| E-18 | DB 가 내려갔을 때 readiness `DOWN` (NFR-181) 은, 싱글턴 컨테이너를 멈추면 다른 테스트가 깨지므로 **전용 컨테이너를 쓰는 별도 클래스** 또는 헬스 인디케이터 단위 테스트로 검증한다 | 공유 컨테이너를 건드리지 않는다 |
| E-19 | **SQL 실행 수 측정** (NFR-124 "N+1 없음"): 테스트 전용 `DataSource` 래퍼 (실행 문장 수를 세는 프록시 — 새 의존성 없이 만들거나, 라이브러리를 쓰면 D-002 에 추가) 로 결과 20행·100행 요청의 SQL 수가 같은지 본다 (Phase 7 대시보드 — `dashboard.DashboardSqlStatementCountIntegrationTest`: `listMyTasks`·`listOverdueTasks` 20행/100행 6/6 — 100행 페이지는 프로젝트 12개에 걸침, `getProjectDashboard` 상태·담당자 수와 무관 6, `getDashboardOverview` 4 — D-083) | 기계와 무관한 결정적 검사라 일반 게이트에 넣을 수 있다 |
| E-20 | **MariaDB 컨테이너는 한 곳에서, 함께 쓰는 Docker 호스트의 관례대로** (D-137): 백엔드 테스트의 컨테이너는 `support.MariaDbTestContainer.newContainer(Limits)` 만 만든다 — 공용 싱글턴(1 GiB·2 CPU)과 P8-T04 TLS 테스트의 클래스별 서버(512 MiB·1 CPU). 모든 컨테이너에 라벨 `sandbox=claude`, 메모리 상한과 `MemorySwap = Memory`(스왑 없음), 데몬 CPU 수로 줄인 CPU 상한을 준다. Gradle `test` 태스크만 시스템 속성 `taskflow.mariadb.tmpfs=true` 로 데이터 디렉터리 `/var/lib/mysql` 을 크기 상한이 있는 tmpfs(싱글턴 640 MiB, 클래스별 256 MiB — cgroup v2 는 tmpfs 페이지를 메모리 상한에 잡으므로 상한보다 작게)로 둔다. **tmpfs 가 넘칠 때 OOM 종료가 아니라 "No space left on device"(ENOSPC)로 실패하는 것은 tmpfs 쓰임 + mysqld 작업 집합이 메모리 상한 아래에 있는 동안뿐이다**(보장이 아니다 — FU-02 에서 고쳐 씀, D-139): INF-01 전체 실행의 표본은 싱글턴 최대 709 MiB·데이터 디렉터리 412 MiB 로 tmpfs 밖 몫이 약 297 MiB 였고, 그 몫 그대로 tmpfs 640 MiB 가 다 차면 약 937 / 1024 MiB 로 추정된다. `MariaDbTestContainer.Limits` 는 메모리 − tmpfs 가 `MIN_SERVER_MEMORY_BYTES`(256 MiB — mysqld 의 몫, 측정한 몫 아래의 바닥값)보다 작은 상한을 거부한다 — tmpfs 를 늘리다 mysqld 의 몫을 조용히 없애는 설정 실수를 막을 뿐 OOM 종료를 막는 증명은 아니다(클래스별 서버 512 / 256 MiB 는 정확히 바닥값). 서버 옵션(내구성 플래그 등)은 더하지 않는다 — 정본은 taskflow.cnf 하나(D-035). **`perfTest` 는 디스크에 둔다**(대표 규모 시드와 쌍둥이 DB 가 상한을 넘을 수 있고 기록이 디스크 기준이다 — FU-02 의 비교 실행에서 시드는 1 GiB·2 CPU 상한 안에서 끝까지 돌았다, §12), `bootTestRun` 도 디스크 — 라벨·상한은 같다. perfTest 보고서의 환경 줄 "MariaDB 컨테이너 상한" 이 시작된 싱글턴이 실제로 받은 상한을 적는다(FU-02 — §12). **컨테이너 호스트는 IP 주소일 수 있다**(원격 Docker 호스트에서 `getHost()` 는 IPv4 리터럴) — 테스트는 호스트가 이름이라고 가정하지 않는다(P8-T04 의 이름 검사는 테스트 전용 `LoopbackTcpRelay` 로 같은 서버에 인증서에 없는 주소로 닿는다). Testcontainers 의 Ryuk 정리 컨테이너는 API 로 라벨·상한을 줄 수 없다(작다). `./gradlew test` 의 최대 상한 합은 1.5 GiB(싱글턴 + 클래스별 서버 하나 — 포크 하나에서 클래스가 차례로 돈다). 지킴이: `support.MariaDbTestContainerConventionsTest`(시작된 싱글턴의 라벨·상한·tmpfs·서버 기본값, 데이터 디렉터리 `du -sm` 을 테스트 출력에 남김; Docker 없는 상한 규칙 — 데몬 CPU 수로 줄임·tmpfs < 메모리·mysqld 몫 바닥값 256 MiB(FU-02)). **Docker 데몬 요건**: 백엔드 테스트는 메모리·스왑·CPU 상한을 지원하는 데몬이 필요하다(cgroup v2, 또는 스왑 계정이 켜진 cgroup v1; rootless 데몬은 cpu 컨트롤러 위임이 필요) — 아니면 컨테이너를 만들 때 실패한다. 측정(INF-01 전체 실행, 원격 Docker 호스트): 3587 s·2793 테스트(303 클래스, 실패·오류·건너뜀 0)·최대 싱글턴 메모리 709 MiB / 1 GiB·데이터 디렉터리 412 MiB / 640 MiB | 함께 쓰는 호스트에서 시험 컨테이너를 알아보고 메모리 예산 안에 두며, 커밋마다의 fsync 가 호스트 디스크를 기다리지 않게 한다. 호스트 이름을 가정한 테스트는 원격 Docker 에서만 깨진다(INF-01 주기 3) |

### 3.2 시간 고정 (`Clock`)

| 대상 | 방식 | 규칙·이유 |
|---|---|---|
| 백엔드 단위 | `Clock.fixed(…)` 를 테스트마다 명시 | 자정·30분 만료·레이트 리밋 창·임박 경계 (`오늘`, `오늘+dueSoonDays`, 그 다음 날 — 계약 `TaskSummary.dueSoon`) 는 여기서 촘촘히 본다 |
| 백엔드 통합 컨텍스트 | 기준 시각에서 흐르는 시계 `Clock.offset(Clock.systemUTC(), 기준 − 현재)`, 기준 `2026-10-25T03:00:00Z` (D-045 P-06 — `acceptance-criteria.md` §0 의 고정 시계와 같은 시각) | 날짜가 결정적이다: UTC 03:00 · 서울 12:00 · `Pacific/Pago_Pago` 전날 16:00 — 테스트에 쓰는 이 세 시간대 모두 다음 자정까지 8시간 이상 남는다 (테스트 실행이 8시간을 넘지 않는 한 "오늘" 이 바뀌지 않는다). 시각은 흘러서 `created_at` 이 한 값으로 뭉치지 않는다 |
| 시간 경과가 필요한 통합 검증 | 시계를 움직이지 않고 **데이터를 과거로** 만든다 (예: 만료 시각이 지난 재설정 토큰 행). 꼭 움직여야 하면 `MutableClock` 을 쓰는 별도 컨텍스트 클래스 하나로 격리하고 병렬 실행에서 뺀다 | 공유되는 가변 시계는 공유 가변 픽스처다 (§3.3 금지) |
| 사용자 시간대 (D-007, 계약 `CurrentUser.timeZone`) | 같은 기준 시각에서 `Asia/Seoul` 사용자 (오늘 10-25) 와 `Pacific/Pago_Pago` 사용자 (오늘 10-24) 에게 마감 10-24 인 Task 의 `overdue` 가 다름을 통합 테스트로 확인. 응답의 `today` (`DashboardOverview`·`getTimeline`) 도 사용자 시간대 기준인지 확인 | 시계를 움직이지 않고 시간대 배선을 검증한다 |
| 테스트 JVM 기본 시간대 | `Asia/Seoul` 로 고정 (D-045 P-05 — 적용됨: `build.gradle` test 태스크의 `user.timezone`, 구현됨: `support.TestJvmDefaultTimeZoneTest` (P1-T06) 가 설정이 빠지면 실패) | CI (UTC) 와 로컬 (서울) 이 다르게 동작하지 않게, UTC 를 가정한 결함이 드러나게 (D-007, NFR-201) |
| 프런트 단위 | 시간대 고정 (`Asia/Seoul`) + `vi.setSystemTime(기준 시각)`. 날짜 전용 값 표시 테스트는 `America/Los_Angeles` 에서도 같은 날짜인지 확인 | `new Date('2026-10-25')` 가 UTC 자정으로 해석돼 서쪽 시간대에서 전날로 보이는 결함 |
| E2E | **서버 시계를 조작하지 않는다.** 상대 날짜의 기준은 서버가 돌려준 `today` (`getTimeline` — Phase 5, `getDashboardOverview` — Phase 7, 둘 다 사용자 시간대 기준) 를 쓰고, 경계에서 2일 이상 떨어진 값만 쓴다 (임박은 `today + 1`). 서버 `today` 를 얻을 수 없는 Phase 2~4 의 E2E 는 상대 날짜에 기대는 단언을 하지 않고 경계와 먼 고정 날짜 (예: `2099-06-15`) 를 쓴다. 브라우저는 `timezoneId: 'Asia/Seoul'`, 날짜 표시 흐름 (E2E-08) 은 `America/Los_Angeles` 로도 실행 (`timezoneId`·`locale` 옵션은 1.64.1 타입 정의에서 확인함) | 테스트 쪽에서 시간대를 계산하지 않아도 되고, 자정 근처에 실행해도 결과가 뒤집히지 않는다 |
| 정렬 동률 | 모든 목록 정렬의 마지막 키는 `id` (D-045 P-09 — 계약 일반 규칙, D-048 A-22). 보드 열 안 정렬처럼 규칙 정렬이 있는 곳도 마지막에 `id`, 알림 목록은 `createdAt desc, id desc` 고정. 같은 `createdAt` 을 가진 항목들로 페이지 경계를 넘겨 순서가 결정적인지 단언한다 | 같은 값끼리 순서가 실행마다 달라지면 페이지 경계 테스트가 간헐 실패한다 |

### 3.3 테스트 데이터 격리

| # | 규칙 |
|---|---|
| DI-1 고유 데이터 | 테스트마다 자기 사용자·워크스페이스·프로젝트를 만든다. 이메일은 `<용도>-<UUIDv7 앞 12자>@example.com`(**D-053 으로 변경** — 계약 응답 검증기 networknt 의 email 형식이 IANA 최상위 도메인을 요구해 `.test` 는 응답 검증에서 실패; `example.com` 도 배달되지 않는 예약 도메인. E2E 는 `e2e-*@taskflow.test` 를 계속 쓴다 — 백엔드는 둘 다 받는다), 이름에도 같은 접미사 |
| DI-2 공유 가변 픽스처 금지 | `static` 사용자, 클래스 간 공유 시드 SQL, 실행 순서 의존 금지. 클래스 단위 공유 픽스처 (`@TestInstance(PER_CLASS)` + `@BeforeAll`) 는 **읽기 전용일 때만** 허용 — 성공 (변경) 하는 셀은 셀마다 새 대상 리소스를 만든다 |
| DI-3 전역 단언 금지 | "사용자 수 = 3" 같은 DB 전체 단언 금지. 단언은 자기 워크스페이스·프로젝트 ID 로 범위를 좁힌다. 목록·대시보드는 접근 범위 자체가 격리를 제공한다 |
| DI-4 준비는 공개 경로로 | Given 은 application 공개 API 를 부르는 테스트 헬퍼 (`com.taskflow.support.Fixtures`) 나 `TestApi` 로 만든다. 원시 SQL 은 마이그레이션 테스트·성능 시드·E-17 트리거, 그리고 **잠금 검증용 별도 커넥션** (TS-04·TS-08 — 앱도 만들 수 있는 상태를 잠근 채 만든다) 에서만 — 앱이 만들 수 없는 상태로 "불가능한 상황" 을 테스트하지 않게. 단언에서 DB 행을 SQL 로 읽는 것 (값 테이블·활동 이력 확인) 은 허용 |
| DI-5 롤백 격리 미사용 | 통합 테스트에 `@Transactional` (테스트 후 롤백) 을 쓰지 않는다 (P-04). ① 커밋 단계에 묶인 동작 (트랜잭션 이벤트 리스너 등) 이 실행되지 않을 수 있다 ② `REQUIRES_NEW` (감사 로그·실패 기록) 와 Spring Session 쓰기는 어차피 롤백되지 않아 "격리됐다" 는 착시만 준다 ③ 운영 코드의 트랜잭션 경계 누락을 테스트 트랜잭션이 가린다 ④ 동시성 테스트가 불가능하다 |
| DI-6 정리 정책 | 테스트 사이에 TRUNCATE·DELETE 하지 않는다. 데이터는 실행 동안 쌓이고 JVM 이 끝나면 컨테이너와 함께 사라진다. 마이그레이션·성능 테스트는 같은 컨테이너 안에 **새 데이터베이스**를 만들어 쓰고 지운다 (§8, §12) |
| DI-7 레이트 리밋 상태 | 인메모리 카운터 (D-031) 도 공유 상태다 — 테스트마다 고유 이메일과 고유 `remoteAddr` (문서용 주소 대역 `198.51.100.0/24`, `203.0.113.0/24`) 로 키를 나눈다 |
| DI-8 프런트 단위 | 테스트마다 새 `QueryClient` (`retry: false`), 언어를 테스트마다 명시, 모듈 전역 상태 금지. API 는 클라이언트에 가짜 `fetch` 를 주입한다 (방식은 P1-T03 확정 — `tests/test-utils.tsx` 에 모은다). 가짜 응답은 **생성된 계약 타입**으로 쓴다 |
| DI-9 E2E | 테스트마다 사용자를 새로 가입시킨다: `e2e-<흐름>-<실행ID>-<worker>-<n>@taskflow.test`. 선행 데이터는 UI 가 아니라 API 헬퍼로 만든다 (§3.4). 세션 파일 (`storageState`) 을 테스트 사이에 공유하지 않는다. 정리: 테스트별 삭제 없음 — E2E 전용 DB 를 전체 실행 전에 새로 만든다 (P-10). 남은 데이터는 실행 ID 접두사로 식별한다 |

### 3.4 E2E 환경 (로컬 스택)

> **Phase 2 반영(2026-10-25, P2-T03 → Queen 기록)**: 아래 ⚠ 항목(`webServer`·`timezoneId`·screenshot·video·`failOnFlakyTests`)은 **적용 완료**. `webServer` 는 배열 — API 는 `e2e/support/start-api.ts`(bootJar 를 JDK 21 로 직접 실행, E2E 용 레이트 리밋 상향), Web 은 `npm run dev`; 반복 실행용 `npm run e2e:api`. 지원 파일 `e2e/support/{start-api,api,fixtures,i18n,mail}.ts`. en 프로젝트 시간대는 `America/New_York`. axe(`@axe-core/playwright` 4.14.0)는 Phase 5 가 아니라 **Phase 2 부터** 연결(serious/critical 0 단언). 실행: `docker compose up -d --wait` → `cd apps/web && npm run e2e`. E2E 전용 DB(P-10)는 아직 없음 — 개발 DB 에 `e2e-*` 계정이 남는다(Phase 3 devops).

> **Phase 3 반영(2026-10-31, P3-T04 — D-058)**: E2E 스택은 개발과 **포트·DB 를 나눈다** — Web(Vite dev) **5174** → `/api` 프록시 → API **8091** → DB **`taskflow_e2e`**. Vite 의 프록시 대상만 `TASKFLOW_API_PROXY_TARGET` 으로 바꿀 수 있고(기본 8090 그대로), E2E 의 web 서버만 `npm run dev -- --port 5174 --strictPort` + 대상 8091 로 뜬다. 런처(`e2e/support/start-api.ts`)는 `SERVER_PORT=8091`·`TASKFLOW_DB_NAME=taskflow_e2e` 를 **환경 변수보다 우선해** 강제하고, 재설정 링크 기준 `TASKFLOW_APP_BASE_URL` 기본값은 E2E web 오리진(`E2E_BASE_URL` 이 있으면 그것). **전용 DB 는 compose 초기화 스크립트가 아니라 런처가 API 기동 직전에** compose 프로젝트 `taskflow` 의 `mariadb` 서비스 안에서 `DROP DATABASE IF EXISTS` → `CREATE DATABASE … utf8mb4 / utf8mb4_uca1400_ai_ci` → 앱 계정(`$MARIADB_USER`) 권한 부여로 새로 만든다(root 비밀번호는 컨테이너 안 `MYSQL_PWD` 로만, 출력 없음 — 매 기동이 Flyway 전체 신규 설치 검증). ⚠ 안전장치: 지우는 이름은 상수 `taskflow_e2e` 하나 — TS 정확 일치(`^taskflow_e2e$`) + 컨테이너 sh 의 독립 검사(다르면 exit 64), compose 명령은 `--project-name taskflow --file <저장소>/docker-compose.yml` 고정(`COMPOSE_PROJECT_NAME` 무시), `mariadb` 가 running·healthy 가 아니면 안내와 함께 실패, **8091 이 이미 쓰이면 DB 를 지우지 않고 거부**(실행 중인 서버의 DB 보호). 이미 떠 있는 8091·5174(`npm run e2e:api` 등 E2E 런처가 띄운 것)를 재사용하는 반복 실행은 DB 를 다시 만들지 않는다(DI-9 실행 ID 로 구분). 매 실행 증거: `globalSetup`(`e2e/support/global-setup.ts` — 8091 에서 만든 세션이 5174 의 `/api` 에서 같은 사용자로 보이고 그 계정이 `taskflow_e2e` 의 행인지, 아니면 테스트 전에 실패) · `globalTeardown`(이번 실행 ID 의 계정이 개발 DB `taskflow` 에 0건인지, 아니면 실패) — `E2E_BASE_URL` 외부 스택에서는 건너뛴다. 자동 감시의 "API 포트 직접 호출 0" 은 8090·8091 둘 다. 지원 코드 추가: `fixtures.ts` 의 `newApi`(브라우저 없는 사용자 API 클라이언트)·`Translate` 타입, `api.ts` 의 쓰기(PATCH·PUT·DELETE)·거부 응답(`apiWriteProblem`)·도메인 헬퍼, `ui.ts`(앱과 같은 날짜 포맷, 클릭이 보낸 API 응답 대기), `e2e-isolation.spec.ts`(DROP 가드 단위 확인, 브라우저 없음). 아래 다이어그램·표·"E2E 서버 설정"의 5173·8090·"compose 초기화 스크립트" 서술은 이 메모가 대체한다. ⚠ axe 는 검사 순간의 렌더 상태만 보고(hover 를 스스로 만들지 않는다 — P3-T04 의 hover 결함은 포인터가 링크 위에 남아 있어서 잡혔다) `::placeholder` 색은 판정하지 않는다 — placeholder·hover 대비는 테마 단위 테스트(`tests/app/theme.test.tsx`, 토큰 쌍마다 4.5:1 초과)가 맡는다. 테마 토큰을 바꾸면 그 쌍 목록을 함께 갱신한다(D-059).

> **Phase 5 반영(2026-11-01, P5-T05 — D-067·D-068·D-070)**: 흐름 추가 `e2e-07-kanban-status-change`(ko·`@en`)·`e2e-08-gantt-schedule`(ko — 같은 흐름을 브라우저 시간대 `Asia/Seoul` 과, describe 의 `test.use({ timezoneId: 'America/Los_Angeles' })` 로 한 번 더)·`e2e-09-milestones-dependencies`(ko), E2E-02 의 Phase 5 단계. 전체 25 테스트(ko 18 + en 7).
> - **preview 모드 = `cd apps/web && npm run e2e:preview`** (`e2e/support/run-preview.ts`): 8091·4175 가 비어 있는지 확인 → `npm run build` → E2E API 기동(런처 그대로 — `taskflow_e2e` 재생성, `E2E_BASE_URL=http://localhost:4175` 를 넘겨 재설정 메일 링크도 preview 오리진) → `vite preview --port 4175 --strictPort`(`TASKFLOW_API_PROXY_TARGET=http://localhost:8091` — preview 가 `server.proxy` 를 상속함을 실측) → `playwright test`(`E2E_BASE_URL=http://localhost:4175`, `E2E_STACK=e2e`) → 두 서버 종료, 종료 코드 = Playwright 의 것. `--` 뒤 인자는 Playwright 로(`npm run e2e:preview -- --project=ko`). 4175 는 개발 5173·E2E 5174·`vite preview` 기본 4173·API 8090/8091 과 겹치지 않는다(`e2e-isolation.spec.ts` 가 확인). **`E2E_STACK=e2e` 이면 `globalSetup`·`globalTeardown` 이 외부 base URL 을 E2E 스택으로 보고 같은 격리 확인을 한다**(preview 오리진의 `/api` → 8091 세션 일치·`taskflow_e2e` 행, 실행 뒤 개발 DB 0건 — 그 밖의 `E2E_BASE_URL` 은 지금처럼 건너뜀). 손으로 하려면: `E2E_BASE_URL=http://localhost:4175 npm run e2e:api` · `npm run build && TASKFLOW_API_PROXY_TARGET=http://localhost:8091 npx vite preview --port 4175 --strictPort` · `E2E_BASE_URL=http://localhost:4175 E2E_STACK=e2e npm run e2e`(`E2E_STACK` 없이 돌리면 개발 DB 확인이 빠지므로 실행 뒤 `taskflow` 의 `users` 에서 그 실행 ID 계정 수를 따로 센다).
> - **드래그**(D-067 — 라이브러리 없이 Pointer Events, 마우스만): `ui.ts` 의 `dragWithMouse`(down → 2 px 첫 이동 → `steps` 로 이동 → `whileDragging` → up — 보드는 5 px·간트는 4 px 움직여야 드래그 시작). 보드는 카드의 링크·버튼이 아닌 곳(우선순위 텍스트)을 잡고 대상 열(`region` 이름 = 상태 이름)의 가운데에 놓는다. 간트는 막대에 `hover({ position })` 를 먼저 해 스크롤과 "그 점이 막대에 닿는가"(고정된 업무 열에 가리지 않는가)를 Playwright 가 확인하게 한 뒤 누르고, 끝 손잡이는 막대 오른끝 −3 px. 막대 위치는 `grid` 의 bounding box 기준 좌표(내용 좌표)로 비교한다(일 척도 28 px/일). 앱의 fetch 는 요청 본문을 Playwright 에 넘기지 않아 `request.postDataJSON()` 이 `null` — 보낸 값은 응답 본문(저장된 Task)과 API 재조회로 단언한다.
> - **키보드 대안**: K-3 = 카드 제목 링크에 포커스 → Tab(상태 변경 버튼) → Enter(현재 상태 `menuitemradio` 에 포커스·`aria-checked`) → ↓ → Enter → 옮겨진 카드의 버튼에 포커스. K-4 = "오늘로 이동" 다음 Tab → 첫 행 막대 → ↓ → Enter → 일정 대화상자(시작일 자동 포커스) → `ui.ts` `tabTo` 로 저장까지 → Enter → 같은 업무의 막대로 포커스 복귀. ⚠ Chromium 의 `<input type=date>` 는 Tab 정지가 4개(연·월·일·달력 버튼)라 Tab 횟수가 아니라 "Tab 으로 도달하는가"를 단언한다. ⚠ `locator.evaluate('(el) => …')` 처럼 **문자열**을 주면 Playwright 는 함수를 호출하지 않고 함수 자체(직렬화하면 `undefined`)를 돌려준다(`isFunction=false`) — `hasFocus` 는 함수 형태 + `globalThis.document`(E2E 는 DOM 라이브러리 없이 컴파일). 이 함정 때문에 첫 `tabTo` 가 늘 Tab 을 끝까지 누르고 우연히 통과했고, 5 워커 부하에서만 실패했다(결정적 재현 뒤 수정 — 부하 반복 6/6).
> - **시간 규칙**: 간트·마일스톤 날짜는 그 계정의 서버 `today`(빈 프로젝트의 `getTimeline` 응답)에 6일 이상을 더한 값 — 임박 경계(`today + 3`, D-026a)에서 2일 이상 떨어져 실행 시각과 무관하다. 화면의 "오늘: …" 은 **페이지가 받은 타임라인 응답의 `today`** 와 비교한다(자정 경계 경쟁 없음). LA 실행은 계정 시간대를 `Asia/Seoul` 로 둬 브라우저와 서버의 오늘이 대부분의 시각에 다르다. 가드: 날짜 포맷의 `timeZone: 'UTC'` 를 빼면 LA 실행만 빨강(서울은 녹색) — 시간대 실행이 있어야 잡히는 결함이다.
> - **UI 가 보내기 전에 막는 거부**(E2E-04 방식): `INVALID_SCHEDULE` 은 일정 대화상자의 검사(`validation:scheduleOrder`)가 먼저 막고 드래그는 `start ≤ due` 를 유지한다(`layout.ts dragSchedule`) — 서버 422 문구가 화면에 나오는 경로가 없으므로 E2E 는 화면 문구·요청 0건·막대 그대로 + API 헬퍼로 같은 날짜를 보내 422 를 단언한다(서버 문구 표시는 RTL). `TASK_ALREADY_IN_MILESTONE` 도 같다(D-070: 연결 전 확인 단계, 409 는 API 강제).
> - 필수 입력의 라벨에는 `*` 가 붙어 `getByLabel(…, { exact: true })` 로는 못 찾는다(접근 이름에는 없으므로 `getByRole(…, { exact: true })` 는 된다). 간트 경고의 접근 설명은 숨은 상세가 별도 요소라 Chromium 이 "일정 충돌 : …" 처럼 콜론 앞에 공백을 넣는다 — 낱말은 정확 비교하고 그 공백만 허용한다.

> **Phase 6 반영(2026-11-02, P6-T05 — D-074·D-076)**: 흐름 추가 `e2e-10-comments-attachments`(ko)·`e2e-notifications`(ko — SCR-16, 필수 13 밖), E2E-12 의 Phase 6 단계(ko·`@en`). 전체 28 테스트(ko 21 + en 7).
> - **E2E API 의 실행 설정 두 가지 — 런처(`e2e/support/start-api.ts`)가 환경 변수보다 우선해 강제**: ① `TASKFLOW_STORAGE_DIR` = 런처 기동마다 새 빈 디렉터리 `<os tmp>/taskflow-e2e/attachments-XXXXXX`(D-076 — 개발 경로 `./data/attachments`·저장소 어디에도 쓰지 않는다). 런처가 멈출 때 JVM 이 끝난 뒤 지운다(`[e2e-api] attachment store removed: … (N files)`), 죽은(SIGKILL) 런처의 잔여는 다음 기동이 8091 이 빈 것을 확인한 뒤 지운다. 지우는 대상은 `requireAttachmentStore` 가드(런처 작업 디렉터리 바로 아래 `attachments-` + 6자만 — `e2e-isolation.spec.ts` 의 D-076 테스트가 개발 저장소·저장소 루트·상위·중첩 경로 거부를 확인). ② `TASKFLOW_NOTIFICATION_DUEREMINDER_ENABLED=false`(D-074 — 켜져 있으면 기동 1분 뒤 첫 실행이 3일 안 마감·담당자 있는 Task 에 `TASK_DUE_SOON` 을 만들어 배지 숫자가 흔들린다; 작업 자체는 통합 테스트가 서비스를 직접 불러 검증 — E-14). ⚠ 이 변경 전 런처는 저장소 경로를 넘기지 않아 API 가 런처 작업 디렉터리(cwd)의 `data/attachments` 에 썼다(D-076 이 말한 "작업 디렉터리" — 저장소 밖 os tmp). preview 실행기는 같은 런처를 써서 같다. 재사용(`npm run e2e:api`) 모드는 그 런처의 저장소를 계속 쓴다(DB 를 다시 만들지 않는 것과 같다).
> - **teardown 확인 추가**(런처가 marker `<os tmp>/taskflow-e2e/attachment-store.json` 에 저장소·pid·API 로그 경로를 남긴다): `taskflow_e2e` 의 **살아 있는**(`deleted_at IS NULL`) 첨부 행 수 ≤ 실행 저장소의 파일 수(`.staging` 제외 — 지운 첨부는 행이 남지만 파일은 커밋 뒤 지워진다(D-078·D-079, P6-FIX-B1 뒤 Queen 이 셈을 고침); 적으면 API 가 다른 곳에 썼다 → 실패), API 로그에 `due-reminder run` 0줄(아니면 실패 — 첫 실행이 기동 1분 뒤라 1분보다 짧은 실행은 덜 증명한다). 출력 예: `[e2e] attachments: 6 live rows in taskflow_e2e, 6 files in the launch's store … (0 in .staging; …)` · `[e2e] due-date reminder runs in the E2E API's log: 0 (D-074: must be 0)`.
> - 지원 코드: `files.ts`(실제 바이트 — zlib 로 만든 디코드 가능한 PNG·교차 참조 표가 맞는 PDF·UTF-8 TXT·스크립트 든 HTML·`onload` SVG), `api.ts`(댓글·첨부 multipart — CSRF 는 헤더만(D-012a), `CSRF_INVALID` 면 한 번 재시도·`uploadProblem`·알림·미읽음 수·활동 이력·`attachmentBytesPath`), `ui.ts`(`shownFileSize` — 앱의 `formatFileSize` 와 같은 표시, `apiResponsesTo` — 파일 여러 개를 한 번에 골라 업로드가 여럿일 때).
> - **파일 선택**: `page.waitForEvent('filechooser')` → 버튼 클릭(또는 버튼 포커스 + Enter — K-5) → `setFiles(FilePayload[])` — 화면에 `accept` 필터가 없어(D-075) `.html`·`.svg` 도 서버 415 까지 간다. **다운로드**: `waitForEvent('download')` → `suggestedFilename()` + `download.path()` 의 바이트를 원본과 비교, 응답 헤더(`Content-Disposition: attachment; filename*=UTF-8''…`)는 `page.request` 로 따로. **미리보기**: 대화상자 안 `img` 의 `naturalWidth`(같은 오리진 프록시·세션 쿠키로 실제로 받아 디코드했는지) + `page.request` 로 헤더(`nosniff`·CSP `sandbox; default-src 'none'`·`inline`·`no-store` — 프록시가 헤더를 보존하는지).
> - **헤더 배지**는 60초 폴링 — 즉시 보려면 새로고침(마운트 시 조회). 주 메뉴에 같은 이름 링크가 있어 `getByRole('banner')` 안에서 찾는다(D-075). 이름 = `common:header.notificationsUnread`(미읽음 n) / `common:header.notifications`(0).
> - **주소가 상태인 체크박스**(알림 "읽지 않은 알림만 보기" — `unreadOnly` 가 URL): `locator.check()` 는 클릭 직후 상태를 보아 "Clicking the checkbox did not change its state" 로 실패한다(라우터 갱신 다음 렌더에 체크됨) → `click()` + `toHaveURL` + `toBeChecked()`.
> - **404 본문의 `instance`** 는 요청 경로를 되풀이한다(RFC 9457) — "본문에 첨부 ID 가 없다" 는 단언하지 않는다(요청자가 직접 친 주소다). 대신 파일 이름·Task·프로젝트 정보가 없고 **없는 ID 의 404 와 같은 본문**(traceId·instance 제외)인지 본다.
> - 여러 사람(관리자·구성원·열람자)이 한 Task 를 보는 흐름에서 다른 사람의 쓰기는 폴링 없이는 화면에 오지 않는다 — 그 사람의 화면으로 돌아올 때 `reload()` 한 뒤 단언한다(배지 표시가 결정적이 되는 효과도 있다).

> **Phase 7 반영(2026-11-07, P7-T04 — D-081·D-082·D-083)**: 흐름 추가 `e2e-11-overdue-dashboard`(ko), E2E-02 의 Phase 7 단계(ko·`@en`). 전체 **30 테스트(ko 23 + en 7)**. 로그인 뒤 `/` 가 실제 대시보드(SCR-04)가 됐지만 기존 29개는 고칠 것 없이 통과했다(기준선 `61e6575` 29/29 — 고친 기존 단언 0).
> - **시간 규칙(대시보드)**: 날짜는 그 계정의 `GET /dashboard/overview` 응답의 `today`(계정 시간대의 오늘 — D-081)를 **한 번** 읽어 시드와 기대값을 함께 만든다(기계 날짜를 쓰지 않고 서버 시계도 건드리지 않는다). E2E-11 은 **자정 가드**(`expectSeedDay`)를 둔다 — 비교 단계 앞에서 API 의 `today` 를 다시 읽고, 페이지가 받은 overview 응답의 `today` 도 본다. 다르면 "자정이 지났다 — 다시 실행" 메시지로 그 자리에서 실패하고 재시도하지 않는다(GB-5 로 메시지 확인). E2E-02 의 `today + 3` 은 임박 창의 마지막 날이라 실행 중 자정이 지나도 임박이다(창이 `+1 … +4` 로 옮겨 간다) — 가드가 필요 없다.
> - **착지 요청**: `/` 는 요청 5개 — `dashboard/overview`·`dashboard/overdue?page=0&size=10`·`dashboard/my-tasks?dueSoon=true&page=0&size=10`·`projects?page=0&size=20`(프로젝트 카드)·`projects?workspaceId=<개인>&size=1&sort=createdAt,asc`(빠른 추가의 기본 프로젝트) — 이고 **모두 200**(자동 감시의 4xx 제외 목록에 넣은 것 없음). E2E-11 첫 단계가 경로 + 정렬한 쿼리로 정확히 이 다섯을 단언한다.
> - **수 타일**은 `<dl>` — `term`(라벨)·`definition`(숫자)을 DOM 순서대로 `toHaveText([...])` 두 번(쌍은 순서가 묶는다). 아이콘은 기존 선례대로 `locator('svg')`(타일의 `term`, 표의 마감일 `cell` — 라벨마다 아이콘 1개, 라벨이 없으면 0개).
> - **주소가 상태인 스위치**(Mantine `Switch` — "내 담당만" `overdueMine=true`, "완료·취소 포함" `includeClosed=true`): 숨은 `input` 이 스위치 크기만큼 덮고 있어(`opacity: 0`) `click()` 이 그대로 된다 → `toHaveURL` + `toBeChecked()`(Phase 6 체크박스와 같은 순서). 보낸 파라미터(`assigneeId=<내 ID>`, `statusCategory` 없음)는 `waitForResponse` 의 URL 로 확인한다.
> - **"화면 어디에도 없음"** 은 `page.content()`(숨은 텍스트·속성까지 포함한 문서 전체) 문자열 검사 + 그 화면을 만든 API 응답 본문 검사. 검사 도우미가 실제로 잡는지는 GB-3(화면에 있는 이름을 넣으면 빨강)으로 확인했다.
> - 지원 코드: `api.ts` Phase 7 헬퍼(`dashboardOverview`·`myTasks`·`overdueTasks`·`projectDashboard`·`accessibleProjects`(`workspaceId` 없는 `listProjects`)·`archiveProject`, 타입 `TaskCounts`·`TaskSummary`·`TaskSummaryPage`·`DashboardOverview`·`ProjectDashboard`), `ui.ts`(`addDays` — UTC 달력 날짜 더하기, `shownPercent` — 앱의 `formatPercent`).
> - **대량 렌더 기록 `npm run e2e:render`**(게이트 아님 — 기본 `npm run e2e` 에 들어가지 않는다: 파일이 `e2e/render/*.render.ts` 라 기본 `testMatch`(`*.spec.ts`)에 걸리지 않고, 설정은 `e2e/render/playwright.render.config.ts`): preview 실행기를 그대로 써서(빌드 → E2E API(`taskflow_e2e` 재생성·임시 저장소) → `vite preview` 4175 → 같은 격리 확인) Chromium 1개·워커 1개로 돈 뒤, 8091 이 비면 런처의 가드된 재생성(`resetE2eDatabase`)으로 `taskflow_e2e` 를 비운다(대량 시드를 남기지 않는다). 측정 방법·결과는 §13.8.1.
> - **README GIF 기록 `npm run readme:gifs`**(게이트 아님 — D-135, `e2e:render` 와 같은 방식): 파일이 `e2e/readme/*.capture.ts` 라 기본 `testMatch`(`*.spec.ts`)에 걸리지 않는다 — 기본 `npm run e2e` 수는 캡처 파일로 바뀌지 않는다(`npx playwright test --list` — README-01 때 151, FU-01 뒤 153: E2E-03 새 테스트 ko·en, D-136; UX-01 뒤 159: E2E-15 새 테스트 셋 ko·en, D-138; FU-02 뒤 161: E2E-15 새 테스트 하나 ko·en, D-139; F-FU02-3 뒤 173: E2E-04·E2E-06 을 테스트 넷씩, D-142). 설정은 `e2e/readme/playwright.readme.config.ts`(Chromium 1·워커 1·재시도 0·1280×800). 런처 `e2e/readme/run-readme.ts` 가 같은 preview 실행기(빌드 → E2E API 8091·`taskflow_e2e` 재생성 → `vite preview` 4175 → 같은 격리 확인)로 돈 뒤 가드된 재생성으로 `taskflow_e2e` 를 비운다. 결과물은 `docs/images/readme/` 의 GIF 14 개다. 인코더 단위 테스트(`tests/e2e-readme/gif.test.ts`)는 기본 `npm run test` 에 들어간다. 자세한 것은 §13.8.2.

```
Playwright ─▶ Web :5173 (Vite dev) 또는 :4173 (vite preview) ─ /api 프록시 ─▶ API :8090 (Spring Boot) ─▶ MariaDB 12.3 :3306 (compose)
                                                                              └─▶ Mailpit SMTP :1025 / UI :8025
```

현재 실제 E2E 구조 (P0-T08 시점 확인함): `apps/web/e2e/smoke.spec.ts` 하나 (= E2E-00, 백엔드 불필요), Playwright 프로젝트 `ko` (기본, `locale: 'ko-KR'`) 와 `en` (`locale: 'en-US'`, `grep: /@en\b/`, 언어 선택을 저장한 `storageState` 로 시작), `webServer` 는 `E2E_BASE_URL` 이 없을 때만 `npm run dev` (`predev` 가 `gen:api` 를 먼저 돌린다). 명령은 `cd apps/web && npm run e2e` (= `playwright test`).

| 모드 | 대상 | 쓰임 | `baseURL` |
|---|---|---|---|
| dev | Vite dev 서버 5173 | 로컬 기본 | `http://localhost:5173` |
| preview | `npm run e2e:preview` — `npm run build` → `vite preview` **4175** → `/api` → E2E API 8091 (`TASKFLOW_API_PROXY_TARGET`. preview 의 `server.proxy` 상속 **실측됨**, P5-T05) | Phase 5 이후 게이트에서 1회 이상: **빌드 산출물**로 검증 (검증됨 2026-11-01 — 25 통과) | `E2E_BASE_URL=http://localhost:4175` (실행기가 설정) |
| compose | 풀스택 컨테이너 nginx 8088 (D-003) | Phase 8: 로컬 빌드 ≠ 컨테이너 빌드 (Forge 함정 13) | `E2E_BASE_URL=http://localhost:8088` |

`playwright.config.ts` 요구 — 파일 소유는 frontend-engineer. G-01 의 핵심 (재시도 0·`trace`·`E2E_BASE_URL`·ko/en 프로젝트) 은 **적용됨** (Queen, 2026-10-25 — 가드 깨뜨려 보기 확인). 아직 남은 항목은 ⚠:

| 항목 | 요구 | 현재 설정 (P0-T08 시점 확인함) |
|---|---|---|
| `testDir` | `./e2e` | 같음 |
| `baseURL` | `process.env.E2E_BASE_URL ?? 'http://localhost:5173'` | 같음 (적용됨) |
| `webServer` | 배열: API (`./gradlew bootRun`, cwd `../api`, 준비 확인 `http://localhost:8090/actuator/health`, toolchain 첫 다운로드를 고려한 넉넉한 timeout) + Web (`npm run dev`), `reuseExistingServer: !CI` — **백엔드가 필요한 첫 E2E (Phase 2 E2E-01) 전까지** | ⚠ Web 만 (`E2E_BASE_URL` 이 있으면 띄우지 않음). Phase 1 스모크는 백엔드가 필요 없어 지금은 문제없다 |
| DB | `docker compose up -d --wait` 는 E2E 전에 사람/CI 가 실행한다 (Playwright 가 띄우지 않는다) | — |
| `retries` | **0** (로컬·CI 모두) + CI 에서 `failOnFlakyTests: true` | `retries: 0` 적용됨. ⚠ `failOnFlakyTests` 없음 (재시도 0 이라 당장 영향은 없고, `--repeat-each` 로 간헐을 잴 때 필요) |
| `trace` / `screenshot` / `video` | `retain-on-failure` / `only-on-failure` / `retain-on-failure` — 재시도 없이 첫 실패에서 증거를 남긴다 | `trace: 'retain-on-failure'` 적용됨. ⚠ `screenshot`·`video` 미설정 |
| `projects` | `ko` (기본, `locale: 'ko-KR'`, `timezoneId: 'Asia/Seoul'`) + `en` (`locale: 'en-US'`, `grep: /@en\b/` — Phase 8 은 grep 해제) + Phase 8 용 `firefox-smoke`·`webkit-smoke` (NFR-142) | `ko`·`en` 적용됨. ⚠ `timezoneId` 미설정 (날짜 표시 E2E 가 생기는 Phase 3 전까지), Phase 8 브라우저 프로젝트는 그때 추가 |
| 뷰포트 | 기본 1280×800 (NFR-101). Phase 8 스모크: 1024×768 (NFR-102), 360×740 + 페이지 가로 스크롤 없음 `scrollWidth ≤ clientWidth` + 주요 터치 대상 44×44 이상 (NFR-103, NFR-104) | 기기 프로필 기본값 (`Desktop Chrome`) |
| `workers` | 기본값 허용 (고유 데이터 원칙). 서버가 단일 인스턴스라 부하성 실패가 의심되면 `--workers=1` 로 재현 | `fullyParallel: true` |
| 산출물 | `test-results/`, `playwright-report/`, `blob-report/` | `.gitignore` 에 있음 |

`failOnFlakyTests`, `repeatEach`, `retain-on-failure`, 테스트 `tag` 옵션, `webServer` 배열은 `playwright@1.64.1` 타입 정의에서 존재를 확인했다.

E2E 서버 설정:
- **전용 DB `taskflow_e2e`** (P-10): compose 초기화 스크립트로 만들고 앱 사용자에게 권한을 준다 (devops). API 를 `TASKFLOW_DB_NAME=taskflow_e2e` 로 띄우면 Flyway 가 빈 DB 에 전부 적용한다 — 매 전체 실행이 "신규 설치" 검증을 겸한다.
- **레이트 리밋**: E2E 는 같은 IP (127.0.0.1) 에서 수십 명을 가입시켜 `register:ip` 한도 (기본 10회/시간 — D-047) 에 걸린다 → 리밋을 **끄지 말고 한도만 높인 설정**으로 띄운다 (끄는 스위치는 운영에서 잘못 켜질 위험이 있다). 한도는 설정값 (D-047) 이고 설정 키 이름은 Phase 2 구현에서 정해진다. 리밋 자체는 통합 테스트 (§6.6) 가 검증한다.
- **메일**: Mailpit. 비밀번호 재설정 E2E 는 필수 13 흐름 밖의 선택 항목 (Phase 8 회귀 후보, Mailpit API 로 메일 확인).

E2E 지원 코드 (`apps/web/e2e/support/`, qa-engineer):
- `api.ts` — `context.request` (브라우저 컨텍스트와 쿠키를 공유) 로 `GET /api/v1/auth/csrf` → `X-XSRF-TOKEN` 헤더 → 가입·로그인·시드. 상대 경로만 쓴다. 403 `CSRF_INVALID` 면 토큰을 새로 받아 **한 번만** 재시도한다 (계약 `getCsrfToken` 설명과 같은 규칙).
- `fixtures.ts` — `test.extend` 로 사용자·워크스페이스·프로젝트 픽스처를 만들고, 아래 **자동 감시**를 모든 테스트에 건다.
- `i18n.ts` — 앱의 ko/en 번역 리소스 (`src/i18n/{ko,en}`) 에서 `t(key)` 로 접근 가능한 이름을 만든다 → 같은 테스트가 두 언어로 돈다 (번역이 빠지면 로케이터가 실패해 함께 드러난다).
- 로케이터 우선순위: `getByRole` (이름은 `t()`) → `getByLabel` → `getByTestId` (역할·이름이 모호할 때만). CSS·XPath 와 고정 대기 (`waitForTimeout`) 금지.

E2E 자동 감시 (위반하면 그 테스트가 실패한다):

| 감시 | 기준 |
|---|---|
| `pageerror` | 0건 |
| 콘솔 `error` | 0건 — 테스트가 일부러 일으킨 4xx 의 브라우저 네트워크 로그만 제외 목록에 둔다 |
| API 응답 5xx | 0건 |
| API 요청 오리진 | 모든 `/api/` 요청이 `baseURL` 과 같은 오리진의 `/api/v1/…` — `:8090` 직접 호출 0건 (D-012, NFR-017, Forge 함정 5) |
| 번역 키 노출 | 화면 텍스트에 `^[a-z]+(\.[A-Za-z0-9_]+){2,}$` 꼴의 원문 키 0건 (NFR-062, 휴리스틱) |

- **UI 단언 + API 단언**: 화면 결과를 본 뒤 같은 상태를 API 로 다시 읽어 확인한다 (화면만 바뀌고 저장이 안 된 결함 방지).
- **드래그**: 칸반·간트 모두 라이브러리 없는 Pointer Events 구현(D-067)이라 `locator.dragTo()` 한 번으로는 드래그가 시작되지 않는다 — `mouse.down → 여러 단계 move → up` 헬퍼(`ui.ts` `dragWithMouse`)를 쓰고, 키보드 대안 경로 (FR-064, FR-104) 도 따로 검증한다 (§11 K-3·K-4). 적용 내용은 위 "Phase 5 반영" 메모 (E2E-07·08).

#### 3.4.1 compose 풀스택 — 컨테이너 이미지·신규 설치·`E2E_BASE_URL=http://localhost:8088` (P8-T15)

위 표의 **compose 모드**다. 로컬 빌드가 아니라 P8-T14 이미지(`apps/api/Dockerfile`·`apps/web/Dockerfile`)로 web(nginx) → api(**prod 프로필**) → 전용 MariaDB 를 띄워, 빈 DB 신규 설치(NFR-184)와 E2E 전체를 운영과 같은 조건(DB 연결 TLS verify-full, 신뢰 프록시, 운영 쿠키 `Secure`)으로 확인한다. 정의는 `docker-compose.yml` 의 프로필 `fullstack` + `deploy/docker/fullstack/`. **기본 `docker compose up` 은 프로필을 켜지 않으므로 지금처럼 `mariadb`·`mailpit` 만** 다룬다(두 서비스 정의 무변경 — 설정 해시가 실행 중 컨테이너와 같음을 확인).

| 서비스 | 이미지 | 네트워크 | 호스트 포트 | 비고 |
|---|---|---|---|---|
| `fullstack-db-tls` | `mariadb:12.3`(openssl) | 없음 | — | 한 번 실행하고 끝남(`service_completed_successfully`). 이 기계에서 만든 일회용 CA 로 서버 인증서(SAN `DNS:fullstack-db`) 서명 → 볼륨 `taskflow-fullstack-db-tls`(서버 인증서·키 — DB 에만) / `taskflow-fullstack-db-ca`(CA 인증서 — api 에만). **CA 개인 키는 남기지 않는다**(서명 동안 tmpfs `/tmp` 에만). 쓸 만한 인증서(서명·이름·키 쌍·30일 넘게)가 있으면 재사용. 이미지의 `VOLUME /var/lib/mysql` 에 tmpfs 를 대 익명 볼륨이 생기지 않는다 |
| `fullstack-db` | `mariadb:12.3` | `fullstack-db`(internal) | 없음 | DB **`taskflow_fullstack`**·계정 `taskflow_fullstack`·볼륨 **`taskflow-fullstack-mariadb-data`** — 개발 `taskflow`(볼륨 `taskflow-mariadb-data`)·E2E `taskflow_e2e`(둘 다 개발 서버 안)와 서버째 분리. 정본 `taskflow.cnf` 를 같은 방식으로 마운트, TLS 는 명령행 `--ssl-cert`·`--ssl-key`·`--require-secure-transport=ON` 만(정본 무변경) |
| `api` | `taskflow-api:${TASKFLOW_IMAGE_TAG:-local}` | `fullstack-edge` · `fullstack-db` · `default`(mailpit) | **없음**(D-099) | `REQUIRED_IN_PRODUCTION` 13개 전부: `TASKFLOW_DB_SSL_MODE=verify-full`, `TASKFLOW_DB_SSL_CA=/run/taskflow-db-ca/ca.pem`, `TASKFLOW_TRUSTED_PROXIES=172.30.0.10/32`, 메일 `mailpit:1025`, `TASKFLOW_APP_BASE_URL=http://localhost:8088`, 첨부 볼륨 `taskflow-fullstack-attachments`. `read_only` + tmpfs `/tmp` + `cap_drop: ALL` + `no-new-privileges`, `mem_limit 1536m` |
| `web` | `taskflow-web:${TASKFLOW_IMAGE_TAG:-local}` | `fullstack-edge` 고정 **172.30.0.10** | `127.0.0.1:8088`(D-003·D-037) | `deploy/docker/web/nginx.conf` 그대로. `read_only` + tmpfs `/tmp` + `cap_drop: ALL` |

네트워크 `fullstack-edge` = `172.30.0.0/24`, 게이트웨이 `172.30.0.1`, 동적 대역 `172.30.0.128/25`(web 의 고정 주소는 그 밖이라 다른 컨테이너가 먼저 가져갈 수 없다). 비밀번호는 이 프로필 전용 **로컬 공개 값**(compose 에 고정 — `.env` 의 개발 값과 섞이지 않게). 운영 배포 정의가 아니다(P8-T17).

**명령** (저장소 루트 — main 체크아웃):
```bash
docker compose --profile fullstack up -d --wait --build      # 빌드 → TLS 준비 → DB(빈 볼륨이면 신규 설치) → api → web
curl -fsS http://localhost:8088/ >/dev/null && curl -fsS http://localhost:8088/api/v1/auth/csrf >/dev/null
# 풀스택 E2E (C-6 — 다른 E2E 와 동시에 돌리지 않는다): opt-in 파일을 덧붙여 api 를 E2E 실행 설정으로 다시 만든 뒤
docker compose -f docker-compose.yml -f deploy/docker/fullstack/compose.e2e.yml --profile fullstack up -d --wait --build
cd apps/web && E2E_BASE_URL=http://localhost:8088 npm run e2e
# 정리 — ⚠ `docker compose down` 금지(개발 mariadb·mailpit 컨테이너까지 지운다). 풀스택 것만:
docker compose --profile fullstack rm --stop --force -v web api fullstack-db fullstack-db-tls   # -v: 익명 볼륨도 지운다
docker network rm taskflow_fullstack-edge taskflow_fullstack-db
docker volume rm taskflow-fullstack-mariadb-data taskflow-fullstack-attachments taskflow-fullstack-db-tls taskflow-fullstack-db-ca  # 다음 기동을 신규 설치로(선택)
```
- ⚠ **git worktree 에서 돌릴 때**: 개발 `mariadb` 의 바인드 경로(`./deploy/docker/mariadb/conf.d`)가 worktree 경로로 풀려 설정 해시가 달라진다 → worktree 에서 그냥 `--profile fullstack up`(또는 기본 `up`) 하면 **개발 mariadb 컨테이너가 다시 만들어진다**. worktree 에서는 서비스 이름을 명시하고(`… up -d --wait fullstack-db api web` — mailpit·mariadb 는 의존이 아니라 건드리지 않는다), 기본 서비스 확인은 `docker compose -f <worktree>/docker-compose.yml --project-directory <main 체크아웃> config --hash '*'` 가 실행 중 컨테이너 라벨 `com.docker.compose.config-hash` 와 같은지 먼저 본다.
- **DB TLS(D-096)**: api 는 verify-full + 이 CA 만 믿는다(`serverSslCert`, `fallbackToSystemTrustStore=false`) — 그래서 개발 mariadb(자동 자체 서명 인증서)에는 TLS 단계에서 붙지 못한다(잘못 연결해도 개발 DB 에 쓰지 못하는 두 번째 벽). 인증서·키는 Docker 볼륨에만 있어 작업 트리·빌드 컨텍스트에 파일이 생기지 않는다(커밋될 수 없다). 확인: `docker compose exec fullstack-db … -e "SELECT @@ssl_cert, @@require_secure_transport"`, 앱 계정 평문 TCP → `ERROR 3159`, `information_schema.PROCESSLIST` 에서 api 세션의 호스트, `SHOW GLOBAL STATUS LIKE 'Ssl_%accepts'`. 다시 만들기: 내린 뒤 `docker volume rm taskflow-fullstack-db-tls taskflow-fullstack-db-ca`.
- **신뢰 프록시·클라이언트 IP(D-099)**: api 포트는 게시하지 않고(`docker compose port api 8090` → 바인딩 없음, 호스트 `curl 127.0.0.1:8090` 연결 거부) `TASKFLOW_TRUSTED_PROXIES` 는 nginx 의 `/32` 하나. 클라이언트가 보낸 `X-Forwarded-For`·`X-Real-IP`·`Forwarded` 는 nginx 가 덮어쓰거나 지워 효과가 없고, 신뢰 밖 피어가 api 에 직접 보낸 `X-Forwarded-For` 는 무시된다(감사 IP = 소켓 주소). ⚠ **알려진 한계(Docker Desktop)**: 호스트에서 8088 로 온 연결은 모두 edge 게이트웨이 `172.30.0.1` 로 nginx 에 닿는다 → api 가 보는 클라이언트 IP 가 하나(IP 기준 레이트 리밋 버킷 하나). 실제 클라이언트 IP 가 nginx 에 닿는지는 Linux 호스트(userland-proxy 끔)·운영 앞단에서 다시 본다(P8-T17·P8-T20).
- **레이트 리밋 opt-in**: 프로필 기본은 운영 한도(D-047 — login-ip 20회/10분, register-ip 10회/1시간 …). 위 게이트웨이 한계 때문에 E2E 한 번(가입 수십 명)은 운영 한도로 429 가 난다 — 그것이 운영 한도가 켜져 있다는 증거다. E2E 실행만 `deploy/docker/fullstack/compose.e2e.yml` 을 `-f` 로 덧붙여 `start-api.ts` 의 `E2E_RATE_LIMITS` 와 같은 7개 키(`TASKFLOW_RATELIMIT_{LOGINIP,LOGINACCOUNT,REGISTERIP,RESETIP,RESETACCOUNT,PASSWORDCHANGEACCOUNT,MEMBERADDACTOR}_LIMIT=100000`)와 `TASKFLOW_NOTIFICATION_DUEREMINDER_ENABLED=false`(D-074 — E2E 런처와 같은 실행 설정)를 준다. 두 파일의 값은 함께 바꾼다. 계속 쓸 거면 그 파일 없이 다시 `up` 해 운영 기본값으로 되돌린다(api 재생성 — 카운터도 비워진다).
- **운영 쿠키 `Secure` over `http://localhost`**: prod 는 세션·CSRF 쿠키가 항상 `Secure` 다. Chromium 과 Playwright 1.64.1 의 요청 컨텍스트(`isLocalHostname` — `localhost`·`*.localhost`·`127.x`·`[::1]`)는 `localhost` 를 안전한 오리진으로 보아 그 쿠키를 저장·전송하므로 이 모드가 성립한다. 다른 호스트 이름의 http 로는 로그인이 유지되지 않는다(그때는 HTTPS 앞단 — P8-T20/T21 후보).
- **개발 DB 오염 0 의 대체 증거**(`E2E_BASE_URL` 이면 `globalSetup`·`globalTeardown` 의 격리 확인이 건너뛰어진다 — D-058): 실행 ID 를 정해 주고(`E2E_RUN_ID=<소문자·숫자>`) ① 실행 전후로 개발 서버의 `taskflow`·`taskflow_e2e` 모든 기본 테이블의 `COUNT(*)` + 행 다이제스트(모든 열을 `|` 로 이은 SHA-256 — 숫자·시간·UUID 는 `CAST(… AS CHAR)`, 문자열·바이너리는 `HEX()`, NULL 은 `~`(그냥 이으면 NULL 열이 있는 행 전체가 NULL 이 되어 `BIT_XOR` 가 건너뛴다) — 의 앞 96비트를 32비트씩 `BIT_XOR` — 순서 무관, SELECT 만, 앱 계정. 인코딩은 backup-recovery §5 와 같고, 지금의 구현은 저장소 밖 팩토리 스크립트 `db_digest.py`(backup-recovery §4))를 비교해 같아야 하고, ② 이번 실행의 계정 수(`users.email` 이 `e2e-%@taskflow.test` 이고 `-<run>-`·`-<run>@` 포함 — `global-teardown.ts` 와 같은 조건)가 `taskflow`·`taskflow_e2e` 에서 0, `taskflow_fullstack` 에서 실행이 만든 수여야 한다. 잘못 연결되면(풀스택이 개발 DB·E2E DB 에 쓰면) ①의 다이제스트와 ②의 0 이 깨지고 `taskflow_fullstack` 이 0 이 된다. 개발 서버에 `taskflow_fullstack` 이 없고 풀스택 서버에 `taskflow`·`taskflow_e2e` 가 없는 것도 본다.
- **정리 증거**: 개발 `mariadb`·`mailpit` 의 컨테이너 id·`StartedAt` 이 전후 같고, 볼륨 `taskflow-mariadb-data` 가 있고, ①의 다이제스트가 같고, `docker volume ls -q -f dangling=true` 가 `up` 전과 정리 뒤 같다(새 익명 볼륨 0).
- **관찰만(후속 카드 입력)**: nginx `proxy_request_buffering` 기본 on — 본문을 미룬 요청 동안 api 의 :8090 연결 0(양성 대조 1) → 느린 본문(P8-S-02)은 nginx 가 잡고, api 포트는 호스트에서 닿지 않는다. nginx 자체 413(JSON 2 MiB 초과)·400(잘못된 요청 줄)은 `text/html`·보안 헤더 없음 = P8-S-06 그대로(nginx 카드). `proxy_buffer_size` 는 설정이 없어 기본 4k(P8-T06 응답 머리 상한의 근거 불변). `worker_processes auto` → Docker Desktop VM 의 CPU 수(10)만큼 worker.
- **검증 기록 (2026-11-08, P8-T15 worktree `jf/T-20261108-205807-ac3b` — 이미지 `taskflow-api:p8-t15`·`taskflow-web:p8-t15`, Docker Desktop 29.5.2 arm64·Compose 5.1.3)**:
  - 빌드 `docker compose --profile fullstack build api` 10 s · `… build web` 18 s(BuildKit 캐시, compileJava·bootJar·`npm run build` 실행). 이미지의 nginx.conf = 저장소 파일(sha256 같음), `nginx -t` 통과.
  - **신규 설치**(풀스택 볼륨·네트워크 없음): `up -d --wait` exit 0 **12 s** — TLS 준비 0.4 s(새 CA·서버 인증서) → DB 초기화(`Creating database taskflow_fullstack`)·healthy → api `<< Empty Schema >>` → V1~V9 `Successfully applied 9 migrations … v9`(0.115 s)·`Started … in 2.7 s` → web healthy. `flyway_schema_history` 9행 모두 `success=1`. `GET /` 200 `text/html`(SPA, `/projects` 도 200), `GET /api/v1/auth/csrf` 200 + `XSRF-TOKEN … Secure; SameSite=Lax`, `/api/v1/auth/me` 401 problem, `/actuator/health` 404. 기존 볼륨 재기동 11 s(`up to date. No migration necessary`, 인증서 재사용).
  - TLS: `@@ssl_cert=/run/taskflow-tls/server-cert.pem`, `@@require_secure_transport=1`, api 세션 10개(`taskflow_fullstack@172.21.0.3`)·`Ssl_accepts=12`, 앱 계정 평문 TCP `ERROR 3159`. 독립 클라이언트(`--ssl-verify-server-cert`, CA 볼륨) `-h fullstack-db` → TLSv1.3 `TLS_AES_256_GCM_SHA384`, IP 로 → `Hostname verification failed`. api 음성 기동: CA 를 시스템 묶음으로 → `PKIX path building failed`, 호스트를 IP 로 → `SSL hostname verification failed` — 둘 다 Tomcat 전에 exit 1.
  - 신뢰 프록시: `docker compose port api 8090` → `invalid IP:0`(바인딩 없음 — compose 의 표시), `PortBindings {}`, 호스트 `curl 127.0.0.1:8090` 연결 거부. 운영 한도로 nginx 경유 로그인 실패 401×20 → 21번째 429, 위조 `X-Forwarded-For`·`X-Real-IP`·`Forwarded` 를 붙인 22번째도 429. 감사 IP·nginx 로그 = `172.30.0.1`(게이트웨이를 적기 전에는 `.128`). api 컨테이너 안(127.0.0.1)에서 보낸 XFF `198.51.100.7` → 무시, 감사 IP 127.0.0.1.
  - **풀스택 E2E**(opt-in 덧붙인 `up` — api 와 그에 기대는 web 재생성, 6 s): 1회차 `E2E_RUN_ID=t15fs2227` **29 passed · 1 failed**(51.6 s) — E2E-04 의 `checkScreen(page, 'remove member dialog')` 가 axe `color-contrast` serious(`#c2c2c2 on #e5e5e5` 1.41:1 — 대화상자가 페이드 인 중인 색). 2회차 `t15fs2b` **30 passed**(ko 23 + en 7, 48.8 s, 재시도 0). ⚠ 1회차 실패 = 불안정 테스트: `checkScreen` 은 `document.getAnimations()` 가 끝나기를 기다리지만 Mantine `Transition` 이 시작 스타일을 둔 뒤 CSS 전환이 생기기 전 한 프레임은 못 잡는다(빌드 산출물이 빨라 드러남) → E2E 지원 코드 후속(P8-T12/T13 — `apps/web/e2e/**`). 화면 자체의 대비 결함이 아니다(같은 화면이 2회차·dev·preview 실행에서 통과).
  - **오염 0**: 각 회차 계정 47 — `taskflow_fullstack` 47 / `taskflow` 0 / `taskflow_e2e` 0. 개발 서버 `taskflow`(35 테이블 — users 130 · workspaces 142 · audit_logs 172 …)·`taskflow_e2e`(35 테이블) 다이제스트가 실행 전·두 회차 뒤·정리 뒤 모두 같다(`taskflow` 는 작업 시작 기준선과도 같다). 개발 서버에 `taskflow_fullstack` 없음, 풀스택 서버의 스키마 = `taskflow_fullstack` 뿐. 마감 알림 실행 로그 0줄. api ERROR 로그 0.
  - **정리**: `rm --stop --force` 4개·`docker network rm` 2개·`docker volume rm` 4개 모두 exit 0. ⚠ 그때는 `fullstack-db-tls` 에 tmpfs 가 없고 `rm` 에 `-v` 가 없어 **이 서비스가 create 될 때마다 익명 볼륨(`/var/lib/mysql`) 하나가 남았다**(이 카드에서 2개 — 2026-11-08 21:26:25·21:30:38 KST, 코드 리뷰 R1). 고친 뒤(tmpfs `/var/lib/mysql`·`/tmp` + `rm -v`) 다시 잰 기록은 아래 "정리 재검증". 개발 `taskflow-mariadb-1`(`069f396b…`)·`taskflow-mailpit-1`(`2b7ed433…`) id·`StartedAt`(2026-10-31) 그대로, `taskflow-mariadb-data` 있음. 기본 `docker compose up -d --wait`(main 디렉터리 기준, 해시 같음 확인 뒤) exit 0 — 재생성 없음.
  - 자원: api 376 MiB / 1.5 GiB, fullstack-db 152 MiB, web 10 MiB(E2E 뒤).
  - **정리 재검증**(2026-11-09, 리뷰 R1·R2 반영 뒤 — `fullstack-db-tls` 에 tmpfs `/var/lib/mysql`·`/tmp`, `rm --stop --force -v`): 빈 볼륨에서 `up -d --wait` → 정리(위 세 줄)를 두 번. `up` exit 0 **10 s·11 s**, 매번 새 CA·서버 인증서 → `Successfully applied 9 migrations … v9` → `flyway_schema_history` 9행 모두 `success=1` → api·web healthy, `GET /`·`/api/v1/auth/csrf` 200(쿠키 `Secure; SameSite=Lax`). `fullstack-db-tls` 의 마운트 = 이름 있는 볼륨 2개 + 바인드 1개 + tmpfs 2개(익명 볼륨 없음). TLS: `@@require_secure_transport=1`, api 세션 10개(`taskflow_fullstack@172.21.0.3`)·`Ssl_accepts=Ssl_finished_accepts`, 앱 계정 평문 TCP `ERROR 3159`, CA 볼륨을 쓴 독립 클라이언트(`--ssl-verify-server-cert`) TLSv1.3. api `PortBindings {}`·호스트 `curl 127.0.0.1:8090` exit 7, `TASKFLOW_TRUSTED_PROXIES=172.30.0.10/32`. 정리 `rm --stop --force -v` exit 0(2회차 — 1회차는 4개 Removed, 종료 코드 미기록)·`docker network rm` exit 0·`docker volume rm` 4개 exit 0. **`docker volume ls -q -f dangling=true` 가 `up` 전과 정리 뒤 같다(두 번 모두 새 항목 0)**, 전체 볼륨 목록도 작업 시작 기준선과 같다. 개발 `taskflow-mariadb-1`·`taskflow-mailpit-1` id·`StartedAt` 그대로. `db-tls-init.sh` 단독 시험(tmpfs 볼륨): 생성 → 재사용 → CA 바꿔치기면 재생성, 생성 중 TERM → exit 143·INT → exit 130(볼륨 그대로, `/tmp` 비어 있음), 볼륨에 쓰는 단계 중 TERM → 무시되고 완료(다음 실행이 재사용), IP·대문자·와일드카드 호스트 exit 64, 볼륨 없음 exit 65. cycle 1 이 남긴 익명 볼륨 2개(`b0fba58c…` 2026-11-08 21:26:25 KST, `b7e52614…` 21:30:38 KST)는 그대로 두었다 — 지울지는 사람이 정한다(`docker volume rm <id>`).
- **Queen main 재실행**(2026-11-09, main `832bd2a` — 위 **명령** 블록을 main 체크아웃에서 글자 그대로, D-101): `--profile fullstack up -d --wait --build` exit 0 · 13 s(`--wait` 는 끝나는 `fullstack-db-tls` 를 문제 삼지 않는다, 개발 mariadb·mailpit 재생성 없음) → 9 마이그레이션 성공·TLS 세션 10·평문 `ERROR 3159`·api 포트 바인딩 없음 → opt-in 없이 로그인 실패 401 × 20 → 21번째 429 → opt-in `up` exit 0 · 7 s(api·web 재생성) → `E2E_RUN_ID=queenfs5` **30 passed (47.4 s)** → 계정 `taskflow` 0 · `taskflow_e2e` 0 · `taskflow_fullstack` 47, 개발 서버 70 테이블 다이제스트 = 기준선 → api 를 시스템 CA 로 띄우면 exit 1(`PKIX path building failed`) → 정리 세 줄 모두 exit 0, 볼륨·dangling 목록 = 기준선(새 익명 볼륨 0), 개발 컨테이너 id·`StartedAt` 같음.
- **검증하지 않은 것**: Linux 호스트에서의 실제 클라이언트 IP, amd64 이미지, HTTPS 앞단, 운영 SMTP·운영 CA 교체 절차(옛+새 CA 이어 붙이기 — P8-T17), Firefox·WebKit(NFR-142).

#### 3.4.2 원격 Docker 샌드박스 — `E2E_SERVICES=sandbox` · `npm run sandbox:e2e` (D-137)

E2E 의 MariaDB·Mailpit 을 이 기계의 compose 프로젝트 `taskflow` 대신 **다른 Docker 호스트의 compose 프로젝트 `sbx-taskflow`** 에서 쓴다(이 기계에서 Docker Desktop 을 띄우지 않을 때). API(8091)·Vite(5174)·Playwright 는 지금처럼 이 기계에서 돈다. **`E2E_SERVICES` 가 없으면 아무것도 바뀌지 않는다** — compose 인자·API 환경·Mailpit 주소가 전과 같고, GitHub CI 의 e2e 잡(`docker compose up -d --wait` → `npm run e2e`)과 `docker-compose.yml` 은 그대로다.

| 변수 | 뜻 | 기본값 |
|---|---|---|
| `E2E_SERVICES` | 없음·빈 값·`local` = 로컬 compose 프로젝트 `taskflow`(지금 그대로) · `sandbox` = `sbx-taskflow` · 그 밖의 값은 거부 | 없음 |
| `E2E_SANDBOX_HOST` | 샌드박스 Docker 호스트의 이름 또는 IPv4 주소(이 기계에서 닿는 것). 글자·숫자·점·하이픈만(스킴·포트·경로·따옴표·공백 거부). **저장소 어디에도 적지 않는다** — 셸 환경이나 팩토리의 등록 명령에만 | — (sandbox 에서 필수) |
| `E2E_SANDBOX_DB_PORT` · `E2E_SANDBOX_SMTP_PORT` · `E2E_SANDBOX_MAILPIT_PORT` | 호스트에 게시하는 MariaDB·SMTP·Mailpit(웹·API) 포트 — **18000-18999 만**, 셋이 모두 달라야 한다(잘 알려진 서비스 포트(3306 등)와 흔한 앱 포트와 겹치지 않는 대역) | 18316 · 18125 · 18025 |

- **한 곳에서 결정**: `apps/web/e2e/support/e2e-services.ts` 가 환경을 {compose 프로젝트·파일, API 에 강제할 값, Mailpit 주소}로 바꾸고, 런처(`start-api.ts`)·`mail.ts`·`playwright.config.ts`(설정을 읽을 때 바로 — 잘못된 값이면 서버를 띄우기 전에 실패)·globalSetup/Teardown·`sandbox.ts` 가 모두 그것을 쓴다. 설정 오류는 jar 빌드 전 1초 안에 변수 이름과 함께 실패한다.
- **두 프로젝트만**: 모든 `docker compose` 는 `--project-name`·`--file` 을 명시하고(`COMPOSE_PROJECT_NAME` 무시) 허용 목록 가드(`taskflow` + 루트 `docker-compose.yml`, 또는 `sbx-taskflow` + `deploy/docker/e2e-sandbox/compose.yml`)를 거친다 — 그 호스트(다른 작업과 함께 쓰는 원격 Docker 데몬)의 다른 compose 프로젝트를 조회·exec·삭제할 길이 없다. 지우는 DB 는 여전히 `taskflow_e2e` 하나(TS + 컨테이너 sh 이중 가드 그대로).
- **sandbox 에서 런처가 더 하는 것**: API 에 `TASKFLOW_DB_HOST`·`TASKFLOW_DB_PORT`·`TASKFLOW_MAIL_HOST`·`TASKFLOW_MAIL_PORT` 를 환경 변수보다 우선해 샌드박스 값으로 강제(`SERVER_PORT` 와 같은 방식), `mariadb` 컨테이너에 라벨 `sandbox=claude` 가 없으면 거부. Mailpit 읽기는 `http://<E2E_SANDBOX_HOST>:<Mailpit 포트>` — 이와 다른 `E2E_MAILPIT_URL` 은 거부한다(메일을 보내는 곳과 읽는 곳이 같아야 한다).
- **서버 설정 확인(두 모드 모두)**: `taskflow_e2e` 를 다시 만든 뒤 같은 컨테이너에서 `@@character_set_server`·`@@collation_server`·`@@global.time_zone` 을 읽어 `utf8mb4 / utf8mb4_uca1400_ai_ci / +00:00`(D-035·D-007)이 아니면 API 를 띄우지 않는다. 출력: `[e2e-api] server settings checked (D-035, D-007): utf8mb4 / utf8mb4_uca1400_ai_ci / +00:00 in <프로젝트>/mariadb`.
- **샌드박스 정의**(`deploy/docker/e2e-sandbox/compose.yml`, `name: sbx-taskflow`): `mariadb`(컨테이너 `sbx-taskflow-mariadb`) — 원격 호스트에는 저장소 파일이 없어 바인드 마운트가 빈 디렉터리가 되므로, `mariadb:12.3` 에 정본 `deploy/docker/mariadb/conf.d/taskflow.cnf` 를 **COPY** 한 작은 이미지를 빌드한다(`build.dockerfile_inline`, 빌드 컨텍스트 `../mariadb` 가 이 기계에서 올라간다). DB 이름 `taskflow` 고정(마이그레이션되지 않는다 — teardown 의 "0 in taskflow" 가 이 서버에서 본다), 계정·비밀번호는 `docker-compose.yml` 과 같은 `TASKFLOW_DB_*` 변수와 공개 개발 기본값, 이름 있는 볼륨 `sbx-taskflow-mariadb-data`. `mailpit`(컨테이너 `sbx-taskflow-mailpit`, `axllent/mailpit:v1.32.0`, `MP_ALLOWED_HOSTS` = `E2E_SANDBOX_HOST`,localhost,127.0.0.1 — 없으면 원격 읽기가 403). 라벨 `sandbox=claude` 를 두 서비스·빌드 이미지·볼륨·네트워크에, 상한 mariadb `mem_limit 1g`·`cpus 1.0`, mailpit `256m`·`0.5`, `restart: "no"`, 바인드 마운트 없음.
- **수명**(apps/web 에서, docker CLI 의 현재 컨텍스트 — `DOCKER_CONTEXT` 또는 기본 — 가 그 호스트를 가리킬 때. 저장소는 컨텍스트 이름도 적지 않는다):
  ```bash
  E2E_SANDBOX_HOST=<Docker 호스트> npm run sandbox:e2e -- up       # 검사 → 메모리 예산 → up -d --wait --build (이미 떠 있으면 그대로)
  E2E_SANDBOX_HOST=<Docker 호스트> npm run sandbox:e2e -- status   # docker compose ps
  E2E_SERVICES=sandbox E2E_SANDBOX_HOST=<Docker 호스트> CI=1 npm run e2e   # 전체 E2E (팩토리 게이트의 integration_test 모양)
  E2E_SANDBOX_HOST=<Docker 호스트> npm run sandbox:e2e -- down     # down -v --rmi local — 컨테이너·볼륨·네트워크·빌드 이미지
  ```
  `up` 은 먼저 그 호스트에서 돌고 있는 `sandbox=claude` 컨테이너(이 샌드박스 제외)의 메모리 상한 합 + 이 샌드박스(1 GiB + 256 MiB)가 **4 GiB 이하**인지 보고, 상한 없는 라벨 컨테이너가 있으면 거부한다. 샌드박스는 실행 사이에 떠 있어도 된다(호스트가 재부팅되면 다시 `up`). 게이트는 샌드박스를 띄우지 않는다 — 없으면 런처가 `npm run sandbox:e2e -- up` 을 안내하며 실패한다. 스크립트 이름이 `test`·`e2e` 로 시작하지 않아 시험 실행 수 제한에 세지 않는다.
- **격리 확인이 여기서 증명하는 것**: globalSetup 은 웹 5174 → API 8091 → **샌드박스 서버의** `taskflow_e2e` 에 탐침 계정이 있는지(`isolation checked (D-058) … in sandbox sbx-taskflow/mariadb`), globalTeardown 은 이번 실행의 계정이 **그 서버의** 마이그레이션되지 않은 `taskflow` 에 0 건인지(`… 0 in taskflow (sandbox sbx-taskflow/mariadb)`) 본다. 이 기계의 개발 DB 는 sandbox 실행에서 쓰이지도 읽히지도 않는다.
- **노출**: 샌드박스 포트는 그 호스트의 모든 인터페이스에 열린다(다른 기계의 API·Playwright 가 닿아야 하므로) — 공개 개발 비밀번호의 MariaDB 와 인증 없는 Mailpit(시험 계정의 재설정 링크)이 같은 LAN 에서 보인다. 버리는 시험 데이터만 담고, 비밀번호는 `up`·실행 때 같은 `TASKFLOW_DB_*` 로 바꿀 수 있으며, 쓰지 않을 때는 `down` 한다. **DB root 는 컨테이너 안에서만 붙는다**(`MARIADB_ROOT_HOST: localhost` — 이미지 기본값 `%` 이면 공개 기본 비밀번호로 LAN 어디서나 root 였다; 런처의 초기화는 `docker compose exec` 로 컨테이너 안 소켓을 쓰므로 그대로 된다. 빈 볼륨에서 처음 초기화할 때만 적용되므로 바꾼 뒤에는 `down`·`up`). 샌드박스가 떠 있는 동안 LAN 에서 닿는 것은 앱 계정(`TASKFLOW_DB_USERNAME`, 공개 비밀번호 — `taskflow`·`taskflow_e2e` 권한)과 인증 없는 Mailpit 뿐이고, 둘 다 버리는 시험 데이터만 본다.
- ⚠ **기본 docker 컨텍스트가 원격 호스트인 기계에서 루트의 `docker compose up` 을 하지 않는다**: 프로젝트 `taskflow` 가 그 호스트에 생기는데, `./deploy/docker/mariadb/conf.d` 바인드가 빈 디렉터리가 되고(서버 설정 없음 — 위 확인이 실패시킨다) 포트는 그 호스트의 127.0.0.1 에만 열려 이 기계에서 닿지 않는다. 그런 기계에서는 sandbox 모드를 쓴다. 같은 기계에서 `E2E_SERVICES` 없이 `npm run e2e` 를 해도 그 원격 호스트의 compose 프로젝트 `taskflow` 를 향한다(런처의 `docker compose --project-name taskflow` — 허용 목록은 이름만 본다) — 그래서 **그 호스트에서는 다른 프로젝트를 `taskflow` 라는 이름으로 돌리지 않는다**.
- **검증 기록(2026-12-13, worktree `T-20261213-111850-1478` — 개발 실행)**: `tests/e2e-support/e2e-services.test.ts` 50(주기 1 의 47 + 주기 2 의 3 — compose 파일의 `MARIADB_ROOT_HOST` 는 `localhost` 하나, `sandbox:e2e` 의 해석은 늘 sandbox 이고 `E2E_MAILPIT_URL` 을 보지 않음; 기본·`local`·빈 값 = 지금 값, sandbox 파생 값, 거부 — 알 수 없는 모드·호스트 없음·공백/슬래시/콜론/따옴표 호스트·포트 8083/3306/17999/19000·같은 포트·다른 `E2E_MAILPIT_URL`, 프로젝트 가드 `taskflow-prod`·`TASKFLOW`·`sbx-taskflow `·`sbx-taskflow2` 거부, 서버 설정 비교, 메모리 예산, compose 파일의 포트 기본값·상한 = 모듈 상수). `docker compose -p sbx-taskflow -f deploy/docker/e2e-sandbox/compose.yml config`(가짜 호스트) 통과, 호스트 없이 exit 1. 런처·명령의 설정 거부는 0.2 초 안, jar 빌드 전. 첫 원격 `up` 은 메모리 예산에서 거부(이미 떠 있던 다른 `sandbox=claude` 컨테이너의 상한 합 + 1.25 GiB > 4 GiB — 아무것도 만들지 않음). 그것들이 내려간 뒤 `up`(원격 BuildKit 빌드)·`status`·`down`(sbx-taskflow 의 컨테이너·볼륨·이미지·네트워크 0)·다시 `up` 모두 exit 0, 컨테이너는 healthy·18xxx 포트만·상한 있음. **샌드박스 E2E 전체 `CI=1` 153 통과(7.2 분, 실패·불안정 0 = `--list` 153)** — 런처 서버 설정 확인 줄, `isolation checked (D-058) … in sandbox sbx-taskflow/mariadb`, `212 accounts in taskflow_e2e, 0 in taskflow`. 다른 compose 프로젝트의 컨테이너·볼륨은 전후 같다(컨테이너 id·시작 시각·볼륨). **주기 2**(root 를 컨테이너 안으로 한정): 바꾸기 전 root 는 `%`·`localhost`; `down`·`up` 뒤 `root localhost` 하나, 다른 기계에서 맞는 비밀번호의 root 로그인은 `1045 Access denied`(앱 계정은 같은 탐침으로 인증됨), healthcheck·런처 초기화 그대로, 샌드박스 E2E 는 E2E-01 만 6/6(재설정 메일 읽기 포함). 다른 compose 프로젝트의 컨테이너·볼륨은 여전히 그대로.

### 3.5 프런트 단위·컴포넌트 환경

현재 실제 구조 (P0-T08 시점 확인함):
- Vitest 5 + jsdom. `vite.config.ts` 의 Vitest 설정: `environment: 'jsdom'`, `setupFiles: ['./tests/setup.ts']`, **`include: ['tests/**/*.test.{ts,tsx}']`**, `restoreMocks: true`.
- 테스트는 **`apps/web/tests/**`** 아래에만 있다 (P0-T08 시점 확인함): `tests/app/` (`routes.test.tsx`, `query-client.test.ts`, `chunk-reload.test.ts`, `test-location.test.ts`), `tests/api/` (`client.test.ts`), `tests/i18n/` (`keys.test.ts`, `language.test.tsx`), `tests/forms/` (`zod-resolver.test.ts`), 공용 `tests/setup.ts`·`tests/test-utils.tsx`.
- 명령: `cd apps/web && npm run lint` · `npm run typecheck` · `npm run test` · `npm run build` · `npm run e2e` — `lint`·`typecheck`·`test`·`build`·`dev` 는 `pre` 스크립트가 `gen:api` (계약 → `src/api/generated/schema.d.ts`) 를 먼저 돌린다. `e2e` 는 `pre` 스크립트가 없지만 `webServer` 의 `npm run dev` 가 `predev` 로 생성한다.

규칙:
- `src/**` 옆에 둔 테스트는 수집되지 않는다 (include 가 `tests/**` 뿐) — 새 테스트는 반드시 `tests/` 아래에 둔다. `tests/app/test-location.test.ts` 가 `src/` 안의 `*.test`·`*.spec` 파일을 찾으면 실패하므로 조용히 빠지는 일은 없다 (G-02 적용됨).
- `e2e/**` 는 Vitest 가 수집하지 않는다 (Vitest 기본 패턴은 `*.spec.ts` 도 집어 가지만 현재 include 가 막는다). E2E 코드의 타입 검사는 `tsconfig.node.json` 이 `e2e` 를 포함해 `npm run typecheck` 범위에 들어간다.
- Mantine 이 jsdom 에서 요구하는 `matchMedia`·`ResizeObserver`·`scrollIntoView`·`getComputedStyle` 대체는 `tests/setup.ts` 에 있다.
- 쿼리는 `getByRole`·`getByLabelText` 우선 — 접근성 이름이 곧 테스트의 계약이다. 사용자 동작은 `user-event` 로 (키보드 포함).
- 알려진 함정: 거절 (rejected promise) 경로 테스트에서 unhandled rejection 이 보이면 목 초기화 (`beforeEach` 의 `mockReset()`, 설정의 `restoreMocks`) 부터 의심한다 — Forge 에서 실제로 밟았다. 우회했다면 이유를 테스트 파일 주석에 남긴다.

## 4. 명명 규칙과 위치

### 4.1 백엔드 (`apps/api/src/test/java/com/taskflow/…`)

| 종류 | 패키지 | 클래스 이름 | 실행 기반 | 작성 소유 |
|---|---|---|---|---|
| 단위 | 대상과 같은 패키지 `<module>.domain…`, `<module>.application…` | `<대상>Test` | 없음 | 모듈 작업자 |
| 모듈 통합 | `com.taskflow.<module>` | `<기능>IntegrationTest` | `support.IntegrationTest` | backend-engineer |
| 실제 HTTP 통합 | `com.taskflow.<module>` | `<기능>HttpIntegrationTest` | `HttpIntegrationTestBase` | backend-engineer |
| 보안 부정 | `com.taskflow.security` | `<리소스>AccessSecurityTest`, `CsrfProtectionSecurityTest` 등 | `support.IntegrationTest` | security-reviewer |
| 마이그레이션 | `com.taskflow.migration` | `<범위>MigrationTest` | 컨테이너 안 새 DB | database-engineer |
| 아키텍처 | `com.taskflow.architecture` | **`ArchitectureRulesTest`** 하나 (D-047 — 규칙 번호 AR-01 ~ AR-15 는 ADR-002, §9) — 구현됨 (P1-T06, `@ArchTest` 19개) | 없음 | backend-engineer (P1-T01·P1-T06) |
| 계약 | `com.taskflow.contract` | 구현됨: `ContractDriftTest` (게이트 ①②④), `ContractDriftGateTest` (판정 로직), `ContractSecurityCrossCheckTest` (P-18 — P1-T06), `ProblemContractConformanceTest` (Problem 응답 ⊆ 계약 스키마 — P1-T06), 지원 `OpenApiContract`·`ImplementedEndpoints`·`ProblemContract`. 추가 예정: `<검사>ContractTest` (§7) | `IntegrationTest` | backend-engineer, 규칙은 §7 |
| 성능 | `com.taskflow.performance` | `<대상>PerformanceTest` + `@Tag("performance")` — 있음: `BoardTimelinePerformanceTest`, `DependencyAddPerformanceTest` (P5-T07) | `performance.PerformanceTestBase` (`support.IntegrationTest` 상속 + RANDOM_PORT — 측정은 JDK `HttpClient` 의 `HttpBrowser`, 시드는 `PerformanceSeed`, 기록은 `PerformanceReport`) | qa-engineer (Phase 5·7) |
| 테스트 지원 | `com.taskflow.support` | 있음: `IntegrationTest`, `MariaDbTestContainer`, `TestcontainersConfiguration`, `web.SpaCsrf`, `web.TestSupportController` (`test-support` 프로필 전용 — §2.3), `api.TestApi`(계약 응답 검증·오류 코드 관측 — P2-T01), `contract.ContractValidator`, `mail.RecordingEmailSender`, `FailureTrigger`(E-17 — 그 테스트의 고유 ID 에만 반응하는 `SIGNAL SQLSTATE '45000'` 트리거와 카나리 메시지, 닫으면 트리거 삭제, 500 본문 비노출 단언 V-09 — P3-FIX-B2), `SqlStatementCounter`(E-19 — 측정 스레드가 실행한 SQL 문장을 세는 `DataSource` 래퍼, 공용 구성 `IntegrationTestBoundaries` 가 등록 (E-7), 자기 검증 `SqlStatementCounterTest` — P3-FIX-B2), `LockWaits`(결정적 동시성 테스트의 잠금 대기 관찰 — `information_schema.INNODB_TRX` 의 LOCK WAIT 수, 조회 간격 200ms (InnoDB 캐시 100ms 보다 길게) — P3-FIX-B1, D-059) (`SessionProbeFilter` 는 P2-T01 에서 삭제). 예정: `HttpIntegrationTestBase`, `Fixtures`, `ProblemAssertions`, `TestClocks` | — | backend-engineer, qa 기여 |

- 운영 코드용 ArchUnit 규칙은 테스트 클래스를 가져오지 않는다 (`ImportOption.DoNotIncludeTests`) — 모듈 루트 패키지에 있는 통합 테스트가 계층 규칙에 걸리지 않게.
- 메서드 이름은 영어 camelCase 문장: `returns404WhenRequesterBelongsToAnotherWorkspace`, `rejectsDuplicateParticipantIds`, `keepsCompletedAtNullWhenMovedToCancelled`. `@DisplayName` 은 선택 (쓰면 한국어 문장도 가능).
- `ProblemAssertions` 하나로 오류 응답 전체를 단언한다: `status`, `code` (계약 `ErrorCode`), `type = urn:taskflow:problem:<code 의 소문자 kebab>` (D-010, 계약 예시 `urn:taskflow:problem:validation-failed`), `traceId` 존재, `currentVersion` 은 `VERSION_CONFLICT` 일 때만 값이 있고 그 외에는 `null` (필드는 항상 존재), `fieldErrors[].code` 는 계약 `FieldErrorCode`, 스택·예외 클래스·SQL 문자열 없음.
- 추적 태그 (P-12, D-045 수락): 시나리오를 덮는 테스트에 `@Tag("TS-04")` 와 그 시나리오의 AC 태그 `@Tag("AC-142")` 를 함께 단다 (AC 는 `acceptance-criteria.md` 의 ID — §5.1·§16.3). JUnit 태그는 공백과 `,` `(` `)` `&` `|` `!` 만 금지하므로 `TS-04`·`AC-142` 형식은 허용된다.

### 4.2 프런트 (`apps/web/…`) — 실제 구조 기준

| 종류 | 위치 | 이름 |
|---|---|---|
| 앱 골격 (라우팅·QueryClient·청크 재로딩·레이아웃·테스트 위치 가드) | `tests/app/` | `<주제>.test.ts(x)` — 있음: `routes.test.tsx`, `query-client.test.ts`, `chunk-reload.test.ts`, `test-location.test.ts` (G-02) |
| API 클라이언트·CSRF·오류 변환 (`src/api/**`) | `tests/api/` | 있음: `client.test.ts`. 오류 코드 → 메시지 소진은 `tests/i18n/error-messages.test.ts` |
| i18n (`src/i18n/**`) | `tests/i18n/` | 있음: `keys.test.ts`, `language.test.tsx` |
| 폼 검증 (RHF + Zod) | `tests/forms/` | 있음: `zod-resolver.test.ts` |
| 공용 컴포넌트 (`src/components/**`) | `tests/components/` | `<Component>.test.tsx` |
| 화면 (`src/pages/<page>/**`) | `tests/pages/<page>/` | `<Page>.test.tsx` |
| 기능 (`src/features/<feature>/**`, D-008 — 생기면) | `tests/features/<feature>/` | `<대상>.test.ts(x)` |
| 순수 유틸 (`src/lib/**`) | `tests/lib/` | `<대상>.test.ts` (예: 진행률 표시 포맷·날짜 포맷) |
| 공용 도구 | `tests/setup.ts` (전역 설정), `tests/test-utils.tsx` (렌더·가짜 `fetch`·QueryClient 헬퍼) | — |
| E2E | `e2e/` | 있음: `smoke.spec.ts` (= E2E-00). 필수 흐름은 `e2e-NN-<흐름-kebab>.spec.ts` (예: `e2e-07-kanban-status-change.spec.ts`) — 있음 01~12 (2026-11-07, E2E-11 = `e2e-11-overdue-dashboard.spec.ts` — P7-T04). 필수 13 밖: `e2e-isolation.spec.ts` (D-058·D-076 가드, 브라우저 없음), `e2e-notifications.spec.ts` (SCR-16 알림 흐름 — Phase 6) |
| E2E 지원 | `e2e/support/` | `api.ts`, `fixtures.ts`, `i18n.ts`, `ui.ts`, `files.ts` (첨부용 실제 바이트 · 위키 붙여넣기 클립보드 `excelClipboard` 와 Excel 이 쓰는 모양(모든 칸 `<td>`)의 `excelClipboardAsExcelWritesIt` — D-136), `mail.ts`, `start-api.ts` (E2E API 런처), `run-preview.ts`, `global-setup.ts`, `global-teardown.ts` |
| 대량 렌더 기록 (게이트 아님 — §13.8.1) | `e2e/render/` | `large-render.render.ts` (기록 두 개 — 보드·간트·댓글 (P7-T04), WBS 트리그리드·요약 간트 (WBS-13); `*.render.ts` 라 기본 `npm run e2e` 가 모으지 않는다), `playwright.render.config.ts` (Chromium 1·워커 1, `E2E_BASE_URL` 필수), `run-render.ts` (`npm run e2e:render` — preview 실행기 + 끝난 뒤 `taskflow_e2e` 재생성) |
| README GIF 기록 (게이트 아님 — §13.8.2, D-135) | `e2e/readme/` | `readme.capture.ts` (GIF 14 개 — 장면마다 테스트 하나, 이름 `NN-…` 이라 `npm run readme:gifs -- -g "NN-"` 로 하나만 다시; 장면 12 는 FU-01 부터 머리 행 켜기를 누르지 않는다 — 붙여넣은 새 표가 이미 머리 행, D-136; `*.capture.ts` 라 기본 `npm run e2e` 가 모으지 않는다), `playwright.readme.config.ts` (Chromium 1·워커 1·재시도 0, 1280×800·DSF 1), `run-readme.ts` (`npm run readme:gifs` — preview 실행기 + 끝난 뒤 `taskflow_e2e` 재생성), `gif.ts` (Node 내장 모듈만 쓰는 GIF89a 인코더), `recorder.ts` (CDP 스크린캐스트 → GIF), `cursor.ts` (캡처 전용 커서·키 배지), `seed.ts` (가상의 데모 데이터), `gif-still.ts` (GIF 한 프레임을 PNG 로 — 눈으로 확인용) |
| README GIF 인코더 단위 테스트 | `tests/e2e-readme/` | `gif.test.ts` (vitest 10 — 테스트 안의 독립 디코더로 픽셀·잘라 낸 영역·투명 픽셀 수·지연·반복·LZW clear·코드 크기 경계의 END 폭·PNG 필터 확인; 기본 `npm run test` 에 들어간다) |

- 규칙: `tests/` 아래 폴더 이름은 대상이 있는 `src/` 최상위 폴더 이름을 따르고, 여러 곳에 걸친 관심사 (`forms`, i18n 정합) 는 주제 이름을 쓴다.
- 테스트 제목은 영어 (D-034: 코드는 영어) 로 쓰고 ID 로 시작하며 태그를 단다: `test('E2E-07 moves a card to Done and keeps it after reload', { tag: ['@E2E-07', '@en'] }, …)`.

## 5. 시나리오 카탈로그

### 5.1 필수 테스트 시나리오 TS-01 ~ TS-15 (원본 §12 "필수 테스트 시나리오")

AC 는 `acceptance-criteria.md` 에서 그 시나리오를 "**필수 시나리오 #n**" 으로 태그한 AC 다 — 굵은 글씨 태그가 대표, 괄호 안은 "(… 보조)" 태그이거나 이 문서가 함께 검증하는 AC. 대조 방법·결과는 §16.3.

| ID | 시나리오 (원본 번호) | 계층 | 모듈 | 시작 → 완결 Phase | 관련 결정·요구 | AC | 주 작성 |
|---|---|---|---|---|---|---|---|
| TS-01 | 다른 워크스페이스 사용자는 프로젝트·Task 를 읽거나 수정할 수 없다 (§12-1) | 통합(보안) · E2E | workspace, project, task | 2 → 3 | D-010, D-013 · FR-341, FR-342 | AC-341 (AC-010, AC-028, AC-342) | security-reviewer · qa (E2E) |
| TS-02 | 주 담당자는 한 명만 (§12-2) | 단위 · 통합 · 마이그레이션 | task | 3 → 3 | D-019, D-020 · FR-181, FR-182 | AC-181 (AC-182) | backend · database |
| TS-03 | 참여자 목록 중복 방지 (§12-3) | 단위 · 통합 · 마이그레이션 | task | 3 → 3 | D-009, D-019, D-020, D-047 (상한 50) · FR-183 ~ FR-185 | AC-183 (AC-184) | backend · database |
| TS-04 | 프로젝트에 속하지 않은 상태를 Task 에 지정 불가 (§12-4) | 통합 · 마이그레이션 | task, workflow | 3 → 5 | D-015, D-019, D-048 A-07 (보관 경쟁) · FR-143 | AC-142 (AC-143) | backend · database |
| TS-05 | 다른 프로젝트의 사용자 정의 필드 사용 불가 (§12-5) | 통합 · 마이그레이션 | customfield, task | 4 → 4 | D-019, D-021 · FR-168 | AC-167 | backend · database |
| TS-06 | 필수 사용자 정의 필드 누락 시 저장 거부 (§12-6) | 단위 · 통합 · RTL | customfield, task, web | 4 → 4 | D-021 · FR-169, FR-171 | AC-170 (AC-171) | backend · frontend |
| TS-07 | 완료와 취소 상태 구분 (§12-7) | 단위 · 통합 · RTL | workflow, task, dashboard, web | 3 → 7 | D-015, 계약 `TaskCounts.progress` · FR-144, FR-243, FR-261 | AC-144 (AC-243, AC-262) | backend · frontend |
| TS-08 | Task 의존성 순환 참조 차단 (§12-8) | 단위 · 통합 (동시성) | task | 5 → 5 | D-022 · FR-105, NFR-042 | AC-106 (AC-107) | backend |
| TS-09 | 오래된 버전으로 수정하면 충돌 (§12-9) | 통합 · 계약 · RTL | D-009 대상 전 모듈, web | 2 → 6 | D-009, D-010, D-041 C-01 (version 대상 확대) · FR-344, FR-345, NFR-041 | AC-345 (AC-014, AC-016, AC-346, AC-349) | backend · frontend |
| TS-10 | 권한 없는 사용자의 파일 미리보기·다운로드 차단 (§12-10) | 통합(보안) · E2E | attachment | 6 → 6 | D-013, D-025, D-044 · FR-225 ~ FR-228 | AC-227 (AC-232) | security-reviewer · qa |
| TS-11 | 댓글·대댓글의 작성자와 부모 관계 정확 (§12-11) | 단위 · 통합 · 마이그레이션 · RTL | collaboration, web | 6 → 6 | D-013, D-024, D-046, D-048 A-01·A-17 · FR-201 ~ FR-206 | AC-202 (AC-201) | backend · database · frontend |
| TS-12 | 보관된 Task 처리 정책 일관 (§12-12) | 단위 · 통합 (계약에서 생성한 파라미터 표) | task (+ 모든 쓰기 모듈) | 3 → 7 | D-009, D-018, D-039 (보관 권한 MEMBER 이상), D-046 · FR-048 ~ FR-051, FR-029 | AC-049, AC-052 (AC-048, AC-050, AC-051) | backend |
| TS-13 | 사용자 정의 필드 유형과 실제 값 일치 (§12-13) | 단위 · 통합 · 마이그레이션 · RTL | customfield, web | 4 → 4 | D-019, D-021, D-021b, D-048 A-19 · FR-164, FR-168, FR-171, NFR-027 | AC-168 (AC-169) | backend · database · frontend |
| TS-14 | 대시보드가 접근 불가 프로젝트 데이터를 노출하지 않음 (§12-14) | 통합(보안) · E2E | dashboard, notification | 7 → 7 | D-013, D-015, D-018, D-046 (알림 조회 제외) · FR-244, FR-285 | AC-244 (AC-245) | security-reviewer · backend · qa |
| TS-15 | 한국어·영어 모두에서 주요 업무 흐름 작동 (§12-15) | 프런트 단위 · 통합 · E2E | web (i18n), workflow, identity | 1 → 8 | D-015, D-028, ADR-007 · FR-321 ~ FR-328 | AC-324 (AC-321, AC-327, AC-328) | frontend · qa |

Phase 분포 — 시작: P1 1개 (TS-15) · P2 2개 (TS-01·09) · P3 5개 (TS-02·03·04·07·12) · P4 3개 (TS-05·06·13) · P5 1개 (TS-08) · P6 2개 (TS-10·11) · P7 1개 (TS-14). 완결: P3 3 · P4 3 · P5 2 · P6 3 · P7 3 · P8 1. (TS-09 는 `updateWorkspace` 가 Phase 2 라 거기서 시작한다.)

### 5.2 TS 상세 — 계약 오퍼레이션·예정 테스트·핵심 단언

패키지 접두사 `com.taskflow.` 는 생략한다. 모든 부정 단언은 §6.1 의 공통 규칙 (대조군·부작용 없음·코드까지 단언) 을 따른다. 오류 코드는 계약 `ErrorCode` 이름 그대로다.

#### TS-01 — 다른 워크스페이스 사용자의 읽기·수정 차단
- 오퍼레이션: `getProject`·`updateProject`·`getTask`·`updateTask`·`archiveTask`·`replaceTaskParticipants`·`listProjects`·`listTasks` (+ §6 의 모든 프로젝트 범위 오퍼레이션)
- 예정: `security.WorkspaceAccessSecurityTest` (P2), `security.ProjectAccessSecurityTest`·`security.TaskAccessSecurityTest` (P3), E2E-12
- 핵심 단언
  - 다른 워크스페이스 사용자의 읽기·쓰기 → 모두 **404 `RESOURCE_NOT_FOUND`** (403 아님 — 존재 은닉, D-010, 계약 `NotFound`).
  - 그 404 본문 = 존재하지 않는 무작위 UUID 요청의 404 본문 (`traceId`·`instance` 제외, NFR-002).
  - 거부 뒤 소유자가 다시 읽으면 `version`·필드 불변, 활동 이력·알림 증가 없음.
  - 목록 (`listProjects`, `listTasks`, 검색 `q`) 의 `items` 와 `totalElements` 에 다른 워크스페이스 항목 0. `listProjects?workspaceId=<다른 워크스페이스>` → 404 `RESOURCE_NOT_FOUND`.
  - 대조군: 같은 요청을 대상 프로젝트 MEMBER·MANAGER 가 보내면 2xx.

#### TS-02 — 주 담당자는 한 명
- 오퍼레이션: `createTask`·`updateTask` (`assigneeId`), `updateProjectMember` (VIEWER 강등 시 배정 해제), `listProjectMembers` (후보)
- 예정: `task.domain.TaskAssigneeTest`, `task.TaskAssigneeIntegrationTest`, `migration.TaskConstraintMigrationTest`
- 핵심 단언
  - 담당자 A 지정 뒤 B 지정 → 응답과 재조회 모두 담당자 = B 하나, 활동 이력에 A → B. `null` = 배정 해제.
  - `assigneeId` 에 배열 등 단일 UUID·`null` 이 아닌 값 → 400 `VALIDATION_FAILED` (`fieldErrors[0].field = assigneeId`, `code = INVALID_FORMAT`).
  - VIEWER, 프로젝트 비구성원, **암묵적 MANAGER (구성원 행이 없는 워크스페이스 OWNER/ADMIN)**, 존재하지 않는 사용자를 담당자로 → 모두 422 `ASSIGNEE_NOT_ALLOWED` (계약 — 담당자는 명시적 MANAGER/MEMBER 구성원만). 네 경우의 본문 구조가 같다 (존재 여부를 구분해 드러내지 않는다).
  - 담당자 지정이 참여자를 자동으로 추가하지 않는다 (FR-185). MEMBER 를 VIEWER 로 강등하면 그 사람의 담당이 같은 트랜잭션에서 해제된다 (`updateProjectMember`) — **보관된 Task 포함**, 해제된 Task 마다 `version` 증가·활동 이력 `UPDATED`(field `ASSIGNEE`) + `cause = ROLE_CHANGED`, `actor` = 강등한 MANAGER (D-044).
  - 활동 이력 `cause` 는 NOT NULL 6종 enum 이다 (D-048 A-02): 사용자가 직접 바꾼 담당자 변경은 `cause = USER`. 조회 API (`listTaskActivities`) 는 Phase 6 이므로 Phase 3 에서는 `task_activities` 행을 SQL 로 확인한다.
  - DB: `tasks(project_id, assignee_id) → project_members` 복합 FK 가 비구성원 담당자 INSERT 를 거부한다 (오류에 기대한 제약 이름이 있는지까지 확인).

#### TS-03 — 참여자 중복 방지
- 오퍼레이션: `replaceTaskParticipants`, `createTask` (`participantIds`)
- 예정: `task.domain.TaskParticipantsTest`, `task.TaskParticipantsIntegrationTest`, `migration.TaskConstraintMigrationTest`
- 핵심 단언
  - 본문 `participantIds: [u1, u1]` → 400 `VALIDATION_FAILED` (`fieldErrors[].field = participantIds[1]`, `code = DUPLICATE`), 참여자 행 변화 없음.
  - **상한 50명** (계약 `maxItems: 50`, D-047 — 요구사항의 100 은 폐기): 서로 다른 구성원 50명 → 200 (경계 허용), 51명 → 400 `VALIDATION_FAILED` (`field = participantIds`, `TOO_LONG`), 행 변화 없음. `createTask` 의 `participantIds` 도 같은 경계.
  - 같은 목록으로 두 번 PUT (각각 최신 `version`) → 둘 다 200, 집합 동일 (전체 교체·멱등), 행 수 = 고유 사용자 수. 빈 배열 → 전부 제거.
  - 비구성원 참여자 → 422 `PARTICIPANT_NOT_ALLOWED` (역할은 무관 — VIEWER 도 참여자 가능).
  - 참여자로 등록된 VIEWER 의 Task 수정 → 403 `ACCESS_DENIED` (참여는 권한을 주지 않는다). 프로젝트에서 제거되면 참여 행이 사라지고 그 Task 는 404.
  - 오래된 `version` → 409 `VERSION_CONFLICT`. 보관된 Task → 409 `TASK_ARCHIVED`.
  - 같은 참여자 동시 추가 경쟁 → 500 없이 정의된 결과 (NFR-043).
  - DB: PK `(task_id, user_id)` 가 중복 INSERT 를 거부한다.

#### TS-04 — 프로젝트에 속하지 않은 상태 지정 불가
- 오퍼레이션: `createTask`·`updateTask` (P3), `changeTaskStatus` (P5), `archiveWorkflowStatus` (대체 상태)·`replaceWorkflowTransitions` (P4)
- 구현됨 (P3·P4 — 테스트 소스를 열어 시나리오 확인, 2026-10-31):
  - 지정 (`createTask`·`updateTask`): `task.TaskCreateIntegrationTest#theStatusMustBeAnActiveStatusOfThisProject`·`task.TaskUpdateIntegrationTest#theStatusMustBeAnActiveStatusOfThisProject` (다른 프로젝트·없음·보관됨 → 422 `INVALID_STATUS`, Task 불변 — P3 라 보관 상태를 원시 SQL 로 만든다: DI-4 정리 후보), `security.TaskAccessSecurityTest#foreignReferencesFailExactlyLikeMissingOnes` (다른 프로젝트·다른 워크스페이스의 `statusId` → 없는 ID 와 같은 본문), `workflow.WorkflowStatusArchiveIntegrationTest#archivedStatusesCannotBeAssignedToTasks` (API 로 보관한 상태 지정 → 422, 없는 상태와 같은 본문).
  - 대체 상태·전환 규칙 (P4): `workflow.WorkflowStatusArchiveIntegrationTest#theReplacementMustBeAnotherActiveStatusOfTheSameProject` (없음·다른 프로젝트·보관됨 422 같은 본문, 자기 자신 400 `replacementStatusId`), `workflow.WorkflowTransitionIntegrationTest#transitionsMustConnectActiveStatusesOfThisProject`, `security.WorkflowStatusAccessSecurityTest#foreignStatusReferencesFailExactlyLikeMissingOnes`.
  - 보관 ↔ 지정 경쟁 (P4): `workflow.StatusArchiveRaceIntegrationTest` — ① 결정적 `creatingATaskOnAStatusBeingArchivedWaitsForTheStatusRowThenFails`·`changingATaskToAStatusBeingArchivedWaitsForTheStatusRowThenFails`·`restoringATaskWhoseStatusIsBeingArchivedWaitsThenMovesItToTheDefaultStatus`, ② 경쟁 (ⓐ 생성·ⓑ 상태 변경·ⓒ 복원으로 나눠 각 20회) `archivingAStatusWhileTasksAreCreatedOnItNeverLeavesAnActiveTaskOnIt`·`archivingAStatusWhileTasksMoveOntoItNeverLeavesAnActiveTaskOnIt`·`archivingAStatusWhileArchivedTasksOnItAreRestoredNeverLeavesAnActiveTaskOnIt`, D-059 회귀 `taskWritesLockOnlyTheStatusRowsTheyNameNotOtherStatusRows` (상태 행 하나가 배타 잠금된 동안 기본 상태·다른 상태를 쓰는 Task 쓰기가 기다리지 않는다).
  - DB: `migration.TaskConstraintsTest#taskStatusBelongsToItsProject` (`fk_tasks__workflow_statuses`).
- 예정: `changeTaskStatus` 의 지정 (P5 — §13.6).
- 핵심 단언
  - 같은 사용자가 접근할 수 있는 **다른 프로젝트**의 `statusId`, 존재하지 않는 `statusId`, 다른 워크스페이스의 `statusId` → 모두 422 `INVALID_STATUS` 와 같은 본문 구조 (존재 은닉), Task 상태 불변.
  - 같은 프로젝트의 **보관된** 상태를 지정 (`createTask`·`updateTask`·`changeTaskStatus`) → 422 `INVALID_STATUS` (다른 쓰기에서 보관된 리소스를 참조 = 422 — D-048 A-16 ④). 보관 기능이 생기는 Phase 4 부터 — 원시 SQL 로 보관 상태를 만들지 않는다 (DI-4). 409 `STATUS_ARCHIVED` 는 보관된 상태 **자체를 수정**할 때만이다 (§13.5).
  - `statusId` 생략 → 프로젝트 기본 상태. 생성에는 전환 규칙을 적용하지 않는다. 같은 상태로 바꾸면 변경 없이 200 (`changeTaskStatus`).
  - **보관 ↔ 지정 경쟁 (D-048 A-07, Phase 4)**: 상태 보관은 상태 행을 `FOR UPDATE` 로, 상태를 지정하는 쓰기 (Task 생성·상태 변경·복원) 는 같은 행을 공유 잠금(`LOCK IN SHARE MODE` — MariaDB 12.3 은 `FOR SHARE` 문법을 거부, D-052)으로 읽어 `archived_at IS NULL` 을 다시 확인한다. ① 결정적 잠금 검증: 테스트가 별도 커넥션으로 상태 행을 `FOR UPDATE` 로 잡고 `archived_at` 을 채운 채 커밋을 미루는 동안 그 상태를 지정하는 `createTask` 가 정해진 시간 안에 끝나지 않고, 커밋하고 잠금을 풀면 422 `INVALID_STATUS` 로 끝난다 — 운영 코드에서 `FOR SHARE` 재확인을 빼면 즉시 201 이 나와 테스트가 실패한다 (가드 부수기가 운에 좌우되지 않는다). ② 경쟁: 상태 S 보관 (대체 R) 과 ⓐ `statusId = S` 인 Task 생성·상태 변경 ⓑ 상태가 S 인 보관된 Task 의 복원을 배리어로 동시에 20회 → 매회 "보관되지 않은 Task 가 보관된 상태를 가리키는 행" 이 0 (SQL), 500 없음. 결과는 순서에 따라 정해진 둘 중 하나다 — ⓐ 는 먼저 커밋되면 성공 후 보관 이동으로 R 로 옮겨지고, 늦으면 422 `INVALID_STATUS`. ⓑ 는 먼저 커밋되면 S 로 복원된 뒤 R 로 옮겨지고, 늦으면 프로젝트 기본 상태로 복원된다 (`cause = STATUS_ARCHIVED` — D-046).
  - **메모 (D-061)**: A-07 의 안쪽 방어선 (상태를 지정하는 쓰기의 상태 행 공유 잠금) 은 ② 배리어 경쟁 루프로는 드러나지 않는다 — 상태 보관이 프로젝트 행을 먼저 배타 잠금하고 Task 쓰기는 프로젝트 행을 공유 잠금하므로 실제 요청끼리는 이미 직렬화된다. 별도 연결로 **상태 행만** 잠그는 ① 결정적 테스트에서만 보인다 (가드 G5 — 이 가드를 부숴 확인할 때는 ① 이 빨강이어야 하고 ② 의 초록은 근거가 되지 않는다).
  - DB: `tasks(status_id, project_id) → workflow_statuses(id, project_id)` 복합 FK 위반.

#### TS-05 — 다른 프로젝트의 사용자 정의 필드 사용 불가
- 오퍼레이션: `createTask`·`updateTask` (`customFieldValues`)
- 예정: `customfield.CustomFieldValueReferenceIntegrationTest`, `migration.CustomFieldConstraintMigrationTest`
- 핵심 단언
  - 다른 프로젝트·다른 워크스페이스·존재하지 않는 `fieldId` → 422 `CUSTOM_FIELD_NOT_IN_PROJECT` (같은 본문 구조), 어느 값 테이블에도 행 없음. 응답 어디에도 다른 프로젝트 필드의 `fieldKey`·이름이 없다 (존재 은닉). 이 경우의 `fieldErrors[].field` 는 제출한 그대로의 **`customFieldValues.<제출한 fieldId>`** 임을 단언하고, 다른 프로젝트 필드 (AC-167 의 F2) 의 `fieldKey` 경로가 나오지 않음을 함께 단언한다 (D-050 — Q-18 해소, D-060).
  - 다른 필드의 옵션·보관 옵션·없는 옵션 → 422 `CUSTOM_FIELD_OPTION_INVALID`. **보관된 필드에 값 쓰기 → 422 `CUSTOM_FIELD_NOT_IN_PROJECT`** (D-049 — "이 프로젝트의 **활성** 필드가 아님" 으로 의미를 넓혀 없음·다른 프로젝트·보관됨을 한 코드로 묶는다. 상태 `INVALID_STATUS`·옵션 `CUSTOM_FIELD_OPTION_INVALID` 와 같은 방식, 원칙 ④). 409 `CUSTOM_FIELD_ARCHIVED` 는 보관된 필드 **자신**을 고칠 때만이다 (TS-13).
  - 배열 안 같은 `fieldId` 두 번 → 400 `VALIDATION_FAILED` (`field = customFieldValues.<그 fieldId>`, `code = DUPLICATE`). 사용자 정의 필드 값에 관한 `fieldErrors[].field` 는 **D-060** 규칙을 따른다 (계약 `FieldError.field`·README §2.1·D-050): ① 400 `VALIDATION_FAILED` (값 형식·길이·범위·개수·중복 — 프로젝트 접근 확인 **전** 판정, V-19) → `customFieldValues.<제출한 fieldId>` (아직 해석 전이라 이 프로젝트의 필드여도 `fieldKey` 가 아니다) ② 해석 뒤 판정하는 422 (`CUSTOM_FIELD_NOT_IN_PROJECT`·`CUSTOM_FIELD_TYPE_MISMATCH`·`CUSTOM_FIELD_OPTION_INVALID`·`CUSTOM_FIELD_VALUE_INVALID`) → 이 프로젝트의 필드 (보관 포함) 면 `customFieldValues.<fieldKey>`, 해석되지 않으면 (없음·다른 프로젝트) `customFieldValues.<제출한 fieldId>` ③ 422 `CUSTOM_FIELD_REQUIRED` → 항상 `customFieldValues.<fieldKey>` ④ 항목에 `fieldId` 가 없거나 알 수 없는 속성 → 배열 경로 `customFieldValues[<i>].fieldId` (`REQUIRED`)·`customFieldValues[<i>].<속성>` (`UNKNOWN_FIELD`) (D-057).
  - DB: 값 테이블의 `(task_id, project_id)`·`(field_id, project_id, field_type)` 복합 FK 가 교차 프로젝트 INSERT 를 거부한다.

#### TS-06 — 필수 사용자 정의 필드 누락 시 저장 거부
- 오퍼레이션: `createTask`·`updateTask`, `createCustomField`·`restoreCustomField` (`required=true`)
- 예정: `customfield.domain.RequiredFieldPolicyTest`, `task.TaskRequiredCustomFieldIntegrationTest`, `apps/web/tests/features/tasks/TaskForm.test.tsx`
- 핵심 단언
  - 활성 필수 필드 없이 생성 → 422 `CUSTOM_FIELD_REQUIRED`, 빠진 필드마다 `fieldErrors[]` 한 항목 (`field = customFieldValues.<fieldKey>`, `code = REQUIRED`), Task 미생성.
  - `customFieldValues` 를 보낸 수정에서 필수 값에 `value: null` → 422 `CUSTOM_FIELD_REQUIRED`. 필수가 아닌 필드에 `null` → 값 삭제.
  - `customFieldValues` 를 보내지 않은 수정 (제목만) → 200 — 나중에 필수가 된 필드가 비어 있는 기존 Task 도 막지 않는다. 기존 Task 에 값이 없어도 `required=true` 필드를 만들거나 복원할 수 있다.
  - 보관된 필수 필드는 필수로 보지 않는다 → 생성 201.
  - RTL: 필수 필드를 비우고 제출하면 그 입력에 오류 (ko/en, `aria-describedby` 로 연결 — NFR-086), 서버 422 의 `fieldErrors` 가 해당 입력에 표시된다.

#### TS-07 — 완료와 취소 구분
- 오퍼레이션: `createTask`·`changeTaskStatus`·`updateTask`·`archiveWorkflowStatus` (대체 이동), `getDashboardOverview`·`getProjectDashboard`·`listProjects` (`taskCounts`)
- 예정: `task.domain.TaskCompletionTest`, `project.ProjectTaskCountsIntegrationTest` (P3 — `listProjects` 의 `taskCounts`), `dashboard.DashboardAggregationIntegrationTest`, `apps/web/tests/lib/progress.test.ts` (표시 포맷만), `apps/web/tests/components/StatusBadge.test.tsx`
- 구현됨 (Phase 7): `dashboard.DashboardAggregationIntegrationTest` (P7-T01 — 오라클: `TaskCounts` 8필드·`progress` null·상태별·담당자별, D-083). 진행률 **표시**는 `progress.test.ts` 대신 기존 `format.test` + `tests/pages/dashboard/DashboardPage.test.tsx`·`tests/pages/projects/ProjectDashboard.test.tsx` (반올림·null "—"·화면 재계산 없음 — D-082)
- 핵심 단언
  - DONE 카테고리로 들어가면 `completedAt` 설정 (DONE 상태로 **생성**해도 설정), 나오면 `null`, CANCELLED → `null`. 상태 보관 대체 이동에서도 같은 규칙.
  - `TaskCounts`: `total = notStarted + inProgress + done + cancelled`, `done` 과 `cancelled` 를 따로 센다, `overdue`·`dueSoon` 은 DONE·CANCELLED 제외 (계약 `TaskCounts`).
  - 이름이 "완료" 인 IN_PROGRESS 상태는 `done` 으로 세지 않는다 (이름 ≠ 완료 여부).
  - **진행률은 서버 값** `TaskCounts.progress` = `done ÷ (total − cancelled)` (0~1 비율 — 백분율 아님) 를 통합 테스트가 시드 오라클과 비교한다: DONE 1 · CANCELLED 1 · 진행 중 2 → 1/3 (허용 오차 1e-9), 마일스톤 DONE 2 · CANCELLED 1 · IN_PROGRESS 2 · 보관 1 → 0.5 (AC-125), AC-144 데이터 → 0.375 (AC-243), Task 없음·전부 CANCELLED → `null` (A-08). `listProjects`·`listMilestones`·`linkMilestoneTasks` 응답·`getProjectDashboard`·`getDashboardOverview` 가 모두 같은 규칙.
  - 프런트는 계산하지 않고 **표시만** 단위 테스트한다 (`tests/lib/progress.test.ts`): 0.375 → "38%", 0.5 → "50%", 1/3 → "33%", 2/3 → "67%", 0 → "0%", 1 → "100%", `null` → "—" (정수 % 반올림 — FR-243). 화면이 `done`·`total` 로 다시 계산하지 않는지는 RTL 에서 `progress` 와 다른 비율이 되는 `TaskCounts` 픽스처로 확인한다 (예: `progress = 0.5` 인데 `done/total = 0.25`).
  - UI: DONE 과 CANCELLED 배지가 텍스트·아이콘으로 구분된다 (색만으로 구분 금지, D-004, NFR-084).

#### TS-08 — 의존성 순환 참조 차단
- 오퍼레이션: `addTaskDependency` (경로 Task = 후행, 본문 `predecessorTaskId` = 선행)·`removeTaskDependency`·`listTaskDependencies`·`getTimeline`
- 예정: `task.domain.DependencyGraphTest`, `task.TaskDependencyIntegrationTest`, `task.TaskDependencyLockIntegrationTest`
- 핵심 단언
  - A→B, B→C 에서 C→A → 422 `DEPENDENCY_CYCLE`, 의존성 수 불변. 자기 자신 → 422 `DEPENDENCY_CYCLE`. 같은 쌍 재등록 → 409 `DEPENDENCY_ALREADY_EXISTS`. 다른 프로젝트·존재하지 않는 선행 Task → 422 `TASK_NOT_IN_PROJECT`. 둘 중 하나라도 보관 → 409 `TASK_ARCHIVED`. 추가·삭제는 증분 연산이라 `version` 을 받지 않는다 (본문에 `version` 을 넣으면 400 `UNKNOWN_FIELD`).
  - `removeTaskDependency` 에서 경로 Task 가 그 의존성의 선행·후행이 아니면 404 `RESOURCE_NOT_FOUND`.
  - 다이아몬드 (A→B, A→C, B→D, C→D) 는 허용 — 과잉 차단 방지. 일정이 어긋나도 만들고 `scheduleConflict=true`, 타임라인 `warnings` 에 `DEPENDENCY_SCHEDULE_CONFLICT`.
  - **잠금 검증 (결정적)**: 테스트가 별도 커넥션으로 프로젝트 행을 `SELECT … FOR UPDATE` 로 잡고 있는 동안 의존성 추가 요청이 정해진 시간 안에 끝나지 않고, 잠금을 풀면 끝난다. 운영 코드에서 `FOR UPDATE` 를 빼면 즉시 끝나서 테스트가 실패한다 — 가드 부수기 결과가 운에 좌우되지 않는다 (D-022, NFR-042).
  - 경쟁: A→B 와 B→A 를 배리어로 동시에 20회 → 매회 정확히 하나만 성공, 그래프 비순환.

#### TS-09 — 오래된 버전으로 수정하면 충돌
- 오퍼레이션: `version` 을 가진 리소스 — D-009 (workspaces·projects·tasks·workflow_statuses·custom_field_definitions·custom_field_options·milestones·task_comments) + **D-041 C-01 (users·teams·workspace_members·project_members·project_settings)** — 를 바꾸는 모든 오퍼레이션 (README §5):
  - P2: `updateCurrentUser` (users), `updateWorkspace`, `updateWorkspaceMember` (workspace_members)
  - P3: `updateTeam` (teams), `updateProject`·`archiveProject`·`restoreProject`, `updateProjectMember` (project_members), `updateTask`·`archiveTask`·`restoreTask`·`replaceTaskParticipants`
  - P4: `updateWorkflowStatus`·`archiveWorkflowStatus`, **`replaceWorkflowTransitions`** (project_settings — `GET` 응답의 `version`), `updateCustomField`·`archiveCustomField`·`restoreCustomField`, `updateCustomFieldOption`·`archiveCustomFieldOption`
  - P5: `changeTaskStatus`·`changeTaskSchedule`, `updateMilestone`·`archiveMilestone`·`restoreMilestone`
  - P6: `updateComment`, `deleteComment` (`version` 은 **쿼리** 파라미터)
- 예정: 엔티티별 `*OptimisticLockIntegrationTest`, `contract.VersionRequiredContractTest`, `apps/web/tests/features/tasks/TaskConflict.test.tsx`
- 핵심 단언
  - v 로 읽음 → v 로 수정 성공 (v+1) → 다시 v 로 수정 → 409 `VERSION_CONFLICT`, `currentVersion = v+1`, 저장값 = 첫 수정 결과 (아무것도 저장하지 않음 — FR-344). 위 목록의 **모든** 오퍼레이션에 같은 테스트 (특히 D-041 C-01 로 새로 대상이 된 `updateCurrentUser`·`updateWorkspaceMember`·`updateTeam`·`updateProjectMember`·`replaceWorkflowTransitions` — 다른 탭·다른 관리자가 먼저 바꾼 설정·역할·전환 규칙을 조용히 덮어쓰지 않는다).
  - `version` 누락·`null` → 400 `VALIDATION_FAILED` (`fieldErrors[].field = version`, **`REQUIRED`** — `INVALID_FORMAT` 이 아니다: 필수 필드는 wrapper + `@NotNull`, D-049 백엔드 규약), 문자열·소수 → `INVALID_FORMAT`, 없는 리소스 → 404.
  - **(해소 — D-063, P4-FIX-B1)** 전에는 전역 Jackson 설정이 JSON 스칼라를 강제 변환해 `"version": "1"` 이 `Long version` 으로 받아졌다(P4-S-01). 이제 문자열 ↔ 숫자·불리언, 숫자 → 문자열, 소수 → 정수(`1.0` 포함), 숫자 → enum, 공백 문자열 → null 을 모두 400 `VALIDATION_FAILED` 로 거부한다 — 형식 위반 `INVALID_FORMAT`(enum 의 허용 목록 밖 문자열은 `INVALID_VALUE`). 고정: `shared.presentation.rest.StrictJsonInputTest`(57)·`security.ScalarCoercionSecurityTest`(Phase 2~4 대표 필드). 날짜·시각 입력은 1000-01-01 ~ 9999-12-31 만(범위 밖 `OUT_OF_RANGE`, 윤초·`24:00`·4자리 아닌 연도·시각이 붙은 날짜 `INVALID_FORMAT`) — `shared.domain.DateTimeTextsTest`(64)·`security.DateTimeRangeSecurityTest`. 쿼리 필터 `dueBefore`·`dueAfter` 는 범위 검사 제외(저장하지 않음 — D-063). 그때까지 이 사례 (`"1"` 같은 문자열 `version`) 를 테스트에 추측으로 고정하지 않는다 (§0 ❓ 규칙과 같다).
  - 같은 `version` 으로 두 스레드 동시 PATCH → 정확히 하나 200, 하나 409 (NFR-041) — DB 오류 (MariaDB 1020 등) 가 아니라 항상 409 (D-042).
  - 보관·복원이 멱등으로 끝나는 경우 (이미 그 상태) 는 `version` 검사를 하지 않고 200 (README §5).
  - **`version` 을 받지 않는 변경** (README §5 — 생성 전부, 구성원·팀 구성원 추가·제거, 의존성·마일스톤 연결 추가·삭제, 알림 읽음, 첨부 삭제, 비밀번호 변경) 은 요청 스키마에 `version` 이 없다. `contract.VersionRequiredContractTest` 는 두 방향을 다 본다 — 위 목록의 요청에 `version` 이 required (`deleteComment` 는 쿼리 required) 인지, 받지 않는 목록에 `version` 이 없는지.
  - RTL: 409 를 받으면 최신 데이터를 다시 받고 충돌 안내 ("내 변경 다시 적용" / "버리기") 를 보여 주며, 고르기 전에는 아무것도 저장하지 않고 입력한 값이 사라지지 않는다 (FR-345).

#### TS-10 — 권한 없는 사용자의 파일 미리보기·다운로드 차단
- 오퍼레이션: `previewAttachment`·`downloadAttachment`·`listTaskAttachments`·`deleteAttachment`
- 구현 (Phase 6 — 이름은 실제 코드, D-076: 예정했던 `security.AttachmentAccessSecurityTest`·`attachment.AttachmentDownloadIntegrationTest` 대신): `attachment.AttachmentAccessIntegrationTest` (M-26 ~ M-29·M-32·M-33 + WS-ADMIN, 보관·삭제·권한 변경 즉시 반영), `attachment.AttachmentPathlessIdorIntegrationTest` (경로에 프로젝트가 없는 `/attachments/{id}/*` 대상 상태 전부 — 비래스터도 404), `attachment.presentation.rest.AttachmentContentResponsesTest` (`Content-Disposition`·`Content-Type` 만들기), E2E-10 (프록시 경유 미리보기 헤더·한글 이름 다운로드 바이트 일치), E2E-12 Phase 6 단계 (주소 직접 열기 404·로그아웃 401)
- 핵심 단언
  - preview·download 모두: 비로그인 401 `AUTHENTICATION_REQUIRED`, 다른 워크스페이스·같은 워크스페이스 비구성원 404 `RESOURCE_NOT_FOUND`, VIEWER 200 (M-27·M-28).
  - 소프트 삭제된 첨부 → 404, 프로젝트에서 제거된 사용자 → 404 (AC-232). 보관된 Task 의 첨부는 미리보기·다운로드 허용. 이미 삭제된 첨부를 다시 `deleteAttachment` → 404 (삭제된 첨부는 보이지 않으므로 — 댓글의 204 와 의도된 차이, D-048 A-17).
  - `previewable=false` (래스터 이미지가 아닌) 첨부의 preview → 422 `PREVIEW_NOT_SUPPORTED` (계약 `previewAttachment`). 검사 순서 (README §2.2) 대로 **읽을 권한이 없으면 형식과 관계없이 404** — 비구성원의 PDF preview 는 422 가 아니라 404 여야 존재가 드러나지 않는다.
  - 헤더: preview `Content-Disposition: inline; filename*=UTF-8''…`, `X-Content-Type-Options: nosniff`, `Content-Security-Policy: sandbox; default-src 'none'`, `Cache-Control: private, no-store`, `Content-Type` = 서버가 바이트로 판별한 이미지 형식. download `Content-Disposition: attachment; filename*=UTF-8''<원본 파일명>`.
  - 응답 어디에도 저장 키·저장 경로가 없다.

#### TS-11 — 댓글·대댓글의 작성자·부모 관계
- 오퍼레이션: `createComment`·`updateComment`·`deleteComment`·`listComments`·`uploadCommentAttachment`
- 구현 (Phase 6 — 이름은 실제 코드, D-077): `collaboration.domain.CommentDomainTest` (예정 이름 `CommentTest`), `collaboration.CommentThreadIntegrationTest`, `collaboration.CommentAccessIntegrationTest` (M-20 ~ M-25·IDOR — 예정했던 `security.CommentAccessSecurityTest` 대신), `collaboration.CommentArchivedTaskIntegrationTest` (TS-12), `collaboration.CommentAttachmentIntegrationTest` (M-30·M-31·L-10), `collaboration.CommentAttachmentCascadeIntegrationTest`, `collaboration.CommentBodyConcealmentIntegrationTest` (본문 카나리 — DB·로그·이력), `collaboration.CommentReplyLimitIntegrationTest` (L-13), `migration.CollaborationConstraintsTest` (예정 이름 `CollaborationConstraintMigrationTest`), `apps/web/tests/features/comments/CommentThread.test.tsx`, E2E-10
- 핵심 단언
  - 작성자 = 세션 사용자. 본문에 `authorId` 를 넣으면 400 `VALIDATION_FAILED` (`UNKNOWN_FIELD` — 요청 본문은 `additionalProperties: false`).
  - 최상위 댓글에 답글 → `parentCommentId` 설정. 답글에 답글, 다른 Task 의 댓글, 존재하지 않는 댓글을 부모로 → 422 `INVALID_PARENT_COMMENT` (+ 다른 Task 는 DB 복합 FK 도 거부). **삭제된** 최상위 댓글에 답글 → 409 `COMMENT_DELETED` (계약 `createComment`, FR-205).
  - 수정은 작성자만 (MANAGER 도 타인 댓글 수정 403 `ACCESS_DENIED`), 수정 시 `editedAt` 설정. 삭제는 작성자 또는 MANAGER, `version` 은 쿼리 파라미터. **이미 삭제된 댓글 삭제는 `version` 과 관계없이 204** (삭제된 댓글은 자리 표시로 계속 보이므로 멱등 — D-048 A-17, 첨부의 404 와 의도된 차이).
  - 소프트 삭제: 목록에 자리를 지키며 `deleted=true`·`body=null`·`attachments=[]`, 답글 유지, 그 댓글의 첨부도 함께 소프트 삭제. **DB 에서도 본문이 지워진다** — 삭제 뒤 `task_comments.body IS NULL` 을 SQL 로 확인하고, 활동 이력·감사 로그에도 본문 문자열 (카나리) 이 없다 (D-046, D-048 A-01). 삭제된 댓글 수정·첨부 → 409 `COMMENT_DELETED`.
  - 보관된 Task 의 댓글 작성·수정·삭제 → 409 `TASK_ARCHIVED`.
  - RTL: `<script>`·`<img onerror>` 가 텍스트로 렌더링된다 (요소가 생기지 않는다, NFR-014).

#### TS-12 — 보관된 Task 처리 정책
- 오퍼레이션: `archiveTask`·`restoreTask` + 아래 표의 쓰기 오퍼레이션
- 예정: `task.domain.TaskArchivePolicyTest`, `task.ArchivedTaskWritePolicyIntegrationTest`, `project.ArchivedProjectWritePolicyIntegrationTest`, `task.TaskArchiveCascadeIntegrationTest`, `task.TaskViewConsistencyIntegrationTest` (P5), `dashboard.DashboardAggregationIntegrationTest` (P7 — **구현됨**: 보관 Task·보관 프로젝트를 대시보드 집계·목록에서 뺀다, P7-T01)
- 핵심 단언
  - **보관 Task 쓰기 표는 계약에서 생성한다**: 응답 409 설명에 `TASK_ARCHIVED` 가 나열된 오퍼레이션 (P0-T08 시점 14개: `updateTask`, `replaceTaskParticipants`, `changeTaskStatus`, `changeTaskSchedule`, `addTaskDependency`, `removeTaskDependency`, `linkMilestoneTasks`, `unlinkMilestoneTask`, `createComment`, `updateComment`, `deleteComment`, `uploadTaskAttachment`, `uploadCommentAttachment`, `deleteAttachment`) 각각에 보관된 Task 를 대상으로 요청 → 409 `TASK_ARCHIVED`. 계약에 오퍼레이션이 추가되면 표가 자동으로 늘고, 구현이 그 코드를 돌려주지 않으면 실패한다. Task 범위의 비GET 오퍼레이션인데 `TASK_ARCHIVED` 를 나열하지 않은 것 (`archiveTask`·`restoreTask`·`createTask` 제외) 이 생기면 테스트가 경고 목록으로 출력한다 (계약 검토 대상).
  - **보관 프로젝트 쓰기 표도 계약에서 생성한다**: 응답 409 설명에 `PROJECT_ARCHIVED` 가 나열된 오퍼레이션 (P0-T08 시점 37개) → 보관된 프로젝트 아래에서 409 `PROJECT_ARCHIVED`. `restoreProject` 는 허용, `archiveProject` 는 멱등 200. 같은 요청이 두 보관 상태에 다 걸리면 바깥부터 — `PROJECT_ARCHIVED` 가 `TASK_ARCHIVED` 보다 먼저 (README §2.2).
  - 읽기·첨부 미리보기·다운로드는 허용, 기본 목록·보드·타임라인·대시보드·집계에서 제외, 리스트 `archived=true` 는 보관 Task **만**.
  - 부모 보관 → 보관되지 않은 하위 Task 를 함께 보관 (`archivedViaParent=true`, 하위의 활동 이력 `ARCHIVED` + `cause = PARENT_ARCHIVED`), 이미 따로 보관된 하위는 `false` 유지. 부모 복원 → `true` 인 하위만 복원 (`cause = PARENT_RESTORED`). 부모 자신의 이력은 `cause = USER`.
  - 부모가 보관 중일 때 하위 단독 복원, 보관된 부모 아래 하위 생성·이동 → 409 `PARENT_ARCHIVED`.
  - 이미 보관된 Task 의 보관·보관 안 된 Task 의 복원 → 변경 없이 200 (멱등, 계약). 상태 보관은 **보관되지 않은 Task 만** 대체 상태로 옮기므로 보관된 Task 는 원래 상태를 유지하고, 복원 때 그 상태가 보관돼 있으면 프로젝트 기본 상태로 옮겨진다 (활동 이력 `UPDATED`(field `STATUS`) + `cause = STATUS_ARCHIVED` — D-046).
  - `version` 필수, 활동 이력 (`ARCHIVED`·`RESTORED`)·감사 로그 (D-027a) 기록. **보관·복원 권한 = MEMBER 이상** (VIEWER 403 — D-039 D-013a, 계약 `archiveTask`·`restoreTask`) — M-12.

#### TS-13 — 사용자 정의 필드 유형과 값 일치
- 오퍼레이션: `createTask`·`updateTask` (`customFieldValues` — `{fieldId, fieldType, value}` 판별 유니온), `createCustomField`·`updateCustomField`·`archiveCustomField`·`restoreCustomField`·`createCustomFieldOption`·`archiveCustomFieldOption`
- 예정: `customfield.domain.CustomFieldValueValidatorTest`, `customfield.CustomFieldValueStorageIntegrationTest`, `migration.CustomFieldConstraintMigrationTest`, `apps/web/tests/features/custom-fields/CustomFieldInput.test.tsx`
- 핵심 단언
  - 제출한 `fieldType` 이 필드 정의의 유형과 다름 → 422 `CUSTOM_FIELD_TYPE_MISMATCH`.
  - 선언한 유형의 값 스키마 위반 → 400 `VALIDATION_FAILED` (`field = customFieldValues.<제출한 fieldId>` — 프로젝트 접근 확인 전 판정이라 이 프로젝트의 필드여도 `fieldKey` 가 아니다, D-060): NUMBER 에 문자열·DATE 에 `YYYY-MM-DD` 가 아닌 값·DATETIME 에 오프셋 표기 (`INVALID_FORMAT`), TEXT 5,001자 (`TOO_LONG`), MULTI_SELECT 51개 (`TOO_LONG`)·중복 (`DUPLICATE`)·빈 배열 (`TOO_SHORT` — 비우려면 `null`). 경계값 (5,000자·50개 등 허용) 은 단위에서 촘촘히.
  - **NUMBER 정밀도 경계 (D-021b, AC-175)** — 서버는 BigDecimal 로 파싱하고 (double 경유 금지) 반올림하지 않고 거부한다. 요청 본문은 원문 JSON 으로 보내 클라이언트 쪽 double 변환이 끼지 않게 한다:
    - 유효 숫자 **15자리** `123456789012345`·`-123456789012345`·`1234567.12345678` (7 + 8) → 저장되고 조회 값이 원문과 같다 / **16자리** `1234567.123456789` (7 + 9 — 소수 9자리·범위 안이라 유효 숫자 규칙에만 걸린다) → 400 `OUT_OF_RANGE`, 행 없음.
    - 소수점 이하 **9자리** `0.123456789` → 저장·왕복 동일 / **10자리** `0.1234567891` → 400 `OUT_OF_RANGE`, 행 없음 (MariaDB 는 10자리 이상을 오류 없이 반올림하므로 앱이 막아야 한다 — SQL 로 확인). 끝자리 0 (`0.1234567890`) 을 소수 자릿수로 셀지는 계약이 정하지 않았으므로 경계 사례로 쓰지 않는다.
    - 범위: 절댓값 10^15 이상 (`1000000000000000`, 정수 16자리) → 400 `OUT_OF_RANGE` (계약 `exclusiveMaximum`·`exclusiveMinimum`).
  - **DATETIME 소수 초 (D-048 A-19, AC-176)**: `2026-10-25T03:00:00.123456Z` (6자리) → 저장·왕복 동일 (`DATETIME(6)`) / `2026-10-25T03:00:00.1234567Z` (7자리) → 400 `VALIDATION_FAILED`, 행 없음.
  - USER 값이 프로젝트의 명시적 구성원이 아님 → 422 `CUSTOM_FIELD_VALUE_INVALID` (계약 — 스키마로 표현되는 위반은 400, 프로젝트 상태와 비교해야 하는 위반만 422). 선택형 값이 그 필드의 활성 옵션이 아님 → 422 `CUSTOM_FIELD_OPTION_INVALID`.
  - 저장 위치: 해당 유형의 값 테이블에만 행이 있고 나머지 값 테이블은 0행 (SQL 로 확인, NFR-027). 왕복: 저장 값 = 조회 값 (JSON 타입, 숫자 정밀도, 날짜·시각 밀림 없음).
  - 필드 정의 (오류 경계 원칙 D-048 A-16 — 본문만으로 판정 = 400, 저장된 상태와 비교 = 422):
    - `createCustomField`: 선택형이 아닌 유형에 `options` → 400 `VALIDATION_FAILED`, 유형에 맞지 않는 `settings` 키 → 400 `VALIDATION_FAILED`, 같은 `fieldKey` (보관 포함) → 409 `CUSTOM_FIELD_KEY_DUPLICATE` (`fieldErrors[].field = fieldKey`), 활성 50개 초과 → 422 `LIMIT_EXCEEDED` (50개째는 201).
    - `updateCustomField`: `fieldKey`·`fieldType` 을 보내면 400 `VALIDATION_FAILED` (`UNKNOWN_FIELD`), 저장된 유형에 맞지 않는 `settings` → 422 `CUSTOM_FIELD_TYPE_MISMATCH`, 보관된 필드 수정 → **409** `CUSTOM_FIELD_ARCHIVED` (D-049 — 보관된 리소스 자신의 수정, 원칙 ③).
    - `createCustomFieldOption`: 선택형이 아닌 필드 → 422 `CUSTOM_FIELD_TYPE_MISMATCH`, 보관된 필드 → **409** `CUSTOM_FIELD_ARCHIVED` (D-049 — 필드가 옵션을 담는다), 활성 옵션 100개 초과 → 422 `LIMIT_EXCEEDED`. `restoreCustomField` 가 활성 50개를 넘기면 422 `LIMIT_EXCEEDED`.
  - 필드 보관 뒤: 값 테이블 행은 그대로 (SQL 확인), Task 응답의 `customFieldValues` 에서는 빠짐, 새 값 쓰기 → 422 `CUSTOM_FIELD_NOT_IN_PROJECT` (D-049), 필드 수정·그 필드의 옵션 추가·수정·보관 → 409 `CUSTOM_FIELD_ARCHIVED` (D-049). 복원하면 보존된 값이 다시 보인다.
  - **보관 필드 쓰기 표는 계약에서 생성한다** (TS-12 와 같은 방식): 응답 409 설명에 `CUSTOM_FIELD_ARCHIVED` 가 나열된 오퍼레이션 (D-049 반영 후 `updateCustomField`·`createCustomFieldOption`·`updateCustomFieldOption`·`archiveCustomFieldOption`) 각각에 보관된 필드를 대상으로 요청 → 409 `CUSTOM_FIELD_ARCHIVED`. `archiveCustomField`·`restoreCustomField` 는 멱등이라 표에서 뺀다.
  - DB: `field_type` 고정값 CHECK + 복합 FK 가 유형이 맞지 않는 INSERT 를 거부한다.

#### TS-14 — 대시보드의 접근 불가 데이터 비노출
- 오퍼레이션: `getDashboardOverview`·`listMyTasks`·`listOverdueTasks`·`getProjectDashboard`·`listProjects` (`taskCounts`)·`listNotifications`·`getUnreadNotificationCount`
- **구현됨 (Phase 7)**: `security.DashboardAccessSecurityTest` (P7-T05 — `#ts14…` 3개·`#revokedAccessDisappearsFromTheVeryNextDashboardRequest`·M-39·M-40 매트릭스·V-14), `dashboard.DashboardAggregationIntegrationTest` (P7-T01 — 기본 부정), E2E-11 (`e2e-11-overdue-dashboard.spec.ts` — P7-T04, 비접근·보관 프로젝트 이름·제목이 문서 어디에도 없음). 알림 부분은 구현됨 (Phase 6): `notification.NotificationApiIntegrationTest` (N-05 — 접근을 잃은 프로젝트의 알림이 목록·미읽음 수에서 빠지고 행은 남음; 예정 이름 `notification.NotificationVisibilityIntegrationTest` 대신)
- 핵심 단언
  - 시드: 사용자 U 는 P1 구성원. P2 (같은 워크스페이스, 비구성원)·P3 (다른 워크스페이스)·P4 (U 가 구성원인 보관 프로젝트) 에 지연·임박 Task.
  - `overview`·`my-tasks`·`overdue` 의 모든 항목 `projectId ∈ {P1}`, `myTasks`·`allTasks` 집계와 `totalElements` 가 P1 기준 오라클 값과 정확히 일치 (보관 Task·보관 프로젝트 제외).
  - `getProjectDashboard` 의 P2·P3 → 404. P4 (보관됐지만 U 가 구성원) 는 조회 가능. `workspaceId` 로 접근 불가 워크스페이스를 넘기면 404.
  - U 를 P1 에서 제거한 직후, 같은 세션의 다음 요청부터 P1 데이터가 사라진다. P1 관련 기존 알림도 목록·미읽음 수에서 빠진다 — 알림 행은 지워지지 않고 조회에서만 제외된다 (D-046, 계약 `listNotifications`).
  - 응답 문자열 전체에 P2·P3 의 프로젝트 이름·Task 제목이 없다.

#### TS-15 — 한국어·영어 모두에서 주요 흐름
- 오퍼레이션: `register` (로케일), `updateCurrentUser` (`locale`·`timeZone`), `listWorkflowStatuses` (`nameKo`·`nameEn`)
- 예정: `apps/web/tests/i18n/keys.test.ts` (있음 — 복수형 정규화 적용됨, §10 I-1·G-03), `apps/web/tests/i18n/language.test.tsx` (있음), `apps/web/tests/i18n/error-messages.test.ts`, `apps/web/tests/lib/format.test.ts`, `workflow.DefaultStatusSeedIntegrationTest`, `identity.UserLocaleIntegrationTest`, E2E-13, Playwright `en` 프로젝트
- 핵심 단언
  - ko/en 키 집합·보간 변수 일치, 빈 값 없음 (I-1 ~ I-3, FR-321).
  - 계약 `ErrorCode` 54종·`FieldErrorCode` 8종 모두에 ko·en 메시지, 매핑에 없는 응답은 일반 메시지 + `traceId` (I-4, I-10).
  - 기본 상태 4종의 `nameKo`·`nameEn` 존재, 기본 프로젝트 이름은 가입 로케일 기준 (D-043).
  - 계정 로케일 저장 → 재로그인 후 유지, 비로그인 화면은 브라우저에 기억한 마지막 선택 아니면 ko (FR-322), 재설정 메일은 수신자 로케일 (FR-327).
  - E2E en 실행: 화면 크롬에 한글·번역 키 원문 없음, 날짜·숫자 en 형식 (I-8, FR-324).

### 5.3 E2E 필수 흐름 E2E-01 ~ E2E-13 (원본 §12 "E2E 필수 흐름")

"게이트 Phase" 는 `implementation-plan.md` §4 **"E2E 도입 단계"** 표 (D-045 P-01 → D-047 확정) 와 같다 — 그 Phase 에서 흐름을 작성하고 그 Phase 게이트에 넣는다. 이후 Phase 게이트는 앞 Phase 의 E2E 를 모두 다시 실행한다 (누적 회귀, §13.1 규칙 3). "이후 확장" 은 뒤 Phase 에 기능이 생기면 같은 spec 에 단계를 더하는 것이다. 언어 "ko·en" 은 `@en` 태그를 달아 `ko`·`en` 두 프로젝트에서 실행하고, Phase 8 에는 grep 을 풀어 모든 흐름을 두 언어로 실행한다 — **풀림 (P8-T13, 2026-11-10)**: `en` 프로젝트에 grep 이 없고 (흐름마다 계정 로케일·시간대·상태 이름을 실행 언어로), E2E-13 만 `en` 전용 (`ko` 프로젝트의 `testIgnore`). 표의 "언어" 열은 처음 들어간 Phase 의 언어다. AC 는 `acceptance-criteria.md` 에서 "**E2E #n**" 태그가 붙은 AC (괄호 안은 이 흐름이 함께 검증하는 AC).

| ID | 흐름 | 게이트 Phase (D-047) | 이후 확장 | 언어 | AC | 파일 (`apps/web/e2e/`) |
|---|---|---|---|---|---|---|
| E2E-00 | 스모크: 앱 셸·언어 전환 — 필수 13종 외 | 1 | 2: 백엔드 연결 뒤 프록시 경유 `GET /api/v1/auth/csrf` 200 | ko (테스트 안에서 en 전환) | — | `smoke.spec.ts` (있음, 백엔드 불필요) |
| E2E-01 | 회원가입 및 로그인 | 2 | — | ko·en | AC-301, AC-304, AC-306 | `e2e-01-register-login.spec.ts` |
| E2E-02 | 개인 워크스페이스에서 Todo 생성 | 3 | 5: 완료 필터 (`listTasks` 필터) · 7: "내 업무" 표시 (둘 다 구현됨 — P5-T05·P7-T04) | ko·en | AC-041 (AC-264) | `e2e-02-personal-todo.spec.ts` |
| E2E-03 | 팀 워크스페이스 생성 · 새 브라우저에서 연 팀 프로젝트 주소의 현재 워크스페이스 (D-136) | 2 | — | ko·en (P8-T13 부터 모든 흐름 둘 다) | AC-003 (FR-011) | `e2e-03-team-workspace.spec.ts` |
| E2E-04 | 프로젝트 생성 및 구성원 관리 | 3 | — | ko (P8-T13 부터 ko·en — F-FU02-3 부터 테스트 넷, ko 4 · en 4, D-142) | AC-021, AC-024 | `e2e-04-project-members.spec.ts` |
| E2E-05 | 사용자 정의 필드 생성 | 4 | — | ko | AC-161 | `e2e-05-custom-fields.spec.ts` |
| E2E-06 | Task 생성 및 담당자 지정 | 3 | 4: 필수 필드 비우고 저장 → 오류 단계 | ko·en (F-FU02-3 부터 테스트 넷, ko 4 · en 4, D-142) | AC-043, AC-181 | `e2e-06-task-assignee.spec.ts` |
| E2E-07 | 칸반에서 상태 변경 | 5 | — | ko·en | AC-064 | `e2e-07-kanban-status-change.spec.ts` |
| E2E-08 | 간트에서 일정 변경 | 5 | — | ko | AC-102 | `e2e-08-gantt-schedule.spec.ts` |
| E2E-09 | 마일스톤 및 의존성 관리 | 5 | — | ko | AC-105, AC-121, AC-124 (AC-106) | `e2e-09-milestones-dependencies.spec.ts` |
| E2E-10 | 댓글 및 파일 첨부 | 6 | — | ko | AC-201, AC-202, AC-221 (AC-203, AC-205, AC-206, AC-225, AC-226, AC-228) | `e2e-10-comments-attachments.spec.ts` (있음 — P6-T05) |
| E2E-11 | 지연 업무 대시보드 확인 | 7 | — | ko | AC-265 (AC-246, AC-262, AC-264, AC-266) | `e2e-11-overdue-dashboard.spec.ts` (있음 — P7-T04) |
| E2E-12 | 권한 없는 리소스 접근 시도 | 3 (프로젝트·Task) | 6: 첨부 다운로드 URL 직접 요청 (구현됨 — P6-T05, AC-227) | ko·en | AC-341, AC-344 | `e2e-12-unauthorized-access.spec.ts` |
| E2E-13 | 영어로 전환 후 주요 흐름 실행 | 8 (+ 전체 흐름 ko·en 재실행) | — | en (전환 자체를 검증) | AC-321, AC-324 (AC-327, AC-328) | `e2e-13-english-main-flow.spec.ts` (있음 — P8-T13) |
| E2E-15 | 위키 — 3단계 트리·키보드와 끌기 이동·Markdown 입력 규칙 편집·저장·Excel 붙여넣기·업로드·끌어 놓기·휴지통·비구성원 404 (v1.0 뒤 — 원본 §12 밖) | 9 (W14) | — | ko·en (둘 다 — ko 다크·en 라이트) | AC-375 (AC-356, AC-360, AC-368, AC-369, AC-370, AC-372, AC-373) · UX-01 새 테스트(D-138): AC-394·396·398~408 · FU-02 새 테스트(D-139): AC-401 | `e2e-15-wiki.spec.ts` (있음 — W14 · UX-01 이 트리 마우스·모양 테스트 하나, 주기 2 가 건너뛰기 링크·폰과 터치 테스트 둘을 더함 · FU-02 가 열린 내비게이션 서랍 테스트 하나를 더함 — ko·en 각 6) |
| E2E-16 | WBS — 리스트에서 3단계 트리 만들기·키보드 들여쓰기/내어쓰기(코드 1·1.1·1.1.1)·간트에서 잎 날짜 → 요약 막대 이동·보드를 최상위 노드·잎만으로 거르기·리스트·타임라인·보드 axe (v1.0 뒤 — 원본 §12 밖) | 9 (WBS-13) | — | ko·en (둘 다 — ko 다크·en 라이트) | AC-391 (AC-380, AC-383, AC-386, AC-390) | `e2e-16-wbs.spec.ts` (있음 — WBS-13, ko·en 각 1) |
| E2E-17 | 시스템 관리자 — 관리자는 주 메뉴의 "시스템 관리" 와 구성원이 아닌 팀 워크스페이스의 프로젝트 행(소유자는 표시 이름만, axe), 관리자가 아닌 사용자는 항목 없음·`/admin` 의 "찾을 수 없음" 패널·관리 API 404 (v1.0 뒤 — 원본 §12 밖, D-147) | 9 (카드 `T-20261220-083143-f26a`) | — | ko·en (테스트 둘 — ko 2 · en 2; 관리자 주소는 언어마다 고정 `e2e-sysadmin-ko|en@taskflow.test`) | 카드 요구사항 AC12 (AC-ID 없음) | `e2e-17-system-admin.spec.ts` (있음) |
| E2E-18 | 첨부 한도 화면 — 팀 OWNER 가 설정 화면에서 파일 상한 1 MB 저장(axe) → 업무에서 1 MiB + 1 바이트는 보내기 전에 거절(1 MB 를 적은 안내, 업로드 POST 0 — axe)·정확히 1 MiB 는 올라가 목록에 보임, 같은 상한의 위키 페이지도 1 MiB + 1 바이트 거절; 시스템 관리자가 `/admin` 에서 (관리 API 를 쪽마다 넘겨 찾은) 구성원이 아닌 팀 프로젝트의 대화상자로 10 MB(axe) → 행에 10 MB, 소유자가 워크스페이스 파일 상한을 5 MB 로 낮추면 입력 아래 오류(422 — axe)·API 값 그대로 (v1.0 뒤 — 원본 §12 밖, D-149) | 9 (카드 `T-20261220-083143-bf74`) | — | ko·en (테스트 셋 — ko 3 · en 3; 관리자는 E2E-17 과 같은 고정 주소, `registerOrSignIn`) | 카드 요구사항 AC9·AC10 (AC-ID 없음) | `e2e-18-attachment-limits.spec.ts` (있음) |

Phase 분포 (처음 게이트에 들어가는 흐름): P1 E2E-00 · P2 01·03 · P3 02·04·06·12 · P4 05 · P5 07·08·09 · P6 10 · P7 11 · P8 13 + 전체 재실행. `@en` 태그 흐름은 처음 들어가는 Phase 부터 `en` 프로젝트에서도 돈다. 필수 13 밖의 Phase 6 흐름: `e2e-notifications.spec.ts` (SCR-16 알림 — 배정 → 배지 → 목록 → Task, 답글 알림, ko — §5.4 끝). 필수 13 밖의 흐름 (D-121, 2026-11-23): `e2e-14-theme.spec.ts` (E2E-14 색 스킴 — ko·en 두 프로젝트, 4 테스트: 기본 다크와 메뉴 다크 / 라이트 / 시스템, 적용·유지 (새로고침·두 번째 페이지·로그아웃 뒤 로그인)·시스템 (`emulateMedia` 실시간)·API 로 보내지 않음, 깜박임 없음 (모듈을 잡아 둔 채 `<html>`), 키보드와 포커스 링) 과 `p8-viewports.spec.ts` 의 좁은 헤더 테스트 (320×568·360×740·576 px — Q1 = B). 전체 E2E 는 이로써 **143** (ko 71 + en 72 — 2026-11-23 실행, 모두 통과). D-122 (2026-11-24 — 브랜드 마크) 는 테스트를 더하지 않고 기존 단계에 단언만 더했다: E2E-14 가 로그인 화면과 로그인 뒤 헤더의 `TaskFlow` 링크 안 마크 셋째 막대의 계산된 `fill` 을 다크 `rgb(116, 143, 252)`·라이트 `rgb(66, 99, 235)` 로 확인하고 (`--tf-brand` — jsdom 은 `var()` 를 풀지 못한다), `p8-keyboard.spec.ts` K-1 의 인증 화면 Tab 순서는 건너뛰기 → 언어 → 테마 → TaskFlow → 필드로 바뀌었다 (배치 1 — 컨트롤 줄 아래 브랜드 덩어리). 전체는 그대로 **143**.

DEF-20261124-01 (2026-11-24, W5 `T-20261124-155503-c3da` 주기 2 — 테스트 결함, 앱 그대로): E2E-14 키보드 테스트의 마지막 단계 (라이트 링) 가 가끔 실패했다 (W4 주기 1 ko·W5 주기 1 en, 306 행 `toBeFocused`). Mantine 9.7.3 `useFocusReturn` 은 메뉴가 닫힌 뒤 10 ms 타이머로 포커스를 단추에 돌려주고, 그 사이의 Tab keydown (Shift+Tab 포함) 은 타이머를 지운다 — 트레이스에서 Shift+Tab 은 클릭 뒤 약 4 ms 에 갔다. 이제 마우스 선택 뒤 메뉴 사라짐·단추 포커스를 기다린 뒤 Shift+Tab (단추를 떠났는지 확인) → Tab 이고, 앞 단계 끝 (Enter 로 다크 선택) 에도 단추 포커스를 단언한다. 반복 실행 `CI=1 npx playwright test e2e/e2e-14-theme.spec.ts -g 'E2E-14 keyboard' --repeat-each=15` 30/30 통과 (ko 15·en 15), 파일 전체 8/8 통과. E2E 수는 그대로 **143**.

WBS-13 (2026-12-08): E2E-16 (`e2e-16-wbs.spec.ts` — ko·en 각 1) 과 `p8-keyboard.spec.ts` 의 K-9 (리스트 트리 키 — ko·en 각 1, §11) 로 전체 E2E 는 147 → **151** (ko 75 + en 76 — `npx playwright test --list`: 151 tests in 23 files). 전체 실행은 카드의 팩토리 게이트가 한 번 한다(스위트 한도).

FU-01 (2026-12-12 — D-136): E2E-03 에 새 테스트 하나 (ko·en 각 1 — 새 브라우저 컨텍스트에서 팀 프로젝트 주소를 바로 열면 내비게이션의 현재 워크스페이스가 팀 워크스페이스) 로 전체 E2E 는 151 → **153** (ko 76 + en 77 — `npx playwright test --list`: 153 tests in 23 files). E2E-15 는 수 그대로 (붙여넣는 클립보드와 단언만 바뀜). 전체 실행은 카드의 팩토리 게이트가 한 번 한다(스위트 한도).

UX-01 (2026-12-13 — D-138): E2E-15 에 새 테스트 하나 (ko·en 각 1 — 트리를 마우스로 쓰는 것과 그 모양, 아래 §5.5 "위키 UX") 로 전체 E2E 는 153 → **155** (ko 77 + en 78 — `npx playwright test --list`: 155 tests in 23 files). 이 카드는 원격 샌드박스(§3.4.2)에서 `e2e-15-wiki.spec.ts` 만 다시 6/6(ko+en). 주기 2(리뷰 R1·R2·R5): E2E-15 에 새 테스트 둘(ko·en 각 1 — 포커스 받은 건너뛰기 링크가 맨 위, 폰·터치의 토글 자리와 44 px 행의 연결선) 로 155 → **159** (ko 79 + en 80 — `npx playwright test --list`: 159 tests in 23 files), `e2e-15-wiki.spec.ts` 10/10(ko+en). 전체 실행은 카드의 팩토리 게이트가 한 번 한다(스위트 한도).

FU-02 (2026-12-18 — D-139·D-138 FU-02 메모): E2E-15 에 새 테스트 하나 (ko·en 각 1 — 80em 아래에서 연 내비게이션 서랍이, 위키 건너뛰기 링크가 포커스를 가진 동안에도 위키 패널 위에 그려진다, F-UX01-2) 로 전체 E2E 는 159 → **161** (ko 80 + en 81 — `npx playwright test --list`: 161 tests in 23 files). 기존 건너뛰기 링크 테스트에 태그 `@cross-browser-smoke` 를 달아 opt-in Firefox·WebKit 스모크에도 넣었다 (§13.9 — 기본 실행 수는 그대로). 이 카드는 원격 샌드박스(§3.4.2)에서 `e2e-15-wiki.spec.ts` 만 다시 12/12(ko+en) — 새 테스트는 옛 CSS 에서 ko·en 빨강. 전체 실행은 카드의 팩토리 게이트가 한 번 한다(스위트 한도).

F-FU02-3 (2026-12-19 — D-142): E2E-04·E2E-06 을 테스트 넷씩으로 나눠 (두 spec 각 ko·en 1 → 4 — 뒤 테스트의 출발 상태는 API 헬퍼로, 계정은 동시 등록, 60 s 예산 그대로·`test.slow` 없음) 전체 E2E 는 161 → **173** (ko 86 + en 87 — `npx playwright test --list`: 173 tests in 23 files). 이 카드는 원격 샌드박스(§3.4.2)에서 두 spec 만 16/16 세 번 (가장 긴 테스트 16.1 s). 전체 실행은 카드의 팩토리 게이트가 한 번 한다(스위트 한도). 문서 정리 카드 (`T-20261219-215333-4449`, 2026-12-20) 의 `--list` 도 173 (ko 86 + en 87, `e2e-04`·`e2e-06` 각 ko 4 · en 4).

시스템 관리자 (2026-12-20 — D-147, 카드 `T-20261220-083143-f26a`): 새 spec `e2e-17-system-admin.spec.ts` 의 테스트 둘 (ko·en 각 2 — 관리자는 메뉴 항목과 다른 팀 프로젝트의 행, 관리자가 아니면 항목 없음·`/admin` 의 패널·관리 API 404) 로 전체 E2E 는 173 → **177** (ko 88 + en 89 — `npx playwright test --list`: 177 tests in 24 files). 데이터는 API 로 준비한다 (D-142 의 60 s 예산 — 계정 등록·팀 워크스페이스·프로젝트 생성). 관리자 주소는 E2E 런처 (`start-api.ts` 의 `E2E_SYSTEM_ADMINS` — `...process.env` 뒤라 개발 값이 이기지 못한다) 와 `deploy/docker/fullstack/compose.e2e.yml` 이 같은 값으로 넣고, 재사용한 API 는 DB 를 지니므로 관리자는 `registerOrSignIn` (가입, 이미 있으면 로그인) 이다. 이 카드는 원격 샌드박스(§3.4.2)에서 이 spec 만 한 번 4/4 (29.9 s — API 기동 로그의 확인 줄 `2 configured entries, 2 without an account`). 전체 실행은 카드의 팩토리 게이트가 한 번 한다(스위트 한도).

첨부 한도 화면 (2026-12-21 — D-149, 카드 `T-20261220-083143-bf74`): 새 spec `e2e-18-attachment-limits.spec.ts` 의 테스트 셋 (ko·en 각 3 — 설정 화면 저장과 업무의 업로드 전 거절·정확히 1 MiB, 위키의 업로드 전 거절 (상한은 API 로 — D-142 의 60 s 예산 때문에 나눔), 관리자 대화상자와 소유자의 낮추기 422) 로 전체 E2E 는 177 → **183** (ko 91 + en 92 — `npx playwright test --list`: 183 tests in 25 files). D-148 은 E2E 를 더하지 않았다. 관리자의 행은 관리 API 를 웹의 쪽 크기(20)로 넘겨 찾고, 다른 워커가 그사이 행을 밀면 다시 찾는다 (D-147 리뷰 B-B2 — 첫 쪽·`size=100` 을 가정하지 않는다). 그 워크스페이스 이름은 `0 0 E2E-18 <언어> …` 라 E2E 데이터의 다른 모든 워크스페이스(E2E-17 의 `0 E2E-17 …` 포함)보다 앞에 놓여 첫 쪽 위에 머물고, 저장 뒤의 칸 확인도 행이 옮겨졌으면 다시 찾는다 (D-149 리뷰 B-B1). axe 는 넷 — 설정 구역, 업무의 보내기 전 거절, 열린 대화상자, 소유자의 422 오류 (리뷰 B-B2). 소유자의 일부러 낸 422 는 `watch.allowApiError` 로 선언한다. 이 카드는 원격 샌드박스(§3.4.2)에서 이 spec 만 6/6 (사이클 1 — 35.9 s, 가장 긴 테스트 약 8 s; 사이클 2 — 두 번 이어서 6/6 (35.1 s·37.3 s, 가장 긴 테스트 8.1 s — axe 넷 포함)). 웹 단위 시험은 2086 (120 파일 — `AdminPage.test.tsx` 8 → 23; 사이클 2 +11 — 리뷰 A-R1·A-R3·B-B3·B-B5, A-R5 −1). 전체 실행은 카드의 팩토리 게이트가 다시 잰다.

### 5.4 E2E 상세

모든 흐름: 선행 데이터는 API 헬퍼로 만든 **새 사용자**에게만 속한다 (§3.3 DI-9). 화면 단언 뒤 API 재조회로 같은 상태를 확인한다. 자동 감시 (§3.4) 가 항상 켜져 있다. 화면 오류 메시지 단언은 계약 오류 코드의 번역 키로 찾는다.

#### E2E-01 회원가입 및 로그인
- 선행 데이터: 없음 (고유 이메일 생성). 오류 경로용으로 API 로 미리 가입한 사용자 1명.
- 흐름: 가입 화면 → 이름·이메일·비밀번호 → 가입 → 자동 로그인 (개인 워크스페이스·기본 프로젝트 화면) → 로그아웃 → 로그인 → 새로고침 후 유지 → 로그아웃 → 보호 경로에 직접 접근하면 로그인 화면 → 로그인하면 원래 경로로 복귀 (FR-310).
- 검증 포인트: 가입 직후 개인 워크스페이스와 기본 프로젝트 표시 (이름은 가입 로케일 기준 — A-30) · 잘못된 비밀번호 → `INVALID_CREDENTIALS` 메시지 (계정 존재를 드러내지 않는 문구) · 중복 이메일 → `EMAIL_ALREADY_REGISTERED` 메시지 · 7자 비밀번호 → 클라이언트 검증 메시지 · `TASKFLOW_SESSION` 쿠키가 HttpOnly (`context.cookies()`) · 로그인 전후 세션 쿠키 값이 다름 · 로그아웃 후 `GET /api/v1/auth/me` 401 `AUTHENTICATION_REQUIRED`.
- 언어: ko·en.

#### E2E-02 개인 워크스페이스에서 Todo 생성
- 선행 데이터: API 로 가입한 사용자 (개인 워크스페이스 자동 생성).
- 흐름 (Phase 3): 개인 워크스페이스 기본 프로젝트 → Todo 빠른 추가 (제목만, 이어서 마감일 = 고정 날짜 `2099-06-15` — §3.2) → 목록 표시 → 완료 처리 (`updateTask` 의 상태 변경) → 완료 표시. Phase 5 확장: 완료 필터 (`listTasks` 필터·URL 유지). Phase 7 확장: 마감일 `today + 3` (서버 `today`) 인 Todo 가 "내 업무"·마감 임박에 표시.
- 검증 포인트: API 재조회로 같은 Task 가 개인 워크스페이스 프로젝트 소속임을 확인 (별도 Todo 모델이 아님, D-014) · 담당자 = 본인 (화면이 채워 보냄 — FR-042, A-18) · 완료 시 `completedAt` 설정 · (Phase 7) "내 업무" 에 표시.
- 언어: ko·en.
- **구현 메모(P3-T04, 2026-10-31)**: Phase 3 단계만(Phase 5 완료 필터·Phase 7 "내 업무" 제외). 내비 "프로젝트" → 개인 워크스페이스 프로젝트 목록의 "내 할 일" 빠른 추가(제목 + Enter, 입력이 비고 초점 유지) → "할 일 모두 보기"(기본 프로젝트 목록) → 업무 화면에서 마감일 `2099-06-15` 저장 → 상태를 DONE 카테고리 상태로 바꿔 저장(`완료:` 시각 표시) → 목록의 상태·마감일(앱과 같은 포맷) 확인. 기본 프로젝트는 API 로 판정(새 개인 워크스페이스의 유일한 활성 프로젝트, 이름 = 가입 언어의 기본 이름 — 화면의 "가장 오래된 활성 프로젝트" 규칙과 같은 결과). API 재조회: 같은 Task 가 그 프로젝트(PERSONAL) 소속·담당자 본인·`completedAt` 이 실행 시각 범위·`taskCounts` done 1. axe 가 잡은 결함(클릭한 현재 메뉴 항목의 hover 대비 4.12:1)은 단언을 유지한 채 테마 토큰으로 수정(P3-FIX-W1, D-059) — Queen 재실행 18/18 통과.
- **구현 메모(P5-T05, 2026-11-01) — Phase 5 확장**: Phase 3 단계와 그 마지막 API 단계(`taskCounts` total 1·목록 1건)는 그대로 두고 **뒤에** 더했다. 뷰 내비 "업무 리스트"(`exact` — 개요에 "업무 리스트에서 보기" 링크가 따로 있다) → 리스트의 빠른 추가로 두 번째 할 일(열린 채) → 상태 필터(MultiSelect "상태")에서 완료 상태 → 주소 = `/projects/{id}/list?statusId={DONE 상태 ID}`, 행 1개(완료한 할 일)·"총 1개" → 새로고침·같은 주소 새로 열기에도 주소·결과 유지, 필터 옵션이 `aria-selected` → API `listTasks?statusId=` 가 같은 1건 → "필터 초기화" → 주소에서 빠지고 두 행, 두 번째 할 일은 기본 상태·`completedAt` null, `taskCounts` total 2·done 1. axe(필터 적용 리스트). 가드: 리스트가 주소의 `statusId` 를 버리게 하면 빨강(GB-6).
- **구현 메모(P7-T04, 2026-11-07) — Phase 7 확장**: Phase 3·5 단계는 그대로 두고 **뒤에** 더했다. 그 계정의 `GET /dashboard/overview` 로 `today`·`dueSoonDays`(= 3, D-026a 기본 — 아니면 실패) → 내비 "내 업무" → `/my-tasks`: 기본(시작 전·진행 중)이라 열린 할 일 1행("—")만, 완료한 것 없음, "총 1개" → 이 화면의 "내 할 일" 빠른 추가로 세 번째 할 일 → `POST` 201·토스트·목록이 다시 조회돼 2행, 응답의 `projectId` = 기본 프로젝트·담당자 = 본인 → 그 업무 화면에서 마감일 = **서버 `today + 3`**(창의 마지막 날 — 자정이 지나도 임박) 저장 → "내 업무": 행 순서 [새 할 일, 날짜 없는 할 일](마감일 → 없음은 뒤), 새 할 일의 마감일 칸 = 날짜 + "마감 임박" + 아이콘 1개·"지연" 없음, 날짜 없는 칸 "—"·아이콘 0, API `listMyTasks?statusCategory=NOT_STARTED&statusCategory=IN_PROGRESS` = 같은 순서·`dueSoon` true/false → "완료·취소 포함"(접근 설명 = `includeClosedHint` — D-082) → 주소 `?includeClosed=true`·요청에 `statusCategory` 없음·3행 [새 할 일(+3), 완료한 할 일(`2099-06-15`, 완료 — 라벨 없음), 날짜 없음]·"총 3개"·API 순서 같음 → 내비 "대시보드" → "마감 임박 업무" 표 1행(프로젝트 = 기본 프로젝트·상태 = 기본 상태·날짜 + "마감 임박" + 아이콘)·"총 1개", 내 담당 타일 = API `myTasks`(total 3·시작 전 2·완료 1·임박 1·지연 0) → API `listMyTasks?dueSoon=true` = 그 할 일 하나(개인 워크스페이스 프로젝트·본인·`today + 3`·`dueSoon` true·`overdue` false — D-014). axe 3화면(내 업무·완료/취소 포함·대시보드) × ko·en. 가드: 마감일을 `today + 4` 로 바꾸면 "마감 임박" 단언이 빨강(GB-6, §13.8).

#### E2E-03 팀 워크스페이스 생성
- 선행 데이터: API 로 가입한 사용자.
- 흐름: 워크스페이스 목록 → 팀 워크스페이스 생성 → 전환 → 구성원 화면.
- 검증 포인트: 목록에서 PERSONAL·TEAM 이 텍스트·아이콘으로 구분 (색만이 아님), PERSONAL 이 먼저 (계약 `listWorkspaces` 정렬) · 생성자가 OWNER · 개인 워크스페이스에는 구성원 추가 UI 가 없음 · 전환하면 프로젝트 목록·내비게이션이 그 워크스페이스 기준 (FR-011) · API 재조회 일치.
- 새 브라우저의 프로젝트 주소 (FU-01 — D-136): 기억한 워크스페이스가 없는 새 브라우저 컨텍스트 (`taskflow.lastWorkspaceId` 없음) 에서 팀 구성원이 팀 프로젝트 보기 주소 (`/projects/<id>/list`) 를 바로 연다 → 전환기 값과 내비게이션 *프로젝트* 링크가 팀 워크스페이스, 저장된 id 도 팀, 메인 프레임 문서 요청은 하나 (다시 불러오기·다른 이동 없음). 고침 (`useCurrentWorkspace` 의 구독) 을 빼면 ko 에서 전환기가 "개인 워크스페이스" 로 남아 빨강.
- 언어: ko·en (P8-T13 부터).

#### E2E-04 프로젝트 생성 및 구성원 관리
- 선행 데이터: A (팀 워크스페이스 OWNER), B·C·E (같은 워크스페이스 MEMBER), D (다른 워크스페이스 사용자) — API. 테스트마다 그 테스트에 필요한 사람만, 저마다의 요청 컨텍스트에서 동시에 등록한다 (D-142).
- 흐름 (테스트 넷 — D-142): ① 프로젝트 생성 (A = 소유자 + MANAGER) → 기본 상태 4종 확인 · ② B (MEMBER)·C (VIEWER)·E (MANAGER) 추가 · ③ D 추가 시도 → C 역할 변경 (VIEWER → MEMBER) → B 에게 Task 배정·참여 (API) 후 B 제거 · ④ 소유자 A 자신의 강등 시도 → MANAGER 가 아닌 C 에게 소유권 이전 시도 → E 에게 소유권 이전. ②~④ 의 출발 상태 (A 의 프로젝트와 앞 테스트가 화면으로 만든 구성원·역할) 는 API 로 만든다.
- 검증 포인트: 구성원·역할 표시 · D → `NOT_WORKSPACE_MEMBER` 안내 · 소유자 A 강등 → `PROJECT_OWNER_NOT_MANAGER` 안내 (먼저 소유권을 넘기라는 문구 — D-019b, 마지막 MANAGER 를 따로 알리는 오류는 없다) · C 에게 이전 → `PROJECT_OWNER_NOT_MANAGER` 안내, 소유자 불변 (API) · E 에게 이전 뒤 화면·API 의 소유자 = E · B 제거 후 B 의 담당 Task 미배정·참여 제거 (API, D-019a — 활동 이력 `cause = MEMBER_REMOVED` 는 통합 테스트가 확인, 조회 API 는 Phase 6) · B 의 브라우저 컨텍스트에서 그 프로젝트 URL → "찾을 수 없거나 접근 권한이 없습니다" 화면 (FR-347).
- 언어: ko.
- **구현 메모(P3-T04, 2026-10-31)**: UI 가 선택지를 주지 않는 세 단계는 "제공하지 않음"을 단언한 뒤 API 헬퍼로 강제 요청해 코드와 상태 불변을 API 로 확인 — D 추가(구성원 선택기 검색 결과 없음 → 422 `NOT_WORKSPACE_MEMBER`), 소유자 A 강등(소유자 행에 역할 선택·제거 버튼 없음 + `members.ownerHint` 안내 → 강등 PATCH·제거 DELETE 모두 422 `PROJECT_OWNER_NOT_MANAGER`), C 에게 이전(새 소유자 후보 = 소유자 외 MANAGER 만, 힌트 `settings.newOwnerHint` → 422 `PROJECT_OWNER_NOT_MANAGER`, 소유자·version 불변). 화면 안내가 실제로 나오는 경로 하나를 **추가**: 추가 대화상자에서 F 를 고른 사이 F 가 워크스페이스에서 제거됨 → 입력 아래 `NOT_WORKSPACE_MEMBER` 안내(`aria-invalid`). 기본 상태 4종은 API(카테고리 순서·기본 1개) + 업무 폼의 상태 선택지(이름·순서). B 제거 → 담당 해제·참여 삭제·Task version 증가(API), B 의 브라우저에서 프로젝트 URL → 접근 불가 화면 + API 404(프로젝트·Task). 위 F 안내 상태에서 axe 가 잡은 입력 오류 색 대비 결함(3.28:1)은 테마 토큰으로 수정(P3-FIX-W1, D-059).
- **F-FU02-3 갱신(2026-12-19, D-142 — 테스트 넷)**: 한 흐름이 원격 샌드박스에서 조용할 때도 28–37 s(60 s 예산의 절반 이상 — D-105 의 30 s 선)라 이음매에서 나눴다. ① `creates a project in the team workspace…` — A 만 등록, 화면으로 생성·기본 상태 4종(`team workspace projects (empty)`·`new project dialog`·`project overview (owner)`). ② `adds B as a member, C as a viewer and E as a manager…` — 출발: A 의 프로젝트(API `createProject`), B·C·E 는 워크스페이스에만; 화면으로 셋 추가(`add project member dialog`·`project members (owner)`), 역할 API 대조. ③ `refuses D and F, changes C from viewer to member, and removes B…` — 출발: B MEMBER·C VIEWER(API `addProjectMember`), F 는 워크스페이스에만, D 는 어디에도 없음; D 거부(422 `NOT_WORKSPACE_MEMBER`, 구성원 3 그대로), F 의 입력 아래 안내(`add project member dialog with a refusal`), C 역할 변경, B 제거(`project overview (member)`·`remove member dialog`·`project of a removed member`, 담당 해제·참여 삭제·version 증가, 404 `RESOURCE_NOT_FOUND` 둘). ④ `keeps the owner a manager and hands ownership only to another manager` — 출발: C MEMBER·E MANAGER(API); 소유자 강등·제거 422 `PROJECT_OWNER_NOT_MANAGER`, 후보는 E 만(`project settings (owner)`), C 에게 이전 422, E 에게 이전(`ownership transfer dialog`). 단언·화면 점검 이름·오류 코드·태그는 나누기 전과 같다(카드 보고 폴더의 검사 스크립트 — 빠진 것 0). 60 s 예산·재시도 0 그대로, `test.slow` 없음.

#### E2E-05 사용자 정의 필드 생성
- 선행 데이터: A (MANAGER) 와 프로젝트.
- 흐름: 필드 설정 → TEXT (필수)·NUMBER·DATE·SINGLE_SELECT (옵션 3개)·USER 생성 → 순서 변경 → 옵션 1개 보관 → 필드 1개 보관.
- 검증 포인트: `fieldKey` 형식 위반 메시지 (`VALIDATION_FAILED`/`INVALID_FORMAT`) · 같은 `fieldKey` 중복 → `CUSTOM_FIELD_KEY_DUPLICATE` 메시지가 `fieldKey` 입력에 표시 · 생성 뒤 유형·키 변경 UI 없음 · 보관된 필드는 Task 폼에서 숨김 · 보관된 옵션은 새 선택지에서 빠지고 기존 값 표시는 유지 · API 정의 목록 일치.
- 언어: ko.

#### E2E-06 Task 생성 및 담당자 지정
- 선행 데이터: 프로젝트, B (MEMBER), C (VIEWER) — API. Phase 4 확장부터 필수 TEXT 필드 포함. 테스트마다 그 테스트에 필요한 사람만, 저마다의 요청 컨텍스트에서 동시에 등록한다 (D-142).
- 흐름 (테스트 넷 — D-142): ① Task 생성 폼 (담당자 후보) → 필수 필드를 비우고 저장 → 화면 오류, 보낸 요청 없음 → 서버도 422 (API) · ② 폼을 연 사이 다른 필드가 필수가 됨 → 서버 422 를 그 필드에 → 채우고 저장 · ③ (API 로 만든, 필수 값이 있는 Task) 담당자 B → 우선순위·일정 (고정 날짜 — §3.2) → 참여자 B·C → 서버 거부 둘 → 하위 Task 추가 → 하위 Task 화면·3단계 → API 재조회 · ④ 두 브라우저 컨텍스트 동시 편집 → 늦은 저장 409 → 다시 적용.
- 검증 포인트: 담당자 후보에 C (VIEWER) 없음, 참여자 후보에는 명시적 구성원 전부 (`listProjectMembers`) · 담당자 1명 표시 · 같은 참여자를 두 번 추가할 수 없음 · 하위 Task 화면에도 하위 Task 영역·추가 단추·뿌리부터 조상 이동 경로가 있고 API 로 만든 3단계 Task 가 그 목록에 보인다 — 자식이 생긴 하위 Task 는 요약이라 날짜가 읽기 전용 (WBS-09 `007d7d0`, D-128·D-129) · API 재조회 값 일치 · (선택) 두 브라우저 컨텍스트 동시 편집 → 늦은 저장에 충돌 안내 (TS-09).
- 언어: ko·en.
- **구현 메모(P3-T04, 2026-10-31)**: Phase 4 필수 필드 단계 제외. 담당자 후보(MANAGER·MEMBER, 열람자 없음)는 생성 폼과 상세 편집 폼 **둘 다**, 참여자 후보(명시 구성원 전부, 열람자 포함)는 참여자 대화상자에서 확인 — 기대값은 `listProjectMembers` 응답으로 계산. 생성은 제목만(기본 상태 표시 확인), 담당자 B·우선순위 HIGH·일정 `2099-06-10`~`2099-06-15` 은 상세에서, 참여자 B·C 는 대화상자에서. "같은 참여자 두 번 불가"는 선택된 항목이 `aria-selected` 로 표시됨 + API 중복 PUT 400 `VALIDATION_FAILED`, 열람자 담당 PATCH 422 `ASSIGNEE_NOT_ALLOWED`(상태 불변). (옛 단언 — D-017 깊이 1, 아래 WBS-04·WBS-09 갱신이 대신함: 하위 업무 화면에 "하위 업무" 영역·추가 버튼 없음 + 깊이 안내 + API 422 `INVALID_PARENT_TASK`.) **WBS-04 갱신(2026-12-06, D-128)**: 화면 단언(영역·추가 버튼 없음 + 깊이 안내 + 화면 점검)은 WBS-09 까지 그대로였다. API 단언은 서버의 5단계 트리에 맞춰 **201** 로 바뀌었다 — 하위 업무를 부모로 `createTask` → 새 Task 의 `parentTaskId` = 하위 업무, `ancestors` = [최상위 Task, 하위 업무](뿌리부터). 뒤 단계 "API 재조회" 는 최상위 Task 의 `subtaskCount` 1·`subtasks` = [하위 업무](자식만), 하위 업무의 `ancestors` = [최상위 Task]·`subtaskCount` 1·`subtasks` = [새 Task]. **WBS-09 갱신(D-128·D-129 — 단계 "a subtask's screen has the subtasks region …")**: 화면 단언도 바뀌었다 — 하위 업무 화면에 이동 경로(워크스페이스·프로젝트·최상위 Task, 현재 = 하위 업무), "하위 업무" 영역의 빈 안내와 사용할 수 있는 추가 단추, 깊이 안내(`task.subtasks.depthLimit`) 없음. API 로 만든 3단계 Task(날짜 있음)는 다시 읽은 하위 업무 화면 목록에 보이고(수 1), 하위 업무는 요약이 되어 시작일이 읽기 전용·`scheduleDerived` 설명(D-129) — axe `subtask details`. 3단계 화면은 이동 경로에 조상 둘(뿌리부터)·추가 단추 — axe `third-level task details`. (선택) 동시 편집 **구현**: 관리자가 우선순위를 바꾸는 중 구성원이 다른 브라우저에서 제목을 먼저 저장 → 늦은 저장 409 → 최신 내용 표시 후 충돌 대화상자 → "내 변경 다시 적용" → 두 변경 모두 보존(API).
- **F-FU02-3 갱신(2026-12-19, D-142 — 테스트 넷)**: 한 흐름이 원격 샌드박스에서 조용할 때도 28–36 s(D-105 의 30 s 선 위)라 이음매에서 나눴다. 출발 상태는 API 헬퍼(`createProject`·`addProjectMember`·`createCustomField`·`createTask`)로 만든다. ① `the create form offers only managers and members as assignee and refuses the required custom field left empty, as does the server` — 관리자·구성원·열람자, 필수 TEXT + 필수 아닌 NUMBER; `project overview (manager)`·`new task dialog`·`new task dialog, a required field left empty`, 채우면 그 필드의 오류가 사라짐(`aria-invalid` 없음·설명에서 오류 문구 빠짐 — 나누기 전에는 ② 첫머리에 있던 단언, 리뷰 c1-R1), 서버 422 `CUSTOM_FIELD_REQUIRED`(빠뜨림·null 둘, 키 경로)·업무 0. ② `a field made required while the form is open…` — 관리자만; 새 폼이라 메모 칸은 처음부터 오류 없음; 폼을 연 사이 NUMBER 를 필수로(API) → 그 필드의 422(`new task dialog, refused by the server`) → 채우고 201, 값 둘·version 0·UTC. ③ `on the task page assigns a member…` — 두 필드 모두 필수, 값 있는 업무를 API 로; 담당자·우선순위·일정(`task details (manager)`), 참여자(`participants dialog`), 열람자 담당 422 `ASSIGNEE_NOT_ALLOWED`·중복 400 `VALIDATION_FAILED`, 하위 업무 화면으로 추가, 하위 업무 화면·이동 경로·API 로 만든 3단계(`subtask details`·`third-level task details`), "API 재조회" 단계는 이 테스트 안. ④ `two people edit a task at once…` — 관리자·구성원(자기 브라우저), 값 있는 업무를 API 로; 늦은 저장 409·다시 적용(`conflict dialog`), 필드 값 그대로(D-021). 화면 점검 이름·오류 코드·상태 코드·태그는 나누기 전과 같다(검사 스크립트 — 빠진 것 0). 검사 스크립트는 문자열만 보므로 단언의 뜻은 따로 맞춰 보았다 — 채우면 오류가 사라지는 단언은 오류가 난 같은 폼에서만 실패할 수 있어서 ① 로 옮겼다(D-142 결정 2). 60 s 예산·재시도 0 그대로, `test.slow` 없음.

#### E2E-07 칸반에서 상태 변경
- 선행 데이터: 상태별 Task 4개와 보관 Task 1개 (API).
- 흐름: 보드 → 카드 드래그 "진행 중" → "완료" → 키보드 대안 (카드 포커스 → "상태 변경" 메뉴 → 상태 선택, FR-064) 으로 다른 카드 상태 변경 → 새로고침 → 리스트 뷰 확인 → (P1 기능) 전환 규칙을 켠 프로젝트에서 금지 전환 시도.
- 검증 포인트: 열 = 활성 상태 (이름은 현재 언어) · 이동이 새로고침 뒤에도 유지 · 리스트에서도 같은 상태 (뷰 일관성) · `completedAt` 설정 (API) · 보관 Task 미표시 · 금지 전환 → `TRANSITION_NOT_ALLOWED` 안내 + 카드 원위치 (FR-348).
- 언어: ko·en.
- **구현 메모(P5-T05, 2026-11-01)**: 팀 프로젝트의 기본 상태 4종에 Task 하나씩(우선순위가 각기 달라 카드마다 우선순위 텍스트가 잡을 곳) + 보관 Task 1. 뷰 내비 "칸반 보드" → 열 제목 h2 = 상태 이름(현재 언어)·열마다 "N개"/"N task(s)"·빈 열 "카드 없음"·**열 안 카드 순서**(우선순위 높은 순 — 계약 `getBoard`)까지 단언, 보관 Task 링크 0. 드래그: "진행 중" 카드의 우선순위 텍스트를 잡아 "완료" 열 가운데로(`dragWithMouse`) → `PATCH …/status` 200(응답의 상태·`version`+1) → 열 이동·"'완료'로 이동했습니다"(`role=status` — 조사는 앱의 `directionalParticle` 로 계산)·옮긴 카드의 "상태 변경" 버튼에 포커스. 키보드(K-3, AC-067): 카드 제목 링크 → Tab → Enter → 현재 상태 항목에 포커스·`aria-checked` → ↓ → Enter. 새로고침 유지 → 리스트(행 4개, 상태 이름 일치, 보관 Task 없음) → API(옮긴 Task 의 `completedAt` 이 실행 시각 범위, 키보드로 옮긴 Task 는 null, `getBoard` 열별 ID 순서 = 화면, `truncated` false). 전환 규칙(`replaceWorkflowTransitions` — 할 일→진행 중·진행 중→완료·완료→진행 중만 허용) → 보드 안내 문장, 완료 카드의 메뉴 항목 이름 "할 일 (이동 불가)"·"취소 (이동 불가)"(고를 수는 있음 — D-068), 드래그 중 "할 일" 열에만 "이동 불가" → 놓으면 422 `TRANSITION_NOT_ALLOWED`(허용 목록에 등록) → 경고(`role=alert`: 제목·코드 문구·"카드를 원래 열로 되돌렸습니다.") + 원래 열·순서 + 그 카드 버튼에 포커스 → API 상태·`version`·`completedAt` 불변 → "안내 닫기". axe 4화면(보드·메뉴 열림·거부 뒤·리스트). 가드: 원위치 단언·리스트 일치 단언을 틀리게 하면 빨강(GB-1·GB-2), 즉시 되돌리기(`restoreCard`)를 빼면 열 단언은 재조회 덕에 통과하지만 거부 뒤 포커스 단언이 빨강(GB-5).

#### E2E-08 간트에서 일정 변경
- 선행 데이터: 일정이 있는 Task 3개, 일정 없는 Task 1개, 의존성 1개 (API).
- 흐름: 막대 이동·길이 변경 (상호작용은 ADR-009 확정 후) → 키보드 대안 (막대 포커스 → Enter → 날짜 대화상자 → 저장, FR-104) → 시작 > 마감 입력 → 의존 관계와 어긋나게 이동.
- 검증 포인트: API 의 `startDate`·`dueDate` = 화면 · `INVALID_SCHEDULE` 메시지와 막대 원위치 (FR-348) · 의존 관계 어긋남은 저장되고 경고 (아이콘 + 텍스트) 만 표시 (`warnings` 의 `DEPENDENCY_SCHEDULE_CONFLICT`) · 일정 없는 Task 는 미배치 목록 (`getTimeline`) · 브라우저 시간대 `America/Los_Angeles` 실행에서도 같은 날짜 (하루 밀림 없음).
- 언어: ko.
- **구현 메모(P5-T05, 2026-11-01)**: 한 흐름(`ganttFlow`)을 두 테스트로 — 프로젝트 기본 시간대(`Asia/Seoul`)와 `test.use({ timezoneId: 'America/Los_Angeles' })`, 계정 시간대는 둘 다 `Asia/Seoul`. 날짜는 빈 프로젝트의 `getTimeline().today` 기준 — 요구사항 정리 +6~+9, API 연동 +7~+10, 화면 설계 +12~+15(요구사항 정리 → 화면 설계 의존성, API 로), 출시 공지 날짜 없음. 첫 화면: 페이지가 받은 타임라인 응답의 `today` = 시드 기준 today, "오늘: …"·"일정 있는 업무 3개 · 일정 없는 업무 1개"·grid 이름, 막대마다 접근 이름(제목·기간·일수·상태)·`data-start`·`data-due` = API. **K-4**: "오늘로 이동" → Tab → 첫 막대 → ↓ → Enter → 대화상자(시작일 자동 포커스, min/max D-063) → 날짜 입력 → `tabTo` 저장 → Enter → `PATCH …/schedule` 200·저장 알림·같은 막대에 포커스. **이동** +2일(막대 가운데, `hover` 뒤 누름 — 너비 그대로 왼쪽 +56 px)·**끝 끌기** +2일(오른끝 −3 px — 왼쪽 그대로 너비 +56 px). **시작 > 마감**: 대화상자에서 시작일을 마감 +3 → 저장 → 마감일 `aria-invalid` + `validation:scheduleOrder`, `PATCH` 0건, 입력 유지 → 같은 날짜를 API 로 → 422 `INVALID_SCHEDULE`, `version` 불변 → 취소 → 막대 위치·날짜 그대로(§3.4 메모 — 서버 문구가 화면에 나오는 경로 없음). **의존 어긋남**: 요구사항 정리를 +3일 더 → 200 저장, 화면 설계 막대 옆 경고(아이콘 svg + "일정 충돌")·접근 설명 "일정 충돌: 선행 업무 '…'의 마감일(…)보다 먼저 시작합니다."·툴바 "일정 충돌 경고 1건" → API `warnings` = 그 의존성 1건·`listTaskDependencies` `scheduleConflict` true. **409 원위치(추가)**: 다른 세션이 API 로 우선순위를 바꿔 `version` 을 올린 뒤 드래그 → 409 → 알림("다른 곳에서 먼저 변경… 막대를 원래 자리로… 최신 일정을 다시 불러왔습니다.")·막대 위치·날짜 = 원래(API 불변). 일정 없음 영역 "일정 없음 (1)"(링크 + "'…' 일정 지정"), grid 에 그 막대 없음, API `tasks` 순서(시작일 → 생성)·날짜 = 화면 → 새로고침 뒤 같음. axe 4화면 × 2 시간대. 가드: 날짜 포맷의 `timeZone: 'UTC'` 제거 → LA 만 빨강(GB-3).

#### E2E-09 마일스톤 및 의존성 관리
- 선행 데이터: 프로젝트 MANAGER 인 사용자 (흐름의 행위자), Task 3개 (A, B, C), 마일스톤 M2 와 거기에 연결된 Task X — API.
- 흐름: 마일스톤 M1 생성 (MANAGER) → Task 2개 연결 → M2 에 연결된 X 를 M1 에 연결 시도 → 안내에 따라 X 를 M2 에서 해제한 뒤 M1 에 연결 → 의존성 A→B, B→C 추가 → C→A 시도 → 의존성 삭제.
- 검증 포인트: X 연결 시도는 `TASK_ALREADY_IN_MILESTONE` 안내로 거부되고 X 는 **M2 에 그대로** (자동으로 옮기지 않는다 — D-047, AC-124 — API 재조회. 여러 Task 를 함께 보낸 요청의 원자성은 §13.6 통합 테스트) · 해제 후 연결하면 X 가 M1 에 연결 (UI 는 해제→연결을 한 번에 안내 — D-047) · 마일스톤 진행 표시 (`taskCounts.progress`) · 간트에 마일스톤 마커 (FR-126) · C→A 는 `DEPENDENCY_CYCLE` 메시지와 함께 거부되고 기존 의존성 유지 (API) · 삭제 후 API 반영.
- 언어: ko.
- **구현 메모(P5-T05, 2026-11-01)**: D-070 으로 화면은 "다른 마일스톤에 연결된 업무"를 **요청 전에** 묻는다 — 위 "`TASK_ALREADY_IN_MILESTONE` 안내로 거부"는 화면에서는 확인 단계, 서버의 409 는 API 헬퍼로 단언한다(E2E-04 방식). 시드: A 완료·B·C 할 일·X 진행 중(날짜 있음 — 간트 마커를 그릴 막대), M2(today+40)에 X 연결. 마일스톤 화면(뷰 내비) → "새 마일스톤" → 이름·마감일(min/max)·설명 → 201·알림 → 표 순서 M1(today+20) → M2, M1 "진행 중"·진행률 "—"·"0개", API `status` OPEN·`version` 0. "연결된 업무 보기" → "업무 연결" → 선택지 = A·B·C·"X (현재: M2)"(D-065 `TaskSummary.milestone`) → A·B → Escape(드롭다운만 닫힘) → 연결 200·알림 → 패널 B·A(최신순), 진행률 50%, API 일치. X 고름 → "연결" → **POST·DELETE 0건**으로 확인 단계("이미 다른 마일스톤에 연결된 업무가 있습니다"·"'X' — 현재 'M2'"·질문) → "돌아가기" → X 는 M2(API 2곳) → API 로 M1 에 X 연결 → 409 `TASK_ALREADY_IN_MILESTONE`, X 그대로 → "연결" → "해제하고 연결" → `DELETE /milestones/{M2}/tasks/{X}` 204 → `POST /milestones/{M1}/tasks` 200 → 패널 X·B·A, M2 비고 M1 = A·B·X. 진행률 M1 33%(1/3)·M2 "—", API `taskCounts`(1·1·1·0, progress ≈ 1/3·null). 간트: "마일스톤 (2)" 목록 "이름 — 날짜" 둘, 축의 M1 마커(`title` "마일스톤 …, 목표일 …", 아이콘 + 이름), API `Timeline.milestones` 순서·`taskCounts` = 마일스톤 목록(D-064). 의존성(업무 상세 "의존 관계" 섹션): B 에 선행 A, C 에 선행 B(201·알림·목록 링크·삭제 버튼, B 상세에 "'M1'에 연결돼 있습니다") → A 에 선행 C → 422 `DEPENDENCY_CYCLE`(허용 목록 등록) → 선택 상자 `aria-invalid` + 설명에 코드 문구, A 의 후행 B 유지 → API 간선 정확히 A→B·B→C → A 에서 "의존 관계 삭제: 'B'" → 204·알림·"후행 업무가 없습니다." → API A 비고 B→C 남음. axe 7화면. 가드: 확인 단계를 건너뛰게 하면 빨강("요청 0건" + 자동 감시 409 — GB-4), 순환 거부를 선택 상자 밖에 표시하게 하면 빨강(GB-7).

#### E2E-10 댓글 및 파일 첨부
- 선행 데이터: 프로젝트에 A (MANAGER), B (MEMBER), C (VIEWER), Task 1개 — API.
- 흐름: A 댓글 → B 답글 → (답글에 답글 UI 없음) → A 수정 ("수정됨" 표시) → B 화면에 A 댓글 수정 메뉴 없음 → PNG 첨부·미리보기 → PDF 첨부·다운로드 → `.html`·`.svg` 첨부 시도 → C 가 자기 댓글에 첨부 → 댓글 삭제.
- 검증 포인트: 작성자 표시 정확 · `<script>alert(1)</script>` 댓글이 텍스트로 보이고 `dialog` 이벤트 없음 · 다운로드 파일 이름 (한글)·크기 일치 (`download.suggestedFilename()`) · 차단 형식 → `FILE_TYPE_NOT_ALLOWED` 메시지 · PDF 에는 미리보기 버튼 없음 (`previewable=false`) · 삭제 후 "삭제된 댓글" 자리표시·답글 유지 · C: 미리보기 가능, Task 첨부 업로드 컨트롤 없음 (API 강제 시 403 `ACCESS_DENIED`), 자기 댓글 첨부는 가능.
- 언어: ko.
- **구현 메모(P6-T05, 2026-11-02)**: 세 사람이 각자 브라우저(가입 = 그 브라우저 로그인) — A(MANAGER·소유자)·B(MEMBER)·C(VIEWER), Task 는 담당자·참여자 없이 API 로. ① A 댓글 → 글(article) 이름 = `comment:item.label`(작성자 + **계정 시간대의 작성 시각** — 응답의 `createdAt` 을 앱과 같은 포맷으로), 새 글에 포커스, "댓글 1개(답글 제외)", API 의 `author.id` = A(AC-201). ② B 답글은 **키보드만**(K-5: "답글" 포커스 + Enter → 답글 입력에 포커스 → 입력 → Tab → "답글 등록" → Enter) → 답글 목록 `comment:list.repliesLabel` 안의 답글 글 — 답글에는 "답글" 버튼 없음·B 자신의 수정·삭제는 있음, B 화면의 A 댓글에는 수정·삭제·첨부 버튼 없음, API `parentCommentId` = A 댓글·작성자 = B(AC-202). ③ B 가 `<script>alert(1)</script><img src=x onerror=alert(2)>` 를 댓글로 — 저장 원문 그대로, 글 안에 그 문자열이 텍스트로 있고 `script`·`img` 요소 0(AC-203); 세 브라우저 모두 `dialog` 리스너를 걸어 끝에 0건 단언. ④ A 가 돌아와 새로고침(헤더 `알림 (읽지 않은 알림 1개)` — B 의 답글이 A 에게 `COMMENT_REPLIED`) → 수정(입력에 포커스·원문) → `PATCH` 200·`version`+1 → "수정됨 (시각)" + 새 본문, 포커스는 "수정" 버튼으로 → B 새로고침: 새 본문·"수정됨", 수정·삭제 버튼 여전히 없음(AC-205). ⑤ A 가 Task 에 PNG(48×48 실제 이미지) — 응답 메타데이터(AC-221: 이름·`image/png`·실제 바이트 수·`previewable`·업로더), 표 행의 크기(앱 포맷)·형식·올린 사람·시각, "미리보기: 설계도.png" → 대화상자 이름 = 파일 이름, `img.naturalWidth` = 48 → 닫기 → 미리보기 버튼에 포커스 복귀; `page.request` 로 미리보기 응답 = 원본 바이트 + `image/png`·`nosniff`·CSP `sandbox; default-src 'none'`·`inline`·`no-store`(AC-225 — 프록시 경유). ⑥ A 가 자기 댓글에 `회의록 최종.pdf` — 댓글의 "이 댓글의 첨부 파일" 목록과 표("댓글 첨부" 표시)에 있고 **미리보기 버튼은 어디에도 없음**, 다운로드: 저장 이름 = 한글 원래 이름·바이트 동일, 응답 `attachment; filename*=UTF-8''…`(AC-226), API 미리보기 422 `PREVIEW_NOT_SUPPORTED`. ⑦ `.html`·`.svg` 를 **한 번에** 골라 업로드 둘 → 둘 다 415 `FILE_TYPE_NOT_ALLOWED` → 파일마다 `role=alert` 안내("'안내문.html' 파일을 올리지 못했습니다. 허용되지 않는 파일 형식입니다…"), API 목록 불변 → 안내 닫기 → "파일 첨부" 에 포커스. ⑧ C: 열람자 안내 문구, "파일 첨부" 없음, 남의 파일 삭제 버튼 없음, PNG 미리보기 가능(Esc 로 닫힘), C 의 댓글 → "이 댓글에 파일 첨부" 를 **포커스 + Enter** 로 → TXT 201(AC-228), 남의 댓글에는 답글만, API 로 Task 업로드 강제 → 403 `ACCESS_DENIED`·목록 불변. ⑨ A 가 자기 댓글 삭제(확인 대화상자) → `DELETE …?version=<수정 뒤 version>` 204 → 자리표시 글 "삭제된 댓글"("삭제된 댓글입니다.", 버튼 없음, 포커스) + `comment:list.deletedRepliesLabel` 아래 B 답글 유지, 본문·PDF 링크가 화면에서 사라짐, API `deleted=true·body=null·attachments=[]`·답글 유지·첨부 목록에서 PDF 빠짐·**올린 A 에게도** 다운로드 404(AC-206). ⑩ "활동 이력" 탭(`?tab=activity`) — 첨부 추가 3·삭제 1·생성 문장, 어느 댓글 본문도 화면·API 이력에 없음(D-046). axe 8화면(§11). 가드: §13.7 GB-1 ~ GB-3.

#### E2E-11 지연 업무 대시보드 확인
- 선행 데이터: 먼저 `GET /dashboard/overview` 로 U (시간대 `Asia/Seoul`) 의 `today`·`dueSoonDays` 를 읽고, 그 값 기준으로 U 담당 Task — 지연 (`today − 3`) 1, 마감 임박 (`today + 1`) 1, `today − 3` 이지만 DONE 1, CANCELLED 1, 보관된 지연 1. U 가 접근할 수 없는 프로젝트 (다른 사용자 소유) 의 지연 Task.
- 흐름: 대시보드 → 지연 업무 → 항목 → Task 상세.
- 검증 포인트: 지연 1건·임박 1건 (DONE·CANCELLED·보관·비접근 제외) · 지연·임박 표시가 텍스트 라벨 + 아이콘 (FR-262) · 진행률 = 시드로 계산한 값 · 비접근 프로젝트의 이름·Task 제목이 화면 텍스트에 없음 · 화면 수치 = API 수치.
- 날짜: 서버 시계를 조작하지 않는다 (§3.2). 경계 (`today`·`today + dueSoonDays`·그 다음 날) 는 통합 테스트가 맡는다.
- 언어: ko.
- **구현 메모(P7-T04, 2026-11-07)**: 세 사람 — U(브라우저, 시간대 `Asia/Seoul`)·C(같은 팀 프로젝트의 MEMBER — API 만)·O(다른 사람 — API 만), 표시 이름은 U < C 로 정렬되게. ① U 의 `today`·`dueSoonDays` 를 overview 로 한 번 읽는다(시드·기대값 모두 이 값 — 기계 날짜 없음). ② **빈 대시보드**(AC-246): 착지 요청 5개 = 정확히 그 경로·쿼리, 모두 200 · "오늘: …" = 서버 `today` · "배정된 업무가 없습니다"(타일 없음)·"지연된 업무가 없습니다."·"마감이 임박한 업무가 없습니다."·빠른 추가 입력 · 프로젝트 카드 1개(가입 때 생긴 기본 프로젝트, "—", 막대 없음) · axe. ③ **시드(API)**: U 의 팀 프로젝트 P1 — U 담당 시작 전 2(지연 `today − 3` 1 포함)·진행 중 3(임박 `today + 1` 1 포함)·완료 4(`today − 3` 1 포함)·취소 5(`today − 3` 1 포함)·보관한 지연 1, C 담당 지연(`today − 5`) 1; U 의 보관 프로젝트 P2 에 U 담당 지연 1; O 의 워크스페이스(U 는 워크스페이스 구성원이지만 프로젝트 비구성원 — D-013)의 O 프로젝트 P3 에 지연 1(O 의 대시보드에는 보인다 — 데이터는 있다). 기대값은 시드 정의에서 테스트가 직접 계산(`countsOf` — 보관 제외, 완료·취소 분리, 진행률 = 완료 ÷ (전체 − 취소), 지연 = 열린 것 중 `today` 전, 임박 = 열린 것 중 `today … today + dueSoonDays`). ④ **대시보드**(자정 가드 뒤, 페이지가 받은 `today` 도 확인): 타일 라벨·숫자 = 시드(14·2·3·4·5·1·1 — 숫자를 서로 다르게 골라 칸이 바뀌면 드러난다), 지연·임박 타일에 아이콘, 임박 안내 문장 · 지연 표: 열 머리 5개·마감일 `aria-sort=ascending`, 행 [C 의 것(5일), U 의 것(3일)] — 프로젝트 링크·담당자·마감일 + "지연" + 아이콘·지연 일수(서버 `today` − 마감일)·제목 링크 `/tasks/{id}`, "총 2개" · 임박 표 1행(프로젝트·상태 "진행 중" + 분류 title·날짜 + "마감 임박" + 아이콘, "지연" 없음) · 프로젝트 카드 2개 — P1 진행률 `aria-valuenow` 40·"40%"(4 ÷ (15 − 5) — 취소를 완료로 세면 60 %, 취소를 분모에 두면 27 %, 보관을 세면 36 %)·"업무 15개 · 완료 4개"·워크스페이스 이름, 기본 프로젝트 "—", "총 2개", P2·P3 카드 없음 · P2·P3 의 이름·Task 제목과 보관 Task 제목이 문서 어디에도 없음(`page.content()`), 늦은 완료·취소 Task 가 지연·임박 표에 없음(AC-262) · axe. ⑤ **API 대조**: overview(`projectCount` 2, `myTasks` = 시드, `allTasks` = P1 시드), `listOverdueTasks` [C, U]·`listMyTasks?dueSoon=true`·`listProjects` 의 `taskCounts` = 화면, 그 응답 본문에 P2·P3 문자열 없음. ⑥ **"내 담당만"**(AC-266): 스위치 → 요청 `assigneeId=<U>` 200·주소 `/?overdueMine=true`·체크됨·U 의 1행·"총 1개" = API → 새로고침 유지 · axe → 키보드로 끄면(포커스 + Space — K-6) 주소 `/`·체크 해제·다시 2행. ⑦ 지연 항목 링크 → `/tasks/{id}`(SCR-14, AC-265): 제목·마감일 값·API `overdue` true. ⑧ **내 업무**(SCR-05): 기본 5행 = 마감일 → 우선순위 순서(시드로 계산) = API, 라벨·아이콘은 각 행의 서버 `overdue`/`dueSoon` 그대로(AC-264) · axe → "완료·취소 포함" 14행 = API 순서, 늦은 완료·취소 행에 "지연" 없음 · axe. ⑨ **개요 탭**(SCR-08 — 대시보드의 프로젝트 카드 링크로): 진행률 40·"업무 현황" 목록 "전체 15"…"마감 임박 1" · "상태별 업무" 3·3·4·5(보드 순서, 활성 상태 전부) · "담당자별 업무 수" [U(14·2·3·4·5·1·1·44%), C(1·1·0·0·0·1·0·0%)] · axe · `getProjectDashboard` = 시드, Σ 상태별 = Σ 담당자별 = 전체(D-081 한 시점). ⑩ 끝에 자정 가드 한 번 더. 가드: §13.8 GB-1 ~ GB-5.

#### E2E-12 권한 없는 리소스 접근 시도
- 선행 데이터: A 의 팀 워크스페이스·프로젝트·Task·첨부. B = 다른 워크스페이스 사용자, N = 같은 워크스페이스 비구성원, V = VIEWER.
- 흐름: B·N 이 A 의 프로젝트·Task URL 을 직접 입력 → (Phase 6 확장) 첨부 다운로드 URL 직접 요청 → 로그아웃 상태로 보호 URL → 로그인 후 원래 URL 복귀 → `returnTo` 에 외부 주소를 넣은 로그인 URL → V 가 Task 편집 시도.
- 검증 포인트: "찾을 수 없거나 접근 권한이 없습니다" 화면이 존재하지 않는 ID 의 화면과 같음 (FR-347) · 다운로드 404 `RESOURCE_NOT_FOUND` · 비로그인 → 로그인 화면, 로그인 뒤 접근 가능한 원래 URL 로 복귀 · 외부 `returnTo` (`https://evil.example`, `//evil.example`) 는 대시보드로 (V-15) · V: 편집 컨트롤 숨김·비활성, API 강제 요청 → 403 `ACCESS_DENIED` 안내 · 자동 감시 (일부러 일으킨 4xx 는 제외 목록).
- 언어: ko·en.
- **구현 메모(P6-T05, 2026-11-02) — Phase 6 단계**(ko·`@en`, 같은 테스트의 한 step — "비구성원 N" 단계 뒤): 소유자 A 가 Task 에 PNG·PDF 를 API 로 올려 둔다(첨부는 Task `version` 을 바꾸지 않는다 — 뒤 단계의 `version` 단언 그대로). 대조군: A 는 preview·download 4개 주소 모두 200(PDF preview 만 422 — AC-225). B(다른 워크스페이스)와 N(같은 워크스페이스 비구성원)이 각 주소를 **주소창으로 직접 열면** 404 — 화면 텍스트에 파일 이름·Task ID·Task 제목·프로젝트 이름 없음, API 본문 `RESOURCE_NOT_FOUND` 이고 **없는 무작위 ID 의 404 와 같은 본문**(traceId·instance 제외 — PDF 의 preview 도 422 가 아니라 404: 접근 판정이 형식보다 먼저, TS-10), 로그아웃 상태 4개 모두 401 `AUTHENTICATION_REQUIRED`·본문에 파일 정보 없음(AC-227). 404 의 `instance` 는 요청 경로라 첨부 ID 를 "비밀" 로 보지 않는다(§3.4 Phase 6 메모). 가드: §13.7 GB-6.
- **구현 메모(P3-T04, 2026-10-31)**: Phase 6 첨부 단계 제외. B(다른 워크스페이스)는 실제 프로젝트·Task ID, 무작위 UUID, UUID 형식이 아닌 ID, AC-344 주소(`/projects/{p}/tasks/{t}` → `/tasks/{t}`) 모두 같은 화면(`main` 텍스트·문서 제목 동일)이고 API 404 본문(traceId·instance 제외)도 같다 + 워크스페이스 ID 로 목록 요청 404(V-14). N(같은 워크스페이스 비구성원)은 프로젝트 목록이 비고 같은 화면. 비로그인 → `/login?returnTo=…` → V 로그인 → 원래 Task URL. V 는 구성원으로 시작해 **편집 중 열람자로 강등**(추가 단계) → 저장 403 `ACCESS_DENIED` 안내 → 화면이 읽기 전용으로 바뀜; 새로 읽은 열람자 화면은 편집 입력 전부 비활성·저장/참여자 편집/하위 추가/보관 버튼 없음, 프로젝트 화면에 새 업무·구성원 추가·설정 탭 없음; API 강제(PATCH·참여자 PUT·보관·생성) 모두 403, Task 불변. 외부 `returnTo` 3종(`https://evil.example`·`//evil.example`·`javascript:alert(1)`) → 대시보드, 외부 요청·dialog 0.

#### E2E-13 영어로 전환 후 주요 흐름 실행
- 선행 데이터: 새 사용자 (ko 기본).
- 흐름: 계정 설정에서 English 선택 (`updateCurrentUser`, 새로고침 없이 즉시 전환 — FR-323) → 새로고침·재로그인 후 유지 확인 → 프로젝트 생성 → Task 생성 (담당자·마감일) → 칸반 상태 변경 → 댓글 → 대시보드 → 한국어로 복귀.
- 검증 포인트: 화면 크롬에 한글·번역 키 원문 없음 (§10 I-8) · 날짜·숫자가 en 형식 · 상태 이름 = `nameEn` · 서버 오류 코드의 영어 메시지 (일부러 `INVALID_SCHEDULE` 을 유발) · 한국어 복귀 정상.
- 언어: en (전환 흐름 자체가 검증 대상).
- **구현 메모(P8-T13, 2026-11-10)**: `en` 프로젝트 전용 + `test.use` 로 저장된 언어 없는 브라우저(첫 방문). 비로그인 `/login` 한국어·`<html lang=ko>` → English 선택 즉시(창 표식으로 새로고침 없음 확인) 영어·`lang=en` → 새로고침 뒤에도 영어 (AC-321). ko 계정 화면 로그인 → 한국어 → 설정 `settings:language.label` 에서 English → `PATCH /auth/me` 200 `locale=en`, 새로고침 없이 영어 → 새로고침 → 로그아웃 → 저장 없는 다른 브라우저에서 로그인 화면 한국어, 로그인 뒤 영어. 팀 워크스페이스(API)에 화면으로 프로젝트 생성 → 업무 생성(기본 상태 `nameEn`) → 담당자 = 본인·우선순위 High·마감일 `2099-06-15` 저장, API 코드 `HIGH`·상태 ID 그대로 (AC-324·AC-327). `INVALID_SCHEDULE`: 화면은 날짜 순서를 먼저 검사하므로 `page.route` 로 저장 요청의 `startDate` 를 마감 뒤로 바꿔 보낸다(검사를 건너뛴 클라이언트) → 실제 서버 422 `INVALID_SCHEDULE` → 화면에 `apiErrors:code.INVALID_SCHEDULE` 영어 문구, `main` 에 원시 코드 없음, Task 불변 (AC-328 화면 부분). 칸반 열 제목·상태 메뉴 = `nameEn`, 상태 변경 PATCH 200·영어 안내. 댓글 → 글 이름이 영어 시각(계정 시간대). 대시보드 "My assigned tasks" 수(1·0·1·0·0·0·0) → "See all my tasks" → 행의 마감 `Jun 15, 2099`·상태 `nameEn`. 설정에서 한국어로 복귀 → 새로고침 없이 한국어·API `locale=ko`. 화면마다 `checkScreen`(axe·원시 키) + 크롬(헤더·내비·`main` 의 제목·버튼·라벨) 한글 0 — 예외: 언어 선택기의 "한국어"(자기 언어로 쓴 언어 이름)와 가입 로케일로 저장된 기본 프로젝트 이름(D-043). AC-327 의 역할("Viewer")·알림 문구는 이 흐름에 없다. 가드: 보드 열 이름을 `ko` 로 기대 → 빨강 → 원복(sha1 일치). 실행: en 1 passed (21.6s).

#### (필수 13 밖) SCR-16 알림 흐름 — `e2e-notifications.spec.ts` (Phase 6, P6-T05)
- 선행 데이터: A (MANAGER — API 만 사용), B (MEMBER — 브라우저), 담당자·참여자 없는 Task 1개 (API).
- 흐름 (ko, 2026-11-02 구현): 알림 없음 — 헤더 `알림` (숫자 없음)·"새 알림이 없습니다"·"모두 읽음으로 표시" 비활성, 미읽음 0 → A 가 B 를 담당자로 (`updateTask`) → B 대시보드 (마운트 시 조회 — 폴링 60초라 이동·새로고침으로 확인) → 헤더 `알림 (읽지 않은 알림 1개)`, 보이는 숫자 "1"; API 1건 `TASK_ASSIGNED`·미읽음·`actor` = A·Task·프로젝트 요약·`commentId` null, **A 에게는 0건** (행위자 제외 — AC-283) → 헤더 링크 → 목록 1항목: `notification:type.TASK_ASSIGNED` 문구 링크·"읽지 않음"·"프로젝트: …"·시각 (계정 시간대)·"읽음으로 표시: …" → A 가 그 알림 ID 로 읽음 처리 → 404 `RESOURCE_NOT_FOUND`, B 의 것은 미읽음 그대로 (AC-288) → 링크 클릭 → `POST …/read` 204 → `/tasks/{id}` → 헤더 `알림`·API 읽음·`readAt`·미읽음 0 → B 가 화면에서 댓글 → A 가 그 댓글에 답글 (API) → 새로고침 → 헤더 1개 → API 최신순 [`COMMENT_REPLIED` 미읽음 (`commentId` = 답글), `TASK_ASSIGNED` 읽음] **딱 2건** — 답글은 B 의 Task 에 단 댓글이기도 하지만 `TASK_COMMENTED` 는 생기지 않는다 (한 사건에 수신자당 하나·`COMMENT_REPLIED` 우선 — AC-284), A 는 여전히 0건 → 목록 2항목 순서·읽음 표시 → "읽지 않은 알림만 보기" → 주소 `?unreadOnly=true`·1항목, 새로고침에도 체크·1항목 → "모두 읽음으로 표시" → `POST /notifications/read-all` 204·"모든 알림을 읽음으로 표시했습니다."·"읽지 않은 알림이 없습니다."·헤더 `알림`·버튼 비활성, API 미읽음 0·전부 읽음 → "모든 알림 보기" → 주소에서 빠지고 2항목.
- axe 3화면 (알림 없음·미읽음 1·모두 읽음 뒤). 가드: §13.7 GB-4.
- 언어: ko.

### 5.5 위키 (Phase 9 — 카드 W1~W14) AC → 테스트 위치·태그 (P-12)

v1.0 뒤 첫 기능(ADR-013, D-123~D-127). 검증 수준이 API·DB·UNIT·UI·E2E·CONTRACT 인 위키 AC 는 모두 태그된 테스트가 있다(JUnit `@Tag("AC-nnn")` — ArchUnit 은 `@ArchTag`, Vitest 는 `describe`/`it` 이름의 `AC-nnn`, Playwright 는 `tag: ['@AC-nnn']`). AC-352(문서)·AC-376(게이트)·AC-377(문서)은 태그 대상이 아니고 문서 grep 과 팩토리 게이트 기록으로 검증한다. 대조: 2026-12-05 W14 — 테스트 소스 grep(아래 표), 태그 없는 위키 AC 0.

| AC | 수준 | 태그된 테스트 |
|---|---|---|
| AC-353 | CONTRACT | `WikiContractPhaseTest`(W14 — 태그 wiki 15개 = 단계 9·`implemented`), 구현 매핑 대조는 `ContractDriftTest` |
| AC-354 | DB | `WikiSchemaMigrationTest` |
| AC-355 | UNIT | `ArchitectureRulesTest`(`@ArchTag` — wiki 모듈 허용 목록) |
| AC-356 | API | `WikiPageAccessIntegrationTest`·`WikiTrashAccessIntegrationTest` · E2E-15 |
| AC-357 | API | `WikiPageTreeIntegrationTest` |
| AC-358 | API | `WikiPageMoveIntegrationTest`·`WikiPageLockIntegrationTest` |
| AC-359 | API | `WikiPageTreeIntegrationTest` |
| AC-360 | API | `WikiTrashIntegrationTest` · E2E-15 |
| AC-361 | API | `WikiTrashAccessIntegrationTest`·`WikiContentIntegrationTest`·`WikiContentBodyTest`·`StreamingWikiDocumentCodecTest` |
| AC-362 | API | `WikiContentIntegrationTest`·`StreamingWikiDocumentCodecTest` |
| AC-363 | API | `StreamingWikiDocumentCodecTest`·`WikiLinkPolicyTest` · 웹 `url-policy.test.ts` |
| AC-364 | API | `WikiContentIntegrationTest`·`StreamingWikiDocumentCodecTest` |
| AC-365 | API | `WikiFileUploadHttpIntegrationTest`·`WikiFileApiIntegrationTest`·`WikiFileLimitIntegrationTest`·`WriteRateLimitIntegrationTest` |
| AC-366 | API | `AttachmentOrphanCleanupIntegrationTest` |
| AC-367 | API | `WikiFilePurgeIntegrationTest` |
| AC-368 | UI | `WikiTree.test.tsx`·`WikiPages.test.tsx` · E2E-15 |
| AC-369 | UI | `WikiTreeMove.test.tsx` · E2E-15 |
| AC-370 | UI | `WikiEditor.test.tsx` · E2E-15 |
| AC-371 | UNIT | `no-html-rendering.test.ts`·`schema-drift.test.ts`·`url-policy.test.ts`·`WikiEditor.test.tsx` · `WikiSchemaFixtureRoundTripTest` |
| AC-372 | UNIT | `clean-html.test.ts`·`tsv.test.ts`·`wiki-paste.test.ts`·`schema-drift.test.ts`·`WikiEditor.test.tsx` · E2E-15 |
| AC-373 | UI | `WikiFiles.test.tsx` · E2E-15 |
| AC-374 | UNIT | `wiki-markdown.test.ts`·`WikiEditorMarkdown.test.tsx`·`schema-drift.test.ts` |
| AC-375 | E2E | `e2e-15-wiki.spec.ts`(ko·en 각 2 테스트 — UX-01 뒤 각 3, 새 테스트는 아래 "위키 UX") |

#### E2E-15 위키 (W14)
- 트리: 팀 워크스페이스 소유자가 트리 안에서 "새 페이지"·"하위 페이지 추가" 로 3단계를 만들고(`aria-level` 1·2·3 + API 의 `parentId`), Alt+Shift+↑·↓·→ 로 형제 앞·뒤·앞 형제 아래로 옮기고(각 이동은 요청 200 과 트리 다시 읽기를 기다린다 — 이전 이동이 끝나기 전 키는 "아직 저장 중" 으로 거부된다), 마우스 끌기로 행 가운데(= 안)에 놓는다. 이동마다 API 로 다시 읽는다.
- 비구성원이 페이지 주소를 열면 "찾을 수 없거나 권한 없음" 화면(API 404 — D-010), 제목이 보이지 않는다.
- 자식이 있는 페이지를 휴지통으로(확인 대화상자의 "아래 1개" 문구) → 휴지통 화면 → 복원 → 원래 부모 아래.
- 편집기: 구성원이 소유자가 만든 페이지를 편집(FR-364) — `## `·`- `·`**…**` 입력 규칙, `www.` 주소 autolink(`https://…` 로 저장 — 서버가 받는다), Mod+Shift+S 는 취소선이고 저장하지 않으며 Mod+S 가 저장(W10 주기 2 N1), 도구 모음 "파일 올리기" → PDF 링크가 200·`Content-Disposition: attachment`·같은 바이트, PNG 끌어 놓기 → 이미지 노드(미리보기 `src`, 실제로 디코드됨), 합성 paste 이벤트(text/html = 단위 테스트의 Excel 픽스처를 Excel 이 쓰는 모양으로 — 모든 칸 `<td>`, `excelClipboardAsExcelWritesIt` (FU-01) + TSV text/plain) → 병합 셀 표(`colspan=2` 둘·`rowspan=2` 하나)이고 첫 행이 머리 행(편집기의 첫 행 `th` 2·`td` 0, 저장된 행 [tableHeader×2]·[tableCell×3]·[tableCell×2]·[tableCell×2] — D-136). 저장된 정규형 문서를 API 로 읽어 모두 확인하고 보기 화면에서 다시 본다.
- axe serious/critical 0: 트리(위키 홈)·휴지통·페이지 보기·편집기(표·이미지·링크가 든 상태).
- 환경 메모: Playwright `Desktop Chrome` 은 Windows 사용자 에이전트를 보내지만 `navigator.platform` 은 호스트 값(Mac 에서 `MacIntel`)이라 TipTap 의 Mod(⌘)와 편집기의 표시·단축키(Ctrl)가 어긋난다. 이 spec 은 `navigator.platform` 을 `Win32` 로 맞춰 에뮬레이트한 기기를 일관되게 한다(실제 브라우저는 스스로 일관).
- 사람 확인으로 남긴 것: 실제 Excel(Windows·macOS)·Google Sheets·LibreOffice·Firefox/Safari 클립보드.


- **UX-01 새 테스트(2026-12-13 — D-138, ko·en 각 1, `@AC-394`·`@AC-396`·`@AC-398`~`@AC-408`)**: 1280 × 800, API 로 팀 워크스페이스에 Parent › Child › Grandchild·Parent › Sibling·파일 하나가 있는 Leaf·Filler 40 을 만든다. 실제 마우스로 부모의 화살표를 두 번(`locator.click()`·`page.mouse`) → 접고 펴지만 주소 그대로·`POST …/move` 0; 2단계 노드의 `::before`/`::after` 는 `dotted`·`pointer-events: none`, 1단계는 `content: none`; 행 14px·min-height ≥ 28px, 화살표·"+"·"…"·머리 단추 셋·패널 토글·파일 토글 ≥ 24 × 24, 패널 토글은 "새 페이지" 와 같은 줄 맨 앞(가운데 높이 차 ≤ 2 px); `dragWithMouse` 중 중첩 행의 가운데·위쪽 → `data-drop` `inside`·`before` 이고 outline·box-shadow 가 `none` 이 아님, Escape → 옮김 0; 제목 누름 → 페이지 열림; "+"·"…" 불투명도 0(호버 아님)·1(호버·열린 페이지); "+" → 2단계 새 제목 입력·부모 펼침·주소 그대로 → Enter → API 로 자식 확인; 모두 펼치기/접기(포커스 유지, 접으면 1단계 42 개만) — 제목 필터 중에도; 키 안내는 트리의 접근 가능한 설명이고 상자 ≤ 1 × 1; 필터 접기(검색어 지움·포커스 토글)·펴기(입력란 포커스·빈 값); nav `position: sticky`·높이 ≤ 800 − 56, 트리 상자 `overflow-y: auto`·넘침, 휠은 트리만 스크롤(`window.scrollY` 그대로); 패널 접기 → nav ≤ 48 px·트리·휴지통 숨음·화면 열이 넓어짐·포커스 토글 → 새로고침 뒤에도 접힘 → 800 px 에서 한 줄 막대(높이 ≤ 60) → 펴면 펼친 가지·필터 글 그대로; 파일 접기(수는 보임) → 다른 페이지·편집기에서도 접힘. axe(`checkScreen`) 다섯 상태 — 연결선과 호버한 행, "+" 새 제목 입력, 필터 접힘, 패널 접힘, 파일 접힘. 이 테스트가 처음 잰 새 제목 입력의 axe `label-content-name-mismatch`(입력 옆 "저장"·"취소" 글자)는 아이콘 단추로 고쳤다(D-138).
- **UX-01 주기 2 새 테스트 둘(리뷰 R1·R2·R5 — D-138, ko·en 각 1)**: ① `@AC-401` — 1280 × 800 에서 패널의 "페이지 본문으로 건너뛰기" 링크에 포커스를 주고 `toBeInViewport` 와 그 가운데의 `document.elementFromPoint` 가 링크(또는 그 자식)인지 — 펼친 패널, Enter 로 화면 h1 에 포커스, 레일, 800 px 접힌 막대, 800 px 펼침. ② `@AC-401`·`@AC-403`·`@AC-405`, `test.use({ viewport: 360 × 740, hasTouch: true })` — 패널 토글 ≥ 44 px 이고 "새 페이지"와 상자가 만나지 않으며 같은 줄(가운데 차 ≤ 2 px), "새 페이지" 앞쪽 4 px 와 토글 가운데의 맨 위 요소가 각자 자신; 화살표를 눌러 펼친 2단계 마지막 자식의 눈금(`::after` top)·세로선 끝(`::before` height)이 행 높이(≥ 44)의 절반 ±1 px; 건너뛰기 링크가 맨 위; 1280 × 800 으로 넓혀(터치 그대로 — md 이상 배치) 토글 자리·연결선을 다시. 두 테스트 모두 고치기 전 CSS 에서 빨강이었다(링크 가운데의 맨 위 요소가 앱 머리 자리의 Mantine `Anchor` 링크, 토글과 "새 페이지" 상자가 겹침).
- **FU-02 새 테스트(2026-12-18 — D-139·D-138 FU-02 메모, F-UX01-2, ko·en 각 1, `@E2E-15`·`@AC-401`)**: 800 × 800, API 로 팀 워크스페이스에 Parent › Child. 앱 머리의 메뉴 단추로 내비게이션 서랍을 열고(닫기 단추 `aria-expanded="true"`, 서랍 `navigation` 보임) 위키 패널의 "페이지 본문으로 건너뛰기" 링크에 포커스 — 서랍은 그대로 보인다. 재기 전에 서랍이 다 열려 멈출 때까지 기다린다(`untilAtRest` — 서랍 자신의 전환·애니메이션이 하나도 돌지 않고(`getAnimations()`) 상자가 두 번 잇따른 폴링에서 같을 때까지 `expect.poll`; 고정 대기 없음, 제한 시간 그대로): 서랍(AppShell navbar)은 `transform` 전환(Mantine 200 ms)으로 밀려 들어오는데 `toBeVisible()` 은 첫 프레임부터 참이라, 주기 2 게이트(ko)는 연 지 수십 ms 만에 재어 아직 겹침이 없었다. 서랍과 위키 패널 상자가 겹친 곳이 있고(없으면 실패), 그 가운데의 `document.elementFromPoint` 가 서랍 안이며, 링크 가운데의 맨 위 요소는 링크 자신이다(링크는 창 위쪽에 fixed — 머리 위, 서랍과 겹치지 않음). 옛 CSS(`calc(… + 1)` — 패널이 서랍과 같은 101 이고 DOM 에서 뒤)에서 ko·en 빨강, 새 CSS 에서 녹색. 그리고 위 ① 건너뛰기 링크 테스트에 태그 `@cross-browser-smoke` — `firefox-smoke`·`webkit-smoke` 가 함께 고른다(F-UX01-4 — 패널을 `:has()` 로 올림, NFR-141; 실행 결과 §13.9).

#### 위키 UX (UX-01 — D-138) AC → 테스트 위치·태그 (P-12)

FR-366·FR-362 개정의 AC-394~416(`acceptance-criteria.md` 위키 UX). 태그 규칙은 위와 같다(Vitest 는 `it` 이름의 `[AC-nnn]`, Playwright 는 `tag: ['@AC-nnn']`). AC-411·412(GATE)·AC-413~416(DOC)은 태그 대상이 아니고 팩토리 게이트·문서 grep·GIF diff 로 확인한다. AC-410(UNIT)은 새 태그 없이 기존 `tests/i18n/keys.test.ts`(모든 키의 ko·en 짝)와 lint 로 확인한다. 대조: 2026-12-13 UX-01 — 테스트 소스 grep(`apps/web/tests`·`apps/web/e2e` 의 `AC-394`~`AC-409`), 태그 없는 UI·E2E 수준 AC 0.

| AC | 수준 | 태그된 테스트 |
|---|---|---|
| AC-394 | E2E | E2E-15 UX-01 테스트(화살표 실제 마우스·제목 누름) |
| AC-395 | UI | `WikiTreeMove.test.tsx`(`setPointerCapture` 스텁 — 화살표 누름은 캡처 없음·제목 누름은 캡처, 고침을 빼면 빨강; 잎의 빈 화살표 자리; "+"·"…" 은 끌기를 시작하지 않음; 끌기 그림은 body 에 — 리뷰 R3) · `WikiTree.test.tsx`(열린 입력이 든 가지를 화살표·Left 로 접으면 입력이 끝나고 접은 행에 포커스 — 리뷰 R4) |
| AC-396 | UI | `WikiTree.test.tsx`("+" — 그룹 안 새 제목·POST 본문·주소 그대로·새 제목/이름 바꾸는 행에 없음) · E2E-15 |
| AC-397 | UI | `WikiTree.test.tsx`(탭 한 번·행 단추 `tabIndex -1`·화살표 `aria-hidden`) · 기존 `WikiTree.test.tsx`·`WikiTreeMove.test.tsx` 그대로 |
| AC-398 | UI | `WikiTree.test.tsx`(모두 펼치기/접기 — 필터 없이·필터 중; 2단계 이하의 열린 새 페이지·이름 바꾸기 입력은 모두 접기로 끝나고 단추가 포커스를 지킴 — 리뷰 R4) · E2E-15 |
| AC-399 | UI | `WikiTree.test.tsx`(접근 가능한 설명 = `VisuallyHidden`) · `WikiTreeMove.test.tsx`(소스 grep) · E2E-15(상자 ≤ 1 × 1) |
| AC-400 | UI | `WikiTree.test.tsx`(필터 접기·지움·포커스·다시 마운트) · `ui-prefs.test.ts` · E2E-15 |
| AC-401 | E2E | E2E-15(레일·새로고침·800 px 막대·상태 유지; 건너뛰기 링크 테스트 — 포커스 받은 링크가 펼침·레일·막대·폰에서 맨 위(`elementFromPoint`), 리뷰 R1 — FU-02 부터 Firefox·WebKit 스모크에도(`@cross-browser-smoke`); 열린 내비게이션 서랍 테스트 — 80em 아래에서 서랍이 패널 위, FU-02) · `WikiPages.test.tsx`(접기·숨긴 채 마운트·기억·스타일시트 — 포커스 동안 패널 z-index = 앱 z-index·`calc(` 없음(FU-02)·토글 자리) · `ui-prefs.test.ts` |
| AC-402 | UI | `WikiFiles.test.tsx`(토글·수·영역 이름·기본 펼침·편집기; 불러오는 중은 `role="status"`·라벨 없는 스피너 — 주기 2) · `ui-prefs.test.ts` · E2E-15(다른 페이지·편집기) |
| AC-403 | E2E | E2E-15(계산된 의사 요소 스타일; 폰·터치 테스트 — 44 px 행에서 눈금·세로선 끝이 행 가운데, 리뷰 R5) · `WikiTreeMove.test.tsx`(CSS grep — 색 리터럴·물리 속성 없음, 행 높이 변수) |
| AC-404 | E2E | E2E-15(`dragWithMouse` 중 `data-drop`·outline·box-shadow) · 기존 E2E-15 이동 |
| AC-405 | E2E | E2E-15(계산된 font-size·min-height·상자 ≥ 24; 폰·터치 테스트 — 360 × 740·1280 × 800 `hasTouch` 에서 44 px 토글이 "새 페이지"와 만나지 않음, 리뷰 R2) · `WikiTreeMove.test.tsx`(CSS) |
| AC-406 | E2E | E2E-15(불투명도 0 → 1) · `WikiTreeMove.test.tsx`(호버 없는 기기·움직임 줄이기 CSS) |
| AC-407 | E2E | E2E-15(sticky·높이·`overflow-y`·휠) · `WikiPages.test.tsx`(스타일시트) |
| AC-408 | E2E | E2E-15(`checkScreen` 다섯 상태, ko 다크·en 라이트) · `WikiTree.test.tsx`(새 제목·이름 바꾸는 항목 안에 이름 밖 글자 없음) |
| AC-409 | UI | `WikiTree.test.tsx`(2,000 페이지 모두 펼치기 — Menu·tooltip 0, 패널 안 Popover 0) · `WikiTreeMove.test.tsx`(import grep) |
| AC-410 | UNIT | `tests/i18n/keys.test.ts` · `npm run lint` |
| AC-411 | GATE | 태그 대상 아님 — `git diff --stat e6d0b05` (`package*.json`·`apps/api`·`contracts/`·`database/` 0) |
| AC-412 | GATE | 태그 대상 아님 — lint·typecheck·`npm run test`·build·팩토리 게이트(E2E 전체 포함) |
| AC-413~416 | DOC | 태그 대상 아님 — 문서 grep(요구·결정·이 절·현황·CLAUDE.md·README), GIF 12·13 diff |

### 5.6 WBS (Phase 9 — 카드 WBS-01~14) AC → 테스트 위치·태그 (P-12)

v1.0 뒤 둘째 기능(ADR-014, D-128~D-134). 검증 수준이 API·DB·UNIT·UI·E2E·CONTRACT 인 WBS AC 는 모두 태그된 테스트가 있다(위키 §5.5 와 같은 태그 규칙 — JUnit `@Tag("AC-nnn")`, Vitest 는 `describe`/`it` 이름의 `AC-nnn`, Playwright 는 `tag: ['@AC-nnn']`). AC-389(PERF — 기록)·AC-392(GATE)·AC-393(DOC)은 태그 대상이 아니고 perfTest 기록·팩토리 게이트·문서 grep 으로 확인한다(표 끝 세 행). 대조: 2026-12-08 WBS-14 — 테스트 소스 grep(`apps/api/src/test` 의 `@Tag("AC-378")`~`@Tag("AC-388")`, `apps/web/tests` 의 `AC-390`, `apps/web/e2e` 의 `@AC-391`), **태그 없는 WBS AC 0**. 첫 판(WBS-01)의 계획 이름과 다른 것: AC-378·379 의 태그는 새 `TaskHierarchyMigrationTest` 가 갖는다(계획에 적은 마이그레이션 클래스도 V11 을 본다) · AC-390 의 `use-tree-moves.test.ts` 는 `tree-moves.test.ts`.

| AC | 수준 | 카드 | 태그된 테스트 |
|---|---|---|---|
| AC-378 | DB | WBS-02 | `TaskHierarchyMigrationTest#schemaAfterV11` (태그) · V11 을 함께 보는 `MigrationFilesTest`·`MigrationHistoryTest`·`SchemaSnapshotTest`·`TaskConstraintsTest`·`ContractEnumAlignmentTest` |
| AC-379 | DB | WBS-02 | `TaskHierarchyMigrationTest#backfillsSiblingOrderAndParentDates` (V10 까지 적용한 DB + 한 단계 부모 시드 — 보관된 부모와 그 함께 보관된·스스로 보관된 자식 포함 → V11) |
| AC-380 | API | WBS-04·WBS-05 | **자손 한도의 같은 뿌리·다른 뿌리 경우**(WBS-01 I1): 부모 변경 `TaskUpdateIntegrationTest#reparentingWithinAFullRootSucceedsButIntoAnotherFullRootIsRejected` · 이동 `TaskMoveIntegrationTest#theDescendantLimitAppliesOnlyWhenTheSubtreeEntersAnotherRoot` — 자손 1,999 인 뿌리 R 안에서 옮기기 **200**(R 의 자손 1,999 그대로)·같은 하위 트리를 자손 1,999 인 다른 뿌리 R2 아래로 **422 `LIMIT_EXCEEDED`**(R2 의 대상 부모는 자식 &lt; 200·깊이가 맞아 자손 한도만이 이유 — WBS-01 L1), 생성 `TaskCreateIntegrationTest#aRootHoldsAtMostOneThousandNineHundredNinetyNineActiveDescendants`, 순수 규칙 `TaskHierarchyTest#theDescendantLimitAppliesOnlyWhenTheSubtreeEntersAnotherRootsTree`. 그 밖: `TaskHierarchyIntegrationTest`(WBS-04 — 여러 단계 부모·다른 프로젝트·자기 자신·순환 422, 201번째 자식 422 `LIMIT_EXCEEDED` — 보관 포함)·`TaskCreateIntegrationTest`(WBS-04 — 5단계 201·6단계 422, 뿌리의 2,000번째 보관되지 않은 자손 422 `LIMIT_EXCEEDED` — 대상 부모는 자식 &lt; 200·깊이가 맞아 자손 한도만이 이유)·`TaskUpdateIntegrationTest`(WBS-04 — 자손 1,999 인 뿌리 R 의 자손 S 를 **R 안의 다른 부모 아래로 200**(같은 뿌리 — 자손 한도를 보지 않는다, R 의 자손 1,999 그대로)·같은 S 를 **자손 1,999 인 다른 뿌리 R2 아래로 422 `LIMIT_EXCEEDED`**(R2 의 대상 부모는 자식 &lt; 200·깊이가 맞음 — WBS-01 L1)·순환·깊이·새 조상 의존성 422, 낡은 version + 다른 프로젝트 부모 422)·`TaskHierarchyConcurrencyIntegrationTest`(다른 프로젝트 부모 — 무작위 UUID 와 같은 422, `LockWaits`)·`TaskMoveIntegrationTest`(WBS-05 — 판정 순서 — 낡은 version + 다른 프로젝트 부모 422·낡은 version + 자기 자신 부모 409·`afterTaskId` = `taskId`, 두 실패가 함께일 때 트리 규칙 순서(모양 → `afterTaskId` → 보관된 부모 409·자식 200), 빠진 속성 400 위치별 `REQUIRED`, 같은 뿌리 안 이동 200·다른 뿌리 422, 성공 경로 — 자리·version·활동·같은 자리·하위 트리) |
| AC-381 | API | WBS-03~WBS-06·WBS-14 | `HierarchyMoveRaceSecurityTest`(WBS-14 — `moveTask` 두 이동의 순환 경쟁·최대 깊이 생성 ∥ 부모를 깊게 하는 이동, 각 50회: 고리 0·6단계 0)·`TaskHierarchyConcurrencyIntegrationTest`·`TaskLockOrderIntegrationTest`(50회 + `LockWaits` 결정적 경우 — 조상 `id` > 자손 `id` 쌍의 마일스톤 연결 ∥ 사슬 잠금, WBS-03 보관 연쇄 → WBS-06 집계 사슬. WBS-05 — 50회 보관 연쇄 ∥ 잎 일정 변경 ∥ 마일스톤 연결 경쟁에 `moveTask` 를 더함: 회마다 번갈아 부모 바꾸기(가운데 노드를 다른 최상위 아래로)·같은 값 두 형제 사이로(묶음 전체 다시 매기기 — 같은 값은 SQL), 이동은 200 또는 409 `TASK_ARCHIVED`·`VERSION_CONFLICT`, 5xx·1213 0)·`TaskMoveIntegrationTest`(WBS-05 — `moveTask` ∥ 대상 부모 보관 ∥ 그 아래 자식 생성 50회: 500·1213 0, 보관된 부모 아래 보관되지 않은 자식 0) |
| AC-382 | API | WBS-03·WBS-06 | `TaskSubtreeCascadeIntegrationTest`·`TaskArchiveAcceptanceIntegrationTest`(WBS-03) · `TaskRollupIntegrationTest` 의 복원 하위 트리 재계산(WBS-06) |
| AC-383 | API | WBS-06 | `TaskRollupIntegrationTest`(생성·이동 옛/새 사슬·보관·복원·잎이 요약이 됨·알림 행 없음)·`DueReminderServiceIntegrationTest#aSummaryTaskGetsADueReminderForItsRolledUpDueDate`(집계된 요약 마감일로 마감 알림)·`TaskRollupInvariantTest`(≥ 500 연산)·`TaskScheduleChangeIntegrationTest`(같은 값도 422)·`TaskPoliciesTest`(구간 계산 — 날짜 없는 첫 자식이면 null) |
| AC-384 | API | WBS-07 | `TaskViewConsistencyIntegrationTest`·`TaskTreeTest`(domain — 잎이 모두 CANCELLED 면 `{0, 0}`) |
| AC-385 | API | WBS-03·WBS-06 | `TaskDependencyIntegrationTest`(WBS-03) · `TaskRollupIntegrationTest#theScheduleConflictOfADependencyBetweenSummariesUsesTheRolledUpDates`(WBS-06 — 집계된 날짜의 `scheduleConflict`) |
| AC-386 | API | WBS-04·WBS-07·WBS-08 | `TaskHierarchyIntegrationTest`(`subtasks` 순서·`ancestors` — WBS-04)·`TaskTimelineIntegrationTest`·`TaskListIntegrationTest`·`TaskBoardIntegrationTest`·`TaskViewConsistencyIntegrationTest`·`TaskViewLimitIntegrationTest`(WBS-07)·`TaskTreeIntegrationTest`(필터·맥락 행이 2,000 상한에 듦 — WBS-08) |
| AC-387 | CONTRACT | WBS-05·WBS-06·WBS-08·WBS-14 | `HierarchyAccessMatrixSecurityTest`(태그 — WBS-05·WBS-08)·`ForeignHierarchyIdLockSecurityTest`·`HierarchyInputSecurityTest`(태그 — WBS-14, §6.9) · 구현 매핑 대조 `ContractDriftTest`·오류 코드 테스트(P-21) |
| AC-388 | API | WBS-07·WBS-08 | `ListSqlStatementCountIntegrationTest`(+ 보드·타임라인·트리 변형, 쓰기 응답 `changeTaskSchedule`·`moveTask` — 골격 문장 없음)·`TaskMoveIntegrationTest#writeResponsesReadOnlyTheParentChain`(WBS-05 앞당김 — 깊이 3 의 `createTask`·`getTask`·`moveTask` 응답은 조상 문장 3개, 프로젝트 범위 훑기·골격 인덱스 없음)·perfTest 계획 가드 `BoardTimelinePerformanceTest`(태그 — `tasks` SELECT 55 전체 훑기 0, §12 "WBS-13 실행 결과") |
| AC-390 | UI | WBS-09~WBS-12·WBS-14 | (a) 리스트 트리그리드 — `TaskTreeGrid.test.tsx`·`tree-model.test.ts`·`ProjectTaskListPage.test.tsx` · (b) 편집 — `TaskTreeGridEdit.test.tsx`·`tree-moves.test.ts`(잎이 요약이 될 때 라이브 영역 알림 포함, WBS-14 — 2,000 노드에서 잘린 트리의 최상위 이동 막기 'truncated' → WBS-15 가 고친 규칙: 보이는 최상위끼리 순서 바꾸기는 되고, 마지막으로 보이는 최상위의 ↓ 와 아래 단계를 최상위로 들이는 이동만 'truncatedTop', 최상위를 떠나는 이동은 WBS-10 규칙 — D-132) · (c) 간트 — `GanttRow.test.tsx`(WBS-14 — pointercancel 뒤 `CANCEL_GRACE_MS` 경우 · WBS-15 — 다른 포인터의 놓음·취소는 누름을 끝내지 않음, 유예 중 언마운트는 타이머를 남기지 않음, 잎 막대도 같음)·`ProjectTimelinePage.test.tsx` · (d) 보드·공유 필터 — `BoardCard.test.tsx`·`view-search.test.ts`. 태그는 `describe`/`it` 이름의 `AC-390(a)`~`(d)`·`AC-390 c`. 같은 AC 를 함께 시험하지만 이름에 태그가 없는 파일: `use-tree-drag.test.tsx`(끌기 상태 기계)·`TaskFilterBar.test.tsx`(최상위 고르개·잎만 토글) |
| AC-391 | E2E | WBS-13 | `e2e-16-wbs.spec.ts`(ko·en 각 1 — `@AC-391`) + `p8-keyboard.spec.ts` K-9 트리그리드 키(ko·en 각 1 — `@AC-391`) |
| AC-389 | PERF (기록) | WBS-03·WBS-05~WBS-08·WBS-13 | 태그 대상 아님 — `./gradlew perfTest` 기록: §12 "WBS-13 실행 결과 (2026-12-08)"(9 클래스 36 테스트 통과). 측정 클래스 `BoardTimelinePerformanceTest`·`LeafScheduleRollupPerformanceTest`·`TaskMoveRenumberPerformanceTest`(`@Tag("AC-389")`)·`SubtreeCascadePerformanceTest` |
| AC-392 | GATE | WBS-14 | 태그 대상 아님 — 팩토리 전체 게이트(`T-20261208-090148-0016` — 빌드·`./gradlew test`·`npm run test`·lint·typecheck·`npm run build`·redocly lint·E2E 두 프로젝트), 계층 경로 보안 검토의 열린 CRITICAL/HIGH 0(`security-review.md` WBS14 — D-134), WBS 범위의 `package.json`·lock·`build.gradle.kts` 변경 0. 이 카드의 개발 실행 수는 부록 B 2026-12-08 WBS-14 행 — 게이트가 다시 잰다 |
| AC-393 | DOC | WBS-01·WBS-14 | 태그 대상 아님 — (a) WBS-01 문서 grep(AC-393 의 Then) · (b) WBS-14: D-128~D-133 "구현 결과"(잰 수치)·D-134, "계획" 표시 정리(ADR-014·ADR-009 §3.7·ADR-011 §3.4 부록·`architecture-overview.md` §7.3 L3b·명세 §2.16·ERD·`docs/api/README.md` §4.1·§16.4·이 절), `current-status.md`·CLAUDE.md §3 수·README 기능 줄 |

#### E2E-16 WBS (WBS-13 — 있음: `e2e-16-wbs.spec.ts`, ko·en 각 1 테스트)
- 리스트(트리 모드)에서 행 메뉴 "하위 Task 추가" 로 3단계를 만들고, Alt+Shift+→·← 로 들여쓰기·내어쓰기 → 코드 `1`·`1.1`·`1.1.1`(화면 글과 `getTaskTree` 의 `wbsCode` 둘 다). 각 이동은 요청 200 과 트리 다시 읽기를 기다린다.
- 간트에서 잎의 날짜를 바꾸면(일정 대화상자 — 키보드) 요약 막대의 범위가 바뀐다 · 요약 막대는 끌기 손잡이가 없고 Enter 는 읽기 전용 대화상자.
- 보드에서 최상위 노드 고르개와 잎만 토글로 거른다 — URL 에 남아 새로고침 뒤에도 같다.
- axe serious/critical 0: 리스트(트리)·타임라인(요약 막대 포함)·보드. ko(다크)·en(라이트) 두 프로젝트(D-121). 기존 147 테스트 그대로 통과(AC-391).
- 구현(WBS-13): 팀 프로젝트에 최상위 둘(계획·출시)은 API 로(흐름의 대상이 아님). 리스트는 마우스 없이 — Tab 으로 그리드, Shift+F10 → Enter(메뉴는 첫 항목 "하위 업무 추가" 에 포커스를 두고 열린다 — 행 메뉴가 Mantine 9 `Menu` 의 빈 초점 자리표시를 끈다(`withInitialFocusPlaceholder={false}`, WBS-13 — 켜 두면 그 자리표시가 먼저 포커스를 받아 ↓ 가 한 번 더 필요했다)), 폼은 제목에서 Enter 로 제출(201·트리 다시 읽기·새 행에 포커스) → 설계 `1.1`, 그 아래 날짜 있는 스케치 `1.1.1`. 스케치에 Alt+Shift+← 두 번(`1.2` → `2`, 출시 `3`)·→ 두 번(`1.2` → `1.1.1`) — 이동마다 `POST …/move` 200, 다시 읽은 트리, `/api/` 요청 0(이동은 모든 뷰가 다시 읽을 때까지 대기 — K-9 와 같은 기다림), settle, 포커스 유지, 라이브 영역 문구. 끝에만 마우스 — 계획 행 위에 올리면(`highlightOnHover`) 행 배경이 앱 토큰 `--tf-table-hover`(라이트 gray.0 `#f8f9fa`·다크 dark.5 `#3b3b3b`)이고 제목 링크 대비 > 4.5:1 (계산 — 라이트 4.73·다크 4.89; Mantine 기본 라이트 gray.1 은 4.47 이었다 — WBS-13 F-b, WCAG 1.4.3), 그 상태로 axe. 간트: 요약 둘 `data-summary`·손잡이 0, 계획 막대에서 Enter → 읽기 전용 대화상자(입력 0) → Esc, ↓ ↓ Enter 로 스케치 일정 +5일·+2일 길게 → 두 요약 막대의 `data-start`/`data-due`·접근 가능한 이름의 기간·상자(왼쪽 +5일·폭 +2일, 잎과 같은 상자)와 `getTimeline` 의 집계 범위(D-129). 보드: 카드 4장(WBS 코드·요약 배지) → 고르개 선택지 `1 계획`·`2 출시` → `rootTaskId` 주소·카드 3장 → "잎 업무만" → `leafOnly=true`·카드 1장 → 새로고침 뒤 같음(고르개가 `1 계획` 이름을 보임). 반복 `--repeat-each 3` 6/6 통과.

## 6. 보안 부정 테스트 매트릭스

구현: `com.taskflow.security` (security-reviewer). 행 = 데이터 (행위자 × 기대값) 로 둔 파라미터화 테스트 — 오퍼레이션이 늘면 행만 추가한다 (NFR-001). 행은 계약의 `operationId` 로 적고, 프로젝트·워크스페이스 범위의 **모든** 오퍼레이션을 덮는다 (계약 88개 기준). 역할별 허용 동작은 계약 오퍼레이션 설명과 결정 (D-013a·D-039·D-044·D-047) 을 따른다 — 이전 판의 미확정 셀 (`❓`) 은 모두 확정됐다.

### 6.1 행위자와 공통 규칙

| 기호 | 행위자 | 만드는 법 |
|---|---|---|
| ANON | 비로그인 | 세션 없음. **유효한 CSRF 토큰은 가진다** (`getCsrfToken` 은 `security: []`) — 그래야 403 `CSRF_INVALID` 가 아니라 401 `AUTHENTICATION_REQUIRED` 를 검증한다 |
| OTHER | 다른 워크스페이스 사용자 | 별도 가입자. 자기 워크스페이스에서는 OWNER — 권한이 "약해서" 가 아니라 "다른 곳" 이라서 막힘을 보인다 |
| NONMEM | 같은 워크스페이스 비구성원 | 대상 워크스페이스 `MEMBER` 역할, 대상 프로젝트 구성원 행 없음. OWNER·ADMIN 은 암묵적 MANAGER 이므로 이 칸에 쓰면 안 된다 (D-013) |
| VIEWER · MEMBER · MANAGER | 프로젝트 역할 | 워크스페이스 `MEMBER` + 명시적 프로젝트 역할 |
| (보조) WS-ADMIN | 워크스페이스 OWNER/ADMIN, 프로젝트 비구성원 | 암묵적 MANAGER 확인용 — M-03·M-04·M-06·M-17·M-19·M-35·M-36 에서 MANAGER 와 같은 결과여야 한다. 단 `listProjectMembers` 에 나타나지 않고 담당자로 지정되지 않는다 (422 `ASSIGNEE_NOT_ALLOWED`, TS-02) |

| 셀 | 뜻 |
|---|---|
| `401` | 401 `AUTHENTICATION_REQUIRED` |
| `404` | 404 `RESOURCE_NOT_FOUND` — 존재 은닉 |
| `403` | 403 `ACCESS_DENIED` |
| `2xx` | 그 오퍼레이션의 계약상 성공 코드 (200/201/204) |
| `제외` / `포함` | 목록·집계는 200 이지만 대상 항목이 `items`·건수·`totalElements` 에 없어야 / 있어야 한다 |
| `—` | 해당 없음 |
| `(D-nnn)` | 그 셀의 값을 확정한 결정 — 테스트 코드에 같은 ID 를 주석으로 남긴다 |

모든 셀에 적용하는 규칙:
1. **상태 코드 + 계약 오류 `code`** 를 함께 단언한다 (경로 오타로 생긴 404 와 구분).
2. **대조군**: 부정 셀마다 같은 요청이 MANAGER (또는 소유자) 에게는 성공함을 같은 테스트에서 확인한다.
3. **부작용 없음**: 쓰기가 거부된 뒤 대상을 다시 읽어 `version`·내용 불변, 활동 이력·알림 증가 없음.
4. **존재 은닉 동일성**: 404 셀의 응답 본문 = 존재하지 않는 무작위 UUID 요청의 404 본문 (`traceId`·`instance` 제외, NFR-002).
5. **권한 변경 즉시 반영**: 역할 강등·구성원 제거 직후 **같은 세션**의 다음 요청부터 새 권한이 적용된다 (세션에 권한을 캐시하지 않는다).

### 6.2 프로젝트 범위 리소스 (M)

| # | 리소스 · 동작 | 오퍼레이션 | ANON | OTHER | NONMEM | VIEWER | MEMBER | MANAGER |
|---|---|---|---|---|---|---|---|---|
| M-01 | 프로젝트 읽기 | `getProject` | 401 | 404 | 404 | 2xx | 2xx | 2xx |
| M-02 | 프로젝트 목록 | `listProjects` | 401 | 제외 | 제외 | 포함 | 포함 | 포함 |
| M-03 | 프로젝트 수정 | `updateProject` | 401 | 404 | 404 | 403 | 403 | 2xx |
| M-04 | 프로젝트 보관·복원 | `archiveProject`·`restoreProject` | 401 | 404 | 404 | 403 | 403 | 2xx |
| M-05 | 프로젝트 구성원 목록 | `listProjectMembers` | 401 | 404 | 404 | 2xx | 2xx | 2xx |
| M-06 | 구성원 추가·역할 변경·제거 (타인) | `addProjectMember`·`updateProjectMember`·`removeProjectMember` | 401 | 404 | 404 | 403 | 403 | 2xx |
| M-07 | 본인 탈퇴 | `removeProjectMember` (자기 자신) | 401 | — | — | 2xx | 2xx | 2xx³ |
| M-08 | Task 읽기 | `getTask` | 401 | 404 | 404 | 2xx | 2xx | 2xx |
| M-09 | Task 목록 | `listTasks` | 401 | 404 | 404 | 2xx | 2xx | 2xx |
| M-10 | Task 생성 | `createTask` | 401 | 404 | 404 | 403 | 2xx | 2xx |
| M-11 | Task 수정 (필드·상태·일정·참여자) | `updateTask`·`changeTaskStatus`·`changeTaskSchedule`·`replaceTaskParticipants` | 401 | 404 | 404 | 403¹ | 2xx | 2xx |
| M-12 | Task 보관·복원 | `archiveTask`·`restoreTask` | 401 | 404 | 404 | 403 | 2xx (D-039) | 2xx |
| M-13 | 의존성 목록 | `listTaskDependencies` | 401 | 404 | 404 | 2xx | 2xx | 2xx |
| M-14 | 의존성 추가·삭제 | `addTaskDependency`·`removeTaskDependency` | 401 | 404 | 404 | 403 | 2xx | 2xx |
| M-15 | 활동 이력 | `listTaskActivities` | 401 | 404 | 404 | 2xx | 2xx | 2xx |
| M-16 | 워크플로 상태·전환 규칙 조회 | `listWorkflowStatuses`·`getWorkflowTransitions` | 401 | 404 | 404 | 2xx | 2xx | 2xx |
| M-17 | 상태 생성·수정·보관, 전환 규칙 교체 | `createWorkflowStatus`·`updateWorkflowStatus`·`archiveWorkflowStatus`·`replaceWorkflowTransitions` | 401 | 404 | 404 | 403 | 403 | 2xx |
| M-18 | 필드 정의 목록 | `listCustomFields` | 401 | 404 | 404 | 2xx | 2xx | 2xx |
| M-19 | 필드 정의·옵션 관리 | `createCustomField`·`updateCustomField`·`archiveCustomField`·`restoreCustomField`·`createCustomFieldOption`·`updateCustomFieldOption`·`archiveCustomFieldOption` | 401 | 404 | 404 | 403 | 403 | 2xx |
| M-20 | 댓글 목록 | `listComments` | 401 | 404 | 404 | 2xx | 2xx | 2xx |
| M-21 | 댓글 작성 (답글 포함) | `createComment` | 401 | 404 | 404 | 2xx | 2xx | 2xx |
| M-22 | 댓글 수정 — 본인 것 | `updateComment` | 401 | — | 404² | 2xx | 2xx | 2xx |
| M-23 | 댓글 수정 — 타인 것 | `updateComment` | 401 | 404 | 404 | 403 | 403 | **403** |
| M-24 | 댓글 삭제 — 본인 것 | `deleteComment` | 401 | — | 404² | 2xx | 2xx | 2xx |
| M-25 | 댓글 삭제 — 타인 것 | `deleteComment` | 401 | 404 | 404 | 403 | 403 | 2xx |
| M-26 | 첨부 목록 | `listTaskAttachments` | 401 | 404 | 404 | 2xx | 2xx | 2xx |
| M-27 | 첨부 미리보기 (래스터 이미지) | `previewAttachment` | 401 | 404 | 404 | 2xx | 2xx | 2xx |
| M-28 | 첨부 다운로드 | `downloadAttachment` | 401 | 404 | 404 | 2xx | 2xx | 2xx |
| M-29 | 첨부 업로드 — Task | `uploadTaskAttachment` | 401 | 404 | 404 | 403 | 2xx | 2xx |
| M-30 | 첨부 업로드 — 본인 댓글 | `uploadCommentAttachment` | 401 | 404 | 404 | 2xx (D-044) | 2xx | 2xx |
| M-31 | 첨부 업로드 — 타인 댓글 | `uploadCommentAttachment` | 401 | 404 | 404 | 403 | 403 | **403** (D-044) |
| M-32 | 첨부 삭제 — 본인이 올린 것 | `deleteAttachment` | 401 | — | 404² | 2xx | 2xx | 2xx |
| M-33 | 첨부 삭제 — 남이 올린 것 | `deleteAttachment` | 401 | 404 | 404 | 403 | 403 | 2xx |
| M-34 | 마일스톤 목록 | `listMilestones` | 401 | 404 | 404 | 2xx | 2xx | 2xx |
| M-35 | 마일스톤 생성·수정 (완료 처리 포함) | `createMilestone`·`updateMilestone` | 401 | 404 | 404 | 403 | 403 (D-047) | 2xx |
| M-36 | 마일스톤 보관·복원 | `archiveMilestone`·`restoreMilestone` | 401 | 404 | 404 | 403 | 403 (D-047) | 2xx |
| M-37 | 마일스톤에 Task 연결·해제 | `linkMilestoneTasks`·`unlinkMilestoneTask` | 401 | 404 | 404 | 403 | 2xx (D-047) | 2xx |
| M-38 | 보드·타임라인 | `getBoard`·`getTimeline` | 401 | 404 | 404 | 2xx | 2xx | 2xx |
| M-39 | 프로젝트 대시보드 | `getProjectDashboard` | 401 | 404 | 404 | 2xx | 2xx | 2xx |
| M-40 | 개인 대시보드 | `getDashboardOverview`·`listMyTasks`·`listOverdueTasks` | 401 | 제외 | 제외 | 포함 | 포함 | 포함 |

¹ 참여자로 등록된 VIEWER 도 403 (참여는 권한을 주지 않는다).
² 예전에 구성원으로서 쓴 댓글·올린 첨부의 주인이 프로젝트에서 제거된 경우 — 주인이어도 접근 권한이 없으면 404.
³ 프로젝트 소유자면 422 `PROJECT_OWNER_NOT_MANAGER` — 먼저 `updateProject` 의 `ownerId` 로 다른 명시적 MANAGER 에게 넘긴다 (D-019b). 소유자는 항상 명시적 MANAGER 이므로 "마지막 MANAGER" 를 따로 막는 오류 코드는 없다 (D-039 — 계약에서 삭제). 소유자가 아닌 MANAGER 의 탈퇴는 2xx.
- 보관된 Task·프로젝트에 대한 쓰기는 권한과 별개로 409 (TS-12). 삭제된 댓글에 대한 수정·첨부는 409 `COMMENT_DELETED`.

### 6.3 워크스페이스·알림 (행위자 구성이 다른 리소스)

워크스페이스·팀 (W) — 열은 워크스페이스 역할:

| # | 동작 | 오퍼레이션 | ANON | OTHER | WS MEMBER | WS ADMIN | WS OWNER |
|---|---|---|---|---|---|---|---|
| W-01 | 목록 | `listWorkspaces` | 401 | 제외 | 포함 | 포함 | 포함 |
| W-02 | 단건 읽기 | `getWorkspace` | 401 | 404 | 2xx | 2xx | 2xx |
| W-03 | 이름·설명 수정 | `updateWorkspace` | 401 | 404 | 403 | 2xx | 2xx |
| W-04 | 구성원 목록 | `listWorkspaceMembers` | 401 | 404 | 2xx | 2xx | 2xx |
| W-05 | 구성원 추가 (ADMIN·MEMBER 역할) | `addWorkspaceMember` | 401 | 404 | 403 | 2xx | 2xx |
| W-06 | 역할 변경 MEMBER↔ADMIN | `updateWorkspaceMember` | 401 | 404 | 403 | 2xx | 2xx |
| W-07 | OWNER 부여·OWNER 인 구성원의 변경·제거 | `addWorkspaceMember`·`updateWorkspaceMember`·`removeWorkspaceMember` | 401 | 404 | 403 | 403 | 2xx |
| W-08 | 구성원 제거 (타인, OWNER 아님) | `removeWorkspaceMember` | 401 | 404 | 403 | 2xx | 2xx |
| W-09 | 본인 탈퇴 | `removeWorkspaceMember` (자기 자신) | 401 | — | 2xx⁴ | 2xx⁴ | 2xx⁴ |
| W-10 | 마지막 OWNER 강등·제거 | `updateWorkspaceMember`·`removeWorkspaceMember` | — | — | — | — | 422 `LAST_OWNER_REQUIRED` |
| W-11 | 프로젝트 생성 | `createProject` (본문 `workspaceId`) | 401 | 404 | 2xx (D-039) | 2xx | 2xx |
| W-12 | 팀·팀 구성원 목록 | `listTeams`·`listTeamMembers` | 401 | 404 | 2xx | 2xx | 2xx |
| W-13 | 팀 생성·수정·팀 구성원 관리 | `createTeam`·`updateTeam`·`addTeamMember`·`removeTeamMember` | 401 | 404 | 403 | 2xx | 2xx |
| W-14 | 타인의 PERSONAL 워크스페이스 읽기·그 안에 생성 | `getWorkspace`·`createProject` | 401 | 404 | — | — | — |
| W-15 | 자기 PERSONAL 워크스페이스에 구성원 추가·역할 변경·제거, 팀 생성 | `addWorkspaceMember`·`updateWorkspaceMember`·`removeWorkspaceMember`·`createTeam` | — | — | — | — | 422 `PERSONAL_WORKSPACE_RESTRICTED` |

⁴ 마지막 OWNER 면 422 `LAST_OWNER_REQUIRED`, 어떤 프로젝트의 소유자면 422 `PROJECT_OWNER_NOT_MANAGER` (먼저 소유권 이전 — D-019b). 탈퇴·제거는 한 트랜잭션이다 (D-019a·D-041 P-03 — E-17 로 원자성 확인): 그 워크스페이스의 모든 프로젝트 (보관된 프로젝트 포함) 에서 **보관된 Task 를 포함해** 담당 해제 → 참여 삭제 → 그 사람을 가리키는 USER 필드 값 삭제 → 프로젝트 멤버십 삭제, 팀 구성원 삭제, 그다음 워크스페이스 멤버십 삭제. 바뀐 Task 마다 `version` 증가·활동 이력 `cause = MEMBER_REMOVED` (`actor` = 제거한 사람, 본인 탈퇴면 본인). 픽스처에 USER 필드 값·보관 Task·보관 프로젝트를 반드시 넣는다 (§13.4·§13.5).

알림 (N) — 알림은 수신자 소유:

| # | 동작 | 오퍼레이션 | ANON | 다른 사용자 | 수신자 |
|---|---|---|---|---|---|
| N-01 | 목록 | `listNotifications` | 401 | 타인 알림 제외 | 본인 것만, `createdAt desc, id desc` 고정 (D-048 A-22) |
| N-02 | 미읽음 수 | `getUnreadNotificationCount` | 401 | 타인 알림 미포함 | 본인 것만 |
| N-03 | 읽음 처리 | `markNotificationRead` | 401 | 404 | 204 (이미 읽었어도 204) |
| N-04 | 모두 읽음 | `markAllNotificationsRead` | 401 | 타인 알림 불변 | 요청 시점까지의 본인 것만 |
| N-05 | 접근을 잃은 프로젝트의 기존 알림 | `listNotifications`·`getUnreadNotificationCount` | — | — | 목록·미읽음 수에서 제외 |

### 6.4 CSRF (C) — D-012, 계약 `csrfHeader`

| # | 요청 | 기대 |
|---|---|---|
| C-01 | 세션 있음, `X-XSRF-TOKEN` 헤더 없음 — 계약 보안 요구의 **모든 대안에 `csrfHeader` 가 있는 오퍼레이션 전부** (P-18 교차 검증) | 403 `CSRF_INVALID`, 부작용 없음 |
| C-02 | 쿠키 `XSRF-TOKEN` 과 헤더 값 불일치 | 403 `CSRF_INVALID` |
| C-03 | 다른 세션 (사용자 B) 에서 받은 토큰을 A 의 쿠키와 함께 전송 | 403 `CSRF_INVALID` |
| C-04 | `register`·`login`·`logout`·`requestPasswordReset`·`confirmPasswordReset` — 토큰 없음 | 403 `CSRF_INVALID` (로그인·로그아웃 포함). 로그아웃은 **세션이 없어도** 토큰이 없으면 403, 토큰이 있으면 204 (인증 불필요 공개 경로, CSRF 는 필요 — D-048 A-03) |
| C-05 | 로그인 전에 받은 토큰을 로그인 후 사용 | 403 `CSRF_INVALID` (토큰 교체). 로그인 후 `getCsrfToken` 으로 받은 새 토큰은 2xx |
| C-06 | multipart 업로드 — 토큰 없음 | 403 `CSRF_INVALID` |
| C-07 | GET·HEAD·OPTIONS — 토큰 없음 | CSRF 로 거부되지 않는다 |

### 6.5 세션·계정 (S) — D-012

| # | 검사 | 기대 |
|---|---|---|
| S-01 | 로그인 응답의 `TASKFLOW_SESSION` 쿠키 속성 | `HttpOnly`, `SameSite=Lax`, `Path=/`. 개발 기본은 `Secure` 없음, `TASKFLOW_COOKIE_SECURE=true` 컨텍스트에서 `Secure` (별도 컨텍스트 — E-7 예외로 기록, NFR-003) |
| S-02 | 세션 고정 | 로그인·가입 전 세션 ID ≠ 후 세션 ID, 이전 세션 ID 로 인증 요청 401 `AUTHENTICATION_REQUIRED` (NFR-005) |
| S-03 | 로그아웃 | 이전 쿠키로 `getCurrentUser` 401, 세션 행 삭제, 세션 쿠키 삭제 응답, 감사 로그 (로그인 상태였을 때만 — D-027a). **세션 없이 (유효 CSRF 토큰만 있는) 로그아웃도 204** (멱등 — 계약 `logout` 의 보안 대안 `[{csrfHeader}]`, D-048 A-03), 만료된 세션 쿠키로도 204. 토큰 없는 로그아웃은 C-04 대로 403 |
| S-04 | 비밀번호 재설정 확정 후 | 그 사용자의 **모든** 세션 (브라우저 2개) 401, 다른 사용자 세션 유지, 감사 로그, 자동 로그인 없음, 새 비밀번호 로그인 2xx·옛 비밀번호 401 `INVALID_CREDENTIALS` |
| S-05 | 유휴 만료 설정 | 저장된 세션의 최대 비활성 간격 = `TASKFLOW_SESSION_TIMEOUT` (60m = 3600초) — 60분을 기다리지 않고 저장값을 단언. 화면은 401 수신 시 로그인 화면 + "세션 만료" 안내 (FR-309, RTL) |
| S-06 | 권한 변경 즉시 반영 | §6.1 규칙 5 |
| S-07 | 세션 ID·쿠키 값 비노출 | 응답 본문·캡처한 로그에 세션 ID 없음 |
| S-08 | 재설정 토큰 | 요청은 항상 202 + 같은 본문 (존재·비존재 이메일). DB 에는 원문이 아닌 SHA-256 해시만. 만료 시각이 지난 토큰 행·두 번째 사용·위조 토큰 → 모두 **400** `PASSWORD_RESET_TOKEN_INVALID` (구분하지 않고 같은 본문). **링크의 토큰은 URL fragment** (D-044): 가짜 `EmailSender` 가 받은 링크가 `TASKFLOW_APP_BASE_URL` 로 시작하고 토큰이 `#token=` 뒤에만 있다 — 경로·쿼리 (`?token=`) 에 토큰이 없다. 메일은 **커밋 뒤** 보낸다 (D-044) — 요청 트랜잭션이 실패하면 메일이 없다. 토큰·링크가 로그에 없음 (받은 링크의 토큰으로 캡처 로그를 검색). 메일은 수신자 로케일 (FR-327) |
| S-09 | 비밀번호 변경 (`changePassword`) | 현재 비밀번호 불일치 → **400** `CURRENT_PASSWORD_MISMATCH` (`fieldErrors[].field = currentPassword`, 401 아님 — 세션은 유효하다). 성공 → **현재 세션을 뺀** 그 사용자의 모든 세션 무효화, 감사 로그. 레이트 리밋 `password-change:account` (R-05) |
| S-10 | 비밀번호 정책 (`register`·`changePassword`·`confirmPasswordReset`) | 8자 미만·64자 초과 → 400 `VALIDATION_FAILED` (`TOO_SHORT`·`TOO_LONG`). UTF-8 72바이트 초과 (예: 한글 25자 = 75바이트) 또는 이메일과 같음 → **400** `PASSWORD_POLICY_VIOLATION`. 경계: 한글 24자 (72바이트) 는 통과 |

### 6.6 레이트 리밋 (R) — D-012, D-031, D-044, D-047

키와 기본 한도 (D-047 — 모두 **설정값**, 고정 창, 단일 인스턴스 인메모리 — D-031). 초과하면 429 `RATE_LIMITED` + `Retry-After` (양의 정수 초):

| 키 | 오퍼레이션 | 기본 한도 |
|---|---|---|
| `login:ip` | `login` | 20회 / 10분 |
| `login:account` | `login` | 5회 / 15분 |
| `register:ip` | `register` | 10회 / 1시간 |
| `reset:ip` | `requestPasswordReset` | 10회 / 1시간 |
| `reset:account` | `requestPasswordReset` | 3회 / 1시간 |
| `password-change:account` | `changePassword` | 5회 / 15분 (D-044 추가) |
| `member-add:actor` | `addWorkspaceMember` | 30회 / 10분 (D-013a 의 가입 여부 노출 완화) |
| `comment-create:user` | `createComment` (대댓글 포함) | 20회 / 1분 (D-093 — 쓰기 한도, 키는 사용자 ID) |
| `attachment-upload:user` | `uploadTaskAttachment` + `uploadCommentAttachment` (**한 한도를 함께 쓴다**) | 10회 / 1분 (D-093) |
| `task-create:user` | `createTask` (빠른 추가·하위 Task 포함 — 웹의 모든 Task 생성이 이 오퍼레이션) | 60회 / 1분 (D-093) |
| `project-create:user` | `createProject` (개인 할 일의 기본 프로젝트 만들기 포함) | 20회 / 1시간 (D-093) — 가입·워크스페이스 생성이 만드는 기본 프로젝트 (`DefaultProjectInitializer`) 는 세지 않는다 |

| # | 검사 | 기대 |
|---|---|---|
| R-01 | 로그인 실패 — 계정 키 `login:account` | 한도 (테스트는 설정에서 읽는다 — 숫자 하드코딩 금지) 를 넘긴 다음 요청 429 `RATE_LIMITED` + `Retry-After` (양의 정수 초) |
| R-02 | 계정 키 정규화 | `User@Example.COM ` 과 `user@example.com` 이 같은 카운터 (우회 방지) |
| R-03 | 존재하지 않는 계정 | 같은 한도·같은 응답 (계정 열거 방지, NFR-007) |
| R-04 | IP 키 `login:ip` | 서로 다른 계정, 같은 `remoteAddr` → IP 한도. `X-Forwarded-For` 를 바꿔도 키가 바뀌지 않는다 (신뢰 프록시 설정이 없을 때) |
| R-05 | 가입·재설정·비밀번호 변경 | `register:ip`, `reset:ip`, `reset:account`, `password-change:account` 각각 한도 초과 → 429. `reset:account` 는 정규화한 **제출 이메일** 기준 (가입 여부와 무관 — D-049, R-11). `password-change:account` 는 계정 (세션 사용자) 기준 — 같은 사용자의 다른 세션에서 보내도 같은 카운터 |
| R-06 | 창 경계 | 단위 테스트 (`MutableClock`) 로 창 끝에서 초기화·직전까지 유지 — 통합에서 시계를 움직이지 않는다 (NFR-008) |
| R-07 | 실패 기록의 트랜잭션 | 로그인 실패 감사 로그 (D-027) 가 401 응답 경로에서도 커밋된다 — "보안 조치 + 예외" 롤백 함정 (Forge) |
| R-08 | 429 응답 형태 | problem+json, 남은 시도 수 같은 내부 정보 미노출 |
| R-09 | 워크스페이스 구성원 추가 — 행위자 키 `member-add:actor` | 같은 OWNER/ADMIN 이 한도를 넘겨 추가하면 다음 요청 429 (다른 워크스페이스로 바꿔도 같은 카운터 — 키는 행위자). 가입되지 않은 이메일 (422 `USER_NOT_REGISTERED`) 시도도 센다 — 가입 여부 탐색을 막는 것이 목적이다 (D-013a). 다른 행위자의 카운터는 영향 없음 |
| R-11 | 재설정 요청의 가입 여부 비노출 (D-049 — security-reviewer 검토 항목) | 가입한 이메일과 가입하지 않은 이메일로 같은 수의 `requestPasswordReset` 을 보내면 **같은 번째 요청에서** 429 가 시작되고, 그때까지의 202 응답과 429 응답의 상태·`Retry-After`·본문 (`traceId`·`instance` 제외) 이 서로 같다. 대소문자·공백만 다른 제출 (`User@Example.COM `) 도 같은 카운터. 가입한 쪽에만 메일이 간다 (가짜 `EmailSender`) — 응답으로는 구별되지 않는다 |
| R-10 | 기본 한도 = D-047 | 설정을 지정하지 않은 컨텍스트에서 7개 키의 한도·창이 위 표와 같은지 단언하는 설정 테스트 1개 (E2E 용 상향 설정 — §3.4 — 이 기본값을 바꾸지 않았는지도 함께). D-093 뒤: `RateLimiterTest` 의 기본값·키 목록 단언이 11개 키, 통합 테스트 컨텍스트의 단언 (`SensitiveDataIntegrationTest#runtimeSettingsOfTheTestContext`) 은 D-047 7개 = 기본값, 쓰기 4개 = R-14 의 한 곳 상향값 (기본 창) 으로 정확히 |
| R-12 | 쓰기 한도 4개 — 사용자 키 (D-093, 표의 아래 4줄) | 키마다 **실제 기본 한도**와 한도기에만 주입한 조작 가능한 시계 (자기 컨텍스트, sleep 없음): 한도만큼 201, 다음 요청 429 `RATE_LIMITED` + `Retry-After` ∈ [1, 창 초], DB 행 수 그대로 (429 는 트랜잭션 전체 롤백 — 아무것도 쓰지 않는다), 다른 사용자는 통과, 창이 지나면 다시 통과. 두 업로드는 한 한도 — 댓글 업로드 10개 뒤 11번째는 Task 업로드도 댓글 업로드도 429, 첨부 행·저장 파일 그대로. 빠른 추가는 `createTask` 라 같은 한도 (웹 `QuickAddTask` 가 `{title, assigneeId}` 를 보낸다 — Task 생성 서비스의 호출자는 `TaskController` 하나). 구현됨: `identity.WriteRateLimitIntegrationTest` — `commentCreateLimitIsPerUserSkipsRefusedRequestsAndResetsWithTheWindow`·`taskCreateLimitCoversEveryCreateBodySkipsRefusedRequestsAndResetsWithTheWindow`·`projectCreateLimitIsPerUserSkipsRefusedRequestsAndResetsWithTheWindow`·`attachmentUploadLimitIsSharedByBothUploadsSkipsRefusedRequestsAndResetsWithTheWindow` |
| R-13 | 쓰기 한도가 **세지 않는 것** (D-093 — 판정 순서의 마지막) | 다른 이유로 거절된 요청은 한도를 쓰지 않는다: 인증·접근·검증·개수 상한·워크스페이스 첨부 용량 판정이 모두 먼저이고 (계약 설명의 오류 순서 — 단 cycle 2 부터 창이 **이미 차 있으면** 요청 형식 판정 다음, 그 판정들 앞에서 세지 않는 `RateLimiter.check` 가 429: 일하기 전에 거절, 리뷰 c1 R2 — 가드 G9·G10), 센 뒤 쓰기가 실패하면 (롤백·커밋 실패) 되돌린다 — `RateLimiter.acquireForWrite` 는 커밋된 트랜잭션만 세고 트랜잭션 밖 호출은 `IllegalStateException` (`RateLimiterTest#writePermitsCountOnlyCommittedTransactions`·`#writePermitsRequireATransaction`). R-12 의 테스트가 거절 (400·403·404·422, 업로드는 415·댓글 개수 상한 422 도) 을 먼저 보낸 뒤에도 한도만큼 통과함을 확인한다. 워크스페이스 첨부 용량 422 도 업로드 한도를 쓰지 않는다 (`AttachmentServiceTest` — L-15). 가드 (작업 트리에서 하나씩 부수고 sha1 같게 원복 — §13.9 P8-T02): G1 Task 생성의 acquire 삭제 → R-12 Task 테스트 빨강 · G2 롤백 환불 삭제 → `writePermitsCountOnlyCommittedTransactions` 빨강 · G3 업로드 permit 호출 삭제 → R-12 업로드 테스트 빨강 |
| R-14 | 쓰기 한도의 설정과 테스트 상향 | 기본값 = 위 표 (`RateLimitRules.defaults()`·`application.yml` `taskflow.rate-limit.*`), 환경 변수 `TASKFLOW_RATELIMIT_<KEY>_LIMIT` (예: `TASKFLOW_RATELIMIT_COMMENTCREATEUSER_LIMIT`) 로 올릴 수 있다 (`IdentitySettingsDefaultsTest#writeLimitsCanBeRaisedThroughTheE2eEnvironmentNames`). 한 사용자로 많이 쓰는 통합 테스트 (`AttachmentLimitIntegrationTest`·`Phase6UploadAttackSecurityTest` 등) 를 위한 상향은 **한 곳** (`support/IntegrationTest.writeRateLimits` — 4개 키 100000, 단언은 그대로), E2E 런처 `e2e/support/start-api.ts` 와 `compose.e2e.yml` 도 같은 4개 키를 올린다 (§3.4 — 두 파일은 함께 바뀐다) |

### 6.7 파일 업로드 공격 입력 (U) — D-025, 계약 `uploadTaskAttachment`·`uploadCommentAttachment`

| # | 입력 | 기대 |
|---|---|---|
| U-01 | 확장자 위조: `photo.png` 인데 내용은 HTML | **415** `FILE_TYPE_NOT_ALLOWED` (바이트 판별) |
| U-02 | Content-Type 위조: 파트 `image/png` + PDF 바이트 | 저장 형식 = 감지값 PDF (클라이언트 값 무시), `previewable=false`, preview → **422** `PREVIEW_NOT_SUPPORTED` |
| U-03 | SVG (`<svg onload=…>`) | **415** `FILE_TYPE_NOT_ALLOWED` |
| U-04 | HTML, JS, 셸 스크립트 (`#!/bin/sh`), 실행 파일 (MZ·ELF 헤더) | **415** `FILE_TYPE_NOT_ALLOWED`. 요청 자체가 multipart 가 아닌 415 `UNSUPPORTED_MEDIA_TYPE` (U-17) 와 코드로 구분된다 |
| U-05 | 다중 형식 (GIF + JS) | 허용되더라도 preview 응답 `nosniff` + CSP `sandbox; default-src 'none'`, download 는 `attachment` |
| U-06 | 경로 탐색 파일명: `../../etc/passwd`, `..\..\win.ini`, 절대 경로, `a.png%00.html`, NUL·제어 문자, RTL 문자 (`U+202E`) | 저장 키는 서버 UUID — 저장소 루트 밖에 생긴 파일 0 (임시 저장소 디렉터리 전수 확인). 저장된 `fileName` 에 `/`·`\`·제어 문자 (유니코드 Cc) 가 없다 (U-18), `Content-Disposition` 에 제어 문자·개행 없음. **`U+202E` 같은 서식 문자 (Cf — 양방향 재정의 U+202A–U+202E·U+2066–U+2069, 영폭 문자) 도 지운다** (계약 `uploadTaskAttachment` 정규화 ②·`Attachment.fileName`, D-050 — RTLO 확장자 위장 방지; 짝 없는 서로게이트 Cs 도 — D-076): `abc<U+202E>gnp.pdf` → `abcgnp.pdf` (AC-233(g)), 확장자 검사는 정규화된 이름 기준이라 `report<U+202E>fdp.exe` 는 `reportfdp.exe` → 415. (정정 2026-11-02, D-076: 이전 판의 "`U+202E` 는 서식 문자라 지우지 않는다" 는 D-049 시점 문구로 D-050·계약과 어긋났다.) 구현: `attachment.domain.AttachmentFileNamesTest` (Cf 19종·RTLO), `attachment.AttachmentUploadIntegrationTest` |
| U-07 | 파일명 CRLF 헤더 주입 (`a\r\nSet-Cookie: x=y.png`) | 응답 헤더 주입 없음 |
| U-08 | 크기: 정확히 20MB | 201 — multipart 봉투 때문에 413 이 나면 결함 (D-025). **실제 HTTP** 로 (E-10) |
| U-09 | 크기: 20MB + 1바이트 | 413 `PAYLOAD_TOO_LARGE` — 실제 HTTP |
| U-10 | 빈 파일 (0바이트) / `file` 파트 없음 / 깨진 multipart | 빈 파일·파트 없음 → 400 `VALIDATION_FAILED` (`fieldErrors[].field = file`, `REQUIRED` — README §16.1, D-048 A-20), 메타데이터 행·저장 파일 0. 구조가 깨진 multipart → 400 `MALFORMED_REQUEST` — **현재 구현은 500** 이고 Phase 6 에서 고친다 (D-049) — 그 전까지 이 셀은 Phase 6 게이트 항목이다 |
| U-11 | 이미지 디코드 폭탄 (헤더상 50000×50000 PNG) | 크기 상한 검사를 구현하면 거부. 구현하지 않았으면 "미검증" 으로 보고 (D-025 "검토") |
| U-12 | 한글 파일명 `보고서 최종.pdf` | 다운로드 `filename*=UTF-8''…` 로 원래 이름 복원 |
| U-13 | 다른 Task 의 댓글에 첨부 (경로·대상 불일치를 만드는 조작) | 앱이 거부 + DB 복합 FK `(comment_id, task_id)` 최후 방어 |
| U-14 | 보관된 Task (와 그 댓글) 에 업로드·첨부 삭제 | 409 `TASK_ARCHIVED`. 삭제된 댓글에 업로드 → 409 `COMMENT_DELETED` |
| U-15 | 저장소 쓰기 실패를 강제 (선택 — 저장소 설계에 따라) | 메타데이터 행과 파일이 어긋나지 않음 (둘 다 없거나 정리 정책대로) — 결과를 기록 |
| U-16 | 20MB 업로드 중 서버 힙 | 파일 전체를 힙에 올리지 않는 스트리밍 저장 (NFR-125) — 코드 검토 + U-08 실행 |
| U-17 | multipart 가 아닌 요청 (`application/json`) | 415 `UNSUPPORTED_MEDIA_TYPE` |
| U-18 | 파일명 정규화 (D-048 A-20, 계약 `uploadTaskAttachment` 의 순서 ①~⑤ — 저장 키와 무관한 표시·다운로드 이름, AC-233) | ① NFC (NFD `한글.pdf` → 응답 `fileName` 이 NFC) ② 경로 구분자 (`/`·`\`) 와 제어 문자 (Cc — U+0000–U+001F·U+007F–U+009F) 제거 ③ 앞뒤 공백 제거 ④ 비면 (`"   "`, `"///"`, `"\u0007"`) 400 `VALIDATION_FAILED` (`field = file`, `INVALID_VALUE`) ⑤ 255자 (코드 포인트) 초과는 **확장자를 보존해** 기본 이름 쪽을 자른다 — 오류 아님: 300자 + `.pdf` → 255자이고 `.pdf` 로 끝남 · 4바이트 문자 (😀) 로 채운 이름도 코드 포인트로 255 · 맨 앞 `.` 은 확장자가 아니다 (`.` + 300자 → 앞에서부터 255자) · 확장자만으로 255자를 넘으면 앞에서부터 255자. 다운로드 `filename*` 도 같은 이름. 경로가 섞인 이름은 구분자 **문자만** 지운다 — `..\..\notes.txt` → `....notes.txt` (마지막 경로 요소만 남기는 것이 아니다 — 계약 ②, AC-233(d)) |
| U-19 | 첨부 개수 상한 (D-048 A-23 — 계약은 **삭제되지 않은** 첨부를 센다) | Task 첨부는 **그 Task 의 댓글 첨부를 포함해** 100개: 99개 (Task 90 + 댓글 9) 에서 Task 첨부 1개 201, 다음 업로드 (Task·댓글 어느 쪽이든) 422 `LIMIT_EXCEEDED`. 댓글 하나의 첨부 10개째 201, 11개째 422. 댓글 첨부 업로드는 댓글 10개·Task 100개를 모두 검사한다. 거부 뒤 메타데이터 행·저장 파일 증가 없음. 하나를 삭제 (소프트) 하면 다시 201 |

### 6.8 입력 검증·정보 노출 (V)

| # | 입력·검사 | 기대 |
|---|---|---|
| V-01 | `size=101` | 400 `VALIDATION_FAILED` (`field = size`, `OUT_OF_RANGE`) |
| V-02 | `page=-1`, `size=0`, 숫자 아닌 값 | 400 `VALIDATION_FAILED` |
| V-03 | 허용 목록 밖 `sort` (`password,asc`, `title;DROP TABLE tasks`) | 400 `VALIDATION_FAILED` (`field = sort`, `INVALID_VALUE`) — SQL 에 들어가지 않는다 |
| V-04 | enum 밖 값 (`priority: "CRITICAL"`) | 400 `VALIDATION_FAILED` (`INVALID_VALUE`) |
| V-05 | 길이 초과 (제목 상한 + 1, 댓글 10,001자, TEXT 필드 5,001자) | 400 `VALIDATION_FAILED` (`TOO_LONG`) |
| V-06 | UUID 형식이 아닌 **경로** ID (`/tasks/not-a-uuid`, 하이픈 없는 32자, 중괄호) | 404 `RESOURCE_NOT_FOUND`, 없는 리소스와 같은 본문 (D-045 — 500 아님, 형식 정보 비노출). UUID 는 8-4-4-4-12 형식만 받고 대소문자는 구분하지 않는다 (D-049 — 있음: `RequestValidationTest`). 본문·쿼리의 잘못된 UUID 는 400 `VALIDATION_FAILED` (`INVALID_FORMAT`) |
| V-07 | 깨진 JSON / 잘못된 Content-Type | 400 `MALFORMED_REQUEST` / 415 `UNSUPPORTED_MEDIA_TYPE` |
| V-08 | 계약에 없는 필드·서버 소유 필드 위조 (`authorId`, `projectId` 이동, `createdAt`, `archivedAt`, `updateWorkflowStatus` 의 `category`) | 400 `VALIDATION_FAILED` (`UNKNOWN_FIELD` — 요청 본문 `additionalProperties: false`) |
| V-09 | 500 응답 (E-17 트리거로 유발) | `INTERNAL_ERROR` + `traceId` 만 — 스택 트레이스·예외 클래스·SQL·트리거 메시지 카나리·내부 경로 없음 (D-010, NFR-011) |
| V-10 | 수신 `traceparent`·`X-Trace-Id` | 응답 `traceId` 는 서버가 만든 값 (수신값과 다름) 이고 같은 요청의 로그 줄에 있다 (D-033, NFR-182) |
| V-11 | 존재 은닉 | §6.1 규칙 4 |
| V-12 | 민감정보 | 가입·로그인·재설정·비밀번호 변경·업로드 흐름 동안 캡처한 로그 (`OutputCaptureExtension`) 와 저장된 감사 로그·활동 이력에 비밀번호·토큰·세션 ID·쿠키·재설정 링크·파일 내용 없음 (NFR-010, NFR-163) |
| V-13 | Actuator | `health`·`info` 외 엔드포인트 404, 익명 health 응답에 내부 정보 (DB URL 등) 없음 (NFR-181) |
| V-14 | 다른 워크스페이스 ID 를 필터로 넘긴 목록 (`listProjects`·`getDashboardOverview` 의 `workspaceId`) | 404 `RESOURCE_NOT_FOUND` — 존재하지 않는 ID 를 넘긴 경우와 같은 응답. Phase 7 (구현됨 — `DashboardAccessSecurityTest`): 대시보드 3 목록의 `workspaceId`·`projectId` 도 — 다른 워크스페이스·무작위·읽을 수 없는 프로젝트·다른 종류의 ID 13종 → 같은 404 본문, 대문자 UUID 허용, 반복·형식 오류 400, **보관됐지만 읽을 수 있는 프로젝트 → 200 빈 결과** (D-081), 빈 값·공백 → 400 `INVALID_FORMAT` (D-086 — 전에는 범위가 넓어졌다, P7-S-02) |
| V-15 | 로그인 후 돌아갈 경로 `returnTo` | `https://evil.example`, `//evil.example`, `javascript:` → 대시보드로 (같은 오리진 상대 경로만, FR-310, NFR-016, A-28) — RTL + E2E-12 |
| V-16 | CORS | 다른 오리진 `Origin` 헤더 요청에 CORS 허용 헤더 없음 (NFR-017) |
| V-17 | 시간대 설정 (`updateCurrentUser`) | IANA 지역 ID 가 아닌 값·고정 오프셋 (`+09:00`) → 400 `VALIDATION_FAILED` (`INVALID_FORMAT`) |
| V-18 | 경로는 있으나 지원하지 않는 메서드 | 405 `METHOD_NOT_ALLOWED` + `Allow` 헤더 — 예: `DELETE /teams/{teamId}` (팀 삭제 오퍼레이션 없음 — D-044, AC-016), 대상 불변 |
| V-19 | 검사 순서 (README §2.2 + D-049 실측: CSRF 403 → 인증 401 → **경로 변수 형식 404 → 쿼리 400 → 본문 400**/413/415 → 리소스 접근 404 → 역할 403 → 409·422) | 한 요청에 두 문제를 겹쳐 앞 단계 코드가 나오는지 대표 사례로 확인: 토큰 없음 + 세션 없음 → 403 `CSRF_INVALID` · 세션 없음 + UUID 가 아닌 경로 → 401 (인증이 경로 형식보다 먼저 — 있음: `RequestValidationTest`) · UUID 가 아닌 경로 + 잘못된 본문 → **404** (경로 형식이 본문보다 먼저 — D-049, Spring 이 파라미터를 선언 순서로 해석) · 비구성원 (UUID 경로) 의 잘못된 본문 → 400 (본문 형식이 리소스 접근 404 보다 먼저) · 비구성원의 비래스터 preview → 404 (422 아님, TS-10) · VIEWER 의 보관 Task 수정 → 403 (409 아님) · 보관 프로젝트 안 보관 Task 쓰기 → 409 `PROJECT_ARCHIVED` (TS-12). **예외**: 해석할 수 없는 쿼리 문자열은 이 모든 단계보다 먼저 400 이다 (V-20) |
| V-20 | 해석할 수 없는 쿼리 문자열 — 잘못된 퍼센트 인코딩·UTF-8 (`%FF`·`%ED%A0%80`·`%C0%AF`·`%ZZ`·끝이 잘린 `%E`), 이름 없는 값 `?=1`, 파라미터 1,001개 이상 | 400 `MALFORMED_REQUEST` — CSRF·인증·경로 판정보다 **먼저**(보안 체인 앞 필터 — 비로그인·CSRF 없는 쓰기·없는 경로도 400, 쿠키 없음, 보안 헤더는 체인과 같음), 로그에는 값·쿼리·스택 없는 INFO 한 줄 (`%0A` 로 줄 위조 불가). PUT·PATCH·DELETE 폼 본문의 깨진 `%` 는 500 이 아니라 평소 판정 (401·403·415 — `FormContentFilter` 끔). D-086·D-089, `MalformedQueryHttpSecurityTest`·`Phase7QueryDecodingHttpSecurityTest`·`FormContentHttpSecurityTest`·`shared.presentation.web.QueryDecodingFilterOrderTest` |
| V-21 | 쿼리 스칼라 표기 (D-071 의 쿼리 불리언 규칙을 넓힘) | 빈 값·공백 UUID·날짜 → 400 `INVALID_FORMAT` (필수 파라미터의 빈 값은 기존대로 `REQUIRED`), 날짜는 본문 날짜와 같은 STRICT (오프셋·시각 꼬리·5자리 연도 `+10000-01-01` → `INVALID_FORMAT`, 0000~0999 년 → `OUT_OF_RANGE`), 정수는 10진 숫자만 (`0x64`·`#64`·`+20`·`" 5 "`·전각 숫자 → `INVALID_FORMAT`, 범위 검사는 그대로), 두 번 주면 첫 값, 쿼리 검사가 리소스 접근보다 먼저. D-086·D-089, `QueryScalarStrictnessSecurityTest`·`Phase7DashboardInputSecurityTest`·`shared.presentation.web.QueryScalarBindingAdviceTest` |

### 6.9 구현 위치와 Phase

| 묶음 | 클래스 (`com.taskflow.security`) | Phase |
|---|---|---|
| W-01 ~ W-10, W-14 ~ W-15 | `WorkspaceAccessSecurityTest` | 2 (탈퇴·제거 연쇄 W-08·W-09 는 계약상 3) |
| W-11 ~ W-13 | `ProjectAccessSecurityTest`, `TeamAccessSecurityTest` | 3 |
| M-01 ~ M-12, M-16 (상태 목록) | `ProjectAccessSecurityTest`, `TaskAccessSecurityTest` | 3 |
| M-16 (전환 규칙) ~ M-19 | 구현됨 (테스트 소스로 행·셀 확인): `WorkflowStatusAccessSecurityTest` — M-16 (`getWorkflowTransitions`)·M-17 (`createWorkflowStatus`·`updateWorkflowStatus`·`archiveWorkflowStatus`·`replaceWorkflowTransitions`) 매트릭스 `everyWorkflowOperationAnswersEveryActorAsTheMatrixSays` (+ WS-ADMIN·WS-OWNER 열), `CustomFieldAccessSecurityTest` — M-18 (`listCustomFields`)·M-19 (정의·옵션 관리 7개) 매트릭스 `everyCustomFieldOperationAnswersEveryActorAsTheMatrixSays` | 4 |
| M-11 (상태·일정 변경), M-13 ~ M-14, M-34 ~ M-38 | 구현됨 (P5-T06 — 예정했던 `TaskAccessSecurityTest` 확장·`MilestoneAccessSecurityTest`·`ViewAccessSecurityTest` 를 **한 매트릭스로 합침**, D-069): `Phase5AccessMatrixSecurityTest` (Phase 5 14 오퍼레이션 × §6.1 행위자 + 참여자 VIEWER + 암묵 MANAGER 2종, 대조군·부작용 없음·404 = 무작위 UUID). 같은 Phase 의 반증 묶음: `Phase5PathlessIdorSecurityTest` (경로에 프로젝트가 없는 Task·의존성·마일스톤 엔드포인트의 대상 상태 전부·다른 프로젝트/워크스페이스 참조·`milestoneId` 필터·거부 본문에 다른 엔터티 없음), `Phase5InputSecurityTest` (CSRF 새 쓰기 10종 × 위조 5가지·대량 할당·스칼라 강제 변환·D-063 날짜 범위·쿼리 남용·불리언 쿼리 `true`/`false` 만 — D-071), `Phase5AtomicityRaceSecurityTest` (E-17 쓰기 원자성·경쟁 직렬화·의존성 삭제 ↔ 보관·소속 확인 뒤 잠금 — D-069·D-071), `Phase5ResourceBoundsSecurityTest` (보드·타임라인 응답 상한 — 타임라인 간선 5,000 포함, D-069·D-071) | 5 |
| M-15, M-20 ~ M-33, N, U | 구현됨 (Phase 6) — 예정했던 `security.*SecurityTest` 이름 대신 **모듈 패키지** (D-076·D-077, 테스트 소스로 행 확인): M-20 ~ M-25 `collaboration.CommentAccessIntegrationTest` (매트릭스 + 경로에 프로젝트 없는 `/comments/{id}` IDOR), M-26 ~ M-29·M-32·M-33 `attachment.AttachmentAccessIntegrationTest` + `attachment.AttachmentPathlessIdorIntegrationTest`, M-30·M-31 `collaboration.CommentAttachmentIntegrationTest`, M-15 `task.TaskActivityListIntegrationTest`, N-01 ~ N-05 `notification.NotificationApiIntegrationTest` (수신자 규칙은 `notification.NotificationAssignmentIntegrationTest`·`NotificationCommentIntegrationTest`·`collaboration.CommentNotificationIntegrationTest`), U-01 ~ U-07·U-10·U-17·U-18 `attachment.AttachmentUploadIntegrationTest`, U-08·U-09·U-10 (깨진 multipart)·U-12 `attachment.AttachmentUploadLimitHttpIntegrationTest` (실제 HTTP), U-15 `attachment.AttachmentAtomicityIntegrationTest`, U-19 `attachment.AttachmentLimitIntegrationTest`. 반증 검토 (P6-T06, security-reviewer) 가 `com.taskflow.security` 에 더하는 클래스는 그 작업의 보고·`security-review.md` Phase 6 절에 보안 검토(P6-T06)의 반증 묶음(`security` 패키지): 1단계 `Phase6AttachmentAccessSecurityTest`(첨부 6 오퍼레이션 매트릭스 — M-26 ~ M-33)·`Phase6UploadAttackSecurityTest`·`Phase6UploadHttpSecurityTest`(실제 Tomcat)·`Phase6NotificationSecurityTest`·`Phase6ActivitySecurityTest`, 2단계 `Phase6CommentAccessSecurityTest`(댓글 5 + `listCommentReplies` × 13열 — M-20 ~ M-25·M-30·M-31)·`Phase6CommentInputSecurityTest`(CSRF 4방식·대량 할당·본문 경계·P6-S-05·P6-S-06)·`Phase6CommentHttpSecurityTest`(실제 Tomcat — 413/400/415 ↔ 404, P6-S-04). | 6 |
| M-39 ~ M-40 | 구현됨 (P7-T05): `DashboardAccessSecurityTest#everyDashboardOperationAnswersEveryActorAsTheMatrixSays` (4행 × 9열 — 참여자 VIEWER·워크스페이스 OWNER/ADMIN 의 암묵 MANAGER 포함, 전후 차분·404 = 무작위·대조군). M-40 의 "포함" = 범위에 든다 (`projectId` 로 좁혀도 200, overview·지연 목록에 반영) — 내 업무 항목은 **담당**일 때만 (참여 ≠ 담당, VIEWER·암묵 MANAGER 는 담당자가 될 수 없다), "제외" = 모든 수의 차분 0·`projectId` 404 = 무작위·`assigneeId` 로도 셀 수 없음. 입력 `Phase7DashboardInputSecurityTest`, 쿼리 해석·스칼라 `Phase7QueryDecodingHttpSecurityTest`·`MalformedQueryHttpSecurityTest`·`FormContentHttpSecurityTest`·`QueryScalarStrictnessSecurityTest` (P7-FIX-B1 — V-20·V-21) | 7 |
| WBS 계층 경로 (D-131·D-133·D-134) | 구현됨: `HierarchyAccessMatrixSecurityTest`(WBS-05·WBS-08 — 계층 오퍼레이션 접근 행렬: VIEWER 403·비구성원 404·보관된 프로젝트 409, 남의 `parentTaskId`·`afterTaskId`·`rootTaskId` = 무작위 UUID 와 같은 답) · WBS-14 보안 검토(`security-review.md` WBS14-5 — 세 클래스·8 테스트, 가드 깨뜨려 보기 GB1~GB8 빨강 확인): `ForeignHierarchyIdLockSecurityTest`(다른 워크스페이스·다른 프로젝트 Task 의 행과 그 `projects` 행을 쥔 채 — 쓰기 4 는 잠금 대기 0 으로 무작위 UUID 와 같은 422, `rootTaskId` 읽기 4 는 대기 0 으로 같은 200 빈 결과. 잠금 대기는 요청이 도는 동안 200 ms 마다 표본으로 잰다(`LockWaits.maxUntilDone` — 조회 전에 쉬어 InnoDB 캐시의 100 ms 최소 유휴 시간을 넘긴다, 완료 한도 15 초), 클래스 시작에 `innodb_lock_wait_timeout` > 15 초를 단언 (풀 연결 하나의 세션 값과 전역 값 둘 다 — WBS-15 리뷰 L3) — WBS-14 리뷰 R1 → WBS-15, `TaskHierarchyConcurrencyIntegrationTest` 의 대기 0 판정도 같은 도우미)·`HierarchyInputSecurityTest`(`leafOnly`·`rootTaskId` 엄격 판정이 프로젝트 접근보다 먼저, 반복 `leafOnly` 는 첫 값, 이상한 `moveTask` 본문은 Task 조회 전 400, VIEWER·비구성원은 남의 참조 ID 와 무작위를 구별 못 함)·`HierarchyMoveRaceSecurityTest`(`moveTask` 순환 경쟁·최대 깊이 경쟁 각 50회) | 9 |
| C | 구현됨: `contract.ContractSecurityCrossCheckTest` (P-18 — 모든 비GET 오퍼레이션의 토큰 없음 403 = C-01, P1-T06)·`identity.infrastructure.security.SecurityChainTest` (C-02·C-06·D-012a 기본형). 예정: `CsrfProtectionSecurityTest` (C-03 ~ C-05·C-07 — 실제 로그인 세션이 생기는 Phase 2) | 1 ~ 2 |
| S | `SessionLifecycleSecurityTest`, `PasswordPolicySecurityTest` | 2 |
| R | `RateLimitSecurityTest` + 단위 `identity.application.LoginRateLimiterTest` (이름은 구현에 맞춤) | 2 |
| V | `InputValidationSecurityTest`, `ErrorResponseLeakSecurityTest`, `SensitiveDataLoggingSecurityTest` | 1 부터 오퍼레이션이 생길 때마다 |
| L (§6.10) | 상한별 통합 테스트 — 리소스 모듈 패키지 (`workspace.WorkspaceLimitIntegrationTest` 등, 보안 패키지 아님) | 그 오퍼레이션의 Phase (2 ~ 6) |

### 6.10 개수 상한 (L) — D-021a, D-047, D-048 A-04·A-23, D-049

페이지 없는 목록의 크기를 묶는 **앱 강제** 상한이다. 보관된 항목을 포함해 돌려주는 목록 (상태·필드·옵션·마일스톤의 `includeArchived`·`archived=true`) 의 **보관분에는 상한이 없다** — 위험 수용 (D-049, P2 에서 필요하면 페이지네이션) 이므로 보관분이 많아도 거부하지 않는지를 대표 사례로 확인한다 (예: 보관된 상태 31개 + 활성 30개인 프로젝트의 `listWorkflowStatuses?includeArchived=true` 200). 상한까지는 성공, 하나 더는 422 `LIMIT_EXCEEDED` (참여자만 계약 `maxItems` 라 400) 이고, 거부 뒤 행 수가 그대로인지 확인한다. 상한까지 채우는 Given 은 `Fixtures` (application API, HTTP 미경유) 로 만든다 (DI-4) — 1,000 단위도 테스트 BCrypt 강도 (P-07) 덕에 수십 초 안일 것으로 보고, 실제 소요를 처음 실행 때 기록한다.

| # | 상한 | 오퍼레이션 | 경계 기대 | Phase |
|---|---|---|---|---|
| L-01 | 사용자당 소속 워크스페이스 100 (PERSONAL 포함 — `listWorkspaces` 항목 수 기준, 요구사항 A-39) | `createWorkspace` (생성자), `addWorkspaceMember` (추가되는 사용자) | 100번째 201, 101번째 422 (AC-015) | 2 |
| L-02 | 워크스페이스 구성원 1,000 | `addWorkspaceMember` | 1,000명째 201, 1,001명째 422 (AC-015) | 2 |
| L-03 | 워크스페이스당 팀 200 | `createTeam` | 200번째 201, 201번째 422 (AC-016) | 3 |
| L-04 | 프로젝트 구성원 1,000 | `addProjectMember`, `addProjectMembersFromTeam` (일괄 — 넘치면 한 명도 추가되지 않음, 한 트랜잭션) | 1,000명째 201·200, 넘으면 422 | 3 |
| L-05 | Task 참여자 50 | `createTask`, `replaceTaskParticipants` | 50명 2xx, 51명 **400** `VALIDATION_FAILED` (`TOO_LONG`) — TS-03 | 3 |
| L-06 | 프로젝트당 활성 상태 30 (보관된 상태는 세지 않음) | `createWorkflowStatus` | 30번째 201, 31번째 422 (AC-153) — 구현됨: `workflow.WorkflowStatusWriteIntegrationTest#aProjectHasAtMostThirtyActiveStatusesAndArchivedOnesDoNotCount` (보관 2개 + 활성 30개에서 422·상태 수 불변, 하나 보관 뒤 201, 보관분 목록 200), 동시 경쟁은 `workflow.StatusArchiveRaceIntegrationTest#twoConcurrentCreatesAtTwentyNineActiveStatusesLetExactlyOneIn` | 4 |
| L-07 | 프로젝트당 활성 필드 50 (D-021a) | `createCustomField`, `restoreCustomField` | 50번째 201, 51번째·50개일 때 복원 422 — TS-13. 구현됨: `customfield.CustomFieldDefinitionIntegrationTest#activeFieldsAreLimitedToFifty` (보관 3개 제외, 하나 보관 뒤 201), 동시 경쟁은 `customfield.CustomFieldLockIntegrationTest#concurrentFieldCreatesWaitForTheProjectRowAndNeverExceedFifty` | 4 |
| L-08 | 필드당 활성 옵션 100 | `createCustomFieldOption` / `createCustomField` 의 처음 `options` | 옵션 추가: 100번째 201, 101번째 422 / 필드 생성 본문 `options` 101개: **400** `VALIDATION_FAILED` (`TOO_LONG` — 계약 `maxItems: 100`). 구현됨 (옵션 추가 쪽): `customfield.CustomFieldDefinitionIntegrationTest#activeOptionsAreLimitedToOneHundred` (101번째 422, 하나 보관 뒤 201), 동시 경쟁은 `customfield.CustomFieldLockIntegrationTest#concurrentOptionCreatesWaitForTheFieldRowAndNeverExceedOneHundred` — 생성 본문 101개 400 은 이 갱신에서 확인하지 않음 | 4 |
| L-09 | 프로젝트당 활성 마일스톤 500 | `createMilestone`, `restoreMilestone` | 500번째 201, 501번째·500개일 때 복원 422 (AC-128) | 5 |
| L-10 | Task 첨부 100 (댓글 첨부 포함) · 댓글 첨부 10 — 삭제되지 않은 것만 센다 | `uploadTaskAttachment`, `uploadCommentAttachment` | U-19 (AC-234) | 6 |
| L-11 | 보드·타임라인 **응답** 상한 2,000 (데이터 상한 아님 — D-048 A-04) | `getBoard`, `getTimeline` / `createTask`·`restoreTask` | 활성 2,001건이면 응답은 2,000건 + `truncated=true`, 보드 열 `taskCount` 는 실제 개수 (D-011). 2,001번째 생성·복원은 **201·200** (`LIMIT_EXCEEDED` 없음) | 5 |
| L-12 | 부모 Task 당 하위 Task 200 — **보관된 하위 Task 포함** (D-049, `Task.subtasks` 가 보관분도 담는다) | `createTask` (`parentTaskId`), `updateTask` (`parentTaskId` 로 옮기기) | 활성 150 + 보관 50 인 부모에 하위 Task 생성 → 422 (보관분도 센다), 199개일 때 201. 다른 부모로 옮겨 새 부모가 200개를 넘으면 422. 이 오퍼레이션의 `LIMIT_EXCEEDED` 는 이 상한에만 쓰인다 (프로젝트 활성 Task 수는 무제한 — L-11) | 3 |
| L-13 | 최상위 댓글당 대댓글 500 — **삭제된 대댓글 포함** (D-049, 자리 표시로 `replies` 에 남는다) | `createComment` (`parentCommentId`) | 대댓글 500개 (그중 일부 삭제) 인 최상위 댓글에 답글 → 422, 499개일 때 201 | 6 |
| L-14 | Task 당 의존성 100 — 선행 + 후행 합계, **보관된 상대 포함** (D-049) | `addTaskDependency` | 선행 60 + 후행 40 인 Task 를 어느 쪽으로든 하나 더 → 422, 상대 (선행) Task 쪽이 100개여도 422 (새 의존성은 양쪽 목록에 나타나므로 둘 다 검사), 99개일 때 201 | 5 |
| L-15 | 워크스페이스 첨부 **용량** 2 GiB (2,147,483,648바이트, 설정값 `taskflow.attachment.workspace-quota` — 1바이트 미만이면 기동 실패, D-092) — 그 워크스페이스 모든 프로젝트의 **삭제되지 않은** 첨부 `size_bytes` 합 (**보관된 프로젝트·Task 포함**, 댓글 첨부 포함) + 들어오는 파일. 개인 워크스페이스도 같다, 사용자별 용량은 없다 | `uploadTaskAttachment`, `uploadCommentAttachment` | 정확히 한도까지 201, 1바이트 넘으면 422 `LIMIT_EXCEEDED` (Task·댓글 업로드 둘 다 — 저장한 파일 지움, 행·파일 그대로), 삭제한 첨부는 세지 않는다 (API 삭제 뒤 다시 201), 보관된 프로젝트의 첨부는 센다, 다른 워크스페이스는 영향 없음. **경쟁**: 한 워크스페이스의 두 Task 에 경계에서 동시 업로드 → 정확히 201 하나 + 422 하나, 합 ≤ 한도 (실제 스레드·실제 DB, `@RepeatedTest(3)`). 직렬화 = 두 업로드 트랜잭션의 **첫 행 잠금** `workspaces` 행 `FOR UPDATE` (cycle 2 부터 project 모듈의 `ProjectAccessService.lockWorkspaceForUpdate` → `WorkspaceAccessService.lockForUpdate` — attachment 는 `workspaces` 표를 직접 잠그지 않는다, 리뷰 c1 R1·가드 G11), 합은 그 뒤에 읽는다. **잠금 순서** (ADR-011 §3.4): workspaces (X) → projects (S) → tasks (X) → task_comments (X) — 워크스페이스 행을 잠그는 다른 경로 (구성원 추가·역할 변경·제거, 팀·프로젝트 생성, 프로젝트·팀 구성원 추가) 도 그것을 첫 잠금으로 잡는다. 교착 없음: 업로드가 행을 쥔 채 ∥ 구성원 제거, 구성원 제거가 행을 쥔 채 ∥ 업로드 — 둘 다 완료. 판정 순서: 개수 상한 → 용량 → 429 (용량 거절은 업로드 한도를 쓰지 않는다 — R-13). 구현됨: `attachment.AttachmentWorkspaceQuotaIntegrationTest` (자기 컨텍스트, 용량 1000B — 7), `attachment.application.AttachmentServiceTest` (+3 — 순서·1바이트 초과·잠글 워크스페이스 없음 404), `attachment.infrastructure.AttachmentWorkspaceQuotaSettingsTest` (3). 가드: G4 용량 검사 끔 → 통합 5 + 단위 1 빨강 · G5 `FOR UPDATE` 뺌 → 경쟁 테스트 3회 모두 빨강. 합 쿼리의 EXPLAIN·시간: `performance.AttachmentWorkspaceUsagePerformanceTest` (`perfTest` — 5,000행 중앙값 1.785 ms (cycle 1)·cycle 2 다시 잼 1.979 ms, 50,000행 18.967 ms — 행당 ≈0.38 µs, 같은 인덱스 계획; 다음 단계는 워크스페이스당 첨부 **행 수**(삭제 행 포함) 약 2.5만부터 덮는 인덱스, 10~15만부터 V10 — 늘려 잡은 추정, §13.9 P8-T02). 웹 업로드 화면의 422 문구는 개수 상한과 용량을 함께 말한다 (`detail` 을 읽지 않음) | 8 |

## 7. 계약 테스트 (D-028)

| 게이트 | 검증 | 권장 구현 | Phase | 위치 |
|---|---|---|---|---|
| ① 구현 ⊆ 계약 | 모든 핸들러 매핑 (메서드 + 경로) 이 계약 `paths` 에 있다 (서버 `/api/v1` 접두는 정규화) | `RequestMappingHandlerMapping` 을 열거 → 경로 변수 정규화 → 계약과 비교. 제외 목록 (오류 컨트롤러, actuator) 은 명시적으로 | 1 | 있음: `contract.ContractDriftTest` (`implementedEndpointsAreDeclaredInTheContract`) |
| ② implemented ⊆ 매핑 | `x-taskflow-status: implemented` 오퍼레이션이 실제로 매핑돼 있다. **역방향 (P-03)**: 매핑돼 있는데 `planned` 면 실패 (표시 갱신 누락). 현재 88개 전부 `planned` | ① 의 열거 재사용 | 1 | 같은 클래스 (`operationsMarkedImplementedAreActuallyMapped`) |
| ③ 응답 ⊆ 스키마 | 통합 테스트의 **모든** 응답이 그 오퍼레이션·상태 코드의 스키마에 맞다. 계약의 응답 목록에 없는 상태 코드를 돌려주면 실패 | networknt `json-schema-validator` 3.0.8 (D-045 P-16, D-002 추가 — D-047). `TestApi` 가 응답마다 검증 (MockMvc 의 최적 매칭 패턴으로 오퍼레이션 식별). 바이너리 (다운로드·미리보기) 는 헤더만 | **2** (D-047 — Phase 2 첫 작업으로 도입·자기 검증, 이후 매 Phase). 단 problem 응답 (`Problem`·`FieldError`) 의 계약 준수는 Phase 1 에 구현됨 — `ProblemContractConformanceTest` (P1-T06, 상태 코드 계열마다 계약 파일에서 기대값을 읽는다) | `contract.ResponseSchemaValidatorSelfTest` + 공용 래퍼 |
| ④ 오류 코드 일치 | 백엔드 `ErrorCode` enum 이름 집합 = 계약 `ErrorCode` enum (**54종**), 코드별 HTTP 상태 = 계약 `ErrorCode` 설명 표, `FieldErrorCode` 도 같게 | YAML 파싱 후 양방향 차집합 출력 + 상태 표 대조 | 1 — 구현됨 (P1-T06 에서 백엔드 enum 을 54종으로 동기화. `fieldErrors[].code` 매핑은 `shared.presentation.rest.FieldErrorCodesTest`) | `contract.ContractDriftTest` (`errorCodesMatchTheContract`, `errorCodeHttpStatusesMatchTheContractTable`) |
| 프런트 소진 | `Record<ErrorCode, …>`·`Record<FieldErrorCode, …>` (tsc) + ko/en 메시지 존재 (NFR-063) | `npm run typecheck`, `apps/web/tests/i18n/error-messages.test.ts` | 2 (서버 오류를 처음 화면에 보이는 인증 화면과 함께 — 현재 `src/api/errors.ts` 는 problem 정규화만) | — |
| 추가: 오퍼레이션별 허용 코드 (P-20) | 응답 `code` 가 그 오퍼레이션·상태의 계약 설명 (오퍼레이션 응답 설명, 없으면 공통 응답 `BadRequest`·`Forbidden`·`NotFound` 등의 설명) 에 나열된 코드다 — 예: `archiveTask` 의 409 는 `VERSION_CONFLICT`·`PROJECT_ARCHIVED` 만 | 응답 설명의 백틱 코드 파싱 → `TestApi` 가 대조 | **2** (D-047) | 공용 래퍼 |
| 추가: 오류 코드 커버리지 (P-21) | 계약 `ErrorCode` 중 어떤 테스트에서도 관측되지 않은 코드 목록을 출력 → 테스트 누락 또는 죽은 코드 (부록 A 가 각 코드의 예정 검증 위치) | `TestApi` 가 관측한 `code` 를 모아 실행 끝에 보고 | 2 부터 수집, 8 게이트 (빈 목록) | `support.contract.ObservedErrorCodes` (수집 `support.contract.ContractValidator#assertConforms`, 보고 `apps/api/build/reports/contract/observed-error-codes.txt` — 이 행의 옛 이름 `contract.ErrorCodeCoverageReport` 는 없는 클래스였다, 2026-11-09 Queen 정정 — D-101) |
| 추가: version 필수 | `version` 을 가진 리소스 (D-009 + D-041 C-01) 를 바꾸는 오퍼레이션 (README §5 목록 — 모든 PATCH, `PUT …/participants`·`PUT …/workflow-transitions`, 모든 `…/archive`·`…/restore`) 의 본문 `required` 에 `version` 이 있고 `deleteComment` 는 쿼리 `version` 이 required. **역방향**: README §5 의 "`version` 을 받지 않는 변경" 에는 `version` 이 없다 (TS-09) | 계약 정적 검사 | 2 | `contract.VersionRequiredContractTest` |
| 추가: 금지 오퍼레이션 없음 | Task·프로젝트·상태·필드·옵션·마일스톤의 물리 삭제 (`DELETE`) 오퍼레이션이 없다 (댓글·첨부·의존성·마일스톤 연결·구성원 제외, NFR-026). 감사 로그를 고치거나 지우는 오퍼레이션이 없다 (NFR-161) | 계약 정적 검사 (허용 목록) | 1 | `contract.ForbiddenOperationContractTest` |
| 추가: 보안 선언 = 실제 (P-18) | 보안 요구의 **모든 대안에 `sessionCookie`** 가 있는 오퍼레이션: 익명 (유효 CSRF 토큰 보유) → 401 `AUTHENTICATION_REQUIRED`. 세션 없는 대안이 있는 오퍼레이션 (`getCsrfToken`, `register`, `login`, `logout`, `requestPasswordReset`, `confirmPasswordReset`) 은 세션 없이 401 이 아니다. **GET 이 아닌 모든 오퍼레이션** (공개 포함): 토큰 없음 → 403 `CSRF_INVALID` (CSRF 가 인증보다 먼저). 경로 변수는 **존재하지 않는 UUID** — 인가가 뚫려도 아무것도 바뀌지 않게. 아직 구현되지 않은 공개 오퍼레이션의 404 (핸들러 없음) 는 정상으로 본다 | 계약 파일에서 파라미터화 — 오퍼레이션이 늘면 검사도 자동으로 는다 (Forge `SpecAuthorizationCrossCheckTest`) | **1 — 구현됨** (P1-T06) | `contract.ContractSecurityCrossCheckTest` |

게이트 ③ 도구 — **networknt `json-schema-validator` 3.0.8 로 결정** (D-045 P-16 수락, D-002 표 추가 — D-047, 도입 Phase 2):

| 후보 | 버전 (2026-10-25 Maven Central, 확인함) | 라이선스 | 판단 |
|---|---|---|---|
| networknt `json-schema-validator` | 3.0.8 (2026-10-02) | Apache-2.0 (POM, 확인함) | **채택**. Jackson 3 (`tools.jackson`) 의존 — Boot 4 와 정렬, JSON Schema 2020-12 (= OpenAPI 3.1 방언). 계약 (`openapi: 3.1.1`) 에서 오퍼레이션별 스키마를 꺼내 `$ref`·판별 유니온 (`CustomFieldValueInput` 의 `discriminator`) 을 해석하는 얇은 어댑터가 필요하다 |
| atlassian `openapi-request-validator-mockmvc` | 3.0.0 (2026-05) | 미확인 | 채택하지 않음 — swagger-parser v3 기반이라 OpenAPI 3.1 nullable 문법·Jackson 2 동반·Spring 7 호환이 불확실 |

도입 조건 (Phase 2): nullable 3.1 문법·problem+json·판별 유니온·경로 매칭을 **일부러 틀린 응답**으로 시험해 잡는지 `ResponseSchemaValidatorSelfTest` 로 고정한다 (자기 검증 — §14.2 상시 장치). 계약 문서 자체의 유효성 검사 (lint) 는 P0-T05 의 도구 (Redocly — README §13) 로 CI 에 넣는다 (원본 §13 "OpenAPI 계약 검증").

## 8. 마이그레이션 테스트 (소유: database-engineer)

- **빈 DB**: 싱글턴 컨테이너 안에 테스트 클래스마다 새 데이터베이스 `tf_mig_<무작위>` 를 만들고 → 앱과 같은 Flyway 설정 (위치·문자셋) 으로 전체 적용 → 검사 → DROP. 별도 컨테이너를 띄우지 않는다 (NFR-023).
- 스키마 검사 (information_schema 로 자동화):

| 검사 | 근거 |
|---|---|
| 전체 적용 성공, 실패 이력 0, `validate` 통과 | 원본 Phase 1, NFR-023 |
| 두 번째 `migrate` 는 적용 0건 | 멱등 |
| 테이블 기본 문자셋·콜레이션 `utf8mb4` / `utf8mb4_uca1400_ai_ci`, **정확 일치 컬럼** (정규화 이메일, `field_key`, 저장 키, dedupe 키, 토큰 해시, enum 코드 — `category`·`priority`·역할·`type`·`cause` 등) 은 **`utf8mb4_nopad_bin`** — 스키마 명세의 목록과 대조 (`utf8mb4_bin` 이면 실패) | D-035, D-041 P-08, NFR-025 |
| **끝 공백·대소문자** (현재 `migration.NopadCollationTest` 가 같은 범위) — 원시 SQL 로: 상태 `category = 'DONE '` (끝 공백)·`'done'` (소문자) → CHECK `IN (…)` 위반으로 거부 — `utf8mb4_bin` (PAD SPACE) 이었다면 `'DONE '` 이 통과했다 (실측). nopad 이므로 끝 공백만 다른 식별 문자열은 DB 에서 다른 값이다 — 이메일 정규화 (trim·소문자) 와 `field_key` 형식 검사 (`^[a-z][a-z0-9_]{1,49}$`) 는 앱 통합 테스트 (Phase 2 이메일 정규화·R-02, TS-13) 가 맡는다 | D-041 P-08 |
| 제약·인덱스 이름 규칙 `fk_` / `uq_` / `ck_` / `ix_` | D-008 |
| 모든 `id`·`*_id` 컬럼 타입 `uuid` | D-006 |
| `*_at` 컬럼 `datetime(6)`, 날짜 일정 `date` | D-007, NFR-201 |
| `version BIGINT NOT NULL DEFAULT 0` 이 D-009 대상 테이블 + D-041 C-01 의 `users`·`teams`·`workspace_members`·`project_members`·`project_settings` 에 있다 | D-009, D-041 C-01 |
| 엔진 InnoDB | CLAUDE.md §6 |
| Spring Session 테이블 존재, 이름이 세션 설정과 일치 (E-16) | D-012 |

- 제약 부정 테스트 — 앱을 거치지 않는 원시 SQL 로, DB 가 직접 거부해야 한다 (NFR-021, NFR-022). **오류에 기대한 제약 이름이 나오는지까지** 단언한다 (다른 제약 때문에 실패해서 통과하는 착시 방지):

| 제약 | 시나리오 |
|---|---|
| `tasks(status_id, project_id) → workflow_statuses(id, project_id)` | TS-04 |
| `tasks(parent_task_id, project_id) → tasks(id, project_id)` | D-017 |
| `tasks(project_id, assignee_id) → project_members` | TS-02 |
| `task_participants` PK `(task_id, user_id)` + `(project_id, user_id) → project_members` | TS-03 |
| 값 테이블 `(task_id, project_id)`·`(field_id, project_id, field_type)` + `field_type` CHECK | TS-05, TS-13 |
| `custom_field_options (id, field_id)` — 다른 필드의 옵션 | TS-05 |
| `task_comments` 부모 = 같은 Task (복합 FK) | TS-11 |
| 첨부 `(comment_id, task_id)` 복합 FK | TS-10, TS-11 |
| `milestone_tasks` 같은 프로젝트 + `UNIQUE(task_id)` | D-023 |
| `task_dependencies` UNIQUE (+ 자기 참조 CHECK 를 두면 그것도) | TS-08 |
| `notifications UNIQUE(recipient_id, dedupe_key)` | D-026 |
| `project_members(workspace_id, user_id) → workspace_members` | D-019 |
| `priority`·`category`·`workspaces.type`·`field_type` CHECK 범위 밖 값 (끝 공백·소문자 포함 — 위 nopad 행) | D-015, D-016, D-021 |
| 정규화 이메일 UNIQUE, `field_key` 프로젝트 안 UNIQUE (보관 포함) | D-012, D-021 |
| `task_comments`: `deleted_at IS NULL` 이면 본문 1~10,000자, `deleted_at IS NOT NULL` 이면 `body IS NULL` (CHECK) — 삭제됐는데 본문이 남은 행·삭제 안 됐는데 본문이 NULL 인 행 둘 다 거부 | D-046, D-048 A-01 (TS-11) |
| `task_activities.cause`: `NOT NULL DEFAULT 'USER'` + CHECK 6값 (`USER`·`MEMBER_REMOVED`·`ROLE_CHANGED`·`STATUS_ARCHIVED`·`PARENT_ARCHIVED`·`PARENT_RESTORED`) — NULL·목록 밖 값 거부, 생략하면 `USER`. `field` 는 `type = 'UPDATED'` 일 때만 값 (CHECK) | D-044, D-048 A-02·A-21 |
| `attachments.size_bytes > 0` (빈 파일 행 거부) | D-048 A-20 (U-10) |

- **값 보존 마이그레이션** (Phase 4 게이트 "기존 값 손상 없이 마이그레이션", 이후 기존 테이블을 바꾸는 모든 마이그레이션): Flyway `target = 직전 버전` 까지 적용 → 대표 데이터 삽입 → 최신까지 적용 → 값·행 수 동일 단언.
- **부모 FK 경쟁** (V11 뒤 — D-019·D-128·D-133): `migration.ParentFkConcurrencyTest` (옛 이름 `DepthGuardConcurrencyTest` — 깊이 가드가 V11 에서 사라져 WBS-15 에서 이름을 바꿈, WBS-02 리뷰 R5) — V11 이 다시 만든 복합 FK `fk_tasks__tasks__parent` (`(project_id, parent_task_id) → tasks(project_id, id)`) 와 `ck_tasks__not_own_parent` 가 READ COMMITTED 의 동시 요청 경쟁에서도 깨지지 않는다 (뒤 세션의 잠금 대기를 `LockWaits` 로 확인한 뒤 앞을 끝낸다). 경쟁 연결의 세션 `innodb_lock_wait_timeout` 20초는 연결을 풀에 돌려주기 전에 `DEFAULT` (전역 값) 로 되돌린다 — 풀은 세션 변수를 되돌리지 않는다 (WBS-15 리뷰 L3). `InvariantCoverageTest.CONSTRAINT_SUITES` 에 같은 자리로.
- **대표 시드 검사 SQL 의 규칙** (WBS-15 — WBS-13 리뷰 R4): `migration.SeedHierarchyCheckSqlTest` 가 `database/seed/representative-seed-check.sql` ② 의 계층 검사 문장을 그 파일에서 읽어 (perfTest 와 같은 글자) 늘 롤백하는 트랜잭션 (`ConstraintTestSupport`) 안에서 돌린다. 같은 DB 에 다른 테스트의 데이터가 있어 간선을 넣기 전후의 차이만 본다: 사촌·다른 뿌리·2단계 프로젝트의 부모 → 하위 간선 +0, 조상 → 자손 (두 단계) +1, 자손 → 부모 +2, 그 2단계 프로젝트를 3단계로 만들면 그 부모 → 하위 간선도 +3, 규칙 줄 9개·라벨 그대로. 가드 셋 (규칙을 늘 0 으로·자손 → 조상 방향 빼기·다단계 범위 빼기) 모두 빨강 확인 뒤 원복.
- **Gradle 입력 — 시드·검사 SQL** (고침 — WBS-15 리뷰 L4): `apps/api/build.gradle` 이 `database/seed/` 를 `test`·`perfTest` 의 입력으로 선언한다 (`inputs.dir(…)` — 속성 이름 `representativeSeed`, `PathSensitivity.RELATIVE`, 계약·MariaDB 설정과 같은 방식). 그래서 검사·시드 SQL 만 고쳐도 `:test` 가 다시 돈다. 예전 함정: 선언이 없어 SQL 만 고친 변경에 `:test` 가 UP-TO-DATE 로 건너뛰었다 (WBS-15 c1 실측 — 처음 두 깨뜨려 보기 실행이 돌지 않았다). c2 확인 (`--tests '*SeedHierarchyCheckSqlTest'`): 바꾼 것 없는 두 번째 실행은 UP-TO-DATE, 검사 SQL 에 주석 한 줄만 더한 실행은 `:test` 를 다시 돌렸다 (1/1); 옛 빌드 파일로 같은 편집은 UP-TO-DATE — 원복 뒤 sha256·`cmp` 같음. 폴더가 없으면 테스트 태스크가 입력 검증에서 멈춘다 (두 테스트도 그 파일이 있어야 돈다). `--rerun` 은 이제 필요 없다 (전체 수를 다시 잴 때만).
- **커밋된 마이그레이션 수정 탐지**: 앱 기동 시 Flyway 체크섬 검증 (기본값 유지 — 끄지 않는다) + CI 에서 기존 `V*.sql` 변경 감지 (P-13, devops).
- Phase 8: 빈 DB 신규 설치 전 과정을 다시 검증하고, 컨테이너 이미지로 기동해도 같은지 확인한다 (NFR-184).

## 9. 아키텍처 테스트 (ArchUnit, D-029, NFR-221)

규칙의 정본은 **ADR-002 §3.3 의 AR-01 ~ AR-15** 다 — 이 문서는 번호를 그대로 참조하고 규칙 문장을 복제하지 않는다 (드리프트 방지. 이전 판의 자체 번호 체계는 폐기). 테스트 파일은 **`com.taskflow.architecture.ArchitectureRulesTest`** 하나 (D-047), `@AnalyzeClasses(packages = "com.taskflow", importOptions = DoNotIncludeTests)`. **구현됨 (P1-T06)**: AR-01 ~ AR-15 의 `@ArchTest` 19개 (AR-09 는 번호만 비어 있다 — 아래 표) 가 이식됐다 (P1-T01 시점에는 6개).

| 규칙 (ADR-002) | 지키는 것 | 근거 |
|---|---|---|
| AR-01 | 모든 클래스가 `com.taskflow.<모듈>.<계층>..` 안 (`@SpringBootApplication` 만 예외) | D-029 |
| AR-02 | domain 순수 — Spring·Jakarta·JDBC·Jackson·로깅·드라이버 의존 금지 | D-029 |
| AR-03 · AR-04 | 계층 방향, application 은 웹·HTTP·JDBC 를 모른다 | D-029 |
| AR-05 · AR-05b | presentation 은 포트를 쓰지 않고 (권한 검사 우회 차단), domain 은 enum·record 만 본다 | ADR-002 |
| AR-06 · AR-07 · AR-08 | 모듈 사이는 공개 API 로만, 모듈 의존 허용 목록 (ADR-001 §3.3 과 글자 그대로 같음 — `shared` 는 어떤 모듈에도 의존하지 않음, AR-09 는 여기에 흡수돼 비어 있다), 모듈 순환 금지 | D-029, D-038 D-029a |
| AR-10 | `@Transactional` 은 application 에만 (클래스·메서드) | D-029 |
| AR-11 | 이벤트 리스너는 발행자 트랜잭션에 동기로 합류 (`MANDATORY`, `@Async` 금지), 커밋 뒤 리스너는 infrastructure 에만 | ADR-002, D-026 |
| AR-12 · AR-13 | JDBC 는 infrastructure 에만, `@RestController`·`@RestControllerAdvice` 는 presentation 에만 | D-005, D-029 |
| AR-14 | 시간·ID 는 주입된 `Clock`·ID 생성기로만 (`now()`·`currentTimeMillis`·`systemDefault`·`randomUUID` 직접 호출 금지) — 이전 제안 P-02 가 이 규칙이 됐다 | D-006, D-007 |
| AR-15 | 상향 조회 SPI 구현이 SPI 소유 모듈을 되부르지 않고, `application.spi` 에는 인터페이스·record 만 | ADR-002 |

- **보안 설정 위치**: 보안 필터 체인·진입점은 `com.taskflow.identity.infrastructure.security` (D-047 — 실제 코드가 정본, 프레임워크 설정은 infrastructure). AR-01·AR-13 은 이 위치를 통과해야 하고, `identity.infrastructure.security.SecurityChainTest` (있음) 가 체인 동작을 검증한다. ADR-002 §3.1 표는 ADR 작업 (P0-T08-ADR) 에서 이에 맞춰 고친다.
- **실행 확인**: `archunit-junit5` 1.5.1 은 JUnit 6 환경에서 실제로 실행된다 (D-045 P-17). 게이트마다 실행된 ArchUnit 규칙 수 = `ArchitectureRulesTest` 의 `@ArchTest` 수 (현재 19개 — AR-05b·AR-10a/b·AR-11a/b/c·AR-15a/b 포함, ADR-002 §3.4 와 같음) 인지 Gradle 테스트 보고서로 확인한다 — "실행 0 개인데 성공" 을 막는다.
- **규칙별 깨뜨려 보기** (P1-T06 완료 조건): 규칙마다 위반 한 건을 일부러 넣어 그 규칙이 실패하는지 확인하고 원복한다 (§14.2 기록 형식). 상시 장치로는 위반 예제 클래스에 규칙을 적용해 **실패**를 단언하는 자기 검증 테스트를 둘 수 있다 (ADR-002 §3.4 의 픽스처 하네스와 같은 방식 — 예제는 운영 분석에서 빠지는 테스트 소스에 둔다).
- `FreezingArchRule` (위반 동결) 금지 — 위반 0 에서 시작한다.

## 10. i18n 테스트

| # | 검사 | 계층 | 내용 |
|---|---|---|---|
| I-1 | 키 집합 일치 (FR-321, NFR-061) | 프런트 단위 | ko/en 의 (중첩 포함) 키 집합 동일. **복수형 접미사** (`_zero` `_one` `_two` `_few` `_many` `_other`) 는 기본 키로 정규화해 비교하고, 언어별 필요한 범주는 `Intl.PluralRules(locale).resolvedOptions().pluralCategories` 로 확인한다 (ko 는 `other` 만, en 은 `one`·`other`). 있음 — `tests/i18n/keys.test.ts` 에 정규화·범주 검사 적용됨 (G-03) |
| I-2 | 빈 값 없음 | 프런트 단위 | 있음 (`tests/i18n/keys.test.ts`) |
| I-3 | 보간 변수 일치 | 프런트 단위 | 있음 (`tests/i18n/keys.test.ts`) |
| I-4 | 오류 코드 메시지 (NFR-063) | 프런트 단위 + tsc | 계약 `ErrorCode` 54종·`FieldErrorCode` 8종 모두에 ko·en 메시지 (D-028 소진 검사와 짝 — Phase 2 부터, §7) |
| I-5 | 코드 → 표시 이름 (FR-325) | 프런트 단위 | 상태 카테고리 (`NOT_STARTED` 등)·우선순위 (`NONE` ~ `URGENT`)·역할·알림 유형 (`TASK_ASSIGNED` 등)·타임라인 경고 (`DEPENDENCY_SCHEDULE_CONFLICT`) 코드가 두 언어 모두 |
| I-6 | locale 포맷 (FR-324) | 프런트 단위 | 날짜·시각·숫자 표시를 `ko-KR`/`en-US` 각각 고정 시간대에서 기대 문자열로 단언 (스냅샷 대신) |
| I-7 | 서버 측 이름 | 백엔드 통합 | 기본 상태 4종 `nameKo`·`nameEn` 존재, 기본 프로젝트 이름이 가입 로케일 기준 (D-043), 계정 `locale` 저장·조회 (`updateCurrentUser`·`getCurrentUser`) |
| I-8 | 영어 화면 (NFR-062, NFR-064) | E2E | Playwright `en` 프로젝트 + E2E-13 — 화면 크롬 (내비게이션·제목·버튼·라벨·빈 상태·오류) 에 한글·번역 키 원문 없음 |
| I-9 | 비로그인 언어 (FR-322) | 프런트 단위 (`tests/i18n/language.test.tsx` 확장) + E2E-00 | 비로그인 화면은 브라우저에 기억한 마지막 선택, 없으면 ko. 가입 시 현재 화면 언어가 계정 로케일이 된다 |
| I-10 | 매핑에 없는 응답 (FR-326) | 프런트 단위 (`tests/api/`) | 알 수 없는 오류 코드·형식 → 일반 오류 메시지 + `traceId` 표시 |
| I-11 | 메일 로케일 (FR-327) | 백엔드 통합 | 가짜 `EmailSender` 가 받은 재설정 메일 제목·본문이 수신자 계정 로케일 (ko/en 각각) |

- E2E 의 한글 검사는 사용자 입력을 빼야 한다: en 실행의 시드 데이터는 ASCII 로 만들고, 검사 범위는 랜드마크 (`banner`, `navigation`, `main` 의 제목·버튼·라벨) 로 한정한다. 기본 프로젝트 이름은 가입 로케일로 저장되므로 (D-043) ko 로 가입한 사용자의 그 이름은 예외로 둔다.

## 11. 접근성 점검 (목표 WCAG 2.1 AA — NFR-081, A-32)

- **정적**: `eslint-plugin-jsx-a11y` 6.10.2 — `npm run lint` 에서 경고 0 (`--max-warnings 0`, `package.json` 확인함, NFR-088).
- **두 색 스킴 (D-121)**: 기본은 다크, 라이트·시스템은 선택. 단위 — `tests/app/theme.test.tsx` 가 텍스트 쌍·앱 토큰 (`--tf-*`)·비텍스트 표시·포커스 링을 라이트·다크 두 스킴의 병합된 실효 값으로 다시 계산한다 (텍스트 4.5 초과, 비텍스트 3 이상). E2E — Playwright `ko` 프로젝트는 다크 (저장 없음 — 기본), `en` 프로젝트는 라이트 (`storageState` 에 `taskflow.color-scheme=light`) 로 돌아, 모든 화면 상태의 axe (serious/critical 0) 가 두 스킴에서 한 번씩 실행된다 (테스트 수를 두 배로 늘리지 않음). ko+라이트·en+다크 조합은 E2E-14 의 전환 단계만 본다.
- **컴포넌트 (RTL)**: 역할·이름 기반 쿼리로 쓰므로 접근성 이름이 없으면 테스트를 쓸 수 없다.
  - 상태·우선순위·지연/임박·경고·필수 표시는 텍스트·아이콘이 함께 있는지 단언 (색만으로 구분 금지 — D-004, NFR-084).
  - 입력 라벨·오류 연결: `getByLabelText`, `toHaveAccessibleDescription` (NFR-086).
  - 포커스: 모달 닫힘 후 연 요소로 복귀, 폼 제출 오류 시 첫 오류 필드로 — `document.activeElement` 확인 (NFR-083). `src/components/SkipLink.tsx` 가 있다 (확인함) — 건너뛰기 링크의 첫 Tab 포커스·이동 대상도 확인한다.
  - 비동기 결과 (저장 성공·실패, 보드 이동 결과) 를 알리는 `aria-live` 영역과 문구 (NFR-087).
  - 명도 대비: 디자인 토큰의 전경·배경 쌍을 WCAG 대비 공식으로 계산하는 단위 테스트 — 본문 4.5:1, 큰 텍스트·UI·포커스 표시 3:1 (NFR-085).
- **키보드 흐름 (E2E, 마우스를 쓰지 않는 변형 — NFR-082)**:

| # | 흐름 | 단언 |
|---|---|---|
| K-1 | 로그인·가입 폼 | Tab 순서, Enter 제출, 오류 시 포커스가 첫 오류 필드로 |
| K-2 | Task 생성 모달 | 포커스 가둠, Esc 로 닫힘, 닫힌 뒤 포커스가 연 버튼으로 복귀 |
| K-3 | 칸반 상태 변경 | 카드 포커스 → "상태 변경" 메뉴 → 상태 선택 (FR-064) |
| K-4 | 간트 일정 변경 | 막대 포커스 → Enter → 날짜 대화상자 → 저장 (FR-104) |
| K-5 | 댓글 작성·답글·첨부 | 키보드만으로 작성·제출·파일 선택 |
| K-6 | 메뉴·콤보박스 (담당자 선택)·알림 읽음·언어 전환 | 화살표·Enter·Esc |
| K-7 | 포커스 표시 | 주요 컨트롤에서 포커스 링이 보인다 (`:focus-visible` 스타일 존재 수준) |
| K-8 | 화면 전환·건너뛰기 링크 | 라우트가 바뀌면 포커스가 페이지 제목 (h1) 으로 이동 (NFR-083), 첫 Tab 은 건너뛰기 링크 |
| K-9 | 리스트 WBS 트리 (트리그리드 — WBS-13, D-132, AC-391) | 그리드는 한 탭 정지, ↑ ↓ Home End 로 행, → ← 로 펼침·접기·첫 자식·부모 (잎에서 → 는 그대로), Alt+Shift+↑ ↓ → ← 로 이동 (`POST …/move` 200·WBS 코드·`aria-level`·포커스 유지·라이브 영역), Enter 로 Task 열기. 간트 요약 막대의 ← → 는 E2E-08 이 덮는다 |

- **자동 점검 도구 (D-045 P-11 채택, D-002 표 추가 — D-047)**: `@axe-core/playwright` **4.14.0** — 라이선스 **MPL-2.0** (의존하는 `axe-core` 4.14.0 도 MPL-2.0), peer `playwright-core >= 1.0.0` 이라 1.64.1 과 호환된다 (2026-10-25 npm 레지스트리 확인함). MPL-2.0 은 파일 단위의 약한 copyleft 다 — 테스트 전용 devDependency (제품 번들에 들어가지 않음) 로 쓰고 axe 파일을 수정·배포하지 않으면 우리 코드에 의무가 생기지 않는다. 설치는 frontend 가 **Phase 5** (보드·리스트 등 주요 화면이 생기는 시점) 에 하고 E2E 에 연결한다. 4.14.0 은 2026-10-15 공개로 아주 최근이라 설치할 때 버전·라이선스를 다시 확인하고, 문제가 있으면 4.13.0 (2026-08-11) 으로 바꾸되 D-002 갱신을 Queen 에 요청한다.
  - 기준: 대상 화면 (로그인·대시보드·프로젝트 상세·Task 리스트·칸반·Task 상세·필드 설정·알림·계정 설정) 에서 WCAG 2.1 A/AA 태그 위반 중 `critical`·`serious` 0건 — Phase 5 부터 그때 있는 화면에, Phase 8 게이트에서 전 화면에 적용. 예외는 규칙 ID·화면·사유를 기록한다.
  - **Phase 5 적용 (P5-T05, 2026-11-01 — `checkScreen`, 실행마다)**: 업무 리스트(필터 적용·보드 이동 뒤)·칸반 보드(처음·상태 메뉴 열림·거부 안내)·간트(처음·일정 대화상자·시작 > 마감 오류·경고 — 서울·LA)·마일스톤(목록·새 마일스톤 대화상자·연결 업무 패널·이동 확인 단계)·간트의 마일스톤·Task 상세의 의존 관계(추가 뒤·순환 거부) — 실행마다 25검사(E2E-02 의 필터 리스트 ko·en 2 + E2E-07 ko·en 8 + E2E-08 두 시간대 8 + E2E-09 7) **serious/critical 0**. 기록(게이트 밖, moderate): Mantine 대화상자 전부의 `landmark-no-duplicate-banner`·`landmark-unique`(E2E-03~06 대화상자와 같음), 열린 메뉴·드롭다운의 `region` — Phase 8 전수 점검 대상. 키보드 흐름 K-3·K-4 는 E2E-07·08 이 실행한다(§3.4 Phase 5 메모).
- **Phase 6 적용 (P6-T05, 2026-11-02 — `checkScreen`, 실행마다)**: Task 상세의 댓글·첨부 (구성원 — 답글 있음 / 관리자 — Task·댓글 첨부 / 열람자), 첨부 미리보기 대화상자, 거부된 업로드 안내 2건, 댓글 삭제 확인 대화상자, 삭제 뒤 자리표시, 활동 이력 탭 (E2E-10 8검사) + 알림 화면 (없음·미읽음 1·모두 읽음 뒤 — 알림 흐름 3검사) = 11검사. **결과: DEF-1** — 헤더 알림 링크의 `label-content-name-mismatch` (serious) 가 **미읽음 배지가 보이는 모든 화면**에서 나온다 (E2E-10 의 A 화면 6곳·알림 "미읽음 1"·기존 E2E-04 "project overview (member)"; §13.7 결함 기록). DEF-1 을 빼면 Phase 6 새 화면의 serious/critical 0. 단언은 그대로 둔다 (soft — 흐름은 끝까지 간다). 기록 (게이트 밖, moderate): 미리보기·댓글 삭제 대화상자의 `landmark-no-duplicate-banner`·`landmark-unique` (기존 Mantine 대화상자와 같음). 키보드: K-5 (B 의 답글 — "답글" 포커스 + Enter → 입력 → Tab → Enter, C 의 댓글 첨부 — 버튼 포커스 + Enter 로 파일 선택 창), 미리보기 대화상자 Esc 로 닫기 (K-6 일부).
- **Phase 7 적용 (P7-T04, 2026-11-07 — `checkScreen`, 실행마다)**: SCR-04 대시보드 (빈 상태 · 지연·임박 데이터 · "내 담당만") · SCR-05 내 업무 (기본 · 완료·취소 포함) · SCR-08 개요 탭의 프로젝트 대시보드 (E2E-11 6검사, ko) + E2E-02 의 내 업무 (기본 · 완료·취소 포함)·대시보드 (ko·en 3검사씩) = **12검사 — serious/critical 0, 그 밖의 위반도 0** (전체 실행·preview 모두). 실행 전체로는 112검사 serious/critical 0 이고, 기록할 moderate 는 이전과 같은 것뿐 — Mantine 대화상자의 `landmark-no-duplicate-banner`·`landmark-unique` 31검사, 열린 메뉴·드롭다운의 `region` 4검사 (Phase 8 전수 점검 대상, 새 화면에는 없음). 색만이 아닌 표시 (FR-262·NFR-084) 는 E2E 가 직접 단언한다 — 지연·임박 타일과 마감일 칸마다 라벨 + 아이콘 1개, 라벨이 없으면 아이콘 0 (§5.4 E2E-11·E2E-02 구현 메모). 키보드 (K-6 일부): "내 담당만" 은 켤 때 클릭, 끌 때 포커스 + Space (주소·체크 상태·행이 함께 바뀐다); "완료·취소 포함" 은 클릭만 확인했다.
- **Phase 8 점검**: 17개 화면 ko/en 점검표 (NFR-064), 360px 폭에서 긴 영어 문구가 겹치거나 넘치지 않음 (NFR-065), 뷰포트 스모크·터치 대상 (§3.4, NFR-101 ~ NFR-104), 200% 확대에서 핵심 흐름, 스크린 리더 스모크 (VoiceOver, 선택). 결과를 기록한다.

**Phase 8 점검 결과 (P8-T12, 2026-11-13 — worktree `jf/T-20261110-192245-a08e`, 실행 기록 §13.9)**

- 테스트 (모두 `ko`·`en` 두 프로젝트, 실행마다): **S** = `e2e/p8-screens.spec.ts` (화면 상태 — 데이터는 API, 서버 오류는 화면의 주 조회를 `page.route` 로 계약 500 problem 응답 (`x-e2e-stub` 헤더 + 테스트의 선언이 있을 때만 자동 감시가 받아 준다 — API 자신의 5xx 는 그대로 실패), 로딩은 그 조회를 잡아 둔 채 — 잡혀 있는 동안 main 안에 로딩 상태 (`role="status"`) 가 있고 조회가 끝나야 나오는 내용은 없다, 없는 ID 는 임의 UUID) · **V** = `e2e/p8-viewports.spec.ts` (1024×768·360×740 — `hasTouch`, 200% 확대) · **K** = `e2e/p8-keyboard.spec.ts` (K-1 ~ K-8, 마우스 없음) · **W** = `e2e/p8-wave7.spec.ts` (AC-326·AC-144·AC-243·AC-244).
- 상태마다 `checkState`: axe serious/critical 0 + 원문 키 0 + **en 에서 크롬 전체의 한글 0** (배너·내비·main 제목/버튼/라벨 + 대화상자·알림·상태·본문 전체·`aria-label`/`title`/`placeholder`/`alt`·문서 제목 — 허용은 언어 이름 `한국어` 와 그 테스트의 사용자 데이터뿐). V 는 여기에 `checkLayout`: 페이지 전체와 main 의 `scrollWidth ≤ clientWidth` (안쪽 가로 스크롤은 보드 열 `#board-columns`·간트 `.tf-gantt-scroller`·넓은 표 `Table.ScrollContainer` 에만 허용 — `support/screens.ts` `INNER_SCROLLERS`, 그 밖의 스크롤 영역 안 컨트롤은 창 밖이면 실패) + 버튼·탭·링크·메뉴 항목이 창 밖·잘림 (말줄임 없이)·말줄임인데 전체 텍스트가 이름·툴팁에 없음·같은 층 (포털·fixed/sticky·페이지) 끼리 겹침 0 (NFR-065).
- **"주요" 터치 대상 (NFR-104)** = 머리글 컨트롤 (메뉴·언어·알림·사용자 메뉴) + NFR-103 핵심 기능 하나마다 그것을 하는 컨트롤 (로그인·가입·링크 보내기, 새 Task, 만들기, 카드 상태 메뉴, 저장, 댓글, 업로드, 읽음, 설정의 언어). 텍스트 입력칸은 세지 않았다.
- **200% 확대** = 1280×720 창의 200% 와 같은 CSS 픽셀 배치: viewport 640×360 + `deviceScaleFactor` 2 (실측 `innerWidth` 640·`devicePixelRatio` 2·`(min-width: 48em)` false). `deviceScaleFactor` 만으로는 확대가 아니고 CSS `zoom` 은 1280px 미디어 쿼리를 그대로 둔다. 브라우저의 확대 조작 자체 (headless 에 없음) 는 **미검증**. **VoiceOver 스모크 — 미검증** (수동, 이 카드에서 하지 않음).
- 판정: 칸의 "통과" = ko·en 모두 통과. 결함 칸은 그 DEF 만 빼고 같은 검사가 통과. 행동 결함은 올바른 단언 + `test.fail()` + `DEF` 주석 (고쳐지면 빨강 — 그때 표시를 뗀다; `test.fail()` 은 DEF 단언 바로 앞에서 부른다 — 그 앞의 준비·이동·"대상을 모두 찾음"·자동 감시 `expect(watch.report()).toEqual([])` 는 실패하면 예상 밖 실패다), axe 결함은 `checkScreen` 의 `knownDefects` 원장 (그 규칙·그 요소·그 화면 상태만, 사라지면 빨강 — `support/screens.ts` `DEFECTS`).
- **P8-FIX-F1 (2026-11-14, worktree `jf/T-20261113-223523-f8a5`)**: DEF-20261110-01·DEF-20261113-03·DEF-20261113-05 해결 — 원장 `DEFECTS` 는 비었고 (빈 채로 남김), `p8-keyboard` 에 `test.fail()` 이 없다. 아래 칸은 그 뒤의 판정이다. 남은 표시였던 DEF-20261113-01·02·04 의 `test.fail()` 은 P8-FIX-F2 가 지웠다(10차, D-106 — 아래 칸과 §13.9).

| 화면 | 데이터 | 로딩 | 빈 상태 | 서버 오류 (500) | 권한 없음 | 없는 ID | 1024×768 | 360×740 | 200% | 키보드 |
|---|---|---|---|---|---|---|---|---|---|---|
| SCR-01 로그인 | 통과 S | 통과 S (제출 중 버튼 비활성) | 해당 없음 (입력 폼) | 해당 없음 (조회 없음) — 제출 거부 401·429 통과 S | 통과 S (로그인한 사용자 → `/`, 보호 화면 → 로그인 `returnTo`) | 해당 없음 — 없는 주소의 404 화면 통과 S | 통과 V | 통과 V (터치 대상 ≥ 44×44 — DEF-20261113-01 해결, P8-FIX-F2 · 비밀번호 칸 높이 ≥ 44, 보기/숨기기 버튼 44×44 는 칸 안, 글자는 버튼 앞에서 끝남 — V `NFR-104 the password field …`, `d4ed7d2` · P8-FIX-F4: 칸 46 px (44 + 위·아래 테두리 2 × 1 px) 에 누름 이동 없음 — 버튼이 쉴 때·누른 동안 모두 위·아래 테두리 안 (`0e211a0`, F6), 가입·재설정 확인·비밀번호 변경의 비밀번호 칸 7 개도 같은 측정 + 가입 화면에서 테두리 안 단언 — V `NFR-104 the password fields of sign-up, …` (F7·F6 고정)) | 통과 V | K-1·K-7·K-8 통과 K |
| SCR-02 가입 | 통과 S | 미검증 (제출 중 상태는 SCR-01 에서만) | 통과 S (빈 제출 필드 오류) | 해당 없음 (조회 없음) — 409 통과 S | 통과 S (로그인 사용자 → `/`) | 해당 없음 | 통과 V | 통과 V | 해당 없음 (200% 핵심 흐름 밖) | K-1 통과 K |
| SCR-03 재설정 | 통과 S (요청·확정) | 미검증 | 통과 S (토큰 없는 링크) | 해당 없음 (조회 없음) — 거부된 토큰 400 통과 S | 해당 없음 (비로그인 화면) | 해당 없음 (토큰 거부 = 400 칸) | 요청·보냄 통과 V, 확정 화면 미검증 | 요청·보냄 통과 V, 확정 화면 미검증 | 해당 없음 | 미검증 (K 표 밖) |
| SCR-04 대시보드 | 통과 S·V | 통과 S | 통과 S | 통과 S (재시도로 회복까지) | 통과 W (비구성원 P2·P3 의 이름·업무 0 — AC-244) | 해당 없음 | 통과 V | 통과 V | 통과 V | K-6 사용자 메뉴·언어, K-8 건너뛰기·라우트 h1 통과 K (DEF-20261113-05 해결 — P8-FIX-F1) |
| SCR-05 내 업무 | 통과 S·V | 통과 S | 통과 S | 통과 S | 통과 W (AC-244) | 해당 없음 | 통과 V | 통과 V | 미검증 (200% 흐름에 없음) | K-8 라우트 h1 통과 K (대시보드 → 주 메뉴 "내 업무" → 그 h1 에 포커스·`:focus-visible`, 뒤로 → 대시보드 h1 — DEF-20261113-05 해결) |
| SCR-06 워크스페이스 | 통과 S (개인·팀 소유자) | 통과 S | 통과 S (팀 없음) | 통과 S | 통과 S (팀 구성원 — 관리 없음·안내) | 통과 S | 통과 V | 통과 V | 미검증 | 해당 없음 (K 표 밖) |
| SCR-07 프로젝트 목록 | 통과 S | 통과 S | 통과 S | 통과 S | 미검증 (구성원 시점 목록) | 통과 S (없는 워크스페이스) | 통과 V | 통과 V | 미검증 | 해당 없음 |
| SCR-08 프로젝트 상세 | 통과 S (개요·구성원·워크플로·설정 탭 — en 워크플로 탭 DEF-20261110-01 해결, P8-FIX-F1) | 통과 S | 통과 S (빈 프로젝트) | 통과 S | 통과 S (열람자 — 설정 탭 없음) · 통과 W (P2·P3 → 접근 불가) | 통과 S | 탭·개요 통과 V (개요의 "담당자별" 표: 내비가 접혀 상자에 들어맞는다 → 표 제목으로 이름 붙은 영역 없음·상자가 넘치지 않음·Tab 정지 아님 — P8-FIX-F2, Queen 결정) | 탭·개요 통과 V (개요의 "담당자별" 표: 상자보다 넓다 → Tab 으로 그 영역 → `→` 로 가로 스크롤 — DEF-20261113-03 해결) | 개요 미검증 (새 Task 대화상자만) | K-2·K-6 담당자·K-7 통과 K |
| SCR-09 리스트 | 통과 S | 통과 S | 통과 S (없음 · 필터 결과 없음 + 초기화) | 통과 S | 통과 S (열람자 — 새 Task 없음) | 통과 S | 통과 V (리스트·새 Task 대화상자) | 통과 V | 통과 V (새 Task 대화상자) | K-2 통과 K |
| SCR-10 보드 | 통과 S | 통과 S | 통과 S | 통과 S | 통과 S (열람자 — 상태 메뉴 비활성 + 이유) | 통과 S | 통과 V (상태 메뉴로 변경) | 통과 V (상태 메뉴로 변경) | 통과 V (상태 메뉴) | K-3 통과 K |
| SCR-11 간트 | 통과 S | 통과 S | 통과 S | 통과 S | 통과 S (열람자 — 읽기 전용 + 이유) | 통과 S | 통과 V (날짜 대화상자 — 키보드로 열기) | 통과 V (같음) · 막대 탭 → 대화상자 통과 V (DEF-20261113-04 해결 — P8-FIX-F2) · 포인터 이벤트 없는 click (보조 기술) 도 대화상자를 연다 — FE (P8-FIX-F4 `1602c49`, 열람자는 Task 링크 그대로) | 미검증 | K-4 통과 K |
| SCR-12 마일스톤 | 통과 S | 통과 S | 통과 S | 통과 S | 통과 S (열람자·구성원 — 관리 없음) | 통과 S | 통과 V | 통과 V | 미검증 | 해당 없음 |
| SCR-13 필드 설정 | 통과 S | 통과 S | 통과 S | 통과 S | 통과 S (구성원 — 읽기 전용) | 통과 S | 통과 V | 통과 V | 미검증 | 해당 없음 |
| SCR-14 Task 상세 | 통과 S·V (편집·저장) · 보관됨 통과 S · completedAt 은 완료에만 통과 W (AC-144) | 통과 S | 통과 S (토론 없음) | 통과 S | 통과 S (열람자 — 읽기 전용) | 통과 S | 통과 V | 통과 V | 통과 V | K-5 통과 K |
| SCR-15 댓글·첨부 | 통과 S·V (댓글·첨부 업/다운로드) · 계정 시간대 시각 통과 W (AC-326) | 미검증 (댓글 조회 대기 상태) | 통과 S | 통과 S (댓글 조회) | 통과 S (열람자 — 업로드 없음) | 해당 없음 (Task 404 = SCR-14) | 통과 V | 통과 V | 통과 V (댓글) | K-5 통과 K |
| SCR-16 알림 | 통과 S·V (읽음 처리) | 통과 S | 통과 S | 통과 S | 해당 없음 (본인 알림만) | 해당 없음 | 통과 V | 통과 V | 미검증 | K-6 읽음 통과 K |
| SCR-17 설정 | 통과 S·V (언어 전환·복귀) · 현재 비밀번호 틀림 400 통과 S | 미검증 | 해당 없음 | 통과 S (세션 확인 500 — 빈 화면 대신 안내) | 해당 없음 | 해당 없음 | 통과 V | 통과 V | 미검증 | K-6 언어 한국어 → 영어 통과 K / 영어 → 한국어 미검증 (아래) |
| 공통 (앱 셸) | — | — | — | — | — | — | 내비 접힘 통과 V (메뉴 버튼 뒤 — DEF-20261113-02 해결, P8-FIX-F2 · 1280px 경계: 1024 에서 연 메뉴가 1280 에서는 내용 옆 260px 열·메뉴 버튼 없음, 1024 로 돌아오면 다시 접힘 — V `NFR-102 a menu opened at 1024 px …`, `9eef727` · P8-FIX-F4 `d058954`: 1280 경계를 넘을 때 포커스가 메뉴 버튼 → 현재 페이지 링크, 접히는 내비의 링크 → 메뉴 버튼, 연 내비 층은 Esc 로 접히고 포커스는 메뉴 버튼 — V `NFR-102 Escape folds the opened navigation …` (주기 2 `9035ea8`: 대화상자·메뉴·목록 상자와 열린 팝업 트리거 안의 Esc 는 그 팝업만, 펼친 공개 단추에서는 층을 접음 — FE) · 1280 프레임별 탐침: 모든 표본이 260px 열 (§13.9)) | 터치 대상 ≥ 44×44 통과 V (DEF-20261113-01 해결 — P8-FIX-F2) · 보조 대상 (메뉴 항목·대화상자 닫기 버튼·페이지 단추·다중 선택 상자) 44 px 통과 V (P8-FIX-F4 `d732a0f` — V `NFR-104 the secondary touch targets reach 44 px …`) | — | K-7 포커스 표시 통과 K (로그인·프로젝트 개요의 Tab 정지 전부 — 화면마다 Tab 한 바퀴: 포커스가 처음 (건너뛰기 링크) 으로 돌아올 때까지 누른다. 마지막 정지 뒤 포커스가 페이지 밖 (body) 으로 나가면 한 번 더 Tab 해서 건너뛰기 링크를 단언한다 (진짜 한 바퀴 — 화면 가운데서 잃은 포커스는 거기서 이어져 실패). 끝난 방식은 K-7 주석에 — 2026-11-14 P8-FIX-F1 실행: 두 화면 모두 "페이지 밖 → 다음 Tab 이 건너뛰기 링크", 로그인 9 정지 (12 번)·개요 25 정지 (28 번)) |

- **키보드 미검증**: 영어 → 한국어 언어 전환. macOS headless Chromium 은 네이티브 `<select>` 에서 ↓·Space·Alt+↓ 로 자체 팝업을 열고 값은 그대로 (실측), CDP 로 친 한글은 삽입 텍스트라 select 의 type-ahead 가 받지 못한다 — 한국어 → 영어는 "E" type-ahead 로 확인했다.
- **K-6 언어 테스트의 계정은 두 프로젝트 모두 한국어** (전환 방향을 같게 하려고). K-4 의 날짜 입력만 §3.4 선례대로 `fill` (Chromium 날짜 칸은 칸마다 Tab, 순서가 로케일마다 다름).

**Phase 8 결함 (P8-T12 — UI 는 고치지 않음, FIX 카드 후보. 형식 §14.1, 심각도는 제안)**

| DEF | 화면·언어 | 기준·규칙 | 대상 | 증거 | 원인 분류 · 심각도 (제안) | 상태 |
|---|---|---|---|---|---|---|
| DEF-20261110-01 | SCR-08 워크플로 탭, en | axe `label-content-name-mismatch` (serious, WCAG 2.5.3) | `button[aria-label="Make 'In Progress' default"]` — 보이는 글자 "Make default" 가 접근 이름에 없음 (`src/i18n/en/workflow.json` `statuses.makeDefaultFor`; ko 는 포함) | S `SCR-08 workflow tab (en)` · V 같은 탭 1024·360 — 원장 `DEFECTS.workflowMakeDefaultEn` | 코드 · 경미 | **해결** — P8-FIX-F1 `c55747e` (`jf/T-20261113-223523-f8a5`): en `statuses.makeDefaultFor` = "Make default: '{{name}}'" (보이는 글자로 시작 — D-103 방식), 원장 항목·사용 삭제, S·V 같은 상태가 원장 없이 통과 |
| DEF-20261113-01 | 360×740 전 화면, ko·en | NFR-104 주요 터치 대상 ≥ 44×44 | 16 중 16 미달: 로그인·가입·링크 보내기 262×36, 로그인 언어 92×30, 머리글 메뉴 28×28·언어 92×30·알림 34×34·사용자 메뉴 34×34, 새 Task 78~100×36, 만들기 74~83×36, 카드 상태 메뉴 91~137×26, 저장 62~70×36, 댓글 90~135×36, 업로드 110~135×36, 읽음 82~92×22, 설정 언어 286×36 (Mantine 기본 크기 — 터치용 확대 없음) | V `NFR-104 …` (`test.fail`, 측정표 첨부·주석) | 코드 · 보통 | **해결** — P8-FIX-F2 `ee383cc` (`jf/T-20261114-190505-a2c8`): `src/app/global.css` `@media (max-width: 47.99375em), (pointer: coarse)` (768px 미만 또는 거친 포인터 — Mantine 의 "sm 미만" 과 같은 값) 에서 최소 44×44 (테마·화면 컴포넌트는 그대로) — 포함: 버튼, ActionIcon (비밀번호 보기/숨기기 버튼 포함), 메뉴 버튼 (Burger), 한 줄 입력·선택 칸, 그리고 `d4ed7d2` (리뷰 R2) 부터 비밀번호 칸 (칸 상자 높이 ≥ 44, 보기/숨기기 버튼 44×44 는 칸 안, 입력 글자는 버튼 앞에서 끝남 — 로그인 화면에서 측정·단언, 가입·재설정 확인·비밀번호 변경은 같은 `PasswordField`·같은 규칙) / 포함하지 않음: Textarea (Mantine 이 크기를 정하고 원래 더 큼), 다중 선택·pills 상자, 닫기 버튼, 페이지 이동, 메뉴 항목 — 주요 터치 대상이 아님 (후속 후보). V `NFR-104 the password field is at least 44 px tall and holds its 44×44 show/hide button, the text ending before it` (추가 — 로그인 화면) + 머리글 (`src/app/layouts/AppLayout.tsx`) 간격을 `sm` 미만에서 줄여 320px 에서도 넘치지 않음. 1280px (고운 포인터) 크기표는 고치기 전과 같음 (ko·en, 프로그램 비교). NFR-104 표시 삭제 — V 가 표시 없이 통과 · **P8-FIX-F4** (worktree `jf/T-20261117-084342-da58`, 측정표 §13.9): `d732a0f` (F3) 터치 범위에서 보조 대상도 44 px — 메뉴 항목 (`min-height` — `Menu.RadioItem` 포함), 대화상자·Drawer 닫기 버튼 44×44 (X 아이콘은 Mantine 의 70 % 를 `--cb-icon-size` 로 고정 — 19.6 px 그대로), 페이지 단추 44×44, 다중 선택·pills 상자 `min-height` 44 (내용 가운데) / 측정만 (Queen 결정): Textarea (79·57 px 높이 — 원래 큼), 필 제거 버튼 24×22 (`CloseButton` 전체는 그대로 — 지우기 버튼과 같은 컴포넌트) — V `NFR-104 the secondary touch targets reach 44 px: a menu item, a dialog close button, the pagination controls, a multi-select box` (추가). F5 (`5a6645e`·`d732a0f`·`0e211a0`): 터치 규칙 주석에 측정 기준 Mantine 9.7.3, 기대는 정적 클래스 이름·CSS 변수·import 순서 (`main.tsx` 가 Mantine 스타일 세 장 뒤에 `global.css`), 업그레이드 뒤 `p8-viewports` 터치 테스트 재실행. `0e211a0` (F6, Queen 결정 9): 비밀번호 칸 46 px (44 + 2 × 1 px — 오른쪽 영역이 `top: 1px; bottom: 1px` 이라 44 px 버튼은 그 상자에서만 두 테두리 사이) + 보기/숨기기 버튼 누름 이동 없음 (`.mantine-PasswordInput-visibilityToggle.mantine-active:active { transform: none }`, 누른 배경은 그대로) — 44 px 칸에서 누른 버튼의 배경이 아래 테두리를 가렸다 (360 터치 실측 41 열 중 39, 46 px 만으로는 Mantine 의 1 px 누름 이동 때문에 37) → 모든 상태 3/41 (둥근 모서리만). F7: 가입 (2)·재설정 확인 (2)·비밀번호 변경 (3) 의 비밀번호 칸 7 개에 로그인 테스트의 (i)–(iii) — V `NFR-104 the password fields of sign-up, the password-reset confirmation and the password change are at least 44 px tall and hold their 44×44 show/hide buttons, the text ending before them` (추가, 로그인 테스트는 그대로; 재설정 링크는 가린 형태만 단언에, 토큰은 제출로 소비 — 주기 2 `5ab1f60` (리뷰 R3): 결과와 상관없이 소비 — 따라가기·측정·제출을 `try` 로, 화면이 소비하지 못하면 `finally` 에서 Node 쪽 재설정 확정 API (`confirmPasswordReset`), 주석 바로잡음 — 남은 실패 트레이스는 토큰이 소비될 때까지 살아 있는 링크를 담는다). F6 고정 (F4-H): 같은 테스트가 가입 화면의 비밀번호 칸에서 버튼이 칸 상자의 위·아래 끝에서 ≥ 0.5 px 안임을 쉴 때와 누른 동안 (마우스 버튼 누른 채) 단언 — 실측 1 / 1 px 둘 다. 1280×800 크기표 main `6a76e4b` 와 같음 (ko·en 43 항목, 프로그램 비교 §13.9) |
| DEF-20261113-02 | 1024×768, ko·en | NFR-102 "사이드 내비게이션은 접힘" | 셸이 Mantine `sm` (768px) 아래에서만 접는다 (`src/app/layouts/AppLayout.tsx`) — 1024px 에서 메뉴 버튼 없음, 내비 260px 열림 | V `NFR-102 …` (`test.fail`) | 코드 · 경미 (기능은 모두 된다) | **해결** — P8-FIX-F2 `e0c63c8`·`9eef727`: 셸이 1280px 미만에서 내비를 메뉴 버튼 뒤로 접는다 — `AppLayout.tsx` 의 상수 하나 `NAV_FOLD_WIDTH` (`80em` — 브라우저 기본 글꼴 크기를 따른다: 16px 에서 1280px) 를 `useMediaQuery`·`navbar.breakpoint`·메뉴 버튼 세 곳에 (테마 breakpoint 키는 그대로). `9eef727` (리뷰 R1) 부터 1280px 이상에서는 어느 상태에서나 — 1280px 미만에서 메뉴를 연 뒤에도 (예: 800×1280 태블릿을 가로로) — 내비가 내용 옆 260px 열·메뉴 버튼 없음·`inert` 아님이고, 열린 상태는 거기서 초기화된다: 다시 1280px 미만이면 접힘, 메뉴 버튼은 "열기" (`aria-expanded="false"`) (`collapsed.mobile` 은 메뉴가 닫혔거나 `isDesktop` 이면 참 + `isDesktop` 이 참이 되는 렌더에서 닫기). FE `tests/app/app-layout.test.tsx` 5 (1024·1279 접힘 → 열기 → 링크 뒤 다시 접힘, 1280·1440 열림, 메뉴를 연 채 1024 → 1280 → 1024), V `NFR-102 a menu opened at 1024 px does not survive 1280 px: the column beside the content there, folded again at 1024 px` (추가), NFR-102 표시 삭제. 1024 의 SCR-08 "담당자별" 표는 이제 상자에 들어맞아 영역·Tab 정지가 없다 — V 태블릿 단계는 그 사실을 단언 (Queen 결정, 360 의 단언은 그대로) · **P8-FIX-F4** `d058954` (F1, 리뷰 후속): 1280px 경계의 포커스 — (a) 메뉴 버튼에 있던 포커스는 그 버튼이 사라질 때 (React 19 ref 정리에서 기록) 내비의 현재 페이지 링크로 (`aria-current="page"`, 없으면 첫 링크 — 포커스가 body 일 때만), (b) 1280 미만으로 접힐 때 내비 (`inert`) 안의 포커스는 메뉴 버튼으로, (c) 1280 미만에서 연 내비 층은 Esc 로 접히고 포커스는 메뉴 버튼 (문서 캡처 단계, 층이 열린 동안만 — 대화상자·메뉴·목록 상자·열린 콤보 안의 Esc 는 그 팝업만 닫음; 포커스 가둠·열 때의 포커스 이동은 없음 — Queen 결정). FE `app-layout.test.tsx` 13 (+8 — (a) 2·(b) 2·(c) 4: 메뉴 버튼·내비 링크에서 Esc, 닫힌 층·1280 의 Esc 는 아무것도 안 함, 사용자 메뉴·워크스페이스 목록의 Esc 는 그 팝업만), V `NFR-102 Escape folds the opened navigation onto the menu button; across 1280 px the focus moves between the menu button and the navigation` (추가). 주기 2 `9035ea8` (리뷰 R2·R5): Esc 예외의 `[aria-expanded="true"]` 를 팝업 트리거로 좁힘 — `[aria-haspopup]:not([aria-haspopup="false"]):not([aria-haspopup=""])[aria-expanded="true"]` (Mantine 9.7.3 의 Combobox·Select 입력 `listbox`, Menu 대상 `menu`, Popover 대상 `dialog` 는 그대로 걸림; 역할 선택자 넷·메뉴 버튼 예외 그대로) — 팝업 없는 펼친 공개 단추 (필드 옵션·마일스톤 업무 토글 같은) 에서는 Esc 가 층을 접는다. FE `app-layout.test.tsx` 15 (+2 — 셸 안 시험 페이지: 펼친 공개 단추에서 Esc → 접힘·메뉴 버튼 포커스, Mantine `Modal` 안 Esc → 대화상자만 닫힘·층 그대로; 가드 2 — §13.9). `5a6645e` (F2): 1280px 프레임별 탐침 (버린 spec, 커밋 안 함) — 1024·1279 에서 연 메뉴 → 1280 의 rAF 표본·ResizeObserver 배치가 모두 260px 열·x 0·메뉴 버튼 없음 (ko·en × 3 반복 × 2 실행), 전폭 프레임 없음 → `AppLayout.tsx` 그대로 (표 §13.9) |
| DEF-20261113-03 | SCR-08 개요, 1024×768·360×740, ko·en | axe `scrollable-region-focusable` (serious, WCAG 2.1.1) | `.m_6d731127.mantine-Stack-root:nth-child(6) > .m_a100c15.mantine-TableScrollContainer-scrollContainer.m_d57069b5 > .m_c0783ff9.mantine-ScrollArea-viewport[data-offset-scrollbars="x"]` — "담당자별" 표 (`src/features/dashboard/ProjectTaskStats.tsx` `Table.ScrollContainer minWidth={760}`) 가 가로로 스크롤되는데 안에 포커스할 것이 없어 키보드로 스크롤할 수 없다 (1280px 에서는 들어맞아 통과) | V `SCR-08 overview 1024×768`·`360×740` — 원장 `DEFECTS.assigneeTableScrollNarrow` | 코드 · 보통 | **해결** — P8-FIX-F1 `c55747e`: 표가 상자보다 넓을 때만 스크롤 상자 (ScrollArea viewport) 가 `tabIndex=0`·`role="region"`·표 제목으로 이름 (`aria-labelledby`), 포커스 링은 상자 안쪽 — 1280 은 그대로 (탭 정지 없음). 원장 항목 삭제, V 에 단언 추가 (Tab 으로 영역 → `→` 로 스크롤, 1024·360 ko·en) |
| DEF-20261113-04 | SCR-11 간트, 360×740 (터치), ko·en | NFR-103 "간트 일정 변경은 날짜 대화상자로" | 막대를 탭하면 대화상자가 열리지 않는다 — 탭 동안 대화상자가 한 번 생겼다 사라진다 (MutationObserver 계수 1). 탭 뒤 합성 click 이 새 모달의 오버레이에 닿아 닫는 것과 맞는 증상 (원인은 확인하지 않음 — `GanttRow.tsx` 는 `pointerup` 에서 연다) | V `NFR-103 a tap …` (`test.fail`, 주석 "dialogs during the tap: 1") | 코드 · 보통 (Task 상세에서 날짜를 바꿀 수 있다) | **해결** — P8-FIX-F2 `6dce4f5`: 원인 확인 (탭의 capture 단계 이벤트 기록 — `pointerup` 에서 열린 뒤 브라우저의 호환 mouse 이벤트와 click 이 새 모달의 오버레이에 닿아 닫는다) → `GanttRow.tsx` 터치 `pointerup` 은 무장만 하고 막대의 `onClick` 이 무장일 때 연다, `pointercancel`·다음 `pointerdown` 은 해제 (마우스 끌기·키보드·더블클릭·열람자 링크 그대로). FE `tests/pages/projects/ProjectTimelinePage.test.tsx` 2 (탭 → 대화상자가 열린 채 / 취소된 터치·마우스 한 번·click 이 오지 않은 터치 → 열리지 않음), 간트 탭 표시 삭제 (진단 MutationObserver 는 남김). 알려진 동작 (받아들임 — Queen 결정): 빠르게 두 번 탭하면 대화상자가 열렸다가 두 번째 탭에 다시 닫힌다 · **P8-FIX-F4** `1602c49` (F4, 리뷰 후속): 포인터 이벤트 없는 click (보조 기술이 보내는 click) 도 연다 — 편집 가능한 막대의 주 버튼 (`button === 0`) `pointerdown` 이 `pressed` 를 세우고 click 이 지운다, click 은 탭이 무장했을 때 (그대로) **또는 앞선 누름이 없을 때** 연다 (터치 `pointerup` 은 무장만·`pointercancel` 과 다음 `pointerdown` 은 해제·마우스 한 번 click 은 열지 않음 — F2 규칙 그대로; 막대는 `div role="button"` 이라 Enter 에 고유 click 이 없어 두 번 열리지 않음). FE `ProjectTimelinePage.test.tsx` 26 (+2 — 구성원: 포인터 이벤트 없는 click → 연다 (고치기 전 빨강), 열람자: 날짜 대화상자 없이 Task 링크 (D-013a)), F2 의 탭 테스트 2 그대로 통과. 알려진 한계: click 이 오지 않은 누름 (브라우저가 스크롤로 가져간 터치·길게 누름) 뒤 첫 포인터 없는 click 은 열지 않는다 (그다음 click 은 연다 — `pointercancel` 에서 지우면 F2 의 "pointercancel 뒤 떠도는 click 은 열지 않음" 이 빨강) |
| (열린 항목 — DEF-20261113-04 의 보조 기술 누름, ID 없음 — P8-FIX-F4 리뷰 c1 R1) | SCR-11 간트, 편집 가능한 막대, 실제 스크린 리더 (macOS VoiceOver VO-Space — Chrome·Safari) | NFR-082 / NFR-103 "간트 일정 변경은 날짜 대화상자로" | 스크린 리더로 막대를 누르면 대화상자가 열리는가 — 브라우저가 보조 기술의 누름을 포인터·마우스 이벤트와 함께 보내면, `GanttRow.tsx` 의 규칙 (주 버튼 `pointerdown` 이 `pressed` 를 세우고, 앞선 누름이 있으면 click 은 탭이 무장했을 때만 연다 — P8-FIX-F4 `1602c49`) 에서는 아무것도 열리지 않을 수 있다 | **코드 읽기만** (Queen, 2026-11-17 — 브라우저 소스): Chromium `EventDispatcher::DispatchSimulatedClick` (`SimulatedClickCreationScope::kFromAccessibility`) 과 WebKit `simulateClick` (`SendMouseUpDownEvents`) 은 pointerdown·mousedown·pointerup·mouseup·click 을 한 동기 순서로 보낸다 (WebKit: 마우스 포인터, click `detail` 1; Chromium 의 `pointerType`·`detail` 은 확인 안 함) → 그 규칙에서는 주 버튼 `pointerdown` 이 `pressed` 를 세우므로 그런 누름은 아마 아무것도 열지 않는다 (추정). FE 의 "포인터 이벤트 없는 click → 연다" (`1602c49`) 는 이벤트 없이 온 click 만 덮는다 — 실제 스크린 리더가 무엇을 보내는지는 관찰하지 않음 · **소스 읽기는 일부만** (13차 리뷰 R5 — P8-FIX-F6 에서 적음): WebKit 의 `AccessibilityObject::press()` 는 요약에서 옮긴 것 (원문을 다 읽지 않음 — 문구 그대로인지 확인 안 함), Chromium 은 보조 기술 누름의 진입점과 그것이 보내는 `pointerType`·`detail` 을 확인하지 않음 — 보조 기술의 누름이 위 함수로 가는지부터 두 브라우저 모두 원문으로 확인되지 않았다 | 코드 (추정) · 보통 (리뷰 c1 R1 의 제안 — 확인 안 됨): 스크린 리더 사용자가 막대로 일정 대화상자를 열지 못할 수 있다 (키보드의 Enter 는 연다 — K-4) | **실제 기기에서 미검증** (P8-FIX-F5, 2026-11-17) — 사람에게 점검표를 줌 (VoiceOver VO-Space, Chrome·Safari, 이벤트 순서를 남기는 콘솔 기록 — type·pointerType·button·buttons·detail·timeStamp, 글자·비밀 없음). 결과 (연다 / 아무것도 열지 않음, 스크린 리더·브라우저, 기록된 순서) 는 이 칸에 적는다 — 아무것도 열지 않으면 Queen 이 고칠 범위를 더한다. P8-FIX-F5 에서 `GanttRow.tsx` 는 바꾸지 않음 · **P8-FIX-F6** (14차, 2026-11-18): 사람의 결과가 아직 오지 않음 — 그대로 **실제 기기에서 미검증**, `GanttRow.tsx` 는 바꾸지 않음. 결과를 이 칸에 적을 때 위의 "소스 읽기는 일부만" 도 그대로 둔다 (리뷰 R5) |
| DEF-20261113-05 | 화면 전환 (SCR-04 → SCR-05 실측), ko·en | NFR-083 / K-8 "라우트가 바뀌면 포커스가 h1 로" | 링크를 따라가도 포커스가 그 링크에 남는다 — 라우트 변경 시 포커스를 옮기는 코드가 없고 h1 에 `tabIndex` 가 없다 | K `K-8 a route change …` (`test.fail`) | 코드 · 보통 | **해결** — P8-FIX-F1 `0c3c103`: 루트 라우트 (`src/app/layouts/RootLayout.tsx` → `src/app/router/route-focus.ts` `useRouteFocus`) 가 경로가 바뀌면 새 화면의 h1 을 `tabindex="-1"` 로 포커스 (첫 진입·그 리다이렉트·쿼리만·같은 h1 의 다른 보기·화면이 내용에 둔 포커스·대화상자는 그대로, 늦게 오는 제목은 최대 10 s 기다림). FE `tests/app/route-focus.test.tsx` 10, K-8 표시 삭제 + `:focus-visible`·뒤로 가기 단언 · **P8-FIX-F3** (P8-FIX-F1 리뷰 c1-R1 ~ R5, worktree `jf/T-20261116-222204-e63a`): 경로가 바뀔 때의 포커스 요소를 기억하고 (경로 키 layout effect 의 정리 — 새 화면의 `autoFocus`·effect 보다 먼저), 그 뒤 body·`main` 이 아닌 다른 요소로 옮겨졌을 때 (내용·머리글·내비 어디든 — 머리글·내비 쪽은 아래 주기 2 가 사용자 입력이 있을 때로 좁혔다) 또는 대화상자 안일 때만 그대로 — 살아남은 따라간 링크 (같은 화면·새 params) 는 제목이 가져간다. 오류 화면은 RootLayout 안 (라우트 오류 경계 = 경로 없는 자식, 루트의 errorElement 는 RootLayout 자체 오류용) — 실패한 이동 뒤 그 h1 이 포커스, 다음 이동은 첫 진입이 아니다. 제목은 `main h1` 만 (`main` 이 없을 때만 문서의 첫 h1). FE `route-focus.test.tsx` 21 (규칙마다 하나 — 같은 제목 (보기 링크는 main 밖)·StrictMode 첫 진입·살아남은 링크·기다리는 동안 머리글로 옮긴 포커스·대화상자 2·기다림 상한 3·main 밖 h1·main 없는 화면·오류 화면 → 홈), 가드 5 (§13.9) · **P8-FIX-F3 주기 2** (리뷰 c1-R1): main 밖 (머리글·내비) 으로 옮겨진 포커스는 경로가 바뀐 뒤 사용자가 키나 포인터를 눌렀을 때만 그대로 (`keydown`·`pointerdown`, `document` 캡처 단계 — 제목을 기다리는 동안만 듣는다); 스크립트의 이동 — Mantine `Menu` 가 닫힌 지 10 ms 뒤 메뉴 단추로 돌려주는 포커스 (`returnFocus`) — 는 세지 않아 머리글 사용자 메뉴 → 계정 설정처럼 메뉴 항목으로 간 화면도 (늦게 오는 제목까지) 제목이 포커스를 가져간다. main 안 (main 자체 아님) 으로의 이동은 그대로 (새 화면·사용자), 나머지 규칙 불변. 알려진 한계 (리뷰 c2 — P8-FIX-F4 ⑧): 포커스를 옮기지 않은 키·포인터 (예: 말을 멈추려 누른 Ctrl) 도 사용자 입력으로 센다 (→ P8-FIX-F4 에서 해결, 이 칸 끝) · 키·포인터 이벤트 없이 DOM 포커스를 옮기는 보조 기술의 머리글·내비 이동은 세지 않는다 (main `3b41d6c` 의 규칙보다 좁지 않다). FE `route-focus.test.tsx` 28 (+7 — 머리글의 실제 Mantine 메뉴: 바로 오는 제목 1·Mantine 이 돌려준 뒤 오는 제목 2 (포인터·키보드)·스크립트가 머리글로 옮긴 포커스 1·리스너 수명 1 (StrictMode·언마운트)·앱 사용자 메뉴 → 계정 설정 1; 기다리는 동안 머리글로 옮긴 포커스는 `focus()` 대신 실제 Tab·클릭 2), K-6 사용자 메뉴 단계에 설정 h1 `toBeFocused`, 가드 3 (§13.9) · **P8-FIX-F4** `a69c530` (F8, 리뷰 c2): 키·포인터 입력은 그 뒤 포커스가 입력 때 자리에서 옮겨졌을 때만 사용자의 이동 — 제목을 기다리는 동안 누를 때마다 (`document` 캡처, 누름 자체의 포커스 변화 전) `document.activeElement` 를 기억하고, 다음 누름이나 제목이 올 때 포커스가 거기 없으면 사용자 이동 (한 번 세면 유지 — Tab 뒤 Shift 도 셈). 그래서 Mantine 이 메뉴 단추로 돌려준 뒤의 Shift·Ctrl 은 세지 않아 늦은 제목이 포커스를 가져가고 (a), 바로 있는 제목도 새 화면이 layout effect 에서 스크립트로 머리글 컨트롤에 둔 포커스를 가져간다 (b); 리스너 두 개의 수명 그대로. 리뷰어의 첫 안 (`focusin` + `setTimeout(0)`) 은 (a)·(b) 를 통과하지만 다시 연 메뉴 테스트에서 빨강 (Mantine 이 메뉴 항목을 타이머로 포커스 → 제목이 사용자가 다시 연 메뉴에서 포커스를 빼앗음) — 그래서 리뷰어의 대안 ("입력 때 activeElement 기억") 을 택함. 알려진 한계: 포커스를 옮기지 않은 누름 뒤 제목 전에 스크립트가 포커스를 옮기면 사용자 이동으로 센다 (Mantine 의 반환은 메뉴가 닫힌 10 ms 뒤 — 실제로는 누름보다 먼저). FE `route-focus.test.tsx` 33 (+5 — (a) Shift·Ctrl 2·Enter 로 다시 연 메뉴 1·(b) 1·(c) 다음 경로와 기다림 상한에서 리스너 제거 1), 가드 2 + 대안 확인 1 (§13.9) |
| DEF-20261114-01 | SCR-10 보드, 1280×800 (부하 — load ≈ 43), ko | FR-064 / NFR-082 / K-3 "상태 변경 → Enter → ↓ → Enter" | 메뉴를 Enter 로 연 직후 누른 ↓ 가 되돌려진다 — 포커스 링이 확인된 항목 "할 일" 에 남고 카드가 움직이지 않는다(실패 스크린숏). `@mantine/hooks` 9.7.3 `useFocusTrap` 이 `[data-autofocus]`(`StatusMenu.tsx`) 를 서로 다른 `setTimeout` 두 번으로 포커스 — 그 사이의 ↓ 를 두 번째가 덮는 것으로 보인다(유력, 증명 안 됨 — 트레이스는 다음 게이트 실행이 지움) | K `K-3 the board …` — P8-T22 게이트 1회차(2026-11-14 08:52)에서 1회 실패, 그 앞 전체 실행 3회·뒤의 게이트 2회·Queen main 재실행 모두 통과(시간을 잰 4회 2.7~4.3 s) | 코드(라이브러리 타이밍) · 보통 — 게이트를 흔든다 | **해결** — P8-FIX-F2 `a321bfa`: 컴포넌트 테스트에서 재현 — 키보드 첫 활성화부터 타이머 큐를 붙잡아 하나씩(오래된 것부터, 브라우저 순서) 돌리고, 첫 타이머가 확인된 항목에 포커스한 직후 ↓ → 남은 타이머가 포커스를 "할 일" 로 되돌림(실패 스크린숏 그대로 — Vitest 가짜 시계는 같은 시각 타이머를 한꺼번에 돌려 그 틈을 만들지 못한다). `StatusMenu.tsx` 의 `data-autofocus` 가 포커스를 가진 항목을 따라간다(메뉴를 열고 닫을 때마다 현재 상태로) — Mantine 내부·키보드 동작 그대로. FE `tests/features/board/StatusMenu.test.tsx` 1, K-3 은 바꾸지 않음(느슨하게 하지 않음) — 반복 실행(`--repeat-each 3`)·전체 실행(§13.9 P8-FIX-F2) 모두 ko·en 통과 |
| DEF-20261116-01 | 새 업무 대화상자의 담당자 콤보, 1280×800 (부하 — load ≈ 16), en | NFR-082 / K-6 "Esc 는 목록만 닫는다" | 다시 연 담당자 목록에서 Esc 뒤 대화상자 전체가 닫힌 것으로 보인다 — 그 뒤 Tab·입력·Enter ("Create") 가 닫히는 대화상자에 들어가 `POST /tasks` 가 가지 않았다 (트레이스: 그 요청 없음, 시간 초과 때 화면에 대화상자 없음·포커스 링은 "New task"). Esc 직후의 세 단언 (목록 숨김·대화상자 보임·담당자 포커스) 은 닫힘 전환 동안에도 참이라 "목록만 닫힘"과 "닫히는 중"을 가르지 못한다 (가설 — 증명 안 됨) | K `K-6 the user menu (arrows, Esc, Enter), the assignee combobox …` — P8-FIX-B9 게이트 1회차 (2026-11-16 23:07) 에서 en 1회 실패, 앞뒤의 전체 실행 (10차 main 113, F3 125 ×2, B9·T18·F3 게이트 cycle 2, 11차 main 재검증) 모두 통과 · P8-FIX-F4 S2 실행에서 3 회 (부하 없이 load 2–7 — en 538 줄 POST 시간 초과 2·ko 527 줄 Enter 가 아무것도 고르지 않음 1) · **P8-FIX-F4 주기 1 게이트 (12차, 2026-11-17 14:20 — 끝 load 18.68) 에서 ko 1 회: K `K-2 the new-task dialog: the focus is kept inside, Esc closes it and the focus is back on "new task"`** (이 카드가 바꾸지 않은 테스트) — 마지막 Enter 의 `POST /tasks` 없음, 같은 끝 상태 (대화상자 없음·포커스 링 "새 업무"·업무 없음) | 테스트 (추정 — 다음 키를 페이지가 Mantine 9.7.3 의 0 ms 타이머를 처리하기 전에 보냄; 앱은 Esc 로 목록만 닫음) · 보통 — 게이트를 흔든다 (11차·12차 게이트 각 1 회) | **원인 추정 (en: 옛 트레이스·Mantine `scope-tab.mjs` 코드, ko: 코드 읽기) · 12차 게이트의 K-2 ko 트레이스가 그 경로와 부합 (재검사 타이머는 코드 읽기로 추정) · 대화상자 날짜 입력에서 Tab 으로 나가는 걷기 모두 settle 로 고정** — P8-FIX-F4 ⑨ (F9) `200882a` (K-6) · 주기 2 `7c01fc6` (K-2·K-4·E2E-08). 원인 (en — 옛 게이트 트레이스의 동작 시각·화면 프레임만 — 네트워크 자료는 열지 않음): Esc 는 목록만 닫았다 (Esc 뒤 프레임: 대화상자 열림·동료 선택). `tabTo` 가 "Create" 의 포커스를 본 뒤 (Enter +24.9 ms) 포커스가 키 없이 "Cancel" 로 가고 폼이 초기화 — POST 없음 → Enter 가 "Cancel" 을 눌렀다. 그 대화상자에서 타이머로 포커스를 옮기는 길은 `@mantine/hooks` 9.7.3 `use-focus-trap/scope-tab.mjs` 하나: 고유 탭 정지가 있는 요소 (`input[type=date]` — 시작·마감일) 에서의 Tab 은 브라우저에 맡기고 `setTimeout(0)` 에서 다시 보아 포커스가 날짜에도 다음 컨트롤에도 없으면 "Cancel" 로 옮긴다 — 바쁜 페이지에서 다음 Tab (Cancel → Create) 이 그 타이머보다 먼저 오면 타이머가 포커스를 "Cancel" 로 되돌린다 (게이트의 걷기는 담당자 선택이 비활성인 동안 20 Tab — 날짜 칸을 지났다). ko 증상은 코드 읽기로만 (재현 안 됨): 콤보박스가 여는 ↓ 의 옵션 색인을 0 ms 타이머 둘에서 갱신 — 그 전의 Enter 는 −1 을 보아 고르지 않고 폼을 제출. 재현 시도: 결함 자체는 이 카드의 단계 64 회 + 경쟁 탐침 20 회 (load 1–12) 에서 재발하지 않음 — 고정은 이유 있는 테스트 쪽 settle 이지 증명된 것은 아니다; S3 의 경쟁 탐침 (버린 spec — "마감일의 마지막 칸에서 Tab 두 번을 한꺼번에 → 20/20 "Cancel"", 정착한 걷기는 "Create") 은 경쟁을 보이지 않았을 가능성이 크다: 이 날짜 입력의 Tab 정지는 4 개 (세 칸 + 달력 단추 — c2-S1 가드 1 의 셈, ko·en) 인데 탐침은 한 정지 일찍 시작해, 둘째 Tab 이 그냥 날짜 입력을 나가 "Cancel" (= `candidates[0]` — 재검사는 아무것도 안 함) 에 닿은 것으로 보인다 (c2-S1 의 추론 — 다시 돌리지 않음; 증거에서 뺌). F8 (`a69c530`) 과 무관: 번갈아 A/B 4 × 10 — branch 0/20 · main 0/20 + 코드 읽기 (그 단계는 `page.goto` 의 첫 진입이고 대화상자는 컴포넌트 상태로 열림 — 라우트 포커스 리스너 없음). 고정 (`p8-keyboard.spec.ts` K-6 담당자 단계 — 단언 제거·완화 없음, `TaskFormModal.tsx`·`playwright.config.ts` 그대로): 다음 키는 `settled` (페이지 안 `setTimeout(0)` 두 번) 뒤에 (`tabTo` 3 곳 → `tabToSettled`, 같은 대상·한도·마지막 `toBeFocused`), 추가 단언 — 대화상자가 첫 칸 (제목) 에 포커스·담당자 선택 활성 (걷기가 날짜 칸을 지나지 않음), Enter 전 동료가 강조된 옵션, Esc 뒤 동료 그대로 선택·정착 뒤에도 대화상자 열림 (닫히는 대화상자는 폼을 곧바로 초기화 — POST 가 아니라 여기서 실패), Enter 전 "Create" 포커스·입력한 제목 그대로. 가드: Esc 두 번 → ko·en 그 단계에서 빨강 (§13.9); settle 자체는 일부러 빨갛게 할 수 없다 (K-6 에서 경쟁을 강제하지 못함). **12차 게이트 K-2 ko** (트레이스의 동작 시각·프레임·DOM 스냅숏만 — c2-S1): 제목에서 "만들기" 까지 15 Tab — Tab 14 (마감일의 마지막 정지 = 달력 단추 → 날짜 밖, 브라우저 몫 — Mantine 0 ms 재검사 예약) 뒤 11 ms 에 Tab 15 ("취소" → "만들기"), 포커스 읽기 "만들기" · 프레임 3476 ms 링 "만들기" → Enter → 3506 ms 링 "취소"·제목 빈 칸 (닫기의 폼 초기화), POST 없음: Tab 14 의 재검사가 Tab 15 와 포커스 읽기 뒤에 돌아 `candidates[0]` = "취소" 로 옮겼다 — en 에서 추정한 경로와 부합 (재검사 타이머 자체는 트레이스에 보이지 않는다 — `scope-tab.mjs` 코드 읽기로 추정; 3461.5 ms 프레임의 "취소" 링은 포커스 읽기 (3458–3465 ms) 가 "만들기" 를 본 때라 화면 녹화의 지연으로 읽음 — c2-S1; ko K-6 의 옵션 색인 경로는 여전히 코드 읽기. D-108 문서 정리에서 "확인됨" → "부합" — 12차 리뷰 c2 R2). **지금 고정하는 것** (주기 2 `7c01fc6`): `settled`·`tabToSettled` 를 `e2e/support/ui.ts` 로 (`tabTo` 옆, 본문 그대로 — 하나의 정의), 대화상자 안 날짜 입력에서 Tab 으로 나가는 걷기 모두 settle 한 뒤 Enter 전에 대상 포커스·입력값 단언 — K-2 (제목 → "만들기": `the focus trap left the focus on "Create"`·입력한 제목 그대로), K-4 (시작 → 마감 → "저장"), E2E-08 `ganttFlow` (두 테스트), K-6 (S3) — 단언 제거·완화 없음, `tabTo`·`playwright.config.ts`·시간 한도 그대로. 가드 1 (마감일 마지막 정지에서 Tab 둘을 한꺼번에) → K-2 의 새 "Create" 단언 ko·en 빨강; 가드 2 (같은 강제 경쟁을 주기 1 의 걷기에) 는 초록 — 곧바로 보낸 Enter 가 0 ms 재검사보다 먼저 처리돼 POST 가 간다: 게이트의 순서 (포커스 읽기와 Enter 사이의 재검사) 는 이렇게 강제할 수 없다 (한계 — §13.9). 주기 2 실행: 걷기 50 (보통) + 50 (CPU 4×) 모두 통과 (§13.9). 증거 `JF/runtime/reports/queen-wave11/b9-gate-c1-failure/` · `JF/runtime/reports/queen-wave12/gate-c1-failure/` (12차 K-2 ko) (트레이스·스크린숏 — 요청 헤더에 테스트 CSRF 토큰, 옮기지 않는다). **P8-FIX-F5 (13차, `jf/T-20261117-191719-da07`) — 강제 경쟁 E2E 와 앱 쪽 방어** `b092e3c`: K `DEF-20261116-01 the new-task dialog: two Tabs at once from the due date's last stop — the focus trap's late re-check leaves the focus on "Create", Enter creates the task` (ko·en, 키보드만 — 마감일의 Tab 정지를 settle 하며 세고 (주석 `due date Tab stops` — 매 실행 4: 세 칸 + 달력 단추), 마지막 정지에서 Tab 둘을 한꺼번에 (`Promise.all` — c2-S1 가드 1 의 모양), settle 한 번 뒤 곧바로 포커스 읽기 → "만들기"/"Create"·입력한 제목 그대로 → Enter → `POST /tasks` 201·그 업무 화면). 방어 없이 ko·en 모두 그 포커스 읽기에서 빨강 — settle 한 번 뒤 포커스가 "취소"/"Cancel" (방어 전 브랜치 `f5c-race-red` · 설치 줄을 지운 가드 `f5d-guard-red`), 방어와 함께 초록·`--repeat-each 10` 20/20 (ko 10·en 10, flaky 0·retry 0 — §13.9): headless Chromium 에서 그 기제의 **증거** — 날짜 입력을 나간 Tab 의 재검사가 둘째 Tab 보다 늦게 돌면 포커스를 한 정지 뒤로 되돌린다. 11차·12차 게이트 실패가 바로 이 경쟁이었다고 확인된 것은 아니다 — 강제 경쟁이 같은 끝 상태 (포커스 "취소"/"Cancel", 그 뒤의 Enter 가 사라짐) 를 재현하므로 그것과 **부합**한다. 방어: `apps/web/src/app/focus/focus-trap-recheck.ts` (`useFocusTrapRecheckGuard`, `RootLayout` 에 설치 — 앱 전체 포커스 규칙의 자리; 대화상자 컴포넌트·Mantine 은 그대로, 사용자 정의 필드의 날짜 입력도 같은 모달 안이라 덮임 — 코드 읽기) — 열린 모달 (`[role="dialog"][aria-modal="true"]`) 안의 Tab·Shift+Tab 마다 `window` 의 capture 단계와 (막히지 않고 닿았을 때) bubble 단계의 0 ms 타이머 둘로 Mantine 의 재검사를 감싸, 재검사 전에 Tab·Shift+Tab 이 더 왔고 그 사이 다른 키·포인터 누름이 없었을 때만 재검사가 옮긴 포커스를 그 앞 자리 (같은 모달 안, 연결·비활성 아님) 로 돌려 놓는다. 아무 키도 막거나 늦추지 않고, 다른 키 없이 재검사만 돈 경우는 그대로 (Mantine 이 `candidates[0]` 로), 해제 때 리스너·타이머를 남기지 않는다 — FE `tests/app/focus-trap-recheck.test.tsx` 5 (실제 Mantine `Modal`·실제 타이머, 브라우저의 Tab 기본 동작은 모형) — P8-FIX-F6 `39325d3` 에서 조건을 하나씩 고정하는 경우 2 를 더해 7 (아래 열린 항목 행). P8-FIX-F4 의 settle (K-2·K-4·K-6·E2E-08) 은 그대로 둔다 (다른 0 ms 타이머도 기다린다). 남은 한계는 아래 열린 항목 행 |
| (열린 항목 — DEF-20261116-01 의 남은 위험, ID 없음) | 고유 탭 정지가 있는 날짜 입력이 든 Mantine 대화상자 (새 업무가 두 게이트에서 실측 — 일정·프로젝트·마일스톤 대화상자도 같은 구조), 바쁜 주 스레드 | NFR-082 키보드 | 키보드 사용자가 날짜 입력에서 Tab 으로 나간 뒤 한 타이머 차례 안에 Tab 을 한 번 더 누르면, 늦게 도는 재검사가 포커스를 한 정지 뒤 ("Cancel") 로 되돌린다 — 그 뒤의 Enter 는 "Cancel" 을 누른다. Mantine 9.7.3 포커스 가둠 (`scope-tab` 의 `setTimeout` 재검사) 의 경쟁 | 코드: `@mantine/hooks` 9.7.3 `use-focus-trap/scope-tab.mjs` — date·time·datetime-local·month·week 입력의 Tab 은 막지 않고 타이머에서 다시 보아, 포커스가 그 입력에도 `candidates[0]` (가둠 순서의 다음 요소) 에도 없으면 `candidates[0]` 로 옮김 · 게이트 트레이스 둘 — 11차 (P8-FIX-B9 게이트 1회차, K-6 en) · 12차 (P8-FIX-F4 주기 1 게이트, K-2 ko — Enter 직전 "만들기" 포커스, 직후 "취소"·빈 폼) · c2-S1 가드 1 (마지막 정지에서 Tab 둘을 한꺼번에 → 포커스가 "Create" 에 남지 않음, ko·en). S3 탐침의 20/20 "Cancel" 은 증거에서 뺌 (한 정지 일찍 시작 — 추론, DEF-20261116-01 행) · 상류 master (9.8.1) 의 `scopeTab` 도 같다 (Queen 의 코드 읽기, 2026-11-17 — 고친 판 없음) · **P8-FIX-F5 강제 경쟁 E2E** (가드 1 의 모양 — settle 없이 Tab 둘, 새 업무 대화상자): 방어 없이 ko·en 빨강 — settle 한 번 뒤 포커스 "취소"/"Cancel" (headless Chromium 에서 기제의 증거, §13.9) | 라이브러리 (Mantine — 앱 코드 아님) · **가능성 낮음** (바쁜 주 스레드에서, 날짜 입력을 나간 Tab 과 한 타이머 차례 안의 둘째 Tab 이 겹칠 때만) · **영향: 입력한 폼을 잃는다** (Enter 가 "Cancel" 에 닿아 대화상자가 닫히고 폼이 초기화 — 저장 없음) | **앱 쪽 방어로 막음 (강제 경쟁 — headless Chromium) — 남은 한계 둘·방어가 물러서는 경우 하나 (아래, 모두 코드 읽기 — D-109 문서 정리에서 "남은 한계 하나" 를 바로잡음, 13차 리뷰 R1·R3)** — P8-FIX-F4 에서는 고치지 않음 (F9 의 "원인이 앱" 밖 — Queen 결정 8). E2E 는 settle 로 이 경쟁을 피한다 (K-2·K-4·E2E-08·K-6 — 주기 2, 그대로 둔다; 리뷰 R8). **P8-FIX-F5 ④** (13차, D-108 의 제안): 상류에 고친 판이 없고 의존성은 바꾸지 않으므로 앱 쪽 방어 `b092e3c` — `apps/web/src/app/focus/focus-trap-recheck.ts`, `RootLayout` 에 설치 (DEF-20261116-01 행) — 와 settle 없이 Tab 둘을 보내는 테스트: 방어 없이 ko·en 빨강, 방어와 함께 초록·`--repeat-each 10` 20/20, 설치 줄 가드 (FE 3·E2E 2 빨강 → 원복 초록 — §13.9). 날짜 입력이 있는 다른 대화상자 (일정·프로젝트·마일스톤 — 모두 Mantine `Modal`) 와 새 업무 대화상자 안의 사용자 정의 필드 날짜도 같은 방어 아래에 있다 (코드 읽기 — E2E 로 강제한 것은 새 업무 대화상자의 마감일뿐). **남은 한계 (코드 읽기·설계 — 관찰하지 않음)**: (1) 방어는 재검사 바로 다음 타이머 차례에 포커스를 돌려 놓으므로 그 한 차례 동안은 포커스가 재검사가 둔 곳에 있다 — 재검사와 돌려놓기 타이머 사이에 처리된 키 (Chromium 은 다음 타이머 전에 입력을 처리할 수 있다) 는 사용자 자신의 이동으로 보고 그 재검사에서 방어를 끈다 → 그때 포커스는 Mantine 이 둔 곳에 남는다 (방어가 없을 때와 같음). (2) (13차 리뷰 R1) 돌려놓기는 재검사 바로 앞의 자리로 되돌리므로, 경쟁이 난 때 (뒤 Tab 있음·다른 키/포인터 없음) 두 타이머 사이에 키가 아닌 다른 원인 (같은 Tab 에서 `window` capture 와 가둠 리스너 사이의 다른 리스너가 예약한 타이머, React 스케줄러 작업, fetch 콜백) 이 옮긴 포커스도 되돌린다 — 13차에는 대화상자에서 그렇게 포커스를 옮기는 길을 찾지 못했다 (그때 리뷰어의 코드 읽기). **알려진 경우 하나** (P8-FIX-F6 리뷰 c1 R1·c2 R1 — 코드 읽기, 실행 안 함): 날짜 입력이 있는 폼 모달을 제출하고 (Enter 나 클릭) 요청 중에 날짜 입력에서 Tab 으로 나가 Tab 을 한 번 더 누르면 (경쟁), 오류 응답이 두 타이머 사이에 처리될 때 서버 오류가 둔 포커스 (`applyServerErrors` → react-hook-form `setError(…, { shouldFocus })` — `TaskFormModal`·`MilestoneFormModal`·`CreateProjectModal` 은 mutation 의 `onError` 에서, `ScheduleDialog` 는 `onSave` 에 넘긴 오류 콜백에서) 나 `CustomFieldInputs` 의 `groupError` effect 가 둔 포커스 (`TaskFormModal` 안), 또는 필드가 아니라 폼 전체에 보이는 오류 (네트워크 실패·5xx·필드가 없는 코드) 에서 `ErrorAlert` 의 `focusOnShow` effect (`src/components/ErrorAlert.tsx` — `useEffect` 안의 `ref.current?.focus()`) 가 둔 포커스를 되돌린다 — 고유 날짜 입력이 있는 네 모달 (`TaskFormModal`·`MilestoneFormModal`·`CreateProjectModal`·`ScheduleDialog`) 모두 `focusOnShow` 인 `ErrorAlert` 를 그린다 (모달마다 둘 다 코드에서 확인, P8-FIX-F7). 포커스는 첫 오류 필드 (또는 사용자 정의 필드 묶음의 오류 문구, 또는 폼의 오류 알림) 대신 Tab 들이 둔 곳으로 간다. 가능성 매우 낮음 (경쟁에 더해 응답이 한 타이머 차례 안에 와야 함) · 영향 작음 (입력은 그대로, 오류 메시지는 보임). 나가는 전환 중의 모달 (`role="dialog"`·`aria-modal` 그대로) 도 "열린 모달" 로 받는다 — 그 모달의 가둠은 이미 꺼져 있어 (`ModalBaseContent` 가 `FocusTrap` 에 `active = opened && trapFocus` — `use-focus-trap` 은 `active` 가 거짓이 되면 `document` keydown 리스너를 뺀다, `Transition` 은 `exited` 까지 내용을 그린다; Mantine 9.7.3 코드 읽기, P8-FIX-F6 리뷰 c2 R2) 그런 Tab 에는 재검사가 예약되지 않고, 방어의 괄호는 둘째 한계로만 작용한다 (해롭지 않음). **방어가 물러서는 경우** (13차 리뷰 R3): 가둠 리스너 뒤·방어의 `window` bubble 리스너 앞에서 Tab 을 막는 리스너 (`preventDefault()` — 나중에 단 `document` bubble 리스너나 `RootLayout` 보다 먼저 단 `window` bubble 리스너에서) 나 방어의 리스너에 닿기 전에 멈추는 리스너 (나중에 단 `document` bubble 리스너의 `stopPropagation()`, `RootLayout` 보다 먼저 단 `window` bubble 리스너의 `stopImmediatePropagation()` — 같은 `window` 에서 `stopPropagation()` 은 방어를 멈추지 않는다, P8-FIX-F6 리뷰 c1 R2) 가 있으면 재검사가 예약됐어도 방어가 서지 않는다 — 결과는 Mantine 동작 그대로 (잘못된 이동은 없음); 지금 앱에는 그런 리스너가 없다 (AppLayout 의 문서 capture·`use-board-drag` 의 window 리스너는 Esc 만, Mantine core 는 화살표 키만 멈춘다 — 리뷰어의 코드 읽기). **P8-FIX-F6** (14차, 2026-11-18 — worktree `jf/T-20261118-070202-44e2`, §13.9): `964adc2` 모듈 주석 (`useFocusTrapRecheckGuard` 의 JSDoc, 주석 줄만 — 주석을 뺀 코드는 `06cedef` 와 같음) 을 코드가 하는 일 그대로 — "여전히 열린" 모달 → 같은 modal 요소가 아직 연결돼 있고 `MODAL` 에 맞으면 (나가는 전환 중의 모달도 맞으므로 닫히는 모달도 받는다), "재검사 자신의 이동만 되돌린다" 를 지우고 위 (2) 를 둘째 한계로, 방어가 물러서는 경우를 따로 적음 (셋 모두 위와 같이 코드 읽기). `39325d3` 되돌림 조건을 하나씩 고정하는 단위 경우 2 (리뷰 R2) — `laterTabs === 0`: 날짜 입력을 나간 Tab 을 브라우저가 대화상자 안의 뒤 컨트롤 ("만들기") 로 보내고 둘째 키 없음 → settle 뒤 "취소" (재검사 그대로) · `dialog.contains`: 대화상자 밖으로 보낸 Tab 뒤 밖에서 둘째 Tab (가둠은 제 노드 밖의 포커스에서 곧바로 돌아가 막지 않음) → settle 뒤 "취소" (대화상자 밖으로 돌려놓지 않음) — 각각 그 조건만 뺀 가드에서 그 경우만 빨강, 원복 sha1 같음·초록 (FE 7 통과, §13.9 가드 표). `:disabled` 는 **관찰할 수 없어 방어로 남김 — 테스트 없음**: jsdom 에서 비활성 단추의 `focus()` 는 아무것도 하지 않고, 다른 조건이 모두 통과하는 경쟁에서 그 검사를 빼면 돌려놓기가 `before.focus()` 에 닿지만 포커스는 그대로 "취소" (탐침 실행 — 실패할 수 없는 테스트는 더하지 않음); 브라우저도 HTML focusable-area 규칙대로 같다고 봄 (명세 읽기 — 브라우저에서 실행 안 함). 돌려놓기는 좁히지 않았다 (Queen 결정 2 — 주기 1 의 이유 중 "지금 앱에는 두 타이머 사이에 포커스를 옮기는 길이 없다" 는 리뷰 c1 R1 이 틀렸다고 보였다 (위 (2) 의 알려진 경우, 코드 읽기); 결정은 이 카드에서 그대로이고 이유는: 알려진 경우는 경쟁에 더해 서버 응답이 한 타이머 차례 안에 와야 하고, 결과는 포커스가 첫 오류 필드에 없는 것 (입력 잃음 없음, 오류는 보임); 좁히기 (예: 두 타이머 사이의 `focusin` 세기) 는 모든 모달의 Tab 에서 실행 코드를 바꾸고 제 경우가 있다 (이웃한 날짜 입력은 괄호가 겹친다) — 사람이 뒤집으면 좁히기는 제 단위 경우 (재검사와 돌려놓기 사이에 필드에 포커스를 주는 작업) 를 가진 별도 카드). 주기 2 (리뷰 c1 R1~R4, 덩어리 F6-D — 주석·문서 문구만, 실행 줄 바꿈 없음, §13.9): 모듈 주석이 위 알려진 경우를 둘째 한계의 예로 적고, 물러서는 경우의 "막는다"·"멈춘다" 를 나누고, `:disabled` 는 "포커스가 끝나는 곳이 바뀌지 않는다" 로, 닫히는 대화상자의 타이머는 "대화상자가 사라진 뒤에" 할 일이 없다 (나가는 전환 중에는 아직 대상) 로 고침. 상류 이슈 제출은 사람의 몫 (이 카드 범위 밖) |

## 12. 성능 점검 (대표 데이터 규모 — NFR-121 ~ NFR-124)

> 기준은 요구사항 NFR-121 ~ NFR-124 와 가정 A-34 를 따른다. **로컬 개발 장비 (Docker MariaDB) 기준이며 운영 용량 계획이 아니다.**
>
> **FU-02 메모 (2026-12-18 — D-139, F-INF01-6)**: FU-02 부터 perfTest 의 수치는 **E-20 의 컨테이너 상한** 아래에서 잰다 — 메모리 1 GiB·스왑 없음(`MemorySwap = Memory`)·CPU 2(데몬 CPU 수로 줄임), 데이터 디렉터리는 **디스크**(tmpfs 없음 — D-137 결정 10). Docker 호스트는 **원격일 수 있다**(이 개발 기계의 기본 docker 컨텍스트 — D-137): 그러면 JDBC 왕복마다 네트워크 왕복이 더해져 요청 시간이 SQL 문장·전송 행 수에 비례해 는다. 보고서의 환경 줄 "MariaDB 컨테이너 상한(Docker inspect)" 이 시작된 싱글턴이 실제로 받은 상한을, "Docker" 줄이 데몬 전체의 CPU·메모리를 적는다. **load average 는 JVM 이 도는 기계의 값**이다 — Docker 호스트가 다른 기계면 그 호스트의 부하가 아니다. 그래서 WBS-13 까지의 기록(같은 기계의 Docker Desktop, 상한 없음)과 그 뒤의 기록은 그대로 비교할 수 없다 — 아래 "FU-02 비교 실행".

대표 규모 (NFR-121):

| 항목 | 값 |
|---|---|
| 사용자 | 100 |
| 워크스페이스 | TEAM 10 + PERSONAL 100 |
| 프로젝트 | 50 — 활성 Task 프로젝트당 평균 약 400. 그중 1개는 활성 2,000 (NFR-123 측정용), 1개는 활성 2,500 (응답 상한 2,000 초과 — D-048 A-04, Phase 7) |
| Task | 20,000 |
| 댓글 | 40,000 |
| 첨부 메타데이터 | 5,000 |
| 사용자 정의 필드 | 프로젝트당 10개, 값 100,000 |
| 알림 | 50,000 |

- **측정 사용자 배치 (이 문서의 추가 조건)**: 측정 사용자는 TEAM 워크스페이스 2개 + 개인 1개에 속하고 프로젝트 약 12개 (Task 약 5,000) 에 접근한다. 나머지 약 15,000 Task 는 그 사용자에게 **보이지 않는 소음**이다 — 접근 필터가 SQL 앞단에서 걸리지 않으면 소음이 응답 시간과 결과에 드러난다 (D-013). 분포: NOT_STARTED·IN_PROGRESS 50%, DONE 35%, CANCELLED 5%, 보관 10%. 미완료 중 지연 10%, 임박 5%. 측정 사용자 담당 20%, 하위 Task 10%.
- **시드**: 생성기는 `database/seed/` (NFR-121, database-engineer 소유) — 고정 시드로 결정적이고, DB 제약 (복합 FK 포함) 을 모두 통과해야 한다 (통과하지 못하면 시드 결함). 성능 테스트는 같은 컨테이너 안의 **새 데이터베이스**에 마이그레이션을 적용하고 시드를 적재한 뒤 측정한다 (형식은 database-engineer 가 정하고, `perfTest` 가 실행할 수 있어야 한다). 시드 소요 시간도 기록한다.
- **측정 (NFR-122 방식)**: 실제 HTTP + JDK `HttpClient`, 측정 사용자 세션, 오퍼레이션마다 예열 후 **순차 200회**, p50·p95·최대 기록. 구현 (P5-T07): 기반 `performance.PerformanceTestBase` (`support.IntegrationTest` 상속 + `@SpringBootTest(webEnvironment = RANDOM_PORT)` — 같은 싱글턴 MariaDB·정본 cnf·경계 가짜, support 의 `HttpIntegrationTestBase` 는 아직 없어 성능 패키지 안에 둠), 브라우저 `performance.HttpBrowser` (실제 `GET /auth/csrf` → `POST /auth/login`, 쿠키 + `X-XSRF-TOKEN` — 인증·CSRF 우회 없음), 시간 = 요청 직전 → 응답 본문 마지막 바이트, 백분위 = 최근접 순위 (보간 없음). Given 의 사용자·워크스페이스·프로젝트·마일스톤은 `TestApi` (MockMvc — 행위자마다 고유 원격 주소, DI-7), 대량 Task·간선·연결은 SQL 배치 (`performance.PerformanceSeed` — 앱이 만들 수 있는 값만, 시드 뒤 `ANALYZE TABLE`). 측정마다 시작 시각·1분 load 를 앞뒤로 남기고, 1분 load 가 4 를 넘으면 최대 60초 (실행 전체 5분) 기다린 뒤 잰다. 응답마다 내용 (개수·`truncated`·간선·경고·마일스톤 집계·타임라인 순서) 을 시드에서 계산한 기대값과 맞춰 본다 — 틀린 응답을 잰 수치가 아니게.

| 대상 | 기준 (p95) | Phase |
|---|---|---|
| `getDashboardOverview`, `listMyTasks`, `listOverdueTasks`, `getProjectDashboard` | < 500 ms (NFR-122) | 7, 8 |
| `listTasks` (`size` 20·100, 필터·정렬 포함), `getTask`, `listProjects`, `listNotifications` | < 500 ms (NFR-122) | 7, 8 |
| 활성 2,000 Task 프로젝트의 `getBoard`·`getTimeline` | < 1,000 ms (NFR-123) | 5, 8 |
| 활성 2,500 Task 프로젝트 (상한 초과) 의 `getBoard`·`getTimeline` — 응답은 2,000건 + `truncated=true`, 열 `taskCount` 는 실제 개수 (L-11) | < 1,000 ms (NFR-123 과 같은 기준 — 초과분을 세는 집계가 응답을 늦추지 않는지) | 7, 8 (D-048 A-04) |
| 활성 2,500 Task 프로젝트에서 `listTasks`·`getProjectDashboard` | < 500 ms (NFR-122) | 7, 8 |
| (WBS) 활성 2,000 Task 를 5단계 트리로 묶은 프로젝트의 `getBoard`·`getTimeline`·`getTaskTree`(필터 없음·`rootTaskId`·`leafOnly`) | < 1,000 ms (NFR-236 — NFR-123 과 같은 기준) | 9 (WBS-07·WBS-08 시나리오, WBS-13 기록) — 실측: 아래 "WBS-13 실행 결과" |
| (WBS) 대표 규모의 `listTasks` (`size` 20·100) — 골격 문장이 더해진 뒤 | < 500 ms (NFR-122·NFR-236) | 9 (WBS-07, WBS-13) — 실측: 아래 "WBS-13 실행 결과" |
| (WBS) 활성 20,000 시나리오의 보드·타임라인·트리 — 골격 SELECT 포함 | 기록 — `tasks` 전체 훑기 0(계획 가드, NFR-237). 골격 SELECT 단독 30 ms 초과면 WBS-02 가 골격 인덱스를 넓힌다(D-130) | 9 (WBS-02 EXPLAIN, WBS-07·WBS-13) — 실측: 아래 "WBS-13 실행 결과" |
| (WBS) 깊이 4 잎의 `changeTaskSchedule`(조상 집계 4개 + 응답 조립 — 쓰기 응답은 골격이 아니라 사슬만 읽는다, D-131) | < 200 ms (NFR-238) | 9 (WBS-06, WBS-07 이 응답 필드를 더한 뒤 다시, WBS-13) — 실측: 아래 "WBS-13 실행 결과" |
| (WBS) 대표 규모 20,000 Task 프로젝트에서 최상위 `wbs_position` 다시 매기기를 일으키는 `moveTask`(최상위 묶음 전체 — 상한 없음) — `TaskMoveRenumberPerformanceTest`(WBS-05: 최상위 18,000 묶음(17,999 행 다시 매기기) p50 40.5 ms · p95 42.4 ms, 순서만 p50 11.1 ms — 2026-12-06 그 클래스만 1회, load 9.7~18; 계획 가드 — 이동 문장·최상위 `maxWbsPosition` 전체 훑기 0) | 기록 — 수용한 비용(NFR-238, D-130) | 9 (WBS-05 시나리오, WBS-13 기록) |
| (WBS) 2,000 노드 하위 트리의 `archiveTask`·`restoreTask`(단계별 묶음) | 기록 — 목표 < 3 s (NFR-238) | 9 (WBS-03, WBS-13) — 실측: 아래 "WBS-13 실행 결과" |

- **N+1 (NFR-124)**: 결과 20행·100행 요청의 SQL 실행 수가 같다 (E-19 카운터). 기계와 무관한 결정적 검사라 **일반 통합 테스트로 Phase 3 ~ 7 게이트에 넣는다** — 목록·집계 오퍼레이션이 생길 때마다 (계약 `listTasks` 설명: "항목마다 담당자·상태·마일스톤·활성 필드 값이 들어 있어 N+1 호출이 필요 없다").
- **EXPLAIN**: 대시보드·목록 SQL 의 `EXPLAIN` 을 기록해 `tasks` 전체 스캔 (`type=ALL`) 여부를 본다.
- **실행**: `@Tag("performance")` — 기본 `./gradlew test` 에서 빼고 별도 태스크 `./gradlew perfTest` 로 돌린다 (P-14) — **검증됨 (P5-T07, 2026-11-01)**: `build.gradle` 의 `tasks.withType(Test).configureEach` 가 두 태스크에 같은 JVM 설정 (Mockito 에이전트·계약/MariaDB cnf 경로 시스템 속성·`user.timezone=Asia/Seoul`·정본 파일 입력) 을 주고, `test` 는 `excludeTags 'performance'`, `perfTest` (`Test` 형식, `verification` 그룹) 는 `includeTags 'performance'` 만. `perfTest` 는 `build`·`check` 에 들어가지 않고 매번 다시 잰다 (`upToDateWhen { false }`). `./gradlew clean build` 의 테스트 수는 성능 테스트를 넣기 전과 같다 (1,471 / 138 스위트). 기록은 `apps/api/build/reports/performance/<클래스>.md` (환경 → 시드 → 측정 표 → 메모) 와 JUnit XML 의 system-out (`PERF| ` 줄). 수치는 기계에 따라 달라지므로 CI 게이트가 아니라 Phase 5·7·8 게이트의 **기록된 확인**이다: 수치·하드웨어·Docker 자원 (CPU 10 / RAM 8GB)·실행 시각을 `current-status.md` 에 남기고, 기준 미달은 결함으로 기록한다.
- **Phase 5 실행 결과 (P5-T07, 2026-11-01 — worktree, 기준 `2faffe1` = P5-FIX-B1 포함)**: Apple M4 (논리 10코어)·RAM 16 GiB·macOS 27.2, JVM 21.0.11 (힙 최대 512 MiB — `test` 와 같은 기본값), Docker Desktop 29.5.2 (CPU 10·메모리 7.75 GiB), MariaDB 12.3.3 (`innodb_buffer_pool_size` 128 MiB 기본·`eq_range_index_dive_limit` 200·`innodb_stats_method` nulls_equal). 연속 2회 (A 19:52~19:53 · B 19:54~19:55 KST), 각 8 테스트 통과, 약 1분 40초 (시드 2.4 s — tasks 33,722 · task_dependencies 102,074 · milestone_tasks 2,400 행). 1분 load 2.6~4.1 (B 에서 한 번 4.07 → 5초 대기 후 3.74). 같은 컴퓨터에서 다른 작업자의 빌드가 돌던 중이다. 최종 코드 확인 실행 C (20:04~20:06 — 쓰지 않는 필드 정리 뒤, 동작 같음): 8 통과, 판정 p95 board 34.4·timeline 48.0 ms, 의존성 추가 최악 p95 118.1 ms — A·B 와 같은 범위.

  | 시나리오 (`BoardTimelinePerformanceTest`) | 오퍼레이션 | 회수 (워밍업+측정) | p50 ms (A) | p95 ms (A / B) | 최대 ms (A / B) | 응답 | 판정 |
  |---|---|---|---|---|---|---|---|
  | 활성 2,000 대표 (상태 600/511/778/111 · 담당자 7명 + 미배정 16% · 우선순위 5종 · 일정 둘 다 65%·한쪽 15%·없음 20% · 하위 200 · 보관 222 · 의존성 1,290 (어긋남 403) · 활성 마일스톤 8 + 보관 1) | `getBoard` | 20+200 | 26.4 | **28.7 / 33.2** | 33.8 / 36.1 | 1.88 MB | **통과** (< 1,000) |
  | 〃 | `getTimeline` | 20+200 | 43.8 | **46.2 / 47.7** | 49.9 / 58.2 | 2.21 MB | **통과** (< 1,000) |
  | 활성 2,500 (L-11 — 카드 1,000/700/300/0, 열 `taskCount` 1,000/700/600/200, `truncated=true`) | `getBoard` | 5+30 | 24.4 | 28.7 / 26.8 | 32.7 / 32.2 | 1.80 MB | 기록 (Phase 7 판정 — 같은 기준이면 충족) |
  | 〃 (Task 2,000 + `truncated=true`) | `getTimeline` | 5+30 | 32.6 | 35.8 / 38.2 | 40.1 / 38.5 | 2.07 MB | 기록 (〃) |
  | 활성 20,000 (P5-S-05 회귀 — 수정 전 약 50 s) | `getBoard` | 5+30 | 52.3 | 56.9 / 57.1 | 57.9 / 58.9 | 1.77 MB | 기록 |
  | 〃 | `getTimeline` | 5+30 | 50.1 | 54.4 / 60.4 | 58.8 / 60.5 | 1.78 MB | 기록 |
  | 〃 | `listTasks` size 20 · size 100 · 담당자 필터 + `sort=dueDate,asc` size 100 | 5+30 | 30.6 · 32.6 · 22.0 | 32.1 / 32.0 · 35.4 / 33.8 · 25.2 / 23.4 | 32.7 / 32.1 · 35.7 / 34.9 · 25.7 / 23.9 | 18 · 91 · 93 kB | 기록 (NFR-122 판정은 Phase 7) |
  | 간선 98,725 (Task 2,000 × 앞 이웃 50 — P5-S-04) | `getTimeline` (간선 5,000·경고 5,000·`truncated=true`) | 5+30 | 100.1 | 104.2 / 112.7 | 105.2 / 113.4 | **3.56 MB** | 기록 (수정 전 1,001 ms·40.8 MB) |
  | 〃 | `getBoard` | 5+30 | 22.3 | 25.5 / 24.4 | 27.0 / 25.0 | 1.57 MB | 기록 |
  | 연결 Task 1,000 마일스톤 (+ 마일스톤 4개 × 100, 활성 2,000) | `listTasks?milestoneId` size 20 · size 100 | 5+30 | 15.5 · 17.5 | 17.1 / 15.1 · 20.0 / 20.9 | 17.3 / 15.3 · 20.0 / 21.1 | 20 · 100 kB | 기록 (`totalElements` 1,000) |
  | 〃 | `getBoard?milestoneId` | 5+30 | 25.4 | 27.7 / 28.0 | 29.9 / 28.6 | 0.98 MB | 기록 (카드·`taskCount` 합 1,000) |
  | 〃 | `listMilestones` | 5+30 | 14.0 | 16.0 / 14.3 | 18.3 / 15.3 | 2.4 kB | 기록 (큰 마일스톤 `taskCounts.total` 1,000) |
  | 〃 | `getTimeline` · `getTimeline?milestoneId` | 5+30 | 40.8 · 33.3 | 44.3 / 41.7 · 38.4 / 34.0 | 46.0 / 43.6 · 39.9 / 37.7 | 2.06 · 1.02 MB | 기록 (마일스톤 5개·`taskCounts.total` 1,000) |

  - 시드 (Phase 5 — `database/seed/` 생성기는 Phase 7): 측정 사용자는 측정 프로젝트 5개의 MEMBER, 다른 워크스페이스의 소음 프로젝트 (Task 5,000, 보관 500 — 측정 사용자 비구성원) 가 같은 테이블에 있다. 활성 20,000 은 B1 측정처럼 하위 Task 없음 (부모 없는 행이 대부분이라 하위 Task 인덱스 통계가 뭉개지는 조건 — D-069·D-071).
  - **의존성 추가 (`DependencyAddPerformanceTest`, 실제 HTTP, 워밍업 3 + 순차 20, p50 / p95 ms — A·B 비슷)**: 밀집 그래프 (간선 98,725 + 가는 사슬 99) 에서 일반 (새 → 새) 4.8~6.9 / 5.3~9.6, 최악 (새 → t5 — 도달 1,994·깊이 40 → 단계 32 문장 + 전체 읽기) 111.5~113.1 / 116.0~117.3, 가는 사슬 (깊이 99) 65.4~65.9 / 67.8~68.4, 순환 거부 t1999 → t0 113.6~114.5 / 116.8~116.9. **문턱 전후** (순환 거부, 밀집): 31단계 57.7~58.5 · 32단계 59.4~59.7 · **33단계 113.0~114.2** — 문턱을 한 단계 넘으면 전체 읽기 (간선 약 9.9만 행, 약 57 ms) 가 붙는다. 사슬 3,000 (작은 프로젝트) 새 → c0 11.8~12.4 / 15.6~16.2, 순환 거부 10.9~11.2. 사슬 길이 8 ~ 128 (간선 408 프로젝트) 새 → 머리 5.5~8.0 / 6.4~12.6 (문턱 전후 차이 1 ms 안).
  - **순환 판정 문턱 모의** (서비스 밖 — 같은 포트 문장 `successorsOf`·`edgesOf` + `DependencyGraph.wouldCreateCycle`, 문턱만 바꿈, 트랜잭션·잠금 밖, p50 ms): 단계 한 번의 값은 폭 1 (사슬) 약 0.12 ms·폭 50 (밀집) 약 1.6 ms, 전체 읽기는 간선 9.9만 행 55~59 ms·할당 37~39 MiB (간선 3,000 행 2.7~2.8 ms, 약 640 행 0.6~0.7 ms). 밀집 최악 (깊이 40): 문턱 0 = 57~58 · 8 = 68 · 16 = 80 · **32 (현재) = 107~110 (38.5 MiB)** · 64 이상 = 66~69 (1.6 MiB). 밀집 깊이 33 순환: 32 = 108~110 · 64 = 54~55. 큰 프로젝트 안 가는 사슬 100: 32 = 60 · 64 = 64 · 128 = 11~14. 작은 프로젝트 사슬 3,000: 0 = 2.7 · 32 = 7.7 · 64 = 10.6~11.0 · 128 = 18 · 무제한 = 364 (문장 3,000). 사슬 128 (간선 640 프로젝트): 32 = 4.5~4.8 · 64 = 8.3~8.4 · 128 = 14.5~15.3.
  - **문턱 조정 권고 (코드는 바꾸지 않았다 — 소유: backend)**: 측정한 모든 경우가 HTTP p95 121 ms 이하라 기준 문제는 아니다. 조정한다면 **64** 가 수치상 낫다 — 밀집 그래프의 깊이 32~63 구간에서 판정이 약 108~110 → 54~69 ms (약 −40~50%)·할당 38 MiB → 1.3~1.6 MiB (모의 값 — 64 는 HTTP 로 재지 않았다), 대가는 깊고 가는 사슬에서 +3~4 ms (사슬 3,000: 7.7 → 11 ms, 사슬 128: 4.6 → 8.4 ms). 128 은 큰 프로젝트의 가는 사슬 (60 → 12 ms) 에 더 좋지만 작은 프로젝트의 깊은 사슬에서 +10 ms. 근본 비용은 "전체 읽기" 가 프로젝트 간선 수에 비례 (9.9만 → 57 ms·38 MiB — 간선에는 데이터 상한이 없다, D-069) 한다는 점이고, 밀집 그래프에서는 단계 조회만으로도 비슷한 시간에 메모리는 약 1/25 이다.
  - 함께 본 위험: 응답 압축이 없다 (API·deploy 설정에 `server.compression` 없음) — 활성 2,000 보드 1.88 MB·타임라인 2.21 MB·밀집 타임라인 3.56 MB 가 그대로 전송된다. 로컬 측정 (NFR-123 의 조건) 에는 영향이 없지만 실제 네트워크에서는 전송 시간이 지배할 수 있다 → Phase 8 배포 준비에서 판단 (devops·backend). 화면 렌더링 (카드 2,000 장 — D-068 jsdom 3.1~3.2 s) 은 이 측정의 범위 밖 (미검증).
- **Phase 7 실행 결과 — 1단계 (P7-T03, 2026-11-07 — worktree, 기준 `cb8e7d1`, 작업자 수치·잠정 — 판정 수치는 게이트에서 Queen 이 다시 잰 값, D-081)**: 환경은 Phase 5 와 같다 (Apple M4 10코어·16 GiB·macOS 27.2, JVM 21.0.11 힙 512 MiB, Docker Desktop 29.5.2 CPU 10·7.75 GiB, MariaDB 12.3.3 buffer pool 128 MiB). 실행 2회 — **A** 새 클래스만 (05:33~05:40 KST, 다른 작업자의 빌드가 겹쳐 1분 load 3.8 → **30**, NFR-123 측정은 load 4.5~30) · **B** 전체 `./gradlew perfTest` 16개 통과 (기존 8 + 새 8, 8분 — 새 클래스 05:54~05:58, load 3.9~4.7). 둘 다 전 항목 통과.
  - **시드** (`database/seed/representative-seed.sql` — 형식·실행법 `database/seed/README.md`): 순수 SQL 생성기 (MariaDB 시퀀스 엔진 `seq_1_to_N` + CRC32 해시 — 난수 없음, 덤프 아님), 기준 날짜 세션 변수 `@seed_today`, UUID 는 v7 모양 (앞 48비트 = 행의 시각). `performance.RepresentativeSeedDatabase` 가 같은 Testcontainers 컨테이너에 새 DB `taskflow_representative` 를 만들어 Flyway (9개 0.2~0.4 s) → 시드 (6.3~6.6 s) 를 앱 컨텍스트가 뜨기 전에 적재하고, 앱은 그 DB 를 쓴다 (`spring.datasource.url` 등록 — `application.yml` 의 URL 에서 DB 이름 자리만 바꿈). **앱 시계는 시드 기준 시각 2026-10-25T03:00:00Z 에서 흐른다** (§3.2 의 기준 시각 — 실행 날짜와 무관하게 같은 분포·응답·검사합, 응답의 `today` = 2026-10-25 로 확인). 행 수: 사용자 100 · 워크스페이스 110 (TEAM 10 + PERSONAL 100) · 프로젝트 150 (TEAM 50 + 개인 기본 100) · Task 20,000 (보관 2,002 · 활성 진행 전/중 9,933 · 완료 7,077 · 취소 988 · 하위 1,979 · 활성 미완료 중 지연 996 = 10.0%·임박 486 = 4.9%) · 댓글 40,239 · 첨부 메타 4,907 · 필드 정의 500·값 100,440 · 알림 51,513 · 의존성 5,779 · 마일스톤 연결 5,706 · 활동 39,266. **측정 사용자 배치**: M (`seed-user-001` — W01·W02 MEMBER + 개인) 프로젝트 12 · Task 4,878 (활성 4,390 · M 담당 활성 934 — 지연·임박·완료·취소·마감 없음이 섞임) · 알림 2,390 (미읽음 937), 소음 15,122 (같은 워크스페이스의 비구성원 프로젝트 P102·P107·P114 포함), B (`seed-user-002`) = 활성 2,000 프로젝트 P102 의 MEMBER. 마감 창 (UTC [오늘 − 8, 오늘 + 4], 담당자 있음) 1,241. **결정성**: 같은 실행 안에서 두 번째 DB 에 다시 적재 → 표 34개의 행 수·`CHECKSUM TABLE` 모두 같음 (perfTest 의 기록), 별도 컨테이너 (CLI·root) 와 로컬 compose (CLI·앱 사용자 — README 절차) 에 넣은 것도 34표 모두 같은 검사합. 앱이 만들 수 있는 값만 (가입 연쇄·생성 요청 하나로 만든 Task·그 뒤 사건과 활동 이력, 시각 순서까지 — 감사 로그·첨부 바이너리·마감 알림은 넣지 않음).

  | 시나리오 (`RepresentativeScalePerformanceTest`) | 오퍼레이션 | 회수 | p50 ms (B) | p95 ms (A / B) | 최대 ms (A / B) | 응답 | 기준 | 판정 |
  |---|---|---|---|---|---|---|---|---|
  | 대표 400 (P103 — M) | `listTasks` size 20 · size 100 | 20+200 | 6.7 · 9.9 | 11.6 / 8.1 · 13.4 / 12.9 | 15.8 / 14.1 · 27.6 / 23.7 | 35 · 171 kB | < 500 | **통과** |
  | 〃 | `listTasks` 상태 분류 2 + 담당자 + `sort=dueDate,asc` size 100 | 20+200 | 6.8 | 10.1 / 9.0 | 14.2 / 16.2 | 61 kB (36건) | < 500 | **통과** |
  | 〃 | `listTasks q=회의` size 20 (Q3b) | 20+200 | 5.7 | 8.1 / 7.9 | 10.5 / 10.5 | 33 kB (42건) | < 500 | **통과** |
  | M 접근 Task | `getTask` (서로 다른 Task 220개를 차례로) | 20+200 | 3.5 | 5.5 / 5.1 | 9.2 / 7.2 | 2.8 kB | < 500 | **통과** |
  | M 프로젝트 12 | `listProjects` | 20+200 | 8.6 | 11.9 / 9.8 | 16.6 / 13.8 | 9 kB (Σ `taskCounts.total` 4,390) | < 500 | **통과** |
  | M 알림 2,390 | `listNotifications` · `unreadOnly=true` | 20+200 | 4.5 · 4.3 | 8.1 / 6.1 · 7.4 / 7.4 | 20.2 / 9.3 · 11.4 / 15.8 | 11 kB | < 500 | **통과** |
  | 활성 2,500 (P101 — M) | `listTasks` size 20 · size 100 | 20+200 | 9.4 · 12.8 | 13.6 / 17.7 · 15.4 / 15.5 | 21.7 / 22.4 · 22.5 / 22.8 | 33 · 163 kB | < 500 | **통과** |
  | 〃 | `listTasks` 상태 분류 2 + 우선순위 2 + `sort=priority,desc&dueDate,asc` size 100 | 20+200 | 13.2 | 17.3 / 21.1 | 29.8 / 37.8 | 168 kB (350건) | < 500 | **통과** |
  | 〃 | `listTasks q=회의` · `q=없는검색어` (Q3b — 일치 없음은 활성 전부를 훑는다) | 20+200 | 8.6 · 6.2 | 11.9 / 11.0 · 18.2 / 9.4 | 27.2 / 27.6 · 34.4 / 13.4 | 34 kB (308건) · 64 B | < 500 | **통과** |
  | 활성 2,000 (P102 — B) | `getBoard` · `getTimeline` | 20+200 | 25.7 · 40.1 | 64.5 / 43.4 · 105.4 / 57.3 | 105.0 / 64.2 · 181.8 / 79.8 | 1.88 · 2.06 MB | < 1,000 | **통과** (열 678/412/813/97 · 간선 670 · 경고 257) |
  | 활성 2,500 (P101 — M) | `getBoard` (Q13 기본 정렬) · `getTimeline` | 20+200 | 26.2 · 38.1 | 94.9 / 30.8 · 94.1 / 43.3 | 193.5 / 40.8 · 183.7 / 48.0 | 1.88 · 2.04 MB | < 1,000 | **통과** (`truncated=true` · 열 `taskCount` 835/542/969/154 = 실제 · 카드 835/542/623/0) |

  - 같은 실행 B 의 기존 클래스: `BoardTimelinePerformanceTest` 판정 p95 board 44.9 · timeline 67.5 ms (load 5.0~5.6 — Phase 5 의 28.7~48.0 보다 높지만 기준 안), `DependencyAddPerformanceTest` 3개 통과 — 회귀 없음.
  - **실행 계획** (`performance.QueryPlans` — 요청 하나 동안 서버 일반 로그로 앱이 실제로 보낸 SELECT 를 모아 같은 DB 에서 `ANALYZE`, 상세는 `build/reports/performance/RepresentativeScalePerformanceTest-plans.md`): **`tasks` 전체 훑기 (`type=ALL`) 는 한 곳** — `listProjects` 의 `Project.taskCounts` 집계 (`JdbcTaskQueryRepository.countsByProject`, 판정식 `COUNT_COLUMNS`) 가 `t.project_id IN (접근 가능 12개) AND t.archived_at IS NULL GROUP BY t.project_id` 인데 tasks 20,000행 전부 (다른 테넌트 포함) + Using temporary; Using filesort. 접근 가능한 행이 표의 24% (4,878 / 20,000) 라 옵티마이저가 덮지 않는 인덱스 + 행 조회보다 전체 훑기를 싸게 본 것이다 — 비용이 접근 범위가 아니라 **모든 테넌트의 Task 수**에 비례한다 (NFR-124 "접근 가능한 프로젝트로 먼저 제한" 의 취지). 지금 규모에서는 p95 9.8 ms 라 기준 문제는 아니다. 같은 판정식을 P7-T01 의 대시보드 (`TaskDashboardQueries` — D-081) 가 쓰므로 2단계 EXPLAIN 에서 같은 계획이면 같은 결함이다. 그 밖의 1,000행 넘는 전체 훑기: 보드·타임라인의 Task 마일스톤 조회 (milestone 의 연결 조회 — `mt.task_id IN (응답 Task 2,000개)`) 가 `milestone_tasks` 인덱스 전체 (`type=index`, 모든 테넌트의 연결 5,706행) + filesort — ID 가 `eq_range_index_dive_limit` (200) 을 넘어 통계로 비용을 매긴 결과 (D-069·D-071 과 같은 종류). 리스트 기본 정렬 page 0 (Q12) 은 D-051 의 `ix_tasks__project_id_archived_at_created_at` 을 쓰지 않는다 — 조인 순서 `workflow_statuses` (4) → `tasks` (상태 인덱스 ref 625 × 4 = 2,500행) + Using temporary; Using filesort 로 프로젝트 활성 전부를 정렬해 20행을 낸다. 제목 검색 (Q3b)·보드 기본 정렬 (Q13) 도 그 프로젝트의 활성 전부 (2,500) 를 읽어 정렬한다 (스키마 명세 §3 Q3b·Q13 실측). `getTask`·알림 목록은 PRIMARY·보조 인덱스만 (알림 개수 문장은 그 사용자의 알림 2,390행 — 사용자 단위), 마감 작업 후보 조회는 `FORCE INDEX` range + filesort (청크마다 창 전체 — P6-S-02).
  - **수정안 비교** (같은 실행 B·같은 DB·같은 값 — 앱 SQL 에 인덱스 고정만 넣은 변형, `ANALYZE` 3회 중 최소 ms): 집계 — 그대로 ALL 20,000행·4.62 ms → `FORCE INDEX (ix_tasks__project_id_archived_at_due_date)` range 4,390행 (접근 가능한 활성 행만)·임시 표·filesort 없음·3.44 ms → **V10 후보 덮는 인덱스 `ix_tasks__project_id_archived_at_status_category_due_date (project_id, archived_at, status_category, due_date)`** (결정성 확인용 DB 에만 만들어 봄 — 측정 DB 는 V1~V9 그대로) 인덱스만 4,390 항목·1.30 ms. 마일스톤 연결 — index 5,692행·0.81 ms → `FORCE INDEX (PRIMARY)` range 577행·0.70 ms. 리스트 page 0 — 2,500행·temp·filesort 3.06 ms → `FORCE INDEX (ix_tasks__project_id_archived_at_created_at)` **20행**·filesort 없음 0.04 ms. (스크래치 컨테이너의 같은 데이터 · 찬 캐시 첫 실행에서 집계 ALL 은 173.9 ms — 페이지 341개를 디스크에서 읽음.) 지금 규모에서 차이는 몇 ms 지만 전체 훑기는 표가 커지는 만큼 커지고 고정한 변형은 접근 범위만큼만 큰다.
  - **순환 판정 문턱 (D-072 재확인 — 권고만)**: 대표 그래프 (P101 간선 864·간선 있는 Task 1,363, P102 간선 670·1,074) 에서 Task 마다 후행 방향 너비 우선의 단계 수는 p50 2 · p95 4 · **최대 7** — 문턱 32 를 넘는 Task 가 **0개**라 대표 규모에서는 "전체 읽기" 가 일어나지 않는다. 실제 HTTP 순환 거부 (422, 쓰기 없음, 워밍업 3 + 20) 가장 깊은 후행 → 가장 먼 Task (깊이 6) p95 6.2 ms (B; A 28.3 ms — load 15), 깊이 3 p95 5.1~5.6 ms. **권고: 32 유지** — 바꿀 근거가 대표 규모에서는 나오지 않는다 (P5-T07 의 64 권고는 밀집 그래프의 깊이 33~63 구간 얘기이고, 그런 그래프는 Task 당 의존성 상한 100 안에서 만들 수 있지만 대표 분포에는 없다).
  - **마감 작업 1회 (P6-S-02 수정 전 기준선 — `DueReminderService.run` 직접, 같은 시각 3번)**: 청크 3 · 후보 1,241 · 첫 실행 새 알림 928 — 64.6 ms (B) / 98.3 ms (A), 두 번째·세 번째 (새 알림 0) 41.1~42.9 / 44.1~46.8 ms, SQL 9문장 (청크마다 후보 조회 1 + 삽입 1 + 개수 1). 후보 조회 계획: `ix_tasks__archived_at_status_category_due_date` range (예상 1,477행) + Using filesort — 청크마다 창 전체를 다시 읽어 `id` 로 정렬 (P6-S-02 의 모양 그대로, 이 규모에서는 Using temporary 없음).
  - **2단계**: 아래 "Phase 7 실행 결과 — 2단계" (대시보드 4 오퍼레이션 NFR-122 · 대시보드 SQL 실행 계획 · P6-S-02 수정 뒤 마감 작업 재측정 · 접근 프로젝트 수 축). 위 마감 작업·수정안 비교의 1단계 수치는 수정 전 기록이다 — 수정 뒤 값은 2단계 표.
- **Phase 7 실행 결과 — 2단계 (P7-T03, 2026-11-07 — worktree, 기준 `fbd22c5` = P7-T01 1·2단계 (D-083·D-087) 포함, 작업자 수치·잠정 — 판정 수치는 게이트에서 Queen 이 다시 잰 값, D-081)**: 환경은 1단계와 같다 (Apple M4 10코어·16 GiB·macOS 27.2, JVM 21.0.11 힙 512 MiB, Docker Desktop 29.5.2 CPU 10·7.75 GiB, MariaDB 12.3.3 buffer pool 128 MiB · `max_allowed_packet` 16 MiB · `in_predicate_conversion_threshold` 1000). 실행 2회, 둘 다 전체 `./gradlew perfTest` **19개 통과** (기존 두 클래스 8 + 대표 규모 11 — 1단계 8 에 대시보드 판정 2·접근 프로젝트 수 축 기록 1 을 더하고, 계획·수정안 비교·마감 작업 기록을 고침): **A** 17:42~17:53 KST (대표 규모 클래스 272 s) · **B** 18:01~18:12 KST (clean build 뒤 — 대표 규모 클래스 435 s). 같은 컴퓨터에서 다른 작업자의 Gradle·Testcontainers 작업이 돌아 1분 load 가 A 3.7~7.0 (측정 대부분 `[load>4]` — JVM 하나의 대기 예산 5분을 앞 두 클래스가 255 s 쓰고 대표 규모 클래스 초반 45 s 에 다 썼다) · B 3.7~5.2 (대기 300 s — 앞 두 클래스 90 s, 대표 규모 210 s). A 시작 전 1분 load 6.27 이라 4.93 으로 내려갈 때까지 1분 기다렸다.
  - **응답 검증** (모든 측정의 마지막 응답 — 틀린 응답을 잰 수치가 아니게): 기대값은 `performance.DashboardOracle` — 원시 행 (프로젝트·멤버십·Task) 을 단순한 SQL 로 읽어 Java 로 센다. 범위는 앱의 조인 + EXISTS (`VIEWER_FROM`·`ACCESSIBLE`) 와 다른 모양 (명시적 구성원 ∪ OWNER·ADMIN 워크스페이스) 의 같은 정의, 판정식은 D-015·D-026a·`TaskCounts.progress` 정의를 따로 적은 것, 정렬은 계약 `MyTaskSort`·`OverdueSort` 정의 (우선순위 랭크 NONE < … < URGENT, 날짜 없음 뒤, 마지막 키 `id` 는 마지막 정렬 키의 방향) — `id` 순서는 DB 의 `ORDER BY t.id` 순번을 쓴다 (UUID 문자열 비교를 가정하지 않는다). 확인: overview 의 `today`·`dueSoonDays` (= 설정 3)·`workspaceId`·`projectCount`·두 `TaskCounts` 8필드 = 기대값, `myTasks` 각 수 ≤ `allTasks` (D-081 한 시점) · 목록의 `totalElements`·첫 페이지 항목과 **순서** = 정렬 정의로 계산한 것·항목의 `overdue`·`dueSoon`·내 업무 항목의 담당자 = 나 · 프로젝트 대시보드의 `taskCounts`·`byStatus` (활성 상태 전부 `position → id`, 0 포함)·`byAssignee` (표시 이름 (DB 콜레이션) → `id`, 담당자 없음 마지막, 묶음마다 `TaskCounts`) = 기대값과 Σ `byStatus.count` = Σ `byAssignee.taskCounts.total` = `taskCounts.total`. 교차 확인 (같은 판정식 — D-083·D-087): 지연 목록 총수 234 = `allTasks.overdue` · 내 담당 지연 32 = `myTasks.overdue` · 마감 임박 27 = `myTasks.dueSoon` · 내 업무 934 = `myTasks.total` · 기본 (진행 전·중) 513 = `notStarted + inProgress`.

  | 시나리오 (M = `seed-user-001`, B = `seed-user-002`) | 오퍼레이션 | 회수 | p50 ms (A / B) | p95 ms (A / B) | 최대 ms (A / B) | 응답 | 기준 | 판정 |
  |---|---|---|---|---|---|---|---|---|
  | M 범위 12 (활성 4,390 · M 담당 934) | `getDashboardOverview` | 20+200 | 9.5 / 8.1 | 12.8 / 11.8 | 16.0 / 14.8 | 364 B | < 500 | **통과** |
  | M — `workspaceId`=W01 (5 프로젝트 · 3,400) | `getDashboardOverview` | 20+200 | 7.9 / 7.2 | 10.9 / 9.5 | 15.7 / 67.8 | 393 B | < 500 | **통과** |
  | M 범위 12 | `listMyTasks` SCR-05 기본 (진행 전·중 — 513건) size 20 · size 100 | 20+200 | 10.0 · 11.6 / 11.0 · 12.5 | 12.9 · 16.7 / 13.6 · 14.4 | 17.2 · 25.2 / 19.2 · 24.4 | 19 · 94 kB | < 500 | **통과** |
  | 〃 | `listMyTasks?dueSoon=true` (SCR-04 마감 임박 — 27건) | 20+200 | 5.6 / 4.4 | 9.2 / 6.2 | 13.7 / 9.4 | 19 kB | < 500 | **통과** |
  | 〃 | `listMyTasks` 범주 필터 없음 (완료·취소 포함 — 934건) size 20 · size 100 | 20+200 | 10.6 · 11.2 / 11.2 · 12.4 | 14.0 · 16.7 / 16.3 · 16.2 | 24.8 · 22.7 / 21.6 · 18.0 | 19 · 95 kB | < 500 | **통과** |
  | 〃 | `listMyTasks` 진행 전·중 + `sort=dueDate,desc` · 범주 없음 + `sort=priority,desc&sort=updatedAt,desc` size 100 | 20+200 | 9.4 · 10.5 / 10.8 · 12.4 | 16.1 · 15.5 / 14.3 · 15.2 | 26.8 · 18.3 / 57.7 · 23.7 | 19 · 96 kB | < 500 | **통과** |
  | 〃 | `listOverdueTasks` (234건) size 20 · size 100 | 20+200 | 7.0 · 8.1 / 7.8 · 9.3 | 8.9 · 11.1 / 10.6 · 12.1 | 12.3 · 16.2 / 52.9 · 13.4 | 18 · 92 kB | < 500 | **통과** |
  | 〃 | `listOverdueTasks?assigneeId=M` ("내 담당만" — 32건) | 20+200 | 7.1 / 7.3 | 10.9 / 9.7 | 12.7 / 16.8 | 19 kB | < 500 | **통과** |
  | 활성 2,500 (P101 — M) | `getProjectDashboard` | 20+200 | 8.9 / 9.9 | 11.9 / 13.0 | 14.7 / 67.3 | 2.5 kB (상태 4 · 담당자 6 + 없음) | < 500 | **통과** |
  | 대표 400 (P103 — M) | `getProjectDashboard` | 20+200 | 4.6 / 3.8 | 6.5 / 5.1 | 8.2 / 5.8 | 4.5 kB (담당자 15 + 없음) | < 500 | **통과** |
  | 활성 2,000 (P102 — B) | `getProjectDashboard` | 20+200 | 8.7 / 8.4 | 12.6 / 11.1 | 21.7 / 17.6 | 3.7 kB (담당자 11 + 없음) | < 500 | **통과** |

  - 대시보드 판정 p95 최대 16.7 ms (A) · 16.3 ms (B) — NFR-122 의 약 3%. 최대값의 50~68 ms (B) 는 한 번씩 튄 것 (p95 는 그대로 — load 4.7~5.2).
  - 같은 실행의 1단계 항목도 모두 기준 안 (NFR-122 p95 최대 25.6 ms (A — P101 필터·정렬 size 100) · 20.6 ms (B), NFR-123 p95 최대 48.3 ms (A — P102 보드) · 54.3 ms (B — P102 타임라인)) 이고 기존 두 클래스 (`BoardTimelinePerformanceTest` 5 · `DependencyAddPerformanceTest` 3) 도 통과 — 회귀 없음.
  - **실행 계획 (대시보드 — `QueryPlans` ANALYZE, 요청 12 · SELECT 67)**: `tasks` 전체 훑기 (`type=ALL`) **0** · 1,000행 넘는 전체 훑기 0 · 전역 인덱스 `ix_tasks__archived_at_status_category_due_date` 범위 (모든 테넌트의 같은 상태·날짜) **0** · 앱이 `tasks` 에 고정한 인덱스 16곳 (D-087 요약 집계·지연 목록 개수·항목, D-071·D-083 하위 Task 수) 모두 계획이 실제로 쓴다 (마일스톤 연결의 `milestone_tasks` 고정 (D-087 DEF-02) 은 아래 수정안 비교로 본다). 이 둘 (전체 훑기 없음·고정 사용) 은 이제 이 테스트의 **가드**다 (`recordsTheQueryPlansOfTheMeasuredRequests` — 어기면 빨강). 문장 모양·인덱스·행 수는 스키마 명세 §3 Q14 (요약 집계 — 범위 4,390행 + 묶음 정렬) · Q15 (지연 — 개수 1,650행, 항목 프로젝트마다 137.5행) · Q16 (내 업무 — 개수는 담당자 인덱스 513/27/934행, 항목은 범위 4,390행을 읽어 담당자로 거름) · Q17 (프로젝트 대시보드 — 그 프로젝트만, P101 2,778행·P103 360행). 요청마다 SELECT 3~6개 — 범위 조회 1 + 사용자 (오늘) 1 + 개수·항목 + 표시 재료 (하위 Task 수·마일스톤 — 행 수와 무관, E-19).
  - **수정안 비교 — 뜻을 바꿨다**: 1단계는 고정하지 않은 문장에 인덱스를 고정한 후보를 쟀는데, 그 문장들이 D-087 로 고정돼 같은 `FORCE INDEX` 를 한 번 더 넣는 비교가 됐다 (MariaDB 는 받지만 의미 없음). 이제 앱이 **이미 고정한** 문장은 힌트를 뺀 변형 (= 고정 전, 옵티마이저가 통계로 고른 계획) 과, 고정하지 않은 문장은 후보와 비교한다 (같은 DB·같은 값, ANALYZE 3회 중 최소 — A): `listProjects` 집계 고정 전 **ALL 20,000행** 4.80 ms → 고정 range 4,390행 3.94 ms (DEF-20261107-01) · 요약 집계 (`countsByAssignee`) 고정 전 **ALL 20,000행** 4.88 → 고정 4,390행 5.48 ms (묶음 정렬이 남아 시간은 비슷 — 비용이 범위에 묶인 것이 요점) · 마일스톤 연결 고정 전 인덱스 전체 5,692행 0.82 → `PRIMARY` range 577행 0.71 ms (DEF-20261107-02) · 지연 개수 고정 전 **전역 인덱스 996행 (모든 테넌트의 열린 지연)** 0.94 → 범위 1,650행 1.55 ms (읽는 행은 늘지만 보는 사람의 범위에 묶인다 — D-087) · 지연 항목 두 변형 같은 계획 (1.88~1.89 ms) · "내 담당만" 개수 고정 전 담당자 인덱스 32행 0.08 → 범위 1,650행 1.37 ms (D-087 이 받아들인 대가) · 고정하지 않은 내 업무 개수에 프로젝트 인덱스를 넣으면 진행 전·중 513 → 4,390행 (0.55 → 3.18 ms)·임박 27 → 209행 (0.05 → 0.26 ms) — 내 업무를 고정하지 않는 D-087 의 판단과 맞다 · Q12 리스트 page 0 은 그대로 Phase 8 후보 (2,500행 + 정렬 3.33 → 20행 0.05 ms).
  - **V10 후보** (`ix_tasks__project_id_archived_at_status_category_due_date` — 결정성 확인용 DB 에만 만들고 지움, D-087 보류의 재료): 앱 문장이 이미 기존 인덱스로 고정돼 인덱스를 더해도 계획이 그대로다 → 고정 힌트를 후보로 **바꾼** 변형을 잰다 (A): `listProjects` 집계 4.38 → 1.34 ms (인덱스만 4,390 항목) · 요약 집계 5.60 → 5.23 ms (담당자 묶음 정렬이 지배 — 이득 거의 없음) · 지연 개수 1.46 → **0.06 ms** (1,650 → 234행) · 지연 항목 2.00 → 0.76 ms. 대표 규모 HTTP p95 가 수십 ms 라 보류 (D-087) 를 바꿀 근거는 아니다.
  - **마감 작업 1회 — P6-S-02 수정 전 (1단계 기준선) ↔ 수정 뒤** (`DueReminderService.run` 직접, 같은 시각 3번 — 후보 수·첫 실행 새 알림 수는 원시 행과 담당자 시간대로 따로 센 기대값과 단언):

  | 실행 | 청크 | 후보 | 새 알림 | SQL 문장 (후보 조회) | 시간 ms | 후보 조회 계획 |
  |---|---|---|---|---|---|---|
  | 1단계 — 수정 전 첫 실행 (D-084 실행 B · A) | 3 | 1,241 | 928 | 9 (3) | 64.6 · 98.3 | `ix_tasks__archived_at_status_category_due_date` range (창 전체 약 1,477행) + Using filesort — 청크마다 창 전체를 다시 읽어 정렬 |
  | 1단계 — 수정 전 2·3번째 (새 알림 0) | 3 | 1,241 | 0 | 9 (3) | 41.1~42.9 · 44.1~46.8 | 〃 |
  | **2단계 — 수정 뒤 첫 실행** (A / B) | 3 | 1,241 (= 기대값) | **928** (= 기대값 = 1단계) | **34 (28)** | 76.7 / 73.6 | 쌍마다 같은 인덱스의 한 점 (ref 42·118행) · 청크 경계 이어 읽기 range 3행 · `STRAIGHT_JOIN` p·u eq_ref · **정렬·임시 표 없음** |
  | **2단계 — 수정 뒤 2·3번째** (새 알림 0) | 3 | 1,241 | 0 | 34 (28) | 48.0~48.2 / 46.5~55.4 | 〃 |

  - 해석: 만드는 알림 집합은 같다 (후보 1,241·새 알림 928 — 1단계와 같고 기대값과 같음). 문장은 9 → 34 (후보 조회 3 → 28 = (카테고리, 마감일) 쌍 2 × 13일 + 청크 경계에서 이어 읽기 2, 나머지 6 = 청크마다 삽입·개수) 이고 이 규모에서는 왕복이 늘어 첫 실행이 약 9~12 ms 느리다 (76.7 · 73.6 ↔ 64.6 ms) — D-087 의 예측 (교차점 N ≈ 1만, 15분 주기라 수용) 과 같은 방향. 청크마다 창 전체를 다시 정렬하던 것 (P6-S-02) 은 계획에서 사라졌다.
  - **접근 프로젝트 수 축 (P7-S-04 — D-086, 기록·판정 아님)**: 피해자 V = `seed-user-003` (W01 OWNER — 암묵 MANAGER, 시드 범위 11 프로젝트·활성 Task 6,372·V 담당 458), 내부자 = `seed-user-006` (W01 MEMBER) 이 빈 프로젝트를 만든 상태 — `performance.AccessAxisFixture` 가 측정 DB 에 **시드 뒤** 더한다 (앱의 생성 연쇄 모양: 프로젝트·설정·만든 사람 MANAGER·기본 상태 4종, 시퀀스 엔진 번호로 결정적 UUIDv7 모양 ID — 시드 파일·결정성 검사합은 그대로, 그래서 클래스의 마지막 측정), V 의 접근 프로젝트 총수 1,000·5,000·10,000. 축은 기록이라 워밍업 10 + 순차 100 (10,000 에서 요청 하나가 수백 ms). 응답은 기대값과 맞춘다 (새 프로젝트는 비어 있어 수는 그대로 — `projectCount`·`listProjects.totalElements` 만 는다). 10,000 까지 다 쟀다 (적재는 크기마다 0.1~0.2 s).

  | V 접근 프로젝트 | `getDashboardOverview` | `listMyTasks` 기본 (진행 전·중) | `listMyTasks?dueSoon=true` | `listOverdueTasks` | `listProjects` size 20 (SCR-04 카드) | 대조 — `getProjectDashboard` P101 | 구경꾼 M (W01 MEMBER) `getDashboardOverview` |
  |---|---|---|---|---|---|---|---|
  | (참고) M 범위 12 — 위 판정 표 | 9.5 / 12.8 | 10.0 / 12.9 | 5.6 / 9.2 | 7.0 / 8.9 | (M `listProjects` 9.5 / 12.6) | 8.9 / 11.9 | — |
  | 1,000 (p50 / p95 ms — A · B) | 12.8 / 14.8 · 14.3 / 16.6 | 15.5 / 19.9 · 19.7 / 22.3 | 13.9 / 16.8 · 17.6 / 19.5 | 15.6 / 18.5 · 18.2 / 20.1 | 13.5 / 18.7 · 13.5 / 15.4 | 9.1 / 11.3 · 9.7 / 11.0 | 9.2 / 10.2 · 7.6 / 9.4 |
  | 5,000 | 26.3 / 37.6 · 29.4 / 33.3 | 86.7 / 107.8 · 76.0 / 84.0 | 69.3 / 87.8 · 69.9 / 79.8 | 51.5 / 59.2 · 58.5 / 64.7 | 23.1 / 29.2 · 22.1 / 23.6 | 10.1 / 14.5 · 9.2 / 10.0 | 11.4 / 17.6 · 10.6 / 13.0 |
  | 10,000 | 37.8 / 42.4 · 46.4 / 52.7 | **190.7 / 242.2 · 177.8 / 213.5** | **167.1 / 233.3 · 145.5 / 172.5** | 104.5 / 130.7 · 100.8 / 115.9 | 33.6 / 36.4 · 34.2 / 38.8 | 8.6 / 11.4 · 8.8 / 11.6 | 12.2 / 13.4 · 12.9 / 14.5 |

  - **비용이 어디서 오나** (크기마다 앱이 보낸 문장을 같은 DB 에 JDBC 로 직접 — ANALYZE 실행 시간 · EXPLAIN 왕복 = 해석 + 최적화 · 실행 왕복, 3회 중 최소, A): 10,000 에서 범위 `IN` 문장은 약 400 KB (원소 하나 약 40자 — M 의 범위 12 는 `IN` 목록이 약 0.5 KB, `max_allowed_packet` 16 MiB 의 2.4% → 약 42만 개에서 넘친다, P7-S-04 의 43만과 맞다). 계획은 크기와 무관하게 같은 range 다 (`IN` → 서브쿼리 변환 없음). **실행은 작다**: ANALYZE 실행 시간이 요약 집계 10.3 · 지연 개수 4.6 · 지연 항목 4.7 · 내 업무 개수 0.4 · 항목 0.45 ms. **해석·범위 최적화가 비용이다**: EXPLAIN 왕복이 요약 집계 14.9 · 지연 개수 28.4 · 지연 항목 48.4 · 내 업무 개수 48.5 · 내 업무 항목 **102.5** · 임박 개수 44.6 ms (1,000 에서는 1.2~6.6 ms; B 도 같은 모양 — 10,000 에서 실행 ≤ 9.0 ms, EXPLAIN 왕복 11.0~87.3 ms) — 원소 수에 비례한다. 같은 원소 수에서 고정한 문장 (지연·요약 — 범위를 볼 인덱스가 하나) 이 고정하지 않은 내 업무 (`project_id` 로 시작하는 인덱스 8개와 담당자 인덱스가 후보) 의 약 절반이다 (개수 28.4 ↔ 48.5 ms, 항목 48.4 ↔ 102.5 ms — 후보 인덱스 수가 원인이라는 것은 이 비교에서 나온 추정). HTTP 시간 ≈ 그 요청의 큰 문장들의 실행 왕복 합 (대부분 해석·최적화) + 범위 조회 (10,000 에서 실행 왕복 5.0 ms) + 앱의 자리표시자 바인딩 (예: 내 업무 기본 52.7 + 100.1 + 5.0 ≈ 158 ↔ p50 190.7 ms, 지연 37.9 + 54.2 + 5.0 ≈ 97 ↔ 104.5 ms). 1,000 에서 지연 항목은 범위가 `projects` 표의 대부분이라 계획이 `projects` ALL 1,139행 → t ref 로 뒤집혔다 (5,000·10,000 은 t range 먼저) — 작은 표라 비용은 작다.
  - **구경꾼도 느려진다 (새로 본 것)**: 같은 워크스페이스의 MEMBER (M — 접근은 12 그대로) 의 요약도 p50 9.2 → 12.2 ms (A) · 7.6 → 12.9 ms (B) (1,000 → 10,000). 범위 조회 (`VIEWER_FROM` + `ACCESSIBLE`) 가 내 워크스페이스의 프로젝트를 **전부** 읽어 (10,000 에서 3,335행 × 워크스페이스 3) 프로젝트마다 EXISTS 로 내 구성원 여부를 본다 — 실행 왕복 0.5 → 4.2 ms. 비용이 "내가 볼 수 있는 수" 가 아니라 "내 워크스페이스의 프로젝트 수" 에 비례한다 (`listProjects`·접근 판정이 같은 조각을 쓴다).
  - **해석·권고 (판정 아님 — Phase 8 배치는 D-086)**: 대표 규모와 1,000 개까지는 NFR-122 여유가 크다 (p95 ≤ 20 ms). 10,000 에서도 p95 ≤ 242 ms (A) · 214 ms (B) 로 500 ms 안이지만 선형이고 상한이 없다 (P7-T05 는 MockMvc 로 5,000 에서 overdue p50 138 ms·5만에서 1.07 s 를 쟀다 — 지연 목록 고정 (D-087) 전이다. 지금 5,000 은 51.5 ms). ① 범위를 SQL 조인으로 옮기면 (D-086 ①) 문장 길이·해석·최적화 비용이 원소 수와 무관해진다 — 이 축의 비용 대부분 (EXPLAIN 왕복) 이 없어진다. ② 그 전의 값싼 완화로 내 업무 두 문장도 인덱스를 고정하면 최적화가 따지는 인덱스가 줄어 같은 원소 수에서 지연 목록 수준으로 내려간다 (측정한 것은 지연 쪽 — 내 업무 고정은 D-087 이 필터 조합 때문에 받지 않았으므로 재지 않은 가설). ③ `ACCESSIBLE` 을 합집합 (명시적 구성원 = `ix_project_members__user_id`, OWNER·ADMIN = 그 워크스페이스의 프로젝트) 으로 쓰면 MEMBER 의 범위 조회가 자기 구성원 수에 묶인다 (구경꾼 문제). ④ 워크스페이스당 프로젝트 상한·생성 레이트 리밋은 그대로 Phase 8 (D-086). 인덱스 변경은 필요 없다 (실행은 이미 작다).
  - **발견 (결함 아님 · LOW — 기록)**: (1) `getProjectDashboard` 가 같은 요청 안에서 활성 상태 목록 (workflow `list` — 상태별 Task 수 포함) 을 읽으며 상태별 Task 수를 한 번 더 센다 (`activeTaskCountsByStatus` — P101 2,500행 커버링, 약 1 ms) — 대시보드는 그 값을 쓰지 않고 자기 집계 문장으로 다시 센다. 같은 스냅샷이라 값은 맞다. Phase 8 정리 후보 (workflow 에 수 없는 목록 — backend). (2) 내 업무 항목 문장은 개수 문장 (담당자 인덱스 513행) 과 달리 범위 4,390행을 읽고 담당자로 거른다 — 범위 안이고 p95 ≤ 17 ms 라 결함 아님 (Q16). (3) 위 구경꾼 비용.
  - **가드 깨뜨려 보기 (1회)**: 11-07 17:54 — 대시보드 판정 (`nfr122DashboardSummaryAndTaskListsStayUnder500msAtP95`) 의 기준을 500 → 1 ms 로 → 그 메서드만 실행 → **빨강** (`Multiple Failures (12 failures)` — 12 측정 모두 `p95 (ms)` 가 1 보다 큼, 예: overview 12.07 ms) → `git checkout` 으로 원복 → `git diff`·`git status` 비어 있음, `GUARD-BREAK` 표시 0.
- **Phase 8 실행 결과 — 1단계 (P8-T09, 2026-11-08 — worktree, 기준 `7cc1c5e` = P8-T08 ①②③·P8-FIX-B3 포함, 작업자 수치·잠정 — 판정 수치는 게이트에서 Queen 이 다시 잰 값, D-081)**: 환경은 Phase 7 과 같다 (Apple M4 10코어·16 GiB·macOS 27.2, JVM 21.0.11 힙 512 MiB, Docker Desktop 29.5.2 CPU 10·7.75 GiB, MariaDB 12.3.3 buffer pool 128 MiB). 실행 3회 — 실행 1 (18:46~18:53 KST, 시작 1분 load 5.04) 은 20/21: V10 기록의 확인 문구가 상태 변경 응답의 없는 경로 (`$.statusCategory` — 실제 `$.status.category`) 를 읽어 빨강 (테스트 코드 결함 — 고쳤다, 단언은 그대로). **A** 18:54~19:05 KST (시작 load 3.31·다른 테스트 워커 0, 측정 중 1분 load 3.0~4.3, 11m 35s) · **B** 19:08~19:19 KST (시작 5.40·다른 테스트 워커 0, 측정 중 3.3~4.2 — 단 P103 `listTasks` 앞 세 측정은 다른 작업 부하로 60 s 대기 뒤에도 5.6~8.3 `[load>4]`, 11m 03s). A·B 모두 전체 `./gradlew perfTest` **21개 통과** (`BoardTimelinePerformanceTest` 5 · `DependencyAddPerformanceTest` 3 · 대표 규모 13 = Phase 7 의 11 + V10 기록 1 + 토큰 상한 기록 1), 실패 0·건너뜀 0. 상세 `build/reports/performance/RepresentativeScalePerformanceTest{,-plans}.md`.
  - **P8-T08 뒤로 맞춤 (단언·계획 가드는 약하게 하지 않았다)**: 마감 작업은 P8-T08 ② 카테고리별 `(due_date, id)` 키셋 — 후보 조회 문장 = 꽉 찬 청크 수 + 2 (창의 날짜 수와 무관 — 단언), 이어 읽기 문장에 (마감일, id) 자리 값이 들어갔는지 (단언), 후보 문장 **전부** 정렬·임시 표 없음 + 고정 인덱스 사용 (기록 → 가드). D-087 쌍 키셋 34 (28) 은 기록값 행. Q12 는 P8-T08 ① 로 고정됐으므로 수정안 비교가 "고정 ↔ 힌트 뺌" 이고 고정이 빠지면 빨강, 1단계 요청 계획에 "고정한 인덱스를 계획이 쓴다" 가드를 더했다 (요청 13·SELECT 94 — 고정 14곳 모두 사용, 리스트 기본 정렬 3 요청 모두 Q12 고정). 대시보드 가드 (요청 12·SELECT 65 — 전체 훑기 0·전역 인덱스 범위 0·고정 16곳 모두 사용) 그대로.
  - **판정 (A / B)**: NFR-122 p95 최대 27.9 ms (A — P103 size 100) / 16.9 ms (B — P101 필터·정렬) · NFR-123 p95 최대 51.7 / 41.7 ms (P101 타임라인) — 모두 통과, Phase 7 과 같은 수준.
  - **P101 마지막 페이지 (D-098 → P8-T09 — Q12 고정의 가장 큰 OFFSET, NFR-122 판정에 더함)**: size 20 page 124 (OFFSET 2,480) p50 10.1 / 8.7 · p95 **12.5 / 11.4 ms** · size 100 page 24 (OFFSET 2,400) p50 13.8 / 12.3 · p95 **17.8 / 14.7 ms** — 통과, 항목 = 기본 정렬 (`createdAt` desc → `id` desc) 기대 순서의 그 구간 (앱 SQL 을 다시 쓰지 않는 Java 정렬 — 단언). 계획 (ANALYZE, A / B): 고정은 인덱스 역방향으로 OFFSET + LIMIT = 2,500행을 읽고 정렬 없음 3.11 / 2.98 ms (size 100 3.13 / 3.11) ↔ 힌트를 빼면 상태 인덱스 625행 × 4 + filesort·임시 표 3.34 / 3.22 ms — 마지막 페이지에서도 고정이 손해가 아니다 (page 0 은 20행 0.04 ↔ 3.12 / 3.05 ms).
  - **마감 작업 (P8-T08 ②)**: 후보 1,241 · 첫 실행 새 알림 928 (= 기대값 = 1단계) · SQL **10문장 (후보 조회 4 = 꽉 찬 청크 2 + 2)** — D-087 쌍 키셋 34 (28) 에서 줄었다. 시간 첫 실행 94.3 / 67.8 ms · 2·3번째 53.5·52.6 / 39.1·39.7 ms (한 번씩 재는 값이라 흔들린다 — B 는 D-087 쌍 키셋의 76.7·48.0 보다 빠르다).
  - **V10 후보 — 쓰기 비용·읽기 영향** (`ix_tasks__project_id_archived_at_status_category_due_date (project_id, archived_at, status_category, due_date)` — `performance.CoveringIndexCandidate` 가 **측정 DB `taskflow_representative` 에서만** 만들고 지운다, 마이그레이션 없음): 접근 프로젝트 수 축 뒤 (Order 12) 같은 요청을 **A 없음 → B 있음 → A′ 없음** 세 단계로 잰다 — 단계 안의 쓰기는 되돌려 단계마다 읽는 데이터가 같고 (응답 = A — 단언), 추정 = B − (A + A′)/2 가 단계 사이의 흐름을 지우며 |A − A′| 가 잡음의 크기다. 쓰기 HTTP 는 측정 사용자 M, 워밍업 20 + 순차 200 (생성은 P103 — 만든 것은 바로 보관, 나머지는 활성 2,500 P101). 요청 하나의 문장 수는 서버 일반 로그 전체로 센다 (`QueryPlans.captureAll` — 단계마다 같다, 단언).

  | 쓰기 (HTTP) | 요청 하나의 문장 (A·B·A′ 같음) | p95 ms A / B / A′ — 실행 A · 실행 B | p95 추정 (실행 A · B) | \|A − A′\| p95 (A · B) |
  |---|---|---|---|---|
  | `createTask` (P103 — 제목 + 마감일) | SELECT 13 · INSERT 2 · 그 밖 9 | 7.94 / 6.62 / 7.38 · 6.41 / 5.14 / 5.32 | −1.04 · −0.73 | 0.6 · 1.1 |
  | `updateTask` `dueDate` +1일 (인덱스 열) | SELECT 14 · INSERT 1 · UPDATE 1 · 그 밖 9 | 6.73 / 6.03 / 6.84 · 5.71 / 4.87 / 5.29 | −0.76 · −0.63 | 0.1 · 0.4 |
  | `changeTaskStatus` 진행 전 ↔ 진행 중 (`status_category`) | SELECT 20 · INSERT 1 · UPDATE 1 · 그 밖 9 | 7.83 / 7.83 / 7.50 · 6.00 / 5.42 / 5.75 | +0.17 · −0.46 | 0.3 · 0.3 |
  | `archiveTask` 부모 + 하위 연쇄 (매번 복원 뒤 — 문장 셈은 하위 1개) | SELECT 15 · INSERT 3 · UPDATE 2 · 그 밖 9 | 7.73 / 8.35 / 7.71 · 7.19 / 5.30 / 6.91 | +0.63 · −1.76 | 0.0 · 0.3 |

  | 쓰기의 서버 쪽 몫 (JDBC 묶음 문장 — P101 활성 행, 트랜잭션 안에서 실행 후 ROLLBACK, 5회 중앙값) | 행 | ms A / B / A′ (실행 A) | 추정 ms (A · B) | 행당 µs 추정 (A · B) |
  |---|---|---|---|---|
  | 생성 — 활성 행 복사 `INSERT … SELECT` (새 `UUID_v7()` — 보조 인덱스마다 한 항목) | 2,500 | 37.1 / 44.4 / 38.2 | +6.67 · +2.04 | +2.7 · +0.8 |
  | 수정 — `due_date` +1일 | 2,162 | 16.7 / 22.0 / 17.2 | +5.07 · +2.25 | +2.3 · +1.0 |
  | 상태 — 진행 전 ↔ 진행 중 (`status_id`·`status_category`, 복합 FK 확인) | 1,377 | 13.6 / 17.3 / 13.8 | +3.56 · +1.50 | +2.6 · +1.1 |
  | 보관 — `archived_at` 설정 | 2,500 | 36.2 / 45.6 / 36.6 | +9.19 · +2.20 | +3.7 · +0.9 |

  - 읽기 — 앱 그대로 (고정하지 않은 문장이 V10 을 고르는가 — 단계마다 `ANALYZE TABLE` 뒤 계획): B 에서 V10 을 고른 문장은 **1개** — `listTasks` P101 필터 (상태 분류 2 + 우선순위 2) 의 개수 문장 (range 1,377행 — A 는 하위 Task 인덱스 2,778행), p95 추정 −2.00 / −0.66 ms. 나머지 (내 업무 기본·임박, 프로젝트 대시보드, 보드, 대조 — 고정한 지연 목록) 는 계획이 같고 응답 = A, p95 추정 −5.43 ~ +3.49 ms 로 잡음 (|A − A′| 최대 7.6 ms — 보드 1.9 MB) 안. B 에서도 고정한 인덱스를 계획이 쓰고 `tasks` 전체 훑기가 없다 (단언).
  - 읽기 — 고정 힌트를 V10 으로 **바꾼** 변형 (결정성 확인용 DB, D-087 수치 재확인 — ANALYZE 3회 중 최소, A / B): `listProjects` 집계 3.90 / 3.70 → **1.36 / 1.29 ms** · 요약 집계 5.03 / 4.34 → 4.84 / 4.26 ms (담당자 묶음 정렬이 지배) · 지연 개수 1.42 / 1.05 → **0.07 / 0.06 ms** (1,650 → 234행) · 지연 항목 1.89 / 1.75 → 0.78 / 0.68 ms — D-087 (4.38 → 1.34 · 5.60 → 5.23 · 1.46 → 0.06 · 2.00 → 0.76) 과 같다. 이 이득은 앱 힌트를 바꿔야 (backend) 생긴다.
  - 크기·DDL: 97 페이지 = 1.52 MiB (다른 보조 인덱스 12개 합 26.1 MiB 의 약 6%) · `CREATE INDEX` 37 / 31 ms · `DROP INDEX` 17 / 12 ms (tasks 약 20,200행).
  - **V10 권고 (판정 아님 — Queen 결정 자료)**: **지금은 채택하지 않는다 (D-087 보류 유지, 3단계 진행하지 않음)**. 쓰기 비용은 작다 — 요청 하나의 HTTP 에서는 잡음 (±2 ms) 아래라 보이지 않고 문장 수도 같으며, 서버 쪽 몫은 바뀌는 행마다 +0.8 ~ 3.7 µs (묶음 문장 시간의 +6 ~ 30%) 다. 그러나 읽기 이득도 작다 — 앱 그대로면 V10 을 쓰는 문장이 하나 (−0.7 ~ −2 ms) 이고, 큰 이득 (지연 개수 1.4 → 0.07 ms 등) 은 고정 힌트를 V10 으로 바꾸는 backend 변경이 있어야 생기는데 그 요청들의 p95 가 8 ~ 17 ms 라 NFR-122 (500 ms) 에 비해 의미가 없다. 대시보드 규모 위험 (접근 프로젝트 수 축) 의 비용은 실행이 아니라 해석·최적화라 (Phase 7 2단계) 인덱스로 줄지 않는다 — D-086 ① (범위를 조인으로) 이 먼저다. 다시 볼 조건: 2단계 재측정 (T01·T03·T08 병합 뒤) 이나 더 큰 범위 (보는 사람 범위의 활성 Task 수만 건) 에서 지연·요약 문장의 실행 시간이 p95 의 의미 있는 몫이 될 때 — 그때 V10 + 힌트 교체를 한 묶음 (database-engineer + backend) 으로.
  - **토큰 상한 근처 트리 값의 보존량 (P8-FIX-B3 리뷰 R5 → P8-T09, 측정만 — 상한 결정은 P8-T21·Queen)**: TEXT 사용자 정의 필드 값 (`customFieldValues[].value` — 앱이 `JsonNode` 트리로 받는다) 에 토큰 수 n 의 트리를 넣은 Task 수정 본문을 앱의 `JsonMapper` (같은 읽기 상한·역직렬화기) 로 요청 DTO (`TaskRequests.UpdateTaskRequest`) 로 읽어 할당 (그 스레드, 5회 중 최소)·보존 (8개를 붙잡은 GC 뒤 차이 ÷ 8) 을 재고 (`performance.TokenLimitRetention`), 같은 본문을 실제 HTTP PATCH 로 보낸다 (TEXT 에 트리라 400 `VALIDATION_FAILED` — 트리는 거부 전에 다 만들어진다, 데이터는 그대로 — 단언). 문서 토큰 = 상한 100,000 (봉투 포함) 과 낮춘 상한 후보 20,000. 할당·보존은 A·B 가 같다 (결정적):

  | 값 트리의 모양 (토큰 100,000 · 20,000) | 본문 B | 읽기 할당 MB | 요청 DTO 보존 MB | HTTP ms 중앙값 (A) |
  |---|---|---|---|---|
  | 정수 배열 `[100000, 100001, …]` | 700,003 · 140,003 | 4.19 · 0.83 | 2.03 · 0.40 | 7.1 · 4.7 |
  | 짧은 문자열 배열 (6자) | 899,971 · 179,971 | 8.99 · 1.79 | 6.81 · 1.36 | 8.5 · 4.5 |
  | 긴 문자열 배열 (17자 — 문서 2 MiB 에 맞춘 최대) | 1,999,795 · 399,795 | 10.59 · 2.11 | **8.43** · 1.68 | 9.4 · 4.5 |
  | 빈 객체 배열 `[{}, …]` | 150,091 · 30,091 | 7.32 · 1.46 | 5.89 · 1.18 | 6.1 · 3.2 |
  | 한 속성 객체 배열 `[{"a":100000}, …]` | 325,063 · 65,063 | 6.97 · 1.39 | 6.34 · 1.26 | 6.5 · 4.0 |
  | 빈 배열의 배열 `[[], …]` | 150,091 · 30,091 | 6.52 · 1.30 | 2.68 · 0.54 | 7.5 · 4.2 |
  | 넓은 객체 (속성 이름이 모두 다름) | 849,979 · 169,979 | 12.36 · 2.66 | 6.25 · 1.11 | 12.3 · 6.4 |

  - 대조: 상한 + 1 토큰 → 400 `MALFORMED_REQUEST` (상한이 이 컨텍스트에서 켜져 있다 — 단언), 기준 (값 `[]`) 은 400 `VALIDATION_FAILED` 2.8 ms.
  - 해석: 상한 100,000 에서 요청 하나가 붙잡는 힙은 최대 **8.4 MB** (R5 의 "몇 MB" 추정과 맞다 — 본문 바이트의 약 4배) 이고, 20,000 이면 최대 1.7 MB. 이 테스트 JVM (최대 힙 512 MiB, GC 뒤 사용 51 ~ 74 MiB) 에서 남은 힙을 채우는 동시 요청 수는 약 54 ~ 57 — Tomcat 요청 스레드 상한 200 × 8.4 MB = 1.69 GB 라 **로그인한 사용자가 최대 크기 요청을 동시에 60개쯤 보내면 이론상 힙이 찬다** (20,000 이면 200 × 1.7 MB = 336 MB). 실제로 동시 16 (같은 세션) 은 모두 400 · 78 / 58 ms · GC 6 / 2회 (28 / 16 ms) · Old 최대 218 / 206 MiB — 문제 없음. 운영 JVM 힙은 이 측정 밖이다 (deploy 설정). 상한을 낮출지 (리뷰 권고 20,000)·동시 수 제한은 P8-T21·Queen 결정 재료.
  - **발견 (결함 아님 — 기록)**: (1) 실행 1 의 빨강은 테스트 코드 (응답 경로) — 고쳤다. (2) 고정하지 않은 문장의 계획이 쓰기 + `ANALYZE` 뒤 통계로 바뀐다 (실행 A: `getProjectDashboard` #5 가 단계 A 에서 하위 Task 인덱스 2,778행 → B·A′ 에서 마감일 인덱스 2,500행 — A′ 에는 V10 이 없으니 V10 과 무관) — 응답·판정은 같다. (3) V10 단계의 생성 측정이 P103 에 Task 663개 (보관 — 읽기 범위 밖) 를 측정 DB 에만 더한다.
- **Phase 8 실행 결과 — 2단계 (P8-T09, 2026-11-19 — worktree, 기준 `9bd3ee9` = Phase 8 16차 main (P8-T01 압축·P8-T08 ①②③·P8-T21 토큰 상한 20,000·엄격 JSON·P8-T02 쓰기 한도·워크스페이스 용량, P8-T03 은 D-110 으로 닫힘) + 이 카드의 테스트 코드 `a55da17`, 작업자 수치·잠정 — 판정 수치는 게이트 전에 Queen 이 조용한 창에서 다시 잰 값, D-081)**: 환경은 1단계와 같다 (Apple M4 10코어·16 GiB·macOS 27.2, JVM 21.0.11 힙 512 MiB, Docker Desktop 29.5.2 CPU 10·7.75 GiB, MariaDB 12.3.3 buffer pool 128 MiB). 측정 창 표지 (`MEASURING` — 같은 물결의 P8-T20 2단계·P8-FIX-B11 은 그동안 쉰다) 08:06 ~ 08:51 KST, 창이 열린 조건 = 팩토리 스위트 사용 0·다른 Gradle 테스트 실행기 0 (유휴 컴파일러 데몬 2 는 셈하지 않음)·1분 load < 6. 실행 2회, 둘 다 전체 `./gradlew perfTest` **25개 통과** (`BoardTimelinePerformanceTest` 5 · `DependencyAddPerformanceTest` 3 · 대표 규모 13 · `ResponseCompressionPerformanceTest` 2 (P8-T01) · `AttachmentWorkspaceUsagePerformanceTest` 2 (P8-T02)), 실패 0·건너뜀 0: **A** 08:21 ~ 08:36 (14m 38s, 시작 1분 load 3.57, 측정 중 3.9 ~ 6.3 — 단 08:32 ~ 08:35 는 9.8 ~ 17.5: 표지가 있는 동안 다른 테스트 실행기 하나가 30 초 표본 두 번에 보였다 — 표지를 모르는 실행, 어느 세션인지 모름) · **B** 08:38 ~ 08:52 (13m 41s, A 뒤 1분 load 가 6 아래로 내려갈 때까지 2분 기다려 시작 5.79, 측정 중 4.2 ~ 7.5). 대표 규모 판정 측정은 모두 `[load>4]` (A 5.4 ~ 6.5 · B 5.2 ~ 6.4) — 1단계 (3.0 ~ 4.3) 보다 시끄럽다. 상세 `build/reports/performance/*.md`·`attachment-workspace-usage{,-50k}.txt`.
  - **이 카드의 테스트 코드 (1단계 리뷰 R1 ~ R3·D-102)**: R1 — size 100 마지막 페이지도 Q12 고정을 단언 (가드: size 100 만 고정을 빼는 임시 main 변경 → 이 단언으로 빨강, 되돌린 뒤 shasum 같음) · R2 — V10 기록의 쓰기 되돌리기를 `finally` 에서도 한 번 더 (조건부·멱등이라 성공 경로에서는 읽기만, 실패는 모아 보고서 메모로 — 성공 경로에서 비었는지 단언, A·B 모두 0) · R3 (일반 로그를 요청 스레드로 거르기) — **필요 없음**: A·B 모두 V10 단계마다 요청 하나의 문장 수가 같았다 (소프트 단언 녹색) · D-102 — 토큰 보존량 표는 설정된 상한 (`MAX_TOKENS` 리플렉션 = 20,000) 한 열만 잰다 (1단계의 둘째 열 "낮춘 후보 20,000" 은 P8-T21 ⑦ 로 첫 열과 같아져 뺐다 — 100,000 토큰 문서는 앱의 매퍼가 더는 읽지 않으므로 그 값은 1단계 기록).
  - **판정 (A / B)**: NFR-122 대표 규모 30 측정 p95 최대 **24.1 ms** (A — P101 필터·정렬 size 100 과 P101 `q=회의`) / **21.2 ms** (B — P101 필터·정렬) · NFR-123 p95 최대 **65.8 / 68.2 ms** (`BoardTimelinePerformanceTest` 대표 2,000 타임라인 — 대표 규모 클래스 안에서는 59.2 (A — P101 타임라인) / 59.7 ms (B — P102 타임라인)) — **모두 통과, 미달 0**. 이 수치는 **압축하지 않은 응답**이다: 대표 규모 요청 (`HttpBrowser` — JDK `HttpClient`) 은 `Accept-Encoding` 을 보내지 않고 (코드 읽기 — 그 헤더를 붙이는 곳이 없고 JDK 클라이언트는 스스로 붙이지 않는다), Tomcat 은 `Accept-Encoding: gzip` 일 때만 압축한다 (D-106 ①). 압축한 값은 아래 압축 표.

  | 묶음 (M = `seed-user-001`, B = `seed-user-002`) | 오퍼레이션 | p95 ms A / B |
  |---|---|---|
  | NFR-122 대표 400 (P103 — M) | `listTasks` size 20 · size 100 · 상태 분류 2 + 담당자 + `dueDate,asc` size 100 · `q=회의` | 14.9 · 18.7 · 16.1 · 10.9 / 13.1 · 16.9 · 15.6 · 11.4 |
  | NFR-122 M | `getTask` (서로 다른 220개) · `listProjects` (12) · `listNotifications` · `unreadOnly=true` | 8.9 · 15.2 · 9.2 · 9.5 / 8.8 · 14.3 · 9.5 · 8.6 |
  | NFR-122 활성 2,500 (P101 — M) | `listTasks` size 20 · size 100 · 마지막 페이지 size 20 p124 · size 100 p24 (Q12 고정) | 10.4 · 14.4 · 15.4 · 19.2 / 10.7 · 15.5 · 14.3 · 20.2 |
  | 〃 | 상태 분류 2 + 우선순위 2 + `priority,desc&dueDate,asc` size 100 · `q=회의` · `q=없는검색어` | 24.1 · 24.1 · 12.9 / 21.2 · 15.5 · 13.6 |
  | NFR-122 M 범위 12 | `getDashboardOverview` · `workspaceId=W01` | 14.3 · 13.4 / 11.4 · 12.0 |
  | 〃 | `listMyTasks` 기본 size 20 · 100 · `dueSoon=true` · 범주 없음 size 20 · 100 · `dueDate,desc` size 20 · `priority,desc&updatedAt,desc` size 100 | 19.7 · 16.2 · 9.6 · 18.9 · 17.0 · 14.2 · 17.4 / 16.6 · 16.1 · 9.1 · 14.7 · 16.6 · 13.9 · 16.2 |
  | 〃 | `listOverdueTasks` size 20 · size 100 · `assigneeId=M` | 16.9 · 14.0 · 14.2 / 13.1 · 13.8 · 11.3 |
  | NFR-122 프로젝트 대시보드 | `getProjectDashboard` P101 (M) · P103 (M) · P102 (B) | 14.0 · 7.8 · 13.2 / 11.6 · 7.5 · 11.3 |
  | NFR-123 대표 규모 | `getBoard` · `getTimeline` P102 (B, 활성 2,000) · P101 (M, 활성 2,500 — Q13) | 49.0 · 54.9 · 37.9 · 59.2 / 47.6 · 59.7 · 36.1 · 45.6 |
  | NFR-123 `BoardTimelinePerformanceTest` | 대표 2,000 `getBoard` · `getTimeline` | 50.8 · 65.8 / 65.6 · 68.2 |

  - **Phase 7·1단계와 비교**: 1단계 (A / B) NFR-122 p95 최대 27.9 / 16.9 · NFR-123 (대표 규모 클래스) 51.7 / 41.7 ms, P101 마지막 페이지 size 20 12.5 / 11.4 → 15.4 / 14.3 · size 100 17.8 / 14.7 → 19.2 / 20.2 ms · Phase 7 2단계 대시보드 p95 최대 16.7 / 16.3 → 19.7 / 16.6 ms · Phase 8 4차 Queen 재측정 (D-099, 조용한 창) NFR-122 ≤ 16.1 · NFR-123 ≤ 37.4 ms. 몇 ms 높지만 load 가 1~2 높고, 계획은 같다 (가드 녹색 — 1단계 요청 13·SELECT 94 의 고정 14곳·리스트 기본 정렬 3 요청 모두 Q12 고정 사용, 대시보드 12·SELECT 65 의 `tasks` 전체 훑기 0·전역 인덱스 범위 0·고정 16곳 모두 사용 · Q12 page 0 20행, 마지막 페이지 2,500행 정렬 없음 — size 100 ANALYZE 3.28 / 3.36 ms ↔ 1단계 3.13 / 3.11) · 응답 바이트도 같다 (P102 보드 1,876,065 B). 잡음을 넘는 회귀로 보지 않는다 (F8 — 지목할 카드 없음).
  - **압축 (P8-T01 — `ResponseCompressionPerformanceTest`, 기록, 워밍업 5 + 순차 30, 같은 요청을 `Accept-Encoding` 없이 ↔ `gzip`)**: A 는 외부 부하 구간 (1분 load 8.0 ~ 10.0) 에서, B 는 5.3 ~ 5.6 에서 쟀다.

  | 오퍼레이션 | 전송 B 없음 (A = B) → gzip A / B (비율) | p95 ms 없음 → gzip, A / B |
  |---|---|---|
  | `getBoard` 활성 2,000 | 1,687,994 → 86,056 / 85,832 (0.051) | 33.5 → 41.3 / 34.5 → 44.1 |
  | `getTimeline` 활성 2,000 | 1,687,317 → 86,069 / 85,777 (0.051) | 47.8 → 50.3 / 40.8 → 49.3 |
  | `listComments` 최악 (최상위 100 × 대댓글 5, 본문 10,000 코드 포인트) 한글 size 20 · size 100 | 1,642,132 → 1,146,851 / 1,146,842 · 4,074,533 → 2,844,454 / 2,844,453 (0.698) | 17.4 → 79.9 · 57.9 → 186.4 / 17.4 → 78.0 · 48.1 → 184.8 |
  | 〃 제어 문자 (JSON 이스케이프 6바이트) size 20 · size 100 | 2,235,148 → 346,111 / 346,097 · 7,067,549 → 1,093,361 / 1,093,340 (0.155) | 14.2 → 105.9 · 26.8 → 318.1 / 11.5 → 103.5 · 27.4 → 303.9 |

  - 해석: 보드·타임라인은 전송이 1/20 이 되고 p95 가 +2.5 ~ 9.6 ms (gzip CPU) — 브라우저는 늘 `gzip` 을 보내므로 실제 화면의 서버 시간은 위 NFR 표보다 이만큼 길지만 NFR-123 (1,000 ms) 의 약 5% 다. 댓글 최악 경우의 gzip 비용은 D-106 R1 (받아들인 위험 — Queen main 재측정 2026-11-16 제어 문자 size 100 p95 279.6 ms) 과 같은 크기다 (B 303.9 ms · A 318.1 ms 는 부하 구간).
  - **워크스페이스 첨부 용량 합 (P8-T02·D-092 — `AttachmentWorkspaceUsagePerformanceTest`, 앱과 같은 SQL 을 JdbcClient 로, 워밍업 10 + 100)**: 첨부 5,000행 (삭제 1,000)·Task 60 + 다른 워크스페이스 2,000행 — 중앙값 2.63 / 2.67 · p95 **3.40 / 3.52 ms** · 50,000행 (삭제 10,000)·Task 500 — 중앙값 25.3 / 25.1 · p95 **32.6 / 34.8 ms**. 계획 (EXPLAIN·ANALYZE): `projects` ref `uq_projects__workspace_id_id` → `tasks` ref → `attachments` ref `ix_attachments__task_id_comment_id_created_at` (Task 하나에 약 83행) — 첨부 표 전체 훑기 없음·합 = 기대값 (단언). 비용은 그 워크스페이스의 첨부 행 수에 비례한다 (5,000 → 50,000 에서 약 10배) — 업로드마다 한 번이다.
  - **접근 프로젝트 수 축 (D-110 — 이제 출시 한계의 기록, 판정 아님 — W01 OWNER V 의 대시보드, 같은 워크스페이스 MEMBER 가 만든 빈 프로젝트, 워밍업 10 + 순차 100, p95 ms A / B)**:

  | 오퍼레이션 | 접근 1,000 | 5,000 | 10,000 |
  |---|---|---|---|
  | `getDashboardOverview` | 23.5 / 19.7 | 34.5 / 35.8 | 49.6 / 50.0 |
  | `listMyTasks` 기본 (진행 전·중) | 22.8 / 23.1 | 108.0 / 104.1 | 271.1 / 214.4 |
  | `listMyTasks?dueSoon=true` | 23.2 / 20.8 | 91.5 / 92.2 | 450.3 / 183.1 |
  | `listOverdueTasks` | 24.8 / 23.3 | 71.9 / 70.6 | 179.4 / 126.0 |
  | `listProjects` (size 20) | 18.6 / 17.9 | 30.7 / 31.6 | 60.3 / 39.5 |
  | `getProjectDashboard` P101 (대조 — 범위 무관) | 15.5 / 10.6 | 11.1 / 14.1 | 21.1 / 13.1 |
  | `getDashboardOverview` — 구경꾼 M (W01 MEMBER) | 12.1 / 13.1 | 13.8 / 14.8 | 26.3 / 16.3 |

  - 해석: 내 업무·지연은 접근 1,000 → 10,000 에서 약 5 ~ 20배 (B: 기본 9.3배·임박 8.8배·지연 5.4배) — 비용이 접근 프로젝트 수를 따라간다 (D-086 ① 범위를 조인으로 — D-110 이 출시 한계로 남겼다). A 의 10,000 `dueSoon=true` 450.3 ms 는 1분 load 5.5 → 17.3 으로 뛴 구간에서 잰 값이다 (B 183.1 ms — 이 행은 B 를 본다).
  - **마감 작업 (P8-T08 ②)**: 후보 1,241 · 첫 실행 새 알림 928 (= 기대값 = 1단계) · SQL **10문장 (후보 조회 4 = 꽉 찬 청크 2 + 2)** — 1단계와 같다 (단언·가드 녹색 — 후보 문장 전부 정렬·임시 표 없음, 고정 인덱스 사용). 시간 첫 실행 107.0 / 80.5 ms · 2·3번째 62.4·49.6 / 54.9·52.5 ms (load 6.30 / 5.53) — 1단계 94.3 / 67.8 · 53.5·52.6 / 39.1·39.7 ms 보다 느리지만 한 번씩 재는 값이고 문장 수·계획이 같다.
  - **토큰 상한 보존량 (설정된 상한 20,000 — P8-T21 ⑦, 표의 뜻은 위 D-102)**: 할당·보존은 A·B 가 같다 (결정적). 둘째 긴 문자열 행은 cycle 2 (2단계 리뷰 R1) 의 표적 실행 **C** (2026-11-20 17:58 KST, 대표 규모 클래스의 Order 6 계획 기록 + Order 13 토큰 기록만 — 표지 안, 클래스 시작 1분 load 2.89) 의 값이다: 길이를 설정된 상한에서 계산한다 (`TokenLimitRetention.fillingTextLength` — (문서 상한 − 봉투) ÷ 원소 수 − 따옴표·쉼표, 문자열 상한 65,536 이 먼저면 그 길이) 그리고 "원소마다 한 글자 더 길면 문서 상한을 넘는다" 를 단언한다 (가드: 길이를 한 글자 짧게 계산하게 바꾸면 100자·본문 2,058,467 B 로 이 단언만 빨강, 되돌린 뒤 shasum 같음). C 의 다른 모양은 보존이 A·B 와 같고 (±0.01 MB) 읽기 할당은 빈 객체·한 속성 객체가 0.16 ~ 0.30 MB 크다 (표적 실행이라 JVM 이 덜 데워졌다 — 앞 순서의 측정이 없다).

  | 값 트리의 모양 (토큰 20,000) | 본문 B | 읽기 할당 MB | 요청 DTO 보존 MB | HTTP ms 중앙값 (A / B) |
  |---|---|---|---|---|
  | 정수 배열 `[100000, 100001, …]` | 140,003 | 0.83 | 0.40 | 6.6 / 5.4 |
  | 짧은 문자열 배열 (6자) | 179,971 | 1.79 | 1.36 | 7.4 / 6.8 |
  | 긴 문자열 배열 (17자 — 상한 100,000 때 2 MiB 에 맞춘 길이, 20,000 에서는 문서 상한의 19%) | 399,795 | 2.11 | 1.68 | 6.1 / 6.8 |
  | 긴 문자열 배열 (101자 — 설정된 상한 (문서 2 MiB·토큰 20,000) 에서 문서를 채우는 최대 길이, 문서 상한의 99.1%) — C | 2,078,451 | 3.71 | **3.29** | 7.1 (C) |
  | 빈 객체 배열 `[{}, …]` | 30,091 | 1.46 | 1.18 | 6.5 / 9.3 |
  | 한 속성 객체 배열 `[{"a":100000}, …]` | 65,063 | 1.39 | 1.26 | 4.8 / 5.6 |
  | 빈 배열의 배열 `[[], …]` | 30,091 | 1.30 | 0.54 | 6.6 / 5.9 |
  | 넓은 객체 (속성 이름이 모두 다름) | 169,979 | **3.11** | 1.11 | 7.4 / 7.3 |

  - 대조: 상한 + 1 토큰 → 400 `MALFORMED_REQUEST` (단언) 6.8 / 5.2 ms, 기준 (값 `[]`) 400 `VALIDATION_FAILED` 2.8 / 2.9 ms. 동시 16 (가장 큰 모양, 같은 세션) — A·B (17자 모양) 모두 400 · 26 / 25 ms · GC 0회 · Old 최대 84 MiB, C (101자 모양) 모두 400 · 40 ms · GC 2회 5 ms · Old 최대 118 MiB. **요청 하나가 붙잡는 힙은 설정된 상한에서 잰 모양 중 최대 3.29 MB** (101자 긴 문자열 — 읽기 할당 3.71 MB, HTTP 한 번의 JVM 전체 할당 8.13 MB) — Tomcat 요청 스레드 200 × 3.29 MB = **658 MB** (이 테스트 JVM 의 최대 힙 512 MiB 보다 크다 — 보고서: 남은 힙을 채우는 동시 요청 ≈ 146). cycle 1 이 쓴 "최대 1.7 MB (200 × = 337 MB)" 는 17자 모양의 값이라 설정된 상한의 최악이 아니었다 (1단계의 20,000 열도 같은 17자 모양 — 1.68 MB).
  - **Queen 에게 (발견 — 이 카드의 결함 아님, 상한은 바꾸지 않았다)**: P8-T21 ⑦ (D-102) 의 근거 "요청 하나가 붙잡는 힙 8.43 → 1.68 MB, 운영 힙 1,152 MiB × 요청 스레드 200 = 336 MB (29 %)" 의 1.68 MB 는 문서 상한을 채우지 않은 17자 모양의 값이다. 설정된 상한 (문서 2 MiB·토큰 20,000) 에서 문서를 채운 모양은 **3.29 MB — 약 2배**, 같은 셈으로 200 × 3.29 MB = 658 MB (**57 %** — MB 를 MiB 로 나눈 값, D-102 의 29 % 와 같은 셈; 같은 단위면 ≈ 628 MiB ≈ **55 %**·D-102 ≈ 28 %, 2단계 리뷰 c2 R1 — D-113). 토큰 상한을 100,000 → 20,000 으로 낮춘 효과는 8.43 → 3.29 MB 다 (1단계의 8.43 MB 는 상한 100,000 에서 문서를 채운 17자 모양). 더 큰 모양이 없다는 것은 재지 않았다 — 위 7 + 1 모양 중 최대다.
  - **V10 기록 (D-099 — 채택하지 않음 그대로, 3단계 없음)**: A·B 모두 세 단계의 응답 = A, 요청 하나의 문장 수 같음, V10 을 고른 문장 1개 (1단계와 같다 — `listTasks` P101 필터의 개수), finally 되돌리기 실패 0, 끝에 보조 인덱스 목록이 처음과 같음. 수치는 보고서에 있고 1단계 권고를 바꾸지 않는다.
  - **발견 (결함 아님 — 기록)**: (1) NFR-122·123 미달 0, 잡음을 넘는 회귀 없음. (2) 표지가 있는 동안 (A 08:32 ~ 08:36) 다른 테스트 실행기가 돌아 1분 load 가 17.5 까지 올랐다 — 그 구간의 A 값은 B 를 기준으로 본다: 접근 축 10,000 의 `dueSoon=true` 부터 (08:31:56 시작, load 5.51 → 17.28 — 그 앞 08:31:33 의 `listMyTasks` 기본 10,000 은 오르기 전), V10 단계 (08:33 ~ 08:35, load 12 ~ 17), 토큰 표의 HTTP 열과 동시 16 (08:35 무렵), 압축 클래스 (08:35:19 ~ 08:35:40, load 8.0 ~ 10.0). (3) 넓은 객체 모양의 읽기 할당이 1단계 20,000 열 2.66 → 3.11 MB (+17%, A = B) — 보존은 같다 (1.11 MB). 코드 읽기로는 P8-T21 ③ JSON 중복 키 거부 (`426e6fa`) 가 가장 그럴듯하다 (중복 검사는 읽는 동안 객체마다 본 이름을 들고 있다 — 읽고 나면 놓는다). (4) `BoardTimelinePerformanceTest` 의 NFR-123 p95 50.8 ~ 68.2 ms 는 P7-T06 게이트 (Queen, 조용한 창) 의 33.1·53.0 보다 높다 — 이 클래스는 load 가 4 를 넘으면 기다린 뒤 잰다 (이번에 55 ~ 60 s 대기 예산을 다 써 `[load>4]`) 그리고 압축 클래스의 활성 2,000 보드 (다른 씨앗 — 1.69 MB, 압축 없음) 는 load 8 ~ 10 에서도 33.5 / 34.5 ms 다 — 앱이 아니라 측정 시점의 부하로 본다. Queen 의 조용한 창 재측정이 판정한다.
  - **Queen 재측정 (D-081 — 2026-11-20 17:41:52 ~ 17:48:51 KST, 이 worktree 의 `0b770ea` 에서 전체 `./gradlew perfTest`, 6m 58s — 보고서 `JF/runtime/reports/queen-wave17/perf-queen/` 의 `load.log`·`perftest.log`·`reports/*.md`)**: 시작 1분 load 5.93 (5분 14.75 — Spotlight 색인, 테스트 아님), 대표 규모 클래스 시작 3.87, 판정 측정 (Order 1 ~ 5) 3.37 ~ 4.12 (`[load>4]` 는 P101 필터·정렬 size 100 한 행), `BoardTimelinePerformanceTest` 3.90 (25 s 기다린 뒤). **25개 중 24 통과·1 실패** — 실패는 `recordsTheQueryPlansOfTheMeasuredRequests` 의 계획 가드 하나 (`getProjectDashboard P101 (활성 2,500) — tasks 전체 훑기(type=ALL)`: `#5 t rows 16756` — 아래 DEF-20261120-01), 판정 측정은 모두 통과·미달 0. NFR-122 30 측정 p95 최대 **24.5 ms** (P101 상태 분류 2 + 우선순위 2 + `priority,desc&dueDate,asc` size 100) · NFR-123 p95 최대 **40.1 ms** (대표 규모 클래스 — P101 `getTimeline`) / **45.6 ms** (`BoardTimelinePerformanceTest` 대표 2,000 `getTimeline`). 작업자가 보고서 파일에서 다시 셌다 (판정 행 NFR-122 30 · NFR-123 4 + 2, 최대값 위와 같음).
  - **D-099 와 직접 비교 (2단계 리뷰 R4)**: D-099 (4차 Queen 재측정, 조용한 창) NFR-122 ≤ 16.1 · NFR-123 ≤ 37.4 ms ↔ 이번 24.5 · 40.1 / 45.6 ms — NFR-122 +8.4 ms, NFR-123 +2.7 ms (대표 규모 클래스) / BoardTimeline 45.6 ms (`BoardTimelinePerformanceTest` — D-099 의 37.4 ms 는 대표 규모 P101 타임라인이라 직접 비교하지 않는다, 2단계 리뷰 c2 R2). 작업자 A·B 의 NFR-123 65.8 / 68.2 ms (load 5 ~ 7) 와의 +30 ms 는 조용한 창에서 사라졌다 — 그것은 부하였다 (발견 (4)). 남는 차이는 한계 (500 / 1,000 ms) 의 1.7 % · 0.8 % 이고, NFR-122 최대인 요청은 이 실행에서 개수 문장이 `tasks` 전체 훑기였다 (아래 ① — A 는 같은 요청 24.1 ms 를 ref 로). 회귀인지는 Queen 의 판단으로 남긴다 — 이 기록은 숫자와 계획만 둔다.
  - **DEF-20261120-01 (발견 — 계획이 통계에 기댄다, 수정은 P8-FIX-B13 — 다음 물결, main 코드라 이 카드 아님)**: `getProjectDashboard` 의 (상태 × 담당자) 집계 (`JdbcTaskQueryRepository.countsByStatusAndAssignee` — `SELECT t.status_id, t.assignee_id, au.display_name …`, 요청의 5번째 SELECT) 에는 `FORCE INDEX` 가 없다. P101 (활성 2,500) 에서 A·B·C 는 `t` ref `ix_tasks__project_id_parent_task_id_parent_depth` (rows 2,778 → r_rows 2,778) 를 골랐고 Queen 재측정에서는 `t` type=ALL (rows 16,756 → r_rows 20,000, 임시 표 + filesort) 이었다 — **전체 perfTest 3 실행 중 1** (C 를 넣으면 4 중 1). 원인으로 "InnoDB 통계 표본 (실행마다 새 DB 에 시드 + `ANALYZE TABLE`)" 이 그럴듯하지만 **확인하지 않았다** — 정황만 있다: 같은 문장들의 예상 rows 가 실행마다 다르다 (`ix_tasks__project_id_archived_at_status_id_position` ref 의 예상 A·B 7 · Queen 5 · C 4, r_rows 는 모두 625). 기존 계획 가드 (대시보드 12 요청의 `tasks` 전체 훑기 0 — 단언) 가 잡았다. 시간은 아직 작다 (그 요청 p95 Queen 9.7 ms ↔ A·B 14.0 / 11.6 ms) — 위험은 전체 훑기가 **모든 테넌트의** `tasks` 를 읽어 비용이 표 전체 크기를 따라간다는 것이다. 수정: D-069·D-087 처럼 고정 → **P8-FIX-B13**.
  - **B13 이 함께 볼, 같은 방식으로 뒤집힐 수 있는 고정 안 한 `tasks` 문장** (A·B·Queen 세 전체 실행의 계획 표 비교 — 읽기만): ① **`listTasks` 필터 개수** (`JdbcTaskQueryRepository.page` 의 `SELECT COUNT(*) FROM tasks t …`, 요청의 3번째 SELECT) — P101 의 상태 분류 2 + 우선순위 2 · `q=회의` · `q=없는검색어` 세 요청에서 A·B·C 는 ref `ix_tasks__project_id_parent_task_id_parent_depth` 2,778, **Queen 재측정에서는 셋 다 type=ALL 16,756 → 20,000** — DEF-20261120-01 과 같은 실행·같은 인덱스에서 같이 뒤집혔다. 1단계 요청은 전체 훑기를 표에 기록만 하고 단언하지 않아 (코드 읽기 — `recordsTheQueryPlansOfTheMeasuredRequests` 의 1단계 단언은 Q12 고정·고정 사용뿐, 전체 훑기 단언은 대시보드 12 요청) 실패로 나오지 않았다 — B13 은 이 문장의 고정과 1단계 요청의 전체 훑기 단언을 함께 본다. ② **`listMyTasks` 항목** (`dashboardPage` 의 SELECT, 4번째 — D-087 이 고정하지 않은 것) — 네 요청에서 A·B ref `ix_tasks__project_id_archived_at_due_date` ↔ Queen ref `ix_tasks__project_id_archived_at_status_id_position`, r_rows 같음 (365.83) — 키는 바뀌었지만 둘 다 프로젝트 범위 ref 라 전체 훑기는 아니었다 (위험 낮음 — 기록). 그 밖의 고정 안 한 `tasks` 접근 (`getBoard`·`getTimeline`·`getTask`·알림·`listTasks` P103·P101 기본 정렬의 개수·내 업무 개수의 담당자 인덱스·`getProjectDashboard` P103) 은 세 실행에서 type·key 가 같았다.
  - **Order 6 한 번 더 (C)**: 통과 — 대시보드 12 요청·SELECT 65 의 `tasks` 전체 훑기 0·고정 16곳 모두 사용, P101 #5 와 ① 의 세 개수 문장은 다시 ref 2,778 (이번에는 뒤집히지 않았다).

- **WBS-13 실행 결과 (2026-12-08 — worktree `T-20261207-232118-db04`, 기준 `88bb787` + 이 카드의 시드·성능 테스트 변경, 작업자 수치 — 판정 수치는 게이트에서 Queen 이 다시 잰 값, D-081)**: 전체 `./gradlew perfTest` 1회 (07:06:58 KST 시작, BUILD SUCCESSFUL 7m 6s) — 9 클래스 **36 테스트 모두 통과** (실패·오류 0, 다시 돌린 클래스 없음). 환경은 Phase 8 과 같다 (Apple M4 10코어·16 GiB·macOS 27.2, JVM 21.0.11 힙 512 MiB, Docker Desktop 29.5.2 CPU 10·7.75 GiB, MariaDB 12.3.3 buffer pool 128 MiB). 부하 (1분 평균): 실행 직전 2.89, 클래스 시작 3.13 (`BoardTimelinePerformanceTest`) ~ 4.39 (`TaskMoveRenumberPerformanceTest` — 20 s 기다려 3.92 에서 잼), 측정 행 3.08 ~ 4.39 — `[load>4]` 는 `SubtreeCascadePerformanceTest` 의 두 행 (3.73 → 4.39, 판정이 아닌 기록 행이라 다시 재지 않음). 원본: `JF/runtime/reports/T-20261207-232118-db04/perf/` (`*.md`·`test-results/*.xml`).

  | AC-389 항목 | 기준 | 결과 (ms) | 클래스 |
  |---|---|---|---|
  | 5단계 트리 활성 2,000 (1 / 10 / 40 / 200 / 1,749) `getBoard` · `getTimeline` | p95 < 1,000 (NFR-236) | p95 **34.4** · **48.5** (p50 24.3 · 32.4) | `BoardTimelinePerformanceTest` (5단계 기록) |
  | 〃 `getTaskTree` · `getTaskTree leafOnly=true` | p95 < 1,000 | p95 **50.7** · **58.7** — 노드 2,000 전위 일치 · 맥락 0 / 251 · 부모 모두 앞 (WBS-13 단언) | 〃 |
  | 〃 `listTasks` size=100 · `getTask` (깊이 4 잎) | p95 < 500 (NFR-122) · 기록 | p95 **8.8** · 12.2 | 〃 |
  | 대표 규모 (계층 시드 위) NFR-122 판정 30 요청 · NFR-123 판정 4 요청 | p95 < 500 · < 1,000 | 최대 p95 **17.1** (P101 `listTasks` 상태 분류 2 + 우선순위 2 + 정렬 size=100) · **57.5** (P102 `getTimeline`) | `RepresentativeScalePerformanceTest` |
  | 활성 20,000 (평평한 프로젝트) `getBoard` · `getTimeline` · `listTasks` size=100 | 기록 — `tasks` 전체 훑기 0 (NFR-237) | p95 75.6 · 54.4 · 41.1 — 계획 가드 아래 | `BoardTimelinePerformanceTest` |
  | 깊이 4 잎 `changeTaskSchedule` (조상 넷 마감 변경 + 응답 조립) | p95 < 200 (NFR-238) | p95 **10.6** (p50 9.2 · 최대 11.0, 2+20회) | `LeafScheduleRollupPerformanceTest` |
  | 2,000 노드 하위 트리 `archiveTask` · `restoreTask` (뿌리 — 자손 1,999 연쇄) | 기록 — 목표 < 3 s | 보관 p50 117.2 · 최대 **121.2** / 복원 p50 132.1 · 최대 **147.3** (1+5회) | `SubtreeCascadePerformanceTest` |
  | 최상위 `wbs_position` 다시 매기기 (최상위 18,000 묶음(17,999 행 다시 매기기)) | 기록 (D-130 — 수용) | p50 36.7 · p95 **37.3** / 순서만 (가운데 값) p50 7.0 · p95 13.7 | `TaskMoveRenumberPerformanceTest` |

  - **계획 가드 (AC-388 SQL 예산 — 계층 문장 전체 훑기 0)**: `BoardTimelinePerformanceTest` Order 7 — 요청 16 (5단계 2,000 의 보드·타임라인·리스트·깊이 4 잎 상세·트리·`leafOnly`·`rootTaskId` 11 + 활성 20,000 의 트리·트리 `leafOnly`·보드·타임라인·리스트 5) · `tasks` SELECT 55 — **type=ALL 0**, 고정 인덱스 어긋남 0, 골격 문장 요청마다 하나. `rootTaskId` 네 요청의 `t.id IN (…)` 은 필터 문장 (보드 열 개수 · 리스트 개수 · 트리·타임라인 id 문장 — 범위 바로 뒤 `AND t.archived_at IS NULL AND t.id IN (`) 에 있다: WBS-13 이 단언을 그 문장으로 묶었다 (`summariesByIds`·`countsByTask` 도 `t.id IN` 을 써서 "어느 문장에든" 은 부족했다), `rootTaskId` 없는 요청에는 그 조건이 없음도 단언. `LeafScheduleRollupPerformanceTest` 일정 변경 SELECT 는 모두 const/ref (type=ALL 0). `TaskMoveRenumberPerformanceTest` 이동 SELECT 와 R6 최상위 `maxWbsPosition` (`parent_task_id IS NULL` — `Select tables optimized away`) 전체 훑기 0 (다시 매기기 UPDATE EXPLAIN 의 `<derived2> ALL` 은 파생 표 — `tasks` 아님). 대표 규모: 1단계 요청 13 · SELECT 96, 대시보드 요청 12 · SELECT 65 — `tasks` 전체 훑기 0.
  - **대표 규모 시드의 계층 (WBS-13 — D-128·D-129·D-130, `database/seed/`)**: 프로젝트마다 단계 수 (`seed_projects.levels`) — 기본 2 (V11 전 모양 그대로 — P101·P102·개인 프로젝트 포함), 3단계 P103·P105·P109·P115·P121·P126, 5단계 P104·P131. 요약 날짜는 시드가 자식에서 집계한다 (D-129 — 아래에서 위로). `RepresentativeScalePerformanceTest` 가 적재 직후 `representative-seed-check.sql` 의 계층 세 문장을 그 파일에서 읽어 돌린 결과 (보고서 시드 줄): 깊이 0..4 = 15,402 / 2,300 / 1,689 / 234 / 375 (보관되지 않은 것 13,866 / 2,059 / 1,523 / 211 / 339) · 프로젝트 1단계 36 · 2단계 106 · 3단계 6 · 5단계 2 · 깊이 4 에 닿는 뿌리 11 (프로젝트 2) · 하위 Task 4,598 (보관되지 않은 것 4,132) · 요약 2,077 · 부모당 자식 최대 23 · 보관되지 않은 자손 최대 87 — **규칙 9개 위반 모두 0 (WBS-13 때는 8개 — 아홉째는 WBS-15, 아래), 요약 날짜 집계 어긋남 (③) 0행** (단언). **WBS-15 (WBS-13 리뷰 R4·R5, 2026-12-08)**: ② 에 아홉째 규칙 "조상–자손 사이 의존성 간선 없음 — 3단계 이상 프로젝트 (D-131)" (깊이 2 Task 가 있는 프로젝트만 — 2단계 프로젝트의 V11 전 부모 → 하위 간선은 합법이라 세지 않는다), 깨질 수 없는 두 줄은 "[재진술 — 깊이 줄에 포함] 순환 없음"·"[재진술 — 복합 FK 가 보장] 부모는 같은 프로젝트의 Task (D-019)" 로 표시. 이제 `checkTheSeedHierarchy` 가 **규칙 9개** 모두 0 과 **시드 모양**을 단언한다 — 3단계 프로젝트 6 · 5단계 2 · 모든 단계가 1..5 · 깊이 4 뿌리 > 0 · 깊이 4 트리의 프로젝트 수 = 5단계 프로젝트 수 (보고서 줄 "1단계: 36 · 2단계: 106 · 3단계: 6 · 5단계: 2"·깊이 4 "11 (2)" — 라벨이 바뀌면 조용히 건너뛰지 않고 실패). `@BeforeAll` 이라 실패하면 모든 측정이 멈춘다. `RepresentativeScalePerformanceTest` 한 클래스 1회 15/15 (2026-12-08 — 시간은 기계 부하 대기 때문에 WBS-13 보다 김). 늘 0 을 내는 거짓 녹색은 `migration.SeedHierarchyCheckSqlTest` (§8 — 기본 `./gradlew test`) 가 막는다. 적재 Flyway 11개 0.3 s → 시드 7.4 s, 다시 적재한 DB 와 행이 있는 표 26개 모두 행 수·검사합 같음 (표 36개 비교). WBS-13 전 시드의 집계 어긋남은 `database/seed/README.md`.
  - **R6 (WBS-07 의 맞추기 제거)**: 덮는 인덱스 후보 단계 A 앞의 "보관 연쇄 부모마다 보관·복원" 을 뺐다 — 시드가 D-129 를 지키므로 복원이 요약 날짜를 바꾸지 않는다. 단계 A / B / A′ (보관 연쇄 부모 214 · 하위 활성 합 237 · 부모당 최대 3) 의 읽기 응답 같음 단언이 맞추기 없이 녹색.

- **FU-02 비교 실행 (2026-12-18 — worktree `T-20261218-191255-b74a`, 기준 `e05909d` + FU-02 변경 (미커밋 — `apps/api` 는 테스트 코드만), Queen 실행 — D-139 결정 9)**: 명령 `cd apps/api && ./gradlew perfTest --no-daemon --console=plain` 1회, **20:22:28 ~ 22:06:02 KST — 1h 43m 33s** (WBS-13 의 7m 6s 의 약 14.6 배), Gradle `BUILD FAILED` (exit 1) — 9 클래스 **36 테스트: 34 통과 · 2 실패** (오류·건너뜀 0). 혼자 돌았다 (이 세션의 다른 시험 스위트 없음, E2E 샌드박스 컨테이너는 실행 동안 내려 둠 — 함께 쓰는 호스트의 메모리 예산). 환경: JVM 기계는 WBS-13 과 같다 (Apple M4 10코어·16 GiB·macOS 27.2, JVM 21.0.11 힙 512 MiB). Docker 는 **원격 Docker 호스트 (LAN)**, MariaDB 12.3.4 (WBS-13 은 12.3.3) buffer pool 128 MiB. 모든 보고서의 컨테이너 줄 (그대로): `MariaDB 컨테이너 상한(Docker inspect): 메모리 1024 MiB · 스왑 없음 (MemorySwap = Memory) · CPU 2 · 데이터 디렉터리 디스크 (tmpfs 없음)`. 원본: 팩토리 보고서 (저장소 밖 — 보고서 `*.md`·JUnit XML·Gradle 로그).

  | AC-389 항목 | 기준 | WBS-13 (2026-12-08 — 같은 기계의 Docker Desktop, 상한 없음) (ms) | FU-02 (2026-12-18 — 원격 Docker 호스트 + 상한) (ms) | FU-02 판정 (관찰) |
  |---|---|---|---|---|
  | 5단계 트리 활성 2,000 (1 / 10 / 40 / 200 / 1,749) `getBoard` · `getTimeline` | p95 < 1,000 (NFR-236) | p95 34.4 · 48.5 (p50 24.3 · 32.4) | p95 427.9 · 572.4 (p50 355.9 · 415.2) | 통과 |
  | 〃 `getTaskTree` · `getTaskTree leafOnly=true` | p95 < 1,000 | p95 50.7 · 58.7 | p95 642.4 · 615.4 | 통과 |
  | 〃 `listTasks` size=100 · `getTask` (깊이 4 잎) | p95 < 500 (NFR-122) · 기록 | p95 8.8 · 12.2 | p95 257.8 · 345.5 | 통과 · 기록 |
  | 대표 규모 (계층 시드 위) NFR-122 판정 30 요청 · NFR-123 판정 4 요청 | p95 < 500 · < 1,000 | 최대 p95 17.1 · 57.5 | 최대 p95 **551.6** (M `listProjects` — 미달) · 521.8 (P101 `getTimeline`) | NFR-122 **1 실패** (아래 ②) · NFR-123 통과 |
  | 활성 20,000 (평평한 프로젝트) `getBoard` · `getTimeline` · `listTasks` size=100 | 기록 — `tasks` 전체 훑기 0 (NFR-237) | p95 75.6 · 54.4 · 41.1 | p95 697.7 · 668.7 · 2,479.6 | 기록 — 계획 가드 녹색 (`BoardTimelinePerformanceTest` 7/7) |
  | 깊이 4 잎 `changeTaskSchedule` (조상 넷 마감 변경 + 응답 조립) | p95 < 200 (NFR-238) | p95 10.6 (p50 9.2 · 최대 11.0, 2+20회) | p95 **340.0** (p50 281.8 · 최대 356.0, 2+20회) | **실패** (아래 ①) |
  | 2,000 노드 하위 트리 `archiveTask` · `restoreTask` (뿌리 — 자손 1,999 연쇄) | 기록 — 목표 < 3 s | 최대 121.2 · 147.3 | 보관 p50 1,269.0 · 최대 2,170.1 / 복원 p50 1,381.7 · 최대 **6,101.6** (1+5회) | 보관 목표 충족 · 복원 "목표 미달" (기록 행 — 단언 아님) |
  | 최상위 `wbs_position` 다시 매기기 (최상위 18,000 묶음(17,999 행)) · 순서만 (가운데 값) | 기록 (D-130 — 수용) | p95 37.3 · 13.7 | p95 378.6 · 325.1 | 기록 |

  - **기존 단언의 판정 (관찰한 그대로 — 기준값은 바꾸지 않았다)**: 실패 둘. ① `LeafScheduleRollupPerformanceTest.recordsADepthFourLeafScheduleChangeThatRollsUpFourSummaries` — `[AC-389: 깊이 4 잎 일정 변경 p95 < 200 ms]` 실제 **339.96** (일정 변경 SELECT 는 모두 const/PRIMARY — 계획은 그대로). ② `RepresentativeScalePerformanceTest.nfr122ListDetailProjectAndNotificationReadsStayUnder500msAtP95` — `[NFR-122 listProjects p95 (ms)]` 실제 **551.59** ≥ 500 (M 프로젝트 12, p50 121.5 · 최대 716.5, 20+200회). 서버 쪽 계획은 고정 인덱스 그대로 (range `ix_tasks__project_id_archived_at_due_date`, 전체 훑기 0)이고 보고서의 SQL 단독 시간은 그 집계가 13 ~ 29 ms 다. 같은 테스트의 다른 NFR-122 행은 모두 통과 (다음으로 높은 p95 307.0 — `getTask` 서로 다른 Task 220 개). 기록 행 `restoreTask` 최대 6,101.6 ms 는 "목표 미달" 로 적혔다 (목표 < 3 s — 단언이 아니다). 클래스별: `AttachmentWorkspaceUsagePerformanceTest` 3/3 · `BoardTimelinePerformanceTest` 7/7 · `DependencyAddPerformanceTest` 3/3 · `ResponseCompressionPerformanceTest` 2/2 · `SubtreeCascadePerformanceTest` 1/1 · `TaskMoveRenumberPerformanceTest` 2/2 · `WikiTreeLockContentionPerformanceTest` 1/1 · `LeafScheduleRollupPerformanceTest` 1/2 · `RepresentativeScalePerformanceTest` 14/15.
  - **섞인 원인 — 앱 퇴행 신호가 아니다**: WBS-13 과 두 가지가 함께 바뀌었다. ① Docker 호스트가 같은 기계 (Docker Desktop — 왕복 거의 0) 에서 LAN 너머의 원격 Docker 호스트로 — 실행 뒤 Queen 이 잰 왕복 (`ping` 10 회) 최소 / 평균 / 최대 **2.4 / 5.9 / 7.8 ms** (평균 약 6 ms). SQL 문장과 결과 전송마다 이 왕복이 더해지므로 요청 시간은 앱 변경이 아니라 문장·행 수에 따라 는다. ② 컨테이너 상한 **2 CPU · 1 GiB** (스왑 없음, 디스크). 둘을 나누는 추가 실행은 하지 않았다 (사용자 승인은 한 번). 그리고 **FU-02 는 `apps/api/src/main` 을 바꾸지 않았다** (`git diff --quiet e05909d -- apps/api/src/main` exit 0). 그래서 이 수치는 **WBS-13 기준선을 대신하지 않고** 기준값 (NFR-122·123·236·238 단언) 도 그대로다 (perfTest 는 게이트가 아니다 — P-14). 원격 호스트에서 비교할 기준선은 그 호스트에서 다시 잰 WBS-13 같은 실행이 있어야 한다 (하지 않음).
  - **D-137 의 열린 점 — 시드가 상한 안에 드는가**: 대표 규모 시드와 모든 성능 시드가 1 GiB · 2 CPU 상한 안에서 끝까지 돌았다 (컨테이너 OOM·오류 없음). 컨테이너의 최대 메모리는 재지 않았다.

## 13. 단계별 품질 게이트

### 13.1 공통 판정 규칙

1. 아래 명령이 모두 종료 코드 0 으로 끝난다.
2. 필수 묶음의 실패 0·건너뜀 0. `@Disabled`·`assumeTrue` 로 꺼진 테스트, Playwright `skip`·`fixme` 는 건너뜀으로 센다. Queen 이 승인한 격리 (§14.3) 는 목록으로 보고하고, 그 테스트가 덮는 TS·E2E 는 **미충족**으로 표시한다.
3. 이전 Phase 의 모든 묶음을 다시 실행해 통과한다 (누적 회귀).
4. 이번 Phase 에 새로 생긴 보안·무결성 테스트마다 가드 부수기 기록이 있다 (§14.2).
5. 계약 게이트 ②: 이번 Phase 에 구현한 오퍼레이션 (계약 `x-taskflow-phase`) 은 `implemented`, 나머지는 `planned` 로 정확히 표시돼 있다.
6. 결과 (명령·실행/통과/실패/건너뜀 수·소요 시간·환경, §14.5) 를 작업자가 보고하고 Queen 이 `current-status.md` 에 기록한다. 실행하지 못한 것은 사유와 미검증 범위를 적는다.
7. 제안 P-01 ~ P-21 은 모두 수락됐다 (D-045, P-01 은 D-047 배치표로 구체화) — 아래 게이트 항목에 "채택 시" 조건은 없다.
8. E2E 는 §5.3 의 배치표 (= `implementation-plan.md` §4 "E2E 도입 단계", D-047) 대로 그 Phase 에 처음 들어가고, 이후 Phase 는 누적 회귀로 모두 다시 돈다.

명령은 실제 스크립트 이름을 쓴다: 백엔드 `./gradlew test`·`./gradlew build`, 프런트 `npm run lint`·`typecheck`·`test`·`build`·`e2e` (`pre` 스크립트가 `gen:api` 자동 실행), 의존 서비스 `docker compose up -d --wait`. CLAUDE.md §3 표가 "검증됨" 으로 바뀌기 전까지는 미검증으로 표시한다 (Phase 1 게이트 6).

### 13.2 Phase 1 — 기반

원본 통과 기준: Frontend 빌드 성공 · Backend 빌드 성공 · DB 실행 · 마이그레이션 적용 · 테스트 명령과 실행 방법 문서화.

**게이트 = `implementation-plan.md` §4 "Phase 1 게이트 목록" (D-047 확정) 과 같다 — Queen 이 직접 재실행해 판정한다.** 이 문서는 목록을 바꾸거나 늘리지 않고, 각 항목에 들어가는 테스트만 적는다. 계약 게이트 ③ (응답 스키마 검증) 과 P-20 (오퍼레이션별 오류 코드 검사) 은 **Phase 2** 다 (D-045·D-047).

| # | 게이트 (implementation-plan §4 그대로) | 이 문서의 대응 |
|---|---|---|
| 1 | `docker compose up -d --wait` → mariadb·mailpit healthy, DB 설정 실측 (utf8mb4·uca1400·`+00:00`·READ-COMMITTED) | E-2, E-3, D-042 |
| 2 | `cd apps/api && ./gradlew build` **전체 녹색**: 단위 + Testcontainers 통합 + 마이그레이션 V1~V9·제약 부정 테스트 + ArchUnit AR-01~15 + 계약 드리프트 ①②④. (③ 응답 스키마 검증·오퍼레이션별 오류 코드 검사는 Phase 2) | 아래 "게이트 2 에 들어가는 테스트" |
| 3 | 앱 기동 시 compose DB 에 Flyway V1~V9 적용 (`flyway_schema_history` 확인) | §8 |
| 4 | `cd apps/web && npm run lint && npm run typecheck && npm run test && npm run build` 통과 + `npm run e2e` 스모크 통과 | 아래 "게이트 4 에 들어가는 테스트", E2E-00 |
| 5 | 실제 배선: 백엔드 (8090, compose DB) 기동 → `/actuator/health` UP, Vite dev 서버 프록시 경유 `/api/v1/**` 무인증 요청이 401 problem+json | 수동 확인 결과를 기록 (§14.5) |
| 6 | 실행 명령이 README·CLAUDE.md 에 "검증됨" 으로 문서화 (실제 실행한 것만) | — |
| 7 | CI 워크플로 정의 + actionlint 통과 (GitHub 실행은 원격 없음 — 미실행으로 기록) | §13.10 |
| 8 | `.env.example`: 사용자 전역 권한 규칙 때문에 에이전트가 쓸 수 없음 — 완성본을 사용자가 복사 (게이트 위험으로 기록) | — |

- 수락된 설정 보정 (D-045): G-04 의 시간대 `Asia/Seoul` 은 적용됨 (P1-T06 — 성능 태그 분리는 Phase 5), G-01 (Playwright 재시도 0·`trace`·`E2E_BASE_URL`·ko/en 프로젝트)·G-02 (`tests/` 밖 테스트 가드)·G-03 (i18n 복수형 정규화) 은 **적용됨** (§15.2).

```bash
docker compose up -d --wait                                            # [미검증·P1] 게이트 1
cd apps/api && ./gradlew build                                         # [미검증·P1] 게이트 2
cd apps/api && ./gradlew test --tests 'com.taskflow.migration.*'       # [미검증·P1] 게이트 2 중 마이그레이션 단독 확인
cd apps/web && npm run lint && npm run typecheck && npm run test && npm run build   # [미검증·P1] 게이트 4
cd apps/web && npm run e2e                                             # [미검증·P1] 게이트 4 — E2E-00 스모크 (백엔드 불필요)
```

게이트 2 에 들어가는 테스트 (P1-T01·P1-T02 에 있음 / P1-T06 이 더함):
- 환경: E-4, E-5, `Instant ↔ DATETIME(6)`·`LocalDate ↔ DATE`·UUID 왕복 (JVM 기본 시간대 비UTC — 있음: `shared.infrastructure.persistence.TimeAndUuidRoundTripTest`), 헬스 `UP` (DB 포함)·`health`·`info` 외 Actuator 거부 (있음: `ApplicationHealthTest`), 앱 커넥션 격리 수준 READ COMMITTED — 서버 기본을 REPEATABLE-READ 로 바꿔도 새 연결이 READ-COMMITTED, MariaDB 1020 → 409 변환 (D-042·D-049 — 구현됨: `shared.infrastructure.persistence.TransactionIsolationTest`·`MariaDbSqlExceptionTranslatorTest`, P1-T06), 테스트 JVM `Asia/Seoul` (G-04 — 구현됨: `support.TestJvmDefaultTimeZoneTest`, P1-T06).
- 공통 오류 (구현됨: `shared.presentation.rest.ProblemResponseTest`·`RequestValidationTest`·`ApiProblemTest`·`FieldErrorCodesTest` (제약 → `FieldErrorCode` 매핑 표), `shared.domain.DomainExceptionTest`, `shared.presentation.ServletContainerBehaviorTest`, `contract.ProblemContractConformanceTest` (Problem 응답 ⊆ 계약 스키마) — P1-T06): 검증 실패 → 400 `VALIDATION_FAILED` + `fieldErrors[].code` = 계약 `FieldErrorCode`, 깨진 JSON → 400 `MALFORMED_REQUEST`, 알 수 없는 JSON 필드 → 400 `UNKNOWN_FIELD`, UUID 가 아닌 경로 ID → 404 `RESOURCE_NOT_FOUND` (V-06), `type` URN 규칙, `currentVersion` 은 항상 존재하고 `VERSION_CONFLICT` 외에는 `null`, `traceId` 는 서버 생성값 (수신 헤더 무시 — V-10).
- 설정: `prod` 프로필에서 필수 환경 변수가 없으면 기동 실패 (있음: `ProductionSettingsInitializerTest`, NFR-183).
- 보안 기본 (구현됨: `identity.infrastructure.security.SecurityChainTest`, `contract.ContractSecurityCrossCheckTest` — P-18, 계약의 보안 선언과 실제 체인 대조, P1-T06): 토큰 없는 비GET 403 (C-01 — 계약의 모든 비GET 오퍼레이션), 헤더 전용 CSRF — `_csrf` 폼·multipart 필드 무시 (D-012a), `XSRF-TOKEN` 쿠키 발급, CORS 사전 요청 불승인 (V-16), 공개 인증 경로도 CSRF 필요, 세션 없는 로그아웃 + 토큰 → 인증 거부 아님·토큰 없는 로그아웃 → 거부 (D-048 A-03).
- ArchUnit AR-01 ~ AR-15 (`ArchitectureRulesTest` — 구현됨, `@ArchTest` 19개, P1-T06. 규칙별 깨뜨려 보기 결과는 P1-T06 보고, §9).
- 계약 드리프트 ①②④ (`contract.ContractDriftTest` + 판정 로직 자기 검증 `ContractDriftGateTest`). ④ 의 백엔드 `ErrorCode` 는 P1-T06 에서 계약 54종에 맞췄다. D-049 로 계약의 `CUSTOM_FIELD_ARCHIVED` 가 409 가 됐으므로 백엔드 enum 의 HTTP 상태도 함께 바꿔야 `errorCodeHttpStatusesMatchTheContractTable` 이 녹색이다 (backend 후속).
- 마이그레이션 §8 (P1-T02 — `com.taskflow.migration.*`).

게이트 4 에 들어가는 테스트 (P1-T03 + 프런트 보정 — 있음): I-1 ~ I-3 (`tests/i18n/keys.test.ts`), I-9 일부 (`tests/i18n/language.test.tsx`), `tests/api/client.test.ts` (상대 경로 `/api/v1`·변경 요청의 `X-XSRF-TOKEN`·403 `CSRF_INVALID` 시 토큰 재발급 후 **1회만** 재시도·401 처리), `tests/app/routes.test.tsx` (라우트 뼈대), `tests/app/test-location.test.ts` (G-02), E2E-00 (`smoke.spec.ts`).

Phase 1 게이트 조건이 아니라 **Phase 2 첫 작업으로 넘기는 것** (이전 판에서 Phase 1 에 적었던 항목): 게이트 ③ 도구 도입·자기 검증과 P-20 (§7), I-4·I-10 오류 메시지 소진 (§10), E-17 트리거 생성 권한 실측, E-18 readiness DOWN, V-07 의 415·V-18 405·V-09 강제 500 의 전용 테스트, 명도 대비 토큰 테스트 (NFR-085, §11). 이미 있는 테스트가 이들 일부를 덮으면 그대로 둔다.

- 가드 부수기 기록 (게이트 2·4 의 새 보안·무결성 테스트): CSRF 끄기 → CSRF 테스트 실패 / domain 에 Spring 의존 추가 → ArchUnit 실패 (AR 규칙마다 — P1-T06) / 백엔드 `ErrorCode` 하나 추가 → 게이트 ④ 실패 / 복합 FK 하나 제거 → 제약 부정 테스트 실패 / `src/` 에 테스트 파일 두기 → G-02 가드 실패.
- 증거: 위 명령의 실제 출력 요약 — Queen 이 CLAUDE.md §3 명령 표를 "검증됨" 으로 바꾸는 근거.

### 13.3 Phase 2 — 인증·워크스페이스

원본 통과 기준: 인증·인가 테스트 통과 · 다른 워크스페이스 데이터 접근 차단 · 세션 보안 및 CSRF 검증 · DB 통합 테스트 통과.

```bash
cd apps/api && ./gradlew build                                         # [미검증·P2]
cd apps/api && ./gradlew test --tests 'com.taskflow.security.*'        # [미검증·P2]
cd apps/web && npm run lint && npm run typecheck && npm run test && npm run build   # [미검증·P2]
cd apps/web && npm run e2e                                             # [미검증·P2] E2E-00·01·03 (ko + @en 흐름은 en 프로젝트)
```

- **Phase 2 첫 작업 (D-047 로 Phase 1 에서 넘어온 것)**: 계약 게이트 ③ — networknt `json-schema-validator` 3.0.8 도입 + `ResponseSchemaValidatorSelfTest` (일부러 틀린 응답을 잡는지), `TestApi` 공용 래퍼 (E-8) 로 모든 통합 응답 검증, P-20 오퍼레이션별 허용 코드 대조, P-21 관측 코드 수집 시작, E-17 트리거 권한 실측, E-18 readiness DOWN, V-09·V-18, 프런트 I-4·I-10 (`Record<ErrorCode, …>` 소진 매핑 — 54종), Playwright API `webServer` (G-01 남은 항목).
- identity 통합 (계약 Phase 2 오퍼레이션: `getCsrfToken`, `register`, `login`, `logout`, `getCurrentUser`, `updateCurrentUser`, `changePassword`, `requestPasswordReset`, `confirmPasswordReset`): 가입 시 PERSONAL 워크스페이스 + 기본 프로젝트 + 기본 상태 4종이 **한 트랜잭션** (마지막 단계 실패 주입 E-17 로 전부 원복 + 500 `INTERNAL_ERROR` 확인), 가입 = 자동 로그인, 이메일 정규화·중복 409 `EMAIL_ALREADY_REGISTERED`, 같은 이메일 동시 가입 → 201 1건 + 409 1건 (500 없음, NFR-043), 비밀번호 정책 S-10 (400), 저장 값이 `{bcrypt}$2` 로 시작 (NFR-006), 로그인 실패 401 `INVALID_CREDENTIALS` (계정 존재·비존재 같은 응답), 로그아웃 S-03 (세션 없는 204 — D-048 A-03), `getCurrentUser` 미인증 401, 재설정 S-08 (400·fragment 링크·커밋 뒤 발송), 비밀번호 변경 S-09 (400), 시간대·로케일 변경 (V-17), `updateCurrentUser` 의 `version` 충돌 409 (TS-09, D-041 C-01), 감사 로그 (로그인 성공·실패·로그아웃·재설정·비밀번호 변경 — 민감정보 없음, D-027a).
- workspace 통합 (`createWorkspace`, `listWorkspaces`, `getWorkspace`, `updateWorkspace`, `listWorkspaceMembers`, `addWorkspaceMember`, `updateWorkspaceMember`): 구성원 추가는 가입된 이메일로만 (미가입 422 `USER_NOT_REGISTERED`, 이미 구성원 409 `MEMBER_ALREADY_EXISTS`), 추가 레이트 리밋 R-09 (`member-add:actor`), OWNER 부여·OWNER 대상 변경은 OWNER 만 (W-07), 마지막 OWNER 강등 422 `LAST_OWNER_REQUIRED` — 마지막 두 OWNER 를 동시에 강등해도 1명 이상 남음 (NFR-044), PERSONAL 제약 (W-15), `updateWorkspace`·`updateWorkspaceMember` 의 `version` 충돌 409 (TS-09 시작 — `updateWorkspaceMember` 는 D-041 C-01), 개수 상한 L-01·L-02 (D-048 A-23), 목록 정렬 동률 `id` (D-048 A-22).
- 계약 정적 검사: `VersionRequiredContractTest` (양방향 — TS-09). P-18 (`ContractSecurityCrossCheckTest`) 은 Phase 1 에 구현됐고 오퍼레이션이 구현될 때마다 대상이 자동으로 는다 — Phase 2 오퍼레이션의 401·403 이 여기서 확인된다.
- 보안: W-01 ~ W-07·W-10·W-14·W-15, C-01 ~ C-07, S-01 ~ S-10, R-01 ~ R-11, V 중 인증·오류 관련 (V-15·V-19 포함), V-12 민감정보.
- TS-01 (워크스페이스 수준), TS-15 (인증 화면의 ko/en, I-11 메일 로케일).
- 프런트 RTL: 로그인·가입·재설정·비밀번호 변경 폼 검증 메시지, 오류 코드 메시지 (`INVALID_CREDENTIALS`, `RATE_LIMITED` 의 `Retry-After` 안내, `EMAIL_ALREADY_REGISTERED`, `PASSWORD_POLICY_VIOLATION`, `PASSWORD_RESET_TOKEN_INVALID`, `CURRENT_PASSWORD_MISMATCH` — 이 세 코드는 400 이므로 400 응답도 `code` 로 메시지를 고른다), 재설정 화면이 URL fragment `#token=` 에서 토큰을 읽어 본문으로 보내는지 (쿼리로 보내지 않음 — D-044), 인증 가드 리다이렉트 (원래 URL 복귀, 외부 `returnTo` 거부), 세션 만료 안내 (FR-309), 언어 전환·저장 (FR-322, FR-323).
- E2E-01, E2E-03 (D-047).

### 13.4 Phase 3 — 프로젝트·Task

원본 통과 기준: 도메인 규칙 테스트 통과 · 잘못된 프로젝트 참조 차단 · 담당자 및 참여자 검증 · 동시 수정 충돌 테스트 통과.

명령: Phase 2 와 같음 [미검증·P3] (E2E 는 누적 + 아래 흐름).

- TS-01 (완결), TS-02, TS-03, TS-04 (생성·수정의 상태 — `INVALID_STATUS`), TS-07 (`completedAt`, `listProjects` 의 `taskCounts.progress`), TS-09 (프로젝트·Task·팀·프로젝트 구성원), TS-12 (보관 연쇄·`cause`, 계약에서 생성한 보관 Task·보관 프로젝트 쓰기 표 중 Phase 3 오퍼레이션, 보관·복원 권한 MEMBER 이상).
- 도메인: 하위 Task 깊이 1·자기 부모 금지·하위 Task 를 부모로·다른 프로젝트·없는 부모 → 422 `INVALID_PARENT_TASK` (D-017 — 부모 규칙은 모두 이 코드. **D-128 이 대신함**(WBS-04 `1b95435`): 깊이 5 까지 받고, 6단계·순환·자기 자신·다른 프로젝트·없는 부모가 422 `INVALID_PARENT_TASK` — 위 문장은 Phase 3 계획 기록), 일정 `startDate ≤ dueDate` (같은 날 허용) → 422 `INVALID_SCHEDULE`, 우선순위 허용 값·정렬 랭크 (D-016).
- 프로젝트 (`createProject` ~ `removeProjectMember`, 팀 오퍼레이션): 생성자가 명시적 MANAGER·소유자 + 기본 상태 4종 + `enforceTransitions=false`, 다른 워크스페이스 팀 → 422 `TEAM_NOT_IN_WORKSPACE`, 접근 불가 `workspaceId` → 404, 목록은 유효 권한 있는 것만·보관 제외 (`archived=true` 는 보관만), 구성원 추가는 워크스페이스 구성원만 (422 `NOT_WORKSPACE_MEMBER`, 이미 구성원 409 `MEMBER_ALREADY_EXISTS`), 팀 구성원 추가도 같은 두 코드, VIEWER 강등 시 담당 해제 (보관 Task 포함, `cause = ROLE_CHANGED`), 보관·복원 멱등, 개수 상한 L-03·L-04·L-05·L-12 (부모당 하위 Task 200 — D-049).
- **소유권 이전 (D-019b — B-09, AC-035)**: `updateProject` 의 `ownerId` 를 다른 명시적 MANAGER 로 → 200, 소유자 변경·이전 소유자의 역할은 그대로. MANAGER 가 아닌 구성원·비구성원·암묵적 MANAGER (WS OWNER/ADMIN) 에게 이전 → 422 `PROJECT_OWNER_NOT_MANAGER`, 소유자 불변. 현재 소유자의 강등 (`updateProjectMember`)·제거·탈퇴 (`removeProjectMember`, `removeWorkspaceMember`) → 422 `PROJECT_OWNER_NOT_MANAGER`, 이전한 뒤에는 2xx. **불변식 경쟁** (NFR-044, D-042): "E 에게 소유권 이전" 과 "E 를 MEMBER 로 강등" 을 배리어로 동시에 20회 → 매회 끝 상태에서 소유자가 명시적 MANAGER (SQL), 하나는 422 `PROJECT_OWNER_NOT_MANAGER` 또는 둘 다 순서대로 성공, 500 없음.
- 구성원 제거 (`removeProjectMember`, 그리고 연쇄가 필요한 `removeWorkspaceMember` — 계약상 Phase 3, D-019a·D-041 P-03): 픽스처에 **보관된 Task** 의 담당·참여를 반드시 넣는다 — 담당 해제 → 참여 행 삭제 → 멤버십 삭제 (+ 팀 소속) 가 **한 트랜잭션**, 보관 Task 포함 전부 처리, 바뀐 Task 마다 `version` 증가·활동 이력 `cause = MEMBER_REMOVED` (SQL 확인 — 조회 API 는 Phase 6)·감사 로그. 마지막 단계 실패 주입 (E-17) 으로 전부 원복 확인 (NFR-024) — **구현됨 (P3-FIX-B2)**: `task.TaskAtomicityIntegrationTest` (6 — 프로젝트 구성원 제거, 워크스페이스 구성원 제거 (보관된 프로젝트·팀 소속 포함), VIEWER 강등 (`updateProjectMember`), `archiveTask`·`restoreTask` 의 하위 Task 연쇄, `updateTask` 의 활동 이력): 동작마다 마지막 쓰기를 `support.FailureTrigger` 로 실패시켜 500 `INTERNAL_ERROR` (카나리·SQL 없음 — V-09) 와 요청 전후의 Task·참여자·활동 이력·멤버십·감사 행이 같음을 SQL 로 비교하고, 트리거를 지운 뒤 같은 요청이 성공해 실제로 행이 바뀌는지 (대조군) 본다. 구성원 제거 픽스처는 보관된 Task 의 담당·참여를 포함한다. USER 필드 값 삭제는 필드가 생기는 Phase 4 에 같은 테스트로 확장한다 (§13.5). W-08·W-09 매트릭스.
- 활동 이력 (D-027): 생성·상태·담당자·참여자·일정·부모·보관 변경이 같은 트랜잭션에 기록 — 본 변경이 실패하면 이력도 없다 (NFR-162). `cause` 는 항상 6종 중 하나 (NULL 없음 — D-048 A-02), 직접 변경은 `USER`. `description` 변경은 `oldValue`·`newValue` 가 **둘 다 null** (D-044 — 본문 두 벌 저장 금지), 제목 등 다른 텍스트는 값 기록. 조회 API 는 Phase 6.
- N+1: `listProjects`·`listTasks` 의 SQL 수가 20행·100행에서 같다 (E-19, NFR-124) — **구현됨 (P3-FIX-B2)**: `shared.infrastructure.persistence.ListSqlStatementCountIntegrationTest` (6 — `listProjects` (`taskCounts`, `sort=dueDate,desc` 포함)·`listTasks` (기본 정렬, 필터 4종 + `q` + 정렬 2키)·`listTeams` (`memberCount`)·`listWorkspaceMembers`·`listProjectMembers`·`listTeamMembers`): 결과 20행·100행 요청의 SQL 문장 수가 같다 (`support.SqlStatementCounter`). 세션 저장소 (Spring Session JDBC) 문장은 행 수가 아니라 응답 크기에 따라 +1 이 되므로 비교에서 빼고 출력에만 남긴다.
- 보안: M-01 ~ M-12, M-16 (상태 목록), W-08 ~ W-09, W-11 ~ W-13 (+ WS-ADMIN 암묵적 MANAGER 행).
- 프런트 RTL: 프로젝트 목록·상세, Task 상세·편집, 409 충돌 화면 (TS-09), 404·403 화면 (FR-347), 소유권 이전 안내 (`PROJECT_OWNER_NOT_MANAGER`), 진행률 표시 포맷 (TS-07), 로딩·빈 상태·오류.
- E2E-02, E2E-04, E2E-06 (필드 단계 제외), E2E-12 (프로젝트·Task 부분) — D-047.

### 13.5 Phase 4 — 워크플로·사용자 정의 필드

원본 통과 기준: 타입 불일치 차단 · 다른 프로젝트 필드 참조 차단 · 필수 필드 검증 · 기존 값 손상 없이 마이그레이션 및 필드 보관.

명령: Phase 2 와 같음 [미검증·P4].

- TS-04 (보관된 상태 **지정** → 422 `INVALID_STATUS`, 보관 ↔ 지정 경쟁 — D-048 A-07), TS-05, TS-06, TS-13 (NUMBER·DATETIME 경계 포함), TS-09 (상태·전환 규칙·필드·옵션 version), TS-12 (필드·상태 오퍼레이션의 보관 프로젝트 표).
- 상태 (D-015, 계약 `createWorkflowStatus`·`updateWorkflowStatus`·`archiveWorkflowStatus`):
  - 기본 상태 규칙 (오류 경계 D-048 A-16): **생성** 요청 안의 `isDefault=true` + DONE·CANCELLED 카테고리 → 400 `VALIDATION_FAILED` (`fieldErrors[].field = isDefault`, `INVALID_VALUE` — 본문만으로 판정), 저장된 DONE·CANCELLED 상태를 **수정**으로 기본 지정 → 422 `INVALID_DEFAULT_STATUS` (저장된 불변 카테고리와 비교). `isDefault=true` 로 바꾸면 이전 기본 상태의 `isDefault=false`·`version` 증가, 기본 상태 지정 경쟁 → 끝에 기본 상태 정확히 1개 (NFR-044).
  - 보관 **검사 순서** (계약 `archiveWorkflowStatus`): 활성 상태가 하나뿐인 프로젝트 (다른 3종을 먼저 보관해 만든다 — 남은 하나는 기본 상태) 에서 그 상태 보관 → 422 **`LAST_ACTIVE_STATUS`** (`INVALID_DEFAULT_STATUS` 가 아님 — 마지막 활성 상태 검사가 먼저). 다른 활성 상태가 있는데 기본 상태를 보관 → 422 `INVALID_DEFAULT_STATUS`. 결과적으로 활성 상태는 항상 1개 이상 (AC-148·AC-152).
  - 보관되지 않은 Task 가 남은 상태를 대체 없이 보관 → 422 `STATUS_REPLACEMENT_REQUIRED` + 대체 지정 시 이동 (전환 규칙 미적용, **보관되지 않은 Task 만** — 보관된 Task 는 원래 상태 유지 (D-046), Task 마다 `version` 증가·활동 이력 `cause = STATUS_ARCHIVED`·`completedAt` 갱신) + 실패 주입 원복 (E-17).
  - 대체 상태가 없음·다른 프로젝트·보관됨 → 422 `INVALID_STATUS`, 자기 자신 → 400 `VALIDATION_FAILED`.
  - **보관된 상태 자체를 수정** (`updateWorkflowStatus`) → 409 `STATUS_ARCHIVED` (지정은 422 `INVALID_STATUS` — 같은 보관 상태라도 코드가 다르다, D-048 A-16).
  - 카테고리 변경 시도 → 400 `VALIDATION_FAILED` (`UNKNOWN_FIELD`), 보관 멱등, 보관한 상태가 들어간 전환 규칙 행 삭제, 활성 상태 30개 상한 L-06.
- 전환 규칙 (P1 기능, `replaceWorkflowTransitions`): 전체 교체·멱등, `version` 필수 (project_settings — D-041 C-01, 다른 MANAGER 가 먼저 바꿨으면 409 `VERSION_CONFLICT`), `fromStatusId = toStatusId`·목록 중복 → 400 `VALIDATION_FAILED`, 없음·다른 프로젝트·보관된 상태 → 422 `INVALID_STATUS`, `enforceTransitions=true` 면 `updateTask` 의 상태 변경에서 등록되지 않은 전환 → 422 `TRANSITION_NOT_ALLOWED` (`changeTaskStatus` 는 Phase 5), 생성·보관 대체 이동에는 적용 안 됨.
- 필드: TS-13 의 정의 오류 경계 (생성 400 / 수정 422 — D-048 A-16), `fieldKey` 형식·보관 포함 유일 (409 `CUSTOM_FIELD_KEY_DUPLICATE`), 활성 50개·옵션 100개 L-07·L-08, 보관된 필드 자신의 수정·그 필드의 옵션 추가·수정·보관 → 409 `CUSTOM_FIELD_ARCHIVED`, 보관된 필드에 값 쓰기 → 422 `CUSTOM_FIELD_NOT_IN_PROJECT` (D-049), 보관된 옵션의 라벨·색 수정 허용, 필드 보관·복원 멱등·감사 로그.
- **구성원 제거 확장 (B-10, D-041 P-03)**: §13.4 의 구성원 제거 테스트 픽스처에 USER 필드 값 (보관된 Task 의 값 포함) 을 추가 — 제거 뒤 그 사람을 가리키는 USER 값 행이 0 (SQL), 바뀐 Task 마다 활동 이력 `UPDATED`(field `CUSTOM_FIELD`) + `cause = MEMBER_REMOVED`, 다른 사람을 가리키는 값은 그대로.
- 값 보존 마이그레이션 테스트 (§8) — 이 Phase 에 기존 테이블을 바꾸는 마이그레이션이 있으면 필수.
- 보안: M-16 (전환 규칙) ~ M-19.
- 프런트 RTL: 필드 설정 화면, 유형별 입력이 올바른 `{fieldId, fieldType, value}` 를 만드는지 (FR-170), 서버 오류의 `fieldErrors[].field` 를 해당 입력에 표시 — `customFieldValues.<fieldKey>` (해석 뒤 422·`CUSTOM_FIELD_REQUIRED`) 와 `customFieldValues.<제출한 fieldId>` (400·해석되지 않은 422) 를 **모두** 그 필드의 입력에 대응시키고, 배열 경로 `customFieldValues[<i>].…` 는 사용자 정의 필드 묶음 전체 오류로 (D-060), 필수 오류, 보관 필드 숨김, 상태 이름 한쪽 입력 시 다른 쪽 제안 (FR-145).
- E2E-05, E2E-06 확장 (필수 필드 단계) — D-047.

### 13.6 Phase 5 — 업무 뷰

원본 통과 기준: 리스트·칸반·간트 간 데이터 일관성 · 순환 의존성 차단 · 일정 검증 · 주요 사용자 동선 E2E 통과.

```bash
cd apps/web && npm run e2e                                             # 검증됨 (P5-T05) — ko 전체 + en 프로젝트의 @en 흐름, 25 테스트
cd apps/web && npm run e2e -- --project=en                             # @en 흐름만 다시 볼 때 (같은 설정의 일부)
cd apps/web && npm run e2e:preview                                     # 검증됨 (P5-T05) — preview 모드: 빌드 → vite preview 4175 → E2E API 8091 (§3.4)
cd apps/api && ./gradlew perfTest                                      # 검증됨 (P5-T07) — NFR-123 판정 + 기록, 8 테스트 약 1분 40초 (compose DB 불필요 — Testcontainers), 기록 build/reports/performance/*.md. CI 게이트 아님 (P-14)
```

- 리스트 (`listTasks` 완성): 필터 AND·같은 필터 반복은 OR (`unassigned=true` 는 담당자 필터와 OR — AC-091), 정렬 허용 목록 (밖이면 400 `VALIDATION_FAILED`), 정렬 마지막 키 `id` (D-048 A-22), 페이지 응답 형태 (D-011), `size` 상한 (V-01), 하위 Task 평평하게 포함, 필터·정렬이 URL 에 유지 (프런트).
- 상태 변경 `changeTaskStatus`: TS-04 완결 (없음·다른 프로젝트·보관된 상태 → 422 `INVALID_STATUS`), TS-07, 전환 규칙 422 `TRANSITION_NOT_ALLOWED`, 같은 상태면 200.
- 보드·타임라인 (`getBoard`·`getTimeline`): 열 = 활성 상태. **응답 상한 L-11** (D-048 A-04): 활성 2,001건 (Given 은 `Fixtures` 로) → 응답 2,000건 + `truncated=true`, 보드는 열 순서 → 열 안 정렬 순서로 앞에서부터 채우고 열 `taskCount` 는 실제 개수, 2,000건 이하면 `truncated=false`. 2,001번째 생성·복원은 201·200 (데이터 상한 아님).
- 일정 `changeTaskSchedule`: 두 날짜 모두 전송, 422 `INVALID_SCHEDULE`, 의존 관계와 어긋나는 일정은 거부하지 않고 타임라인 `warnings` 에 `DEPENDENCY_SCHEDULE_CONFLICT`.
- TS-08 (잠금 검증 포함, 중복 409 `DEPENDENCY_ALREADY_EXISTS`), Task 당 의존성 100 상한 L-14 (D-049).
- **마일스톤 (D-047 — B-01·B-02)**:
  - 권한: 생성·수정 (완료 처리 포함)·보관·복원 = **MANAGER** (MEMBER·VIEWER 403 — M-35·M-36), Task 연결·해제 = **MEMBER 이상** (VIEWER 403 — M-37). WS-ADMIN (암묵적 MANAGER) 은 MANAGER 와 같다.
  - 생성: 응답 `status = OPEN`, `version = 0`. 요청에 `status` 를 넣으면 400 `VALIDATION_FAILED` (`UNKNOWN_FIELD` — 생성 요청에서 `status` 제거, D-048 A-18). 활성 마일스톤 500개 상한 L-09.
  - **이미 다른 마일스톤에 연결된 Task 를 연결 → 409 `TASK_ALREADY_IN_MILESTONE`**, 자동으로 옮기지 않는다 — 원래 마일스톤 연결이 그대로인지 재조회로 확인. 여러 `taskIds` 중 하나라도 걸리면 **아무것도 연결되지 않는다** (전부 성공 또는 전부 실패 — 계약 `linkMilestoneTasks`). 먼저 해제 (`unlinkMilestoneTask`) 하면 연결된다. 이미 **이 마일스톤**에 연결된 Task 는 그대로 200 (멱등).
  - 보관된 마일스톤 수정·연결 → 409 `MILESTONE_ARCHIVED` (해제는 허용), 보관된 Task → 409 `TASK_ARCHIVED`, 다른 프로젝트·없는 Task → 422 `TASK_NOT_IN_PROJECT`, 목록 안 중복 400, 연결 안 된 Task 해제 → 404, `taskCounts.progress` (TS-07). 연결·해제는 `version` 을 받지 않는다 (증분 연산).
  - 동시성: 같은 Task 를 서로 다른 마일스톤 둘에 동시에 연결 (배리어, 20회) → 매회 하나만 200, 다른 하나 409 `TASK_ALREADY_IN_MILESTONE` (DB `UNIQUE(task_id)` 경쟁이 500 이 되지 않는다 — NFR-043).
- **뷰 일관성** `task.TaskViewConsistencyIntegrationTest`: 같은 시드에서 `listTasks` (전 페이지) 의 비보관 Task ID 집합 = `getBoard` 열의 합집합 = `getTimeline` 항목 (일정 없는 Task 포함), Task 별 상태·날짜 동일, 보관 Task 는 셋 다 제외 (TS-12).
- N+1: 리스트·보드·타임라인 (E-19, NFR-124). 성능: NFR-123 기록 (§12) — **P5-T07 결과 (2026-11-01, 연속 2회)**: `performance.BoardTimelinePerformanceTest` 의 판정 시나리오 (활성 2,000 대표 프로젝트, 워밍업 20 + 순차 200) 가 `getBoard` p95 28.7 / 33.2 ms·`getTimeline` p95 46.2 / 47.7 ms 로 **통과** (< 1,000 ms). 기록 시나리오 (활성 2,500·20,000, 간선 98,725, 연결 1,000 마일스톤) 와 `performance.DependencyAddPerformanceTest` (의존성 추가·순환 판정 문턱 모의) 의 수치·환경·문턱 권고는 §12 "Phase 5 실행 결과". 기본 `./gradlew clean build` 는 성능 테스트 없이 1,471 테스트 (넣기 전과 같음). 가드 깨뜨려 보기: 판정 기준을 1 ms 로 → 두 단언 모두 빨강 (p95 34.08·46.53 ms) → 원복 (sha1 일치, `GUARD-BREAK` 0).
- 보안: M-13 ~ M-14, M-34 ~ M-38 (클래스는 §6.9 — `Phase5*SecurityTest` 5개).
- 프런트 RTL: 리스트 (URL 상태), 칸반 키보드 대안 (K-3), 간트 키보드 대안 (K-4, ADR-009 확정 후), 즉시 반영 동작 실패 시 원위치 + 안내 (FR-348), 지연·임박 라벨 (FR-262), `truncated=true` 일 때 "일부만 표시" 안내, 마일스톤 연결 409 를 받으면 해제→연결을 한 번에 안내 (D-047).
- E2E-07·08·09 신규 (D-047) + 누적 회귀 (E2E-00 ~ 06, 12) — ko 전체 + `@en` 흐름, preview 모드 1회. 접근성 자동 점검 (axe) 을 이때 E2E 에 연결한다 (§11).
- **실행 결과 (P5-T05, 2026-11-01 — worktree, main `d1575a9` = P5-FIX-B1 반영 위, 로컬 Chromium 1280×800, 재시도 0)**: 흐름별 단계·가드는 §5.4 구현 메모, 환경·preview 절차는 §3.4 Phase 5 메모.

  | 실행 | 명령 | 결과 | teardown 증거 |
  |---|---|---|---|
  | 1회차 (19:07) | `npm run e2e` (Playwright 가 API jar 새 빌드 — B1 클래스 포함 확인 — `taskflow_e2e` 재생성·Vite 5174 기동) | **25 통과** (ko 18 + en 7), 실패·flaky·건너뜀 0, 1.2m | `39 accounts in taskflow_e2e, 0 in taskflow` |
  | 2회차 (19:08, 연속) | `npm run e2e` | **25 통과**, 실패·flaky·건너뜀 0, 1.2m | `39 accounts in taskflow_e2e, 0 in taskflow` |
  | preview (19:10) | `npm run e2e:preview` | **25 통과**, 40.6s — globalSetup 이 `4175 → 8091 → taskflow_e2e` 확인 | `39 accounts in taskflow_e2e, 0 in taskflow` + 개발 DB 따로 조회: 세 실행의 계정 0건 |

  - 개발 DB `taskflow` 에는 이 실행과 무관한 `e2e-*@taskflow.test` 130건이 남아 있다 — 전부 2026-10-25 13:49~14:19 생성(D-058 격리 전 Phase 2 잔재). 지우지 않음(개발 데이터, 사용자 판단).
  - 간헐: 중간 실행(5 워커)에서 E2E-08 둘이 실패 → 원인은 지원 코드(`locator.evaluate` 문자열 함정, §3.4) — 수정 후 `--repeat-each=3 --workers=6` 6/6, 위 세 실행 0 실패. 재시도 없이 통과.
  - 가드 깨뜨려 보기 7곳 모두 빨강 → 원복(제품 파일은 sha1 일치 확인): GB-1 원위치 단언·GB-2 리스트 일치 단언(E2E-07, 단언 쪽), GB-3 날짜 포맷 `timeZone: 'UTC'` 제거 → LA 만 빨강(E2E-08), GB-4 연결 전 확인 생략 → "요청 0건"·자동 감시 409(E2E-09), GB-5 보드 즉시 되돌리기 제거 → 거부 뒤 포커스 단언(E2E-07), GB-6 리스트가 주소의 `statusId` 무시 → 행 수(E2E-02), GB-7 순환 거부를 선택 상자 밖에 표시 → `aria-invalid`(E2E-09).
  - 단언 완화 0: 기존 spec 은 Phase 5 화면이 모두 들어온 `755aac7` 에서도 하나도 깨지지 않았다(새 spec 을 쓰기 전 기준선 실행 19/19). E2E-02 의 기존 마지막 API 단계(total 1·목록 1건)는 그대로 두고 확장 단계를 그 뒤에 붙였다.

### 13.7 Phase 6 — 협업

원본 통과 기준: 리소스 권한에 따른 파일 접근 제한 · 업로드 검증 · 댓글 및 파일 연결 무결성 · 알림 중복 생성 방지.

```bash
cd apps/web && npm run e2e                                             # 실행함 (P6-T05, 2026-11-02) — 28 테스트 (ko 21 + en 7): 25 통과·3 실패 = 전부 DEF-1 (아래)
cd apps/web && npm run e2e:preview                                     # Phase 6 에서는 아직 실행하지 않음 — DEF-1 수정 뒤 게이트 (P6-T07, Queen) 에서
cd apps/api && ./gradlew build                                         # Phase 6 백엔드 테스트 — P6-T01 ~ T03·P6-T06 이 실행 (P6-T05 범위 밖)
cd apps/api && ./gradlew perfTest                                      # P6-T07 (Queen) — 회귀 없음 확인
```

- TS-10 (비래스터 preview 422 `PREVIEW_NOT_SUPPORTED`, 삭제된 첨부 DELETE 404 — D-048 A-17), TS-11 (삭제된 댓글에 답글 409 `COMMENT_DELETED`, 이미 삭제된 댓글 DELETE 204 — D-048 A-17, 삭제 뒤 DB 본문 NULL — D-048 A-01), TS-09 (댓글 version — 삭제는 쿼리), TS-12 (댓글·첨부 오퍼레이션의 보관 표).
- 업로드 U-01 ~ U-19 (형식 거부 415 `FILE_TYPE_NOT_ALLOWED`, 빈 파일 400·파일명 정규화 — D-048 A-20, 첨부 개수 상한 — D-048 A-23, 깨진 multipart 400 — 현재 500 을 이 Phase 에서 고친다, D-049. 최상위 댓글당 대댓글 500 상한 L-13 — D-049. 크기 경계 U-08·U-09 는 실제 HTTP, U-15 는 저장소 설계에 따라).
- 댓글 첨부의 `(comment_id, task_id)` 무결성 (앱 + DB), 댓글 첨부 업로드는 그 댓글 작성자만 (VIEWER 작성자 포함 — D-044, M-30·M-31), 댓글 삭제 시 그 첨부도 소프트 삭제, 첨부 삭제 감사 로그.
- 알림 (D-026, 계약 Phase 6): 수신자 규칙 (`TASK_ASSIGNED` 새 담당자, `TASK_COMMENTED` 담당자 + 참여자, `COMMENT_REPLIED` 부모 작성자, 한 사건에서 같은 수신자 1건·`COMMENT_REPLIED` 우선, 행위자 제외 — A-26), 같은 이벤트 두 번 → 1건 (`UNIQUE(recipient_id, dedupe_key)`, 동시 생성 경쟁 포함 — NFR-043), 원 변경과 같은 트랜잭션 (원 변경이 실패하면 알림 없음 — E-17), 마감 임박·지연 작업을 두 번 실행 → 1건, 마감일이 바뀌면 새 dedupe 키 (`due_soon:<taskId>:<dueDate>`) 로 새 알림, 목록·미읽음 수·읽음·모두 읽음 (N 표).
- 활동 이력 조회 (`listTaskActivities`, M-15): Phase 3·4 에서 SQL 로 확인한 `cause` (`USER`·`MEMBER_REMOVED`·`ROLE_CHANGED`·`STATUS_ARCHIVED`·`PARENT_ARCHIVED`·`PARENT_RESTORED`) 가 API 응답에 그대로 나오고 `null` 이 없다 (D-048 A-02), `description` 변경 이력의 `oldValue`·`newValue` 가 null (D-044), 삭제된 댓글 본문이 이력에 없다.
- 보안: M-15, M-20 ~ M-33, N 표.
- 프런트 RTL: 댓글 스레드 (일반 텍스트 렌더링, 한 단계, 삭제 자리표시), 첨부 업로드·미리보기 (`previewable` 일 때만)·다운로드 화면, 업로드 거부 메시지 (`FILE_TYPE_NOT_ALLOWED` 415·`PAYLOAD_TOO_LARGE` 413·`LIMIT_EXCEEDED`), 알림 폴링 60초 + 탭이 백그라운드면 멈춤 (가짜 타이머 + `visibilitychange`, FR-287, NFR-126).
- E2E-10 (D-047), E2E-12 확장 (첨부 다운로드 URL) — **구현됨** (P6-T05, §5.4 구현 메모) + 필수 13 밖 알림 흐름 (`e2e-notifications.spec.ts`, §5.4 끝). 환경 변경 (실행마다 임시 첨부 저장소·마감 알림 작업 끔·teardown 확인) 은 §3.4 Phase 6 메모.
- **실행 결과 (P6-T05, 2026-11-02 — worktree, 기준 main `293cc48`, 로컬 Chromium 1280×800, 5 워커, 재시도 0)**:

  | 실행 | 명령 | 결과 | teardown 증거 |
  |---|---|---|---|
  | 기준선 (01:21, 새 spec 을 쓰기 전 — `293cc48` 그대로) | `npm run e2e` | 25 중 24 통과·1 실패 — E2E-04 "project overview (member)" 의 axe DEF-1 (B 가 배정 알림 1건을 가진 상태). 다른 기존 spec 은 Phase 6 화면 (댓글·첨부 섹션, 헤더 배지) 에서도 그대로 통과 | `39 accounts in taskflow_e2e, 0 in taskflow`. 이때 런처는 저장소 경로를 넘기지 않아 런처 작업 디렉터리에 빈 `data/attachments/.staging` 이 생겼다 (지움) |
  | as-is #1 (01:42) | `npm run e2e` (+ JSON 리포터) | 28: expected 25 · unexpected 3 · flaky 0 · skipped 0, 89.3 s — 실패 3건의 단언 8개 모두 DEF-1 | `44 accounts in taskflow_e2e, 0 in taskflow` · `7 rows … 7 files in the launch's store` · 런처 종료 때 `attachment store removed: … (7 files)` |
  | **최종** (07:06, 커밋 `c7503bd`) | `npm run e2e` (+ JSON 리포터) | 28: expected 25 · **unexpected 3 · flaky 0 · skipped 0**, 86.7 s — 단언 8개 모두 DEF-1 (E2E-04 1 · E2E-10 6 · 알림 흐름 1), 그 밖의 실패 0. 부하: 1분 평균 3.3 → 최고 14.4 (10코어 — 동시에 Gradle·Testcontainers 작업자 2명), 시간 초과 0 | `44 accounts in taskflow_e2e, 0 in taskflow` · `7 rows in taskflow_e2e, 7 files in the launch's store … (0 in .staging)` · `due-date reminder runs in the E2E API's log: 0` · `attachment store removed: … (7 files)`. 실행 뒤 런처 작업 디렉터리에 저장소·marker·`data/` 없음, worktree 에 첨부 파일 없음 |

  - **연속 2회 + preview 는 이 작업에서 돌리지 않았다** (Queen 지시 — DEF-1 수정 뒤 P6-T07 게이트에서). Phase 6 E2E 게이트는 **DEF-1 수정 대기**.
  - 단언 완화 0, 지운 단언 0. 기존 spec 은 고치지 않았다 (E2E-04 의 실패는 제품 결함 — 단언 유지). E2E-12 는 Phase 6 단계를 더했을 뿐이다.
  - **DEF-20261102-01 (= DEF-1) 헤더 알림 링크 — axe `label-content-name-mismatch` (serious)** · 발견 P6-T05 · E2E-04/E2E-10/알림 흐름 (`checkScreen`) · 원인 분류 `코드` (프런트, `src/features/notifications/NotificationBell.tsx` — P6-T04) · 심각도 `보통` (WCAG 2.5.3 Label in Name — 게이트 기준 serious 0 위반). 재현: 미읽음 알림이 1건 이상인 사용자로 아무 로그인 화면 → `checkScreen` (axe 4.14.0). 링크의 `aria-label` = "알림 (읽지 않은 알림 1개)" (en "Notifications (1 unread)"), 보이는 텍스트 = 배지 숫자 "1". axe 4.14 의 `isLabelContainedInName` 은 이름에서 **괄호 안을 지우고** (`removeParentheticals`) 단어 토큰으로 비교한다 → 이름 토큰 ["알림"] 이 보이는 토큰 ["1"] 을 담지 않는다; 보이는 텍스트는 화면 표시 기준 (`_isVisibleOnScreen`) 이라 배지에 `aria-hidden` 을 달아도 판정은 같다. 미읽음 0 이면 배지가 꺼져 (Indicator `disabled`) 나오지 않는다 — 그래서 P6-T04 의 RTL·기존 E2E 에서 안 보였다. 권고 방향: 보이는 숫자가 괄호 밖의 독립된 낱말로 이름에 들어가게 (예: "알림, 읽지 않음 1" / "Notifications, 1 unread" — 한국어 "1개" 는 한 낱말이라 "1" 과 다르다), 99 를 넘는 "99+" 표시도 같은 규칙으로. E2E 는 이름을 `common:header.notificationsUnread` 로 찾으므로 문구를 바꾸면 따라간다. 상태 **수정됨** (P6-FIX-F1 → main `595d606`): 이름 = "알림, 읽지 않음 {{unread}}" / "Notifications, {{unread}} unread", 99 초과는 새 키 `header.notificationsUnreadCapped` = "알림, 읽지 않음 99+ (정확히 150개)" — 배지와 이름이 같은 글자 하나(`shown`)를 쓴다. 단위 11 (ko·en × 0·1·99·100·150 + 옛 문구 대조 — axe 판정의 결정적 대용: 괄호 밖 독립 낱말), 실제 Chromium + axe 4.14.0 스크래치 확인(옛 문구 1~1234 위반, 새 문구 통과), 작업자 E2E 1회 28/28·axe serious/critical 0. 게이트 재실행 대기.
  - 가드 깨뜨려 보기 7곳 — 모두 빨강 → 원복 (`shasum -c` 9파일 OK, `git diff -- apps/web/src` 비어 있음, 커밋하지 않음). worktree (이 작업만 쓰는 사본) 에서 했다:

  | 일시 | 가드 (파일 — 무엇을 막는가) | 부순 방법 | 실패한 테스트 | 실패 지점이 기대와 일치? | 원복 확인 |
  |---|---|---|---|---|---|
  | 11-02 01:48 | GB-1 `src/features/attachments/AttachmentListing.tsx` — 래스터가 아니면 미리보기 버튼 없음 | 미리보기 조건에 `\|\| contentType === 'application/pdf'` | E2E-10 | 예 — "PDF 에는 미리보기 없음" `toHaveCount(0)`: Expected 0 · Received 2 | sha1 일치 |
  | 01:48 | GB-2 `src/features/comments/TaskComments.tsx` — 본문은 텍스트로만 (D-024) | 본문을 `dangerouslySetInnerHTML` 로 | E2E-10 | 예 — 마크업 댓글의 `toContainText(<원문>)` (문자열이 요소가 됨) | sha1 일치 |
  | 01:49 | GB-3 `src/features/attachments/permissions.ts` — 열람자는 Task 업로드 컨트롤 없음 | `canUploadTaskAttachment` 를 역할과 무관하게 | E2E-10 | 예 — 열람자 단계의 안내 문구 `toBeVisible` (업로드 버튼이 대신 나옴) | sha1 일치 |
  | 01:50 | GB-4 `src/features/notifications/api.ts` — 읽음 뒤 배지·목록을 다시 받음 | `useMarkNotificationRead` 의 `onSettled` 무효화를 끔 | 알림 흐름 | 예 — "누르면 읽음·배지 감소" 의 헤더 `알림` 링크 `toBeVisible` (배지 1 그대로) | sha1 일치 |
  | 01:51 | GB-5 `e2e/support/start-api.ts` — 첨부 저장소 = 실행 저장소 (D-076) | `TASKFLOW_STORAGE_DIR` 전달 줄 제거 | 실행 전체 (teardown) | 예 — `3 attachment rows but only 0 files in the launch's store` (API 가 런처 작업 디렉터리 `data/attachments` 에 씀 — 그 디렉터리 지움) | sha1 일치 |
  | 01:51 | GB-6 `e2e/e2e-12-unauthorized-access.spec.ts` (단언) — 외부인의 PDF preview 는 404 | 기대값을 422 로 | E2E-12 ko | 예 — `another workspace's user: preview of …pdf`: Expected 422 · Received 404 | sha1 일치 |
  | 01:52 | GB-7 `e2e/support/start-api.ts` — 마감 알림 작업 끔 (D-074) | `…DUEREMINDER_ENABLED=false` 제거 + 첫 실행 5 s | 실행 전체 (teardown) | 예 — `the due-date reminder job ran in the E2E API (1×)` | sha1 일치 |

### 13.8 Phase 7 — 통합 대시보드

원본 통과 기준: 권한이 있는 데이터만 집계 · 완료와 취소 구분 · 집계 결과의 정확성 · 대표 데이터 규모에서 조회 성능 확인.

```bash
cd apps/web && npm run e2e                                             # 검증됨 (P7-T06 게이트, Queen 2026-11-07) — 연속 2회 30/30 (ko 23 + en 7), 아래 "게이트" 표
cd apps/web && npm run e2e:preview                                     # 검증됨 (P7-T06 게이트) — 빌드 산출물로 30/30
cd apps/web && npm run e2e:render                                      # 실행함 (P7-T04) — 실제 브라우저 대량 렌더 **기록** (게이트 아님 — §13.8.1)
cd apps/api && ./gradlew perfTest                                      # 검증됨 (P7-T06 게이트) — 19 통과, NFR-122 대시보드 15 변형 p95 ≤ 13.1 ms·NFR-123 2,000 보드 33.1·타임라인 53.0 ms (§12 "Phase 7 실행 결과" 1·2단계 — 작업자 수치). CI 게이트 아님
```

- TS-14, TS-07 (완결), TS-12 (완결 — 대시보드 제외).
- **집계 정확성 오라클**: 시드 정의로부터 테스트가 직접 계산한 기대값 (같은 SQL 재사용 금지) 과 응답 수치 일치 — `TaskCounts` (`total`·`notStarted`·`inProgress`·`done`·`cancelled`·`overdue`·`dueSoon`·**`progress`** — 서버 값, 분모 0 이면 `null`), 상태별·담당자별 집계 (`getProjectDashboard`), 지연·임박 (사용자 시간대 경계 `today`·`today + dueSoonDays`·그 다음 날 — §3.2, 응답의 `today`·`dueSoonDays` 확인), 내 업무 기본 정렬 `dueDate,asc` (null 마지막), 지연 목록 `assigneeId` 필터.
- N+1: 대시보드 오퍼레이션 (E-19). 성능 §12 — 활성 Task 2,000 초과 프로젝트 시나리오 포함 (D-048 A-04), 결과 기록.
- 보안: M-39 ~ M-40, V-14.
- 프런트: 진행률 **표시** (서버 `progress` 를 정수 % 로 반올림, `null` 이면 "—", 화면이 다시 계산하지 않음 — TS-07). 예정 파일 `tests/lib/progress.test.ts` 는 만들지 않고 기존 `format.test` + P7-T02 의 RTL 로 대신한다 (D-082). E2E 는 화면 값 = 시드로 계산한 값 (E2E-11 40 %·44 %·0 %·"—").
- E2E-11 (D-047), E2E-02 확장 ("내 업무") — **구현됨** (P7-T04, §5.4 구현 메모). 환경·방식 메모는 §3.4 "Phase 7 반영".
- **실행 결과 (P7-T04, 2026-11-07 — worktree, 기준 main `61e6575`, 로컬 Chromium 156 (Playwright Desktop Chrome 장치 — 1280×720), 5 워커, 재시도 0. 같은 시각 다른 worktree 에서 보안·성능 작업자의 Gradle·Testcontainers 작업이 돌았다)**:

  | 실행 | 명령 | 결과 | teardown 증거 |
  |---|---|---|---|
  | 기준선 (05:59, 새 spec 을 쓰기 전 — `61e6575` 그대로) | `npm run e2e` (+ JSON 리포터) | 29: expected 29 · unexpected 0 · flaky 0 · skipped 0, 109.0 s — 로그인 뒤 `/` 가 실제 대시보드인데도 기존 spec 은 고칠 것 없이 통과 (고친 기존 단언 0). 부하 1분 평균 3.98 → 17.65 | `45 accounts in taskflow_e2e, 0 in taskflow` · `6 live rows … 6 files in the launch's store (0 in .staging)` · `due-date reminder runs …: 0` · `attachment store removed: … (6 files)` |
  | 전체 #1 (11:31, `9e9b431`) | `npm run e2e` (+ JSON) | 30: expected 30 (ko 23 + en 7) · unexpected 0 · flaky 0 · skipped 0, 115.8 s. axe 112검사 serious/critical 0. 부하 3.97 → 23.56 | `48 accounts in taskflow_e2e, 0 in taskflow` · `6 live rows … 6 files (0 in .staging)` · reminder 0 · `store removed (6 files)` |
  | preview (11:34, `9e9b431`) | `npm run e2e:preview` (+ JSON) | 30: expected 30 · unexpected 0 · flaky 0 · skipped 0, 60.7 s (빌드 산출물 4175 → 8091 → `taskflow_e2e`, 격리 확인 통과). axe 112검사 serious/critical 0. 부하 11.24 → 13.65 | `48 accounts in taskflow_e2e, 0 in taskflow` · 6 rows / 6 files · reminder 0 · `store removed (6 files)`. 개발 DB `taskflow` 의 e2e 계정 130 — 실행 전·후 같음 (최신 2026-10-25, D-072 의 잔재) |
  | 렌더 기록 (11:36) | `npm run e2e:render` | 1 passed, 52.3 s — 수치는 §13.8.1 | `2 accounts in taskflow_e2e, 0 in taskflow` · `100 live rows … 100 files` · reminder 0 · `store removed (100 files)` · `the bulk seed is removed: database taskflow_e2e recreated empty` |
  | **최종** (11:39, `c1c98fe` — 전체 #1 뒤 E2E-11 에 키보드 경로 추가) | `npm run e2e` (+ JSON) | 30: expected 30 (ko 23 + en 7) · **unexpected 0 · flaky 0 · skipped 0**, 143.9 s, 재시도 0. axe 112검사 serious/critical 0. 부하 6.28 → **26.28** (가장 긴 E2E-05 56.0 s — 기본 제한 60 s 에 가깝다, §13.8 미해결) | `48 accounts in taskflow_e2e, 0 in taskflow` · `6 live rows … 6 files (0 in .staging)` · reminder 0 · `store removed (6 files)` |

  - **게이트 (P7-T06 — Queen, 2026-11-07 18:31~18:50, main `3cffcb9` — P7-FIX-F1·B1 포함, 다른 작업자 없음)**:

  | 실행 | 명령 | 결과 | teardown 증거 |
  |---|---|---|---|
  | #1 (18:35) | `npm run e2e` | 30 passed (1.6m) — unexpected·flaky·skipped 0, 재시도 0, E2E-05 42.0 s. 부하 12.7 → 16.7 | `48 accounts in taskflow_e2e, 0 in taskflow` · `6 live rows … 6 files (0 in .staging)` · reminder 0 · `store removed (6 files)` |
  | #2 (18:37) | `npm run e2e` | 30 passed (1.5m) — 같은 조건, E2E-05 39.1 s. 부하 16.7 → 19.9 | 같음 |
  | preview (18:38) | `npm run e2e:preview` | 30 passed (55.5 s), E2E-05 26.1 s | 같음 |

  - **연속 2회는 P7-T04 작업에서 돌리지 않았다** (게이트에서 Queen — 위 표). 단언 완화 0, 지운 단언 0, 기존 spec 수정은 E2E-02 뒤에 Phase 7 단계를 붙인 것뿐 (제목 끝에 "; a to-do due on today + 3 …" 를 더함 — Phase 5 확장 때와 같은 방식).
  - 가드 깨뜨려 보기 7곳 — 모두 빨강 → 원복 (worktree — 이 작업만 쓰는 사본, 제품 파일은 건드리지 않고 **테스트의 기대값·도우미**를 일부러 틀리게; GB-1 ~ GB-6 은 `git checkout` 뒤 `shasum -c` 2파일 OK, GB-7 은 커밋 전 편집이라 줄을 되돌린 뒤 `git diff` 가 키보드 변경만인지 확인, `GUARD-BREAK` 표시 0):

  | 일시 | 가드 (파일 — 무엇을 지키는가) | 부순 방법 | 실패한 테스트 | 실패 지점이 기대와 일치? | 원복 확인 |
  |---|---|---|---|---|---|
  | 11-07 11:28 | GB-1 `e2e-11` `countsOf` — 보관 Task 는 세지 않는다 (D-018) | 기대값 계산에서 보관 제외를 뺌 | E2E-11 | 예 — 대시보드 타일 `definition`: Expected 15·3·…·2 · Received 14·2·…·1 | sha1 일치 |
  | 11:28 | GB-2 `e2e-11` `countsOf` — 늦은 완료·취소는 지연이 아니다 (AC-262) | 지연 판정에서 상태 분류 조건을 뺌 | E2E-11 | 예 — 지연 타일: Expected 3 · Received 1 | sha1 일치 |
  | 11:29 | GB-3 `e2e-11` `expectNowhereOnScreen` — 문서 전체 검사가 실제로 잡는다 | 숨겨야 할 목록에 화면에 있는 P1 이름을 넣음 | E2E-11 | 예 — `"출시 준비 …" must not be anywhere on the dashboard` | sha1 일치 |
  | 11:29 | GB-4 `e2e-11` "내 담당만" — `assigneeId` 로 내 것만 (AC-266) | 켠 뒤에도 C 의 행을 기대 | E2E-11 | 예 — 지연 표 rowheader: Expected 2 · Received 1 | sha1 일치 |
  | 11:30 | GB-5 `e2e-11` 자정 가드 — 시드의 날 ≠ 서버 오늘이면 분명한 메시지로 멈춘다 | 가드에 `today − 1` 을 넘김 | E2E-11 | 예 — `before the dashboard: the server's today for this account is 2026-11-07, but the seed was made for 2026-11-06 — midnight passed …` | sha1 일치 |
  | 11:30 | GB-6 `e2e-02` — `today + 3` 은 임박 (경계 포함, D-026a) | 마감일을 `today + 4` 로 | E2E-02 ko | 예 — 내 업무 마감일 칸: Expected "마감 임박" · Received "2026. 11. 11." | sha1 일치 |
  | 11:38 | GB-7 `e2e-11` 키보드 경로 — 포커스 + Space 가 스위치를 끈다 (K-6) | Space 대신 Tab | E2E-11 | 예 — `toHaveURL`: Expected `/` · Received `/?overdueMine=true` | 줄 되돌림, `git diff` = 키보드 변경만 |

  - **찾은 것 (제품 — 고치지 않고 보고)**:
    - **F-1 (결함 후보 · 성능 · 기록)** — 2,000 카드 보드: 빌드 산출물에서도 보드 응답 뒤 1.28 s 를 브라우저가 쓰고 그중 한 긴 작업이 0.92 s (그동안 입력 불가), 카드 상태 메뉴 열기 255 ms (Event Timing 216 ms — INP 기준 "개선 필요" 200~500 ms), 스크롤 p95 33 ms (≈ 47 fps). Chromium 의 스크립트 시간 1,053 ms ≫ 레이아웃 143 ms·스타일 169 ms 라 React 렌더 비용이 지배한다 — D-068 의 추정 원인 (카드마다 Mantine `Menu`) 과 맞지만 이 기록만으로 원인을 확정하지는 않는다. 같은 실행에서 간트 (2,000 막대 — 가상화)·댓글 페이지는 응답 뒤 44 ms·226 ms, 스크롤 60 fps. M4 10코어·부하 ~11 기준이라 느린 기기에서는 몇 배일 수 있다. 소유: frontend (P5-T03 의 보드). 권고 후보: 메뉴를 처음 열 때 만들기 (D-068 남긴 위험) → 같은 명령으로 다시 재서 비교.
    - **F-2 (요구사항 ↔ 구현 공백) — 해소** (P7-FIX-F1 `2ed3a8c` — 지연·임박 수가 해당 목록 링크, D-085·D-088) — AC-267 의 "화면(SCR-04)의 수를 누르면 해당 목록으로 이동": 내 담당 타일은 `dt`/`dd` 숫자일 뿐 링크·버튼이 아니다 (영역의 "내 업무 모두 보기" 링크 하나뿐). E2E-11 (AC-265) 의 실패는 아니고 P7-T02 카드 문구에도 없다 — 받아들일지 (AC 정정) 구현할지 Queen 판단.
  - **위험 (기록)**: 기계 부하가 높을 때 가장 긴 흐름이 기본 제한 60 s 에 다가간다 — E2E-05 45.4 s (기준선) · 47.8 s (전체 #1) · 28.1 s (preview) · **56.0 s** (최종, 부하 26). E2E-11 은 `test.setTimeout(150_000)` 으로 32.1 · 14.5 · 40.0 s. 게이트의 연속 실행에서 E2E-05 가 시간 초과로 실패하면 재시도로 감추지 말고 부하·시각과 함께 결함으로 기록한다 (E2E-05 의 제한을 늘릴지는 Queen 판단 — 이 작업에서는 바꾸지 않았다).
  - 미검증 (이 작업): SCR-04 의 "프로젝트 0" 빈 상태 (가입이 기본 프로젝트를 만들어 E2E 로는 닿지 않는다 — RTL), 폴링 120초·숨은 탭 멈춤 (RTL 가짜 타이머 — P7-T02), 대시보드의 오류·로딩 상태 (RTL), Firefox·WebKit (Phase 8), "완료·취소 포함" 스위치의 키보드 경로.

#### 13.8.1 실제 브라우저 대량 렌더 기록 (P7-T04 — 게이트 아님, D-072·D-081)

- **명령**: `cd apps/web && npm run e2e:render` (`e2e/render/run-render.ts` → preview 실행기: `npm run build` → E2E API (`taskflow_e2e` 재생성, 임시 첨부 저장소, 마감 작업 끔) → `vite preview` 4175 → Playwright (`e2e/render/playwright.render.config.ts` — Chromium 1, 워커 1, 재시도 0, 같은 globalSetup/globalTeardown 격리 확인) → 서버 종료 → 8091 이 비면 `taskflow_e2e` 를 런처의 가드된 재생성으로 비움). 기본 `npm run e2e` 는 이 파일을 모으지 않는다 (`*.render.ts`). 개발 서버로 재려면 `E2E_BASE_URL=http://localhost:5174 E2E_STACK=e2e npx playwright test -c e2e/render/playwright.render.config.ts` (E2E 런처·개발 서버를 먼저 띄움 — 개발 빌드라 느리다, 비교용).
- **시드 (API, 새 계정 하나 — DI-9)**: 프로젝트 하나에 활성 Task **2,000** (보드·타임라인 응답 상한 — D-048 A-04), 기본 상태 4개에 500씩, 전부 일정 있음 — 100 줄 × 20 단계, 각 Task 가 같은 줄의 앞 Task 를 기다린다 (**의존성 1,900**, 충돌 0 — 후행 시작 = 선행 시작 + 8일 > 선행 마감 + 5일); 다른 프로젝트의 Task 하나에 **꽉 찬 댓글 페이지** — 최상위 댓글 20 (한 페이지 `COMMENTS_PAGE_SIZE`) × 답글 5 + 댓글마다 PNG 5 (320×240) = 첨부 100 (Task 상한 — D-048 A-23), 전부 미리보기 가능. 측정 전에 API 로 확인: 보드 `truncated=false`·열마다 500, 타임라인 Task 2,000·의존성 1,900·경고 0, 댓글 20, 첨부 100. 시드 시간 (같은 실행): Task 14.6 s · 의존성 19.4 s · 댓글·파일 2.3 s.
- **측정 방법** (페이지 안 `performance.now()` = 이동 시작부터의 ms, `addInitScript` 로 PerformanceObserver 를 먼저 건다):
  - **불러오기**: 주 API 응답의 `responseEnd` (Resource Timing) → 화면이 시드 전부를 담은 첫 애니메이션 프레임 (보드: `li[data-task-id]` 2,000 개 · 간트: 화살표 `path` 1,900 개 + 첫 행의 막대 · 댓글: `article` 120 개 + "미리보기: …" 버튼 200 개) → 그다음 프레임 (그 프레임의 레이아웃·페인트가 끝난 뒤 — "painted"). 그 사이의 긴 작업 (Long Tasks API), Chromium 카운터 (CDP `Performance.getMetrics` 의 Script·Layout·RecalcStyle·Task 시간 — 이동 직전 → painted 의 차이), 요소 수, 강제 GC 뒤 JS 힙 (CDP — `performance.memory` 는 값이 뭉개져 쓰지 않음).
  - **스크롤**: 스크롤 상자 (보드·댓글은 문서, 간트는 `.tf-gantt-scroller`) 를 애니메이션 프레임마다 일정 거리 (400 px · 간트 360 px = 10행) 씩 맨 위에서 맨 아래까지 옮기며 프레임 간격을 잰다 (60 Hz = 16.7 ms). 간트는 맨 위에서 마지막 행으로 한 번에 건너뛴 뒤 그 행의 막대가 그려질 때까지도.
  - **상호작용**: 실제 클릭 (Playwright 마우스) 의 `pointerdown.timeStamp` → 결과가 화면에 있는 프레임의 다음 프레임 + 그 누름의 Event Timing 최대 길이 (입력 지연 + 처리 + 다음 페인트, 16 ms 이상만 기록). 보드: 첫 카드의 "상태 변경" 메뉴 · 간트: "주" 척도 (화살표 전부 다시 그림) · 댓글: 첫 이미지의 미리보기 대화상자 (`img` 디코드 완료).
- **결과 (빌드 산출물 — 2026-11-07 11:36:24 ~ 11:37:14 KST)**. 기계: Apple M4 (10코어)·메모리 16 GB·macOS (Darwin 27.2.0)·Chromium 156.0.8078.4 headless·뷰포트 1280×720·Node 24.16.0. 부하 (1분 평균): 시작 8.8 → 끝 11.3 (다른 worktree 의 Gradle·Testcontainers 작업과 겹침 — 숫자는 참고값):

  | 시나리오 | 주 API 응답 끝 (크기) | 화면 완성 painted | 응답 뒤 브라우저 시간 | 긴 작업 (개수 · 합 · 최대) | Script · Layout · Style (ms) | 요소 · 힙 | 스크롤 (프레임 · 평균 · p95 · 최대 · 50 ms 초과) | 상호작용 (화면까지 · Event Timing) |
  |---|---|---|---|---|---|---|---|---|
  | 보드 2,000 카드 | 277 ms (1.73 MB) | 1,553 ms | **1,276 ms** | 2 · 1,235 · **921** ms | 1,053 · 143 · 169 | 63,106 · 155 MB | 209 · 21.2 · **33.4** · 33.5 ms · 0 | 상태 메뉴 열기 **255 ms** · 216 ms |
  | 간트 2,000 막대 + 화살표 1,900 | 257 ms (2.08 MB) | 301 ms | 44 ms | 0 | 79 · 6 · 16 | 2,583 · 9.9 MB | 199 · 16.7 · 16.8 · 16.8 ms · 0 · 마지막 행으로 점프 49.5 ms | "주" 척도 30 ms · 16 ms 미만 |
  | 댓글 페이지 (댓글 20 · 답글 100 · 미리보기 200) | 194 ms (126 KB — 댓글·첨부 두 응답) | 419 ms | 226 ms | 2 · 162 · 89 ms | 253 · 17 · 30 | 7,364 · 29 MB | 74 · 16.7 · 16.7 · 16.8 ms · 0 | 미리보기 열기 80 ms · 56 ms |

  - 개발 서버 (개발 빌드 — React 개발 모드) 로 잰 시험 두 번 (11:23·11:26, 부하 5~11, 참고): 보드 painted 3,705·4,598 ms (응답 뒤 3,025·3,975 ms, 긴 작업 최대 2,608·2,848 ms, 메뉴 열기 332·912 ms), 간트 552·1,315 ms (응답 뒤 105·119 ms), 댓글 599·988 ms — 개발 빌드는 빌드 산출물보다 1.4~4배 느리고 (보드 2.4·3배) 부하에 따라 크게 흔들린다. 판정은 빌드 산출물 수치로 한다.
  - 해석: 간트는 가상화 덕에 2,000 막대·1,900 화살표에서도 응답 뒤 50 ms 안에 그리고 60 fps 로 스크롤한다 (ADR-009 의 "대량 렌더" 위험은 이 규모에서 나타나지 않음). 댓글 페이지도 문제없다. **보드만 결함 후보** (§13.8 F-1). 게이트가 아니므로 Phase 7 판정에는 넣지 않는다 (D-081 — 수정 라운드 또는 Phase 8).
- **WBS 기록 (WBS-13 — 같은 파일의 두 번째 테스트, AC-389 의 렌더 부분)**: 새 계정 하나의 프로젝트에 Task **2,000** — 최상위 6 × 가지 4 로 5단계를 너비 우선으로 채워 2,000 에서 자름 → 단계별 6 · 24 · 96 · 384 · 1,490, 잎 1,501 (전부 날짜 있음) · 요약 499 (날짜는 잎에서 집계 — D-129). 최상위는 하나씩 차례로 만든다 (동시에 만들면 WBS 순서 = 도착 순서 — 첫 실행이 그 시드 확인에서 멈췄다). 측정 전에 `getTaskTree` 로 순서·단계 수 확인. 같은 측정 방법으로 리스트 (트리 모드 — 트리그리드) 와 간트 (요약 막대 포함): 불러오기 (시드 전부가 화면 모델에 있는 첫 프레임), 스크롤, 마지막 행으로 점프, 첫 최상위 행 접기 (실제 클릭 — 펼침 단추). 시드 29.7 s.
- **결과 (빌드 산출물 — 2026-12-08 00:01:09 ~ 00:01:47 KST, worktree `T-20261207-232118-db04`, `npm run e2e:render` 2 passed 1.2m — 첫 기록 34.6 s · WBS 기록 38.0 s)**. 기계·브라우저·뷰포트는 위와 같음. 부하 (1분 평균): 시작 5.0 → 끝 5.0 (참고값):

  | 시나리오 | 주 API 응답 끝 (크기) | 화면 완성 painted | 응답 뒤 브라우저 시간 | 긴 작업 | Script · Layout · Style (ms) | 요소 · 힙 | 스크롤 (프레임 · 평균 · p95 · 최대 · 50 ms 초과) | 상호작용 (화면까지 · Event Timing) |
  |---|---|---|---|---|---|---|---|---|
  | 리스트 트리그리드 2,000행 · 5단계 | 197 ms (2.08 MB) | 238 ms | 41 ms | 0 | 106 · 16 · 8 | 1,112 · 12.1 MB | 199 · 16.7 · 16.7 · 16.8 ms · 0 · 마지막 행으로 점프 49.8 ms | 첫 최상위 접기 (340행 숨김) 30 ms · 16 ms 미만 |
  | 간트 2,000 막대 (요약 499 포함 — 첫 화면에 요약 막대 7) | 144 ms (2.01 MB) | 174 ms | 30 ms | 0 | 68 · 4 · 5 | 720 · 10.0 MB | 199 · 16.7 · 16.8 · 16.8 ms · 0 · 마지막 행으로 점프 44.9 ms | 첫 최상위 접기 (340행 숨김) 36 ms · 48 ms |

  - 해석: 트리그리드도 간트처럼 가상화돼 (요소 1,112 개) 2,000행·5단계에서 응답 뒤 50 ms 안에 그리고 60 fps 로 스크롤한다. 결함 후보 없음. 게이트가 아니다 (기록만). 원본 출력: `JF/runtime/reports/T-20261207-232118-db04/render/`.

#### 13.8.2 README GIF 기록 (README-01 — 게이트 아님, D-135)

- **명령**: `cd apps/web && npm run readme:gifs` (먼저 `docker compose up -d --wait` — E2E API 가 compose MariaDB 를 쓴다). 하나만 다시: `npm run readme:gifs -- -g "08-"` (`--` 뒤 인자는 `playwright test` 로 간다 — 장면들은 한 실행에서 시드한 데이터 하나를 함께 쓰므로 하나만 다시 녹화한 장면은 전체 실행과 다른 데이터(예: WBS 코드 — 07 은 06 의 순서 변경 뒤 상태를 본다)를 보일 수 있다; GIF 끼리 맞추려면 전부 다시). `e2e/readme/run-readme.ts` → preview 실행기 (`npm run build` → E2E API 8091·`taskflow_e2e` 재생성 → `vite preview` 4175) → Playwright (`e2e/readme/playwright.readme.config.ts`) → 8091 이 비면 가드된 `resetE2eDatabase()` 로 `taskflow_e2e` 를 빈 상태로 다시 만든다. 개발 DB `taskflow`·5173·8090 은 쓰지 않는다. E2E 한 번에 하나 규칙(D-058 — 포트·`taskflow_e2e` 하나)과 기계 전체 테스트 묶음 2 개 한도에서 이 실행도 하나로 센다.
- **게이트가 아니다**: 기록이다 (`e2e:render` 와 같다 — D-081·D-085). CI·팩토리 게이트의 `integration_test`(= `CI=1 npm run e2e`)에 없고, 기본 `npm run e2e` 는 `*.capture.ts` 를 모으지 않는다 (README-01 의 `npx playwright test --list` "Total: 151 tests in 23 files" — FU-01 뒤 153, E2E-03 새 테스트 때문; UX-01 뒤 155 → 주기 2 뒤 159, E2E-15 새 테스트 때문 — D-138; FU-02 뒤 161, E2E-15 새 테스트 때문 — D-139; F-FU02-3 뒤 173, E2E-04·E2E-06 을 테스트 넷씩으로 나눴기 때문 — D-142). 캡처 스펙의 단언은 장면이 맞게 녹화됐는지 보는 것이지 제품 판정이 아니다.
- **인코더 단위 테스트는 게이트 안**: `tests/e2e-readme/gif.test.ts` 10 개는 기본 `npm run test` 에 들어간다 (README-01 개발 실행 1832 = 1822 + 10 — 주기 2 에 코드 크기 경계 테스트 1 개를 더함). 인코더를 일부러 부숴 실패를 확인했다 (§14.2 방식 — 코드 크기 증가 한 칸 어긋남 4 실패 · 4096 에서 clear 없음 1 · 잘라 낸 영역의 투명 없음 2 · 0행 변경 무시 1 · 영역 maxY 한 칸 어긋남 3, 되돌린 뒤 9/9 — 팩토리 `runtime/reports/T-20261211-180353-0cca/progress.md` Part A1). 주기 2 (리뷰 R2): 데이터가 코드 크기 경계(디코더가 마지막 코드 뒤에 한 비트 넓히는 곳)에서 끝나면 END 도 넓힌 폭으로 쓴다 — 테스트 디코더는 END 를 자기 폭으로 읽고 그 뒤에 0 채움 비트만 허용하며, 경계에서 끝나는 앞부분을 모두 (`9 → 10` 포함) 다시 풀어 본다. END 앞의 넓힘을 빼면 이 테스트가 "LZW data ended without an end code" 로 실패하고 (1 실패), 되돌리면 10/10.
- **결과 (README-01 주기 2 전체 실행 — 고친 인코더로 GIF 14 개를 모두 다시, 2026-12-11 11:45 ~ 11:50 UTC, worktree `T-20261211-180353-0cca`)**: exit 0, "14 passed (4.5m)", 격리 줄 "web http://localhost:4175 → API http://localhost:8091 → database taskflow_e2e (11 Flyway migrations applied)", 런처 "the demo data is removed: database taskflow_e2e recreated empty". GIF 14 개 합 5,950,883 B (5.68 MiB — 상한 20 MB), 가장 큰 것 `10-settings.gif` 971,448 B (상한 3 MB), 모두 `GIF89a`·NETSCAPE2.0 (반복 0)·여러 프레임, 모든 프레임이 엄격한 LZW 풀기(END 를 디코더 폭으로, 뒤는 0 채움만)를 통과. 파일별 프레임·길이·크기는 progress.md "Cycle 2" 표.
- **GIF 12 다시 (FU-01 — D-136, 2026-12-12 01:41 UTC 시작, worktree `T-20261212-101134-4fd3`)**: 장면 12 가 붙여넣은 뒤 *Header row on or off* 를 누르지 않는다 (붙여넣은 새 표가 이미 머리 행 — 첫 행 `th` 3 을 단언하고 1.6 초 보인다). `npm run readme:gifs -- -g "12-"` exit 0, "1 passed (27.5s)", 같은 격리 줄, 끝난 뒤 `taskflow_e2e` 를 비움. `12-wiki-editor.gif` 318,733 B (전 329,246 B) · 93 프레임 · 19.2 초 · `GIF89a`·NETSCAPE2.0 (반복 0). 다른 13 개는 `a1d68a9` 와 바이트가 같다 (GIF 14 개 합 5,940,370 B — 5.67 MiB). `gif-still.ts` 로 붙여넣은 직후 (머리 행이 보임) 와 Markdown 원문 (GFM 표, 평탄화 대화상자 없음) 두 장면을 확인했다. 하나만 다시 녹화했으므로 장면 12 의 데이터는 전체 실행과 다를 수 있다 (위 "명령").

### 13.9 Phase 8 — 안정화·배포 준비

원본 통과 기준: 전체 빌드 성공 · 필수 테스트 성공 · 중요 보안 결함 미해결 아님 · 신규 DB 설치 및 마이그레이션 검증 · 실제 실행 방법 문서화 · 미완성 기능과 운영상 한계 명시.

```bash
# 이전 Phase 의 명령 전부 +
cd apps/web && npm run e2e                                             # [검증·P8-FIX-F5 2026-11-17] ko 66 + en 67 = 133 모두 통과 (unexpected 0 · flaky 0 · skipped 0 · 최대 retry 0 — 131 + DEF-20261116-01 강제 경쟁 테스트 1 × ko·en) · 이전 P8-FIX-F4 주기 2 131 모두 통과 (단언만 더해 수 같음) · 그 전 주기 1 게이트 (12차) 130 통과 + K-2 ko 1 실패 (DEF-20261116-01 의 포커스 가둠 경쟁 — §11) · 주기 1 131 모두 통과 (125 + 추가 테스트 3 × ko·en: F1 Esc·1280 경계 포커스, F3 보조 터치 대상, F7 비밀번호 칸 7 개) · 이전 P8-FIX-F3 주기 2 125 모두 통과 (113 + 묶음 2 개를 화면마다 8 개로 나눠 +6 × ko·en; 주기 2 는 K-6 에 단언 1 줄만 더해 수 같음) · 이전 P8-FIX-F3 주기 1 125 모두 통과 · P8-FIX-F2 ko 56 + en 57 = 113 모두 통과 (기대 실패 0 — `test.fail()` 없음, unexpected 0 · flaky 0 · skipped 0 — 109 + 리뷰 반영 추가 테스트 2 건 × ko·en) · 이전 P8-FIX-F1 109 (통과 103 + DEF 기대 실패 6) · P8-T12 109 (통과 101 + 기대 실패 8) · P8-T13 47 passed
cd apps/web && E2E_CROSS_BROWSER=1 npm run e2e -- --project=firefox-smoke --project=webkit-smoke   # [검증·FU-02 2026-12-18] NFR-142 — 원격 샌드박스(E2E_SERVICES=sandbox)·CI=1 로 6 통과 (42.7 s — 엔진마다 E2E-00 2 + @cross-browser-smoke 1, Firefox 157.0·WebKit 27.2, D-139) · 그 전 [미검증·P8-T13] 프로젝트 정의됨 (opt-in), 브라우저 내려받기 승인 없음
cd apps/web && E2E_BASE_URL=http://localhost:8088 npm run e2e          # [미검증·P8] compose 풀스택 (기동 명령은 devops 정의)
cd apps/api && ./gradlew perfTest                                      # [미검증·P8] NFR-122·123 재측정 기록
```

- **실행 기록 (P8-T13, 2026-11-10, worktree `jf/T-20261110-085758-68c0`, base `babd737`)**: `cd apps/web && CI=1 npm run e2e` — 47 tests (ko 23 + en 24, 워커 5), **47 passed**, retries 0 · flaky 0, 벽시계 131 s (Playwright 2.2m — 팩토리 게이트 명령 제한 900 s), 시작 load 4.7. teardown: `72 accounts in taskflow_e2e, 0 in taskflow` · 첨부 8행·8파일 (실행 저장소, API 종료 때 삭제) · 마감 알림 0. 그 전 실행 2회 (같은 날): ① 46/47 — E2E-09 [en] axe `label-content-name-mismatch` [serious] 4화면 = **화면 결함** (마일스톤 목록 버튼의 보이는 글자 "Linked tasks"·"Mark completed" 가 en 접근 이름에 없음, ko 는 포함) → Queen 범위 확장으로 `src/i18n/en/milestone.json` 의 `list.showTasksFor` "Linked tasks of '{{name}}'"·`list.completeFor` "Mark completed: '{{name}}'" 두 값만 고침 (키·ko·컴포넌트·axe 단언 불변, 같은 파일의 다른 `*For` 는 이미 보이는 글자 포함) · ② 46/47 — 시작 load **77** (다른 작업자 Gradle) 에서 E2E-02 [ko] 의 링크 클릭 뒤 `toHaveURL` 5 s 초과 1건 (이 카드가 바꾸지 않은 spec — load 4.7 의 ③ 과 그 전 load 2.9 실행에서는 통과; 고부하 시간 초과로 기록, 재시도 설정 없음 그대로). E2E-04 (D-101 axe 불안정): `checkScreen` 이 렌더된 Mantine Transition 요소의 불투명·연속 3 프레임 정지를 기다리도록 고친 뒤 `--repeat-each=3 --workers=1` ko 3 + en 3 연속 통과.
- **실행 기록 (P8-T12, 2026-11-13 19:26 ~ 19:31 KST, worktree `jf/T-20261110-192245-a08e`, HEAD `415bcbc` — 테스트 코드는 이 기록의 커밋과 같음)**: `cd apps/web && CI=1 npx playwright test --reporter=list,json` (= `CI=1 npm run e2e` 에 JSON 보고서만 더함, C-6 대기 래퍼 `t12-e2e.sh full-1`) — **109 tests (ko 54 + en 55, 워커 5) 모두 기대대로**: 통과 101 + 기대 실패 8 (`test.fail()` DEF 4건 × ko·en — DEF-20261113-01·02·04·05, §11), **unexpected 0 · flaky 0 · retries 0**, 벽시계 312 s (Playwright 5.2m — 게이트 제한 900 s 안). teardown: `164 accounts in taskflow_e2e, 0 in taskflow` · 첨부 14행·14파일 (실행 저장소, API 종료 때 삭제) · 마감 알림 0 · 격리 확인 (`9 Flyway migrations applied`). 새 spec 62 = `p8-screens` 20 · `p8-viewports` 16 · `p8-keyboard` 20 · `p8-wave7` 6 (이전 47 그대로 통과). 프런트: `npm run lint` 0 · `npm run typecheck` 0 · `npm run test` 71 파일 **876 통과**. 개발 중 대상 실행 (래퍼 로그 `JF/runtime/reports/T-20261110-192245-a08e/e2e-logs/`): viewports-1·2·vpkb-3·kbw7-4 의 실패는 모두 테스트 자체 (메뉴가 열린 채 스크롤 → Mantine `hideDetached` 로 숨음, 다른 층끼리 겹침 판정, 읽음 204, 콤보박스 선택 색인, `—` 두 곳 등 — 고친 뒤 kbw7-5 26/26) 와 위 DEF 로 분류했다.
- **실행 기록 — 리뷰 반영 (P8-T12 주기 2, 2026-11-13 20:10 ~ 20:14 KST, 같은 worktree, 테스트 코드는 이 기록의 커밋과 같음)**: 리뷰 R1 ~ R5 반영 — `test.fail()` 을 DEF 단언 바로 앞으로 (그 앞에 `expect(watch.report()).toEqual([])`), axe 주석 "other" 를 규칙 ID 로, 안쪽 스크롤 면제를 보드 열·간트·`Table.ScrollContainer` 로 한정 + main 가로 스크롤 단언, K-7 Tab 한 바퀴 (§11), 로딩 = 주 조회가 잡혀 있는 동안 main 의 로딩 상태 + 준비된 내용 0개. 같은 명령 (`CI=1 npx playwright test --reporter=list,json`, 래퍼 `t12-e2e.sh full-2`) — **109 tests (ko 54 + en 55, 워커 5) 모두 기대대로**: 통과 101 + 기대 실패 8 (DEF-20261113-01·02·04·05 × ko·en — JSON 에서 각각 오류 1개, 그 DEF 단언 줄: `p8-viewports.spec.ts` 502·543·570, `p8-keyboard.spec.ts` 641), **unexpected 0 · flaky 0 · retries 0**, 벽시계 258 s (Playwright 4.3m). teardown `164 accounts in taskflow_e2e, 0 in taskflow` · 격리 확인 (`9 Flyway migrations applied`). 대상 실행 c2-targeted-1 (p8-viewports·p8-keyboard·p8-screens, 56) 에서 새 로딩 단언이 SCR-16 ko 의 테스트 locator 결함을 잡았다 — `/읽음으로 표시/` 가 "모두 읽음으로 표시" (로딩 중에도 보임) 에 걸려, 항목 버튼 이름의 시작으로 고친 뒤 c2-targeted-2 2/2. K-7 실측: 로그인 9 정지 (Tab 11번)·개요 25 정지 (Tab 27번) — 이전 기록의 개요 "27" 은 고정 30번이 한 바퀴를 넘어 다시 센 2개를 포함했다. 프런트: `npm run lint` 0 · `npm run typecheck` 0 · `npm run test` 71 파일 876 통과 · `npm run build` 0.
- **실행 기록 (P8-FIX-F1, 2026-11-14 06:18 ~ 06:23 KST, worktree `jf/T-20261113-223523-f8a5`, base `f26d156`, 커밋 `c55747e`·`0c3c103` + 이 기록의 커밋의 K-7 변경 — 테스트 코드는 이 기록의 커밋과 같음)**: DEF-20261110-01·DEF-20261113-03·DEF-20261113-05 해결 (§11 DEF 표), K-7 한 바퀴를 진짜 한 바퀴로 (P8-T12 리뷰 N1 — 마지막 정지 뒤 body 면 한 번 더 Tab 해서 건너뛰기 링크 단언, 끝난 방식은 주석). 같은 명령 (`CI=1 npx playwright test --reporter=list,json`, C-6 래퍼 `f1-e2e.sh full-1`) — **109 tests (ko 54 + en 55, 워커 5) 모두 기대대로**: 통과 103 + 기대 실패 6 (DEF-20261113-01·02·04 × ko·en — JSON 에서 각각 오류 1개, 그 DEF 단언 줄 `p8-viewports.spec.ts` 511·552·579 — 덩어리 A 가 그 위에 줄을 더해 502·543·570 에서 옮김), K-8 은 표시 없이 통과, **unexpected 0 · flaky 0 · retries 0**, 벽시계 259 s (Playwright 4.3m — 게이트 제한 900 s 안). K-7 주석 (ko·en 같음): 로그인 9 정지 (12 번)·개요 25 정지 (28 번), 두 화면 모두 "페이지 밖 → 다음 Tab 이 건너뛰기 링크". teardown: `164 accounts in taskflow_e2e, 0 in taskflow` · 첨부 14행·14파일 (실행 저장소, API 종료 때 삭제) · 마감 알림 0 · 격리 확인 (`9 Flyway migrations applied`). FE: `npm run test` 72 파일 **889 통과** (876 + 담당자별 표 3 + 라우트 포커스 10), lint·typecheck·build 0. 표적 실행 (같은 날, 래퍼 로그): `targeted-1` 26 기대대로 (p8-keyboard·p8-viewports "every other screen"·p8-screens SCR-08 관리자 — 원장 없이 axe 통과, 담당자별 표 Tab → `→` 스크롤) · `k7k8-1` p8-keyboard 20 기대대로.
- **가드 기록 (P8-FIX-F1, §14.2 형식 — 작업 트리에서 커밋 없이 부수고 되돌림, 래퍼 로그 `guard-k8`)**:

| 일시 | 가드 (파일:줄 — 무엇을 막는가) | 부순 방법 | 실패한 테스트 (수·이름) | 실패 지점이 기대와 일치? | 원복 확인 |
|---|---|---|---|---|---|
| 2026-11-14 06:16 | `src/app/router/route-focus.ts:81` `element.focus()` — 화면이 바뀌면 새 h1 로 포커스 (NFR-083, DEF-20261113-05) | 그 줄을 주석으로 | FE `tests/app/route-focus.test.tsx` 4 실패 (옮기는 4개 — 다른 화면·늦은 제목·뒤로·실제 라우트 "내 업무"), 옮기지 않는 규칙 6개는 녹색 · E2E `p8-keyboard` `K-8 a route change …` ko·en 2 실패 — `p8-keyboard.spec.ts:650` `toBeFocused` (Received: inactive) | 예 — 그 단언에서만 (다른 오류 0) | sha1 `30ae0188009a62400617992e870c101c2c4afa98` 전·후 같음 → route-focus.test 10/10 |

- **실행 기록 (P8-FIX-F2, 2026-11-16 07:50 ~ 07:54 KST, worktree `jf/T-20261114-190505-a2c8`, base `f7ce7e2`, 커밋 `ee383cc`·`e0c63c8`·`6dce4f5`·`a321bfa`·`ad349b0`·`9eef727`·`d4ed7d2` — 테스트 코드는 이 기록의 커밋과 같음)**: DEF-20261113-01·02·04·DEF-20261114-01 해결 (§11 DEF 표) — `test.fail()` 은 하나도 남지 않았다. 리뷰 (주기 2) R1·R2 반영으로 `p8-viewports` 에 테스트 2 건 추가 — `NFR-102 a menu opened at 1024 px …` (1280px 경계, `9eef727`)·`NFR-104 the password field …` (로그인 화면의 비밀번호 칸, `d4ed7d2`), 기존 줄 변경 없음 (Queen 결정). 같은 명령 (`CI=1 npx playwright test --reporter=list,json`, C-6 래퍼 `f2-e2e.sh full-2`) — **113 tests (ko 56 + en 57, 워커 5) 모두 통과**: 기대 실패 0 (JSON `stats` expected 113 · unexpected 0 · flaky 0 · skipped 0, expectedStatus 가 passed 아닌 테스트 0), retries 0 (테스트마다 결과 1), 벽시계 256 s (Playwright 4.2m — 게이트 제한 900 s 안), load 시작 5.51 · 끝 13.82. teardown: `166 accounts in taskflow_e2e, 0 in taskflow` · 첨부 14행·14파일 (실행 저장소, API 종료 때 삭제) · 마감 알림 0 · 격리 확인 (`9 Flyway migrations applied`). FE: `npm run test` 73 파일 **897 통과**, lint·typecheck·build 0. 크기표 (커밋하지 않는 임시 spec, 래퍼 `sizes-c3final`): 1280px 는 ko·en 모두 고치기 전 (주기 1) 과 같음 (JSON 프로그램 비교), 320·360·1024 는 대상 16 개 모두 ≥ 44×44.
- **실행 기록 (P8-FIX-F3, 2026-11-16 23:14 ~ 23:18 KST, worktree `jf/T-20261116-222204-e63a`, base `3b41d6c`, 커밋 `9c9490a`·`28c971c`·`36f5a61` — 테스트 코드는 이 기록의 커밋과 같음)**: 라우트 포커스 후속 (§11 DEF-20261113-05 행 — 시작 요소 기억·오류 화면은 RootLayout 안·제목은 `main h1`), 담당자별 표 상자의 포커스 링 단언 (`p8-viewports` 360 걷기 — 1024 에서는 표가 맞아 상자가 Tab 정지가 아니다; 처음 버전은 `outline: none` 에서도 `outline-offset` 차이만으로 통과해 "outline 이 그려진다" 로 보강), E2E API 에 `TASKFLOW_ATTACHMENT_ORPHANCLEANUP_ENABLED: 'false'` (`start-api.ts` 한 줄), 묶음 `SCR-04~07`·`SCR-14~17` → 화면마다 8 테스트, 핵심 기능 tablet 도 `test.slow()` (위 2026-11-16 문단). 같은 명령 (`CI=1 npx playwright test --reporter=list,json`, C-6 래퍼 `f3-e2e.sh full-1`) — **125 tests (ko 62 + en 63, 워커 5) 모두 통과**: JSON `stats` expected 125 · unexpected 0 · flaky 0 · skipped 0, retries 0 (테스트마다 결과 1), 벽시계 275 s (Playwright 4.6m — 게이트 제한 900 s 안), load 시작 33.05 · 끝 18.47 (공유 기계 — 다른 세션의 빌드·게이트). 테스트 수 113 → 125: 묶음 2 개 (× ko·en = 4) 가 8 개 (× ko·en = 16). 나눈 8 테스트 9.1 ~ 15.0 s, 핵심 기능 tablet 31.1 / 29.4 s · phone 36.1 / 33.7 s (ko / en, `test.slow()`), E2E-05 34.5 / 33.5 s (`test.slow()`, 이 카드 밖). teardown: `182 accounts in taskflow_e2e, 0 in taskflow` · 첨부 14행·14파일 (실행 저장소, API 종료 때 삭제) · 마감 알림 0 · 격리 확인 (`9 Flyway migrations applied`). FE: `npm run test` 73 파일 **908 통과** (897 + 라우트 포커스 11), lint·typecheck·build 0. 표적 실행 (같은 날, 래퍼 로그): `baseline-1` 40 통과 (고치기 전 측정) · `ring-1` 38 통과 2 실패 (첫 링 단언의 `evaluate` 문자열 — 고침) · `ring-2` 4 통과 · `after-1` 52 통과 (나눈 뒤 측정). 1280px 레이아웃 파일은 바꾸지 않았다 (`RootLayout`·`AppLayout` 그대로 — 오류 경계는 `routes.tsx` 의 경로 없는 자식).
- **실행 기록 (P8-FIX-F3 주기 2, 2026-11-17 00:26 ~ 00:31 KST, 같은 worktree, 커밋 `108103b` + 이 기록의 커밋의 K-6 단언 — 테스트 코드는 이 기록의 커밋과 같음)**: 리뷰 c1-R1 반영 — main 밖으로의 포커스 이동은 사용자의 키·포인터 입력 뒤에만 "가져감" (Mantine 메뉴의 포커스 반환은 아님, §11 DEF-20261113-05 행), K-6 사용자 메뉴 → "계정 설정" 뒤 설정 h1 에 `toBeFocused` (`p8-keyboard.spec.ts` 단언 1 줄 추가). 표적 `k6-1` (`-g 'K-6'`) 4 통과 (사용자 메뉴·언어 × ko·en). 같은 명령 (`CI=1 npx playwright test --reporter=list,json`, C-6 래퍼 `f3-e2e.sh full-2`) — **125 tests (ko 62 + en 63, 워커 5) 모두 통과**: JSON `stats` expected 125 · unexpected 0 · flaky 0 · skipped 0, retries 0 (테스트마다 결과 1), 벽시계 254 s (Playwright 4.2m — 게이트 제한 900 s 안), load 시작 1.89 · 끝 10.52. K-6 사용자 메뉴 6.3 / 6.0 s (ko / en). teardown: `182 accounts in taskflow_e2e, 0 in taskflow` · 첨부 14행·14파일 (실행 저장소, API 종료 때 삭제) · 마감 알림 0 · 격리 확인 (`9 Flyway migrations applied`). FE: `npm run test` 73 파일 **915 통과** (908 + 라우트 포커스 7), lint·typecheck·build 0. 가드 3 (아래 표, 2026-11-16 23:41).
- **가드 기록 (P8-FIX-F3, §14.2 형식 — 작업 트리에서 커밋 없이 부수고 되돌림; 단위 = `npx vitest run tests/app/route-focus.test.tsx`, E2E = 래퍼 `f3-e2e.sh guard-ring-3`)**:

| 일시 | 가드 (파일:줄 — 무엇을 막는가) | 부순 방법 | 실패한 테스트 (수·이름) | 실패 지점이 기대와 일치? | 원복 확인 |
|---|---|---|---|---|---|
| 2026-11-16 22:44 | `src/app/router/route-focus.ts` 같은 제목 규칙 (`!sameTitle`) | 조건에서 뺌 | FE 2 실패 — `on the first load under StrictMode …`·`another view under the same title …` (19 통과) | 예 | sha1 `6d1dd825bd415fec7fde5291df4a9ec3cf0ae6b5` 전·후 같음 → 21/21 |
| 2026-11-16 22:44 | 같은 파일 `focusTaken(start)` — 경로가 바뀔 때 기억한 시작 요소 | main `3b41d6c` 의 판정 (지금 포커스만) 으로 되돌림 | FE 2 — `the followed link that survives …`·`focus the user moves into the header …` | 예 | 같음 |
| 2026-11-16 22:44 | 같은 파일 대화상자 규칙 (`[role="dialog"], [aria-modal="true"]`) | 그 `if` 를 지움 | FE 2 — `focus inside an open dialog (role="dialog") …`·`(aria-modal="true") …` | 예 | 같음 |
| 2026-11-16 22:44 | 같은 파일 기다림 상한 (`ROUTE_FOCUS_WAIT_MS` 타이머) | 타이머를 지움 | FE 2 — `a title that shows 10000 ms after …`·`a first page that shows no title within the wait …` | 예 | 같음 |
| 2026-11-16 22:44 | 같은 파일 `pageTitle` — `main` 이 있으면 `main h1` 만 | main `3b41d6c` 의 대체 (`main h1` 없으면 아무 h1) 로 | FE 1 — `an h1 outside main is not the title …` | 예 | 같음 |
| 2026-11-16 23:08 | `src/app/global.css` `.tf-scroll-region:focus-visible` — 담당자별 표 상자의 포커스 링 (`p8-viewports` 360 걷기) | `outline: none` | E2E 2 — `phone 360×740: every other screen` ko·en, `the focused box draws an outline (none \| 3px \| rgb(0, 0, 0))` | 예 — 그 단언에서만 | sha1 `db17483f7853cf241464868d6f8b6f65d84251d2` 전·후 같음 → after-1 통과 |
| 2026-11-16 23:41 | `src/app/router/route-focus.ts` `focusTaken(start, userInput)` — main 밖으로 옮겨진 포커스는 사용자의 키·포인터 입력 뒤에만 "가져감" (주기 2, 리뷰 c1-R1) | 사용자 입력 조건을 뺌 (`return true` = 주기 1 규칙) | FE 3 실패 — `focus a script moves into the header …`·`a header menu item (the pointer) → a title that comes with the data …`·`a header menu item (the keyboard — Enter, ↓, Enter (K-6)) → …` (25 통과) | 예 — 메뉴 2 는 `expected <button …> to be <h1>` (Mantine 이 포커스를 돌려준 메뉴 단추) | sha1 `adf42273dd79d6cee03de6742dec0c41e90b2f14` 전·후 같음 → 28/28 |
| 2026-11-16 23:41 | 같은 함수 main 안 분기 (`focused.closest('main') !== null`) — 새 화면이 내용에 둔 포커스 | 그 분기를 뺌 (`return userInput`) | FE 1 — `leaves the focus where the new page put it inside its content` | 예 | 같음 |
| 2026-11-16 23:41 | 같은 파일 `USER_INPUT` 의 `pointerdown` | 목록에서 뺌 | FE 2 — `focus the user moves into the header (a click) …`·`listens for keys and pointers only while a title is awaited …` | 예 | 같음 |
- **실행 기록 (P8-FIX-F4, 2026-11-17 13:42 ~ 13:47 KST, worktree `jf/T-20261117-084342-da58`, base `6a76e4b`, 커밋 `d058954`·`5a6645e`·`a69c530`·`1602c49`·`200882a`·`d732a0f`·`0e211a0` + 이 기록의 커밋의 F6 고정 단언 — 테스트 코드는 이 기록의 커밋과 같음)**: 10·11차 리뷰 후속 + DEF-20261116-01 — F1 1280 경계 포커스·Esc (§11 DEF-20261113-02 행), F2 프레임별 탐침 (아래 표), F3 보조 터치 대상·F5 주석·F6 비밀번호 칸 46 px·누름 이동 없음·F7 비밀번호 칸 7 개 (DEF-20261113-01 행), F4 보조 기술의 click (DEF-20261113-04 행), F8 라우트 포커스의 입력 규칙 (DEF-20261113-05 행), F9 K-6 settle (DEF-20261116-01 행). 같은 명령 (`CI=1 npx playwright test --reporter=list,json`, C-6 래퍼 `f4-e2e.sh full-1`) — **131 tests (ko 65 + en 66, 워커 5) 모두 통과**: JSON `stats` expected 131 · unexpected 0 · flaky 0 · skipped 0, retries 0 (테스트마다 결과 1), 벽시계 268 s (Playwright 4.5m — 게이트 제한 900 s 안), load 시작 6.37 · 끝 17.76 (공유 기계). 테스트 수 125 → 131: 추가 테스트 3 × ko·en — `NFR-102 Escape folds the opened navigation onto the menu button; across 1280 px the focus moves between the menu button and the navigation` (F1), `NFR-104 the secondary touch targets reach 44 px: a menu item, a dialog close button, the pagination controls, a multi-select box` (F3), `NFR-104 the password fields of sign-up, the password-reset confirmation and the password change …` (F7 — F6 고정 단언은 이 테스트 안, 새 테스트 아님); K-6 (F9) 는 단언만 늘어 수 같음. 이 3 테스트 1.4 / 1.9 · 5.3 / 4.8 · 5.1 / 5.4 s, K-6 사용자 메뉴 7.1 / 7.0 s, 핵심 기능 tablet 29.1 / 28.8 · phone 34.1 / 33.7 s (ko / en, `test.slow()`). teardown: `190 accounts in taskflow_e2e, 0 in taskflow` · 첨부 14행·14파일 (실행 저장소, API 종료 때 삭제) · 마감 알림 0 · 격리 확인 (`9 Flyway migrations applied`). FE: `npm run test` 73 파일 **930 통과** (915 + `app-layout.test.tsx` 8 (F1) + `route-focus.test.tsx` 5 (F8) + `ProjectTimelinePage.test.tsx` 2 (F4)), lint·typecheck·build 0. 가드 10 + 확인 1 (아래 표).
- **실행 기록 (P8-FIX-F4 주기 2, 2026-11-17 16:06 ~ 16:11 KST, 같은 worktree·base, 주기 기준 `4fc81ad`, 커밋 `7c01fc6` (F4-I)·`5ab1f60` (F4-J)·`9035ea8` (F4-K) + 이 기록의 커밋 (F4-L — 문서만, 테스트 코드는 `9035ea8` 과 같음))**: 주기 1 게이트 (12차, 14:10 ~ 14:20, `gate-c1-20261117-142003.json`) 는 필수 게이트 모두 통과, integration_tests (`cd apps/web && CI=1 npm run e2e`, exit 1, 323 s) 130 통과·1 실패 — `[ko] K-2 the new-task dialog …` 의 `page.waitForResponse` 시간 초과 (마지막 Enter 의 `POST /tasks` 없음; 끝 load 18.68 / 22.59) — DEF-20261116-01 의 Mantine 포커스 가둠·날짜 입력 경쟁 (§11 행). 주기 2: F4-I 대화상자 날짜 입력에서 Tab 으로 나가는 걷기 모두 settle (아래 측정 표), F4-J F7 의 재설정 토큰은 결과와 상관없이 소비 (리뷰 R3), F4-K 앱 셸 Esc 예외를 팝업 트리거로 + 대화상자 Esc 단위 (리뷰 R2·R5), F4-L 이 문서 (리뷰 R4). 같은 명령 (`CI=1 npx playwright test --reporter=list,json`, C-6 래퍼 `f4-e2e.sh full-2`) — **131 tests (ko 65 + en 66, 워커 5) 모두 통과**: JSON `stats` expected 131 · unexpected 0 · flaky 0 · skipped 0, retries 0 (테스트마다 결과 1), 벽시계 280 s (Playwright 4.7m — 게이트 제한 900 s 안), load 시작 9.04 · 끝 17.38 (1 분, 공유 기계). 수는 주기 1 과 같음 (새 E2E 테스트 없음 — 단언만). 바뀐 테스트 (ko / en): K-2 5.8 / 4.7 · K-4 3.3 / 3.0 · E2E-08 두 테스트 14.7 / 11.3 · 14.2 / 11.0 · K-6 사용자 메뉴 7.5 / 7.5 · F7 5.6 / 6.0 · F1 1.8 / 2.0 s. teardown: `190 accounts in taskflow_e2e, 0 in taskflow` · 첨부 14행·14파일 (실행 저장소, API 종료 때 삭제) · 마감 알림 0 · 격리 확인 (`9 Flyway migrations applied`) · 로그의 `token=` 0 · 포트 8091·5174 비어 있음. FE: `npm run test` 73 파일 **932 통과** (930 + `app-layout.test.tsx` 2 — R2·R5), lint·typecheck·build 0. 가드 +5 (c2-S1 3 — 그중 하나는 빨갛지 않음, 그 자체가 발견 · c2-S2 2 — 아래 표).
- **측정 (P8-FIX-F4 주기 2) — 날짜 입력 걷기 settle (F4-I, `7c01fc6`)** (래퍼, `CI=1`, `-g 'K-2 the new-task|K-4 the gantt|K-6 the user menu|E2E-08'` — `p8-keyboard.spec.ts` + `e2e-08-gantt-schedule.spec.ts`; CPU 4× 는 버린 `page` 고정 덮어쓰기 — `fixtures.ts` sha1 `6256a86c…` 같게 되돌림, 커밋 안 함):

| 실행 | 무엇 | 1 분 load 전 → 후 | 결과 (JSON) |
|---|---|---|---|
| `c2s1-walks-1` (15:39) | 걷기, `--repeat-each=5` | 2.02 → 11.82 | exit 0, **50 통과 (1.5m)** — expected 50 · unexpected 0 · flaky 0 · skipped 0, ko 25 / en 25, 최대 retry 0 |
| `c2s1-cpu4-1` (15:40) | 같은 것을 **CPU 4×** 로 | 11.82 → 16.75 | exit 0, **50 통과 (3.0m)** — 50 / 0 / 0 / 0, ko 25 / en 25 |
| `c2s1-k2-final` (15:44) | 되돌린 spec 의 K-2, `--repeat-each=2` | 12.61 → 10.89 | exit 0, 4 통과 (11.2s) |
| `c2s1-f4j-1` (15:45) | `p8-viewports.spec.ts -g 'password field'` (로그인 테스트 + F7 — F6 고정 포함, F4-J `5ab1f60`) | 7.57 → 7.08 | exit 0, **4 통과 (10.4s)**, ko 2 / en 2 |

  살펴본 걷기 (`apps/web/e2e/**` 의 Tab·Shift+Tab 전부): 대화상자 안 날짜 입력에서 Tab 으로 나간 뒤 Enter·Space 가 오는 걷기는 K-2 (제목 → "만들기"), K-4·E2E-08 `ganttFlow` (시작 → 마감 → "저장"), K-6 (S3) 뿐 — K-2 의 Tab ×30·Shift+Tab ×5 고리는 "포커스가 안에" 만 단언 (늦은 재검사가 깨지 못함, 그대로), 나머지 걷기는 대화상자 밖·날짜 없음. `grep -c token=` (모든 `c2s1-*.log`) 0. `c2s2-nav-1` (16:01, F4-K `9035ea8`): `p8-viewports.spec.ts -g 'tablet 1024×768 navigation'` exit 0, 6 통과 (11.5s) — ko 3 / en 3, load 9.81 → 8.89.
- **측정 (P8-FIX-F4) — F2 1280px 프레임별 탐침** (버린 spec `zz-f4-frame-probe.spec.ts` — 사본은 보고 폴더, 커밋 안 함; 래퍼 `s1-probe-1`·`s1-probe-2`, `--repeat-each=3`): 창 `from` × 800 (`hasTouch`), 대시보드에서 메뉴를 연 뒤 (층 = 전폭 `from` px — 단언) 150 ms 뒤 `setViewportSize(1280 × 800)`, 600 ms 동안 매 프레임 rAF 로 내비 (`#app-navbar`) 의 x·폭·`innerWidth`·메뉴 버튼·`transform` 을, ResizeObserver 로 내비의 모든 배치를 기록 (rAF 는 media query `change` 뒤·그 프레임의 스타일·배치·그리기 전, ResizeObserver 는 배치 뒤·그리기 전 — 둘 다 그려지는 것을 본다). 실행 2 의 표 (실행 1 은 폭·프레임 수가 ±2 안에서 같고, ko 3 회의 첫 1280 프레임 x 가 −1e−5 px 수준이라 탐침의 정확한 0 검사만 실패 → |x| ≤ 0.5 로 바꿈). load 1.77 → 4.56 · 2.98 → 4.93.

| 언어 | 연 폭 (from) | 반복 0·1·2: 앞 rAF 표본 (폭 = from) | 1280 의 rAF 표본 | 1280 의 폭 | 1280 의 x | 1280 의 메뉴 버튼 | 1280 첫 프레임 (폭, transform) | ResizeObserver (innerWidth:폭@프레임) |
|---|---|---|---|---|---|---|---|---|
| ko | 1024 | 9·10·10 | 37·36·37 | 모두 260 | 0 | 0 표본 | 260, none | 1024:1024@1 → 1280:260@10·11·11 |
| ko | 1279 | 10·10·11 | 37·36·36 | 모두 260 | 0 | 0 표본 | 260, none | 1279:1279@1 → 1280:260@11·11·12 |
| en | 1024 | 10·10·9 | 36·36·36 | 모두 260 | 0 | 0 표본 | 260, none | 1024:1024@1 → 1280:260@11·11·10 |
| en | 1279 | 10·9·9 | 36·36·37 | 모두 260 | 0 | 0 표본 | 260, none | 1279:1279@1 → 1280:260@11·10·10 |

  판정: 24 실행 (2 × 12) 의 1280 표본·배치가 모두 260px 열, 첫 1280 프레임부터 260px·메뉴 버튼 없음 — **전폭 프레임 없음** (멈추고 보고할 것 없음, `AppLayout.tsx` 는 F2 로 바꾸지 않음).
- **측정 (P8-FIX-F4) — F3 보조 터치 대상** (버린 spec `zz-f4-s4-measure.spec.ts`, 360×740 터치·1024×768 터치 = `pointer: coarse`; 폭 × 높이 CSS px, 전 = `200882a` 의 `global.css`, 후 = `d732a0f`; 추가 HIGH 업무 21 개로 페이지 단추, `?priority=HIGH` 로 필):

| 대상 | 360 ko 전 → 후 | 360 en 전 → 후 | 1024 ko 전 → 후 | 1024 en 전 → 후 |
|---|---|---|---|---|
| 메뉴 항목, 사용자 메뉴 (2) | 243.5×35 → 245.2×44 | 245.4×35 → 245.2×44 | 245.2×35 → 245.1×44 | 245.6×35 → 245.3×44 |
| 메뉴 항목, 보드 카드 상태 메뉴 (`menuitemradio` 4) | 84.1×35 → 84.1×44 | 116.7×35 → 116.7×44 | 84.1×35 → 84.1×44 | 116.7×35 → 116.7×44 |
| 닫기 버튼, 새 업무 대화상자 | 28×28 → 44×44 | 같음 | 같음 | 같음 |
| — 그 X 아이콘 (그대로) | 19.6×19.6 → 19.6×19.6 | 같음 | 같음 | 같음 |
| 페이지 단추 (이전·1·2·다음) | 각 32×32 → 44×44 | 같음 | 같음 | 같음 |
| 페이지 nav | 286×32 → 286×44 | 같음 | 950×32 → 950×44 | 같음 |
| 다중 선택 상자, 새 업무 참여자 | 292×36 → 292×44 | 같음 | 588×36 → 588×44 | 같음 |
| 다중 선택 상자, 리스트 필터 상태·담당자·우선순위 | 286×36 → 286×44 | 같음 | 469×36 → 469×44 | 같음 |
| 다중 선택 내용 가운데 − 상자 가운데 | −0.3 / −0.5 px → 0 | 같음 | 같음 | 같음 |
| 측정만: 필 제거 버튼 (우선순위 HIGH) | 24×22 → 24×22 | 같음 | 같음 | 같음 |
| 측정만: Textarea, 새 업무 설명 | 292×79 → 292×79 | 같음 | 588×79 → 588×79 | 같음 |
| 측정만: Textarea, Task 상세 (설명·댓글) | 286×79·286×57 그대로 | 같음 | 950×79·950×57 그대로 | 같음 |

  리스트 화면 `scrollWidth/clientWidth` 360/360·1024/1024 전·후 같음 (Mantine `Group` 이 많은 단추를 줄바꿈). Drawer 는 앱에 없음 (규칙은 생길 때를 위해 `.mantine-Drawer-close` 포함). 사용자 메뉴 항목 폭은 계정 표시 이름 (실행마다 접미사) 을 따른다 — 규칙과 무관.
- **측정 (P8-FIX-F4) — F6 비밀번호 보기/숨기기 버튼** (360×740 터치, `deviceScaleFactor` 3, ko, 고정 테스트 문자열 입력·쿠키 없음; 버튼 아래 위·아래 테두리의 가운데 장치 행 41 열을 칸 왼쪽의 같은 행과 비교 — 3 열은 둥근 오른쪽 모서리라 늘 다름; 잘라낸 화면 `REP/scratch/s4-f6-{before,afterF}-{rest,focused,pressed}-ko.png`):

| 상태 | 전 (`d732a0f` — 칸 44): 버튼 배경 · transform · 버튼 y / 칸 y · 위 / 아래 테두리 가림 | 후 (`0e211a0` — 칸 46 + 누름 이동 없음): 같은 항목 |
|---|---|---|
| 쉼 | 투명 · none · 314.78 / 314.78 · 3/41 / 3/41 | 투명 · none · 315.78 / 314.78 · 3/41 / 3/41 |
| 포커스 (`:focus-visible` — 링 2 px·offset 2 px, 칸 밖) | 투명 · none · 314.78 / 314.78 · 3/41 / 3/41 | 투명 · none · 315.78 / 314.78 · 3/41 / 3/41 |
| 누름 (`:active` — 마우스 버튼 누른 채) | rgb(233,236,239) · translateY(1px) · 315.78 / 314.78 · 3/41 / **39/41** | rgb(233,236,239) · **none** · 315.78 / 314.78 · 3/41 / **3/41** |

  후보 (S4 — 앱 밖 시험 스타일): 46 px 만 (리뷰어 안) → 누름 37/41 (Mantine 의 1 px 누름 이동) → 46 + `transform: none` 채택 (Queen 결정 9). F2 조건 360 터치 (ko = en): 칸 상자 262×46·실제 입력 260×44·오른쪽 영역 44×44·버튼 44×44 (위·아래 1 px 안)·`padding-inline-end` 44 px. F6 고정 단언의 실측 (`s5-f6pin-green`, 가입 화면 비밀번호 칸 — 첨부 `show/hide button insets 360×740`): 쉼 위 1 / 아래 1 px · 누름 위 1 / 아래 1 px (ko·en).
- **1280×800 크기표 프로그램 비교 (P8-FIX-F4 — 데스크톱 고운 포인터는 그대로여야 함)**: `REP/scratch/s4-compare-1280.py` — 항목마다 폭·높이 (F2 의 표처럼), x·y 는 정보만 (스크롤·대화상자 여는 전환에 따름), 사용자 메뉴 항목은 높이만 (폭은 표시 이름). 기다리는 탐침 (`zz-f4-s4b-measure.spec.ts` — 읽기 전에 Task 상세의 저장 단추·댓글 단추·첫 읽음 단추를 기다림; 복사해 넣고 실행 뒤 지움) 을 main `6a76e4b` 의 `global.css` (sha1 `db17483f…`, 단계 `s5main`) 와 최종 HEAD 의 `global.css` (sha1 `a42bfca1…`, 단계 `s5head`) 에서 — 래퍼 `s5-1280-s5main` 2 통과 (25.6s)·`s5-1280-s5head` 2 통과 (15.7s), load 1.55 → 2.79, 원복 sha1 같음. 결과 **ko 같음 · en 같음 (43 항목씩 — RESULT equal)**: 상자 항목에 0×0 없음 (0×0 두 줄은 값이 이름에 든 정보 행 `PW padding-inline-end 34px`·리스트 `scrollWidth/clientWidth 1280/1280` — 양쪽 같음), media 양쪽 `pointerCoarse false`·`touchRange false`; 다른 것은 정보 행뿐 (사용자 메뉴 항목 폭 243.7 → 243.5·241.7 → 241.6 — 표시 이름, 대화상자·페이지의 y — 전환·스크롤). 비밀번호 상자 1280: 칸 442×36·실제 입력 440×34·영역 34×34·버튼 26×26·padding 34 px — main 과 같음. 이 한 쌍이 F4-E (F3) 와 F4-F (F6) 를 함께 덮는다 (S4 의 비교는 짝이 섞였고, S4b 의 깨끗한 짝 `before4`·`afterF2` 는 F6 만).
- **가드 기록 (P8-FIX-F4, §14.2 형식 — 작업 트리에서 커밋 없이 부수고 되돌림; 단위 = `npx vitest run <그 테스트 파일>`, E2E = 래퍼 `f4-e2e.sh`)**:

| 일시 | 가드 (파일:줄 — 무엇을 막는가) | 부순 방법 | 실패한 테스트 (수·이름) | 실패 지점이 기대와 일치? | 원복 확인 |
|---|---|---|---|---|---|
| 2026-11-17 08:54 | `src/app/layouts/AppLayout.tsx` layout effect `[isDesktop]` (a) — 메뉴 버튼에 있던 포커스는 1280 에서 현재 페이지 링크로 (NFR-102, F1) | `navigationLinkToFocus(…)?.focus()` 를 `void focused;` 로 | FE 2 실패 — `1024 → 1280 px with the focus on the menu button (opened): the focus goes to the link of the current page`·같은 (folded) (11 통과) | 예 | sha1 `5f25cfc0a947fc48defb5da29bb18421ef50a6b9` 전·후 같음 → 13/13 |
| 2026-11-17 08:55 | 같은 곳 (a), E2E | 같음 (sha1 `ea75a458…`) | E2E 2 — `NFR-102 Escape folds the opened navigation onto the menu button; across 1280 px …` ko·en, `at 1280 px the focus is on the link of the current page, not on body` (받음 inactive) (4 통과) | 예 | 같음 → `s1-nav-1` 6 통과 |
| 2026-11-17 09:54 | `src/app/router/route-focus.ts` `noteUserInput` — 키·포인터는 그 뒤 포커스가 옮겨졌을 때만 사용자의 이동 (F8 (a) — 주기 2 규칙을 막음) | 누름마다 `userMoved = true` (주기 2 규칙 — 포커스 변화 불필요) | FE 2 실패 — `a key that moves no focus (Shift), pressed after Mantine gave the focus back to the menu button, is not the user's move: the late title takes the focus`·같은 (Ctrl — …) (31 통과) | 예 | sha1 `1ba9702e7d33eddcf4ff13e819c204d2f1909757` 전·후 같음 → 33/33 |
| 2026-11-17 09:55 | 같은 파일 `focusTaken` 끝 — main 밖 이동은 사용자 입력 뒤에만 (F8 (b) — 주기 1 규칙 `523c62a` 를 막음) | `return focused !== start && focused.tagName !== 'MAIN';` | FE 6 실패 — (b) `a title that is there at once takes the focus from a header control the new page focused by script in a layout effect`·(a) 2·`focus a script moves into the header (no key, no pointer …) …`·`a header menu item (the pointer) → …`·`(the keyboard — Enter, ↓, Enter (K-6)) → …` (27 통과) | 예 | 같음 → 33/33 |
| 2026-11-17 10:11 | `src/features/timeline/GanttRow.tsx` `pressed` — 앞선 누름 없는 click 도 연다 (F4, DEF-20261113-04) | main `6a76e4b` 의 파일 (sha1 `135111e6…`) | FE 1 실패 — `opens the dialog on a click with no pointer events before it — the one an assistive technology sends (DEF-20261113-04)` (25 통과; 열람자 테스트는 양쪽 통과 — 그 길은 그대로) | 예 | sha1 `0ab9458ef8f1e56278986fb3d9c788bef8eb753e` 전·후 같음 → 26/26 |
| 2026-11-17 10:38 | `e2e/p8-keyboard.spec.ts` K-6 담당자 단계 — Esc 뒤 대화상자·폼이 그대로인지 (F9, DEF-20261116-01) | 목록의 Esc 뒤에 Esc 한 번 더 | E2E 2 — K-6 ko·en, 그 단계 567 줄 `toBeFocused` (담당자 없음 — 이 부하에서는 새 폼 검사 전에 대화상자가 내려감; 게이트의 느린 경우는 새 검사가 잡는다) | 예 — 그 단계에서 | sha1 `076419776f921721cf29e1c9bc071d75e5984d50` 전·후 같음 → `s3-k6-final-1` 10 통과 |
| 2026-11-17 12:18 | `src/app/global.css` 터치 질의의 보조 대상 규칙 4 블록 (F3, NFR-104) | `200882a` 의 파일 (sha1 `642a7fc3…` — 그 규칙 없음) | E2E 2 — `NFR-104 the secondary touch targets reach 44 px: …` ko·en, 7 항목 모두 44 미만 (메뉴 항목 245.5×35·닫기 28×28·페이지 단추 32×32 × 4·다중 선택 286×36) | 예 | sha1 `f95c44a4a810e55f21c4fd18349b42bd4016fad6` 전·후 같음 → `s4-viewports-e` 통과 |
| 2026-11-17 13:24 | 같은 파일의 비밀번호 칸 규칙 (F2 의 `.mantine-PasswordInput-input`·`-wrapper` + F6 의 transform — F7) | 그 부분과 주석을 지움 (sha1 `66128c06…`) | E2E 4 — F7 테스트 ko·en (SCR-02 가입: 두 칸 높이 36·버튼 34·밖으로 4) + 로그인 테스트 ko·en (높이 36) | 예 — 가입 화면에서 (재설정 링크 전) | sha1 `a42bfca1b73c146dd3c1e4adaca407213481cba1` 전·후 같음 → `s4b-afterF2`·`s4b-viewports-f` 통과 |
| 2026-11-17 13:24 (확인) | F7 이 F6 에 기대는가 | `d732a0f` 의 파일 (F6 규칙 없음 — 칸 44) | 실패 없음 — F7·로그인 테스트 ko·en 통과 (F2 의 ≥ 44) → F6 규칙을 고정하는 커밋된 테스트가 없었다 → 아래 두 줄 (Queen 결정 10) | 예 (기대대로 통과) | 같음 |
| 2026-11-17 13:39 | 같은 파일 F6 규칙 둘 (46 px 칸·누름 이동 없음) — F7 테스트의 F6 고정 단언 (F4-H) | `d732a0f` 의 파일 (sha1 `f95c44a4…` — 둘 다 없음) | E2E 2 — F7 테스트 ko·en, `SCR-02 sign-up: how far the show/hide button at rest lies inside the field box …` 받음 0 (≥ 0.5 기대) | 예 — 쉴 때 단언에서 | sha1 `a42bfca1…` 전·후 같음 → `s5-f6pin-green` 2 통과·full-1 |
| 2026-11-17 13:39 | 같은 단언의 누른 동안 — F6 의 `transform: none` | 그 규칙과 주석만 지움 (sha1 `7d41bff4…` — 칸 46 그대로) | E2E 2 — F7 테스트 ko·en, `SCR-02 sign-up: how far the pressed show/hide button lies inside the field box …` 받음 0 (첨부: 쉼 위 1 / 아래 1, 누름 위 2 / 아래 0) | 예 — 누른 동안 단언에서 (쉴 때는 통과) | 같음 |
| 2026-11-17 15:43 (주기 2) | `e2e/p8-keyboard.spec.ts` K-2 의 새 단언 `the focus trap left the focus on "Create"` — Enter 전 포커스 (F4-I, DEF-20261116-01) | 그 단언 앞에서 걷기를 마감일의 마지막 정지로 옮기고 (세어서 — `due date stops 4`, settle) Tab 둘을 한꺼번에 (`Promise.all`) | E2E 2 — K-2 ko·en, 그 단언 (받음 inactive — 5 s 동안 14 번 읽음) | 예 — 그 단언에서 | sha1 `a4b80c5e…` 전·후 같음 |
| 2026-11-17 15:44 (주기 2, 확인) | 같은 강제 경쟁을 주기 1 의 걷기에 (settle·Enter 전 단언 없음) — 게이트의 실패 모양을 강제할 수 있나 | 같은 Tab 둘 뒤 곧바로 Enter | 실패 없음 — E2E 2 통과: 곧바로 보낸 Enter 가 0 ms 재검사보다 먼저 처리돼 (입력이 타이머보다 먼저) POST 가 간다. 게이트의 실패는 재검사가 포커스 읽기와 Enter 사이에 들어와야 하고, 그 순서는 이렇게 강제할 수 없다 — settle 없는 옛 걷기는 시각에 맡긴 동전 던지기 | 아니오 — 빨갛지 않음 자체가 발견 (한계, §11 DEF-20261116-01 행) | 같음 → `c2s1-k2-final` 4 통과 |
| 2026-11-17 15:44 (주기 2) | `e2e/p8-viewports.spec.ts` F7 테스트 SCR-03 — 재설정 토큰은 결과와 상관없이 소비 (F4-J, 리뷰 R3) | 재설정 화면이 보인 직후 (측정 전) `throw` | E2E 2 — F7 테스트 ko·en, 던진 오류 (테스트 자신의 실패가 보고됨) · 주석 `SCR-03 reset token spent from the Node side: 204` ko·en (204 = 확정 API 가 토큰을 받음; 증거의 `token=` 줄은 소스 발췌 `#token=<token>` 뿐) | 예 — 따라간 뒤, 측정 전 | sha1 `d10359af…` 같음 → `c2s1-f4j-1` 4 통과 |
| 2026-11-17 16:00 (주기 2) | `src/app/layouts/AppLayout.tsx` `OWN_ESCAPE` — Esc 예외는 팝업 트리거만 (리뷰 R2, NFR-102) | 좁힘을 뺌 (옛 `[aria-expanded="true"]`) | FE 1 실패 — `1024 px, layer open, focus on an expanded disclosure button (no popup): Escape folds the navigation and puts the focus on the menu button` (307 줄: "메뉴 열기" 단추 없음 — 층이 열린 채) | 예 — 그 경우만 (나머지 14 통과) | sha1 `48025f2e…` 전·후 같음 → 15 통과 |
| 2026-11-17 16:00 (주기 2) | 같은 선택자의 `[role="dialog"]` — 대화상자 안 Esc 는 대화상자만 (리뷰 R5) | `[role="dialog"], ` 를 뺌 (좁힘은 그대로) | FE 1 실패 — `1024 px, layer open: Escape in a Mantine Modal closes only the dialog, the navigation stays open` (328 줄: 메뉴 버튼 `aria-expanded` 가 "true" 아님 — 층도 접힘) | 예 — 그 경우만 | 같음 |
- **실행 기록 (P8-FIX-F5, 2026-11-17 23:18 ~ 23:25 KST, worktree `jf/T-20261117-191719-da07`, base `17beea2`, 커밋 `0bfd491` (F5-A)·`b096ea5` (F5-B)·`b092e3c` (F5-C) + 이 기록의 커밋 (F5-D — 문서만, 테스트 코드는 `b092e3c` 과 같음))**: 12차 리뷰 후속 + §11 열린 항목 — F5-A F7 테스트의 재설정 토큰: 가림 형식 단언도 `try` 안 (실패해도 finally 에서 Node 쪽 소모), 주석과 annotation 에 테스트 시간 제한의 한계 — 소모 전에 annotation `SCR-03 reset token: Node-side spend started`, 소모 결과 `SCR-03 reset token spent from the Node side: <상태>` (`204` 또는 `not run — …`·`failed — …`; 상태만, 토큰·링크 없음 — 리뷰 c2 R1), F5-B 앱 셸 Esc 의 메뉴 단추 예외는 방어로 남긴다는 주석 + `aria-haspopup` `"false"`·`""` 단위 2 (리뷰 R3·R4), F5-C 날짜 입력 Tab 경쟁의 앱 쪽 방어 + 강제 경쟁 E2E + 단위 5 (§11 DEF-20261116-01 행·열린 항목 행), F5-D 이 문서. 같은 명령 (`CI=1 npx playwright test --reporter=list,json`, C-6 래퍼 `f5-e2e.sh full-1`) — **133 tests (ko 66 + en 67, 워커 5) 모두 통과**: JSON `stats` expected 133 · unexpected 0 · flaky 0 · skipped 0, 최대 retry 0 (ko·en), 벽시계 436 s (Playwright 7.3m — 게이트 제한 900 s 안), load 시작 4.43 · 끝 24.50 (1 분, 공유 기계). 테스트 수 131 → 133: 추가 테스트 1 × ko·en — `DEF-20261116-01 the new-task dialog: two Tabs at once from the due date's last stop — …` (6.5 / 7.7 s, `due date Tab stops` 4 / 4); F7 은 단언만 옮겨 수 같음 (8.7 / 8.7 s), K-2 10.2 / 8.8 s (ko / en). teardown: `192 accounts in taskflow_e2e, 0 in taskflow` · 첨부 14행·14파일 (실행 저장소, API 종료 때 삭제) · 마감 알림 0 · 격리 확인 (`9 Flyway migrations applied`) · 로그·JSON 에 토큰 표기 0 · 포트 8091·5174 비어 있음. FE: `npm run test` 74 파일 **939 통과** (932 + `app-layout.test.tsx` 2 (F5-B) + 새 `focus-trap-recheck.test.tsx` 5 (F5-C)), lint·typecheck·build 0 (F5-D 의 마지막 확인). 가드 3 (아래 표 — F3 1 · F4 설치 줄 FE·E2E).
- **측정 (P8-FIX-F5) — 대상 실행·탐침** (C-6 래퍼 `f5-e2e.sh`, `CI=1`; F5-A 의 탐침은 커밋된 spec 을 스크립트로 잠시 고친 것 — 사본에서 되돌려 sha1 같음, 버린 spec 없음, 커밋 안 함; 로그의 토큰 표기는 가린 받은 값 `token=<token>` 과 탐침 A 가 부순 패턴 자신뿐 — 토큰·링크 없음):

| 실행 | 무엇 | 1 분 load 전 → 후 | 결과 |
|---|---|---|---|
| `f5a-f7-1` (19:27) | F7 테스트 (`p8-viewports.spec.ts -g` — F5-A `0bfd491`: 가림 형식 단언을 `try` 첫 줄로) | 기록 없음 | exit 0, **2 통과** (ko·en), unexpected 0 · flaky 0, retry 0 — 주석 없음 (통과 길은 전과 같음) |
| `f5a-probe-a` (19:28) | 탐침 A: 형식 단언의 정규식을 부숨, `--retries=0` | 기록 없음 | exit 1 — ko·en 테스트 자신의 실패 `Error: the reset link of the mail` · 주석 `SCR-03 reset token: Node-side spend started` + `SCR-03 reset token spent from the Node side: 204` (ko·en): 형식 실패도 finally 의 Node 쪽 소모에 닿는다 (증거) |
| `f5a-probe-b` (19:28) | 탐침 B 첫 시도: `test.setTimeout(testInfo.elapsed + 2_000)` + 따라간 뒤 `waitForTimeout(30_000)` | 기록 없음 | exit 0, 둘 다 통과 — **탐침의 결함** (`testInfo.elapsed` 는 없다 → NaN → 시간 제한 없음), 증거 아님 |
| `f5a-probe-b2` (19:29) | 탐침 B: `test.setTimeout(1)` + 따라간 직후 (`try` 안) `waitForTimeout(30_000)` | 기록 없음 | exit 1 — ko·en `Test timeout of 1ms exceeded.` · 주석은 1 `…spend started` 뿐 (2 없음): 테스트 시간 제한이 Node 쪽 소모가 끝나기 전에 테스트를 끝낼 수 있다 (증거 — 주석과 주석의 한계 문구가 맞음). 보고 뒤에 소모가 돌았는지는 관찰 안 함. 그 트레이스의 링크는 다음 실행이 `test-results/` 를 바꾸고 래퍼의 다음 기동이 `taskflow_e2e` 를 다시 만들어 쓸모없어짐 |
| `f5a-f7-2` (19:30) | 되돌린 파일 (sha1 `18ac8b62…` = 사본) | 기록 없음 | exit 0, 2 통과 (15 s), retry 0 · teardown `5 accounts in taskflow_e2e, 0 in taskflow` |
| `f5c-race-red` (21:35) | 새 강제 경쟁 테스트 (F5-C), 방어 전 브랜치 | 2.98 → 2.99 | exit 1, **2 실패** (첫 시도) — ko `Error: the focus is on "Create" once the re-check ran (it is on "취소")`, en `… (it is on "Cancel")` (406 줄, 포커스 읽기). 이 실행은 테스트의 첫 판 (아래 "목록" 단언) 으로 돌았다 — 포커스 읽기까지는 마지막 판과 같다 |
| `f5c-race-green` 시도 1 | 방어와 함께 | 2.93 → 3.10 | exit 1 — **S2 자신의 잘못된 새 단언**: 포커스 읽기·`POST` 는 ko·en 통과, 그 뒤 `the new task is listed` (`main` 의 링크) 가 못 찾음 — 만든 뒤 앱은 그 업무 화면을 연다 (h1 = 제목) → `the new task is shown (its page opens)` (이 테스트의 새 단언 — 기존 단언은 그대로). 이 시도의 JSON 은 시도 2 가 덮어씀 (`due date Tab stops` = 4, ko·en) |
| `f5c-race-green` (21:40) | 방어와 함께, 마지막 판 | 3.39 → 3.20 | exit 0, **2 통과 (9.3s)** |
| `f5c-repeat` (21:40) | 같은 테스트 `--repeat-each 10`, JSON | 3.14 → 8.57 | exit 0, **20 통과 (29.0s)** — expected 20 · unexpected 0 · flaky 0 · skipped 0, ko 10 / en 10, 최대 retry 0 · `due date Tab stops` 20 번 모두 4 |
| `f5c-walks` (21:41) | `-g 'K-2 the new-task\|K-4 the gantt\|K-6 the user menu\|E2E-08'` (`p8-keyboard.spec.ts` + `e2e-08-gantt-schedule.spec.ts` — P8-FIX-F4 의 settle 걷기, 방어와 함께) | 7.33 → 10.66 | exit 0, **10 통과** — expected 10 (ko 5 / en 5) · unexpected 0 · flaky 0, 최대 retry 0 · K-2 5.8 / 4.7 · K-4 4.4 / 2.3 · K-6 7.1 / 4.7 · E2E-08 12.2 / 10.4 · 12.2 / 10.3 s (ko / en) |

  FE (단위, `npx vitest run tests/app/focus-trap-recheck.test.tsx`): 모듈·설치 줄이 생기기 전 (테스트 파일은 모듈을 import 하지 않음 — 방어는 실제 루트 라우트의 `RootLayout` 이 설치) **`Tests 3 failed | 2 passed (5)`** — 1 (Tab 뒤 둘째 Tab)·2 (Shift+Tab 거울)·5 (해제 — `expected 0 to be greater than 0`) 빨강, 3 (둘째 키 없이 재검사만 — Mantine 의 `candidates[0]` 그대로)·4 (재검사 전 포인터 누름 — 방어는 손대지 않음) 초록 (Mantine 자신의 동작); 모듈과 함께 5 통과.
- **가드 기록 (P8-FIX-F5, §14.2 형식 — 작업 트리에서 커밋 없이 부수고 되돌림; 단위 = `npx vitest run <그 테스트 파일>`, E2E = 래퍼 `f5-e2e.sh … -g 'DEF-20261116-01 the new-task dialog' --retries=0`)**:

| 일시 | 가드 (파일:줄 — 무엇을 막는가) | 부순 방법 | 실패한 테스트 (수·이름) | 실패 지점이 기대와 일치? | 원복 확인 |
|---|---|---|---|---|---|
| 2026-11-17 20:41 | `src/app/layouts/AppLayout.tsx` `OWN_ESCAPE` 의 `:not([aria-haspopup="false"]):not([aria-haspopup=""])` — 팝업 없는 펼친 컨트롤에서 Esc 는 층을 접는다 (F3, 리뷰 R4) | 두 절을 뺌 (`[aria-haspopup][aria-expanded="true"]`) | FE 2 실패 — `1024 px, layer open, focus on an expanded control with aria-haspopup="false" (no popup): Escape folds the navigation and puts the focus on the menu button` · 같은 것 `aria-haspopup=""` (335 줄: "메뉴 열기" 단추 없음 — 층이 열린 채) | 예 — 새 두 경우만 (나머지 15 통과) | sha1 `732c4fec…` 전·후 같음 → 17 통과 |
| 2026-11-17 23:16 | `src/app/layouts/RootLayout.tsx:14` `useFocusTrapRecheckGuard();` — 포커스 가둠의 늦은 재검사 방어의 설치 (F4, DEF-20261116-01) | 그 줄만 지움 (import 는 남김 — vitest·Vite 개발 서버는 타입 검사를 하지 않음) | FE 3 실패 (`3 failed \| 2 passed (5)`) — `Tab out of the date input, then a second Tab before the re-check: the focus stays where the second Tab put it` ("취소" 로 되돌아감) · `Shift+Tab mirrored: …` ("제목" 으로) · `the app unmounts while a re-check is pending: no listener and no timer of the guard is left behind` (`the guard listens to keys and pointer presses on window: expected 0 to be greater than 0`) | 예 — 방어가 하는 세 경우 (재검사만·포인터 누름의 두 경우는 Mantine 그대로라 통과) | sha1 `0b7af5c5…` 전·후 같음 → 5 통과 |
| 2026-11-17 23:17 | 같은 줄, E2E (`f5d-guard-red`, load 4.72 → 5.34) | 같음 | E2E 2 — 강제 경쟁 테스트 ko·en, 406 줄 포커스 읽기: `Error: the focus is on "Create" once the re-check ran (it is on "취소")` · `… (it is on "Cancel")` | 예 — 포커스 읽기에서 | 같음 → `f5d-guard-green` 2 통과 (11.8s, load 5.12 → 5.37) |
- **실행 기록 (P8-FIX-F6, 2026-11-18 07:51 ~ 08:21 KST, worktree `jf/T-20261118-070202-44e2`, base `06cedef`, 커밋 `964adc2` (F6-A)·`39325d3` (F6-B) + 이 기록의 커밋 (F6-C — 문서만, 테스트 코드는 `39325d3` 과 같음))**: 13차 리뷰 후속 (R1·R2·R3·R5) — F6-A 포커스 가둠 재검사 방어의 모듈 주석을 코드가 하는 일 그대로 (같은 modal 요소가 아직 연결돼 있고 `MODAL` 에 맞으면 — 닫히는 모달도, 두 타이머 사이의 모든 포커스 이동을 되돌리는 둘째 한계, 방어가 물러서는 경우 — 주석 줄만, 주석을 뺀 코드는 base 와 같음 — 리뷰 R1·R3), F6-B 되돌림 조건을 하나씩 고정하는 단위 2 (`laterTabs === 0`·`dialog.contains`) + `:disabled` 는 방어라는 주석 (리뷰 R2), F6-C 이 문서 (§11 간트 막대 행의 "소스 읽기는 일부만" — 리뷰 R5, DEF-20261116-01 행·열린 항목 행). 앱의 실행 줄은 바뀌지 않았으므로 대상 E2E 한 번만: 강제 경쟁 테스트와 K-2 (아래 표). FE: `npm run test` 74 파일 **941 통과** (939 + `focus-trap-recheck.test.tsx` 2 (F6-B) — 그 파일 7), lint·typecheck·build 0 (F6-C 의 마지막 확인). **전체 E2E 는 이 카드의 품질 게이트와 Queen 의 main 재검증의 몫** — 개발자는 돌리지 않았고 여기에 수를 적지 않는다. 사람의 VoiceOver 결과 (§11 간트 막대 행) 는 이 카드 동안 오지 않음 — 그대로 실제 기기에서 미검증.
- **측정 (P8-FIX-F6) — 대상 실행** (C-6 래퍼 `f6-e2e.sh`, `CI=1`, `--retries=0`; 다른 게이트·E2E 없음 — `GATE_RUNNING` 없음):

| 실행 | 무엇 | 1 분 load 전 → 후 | 결과 |
|---|---|---|---|
| `race-k2` (08:18) | `p8-keyboard.spec.ts -g 'K-2 the new-task\|DEF-20261116-01 the new-task'` — 강제 경쟁 테스트 (P8-FIX-F5) 와 K-2 의 settle 걷기, `39325d3` 의 방어 (실행 줄은 `06cedef` 와 같음) | 3.98 → 6.32 | exit 0, **4 통과 (21.8s)** — JSON `stats` expected 4 · unexpected 0 · flaky 0 · skipped 0, ko 2 / en 2, 최대 retry 0 · 강제 경쟁 7.8 / 7.8 s · K-2 8.4 / 8.7 s (ko / en) · `due date Tab stops` 4 / 4 · teardown `5 accounts in taskflow_e2e, 0 in taskflow` · 첨부 0 · 마감 알림 0 · 격리 확인 (`9 Flyway migrations applied`) · 로그에 토큰 표기 0 · 끝난 뒤 포트 8091·5174 비어 있음 |

- **가드 기록 (P8-FIX-F6, §14.2 형식 — 작업 트리에서 커밋 없이 부수고 되돌림; 단위 = `npx vitest run tests/app/focus-trap-recheck.test.tsx`, 부순 판은 `964adc2` 의 모듈 (sha1 `a4a94fe2…`) 에서 한 절만 정확한 문자열 치환으로 뺀 것 — 줄 번호는 `39325d3` 기준 (F6-B 는 그 위에 주석 줄만 더함); 뒤 판의 줄 번호는 각 행의 괄호 (P8-FIX-F7 — `grep -n` 실행, 그 사이 주석 줄만 더해져 실행 줄은 같으므로 가드 실행은 그대로 유효, P8-FIX-F6 리뷰 c2 R3))**:

| 일시 | 가드 (파일:줄 — 무엇을 막는가) | 부순 방법 | 실패한 테스트 (수·이름) | 실패 지점이 기대와 일치? | 원복 확인 |
|---|---|---|---|---|---|
| 2026-11-18 07:51 | `src/app/focus/focus-trap-recheck.ts:89` (`25aada7`·main `f608c2d` `:104`, P8-FIX-F7 `090cefe` 뒤 `:121`) `recheck.laterTabs === 0` — 뒤 Tab 이 없으면 재검사 그대로 (F3 a, 리뷰 R2) | `recheck.laterTabs === 0 \|\| ` 를 뺌 | FE 1 실패 (`1 failed \| 6 passed (7)`) — `a Tab out of the date input that the browser sent to a later control inside the dialog, no second key: the re-check still stands` (기대 "취소", 받은 "만들기") | 예 — 새 경우 (a) 만 (기존 5·(b) 통과) | sha1 `a4a94fe2…` 전·후 같음 → 7 통과 |
| 2026-11-18 07:52 | 같은 파일 `:95` (`25aada7`·main `f608c2d` `:110`, `090cefe` 뒤 `:127`) `dialog.contains(before)` — 대화상자 밖의 자리로는 돌려놓지 않음 (F3 b, 리뷰 R2) | `!dialog.contains(before) \|\| ` 를 뺌 | FE 1 실패 (`1 failed \| 6 passed (7)`) — `a Tab out of the date input sent out of the dialog, then a second Tab from outside before the re-check: nothing is put back outside the dialog` (기대 "취소", 받은 "대화상자 밖 단추") | 예 — 새 경우 (b) 만 | 같음 → 7 통과 |
| 2026-11-18 07:52 (탐침) | 같은 줄 `before.matches(':disabled')` — 비활성 요소로는 돌려놓지 않음 (F3 c) | ` \|\| before.matches(':disabled')` 를 뺌 | 실패 없음 — 단위 파일 + 버린 탐침 파일 `2 passed (2)`·`9 passed (9)`: 관찰할 수 없음 (아래) | 해당 없음 — 실패할 수 없는 테스트는 더하지 않음 | 같음 → 9 통과 |

  `:disabled` 탐침 (jsdom 30.1.3, 버린 파일 `focus-trap-recheck-disabled.probe.test.tsx` — 커밋 안 함, 작업 트리에서 지움): 탐침 1 — 비활성 Mantine `Button` 의 `focus()` 뒤 포커스는 그대로 "취소" (부순 판·원래 판 모두): jsdom 에서 비활성 단추의 `focus()` 는 아무것도 하지 않는다 (실행 — jsdom `helpers/focusing.js` 의 코드 읽기와 맞음). 탐침 2 — 경쟁에서 적어 둔 요소 ("만들기") 를 재검사의 이동 ("취소" 의 `focus`) 때 비활성으로 만들어 다른 조건이 모두 통과하게 하고 둘째 Tab 뒤 `create.focus()` 호출을 셈: 원래 판 0 회·부순 판 1 회, 포커스는 둘 다 "취소" — 그 검사를 빼도 보이는 결과는 같다 (실행). 브라우저는 HTML focusable-area 규칙 (비활성 컨트롤은 포커스할 수 없고 포커스 단계가 아무것도 하지 않음) 대로 같다고 봄 (명세 읽기 — 브라우저에서 실행 안 함). 그래서 그 검사는 방어로 남기고 모듈 주석에 그렇게 적음 (`39325d3`).
- **주기 2 (P8-FIX-F6, 2026-11-18 08:49 ~ 08:52 KST, 덩어리 F6-D — 리뷰 c1 R1~R4, 주석·문서 문구만)**: 모듈 주석 (R1 둘째 한계의 알려진 경우 — 코드 읽기, R2 "막는다"·"멈춘다", R3 `:disabled`, R4 닫히는 대화상자) 과 §11 열린 항목 (R1·R2) 만 고침 — 실행 줄·단위 파일·E2E 는 바꾸지 않음 (주석을 뺀 모듈이 `06cedef` 와 같음 — 비교 실행, 코드 99 줄). 검사 (실행): `npm run lint`·`npm run typecheck`·`npm run build` exit 0, `npx vitest run tests/app/focus-trap-recheck.test.tsx` `7 passed (7)`. 전체 단위·Playwright 는 돌리지 않음 (테스트 단계·품질 게이트의 몫). R5 (경우 (b) 의 `pressTab(null)`) 는 받지 않음.
- **실행 기록 (P8-FIX-F7, 15차, 2026-11-18 12:15 ~ 12:36 KST, worktree `jf/T-20261118-121253-0251`, base `f608c2d`, 커밋 `090cefe` (F7-A) + 이 기록의 커밋 (F7-B) — P8-FIX-F6 리뷰 c2 R1~R3, 주석·문서 문구만)**: 모듈 주석 — 둘째 한계의 알려진 경우에 셋째 포커스 이동 `ErrorAlert` 의 `focusOnShow` effect (폼 전체의 오류, 고유 날짜 입력이 있는 네 모달 모두 — 코드 읽기, R1) 와 "폼의 오류 알림" 을 더하고, "`window` 에 막히지 않고 닿은 Tab 은 가둠이 내보낸 것" 을 열린 모달로 좁혀 나가는 전환 중의 모달 (가둠이 이미 꺼져 재검사 없음 — 괄호는 둘째 한계로만 작용, Mantine 9.7.3 `ModalBaseContent`·`Transition`·`use-focus-trap` 코드 읽기, R2) 을 따로 적고, `MODAL`·`Recheck`·`dialog`·"How" 머리 주석을 같은 뜻으로 고침. §11 열린 항목 행에 같은 R1·R2 문구, 위 가드 표에 뒤 판의 줄 번호 (R3 — `:104`·`:110` at `f608c2d`, `:121`·`:127` after `090cefe`, `grep -n` 실행). 실행 줄·단위 파일·E2E 는 바꾸지 않음 — 주석을 뺀 모듈이 `f608c2d` 와 같음 (비교 실행 — `/* … */`·`//` 주석을 걷어 낸 빈 줄 아닌 줄의 대조: `base code lines: 99 | new code lines: 99 | equal: True`). 검사 (실행): `npm run lint`·`npm run typecheck`·`npm run build` exit 0, `npm run test` `Test Files 74 passed (74)`·`Tests 941 passed (941)`, `npx vitest run tests/app/focus-trap-recheck.test.tsx` `7 passed (7)`. Playwright 는 돌리지 않음 (품질 게이트의 몫).
- **실행 기록 (P8-T26, 15차, 2026-11-18 12:19 ~ 14:02 KST, worktree `jf/T-20261118-121253-6735`, base `f608c2d`, 커밋 `f271bb4` (T26-A)·`9c1d24a` (T26-B)·`b776294` (T26-C)·`6758598` (T26-D) — D-100 = A, 운영 쿠키 `__Host-` 접두사; Queen 이 마무리 문서 정리에서 적음)**: 백엔드 — 새 `ProductionHostPrefixCookieHttpSecurityTest` (실제 HTTP·prod 프로필: `__Host-XSRF-TOKEN` 속성 {Path=/, Secure, SameSite=Lax}·`__Host-TASKFLOW_SESSION` {Path=/, Secure, HttpOnly, SameSite=Lax}, 일반 이름 `Set-Cookie` 없음, 로그인 → `GET /auth/me` 200 → `PATCH /auth/me` 200 (이중 제출), 헤더 없음 403·일반 이름 세션 401·일반 이름 CSRF 403, 중복 `__Host-` 세션 401·중복 CSRF 403) · `ProductionSettingsInitializerTest` 새 3 (값 부정·받는 `secure` 철자, 실제 prod yml 을 환경 변수·옛 철자·소문자·명령줄로 덮으면 거부, prod yml 값) — 백엔드 2328 → **2333** (254 스위트). 웹 — `csrf.test.ts` 6·`upload.test.ts` 3 새 경우 — FE 941 → **950**. E2E — smoke·E2E-01 이 실행 모드마다 이름 하나 (풀스택 prod 모드 = `E2E_BASE_URL` 있고 `E2E_STACK` ≠ `e2e`). 가드 (작업자 — 작업 트리에서 하나씩 부수고 sha1 같게 원복): G1 prod 세션 이름 → 일반 이름 5 빨강 · G2 CSRF 저장소에 일반 이름 문자열 2 · G3 중복 필터에 일반 이름 1 · G4 고정 검사 빼기 2 · G5 웹 읽기를 일반 이름만 7 · G6 배운 이름 무시 4 · G7 실행 모드 뒤집기 2. Chromium 탐침 (실행 — Playwright 1.64.1, Chromium 156.0.8078.4, 커밋 안 함): 평범한 `http://localhost` 응답의 `__Host-` + `Secure; Path=/`·Domain 없음 쿠키를 저장·노출·되돌려 보냄, `Secure` 없는 `__Host-` 는 거부. 전체 E2E: 1회차 132/1 ([en] E2E-12 60 s 시간 초과 — load 38~40, 모든 단계 오류 없음, 이 카드가 건드리지 않은 테스트 — 그 테스트만 ko 19.2 s·en 19.4 s 통과) → 낮은 부하에서 한 번 더 (Queen 허용) **133 모두 통과** (ko 66 + en 67, 재시도 0, `taskflow` 0). 게이트 (1회차, E2E 133) 통과. Queen 의 main 재검증·가드 2·풀스택 확인은 D-111.
- **실행 기록 (P8-T02, 16차, 2026-11-18 16:14 ~ 18:26 KST, worktree `jf/T-20261118-161418-4bb7`, base `c1e5ed6`, 커밋 `0e3e6a7` (T02-A 계약)·`d265371` (T02-B 쓰기 한도)·`1d15eeb` (T02-C 워크스페이스 첨부 용량) + 이 기록의 커밋 (T02-D 웹 문구·이 문서) — D-093 최소안·D-092 축소 Option 2 (D-110); 범위 S1 = A·B, S2 = C, S3 = D, 한 작업 트리에서 차례로)**: 계약 — 다섯 쓰기 (`createComment`·`uploadTaskAttachment`·`uploadCommentAttachment`·`createTask`·`createProject`) 에 429 `RATE_LIMITED` + `Retry-After`, 두 업로드의 422 설명에 워크스페이스 첨부 용량 (새 오류 코드 없음, redocly 2.71.0 통과 — 경고 1 `info-license` 는 base 와 같음). 백엔드 — 쓰기 한도 4개 (§6.6 R-12~R-14 — 판정 순서의 마지막에 세고, 커밋되지 않으면 되돌림; 업로드의 permit 은 AR-07 때문에 `task.application.TaskAttachments` 에서, ADR·ArchUnit 변경 없음), 워크스페이스 첨부 용량 (§6.10 L-15 — 두 업로드 트랜잭션의 첫 행 잠금 `workspaces` 행 `FOR UPDATE`, V10 없음). 합 쿼리 측정 (`perfTest` — 대상 워크스페이스 3 프로젝트·60 Task·**5,000행** (삭제 1,000), 잡음 워크스페이스 2,000행, `ANALYZE TABLE` 뒤): 전체 스캔 없음 (`uq_projects__workspace_id_id` → `uq_tasks__project_id_id` → `ix_attachments__task_id_comment_id_created_at`), 워밍업 10 뒤 100회 **중앙값 1.785 ms**·p95 1.879 ms·최대 1.973 ms. 웹 — 업로드 화면의 422 문구가 개수 상한과 워크스페이스 첨부 저장 용량을 함께 말한다 (ko·en, `detail` 을 읽지 않음, 용량 숫자는 설정값이라 적지 않음); 다섯 쓰기의 429 는 모두 이미 코드의 공통 문구 (`ErrorAlert`·`errorText` — 댓글·대댓글 폼, 업로드, Task 폼, 빠른 추가, 프로젝트 만들기 모달·개인 할 일 기본 프로젝트; 코드 읽기) — 업로드 두 경로만 새 테스트. 가드 (작업자 — 작업 트리에서 하나씩 부수고 sha1 같게 원복): G1 Task 생성 acquire 삭제 1 빨강 · G2 롤백 환불 삭제 1 · G3 업로드 permit 삭제 1 · G4 용량 검사 끔 통합 5 + 단위 1 · G5 워크스페이스 행 `FOR UPDATE` 뺌 경쟁 테스트 3회 모두 · G6 ko 업로드 문구를 base 로 3 · G7 en 문구 1 · G8 업로드 화면이 429 에 자기 문구 2. 수: 백엔드 2333 → **2353** (254 → 257 스위트, 0 실패, P-21 54/54), 웹 950 → **955** (74 파일), E2E **133 모두 통과** (ko 66 + en 67 — 새 E2E 없음, expected 133·unexpected 0·flaky 0·skipped 0, 최대 retry 0, `taskflow` 0, 4.6 분, 1 분 load 4.85 → 11.77). 마무리 문서 (ADR-005·ADR-011 §3.4 표 줄·security-review·운영 문서·env 예시의 `TASKFLOW_ATTACHMENT_WORKSPACE_QUOTA`·decision-log) 는 Queen.
- **실행 기록 (P8-T02 cycle 2, 16차, 2026-11-18 18:45 ~ 22:56 KST, 커밋 `e05b734` (T02-E) — 리뷰 c1 R1~R4; Queen 이 마무리 문서 정리에서 적음)**: R1 — 워크스페이스 행 잠금을 project 모듈의 `ProjectAccessService.lockWorkspaceForUpdate` (잠그지 않는 `findById` → `WorkspaceAccessService.lockForUpdate`) 로 옮김, attachment 저장소는 `workspaces` 표를 더 이상 부르지 않는다 (ADR-001 §3.3·개요 §3.4 R1), 잠금 순서 그대로 · R2 — 세지 않는 `RateLimiter.check` (창이 이미 찼을 때만 429 + `Retry-After`) 를 댓글·Task·프로젝트 생성의 첫 문장과 두 업로드의 파일 처리 전 (`TaskAttachments.checkUploadLimit` — 트랜잭션 없음) 에, 세는 `acquireForWrite` 는 그대로 마지막 · R3 — 합 쿼리 5,000행 중앙값 1.979 ms·50,000행 18.967 ms (p95 19.474·최대 21.465, 같은 인덱스 계획, 행당 ≈0.38 µs) · R4 — 안 쓰는 생성자 지움. 가드: G9 업로드 사전 검사 삭제 4 빨강 · G10 생성 사전 검사 삭제 3 빨강 (403·404·404 가 429 대신) · G11 잠금 호출 삭제 경쟁 테스트 3회 `[201, 201]`. 수: 백엔드 **2355** (257 스위트, 0 실패, P-21 54/54), E2E **133 모두 통과** (`full-c2.json` — ko 66 + en 67, unexpected·flaky·skipped 0, 최대 retry 0). 리뷰 c2 APPROVE (security·architecture PASS — low 넷은 P8-FIX-B11). 게이트 cycle 2 통과 (E2E 133).
- **실행 기록 (P8-FIX-B2 ⑤ + ⑫~⑭, 16차, 2026-11-18 16:20 ~ 17:37 KST, worktree `jf/T-20261118-161419-f2a3`, 커밋 `1067349`·`aa3f6c7`·`4dbf389` — main 에서는 `846d1a3`·`f397c7b`·`afc2416`; Queen 이 적음)**: ⑤ prod 의 `TASKFLOW_DB_SSL_MODE` 검증 모드만 (Connector/J 3.5.11 `SslMode` javap 표 — 거부 18 값·별칭, 받는 철자 15 + 공백 3, 실제 prod yml 경로, 드라이버 파싱 전제) · F2 (Queen 추가) `spring.datasource.url` 덮어쓰기는 검사 밖 — 실행으로 확인, 남은 위험 D-112 를 적은 테스트 · ⑫ 서블릿 컨텍스트 매개변수가 CSRF 쿠키 이름 고정을 비켜감 (실행) → 쿠키 빈이 prod 에서 이름·`Secure` 재검사 (`ProductionCookieNameContextParameterHttpSecurityTest` 2) · ⑬ 전제가 `environment.getProperty` 도 · ⑭ 상수 같음. 가드: F1 검사 끔 2/25 · F3 CSRF 이름 재검사 삭제 1/2 · F4 `ConfigurationPropertySources.attach` 삭제 4/26 · F5 상수 바꿈 1/26. 수: 백엔드 2340 (그 시점 브랜치), 실제 TLS DB `verify-full` prod 기동 `ProductionDatabaseTlsIntegrationTest` 4/4·평문 서버 거부 3/3. 게이트 1회차 통과 (E2E 133).
- **실행 기록 (P8-FIX-B10, 16차, 2026-11-18 16:20 ~ 17:16 KST, worktree `jf/T-20261118-161419-b0b0`, 커밋 `3bdc285`·`7cca1ef` — main 에서는 `de1e325`·`6fbfae0`; Queen 이 적음)**: 운영 `__Host-` 쿠키의 지우는 줄 단언 (실제 HTTP, prod — 가입·로그인 회전의 CSRF 줄 `Expires` epoch+10 s·`Max-Age` 없음, 로그아웃의 세션 줄 `Max-Age=0` + `Expires` epoch·CSRF 줄, 모두 `Path=/`·`Secure`·`SameSite=Lax`·Domain 없음) · `DuplicateCookieFilter` (b) — 동작 불변, 로그 "expiry header(s) sent for non-canonical variants" + `__Host-` 주석 · 웹 — 업로드 경우 이름 바꿈 + 비워진 `__Host-` 변종, 거절된 갱신 뒤에도 배운 `__Host-` 이름. 가드: G-A1 지우는 줄의 `Secure` 뺌 새 HTTP 테스트 빨강 · G-A2 (a) 로 바꿈·G-A3 옛 로그 문구 각각 새 단위 경우 빨강 · G6 배운 이름 무시 6 빨강 · F4 실패 때 이름 잊기 1 빨강. 수: 백엔드 2335 (그 시점 브랜치), 웹 952. 게이트 1회차 통과 (E2E 133).
- **실행 기록 (P8-FIX-B11, 17차, 2026-11-19 07:40 ~ 2026-11-20 18:20 KST, worktree `jf/T-20261119-073319-3778`, 커밋 `1f717d5`·`4bff443`·`633046a`·`41a4e52` (cycle 2) — main 에서 같은 해시 (fast-forward); Queen 이 적음)**: ① prod 기동의 DB 변수 모양 — `TASKFLOW_DB_HOST` 허용 목록 (호스트 이름·IPv4 `[A-Za-z0-9-]+(\.[A-Za-z0-9-]+)*` 또는 대괄호 IPv6), `TASKFLOW_DB_PORT` 1~65535 숫자, `TASKFLOW_DB_NAME`·`TASKFLOW_DB_SSL_CA` 는 `& ? # ;` 없이 — 실제 prod yml 경로로 드라이버 전제를 실행 (CA 끝 `&sslMode=trust` → TRUST, 호스트의 `address=(…)(sslMode=disable)` → 첫 주소 DISABLE — `HostAddress.sslMode`), 호스트 거부 22·포트 거부 15·받는 모양, 배포 값은 `docker-compose.yml`·env 예시를 읽어서 · ② `sslMode` 원래 값 비교 · ③ 컨텍스트 매개변수 항목마다 기동 · ④ `duplicateCookieFilter` prod 확인 · ⑨ `lockWorkspaceForUpdate` 직접 테스트 (NOWAIT 1205 / HY000). 가드: G1 (덧붙이기 거부 끔) 2 빨강 · G2 (strip 되살림) 1 · G3 (CSRF 저장소의 secure 검사 뺌) secure 항목만 · G4 (필터 검사 뺌) 필터 항목 셋 · G9a~c 각 1 · D1 (호스트 허용 목록 끔) 4 · D2 (포트 검사 끔) 3 · D3 (포트 범위 뺌) 1 · D4 (IPv6 갈래 뺌) 2. 수: 백엔드 2375 (259 스위트, 그 시점 브랜치), 웹 957, Redocly 유효. 리뷰 c1 REQUEST_CHANGES (R1 medium 주소별 sslMode) → c2 APPROVE. 게이트 cycle 2 통과 (E2E 133).
- **실행 기록 (P8-T09 2단계, 17차 — 측정과 결과는 §12 "Phase 8 실행 결과 — 2단계"; main `2ba9e57`·`6d14a1a`·`9e6e163`; Queen 이 적음)**: 작업자 perfTest A·B 25/25, Queen 재측정 24/25 (실패 1 = 계획 가드가 DEF-20261120-01 을 잡음 → P8-FIX-B13), 토큰 보존량 최악 3.29 MB/요청 (D-113 — 상한 20,000 유지). 가드: R1 (size 100 만 고정을 뺌) 새 단언 빨강 · cycle 2 채움 단언 (한 글자 짧게) 빨강. 리뷰 c1 APPROVE (Queen 이 R1 medium 으로 돌려보냄) → c2 APPROVE. 게이트 cycle 2 통과 (E2E 133). T23-G15 해소.
- **실행 기록 (P8-T20 2단계, 17차 — 판정과 가드는 `security-review.md` P8-10 ~ P8-21; main `a3119ec`·`01a2fcd`·`9968dd1`·`0b3cee8`; Queen 이 적음)**: 새 클래스 `security.Phase8Stage2WriteLimitSecurityTest` (2)·`security.Phase8Stage2RequestBodyHttpSecurityTest` (5 — P8-S-07 현재 동작 고정 셋 포함). 가드 G1 ~ G22 (복원은 git 기준 blob·깨기 전 해시와 대조). 보안 패키지 745 → 752. 리뷰 c1·c2 REQUEST_CHANGES → c3 APPROVE. 게이트 cycle 3 통과 (E2E 133). T23-G07·G12 해소, G13 부분 (U-11 브라우저 쪽 UNVERIFIED — Queen 결정).
- **실행 기록 (P8-FIX-B12, 18차, 2026-11-20 23:0x ~ 2026-11-21 06:3x KST, worktree `jf/T-20261120-225611-fb0c`, 커밋 `9038574`·`5fb4488` — main 에서 같은 해시 (fast-forward); Queen 이 적음)**: 새 `MultipartGateFilter` (보안 체인 뒤, 디스패치 다섯) — REQUEST 는 업로드 두 경로의 POST 만 multipart 해석, 그 밖 415 (`sendError` 없이, 보안 헤더·CORP), 비 REQUEST 는 `Content-Type` 을 숨기는 래퍼. 새 `MultipartGateFilterTest` (46 — 함정 요청은 `getParameter*`·`getParts`·`getPart`·`getInputStream`·`getReader` 에서, 함정 응답은 `sendError` 에서 실패) · `MultipartGateFilterOrderTest` (1) · P8-S-07 고정 셋 셋을 뒤집고 이름 바꿈 (양성 대조, `X-XSRF-TOKEN` C1 바이트 방화벽 거부, 공개 액추에이터·HEAD) · `AttachmentUploadLimitHttpIntegrationTest` 회귀 ④ (없는 경로 413 → 415 — 원시 소켓, 업로드 경로 줄 그대로). 가드: GA1 (모든 경로 허락) 18/46 · GA2 (모든 메서드) 4 · GA3 (비 REQUEST 덮개 뺌) 4 · GA4 (`getParameterMap` 을 Tomcat 에) 35 · GA5 (`sendError` 로 415) 32 · GA6 (헤더 작성기 뺌) 32 · GA7 (대소문자 구분) 2 · GA8 (공백 안 자름) 1 · GA9 (`Content-Type` 안 숨김) 35 · GA10 (리졸버에 원본 요청) 31 · GA11 (`getParts` 를 Tomcat 에) 35 · GB1 (비 REQUEST 덮개 뺌 — HTTP) 핀 ③ 의 거부 셋 각각 빨강 · GB2 (REQUEST multipart 모두 허락) 핀 ①②·④ 빨강. 수: 백엔드 2429 (그 시점 브랜치). 리뷰 APPROVE (spring-web 7.0.10·webmvc·tomcat 11.0.27 바이트코드). 게이트 1회차 통과 (E2E 133).
- **실행 기록 (P8-FIX-B13, 18차, 2026-11-20 23:0x ~ 2026-11-21 00:26 KST, worktree `jf/T-20261120-225611-8340`, 커밋 `4f2fffe`·`b6419ec` — main 에서는 `a644dfb`·`39039e8`; Queen 이 적음)**: 목록 개수·대시보드 상태×담당자 집계 → `FORCE INDEX (ix_tasks__project_id_archived_at_created_at)`, 보드 개수 둘 → `…_status_id_position` (대표 DB EXPLAIN ANALYZE 후보 비교 — Order 7 `compareCandidates`). `TaskListDefaultSortPlanIntegrationTest#theCountStatementsArePinnedToAProjectPrefixedIndexForEveryFilter` (8 범위 — 힌트 글자·EXPLAIN 키·ALL 없음·힌트 있음 = 없음 개수) · Order 6 — 1단계 13 요청 `tasks` 전체 훑기 없음, listTasks 7 개수 힌트 글자, 보드·대시보드 집계 힌트 글자. 가드: 힌트 셋 뺌 → IT 21 라벨·Order 6 14 라벨 빨강 · (Queen, 마무리 — D-114) 상태 사용 수 힌트 뺌 → g18-statushint. 작업자 perfTest 25/25 (측정 창 — 00:12~00:16 Queen 의 팩토리 테스트가 끼어듦), clean build 2383. **Queen 재측정 (D-081, 2026-11-21 00:49~00:56, load1 1.3~2.3)**: 25/25 — NFR-122 p95 최대 18.8 ms (30 오퍼레이션), NFR-123 41.5 ms (대표 P101 타임라인) / 43.1 ms (BoardTimeline 2,000), 1단계 13 요청·SELECT 94 전체 훑기 0·고정 23 곳 모두 사용·listTasks 7/7 개수 고정, 대시보드 12·65 전체 훑기 0·고정 18 곳 모두 사용 (팩토리 `runtime/reports/queen-wave18/perf-queen/`). 리뷰 APPROVE (R1 선택성 필터 — Queen 이 받아들임, D-114). 게이트 1회차 통과 (E2E 133). DEF-20261120-01 해소.
- **실행 기록 (P8-T16 2단계, 18차, 2026-11-20 23:0x ~ 2026-11-21 00:1x KST, worktree `jf/T-20261120-225611-2c19`, 커밋 `607ef05`·`72001d8` — main 에서는 `84e0122`·`9b6bb34`; Queen 이 적음)**: ci.yml 만 — OSV 런타임 커버리지 (`--all-packages`)·`list-complete` 표지·`effectiveUntil` 상한·mawk 호환, 새 `image` 잡. 작업자 하네스 (팩토리 스크래치 `t16a.sh` — 목록 단계 13 경우 × 호스트·ubuntu:24.04, 런타임 단계 15, 기준 결함 재현 3, 실제 osv 2, awk 행렬 16 입력 × 3 구현 — 예상과 다름 0), 두 이미지 로컬 빌드 (임시 태그 지움), actionlint 1.7.12 0 줄 (Queen 재실행). **원격 실행 미실행**. 리뷰 APPROVE. 게이트 1회차 통과 (E2E 133).
- **실행 기록 (P8-T19, 18차, 2026-11-20 23:0x ~ 2026-11-21 01:1x KST, worktree `jf/T-20261120-225611-c934`, 커밋 4 — main 에서는 `a40eaff`·`9193b3a`·`be8b4bc`·`3ea4954`; Queen 이 적음)**: 새 스킬 `taskflow-release-check` (릴리스 체크리스트 (b)~(h)). 리허설 (worktree 에서 안전한 단계 — 팩토리 `runtime/reports/T-20261120-225611-c934/rehearsal.md`): G1 2382/0 · G2 54/54 · G4~G7 957 · G8 E2E 133 (표지 규칙) · G12 · G14 · E1 런타임 차단 0 · E2 0 · 문서 31/31 · L1~L33. 풀스택 C1·C2·C5·G13 은 P8-T24 때 (사용자 결정). 리뷰 c1 APPROVE → Queen 이 돌려보냄 (G13/C1 의 개발 DB 대체 증거·E1 규칙) → c2 REQUEST_CHANGES (다이지스트 명령·볼륨 비교) → c3 APPROVE. 게이트 cycle 3 통과 (E2E 133).
- **실행 기록 (P8-T18 최종본, 19차, 2026-11-21 15:5x ~ 19:01 KST, worktree `jf/T-20261121-154620-b282`, 커밋 `c353043`·`e1461a2`·`ef1a0e7` — main 에서 같은 해시 (fast-forward); Queen 이 적음)**: 문서만 — 체크리스트 항목은 실행하지 않았다 (P8-T24). 읽기 검사: (f) 경로 31/31, (g) 40 행 (L1~L33 은 base 와 대조 — 지운 행 없음), 출처 문구 39 곳, 체크리스트 ↔ 스킬 명령 글자 21/21, 스킬 bash 블록 8 개 `bash -n` 0 (구문만). 설치된 Playwright 1.64.1 의 JSON 보고자 변수 순서는 소스 읽기. 리뷰 APPROVE (R1·R2·R3 — D-115 문서 정리에서 고침). 게이트 1회차 통과 (E2E 133).
- **실행 기록 (P8-FIX-B14, 19차, 2026-11-21 15:5x ~ 19:13 KST, worktree `jf/T-20261121-154620-1c41`, 커밋 `6c1bdab`·`3e24c39`·`7eabb9e` — main 에서는 `873746f`·`7c0636d`·`68347ca`; Queen 이 적음)**: 가드 — G-A1 (게이트 등록에서 ASYNC 뺌) `theGateIsRegisteredForEveryDispatcherType` 빨강 · G-A2 (게이트가 공용 문제 작성기 대신 자기 본문) 핀 ① 의 새 표지 셋만 빨강 · G-B1 (상태×담당자 집계의 힌트 뺌) 이름으로 고른 대시보드 계획 둘 빨강 · G-B2 + G-B3 (목록 개수를 다른 인덱스로 + 대시보드 표지 이름 바꿈) 15 빨강 (힌트 글자 7 · 개수 문장 #3 의 고정 사용 7 — Q12 세 요청 포함 · 이름으로 고르기 1), 요약 줄 0/7 — 모두 바이트 복원 뒤 녹색. 녹색: 게이트 클래스 53/53 (2 + 46 + 5) · perfTest 클래스 13/13 (측정 창 18:59~19:03, load1 1.55 → 3.70) · clean build 2431 (작업자). OSV ⑧: 고정 이미지, 픽스처 = 런타임 잠금 파일 87 좌표 + `commons-text:1.9` — 예외 없음 런타임 단계 exit 1 (CRITICAL), `[[IgnoredVulns]]` 있음 exit 0·좌표 88/88 (보낸 것: 88 좌표 × 2 회). actionlint 1.7.12 0 줄. 리뷰 APPROVE (low 2·info 4 → 후속 후보). 게이트 1회차 통과 (E2E 133).
- **실행 기록 (P8-FIX-F8, 21차, 2026-11-22, worktree `jf/T-20261122-091734-a9d6`, 커밋 `9c12941` — main 에서 같은 해시; Queen 이 적음)**: DEF-20261122-01 — 리눅스 Chromium(Playwright 1.64.1 noble 이미지의 브라우저 서버 + 호스트의 테스트 실행기, 루프백 노출)에서 재현. 기본 이미지(`system-ui` = WenQuanYi Zen Hei)는 녹색, DejaVu Sans 를 읽기 전용으로 붙이면 CI 와 같은 표지로 빨강(SCR-12 페이지·본문 폭, SCR-15 `Attach files to this comment [clipped]`). 고친 뒤 DejaVu·기본 이미지 모두 `p8-viewports` 26/26, macOS E2E 133, 웹 957. 점검 함수(`e2e/support/screens.ts`)는 그대로. 최종 확인 = 다음 원격 CI. 리뷰 APPROVE. 게이트 1회차 통과 (E2E 133).
- **실행 기록 (P8-FIX-B15, 21차, 2026-11-22, worktree `jf/T-20261122-091734-0512`, 커밋 4 — main 에서는 `2b8316d`·`1250a41`·`d34a64b`·`7eee90e`; Queen 이 적음)**: 가드 — G-A(게이트 예외에 지원 타입) `Phase8Stage2RequestBodyHttpSecurityTest` 의 Accept 표지 1 빨강 · G-B1(`pageCountSql` 을 `COUNT(t.id)`) 14 소프트 빨강(개수 문장 하나 7) · G-B2(Q12 고정 뺌) 조인 뒤 정확히 기본 정렬 표지 3 빨강 — 모두 바이트 복원 뒤 녹색. perfTest 클래스 13/13(측정 창 둘 — 측정값 아님). CI 정보 줄 7 은 `bash -eo pipefail` 에서 도구가 없거나 실패해도 exit 0(작업자·리뷰어 시험). actionlint 0 줄. clean build 2431. 리뷰 APPROVE. 게이트 1회차 통과 (E2E 133).
- **실행 기록 (P8-T27, 21차, 2026-11-22, worktree `jf/T-20261122-091734-07e8`, 커밋 4 — main 에서는 `6c1ea30`·`33cd57d`·`0e2f1f9`·`4548d5b`; Queen 이 적음)**: nginx 만 띄워 잼(임시 이미지 — 사용자 정의 네트워크, API 없음 → 502): 전 — 502·400(`%00`·`%ZZ`)·413 이 보안 헤더 없는 HTML, 인증 본문 상한 없음, 느린 머리·본문 60.1 s · 후 — 인증 64k(5,267 B·65,536 B → 502, 65,537 B → 413 problem), `/api/` 2m·업로드 21m 그대로, 느린 머리 10.0 s·본문 15.0 s 에 끊김, 256 + 1 → 429 problem(`Retry-After: 1`), 400·413·429·502·504 problem + 정적 헤더 3종·반사 없음, 본문 traceId = 접근 로그 줄 끝 값(502·400·413), 일반 경로 머리 그대로. 리뷰 c1(본문 null 필드)·c2(로그에 없는 추적 ID) 되돌림 → c3 APPROVE. Queen 풀스택 E2E(main 체크아웃) 133 — 429 줄 0 / 18,329. 게이트 cycle 3 통과 (E2E 133).
- **E2E-02 의 고부하 `toHaveURL` 시간 초과 (P8-T13 ②, 7차 리뷰 R6 — P8-T12 F6 f) — 경쟁이 아님, 고치지 않음**: 라우터가 `lazy` 라우트의 data router 라서 링크를 따라가면 **그 화면 모듈이 도착한 뒤에** 주소가 바뀐다 (`src/app/router/routes.tsx`). 임시 탐침 (커밋 안 함, `probe-e2e02` 로그): `ProjectListPage.tsx` 모듈을 6 s 잡으면 5 s 뒤에도 주소 `/`, 6,095 ms 에 바뀜 — 잡지 않으면 86 ms. 즉 E2E-02 의 `toHaveURL` (5 s) 에는 개발 서버 (Vite) 가 그 모듈을 처음 변환하는 시간이 들어가고, load 77 에서 그것이 5 s 를 넘었다. spec 의 대기 순서는 맞다 — 시간 제한을 늘리면 부하만 가린다. 제안: 게이트의 E2E 는 조용한 장비에서, 또는 빌드 산출물 (`npm run e2e:preview`) 로.
- **가드 기록 (P8-T12, §14.2 형식 — 작업 트리에서 커밋 없이 부수고 되돌림, 래퍼 로그 `guard-a`·`guard-b`)**:

| 일시 | 가드 (파일:줄 — 무엇을 막는가) | 부순 방법 | 실패한 테스트 (수·이름) | 실패 지점이 기대와 일치? | 원복 확인 |
|---|---|---|---|---|---|
| 2026-11-13 19:38 | `e2e/support/screens.ts:87` `checkState` — en 크롬의 한글 검사 (NFR-064, I-8) | 검사 언어를 바꿈 (`lang === 'en'` → `'ko'` — 한국어 화면에 영어 크롬 검사) | `p8-screens` [ko] `SCR-04~07` 1 실패 — soft 20건 `Hangul in the chrome of "SCR-04 dashboard empty (ko)"` … (받은 값 "현재 워크스페이스"·"대시보드"·"내 업무" …) | 예 — 그 단언에서만 (다른 오류 0) | sha1 `a6f64fc6590a611dcc0c9ad7c64231755c5e49b2` 전·후 같음, `git diff` 빔 |
| 2026-11-13 19:39 | `e2e/support/screens.ts:218` `expectNoPageScroll` — 페이지 가로 스크롤 없음 (NFR-103) | 한계 하나 줄임 (`≤ clientWidth` → `≤ clientWidth − 1`) | `p8-viewports` [en] `phone 360×740: every other screen` 1 실패 — soft 11건 `page width of "SCR-06 workspaces 360×740 (en)" (window 360 px)` · `Expected: <= 359 Received: 360` | 예 — 그 단언에서만 (다른 오류 0) | 같음 (같은 파일, 위 sha1) |
- **Firefox·WebKit (NFR-142) — FU-02 에서 한 번 실행, 통과 (2026-12-18 — D-139 결정 8)**: `firefox-smoke`·`webkit-smoke` (ko-KR·Asia/Seoul) 는 `E2E_CROSS_BROWSER=1` 일 때만 생긴다 — 기본 `npm run e2e`·게이트의 `CI=1 npm run e2e` 는 띄우지 않는다 (P8-T13 때 `--list`: 없음 → ko 23·en 24, opt-in → + 2·2). 고르는 것은 E2E-00 2 개와, FU-02 부터 태그 `@cross-browser-smoke` 가 달린 테스트 — 지금은 E2E-15 의 위키 건너뛰기 링크 테스트 하나 (패널을 `:has()` 로 올림 — NFR-141, F-UX01-4) — 라 엔진마다 3 개다 (`E2E_CROSS_BROWSER=1 npx playwright test --list --project=firefox-smoke` "3 tests in 2 files"). 실행하려면 먼저 `cd apps/web && npx playwright install firefox webkit` (내려받기 — 사용자 승인 필요; P8-T13 때는 승인이 없어 미검증이었다). **실행 기록 (FU-02 — 사용자가 내려받기를 승인, 2026-12-18, macOS 개발 기계 → 원격 샌드박스 DB)**: Firefox 157.0 (Playwright firefox v1555)·WebKit 27.2 (webkit v2370), Playwright 1.64.1. `E2E_CROSS_BROWSER=1 E2E_SERVICES=sandbox E2E_SANDBOX_HOST=<Docker 호스트> CI=1 npx playwright test --project=firefox-smoke --project=webkit-smoke` → **6 passed (42.7 s), exit 0** — 엔진마다 E2E-00 둘 (로그인 화면·언어 전환과 기억, API 의 CSRF 토큰을 같은 출처로) 과 위키 건너뛰기 링크 테스트 (펼침·접힘, 넓은·좁은 화면에서 포커스 받은 링크가 맨 위). 실패·재시도 0, 런처의 격리 확인 (D-058) 과 마감 알림 실행 0 (D-074) 그대로.
- TS-01 ~ TS-15 전부 (TS-15 완결), §6 매트릭스·§6.10 상한 전부. 남은 `❓Q-nn` (§16.1) 은 답이 나와 해당 행이 고정돼 있어야 한다.
- 오류 코드 커버리지 (P-21): 계약 `ErrorCode` 54종 중 관측되지 않은 코드 0 (부록 A 대조).
- E2E-13 신규 (D-047) + E2E-00 ~ E2E-12 를 ko·en 모두로 전체 재실행, Firefox·WebKit 스모크 (NFR-142), 키보드 흐름 K-1 ~ K-8, 접근성 자동 점검 전 화면 critical·serious 0 (D-045 P-11), 뷰포트 스모크 1024×768·360×740 + 가로 스크롤 없음 + 터치 대상 44px (NFR-102 ~ NFR-104), 17개 화면 ko/en 점검표 (NFR-064), 긴 영어 문구 360px (NFR-065).
- 신규 설치: E2E 전용 DB 를 새로 만든 뒤 앱 기동 → 전체 마이그레이션 → E2E 통과 (§8, NFR-184). 컨테이너 이미지로 기동해도 같은 결과.
- CI 워크플로의 명령을 같은 순서로 로컬 실행 (원격 실행은 push 가 필요 — "미실행" 으로 보고). 의존성 취약점 검사 결과 (NFR-018).
- security-reviewer 보고서에 미해결 치명·중요 0.
- 추적성 점검 (P-12): 모든 TS·E2E ID 와 그 AC (§5.1·§5.3) 에 태그된 테스트 1개 이상, 각 ID 의 최신 실행 결과 기록.
- 불안정 테스트 0 (격리 목록 비어 있음), 모든 보안 테스트에 가드 부수기 기록.

#### 13.9.1 판정 표 — 2026-11-08 · base `0d10b94` (P8-T23 — 게이트 판정이 아니라 판정 재료, 최종 대조는 P8-T24 직전 다시)

근거 실행: ① 백엔드 `cd apps/api && ./gradlew clean build` — worktree `jf/T-20261108-205807-de9c` (base `0d10b94`), 2026-11-08 21:00:35 ~ 21:03:29 KST, exit 0, `build/test-results/test/*.xml` **231 묶음 · 2,217 테스트 · 실패 0 · 오류 0 · 건너뜀 0** ② `cd apps/web && npx playwright test --list` — **30 tests in 15 files** (ko 23 + en 7) ③ 최신 E2E = Queen `CI=1 npm run e2e` main `1302297` (2026-11-08 20:20 KST) **30 passed (1.6m)** (기록 = decision-log D-099 "Queen 재검증" — 로그는 저장소 밖 팩토리 보고서 폴더) — `1302297` → `0d10b94` 는 문서 5개만 바뀌어 코드가 같다 ④ 테스트 소스·문서 읽기 대조. 이 카드는 E2E·perfTest·프런트 테스트를 실행하지 않았다. 상태 "충족" 은 위 실행 결과에서 본 것만 적는다. 전체 표는 §16.3 (P-12) 과 부록 A (P-21) 의 2026-11-08 기록.

| # | 기준 (§13.9) | 근거 (파일·테스트·명령 + 결과) | 상태 | 빈칸 → 담당 |
|---|---|---|---|---|
| 1 | 전체 빌드 성공 · 필수 테스트 성공 (원본) | 백엔드 ① 2,217 / 실패 0 / 건너뜀 0. 프런트 lint·typecheck·test 876·build 는 D-099 의 Queen 재검증 기록 (main `1302297`) — 이 카드는 다시 돌리지 않았다 | 백엔드 충족 · 프런트 기록만 | 게이트 재실행 P8-T24 |
| 2 | 중요 보안 결함 미해결 아님 · security-reviewer 보고서에 미해결 치명·중요 0 | `security-review.md` P8-2·P8-3: 1단계 HIGH 1건 (P8-S-01 JSON 본문 상한) → P8-FIX-B3 로 수정 (D-098), 나머지 LOW 5건 (P8-S-02 ~ 06) 은 담당 카드 지정. 2단계 (Phase 8 변경의 반증 검토) ✅ 17차 — `security-review.md` P8-10 ~ P8-21: CRITICAL·HIGH·MEDIUM 0, LOW P8-S-07 → P8-FIX-B12 (D-113) | 충족 (2026-11-20) | T23-G07 |
| 3 | 신규 DB 설치 및 마이그레이션 검증 · 신규 설치 → 전체 마이그레이션 → E2E 통과 (§8, NFR-184) · 컨테이너 이미지로도 같은 결과 | ③ 의 로그: `database taskflow_e2e recreated empty` → `9 Flyway migrations applied` → 30 passed (jar 기동 경로). 컨테이너 이미지·compose 풀스택 기동의 E2E 결과는 없다 | jar 경로 충족 · 이미지 미검증 → **2026-11-09 갱신: 충족** — P8-T15 compose 풀스택(이미지·빈 볼륨 신규 설치 V1~V9·풀스택 E2E 30/30, Queen main `832bd2a` 재실행 — §3.4.1·D-101) | T23-G05 해소 |
| 4 | 실제 실행 방법 문서화 · 미완성 기능과 운영상 한계 명시 (원본) | 이 카드 범위 밖 — 확인하지 않음 → **2026-11-10 갱신(D-102)**: 실행 방법 = `docs/operations/{installation,operations,backup-recovery}.md`(P8-T17 — 명령마다 실행 기록, 복구 리허설 2회) · 미완성 기능·운영 한계 목록은 P8-T18 | 실행 방법 충족 · 한계 목록 미완 | T23-G16 → P8-T18 |
| 5 | TS-01 ~ TS-15 전부 (TS-15 완결) | §16.3 P-12 기록: TS-01·04·05·07 ~ 14 = TS 태그 클래스의 케이스 전부 통과. TS-02·03·06 = TS 태그는 없고 그 AC 태그 메서드 8개 통과 (`TaskUpdateIntegrationTest#theAssigneeIsASingleValue`·`#assigneesMustBeExplicitManagersOrMembers`, `TaskCreateIntegrationTest#onlyExplicitManagersAndMembersCanBeAssignees`·`#participantsMustBeProjectMembersAndTheListIsBounded`, `TaskParticipantsIntegrationTest#duplicatesAreRejectedAndReplacingIsIdempotent`·`#participantsMustBeMembersAndAtMostFifty`, `CustomFieldValueIntegrationTest#creatingWithoutActiveRequiredFieldsIsRejected`·`#updatesAreCheckedForRequiredFieldsOnlyWhenTheySubmitValues`). TS-15 = E2E-13 spec 없음, `en` 프로젝트는 `@en` 7개만 | 14 구현 · TS-15 미완 → **2026-11-10 갱신 (D-103)**: TS-02·03·06 태그 (P8-FIX-B4), TS-15 의 AC-321·324·327·328 = E2E-13 (en 1 — Queen main `b87b1a2` 47/47 중), 남은 것은 E2E-13 spec 의 `@TS-15` 태그 하나 → P8-T12 | T23-G01 · T23-G10 |
| 6 | §6 매트릭스 전부 (§6.2 ~ §6.8 — 128행: M 40 · W 15 · N 5 · C 7 · S 10 · R 11 · U 19 · V 21) | 행 ID 를 적은 백엔드 테스트 소스가 있는 행 114, 프런트만 1 (V-15 — RTL + E2E-12). ID 언급이 없는 13행은 동작으로 대조 (모두 이번 실행에서 통과): N-02 `Phase6NotificationSecurityTest`·`NotificationApiIntegrationTest`, S-10 `RegistrationIntegrationTest#passwordPolicyBoundaries`, U-14 `AttachmentCommentApiIntegrationTest#deletedCommentArchivedTaskAndArchivedProjectAre409InThatOrderOfPrecedence`, V-04 `TaskCreateIntegrationTest#titleAndBodyValidationFollowTheContract`, V-05 `CommentThreadIntegrationTest` (10,001자), V-07 (부록 A 기록 — `MALFORMED_REQUEST`·`UNSUPPORTED_MEDIA_TYPE` 관측), V-10 `ProblemResponseTest#traceIdIsGeneratedPerRequestAndIncomingHeaderIsIgnored`, V-13 `ApplicationHealthTest#otherActuatorEndpointsAreDeniedEvenForAuthenticatedUsers`, V-16 `SecurityChainTest#corsIsDisabledSoCrossOriginPreflightIsNotApproved`, V-18 `TeamIntegrationTest#teamsCannotBeDeleted`, V-20·V-21 (행에 적힌 `MalformedQueryHttpSecurityTest`·`QueryScalarStrictnessSecurityTest`). U-11 = 서버 NOT-A-DEFECT (디코드하지 않음) / 브라우저 UNVERIFIED (`security-review.md` 3차 #5) | 충족 (행 ID 언급 + 전체 통과 기준 — 단언은 행별로 대조하지 않았다 · U-11 브라우저 쪽·V-10 `traceparent` 제외) | T23-G13 · T23-G14 |
| 7 | §6.10 상한 L-01 ~ L-14 전부 | 25 메서드 전부 이번 실행에서 통과: L-01 `WorkspaceIntegrationTest#aUserBelongsToAtMostOneHundredWorkspaces` · L-02 `WorkspaceMemberIntegrationTest#memberAndMembershipLimits` · L-03 `TeamIntegrationTest#theTwoHundredthTeamIsTheLast` · L-04 `ProjectMemberLimitIntegrationTest` (2 — 팀 일괄 추가는 한 명도 안 들어감 포함) · L-05 `TaskParticipantsIntegrationTest#participantsMustBeMembersAndAtMostFifty` (51명 400 `TOO_LONG`) · L-06 (2) · L-07 (2) · L-08 `CustomFieldDefinitionIntegrationTest#activeOptionsAreLimitedToOneHundred`·`#creationRejectsSchemaAndCombinationViolations` (생성 본문 `options` 101개 400 `TOO_LONG` — L-08 의 "확인하지 않음" 부분)·`CustomFieldLockIntegrationTest` (1) · L-09 `MilestoneLimitIntegrationTest` (3) · L-10 `AttachmentLimitIntegrationTest` (3) · L-11 `TaskViewLimitIntegrationTest` (2) · L-12 `TaskHierarchyIntegrationTest#aParentHoldsAtMostTwoHundredSubtasksCountingArchivedOnes` · L-13 `CommentReplyLimitIntegrationTest` (2) · L-14 `TaskDependencyIntegrationTest#aTaskHasAtMostOneHundredDependenciesCountingArchivedCounterparts`. 경계 값을 소스로 연 것은 L-05·L-08·L-12, 나머지는 메서드 이름과 이 절의 기존 기록 | 충족 | — |
| 8 | 남은 `❓Q-nn` (§16.1) 은 답이 나와 행이 고정 | Q-09: 답 있음 — D-050 (확장자 거부 목록에 `jar`·`apk`, ZIP 바이트는 `.zip` 만, 서버는 압축을 풀지 않음)·계약 `uploadTaskAttachment` ②③, `AttachmentUploadIntegrationTest#disguisedAndForbiddenFilesAre415FileTypeNotAllowed` (ZIP 바이트의 `tool.jar`·`app.apk` → 415) 통과. Q-10: E2E-02 가 `assigneeId = me.id` 를 단언 (③ 30 passed). Q-16: §12 가 NFR-121 ~ 124 를 따른다 — 재측정은 아래 #17 | Q-09 답 있음 (§16.1 기록) · Q-10·Q-16 가정 그대로 고정 | T23-G17 |
| 9 | 오류 코드 커버리지 (P-21) — 54종 중 미관측 0 | `apps/api/build/reports/contract/observed-error-codes.txt` (`support.contract.ObservedErrorCodes`): **54 중 53 관측, 미관측 `METHOD_NOT_ALLOWED`**. 이 코드는 실제 앱의 405 를 `WorkspaceIntegrationTest#deletingAWorkspaceIsNotAnOperation`·`TaskAccessIntegrationTest#tasksCannotBeDeleted` 가 상태·`Allow`·`code` 까지 단언하고 통과했다 — 두 테스트는 `Client.performOutsideContract` (계약에 그 메서드가 없음) 를 써서 `ContractValidator.assertConforms` → `ObservedErrorCodes.record` 를 거치지 않는다. 보고서 완결성: `test` 태스크는 JVM 1개 (`build.gradle` 에 `maxParallelForks`·`forkEvery` 없음 — Gradle 기본 1·0, `gradle.properties`·`junit-platform.properties` 없음) 라 종료 훅 보고서를 덮어쓰는 다른 테스트 JVM 이 없다 (부록 A 기록) | 보고서 기준 미충족 (1) · 테스트는 있음 | T23-G08 · T23-G09 |
| 10 | E2E-13 신규 + E2E-00 ~ E2E-12 ko·en 모두 전체 재실행 | ② — E2E-13 파일 없음, `en` 은 `grep: /@en\b/` 그대로 (7). ③ 30 passed | 미완 → **2026-11-10 갱신 (P8-T13)**: E2E-13 있음, `en` grep 해제 — 47/47 통과 (§13.9 실행 기록) | T23-G01 · T23-G02 |
| 11 | Firefox·WebKit 스모크 (NFR-142) | ② 의 프로젝트는 `ko`·`en` 둘 — `firefox-smoke`·`webkit-smoke` 없음 | 미완 → **2026-11-10 갱신 (P8-T13)**: 프로젝트 정의됨 (`E2E_CROSS_BROWSER=1` opt-in), 브라우저 내려받기 승인 없음 → 미검증 | T23-G03 |
| 12 | 키보드 K-1 ~ K-8 · 접근성 전 화면 critical·serious 0 · 뷰포트 1024×768·360×740 + 가로 스크롤 + 44px · 17개 화면 ko/en 점검표 · 긴 영어 문구 360px | 이 카드 범위 밖. axe 기록은 Phase 별 새 화면 (§11) 뿐 — 전 화면 기록 없음 | 미완 → **2026-11-13 갱신 (P8-T12)**: 테스트·기록 있음 (§11 "Phase 8 점검 결과" 점검표, §13.9 실행 109 기대대로) — 결함 6건 열림 (DEF-20261110-01, DEF-20261113-01 ~ 05: 터치 대상·태블릿 내비·좁은 폭 담당자별 표·간트 탭·라우트 h1 포커스), 미검증 = 200% 의 일부 화면·VoiceOver·영어 → 한국어 키보드 전환 | T23-G04 → FIX 카드 (Queen) |
| 13 | CI 워크플로 명령 로컬 실행 · 의존성 취약점 검사 (NFR-018) | 이 카드는 실행하지 않음. `ci.yml` 에 Java 의존성 점검 없음 (P8-T16 목표) | 미완 → **2026-11-13 갱신 (P8-T16 1단계 — D-104)**: `ci.yml` api 잡에 OSV-Scanner v2.7.1 Java 의존성 점검 (런타임 CRITICAL·HIGH·UNKNOWN·판정 불가 → 실패) — 로컬 실행 (Queen main `63c776b`: 런타임 0·전체 MODERATE 1 = 빌드 스크립트 commons-lang3 3.16.0)·actionlint 0, **GitHub 원격 실행 미실행** | T23-G06 |
| 14 | 추적성 (P-12) — 모든 TS·E2E ID 와 그 AC 에 태그된 테스트 ≥ 1, 최신 결과 | §16.3 기록: TS 15 중 TS 태그 있음 11 (없음 TS-02·03·06·15), E2E 14 (00 ~ 13) 중 13 (없음 E2E-13), §5.1·§5.3 의 AC 중 태그 없음 12 (TS-15 의 4 포함), 정의되지 않은 ID 를 가리키는 태그 0. 최신 결과: JUnit = ① (태그된 케이스 전부 통과), E2E = ③ | 미완 → **2026-11-10 갱신 (D-103 — Queen 재집계, main `b87b1a2`)**: TS 태그 있음 14/15 (없음 TS-15), E2E 14/14 spec 있음, §5.1·§5.3 의 AC 중 태그 없음 0, 정의되지 않은 ID 태그 0, 태그된 케이스 전부 통과 — 남은 것 `@TS-15` → P8-T12 (§16.3 2026-11-10 기록) | T23-G01 · T23-G10 · T23-G11 |
| 15 | 불안정 테스트 0 (격리 목록 비어 있음) | 테스트 소스에 `@Disabled`·`@RepeatedTest`·재실행 확장 0, `test.skip`·`test.fixme`·`.only` 0, `playwright.config.ts` `retries: 0`·`failOnFlakyTests: isCI` (렌더 설정도 `retries: 0`), ① 건너뜀 0 (가정 4곳 — posix 2·계약 파일 존재 2 — 모두 건너뛰지 않음), `current-status.md` "실패한 테스트" = 현재 없음 | 충족 (이 기준선에서) · **2026-11-09 갱신: 불안정 1건 관찰** — P8-T15 풀스택 E2E 1회차에서 E2E-04 `checkScreen` 의 axe `color-contrast` 가 페이드 인 중인 대화상자 색을 잼(2회차·Queen main 실행 통과, D-101) → **2026-11-10 갱신 (P8-T13)**: `checkScreen` 대기 수정 (불투명 + 연속 3 프레임), E2E-04 ko·en 3 연속 통과, 전체 실행 flaky 0 (고부하 load 77 실행의 E2E-02 ko 시간 초과 1건은 §13.9 기록) | P8-T12/T13 (`WEB/e2e/support` 의 `checkScreen` 대기) — 수정됨 |
| 16 | 모든 보안 테스트에 가드 부수기 기록 | 보안 테스트 클래스 63 (`com.taskflow.security` 41 + §6.9 와 §6 의 S·C·R·V 묶음을 구현한 모듈 패키지 클래스 22) 중 클래스 이름이 가드 기록 (`security-review.md` "가드 깨뜨려 보기" 절 8개·decision-log·current-status·이 문서) 에 나오는 것 42. 이름으로 찾지 못한 21 = `security` 7 (`AcceptLanguageRemovalValveTest`·`ContainerPathRejectionHttpSecurityTest`·`FormContentHttpSecurityTest`·`JsonBodyReadLimitsHttpSecurityTest`·`MalformedQueryHttpSecurityTest`·`QueryScalarStrictnessSecurityTest`·`RejectedPathErrorPageValveTest`) + 모듈 14 (`AttachmentAccessIntegrationTest`·`AttachmentPathlessIdorIntegrationTest`·`CommentAttachmentIntegrationTest`·`NotificationApiIntegrationTest`·`AttachmentAtomicityIntegrationTest`·`ContractSecurityCrossCheckTest`·`LoginLogoutIntegrationTest`·`PasswordResetIntegrationTest`·`PasswordChangeIntegrationTest`·`RegistrationIntegrationTest`·`CsrfTokenIntegrationTest`·`SensitiveDataIntegrationTest`·`SecureCookieIntegrationTest`·`RequestValidationTest`). 기록이 클래스 대신 가드 위치 (필터·밸브 이름) 로 적힌 경우가 있어 "기록 없음" 이 아니라 "클래스 ↔ 기록 대응 없음" 이다 | 충족 (2026-11-20 — 21 클래스 모두 가드 기록: 기존 3 인용 + 새 가드 18 (G5 ~ G18·G21·G22), `security-review.md` P8-17 · D-113) | T23-G12 |
| 17 | (명령) `./gradlew perfTest` NFR-122·123 재측정 | P8-T09 2단계 (17차 — §12 "Phase 8 실행 결과 — 2단계"): 작업자 25/25 ×2, Queen 재측정 24/25 — NFR-122 ≤ 24.5 ms·NFR-123 ≤ 40.1 ms 통과, 실패 1 = 계획 가드 (DEF-20261120-01 → P8-FIX-B13) (D-113) | 충족 (NFR) · 계획 결함 해소 (P8-FIX-B13 — 18차 Queen 재측정 25/25, 전체 훑기 0, D-114) | T23-G15 |

**빈칸 갱신 (2026-11-10 — D-101 ~ D-103, Queen)**: 해소 — G01·G02 (P8-T13 1단계: E2E-13 · `en` 전체 47/47), G05 (P8-T15 — D-101), G08·G10·G11·G14 (P8-FIX-B4 — P-21 54/54, TS-02·03·06·AC 태그, V-10), G09 (§7 이름 — D-101 Queen 정정), G17 (§16.1 Q-09 해소 — D-101). 부분 — G03 (스모크 프로젝트 `firefox-smoke`·`webkit-smoke` 정의만, `E2E_CROSS_BROWSER=1` 일 때만 — **브라우저 내려받기 승인이 없어 실행 미검증**), G16 (실행 방법 = `docs/operations/` P8-T17 — D-102, 미완성 기능·운영 한계 = P8-T18). 남음 — G04 (P8-T12 — 7차 리뷰 입력과 `@TS-15` 태그 포함), G06 (P8-T16), G07·G12·G13 (P8-T20 2단계), G15 (P8-T09 2단계).

**빈칸 갱신 (2026-11-13 — D-104, Queen)**: 부분 — G04 (P8-T12: 테스트·점검표 있음 — §11 "Phase 8 점검 결과", 결함 6건 열림 → P8-FIX-F1·F2), G06 (P8-T16 1단계: `ci.yml` 에 Java 의존성 점검 — 로컬 실행·actionlint 0, **GitHub 원격 실행 미실행**, 2단계 남음). 남음 — G03 (Firefox·WebKit 내려받기 승인 없음), G07·G12·G13 (P8-T20 2단계), G15 (P8-T09 2단계), G16 (미완성 기능·운영 한계 — P8-T18). (표 정정: 위 2026-11-10 문단은 처음에 이 표의 8행과 9행 사이에 들어가 9 ~ 17행이 표로 보이지 않았다 — D-104 에서 표 아래로 옮김.)

**빈칸 갱신 (2026-11-20 — D-113, Queen)**: 해소 — G07 (P8-T20 2단계 — 반증 검토, CRITICAL·HIGH 0), G12 (21 클래스 가드 기록), G15 (P8-T09 2단계 — NFR 재측정). 부분 — G13 (U-11 서버 쪽 NOT-A-DEFECT, 브라우저 쪽 **UNVERIFIED 로 받아들임** — 시험 입력 생성이 세션의 안전 장치에 막혔고 다른 길로 만들지 않았다, 코드 읽기 판단 LOW; 사람이 시험 파일을 주면 측정 카드). 새로 열림 — P8-S-07 (→ P8-FIX-B12), DEF-20261120-01 (→ P8-FIX-B13). 남음 — G03 (Firefox·WebKit 내려받기 승인 없음), G04·G06 (P8-T12·P8-T16 2단계), G16 (P8-T18 최종본).

**2026-11-14 (D-105, Queen — 9차)**: G04 — 결함 6건 중 3건 해결(DEF-20261110-01·DEF-20261113-03·05 — P8-FIX-F1, 위 DEF 표), 남은 3건 + 새 DEF-20261114-01 → P8-FIX-F2. **긴 E2E 테스트 규칙**: 보통 부하에서 60 s 예산의 절반(30 s) 이상 걸리는 테스트는 그 테스트 안에서 `test.slow()` + 이유·측정값 주석(P8-FIX-F1 덩어리 D — SCR-04~07·SCR-14~17·E2E-05·phone 360×740 핵심 기능; 전역 시간 제한·재시도는 바꾸지 않는다) — 계기: 게이트 부하에서 SCR-04~07 en 이 60 s 를 넘었다(평소 42 s). Queen main `535a814` 재실행: 109 기대대로(통과 103 + 기대 실패 6), `test.slow()` 8건 33~49 s, 게이트는 다른 suite 가 없을 때 하나씩.

**2026-11-16 (P8-FIX-F3 — 긴 E2E 테스트 규칙의 적용 갱신, 리뷰 c2-R1·R2)**: 세 배 예산이 2~3배 느려짐을 가리지 않도록 묶음 두 개를 화면마다 나눴다 — `SCR-04~07` → `SCR-04`·`SCR-05`·`SCR-06`·`SCR-07`, `SCR-14~17` → `SCR-14`·`SCR-15`·`SCR-16`·`SCR-17` (`p8-screens.spec.ts`, 단언·상태 이름·허용 목록은 묶음 그대로, 화면마다 자기 계정 — 대응표는 카드 보고 폴더 `progress.md`). 나눈 8 테스트는 8.7 ~ 16.4 s (표적 실행 after-1, ko·en) — 표시 없음. 핵심 기능 (`p8-viewports`) 은 phone·tablet 같은 본문이라 크기 조건을 지우고 둘 다 `test.slow()` — tablet 1024×768 측정 ko 34.3·33.1·29.0 s / en 30.2·29.6·28.0 s (평균 32.1 / 29.3), phone 37.8·37.9·34.5 / 34.7·35.6·33.2 s. 다시 잰 표시 없는 테스트: tablet "every other screen" 16.3 ~ 20.7 s · `SCR-08~15` 보기·구성원 13.9 ~ 19.1 s — 30 s 아래, 표시 없음. 남은 `test.slow()`: 핵심 기능 phone·tablet × ko·en, E2E-05 (이 카드 밖). 측정은 공유 기계에서 (load 4 ~ 37 — 다른 세션의 빌드·게이트), 실행마다 uptime 을 기록했다.

**빈칸 목록 (P8-T23, 2026-11-08 · `0d10b94`)** — 이 카드는 테스트·main 코드를 고치지 않는다 (카드 금지). 담당은 제안이고 Queen 이 정한다.

| ID | 빠진 것 | Phase 8 게이트에 왜 중요한가 | 제안 담당 |
|---|---|---|---|
| T23-G01 | TS-15 / E2E-13: `e2e-13-english-main-flow.spec.ts` 없음, AC-321·324·327·328 태그 0 (AC-327 은 `TaskDetailPage.test.tsx`, AC-328 은 `error-messages.test.tsx` 에 이름만 나온다) | #5·#10·#14 — "TS-15 완결"·"E2E-13 신규"·P-12 가 모두 이것에 걸린다 | P8-T13 1단계 |
| T23-G02 | E2E-00 ~ 12 의 en 전체 실행 — `en` 은 `@en` 7개만 | #10 — ko·en 모두 전체 재실행 | P8-T13 1단계 |
| T23-G03 | Firefox·WebKit 스모크 프로젝트 없음 | #11 — NFR-142 | P8-T13 (브라우저 내려받기는 사용자 승인 뒤) |
| T23-G04 | 17개 화면 ko/en 점검표 · 긴 영어 360px · 뷰포트 스모크 · K-1 ~ K-8 · axe 전 화면 | #12 — NFR-064·065·102 ~ 104, D-045 P-11 | P8-T12 |
| T23-G05 | 컨테이너 이미지·compose 풀스택으로 신규 설치 → 마이그레이션 → E2E (`E2E_BASE_URL=http://localhost:8088`) | #3 — 원본 "신규 DB 설치", NFR-184 (지금은 jar 경로만) | P8-T15 (진행 중) |
| T23-G06 | CI 명령 로컬 실행 · Java 의존성 취약점 검사 | #13 — NFR-018 | P8-T16 (+ P8-T20 의 OSV·`npm audit` 재조회) |
| T23-G07 | 보안 검토 2단계 (Phase 8 변경의 반증) | #2 — "미해결 치명·중요 0" 을 아직 판정할 수 없다 | P8-T20 2단계 |
| T23-G08 | P-21 보고서의 미관측 `METHOD_NOT_ALLOWED` — 테스트는 있으나 `Client.performOutsideContract` 경로가 `ObservedErrorCodes.record` 를 거치지 않는다 | #9 — 게이트는 보고서의 "빈 목록" 으로 판정한다. 고칠 곳은 테스트 지원 (`performOutsideContract` 가 problem `code` 를 기록하거나, 405 를 계약의 `default` 응답으로 검증) | 테스트 위생 후속 카드 (P8-FIX-B2 같은 묶음 — 새 카드, Queen 결정) |
| T23-G09 | §7 P-21 행의 위치 `contract.ErrorCodeCoverageReport` 는 없는 클래스 — 실제는 `support.contract.ObservedErrorCodes` (수집 `support.contract.ContractValidator#assertConforms`, 보고 `apps/api/build/reports/contract/observed-error-codes.txt`) | #9 — 게이트 판정자가 문서의 이름으로 보고서를 찾지 못한다 (§4.1 "이름은 실제 코드가 정본") | §7 은 이 카드 수정 범위 밖 → T23-G08 카드 또는 P8-T24 (Queen) |
| T23-G10 | TS 태그 없음 TS-02·03·06 — 테스트는 있다 (#5 의 AC 태그 메서드 8개) → `@Tag("TS-0n")` 만 더하면 된다 | #14 — P-12 "모든 TS ID 에 태그된 테스트" | 테스트 위생 후속 카드 (T23-G08 과 묶음 제안) |
| T23-G11 | §5.1 의 AC 태그 없음 8 (TS-15 의 4 는 T23-G01): 이름은 나오고 태그만 없음 — AC-144 (FE `ProjectDashboard.test.tsx`·`ProjectDetailPage.test.tsx`, E2E-11 주석), AC-232 (`Phase6AttachmentAccessSecurityTest`·`AttachmentAccessIntegrationTest`), AC-049·051 (`TaskHierarchyIntegrationTest`), AC-244 (E2E-11 주석) / 이름도 없음 — AC-243 (TS-07), AC-346 (TS-09), AC-245 (TS-14): 그 TS 의 태그 클래스가 덮는 것으로 보이나 단언을 열어 확인하지 않았다 | #14 — P-12 "그 AC 에 태그된 테스트" | 테스트 위생 후속 카드 — 태그를 달 때 단언을 확인하고, 없으면 테스트 추가 |
| T23-G12 | 보안 테스트 21 클래스의 가드 기록 대응 (#16 목록) | #16 — "모든 보안 테스트에 가드 부수기 기록" | P8-T20 2단계 (1단계 목표 "가드 기록 확인" 의 남은 것) |
| T23-G13 | U-11 브라우저 쪽 디코드 폭탄 UNVERIFIED | #6 — §6 매트릭스 전부 | P8-T20 2단계 (E2E 슬롯 — `security-review.md` 는 P8-T15 뒤로 둠) |
| T23-G14 | V-10 의 수신 `traceparent` 사례 테스트 없음 (`X-Trace-Id` 수신은 있음, `TraceIdFilter` 는 수신 헤더를 전부 무시 — 위험 낮음) | #6 | 테스트 위생 후속 카드 |
| T23-G15 | `./gradlew perfTest` NFR-122·123 재측정 | #17 — §13.9 명령 블록 | P8-T09 2단계 |
| T23-G16 | 실행 방법 문서 · 미완성 기능·운영상 한계 | #4 — 원본 통과 기준 | P8-T17 · P8-T18 |
| T23-G17 | §16.1 Q-09 표의 "열림" — 답 (D-050) 은 있고 테스트도 통과. 남은 것은 `.zip` 안 내용을 검사하지 않는다는 설계 (ADR-008 운영 과제) | #8 — 열린 질문 0 | Queen 확인 (§16.1 2026-11-08 기록) |

### 13.10 CI 에서 돌릴 묶음 (devops 참고 — 원본 §13)

| 단계 | 명령 | 비고 |
|---|---|---|
| web | `npm ci` → `npm run lint` → `npm run typecheck` → `npm run test` → `npm run build` | `pre` 스크립트가 `gen:api` 를 돌리므로 계약 파일이 체크아웃돼 있어야 한다 [미검증·P1] |
| api | `./gradlew build` | 러너에 Docker 필요 (Testcontainers) [미검증·P1] |
| 계약 | 계약 문서 유효성 검사 (Redocly — README §13) + 게이트 ①②④ (api 빌드에 포함, ③·P-20 은 Phase 2 부터 같은 빌드에 포함) | |
| e2e | Phase 1: Web 기동 → `npm run e2e` (E2E-00 스모크, 백엔드 불필요). Phase 2 부터: compose DB → API·Web 기동 → `npm run e2e` (`retries` 0, `failOnFlakyTests`) | **현재 `ci.yml` 에 e2e 잡이 없다** (web·api·contract 3잡 — P0-T08 시점 확인함). Phase 1 게이트 4 의 스모크는 로컬 실행으로 판정하고, 잡 추가 (§5.3 배치표 — D-047) 는 devops 에 넘긴다 |
| 의존성·보안 | 의존성 취약점 검사 (도구는 security-reviewer·devops 선정, NFR-018) | 실행하지 못하면 "미검증" |
| 성능 | 수동 `perfTest` | CI 게이트 아님 |

## 14. 결함·검증 운영

### 14.1 결함 기록 형식과 위치

- **위치**: `docs/development/current-status.md` 의 "실패한 테스트" 절 — **Queen 이 갱신한다.** 작업자는 아래 형식을 보고에 넣는다.
- **ID**: `DEF-YYYYMMDD-NN`.
- **원인 분류** (원본 §16 실패 처리 — 코드 문제와 환경 문제를 구분): `코드` / `환경` / `테스트 자체` / `계약·문서`.
- **심각도**: `치명` (데이터 손상·권한 우회·보안 취약) · `중요` (핵심 흐름 불가) · `보통` (우회 가능) · `경미` (표시 문제).

```markdown
### DEF-20261025-01 <한 줄 요약>
| 항목 | 내용 |
|---|---|
| 발견 | 2026-10-25 · Phase N · <TS/E2E/AC ID> · <클래스#메서드 또는 spec 파일> · <발견 작업자> |
| 원인 분류 | 코드 / 환경 / 테스트 자체 / 계약·문서 |
| 심각도 | 치명 / 중요 / 보통 / 경미 |
| 재현 절차 | 1) 전제 (커밋 또는 "미커밋 작업 트리", 환경) 2) 명령 3) 기대 vs 실제 (계약 operationId·오류 code 포함) |
| 실패 출력 요약 | 핵심 3~10줄 (비밀번호·토큰·쿠키·세션 ID 제거) |
| 원인 | |
| 조치 | 수정 파일 · 담당 작업자 (프로덕션 결함은 재현 테스트와 함께 소유 작업자에게 되돌린다) |
| 재실행 결과 | 명령 + 실행·통과·실패·건너뜀 수 |
| 상태 | 열림 / 수정됨 (검증 대기) / 닫힘 / 보류 (사유) |
```

### 14.2 가드를 일부러 부숴 실패를 확인하는 절차

대상: 새로 쓴 보안·무결성 테스트 — 권한, CSRF, 세션, 레이트 리밋, 업로드 검증, 복합 FK, 낙관적 잠금, 순환 차단, 보관 정책, 트랜잭션 원자성, 계약 게이트, ArchUnit.

1. **가드 식별**: 테스트가 지키는 코드 지점 (파일:줄) 과 "무엇을 막는가" 한 줄.
2. **격리된 곳에서 부순다**: 기본은 작업 트리 **사본** (스크래치 디렉터리로 복사, `build/`·`node_modules/` 제외) 에서 한다 — 병렬 작업자의 작업 트리를 건드리지 않는다. 원본에서 해야 하면 Queen 이 그 파일 소유자의 작업과 겹치지 않는 시간을 정한다. 커밋하지 않는다.
3. **최소 변경**: 조건 반전, 검사 호출 한 줄 제거, `FOR UPDATE` 제거, 제약 한 줄 주석 처리. 컴파일 오류로 실패시키는 것은 무효다.
4. **해당 테스트만 실행**: `./gradlew test --tests '<클래스>'` · `npx vitest run <파일>` · `npx playwright test <파일>`.
5. **판정**: 기대한 테스트가 **기대한 단언에서** 실패해야 한다. 다른 이유의 실패는 무효 — 테스트를 다시 설계한다.
6. **원복 후 재실행**해 통과를 확인한다. 원본에서 했다면 `git diff -- <파일>` (읽기 전용) 이 비어 있는지 확인한다.
7. **기록**:

| 일시 | 가드 (파일:줄 — 무엇을 막는가) | 부순 방법 | 실패한 테스트 (수·이름) | 실패 지점이 기대와 일치? | 원복 확인 |
|---|---|---|---|---|---|

- 상시 장치: ArchUnit 자기 검증 (§9), 응답 스키마 검증기 자기 검증 (§7) 은 "부순 상태" 를 테스트로 고정해 둔 것이다.
- 선택 (Phase 8): 핵심 모듈 (권한·보관·필드 검증) 에 변이 테스트 (Java PIT, JS Stryker) — 도입하려면 버전·라이선스를 실측하고 D-002 에 추가한다.

### 14.3 불안정 (간헐 실패) 테스트 정책

- **재시도로 덮지 않는다**: JUnit 재실행 플러그인 금지, Playwright `retries: 0`, CI `failOnFlakyTests: true`.
- 간헐 실패를 한 번이라도 보면 결함으로 기록한다 (원인에 따라 분류, 제목에 "간헐").
- **결정적 재현 먼저**: 반복 실행으로 실패율 측정 (`npx playwright test <파일> --repeat-each=20`, JUnit 은 로컬에서 임시 `@RepeatedTest`), Playwright 트레이스로 타임라인 확인, 실패 당시 시드·시각·시간대·실행 순서를 기록.
- 흔한 원인 점검표: 고정 대기·빠진 `await`, 공유 데이터, 실행 순서 의존, 정렬 동률, 시간 (자정·시간대·`Clock` 미주입), 비동기 갱신 대기 누락 (TanStack Query 재조회), 개발 서버 재사용 (`reuseExistingServer`) 오염, 레이트 리밋 누적, 컨테이너 자원 부족.
- 원인을 고친 뒤 같은 반복 실행 (예: 20회) 을 연속 통과해야 닫는다.
- **격리 (quarantine)** 는 Queen 승인으로만: `@Disabled("DEF-…")`·`test.fixme` + 결함 ID, 게이트에서 "건너뜀" 으로 센다. **필수 TS·E2E 를 덮는 유일한 테스트는 격리할 수 없다** — 고칠 때까지 해당 게이트는 실패다.
- 선택 (P-19): JUnit 메서드 순서 무작위화 (`MethodOrderer.Random`, 시드를 로그에 남김) 로 순서 의존을 드러낸다.

### 14.4 테스트 이름과 픽스처 일치 점검

- **전제 단언**: 이름이 말하는 전제를 행동 전에 단언한다. 예: `rejectsAssigneeWhoIsViewer` 는 행동 전에 대상 사용자의 역할이 VIEWER 임을 단언한다 — "REACT 가 아닌 모듈" 테스트가 실제로는 REACT 픽스처를 쓰는 식의 어긋남이 즉시 실패로 드러난다.
- **픽스처 빌더는 핵심 속성을 명시 인자로** 받는다 (예: `Fixtures.projectMember(project, ProjectRole.VIEWER)`) — 기본값 안에 이름과 다른 상태가 숨지 않게.
- 부정 테스트는 **대조군**을 같은 테스트 안에 둔다 (§6.1 규칙 2).
- 리뷰 점검표 (작업자 자체 점검 + Queen 검토): ① 이름의 조건 = 픽스처의 실제 상태 ② 이름의 기대 = 단언 ③ 상태 코드만이 아니라 계약 오류 `code` 까지 단언 ④ 태그 (`TS-nn`·`AC-nnn`) 가 실제로 그 시나리오를 검증 ⑤ 거부 뒤 부작용 없음을 확인 ⑥ 결정·계약 규칙에 기댄 단언에는 그 ID (`D-nnn`, `D-048 A-nn`, README §n) 주석이 있다 ⑦ 기대 코드 문자열은 생성된 `ErrorCode` 상수 (백엔드 enum·프런트 생성 타입) 로 쓴다 — 오타가 컴파일 오류가 되게.

### 14.5 테스트 실행 기록 형식

| 일시 | Phase · 작업 | 명령 | 결과 (실행·통과·실패·건너뜀) | 소요 | 환경 | 미검증 범위 |
|---|---|---|---|---|---|---|

환경: OS, Docker 버전·자원, JDK (toolchain), Node, Playwright 브라우저 버전, 계약 버전 (`info.version`), 커밋 해시 또는 "미커밋 작업 트리".

## 15. 결정 로그와 다르거나 새로 제안하는 것

### 15.1 제안과 결정 — P-01 ~ P-21 모두 수락 (D-045, D-047)

| ID | 제안 | 결정 | 반영 위치 · 소유자 |
|---|---|---|---|
| P-01 | **E2E 조기 도입** — 화면이 생긴 Phase 에 작성하고 그 Phase 게이트에 포함 | 수락 (D-045) → 배치표 확정 (D-047, `implementation-plan.md` §4 "E2E 도입 단계") | §5.3 · Queen (계획), frontend (설정), qa |
| P-02 | 시간·ID 직접 호출 금지 (`now()`·`randomUUID()` 등) | 수락 (D-045) → ADR-002 **AR-14** — 구현됨 (P1-T06) | §9 · backend |
| P-03 | 계약 게이트 ② 양방향: 매핑돼 있는데 `planned` 면 실패 | 수락 (D-045) | §7 · backend, solution-architect |
| P-04 | 통합 테스트에 `@Transactional` 롤백 격리를 쓰지 않음 (커밋 + 고유 데이터) | 수락 (D-045) | §3.3 DI-5 · backend, security-reviewer, database |
| P-05 | 테스트 JVM 기본 시간대 `Asia/Seoul` 고정 (Gradle `Test` 태스크) | 수락 (D-045) — 적용됨 (`build.gradle`, `TestJvmDefaultTimeZoneTest` — P1-T06) | §3.2 · backend |
| P-06 | 통합 컨텍스트 `Clock` = 기준 시각 `2026-10-25T03:00:00Z` 에서 흐르는 offset 시계 | 수락 (D-045) | §3.2 · backend |
| P-07 | BCrypt 강도를 설정값으로 (운영 기본 12, 테스트 프로필 낮게) + "설정이 없으면 12" 설정 테스트 | 수락 (D-045) | §3.1 E-12, §6.10 · backend |
| P-08 | 시간 컬럼 값은 앱이 `Clock` 으로 채운다 | 수락 (D-045) | §3.1 E-15 · database, backend |
| P-09 | 모든 목록 정렬의 마지막 키 `id` | 수락 (D-045) → 계약 일반 규칙 (D-048 A-22) | §3.2 · solution-architect, backend |
| P-10 | E2E 전용 DB `taskflow_e2e` + E2E 서버는 레이트 리밋 한도를 높인 설정으로 기동 | 수락 (D-045) | §3.4 · devops, backend |
| P-11 | `@axe-core/playwright` 4.14.0 (MPL-2.0) 테스트 전용 도입 | 수락 (D-045), D-002 표 추가 (D-047) | §2.1, §11 (Phase 5 연결) · frontend |
| P-12 | 추적성 태그 (`@Tag("TS-nn")`·`@Tag("AC-nnn")`, Playwright `@E2E-nn`) + Phase 8 추적성 점검 | 수락 (D-045) | §4.1, §13.9 · 전 작업자 |
| P-13 | CI 에서 기존 마이그레이션 파일 변경 감지 | 수락 (D-045) | §8 · devops |
| P-14 | 성능 테스트 태그 `performance` + 별도 태스크 `./gradlew perfTest` | 수락 (D-045) — **적용됨** (P5-T07, `build.gradle` — G-04 나머지) | §12 · backend (build), qa |
| P-15 | D-002 표에 `@testing-library/dom` 10.4.2 추가 | 반영됨 (D-002 프런트 버전 보정) | §2.1 · Queen |
| P-16 | 응답 스키마 검증 도구 networknt `json-schema-validator` 3.0.8 | 수락 (D-045), D-002 추가·**Phase 2** 도입 (D-047) | §7 · backend |
| P-17 | `archunit-junit5` 1.5.1 ↔ JUnit 6 호환 실측 | **해소** (D-045 — P1-T01 빌드에서 실제 실행) | §9 · backend |
| P-18 | 계약 기반 보안 교차 검증 | 수락 (D-045) — **구현됨** (P1-T06, `contract.ContractSecurityCrossCheckTest`) | §7 · backend, security-reviewer |
| P-19 | (선택) JUnit 메서드 순서 무작위화 (시드 기록) | 수락 (D-045, 선택) | §14.3 · backend |
| P-20 | **오퍼레이션별 허용 오류 코드 검사** — 응답 `code` 가 그 오퍼레이션·상태의 계약 설명에 나열된 코드인지 | 수락 (D-045) — **Phase 2** (D-047). 계약 설명의 백틱 코드 나열 형식을 유지해야 한다 | §7 · backend, solution-architect |
| P-21 | **오류 코드 커버리지 보고** — Phase 8 게이트는 관측되지 않은 코드 0 | 수락 (D-045) — Phase 2 부터 수집 | §7, 부록 A · backend, qa |

### 15.2 실제 설정과 이 전략의 차이 (P0-T08 시점 확인 — 소유 작업자에게 전달)

| ID | 파일 (소유) | 상태 | 남은 것 |
|---|---|---|---|
| G-01 | `apps/web/playwright.config.ts` (frontend) | **적용됨** (Queen, 2026-10-25 — 가드 깨뜨려 보기 확인): `retries: 0`, `trace: 'retain-on-failure'`, `baseURL = E2E_BASE_URL ?? 'http://localhost:5173'`, 프로젝트 `ko`·`en` (en 은 `grep: /@en\b/`) | CI `failOnFlakyTests`, `screenshot`·`video`, `timezoneId: 'Asia/Seoul'` (Phase 3 전), API `webServer` (Phase 2 첫 E2E 전), Phase 8 `firefox-smoke`·`webkit-smoke` (§3.4) |
| G-02 | `apps/web/vite.config.ts`·`tests/app/test-location.test.ts` (frontend) | **적용됨**: Vitest 는 `tests/**` 만 수집하고, `src/` 안의 테스트 파일은 가드 테스트가 실패시킨다 | — |
| G-03 | `apps/web/tests/i18n/keys.test.ts` (frontend) | **적용됨**: 복수형 접미사를 기본 키로 정규화해 비교 + 언어별 복수 범주 검사 (§10 I-1) | — |
| G-04 | `apps/api/build.gradle` (backend) | 시간대 **적용됨** (P1-T06): test 태스크의 `user.timezone=Asia/Seoul` (P-05) + `support.TestJvmDefaultTimeZoneTest` | `performance` 태그 분리·`perfTest` (P-14) — **적용됨** (P5-T07). 필요 시 `DOCKER_API_VERSION` (E-11) — 지금까지 Docker 29 연결 문제 없음 |

## 16. 미해결 질문과 매핑 상태

### 16.1 질문 목록 — 답과 남은 것

처음 열려 있던 질문 17개는 계약 (`contracts/openapi.yaml`)·요구사항과 결정 D-039·D-043·D-044·D-045·D-047·D-048 로 대부분 정해졌다. 남은 것은 **Q-09 (열림)** 과 요구사항 가정에 기대는 Q-10·Q-16 이다 (P0-T08 갱신 중 새로 생긴 Q-19 ~ Q-22 는 계약·D-049·AC 정정으로 같은 날 해소, Q-18 은 D-050 으로 답이 정해졌고 2026-10-31 D-060 으로 이 문서를 맞춰 해소). 열린 질문의 기대값은 테스트에 추측으로 고정하지 않는다.

| ID | 질문 | 영향 | 답 (근거) | 상태 |
|---|---|---|---|---|
| Q-01 | MEMBER 가 Task 를 보관·복원할 수 있는가 | M-12, TS-12 | **가능** — MEMBER 이상, VIEWER 403 (D-039 D-013a, 계약 `archiveTask`·`restoreTask`) | 해소 |
| Q-02 | 마일스톤 생성·수정 권한 | M-35, E2E-09 | **MANAGER** (완료 처리 포함), 보관·복원도 MANAGER, Task 연결·해제는 MEMBER 이상 (D-047 — D-045 의 해당 항목을 대체) | 해소 |
| Q-03 | 댓글 첨부 업로드·첨부 삭제 주체 | M-30 ~ M-33 | 댓글 첨부 = 그 댓글 작성자 (VIEWER 작성자 포함), 삭제 = 업로더 또는 MANAGER (D-044) | 해소 |
| Q-04 | 진행률 분모가 0 일 때 | TS-07 | `TaskCounts.progress = null`, 화면 "—" (계약 `TaskCounts.progress`, A-08) | 해소 |
| Q-05 | `size > 100` | V-01 | 400 `VALIDATION_FAILED` (`OUT_OF_RANGE`) (계약 `maximum: 100`) | 해소 |
| Q-06 | 이미 보관된 Task 의 보관 / 보관 안 된 Task 의 복원 | TS-12 | 변경 없이 200 (멱등, `version` 검사 생략 — README §5) | 해소 |
| Q-07 | 접근을 잃은 프로젝트의 기존 알림 | N-05, TS-14 | 삭제하지 않고 목록·미읽음 수에서 제외 (D-046, A-27) | 해소 |
| Q-08 | 이미 다른 마일스톤에 연결된 Task 의 연결 | E2E-09, §13.6 | 409 `TASK_ALREADY_IN_MILESTONE` — 자동으로 옮기지 않는다 (D-047, AC-124) | 해소 |
| Q-09 | ZIP 허용 시 JAR·APK 등 실행 가능한 아카이브 | U 표 | 계약은 ZIP 허용만 명시 (FR-223 도 같음) | **해소** (2026-11-09 Queen — D-101: 답 = D-050 + 통과 테스트, 남은 "ZIP 안 내용 검사 없음" 은 ADR-008 운영 과제) · 옛 상태: 열림 — security-reviewer 검토 필요 → 2026-11-08: 답 있음 (D-050 — 아래 기록) |
| Q-10 | 개인 Todo 의 담당자 기본값 | E2E-02 | 화면이 본인을 채워 보낸다 (요구사항 FR-042·A-18 — 프런트 동작이라 계약 영향 없음) | 요구사항 가정 — E2E-02 가 따른다 |
| Q-11 | 기본 프로젝트 이름의 언어 | E2E-01·13, I-7, I-8 | 가입 로케일 기준 한 언어 (D-043) | 해소 |
| Q-12 | 서버 소유·알 수 없는 JSON 속성 | V-08, TS-11 | 400 `VALIDATION_FAILED` (`UNKNOWN_FIELD`, `additionalProperties: false`) | 해소 |
| Q-13 | 워크스페이스 ADMIN 이 OWNER 를 강등·제거할 수 있는가 | W-07 | 불가 — OWNER 관련 변경은 OWNER 만 (403, A-02) | 해소 |
| Q-14 | 팀 워크스페이스 MEMBER 의 프로젝트 생성 | W-11 | 가능 — 만든 사람이 소유자 + MANAGER (D-039 D-013a) | 해소 |
| Q-15 | 보드·타임라인 상한 초과 시 응답 | §6.10 L-11 | 상한 2,000 까지 + `truncated=true` — 응답 상한이지 데이터 상한이 아니다 (D-048 A-04) | 해소 |
| Q-16 | 성능 NFR (대표 규모·기준) | §12 | NFR-121 ~ NFR-124 (A-34) | 요구사항 가정 — §12 를 맞춤 |
| Q-17 | "마감 임박" 기준 | TS-07, TS-14, E2E-11 | `today ≤ dueDate ≤ today + dueSoonDays` (기본 3 — D-026a), `overdue` 와 동시에 참이 아님 | 해소 |
| Q-18 | `CUSTOM_FIELD_NOT_IN_PROJECT` (없음·다른 프로젝트 필드) 의 `fieldErrors[].field` — 이 프로젝트에 `fieldKey` 가 없는데 (당시) 계약은 "필드 오류는 항상 `customFieldValues.<fieldKey>`" 라고 했다 | TS-05 | **D-050**: 제출한 `fieldId` 그대로 `customFieldValues.<제출한 fieldId>` — 클라이언트가 보낸 값이라 다른 프로젝트 필드의 존재·`fieldKey` 를 드러내지 않는다 (계약 `FieldError.field` 반영). 접근 확인 전 400 도 같은 `fieldId` 경로라는 점을 포함해 D-060 으로 문서를 정리 (TS-05 규칙 ① ~ ④) | 해소 (D-050·D-060) |
| Q-19 | 첨부 파일명 정규화 세부 (D-048 A-20): ① 정규화 뒤 빈 이름의 `fieldErrors[].code` ② "제어 문자" 에 서식 문자 (Cf — `U+202E` RTL override 등) 가 들어가는지 | U-06, U-18 | ① `INVALID_VALUE` (빈 파일은 `REQUIRED`) ② ~~제어 문자 = 유니코드 Cc 만 — Cf 는 남는다~~ (D-049 시점) → **Cc 와 서식 문자 Cf 를 모두 지운다** (D-050 보강 — 계약 `uploadTaskAttachment` ②, 짝 없는 서로게이트 Cs 도 — D-076) | 해소 (D-049 → D-050). RTLO 확장자 위장은 정규화가 막는다 (U-06 — 2026-11-02 정정) |
| Q-20 | 첨부 개수 상한 (Task 100·댓글 10 — D-048 A-23) 에 소프트 삭제된 첨부를 세는가 | U-19, L-10 | 세지 않는다 — **삭제되지 않은** 첨부만 (계약 `uploadTaskAttachment`·`uploadCommentAttachment`), Task 100 은 그 Task 의 **댓글 첨부 포함** (D-049 승인) | 해소 (D-049·계약) |
| Q-21 | `CUSTOM_FIELD_ARCHIVED` 의 상태 — 보관된 필드 자신·그 옵션의 수정 (원칙 ③) 은 원칙상 409 인데 계약은 422 였다 | TS-05, TS-13, §13.5, 부록 A | **D-049 (README §17.2 의 A안)**: `CUSTOM_FIELD_ARCHIVED` = 409 (보관된 필드 자신·옵션 수정·추가·보관), 보관된 필드에 값 쓰기 = 422 `CUSTOM_FIELD_NOT_IN_PROJECT` | 해소 (D-049) — 계약 반영됨 (P0-T08-API, `ErrorCode` 표 409) |
| Q-22 | 경로가 섞인 첨부 파일명 (`..\..\notes.txt`) 의 정규화 결과 | U-18 | 구분자 문자만 제거 → `....notes.txt` (계약 ②) — AC-233(d) 도 같은 날 이 값으로 맞춰졌다 | 해소 (계약·AC) |

**2026-11-08 대조 기록 (P8-T23, base `0d10b94` — §13.9 #8)**: 남은 세 질문을 다시 확인했다. 표의 원문은 그대로 두고 확인한 것만 적는다.
- **Q-09 — 답 있음**: D-050 (Accepted, 2026-10-25) "첨부 형식 이중 검사" — 확장자 거부 목록에 `jar`·`apk` 가 있고, ZIP 바이트라도 확장자는 `.zip` 만 허용, 서버는 압축을 풀지 않는다 (계약 `uploadTaskAttachment` ②③, ADR-008 §3.4·§8). 테스트: `attachment.AttachmentUploadIntegrationTest#disguisedAndForbiddenFilesAre415FileTypeNotAllowed` (ZIP 바이트의 `tool.jar`·`app.apk` → 415 `FILE_TYPE_NOT_ALLOWED`) — 2026-11-08 `./gradlew clean build` 에서 통과. `.zip` 안의 실행 파일 내용은 검사하지 않는다 (설계 — ADR-008 운영 과제, `security-review.md` P6 "악성 내용"). 상태를 "해소" 로 바꾸는 것은 Queen 확인 뒤 (§13.9.1 T23-G17).
- **Q-10 — 요구사항 가정 그대로 (A-18)**: `e2e-02-personal-todo.spec.ts` 가 개인 Todo 의 `assigneeId = me.id` 를 단언하고, 최신 실행 (Queen main `1302297`, `CI=1 npm run e2e` 30 passed) 에서 통과.
- **Q-16 — 요구사항 가정 그대로 (A-34)**: §12 가 NFR-121 ~ NFR-124 를 따른다. Phase 8 재측정 (NFR-122·123) 은 P8-T09 2단계 (§13.9.1 T23-G15).

### 16.2 계약 정렬 기록 — 이전 판의 불일치 21건과 이번 갱신의 정정 (현재 계약 기준으로 다시 만듦)

이전 판은 첫 계약 초안과 요구사항 초안의 차이 21건을 적어 두었다. 지금 계약 (`ErrorCode` 54종) 과 결정으로 모두 정리됐고, 아래는 **현재 정본 값**과 이 문서의 반영 위치다. 옛 코드 이름은 이 문서에 남기지 않는다 — 이름 대응은 `docs/api/README.md` §16 이 정본이다.

| # | 주제 | 현재 정본 (계약·결정) | 이 문서의 반영 위치 |
|---|---|---|---|
| 1 | Task 보관·복원 권한 | MEMBER 이상, VIEWER 403 (D-039) | M-12, TS-12 |
| 2 | 마일스톤 생성·수정 권한 | MANAGER (보관·복원도), 연결·해제 MEMBER 이상 (D-047) | M-35 ~ M-37, §13.6, E2E-09 |
| 3 | 다른 마일스톤에 연결된 Task 연결 | 409 `TASK_ALREADY_IN_MILESTONE`, 옮기지 않음, 요청 전체 실패 (D-047) | §13.6, E2E-09 |
| 4 | 담당자가 비구성원·VIEWER·암묵적 MANAGER | 422 `ASSIGNEE_NOT_ALLOWED` | TS-02, §6.1 WS-ADMIN |
| 5 | 참여자가 비구성원 | 422 `PARTICIPANT_NOT_ALLOWED` | TS-03 |
| 6 | 없음·다른 프로젝트·보관된 상태 지정 / 보관된 상태 자체 수정 | 422 `INVALID_STATUS` / 409 `STATUS_ARCHIVED` (D-048 A-16) | TS-04, §13.5 |
| 7 | 비래스터 첨부 미리보기 | 422 `PREVIEW_NOT_SUPPORTED` (읽을 권한이 없으면 먼저 404) | TS-10, U-02 |
| 8 | 파일 형식·크기 | 415 `FILE_TYPE_NOT_ALLOWED`, 413 `PAYLOAD_TOO_LARGE` | U-01 ~ U-04, U-09 |
| 9 | 재설정 토큰 무효 | 400 `PASSWORD_RESET_TOKEN_INVALID` | S-08 |
| 10 | CSRF 실패 | 403 `CSRF_INVALID` (D-012a) | §6.4 |
| 11 | 필드 값 범위·길이·개수·중복 / USER 값이 비구성원 | 400 `VALIDATION_FAILED` (`FieldErrorCode`) / 422 `CUSTOM_FIELD_VALUE_INVALID` | TS-13 |
| 12 | 필드 키·유형·상태 카테고리 변경 | 400 `VALIDATION_FAILED` (`UNKNOWN_FIELD` — 수정 스키마에 없음) | TS-13, §13.5 |
| 13 | 보관된 필드에 값 쓰기 / 보관된 필드 자신·그 옵션의 수정·추가·보관 | 422 `CUSTOM_FIELD_NOT_IN_PROJECT` / **409** `CUSTOM_FIELD_ARCHIVED` (D-049) | TS-05, TS-13, §13.5 |
| 14 | 중복·상한 | 409 `MEMBER_ALREADY_EXISTS`·`DEPENDENCY_ALREADY_EXISTS`·`CUSTOM_FIELD_KEY_DUPLICATE`, 422 `LIMIT_EXCEEDED` (상한 목록 D-048 A-23) | §6.10, TS-08, TS-13, §13.3 ~ §13.7 |
| 15 | 상태 규칙 | 422 `INVALID_DEFAULT_STATUS`·`STATUS_REPLACEMENT_REQUIRED`·`LAST_ACTIVE_STATUS` (기본 상태 검사보다 먼저) | §13.5 |
| 16 | 구성원 추가 대상 | 422 `USER_NOT_REGISTERED` (워크스페이스)·`NOT_WORKSPACE_MEMBER` (프로젝트·팀) | §13.3, §13.4, E2E-04 |
| 17 | 삭제된 댓글에 답글 | 409 `COMMENT_DELETED` (없음·다른 Task·답글을 부모로 → 422 `INVALID_PARENT_COMMENT`) | TS-11 |
| 18 | UUID 형식이 아닌 경로 ID | **404** `RESOURCE_NOT_FOUND` (D-045 — NFR-015 도 이에 맞춘다) | V-06 |
| 19 | 진행률 | 서버 `TaskCounts.progress` (0~1, 분모 0 이면 `null`) | TS-07, §2.2 |
| 20 | 워크스페이스 보관 | 범위 밖 (P2 — D-018a), 오류 코드 없음 | (테스트 없음) |
| 21 | 비밀번호 변경 | Phase 2 오퍼레이션, 레이트 리밋 `password-change:account` 5회/15분 (D-044·D-047), 현재 비밀번호 불일치 400 `CURRENT_PASSWORD_MISMATCH` | S-09, R-05 |
| 22 | 프로젝트 소유자 강등·제거, MANAGER 가 아닌 사람에게 이전 | 422 `PROJECT_OWNER_NOT_MANAGER` — "마지막 MANAGER" 전용 코드는 없다 (D-039 D-019b) | M-07, W-09, §13.4, E2E-04 |
| 23 | 비밀번호 정책 위반 | 400 `PASSWORD_POLICY_VIOLATION` (8~64자 위반은 400 `VALIDATION_FAILED`) | S-10 |
| 24 | 사용자 정의 필드 오류의 `fieldErrors[].field` | 400 `VALIDATION_FAILED` (접근 확인 전) → `customFieldValues.<제출한 fieldId>` · 해석 뒤 422 → 이 프로젝트의 필드 (보관 포함) 면 `customFieldValues.<fieldKey>`, 해석되지 않으면 `customFieldValues.<제출한 fieldId>` · `CUSTOM_FIELD_REQUIRED` → 항상 `customFieldValues.<fieldKey>` · `fieldId` 없음·알 수 없는 속성 → `customFieldValues[<i>].fieldId`·`customFieldValues[<i>].<속성>` (D-050·D-057·D-060) | TS-05, TS-06, TS-13, §13.5 |
| 25 | 활동 이력 `cause` | NOT NULL 6종 enum, 직접 변경 = `USER` (D-044·D-048 A-02), 설명 변경의 값은 null | TS-02, TS-12, §8, §13.4, §13.7 |
| 26 | `version` 필수 대상 | D-009 + D-041 C-01 (users·teams·workspace_members·project_members·project_settings) | TS-09, §7 |
| 27 | 빈 파일 | 400 `VALIDATION_FAILED` (`field = file`, `REQUIRED` — README §16.1, D-048 A-20) | U-10 |
| 28 | 오류 경계 원칙의 예외 (D-049 승인) | E-2: 비밀번호·재설정 토큰 입력 오류는 서버 값과 비교해도 400. E-3: `INVALID_SCHEDULE`·자기 자신을 선행으로 (`DEPENDENCY_CYCLE`)·자기 자신을 부모로 (`INVALID_PARENT_TASK`) 는 요청만으로 판정돼도 422. 상태 생성의 `isDefault=true` + DONE/CANCELLED 는 400 | S-08 ~ S-10, TS-08, §13.4, §13.5 |
| 29 | 검사 순서 | CSRF → 인증 → 경로 변수 형식 (404) → 쿼리 → 본문 (400) → 리소스 접근 → 역할 → 409·422 (D-049 실측 — 경로 형식이 본문보다 먼저) | V-19 |
| 30 | 추가 개수 상한 | 부모 Task 당 하위 Task 200 (보관 포함), 최상위 댓글당 대댓글 500 (삭제 포함), Task 당 의존성 (선행 + 후행, 보관된 상대 포함) 100 → 422 `LIMIT_EXCEEDED`. 보관분을 포함하는 설정·마일스톤 목록의 보관분은 상한 없음 (위험 수용) (D-049) | §6.10 L-12 ~ L-14 |

### 16.3 AC 매핑 상태

- 대조 대상: `docs/requirements/acceptance-criteria.md` (AC 193개 정의 — P0-T08 시점). §5.1 의 AC 열 = 그 문서에서 "필수 시나리오 #n" 태그가 붙은 AC (+ 이 문서가 함께 검증하는 AC), §5.3 의 AC 열 = "E2E #n" 태그가 붙은 AC (+ 괄호). 이전 판의 "잠정" 표시는 해제했다.
- 대조 방법 (스크립트, 저장소 밖 스크래치에서 실행): ① 이 문서가 참조하는 모든 `AC-nnn` ⊆ AC 문서에 정의된 ID ② AC 문서의 태그 집합과 §5.1·§5.3 의 대표 AC 가 일치. P0-T08 시점 결과는 부록 B 변경 이력과 작업 보고에 남긴다.
- 요구사항 작업자 (P0-T08-REQ) 가 AC 본문의 옛 오류 코드·권한 (마일스톤 이동 등) 을 계약·결정에 맞게 고치는 중이다. 그 작업이 태그를 바꾸면 위 대조를 다시 돌려 §5.1·§5.3 을 맞춘다.
- AC 에는 있지만 TS·E2E·매트릭스 어디에도 없는 항목을 찾으면 테스트를 추가하거나 범위 밖인 이유를 적는다. 확정된 AC 는 `@Tag("AC-nnn")` 로 단다 (P-12).

**2026-11-08 추적성 대조 기록 (P-12 — P8-T23, base `0d10b94`, §13.9 #14)**
- 입력: JUnit `@Tag` (테스트 소스 — 클래스에 단 태그는 그 클래스의 케이스 전부를 센다) ↔ ① `./gradlew clean build` 의 XML (2026-11-08 21:00 ~ 21:03 KST, 2,217 통과·실패 0), Playwright `tag` ↔ `npx playwright test --list` (30 tests in 15 files) ↔ 최신 E2E ③ Queen main `1302297` `CI=1 npm run e2e` 30 passed (코드는 `0d10b94` 와 같다). ID 와 AC 는 §5.1·§5.3 의 열 그대로 (AC 문서 요약표의 #7·#10·#12·#14·#15 행과 같음을 확인).
- AC 문서: 정의 207 (P0-T08 시점 193 에서 늘었다, 폐기 `AC-012`), 태그된 서로 다른 AC 147, 태그 없는 유효 AC 59 (§5.1·§5.3 밖 포함 — 이 중 §5.1·§5.3 에 든 것은 아래 표의 굵은 글씨 12). 정의되지 않은·폐기된 AC 나 없는 TS·E2E ID 를 가리키는 태그 0.
- 결과: TS 15 중 TS 태그 있음 11 — **TS-02·03·06** 은 TS 태그가 없지만 그 AC 태그 메서드가 있고 통과 (태그만 빠짐), **TS-15** 는 테스트도 없음 (E2E-13). E2E 14 중 13 — **E2E-13** spec 없음. 빈칸과 담당은 §13.9.1 T23-G01·G10·G11.
- 스크립트·전체 출력 (저장소 밖): 팩토리 `runtime/reports/T-20261108-205807-de9c/scripts/{tags,p12,p12_compact}.py` → `out/p12.{md,json}`.

| ID | TS·E2E 태그 — 클래스(파일) 수 · 케이스 (통과) | §5.1·§5.3 AC — 태그된 케이스 (J = JUnit, E = Playwright 프로젝트별) | 최신 결과 |
|---|---|---|---|
| TS-01 | 8 클래스 · 409 (409) | AC-341 J1+E2 · AC-010 J2 · AC-028 J2 · AC-342 J1 | ① 통과 |
| TS-02 | **TS 태그 없음** | AC-181 J1+E2 · AC-182 J2 | AC 태그 케이스 ① 통과 |
| TS-03 | **TS 태그 없음** | AC-183 J1 · AC-184 J2 | AC 태그 케이스 ① 통과 |
| TS-04 | 3 클래스 · 9 (9) | AC-142 J1 · AC-143 J5 | ① 통과 |
| TS-05 | 1 클래스 · 1 (1) | AC-167 J1 | ① 통과 |
| TS-06 | **TS 태그 없음** | AC-170 J1+E2 · AC-171 J1 | AC 태그 케이스 ① 통과 |
| TS-07 | 4 클래스 · 14 (14) | **AC-144 없음** · **AC-243 없음** · AC-262 E1 | ① 통과 |
| TS-08 | 5 클래스 · 38 (38) | AC-106 J3+E1 · AC-107 J1 | ① 통과 |
| TS-09 | 8 클래스 · 10 (10) | AC-345 J1 · AC-014 J1 · AC-016 J2 · **AC-346 없음** · AC-349 J1 | ① 통과 |
| TS-10 | 2 클래스 · 20 (20) | AC-227 E2 · **AC-232 없음** | ① 통과 |
| TS-11 | 7 클래스 · 25 (25) | AC-202 J1+E2 · AC-201 J1+E1 | ① 통과 |
| TS-12 | 15 클래스 · 21 (21) | **AC-049 없음** · AC-052 J1 · AC-048 J1 · AC-050 J1 · **AC-051 없음** | ① 통과 |
| TS-13 | 2 클래스 · 4 (4) | AC-168 J1 · AC-169 J1 | ① 통과 |
| TS-14 | 2 클래스 · 56 (56) | **AC-244 없음** · **AC-245 없음** | ① 통과 |
| TS-15 | **TS 태그 없음** | **AC-324 없음** · **AC-321 없음** · **AC-327 없음** · **AC-328 없음** | — (E2E-13 없음) |
| E2E-00 | `smoke.spec.ts` · ko 2 | — | ③ 통과 |
| E2E-01 | `e2e-01-register-login.spec.ts` · ko 3 · en 3 | AC-301 J1+E2 · AC-304 J3+E2 · AC-306 J1+E2 | ③ 통과 |
| E2E-02 | `e2e-02-personal-todo.spec.ts` · ko 1 · en 1 | AC-041 J1+E2 · AC-264 E1 | ③ 통과 |
| E2E-03 | `e2e-03-team-workspace.spec.ts` · ko 2 | AC-003 J1+E1 | ③ 통과 |
| E2E-04 | `e2e-04-project-members.spec.ts` · ko 1 (2026-12-20 `--list`: **ko 4 · en 4** — F-FU02-3, D-142) | AC-021 J1+E1 · AC-024 J1+E1 (2026-12-20 `--list`: 각 E8) | ③ 통과 |
| E2E-05 | `e2e-05-custom-fields.spec.ts` · ko 1 | AC-161 J1+E1 | ③ 통과 |
| E2E-06 | `e2e-06-task-assignee.spec.ts` · ko 1 · en 1 (2026-12-20 `--list`: **ko 4 · en 4** — F-FU02-3, D-142) | AC-043 J1+E2 · AC-181 J1+E2 (2026-12-20 `--list`: 각 E8) | ③ 통과 |
| E2E-07 | `e2e-07-kanban-status-change.spec.ts` · ko 1 · en 1 | AC-064 J1+E2 | ③ 통과 |
| E2E-08 | `e2e-08-gantt-schedule.spec.ts` · ko 2 | AC-102 J1+E2 | ③ 통과 |
| E2E-09 | `e2e-09-milestones-dependencies.spec.ts` · ko 1 | AC-105 J1+E1 · AC-121 J2+E1 · AC-124 J2+E1 · AC-106 J3+E1 | ③ 통과 |
| E2E-10 | `e2e-10-comments-attachments.spec.ts` · ko 2 | AC-201 J1+E1 · AC-202 J1+E2 · AC-221 E1 · AC-203 J2+E1 · AC-205 J1+E1 · AC-206 J2+E1 · AC-225 E1 · AC-226 E1 · AC-228 E1 | ③ 통과 |
| E2E-11 | `e2e-11-overdue-dashboard.spec.ts` · ko 1 | AC-265 E1 · AC-246 E1 · AC-262 E1 · AC-264 E1 · AC-266 E1 | ③ 통과 |
| E2E-12 | `e2e-12-unauthorized-access.spec.ts` · ko 1 · en 1 | AC-341 J1+E2 · AC-344 E2 | ③ 통과 |
| E2E-13 | **태그 없음 — spec 없음** | **AC-321 없음** · **AC-324 없음** | — |

**2026-11-10 재집계 기록 (P-12 — Queen, D-103, main `b87b1a2`)** — 위 표 (2026-11-08) 는 기록으로 둔다. 같은 스크립트 (`JF/runtime/reports/T-20261108-205807-de9c/scripts/{xml_summary,tags,p12}.py`) 를 main 에 다시 돌렸다.
- 입력: `./gradlew clean build` 의 XML (2026-11-10 12:47 ~ 12:50 KST, 241 묶음 · 2,252 통과 · 실패 0) · `npx playwright test --list --reporter=json` (47 tests — ko 23 + en 24, 모두 태그 있음) · 최신 E2E = Queen main `b87b1a2` `CI=1 npm run e2e` 47 passed.
- 결과: TS 15 중 TS 태그 있음 **14** — TS-02 (2 클래스 · 3) · TS-03 (2 · 3) · TS-06 (1 · 2) 새로, **TS-15 만 TS 태그 없음** (그 AC-321·324·327·328 은 E2E-13 `en` 1 에 태그 — `@TS-15` 를 더하면 끝 → P8-T12). E2E 14 중 spec 있음 **14** (E2E-13 = `e2e-13-english-main-flow.spec.ts` · en 1). §5.1·§5.3 의 AC 중 태그 없음 **0** (2026-11-08 의 굵은 글씨 12 — AC-144·243·232·049·051·244·245·346 은 P8-FIX-B4 의 JUnit, AC-321·324·327·328 은 E2E-13). 태그된 JUnit 케이스 전부 통과. 정의되지 않은·폐기된 ID 를 가리키는 태그 0. 서로 다른 AC 태그 147 → **159**, 태그 없는 유효 AC 59 → 47 (모두 §5.1·§5.3 밖).
- 정직성 메모: 태그는 "그 기준을 단언한다" 는 뜻이다 — P8-FIX-B4 리뷰 cycle 1 R1 (AC-346 태그 17곳 중 어느 것도 `TaskService.archive` 의 version 검사를 지키지 않았다) 처럼 태그만으로는 모른다. 기준마다 운영 코드 한 줄을 빼 보는 가드가 기준이다 (D-103 가드 기록).

**2026-11-13 태그 기록 (P8-T12, worktree `jf/T-20261110-192245-a08e`)** — 위 기록에 더한 것만. 셈은 `npx playwright test --list --grep "<태그>\b"` (109 tests in 20 files), 결과는 §13.9 P8-T12 전체 실행 (109 기대대로).
- **TS-15**: `@TS-15` 를 E2E-13 (`e2e-13-english-main-flow.spec.ts`, en 1) 에 달았다 (P8-T12 덩어리 1) → **TS 태그 있음 15/15**. E2E-13 은 이번 실행에서 통과.
- **E2E (Playwright `tag`, ko·en 각 1 = 2)**: `p8-wave7.spec.ts` — `@TS-07 @AC-144 @AC-243` (상태 변경으로 완료 3·취소 2·진행 2·시작 전 3: completedAt 은 완료만 — API·Task 화면, 개요 38%·`aria-valuenow` 38·수 따로, 모두 취소 → "—"), `@TS-14 @AC-244` (같은 워크스페이스 비구성원 P2·다른 워크스페이스 P3: 대시보드·내 업무 화면과 `overdue`·`my-tasks` 응답에 0, 프로젝트 대시보드 404 `RESOURCE_NOT_FOUND`, 화면 "접근 불가"), `@AC-326` (계정 시간대 `Asia/Kolkata` ≠ 브라우저 시간대 — 댓글 시각은 계정 시간대, 브라우저 시간대로 읽은 이름의 글 0; 7차 리뷰 R5). 모두 통과.
- **프런트 단위 (Vitest)**: `tests/pages/projects/ProjectDetailPage.test.tsx` 두 테스트의 제목에 `AC-243` — "…done and cancelled apart (AC-144, AC-243)" (38%·`aria-valuenow` 38), "shows "—" when there is nothing to measure progress with (A-08, AC-243)". Vitest 의 `tags` 는 설정 (`strictTags`) 이 필요해 이 저장소의 프런트 단위 테스트가 이미 쓰는 방식 (제목 끝 괄호의 ID — 예: `(AC-144)`·`(AC-307)`·`(AC-062)`) 을 따랐다. 단언은 바꾸지 않았다 (35 통과).
- 그 밖의 새 태그는 추적 ID 가 아니라 화면·요구사항 표시다: `@SCR-nn`, `@NFR-064` 20 · `@NFR-065` 10 · `@NFR-082` 14 · `@NFR-083` 12 · `@NFR-102` 6 · `@NFR-103` 6 · `@NFR-104` 2.
- 결과: AC-144 (JUnit + E2E 2) · AC-243 (JUnit + E2E 2 + 단위 제목 2) · AC-244 (JUnit + E2E 2) 모두 E2E 로도 단언, 7차 리뷰 R4 (AC-144·AC-244 E2E 태그 없음) 해소. 정의되지 않은 ID 를 가리키는 새 태그 0 (`TS-07`·`TS-14`·`TS-15`·`AC-144`·`AC-243`·`AC-244`·`AC-326` 모두 §5.1·`acceptance-criteria.md` 에 있음).

### 16.4 NFR → 테스트 위치 (`requirements-v1.md` 기준)

| NFR | 이 문서의 위치 |
|---|---|
| NFR-001 · 002 | §6 매트릭스 전체, §6.1 규칙 4 |
| NFR-003 · 005 | S-01, S-02, S-05, C-05 |
| NFR-004 | C-01 ~ C-07, P-18 |
| NFR-006 | Phase 2 identity (`{bcrypt}$2` 접두), P-07 설정 테스트 |
| NFR-007 · 009 | R-03, S-08 |
| NFR-008 | R-01 ~ R-08 |
| NFR-010 · 163 | V-12 |
| NFR-011 · 015 | V-01 ~ V-09, V-17 ~ V-19 (UUID 형식이 아닌 경로 ID 는 404 — D-045, NFR-015 도 404 로 맞춘다, §16.2 #18) |
| NFR-012 · 013 · 125 | U-01 ~ U-17, TS-10 |
| NFR-014 | TS-11 (RTL), E2E-10 |
| NFR-016 · 017 | V-15, V-16, E2E 자동 감시 |
| NFR-018 | §13.10 의존성 검사 단계, Phase 8 |
| NFR-021 ~ 027 | §8, E-5, E-17, §7 금지 오퍼레이션 검사, TS-13 |
| NFR-041 ~ 044 | TS-09, TS-08, 동시 가입·중복 생성 (Phase 2·3·6), 불변식 경쟁 — 마지막 OWNER (Phase 2)·소유권 이전 ↔ 강등 (Phase 3)·기본 상태·상태 보관 ↔ 지정 (Phase 4, D-048 A-07)·마일스톤 동시 연결 (Phase 5) |
| NFR-061 ~ 065 | §10 I-1 ~ I-11, Phase 8 점검 |
| NFR-081 ~ 088 | §11 |
| NFR-101 ~ 104 | §3.4 뷰포트, Phase 8 |
| NFR-121 ~ 124 | §12 (2,000 초과 시나리오 포함 — D-048 A-04), §6.10 L-11, E-19. NFR-123 판정: `performance.BoardTimelinePerformanceTest` (`./gradlew perfTest` — P5-T07) |
| NFR-126 | Phase 6 RTL (가짜 타이머 + `visibilitychange`) |
| NFR-141 · 142 | §3.4 브라우저, Phase 8 |
| NFR-161 · 162 | 감사 로그 이벤트별 1행 (Phase 2 ~ 6), §7 감사 로그 변경 오퍼레이션 없음, E-17 |
| NFR-181 ~ 185 | E-18, V-10, V-13, Phase 1 운영 프로필 기동 실패 검사, Phase 8 신규 설치·운영 문서 |
| NFR-201 · 202 | §3.2 (P-05, 사용자 시간대 경계) |
| NFR-221 ~ 223 | §9, §7, `npm run typecheck` |

## 부록 A. 계약 `ErrorCode` 54종 → 검증 위치

**현재 계약에서 다시 생성했다** (P0-T08 — 코드 순서·HTTP·주요 발생 열은 `contracts/openapi.yaml` 의 `components.schemas.ErrorCode` enum 과 설명 표를 스크립트로 그대로 옮겼고, 검증 위치·첫 Phase 만 이 문서가 정한다). 54종 모두 적어도 한 곳에서 실제로 발생하도록 계획했다 — Phase 8 의 오류 코드 커버리지 (P-21) 가 이 표를 대조한다. 계약이 바뀌면 이 표를 같은 방식으로 다시 생성한다 (손으로 고치지 않는다). 결정 로그가 계약보다 앞서 있으면 그 행만 결정을 따르고 "계약 반영 대기" 로 표시한다 — P0-T08 끝 시점에는 해당 행이 없다 (D-049 의 `CUSTOM_FIELD_ARCHIVED` 409·`CUSTOM_FIELD_NOT_IN_PROJECT` 확장이 계약에 반영됨). `fieldErrors[].code` 는 `FieldErrorCode` 8종 (`REQUIRED`, `INVALID_FORMAT`, `TOO_SHORT`, `TOO_LONG`, `OUT_OF_RANGE`, `INVALID_VALUE`, `DUPLICATE`, `UNKNOWN_FIELD`).

| 코드 | HTTP | 주요 발생 (계약 `ErrorCode` 표) | 검증 위치 (이 문서) | 첫 Phase |
|---|---|---|---|---|
| `VALIDATION_FAILED` | 400 | 본문·쿼리를 받는 모든 오퍼레이션 | V-01 ~ V-05, V-08, V-17, V-19, TS-02·03·05·06·09·13 (NUMBER·DATETIME 경계, 필드 생성 조합), §13.5 (상태 생성 `isDefault` 조합·자기 자신 대체), S-10 (길이), U-10·U-18, L-05·L-08, §13.6 (마일스톤 생성 `status` — D-048 A-18) | 1 |
| `MALFORMED_REQUEST` | 400 | 본문을 받는 모든 오퍼레이션 | V-07, U-10 (깨진 multipart) | 1 |
| `PASSWORD_POLICY_VIOLATION` | 400 | `register`, `changePassword`, `confirmPasswordReset` | S-10 | 2 |
| `PASSWORD_RESET_TOKEN_INVALID` | 400 | `confirmPasswordReset` | S-08 | 2 |
| `CURRENT_PASSWORD_MISMATCH` | 400 | `changePassword` | S-09 | 2 |
| `AUTHENTICATION_REQUIRED` | 401 | 인증이 필요한 모든 오퍼레이션 | §6 의 ANON 셀, P-18, S-02·S-03, E2E-01, Phase 1 게이트 5 (프록시 경유 무인증 401) | 1 |
| `INVALID_CREDENTIALS` | 401 | `login` | Phase 2 identity, S-04, R-03, E2E-01 | 2 |
| `ACCESS_DENIED` | 403 | 쓰기 오퍼레이션 | §6 의 403 셀 (M-12 VIEWER, M-35·M-36 MEMBER 포함), W-07, V-19 | 2 |
| `CSRF_INVALID` | 403 | GET·HEAD·OPTIONS 외 모든 오퍼레이션 | C-01 ~ C-06 (C-04 세션 없는 로그아웃 — D-048 A-03), P-18 | 1 |
| `RESOURCE_NOT_FOUND` | 404 | 경로 ID·범위 ID 를 받는 오퍼레이션 | §6 의 404 셀, V-06, V-14, TS-01·08·10 (삭제된 첨부 DELETE — D-048 A-17), U-02 와 대비되는 비구성원 preview | 1 |
| `METHOD_NOT_ALLOWED` | 405 | 모든 경로(`default`) | V-18 | 2 |
| `VERSION_CONFLICT` | 409 | `version` 을 받는 오퍼레이션 | TS-09 (D-041 C-01 대상 포함), 동시 PATCH (NFR-041) | 2 |
| `EMAIL_ALREADY_REGISTERED` | 409 | `register` | Phase 2 identity (동시 가입 포함), E2E-01 | 2 |
| `MEMBER_ALREADY_EXISTS` | 409 | `addWorkspaceMember`, `addProjectMember`, `addTeamMember` | §13.3 (워크스페이스 구성원), §13.4 (프로젝트·팀 구성원) | 2 |
| `DEPENDENCY_ALREADY_EXISTS` | 409 | `addTaskDependency` | TS-08 | 5 |
| `CUSTOM_FIELD_KEY_DUPLICATE` | 409 | `createCustomField` | TS-13, E2E-05 | 4 |
| `TASK_ALREADY_IN_MILESTONE` | 409 | `linkMilestoneTasks` | §13.6 (원자성·동시 연결 포함), E2E-09 | 5 |
| `PROJECT_ARCHIVED` | 409 | 프로젝트 하위 쓰기 전부 | TS-12 (계약에서 생성한 37개 오퍼레이션 표), V-19 | 3 |
| `TASK_ARCHIVED` | 409 | Task 와 그 하위의 쓰기 전부 | TS-12 (계약에서 생성한 14개 오퍼레이션 표), TS-03·08·11, U-14, §13.6 | 3 |
| `PARENT_ARCHIVED` | 409 | `restoreTask`, `createTask`, `updateTask` | TS-12 | 3 |
| `STATUS_ARCHIVED` | 409 | `updateWorkflowStatus` | §13.5 (보관된 상태 자체 수정 — 지정은 `INVALID_STATUS`) | 4 |
| `MILESTONE_ARCHIVED` | 409 | `updateMilestone`, `linkMilestoneTasks` | §13.6 | 5 |
| `COMMENT_DELETED` | 409 | `updateComment`, `createComment`, `uploadCommentAttachment` | TS-11 (삭제된 댓글에 답글·수정), U-14 (첨부) | 6 |
| `PAYLOAD_TOO_LARGE` | 413 | 첨부 업로드 | U-09 | 6 |
| `UNSUPPORTED_MEDIA_TYPE` | 415 | 본문을 받는 모든 오퍼레이션 | V-07, U-17 | 2 |
| `FILE_TYPE_NOT_ALLOWED` | 415 | 첨부 업로드 | U-01·U-03·U-04, E2E-10 | 6 |
| `USER_NOT_REGISTERED` | 422 | `addWorkspaceMember` | §13.3 (워크스페이스 구성원 추가), R-09 | 2 |
| `NOT_WORKSPACE_MEMBER` | 422 | `addProjectMember`, `addTeamMember` | §13.4 (프로젝트·팀 구성원 추가), E2E-04 | 3 |
| `LAST_OWNER_REQUIRED` | 422 | `updateWorkspaceMember`, `removeWorkspaceMember` | W-09·W-10, §13.3 (마지막 두 OWNER 동시 강등) | 2 |
| `PROJECT_OWNER_NOT_MANAGER` | 422 | `updateProject`, `updateProjectMember`, `removeProjectMember`, `removeWorkspaceMember` | M-07, W-09, §13.4 (소유권 이전·불변식 경쟁), E2E-04 | 3 |
| `PERSONAL_WORKSPACE_RESTRICTED` | 422 | 워크스페이스·프로젝트 구성원, `createTeam`, `addProjectMembersFromTeam` | W-15, §13.4 (프로젝트 구성원·팀 일괄 추가) | 2 |
| `TEAM_NOT_IN_WORKSPACE` | 422 | `createProject`, `updateProject`, `addProjectMembersFromTeam` | §13.4 | 3 |
| `LIMIT_EXCEEDED` | 422 | `createWorkspace`, `addWorkspaceMember`, `createTeam`, `addProjectMember`, `addProjectMembersFromTeam`, `createMilestone`, `restoreMilestone`, `uploadTaskAttachment`, `uploadCommentAttachment`, `createTask`, `updateTask`, `createComment`, `addTaskDependency`, `createWorkflowStatus`, `createCustomField`, `restoreCustomField`, `createCustomFieldOption` | §6.10 L-01 ~ L-04·L-06 ~ L-10·L-12 ~ L-14 (D-048 A-23·D-021a·D-049), TS-13, U-19 | 2 |
| `INVALID_STATUS` | 422 | Task 생성·수정·상태 변경, `archiveWorkflowStatus`(대체 상태), `replaceWorkflowTransitions` | TS-04 (보관 ↔ 지정 경쟁 — D-048 A-07), §13.5 (대체 상태·전환 규칙), §13.6 | 3 |
| `INVALID_DEFAULT_STATUS` | 422 | `updateWorkflowStatus`, `archiveWorkflowStatus` | §13.5 (상태 수정·기본 상태 보관) | 4 |
| `STATUS_REPLACEMENT_REQUIRED` | 422 | `archiveWorkflowStatus` | §13.5 | 4 |
| `LAST_ACTIVE_STATUS` | 422 | `archiveWorkflowStatus` | §13.5 (검사 순서 — `INVALID_DEFAULT_STATUS` 보다 먼저) | 4 |
| `TRANSITION_NOT_ALLOWED` | 422 | `changeTaskStatus`, `updateTask` | §13.5 (`updateTask`), §13.6 (`changeTaskStatus`), E2E-07 | 4 |
| `INVALID_PARENT_TASK` | 422 | `createTask`, `updateTask` | §13.4 | 3 |
| `ASSIGNEE_NOT_ALLOWED` | 422 | Task 생성·수정 | TS-02, §6.1 WS-ADMIN | 3 |
| `PARTICIPANT_NOT_ALLOWED` | 422 | `createTask`, `replaceTaskParticipants` | TS-03 | 3 |
| `INVALID_SCHEDULE` | 422 | Task·프로젝트 생성·수정, `changeTaskSchedule` | §13.4·§13.6, E2E-08·13 | 3 |
| `DEPENDENCY_CYCLE` | 422 | `addTaskDependency` | TS-08, E2E-09 | 5 |
| `TASK_NOT_IN_PROJECT` | 422 | `addTaskDependency`, `linkMilestoneTasks` | TS-08, §13.6 (마일스톤 연결) | 5 |
| `CUSTOM_FIELD_NOT_IN_PROJECT` | 422 | Task 생성·수정 | TS-05 (보관된 필드에 값 쓰기 포함 — D-049), TS-13 | 4 |
| `CUSTOM_FIELD_TYPE_MISMATCH` | 422 | Task 생성·수정, `updateCustomField`, `createCustomFieldOption` | TS-13 | 4 |
| `CUSTOM_FIELD_OPTION_INVALID` | 422 | Task 생성·수정 | TS-05·13 | 4 |
| `CUSTOM_FIELD_ARCHIVED` | 409 | `updateCustomField`, `createCustomFieldOption`, `updateCustomFieldOption`, `archiveCustomFieldOption` | TS-13 (계약에서 생성한 보관 필드 쓰기 표), §13.5 | 4 |
| `CUSTOM_FIELD_REQUIRED` | 422 | `createTask`, 필드 값을 제출한 `updateTask` | TS-06 | 4 |
| `CUSTOM_FIELD_VALUE_INVALID` | 422 | Task 생성·수정 | TS-13 (USER 값이 비구성원) | 4 |
| `INVALID_PARENT_COMMENT` | 422 | `createComment` | TS-11 | 6 |
| `PREVIEW_NOT_SUPPORTED` | 422 | `previewAttachment` | TS-10, U-02 | 6 |
| `RATE_LIMITED` | 429 | `login`, `register`, `requestPasswordReset`, `changePassword`, `addWorkspaceMember` | R-01 ~ R-11 | 2 |
| `INTERNAL_ERROR` | 500 | 모든 오퍼레이션(`default`) | V-09, E-17 실패 주입 | 2 |

**2026-11-08 관측 기록 (P-21 — P8-T23, base `0d10b94`, §13.9 #9)** — 위 표 (계약에서 생성) 는 고치지 않았다. 아래는 실행 결과다.
- 실행: `cd apps/api && ./gradlew clean build` (worktree `jf/T-20261108-205807-de9c`, 2026-11-08 21:00:35 ~ 21:03:29 KST, exit 0 — 2,217 테스트·실패 0·건너뜀 0). 보고서 `apps/api/build/reports/contract/observed-error-codes.txt` (21:03 작성): "계약 ErrorCode 54개 중 통합 테스트 응답에서 관측 53개" — **미관측 1: `METHOD_NOT_ALLOWED`**. 계약에 없는 관측 코드 0. 위 표의 54행은 계약 enum·상태 표와 순서·HTTP 까지 같다 (스크립트 대조).
- 수집 방식 (코드가 정본 — §7 P-21 행의 위치 `contract.ErrorCodeCoverageReport` 는 없는 이름이다, §13.9.1 T23-G09): `support.contract.ContractValidator#assertConforms` 가 problem 응답의 `code` 를 `support.contract.ObservedErrorCodes.record` 로 모으고, 처음 기록할 때 등록한 JVM 종료 훅이 보고서를 쓴다 (실패시키지 않는 보고용).
- 보고서 완결성 (여러 JVM 이 덮어쓰는가): `test` 태스크는 테스트 JVM 1개다 — `build.gradle` 의 `tasks.withType(Test)`·`tasks.named('test')` 에 `maxParallelForks`·`forkEvery` 가 없고 (Gradle 기본 1·0), `gradle.properties`·`src/test/resources/junit-platform.properties` 도 없다. 그래서 2,217 테스트의 관측이 한 집합에 모이고 보고서는 한 번 쓰인다. 남은 경우: `perfTest` 는 별도 JVM 이고 `TestApi` (→ `ContractValidator`) 를 쓰므로 problem 응답을 하나라도 보면 같은 경로를 자기 관측으로 덮어쓴다 — 판정에는 `perfTest` 없이 돌린 `build` 직후의 보고서를 쓴다 (이번 실행은 `perfTest` 를 돌리지 않았다).
- `METHOD_NOT_ALLOWED` 가 미관측인 이유: 실제 앱의 405 는 `workspace.WorkspaceIntegrationTest#deletingAWorkspaceIsNotAnOperation` (AC-002)·`task.TaskAccessIntegrationTest#tasksCannotBeDeleted` (AC-053) 가 상태 405·`Allow` 헤더·`code` 까지 단언하고 이번 실행에서 통과했다 (`team.TeamIntegrationTest#teamsCannotBeDeleted` 는 상태만). 세 테스트 모두 `support.api.Client#performOutsideContract` (그 메서드의 오퍼레이션이 계약에 없어 계약 검증을 하지 않는 경로) 를 써서 `ObservedErrorCodes.record` 를 거치지 않는다. `ProblemResponseTest`·`ProblemContractConformanceTest`·`ResponseSchemaValidatorSelfTest` 의 405 는 테스트 지원 컨트롤러·자기 검증이라 보고서에 들어가지 않는다. 즉 테스트 누락도 죽은 코드도 아닌 **보고서의 사각**이고, 고칠 곳은 테스트 지원이다 (§13.9.1 T23-G08 — 이 카드는 테스트 코드를 고치지 않는다).
- 아래 표: 코드 · 보고서 관측 · 그 코드를 문자열 `"CODE"` 또는 `ErrorCode.CODE` 로 쓰는 테스트 클래스 중 이번 실행 XML 에 있는 것의 수 (그 클래스들의 케이스·통과 수) · 대표 클래스 (자기 검증 2개 제외). 이름을 쓴 클래스 수이지 모두 그 코드를 단언한다는 뜻은 아니다 — 54 코드 모두 1 클래스 이상. 스크립트·전체 출력 (저장소 밖): 팩토리 `runtime/reports/T-20261108-205807-de9c/scripts/{p21,p21_compact}.py` → `out/p21.{md,json}`.

| 코드 | 관측 | 코드를 쓰는 실행된 테스트 클래스 (케이스·통과) | 대표 클래스 |
|---|---|---|---|
| `VALIDATION_FAILED` | 예 | 54 (733·733) | `WorkflowStatusWriteIntegrationTest`, `CustomFieldValueIntegrationTest` |
| `MALFORMED_REQUEST` | 예 | 23 (237·237) | `ContainerPathRejectionHttpSecurityTest`, `Phase6UploadAttackSecurityTest` |
| `PASSWORD_POLICY_VIOLATION` | 예 | 5 (39·39) | `RegistrationIntegrationTest`, `PasswordChangeIntegrationTest` |
| `PASSWORD_RESET_TOKEN_INVALID` | 예 | 1 (11·11) | `PasswordResetIntegrationTest` |
| `CURRENT_PASSWORD_MISMATCH` | 예 | 1 (5·5) | `PasswordChangeIntegrationTest` |
| `AUTHENTICATION_REQUIRED` | 예 | 42 (860·860) | `SecurityChainTest`, `AttachmentAccessIntegrationTest` |
| `INVALID_CREDENTIALS` | 예 | 4 (36·36) | `LoginLogoutIntegrationTest`, `PasswordChangeIntegrationTest` |
| `ACCESS_DENIED` | 예 | 44 (810·810) | `MilestoneAccessIntegrationTest`, `Phase6AttachmentAccessSecurityTest` |
| `CSRF_INVALID` | 예 | 25 (198·198) | `SecurityChainTest`, `MilestoneAccessIntegrationTest` |
| `RESOURCE_NOT_FOUND` | 예 | 64 (986·986) | `ProjectAccessSecurityTest`, `MilestoneAccessIntegrationTest` |
| `METHOD_NOT_ALLOWED` | **아니오** | 5 (40·40) | `WorkspaceIntegrationTest`, `TaskAccessIntegrationTest` (실제 앱의 405 — `ProblemResponseTest` 의 405 는 테스트 지원 컨트롤러라 셈에 넣지 않는다) |
| `VERSION_CONFLICT` | 예 | 25 (202·202) | `CustomFieldDefinitionIntegrationTest`, `MilestoneIntegrationTest` |
| `EMAIL_ALREADY_REGISTERED` | 예 | 1 (10·10) | `RegistrationIntegrationTest` |
| `MEMBER_ALREADY_EXISTS` | 예 | 4 (35·35) | `ProjectMemberIntegrationTest`, `TeamIntegrationTest` |
| `DEPENDENCY_ALREADY_EXISTS` | 예 | 2 (17·17) | `TaskDependencyIntegrationTest`, `Phase5PathlessIdorSecurityTest` |
| `CUSTOM_FIELD_KEY_DUPLICATE` | 예 | 1 (12·12) | `CustomFieldDefinitionIntegrationTest` |
| `TASK_ALREADY_IN_MILESTONE` | 예 | 3 (21·21) | `MilestoneLinkConcurrencyIntegrationTest`, `Phase5PathlessIdorSecurityTest` |
| `PROJECT_ARCHIVED` | 예 | 22 (403·403) | `MilestoneIntegrationTest`, `ProjectIntegrationTest` |
| `TASK_ARCHIVED` | 예 | 21 (233·233) | `CommentArchivedTaskIntegrationTest`, `TaskDependencyIntegrationTest` |
| `PARENT_ARCHIVED` | 예 | 6 (105·105) | `TaskHierarchyIntegrationTest`, `CollaborationConstraintsTest` |
| `STATUS_ARCHIVED` | 예 | 5 (48·48) | `TaskActivityListIntegrationTest`, `WorkflowStatusWriteIntegrationTest` |
| `MILESTONE_ARCHIVED` | 예 | 3 (25·25) | `MilestoneTaskLinkIntegrationTest`, `MilestoneIntegrationTest` |
| `COMMENT_DELETED` | 예 | 12 (92·92) | `CommentThreadIntegrationTest`, `Phase6CommentAccessSecurityTest` |
| `PAYLOAD_TOO_LARGE` | 예 | 5 (41·41) | `AttachmentUploadLimitHttpIntegrationTest`, `AttachmentServiceTest` |
| `UNSUPPORTED_MEDIA_TYPE` | 예 | 7 (70·70) | `AttachmentUploadIntegrationTest`, `AttachmentUploadLimitHttpIntegrationTest` |
| `FILE_TYPE_NOT_ALLOWED` | 예 | 7 (72·72) | `Phase6UploadAttackSecurityTest`, `AttachmentUploadIntegrationTest` |
| `USER_NOT_REGISTERED` | 예 | 1 (11·11) | `WorkspaceMemberIntegrationTest` |
| `NOT_WORKSPACE_MEMBER` | 예 | 4 (201·201) | `ProjectMemberIntegrationTest`, `TeamIntegrationTest` |
| `LAST_OWNER_REQUIRED` | 예 | 4 (26·26) | `WorkspaceMemberRemovalIntegrationTest`, `LastOwnerConcurrencyIntegrationTest` |
| `PROJECT_OWNER_NOT_MANAGER` | 예 | 5 (165·165) | `ProjectMemberIntegrationTest`, `ProjectIntegrationTest` |
| `PERSONAL_WORKSPACE_RESTRICTED` | 예 | 4 (32·32) | `ProjectMemberIntegrationTest`, `WorkspaceMemberIntegrationTest` |
| `TEAM_NOT_IN_WORKSPACE` | 예 | 3 (157·157) | `ProjectIntegrationTest`, `ProjectAccessSecurityTest` |
| `LIMIT_EXCEEDED` | 예 | 21 (160·160) | `AttachmentLimitIntegrationTest`, `MilestoneLimitIntegrationTest` |
| `INVALID_STATUS` | 예 | 12 (194·194) | `WorkflowStatusArchiveIntegrationTest`, `StatusArchiveRaceIntegrationTest` |
| `INVALID_DEFAULT_STATUS` | 예 | 3 (27·27) | `WorkflowPoliciesTest`, `WorkflowStatusArchiveIntegrationTest` |
| `STATUS_REPLACEMENT_REQUIRED` | 예 | 1 (11·11) | `WorkflowStatusArchiveIntegrationTest` |
| `LAST_ACTIVE_STATUS` | 예 | 2 (17·17) | `WorkflowPoliciesTest`, `WorkflowStatusArchiveIntegrationTest` |
| `TRANSITION_NOT_ALLOWED` | 예 | 2 (17·17) | `TaskStatusChangeIntegrationTest`, `WorkflowTransitionIntegrationTest` |
| `INVALID_PARENT_TASK` | 예 | 4 (92·92) | `TaskHierarchyIntegrationTest`, `TaskAccessSecurityTest` |
| `ASSIGNEE_NOT_ALLOWED` | 예 | 4 (97·97) | `TaskAccessSecurityTest`, `TaskCreateIntegrationTest` |
| `PARTICIPANT_NOT_ALLOWED` | 예 | 3 (86·86) | `TaskAccessSecurityTest`, `TaskCreateIntegrationTest` |
| `INVALID_SCHEDULE` | 예 | 6 (68·68) | `ProjectIntegrationTest`, `ProjectDomainTest` |
| `DEPENDENCY_CYCLE` | 예 | 5 (34·34) | `TaskDependencyIntegrationTest`, `TaskDependencyGraphReadIntegrationTest` |
| `TASK_NOT_IN_PROJECT` | 예 | 4 (37·37) | `MilestoneTaskLinkIntegrationTest`, `Phase5PathlessIdorSecurityTest` |
| `CUSTOM_FIELD_NOT_IN_PROJECT` | 예 | 4 (108·108) | `CustomFieldValueIntegrationTest`, `TaskCreateIntegrationTest` |
| `CUSTOM_FIELD_TYPE_MISMATCH` | 예 | 3 (32·32) | `CustomFieldValueAttackSecurityTest`, `CustomFieldDefinitionIntegrationTest` |
| `CUSTOM_FIELD_OPTION_INVALID` | 예 | 3 (89·89) | `CustomFieldValueAttackSecurityTest`, `CustomFieldValueIntegrationTest` |
| `CUSTOM_FIELD_ARCHIVED` | 예 | 1 (12·12) | `CustomFieldDefinitionIntegrationTest` |
| `CUSTOM_FIELD_REQUIRED` | 예 | 4 (35·35) | `CustomFieldValueIntegrationTest`, `DomainExceptionTest` |
| `CUSTOM_FIELD_VALUE_INVALID` | 예 | 3 (89·89) | `CustomFieldValueAttackSecurityTest`, `CustomFieldValueIntegrationTest` |
| `INVALID_PARENT_COMMENT` | 예 | 7 (55·55) | `CommentBodyConcealmentIntegrationTest`, `CommentLockIntegrationTest` |
| `PREVIEW_NOT_SUPPORTED` | 예 | 5 (48·48) | `AttachmentUploadIntegrationTest`, `Phase6UploadAttackSecurityTest` |
| `RATE_LIMITED` | 예 | 7 (61·61) | `LoginLogoutIntegrationTest`, `PasswordResetIntegrationTest` |
| `INTERNAL_ERROR` | 예 | 9 (79·79) | `Phase6AttachmentAccessSecurityTest`, `PasswordResetIntegrationTest` |

**2026-11-10 관측 기록 (P-21 — P8-FIX-B4, base `babd737` + 테스트 지원 변경, §13.9 #9)** — 위 표 (계약에서 생성) 는 고치지 않았다. 아래는 실행 결과다.
- 실행: `cd apps/api && ./gradlew clean build` (worktree `jf/T-20261110-085758-7046` HEAD `7893e0b` — 리뷰 반영 뒤, 2026-11-10 10:54:35 ~ 10:57:46 KST, exit 0 — `build/test-results/test/*.xml` 240 묶음 · 2,242 테스트 · 실패 0 · 오류 0 · 건너뜀 0). 보고서 `apps/api/build/reports/contract/observed-error-codes.txt` (10:57 작성, sha1 `023505f`): "계약 ErrorCode 54개 중 통합 테스트 응답에서 관측 54개" — **미관측 0** (`## 아직 관측하지 않음 (0)`). 2026-11-08 기록의 미관측 `METHOD_NOT_ALLOWED` 가 관측됐다. (리뷰 전 첫 실행 09:56 ~ 10:00 — 239 묶음 · 2,240 테스트, 같은 54/54.)
- 바뀐 것 (2026-11-08 기록의 "보고서의 사각" — §13.9.1 T23-G08): `support.api.Client#performOutsideContract` 가 problem 응답을 `support.contract.ContractValidator#assertProblemConforms` 로 검증하고 (오퍼레이션이 없으니 계약 `Problem` 스키마 — `code` 는 `ErrorCode` enum — 와 본문 `status` = 응답 상태) 통과한 `code` 를 `ObservedErrorCodes.record` 로 모은다. 그래서 `WorkspaceIntegrationTest#deletingAWorkspaceIsNotAnOperation`·`TaskAccessIntegrationTest#tasksCannotBeDeleted`·`TeamIntegrationTest#teamsCannotBeDeleted` 의 실제 앱 405 가 보고서에 들어간다. 계약 `ErrorCode` 표의 HTTP 열과 응답 상태도 비교한다 (예: 400 + `METHOD_NOT_ALLOWED` 는 위반). 위반한 응답의 코드는 기록하지 않는다. 가드 (`7893e0b` 를 `git archive` 한 스크래치 사본 — 저장소 밖): 그 기록 줄을 빼고 `./gradlew test --tests WorkspaceIntegrationTest --tests TaskAccessIntegrationTest` → exit 0, 보고서 "관측 7개" · `METHOD_NOT_ALLOWED` 가 "아직 관측하지 않음" 에 다시 나온다 / 원복 (sha1 `c292e84` = HEAD) 뒤 같은 실행 → "관측 8개" · "관측함". 자기 검증 `contract.ResponseSchemaValidatorSelfTest#problemsOutsideTheContractAreCheckedAgainstTheProblemSchema` (위반 뒤 기록 안 됨 · 표 HTTP 비교 — 각 가드에서 이 테스트만 실패).
- 보고서 완결성 — 경로를 테스트 태스크마다 나눴다: `build.gradle` 이 `taskflow.contract.observed-error-codes-report` 를 넘긴다 — `test` → `build/reports/contract/observed-error-codes.txt` (게이트가 읽는 파일, 이름 그대로), `perfTest` → `build/reports/contract/observed-error-codes-perfTest.txt` (속성이 없으면 작업 디렉터리 기준 기본 경로 — `support.contract.ObservedErrorCodesTest`). 2026-11-08 기록의 "남은 경우" (`perfTest` 가 같은 경로를 덮어씀) 는 없다. 이번에는 `perfTest` 를 돌리지 않았고, 두 태스크의 값은 Gradle 설정을 출력해 확인했다 (스크래치 init 스크립트 — 저장소 밖).

## 부록 B. 변경 이력

| 날짜 | 변경 | 작성 |
|---|---|---|
| 2026-10-25 | 최초 작성 (P0-T06): 피라미드·환경·명명·TS 15 / E2E 13 (+ 스모크) 카탈로그·보안 매트릭스·계약·마이그레이션·ArchUnit·i18n·접근성·성능·단계별 게이트·결함 운영. 실행된 테스트 없음 | qa-engineer |
| 2026-10-25 | 요구사항 초안 (`requirements-v1.md`, 작성 중) 과 정렬: AC 잠정 매핑, 성능 기준을 NFR-121 ~ NFR-124 로 교체, NFR → 테스트 위치 표 추가 | qa-engineer |
| 2026-10-25 | **계약 (`contracts/openapi.yaml` 0.1.0-draft) 과 정렬**: 기대 오류 코드를 계약 `ErrorCode`·`FieldErrorCode` 이름·HTTP 상태와 정확히 일치시킴 (계약에 없는 가칭 코드 제거), 매트릭스를 계약 오퍼레이션 단위로 재구성 (M-01 ~ M-40, W-01 ~ W-15, N-01 ~ N-05), 보관 정책 표를 계약에서 생성하도록 변경, P-18 을 계약 보안 대안 기준으로 구체화, P-20·P-21 추가, 부록 A 를 "계약 코드 → 검증 위치" 로 교체, 계약 ↔ 요구사항 초안 불일치 21건 기록 (§16.2). 프런트 위치 규칙을 실제 구조 (`apps/web/tests/{app,api,i18n,forms}`, `e2e/smoke.spec.ts`) 에 맞춤 | qa-engineer |
| 2026-10-25 | **P0-T08-QA — P0-T07 일관성 검토·D-045 ~ D-049 반영**: 계약 0.1.0-draft (오퍼레이션 88·`ErrorCode` 54) 기준으로 옛 오류 코드 이름 8종 제거 (README §16 대응표, 문맥별 판단), 부록 A·§16.1·§16.2 를 현재 계약에서 다시 생성 (54종 전부 검증 위치), 상태 코드 정정 (비밀번호 3종·재설정 토큰 400, `FILE_TYPE_NOT_ALLOWED` 415, `CUSTOM_FIELD_ARCHIVED` 422, 비래스터 preview 422), 같은 상황의 정본 코드 (보관된 상태 지정 `INVALID_STATUS`, 삭제된 댓글 답글 `COMMENT_DELETED`, `LAST_ACTIVE_STATUS` 검사 순서, MANAGER 아닌 `ownerId`), 필드 오류 경로 `customFieldValues.<fieldKey>`, 권한 확정 (Task 보관 MEMBER 이상 — D-039, 마일스톤 생성·수정 MANAGER·다른 마일스톤 연결 409 — D-047), 소유권 이전 테스트, 구성원 제거 픽스처 (USER 필드 값·보관 Task, `cause = MEMBER_REMOVED`), `cause` NOT NULL 6종·설명 변경 값 null, `version` 필수 대상 확대 (D-041 C-01) 와 `VersionRequiredContractTest` 양방향, 참여자 상한 50, NUMBER 16자리·소수 10자리·DATETIME 소수 7자리 경계, `utf8mb4_nopad_bin`·끝 공백 사례, 레이트 리밋 키·한도 표 (D-047), 재설정 링크 fragment, 진행률 = 서버 `TaskCounts.progress` (프런트는 표시만), E2E 를 D-047 배치표대로 Phase 별 게이트에 배치, Phase 1 게이트를 `implementation-plan.md` §4 목록과 동일하게 (③·P-20 은 Phase 2), G-01 ~ G-03 적용·G-04 진행 중 반영, ArchUnit 은 ADR-002 AR-01 ~ AR-15 참조·`ArchitectureRulesTest`·보안 설정 위치 `identity.infrastructure.security`, AC 매핑 잠정 해제, P-01 ~ P-21 결정 상태, D-048 신규 항목 (댓글 본문 DB NULL, 로그아웃 무세션 204·토큰 없음 403, 응답 상한 `truncated`·2,000 초과 성능, 상태 보관 ↔ 지정 경쟁, 삭제된 댓글 204·첨부 404, 마일스톤 생성 `status` 없음, 빈 파일·파일명 정규화, 상한별 `LIMIT_EXCEEDED` — §6.10). **D-049 반영**: `CUSTOM_FIELD_ARCHIVED` 409 (보관된 필드 자신·옵션 수정·추가·보관 — 보관 필드 쓰기 표를 계약에서 생성)·보관된 필드에 값 422 `CUSTOM_FIELD_NOT_IN_PROJECT`, 상태 생성 `isDefault` + DONE/CANCELLED 400, 추가 상한 L-12 ~ L-14 (하위 Task 200 보관 포함·대댓글 500 삭제 포함·의존성 100), `reset:account` 비구별 R-11, 검사 순서 (경로 형식 404 → 본문 400) V-19, 원칙 예외 E-2·E-3, P1-T06 이 구현한 테스트 (`ContractSecurityCrossCheckTest`·`ProblemContractConformanceTest`·`FieldErrorCodesTest`·`TransactionIsolationTest`·`TestJvmDefaultTimeZoneTest`·`RequestValidationTest`·ArchUnit 19규칙) 를 "구현됨" 으로. 새 AC (AC-014 ~ 016·035·091·128·152·153·175·176·233·234) 연결. 질문 Q-18 ~ Q-22 (Q-19 ~ Q-22 는 같은 날 계약·D-049·AC 정정으로 해소, Q-18 열림). 이 작업에서 실행한 테스트 없음 (문서 갱신 — 검증 스크립트만 실행) | qa-engineer |
| 2026-10-31 | **D-060 반영 — 사용자 정의 필드 오류 위치 (`fieldErrors[].field`) 를 계약·D-050 에 맞춤**: TS-05 (해석되지 않는 필드의 `field` = `customFieldValues.<제출한 fieldId>` 를 단언·다른 프로젝트 `fieldKey` 비노출, 400 / 해석 뒤 422 / `CUSTOM_FIELD_REQUIRED` / 배열 경로 규칙 ① ~ ④), TS-13 (값 스키마 위반 400 = `fieldId` 경로), §13.5 프런트 RTL (`fieldKey`·`fieldId` 경로 모두 해당 입력, 배열 경로는 묶음 전체 오류), §16.1 Q-18 해소, §16.2 #24 를 D-060 규칙으로. 함께: Phase 3 에서 구현된 테스트 반영 — §4.1 테스트 지원에 `FailureTrigger`·`SqlStatementCounter`·`LockWaits` (예정 목록에서 구현된 `TestApi`·`SqlStatementCounter`·`FailureTriggers` 제거), §13.4 구성원 제거 원자성 `task.TaskAtomicityIntegrationTest` (6)·N+1 `shared.infrastructure.persistence.ListSqlStatementCountIntegrationTest` (6) 를 "구현됨" 으로 (P3-FIX-B2). 이 작업에서 실행한 테스트 없음 (문서 갱신) | product-analyst |
| 2026-10-31 | **P4-T06 — Phase 4 구현 반영 (D-059 ~ D-062)**: TS-04 의 예정 클래스를 실제 테스트로 바꿈 (`task.TaskCreateIntegrationTest`·`task.TaskUpdateIntegrationTest`·`security.TaskAccessSecurityTest`·`workflow.WorkflowStatusArchiveIntegrationTest`·`workflow.WorkflowTransitionIntegrationTest`·`security.WorkflowStatusAccessSecurityTest`·`workflow.StatusArchiveRaceIntegrationTest`·`migration.TaskConstraintsTest` — 없는 이름 `task.TaskStatusReferenceIntegrationTest`·`migration.TaskConstraintMigrationTest` 제거) 와 A-07 안쪽 방어선 메모 (D-061 — 배리어 경쟁으로는 안 보이고 결정적 테스트에서만), TS-09 알려진 차이 (문자열 `version` 강제 변환 — 결정 대기, P4-T05), §6.9 M-16 (전환 규칙) ~ M-19 구현됨 (`security.WorkflowStatusAccessSecurityTest`·`security.CustomFieldAccessSecurityTest`), §6.10 L-06·L-07·L-08 (옵션 추가 쪽) 구현됨. 테스트 소스를 열어 시나리오를 확인한 것만 "구현됨" 으로 적었다. 이 작업에서 실행한 테스트 없음 (문서 갱신 — Gradle 은 같은 트리의 E2E 빌드와 겹쳐 실행하지 않음) | solution-architect |
| 2026-11-01 | **P5-T05 — Phase 5 E2E**: E2E-07 (ko·en)·E2E-08 (ko, 브라우저 `Asia/Seoul` + `America/Los_Angeles`)·E2E-09 (ko) 신규, E2E-02 Phase 5 확장 (리스트 완료 필터·주소 유지), 누적 회귀 — §5.4 구현 메모 4개, §3.4 "Phase 5 반영" 메모 (preview 실행기 `npm run e2e:preview`·`E2E_STACK=e2e` 격리 확인, 드래그·키보드 헬퍼, 날짜 입력 Tab 정지, `locator.evaluate` 문자열 함정, 서버 `today` 기준 날짜, 보내기 전에 막는 거부의 단언 방식), 모드 표의 preview 행 (4175, 검증됨), §11 Phase 5 axe 적용 (새 화면 25검사 serious/critical 0, moderate 기록), §6.9 Phase 5 보안 클래스를 실제 이름으로 (`Phase5AccessMatrixSecurityTest` 외 4 — D-069), §13.6 명령의 `[미검증·P5]` 정리 (E2E·preview 검증됨, perfTest 는 P5-T07 몫으로 남김)·실행 결과 표. 실행: `npm run e2e` 연속 2회 각 25 통과·preview 25 통과 (재시도 0, teardown 0 in taskflow), 가드 7곳 빨강 확인 | qa-engineer |
| 2026-11-01 | **P5-T07 — 성능 태그 분리·`perfTest`·NFR-123 기록**: `build.gradle` — 테스트 태스크 공통 설정을 `tasks.withType(Test).configureEach` 로 옮기고 `test` 는 `excludeTags 'performance'`, 새 `perfTest` (`Test`, `includeTags 'performance'`, 기록 위치 시스템 속성, 매번 실행) — §3.1·§12·§15.1 P-14·§15.2 G-04 "적용됨". 성능 패키지 `com.taskflow.performance` (기반 `PerformanceTestBase` — RANDOM_PORT, 실제 로그인 `HttpBrowser`, SQL 시드 `PerformanceSeed`, 기록 `PerformanceReport`·`LoadAverage`·`PerformanceEnvironment`) + `BoardTimelinePerformanceTest` (NFR-123 판정 1 + 기록 4) + `DependencyAddPerformanceTest` (의존성 추가·문턱 모의 3) — §4.1·§16.4. §12 에 구현 방식·Phase 5 실행 결과 (환경·표·의존성·문턱 모의·권고·위험) 를, §13.6 에 명령 "검증됨"·판정 결과를 적음. 실행: `./gradlew clean build` 1,471 테스트 (변화 없음), `./gradlew perfTest` 연속 2회 + 최종 코드 확인 1회 각 8 통과 (판정 p95 board 28.7 / 33.2 / 34.4 · timeline 46.2 / 47.7 / 48.0 ms), 가드 1곳 (판정 기준 1 ms) 빨강 → 원복 | qa-engineer |
| 2026-11-02 | **P6-T05 — Phase 6 E2E**: E2E-10 신규 (ko — 세 사람·키보드 답글 K-5·마크업 텍스트·수정됨·PNG 미리보기 (프록시 경유 헤더)·한글 PDF 다운로드 바이트 일치·`.html`/`.svg` 415 안내·열람자 자기 댓글 첨부·API 강제 403·삭제 자리표시·활동 이력에 본문 없음), E2E-12 Phase 6 단계 (ko·en — 첨부 주소 직접 열기 404·없는 ID 와 같은 본문·PDF preview 도 404·로그아웃 401), 필수 13 밖 SCR-16 알림 흐름 (`e2e-notifications.spec.ts`). E2E 런처: 실행마다 임시 첨부 저장소 (`TASKFLOW_STORAGE_DIR`, 멈출 때 삭제 — D-076)·마감 알림 작업 끔 (D-074) 강제, teardown 이 행 ≤ 파일·작업 미실행을 확인 (§3.4 Phase 6 메모), `e2e-isolation.spec.ts` 저장소 삭제 가드. §5.2 TS-10·TS-11·TS-14, §6.9 의 Phase 6 클래스를 실제 이름으로 (`collaboration.CommentAccessIntegrationTest` — D-077, `attachment.*` — D-076, `notification.*`, `task.TaskActivityListIntegrationTest`), §4.2 E2E 파일 목록, U-06·Q-19 의 "`U+202E` (Cf) 는 지우지 않는다" 를 계약·D-050 대로 "서식 문자도 지운다" 로 정정 (D-076), §11 Phase 6 axe, §13.7 명령·실행 결과·DEF-20261102-01·가드 7곳. 실행: 기준선 24/25 (E2E-04 DEF-1), `npm run e2e` 2회 (as-is·최종) 각 28 중 25 통과·3 실패 = 전부 DEF-1 (flaky·skipped 0), teardown 0 in taskflow·첨부 7 행 = 7 파일·저장소 삭제. 연속 2회·preview 는 DEF-1 수정 뒤 게이트로 미룸 (Queen 지시) | qa-engineer |
| 2026-11-07 | **P7-T04 — Phase 7 E2E**: E2E-11 신규 (ko — 서버 `today` 를 한 번 읽어 시드·기대값·자정 가드, 빈 대시보드와 착지 요청 5개 (모두 200), 내 담당 타일 = API = 시드 (보관·완료·취소·비접근 제외), 지연·임박 표의 라벨 + 아이콘·지연 일수·순서, "내 담당만" (주소·`assigneeId`·새로고침·키보드로 끄기), 비접근·보관 프로젝트의 이름·제목이 문서 어디에도 없음, SCR-05 기본·완료/취소 포함, SCR-08 개요 탭 = `getProjectDashboard` = 시드), E2E-02 Phase 7 확장 (ko·en — `today + 3` 할 일이 내 업무·대시보드 마감 임박에), axe Phase 7 12검사 (§11), 누적 회귀 30 (기존 29 는 고칠 것 없이 통과 — 단언 완화 0), preview 1회, 실제 브라우저 대량 렌더 기록 `npm run e2e:render` (§13.8.1 — 보드 결함 후보 F-1), AC-267 공백 F-2, 가드 7곳. §3.4 "Phase 7 반영"·§4.2·§5.3·§5.4 구현 메모 2개·§11·§13.8 (+ §13.8.1) | qa-engineer |
| 2026-11-09 | **Phase 8 5차 (D-101)**: §3.4.1 compose 풀스택 신규 (P8-T15 — 프로필 `fullstack`·전용 DB `taskflow_fullstack`·verify-full DB TLS·신뢰 프록시 nginx /32·E2E opt-in·오염 0 증거·정리 `rm -v`·worktree 함정, Queen main 재실행 기록) · §13.9.1 판정 표·빈칸 T23-G01~G17, §16.1 Q-09·Q-10·Q-16 기록, §16.3 P-12 표, 부록 A P-21 관측 기록 (P8-T23) · Queen 정정: §7 P-21 위치 이름 (`support.contract.ObservedErrorCodes`), §16.1 Q-09 **해소**, §13.9.1 6행 상태 문구·근거 ③ 의 출처·3행 (풀스택 충족 — G05 해소)·15행 (불안정 1건 관찰 — E2E-04 axe), 부록 A `METHOD_NOT_ALLOWED` 대표 클래스 | devops-engineer · qa-engineer · Queen |
| 2026-11-10 | **Phase 8 6차 (D-102)**: §13.9.1 4행 갱신(운영 문서 P8-T17) | Queen |
| 2026-11-10 | **Phase 8 7차 (D-103)**: §5.3·§5.4·§13.9 (P8-T13 1단계 — en 전체·E2E-13·스모크 프로젝트 정의, 실행 기록 47/47), 부록 A 2026-11-10 P-21 기록 54/54 (P8-FIX-B4) · Queen: §13.9.1 5·14행 갱신, 빈칸 갱신 문단, §16.3 2026-11-10 P-12 재집계 기록 (리뷰 T13 R3) | qa-engineer · backend-engineer · Queen |
| 2026-11-13 | **Phase 8 8차 (D-104)**: §11 "Phase 8 점검 결과" 점검표·DEF 표, §13.9 실행 기록 (109 기대대로)·E2E-02 고부하 원인, §13.9.1 12행, §16.3 태그 기록 (P8-T12) · Queen: §13.9.1 13행 갱신 (P8-T16 1단계), 2026-11-13 빈칸 갱신 문단, **2026-11-10 빈칸 갱신 문단을 표 밖으로 옮김** (표 8행과 9행 사이에 있어 9 ~ 17행이 표로 보이지 않았다) | Queen |
| 2026-11-14 | **Phase 8 9차 (D-105)**: §11 DEF 표 — DEF-20261110-01·DEF-20261113-03·05 "해결"·점검표 칸, §13.9 실행 기록 (P8-FIX-F1), K-7 한 바퀴 · Queen: DEF-20261114-01 행 신규, 2026-11-14 문단 (긴 E2E `test.slow()` 규칙·재실행 기록) | frontend-engineer · Queen |
| 2026-11-23 | **D-121 색 스킴**: §5.3 E2E-14 (`e2e-14-theme.spec.ts`)·좁은 헤더 테스트, §11 두 색 스킴 (ko = 다크·en = 라이트, 두 스킴 대비 오라클), p8-keyboard K-1 탭 순서에 테마 단추, p8-viewports 헤더 대상 (576 px 미만 언어 선택 없음 + 테마 단추) | developer |
| 2026-11-24 | **D-122 브랜드 마크**: §5.3 E2E-14 에 마크 셋째 막대의 계산된 색 (`--tf-brand`) 단언, p8-keyboard K-1 인증 화면 Tab 순서 (언어 → 테마 → TaskFlow), E2E 수 143 그대로 · 단위: `tests/components/BrandMark.test.tsx`·`tests/app/auth-layout.test.tsx`·`tests/app/favicon.test.ts` 신규, `theme.test.tsx` 에 `--tf-brand`·로그인 배경 위 이름·태그라인 쌍 | developer |
| 2026-12-05 | **위키 W14 (AC-375~377)**: §5.3 E2E-15 행 (`e2e-15-wiki.spec.ts` — ko·en 각 2, E2E 수 143 → 147 (ko 73 + en 74 — 2026-12-06 `CI=1 npm run e2e` 147 통과)), §5.5 위키 AC → 테스트 위치·태그 표 (P-12 — 태그 없는 위키 AC 0; 새 태그 AC-353 `WikiContractPhaseTest`·AC-354 `WikiSchemaMigrationTest`·AC-355 `ArchitectureRulesTest` `@ArchTag`), E2E-15 상세 (Playwright Desktop Chrome 의 `navigator.platform` 맞춤 메모) · 단위: `tests/features/wiki/wiki-labels.test.ts` 신규 (label in name), `WikiTree.test.tsx` 트리 구조 단언 (treeitem = 행) | developer |
| 2026-12-06 | **WBS 카드 WBS-01 (문서만 — D-128~D-133)**: §5.3 E2E-16 행 (`e2e-16-wbs.spec.ts` — 계획, WBS-13 — E2E-15 는 위키), §5.6 WBS AC → 계획한 테스트 위치 표와 E2E-16 상세, §12 성능 목표 표에 WBS 계획 행 여섯 (5단계 2,000 보드·타임라인·트리 < 1,000 ms · `listTasks` < 500 ms · 20,000 전체 훑기 0 · 깊이 4 잎 일정 변경(응답 조립 포함) < 200 ms · 2,000 노드 보관·복원 기록 · 20,000 Task 프로젝트의 최상위 다시 매기기 기록 — NFR-236·237·238). 테스트 수는 그대로 | developer |
| 2026-12-06 | **WBS 카드 WBS-04 (D-128·D-131·D-133)**: §5.6 AC-380 행에 WBS-04 테스트 이름과 경우, §5.4 E2E-06 — 하위 업무 화면 단언은 그대로(WBS-09 전까지), "하위 업무의 자식" API 단언 422 `INVALID_PARENT_TASK` → 201(`parentTaskId`·뿌리부터 `ancestors`), API 재조회에 하위 업무의 `ancestors`·`subtaskCount`·`subtasks`. E2E 수는 그대로 | developer |
| 2026-12-06 | **WBS 카드 WBS-05 (D-130·D-131·D-133)**: §5.6 AC-381 행에 `TaskMoveIntegrationTest` 의 `moveTask` 경쟁, §12 성능 표의 최상위 다시 매기기 행에 `TaskMoveRenumberPerformanceTest` 와 첫 수치. 새 테스트 `TaskMoveIntegrationTest`(AC-380(b)(c)·AC-381(b)·쓰기 응답 사슬 문장 수 — WBS-04 리뷰 R2)·`HierarchyAccessMatrixSecurityTest`(AC-387 — 깨뜨린 가드로 실패 확인), `TaskHierarchyConcurrencyIntegrationTest` 의 다른 프로젝트 부모 시험에 `moveTask` 의 `parentTaskId`·`afterTaskId` 와 도는 동안 `LockWaits` 0(WBS-04 리뷰 R1). cycle 2(리뷰 R1~R4·R7): AC-381 행 — `TaskLockOrderIntegrationTest` 50회 경쟁에 `moveTask`(부모 바꾸기·다시 매기기 번갈아), AC-380 행 — 두 실패 트리 규칙 순서·자기 자신 부모 + 낡은 version·빠진 속성 `REQUIRED`, AC-388 행 — `writeResponsesReadOnlyTheParentChain`. E2E 수는 그대로 | developer |
| 2026-12-08 | **WBS 카드 WBS-13 (AC-391·AC-389 렌더 부분)**: §5.3 E2E-16 행 "있음" (`e2e-16-wbs.spec.ts` — ko·en 각 1) 과 E2E 수 147 → **151** (ko 75 + en 76 — K-9 2 + E2E-16 2, `npx playwright test --list`), §5.6 AC-391 행과 E2E-16 상세에 구현한 흐름, §11 K 표에 K-9 (리스트 트리 키 — `p8-keyboard.spec.ts`), §4.2·§13.8.1 대량 렌더 기록에 WBS 트리그리드 2,000 행·요약 간트 (기록 — 게이트 아님). 새 지원: `e2e/support/api.ts` 의 `getTaskTree`. 제품 수정 둘 (Queen 결정): F-a 리스트 트리 행 메뉴 `withInitialFocusPlaceholder={false}` (Shift+F10 이 첫 항목에서 열림 — `TaskTreeGrid.test.tsx`·E2E-16), F-b 표 행 마우스 올림 배경 `--tf-table-hover` (라이트 gray.0 — 링크 4.47 → 4.73, `theme.test.tsx`·E2E-16). 전체 E2E 는 팩토리 게이트가 한 번 돈다 (스위트 한도). 성능·시드 (AC-389·AC-388 계획 가드): §12 "WBS-13 실행 결과 (2026-12-08)" — 전체 `./gradlew perfTest` 1회 36/36 통과 (5단계 2,000 보드·타임라인·트리 p95 34.4·48.5·50.7 ms · `listTasks` 8.8 ms · 깊이 4 잎 일정 변경 10.6 ms · 2,000 노드 보관·복원 최대 121.2·147.3 ms · 최상위 다시 매기기 p95 37.3 ms, 계획 가드 `tasks` SELECT 55 전체 훑기 0). 대표 규모 시드에 다단계 계층 (`database/seed/` — 3단계 6·5단계 2 프로젝트, 요약 날짜 집계 D-129) 과 `representative-seed-check.sql` 계층 검사 (규칙 8개 위반 0 · 집계 어긋남 0행). 테스트: `RepresentativeScalePerformanceTest` 가 적재 직후 그 검사를 단언하고 WBS-07 의 보관·복원 맞추기를 뺌 (R6), `BoardTimelinePerformanceTest` 의 `rootTaskId` 단언을 필터 문장 (`AND t.archived_at IS NULL AND t.id IN (`) 으로 묶고 (없는 요청엔 없음) 트리 응답의 부모가 앞에 있음을 단언, `SubtreeCascadePerformanceTest` 시드 줄에 perf DB 에 남는 2,000 Task 메모 | developer |
| 2026-12-08 | **WBS 카드 WBS-14 (AC-392·AC-393(b) — 마무리)**: §5.6 "계획" 을 지우고 태그된 테스트 이름으로 (P-12 대조 — 태그 없는 WBS AC 0, 계획 이름과 다른 것 둘), AC-380 행에 자손 한도의 같은 뿌리 200·다른 뿌리 422 경우 (WBS-01 I1 — 부모 변경·이동·생성·순수 규칙 테스트 이름), AC-381·AC-387 행에 새 보안 클래스, AC-389·AC-392·AC-393 행 · §6.9 에 "WBS 계층 경로" 행 (`HierarchyAccessMatrixSecurityTest` + WBS-14 의 `ForeignHierarchyIdLockSecurityTest`·`HierarchyInputSecurityTest`·`HierarchyMoveRaceSecurityTest` — 8 테스트, 가드 GB1~GB8) · 깊이 1 잔재: §2.2 도메인 규칙 → 깊이 5 (D-128), §13.4 Phase 3 계획 문장에 "D-128 이 대신함", §5.4 E2E-06 의 옛 422 단언을 대신한 것으로 표시하고 WBS-09 화면 갱신을 적음 · §12 목표 표의 "(WBS — 계획)" 다섯 행 → "(WBS)" + 실측 위치. **수 (이 카드의 개발 실행 — 팩토리 게이트가 다시 잰다)**: 백엔드 `./gradlew test` **2785** (300 클래스 — WBS-13 의 2777 / 297 + 보안 3 클래스 8 테스트, 실패·오류·건너뜀 0, 2026-12-08 10:03 KST 끝 · 3분 56초) · 웹 `npm run test` **1807** (110 파일 — WBS-13 의 1798 + 9: `GanttRow.test.tsx` pointercancel 둘 (WBS-13 리뷰 R1 — `CANCEL_GRACE_MS`), `tree-moves.test.ts` 잘린 트리의 최상위 다섯, `TaskTreeGridEdit.test.tsx` 둘 (리뷰 R2)) · E2E **151** 그대로 (ko 75 + en 76 — e2e-16 은 주석만 바뀜) · perfTest **36** / 9 클래스 그대로 (WBS-13 실행) | developer |
| 2026-12-08 | **WBS 카드 WBS-15 (후속 카드 `T-20261208-162758-33a6` — WBS-14 리뷰 R1·R2·R3·R5·R6, WBS-13 리뷰 R4~R6, WBS-02 리뷰 R5, D-134 사용자 결정)**: §6.9 WBS 행의 잠금 대기 문구 (200 ms 표본 `LockWaits.maxUntilDone`·`@@innodb_lock_wait_timeout` > 15 초 단언 — R1), §8 에 `ParentFkConcurrencyTest` (옛 `DepthGuardConcurrencyTest` — 이름과 Javadoc 만)·새 `SeedHierarchyCheckSqlTest` (시드 검사 ② 아홉째 규칙이 실제로 세는지 — 가드 셋 빨강 확인)·Gradle 입력 함정 (`database/seed/*` 는 `test`·`perfTest` 입력이 아니다 → SQL 만 고친 뒤 `--rerun`), §12 시드 검사 규칙 8 → **9**·시드 모양 단언 (3단계 6·5단계 2), §5.6 AC-390 행 (잘린 트리의 고친 규칙 'truncatedTop'·간트 다른 포인터), 다시 매기기 표기 "최상위 18,000 묶음(17,999 행 다시 매기기)". **수 (이 카드의 개발 실행 — 팩토리 게이트가 다시 잰다)**: 백엔드 `./gradlew test --rerun` **2786** (301 클래스 — WBS-14 의 2785 / 300 + `SeedHierarchyCheckSqlTest` 1, 실패·오류·건너뜀 0, 2026-12-08 · 3분 58초) · 웹 `npm run test` **1822** (110 파일 — 1807 + 15: `GanttRow.test.tsx` +4 (다른 포인터의 pointerup·pointercancel 둘, 유예 중 언마운트, 잎 막대), `tree-moves.test.ts` +2, `TaskTreeGridEdit.test.tsx` +9) · E2E **151** 그대로 (`e2e-16-wbs`·`p8-keyboard` 만 다시 26/26 — ko+en, `apiRequestsInFlight` 를 `e2e/support/ui.ts` 로 옮긴 뒤; 잘린 트리 규칙을 고치기 전 1회 — 그 두 파일의 트리는 잘리지 않고 단언 문구도 그대로) · perfTest **36** / 9 클래스 그대로 (`RepresentativeScalePerformanceTest` 만 다시 15/15 — 9 규칙 모두 0·모양 단언 통과) | developer |
| 2026-12-08 | **WBS 카드 WBS-15 c2 (이 카드 리뷰 APPROVE 의 low — L3·L4)**: §8 Gradle 입력 — `database/seed/` 를 `test`·`perfTest` 입력으로 선언해 함정을 고침 (SQL 만 고친 실행이 다시 돈다 — 확인 기록), §8 `ParentFkConcurrencyTest` 가 세션 잠금 대기 상한을 풀에 돌려주기 전에 되돌림, §6.9 WBS 행의 시간 상한 단언은 세션·전역 값 둘 다. **수 (이 카드의 개발 실행 — 팩토리 게이트가 다시 잰다)**: 백엔드 `./gradlew cleanTest test --rerun` **2786** 그대로 (301 클래스, 실패·오류·건너뜀 0, 4분 3초) · 웹 `npm run test` **1822** 그대로 (110 파일 — L1 은 ko `truncatedTop` 문구와 그 정확한 글 단언·부정 단언 한 줄, 새 테스트 없음) · E2E **151** 그대로 (그 문구를 단언하는 spec 없음 — 마지막 전체 실행은 WBS-14 팩토리 게이트 151/151 5.0 분) | developer |
| 2026-12-11 | **README-01 (D-135 — 카드 `T-20261211-180353-0cca`)**: §3.4 에 README GIF 기록 `npm run readme:gifs` 한 줄 (게이트 아님 — `e2e:render` 와 같은 방식, `*.capture.ts` 라 기본 `npm run e2e` 151 밖), §4.2 표에 `e2e/readme/` (기록)·`tests/e2e-readme/` (인코더 단위 테스트) 행, 새 §13.8.2 (명령·게이트 아님·인코더 테스트와 부숴 보기·전체 실행 결과 GIF 14 개 5.68 MiB — 주기 2, 리뷰 R2·R4 반영). **수 (이 카드의 주기 2 개발 실행 — 팩토리 게이트가 다시 잰다)**: 웹 `npm run test` **1832** (111 파일 — 1822 + GIF 인코더 10) · E2E **151** 그대로 (`npx playwright test --list` "Total: 151 tests in 23 files" — 캡처 파일 0) · 백엔드 변경 없음 | developer |
| 2026-12-12 | **FU-01 (D-136 — 카드 `T-20261212-101134-4fd3`, README-01 후속)**: §3.4·§13.8.2 의 기본 E2E 수 (151 → 153), §4.2 `files.ts` 의 위키 붙여넣기 클립보드·장면 12 메모, §5.3 E2E-03 행 (ko·en, D-136 흐름) 과 수 문단, §5.4 E2E-03 의 새 브라우저 흐름·E2E-15 의 Excel 모양 (모든 칸 `<td>`) 붙여넣기와 머리 행 단언, §13.8.2 GIF 12 다시 (318,733 B·93 프레임, 다른 13 개 그대로, 합 5,940,370 B). 새·바뀐 단위 테스트: `tests/features/workspaces/current-workspace.test.tsx` 신규 6 (같은 탭에서 기억한 워크스페이스를 다시 그리기 없이 따름·내 것이 아닌 id·저장소 막힘·알림 규칙), `wiki-paste.test.ts` 새 describe "a new table gets a header row (D-136, FR-360)" 13 (TSV·Excel 모든 칸 `<td>`·병합 칸·Google Sheets·`<th>` 있는 표·편집기 자신의 복사·기존 표·머리 행 있는 기존 표 위 붙여넣기 (주기 2 — 리뷰 R4: 덮인 머리 칸은 붙인 보통 칸이 된다)·Mod+Shift+V·코드 블록·끌어 놓기·한도·되돌리기 한 번) 와 기존 TSV 기대값의 첫 행 `td` → `th`, `WikiEditorMarkdown.test.tsx` +1 (TSV 붙여넣기 뒤 평탄화 대화상자 없이 Markdown 보기), `schema-drift.test.ts` 의 TSV 칸 수 (tableHeader 3 + tableCell 9) 와 공유 픽스처 `pasted-excel-tsv` (문서화된 명령으로 다시 만듦). 부숴 보기 (§14.2): 구독 빼기 → AC-1 빨강 · 머리 행 만들기 빼기 → 15 빨강 · `data-pm-slice` 예외 빼기 → 1 · 선택 규칙 빼기 → 1, 되돌린 뒤 녹색. **수 (이 카드의 개발 실행 — 팩토리 게이트가 다시 잰다)**: 웹 `npm run test` **1852** (112 파일 — 1832 + 20) · E2E **153** (ko 76 + en 77 — `npx playwright test --list`; `e2e-03`·`e2e-15` 만 다시 10/10, ko+en) · 백엔드 `WikiSchemaFixtureRoundTripTest` 만 다시 12/0 (테스트 수 그대로) | developer |
| 2026-12-13 | **UX-01 (D-138 — 카드 `T-20261213-111850-8acf`, 위키 사용성)**: §5.3 E2E-15 행과 UX-01 문단 (E2E 153 → **155**, ko 77 + en 78), §5.5 E2E-15 의 새 테스트와 "위키 UX" AC-394~416 → 테스트 표, §3.4·§13.8.2 의 기본 E2E 수. INF-01 후속: §3.4.2 포트 예시를 중립 문구로 (F-INF01-2), E-20 에 Docker 데몬 요건 (메모리·스왑·CPU 상한 — F-INF01-8) 과 전체 실행 측정 (F-INF01-5) |
| 2026-12-18 | **FU-02 (D-139 — 카드 `T-20261218-191255-b74a`)**: E-20 의 ENOSPC 문장에 조건 (tmpfs 쓰임 + mysqld 작업 집합 < 메모리 상한 — INF-01 709 / 412 / ~297 / ~937 of 1024 MiB) 과 mysqld 몫 바닥값 256 MiB (F-INF01-7), §12 머리의 FU-02 메모 (컨테이너 상한·디스크·원격일 수 있는 Docker 호스트·load average 는 JVM 기계) 와 "FU-02 비교 실행" 기록 (1h 43m 33s, 36 중 34 통과·2 실패 — AC-389 깊이 4 잎 p95 339.96·NFR-122 `listProjects` p95 551.59, WBS-13 대 FU-02 의 AC-389 표 8 행, 호스트 변경 + 상한이 섞여 앱 퇴행 신호 아님, 기준값 그대로, 시드는 상한 안 — F-INF01-6), §5.3 E2E-15 행과 FU-02 문단 (E2E 159 → **161**, ko 80 + en 81), §5.5 E2E-15 의 열린 서랍 테스트와 AC-401 행, §3.4·§13.8.2 의 기본 E2E 수, §13.9 Firefox·WebKit 스모크 (`@cross-browser-smoke` — 첫 실행 6 통과, F-UX01-4). **수 (이 카드의 개발 실행 — 팩토리 게이트가 다시 잰다)**: 웹 `npm run test` **1930** (114 파일 — 1929 + `WikiTree.test.tsx` 의 이름 바꾸기 409 테스트 1; `wiki-markdown.test.ts` 는 `within(1000)` 대신 n 대 4n 복잡도 검사, 20 그대로 — F-UX01-1) · E2E **161** (`--list`) · 백엔드 대상 실행 `PerformanceEnvironmentTest` 4·`MariaDbTestContainerConventionsTest` 4 — 전체는 측정 **2797** (304 클래스, 실패 0 — 게이트 c1 의 전체 실행, JUnit XML 2026-12-18 23:34:47; 2793 + 4 — 카드 때의 계산을 측정으로 고쳐 적음, 리뷰 c2-R3·D-142) | developer · Queen |
| 2026-12-19 | **F-FU02-3 (D-142 — 카드 `T-20261219-080735-629e`)**: §5.4 E2E-04·E2E-06 의 선행 데이터·흐름을 테스트 넷씩으로 (뒤 테스트의 출발 상태는 API 헬퍼, 계정은 저마다의 요청 컨텍스트에서 동시 등록 — 60 s 예산·재시도 0 그대로, `test.slow` 없음, D-105 의 30 s 선) 과 구현 메모 "F-FU02-3 갱신". **수 (이 카드의 개발 실행 — 팩토리 게이트가 다시 잰다)**: E2E 목록 161 → **173** (ko 86 + en 87 — 두 spec 4 → 16) · 먼저 잰 vite 8.3.5 (`e05909d`) 대 8.4.4 (`bd2f003`) A/B — 순서 A B B A A B, 같은 jar, 조용한 조건 — 판정 `no-vite-effect` (중앙값 차 −0.3 ~ −1.0 s, `/api` 중앙값 115 → 126 ms) · 나눈 뒤 조용한 표적 실행 셋 16/16, 테스트마다 최대 16.1 s (나누기 전 28–37 s) · 웹 lint·typecheck 0. 같은 카드에서 FU-02 리뷰 c2-R3: 위 FU-02 행의 백엔드 수를 "측정" 으로. 리뷰 c1 뒤: E2E-06 ① 끝에 채우면 필수 필드 오류가 사라지는 단언 (R1 — §5.4 구현 메모), §3.4·§13.8.2 의 기본 E2E 누적 수에 173 (R2), 출발 상태 주석 (R3) — 조용한 표적 실행 한 번 16/16, 가장 긴 테스트 16.1 s, 목록 16·173 그대로 | developer |
| 2026-12-20 | **문서 정리 (카드 `T-20261219-215333-4449` — F-FU02-3 리뷰 c2-R1)**: §5.3 에 F-FU02-3 누적 수 문단 (161 → **173**, ko 86 + en 87), §5.3 표의 E2E-04·E2E-06 언어 열과 §16.3 의 E2E-04·E2E-06 행에 지금 수 (`npx playwright test --list` — 173 tests in 23 files, 두 spec 각 ko 4 · en 4, AC 태그 케이스 각 E8). §16.3 의 다른 행은 2026-11-08 기록이라 그대로 둔다. 테스트 코드 변경 없음 | developer |
| 2026-12-20 | **시스템 관리자 (D-147 — 카드 `T-20261220-083143-f26a`)**: §5.3 E2E-17 행과 수 문단 (E2E 173 → **177**, ko 88 + en 89), 새 시험 — 백엔드 클래스 일곱 35 (`SystemAdminEmailsTest` 6 · `SystemAdminPolicyTest` 7 · `SystemAdminConfigurationTest` 6 · `AdminProjectQueryServiceTest` 2 · `SystemAdminIntegrationTest` 5 · `AdminProjectIntegrationTest` 4 · `SystemAdminAreaSecurityTest` 5 — 관리 영역 404 가 쿼리 400 보다 먼저, 가드를 일부러 부수면 빨강), 웹 `tests/pages/admin/AdminPage.test.tsx` 8 (가드·메뉴 조건을 일부러 부수면 둘 빨강) 과 `page-widths.test.ts` 의 내용 화면 목록에 관리 화면 — 웹 `npm run test` 1986 → **1994** (116 → 117 파일, 이 카드의 개발 실행 — 게이트가 다시 잰다) · **사이클 3** (2026-12-21 — DEF-20261221-01, 게이트 c2 의 [ko] E2E-17 axe `label-content-name-mismatch`): ko `pagination.page` "{{page}} 페이지", 새 `tests/components/LabelledPagination.test.tsx` 7 (ko·en 쪽 버튼의 보이는 글자가 이름의 낱말 — NFKD + `Intl.Segmenter` 대용, 옛 문구로 되돌리면 3 빨강) — 웹 1994 → **2001** (117 → 118 파일); E2E 수 177 그대로 |
| 2026-12-21 | **첨부 한도 화면 (D-149 — 카드 `T-20261220-083143-bf74`)**: §5.3 E2E-18 행과 수 문단 (E2E 177 → **183**, ko 91 + en 92 — 25 files), 웹 단위 시험 2086 (120 파일 — 새 파일 `tests/features/attachments/limits.test.ts`·`tests/pages/workspaces/WorkspaceAttachmentLimits.test.tsx`, `AdminPage.test.tsx` 8 → 23; 사이클 2 +11). 부숴 보기 넷 (업로드 전 판정을 늘 허용 → 9 빨강, 관리자 PUT 의 값을 늘 `null` → 5 빨강; 사이클 2 — 워크스페이스 폼의 저장된 값 예외를 빼면 2 빨강, 업로드·삭제 뒤 한도 다시 읽기를 빼면 6 빨강). E2E-18 에 axe 둘 (업무의 보내기 전 거절·소유자의 422) 과 관리자 행의 정렬 접두사 `0 0 E2E-18 <언어>` (리뷰 B-B1·B-B2). |
