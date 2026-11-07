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
- **Phase 8** — 전체 회귀·보안 검토·성능 점검·ko/en 전체 화면 검증·컨테이너 이미지·compose 풀스택·CI·설치/운영/백업 문서·릴리스 체크리스트. E2E 12·13.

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

## 6. 작업 배정 형식 (모든 작업자 지시에 포함)
작업 ID · 목표 · 선행 조건 · 담당 에이전트 · 수정 가능한 파일 · 수정하면 안 되는 파일 · 입력 계약 · 예상 산출물 · 테스트 명령 · 완료 조건 · 통합 방법.

## 7. 통합·검증 프로토콜 (Queen)
1. 작업자 보고를 그대로 믿지 않는다 — 변경 파일을 열어 보고, 테스트 명령을 Queen 이 **다시 실행**한다.
2. 계약(OpenAPI)·스키마·결정 로그와의 일치를 확인한다.
3. 독립 검토자(반증형)에게 넘겨 치명/중요 결함을 찾는다. 결함은 **원 작업자에게** 되돌린다(새 작업자 아님).
4. 같은 실패를 이유 없이 반복하지 않는다 — 반복 실패는 원인·조치를 decision-log 에 남긴다.
5. 단계 게이트 통과 시 `current-status.md` 갱신 후 로컬 커밋.
