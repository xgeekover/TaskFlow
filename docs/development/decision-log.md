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
**백엔드** — Spring Boot BOM 이 관리하는 버전을 덮어쓰지 않는다.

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
| MariaDB Connector/J | 3.5.10 | (4.0.0 이 막 나왔지만 Boot 관리 버전 사용) |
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
| @dnd-kit/* , 간트 | Phase 5 에서 선정 | 후보: @dnd-kit/core 6.3.1, 간트는 자체 SVG 또는 @svar-ui/react-gantt(MIT) — ADR-009 |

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
- 보드·타임라인처럼 구조화된 응답은 페이지 대신 상한(예: 프로젝트당 활성 Task 2,000)을 둔다.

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
- 프로젝트 보관(`projects.archived_at`): 읽기 전용, 기본 목록·대시보드에서 제외. 워크스페이스 보관은 P1.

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
- 옵션(`custom_field_options`): 라벨·색·순서·보관. 쓰기 시 활성 옵션만 허용, 보관된 옵션은 기존 값 표시용으로 유지.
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
- 삭제는 소프트 삭제(메타데이터 `deleted_at`), 물리 정리는 P2.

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
- 정확히 일치해야 하는 식별 문자열(정규화된 이메일, `field_key`, 저장 키, dedupe 키, 토큰 해시 등)은 `utf8mb4_bin`(또는 ASCII 바이너리) — 대소문자·악센트 무시 비교로 서로 다른 값이 같은 값으로 취급되지 않게.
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

---

## 변경 이력
| 날짜 | 변경 | 승인 |
|---|---|---|
| 2026-10-25 | 최초 작성 (D-001 ~ D-034) | Queen |
| 2026-10-25 | D-035 콜레이션, D-036 환경 변수 추가 (병렬 작업자 간 일치용) | Queen |
