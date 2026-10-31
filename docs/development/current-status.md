# TaskFlow 현재 상태 (Current Status)

> 다음 Claude Code 세션이 이어서 작업할 수 있도록 Queen 이 갱신한다. 마지막 갱신: 2026-10-31 — **Phase 0·1·2 게이트 통과**, Phase 3(프로젝트·Task) 진행 중(P3-T01·T02·T03 완료).

## 재개 지침 (먼저 읽기)
1. `CLAUDE.md` → `docs/development/decision-log.md`(D-001~D-057) → `docs/development/implementation-plan.md` → 이 문서 순서로 읽는다.
2. 원본 요구사항: vault `99_Projects/TaskFlow/TaskFlow - project-prompt.md` (읽기 전용, 저장소로 복사하지 않음).
3. 다음 단계 계획은 `.claude/skills/taskflow-plan/SKILL.md`, 구현은 `taskflow-implement`, 검증은 `taskflow-test`, 보안은 `taskflow-security-review`.
4. 개발 환경: `docker compose up -d --wait`(MariaDB·Mailpit) → `cd apps/api && ./gradlew bootRun`(8090) → `cd apps/web && npm run dev`(5173).
5. ⚠ 오류 코드·권한·상한의 정본은 `contracts/openapi.yaml`(+`docs/api/README.md` §16·§17). 결정을 내릴 때 정본 파일을 **직접** 확인한다(D-047 교훈).

## 현재 단계
- **Phase 0 (환경 점검·실행 계획)** — ✅ 통과 (2026-10-25)
- **Phase 1 (기반 구성)** — ✅ 통과 (2026-10-25, 게이트 8개 실측 — 환경 변수 템플릿은 D-056 으로 `deploy/env/taskflow.env.example`)
- **Phase 2 (인증·워크스페이스)** — ✅ 통과 (2026-10-25)
  - P2-T01 백엔드: 16 오퍼레이션 `implemented`(계약 게이트 ③ 응답 스키마 검증·P-20 오류 코드 검사 도입). ⚠ `register` 는 PERSONAL 워크스페이스까지 — **기본 프로젝트·상태 4종은 Phase 3 에서 완성**(D-053)
  - P2-T02 프런트: 인증·재설정·설정·워크스페이스 화면, CSRF 부트스트랩·1회 재시도, 401·returnTo, 오류 코드 소진 매핑
  - P2-T03 E2E-01·03 + 실제 스택 E2E 체계 + CI e2e 잡(GitHub 미실행), 상한 대조 테스트
  - P2-T04 보안 검토: CRITICAL/HIGH 0, LOW 3(S-01 수정, S-02·S-03 수용) — `docs/development/security-review.md`
  - P2-T05 수정 라운드(Queen): 명도 대비 테마 수정(D-054), S-01 수정, 구성원 추가 거부 감사(D-053) — 각각 가드 깨뜨려 보기 확인
- **Phase 3 (프로젝트·Task)** — 진행 중 (카드: `implementation-plan.md` §5B)
  - ✅ **P3-T01 백엔드**(미커밋): project 11·team 6·`listWorkflowStatuses`·`removeWorkspaceMember` = 19 오퍼레이션 `implemented`(계약 누적 35/88), **가입 연쇄 완성**(PERSONAL 워크스페이스 → 기본 프로젝트 "내 할 일"/"My Tasks" → 기본 상태 4종, 한 트랜잭션). Queen 재실행 `./gradlew clean build` **473 테스트 통과**(2026-10-26). ⚠ 가드를 깨뜨려 본 뒤 최종 검증은 반드시 `clean`(같은 길이 패치 원복 시 mtime 이 같아 Gradle 이 옛 클래스를 씀)
  - ✅ **P3-T03 프런트**(미커밋): 프로젝트 목록(`/workspaces/:id/projects`)·생성·상세 탭(개요/구성원/설정 — 소유권 이전·보관/복원·팀 일괄 추가·VIEWER 강등 확인), Task 상세(`/tasks/:taskId`, 변경 필드만 `version` 과 PATCH·409 `ConflictDialog`·참여자 PUT·하위 업무·보관/복원), 워크스페이스 구성원 제거·탈퇴·팀 섹션, 개인 "내 할 일" 빠른 추가. 작업자 보고: lint 0·typecheck 0·**test 318**·build 성공(**Queen 미재실행**, 실제 백엔드 미연동 — task API 는 P3-T02).
    - E2E 작업자(P3-T04) 메모: 접근 이름 목록은 작업자 보고 기준(예: "새 프로젝트", "새 업무", "내 할 일"→"할 일 추가", 탭 "개요/구성원/설정"). E2E-04 의 세 단계(비구성원 D 추가·소유자 강등·비MANAGER 에게 이전)는 UI 가 선택지를 주지 않으므로 API 헬퍼로 보내거나 "UI 가 제공하지 않음"을 단언.
    - 계약 공백(제안): 개인 기본 프로젝트 표지가 없어 "개인 워크스페이스의 가장 오래된 활성 프로젝트"로 판정 중 → `CurrentUser.defaultProjectId` 또는 `Project.isDefault` 추가 검토. 부모 Task 선택기 없음(최상위 필터·검색이 Phase 5). 화면 전환 시 h1 초점(NFR-083) 미구현.
  - ✅ **P3-T02 백엔드 task**(미커밋): task 7 오퍼레이션 `implemented`(계약 누적 **42/88**) — 생성·조회·수정·보관/복원(하위 연쇄)·참여자 교체·목록(필터·정렬 전부, D-057), 구성원 제거/VIEWER 강등 구독(배정 해제·참여 삭제, 보관 Task 포함), `taskCounts` 실제 집계, 같은 값 PATCH 는 version 유지(워크스페이스 이름 수정도 맞춤). Queen 재실행 `./gradlew clean build` **549 테스트 통과**(2026-10-31, +76). 가드 깨뜨려 보기 6건 모두 빨강 확인(작업자). 결정은 D-057.
  - P3-T01 이 내놓은 공개 API(정확한 시그니처는 코드가 정본 — Phase 4 이후 작업자 참고):
    - `project.application.ProjectAccessService`: `requireRead`(404) · `requireRole(user, project, ProjectRole)`(404/403) · `requireWritable(…)`(MANDATORY: 404→403→프로젝트 행 공유 잠금→재판정→409 `PROJECT_ARCHIVED`; 같은 트랜잭션에서 배타 잠금이 필요하면 **먼저** `lockForUpdate`) · `accessibleProjectIds` · `explicitRole` · `isAssignable`(명시 MANAGER/MEMBER) · `explicitMemberIds`(참여 자격). `ProjectAccess`·`ProjectRole`(`canBeAssignee()`)
    - 이벤트(동기·같은 트랜잭션): `ProjectMemberRemoving(projectId, userId, actorId)` — 멤버십 삭제 **직전**, 보관 프로젝트 포함 → task 가 배정 해제·참여 삭제(보관 Task 포함, `cause=MEMBER_REMOVED`); `ProjectMemberRoleChanged(projectId, userId, oldRole, newRole, actorId)` — VIEWER 로 바뀌면 task 가 배정 해제(`cause=ROLE_CHANGED`); `ProjectCreated`
    - 조회 SPI(task 가 구현): `project.application.spi.ProjectTaskStatistics#countsByProject(ids, today)`, `workflow.application.spi.StatusUsageLookup#activeTaskCountsByStatus(projectId)`
    - `workflow.application.WorkflowQueryService`: `defaultStatus(projectId)`, `requireActiveStatus(projectId, statusId)`(422 `INVALID_STATUS`, 상태 행 공유 잠금 — Task 행보다 먼저)
    - (해소됨, P3-T02) 담당·참여 Task 가 있는 구성원 제거의 FK 1451 → task 모듈의 Removing 구독으로 정리. 같은 값 PATCH 의 version 처리도 통일(D-055·D-057)
  - ✅ **P3-T04 E2E**(미커밋, 작업 트리): E2E-02·04·06·12 + `e2e-isolation.spec.ts`, D-058 격리(API 8091·Web 5174·DB `taskflow_e2e` 매 기동 재생성, globalSetup/Teardown 증거). Queen 재실행 **18/18 통과**(명도 대비 수정 뒤), 개발 DB 오염 0.
  - ✅ **P3-T05 보안**(커밋 c655732): CONFIRMED 1(P3-S-01 LOW 부모 맞바꾸기 교착 → 500), PLAUSIBLE 1(P3-S-02 응답 시간 존재 오라클 — Phase 2 S-02 와 같이 수용 예정), 새 부정 테스트 254. `security-review.md` Phase 3 절.
  - ✅ **P3-FIX-W1 프런트 명도 대비**(미커밋): `theme.ts` 토큰(error red.9·primary light 배경 한 단계 밝게·placeholder gray.7·success teal.9) + `tests/app/theme.test.tsx`. Queen 재실행 lint·typecheck 0, **test 331**, build, e2e 18/18.
  - ✅ **P3-FIX-B1 백엔드 교착 수정**(커밋 7e95a23 — worktree 에서 cherry-pick): 부모 변경은 새 부모 사전 판정 → {자기, 새 부모} `lockByIds`(id 순, `FORCE INDEX (PRIMARY)`) → 재판정, 하위 복원은 상태 S → 부모 X. 회귀 `TaskLockOrderIntegrationTest` 5개, 공용 `support/LockWaits`(조회 간격 >100ms — INNODB_TRX 캐시). 작업자 `clean build` **808 통과** — ⚠ **Queen 미재실행**.
  - ▶ **재개 시 할 일(2026-10-31 사용량 한도로 중단)**:
    1. `cd apps/api && ./gradlew clean build`(기대 808 통과), `cd apps/web && npm run test`·`npm run e2e`(기대 331·18) 재실행.
    2. **P3-FIX-W2**(frontend-engineer, 미커밋 — 작업자 보고 도착, ⚠ Queen 미재실행): 간헐 실패는 전부 "늦게 나타남"(각 파일 첫 테스트의 첫 대기 안에 lazy 페이지 첫 import 비용) — `tests/setup.ts` RTL `asyncUtilTimeout` 3s + `vi.setConfig({ testTimeout: 15000 })`, `tests/test-utils.tsx` 파일별 lazy 페이지 선로딩, guard `tests/app/test-timeouts.test.ts`(2개), `tests/support/timeouts.ts`. 작업자 보고: 부하 평균 최대 38 에서 7회 모두 **333/333**, lint·typecheck·build 0. 제안(승인 대기): 테스트 한도를 `vite.config.ts` `test.testTimeout` 으로 이동. D-059 에 "단위 테스트 시간 예산" 기록.
    3. **P3-FIX-B2**(backend-engineer, 미착수): testing-strategy §13.4 의 빠진 테스트 — E-17 실패 주입(트리거, 고유 ID 조건, 카나리 비노출)으로 프로젝트·워크스페이스 구성원 제거(담당·참여 Task·보관 Task 포함), VIEWER 강등 배정 해제, 보관/복원 연쇄, 변경+활동 이력의 전부 원복(NFR-024) / E-19 SQL 실행 수 측정(공용 테스트 설정의 DataSource 프록시)으로 `listProjects`·`listTasks`·`listProjectMembers`·`listTeams` 20행·100행 SQL 수 동일(NFR-124).
    4. 문서: D-059(Phase 3 게이트 — 명도 대비 토큰 규칙[light variant 는 primary·gray 만, 색 이름 대신 셰이드], P3-S-01 수정 내용[작업자 제안 ADR-011 §3.4 문구 ①~⑤], P3-S-02 수용, 미검증: JSON 본문 크기 상한·Phase 3 쓰기 레이트 리밋·Java SCA), ADR-011 잠금 순서 보강, `security-review.md` P3-9 조치 결과, README(E2E 포트·DB, "개발 DB 에 e2e 계정이 남는다" 삭제, 테스트 수)·CLAUDE.md §3 테스트 수.
    5. P3-T06 게이트(원본 §11 Phase 3) 판정 → 커밋 → worktree 정리(`git worktree remove` — `.claude/worktrees/agent-*` 2개, 병합 완료) → Phase 4(카드: `implementation-plan.md` §5C).

### Phase 2 게이트 (원본 §11 + 카드) — Queen 직접 재실행
| 기준 | 결과 |
|---|---|
| 인증·인가 테스트 통과 | `./gradlew cleanTest build` **390 테스트 통과**(identity 85+, workspace 23+, security 2, contract 24 등) |
| 다른 워크스페이스 데이터 접근 차단 | IDOR 테스트(비구성원 404, 본문이 임의 UUID 와 동일), MEMBER 쓰기 403 |
| 세션 보안·CSRF | 로그인 시 세션 ID·CSRF 토큰 교체, 로그아웃·비밀번호 변경·재설정 후 옛 세션 401, `_csrf` 파라미터 거부, 쿠키 이름 `TASKFLOW_SESSION` 하나 |
| DB 통합 테스트 | Testcontainers MariaDB 12.3(마이그레이션 69 포함) |
| E2E | `npm run e2e` **10 통과**(재시도 0, ko + `@en`), axe serious/critical 0 |
| 프런트 | lint 0 · typecheck 0 · **test 203** · build 성공 |
| CI | actionlint 0(e2e 잡 포함) — GitHub 미실행 |

## 단계 게이트 판정 근거
### Phase 0
| 기준(원본 §11) | 근거 |
|---|---|
| 기존 작업 보존 | 빈 디렉터리에서 시작(`repository-assessment.md`) |
| 핵심 요구사항·범위 문서화 | `docs/requirements/*` — FR 150(유효 149)·NFR 67·SCR 17·US 79(유효 78)·AC 207(유효 206), 추적표 4종 |
| 의존성·미확정 사항 기록 | 결정 로그 D-001~D-052, ADR-001~012(ADR-009 간트 UI 만 Proposed), 이 문서의 위험 목록 |
| 다음 작업이 명확 | `implementation-plan.md` Phase 2 윤곽·E2E 도입 단계 |
| 문서 간 일관성(P0-T07) | 반증 검토 A(데이터·계약)·B(요구사항·ADR·테스트): CRITICAL 3·MAJOR 25 → P0-T08 로 전부 수정. Queen 재검증(2026-10-25): 요구사항 검사 4종 0건, 테스트 전략 검사 5종 0건, ADR 검사(옛 이름 0·상태 220곳 불일치 0·모듈 간선 42 = 코드), 검토자 A 스크립트 재실행(enum↔CHECK 14쌍 일치, 남은 출력은 의도된 차이·스크립트 오탐), 옛 오류 코드 이름 잔존 = 대응표·결정 기록뿐 |

### Phase 1 (구현 계획 §4 게이트 목록)
| # | 항목 | 결과 (Queen 직접 실행) |
|---|---|---|
| 1 | compose healthy + DB 설정 | mariadb 12.3.3·mailpit v1.32.0 healthy, utf8mb4·uca1400·`+00:00`·READ-COMMITTED |
| 2 | `./gradlew build` 전체 녹색 | **269 테스트 통과**(마이그레이션 69, ArchUnit AR-01~15 19규칙, 계약 드리프트·보안 교차·Problem 계약 적합성 포함), 실패 0·건너뜀 0 |
| 3 | compose DB 에 Flyway 적용 | `bootRun` 시 V1~V9 적용, `flyway_schema_history` 9행 성공, 테이블 34 |
| 4 | 프런트 4명령 + E2E | `npm ci` 0, lint 0, typecheck 0, **test 58 통과**, build 성공, e2e 스모크 1 통과 |
| 5 | 실제 배선 | `/actuator/health` UP(db 포함), Vite 5173 프록시 경유 무인증 `GET /api/v1/projects` → 401 problem+json(9필드), CSRF 없는 POST → 403 `CSRF_INVALID` |
| 6 | 명령 문서화 | README·CLAUDE.md 의 명령을 실행한 것만 "검증됨" |
| 7 | CI | `.github/workflows/ci.yml` 3잡, actionlint 1.7.12 오류 0 — **GitHub 미실행**(원격 없음) |
| 8 | 환경 변수 템플릿 | `deploy/env/taskflow.env.example`(D-056 — 루트 `.env.example` 은 사용자 전역 거부 규칙 때문에 에이전트가 못 만듦), compose 기본 렌더링과 동일 실측 |

## 완료 작업 요약
| 작업 | 결과 |
|---|---|
| P0-T01 | 저장소 점검·운영 체계(CLAUDE.md, 에이전트 8종, 결정 로그, 구현 계획) |
| P0-T02~T06 | 요구사항 3종, 아키텍처 개요 + ADR 12, ERD·스키마 명세(34 테이블, MariaDB 실측 169 사례), OpenAPI 3.1.1 계약(88 오퍼레이션 = 원본 48 + 추가 40, ErrorCode 54, 모두 `planned`), 테스트 전략 |
| P0-T07·T08 | 반증 검토 2건 → 결정 D-047~D-052 → 문서 5종 수정 |
| P1-T01 | 백엔드 골격(Boot 4.1.2·JDK 21 toolchain·Testcontainers 2.0.5, problem+json·traceId·헤더 전용 CSRF·denyAll, UUIDv7, 시간 왕복) |
| P1-T02 | Flyway V1~V9 + 마이그레이션·제약 부정 테스트(INV-01~43) |
| P1-T03 | 프런트 골격(라우트 18종 자리 표시, Mantine 9·i18n ko/en·Router 8·Query, openapi-fetch + CSRF·problem 미들웨어) |
| P1-T04 | compose·CI·README 초안·`.dockerignore` |
| P1-T06 | 백엔드 계약 동기화(ErrorCode 54·FieldErrorCode 매핑·알 수 없는 필드 400·UUID 엄격·READ COMMITTED·1020→409·Asia/Seoul 테스트 JVM·ArchUnit AR-01~15) |
| P1-T05 | 통합 검증(위 표), 프런트 E2E 설정 보정(G-01~G-03), 스킬 4종, CONTRIBUTING, README·CLAUDE.md 명령 갱신, V5 리스트 정렬 인덱스(D-051) |

## 다음 작업 (Phase 3 — 프로젝트·Task, `taskflow-plan` 으로 카드화)
1. 계약에서 `x-taskflow-phase: 3` 오퍼레이션(26개)을 뽑아 카드화 — project(CRUD·구성원·설정·보관/복원·소유권 이전), task(생성·조회·수정·보관/복원·담당자·참여자·우선순위·일정·하위 Task·활동 이력·낙관적 잠금), workspace 구성원 제거·팀(Phase 3 분)
2. **가입 연쇄 완성**: project 모듈이 `WorkspaceCreated` 를 구독해 기본 프로젝트 + 기본 상태 4종 생성(D-053) — `register` 계약 설명 충족
3. 구성원 제거 절차(D-019a·D-041 P-03: 배정 해제·참여 삭제·USER 필드 값 삭제·보관 Task 포함·`cause=MEMBER_REMOVED`), 소유자 불변식(D-019b), 잠금 순서(ADR-011)
4. 프런트: 프로젝트 목록·상세, Task 상세/편집, 충돌(409) UI, 개인 Todo
5. E2E-02·04·06·12(D-047), E2E 전용 DB(P-10, devops), 보안 검토(IDOR — 프로젝트·Task)

## 실행한 빌드·테스트 (Queen 재실행, 최종)
| 일시 | 명령 | 결과 |
|---|---|---|
| 2026-10-25 | `cd apps/api && ./gradlew build` | exit 0 — 269 테스트 통과(마이그레이션 69) |
| 2026-10-25 | `cd apps/web && npm ci && npm run lint && npm run typecheck && npm run test && npm run build && npm run e2e` | 모두 exit 0 — 테스트 58, e2e 1 |
| 2026-10-25 | `./gradlew bootRun` + `npm run dev` + curl | health UP, 프록시 401/403 problem 확인 |
| 2026-10-25 | `docker run rhysd/actionlint:1.7.12 -no-color` | 오류 0 |
| 2026-10-25 | 문서 검증 스크립트(요구사항·테스트 전략·ADR·검토자 A) | 문제 0(의도된 차이·오탐 제외) |

## 실패한 테스트
- 현재 없음. (이력: `ContractDriftTest.errorCodesMatchTheContract` — 백엔드 ErrorCode 12 vs 계약 49→54, 의도된 게이트 → P1-T06 동기화로 해소)

## 미해결 위험·이슈
| 항목 | 상태 / 대응 |
|---|---|
| 루트 `.env.example` 없음 | 템플릿 정본은 `deploy/env/taskflow.env.example`(D-056). 루트에도 원하면 사용자가 `cp deploy/env/taskflow.env.example .env.example` |
| Flyway 12.4 ↔ MariaDB 12.3 | "검증된 최신(11.7)보다 새 버전" 경고만, 실제 적용·테스트 정상(D-038) |
| Java 의존성 취약점 점검이 CI 에 없음 | 무료·무계정 도구 부재. 원격 생성 후 Dependabot 또는 Gradle 잠금 + OSV-Scanner 제안 |
| 보드 기본 정렬(우선순위 랭크)·제목 검색 성능 | 활성 Task 수 상한 없음(2,000 은 응답 상한) — Phase 7 성능 시나리오(스키마 명세 §3 Q13·Q3b, U-06) |
| 세션 쿠키 심기(계정 혼동) | Phase 8 보안 강화(D-012a) |
| 깨진 multipart → 500 | Phase 6 에서 400 `MALFORMED_REQUEST`(D-049), multipart 413 vs 경로 404 순서 고정(D-052) |
| ZIP 내부 실행 파일·운영 악성 파일 검사 | 확장자 거부 목록·이중 검사(D-050), 운영 스캐너는 ADR-008 운영 과제 |
| 간트 UI 렌더링 방식 | Phase 5 스파이크(ADR-009 Proposed) |
| 사용량 한도 | 이 세션에서 작업자들이 한도로 두 번 중단됨 — 재개(SendMessage)로 이어감. 동시 작업자 수를 줄이면 중단 시 재로딩 비용이 준다 |

## 외부 승인·자격 증명이 필요한 작업
- 운영 SMTP 자격 증명(비밀번호 재설정 메일 실제 발송) — 개발은 Mailpit
- GitHub 원격 저장소·CI 실제 실행(push 필요) — 로컬에서 같은 명령으로 검증
- 운영 배포·도메인·클라우드 — 범위 밖(승인 필요)
- 라이선스 결정(OpenAPI `info.license` 경고 해소)
