# TaskFlow 의사결정 로그 (Queen Decision Log)

> 이 문서는 **모든 작업자가 따르는 교차 결정의 정본**이다. ADR·ERD·OpenAPI·코드가 이 문서와 어긋나면
> 이 문서를 먼저 고치고(Queen 승인), 그다음 파생 문서를 고친다. 결정을 뒤집을 때는 지우지 말고
> `상태: Superseded by D-xxx` 로 남긴다 — 왜 그렇게 하지 않았는지가 사라지면 같은 제안이 다시 올라온다.
>
> 형식: `D-번호 · 제목 · 상태(Accepted/Proposed/Superseded) · 날짜` → 결정 → 근거 → 영향.

---

## 0. 환경 사실 (2026-10-25 실측)

| 항목 | 실측 값 | 결과 |
|---|---|---|
| 작업 디렉터리 | `/Volumes/myDisk/workspace/ai/claude/projects/TaskFlow` — 비어 있음, Git 아님 | 새 모노레포 생성 (D-001) |
| JDK | Temurin **17.0.19** 만 설치 (21 없음) | Gradle toolchain 으로 JDK 21 자동 프로비저닝 (D-002) |
| Gradle | 전역 9.7.1 | 래퍼 9.7.1 고정, 항상 `./gradlew` |
| Node / npm | v24.16.0 / 11.17.0 | npm 사용 (프롬프트의 `npm run *` 명령 기준) |
| Docker | Desktop 29.5.2, Compose v5.1.3, CPU 10, RAM 8GB | Testcontainers·Compose 사용 가능 |
| 점유 포트 | 8080(Docker: forge-frontend), 8081(java) | API 포트 8090 (D-003) |
| OS | macOS 26.6.2 arm64 | — |

---

## D-001 · 저장소와 Git 운용 · Accepted · 2026-10-25
- 빈 디렉터리이므로 프롬프트 §5 구조로 새 모노레포를 만든다. `git init -b main` (로컬 전용, 원격 없음).
- 커밋은 **검증을 통과한 단계 경계**에서만 한다 (Conventional Commits). push·릴리스·배포는 하지 않는다 (승인 필요).
- `git reset --hard`, 강제 체크아웃, 대량 삭제 금지. 병렬 작업자가 같은 파일을 만지지 않게 파일 소유권을 지정한다.

## D-002 · 버전 고정 (레지스트리 실측 2026-10-25) · Accepted
**백엔드** — Spring Boot BOM 이 관리하는 버전을 덮어쓰지 않는다(**예외 하나**: MariaDB Connector/J — 보안 권고, D-078·D-079).

| 구성요소 | 버전 | 비고 |
|---|---|---|
| Java | **21** (toolchain) | 로컬엔 17 만 있음 → `org.gradle.toolchains.foojay-resolver-convention` **1.0.0** 으로 Temurin 21 자동 다운로드 (무료·OSS) |
| Gradle wrapper | **9.7.1** | Boot 4.x 는 Gradle 8.14+/9.x 지원 |
| Spring Boot | **4.1.2** (최신 GA, 4.2.0 은 RC) | → Spring Framework 7.0.10, Security 7.1.2, Session 4.1.1 |
| Jackson | 3.1.7 (`tools.jackson.*`) | Boot 4 기본은 **Jackson 3**. 어노테이션은 `com.fasterxml.jackson.annotation` 그대로 |
| JUnit Jupiter | 6.0.3 | Boot 관리 |
| Mockito / AssertJ | 5.23.0 / 3.27.7 | Boot 관리 |
| Testcontainers | 2.0.5 (`testcontainers-mariadb`) | 2.x 는 패키지가 `org.testcontainers.mariadb.MariaDBContainer`. Docker 29 API 협상 문제는 2.0.2+ 에서 해결 — **실측으로 재확인** |
| Flyway | 12.4.0 (+ `flyway-mysql` — MariaDB 지원 모듈) | Boot 4 는 `spring-boot-starter-flyway` 가 있어야 자동 구성된다 |
| MariaDB Connector/J | **3.5.11** (2026-11-02 — BOM 의 3.5.10 을 덮어씀, D-078·D-079) | 3.5.10 의 OSV 권고 4건(GHSA-fhx5-2xqw-2cgm — 악성·중간자 서버의 LOCAL INFILE 등)이 3.5.11 에서 수정. `build.gradle` `ext['mariadb.version'] = '3.5.11'`(BOM 속성 `<mariadb.version>`) — Boot BOM 이 3.5.11 이상을 관리하게 되면 그 줄을 지운다(`LocalInfileRefusalIntegrationTest#theDriverInUseIsAtLeastTheFixedRelease` 가 지킨다). 4.x 는 Boot 관리 밖이라 쓰지 않는다(처음 비고) |
| ArchUnit | 1.5.1 (`archunit-junit5`) | 모듈·계층 규칙 강제 |
| MariaDB 서버 | **12.3** (Docker Hub `lts` 태그와 동일 digest) | Phase 1 에서 Flyway 호환 경고 확인. 문제 시 11.8 LTS 로 내리고 기록 |

**프런트엔드** — `package.json` 에 정확한 버전으로 고정(^ 없음), `package-lock.json` 커밋.

| 패키지 | 버전 | 비고 |
|---|---|---|
| react / react-dom | 19.3.1 | |
| typescript | **6.0.3** | ⚠️ 7.0.2 가 latest 지만 typescript-eslint 8.72 의 peer 가 `<6.1.0` → 7 사용 금지 |
| vite / @vitejs/plugin-react | 8.3.5 / 6.1.2 | |
| react-router | **8.5.0** | v8 = v7 의 future flag 제거판. `RouterProvider` 는 `react-router/dom`, 나머지는 `react-router`. `react-router-dom` 패키지 없음 |
| @tanstack/react-query (+devtools) | 5.104.5 | |
| react-hook-form / zod / @hookform/resolvers | 7.91.0 / 4.6.7 / 6.0.0 | |
| i18next / react-i18next | 26.5.10 / 17.1.8 | |
| @mantine/core·hooks·dates·notifications | 9.7.3 | peer React ^19.2 (D-004) |
| openapi-typescript / openapi-fetch | 7.13.0 / 0.17.0 | 계약 → 타입 생성 (D-028) |
| vitest / jsdom | 5.0.5 / 30.1.3 | |
| @testing-library/react·jest-dom·user-event | 16.3.3 / 7.0.1 / 14.6.8 | |
| @playwright/test | 1.64.1 | |
| eslint / @eslint/js | **9.39.5** | ⚠️ 10.x 는 eslint-plugin-jsx-a11y(peer ≤9) 미지원 → 9 고정 |
| typescript-eslint | 8.72.0 | |
| eslint-plugin-react-hooks / react-refresh / jsx-a11y | 7.1.1 / 0.5.7 / 6.10.2 | |
| dayjs | 1.11.23 | Mantine dates 의존 |
| 간트 렌더링 · 칸반 드래그 | **추가 패키지 없음** (자체 구현 — D-067) | P5-T00 스파이크(2026-11-01) 실측으로 결정. 검토 후 기각: `@svar-ui/react-gantt` 2.8.2, `frappe-gantt` 1.2.2, `@dnd-kit/react` 0.5.3, `@dnd-kit/core` 6.3.1 — 이유는 ADR-009 §4.2. 나중에 라이브러리를 들일 때도 레지스트리 실측 → 이 표에 정확한 버전 고정이 먼저 |

**프런트 버전 보정 (2026-10-25, P1-T03 통합 시 Queen 결정)**
- `@hookform/resolvers` **5.9.2**(표의 6.0.0 대신): 6.0.0(2026-10-19 출시)은 npm 11 에서 설치되지도 않는 선택 peer 끼리(`effect ^4` vs `@typeschema/main` 의 `effect ^3`) ERESOLVE 를 일으켜 `overrides` 2개가 필요했다. 5.9.2 는 `zod ^3.25 || ^4`, `react-hook-form ^7.55` peer 로 override 없이 설치되고 테스트 통과(실측).
- `openapi-typescript` 7.13.0 의 peer `typescript ^5.x` ↔ TS 6.0.3 충돌 → `overrides: { "openapi-typescript": { "typescript": "$typescript" } }` 유지. TS 6 에서 생성·타입 검사 정상(실측). 새 버전이 TS 6 을 peer 로 받으면 override 제거.
- `@testing-library/dom` 10.4.2 추가(RTL 16·jest-dom 7 의 peer).
- `engines.node` = `^22.22.0 || ^24.0.0 || >=26.0.0` (React Router 8 최소 22.22 ∩ Vitest 5 지원 범위 — Node 25 제외).

## D-003 · 포트 · Accepted
| 서비스 | 포트 | 설정 키 |
|---|---|---|
| API (Spring Boot) | **8090** | `SERVER_PORT` |
| Web dev (Vite) | 5173 | — (`/api` 를 8090 으로 프록시) |
| MariaDB (compose) | 호스트 3306 → 컨테이너 3306 | `TASKFLOW_DB_PORT` |
| Mailpit (개발용 SMTP 캡처) | SMTP 1025 / UI 8025 | `TASKFLOW_MAIL_*` |
| Web (compose 풀스택, nginx) | 8088 | — |

## D-004 · UI 라이브러리: Mantine 9 · Accepted
- **선택**: Mantine 9.7.3 (`core`, `hooks`, `dates`, `notifications`). MIT, WAI-ARIA 준수 컴포넌트(Modal 초점 가두기, Combobox, Menu, DatePicker), TypeScript 우선, React 19.2+ 지원.
- **대안**: shadcn/ui(Radix + Tailwind v4) — 접근성 좋지만 날짜/콤보박스/멀티셀렉트를 별도 조립해야 하고 tailwind-merge 커스텀 클래스 함정(Forge 경험)이 있다. MUI — 무겁고 디자인 언어가 강하다. React Aria Components — 접근성 최상이나 스타일을 전부 직접 만들어야 한다.
- **원칙**: 색만으로 상태를 구분하지 않는다(아이콘·텍스트 병기), 키보드로 모든 핵심 동작 가능, 포커스 링 유지.

## D-005 · 영속성 접근: Spring JDBC (`JdbcClient`) · Accepted
- JPA 를 쓰지 않는다. 각 모듈의 `infrastructure.persistence` 가 `JdbcClient` 로 SQL 을 직접 쓰고 도메인 객체로 매핑한다.
- **근거**: ① 도메인 계층이 JPA Entity 에 의존하지 않게 하려면 JPA 는 Entity+도메인 이중 모델이 된다 ② 동일 프로젝트 무결성을 **복합 FK** 로 거는 스키마(D-019)와 대시보드 집계는 SQL 이 직접적이다 ③ 낙관적 잠금을 명시적 `WHERE version = ?` 로 제어한다 ④ N+1·지연 로딩·OSIV 같은 숨은 쿼리가 없다.
- **비용**: 매핑 보일러플레이트 → 모듈별 RowMapper, 공용 헬퍼(UUID/시간 변환)는 `shared.infrastructure` 에 둔다.
- 스키마는 **Flyway 가 유일한 소유자**. 애플리케이션은 DDL 을 만들지 않는다.

## D-006 · 식별자 · Accepted
- 모든 엔티티 ID 는 UUID. 애플리케이션이 **UUIDv7**(시간 정렬) 을 생성한다(`shared.domain` 의 생성기, 테스트 가능하도록 주입).
- MariaDB 컬럼 타입은 **네이티브 `UUID`** (MariaDB 10.7+; 16바이트 저장, 문자열로 표시). `BINARY(16)` 대신 이것을 쓰는 이유: MariaDB 에는 MySQL 의 `BIN_TO_UUID()` 가 없어 수동 조회·디버깅이 고통스럽다. Connector/J 는 `getObject(col, UUID.class)` 로 매핑 — Phase 1 에서 왕복 테스트로 검증.
- API 에서는 소문자 하이픈 UUID 문자열. **UUID 는 접근 제어가 아니다** — 모든 요청에서 권한을 검사한다(D-013).

## D-007 · 시간 · Accepted
- 타임스탬프 컬럼은 `DATETIME(6)` 에 **UTC** 로 저장. Java 는 `Instant`. 날짜 전용 일정은 `DATE` / `LocalDate`.
- JVM·JDBC 세션 시간대 차이로 값이 밀리지 않게: 앱은 UTC 를 명시적으로 다루고, JDBC 세션 `time_zone='+00:00'`, 테스트 JVM `-Duser.timezone=UTC` 가 아니어도 통과해야 한다 → **왕복 테스트로 검증**(이 Mac 의 JVM 기본 시간대는 Asia/Seoul).
- API: 날짜 `YYYY-MM-DD`, 타임스탬프 ISO-8601 UTC `2026-10-25T08:00:00Z`.
- "오늘"(지연·마감 임박 판정)은 **사용자 시간대**(`users.time_zone`, IANA, 기본 `Asia/Seoul`) 기준. 서버는 `Clock` 을 주입받아 테스트에서 고정한다.

## D-008 · 명명 규칙 · Accepted
- DB: snake_case, 복수형 테이블명, PK `id`, FK `<단수>_id`, 인덱스 `ix_<table>__<cols>`, 유니크 `uq_<table>__<cols>`, FK 제약 `fk_<table>__<ref>`, CHECK `ck_<table>__<rule>`.
- API: 경로는 kebab-case 복수 명사(`/custom-fields`), JSON 필드는 camelCase, enum 값은 UPPER_SNAKE 문자열.
- Java: `com.taskflow.<module>.<layer>...` (D-029). 프런트: 기능 폴더 `src/features/<feature>/`.

## D-009 · 동시 수정 충돌 (낙관적 잠금) · Accepted
- 수정 가능한 주요 엔티티(workspaces, projects, tasks, workflow_statuses, custom_field_definitions, custom_field_options, milestones, task_comments)는 `version BIGINT NOT NULL DEFAULT 0`.
- 응답 표현에 `version` 을 포함한다. **기존 리소스를 바꾸는 모든 요청**(PATCH, 상태 변경, 일정 변경, 참여자 교체, 보관/복원)은 본문에 `version` 을 **필수**로 보낸다.
- 서버: `UPDATE ... SET ..., version = version + 1 WHERE id = ? AND version = ?` → 0행이면 재조회해서 존재하면 **409 `VERSION_CONFLICT`**(problem 확장 필드 `currentVersion`), 없으면 404. **최신 데이터를 조용히 덮어쓰지 않는다.**
- 프런트: 409 수신 시 최신 데이터를 다시 받아 충돌 안내(내 변경 다시 적용 / 버리기)를 보여 준다.
- 대안 `If-Match`+ETag 는 TanStack Query 가 헤더를 별도로 보관해야 해 채택하지 않음 (ADR-011 에 기록).

## D-010 · 오류 응답 · Accepted
- RFC 9457 `application/problem+json`. 필드: `type`, `title`, `status`, `detail`, `instance` + 확장 `code`(안정적인 UPPER_SNAKE), `fieldErrors`(`[{field, code, message}]`), `traceId`.
- `type` = `urn:taskflow:problem:<code 를 소문자 kebab>` (예: `urn:taskflow:problem:version-conflict`).
- 스택 트레이스·예외 메시지·SQL 을 노출하지 않는다. 500 은 `INTERNAL_ERROR` + `traceId` 만.
- **404 vs 403**: 읽을 권한이 없는 리소스(다른 워크스페이스, 비구성원)는 존재를 숨기기 위해 **404 `RESOURCE_NOT_FOUND`**. 읽을 수는 있지만 해당 동작 권한이 없으면 **403 `ACCESS_DENIED`**.
- 오류 코드 목록의 정본은 `contracts/openapi.yaml` 의 `ErrorCode` enum. 백엔드 enum 과 프런트 메시지 매핑이 이것과 일치해야 한다(테스트로 강제, D-028).

## D-011 · 페이지네이션·정렬·필터 · Accepted
- 쿼리: `page`(0부터, 기본 0), `size`(기본 20, 최대 100), `sort`(반복 가능 `field,asc|desc`, 엔드포인트별 **허용 목록**).
- 응답: `{ "items": [...], "page": 0, "size": 20, "totalElements": 0, "totalPages": 0 }`.
- 보드·타임라인처럼 구조화된 응답은 페이지 대신 **응답 상한**(예: 프로젝트당 활성 Task 2,000 — 넘으면 `truncated`, 데이터 상한 아님 — D-048·D-049)을 둔다.

## D-012 · 인증·세션 · Accepted
- **서버 세션 쿠키**: Spring Session **JDBC**(MariaDB, 테이블은 Flyway 가 생성 — Spring Session 의 자동 스키마 초기화 끔). 비밀번호 재설정 시 해당 사용자의 **모든 세션 무효화**가 가능해야 해서 인메모리 세션 대신 채택.
- 쿠키 `TASKFLOW_SESSION`: `HttpOnly`, `SameSite=Lax`, 운영 `Secure`(`TASKFLOW_COOKIE_SECURE=true`), 유휴 만료 60분(설정 가능).
- **CSRF**: Spring Security CSRF 활성. `CookieCsrfTokenRepository`(쿠키 `XSRF-TOKEN`, 헤더 `X-XSRF-TOKEN`) + SPA 용 요청 핸들러. `GET /api/v1/auth/csrf` 가 토큰을 돌려주고 쿠키를 심는다. GET/HEAD/OPTIONS 외 **모든** 요청(로그인·회원가입·로그아웃 포함)에 토큰 필수. SameSite 에만 기대지 않는다(같은 호스트 다른 포트는 같은 사이트 — vault 교훈).
- 로그인(`POST /auth/login`, JSON) 성공 시 **세션 ID 교체**(고정 공격 방지) + CSRF 토큰 교체 → 클라이언트는 로그인/로그아웃 후 `/auth/csrf` 를 다시 받는다.
- 로그인 실패는 계정 존재 여부를 드러내지 않는 401 `INVALID_CREDENTIALS`.
- **남용 방지**: 로그인·회원가입·재설정 요청에 IP·계정 키 기준 고정 창 제한 → 429 `RATE_LIMITED` + `Retry-After`. MVP 는 단일 인스턴스 인메모리 구현(다중 인스턴스는 공유 저장소 필요 — ADR-005 에 한계 명시). ⚠️ 실패 기록을 DB 에 쓴다면 예외 롤백에 휩쓸리지 않게 트랜잭션을 분리한다(Forge 교훈).
- **비밀번호**: `DelegatingPasswordEncoder` 기본 `{bcrypt}`(strength 12). 길이 8~64자 **그리고** UTF-8 72바이트 이하(BCrypt 한계), 이메일과 동일 금지.
- **재설정**: 요청은 항상 202(계정 열거 방지). 토큰 256비트 난수(URL-safe), DB 에는 SHA-256 해시만, 유효 30분, 1회용. 확정 시 새 비밀번호 저장 + 모든 세션 무효화 + 감사 로그. 메일은 `EmailSender` 포트(개발: Mailpit SMTP, 테스트: 가짜 구현). 토큰·링크는 **로그에 남기지 않는다**.
- **회원가입**: 이메일 정규화(소문자·trim) 후 유니크. 가입 시 PERSONAL 워크스페이스 + 기본 프로젝트(“내 할 일”/“My Tasks”) + 기본 상태 4종 생성, 세션 생성(자동 로그인). 중복 이메일은 409 `EMAIL_ALREADY_REGISTERED`(가입 단계의 열거 가능성은 레이트 리밋으로 완화 — ADR-005 에 트레이드오프 기록).
- CORS: 기본 비활성(개발은 Vite 프록시로 동일 오리진). 프런트는 **상대 경로 `/api/v1`** 만 쓴다 — 절대 URL 금지.
- **D-012a (2026-10-25 추가) — CSRF 토큰은 헤더로만 받는다.** Spring 기본 요청 핸들러는 토큰을 헤더 **또는 `_csrf` 파라미터**에서 읽는다. 쿠키 이중 제출 방식에서 같은 사이트(같은 호스트의 다른 포트·형제 서브도메인)가 `XSRF-TOKEN` 쿠키를 심으면(cookie tossing), 사전 요청(preflight) 없이 보낼 수 있는 폼/multipart POST 에 `_csrf` 필드를 넣어 검사를 통과시킬 수 있다(특히 첨부 업로드). → 토큰은 **`X-XSRF-TOKEN` 헤더에서만** 읽고(파라미터 무시), CORS 는 계속 끈다. 다른 오리진은 사용자 정의 헤더를 붙이려면 CORS 승인이 필요하므로 막힌다. 부정 테스트: 쿠키와 같은 값을 `_csrf` 폼 필드로 보낸 POST 는 403 `CSRF_INVALID`. 세션 쿠키 심기(계정 혼동) 방어(같은 이름 쿠키 중복 감지·정리)는 Phase 8 보안 강화 항목.

## D-013 · 권한 모델 · Accepted
- 워크스페이스 역할: `OWNER`, `ADMIN`, `MEMBER`. PERSONAL 워크스페이스는 소유자 1인만(구성원 추가 불가, 삭제 불가). TEAM 워크스페이스는 생성자가 OWNER, OWNER 는 최소 1명 유지.
- 프로젝트 역할: `MANAGER`(설정·구성원·워크플로·사용자 정의 필드·보관 관리), `MEMBER`(Task 생성·수정, 댓글), `VIEWER`(읽기 + 댓글).
- **유효 프로젝트 권한** = `project_members` 의 역할, 또는 워크스페이스 `OWNER`/`ADMIN` 이면 암묵적 `MANAGER`. 워크스페이스 `MEMBER` 라도 프로젝트 구성원이 아니면 접근 불가(404).
- 팀(`teams`)은 MVP 에서 **조직·그룹핑 단위**이며 그 자체로 접근 권한을 주지 않는다(팀 구성원을 프로젝트에 일괄 추가하는 편의 기능은 가능).
- Task·댓글·첨부·사용자 정의 필드 값의 권한은 소속 프로젝트 권한을 상속한다. 댓글 수정은 작성자만, 삭제는 작성자 또는 MANAGER.
- 모든 검사는 서버 **application 계층**에서 수행(프런트의 숨김은 편의일 뿐). 목록 조회는 접근 가능한 프로젝트로 SQL 에서 먼저 제한한다(대시보드 포함).

## D-014 · 개인 Todo = 개인 워크스페이스의 Task · Accepted
- 별도 Todo 테이블을 만들지 않는다. 개인 Todo 는 PERSONAL 워크스페이스 프로젝트의 Task 다. "내 업무"는 접근 가능한 모든 프로젝트에서 나에게 배정된 Task 를 모은 뷰다.

## D-015 · 워크플로 상태 · Accepted
- `workflow_statuses`: `category` ∈ {`NOT_STARTED`,`IN_PROGRESS`,`DONE`,`CANCELLED`}(안정 코드), `name_ko`·`name_en`(둘 다 NOT NULL, 공백 불가 — UI 는 한쪽만 입력하면 다른 쪽에 복사해 제안), `position`, `color`(선택), `is_default`, `archived_at`, `version`.
- 프로젝트당 기본 상태 정확히 1개(활성, 카테고리 NOT_STARTED 또는 IN_PROGRESS). 활성 상태 최소 1개 유지.
- 기본 시드: 할 일/To Do(NOT_STARTED, 기본) · 진행 중/In Progress · 완료/Done(DONE) · 취소/Cancelled(CANCELLED).
- **상태 이름 ≠ 완료 여부**: 완료 판정은 카테고리만 본다. `DONE` = 완료, `CANCELLED` = 종료됐지만 완료 아님. 진행률 = DONE ÷ (전체 − CANCELLED). 지연·마감 임박은 DONE·CANCELLED 제외.
- Task 에 `completed_at` 유지: DONE 카테고리로 들어가면 설정, 나오면 해제.
- 전환 규칙: `project_settings.enforce_transitions`=false(기본)면 모든 전환 허용, true 면 `workflow_transitions` 에 있는 전환만 허용(422 `TRANSITION_NOT_ALLOWED`).
- Task 가 남아 있는 상태를 보관하려면 대체 상태를 지정해 Task 를 옮긴다(활동 이력 기록).

## D-016 · 우선순위 · Accepted
- `NONE`(기본), `LOW`, `MEDIUM`, `HIGH`, `URGENT`. `VARCHAR` + CHECK. 정렬은 이 순서의 랭크.

## D-017 · Task 계층 · Accepted
- `parent_task_id` 는 같은 프로젝트(복합 FK). **깊이 1**: 하위 Task 는 하위 Task 를 가질 수 없고, 부모가 하위 Task 일 수 없다. 자기 자신을 부모로 지정 불가.

## D-018 · 보관(Archive) 정책 · Accepted
- 삭제보다 보관. Task: `archived_at`, `archived_by`, `archived_via_parent`(BOOLEAN).
- 보관된 Task 는 리스트·보드·타임라인·대시보드·집계에서 **기본 제외**(`archived=true` 필터로 조회 가능).
- 보관된 Task 는 **읽기 전용**: 수정·상태/일정 변경·참여자·사용자 정의 필드 값·의존성·마일스톤 연결·댓글·첨부 쓰기는 409 `TASK_ARCHIVED`.
- 부모 보관 → 보관되지 않은 하위 Task 를 함께 보관하고 `archived_via_parent=true`. 부모 복원 → `archived_via_parent=true` 인 하위 Task 를 함께 복원. 부모가 보관 상태일 때 하위 Task 단독 복원은 409 `PARENT_ARCHIVED`. 보관된 부모 아래 새 하위 Task 생성 불가.
- 프로젝트 보관(`projects.archived_at`): 읽기 전용, 기본 목록·대시보드에서 제외. 워크스페이스 보관은 ~~P1~~ → **P2(범위 밖), D-018a 로 대체**.

## D-019 · 동일 프로젝트 무결성은 DB 가 강제한다 (복합 FK) · Accepted
"외래 키와 유니크 제약조건을 적극적으로 활용한다" + 데이터 무결성 최우선. 애플리케이션 검증(친절한 오류)과 **DB 제약(최후 방어선)** 을 둘 다 둔다.
- `tasks (id, project_id)`, `workflow_statuses (id, project_id)`, `custom_field_definitions (id, project_id[, field_type])`, `custom_field_options (id, field_id)`, `task_comments (id, task_id)`, `project_members (project_id, user_id)`, `workspace_members (workspace_id, user_id)` 에 복합 UNIQUE 키.
- 예: `tasks(status_id, project_id) → workflow_statuses(id, project_id)`, `tasks(parent_task_id, project_id) → tasks(id, project_id)`, `tasks(project_id, assignee_id) → project_members(project_id, user_id)`, `task_participants(project_id, user_id) → project_members`, `project_members(workspace_id, user_id) → workspace_members`, 사용자 정의 필드 값 테이블은 `(task_id, project_id)`·`(field_id, project_id, field_type)` 로 Task·필드가 같은 프로젝트이고 **타입이 일치**함을 보장(`field_type` 컬럼 + CHECK 고정값).
- 그 결과 구성원을 제거하려면 먼저 배정 해제·참여 제거가 필요하다 → 애플리케이션이 같은 트랜잭션에서 처리하고 활동 이력에 남긴다(D-019a).
- **D-019a**: 프로젝트 구성원 제거 = 그 사람의 담당 Task 배정 해제 + 참여 행 삭제 + 멤버십 삭제(한 트랜잭션, 활동 기록). 명시적 MANAGER 는 최소 1명 유지. 워크스페이스 구성원 제거는 그 워크스페이스 모든 프로젝트에서 위 절차를 먼저 수행.

## D-020 · 주 담당자와 참여자 · Accepted
- 주 담당자 `assignee_id` 1명(NULL 허용). 프로젝트 구성원이어야 하고(복합 FK) 역할이 `MANAGER`/`MEMBER` 여야 한다(VIEWER 불가 — 애플리케이션 검사, 422 `ASSIGNEE_NOT_ALLOWED`).
- 참여자 `task_participants(task_id, project_id, user_id)`, PK `(task_id, user_id)` 로 중복 불가. 프로젝트 구성원이어야 함(역할 무관). **참여자 등록은 어떤 접근 권한도 부여하지 않는다.**
- 담당자와 참여자의 중복은 허용(별개 개념, 담당자는 자동으로 참여자가 되지 않음). 요청 목록 안의 중복 ID 는 400.
- `PUT /tasks/{id}/participants` 는 전체 교체(멱등).

## D-021 · 사용자 정의 필드 · Accepted
- 프로젝트별 정의: `field_key`(불변, `^[a-z][a-z0-9_]{1,49}$`, 프로젝트 안에서 보관 포함 유니크), `name`, `field_type`(불변), `required`, `position`, `settings`(JSON — 타입별 검증된 설정만), `archived_at`, `version`. 프로젝트당 최대 50개.
- 유형: `TEXT`(≤5,000자), `NUMBER`(DECIMAL(38,9) 범위, JSON number), `DATE`, `DATETIME`(UTC), `BOOLEAN`, `SINGLE_SELECT`, `MULTI_SELECT`(≤50개), `USER`(단일 사용자, 프로젝트 구성원).
- **타입 변경 금지**(값 손상 방지) — 바꾸려면 보관 후 새 필드. 삭제 대신 보관: 값은 보존, 폼에서 숨김, 필수 해제 취급, 새 값 쓰기 불가.
- 옵션(`custom_field_options`): 라벨·색·순서·보관. 쓰기 시 활성 옵션만 허용, 보관된 옵션은 기존 값 표시용으로 유지. (D-062 로 정밀화: 그 Task 가 **이미 가진** 보관 옵션은 다시 보내도 된다 — 보관 옵션을 새로 지정하는 것만 422.)
- 저장: 타입별 값 테이블(프롬프트 §6) — 단일 JSON 컬럼 방식 금지.
- **필수 검증**: Task 생성 시, 그리고 사용자 정의 필드 값을 제출하는 수정 시 "제출 후 상태"에 활성 필수 필드가 모두 있어야 한다(422 `CUSTOM_FIELD_REQUIRED`). 필드 값을 건드리지 않는 수정(제목 등)은 막지 않는다 — 필드가 나중에 필수가 된 기존 Task 때문에 무관한 수정이 막히지 않게.
- 오류 코드: `CUSTOM_FIELD_NOT_IN_PROJECT`, `CUSTOM_FIELD_TYPE_MISMATCH`, `CUSTOM_FIELD_OPTION_INVALID`, `CUSTOM_FIELD_ARCHIVED`, `CUSTOM_FIELD_REQUIRED`.

## D-022 · 의존성과 간트 · Accepted
- Finish-to-Start 만(MVP), 같은 프로젝트만, 자기 참조·중복 금지(UNIQUE), **순환 금지** — 의존성 변경은 프로젝트 행을 `SELECT ... FOR UPDATE` 로 잠근 뒤 그래프 탐색(동시 삽입 A→B, B→A 경쟁 방지). 422 `DEPENDENCY_CYCLE`.
- 일정 검증: `start_date ≤ due_date`(422 `INVALID_SCHEDULE`). 의존 관계와 날짜가 어긋나는 것(후행이 선행 마감 전에 시작)은 **막지 않고** 타임라인 응답에 경고로 표시(자동 일정 조정 없음).
- 간트 UI 구현 방식은 Phase 5 에서 결정(ADR-009 에 후보·기준 기록).

## D-023 · 마일스톤 · Accepted
- `milestones`(이름, 설명, `due_date`, `status` OPEN/COMPLETED, `version`, `archived_at`), `milestone_tasks(milestone_id, task_id, project_id)` 같은 프로젝트 복합 FK, Task 당 마일스톤 최대 1개(`UNIQUE(task_id)`).

## D-024 · 댓글 · Accepted
- `task_comments`: 최상위 댓글 + **한 단계** 대댓글. 부모 댓글은 같은 Task(복합 FK)이고 그 자신이 최상위여야 한다(애플리케이션 검사 + 테스트).
- 본문은 일반 텍스트(≤10,000자), 프런트는 HTML 로 렌더링하지 않는다(XSS 방지). 삭제는 소프트 삭제(`deleted_at`, 본문 비노출, 대댓글 유지). 수정 시 `edited_at`.

## D-025 · 첨부 파일 · Accepted
- 메타데이터(`attachments`)와 바이너리 분리. `FileStorage` 포트, 개발은 로컬 파일시스템(`TASKFLOW_STORAGE_DIR`, 웹 루트 밖), 저장 키는 서버가 만든 UUID 경로 — **사용자 파일명은 경로에 쓰지 않는다**(경로 탐색 방지).
- 업로드·미리보기·다운로드 모두 소속 Task 의 프로젝트 권한 검사. 댓글 첨부는 `(comment_id, task_id)` 복합 FK 로 같은 Task 보장.
- 크기: 파일 20MB(설정), multipart 요청 상한은 그보다 크게(봉투 오버헤드 — 같으면 경계 파일이 이유 없이 413).
- 형식: **바이트 기반 판별**(클라이언트 Content-Type 불신). 허용: PNG·JPEG·GIF·WebP·PDF·TXT·CSV·DOCX·XLSX·PPTX·ZIP. 차단: 실행 파일·스크립트·HTML·SVG 등. 미리보기(inline)는 래스터 이미지만, `X-Content-Type-Options: nosniff` + 응답 CSP `sandbox; default-src 'none'`. 다운로드는 `Content-Disposition: attachment; filename*=UTF-8''…`.
- 이미지 디코드 폭탄 방지(헤더로 크기 확인 후 상한) 검토, 운영 악성 파일 검사(ClamAV 등)는 문서화(ADR-008).
- 삭제는 소프트 삭제(메타데이터 `deleted_at`), ~~물리 정리는 P2~~ → **정정(D-078·D-079)**: 그 트랜잭션이 커밋된 뒤 바이너리를 지운다(첨부 삭제·댓글 삭제 연쇄 모두, 롤백이면 남김), **남은 고아 파일 정리만 P2**.

## D-026 · 알림 · Accepted
- `notifications(recipient_id, type, actor_id, project_id, task_id, comment_id, dedupe_key, created_at, read_at)`, **`UNIQUE(recipient_id, dedupe_key)`** 로 중복 생성 방지.
- 유형(MVP~P1): `TASK_ASSIGNED`, `TASK_COMMENTED`, `COMMENT_REPLIED`, `TASK_DUE_SOON`, `TASK_OVERDUE`. 자기 행동으로는 자기에게 알리지 않는다.
- 생성: 원 변경과 **같은 트랜잭션**의 이벤트 리스너(원 변경과 알림이 함께 커밋/롤백). 마감 임박·지연은 `@Scheduled` 작업 + dedupe 키(`due_soon:<taskId>:<dueDate>`)로 멱등.
- 전달: 폴링(TanStack Query `refetchInterval` 60초) — WebSocket 은 P2 (ADR-006).

## D-027 · 활동 이력과 감사 로그 · Accepted
- `task_activities`: Task 화면에 보이는 변경 이력(필드, 이전/이후 값 JSON, 행위자, 시각). 같은 트랜잭션에서 기록.
- `audit_logs`: 보안·관리 이벤트(로그인 성공/실패, 비밀번호 재설정, 역할·구성원 변경, 보관, 필드 보관, 첨부 삭제). 추가 전용. **비밀번호·토큰·세션 ID·재설정 링크는 어떤 로그에도 남기지 않는다.**

## D-028 · API 계약과 드리프트 방어 · Accepted
- **계약 우선**: `contracts/openapi.yaml`(OpenAPI **3.1**)이 정본. nullable 은 `type: [string, "null"]`. 응답 필드는 "항상 존재 + nullable" 원칙(필드 누락 대신 `null`) — Zod `.optional()` 이 `null` 을 거부하는 함정(PlacePick 교훈)을 피한다.
- 프런트 타입은 `openapi-typescript` 로 **생성**(손으로 쓰지 않음), 호출은 `openapi-fetch`. 생성물은 커밋하지 않고 `gen:api` 를 dev/build/typecheck/test 전에 자동 실행.
- 백엔드 게이트(테스트로 강제): ① 구현된 모든 엔드포인트(메서드+경로)가 계약에 있다 ② 계약에서 `x-taskflow-status: implemented` 인 오퍼레이션은 실제로 매핑돼 있다(`planned` 는 미구현으로 보고) ③ 통합 테스트 응답이 계약 스키마에 맞는다(가능한 도구를 Phase 1 에서 검증) ④ 백엔드 오류 코드 enum = 계약 `ErrorCode` enum.
- 프런트 게이트: 오류 코드 → i18n 메시지 매핑이 `Record<ErrorCode, …>` 로 **소진 검사**(코드가 추가되면 tsc 가 실패).
- 계약 변경은 Queen 승인 → 계약 → 백엔드 → 프런트 → 테스트 순으로 함께 갱신.

## D-029 · 모듈과 계층 규칙 (ArchUnit 으로 강제) · Accepted
- 모듈(최상위 패키지): `shared`, `identity`, `workspace`, `team`, `project`, `workflow`, `customfield`, `task`, `milestone`, `collaboration`, `attachment`, `notification`, `dashboard`.
- 모듈 안 계층: `domain`(순수 Java — Spring·JDBC·Jakarta Servlet·웹 DTO 의존 금지) → `application`(유스케이스·포트; `@Service`/`@Transactional` 허용) → `infrastructure`(JDBC 어댑터·파일·메일) / `presentation.rest`(컨트롤러·요청/응답 DTO).
- 허용 의존: presentation → application → domain, infrastructure → application(포트) + domain. application 은 presentation·infrastructure 를 모른다.
- **모듈 간 의존은 상대 모듈의 `application` 공개 API(+ `domain` 의 값 타입)만**. 다른 모듈의 infrastructure·presentation 참조 금지. 모듈 간 순환 금지.
- 권한 검사는 `project.application` 의 접근 서비스(예: `ProjectAccessService.requireRole(userId, projectId, role)`)와 `workspace.application` 의 접근 서비스로 일원화.
- 의미 없는 인터페이스 금지: 구현이 하나뿐이고 경계가 아닌 곳에 인터페이스를 만들지 않는다. 포트는 **경계**(영속성·파일·메일·시계·현재 사용자)에만.

## D-030 · 테스트 기준 · Accepted
- 백엔드 통합 테스트는 **Testcontainers MariaDB 싱글턴 컨테이너** 베이스 클래스(클래스마다 컨테이너를 띄우면 Spring 컨텍스트 캐시와 어긋난다 — Forge 교훈). H2 금지.
- MockMvc 응답 본문은 `getContentAsString(StandardCharsets.UTF_8)` (기본 ISO-8859-1 → 한글 이중 인코딩 — Forge 교훈).
- 보안 테스트는 부정 테스트 필수(다른 워크스페이스 ID 로 읽기/쓰기 → 404). 새 보안 테스트는 **가드를 일부러 부숴 빨간불을 확인**한 뒤 원복한다.
- 프런트: i18n ko/en 키 집합 일치 테스트, 오류 코드 매핑 소진 검사, 컴포넌트 테스트(RTL), E2E(Playwright, 실제 백엔드+DB).
- 실행하지 않은 테스트를 통과로 보고하지 않는다. 실패는 원인·재현·수정 결과를 `current-status.md` 에 기록.

## D-031 · 레이트 리밋 구현 · Accepted
- 단일 인스턴스 인메모리 고정 창 카운터(시계 주입, 테스트 가능). 키: `login:ip:<ip>`, `login:account:<email>`, `reset:ip`, `reset:account`, `register:ip`. 한도는 설정값. 다중 인스턴스 확장 시 공유 저장소 필요(ADR-005).

## D-032 · 백그라운드 작업 · Accepted
- Spring `@Scheduled`(마감 임박·지연 알림). 단일 인스턴스 가정, 멱등성은 dedupe UNIQUE 로 보장. 다중 인스턴스 시 ShedLock 등 도입(ADR-012).

## D-033 · 로깅·헬스 체크 · Accepted
- 요청마다 `traceId`(수신 헤더 신뢰하지 않고 생성) → MDC 와 problem 응답에 포함. 민감정보(비밀번호·토큰·세션·쿠키·재설정 링크·파일 내용) 로그 금지.
- Actuator 는 `health`(liveness/readiness, DB 포함)와 `info` 만 노출.

## D-034 · 문서 작성 원칙 · Accepted
- 한국어로 쓰고 식별자·코드는 영어. 각 단계에서 필요한 문서를 쓰고 구현과 동기화한다(한꺼번에 형식적으로 만들지 않는다).
- 구현되지 않은 것을 구현된 것처럼 쓰지 않는다. README 의 명령은 실제로 실행해 본 것만.

## D-035 · 문자셋·콜레이션 · Accepted
- 서버·데이터베이스 기본: `utf8mb4` + **`utf8mb4_uca1400_ai_ci`**(MariaDB 11.4+ 기본, UCA 14 — 한글 정렬 포함). 테이블은 마이그레이션에서 문자셋·콜레이션을 명시한다.
- 정확히 일치해야 하는 식별 문자열(정규화된 이메일, `field_key`, 저장 키, dedupe 키, 토큰 해시, enum 코드 등)은 ~~`utf8mb4_bin`~~ **`utf8mb4_nopad_bin`**(D-041 P-08 — `utf8mb4_bin` 은 끝 공백을 무시) — 대소문자·악센트·끝 공백 차이로 서로 다른 값이 같은 값으로 취급되지 않게.
- compose 의 MariaDB 설정과 Testcontainers 컨테이너 설정이 같은 값을 쓴다.

## D-036 · 환경 변수 이름과 개발 기본값 · Accepted
백엔드(`application.yml`)·compose·`.env.example` 이 같은 이름을 쓴다. 개발 기본값은 **로컬 전용**이며 운영(`prod` 프로필)은 기본값 없이 필수 주입.

| 변수 | 개발 기본값 | 사용처 |
|---|---|---|
| `SERVER_PORT` | `8090` | api |
| `TASKFLOW_DB_HOST` / `TASKFLOW_DB_PORT` / `TASKFLOW_DB_NAME` | `localhost` / `3306` / `taskflow` | api, compose |
| `TASKFLOW_DB_USERNAME` / `TASKFLOW_DB_PASSWORD` | `taskflow` / `taskflow-dev-password` | api, compose |
| `TASKFLOW_DB_ROOT_PASSWORD` | `taskflow-dev-root` | compose 전용 |
| `TASKFLOW_COOKIE_SECURE` | `false` (운영 `true`) | api |
| `TASKFLOW_SESSION_TIMEOUT` | `60m` | api |
| `TASKFLOW_APP_BASE_URL` | `http://localhost:5173` | api (재설정 링크) |
| `TASKFLOW_MAIL_HOST` / `TASKFLOW_MAIL_PORT` / `TASKFLOW_MAIL_FROM` | `localhost` / `1025` / `no-reply@taskflow.local` | api |
| `TASKFLOW_STORAGE_DIR` | `./data/attachments` | api |
| `TASKFLOW_ATTACHMENT_MAX_FILE_SIZE` | `20MB` | api |
| `TASKFLOW_DB_SSL_MODE` / `TASKFLOW_DB_SSL_CA` | 없음 — **prod 전용 필수**(개발·테스트 URL 은 TLS 옵션 없음). 운영 값 `verify-full` / DB 서버 인증서를 발급한 CA 의 PEM 파일 경로 | api (prod — P8-T04, D-096) |
| `TASKFLOW_TRUSTED_PROXIES` | 없음 — **prod 전용 필수**(개발은 직접 접속이라 쓰지 않는다). 운영 값 = nginx 컨테이너의 `/32`(또는 고정 서브넷) CIDR 목록 — `server.tomcat.remoteip.internal-proxies`, 이 대역에서 온 연결만 `X-Forwarded-For` 를 믿는다. API 포트는 게시하지 않는다 | api (prod — P8-T25, D-099) |

- 보정(P1-T04): `TASKFLOW_MAIL_PORT` 는 compose 도 Mailpit SMTP 호스트 포트로 쓴다(api 와 어긋나지 않게).
- 보정(P8-T04 — D-096): prod JDBC URL 에 `sslMode=${TASKFLOW_DB_SSL_MODE}&serverSslCert=${TASKFLOW_DB_SSL_CA}&fallbackToSystemTrustStore=false`. 두 변수는 기본값 없이 `ProductionSettingsInitializer.REQUIRED_IN_PRODUCTION` 에 있다 — 없거나 **비어 있어도** 기동 거부(Connector/J 3.5.11 은 빈 `sslMode=` 를 옵션 없음 = 평문으로 본다). 허용 값 범위는 D-097(Proposed).
- 추가 예정: 운영 SMTP 인증(`TASKFLOW_MAIL_USERNAME`, `TASKFLOW_MAIL_PASSWORD`, `TASKFLOW_MAIL_STARTTLS`) — Phase 6(메일 사용 기능) 전에 확정.
- ⚠ `.env.example` 은 사용자 전역 Claude Code 설정의 `Read(.env.*)` 거부 규칙에 걸려 에이전트가 쓸 수 없다. 완성본은 Queen 스크래치에 있고 사용자가 복사한다(우회하지 않는다).

## D-104 · Phase 8 8차(P8-T12·P8-T16 1단계·P8-FIX-B6) 결과와 확정한 것 · Accepted · 2026-11-13
- **실행**: 사용자 승인 "네. 8차 작업 진행해주세요."(2026-11-10 — 8차 = T12 ∥ T16 1단계 ∥ FIX-B6, 7차 보고의 제안 그대로. "주간 사용량이 차면 나중에 이어서 재개할 수 있게 기억" 요청 포함 — 팩토리 메모리 `taskflow-phase8-resume`). 팩토리 task — P8-T12 = `T-20261110-192245-a08e`, P8-T16 1단계 = `T-20261110-192245-ec2d`, P8-FIX-B6 = `T-20261110-192245-3461`. 셋 다 simple, base main `1b17f0b`. **2026-11-10 ~20:30 KST 주간 사용량 한도로 세 작업자가 함께 멈춤 → 2026-11-13 17:35 사용자 "다시 작업 재개해줘." 로 재개** — 진행 메모·커밋 상태에서 새 작업자 + 인계(끝난 덩어리는 다시 하지 않음). 게이트 8/8 PASSED(E2E — FIX-B6·T16 47/47, T12 109 — 기대 실패 8 포함) → COMPLETED → main cherry-pick 12 커밋(모두 사람 승인 — D-094 기본값 B). 재시도 2건: T16(cycle 1 리뷰는 APPROVE 였으나 R1 medium 을 Queen 이 되돌림), T12(리뷰 R1 medium). 작업자 턴 한도: T12 developer 80 두 번(SendMessage 재개·새 작업자 인계), FIX-B6 reviewer 40 한 번(확인한 것으로 보고).
- **P8-FIX-B6**(main `93f9c2c`·`736589c`·`76103bc`): ① prod 는 `server.tomcat.remoteip.trusted-proxies` 가 **있기만 해도(빈 값 포함 — `environment.containsProperty`) 기동 거부**(`ProductionSettingsInitializer.TRUSTED_PROXIES_PROPERTY` — 값 검사보다 설정 자체 거부를 고름, 오류에 값을 내보내지 않음) → FIX-B5 R1 medium 해소. 리뷰어가 실제 Boot 4.1.2 jar 로 바인딩 철자 14가지(속성·환경 변수·옛 철자·소문자 꼴)를 시험 — 모두 거부. ② `SecurityConfiguration.SECURITY_HEADER_WRITER` 상수(public)를 `WebFilterConfiguration` 의 `@Qualifier` 가 씀(문자열 한정자 제거 — R3, `shared` → `identity.infrastructure` 의존은 Javadoc 에 드러냄) ③ `ProductionProfileTestsAreProtectedTest` 가 `setAdditionalProfiles(…)` 와 상수로 이어 붙인 프로필 속성도 잡는다(R4) ④ 옛 version 보관 테스트의 성공 대조군 — T1·S1 의 `ARCHIVED` 활동 1개씩, 원인 `USER`·`PARENT_ARCHIVED`(C2-R1) ⑤ `ContractValidator.codeStatuses()`(읽기 전용) + 자기 검증 — 계약·백엔드 `ErrorCode` 마다 HTTP 상태가 파싱되고 백엔드와 같은지(C2-R2). 가드 항목마다(작업자 — 대상 테스트만 빨강, sha1 원복). 작업자 clean build 2,256(2,252 + 4), P-21 54/54. 리뷰 APPROVE(medium 1·low 3·info 2): **R2 medium(기존 결함 — 카드 밖): prod 가 `server.forward-headers-strategy=framework` 덮기(예: 환경 변수 `SERVER_FORWARDHEADERSSTRATEGY=framework`)를 거부하지 않는다 — Boot 4.1.2 는 그때 Spring `ForwardedHeaderFilter` 로 아무 클라이언트의 `X-Forwarded-For`·`Forwarded` 를 받는다**(D-099 기록·ADR-005 가 금지한 경로, 이번 리뷰에서 재시험하지 않음) · R1 low(옛 환경 변수 철자·소문자 꼴의 테스트 없음 — 리뷰어 프로브로는 거부) · R3 low(상수 인라인 때문에 `shared` → `identity.infrastructure` 소스 import 를 ArchUnit 이 못 본다 — 목록을 테스트로 고정) · R4 low(프로필 속성 이름을 상수로 넘기는 꼴은 스캔 밖 — 한계 미기록) → **P8-FIX-B7** · R5 info(커밋 `e14cced` 본문이 제목 줄에 붙음 — amend 하지 않음) · R6 info(테스트 단계 산출물은 assemble 만 — 테스트 증거는 작업자 clean build·게이트·Queen 재실행).
- **P8-T16 1단계**(main `db85adf`·`8ab2bcb`·`63c776b`): `.github/workflows/ci.yml` api 잡에 **Java 의존성 취약점 점검** — 도구 = **OSV-Scanner v2.7.1**(Apache-2.0, 계정·키 없음, 이미지 `ghcr.io/google/osv-scanner:v2.7.1@sha256:a70ffffc2bfd33482953e5d6b64c6fcdb30239717a07b0f0d3ab2859ce3e4cde` — 이미지 안 바이너리가 릴리스 SHA256SUMS(amd64·arm64)와 같음, Queen 이 다이제스트 재확인). 도구 기준은 Queen 이 미리 승인(무료·OSI 라이선스·계정/키 없음·정확한 버전·다이제스트/SHA 고정·공식 출처). 실행 때만 켜는 인라인 Gradle 잠금 init 스크립트(잠금 파일은 `$RUNNER_TEMP/java-deps` — `build.gradle` 불변, 저장소에 쓰지 않음, 중첩 빌드 `gradle.parent != null` 이면 실패). 정책: **차단 등급 = CRITICAL·HIGH·UNKNOWN**(GHSA 등급과 CVSS 중 높은 것) · 전체 구성 단계 = 경고만 · **런타임 단계(`runtimeClasspath`·`productionRuntimeClasspath` 잠금 줄) = 실패** · osv 종료 ≥ 2 · 출력 모양이 다름 · 수가 숫자가 아님 · rc 1 인데 분류된 행 0 → 실패(판정할 수 없으면 통과시키지 않음), 묶이지 않은 취약점은 UNKNOWN. 예외 = `[[IgnoredVulns]]` 에 `id`·`effectiveUntil`·`reason = "D-…"`(awk 형식 검사 — 다른 표 거부), 결정 기록 뒤에만. 액션 메이저 버전 2026-11-10 재확인 — 더 새 메이저 없음, 고정 그대로. actionlint `rhysd/actionlint:1.7.12 -no-color` 0. 리뷰 2회 — cycle 1 APPROVE 였으나 **R1 medium(런타임 게이트가 점검이 끝났다는 증거를 요구하지 않아 빈 출력·예상 밖 출력에서 통과 — fail-open, 재현됨)** 을 Queen 이 이 카드 자체의 보안 검사 결함으로 보고 되돌림(`task fail --stage CODE_REVIEW`) + R2(중첩 빌드)·R3(`productionRuntimeClasspath` — Boot 4.1.2 는 `runtimeClasspath` 에서 개발 전용을 뺀 것을 싣는다는 javap·bootJar 근거로 "더 넓게 막는 쪽" 으로 수락)·R4(예외 만료·결정 참조 강제) → cycle 2(`da53c6d` → main `63c776b`) → APPROVE(low 1·info 4): C2-R1 low(osv 가 rc 0 에 `{"results":[]}` 처럼 취약점 없는 JSON 을 내면 통과 — 진짜 깨끗한 결과와 구분하지 못함; 런타임 좌표 ≥ 1 검사는 있음) · C2-R2(목록 단계가 실패하면 런타임 단계 주석이 "exit 127" — 그래도 실패) · C2-R4(`effectiveUntil` 상한 없음) · C2-R5(러너 awk = mawk 미시험) → **P8-T16 2단계 입력**. **GitHub 원격 실행은 push 가 필요해 미실행**(익명 ghcr pull·api.osv.dev 접근·amd64 이미지·러너 bash 5.2 — 첫 원격 실행 때 확인, R6).
- **P8-T12**(main `dc0600a`·`bf6e650`·`e571e6f`·`c745b4e`·`195c5a2`·`a8752dd`): 새 spec 4개 + `e2e/support/screens.ts` — `p8-screens`(20 — 17개 화면 × 데이터·로딩·빈·서버 오류·권한 없음·없는 ID 상태에 axe + 영어 크롬 한글 검사(Mantine Modal 포털·Alert/토스트·빈 상태 설명까지 — T13 R1), 오류 상태는 `page.route` 스텁 + 헤더 `x-e2e-stub`(5xx 는 그 헤더 + `watch.allowApiError` 일 때만), 로딩은 주 조회를 잡아 둔 동안(`holdRequests`)) · `p8-viewports`(16 — 1024×768·360×740 핵심 기능, 페이지·main 가로 스크롤 없음(안쪽 스크롤은 보드 열·간트·`Table.ScrollContainer` 만), NFR-065 긴 영어, 터치 44px, 태블릿 내비, 간트 탭, 200% 확대) · `p8-keyboard`(20 — K-1~K-8 마우스 없이) · `p8-wave7`(6 — 계정 시간대 ≠ 브라우저 시간대의 댓글 시각(T13 R5), AC-144 `completedAt`·AC-243·AC-244 E2E 절(T13 R4)), E2E-13 한글 검사 확대·전환 직후 검사(T13 R2)·`@TS-15`, FE `ProjectDetailPage.test.tsx` 제목 두 줄 AC-243(태그 줄만). testing-strategy §11 "Phase 8 점검 결과"(17 화면 × ko/en × 상태 점검표 + DEF 표)·§13.9 실행 기록·§13.9.1 12행·§16.3. **결함 처리(Queen 결정)**: axe 결함은 `checkScreen(page, screen, knownDefects)` 원장(규칙 ID + 노드 target 정확 일치 — 그 결함이 사라지면 "고쳐졌나?" 로 빨강), 동작 결함은 맞는 단언 + **그 단언 바로 앞의** `test.fail()` + 주석 `{type:'DEF'}` — skip·fixme·only·retries 없음, `apps/web/src` 변경 없음. **DEF 6건(모두 열림)**: DEF-20261110-01(SCR-08 워크플로 탭 en — axe `label-content-name-mismatch` serious, "Make default") · DEF-20261113-01(360×740 주요 터치 대상 16 중 16 이 44×44 미만 — NFR-104 P0, Mantine 기본 크기) · DEF-20261113-02(1024px 에서 사이드 내비가 접히지 않음 — NFR-102 P0, `AppLayout` 이 `sm` 768 아래에서만 접음) · DEF-20261113-03(SCR-08 개요 "담당자별" 표가 1024·360 에서 키보드로 스크롤 안 됨 — axe `scrollable-region-focusable` serious, WCAG 2.1.1) · DEF-20261113-04(360 터치에서 간트 막대 탭 → 날짜 대화상자가 열렸다 바로 닫힘 — NFR-103) · DEF-20261113-05(라우트가 바뀌어도 포커스가 h1 로 가지 않음 — NFR-083 P0). E2E-02 고부하 시간 초과(T13 R6)는 원인 확인 — 지연 로딩 라우트라 화면 모듈이 도착한 뒤 주소가 바뀌고 load 77 에서 Vite 첫 변환이 5 s 를 넘었다(경쟁 아님, 시간 제한은 늘리지 않음 — §13.9). 작업자 가드 2(한글 검사를 ko 에 → 20 빨강, scrollWidth 상한 −1 → 11 빨강, 원복). 전체 **109 테스트(ko 54 + en 55)** — 통과 101 + 기대 실패 8(DEF 4건 × 2 언어), 258~312 s(게이트 제한 900 s 안). 리뷰 2회 — cycle 1 REQUEST_CHANGES(**R1 medium: `test.fail()` 이 DEF 테스트 4개의 첫 줄이라 준비·이동·자동 감시 실패까지 "기대 실패" 로 숨는다** · R2 axe "other" 집계가 사본을 객체로 비교 · R3 안쪽 스크롤 면제가 아무 가로 스크롤 조상 · R4 K-7 "Tab 정지 전부" 미증명 · R5 로딩 상태가 잡아 둔 조회와 무관) → cycle 2(`d77cc8d` → main `a8752dd` — 고침; 새 로딩 단언이 SCR-16 ko 의 테스트 locator 결함("모두 읽음으로 표시" 에 걸림)을 잡아 고침; 기대 실패 8건이 JSON 에서 각각 오류 1개·그 DEF 단언 줄) → APPROVE(low 1·info 2): N1 low(K-7 이 포커스가 body 로 나간 것도 한 바퀴 끝으로 센다 — §11 칸 문구가 코드보다 엄격) → P8-FIX-F1 입력 · N2·N3 info(바꿀 것 없음). 미검증: 200% 의 일부 화면·VoiceOver·영어 → 한국어 키보드 전환·Firefox/WebKit.
- **Queen 재검증**: 백엔드 — main `63c776b`(FIX-B6·T16 반영 뒤, 2026-11-13 19:53 KST, load 3.3~6.5): `./gradlew clean build` **2256 통과**(241 스위트, 실패·건너뜀 0 — 172 s; 2252 + FIX-B6 4 와 정확히 같다), P-21 보고서 **54/54**(sha1 `023505f` — 7차와 같음). 그 뒤 main 변경은 T12(`apps/web/e2e/**`·FE 테스트 제목 두 줄·문서)뿐 — `apps/api`·`contracts` 차이 0(`git diff --quiet 63c776b..a8752dd`). FE·E2E — main `a8752dd`(22:00 KST, 작업자 0): lint 0·typecheck 0·**test 876**(71 파일)·build 0, `CI=1 npm run e2e`(JSON 보고서만 더함) **109 테스트 모두 기대대로**(ko 54 + en 55 — 통과 101 + 기대 실패 8, 기대 실패는 각각 오류 1개·그 DEF 단언 줄 `p8-viewports.spec.ts` 502·543·570·`p8-keyboard.spec.ts` 641), unexpected 0·flaky 0·retries 0, 256 s(Playwright 4.3m), teardown `164 accounts in taskflow_e2e, 0 in taskflow`·격리 확인(`9 Flyway migrations applied`). 가드 4: **FIX-B6** — `trusted-proxies` 검사 블록 빼기 → `ProductionSettingsInitializerTest` 2 빨강(함께 돌린 14 중) → 원복(sha1 일치) → 녹색 · **T16** — 런타임 단계에 가짜 osv 출력: `{}`·rc 1 → exit 1, 빈 출력·rc 0 → exit 1, 깨끗한 JSON·rc 1(분류된 행 0) → exit 1, 깨끗한 JSON·rc 0 → exit 0; 실제 점검(main `63c776b` 잠금 — 전체 164·buildscript 26·settings 2·런타임 87 좌표): 런타임 0건, 전체 MODERATE 1 = commons-lang3 3.16.0(buildscript `classpath`), actionlint 0 · **T12** — ① DEF-20261113-03 원장 항목 빼기(`defects: []`) → 1024·360 "every other screen" 2 빨강(`scrollable-region-focusable` serious) ② K-8 의 `test.fail()` 빼기 → K-8 빨강(`toBeFocused` — 포커스 `inactive`) → 원복(sha1 일치) → 같은 12 테스트 모두 기대대로. **문서 정정(Queen)**: 7차 문서 커밋(`1b17f0b`)이 testing-strategy §13.9.1 판정 표의 8행과 9행 사이에 "빈칸 갱신" 문단을 넣어 9~17행이 표로 보이지 않던 것을 표 아래로 옮김.
- **새 카드**: **P8-FIX-B7**(백엔드 — FIX-B6 리뷰 R2 medium `forward-headers-strategy` 덮기 거부 + R1·R3·R4) · **P8-FIX-F1**(접근성 — DEF-20261110-01 en 접근 이름·DEF-20261113-03 담당자별 표 키보드 스크롤·DEF-20261113-05 라우트 h1 포커스) · **P8-FIX-F2**(좁은 화면·터치 — DEF-20261113-01 터치 대상 44px·DEF-20261113-02 태블릿 내비 접기·DEF-20261113-04 간트 막대 탭). FIX-F 카드는 결함을 고치면서 그 DEF 의 원장 항목·`test.fail()` 표시를 지운다(지우지 않으면 E2E 가 "고쳐졌나?" 로 빨강). **P8-T16 2단계 입력 추가**: C2-R1·C2-R2·C2-R4·C2-R5·첫 원격 실행 확인(R6).
- **사용자 결정으로 남긴 것**: D-092·D-093·D-094·D-097·D-100 그대로 · 로그·백업 보존 기간과 백업 주기·보관 위치 · Playwright Firefox·WebKit 내려받기(7차에 물었으나 답 없음 — 스모크 미검증) · Docker 정리(D-103 목록 그대로) · T17 리허설 덤프·tar · jf/* 브랜치(1~8차) · 복구 검증 스크립트를 저장소 도구로 둘지 · **새로: commons-lang3 3.16.0(MODERATE, GHSA-j288-q9x7-2f5v / CVE-2025-48924, 수정판 3.18.0) — 빌드 스크립트 클래스패스(`buildscript-gradle.lockfile` `classpath`)에만 있다(런타임 0, 테스트 클래스패스는 3.20.0) — 차단 등급이 아니라 CI 는 경고만. 카드로 올릴지(플러그인 갱신 또는 buildscript 제약)**.
- **팩토리 운영 관찰**: 주간 사용량 한도가 세 작업자를 한꺼번에 멈췄다(2026-11-10 → 11-13) — 팩토리 메모리 + 진행 메모 + 커밋으로 재개, 끝난 단계는 다시 하지 않음 · Queen 의 게이트 래퍼 `JF/runtime/reports/queen-gate.sh <T>`(표식 `runtime/reports/<T>/GATE_RUNNING` + 다른 E2E 표식·포트 8091/5174 기다림 + worktree `./gradlew clean` + `gate run`) — 처음엔 표식을 Queen 스크래치에 둬서 작업자 래퍼가 보지 못했다 → 팩토리 보고 폴더로 옮김 · 리뷰어 한 명이 HTTP 403 "Please run /login" 으로 멈춤 → 한 번 재개로 해결.

## D-103 · Phase 8 7차(P8-T13 1단계·P8-FIX-B4·P8-FIX-B5) 결과와 확정한 것 · Accepted · 2026-11-10
- **실행**: 사용자 승인 "7차 작업 시작해주세요."(7차 = T13 1단계 ∥ FIX-B4 ∥ FIX-B5 — 6차 보고의 제안 그대로). 팩토리 task — P8-T13 = `T-20261110-085758-68c0`, P8-FIX-B4 = `T-20261110-085758-7046`, P8-FIX-B5 = `T-20261110-085758-0ef7`. 셋 다 simple, 게이트 8/8 PASSED(E2E — T13 47/47, FIX-B5·FIX-B4 는 base `babd737` 위 worktree 라 30/30) → COMPLETED → main cherry-pick 17 커밋(모두 사람 승인 — D-094 기본값 B). 재시도 1건: FIX-B4(리뷰 R1 high). **Playwright Firefox·WebKit 내려받기는 승인 질문에 답이 없어 하지 않았다** → 스모크는 정의만, 실행 **미검증**.
- **P8-T13 1단계**(main `be6c5fc`·`41a053f`·`0c4ee69`·`863458f`·`b5912ff`): ① **E2E-04 axe 불안정 해소** — `checkScreen` 이 `document.getAnimations()` 에 더해 렌더된 Mantine `Transition` 요소(인라인 `transition-duration`)가 불투명(opacity 1)인 상태를 연속 3 프레임(`polling: 'raf'`) 기다린다(D-101 원인 — 페이드 인 첫 프레임의 색을 잼) → E2E-04 `--repeat-each=3` ko·en 6/6. ② **`en` 프로젝트 grep 해제** — 모든 흐름을 영어로도: 계정 로케일·시간대를 실행 언어·브라우저 시간대로(E2E-03·04·05 — ko 고정이라 en 에서 한국어 화면이던 원인), 상태 이름 `statusNameIn(lang, …)`(E2E-04·08·11 — ko 는 그대로 `nameKo`), E2E-00 언어 전환·새로고침 유지. 단언 완화 없음. ③ **E2E-13 신규** `e2e-13-english-main-flow.spec.ts`(`@E2E-13 @AC-321 @AC-324 @AC-327 @AC-328`, `ko` 프로젝트는 `testIgnore` — en 전용) — 가드(보드 열 이름 기대를 ko 로) 빨강 → 원복 sha1 일치. ④ `firefox-smoke`·`webkit-smoke` 는 `E2E_CROSS_BROWSER=1` 일 때만(`--list` 로 ko 23 · en 24 · 각 스모크 2 확인) — 실행 **미검증**(브라우저 없음). ⑤ **화면 결함 1건(E2E-09 en — axe `label-content-name-mismatch` serious, WCAG 2.5.3)**: 마일스톤 목록 버튼의 en 접근 이름이 보이는 글자("Linked tasks"·"Mark completed")로 시작하지 않았다 → **Queen 범위 확장**(`src/i18n/en/milestone.json` 두 값만 — `list.showTasksFor` "Linked tasks of '{{name}}'", `list.completeFor` "Mark completed: '{{name}}'", 다른 `*For` 는 이미 보이는 글자로 시작). 전체 E2E **47 테스트(ko 23 + en 24)** — 작업자 실행 ②(load 77)에서 E2E-02 [ko] `toHaveURL` 5 s 초과 1건(바꾸지 않은 spec) → load 4.7 에서 ③ 47/47(131 s, retries 0, flaky 0). 리뷰 APPROVE(medium 1·low 2·info 4): **R1 medium — `hangulInChrome` 검사가 배너·내비게이션·main 의 제목/버튼/라벨만 본다(Mantine Modal 포털·Alert/토스트 오류 문구·빈 상태 설명은 §10 I-8 의 "화면 크롬" 인데 안 본다)** · R2(AC-321 "전환 직후 모든 문구 영어" — 새로고침 전에는 h1·lang·이메일 칸만) · R5(계정을 브라우저 시간대로 만들어 댓글 시각이 계정 시간대인지 브라우저 시간대인지 가르지 못한다) · R6(47 테스트·워커 5 — 고부하에서 게이트가 빨강일 수 있다) · R7(스모크 미실행·콘솔 휴리스틱은 Chromium 기준) → **P8-T12 입력** · R3(문서 낡음 — §13.9.1 14행·§16.3 E2E-13 행) → Queen 문서 정리(이번 커밋) · R4(AC-144 의 `completedAt` 절·AC-244 의 비구성원 프로젝트·404 절은 E2E 에 없어 태그를 달지 않았다 — 정직) → P8-T12.
- **P8-FIX-B5**(main `dfb3f6c`·`3f12674`·`7a80298`·`800fc55`·`593ad15`): ① `QueryDecodingFilter` 의 이른 400 이 보안 체인과 **같은 헤더(CORP 포함)** — 자체 writer 사본을 지우고 `SecurityConfiguration.securityHeaderWriters()` 로 만든 빈 `securityHeaderWriter` 하나를 공유(`MalformedQueryHttpSecurityTest` 가 체인의 400·401·404 와 같은 헤더를 요구 — 가드: 사본으로 되돌리면 CORP 5 빨강) ② 폼 상한 주석 좁힘 ③ 테스트로 고정: multipart 의 파일 아닌 파트 8KB+1 → 413 `PAYLOAD_TOO_LARGE`(잘린 대조군 400), chunked 폼 POST 초과 → 400 `MALFORMED_REQUEST` ④ `TASKFLOW_TRUSTED_PROXIES` — 이름 해석기 전에 첫 글자(16진 숫자 또는 `:`) 검사(`..:/8`·`.1::1/128`·`.::/64` 거부), 실제 속성 `server.tomcat.remoteip.internal-proxies` 도 같은 검사(환경 변수로 직접 덮기·없음 거부) ⑤ `ProductionProfileTestsAreProtectedTest` — prod 프로필 테스트가 `ProductionContextLogging` 을 쓰는지 소스 검사(영구 가드 포함) ⑥ `runBounded` 회수 실패는 `addSuppressed`(3 경로) ⑦ **JVM 옵션을 인자 파일로** — `/opt/taskflow/jvm.options` + 진입점 `java @/opt/taskflow/jvm.options -jar …`(CA 진입점 뒤) → 런처의 `NOTE: Picked up JDK_JAVA_OPTIONS` 가 없어져 **prod 로그 첫 줄부터 JSON**(바꾸는 법은 Dockerfile 머리 주석·operations.md). **Queen 수락 차이**: `WebFilterConfiguration.java`·`QueryDecodingFilterTest.java`(①의 배선 — ArchUnit AR-03/AR-07 때문에 공유 빈으로) · `TestCertificateAuthorityTest.java`(⑥ 단위 테스트). 작업자 clean build 2,244(base 2,234 + 10). 리뷰 APPROVE(medium 1·low 3·info 2): **R1 medium — 형제 속성 `server.tomcat.remoteip.trusted-proxies` 는 검사하지 않는다**(Boot 4.1.2 `TomcatWebServerFactoryCustomizer` 가 `RemoteIpValve.setTrustedProxies` 에 넘긴다 — javap; R3 과 같은 꼴의 우회) · R3(`shared.presentation.web` 이 문자열 `@Qualifier("securityHeaderWriter")` 로 `identity.infrastructure` 빈에 기대 — ArchUnit 이 못 본다) · R4(⑤ 스캔이 `setAdditionalProfiles`·상수 이어 붙인 프로필 문자열을 못 본다) → **P8-FIX-B6** · R2(operations.md·current-status 낡음) → Queen 문서 정리(이번 커밋).
- **P8-FIX-B4**(main `b28d7c3`·`f30fda8`·`a26e2ed`·`a202524`·`b4a49e6`·`56af7ee`·`b87b1a2`): ① `support.api.Client#performOutsideContract` 의 problem 응답도 계약 `Problem` 스키마로 검증(`ContractValidator#assertProblemConforms` — 코드는 `ErrorCode` enum, 본문 `status` = 계약 ErrorCode 표의 HTTP)하고, **위반 검사를 통과한 뒤에만** `ObservedErrorCodes` 에 기록 → P-21 보고서 **54/54**(미관측 `METHOD_NOT_ALLOWED` 해소 — T23-G08) ② 보고서 경로를 태스크별로(`test` → `observed-error-codes.txt`, `perfTest` → `observed-error-codes-perfTest.txt` — `build.gradle` systemProperty 두 줄) ③ TS-02·03·06 태그 8곳 + AC 태그(AC-232·049·051·244·245·346), 수용 기준 테스트 새로 — `DashboardAcceptanceIntegrationTest`(AC-144·243·245), `TaskArchiveAcceptanceIntegrationTest`(AC-049 여섯 요청 — 목록·보드·타임라인·대시보드 두 개의 모든 수 필드, 대조 업무) ④ V-10 — 수신 `traceparent` 를 `traceId` 로 쓰지 않는다(응답·본문·로그 줄 모두 서버 생성값) ⑤ 부록 A 2026-11-10 P-21 기록. 리뷰 2회 — cycle 1 REQUEST_CHANGES(**R1 high: 활성 업무를 옛 version 으로 보관하는 테스트가 없었다 — `TaskService.archive` 의 `requireVersion` 을 빼도 아무것도 빨강이 아니었다**(AC-346) · R2 태그된 복원이 `currentVersion` 을 보지 않음 · R3 AC-049 태그가 여섯 요청 중 둘만) → 새 테스트(옛 version 보관 → 409 `VERSION_CONFLICT`·`currentVersion` 1·업무·활동·감사 변화 없음 + 성공 대조군; 가드 — 검사 빼기 → 그 테스트만 빨강 1/8) → cycle 2 APPROVE(low 2·info 2): C2-R1(옛 version 보관 테스트의 활동 수 0 단언에 성공 대조군 쪽 활동 수 단언이 없다) · C2-R2(`parseStatuses` 가 HTTP 칸이 3자리 하나가 아닌 행을 조용히 건너뛴다 — 지금 54행 모두 하나) → **P8-FIX-B6**. 작업자 clean build 2,242(base 2,234 + 8), 보고서 54/54. cycle 1 R7(AC-243 의 화면 절 '38%'·'—' 는 FE — 범위 밖) → P8-T12.
- **Queen 재검증**: main `b87b1a2`(7차 코드 전부 — 2026-11-10 KST, 백엔드·E2E·가드 때 팩토리 작업자 0, load 2.0~2.4): 백엔드 `./gradlew clean build` **2252 통과**(241 스위트, 실패·건너뜀 0 — 2분 53초; 2234 + FIX-B5 10 + FIX-B4 8 과 정확히 같다), P-21 보고서 **54/54**(sha1 `023505f` — 부록 A 기록과 같음), FE(main `593ad15` — 그 뒤 `apps/web` 변경 없음) lint 0·typecheck 0·**test 876**·build, `CI=1 npm run e2e` **47/47**(ko 23 + en 24, 2.3분, retries 0 — teardown "72 accounts in taskflow_e2e, 0 in taskflow"). 가드: FIX-B4 — `TaskService.archive` 의 `requireVersion` 빼기 → `TaskHierarchyIntegrationTest#archivingAnActiveTaskWithAStaleVersionConflictsAndChangesNothing` 빨강 · FIX-B5 — 실제 속성 `internal-proxies` 검사 블록 빼기 → `ProductionSettingsInitializerTest` 2 빨강(함께 돌린 20 중 3) — 원복(sha1 일치) 뒤 20 녹색. **P-12 재집계**(P8-T23 스크립트 그대로 — main `b87b1a2` 의 XML + `playwright test --list` 47): TS 15 중 TS 태그 있음 **14**(없음 TS-15 — 그 AC 넷은 E2E-13 태그), E2E 14 중 spec 있음 **14**, §5.1·§5.3 의 AC 중 태그 없음 **0**(2026-11-08 기록 12), 태그된 케이스 전부 통과, 정의되지 않은 ID 를 가리키는 태그 0, 서로 다른 AC 태그 147 → 159(태그 없는 유효 AC 59 → 47 — §5.1·§5.3 밖). **풀스택(main `593ad15` — FIX-B5 ⑦ 확인, testing-strategy §3.4.1 명령 그대로)**: `--profile fullstack up -d --wait --build` exit 0 · 30 s(개발 컨테이너 그대로) → api 로그 33줄 **모두 JSON**(첫 줄 `{"@timestamp":…`), PID 1 = `java @/opt/taskflow/jvm.options -jar /opt/taskflow/taskflow-api.jar`, nginx 경유 `/api/v1/auth/me?x=%ZZ` 400 problem 에 `Cross-Origin-Resource-Policy: same-origin`·`X-Content-Type-Options: nosniff` → 정리 `rm --stop --force -v`·`network rm`·`volume rm` exit 0, dangling·전체 볼륨 목록이 기동 전과 같음, 개발 `taskflow-mariadb-1`·`taskflow-mailpit-1` id·`StartedAt` 그대로.
- **새 카드**: **P8-FIX-B6**(7차 리뷰 후속 — 백엔드: FIX-B5 R1·R3·R4, FIX-B4 C2-R1·C2-R2). **P8-T12 입력 추가**: T13 리뷰 R1·R2·R4~R7, FIX-B4 cycle 1 R7(FE AC-243 태그), E2E-02 고부하 시간 초과, **TS-15 태그**(E2E-13 spec 에 `@TS-15` — P-12 에서 TS 태그 없는 마지막 TS).
- **사용자 결정으로 남긴 것**: D-092·D-093·D-094·D-097·D-100 그대로 · 로그·백업 보존 기간과 백업 주기·보관 위치 · **Playwright Firefox·WebKit 내려받기**(P8-T13 — 답 없음 → 미검증으로 둠) · Docker 정리(dangling 익명 볼륨 4개, 검증 이미지 `taskflow-{api,web}:local`(이번 차수에 다시 빌드됨 — FIX-B5 ⑦)·`:p8-t15`·`:p8-t14`·`:main-dc49e8d`) · T17 리허설 덤프·tar · jf/* 브랜치(1~7차) · 복구 검증 스크립트를 저장소 도구로 둘지.
- **팩토리 운영 관찰**: 세 작업자의 게이트가 E2E 를 각자 실행(T13 47 테스트 2.6분, 나머지 30) — C-6 표식으로 하나씩 · 고부하(load 25~77)에서 E2E-02 `toHaveURL` 5 s 초과가 한 번 났다 — 게이트는 load 가 내려간 뒤 실행 · 리뷰어 출력 범주가 스키마 밖이면 기록이 거부된다(T13 — test-coverage·traceability·reliability → `tests` 로 바꾸고 설명 앞에 원래 범주) → 이후 리뷰어 프롬프트에 허용 범주를 적었다 · 리뷰어의 대상 Gradle 실행은 `build/test-results` 를 덮는다(FIX-B5 R6) → 증거를 지켜야 할 때 리뷰어에게 Gradle 을 돌리지 말라고 적었다(FIX-B4 cycle 2).

## D-102 · Phase 8 6차(P8-T21·P8-FIX-B2·P8-T17) 결과와 확정한 것 · Accepted · 2026-11-10
- **실행**: 사용자 승인 "6차 작업 시작해주세요"(6차 = T21 ∥ FIX-B2(①~④·⑥~⑧·⑩·⑪ — ⑤ 는 D-097 뒤, ⑨ 는 T21 ⑧ 로) ∥ T17 — 5차 보고의 제안 그대로). 팩토리 task — P8-T21 = `T-20261109-203817-a281`, P8-FIX-B2 = `T-20261109-203817-ab86`, P8-T17 = `T-20261109-203817-a9ce`. 셋 다 simple, 게이트 8/8 PASSED(E2E 30/30) → COMPLETED → main cherry-pick 15 커밋(모두 사람 승인 — D-094 기본값 B). 재시도 2건: T17 두 번(리뷰 R1~R4 → R15 — 아래). 리뷰어 턴 한도 1회(T21 — 이미 확인한 것으로 보고).
- **P8-T21**(main `426e6fa`·`2191f1e`·`65c3b59`): ② **CORP `same-origin`** — 보안 체인의 모든 응답(인증 200·401·404·`/auth/csrf`·첨부 내려받기/미리보기). ⑤ **방화벽·ERROR 디스패치 400 에도 보안 헤더**(P8-S-05): 원인 = Spring Security 7.1.2 `HeaderWriterFilter` 가 `OncePerRequestFilter` 의 `shouldNotFilterErrorDispatch()=true` 를 그대로 써서 ERROR 디스패치마다 헤더가 없었다(javap) → `SecurityConfiguration.securityHeaderWriters()` 한 목록(기본 5개 — 같은 생성자·순서 — + CORP) + `HeaderWriterFilter` 하위 클래스(`shouldNotFilterErrorDispatch()=false`)를 같은 자리에(`headers(disable)` + `addFilterAt`). 방화벽 `//`·`;`, 컨테이너 `%2F`·`%00`·`%2e%2e` 400 = 401·404 와 같은 8개 헤더(모든 writer 가 이미 있는 헤더를 건너뛰어 REQUEST+ERROR 에서 겹치지 않는다 — 리뷰어 bytecode). ③ **JSON 중복 키 거부** — 공용 `JsonFactory` 에 `StreamReadFeature.STRICT_DUPLICATE_DETECTION`(Jackson 3.1.7) → 어느 깊이든(최상위·배열 원소·중첩 객체·트리 값) 400 `MALFORMED_REQUEST`, 계약 변경 없음(README 의 `MALFORMED_REQUEST` = 읽을 수 없는 본문, 중복 키 규정 없음). ⑦ **토큰 상한 100,000 → 20,000** — 계약의 가장 큰 정상 요청 = 전이 1,000개 교체 **6,009 토큰**(jackson-core 로 세어 단언 — 3.3배 여유), 요청 하나가 붙잡는 힙 8.43 → 1.68 MB, 운영 힙(1536m × 75 % = 1,152 MiB) × 요청 스레드 200 = 336 MB(29 %). 경계 20,000 → `VALIDATION_FAILED`, 20,001 → `MALFORMED_REQUEST`. ⑥ **`max-http-form-post-size` 8KB** — 계약·SPA 에 urlencoded 본문 없음, 그런데 경로 변수 바인더의 `@InitBinder` 때문에 Tomcat 이 2MB 까지 폼 본문을 읽어 해석했다(1.5 MiB 하나에 16.9 MB 할당 → 142 KB). ⑧ 문서 상한 (a) 의 할당 증거가 수정 전후를 가른다(상한을 빼면 1,469,160 B). **Queen 수락 차이**: `Phase8DeferredItemsSecurityTest` p8s03·p8s04 도 뒤집었다(봉투 목록 밖이지만 그 파일이 "고치는 카드가 단언을 뒤집는다"고 적어 둔 현재 동작 고정). 가드 6곳(G1~G6) 모두 빨강 → 원복 sha1 일치. 리뷰 APPROVE(medium 1·low 3·info 3) — **R1 medium: `QueryDecodingFilter` 의 이른 400(쿼리 해석 실패 — 보안 체인 앞, 자체 writer 사본)에는 CORP 가 없다**(카드 밖 파일, 영향 작음 — 자원 없는 400 problem) → **P8-FIX-B5** · R2(writer 목록이 "하나뿐인 정본" 이라는 Javadoc 이 틀림)·R3(multipart 의 파일 아닌 파트 8KB 초과는 본문을 다 읽은 뒤 413 — 주석 좁히기)·R4(chunked 폼 POST 테스트) → P8-FIX-B5. perfTest 는 상한을 동적으로 읽어 이제 20,000 을 잰다 → P8-T09 2단계.
- **P8-FIX-B2**(main `b7167f9`·`fe92aff`·`c3e77b2`·`a332584`): ① `TestCertificateAuthority.runBounded` — stdin 닫기·출력은 파일로·시간 초과면 `destroyForcibly` + 회수 → 멈춘 keytool 이 Gradle 을 끝없이 잡지 않는다(가드: 옛 순서 → `@Timeout` 으로 빨강) · ② 쓰이지 않는 URL 도우미 삭제 · ③ TLS 테스트 E-1/E-7 예외 주석 · ④ `RejectedPathErrorPageValve.normalise()` 의 `Accept-Language` 제거 줄 단독 단위 테스트(가드: 그 줄 빼기 → 새 테스트만 빨강) · ⑥ prod 프로필 컨텍스트의 로깅 보호 = 공용 `logging.ProductionContextLogging`(수동 기동 감싸기 + JUnit 확장 — `@Nested` 마다 되돌림) — `ProductionDatabaseTlsSupport`·`ForwardedClientIpHttpSecurityTest` 가 쓴다(Queen 이 이 한 파일 허용 — 단언 불변) · ⑦ `@BeforeAll` · ⑧ 기본 로그 비지 않음 전제(가드) · ⑩ **`TASKFLOW_TRUSTED_PROXIES` 를 CIDR 목록으로 검사**(항목마다 IPv4/IPv6 `주소/접두사` — 접두사 1~32·1~128, `/` 없음(Tomcat 이 정규식으로 받는다)·`/0`·빈 항목·호스트 이름·zone id 거부, DNS 조회 없음, 오류에 변수 이름·항목 번호·이유만 — 값은 내보내지 않는다; Tomcat 11.0.27 `NetMask` 는 `/` 없는 값·`/0`·이름 해석을 받아 쓰지 않았다) · ⑪ 주석만(`RateLimitKey`·`RequestOrigin`·Dockerfile 머리). 리뷰 APPROVE(low 2·info 4): R1 low(`.` 으로 시작하는 IPv6 꼴 항목이 OS 이름 해석기에 닿는다 — 여전히 거부) · R5 low(prod 프로필 테스트가 공용 보호를 쓰는지 강제하는 스캔 없음) · R2 info(접두사 /1 여러 개로 전부를 덮는 값은 받는다 — 카드는 >0 만 요구, 남은 위험) · R3 info(실제 속성 `server.tomcat.remoteip.internal-proxies` 를 직접 덮으면 검사를 우회) · R6 info → P8-FIX-B5. ⑤(D-097)는 그대로 대기.
- **P8-T17**(main `6b07158`..`8c48a31`(8 커밋) — `docs/operations/{installation,operations,backup-recovery}.md`(새) + README): 설치(도구·compose 풀스택 첫 기동 — main 체크아웃 형식과 worktree 형식·신규 설치 확인·prod 필수 13개 변수)·운영(기동/중지/헬스 — 바깥에서 닿는 것은 nginx `/healthz` 뿐, ECS JSON 로그·회전, **보존 기간 결정 대기**, verify-full DB TLS·CA 다시 만들기, **운영 CA 교체 미검증**, 레이트 리밋 D-047 값 — **P8-T02 뒤 보완**, 신뢰 대역 /32·Docker Desktop 한계, 첨부·마감 알림·세션·업그레이드·알려진 한계 — D-100·D-097 대기)·백업/복구(덤프 옵션은 실행으로 확인 — `--single-transaction --routines --triggers --events --hex-blob --default-character-set=utf8mb4` + **세션 두 표는 데이터 제외(`--ignore-table-data`)**, `umask 077`·0700/0600, 첨부 tar 는 표준 입출력으로, 복원 전 0 테이블 확인·같은 이름 표를 경고 없이 바꾼다는 경고, 리허설 전용 손실 블록 분리). **복구 리허설 2회 실제 실행**(풀스택 DB 를 API 로 시드 → 덤프 → 일회용 대상 + 서비스 복구 — 표마다 수·행 다이제스트·스키마 지문·첨부 sha256 같음, 일부러 한 행 바꾸면 그 표만 다름, 개발 DB 는 한 번도 조회하지 않음, 남은 컨테이너·볼륨 0). 리뷰 3회 — cycle 1 REQUEST_CHANGES(R1 백업 파일이 누구나 읽기 + 덤프에 살아 있는 세션 ID · R2 복구 블록 안의 리허설용 삭제 · R3 경고 없는 표 교체·되돌리기 안내 · R4 uid 10001 바인드 마운트 tar 가 Linux 에서 실패) → 고친 명령으로 리허설 재실행 → cycle 2 REQUEST_CHANGES(R15 — 복구 블록이 ④ 확인에서 멈추지 않고 §3.3 DROP 이 사본 없이 지운다) → 블록 분리·사본 필수 → cycle 3 APPROVE(low 2·info 2 — R20 사본 블록의 완료 확인·R21 원본/사본 삭제 시점 문구·R22 멈춘 DB 를 ③ 이 다시 띄우기 전 볼륨 사본·R23 블록 통째 붙여넣기 → **P8-T18 입력**). 미검증으로 남긴 것: Linux 호스트·운영 DB/CA·HTTPS·SMTP·오프호스트 백업·바이너리 로그 시점 복구·큰 데이터 시간·amd64·새 마이그레이션을 적용하는 업그레이드·손상 볼륨 보존 명령. **관찰(후속)**: prod api 표준 출력의 첫 줄이 JSON 이 아니다(`NOTE: Picked up JDK_JAVA_OPTIONS` — java 런처) → P8-FIX-B5(Dockerfile) · 바깥 헬스 경로는 nginx `/healthz` 뿐 · 복구 검증 스크립트를 저장소 도구로 둘지(사용자/Queen 결정 — 지금은 팩토리 보고서 폴더).
- **Queen 재검증**: main `65c3b59`(FIX-B2·T21 반영 뒤 — 2026-11-09 23:27~23:40 KST, 팩토리 TaskFlow 작업자 0, load 1.8~2.8): 백엔드 `./gradlew clean build` **2234 통과**(237 스위트, 실패·건너뜀 0 — 3분 27초; 2217 + FIX-B2 10 + T21 7 과 정확히 같다), P-21 보고서 53/54(미관측 `METHOD_NOT_ALLOWED` 그대로 — P8-FIX-B4), FE lint 0·typecheck 0·**test 876**·build, `CI=1 npm run e2e` **30/30**(1.5m — teardown "48 accounts in taskflow_e2e, 0 in taskflow"). 가드: T21 중복 키 감지 끄기(`enable` → `disable`) → `StrictJsonDuplicateKeySecurityTest` 2 빨강/3 · FIX-B2 신뢰 대역 검사 호출 빼기 → `ProductionSettingsInitializerTest` 1 빨강/9 — 원복(sha1) 뒤 `clean` 12 녹색. **풀스택(main `65c3b59`, 2026-11-10 오전 — testing-strategy §3.4.1 명령 그대로)**: `--profile fullstack up -d --wait --build` exit 0 · 23 s(개발 컨테이너 그대로) → nginx 경유 `/api/v1/auth/me` 401 에 `Cross-Origin-Resource-Policy: same-origin`·`X-Content-Type-Options: nosniff`·`X-Frame-Options: DENY`·`Cache-Control: no-cache, no-store…` → 중복 키 로그인 400 `MALFORMED_REQUEST`(CORP 있음 — 대조 = 401 `INVALID_CREDENTIALS`) → api 를 `TASKFLOW_TRUSTED_PROXIES='.*'` 로 띄우면 **exit 1**(변수 이름·항목 번호·이유, 값 없음, Tomcat 기동 전 — 운영 기동 조건이 실제 컨테이너에서 듣는다) → 정리(`rm -v`·network rm·volume rm 모두 0) 뒤 개발 컨테이너 id·볼륨·dangling 목록 = 기준선. T17 은 문서만(`65c3b59` → `8c48a31` 차이 = `docs/operations/` 3개 + README) — 위 결과가 최종 main 에 그대로 적용된다. 카드마다 main 파일 = 브랜치 파일(diff 0). 계약 89/89 그대로, 새 마이그레이션 없음. perfTest 는 이번 차수에 다시 재지 않았다(토큰 상한 20,000·중복 키 검사의 비용 — P8-T09 2단계).
- **사용자 결정으로 남긴 것**: 로그·백업 **보존 기간과 백업 주기·보관 위치**(T17 결정 대기) · D-092·D-093·D-094·D-097·D-100 그대로 · Docker 정리(dangling 익명 볼륨 4개 — D-101, 검증 이미지 `taskflow-{api,web}:local`(이번 차수에 다시 빌드됨)·`:p8-t15`·`:p8-t14`·`:main-dc49e8d`) · T17 증거 폴더의 리허설 덤프·tar(일회용 계정 bcrypt 해시 — Queen 이 1차 백업 권한을 0700/0600 으로 좁힘, 2차는 처음부터 0700/0600; 일회용 시드 비밀번호 파일은 작업자가 지움).
- **팩토리 운영 관찰**: 작업자 3명이 동시에(C-7 — Gradle 2 + Docker 1) 돌았고 테스트 스위트 가드(2/2)가 순서를 맞췄다 · T17 은 리뷰 3회(마지막 자동 재시도에서 APPROVE) — 운영 문서는 "복사해 붙이는 블록 안에 데이터를 지우는 줄이 있는가" 를 리뷰어가 매번 새로 찾았다 · 커밋 승인은 가드가 묻는다(`git-commit: ask`) — 감사 로그는 성공/실패만 남겨 누가 승인했는지는 기록되지 않는다 · 리뷰어 턴 한도(40) 1회 → 이미 확인한 것으로 보고.

## D-101 · Phase 8 5차(P8-T15·P8-T23) 결과와 확정한 것 · Accepted · 2026-11-09
- **실행**: 사용자 승인 "네. 5차 작업 시작해주세요."(5차 = T15 ∥ T23 — 4차 보고의 제안 그대로, 선택안 3번째 작업자는 넣지 않음). 팩토리 task — P8-T15 = `T-20261108-205807-ac3b`, P8-T23 = `T-20261108-205807-de9c`. 둘 다 simple, 게이트 8/8 PASSED(E2E 30/30) → COMPLETED → main cherry-pick 7 커밋(모두 사람 승인 — D-094 기본값 B). 재시도 1건: T15(리뷰 R1 — 아래). 턴 한도: T15 작업자 1회(같은 작업자 이어서 — 진행 메모를 먼저 채우게 함), T23 작업자 2회(증거·추출 스크립트를 넘겨받은 새 작업자 → 같은 작업자 이어서), T23 리뷰어 1회(이미 확인한 것으로 보고). T15 의 첫 커밋 승인 대기 동안 30분 멈춤(사람 승인 대기 — 정상).
- **P8-T15**(main `3aede5a`·`0cc296a`·`77b6334`·`832bd2a` — `docker-compose.yml`·`deploy/docker/fullstack/{db-tls-init.sh,compose.e2e.yml}`·testing-strategy §3.4.1): 선택 프로필 **`fullstack`** = 한 번 실행하는 `fullstack-db-tls`(이 기계에서 만든 일회용 CA 로 서버 인증서 서명 — **CA 개인 키는 남기지 않는다**, 인증서·키는 Docker 볼륨에만 → 작업 트리·빌드 컨텍스트에 파일이 생기지 않는다) → 전용 **`fullstack-db`**(DB·계정 `taskflow_fullstack`, 볼륨 `taskflow-fullstack-mariadb-data`, 호스트 포트 없음, `--require-secure-transport=ON`, 정본 `taskflow.cnf` 무변경 마운트) → **`api`**(prod 프로필, `REQUIRED_IN_PRODUCTION` 13개 전부 — `verify-full` + 이 CA, `TASKFLOW_TRUSTED_PROXIES=172.30.0.10/32`, **포트 게시 없음**, `read_only`·`cap_drop: ALL`·`no-new-privileges`·`mem_limit 1536m`) → **`web`**(`127.0.0.1:8088`, 고정 172.30.0.10 — 동적 대역 `.128/25` 밖, 게이트웨이 `.1` 고정). 기본 `docker compose up` 은 그대로 `mariadb`·`mailpit` 만(정의 바이트 동일, 설정 해시 = 실행 중 컨테이너). 레이트 리밋은 운영 기본값 — E2E 만 `compose.e2e.yml` 을 `-f` 로 덧붙여 `start-api.ts` 와 같은 7개 키 + 마감 알림 끔(D-074). **Queen 수락 차이**: TLS 자료를 무시 폴더가 아니라 Docker 볼륨에만(저장소 루트가 빌드 컨텍스트 — 키가 이미지 빌드로 새지 않게), E2E 설정에 마감 알림 끔 추가, IP 만으로 된 TLS 호스트 거부. **함정(기록)**: git worktree 에서 `docker compose up` 을 그냥 치면 개발 `mariadb` 의 바인드 경로가 worktree 로 풀려 설정 해시가 달라지고 **개발 mariadb 컨테이너가 다시 만들어진다** — worktree 에서는 프로필 서비스 이름을 명시한다(문서화). 리뷰 2회 — cycle 1 REQUEST_CHANGES(R1 medium: `mariadb:12.3` 이미지의 `VOLUME /var/lib/mysql` 때문에 `fullstack-db-tls` 가 만들어질 때마다 익명 볼륨이 생기고 문서의 정리 명령(`rm` 에 `-v` 없음)으로 남는다 — 이 카드에서 2개, R2 low: CA 키가 쓰기 계층 `/tmp`·dash 트랩이 신호에서 끝나지 않음) → tmpfs `/var/lib/mysql`·`/tmp` + `rm -v` + 트랩 수정 → cycle 2 APPROVE(info·low 만 — R3 문서 명령 그대로 실행은 Queen).
  - **풀스택 E2E 1회차 29/30**(작업자 — E2E-04 의 axe `color-contrast` 가 구성원 제거 대화상자가 페이드 인 중인 색 1.41:1 을 잼) → 2회차 30/30. **불안정 테스트로 기록**: `checkScreen` 이 `document.getAnimations()` 를 기다리지만 Mantine `Transition` 이 시작 스타일을 둔 뒤 CSS 전환이 생기기 전 한 프레임을 못 잡는다(빌드 산출물이 빨라 드러남) → **P8-T12/T13**(`WEB/e2e/**`). 화면 대비 결함 아님.
  - **남은 것·관찰(다른 카드 입력)**: Docker Desktop 에서는 호스트의 모든 연결이 edge 게이트웨이 `172.30.0.1` 로 nginx 에 닿는다 → IP 버킷 하나(실제 클라이언트 IP 는 Linux 호스트·운영 앞단에서 — P8-T17·P8-T20) · nginx 자체 413·400 = `text/html`·보안 헤더 없음(P8-S-06 그대로) · `proxy_request_buffering` 기본 on — 느린 본문 동안 api 연결 0(P8-S-02 는 nginx 가 잡는다) · `proxy_buffer_size` 기본 4k(P8-T06 근거 불변) · api 가 mailpit 때문에 개발 mariadb 와 같은 `default` 네트워크에 붙는다(잘못된 DB 쓰기는 호스트 이름·verify-full·계정이 막는다 — 운영 구성은 메일을 따로: P8-T17, 리뷰 R5) · 운영 CA 교체 절차·amd64·HTTPS 앞단 미검증(P8-T17).
- **P8-T23**(main `c2e4b3e`·`7fc1f25`·`3f5d6ac` — testing-strategy §13.9.1 판정 표·§16.1·§16.3·부록 A 기록만): base `0d10b94` 새 `clean build`(231 스위트·2217·실패·건너뜀 0) 와 Queen 의 main E2E(D-099 — 30/30)를 근거로 §13.9 기준 17행을 판정 재료로 만들고 빈칸 17개(T23-G01~G17)에 담당 카드를 붙였다(게이트 판정이 아니다 — 최종 대조는 P8-T24 직전). **P-21**: 계약 `ErrorCode` 54 중 보고서 관측 53 — 미관측 `METHOD_NOT_ALLOWED` 는 테스트가 없는 것이 아니라(`WorkspaceIntegrationTest#deletingAWorkspaceIsNotAnOperation`·`TaskAccessIntegrationTest#tasksCannotBeDeleted` 가 405·`Allow`·`code` 단언 통과) **보고 사각**이다 — 두 테스트가 쓰는 `Client.performOutsideContract` 는 계약 검증을 하지 않고, 코드를 모으는 곳은 `ContractValidator.assertConforms` 한 곳뿐(Queen 이 `Client.java:105~125`·`ContractValidator.java:204` 확인). 테스트 JVM 은 하나(`build.gradle` 에 fork 설정 없음)라 보고서를 서로 덮어쓰지 않지만 **`perfTest` 는 같은 상대 경로에 쓴다**(perf 뒤에 읽으면 틀린다). §7 의 `contract.ErrorCodeCoverageReport` 는 없는 이름 — 실제는 `support.contract.ObservedErrorCodes`. **P-12**: TS 15 중 TS 태그 11(TS-02·03·06 은 태그만 없고 AC 태그 메서드 8개 통과, TS-15 는 E2E-13 — P8-T13), E2E 14 중 13, §5.1·§5.3 AC 중 태그 없음 12, 정의되지 않은 ID 태그 0. §6 매트릭스 128행(114 는 테스트 소스에 행 ID — 단언은 행별 대조 안 함, 13 은 동작으로 대조), §6.10 L-01~L-14 25 메서드 통과, 불안정 0(`@Disabled`·`fixme`·`skip`·`only` 0, retries 0), 보안 테스트 63 클래스 중 가드 기록에 이름이 나오는 것 42. 리뷰 APPROVE(low 2·info 1 — 아래 Queen 이 문서에서 고침). 작업자 두 번(턴 한도 → 증거·추출 스크립트를 넘겨받은 새 작업자 → 같은 작업자 이어서), 리뷰어도 턴 한도 → 이어서 보고.
  - **Queen 결정**: ① **Q-09 → 해소**(D-050 — `jar`·`apk` 거부 목록·ZIP 바이트는 `.zip` 만·서버는 풀지 않음, `AttachmentUploadIntegrationTest#disguisedAndForbiddenFilesAre415FileTypeNotAllowed` 통과. 남은 "ZIP 안 내용 검사 없음" 은 ADR-008 운영 과제 — §16.1 상태 칸을 Queen 이 고쳤다) · ② 테스트 위생 빈칸(T23-G08·G10·G11·G14 + perf 보고서 덮어쓰기)은 **새 카드 P8-FIX-B4** — P8-FIX-B2 는 이미 항목이 11개라 묶지 않는다 · ③ T23-G09(§7 이름)는 Queen 이 이 기록과 함께 §7 을 고쳤다 · ④ 리뷰 R1(행 6 "충족" → 근거 수준 표기)·R2(근거 ③ 의 출처 = D-099)·R3(`METHOD_NOT_ALLOWED` 대표 클래스) 를 Queen 이 고쳤다.
- **Queen 재검증**(main `832bd2a`, 2026-11-09 09:07~09:20 KST, 팩토리 TaskFlow 작업자 0, load 2.2~2.7): 백엔드 `./gradlew clean build` **2217 통과**(231 스위트, 실패·건너뜀 0 — 3분 16초, 4차와 같다 — 5차는 앱 코드 무변경), P-21 보고서 53/54(미관측 `METHOD_NOT_ALLOWED` — T23 기록과 같다), FE lint 0·typecheck 0·**test 876**·build, `CI=1 npm run e2e` **30/30**(1.5m — teardown "48 accounts in taskflow_e2e, 0 in taskflow"·첨부 6 = 6). **풀스택 — §3.4.1 의 명령을 main 체크아웃에서 글자 그대로**(리뷰 R3): 기준선(개발 컨테이너 id·`StartedAt`, 볼륨·dangling 목록, 개발 서버 `taskflow`·`taskflow_e2e` 70 테이블 다이제스트) → `docker compose --profile fullstack up -d --wait --build` **exit 0 · 13 s**(`taskflow-*:local` 빌드 캐시, `--wait` 는 끝나는 `fullstack-db-tls` 를 문제 삼지 않는다, 개발 mariadb·mailpit 은 `Healthy` 로 그대로 — 재생성 없음) → `GET /` 200 `text/html`·`/api/v1/auth/csrf` 200 + `XSRF-TOKEN … Secure; SameSite=Lax` · `flyway_schema_history` 9행 모두 성공(V9) · `@@require_secure_transport=1`·api 세션 10·`Ssl_finished_accepts=10`·앱 계정 평문 TCP `ERROR 3159` · api `PortBindings {}`·호스트 `curl 127.0.0.1:8090` exit 7 · `TASKFLOW_TRUSTED_PROXIES=172.30.0.10/32` · `fullstack-db-tls` 마운트에 익명 볼륨 없음. **가드 ①**(운영 한도가 기본값인가): opt-in 없이 nginx 경유 로그인 실패(요청마다 다른 위조 `X-Forwarded-For`) → 401 × 20 → 21·22번째 **429 `RATE_LIMITED`**. opt-in `up`(exit 0 · 7 s — api 와 그에 기대는 web 재생성) → `E2E_RUN_ID=queenfs5 E2E_BASE_URL=http://localhost:8088 npm run e2e` **30/30**(47.4 s, 재시도 0) → 이 실행의 계정 `taskflow` 0 · `taskflow_e2e` 0 · `taskflow_fullstack` 47, 개발 서버에 `taskflow_fullstack` 없음, 70 테이블 다이제스트 = 기준선. **가드 ②**(verify-full 이 실제로 막는가): api 를 시스템 CA 묶음으로 → **exit 1**(`PKIX path building failed`, Tomcat 기동 전). 정리(문서 세 줄 그대로) `rm --stop --force -v` 0 · `network rm` 0 · `volume rm` 0 → 개발 컨테이너 id·`StartedAt` 같음, 볼륨 목록·dangling 목록 = 기준선(새 익명 볼륨 0), 다이제스트 = 기준선, 8088 비어 있음. 카드마다 main 파일 = 브랜치 파일(diff 0 — testing-strategy 는 두 카드 합). 계약 89/89 그대로, 새 마이그레이션 없음.
- **사용자 결정으로 남긴 것(정리)**: Docker 의 dangling 익명 볼륨 4개 — `b0fba58c…`(2026-11-08 21:26:25 KST)·`b7e52614…`(21:30:38) = 이 카드 cycle 1 의 것, `210b984f…`·`750b2222…`(21:15:54) = 출처 불명(이 카드 이전) — 지우지 않았다(`docker volume rm <id>`). 검증 이미지 `taskflow-api`·`taskflow-web` 의 `:local`·`:p8-t15`(+ 1차의 `:p8-t14`·`:main-dc49e8d`).
- **팩토리 운영 관찰**: 작업자 3명이 80턴 한도에 걸렸다 — 진행 메모가 비어 있던 작업자는 "메모 먼저" 를 지시하고 같은 작업자를 이어서, 메모·중간 산출물이 충실한 작업자는 새 작업자에게 넘겼다(QUEEN §4) · E2E 를 쓰는 두 일(T15 풀스택 E2E ↔ T23 게이트)을 `E2E_RUNNING`·`GATE_RUNNING` 표시 파일로 직렬화 · 사람 커밋 승인 대기 30분은 진행 메모로만 알 수 있었다(작업자는 대기 중 보고하지 않는다).

## D-100 · 운영 쿠키 `__Host-` 접두사 — 채택할지 · Proposed(사용자 결정 대기 — 보안·운영 정책) · 2026-11-08
- **배경**: P8-T06(D-099)은 같은 이름 쿠키가 **두 개 이상** 올 때만 막는다. 형제 서브도메인이 쿠키 저장소를 넘치게 해 피해자의 호스트 전용 쿠키를 밀어내고 상위 도메인 쿠키 **하나만** 심는 경우, 같은 호스트 다른 포트가 덮어쓰는 경우는 중복이 생기지 않아 못 본다(T06 리뷰 R2 — 브라우저 동작 지식, 시험하지 않음). `__Host-` 접두사가 붙은 쿠키는 브라우저가 `Secure`·`Path=/`·`Domain` 없음일 때만 받으므로 형제·상위 도메인이 그 이름을 심을 수 없다 — 이 경로를 닫는 유일한 방법.
- **선택지**
  - **A — 채택(운영만)**: prod 의 세션 쿠키 `__Host-TASKFLOW_SESSION`·CSRF 쿠키 `__Host-XSRF-TOKEN`(개발 http 는 `Secure` 가 아니라 쓸 수 없다 → 프로필별 이름). 새 카드 P8-T26. 영향(T06 조사 + 리뷰 R8): `application-prod.yml`(세션 쿠키 이름) · CSRF 쿠키 이름을 상수에서 설정으로 · 프런트 `apps/web/src/api/csrf.ts`(쿠키 이름을 읽는다) + 단위 테스트 `tests/api/client.test.ts`·`tests/support/fake-api.ts` · 계약 `securitySchemes`·`csrfHeader` 설명 · `docs/api/README.md` 33·45행 · E2E 상수 · `deploy/env/taskflow.env.example` · D-012·ADR-005·security-review 문구 · **배포하는 순간 모든 사용자가 한 번 로그아웃**(이름이 바뀌어 기존 세션 쿠키를 읽지 않음). 계약 설명이 바뀌므로 승인 순서(Queen → 계약 → 백엔드 → 프런트 → 테스트)를 따른다.
  - **B — 채택 안 함(위험 수용)**: T06 의 중복 감지로 충분하다고 보고 남은 경로(저장소 넘치게 하기 + 하나 심기, 같은 호스트 다른 포트)를 수용 위험으로 기록(릴리스 한계 — P8-T18). 형제 서브도메인을 운영자가 통제한다면(같은 조직·사용자 콘텐츠 호스팅 없음) 현실 위험은 낮다.
  - **C — 나중에(배포 형태가 정해진 뒤)**: 운영 도메인 구성(형제 서브도메인이 있는지·누가 운영하는지)을 P8-T17 문서에서 정한 뒤 A/B 를 고른다. 그 전까지는 B 와 같다.
- **Queen 권고**: **A** — 비용은 일회성(배포 때 한 번 로그아웃)이고 프로필별 이름 외에 동작 변화가 없으며, 남은 경로가 "계정 혼동"(피해자가 공격자 계정에 자기 데이터를 올림)이라 영향이 크다. 다만 운영 도메인에 형제 서브도메인이 전혀 없을 예정이면 B 도 합리적이다.
- **영향**: 결정 전에는 P8-T26 을 배정하지 않는다. P8-T21(같은 `SecurityConfiguration`)과는 순차.

## D-099 · Phase 8 4차(P8-T25·P8-T09 1단계·P8-T06) 결과와 확정한 것 · Accepted · 2026-11-08
- **실행**: 사용자 승인 "지금 바로 4차 진행해줘."(4차 = T25 ∥ T09 1단계 ∥ T06). 팩토리 task — P8-T25 = `T-20261108-161533-1ad4`, P8-T09 1단계 = `T-20261108-161533-0020`, P8-T06 = `T-20261108-161533-bb24`. 셋 다 simple, 게이트 8/8 PASSED(E2E 30/30) → COMPLETED → main cherry-pick 6 커밋(모두 사람 승인 — D-094 기본값 B). 재시도 1건: T06(리뷰 R1 — 아래). T25 는 1차 보고 BLOCKED(아래 범위 확장) → Queen 결정 뒤 이어서 완료. T09 는 측정 창(다른 테스트 워커 0)을 기다리다 작업자 턴 한도 → 새 작업자가 이어받아 측정(측정 중에는 팩토리 `MEASURING` 표시로 게이트·리뷰어 Gradle 을 미뤘다).
- **P8-T25**(main `054f51c`·`46b2974`): nginx `location /api/` 는 `X-Forwarded-For $remote_addr`·`X-Forwarded-Proto $scheme` 덮어쓰기를 유지하고 `Forwarded`·`X-Forwarded-Host`·`X-Forwarded-Port`·`X-Forwarded-Prefix`·`X-Real-IP` 를 빈 값으로 보낸다(nginx 는 빈 값 헤더를 업스트림에 보내지 않는다 — 헤더 에코 컨테이너로 `/api/` 와 업로드 중첩 location 둘 다 확인, `nginx -t` 0). 중첩 location 은 `proxy_set_header` 를 하나도 두지 않아 모두 물려받는다(하나라도 두면 상속이 끊긴다는 경고 주석). prod 프로필 = `server.forward-headers-strategy: native` + `server.tomcat.remoteip.internal-proxies: ${TASKFLOW_TRUSTED_PROXIES}` + `remote-ip-header: X-Forwarded-For` — `framework`·`trusted-proxies` 없음. **`TASKFLOW_TRUSTED_PROXIES` = 기본값 없는 prod 필수 변수**(CIDR 목록 — `ProductionSettingsInitializer.REQUIRED_IN_PRODUCTION`, 없음·빈 값 기동 거부, env 예시에 "nginx 의 /32 또는 고정 서브넷, API 포트 게시 금지, 넓게 잡지 않기"). **Queen 결정(1차 BLOCKED)**: prod yml 의 고정 사설 대역(2안)은 고르지 않음 — 사설 대역의 피어가 API 포트에 직접 닿으면 XFF 위조로 IP 리밋을 피한다. 1안의 결과로 prod 프로필을 직접 띄우는 P8-T04 의 `ProductionDatabaseTlsSupport.startProductionProfile` 에 한 줄 `TASKFLOW_TRUSTED_PROXIES=192.0.2.1/32`(TEST-NET-1 — 아무것도 신뢰하지 않는 값)를 허용(범위 확장). `X-Forwarded-Proto` 는 신뢰 프록시에서만 따른다(Boot 기본·nginx 가 `$scheme` 으로 덮어씀·prod 쿠키는 설정으로 항상 Secure — 작업자 판단 수락). 새 `ForwardedClientIpHttpSecurityTest`(실제 prod 프로필 + RANDOM_PORT + 127.0.0.1 실제 HTTP): 신뢰 프록시(127.0.0.1/32) 경유 XFF A 20×401(감사 IP = A) → 21번째 429 `RATE_LIMITED`, B 는 따로 401(감사 IP = B), 헤더 없음 = 127.0.0.1, 체인 `198.51.100.201, 203.0.113.43` → 오른쪽 첫 신뢰 밖 주소 203.0.113.43, `Forwarded` 단독 무시 / 신뢰 밖(192.0.2.1/32) 에서 매번 바꾼 XFF·`Forwarded` 20×401 모두 127.0.0.1 → 21번째 429. base 에서 4개 중 2개 빨강. 가드(작업자): 설정 전부 빼기·`internal-proxies ".*"`·`trusted-proxies ".*"` 추가·`framework` → 빨강, 원복 sha1 일치. **R3(기록)**: `forward-headers-strategy` 한 줄만 빼도(또는 `remote-ip-header` 한 줄만 빼도 — Tomcat 기본이 X-Forwarded-For) Boot 4.1.2 가 `RemoteIpValve` 를 붙인다 — 밸브를 끄려고 `forward-headers-strategy: none` 만 쓰면 꺼지지 않는다. 리뷰 APPROVE(low 2·info 3): R1 값 검사가 "비어 있지 않음" 뿐 — Tomcat 11.0.27 은 `/` 가 없는 값을 정규식으로 받아 `.*`·`0.0.0.0/0`·`::/0` 이 조용히 통과 → **P8-FIX-B2 ⑩** · R2 주석 어긋남(`RateLimitKey.java:7`·`shared/application/RequestOrigin.java:7` "소켓 피어", `apps/api/Dockerfile` 머리의 prod 필수 변수 목록, ADR-005 §3.6 클라이언트 IP `[Proposed]`) → 코드 주석·Dockerfile 머리는 P8-FIX-B2 ⑪, ADR-005 §3.6 은 Queen 이 이 기록과 함께 `[Accepted — P8-T25, D-099]` 로 고쳤다 · R4 Docker Desktop(및 userland-proxy)에서 nginx 의 `$remote_addr` 가 네트워크 게이트웨이(172.21.0.1)라 신뢰 대역을 compose 서브넷으로 잡으면 모든 클라이언트가 게이트웨이 한 버킷을 쓴다(실패해도 닫힌 쪽 — 위조는 안 됨) → **P8-T15 입력**(nginx /32 를 우선, 대상 호스트에서 실제 클라이언트 IP 가 nginx 에 닿는지 확인).
- **P8-T09 1단계**(main `ba74a47`·`f3d3f65` — `BT/performance/**` 5 파일(새 `CoveringIndexCandidate`·`TokenLimitRetention`) + testing-strategy §12 "Phase 8 실행 결과 — 1단계" + schema-specification §3 측정 기록): 작업자 실행 A·B(다른 테스트 워커 0, 측정 중 load 3.0~4.3) perfTest 21/21. NFR-122 p95 최대 27.9 / 16.9 ms · NFR-123 51.7 / 41.7 ms. **P101 마지막 페이지**(Q12 고정의 가장 큰 OFFSET): size 20 page 124 p95 12.5 / 11.4 ms · size 100 page 24 p95 17.8 / 14.7 ms — 고정은 인덱스 역방향으로 2,500행·정렬 없음 2.98~3.13 ms(힌트를 빼면 3.20~3.35 ms) → 마지막 페이지에서도 고정이 손해가 아니다. 마감 작업(P8-T08 ②) 한 실행 SQL 10문장(후보 4 = 꽉 찬 청크 2 + 2, D-087 쌍 키셋 34 에서). **V10 결정(Queen) — 지금은 채택하지 않는다**(D-087 보류 유지, P8-T09 3단계 진행 안 함): 쓰기 비용은 작다(HTTP p95 차이 ±2 ms 잡음 아래, 요청당 문장 수 같음 — 단언, 서버 쪽 몫 바뀌는 행마다 +0.8~3.7 µs, 1.52 MiB) / 읽기 이득도 작다(앱 그대로면 V10 을 고르는 문장 1개 −0.7~−2 ms, 큰 이득은 고정 힌트를 V10 으로 바꾸는 backend 변경이 있어야 하고 그 요청들의 p95 가 8~17 ms) — 다시 볼 조건: 2단계 재측정이나 더 큰 범위에서 지연·요약 문장이 p95 의 의미 있는 몫이 될 때, V10 + 힌트 교체를 한 묶음으로. **토큰 상한 보존량**(FIX-B3 리뷰 R5): 토큰 100,000 에서 요청 하나가 붙잡는 힙 최대 8.43 MB(긴 문자열 배열), 20,000 이면 1.68 MB · 동시 16 은 문제 없음 · 상한 + 1 → 400 `MALFORMED_REQUEST` 단언 → **P8-T21 ⑦**(Queen 제안: `maxTokenCount` 100,000 → 20,000 — 계약의 가장 큰 정상 요청 약 6천 토큰의 3배 이상. 결정은 T21 에서 운영 JVM 힙·스레드 설정과 함께 — 리뷰 R4). 리뷰 APPROVE(low 3·info 3 — 단언·임계·계획 가드 완화 없음, 유일하게 지운 `isNotEmpty` 는 더 엄격한 `hasSize(꽉 찬 청크 + 2)`): R1 size 100 마지막 페이지의 명시적 고정 단언·R2 V10 단계의 데이터 원복을 finally 로·R3 일반 로그 캡처를 스레드로 거르기 → P8-T09 2단계 · R6 `CLAUDE.md` perfTest 수 19 → 21(Queen — 이 기록과 함께 고침).
- **P8-T06**(main `b7b9432`·`1302297`): 새 `DuplicateCookieFilter`(순서 `HIGHEST_PRECEDENCE + 30` — Spring Session 보다 앞, 모든 디스패치 유형, 요청당 한 번). 요청에 `TASKFLOW_SESSION` 또는 `XSRF-TOKEN` 이 **두 번 이상** 있으면 그 이름의 값을 **모두 버리고**(래핑된 요청 — 기존 401/403 그대로), 보낸 세션 id 를 모두 지우고(최대 8 — base 는 값마다 `findById` 상한 없음), 정본(호스트 전용 `Path=/`)이 아닌 좌표의 쿠키를 만료시킨다(RFC 6265 경로 접두사 × 호스트 전용/상위 도메인 — 이름당 12개, 경로 128자 이하, 이름당 Set-Cookie 줄 합계 1,024 B 이하 — `; Secure`·`Domain`·헤더 이름·CRLF 까지 센다). 정본은 만료시키지 않는다. 로그 = INFO 한 줄(이름·개수만). CSRF 쿠키 이름은 `SecurityConfiguration.CSRF_COOKIE_NAME` 상수. 새 `SessionCookieTossingHttpSecurityTest` 9(중복 세션/CSRF 양쪽 순서·헤더 모양, 심은 세션으로의 쓰기, 만료 좌표, 로그아웃·로그인, 단일 쿠키 대조, 로그 위생, 400·3,000자 세그먼트, 많은 접두사의 바이트 예산) + `DuplicateCookieFilterTest`(단위 — `identity/infrastructure/security` 테스트 패키지: 필터가 package-private 이고 `SecurityChainTest` 선례 — Queen 수락) + `SessionCookieNameIsolationTest` 확장. base 에서 8/9 빨강. 리뷰 2회 — cycle 1 REQUEST_CHANGES(R1 medium: 만료 헤더 크기 상한이 개수뿐 — 경로를 요청 URI 에서 그대로 가져와 410자 세그먼트 = 응답 머리 4,400 B(nginx 기본 `proxy_buffer_size` 4k 초과 → 502), 3,007자 = Tomcat 500 + ERROR 스택 — 리뷰어 실제 HTTP 측정) → 경로 길이·바이트 예산 추가 → cycle 2 APPROVE(info 4 — 새 리뷰어가 16가지 모양(경로 6,007자·공격자가 고른 Host 908자·Cookie 줄 40·방화벽 400)으로 응답 머리 최대 2,456 B, 모두 정상 응답·WARN/ERROR 0, 바이트 예산 가드 재현). **남은 위험(수용·기록)**: ① 중복이 생기지 않는 공격은 못 본다 — HTTPS 형제 서브도메인이 쿠키 저장소를 넘치게 해(Chrome 도메인당 약 180) 피해자의 호스트 전용 쿠키를 밀어내고 상위 도메인 쿠키 하나만 심으면 계정 혼동이 돌아온다, 같은 호스트 다른 포트의 덮어쓰기도 같다(cycle 1 R2 — 브라우저 동작 지식, 이 카드에서 시험하지 않음) → `__Host-` 접두사만 닫는다 · ② 중복이 있는 채로 로그아웃하면 정본 쿠키에 죽은 id 가 남는다(행은 지워짐 — R6) · ③ DoS 맞바꿈: 12개·128자·1,024 B 밖의 깊은 좌표에 심은 쿠키는 만료되지 않아 피해자가 쿠키를 지울 때까지 매번 다시 로그인해야 한다(실패해도 닫힌 쪽 — 계정 혼동보다 낫다, R7) · ④ 바이트 예산 안의 만료 범위는 운영 호스트 이름 길이에 따라 줄어든다(호스트 약 28자부터 `/api/v1/auth/me` 의 가장 깊은 변형을 건너뜀 — cycle 2 R2). **`__Host-` 접두사 — 구현 안 함, 사용자 결정으로 올림(D-100 · 카드 P8-T26)**(카드: "영향이 있으면 보고하고 멈춘다"): 개발 http 에서는 쓸 수 없어 프로필별 이름이 되고, 영향 = `application-prod.yml`(세션 쿠키 이름)·CSRF 이름 속성화·프런트 `apps/web/src/api/csrf.ts` + 단위 테스트(`tests/api/client.test.ts`·`tests/support/fake-api.ts`)·계약 `securitySchemes`/`csrfHeader` 설명·`docs/api/README.md` 33·45행·E2E 상수·`deploy/env/taskflow.env.example`·D-012·security-review/ADR-005 문구·**배포 순간 모든 세션 로그아웃**. 선택 테스트 R4(a) ERROR 디스패치 실제 HTTP·R4(c) 빈/따옴표 중복 값 → `__Host-` 카드(또는 P8-FIX-B2).
- **다른 카드로 넘긴 입력**: P8-T15 — API 포트 게시 금지, web·api 서브넷 고정 또는 nginx 고정 IP(/32 우선 — T25 R4), api 서비스에 `TASKFLOW_TRUSTED_PROXIES` 전달(api 이미지는 기본 prod 라 없으면 기동하지 않는다), 대상 호스트에서 실제 클라이언트 IP 가 nginx 에 닿는지(userland-proxy 아님), P8-S-02 slowloris·P8-S-06 nginx HTML 오류(D-098 그대로), T06 의 응답 머리 상한 근거 = nginx `proxy_buffer_size` 기본 4k(바꾸면 다시 잰다) · P8-FIX-B2 — ⑩ `TASKFLOW_TRUSTED_PROXIES` 의 항목마다 `/` 필수·접두사 길이 0 거부(`.*`·`0.0.0.0/0`·`::/0` 부정 테스트 — T25 R1, 같은 `ProductionSettingsInitializer` 라 ⑤ 와 함께) · ⑪ `RateLimitKey`·`RequestOrigin` 주석과 `apps/api/Dockerfile` 머리의 prod 필수 변수 목록(T25 R2) · P8-T17 — 운영 문서의 신뢰 대역 설명(T25 R3 — `forward-headers-strategy: none` 한 줄로는 밸브가 꺼지지 않는다) · P8-T21 — ⑦ 토큰 상한 낮추기(위) · P8-T09 2단계 — 1단계 리뷰 R1~R3 · `__Host-` — 사용자 결정 뒤 새 카드.
- **Queen 재검증**(main `1302297`, 2026-11-08 20:08~20:23 KST, 팩토리 TaskFlow 작업자 0, load 1.7~6.9 — E2E 동안만 17): 백엔드 `./gradlew clean build` **2217 통과**(231 스위트, 실패·건너뜀 0 — 3분 23초; 2199 + T25 5 + T06 13 과 정확히 같다), FE lint 0·typecheck 0·**test 876**(71 파일)·build, `CI=1 npm run e2e` **30/30**(1.6m — teardown "48 accounts in taskflow_e2e, 0 in taskflow"·첨부 6 행 = 6 파일), **`./gradlew perfTest` 21/21**(8분 2초, 측정 중 다른 테스트 0·1분 load 2.96~6.95): NFR-122 p95 최대 16.1 ms(P101 필터·정렬)·NFR-123 37.4 ms(P101 타임라인), P101 마지막 페이지 p95 9.3(size 20)·12.8 ms(size 100), 마감 작업 10문장(후보 4), V10 쓰기 HTTP p95 추정 −0.21~+0.86 ms(|A − A′| ≤ 0.9 ms)·서버 쪽 행마다 +1.1~1.6 µs·앱 그대로 V10 을 고르는 읽기 1개(−1.27 ms), 토큰 보존 최대 8.43 / 1.68 MB(작업자와 같다 — 결정적) → V10 결정 그대로(증거 `JARVIS-Dev-Factory/runtime/reports/T-20261108-161533-0020/evidence/queen-main-1302297/`). 가드: T25 `internal-proxies ".*"` → `ForwardedClientIpHttpSecurityTest` 2 빨강/4(신뢰 밖 위조·체인), T06 감지 끄기(`count > 1` → `> 99`) → HTTP 8 빨강/9 + 단위 3 빨강/3 — 원복(sha1 `22d9ef4…`·`c3c5328…` — 작업자·리뷰어 기록과 같다) 뒤 `clean` 16 녹색. 카드마다 main 파일 = 브랜치 파일(diff 0). 계약 89/89 그대로, 새 마이그레이션 없음.
- **팩토리 운영 관찰**: 측정 카드(T09)와 게이트·리뷰어 Gradle 이 겹치지 않게 `runtime/reports/<T>/MEASURING` 표시를 두고 리뷰어가 그 동안 재실행을 미뤘다(T25 리뷰어 — Queen 게이트가 확인) · T25 게이트를 실수로 load 55 에서 시작 — 다른 작업자 0·부하가 내려가는 중이라 그대로 두었고 30/30 · 리뷰어 턴 한도 40 / 작업자 80 — 이어받기 · SubagentHandback 은 팩토리 캡처가 비어 `runtime/reports/<T>/*-handback.json` 으로 저장 뒤 `record --file`.

## D-098 · Phase 8 3차(P8-T05·P8-T08·P8-T20 1단계 + P8-FIX-B3) 결과와 확정한 것 · Accepted · 2026-11-08
- **실행**: 사용자 승인 "네. 시작해주세요"(3차 = T05 ∥ T08 ∥ T20 1단계). 팩토리 task — P8-T05 = `T-20261108-103657-b50e`, P8-T08 = `T-20261108-103657-8efb`, P8-T20 1단계 = `T-20261108-103657-f179`, 그리고 차수 중에 연 **P8-FIX-B3** = `T-20261108-124142-42bf`(사용자 결정 "이번 차수에 바로"). 넷 다 simple, 게이트 8/8 PASSED(E2E 30/30) → COMPLETED → main cherry-pick 13 커밋(모두 사람 승인 — D-094 기본값 B). 재시도 2건: T08(리뷰 R1 — 아래), T20(게이트 E2E-04 시간 초과 — load 32, 제품 코드 무변경 → 환경 요인으로 기록하고 같은 diff 로 재게이트, 30/30).
- **P8-T05**(main `4bee6ed`·`013765c`·`84df425`): prod 로그 = 이벤트마다 **ECS JSON 한 줄**(Boot 4.1.2 내장 `StructuredLogEncoder`) — 새 `logback-spring.xml` 의 `<springProfile name="prod">`, 그 밖 프로필은 Boot 기본 패턴 그대로(리뷰어가 4.1.2 jar 로 동등 확인). 메시지·예외·원인 예외의 CR/LF·제어 문자는 JSON 안에서 이스케이프 → 줄 위조 불가(CWE-117), `traceId`(서버 생성)는 최상위 필드. `application-prod.yml` 은 배너 끔·루트 INFO 만(고정 값). **카드와의 차이(Queen 수락)**: `logging.structured.format.console` 속성 대신 XML — Boot 가 그 속성을 JVM 시스템 속성 `CONSOLE_LOG_STRUCTURED_FORMAT` 으로 남겨 같은 JVM 의 다른 프로필 시작까지 JSON 으로 바꾼다(바이트코드·실측). 결과: `logging.file.*`·`LOGGING_STRUCTURED_FORMAT_*` 는 효과 없음(stdout 만). 살아 있는 CR/LF 입력 경로 조사(쿼리·경로·원시 헤더·JSON 본문·파일명): 기본 형식에서도 위조 줄 0. 민감 값(비밀번호·재설정 토큰/링크·세션 쿠키/ID·XSRF·파일 바이트) 두 형식 모두 0. **Queen 범위 확장**: P8-T04 의 `ProductionDatabaseTlsSupport` 가 prod 컨텍스트를 띄우는 동안만 `LoggingSystem=none`(finally 원복) — 없으면 그 테스트가 남긴 JSON Appender 가 캐시된 컨텍스트로 새어 `ProblemResponseTest` 가 빨강. 리뷰 APPROVE(low 5·info 2).
- **P8-FIX-B3 — P8-S-01 HIGH**(main `7f726ca`·`1751b3b`·`4eded07`): JSON 요청 본문에 상한이 없었다(jackson-core 3.1.7 기본 — 문자열 1억 자·문서 무제한, Queen javap 확인) → 비로그인 16 MiB 로그인 본문 8개 동시에 512 MiB 테스트 힙 OOM, 운영 이미지는 `-XX:+ExitOnOutOfMemoryError` 라 단일 인스턴스 API 종료. 수정: `JsonInputConfiguration` 의 `JsonFactoryBuilderCustomizer` 로 Boot 공유 `JsonFactory` 에 `StreamReadConstraints` — **문서 2 MiB·문자열 65,536 자·깊이 32·토큰 100,000**(계약에서 도출: 가장 큰 정상 요청 = Task 생성/수정 — 제목 200 + 설명 20,000 + TEXT 사용자 정의 필드 50 × 5,000 = 270,200 코드 포인트, UTF-8 최악 ≈ 1.09 MB). 상한 초과 = 계약에 이미 있는 **400 `MALFORMED_REQUEST`**(계약 변경 없음 — `RequestErrors` 기본 분기). jackson 이 버퍼를 읽을 때마다 문서 길이를 검사해 상한에서 읽기를 멈춘다(리뷰어 바이트코드 확인), 요청 스레드 할당 1.5 MiB 문자열 20.5 MB → 0.23 MB, 수정 뒤 동시 K=16 까지 OOM 0. nginx: `/api/` `client_max_body_size` **2m**(= 앱 문서 상한 — 앞단과 앱이 같은 크기에서 거부), 업로드 두 경로만 21m(중첩 정규식 location). **Queen 정정**: 카드의 1m 은 가장 큰 요청을 "20,000 자 필드 하나"로 잘못 잡은 값 — 작업자가 사용자 정의 필드 50개를 짚어 2m 으로 정했다. 리뷰 APPROVE(low 2·info 4 — 본문을 상한 없이 읽는 다른 경로 없음, nginx 경로 조작은 API 가 본문 전에 거부).
- **P8-T20 1단계**(main `d12ef78`·`19909da`·`263e443` — 새 보안 테스트 7 + security-review "Phase 8 (P8-T20) — 1단계" 절): 기준선 보안 테스트 692 녹색, 판정 15항목. 결함: **P8-S-01 HIGH → P8-FIX-B3(완료)** · P8-S-02 LOW(API 직접 노출 시 slowloris — 느린 본문이 요청 스레드를 잡는다, nginx 가 본문을 버퍼링 → P8-T25/T15) · P8-S-03 LOW(JSON 중복 키 — 마지막 값) · P8-S-04 LOW(CORP 없음) · P8-S-05 LOW(방화벽 `//` 400 에 보안 헤더 6개 없음 — 401·404 는 있음) · P8-S-06 LOW(nginx 자체 오류 HTML·보안 헤더 없음, 입력 반사 없음 → nginx 카드). 결함 아님: Connector/J `VERIFY_FULL` 재연결(TLS 설정 상속 — 바이트코드), `Accept-Language` 밸브의 비동기 재디스패치, 방화벽 거부의 `LAST_ACCESS_TIME` 갱신(정상 요청과 같고 세션을 만들지 않음), `users.findById` 의 `password_hash`(DTO·`toString` 가림), 서버의 이미지 디코드(없음). P3-S-02 구조 오라클 LOW — D-059 수용 유지. 의존성: OSV 런타임 87 좌표 0건(좌표만 전송 — Queen 이 요청 본문 확인), `npm audit --omit=dev` 0. 리뷰 APPROVE(medium 1·low 4 → 2단계).
  - **P8-T21 범위 확정(Queen)**: ① JSON 본문 상한 → P8-FIX-B3 로 끝남 · ② CORP `same-origin` 채택 · ③ 중복 키 엄격 판정 채택(기존 `Phase6CommentInputSecurityTest#observationDuplicateJsonKeysTakeTheLastValue` 도 함께 뒤집는다) · ④ `password_hash` 읽기 — 채택 안 함 · **⑤ P8-S-05 방화벽·ERROR 디스패치 400 에 보안 헤더 — 채택**(P8-T07 은 "그 카드에서 헤더를 더하지 않는다"였을 뿐 — 기존 헤더 비교 테스트를 함께 바꾼다) · ⑥ `server.tomcat.max-http-form-post-size` 낮추기(FIX-B3 리뷰 R6 — 폼 본문을 받는 오퍼레이션 없음) 후보.
- **P8-T08**(main `36a66a8`·`8a13d9f`·`edd3250`·`f5f4865`): ③ `WorkflowQueryService.activeStatuses`(같은 접근 검사·상태·순서, 상태별 수 없음) → `getProjectDashboard` 6 → 5 문장 · ① Q12 — 활성 범위만 + `createdAt,desc` 일 때 `FORCE INDEX (ix_tasks__project_id_archived_at_created_at)`(EXPLAIN: 임시 표·filesort 사라짐), 다른 조합은 글자까지 같은 SQL · ② 마감 작업 후보 = **카테고리별 `(due_date, id)` 키셋**(포트 `TaskQueryRepository.dueCandidates` 변경 — Queen 범위 확장), 읽기 문장 = 쌍 26 + 꽉 찬 청크 → **꽉 찬 청크 + 2**, 만드는 알림 집합은 옛 쌍 모양 오라클과 같다. 기존 테스트의 문장 수 기대값만 더 엄격하게 바꿨다(27·27·28·30·37 → 3·3·4·6·13, 26 → 2, 29 → 5 — Queen 승인, 알림 집합 단언 불변). 리뷰 2회 — cycle 1 REQUEST_CHANGES(R1 medium: 픽스처가 마감일 오름차순 + UUIDv7 이라 id 만 보는 키셋 회귀를 못 잡았다 — 리뷰어 변이로 증명) → 테스트만 보강(늦은 마감일 먼저 넣기 + DB 전제 단언) → cycle 2 APPROVE(새 리뷰어가 변이를 다시 돌려 4 빨강 확인).
- **다른 카드로 넘긴 입력**: P8-FIX-B2 — T05 R1(prod 프로필 테스트의 로깅 보호를 공용 지원으로)·R4(`@BeforeAll`)·R5(기본 형식 민감 값 테스트의 빈 출력 전제), FIX-B3 R2(문서 초과 경우의 할당 증거) · P8-T17 — 로깅 정책 초안(형식·수준·남기지 않는 것·회전/수집 = 실행 환경, **보존 기간은 사용자 결정**), 효과 없어진 Boot 스위치(T05 R2), Tomcat 헤더 해석 INFO 가 거부한 헤더 줄을 남김(보낸 사람 자신의 값·prod 에선 JSON 이스케이프·커넥터당 24시간에 한 번 — 수용 잔여 위험, T05 R3), 원시 UTF-8 전송 가정(FIX-B3 R1), nginx 뒤 2 MiB 초과는 nginx HTML 413(FIX-B3 R3) · P8-T25/P8-T15 — P8-S-02·P8-S-06, 선택 `error_page 413` problem+json · P8-T09 — `RepresentativeScalePerformanceTest` 의 D-087 쌍 키셋 문구·Q12 비교를 새 문장에 맞추기, P101 마지막 페이지 측정, 토큰 상한 100,000 의 트리 값 보존량(FIX-B3 R5) · P8-T20 2단계 — 1단계 리뷰 R1(테스트 이름에 P8-S-02·05 ID)·R2(D-063 Phase 4 경로 — 워크플로 상태·사용자 정의 필드 — 오라클 판정)·R3(담당 없는 미룬 항목 표)·R4(slowloris 테스트 견고성)·R5(가드 2개 추가).
- **Queen 재검증**(main `f5f4865`, 2026-11-08 14:40~14:50 KST, 팩토리 TaskFlow 작업자 0, load 1.4~4.8): 백엔드 `./gradlew clean build` **2199 통과**(227 스위트, 실패·건너뜀 0 — 2분 26초; 2170 + T05 6 + FIX-B3 4 + T20 7 + T08 12 와 정확히 같다), FE lint 0·typecheck 0·**test 876**(71 파일)·build, `CI=1 npm run e2e` **30/30**(1.3m — teardown "48 accounts in taskflow_e2e, 0 in taskflow"·첨부 6 행 = 6 파일). 가드: T05 prod 절 끄기 → 로깅 테스트 3 빨강/6, FIX-B3 읽기 상한 4줄 빼기 → 3 빨강/4, T08 키셋을 id 만으로 → 4 빨강/6 — 모두 원복(sha1 일치) 뒤 16 녹색. 카드마다 main 파일 = 브랜치 파일(diff 0). 계약 89/89 그대로, 새 마이그레이션 없음.
- **팩토리 운영 관찰**: 차수 중에 팩토리 슬롯 모델이 바뀌었다(전역 2·최대 3 → 프로젝트별 풀·전역 4 → 15 — 다른 세션이 jarvis·nexterm 프로젝트로 같은 팩토리를 씀; Queen 은 TaskFlow 동시 3 규칙을 지킴) · 작업자가 테스트 스위트 슬롯 가드(2/2)를 만나 기다림 · 고부하(다른 세션·Spotlight `mds_stores`)에서 E2E-04 60 s 시간 초과 1회 → 부하가 내려간 창에서 재게이트 · 작업자 턴 한도는 이번에도 여러 번(BLOCKED·PARTIAL 보고 후 Queen 결정 → 이어받기/새 작업자) · HIGH 정지 규칙이 제대로 작동(T20 이 P8-S-01 에서 멈춰 보고).

## D-097 · 운영 DB `TASKFLOW_DB_SSL_MODE` 의 허용 값 — 검증하지 않는 모드를 기동에서 거부할지 · Proposed(사용자 결정 대기 — 보안 정책) · 2026-11-08
- **현재(P8-T04 — D-096)**: prod 는 `TASKFLOW_DB_SSL_MODE` 가 없거나 비면 기동을 거부하지만, 값이 있으면 Connector/J 3.5.11 의 어떤 `SslMode` 든 받는다. 드라이버 값(jar 의 `SslMode` 정적 초기화로 확인): `disable`(별칭 `DISABLED`·`0`·`false` — 평문) · `trust`(별칭 **`REQUIRED`** — 암호화하지만 서버를 확인하지 않음) · `allow`(서버가 TLS 를 안 주면 평문) · `verify-ca`(CA 서명만) · `verify-full`(별칭 `VERIFY_IDENTITY`·`1`·`true` — 서명 + 호스트 이름). 환경 값 하나로 운영 연결이 평문이나 MITM 가능 상태로 내려간다. 특히 `REQUIRED` 는 MySQL 관례로 "암호화"처럼 읽히지만 여기서는 `trust` 다.
- **선례**: 운영 세션 쿠키는 `TASKFLOW_COOKIE_SECURE` 와 무관하게 항상 Secure(D-012·D-038) — 운영에서 끌 수 없는 보안 설정. security-review P6-S-03 조치 3("`sslMode=verify-full` + 신뢰 저장소")이 막으려던 전제와도 맞닿는다.
- **A — 검증 모드만 허용**: prod 기동 때 `verify-full`·`verify-ca`(대소문자 무관, 같은 의미의 별칭 포함)만 받고 나머지(별칭 포함)는 변수 이름을 대고 거부한다. 거부 값마다 부정 테스트 + 가드. 운영자가 실수로 약한 모드를 고를 수 없다. 사설 망에서 TLS 없이 돌리려면 코드 변경이 필요하다.
- **B — 지금처럼 운영자 선택 허용**: 문서(env 예시·P8-T17)에 별칭과 의미(`REQUIRED` = trust, `false`/`0`/`DISABLED` = disable)를 적는다. 유연하지만 설정 실수가 조용히 통과한다.
- **C — A + 이름 붙은 별도 탈출구**: 기본은 A, 꼭 필요하면 별도 변수(예: `TASKFLOW_DB_ALLOW_UNVERIFIED_TLS=true`)를 명시해야만 약한 모드를 받는다(같은 변수의 값으로는 내려가지 않는다). 시작 로그에 경고.
- **Queen·리뷰 의견(참고 — 선택이 아니다)**: P8-T04 리뷰(M1, medium)는 A 를 권했다. D-038 의 쿠키 선례와 같은 결이다.
- **결정할 것(사용자)**: A · B · C 중 하나(C 면 변수 이름). 결정되면 Accepted 로 바꾸고 P8-FIX-B2 에 구현을 넣는다(파일: `ProductionSettingsInitializer.java`·테스트·env 예시).

## D-096 · Phase 8 2차(P8-FIX-B1·P8-T10·P8-T04) 결과와 확정한 것 · Accepted · 2026-11-08
- **실행**: 사용자 승인 "네 시작해주세요"(2026-11-08). 팩토리 task 3개 모두 simple — P8-FIX-B1 = `T-20261108-082433-a3ab`, P8-T10 = `T-20261108-082433-a2b6`, P8-T04 = `T-20261108-082433-2d57`. 셋 다 developer → `factory.py test` PASS → 새 reviewer APPROVE → Queen 통합 → 게이트 8/8 PASSED(E2E 포함 — 게이트 전 worktree 에서 `./gradlew clean` 으로 백엔드 테스트를 새로 실행) → COMPLETED → main cherry-pick. 작업자 커밋 5개 모두 사람 승인(D-094 기본값 B — D-094 는 여전히 Proposed).
- **P8-FIX-B1**(main `13d9bbc`·`b196c69`): 내장 Tomcat **엔진** 파이프라인에 `shared.infrastructure.config.AcceptLanguageRemovalValve`(비동기 지원, `AcceptLanguageRemovalConfiguration` 이 `factory.addEngineValves` 로 등록)를 두어 모든 요청에서 `Accept-Language` 줄을 전부(대소문자 무관) 지운다 — 호스트·컨텍스트 선택 전이라 REQUEST·ERROR·비동기 재디스패치, `RejectedPathErrorPageValve` 가 보내는 요청, 호스트 `ErrorReportValve` 의 컨테이너 오류 페이지까지 덮는다(11.0.27·Boot 4.1.2 바이트코드 — 작업자·리뷰어 각각 확인). `maxLocaleCount` 는 그대로. `RejectedPathErrorPageValve.normalise()` 의 같은 줄은 **이중 방어로 유지**(주석). `WebFilterConfiguration` 주석에 밸브 경로 예외를 적었다(P8-T07 리뷰 I3 a). 실제 HTTP 테스트: 로캘 11개(한 줄·두 줄 6+5)·200개 × 공개 csrf·비로그인/로그인 `/auth/me`·`//`·없는 경로·`%2F`·`/actuator/info`·컨테이너 `%ZZ` = 헤더 없는 같은 요청과 같은 응답, WARN/ERROR·스택 0(기존 `PageNotFound` WARN 1건/요청만 허용·개수 단언). 수정 전 빨강 재현: 모든 곳 500 + ERROR 스택. 리뷰 APPROVE(low 1·info 4).
  - **동작 변화(의도 — ADR-007 50·103행 준수)**: Bean Validation 표준 제약의 `fieldErrors[].message` 가 더는 `Accept-Language` 를 따르지 않는다(전에는 `ko` → 한국어). 이제 서버 JVM 기본 로캘이다. 웹 클라이언트는 `code` 만 번역한다(`apps/web/src/api/errors.ts:31-32` — Queen 확인), 계약에 `Accept-Language`·`Content-Language` 없음. 컨테이너 HTML 오류 페이지도 헤더를 따르지 않는다(내장 Tomcat 은 번역이 없어 실제로는 `en`).
- **P8-T10**(main `2c2798c`): **가설(D-085 F-1) 확인** — 상태 메뉴를 버튼만 남긴 일회용 빌드에서 응답 후 시간 약 28%·최장 작업 약 300 ms·힙 64 MB 감소. 닫힌 Mantine 9.7.3 메뉴는 DOM 을 만들지 않는다(63,106 노드 그대로) — 비용은 인스턴스마다의 floating-ui·"바깥 클릭" 문서 리스너 3개(보드 전체 6,000개)·Portal/Transition. `StatusMenu.tsx` 만 바꿨다: 처음 열기 전에는 같은 접근 이름·`aria-haspopup="menu"`·`aria-expanded="false"`(`aria-controls` 없음 — Mantine 의 닫힌 대상과 같다)의 버튼만, 첫 클릭·Enter·Space 에 메뉴를 닫힌 채 만들고 layout effect 로 새 버튼에 초점 → 클릭 재생 → 다음 그리기 전에 열린다(초점 복귀 대상 = 새 버튼). 만든 메뉴는 닫아도 남는다. 이동 중·VIEWER 는 만들지 않는다. ArrowDown 은 전에도 닫힌 대상을 열지 않았다(Mantine 소스 — 리뷰어 확인). 가드는 마운트된 Menu 수(`vi.mock` 래퍼 — 닫힌 메뉴는 DOM 이 없어 DOM 수로는 구분 불가): 옛 코드 3 빨강("expected 41 to be 1"). 리뷰 APPROVE(low 2·info 4). 부수 효과(리뷰 R1): 옛 코드에서 이동 중 카드의 버튼을 누르면 메뉴 없이 금지 열이 "이동 불가"로 표시되던 것이 사라졌다.
  - **Queen 측정**(`npm run e2e:render`, 빌드 산출물·시드 동일, Apple M4·16 GB·Chromium 156, 팩토리 작업 0 — 사용자 앱 BlueStacks 가 CPU 약 160% 를 쓰는 상태라 전/후를 번갈아 실행, 전 = main `922013a`, 후 = `bc04c21`(웹 코드는 cherry-pick 뒤 main 과 같음)):

    | 실행 | load(시작→끝) | 그려짐 ms | 응답 후 ms | 긴 작업 수·합·최대 ms | 스크립트 ms | 힙 MB | 스크롤 p95 ms | 메뉴 열기 ms (Event Timing) |
    |---|---|---|---|---|---|---|---|---|
    | 전 1 | 7.9→7.8 | 1487.3 | 1221.7 | 2 · 1189 · 883 | 1015.3 | 155.3 | 33.3 | 190.7 (160) |
    | 후 1 | 6.7→6.8 | 1165.8 | 896.5 | 2 · 885 · 607 | 720.2 | 90.9 | 16.7 | 196.8 (192) |
    | 전 2 | 5.6→5.4 | 1474.2 | 1200.7 | 2 · 1167 · 864 | 995.3 | 155.3 | 33.3 | 222.2 (192) |
    | 후 2 | 6.2→5.4 | 1165.0 | 898.0 | 2 · 885 · 602 | 715.0 | 90.9 | 16.8 | 166.7 (168) |

    응답 후 시간 약 −26%(1,201~1,222 → 897~898 ms), 최장 작업 864~883 → 602~607 ms, 힙 155.3 → 90.9 MB(부하와 무관), DOM 63,106 그대로. **메뉴 열기는 빨라지지 않았다**(첫 열기에 메뉴를 만드는 비용 — 메뉴 없는 대체물도 약 170 ms 로 바닥은 페이지 크기). 스크롤 p95 는 이번 4회에선 33 → 17 ms 였으나 작업자 측정에서는 두 값 사이를 오갔다 — 이 변경의 효과로 단정하지 않는다. 남은 약 0.9 s·0.6 s 최장 작업은 카드 본문 자체(→ P8-T09 입력).
- **P8-T04**(main `be6cff0`·`570d34e`): prod URL 에 `sslMode=${TASKFLOW_DB_SSL_MODE}&serverSslCert=${TASKFLOW_DB_SSL_CA}&fallbackToSystemTrustStore=false`(이전 옵션 전부 유지, 개발·테스트 URL 불변 — D-036 보정). 옵션 이름·값은 mariadb-java-client 3.5.11 jar(javap — `Configuration$Builder` 필드·`SslMode`·`DefaultTlsSocketPlugin`·`StandardClient`)에서 작업자·리뷰어가 각각 확인. **Queen 이 받아들인 카드와의 차이**: 카드의 "운영 기본값은 검증 모드"(`${…:verify-full}`)를 쓰지 않고 두 변수를 기본값 없는 필수로 했다 — ① 기존 테스트(D-036)가 `application-prod.yml` 의 `${NAME:` 를 금지하고 ② 드라이버가 빈 값을 옵션 없음(= `disable`, 평문)으로 보며 Spring 은 변수가 "없을 때만" 기본값을 쓴다. 그래서 없음·빈 값 모두 기동 거부. CA 를 고정한 이유(가드 G3 실측): `serverSslCert` 가 없으면 3.5.11 은 JDK 저장소 + 인증 뒤 지문 확인(MariaDB 11.4+ zero-config)으로 모르는 CA·이름 불일치 인증서도 받는다. 통합 테스트는 자체 mariadb:12.3 컨테이너 2개(테스트 때 JDK `keytool` 로 만든 CA·서버 인증서 / `--skip-ssl`)로 실제 prod 프로필(초기화기·DataSource·Flyway)을 띄워 `Ssl_cipher`·평문 서버·다른 CA·호스트 불일치 거부를 같은 서버 대조와 함께 증명한다. 저장소에 인증서·키 없음. mariadb:12.3 은 인증서 설정이 없어도 자체 서명 인증서로 TLS 를 켠다(공용 싱글턴·compose DB 도 평문 서버가 아니다). 게이트의 "비밀번호 같은 값" 경고 = 일회용 테스트 컨테이너 비밀번호(`taskflow-tls-test-password` — 기존 싱글턴 `taskflow-test-password` 와 같은 방식, Queen 확인). 리뷰 APPROVE(medium 2·low 3·info 3).
- **2차에서 새로 연 것**: **D-097**(Proposed — prod `sslMode` 허용 값, 리뷰 M1) · **P8-FIX-B2**(2차 리뷰 후속 — 테스트 위생: T04 M2 `keytool` 타임아웃이 `readAllBytes` 뒤라 듣지 않음, L1 쓰이지 않는 `withoutOptions`·`withHost`, L3 testing-strategy E-1/E-7 예외를 클래스 주석에, FIX-B1 R1 `normalise()` 의 이중 방어 줄을 단독으로 지키는 테스트 + D-097 이 A/C 면 그 구현).
- **다른 카드로 넘긴 입력**: P8-T15 — api 이미지(prod 기본)가 두 TLS 변수를 요구하고 compose DB 의 자동 자체 서명 인증서는 `verify-full` 이 거부한다 → CA 서명 인증서 + CA 파일 마운트 · P8-T17 — ADR-005 159행 "DB 접속 5종"·CA 파일 마운트와 교체(옛+새 CA 이어 붙이기), problem `message` 언어 = JVM 기본 로캘(고정할지), 나중에 `management.server.port` 를 쓰면 두 밸브가 그 서버에 붙는지 다시 확인(FIX-B1 R2 — 미검증) · P8-T20 — Connector/J 의 `VERIFY_FULL` 기본 재연결(redirect) 경로가 TLS 설정을 바꿀 수 있는지(`permitRedirect=false` 강화 후보 — 미검증, T04 I2), 비동기 재디스패치는 바이트코드로만 확인(엔드포인트 없음) · P8-T12 — StrictMode·다른 카드로 옮겨 가는 첫 열기 RTL(T10 R2), 첫 열기의 스크린 리더 확인(R4) · P8-T09 — 보드의 남은 비용(카드 본문 63k 요소 — 가벼운 카드 마크업·`content-visibility`·열 가상화 후보) · P8-T16 — 호스트 이름 불일치 테스트는 Docker 호스트가 이름(`localhost`)일 때만 의미(IP 호스트면 명시적 실패 — T04 L2).
- **Queen 재검증**(main `570d34e`, 2026-11-08 10:16~10:27 KST, 팩토리 작업자 0): 백엔드 `./gradlew clean build` **2170 통과**(217 스위트, 실패·건너뜀 0 — 2분 41초), FE lint 0·typecheck 0·**test 876**(71 파일)·build, `CI=1 npm run e2e` **30/30**(1.7m — teardown "48 accounts in taskflow_e2e, 0 in taskflow"·첨부 6 행 = 6 파일). 가드: FIX-B1 밸브의 `removeHeader` 빼기 → `AcceptLanguageHttpSecurityTest` 3 빨강(검증 메시지가 `ko` 로 "널이어서는 안됩니다" — 헤더가 응답을 바꾸는 실증), T04 URL 에서 `sslMode` 빼기 → 7 빨강/13(평문 서버 거부·URL·초기화기), T10 `StatusMenu.tsx` 를 `922013a` 판으로 → 3 빨강("expected 41 to be 1/2/1") — 모두 원복(sha1 일치) 뒤 같은 테스트 26 + 16 녹색. main 렌더 확인 1회(load 7.9→7.5): 응답 후 904.8 ms·최장 작업 605 ms·힙 90.9 MB(위 표의 "후"와 같다). 계약 89/89 그대로, 새 마이그레이션 없음.
- **팩토리 운영 관찰**: 작업자 6명 중 4명이 턴 한도(developer 80·reviewer 40)에 닿아 SendMessage 로 "보고만" 받았다(작업은 진행 메모·커밋으로 이미 끝나 있었다) · `factory.py test` 의 Gradle 은 작업자의 직전 clean build 때문에 다시 UP-TO-DATE — 게이트 전 worktree `./gradlew clean` 으로 새 실행(201~235 s) · 게이트의 비밀 휴리스틱이 테스트 비밀번호를 짚었다 → Queen 이 확인.

## D-095 · Phase 8 1차(P8-T07·P8-T11·P8-T14) 결과와 확정한 것 · Accepted · 2026-11-08
- **실행**: JARVIS Dev Factory 의 첫 실사용. 팩토리 task 3개 — P8-T07 = `T-20261107-223603-8b0e`(simple), P8-T11 = `T-20261107-223603-b5b8`(simple), P8-T14 = `T-20261107-223603-39c5`(standard — planner·developer·tester·reviewer·integrator). 셋 다 팩토리 게이트 8/8 PASSED(E2E 30/30 포함) → COMPLETED → main cherry-pick. 작업자 커밋 10개는 모두 사람 승인으로 들어갔다(D-094 의 계획 기본값 B — 사용자가 따로 고르지 않아 기본값으로 진행, D-094 는 Proposed 그대로).
- **P8-T11**(main `606ca0c`·`552bf59`·`24f12df`): `PagePlaceholder`·`common.json` 의 `placeholder` 묶음 제거, 리스트 URL 의 `dueAfter`·`dueBefore` 가 저장 범위(1000-01-01~9999-12-31) 밖이면 잘못된 주소와 같이 이름을 대고 보내지 않는다 — `isIsoDate` 의 의미는 그대로 두고 `view-search.ts` 에 `isDateInRange` 를 더했다(사용자 정의 필드는 이미 형식 오류와 범위 밖을 다른 문구로 구분). 첨부 파일명은 이미 잘리지 않고 판별 형식이 함께 보여서(코드 확인) UI 를 바꾸지 않고 회귀 테스트로 고정했다 — 카드의 "말줄임" 전제를 정정. 리뷰 APPROVE(low 2 → P8-T12).
- **P8-T14**(main `aa0dd8b`·`dc49e8d`): `apps/api/Dockerfile`·`apps/web/Dockerfile`·`deploy/docker/web/{nginx,static-headers}.conf`. 기반 이미지 4개는 정확한 태그 + 레지스트리에서 조회한 다이제스트(Temurin 21.0.13 JDK·JRE resolute, node 24.22.2 trixie-slim, nginx 1.30.6 alpine3.24-slim). api 는 uid 10001·`/actuator/health` 헬스·설정은 환경 변수로만 — 이미지 기본값은 비밀이 아닌 `SPRING_PROFILES_ACTIVE=prod`·`JDK_JAVA_OPTIONS` 뿐(Queen 승인 — prod 필수 변수 fail-fast 를 켜 두려고). web 은 nginx uid 101·8080, `/api/` 는 URI 없는 변수 `proxy_pass` + `resolver 127.0.0.11` 로 원문 URI 를 넘기고 `X-Forwarded-For` 는 덮어쓰며 `client_max_body_size 21m`, `/actuator` 404, 압축은 켜지 않는다(P8-T01). `.dockerignore` 변경 없음. 리뷰 APPROVE(low 3·info 5).
- **P8-T07**(main `ec7012c`..`906db1a`): Tomcat 11.0.27 이 경로 디코딩 단계에서 거부한 요청(`%2F`·`%5C`·`%00`·잘못된 UTF-8·루트 위 `..`)과 요청 줄이 온전한 헤더 단계 거부(헤더 8 KB 초과·HTTP/1.1 Host 없음)를 호스트 밸브 `shared.infrastructure.config.RejectedPathErrorPageValve`(루트 컨텍스트만 — 생성자가 확인)가 받아 `Cookie`·`Content-Type`·`Accept-Language` 를 지우고 UTF-8 로 정한 뒤 앱의 `/error` 로만 보낸다 → 방화벽 거부와 같은 400 `MALFORMED_REQUEST` problem, 세션 저장소 미접촉, 로그에 값·스택 없음. **Queen 결정**: 퍼센트 이스케이프 문법 오류(`%`·`%ZZ`)와 요청 줄 문법 오류는 컨테이너의 400 그대로(오류 디스패치에서 Spring MVC RFD 디코드가 500 을 내므로), `ProblemErrorController` 는 바꾸지 않고, 헤더 기준은 방화벽 응답의 헤더 집합(이 카드에서 보안 헤더를 더하지 않는다). 리뷰 3회 — cycle 1 R1(high: 잘못된 `charset` → 비로그인 500 + ERROR 스택), cycle 2 N1(high: 로캘 11개 → 오류 페이지 자체 실패), cycle 3 APPROVE. `docs/api/README.md` 의 오류 형식 문단을 Queen 이 정정했다.
- **1차에서 새로 연 카드**: **P8-FIX-B1**(cycle 2 리뷰 N2 — 기존 결함, MEDIUM: `Accept-Language` 10개 초과면 공개·비로그인을 포함한 모든 엔드포인트가 500 + ERROR 스택) · **P8-T25**(nginx 뒤에서 IP 기준 레이트 리밋을 모든 사용자가 공유 — `forward-headers-strategy=native` + 신뢰 대역, nginx 의 `Forwarded`·`X-Forwarded-*` 정리 — P8-T15 풀스택 E2E 전).
- **다른 카드로 넘긴 입력**: P8-T20 — 방화벽·ERROR 디스패치 400 에 보안 헤더 없음, 방화벽 거부가 세션 `LAST_ACCESS_TIME` 을 갱신함, nginx 가 인증 전 21 MiB 본문을 버퍼링함, nginx 자체 오류(502·413·경로 `%00`/`%ZZ` 400)는 HTML · P8-T12 — 범위 밖 URL 날짜의 화면 단위 RTL, 실제 브라우저의 파일명 잘림 확인 · P8-T17 — 21m ↔ `max-request-size` ↔ `TASKFLOW_ATTACHMENT_MAX_FILE_SIZE` 결합, 기반 이미지 다이제스트 갱신 절차 · P8-T16 — amd64 미검증, CI 빌드 캐시, Docker 엔진 최소 버전 · P8-T15 — `read_only` + tmpfs, `worker_processes`.
- **Queen 재검증**(main `906db1a`, 2026-11-08 08:08~08:14 KST, 다른 작업자 없음): 백엔드 `./gradlew clean build` **2149 통과**(212 스위트, 실패·건너뜀 0 — 172 s), FE lint 0·typecheck 0·**test 868**(70 파일)·build, `CI=1 npm run e2e` **30/30**(1.4m — teardown "48 accounts in taskflow_e2e, 0 in taskflow"·첨부 6 행 = 6 파일), 두 이미지를 main 에서 빌드·비루트·fail-fast 단언. 가드: T11 범위 검사 빼기 → 6 빨강, T14 `USER` 빼기 → 비루트 단언 실패, T07 `Accept-Language` 제거 빼기 → 1 빨강 — 모두 원복(sha1 일치). 계약 89/89 그대로, 새 마이그레이션 없음.
- **팩토리 운영 관찰**(팩토리 메모리 후보): 작업자가 SubagentHandback 으로 보고하면 `SubagentStop` 캡처가 비어 Queen 이 받은 JSON 을 그대로 저장해 기록했다 · 3번째 작업자 승인을 7시간 기다리는 동안 실행 중 슬롯이 120분 만료로 지워졌다 · 일부러 실패시키는 점검의 0 이 아닌 exit 는 `tests_passed` 를 막는다 → 단언 명령으로 기록 · 게이트의 `./gradlew test` 는 직전 실행과 입력이 같으면 UP-TO-DATE — 최종 증거는 main 의 `clean build`.

## D-094 · Phase 8 작업자 커밋 방식 — "덩어리마다 커밋" × 팩토리 `AUTO_COMMIT=false` · Proposed(사용자 결정 대기 — P8-D03, 1차 착수 전) · 2026-11-07
- **충돌**: TaskFlow 관례(Phase 2~7)는 작업자가 worktree 에서 덩어리마다 로컬 커밋 → Queen 검토 → main cherry-pick 이다. Phase 8 은 JARVIS Dev Factory 위에서 돈다(D-091) — 팩토리는 `AUTO_COMMIT=false` 이고, 팩토리 `developer` 정의가 `git commit` 을 금지하며, bash 가드가 모든 커밋·cherry-pick 에 사람 승인을 묻는다.
- **B — 덩어리마다 커밋, 커밋마다 사람 승인**(사용자의 Phase 8 지시 "덩어리마다 커밋"을 그대로 따르는 안 — 계획의 기본값): 봉투에 "이 카드의 worktree 브랜치 `jf/<T>` 에 한해 덩어리마다 로컬 커밋 허용(push·merge·reset 금지)"을 명시한다(팩토리 정의 파일은 바꾸지 않는다). 커밋마다 승인 창이 뜬다. 이력·cherry-pick 은 기존 관례 그대로.
- **A — 팩토리 기본 유지**: 작업자는 커밋하지 않고 덩어리마다 진행 메모 + `git diff --stat` 를 남긴다. 리뷰·게이트를 통과한 뒤 Queen 이 카드당 커밋(필요하면 몇 개로 나눔)을 제안 → 사람 승인으로 `jf/<T>` 에 커밋 → main cherry-pick(승인). 승인 창이 적지만 덩어리별 이력은 없다. 사용량 한도로 끊겨도 미커밋 변경은 잠긴 worktree 에 남는다.
- (C — 권하지 않음) 팩토리 `AUTO_COMMIT=true` 로 바꾸기: 보호 경로(`config/safety.json`)와 `developer` 정의를 고쳐야 하고 Phase 1 안전 기본값을 바꾼다.
- **결정할 것(사용자)**: B 를 그대로 쓸지(승인 창 부담 수용) 또는 A. 결정되면 Accepted 로 바꾸고 §5G 공통 규칙 C-3 에 반영한다.

## D-093 · 쓰기·업로드 레이트 리밋과 첨부 용량 할당량 · Proposed(사용자 결정 대기 — P8-D02) · 2026-11-07
- **배경**: 쓰기 레이트 리밋·용량 상한이 없다(D-078·D-080, security-review P6-S-01 의 남은 경로·P6-3 관찰 6·P6-9.4 #3·#4). 올리기·지우기 반복과 댓글 스팸이 디스크·알림(`TASK_COMMENTED`·`TASK_ASSIGNED` — 사건마다 키, D-052)을 키우고, VIEWER 가 댓글 첨부로 Task 의 첨부 100칸을 채울 수 있다. 지금 레이트 리밋은 로그인·가입·재설정·구성원 추가뿐이다(D-031·D-047 — `identity/application/RateLimiter.java`).
- **기술 방안(Queen 제안 — 이 결정과 함께 확정)**: D-031 의 인메모리 고정 창(시계 주입)을 쓰기 경로로 넓힌다. 키는 사용자(필요하면 + 워크스페이스), 초과는 429 `RATE_LIMITED` + `Retry-After`(계약에 해당 오퍼레이션의 429 추가 — Queen 승인 → 계약 → 백엔드 → 프런트 → 테스트), 한도는 설정값. 다중 인스턴스 한계는 ADR-005 그대로 릴리스 한계에 적는다. 용량은 삭제되지 않은 첨부 바이트 합(사용자·워크스페이스) — 계산 방식(합계 조회 vs 사용량 표 + 새 마이그레이션)과 업로드 경쟁(기존 개수 상한의 잠금 순서 재사용)은 P8-T02 설계에서 측정으로 정한다.
- **결정할 것(사용자 — 제품 판단)**: ① 제한할 쓰기의 범위(댓글·업로드·Task 생성/수정·프로젝트 생성(D-092 Option 2 와 연계)) ② 한도 값 ③ 사용자당·워크스페이스당 첨부 용량(개인 워크스페이스 포함 여부) ④ 용량 초과 오류 표현(413 `PAYLOAD_TOO_LARGE`·422 `LIMIT_EXCEEDED` 재사용 vs 새 코드) ⑤ 알림 증폭을 댓글 리밋만으로 막을지, 같은 수신자·Task 의 알림 묶기(ADR-012·D-052 의 "사건마다 키" 변경)까지 갈지.
- **영향**: P8-T02(그리고 D-092 Option 2 를 고르면 P8-T03)는 이 결정 전에 착수하지 않는다. E2E 런처의 레이트 리밋 상향(`apps/web/e2e/support/start-api.ts`)도 새 한도에 맞춰야 한다(qa). 결정되면 Accepted 로 바꾸고 값과 이유를 적는다.

## D-092 · P7-S-04 대시보드 접근 프로젝트 수 비용 — 두 대안 · Proposed(사용자 결정 대기 — P8-D01) · 2026-11-07
- **현재(측정 — D-086·D-090, security-review P7-3)**: `dashboard/application/DashboardQueryService.java` 가 요청마다 접근 가능한 프로젝트 전부(보관 포함)를 앱으로 읽어 `IN` 목록을 만들고 수에 상한이 없다. W01 OWNER 가 1,000·5,000·10,000 개에 접근하면 내 업무 p95 ≈ 20 → 100 → 240 ms(비용은 실행 ≤ 10 ms 가 아니라 큰 `IN` 목록 — 1만 개 ≈ 400 KB — 의 해석·최적화), 5만 개 overdue p50 1.07 s, 43만 개는 `max_allowed_packet` 초과로 500. 같은 워크스페이스의 일반 구성원도 느려진다 — 접근 판정 조각 `ACCESSIBLE`(`project/infrastructure/persistence/JdbcProjectRepository.java`)이 자기 워크스페이스의 프로젝트를 전부 읽는다. 프로젝트 삭제 API 가 없어 대량 생성을 되돌리기 어렵다. 측정 기준 1만 개에서도 NFR-122(p95 < 500 ms) 안이다.
- **Option 1 — 범위를 SQL 로 옮긴다**(앱 `IN` 목록 → SQL 안의 반조인·서브쿼리):
  - 성능: 큰 `IN` 목록의 해석 비용과 `max_allowed_packet` 실패가 사라진다. 대신 대시보드 SELECT 의 실행 계획이 바뀌어 고정(D-069·D-071·D-087 — `FORCE INDEX` 16곳)과 perfTest 실행 계획 가드를 다시 맞춰야 한다. 일반 구성원의 `ACCESSIBLE` 비용은 조각 자체를 합집합 판정으로 다시 짜야 줄어든다(자동으로 해결되지 않는다).
  - 아키텍처: overview R2(유효 역할 규칙은 project 한 곳)와 부딪힌다. 지금 규칙은 project 저장소의 SQL 조각이다 — task·dashboard 의 SQL 이 그것을 품으려면 (a) project 가 범위 SQL 조각을 공개 API 로 내놓거나 (b) project 소유 DB 뷰(새 마이그레이션)를 둬야 한다. 어느 쪽이든 모듈 경계를 넘는 SQL 결합이라 ADR·architecture-overview·ArchUnit 규칙 갱신과 solution-architect 검토가 필요하다(D-083 이 앱 목록을 택한 이유).
  - 운영: 새 설정·제품 제한 없음. 위험: 권한 판정 SQL 을 옮기므로 회귀 위험이 가장 크다 — TS-14·M-39·M-40·V-14·오라클 전부 재실행·가드 필수.
  - 제품: 사용자에게 보이는 변화 없음.
- **Option 2 — 프로젝트 생성 레이트 리밋 + 워크스페이스당 프로젝트 상한**:
  - 성능: 접근 프로젝트 수 ≤ (워크스페이스당 상한) × (소속 워크스페이스 수). D-086 의 시나리오(같은 워크스페이스 MEMBER 의 대량 생성)는 막지만, 여러 워크스페이스에 속한 사용자의 합은 묶지 않는다.
  - 아키텍처: R2 그대로, 변경은 project 생성 경로 + 쓰기 레이트 리밋 기반(D-093·P8-T02)으로 작다.
  - 운영: 상한·리밋 값 관리, 인메모리 리밋의 다중 인스턴스 한계(ADR-005).
  - 제품: 사용자가 상한·속도 제한을 만난다 — 안내 문구·오류 표현(`createProject` 계약 변경), 그리고 삭제 API 가 없어 **보관한 프로젝트를 상한에 셀지**(세면 되돌릴 방법이 없고, 안 세면 보관으로 우회된다)를 정해야 한다.
- 두 안은 배타가 아니다(예: Option 2 를 먼저, Option 1 을 나중에).
- **결정할 것(사용자)**: ① 안 선택(또는 조합·연기) ② Option 2 면 워크스페이스당 상한 값·보관 포함 여부·생성 리밋 값·초과 오류(422 `LIMIT_EXCEEDED` 재사용 vs 새 코드) ③ 사용자당 소속 워크스페이스 수 축을 다룰지.
- **Queen 의견(참고 — 선택이 아니다)**: 단기 위험(43만 개의 500, 같은 워크스페이스의 대량 생성 방해)을 가장 싸게 막는 것은 Option 2, R2 를 지키는 방식을 새로 설계해 근본 비용을 없애는 것은 Option 1 이다.
- **영향**: P8-T03 은 이 결정 전에 착수하지 않는다. 결정되면 Accepted 로 바꾸고 선택 이유를 적는다.

## D-091 · Phase 8(안정화·배포 준비) 계획 결정 — 카드 구성·경계·순서·JARVIS Dev Factory 실행 체계 · Accepted(Queen — 계획 구조. 실행 시작은 사용자 승인 대기) · 2026-11-07
- **범위**: 원본 §11 Phase 8 + testing-strategy §13.9 + current-status "다음 작업" 인계 + security-review Phase 2~7 이 "Phase 8"로 미룬 항목 → 결정 카드 P8-D01~D03, 실행 카드 P8-T01~T24(`implementation-plan.md` §5G). 계약에 `x-taskflow-phase: 8` 오퍼레이션은 없다 — 89/89 유지가 기준이고, 계약을 바꿀 수 있는 카드는 T01(바이트 상한의 모양)·T02(쓰기 429·용량)·T03(D-092 Option 2) — 한 번에 하나, Queen 승인 → 계약 → 백엔드 → 프런트 → 테스트.
- **마이그레이션**: V1~V9 불변. 새 버전은 병합 순서대로 Queen 이 번호를 배정한다(후보: 덮는 인덱스 — T09 3단계·채택 시, 할당량 사용량 표 — T02 설계에 따라).
- **실행 체계**(Phase 8 부터 Queen = JARVIS Dev Factory 의 Queen 세션, 등록 id `taskflow`):
  - 작업자 = 팩토리 에이전트에 카드의 TaskFlow 역할(`.claude/agents/<role>.md`)과 `CLAUDE.md` 규칙을 봉투로 준다. 리뷰는 개발 대화를 보지 않은 새 `reviewer`. 테스트를 쓰는 보안 검토(T20)는 쓰기가 필요해 `developer` 에 security-reviewer 역할을 준다.
  - **worktree**: TaskFlow 세션의 `isolation: worktree` 는 팩토리 세션에서 대상 저장소에 쓸 수 없다(세션 자신의 저장소에만 만든다 — 팩토리 ADR-003) → `JARVIS-Dev-Factory/scripts/worktree.sh create taskflow <T>` 가 만드는 `JARVIS-Dev-Factory/runtime/worktrees/taskflow/<T>`(브랜치 `jf/<T>`, base = 배정 시 main HEAD), 작업 트리마다 잠금 1 task. 카드 ID ↔ 팩토리 task ID 대응은 current-status 에 기록한다.
  - **동시 작업자 최대 3**(팩토리 기본 2 — 3번째는 훅이 사람 승인을 묻고 4번째는 거부). **E2E 는 한 번에 하나**(포트 8091·5174·`taskflow_e2e`·고정 jar 사본 경로) — 카드의 E2E 단계·`npm run e2e:render`·풀스택 E2E 와 **팩토리 게이트의 `integration_test`(= `CI=1 npm run e2e`)를 모두 E2E 로 센다**.
  - **진행 메모**: `JARVIS-Dev-Factory/runtime/reports/<T>/progress.md`(봉투가 이 파일 하나만 추가로 쓰기 허용 — git 밖이고 세션이 바뀌어도 남는다).
  - **통합**: 팩토리 단계(개발 → 테스트 → 새 리뷰어 → 통합 점검 → `gate run`) → Queen 이 `git diff --name-only <base>` ⊆ 카드의 수정 가능 파일인지 대조 → 커밋(D-094) → main cherry-pick(사람 승인) → Queen 의 main 재실행(`./gradlew clean build`·FE lint·typecheck·test·build·표적 회귀) + 핵심 가드 1~2곳을 일부러 깨뜨려 빨강 확인 → 원복(sha1 대조) → 녹색 → decision-log·current-status 기록 → worktree·브랜치 정리(사람 승인). 게이트 판정은 Queen 이 직접 잰 값만 쓴다(작업자 보고 수치를 옮겨 적지 않는다).
- **파일 직렬화 묶음**(같은 묶음은 동시에 배정하지 않는다): `apps/api/src/main/resources/application.yml`(T01·T02·T05·T21·T22) · `application-prod.yml`(T04·T05) · `identity/infrastructure/security/SecurityConfiguration.java`(T06·T21) · `task/infrastructure/persistence/JdbcTaskQueryRepository.java`·`dashboard/application/DashboardQueryService.java`(T03·T08) · `apps/web/playwright.config.ts`·`apps/web/e2e/**`(T12·T13) · 계약(T01·T02·T03).
- **첫 실행 묶음(제안)**: P8-T07 ∥ P8-T11 ∥ P8-T14 — 결정 대기 없음·파일 겹침 없음·개발 중 E2E 없음. **사용자 승인 전에는 작업자를 띄우지 않는다.**
- 근거: `taskflow-plan` 스킬 §3(파일 소유권·계약 순서·마이그레이션 불변·Gradle 직렬), D-058(E2E 격리), D-081(Phase 7 계획 선례), 팩토리 Phase 1 검증 결과(PHASE1-REPORT·ADR-001~004).

## D-090 · Phase 7 게이트(P7-T06) 통과와 성능 2단계(P7-T03) 확정 · Accepted · 2026-11-07
- **게이트 통과**(Queen 재실행 main `3cffcb9`, 18:31~18:50 KST, 다른 작업자 없음): 백엔드 clean build 2,138(210 스위트)·프런트 857(70 파일)·lint·typecheck·build·E2E 30/30 연속 2회·preview 30/30·perfTest 19. NFR-122 대시보드 15 변형 p95 ≤ 13.1 ms, NFR-123 2,000 보드 33.1·타임라인 53.0 ms, 계약 89/89, 보안 CRITICAL/HIGH/MEDIUM 0(LOW P7-S-04 만 Phase 8). 판정 근거는 `current-status.md` "Phase 7 게이트" 표.
- **성능 2단계 확정**(P7-T03 — `DashboardOracle`·`AccessAxisFixture`): 대시보드 응답은 앱과 다른 모양의 SQL(합집합)로 센 기대값과 대조하고, 실행 계획 가드(대시보드 SELECT 의 `tasks` 전체 훑기·모든 테넌트 범위 0, 고정 인덱스 16곳 사용)를 perfTest 의 실패 조건으로 둔다. `compare()` 는 고정한 문장은 "힌트를 뺀 고정 전"과, 고정하지 않은 문장은 후보와 비교한다.
- **접근 프로젝트 수 축(기록)**: W01 OWNER 가 1,000·5,000·10,000 개 프로젝트에 접근하면 내 업무 p95 약 20 → 100 → 240 ms(지연 목록 약 20 → 60 → 120 ms) — 비용은 실행(≤ 10 ms)이 아니라 큰 `IN` 목록(1만 개에 약 400 KB)의 해석·최적화다. **같은 워크스페이스의 일반 구성원도 느려진다**(접근 판정 조각 `ACCESSIBLE` 이 자기 워크스페이스의 프로젝트를 전부 읽는다) — P7-S-04 와 함께 Phase 8(범위를 SQL 조인으로·합집합 판정·프로젝트 생성 레이트 리밋·워크스페이스당 상한 — 제품 결정 필요).
- **LOW 기록**: `getProjectDashboard` 가 `workflow.list` 안에서 상태별 수를 한 번 더 센다(활성 2,500 에서 약 1 ms — 대시보드는 그 값을 쓰지 않음) → Phase 8 정리. 마감 작업은 수정 뒤 79.5 ms·34문장(1단계 64.6 ms·9문장 — 고정 26문장의 대가, D-087).
- **Phase 7 운영 메모**: 2026-11-07 18:15 무렵 Terminal.app 에서 다른 Claude 세션이 시작된 직후 Warp 아래 프로세스의 `/Volumes/myDisk` 접근이 막혔다(커널 `System Policy deny` — 전체 디스크 접근은 유효했고 볼륨만 거부, tccd 질의 없음). Warp 를 다시 실행해 풀렸다 — 우회 없음(메모리 `warp-removable-volume-tcc`).

## D-089 · Phase 7 보안 수정(P7-FIX-B1) 중 확정한 것 · Accepted · 2026-11-07
- **쿼리 해석 필터**: `shared.presentation.web.QueryDecodingFilter` — TraceId 다음, Spring Session·보안 체인보다 앞. 원래 쿼리를 Tomcat 11.0.27 과 같은 규칙(`QueryStrings` — 실제 Tomcat 과 입력 2만 건 판정 차이 0)으로 판정하고, 폼·multipart 가 아닌 요청은 `getParameterMap()` 으로 컨테이너 해석도 강제한다(파라미터 수 상한 등의 안전망 — 폼·multipart 에서 부르면 인증 전에 본문을 읽어 413 이 401·403 보다 먼저 나오므로 부르지 않는다). 실패 → 400 `MALFORMED_REQUEST`(보안 체인과 같은 보안 헤더, 쿠키 없음), 로그는 값·쿼리·스택 없는 INFO 한 줄. 전역 처리기도 Tomcat `InvalidParameterException`(클래스 이름 판별)을 같은 400 으로 바꾼다(POST 폼 본문의 안전망). 새로 덮은 변종: 이름 없는 값 `?=1`, 파라미터 1,001개(Boot 기본 상한 1,000).
- **`FormContentFilter` 끔**(`spring.mvc.formcontent.filter.enabled: false` — Queen 승인): PUT·PATCH·DELETE 폼 본문의 깨진 `%` 하나가 보안 체인 앞에서 500 + ERROR 였다. JSON 전용 API(계약의 요청 본문 = JSON·multipart 뿐, 프런트·E2E 도 폼 본문 없음) — 끄면 평소 판정(401·403·415·404).
- **쿼리 스칼라**: 전역 `@InitBinder`(`QueryScalarBindingAdvice`) 한 곳 — 원래 요청 값으로 판정, 두 번 주면 첫 값(D-071 방식). 정수는 `-?[0-9]+` 만(`size=0x65` 는 이제 `OUT_OF_RANGE` 가 아니라 `INVALID_FORMAT`), 날짜는 `DateTimeTexts` STRICT(편집기가 `@DateTimeFormat` 보다 먼저 적용된다), UUID 빈 값은 "보내지 않음"이 아니다. **빈 값**: 선택·기본값 있는 파라미터 → `INVALID_FORMAT`, **필수** 파라미터 → 기존대로 `REQUIRED`(기존 단언 유지 — 가드로 확인). 비대칭 하나: 필수 UUID 의 공백뿐인 값은 `INVALID_FORMAT`(운영 오퍼레이션에는 필수 UUID 쿼리가 없다).
- **문서**: README §2.2(쿼리 해석 실패 400·검사 순서의 예외)·§4(쿼리 스칼라 표)·§7(D-086 으로 대체된 문장 교체)·§19(낡은 "깨진 multipart 500" 문장), 계약 공용 쿼리 파라미터 9개 설명 + Queen 이 `ErrorCode` 표의 `MALFORMED_REQUEST` 행·`BadRequest`·`UnexpectedError` 설명(400 을 따로 적지 않은 오퍼레이션도 쿼리 해석 실패는 400) — 설명만, 스키마 변화 없음.
- **검증**: 재현 5개 뒤집힘(결함 ID 접두어 유지), 새 테스트 150, 작업자 가드 13. Queen 재실행 main clean build 2,138·210 녹색, FE typecheck·lint 0, Queen 가드(필터 무력화) → 4 빨강.
- **남긴 것**: 로그 전반의 CR/LF 이스케이프·P7-S-04 → Phase 8. 경로 세그먼트의 잘못된 인코딩은 컨테이너 400(problem 형식 아님 — 기존). 판정 규칙은 Tomcat 11.0.27 기준이라 올리면 비교 테스트가 먼저 깨진다. 프런트 `isIsoDate` 가 0000~0999 년을 통과시켜 손으로 고친 주소 `?dueBefore=0999-12-31` 은 이제 서버 400 `OUT_OF_RANGE`(기존 안내 경로로 보인다 — 앞단 거르기는 Phase 8 후보).

## D-088 · AC-267 구현(P7-FIX-F1) 중 확정한 것 · Accepted · 2026-11-07
- **링크 두 개만**: SCR-04 내 담당 요약의 지연 수·마감 임박 수가 링크다(`dd` 안 — 보이는 글자는 숫자만, 항상 밑줄 — 색 외 구분). 지연 수 → `overdueMine=true`(스위치와 같은 `replace`, `overduePage` 는 지우고 다른 파라미터는 유지) + 초점을 "지연 업무" 제목으로, 마감 임박 수 → 초점을 "마감 임박 업무" 제목으로(주소·요청 변화 없음). 초점은 라우터가 이 탭에서 따라간 클릭일 때만 옮긴다(`useLinkClickHandler` + `event.defaultPrevented` — Ctrl/⌘ 클릭은 새 탭만). 카테고리 수·전체 수는 링크가 아니다(D-085).
- **0건도 링크로 둔다**: 목적지의 빈 상태 문구가 0 을 확인해 주고, 폴링으로 수가 1 ↔ 0 으로 바뀌어도 초점을 가진 링크가 사라지지 않는다.
- **접근 이름** = 라벨 + 숫자(독립 낱말·로케일 포맷) + 목적지 — ko `{{label}} {{value}}, 지연 업무에서 내 담당만 보기`·`{{label}} {{value}}, 마감 임박 업무 보기`, en `… show only mine in Overdue tasks`·`… show the tasks due soon`. axe `label-content-name-mismatch` 통과(보이는 숫자가 이름 안에 낱말로 — DEF-20261102-01 의 규칙). 낭독기 탐색 모드에서 라벨이 두 번 들리는 것은 링크 목록·Tab 탐색에 필요한 정보라 수용.
- **검증**: RTL 10(대시보드 27·전체 857), 작업자 E2E 전체 30/30·스크래치 실브라우저 확인(마우스·키보드·Ctrl 클릭·axe). AC-267 의 검증 유형은 API+UI 라 공식 E2E 단계는 두지 않는다. Queen 재실행 main `2ed3a8c` FE 4종 녹색(857/70), Queen 가드(지연 링크의 `overdueMine` 빼기) → 5 빨강.

## D-087 · Phase 7 백엔드 2단계(P7-T01) 중 확정한 것 — 마감 작업 키셋·계획 고정·V10 보류 · Accepted · 2026-11-07
- **P6-S-02 조치**: 마감 작업 후보는 (상태 카테고리, 마감일) 쌍마다 `status_category = ? AND due_date = ? AND id > ? ORDER BY id LIMIT 500` 키셋으로 읽는다(2 카테고리 × 창 13일 = 26쌍 — 보조 인덱스 순서 그대로, 정렬 없음). 쌍 순회와 청크 채우기는 task(`TaskNotificationQueries` 의 `DueCursor`·`DueCandidateChunk` — notification 은 `StatusCategory` 를 모른다, AR-07), `DueReminderService` 는 자리를 넘기고 자리가 나아가지 않으면 예외로 멈춘다(진행 가드). 조인은 `STRAIGHT_JOIN` + `p`·`u` `FORCE INDEX (PRIMARY)` — 작은 `users` 표에서 BNL 로 뒤집혀 키셋 순서가 깨지던 것(청크당 41 ms → 0.4 ms). 만드는 알림 집합은 같다(기존 테스트 + `DueReminderChunkingIntegrationTest` 6·`TaskNotificationDueChunksTest` 4). Queen 재실행 main `678b22a` clean build 1988·202 묶음 녹색, Queen 가드(`id > ?` 빼기) → 7 빨강.
- **비용**: 후보 40,000 의 첫 실행 3,065 → 1,236 ms(O(N²/500) → O(N)). 대신 읽기 문장이 쌍 수만큼 고정으로 든다(빈 창 26문장, 대표 규모 9 → 34문장·1회 83 → 178 ms — 왕복 25회, 서버 읽기 시간 합은 같다). 15분 주기 작업이라 수용(교차점 N ≈ 10k). 카테고리별 `(due_date, id)` 키셋(문장 ≈ 청크 + 2)은 Phase 8 후보. 실행 도중 Task 가 다른 쌍으로 옮겨 가면 이번 실행에서 빠지거나 두 마감일 모두 알림이 생길 수 있다 — 실행 사이에 마감일을 바꾼 것과 같은 결과라 수용.
- **판정식 한 곳**: `OPEN_CATEGORY`·`OVERDUE_CONDITION`·`DUE_SOON_CONDITION` 조각으로 `COUNT_COLUMNS` 와 대시보드 목록 조건을 조립한다(D-083 의 두 벌 해소 — 조각은 `AND` 로만 잇는다).
- **계획 고정**(D-069·D-071 — 통계에 기대지 않는다, 대표 규모 실측): `countsByProject`·`countsByAssignee` → `FORCE INDEX (ix_tasks__project_id_archived_at_due_date)`(전체 훑기 20,000행 → 접근 범위 4,390행 — DEF-20261107-01), `countsByTask` → `PRIMARY`(통계에 따라 오가던 것), `milestonesOfTasks` → `PRIMARY`(모든 테넌트 5,692행 → 566행 — DEF-20261107-02). 고정하지 않음: `countsByStatusAndAssignee`(`project_id` 등호 — 어느 계획도 그 프로젝트만 읽는다), `listMyTasks` 페이지(필터 조합마다 맞는 인덱스가 달라 — 전체 훑기 없음).
- **지연 목록도 고정**(Queen): `listOverdueTasks` 의 COUNT 를 옵티마이저가 `ix_tasks__archived_at_status_category_due_date` 로 읽어 **모든 테넌트의** 열린 지연 Task(996행)를 훑는다 → COUNT·SELECT 를 접근 범위 인덱스로 고정해 비용을 보는 사람의 범위에 묶는다(DEF-01 과 같은 원칙 — 같은 작업자의 추가 커밋). **결과**(main `3f74674`, Queen clean build 1988 녹색): 기본 COUNT 996행(모든 테넌트) → 1,650행(M 의 범위 — 마감 지난 Task), 결과·첫 페이지 같음(7경우). 대가: "내 담당만" 은 담당자 인덱스 32행 → 범위 1,650행(약 0.2 → 3 ms) — 담당자 인덱스를 함께 허용하면 그 담당자의 모든 Task(범위 밖)를 읽게 되므로 받지 않는다(Queen).
- **V10 보류**: 덮는 인덱스 `(project_id, archived_at, status_category, due_date)` 가 가장 빠르다(지연 COUNT 0.07 ms·지연 SELECT 0.86 ms·`listProjects` 집계 2.0 ms). 그러나 쓰기가 가장 잦은 `tasks` 에 보조 인덱스를 하나 더 얹는다. 기존 인덱스 고정으로 비용이 접근 범위에 묶이고 NFR-122 여유가 크므로(대표 규모 p95 수십 ms) 만들지 않는다 — Phase 8 성능 정리에서 쓰기 비용과 함께 다시 본다.

## D-086 · Phase 7 보안 검토(P7-T05) 결과 결정 — 쿼리 디코딩 400·쿼리 스칼라 엄격화·접근 프로젝트 수는 Phase 8 · Accepted · 2026-11-07
검토 결과(`security-review.md` Phase 7 절): CRITICAL·HIGH 0, 권한 우회·데이터 노출 0(TS-14·M-39·M-40·V-14·추론·응답 시간 오라클 결함 없음). Queen 재실행 main `e0f7ce4` clean build 1978·200 묶음 녹색, Queen 가드(보관 프로젝트 제외 빼기) → `DashboardAccessSecurityTest` 5 빨강.
- **P7-S-01(MEDIUM) — 게이트 전에 고친다(P7-FIX-B1)**: 쿼리의 이름·값에 잘못된 UTF-8 퍼센트 인코딩이 있으면 Tomcat 11 `InvalidParameterException` 이 처리되지 않아 모든 경로가 500·ERROR 로그(스택·손상된 값 — `%0A` 로 줄 위조)였고 비로그인도 닿았다. 결정: 보안 체인 **앞**의 필터에서 400 `MALFORMED_REQUEST`(D-049 의 코드, problem 형식)로 돌려주고, 로그에는 값·스택 없이 한 줄만. 쿼리 해석 실패가 인증·CSRF 판정보다 먼저다(존재·권한 정보 없음). 로그 전반의 CR/LF 이스케이프는 Phase 8 운영 로깅 정책(devops)으로.
- **P7-S-02·03·05(LOW) — 쿼리 스칼라 엄격화(P7-FIX-B1)**: D-071 의 쿼리 불리언 원칙(원래 요청 값으로 판정·빈 값 400·쿼리 검사가 리소스 접근보다 먼저)을 UUID·날짜·정수 쿼리에도 적용한다. 빈 값·공백 UUID(`workspaceId=`·`projectId=`·`milestoneId=` 등) → 400 `VALIDATION_FAILED`(`INVALID_FORMAT`)(지금은 "주지 않음"으로 범위가 넓어진다). 쿼리 날짜(`dueBefore`·`dueAfter` 등)는 본문 날짜와 같은 STRICT 판정(`shared.domain.DateTimeTexts` — 4자리 연도·오프셋/시각 꼬리 거부 → `INVALID_FORMAT`, 0000~0999 년 → `OUT_OF_RANGE`). 쿼리 정수(`page`·`size`)는 숫자만(16진수·`#`·공백·부호 → `INVALID_FORMAT`, 범위 검사는 그대로). README §4 문구는 Queen 승인.
- **D-063 의 한 항목을 대체(Superseded)**: "쿼리 필터 `dueBefore`·`dueAfter` 는 범위 검사 제외 — 범위 밖이어도 결과가 논리적으로 맞다"는 연도 10000 이상에서 필터가 뒤집혀(`dueBefore=+10000-01-01` → 빈 결과) 근거가 틀렸다 → 위 엄격화로 바꾼다.
- **P7-S-04(LOW, 측정) — Phase 8 로**: 대시보드는 요청마다 접근 가능한 프로젝트 전부를 앱으로 읽어 `IN` 목록을 만들고 수에 상한이 없다(5만 개에서 overdue p50 1.07 s, 43만 개에서 MariaDB `max_allowed_packet` 초과로 500). 같은 워크스페이스 MEMBER 가 프로젝트를 대량으로 만들면 OWNER·ADMIN 의 대시보드가 느려지고, 프로젝트 삭제 API 가 없어 되돌리기도 어렵다. 범위를 SQL 로 옮기는 것은 overview R2(유효 역할 규칙은 project 한 곳)와 부딪히고, 워크스페이스당 프로젝트 상한은 제품 결정이라 Phase 8 의 쓰기 레이트 리밋(프로젝트 생성 포함)·할당량과 함께 정한다. P7-T03 2단계에 "접근 프로젝트 수" 축을 기록으로 더한다.

## D-085 · Phase 7 E2E(P7-T04) 결과 결정 — AC-267 구현·보드 대량 렌더는 Phase 8 · Accepted · 2026-11-07
- **E2E 설계 확정**: E2E-11 은 서버 `today` 를 한 번 읽어 시드·기대값을 만들고, 비교 직전 API·페이지가 받은 `today` 로 다시 확인한다 — 바뀌었으면 "자정이 지났다" 메시지로 실패(재시도 없음). E2E-02 의 `today + 3` 은 임박 창의 마지막 날이라 실행 중 자정이 지나도 임박이다(가드 불필요). 기존 29개는 실제 대시보드 착지(요청 5개 — 모두 200)에서도 단언을 고치지 않고 통과했다. 실제 브라우저 대량 렌더 기록은 `npm run e2e:render`(`e2e/render/*.render.ts` + 별도 config — 기본 `npm run e2e` 밖, 끝나면 `taskflow_e2e` 재생성).
- **AC-267 은 정정하지 않고 구현한다**(F-2 → P7-FIX-F1): SCR-04 의 내 담당 **지연 수·마감 임박 수**를 누르면(키보드 포함) 해당 목록으로 간다 — 지연 수 → 지연 목록을 "내 담당만"(`overdueMine=true`)으로, 마감 임박 수 → 마감 임박 목록(`listMyTasks?dueSoon=true`), 초점은 그 목록 영역으로. 목록의 총수는 누른 수와 같다(같은 판정식 — D-083). 카테고리별 수(진행 전·중·완료·취소)는 AC-267 의 대상이 아니다(AC 의 Then 이 지연·임박 수) — 링크로 만들지 않는다.
- **보드 2,000 카드 렌더(F-1)는 Phase 8 로**: 빌드 산출물에서 응답 뒤 1.28 s·긴 작업 0.92 s·카드 메뉴 열기 216~255 ms·스크롤 p95 33 ms(load 8.8~11.3 — 참고값). 게이트 밖 기록 항목(D-081)이고 Phase 5 화면(드래그·키보드 흐름)을 건드리는 최적화라 Phase 8 성능 정리로 넘긴다 — 가설: 카드마다 만드는 Mantine `Menu`(D-068) → 처음 열 때 만들기. 재현·비교 `npm run e2e:render`. 간트 2,000 막대(응답 뒤 44 ms)·꽉 찬 댓글 페이지(226 ms)는 문제없음.
- **E2E-05 시간 위험**: load 26 에서 56.0 s(기본 제한 60 s, 평소 28~48 s). 제한은 바꾸지 않고 게이트의 연속 2회를 다른 작업이 없을 때 돌린다 — 그래도 넘으면 원인(부하·화면)부터 본다.

## D-084 · Phase 7 대표 규모 시드·성능 1단계(P7-T03) 중 확정한 것 · Accepted · 2026-11-07
- **시드 형식**: 순수 SQL 생성기 `database/seed/representative-seed.sql`(약 70 KB — MariaDB 시퀀스 엔진 `seq_1_to_N` + CRC32 해시, 난수 없음 — 덤프가 아니다) + 검사 `representative-seed-check.sql`(표 34개의 행 수·`CHECKSUM TABLE`). ID 는 UUIDv7 모양(앞 48비트 = 그 행의 시각). 맨 앞의 가드가 `taskflow`·`taskflow_e2e`·마이그레이션 안 된 DB·데이터가 있는 DB 를 CHECK 오류로 거부한다(멱등이 아니다 — 실패하면 DB 를 지우고 다시). 계정 비밀번호는 시험 전용 `seed-test-only-Passw0rd`(BCrypt 강도 12 — 100계정 같은 해시). 감사 로그·첨부 바이너리·마감 알림은 넣지 않는다(각 행은 앱의 생성 경로 하나가 만들었을 모양).
- **날짜 기준**: 세션 변수 `@seed_today`(없으면 UTC 오늘), 시드의 "지금" = 그날 03:00 UTC. perfTest 는 `@seed_today = 2026-10-25` 로 적재하고 앱 `Clock` 을 2026-10-25T03:00:00Z 에서 흐르게 해 잰다 — 실행 날짜와 무관하게 같은 분포·같은 검사합.
- **NFR-121 해석**: "프로젝트 50" = TEAM 프로젝트 50(가입이 만드는 개인 기본 프로젝트 100 은 따로 — Task 1,090). 측정 사용자 M(`seed-user-001`)은 프로젝트 12·Task 4,878 에 접근(소음 15,122). 약 5,000 안에 활성 2,000·2,500 프로젝트를 다 넣을 수 없어 2,500(P101)은 M, 2,000(P102)은 B(`seed-user-002`)가 잰다.
- **perfTest**: `RepresentativeScalePerformanceTest`(E-7 예외 — 시드 DB·고정 시계 때문에 컨텍스트가 따로) — Testcontainers 싱글턴 컨테이너에 새 DB `taskflow_representative`(Flyway → 시드 약 7 s), 끝에 두 번째 DB 에 다시 적재해 결정성을 확인하고 지운다. 실행 계획은 서버 `general_log` 로 앱이 실제로 보낸 SQL 을 잡아 `ANALYZE` 한다(`QueryPlans`). `LoadAverage` 대기 기준은 코드·§12 그대로 4.
- **결과**: 작업자 측정(잠정)은 판정 항목 전부 기준 안 — NFR-122 p95 최대 21 ms, NFR-123(2,000·2,500 보드·타임라인) p95 최대 105 ms(load 최대 30 인 실행 포함). **Queen 재실행 main `9506fe2`: clean build 1925 테스트·perfTest 16/16 녹색**(판정 수치는 게이트에서 다시 잰다 — D-081).
- **발견과 배치**: DEF-20261107-01(`counts` 집계가 접근 행 비율이 높으면 `tasks` 전체 훑기 — `listProjects`·대시보드 overview) · DEF-20261107-02(`milestonesOfTasks` 가 `milestone_tasks` 를 인덱스 전체로 훑음) → P7-T01 2단계가 `FORCE INDEX` 로 고정(D-069·D-071 — 통계에 기대지 않는다). 덮는 인덱스(V10 후보)는 2단계 실측 뒤 판단. Q12(리스트 기본 정렬이 D-051 인덱스를 쓰지 않음 — 고정하면 20행·0.04 ms)는 결함 아님 — Phase 8 성능 후보. **D-072 순환 판정 문턱 32 유지**(대표 그래프 최대 7단계, 32 초과 0, 순환 거부 p95 5~6 ms). 마감 작업 기준선(P6-S-02 수정 전): 청크 3·후보 1,241·첫 실행 64.6 ms·재실행 41~43 ms·9문장.
- README 의 compose 절차는 별도 DB 로 실제 실행해 확인했다(만들고 지움). 단 컨테이너 변수로 비밀번호를 넘기는 `sh -c '… $MARIADB_… …'` 래퍼는 에이전트 실행 환경이 막아, 같은 단계를 공개된 개발 기본값(D-036)으로 실행했다.

## D-083 · Phase 7 백엔드 dashboard 1단계(P7-T01) 중 확정한 것 · Accepted · 2026-11-07
- **범위의 재료는 project 의 새 읽기 API**: `project.application.ProjectScopeQueries.accessibleProjects(userId)` → `ProjectScope(projectId, workspaceId, archived)` — `accessibleIds` 와 같은 SQL 조각(`VIEWER_FROM`·`ACCESSIBLE`)에 열 둘만 더 읽는다(유효 역할 규칙은 여전히 project 한 곳 — overview R2 의 취지). 기존 `accessibleProjectIds` 는 보관 포함 ID 만 줘서 보관 제외·워크스페이스 교집합을 정할 수 없었다. 범위 파라미터의 404 는 정본 판정 `WorkspaceAccessService.requireMember`·`ProjectAccessService.requireRead` 로(본문이 없는 ID 와 같다). dashboard 모듈에는 SQL 이 없다.
- **카드 목록 밖의 task 수정 2건 승인**(Queen): `TaskCounting.dueSoonUntil` 의 `private` 제거(같은 패키지의 `TaskDashboardQueries` 가 임박 창 하나를 쓰게 — D-081), `TaskViewAssembler.summaries(today, rows)` 추가(여러 프로젝트에 걸친 같은 투영 — 하위 수는 `(project_id = ? AND parent_task_id IN (…))` 를 `OR` 로 이은 한 문장, `FORCE INDEX (ix_tasks__project_id_parent_task_id_parent_depth)`). 기존 메서드·판정식 동작은 그대로.
- **한 시점**: overview 는 담당자별 집계 한 문장(`COUNT_COLUMNS … GROUP BY t.assignee_id`)에서 `allTasks` = 행의 합, `myTasks` = 내 행 → `myTasks ≤ allTasks` 가 구성상 성립. 프로젝트 대시보드는 활성 상태 목록(workflow)과 (상태, 담당자)별 집계 한 문장을 `@Transactional(readOnly = true, isolation = REPEATABLE_READ)` 한 스냅샷에서 읽는다 — ADR-011 §3.3 의 첫 실제 사용처, 다른 트랜잭션 커밋을 끼워 넣는 결정적 시험(`DashboardSnapshotIntegrationTest`)으로 확인. 목록·overview 는 기본 격리(한 문장).
- **표시**: `byAssignee` 정렬은 DB 콜레이션(`utf8mb4_uca1400_ai_ci`) `ORDER BY 담당자 없음 마지막, display_name, id` — 구성원·참여자 목록 선례. 보관 프로젝트의 프로젝트 대시보드는 200 이고 그 프로젝트의 보관되지 않은 Task 를 센다(`Project.taskCounts` 와 같은 규칙), `byStatus` 는 활성 상태만. `listMyTasks` 기본 정렬의 마지막 `id` 는 내림차순(마지막 키 `priority,desc` 의 방향 — D-048 A-22).
- **SQL 문장 수**(세션 저장소 제외 — E-19): `listMyTasks`·`listOverdueTasks` 20행/100행 6/6(100행 페이지는 프로젝트 12개에 걸친다), `getProjectDashboard` 상태 4·담당자 1 / 상태 14·담당자 16 에서 6/6, `getDashboardOverview` 프로젝트 1/12 에서 4/4(`workspaceId` 를 주면 +1). 프로젝트 대시보드의 접근 판정이 두 번(`requireRead` + `workflow.list` 안) — 수용.
- **판정식 두 벌(2단계에서 정리)**: 목록 필터 `OVERDUE_CONDITION`·`DUE_SOON_CONDITION` 이 `COUNT_COLUMNS` 의 같은 식을 글자로 한 벌 더 갖는다("추가만" 규칙 때문 — 지금은 "목록 총수 = 집계 수" 테스트가 묶는다). P7-T01 2단계(같은 파일)에서 `COUNT_COLUMNS` 를 그 상수로 조립해 한 곳으로 만든다(만드는 SQL 은 같다 — 기존 집계 테스트 녹색).
- **테스트 컨텍스트**: 대시보드 시험 셋이 공유하는 E-7 예외 컨텍스트 하나 — 정할 수 있는 `@Primary` 시계(읽는 동안만 먼 미래(2481·2482년)로 고정 — 공유 DB 에 미래 `created_at`·UUIDv7 이 남지 않게), `taskflow.task.due-soon-days=5`(ADR-012 §8 #4 — 설정을 바꾸면 overview·`TaskCounts.dueSoon`·`TaskSummary.dueSoon`·마감 알림 후보가 함께 따른다, `DashboardDueSoonWindowIntegrationTest`), 끼어들 일을 정하지 않으면 원래와 같은 `@Primary` workflow 조회. dashboard presentation 은 `TaskSummary` 응답 DTO·`uuidList`·`parseSort` 를 task 와 같은 모양으로 한 벌 더 둔다(AR-06 — 다른 모듈의 presentation 을 쓰지 않는다).
- **남긴 위험**: 대표 규모 성능·EXPLAIN 은 P7-T03 2단계(overview 집계는 범위 안 Task 를 모두 훑는다 — 커버링 인덱스 없음, 지연 목록은 옵티마이저의 인덱스 선택에 달림). 전수 권한 매트릭스·응답 시간 오라클은 P7-T05.

## D-082 · Phase 7 프런트 대시보드(P7-T02) 중 확정한 것 · Accepted · 2026-11-07
- **쿼리 키는 보여 주는 데이터의 뿌리 아래**(D-064): 업무 집계·목록(`getDashboardOverview`·`listMyTasks`·`listOverdueTasks`·`getProjectDashboard`)은 `['tasks','dashboard',…]`(`taskKeys.all` 아래), SCR-04 의 프로젝트 카드(`listProjects` — `workspaceId` 없이)는 `projectKeys.lists()` 아래. 그래서 기존 Task 변경 훅(`refreshTaskViews`)의 무효화를 그대로 탄다 — 대시보드 전용 무효화 목록을 두지 않는다(ADR-006 §3.3 "변경 후 무효화").
- **폴링**: 대시보드 쿼리 전부 120초 — SCR-08 개요 탭의 프로젝트 대시보드도 포함한다(ADR-006 §3.3 "대시보드·내 업무 — 각 집계 120초"). 숨은 탭에서 멈추고 다시 보이면 즉시 조회(`refetchIntervalInBackground: false`·`refetchOnWindowFocus: 'always'` — 알림 배지와 같은 방식). TanStack Query 는 `refetchInterval` 을 구독자마다 따로 세우므로 한 쿼리를 폴링하는 구독자는 하나만 둔다 — overview 는 페이지가 한 번 구독하고 섹션에는 값을 내려 준다.
- **지연 일수** = overview 응답의 `today` − `dueDate`(날짜만 — UTC 달력의 일 수). 브라우저 시계·시간대는 쓰지 않는다(D-007·D-081). overview 를 아직 못 받았으면 "—". 지연·임박 여부는 `TaskSummary.overdue`·`dueSoon` 그대로 쓴다.
- **SCR-08 개요 탭의 수치는 `getProjectDashboard` 한 응답에서**: 진행률·카테고리 수도 프로젝트의 `taskCounts` 대신 그 응답에서 가져와 상태별·담당자별과 늘 맞는다(D-081 한 시점). 상태별 막대는 개수 ÷ 전체로 그린 장식이라 보조기기에서 숨기고, 숫자는 서버 값 그대로. 진행률 표시는 `ProgressValue` 한 곳(반올림만·null "—" — TS-07).
- **URL 상태**(D-075): SCR-04 `overdueMine=true`("내 담당만" = `assigneeId=<내 ID>`)·`overduePage`·`dueSoonPage`·`projectPage`. SCR-05 `includeClosed=true`(없으면 `statusCategory=NOT_STARTED&statusCategory=IN_PROGRESS`, 있으면 범주 필터 없음)·`sort`·`page` — 전환하면 `page` 를 지운다.
- **시간대를 바꾸면** `taskKeys.all`·`projectKeys.all` 을 무효화한다("오늘"이 바뀐다 — D-007). 카드 범위 밖이지만 같은 원칙이라 받아들임(Queen).
- **접근 이름**: Mantine `Switch` 의 `description` 은 `<label>` 안에 들어가 접근 이름의 일부가 된다 → 설명은 따로 두고 `aria-describedby` 로 잇는다. 영어 개요 탭의 새 h3 는 "Progress and counts"(아래 업무 섹션 h2 "Tasks" 와 겹치지 않게). 빈 상태: 담당 0 → "배정된 업무가 없습니다" + 빠른 추가, 프로젝트 0 → "아직 프로젝트가 없습니다" + 프로젝트 목록 링크(만들기 대화상자를 바로 띄우지 않는다).
- **남긴 위험**: 실제 서버 연동·axe 는 E2E(P7-T04)에서 처음 확인한다 — FakeApi 가 가정한 것: `listMyTasks` 기본 정렬, 허용 목록 밖 정렬 400 의 `fieldErrors[].field = "sort"`, `assigneeId` 반복 OR, `byAssignee` 의 담당자 없음 마지막, `listProjects` 를 `workspaceId` 없이 부르면 모든 워크스페이스의 접근 가능·보관되지 않은 프로젝트. 자정을 사이에 두고 overview 와 지연 목록이 따로 조회되면 지연 일수가 하루 어긋날 수 있다(다음 폴링에서 맞춰짐 — 수용). `PagePlaceholder`·공용 `placeholder.*` 키가 쓰이지 않게 됐다(남김 — Phase 8 정리). testing-strategy TS-07 의 예정 파일 `tests/lib/progress.test.ts` 는 만들지 않고 기존 `format.test` + 이번 RTL(0.375 → 38%, 1/3 → 33%, 2/3 → 67%, null → "—", 화면 재계산과 다른 값)로 대신한다.

## D-081 · Phase 7(통합 대시보드) 계획 결정 — 경계·범위 파라미터·한 시점·성능 시드 · Accepted · 2026-11-06
카드는 `implementation-plan.md` §5F(P7-T01~T06). 대상 4 오퍼레이션은 계약에 이미 정의돼 있어 계약·스키마 변경은 예상하지 않는다(V5 에 대시보드용 인덱스가 있다 — EXPLAIN 이 다른 인덱스를 요구하면 Queen 승인 후 V10).
- **경계**: dashboard 모듈은 접근 범위와 조합만 맡고, Task 판정식·투영은 task 의 새 공개 API `TaskDashboardQueries` 가 맡는다(D-064 의 milestone·D-073 의 attachment 선례). 지연·임박의 "오늘"(요청자 시간대)·임박 창(`dueSoonDays`)·집계 판정식(`COUNT_COLUMNS`)은 이미 task 의 한 곳(`TaskCounting` — D-064·D-065 가 두 벌을 정리)에 있다. 그래서 dashboard 는 `tasks` 를 직접 읽는 SQL 을 쓰지 않는다 — overview R1 의 예시("dashboard 가 여러 테이블 집계")는 허용이지 요구가 아니다. dashboard 는 자기 테이블·포트가 없다(overview §3.1).
- **범위 파라미터**(README §3): `workspaceId`·`projectId` 는 각각 접근 가능해야 한다 — 아니면 404(존재하지 않는 것과 같은 본문), 형식 오류는 400 `VALIDATION_FAILED`(`INVALID_FORMAT`). 둘 다 주면 교집합이다. 접근은 되지만 보관된 프로젝트를 `projectId` 로 주면 **200·빈 결과**다 — 보관 프로젝트는 집계에서 빠지고(FR-029·FR-244), 404 는 "없음·접근 불가"에만 쓴다. `getProjectDashboard` 는 계약대로 보관 프로젝트도 200. 다른 필터 ID(`assigneeId`)는 일치가 없으면 빈 결과.
- **한 시점**: 한 응답의 숫자는 서로 맞아야 한다 — Σ `byStatus.count` = Σ `byAssignee.taskCounts.total` = `taskCounts.total`, overview 의 `myTasks` 각 수 ≤ `allTasks` 의 같은 수. 한 문장으로 못 하면 그 조회만 `@Transactional(readOnly = true, isolation = REPEATABLE_READ)`(ADR-011 §3.3 — 읽기 전용이라 1020 이 나지 않는다).
- **임박 창 하나**: overview·`TaskSummary`·`TaskCounts`·마감 알림은 같은 `TaskSettings.dueSoonDays`(`taskflow.task.due-soon-days`)를 쓴다 — P7-T01 이 테스트로 묶어 ADR-012 §8 #4 를 닫는다.
- **프런트**: 지연 일수·임박 표시는 서버 `today`(overview 응답) 기준 — 브라우저 날짜로 계산하지 않는다(D-007). 진행률은 서버 값을 반올림만 한다(TS-07). 새 패키지 없음(차트 라이브러리 포함). 갱신은 ADR-006 §3.3 표대로 120초 폴링 + 포커스.
- **성능**: 대표 규모 시드는 `database/seed/`(NFR-121 — 형식은 database-engineer 가 정하고 `perfTest` 가 같은 컨테이너의 새 DB 에 적재한다). 기존 `PerformanceSeed`(시나리오별 작은 시드)는 그대로 둔다. 작업자 측정은 다른 빌드와 겹쳐 잠정이고, 판정 수치는 게이트에서 Queen 이 다시 잰 값이다. P6-S-02 는 P7-T01 2단계가 고친다 — 같은 파일(`JdbcTaskQueryRepository`)을 한 작업자만 고치게. 실제 브라우저 대량 렌더는 P7-T04 가 기록만 한다(게이트 아님 — 느리면 수정 라운드 또는 Phase 8).
- **진행 규칙**: 동시 작업자 최대 3(D-064 와 같은 이유), 전부 git worktree(메인 트리는 Queen 검증용). E2E 는 한 번에 한 작업자만(포트·`taskflow_e2e` 하나 — D-058).

## D-080 · Phase 6 보안 검토 2단계(P6-T06 — 댓글·댓글 첨부) 결과 결정 · Accepted · 2026-11-02
CRITICAL/HIGH 0, 권한 우회·데이터 노출 0. MEDIUM 1·LOW 2(`security-review.md` P6-9). 새 보안 테스트 3 클래스 22개(댓글 매트릭스 7행 × 13열·접근 회수·알림 수신자 조작·삭제 표면·CSRF 우회 4방식·실제 Tomcat 413/400/415 ↔ 404), 가드 깨뜨려 보기 23회.
- **P6-S-04(MEDIUM) — 댓글 목록 한 응답에 크기 상한이 없다**(최상위 ≤100 × 대댓글 ≤500 × 본문 ≤10,000자 — 실측: 스레드 1개 14.5 MB·할당 86 MB, 12개 174 MB·할당 1 GB, `size=100` 이면 약 1.6 GB. 가입자 누구나 개인 워크스페이스에서, 공유 프로젝트에서는 VIEWER 도 만들 수 있다). 결정 = **응답 상한**(P5-S-04·D-069 원칙 — 데이터 상한이 아니다): `listComments` 는 스레드마다 대댓글의 **앞쪽 일부**(작성순, 서버 설정 `taskflow.collaboration.reply-preview-size` 기본 5)만 `replies` 로 싣고 `CommentThread.replyCount`(전체 수 — 삭제 자리 표시 포함, ≤500)를 더한다. 나머지는 **새 오퍼레이션 `listCommentReplies`**(`GET /comments/{commentId}/replies` — 페이지, `createdAt` 오름차순 → `id` 고정, 권한은 `listComments` 와 같음 — 읽을 수 없으면 404(무작위 ID 와 같은 본문), 대댓글 ID 면 빈 페이지, 삭제된 최상위 댓글의 대댓글도 돌려줌). 최악 응답 ≈ 최상위 100 × (1 + 5) × 약 33 KB ≈ 20 MB(바이트 상한·레이트 리밋은 Phase 8). **계약 변경(Queen 승인)**: 오퍼레이션 88 → 89(계약 README §15.1 41번째 추가), `CommentPage` 스키마, `CommentThread.replyCount`(필수). 프런트: 스레드에 "답글 N개 더 보기"(새 오퍼레이션), 잘린 스레드에 답글을 달면 그 스레드를 펼친다. 대댓글 5개 이하인 보통 스레드는 화면이 그대로다.
- **P6-S-05(LOW) — `org.springframework.web` DEBUG 가 거부된 입력값을 원문으로 남긴다**(정책을 어긴 비밀번호, 깨진 JSON·숫자 비밀번호, 10k 를 넘는 댓글 본문, `/auth/csrf` 응답의 CSRF 토큰, **128자를 넘긴 재설정 토큰** — 진짜 토큰 뒤에 무엇을 붙인 값이면 진짜 토큰이 남고 여전히 유효해 계정을 넘겨받을 수 있다). 기본 INFO 에서는 없다. 결정 = 지금 고친다(값싸고 권고가 FIX-PROBE F2 로 확인됨): `application.yml` 에서 해당 로거(`ExceptionHandlerExceptionResolver`·`HandlerMethod` — 정확한 이름은 작업자가 확인)를 INFO 로 고정(상위를 DEBUG 로 켜도 지켜진다), `CsrfTokenResponse.toString` 가림. 운영 로깅 정책 전반은 Phase 8.
- **P6-S-06(LOW) — JSON 의 짝 없는 서로게이트가 검증을 통과한 뒤 드라이버가 `?` 로 바꿔 저장**(댓글·Task 제목/설명·이름들, 비밀번호 `\ud800`·`?`·`\udfff` 가 같은 값). 결정 = 지금 고친다(D-063 "조용히 바꾸지 않는다" — 같은 계열 P4-S-02 도 그 Phase 에 고침): 본문의 **모든 문자열 값**(트리로 받는 사용자 정의 필드 값 포함)에 짝 없는 서로게이트가 있으면 400 `VALIDATION_FAILED`(`INVALID_FORMAT`, 위치 = 속성 경로) — 계약 README §7 에 규칙 추가. 쿼리·경로·multipart 파일명은 해당 여부를 작업자가 확인(파일명은 D-076 이 Cs 를 지운다).
- **관찰 판정**: 지운 댓글의 첨부 파일명이 활동 이력에 남는 것(`ATTACHMENT_ADDED`·`ATTACHMENT_DELETED`)은 계약 `TaskActivity` 대로 — D-046(본문 비노출)을 파일명까지 넓히지 않는다(활동 이력은 감사 성격, 지울 정책은 P2 데이터 보존과 함께). JSON 중복 키는 마지막 값, VIEWER 가 댓글 첨부로 Task 첨부 100칸을 채울 수 있음(MANAGER 가 댓글을 지우면 풀린다), 댓글 스팸 → 알림 폭주는 쓰기 레이트 리밋(Phase 8)에서 다시 본다.
- **수정 라운드**: P6-FIX-B2(백엔드 — 계약 패치를 첫 커밋으로, S-04·S-05·S-06, 재현 테스트 3개 뒤집기, 새 오퍼레이션의 보안 매트릭스) ∥ P6-FIX-F2(프런트 — 같은 계약 패치, "더 보기" UI). 백엔드 테스트의 응답 스키마 검증기(`ContractValidator`) 때문에 `replyCount` 필수 계약은 백엔드 구현과 함께 main 에 들어간다(계약만 먼저 올리면 main 이 빨강).
- **구현 확정(P6-FIX-B2·F2 → main `70ae28f`..`0ec4daf`, E2E `576f264`)**: 미리보기 수 `taskflow.collaboration.reply-preview-size`(1~100 밖이면 기동하지 않는다 — 환경 변수 `TASKFLOW_COLLABORATION_REPLYPREVIEWSIZE`), 미리보기·`replyCount` 는 **한 문장**(파생 표의 `ROW_NUMBER()`·`COUNT(*) OVER`)이고 `listComments` 문장 수는 그대로 7, `listCommentReplies` 는 6문장 고정. 목록·미리보기·대댓글 페이지 문장은 **`FORCE INDEX`**(목록 인덱스 + `users` PRIMARY) — 힌트 없이 작은 팀·낡은 통계에서 `users` 를 먼저 읽어 모든 댓글을 훑는 계획(0.7~1.3 s)을 실측했다(D-071 방식). S-05 는 `org.springframework.web.servlet.mvc.method.annotation.ExceptionHandlerExceptionResolver`·`org.springframework.web.method.HandlerMethod` 를 INFO 로 고정. S-06 은 Jackson 모듈 하나(문자열·enum·맵 키 역직렬화기를 감싸고 `JsonNode` 트리도 검사 — 정상 쌍은 그대로). 프런트: "답글 N개 더 보기"(en 단수형 "Show 1 more reply"), 펼침은 로컬 상태, 받는 동안 `aria-disabled`(Mantine `loading` 은 네이티브 `disabled` 로 초점을 잃게 해서 쓰지 않음), 실패하면 같은 버튼이 "다시 시도", 받은 뒤 처음 새로 보인 답글에 초점(사용자가 초점을 옮겼으면 빼앗지 않음), 잘린 스레드에 답글을 달면 펼친다, 대댓글 쿼리 키는 댓글 키 아래. E2E-10 에 긴 스레드 단계(Queen — 실제 서버의 5건 + `replyCount`, 키보드 "더 보기" → 7건·여섯째 초점, 펼치기 전후 axe; 미리보기 10 으로 띄우면 빨강). 백엔드 작업자가 S-06 마무리 중 **주간 사용량 한도**로 멈춰 Queen 이 남은 테스트를 돌리고 커밋한 뒤 가드 3가지(판정 무력화 16·트리 검사 제거 4·키 검사 제거 1 빨강)를 확인했다. 미검증: 쿼리·multipart 텍스트 파트의 서로게이트(JSON 이스케이프가 없어 해당 없음으로 본다).

## D-079 · Phase 6 수정 라운드 P6-FIX-B1 결과·확정 사항 · Accepted · 2026-11-02
- **P6-S-01 조치**: `AttachmentService` 가 소프트 삭제(`delete`·`softDeleteByComment`) 뒤 지금 트랜잭션에 `TransactionSynchronization.afterCommit` 을 걸어 파일을 지운다 — 롤백이면 남긴다(먼저 지우면 "메타데이터만 있고 파일 없음"), 지우기 실패는 첨부 ID·저장 키만 WARN(파일명 없음)·응답 불변(이미 커밋), 트랜잭션 동기화가 없으면 `IllegalStateException`. 재현 테스트는 `Phase6UploadAttackSecurityTest#p6s01DeletedAttachmentBytesLeaveTheDiskOnceTheDeletionCommits`(올리기·지우기 105회 뒤 남은 파일·바이트 0)로 뒤집혔다. 함께 고친 경쟁: 다운로드가 권한 판정 뒤 삭제 커밋과 겹치면 404(살아 있는 첨부의 파일이 없으면 그대로 500), `LocalFileStorage.open` 은 채널 하나로 크기·내용을 읽는다(연 뒤 지워져도 끝까지 읽히고 스트림이 새지 않는다).
- **overview E7 의 범위(Queen 승인)**: E7 은 되돌릴 수 없는 부수효과를 **이벤트로 넘길 때** `@TransactionalEventListener(AFTER_COMMIT)` 는 infrastructure 에만(AR-11c)이라는 규칙이다. **자기 모듈 포트의 정리**(지운 첨부의 파일 삭제)는 application 이 `TransactionSynchronization` 을 직접 등록해도 된다 — 조건: 포트 호출만, DB 를 쓰지 않음, 예외는 잡아 로그(Spring 은 `afterCommit` 의 예외를 커밋 뒤인데도 호출자에게 던져 응답이 500 이 된다). 이벤트 + 리스너 한 쌍을 더 만드는 것은 구현이 하나인 간접층이라 택하지 않았다.
- **P6-S-03 조치**: Connector/J **3.5.11**(`build.gradle` `ext['mariadb.version']` — Boot BOM 속성 `<mariadb.version>`, D-002 의 유일한 BOM 덮어쓰기 예외) + JDBC URL `allowLocalInfile=false`(application·application-prod, 테스트의 직접 URL 4곳 — `MariaDbTestContainer.DRIVER_SAFETY_OPTIONS`). `LocalInfileRefusalIntegrationTest`: 서버 `@@local_infile = 1`(MariaDB 기본 ON — `taskflow.cnf` 미설정)에서 같은 URL 의 `allowLocalInfile=true` 대조 연결은 적재 성공, 앱 풀 연결은 오류 4166(능력 미통지), **중간자 프록시**가 파일 요청(0xFB)을 보내면 드라이버가 "Possible malicious server" 로 거부하고 0 바이트, 드라이버 ≥ 3.5.11. 3.5.11 에서도 `InstantCodec` 은 JVM 기본 시간대로 저장한다(특성 테스트) → D-007a 의 `JdbcValues.utc()` 그대로. E2E 는 `start-api.ts` 가 `TASKFLOW_DB_NAME` 만 넘기고 기동마다 jar 를 다시 만들어 자동 반영.
- **체크리스트 검증 공백 6건(ADR-008·012 §8 — Queen 의 읽기 전용 대조)**: `AttachmentUploadIntegrationTest#namesAndPartTypesClaimedByTheClientCannotSmuggleAType`(PDF 의 `.png` 위장·위조 `image/png` 파트)·`#nonRasterPreviewsAre422WithoutServingTheBytesInline`(ZIP·PDF·DOCX·TXT), `AttachmentUploadLimitHttpIntegrationTest#csrfAndAuthenticationAlsoComeBeforeBodyErrors`(실제 Tomcat — 본문 오류 5종 × Task·댓글), `AttachmentLimitIntegrationTest#stateConflictsAreJudgedBeforeTheCountLimits`(409 가 422 보다 먼저), `NotificationSqlStatementCountIntegrationTest#unreadCountIsACountOfTheRowsNotAStoredCounter`, ArchUnit **AR-16a**(`@Scheduled` 는 `<모듈>.infrastructure.scheduling` 에만)·**AR-16b**(그 패키지는 같은 모듈 application·shared·JDK·Spring 스케줄링/컨텍스트·slf4j 와 `@ConditionalOnBooleanProperty` 의 `boot.autoconfigure.condition` 에만 의존). 새 테스트 27, 가드 깨뜨려 보기 B1 쪽 6 + 공백 6 모두 빨강(작업자). **Queen 재실행은 current-status.**
- **남긴 위험**: 고아 파일(커밋 직후 지우기 전 종료·지우기 실패·이동 ↔ 커밋 사이 종료 — D-076) 정리는 P2, 용량 상한·업로드 레이트 리밋·운영 DB TLS 는 Phase 8(D-078). Windows 는 열린 파일을 못 지워 고아가 남는다(대상 아님).

## D-078 · Phase 6 보안 검토 1단계(P6-T06 — 첨부·알림·활동 이력) 결과 결정 · Accepted · 2026-11-02
CRITICAL/HIGH 0, 권한 우회·데이터 노출 0. MEDIUM 2·LOW 1(`security-review.md` Phase 6 절). 댓글은 2단계에서 본다.
- **P6-S-01(MEDIUM) — 지운 첨부의 파일이 디스크에 남아 "올리기 → 지우기" 반복으로 디스크를 채울 수 있다**(Task 100 상한은 삭제되지 않은 첨부만 센다, 용량 상한 없음). 결정: **첨부 삭제(`deleteAttachment`)와 댓글 삭제 연쇄(`softDeleteByComment`) 모두 커밋 뒤 파일을 지운다**(`afterCommit` — 메타데이터는 소프트 삭제 그대로, 파일 삭제 실패는 로그만 남기고 응답에는 영향 없음, 고아 파일 청소는 P2). D-025 의 "물리 정리는 P2"를 **삭제 시점의 파일 삭제는 지금, 남은 고아 정리만 P2**로 정정한다. 사용자·워크스페이스 용량 상한과 업로드 레이트 리밋은 Phase 8(쓰기 레이트 리밋과 함께).
- **P6-S-03(MEDIUM) — `mariadb-java-client` 3.5.10 의 OSV 권고 4건**(가장 큰 것은 악성·중간자 DB 서버가 `LOCAL INFILE` 로 API 호스트의 파일을 읽는 문제 — 3.5.11 에서 수정). 결정: **3.5.11 로 올린다**(Maven Central 존재 확인 — 2026-10-21 게시, Boot BOM 관리 버전을 덮어씀 → D-002 표에 고정 사유와 함께 기록) + **JDBC URL 에 `allowLocalInfile=false`**(앱은 이 기능을 쓰지 않는다 — 앱·Testcontainers·E2E 모두). 운영 DB 연결 TLS(`sslMode`)는 Phase 8(devops).
- **P6-S-02(LOW) — 마감 알림 작업이 500건 청크마다 후보 창 전체를 다시 정렬**(Task 4만 개 3.3 s, 알림이 0건인 재실행도 같은 비용). 사용자 요청 경로가 아닌 백그라운드 작업이라 지금 고치지 않고 **Phase 7 성능 시나리오에 넣는다**(권고: (상태 분류, 날짜) 쌍마다 `id` 순으로 한 번만 훑기).
- **관찰(결함 아님)**: 파일명 문자 집합 이름에 특정 낱말을 넣으면 그 요청이 413 으로 분류됨(요청자 자신의 상태 코드 — 영향 없음), 21MB 초과 요청은 Tomcat 이 본문을 다 읽지 않고 끊어 클라이언트가 413 을 못 받을 수 있음(임시 파일은 남지 않음 — D-075 의 위험과 같음), 지운 첨부의 파일명·제거된 사람의 이름이 활동 이력에 남음(계약대로 — 댓글 첨부는 2단계에서 판단), 배정·해제를 반복하면 매번 새 알림(사건마다 유일한 키 — 의도), MockMvc 에서만 나던 `?sort` 500 은 실제 Tomcat 에서 400(테스트 도구의 가공물). Java SCA 는 처음으로 OSV 공개 API 에 Maven 좌표만 보내 조회했다(코드·데이터 미전송).

## D-077 · Phase 6 백엔드 collaboration(P6-T02) 중 확정한 것 · Accepted · 2026-11-02
- **판정 순서**: 작성 = 404 → 409 `PROJECT_ARCHIVED` → 409 `TASK_ARCHIVED` → 422 `INVALID_PARENT_COMMENT`(없음·다른 Task·답글·남의 댓글이 같은 본문) → 409 `COMMENT_DELETED`(부모 삭제 — 참조 판정이 삭제 판정보다 먼저, D-065 원칙) → 422 `LIMIT_EXCEEDED`. 수정 = 404 → 403 → 409 `PROJECT_ARCHIVED` → 409 `TASK_ARCHIVED` → 409 `COMMENT_DELETED` → 409 `VERSION_CONFLICT`. 삭제 = 404 → 403 → 409 `PROJECT_ARCHIVED` → 409 `TASK_ARCHIVED` → 이미 삭제면 204(멱등 — 단 보관 판정이 먼저) → 409 `VERSION_CONFLICT`. 댓글 첨부 업로드 = D-076 순서(작성자가 아니면 403 이 삭제 409 보다 먼저).
- **잠금 순서(최종)**: 댓글 쓰기 = 프로젝트 행 공유 → Task 행 **공유**(task 공개 API `TaskComments` — 소속 확인 뒤, `FORCE INDEX (PRIMARY)`) → 댓글 행 배타(답글은 부모 행) → (삭제) 첨부 행 배타(`softDeleteByComment` — Task 행을 다시 잡지 않는다) → 활동 이력 → 감사. 댓글 첨부 업로드 = 트랜잭션 밖 본문 판정 → 잠그지 않는 404·403 → 파일 이동 → 트랜잭션 {프로젝트 공유 → Task 행 **배타**(attachment) → 댓글 행 배타} — 공유를 쥔 채 배타로 다시 잡는 승격이 없다(일부러 넣으면 실제 1213 교착이 재현됨 — 경쟁 테스트 9종 × 8회로 확인).
- collaboration 은 `tasks` 행을 직접 잠그지 않는다 — task 의 새 공개 API `TaskComments` + 포트 `TaskCommentLockRepository` + 어댑터 `JdbcTaskCommentLockRepository`(관례 이름 — Queen 승인). 표시용 읽기 조인(작성자 이름 — users, R1)은 그대로.
- **본문**: 원문 그대로 저장(앞뒤 공백을 지우지 않는다 — 계약에 정규화 규칙이 없음, Task 제목과 다름), 공백뿐이면 400 `REQUIRED`, 길이는 10,000 코드 포인트까지. 같은 본문으로 수정하면 변경 없음(`version`·`editedAt` 유지 — D-055). 삭제는 `version` + 1·`updated_at` 갱신·본문 NULL. 본문을 담는 요청·응답·도메인 객체의 `toString` 은 길이만 찍는다(D-046). 감사 `COMMENT_DELETED` 의 details 는 `taskId`·`traceId` 만.
- 404 본문은 경로마다 하나(`/comments/{id}…` = `Comment was not found.`). 수정·생성 응답도 첨부를 한 번 조회한다(코드 경로 하나). 삭제된 댓글은 첨부를 묻지 않고 `[]`.
- **문서 차이**: 테스트 클래스는 `collaboration.CommentAccessIntegrationTest` 등(testing-strategy §4·§6.9 의 `security.CommentAccessSecurityTest` 이름과 다름 — 정정 대상).
- **남긴 위험**: `org.springframework.web` 을 DEBUG 로 켜면 Spring 의 `ExceptionHandlerExceptionResolver` "Resolved […]" 로그에 검증 실패한 거부 값(댓글 본문·비밀번호 정책 위반 값 등)이 그대로 남는다(기본 INFO 에서는 없음 — P6-T06 판정·조치 대상). 알림 리스너의 FK 검사가 프로젝트 행 다음에 `users` 행을 공유 잠금해 ADR-011 전역 순서(users → projects)와 어긋나지만 교착 경로는 찾지 못했다.

## D-076 · Phase 6 백엔드 attachment(P6-T01) 중 확정한 것 · Accepted · 2026-11-02
- **multipart 는 핸들러 선택 전에 해석**(`resolve-lazily: false`): 그래서 413 `PAYLOAD_TOO_LARGE`·400 `MALFORMED_REQUEST`(깨진 multipart)가 경로 ID 형식 오류·없는 경로의 404 보다 **먼저**다(CSRF 403·인증 401 은 그보다 먼저) — 실제 HTTP 로 고정, 계약 README §2.2 예외 항목(D-052 해소). 부수 효과: 인증·CSRF 를 통과한 multipart 요청은 21MB 까지 임시 파일로 받는다(Spring 기본 동작 — 수용). `max-request-size` 21MB 고정, 요청 상한 ≤ 파일 상한이면 기동하지 않는다.
- **Tomcat 파트 헤더 상한 4KB**(`server.tomcat.max-part-header-size` — **Queen 승인**): Boot 4.1.2 기본 512B 는 3바이트 한글 파일명 약 140자부터 413 으로 거부해 계약(255자까지 받고 넘으면 확장자를 보존해 자름)과 달랐다. 회귀 = `AttachmentUploadLimitHttpIntegrationTest`(한글 150자 201, 300자 → 255자로 잘림 — 설정을 빼면 빨강 확인).
- **업로드 처리**: 저장은 **트랜잭션 밖에서만** 부를 수 있다(안에서 부르면 `IllegalStateException`). 판정 순서 = 400·413·415(본문) → 404·403(파일 이동 전, 잠그지 않음) → 파일 이동 → 트랜잭션 { 409 `PROJECT_ARCHIVED` → 409 `TASK_ARCHIVED` → (댓글 첨부면 댓글 행 `FOR UPDATE` → 409 `COMMENT_DELETED`) → 422 댓글 10 → 422 Task 100 → INSERT + `ATTACHMENT_ADDED` } → 실패하면 옮긴 파일을 지운다. 잠금은 **Task 행이 댓글 행보다 먼저**(이력 INSERT 의 FK 검사가 Task 행을 공유 잠금하므로 반대 순서면 교착).
- **collaboration 용 공개 API**(코드가 정본 — `attachment.application`): `AttachmentService.storeForComment(actorId, UploadedFile, CommentAttachmentTarget)`(트랜잭션 밖), `softDeleteByComment(actorId, taskId, commentId)`(MANDATORY — 첨부마다 `ATTACHMENT_DELETED` 이력, 감사 로그는 호출자의 `COMMENT_DELETED` 가 덮는다), `AttachmentQueryService.listByComments(taskId, commentIds)`(권한 판정 없음 — 호출 전에 Task 읽기 권한 확인, 한 문장), collaboration 이 구현하는 콜백 `CommentAttachmentTarget`(`resolveTaskId` 404·403 / `lockForUpload` 409 `COMMENT_DELETED` / `notFound`). P6-T02 는 Task 의 보관 판정·잠금이 필요하면 task 에 **새 공개 API 파일**(`task/application/TaskComment*`)을 만든다(첨부 전용 `TaskAttachments` 를 빌려 쓰지 않는다).
- **세부**: 다른 이름의 파일 파트 400 `UNKNOWN_FIELD`, `file` 파트 둘 이상 400 `INVALID_FORMAT`, 텍스트 파트(`_csrf` 포함)는 무시(서블릿 API 에서 쿼리 파라미터와 구별되지 않는다), 경계 없는 본문은 파트 0개로 해석돼 400 `REQUIRED`. 텍스트 다운로드 `Content-Type` 은 `text/plain;charset=UTF-8`(저장값은 매개변수 없음 — D-073). 확장자 거부 목록 = 계약의 21개는 항상 + 설정으로 더할 수만 있음. OOXML = `[Content_Types].xml` + `word/`·`xl/`·`ppt/` 중 정확히 하나, 깨진 ZIP 은 ZIP. 서식 문자(Cf)와 짝 없는 서로게이트(Cs)도 지운다(testing-strategy U-06 의 "U+202E 는 지우지 않는다"는 계약·D-050 과 어긋난 문구 — 정정 대상). 감사 `ATTACHMENT_DELETED` 의 details 는 `taskId`(+`commentId`)만(파일명 없음). 다운로드는 Range 를 무시하고 항상 200 전체(`InputStreamResource`). 404 본문은 경로마다 하나로 고정(첨부 경로 `Attachment was not found.`).
- 통합 테스트 첨부 저장소 = JVM 하나에 임시 디렉터리 하나(공용 `support.IntegrationTest` 의 `@DynamicPropertySource` — 작업자가 범위 밖으로 고친 것을 Queen 승인, 컨텍스트가 갈라지지 않는다).
- **남긴 위험**: 파일 이동과 커밋 사이에 프로세스가 죽으면 고아 파일·`.staging` 잔여(정리는 P2, 기동 시 청소 없음). E2E 용 API 는 `TASKFLOW_STORAGE_DIR` 을 지정하지 않으면 작업 디렉터리의 `./data/attachments` 에 쓴다(P6-T05 가 임시 경로로 지정). 이미지 치수 상한 없음(D-073 — U-11 미검증), 악성 파일 검사 없음(ADR-008 운영 과제).

## D-075 · Phase 6 프런트 협업(P6-T04) 중 확정한 것 · Accepted · 2026-11-02
- **업로드는 XHR**(`src/api/upload.ts`): fetch 는 업로드 진행률을 주지 않는다. 기존 클라이언트와 같은 규칙 — 상대 경로 `/api/v1` 만, CSRF 토큰은 `X-XSRF-TOKEN` **헤더로만**(본문 `_csrf` 없음 — D-012a), 쿠키에 토큰이 없으면 먼저 받고 403 `CSRF_INVALID` 면 새 토큰으로 **한 번만** 다시 보낸다, 401 은 전역 처리로 로그인 화면. 취소는 `abort`.
- **형식 판정은 서버만**: 파일 선택에 `accept` 를 두지 않는다(`.html`·`.svg` 도 서버 415 까지 가서 안내를 받는다). 크기는 20MB(20 × 1024 × 1024 바이트)를 넘으면 보내기 전에 413 과 같은 문구로 막는다(판정은 여전히 서버 — 화면은 편의). 413 은 응답이 problem 형식이 아니어도(프록시의 HTML) 상태 코드로 판단한다.
- **화면 상태는 URL 에**: Task 상세 `tab=activity`·`commentPage`·`activityPage`, 알림 `page`·`unreadOnly`. 새 댓글은 그 글이 들어간 마지막 페이지로 옮겨 초점을 준다. 삭제 자리표시는 작성자·시각 없이 "삭제된 댓글입니다."만. 첨부 목록은 Task 첨부와 댓글 첨부를 함께 — 댓글 것은 "댓글 첨부"로 표시.
- **폴링은 알림 배지만**(60초, 숨은 탭에서 멈춤, 다시 보이면 즉시 조회 — ADR-006 §3.3): Task 상세 댓글의 30초 폴링은 ADR-006 에서 아직 Proposed 라 넣지 않았다.
- 활동 이력은 `USER` 가 아닌 원인만 따로 한 줄로 표시하고, 참여자 교체 뒤에도 다시 불러온다. 읽지 않은 알림은 배경색 대신 왼쪽 막대 + "읽지 않음" 텍스트(연한 배경에서 링크 대비 여유가 없었다).
- **남긴 위험**: 실제 백엔드 연동(multipart·`Content-Disposition` 파일 이름·미리보기 헤더)은 E2E(P6-T05)에서 처음 확인한다. 서버가 본문을 다 읽기 전에 413 으로 연결을 끊으면 브라우저가 네트워크 오류로 보고할 수 있다(20MB 사전 거부가 대부분 먼저 막는다). Mantine 토스트 닫기 버튼에 접근 이름이 없다(원래부터 — Phase 8). 주 메뉴의 "알림" 링크와 헤더 배지가 같은 이름이다. 댓글·첨부·활동 이력 키가 Task 상세 키 아래라 Task 를 저장할 때마다 함께 다시 받는다(D-064 규칙대로 — 비용 수용).

## D-074 · Phase 6 백엔드 notification·활동 이력(P6-T03) 중 확정한 것 · Accepted · 2026-11-01
- **`TaskAssigneeChanged(taskId, projectId, previousAssigneeId, newAssigneeId, actorId, taskVersion, activityId)`**: overview 의 6필드에 dedupe 재료 `activityId` 를 더했다. 발행 지점 = 배정 활동 이력 행 **직후**(생성의 담당자 지정 — `CREATED` 행, `updateTask` 의 담당자 변경 — `ASSIGNEE` 행)이고, 구성원 제거·VIEWER 강등의 해제도 `newAssigneeId = null` 로 발행한다(담당자가 바뀐 모든 쓰기에서 같은 사실 — 리스너가 거른다). 뒤 항목의 이력 쓰기가 실패하면 알림도 함께 롤백된다(E-17 두 방향 확인).
- **task 공개 API `TaskNotificationQueries`**(D-064 의 milestone 선례): `references(taskIds)`(Task·프로젝트 요약), `audience(projectId, taskId)`(담당자 + 참여자), `dueCandidates(…)`(마감 작업 후보 — 담당자 시간대의 오늘, `TaskPolicies` 의 임박·지연 판정, `dueSoonDays` 는 대시보드와 같은 설정).
- **모두 읽음·하나 읽음은 지금 보이는 알림만**: ADR-012 §3.7 의 "본인의 읽지 않은 알림 전부"를 좁혀, 접근을 잃은 프로젝트의 알림은 바꾸지 않는다(모두 읽음 = 보이는 것 + `created_at ≤ 요청 시각`, 숨겨진 알림의 읽음 처리 = 404). 다시 구성원이 되면 그 알림은 미읽음으로 다시 보인다.
- **응답 표현**: 알림의 Task 요약 상태 카테고리는 코드 문자열(AR-07 — notification → workflow 의존 불가, `TimelineMilestoneView.status` 선례 — JSON 은 계약과 같다), 행위자 표시 이름은 users 테이블 읽기 조인(R1 — identity 에 묶음 조회 API 가 없다; 제안: `UserQueryService.summaries(ids)`), 활동 이력의 이전/이후 값은 저장한 JSON 원문 그대로(`@JsonRawValue` — 다시 해석하면 NUMBER 정밀도·지수 표기가 깨진다).
- **삽입 수 세기**: Connector/J 에서 `INSERT … ON DUPLICATE KEY UPDATE id = id` 의 갱신 수는 "찾은 행 수"라 실제 삽입 수가 아니다 → 새로 만든 ID 가 남아 있는 수로 센다. 한 문장 안에서 (수신자, 키) 순으로 넣고 후보 조회 인덱스는 `FORCE INDEX` 로 고정(D-071 방식).
- **스케줄 스위치**: `taskflow.notification.due-reminder.enabled`(기본 켜짐 — `@ConditionalOnBooleanProperty`, 환경 변수 `TASKFLOW_NOTIFICATION_DUEREMINDER_ENABLED=false`), 주기 `fixed-delay` 15m·`initial-delay` 1m. **테스트 전체에서 끈다** — 공용 `support.IntegrationTest` 에 `@DynamicPropertySource` 한 줄(작업자가 범위 밖으로 고친 것을 Queen 승인 — 모든 통합 테스트가 상속해 컨텍스트 캐시가 갈라지지 않는다). ⚠ E2E 용 API 는 이 스위치가 켜진 채 뜬다 — 3일 안 마감 + 담당자가 있는 E2E Task 에 실행 중 `TASK_DUE_SOON` 이 생겨 배지 숫자가 흔들릴 수 있다(P6-T05 가 `start-api.ts` 에서 끄거나 마감일을 멀리 둔다).

## D-073 · Phase 6(협업) 계획 결정 — 모듈 분할·이음매·첨부 세부·알림 키 · Accepted · 2026-11-01
- **분할(overview §3.1·T7·T8)**: attachment(P6-T01 — `attachments`·`FileStorage`·형식 판별·미리보기/다운로드) → collaboration(P6-T02 — 댓글 4 오퍼레이션 + **`POST /comments/{id}/attachments` 도 collaboration 이 처리**하고 attachment 의 공개 API(`storeForComment`·`softDeleteByComment`·`listByComments`)를 부른다 — 댓글 작성자 검증이 필요하므로, AR-07: collaboration → attachment), notification + task 활동 이력 조회(P6-T03 — `listTaskActivities` 는 `task_activities` 소유자인 task, 알림은 `TaskAssigneeChanged`(task 가 발행 — P6-T03 이 추가)·`CommentCreated`(collaboration 이 발행) 구독 + 마감 임박·지연 스케줄 작업).
- **이음매(Queen 이 계획 커밋에 둔다)**: 이벤트 `collaboration.application.event.CommentCreated(commentId, taskId, projectId, authorId, parentCommentId, parentAuthorId)` — 발행자(P6-T02)와 구독자(P6-T03)를 병렬로 만들 수 있게. 필드를 바꾸면 두 쪽을 함께 고친다.
- **attachment → task 는 task 의 새 공개 API 로**(D-064 의 milestone 선례 — 새 파일만, 이름 `TaskAttachment*`): Task 의 프로젝트·보관 여부 판정, 활동 이력 `ATTACHMENT_ADDED`·`ATTACHMENT_DELETED`. 첨부 삭제의 감사 로그는 `shared` 의 감사 기록기(기존)로.
- **ADR-008 의 Proposed 항목 확정**: 형식 판별은 **자체 시그니처 판별**(추가 의존성 없음 — Tika 기각 이유는 ADR-008 §4), 저장 키 `<aa>/<bb>/<attachmentId>`(UUID 의 무작위 끝자리 — §3.2), 파일 I/O 는 DB 트랜잭션 밖에서 임시 파일 → 판정 → 원자적 이동, 실패하면 임시 파일·옮긴 파일 정리(§3.3). **이미지 치수 상한(§3.6)은 MVP 에 넣지 않는다** — 계약에 없는 거부이고, 서버는 이미지를 디코드하지 않아 서버 측 위험이 없다(브라우저 쪽은 미리보기를 눌러야 열린다) — 위험 수용, Phase 8 재검토.
- **`contentType` 은 매개변수 없이 저장**한다(`text/plain`·`text/csv` 등 — 계약 설명과 DB CHECK `ck_attachments__content_type_format` 가 `;` 를 허용하지 않는다. ADR-008 §3.4 표의 `; charset=utf-8` 은 저장값이 아니다). 텍스트 다운로드 응답 헤더에 charset 을 붙일지는 구현에서 정해 기록.
- **multipart**: 깨진 multipart 400 `MALFORMED_REQUEST`(D-049 — 지금 500), 크기 초과 413 `PAYLOAD_TOO_LARGE`, 413 과 경로 404 의 실제 순서를 테스트로 고정해 계약 README §2.2 에 예외로 적는다(D-052). CSRF 는 헤더 전용(D-012a — 이미 전역).
- **알림 dedupe 키·작업(ADR-012 의 Proposed 확정)**: `TASK_ASSIGNED` = `task_assigned:<taskId>:<activityId>`(D-052), `TASK_COMMENTED` = `commented:<commentId>`, `COMMENT_REPLIED` = `replied:<commentId>`, 마감 키는 D-026·README 그대로. 지연 알림 회수 창 7일, 작업 주기 `fixedDelay` 15분·`initialDelay` 1분(설정값 — 테스트에서는 꺼 두고 서비스를 직접 부른다), 보존(삭제) 작업은 MVP 에 없다(ADR-012 §3.9 — P1 이후). 삽입은 `INSERT … ON DUPLICATE KEY UPDATE id = id`(ADR-012 §3.4).
- **진행 규칙**: 동시 작업자 최대 3(D-064 와 같은 이유). `application.yml` 은 P6-T01(multipart·첨부 절)과 P6-T03(알림 작업 절)이 각자 자기 절만 고치고 Queen 이 병합한다.

## D-072 · Phase 5 게이트(P5-T08) 결정 — 받아들인 것·미룬 것 · Accepted · 2026-11-01
게이트 통과(current-status "Phase 5 게이트" 표 — Queen 재실행 main `23b1c4f`). 아래는 결함이 아니라고 판단해 받아들이거나 다음 단계로 미룬 것이다.
- **의존성 순환 판정 문턱 32 유지**: 깊이 33 부터 프로젝트 간선 전체를 한 번 읽어 판정 시간이 약 60 → 113 ms 로 뛴다(P5-T07). 64 로 올리면 밀집 그래프 54~69 ms 지만 깊고 가는 사슬이 3~4 ms 늘어난다. 측정한 모든 경우 HTTP p95 121 ms 이하라 지금은 바꾸지 않는다 — Phase 7 대표 규모 성능 시나리오에서 다시 본다.
- **응답 압축 없음 → Phase 8**(devops·backend): 활성 2,000 Task 의 보드 1.88 MB·타임라인 2.21 MB 가 비압축이다. 로컬 측정에는 영향이 없지만 실제 네트워크에서는 전송 시간이 클 수 있다.
- **워크스페이스 구성원 추가의 대상 사용자 행 잠금 유지**(D-071 전수 조사의 남김 1): 사용자당 소속 100 상한이 워크스페이스를 가로지르는 불변식이라 그 행을 잠가야 셀 수 있다. ADMIN 권한·레이트 리밋 뒤에서만 일어나고 가입 여부는 설계상 이미 422 로 드러난다(D-053).
- **화면이 먼저 막는 서버 오류의 문구**: 일정 대화상자·드래그가 시작 > 마감을 보내기 전에 막아 서버 `INVALID_SCHEDULE` 문구가 화면에 나오는 경로가 없다 — 수용(서버 판정은 통합 테스트와 E2E 의 API 단계가 지킨다).
- **접근성 잔여 → Phase 8 전수 점검**: Mantine 대화상자의 landmark(moderate)·열린 메뉴·드롭다운의 `region`(moderate)·사용자 메뉴 등 열린 Mantine Menu 의 `aria-required-children`(critical — 열린 상태에서만, 원래부터), 간트 경고 낭독의 콜론 앞 공백(사소), 마일스톤 연결 MultiSelect 드롭다운이 "연결" 버튼을 가림(Mantine 기본).
- **실제 브라우저 대량 렌더 미측정 → Phase 7/8**: 2,000 카드 보드(jsdom 3.1 s — 카드마다 Mantine Menu, 느리면 메뉴 지연 생성), 수천 화살표 간트. Firefox·WebKit 은 Phase 8.
- **개발 DB 의 e2e 잔재 130건**(2026-10-25, D-058 이전): 개발 데이터라 에이전트가 지우지 않는다.

## D-071 · Phase 5 보안 수정 라운드(P5-FIX-B1)에서 확정한 것 · Accepted · 2026-11-01
- **실행 계획 고정**: `subtask_count` 집계 문장(`parent_task_id IN (…)` + `GROUP BY`)과 타임라인 간선 문장에 `FORCE INDEX` 로 인덱스를 고정한다 — 힌트 없이 MariaDB 가 기울어진 통계(`nulls_equal`·`eq_range_index_dive_limit` 200)로 전체 훑기·기본 키 순 훑기를 고르는 것을 실측(D-069 "통계에 기대지 않는다"). 인덱스 이름을 바꾸는 마이그레이션은 이 문장도 함께 고쳐야 한다(테스트 "응답마다 고정된 집계 한 문장"이 잡는다).
- **간선 응답 상한 5,000** 은 `TaskPolicies.MAX_TIMELINE_DEPENDENCIES` 상수(기존 `MAX_VIEW_TASKS` 2,000 과 같은 방식 — D-069 의 "설정값"을 상수로 확정). Task 상한이나 간선 상한 중 하나라도 넘으면 `truncated=true`.
- **순환 판정**: 새 간선의 후행에서 단계별(한 단계 한 문장) 도달 탐색, 깊이 32 를 넘으면 프로젝트 간선을 두 열만 한 번 읽어 메모리에서 마무리(`ReachableSuccessors`). 재귀 CTE 는 서버 `max_recursive_iterations` 기본 1000 에서 잘리므로 쓰지 않는다. 최악(도달 1,994 Task·깊이 ~40)은 수정 전과 비슷한 시간(129~199 ms)이지만 할당은 63% 적다 — 깊이 문턱 조정은 P5-T07 측정 뒤.
- **쿼리 불리언**: 전역 `@InitBinder` 편집기(`shared.presentation.web.QueryBooleanBindingAdvice`)가 **원래 요청 값**으로 판정한다 — 변환기만으로는 Spring 이 관대한 기본 편집기로 되돌아가고 `defaultValue` 가 빈 값을 먼저 바꾸기 때문. `true`·`false` 외의 값·빈 값·이름만(`?archived`) → 400 `INVALID_FORMAT`(위치 = 파라미터 이름), 두 번 주면 첫 값. 비구성원·무작위 프로젝트에도 같은 400(쿼리 검사가 리소스 접근보다 먼저 — 존재 오라클 없음).
- **소속 확인 뒤 잠금**: 마일스톤 연결(`TaskMilestoneLinks.lockForLinking`)과 같은 결함이 `TaskService.create` 의 `parentTaskId` 에도 있어(남의 행 잠금을 기다림 — 실측) 같은 방식(잠그지 않는 소속 판정 → 확인된 ID 만 잠금)으로 고쳤다.
- **남은 같은 종류(P5-FIX-B2 로 고친다)**: workflow 의 `findActiveForShare` 가 요청의 `statusId` 를 소속 확인 없이 공유 잠금해, 다른 워크스페이스 상태 ID 로 `createTask`·`updateTask`·`changeTaskStatus` 를 보내면 그 행 잠금을 기다린다(P5-S-02 와 같은 오라클 — 실측). workflow 모듈 소유라 이 라운드에서는 보고만 했다. **→ P5-FIX-B2 로 조치**: `WorkflowQueryService.requireActiveStatus` 가 잠그지 않는 `findProjectId` 로 소속을 먼저 판정(아니면 422 `INVALID_STATUS`)한 뒤 확인된 한 행만 공유 잠금(`FORCE INDEX (PRIMARY)`), 같은 결함이 있던 상태 보관의 대체 상태(`replacementStatusId`)도 같은 경로로 — 보관은 프로젝트·상태 행을 배타 잠금한 채 기다렸으므로 그 프로젝트의 Task 쓰기까지 묶였었다. 잠금 SELECT 14문장 전수 조사(남김 1: 워크스페이스 구성원 추가의 대상 사용자 행 잠금 — 사용자당 소속 100 상한이 워크스페이스를 가로지르는 불변식이라 그 행을 잠가야 셀 수 있고, 대상은 정의상 아직 구성원이 아님).

## D-070 · Phase 5 프런트 간트·마일스톤(P5-T04) 중 확정한 것 · Accepted · 2026-11-01
- **간트 필터**: 보드와 같은 필터 바(담당자·미배정·우선순위·검색어, URL 유지, 잘못된 주소는 요청 전에 안내)를 둔다 — 계약 `getTimeline` 의 파라미터와 같은 의미.
- **일정 변경 실패**: 대화상자에서 저장한 경우 422·400 은 대화상자에 남아 입력칸 아래에 표시하고, 409·403·404 는 닫고 다시 읽은 뒤 안내한다. 드래그가 거부되면 **서버 응답 즉시** 막대를 되돌린다(재조회를 기다리지 않는다 — 가드 깨뜨려 보기로 찾은 결함을 고친 것). 겹치는 드래그는 보드와 같은 방식(롤백은 `useMutation` 옵션, 새로 고침은 마지막 요청 뒤 한 번).
- **마일스톤 연결의 409 흐름(D-047·D-065)**: 다른 마일스톤에 연결된 업무는 요청 **전에** 확인을 받는다("기존 마일스톤에서 해제하고 연결할까요?" → 해제 → 연결) — 정상 흐름에서는 409 가 나지 않는다. 경쟁으로 409 가 나면 고른 업무를 다시 읽고 다시 묻는다. 해제는 됐는데 연결이 거부되면 무엇이 해제됐는지 그대로 알린다(조용한 재배정 금지).
- **드래그 범위**: 마우스만(D-068 과 같음) — 터치·펜은 막대를 탭하면 일정 대화상자. 한쪽 날짜만 있는 업무는 이동만 되고 끝을 늘이지 않는다(1일 표시 — FR-102).
- **`truncated` 문구**: "일부 업무·의존성만 표시"(D-069 의 간선 응답 상한 포함). 숫자 5,000 은 문구에 넣지 않는다(설정값).
- **남긴 것**: 간트에서 의존성을 바로 추가하는 진입점은 없다 — 일정 대화상자의 "업무 상세 열기" → 상세의 의존 관계 섹션에서 추가(E2E-09 경로). 마일스톤 연결 대화상자의 MultiSelect 드롭다운이 열린 채 "연결" 버튼을 가린다(Mantine 기본 — Escape 로 닫힘). 스크린 리더 실제 낭독·수천 개 화살표 성능은 미측정.

## D-069 · Phase 5 보안 검토(P5-T06) 결과 결정 · Accepted · 2026-11-01
CRITICAL/HIGH 0, MEDIUM 2·LOW 3 CONFIRMED(`security-review.md` Phase 5 절). 다섯 건 모두 게이트 전에 고친다(수정 라운드 P5-FIX-B1).
- **P5-S-05(MEDIUM) — Task 요약의 `subtask_count` 상관 서브쿼리**: DB 통계에 따라 tasks 전체 훑기로 실행돼 활성 2만 Task 프로젝트의 보드가 44~58 s 였다(인덱스를 강제하면 20 ms). 결정: 응답에 담긴 Task ID 묶음에 대한 **별도 집계 한 문장**(`parent_task_id IN (…)` + `GROUP BY` — 하위 Task 인덱스를 타는 모양)으로 바꾼다. 실행 계획(통계)에 기대는 방식은 쓰지 않는다. 모든 Task 투영(리스트·보드·타임라인·상세)에 같게. 회귀: E-19 문장 수 + P5-T07 에 활성 2만 Task 시나리오.
- **P5-S-04(MEDIUM) — 타임라인의 간선·경고 배열에 상한이 없음**: Task 2,000 × 의존성 Task 당 100 이 허용하는 그래프(간선 98,725)에서 응답 40.8 MB, 512 MB 테스트 JVM OOM, 의존성 추가 1건 약 180 ms·109 MB 할당. 결정: (a) `Timeline.dependencies` 에 **응답 상한 5,000**(설정값 — 응답에 담긴 Task 사이의 간선을 의존성 `id` 순으로 앞에서부터), 넘으면 `truncated=true`, `warnings` 는 담긴 간선에서만 계산한다. 데이터 상한(프로젝트당 의존성 수)은 두지 않는다 — 보관된 Task 의 간선은 지울 수 없어(409 `TASK_ARCHIVED`) 오래된 프로젝트가 영구히 막힐 수 있고, D-048 A-04 의 "응답 상한이지 데이터 상한이 아니다" 원칙과도 맞춘다. 계약(`getTimeline`·`Timeline.truncated` 설명)과 README §4 상한 표를 함께 고친다(구조 변경 없음). (b) 의존성 추가는 판정에 필요한 두 열만 읽고(행 전체 매핑 금지) 순환 판정은 새 간선의 후행에서 도달 가능한 부분만 본다 — 같은 그래프에서 응답 시간·할당을 다시 재서 보고. (c) 쓰기 레이트 리밋·JSON 본문 크기 상한은 Phase 8(기존 결정).
- **P5-S-01(LOW) — 의존성 삭제 ↔ Task 보관 경쟁**(D-066 이 남긴 것): 결정: 의존성 **삭제도 프로젝트 행 `FOR UPDATE`**(추가와 같은 자리 — 403 판정 뒤)로 Task 보관(프로젝트 공유 잠금)과 직렬화한다. D-064·ADR-009 §3.2 의 "삭제는 잠금 없음"을 이것으로 정정한다. Task 행을 잠그는 방식은 보관 연쇄(부모 → 하위)와 순서가 엇갈려 교착할 수 있어 쓰지 않는다.
- **P5-S-02(LOW) — 마일스톤 연결이 남의 Task 행 잠금을 기다림**: 요청 ID 를 소속 확인 전에 `FOR UPDATE` 로 훑어 다른 워크스페이스 Task 의 잠금을 기다렸다(존재·사용 중 오라클). 결정: 잠그기 전에 **잠그지 않는 읽기로 소속을 먼저 판정**(422 `TASK_NOT_IN_PROJECT`)하고, 소속이 확인된 ID 만 `id` 순으로 잠근다. 요청 ID 를 그대로 잠그는 다른 곳이 있는지 함께 확인한다.
- **P5-S-03(LOW) — 쿼리 불리언이 `yes`·`on`·`1`·`TRUE` 를 true 로 받음**: 결정: D-063(JSON 엄격) 원칙을 쿼리 파라미터로 넓혀 **모든 오퍼레이션의 불리언 쿼리 값은 `true`·`false`(소문자 그대로)만** 받고, 그 밖의 값·빈 값은 400 `VALIDATION_FAILED`(`INVALID_FORMAT`, 위치 = 파라미터 이름)로 거부한다. 같은 파라미터를 두 번 주면 Spring 기본(첫 값) — 기록만. 계약 README 에 문구를 더한다. 프런트는 이미 `true`/`false` 만 보낸다.
- 재현 테스트(현재 동작을 단언한 녹색 테스트)는 수정과 함께 기대 동작으로 바꾸고, 각 수정은 가드 깨뜨려 보기로 확인한다. testing-strategy §6.9 의 클래스 이름 표는 실제(권한 매트릭스 한 클래스로 합침)에 맞춘다(qa — P5-T05 문서 정리).

## D-068 · Phase 5 프런트 리스트·칸반(P5-T03) 중 확정한 것 · Accepted · 2026-11-01
- **허용되지 않은 전환은 표시하되 막지 않는다**: 전환 규칙이 켜진 프로젝트에서 메뉴·드래그 중 대상 열에 "(이동 불가)" 텍스트/아이콘을 보이지만 선택·놓기는 막지 않는다 — 최종 판정은 서버(422 `TRANSITION_NOT_ALLOWED` → 원위치 + 안내, FR-068·FR-348). E2E-07 의 "금지 전환 시도"가 화면에서 가능하다.
- **잘못 고친 주소**: 계약 규칙(허용 정렬 필드·개수 상한·형식)으로 먼저 검사해 틀리면 요청을 보내지 않고 틀린 조건을 이름으로 알린다. "기본값으로 복구"는 틀린 조건만 지운다. 화면이 예측하지 못한 서버 400 은 `fieldErrors` 의 파라미터 이름으로 같은 안내를 낸다. 중복 값은 조용히 합치고 `page`·`archived` 는 다른 목록 화면처럼 너그럽게 읽는다(SCR-09).
- **드래그 범위(D-067 의 직접 구현)**: 마우스만 — 터치·펜은 스크롤을 유지하고 "상태 변경" 메뉴를 쓴다. 카드의 링크·버튼 위에서 누르면 드래그를 시작하지 않고, 5 px 이상 움직여야 시작한다. 드롭 애니메이션·드래그 중 낭독은 없고 결과만 낭독한다. 이동 뒤 포커스는 새 열의 그 카드(드래그였으면 스크롤 없음), 카드가 사라졌으면 그 열 제목.
- **문구**: `task:unassigned` = "미배정"(FR-062·AC-063 — 예전 "담당자 없음"), 뷰 내비 제목 = "프로젝트 보기". 리스트에는 상태 분류·마일스톤 필터 UI 를 두지 않는다(파라미터는 지원 — 마일스톤 화면이 `milestoneId` 로 쓴다).
- **함께 고친 것**: 프로젝트 폼 날짜에도 D-063 min/max, DATETIME 사용자 정의 필드 범위를 UTC 순간 기준으로 검사, `isIsoDate` 가 0~99년을 1900년대로 읽던 버그(`Date.UTC` → `setUTCFullYear`), `ErrorAlert` 제목·추가 내용·닫기, Task 쓰기 뒤 무효화 `refreshTaskViews` 를 모든 Task 투영으로(D-064 쿼리 키 규칙). Mantine Menu 의 초기 포커스 자리가 axe critical(`aria-required-children`)이라 상태 메뉴는 그것을 끄고 현재 상태 항목에 초기 포커스.
- **남긴 위험**: jsdom 측정으로 2,000 카드 보드 렌더 3.1~3.2 s(카드마다 Mantine Menu) — 실제 브라우저에서 느리면 메뉴를 처음 열 때 만드는 방식으로 바꿀 후보(E2E·성능에서 확인). 상태 30개 전환 표(체크박스 870) jsdom 렌더 1.1~1.3 s(Phase 4 인계 — 기록). 기존 사용자 메뉴 등 다른 Mantine Menu 는 열린 상태에서 같은 axe critical(원래부터 — Phase 8 접근성 전수 점검 대상).

## D-067 · 간트 렌더링·칸반 드래그 방식 (P5-T00 결과) · Accepted · 2026-11-01
- 간트: 자체 구현. 행·막대는 HTML 요소 — 차트 전체가 탭 정지 1개인 ARIA grid(로빙 tabindex), 막대 = `role="button"` +
  접근 이름 "제목, 기간(n일), 상태 이름", Enter/Space → 일정 대화상자(네이티브 날짜 입력, min/max D-063). 의존성 화살표만
  SVG 한 층(`aria-hidden` — 경고는 아이콘 + 텍스트 + `aria-describedby` 로 따로). 행 세로 가상화. 날짜는 UTC 일 번호
  정수(지역 `Date` 금지 — ADR-007 §3.6), 오늘 선은 서버 `Timeline.today`. 드래그는 Pointer Events + pointer capture, 후속
  작업을 같이 옮기지 않는다(D-022). 추가 패키지 없음.
- 칸반 드래그: 포인터 이벤트 직접 구현(열 사이 이동만 — FR-065), `elementsFromPoint` 로 놓을 열 판정, 가장자리 자동
  스크롤(활성 상태 30열 — FR-145), Esc 취소. 키보드·스크린 리더 경로는 카드의 "상태 변경" 메뉴(FR-064·K-3). 추가 패키지 없음.
- 근거(P5-T00 보고서): 간트 필수 4종 — 자체만 4/4(SVAR 접근성 탈락·무료판이 마커/일정 없음/충돌 표시를 끔, frappe 접근성·
  StrictMode 누수·브라우저 시계 오늘 선 탈락 + innerHTML XSS). 높음·중간 가중 점수 29 / 15 / 9. 2,000건 첫 렌더 51 / 197 /
  318 ms(CPU 4배 179 / 795 / 1,419 ms), lazy 청크 gzip 4.26 / 89.21 / 15.15 kB. 칸반 직접 구현은 성공·409·422·FR-068·
  30열 자동 스크롤·Esc·StrictMode·Playwright 드래그를 모두 통과, 1.48 kB. `@dnd-kit/react` 0.5.3 = 0.x·33.94 kB·설치 패키지 8,
  `@dnd-kit/core` 6.3.1 = Legacy 동결 + 카드 안 버튼 Enter 가로채기·놓은 뒤 가로 스크롤 초기화.
- 다시 볼 조건: 열 안 수동 정렬·터치 드래그가 요구가 되면 칸반 드래그 라이브러리 재평가, 간트에 기준선·자동 일정·자원 등이
  들어오면 간트 라이브러리 재평가(레지스트리 재실측 → D-002 고정).
- 영향: P5-T03 `package.json` 변경 없음(드래그 패키지 추가 허용 문구는 해당 없음). P5-T04 간트는 `features/timeline/**` 자체 코드.

## D-066 · Phase 5 백엔드 task(P5-T01) 중 확정한 것 · Accepted · 2026-11-01
- **의존성 추가 판정 순서**: 400 → 404(경로 Task 없음·읽을 수 없음) → 403(MEMBER 이상 — **잠금 전에**, VIEWER 가 프로젝트 행 배타 잠금을 잡지 못하게) → 프로젝트 행 `FOR UPDATE`(첫 **잠금** 문장 — 그 앞은 잠그지 않는 위치 찾기·접근 판정뿐. 배타 잠금이 `requireWritable` 의 공유 잠금보다 먼저 — 공유를 쥔 둘이 배타로 올리면 교착) → 409 `PROJECT_ARCHIVED` → 409 `TASK_ARCHIVED`(경로 Task) → 422 `TASK_NOT_IN_PROJECT`(선행 Task — 없음·다른 프로젝트·다른 워크스페이스가 같은 본문) → 409 `TASK_ARCHIVED`(선행 Task — D-065 원칙: 참조 판정이 보관 판정보다 먼저) → 409 `DEPENDENCY_ALREADY_EXISTS` → 422 `DEPENDENCY_CYCLE`(자기 참조 포함) → 422 `LIMIT_EXCEEDED`. **422 끼리는 순환이 상한보다 먼저**(ADR-009 §3.2 가 구현에 맡긴 것 — 순환 간선은 자리를 비워도 만들 수 없으므로 먼저 알린다). 중복·순환·개수는 프로젝트 간선 전부(보관 포함)를 한 번 읽어 메모리에서 판정.
- **의존성 삭제 판정 순서**: 404(경로 Task) → 404(이 Task 의 의존성이 아님 — 다른 Task·프로젝트의 의존성 ID 는 없는 ID 와 같은 본문) → 403 → 409 `PROJECT_ARCHIVED` → (다시 읽어) 409 `TASK_ARCHIVED` → DELETE(그 사이 지워졌으면 404). 리소스 접근이 역할보다 먼저라 VIEWER 가 없는 의존성을 지우면 404, 있는 것은 403. 삭제는 배타 잠금 없음(`requireWritable` 의 공유 잠금만) — **→ D-069 로 정정: 삭제도 프로젝트 행 `FOR UPDATE`(403 판정 뒤)**.
- **세부**: `changeTaskSchedule` 에서 날짜 속성을 빼면 그 경로에 400 `REQUIRED`(`null` 은 비움). `addTaskDependency` 의 `type: null` 은 400 `REQUIRED`, 모르는 값은 `INVALID_VALUE`. `changeTaskStatus` 는 같은 상태여도 `version` 을 먼저 본다(오래된 판이면 409 — `updateTask` 와 같은 순서). 계약이 순서를 정하지 않은 배열(`Timeline.dependencies`·`warnings`, `predecessors`·`successors`)은 의존성 `id` 오름차순(생성 순). 보드 카드는 공유 필터에 `status_id IN (열)` 범위를 더하고, `truncated` 는 상한 + 1 을 카드와 **같은 문장**으로 읽어 판정한다(개수 쿼리와 나누면 문장 사이에 어긋날 수 있다).
- **테스트 방식**: TS-08 의 결정적 잠금 테스트 차단기는 `LOCK IN SHARE MODE`(배타 차단기는 `requireWritable` 의 공유 잠금까지 막아 가드를 빼도 녹색 — testing-strategy TS-08 문구 정정 대상), 경쟁은 50회(AC-107 50회 ⊇ 카드 20회), L-11 대량 데이터는 SQL 픽스처(앱이 만들 수 있는 값만, 2,001번째 생성·보관·복원은 실제 API). ADR-009 §8 의 "REPEATABLE READ 로 바꾸면 실패" 확인 — 경쟁 테스트가 매 라운드 201 두 개로 빨강(잠금 뒤 최신 커밋을 읽는 READ COMMITTED 가 정확성의 일부).
- **남긴 위험(P5-T06·T07 검토 대상)**: 의존성 삭제와 Task 보관이 둘 다 프로젝트 공유 잠금만 잡아, 보관되는 순간에 삭제가 커밋될 수 있다(보관된 Task 에 `DEPENDENCY_REMOVED` 이력 — 무결성은 유지. Task 행을 잠그면 보관 연쇄와 교착 위험). 보드·타임라인은 여러 문장 읽기라 동시 쓰기 중 열 `taskCount` 와 카드가 잠깐 어긋날 수 있다. 의존성 추가는 프로젝트 간선 전부를 읽는다. 보드는 접근 판정을 세 번 한다(문장 수는 일정 — Phase 8 정리 후보).

## D-065 · Phase 5 백엔드 milestone 1단계(P5-T02) 중 확정한 것 · Accepted · 2026-11-01
- **연결 판정 순서**: 400(본문) → 404(마일스톤) → 403 → 409 `PROJECT_ARCHIVED` → 409 `MILESTONE_ARCHIVED` → 422 `TASK_NOT_IN_PROJECT`(하나라도 — 없음과 다른 프로젝트를 구분하지 않는다) → 409 `TASK_ARCHIVED` → 409 `TASK_ALREADY_IN_MILESTONE`. README §2.2 의 "409 → 422" 일반 순서와 달리 **참조 판정(422)을 보관 판정(409)보다 먼저** 둔다 — 다른 프로젝트 Task 의 보관 여부가 응답에 드러나지 않게(존재 비노출). 같은 원칙을 의존성 추가의 선행 Task 에도 적용한다(P5-T01). 이 마일스톤에 이미 연결된 Task 라도 보관됐으면 409(보관 Task 쓰기 — 멱등 200 아님).
- **해제 판정 순서**: 404(마일스톤) → 403 → 409 `PROJECT_ARCHIVED` → 404(연결 없음 — Task 가 없음·다른 프로젝트·다른 마일스톤이어도 같은 본문) → 409 `TASK_ARCHIVED`.
- **MANAGER 쓰기**: `PROJECT_ARCHIVED` 가 멱등 200 보다 먼저, `MILESTONE_ARCHIVED` 가 `VERSION_CONFLICT` 보다 먼저(workflow·customfield 와 같은 방식). 상태는 `COMPLETED` → `OPEN` 되돌리기 허용(FR-122 OPEN↔COMPLETED), 공백뿐인 설명은 null 로 저장(프로젝트와 같음).
- **연결·해제는 마일스톤 행의 `version`·`updatedAt` 도 바꾸지 않는다**(D-064 의 Task 행과 같은 이유 — 바꾸면 이름을 고치는 동시 요청이 쓸데없이 409). 응답 `Milestone` 은 `taskCounts` 만 갱신된다.
- 409 `TASK_ALREADY_IN_MILESTONE`·422 `TASK_NOT_IN_PROJECT` 는 `fieldErrors` 를 비운다(어느 Task 인지 표시하지 않음) — 화면은 연결 전에 `TaskSummary.milestone` 으로 다른 마일스톤에 연결된 Task 를 미리 알려 해제 → 연결을 안내하고, 경쟁으로 409 를 받으면 다시 읽어 안내한다(D-047).
- 마일스톤 쓰기는 **감사 대상이 아니다**(스키마 명세 §2.5 비고). 잠금은 D-064 그대로이며, Task 를 잠근 결과는 불투명한 핸들(`TaskMilestoneLinks.LockedTasks`)로 돌려받아 같은 트랜잭션이 잠근 Task 에만 이력을 남긴다(다시 잠그면 앞쪽 잠금을 빼도 가드 테스트가 녹색으로 남는 것을 실측).
- 확정된 경계(코드가 정본): SPI `task.application.spi.TaskMilestoneLookup` — `milestonesByTaskIds`(보관 마일스톤 포함)·`linkedTaskIds(projectId, milestoneId)`·`activeMilestones(projectId)`(마일스톤마다 연결 Task ID), milestone 이 쓰는 task 공개 API `TaskMilestoneLinks`(잠금·판정·`MILESTONE` 이력)·`TaskMilestoneStatistics`(Task ID 묶음별 집계, 요청자 시간대 "오늘").
- 남긴 것(2단계에서 정리): "오늘" 계산과 집계 판정식이 task 안에 두 벌(`TaskMilestoneStatistics`·새 JDBC 어댑터 ↔ `TaskViewAssembler`·`JdbcTaskQueryRepository.countsByProject`) → 한 곳으로. 쿼리 불리언 `archived=yes/on/1` 을 true 로 받는 것은 Spring 기본이며 기존 엔드포인트와 같다(보안 검토 P5-T06 에서 판단).

## D-064 · Phase 5(업무 뷰) 계획 결정 — 모듈 경계·잠금·진행 순서 · Accepted · 2026-11-01
- **task 는 milestone 테이블을 읽지 않는다**(overview §3.4 R1 — milestone → task 가 허용 방향이라 milestone 이 상위 모듈). `listTasks`·`getBoard`·`getTimeline` 의 `milestoneId` 필터, 모든 Task 투영의 `TaskSummary.milestone`, `Timeline.milestones` 는 조회 SPI `task.application.spi.TaskMilestoneLookup`(milestone 이 구현 — overview §3.3 T9·§4.2 E8, AR-15)으로만 채운다. D-057 의 "Phase 5 에서 실제 조인으로 바뀐다" 는 **SPI 가 돌려준 Task ID 집합으로 거른다**로 정정한다.
  - SPI 권장 형태(이름·시그니처는 구현자가 다듬되 E8 제약 ①~⑤ 유지): Task ID 묶음 → 연결 마일스톤 참조, (프로젝트, 마일스톤) → 연결된 Task ID 집합, 프로젝트 → 보관되지 않은 마일스톤(`dueDate` → `id`) + 마일스톤마다 연결된 Task ID.
  - `Milestone.taskCounts` 는 **task 가 센다**: SPI 구현은 task 를 `spi` 밖으로 되부를 수 없으므로(AR-15a) 연결 Task ID 만 넘기고, 타임라인은 task 가, `listMilestones` 는 milestone 서비스가 task 의 공개 집계 API 를 불러 같은 판정식(`Project.taskCounts` 와 같은 규칙 — D-015·D-026a)을 쓴다. 같은 시드에서 `Project.taskCounts`·`Milestone.taskCounts`·`Timeline.milestones[].taskCounts` 가 같은 값인지 테스트로 묶는다. milestone 은 identity 에 의존할 수 없으므로(AR-07 허용 목록: milestone → task·project·shared) 지연·임박 판정의 "오늘"(요청자 시간대)도 task 의 집계 API 가 요청자 ID 로 정한다.
- **milestone 이 Task 를 검증·잠금·이력 기록하는 길은 task 의 새 공개 application API**(W1 — `milestone_tasks` 는 milestone 이, `task_activities` 는 task 가 쓴다). milestone 은 `task.domain` 엔터티를 직접 다루지 않는다.
- **의존성·마일스톤 연결의 추가·삭제는 Task 행(`version`·`updatedAt`)을 바꾸지 않는다** — 관계 행만 바꾸는 증분 연산이다(계약 README §5 "잃어버릴 동시 변경이 없다"). 기록은 활동 이력(`DEPENDENCY_ADDED`/`DEPENDENCY_REMOVED` 양쪽 Task, `UPDATED`·`MILESTONE`)뿐이고, 화면은 관련 쿼리 무효화로 갱신한다.
- `TaskSummary.milestone` 은 연결된 마일스톤이 보관돼도 그대로 보인다(연결은 유지 — FR-123). 보관 마일스톤이 빠지는 곳은 기본 목록·`Timeline.milestones`(계약)뿐이다. `listTaskDependencies` 의 `scheduleConflict` 는 계약 정의(두 날짜 비교) 그대로 — 보관 여부와 무관하다(타임라인 `warnings` 는 응답에 보관 Task 가 없어 자연히 빠진다).
- **잠금 순서**(ADR-011 §3.4 — 프로젝트 → 프로젝트 안 설정 행(`milestones`) → Task 행 id 순): 의존성 추가 = 프로젝트 행 `FOR UPDATE` 가 첫 문장(ADR-009 §3.2), 삭제는 잠금 없음(**→ D-069 로 정정: 삭제도 프로젝트 행 `FOR UPDATE`**). 마일스톤 생성·복원 = 프로젝트 행 `FOR UPDATE`(활성 500 상한), 수정·보관 = 프로젝트 공유 → 마일스톤 행 `FOR UPDATE`, 연결 = 프로젝트 공유 → 마일스톤 행 `FOR UPDATE` → Task 행 `FOR UPDATE`(id 순) → 기존 연결 재확인 → INSERT(`milestone_tasks` 기본 키 위반은 409 `TASK_ALREADY_IN_MILESTONE` 최후 방어선 — 500 금지), 해제 = 프로젝트 공유 → 마일스톤 행 → Task 행. `changeTaskStatus`·`changeTaskSchedule` 은 `updateTask` 와 같은 경로(상태 행 공유 잠금 → Task 행, 전환 검사 `TransitionPolicy.assertAllowed` — D-061).
- **간트 렌더링 방식·칸반 드래그 라이브러리**는 P5-T00 스파이크 결과로 Queen 이 정해 별도 D-번호로 기록한다(ADR-009 §4.2 결정 절차 — 선택 버전은 D-002 에 고정). 그 전에는 간트 UI 코드를 쓰지 않는다.
- **진행 규칙**: 동시 작업자 최대 3(사용량 한도로 작업자가 함께 멈추면 재로딩 비용이 크다 — current-status 위험 표). 백엔드 두 작업은 같은 Gradle 프로젝트라 하나는 git worktree. 마일스톤 배선(위 SPI 를 task 조회에 연결)은 P5-T01 커밋 뒤 한 단계로 몰아 task 파일 동시 수정을 없앤다. 성능 태그 분리·`perfTest`(testing-strategy P-14) 를 Phase 5 에 넣는다.

## D-063 · Phase 4 보안 검토(P4-T05) 결과 결정 · Accepted · 2026-10-31
- **P4-S-01(LOW, CONFIRMED) — JSON 스칼라 강제 변환을 전역에서 끈다**: Jackson 기본값이 계약 타입과 다른 입력을 받아들였다(`version:"0"`, `version:0.9` 버림, `position:1.5`, `category:2` enum 서수, `fieldType:0`, `required:1`/`"true"`, `name:123`, `decimalPlaces:3.7`, `enforceTransitions:"true"` — 11/11 2xx). 권한·검증 우회는 없었으나(녹색 가드 테스트) 계약·testing-strategy TS-09 위반이고 enum 서수는 Java 선언 순서에 묶인다. 결정: **모든 오퍼레이션**(Phase 2~4)에서 문자열 ↔ 숫자·불리언, 숫자 → 문자열, 소수 → 정수, 숫자 → enum 을 거부 → 400 `VALIDATION_FAILED`(그 속성 경로, `INVALID_FORMAT`). 전역 Jackson 설정(Boot 4·Jackson 3 의 정확한 이름은 수정 작업자가 실측)으로 하고, 강제 변환 테스트를 Phase 2·3 대표 필드로 넓힌다.
- **P4-S-02(LOW, CONFIRMED) — 날짜·시각 값을 조용히 바꾸지 않는다**: `0000-01-01T00:00:00Z` → `0001-01-01T00:00:00Z`(Connector/J), `23:59:60Z` → `23:59:59Z` 로 저장됐다. 결정: 모든 날짜(`DATE`)·시각(`DATETIME`) 입력 — 사용자 정의 필드 DATE·DATETIME 과 Task `startDate`·`dueDate`(이후 마일스톤 등도 같은 규칙) — 은 MariaDB 지원 범위 **1000-01-01 ~ 9999-12-31**(시각은 `23:59:59.999999Z` 까지)만 받는다. 범위 밖 → 400 `VALIDATION_FAILED`(`OUT_OF_RANGE`), 윤초 `:60` 등 실재하지 않는 시각 → 400 `INVALID_FORMAT`. 경로는 D-060(사용자 정의 필드는 `customFieldValues.<제출한 fieldId>`). 계약 설명에 범위를 적는다(설명만 — 스키마 변화 없음, Queen 승인).
- **수용·유지**: 새 엔드포인트의 응답 시간 존재 오라클은 P3-S-02 와 같은 성격이라 같은 판단(D-059). 워크스페이스 ADMIN 은 프로젝트의 명시 역할이 VIEWER 여도 설정을 쓸 수 있다 — D-013 의 암묵 MANAGER 그대로(바꾸려면 제품 결정). 계약 `UserCustomFieldValue.user` 설명의 "빠진 사용자도 이름을 보여 줌"은 D-041 P-03(구성원 제거 시 값 삭제)과 어긋나므로 설명을 정정한다.
- **기록**: 개발 의존성 `npm audit` moderate 15(모두 `minimatch` GHSA-g3hv-75wg-m249 → eslint 계열, 운영 의존성 0 — `--force` 는 깨지는 변경이라 보류, Phase 8). Java SCA 는 여전히 미검증. 옵션·값·정의 쓰기 사이 교착은 분석상 순환 없음(UNVERIFIED — 부하 재현 안 함).
- **수정 라운드(P4-FIX-B1)에서 확정한 것**:
  - 설정: `spring.jackson.mapper.allow-coercion-of-scalars: false`·`deserialization.accept-float-as-int: false`·`datatype.enum.fail-on-numbers-for-enums: true`(Boot 4.1.2 속성 메타데이터·Jackson 3.1.7 실측). 속성으로 안 되는 두 가지 — 숫자·불리언 → 문자열(`LogicalType.Textual` 강제 변환 Fail), 공백 문자열 → null(`setAcceptBlankAsEmpty(false)`) — 와 엄격 `LocalDate` 역직렬화기는 `shared.presentation.web.JsonInputConfiguration`(`JsonMapperBuilderCustomizer`).
  - enum: 숫자 서수 → `INVALID_FORMAT`, 허용 목록 밖 문자열 → `INVALID_VALUE`. enum 앞뒤 공백(`" DONE"`)은 Jackson 이 다듬어 받는다 — 같은 상수라 수용.
  - 정수 값인 소수 `1.0` 도 거부한다(JSON 토큰 기준) — 유지. JSON Schema 상 integer 로 유효하지만 JS 직렬화는 `1` 로 보내므로 클라이언트 영향이 없다(계약 설명에 명시).
  - 빈 문자열 `""` 은 더 이상 null 로 바뀌지 않아 `INVALID_FORMAT` 이다(G19 의 `Nulls.FAIL` 은 이제 명시적 `null` 경로를 지킨다).
  - 날짜·시각: `shared.domain.DateTimeTexts`(순수 Java) 하나로 원문 문자열을 STRICT ISO 로 판정한다(`Instant.parse` 가 `:60`·`24:00` 을 접던 것 제거). 연도는 4자리만이라 10000 년은 형식 위반, `OUT_OF_RANGE` 는 0000~0999 년. 형식 검사가 범위보다 먼저. 부수 효과로 고친 것: 확장 연도(`+10000-01-01`)·에포크 일 수 날짜가 내던 **500**(MariaDB 1292) → 400, 시각이 붙은 날짜(`2026-10-31T10:00:00`)를 시각만 버리고 저장하던 것 → 400. 프로젝트 날짜·마일스톤(Phase 5) 날짜도 같은 전역 역직렬화기를 쓴다.
  - ~~**쿼리 필터 `dueBefore`·`dueAfter` 는 범위 검사 제외**~~ (**Superseded by D-086** — 연도 10000 이상에서 결과가 뒤집혀 쿼리 날짜도 STRICT·범위 검사): 저장하지 않고, 범위 밖이어도 결과가 논리적으로 맞으며 500 이 없다(실측). D-063 의 "모든 날짜 입력" 은 요청 **본문**의 저장되는 값을 뜻한다.
  - 앞으로 요청 DTO 에 `Instant` 필드가 생기면 `DateTimeTexts.utcDateTime` 기반 엄격 역직렬화기를 반드시 단다(Jackson 기본은 숫자 epoch 를 받고 윤초를 접는다).
  - 프런트 후속(Phase 5 — 날짜 입력이 늘어나는 업무 뷰 때): 날짜 입력 `min="1000-01-01" max="9999-12-31"`, DATETIME 은 계정 시간대 → UTC 변환 뒤 연도로 Zod 검사. 지금은 서버 400 `OUT_OF_RANGE` 가 해당 입력에 일반 문구로 보인다(`isIsoDate` 는 0100~0999 년을 통과시킨다).

## D-062 · Phase 4 백엔드 customfield(P4-T02) 중 확정한 것 · Accepted · 2026-10-31
- **보관 옵션 판정 = "활성 옵션 + 그 Task 가 이미 가진 옵션"**(SINGLE_SELECT·MULTI_SELECT). 계약 원문("보관된 옵션은 **새로** 선택할 수 없고 이미 저장된 값의 표시는 유지된다" — `archiveCustomFieldOption`·옵션 스키마, ADR-004 "새로 선택 불가")을 따르고 D-021 의 "쓰기 시 활성 옵션만 허용"을 이렇게 정밀화한다. 보관 옵션을 새로 지정하면 그대로 422 `CUSTOM_FIELD_OPTION_INVALID`(AC-165). 이유: 엄격하게 읽으면 보관 옵션 값을 가진 MULTI_SELECT 에 옵션 하나를 더하려 해도 보관 옵션을 먼저 빼야 한다. 판정 근거는 서버에 저장된 값이라 무결성·권한 영향 없음. 프런트(P4-T03)도 같은 규칙(사전 차단 없음, 뺀 보관 옵션은 다시 고를 수 없음).
- **조회 SPI `customfield.application.spi.CustomFieldUserLookup`**: customfield 는 identity 에 의존할 수 없어(AR-07) USER 값의 표시 이름을 SPI 로 얻고, task 의 `CustomFieldUserLookupProvider` 가 `TaskRepository.displayNames` 로 구현한다(카드 범위 밖 새 파일 1개, Queen 승인 — 의존 방향 task → customfield).
- **잠금**: 필드 정의 쓰기(생성·수정·보관·복원)는 모두 프로젝트 행 `FOR UPDATE`(형제 위치를 다시 매기므로) → D-052 가 수용했던 "필드 보관 ↔ 값 쓰기" 경쟁은 직렬화로 해소. 옵션 쓰기는 프로젝트 공유 잠금 → 필드 행 `FOR UPDATE`(ADR-011). 옵션 보관 ↔ 그 옵션 선택 경쟁은 잠그지 않는다 — 보관 옵션을 가리키는 값 1건이 생길 수 있으나 무결성 위반이 아니다(D-052 와 같은 판단). 잠금 테스트의 blocker 는 공유 잠금으로 쥔다(배타 잠금이면 FK 검사 때문에 가드를 빼도 기다려 빨강이 나지 않는다 — 실측).
- **계약이 정하지 않은 세부**: 위치는 목표가 넘치면 끝·복원하면 활성의 끝, 보관된 옵션의 `position` 수정은 형제를 다시 매기지 않는다, 생성 때 처음 옵션은 나열 순서(`position` 이 있으면 그 자리). `settings` PATCH 는 키 단위 병합(`{}` = 변경 없음), 응답 `settings` 는 `multiline`·`decimalPlaces` 두 키를 항상. 선택형이 아닌 필드에 옵션 추가 422 는 `fieldErrors` 빈 배열. NUMBER 응답은 지수 표기 없이 끝의 0 제거(`5.000000000` → `5`). 응답 순서: `options` 활성 먼저 → `position` → `id`, Task `customFieldValues` 는 활성 필드만 필드 위치 순, MULTI_SELECT 값은 옵션 순서. 수정에서 `version` 만 보내면 400(`field: null`, `REQUIRED`).
- **D-060 보완 확인(테스트로 고정)**: UUID 가 아닌 `fieldId` → Jackson 단계에서 `customFieldValues[<i>].fieldId` + `INVALID_FORMAT`, 422 의 `fieldErrors[].code` 규칙(`REQUIRED`/`INVALID_VALUE`).
- **N+1**: `listTasks` 값 8종 + USER 이름에서 20·100행 모두 6문장, `listCustomFields` 필드 5·50개 모두 3문장. Task 응답마다 SQL 1문장(USER 값이 있으면 2문장) 증가.
- **남긴 것**: (1) 전역 Jackson 문자열 강제 변환 — JSON 문자열 `"1"` 이 `Long version` 으로 받아진다(testing-strategy TS-09 의 기대와 다름, 전부터 있던 전역 설정) → P4-T05 보안 검토·Phase 8 에서 판단. (2) Phase 6 활동 이력 API 가 저장된 JSON 을 다시 직렬화하면 NUMBER 가 지수 표기로 돌아간다 → 원문 그대로 내보내기 권장. (3) `TaskActivityRecorder.customFieldUpdated` 의 "Phase 3 에서는 불리지 않는다" 주석은 낡음.

## D-061 · Phase 4 백엔드 workflow(P4-T01) 중 확정한 것 · Accepted · 2026-10-31
- **`project_settings` 쓰기는 project 모듈의 공개 API 로**: `project.application.ProjectSettingsService.get / updateEnforceTransitions`(+ `ProjectSettings`·포트·JDBC 저장소 — 카드 범위 밖 새 파일 4개, Queen 승인). `project_settings` 는 project 소유 테이블이라(overview §3.1) workflow 가 직접 UPDATE 하면 W1(쓰기 소유권, §3.4) 위반이다. 의존 방향은 workflow → project 한쪽뿐(순환 없음 — ArchUnit).
- **D-059 해소**: 기본 상태 조회·잠금은 유일 키 `(project_id, default_marker)` 로 **한 행만**(`findDefaultForShare` 가 프로젝트의 상태 행 전부를 공유 잠금하던 것 제거, 옛 쿼리에서 먼저 실패한 회귀 테스트로 확인).
- **상태 보관(`archiveWorkflowStatus`) 판정 순서**: 자기 자신을 대체로 지정 400 → 404 → 403 → `PROJECT_ARCHIVED` → 이미 보관이면 200(멱등 — version 검사 생략, README §215) → `VERSION_CONFLICT` → `LAST_ACTIVE_STATUS` → `INVALID_DEFAULT_STATUS` → 대체 상태 `INVALID_STATUS` → `STATUS_REPLACEMENT_REQUIRED`. 계약이 정한 것은 `LAST_ACTIVE_STATUS` → `INVALID_DEFAULT_STATUS` 뿐이고 나머지는 README §2.2(본문 400 → 접근 404 → 역할 403 → 409/422)·overview §4.3 을 따랐다. 대체 상태는 남은 Task 가 없어도 보내면 검증한다(잘못되면 422).
- **상태 보관의 연쇄**: 검증 뒤 보관 UPDATE 직전에 `workflow.application.event.WorkflowStatusArchiving(projectId, statusId, replacementStatusId, actorId)` 를 동기 발행 → `task.TaskStatusArchivingHandler` 가 **보관되지 않은** Task 만 대체 상태 열의 끝으로(원래 열 안 순서 `position` → `id` 유지) 옮기고, Task 마다 `version` 증가·`completedAt` 갱신·활동 이력 `cause=STATUS_ARCHIVED`(보관 Task 는 원래 상태 유지 — D-046). 그 상태를 가리키던 전환 규칙 행은 지우고, 지웠으면 `project_settings.version` 을 1 올린다(오래된 화면의 전체 교체 PUT 이 409 가 되게 — 계약에 없는 동작, 계약 설명 보강 대상). 상태 보관은 감사 로그를 남기지 않는다(스키마 명세 §2.5 에 이벤트 없음).
- **위치**: 활성 상태의 `position` 은 생성·이동·보관 뒤에도 항상 0..n-1. 다시 매겨지는 형제의 `version` 은 그대로, 요청 대상만 오른다.
- **잠금 순서(ADR-011 §3.4 보강 대상)**: 상태 생성·수정·보관과 전환 규칙 교체 = 프로젝트 행 `FOR UPDATE` → 상태 행 `FOR UPDATE` → (보관) 대체 상태 공유 잠금 → Task 행(id 순). 상태 행을 잠그는 문장은 기본 키·유일 키로 한 행만. 프로젝트 행 배타 잠금이라 Task 쓰기(프로젝트 행 공유 잠금)·활성 30 상한 경쟁과 직렬화된다.
- **기본 상태 동시 지정**: 현재 기본 상태가 경쟁 대상이면 뒤 요청은 409 `VERSION_CONFLICT`(앞 요청이 그 상태의 기본을 해제하며 version 을 올림 — 조용히 덮어쓰지 않는다). 수정의 `isDefault` 는 `true` 만(계약 `const: true`, `false` 는 400).
- **400 필드 경로**: 생성 `isDefault`(DONE/CANCELLED 와 함께), 보관 `replacementStatusId`(자기 자신), 같은 상태 사이 전환 `transitions[<i>].toStatusId`(모두 `INVALID_VALUE`), 목록 안 중복 `transitions`(`DUPLICATE`). 전환 규칙 GET 은 `(fromStatusId, toStatusId)` 순.
- **전환 강제**: `workflow.application.TransitionPolicy.assertAllowed(projectId, from, to)`(트랜잭션 안에서만) — `updateTask` 의 상태 변경에 적용, 생성·보관 이동에는 미적용. **Phase 5 `changeTaskStatus` 도 이것을 부른다.** 출발 상태는 잠근 뒤 version 을 다시 본 판의 상태.
- **테스트 관찰(testing-strategy TS-04 메모 대상)**: 상태 지정 쪽의 상태 행 공유 잠금(A-07 안쪽 방어선)은 배리어 경쟁 루프로는 드러나지 않는다(상태 보관이 프로젝트 행을 먼저 잠가 실제 요청끼리는 이미 직렬화) — 별도 연결로 상태 행만 잠그는 결정적 테스트에서만 보인다(가드 G5).
- **남긴 것**: Task 가 많은 상태 보관은 Task 마다 UPDATE + 이력 INSERT(2N 문장)이고 그동안 그 프로젝트의 Task 쓰기가 멈춘다 → Phase 7 성능 시나리오·일괄 처리 후보. task 복원 경로의 `lockStatusesForShare` 는 한 행만 잠금을 테스트로 확인했으나 `FORCE INDEX (PRIMARY)` 고정 권장. 기존 `WorkflowStatusIntegrationTest`·`ProjectPublicApiIntegrationTest` 의 SQL 상태 보관은 API 로 바꿀 정리 후보.

## D-060 · 사용자 정의 필드 오류 위치(`fieldErrors[].field`)의 정본 — 문서 간 불일치 정리 · Accepted · 2026-10-31
- **문제(P4-T03 작업자 보고)**: AC-168(b·d)·AC-172·AC-175(d~f)·AC-176(b·c), testing-strategy(TS-05·TS-13·§13.5 프런트 RTL·요약표 24), requirements-v1(입력 오류 경로 예·SCR-14 상태)이 400 `VALIDATION_FAILED` 의 위치를 `customFieldValues.<fieldKey>` 로 적었다. 계약(`FieldError.field`·`CustomFieldValueInput`)·README §2.1·ADR-004·D-050·D-057 과 현재 백엔드(`task.presentation.rest.CustomFieldValueInputs`)는 접근 확인 전 오류에 `customFieldValues.<제출한 fieldId>` 를 쓴다.
- **결정 — 계약과 D-050 이 정본이다.** 파생 문서를 계약에 맞춘다.
  - **400 `VALIDATION_FAILED`**(값 형식·길이·범위·개수·중복 — `fieldType` 판별 유니온만으로 판정하므로 프로젝트 접근 확인 **전**, 검사 순서 V-19): `customFieldValues.<제출한 fieldId>`. 아직 해석 전이라 이 프로젝트의 필드여도 `fieldKey` 가 아니다.
  - **422 — 해석 뒤 판정**(`CUSTOM_FIELD_NOT_IN_PROJECT`·`CUSTOM_FIELD_TYPE_MISMATCH`·`CUSTOM_FIELD_OPTION_INVALID`·`CUSTOM_FIELD_VALUE_INVALID`): 이 프로젝트의 필드(보관 포함)면 `customFieldValues.<fieldKey>`, 해석되지 않으면(없음·다른 프로젝트) `customFieldValues.<제출한 fieldId>`.
  - **422 `CUSTOM_FIELD_REQUIRED`**(빠진 필수 필드): 항상 `customFieldValues.<fieldKey>`.
  - **항목에 `fieldId` 가 없거나 알 수 없는 속성**: 가리킬 `fieldId` 가 없으므로 배열 경로 — `customFieldValues[<i>].fieldId`(`REQUIRED`)·`customFieldValues[<i>].<속성>`(`UNKNOWN_FIELD`) (D-057).
- **근거**: 400 단계에서 `fieldKey` 를 쓰려면 접근 확인 전에 필드를 조회해야 해 검사 순서(404 → 400)와 존재 은닉(D-050)을 깬다. 계약·README·ADR-004·백엔드는 이미 이 규칙이다. 프런트는 자기가 보낸 `fieldId` 와 정의의 `fieldKey` 를 모두 알므로 두 경로를 같은 입력에 대응시키고, 배열 경로는 필드 묶음 전체 오류로 보인다.
- **영향**: 위 AC·testing-strategy·requirements-v1 문구 정정(코드·계약 변경 없음). testing-strategy Q-18 은 D-050 으로 해소. P4-T02(customfield 백엔드)·P4-T03(프런트)·P4-T04(E2E)가 이 규칙을 따른다.
- **보완(같은 날, 문서 정정 작업자 제안 수락)**:
  - `fieldId` 가 UUID 형식이 아니면(예: `"abc"`) 가리킬 필드가 없는 경우와 같게 배열 경로 `customFieldValues[<i>].fieldId` + `INVALID_FORMAT`. 제출 문자열을 그대로 경로에 넣으면 같은 모양의 `fieldKey` 경로와 구별되지 않는다(`"abc"` 는 유효한 `fieldKey`). 반대로 `fieldKey` 패턴(`^[a-z][a-z0-9_]{1,49}$`)에는 `-` 가 없어 UUID 경로와 `fieldKey` 경로는 모양만으로 갈린다. P4-T02 가 테스트로 고정한다.
  - 화면(SCR-14): `fieldKey` 경로인데 폼에 그 입력이 없으면(예: 폼을 연 뒤 새로 생긴 필수 필드의 `CUSTOM_FIELD_REQUIRED`) 필드 묶음 전체 오류로 보이고 필드 정의를 다시 조회한다.
  - 422 와 함께 오는 `fieldErrors[].code`(P4-T03 제안): `CUSTOM_FIELD_REQUIRED` → `REQUIRED`(TS-06), `CUSTOM_FIELD_NOT_IN_PROJECT`·`CUSTOM_FIELD_TYPE_MISMATCH`·`CUSTOM_FIELD_OPTION_INVALID`·`CUSTOM_FIELD_VALUE_INVALID` → `INVALID_VALUE`(Phase 3 자리 표시 코드와 같음). 프런트 문구는 문제 `code` 로 정하므로 이 값에 기대지 않는다. P4-T02 가 단언한다.
  - 미룬 것: 계약 `CustomFieldValueInput` 설명(400 `DUPLICATE` 바로 뒤의 `fieldKey` 문장이 400 도 `fieldKey` 로 읽힘)·`FieldError.field` 의 배열 경로 예외 문구, `shared.domain.FieldViolation` 주석 — P4-T01·T02 통합 뒤 설명만 고친다(스키마 변화 없음).

## D-059 · Phase 3 게이트(P3-T04·P3-T05·수정 라운드) 결정 · Accepted · 2026-10-31
- **명도 대비 토큰 보강(P3-FIX-W1 — D-054 확장, E2E axe 가 잡은 결함 2건)**: 라이트 스킴 `--mantine-color-error` red.6(3.28:1) → **red.9**(5.46 — red.8 은 4.51 로 여유 없음), primary `light` variant 배경 indigo.1/indigo.2 → **indigo.0/indigo.1**(라벨 indigo.9 평상 6.05·hover 5.34, hover 가 여전히 더 어둡다), `placeholder` gray.5(2.07 — axe 는 판정하지 않지만 WCAG 1.4.3 대상) → gray.7, `success` teal.8(3.95) → teal.9(예방). 회귀: `apps/web/tests/app/theme.test.tsx`(병합된 실효 값으로 토큰 쌍마다 4.5 초과 + 배선). **사용 규칙**: `light` variant 는 primary·gray 에만(red·blue·teal light 는 hover 3.76~4.02 로 미달), 색 이름(`c="red"`) 대신 셰이드(`red.9`)나 의미 토큰(`primaryShade` 7 이 모든 색에 적용돼 red.7 = 3.84), Notification 에 `title` 을 넣지 않는다(본문이 Mantine CSS 고정 gray.6). 다크 모드는 노출하지 않는다 — 도입하면 같은 감사.
- **단위 테스트 시간 예산(P3-FIX-W2)**: RTL `asyncUtilTimeout` 3s, Vitest `testTimeout` 15s(`tests/setup.ts` 의 `vi.setConfig`), lazy 페이지 파일별 선로딩(`tests/test-utils.tsx`). 부하 시 간헐 실패는 계측으로 전부 "늦게 나타남"(각 파일 첫 테스트의 첫 대기 안에 lazy 페이지 첫 import 비용)임을 확인 — 결함은 가려지지 않는다(끝내 안 나타나는 요소는 3초에 "Unable to find…"). guard `tests/app/test-timeouts.test.ts`. 한도를 `vite.config.ts` 의 `test.testTimeout` 으로 옮기는 정리는 Phase 8 로 미룬다.
- **Task 행 잠금 순서(P3-S-01 수정, P3-FIX-B1)**: ADR-011 §3.4 "Task 행끼리의 잠금" ①~⑤ 를 정본으로 채택(부모 변경 = 사전 판정 → {자기, 새 부모} 한 문장 id 순 잠금 → 재판정, 하위 복원 = 상태 행 → 부모 → 자기, 잠금 문장은 기본 키 범위 고정). 잠금 대기 관찰은 테스트 지원 `support/LockWaits`(조회 간격 > 100ms — `INNODB_TRX` 캐시). 남은 이론상 위험(사전 판정과 잠금 사이 1ms 미만 틈에 요청 3개가 겹치는 경우)은 수용 — 교착이 나면 500(ADR-011 정책), 반복되면 잠금 순서 위반을 찾는다.
- **P3-S-02 수용(LOW, PLAUSIBLE/UNVERIFIED)**: "있지만 읽을 수 없는" Task·팀의 404 는 본문이 없는 ID 와 같지만 SQL 이 2회라 응답 시간으로 존재가 드러날 수 있다 — Phase 2 S-02 와 같은 성격·같은 판단(UUIDv7 을 알아야 하고 얻는 정보가 "존재" 뿐). Phase 8 성능 점검 때 접근 판정을 조인 1회로 합칠지 재검토.
- **관찰 수용(계약대로)**: 유효 MANAGER 는 누구나 소유권을 자기에게 이전한 뒤 원래 소유자를 강등·제거할 수 있다 — 소유자는 "항상 명시적 MANAGER 인 책임자" 불변식(D-019b)이지 다른 MANAGER 보다 높은 권한이 아니다(`updateProject` 의 `ownerId` 변경 권한 = MANAGER).
- **P4-T01 로 넘김**: workflow 의 `findDefaultForShare` 는 프로젝트의 상태 행을 모두 공유 잠금하며 읽는다 — Phase 4 에서 상태 행 배타 잠금 쓰기(상태 수정·보관)가 생기면 그동안 Task 생성이 기다린다(교착은 아님). 기본 상태 단건 조회로 바꾼다.
- **E2E 구성**: 18개(ko 12 + en 6 — smoke·E2E-01·02·03·04·06·12·격리 가드), Queen 연속 2회 18/18(두 번째는 부하 평균 14). 단언을 완화한 곳 없음.
- **미검증 범위(기록)**: JSON 요청 본문 크기 상한 없음(Phase 8 운영 강화), Phase 3 쓰기 오퍼레이션의 레이트 리밋 없음(D-047 범위 밖 — Phase 8 검토), Java 의존성 CVE(SCA) 미검증, CI 는 GitHub 에서 미실행.

## D-058 · E2E 실행 격리: 전용 DB + 전용 포트 · Accepted · 2026-10-31
- **배경**: Phase 2 의 E2E 는 개발 포트(API 8090·Web 5173)에서 "이미 떠 있는 서버 재사용"(`reuseExistingServer`, 로컬)을 쓴다 — 개발자가 `bootRun`(개발 DB)을 띄워 둔 채 `npm run e2e` 를 돌리면 E2E 가 **조용히 개발 DB 에** 쓰고, P-10(전용 DB) 보장이 깨진다.
- **결정**: E2E 스택은 전용 포트를 쓴다 — **API 8091 · Web(Vite) 5174**(로컬·CI 동일, 2026-10-31 두 포트 비어 있음 실측). Vite 의 `/api` 프록시 대상은 환경 변수로 바꿀 수 있게 하고(기본 8090 유지), E2E 의 web 서버만 8091 을 가리킨다. 재사용되는 서버는 E2E 런처가 띄운 것뿐이게 된다.
- **전용 DB `taskflow_e2e`(P-10)**: E2E 런처가 API 를 띄우기 **직전에** compose 의 `mariadb` 서비스 안에서(컨테이너 환경 변수의 root 비밀번호·앱 계정 사용, 값을 출력하지 않음) `DROP DATABASE IF EXISTS` → `CREATE DATABASE … utf8mb4 / utf8mb4_uca1400_ai_ci` → 앱 계정에 그 DB 권한 부여를 한다. 매 런처 기동이 "빈 DB 에 Flyway 전체 적용(신규 설치)" 검증을 겸한다. ⚠ 안전장치: 지우는 이름은 상수 `taskflow_e2e` 하나뿐(정확 일치 검사 후에만 DROP), compose 프로젝트 `taskflow` 의 `mariadb` 서비스 외에는 손대지 않는다.
- 이미 떠 있는 `npm run e2e:api` 를 재사용하는 반복 실행은 DB 를 다시 만들지 않는다(실행 ID 접두사로 데이터 구분 — DI-9).
- 구현 확정(P3-T04, Queen 재실행 확인): 런처는 `SERVER_PORT`·`TASKFLOW_DB_NAME` 을 환경 변수보다 우선해 강제하고, **8091 이 이미 쓰이면 DB 를 지우지 않고 거부**(실행 중인 서버의 DB 보호), compose 명령은 `--project-name taskflow --file <저장소>/docker-compose.yml` 고정(`COMPOSE_PROJECT_NAME` 무시), DROP 가드는 TypeScript 정확 일치 + 컨테이너 sh 독립 검사(다르면 exit 64)의 이중. 매 실행 증거: `globalSetup` 이 "8091 에서 만든 세션이 5174 의 `/api` 에서 같은 사용자 + 그 계정이 `taskflow_e2e` 의 행" 을 확인(아니면 테스트 전에 실패), `globalTeardown` 이 "이번 실행 ID 의 계정이 개발 DB `taskflow` 에 0건" 을 확인(아니면 실패). `E2E_BASE_URL`(외부 스택) 모드는 이 확인을 건너뛴다.

## D-057 · Phase 3 백엔드 task(P3-T02) 중 확정한 것 · Accepted · 2026-10-31
- **`listTasks` 필터·정렬을 Phase 3 에서 전부 구현**(작업자가 카드 범위를 넘겨 구현, 통합 테스트 `TaskListIntegrationTest` 로 검증 — AND/OR·`unassigned`·엄격 검증·페이지 간 결정적 정렬). 계약 설명의 "나머지 필터·정렬은 Phase 5 에서 완성" 문구를 실제에 맞게 고친다(Queen). `milestoneId` 필터는 마일스톤 모듈 전(Phase 5)까지 항상 빈 결과(배정된 Task 가 없으므로) — Phase 5 에서 실제 조인으로 바뀐다.
- **잠금 보강(ADR-011)**: 복원 시 "원래 상태가 보관됐으면 기본 상태로"를 판정하는 상태 행 읽기는 task 저장소의 `LOCK IN SHARE MODE`(D-052 문법), 하위 Task 연쇄는 **부모 → 하위(`id` 오름차순)** 순서로 `FOR UPDATE`. 전체 순서 workspaces → projects → 상태 행 → Task 행(부모 → 하위) 유지.
- 사용자 정의 필드 값(`customFieldValues`)은 Phase 4 전까지 비어 있지 않으면 422 `CUSTOM_FIELD_NOT_IN_PROJECT`. 오류 위치는 D-050 대로 `customFieldValues.<제출한 fieldId>`(값 형식 오류도 프로젝트 접근 확인 전 판정이라 같은 경로) — 항목에 `fieldId` 자체가 없거나 알 수 없는 속성이 있으면 가리킬 `fieldId` 가 없으므로 배열 경로(`customFieldValues[0].fieldId` REQUIRED, `customFieldValues[0].fieldKey` UNKNOWN_FIELD). Phase 4 에서 이 프로젝트의 필드로 해석되면 `customFieldValues.<fieldKey>`. `CustomFieldValueService.apply`·`clearUserValues` 는 Phase 4 에서 실제 구현하는 자리.
- `TASK_ASSIGNED` 알림은 Phase 6(notification 모듈)에서 Task 이벤트를 구독해 붙인다 — P3-T02 는 이벤트·알림을 만들지 않는다. 활동 이력 조회 API 도 Phase 6.
- 마감 임박 범위는 서버 설정 `taskflow.task.due-soon-days`(기본 3, D-026a) — `TaskSummary.dueSoon`·`TaskCounts.dueSoon`·(Phase 7)`DashboardOverview.dueSoonDays` 가 같은 값을 쓴다.
- 행동 확정(작업자 보고 → Queen 확인): 판정 순서 404 → 403 → `PROJECT_ARCHIVED` → `TASK_ARCHIVED` → `VERSION_CONFLICT` → `INVALID_STATUS` → 부모 → 담당자 → 참여자 → 일정 → 사용자 정의 필드. 보관/복원은 멱등. 같은 값 PATCH 는 `version` 을 올리지 않는다(D-055 — Phase 2 `WorkspaceService.update` 도 맞춤). 참여자는 표시 이름 → `id` 순. `subtasks` 는 보관된 하위 포함, `subtaskCount` 는 보관 제외. 구성원 정리(배정 해제·참여 삭제)도 해당 Task 의 `version` 을 올린다. 명시 멤버십 없는 암묵 MANAGER(워크스페이스 OWNER/ADMIN)는 담당자가 될 수 없다(D-020 — `isAssignable` 은 명시 MANAGER/MEMBER).

## D-056 · 환경 변수 템플릿 위치 · Accepted · 2026-10-31
- 원본 프롬프트의 `.env.example` 은 사용자 전역 Claude Code 설정의 `Read(.env.*)` 거부 규칙 때문에 에이전트가 만들 수 없다(우회하지 않는다). 스크래치에 둔 완성본은 macOS 의 `/tmp` 정리(3일 미접근 파일 삭제)로 사라졌다.
- **결정**: 템플릿의 정본을 `deploy/env/taskflow.env.example`(git 보존, 거부 규칙에 걸리지 않는 이름)로 둔다. `docker compose --env-file deploy/env/taskflow.env.example config` 렌더링이 기본 렌더링과 동일함을 실측(D-036 변수 15개). 사용자가 원하면 `cp deploy/env/taskflow.env.example .env.example` 로 루트에 같은 내용을 둔다 — 그 경우 두 파일을 함께 갱신한다.

## D-055 · Phase 3 백엔드(P3-T01) 중 확정한 것 · Accepted · 2026-10-26
- **잠금 2가지 추가(ADR-011 보강)**: 워크스페이스 구성원을 FK 로 참조하는 행을 만들기 전(프로젝트 생성·프로젝트 구성원 추가·팀 일괄 추가·팀 구성원 추가)에 워크스페이스 행을 **공유 잠금** — 구성원 제거와 경쟁 시 FK 1451 이 500 이 되는 것을 막는다. `requireWritable` 은 프로젝트 행 공유 잠금. 순서는 workspaces → projects → 상태 행 → Task 행 유지.
- `taskCounts.progress` 는 분모(전체 − 취소)가 0 이면 **null**(계약).
- **같은 값 PATCH 는 version 을 올리지 않는다**(D-053) — 프로젝트·팀·구성원 역할은 준수, Phase 2 의 워크스페이스 이름 수정은 올리고 있어 P3-T02 에서 맞춘다.
- 해석 승인: `status` 쿼리 엄격(중복 400 `DUPLICATE`, 쉼표 분할 없음), 본인 탈퇴는 명시 구성원이면 역할 무관, PERSONAL 워크스페이스에도 프로젝트 추가 생성 가능, 워크스페이스 제거 연쇄는 `WORKSPACE_MEMBER_REMOVED` 만 감사(프로젝트별 기록 생략), 팀 404 `detail` 통일(존재 오라클 제거).

## D-054 · Phase 2 게이트(P2-T03·P2-T04·수정 라운드) 결정 · Accepted · 2026-10-25
- **명도 대비(NFR-085)**: Mantine 라이트 모드의 `--mantine-color-dimmed`(gray.6 #868e96, 흰 바탕 3.32:1)를 **gray.7**(8.18:1)로 재정의(`cssVariablesResolver`), 회색 Alert 안 링크는 indigo.8(5.1:1). E2E axe(serious·critical 0)가 잡은 결함 — 단언을 완화하지 않고 테마를 고쳤다. Modal 헤더의 중복 banner 랜드마크(moderate)는 Phase 8 접근성 점검으로 미룬다.
- **보안 검토 P2-T04**: CRITICAL/HIGH 없음. S-01(returnTo 정화기가 점 세그먼트 정규화 뒤 `//evil` 을 통과 — React Router 8 이 실제 이동은 막음) **수정**(정규화 뒤 `//` 거부 + 회귀 사례 4개, 가드 제거 시 4건 실패 확인). S-02(재설정 요청의 가입/미가입 응답 시간 미세 차이)는 **위험 수용** — `reset:ip` 10회/시간·`reset:account` 3회/시간으로 통계적 측정이 비현실적, 메일은 커밋 뒤 비동기. S-03(레이트 리밋 키 축출)은 D-053 대로 수용. Java 의존성 취약점 점검은 여전히 미검증.
- **구성원 추가 거부 감사**(D-053) 구현: `WORKSPACE_MEMBER_ADD_REJECTED` — `recordIndependently`(별도 트랜잭션), 같은 트랜잭션으로 바꾸면 테스트가 실패함을 확인.
- **E2E 실행 체계**: Playwright `webServer` 배열(API = `e2e/support/start-api.ts` 가 bootJar 를 JDK 21 로 직접 실행 — `JAVA21_HOME` → `JAVA_HOME` → PATH → `java_home` → `~/.gradle/jdks` 탐색, 레이트 리밋 7개 키를 E2E 용으로 상향; Web = `npm run dev`), 로컬은 이미 떠 있는 서버 재사용·CI 는 항상 기동, 재시도 0·CI `failOnFlakyTests`, 실패 시 trace·video·screenshot 보존, 프로젝트 ko(`Asia/Seoul`)·en(`America/New_York`, `@en` 태그). E2E 는 아직 개발 DB(`taskflow`)를 쓴다 — 전용 DB(`taskflow_e2e`)는 테스트 전략 P-10 으로 Phase 3 devops 작업.
- 프런트 devDependency 추가: `@axe-core/playwright` 4.14.0(MPL-2.0, D-045), `js-yaml` 4.3.2(이미 설치된 전이 의존성을 명시 — 계약 YAML 을 읽는 상한 대조 테스트용).

## D-053 · Phase 2 구현(P2-T01·P2-T02) 중 확정한 것 · Accepted · 2026-10-25
- **가입 연쇄의 단계 분할**: Phase 2 는 사용자 + PERSONAL 워크스페이스 + OWNER 멤버십까지(`WorkspaceCreated` 동기 이벤트 발행). **기본 프로젝트·기본 상태 4종은 Phase 3** 의 project 모듈이 이 이벤트를 구독해 만든다 — 그때까지 `register` 는 계약 설명(기본 프로젝트 생성)의 일부를 충족하지 못한다(진행 상태 문서에 명시, Phase 3 게이트에서 완성 확인).
- **로그인 판정은 `LoginService`**(ADR-005 의 `AuthenticationManager` 서술 대체): 세션 주체를 사용자 ID 하나로 고정하고 레이트 리밋·감사를 한 곳에서. 없는 계정은 더미 해시 비교로 응답 시간을 맞추고, `login:*` 키는 실패만 세며 성공 시 되돌린다.
- **비밀번호 = 이메일 금지**는 대소문자·앞뒤 공백 무시로 판정(결정보다 엄격).
- **세션 쿠키 직렬화기를 앱이 정의**: Boot 는 내장 서버로 뜰 때만 `server.servlet.session.cookie.*` 를 Spring Session 에 적용한다(MockMvc 에서는 `SESSION`·HttpOnly/SameSite 누락을 실측) — 환경과 무관하게 `TASKFLOW_SESSION`·HttpOnly·SameSite=Lax·Secure(설정/운영 강제).
- **API 세부**: `sort` 는 반복 파라미터(Spring 의 `List<String>` 쉼표 분할 회피 — `SortParameters`), PATCH·가입 요청은 "생략"과 "명시적 null"을 구분하는 DTO, 본문 없는 POST = 400 `MALFORMED_REQUEST`, 같은 값으로의 PATCH(같은 역할 등)는 200·version 유지·감사 없음, 비밀번호 변경·재설정은 `users.version` 을 올리지 않는다. 이메일은 ASCII 만, trim + 소문자. 이름은 유니코드 공백까지 trim, 공백뿐이면 400 `REQUIRED`.
- **클라이언트 IP** = `getRemoteAddr()` 만(`server.forward-headers-strategy` 기본 NONE — `X-Forwarded-For` 위조 무효를 테스트로 확인). 운영에서 리버스 프록시 뒤에 둘 때는 `native` + 신뢰 프록시 대역 설정(Phase 8).
- **구성원 추가 거부 감사**(D-013a 의 "감사 로그로 완화"를 실제로): 미가입 이메일 추가 시도(422 `USER_NOT_REGISTERED`)를 감사 이벤트 `WORKSPACE_MEMBER_ADD_REJECTED`(행위자·워크스페이스·사유 코드, **시도한 이메일은 기록하지 않음**)로 남긴다 — 명세 §2.5 표 추가, P2 보안 수정 라운드에서 구현.
- **레이트 리밋 저장소** = 인메모리(키 상한 10만, 넘으면 오래된 키 축출 — 대량 키로 다른 키의 카운터를 지울 수 있음: 단일 인스턴스 MVP 위험 수용, 다중 인스턴스·운영 강화는 Phase 8/P2).
- **테스트 이메일 도메인** = `@example.com`(networknt 의 email format 이 IANA 최상위 도메인을 요구 — 테스트 전략 DI-1 의 `.test` 는 이에 맞춘다). 상한 경계 픽스처는 SQL 로 준비 가능(DI-4 예외), 운영 쿠키 Secure 테스트는 별도 컨텍스트(E-7 예외).
- **프런트**: Vitest `test.fsModuleCache: false`(기본 모듈 캐시가 `import.meta.glob` 결과를 굳혀 i18n 키 일치·테스트 위치 가드가 새 파일을 못 봄 — 실측), CSRF 재시도는 403 problem 의 `code == CSRF_INVALID` 일 때만 1회, `INVALID_CREDENTIALS` 외 401 = 세션 종료 → `/login?returnTo=`(같은 오리진의 `/` 하나로 시작하는 경로만, `//`·`\`·스킴·제어문자·`/login`·`/register` 거부), 로그인 후 계정 `locale` 우선·언어 변경은 `PATCH /auth/me`, 마지막 선택 워크스페이스는 `localStorage` `taskflow.lastWorkspaceId`, 구성원 목록 URL 은 1부터·API 는 0부터.
- **재설정 링크 경로 정본** = `/password-reset/confirm#token=…`(프런트 라우트·`PasswordResetMailComposer.CONFIRM_PATH`; ADR-005 예시 정정).

## D-052 · ADR 수정(P0-T08-ADR) 후속 결정·정정 · Accepted · 2026-10-25
- **공유 잠금 문법 정정(Queen 오류)**: D-048 A-07·테스트 전략 TS-04 의 `SELECT … FOR SHARE` 는 MariaDB 12.3.3 에서 **ERROR 1064**(ADR 작성자 실측) — MariaDB 는 `LOCK IN SHARE MODE`. 의미(공유 잠금)는 그대로, SQL 표기만 정정. 교훈: MySQL 문법을 MariaDB 에 그대로 쓰지 않는다 — 잠금·윈도·JSON 문법은 실제 서버로 확인.
- **"구현 채택" 항목 등록**: P1-T06 이식으로 빌드가 이미 강제하는 규칙 — 모듈 허용 목록(AR-07, 간선 42개 = architecture-overview §3.1 = ADR-001 = `ArchitectureRulesTest`), 이벤트 리스너 규칙(AR-11: 동기·같은 트랜잭션, application 계층, `@Async` 금지), 조회 SPI 규칙(AR-15: SPI 구현은 소유 모듈을 되부르지 않음, spi 패키지에는 인터페이스만) — 을 결정으로 승인(architecture-overview §13 P-1·P-3·P-12 → Accepted).
- **잠금 설계 승인(ADR-011 §3.4)**: 개수 상한마다 잠글 부모 행 표, 잠금 순서(워크스페이스 → 프로젝트 → 상태 행 → Task 행, `users`·설정 행·`task_comments` 포함한 확장 순서)를 기준으로 채택. 구현 단계에서 동시성 테스트로 확인하고, 다르게 해야 하면 decision-log 에 기록.
- **필드 보관 ↔ 그 필드에 값 쓰기 경쟁은 잠그지 않는다(위험 수용)**: 결과는 보관된 필드에 숨겨진 값 1건(무결성 위반 아님, 보관된 필드 값은 응답에서 숨김) — 비용 대비 이득이 작다.
- ~~**의존성 추가의 422 검사 순서**: `LIMIT_EXCEEDED`(개수, 싸다) → `DEPENDENCY_CYCLE`(그래프 탐색). Phase 5 에서 계약 설명에 반영.~~ **Superseded — D-066**: 구현(P5-T01)은 순환(자기 참조 포함)을 상한보다 먼저 판정한다(순환 간선은 자리를 비워도 만들 수 없으므로). 계약 `addTaskDependency` 설명에 그 순서를 적었다(Phase 6 계획 커밋).
- **`TASK_ASSIGNED` dedupe 키** = `task_assigned:<taskId>:<activityId>`(배정 활동 행이 사건의 원천 — 명세 예시 채택, ADR-012 의 `<taskVersion>` 표기는 이것으로 맞춘다 — Phase 6).
- **multipart 413 과 경로 404 의 순서**: 크기 초과가 컨테이너 단계에서 먼저 나올 수 있다 — Phase 6 테스트로 실제 순서를 고정한 뒤 계약 README §2.2 에 예외로 기록.

## D-051 · DB 수정(P0-T08-DB) 후속 결정·정정 · Accepted · 2026-10-25
- **D-048 A-01 식 정정(Queen 오류)**: D-048 에 적은 `CHECK ((deleted_at IS NULL AND char_length(body) BETWEEN 1 AND 10000) OR (deleted_at IS NOT NULL AND body IS NULL))` 는 **구멍이 있다** — 삭제되지 않은 댓글의 `body = NULL` 이면 `char_length(NULL)` 이 NULL 이라 식 전체가 UNKNOWN 이 되고, **CHECK 는 UNKNOWN 을 위반으로 보지 않아 통과**시킨다(MariaDB 12.3.3 실측). 실제 구현은 `body IS NOT NULL` 항을 더한 `ck_task_comments__body_matches_deleted`. 교훈: NULL 이 될 수 있는 컬럼의 CHECK 는 각 항에 `IS NOT NULL` 을 명시하고 NULL 사례를 부정 테스트에 넣는다.
- **D-048 A-21 방향 보정**: `field` 는 "UPDATED 일 때만"이 아니라 **양방향** — `(type = 'UPDATED') = (field IS NOT NULL)`(계약 `TaskActivity.field`·`TaskActivityField` 설명과 type/field 표 근거).
- **리스트 기본 정렬 인덱스 추가**: `ix_tasks__project_id_archived_at_created_at (project_id, archived_at, created_at)` 를 **V5 첫 커밋 전에** 넣는다(`listTasks` 기본 `createdAt,desc → id` 를 filesort 없이 — 1만 행 표본 6.3ms → 0.03ms 스파이크 실측). 인덱스 합계 123 → 124. 보드 기본 정렬(Q13)의 우선순위 숫자 랭크 등은 Phase 7 측정 후.
- **감사 이벤트 세부**: 명세 §2.5 의 `event_type` 표(P0-T08-DB 시점 18종 + 아래 `COMMENT_DELETED` = **19종**, 행위자·대상·`details.traceId` 포함)를 정본으로 승인(앱 enum 은 이와 같아야 함). **댓글 삭제**는 Task 활동 이력이 아니라 감사 이벤트 `COMMENT_DELETED`(행위자·댓글 ID·Task ID, 본문 없음)로 기록 — 스레드에는 "삭제된 댓글" 자리 표시가 남으므로 활동 항목은 두지 않는다(D-046 의 "활동 이력" 문구는 이것으로 대체). 명세 §2.5 표에 추가 필요.

## D-050 · 테스트 전략 수정(P0-T08-QA) 후속 결정 · Accepted · 2026-10-25
- **Q-18 사용자 정의 필드 오류의 `field` 경로**: 제출한 필드가 이 프로젝트에서 해석되지 않으면(없음·다른 프로젝트) `customFieldValues.<제출한 fieldId>` — 클라이언트가 보낸 값 그대로라 다른 프로젝트 필드의 존재·`fieldKey` 를 드러내지 않는다. 이 프로젝트의 필드(보관 포함)면 `customFieldValues.<fieldKey>`.
- **첨부 파일명 정규화 보강(D-048 A-20)**: 유니코드 제어 문자(Cc)에 더해 **서식 문자(Cf)** — 양방향 재정의(U+202A–U+202E, U+2066–U+2069)·영폭 문자 등 — 도 제거한다(RTLO 확장자 위장 방지).
- **첨부 형식 이중 검사(D-025 보강)**: 바이트로 판별한 형식이 허용 목록에 있어야 하고, **확장자 거부 목록**(exe, msi, bat, cmd, com, scr, ps1, sh, js, mjs, jar, apk, app, dmg, pkg, vbs, wsf, html, htm, xhtml, svg 등)에 없어야 하며, 확장자가 판별 형식과 맞아야 한다(ZIP 바이트라도 `.zip` 만 — `.jar`·`.apk` 거부). 서버는 압축을 풀지 않는다. 운영 악성 파일 검사는 ADR-008(운영 과제). Phase 6 보안 검토 항목.
- 프런트 E2E 설정 남은 보정(스크린샷·비디오 실패 시 보존, `timezoneId`, API·DB 를 띄우는 `webServer`)과 CI e2e 잡은 **Phase 2** 작업 카드로.
- **첨부 검사 세부(계약 README §17.4-20 승인)**: 확장자 검사는 **정규화된 파일명** 기준(서식 문자 제거 뒤라 RTLO 위장이 드러남), 확장자↔형식 대응(`jpg`·`jpeg`→JPEG, 텍스트 바이트는 `txt`·`csv` 확장자가 `contentType` 결정), 대소문자 무시, 확장자 없음 = 415. 프로젝트 접근 확인 전에 판정하는 필드 오류도 `fieldId` 경로.
- **D-049 추가 상한의 계수 기준(계약 README §17.4-19 승인)**: 하위 Task 200 은 보관된 하위 Task 포함, 대댓글 500 은 삭제된 대댓글 포함, 의존성 100 은 상대 Task 가 보관된 것 포함(응답 배열 크기를 묶기 위해). 의존성 추가는 양쪽 Task 모두, 부모 변경은 새 부모 기준으로 검사. 대가 — 완전 삭제가 없으므로 찬 상한은 풀리지 않는다(상한이 넉넉해 수용). 복원 시 재검사 불필요.

## D-049 · 계약 수정(P0-T08-API)·백엔드 동기화(P1-T06) 후속 결정 · Accepted · 2026-10-25
- **`CUSTOM_FIELD_ARCHIVED` = 409**(422 에서 변경, 권장안 A): 보관된 필드 **자신**이나 그 옵션을 수정·옵션 추가·옵션 보관(원칙 ③). 보관된 필드에 **값을 쓰는** 경우(원칙 ④)는 422 `CUSTOM_FIELD_NOT_IN_PROJECT`("이 프로젝트의 활성 필드가 아님"으로 의미 확장) — 상태(`INVALID_STATUS`)·옵션(`CUSTOM_FIELD_OPTION_INVALID`)이 보관된 대상 참조를 흡수하는 방식과 같다. 계약·백엔드 `ErrorCode`·요구사항·테스트 전략을 함께 갱신.
- **원칙 예외 승인**(계약 README §17.3): E-2 비밀번호·재설정 토큰 입력 오류는 서버 값과 비교하지만 400(형식 오류와 구분하지 않아 추측 단서를 줄임), E-3 `INVALID_SCHEDULE`(D-022)·자기 자신 선행 `DEPENDENCY_CYCLE`·자기 자신 부모 `INVALID_PARENT_TASK` 는 요청만으로 판정되지만 422(같은 규칙의 다른 경우와 코드를 통일).
- **계약 해석 승인**(README §17.4): 원칙 ①의 "요청" = 본문·경로·쿼리, ③의 "자기 자신" = 그것을 담은 상위 리소스 포함, `id` 정렬 방향은 마지막 정렬 키를 따름, "Task 첨부 100" 은 댓글 첨부 포함, 워크스페이스 100 은 PERSONAL 포함, `restoreMilestone` 도 활성 500 검사, 팀 일괄 추가는 상한 초과 시 전부 거부, 파일명 정규화 세부(유니코드 Cc 제거, 코드 포인트 255, 확장자 = 마지막 `.` 부터). `createWorkflowStatus` 의 `isDefault=true` + DONE/CANCELLED 조합은 요청만으로 판정 → 400.
- **추가 상한**(D-048 A-23 보완, 넘으면 422 `LIMIT_EXCEEDED`): 부모 Task 당 하위 Task 200, 최상위 댓글당 대댓글 500, Task 당 의존성(선행+후행) 100. 보관된 항목을 포함하는 목록(상태·필드·옵션·마일스톤)의 보관분은 상한 없음 — 위험 수용(P2 에서 필요하면 페이지네이션).
- **`reset:account` 레이트 리밋은 가입 여부와 무관하게 정규화된 제출 이메일로 센다** — 429 로 가입 여부가 드러나지 않게(security-reviewer 검토 항목).
- **D-011 문구 정정**: "(예: 프로젝트당 활성 Task 2,000)" 은 **응답 상한**(D-048 A-04)이다.
- **검사 순서**(P1-T06 실측): 경로 변수 형식 오류(404)가 본문 오류(400)보다 먼저 판정된다(Spring 이 파라미터를 선언 순서대로 해석) — 계약 README §2.2 를 실제 동작(경로 → 쿼리 → 본문)에 맞춘다.
- **백엔드 규약**(P1-T06): 필수 요청 필드는 primitive 가 아니라 wrapper + `@NotNull`(Jackson 3 에서 primitive 의 null·누락은 타입 오류로 와서 `REQUIRED` 가 아닌 `INVALID_FORMAT` 이 됨), UUID 는 8-4-4-4-12 형식만, 연결 격리 수준은 JDBC URL `transactionIsolation=READ_COMMITTED` 로도 강제(Hikari 7.0.2 는 서버 기본값과 같으면 SET 을 생략 — 서버 기본이 바뀌면 새 연결이 REPEATABLE-READ 가 되는 것을 실측). 깨진 multipart 는 현재 500 → Phase 6 에서 400 `MALFORMED_REQUEST`.

## D-048 · 데이터·계약 검토(P0-T07-A) 기반 결정 · Accepted · 2026-10-25
- **A-01 댓글 본문 삭제(D-046)의 스키마 표현**: `task_comments.body` 를 NULL 허용으로 바꾸고 `CHECK ((deleted_at IS NULL AND char_length(body) BETWEEN 1 AND 10000) OR (deleted_at IS NOT NULL AND body IS NULL))` — 삭제된 댓글은 본문이 반드시 비어 있다. 마이그레이션은 아직 커밋 전이므로 V8 을 직접 고친다.
- **A-02 활동 이력 `cause`**: 계약이 정본 — `NOT NULL` enum 6종 `USER`, `MEMBER_REMOVED`, `ROLE_CHANGED`, `STATUS_ARCHIVED`, `PARENT_ARCHIVED`, `PARENT_RESTORED`(사람의 직접 변경 = `USER`, NULL 사용 안 함). DB 는 `NOT NULL DEFAULT 'USER'` + `CHECK IN (6값)`(V5 직접 수정). A-21 함께: `field` 는 `type = 'UPDATED'` 일 때만 값(CHECK).
- **A-03 로그아웃**은 인증 불필요 공개 경로(CSRF 는 필요) — 멱등 204.
- **A-04 "활성 Task 2,000"(D-011)은 응답 상한**이다(보드·타임라인 `truncated`), 데이터 상한이 아니다 — 생성·복원에 `LIMIT_EXCEEDED` 없음. 프로젝트당 활성 Task 2,000 초과 상황의 성능은 Phase 7 성능 시나리오에 포함.
- **A-07 상태 보관 경쟁**: 상태 보관은 (프로젝트 잠금 뒤) 그 상태 행을 `FOR UPDATE` 로 잠그고, 상태를 지정하는 쓰기(Task 생성·상태 변경·복원)는 상태 행을 **공유 잠금**으로 읽어 `archived_at IS NULL` 을 재검사한다(⚠ 정정 D-052: MariaDB 12.3 에서 `SELECT … FOR SHARE` 는 문법 오류 1064 — SQL 은 `LOCK IN SHARE MODE`) — 보관과 지정이 동시에 커밋되어 비보관 Task 가 보관된 상태를 가리키는 일을 막는다. ADR-011 잠금 표에 추가, Phase 4 동시성 테스트.
- **A-16 오류 코드 경계 원칙**(계약 README §17 에 명시): ① 요청 본문만으로 판정되는 형식·조합 오류 = 400(`VALIDATION_FAILED`) ② 서버 상태와 비교해야 판정되는 의미 오류 = 422 ③ **자기 자신이 보관된 리소스를 수정** = 409 `*_ARCHIVED` ④ **다른 쓰기에서 보관된 리소스를 참조** = 422(예: `INVALID_STATUS`). 필드 생성 시 유형과 맞지 않는 설정(본문 안의 조합) = 400, 수정 시(저장된 불변 유형과 비교) = 422 `CUSTOM_FIELD_TYPE_MISMATCH` 는 이 원칙에 맞는 차이다. `CUSTOM_FIELD_ARCHIVED` 는 ③/④ 중 어느 상황인지에 맞춰 정리.
- **A-17**: 이미 삭제된 댓글 DELETE = 204(삭제된 댓글은 자리 표시로 계속 보이므로 멱등), 이미 삭제된 첨부 DELETE = 404(삭제된 첨부는 보이지 않으므로) — 의도된 차이로 문서화.
- **A-18**: 마일스톤 생성 요청에서 `status` 제거 — 항상 `OPEN` 으로 시작.
- **A-19**: DATETIME 사용자 정의 필드 값의 소수 초는 최대 6자리(`DATETIME(6)`), 초과 시 400.
- **A-20 첨부**: 빈 파일 거부(`size_bytes > 0`, 400). 파일명 정규화 — NFC, 경로 구분자·제어 문자 제거, 앞뒤 공백 제거, 비면 400, 255자 초과는 **확장자를 보존해 자름**(저장 키는 파일명과 무관, D-025).
- **A-22**: "정렬 마지막 키 `id`"(D-045 P-09)를 계약의 일반 규칙으로 명시, 알림 목록은 `createdAt desc, id desc` 고정.
- **A-23 페이지 없는 목록의 상한(앱 강제, 넘으면 422 `LIMIT_EXCEEDED`)**: 사용자당 소속 워크스페이스 100, 워크스페이스 구성원 1,000, 워크스페이스당 팀 200, 프로젝트 구성원 1,000, 프로젝트당 활성 마일스톤 500, Task 첨부 100, 댓글 첨부 10. (기존: 활성 필드 50, 필드당 옵션 100, 활성 상태 30, 참여자 50.)

## D-047 · 문서 일관성 검토(P0-T07-B) 기반 결정·정정 · Accepted · 2026-10-25
- **D-045 일부 정정(Queen 오류)**: D-045 의 마일스톤 두 항목은 테스트 전략 작업자가 요약한 **옛 계약 시점**의 내용을 "계약 기준"이라며 확정한 것이었다 — 최종 계약과 정반대였다(검토 B-01·B-02, CRITICAL). 최종 계약을 직접 확인해 아래로 대체한다. 교훈: 정본 기준이라고 적을 때는 Queen 이 정본 파일을 직접 확인한 뒤에만.
  - 마일스톤 생성·수정(완료 포함)·보관·복원 = **MANAGER**, Task 연결·해제 = **MEMBER 이상**(계약 `createMilestone`·`updateMilestone`·`archiveMilestone`·`restoreMilestone`·`linkMilestoneTasks`·`unlinkMilestoneTask`).
  - 이미 다른 마일스톤에 연결된 Task 를 연결하면 **409 `TASK_ALREADY_IN_MILESTONE`** — 자동으로 옮기지 않는다(조용한 재배정 금지). 먼저 해제 후 연결(UI 는 이를 한 번에 안내). 요구사항 AC-124 의 "옮김"은 이에 맞춰 고친다.
- **Task 참여자 상한 = 50명**(계약 `maxItems: 50` 이 정본, 요구사항의 100 은 폐기).
- **D-031 레이트 리밋 키·기본 한도(설정값)**: `login:ip` 20회/10분, `login:account` 5회/15분, `register:ip` 10회/시간, `reset:ip` 10회/시간, `reset:account` 3회/시간, `password-change:account` 5회/15분, `member-add:actor`(워크스페이스 구성원 추가, D-013a) 30회/10분. 초과 시 429 `RATE_LIMITED` + `Retry-After`.
- **보안 필터 체인 위치** = `com.taskflow.identity.infrastructure.security`(실제 코드가 정본 — 프레임워크 설정은 infrastructure). ArchUnit 테스트 파일 = `ArchitectureRulesTest`. ADR-002·개요는 이에 맞춰 고친다.
- **Phase 1 게이트 목록 확정**(implementation-plan §4): 계약 게이트 ③(응답 스키마 검증)·P-20(오퍼레이션별 오류 코드 검사)은 **Phase 2**(D-045 대로) — Phase 1 은 드리프트 ①②④ + ArchUnit + 마이그레이션 + 프런트 4명령 + E2E 스모크 + 실제 배선 확인.
- **E2E 조기 도입 배치**(D-045 P-01 의 구체화): Phase 2 = E2E-01·03, Phase 3 = E2E-02·04·06·12, Phase 4 = E2E-05, Phase 5 = E2E-07·08·09, Phase 6 = E2E-10, Phase 7 = E2E-11, Phase 8 = E2E-13(영어 전체 흐름) + 전체 재실행.
- D-002 표에 테스트 도구 추가: `@axe-core/playwright` 4.14.0(MPL-2.0, 테스트 전용), networknt json-schema-validator 3.0.8(Apache-2.0, Phase 2).

## D-046 · 마이그레이션(P1-T02) 중 남은 질문 결정 · Accepted · 2026-10-25
- **상태 보관과 보관된 Task**: 상태를 보관할 때 대체 상태로 옮기는 대상은 **보관되지 않은 Task** 뿐이다. 보관된 Task 는 원래 상태를 유지하고, **복원할 때 그 상태가 보관돼 있으면 프로젝트 기본 상태로** 옮긴다(활동 이력 `cause` 기록) — 계약 README §17-5 와 같음.
- **댓글 삭제**: 소프트 삭제(`deleted_at`·삭제자 기록, 행 유지로 대댓글 구조 보존)이되 **본문은 지운다** — 사용자가 지운 내용(민감정보 포함)이 남지 않게. 그 댓글의 첨부도 소프트 삭제. 감사·활동 이력에는 "삭제됨"만(본문 없이).
- **접근을 잃은 사용자의 알림**: 삭제하지 않고 **조회에서 제외**(현재 접근 가능한 프로젝트의 알림만 목록·미읽음 수에 포함) — ADR-012.
- **사용자 정의 필드 값 테이블 8종의 소유 모듈** = `customfield`(값 쓰기·검증은 customfield 의 application API 로만, task 모듈은 그것을 호출).
- **사용자 계정 삭제(탈퇴)** = P2(범위 밖).
- 명명 보정: P-06 실제 형식은 `fk_<table>__<ref>__<role>`, P-02 복합 FK 컬럼 순서는 P-07 에 따라 `(project_id, status_id, status_category)`.

## D-045 · 테스트 전략(P0-T06) 제안 결정 · Accepted · 2026-10-25
- **충돌 해소**: ~~마일스톤 생성·수정·Task 연결 = MEMBER 이상, 마일스톤 보관/복원 = MANAGER(D-039 와 같은 구조). 다른 마일스톤에 연결된 Task 를 연결하면 이 마일스톤으로 옮긴다(409 아님 — 계약 기준).~~ → **Superseded by D-047**(옛 계약 시점 정보에 근거한 Queen 오류). 경로의 ID 가 UUID 형식이 아니면 **404 `RESOURCE_NOT_FOUND`**(존재 여부와 형식 정보를 드러내지 않음 — 요구사항 NFR-015 를 이에 맞춘다).
- **P-01 수락**: E2E 는 화면이 생기는 단계에서 바로 도입(인증 흐름은 Phase 2 부터). Phase 5 의 "주요 E2E" 게이트는 그대로.
- **P-04 수락**: 통합 테스트는 `@Transactional` 롤백을 쓰지 않는다 — 실제 커밋 + 테스트마다 고유 데이터(커밋 시점 동작·격리 수준·이벤트를 숨기지 않기 위해).
- **P-05/P-06 수락**: 백엔드 테스트 JVM 기본 시간대를 `Asia/Seoul` 로 고정(서버 기본 UTC 와 달라 기본 시간대 오용이 9시간 차이로 드러난다), 통합 테스트의 `Clock` 은 고정 기준 시각에서 흐르게. 시간대 민감 테스트는 대상 시간대를 테스트 안에서 명시.
- **P-09 수락**: 모든 목록 정렬의 마지막 키는 `id`(동률 시 결정적 페이지네이션).
- **P-11 수락**: `@axe-core/playwright` 4.14.0(MPL-2.0, 테스트 전용) 으로 E2E 접근성 자동 점검.
- **P-16 수락**: 응답 계약 검증(D-028 ③)은 networknt json-schema-validator 3.0.8(Apache-2.0, Jackson 3) 후보로 Phase 2 에 도입.
- **P-17 해소**: ArchUnit 1.5.1 은 JUnit 6 환경의 P1-T01 빌드에서 실제로 실행됨(6 규칙 통과) — 추가 조치 불필요.
- **P-18/P-20/P-21 수락**: 계약 보안 선언을 실제 요청으로 교차 검증(인증 필요 오퍼레이션 → 무인증 401, 변경 오퍼레이션 → CSRF 없음 403 `CSRF_INVALID` — 경로 변수는 **존재하지 않는 값**), 응답 오류 코드가 그 오퍼레이션에 선언된 코드인지 검사, 오류 코드 커버리지 보고. Phase 2 부터 단계적으로.
- 나머지 P-02·03·07·08·10·12~15·19 는 testing-strategy §15.1 대로 수락(P0-T07 검토에서 문제 발견 시 재검토).
- **설정 차이(구현 측 수정)**: G-01 Playwright 는 CI 재시도로 간헐 실패를 가리지 않는다(`retries: 0`, `trace: 'retain-on-failure'`), `baseURL` 환경 변수화, ko/en 프로젝트 분리. G-02 테스트 파일이 `tests/` 밖에 있으면 실패하는 가드(또는 수집 범위 확대). G-03 i18n 키 일치 테스트의 복수형 접미사 정규화. G-04 `build.gradle` 의 test 태스크에 `user.timezone=Asia/Seoul`·성능 테스트 분리.
- **운영**: 작업자는 스크래치 디렉터리 안에서 **작업 ID 하위 폴더**(`<scratchpad>/<작업ID>/`)만 쓴다(같은 이름 파일 덮어쓰기 사고 방지).

## D-042 · 트랜잭션 격리 수준 READ COMMITTED · Accepted · 2026-10-25
- **실측(ADR 작성자, MariaDB 12.3.3)**: 기본 REPEATABLE READ 에서는 `innodb_snapshot_isolation=ON`(기본값) 때문에 "읽은 뒤 버전 조건 UPDATE" 가 동시 수정 시 409 가 아니라 `ERROR 1020 (Record has changed since last read)` 로 실패한다. 그 설정을 끄면 이번엔 재조회가 **옛 version** 을 돌려준다. 낙관적 잠금(D-009)·의존성 순환 검사(D-022)·집합 불변식 잠금은 READ COMMITTED 에서만 의도대로 동작한다.
- **결정**: 애플리케이션 연결 풀의 기본 격리 수준을 `READ COMMITTED` 로 고정(Hikari `transaction-isolation: TRANSACTION_READ_COMMITTED` — 서버 설정에 기대지 않는다) + compose/Testcontainers 공용 cnf 에도 `transaction-isolation = READ-COMMITTED`. 테스트로 앱 연결의 `@@transaction_isolation` 을 단언한다. 혹시 1020 이 나면 409 `VERSION_CONFLICT` 로 변환(방어).
- 집합 불변식(마지막 OWNER, 기본 상태 1개 등)은 부모 행 `SELECT … FOR UPDATE` 로 보호하고 잠금 순서는 ADR-011 을 따른다.

## D-043 · 다국어(i18n) 결정 묶음 · Accepted · 2026-10-25
ADR-007 의 근거 결정 번호(작업 카드에서 D-027 로 잘못 적었음 — D-027 은 활동·감사).
- 한국어 기본, 지원 ko/en. 사용자별 `users.locale`(로그인 후 서버 값이 우선, 로그인 전에는 localStorage). 기본 프로젝트 이름은 가입 시 언어로.
- 서버는 오류를 **코드**로만 알리고(problem `title`/`detail` 은 개발자용 영어), 프런트가 `Record<ErrorCode, …>` 소진 매핑으로 사용자 메시지를 만든다. 모르는 코드는 대체 메시지.
- 상태 표시 이름은 `nameKo`/`nameEn`(D-015), 상태 카테고리·우선순위 등 enum 은 프런트 i18n 키. 날짜·숫자·시각은 locale 별 포맷(사용자 시간대 D-007).
- i18next `interpolation.escapeValue: false`(React 가 이스케이프 — 기본값이면 "R&D" 가 이중 이스케이프됨). 조건: 번역 문자열을 HTML 로 렌더링하지 않는다(`dangerouslySetInnerHTML` 금지, `<Trans>` 안에 사용자 입력 금지).
- 메일(비밀번호 재설정 등) 템플릿은 수신자 locale 로.

## D-044 · 권한·이력 세부 확정 (ADR·요구사항 제안 수락) · Accepted · 2026-10-25
- **첨부 권한(요구사항 A-06 확정)**: Task 첨부 업로드 = MEMBER 이상, 댓글 첨부 = **그 댓글 작성자**(VIEWER 작성자 포함 — 댓글 작성의 일부), 첨부 삭제 = 업로더 또는 MANAGER.
- 프로젝트 역할이 VIEWER 로 바뀌면 그 사람의 담당 배정을 해제한다(VIEWER 는 담당자가 될 수 없음, D-020) — 같은 트랜잭션, 활동 이력에 원인 기록.
- 팀(`teams`)은 MVP 에서 **삭제·보관하지 않는다**(이름 변경·구성원 관리만). 팀 보관/삭제와 `projects.team_id` 처리 규칙은 P2.
- 활동 이력에 **원인**을 남긴다: 시스템 연쇄 변경(구성원 제거에 따른 배정 해제, 역할 강등, 상태 보관에 따른 이동 등)은 행위자 + `cause` 로 구분(계약 `TaskActivity.cause`).
- Task 설명(`description`) 변경 이력은 본문 전체를 이전/이후로 두 벌 저장하지 않는다 — "변경됨"만 기록(값 null). 다른 텍스트 필드는 값 기록.
- D-031 레이트 리밋 키에 `password-change:account` 추가.
- ADR-005 제안 수락: 재설정 링크의 토큰은 **URL fragment**(`#token=`)에 실어 서버 로그·Referer 로 새지 않게, 재설정 메일은 **커밋 뒤** 비동기 발송, BCrypt 계산은 트랜잭션 밖, 세션 principal 이름 = **사용자 ID**(이메일 변경에 영향받지 않게, 전체 세션 무효화 색인 키).

## D-041 · 스키마 실측(P0-T04) 기반 결정 · Accepted · 2026-10-25
database-engineer 가 MariaDB 12.3.3·11.8.9 에 전체 스키마(34 테이블, V1–V9)를 실제로 만들고 제약 사례 169건을 검증한 뒤 올린 제안(P-01~P-10)과 계약 불일치(C-01~C-07)에 대한 Queen 결정.
- **P-01 수락**: 하위 Task 깊이 1 을 DB 가 강제(보조 컬럼 + 자기 참조 FK). 동시 요청 경쟁에서도 깨지지 않음을 실측.
- **P-02 수락**: `tasks` 가 상태 카테고리 사본을 갖고 `(status_id, project_id, category)` 복합 FK 로 상태와 일치를 강제, `completed_at` 은 DONE 과 일치(CHECK). 상태 카테고리 불변(D-015a)이 전제.
- **P-03 수락 → D-019a 보강**: 프로젝트 구성원 제거 시 같은 트랜잭션에서 ① 그 사람의 담당 배정 해제 ② 참여 행 삭제 ③ 그 사람을 가리키는 USER 타입 사용자 정의 필드 값 삭제 ④ **보관된 Task 포함**(FK 는 보관 여부를 모른다) — 모두 활동 이력 기록. 소유자는 먼저 소유권 이전(D-019b). 워크스페이스 구성원 제거는 그 워크스페이스의 모든 프로젝트에 위 절차 + 팀 구성원 삭제를 먼저.
- **P-04 수락 + C-01 결정**: `version` 을 6개 테이블에 추가(users, teams, workspace_members, project_members, project_settings 등 — 정확한 목록은 schema-specification). 그리고 D-009 원칙대로 이들을 바꾸는 요청(계정 설정, 팀 수정, 구성원 역할 변경, 전환 규칙 교체 등)도 본문에 `version` **필수**.
- **P-05 수락**: PERSONAL 워크스페이스의 구성원은 소유자 1명뿐 — DB 강제.
- **P-06 수락**: 이름 규칙 보강 — 같은 테이블을 두 번 참조하는 FK 는 역할 접미사(`fk_tasks__users__assignee` 식), 64자 초과 이름 축약 규칙(schema-specification 정의).
- **P-07 수락**: 복합 키는 `(project_id, id)` 순서(프로젝트 범위 조회의 접두 인덱스로 재사용). FK 컬럼 순서도 이에 맞춘다.
- **P-08 수락 → D-035 보정**: 정확 일치 컬럼(코드·식별자·해시·키)은 `utf8mb4_bin` 이 아니라 **`utf8mb4_nopad_bin`** — `utf8mb4_bin` 은 PAD SPACE 라 `'DONE '` 이 `'DONE'` 과 같게 비교되고 CHECK 도 통과한다(실측). 채택 시 P1-T02 에서 재검증. 코드 컬럼이 기본(대소문자 무시) 콜레이션이면 `'done'` 이 `IN ('DONE')` CHECK 를 통과한다는 점도 실측됨.
- **P-09 수락**: `audit_logs` 는 FK 없음(대상이 사라져도 기록 보존, 쓰기 경합 회피), `shared` 모듈 소유.
- **P-10 정정 기록**: "생성 컬럼에는 FK 를 걸 수 없다"는 Queen 의 작업 지시 전제는 **틀렸다** — 12.3·11.8 모두 생성 컬럼 FK 를 받아 강제한다. 거부되는 것은 `SET NULL`·`ON UPDATE CASCADE`(오류 1905)뿐. 복합 FK 의 `ON DELETE SET NULL` 은 NOT NULL 컬럼이 포함되면 테이블 생성부터 실패(errno 150).
- **C-02**: `tasks.position` 컬럼은 유지(서버가 생성 순서로 채움). 열 안 수동 정렬 API 는 P1 — 그때까지 계약에 노출하지 않는다(마이그레이션 없이 기능 추가 가능하도록).
- **C-03**: 계약의 구성원 제거 설명에 P-03 절차를 반영한다.
- **C-04 → D-021b**: NUMBER 사용자 정의 필드 값은 JSON number 로 주고받되 **유효 숫자 15자리 이하·소수점 이하 9자리 이하**만 허용(DECIMAL(38,9) 에 손실 없이 저장되고 JS double 왕복에도 보존). 서버는 BigDecimal 로 파싱(double 경유 금지), 범위 밖은 400 `VALIDATION_FAILED`(fieldErrors `OUT_OF_RANGE`). MariaDB 는 소수 10자리 이상을 오류 없이 반올림하므로(실측) 반드시 앱에서 거부.
- **C-05~C-07**: `project_views`(저장된 뷰) API·팀 보관 API 는 P1/P2 — 테이블·컬럼은 원본 §6 대로 두되 미사용임을 명세에 표시. contentType 길이 차이(127 vs 255)는 무해 — 계약 127 이 정본.
- 기타 실측 사실(명세에 기록됨): `BOOLEAN` 은 자체 CHECK 없으면 7 도 받음, `TEXT` 는 4바이트 문자 기준 16,383자 → Task 설명(20,000자)은 `MEDIUMTEXT`, 세션 단위로 CHECK 를 끌 수 있으므로 CHECK 는 앱 검증을 대체하지 않는다, Spring Session 4.1.1 jar 에는 MariaDB 전용 스크립트가 없어 MySQL DDL 을 그대로 사용(체크섬 확인), 한국어 FULLTEXT 불가 → `LIKE`.

## D-039 · Phase 0 문서 작성 중 확정한 보완 결정 · Accepted · 2026-10-25
요구사항 작성자(P0-T02)·계약 작성자(P0-T05)가 결정 로그에 없어 가정으로 둔 것을 Queen 이 확정한다.
- **D-013a 권한 세부**: Task 보관·복원 = `MEMBER` 이상(VIEWER 403) — 보관은 되돌릴 수 있고 감사되며 MEMBER 는 이미 Task 의 모든 필드를 바꿀 수 있어 위험이 늘지 않는다. 프로젝트·상태·사용자 정의 필드/옵션·마일스톤 보관 = `MANAGER`. TEAM 워크스페이스의 `MEMBER` 도 프로젝트를 만들 수 있다(만든 사람이 소유자 + MANAGER). 워크스페이스 구성원 추가는 **가입된 사용자의 이메일**로만(관리자가 가입 여부를 알 수 있음 — 레이트 리밋·감사 로그로 완화, security-reviewer 검토 항목).
- **D-019b 프로젝트 소유자 불변식**: `projects.owner_id` 는 항상 명시적 `MANAGER` 구성원이다. 소유자를 강등·제거하려 하면 422 `PROJECT_OWNER_NOT_MANAGER`(먼저 `PATCH /projects/{id}` 로 소유자를 다른 MANAGER 에게 넘긴다). 이 불변식이 "명시적 MANAGER 최소 1명"(D-019a)을 함축하므로 **`LAST_MANAGER_REQUIRED` 는 도달 불가 → 계약에서 제거**(죽은 오류 코드를 두지 않는다). 워크스페이스의 `LAST_OWNER_REQUIRED` 는 유지.
- **D-018a 워크스페이스 보관 = P2(범위 밖)**: 원본에 요구가 없고 워크스페이스 삭제 기능도 없으므로 보관할 이유가 없다. 계약에 오퍼레이션을 두지 않는다.
- **D-015a 상태 카테고리 불변**: 상태를 만든 뒤 카테고리는 바꿀 수 없다(기존 Task 의 완료 의미가 바뀌므로). 바꾸려면 새 상태를 만들고 옮긴 뒤 보관.
- **D-021a**: "프로젝트당 최대 50개"는 **활성(보관되지 않은) 필드** 기준.
- **D-026a**: 마감 임박 = 사용자 시간대 기준 오늘부터 3일 이내(설정값). 알림 수신자 규칙은 요구사항 A-26 을 따른다.
- **D-027a**: 감사 이벤트에 로그아웃·비밀번호 변경·Task 보관/복원 포함.
- **D-040 프로젝트 상태 값**: `PLANNED`, `ACTIVE`, `ON_HOLD`, `COMPLETED`, `CANCELLED`(보관 `archivedAt` 과 별개).
- **우선순위 정렬(원본 §18)**: 지연·마감 임박 대시보드 = P1(Phase 7), 워크플로 상태 편집·전환 규칙 = P1(Phase 4 — 기본 상태 4종으로 P0 동작), 활동 이력은 P1 이지만 기록은 Phase 3 부터 시작(§8·§11).

## D-038 · P1-T01 실측으로 확정·보정한 것 · Accepted · 2026-10-25
- **D-029a — `shared` 모듈 예외**: 업무 모듈 간에는 "상대 모듈의 application·domain 만" 규칙을 그대로 적용하되, `shared` 는 **같은 계층에서** 어느 모듈이든 쓸 수 있다(예: `task.infrastructure` → `shared.infrastructure` JDBC 헬퍼). 대신 `shared` 는 다른 어떤 모듈에도 의존할 수 없다(ArchUnit 강제).
- **D-007a — Instant 바인딩**: MariaDB Connector/J 3.5.10(3.5.11 도 같음 — D-079)의 `InstantCodec` 은 URL 시간대 옵션을 무시하고 JVM 기본 시간대로 저장한다 → `Instant` 는 `JdbcValues.utc()` 로 UTC `LocalDateTime` 바인딩. JDBC URL 에는 `connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true&preserveInstants=true`(세션 `time_zone='+00:00'`·`Timestamp` 변환). 서버 전역 시간대를 `+09:00` 으로 바꿔도 통과하는 테스트로 증명. JDK 21 의 `Clock.tick(…, 1µs).millis()` 0 나눗셈 버그 때문에 `MicrosecondClock` 사용.
- **D-012a 보강**: Spring Security 7.1 의 `csrf().spa()` 는 XOR 마스킹된 `_csrf` 폼/multipart 파라미터로 **실제 우회됨**(마스킹 값은 쿠키 값을 아는 쪽이 만들 수 있음)을 실측 → `HeaderOnlyCsrfTokenRequestHandler`(헤더 원문 비교, 마스킹 없음). BREACH 비해당 근거: 토큰이 HTML 에 실리지 않고 응답 압축 기본 꺼짐.
- **Flyway 12.4 ↔ MariaDB 12.3**: "검증된 최신 버전(11.7)보다 새 버전" **경고만** 내고 동작. 11.8 LTS 로 내려도 같은 경고 대상이라 이득 없음 → 12.3 유지, 실제 12.3 에 대한 마이그레이션 테스트로 위험을 관리.
- `@ServiceConnection` 대신 `@DynamicPropertySource` 로 `TASKFLOW_DB_*` 를 채운다(실제 JDBC URL 옵션을 우회하지 않도록). Testcontainers 는 cnf 정본을 컨테이너에 복사(0644).
- prod 프로필: 필수 환경 변수가 없으면 기동 전에 한 번에 거부(`ProductionSettingsInitializer`), 쿠키는 항상 Secure.

## D-037 · 개발 서비스 포트는 루프백에만 · Accepted · 2026-10-25
- compose 의 MariaDB(3306)·Mailpit(1025/8025)는 `127.0.0.1` 에만 바인딩한다. 개발 비밀번호가 공개 값이고 Mailpit UI 에는 비밀번호 재설정 링크가 보이기 때문이다. Mailpit 은 `MP_ALLOWED_HOSTS=localhost,127.0.0.1` 로 DNS 리바인딩을 막는다(다른 호스트명으로 접근하면 403 — Phase 8 에서 컨테이너 간 접근이 필요하면 목록에 추가).
- CI 의 `gradle/actions/setup-gradle@v6` 는 `cache-provider: basic`(MIT·무료) — 기본값(Enhanced)은 상용 약관 동의가 필요해 쓰지 않는다.

---

## 변경 이력
| 날짜 | 변경 | 승인 |
|---|---|---|
| 2026-10-25 | 최초 작성 (D-001 ~ D-034) | Queen |
| 2026-10-25 | D-035 콜레이션, D-036 환경 변수 추가 (병렬 작업자 간 일치용) | Queen |
| 2026-10-25 | D-002 프런트 버전 보정, D-012a(CSRF 헤더 전용), D-036 보정, D-037(루프백 바인딩) | Queen |
| 2026-10-25 | D-038(P1-T01 실측: D-029a·D-007a·Flyway 경고), D-039(권한·소유자 불변식·워크스페이스 보관 P2·D-040 프로젝트 상태) | Queen |
| 2026-10-25 | D-041(스키마 실측 P-01~10, D-035 nopad_bin 정정), D-042(READ COMMITTED), D-043(i18n), D-044(권한·이력 세부) | Queen |
| 2026-10-25 | D-045(테스트 전략 제안), D-046(마이그레이션 질문), D-047(일관성 검토 B — **D-045 마일스톤 항목 정정**, 참여자 50, 레이트 리밋 한도, Phase 1 게이트, E2E 배치) | Queen |
| 2026-10-25 ~ 2026-10-31 | D-048 ~ D-058 (P0-T07·T08 검토 반영, Phase 1·2 실측, Phase 3 P3-T01·T02, 환경 변수 템플릿 위치, E2E 격리) — 날짜는 각 항목 제목 | Queen |
| 2026-10-31 | D-059(Phase 3 게이트), D-060(사용자 정의 필드 오류 위치 정본 + 보완), D-061(P4-T01 workflow 확정 사항), D-062(P4-T02 customfield 확정 사항 — 보관 옵션 판정 정밀화, D-021 보완), D-063(Phase 4 보안 검토 — JSON 스칼라 강제 변환 전역 차단·날짜/시각 범위, 수정 라운드 확정 사항) | Queen |
| 2026-11-13 | D-104(Phase 8 8차 결과 — P8-T12 17개 화면 ko/en·뷰포트·키보드·axe·오류/빈 상태 점검(E2E 109 — 결함 6건은 원장·`test.fail()` 로 붙잡음, 리뷰 R1 medium → 재작업), P8-T16 1단계 CI Java 의존성 점검 OSV-Scanner 2.7.1(다이제스트 고정, 런타임 차단·판정 불가 실패 — 리뷰 R1 medium fail-open 을 Queen 이 되돌림, 원격 미실행), P8-FIX-B6 prod `trusted-proxies` 거부·상수 한정자·스캔 보강·대조군, 새 카드 P8-FIX-B7·F1·F2, 주간 사용량 한도로 11-10 → 11-13 멈춤, Queen 재검증 2256·876·E2E 109 기대대로·가드 4, §13.9.1 표 깨짐 정정, 결정 대기 commons-lang3 카드) | Queen |
| 2026-11-10 | D-103(Phase 8 7차 결과 — P8-T13 1단계 E2E ko·en 전체 47·E2E-13·`checkScreen` 전환 대기·en 접근 이름 결함(WCAG 2.5.3), P8-FIX-B4 P-21 54/54·TS/AC 태그·수용 기준 테스트·V-10(리뷰 R1 high → 재작업), P8-FIX-B5 이른 400 CORP·폼 상한 테스트·신뢰 대역 첫 글자/실제 속성 검사·JVM 옵션 인자 파일(prod 로그 첫 줄 JSON), 새 카드 P8-FIX-B6, Firefox·WebKit 미검증, Queen 재검증 main `b87b1a2` 2252·876·E2E 47/47·가드 2·P-12 재집계·풀스택 확인) | Queen |
| 2026-11-10 | D-102(Phase 8 6차 결과 — P8-T21 CORP·방화벽/ERROR 400 보안 헤더(HeaderWriterFilter ERROR 디스패치)·JSON 중복 키 거부·토큰 상한 20,000·폼 상한 8KB, P8-FIX-B2 테스트 위생·`TASKFLOW_TRUSTED_PROXIES` CIDR 검사, P8-T17 설치·운영·백업/복구 문서 + 복구 리허설 2회, 새 카드 P8-FIX-B5, Queen 재검증 main `65c3b59` 2234·876·E2E 30/30·가드 2·풀스택 확인) | Queen |
| 2026-11-09 | D-101(Phase 8 5차 결과 — P8-T15 compose 풀스택 프로필(전용 DB·verify-full DB TLS·신뢰 프록시 nginx /32·E2E opt-in·익명 볼륨 0 — 리뷰 R1)·worktree 함정·풀스택 E2E 불안정 1건(E2E-04 axe → T12/T13), P8-T23 Phase 8 판정 재료(§13.9.1·P-21 53/54 보고 사각·P-12), Queen 결정 Q-09 해소·새 카드 P8-FIX-B4·§7 이름 정정, Queen 재검증 main `832bd2a` — 풀스택 문서 명령 글자 그대로·가드 2), 사용자 결정으로 남긴 dangling 볼륨 4개·검증 이미지 | Queen |
| 2026-11-08 | D-099(Phase 8 4차 결과 — P8-T25 신뢰 프록시의 X-Forwarded-For 로 클라이언트 IP(필수 변수 `TASKFLOW_TRUSTED_PROXIES` — Queen 1안)·nginx 전달 헤더 정리·P8-T09 1단계 V10 측정(**V10 채택 안 함** — Queen, 3단계 생략)·토큰 상한 보존량(→ P8-T21 ⑦)·P8-T06 중복 세션·CSRF 쿠키 방어(만료 머리 바이트 상한 — 리뷰 R1), 남은 위험 기록, 다른 카드로 넘긴 입력, Queen 재검증 main `1302297`), D-036 표에 `TASKFLOW_TRUSTED_PROXIES`, D-100 **Proposed**(운영 쿠키 `__Host-` 접두사 — 사용자 결정 대기) | Queen |
| 2026-11-08 | D-098(Phase 8 3차 결과 — P8-T05 prod 로그 ECS JSON 한 줄(logback-spring.xml prod 절)·P8-FIX-B3 **P8-S-01 HIGH** JSON 본문 상한(문서 2 MiB 등 → 400 MALFORMED_REQUEST, nginx /api/ 2m)·P8-T20 1단계 판정(P8-S-02~06 LOW, 의존성 0)·P8-T08 Q12 고정·마감 작업 카테고리 키셋·대시보드 이중 계산 제거, P8-T21 범위 확정(⑤ 방화벽 400 보안 헤더 추가), 다른 카드로 넘긴 입력, Queen 재검증 main `f5f4865`) | Queen |
| 2026-11-08 | D-096(Phase 8 2차 결과 — P8-FIX-B1 엔진 밸브로 `Accept-Language` 제거(fieldErrors message 의 언어 변화 — ADR-007 준수)·P8-T10 상태 메뉴 지연 생성(Queen 전후 측정 응답 후 −26%·힙 155 → 91 MB)·P8-T04 운영 DB 검증 TLS(필수 변수 2개 — 카드와의 차이 수락), 새 카드 P8-FIX-B2, 다른 카드로 넘긴 입력, Queen 재검증 main `570d34e` 2170·876), D-036 표에 TLS 변수 2개, D-097 **Proposed**(prod `sslMode` 허용 값 — 사용자 결정 대기) | Queen |
| 2026-11-08 | D-095(Phase 8 1차 결과 — P8-T07 컨테이너 경로 거부 problem 형식(밸브·정리·Queen 결정)·P8-T11 프런트 정리·P8-T14 컨테이너 이미지, 새 카드 P8-FIX-B1·P8-T25, 다른 카드로 넘긴 입력, Queen 재검증 main `906db1a` 2149·868·E2E 30/30·가드 3) | Queen |
| 2026-11-07 | D-091(Phase 8 계획 — 카드 P8-D01~D03·P8-T01~T24, 팩토리 실행 체계(worktree 위치·동시 3·게이트 포함 E2E 독점·진행 메모·통합 절차), 파일 직렬화 묶음, 1차 제안 T07 ∥ T11 ∥ T14), D-092·D-093·D-094 **Proposed**(P7-S-04 두 대안 · 쓰기/업로드 레이트 리밋·첨부 용량 값 · 작업자 커밋 방식 — 사용자 결정 대기) | Queen |
| 2026-11-07 | D-090(Phase 7 게이트 통과 — 2138·857·E2E 30 ×2·preview·perf 19, NFR-122 p95 ≤ 13.1 ms·NFR-123 33·53 ms, 계약 89/89, 성능 2단계 오라클·계획 가드·접근 프로젝트 수 축 → Phase 8) | Queen |
| 2026-11-07 | D-089(P7-FIX-B1 확정 — 보안 체인 앞 쿼리 해석 필터(Tomcat 규칙·`?=1`·1,001개 포함)·`FormContentFilter` 끔·쿼리 정수/날짜/UUID 엄격화(필수 빈 값은 `REQUIRED` 유지)·계약 설명 보강) | Queen |
| 2026-11-07 | D-088(AC-267 구현 확정 — 지연·임박 수만 링크, 0건도 링크, 접근 이름 = 라벨 + 숫자 + 목적지, 초점은 이 탭의 라우터 이동일 때만, 공식 E2E 단계 없음(AC 유형 API+UI)) | Queen |
| 2026-11-07 | D-087(P7-T01 2단계 — 마감 후보 쌍 키셋·조인 고정·진행 가드(40k 3.1 → 1.2 s, 고정 26문장 수용), 판정식 한 곳, 집계·마일스톤 연결·지연 목록 계획 고정, V10 보류) | Queen |
| 2026-11-07 | D-086(P7-T05 보안 결과 — CRITICAL/HIGH 0, P7-S-01 쿼리 디코딩 500 → 보안 체인 앞 400 `MALFORMED_REQUEST`·로그 값 없음, P7-S-02·03·05 쿼리 UUID·날짜·정수 엄격화(D-071 원칙 확장, D-063 쿼리 날짜 예외 Superseded), P7-S-04 접근 프로젝트 수 비용은 Phase 8) | Queen |
| 2026-11-07 | D-085(P7-T04 E2E 결과 — 자정 가드·`e2e:render` 분리, AC-267 은 구현(지연·임박 수 → 해당 목록, P7-FIX-F1), 보드 2,000 카드 렌더 F-1 은 Phase 8, E2E-05 시간 위험은 게이트에서 저부하로) | Queen |
| 2026-11-07 | D-084(P7-T03 1단계 확정 — 시드는 SQL 생성기(시퀀스 엔진 + CRC32·가드·시험 전용 비밀번호), `@seed_today` + 고정 시계, NFR-121 해석(TEAM 50 + 개인 100), 측정 사용자 배치, DEF-20261107-01·02 → P7-T01 2단계, Q12 는 Phase 8 후보, D-072 문턱 32 유지, Queen 1925·perf 16 녹색) | Queen |
| 2026-11-07 | D-083(P7-T01 1단계 확정 — 범위 재료 `ProjectScopeQueries`(같은 SQL 조각)·범위 파라미터 404 는 정본 판정, `TaskCounting.dueSoonUntil` 가시성·`TaskViewAssembler.summaries` 승인, overview 한 문장·프로젝트 대시보드 REPEATABLE_READ, 표시 이름 콜레이션 정렬, 문장 수 6/6/6/4, 판정식 두 벌은 2단계에서 한 곳으로) | Queen |
| 2026-11-07 | D-082(P7-T02 프런트 대시보드 확정 — 쿼리 키는 `taskKeys.all`·`projectKeys.lists()` 아래, 개요 탭 프로젝트 대시보드도 120초 폴링·구독자 하나, 지연 일수 = 서버 `today` − 마감일, 개요 탭 수치는 `getProjectDashboard` 한 응답, URL 상태, 시간대 변경 시 무효화, Switch 설명은 `aria-describedby`) | Queen |
| 2026-11-06 | D-081(Phase 7 계획 — dashboard 는 범위·조합만·판정식은 task 공개 API `TaskDashboardQueries`, 범위 파라미터(교집합·보관 프로젝트 200 빈 결과), 한 응답의 한 시점, 임박 창 하나(ADR-012 §8 #4), 지연 일수는 서버 `today`, 대표 규모 시드 `database/seed/`, P6-S-02 는 P7-T01 2단계, 동시 작업자 3) | Queen |
| 2026-11-02 | D-080(P6-T06 보안 2단계 — 댓글 목록 응답 상한·`listCommentReplies`(88 → 89)·DEBUG 거부 값 로거 고정·짝 없는 서로게이트 400, 관찰 판정) | Queen |
| 2026-11-02 | D-079(P6-FIX-B1 — 커밋 뒤 첨부 파일 삭제·E7 범위·Connector/J 3.5.11·allowLocalInfile=false·체크리스트 공백 6건·AR-16) | Queen |
| 2026-11-02 | D-078(P6-T06 보안 1단계 — 지운 첨부 파일은 커밋 뒤 삭제(D-025 정정), Connector/J 3.5.11·allowLocalInfile=false, 마감 작업 비용은 Phase 7, 관찰 기록) | Queen |
| 2026-11-02 | D-077(P6-T02 collaboration — 판정 순서, 잠금 순서 최종·승격 없음, `TaskComments` 공개 API·어댑터 승인, 본문 원문 저장, 404 본문, 문서 차이, 남긴 위험(DEBUG 로그 거부 값)) | Queen |
| 2026-11-02 | D-076(P6-T01 attachment — multipart 즉시 해석과 413/400 순서, Tomcat 파트 헤더 4KB 승인, 업로드 처리·잠금 순서, collaboration 공개 API, 세부, 테스트 저장소, 남긴 위험) | Queen |
| 2026-11-02 | D-075(P6-T04 프런트 협업 — XHR 업로드·CSRF 헤더 1회 재시도, 형식은 서버만·20MB 사전 거부, URL 상태, 폴링은 알림 배지만, 남긴 위험) | Queen |
| 2026-11-01 | D-074(P6-T03 notification·활동 이력 — `TaskAssigneeChanged` 필드·발행 지점, `TaskNotificationQueries`, 읽음 처리는 보이는 알림만, 응답 표현, 삽입 수 세기, 스케줄 스위치·테스트에서 끔·E2E 주의) | Queen |
| 2026-11-01 | D-073(Phase 6 계획 — attachment → collaboration → notification 분할, `CommentCreated` 이음매, attachment → task 공개 API, ADR-008 Proposed 확정(자체 판별·저장 키·임시 파일, 치수 상한은 MVP 제외), contentType 매개변수 없음, multipart 오류, 알림 dedupe 키·작업 주기) · D-052 의 의존성 422 순서를 D-066 으로 Superseded 표시 | Queen |
| 2026-11-01 | D-072(Phase 5 게이트 — 받아들인 것·미룬 것: 순환 판정 문턱 32 유지, 응답 압축 Phase 8, 구성원 추가 대상 행 잠금 유지, 화면이 먼저 막는 오류 문구, 접근성 잔여·대량 렌더 미측정) | Queen |
| 2026-11-01 | D-071(P5-FIX-B1 — FORCE INDEX 고정, 간선 상한 상수, 단계별 도달 탐색, 쿼리 불리언 원값 판정, 부모 Task 소속 확인 뒤 잠금, 남은 workflow 상태 공유 잠금 오라클 → P5-FIX-B2) | Queen |
| 2026-11-01 | D-070(P5-T04 간트·마일스톤 — 간트 필터, 일정 변경 실패 처리·즉시 원위치, 연결 409 사전 확인 흐름, 드래그 범위, truncated 문구, 남긴 것) | Queen |
| 2026-11-01 | D-069(P5-T06 보안 검토 — MEDIUM 2·LOW 3 모두 수정: subtask_count 별도 집계, 타임라인 간선 응답 상한 5,000·의존성 추가 비용, 의존성 삭제도 프로젝트 행 잠금(D-064 정정), 연결 전 소속 판정, 쿼리 불리언 true/false 만) | Queen |
| 2026-11-01 | D-068(P5-T03 리스트·칸반 — 허용 안 된 전환은 표시만, 잘못된 주소 처리, 드래그 범위(마우스만), 문구, 함께 고친 것, 남긴 위험) | Queen |
| 2026-11-01 | D-067(P5-T00 스파이크 — 간트·칸반 드래그 모두 자체 구현, 추가 패키지 없음, D-002 표 갱신) | Queen |
| 2026-11-01 | D-065(P5-T02 milestone 1단계 — 연결·해제 판정 순서, 참조 판정이 보관 판정보다 먼저, 마일스톤 행 version 불변, 감사 대상 아님), D-066(P5-T01 task — 의존성 판정 순서·순환이 상한보다 먼저, 보드 truncated 판정, 테스트 차단기·경쟁 횟수) | Queen |
| 2026-11-01 | D-064(Phase 5 계획 — task ↔ milestone 경계(SPI·집계), 증분 연산은 Task version 불변, 잠금 순서, 간트·드래그는 스파이크 뒤, 동시 작업자 3 — D-057 의 "실제 조인" 정정) | Queen |
