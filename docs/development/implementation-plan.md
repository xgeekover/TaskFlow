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
- **Phase 7** — BE: dashboard(overview·my-tasks·overdue·project). FE: 통합 대시보드·내 업무. E2E 11.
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

## 6. 작업 배정 형식 (모든 작업자 지시에 포함)
작업 ID · 목표 · 선행 조건 · 담당 에이전트 · 수정 가능한 파일 · 수정하면 안 되는 파일 · 입력 계약 · 예상 산출물 · 테스트 명령 · 완료 조건 · 통합 방법.

## 7. 통합·검증 프로토콜 (Queen)
1. 작업자 보고를 그대로 믿지 않는다 — 변경 파일을 열어 보고, 테스트 명령을 Queen 이 **다시 실행**한다.
2. 계약(OpenAPI)·스키마·결정 로그와의 일치를 확인한다.
3. 독립 검토자(반증형)에게 넘겨 치명/중요 결함을 찾는다. 결함은 **원 작업자에게** 되돌린다(새 작업자 아님).
4. 같은 실패를 이유 없이 반복하지 않는다 — 반복 실패는 원인·조치를 decision-log 에 남긴다.
5. 단계 게이트 통과 시 `current-status.md` 갱신 후 로컬 커밋.
