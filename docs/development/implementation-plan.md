# TaskFlow 구현 계획 (Implementation Plan)

> 교차 결정은 `decision-log.md`, 진행 상태는 `current-status.md`. 이 문서는 **단계·작업·소유권·게이트**를 정한다.
> 작업 카드는 단계 시작 시점에 상세화한다(뒤 단계를 미리 과하게 쪼개지 않는다).

## 1. 단계 개요와 게이트

| Phase | 목표 | 통과 기준(요약 — 프롬프트 §11) | 우선순위 |
|---|---|---|---|
| 0 | 환경 점검·요구사항·ADR·ERD·OpenAPI·테스트 전략·운영 체계 | 기존 작업 보존, 핵심 요구사항·범위 문서화, **의존성 및 미확정 사항 기록**, 다음 작업이 명확 | — |
| 1 | 기반: FE/BE 빌드, compose(MariaDB), Flyway, 공통 오류, 헬스, 테스트 기반, CI | FE·BE 빌드 성공, DB 기동, 마이그레이션 적용, 테스트 명령 문서화 | P0 |
| 2 | 인증·워크스페이스 | 인증·인가 테스트, 타 워크스페이스 차단, 세션·CSRF 검증, DB 통합 테스트 | P0 |
| 3 | 프로젝트·Task 도메인 | 도메인 규칙, 잘못된 프로젝트 참조 차단, 담당자·참여자 검증, 충돌 테스트 | P0 |
| 4 | 워크플로·사용자 정의 필드 | 타입 불일치·타 프로젝트 필드·필수 필드 차단, 보관 시 값 보존 | P0(필드)/P1(전환 규칙) |
| 5 | 업무 뷰: 리스트·칸반(P0), 간트·의존성·마일스톤(P1) | 뷰 간 일관성, 순환 의존 차단, 일정 검증, 주요 E2E | P0/P1 |
| 6 | 협업: 댓글·첨부(P0), 활동 이력·알림(P1) | 파일 권한, 업로드 검증, 연결 무결성, 알림 중복 방지 | P0/P1 |
| 7 | 통합 대시보드 | 권한 데이터만 집계, 완료/취소 구분, 집계 정확성, 대표 규모 성능 | P0(기본)/P1(지연) |
| 8 | 안정화·배포 준비 | 전체 빌드·필수 테스트, 중요 보안 결함 없음, 신규 설치·마이그레이션, 문서·한계 명시 | — |
| 9 | v1.0 뒤 기능(계약 `x-taskflow-phase: 9`) — 첫 기능 위키(§5H, D-123~D-127 — 끝남). 둘째 WBS(§5I, D-128~D-133 — 위키 뒤, 마이그레이션 V11) | 카드마다 팩토리 게이트, 마지막 카드에서 전체 게이트(위키 W14 — AC-376 · WBS WBS-14 — AC-392) | — |

**겹쳐 실행 규칙**: Phase 0 설계 산출물에 의존하지 않는 Phase 1 골격 작업(P1-T01, P1-T03, P1-T04)은 Phase 0 문서 작업과 **병렬로 시작**한다(교차 결정은 이미 `decision-log.md` 에 고정). 단 Phase 1 은 Phase 0 이 통과되기 전에는 완료로 표시하지 않는다.

## 2. 파일 소유권 지도 (병렬 충돌 방지)

| 경로 | 소유자 | 비고 |
|---|---|---|
| `CLAUDE.md`, `docs/development/{decision-log,implementation-plan,current-status,repository-assessment}.md` | Queen | 작업자는 제안만 |
| `docs/requirements/**` | product-analyst | |
| `docs/architecture/**`, `contracts/**`, `docs/api/**` | solution-architect | 계약 변경은 Queen 승인 |
| `docs/database/**`, `apps/api/src/main/resources/db/migration/**`, `apps/api/src/test/java/com/taskflow/migration/**`, `database/seed/**` | database-engineer | |
| `apps/api/**` (위 마이그레이션 제외) | backend-engineer | 단계별로 모듈 패키지 단위로 다시 나눔 |
| `apps/web/**` | frontend-engineer | e2e 는 qa-engineer 와 단계별 합의 |
| `docs/development/testing-strategy.md`, `apps/web/e2e/**` | qa-engineer | |
| `apps/api/src/test/java/com/taskflow/security/**`, `docs/development/security-review.md` | security-reviewer | |
| `docker-compose.yml`, `.env.example`, `deploy/**`, `.github/**`, `.dockerignore`, `apps/*/Dockerfile` | devops-engineer | |
| `README.md` | devops-engineer(P1 초안) → Queen 검토 | 실행 명령은 실제 실행한 것만 |
| `docs/operations/**`(Phase 8 신설), `docs/development/release-checklist.md` | devops-engineer(초안) → Queen 확정 | Phase 8 — D-091, 카드 P8-T17·T18 |
| `CONTRIBUTING.md`, `.editorconfig`, `.gitignore` | Queen | |
| `.claude/**` | Queen | 스킬: `taskflow-test`·`taskflow-implement`·`taskflow-security-review`·`taskflow-plan`(Phase 1), `taskflow-release-check`(Phase 8) |
| `contracts/openapi.yaml` 의 `x-taskflow-status` 값 | 구현 작업자(예외) | **작업 카드에 나열된 오퍼레이션에 한해** 구현·테스트 통과 후 `planned`→`implemented` 변경 허용. 그 밖의 계약 변경은 solution-architect + Queen 승인 |

## 3. Phase 0 작업 카드

| ID | 목표 | 담당 | 선행 | 수정 가능 | 산출물 | 완료 조건 |
|---|---|---|---|---|---|---|
| P0-T01 | 저장소·환경 점검, 운영 체계 | Queen | — | Queen 소유 파일, `.claude/agents/**` | assessment, decision-log, CLAUDE.md, agents, 이 계획, current-status | 실측 기반, 결정 근거 기록 |
| P0-T02 | 요구사항·스토리·수용 기준 | product-analyst | P0-T01 | `docs/requirements/**` | requirements-v1, user-stories, acceptance-criteria | 핵심 기능 18종·화면 17종·필수 시나리오 15종·E2E 13흐름이 ID 로 추적됨 |
| P0-T03 | 아키텍처 개요 + ADR-001~012 | solution-architect | P0-T01 | `docs/architecture/**` | architecture-overview, ADR 12개 | 결정 로그와 일치, 각 ADR 7개 항목 |
| P0-T04 | ERD·스키마 명세 | database-engineer | P0-T01 | `docs/database/**` | erd-v1, schema-specification | 프롬프트 §6 테이블·제약 전부 + 세션·재설정 토큰 등 필요 테이블, 복합 FK 설계 |
| P0-T05 | OpenAPI 계약 초안 | solution-architect(API) | P0-T01 | `contracts/**`, `docs/api/**` | `contracts/openapi.yaml`, `docs/api/README.md` | 프롬프트 §9 전체 + 화면에 필요한 추가분(변경 제안 목록), 도구 검증 통과 |
| P0-T06 | 테스트 전략 | qa-engineer | P0-T01 | `docs/development/testing-strategy.md` | testing-strategy | 시나리오·E2E → 테스트 ID·단계 매핑, 단계별 게이트 |
| P0-T07 | 문서 간 일관성 반증 검토 | 독립 검토자(읽기 전용) | P0-T02~06 | 없음 | 발견 목록 | 치명/중요 불일치 0 (수정은 원 작성자에게 되돌림) |

## 4. Phase 1 작업 카드

| ID | 목표 | 담당 | 선행 | 수정 가능 | 테스트 명령 | 완료 조건 |
|---|---|---|---|---|---|---|
| P1-T01 | 백엔드 골격: Gradle 래퍼·toolchain 21, Boot 4.1.2 앱, 설정 프로필, 공통 오류(problem+json)·traceId, 보안 기본 체인(CSRF·세션 설정), Actuator 헬스, UUIDv7·Clock·JDBC 시간/UUID 헬퍼, Testcontainers 싱글턴 베이스, ArchUnit 규칙, 계약 드리프트 테스트 골격 | backend-engineer | P0-T01 | `apps/api/**`(마이그레이션 폴더 제외) | `./gradlew build` | 빌드·테스트 통과(Testcontainers 실제 MariaDB), 헬스 UP(DB 포함), 시간·UUID 왕복 테스트 |
| P1-T02 | Flyway 마이그레이션 전체(스키마 명세 기준) + 마이그레이션·제약 테스트 | database-engineer | P0-T04 승인, P1-T01 | 마이그레이션·migration 테스트 | `./gradlew test --tests '*migration*'` | 빈 DB 에 전부 적용, 핵심 제약 부정 테스트 통과 |
| P1-T03 | 프런트 골격: Vite·TS·Router·Query·Mantine·i18n(ko/en)·RHF/Zod, 레이아웃·라우트 뼈대, API 클라이언트(openapi-fetch + CSRF), `gen:api`, Vitest/RTL/Playwright 설정, ESLint | frontend-engineer | P0-T01 (계약은 P0-T05 후 연결) | `apps/web/**` | `npm run lint && npm run typecheck && npm run test && npm run build` | 4개 명령 통과, dev 서버 기동, i18n 키 일치 테스트 |
| P1-T04 | compose(MariaDB 12.3·Mailpit), `.env.example`, MariaDB 설정(utf8mb4), CI 워크플로, 실행 문서 초안 | devops-engineer | P0-T01 | devops 소유 경로 | `docker compose up -d` + 헬스 확인 | DB healthy, utf8mb4·UUID 타입 실측, CI 명령 로컬 실행 |
| P1-T06 | 백엔드 계약 동기화: ErrorCode 54종, Problem 형식(`currentVersion` 항상), FieldErrorCode 매핑, 알 수 없는 JSON 필드 400, UUID 형식 아닌 경로 404, Hikari READ COMMITTED(D-042)+1020→409, 테스트 JVM Asia/Seoul(D-045), ArchUnit AR-01~15 이식 | backend-engineer | P0-T05, P1-T02 | `apps/api/**`(마이그레이션·migration 테스트 제외) | `./gradlew build` | 전체 녹색, 규칙별 깨뜨려 보기 결과 |
| P1-T05 | 통합 검증·스킬 작성(`taskflow-*`)·README/CONTRIBUTING·상태 갱신·커밋 | Queen | P1-T01~04, P1-T06 | Queen 소유 + `.claude/skills/**` | 전체 명령 재실행 | Phase 1 게이트 통과 기록 |

### Phase 1 게이트 목록 (D-047 로 확정 — Queen 이 직접 재실행해 판정)
1. `docker compose up -d --wait` → mariadb·mailpit healthy, DB 설정 실측(utf8mb4·uca1400·`+00:00`·READ-COMMITTED).
2. `cd apps/api && ./gradlew build` **전체 녹색**: 단위 + Testcontainers 통합 + 마이그레이션 V1~V9·제약 부정 테스트 + ArchUnit AR-01~15 + 계약 드리프트 ①②④. (③ 응답 스키마 검증·오퍼레이션별 오류 코드 검사는 Phase 2)
3. 앱 기동 시 compose DB 에 Flyway V1~V9 적용(`flyway_schema_history` 확인).
4. `cd apps/web && npm run lint && npm run typecheck && npm run test && npm run build` 통과 + `npm run e2e` 스모크 통과.
5. 실제 배선: 백엔드(8090, compose DB) 기동 → `/actuator/health` UP, Vite dev 서버 프록시 경유 `/api/v1/**` 무인증 요청이 401 problem+json.
6. 실행 명령이 README·CLAUDE.md 에 "검증됨"으로 문서화(실제 실행한 것만).
7. CI 워크플로 정의 + actionlint 통과(GitHub 실행은 원격 없음 — 미실행으로 기록).
8. `.env.example`: 사용자 전역 권한 규칙 때문에 에이전트가 쓸 수 없음 — 완성본을 사용자가 복사(게이트 위험으로 기록).
- 수락된 설정 보정(D-045): G-04(test 태스크 시간대)는 P1-T06, G-01(Playwright 재시도·trace·baseURL·ko/en 프로젝트)·G-02·G-03 은 프런트 보정 작업으로 Phase 1 안에서 처리.

### E2E 도입 단계 (D-045 P-01 → D-047)
| Phase | E2E |
|---|---|
| 1 | E2E-00 스모크(로그인 화면·언어 전환) |
| 2 | E2E-01 회원가입·로그인, E2E-03 팀 워크스페이스 생성 |
| 3 | E2E-02 개인 Todo, E2E-04 프로젝트·구성원, E2E-06 Task 생성·담당자, E2E-12 권한 없는 접근 |
| 4 | E2E-05 사용자 정의 필드 |
| 5 | E2E-07 칸반 상태 변경, E2E-08 간트 일정 변경, E2E-09 마일스톤·의존성 |
| 6 | E2E-10 댓글·첨부 |
| 7 | E2E-11 지연 업무 대시보드 |
| 8 | E2E-13 영어 전체 흐름 + 전체 재실행 |

## 5. Phase 2~8 작업 윤곽 (단계 시작 시 카드로 상세화)

- **Phase 2** — BE: identity(가입·로그인·로그아웃·me·CSRF·재설정·레이트 리밋·세션 무효화), workspace(생성·조회·구성원·역할), 접근 서비스. FE: 로그인·가입·재설정·워크스페이스 화면, 인증 가드, 오류 매핑, 언어 설정. 보안 검토 + 부정 테스트.
- **Phase 3** — BE: project(CRUD·구성원·설정·보관), task(생성·조회·수정·보관/복원·담당자·참여자·우선순위·일정·하위 Task·활동 이력·낙관적 잠금). FE: 프로젝트 목록·상세, Task 상세/편집, 충돌 처리 UI.
- **Phase 4** — BE: workflow(상태 CRUD·전환 규칙·보관 대체), customfield(정의·옵션·값 저장·검증·보관). FE: 필드 설정 화면, Task 폼의 동적 필드 편집.
- **Phase 5** — BE: 리스트 필터/정렬, board, status 변경, timeline, schedule, dependencies(순환 차단), milestones. FE: 리스트·칸반(dnd)·간트·마일스톤. E2E 1~9.
- **Phase 6** — BE: comments(대댓글), attachments(업로드·미리보기·다운로드·권한), activities, notifications(이벤트·스케줄). FE: 댓글·첨부·알림. E2E 10.
- **Phase 7** — BE: dashboard(overview·my-tasks·overdue·project). FE: 통합 대시보드·내 업무. E2E 11. → 카드 §5F(D-081)
- **Phase 8** — 전체 회귀·보안 검토·성능 점검·ko/en 전체 화면 검증·컨테이너 이미지·compose 풀스택·CI·설치/운영/백업 문서·릴리스 체크리스트. E2E 12·13. → 카드 §5G(D-091)

## 5A. Phase 2 작업 카드 (인증·워크스페이스) — 2026-10-25 상세화

대상 오퍼레이션 16개(계약 `x-taskflow-phase: 2`): identity — `getCsrfToken`, `register`, `login`, `logout`, `getCurrentUser`, `updateCurrentUser`, `changePassword`, `requestPasswordReset`, `confirmPasswordReset` / workspace — `listWorkspaces`, `createWorkspace`, `getWorkspace`, `updateWorkspace`, `listWorkspaceMembers`, `addWorkspaceMember`, `updateWorkspaceMember`. (구성원 제거·팀은 프로젝트 정리 절차가 필요해 Phase 3.)

| ID | 목표 | 담당 | 선행 | 수정 가능 | 테스트 명령 | 완료 조건 |
|---|---|---|---|---|---|---|
| P2-T01 | 백엔드 identity·workspace: Spring Session JDBC, 위 16개 오퍼레이션, 레이트 리밋(D-047, 한도는 설정값 — E2E 용 상향 가능), 메일(재설정, 커밋 뒤 발송, ko/en), 감사 이벤트, `WorkspaceAccessService`, 가입 → PERSONAL 워크스페이스(동기 이벤트), 계약 게이트 ③(응답 스키마 검증)·P-20(오퍼레이션별 오류 코드) 도입, 구현 오퍼레이션 `implemented` 전환 | backend-engineer | Phase 1 | `apps/api/**`(마이그레이션 제외 — 스키마 변경 필요 시 보고), `contracts/openapi.yaml` 의 대상 16개 `x-taskflow-status` 값만 | `./gradlew build` | 전체 녹색, 오퍼레이션별 정상·오류·권한 부정 테스트, 응답이 계약 스키마와 일치 |
| P2-T02 | 프런트 인증·워크스페이스: CSRF 부트스트랩·재시도, 인증 상태·가드·401 처리, 로그인·가입·재설정 요청/확정·계정 설정(언어·시간대·비밀번호 변경)·워크스페이스 목록/생성/관리(구성원·역할) 화면, 오류 코드 → 메시지 소진 매핑, ko/en | frontend-engineer | Phase 1 | `apps/web/**`(e2e 제외) | `npm run lint && npm run typecheck && npm run test && npm run build` | 4명령 통과, 화면 상태(로딩·빈·오류·403/404·409·429) 처리, RTL 테스트 |
| P2-T03 | E2E-01(가입·로그인·로그아웃, ko + `@en`)·E2E-03(팀 워크스페이스 생성·구성원 추가·역할), 실제 스택(compose DB + bootRun + Vite)으로 실행하는 Playwright 설정, CI e2e 잡 | qa-engineer | P2-T01, P2-T02 | `apps/web/e2e/**`, `apps/web/playwright.config.ts`, `.github/workflows/ci.yml`(e2e 잡 — 예외 허용) | `npm run e2e` | 두 흐름 통과(재시도 없이), axe 위반 0(심각·중대) |
| P2-T04 | Phase 2 보안 검토(반증형): CSRF·세션 고정·로그아웃/재설정 후 세션 무효·IDOR·역할·레이트 리밋·계정 열거·감사 롤백 함정 | security-reviewer | P2-T01 | `apps/api/src/test/java/com/taskflow/security/**`, `docs/development/security-review.md` | `./gradlew test --tests 'com.taskflow.security.*'` | CONFIRMED 결함 0(또는 수정 완료), 부정 테스트 실행 기록 |
| P2-T05 | 통합 검증·게이트·문서 갱신·커밋 | Queen | P2-T01~T04 | Queen 소유 | 전체 재실행 | Phase 2 게이트(원본 §11) 기록 |

- 병렬: P2-T01 ∥ P2-T02(디렉터리 분리). 이어서 P2-T03 ∥ P2-T04. 결함은 원 작업자에게 되돌린다.
- Phase 2 게이트(원본 §11): 인증·인가 테스트 통과 · 다른 워크스페이스 데이터 접근 차단 · 세션 보안 및 CSRF 검증 · DB 통합 테스트 통과 (+ E2E-01·03, 계약 게이트 ③·P-20).

## 5B. Phase 3 작업 카드 (프로젝트·Task) — 2026-10-25 상세화

대상 오퍼레이션 26개(계약 `x-taskflow-phase: 3`): project 11(`listProjects`, `createProject`, `getProject`, `updateProject`, `archiveProject`, `restoreProject`, `listProjectMembers`, `addProjectMember`, `addProjectMembersFromTeam`, `updateProjectMember`, `removeProjectMember`) · task 7(`listTasks`, `createTask`, `getTask`, `updateTask`, `archiveTask`, `restoreTask`, `replaceTaskParticipants`) · team 6(`listTeams`, `createTeam`, `updateTeam`, `listTeamMembers`, `addTeamMember`, `removeTeamMember`) · workflow 1(`listWorkflowStatuses` — 읽기 전용, 상태 편집은 Phase 4) · workspace 1(`removeWorkspaceMember`).

| ID | 목표 | 담당 | 선행 | 수정 가능 | 완료 조건 |
|---|---|---|---|---|---|
| P3-T01 | 백엔드 project·team·workflow(시드·목록)·워크스페이스 구성원 제거: 프로젝트 CRUD·보관/복원·소유권 이전(D-019b), 프로젝트/팀 구성원(상한·역할·VIEWER 강등 시 배정 해제), **가입 연쇄 완성**(`WorkspaceCreated` → 기본 프로젝트 → `ProjectCreated` → 기본 상태 4종, D-053), 구성원 제거 이벤트(`…Removing` — Task 정리는 P3-T02 가 구독), `ProjectAccessService`(유효 역할: 명시 멤버십 + 워크스페이스 OWNER/ADMIN 의 암묵 MANAGER) | backend-engineer | Phase 2 | `apps/api/**`(마이그레이션 제외), 계약의 해당 오퍼레이션 `x-taskflow-status` 만 | `./gradlew build` 녹색, 오퍼레이션별 정상·오류·권한·IDOR 테스트 |
| P3-T02 | 백엔드 task: 생성·조회·수정·보관/복원(하위 연쇄 D-018)·참여자 교체·목록(필터·정렬·페이지), 하위 Task 깊이 1·상한 200, 담당자/참여자 검증(D-020), 상태 카테고리 사본·`completed_at`(P-02), 활동 이력(`cause`·설명 값 null), 낙관적 잠금, 구성원 제거 이벤트 구독(배정 해제·참여 삭제·보관 Task 포함), 사용자 정의 필드 값은 Phase 4 전까지 "필드 없음"으로 처리(제출 시 `CUSTOM_FIELD_NOT_IN_PROJECT`) | backend-engineer | P3-T01 | 같음 | 같음 + 동시성 테스트(버전 충돌) |
| P3-T03 | 프런트: 프로젝트 목록·생성·상세(개요 + 간단 Task 목록)·구성원 관리·보관/복원·소유권 이전, 팀 관리, 워크스페이스 구성원 제거, Task 생성·상세·편집(담당자·참여자·우선순위·일정·하위 Task·보관/복원)·409 충돌 UI, 개인 Todo 빠른 추가 | frontend-engineer | Phase 2 | `apps/web/**`(e2e 제외) | 4명령 통과, RTL 테스트 |
| P3-T04 | E2E-02(개인 Todo)·E2E-04(프로젝트·구성원)·E2E-06(Task·담당자)·E2E-12(권한 없는 접근) + **E2E 전용 DB `taskflow_e2e`**(런처가 멱등 생성, P-10) | qa-engineer | P3-T02, P3-T03 | `apps/web/e2e/**`, `playwright.config.ts`, E2E 스크립트, `ci.yml` e2e 잡 | `npm run e2e` 전체 통과(재시도 0), axe 0 |
| P3-T05 | 보안 검토: 프로젝트·Task IDOR, 역할(VIEWER/MEMBER/MANAGER·암묵 MANAGER), 참여자 ≠ 권한, 구성원 제거 후 접근 차단, 보관 읽기 전용 | security-reviewer | P3-T02 | `com.taskflow.security`, `security-review.md` | CRITICAL/HIGH 0 |
| P3-T06 | 통합 검증·게이트·문서·커밋 | Queen | 전부 | Queen 소유 | 원본 §11 Phase 3 기준 |

- 병렬: P3-T01 ∥ P3-T03 → P3-T02(∥ P3-T03 계속) → P3-T04 ∥ P3-T05 → 수정 → P3-T06.
- Phase 3 게이트(원본 §11): 도메인 규칙 테스트 통과 · 잘못된 프로젝트 참조 차단 · 담당자 및 참여자 검증 · 동시 수정 충돌 테스트 통과 (+ E2E-02·04·06·12, 가입 연쇄 완성).

## 5C. Phase 4 작업 카드 (워크플로·사용자 정의 필드) — 2026-10-31 상세화

대상 오퍼레이션 13개(계약 `x-taskflow-phase: 4`): workflow 5(`createWorkflowStatus`, `updateWorkflowStatus`, `archiveWorkflowStatus`, `getWorkflowTransitions`, `replaceWorkflowTransitions`) · customfield 8(`listCustomFields`, `createCustomField`, `updateCustomField`, `archiveCustomField`, `restoreCustomField`, `createCustomFieldOption`, `updateCustomFieldOption`, `archiveCustomFieldOption`). 권한·오류 경계·검사 순서는 계약 오퍼레이션 설명이 정본, 테스트 목록은 `testing-strategy.md` §13.5.
스키마는 V4(workflow)·V6(customfield)·V3(`project_settings`)에 이미 있다 — **새 마이그레이션이 필요하면 Queen 승인 후 V10 카드로**(그때 §8 값 보존 마이그레이션 테스트 필수).

| ID | 목표 | 담당 | 선행 | 수정 가능 | 완료 조건 |
|---|---|---|---|---|---|
| P4-T01 | 백엔드 workflow: 상태 생성·수정·보관(대체 상태로 이동·`LAST_ACTIVE_STATUS` → `INVALID_DEFAULT_STATUS` 순서·활성 30 상한·기본 상태 정확히 1개), 전환 규칙 조회·전체 교체(`project_settings.version`), `enforceTransitions=true` 면 `updateTask` 의 상태 변경에 `TRANSITION_NOT_ALLOWED`(생성·보관 이동에는 미적용). 이벤트 `WorkflowStatusArchiving` → task 가 구독해 보관되지 않은 Task 이동(`version`·`completedAt`·`cause=STATUS_ARCHIVED`, 보관 Task 는 원래 상태 유지 — D-046). `findDefaultForShare` 를 기본 상태 단건 조회로(D-059 — 상태 행 전부 공유 잠금 제거) | backend-engineer | Phase 3 게이트 | `workflow/**`, task 는 `TaskService`(상태 변경 경로의 전환 검사만)·새 구독 클래스·`TaskRepository`/`JdbcTaskRepository`(일괄 이동), 지원 코드는 새 `WorkflowApi` 헬퍼, 계약의 workflow 5개 `x-taskflow-status` | `./gradlew clean build` 녹색, 오퍼레이션별 정상·오류·권한·IDOR·보관 프로젝트·버전 충돌·보관 ↔ 지정 경쟁 테스트 |
| P4-T02 | 백엔드 customfield: 필드 정의·옵션 CRUD·보관/복원(`fieldKey` 불변·보관 포함 유일·활성 50·옵션 100·`CUSTOM_FIELD_ARCHIVED` 409·감사), `CustomFieldValueService.apply` 실제 구현(해석·유형·옵션·USER 명시 구성원·필수·8종 값 테이블·변경 스냅샷), `clearUserValues`(보관 Task 포함), `CustomFieldValueQuery.valuesFor(taskIds)` 로 Task 응답(`getTask`·`listTasks`·생성·수정)에 **활성 필드 값만**(보관 필드 값은 보존·숨김) | backend-engineer | Phase 3 게이트 | `customfield/**`, task 는 조회 조립(`TaskViewAssembler`·`TaskQueryService`·`TaskViews`·`TaskResponses`)만 — `TaskService`·`TaskRepository` 는 P4-T01 소유(필요하면 보고), 지원 코드는 새 `CustomFieldApi` 헬퍼(`TaskApi` 수정 금지), 계약의 customfield 8개 `x-taskflow-status` | 같음 + 유형별 경계(TS-13)·필수(TS-06)·다른 프로젝트 필드 참조(TS-05)·필드 보관/복원 후 값 보존 테스트 |
| P4-T03 | 프런트: 프로젝트 설정의 워크플로(상태 목록·생성·수정·순서·기본 지정·보관 + 대체 상태 대화상자, 전환 규칙 표 + 강제 토글)·사용자 정의 필드(유형별 생성·설정·옵션 관리·순서·보관/복원) 화면, Task 생성·상세의 유형별 입력(필수·보관 필드 숨김·보관 옵션은 기존 값만 표시)·`fieldErrors[].field` 의 `customFieldValues.<fieldKey>`·`customFieldValues.<제출한 fieldId>` 경로를 모두 해당 입력에, 배열 경로는 필드 묶음 전체 오류로 표시(D-060), 상태 변경 `TRANSITION_NOT_ALLOWED` 안내, 상태 이름 한쪽 입력 시 다른 쪽 제안(FR-145) | frontend-engineer | Phase 3 게이트 | `apps/web/**`(e2e 제외) | 4명령 통과, §13.5 프런트 RTL 목록 |
| P4-T04 | E2E-05(사용자 정의 필드) + E2E-06 확장(필수 필드 비우고 저장 → 오류 → 채우고 저장) + 누적 회귀(E2E-00~04·06·12) | qa-engineer | P4-T01·T02·T03 | `apps/web/e2e/**`, E2E 설정·스크립트, `ci.yml` e2e 잡 | `npm run e2e` 전체 통과(재시도 0, 연속 2회), axe 0 |
| P4-T05 | 보안 검토: 경로에 프로젝트가 없는 `/workflow-statuses/{id}`·`/custom-fields/{id}`·`/custom-field-options/{id}` 의 IDOR(엔터티의 프로젝트로 판정 → 비구성원 404), 역할(MANAGER 만 설정 쓰기, VIEWER/MEMBER 403, 암묵 MANAGER), 다른 프로젝트 필드·옵션·상태 참조, USER 값의 비구성원·다른 워크스페이스 사용자, 불변 필드(`fieldKey`·`fieldType`·`category`) 대량 할당, M-16~M-19 | security-reviewer | P4-T01·T02 | `com.taskflow.security`, `security-review.md` | CRITICAL/HIGH 0 |
| P4-T06 | 통합 검증·게이트·문서·커밋 | Queen | 전부 | Queen 소유 | 원본 §11 Phase 4 기준 |

- 병렬: P4-T01(메인 트리) ∥ P4-T02(**git worktree** — 같은 Gradle 프로젝트 동시 빌드 충돌 방지, 끝나면 브랜치 커밋 → Queen 병합) ∥ P4-T03 → P4-T04 ∥ P4-T05 → 수정 → P4-T06. task 모듈 안에서 P4-T01·T02 의 수정 파일이 겹치지 않게 위 표로 나눴다.
- Phase 4 게이트(원본 §11): 타입 불일치 차단 · 다른 프로젝트 필드 참조 차단 · 필수 필드 검증 · 기존 값 손상 없이 마이그레이션 및 필드 보관 가능(보관 → 값 행 보존·응답에서 숨김 → 복원 → 같은 값 재노출, V10 이 생기면 값 보존 마이그레이션 테스트) (+ E2E-05·06 확장, 구성원 제거 시 USER 값 삭제 B-10).

## 5D. Phase 5 작업 카드 (업무 뷰 — 리스트·칸반·간트·의존성·마일스톤) — 2026-11-01 상세화

대상 오퍼레이션 14개(계약 `x-taskflow-phase: 5`): task 7(`getBoard`, `changeTaskStatus`, `getTimeline`, `changeTaskSchedule`, `listTaskDependencies`, `addTaskDependency`, `removeTaskDependency`) · milestone 7(`listMilestones`, `createMilestone`, `updateMilestone`, `archiveMilestone`, `restoreMilestone`, `linkMilestoneTasks`, `unlinkMilestoneTask`) → 계약 누적 **69/88**. 이미 구현된 `listTasks` 는 `milestoneId` 필터(지금은 항상 빈 결과 — D-057)와 `TaskSummary.milestone`(지금은 null)을 실제 값으로 완성한다.
권한·오류 경계·검사 순서는 계약 오퍼레이션 설명이 정본, 테스트 목록은 `testing-strategy.md` §13.6·TS-08·TS-12·L-09·L-11·L-14·M-13·M-14·M-34~M-38·K-3·K-4. 스키마는 V5(`task_dependencies`)·V7(`milestones`·`milestone_tasks`)에 이미 있다 — 새 마이그레이션이 필요하면 Queen 승인 후 V10 카드로. **모듈 경계(SPI·집계)·잠금 순서·진행 규칙은 D-064.**

| ID | 목표 | 담당 | 선행 | 작업 위치 |
|---|---|---|---|---|
| P5-T00 | 간트 렌더링·칸반 드래그 스파이크(ADR-009 §4.2 결정 절차) | frontend-engineer | Phase 4 게이트 | 스크래치만 |
| P5-T01 | 백엔드 task: 상태·일정 변경, 보드, 타임라인, 의존성 (7) | backend-engineer | Phase 4 게이트 | 메인 트리 |
| P5-T02 | 백엔드 milestone 모듈 (7) + 마일스톤 배선(SPI) | backend-engineer | Phase 4 게이트 · 2단계는 P5-T01 커밋 뒤 | git worktree |
| P5-T03 | 프런트: 리스트·칸반·뷰 허브 | frontend-engineer | Phase 4 게이트 · 드래그는 P5-T00 결정 뒤 | git worktree |
| P5-T04 | 프런트: 간트·마일스톤·Task 상세의 의존성/마일스톤 | frontend-engineer | P5-T00 결정 · P5-T03 공용 선행 커밋 | git worktree |
| P5-T05 | E2E-07·08·09 + E2E-02 확장 + 누적 회귀 + preview 1회 | qa-engineer | P5-T01~T04 병합 | 메인 트리 |
| P5-T06 | 보안 검토 | security-reviewer | P5-T01·T02(배선 포함) | git worktree |
| P5-T07 | 성능 태그 분리·`perfTest`·NFR-123 기록 | qa-engineer | P5-T02 배선 | git worktree |
| P5-T08 | 통합 검증·게이트·문서·커밋 | Queen | 전부 | — |

**P5-T00 — 간트·드래그 스파이크** (frontend-engineer)
- 목표: ADR-009 §4.2 의 세 후보(자체 SVG · `@svar-ui/react-gantt` · `frappe-gantt`)를 같은 시나리오 3개 — ① 응답 상한 2,000건 타임라인의 렌더·스크롤·확대 ② 드래그 이동·크기 조절 → `changeTaskSchedule`(+`version`) 호출, 409 면 원위치 ③ 키보드만으로 일정 변경(막대 포커스 → Enter → 날짜 대화상자) — 로 평가표를 채점하고, 칸반 드래그 라이브러리(`@dnd-kit` 계열 — D-002 후보)를 React 19·StrictMode·키보드 센서·스크린 리더 안내(우리 i18n 문구로 교체) 기준으로 확인한다. 후보의 최신 버전·라이선스·peer·게시일·의존성 수는 레지스트리에서 실측한다(D-002 — 확인하지 않은 버전 선언 금지). 필수 통과 기준에서 확실히 탈락하는 후보는 근거와 함께 구현 없이 기각해도 된다.
- 수정 가능: 스크래치 `p5-t00/` 만(프로토타입은 그 안의 독립 프로젝트) · 수정 금지: 저장소 전부(`package.json`·lock·`apps/web/src` 포함)
- 입력: ADR-009 §3.6·§4.2, D-002·D-004, ADR-007 §3.6(날짜 전용 의미), FR-061~068·FR-101~107·FR-126, testing-strategy §11 K-3·K-4, 계약 `Timeline`·`Board`·`changeTaskSchedule`·`changeTaskStatus`
- 산출물: `p5-t00/spike-report.md` — 후보별 평가표(필수 4종 판정 + 실측: 2,000건 렌더 시간·스크롤 프레임·lazy 청크 gzip), 추천 1개와 근거·정확한 버전·라이선스, 기각 이유, D-002·ADR-009 반영 문안 초안, 드래그 라이브러리 추천(버전·키보드·안내 문구), 미측정 항목
- 테스트: 프로토타입 측정 스크립트(수치는 보고서에) · 완료: 필수 통과 기준 4종(접근성·키보드, 라이선스, React 19, 날짜 밀림 없음)의 판정이 실측 근거와 함께 있다
- 통합: Queen 결정 → 새 D-번호 + D-002 버전 고정 + ADR-009 §3.6 Accepted·§4.2 기각 이유(Queen 또는 solution-architect) → P5-T03(드래그)·P5-T04 에 전달

**P5-T01 — 백엔드 task** (backend-engineer, 메인 트리)
- 목표: `changeTaskStatus`·`changeTaskSchedule` 은 `updateTask` 의 상태·일정 변경과 **같은 규칙·같은 코드 경로**(전환 검사 `TransitionPolicy.assertAllowed`, 상태 행 공유 잠금 → Task 행, `completedAt`, 활동 이력, 같은 값이면 `version` 유지 — D-055·D-057·D-061 / 일정은 두 날짜 필수·`INVALID_SCHEDULE`·D-063 범위). `getBoard` 는 열 = 활성 상태(`position` → `id`), 필터는 `listTasks` 와 **같은 조건 빌더**(담당자·미배정·우선순위·마일스톤·검색어), `BoardSort` 허용 목록 + 마지막 `id`, 응답 상한 2,000(열 순서 → 열 안 정렬, 열 `taskCount` 는 실제 개수, `truncated`), `enforceTransitions`·`transitions`. `getTimeline` 은 Task 정렬(`startDate` null 마지막 → `createdAt` → `id`)·상한 2,000, 양끝이 응답에 있는 의존성만, `warnings`(ADR-009 §3.3 판정식), 사용자 시간대 `today`. 의존성 3종은 ADR-009 §3.2 절차 그대로(첫 문장 프로젝트 행 `FOR UPDATE`, 보관 Task 간선 포함 그래프, 순수 함수 `task.domain.DependencyGraph`, 양쪽 100 상한, UNIQUE 위반 = 409 최후 방어선, 422 끼리(상한·순환) 순서를 정해 테스트로 고정하고 보고), 삭제는 잠금 없음(→ D-069 로 정정: 프로젝트 행 `FOR UPDATE`)·경로 Task 의 간선이 아니면 404, 활동 이력 양쪽, `version` 없음·Task 행 불변(D-064). 마일스톤 자리(`milestoneId` 필터·`TaskSummary.milestone`·`Timeline.milestones`)는 지금처럼(빈 결과·null·`[]`) 두되 조회 조립 **한 곳**에서 바꿀 수 있게 — 배선은 P5-T02 2단계. 계약 7개 `x-taskflow-status`.
- 수정 가능: `task/**`(main·test — P5-T02 가 만들 task 새 파일 제외), `support/api/TaskApi.java`, `shared/infrastructure/persistence/ListSqlStatementCountIntegrationTest`(보드·타임라인 행), 계약의 위 7개 `x-taskflow-status`
- 수정 금지: `milestone/**`, `task/application/spi/**`·P5-T02 의 task 공개 API 새 파일, 다른 모듈 main 코드(workflow·project 는 공개 API 사용만 — 바꿔야 하면 보고), 마이그레이션, `security/**`, 기존 공개 시그니처(`TaskRepository.lockByIds`·`TaskActivityRecorder` 기존 메서드 — P5-T02 가 쓴다. 새 메서드 추가는 허용)
- 입력: 계약 7개 + `Board`·`BoardColumn`·`Timeline`·`TimelineWarning`·`DependencyEdge`·`TaskDependency`·`TaskDependencyList`·`TaskRef`, README §2.2·§5, ADR-009 §3, ADR-011 §3.4·활동 이력 payload 표, D-022·D-049·D-061·D-063·D-064, testing-strategy TS-04·TS-07·TS-08·TS-12·L-11·L-14·§13.6·E-19
- 산출물: 7 오퍼레이션 + 테스트, 보고(422 순서·계약과 다르게 한 것·미해결)
- 테스트: `cd apps/api && ./gradlew clean build`
- 완료: 전체 녹색. 오퍼레이션별 정상·오류·권한(M-13·M-14·M-38)·IDOR(다른 Task 의 의존성 ID → 404 포함)·보관 프로젝트/Task·버전 충돌, TS-08 전부(잠금 결정적 검증 · A→B/B→A 배리어 20회 · 다이아몬드 허용 · 보관 Task 경유 순환), L-11(활성 2,001 → 2,000 + `truncated`, 열 `taskCount` 실제), L-14, TS-04 완결(`changeTaskStatus`), TS-07, `task.TaskViewConsistencyIntegrationTest`(리스트 전 페이지 = 보드 열 합 = 타임라인, 상태·날짜 동일, 보관 제외), E-19(보드·타임라인 20행·100행 SQL 수 동일), 가드 깨뜨려 보기(프로젝트 잠금·순환 검사·상한·전환 강제·`truncated`) 빨강 → 원복 후 `clean`
- 통합: 메인 트리 → Queen 검토·재실행 → 커밋 → P5-T02 2단계 시작

**P5-T02 — 백엔드 milestone + 배선** (backend-engineer, git worktree)
- 목표 1단계(P5-T01 과 병렬): 새 모듈 `com.taskflow.milestone`(domain·application·port·infrastructure·presentation.rest) 7 오퍼레이션 — 생성(MANAGER, `status` 없음 → OPEN·`version` 0, 활성 500), 수정(MANAGER, `version`, 보관이면 409 `MILESTONE_ARCHIVED`, 미완료 Task 가 있어도 COMPLETED), 보관·복원(MANAGER, 멱등, 복원도 500 재검사), 목록(`archived` 필터, `dueDate` → `id`, `taskCounts`, N+1 없음), 연결(MEMBER 이상, 전부 성공/전부 실패, 다른 마일스톤에 연결된 Task 는 409 `TASK_ALREADY_IN_MILESTONE` — 자동 이동 금지, 이 마일스톤이면 멱등, 422 `TASK_NOT_IN_PROJECT`, 보관 Task·보관 마일스톤 409, 목록 중복 400, 새 연결마다 활동 이력), 해제(MEMBER 이상, 미연결 404, 보관 마일스톤에서도 허용, 보관 Task 409, 활동 이력). 잠금 순서·동시 연결은 D-064. task 쪽: SPI `task.application.spi.TaskMilestoneLookup`(인터페이스·record — AR-15b) 정의와 milestone 의 구현, milestone 이 쓰는 task 공개 API(Task 검증·잠금·`MILESTONE` 이력·Task ID 묶음별 집계 — **새 파일만**, 기존 `TaskRepository`·`TaskActivityRecorder` 공개 메서드는 시그니처 그대로 사용). 계약 7개 `x-taskflow-status`.
- 목표 2단계(P5-T01 커밋 뒤 — 브랜치를 main 위로 rebase): 배선 — `listTasks`·`getBoard`·`getTimeline` 의 `milestoneId` 필터(SPI 의 Task ID 집합 — D-064), 모든 Task 투영의 `TaskSummary.milestone`(ID 묶음 한 번), `Timeline.milestones` + `taskCounts`(task 가 센다), 뷰 일관성 테스트에 `milestoneId` 필터, E-19 에 `listMilestones`·마일스톤 필터, `taskCounts` 3곳(`Project`·`Milestone`·`Timeline.milestones`) 일치 테스트.
- 수정 가능: `milestone/**`(main·test), task 의 새 파일(SPI 패키지 + milestone 용 공개 API 클래스와 필요하면 그 전용 포트·JDBC), 새 `support/api/MilestoneApi.java`, 계약의 위 7개 `x-taskflow-status` · (2단계만) P5-T01 이 끝낸 task 조회 조립 파일(`TaskQueryService`·`TaskViewAssembler`·`TaskViews`·`TaskQueryRepository`·`JdbcTaskQueryRepository`)·`ListSqlStatementCountIntegrationTest`·`TaskViewConsistencyIntegrationTest`
- 수정 금지: (1단계) P5-T01 소유 task 파일 전부·`support/api/TaskApi.java` · 다른 모듈 main 코드, 마이그레이션, `security/**`
- 입력: 계약 7개 + `Milestone`·`MilestoneList`·`MilestoneRef`·`TaskCounts`·`LinkMilestoneTasksRequest`·`CreateMilestoneRequest`·`UpdateMilestoneRequest`, README §2.2·§4(상한)·§5, overview §3.3 T9·§3.4·§4.2 E8, ADR-009 §3.4, ADR-011 §3.4, D-023·D-047·D-048 A-18·A-23·D-049·D-064, testing-strategy §13.6 마일스톤·L-09·M-34~M-37·NFR-043, 스키마 명세 §2(감사 이벤트 대상인지)
- 산출물: 모듈 + 테스트, 보고(판정 순서·감사 대상 여부·계약과 다르게 한 것)
- 테스트: `./gradlew clean build`(worktree — 1단계·2단계 각각)
- 완료: 전체 녹색. 오퍼레이션별 정상·오류·권한(WS-ADMIN 암묵 MANAGER = MANAGER, MEMBER 생성 403·연결 200, VIEWER 연결 403)·IDOR(경로에 프로젝트가 없는 `/milestones/{id}`·`/milestones/{id}/tasks/{taskId}` 의 비구성원 404 = 임의 UUID 와 problem 필드 단위 동일 — P4-T05 방식)·보관·버전 충돌, L-09(500번째 201 · 501번째 422 · 500개일 때 복원 422), 원자성(여러 `taskIds` 중 하나라도 걸리면 아무것도 연결되지 않음 — 재조회), 동시 연결 배리어 20회(매회 200 하나·409 하나, 500 없음), `taskCounts`(TS-07 완료·취소 구분, 진행률 null), ArchUnit AR-07·AR-15, 가드 깨뜨려 보기(Task 행 잠금·기존 연결 재확인·500 상한·기본 키 위반 변환) 빨강
- 통합: 1단계 = worktree 로컬 커밋, 2단계 = rebase 뒤 로컬 커밋 → Queen 재실행·검토 → main cherry-pick

**P5-T03 — 프런트 리스트·칸반·뷰 허브** (frontend-engineer, git worktree)
- 목표: **공용 선행 커밋(맨 먼저, 따로)** — `src/lib/limits.ts`(+`tests/lib/limits.test.ts`)에 Phase 5 한도 전부(날짜 입력 1000-01-01 ~ 9999-12-31 — D-063, 마일스톤 이름 100·설명 2000·활성 500, Task 당 의존성 100, 연결 `taskIds` 100, 보드·타임라인 응답 상한 2,000, 정렬 키 3·담당자 필터 50·우선순위 필터 5), 프로젝트 뷰 내비 공용 컴포넌트(리스트·보드·간트·마일스톤·필드 설정 — 자리 표시 페이지에도 붙임), `taskKeys` 의 보드·타임라인·의존성 키 자리(**모든 Task 투영 키는 `taskKeys.all` 아래** — 상태·일정·마일스톤·의존성 변경 뒤 무효화로 뷰 일관성, P5-T04 도 따른다) → Queen 이 바로 main 에 cherry-pick. 이어서 SCR-09 리스트(필터 바 — 상태·담당자(미배정 포함)·우선순위·마감 범위·검색어·보관, 정렬·페이지, 모두 URL — FR-082~085, 빈 상태 2종·잘못된 URL 의 400 → 기본값 복구 안내, 하위 Task 의 부모 제목, 새 Task 진입점, P1 사용자 정의 필드 열 FR-086), SCR-10 보드(열·카드(FR-062), 드래그 → `changeTaskStatus` — P5-T00 결정 라이브러리, 키보드 "상태 변경" 메뉴 K-3, 낙관적 이동 + 실패(422·409·403) 시 원위치·안내 FR-348, 409 는 보드 재조회, 이동 결과 낭독, `truncated` 안내 + 리스트 링크 FR-067, 필터 URL FR-066, 허용 안 된 열 표시 FR-068, VIEWER 끌기·메뉴 비활성), SCR-08 뷰 허브, P1 지연·임박 라벨(FR-262 — 리스트·카드, 색 + 텍스트), 기존 Task 생성·편집 폼의 날짜 min/max(D-063), Phase 4 인계: 상태 30개 전환 표 렌더 시간 측정(기록만).
- 수정 가능: `apps/web/src/**`·`apps/web/tests/**`(P5-T04 소유 제외), 기존 i18n JSON·`resources.ts`, `package.json`·lock(D-002 에 고정된 드래그 패키지 추가만)
- 수정 금지: `pages/projects/ProjectTimelinePage.tsx`·`ProjectMilestonesPage.tsx`·`pages/tasks/TaskDetailPage.tsx`, `features/{timeline,milestones,dependencies}/**`, P5-T04 의 새 i18n 네임스페이스·`tests/support/fake-{timeline,milestones}.ts`, `apps/web/e2e/**`, 계약
- 입력: 계약 `listTasks`·`getBoard`·`changeTaskStatus`(+`listWorkflowStatuses`·`listProjectMembers`·`getWorkflowTransitions`·`listCustomFields`), FR-061~068·081~086·262·348, SCR-08~10, testing-strategy §13.6 프런트 RTL·§11 K-3, D-063·D-064, P5-T00 결정
- 산출물: 화면 + RTL, 접근 이름 목록 스크래치 `p5-t03-e2e-access-names.md`
- 테스트: `cd apps/web && npm run lint && npm run typecheck && npm run test && npm run build`
- 완료: 4명령 통과. RTL — 리스트 URL 왕복·필터 쿼리 문자열(AND·반복 OR·`unassigned`)·잘못된 URL 복구·빈 상태 2종, 보드 키보드 상태 변경·드래그 성공·422/409/403 원위치 + 안내·`truncated` 안내·VIEWER 비활성, 라벨, min/max. 화면 상태(로딩·빈·오류·403/404·409), 가드 깨뜨려 보기 빨강
- 통합: 공용 선행 커밋은 즉시 cherry-pick, 나머지는 worktree 로컬 커밋 → Queen 재실행·검토 → main cherry-pick(P5-T04 와 겹치는 `resources.ts` 등록 줄은 Queen 이 병합)

**P5-T04 — 프런트 간트·마일스톤·의존성** (frontend-engineer, git worktree — P5-T03 공용 선행 커밋 위에서 시작)
- 목표: SCR-11 간트(P5-T00 결정 방식) — 막대·일/주 척도, 드래그 이동·크기 조절 → `changeTaskSchedule`(+`version`), 실패 시 원위치 + 안내(422 `INVALID_SCHEDULE`, 409 재조회), 키보드 대안 K-4(막대 포커스 → Enter → 날짜 대화상자 → 저장), 의존성 선·추가·삭제(`DEPENDENCY_CYCLE`·`DEPENDENCY_ALREADY_EXISTS`·`LIMIT_EXCEEDED`·`TASK_ARCHIVED` 안내), 경고 아이콘 + 텍스트(`DEPENDENCY_SCHEDULE_CONFLICT`), 마일스톤 마커(아이콘 + 이름 FR-126), "일정 없음" 목록 FR-107, 한쪽 날짜만 있는 Task 의 1일 표시 FR-102, 서버 `today` 오늘 선, `truncated` 안내, 날짜 밀림 없음(ADR-007 §3.6), 간트 라우트 lazy 청크, VIEWER 편집 핸들 없음. SCR-12 마일스톤 — 목록·생성·수정·완료·보관·복원·진행률(null → "—", 정수 %)·연결 Task 목록(`listTasks?milestoneId=`)·연결·해제, 409 `TASK_ALREADY_IN_MILESTONE` → "기존 마일스톤에서 해제하고 연결할까요?" 확인 → 해제 → 연결(D-047), 500 상한 안내, 역할별 숨김. SCR-14 Task 상세의 마일스톤 표시·연결·변경(같은 409 흐름)·의존성 섹션(선행/후행 목록·추가·삭제·충돌 표시 — P1). 날짜 min/max(일정 대화상자·마일스톤 폼 — D-063).
- 수정 가능: `pages/projects/ProjectTimelinePage.tsx`·`ProjectMilestonesPage.tsx`, `pages/tasks/TaskDetailPage.tsx`(섹션 추가 — 기존 편집 폼은 그대로 사용), 새 `features/{timeline,milestones,dependencies}/**`, 새 i18n 네임스페이스(ko/en) + `resources.ts` 등록 줄, 새 `tests/support/fake-{timeline,milestones}.ts`·새 테스트, `package.json`·lock(D-002 에 고정된 간트 패키지 — 자체 SVG 면 없음)
- 수정 금지: P5-T03 소유(`features/tasks/**`·`features/projects/**`·`components/**`·`lib/**`·기존 i18n JSON·`tests/support/{fake-api,fixtures}.ts`), e2e, 계약 — 공용 변경이 필요하면 Queen 에 요청
- 입력: 계약 `getTimeline`·`changeTaskSchedule`·의존성 3·마일스톤 7·`listTasks?milestoneId=`, FR-101~107·121~126, SCR-11·12·14, ADR-009 §3.6(+P5-T00 결정), ADR-007 §3.6, testing-strategy §13.6·K-4, D-047·D-063·D-064
- 산출물: 화면 + RTL, 접근 이름 목록 스크래치 `p5-t04-e2e-access-names.md`
- 테스트: 4명령(P5-T03 과 같음)
- 완료: 4명령 통과. RTL — 간트 키보드 일정 변경·드래그 성공·422/409 원위치·경고 아이콘 + 텍스트·일정 없음 목록·마커, 의존성 오류 4종 안내·삭제, 마일스톤 CRUD·역할별 숨김·409 해제 → 연결·진행률 "—", 시간대를 바꿔도 같은 날짜. 가드 깨뜨려 보기 빨강
- 통합: worktree 로컬 커밋 → Queen 재실행·검토 → P5-T03 다음에 cherry-pick

**P5-T05 — E2E** (qa-engineer, 메인 트리)
- 목표: E2E-07(ko·en)·E2E-08(ko + 브라우저 시간대 `America/Los_Angeles` 실행)·E2E-09(ko) 신규 — 흐름·검증 포인트는 testing-strategy §5.4 그대로(상호작용은 P5-T00 결정 반영), E2E-02 확장(완료 필터·URL 유지), 누적 회귀(E2E-00~06·12), 새 화면(리스트·보드·간트·마일스톤) axe serious/critical 0, 드래그 헬퍼(mouse down → 여러 단계 move → up)와 키보드 경로 둘 다, **preview 모드 1회**(`npm run build` → preview 서버의 `/api` 프록시를 E2E API 8091 로(`TASKFLOW_API_PROXY_TARGET`) → `E2E_BASE_URL` 실행 — D-058 격리 유지, 이 경로는 teardown 의 개발 DB 확인을 건너뛰므로 따로 확인).
- 수정 가능: `apps/web/e2e/**`, `playwright.config.ts`, E2E 스크립트(`package.json` 의 e2e 스크립트 줄), `ci.yml` e2e 잡, `docs/development/testing-strategy.md`(Phase 5 실행 결과·`[미검증·P5]` 표시 정리)
- 수정 금지: `apps/web/src/**`, `apps/api/**`, 계약 — 제품 결함은 보고(원 작업자에게 되돌린다)
- 입력: testing-strategy §3.4·§5.4(E2E-02·07·08·09)·§11·§13.6, P5-T03·P5-T04 접근 이름 목록, D-058
- 산출물: spec 3개 + E2E-02 확장, 실행 기록 · 테스트: `npm run e2e` 연속 2회 + preview 1회
- 완료: 전부 통과(unexpected·flaky·skipped 0), teardown "…, 0 in taskflow", 단언 완화 0, 가드 깨뜨려 보기 빨강
- 통합: Queen 재실행 뒤 메인 트리 커밋

**P5-T06 — 보안 검토** (security-reviewer, git worktree)
- 목표: M-13·M-14·M-34~M-38(WS-ADMIN 포함), 경로에 프로젝트가 없는 `/milestones/{id}`·`/milestones/{id}/tasks/{taskId}`·`/tasks/{id}/dependencies/{dependencyId}` 의 IDOR(대상 상태 전부 × problem 필드 단위 = 임의 UUID 응답 — P4-T05 방식), 다른 프로젝트·워크스페이스 Task 를 선행·연결 대상으로(422 가 "없음"과 "다른 프로젝트"를 구분해 존재를 드러내지 않는지), 다른 Task 경로로 의존성 삭제, `milestoneId` 필터에 다른 프로젝트 마일스톤(빈 결과 — 존재 비노출), 보드·타임라인 필터로 다른 프로젝트 데이터 노출, 순환 검사·연결 경쟁 우회, CSRF(새 쓰기 9종), 대량 할당(생성 요청 `status`·의존성 본문 `version`), 전부/전무 원자성·이력 롤백, 의존성 그래프 탐색 비용(100/Task 상한 아래 최악 그래프)·쿼리 남용(정렬 3·담당자 50·`q` 100)
- 수정 가능: `apps/api/src/test/java/com/taskflow/security/**`, `docs/development/security-review.md` · 수정 금지: main 코드(결함은 보고)
- 입력: `taskflow-security-review` 스킬, testing-strategy §6, 계약, D-064, security-review.md Phase 4 절
- 산출물: 부정 테스트 + `security-review.md` Phase 5 절 · 테스트: `./gradlew test --tests 'com.taskflow.security.*'` + `clean build`
- 완료: CRITICAL/HIGH 0(또는 수정), CONFIRMED/PLAUSIBLE/UNVERIFIED 판정, 가드 깨뜨려 보기
- 통합: worktree 커밋 → 결함 수정 라운드(원 작업자) → 함께 main

**P5-T07 — 성능** (qa-engineer, git worktree)
- 목표: `@Tag("performance")` 를 기본 `test` 에서 빼고 `./gradlew perfTest` 태스크 추가(testing-strategy P-14·G-04 나머지), `com.taskflow.performance.BoardTimelinePerformanceTest` — 활성 2,000 Task(대표 의존성·마일스톤 포함)의 `getBoard`·`getTimeline` < 1,000 ms(NFR-123), 2,500 Task(`truncated`) 수치도 기록. 수치·하드웨어·Docker 자원·시각을 보고 → 기준 미달은 결함(원 작업자에게)
- 수정 가능: `apps/api/build.gradle`(test 태스크의 태그 제외·`perfTest` 태스크만), `apps/api/src/test/java/com/taskflow/performance/**` · 수정 금지: 그 밖 전부
- 입력: testing-strategy §12·P-14·G-04, NFR-121~124, A-34 · 테스트: `./gradlew build`(기본 테스트 수 불변 확인) + `./gradlew perfTest`
- 완료: 기본 build 에서 성능 테스트 제외, perfTest 수치 기록 · 통합: worktree → cherry-pick

**P5-T08 — 통합 검증·게이트** (Queen): 아래 게이트를 Queen 재실행으로 판정 → `current-status.md` 게이트 표, README·CLAUDE.md 명령·테스트 수, ADR-009 §8 체크리스트, 로컬 커밋.

- 순서·병렬: 1차 P5-T00 ∥ P5-T01(메인) ∥ P5-T02 1단계(worktree) → 2차 P5-T00 결정 뒤 P5-T03(공용 선행 커밋 먼저) → 3차 자리가 나면 P5-T04 → P5-T01 커밋 뒤 P5-T02 2단계 → 백엔드 완료 뒤 P5-T06 ∥ P5-T07 → 프런트 둘 병합 뒤 P5-T05 → 결함 수정(원 작업자) → P5-T08. **동시 작업자 최대 3**(D-064). 세션이 끊기면 `git worktree list`·브랜치·스크래치 `p5-*` 로 상태를 확인한다.
- 수정 라운드(카드 밖): **P5-FIX-B1**(보안 검토 결함 5건 — D-069·D-071), **P5-FIX-B2**(workflow 상태 잠금 오라클·잠금 SELECT 전수 조사 — D-071). **게이트 통과 2026-11-01**(current-status "Phase 5 게이트" 표, D-072).
- Phase 5 게이트(원본 §11): **리스트·칸반·간트 간 데이터 일관성**(`TaskViewConsistencyIntegrationTest` — 같은 시드에서 Task 집합·상태·날짜 동일, 마일스톤 필터 포함, 보관 제외 + E2E-07 의 리스트 확인 + 쿼리 무효화 규칙) · **순환 의존성 차단**(TS-08 — 잠금 결정적 검증·경쟁 20회·보관 경유 순환, E2E-09) · **일정 검증**(`INVALID_SCHEDULE`·D-063 범위, 의존 어긋남은 저장 + 경고, E2E-08 + 시간대 실행) · **주요 사용자 동선 E2E 통과**(E2E-07·08·09 + 누적 회귀, 연속 2회 + preview 1회, axe 0) (+ 보안 CRITICAL/HIGH 0, NFR-123 기록, E-19, 계약 69/88, ADR-009 간트 결정 Accepted).

## 5E. Phase 6 작업 카드 (협업 — 댓글·첨부(P0), 활동 이력·알림(P1)) — 2026-11-01 상세화

대상 오퍼레이션 15개(계약 `x-taskflow-phase: 6`): task 1(`listTaskActivities`) · collaboration 4(`listComments`, `createComment`, `updateComment`, `deleteComment`) · attachment 6(`listTaskAttachments`, `uploadTaskAttachment`, `uploadCommentAttachment`, `previewAttachment`, `downloadAttachment`, `deleteAttachment` — 이 중 `uploadCommentAttachment` 는 **collaboration 이 처리**, overview T8) · notification 4(`listNotifications`, `getUnreadNotificationCount`, `markNotificationRead`, `markAllNotificationsRead`) → 계약 누적 **84/88**. 알림 생성(이벤트 리스너·스케줄 작업)은 오퍼레이션이 아니라 사건이다.
권한·오류 경계·검사 순서는 계약 오퍼레이션 설명이 정본, 테스트 목록은 `testing-strategy.md` §13.7·TS-10·TS-11·TS-12·U-01~U-19·L(첨부·대댓글)·M-15·M-20~M-33·N 표·E2E-10·E2E-12. 스키마는 V8(`task_comments`·`attachments`)·V9(`notifications`)·V5(`task_activities`)에 이미 있다 — 새 마이그레이션이 필요하면 Queen 승인 후 V10 카드로. **분할·이음매·첨부 세부·알림 키는 D-073**(ADR-008·ADR-012 의 Proposed 항목 확정 포함). 이음매 이벤트 `collaboration.application.event.CommentCreated` 는 계획 커밋에 들어 있다.

| ID | 목표 | 담당 | 선행 | 작업 위치 |
|---|---|---|---|---|
| P6-T01 | 백엔드 attachment: 첨부 5 오퍼레이션 + collaboration 용 공개 API + 저장소·형식 판별·multipart 오류 | backend-engineer | Phase 5 게이트 | git worktree |
| P6-T02 | 백엔드 collaboration: 댓글 4 + 댓글 첨부 업로드, `CommentCreated` 발행 | backend-engineer | P6-T01 병합 | 메인 트리 또는 worktree(그때 비어 있는 쪽) |
| P6-T03 | 백엔드 notification 4 + 알림 생성(리스너·스케줄) + task 활동 이력 조회·`TaskAssigneeChanged` | backend-engineer | Phase 5 게이트 | 메인 트리 |
| P6-T04 | 프런트: 댓글·첨부(SCR-15)·활동 이력 탭·알림(SCR-16·헤더 배지 폴링) | frontend-engineer | Phase 5 게이트 | git worktree |
| P6-T05 | E2E-10 + E2E-12 확장(첨부 URL) + 누적 회귀 + preview 1회 | qa-engineer | P6-T01~T04 병합 | git worktree |
| P6-T06 | 보안 검토 | security-reviewer | P6-T01~T03 병합 | git worktree |
| P6-T07 | 통합 검증·게이트·문서·커밋 | Queen | 전부 | — |

**P6-T01 — 백엔드 attachment** (backend-engineer, git worktree)
- 목표: 새 모듈 `com.taskflow.attachment`(domain·application·port·infrastructure·presentation.rest). 오퍼레이션 5 — `listTaskAttachments`(Task·댓글 첨부 전체, 최신순, 최대 100), `uploadTaskAttachment`(MEMBER 이상), `previewAttachment`(래스터 이미지만 — 아니면 422, **읽을 권한이 없으면 형식과 관계없이 404**), `downloadAttachment`, `deleteAttachment`(업로더 또는 MANAGER, 소프트 삭제, 이미 삭제면 404, 감사 로그). 계약의 검사 순서·파일명 정규화(NFC → 경로 구분자·Cc·Cf 제거 → 앞뒤 공백 → 비면 400 → 255자 확장자 보존 자르기)·형식 이중 검사(바이트 판별 허용 목록 + 확장자 거부 목록 + 확장자↔형식 일치 → 415)·20MB(정확히 20MB 허용 — 413)·빈 파일 400·개수 상한(Task 100 — 댓글 첨부 포함)·응답 헤더(`Content-Disposition` RFC 6266/5987·`nosniff`·CSP `sandbox; default-src 'none'`·`Cache-Control: private, no-store`)·저장 키(서버 생성, 사용자 파일명 미사용)를 그대로. `FileStorage` 포트 + 로컬 파일시스템 어댑터(`taskflow.storage.dir`, `root.resolve(key).normalize()` 이중 확인), 자체 시그니처 판별기(ADR-008 §3.4 표 — OOXML 은 ZIP 중앙 디렉터리 목록만, TXT·CSV 는 UTF-8·NUL 없음), 임시 파일 → 판정 → 원자적 이동, 실패 시 정리(D-073). multipart 설정(파일 20MB, 요청 상한은 그보다 크게 — D-025), 깨진 multipart 400 `MALFORMED_REQUEST`(D-049), 413 과 경로 404 의 실제 순서를 테스트로 고정(D-052 — 결과를 보고). collaboration 이 쓸 공개 API(`storeForComment`(댓글 첨부 10·Task 100 상한 포함)·`softDeleteByComment`·`listByComments` — 이름은 overview §3.1, 다듬어도 됨). task 쪽은 **새 파일만**(`task/application/TaskAttachment*` — Task 의 프로젝트·보관 판정, 활동 이력 `ATTACHMENT_ADDED`·`ATTACHMENT_DELETED`). 계약 5개 `x-taskflow-status`.
- 수정 가능: `attachment/**`(main·test), task 의 `TaskAttachment*` 새 파일, `shared/presentation/**` 의 multipart 오류 매핑(새 처리기 또는 기존 처리기에 추가 — 기존 동작 불변), `application.yml` 의 `spring.servlet.multipart`·`taskflow.attachment`·`taskflow.storage` 절, 새 `support/api/AttachmentApi.java`, 계약 5개 `x-taskflow-status`·README §2.2 예외 한 줄(413 순서)
- 수정 금지: `collaboration/**`(이음매 이벤트 포함), `notification/**`, 기존 task 파일(P6-T03 이 고친다), 다른 모듈 main 코드, 마이그레이션, `security/**`, `apps/web/**`
- 입력: 계약 6 오퍼레이션(`uploadCommentAttachment` 는 규칙만 — 처리는 P6-T02) + `Attachment`·`AttachmentList`·`AttachmentUploadForm`, README §2.2·§4·§17.4, ADR-008 전부, D-012a·D-025·D-027·D-044·D-048 A-17·A-20·A-23·D-049·D-050·D-052·D-073, testing-strategy TS-10·TS-12·U-01~U-19·L(첨부)·M-27~M-33·§13.7
- 테스트: `./gradlew clean build`(worktree) · 완료: 전체 녹색, 오퍼레이션별 정상·오류·권한·IDOR(경로에 프로젝트가 없는 `/attachments/{id}/*` — 대상 상태 전부 × problem 필드 단위 = 임의 UUID, P4-T05 방식)·보관(미리보기·다운로드 허용, 쓰기 409), 업로드 공격 입력(RTLO·경로 구분자·NUL·이중 확장자·확장자 위장·위장 PNG·OOXML 위장 ZIP·빈 파일·정확히 20MB·20MB + 1·깨진 multipart), 응답 헤더, 저장 경로 탈출 불가, 개수 상한·경쟁, 원자성(DB 실패 시 파일 정리·파일 실패 시 행 없음), 가드 깨뜨려 보기
- 통합: worktree 로컬 커밋 → Queen 재실행·검토 → main cherry-pick → P6-T02 시작

**P6-T02 — 백엔드 collaboration** (backend-engineer — P6-T01 병합 뒤)
- 목표: 새 모듈 `com.taskflow.collaboration` 의 댓글 4 오퍼레이션(`listComments` — 최상위 댓글 페이지 + 대댓글 전체·작성순, 삭제 자리표시 `deleted=true`·`body=null`·`attachments=[]`; `createComment` — VIEWER 이상, 일반 텍스트 1~10,000자, 부모는 같은 Task 의 최상위·삭제 안 된 댓글(422 `INVALID_PARENT_COMMENT`·409 `COMMENT_DELETED`), 대댓글 500 상한(삭제 포함); `updateComment` — 작성자만, `version`, `editedAt`; `deleteComment` — 작성자 또는 MANAGER, `?version=`, 소프트 삭제·**DB 본문 NULL**·그 댓글의 첨부도 소프트 삭제(attachment API), 이미 삭제면 204) + **`uploadCommentAttachment`**(댓글 작성자만 — VIEWER 작성자 포함, attachment 의 `storeForComment` 로). 댓글 INSERT 직후 `CommentCreated` 발행(이음매 — 계획 커밋에 있다). 댓글 목록의 첨부는 `listByComments` 로 묶음 한 번(N+1 금지). 계약 5개 `x-taskflow-status`.
- 수정 가능: `collaboration/**`(이음매 이벤트의 필드는 바꾸지 않는다 — 바꿔야 하면 보고), attachment 공개 API 사용(수정이 필요하면 보고), 새 `support/api/CommentApi.java`, 계약 5개 `x-taskflow-status` · 수정 금지: `notification/**`, task·attachment 의 기존 파일, 마이그레이션, `security/**`, `apps/web/**`
- 입력: 계약 댓글 4 + `uploadCommentAttachment` + `Comment`·`CommentThread`·`CommentThreadPage`·`CreateCommentRequest`·`UpdateCommentRequest`, D-024·D-044·D-046·D-048 A-01·A-17·D-049·D-073, ADR-008 §3.8, testing-strategy TS-11·TS-09(댓글 — 삭제는 쿼리)·L-13·M-20~M-26·M-30·M-31·§13.7
- 테스트: `./gradlew clean build` · 완료: 전체 녹색, TS-11 전부(작성자 = 세션, `authorId` 대량 할당 400, 부모 규칙·복합 FK, 수정은 작성자만(MANAGER 도 403), 삭제 멱등 204, **삭제 뒤 `task_comments.body IS NULL` 과 활동 이력·감사 로그에 본문 카나리 없음**), L-13, 보관 Task 409, 댓글 첨부 무결성(`(comment_id, task_id)` — 앱 + DB), 댓글 삭제 → 첨부 소프트 삭제(원자성), N+1, **댓글 → 알림 종단 테스트**(P6-T03 이 병합돼 있으면 — `COMMENT_REPLIED` 우선·행위자 제외), IDOR(`/comments/{id}` 경로), 가드 깨뜨려 보기
- 통합: 로컬 커밋(또는 메인 트리 미커밋) → Queen 재실행·검토 → main

**P6-T03 — 백엔드 notification + 활동 이력** (backend-engineer, 메인 트리)
- 목표: (task) `listTaskActivities`(최신순 페이지, 보관된 Task 포함, `cause` 6종 그대로·`null` 없음, `description` 변경의 이전/이후 값 null — D-044, 삭제된 댓글 본문이 이력에 없다) + `TaskAssigneeChanged` 발행(담당자가 바뀌는 Task 쓰기 — 생성의 담당자 지정 포함, 구성원 제거·강등에 따른 해제는 새 담당자가 없으므로 알림 대상이 아님 — 발행 여부는 판단해 보고). (notification) 새 모듈 `com.taskflow.notification` 의 4 오퍼레이션(본인 것만, `createdAt desc → id desc` 고정, `unreadOnly`, **지금 접근할 수 없는 프로젝트의 알림은 목록·미읽음 수에서 제외** — `accessibleProjectIds` 로 SQL 에서, 읽음·모두 읽음 204 멱등, 남의 알림 404), 리스너 2(`TaskAssigneeChanged` → `TASK_ASSIGNED`, `CommentCreated` → `COMMENT_REPLIED`/`TASK_COMMENTED` — ADR-012 §3.3 수신자 규칙, 같은 트랜잭션·MANDATORY, 정상 상황에서 예외 없음), 스케줄 작업 `DueReminderService`(ADR-012 §3.6 — 후보 창·수신자 시간대의 오늘·임박/지연·지연 7일 창·500건 청크 트랜잭션·dedupe 삽입 `ON DUPLICATE KEY UPDATE id = id`, `@Scheduled` 트리거는 `notification.infrastructure.scheduling`·설정값, 테스트에서는 끄고 서비스를 직접 부른다). 알림 응답의 Task 제목 등은 task 공개 API 로 묶음 조회(N+1 금지). 계약 5개 `x-taskflow-status`.
- 수정 가능: `notification/**`, task 의 활동 이력 조회·이벤트 발행에 필요한 파일(`TaskService`·`TaskController` 또는 새 컨트롤러·`TaskActivityRepository`/JDBC·새 `application.event.TaskAssigneeChanged`), `application.yml` 의 `taskflow.notification` 절, 새 `support/api/NotificationApi.java`, 계약 5개 `x-taskflow-status` · 수정 금지: `attachment/**`·`collaboration/**`(이음매 이벤트는 읽기만), task 의 `TaskAttachment*`(P6-T01), 마이그레이션, `security/**`, `apps/web/**`
- 입력: 계약 notification 4 + `listTaskActivities` + `Notification`·`NotificationPage`·`UnreadNotificationCount`·`TaskActivity`·`TaskActivityPage`, ADR-012 전부, D-026·D-026a·D-027·D-032·D-044·D-046·D-048 A-02·A-22·D-052·D-073, testing-strategy N 표·M-15·§13.7·NFR-043
- 테스트: `./gradlew clean build` · 완료: 전체 녹색, 수신자 규칙(행위자 제외·한 사건 수신자당 하나·`COMMENT_REPLIED` 우선 — 이음매 이벤트를 테스트에서 직접 발행), 같은 이벤트 두 번 → 1건(동시 경쟁 포함 — NFR-043), 원 변경 롤백이면 알림 없음(E-17), 마감 작업 두 번 → 1건·마감일이 바뀌면 새 알림·시간대 경계(UTC−12·UTC+14), 접근 잃은 프로젝트의 알림 제외(목록·수 모두), 읽음 처리 IDOR, N+1, 활동 이력 조회(cause·null·권한·보관 Task), 가드 깨뜨려 보기
- 통합: 메인 트리 → Queen 검토·재실행 → 커밋

**P6-T04 — 프런트 협업** (frontend-engineer, git worktree)
- 목표: SCR-15(Task 상세의 댓글 스레드 — 한 단계 답글·작성·수정("수정됨")·삭제 자리표시·작성자·시각, **본문은 텍스트로만 렌더링**(HTML 해석 금지 — `<script>`·`<img onerror>` 가 요소가 되지 않음), 첨부 목록(이름·크기·업로더·시각)·업로드(Task·댓글 — 진행 표시·취소, `X-XSRF-TOKEN` 헤더로 fetch)·미리보기(`previewable` 일 때만 — 모달)·다운로드·삭제, 413·415·400·422 를 파일 이름과 함께 안내, VIEWER 는 Task 첨부 업로드 숨김·남의 댓글 수정 메뉴 없음, 409 충돌), 활동 이력 탭(FR-282 — 최신순 페이지, `cause` 별 번역 문구, 필드별 이전/이후 값 표현), SCR-16(알림 목록 — 유형별 번역 문구·행위자·시각·읽음 여부·하나/전체 읽음·누르면 Task 로, 헤더 미읽음 배지 — `unread-count` 60초 폴링·**탭이 보이지 않으면 멈춤**·포커스 시 재조회, 폴링 실패는 조용히 재시도). 쿼리 키 규칙(D-064)과 공용 화면 틀을 따른다.
- 수정 가능: `apps/web/src/**`·`apps/web/tests/**`(새 `features/{comments,attachments,activities,notifications}/**`, `pages/tasks/TaskDetailPage.tsx`(섹션 추가), `pages/notifications/**`, `app/layouts/AppLayout.tsx`(배지), i18n 새 네임스페이스 + `resources.ts`, `tests/support` 새 fake 파일) · 수정 금지: `apps/web/e2e/**`, `package.json`·lock(새 패키지 금지 — 필요하면 보고), 계약, `apps/api/**`
- 입력: 계약 15 오퍼레이션 + 응답 스키마, FR-201~207·221~230·281~287, SCR-14·15·16, testing-strategy §13.7 프런트 RTL·TS-11 RTL·E2E-10, ADR-006 §3.3(폴링), D-012a·D-024·D-025·D-026·D-064·D-073
- 테스트: `cd apps/web && npm run lint && npm run typecheck && npm run test && npm run build` · 완료: 4명령 통과, RTL(스레드 텍스트 렌더링·한 단계·삭제 자리표시·수정 표시·권한별 숨김, 업로드 거부 안내 4종·취소, 미리보기는 `previewable` 일 때만, 폴링 60초 + `visibilitychange` 멈춤(가짜 타이머), 알림 클릭 이동·읽음), 화면 상태, 가드 깨뜨려 보기, E2E 접근 이름 목록 스크래치 `p6-t04/e2e-access-names.md`
- 통합: worktree → Queen 재실행·검토 → main

**P6-T05 — E2E** (qa-engineer, git worktree — P6-T01~T04 병합 뒤): E2E-10(testing-strategy §5.4 그대로 — 작성자 표시·`<script>` 텍스트·한글 파일명 다운로드·차단 형식 안내·PDF 미리보기 없음·삭제 자리표시·VIEWER 의 자기 댓글 첨부), E2E-12 확장(남의 첨부 미리보기·다운로드 URL → 404), 알림 흐름 한 가지(배정 → 배지 → 목록 → Task 로 이동), 누적 회귀(E2E-00~09·12), axe(새 화면), preview 1회, testing-strategy Phase 6 결과·`[미검증·P6]` 정리. 완료 = `npm run e2e` 연속 2회 전부 통과(재시도·flaky 0)·teardown 증거·preview 통과·단언 완화 0.

**P6-T06 — 보안 검토** (security-reviewer, git worktree — P6-T01~T03 병합 뒤): TS-10(권한 없는 미리보기·다운로드 차단·형식보다 권한 먼저·헤더·저장 키 비노출), U-01~U-19 전부(실제 HTTP 크기 경계 포함), CSRF 헤더 전용(multipart `_csrf` 필드·쿼리 무시 — D-012a), 경로 탈출·저장 키 추측, M-15·M-20~M-33·N 표(WS-ADMIN 포함), 경로에 프로젝트가 없는 `/comments/{id}`·`/attachments/{id}`·`/notifications/{id}` IDOR(P4-T05 방식), 알림 접근 필터(구성원 제거 뒤 제목 비노출), 활동 이력 노출(삭제된 댓글 본문·설명 값 없음, `DEPENDENCY_*`·`MILESTONE` 스냅샷 — P5-T06 제안), 알림 dedupe 경쟁·원자성, 의존성 점검(Java SCA 시도·`npm audit`). 완료 = CRITICAL/HIGH 0(또는 수정), `security-review.md` Phase 6 절.

**P6-T07 — 통합 검증·게이트** (Queen): 아래 게이트를 Queen 재실행으로 판정 → `current-status.md` 게이트 표, README·CLAUDE.md, ADR-008·ADR-012 체크리스트, 로컬 커밋.

- 순서·병렬: 1차 **P6-T01(worktree) ∥ P6-T03(메인 트리) ∥ P6-T04(worktree)** → P6-T01 병합 뒤 P6-T02(자리가 나면) → 백엔드 셋 병합 뒤 P6-T06 ∥ 프런트까지 병합 뒤 P6-T05 → 결함 수정(원 작업자 또는 새 작업자 + 수정 목록) → P6-T07. **동시 작업자 최대 3**(D-073). 세션이 끊기면 `git worktree list`·스크래치 `p6-*`·Queen 메모 `queen/p6/agents.md`.
- Phase 6 게이트(원본 §11): **리소스 권한에 따른 파일 접근 제한**(TS-10 — 비구성원·제거된 구성원 404, VIEWER 허용, 형식보다 권한 먼저, 헤더) · **업로드 검증**(U-01~U-19, 크기 경계 실제 HTTP, 깨진 multipart 400) · **댓글 및 파일 연결 무결성**(TS-11, `(comment_id, task_id)` 복합 FK·앱 판정, 댓글 삭제 → 첨부 소프트 삭제, 개수 상한) · **알림 중복 생성 방지**(dedupe UNIQUE·동시 경쟁·스케줄 재실행 1건·원 변경 롤백 시 없음) (+ E2E-10·12 확장 연속 2회·preview, 보안 CRITICAL/HIGH 0, 계약 84/88(→ 보안 검토로 `listCommentReplies` 를 더해 **85/89** — D-080), N+1, `perfTest` 회귀 없음). **✅ 통과 2026-11-06** — 결과는 `current-status.md` "Phase 6 게이트" 표.

## 5F. Phase 7 작업 카드 (통합 대시보드) — 2026-11-06 상세화

대상 오퍼레이션 4개(계약 `x-taskflow-phase: 7` — 모두 dashboard): `getDashboardOverview`, `listMyTasks`, `listOverdueTasks`, `getProjectDashboard` → 계약 누적 **89/89**. 계약 정의는 끝나 있어 계약 변경은 예상하지 않는다(공백이 나오면 보고 → Queen 승인 → 계약 → 백엔드 → 프런트). 스키마 변경도 예상하지 않는다 — V5 에 대시보드용 인덱스(`ix_tasks__assignee_id_archived_at_status_category_due_date`·`ix_tasks__archived_at_status_category_due_date`·`ix_tasks__project_id_archived_at_due_date`)가 이미 있다. EXPLAIN 이 새 인덱스를 요구하면 Queen 승인 후 V10 카드로.
권한·필터·정렬의 정본은 계약 오퍼레이션 설명과 README §3·§4, 테스트 목록은 `testing-strategy.md` §13.8·TS-07·TS-12·TS-14·M-39·M-40·V-14·§12(성능)·§5.4 E2E-11·E2E-02 확장. **경계·범위 파라미터·한 시점 규칙·성능 시드는 D-081.**
Phase 6 에서 넘겨받은 것의 배치: P6-S-02 마감 작업 비용 → P7-T01 2단계 · ADR-012 §8 #4(대시보드와 알림이 같은 `dueSoonDays`) → P7-T01 · 보드 기본 정렬·제목 검색 성능(스키마 명세 Q13·Q3b)과 D-072 의 순환 판정 문턱 재확인 → P7-T03 · 실제 브라우저 대량 렌더 → P7-T04(기록) · 짝 없는 서로게이트의 쿼리·multipart 경로 → P7-T05.

| ID | 목표 | 담당 | 선행 | 작업 위치 |
|---|---|---|---|---|
| P7-T01 | 백엔드 dashboard 4 오퍼레이션 + task 공개 API `TaskDashboardQueries`(1단계) → P6-S-02 마감 작업 후보 조회(2단계) | backend-engineer | Phase 6 게이트 | git worktree |
| P7-T02 | 프런트: SCR-04 통합 대시보드·SCR-05 내 업무·SCR-08 개요 탭의 프로젝트 대시보드 | frontend-engineer | Phase 6 게이트 | git worktree |
| P7-T03 | 대표 규모 시드(`database/seed/` — NFR-121)·성능 측정(1단계 기존 오퍼레이션 → 2단계 대시보드·마감 작업) | database-engineer | Phase 6 게이트(2단계는 P7-T01 1단계 병합) | git worktree |
| P7-T04 | E2E-11 + E2E-02 확장 + 누적 회귀 + preview 1회 + 실제 브라우저 대량 렌더 기록 | qa-engineer | P7-T01·T02 병합 | git worktree |
| P7-T05 | 보안 검토 | security-reviewer | P7-T01 1단계 병합 | git worktree |
| P7-T06 | 통합 검증·게이트·문서·커밋 | Queen | 전부 | — |

**P7-T01 — 백엔드 dashboard + P6-S-02** (backend-engineer, git worktree)
- 목표(1단계): 새 모듈 `com.taskflow.dashboard`(application·presentation.rest — 자기 테이블·포트 없음, overview §3.1 "읽기만")의 4 오퍼레이션.
  - `getDashboardOverview`: `today`·`dueSoonDays`·`workspaceId`(좁혔으면 그 값, 아니면 null)·`projectCount`(대상 = 접근 가능·보관되지 않은 프로젝트)·`myTasks`(담당 = 나)·`allTasks`(대상 프로젝트 전체)의 `TaskCounts`.
  - `listMyTasks`: 담당 = 나, 범위 `workspaceId`·`projectId`, 필터 `statusCategory`(반복 OR)·`dueBefore`·`dueAfter`·`dueSoon`, `MyTaskSort`(기본 `dueDate,asc`(null 마지막) → `priority,desc` → `id`), 페이지 → `TaskSummaryPage`.
  - `listOverdueTasks`: `dueDate < 오늘(요청자 시간대)` 이고 DONE·CANCELLED 가 아닌 Task, `assigneeId` 필터(일치 없음 = 빈 결과), `OverdueSort`(기본 `dueDate,asc` → `id`).
  - `getProjectDashboard`: 읽을 수 있으면 200(VIEWER 포함, 보관 프로젝트도 — 계약), `taskCounts`, `byStatus`(활성 상태 전부 `position → id`, 0건 포함), `byAssignee`(1건 이상인 담당자, 표시 이름 → 사용자 `id`, 담당자 없음은 있으면 마지막 — 각각 `TaskCounts`).
  - 공통: 보관되지 않은 프로젝트의 보관되지 않은 Task 만 센다. 접근 범위는 `ProjectAccessService.accessibleProjectIds` 가 준 ID 로 SQL 에서 먼저 건다(overview R2 — 역할 규칙을 다시 쓰지 않는다). 범위 파라미터 규칙·"한 시점" 규칙은 D-081.
  - 판정식·투영은 task 가 맡는다: task 의 새 공개 API `task.application.TaskDashboardQueries`(새 파일 — D-064·D-073 의 선례)가 `TaskCounting`(오늘·임박 창·집계 판정식 `COUNT_COLUMNS`)과 Task 요약 조립(`TaskSummary` — N+1 없음)을 그대로 쓴다. dashboard 는 범위와 조합만 한다.
  - 계약 4개의 `x-taskflow-status` → 89/89.
- 목표(2단계 — 1단계 커밋 뒤 같은 worktree): **P6-S-02** — `dueCandidates` 를 security-review P6-3 의 권고대로 바꾼다. (상태 카테고리, 날짜) 쌍마다 `id > ? ORDER BY id LIMIT 500` 으로 읽으면 보조 인덱스 순서를 그대로 써 filesort 없이 전체 O(N)이다(지금은 청크마다 창 전체를 다시 정렬 — O(N²/500)). 만드는 알림 집합은 바뀌지 않는다. 문장 모양이 바뀌면 `FORCE INDEX` 고정(D-071)을 다시 확인한다.
- 수정 가능: `dashboard/**`(main·test) · task 의 새 파일 `TaskDashboardQueries` 와 그에 필요한 `TaskQueryRepository`·`JdbcTaskQueryRepository` 의 **추가** 메서드(기존 판정식·기존 메서드의 동작은 바꾸지 않는다 — 바꿔야 하면 보고) · (2단계) `JdbcTaskQueryRepository#dueCandidates`·`TaskNotificationQueries`·`notification/application/DueReminderService.java` 와 그 테스트 · 새 `support/api/DashboardApi.java` · 계약 4개 `x-taskflow-status`
- 수정 금지: 마이그레이션 · project·workspace·workflow·identity·milestone main 코드(공개 API 가 모자라면 보고 — 추가는 승인 뒤) · `security/**` · `performance/**`(P7-T03) · `apps/web/**` · 상태 표시 외의 계약 변경
- 입력: 계약 4 오퍼레이션과 `DashboardOverview`·`ProjectDashboard`·`StatusTaskCount`·`AssigneeTaskCounts`·`TaskCounts`·`TaskSummaryPage`, 파라미터 `MyTaskSort`·`OverdueSort`·`DueSoonQuery`·`WorkspaceIdQuery`·`ProjectIdQuery` · README §3(범위 파라미터 404, 쿼리 UUID 형식 오류 400)·§4 · FR-241~244·261~264, A-07·A-23·A-24 · D-007·D-013·D-014·D-015·D-018·D-026a·D-064·D-065·D-071·D-081 · ADR-011 §3.3(집계의 한 시점), ADR-012 §3.6·§8 #4, architecture-overview §3.1 dashboard 행·R1·R2 · testing-strategy TS-07·TS-12·TS-14·§13.8·E-19 · security-review P6-3(P6-S-02)
- 산출물:
  - 4 오퍼레이션과 `TaskDashboardQueries`.
  - `dashboard.DashboardAggregationIntegrationTest` — 집계 정확성 오라클(기대값은 시드 정의에서 테스트가 직접 계산, 같은 SQL 재사용 금지): `TaskCounts` 8필드·`progress` null·상태별·담당자별, 일관성(Σ `byStatus` = Σ `byAssignee` = `total`), 시간대 경계(`today`·`today + dueSoonDays`·그 다음 날, UTC−12·UTC+14 사용자), 보관 Task·보관 프로젝트·비접근 프로젝트 제외(기본 부정 — 전수는 P7-T05).
  - API 테스트: 필터·정렬·페이지·범위 404·형식 400. N+1(E-19): 목록 둘은 20행·100행의 문장 수가 같고, overview·프로젝트 대시보드는 프로젝트·상태·담당자 수와 무관한 고정 문장 수.
  - ADR-012 §8 #4: `taskflow.task.due-soon-days` 를 바꾸면 overview 의 `dueSoonDays`·집계와 마감 작업이 함께 따른다.
  - 2단계: 결과 동일성(기존 `DueReminderServiceIntegrationTest`·dedupe 테스트 녹색 + 청크 경계·같은 날짜 다수·여러 쌍 새 테스트)과 EXPLAIN 기록.
- 테스트: `cd apps/api && ./gradlew clean build`(worktree)
- 완료: 전체 녹색, 위 산출물, 가드 깨뜨려 보기(접근 필터 빼기·보관 제외 빼기·CANCELLED 를 완료로 세기·오늘을 UTC 로 → 모두 빨강), 계약 89/89, ArchUnit 통과(dashboard → 허용 목록만)
- 통합: worktree 로컬 커밋(단계마다) → Queen 재실행·검토 → main cherry-pick. 1단계 병합이 P7-T03 2단계·P7-T05 의 선행이다.

**P7-T02 — 프런트 대시보드·내 업무** (frontend-engineer, git worktree — 계약이 끝나 있어 FakeApi 로 백엔드와 병렬)
- 목표:
  - **SCR-04 통합 대시보드**(`/` — 지금은 자리 표시): 내 담당 카테고리별 수(`myTasks` — 완료와 취소를 따로, D-015), 프로젝트별 진행률 카드(`listProjects` 의 `taskCounts.progress` — 기존 `ProjectProgress` 재사용, 화면이 다시 계산하지 않는다), 개인 Todo 빠른 추가(기존 컴포넌트·기본 프로젝트 판정 재사용, 성공하면 요약 갱신), (P1) 내 담당 지연·임박 수, (P1) 지연 업무 목록(`listOverdueTasks` — 프로젝트·제목·담당자·마감일·지연 일수, 마감일 오름차순 = 지연 일수 내림차순, "내 담당만" = `assigneeId` 내 ID, URL 유지), (P1) 마감 임박 목록(`listMyTasks?dueSoon=true`, 마감일 오름차순), 빈 상태(담당 0 → "배정된 업무가 없습니다" + 빠른 추가, 프로젝트 0 → 만들기 안내)·로딩·오류.
  - **SCR-05 내 업무**(`/my-tasks`): 표(제목·프로젝트·상태·우선순위·마감일 + 지연/임박 텍스트 라벨·아이콘 — FR-262 기존 표시 재사용), 기본 `statusCategory=NOT_STARTED&statusCategory=IN_PROGRESS` 와 완료·취소 포함 전환, 마감일 정렬·페이지(URL), 행 → SCR-14, 빠른 추가(개인 기본 프로젝트).
  - **SCR-08 프로젝트 상세 개요 탭**: `getProjectDashboard` 의 카테고리별 수·진행률·상태별(0건 포함)·담당자별(담당자 없음 마지막).
  - **갱신**: 대시보드·내 업무 쿼리는 120초 폴링 + 포커스 재조회(ADR-006 §3.3 — 숨은 탭에서 멈추는 방식은 알림 배지와 같게), Task 변경 뒤 대시보드 키 무효화(ADR-006 "변경 후 무효화", 쿼리 키 규칙 D-064).
  - **지연 일수·날짜**는 서버 `today`(overview 응답) 기준 — 브라우저 날짜로 계산하지 않는다(D-081).
- 수정 가능: `apps/web/src/**`·`apps/web/tests/**` — 새 `features/dashboard/**`, `pages/dashboard/**`·`pages/my-tasks/**`, 프로젝트 개요 탭 파일, 대시보드 키 무효화에 필요한 기존 변경 훅, i18n 새 네임스페이스 `dashboard` + `resources.ts`(공용 JSON 은 꼭 필요한 키만), `tests/support` 새 fake 파일
- 수정 금지: `apps/web/e2e/**` · `package.json`·lock(새 패키지 금지 — 차트 라이브러리 포함, 수치·막대는 Mantine 기본 컴포넌트로) · 계약 · `apps/api/**`
- 입력: 계약 4 오퍼레이션 + `listProjects`·`createTask` 와 응답 스키마 · FR-241~244·261~264, SCR-04·05·08, A-07·A-23·A-24 · ADR-006 §3.3(주기 표·무효화) · D-007·D-015·D-064·D-075(URL 상태)·D-081 · testing-strategy §13.8 프런트·§5.4 E2E-11·E2E-02 확장
- 테스트: `cd apps/web && npm run lint && npm run typecheck && npm run test && npm run build`
- 완료: 4명령 통과 · RTL(카테고리 수 = 응답 값 그대로·완료/취소 분리, 진행률 반올림·null "—"·화면 재계산 없음(TS-07), 지연 일수 = 서버 `today` 기준(가짜 시계를 다른 날로 둬도 같음), "내 담당만"의 URL·요청 파라미터, 내 업무 기본 필터·정렬·페이지 URL, 빈·로딩·오류, 120초 폴링 + 숨은 탭 멈춤 + 포커스(가짜 타이머), 빠른 추가·Task 변경 뒤 무효화) · 가드 깨뜨려 보기 · E2E 접근 이름 목록(스크래치 `p7-t02/e2e-access-names.md`)
- 통합: worktree → Queen 재실행·검토 → main

**P7-T03 — 대표 규모 시드·성능** (database-engineer, git worktree)
- 목표(1단계 — P7-T01·T02 와 병렬):
  - NFR-121 대표 규모 시드 `database/seed/` — 결정적(고정 시드), 모든 제약·복합 FK 통과, testing-strategy §12 의 규모·분포·측정 사용자 배치(측정 사용자는 약 12 프로젝트·5,000 Task 에 접근, 약 15,000 Task 는 소음, 활성 2,000·2,500 프로젝트 각 1, 댓글 40,000·첨부 메타 5,000·필드 값 100,000·알림 50,000).
  - `perfTest` 가 같은 컨테이너의 새 데이터베이스에 마이그레이션 → 시드를 적재한다(소요 시간 기록). 사람이 쓰는 실행법은 `database/seed/README.md` — 비어 있는 별도 DB 에만, 개발 DB `taskflow` 에는 자동으로 넣지 않는다. 계정 비밀번호는 시험 전용 값.
  - 측정(§12 방식 — 실제 HTTP·예열 뒤 순차 200회·p50/p95/최대·응답 내용 검증): `listTasks`(size 20·100, 필터+정렬, 제목 검색 Q3b)·`getTask`·`listProjects`·`listNotifications`, 활성 2,500 프로젝트의 `getBoard`·`getTimeline`(NFR-123 — `truncated`·열 `taskCount` 실제 수)·`listTasks`, 보드 기본 정렬 Q13, 순환 판정 문턱 32 재확인(D-072 — 권고만), 마감 작업 1회 실행 시간·문장 수(P6-S-02 수정 전 기준선), EXPLAIN 기록(`tasks` 전체 훑기 `type=ALL` 여부).
- 목표(2단계 — P7-T01 1단계 병합 뒤 rebase): 대시보드 4 오퍼레이션 NFR-122(2,500 프로젝트의 `getProjectDashboard` 포함), P6-S-02 수정 뒤 마감 작업 재측정(P7-T01 2단계 병합 뒤), 대시보드 SQL EXPLAIN. 기준 미달은 결함으로 기록하고 원인·수정안을 낸다(인덱스는 Queen 승인 → V10 카드).
- 수정 가능: `database/seed/**` · `apps/api/src/test/java/com/taskflow/performance/**` · `apps/api/build.gradle` 의 `perfTest` 설정(시드 경로 입력 등 꼭 필요할 때만 — 보고) · testing-strategy §12 의 "Phase 7 실행 결과" 소절 · schema-specification §3 의 Q3b·Q13 실측·EXPLAIN 기록
- 수정 금지: main 코드 전부(결함은 보고 — 고치는 것은 P7-T01 또는 수정 카드) · 마이그레이션(제안만) · `security/**` · `apps/web/**` · 계약
- 입력: NFR-121~124·A-34 · testing-strategy §12 전부 · D-048 A-04·D-069·D-071·D-072·D-081 · schema-specification §3 Q3b·Q12·Q13·§9 U-06 · security-review P6-3(P6-S-02) · 기존 `performance` 패키지(P5-T07)
- 테스트: `cd apps/api && ./gradlew clean build`(성능 테스트는 기본 빌드에 안 들어간다 — 테스트 수 확인) · `./gradlew perfTest`
- 완료: 빌드 녹색 · `perfTest` 통과 · §12 기준표 전 항목 p95 기록(미달은 결함) · 시드 결정성(두 번 적재 → 같은 행 수·같은 검사합)·적재 시간 · 보고서(`build/reports/performance/*.md`)
- 통합: worktree → Queen 검토 → main. 판정 수치는 게이트에서 Queen 이 다시 잰 값이다(D-081).

**P7-T04 — E2E** (qa-engineer, git worktree — P7-T01·T02 병합 뒤): E2E-11(testing-strategy §5.4 그대로 — 서버 `today` 기준 시드, 지연 1·임박 1, DONE·CANCELLED·보관·비접근 제외, 텍스트 라벨 + 아이콘, 진행률 = 시드로 계산한 값, 비접근 프로젝트 이름·Task 제목이 화면에 없음, 화면 수치 = API 수치, ko), E2E-02 Phase 7 확장(마감일 서버 `today + 3` 인 Todo 가 "내 업무"·마감 임박에 보인다), axe(SCR-04·05·08 개요 탭), 누적 회귀(지금 29개 + 새 것), preview 1회, **실제 브라우저 대량 렌더 기록**(게이트 아님 — Chromium 에서 2,000 카드 보드·2,000 막대 간트·미리보기가 꽉 찬 댓글 페이지, 기본 `npm run e2e` 에 넣지 않는 별도 명령 — `package.json` scripts 한 줄 추가 승인), testing-strategy 의 Phase 7 결과·`[미검증·P7]` 정리. 완료 = 작업자 전체 1회 통과·flaky 0·teardown 증거·단언 완화 0·axe serious/critical 0, 렌더 기록(연속 2회·preview 는 게이트에서 Queen).

**P7-T05 — 보안 검토** (security-reviewer, git worktree — P7-T01 1단계 병합 뒤): TS-14 전부(`security.DashboardAccessSecurityTest` — U 는 P1 구성원, P2 같은 워크스페이스 비구성원·P3 다른 워크스페이스·P4 U 가 구성원인 보관 프로젝트에 지연·임박 Task. 4 오퍼레이션 + `listProjects.taskCounts` 에 P2·P3·P4 의 수·제목·ID 가 나오지 않는다), M-39·M-40 매트릭스(역할 열 전부 — 워크스페이스 ADMIN 의 암묵 MANAGER 포함), V-14(범위 파라미터 — 다른 워크스페이스·무작위 UUID → 존재하지 않는 것과 같은 404 본문, 형식 오류 400), 구성원 제거·VIEWER 강등 직후의 집계, `assigneeId` 필터로 비접근 Task 를 셀 수 없음, 범위를 좁히거나 넓혀 숫자 차이로 비접근 데이터를 추론할 수 없음, 응답 시간 오라클(P3-S-02 와 같은 기준), 성능 공격면(큰 접근 목록·`size` 상한·정렬 허용 목록), Phase 6 인계(짝 없는 서로게이트의 쿼리 문자열·multipart 파일명·파트 경로), 의존성 점검(OSV 재조회·`npm audit`). 완료 = CRITICAL/HIGH 0(또는 수정), `security-review.md` Phase 7 절, 새 테스트마다 가드 깨뜨려 보기.

**P7-T06 — 통합 검증·게이트** (Queen): 아래 게이트를 Queen 재실행으로 판정 → `current-status.md` 게이트 표, README·CLAUDE.md, ADR-006·ADR-012 체크리스트, 로컬 커밋.

- 순서·병렬: 1차 **P7-T01 ∥ P7-T02 ∥ P7-T03 1단계**(모두 worktree) → P7-T01 1단계 병합 뒤 **P7-T05 ∥ P7-T03 2단계** → P7-T01·T02 병합 뒤 P7-T04 → 결함 수정(원 작업자 또는 새 작업자 + 수정 목록) → P7-T06. **동시 작업자 최대 3**(D-081). E2E 는 한 번에 한 작업자만(포트·`taskflow_e2e` 하나). 세션이 끊기면 `git worktree list`·스크래치 `p7-*`·Queen 메모 `queen/p7/agents.md`.
- Phase 7 게이트(원본 §11): **권한이 있는 데이터만 집계**(TS-14·M-39·M-40·V-14, 보관 Task·보관 프로젝트·비접근 프로젝트 제외) · **완료/취소 구분**(`TaskCounts` 분리, 진행률 = DONE ÷ (전체 − CANCELLED)·분모 0 이면 null, 화면은 반올림만) · **집계 정확성**(오라클 테스트·Σ 일관성·시간대 경계·E2E-11 화면 = API) · **대표 규모 성능**(NFR-122 p95 < 500 ms 전 항목, NFR-123 2,000·2,500 < 1,000 ms, 시드 재현 — 기록된 확인) (+ 백엔드 `clean build`·FE 4종·E2E 연속 2회·preview, 보안 CRITICAL/HIGH 0, 계약 89/89, N+1, `perfTest` 회귀 없음). **✅ 통과 2026-11-07** — 결과는 `current-status.md` "Phase 7 게이트" 표(D-090).
- 수정 카드(게이트 전에 끝남): **P7-FIX-F1**(frontend — AC-267: 지연·임박 수 → 해당 목록, D-085·D-088) · **P7-FIX-B1**(backend — P7-S-01 쿼리 해석 400·`FormContentFilter` 끔·P7-S-02·03·05 쿼리 스칼라 엄격화, D-086·D-089). P7-T01 2단계는 P6-S-02 에 더해 판정식 한 곳·실행 계획 고정(DEF-20261107-01·02, 지연 목록 — D-087)을 맡았다. Phase 8 인계는 `current-status.md` "다음 작업".

## 5G. Phase 8 작업 카드 (안정화·배포 준비) — 2026-11-07 상세화

계획 결정 D-091, 결정 대기 D-092·D-093·D-094. 원본 §11 Phase 8(전체 회귀·보안·성능·오류/빈 상태·ko/en 전체 화면·Docker Compose·CI·설치/운영/백업 문서·릴리스 체크리스트, 통과 기준 = 전체 빌드·필수 테스트·중요 보안 결함 없음·신규 DB 설치와 마이그레이션 검증·실제 실행 방법 문서화·미완성 기능과 운영 한계 명시) + `testing-strategy.md` §13.9 + `current-status.md` "다음 작업" 인계 + `security-review.md` Phase 2~7 이 Phase 8 로 미룬 항목. 계약에 `x-taskflow-phase: 8` 오퍼레이션은 없다(89/89 유지가 기준). **Phase 7 기준선(2,138 · perf 19 · FE 857/70 · E2E 30 = ko 23 + en 7 · preview 30)은 과거 기록이다 — 게이트는 Queen 이 다시 잰다.**

경로 약어: `BE/` = `apps/api/src/main/java/com/taskflow/` · `BT/` = `apps/api/src/test/java/com/taskflow/` · `RES/` = `apps/api/src/main/resources/` · `WEB/` = `apps/web/` · `JF/` = `/Volumes/myDisk/workspace/ai/claude/JARVIS-Dev-Factory/`. "(새)"는 아직 없는 파일 — 이름은 작업자가 확정해 보고한다.

### 5G.1 공통 규칙 (모든 카드에 적용 — 카드의 해당 항목은 이것을 포함한다)
- **C-1 수정 금지(공통)**: 커밋된 마이그레이션 V1~V9 · `.env`·`.env.*`(읽기도 금지) · `JAVA_HOME` 변경·전역 `gradle`(항상 `./gradlew`) · `CLAUDE.md`·`docs/development/{decision-log,implementation-plan,current-status,repository-assessment}.md`·`.claude/**`(Queen) · 카드가 허용한 승인 단계 밖의 `contracts/openapi.yaml` · 다른 카드의 수정 가능 파일 · 팩토리 `JF/config/`·`JF/.claude/`·`JF/memory/` · push·원격·배포·외부 계정 생성·유료 서비스 · 원본 요구사항(vault)의 저장소 복사.
- **C-2 진행 메모**: `JF/runtime/reports/<T>/progress.md`(T = 이 카드의 팩토리 task ID). 덩어리마다 갱신(한 일·남은 일·실행한 명령과 exit code·막힌 것).
- **C-3 커밋**: "덩어리마다 커밋" — 이 카드의 worktree 브랜치 `jf/<T>` 에 로컬 커밋만, push·merge·reset·브랜치 삭제 금지. 방식은 **D-094 결정을 따른다 — B 로 확정(D-117)**(B 안 = 덩어리마다 커밋·커밋마다 사람 승인 / A 안 = 작업자는 커밋하지 않고 진행 메모, 사이클 통과 뒤 Queen 이 카드당 커밋 제안).
- **C-4 작업 위치**: `JF/scripts/worktree.sh create taskflow <T>` → `JF/runtime/worktrees/taskflow/<T>`, 브랜치 `jf/<T>`, base = 배정 시 main HEAD. 명령은 `cd <worktree> && <명령>` 한 번에, git 은 `git -C <worktree>`.
- **C-5 통합 방법(공통)**: 팩토리 단계(개발 → 테스트 → 새 리뷰어 → 통합 점검 → `python3 scripts/factory.py gate run <T>`) → Queen 이 `git -C <wt> diff --name-only <base>`(+ untracked)가 카드의 수정 가능 파일 안인지 대조 → 커밋(C-3) → main cherry-pick(사람 승인) → Queen 의 main 재실행(`cd apps/api && ./gradlew clean build`, `cd apps/web && npm run lint && npm run typecheck && npm run test && npm run build`, 표적 회귀) → 핵심 가드 1~2곳을 일부러 깨뜨려 빨강 확인 → 원복(sha1 대조) → 녹색 → decision-log·current-status 기록 → worktree·브랜치 정리(사람 승인).
- **C-6 E2E 독점**: E2E 를 쓰는 일은 한 번에 하나 — 카드의 `npm run e2e`·`e2e:preview`·`e2e:render`·풀스택 E2E, 그리고 **팩토리 게이트의 `integration_test`(`CI=1 npm run e2e`)**. 포트 8091·5174, DB `taskflow_e2e`(매 기동 재생성), 고정 jar 사본 경로. 개발 DB `taskflow` 를 쓰는 E2E 는 없다(D-058).
- **C-7 자원**: 16 GB 기계 — 무거운 Gradle(Testcontainers)·Docker 빌드·perfTest·렌더 측정은 동시 2개 이하로. 측정(perfTest·`e2e:render`)은 다른 무거운 작업이 없는 창에서 하고 load 를 기록한다.
- **C-8 파일 직렬화 묶음**(D-091 — 같은 묶음은 동시에 배정하지 않는다; D-095 로 T25 추가): `RES/application.yml`(T01·T02·T05·T21·T22) · `RES/application-prod.yml`(T04·T05·T25) · `deploy/docker/web/nginx.conf`(T25·T15·T20 의 앞단 방어) · `BE/identity/infrastructure/security/SecurityConfiguration.java`(T06·T21) · `BE/task/infrastructure/persistence/JdbcTaskQueryRepository.java`·`BE/dashboard/application/DashboardQueryService.java`(T03·T08) · `WEB/playwright.config.ts`·`WEB/e2e/**`(T12·T13) · 계약(T01·T02·T03). `docs/development/testing-strategy.md` 는 절 단위로 나눈다(T09 = §12 "Phase 8 실행 결과" 소절, T12·T13·T23 = §5·§11·§13.9 — 같은 qa 줄로 순차, T15 = §3.4 풀스택 소절).
- **C-9 작업자 보고 형식**: 변경 파일 · 실행 명령 · 테스트 결과(실제 출력 요약 — 수치는 출력 그대로) · 계약/결정과 다르게 한 것 · 미해결 문제 + 팩토리 출력 스키마 JSON 한 블록.
- 위험도 표기: 낮음 / 중간 / 높음. 병렬: "가능"이면 C-6·C-8 을 지키는 한 다른 카드와 동시에 돈다.

### 5G.2 결정 카드 (작업자 없음 — Queen 이 자료를 내고 사용자가 정한다)

| ID | 무엇을 정하나 | 기록 | 막는 카드 | 시점 |
|---|---|---|---|---|
| **P8-D01** | P7-S-04 — Option 1(범위를 SQL 로) vs Option 2(프로젝트 생성 레이트 리밋 + 워크스페이스당 상한) vs 조합·연기, Option 2 의 값·보관 포함 여부 | D-092(Accepted — Option 2 를 줄인 안, D-110) | P8-T02(생성 리밋) · P8-T03 닫음 | 2차 이후 언제든 — 늦어도 T03 배정 전 |
| **P8-D02** | 쓰기·업로드 레이트 리밋의 범위·한도, 사용자/워크스페이스 첨부 용량, 초과 오류 표현, 알림 증폭 대응 | D-093(Accepted — 최소안, D-110) | P8-T02 | T02 배정 전 |
| **P8-D03** | 작업자 커밋 방식(B 덩어리마다 커밋·커밋마다 승인 / A 팩토리 기본) | D-094(Proposed) | 모든 실행 카드 | **1차 착수 전** |

P8-D01 의 판단 자료(성능·아키텍처·운영·제품 영향)는 D-092 본문에 있다. 결정이 나면 Queen 이 해당 D 를 Accepted 로 바꾸고 카드의 "결정 대기" 표시를 지운다.

### 5G.3 실행 카드 요약

| ID | 목표 | 담당 | 선행 | 위험 | 병렬 | E2E |
|---|---|---|---|---|---|---|
| P8-T01 | 응답 압축·바이트 단위 응답 상한 | backend-engineer | — | 중간 | 가능(C-8 yml·계약) | 게이트만 · ✅ 10차 완료(D-106 — 후속 P8-FIX-B9) |
| P8-T02 | 쓰기·업로드 레이트 리밋 + 첨부 용량 할당량 (+ 프로젝트 생성 리밋 — D-092) | backend-engineer (+ frontend 2단계) | P8-D02 ✅(D-093 최소안 — D-110) | 높음 | C-8 yml·계약 | 게이트만 · ✅ 16차 완료(D-112 — 후속 P8-FIX-B11) |
| P8-T03 | P7-S-04 조치(D-092 에서 고른 안) | backend-engineer | P8-D01 ✅ | 높음 | C-8 T08·계약 | ⛔ 닫음(D-092 = Option 2 를 줄인 안 — 생성 리밋은 P8-T02, 상한·Option 1 은 릴리스 한계 — D-110) |
| P8-T04 | 운영 DB TLS(`sslMode`) | devops-engineer | — | 중간 | 가능 | 게이트만 |
| P8-T05 | 운영 로깅 정책·CR/LF 이스케이프 | devops-engineer (+ backend) | T04 | 중간 | C-8 yml | 게이트만 |
| P8-T06 | 세션 쿠키 심기(계정 혼동) 방어 | backend-engineer | — | 높음 | C-8 T21 | 게이트만 · ✅ 4차 완료(D-099) |
| P8-T07 | 경로 세그먼트 인코딩 오류의 problem 형식 | backend-engineer | — | 낮음 | 가능 | 게이트만 |
| P8-T08 | 백엔드 성능 정리(Q12·마감 작업 키셋·대시보드 이중 계산) | backend-engineer | — | 중간 | C-8 T03 | 게이트만 |
| P8-T09 | 성능 검증·V10 재검토(1 쓰기 비용 → 2 재측정 → 3 V10 채택 시) | database-engineer | 2단계 ← T01·T03·T08 | 낮음(3단계 중간) | 측정 창 단독(C-7) | 없음 · ✅ 1단계 4차 완료(D-099 — V10 채택 안 함, 3단계 생략) · ✅ 2단계 17차 완료(D-113 — DEF-20261120-01 → P8-FIX-B13) |
| P8-T10 | 보드 2,000 카드 렌더(F-1 — 메뉴 지연 생성) | frontend-engineer | — | 중간 | 가능 | **독점(`e2e:render`)** |
| P8-T11 | 프런트 정리(`PagePlaceholder`·`placeholder.*`·`isIsoDate`·파일명 말줄임) | frontend-engineer | — | 낮음 | 가능 | 게이트만 |
| P8-T12 | ko/en 전체 화면·뷰포트·키보드·axe·오류/빈 상태 점검 | qa-engineer | T10·T11 (+ T02 UI) · T13 1단계 | 낮음 | C-8 T13 | **독점** · ✅ 8차 완료(D-104 — DEF 6건 → P8-FIX-F1·F2) |
| P8-T13 | E2E-13 신규·전체 흐름 ko·en·Firefox/WebKit 스모크 | qa-engineer | — (2단계는 게이트 직전) | 중간 | C-8 T12 | **독점** · ✅ 7차 1단계 완료(D-103 — 스모크 실행 미검증, 2단계 남음) · 2단계 닫음 — 사용자 결정: Chromium 만(D-117) |
| P8-T14 | 컨테이너 이미지(api·web) | devops-engineer | — | 중간 | 가능(C-7 Docker) | 없음 |
| P8-T15 | compose 풀스택 + 신규 설치·마이그레이션 검증 | devops-engineer (+ qa 실행) | T14 | 중간 | 가능 | **독점(풀스택)** · ✅ 5차 완료(D-101) |
| P8-T16 | CI 파이프라인 보강·로컬 검증 | devops-engineer | 1단계 — · 2단계 T13·T14 | 낮음 | 가능 | 2단계 로컬 실행 시 독점 · ✅ 8차 1단계 완료(D-104 — 원격 실행 미실행, 2단계 남음) · ✅ 18차 2단계 완료(D-114 — 원격 미실행) |
| P8-T17 | 설치·운영·백업/복구 문서 + README | devops-engineer → Queen 검토 | T04·T05·T14·T15 | 낮음(복구 리허설 중간) | 가능 | 없음 · ✅ 6차 완료(D-102) |
| P8-T18 | 릴리스 체크리스트 + 미완성 기능·운영 한계 | devops-engineer 초안 → Queen 확정 | T17 (최종본은 게이트 직전) | 낮음 | 가능 | 없음 · ✅ 11차 초안(D-107 — 최종본은 P8-T24 직전) · ✅ 19차 최종본(D-115) |
| P8-T19 | 스킬 `taskflow-release-check` | Queen 소유(작성은 developer, 검토 Queen) | T18 | 낮음 | 가능 | 리허설 시 독점 · ✅ 18차 완료(D-114 — 풀스택 리허설은 P8-T24) |
| P8-T20 | 전체 보안 검토(1 기준선·미룬 항목 → 2 Phase 8 변경) | security-reviewer | 2단계 ← 구현 카드 병합 | 중간 | 가능 | 없음 · ✅ 2단계 17차 완료(D-113 — P8-S-07 → P8-FIX-B12) |
| P8-T21 | 보안 강화 후보(JSON 본문 상한·CORP·중복 키·`password_hash` 읽기) | backend-engineer | T20 1단계 · T06 | 중간 | C-8 yml·T06 | 게이트만 · ✅ 6차 완료(D-102) |
| P8-T22 | 고아 첨부 파일 청소(P2) | backend-engineer | — | 높음 | C-8 yml | 게이트만 · ✅ 9차 완료(D-105 — 기본 꺼짐·드라이런, 후속 P8-FIX-B8) |
| P8-T23 | 추적성·오류 코드 커버리지·TS 완결 점검 | qa-engineer | — | 낮음 | 가능 | 없음 · ✅ 5차 완료(D-101 — 판정 재료, 최종 대조는 T24 직전) |
| P8-T24 | 전체 회귀·Phase 8 게이트·문서·커밋 | Queen | 전부 | — | 단독 | 독점 · ✅ 20차 통과(D-116) |
| P8-FIX-B1 | `Accept-Language` 로캘 10개 초과 → 모든 엔드포인트 비로그인 500 (1차 리뷰 N2 — 기존 결함) | backend-engineer | — | 중간 | 가능 | 게이트만 |
| P8-T25 | 프록시 뒤 클라이언트 IP(`forward-headers`)·레이트 리밋 키 + nginx 의 `Forwarded`·`X-Forwarded-*` 정리 (1차 T14 R1) | backend-engineer (+ devops) | T04·T05(prod yml) · T15 전 | 높음 | C-8 prod yml | 게이트만 · ✅ 4차 완료(D-099) |
| P8-FIX-B2 | 2차 리뷰 후속 — 테스트 위생(T04 M2·L1·L3, FIX-B1 R1) + D-097 이 A/C 면 prod `sslMode` 허용 값 검사 | backend-engineer | D-097(구현 부분만) | 낮음(D-097 구현 시 중간) | 가능(prod yml 밖) | 게이트만 · ✅ 6차 완료(①~④·⑥~⑧·⑩·⑪ — D-102, ⑤ 는 D-097 = A(D-110) — 16차 제안, ⑫~⑭ 추가(D-111)) · ✅ 16차 ⑤·⑫~⑭ 완료(D-112) — 카드 끝 |
| P8-FIX-B3 | JSON 요청 본문 상한 없음 → 비로그인 OOM·프로세스 종료 (3차 P8-T20 1단계 P8-S-01 — HIGH) | backend-engineer (+ devops) | — | 중간(모든 JSON 요청) | 가능(C-8 yml 밖) | 게이트만 · ✅ 3차 완료(D-098) |
| P8-T26 | 운영 쿠키 `__Host-` 접두사(프로필별 쿠키 이름) (4차 T06 R2·R8) | backend-engineer (+ frontend) | **D-100** · T06(완료) · T21 과 순차 | 높음 | C-8 prod yml·`SecurityConfiguration`·계약 설명 | 게이트 · ✅ 15차 완료(D-111 — 후속 P8-FIX-B10·B2 ⑫~⑭) |
| P8-FIX-B4 | 테스트 위생 — P-21 보고 사각(`METHOD_NOT_ALLOWED`)·perf 보고서 덮어쓰기·TS/AC 태그·V-10 `traceparent` (5차 T23 빈칸) | backend-engineer (+ qa) | — | 낮음 | 가능 | 게이트만 · ✅ 7차 완료(D-103) |
| P8-FIX-B5 | 6차 리뷰 후속 — 이른 400 의 CORP(`QueryDecodingFilter`)·폼 상한 주석/테스트·신뢰 대역 값 검사 보강·스캔 테스트·prod 로그 첫 줄 | backend-engineer (+ devops) | T21·FIX-B2(완료) | 낮음 | C-8 `SecurityConfiguration` 은 T26 과 순차 | 게이트만  · ✅ 7차 완료(D-103) |
| P8-FIX-B6 | 7차 리뷰 후속 — 신뢰 대역 형제 속성 `trusted-proxies`(FIX-B5 R1 medium)·공유 빈 이름·prod 스캔 사각·테스트 대조군 2건 | backend-engineer | FIX-B5·FIX-B4(완료) | 낮음 | C-8 `SecurityConfiguration` 은 T26 과 순차 | 게이트만  · ✅ 8차 완료(D-104) |
| P8-FIX-B7 | 8차 리뷰 후속 — prod `forward-headers-strategy` 덮기 거부(FIX-B6 R2 medium)·형제 속성 철자 테스트·import 목록 고정·스캔 한계 | backend-engineer | FIX-B6(완료) | 낮음 | 가능 | 게이트만 · ✅ 9차 완료(D-105) |
| P8-FIX-F1 | 8차 점검 결함 — 접근성: en 접근 이름(DEF-20261110-01)·담당자별 표 키보드 스크롤(DEF-20261113-03)·라우트 h1 포커스(DEF-20261113-05 — NFR-083 P0) | frontend-engineer | T12(완료) | 중간 | C-8 FIX-F2 와 순차 | **독점** · ✅ 9차 완료(D-105 — DEF 3건 해결) |
| P8-FIX-F2 | 8차 점검 결함 — 좁은 화면·터치: 터치 대상 44px(DEF-20261113-01 — NFR-104 P0)·태블릿 내비 접기(DEF-20261113-02 — NFR-102 P0)·간트 막대 탭(DEF-20261113-04 — NFR-103)·상태 메뉴 ↓ 되돌림(DEF-20261114-01 — 9차) | frontend-engineer | FIX-F1 | 중간 | C-8 FIX-F1 과 순차 | **독점** · ✅ 10차 완료(D-106 — DEF 4건 해결, 후속 P8-FIX-F4) |
| P8-FIX-B8 | 9차 리뷰 후속(백엔드) — 고아 청소 빈 DB 대량 삭제 브레이크(T22 R1)·실패 로그 근본 원인·읽을 수 없는 루트 WARN·두 작업 등록 테스트·공유 참조 스캔 `package-info`(FIX-B7 R2) | backend-engineer | T22·FIX-B7(완료) | 낮음 | 가능 | 게이트만 · ✅ 10차 완료(D-106) |
| P8-FIX-F3 | 9차 리뷰 후속(프런트·E2E) — 라우트 포커스 규칙 다듬기·테스트 보강(FIX-F1 R1~R5)·긴 점검 테스트 여유·분할(c2 R1·R2)·E2E 런처 고아 청소 스위치 고정(T22 c2 I2) | frontend-engineer | FIX-F2 | 낮음~중간 | C-8 FIX-F2 와 순차 | **독점** · ✅ 11차 완료(D-107 — 후속 P8-FIX-F4 ⑧) |
| P8-FIX-B9 | 10차 리뷰 후속(백엔드) — 대댓글 예산 HTTP 테스트의 추가 컨텍스트(T01 R2 — E-7)·압축 테스트 보강·테스트 전용 생성자·측정 테스트 자리(R4~R7) | backend-engineer | T01(완료) | 낮음 | 가능 | 게이트만 · ✅ 11차 완료(D-107) |
| P8-FIX-F4 | 10차 리뷰 후속(프런트·E2E) — 1280px 경계의 포커스·열린 메뉴 Escape(F2 c3 R2)·1280 프레임 측정(R1)·보조 터치 대상·보조 기술 클릭·Mantine 의존 표기(R4)·비밀번호 칸 나머지 세 화면 · (11차 추가) 라우트 포커스의 사용자 입력 판정(F3 c2 R1·R2)·K-6 en 흔들림(DEF-20261116-01) | frontend-engineer | FIX-F3(완료) | 낮음~중간 | C-8 FIX-F3 와 순차 | **독점** · ✅ 12차 완료(D-108 — 후속 P8-FIX-F5) |
| P8-FIX-F5 | 12차 리뷰 후속(프런트·E2E) — 보조 기술의 간트 활성화 실기기 확인(F4 c1 R1 — 사람)·재설정 토큰 소비의 빈틈(c2 R1)·Esc 예외 정리(c2 R3·R4)·Mantine 포커스 가둠의 날짜 입력 Tab 경쟁(testing-strategy §11 열린 항목) | frontend-engineer (① 은 사람) | FIX-F4(완료) | 낮음~중간 | C-8 FIX-F4 와 순차 | **독점** · ✅ 13차 완료(D-109 — 후속 P8-FIX-F6) |
| P8-FIX-F6 | 13차 리뷰 후속(프런트) — 간트 막대의 스크린 리더 누름(F5 ① — 사람의 결과에 따라 고침)·포커스 가둠 방어의 주석과 범위(F5 R1)·방어의 단위 경우(R2) | frontend-engineer (① 의 확인은 사람) | FIX-F5(완료) | 낮음 | C-8 FIX-F5 와 순차 | **독점** · ✅ 14차 완료(D-110 — 후속 P8-FIX-F7) |
| P8-FIX-F7 | 14차 리뷰 후속(프런트 — 문구만) — 포커스 가둠 방어 주석·§11 의 알려진 경우에 `ErrorAlert` 포커스(c2 R1)·닫히는 모달 문장(c2 R2) | frontend-engineer | FIX-F6(완료) | 낮음 | 가능 | 게이트만 · ✅ 15차 완료(D-111) |
| P8-FIX-B10 | 15차 리뷰 후속(백엔드·웹 테스트) — `__Host-` 쿠키의 삭제 머리 단언(R1)·중복 필터의 무효 만료(R2)·업로드 경우 이름(R5)·거절된 갱신 경우(R6) | backend-engineer (+ frontend) | T26(완료) | 낮음 | 가능(B2 ⑤ 와 파일 다름) | 게이트만 · ✅ 16차 완료(D-112) |
| P8-FIX-B11 | 16차 리뷰 후속(백엔드·계약 설명) — DB URL 변수 덧붙이기 완화(D-112)·`sslMode` 공백·쿠키 고정의 남은 소비자·이른 429 문구·잠금 API 직접 테스트 | backend-engineer | 16차(완료) | 낮음~중간 | 가능(T20 2단계·T09 2단계와 파일 확인) | 게이트만 · ✅ 17차 완료(D-113) |
| P8-FIX-B12 | 로그인 없는 multipart 해석 막기(P8-S-07) — 업로드 두 경로의 POST REQUEST 디스패치만 해석, 그 밖 415(`sendError` 없이), Tomcat 자신의 해석까지 | backend-engineer | **D-052 변경 승인** · 17차(완료) | 중간 | C-8 `SecurityConfiguration`·yml | 게이트 · ✅ 18차 완료(D-114 — D-052 변경) |
| P8-FIX-B13 | 대시보드·목록 개수 문장의 계획 고정(DEF-20261120-01 — `FORCE INDEX`) | backend-engineer (+ database 측정) | 17차(완료) | 낮음 | 측정 창 단독(C-7) | 게이트만 · ✅ 18차 완료(D-114) |
| P8-FIX-B14 | 18차 리뷰 후속(테스트·문구·CI 확인) — 게이트 필터 디스패치 유형 고정·B13 문구/단언·예외 있는 OSV 커버리지 실제 실행 | backend-engineer (+ devops) | 18차(완료) | 낮음 | 가능(T18 최종본과 파일 다름) | 게이트만 · ✅ 19차 완료(D-115) |
| P8-FIX-F8 | 리눅스 러너의 360px 영어 화면 넘침(DEF-20261122-01 — SCR-12 마일스톤·SCR-15 댓글/첨부) | frontend-engineer | 20차(완료) | 낮음 | 가능(파일 다름) | **독점** · ✅ 21차 완료(D-119) |
| P8-FIX-B15 | 19차 B14 리뷰 후속(테스트·주석) + E4 빈칸의 정보 출력 | backend-engineer (+ devops) | 20차(완료) | 낮음 | 가능(파일 다름) | 게이트만 · ✅ 21차 완료(D-119) |
| P8-T27 | nginx 앞단 셋 — `/api/v1/auth/` 본문 상한 · 느린 연결 · nginx 자체 오류의 problem+json | devops-engineer | 20차(완료) | 중간 | C-8 nginx 단독 | 마무리 풀스택 · ✅ 21차 완료(D-119 — 리뷰 3회) |

수정 라운드는 결함이 나오면 `P8-FIX-B<n>`(backend)·`P8-FIX-F<n>`(frontend)·`P8-FIX-D<n>`(devops)로 같은 11항목 형식의 카드를 만든다(원 작업자에게 되돌리는 것이 원칙 — §7).

### 5G.4 실행 카드 상세 (11항목 + 부가 항목)

**P8-T01 — 응답 압축·바이트 단위 응답 상한**
- 작업 ID: P8-T01
- 목표: ① HTTP 응답 압축 — 앱(`server.compression`)과 웹 컨테이너 nginx(P8-T14) 중 **한 곳만** 켠다(1단계 측정 뒤 Queen 결정). 대상은 `application/json`·`application/problem+json`, 첨부 바이너리(미리보기·다운로드)는 압축하지 않는다. ② **BREACH 검토**: 지금 CSRF 토큰은 마스킹하지 않는다(`BE/identity/infrastructure/security/HeaderOnlyCsrfTokenRequestHandler.java`) — 비밀과 공격자 입력이 한 응답에 실리는 경로(`GET /auth/csrf` 등)는 압축에서 빼거나 토큰을 마스킹하는지 판정하고 기록한다. ③ 바이트 단위 응답 상한 — 댓글 목록 최악 ≈ 20 MB(D-080), 보드 1.88 MB·타임라인 2.21 MB(개수 상한 안 — D-048 A-04) — 상한의 모양(개수 축소 vs 바이트 기준 잘라내기 + 표시)을 설계하고, 계약이 바뀌면 Queen 승인 단계로. ④ 호환성: Vite 프록시·E2E·업로드 진행률(요청 쪽)·`Content-Length` 의존 코드 확인.
- 선행: 없음(압축 위치는 P8-T14 와 조율).
- 담당: backend-engineer
- 수정 가능 파일: `RES/application.yml`(`server.compression` 절) · `BE/collaboration/application/CommentQueryService.java`·`CommentSettings.java`(바이트 상한을 채택할 때) · 새 실제 HTTP 테스트(`BT/` — 기존 `BT/security/RealHttpBrowser.java` 재사용 가능) · (승인 뒤) 계약의 해당 오퍼레이션 설명·스키마
- 수정 금지 파일: C-1 · `BE/attachment/**` main(압축 제외는 설정으로) · `WEB/**` · `BT/security/**` 의 기존 클래스 · `BT/performance/**`(T09)
- 입력: D-012·D-048 A-04·D-069(응답 상한 원칙)·D-072(응답 압축 Phase 8)·D-075·D-080 · security-review P6-S-04 · 계약 `listComments`·`listCommentReplies`·`getBoard`·`getTimeline` · testing-strategy §12 NFR-123
- 산출물: 압축 설정 + 전후 측정표(보드·타임라인·댓글 최악의 바이트·p95), BREACH 판정 기록, 바이트 상한 설계안(채택 시 구현·테스트), 호환성 확인 목록
- 테스트 명령: `cd apps/api && ./gradlew clean build`
- 완료 조건: 녹색 · `Content-Encoding: gzip` 단언(JSON)과 비압축 단언(첨부 바이너리·제외 경로) · 가드(압축 끄기·제외 빼기 → 빨강) · 계약을 바꿨다면 승인 기록과 드리프트 테스트 녹색
- 통합 방법: C-5
- 부가: 진행 메모 C-2 · 덩어리마다 커밋 C-3 · 위험 중간 · 병렬 가능(C-8 yml·계약 묶음 제외) · E2E 개발 중 불필요(게이트만 — C-6)
- 결과(D-106): ✅ 10차 완료 — main `6e670d0`·`31f9d53`. 압축은 앱 한 곳(json·problem+json, 2 KB 이상), csrf 응답(76 B)은 크기 규칙으로 비압축(제외 필터 없음 — 실제 HTTP 고정 테스트·가드 3), 대댓글 미리보기 바이트 예산 1 MiB(64 KiB~16 MiB), 계약은 설명만. 리뷰 APPROVE(R1~R9) — R1 압축 CPU 비용은 알고 받아들인 위험(main 재측정 최악 p50 20.4 → 276.4 ms), R2·R4~R7 → P8-FIX-B9. 게이트 8/8.

**P8-T02 — 쓰기·업로드 레이트 리밋 + 첨부 용량 할당량** ✅ 16차 완료(D-112)
- 작업 ID: P8-T02
- **확정(D-110 — D-093 최소안 + D-092 프로젝트 생성 리밋)**: 범위 = 댓글 작성·첨부 업로드(Task·댓글)·Task 생성·프로젝트 생성(Task 수정 등은 제한 안 함) · 사용자당 고정 창 — 댓글 분당 20·업로드 분당 10·Task 생성 분당 60·프로젝트 생성 시간당 20(설정값) · 첨부 용량 워크스페이스당 2 GiB(개인 포함, 사용자별 없음) · 오류 = 기존 429 `RATE_LIMITED` + `Retry-After`·422 `LIMIT_EXCEEDED` · 알림 묶기 없음. 프로젝트 생성 리밋 때문에 `BE/project/application/ProjectService.java`·`ProjectCreator.java` 의 생성 진입점은 수정 가능(P8-T03 을 닫았으므로 아래 수정 금지의 `BE/project/**` 에서 그 생성 경로만 뺀다) · `createProject` 계약에 429 추가(승인 순서)
- 목표: D-093 에서 정한 범위·값으로 D-031 의 인메모리 고정 창 레이트 리밋을 쓰기 경로(댓글 작성 — 스팸·알림 증폭, Task·댓글 첨부 업로드, 정한 범위의 일반 쓰기)로 넓힌다 — 429 `RATE_LIMITED` + `Retry-After`. 사용자·워크스페이스 첨부 용량 할당량(삭제되지 않은 첨부 바이트 합, 업로드 경쟁에서도 초과 불가 — 기존 개수 상한의 잠금 순서 재사용). 2단계: 프런트 안내(429·용량 초과 문구, 업로드 UI).
- 선행: P8-D02, 계약 변경 Queen 승인
- 담당: backend-engineer (2단계 frontend-engineer)
- 수정 가능 파일: `BE/identity/application/RateLimiter.java`·`RateLimitKey.java`·`RateLimitRules.java`(일반화 — 다른 모듈에서 쓰려고 위치를 옮겨야 하면 ArchUnit 규칙 확인 뒤 보고) · `BE/identity/infrastructure/config/IdentityProperties.java`(또는 새 설정 클래스) · `BE/collaboration/application/CommentService.java` · `BE/attachment/application/AttachmentService.java`·`AttachmentSettings.java`·`AttachmentErrors.java` · `BE/attachment/infrastructure/persistence/**`(사용량 조회) · `BE/shared/domain/ErrorCode.java`(새 코드가 필요할 때만 — 계약과 함께) · `RES/application.yml`(리밋·할당량 설정) · (사용량 표를 택하면) 새 마이그레이션(번호 Queen 배정) · 계약(승인 단계) · 해당 테스트 · (2단계) `WEB/src/i18n/{ko,en}/apiErrors.json`, `WEB/src/features/attachments/**`, `WEB/tests/features/attachments/**`
- 수정 금지 파일: C-1 · `BE/project/**`(T03) · `BT/security/**` 기존 클래스 · `WEB/e2e/**`(런처 변경은 보고 → qa)
- 입력: D-012·D-031·D-044·D-047(레이트 리밋 한도)·D-078·D-080·D-093 · ADR-005(다중 인스턴스 한계) · security-review P6-S-01 남은 경로·P6-3 관찰 6·P6-9.4 #3·#4 · testing-strategy §6.6(R)·§6.10(L) · 계약 README §16·§17
- 산출물: 리밋·할당량 구현, 경계·`Retry-After`·키 분리·사용자 간 격리 테스트, 동시 업로드 경쟁 테스트, 계약 갱신, R·L 매트릭스 행, 프런트 안내
- 테스트 명령: `cd apps/api && ./gradlew clean build` · (2단계) `cd apps/web && npm run lint && npm run typecheck && npm run test && npm run build`
- 완료 조건: 녹색 · 가드(리밋 끄기·할당량 판정 빼기 → 빨강) · 계약 드리프트 녹색 · E2E 런처의 상향 설정이 새 리밋에도 적용되는지 확인(필요하면 qa 에 보고)
- 통합 방법: C-5 (계약 → 백엔드 → 프런트 순)
- 부가: 진행 메모 C-2 · 덩어리마다 커밋 C-3 · 위험 높음 · 병렬: C-8 yml·계약 묶음 제외 · E2E 게이트만(새 리밋이 E2E 를 깨지 않는지 게이트에서 확인)
- 결과(D-112): ✅ 16차 완료 — main `0e3e6a7`..`e05b734`(5 커밋, fast-forward). 계약 다섯 쓰기 429 + 업로드 422 설명 · 사용자별 쓰기 한도 넷(댓글 20/분·첨부 올리기 10/분 공용·Task 생성 60/분·프로젝트 생성 20/시간 — 창이 차 있으면 일하기 전에 429, 세는 것은 커밋된 쓰기만, 업로드는 `TaskAttachments` 경유 — AR-07) · 워크스페이스 첨부 용량 2 GiB(422, 두 업로드의 첫 행 잠금 = 워크스페이스 행 — `ProjectAccessService.lockWorkspaceForUpdate` 경유, V10 없음 — 5천 행 1.979 ms·5만 행 18.967 ms) · 웹 업로드 422 문구. 리뷰 c1 architecture CONCERNS(R1 표 소유권·R2 한도 넘은 요청의 비용)를 Queen 이 돌려보내 cycle 2 → c2 APPROVE. 후속 → P8-FIX-B11.

**P8-T03 — P7-S-04 조치** ⛔ 닫음(D-092 — D-110)
- 작업 ID: P8-T03
- 목표: D-092 에서 고른 안을 구현한다. Option 1: 대시보드 범위를 SQL(반조인·서브쿼리 또는 project 소유 뷰)로 옮기고 일반 구성원의 `ACCESSIBLE` 비용을 줄인다(유효 역할 규칙은 계속 project 한 곳 — 방식은 solution-architect 검토·Queen 승인). Option 2: 프로젝트 생성 레이트 리밋 + 워크스페이스당 프로젝트 상한(P8-T02 의 리밋 기반 사용). 공통: P7-S-04 재현(`max_allowed_packet` 경계)을 뒤집는다.
- 선행: P8-D01 · Option 2 면 P8-T02 병합
- 담당: backend-engineer (Option 1 은 solution-architect 검토)
- 수정 가능 파일: (Option 1) `BE/project/application/ProjectScopeQueries.java` · `BE/project/infrastructure/persistence/JdbcProjectRepository.java`(`VIEWER_FROM`·`ACCESSIBLE`) · `BE/dashboard/application/DashboardQueryService.java` · `BE/task/application/TaskDashboardQueries.java` · `BE/task/infrastructure/persistence/JdbcTaskQueryRepository.java`(추가 메서드) · (뷰를 택하면) 새 마이그레이션 · `docs/architecture/architecture-overview.md` R2·ADR(승인 뒤) · 해당 테스트 / (Option 2) `BE/project/application/ProjectService.java`·`ProjectCreator.java`·`ProjectSettings.java` · `BE/shared/domain/ErrorCode.java`(필요 시) · `RES/application.yml`(T02 뒤) · 계약 `createProject`(승인 단계) · 해당 테스트
- 수정 금지 파일: C-1 · `BT/security/**` 기존 클래스(재검증은 T20) · `BT/performance/**`(T09) · `WEB/**`(Option 2 의 안내 문구는 2단계로 따로 배정)
- 입력: D-013·D-083·D-086·D-087·D-090·D-092 · security-review P7-3(P7-S-04)·P7-9 · architecture-overview R2 · testing-strategy TS-14·M-39·M-40·V-14·§12 접근 프로젝트 수 축
- 산출물: 구현 + 재현 테스트 뒤집기 + (Option 1) 실행 계획 가드 갱신·일반 구성원 비용 측정 자료(T09 2단계로)
- 테스트 명령: `cd apps/api && ./gradlew clean build` (+ T09 2단계의 `./gradlew perfTest`)
- 완료 조건: 녹색 · `BT/security/DashboardAccessSecurityTest.java`·`BT/performance/DashboardOracle.java` 녹색 · 가드(범위 조건 빼기 → 빨강, Option 2 는 상한 판정 빼기 → 빨강) · 계약 변경 시 승인 기록
- 통합 방법: C-5
- 부가: 진행 메모 C-2 · 덩어리마다 커밋 C-3 · 위험 높음(권한 판정) · 병렬: C-8(T08·계약) 제외 · E2E 게이트만
- 결과(D-110): ⛔ 닫음 — D-092 = Option 2 를 줄인 안: 프로젝트 생성 레이트 리밋은 P8-T02 에서, 워크스페이스당 상한과 Option 1 은 릴리스 한계(P8-T18). 위 목표·파일 목록은 다시 열 때를 위해 남긴다.

**P8-T04 — 운영 DB TLS**
- 작업 ID: P8-T04
- 목표: 운영 프로필 JDBC URL 에 `sslMode`(환경 변수, 운영 기본은 검증하는 모드) + 서버 인증서 지정 방법. 개발·테스트 프로필은 바뀌지 않는다. TLS 연결 검증(연결 뒤 세션의 TLS 상태 확인 — TLS 를 켠 MariaDB 컨테이너), 평문 서버·인증서 불일치 → 기동 실패(fail closed). 옵션 이름은 Connector/J 3.5.11 공식 문서로 확인한다(추측 금지 — D-002 원칙).
- 선행: 없음
- 담당: devops-engineer (backend-engineer 검토)
- 수정 가능 파일: `RES/application-prod.yml` · `deploy/env/taskflow.env.example` · 새 테스트(`BT/shared/infrastructure/persistence/` 아래 — 이름 작업자 확정) · `BT/support/MariaDbTestContainer.java`(TLS 컨테이너 추가가 꼭 필요할 때만 — 기존 싱글턴 동작 불변, 보고)
- 수정 금지 파일: C-1 · `RES/application.yml`(개발 기본값 불변) · `deploy/docker/mariadb/conf.d/taskflow.cnf`(compose·Testcontainers 공용 정본 — 바꿔야 하면 보고 → Queen 승인) · `docker-compose.yml`(T15)
- 입력: D-007a(시간대 URL 옵션 유지)·D-036·D-056·D-078·D-079(`allowLocalInfile=false` 유지) · security-review P6-S-03
- 산출물: prod URL TLS 설정·새 환경 변수·검증 테스트·문서 입력(진행 메모 → T17)
- 테스트 명령: `cd apps/api && ./gradlew clean build`
- 완료 조건: 녹색 · TLS 상태 단언 · 평문/불일치 거부 단언 · 개발 프로필 URL 불변 단언 · 가드(`sslMode` 빼기 → 빨강)
- 통합 방법: C-5
- 부가: 진행 메모 C-2 · 덩어리마다 커밋 C-3 · 위험 중간 · 병렬 가능(T05 와는 순차) · E2E 게이트만

**P8-T05 — 운영 로깅 정책·CR/LF 이스케이프**
- 작업 ID: P8-T05
- 목표: 운영 로그 형식(구조화 로그 — Boot 4.1 의 지원 형식을 문서로 확인), **CR/LF 로그 주입 방지**(P7-S-01 후속 — `%0A` 줄 위조 재현을 운영 형식에서 뒤집는다), 민감 정보 제외를 테스트로 증명(비밀번호·토큰·세션 ID·쿠키·재설정 링크·파일 내용 — D-033, 로그 캡처), 수준 정책(운영 INFO, D-080 고정 로거 유지), `traceId` 유지. 보존·회전·수집은 운영 문서(T17)로.
- 선행: P8-T04
- 담당: devops-engineer (+ backend-engineer)
- 수정 가능 파일: `RES/application-prod.yml` · `RES/application.yml` 의 `logging:` 절 · (필요하면) 새 `RES/logback-spring.xml` · `BE/shared/presentation/web/TraceIdFilter.java`(MDC 값 처리가 필요할 때) · `deploy/env/taskflow.env.example` · 새 테스트
- 수정 금지 파일: C-1 · `application.yml` 의 다른 절 · `BT/security/**` 기존 클래스 · `BE/shared/presentation/web/QueryDecodingFilter.java`(D-089 판정 불변)
- 입력: D-033·D-080(P6-S-05)·D-086·D-089(값 없는 INFO 한 줄) · security-review P7-S-01·P7-8(운영 로그 형식 UNVERIFIED)
- 산출물: 운영 로깅 설정, CR/LF 재현 뒤집기 테스트, 민감 정보 캡처 테스트, 정책 초안(→ T17)
- 테스트 명령: `cd apps/api && ./gradlew clean build`
- 완료 조건: 녹색 · 줄 위조 재현이 운영 형식에서 한 줄로 남음 · 민감 값 0 · 가드(이스케이프·마스킹 끄기 → 빨강)
- 통합 방법: C-5
- 부가: 진행 메모 C-2 · 덩어리마다 커밋 C-3 · 위험 중간 · 병렬: C-8 yml 묶음 제외 · E2E 게이트만

**P8-T06 — 세션 쿠키 심기(계정 혼동) 방어**
- 작업 ID: P8-T06
- 목표: D-012a 가 Phase 8 로 미룬 것 — 같은 사이트(형제 서브도메인·같은 호스트 다른 포트)가 다른 Path/Domain 으로 `TASKFLOW_SESSION`·`XSRF-TOKEN` 을 심을 때 중복 이름 감지·정리. 운영 쿠키 `__Host-` 접두사 검토(Secure·`Path=/`·Domain 없음 필요 — 개발 http 에서는 불가하므로 프로필별 이름이 되는지, 프런트·E2E·계약 `csrfHeader` 설명에 영향이 있는지 확인 → 영향이 있으면 보고하고 멈춘다).
- 선행: 없음
- 담당: backend-engineer
- 수정 가능 파일: `BE/identity/infrastructure/security/SessionCookieConfiguration.java`·`SecurityConfiguration.java`·`HeaderOnlyCsrfTokenRequestHandler.java` · 새 필터(`BE/identity/infrastructure/security/` 아래) · 새 보안 테스트(`BT/security/` 아래 — 기존 `SessionCookieNameIsolationTest.java` 는 확장만)
- 수정 금지 파일: C-1 · `RES/application-prod.yml`(쿠키 이름을 바꿔야 하면 보고 — T04·T05 와 순서 조정) · `WEB/**` · 계약
- 입력: D-012·D-012a·D-036 · ADR-005 §6 · security-review Phase 2(쿠키 심기 범위 밖 기록) · testing-strategy §6.4(C)·§6.5(S)
- 산출물: 방어 구현 + 실제 HTTP 부정 테스트(중복 쿠키 순서 바꾸기·다른 Path·다른 Domain)
- 테스트 명령: `cd apps/api && ./gradlew clean build`
- 완료 조건: 녹색 · 가드(감지 빼기 → 빨강) · 기존 CSRF·세션 테스트 녹색
- 통합 방법: C-5
- 부가: 진행 메모 C-2 · 덩어리마다 커밋 C-3 · 위험 높음(인증) · 병렬: C-8 T21 제외 · E2E 게이트만(로그인 흐름 회귀)
- 결과(D-099): ✅ 4차 완료 — main `b7b9432`·`1302297`. 중복 `TASKFLOW_SESSION`·`XSRF-TOKEN` → 값 모두 버림·보낸 세션 삭제(최대 8)·비정본 좌표 만료(이름당 12개·경로 128자·1,024 B). 리뷰 2회(cycle 1 R1 — 만료 머리 크기 무제한 → 바이트 상한). 차이: 단위 테스트 위치 `BT/identity/infrastructure/security/`(Queen 수락). **`__Host-` 는 영향이 있어 멈췄다 → D-100(사용자 결정)·P8-T26**.

**P8-T07 — 경로 세그먼트 인코딩 오류의 problem 형식**
- 작업 ID: P8-T07
- 목표: 경로의 `%2F`·`%00` 등에서 Tomcat 이 앱보다 먼저 내는 400 이 problem 형식이 아니다(security-review P6-3 관찰 3, D-089 남긴 것) → problem+json 400 `MALFORMED_REQUEST`(보안 헤더는 보안 체인과 같게, 쿠키 없음, 값·스택 로그 없음). `;`·`//`·`%2e%2e` 는 이미 Spring Security 방화벽이 problem 으로 낸다 — 그대로. 앞단 nginx 의 같은 입력 처리는 T14 에서 대조.
- 선행: 없음
- 담당: backend-engineer
- 수정 가능 파일: `BE/shared/presentation/rest/ProblemErrorController.java` · (필요하면) `BE/shared/infrastructure/config/` 아래 새 Tomcat 설정 클래스 · 새 실제 HTTP 테스트(`BT/security/` 아래 — `RealHttpBrowser.java` 재사용)
- 수정 금지 파일: C-1 · `RES/application.yml`(설정이 필요하면 보고 — C-8) · `BE/shared/presentation/web/QueryDecodingFilter.java`·`QueryStrings.java`(D-089 판정 불변) · `docs/api/README.md`(오류 형식 예외 문구는 제안만 — solution-architect·Queen 반영)
- 입력: D-010·D-049(`MALFORMED_REQUEST`)·D-086·D-089 · security-review P6-3 관찰 3·P7-9 · 계약 `ErrorCode`·`BadRequest`
- 산출물: problem 형식 400 + 실제 Tomcat 테스트(`%2F`·`%00`·잘못된 UTF-8 경로 등 — 본문·헤더·로그 단언)
- 테스트 명령: `cd apps/api && ./gradlew clean build`
- 완료 조건: 녹색 · 가드(설정 빼기 → 빨강) · `BT/security/MalformedQueryHttpSecurityTest.java`·`Phase7QueryDecodingHttpSecurityTest.java` 녹색
- 통합 방법: C-5
- 부가: 진행 메모 C-2 · 덩어리마다 커밋 C-3 · 위험 낮음 · 병렬 가능 · E2E 게이트만 · **1차 후보**

**P8-T08 — 백엔드 성능 정리**
- 작업 ID: P8-T08
- 목표: ① Q12 — 리스트 기본 정렬이 D-051 인덱스를 쓰지 않는다 → 계획 고정(D-084: 고정하면 20행·0.04 ms, D-069·D-071 방식). ② 마감 작업 고정 26문장 → 카테고리별 `(due_date, id)` 키셋(문장 ≈ 청크 + 2 — D-087), 만드는 알림 집합은 같다. ③ `getProjectDashboard` 가 `WorkflowQueryService.list` 안에서 상태별 수를 한 번 더 센다(D-090 — 대시보드는 그 값을 쓰지 않음) → 수 없이 상태만 읽는 공개 메서드 **추가**(기존 `list` 동작 불변).
- 선행: 없음 (T03 과 동시 불가 — C-8)
- 담당: backend-engineer
- 수정 가능 파일: `BE/task/infrastructure/persistence/JdbcTaskQueryRepository.java`·`TaskFilterSql.java` · `BE/task/application/TaskNotificationQueries.java` · `BE/notification/application/DueReminderService.java` · `BE/workflow/application/WorkflowQueryService.java`(추가 메서드만) · `BE/dashboard/application/DashboardQueryService.java` · 해당 테스트(단언 완화 금지)
- 수정 금지 파일: C-1 · `BT/performance/**`(T09) · `BT/security/**` · 마이그레이션(V10 은 T09 3단계)
- 입력: D-051·D-069·D-071·D-084(Q12)·D-087·D-090 · schema-specification §3 Q12 · ADR-012 §3.6
- 산출물: 세 정리 + 결과 동일성·문장 수 테스트 + EXPLAIN 기록(→ T09 2단계)
- 테스트 명령: `cd apps/api && ./gradlew clean build`
- 완료 조건: 녹색 · 마감 알림 집합 동일(기존 `DueReminderChunkingIntegrationTest` 등 녹색) · 문장 수 기록 · 가드(키셋 조건·`FORCE INDEX` 빼기 → 빨강)
- 통합 방법: C-5
- 부가: 진행 메모 C-2 · 덩어리마다 커밋 C-3 · 위험 중간 · 병렬: C-8 T03 제외 · E2E 게이트만

**P8-T09 — 성능 검증·V10 재검토**
- 작업 ID: P8-T09
- 목표: 1단계 — V10 덮는 인덱스 `(project_id, archived_at, status_category, due_date)` 의 **쓰기 비용**(대표 시드에서 Task 생성·수정·상태 변경·보관 연쇄의 p95·문장, 인덱스 있음/없음 — 측정용 DB 에서만, 마이그레이션 파일은 만들지 않음)과 읽기 이득(D-087 수치 재확인) → Queen 결정 자료. 2단계 — T01·T03·T08 병합 뒤 NFR-122·123 재측정, 압축 효과(바이트·p95), 접근 프로젝트 수 축, 마감 작업 문장 수. 3단계(채택 시만) — V10 마이그레이션 + 마이그레이션 테스트.
- 선행: 1단계 없음 · 2단계 T01·T03·T08 병합 · 3단계 Queen 승인
- 담당: database-engineer
- 수정 가능 파일: `BT/performance/**` · `database/seed/**`(필요할 때만) · testing-strategy §12 "Phase 8 실행 결과" 소절 · schema-specification §3 측정 기록 · (3단계) `RES/db/migration/V<n>__…sql`(새 — 번호 Queen 배정)·`BT/migration/**`
- 수정 금지 파일: C-1 · main 코드 전부(결함은 보고) · `BT/security/**` · `WEB/**` · 계약
- 입력: D-069·D-071·D-081·D-084·D-087·D-090 · testing-strategy §12 · schema-specification §3 Q12·Q13 · 기존 `BT/performance/*`(`RepresentativeScalePerformanceTest`·`QueryPlans`·`AccessAxisFixture`)
- 산출물: 측정표(load 함께)·V10 결정 자료·`build/reports/performance/*.md`
- 테스트 명령: `cd apps/api && ./gradlew clean build` · `./gradlew perfTest`
- 완료 조건: perfTest 녹색 · 판정 항목 p95 기록(미달은 결함) · 실행 계획 가드 유지
- 통합 방법: C-5 (판정 수치는 게이트에서 Queen 이 다시 잰다)
- 부가: 진행 메모 C-2 · 덩어리마다 커밋 C-3 · 위험 낮음(3단계 중간) · 병렬: 측정 창 단독(C-7) · E2E 없음
- 결과(D-099): ✅ **1단계** 4차 완료 — main `ba74a47`·`f3d3f65`(perfTest 19 → 21). **V10 채택 안 함(Queen) → 3단계 진행하지 않는다**(다시 볼 조건은 D-099). 토큰 상한 보존량 → P8-T21 ⑦. **2단계 입력**: 1단계 리뷰 R1(size 100 마지막 페이지의 명시적 Q12 고정 단언)·R2(V10 단계 데이터 원복을 finally 로 — 실패해도 측정 DB 가 바뀐 채 남지 않게)·R3(일반 로그 캡처를 요청 스레드로 거르기 — 백그라운드 SQL 로 흔들리면). **D-102**: 2단계는 토큰 상한 20,000·JSON 엄격 중복 검사·CORP 헤더(P8-T21) 반영 뒤 값으로 잰다 — `RepresentativeScalePerformanceTest` 의 토큰 보존 측정은 상한을 동적으로 읽어 두 열 모두 20,000 이 된다(표 해석 주의).
- 결과(D-113): ✅ **2단계** 17차 완료 — main `2ba9e57`·`6d14a1a`·`9e6e163`. perfTest 25(작업자 A·B 25/25), Queen 재측정 24/25 — NFR-122 p95 ≤ 24.5 ms·NFR-123 ≤ 40.1 ms(대표 규모), 실패 1 = 계획 가드가 **DEF-20261120-01**(프로젝트 대시보드 집계·목록 개수 문장이 통계에 따라 `tasks` 전체 훑기) 을 잡음 → **P8-FIX-B13**. 토큰 보존량 최악 3.29 MB/요청(D-102 의 1.68 MB 바로잡음 — 상한 20,000 유지, 사용자 결정). 1단계 리뷰 R1·R2·D-102 표. T23-G15 해소. **P8-T09 끝**(3단계 없음).

**P8-T10 — 보드 2,000 카드 렌더 (F-1)**
- 작업 ID: P8-T10
- 목표: 가설(카드마다 Mantine `Menu` 생성 — D-068)을 **먼저 측정으로 확인**한다(카드당 비용, 메뉴를 뺀 실험 빌드 비교). 맞으면 처음 열 때 메뉴를 만드는 방식으로 바꾸고, 틀리면 원인을 보고하고 Queen 결정을 받는다. 전후 비교는 `npm run e2e:render` 를 같은 조건(부하 기록)으로 각 2회 이상. 접근성·상호작용 보존(키보드로 메뉴 열기·화살표·Esc·초점 복귀, 상태 변경, 드래그, axe). 실제 수치를 기록한다.
- 선행: 없음 (E2E 슬롯)
- 담당: frontend-engineer
- 수정 가능 파일: `WEB/src/features/board/StatusMenu.tsx`·`BoardCard.tsx`·`BoardColumnSection.tsx`·`TaskBoard.tsx` · `WEB/tests/features/board/**`(새 RTL 포함)
- 수정 금지 파일: C-1 · `WEB/e2e/**`(`e2e/render/**` 는 읽기·실행만 — 측정 방법을 바꾸면 전후 비교가 깨진다) · `WEB/package.json`·lock(새 패키지 금지) · 계약 · `apps/api/**`
- 입력: D-067·D-068·D-085(F-1)·D-072 · testing-strategy §13.8.1(측정 방법·기준 수치 — 응답 뒤 1,276 ms·긴 작업 최대 921 ms·메뉴 열기 255 ms, load 8.8~11.3) · ADR-009
- 산출물: 가설 확인 기록, 구현, RTL, 전후 측정표
- 테스트 명령: `cd apps/web && npm run lint && npm run typecheck && npm run test && npm run build` · `cd apps/web && npm run e2e:render`(C-6 독점)
- 완료 조건: 4명령 녹색 · 전후 측정표 · 키보드·axe 보존(RTL + 렌더 상호작용) · 가드(카드마다 메뉴 생성으로 되돌리면 RTL 의 메뉴 DOM 수 단언 빨강)
- 통합 방법: C-5
- 부가: 진행 메모 C-2 · 덩어리마다 커밋 C-3 · 위험 중간 · 병렬 가능(다른 E2E 와는 불가) · **E2E 독점**

**P8-T11 — 프런트 정리**
- 작업 ID: P8-T11
- 목표: ① 쓰이지 않는 `WEB/src/components/PagePlaceholder.tsx`(현재 import 0 — 확인함)와 `WEB/src/i18n/{ko,en}/common.json` 의 `placeholder` 묶음 제거(D-082 — 다른 사용처 grep 확인, i18n 키 테스트 녹색). ② `WEB/src/lib/form-values.ts` 의 `isIsoDate` 가 0000~0999 년을 통과시킨다(D-089) → 앞단에서 거르기 — 사용처 `WEB/src/features/tasks/view-search.ts`(URL 검색 파라미터)·`WEB/src/features/custom-fields/values.ts`(필드 값)의 의미를 확인하고 서버 규칙(D-086: 0000~0999 → `OUT_OF_RANGE`)과 같은 안내로. ③ 첨부 파일명 말줄임이 확장자를 숨기지 않게(security-review P6-3 관찰 5 — `WEB/src/features/attachments/AttachmentListing.tsx`).
- 선행: 없음
- 담당: frontend-engineer
- 수정 가능 파일: `WEB/src/components/PagePlaceholder.tsx`(삭제) · `WEB/src/i18n/ko/common.json`·`WEB/src/i18n/en/common.json` · `WEB/src/lib/form-values.ts` · `WEB/src/features/tasks/view-search.ts`·`WEB/src/features/custom-fields/values.ts`(호출 쪽 조정이 필요할 때만) · `WEB/src/features/attachments/AttachmentListing.tsx` · `WEB/tests/features/tasks/schemas.test.ts`·`WEB/tests/features/attachments/**`·`WEB/tests/i18n/**`(단언 추가)
- 수정 금지 파일: C-1 · `WEB/src/features/board/**`(T10) · `WEB/e2e/**` · `WEB/package.json`·lock · 계약 · `apps/api/**`
- 입력: D-082·D-086·D-089 · security-review P6-3 관찰 5 · testing-strategy §10(i18n)
- 산출물: 정리 + RTL·단위 테스트
- 테스트 명령: `cd apps/web && npm run lint && npm run typecheck && npm run test && npm run build`
- 완료 조건: 4명령 녹색 · 0999 년 거부·1000 년 통과 경계 단언 · 확장자가 보이는 말줄임 단언 · 가드(경계 검사 빼기 → 빨강)
- 통합 방법: C-5
- 부가: 진행 메모 C-2 · 덩어리마다 커밋 C-3 · 위험 낮음 · 병렬 가능 · E2E 게이트만 · **1차 후보**

**P8-T12 — ko/en 전체 화면·오류/빈 상태 점검**
- 작업 ID: P8-T12
- 목표: testing-strategy §13.9 — 17개 화면 ko/en 점검표(NFR-064), 긴 영어 문구 360px(NFR-065), 뷰포트 스모크 1024×768·360×740 + 가로 스크롤 없음 + 터치 대상 44px(NFR-102~104), 키보드 흐름 K-1~K-8, 전 화면 axe critical·serious 0(D-045 P-11), 그리고 원본 §11 의 **오류·빈 상태 점검**(화면마다 로딩·빈·오류·권한 없음·없는 ID 상태). 결함은 DEF 로 기록 → P8-FIX-F<n>.
- 선행: P8-T10·T11 병합(가능하면 T02 2단계 UI 도) · P8-T13 1단계 뒤(같은 파일 — C-8)
- 담당: qa-engineer
- 수정 가능 파일: `WEB/e2e/**`(새 spec — 이름 작업자 확정, 기존 spec 은 단언 추가·태그만 — 완화 금지) · `WEB/playwright.config.ts`(뷰포트 프로젝트가 필요할 때) · `WEB/tests/**`(AC-243 태그 줄만 — D-103) · testing-strategy §11·§13.9 실행 결과·§16.3 태그 기록
- 수정 금지 파일: C-1 · `WEB/src/**`(결함은 보고 — 고치는 것은 FIX 카드) · `apps/api/**` · 계약 · `WEB/e2e/support/start-api.ts` 의 격리 동작(D-058)
- 입력: testing-strategy §5.3·§10·§11·§13.9 · requirements NFR-064·065·102~104 · D-045 P-11·D-043(i18n) · **D-101**: 불안정 1건 — 풀스택 E2E(빌드 산출물) 1회차에서 E2E-04 `checkScreen(page, 'remove member dialog')` 의 axe `color-contrast` 가 페이드 인 중인 색을 잼(`checkScreen` 이 `document.getAnimations()` 만 기다려 Mantine `Transition` 의 첫 프레임을 못 잡는다) — `WEB/e2e/support` 의 대기를 고친다(T13 과 순차·같은 qa 줄) · T23 §13.9.1 12행·T23-G04 — **P8-T13 ① 에서 고쳐 끝남(D-103)** · **D-103 (7차 리뷰)**: T13 R1 medium — `hangulInChrome` 이 배너·내비게이션·main 의 제목/버튼/라벨만 본다(Mantine Modal 포털·Alert/토스트 오류 문구·빈 상태 설명도 §10 I-8 의 화면 크롬 — 점검표의 오류·빈 상태 칸에서 함께 본다) · R2(AC-321 전환 직후 — 새로고침 전 전체 검사) · R4(AC-144 `completedAt` 절·AC-244 비구성원 프로젝트·404 절을 E2E 로 단언하면 태그) · R5(계정 시간대 ≠ 브라우저 시간대로 댓글 시각 확인) · R6(47 테스트 고부하 — E2E-02 `toHaveURL` 5 s 초과 1회, load 77) · R7(콘솔 휴리스틱 Chromium 기준) · FIX-B4 cycle 1 R7(AC-243 화면 절 '38%'·'—' — FE 테스트 태그, `WEB/tests/**` 태그 줄만 허용) · **TS-15 태그**(E2E-13 spec 에 `@TS-15` — Queen P-12 재집계(D-103)에서 TS 태그 없는 마지막 TS, 그 AC 넷은 이미 태그됨)
- 산출물: 점검표(화면 × 언어 × 상태), 새 spec, DEF 목록
- 테스트 명령: `cd apps/web && npm run e2e`(C-6) · 기준선 `npm run lint && npm run typecheck && npm run test && npm run build`
- 완료 조건: 점검표 전 칸 결과 · axe serious/critical 0(또는 DEF) · 단언 완화 0 · flaky 0
- 통합 방법: C-5
- 부가: 진행 메모 C-2 · 덩어리마다 커밋 C-3 · 위험 낮음 · 병렬: C-8 T13 제외 · **E2E 독점**
- 결과(D-104): ✅ 8차 완료 — main `dc0600a`·`bf6e650`·`e571e6f`·`c745b4e`·`195c5a2`·`a8752dd`. 새 spec `p8-screens`(20)·`p8-viewports`(16)·`p8-keyboard`(20)·`p8-wave7`(6) + `e2e/support/screens.ts`, E2E-13 한글 검사 확대·`@TS-15`, FE AC-243 제목. 전체 **109**(ko 54 + en 55 — 통과 101 + DEF 기대 실패 8). 점검표·DEF 표 = testing-strategy §11 "Phase 8 점검 결과". axe 결함은 `checkScreen` 원장, 동작 결함은 DEF 단언 바로 앞의 `test.fail()` — 고치면 빨강으로 알린다. **결함 6건 열림** → P8-FIX-F1(DEF-20261110-01·DEF-20261113-03·05)·P8-FIX-F2(DEF-20261113-01·02·04). 리뷰 2회(cycle 1 R1 medium — `test.fail()` 위치 → 재작업). 미검증: 200% 의 일부 화면·VoiceOver·영어 → 한국어 키보드 전환·Firefox/WebKit.

**P8-T13 — E2E-13 + 전체 흐름 ko·en + Firefox/WebKit**
- 작업 ID: P8-T13
- 목표: 1단계 — E2E-13 신규 `WEB/e2e/e2e-13-english-main-flow.spec.ts`(testing-strategy §5.4 그대로), `en` 프로젝트의 `grep: /@en\b/` 해제(모든 흐름을 두 언어로 — 한 언어를 전제한 단언은 언어별로 고치되 완화하지 않는다), E2E-12 en 확인, Firefox·WebKit 스모크 프로젝트(`firefox-smoke`·`webkit-smoke` — §13.9 명령). **브라우저 내려받기(`npx playwright install firefox webkit`)는 의존성 설치라 사용자 승인 뒤에만** — 승인이 없으면 "미검증"으로 기록. 2단계 — 게이트 직전 전체 재실행 기록(연속 2회 판정은 Queen).
- 선행: 없음 (2단계는 구현 카드 병합 뒤)
- 담당: qa-engineer
- 수정 가능 파일: `WEB/e2e/**`(`e2e/support/**` 는 격리 동작 불변) · `WEB/playwright.config.ts` · testing-strategy §5.3·§5.4·§13.9
- 수정 금지 파일: C-1 · `WEB/src/**`(결함 보고) · `apps/api/**` · 계약 · `.github/**`(CI 잡은 T16)
- 입력: testing-strategy §3.4·§5.3·§5.4(E2E-12·13)·§10 I-8·§13.9 · AC-321·AC-324·AC-341·AC-344 · D-047·D-058·D-085(E2E-05 시간 위험) · **D-101**: T23-G01(E2E-13·AC-321·324·327·328 태그)·G02(en 전체)·G03(Firefox·WebKit) · E2E-04 axe 불안정(T12 입력과 같은 원인 — 둘 중 먼저 잡는 카드가 고친다) · 풀스택 모드 `E2E_BASE_URL=http://localhost:8088`(§3.4.1)
- 산출물: E2E-13, 두 언어 전체 실행, 브라우저 스모크(또는 미검증 기록), teardown 증거
- 테스트 명령: `cd apps/web && npm run e2e` · `cd apps/web && npm run e2e -- --project=firefox-smoke --project=webkit-smoke`(C-6)
- 완료 조건: E2E-13 녹색 · en 전체 녹색(retries 0, flaky 0) · 가드(E2E-13 단언 하나 깨뜨려 빨강) · 실행 시간 기록(팩토리 게이트 명령 제한 900 s 대비)
- 통합 방법: C-5
- 부가: 진행 메모 C-2 · 덩어리마다 커밋 C-3 · 위험 중간(실행 시간 증가) · 병렬: C-8 T12 제외 · **E2E 독점**
- 결과(D-103): ✅ 7차 1단계 완료 — main `be6c5fc`·`41a053f`·`0c4ee69`·`863458f`·`b5912ff`. ① `checkScreen` 이 Mantine `Transition` 불투명 3 프레임까지 기다림(E2E-04 axe 불안정 해소) ② `en` grep 해제 — 흐름마다 계정 로케일·시간대·상태 이름을 실행 언어로 ③ E2E-13(en 전용, 가드 빨강→원복) ④ `firefox-smoke`·`webkit-smoke` 는 `E2E_CROSS_BROWSER=1` 일 때만 — **브라우저 내려받기 승인 없음 → 실행 미검증** ⑤ E2E-09 en axe 결함(마일스톤 버튼 접근 이름) → Queen 범위 확장으로 en 문구 두 값. 전체 47(ko 23 + en 24). 리뷰 R1·R2·R4~R7 → P8-T12 입력, R3 → Queen 문서 정리. **2단계(게이트 직전 재실행)와 Firefox·WebKit 실행은 남음.**

**P8-T14 — 컨테이너 이미지**
- 작업 ID: P8-T14
- 목표: `apps/api/Dockerfile`(새 — 멀티 스테이지: 래퍼 `./gradlew bootJar` → JRE 21 실행 이미지, 비루트 사용자, `/actuator/health` 헬스체크, `TASKFLOW_*` 환경 변수만 — 비밀을 이미지에 넣지 않음), `apps/web/Dockerfile`(새 — Node 24 `npm ci && npm run build` → nginx 로 `dist` 제공 + `/api` 를 api 로 프록시, 앱의 보안 헤더·`nosniff`·첨부 CSP 는 그대로 통과), `deploy/docker/web/` 아래 nginx 설정(새), `.dockerignore` 점검(`.env*`·`node_modules`·`build` 제외 확인). **기반 이미지 태그는 레지스트리에서 존재를 확인**하고(D-002 원칙) 가능하면 다이제스트로 고정한다. 검증: 빌드·기동·헬스·비루트·크기·`docker history` 에 비밀 없음, nginx 의 잘못된 퍼센트 인코딩·경로 `%2F` 처리(security-review P7-8 — T07 과 대조).
- 선행: 없음
- 담당: devops-engineer
- 수정 가능 파일: `apps/api/Dockerfile`(새) · `apps/web/Dockerfile`(새) · `deploy/docker/web/**`(새) · `.dockerignore`
- 수정 금지 파일: C-1 · `docker-compose.yml`(T15) · `.github/**`(T16) · `apps/*/src/**` · `RES/*.yml`(필요하면 보고) · `deploy/docker/mariadb/**`
- 입력: D-002·D-003(웹 8088)·D-036·D-037(루프백)·D-056 · 원본 §2 Deployment · security-review P6-3 관찰 3·P7-8
- 산출물: Dockerfile 2개 + nginx 설정 + 검증 기록(실행한 명령·결과만)
- 테스트 명령: 이미지 빌드 2개(`docker build -f apps/api/Dockerfile …`·`docker build -f apps/web/Dockerfile …` — 컨텍스트·태그는 작업자 확정·기록) · 기동·헬스 확인 · 기존 `cd apps/api && ./gradlew clean build`·FE 4종 영향 없음
- 완료 조건: 두 이미지 빌드·기동·헬스 UP · 비루트 · 비밀 없음 · 실행한 명령만 "검증됨"
- 통합 방법: C-5
- 부가: 진행 메모 C-2 · 덩어리마다 커밋 C-3 · 위험 중간 · 병렬 가능(Docker 빌드가 무거움 — C-7) · E2E 없음(풀스택 E2E 는 T15) · **1차 후보** · 기반 이미지 내려받기(외부 다운로드)를 포함한다

**P8-T15 — compose 풀스택 + 신규 설치·마이그레이션 검증**
- 작업 ID: P8-T15
- 목표: `docker-compose.yml` 에 `api`·`web` 서비스를 **프로필**로 추가(기본 `docker compose up` 은 지금처럼 DB·메일만 — 개발 흐름 불변), web 8088(D-003), 루프백 바인딩(D-037), 풀스택 전용 DB(개발 `taskflow`·E2E `taskflow_e2e` 와 분리 — 이름은 작업자 제안·Queen 승인). 빈 DB 신규 설치 → Flyway 전체 → 앱 기동(NFR-184), `E2E_BASE_URL=http://localhost:8088 npm run e2e`(testing-strategy §13.9) — `E2E_BASE_URL` 이면 globalSetup/Teardown 격리 확인이 건너뛰어지므로 개발 DB 오염 0 의 대체 증거를 설계한다.
- 선행: P8-T14
- 담당: devops-engineer (E2E 실행은 qa 와 합의)
- 수정 가능 파일: `docker-compose.yml` · `deploy/**`(`deploy/docker/mariadb/conf.d/taskflow.cnf` 의 기존 설정 제외) · testing-strategy §3.4 풀스택 소절
- 수정 금지 파일: C-1 · `deploy/docker/mariadb/conf.d/taskflow.cnf` 기존 설정(공용 정본 — 바꾸면 보고) · `WEB/e2e/**`(필요하면 보고 → T12·T13) · 개발 DB 볼륨 `taskflow-mariadb-data`(지우지 않는다)
- 입력: D-003·D-035·D-036·D-037·D-056·D-058 · testing-strategy §3.4·§8·§13.9 · NFR-184 · **4차 입력(D-099 — P8-T25)**: API 포트를 게시하지 않는다(게시 포트로 온 연결은 서브넷 안 게이트웨이 주소로 보인다) · web·api 네트워크 서브넷 고정 또는 nginx 고정 IP — `TASKFLOW_TRUSTED_PROXIES` 는 **nginx 의 /32 를 우선**(서브넷으로 잡으면 Docker Desktop·userland-proxy 에서 모든 클라이언트가 게이트웨이 한 버킷 — T25 리뷰 R4) · api 서비스에 `TASKFLOW_TRUSTED_PROXIES` 전달(api 이미지는 기본 prod — 없으면 기동하지 않는다) · 대상 호스트에서 실제 클라이언트 IP 가 nginx 에 닿는지 확인 · P8-S-02 slowloris·P8-S-06 nginx HTML 오류(D-098) · T06 의 응답 머리 상한 근거 = nginx `proxy_buffer_size` 기본 4k(바꾸면 T06 테스트 값과 대조)
- 산출물: compose 프로필, 신규 설치 기록, 풀스택 E2E 결과, 기본 compose 회귀 없음 확인
- 테스트 명령: 프로필 기동(`docker compose --profile <이름> up -d --wait` — 정확한 명령은 작업자 확정·기록) · 헬스 · `cd apps/web && E2E_BASE_URL=http://localhost:8088 npm run e2e`(C-6) · 정지 후 개발 DB·볼륨 그대로 확인
- 완료 조건: 신규 설치 녹색 · 풀스택 E2E 녹색 · 개발 DB 오염 0 증거 · 기본 compose 동작 불변
- 통합 방법: C-5
- 부가: 진행 메모 C-2 · 덩어리마다 커밋 C-3 · 위험 중간(개발 DB 볼륨 보호) · 병렬 가능 · **E2E 독점(풀스택)**
- 결과(D-101): ✅ 5차 완료 — main `3aede5a`·`0cc296a`·`77b6334`·`832bd2a`. 프로필 `fullstack`(전용 DB `taskflow_fullstack`·verify-full DB TLS·신뢰 프록시 nginx `172.30.0.10/32`·api 포트 비공개). 리뷰 2회(cycle 1 R1 — 익명 볼륨 잔여 → tmpfs + `rm -v`). Queen 이 main 에서 §3.4.1 명령을 글자 그대로 재실행(풀스택 E2E 30/30·가드 2). 풀스택 E2E 1회차의 E2E-04 axe 불안정 → P8-T12/T13.

**P8-T16 — CI 파이프라인 보강·검증**
- 작업 ID: P8-T16
- 목표: 1단계 — `.github/workflows/ci.yml` 에 Java 의존성 취약점 점검(지금 없음 — current-status 위험 표; 무료·무계정 도구, 도구·버전은 존재 확인 뒤 Queen 승인), 액션 메이저 버전 재확인(2026-10-25 고정). 2단계 — 이미지 빌드 잡(T14), (선택) Firefox·WebKit 스모크 잡(T13). 로컬 검증: actionlint(선례 `docker run rhysd/actionlint:<버전>` — 버전 확인) + CI 명령을 같은 순서로 로컬 실행. **GitHub 원격 실행은 push 가 필요해서 하지 않는다 → "미실행"으로 보고**.
- 선행: 1단계 없음 · 2단계 T13·T14
- 담당: devops-engineer
- 수정 가능 파일: `.github/workflows/ci.yml`
- 수정 금지 파일: C-1 · 그 밖의 모든 파일
- 입력: 원본 §13 · testing-strategy §13.10 · current-status 위험 표(Java 의존성 점검·CI 미실행) · D-001
- 산출물: 워크플로 변경, actionlint 결과, 잡별 로컬 실행 기록
- 테스트 명령: actionlint · 각 잡의 명령 로컬 실행(e2e 잡은 C-6)
- 완료 조건: actionlint 오류 0 · 로컬 실행 녹색 · 원격 "미실행" 명시
- 통합 방법: C-5
- 부가: 진행 메모 C-2 · 덩어리마다 커밋 C-3 · 위험 낮음 · 병렬 가능 · E2E: 2단계 로컬 e2e 잡 실행 시 독점
- 결과(D-104): ✅ 8차 1단계 완료 — main `db85adf`·`8ab2bcb`·`63c776b`. api 잡에 Java 의존성 점검 — OSV-Scanner v2.7.1(이미지 다이제스트 고정), 실행 때만 켜는 Gradle 잠금 init 스크립트(`build.gradle` 불변), 런타임(`runtimeClasspath`·`productionRuntimeClasspath`) CRITICAL·HIGH·UNKNOWN 이면 실패·전체는 경고·판정 불가(빈 출력·모양 다름·rc 1 인데 분류 0)도 실패, ID 단위 예외(`effectiveUntil`·`reason = "D-…"`). 액션 메이저 그대로. actionlint 0. **원격 실행 미실행.** 리뷰 2회(cycle 1 R1 medium fail-open → Queen 이 되돌림).
- 2단계 입력 추가(D-104): C2-R1(rc 0 + 취약점 없는 JSON 을 진짜 깨끗한 결과와 구분 — `--all-packages` 패키지 수 검사 또는 주석 정정) · C2-R2(목록 단계 실패 때 런타임 단계 주석) · C2-R4(`effectiveUntil` 상한) · C2-R5(러너 mawk 에서 awk 검사) · 첫 원격 실행 확인(익명 ghcr pull·api.osv.dev·amd64 이미지·bash 5.2 — R6) · commons-lang3 3.16.0(빌드 스크립트 클래스패스 MODERATE — 사용자 결정에 따라).
- 결과(D-114): ✅ 18차 2단계 완료 — main `84e0122`·`9b6bb34`. OSV 런타임 커버리지(`--all-packages` — 런타임 좌표가 모두 출력에 있어야 통과)·`list-complete` 표지·`effectiveUntil` 상한(오늘 + 1년)·mawk 호환(C2-R1·R2·R4·R5), 새 `image` 잡(api·web `docker build` — push 없음). actionlint 0. **원격 실행 미실행**(C2-R6 첫 실행 확인 항목 그대로). Firefox·WebKit 잡은 넣지 않음. 리뷰 APPROVE — low → P8-FIX-B14. **P8-T16 끝**.

**P8-T17 — 설치·운영·백업/복구 문서**
- 작업 ID: P8-T17
- 목표: 설치(요구 도구·compose 풀스택·환경 변수·첫 기동·신규 DB 설치와 마이그레이션 확인), 운영(기동·중지·헬스·로그 — T05 정책·DB TLS — T04·레이트 리밋 설정 — T02·첨부 저장소·마감 작업 스케줄·업그레이드 절차·알려진 한계), 백업/복구(MariaDB 덤프 — 도구·옵션은 실제 실행으로 확인, 첨부 저장소 디렉터리, 세션 표, 복구 절차 — **별도 DB 에 복구 리허설을 실제로 실행**하고 행 수·검사합 대조, 개발 DB 는 건드리지 않음). README 갱신(빠른 시작·문서 링크). 실행한 명령만 "검증됨".
- 선행: P8-T04·T05·T14·T15 (T02 설정 절은 나중에 보완)
- 담당: devops-engineer → Queen 검토
- 수정 가능 파일: `docs/operations/installation.md`(새) · `docs/operations/operations.md`(새) · `docs/operations/backup-recovery.md`(새) · `README.md`
- 수정 금지 파일: C-1 · 코드·설정 전부 · 개발 DB `taskflow` 의 데이터
- 입력: 원본 §11 Phase 8·§13·§14 · D-034(실행한 것만)·D-036·D-056 · T04·T05·T14·T15 진행 메모 · README 현재 절 · **D-099**: 신뢰 대역 `TASKFLOW_TRUSTED_PROXIES` 설명(nginx /32·API 포트 비공개, `forward-headers-strategy: none` 한 줄로는 밸브가 꺼지지 않는다 — T25 R3), 쿠키 심기 방어의 남은 위험(D-099 ①~④ — D-100 결과에 따라) · **D-101**: testing-strategy §3.4.1(풀스택 명령·정리 `rm -v`·`docker compose down` 금지·worktree 함정·DB TLS CA 생성과 다시 만들기), 운영 구성에서는 메일을 DB 와 다른 네트워크로(T15 리뷰 R5), Docker Desktop 의 클라이언트 IP 한계·Linux 호스트 확인 절차, nginx 자체 오류 HTML(P8-S-06), 운영 CA 교체 절차(옛+새 CA)는 미검증 — 문서에 "미검증" 으로
- 산출물: 문서 3개 + README + 복구 리허설 기록
- 테스트 명령: 문서의 명령을 그대로 실행(리허설 — 별도 DB)
- 완료 조건: 문서의 모든 명령에 실행 결과 · 미검증은 미검증으로 표시 · 복구 리허설 일치
- 통합 방법: C-5
- 부가: 진행 메모 C-2 · 덩어리마다 커밋 C-3 · 위험 낮음(리허설 중간) · 병렬 가능 · E2E 없음
- 결과(D-102): ✅ 6차 완료 — main `6b07158`..`8c48a31`(문서 3개 + README). 복구 리허설 2회 실제 실행(일회용 대상 + 서비스 복구 — 수·다이제스트·스키마·첨부 sha256 같음). 리뷰 3회(R1~R4 → R15 → APPROVE). 결정 대기로 남김: 로그·백업 보존 기간·백업 주기/보관 위치. 남은 다듬기 R20~R23 → P8-T18 입력.

**P8-T18 — 릴리스 체크리스트 + 미완성 기능·운영 한계**
- 작업 ID: P8-T18
- 목표: `docs/development/release-checklist.md`(새 — 원본 §14 필수 문서): 게이트 명령과 결과 칸, 신규 설치·마이그레이션, 보안(CRITICAL/HIGH 0·미해결 목록), 의존성 점검, 문서, **미완성 기능·운영상 한계**(원본 §11 통과 기준 — 예: 인메모리 레이트 리밋·`@Scheduled` 의 단일 인스턴스 가정(ADR-005·D-032), P2 로 남긴 것, CI 원격 미실행, 운영 SMTP 자격 증명 없음, OpenAPI `info.license` 미결정, 실제 화면 낭독기 미검증 등 — current-status·decision-log 에서 모아 출처를 단다), 태그 절차(태그·push 는 사람).
- 선행: P8-T17 (최종본은 게이트 직전)
- 담당: devops-engineer 초안 → Queen 확정
- 수정 가능 파일: `docs/development/release-checklist.md`(새)
- 수정 금지 파일: C-1 · 그 밖의 모든 파일
- 입력: 원본 §11·§14 · current-status(미해결 위험·외부 승인 필요 작업) · decision-log · security-review 남은 위험 절 · **D-102**: P8-T17 리뷰 R20(백업 사본 블록의 완료 확인)·R21(원본/사본 삭제 시점 문구)·R22(멈춘 DB 를 다시 띄우기 전 볼륨 사본)·R23(블록 통째 붙여넣기 주의) — `docs/operations/backup-recovery.md` 를 고치려면 이 카드의 수정 가능 파일에 더한다(Queen) · 운영 한계 목록 재료: D-099 ①~④(쿠키 심기 남은 위험)·Docker Desktop 클라이언트 IP 한계·nginx 자체 오류 HTML(P8-S-06)·단일 인스턴스 메모리 레이트 리밋·prod 로그 첫 줄(FIX-B5 ⑦ 전까지)
- 산출물: 체크리스트(항목마다 근거 링크)
- 테스트 명령: 없음(문서 — 항목의 명령은 T24 게이트에서 실행)
- 완료 조건: 모든 한계에 출처 · 실행하지 않은 것을 통과로 적지 않음
- 통합 방법: C-5
- 부가: 진행 메모 C-2 · 덩어리마다 커밋 C-3 · 위험 낮음 · 병렬 가능 · E2E 없음
- 결과(D-107): ✅ 11차 초안 — main `744bb34`·`7899039`·`3247374`(fast-forward). `docs/development/release-checklist.md` 초안(게이트 명령 G1~G17 — 결과·일시·증거 칸 비움, 신규 설치 C1~C6, 보안 S1~S2·남은 위험 표, 의존성 E1~E4, 원본 §14 문서 27개 — 모두 있음, 미완성 기능·운영 한계 L1~L28 과 출처, 태그 절차 — 태그·push 는 사람) + `backup-recovery.md` R20~R23·operations §10 문장. 리뷰 cycle 1 APPROVE 였으나 Queen 이 되돌림(AC2 — L2 의 출처 없는 "dedupe 로 안전"·L17 의 출처 번호) → cycle 2 APPROVE(low 2·info 2 — 문구 셋은 11차 문서 정리에서 고침, R4 운영 항목은 최종본에서). 최종본은 P8-T24 직전.
- 결과(D-115): ✅ 19차 최종본 — main `c353043`·`e1461a2`·`ef1a0e7`(fast-forward). 리허설 발견 F-1~F-15 고침, L1~L33 대조(지운 행 없음) + 출처 있는 L34~L40, 최근 기록 D-114, 결과 칸 비움(P8-T24 가 채운다). 같은 카드에서 릴리스 점검 스킬(18차 T19 c3 R1·R3, 명령 글자 같게)·testing-strategy §3.4.1 한 줄(R4). 리뷰 APPROVE — low R1·R2·info R3 은 Queen 이 D-115 문서 정리에서 고침, L41(바깥 헬스 경로 — 사용자). **P8-T18 끝**.

**P8-T19 — 스킬 `taskflow-release-check`**
- 작업 ID: P8-T19
- 목표: `.claude/skills/taskflow-release-check/SKILL.md`(새 — 원본 §15 Skills, 소유권 지도 `.claude/**`): 릴리스 체크리스트를 표준 순서로 실행·보고. `taskflow-test` 와 겹치지 않게 릴리스 전용 항목(신규 설치·compose 풀스택·이미지·의존성 점검·문서·한계·태그 준비 — 태그·push 는 사람)만. 존재하는 명령만 호출한다.
- 선행: P8-T18
- 담당: Queen 소유(작성은 developer 에 위임, 검토·확정은 Queen)
- 수정 가능 파일: `.claude/skills/taskflow-release-check/SKILL.md`(새)
- 수정 금지 파일: C-1(이 파일 제외) · 다른 스킬
- 입력: `.claude/skills/taskflow-test/SKILL.md`·`taskflow-plan/SKILL.md`(형식) · release-checklist(T18)
- 산출물: SKILL.md + 리허설 1회 기록
- 테스트 명령: 스킬 절차를 한 번 그대로 따라 실행(리허설 — E2E 가 들면 C-6)
- 완료 조건: 절차의 모든 명령이 존재하고 실행됨 · 결과 형식이 체크리스트와 일치
- 통합 방법: C-5
- 부가: 진행 메모 C-2 · 덩어리마다 커밋 C-3 · 위험 낮음 · 병렬 가능 · E2E: 리허설 시 독점
- 결과(D-114): ✅ 18차 완료 — main `a40eaff`·`9193b3a`·`be8b4bc`·`3ea4954`. 스킬 208줄 — 체크리스트 (b)~(h), 풀스택 단계는 main checkout·사용자 승인·§3.4.1 대체 증거(팩토리 `db_digest.py`)·새 익명 볼륨 0, E1 = ci.yml 실패 정책 2. 리허설(worktree 에서 안전한 단계) 통과. 풀스택 C1·C2·C5·G13 은 **P8-T24 때**(사용자 결정 2026-11-21). 체크리스트 문제 F-1~F-15 → P8-T18 최종본. 리뷰 c1 → Queen 되돌림 → c2 → c3 APPROVE.

**P8-T20 — 전체 보안 검토**
- 작업 ID: P8-T20
- 목표: 1단계(다른 카드와 병렬) — Phase 2~7 보안 테스트의 회귀·가드 기록 확인, 미뤄진 항목 판정: 응답 시간 존재 오라클(P3-S-02·D-059·D-063 — 조인 1회로 합칠지), JSON 요청 본문 크기 상한(Phase 3 남은 위험), 이미지 디코드 폭탄(U-11 UNVERIFIED), slowloris·스레드 고갈(앞단 없이 미측정 — T14 nginx 와 함께), JSON 중복 키(P6-9.4 #2), `Cross-Origin-Resource-Policy`(P6-3 관찰 9), 의존성(OSV 재조회 — Maven 좌표만 보낸다(P6 선례), `npm audit` — 개발 의존성 moderate, D-063), 다중 인스턴스 가정(S-03·D-053 — 릴리스 한계로). 2단계(구현 병합 뒤) — Phase 8 변경의 반증 검토: 리밋·할당량 우회(T02), 압축 BREACH(T01), DB TLS 강제(T04), 로그 주입·민감 정보(T05), 쿠키 심기(T06), 경로 오류 형식(T07), P7-S-04 조치(T03 — 권한 매트릭스 재실행), 컨테이너(비루트·비밀·노출 포트)·compose(루프백)·CI 권한(`permissions`·`persist-credentials`).
- 선행: 1단계 없음 · 2단계 T01~T07·T14~T16 병합
- 담당: security-reviewer (팩토리 `developer` 에이전트에 역할 부여 — 테스트를 쓰므로)
- 수정 가능 파일: `BT/security/**`(새 클래스) · `docs/development/security-review.md` 의 Phase 8 절
- 수정 금지 파일: C-1 · main 코드 전부(결함은 보고 → P8-FIX-B<n>) · 기존 보안 테스트의 단언 완화
- 입력: security-review 전부(특히 각 Phase 의 "검증하지 못한 범위·남은 위험") · testing-strategy §6 · `.claude/skills/taskflow-security-review/SKILL.md` · D-012a·D-053·D-059·D-063·D-078·D-080·D-086·D-089 · **D-101**(2단계): T23-G12(보안 테스트 21 클래스의 가드 기록 대응 — §13.9.1 16행 목록)·G13(U-11 브라우저 쪽 디코드 폭탄 — E2E 슬롯)·G07(Phase 8 변경 반증) · 풀스택에서의 실제 클라이언트 IP(Linux 호스트)
- 산출물: Phase 8 절(가설별 판정·결함 표·가드 기록·의존성), 새 부정 테스트
- 테스트 명령: `cd apps/api && ./gradlew clean build` · `cd apps/web && npm audit --omit=dev` · OSV 조회(기록)
- 완료 조건: CRITICAL/HIGH 0(또는 수정 카드로) · 새 보안 테스트마다 가드 깨뜨려 보기 · T21 범위 판정
- 통합 방법: C-5
- 부가: 진행 메모 C-2 · 덩어리마다 커밋 C-3 · 위험 중간 · 병렬 가능 · E2E 없음(필요하면 Queen 이 슬롯 배정)
- 결과(D-113): ✅ **2단계** 17차 완료 — main `a3119ec`·`01a2fcd`·`9968dd1`·`0b3cee8`. `security-review.md` "Phase 8 (P8-T20) — 2단계"(P8-10~P8-21): 영역 (a)~(k)+h5·h6, CRITICAL·HIGH·MEDIUM 0, 새 결함 P8-S-07 LOW(로그인 없는 multipart 해석 — GET·OPTIONS·ERROR 디스패치 포함) → **P8-FIX-B12**, G12 해소(21 클래스 가드 기록), U-11 브라우저 쪽 UNVERIFIED(Queen — 안전 장치에 막혀 시험 입력을 만들지 않음), 의존성 운영 0. 리뷰 c1·c2 REQUEST_CHANGES → c3 APPROVE. **P8-T20 끝**.

**P8-T21 — 보안 강화 후보**
- 작업 ID: P8-T21
- 목표: 보안 검토가 Phase 8 후보로 남긴 강화 — ① JSON 요청 본문 크기 상한(서버 차원 상한 없음), ② `Cross-Origin-Resource-Policy: same-origin`, ③ Jackson 중복 키 엄격 판정(D-063 엄격 JSON 계열), ④ identity 의 "오늘" 계산이 `users.findById` 로 `password_hash` 포함 행 전체를 읽음(Phase 3 관찰). **범위는 P8-T20 1단계 판정으로 확정** — 채택된 것만 한다. **확정(D-098)**: ① → P8-FIX-B3 로 끝남 · ② 채택 · ③ 채택(기존 `Phase6CommentInputSecurityTest#observationDuplicateJsonKeysTakeTheLastValue` 도 뒤집는다) · ④ 채택 안 함 · **⑤ 추가 — 방화벽·ERROR 디스패치 400 에 보안 헤더(P8-S-05 — `ContainerPathRejectionHttpSecurityTest`·`MalformedQueryHttpSecurityTest`·`Phase8HttpEdgeSecurityTest` 의 헤더 비교를 함께 바꾼다)** · ⑥ 후보 — `server.tomcat.max-http-form-post-size` 낮추기(C-8 yml) · **⑦ 후보(D-099 — P8-T09 1단계 측정)** — JSON 토큰 상한 `maxTokenCount` 100,000 → 20,000(Queen 제안: 요청 하나가 붙잡는 힙 최대 8.43 → 1.68 MB, 계약의 가장 큰 정상 요청 약 6천 토큰의 3배 이상 — 정할 때 운영 JVM 힙·요청 스레드 수와 대조, 가장 큰 정상 요청 통과 단언 유지) · **⑧ (D-101 — P8-FIX-B2 ⑨ 를 옮김)** `JsonBodyReadLimitsHttpSecurityTest` 문서 초과 경우 (a) 의 할당 증거가 수정 전후를 가르게(FIX-B3 R2).
- 선행: P8-T20 1단계 · P8-T06(같은 파일)
- 담당: backend-engineer
- 수정 가능 파일: `BE/identity/infrastructure/security/SecurityConfiguration.java`(헤더) · `BE/shared/presentation/web/JsonInputConfiguration.java`(중복 키·본문 상한) · `RES/application.yml`(본문 상한을 설정으로 할 때 — C-8) · identity 의 사용자 조회 경로(`BE/identity/application/UserQueryService.java`·`BE/identity/infrastructure/persistence/JdbcUserRepository.java` — 범위 확정 때 재확인) · 해당 테스트
- 수정 금지 파일: C-1 · 계약(오류 형식이 바뀌면 보고) · `WEB/**`
- 입력: security-review Phase 3 남은 위험·P6-3 관찰 9·P6-9.4 #2 · D-063·D-012 · current-status Phase 3 관찰
- 산출물: 채택 항목 구현 + 부정 테스트
- 테스트 명령: `cd apps/api && ./gradlew clean build`
- 완료 조건: 녹색 · 항목마다 가드 · 계약·프런트 영향 없음 확인(있으면 보고)
- 통합 방법: C-5
- 부가: 진행 메모 C-2 · 덩어리마다 커밋 C-3 · 위험 중간(전역 JSON 설정) · 병렬: C-8 yml·T06 제외 · E2E 게이트만
- 결과(D-102): ✅ 6차 완료 — main `426e6fa`·`2191f1e`·`65c3b59`. ②⑤ `securityHeaderWriters()` 한 목록 + ERROR 디스패치도 거치는 `HeaderWriterFilter` 하위 클래스 · ③ 공용 `JsonFactory` 의 엄격 중복 검사 · ⑦ 20,000(가장 큰 정상 요청 6,009 토큰) · ⑥ 8KB · ⑧ 증거. 차이(Queen 수락): `Phase8DeferredItemsSecurityTest` p8s03·p8s04 도 뒤집음. 리뷰 R1 medium(`QueryDecodingFilter` 이른 400 에 CORP 없음 — 카드 밖)·R2~R4 → **P8-FIX-B5**.

**P8-T22 — 고아 첨부 파일 청소 (P2)**
- 작업 ID: P8-T22
- 목표: D-076·D-078·D-079 의 고아 파일(커밋 직후 지우기 전 종료·지우기 실패·이동 ↔ 커밋 사이 종료)과 오래된 `.staging` 임시 파일을 정리하는 작업. **안전장치 필수**: 유예 시간(최근 파일 제외 — 진행 중 업로드와의 경쟁), 드라이런 모드, 실행당 삭제 수 상한, 저장소 루트 밖 경로 거부, 로그는 저장 키만(파일명 없음). 스케줄은 `BE/attachment/infrastructure/scheduling/`(AR-16a·b), 설정 스위치(테스트·E2E 에서 끔 — D-074 방식, E2E 런처 반영은 qa 에 보고).
- 선행: 없음
- 담당: backend-engineer
- 수정 가능 파일: `BE/attachment/infrastructure/storage/**` · `BE/attachment/infrastructure/scheduling/**`(새) · `BE/attachment/application/**`(정리 서비스 — 새 파일 우선) · `RES/application.yml`(스위치 — C-8) · 해당 테스트
- 수정 금지 파일: C-1 · 다른 모듈 · `WEB/e2e/**`(런처 변경은 보고) · 계약
- 입력: D-025·D-032·D-074·D-076·D-078·D-079 · ADR-008 · security-review P6-9.8·P6-9.9 · ArchUnit AR-16a·b
- 산출물: 정리 작업 + 테스트(살아 있는 파일 보존·유예 안 파일 보존·고아 삭제·드라이런·상한·경로 거부)
- 테스트 명령: `cd apps/api && ./gradlew clean build`
- 완료 조건: 녹색 · 가드(유예 검사 빼기·행 존재 검사 빼기 → 빨강) · 기본값 꺼짐 또는 드라이런(채택 값은 Queen 승인)
- 통합 방법: C-5
- 부가: 진행 메모 C-2 · 덩어리마다 커밋 C-3 · **위험 높음(파일 삭제)** · 병렬: C-8 yml 제외 · E2E 게이트만
- 결과(D-105): ✅ 9차 완료 — main `947a471`·`3b43c20`·`535a814`. 기본 꺼짐(`TASKFLOW_ATTACHMENT_ORPHANCLEANUP_ENABLED`)·켜도 드라이런·유예 `PT24H`(≥ PT1H)·실행당 500(≥ 1)·cron `0 30 3 * * *` **UTC**(= KST 12:30 — Queen 결정: UTC 유지, 한국 새벽은 `0 30 18 * * *`), 잘못된 값은 꺼져 있어도 기동 거부. 고아 = 활성 행이 없는(행 없음·소프트 삭제만) 키 꼴 파일 + 오래된 `.staging` 임시 파일, 링크를 따라가지 않고 지우기 직전 재확인, 로그는 키·수만, 자기 `@EnableScheduling`(조건부), 단일 인스턴스 전제. 새 포트 `StorageInventory`·`ActiveStorageKeys`(≤ 500 키 묶음 조회). **Queen 범위 확장**: `BE/attachment/infrastructure/{config,persistence}/**`. 백엔드 +28. 게이트 1회차 실패는 카드 밖 DEF-20261114-01(→ FIX-F2 ④) — cycle 2 는 코드 변경 없음. 리뷰 R1(빈 DB 대량 삭제 브레이크)·R3·R4·R7 → P8-FIX-B8. 운영 절차 operations §7.

**P8-T23 — 추적성·오류 코드 커버리지·TS 완결 점검**
- 작업 ID: P8-T23
- 목표: testing-strategy §13.9 의 판정 재료 — TS-01~15 전부 구현 확인(TS-15 는 E2E-13 과 함께), §6 매트릭스·§6.10 상한 행 전부, 남은 `❓Q-nn`(§16.1) 해소 여부, 오류 코드 커버리지 P-21(계약 `ErrorCode` 전부 관측 — 부록 A 대조), 추적성 P-12(모든 TS·E2E ID 와 AC 에 태그된 테스트 1개 이상·최신 실행 결과), 불안정 테스트 격리 목록 비어 있음, 보안 테스트의 가드 기록. 빈칸은 결함 또는 카드로 보고(쓰는 것은 해당 카드).
- 선행: 없음 (최종 대조는 게이트 직전 다시)
- 담당: qa-engineer
- 수정 가능 파일: testing-strategy §13.9 판정 표·§16·부록 A 기록
- 수정 금지 파일: C-1 · 테스트 코드·main 코드 전부(빠진 테스트는 보고)
- 입력: testing-strategy 전부 · acceptance-criteria · 계약 `ErrorCode` · 백엔드 테스트 결과 XML(`apps/api/build/test-results/test/*.xml` — 실행한 빌드의 것)
- 산출물: 추적성 표·오류 코드 표·빈칸 목록
- 테스트 명령: `cd apps/api && ./gradlew clean build`(대조할 결과 생성) · 읽기·대조
- 완료 조건: 표 완성 · 빈칸은 전부 보고됨
- 통합 방법: C-5
- 부가: 진행 메모 C-2 · 덩어리마다 커밋 C-3 · 위험 낮음 · 병렬 가능 · E2E 없음
- 결과(D-101): ✅ 5차 완료 — main `c2e4b3e`·`7fc1f25`·`3f5d6ac`(testing-strategy §13.9.1·§16·부록 A). 빈칸 T23-G01~G17 → 담당 카드(테스트 위생 G08·G10·G11·G14 → **P8-FIX-B4**, G09·G17 은 Queen 이 고침). P8-T24 직전에 같은 표로 다시 대조한다.

**P8-T24 — 전체 회귀·Phase 8 게이트 (Queen)**
- 작업 ID: P8-T24
- 목표: 다른 작업자가 없을 때 아래 게이트를 Queen 이 다시 실행해 판정 → `current-status.md` "Phase 8 게이트" 표, decision-log, README·CLAUDE.md 수, release-checklist 결과 칸, 로컬 커밋(사람 승인).
- 선행: 모든 카드(결정 대기 카드는 결정 결과에 따라 완료 또는 "연기 — 한계로 기록")
- 담당: Queen
- 수정 가능 파일: `docs/development/{current-status,decision-log,implementation-plan}.md` · `CLAUDE.md` · `README.md`(수치) · `docs/development/release-checklist.md`(결과 칸)
- 수정 금지 파일: C-1 의 코드·설정 영역
- 입력: 이 절 전부 · 원본 §11 Phase 8 · testing-strategy §13.9 · **testing-strategy §13.9.1 판정 표·빈칸 T23-G01~G17(D-101) 을 게이트 직전에 다시 대조**
- 산출물: 게이트 표·결정·커밋
- 테스트 명령: `cd apps/api && ./gradlew clean build` · `./gradlew perfTest` · `cd apps/web && npm run lint && npm run typecheck && npm run test && npm run build` · `npm run e2e` **연속 2회** · `npm run e2e:preview` · `npm run e2e -- --project=firefox-smoke --project=webkit-smoke` · 풀스택 `E2E_BASE_URL=http://localhost:8088 npm run e2e` · 신규 DB 설치 → 마이그레이션 → E2E · 이미지 빌드·기동 · CI 명령 로컬 실행 · 의존성 점검
- 완료 조건: 원본 §11 Phase 8 통과 기준 전부 + 아래 게이트 목록 · 실패는 원인·재현·조치 기록
- 통합 방법: main 로컬 커밋(사람 승인) — push 없음
- 부가: 위험 — · 병렬: 단독 · **E2E 독점**
- 결과(D-116): ✅ 20차 통과 — Queen, main 체크아웃 `060b805`, 2026-11-21 21:16~22:47(다른 TaskFlow 작업자 없음). 체크리스트 결과 칸: (b) 통과 13·기록만 2·미실행 2(G10·G15) · (c) 통과 5·미검증 1(C6) · (d) 통과 2 · (e) 통과 2·기록만 1·미실행 1(E4) · (f) 31/31 · (g) L1~L41. 판정 표 `current-status.md` "Phase 8 게이트". S2 빈 기록 2 를 Queen 가드로 채움. P8-T13 2단계는 연기(한계 L14). 커밋 = 이 기록(사람 승인).

**P8-FIX-B1 — `Accept-Language` 로캘 10개 초과 → 모든 엔드포인트 비로그인 500** (1차 P8-T07 cycle-2 리뷰 N2 — 기존 결함, MEDIUM · D-095)
- 작업 ID: P8-FIX-B1
- 목표: Tomcat 11.0.27 은 `Accept-Language` 가 10개를 넘으면(`maxLocaleCount`) 첫 `getLocale()` 에서 `IllegalArgumentException` 을 던진다 — `RequestContextFilter` 가 REQUEST 디스패치에서 부르므로 공개 `GET /api/v1/auth/csrf`·비로그인/로그인 `/auth/me`·방화벽 `//`·없는 경로까지 500 `INTERNAL_ERROR` + ERROR 스택 2건(P7-S-01 부류 — 비로그인 500·로그 증폭). 해결: 모든 요청에서 `RequestContextFilter` 전에 `Accept-Language` 를 지우는 엔진/호스트 수준 처리(ADR-007 50행 — API 는 이 헤더로 응답을 바꾸지 않고 main 코드에 로캘 사용처 0 — Queen 확인), `maxLocaleCount` 올리기는 해결이 아니다. P8-T07 의 `RejectedPathErrorPageValve.normalise()` 와의 관계(중복 제거 또는 유지)를 정리한다. `WebFilterConfiguration.java` 의 "ERROR·ASYNC 디스패치는 같은 쿼리를 이미 통과했다" 주석을 밸브 경로 예외까지 정정한다(P8-T07 리뷰 I3 a).
- 선행: 없음(P8-T07 병합 완료 `906db1a`)
- 담당: backend-engineer
- 수정 가능 파일: `BE/shared/infrastructure/config/` 아래 새 클래스 또는 `RejectedPathErrorPageConfiguration.java` 확장 · `BE/shared/presentation/web/WebFilterConfiguration.java`(주석, 필요하면 등록) · 새 보안 테스트 `BT/security/` 아래
- 수정 금지 파일: C-1 · `RES/application.yml`(설정이 필요하면 보고 — C-8) · `RejectedPathErrorPageValve` 의 기존 동작 회귀(`ContainerPathRejectionHttpSecurityTest` 그대로 녹색)
- 입력: ADR-007 · D-089·D-095 · security-review P7-S-01 · `JF/runtime/reports/T-20261107-223603-8b0e/artifacts/review-c2-074242-6ca2.json`(N2 재현)
- 산출물: 구현 + 실제 HTTP 부정 테스트(공개·비로그인·로그인·방화벽·없는 경로·컨테이너 경로 × 로캘 11개·200개·헤더 여러 개 → 원래 응답 또는 해당 problem, WARN/ERROR·스택 0) + 대조(로캘 3개 정상)
- 테스트 명령: `cd apps/api && ./gradlew clean build`
- 완료 조건: 녹색 · 로캘 초과 요청에서 500 0건 · 가드(처리 빼기 → 빨강) · 정상 요청 불변
- 통합 방법: C-5
- 부가: 진행 메모 C-2 · 덩어리마다 커밋 C-3 · 위험 중간(모든 요청에 걸림) · 병렬 가능(C-8 yml 묶음 밖) · E2E 게이트만

**P8-T25 — 프록시 뒤 클라이언트 IP(`forward-headers`)와 레이트 리밋 키** (1차 P8-T14 planner R1·리뷰 R1 — D-095)
- 작업 ID: P8-T25
- 목표: nginx(P8-T14) 뒤에서는 `getRemoteAddr()` 가 nginx 컨테이너 IP 라 IP 기준 레이트 리밋(D-031 — `login-ip`·`register-ip`·`reset-ip`)을 모든 사용자가 함께 쓴다(`RequestOrigins.java` 주석의 "Phase 8 배포 설계"). 운영 프로필에 `server.forward-headers-strategy=native` + Tomcat `RemoteIpValve` 신뢰 대역(compose 네트워크 — 설정값)을 두고, 신뢰 대역 밖에서 온 `X-Forwarded-For`·`Forwarded` 는 무시됨을 테스트로 증명한다(ADR-005 §3.6 R-04 — 위조로 리밋 무력화 금지). nginx 는 `X-Forwarded-For $remote_addr` 덮어쓰기를 유지하고 `Forwarded`·`X-Forwarded-Host`·`X-Forwarded-Port`·`X-Forwarded-Prefix`·`X-Real-IP` 를 빈 값으로 보낸다(P8-T14 리뷰 R1). `framework` 전략은 쓰지 않는다(클라이언트 `Forwarded` 위조 경로).
- 선행: P8-T14 병합(완료) · P8-T04·P8-T05 와 순차(`application-prod.yml` — C-8) · **P8-T15 풀스택 E2E 전**
- 담당: backend-engineer (+ devops-engineer — nginx.conf)
- 수정 가능 파일: `RES/application-prod.yml` · `deploy/docker/web/nginx.conf` · `deploy/env/taskflow.env.example`(신뢰 대역 변수) · `BE/shared/presentation/web/RequestOrigins.java`(주석) · 새 보안 테스트 `BT/security/` 아래
- 수정 금지 파일: C-1 · `RES/application.yml`(개발 직접 접속 동작 불변) · `docker-compose.yml`(T15)
- 입력: D-012·D-031·D-047·D-095 · ADR-005 · testing-strategy §6.6(R-04) · P8-T14 planner/리뷰 산출물(`JF/runtime/reports/T-20261107-223603-39c5/artifacts/`)
- 산출물: 설정 + 테스트(신뢰 프록시 경유 XFF 반영, 직접 접속·신뢰 밖 XFF·`Forwarded` 무시, 리밋 키가 실제 클라이언트별로 분리) + nginx 헤더 정리
- 테스트 명령: `cd apps/api && ./gradlew clean build` · nginx 설정은 `docker run --rm --entrypoint nginx taskflow-web:<태그> -t` 류로 문법 확인(명령은 작업자 확정)
- 완료 조건: 녹색 · 위조 테스트 빨강/녹색 가드 · nginx 문법 통과
- 통합 방법: C-5
- 부가: 진행 메모 C-2 · 덩어리마다 커밋 C-3 · 위험 높음(레이트 리밋 우회면) · 병렬: C-8 prod yml 묶음 제외 · E2E 게이트만
- 결과(D-099): ✅ 4차 완료 — main `054f51c`·`46b2974`. 신뢰 대역 = 기본값 없는 prod 필수 변수 `TASKFLOW_TRUSTED_PROXIES`(Queen 1안 — 1차 BLOCKED 뒤 `ProductionDatabaseTlsSupport` 한 줄 범위 확장). 후속: 값 검사(CIDR·/0 거부) → P8-FIX-B2 ⑩, 주석 → ⑪, 배포 입력 → P8-T15.

**P8-FIX-B2 — 2차 리뷰 후속: 테스트 위생 + prod `sslMode` 허용 값(D-097)** (2차 P8-T04 리뷰 M1·M2·L1·L3, P8-FIX-B1 리뷰 R1 — D-096)
- 작업 ID: P8-FIX-B2
- 목표: ① `TestCertificateAuthority.keytool` 의 60초 타임아웃이 듣게 한다 — 지금은 `readAllBytes()` 가 `waitFor(60 s)` 보다 먼저라 keytool 이 멈추면 Gradle 이 끝없이 기다린다(stdin 을 닫거나 `/dev/null` 로, 출력은 파일·다른 스레드로, 시간 초과면 `destroyForcibly`) ② `ProductionDatabaseUrl` 의 쓰이지 않는 `withoutOptions`·`withHost` 를 지우거나 쓴다 ③ 두 TLS 통합 테스트 클래스 주석에 testing-strategy E-1/E-7 예외(공용 싱글턴을 쓰지 않는 이유·컨텍스트를 직접 만드는 이유)를 적는다 ④ `RejectedPathErrorPageValve.normalise()` 의 `Accept-Language` 제거 줄을 단독으로 지키는 단위 테스트(엔진 밸브 없이 — 로캘 11개·두 줄 → 다음 밸브가 헤더를 보지 않고 `getLocale()` 이 던지지 않는다) ⑤ **D-097 이 A 또는 C 일 때만**: `ProductionSettingsInitializer` 가 prod 의 `TASKFLOW_DB_SSL_MODE` 를 검증 모드(`verify-full`·`verify-ca` 와 같은 의미의 별칭)만 받고 나머지(별칭 포함 — `REQUIRED`=trust, `false`·`0`·`DISABLED`=disable, `allow`)는 변수 이름을 대고 기동 거부(C 면 결정된 탈출구 변수까지). D-097 이 B 면 ⑤ 대신 env 예시에 별칭과 의미를 적는다. ⑥~⑨ (3차 리뷰 후속 — D-098): ⑥ prod 프로필 컨텍스트를 띄우는 테스트의 로깅 보호(`LoggingSystem=none`·`BootLogging` 복원)를 공용 테스트 지원 한 곳으로(T05 R1) ⑦ `ProductionLoggingIntegrationTest` 의 정적 초기화 → `@BeforeAll`(T05 R4) ⑧ `DefaultLoggingIntegrationTest#sensitiveValuesNeverReachTheDefaultLog` 에 출력이 비지 않았다는 전제(T05 R5) ⑨ `JsonBodyReadLimitsHttpSecurityTest` 문서 초과 경우 (a) 의 할당 증거가 수정 전후를 가르게(FIX-B3 R2) — **D-101: P8-T21 ⑧ 로 옮김**(⑦ 토큰 상한이 같은 테스트 파일을 바꾼다 — 6차 병렬 충돌 방지). ⑩~⑪ (4차 리뷰 후속 — D-099): ⑩ **D-097 과 무관하게** `ProductionSettingsInitializer` 가 `TASKFLOW_TRUSTED_PROXIES` 의 항목마다 `/` 가 있는지(없으면 Tomcat 이 정규식으로 받는다)와 접두사 길이 0(`0.0.0.0/0`·`::/0`)을 거부 — `.*`·`0.0.0.0/0`·`::/0` 부정 테스트(T25 R1) ⑪ 주석 어긋남 고치기 — `BE/identity/application/RateLimitKey.java`·`BE/shared/application/RequestOrigin.java`("소켓 피어" → "컨테이너가 정한 클라이언트 IP — prod 는 신뢰 프록시의 XFF") · `apps/api/Dockerfile` 머리의 prod 필수 변수 목록에 `TASKFLOW_TRUSTED_PROXIES`(T25 R2 — 주석만).
- 선행: 없음(①~④) · ⑤ 는 D-097 = A(D-110 — `verify-full`·`verify-ca` 와 그 별칭만 받고 나머지는 변수 이름을 대고 기동 거부)
- 담당: backend-engineer
- 수정 가능 파일: `BT/shared/infrastructure/persistence/{TestCertificateAuthority,ProductionDatabaseUrl,ProductionDatabaseTlsSupport,ProductionDatabaseTlsIntegrationTest,ProductionDatabaseTlsPlaintextServerIntegrationTest}.java` · `BT/security/RejectedPathErrorPageValveTest.java`(또는 같은 패키지의 새 테스트) · `BT/shared/infrastructure/logging/**`(⑥~⑧) · `BT/security/JsonBodyReadLimitsHttpSecurityTest.java`(⑨) · ⑤·⑩ 의 `BE/shared/infrastructure/config/ProductionSettingsInitializer.java`·그 테스트·`deploy/env/taskflow.env.example` · ⑪ 의 `BE/identity/application/RateLimitKey.java`·`BE/shared/application/RequestOrigin.java`·`apps/api/Dockerfile`(주석만)
- 수정 금지 파일: C-1 · `RES/application-prod.yml`(C-8 — T05·T25) · `RejectedPathErrorPageValve`·`AcceptLanguageRemovalValve` 의 동작
- 입력: D-096·D-097 · `JF/runtime/reports/T-20261108-082433-2d57/artifacts/review-c1-*.json`(M1·M2·L1·L3) · `JF/runtime/reports/T-20261108-082433-a3ab/artifacts/review-c1-*.json`(R1)
- 산출물: 테스트 정리 + (⑤) 검사·부정 테스트(거부 값마다) + 가드(검사 빼기 → 빨강, `normalise()` 줄 빼기 → 새 테스트 빨강)
- 테스트 명령: `cd apps/api && ./gradlew clean build`
- 완료 조건: 녹색 · 가드 · 공용 싱글턴·prod yml 불변
- 통합 방법: C-5
- 부가: 진행 메모 C-2 · 덩어리마다 커밋 C-3 · 위험 낮음(⑤ 는 중간 — 운영 기동 조건) · 병렬 가능(C-8 prod yml 밖) · E2E 게이트만
- 결과(D-102): ✅ 6차에 ①~④·⑥~⑧·⑩·⑪ 완료 — main `b7167f9`·`fe92aff`·`c3e77b2`·`a332584`(⑨ 는 T21 ⑧ 로 옮겨 끝남). **⑤ 만 남음 — D-097 = A(D-110), 16차 예정**. 리뷰 R1·R3·R5·R6 → P8-FIX-B5.
- 추가(D-111 — 15차 P8-T26 리뷰): ⑫ (R3 low — 확인 안 됨) 서블릿 `server.servlet.context-parameters.*` 가 prod yml 보다 앞서고 초기화기 뒤에 채워져 쿠키 이름 고정을 비켜갈 수 있는지 prod 부팅 테스트로 확인 — 확인되면 소비자(`csrfTokenRepository`·`cookieSerializer`) 쪽에서도 막거나 ADR-005 에 남은 위험으로 ⑬ (R4 low) `ProductionSettingsInitializerTest` 의 "Boot 가 묶는다" 전제 검사에 `environment.getProperty`(`@Value` 소비자 경로)도 ⑭ (R6 info) CSRF 속성 이름 상수 두 곳(`SecurityConfiguration`·`ProductionSettingsInitializer`)이 같다는 검사 — 수정 가능 파일에 `BE/shared/infrastructure/config/ProductionSettingsInitializer.java`·그 테스트(⑤ 와 같은 파일)
- 결과(D-112): ✅ 16차에 ⑤·⑫~⑭ 완료 — main `846d1a3`·`f397c7b`·`afc2416`. ⑤ prod 는 `TASKFLOW_DB_SSL_MODE` 를 검증 모드(드라이버 별칭 포함)로만 받는다 · ⑫ 서블릿 컨텍스트 매개변수의 쿠키 이름 고정 우회(실행으로 확인) → 쿠키 빈이 prod 에서 재검사 · ⑬·⑭ · 부록 A1 도우미 둘. `spring.datasource.url` 덮어쓰기는 남은 위험 D-112(Queen (b) — 사용자 "그대로 둠"). 리뷰 APPROVE — low → P8-FIX-B11. **P8-FIX-B2 끝**.

**P8-FIX-B3 — JSON 요청 본문 상한 없음 → 비로그인 메모리 고갈(OOM)·프로세스 종료** (3차 P8-T20 1단계 P8-S-01 — HIGH, CONFIRMED)
- 작업 ID: P8-FIX-B3
- 목표: 서버가 JSON 요청 본문을 크기 제한 없이 끝까지 만든다 — Jackson 3.1.7 기본값(`StreamReadConstraints.DEFAULT_MAX_STRING_LEN = 100000000`, `DEFAULT_MAX_DOC_LEN = -1`, `DEFAULT_MAX_TOKEN_COUNT = -1` — Queen javap 확인), `JsonInputConfiguration` 에 읽기 제약 없음, 비-multipart 본문 상한 없음(Tomcat `maxPostSize` 는 폼만), Bean Validation 길이 검사는 문자열을 다 만든 뒤. 측정(P8-T20): 비로그인 `POST /api/v1/auth/login` 16 MiB 본문 8개 동시 → 512 MiB 테스트 힙에서 `OutOfMemoryError`, 8,388,664 B 본문 하나가 요청 스레드에 160,009,736 B(19.1배) 할당 후 400. 운영 이미지는 `-XX:+ExitOnOutOfMemoryError`(apps/api/Dockerfile) → 단일 인스턴스(D-053) API 종료. nginx 의 `client_max_body_size 21m` 은 `/api/` 전체라 막지 못한다. 해결: ① `JsonInputConfiguration` 의 JSON 팩토리에 `StreamReadConstraints` — 문서 길이(바이트)·문자열 길이(문자)·토큰 수(필요하면)·중첩 깊이 상한. 값은 계약에서 도출한다(가장 긴 문자열 필드 `maxLength: 20000`, 가장 큰 배열 `maxItems: 1000` — 정상 최대 요청이 여유 있게 통과하고 공격 본문은 상한에서 읽기를 멈춘다) — 값과 근거를 보고 ② 상한을 넘으면 **계약에 이미 있는 400 `MALFORMED_REQUEST`**(`RequestErrors.fromUnreadableBody` — `StreamConstraintsException` 은 `DatabindException` 이 아니라 기본 분기 — Queen 확인), 로그에 값·스택 없음. 413 을 JSON 오퍼레이션에 더하는 계약 변경은 하지 않는다 ③ nginx: `/api/` 기본 `client_max_body_size 1m`(정상 최대 JSON 의 여유 — 값 근거 보고), 업로드 두 경로(`POST /api/v1/tasks/{id}/attachments`·`/api/v1/comments/{id}/attachments`)만 21m 유지(같은 프록시 설정).
- 선행: 없음 (P8-T20 1단계와 동시 — P8-S-01 회귀 테스트는 이 카드가 맡는다. T20 의 `Phase8DeferredItemsSecurityTest` 는 건드리지 않는다)
- 담당: backend-engineer (+ devops-engineer — nginx.conf)
- 수정 가능 파일: `BE/shared/presentation/web/JsonInputConfiguration.java` · (분류를 명시해야 하면) `BE/shared/presentation/rest/RequestErrors.java` · `deploy/docker/web/nginx.conf` · 새 테스트 `BT/security/` 아래(새 클래스)·`BT/shared/presentation/web/` 아래
- 수정 금지 파일: C-1 · `RES/application.yml`·`RES/application-prod.yml`(C-8 — P8-T05 진행 중) · 계약 · `BT/security/**` 기존 클래스(T20 의 새 파일 포함) · `apps/api/Dockerfile`
- 입력: P8-T20 진행 메모(`JF/runtime/reports/T-20261108-103657-f179/progress.md` — P8-S-01 측정) · 스크래치 프로브 `scratchpad/p8/t20-probes/ScratchP8T20BodyProbeTest.java`·`probe-body-oom.log` · D-049(`MALFORMED_REQUEST`)·D-053·D-063·D-080(P6-S-06 — 같은 클래스의 서로게이트 검사) · 계약 `maxLength`·`maxItems`
- 산출물: 구현 + 실제 HTTP 부정 테스트(비로그인 로그인·가입·재설정 요청/확정과 로그인 후 쓰기 JSON 1개 이상 × 상한 초과 문서·상한 초과 문자열 1개·깊은 중첩 → 400 `MALFORMED_REQUEST`, 요청 스레드 할당이 상한 근처에서 멈춤(할당 측정 — T20 테스트 방식), 로그 WARN/ERROR·값 0) + 대조(계약 최대 크기의 정상 요청 — 20,000자 필드·1,000 항목 배열 — 는 그대로 성공) + 동시 요청 측정(스크래치 프로브를 고친 뒤 다시 돌려 OOM 없음·heap 최고값 기록 — 저장소에 넣을지는 작업자 판단, 무거우면 스크래치 기록만) + nginx 문법 확인(`docker run --rm --entrypoint nginx <P8-T14 web 이미지> -t` 류 — E2E 포트 금지)
- 테스트 명령: `cd apps/api && ./gradlew clean build`
- 완료 조건: 녹색 · 수정 전 기준에서 새 회귀 테스트 빨강 기록 · 가드(제약 빼기 → 빨강) · 정상 최대 요청 통과 · 기존 보안·검증 테스트 단언 불변
- 통합 방법: C-5
- 부가: 진행 메모 C-2 · 덩어리마다 커밋 C-3 · 위험 중간(모든 JSON 요청) · 병렬: C-8 yml 밖 · E2E 게이트만
- 결과(D-098): ✅ 3차 완료 — main `7f726ca`·`1751b3b`·`4eded07`. 차이: nginx `/api/` 는 1m 이 아니라 **2m**(카드의 가장 큰 요청 가정이 사용자 정의 필드 50개를 빠뜨림 — Queen 정정), 상한 = 문서 2 MiB·문자열 65,536·깊이 32·토큰 100,000.

**P8-T26— 운영 쿠키 `__Host-` 접두사** ✅ 15차 완료(D-111) (4차 P8-T06 리뷰 R2·R8 — D-099)
- 작업 ID: P8-T26
- 목표: D-100 이 A 일 때만 — prod 프로필의 세션·CSRF 쿠키 이름을 `__Host-` 접두사로(개발·테스트 이름 불변 — 프로필별), `DuplicateCookieFilter` 가 프로필의 실제 이름을 쓰는지 확인, 프런트가 CSRF 쿠키 이름을 하드코딩하지 않게(또는 두 이름을 안다), 계약·README 설명 갱신(승인 순서), 실제 HTTP 테스트(prod 이름 + `Secure`·`Path=/`·Domain 없음 단언, 형제 도메인 모양의 `__Host-` 쿠키는 브라우저가 거부한다는 전제는 문서로), T06 선택 테스트 R4(a) ERROR 디스패치·R4(c) 빈/따옴표 중복 값.
- 선행: D-100 = A · P8-T06(완료) · P8-T21 과 순차(`SecurityConfiguration` — C-8)
- 담당: backend-engineer (+ frontend-engineer — `csrf.ts`)
- 수정 가능 파일: `RES/application-prod.yml`(쿠키 이름 — C-8) · `BE/identity/infrastructure/security/{SecurityConfiguration,SessionCookieConfiguration,DuplicateCookieFilter}.java` · `WEB/src/api/csrf.ts`·`WEB/tests/api/client.test.ts`·`WEB/tests/support/fake-api.ts` · 계약 `securitySchemes`·`csrfHeader` 설명(Queen 승인 뒤) · `docs/api/README.md`(쿠키 이름 줄) · `deploy/env/taskflow.env.example` · 해당 테스트
- 수정 금지 파일: C-1 · 다른 계약 부분 · `RES/application.yml`(개발 이름 불변)
- 입력: D-012·D-012a·D-099·D-100 · T06 진행 메모 §5(영향 조사)·리뷰 R2·R8(`JF/runtime/reports/T-20261108-161533-bb24/`)
- 산출물: 프로필별 쿠키 이름 + 테스트 + 문서
- 테스트 명령: `cd apps/api && ./gradlew clean build` · `cd apps/web && npm run lint && npm run typecheck && npm run test && npm run build`
- 완료 조건: 녹색 · prod 이름·속성 단언 · 개발 이름 불변 · 전체 E2E unexpected 0·flaky 0 · 가드(prod 이름 되돌리기 → 빨강)
- 통합 방법: C-5
- 부가: 진행 메모 C-2 · 덩어리마다 커밋 C-3 · 위험 높음(인증 — 배포 때 전체 로그아웃) · 병렬: C-8 prod yml·`SecurityConfiguration` 묶음 제외 · E2E 게이트
- 결과(D-111): ✅ 15차 완료 — main `f271bb4`..`6758598`(4 커밋, fast-forward). 운영 세션·CSRF 쿠키 `__Host-TASKFLOW_SESSION`·`__Host-XSRF-TOKEN`(CSRF 이름은 설정 속성 `taskflow.security.csrf-cookie-name` — 기본 `XSRF-TOKEN`), 운영 고정(이름·`Secure` 를 덮으면 `ProductionSettingsInitializer` 가 기동 거부 — Queen 범위 추가), 웹 CSRF 읽기가 `GET /auth/csrf` 응답으로 이름을 배움(`upload.ts` 포함), E2E smoke·E2E-01 이 실행 모드마다 이름 하나, 계약은 두 설명만. 백엔드 2333·FE 950·E2E 133. Chromium 156 이 `http://localhost` 의 `__Host-` 쿠키를 받음(탐침 실행) · Queen 풀스택 확인(prod 프로필·nginx 8088 — 응답의 `__Host-XSRF-TOKEN; Path=/; Secure; SameSite=Lax`, 실제 브라우저 smoke·E2E-01 운영 모드 10 통과). 리뷰 APPROVE(low 5·info 1) → 후속 P8-FIX-B10·P8-FIX-B2 ⑫~⑭.

**P8-FIX-B4 — 테스트 위생: P-21 보고 사각·추적성 태그** (5차 P8-T23 빈칸 T23-G08·G10·G11·G14 — D-101)
- 작업 ID: P8-FIX-B4
- 목표: ① `support.api.Client.performOutsideContract` 경로의 problem 응답도 `code` 를 `ObservedErrorCodes` 에 남긴다(계약에 오퍼레이션이 없어도 problem 형식은 계약 `Problem` 으로 검증할 수 있다 — 방법은 작업자 확정) → 보고서 미관측 `METHOD_NOT_ALLOWED` 0 ② 보고서 경로를 테스트 태스크별로(`test` ↔ `perfTest` 가 같은 파일을 덮어쓰지 않게) ③ TS-02·TS-03·TS-06 을 덮는 기존 메서드 8개(T23 §16.3 기록)에 `@Tag("TS-0n")` 만 더한다 ④ AC 태그: 이름이 나오는 AC-144·AC-232·AC-049·AC-051·AC-244 는 해당 테스트에 `@Tag("AC-nnn")`, 이름도 없는 AC-243·AC-346·AC-245 는 단언을 열어 덮는 테스트가 있으면 태그·없으면 테스트 추가 ⑤ V-10 — 수신 `traceparent` 가 응답 `traceId` 에 쓰이지 않음(서버 생성)을 단언하는 테스트.
- 선행: 없음 (P8-T23 완료)
- 담당: backend-engineer (+ qa 검토)
- 수정 가능 파일: `BT/support/api/Client.java` · `BT/support/contract/{ObservedErrorCodes,ContractValidator}.java` · ③④ 의 기존 테스트 클래스(태그 줄만 — 단언·이름 불변) · 새 테스트(⑤, ④ 에서 덮는 테스트가 없을 때) · `WEB/tests/**`(④ 의 FE 테스트 태그 — P-12 규칙이 FE 에도 있으면) · testing-strategy 부록 A 기록(보고서가 54/54 가 된 실행 기록)
- 수정 금지 파일: C-1 · main 코드 전부 · 계약 · 기존 단언(완화 금지)
- 입력: D-101 · testing-strategy §4(태그 규칙)·§7·§13.9.1(T23 판정 표·빈칸 목록)·§16.3(P-12 표)·부록 A(2026-11-08 기록) · `JF/runtime/reports/T-20261108-205807-de9c/out/`(p12·p21·matrix — 추출 결과)
- 산출물: 보고서 54/54 + 태그 + 테스트
- 테스트 명령: `cd apps/api && ./gradlew clean build` → `build/reports/contract/observed-error-codes*.txt` 의 미관측 0
- 완료 조건: 녹색 · 미관측 0 · TS 태그 없는 TS 는 TS-15(E2E-13 — P8-T13) 하나 · 가드(① 기록 줄 빼기 → 보고서에 `METHOD_NOT_ALLOWED` 다시 미관측)
- 통합 방법: C-5
- 부가: 진행 메모 C-2 · 덩어리마다 커밋 C-3 · 위험 낮음(테스트만) · 병렬 가능 · E2E 게이트만
- 결과(D-103): ✅ 7차 완료 — main `b28d7c3`·`f30fda8`·`a26e2ed`·`a202524`·`b4a49e6`·`56af7ee`·`b87b1a2`. ① 계약 밖 요청의 problem 도 `Problem` 스키마·코드→HTTP 표로 검증한 뒤 기록 → P-21 **54/54** ② `test`·`perfTest` 보고서 분리 ③ TS-02·03·06 태그 + AC 태그, 수용 기준 테스트 `DashboardAcceptanceIntegrationTest`·`TaskArchiveAcceptanceIntegrationTest`(AC-049 여섯 요청) ④ V-10. 리뷰 2회 — cycle 1 R1 high(옛 version 보관 테스트 없음 — AC-346) → 새 테스트·가드 → cycle 2 APPROVE. 남은 C2-R1·C2-R2 → P8-FIX-B6, AC-243 화면 절 → P8-T12.

**P8-FIX-B5 — 6차 리뷰 후속: 이른 400 의 CORP·신뢰 대역 값 검사 보강·prod 로그 첫 줄** (6차 P8-T21 리뷰 R1~R4 · P8-FIX-B2 리뷰 R1·R3·R5·R6 · P8-T17 관찰 — D-102)
- 작업 ID: P8-FIX-B5
- 목표: ① `QueryDecodingFilter` 의 이른 400(쿼리 해석 실패)이 보안 체인과 같은 헤더(CORP 포함)를 내게 — 자체 writer 사본 대신 `SecurityConfiguration.securityHeaderWriters()`(또는 공용 보유자) 재사용, `MalformedQueryHttpSecurityTest.SECURITY_HEADERS` 에 CORP 추가(T21 R1·R2 — Javadoc "하나뿐인 정본" 바로잡기) ② `application.yml` 폼 상한 주석을 좁힌다 — multipart 의 파일 아닌 파트 8KB 초과는 본문을 다 읽은 뒤 413 `PAYLOAD_TOO_LARGE`(바이트코드 추론 → 테스트로 고정) ③ chunked 폼 POST 상한 초과 테스트(응답 코드 확인·고정 — T21 R4) ④ `TASKFLOW_TRUSTED_PROXIES` 검사: `.` 으로 시작하는 IPv6 꼴 항목이 이름 해석기에 닿지 않게(첫 글자 = 16진 숫자 또는 `:`), `..:/8`·`.1::1/128` 거부 목록에(FIX-B2 R1) · 실제 속성 `server.tomcat.remoteip.internal-proxies` 도 같은 검사(R3) ⑤ prod 프로필 테스트가 `ProductionContextLogging` 을 쓰는지(또는 문서화된 예외인지) 강제하는 작은 스캔 테스트(R5) ⑥ `runBounded` 의 회수 실패가 원래 예외를 덮지 않게 `addSuppressed`(R6) ⑦ prod api 표준 출력 첫 줄의 `NOTE: Picked up JDK_JAVA_OPTIONS`(java 런처 — JSON 아님)를 없앤다 — JVM 옵션을 런처가 알리지 않는 방법으로(방법은 작업자가 jar/이미지로 확인, `JAVA_TOOL_OPTIONS` 는 기반 이미지가 CA 용으로 쓴다 — Dockerfile 주석) + 첫 줄부터 JSON 인지 확인(T17 관찰).
- 선행: P8-T21·P8-FIX-B2(완료)
- 담당: backend-engineer (+ devops — ⑦)
- 수정 가능 파일: `BE/shared/presentation/web/QueryDecodingFilter.java`(헤더 writer 만 — D-089 판정 불변) · `BE/identity/infrastructure/security/SecurityConfiguration.java`(공용 writer 노출·Javadoc) · `RES/application.yml`(주석만) · `BE/shared/infrastructure/config/ProductionSettingsInitializer.java`·그 테스트 · `BT/shared/infrastructure/persistence/TestCertificateAuthority.java` · `BT/shared/infrastructure/logging/**` · `BT/security/{MalformedQueryHttpSecurityTest,FormPostSizeHttpSecurityTest}.java`·새 테스트 · `apps/api/Dockerfile`(⑦)
- 수정 금지 파일: C-1 · 계약 · `WEB/**` · `RES/application-prod.yml`(C-8 — ④ 가 속성 검사만이면 불필요)
- 입력: D-099·D-101·D-102 · 6차 리뷰 산출물(`JF/runtime/reports/T-20261109-203817-{a281,ab86}/review-c1-handback.json`) · T17 진행 메모(첫 줄 관찰)
- 산출물: 항목마다 고침 + 부정 테스트·가드
- 테스트 명령: `cd apps/api && ./gradlew clean build` · ⑦ 은 이미지 빌드 뒤 prod 컨테이너 로그 첫 줄 확인(compose 풀스택 — testing-strategy §3.4.1)
- 완료 조건: 녹색 · 항목마다 가드 · 기존 단언 완화 없음
- 통합 방법: C-5
- 부가: 진행 메모 C-2 · 덩어리마다 커밋 C-3 · 위험 낮음(① 은 헤더만, ⑦ 은 이미지) · 병렬: C-8 `SecurityConfiguration` 은 T26 과 순차 · E2E 게이트만
- 결과(D-103): ✅ 7차 완료 — main `dfb3f6c`·`3f12674`·`7a80298`·`800fc55`·`593ad15`. ① 공유 빈 `securityHeaderWriter` 로 이른 400 도 CORP 포함 같은 헤더 ②③ multipart 파일 아닌 파트 초과 413·chunked 초과 400 고정 ④ 첫 글자 검사·실제 속성 `internal-proxies` 검사 ⑤ prod 프로필 테스트 소스 검사 ⑥ `addSuppressed` ⑦ JVM 옵션 인자 파일 → **prod 로그 첫 줄부터 JSON**(Queen 풀스택 확인 — 33/33). 차이(Queen 수락): `WebFilterConfiguration.java`·`QueryDecodingFilterTest.java`·`TestCertificateAuthorityTest.java`. 리뷰 R1 medium(형제 속성 `trusted-proxies` 미검사)·R3·R4 → **P8-FIX-B6**, R2 → Queen 문서 정리.

**P8-FIX-B6 — 7차 리뷰 후속: 신뢰 대역 형제 속성·공유 빈 이름·prod 스캔 사각·테스트 대조군** (7차 P8-FIX-B5 리뷰 R1·R3·R4 · P8-FIX-B4 cycle 2 리뷰 C2-R1·C2-R2 — D-103)
- 작업 ID: P8-FIX-B6
- 목표: ① prod 에서 `server.tomcat.remoteip.trusted-proxies` 도 검사 — 실제 속성 값이 있으면 `internal-proxies` 와 같은 CIDR 검사(또는 prod 에서는 설정 자체를 거부 — 작업자가 Boot 4.1.2 `TomcatWebServerFactoryCustomizer`·Tomcat 11.0.27 `RemoteIpValve` 의 쓰임을 확인하고 고른다; 오류에 값은 내보내지 않는다) + 부정 테스트(환경 변수로 직접 덮기 → 기동 거부)(FIX-B5 R1 medium) ② `@Qualifier("securityHeaderWriter")` 문자열 대신 한 곳의 상수(또는 타입으로 구분되는 보유자)로 — `shared` → `identity.infrastructure` 런타임 의존을 Javadoc·ArchUnit 예외 목록에 드러낸다(R3) ③ `ProductionProfileTestsAreProtectedTest` 스캔이 `SpringApplication#setAdditionalProfiles(…)`·상수로 이어 붙인 프로필 문자열(`"spring.profiles.active=" + PRODUCTION_PROFILE`·`System.setProperty(…)`)도 잡게, 또는 못 잡는 꼴을 Javadoc 한계로 적고 영구 가드 하나(R4) ④ `TaskHierarchyIntegrationTest` 옛 version 보관 테스트의 성공 대조군에 활동 수(`ARCHIVED` 1 — T1·S1) 단언(C2-R1) ⑤ `ContractValidator#parseStatuses` 가 만든 상태 표가 `ErrorCode` enum 의 모든 값을 덮는지 자기 검증(`ResponseSchemaValidatorSelfTest`) — 형식이 바뀌면 크게 실패(C2-R2).
- 선행: P8-FIX-B5·P8-FIX-B4(완료)
- 담당: backend-engineer
- 수정 가능 파일: `BE/shared/infrastructure/config/ProductionSettingsInitializer.java`·그 테스트 · `BE/identity/infrastructure/security/SecurityConfiguration.java`(상수·Javadoc만) · `BE/shared/presentation/web/WebFilterConfiguration.java`(한정자만) · `BT/architecture/**`(예외 목록·주석만 — 규칙 완화 금지) · `BT/shared/infrastructure/logging/ProductionProfileTestsAreProtectedTest.java` · `BT/task/TaskHierarchyIntegrationTest.java`(단언 추가만) · `BT/contract/ResponseSchemaValidatorSelfTest.java` · `BT/support/contract/ContractValidator.java`(노출만)
- 수정 금지 파일: C-1 · 계약 · `WEB/**` · `RES/application-prod.yml`(① 이 속성 검사만이면 불필요) · 기존 단언(완화 금지)
- 입력: D-102·D-103 · 7차 리뷰 산출물(`JF/runtime/reports/T-20261110-085758-0ef7/review-c1-handback.json`, `JF/runtime/reports/T-20261110-085758-7046/artifacts/review-c2-*.json`)
- 산출물: 항목마다 고침 + 부정 테스트·가드
- 테스트 명령: `cd apps/api && ./gradlew clean build`
- 완료 조건: 녹색 · 항목마다 가드(① 검사 호출 빼기 → 새 부정 테스트 빨강, ④ 대조군 활동 수 기대 바꾸기 → 빨강, ⑤ 상태 표에서 한 행 빼기 → 빨강) · 기존 단언 완화 없음
- 통합 방법: C-5
- 부가: 진행 메모 C-2 · 덩어리마다 커밋 C-3 · 위험 낮음(① 은 prod 기동 검사를 더 엄격하게 — 기존 prod 프로필 테스트·compose 풀스택이 그대로 떠야 한다) · 병렬: C-8 `SecurityConfiguration` 은 T26 과 순차 · E2E 게이트만
- 결과(D-104): ✅ 8차 완료 — main `93f9c2c`·`736589c`·`76103bc`. ① prod 는 `server.tomcat.remoteip.trusted-proxies` 가 있기만 해도(빈 값 포함) 기동 거부(리뷰어 — 바인딩 철자 14가지 모두 거부) ② `SecurityConfiguration.SECURITY_HEADER_WRITER` 상수 한정자 ③ 스캔이 `setAdditionalProfiles`·상수 이어 붙인 프로필도 ④ 대조군 `ARCHIVED` 활동 1개씩 ⑤ `ContractValidator.codeStatuses()` 자기 검증. 백엔드 2,256. 리뷰 R2 medium(기존 결함 — prod 가 `forward-headers-strategy=framework` 덮기를 거부하지 않음)·R1·R3·R4 → **P8-FIX-B7**.

**P8-FIX-B7 — 8차 리뷰 후속: prod `forward-headers-strategy` 덮기 거부·형제 속성 테스트 보강** (8차 P8-FIX-B6 리뷰 R2 medium·R1·R3·R4 — D-104)
- 작업 ID: P8-FIX-B7
- 목표: ① prod 에서 **실효 `server.forward-headers-strategy` 가 `native` 가 아니면 기동 거부**(속성·환경 변수 `SERVER_FORWARDHEADERSSTRATEGY` 등 어떤 출처로 덮어도 — Boot 4.1.2 에서 `framework` 는 Spring `ForwardedHeaderFilter` 로 아무 클라이언트의 `X-Forwarded-For`·`Forwarded` 를 받는다, `none` 은 D-099 T25 R3 대로 밸브를 끄지 못한다 — 작업자가 Boot 4.1.2 의 값 해석(대소문자·`NONE`)을 jar 로 확인하고 거부 범위를 정한다; 오류에 값은 내보내지 않는다) + 부정 테스트(속성·환경 변수 두 꼴 → 기동 거부, 기본 yml 의 `native` → 기동)(FIX-B6 R2 medium) ② `trusted-proxies` 거부 테스트에 옛 환경 변수 철자(`SERVER_TOMCAT_REMOTEIP_TRUSTED_PROXIES`)·소문자 꼴 추가(R1) ③ `shared` → `identity.infrastructure` 소스 import 목록을 테스트로 고정(상수 인라인 때문에 ArchUnit 이 못 보는 의존 — 새 import 가 생기면 빨강)(R3) ④ `ProductionProfileTestsAreProtectedTest` — 프로필 속성 이름을 상수로 넘기는 꼴(`System.setProperty(AbstractEnvironment.ACTIVE_PROFILES_PROPERTY_NAME, …)`)을 잡거나 Javadoc 한계로 적고 영구 가드 하나(R4).
- 선행: P8-FIX-B6(완료)
- 담당: backend-engineer
- 수정 가능 파일: `BE/shared/infrastructure/config/ProductionSettingsInitializer.java`·그 테스트 · `BT/architecture/**`(고정 목록 테스트·주석만 — 규칙 완화 금지) · `BT/shared/infrastructure/logging/ProductionProfileTestsAreProtectedTest.java` · (필요하면) `BT/**/ForwardedClientIpHttpSecurityTest.java`(단언 추가만)
- 수정 금지 파일: C-1 · 계약 · `WEB/**` · `RES/application*.yml`(값 바꾸지 않음 — 검사만) · 기존 단언(완화 금지)
- 입력: D-099(T25 — `native`·신뢰 대역, `framework` 가 위조 헤더를 통과시킨 기록)·D-103·D-104 · ADR-005 · 8차 리뷰 산출물 `JF/runtime/reports/T-20261110-192245-3461/artifacts/review-c1-182702-a9cd.json`
- 산출물: 항목마다 고침 + 부정 테스트·가드
- 테스트 명령: `cd apps/api && ./gradlew clean build`
- 완료 조건: 녹색 · 가드(① 검사 호출 빼기 → 새 부정 테스트 빨강, ③ 목록에서 한 줄 빼기 → 빨강) · 기존 prod 프로필 테스트·compose 풀스택 그대로 기동 · 기존 단언 완화 없음
- 통합 방법: C-5
- 부가: 진행 메모 C-2 · 덩어리마다 커밋 C-3 · 위험 낮음(prod 기동 검사를 더 엄격하게) · 병렬 가능(`SecurityConfiguration` 은 건드리지 않음) · E2E 게이트만
- 결과(D-105): ✅ 9차 완료 — main `677ac00`·`e340457`. ① prod 는 Boot 가 묶은 `server.forward-headers-strategy` 가 `NATIVE` 일 때만 기동(Boot `Binder` + `ServerProperties.ForwardHeadersStrategy` — `framework`·`none`·없음·빈 값·묶이지 않는 값 거부, 오류에 값·원인 없음) ② `trusted-proxies` — Boot 가 묶는 환경 변수 철자 11 거부·묶지 않는 5 대조군 ③ `architecture/SharedSourceModuleReferencesTest` — `shared` → 다른 모듈 소스 참조를 정확히 고정(`WebFilterConfiguration` → `SecurityConfiguration` 하나) ④ 프로필 속성 이름 상수 꼴 검사(남은 사각 Javadoc·가드). 백엔드 +7. Queen 이 main 에서 compose 풀스택 기동 + 실제 이미지가 `SERVER_FORWARDHEADERSSTRATEGY=framework` 를 거부(리뷰 R3). 리뷰 R2 → P8-FIX-B8.

**P8-FIX-F1 — 8차 점검 결함: 접근성(en 접근 이름·스크롤 영역 키보드·라우트 h1 포커스)** (P8-T12 DEF-20261110-01·DEF-20261113-03·DEF-20261113-05 — D-104)
- 작업 ID: P8-FIX-F1
- 목표: ① **DEF-20261110-01** — SCR-08 워크플로 탭 en: "Make default" 버튼의 접근 이름이 보이는 글자로 시작하게(`src/i18n/en/workflow.json` `statuses.makeDefaultFor` — D-103 의 마일스톤 두 값과 같은 방식, axe `label-content-name-mismatch` WCAG 2.5.3) ② **DEF-20261113-03** — SCR-08 개요 "담당자별" 표(`src/features/dashboard/ProjectTaskStats.tsx` `Table.ScrollContainer minWidth={760}`)가 1024·360 에서 가로로 스크롤되는데 키보드로 스크롤할 수 없다(axe `scrollable-region-focusable` WCAG 2.1.1) — 스크롤 영역을 포커스 가능 + 이름 있는 영역으로(또는 좁은 폭에서 스크롤이 필요 없는 배치) ③ **DEF-20261113-05** — 라우트가 바뀌면 포커스를 새 화면의 h1 로(NFR-083 P0 — 지금은 따라간 링크에 남는다; 첫 진입·뒤로 가기·같은 화면 안 탭 전환·모달 닫힘 복귀와 충돌하지 않게, 스크린 리더 이중 낭독 없게). ④ (P8-T12 cycle 2 리뷰 N1 low) K-7 `focusNotShown` 이 포커스가 body 로 나간 것도 한 바퀴 끝으로 센다 — 한 번 더 Tab 해서 건너뛰기 링크를 단언하거나, 끝난 조건을 주석에 남기고 §11 공통 행 K-7 칸 문구를 코드에 맞춘다. 고친 DEF 마다 E2E 원장 항목(`DEFECTS.*`)·`test.fail()` 표시·DEF 주석을 지우고 testing-strategy §11 DEF 표의 상태를 "해결(main 커밋)" 로.
- 선행: P8-T12(완료)
- 담당: frontend-engineer
- 수정 가능 파일: `WEB/src/i18n/en/workflow.json`(①의 값만) · `WEB/src/features/dashboard/ProjectTaskStats.tsx` · `WEB/src/app/**`(③ — 라우터·레이아웃·제목 컴포넌트, 작업자 확정) · 화면 h1 이 공용 컴포넌트가 아니면 그 화면 파일의 h1 줄 · `WEB/tests/**`(새 컴포넌트 테스트 — `document.activeElement`) · `WEB/e2e/**`(DEF 원장 항목·`test.fail()`·주석 제거만 — 단언 완화 금지) · testing-strategy §11 DEF 표·점검표 칸
- 수정 금지 파일: C-1 · `apps/api/**` · 계약 · ko 문구(①은 en 만 — ko 는 이미 통과) · `WEB/e2e/support/start-api.ts` 의 격리 동작
- 입력: D-104 · testing-strategy §11 "Phase 8 점검 결과"(DEF 표 — 증거 열) · requirements NFR-083 · D-045 P-11 · P8-T12 진행 메모 `JF/runtime/reports/T-20261110-192245-a08e/progress.md` · P8-T12 리뷰 `JF/runtime/reports/T-20261110-192245-a08e/artifacts/review-c2-213528-9995.json`(N1)
- 산출물: 고침 + 컴포넌트 테스트 + E2E 표시 제거(그 테스트가 이제 녹색으로 통과)
- 테스트 명령: `cd apps/web && npm run lint && npm run typecheck && npm run test && npm run build` · `cd apps/web && npm run e2e`(C-6)
- 완료 조건: 세 DEF 의 E2E 가 표시 없이 녹색(ko·en) · axe serious/critical 0(원장 비어 있음 — 다른 DEF 남은 것 제외) · 전체 E2E unexpected 0·flaky 0 · 가드(③ 포커스 이동 끄기 → K-8 빨강)
- 통합 방법: C-5
- 부가: 진행 메모 C-2 · 덩어리마다 커밋 C-3 · 위험 중간(③ 은 모든 화면 전환에 걸친다) · 병렬: C-8 P8-FIX-F2 와 순차(`WEB/src/app/layouts`·`WEB/e2e/p8-*` 겹침) · **E2E 독점**
- 결과(D-105): ✅ 9차 완료 — main `264124f`·`c014f3c`·`2bcfe24`·`4363b9c`. DEF-20261110-01(en `"Make default: '{{name}}'"`)·DEF-20261113-03(넘칠 때만 포커스 가능한 이름 있는 스크롤 영역 — 1280 불변)·DEF-20261113-05(`RootLayout` 의 `useRouteFocus` — 경로가 바뀌면 새 화면 h1 로; 첫 진입·쿼리만·같은 h1·이미 내용 안 포커스·대화상자는 그대로, 늦은 제목 10 s 대기) 해결, K-7 진짜 한 바퀴. E2E 기대 실패 8 → 6, FE 단위 876 → 889. 게이트 2회차가 부하로 SCR-04~07 en 60 s 초과(평소 42 s) → cycle 2 덩어리 D: 평소 30 s(예산 절반) 이상인 테스트 4개에 `test.slow()`(단언 불변). **Queen 결정**: 목록·보드·타임라인은 h1 이 서로 달라(요구사항 F3 전제 정정) 그 사이 이동도 새 h1 로 포커스. 리뷰 후속 → P8-FIX-F3.

**P8-FIX-F2 — 8차 점검 결함: 좁은 화면·터치(터치 대상 44px·태블릿 내비 접기·간트 막대 탭)** (P8-T12 DEF-20261113-01·DEF-20261113-02·DEF-20261113-04 — D-104)
- 작업 ID: P8-FIX-F2
- 목표: ① **DEF-20261113-01** — 360×740 주요 터치 대상 16 중 16 이 44×44 미만(NFR-104 P0 — Mantine 기본 크기): 거친 포인터·좁은 폭에서 주요 버튼·메뉴·입력의 최소 크기를 44px 로(테마 `src/app/providers/theme.ts` 의 컴포넌트 기본값 또는 미디어 쿼리 — 데스크톱 밀도는 그대로) ② **DEF-20261113-02** — 1024px 에서 사이드 내비게이션이 접히지 않는다(NFR-102 P0 "768~1279px 접힘" — `src/app/layouts/AppLayout.tsx` 가 `sm` 768 아래에서만 접는다): 접는 기준을 1280 미만으로, 메뉴 버튼·`inert`·포커스 복귀는 지금 모바일 동작 그대로 ③ **DEF-20261113-04** — 360×740 터치에서 간트 막대를 탭하면 날짜 대화상자가 열렸다 바로 닫힌다(NFR-103 — `src/features/timeline/GanttRow.tsx` 가 `pointerup` 에서 연다, 뒤따르는 합성 click 이 새 모달 오버레이를 닫는 것으로 보임 — 원인 확인부터). ④ **DEF-20261114-01**(9차 — D-105) — 보드 카드 "상태 변경" 메뉴를 Enter 로 연 직후 누른 ↓ 가 되돌려진다(부하에서 K-3 ko 실패 — 게이트 FIX 아님, T22 게이트에서 관찰): `@mantine/hooks` 9.7.3 `useFocusTrap` 이 `[data-autofocus]`(`StatusMenu.tsx` 의 확인된 항목)를 서로 다른 `setTimeout` 두 번으로 포커스하는 것으로 보인다(유력하나 증명 안 됨 — 실패 실행의 `trace.zip` 은 다음 게이트 실행이 지워 남지 않았다; 남은 증거 `JF/runtime/reports/T-20261113-223523-ff03/failure-1.md`) → 먼저 재현(가짜 타이머 단위 테스트 또는 CPU 스로틀링 E2E), 그다음 `src/features/board/StatusMenu.tsx` 를 고친다(첫 열기 — `CreatedStatusMenu` 의 재생 경로 — 와 다시 열기 모두) — K-3 은 느슨하게 하지 않는다. 고친 DEF 마다 E2E `test.fail()`·DEF 주석을 지우고 testing-strategy §11 DEF 표를 "해결".
- 선행: P8-FIX-F1(같은 레이아웃·E2E 파일 — 순차)
- 담당: frontend-engineer
- 수정 가능 파일: `WEB/src/app/providers/theme.ts` · `WEB/src/app/layouts/AppLayout.tsx` · `WEB/src/features/timeline/**` · (④) `WEB/src/features/board/StatusMenu.tsx` · 터치 대상이 테마로 안 되는 화면 컴포넌트(작업자 확정 — 목록 보고) · `WEB/tests/**` · `WEB/e2e/**`(`test.fail()`·주석 제거만 — 단언 완화 금지) · testing-strategy §11
- 수정 금지 파일: C-1 · `apps/api/**` · 계약 · 데스크톱(≥1280) 배치를 바꾸는 변경(스크린숏 비교 없이)
- 입력: D-104 · testing-strategy §11 DEF 표(측정표 — NFR-104 테스트 첨부 `touch targets 360×740`) · requirements NFR-102~104·A-33 · D-067(간트 자체 구현)
- 산출물: 고침 + 테스트 + E2E 표시 제거
- 테스트 명령: `cd apps/web && npm run lint && npm run typecheck && npm run test && npm run build` · `cd apps/web && npm run e2e`(C-6)
- 완료 조건: 세 DEF 의 E2E 가 표시 없이 녹색(ko·en) · 1280×800 기존 E2E 그대로 녹색 · 전체 E2E unexpected 0·flaky 0 · 가드(접는 기준을 되돌림 → NFR-102 빨강)
- 통합 방법: C-5
- 부가: 진행 메모 C-2 · 덩어리마다 커밋 C-3 · 위험 중간(① 은 화면 전체의 밀도) · 병렬: C-8 P8-FIX-F1 과 순차 · **E2E 독점**
- 결과(D-106): ✅ 10차 완료 — main `ee383cc`..`0f8785d`(8 커밋, fast-forward). ①~④ 해결(DEF-20261113-01·02·04·DEF-20261114-01), E2E `test.fail()` 0 — 전체 113 모두 통과. 리뷰 cycle 2 REQUEST_CHANGES(1280 경계에 남는 열린 메뉴·비밀번호 버튼이 칸 밖으로) → cycle 3 고침 → APPROVE(info 7), 게이트 8/8. Queen 결정: `p8-viewports.spec.ts` 에 테스트 2개 추가(카드 문구 밖 — 사용자에게 알림). 후속 P8-FIX-F4.

**P8-FIX-B8 — 9차 리뷰 후속(백엔드): 고아 파일 청소 안전 브레이크·실패 로그·공유 참조 스캔 보강** (9차 P8-T22 리뷰 R1·R3·R4·R7 · P8-FIX-B7 리뷰 R2 — D-105)
- 작업 ID: P8-FIX-B8
- 목표: ① (T22 R1) **잘못된·빈 DB 에 대한 대량 삭제 브레이크** — `attachments` 표에 행이 하나도 없는데(소프트 삭제 포함 — 행은 지우지 않으므로 0 행은 설정 잘못의 신호) 저장소에서 고아 후보가 나오면 삭제를 거부하고 WARN(키·경로 없이) + 드라이런처럼 보고만(드라이런이면 검사 불필요) — `ActiveStorageKeys` 에 "행이 있는가" 질의 추가, 빈 표 테스트 ② (T22 R3) 실행 실패 로그에 최상위 예외 클래스와 함께 **근본 원인 클래스**(메시지·경로·SQL 없이) ③ (T22 R4) 저장소 루트를 읽지 못하면(없음·권한) WARN 한 줄("storage root unreadable" — 경로 없이) + `run()` Javadoc 을 실제 동작에 맞춤 ④ (T22 R7) 두 작업(마감 알림·고아 청소)을 함께 켠 컨텍스트에서 cron 작업 1개·고정 지연 작업 1개만 등록되는지 테스트 ⑤ (FIX-B7 R2) `SharedSourceModuleReferencesTest` 가 `package-info.java` 의 패키지 애너테이션도 보고, javac 파싱 오류(ERROR 진단)가 있으면 실패 + 스크래치 가드에 `package-info` 경우 추가.
- 선행: P8-T22·P8-FIX-B7(완료)
- 담당: backend-engineer
- 수정 가능 파일: `BE/attachment/application/**` · `BE/attachment/infrastructure/{storage,persistence,scheduling}/**` · `BT/attachment/**` · `BT/architecture/SharedSourceModuleReferencesTest.java` · (④) `BT/**/scheduling/**`
- 수정 금지 파일: C-1 · 계약 · `WEB/**` · `RES/application*.yml`(기본값 바꾸지 않음) · 기존 단언(완화 금지)
- 입력: D-105 · P8-T22 리뷰 `JF/runtime/reports/T-20261113-223523-ff03/artifacts/review-c1-080807-1644.json` · P8-FIX-B7 리뷰 `JF/runtime/reports/T-20261113-223523-0b9f/artifacts/review-c1-065157-357e.json`
- 산출물: 항목마다 고침 + 테스트·가드
- 테스트 명령: `cd apps/api && ./gradlew clean build`
- 완료 조건: 녹색 · 가드(① 브레이크 빼기 → 빈 표 테스트 빨강, ⑤ package-info 검사 빼기 → 스크래치 가드 빨강) · 기존 단언 완화 없음
- 통합 방법: C-5
- 부가: 진행 메모 C-2 · 덩어리마다 커밋 C-3 · 위험 낮음(삭제를 더 보수적으로) · 병렬 가능 · E2E 게이트만
- 결과(D-106): ✅ 10차 완료 — main `ffe28ac`·`b77310d`·`8e76a24`. 빈 표 브레이크(WARN·`deletionRefused`, 삭제 try 밖)·실패 로그 근본 원인·읽지 못한 루트 WARN(`storageRootUnreadable`)·두 작업 함께 켠 컨텍스트·`package-info` 스캔. 리뷰 APPROVE, 게이트 8/8. Queen 가드(main): 브레이크 빼기 → 단위 3·통합 1 빨강.

**P8-FIX-F3 — 9차 리뷰 후속(프런트엔드·E2E): 라우트 포커스 규칙 다듬기·테스트 보강·긴 점검 테스트 여유** (9차 P8-FIX-F1 리뷰 cycle 1 R1~R5 · cycle 2 R1·R2 — D-105)
- 작업 ID: P8-FIX-F3
- 목표: ① (R1) "같은 제목 아래 다른 보기" 단위 테스트가 같은 제목 규칙만으로 녹색이 되게(보기 링크를 `main` 밖으로) + StrictMode 첫 진입 테스트 + `useRouteFocus` 주석에 StrictMode 이중 효과 ② (R2) `focusTaken()` 이 효과 시작 때의 `document.activeElement` 를 기억해, 그 뒤 다른 곳으로 옮겨진 경우만 "이미 쓰는 포커스"로(대화상자 규칙 유지) — 따라간 링크가 `main` 안에 살아남는 경우·제목을 기다리는 동안 헤더/내비로 옮긴 포커스 ③ (R3) 루트 오류 화면에서도 훅이 살아 있게(오류 경계를 `RootLayout` 아래 경로 없는 자식으로) 또는 한계로 기록 + 문서 전체 h1 대체 경로 정리 ④ (R4) 대화상자 안 포커스 유지·10 초 대기 상한(가짜 타이머) 단위 테스트 ⑤ (R5) 담당자별 표 스크롤 영역의 포커스 링(`:focus-visible`·윤곽 변화) E2E 단언 ⑥ (c2-R1) 태블릿 1024×768 핵심 기능(부하 때 en 46 s) 여유 — 같은 본문이므로 phone 조건을 뺄지 재측정 후 30 s 규칙 ⑦ (c2-R2) 긴 점검 테스트(SCR-04~07·SCR-14~17)를 화면별 테스트로 나누거나, `test.slow()` 테스트가 기본 60 s 를 넘으면 래퍼가 보고하게 — 여유가 성능 회귀를 숨기지 않게 ⑧ (P8-T22 cycle 2 리뷰 I2) `e2e/support/start-api.ts` 가 `TASKFLOW_ATTACHMENT_ORPHANCLEANUP_ENABLED: 'false'` 를 마감 알림 스위치처럼 고정(호출한 셸의 환경을 물려받으므로).
- 선행: P8-FIX-F2(같은 레이아웃·E2E 파일 — 순차, C-8)
- 담당: frontend-engineer
- 수정 가능 파일: `WEB/src/app/**` · `WEB/tests/**` · `WEB/e2e/**`(단언 추가·테스트 분할 — 단언 완화 금지) · testing-strategy §11·§13.9 · (⑧) `WEB/e2e/support/start-api.ts` 의 환경 변수 한 줄
- 수정 금지 파일: C-1 · `apps/api/**` · 계약 · `WEB/playwright.config.ts` 의 전역 시간 제한·재시도 · `WEB/e2e/support/start-api.ts` 의 격리 동작(⑧ 의 한 줄 밖)
- 입력: D-105 · P8-FIX-F1 리뷰 `JF/runtime/reports/T-20261113-223523-f8a5/artifacts/review-c1-064329-c71f.json`·`review-c2-084712-6a9d.json` · 게이트 실패 분석 `JF/runtime/reports/T-20261113-223523-f8a5/failure-1.md`
- 산출물: 고침 + 테스트
- 테스트 명령: `cd apps/web && npm run lint && npm run typecheck && npm run test && npm run build` · `cd apps/web && npm run e2e`(C-6)
- 완료 조건: 녹색 · 전체 E2E unexpected 0·flaky 0 · 가드(② 시작 포커스 기억 빼기 → 새 테스트 빨강, ① 같은 제목 검사 빼기 → 그 테스트 빨강)
- 통합 방법: C-5
- 부가: 진행 메모 C-2 · 덩어리마다 커밋 C-3 · 위험 낮음~중간(② 는 모든 화면 전환) · 병렬: C-8 FIX-F2 와 순차 · **E2E 독점**
- 결과(D-107): ✅ 11차 완료 — main `523c62a`·`c47ea68`·`38c70cd`·`171d4d8`·`08079c9`·`815fa79`. ①~⑧ 반영 — 시작 포커스 기억(경로 키 layout effect 의 정리)·오류 경계는 RootLayout 아래 경로 없는 자식·제목은 `main h1`·담당자별 표 상자의 링 단언(360)·묶음 2개 → 화면마다 8 테스트·핵심 기능 tablet 도 `test.slow()`·E2E API 의 고아 청소 끔. 리뷰 cycle 1 APPROVE + R1 medium(Mantine `Menu` 가 돌려주는 포커스를 사용자의 이동으로 셈 — 머리글 사용자 메뉴 → 계정 설정에서 제목이 포커스를 못 받을 수 있다) → Queen 이 되돌림 → cycle 2: main 밖으로의 이동은 경로가 바뀐 뒤 사용자의 키·포인터 입력이 있을 때만 "가져감", K-6 에 설정 h1 `toBeFocused`. FE 897 → 915, E2E 113 → 125(모두 통과). 리뷰 cycle 2 APPROVE(R1·R2 low → P8-FIX-F4 ⑧). 게이트 8/8.

**P8-FIX-B9 — 10차 리뷰 후속(백엔드): 대댓글 예산 HTTP 테스트의 추가 컨텍스트·압축 테스트 보강·테스트 전용 생성자·측정 테스트 자리** (10차 P8-T01 리뷰 R2·R4·R5·R6·R7 — D-106)
- 작업 ID: P8-FIX-B9
- 목표: ① (R2 — E-7) `CommentReplyPreviewBudgetHttpSecurityTest` 가 속성 재정의로 Spring 컨텍스트를 하나 더 띄운다 → 재정의를 빼고 기본 예산(`reply-preview-bytes` 1 MiB)에 맞춘 픽스처로 같은 단언(리뷰어 권고 첫째 안) — 컨텍스트 수가 줄었음을 테스트 보고서로 보인다 ② (R4) 퍼센트 인코딩 테스트의 200 아닌 분기: 본문이 `1f 8b` 로 시작하면 풀고 나서 토큰을 찾는다 · `routed >= 0`(실패할 수 없는 단언)을 `routed >= 1` 로(실측 6) ③ (R5) `CommentSettings(int)`·`defaults()` 는 테스트만 쓴다 → 생성자를 지우고 테스트 호출부를 2-인자로(또는 Javadoc 에 테스트 편의임을 적는다 — 작업자가 고르고 보고) ④ (R6) `headerTableOfTheMeasuredResponses`(기록만 하는 측정, 요청 약 40건)를 `perfTest` 쪽으로 옮기거나 지운다 ⑤ (R7, 선택) 빨간 실행의 실패 메시지에 테스트용 CSRF 토큰이 실리지 않게 — csrf 응답은 상태와 길이로만 설명한다
- 선행: P8-T01(완료)
- 담당: backend-engineer
- 수정 가능 파일: `BT/security/**` · `BT/collaboration/**` · `BT/performance/**` · `BE/collaboration/application/CommentSettings.java`(③) · `BE/collaboration/infrastructure/config/**`(③ 의 호출부만)
- 수정 금지 파일: C-1 · 계약 · `WEB/**` · `RES/application*.yml`(압축·예산 값 그대로) · 기존 단언(완화 금지 — ② 는 강화)
- 입력: D-106 · P8-T01 리뷰 `JF/runtime/reports/T-20261114-190510-0cc2/artifacts/review-c2-101207-fa90.json` · Queen 결정 `JF/runtime/reports/queen-wave10/t01-queen-decisions.md` §10.3
- 산출물: 항목마다 고침 + 가드
- 테스트 명령: `cd apps/api && ./gradlew clean build`
- 완료 조건: 녹색 · 테스트 수 보고(줄어든 것은 ④ 로 옮긴 것만) · 가드(G2 `min-response-size: 64B` → `ResponseCompressionHttpSecurityTest` 빨강, G4 예산 자르기 빼기 → ① 의 테스트 빨강) · 빨간 실행의 출력은 보고·메모에 옮기지 않는다(실패한 테스트 이름과 수만)
- 통합 방법: C-5
- 부가: 진행 메모 C-2 · 덩어리마다 커밋 C-3 · 위험 낮음(테스트 구조) · 병렬 가능(C-8 yml·계약 밖) · E2E 게이트만
- 결과(D-107): ✅ 11차 완료 — main `cfc8665`·`5f4440f`·`ef60b8a`. ① 대댓글 예산 HTTP 테스트가 공용 컨텍스트·기본 예산 1 MiB(픽스처 1,232,956 B — 두 클래스를 함께 돌릴 때 컨텍스트 기동 2 → 1) ② 퍼센트 인코딩 경로의 gzip 본문은 풀어서 토큰을 찾고 `routed ≥ 1` ③ `CommentSettings` 의 한 인자 생성자·`defaults()` 삭제 · 압축 테스트의 기록 전용 표 메서드 삭제, 실패 메시지는 이름표·상태·길이만. 백엔드 2329 → 2328. 가드 G4(2/5 빨강)·G2(3/7 빨강). 게이트 1회차 FAILED — 카드 밖 E2E K-6 en(DEF-20261116-01) → cycle 2 무변경 → 게이트 8/8.

**P8-FIX-F4 — 10차 리뷰 후속(프런트엔드·E2E): 1280px 경계의 포커스·열린 메뉴 Escape·보조 터치 대상·Mantine 의존 표기** (10차 P8-FIX-F2 리뷰 cycle 3 R1·R2·R3·R4 · Queen 결정 7.2 ⑥⑦ — D-106)
- 작업 ID: P8-FIX-F4
- 목표: ① (R2) 메뉴 버튼이 포커스를 가진 채 1280px 를 넘어 사라지면 포커스가 `body` 로 떨어진다 · 1280 미만에서 포커스된 링크가 `inert` 가 된다 → 포커스를 내비게이션의 같은 링크나 메뉴 버튼으로 옮긴다 + 열린 메뉴 층의 Escape 닫기(포커스는 메뉴 버튼으로) ② (R1) 정확히 1280px 에서 전체 폭 내비게이션 층이 한 프레임도 그려지지 않음을 측정으로(창 폭을 1280 으로 바꾸는 동안 매 애니메이션 프레임의 navbar 폭) — 그려지면 고친다 ③ (Queen 7.2 ⑥) 44px 규칙이 덮지 않는 보조 대상(여러 줄 입력·다중 선택·닫기 버튼·페이지 넘김·메뉴 항목)의 측정표 → 주요 대상으로 볼 것을 Queen 과 정해 덮는다 ④ (Queen 7.2 ⑦) 보조 기술의 클릭(포인터 이벤트 없는 `click`)으로 간트 막대가 대화상자를 여는지 — 단위 테스트 ⑤ (R4) `global.css` 주석에 기대는 Mantine 9.7.3 클래스·변수 이름과 판을 적는다 ⑥ (R3) 비밀번호 보기 버튼이 눌린 상태에서 칸 테두리 1px 와 겹치는지 스크린숏으로 보고 겹치면 고친다 ⑦ 비밀번호 칸 측정을 가입·재설정 확인·비밀번호 변경 화면으로 넓힌다
- 추가(D-107 — 11차, 번호는 D-108 에서 바로잡음): ⑧ (P8-FIX-F3 cycle 2 리뷰 R1·R2) 라우트 포커스의 "사용자 입력" 판정을 좁힌다 — 지금은 포커스를 옮기지 않은 키·포인터(예: 화면 읽기 프로그램 사용자가 말을 멈추려 누르는 Ctrl)도 사용자의 이동으로 센다 → 입력 뒤 실제로 포커스가 바뀐 경우만(리뷰어 안: 같은 태스크 안의 `focusin` 표식) + 단위 테스트(메뉴 항목 → Mantine 의 포커스 반환 → Shift → 늦은 제목 → 제목이 포커스) · 바로 오는 제목 경로를 따로 지키는 테스트(새 화면이 layout effect 에서 머리글 컨트롤에 스크립트로 포커스 → h1 이 포커스 — cycle 1 규칙에서 빨강) · (R5, 선택) 리스너 수명 테스트에 기다림 상한·기다리는 중 다음 경로 ⑨ **DEF-20261116-01**(K-6 en — 다시 연 담당자 목록에서 Esc 뒤 대화상자가 닫힐 수 있다, testing-strategy §11) 재현부터: 앱 결함이면 고치고 테스트로 고정(고칠 파일은 Queen 이 그때 수정 가능 목록에 더한다), 테스트 결함이면 Esc 직후 단언이 "목록만 닫힘"과 닫히는 중인 대화상자를 가르게 (단언 완화 금지). 입력 추가: `JF/runtime/reports/T-20261116-222204-e63a/artifacts/review-c2-070530-5f10.json` · 증거 `JF/runtime/reports/queen-wave11/b9-gate-c1-failure/`(트레이스에 테스트 CSRF 토큰 — 옮기지 않는다)
- 선행: P8-FIX-F3(같은 레이아웃·E2E 파일 — 순차, C-8)
- 담당: frontend-engineer
- 수정 가능 파일: `WEB/src/app/**` · `WEB/src/features/timeline/**`(④) · `WEB/src/features/auth/PasswordField.tsx`(⑥) · `WEB/tests/**` · `WEB/e2e/**`(단언 추가·테스트 추가 — 단언 완화 금지) · testing-strategy §11·§13.9
- 수정 금지 파일: C-1 · `apps/api/**` · 계약 · i18n 문자열(새 문구가 필요하면 Queen 승인) · 의존성 · `WEB/playwright.config.ts` · `WEB/e2e/support/start-api.ts` · 데스크톱(≥1280) 배치를 바꾸는 변경(스크린숏 비교 없이)
- 입력: D-106 · P8-FIX-F2 리뷰 `JF/runtime/reports/T-20261114-190505-a2c8/artifacts/review-c3-092952-dac3.json` · Queen 결정 `JF/runtime/reports/queen-wave10/f2-queen-decisions.md` §7.2·§11
- 산출물: 고침 + 테스트 + 측정표
- 테스트 명령: `cd apps/web && npm run lint && npm run typecheck && npm run test && npm run build` · `cd apps/web && npm run e2e`(C-6)
- 완료 조건: 녹색 · 전체 E2E unexpected 0·flaky 0 · 1280 px 크기표가 앞뒤 같다 · 가드(① 포커스 옮기기 빼기 → 새 테스트 빨강)
- 통합 방법: C-5
- 부가: 진행 메모 C-2 · 덩어리마다 커밋 C-3 · 위험 낮음~중간(① 은 모든 화면의 앱 셸) · 병렬: C-8 FIX-F3 와 순차 · **E2E 독점**
- 결과(D-108): ✅ 12차 완료 — main `d058954`..`5a8574d`(12 커밋, fast-forward). ①~⑨ 반영 — 1280 경계 포커스(메뉴 버튼 → 현재 페이지 링크, 내비 링크 → 메뉴 버튼)·연 내비 층 Esc(대화상자·메뉴·목록 상자·팝업 트리거 안은 그 팝업만)·1280 프레임 탐침(전폭 프레임 없음 — 코드 그대로)·보조 대상 44px(메뉴 항목·닫기·페이지·다중 선택 — Textarea·필 제거 단추는 측정만)·간트 포인터 없는 click·Mantine 9.7.3 주석·비밀번호 칸 46px·누름 이동 없음·세 화면 7칸 측정(재설정 토큰은 결과와 상관없이 소비)·라우트 포커스 입력 판정(누름 뒤 포커스가 옮겨졌을 때만)·DEF-20261116-01 원인 추정·날짜 입력 걷기 settle(남은 Mantine 경쟁은 testing-strategy §11 열린 항목). FE 915 → 932, E2E 125 → 131(모두 통과), 1280×800 크기표 앞뒤 같음. 리뷰 cycle 1 APPROVE(R1 medium 미확인 → P8-FIX-F5 ①) → 게이트 1회차 FAILED(K-2 ko — 같은 경쟁) → cycle 2 → 리뷰 APPROVE(low 2·info 2 → F5 ②③·문서 정리) → 게이트 8/8.

**P8-FIX-F5 — 12차 리뷰 후속(프런트엔드·E2E): 보조 기술의 간트 활성화 실기기 확인·재설정 토큰 소비의 빈틈·Esc 예외 정리·Mantine 포커스 가둠의 날짜 입력 Tab 경쟁** (12차 P8-FIX-F4 리뷰 c1 R1 · c2 R1·R3·R4 · testing-strategy §11 열린 항목 — D-108)
- 작업 ID: P8-FIX-F5
- 목표: ① (c1 R1 medium — 미확인) 실제 화면 읽기 프로그램의 활성화(예: macOS VoiceOver 의 VO-Space)가 간트 막대에서 일정 대화상자를 여는지 **사람이 실기기로** 확인한다 — 활성화가 주 버튼 `pointerdown`(mouse)을 먼저 보내면 F4 의 `pressed` 가 서서 아무것도 열리지 않는다. 열리지 않으면 고치고 단위 테스트(그 이벤트 순서)로 고정 ② (c2 R1 low) F7 측정 테스트의 재설정 토큰 소비 빈틈 둘 — 가린 형식 단언을 `try` 안으로, 테스트 시간 초과 때 `finally` 의 Node 쪽 소비가 건너뛰어질 수 있음을 주석·주석 기록(annotation)에 ③ (c2 R3·R4 info) `AppLayout.tsx` 의 메뉴 버튼 예외 — 방어로 남기는 이유를 주석에(또는 뺀다) · `aria-haspopup="false"`·`""` 인 펼친 컨트롤에서 Esc 가 층을 접는 단위 경우 ④ (§11 열린 항목) Mantine 9.7.3 포커스 가둠(`scope-tab` 의 `setTimeout` 재검사)과 날짜 입력에서의 빠른 Tab 둘의 경쟁 — 상류 확인(Mantine 의 이슈·고친 판을 읽기만 — 이슈 올리기는 사람) 또는 앱 쪽 방어(예: 대화상자의 날짜 입력에서 나가는 Tab 처리) 중 Queen 과 정하고, 방어하면 settle 없이 Tab 둘을 보내는 E2E(F4 c2-S1 가드 1 의 모양)를 함께
- 선행: P8-FIX-F4(같은 앱 셸·간트·E2E 파일 — 순차, C-8)
- 담당: frontend-engineer (① 은 사람)
- 수정 가능 파일: `WEB/src/app/layouts/**`(③) · `WEB/src/features/timeline/**`(①) · 날짜 입력이 든 대화상자(`TaskFormModal`·`ScheduleDialog`·`CreateProjectModal`·`MilestoneFormModal` — ④ 를 앱 쪽 방어로 정할 때만, 고칠 파일은 Queen 이 그때 수정 가능 목록에 더한다) · `WEB/tests/**` · `WEB/e2e/**`(단언 추가·테스트 추가 — 단언 완화 금지) · testing-strategy §11·§13.9
- 수정 금지 파일: C-1 · `apps/api/**` · 계약 · i18n 문자열(새 문구가 필요하면 Queen 승인) · 의존성(Mantine 판 올림은 사용자 결정) · `WEB/playwright.config.ts` · `WEB/e2e/support/start-api.ts` · 데스크톱(≥1280) 배치를 바꾸는 변경(스크린숏 비교 없이)
- 입력: D-108 · P8-FIX-F4 리뷰 `JF/runtime/reports/T-20261117-084342-da58/artifacts/review-c1-140931-7e27.json`·`review-c2-170649-8643.json` · testing-strategy §11 DEF-20261116-01 행·열린 항목 행 · 증거 `JF/runtime/reports/queen-wave12/gate-c1-failure/`(트레이스에 테스트 CSRF 토큰 — 옮기지 않는다)
- 산출물: 고침 + 테스트 + ① 의 확인 기록(기기·OS·화면 읽기 프로그램·브라우저 판, 결과)
- 테스트 명령: `cd apps/web && npm run lint && npm run typecheck && npm run test && npm run build` · `cd apps/web && npm run e2e`(C-6)
- 완료 조건: 녹색 · 전체 E2E unexpected 0·flaky 0 · ① 은 사람의 확인 결과가 기록됨(확인하지 못하면 "미검증" 그대로) · ④ 를 방어로 정하면 settle 없는 Tab 둘 테스트가 고치기 전 빨강·뒤 녹색 · 가드(③ 새 단위 경우 — 예외 넓히기 → 빨강)
- 통합 방법: C-5
- 부가: 진행 메모 C-2 · 덩어리마다 커밋 C-3 · 위험 낮음~중간(④ 를 앱에서 막으면 모든 날짜 입력 대화상자) · 병렬: C-8 FIX-F4 와 순차 · **E2E 독점**
- 결과(D-109): ✅ 13차 완료 — main `0bfd491`..`5750e4a`(4 커밋, fast-forward). ② F7 테스트의 토큰 소비 빈틈(형식 단언을 `try` 안으로·annotation 둘·시간 한도의 한계는 주석에) · ③ 메뉴 버튼 예외 주석·`aria-haspopup` false/빈 값 단위 경우 · ④ 앱 쪽 방어 `apps/web/src/app/focus/focus-trap-recheck.ts`(`RootLayout` 에 설치 — 상류 9.8.1 도 같은 코드) + 강제 경쟁 E2E(방어 없이 ko·en 빨강, 함께 초록·20/20). ① 은 **실기기 미검증**(사용자의 VoiceOver 결과 대기 — `GanttRow.tsx` 그대로). FE 932 → 939, E2E 131 → 133(모두 통과). 리뷰 APPROVE(low 2·info 3 → §11 문구·P8-FIX-F6) → 게이트 8/8(1회차).

**P8-FIX-F6 — 13차 리뷰 후속(프런트엔드): 간트 막대의 스크린 리더 누름(사람의 결과에 따라)·포커스 가둠 방어의 주석과 범위·방어의 단위 경우** (13차 P8-FIX-F5 ① 이어받기 · 리뷰 c1 R1·R2·R5 — D-109)
- 작업 ID: P8-FIX-F6
- 목표: ① (F5 ① — 사람) 사용자의 실기기 결과(VoiceOver VO-Space — 기기·OS·화면 읽기 프로그램·브라우저 판, 이벤트 기록)를 testing-strategy §11 F1 행에 적는다 — 브라우저 소스 읽기가 부분이었음도(R5). 막대가 열리지 않으면 `GanttRow.tsx` 를 고치고 관찰한 이벤트 순서로 단위 테스트(F2 의 탭 규칙·마우스 한 번 click 은 그대로). 결과가 없으면 "미검증" 그대로 ② (R1 low) `focus-trap-recheck.ts` 의 주석 — "which is still open" → 연결되어 있고 여전히 모달(나가는 전환 중의 모달도 받는다), 둘째 한계(두 타이머 사이의 키 아닌 포커스 이동도 되돌린다) · 돌려놓기를 좁힐지(예: 감싼 동안 `focusin` 을 세어 포커스 변화가 하나일 때만) Queen 과 정하고, 좁히면 그 경우의 단위 테스트 ③ (R2 low) 단위 경우 — 다른 키 없이 날짜 입력을 나간 Tab 이 대화상자 안 `candidates[0]` 아닌 곳에 닿으면 재검사가 그대로 선다(`laterTabs === 0` 고정), 뒤 Tab 이 포커스를 대화상자 밖에 두면 돌려놓지 않는다(`contains`), 돌려놓을 자리가 비활성이면 그대로(`:disabled`) — 각 조건을 지우면 빨강·원복 녹색(가드)
- 선행: P8-FIX-F5(같은 방어 모듈·간트·E2E 파일 — 순차, C-8)
- 담당: frontend-engineer (① 의 확인은 사람)
- 수정 가능 파일: `WEB/src/app/focus/**`(②) · `WEB/src/features/timeline/**`(① 이 열리지 않을 때만) · `WEB/tests/**` · `WEB/e2e/**`(단언 추가·테스트 추가 — 단언 완화 금지) · testing-strategy §11·§13.9
- 수정 금지 파일: C-1 · `apps/api/**` · 계약 · i18n 문자열 · 의존성(Mantine 판 올림은 사용자 결정) · `WEB/playwright.config.ts` · `WEB/e2e/support/start-api.ts` · 대화상자 컴포넌트 · 데스크톱(≥1280) 배치를 바꾸는 변경
- 입력: D-109 · P8-FIX-F5 리뷰 `JF/runtime/reports/T-20261117-191719-da07/artifacts/review-c1-235024-3efb.json` · testing-strategy §11 F1 행·DEF-20261116-01 행·열린 항목 행 · 확인 순서 `JF/runtime/reports/queen-wave13/f1-check-sheet.md`
- 산출물: 고침 + 테스트 + ① 의 확인 기록
- 테스트 명령: `cd apps/web && npm run lint && npm run typecheck && npm run test && npm run build` · `cd apps/web && npm run e2e`(C-6)
- 완료 조건: 녹색 · 전체 E2E unexpected 0·flaky 0 · ① 은 사람의 확인 결과가 기록됨(없으면 "미검증" 그대로) · ③ 의 새 단위 경우마다 가드(조건 지우기 → 빨강) · 강제 경쟁 E2E(F5)가 그대로 초록
- 통합 방법: C-5
- 부가: 진행 메모 C-2 · 덩어리마다 커밋 C-3 · 위험 낮음(② 를 좁히면 모든 Mantine 모달의 Tab — 중간) · 병렬: C-8 FIX-F5 와 순차 · **E2E 독점**
- 결과(D-110): ✅ 14차 완료 — main `964adc2`..`25aada7`(4 커밋, fast-forward — 앱 동작 변화 없음). ① 사람의 결과 없음 → 실제 기기에서 미검증 그대로(§11 F1 행에 소스 읽기가 부분이었음 — R5) · ② 모듈 주석을 코드 그대로(둘째 한계와 그 알려진 경우 — 서버 오류의 포커스, 물러서는 경우, `use-focus-return`), 돌려놓기는 좁히지 않음(Queen 결정 — 사용자가 뒤집을 수 있다) · ③ `laterTabs === 0`·`dialog.contains` 단위 경우(가드로 빨강), `:disabled` 는 관찰할 수 없어 방어로. FE 941. 리뷰 c1 REQUEST_CHANGES(문구) → cycle 2 → c2 APPROVE. 후속 → P8-FIX-F7.

**P8-FIX-F7 — 14차 리뷰 후속(프런트엔드 — 문구만): 포커스 가둠 방어의 주석과 §11** (14차 P8-FIX-F6 리뷰 c2 R1·R2·R3 — D-110)
- 작업 ID: P8-FIX-F7
- 목표: ① (c2 R1 low) 둘째 한계의 알려진 경우에 `ErrorAlert` 의 `focusOnShow` 효과(`WEB/src/components/ErrorAlert.tsx` — 필드에 놓이지 않는 오류, 날짜 입력이 있는 네 대화상자 모두)를 더하고, 포커스가 돌아오지 않는 자리에 폼 오류 알림도 — 모듈 주석과 testing-strategy §11 열린 항목 행 ② (c2 R2 low) "`window` 에 막히지 않고 닿은 Tab 은 가둠이 내보낸 것" 문장을 닫히는 중의 모달(가둠이 이미 꺼짐 — 재검사 예약이 없어 둘째 한계 밖에서는 할 일이 없다)까지 맞게, 머리 주석의 "an open modal"·"The open modal" 도 ③ (c2 R3 info — 선택) §13.9 P8-FIX-F6 가드 표의 줄 번호에 그때의 HEAD 번호를 함께. 주장은 모두 코드 읽기로 표시한다
- 선행: P8-FIX-F6(완료)
- 담당: frontend-engineer
- 수정 가능 파일: `WEB/src/app/focus/focus-trap-recheck.ts`(주석 줄만 — 주석을 뺀 코드는 그대로) · testing-strategy §11·§13.9
- 수정 금지 파일: C-1 · 그 밖 전부(실행 줄·단위 테스트·E2E·대화상자 컴포넌트·`ErrorAlert.tsx` 포함)
- 입력: D-110 · 리뷰 `JF/runtime/reports/T-20261118-070202-44e2/artifacts/review-c2-092058-efdb.json`
- 산출물: 주석·문서 문구
- 테스트 명령: `cd apps/web && npm run lint && npm run typecheck && npm run test && npm run build`
- 완료 조건: 녹색 · 주석을 뺀 모듈이 main 과 같음 · §11·§13.9 밖은 바뀌지 않음
- 통합 방법: C-5
- 부가: 진행 메모 C-2 · 덩어리마다 커밋 C-3 · 위험 낮음 · 병렬: 가능(T26 과 파일이 겹치지 않음 — T26 은 testing-strategy·방어 모듈을 고치지 않는다) · E2E 게이트만
- 결과(D-111): ✅ 15차 완료 — main `606dcfa`·`c36d39a`(2 커밋 — 앱 동작 변화 없음, 주석을 뺀 모듈은 `f608c2d` 와 같음). ① `ErrorAlert` 의 `focusOnShow` effect 를 알려진 경우의 셋째 포커스 이동으로(날짜 입력이 있는 네 모달) ② 나가는 전환 중의 모달 문장·머리 주석 ③ §13.9 가드 표의 뒤 판 줄 번호. 리뷰 APPROVE — 남은 문구 지적(R1 low·R2~R4 info)은 카드 없이 다음에 이 파일을 고칠 때.

**P8-FIX-B10 — 15차 리뷰 후속(백엔드·웹 테스트): `__Host-` 쿠키의 삭제 머리·중복 필터의 무효 만료·업로드 경우 이름·거절된 갱신** (15차 P8-T26 리뷰 R1·R2·R5·R6 — D-111)
- 작업 ID: P8-FIX-B10
- 목표: ① (R1 low) prod 프로필 실제 HTTP 테스트에 삭제 `Set-Cookie`(`Max-Age=0`)의 `__Host-` 속성 단언 — 로그인·가입 회전의 `__Host-XSRF-TOKEN` 지움과 `POST /auth/logout` 의 두 지움 모두 `Secure`·`Path=/`·Domain 없음(이름·속성만 출력, 값은 출력하지 않음) ② (R2 low) `DuplicateCookieFilter` 가 `__Host-` 이름(대소문자 무관)의 비정본 좌표 만료 머리를 만들지 않거나(브라우저가 모두 거부 — 할 일 없음), 그렇게 두되 JavaDoc·로그 문구를 바로잡는다 — 작업자가 고르고 이유를 적는다, 단위 경우 ③ (R5 low) `upload.test.ts` 의 "planted XSRF-TOKEN (production)" 경우를 증명하는 것에 맞게 이름을 바꾸거나 `csrf.test.ts` 경우 4 처럼 배운 뒤 `__Host-` 를 비우는 변형을 더해 배운 이름을 무시하는 가드에서 빨강이 되게 ④ (R6 info) 배운 이름이 있을 때 거절된 갱신이 이름을 바꾸지 않는 단위 경우
- 선행: P8-T26(완료)
- 담당: backend-engineer (+ frontend — ③④)
- 수정 가능 파일: `BT/security/ProductionHostPrefixCookieHttpSecurityTest.java` · `BE/identity/infrastructure/security/DuplicateCookieFilter.java` + `BT/identity/infrastructure/security/DuplicateCookieFilterTest.java` · `WEB/tests/api/{csrf,upload}.test.ts` · `WEB/tests/support/fake-api.ts`
- 수정 금지 파일: C-1 · `ProductionSettingsInitializer`(P8-FIX-B2 ⑫~⑭) · `WEB/src/**`(읽기 규칙은 바꾸지 않는다) · 계약 · `RES/**`
- 입력: D-111 · P8-T26 리뷰 `JF/runtime/reports/T-20261118-121253-6735/artifacts/review-c1-141402-5332.json` · P8-T26 진행 메모
- 산출물: 테스트 + (② 를 고르면) 필터 변경
- 테스트 명령: `cd apps/api && ./gradlew clean build` · `cd apps/web && npm run lint && npm run typecheck && npm run test && npm run build`
- 완료 조건: 녹색 · 새 단언마다 가드(삭제 머리의 `Secure` 빼기 등 → 빨강) · 기존 단언 완화 없음
- 통합 방법: C-5
- 부가: 진행 메모 C-2 · 덩어리마다 커밋 C-3 · 위험 낮음 · 병렬: P8-FIX-B2 ⑤ 와 파일이 겹치지 않음, P8-T02 2단계(업로드 안내)가 `upload.test.ts` 를 고치면 순차 · E2E 게이트만
- 결과(D-112): ✅ 16차 완료 — main `de1e325`·`6fbfae0`. 운영 `__Host-` 쿠키의 지우는 줄(회전·로그아웃) 실제 HTTP 단언(실행으로 본 모양 — CSRF 줄 `Expires` 만, 세션 줄 `Max-Age=0` + `Expires`), `DuplicateCookieFilter` (b) — 문구만, 웹 경우 둘. 리뷰 APPROVE — R1 low → P8-FIX-B11.

**P8-FIX-B11 — 16차 리뷰 후속(백엔드·계약 설명): DB URL 변수 덧붙이기 완화·`sslMode` 공백·쿠키 고정의 남은 소비자·이른 429 문구·잠금 API 직접 테스트** (16차 P8-FIX-B2 리뷰 R1~R5, P8-FIX-B10 리뷰 R1, P8-T02 리뷰 c2 N1·N2·N4·N7 — D-112)
- 작업 ID: P8-FIX-B11
- 목표: ① (B2 R1) `application-prod.yml` 이 JDBC URL 에 끼워 넣는 DB 변수(`TASKFLOW_DB_HOST`·`_PORT`·`_NAME`·`_SSL_CA`)에 `&`·`?`·`#`·`;` 가 있으면 prod 기동 거부(변수 이름만 — 값은 적지 않음) — D-112 의 덧붙이기 경로를 닫는다(URL 통째 덮어쓰기는 그대로 남은 위험) ② (B2 R2) `TASKFLOW_DB_SSL_MODE` 앞뒤 공백 — 드라이버가 받지 않는 값을 통과시키지 않게(쿠키 고정처럼 거부) 또는 전제 검사를 "거부" 로 좁히고 늦은 실패를 적는다 — 작업자가 고르고 이유 ③ (B2 R3) `secure` 를 바꾸는 컨텍스트 매개변수 거부의 가드(항목마다 따로 단언) ④ (B2 R4) `duplicateCookieFilter` 가 검사된 빈(직렬화기·CSRF 저장소)의 이름·`secure` 를 쓰게 ⑤ (B2 R5) `requireInProduction` 의 이름·메시지(쿠키 전용임을), CSRF 속성 이름 상수 한 곳으로 ⑥ (B10 R1) `ProductionHostPrefixCookieHttpSecurityTest` 의 쿠키 지도 단언을 키 집합으로(실패 때 값이 찍히지 않게) ⑦ (T02 c2 N1) 계약 다섯 429 설명과 README §1.3·§2 판정 순서 — 창이 차 있을 때의 429 는 요청 형식 판정(CSRF·인증·경로 ID·본문 검증·Content-Type·multipart) **다음**, 자원 접근 404·역할 403·상태 409·도메인 422(업로드는 파일 형식 415) **앞** ⑧ (T02 c2 N2) "파일을 받기 전" 문구 → "앱이 파일을 옮기고 해시·검사하기 전(컨테이너는 이미 multipart 를 읽었다 — D-052)" (`AttachmentService`·README·테스트 주석) ⑨ (T02 c2 N4) `ProjectAccessService.lockWorkspaceForUpdate` 직접 테스트(없는 프로젝트 → 404, 워크스페이스 행을 잠그지 않음; 트랜잭션 밖 → 예외) ⑩ (T02 c2 N7) `CommentAttachmentService` JavaDoc 의 판정 순서(용량 422·이른 429·세는 429) ⑪ (선택 — B10 R3·R4) `DuplicateCookieFilter` JavaDoc 에 이름 없는 쿠키 출처, `csrf.test.ts` 네트워크 오류 단계 `TypeError` 고정
- 선행: 16차(완료)
- 담당: backend-engineer (⑦ 계약 설명은 Queen 승인 — 설명만)
- 수정 가능 파일: `BE/shared/infrastructure/config/ProductionSettingsInitializer.java`·그 테스트 · `BE/identity/infrastructure/security/{SecurityConfiguration,SessionCookieConfiguration,DuplicateCookieFilter}.java`(④⑤⑪) · `BT/security/{ProductionHostPrefixCookieHttpSecurityTest,ProductionCookieNameContextParameterHttpSecurityTest}.java` · 계약 `contracts/openapi.yaml`(⑦ 다섯 429 설명만) · `docs/api/README.md`(⑦⑧) · `BE/attachment/application/AttachmentService.java`·`BE/task/application/TaskAttachments.java`(주석만 — ⑧) · `BE/project/application/ProjectAccessService.java` 의 테스트(⑨) · `BE/collaboration/application/CommentAttachmentService.java`(JavaDoc 만 — ⑩) · `BT/identity/WriteRateLimitIntegrationTest.java`(주석만 — ⑧) · `WEB/tests/api/csrf.test.ts`(⑪)
- 수정 금지 파일: C-1 · `RES/application-prod.yml`·`application.yml` · 실행 동작을 바꾸는 그 밖의 변경(①②④ 만 기동 조건·빈 연결을 바꾼다) · 마이그레이션
- 입력: D-112 · 리뷰 `JF/runtime/reports/T-20261118-161419-f2a3/artifacts/review-c1-175213-c7b6.json`·`JF/runtime/reports/T-20261118-161419-b0b0/artifacts/review-c1-172701-6805.json`·`JF/runtime/reports/T-20261118-161418-4bb7/artifacts/review-c2-230655-0113.json`
- 산출물: 기동 검사·테스트·문구
- 테스트 명령: `cd apps/api && ./gradlew clean build` · (⑪) `cd apps/web && npm run lint && npm run typecheck && npm run test && npm run build`
- 완료 조건: 녹색 · ①②③④⑥⑨ 마다 가드(검사 빼기 → 빨강) · 계약 드리프트·lint 녹색 · 배포 구성(`deploy/`·compose·env 예시)이 쓰는 값이 거부되지 않음(확인)
- 통합 방법: C-5
- 부가: 진행 메모 C-2 · 덩어리마다 커밋 C-3 · 위험 낮음~중간(①② 운영 기동 조건) · 병렬: P8-T20 2단계·P8-T09 2단계와 파일이 겹치지 않게(배정 때 확인) · E2E 게이트만
- 결과(D-113): ✅ 17차 완료 — main `1f717d5`·`4bff443`·`633046a`·`41a4e52`(cycle 2). ①은 리뷰 c1 R1(주소별 `address=(…)(sslMode=…)`)까지 넓혀 `TASKFLOW_DB_HOST` 허용 목록·`TASKFLOW_DB_PORT` 숫자만으로 닫음, ②~⑪ 끝. 리뷰 c2 APPROVE — 후속(낮음): 배포 파일 둘을 Gradle 테스트 입력으로(`build.gradle`), `NAME`·`SSL_CA` 의 `address=(` 는 드라이버가 닫힌 쪽으로 실패(고정 테스트 없음), 파일 읽기 경로의 가드. **P8-FIX-B11 끝**.

**P8-FIX-B12 — 로그인 없는 multipart 해석 막기 (P8-S-07 — 17차 P8-T20 2단계, D-113)** ✅ 18차 완료(D-114 — D-052 변경은 사용자 승인 2026-11-20)
- 작업 ID: P8-FIX-B12
- 목표: 업로드 두 경로 밖의 multipart 를 해석하지 않는다 — `security-review.md` P8-20 #1 의 사양 그대로: ① `multipart/` 접두사(대소문자 무시)를 **모든 메서드**에서 본다 ② 해석은 **REQUEST 디스패치의 POST**, 정확한 업로드 경로 둘(`/api/v1/tasks/{id}/attachments`·`/api/v1/comments/{id}/attachments` — `{id}` 는 비지 않은 한 마디, UUID 검사 안 함)에서만 ③ 그 밖은 415 `UNSUPPORTED_MEDIA_TYPE` 를 `sendError` 없이(`QueryDecodingFilter`·`ProblemSecurityHandler` 처럼) — 판정 자리는 `FilterChainProxy` 뒤(401·CSRF 403·방화벽 400 먼저) ④ ERROR·FORWARD·INCLUDE·ASYNC 디스패치는 해석하지 않는다(`OncePerRequestFilter` 는 ASYNC·ERROR 를 기본으로 건너뛴다) ⑤ Tomcat 자신의 해석(`Request.parseParameters` → `parseParts(false)`)도 막는다 — `getParameter*`·`getParts`·`getPart` 까지(`QueryDecodingFilter.hasParameterBody` 선례) ⑥ 리졸버 방식을 고르면 REQUEST 디스패치에서 예외를 던져 415 로 이어지게(`isMultipart=false` 는 비 REQUEST 디스패치에서만 — 17차 리뷰 c3 R1) ⑦ 경로 대조가 원래 URI 인지 해독된 경로인지 적는다(리뷰 c3 R4).
- **D-052 변경(승인 필요)**: 업로드 경로 밖의 "multipart 오류가 경로 404 보다 먼저" 를 바꾼다 — `AttachmentUploadLimitHttpIntegrationTest#multipartSizeAndStructureErrorsComeBeforePathErrors` 의 매핑 없는 경로 413 → 415(회귀 ④). 함께 바꿀 것: decision-log D-052·D-076, `application.yml` 64~65 주석, 계약 README §2.2, 그 테스트 JavaDoc. 업로드 경로 둘의 D-052 순서는 그대로.
- 선행: 사용자 승인(D-052 변경) · 17차(완료)
- 담당: backend-engineer
- 수정 가능 파일: `BE/shared/presentation/web/**`(새 필터 또는 리졸버 감싸기) · `BE/identity/infrastructure/security/SecurityConfiguration.java`(등록·순서) · `RES/application.yml`(주석·설정 — C-8) · `docs/api/README.md` §2.2 · `BT/security/Phase8Stage2RequestBodyHttpSecurityTest.java`(현재 동작 고정 셋을 뒤집는다) · `BT/attachment/AttachmentUploadLimitHttpIntegrationTest.java`(④ 와 JavaDoc) · 새 단위 테스트
- 수정 금지 파일: C-1 · 업로드 경로의 판정 순서 · 계약 스키마
- 입력: `security-review.md` P8-12·P8-20 #1 · 17차 리뷰 c2 R1~R7·c3 R1~R4(`JF/runtime/reports/T-20261119-073318-ceec/artifacts/review-c{2,3}-*.json`) · D-052·D-076
- 산출물: 막기 + 회귀(①~④ 뒤집기, 양성 대조 — 로그인한 사용자의 실제 업로드 경로 multipart 는 표지 1, ERROR 디스패치 요청은 0 · 경로가 아닌 방화벽 거부 하나 — `PROPFIND` 같은 확장 메서드나 체인이 읽는 머리 · 공개 actuator 경로 · 표지에 기대지 않는 단위 회귀) + 가드
- 테스트 명령: `cd apps/api && ./gradlew clean build`
- 완료 조건: 녹색 · 가드 · 업로드 경로 D-052 순서 그대로 · 415 응답에 보안 머리·CORP
- 통합 방법: C-5
- 부가: 진행 메모 C-2 · 덩어리마다 커밋 C-3 · 위험 중간(모든 multipart 요청) · 병렬: C-8 `SecurityConfiguration`·yml · E2E 게이트
- 결과(D-114): ✅ 18차 완료 — main `9038574`·`5fb4488`. 업로드 두 경로의 POST REQUEST 디스패치만 해석, 그 밖 415(보안 체인 뒤·`sendError` 없이), 비 REQUEST 디스패치는 `Content-Type` 을 숨기는 래퍼(Spring·Tomcat 해석 둘 다 막음). D-052 는 업로드 경로에서 그대로(사용자 승인 변경). 리뷰 APPROVE — low → P8-FIX-B14.

**P8-FIX-B13 — 대시보드·목록 개수 문장의 계획 고정 (DEF-20261120-01 — 17차 P8-T09 2단계 Queen 재측정, D-113)**
- 작업 ID: P8-FIX-B13
- 목표: ① 프로젝트 대시보드의 상태×담당자 집계(`JdbcTaskQueryRepository.countsByStatusAndAssignee`)에 `FORCE INDEX (ix_tasks__project_id_parent_task_id_parent_depth)`(또는 측정으로 고른 project 접두 인덱스)를 건다 — D-069·D-087 방식, 통계에 기대지 않는다 ② `listTasks` 필터 개수 문장(`page` COUNT)도 같은 방식으로(같은 Queen 실행에서 전체 훑기로 바뀜) ③ `listMyTasks` 항목 문장(인덱스 둘 사이를 오감 — 실제 행 같음)은 측정해서 고정할지 정한다 ④ `RepresentativeScalePerformanceTest` 의 1단계 요청 계획에도 "`tasks` 전체 훑기 없음" 단언(지금은 대시보드 요청만)
- 선행: 17차(완료)
- 담당: backend-engineer (+ database-engineer 측정)
- 수정 가능 파일: `BE/task/infrastructure/persistence/JdbcTaskQueryRepository.java` · `BE/dashboard/application/DashboardQueryService.java`(필요하면 — C-8) · `BT/performance/**` · 해당 통합 테스트
- 수정 금지 파일: C-1 · 마이그레이션(새 인덱스 없음 — 있는 인덱스로) · 계약
- 입력: D-069·D-087·D-113 · testing-strategy §12 "Phase 8 실행 결과 — 2단계" 발견 · `JF/runtime/reports/queen-wave17/perf-queen/reports/*-plans.md`(Queen 실행) ↔ `JF/runtime/reports/T-20261119-073318-1ff4/scratch/perf-run-{A,B}/`
- 산출물: 고정 + 계획 가드(힌트를 빼면 빨강) + perfTest(측정 창)
- 테스트 명령: `cd apps/api && ./gradlew clean build` · `./gradlew perfTest`(측정 창 단독 — C-7)
- 완료 조건: 녹색 · 고정한 문장 모두 계획이 그 인덱스를 쓴다 · NFR-122 그대로
- 통합 방법: C-5 (판정 수치는 Queen 이 다시 잰다)
- 부가: 진행 메모 C-2 · 덩어리마다 커밋 C-3 · 위험 낮음 · 병렬: 측정 창 단독(C-7) · E2E 게이트만
- 결과(D-114): ✅ 18차 완료 — main `a644dfb`·`39039e8`. 목록 개수·대시보드 집계 → `…created_at`, 보드 개수 → `…status_id_position`; Queen 재측정 25/25(전체 훑기 0). 리뷰 R1(선택성 필터) 받아들임 — 후속 후보.

**P8-FIX-B14 — 18차 리뷰 후속(테스트·문구·CI 확인): 게이트 필터 디스패치 유형 고정·B13 문구/단언·예외 있는 OSV 커버리지 실제 실행** (18차 P8-FIX-B12 리뷰 R1·R2·R4·R5, P8-FIX-B13 리뷰 R2·R4·R5·R6, P8-T16 2단계 리뷰 R1~R6 — D-114)
- 작업 ID: P8-FIX-B14
- 목표: ① (B12 R1) `MultipartGateFilterOrderTest` 가 게이트 등록의 `determineDispatcherTypes()` = 다섯 모두를 단언, 하나를 뺀 가드 ② (B12 R4) 핀 ① 에서 거절 하나의 `$.traceId` = `X-Trace-Id`·`$.instance` = 요청 경로, 415 에 `Accept` 머리가 없음을 기록 ③ (B12 R5·R2) JavaDoc — Tomcat 은 앞뒤 공백을 자르고 소문자로도 바꾼다 · `setStatus` 대체는 어느 리졸버도 답하지 않을 때뿐이고, 예외 처리기가 실패하면 기본 리졸버의 `sendError` 로 갈 수 있다(ERROR 디스패치 덮개 때문에 안전) ④ (B13 R2) `JdbcTaskQueryRepository` JavaDoc 의 "가장 빠름" 을 "잡음 안에서 같음, Q12 인덱스를 함께 쓰려고 골랐다" 로 ⑤ (B13 R4) Order 6 요약 줄 "모두" → 실제 개수 N/7 ⑥ (B13 R5) V10 기록의 "고정 안 함" 꼬리표·JavaDoc 바로잡음 ⑦ (B13 R6) 대시보드 계획을 위치가 아니라 이름으로 고르고, 개수 문장 번호로 고정 사용을 확인 ⑧ (T16 R1) 고정한 osv 이미지로 `[[IgnoredVulns]]` 예외가 있는 런타임 잠금 파일 한 벌을 실제로 돌려 커버리지 검사가 통과(또는 바른 이유로 차단)함을 확인하고, ci.yml 주석의 가드 목록에 "예외 + 커버리지" 를 더한다 ⑨ (T16 R2~R6) ci.yml 주석 문구(형식 변화 감지가 exit 1 가드로 옮겨 감, 러너 awk 는 첫 원격 실행에서 확인, `effectiveUntil` 은 날짜 부분으로 비교 — 오프셋 무시, 이미지 크기는 저장소 방식에 따름, 이름만 쓴 태그는 docker.io/library 로 풀린다)
- 선행: 18차(완료)
- 담당: backend-engineer (⑧⑨ devops)
- 수정 가능 파일: `BT/shared/presentation/web/{MultipartGateFilterOrderTest,MultipartGateFilterTest}.java` · `BE/shared/presentation/web/MultipartGateFilter.java`(JavaDoc 만) · `BT/security/Phase8Stage2RequestBodyHttpSecurityTest.java`(②) · `BE/task/infrastructure/persistence/JdbcTaskQueryRepository.java`(JavaDoc 만) · `BT/performance/RepresentativeScalePerformanceTest.java`(⑤⑥⑦) · `.github/workflows/ci.yml`(주석만 — ⑧⑨)
- 수정 금지 파일: C-1 · 동작을 바꾸는 코드(JavaDoc·주석·테스트만) · 계약 · `RES/**`
- 입력: D-114 · 리뷰 `JF/runtime/reports/T-20261120-225611-fb0c/artifacts/review-c1-065112-54b7.json`·`JF/runtime/reports/T-20261120-225611-8340/artifacts/review-c1-003421-0b0d.json`·`JF/runtime/reports/T-20261120-225611-2c19/artifacts/review-c1-002351-a26e.json`
- 산출물: 테스트·문구·실행 기록
- 테스트 명령: `cd apps/api && ./gradlew clean build` · (⑤⑥⑦) `./gradlew perfTest --tests '…RepresentativeScalePerformanceTest…'`(측정 창 — 표적) · (⑧) 고정 osv 이미지 실행 · actionlint 1.7.12
- 완료 조건: 녹색 · ①⑦ 마다 가드 · actionlint 0 · 동작 변화 없음
- 통합 방법: C-5
- 부가: 진행 메모 C-2 · 덩어리마다 커밋 C-3 · 위험 낮음 · 병렬: P8-T18 최종본과 파일 다름 · E2E 게이트만
- 결과(D-115): ✅ 19차 완료 — main `873746f`·`7c0636d`·`68347ca`. ①~⑨ 모두 — 테스트·JavaDoc·주석만(동작 변화 없음), 새 단언마다 가드 빨강, OSV 예외 픽스처 실제 실행 (예외 없음 exit 1 CRITICAL · 예외 있음 exit 0·좌표 88/88 — 공개 픽스처 좌표 하나를 더 보냄, 사용자에게 알림), actionlint 0. 리뷰 APPROVE — low 2·info 4 는 후속 후보(D-115).

**P8-FIX-F8 — 리눅스 러너의 360px 영어 화면 넘침(DEF-20261122-01)** (첫 원격 CI — D-118)
- 작업 ID: P8-FIX-F8
- 목표: 첫 원격 CI 의 e2e 에서 `p8-viewports.spec.ts` 의 폰 360×740 영어 점검 두 곳이 실패했다 — `SCR-12 milestones`(페이지 폭·본문 폭이 360 px 창을 넘음), `SCR-15 a comment`·`SCR-15 an attachment`(NFR-065 "글자 때문에 깨진 컨트롤"). macOS Chromium 에서는 통과한다. ① 리눅스 글꼴에서 재현한다 — Playwright 리눅스 컨테이너 이미지(`mcr.microsoft.com/playwright` 의 설치된 Playwright 와 같은 버전 — 내려받기는 사용자 승인 2026-11-22)의 브라우저 서버에 연결해 그 테스트만 돌린다(연결 방식은 작업자가 확정 — 예: `run-server` + 원격 연결 + 로컬 루프백 노출). 필요하면 CI 실패 보고서의 스크린샷만 본다(트레이스의 네트워크 데이터는 열지 않는다) ② 어느 요소가 넘치는지 찾아 배치를 고친다(줄바꿈 허용·최소 폭·말줄임 등 — 글을 줄이거나 바꾸지 않는다) ③ 리눅스 브라우저와 macOS 둘 다에서 `p8-viewports` 녹색, RTL 녹색
- 선행: 20차(완료)
- 담당: frontend-engineer
- 수정 가능 파일: `WEB/src/features/{milestones,comments,attachments}/**`(화면 배치·그 RTL). 공용 컴포넌트(`WEB/src/components/**`)가 원인이면 BLOCKED 로 보고한다(Queen 이 범위를 정한다)
- 수정 금지 파일: C-1 · `WEB/e2e/**`(점검 함수 `e2e/support/screens.ts` 는 오라클이라 그대로) · 계약 · 백엔드 · i18n 문구
- 입력: D-118 · 실패 출력(팩토리 `runtime/reports/queen-wave20/ci-run-1-failed.log` — 이름·수만) · testing-strategy §11(NFR-065·화면 점검표)
- 산출물: 배치 수정 + 재현·확인 기록
- 테스트 명령: 리눅스 브라우저로 `npx playwright test e2e/p8-viewports.spec.ts`(E2E 표지 — C-6) · `cd apps/web && npm run lint && npm run typecheck && npm run test && npm run build` · macOS `CI=1 npm run e2e` 한 번
- 완료 조건: 두 점검이 리눅스 브라우저에서 고치기 전 빨강 → 고친 뒤 녹색(재현이 가드) · macOS 133 · 동작·문구 변화 없음
- 통합 방법: C-5 + Queen 이 마무리에서 공개 사본으로 원격 CI 를 다시 돌린다(사람 승인)
- 부가: 진행 메모 C-2 · 덩어리마다 커밋 C-3 · 위험 낮음 · 병렬: B15·T27 과 파일 다름 · **E2E 독점**(C-6)

**P8-FIX-B15 — 19차 P8-FIX-B14 리뷰 후속(테스트·주석) + 첫 원격 실행 E4 빈칸의 정보 출력** (B14 리뷰 R1~R6 · E4 — D-118)
- 작업 ID: P8-FIX-B15
- 목표: ① (R1) `RepresentativeScalePerformanceTest` 의 떨어진 JavaDoc(`PROJECT_PREFIXED_CANDIDATES` 위)을 제자리로 ② (R2) ci.yml 이미지 크기 주석 — 러너의 이미지 저장소 방식을 단정하지 않는다(첫 원격 실행 값 api 352,804,594 B · web 14,468,373 B) ③ (R3) "개수 문장 하나" 전제 단언 — 가드로 빨강을 보이거나 전제로 표시 ④ (R4) 게이트 415 에 `Accept` 머리가 없음을 단언으로 고정 + 가드(동작은 그대로) ⑤ (R5) 가드 목록의 "이름이 바뀐 필드" 픽스처는 아직 없다고 주석에 ⑥ (R6) 1단계 요약의 "Q12 … 모두" → 실제 수 N/3 ⑦ (E4) image 잡 "이미지 정보" 단계에 `docker info` 의 저장소 방식·`bash --version` 첫 줄, api 잡 OSV 목록 단계에 awk 의 이름·버전 한 줄을 찍는다 — 판정을 바꾸지 않는 정보 출력만
- 선행: 20차(완료)
- 담당: backend-engineer (+ devops ②⑤⑦)
- 수정 가능 파일: `BT/performance/RepresentativeScalePerformanceTest.java` · `BT/security/Phase8Stage2RequestBodyHttpSecurityTest.java` · `.github/workflows/ci.yml`(주석 + ⑦ 의 정보 출력 줄만)
- 수정 금지 파일: C-1 · 운영 코드 · 계약 · `RES/**`
- 입력: D-118 · 리뷰 `JF/runtime/reports/T-20261121-154620-1c41/artifacts/review-c1-192118-683b.json`
- 산출물: 테스트·주석·정보 출력
- 테스트 명령: `cd apps/api && ./gradlew clean build` · (①③⑥) `./gradlew perfTest --tests '…RepresentativeScalePerformanceTest…'`(측정 창 — 표지) · actionlint 1.7.12
- 완료 조건: 새 단언마다 가드 빨강 · actionlint 0 · ⑦ 은 판정 단계의 동작 변화 없음
- 통합 방법: C-5
- 부가: 진행 메모 C-2 · 덩어리마다 커밋 C-3 · 위험 낮음 · 병렬: F8·T27 과 파일 다름 · E2E 게이트만

**P8-T27 — nginx 앞단 셋: `/api/v1/auth/` 본문 상한 · 느린 연결 · nginx 자체 오류의 problem+json** (L38 · P8-S-02 · P8-S-06 — D-118)
- 작업 ID: P8-T27
- 목표: ① `/api/v1/auth/` 본문 상한(권고 64k — security-review P8-20 #1·C-8; 계약의 인증 요청 최대 크기를 확인해 정한다) — `/api/` 의 2m·업로드 두 경로의 21m 는 그대로, location 매칭 순서를 지킨다 ② 느린 연결(P8-S-02): `client_header_timeout`·`client_body_timeout`(권고 10~15 s), IP 당 `limit_conn` — 값은 Docker Desktop 의 게이트웨이 IP 하나(L9)와 풀스택 E2E 가 막히지 않는 값으로 잰다, 요청 본문 버퍼링은 유지 ③ `/api/` 의 nginx 자체 오류 400·413·502·503·504 → `application/problem+json` 고정 본문(400 `MALFORMED_REQUEST` · 413 `PAYLOAD_TOO_LARGE` · 502·503·504 `INTERNAL_ERROR` — 계약 그대로, 사용자 결정 2026-11-22) + 보안 헤더(`always`), 입력 반사 없음 ④ 문서: `docs/api/README.md` §2(앞단 오류 한 단락)·operations §11·installation 의 해당 줄
- 선행: 20차(완료)
- 담당: devops-engineer
- 수정 가능 파일: `deploy/docker/web/nginx.conf` · `deploy/docker/web/` 아래 새 include·본문 파일(필요하면) · `docs/operations/{operations,installation}.md`(해당 줄) · `docs/api/README.md` §2(한 단락)
- 수정 금지 파일: C-1 · `docker-compose.yml` · 계약 · 백엔드·프런트 코드 · `apps/web/Dockerfile`
- 입력: D-118 · security-review P8-3·P8-9·P8-20 #1·P8-S-02·P8-S-06 행(측정 방식) · release-checklist L9·L10·L20·L38
- 산출물: nginx 설정 + 측정 기록(전후 대조)
- 테스트 명령: `docker build -f apps/web/Dockerfile -t taskflow-web:t27-<덩어리> .`(임시 태그 — 끝나고 지운다) · `docker run --rm --entrypoint nginx taskflow-web:t27-<덩어리> -t` · 사용자 정의 네트워크에서 nginx 만 띄워(P8-S-06 측정과 같은 방식 — 127.0.0.1 의 임시 포트, 끝나고 컨테이너·네트워크 지움) 502·400·413 의 상태·`Content-Type`·본문 `code`·보안 헤더, 느린 머리·본문의 시간 제한, `limit_conn` 초과 응답. **worktree 에서 `docker compose` 를 쓰지 않는다**. 풀스택 E2E 는 Queen 이 마무리에서 main 체크아웃으로(사람 승인)
- 완료 조건: 측정마다 고치기 전·뒤 대조 · nginx 문법 0 · 입력 반사 0 · 정상 요청(정적·API·업로드 21m)은 그대로
- 통합 방법: C-5 + Queen 의 풀스택 E2E
- 부가: 진행 메모 C-2 · 덩어리마다 커밋 C-3 · 위험 중간(모든 요청의 앞단) · 병렬: C-8 nginx 묶음 단독 · E2E: 마무리 풀스택

### 5G.5 순서·병렬 그룹 (동시 작업자 최대 3 — 3번째는 훅이 사람 승인을 묻는다 · E2E 는 C-6 하나)

| 차수 | 카드 (∥ = 동시) | E2E 슬롯 | 선행·비고 |
|---|---|---|---|
| 0 | P8-D03 결정(커밋 방식) | — | 1차는 계획 기본값 B 로 진행(사용자 명시 선택 없음 — D-094 그대로 Proposed) |
| **1차** ✅ | **P8-T07 ∥ P8-T11 ∥ P8-T14** | 각 카드의 팩토리 게이트(직렬) | 2026-11-08 완료 — main `906db1a`(D-095) |
| **2차** ✅ | **P8-FIX-B1** ∥ P8-T10 ∥ P8-T04 | T10(`e2e:render`) · 각 카드 게이트(직렬) | 2026-11-08 완료 — main `570d34e`(D-096). 새로 연 것: D-097(Proposed)·P8-FIX-B2 |
| **3차** ✅ | **P8-T05** ∥ P8-T08 ∥ P8-T20 1단계 (+ 차수 중 **P8-FIX-B3** — HIGH) | 각 카드 게이트(직렬) | 2026-11-08 완료 — main `f5f4865`(D-098) |
| **4차** ✅ | **P8-T25** ∥ P8-T09 1단계(측정 창) ∥ P8-T06 | 각 카드 게이트(직렬) | 2026-11-08 완료 — main `1302297`(D-099). 새로 연 것: D-100(Proposed)·P8-T26 |
| **5차** ✅ | **P8-T15** ∥ P8-T23 | T15(풀스택) · 각 카드 게이트(직렬) | 2026-11-09 완료 — main `832bd2a`(D-101). 새로 연 것: P8-FIX-B4 |
| **6차** ✅ | **P8-T21** ∥ P8-FIX-B2(①~④·⑥~⑧·⑩·⑪) ∥ P8-T17 | 각 카드 게이트(직렬) | 2026-11-10 완료 — main `8c48a31`(D-102). 새로 연 것: P8-FIX-B5 |
| **7차** ✅ | **P8-T13 1단계** ∥ P8-FIX-B4 ∥ P8-FIX-B5 | T13(E2E 독점 — 다른 둘은 게이트만) | 2026-11-10 완료 — main `b87b1a2`(D-103). Firefox·WebKit 내려받기 승인 없음 → 스모크 미검증. 새로 연 것: P8-FIX-B6 |
| **8차** ✅ | **P8-T12** ∥ P8-T16 1단계 ∥ P8-FIX-B6 | T12(E2E 독점 — 다른 둘은 게이트만) | 2026-11-13 완료 — main `a8752dd`(D-104). 주간 사용량 한도로 11-10 → 11-13 멈춤(재개 — 끝난 단계는 다시 하지 않음). 새로 연 것: P8-FIX-B7·P8-FIX-F1·P8-FIX-F2 |
| **9차** ✅ | **P8-FIX-B7** ∥ **P8-FIX-F1** ∥ P8-T22 | FIX-F1(E2E 독점 — 다른 둘은 게이트만) | 2026-11-14 완료 — main `535a814`(D-105). Docker 멈춤(06:43 — `docker desktop restart`, 사용자 승인)·게이트 실패 2(부하 시간 초과 → FIX-F1 cycle 2 / 카드 밖 DEF-20261114-01 → T22 cycle 2 무변경). 새로 연 것: P8-FIX-B8·P8-FIX-F3·FIX-F2 ④ |
| **10차** ✅ | **P8-FIX-F2** ∥ **P8-FIX-B8** ∥ P8-T01 | FIX-F2(E2E 독점 — 다른 둘은 게이트만) | 2026-11-16 완료 — main `31f9d53`(D-106). FIX-F2 리뷰 REQUEST_CHANGES → cycle 3(재시도 2/2)·Queen 세션 한 번 교체(컨텍스트 압축 반복)·사용량 대기 두 번. 새로 연 것: P8-FIX-B9·P8-FIX-F4 |
| **11차** ✅ | **P8-FIX-F3** ∥ **P8-FIX-B9** ∥ P8-T18 | FIX-F3(E2E 독점 — 다른 둘은 게이트만) | 2026-11-17 완료 — main `815fa79`(D-107). FIX-F3 리뷰 R1 medium → cycle 2(재시도 1/2)·T18 리뷰 APPROVE 를 Queen 이 되돌림(AC2) → cycle 2·FIX-B9 게이트 1회차 실패(카드 밖 K-6 en — DEF-20261116-01) → cycle 2 무변경. 새로 연 것: P8-FIX-F4 ⑧⑨(D-108 에서 번호 바로잡음) |
| **12차** ✅ | **P8-FIX-F4**(①~⑨) | FIX-F4(E2E 독점) | 2026-11-17 완료 — main `5a8574d`(D-108). 게이트 1회차 실패(K-2 ko — Mantine 포커스 가둠의 날짜 입력 Tab 경쟁, DEF-20261116-01 과 같은 길) → cycle 2(재시도 1/2)·범위 developer 다섯 + cycle 2 둘(S4 턴 한도 — S4b 가 이음). 새로 연 것: P8-FIX-F5 |
| **13차** ✅ | **P8-FIX-F5**(①~④) | FIX-F5(E2E 독점) | 2026-11-18 완료 — main `5750e4a`(D-109). 게이트 1회차 통과·범위 developer 셋. ① 은 사람의 실기기 확인 대기(미검증). 새로 연 것: P8-FIX-F6 |
| **14차** ✅ | **P8-FIX-F6**(①~③) | FIX-F6(E2E 독점) | 2026-11-18 완료 — main `25aada7`(D-110). 리뷰 c1 REQUEST_CHANGES(R1 medium — 문구) → cycle 2(재시도 1/2, 문구만) → c2 APPROVE·게이트 cycle 2 통과. ① 은 사람의 결과 없음(미검증). 같은 날 사용자 결정 넷(D-092·D-093·D-097·D-100). 새로 연 것: P8-FIX-F7 |
| **15차** ✅ | **P8-T26** ∥ P8-FIX-F7 | T26(E2E 독점 — FIX-F7 은 게이트만) | 2026-11-18 완료 — main `c36d39a`(D-111). 두 게이트 1회차 통과·T26 범위 developer 둘·전체 E2E 1회차 부하 시간 초과 → 한 번 다시 133. Queen 풀스택 확인(prod·nginx 8088 — `__Host-` 쿠키로 실제 로그인). 새로 연 것: P8-FIX-B10·B2 ⑫~⑭ |
| **16차** ✅ | **P8-T02** ∥ P8-FIX-B2 ⑤(+⑫~⑭) ∥ P8-FIX-B10 | 각 카드 게이트(직렬) | 2026-11-18~19 완료 — main `6fbfae0`(D-112). B10·B2 게이트 1회차, T02 리뷰 c1 architecture CONCERNS → cycle 2 → 게이트 통과. 작업자 BLOCKED 둘(부록으로 풂). 새로 연 것: P8-FIX-B11, 남은 위험 D-112 |
| **17차** ✅ | **P8-T20 2단계** ∥ P8-T09 2단계 ∥ P8-FIX-B11 | 각 카드 게이트(직렬 — T09 측정 표지) | 2026-11-19~20 완료 — main `0b3cee8`(D-113). 리뷰에서 돌아온 횟수 T20 2·T09 1·B11 1, 게이트 모두 1회차. 새로 연 것: P8-FIX-B12(P8-S-07 — D-052 변경 승인 필요)·P8-FIX-B13(DEF-20261120-01) |
| **18차** ✅ | **P8-FIX-B12** ∥ P8-FIX-B13 ∥ P8-T16 2단계 ∥ P8-T19 | 각 카드 게이트(직렬 — B13 측정 표지) | 2026-11-20~21 완료 — main `3ea4954`(D-114). 게이트는 모두 첫 실행에 통과. T19 리뷰 3회(Queen 되돌림 1). 새로 연 것: P8-FIX-B14 |
| **19차** ✅ | P8-T18 최종본 ∥ P8-FIX-B14 | 각 카드 게이트(직렬) | 2026-11-21 완료 — main `68347ca`(D-115). 게이트는 모두 첫 실행에 통과. 새 카드 없음(리뷰 low → 후속 후보) |
| **20차** ✅ | **P8-T24** Phase 8 게이트(스킬 `taskflow-release-check` — 체크리스트 최종본 전체, 풀스택 포함) | 단독(E2E 독점) | 2026-11-21 통과(D-116). 미실행·미검증 G10·G15·E4·C6 — 한계 L14·L4·L21. P8-T13 2단계 연기 |
| **21차** ✅ | **P8-FIX-F8** ∥ P8-FIX-B15 ∥ P8-T27 | 각 카드 게이트(직렬) · 마무리 풀스택(main 체크아웃·승인) | 2026-11-22 완료 — main `4548d5b`(D-119). 게이트는 모두 첫 실행에 통과(T27 은 리뷰 3회). 새 카드 없음(리뷰 low → 후속 후보) |
| **v1.0.0** ✅ | 원격 CI 2차 · 태그 · 라이선스 MIT · GitHub Release | 원격 CI 잡 5개(run 45013630852) | 2026-11-22 (D-120). 사용자 결정: 여기서 멈춤 — 후속 후보는 D-119, 남은 한계는 release-checklist (g) |
| 결정 뒤 | ✅ 결정 넷(D-110) — P8-T02 ✅ 16차 · P8-T03 닫음 · P8-T01·P8-T21·P8-T22 완료 · P8-FIX-B2 ⑤ ✅ 16차 · **P8-T26** ✅ 15차 | — | 끝 |
| 후반 | P8-T13 1단계 → P8-T12 · P8-T16 1·2단계 · P8-T09 2단계(← T01·T08 — T03 닫음) · P8-T20 2단계 | T13 → T12 순 | 수정 라운드 P8-FIX-* 는 결함이 나오는 대로 |
| 마무리 | P8-T17 → P8-T18 → P8-T19 → P8-T13 2단계 → **P8-T24** | T19 리허설·T13 2단계·T24 | 다른 작업자 없음 |

- 결정이 늦어지면 "결정 뒤" 줄만 밀리고 나머지는 그대로 진행한다. D-092 를 "연기"로 정하면 T03 은 릴리스 한계(T18)로 옮긴다.
- 세션이 끊기면: `python3 scripts/factory.py task list --open` → 카드 ↔ task 대응(current-status) → `JF/runtime/reports/<T>/progress.md` → `scripts/worktree.sh status taskflow <T>`.

### 5G.6 Phase 8 게이트 (원본 §11 + testing-strategy §13.9 — P8-T24 에서 Queen 재실행)
- **전체 빌드·필수 테스트**: 백엔드 `./gradlew clean build`(실패·건너뜀 0 — ArchUnit·계약 드리프트·응답 스키마·마이그레이션 포함), FE lint 0·typecheck 0·test·build, `perfTest`(NFR-122·123 재측정 — 기록), 계약 89/89(+ 승인된 변경).
- **E2E**: `npm run e2e` 연속 2회(ko·en 전체 — grep 해제 뒤, retries 0·flaky 0·teardown 증거), `npm run e2e:preview`, Firefox·WebKit 스모크(설치 미승인이면 "미검증"), 풀스택 `E2E_BASE_URL=http://localhost:8088`, 키보드 K-1~K-8·뷰포트·17화면 ko/en·axe 전 화면 serious/critical 0.
- **중요 보안 결함 없음**: security-review Phase 8 절 CRITICAL·HIGH 0, 의존성 점검 결과(OSV·`npm audit --omit=dev`).
- **신규 DB 설치·마이그레이션**: 빈 DB → Flyway 전체 → 앱 기동 → E2E 통과(NFR-184), 컨테이너 이미지로 같은 결과.
- **실제 실행 방법 문서화**: 설치·운영·백업/복구 문서의 명령이 실행 기록과 일치, README·CLAUDE.md 갱신.
- **미완성 기능·운영 한계 명시**: release-checklist 의 한계 목록(출처 포함).
- **CI**: 워크플로 명령을 같은 순서로 로컬 실행 + actionlint, 원격 실행은 "미실행".
- **추적성·커버리지**: TS-01~15·E2E-00~13 ↔ AC, 오류 코드 전부 관측(P-21), 불안정 테스트 0, 보안 테스트 가드 기록.
- 판정 수치는 Queen 이 직접 잰 값만 쓴다. 다른 작업자가 없는 시간에 돈다(D-085 E2E-05 시간 위험).

## 5H. Phase 9 작업 카드 — 위키 (v1.0 뒤 첫 기능) — 2026-11-24 상세화

결정 D-123~D-127, 설계 ADR-013, 요구 FR-349~366·NFR-224~233·AC-352~377(`requirements-v1.md` §5.19·§6.13, `acceptance-criteria.md` F19 — 위키 umbrella 의 FR-W·NFR-W·AC-W 와의 대응은 ADR-013 §9). 팩토리 umbrella `T-20261124-085218-793a`(요구사항·계획 산출물은 저장소 밖 `JF/runtime/reports/T-20261124-085218-793a/artifacts/`). 계약 tag `wiki` 15 오퍼레이션, 모두 `x-taskflow-phase: 9` → 계약 누적 89 → 104(D-127). 마이그레이션 **V10 = 위키**. **WBS(별도 umbrella `T-20261124-085218-6bcc`)는 위키 뒤이고 V11** 을 쓴다 — 카드는 §5I(D-128~D-133).

### 5H.1 공통 규칙

- **카드마다 sibling 팩토리 task 하나, 차례로.** 각 카드는 앞 카드의 결과 브랜치에서 시작한다 — 계약·V10·모듈 골격이 뒤 카드에 있도록. 카드마다 developer 한 명(standard 트랙). 기본은 차례로 — W8 만 이웃 카드(W6·W7 — `apps/api`)와 파일이 겹치지 않아(`apps/web`) Queen 이 고르면 따로 된 worktree 에서 겹쳐 돌 수 있다(작업자 수 최소·Gradle·테스트 스위트 한도 때문에 기본값은 아님).
- **크기**: W4·W7·W10 은 L — 작업 세션이 길어지면 다시 나눈다.
- **계약 우선**(CLAUDE.md §7): W2 가 15개를 `planned` 로 넣고, 구현한 카드가 **자기 오퍼레이션만** `implemented` 로 바꾼다. 계약 드리프트 테스트(D-028)는 카드마다 녹색.
- **V10**: 커밋되면 고칠 수 없다 — W3 가 모든 위키 컬럼·제약을 한 번에. W3 는 Queen 이 V10/V11 순서를 확인하기 전에 V10 을 커밋하지 않는다. V10 은 모든 DB(main·내부망 배포)에 V11 보다 먼저.
- **보안**: 보안 규칙마다 부정 테스트, 새 보안 테스트는 가드를 일부러 부숴 빨강을 확인하고 기록(CLAUDE.md §5). 백엔드 테스트는 `csrf()` 대신 `SpaCsrf`(CLAUDE.md §4).
- **의존성**: TipTap·Markdown 패키지는 W10·W13 에서 `npm view` 로 확인한 뒤 정확한 버전으로(D-126) — 확인 전에는 어느 문서에도 버전을 적지 않는다.
- **범위 밖**은 D-123 — 카드가 넓히지 않는다.
- **계획 표시**: `architecture-overview.md` 의 위키 항목에는 "[계획 — 카드 Wn]" 표시가 붙어 있다(overview 표기 줄). 적힌 카드가 그것을 구현하는 변경에서 지운다 — W3: §3.1 `wiki` 행·§3.2 계획 간선(그때 간선 42개 대조에 넣고 다시 센다) · W5: §7.3 L3a · W7: §3.3 위키 경로 행·§3.1 attachment 행 · W14: 머리 갱신 줄·§15 V10/V11 행과 남은 것 전부.
- **허용 목록 표**(ADR-013 §3.5)는 PROVISIONAL — W6 은 그 표대로 만들고, W10 의 직렬화 검사가 맞춘 뒤 확정한다.

### 5H.2 카드 요약

| ID | 목표 | 선행 | 크기 | AC | 주요 파일(계획 — 정확한 이름은 작업자가 보고) |
|---|---|---|---|---|---|
| W1 | 결정·요구사항 문서(D-123~D-127, ADR-013, FR/NFR/AC, 이 절) — 코드 없음 | — | M | AC-352 | `decision-log.md`, ADR-013(새), `requirements-v1.md`, `acceptance-criteria.md`, 이 문서, `architecture-overview.md` |
| W2 | 계약: 위키 15 오퍼레이션·스키마·오류 코드 둘(`planned`) | W1 | M | AC-353 | `contracts/openapi.yaml`, `docs/api/README.md`(§2.2 multipart 예외·§12·§16·§17), `shared/domain/ErrorCode.java`, `apiErrors` ko/en, 오류 코드 소진 매핑 |
| W3 | V10 + wiki 모듈 골격 + ArchUnit 허용 목록 | W2 | M | AC-354·355 | `V10__create_wiki_tables.sql`, `migration/WikiSchemaMigrationTest`, `wiki/domain/**`, `ArchitectureRulesTest`, ADR-001·ADR-002, `architecture-overview.md` §3.1·§3.2, 스키마 명세·ERD, `migration/MigrationHistoryTest`·`migration/SchemaSnapshotTest`, `performance/RepresentativeSeedDatabase`·`RepresentativeScalePerformanceTest`(주석), `database/seed/representative-seed-check.sql`, CLAUDE.md §2 |
| W4 | 백엔드 트리: 목록·생성·조회·이름·이동 | W3 | L | AC-356~359 | `wiki/application`·`infrastructure/persistence`·`presentation/rest`, 계약 상태 5 |
| W5 | 백엔드 휴지통·복원·영구 삭제 + 감사 | W4 | M | AC-360·361 | wiki 계층들, `AuditEventType`, 계약 상태 4(처음 "3" 은 셈 실수 — §5H W5), `architecture-overview.md` §7.3 |
| W6 | 백엔드 본문 저장: 상한 스트리밍 판독 + 허용 목록 + 링크·파일 참조 규칙 | W4 | M | AC-362~364 | `wiki/domain`·`application`·`presentation/rest`, `attachment/application/WikiFileQueryService` + attachment port·`infrastructure/persistence` 의 최소 `wiki_files` 읽기 어댑터, 계약 상태 1 |
| W7 | 백엔드 위키 파일: 업로드·목록·내려받기·미리보기·삭제·영구 삭제 정리 | W5, W6 | L | AC-365~367 | attachment `WikiFileService`·`WikiPageFileTarget`·port·persistence(W6 의 읽기 어댑터를 `JdbcWikiFileRepository` 로), wiki 계층들, `MultipartGateFilter`, `AuditEventType`, ADR-008, `architecture-overview.md` §3.1·§3.3, 계약 상태 5 |
| W8 | 프런트: 내비 항목·경로·API 훅·트리 보기·생성/이름·휴지통 화면 | W5 | M | AC-368 | `MainNavigation.tsx`, `routes.tsx`, `features/wiki/api.ts`·`tree/`, `pages/wiki/`, i18n `wiki`·`nav`, `resources.ts` |
| W9 | 프런트 트리 이동: 포인터 끌기·키보드 단축키·이동 대화상자 | W8 | M | AC-369 | `features/wiki/tree/`, i18n `wiki` |
| W10 | 프런트 편집기 핵심(TipTap): 보기·편집·도구 모음·표·링크·저장/409 | W6, W8 | L | AC-370·371 | `package.json`·lock, `features/wiki/editor/`, `features/wiki/url-policy.ts`, `pages/wiki/`, 스키마 직렬화 공유 픽스처 + 백엔드 검증 테스트, ADR-013 §3.5, D-002 |
| W11 | 프런트 Excel/TSV 표 붙여넣기 | W10 | M | AC-372 | `features/wiki/editor/paste/` |
| W12 | 프런트 파일: 끌어 놓기·붙여넣기·단추 업로드, 커서 위치 링크·인라인 이미지, 페이지 파일 패널 | W7, W10 | M | AC-373 | `features/wiki/files/`·`editor/` |
| W13 | 프런트 Markdown 원문 보기·편집 전환(변환기 승인 — D-126) | W10 | M | AC-374 | `package.json`·lock, `features/wiki/editor/markdown/` |
| W14 | E2E(ko/en)·접근성·보안 검토·문서 마무리 | W9, W11, W12, W13 | M | AC-375~377 | `e2e/e2e-15-wiki.spec.ts`, `e2e/support/*`, `current-status.md`, CLAUDE.md, README, `testing-strategy.md`, `security-review.md`, `docs/api/README.md`, `architecture-overview.md` |

### 5H.3 카드 상세

경로는 저장소 상대, `JF/` 는 §5G 의 팩토리 루트 약어.

- **W1 — 문서**: 결정 다섯(D-123 범위·모델 · D-124 본문 형식·보안 · D-125 위키 파일 · D-126 프런트 의존성 · D-127 계약), ADR-013(ADR-008 형식 + §9 대응표), FR/NFR/AC 항목, 이 절, `architecture-overview.md` 의 wiki 모듈. 코드·계약·마이그레이션·CLAUDE.md 는 바꾸지 않는다. 확인: `grep -c 'D-12[3-7] ·' docs/development/decision-log.md` = 5.
- **W2 — 계약**: tag `wiki` 와 15 오퍼레이션(경로는 D-127 표 — `replaceWikiPageContent` 는 application/json·1 MiB·413, `trashWikiPage` 는 `VersionRequest`, 파일 업로드는 `uploadTaskAttachment` 규칙의 multipart). 스키마 `WikiPageSummary`·`WikiPage`·`WikiDocument`(재귀 — 설명에 허용 목록)·`CreateWikiPageRequest`·`UpdateWikiPageRequest`·`ReplaceWikiPageContentRequest`·`MoveWikiPageRequest`·`WikiTrashEntry`·`WikiFile`. 모두 `planned`·phase 9, 오류 응답은 README §2.2 검사 순서, 권한은 FR-364. `WIKI_MOVE_INVALID`·`WIKI_FILE_REFERENCE_INVALID` 를 계약·백엔드 `ErrorCode`(D-028 enum 일치)·웹 `apiErrors` ko/en·소진 매핑(grep 으로 찾는다)에. `docs/api/README.md` 의 단계 표·§12 phase 규칙("1~8" → 9 는 v1.0 뒤 기능)·§16/§17(코드·권한·한도)·§2.2 의 multipart 예외(D-052 — 지금은 업로드 두 경로)에 POST `/wiki/pages/{pageId}/files`(실제 순서 테스트는 W7). 테스트: redocly lint · `./gradlew test --tests 'com.taskflow.contract.*'` · `npm run typecheck && npm run test`.
- **W3 — V10·골격**: `V10__create_wiki_tables.sql` — `wiki_pages`·`wiki_files` 를 ADR-013 §3.2 그대로(복합 같은 워크스페이스 FK·CHECK·인덱스·D-008 이름·utf8mb4, 저장 키·`content_type` 은 `utf8mb4_nopad_bin`). 빈 MariaDB(Testcontainers) 마이그레이션·제약 테스트. `com.taskflow.wiki` 패키지와 domain(`WikiPage` 값, `WikiTreeRules` — 순환·깊이를 순수 함수로, `WikiTitles` — 정규화)과 단위 테스트. `ArchitectureRulesTest` 의 `MODULES`·`ALLOWED` 에 wiki(→ attachment, workspace, identity, shared), ADR-001 §3.3 표에 같은 줄 — overview §3.2 규칙(표·AR-07·ADR-001·ADR-002 를 함께)대로 ADR-002 의 허용 목록 코드 블록도 같은 변경에서 맞추고, `architecture-overview.md` §3.1 `wiki` 행·§3.2 계획 간선의 "[계획 — 카드 W3]" 표시를 지우며 그림·레벨 표·간선 대조 수를 다시 센다. 스키마 명세·ERD 갱신. **지금 스키마를 박아 둔 테스트·목록도 V10 에 맞춘다**: `migration/MigrationHistoryTest`(V1~V9·실행 9·대상 버전 "9"·테이블 34), `migration/SchemaSnapshotTest`(테이블 34·합계 270·124·70·94), `performance/RepresentativeSeedDatabase.TABLES` 와 `database/seed/representative-seed-check.sql` — 놓친 곳은 `V1~V9`·`34`·테이블 목록을 grep 해 찾는다. `performance/RepresentativeScalePerformanceTest` 주석의 "V10 후보"(D-087·D-099 에서 채택하지 않은 인덱스)는 위키 V10 과 헷갈리지 않게 이름을 바꾼다(동작 그대로). CLAUDE.md §2 모듈 목록에 `wiki`(Queen 소유 파일 — 이 카드 범위로 허용). **V10 커밋은 Queen 의 V10/V11 순서 확인 뒤.**
- **W4 — 트리**: `listWikiPages`·`createWikiPage`·`getWikiPage`(본문 그대로)·`updateWikiPage`·`moveWikiPage`. `JdbcClient`·명시적 SQL·`JdbcValues.utc`. 권한은 `WorkspaceAccessService`(404/403). 구조 변경은 `lockForUpdate(workspaceId)` → 페이지 행 `FOR UPDATE` → 다시 판정, 빽빽한 다시 매기기, 2,000·깊이 10. 이름은 version 검사. 오류 422 `WIKI_MOVE_INVALID`·422 `LIMIT_EXCEEDED`·409 `VERSION_CONFLICT`. 테스트: 접근(비구성원 404 = 무작위 ID, `SpaCsrf`), 순서, 한도, 동시 순환 경쟁(`LockWaits` 지원), 목록 SQL 문장 수(N+1 없음). 5 오퍼레이션 `implemented`.
- **W5 — 휴지통**: `trashWikiPage`(하위 트리를 한 묶음 — `trash_root_id`)·`listWikiTrash`·`restoreWikiPage`(살아 있고 깊이가 맞으면 원래 부모, 아니면 루트)·`purgeWikiPage`(ADMIN/OWNER, 잎부터, 부모가 지워진 다른 묶음은 루트로), 역할 표 FR-364. `AuditEventType` 에 `WIKI_PAGE_TRASHED`·`WIKI_PAGE_RESTORED`·`WIKI_PAGE_PURGED`. W7 이 채울 파일 정리 자리를 영구 삭제에 남긴다. 테스트: 역할 행렬, 깊은 하위 트리, 복원 대체 위치, 감사 행, 원자성(`FailureTrigger`), 가드 깨뜨려 보기 기록. 4 오퍼레이션(`trashWikiPage`·`listWikiTrash`·`restoreWikiPage`·`purgeWikiPage`) `implemented`(처음 글의 "3" 은 셈 실수 — 5 + 4 + 1 + 5 = 15, 카드 W5 가 바로잡음). 구조 변경 잠금(W4 의 생성·이동 + 이 카드의 휴지통·복원·영구 삭제)이 모두 들어갔으므로 `architecture-overview.md` §7.3 L3a 의 "[계획 — 카드 W5]" 표시를 지운다.
- **W6 — 본문 저장**: `replaceWikiPageContent`(ADR-013 §3.6 의 판독 순서 — 상한 스트림 1 MiB + 1 → 413, JSON 아니면 415, 위키 전용 `JsonFactory` 의 `STRICT_DUPLICATE_DETECTION`·깊이·문자열 상한). 허용 목록 스트리밍 검증(§3.5 의 PROVISIONAL 표 그대로 — 유형 이름·허용 부모·내용·속성의 형식·범위·null, 텍스트에만 마크), JSON 중첩 상한 67(Jackson 이 세는 방식에 맞추고 노드 깊이 32 통과·33 거부를 시험), `wiki.domain` 의 URL 규칙(위키 파일 경로 규칙 — §3.7: `/api/v1/wiki/files/` 경로는 정확한 소문자 형식만, 절대 URL·점 조각(한 번 퍼센트 디코드한 뒤 판정 — `%2e`·`.%2e`·`%2e.`·`%2e%2e`, 대소문자 무관)·퍼센트 인코딩 거부 — 무결성 규칙이고 접근 경계는 W7 의 요청마다 권한 검사)·노드/표 개수·정규형 복사, 정규형 `doc` 길이 재확인(1,048,576 바이트 초과 413). 참조 파일 ID(두 형식 모두) 중 옛 본문에 없던 것은 attachment 의 읽기 전용 `WikiFileQueryService.workspaceOf(ids)` 로 같은 워크스페이스인지 → 아니면 422 `WIKI_FILE_REFERENCE_INVALID`. W7 보다 먼저이므로 이 카드가 `WikiFileQueryService` 와 그것이 쓰는 attachment port·`infrastructure.persistence` 의 최소 `wiki_files` 읽기 어댑터를 들인다(W7 이 넓힌다). 판정 순서는 §3.6 — 낡은 version(409)이 무효 참조(422)보다 먼저, 마지막은 version 조건 UPDATE. Jackson 코드는 AR-02 가 허용하는 곳(domain 밖). 테스트: AC-362~364 벡터(위키 파일 경로 벡터·409/422 겹침 포함), 정규형 왕복, 메모리 점검(1 MiB 문서에 트리 없음), 가드 깨뜨려 보기 기록. 1 오퍼레이션 `implemented`.
- **W7 — 위키 파일**: attachment 에 `WikiFileService`·`WikiPageFileTarget`(`CommentAttachmentTarget` 방식 — 트랜잭션 밖 임시 파일·판별·정규화, 트랜잭션 안에서 콜백이 페이지 행을 잠그고 다시 확인, 페이지당 100 판정과 동시 경쟁 테스트, INSERT, 롤백이면 옮긴 파일 삭제), 목록·열기(ADR-008 §3.5 헤더)·소프트 삭제(커밋 뒤 파일 삭제)·페이지 ID 묶음 영구 삭제. `JdbcWikiFileRepository`(W6 의 최소 `wiki_files` 읽기 어댑터를 넓힌다 — `WikiFileQueryService` 이름 그대로), `ActiveStorageKeys`(`activeAmong`·`hasAnyRow`)를 `attachments` ∪ `wiki_files` 로. wiki 에 컨트롤러 다섯(`uploadWikiPageFile`·`listWikiPageFiles`·`downloadWikiFile`·`previewWikiFile`·`deleteWikiFile` — 삭제는 올린 사람 또는 ADMIN/OWNER, 감사 `WIKI_FILE_DELETED`), W5 영구 삭제에 파일 정리 연결. `MultipartGateFilter.UPLOAD_PATH` 에 POST `/api/v1/wiki/pages/{id}/files`(그 테스트와 함께), `ATTACHMENT_UPLOAD_USER` 공유. 테스트: ADR-008 §8 전부를 옮긴 것(AC-365), 고아 정리 안전(AC-366), 영구 삭제의 커밋·롤백(AC-367), 위키 업로드 경로의 multipart 크기·구조 오류와 경로 404 의 실제 순서(W2 가 README §2.2 예외에 더한 줄과 같은지 — 다르면 보고). ADR-008 에 노트. 5 오퍼레이션 `implemented`. 끝나면 `architecture-overview.md` §3.3 위키 경로 행과 §3.1 attachment 행의 "[계획 — 카드 W7]" 표시를 지운다.
- **W8 — 화면 골격**: `MainNavigation` 에 `wiki`(현재 워크스페이스를 따름, 섹션 `/workspaces/:workspaceId/wiki/*`), `routes.tsx` 에 위키 첫 화면·페이지·휴지통 지연 경로. `features/wiki/api.ts`(생성 타입 위 TanStack Query 훅, 상대 `/api/v1` 만), APG 트리 컴포넌트(FR-366 의 역할·속성·키), 항목 동작 메뉴, 인라인 생성·이름(RHF + Zod), 제목 필터, 이동 경로·제목이 있는 페이지 틀(본문 렌더링은 W10). 휴지통 화면(목록·복원·ADMIN/OWNER 영구 삭제·`ConfirmDialog`)과 404 의 `InaccessiblePanel`. i18n `wiki` 네임스페이스 ko/en·`nav.items.wiki`·`resources.ts` 등록. 두 스킴은 Mantine 변수. Vitest + RTL + FakeApi(AC-368).
- **W9 — 트리 이동**: `features/board/use-board-drag.ts` 를 본뜬 `use-tree-drag`(앞·뒤·안 놓을 곳, 잘못된 대상 막기, Escape 취소, 끌기 그림), Alt+Shift+화살표, 이동 대화상자(부모 선택 + 위치). 모두 `moveWikiPage {parentId, afterPageId}` 를 부르고 낙관적 캐시 갱신·되돌리기, 409 면 다시 받기. 이동마다 라이브 영역 알림, 초점은 옮긴 항목에(AC-369).
- **W10 — 편집기**: `npm view` 로 TipTap v3 패키지마다 존재·라이선스(MIT 전제 — 다르면 멈춤)·React 19.3 peer 확인 뒤 정확한 버전 고정(`@tiptap/core`·`react`·`pm`·`starter-kit`·`extension-table`·`extension-image`·`extensions`) — peer 충돌이면 멈추고 묻는다. 확장·옵션 이름은 계획의 이름이므로 고정한 버전에서 확인한다. 공유 스키마 설정(StarterKit 제목 1~6 · Link 는 서버와 같은 벡터의 `url-policy.ts`(위키 파일 경로 벡터 포함)로 `protocols`·`isAllowedUri`, 편집 중 클릭으로 열지 않음, `rel` · 표 확장(계획 이름 TableKit) 크기 조절 끔·셀 안 표 없음 · Image src 는 위키 미리보기 형식, alt 필수). **허용 목록 어긋남 검사**(ADR-013 §3.5): 고정한 스키마의 모든 노드·마크를 한 번씩 담은 문서를 `getJSON()` 으로 직렬화한 공유 픽스처 + 프런트 테스트(노드·마크·속성 키 집합 = §3.5 표) + 백엔드 테스트(서버 검증기가 거부 없이 정규형으로 왕복). 키 집합만이 아니라 값의 범위도 본다 — **클라이언트 정규화**(§3.5: 링크 `rel`·`target`·`class` 는 확장이 고정하고 HTML 에서 읽지 않음, `codeBlock` `language` 는 소문자 또는 `[a-z0-9+#-]{0,32}` 밖이면 null, `alt`·`title` 은 500 자에서 자름)를 스키마에 넣고, `rel`·`target`·`class` 가 든 `<a>`·`language-JSON`·`language-c_cpp` 코드 블록·501 자 `alt`/`title` 의 `<img>` 를 HTML 로 해석한 문서를 공유 픽스처에 더한다(AC-371 — 서버는 범위 밖 값을 고쳐 받지 않는다, AC-363). 맞으면 §3.5 의 PROVISIONAL 을 지우고, 어긋나면 멈추고 보고한다. 읽기 보기 `editable=false`. 편집: 도구 모음(접근 가능한 이름·키보드 로빙)·표 조작·링크 대화상자·명시적 저장(Mod+S)·`ConflictDialog`(초안 유지·최신 불러오기·초안 복사)·저장 안 한 변경 경고(라우터 차단·`beforeunload`)·크기 측정(90% 경고·1 MiB 초과 차단)·저장 404 안내. 내용 CSS 는 두 스킴. `features/wiki` 의 `innerHTML`·`dangerouslySetInnerHTML` 금지 테스트(AC-371). `npm run build` 로 번들 크기를 재 D-002·current-status 에(AC-370·371).
- **W11 — 붙여넣기**: ProseMirror 붙여넣기 플러그인 — `transformPastedHTML` 이 `<style>`·주석·Office 이름공간·class·style 을 걷는다, `<table>` 은 스키마 해석(colspan/rowspan·th), 아니면 TSV 파서(Excel 따옴표·CRLF/LF·채우기·자르기)로 표 Slice(모든 비지 않은 줄에 탭이 있을 때). Mod+Shift+V·코드 블록은 일반 텍스트. 기존 표 안은 `prosemirror-tables` 삽입(늘리기·가로지르는 병합 나누기). 500 × 50 / 10,000 셀 한도 — 넘으면 알리고 바꾸지 않는다. 손으로 만든 Excel 형식 픽스처와 그 출처 목록(테스트 폴더 README 주석), `rel`·`target`·`class` 가 든 링크 하나가 있는 웹 페이지 클립보드 픽스처. 두 픽스처를 붙여넣은 문서를 `getJSON()` 해 W10 의 공유 픽스처에 더하고 백엔드 검증기가 거부 없이 받는지 확인한다(§3.5 클라이언트 정규화) — AC-372.
- **W12 — 파일 화면**: `editorProps.handleDrop`·`handlePaste`(놓은 위치 계산), 숨은 파일 입력이 있는 도구 모음 업로드 단추. `uploadWikiPageFile` 로 차례로(한 번에 최대 10), 진행 자리표시. 성공하면 링크(글 = 파일 이름, href = 내려받기 URL) 또는 미리보기 가능한 이미지면 이미지 노드(미리보기 src, alt = 이름). 오류는 첨부 `upload-errors` 매핑·형식 안내 재사용. 페이지 파일 패널(목록·내려받기·삭제 + 죽은 링크 경고 — 올린 사람 또는 ADMIN/OWNER), 이미지 404 면 alt 글(AC-373).
- **W13 — Markdown**: `@tiptap/markdown`·`marked` 를 `npm view` 로 존재·라이선스(MIT 전제)·peer 확인 뒤 정확한 버전으로(D-126 — 승인됨). 서식 ↔ 고정폭 Markdown 입력란 전환(양방향 변환, 되돌리기 상태가 말이 되게), Markdown 이 담지 못하는 것(병합 셀·밑줄) 감지와 평탄화 경고, Markdown 에서 태어난 링크·이미지는 `url-policy` 를 지난다, Markdown 모드에서 저장하면 먼저 JSON 으로. 펜스 정보 문자열은 §3.5 클라이언트 정규화를 지난다(소문자, 범위 밖이면 null). Vitest 왕복 테스트, 그리고 `JSON`·`c_cpp`·`ts` 펜스와 링크·위키 이미지를 담은 Markdown 에서 만든 문서를 W10 의 공유 픽스처에 더해 백엔드 검증기가 거부 없이 받는지 확인(AC-374).
- **W14 — 마무리**: `e2e/e2e-15-wiki.spec.ts`(기존 두 프로젝트 ko 다크·en 라이트), `e2e/support` API 도우미(워크스페이스·구성원·페이지·파일)와 `e2e/support/files.ts` 픽스처, AC-375 흐름(합성 클립보드 붙여넣기·파일 끌어 놓기 포함)과 트리·보기·편집기·휴지통 axe. 위키 보안 검토(`taskflow-security-review` — XSS 벡터·링크 스킴·붙여넣은 HTML·파일 참조·권한·업로드·고아 정리). `current-status.md`·CLAUDE.md §3 수·README·`testing-strategy.md`(TS 항목·P-12 태그 — 점검 대상은 API·DB·UNIT·UI·E2E·CONTRACT 수준의 위키 AC, AC-352·376·377 은 문서·게이트 확인)·`security-review.md`·`docs/api/README.md` 단계 표·`architecture-overview.md`(머리 갱신 줄·§15 V10/V11 행과 남은 "[계획 — 카드 Wn]" 표시 정리). **실제 Excel(Windows·macOS) 수동 붙여넣기 확인은 사람의 확인 항목으로 남긴다.** 전체 스위트는 한 번(AC-376·377).

### 5H.4 위험 (계획 — 완화는 카드에)

| 위험 | 수준 | 완화 |
|---|---|---|
| 고아 파일 정리(P8-T22)가 `attachments` 의 키만 읽어 정리를 켜면 살아 있는 위키 파일을 지운다 | HIGH(데이터 손실) | W7 이 위키 파일 저장과 `ActiveStorageKeys` 확장을 한 변경에서, AC-366 |
| 허용 목록·링크 규칙·클라이언트 렌더링의 틈 = 앱 오리진의 저장형 XSS | HIGH | 실패하면 닫히는 서버 검증, innerHTML 금지 테스트, 서버·클라이언트 공유 벡터, 가드 깨뜨려 보기, W14 보안 검토 |
| V10 은 고칠 수 없고 V11(WBS)보다 먼저 모든 DB 에 닿아야 한다 | MEDIUM | Queen 이 V10 을 V11 보다 먼저 main 에 합치거나 커밋 전에 번호를 바꾼다. W3 는 처음에 맞게(빠진 컬럼은 V12) |
| 계획 단계에서 확인하지 못한 외부 동작 — TipTap v3 패키지 이름·버전·React 19.3 peer, `@tiptap/markdown` 의 표·병합 셀, 병합 셀이 있는 표에 대한 `prosemirror-tables` 붙여넣기 | MEDIUM | W10 의 `npm view`·스파이크 테스트, W11·W13 이 시험으로 확인하고 다르면 사람에게 |
| Excel 충실도 — 픽스처는 손으로 만든 Excel 형식이고 실제 Excel(Windows·macOS)·Google Sheets·LibreOffice 는 다르다 | MEDIUM | 너그러운 HTML 정규화, TSV 대체, W14 의 사람 수동 확인(열린 확인 항목) |
| jsdom 의 contenteditable·선택·클립보드 동작이 부분적이다 | MEDIUM | 순수 함수(TSV 파서·HTML 정규화·URL 규칙·붙여넣기 → Slice)와 ProseMirror 상태 변환은 단위 테스트, 실제 편집·붙여넣기는 Playwright 의 합성 `ClipboardEvent`/`DataTransfer` |
| 규모 — 카드 약 14개(계약·마이그레이션·새 모듈·편집기·E2E) | MEDIUM | 카드마다 sibling task, W4·W7·W10 은 필요하면 다시 나눈다 |
| 번들 — TipTap/ProseMirror 청크(계획의 대략 추정 120~250 KB gzip, 재지 않음) | LOW~MEDIUM | 지연 위키 경로, W10 이 재고 기록 |
| 구조 변경이 워크스페이스 행을 잠가 같은 워크스페이스의 구성원·팀 작업과 잠깐 직렬화된다 | LOW | 짧은 트랜잭션, W4 테스트로 잰다 |
| 파일 삭제·영구 삭제 뒤 본문의 링크·이미지가 404 | LOW | 파일 패널의 확인 문구, 보기에서 404 이미지는 alt 글 |

### 5H.5 게이트 (W14 — Queen 재실행)

- 팩토리 전체 게이트: 빌드·`./gradlew test`·`npm run test`·lint·typecheck·redocly lint, 위키 15 오퍼레이션 모두 `implemented`, 위키 보안 검토의 열린 CRITICAL/HIGH 0(AC-376).
- `CI=1 npm run e2e` 두 프로젝트 통과(새 `e2e-15-wiki` 포함, 기존 143 그대로)·위키 화면 axe serious/critical 0(AC-375).
- 문서·추적성: AC-377 — P-12 에서 API·DB·UNIT·UI·E2E·CONTRACT 수준 위키 AC 가운데 태그 없는 것 0(DOC·GATE 수준인 AC-352·376·377 은 문서 확인과 게이트 기록으로), overview 의 남은 카드 표시 0 — `grep -c '계획 — 카드 W[0-9]' docs/architecture/architecture-overview.md` 가 0(구체적인 카드 번호만 센다 — 표기 줄·작성 줄의 일반형 "[계획 — 카드 Wn]" 은 걸리지 않는다).
- 열린 사람 확인: 실제 Excel 붙여넣기(W14). 판정 수치는 Queen 이 직접 잰 값만 쓴다.


## 5I. Phase 9 작업 카드 — WBS (v1.0 뒤 둘째 기능) — 2026-12-06 상세화

결정 D-128~D-133, 설계 ADR-014(부록 ADR-009 §3.7·ADR-011 §3.4 "WBS 부록"), 요구 FR-367~380·NFR-234~241·AC-378~393(`requirements-v1.md` §5.20·§6.14, `acceptance-criteria.md` WBS — umbrella 의 ID 와의 대응은 ADR-014 §9), 스토리 US-027·028·036·045·046·056·057. 팩토리 umbrella `T-20261124-085218-6bcc`(요구사항·계획 산출물은 저장소 밖 `JF/runtime/reports/T-20261124-085218-6bcc/artifacts/`). 계획이 쓴 자리표시는 바로잡았다 — D-12x(a)~(f) → D-128~D-133, 계획의 E2E-15(`e2e-15-wbs-hierarchy.spec.ts`) → **E2E-16 `e2e-16-wbs.spec.ts`**(E2E-15 는 위키), umbrella FR/NFR 번호 → 위 저장소 ID. 계약: 새 오퍼레이션 둘(`moveTask`·`getTaskTree`, `x-taskflow-phase: 9`) → 104 → 106, `ErrorCode` 56 → 57(`SCHEDULE_DERIVED`). 마이그레이션 **V11**(V10 = 위키, 이미 main).

### 5I.1 공통 규칙

- **카드마다 sibling 팩토리 task 하나, 엄격히 차례로.** 각 카드는 앞 카드가 main 에 합쳐진 뒤 main 에서 새 worktree 로 시작한다 — 거의 모든 카드가 `contracts/openapi.yaml`·`TaskService`/`Jdbc*Repository`·생성 웹 타입·픽스처·공유 `task.json`/`TaskFilterBar` 를 만져 파일이 겹친다. 카드마다 developer 한 명. WBS-02~WBS-13 은 standard 트랙, WBS-01·WBS-14 는 문서만이라 simple 트랙이 맞다.
- **카드 게이트**: 카드마다 팩토리 게이트(빌드·`./gradlew test`·`npm run test`·lint·typecheck·redocly lint·E2E)가 녹색이어야 다음 카드로 간다. 작업 중에는 카드에 적은 좁은 테스트만 돌리고 전체 스위트는 게이트에서 한 번(테스트 스위트 한도 2 — 이 기계 공유).
- **계약 우선**(CLAUDE.md §7): 계약을 바꾸는 카드가 계약 → 백엔드 → 웹 생성 타입·픽스처·FakeApi → 테스트를 한 변경에서. 새 오퍼레이션은 구현하는 카드가 바로 `implemented` 로 넣는다(`moveTask` WBS-05, `getTaskTree` WBS-08). 응답 스키마에 필수 필드를 더하는 카드는 웹 픽스처를 같은 변경에서 고친다.
- **V11**: 커밋되면 고칠 수 없다 — WBS-02 가 모든 컬럼·제약을 한 번에(빠진 것은 V12). 골격 인덱스 측정(D-130)은 V11 을 병합하기 **전에**. V11 을 Queen 이 순서·내용을 확인하기 전에 커밋하지 않는다.
- **배포 창 — WBS-14 전에는 배포 없음**(D-128 배포 메모): V11 은 WBS-14(WBS 게이트)가 끝나기 전에는 공유·배포 DB — 내부망 서버(:8083), `./gradlew bootRun` 이 쓰는 로컬 개발 DB `taskflow` — 에 적용하지 않고, 그때까지 main 을 배포하지 않는다. WBS-02 와 WBS-06 사이에는 요약 날짜를 아무것도 유지하지 않는데(다단계 생성·이동은 WBS-04·05 부터) V11 은 다시 돌릴 수 없고 WBS-06 뒤에는 `SCHEDULE_DERIVED` 가 손으로 고치는 것을 막기 때문이다. 카드의 테스트·확인은 Testcontainers 와 `taskflow_e2e`(E2E — 매 기동 재생성)만 쓰고, 손으로 보는 확인은 `./gradlew bootTestRun`. WBS-14 뒤 배포할 때는 먼저 서버 DB 를 덤프한다(사람 확인).
- **보안**: 다른 프로젝트 ID(`parentTaskId`·`afterTaskId`·`rootTaskId`)는 잠그기 전 판정(오라클 없음 — D-133), 보안 규칙마다 부정 테스트, 새 보안 테스트는 가드를 일부러 부숴 빨강을 확인하고 기록(CLAUDE.md §5). 백엔드 테스트는 `csrf()` 대신 `SpaCsrf`.
- **동작 변경은 일부러**: `Task.subtasks`·`Timeline.tasks` 순서(E2E-08·09 단언 포함), 부모·자식 의존성 거부, 요약 날짜 읽기 전용, `subtaskCount` 설명 — 바꾸는 카드가 영향받는 기존 테스트를 고치고 목록을 보고한다(약하게 만들지 않는다).
- **새 의존성 없음**(D-132·NFR-240): `apps/web/package.json`·`apps/api` 빌드 파일 diff 0.
- **범위 밖**은 D-128 — 카드가 넓히지 않는다.

### 5I.2 카드 요약

| ID | 목표 (✅ = 끝남 — main 커밋, WBS-14 마무리 2026-12-08 · WBS-15 = 후속 카드) | 선행 | 크기 | AC | 주요 파일(계획 — 정확한 이름은 작업자가 보고) |
|---|---|---|---|---|---|
| WBS-01 | ✅ main `d38fe89` — 설계 기준선: 결정·요구사항·수용 기준·스키마·API 문서(D-128~D-133, ADR-014, 이 절) — 코드 없음 | — | M | AC-393(a) | `decision-log.md`, `requirements-v1.md`, `acceptance-criteria.md`, `user-stories.md`, `docs/api/README.md`, 명세·ERD, ADR-009·ADR-011·ADR-014(새), `architecture-overview.md`(§7.3 L3b), `testing-strategy.md`, 이 문서 |
| WBS-02 | ✅ main `a25cf8d` — V11 마이그레이션과 영속성 맞추기(앱 동작은 그대로) | WBS-01 | M | AC-378·379 | `V11__task_hierarchy_multi_level.sql`, `JdbcTaskRepository`·`JdbcTaskQueryRepository`, `Task`, `TaskActivityCause`, `TaskService`, 계약(`SUBTASK_ROLLUP`), `migration/*Test`, 성능 시드·`RepresentativeScalePerformanceTest`, `database/seed/*`, i18n `activity` ko/en |
| WBS-03 | ✅ main `95c5050` — 깊이와 무관한 하위 트리 연쇄, 계층 잠금 도우미, 의존성 계층 규칙 | WBS-02 | M | AC-382(a)·385(a)·381(b — 연쇄 경로)·381(c — 보관 연쇄)·389(일부 — 보관·복원) | `TaskHierarchyLocks`(새), `TaskService`, `TaskMilestoneLinks`, `TaskDependencyService`, `TaskActivityRecorder`, port, `JdbcTaskRepository`, 계약·README, `TaskSubtreeCascadeIntegrationTest`(새)·`TaskLockOrderIntegrationTest` 외 |
| WBS-04 | ✅ main `1b95435` — 생성·수정의 다단계 부모, 한도, 순환 막기, 상세 조상 | WBS-03 | M | AC-380(a)·381(a)·386(a) | `TaskPolicies`, `TaskHierarchy`(새, domain), `TaskService`, `TaskErrors`, `TaskViewAssembler`·`TaskViews`, `Jdbc*Repository`, rest, 계약·README, `TaskHierarchyTest`·`TaskHierarchyIntegrationTest`·`TaskHierarchyConcurrencyIntegrationTest`(새), `apps/web/tests/**` |
| WBS-05 | ✅ main `b5a7171` — `moveTask`(부모 바꾸기 + 순서 바꾸기) | WBS-04 | M | AC-380(b)(c)·381(b — `moveTask` 경로)·387(일부)·389(일부 — 최상위 다시 매기기) | `TaskService`, `TaskPolicies`, `JdbcTaskRepository`, rest, 계약·README, `TaskMoveIntegrationTest`(새), `HierarchyAccessMatrixSecurityTest`(새)·`SecurityWorld` |
| WBS-06 | ✅ main `912ff12` — 요약 날짜 집계(쓰기 쪽)와 `SCHEDULE_DERIVED` | WBS-05 | M | AC-382(b)·383·385(b)·387(일부)·381(b — 완성)·381(c — 집계 사슬)·389(일부 — 잎 일정 변경) | `TaskRollups`(새), `TaskService`, `TaskStatusArchivingHandler`, `TaskActivityRecorder`, `TaskErrors`, `TaskPolicies`, `shared/domain/ErrorCode`, `JdbcTaskRepository`, 계약·README, `apiErrors` ko/en, `TaskRollupIntegrationTest`·`TaskRollupInvariantTest`(새) 외 |
| WBS-07 | ✅ main `d13057e` — 읽기 모델: 골격, `TaskSummary` 의 `depth`·`wbsCode`·`progress`, WBS 순서 타임라인 | WBS-06 | M | AC-384·386(b)·388(일부)·389(일부) | `TaskTree`(새, domain), `TaskViewAssembler`·`TaskViews`·`TaskQueryService`, port `TaskQueryRepository`, `JdbcTaskQueryRepository`, rest, 계약, `TaskTreeTest`·`TaskViewConsistencyIntegrationTest` 외, `BoardTimelinePerformanceTest`, `apps/web/tests/**` |
| WBS-08 | ✅ main `ff0959b` — `getTaskTree` 와 `rootTaskId`·`leafOnly` 필터 | WBS-07 | M | AC-386(c)·387·388·389(일부) | `TaskQueryService`, `TaskViewAssembler`·`TaskViews`, `TaskFilterSql`, `JdbcTaskQueryRepository`, rest, 계약, `TaskTreeIntegrationTest`(새)·리스트/보드 테스트·`HierarchyAccessMatrixSecurityTest`·`BoardTimelinePerformanceTest`, `apps/web/tests/**` |
| WBS-09 | ✅ main `007d7d0` — 리스트 트리그리드(읽기·접기/펼치기·자식 만들기·상세 이동 경로) | WBS-08 | M | AC-390(a) | `features/tasks/TaskTreeGrid.tsx`·`tree-model.ts`(새), `lib/virtual-rows.ts`(새), `features/tasks/api.ts`·`keys.ts`·`view-search.ts`·`TaskTable.tsx`·`TaskSubtasks.tsx`·`TaskEditForm.tsx`·`TaskFormModal.tsx`, `pages/projects/ProjectTaskListPage.tsx`, `pages/tasks/*`, i18n `task`·`pages` ko/en, 테스트 |
| WBS-10 | ✅ main `1ca2f40` — 트리그리드 편집: 들여쓰기·내어쓰기·이동, 끌어 놓기로 부모 바꾸기 | WBS-09 | M | AC-390(b) | `TaskTreeGrid.tsx`, `use-tree-moves.ts`·`use-tree-drag.ts`(새), `api.ts`·`keys.ts`, i18n `task` ko/en, 테스트 |
| WBS-11 | ✅ main `f5f2e80` — 간트 계층: 들여쓰기·요약 막대·접기 | WBS-10 | M | AC-390(c) | `features/timeline/GanttChart.tsx`·`GanttRow.tsx`·`layout.ts`·`GanttSidePanel.tsx`·`ScheduleDialog.tsx`·`gantt.css`·`api.ts`, `ProjectTimelinePage.tsx`, i18n `timeline` ko/en, `tests/features/timeline/*` |
| WBS-12 | ✅ main `88bb787` — 보드 WBS 표시와 공유 계층 필터 | WBS-11 | S | AC-390(d) | `features/board/BoardCard.tsx`·`api.ts`, `features/tasks/TaskFilterBar.tsx`·`view-search.ts`·`TaskBadges.tsx`, `ProjectBoardPage.tsx`·`ProjectTimelinePage.tsx`·`ProjectTaskListPage.tsx`, i18n `task` ko/en, 테스트 |
| WBS-13 | ✅ main `cc5fe07` — E2E-16·대량 렌더 기록·대표 계층 시드·perfTest 기록 | WBS-12 | M | AC-389·391 | `e2e/e2e-16-wbs.spec.ts`(새), `e2e/support/*`, `e2e/p8-keyboard.spec.ts`, `e2e/render/large-render.render.ts`, `database/seed/representative-seed*.sql`, `testing-strategy.md` |
| WBS-14 | ✅ main `cbf9706`(`T-20261208-090148-0016`) — 계층 경로 보안 검토와 WBS 문서 마무리 | WBS-13 | S | AC-392·393(b) | `security-review.md`, `decision-log.md`, `current-status.md`, CLAUDE.md, README, `testing-strategy.md` §5.6, `docs/api/README.md` §16.4, `architecture-overview.md` §7.3 L3b |
| WBS-15 | 후속 카드(`T-20261208-162758-33a6` — 미커밋, 팩토리 게이트가 판정) — A 개발 전용 `npm audit fix`(사용자 승인) · B 리뷰 후속(WBS-14 R1·R2·R3·R6, WBS-13 R4~R6, WBS-02 R5) · C 문서(D-134 사용자 결정, 수, R5 표기) | WBS-14 | S | 카드 AC(A·B1~B6·C) — 새 umbrella AC 없음 | `apps/web/package.json`·lock(dev), `GanttRow.tsx`, `tree-moves.ts`(+ 배선·i18n `task` ko/en), `e2e/support/ui.ts`·E2E-16·K-9, `LockWaits`·보안/동시성 테스트, `representative-seed-check.sql`·`RepresentativeSeedDatabase`·`RepresentativeScalePerformanceTest`, `SeedHierarchyCheckSqlTest`(새), `ParentFkConcurrencyTest`(이름 바꿈), 문서 |

### 5I.3 카드 상세

경로는 저장소 상대, `JF/` 는 §5G 의 팩토리 루트 약어. "테스트" 는 작업 중 돌리는 좁은 명령이고, 끝에 팩토리 게이트가 전체를 돌린다.

- **WBS-01 — 문서**: 결정 여섯(D-128 범위·모델·한도·V11·연쇄 · D-129 집계 · D-130 형제 순서·코드·골격 · D-131 계약 · D-132 화면 · D-133 잠금 순서), D-017 Superseded·D-018 개정, ADR-014(새 — §9 대응표)와 ADR-009 §3.7·ADR-011 §3.4 부록, FR-367~380·NFR-234~241·AC-378~393·스토리 일곱·용어집, FR-047·048·049·081 개정, 명세 §2.16.1·ERD §2.3.1(V11 설계), README §4.1·§16.4(계획), `architecture-overview.md` §7.3 L3b(계획)와 L2·L3 문구, `testing-strategy.md`(E2E-16 행·§5.6·성능 계획 행), 이 절. 코드·계약·마이그레이션은 바꾸지 않는다. 확인: `grep -cE '^## D-1(2[89]|3[0-3]) ·' docs/development/decision-log.md` = 6, 손댄 표의 열 수 검사.
- **WBS-02 — V11·영속성**: `V11__task_hierarchy_multi_level.sql` — 명세 §2.16.1 그대로(① `wbs_position` + 범위 CHECK, `65,536 × ROW_NUMBER() OVER (PARTITION BY project_id, parent_task_id ORDER BY created_at, id)` 로 채움 ② 부모의 날짜를 `MIN(COALESCE(start_date, due_date))`·`MAX(COALESCE(due_date, start_date))` 로 — 보관되지 않은 부모는 보관되지 않은 자식, 보관된 부모는 `archived_via_parent = 1` 자식(스스로 보관된 자식 빼고)으로, version·`updated_at` 그대로, 활동·알림 없음 ③ 옛 FK·CHECK 둘·인덱스 둘·깊이 컬럼 둘 삭제 ④ 새 인덱스 둘, 새 FK ⑤ `ck_task_activities__cause` 에 `SUBTASK_ROLLUP` — 계약 enum·Java `TaskActivityCause`·ko/en 활동 문구를 같은 변경에서, `ContractEnumAlignmentTest`). 영속성: `parent_depth` 조건(`JdbcTaskRepository`·`JdbcTaskQueryRepository` 의 하위 Task 질의·자식 수 집계·대시보드 집계)을 지우고 `FORCE INDEX` 이름을 새 인덱스로. 생성(형제 맨 뒤)과 부모 변경 때 `wbs_position` 을 쓴다. **앱의 깊이 1 규칙**(`TaskService.requireValidParent`)은 그대로 둔다 — 동작이 아직 바뀌지 않는다. 시드 SQL·성능 시드·`depth`/`parent_depth` 를 넣는 모든 픽스처를 고치고, `DepthGuardConcurrencyTest`(WBS-15 에서 `ParentFkConcurrencyTest` 로 이름을 바꿈) 를 새 DB 가드(같은 프로젝트·자기 참조)로 다시 쓴다. 20,000 Task 성능 시드에서 골격 SELECT 를 EXPLAIN 하고, `status_category` 조회로 30 ms 를 넘으면 병합 **전에** 골격 인덱스를 넓힌다(D-130). V10/V11 순서는 Queen 확인. V11 을 공유·배포 DB(내부망 서버·`bootRun` 의 개발 DB `taskflow`)에 적용하지 않는다(§5I.1 배포 창). 테스트: `./gradlew test --tests 'com.taskflow.migration.*' --tests '*Subtask*' --tests '*PlanIntegrationTest' --tests 'com.taskflow.dashboard.*'`, 그다음 `./gradlew build` 한 번.
- **WBS-03 — 연쇄·잠금 도우미·의존성 규칙**: 데이터는 아직 사실상 깊이 1 이지만 코드는 어느 깊이든 쓴다. ① 새 `TaskHierarchyLocks` — 부모 사슬을 잠금 없이 읽고 조상 → 자손으로 단계마다 한 문장(단계 안 `id` 순) 잠근다(사슬 안정은 WBS-04 의 프로젝트 행 배타 잠금이 보장). 다른 모듈이 쓰는 여러 행 잠금(`TaskMilestoneLinks.lockForLinking`, `lockByIds`)은 (깊이, `id`) 순 — 잠글 행을 잠금 없이 구한 깊이로 묶어 **깊이 단계마다 한 문장**(얕은 단계부터, 한 문장 안은 기본 키 순)으로 `lockByIds` 를 부른다. 여러 깊이를 한 `IN` 목록에 담지 않는다 — 그 문장은 넘긴 순서와 상관없이 기본 키 순으로 잠근다(D-133). `lockByIds` 호출자(`grep -rn 'lockByIds' apps/api/src/main` — 2026-12-06 기준, 카드 시작 때 다시 확인)와 할 일: **깊이 단계마다 잠근다** — `TaskMilestoneLinks.lockForLinking`(여러 행, 호출자는 `projects` 행을 공유로만 쥔다), 그리고 `projects` 행을 배타로 쥐지 않는 다른 여러 행 호출자 모두(앞으로 생기는 것 포함). **면제 — `projects` 행 배타 잠금 아래**(다른 Task 쓰기는 모두 그 행을 공유 잠금하므로 끼어들지 못한다): `TaskStatusArchivingHandler.onWorkflowStatusArchiving`(발행자 `WorkflowStatusService.archive` 가 `FOR UPDATE`)·`TaskMembershipCleanup.onProjectMemberRemoving`·`onProjectMemberRoleChanged`(발행자 `ProjectMemberService.remove`·`removeFromWorkspace`·`changeRole` 이 `FOR UPDATE`). **면제 — 한 행**: `TaskAttachments.lockForAttachmentWrite`·`TaskMilestoneLinks.lockForUnlinking`. `TaskService.lockSelfAndNewParent` 의 두 행(`updateTask` 부모 변경 — 자기·새 부모)은 WBS-04 가 `projects` 행 `FOR UPDATE` 로 바꾼다(D-133 — 그 뒤 배타 잠금 아래, 부모를 바꾸지 않는 수정은 지금처럼 `lockById` 한 행). ② 보관/복원 연쇄를 단계별 걷기로 — 보관은 보관되지 않은 모든 자손(`archivedViaParent=true`, `PARENT_ARCHIVED`), 복원은 복원된 노드를 거쳐 닿는 `archivedViaParent` 자손이고 스스로 보관된 노드에서 멈춤. 단계마다 묶음 UPDATE·묶음 활동 INSERT, 행마다 version+1, 감사 이벤트 하나(그대로). ③ `addTaskDependency` 가 조상–자손 간선을 422 `DEPENDENCY_CYCLE` 로(계약·README 글). 잠금 순서 Javadoc 갱신. 테스트: `TaskArchiveAcceptanceIntegrationTest`, `TaskLockOrderIntegrationTest`(+ 보관 ↔ 일정 변경 ↔ 마일스톤 연결, 50회, 그리고 `LockWaits` 결정적 경우 — 옮겨져 조상 `id` 가 자손보다 큰 A·B(SQL 픽스처)에서 마일스톤 연결 {A, B} ∥ A 의 보관 연쇄, AC-381(c) — WBS-06 이 집계 사슬로 넓힌다), `TaskDependencyIntegrationTest`, `TaskAtomicityIntegrationTest`(연쇄 중간 실패 주입), 새 `TaskSubtreeCascadeIntegrationTest`(더 깊은 트리는 SQL 픽스처 — V11 이 허용). perfTest 시나리오: 2,000 노드 하위 트리의 보관·복원(AC-389 — 기록). **결과(main `95c5050` — WBS-14 가 적음, WBS-03 리뷰 c2 N3)**: 중간 단계 — 부모 변경의 `lockSelfAndNewParent` 는 처음 자기·새 부모를 한 `lockByIds`(`id` 순)로 잠가 마일스톤 연결과 1213 이 났고(cycle 1 리뷰 R1), Queen 결정 R1(a)로 그 두 행을 `TaskHierarchyLocks.lockByDepth`(깊이 단계마다 한 문장)로 잠갔다(`TaskLockOrderIntegrationTest` 에 `LockWaits` 결정적 경우). **WBS-04 가 그것을 대신했다** — 모양 변경의 첫 잠금은 `projects` 행 `FOR UPDATE`, 잠그는 Task 행은 자기 하나(D-133 "구현 결과"). 지금 `lockByDepth` 를 쓰는 곳은 마일스톤 연결뿐.
- **WBS-04 — 다단계 부모**: `TaskPolicies` 에 `MAX_DEPTH = 5`·`MAX_ACTIVE_DESCENDANTS = 1,999`(뿌리를 포함한 하위 트리 ≤ 2,000 = `MAX_VIEW_TASKS`, `MAX_SUBTASKS_PER_PARENT` 200 그대로). 새 순수 domain `TaskHierarchy`(사슬에서 깊이, 하위 트리 높이, 순환·한도 판정 — 단위 테스트). `createTask` 의 부모: `requireWritable`(프로젝트 행 공유) → 잠금 없이 소속 판정(D-071) → `TaskHierarchyLocks` 로 사슬 뿌리..부모 잠금 → 보관·깊이·자식·자손 한도 다시 판정 → 형제 맨 뒤로 삽입. `updateTask` 의 부모 변경: 첫 잠금 `projects` 행 `FOR UPDATE`(D-133 — 이 경로의 `lockByIds` 쌍을 대신), 그다음 순환(새 부모가 자기 하위 트리 안)·깊이(새 부모 깊이 + 1 + 높이 ≤ 4)·한도(자식 200, 자손 1,999 는 하위 트리가 다른 뿌리의 트리로 들어갈 때만 — 옮기는 Task 의 뿌리 = 새 부모의 뿌리인 같은 뿌리 안의 부모 변경은 뿌리의 자손 수가 그대로라 보지 않고, 최상위로 옮기는 것도 보지 않는다, D-128)·의존성 규칙(새로 조상이 될 Task 와 하위 트리 사이 간선 — D-131), 맨 뒤로. 앱의 깊이 1 규칙을 이 카드에서 걷는다. 상세에 `ancestors`(`TaskRef`, 뿌리 → 부모)와 (`wbs_position`, `id`) 순 `subtasks` — `Task` 를 돌려주는 쓰기 응답의 `ancestors` 는 부모 사슬만 읽어 채운다(골격 없음 — D-131). `subtaskCount` = 보관되지 않은 자식. 계약: `createTask`/`updateTask` 설명, `INVALID_PARENT_TASK` 행, `Task.ancestors`(필수), `subtasks` 순서, README 한도 — 웹 타입 재생성·픽스처. 테스트: `TaskHierarchyIntegrationTest`, `TaskCreateIntegrationTest`, `TaskUpdateIntegrationTest`(자손 1,999 인 뿌리 안의 부모 변경은 200·같은 하위 트리를 자손 1,999 인 다른 뿌리 아래로는 422 `LIMIT_EXCEEDED` — AC-380(a)), 새 `TaskHierarchyConcurrencyIntegrationTest`(순환 경쟁·최대 깊이 경쟁, 50회), 보안 부정(다른 프로젝트 부모가 무작위 UUID 와 같은 422 이고 남의 잠금을 기다리지 않음 — `LockWaits`).
- **WBS-05 — `moveTask`**: POST `/tasks/{taskId}/move`, `x-taskflow-phase: 9`, `implemented`, 본문 `{version, parentTaskId, afterTaskId}`(둘 다 null 가능). 판정 순서는 D-131 이 정본: 400 → 404(Task) → 403 → `parentTaskId`·`afterTaskId` 소속 사전 판정(없는·다른 프로젝트 → 무작위 UUID 와 같은 422 `INVALID_PARENT_TASK`, 잠그지 않고 — 잠근 뒤 다시) → `projects` 행 `FOR UPDATE` → 409 `PROJECT_ARCHIVED` → 409 `TASK_ARCHIVED` → 409 `VERSION_CONFLICT` → 트리 규칙(422 `INVALID_PARENT_TASK` — 자기 자신·순환·깊이·대상 부모의 보관되지 않은 자식이 아닌 `afterTaskId`(위치 `afterTaskId`)·`afterTaskId` = `taskId` · 409 `PARENT_ARCHIVED` · 422 `LIMIT_EXCEEDED` — 부모가 바뀔 때만, 자손 1,999 는 하위 트리가 다른 뿌리의 트리로 들어갈 때만(같은 뿌리 안의 이동·최상위로 옮기기는 보지 않음 — D-128) · 422 `INVALID_PARENT_TASK` — 의존성 규칙) → 같은 자리(같은 부모, `afterTaskId` = 보관되지 않은 바로 앞 형제)면 아무것도 안 함(200, version 그대로 — D-055). 같은 자리는 보이는(보관되지 않은) 순서로 정한다 — 그 둘 사이에 보관된 형제가 있어도 아무것도 안 하므로, 그 형제를 나중에 복원하면 둘 사이에 보일 수 있다. 자리는 D-130: 형제는 보관 포함·옮기는 Task 빼고, (`wbs_position`, `id`) 순(같은 값 합법), `afterTaskId` 뒤 = 다음 형제와의 가운데 값(내림)·마지막 형제 뒤 = 최댓값 + 65,536·null = 첫 형제 − 65,536(형제 없으면 65,536). 정수가 없으면(간격 0·1) 그 형제 묶음 **전체**를 (`wbs_position`, `id`) 순서로 65,536 × 순위로 다시 매긴 뒤 놓는다(`wbs_position` 만, version·활동 없음) — 부모 아래는 ≤ 200 행, 최상위 묶음은 상한 없음(수용). 부모가 바뀌면 활동 UPDATED/`PARENT_TASK`·version+1, 순서만이면 version+1·활동 없음, 자손 행은 그대로. `Task` 반환. README §16.4 와 §17.3 E-3 행(`afterTaskId` = `taskId`)을 같은 변경에서. 새 계층 접근 행렬 테스트(VIEWER 403, 비구성원 404, 보관된 프로젝트 409)와 계약·README·오류 표. 테스트: 새 `TaskMoveIntegrationTest`(들여쓰기·내어쓰기·순서 조합, `afterTaskId` 뒤·null = 맨 앞·마지막 뒤, 보관된 형제를 이웃으로 셈, 같은 값 두 형제 사이에 놓으면 묶음 전체 다시 매김, 하위 트리가 따라옴, 같은 자리는 아무것도 안 함, 낡은 version + 다른 프로젝트 부모는 422, `afterTaskId` = `taskId` 422, 자손 1,999 인 뿌리 안의 하위 트리 이동은 200·같은 하위 트리를 자손 1,999 인 다른 뿌리 아래로는 422 `LIMIT_EXCEEDED` — AC-380(b)(c)), 보관·생성과의 경쟁 50회. perfTest 시나리오: 대표 규모 20,000 Task 프로젝트에서 최상위 묶음 다시 매기기를 일으키는 `moveTask`(AC-389 — 기록, NFR-238). 레이트 리밋 키는 붙이지 않고 WBS-14 판단에 맡긴다(D-131).
- **WBS-06 — 날짜 집계**: 새 `TaskRollups` 를 요약의 입력을 바꾸는 모든 쓰기(부모가 있는 생성·일정 변경·이동(옛·새 사슬)·보관·복원)가 부른다 — 상태 보관에 따른 이동은 날짜를 바꾸지 않는다. 복원은 복원된 하위 트리의 요약을 아래에서 위로(가장 깊은 복원 단계부터 복원된 노드까지) 먼저 다시 계산하고 그다음 조상 사슬(잠금은 이미 쥔 사슬 → 자기 → 자손 그대로 — D-129). 잎이 요약이 되면(첫 자식) 자식들의 범위, 날짜 있는 자식이 없으면 null. `TaskHierarchyLocks` 가 사슬을 잠근 뒤 아래에서 위로 조상마다 보관되지 않은 자식에 대한 집계 한 문장(부모 인덱스 `FORCE INDEX`). 다를 때만 시작/마감을 쓰고 version+1·새 `updatedAt`·활동 UPDATED `START_DATE`/`DUE_DATE`(원인 `SUBTASK_ROLLUP`). 구간 계산은 `TaskPolicies` 의 순수 코드(날짜 하나 = 하루, 날짜 없음 무시)와 단위 테스트. 요약에 날짜를 보낸 `updateTask`/`changeTaskSchedule` → 422 `SCHEDULE_DERIVED`(필드가 본문에 있으면 — 값이 지금과 같아도): 공유 `ErrorCode`·계약 `ErrorCode` 와 표·ko/en `apiErrors`·소진 매핑(D-028). 부모가 있는 Task 의 일정 변경은 이제 자기보다 사슬을 먼저 잠근다. 테스트: `TaskScheduleChangeIntegrationTest`(같은 값도 422), 새 `TaskRollupIntegrationTest`(생성·이동 옛/새 사슬·보관·복원, 복원된 하위 트리의 낡은 요약 — AC-382(b), 잎이 요약이 됨, 집계가 알림 행을 만들지 않음 — AC-383), `TaskPoliciesTest`(구간 계산 — 날짜 없는 첫 자식이면 null), 새 무작위 `TaskRollupInvariantTest`(≥ 500 연산, 다시 계산한 값과 비교), `TaskCountsConsistencyIntegrationTest`(요약의 지연·임박), 요약의 마감 알림 경우 하나, `TaskLockOrderIntegrationTest` 의 `LockWaits` 경우를 집계 사슬로(AC-381(c)), P-21 오류 코드 보고. perfTest 시나리오: 깊이 4 잎 일정 변경 p95 < 200 ms(AC-389).
- **WBS-07 — 읽기 모델**: 프로젝트 범위 응답마다 골격 문장 하나(D-130 — 골격 인덱스 `FORCE INDEX`) → 순수 domain `TaskTree`(전위·깊이·WBS 코드·보관되지 않은 자식 수·잎/요약 집합·진척). 자식 수가 프로젝트 화면의 `activeSubtaskCounts` 를 대신하고 대시보드 경로는 그대로. `TaskSummary` 에 `depth`·`wbsCode`·`progress`(필수, nullable) — `listTasks`·`getBoard`·`getTimeline`·`getTask` 가 골격에서 채우고 대시보드 투영은 null. `Task` 를 돌려주는 쓰기 응답(생성·수정·일정 변경·이동·보관·복원)은 골격을 읽지 않고 사슬만 읽는 문장으로 채운다(D-131 — `wbsCode` 는 단계마다 앞선 보관되지 않은 형제 수, `progress` 는 하위 트리 집계). `Timeline.tasks`: id 만 거른 문장 → 전위 정렬 → 앞 2,000 → 행 문장, 잘림은 전위 앞부분(간선·경고 그대로). 계약: `subtaskCount`·`Timeline` 순서 글, 웹 타입 재생성·픽스처. 테스트: `TaskViewConsistencyIntegrationTest`, `TaskTimelineIntegrationTest`, `TaskBoardIntegrationTest`, `TaskListIntegrationTest`, `TaskViewLimitIntegrationTest`, `ListSqlStatementCountIntegrationTest`(20·100·2,000 에서 같은 수 — 쓰기 응답 `changeTaskSchedule`·`moveTask` 포함, AC-388), `BoardTimelinePerformanceTest` 의 5단계 시나리오와 계획 가드, `RepresentativeScalePerformanceTest` 힌트 목록, 깊이 4 잎 일정 변경 시나리오를 응답 필드와 함께 다시. `./gradlew perfTest` 한 번.
- **WBS-08 — `getTaskTree`·필터**: GET `/projects/{projectId}/task-tree`, VIEWER 이상, `implemented`. `listTasks` 와 같은 필터(정렬·페이지·`archived` 없음) + `rootTaskId`·`leafOnly`, 응답 `TaskTree {projectId, today, nodes: TaskTreeNode[](목록 항목 + matched), truncated}`. 필터 없음 = 활성 트리의 전위 앞부분(2,000), 필터 있음 = 맞는 노드 + 조상(`matched=false`)을 전위로 — 상한 2,000 은 같고 맥락 행도 센다(넘으면 전위 앞부분·`truncated`). 공유 필터는 `TaskFilterSql`(`listTasks`·`getBoard`·`getTimeline`·`getTaskTree`). `rootTaskId` → `id IN (골격의 하위 트리)` — 없는·다른 프로젝트는 빈 결과(오라클 없음). `leafOnly` → 부모 인덱스 `FORCE INDEX` 의 `NOT EXISTS`(D-069 P5-S-05). 엄격한 불리언 매개변수(D-069 P5-S-03). 계층 접근 행렬에 `getTaskTree`. 테스트: 새 `TaskTreeIntegrationTest`, 리스트·보드·타임라인 테스트의 필터 경우, 문장 수·계획 가드, `BoardTimelinePerformanceTest` 트리 시나리오.
- **WBS-09 — 리스트 트리그리드**: 새 `features/tasks/TaskTreeGrid.tsx`·`tree-model.ts`(노드 + 접힌 집합 → 보이는 행, 키보드 모델)와 작은 일반 `lib/virtual-rows.ts` — `features/timeline` 은 건드리지 않는다. D-132 의 키 지도(↑ ↓ → ← Home End Enter)·ARIA(`aria-level` = 깊이 + 1, `aria-setsize`/`posinset`, 요약에 `aria-expanded`, 가상화 아래 `aria-rowcount`/`aria-rowindex`)·열(WBS 코드·제목 들여쓰기·상태·담당자·우선순위·시작·마감·진척 글 + 막대). `ProjectTaskListPage` 에 `mode` tree(기본)/flat(URL — `view-search.ts`), 평평 모드 = 지금 표 + WBS 코드 열. 잘림 안내, 맥락 행 표시. 행 메뉴 "하위 추가"(5단계에서 숨김)는 있는 폼에 `parentTaskId`. `TaskSubtasks` 가 어느 단계에서든 자식을 보이고 더한다. 폼은 요약 날짜를 읽기 전용 + `SCHEDULE_DERIVED` 설명으로 보이고 보내지 않는다, 상세는 조상 이동 경로. i18n ko/en. 테스트: `tree-model`·`TaskTreeGrid` 키/ARIA·페이지 모드 URL 왕복 Vitest, 좁은 `npx playwright test e2e-02 e2e-05` 로 리스트 흐름 확인.
- **WBS-10 — 트리그리드 편집**: Alt+Shift+→/←/↑/↓ 와 행 메뉴의 들여쓰기·내어쓰기·위/아래 — 클라이언트가 `moveTask` 로 조립(들여쓰기 = 앞 형제의 마지막 자식, 내어쓰기 = 옛 부모 뒤, 이동 = 이웃의 `afterTaskId`). 마우스 끌어 놓기: 앞/안/뒤 표시, 5 px 문턱, Esc 취소, 자동 스크롤, 링크·단추에서 시작 안 함(보드 규칙 — D-068), 포인터 방식. 낙관적 갱신 + 409/422 되돌리기와 서버 이유. 라이브 영역 알림 — 날짜 있는 잎이 이동으로 요약이 되어 날짜가 자식 범위(또는 빈 값)로 바뀌면 그것도 알린다(D-129·D-132), 초점은 옮긴 행. VIEWER 는 편집 수단 없음. `refreshTaskViews` 무효화에 트리 쿼리 키. 테스트: 이동 조립(첫 형제 들여쓰기·최상위 내어쓰기·깊이 5 막기)·끌기 상태 기계·되돌리기·잎이 요약이 될 때의 알림 Vitest.
- **WBS-11 — 간트 계층**: 행은 서버 전위 순서, 들여쓰기와 제목 칸의 WBS 코드. 요약 막대(대괄호 모양 + 진척 채움 + 글, 끌기·크기 조절 손잡이 없음), Enter/Space 는 `ScheduleDialog` 대신 읽기 전용 대화상자(파생 날짜·진척·Task 링크). 요약 행마다 접기/펼치기(`aria-expanded`, 지금 그리드와 같은 키 규칙), 접힌 자손은 가상화 행에서 빠지고 끝이 숨은 화살표는 그리지 않음, 경고 목록 그대로. 일정 없는 Task 패널에 코드. `gantt.css` 에 다크·라이트 요약 막대 CSS 변수(D-121 토큰), 대비 확인(NFR-235). 테스트: 레이아웃(요약 기하·접힌 보이는 범위·화살표 거르기)·`GanttRow` 접근 이름·요약 끌기 없음 Vitest, 좁은 `npx playwright test e2e-08 e2e-09`(순서가 바뀐 단언은 이 카드가 고친다).
- **WBS-12 — 보드·공유 필터**: `BoardCard` 에 WBS 코드, 요약 카드에 "요약" 배지와 진척 글(`TaskBadges`). 리스트·보드·타임라인이 함께 쓰는 `TaskFilterBar` 에 최상위 노드 고르개(`rootTaskId` — 선택지는 트리 쿼리의 최상위 Task)와 잎만 토글 — URL(`view-search.ts`)에 남고 지금의 잘못된 주소 검사(D-068)를 지난다. 세 페이지가 그대로 넘긴다. i18n ko/en. 테스트: `BoardCard`·`TaskFilterBar`·`view-search` 왕복 Vitest, 좁은 `npx playwright test e2e-07`.
- **WBS-13 — E2E·기록**: 새 `e2e/e2e-16-wbs.spec.ts`(ko 다크·en 라이트 두 프로젝트, axe — AC-391, `testing-strategy.md` §5.6 의 흐름), `p8-keyboard.spec.ts` 에 트리그리드 키. `e2e/render` 에 2,000 행 트리그리드와 요약이 있는 간트 기록(기록이지 게이트가 아님). 대표 시드에 다단계 계층(시드 + 확인 SQL, 집계 일치 질의 포함). perfTest 한 번 돌려 수치를 성능 보고에(AC-389 — 최상위 `wbs_position` 다시 매기기 기록 포함). `testing-strategy.md` 수(E2E 147 → 147 + 새것) 갱신. `cd apps/web && CI=1 npm run e2e` 한 번, `cd apps/api && ./gradlew perfTest` 한 번(스위트 한도).
- **WBS-14 — 마무리**: 계층 경로에 `taskflow-security-review` — 다른 프로젝트 ID(`parentTaskId`·`afterTaskId`·`rootTaskId`)의 잠금 대기·존재 오라클, IDOR, 순환·깊이 경쟁, 연쇄 크기(한도 안의 DoS), `moveTask` 쓰기 레이트 리밋(다른 Task 쓰기처럼 셀지 — P8-T02), 엄격한 쿼리 불리언. 결과는 `security-review.md`. D-128~D-133 에 잰 수치를 적고 "계획" 표시를 정리(ADR-014·ADR-009 §3.7·ADR-011 §3.4 부록·`architecture-overview.md` §7.3 L3b·명세 §2.16.1·ERD §2.3.1·README §16.4·`testing-strategy.md` §5.6). 이 게이트가 끝나야 V11 을 담은 main 을 배포할 수 있다(§5I.1 배포 창 — 먼저 서버 DB 덤프). `current-status.md`·CLAUDE.md 의 검증된 수(백엔드 테스트·vitest·E2E·perfTest)·README 기능 목록. 문서만 — 발견이 고침을 요구하면 고침 카드를 따로. **결과(이 카드 `T-20261208-090148-0016` — 2026-12-08, 미커밋)**: A1 보안 검토(`security-review.md` WBS14-1~6) — 열린 CRITICAL/HIGH/MEDIUM 0, LOW WBS14-S-01(복원의 부드러운 자손 한도)·S-02(`moveTask` 레이트 리밋 없음 — D-093 ① 과 같아 넣지 않음)는 수용·사용자 결정 대기(D-134 → 2026-12-08 사용자 결정: 둘 다 그대로 — WBS-15 가 적음), 새 보안 3 클래스 8 테스트(가드 GB1~GB8 빨강 확인) · A2 웹 후속 — WBS-13 리뷰 R1(`GanttRow` pointercancel + `CANCEL_GRACE_MS` 500 — DEF-20261113-04 단언 그대로)·R2(2,000 노드에서 잘린 트리의 최상위 이동 막기 'truncated' — WBS-15 가 규칙을 고침, D-132)·주석, 웹 테스트 1798 → 1807 · B1 설계 문서 — D-128~D-133 "구현 결과"(잰 수치·커밋)·D-134·ADR-011 §3.4 부록·ADR-014 §8·요구사항·수용 기준·명세 §2.16·ERD·`docs/api/README.md` §4·§16.4 · B2 운영 문서 — `current-status.md` "WBS 카드" 절·CLAUDE.md §3(백엔드 2785 / 300 클래스·vitest 1807 / 110 파일·E2E 151·perfTest 36 / 9 클래스 — 개발 실행 수, 게이트가 다시 잰다)·README 기능 줄·`testing-strategy.md` §5.6(태그 없는 WBS AC 0)·§6.9·깊이 1 잔재·ADR-009 §3.7·`architecture-overview.md` §7.3 L3b "계획" → "구현"·`security-review.md` WBS14-4(전체 `npm audit` 의 dev 전용 critical 1·moderate 7 — 사용자 결정, 열림 → WBS-15 가 고침). 배포는 사용자 보류 — V11 은 서버 DB 덤프와 사용자의 진행 결정 뒤(§5I.1).
- **WBS-15 — 후속 카드**(`T-20261208-162758-33a6` — 2026-12-08, base `cbf9706`, 미커밋): 사용자 결정(2026-12-08)과 리뷰 후속. **A** 개발 전용 `npm audit fix`(사용자 승인 — `cross-spawn` 7.1.2, `typescript-eslint` 8.75.0·`minimatch` 11.0.11): `npm audit` 8 → 0, `--omit=dev` 0, 운영 의존성 그대로(D-002). **B-web** WBS-14 리뷰 R2(`GanttRow` 가 누른 포인터의 `pointerId` 만 들음)·R3(잘린 트리의 최상위 이동 규칙 — 보이는 최상위끼리 순서 바꾸기 허용, 마지막으로 보이는 최상위의 ↓·최상위로 들이는 이동만 새 이유 `truncatedTop`, D-132)·R6(`GanttRow` 유예 중 언마운트·잎 막대 테스트), WBS-13 리뷰 R6(`apiRequestsInFlight` → `e2e/support/ui.ts`). **B-backend** WBS-14 리뷰 R1(`LockWaits.maxUntilDone` 200 ms 표본·`@@innodb_lock_wait_timeout` > 15 초 단언)·R6 문서 확인(README §4 가 맞음 — 가리키는 곳만 §2.2 → §4), WBS-13 리뷰 R4·R5(시드 검사 ② 아홉째 규칙·시드 모양 단언·새 `SeedHierarchyCheckSqlTest`), WBS-02 리뷰 R5(`DepthGuardConcurrencyTest` → `ParentFkConcurrencyTest`). **C** 문서 — D-134 사용자 결정 둘(S-01 그대로·S-02 는 D-093 ① 그대로)·D-132·D-002, `security-review.md`·`testing-strategy.md`·`current-status.md`·CLAUDE.md §3, "최상위 18,000 묶음(17,999 행 다시 매기기)" 표기(WBS-14 리뷰 R5 — R4 는 WBS-14 커밋으로 해당 없음). 개발 실행 수(게이트가 다시 잰다): 백엔드 2786 / 301 클래스 · vitest 1822 / 110 파일 · E2E 151 그대로(e2e-16·K-9 만 26/26) · perfTest 36 / 9 클래스 그대로(`RepresentativeScalePerformanceTest` 만 15/15). 배포는 사용자 보류 그대로(§5I.1).

### 5I.4 위험 (계획 — 완화는 카드에)

| 위험 | 수준 | 완화 |
|---|---|---|
| 교착: 위에서 아래로 잠그는 경로(보관 연쇄·집계 사슬)와 `id` 순 경로(마일스톤 연결·`lockByIds`)가 만난다 — 옮겨진 Task 는 조상 UUIDv7 이 자손보다 클 수 있어 1213 → 500 | HIGH | `TaskHierarchyLocks` 하나, 여러 행 잠금은 (깊이, `id`) — 깊이 단계마다 한 문장(한 `IN` 목록 금지), 모양 변경은 프로젝트 행 배타, 50회 잠금 순서 테스트와 `LockWaits` 결정적 경우(AC-381(c)), ADR-011 §3.4 부록(D-133) |
| 집계 어긋남: 한 쓰기 경로라도 다시 계산을 빠뜨리면 저장된 요약 날짜가 틀린다 | HIGH | `TaskRollups` 한 진입점, 무작위 불변식 테스트(≥ 500 연산), `representative-seed-check.sql` 일치 질의 |
| V11 이 기존 부모의 날짜를 활동 행 없이 덮어쓴다 — 배포된 DB 를 포함해 사용자에게 보인다 | MEDIUM | 사용자 결정(Q1)·릴리스 노트, 보관된 부모도 채움(복원 뒤 낡은 날짜 없음), 배포 전 서버 DB 덤프(사람 확인) |
| 배포 창: WBS-02(V11)~WBS-06(집계) 사이에는 요약 날짜를 아무것도 유지하지 않는다 — 그 사이 배포되거나 공유 DB 에 V11 이 닿으면 저장된 요약 날짜가 틀어지고 V11 은 다시 돌릴 수 없다 | MEDIUM | WBS-14 전에는 V11 을 공유·배포 DB(내부망 :8083·개발 DB `taskflow`)에 적용하지 않고 main 을 배포하지 않는다, 테스트는 Testcontainers·`taskflow_e2e` 만(§5I.1, D-128) |
| 최상위 `wbs_position` 다시 매기기에 상한이 없다 — 같은 자리로 약 16번 옮기면 최상위 묶음 전체(20,000 Task 프로젝트면 수천 행)를 `projects` 배타 잠금 아래 다시 쓴다 | MEDIUM | 수용(Queen — 검토 R4): 부모 아래 묶음은 ≤ 200 행, perfTest 가 대표 규모에서 기록(NFR-238 — WBS-05·WBS-13), 수치가 나쁘면 WBS-14 가 고침 카드를 제안 |
| version 이 잦아짐: 자식이 바뀌면 요약 version 이 올라 요약 편집이 409 를 더 본다 | MEDIUM | 실제로 바뀔 때만 올림, `ConflictDialog` 가 이미 다룸(D-129 — 올리지 않는 대안은 기각) |
| 성능: 모든 프로젝트 범위 응답이 골격을 읽는다(20,000 행 시나리오), 쓰기가 가장 잦은 테이블에 인덱스 둘(D-087 이 덮는 인덱스를 거절한 이유) | MEDIUM | `FORCE INDEX`·perfTest 계획 가드, WBS-02 가 V11 을 굳히기 전에 EXPLAIN·30 ms 기준 |
| 동작 변경이 기존 테스트·E2E 를 깬다 — `subtasks`·`Timeline` 순서(E2E-08·09), 부모·자식 의존성 거부, 요약 날짜 읽기 전용, `subtaskCount` 설명 | MEDIUM | 바꾸는 카드가 영향받는 테스트를 일부러 고치고 목록을 보고(약화 금지) |
| 응답 스키마의 새 필수 필드가 생성 타입·픽스처·FakeApi 를 통해 웹 typecheck 를 깬다 | MEDIUM | 계약 카드마다 같은 변경에서 픽스처 갱신 |
| 큰 하위 트리(2,000+ 행)의 보관·복원이 잠금을 오래 쥔다 | MEDIUM | 단계별 묶음 UPDATE/INSERT, perfTest 기록(NFR-238), 복원은 한도를 넘길 수 있음(부드러운 한도) |
| 가상화와 트리그리드 접근성(`aria-rowindex`, 마운트되지 않은 행의 초점)·키 지도가 새 영역이다 | MEDIUM | 간트의 "초점이 Task 를 따라간다" 방식을 다시 쓴다, 키·ARIA 단위 테스트, axe(E2E-16) |
| 16 GB 기계의 테스트 부하 — 카드마다 전체 백엔드·E2E 게이트, 스위트 한도 2 공유 | LOW~MEDIUM | 작업 중 좁은 테스트, 게이트에서 한 번 |
| V11 번호 — 위키 V10 은 이미 main | LOW | main·배포 DB 의 마이그레이션은 번호를 바꾸지 않는다(D-128) |

### 5I.5 게이트 (WBS-14 — Queen 재실행)

- 팩토리 전체 게이트: 빌드·`./gradlew test`·`npm run test`·lint·typecheck·`npm run build`·redocly lint, `moveTask`·`getTaskTree` 가 `implemented`, 계층 경로 보안 검토의 열린 CRITICAL/HIGH 0, 새 의존성 0(AC-392).
- `CI=1 npm run e2e` 두 프로젝트 통과(새 `e2e-16-wbs` 포함, 기존 147 그대로)·리스트·타임라인·보드 axe serious/critical 0(AC-391).
- perfTest 기록(AC-389)과 문서(AC-393 — D-128~D-133 수치, `current-status.md`·CLAUDE.md 수·README). P-12: 검증 수준이 API·DB·UNIT·UI·E2E·CONTRACT 인 WBS AC 가운데 태그 없는 것 0(`testing-strategy.md` §5.6).
- 열린 사람 확인: 이 게이트가 끝나기 전에는 배포하지 않는다(§5I.1 배포 창). 그 뒤 내부망 배포 전 서버 DB 덤프와 V11 릴리스 노트(부모 날짜 덮어쓰기). 판정 수치는 Queen 이 직접 잰 값만 쓴다.

## 6. 작업 배정 형식 (모든 작업자 지시에 포함)
작업 ID · 목표 · 선행 조건 · 담당 에이전트 · 수정 가능한 파일 · 수정하면 안 되는 파일 · 입력 계약 · 예상 산출물 · 테스트 명령 · 완료 조건 · 통합 방법.

## 7. 통합·검증 프로토콜 (Queen)
1. 작업자 보고를 그대로 믿지 않는다 — 변경 파일을 열어 보고, 테스트 명령을 Queen 이 **다시 실행**한다.
2. 계약(OpenAPI)·스키마·결정 로그와의 일치를 확인한다.
3. 독립 검토자(반증형)에게 넘겨 치명/중요 결함을 찾는다. 결함은 **원 작업자에게** 되돌린다(새 작업자 아님).
4. 같은 실패를 이유 없이 반복하지 않는다 — 반복 실패는 원인·조치를 decision-log 에 남긴다.
5. 단계 게이트 통과 시 `current-status.md` 갱신 후 로컬 커밋.
