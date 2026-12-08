# 보안 검토 보고서 — P2-T04 (인증·워크스페이스, 반증형)

> 작성: security-reviewer (P2-T04) · 2026-10-25 · 방식: 반증("뚫어 보자") — `.claude/skills/taskflow-security-review`.
> 근거 결정: D-010, D-012·D-012a, D-013·D-013a·D-044, D-027·D-027a, D-031·D-047, D-042, D-049.
> 대상 커밋 상태: 계약 `x-taskflow-status: implemented` 16개 오퍼레이션(아래 범위). 프로덕션 코드는 고치지 않았다 — 결함은 재현과 함께 소유 작업자에게 되돌린다.

## 1. 검토 범위

Phase 2 에 구현된(계약 `implemented`) 오퍼레이션과 그 코드:

| 오퍼레이션 | 메서드·경로 | 리소스 → 필요한 역할 | 소유 |
|---|---|---|---|
| getCsrfToken | GET /auth/csrf | 공개(인증 없음) | identity |
| register | POST /auth/register | 공개(CSRF 필요) | identity |
| login | POST /auth/login | 공개(CSRF 필요) | identity |
| logout | POST /auth/logout | 공개·멱등 204(CSRF 필요) | identity |
| getCurrentUser | GET /auth/me | 세션 | identity |
| updateCurrentUser | PATCH /auth/me | 세션(본인) | identity |
| changePassword | POST /auth/me/password | 세션(본인) + 현재 비밀번호 | identity |
| requestPasswordReset | POST /auth/password-reset/request | 공개(CSRF) | identity |
| confirmPasswordReset | POST /auth/password-reset/confirm | 공개(CSRF) | identity |
| listWorkspaces | GET /workspaces | 세션(내 워크스페이스만) | workspace |
| createWorkspace | POST /workspaces | 세션(생성자 = OWNER) | workspace |
| getWorkspace | GET /workspaces/{id} | 구성원(아니면 404) | workspace |
| updateWorkspace | PATCH /workspaces/{id} | OWNER·ADMIN(MEMBER 403, 비구성원 404) | workspace |
| listWorkspaceMembers | GET /workspaces/{id}/members | 구성원(아니면 404) | workspace |
| addWorkspaceMember | POST /workspaces/{id}/members | OWNER·ADMIN | workspace |
| updateWorkspaceMember | PATCH /workspaces/{id}/members/{userId} | OWNER·ADMIN(OWNER 지정·대상은 OWNER 만) | workspace |

코드: `apps/api/.../com/taskflow/{identity,workspace,shared}/**`, `application*.yml`, `deploy/docker/mariadb/conf.d/taskflow.cnf`, 프런트 `apps/web/src/api/**`·`apps/web/src/features/auth/**`.

## 2. 발견 표

| ID | 심각도 | 판정 | 위치(파일:줄) | 재현 | 권고 | 소유 |
|---|---|---|---|---|---|---|
| S-01 | LOW | CONFIRMED (열린 리다이렉트 영향은 차단됨) | `apps/web/src/features/auth/return-to.ts:31`(`sanitizeReturnTo`) | `sanitizeReturnTo('/.//evil.example')` → `"//evil.example"`. `/%2e//evil.example`·`/a/..//evil.example` 도 동일. 같은 함수가 `//evil.example` 는 null 로 거부하도록 테스트까지 있는데, 점 세그먼트가 URL 정규화로 `//` 로 접히는 입력은 통과시킨다(스크래치 Node 재현). | 정규화 **뒤**의 `url.pathname` 이 `//` 로 시작하면 거부(현재는 원시 입력만 `startsWith('//')` 검사). | frontend (auth) |
| S-02 | LOW | PLAUSIBLE / UNVERIFIED | `apps/api/.../identity/application/PasswordResetService.java:93`(`request`) | 재설정 요청 트랜잭션이 **가입된 이메일**이면 토큰 무효화 UPDATE + 토큰 INSERT + 이벤트를, **미가입**이면 감사 INSERT 1건만 한다. 응답 시간에 DB 쓰기 ~2건 차이가 남아 계정 존재의 미세한 타이밍 오라클이 될 수 있다(메일은 비동기라 SMTP 채널은 닫혀 있음 — 주 채널은 이미 막혔다). MockMvc 로는 신뢰성 있게 측정 불가. | 수용 가능(차이가 노이즈 이하로 추정). 측정으로 유의하면 미가입 경로에도 더미 쓰기로 균일화 검토. | backend (identity) |
| S-03 | LOW | PLAUSIBLE | `apps/api/.../identity/application/RateLimiter.java:105`(`evictIfNeeded`), ADR-005 §3.6 | 인메모리 키 상한 10만 초과 시 "가장 먼저 끝나는 창"부터 축출. 피해자의 `login:account` 창(15분)이 공격자의 `reset:*` 창(1시간)보다 먼저 끝나 먼저 축출될 수 있어, 대량 키(>10만 동시 생존)로 피해자 잠금 카운터를 리셋하는 표적 축출이 이론상 가능. 단일 IP 는 `login:ip` 20/10분에 먼저 막혀 대량 생성에는 봇넷이 필요. | ADR-005 가 명시적으로 **수용**한 위험. 다중 인스턴스 전환 시 공유 저장소로 이전하면 자연 해소. 운영에서 키 수를 지표로 관찰 권고. | backend (identity) — 수용됨 |

CRITICAL/HIGH 결함은 없음.

## 3. 반증했으나 결함이 없던 항목(VERIFIED — 기존 테스트가 가드)

- **CSRF**: 모든 변경 오퍼레이션(로그인·가입·로그아웃·재설정·비밀번호 변경 포함)이 헤더 없으면 403 `CSRF_INVALID`. 쿠키와 같은 값을 `_csrf` 폼/multipart 필드(원문 + XOR 마스킹 둘 다)로 보내도 거부 — 실제 Tomcat 에서도(D-012a). 로그인·가입·비밀번호 변경 뒤 CSRF 토큰 교체, 교체 전 토큰은 거부. (`SecurityChainTest`, `ServletContainerBehaviorTest`, `LoginLogoutIntegrationTest`, `CsrfTokenIntegrationTest`)
- **세션**: 로그인 시 세션 ID 교체(고정 공격 — 기존 세션 있/없 모두), 쿠키 `TASKFLOW_SESSION` HttpOnly·SameSite=Lax·(설정 시)Secure, 로그아웃·비밀번호 변경·재설정 확정 후 옛 세션 401, 사용자 간 세션 격리, principal = 사용자 ID(세션 테이블에 PII·이메일 없음), 유휴 만료. **쿠키 이름이 `TASKFLOW_SESSION` 하나뿐이고 `JSESSIONID`·`SESSION` 이 생기지 않음** — 본 작업이 추가한 테스트(§5). (`LoginLogoutIntegrationTest`, `SecureCookieIntegrationTest`, `ServletContainerBehaviorTest`, `PasswordChange/PasswordReset` 통합 테스트)
- **계정 열거**: 로그인 실패는 없는 계정·틀린 비밀번호가 상태·본문·헤더 동일 + 더미 해시로 타이밍 균일화. 재설정 요청 항상 202 + 커밋 뒤 비동기 메일. `reset:account` 429 가 가입·미가입에서 시점·본문 동일(제출 이메일 기준, D-049). 이메일 대소문자·앞뒤 공백·정규화가 같은 레이트 리밋 카운터. (`LoginLogoutIntegrationTest`, `PasswordResetIntegrationTest`) — 남는 미세 타이밍은 S-02.
- **레이트 리밋 우회**: `X-Forwarded-For`/`Forwarded` 위조 무효(`getRemoteAddr()` 만, forward-headers NONE), 로그인 성공은 카운터 환불이라 여러 기기 로그인이 막히지 않음, IP·계정 키 독립. (`LoginLogoutIntegrationTest`, `RateLimiterTest`)
- **비밀번호 정책 경계**: 7자 400 `VALIDATION_FAILED`(TOO_SHORT), 8·64자 통과, 65자 TOO_LONG, **한글 24자(72바이트) 통과·25자(75바이트) 400 `PASSWORD_POLICY_VIOLATION`**, 비밀번호 = 이메일(대소문자 포함) 거부. BCrypt 72바이트 초과 입력은 인코더가 예외(스크래치로 확인) → 정책이 그 전에 400 으로 차단. (`RegistrationIntegrationTest`, `PasswordChangeIntegrationTest`)
- **IDOR·인가**: 다른 워크스페이스 ID 로 조회·수정·구성원 목록·추가·역할 변경 → 404(존재 숨김), MEMBER 의 관리 동작 → 403, 마지막 OWNER 강등 동시 요청(write skew) → 하나만 성공(`LastOwnerConcurrencyIntegrationTest`, 부모 행 `FOR UPDATE`), PERSONAL 워크스페이스 구성원 추가 422, MEMBER 가 자기 역할 올리기 403, OWNER 지정·OWNER 대상 변경은 OWNER 만. 본 작업이 교차 테넌트 IDOR 의 404 본문 동일성 + DB 불변을 추가 가드(§5). (`WorkspaceMemberIntegrationTest`, `WorkspaceIntegrationTest`)
- **입력 검증**: 알 수 없는 필드 400 `UNKNOWN_FIELD`(`additionalProperties:false`), `version` 누락 REQUIRED·음수 OUT_OF_RANGE(`@Min(0)`, DB 전에 차단), 정렬 파라미터 허용 목록 밖·`email;DROP TABLE users` 주입·형식 밖 400 `INVALID_VALUE`(열 이름은 enum switch 로만 SQL 에 들어감 — 주입 불가), 검색어 LIKE 특수문자(`%`·`_`·`\`) 이스케이프(sql_mode 기본에 `NO_BACKSLASH_ESCAPES` 없음 확인), 비 UUID 경로 404. (`WorkspaceMemberIntegrationTest`, `RegistrationIntegrationTest`, `RequestValidationTest`)
- **민감정보**: 애플리케이션 로그 캡처·problem 응답·감사 `details` 에 비밀번호·재설정 토큰·세션 ID·세션 쿠키 값·재설정 링크 없음. 재설정 토큰은 DB 에 SHA-256 해시만(원문은 메일 fragment 로만). 로그인 실패 감사에 입력 이메일 문자열 비저장(미식별은 actor NULL + IP 만). (`SensitiveDataIntegrationTest`, `PasswordResetIntegrationTest`)
- **트랜잭션 함정**: 로그인 실패 감사가 401 예외 롤백에 휩쓸리지 않고 커밋(`recordIndependently` REQUIRES_NEW), 재설정 메일은 커밋 뒤 발송이라 요청 트랜잭션 롤백 시 토큰·메일 모두 없음, 가입은 PERSONAL 워크스페이스 단계 실패 시 원자적 롤백. (`LoginLogoutIntegrationTest`, `PasswordResetIntegrationTest`, `RegistrationIntegrationTest`)
- **프런트**: CSRF 1회 재시도가 무한 루프가 되지 않음(두 번째 응답이 최종 — `createCsrfRetryingFetch`, `tests/api/csrf.test.ts`), 토큰을 localStorage/sessionStorage 에 저장하지 않음(CSRF 는 쿠키→헤더 복사, 세션은 HttpOnly 쿠키, localStorage 에는 `taskflow.lastWorkspaceId`·언어 선호뿐 — 코드 리뷰), 재설정 토큰은 URL fragment 에서만 읽고 `history.replaceState` 로 주소에서 제거.

## 4. 의존성

- 프런트: `cd apps/web && npm audit --omit=dev --audit-level=high` → **found 0 vulnerabilities** (전 레벨 기준으로도 0). (2026-10-25)
- 백엔드(Java): 무료 SCA 도구를 실행하지 않음 → **미검증**. (Gradle 의존 트리 CVE 점검은 OWASP dependency-check 등 도구 도입 시 가능 — 범위 밖.)

## 5. 저장소에 넣은 부정 테스트(통과 — 결함 없음을 증명)

위치: `apps/api/src/test/java/com/taskflow/security/`

1. **`SessionCookieNameIsolationTest`** (`RANDOM_PORT` 실제 HTTP — 포트 8090 미사용)
   - `onlyTaskflowSessionCookieIsEverSetNeverJsessionidOrDefaultSession`: GET /auth/csrf·POST /auth/register 응답 어디에도 `JSESSIONID`·`SESSION` 쿠키가 없고, 세션 쿠키는 `TASKFLOW_SESSION` 하나뿐이며 HttpOnly·SameSite=Lax·Path=/(개발 Secure 아님). 기존 테스트에 없던 "쿠키 이름 격리" 가드.
2. **`WorkspaceMemberIdorTest`** (MockMvc)
   - `aNonMemberCannotReadAddOrChangeMembersOfAnotherUsersWorkspace`: 비구성원이 남의 TEAM 워크스페이스 ID 로 구성원 목록·추가·역할 변경 → 모두 404, 그 404 본문이 임의 UUID 워크스페이스의 404 와 동일(존재 오라클·이메일 노출 없음), 대상 워크스페이스의 `workspace_members` 는 그대로(소유자 1명). 기존 테스트에 없던 404 본문 동일성 + DB 불변 가드.

실행: `cd apps/api && ./gradlew test --tests 'com.taskflow.security.*'` → **2개 통과**(`tests=2 failures=0`).
전체: `./gradlew build` → **BUILD SUCCESSFUL, 390 tests, 0 failures**.

### 깨뜨려 본 결과(가드가 실제로 무는지 확인 — D-030)

프로덕션 코드는 수정 금지라, 테스트 단언을 일시 반전해(TEMP-BREAK) 확인 후 원복했다:
- `SessionCookieNameIsolationTest`: "외래 세션 쿠키가 **있어야** 한다"로 반전 → **FAILED**(실제로는 없음).
- `WorkspaceMemberIdorTest`: 비구성원 구성원 목록 기대를 `403 ACCESS_DENIED` 로 반전 → **FAILED**, 실패 메시지에 실제 응답이 `404 RESOURCE_NOT_FOUND`·`detail: Workspace was not found.` 로 찍혀 404 존재 숨김이 동작함을 확인.
- 원복 후 재실행 → **2개 통과**, `./gradlew build` 전체 녹색.

## 6. 검증하지 못한 범위

- **백엔드 Java 의존성 CVE**: 무료 SCA 미실행 — 미검증.
- **S-02 재설정 요청 타이밍**: MockMvc 로 신뢰성 있는 응답 시간 측정 불가 — PLAUSIBLE 로만 남김.
- **S-03 레이트 리밋 키 축출**: 실제 10만+ 키 생존 상태의 표적 축출을 부하로 재현하지 않음 — ADR-005 가 수용한 위험.
- **다중 인스턴스 레이트 리밋(N배)·재기동 초기화**: 설계상 단일 인스턴스 한계(D-031) — 범위 밖.
- **세션 쿠키 심기/계정 혼동(cookie/session tossing)**: D-012a·ADR-005 §6 가 Phase 8 로 명시 연기 — 범위 밖.
- **S-01 의 실제 열린 리다이렉트 재현**: React Router 8 이 외부 내비게이션을 런타임에 거부("External navigation is not allowed" — 스크래치 jsdom 재현)해 `//evil.example` 로의 실제 이동은 발생하지 않음 → 영향은 로그인 후 오류 화면(가용성)·방어 심층 약화에 그침. 정화기 자체의 계약 위반은 확정(CONFIRMED).

## 7. 스크래치(저장소 밖) 재현물

`<scratchpad>/P2-T04/`:
- `web/probe.mts`, `web/sanitize-return-to.repro.test.ts` — S-01 Node/Vitest 재현(프런트 테스트 영역은 P2-T04 소유 아님 → 저장소 미반영).
- `web/router-probe.mjs` — React Router 8 이 `//evil.example` 내비게이션을 거부함을 jsdom 으로 확인.
- `bcrypt/Check.java` — BCrypt 72바이트 초과 입력 거부·절삭 없음 확인.

## 8. 조치 결과 (Queen, 2026-10-25 — Phase 2 게이트)

| ID | 조치 | 확인 |
|---|---|---|
| S-01 | **수정** — `apps/web/src/features/auth/return-to.ts` 가 URL 정규화 뒤 경로가 `//` 로 시작하면 거부. 회귀 사례 4개(`/.//evil.example`, `/.///evil.example`, `/a/..//evil.example`, `/%2E//evil.example`) 추가 | 가드를 지우면 4건 실패, 복원 시 21/21 통과 |
| S-02 | **위험 수용**(D-054) — 레이트 리밋(`reset:ip` 10회/시간·`reset:account` 3회/시간)으로 통계적 시간 측정이 비현실적, 메일은 커밋 뒤 비동기 | — |
| S-03 | **위험 수용**(D-053) — 단일 인스턴스 MVP, 다중 인스턴스·운영 강화는 Phase 8/P2 | — |
| (D-053) | 미가입 이메일 구성원 추가 시도 감사 `WORKSPACE_MEMBER_ADD_REJECTED` 추가 — 별도 트랜잭션, 이메일 미기록 | 같은 트랜잭션으로 바꾸면 테스트 실패 확인 |

Phase 2 게이트 시점 결과: 백엔드 `./gradlew build` 390 테스트 통과, 프런트 203 테스트·E2E 10 통과(axe serious/critical 0). Java 의존성 취약점 점검은 여전히 **미검증**.

---

# Phase 3 (P3-T05) — 프로젝트·팀·Task·구성원 제거 연쇄 (반증형)

> 작성: security-reviewer (P3-T05) · 2026-10-31 · 기준 커밋 `593ff3d`(P3-T01·T02·T03 포함) · 방식: 반증("뚫어 보자") — `.claude/skills/taskflow-security-review`.
> 근거 결정: D-010, D-013·D-013a·D-044, D-018·D-019a·D-019b, D-020, D-039, D-042, D-047, D-052, D-053, D-055, D-057, ADR-011 §3.4.
> 프로덕션 코드는 고치지 않았다(가드 깨뜨려 보기의 임시 변경은 모두 원복 — `git diff -- apps/api/src/main` 비어 있음). 결함은 재현 테스트와 함께 소유 작업자에게 되돌린다.
> 위 Phase 2 절(S-01~S-03)은 그대로 둔다 — S-02·S-03 은 수용된 위험이라 다시 보고하지 않는다.

## P3-1. 검토 범위 — Phase 3 의 26개 오퍼레이션

| 묶음 | 오퍼레이션 (필요한 역할 — 계약 설명·D-013a·D-039·D-044·D-047) |
|---|---|
| project (11) | `listProjects`(읽을 수 있는 것만, `workspaceId` 접근 불가 → 404) · `createProject`(워크스페이스 구성원 누구나) · `getProject`(읽기) · `updateProject`·`archiveProject`·`restoreProject`(유효 MANAGER) · `listProjectMembers`(읽기) · `addProjectMember`·`addProjectMembersFromTeam`·`updateProjectMember`(유효 MANAGER) · `removeProjectMember`(유효 MANAGER 또는 본인 — 소유자는 422) |
| task (7) | `listTasks`·`getTask`(읽기, VIEWER 포함) · `createTask`·`updateTask`·`archiveTask`·`restoreTask`·`replaceTaskParticipants`(MEMBER 이상 — VIEWER 403) |
| team (6) | `listTeams`·`listTeamMembers`(워크스페이스 구성원) · `createTeam`·`updateTeam`·`addTeamMember`·`removeTeamMember`(OWNER·ADMIN) |
| 기타 (2) | `listWorkflowStatuses`(읽기) · `removeWorkspaceMember`(OWNER·ADMIN, OWNER 대상은 OWNER 만, 본인 탈퇴 — 프로젝트·팀 연쇄) |

코드 검토: `apps/api/src/main/java/com/taskflow/{project,team,workflow,task,customfield,workspace}/**` 의 접근 판정(`ProjectAccessService`·`ProjectPolicies`·`TeamAccess`·`WorkspaceAccessService`), 서비스(`ProjectService`·`ProjectMemberService`·`ProjectCreator`·`TaskService`·`TaskQueryService`·`TaskMembershipCleanup`·`TeamService`·`TeamMemberService`·`WorkspaceMemberService.remove`), JDBC 저장소의 접근 SQL·정렬·LIKE·잠금(`JdbcProjectRepository`·`JdbcTaskQueryRepository`·`JdbcTaskRepository`·`JdbcProjectMemberRepository`·`JdbcTeamMemberRepository`·`JdbcWorkflowStatusRepository`), 요청 DTO(`ProjectRequests`·`TaskRequests`·`TeamRequests`)와 전역 바인딩(`RequestErrors`·`UuidFormatConfiguration`·`application.yml` 의 `fail-on-unknown-properties`), 오류 처리(`GlobalExceptionHandler`·`MariaDbSqlExceptionTranslator`).

## P3-2. 가설별 판정

| # | 가설 (반증 시도) | 판정 | 근거(테스트) |
|---|---|---|---|
| 1 | IDOR: 다른 워크스페이스 사용자(OTHER)·같은 워크스페이스 비구성원(NONMEM)이 26개 모두 404, 본문 = 무작위 UUID 의 404, 목록이 접근 불가 항목을 섞지 않음 | **결함 없음** | 세 매트릭스의 OTHER·NONMEM 셀 전부(404 + 본문 동일 + 부작용 없음 + MANAGER 대조군 성공). `listProjects`·`listTasks`·`listTeams`·`listProjectMembers` 는 항목·`totalElements` 모두 제외(`listsAndAggregatesNeverIncludeInaccessibleOrArchivedData`, 매트릭스 `onSuccess`). 본문은 같지만 응답 시간 차이는 재지 않음 → P3-S-02(PLAUSIBLE) |
| 2 | 역할: VIEWER 쓰기 403, MEMBER 의 설정·구성원 관리 403, MANAGER·암묵 MANAGER 허용 범위, 암묵 MANAGER 는 담당자·참여자·소유자가 될 수 없음(D-057) | **결함 없음** | 매트릭스 VIEWER·MEMBER·MANAGER·WS_ADMIN·WS_OWNER 열(암묵 MANAGER 는 MEMBER 이상 동작 전부 허용, 구성원 목록에 없음), 권한 상승 행 `updateProjectMember(self→MANAGER)`(VIEWER·MEMBER 403), `foreignReferencesFailExactlyLikeMissingOnes`(암묵 MANAGER 담당자 422 `ASSIGNEE_NOT_ALLOWED`·참여자 422 `PARTICIPANT_NOT_ALLOWED`·소유자 422 `PROJECT_OWNER_NOT_MANAGER` — 없는 사용자와 같은 본문) |
| 3 | 참여자 ≠ 권한(D-020) | **결함 없음** | Task 매트릭스의 `PARTICIPANT_VIEWER` 열 — 그 Task 의 참여자인 VIEWER 도 쓰기 5개 모두 403(전제 단언: 참여자로 등록됨). 비구성원은 참여자가 될 수 없음(422, 없는 사용자와 같은 본문) |
| 4 | 구성원 제거·강등 직후 같은 세션의 다음 요청부터 차단(캐시 없음) | **결함 없음** | `revocationAppliesFromTheVeryNextRequestOfTheSameSession`: (a) 프로젝트 구성원 제거 → 프로젝트·Task·목록 404/제외 (b) VIEWER 강등 → 다음 쓰기 403 (c) 명시 멤버십 없는 워크스페이스 ADMIN → MEMBER 강등 → 암묵 MANAGER 와 함께 접근 상실(404) (d) 명시 VIEWER 인 ADMIN 강등 → 유효 역할 VIEWER(403) (e) 워크스페이스 구성원 제거 → 보관 프로젝트 포함 그 워크스페이스 전부 404·팀 404, 자기 PERSONAL 은 유지 |
| 5 | 보관 읽기 전용, 판정 순서 404 → 403 → 409(비구성원에게 보관 여부·존재가 새지 않음) | **결함 없음** | `archivedProjectsAnswerHiddenThenForbiddenThenConflict`(프로젝트 쓰기 5종 + 본인 탈퇴: OTHER·NONMEM 404 = 없는 ID, VIEWER·MEMBER 403, MANAGER·암묵 MANAGER 409 `PROJECT_ARCHIVED`, 소유자 본인 탈퇴도 보관 409 가 422 보다 먼저), `archivedTasksParentsAndProjectsAnswerHiddenThenForbiddenThenConflict`(보관 Task 409 `TASK_ARCHIVED` — 옛 version 이어도, 보관 부모 아래 생성·하위 단독 복원 409 `PARENT_ARCHIVED`, 보관 프로젝트 안 Task 쓰기 7종 409 `PROJECT_ARCHIVED` — 멱등 보관도) |
| 6 | 잘못된 참조 차단 + 존재 비노출 | **결함 없음** | 다른 프로젝트(요청자가 읽을 수 있는 것 포함)·다른 워크스페이스의 상태·부모 Task, 비구성원·VIEWER·암묵 MANAGER 담당자, 다른 워크스페이스 팀(`createProject`·`updateProject`·`addProjectMembersFromTeam`), 비구성원 소유자, 다른 워크스페이스 사용자(구성원·팀 구성원 추가, 구성원 경로) — 모두 계약의 422/404 이고 **없는 ID 와 같은 본문**, 500 없음, 상태 불변. 목록 필터의 남의 상태·담당자·마일스톤은 빈 결과 |
| 7 | 대량 할당 | **결함 없음** | 서버 소유 필드(`ownerId`·`projectId`·`workspaceId`·`createdBy`·`completedAt`·`archivedAt`·`version`(생성)·`position`·집계 등), DTO 내부 "보냄" 표시(`nameSent`·`titleSent`·`assigneeIdSent` 등 — private 필드가 바인딩되지 않음), 대소문자만 다른 이름 → 400 `UNKNOWN_FIELD`, 아무것도 생성·변경되지 않음(세 클래스의 `serverOwnedAndUnknownFieldsAreRejectedNotBound`). 생성자가 소유자·MANAGER 가 되는 것을 본문으로 바꿀 수 없음(`createProject` 셀 `onSuccess`) |
| 8 | 집계 SPI 누출 | **결함 없음** | `taskCounts`(목록 = 상세), 상태별 `taskCount` 가 그 프로젝트의 보관되지 않은 Task 만 셈, 같은 워크스페이스의 접근 불가 프로젝트(Task 4개)·보관된 접근 불가 프로젝트·다른 워크스페이스 프로젝트는 항목·전체 수·`archived=true` 목록 어디에도 없음. 대조군: 워크스페이스 OWNER(암묵 MANAGER)에게는 숨겨진 프로젝트와 그 집계가 보임 |
| 9 | 경쟁에서 불변식·500 없음 | **결함 1건 (P3-S-01, CONFIRMED)** | Task 두 개의 부모를 서로 맞바꾸는 동시 요청이 MariaDB 교착(1213)으로 **500**. 나머지는 결함 없음: 워크스페이스 구성원 제거 ↔ 그 사람에게 프로젝트 멤버십·담당·참여·팀 소속 부여·팀 일괄 추가·그 사람의 프로젝트 생성(6종 × 3라운드 — 500 없음, 제거된 사람을 가리키는 행 0, 먼저 소유자가 됐으면 제거 422), 같은 사람의 팀 구성원 동시 추가(201 + 409, 1명). 소유권 이전 ↔ 강등·제거와 구성원 제거 ↔ 담당 지정은 기존 테스트가 덮음(`ProjectOwnershipConcurrencyIntegrationTest`·`TaskConcurrencyIntegrationTest`) |
| 10 | CSRF: 새 쓰기 오퍼레이션 전부 토큰 없으면 403 `CSRF_INVALID` | **결함 없음**(기존 테스트가 이미 덮음) | `contract.ContractSecurityCrossCheckTest` 가 계약의 **모든** 비GET 오퍼레이션(26개 포함)을 없는 ID 로, `ProjectTeamSecurityIntegrationTest`(19개)·`TaskAccessIntegrationTest`(Task 쓰기)가 **실재 ID** 로 토큰 없음 403 + 부작용 없음을 확인 — 중복이라 새 테스트를 더하지 않았다(최종 `clean build` 에서 함께 실행·통과) |
| 11 | 입력·주입 | **결함 없음** | 정렬은 허용 목록 → enum switch 로만 SQL(주입 시도 `name;DROP TABLE projects`·`p.name`·`(select 1)`·대문자 방향 등 400), LIKE `% _ \` 는 글자 그대로(`listProjects` — Task 는 기존 테스트), 페이지 int32 끝(2147483647)은 빈 결과(OFFSET 은 long — 500 없음)·넘으면 400, 크기 1~100, enum·UUID(24자 Base64·짧은 형식)·불리언·날짜 엄격 400 |
| 12 | 민감정보 | **결함 없음** | 매트릭스·시나리오의 모든 problem 응답에 예외·SQL·스택·패키지 이름 없음(교착 500 도 `INTERNAL_ERROR` + 고정 문장 + traceId 만), `UserSummary` 만 쓰는 표현(Project·Task·Team·목록)에 이메일 없음 — 이메일은 계약이 허용한 `ProjectMember`·`TeamMember` 에만. Phase 3 모듈에 로그 출력 없음, 감사 `details` 는 역할·팀 ID·`selfRemoval` 뿐 |

## P3-3. 결함 표

| ID | 심각도 | 판정 | 위치(파일:줄) | 재현 테스트 | 재현 절차 | 권고 수정 | 소유 |
|---|---|---|---|---|---|---|---|
| P3-S-01 | LOW | **CONFIRMED** (결정적 재현 3/3, 서버 로그 `Error: 1213-40001: Deadlock found when trying to get lock` → `CannotAcquireLockException` → 500) | `apps/api/src/main/java/com/taskflow/task/application/TaskService.java:173-180`(부모가 바뀌면 `lockNewParent` = **새 부모** 행 `FOR UPDATE` → 그다음 **자기** 행 `lockById`), `:384-385`(`lockNewParent`) | `security.TaskAccessSecurityTest#swappingTwoTasksParentsConcurrentlyNeverAnswers500` (빨강 — 올바른 동작 "성공 1 + 계약 4xx 1, 500 없음" 을 단언한 채 둔다) | 같은 프로젝트의 최상위 Task A·B 에 MEMBER 둘이 동시에 `PATCH /tasks/A {parentTaskId: B}`·`PATCH /tasks/B {parentTaskId: A}` → 요청 ①은 B→A, ②는 A→B 순서로 Task 행을 잠가 서로를 기다림 → 교착 피해자가 500 `INTERNAL_ERROR`. 테스트는 별도 연결로 B 행을 잡아 두고 두 요청이 모두 잠금 대기에 들어간 것을 root 연결(`INNODB_TRX`)로 확인한 뒤 놓는다(타이밍 운 없음). 3개 이상의 순환 지정(A→B, B→C, C→A)도 같은 원인 | ADR-011 §3.4 "같은 종류는 id 오름차순" 을 지킨다 — 부모가 바뀌는 수정은 **자기 행과 새 부모 행을 한 번에 id 오름차순으로** 잠근 뒤(`TaskRepository.lockByIds` 가 이미 `ORDER BY id FOR UPDATE`) 잠긴 값으로 부모 규칙(하위 아님·보관 아님·하위 200·자기 하위 없음)을 판정한다. 영향: 무결성은 지켜진다(생존 요청 1건만 반영, 깊이 1 유지 — 테스트가 확인), 가용성·계약("동시 수정 경쟁은 DB 오류를 노출하지 않는다" — README §2.2) 위반. 1213 을 409 로 바꾸는 안전망은 ADR-011("교착은 500, 반복되면 잠금 순서 위반을 찾는다")과 달라 하려면 Queen 결정 | backend (task, P3-T02) |
| P3-S-02 | LOW | PLAUSIBLE / UNVERIFIED | `apps/api/src/main/java/com/taskflow/task/application/TaskService.java:358-359`·`TaskQueryService.java:36-37`(`findProjectId` → `access`), `apps/api/src/main/java/com/taskflow/team/application/TeamAccess.java:32-33`(`findById` → `membership`) | 없음 — 응답 시간은 MockMvc 로 신뢰성 있게 잴 수 없다 | 존재 은닉 404 의 **본문**은 없는 ID 와 같다(검증됨). 그러나 "있지만 읽을 수 없는" Task·팀은 SQL 2회, "없는" ID 는 1회라 응답 시간 차이로 존재 여부를 추정할 수 있을 수 있다. 공격자가 그 UUIDv7(무작위 74비트)을 이미 알아야 하고, 얻는 것은 "그 ID 가 어딘가에 있다" 뿐이다. 프로젝트·워크스페이스 경로는 1회 조회라 해당 없음 | 수용 가능(Phase 2 S-02 — D-054 와 같은 성격). 필요하면 접근 판정을 한 번의 조인 조회(Task ID → 프로젝트 → 요청자 멤버십)로 합쳐 균일화 | backend (task, team) |

CRITICAL·HIGH·MEDIUM 결함은 없다.

### 관찰 (결함 아님 — 계약·결정대로지만 알아 둘 것)
- **소유자는 권한 경계가 아니다**: 유효 MANAGER 면(암묵 MANAGER 가 자신을 명시적 MANAGER 로 추가한 경우 포함) `updateProject.ownerId` 로 소유권을 가져온 뒤 이전 소유자를 강등·제거할 수 있다 — 계약 `updateProject`(권한 유효 MANAGER)·D-019b(소유자는 "명시적 MANAGER 최소 1명" 불변식을 위한 장치) 그대로다. 생성자 보호가 필요하면 제품 결정이 필요하다.
- 이메일은 `listProjectMembers`(프로젝트 VIEWER 포함)·`listTeamMembers`(워크스페이스 구성원)에 보인다 — 계약 `ProjectMember`·`TeamMember` 가 허용하고, 같은 사람들이 Phase 2 의 `listWorkspaceMembers` 로 이미 볼 수 있다.
- **다층 방어가 실제로 동작**함을 가드 깨뜨려 보기에서 확인했다: 접근 판정을 부숴도 `getProject` 는 `JdbcProjectRepository.findRow` 의 SQL 접근 조건 때문에 404 를 유지했고, 목록 SQL 을 부숴도 `ProjectService.toView` 가 행마다 유효 역할을 다시 계산해 **닫힌 쪽(404)** 으로 실패했다(데이터 누출 없음).

## P3-4. 작성·실행한 부정 테스트

위치 `apps/api/src/test/java/com/taskflow/security/`. 매트릭스는 "행 = operationId(+ 대상 변형), 열 = 행위자, 셀 = 기대값" 데이터이고 오퍼레이션이 늘면 행만 추가한다. 셀마다 테스트 전략 §6.1 규칙 1~4(상태 + 코드, MANAGER 대조군의 **같은 요청**은 성공, 거부 뒤 DB 상태 불변, 404 본문 = 무작위 UUID 의 404)를 적용하고, 모든 응답이 `Client` 의 계약 검증(스키마·오퍼레이션별 오류 코드 — 게이트 ③·P-20)을 거친다. 셀마다 대상(프로젝트·Task·팀·구성원)을 새로 만들어 셀끼리 상태를 주고받지 않는다. 클래스마다 가드 테스트가 ① 계약의 Phase 3 오퍼레이션(태그 project·workflow / task / team + `removeWorkspaceMember`)이 빠짐없이 행으로 있고 ② 각 행의 요청이 그 operationId 에 닿는지(경로 오타로 다른 오퍼레이션을 시험하는 거짓 녹색 방지)를 본다.

| 클래스 | 내용 | 수 | 결과 |
|---|---|---|---|
| `SecurityWorld` | 공용 기준 데이터(W1·W2·공유 프로젝트·팀, 행위자 → 브라우저), 응답 공통 점검(내부 정보·이메일), 계약 대조(operationId·단계별 구현 오퍼레이션) | — | — |
| `ProjectAccessSecurityTest` | 매트릭스 16행 × 8열(M-01~M-07·M-16·W-11·W-14 + 권한 상승 행) + 가드 + 시나리오 7(권한 회수, 보관 판정 순서, 남의 참조, 대량 할당, 목록·집계 누출, 목록 입력, 워크스페이스 구성원 제거 경쟁 6종 × 3) | 136 | 136 통과 |
| `TaskAccessSecurityTest` | 매트릭스 7행 × 9열(M-08~M-12, + `PARTICIPANT_VIEWER`) + 가드 + 시나리오 5(보관 판정 순서, 남의 참조, 대량 할당, 목록 입력, 부모 맞바꾸기 경쟁) | 69 | 68 통과 · **1 실패 = P3-S-01**(의도된 빨강) |
| `TeamAccessSecurityTest` | 매트릭스 9행 × 5열(W-07·W-08·W-09·W-12·W-13 — 열은 워크스페이스 역할) + 가드 + 시나리오 3(남의 사용자, 대량 할당, 팀 구성원 동시 추가) | 49 | 49 통과 |

기존 테스트와의 관계: OTHER 의 404 동일 본문(19개)·무인증·CSRF 는 `ProjectTeamSecurityIntegrationTest`, Task 의 OTHER·NONMEM·VIEWER 는 `TaskAccessIntegrationTest` 가 이미 덮는다 — 이번 매트릭스는 그것을 §6 형식(전 행위자·대조군·부작용·본문 동일성)으로 한곳에 모으고, 빈 곳(NONMEM 본문 동일성, 암묵 MANAGER 열, 참여자 VIEWER 열, 권한 상승, 회수의 즉시 반영, 보관 판정 순서의 전 행위자, 남의 참조의 본문 동일성, DTO 내부 필드 대량 할당, 집계 누출, 워크스페이스 제거 경쟁, 교착)을 채웠다.

경쟁 시나리오의 실측 분포(비결정적): `assign`·`participate` 는 두 순서 모두(422 = 제거 먼저, 200 = 부여 먼저 → 제거 연쇄가 정리), 나머지는 "부여 요청이 잠금 전 판정을 통과한 뒤 워크스페이스 행에서 기다리다 잠금 뒤 재판정으로 422/404" — 사전 판정과 잠금 사이의 TOCTOU 를 막는 경로가 실제로 쓰였다.

테스트 하네스 메모(재사용 가치): `information_schema.INNODB_TRX` 는 InnoDB 캐시에서 나오며 **마지막 조회 뒤 100ms 가 지나야 다시 채워진다** — 25ms 간격으로 폴링하면 첫 조회 때의 상태가 계속 돌아와 잠금 대기를 영원히 못 본다(실측: 60초 동안 못 봄). 그래서 200ms 간격으로 폴링한다(`TaskAccessSecurityTest.awaitLockWaits`). 같은 방식의 기존 헬퍼 `migration/DepthGuardConcurrencyTest.awaitLockWait`(50ms 간격 — 이 클래스는 WBS-15 에서 `ParentFkConcurrencyTest` 로 이름을 바꿨다)는 첫 조회 때 이미 대기 중이어야만 동작한다 — 지금은 root 연결을 여는 시간 덕에 통과하지만 간헐 실패 위험이 있어 소유 작업자(database-engineer)가 간격을 100ms 넘게 늘리는 것을 권한다(보안 결함 아님).

## P3-5. 가드 깨뜨려 보기 (D-030, 테스트 전략 §14.2)

worktree 안에서 한 번에 하나씩 최소 변경 → 해당 클래스만 실행 → 기대한 단언에서 빨강 확인 → 즉시 원복. 끝에 `git diff --stat -- apps/api/src/main` 비어 있음, `TEMP-BREAK` 표식 0, 최종 검증은 `./gradlew clean build`(같은 길이 패치 원복의 mtime 함정 회피). 각 실행에서 원래 빨강인 P3-S-01 테스트는 셈에서 뺐다.

| # | 가드 (파일 — 무엇을 막는가) | 부순 방법 | 빨강이 된 테스트 | 실패 지점 = 기대? | 원복 |
|---|---|---|---|---|---|
| G1 | `project/domain/ProjectPolicies.java` `effectiveRole` — 비구성원(워크스페이스 MEMBER)은 프로젝트 역할 없음 | `Optional.ofNullable(explicitRole)` → 없으면 VIEWER | 21건: 프로젝트 매트릭스 NONMEM 셀 11(예: `listProjectMembers × NONMEM` 기대 404 → 실제 200 — 구성원 이메일 노출), Task 매트릭스 NONMEM 셀 7, 시나리오 3(권한 회수·보관 순서 2) | 예 — 상태 단언. `getProject × NONMEM`·`listProjects × NONMEM` 은 SQL 접근 조건(`findRow`·목록) 덕분에 녹색 유지(다층 방어) | 원복, diff 0 |
| G2 | `task/application/TaskService.java` `update` — VIEWER 쓰기 차단(최소 MEMBER) | `ProjectRole.MEMBER` → `VIEWER` | 3건: `updateTask × VIEWER`·`× PARTICIPANT_VIEWER`(기대 403 → 200, 제목이 실제로 바뀜), 보관 순서 시나리오(VIEWER 가 403 대신 409) | 예 | 원복, diff 0 |
| G3 | `project/application/ProjectAccessService.java` `requireWritable` — 보관된 프로젝트의 하위 쓰기 409 | 보관 검사 무력화 | 1건(단언 31개 실패): 보관 프로젝트 안 `createTask × MEMBER` 등이 409 대신 201·200·`TASK_ARCHIVED`·`VERSION_CONFLICT` | 예 | 원복, diff 0 |
| G4 | `project/infrastructure/persistence/JdbcProjectRepository.java` `ACCESSIBLE` — 목록 SQL 의 접근 조건 | `vm.role IN ('OWNER','ADMIN')` → `('OWNER','ADMIN','MEMBER')` | 4건: `listProjects(workspaceId)·(q) × NONMEM`, 목록·집계 누출 시나리오, 권한 회수 시나리오 — 목록이 404 로 실패(`toView` 가 닫힌 쪽으로 실패, 누출 없음) | 예(목록 셀은 200 대신 404) | 원복, diff 0 |
| G5 | `src/main/resources/application.yml` `spring.jackson.deserialization.fail-on-unknown-properties: true` — 대량 할당 차단 | `false` | 3건: 세 클래스의 `serverOwnedAndUnknownFieldsAreRejectedNotBound`(위조 본문이 201 로 받아들여짐) | 예 | 원복, diff 0 |

## P3-6. 실행 결과

| 명령 | 결과 |
|---|---|
| `cd apps/api && ./gradlew test --tests 'com.taskflow.security.*'` | 256 tests, 1 failure(P3-S-01 — 의도된 빨강), 기존 보안 테스트 2개 포함 |
| `cd apps/api && ./gradlew clean build` (원복 뒤 최종) | **803 tests, 1 failure(P3-S-01), 0 errors, 0 skipped**(77 스위트, 약 47초) — 기준 549 + 새 254. P3-S-01 외 실패 없음 → `BUILD FAILED`(의도된 빨강 1건 때문). ArchUnit·계약 드리프트·마이그레이션 테스트 포함 |
| `cd apps/web && npm audit --omit=dev --audit-level=high` | found 0 vulnerabilities(전체 `npm audit` 도 0) |

## P3-7. 의존성

- Phase 3 는 의존성을 바꾸지 않았다(`e892428..593ff3d` 에서 `apps/web/package.json`·`package-lock.json`·`apps/api/build.gradle` 변경 0).
- 프런트: `npm audit` 0건(2026-10-31). 프런트 원시 HTML 싱크(`dangerouslySetInnerHTML`·`innerHTML`·`eval`·`new Function`) 0건(`apps/web/src` 검색) — 제목·설명은 텍스트로만 렌더링.
- 백엔드(Java): 무료 SCA 도구를 실행하지 않음 → **미검증**(Phase 2 와 같음).

## P3-8. 검증하지 못한 범위·남은 위험

- **P3-S-02 타이밍**: 측정하지 않음(PLAUSIBLE).
- **요청 본문 크기 상한**: JSON 요청에는 서버 차원의 본문 상한이 없다 — 설명 20,000자 같은 제한은 Jackson 이 문자열을 다 읽은 뒤 판정된다(대용량 본문의 메모리 압박). 이번 오퍼레이션 고유 문제가 아니어서 시험하지 않음 → Phase 8 운영 강화(리버스 프록시·Tomcat 상한) 항목.
- **쓰기 남용 한도 없음**: Task·프로젝트·팀 생성 등 Phase 3 쓰기에는 레이트 리밋이 없다(MVP 범위 — D-031 은 인증·구성원 추가만). 권한 있는 사용자만 가능.
- **3개 이상 Task 의 순환 부모 지정 교착**: P3-S-01 과 같은 원인으로 보지만 따로 재현하지 않음.
- **사용자 정의 필드(USER 값) 정리·필드 참조 비노출**: Phase 3 은 필드가 없어 `CustomFieldValueService` 가 자리만 있다(값을 보내면 422) — Phase 4 검토 항목.
- 다중 인스턴스·세션 쿠키 심기(D-012a)·Java 의존성 CVE 는 Phase 2 와 같이 범위 밖/미검증.

### Phase 4 이후 검토 제안
1. P3-S-01 수정 뒤 같은 테스트로 회귀 확인. Phase 5 의 의존성 추가(D-022 — 프로젝트 행 배타 잠금 먼저)도 "두 Task 행은 id 순으로" 원칙을 지키는지 같은 결정적 재현 방식(행 하나를 잡아 두고 `INNODB_TRX` 로 대기 확인)으로 시험한다.
2. Phase 4: 상태 보관 ↔ 상태 지정·복원 경쟁(D-048 A-07 — ADR-011 의 체크리스트), 다른 프로젝트 필드 ID 의 오류 경로가 `fieldKey` 를 드러내지 않는지(D-050), 구성원 제거 시 USER 필드 값 삭제(D-041 P-03), 워크플로·필드 관리 오퍼레이션은 테스트 전략 §6.9 대로 `WorkflowStatusAccessSecurityTest`·`CustomFieldAccessSecurityTest` 에 같은 행 구조로(`ProjectAccessSecurityTest` 의 가드는 Phase 3 오퍼레이션만 강제한다).
3. Phase 6 첨부·댓글은 §6.7(U) 표 전체 + 미리보기 헤더, Phase 7 대시보드는 TS-14(접근 불가 프로젝트 집계 비노출) — 이번 `listsAndAggregatesNeverIncludeInaccessibleOrArchivedData` 를 확장한다.

## P3-9. 조치 결과 (Queen, 2026-10-31 — Phase 3 게이트)

| ID | 조치 | 확인 |
|---|---|---|
| P3-S-01 | **수정**(P3-FIX-B1, 커밋 7e95a23) — 부모 변경은 새 부모 사전 판정 → {자기, 새 부모} 한 문장 id 오름차순 잠금(`lockByIds`, `FORCE INDEX (PRIMARY)`) → 재판정. 같은 원인의 다른 경로도 정리: 하위 Task 복원은 상태 행 → 부모 → 자기, 잠금 문장은 기본 키 범위 고정(범위 훑기 계획의 과잉 잠금 실측). 규칙은 ADR-011 §3.4 "Task 행끼리의 잠금" ①~⑤(D-059) | 재현 테스트 녹색 — 단언을 "정확히 200 하나 + 422 `INVALID_PARENT_TASK`" 로 좁힘. 세 Task 고리(A→B·B→C·C→A) 포함 결정적 회귀 `task.TaskLockOrderIntegrationTest` 5개. 가드 부수기 G1(옛 순서)·G2(사전 판정 제거)·G3(옛 복원 순서)·G4(범위 훑기 계획) 모두 빨강 → 원복 |
| P3-S-02 | **위험 수용**(D-059) — Phase 2 S-02 와 같은 성격(UUIDv7 을 알아야 하고 얻는 정보는 존재 여부뿐). Phase 8 성능 점검 때 접근 판정을 조인 1회로 합칠지 재검토 | — |
| (관찰) | 소유자는 권한 경계가 아님 — 계약·D-019b 대로 수용(D-059) | — |
| (하네스) | `INNODB_TRX` 100ms 캐시 때문에 50ms 폴링은 대기 진입을 놓칠 수 있음 → 공용 `support/LockWaits`(조회 간격 > 100ms)로 통합, `migration.ParentFkConcurrencyTest` 도 사용 | 0~90ms 간격은 대기를 못 보고 120·200ms 는 첫 조회에서 봄(실측) |

Phase 3 게이트 시점 결과(Queen 재실행): 백엔드 `./gradlew clean build` **823 테스트 통과**(보안 부정 테스트 매트릭스 + P3-FIX-B2 의 E-17 실패 주입 원자성 6 — 500 본문에 트리거 카나리·SQL·예외가 없음(V-09) 포함 — 과 E-19 N+1 SQL 수 6), 프런트 333 테스트, E2E 18 연속 2회 통과(axe serious/critical 0). Java 의존성 취약점 점검은 여전히 **미검증**, `npm audit --omit=dev --audit-level=high` 0.

---

# Phase 4 (P4-T05) — 워크플로·사용자 정의 필드 (반증형)

> 작성: security-reviewer (P4-T05) · 2026-10-31 · 기준 커밋 `f5b6d8c`(P4-T01 `9218b1d` + P4-T02 `a31957a` 통합 — main 은 그 뒤 프런트·문서만 바뀌었고 `apps/api/src/main`·의존성 파일 diff 0 을 확인) · 방식: 반증("뚫어 보자") — `.claude/skills/taskflow-security-review`.
> 근거 결정: D-010, D-012·D-012a, D-013·D-013a, D-015·D-015a, D-019, D-021, D-027, D-042, D-046, D-048 A-07·A-16·A-19, D-049, D-050, D-052, D-059~D-062, ADR-004, ADR-011 §3.4.
> 운영 코드는 고치지 않았다(가드 깨뜨려 보기 20건의 임시 변경은 모두 원복 — 대상 9개 파일 sha1 일치, `GUARD-BREAK` 0, `git diff -- apps/api/src/main` 비어 있음). 구현 작업자의 `WorkflowStatusAccessSecurityTest`(45)·`CustomFieldAccessSecurityTest`(69)는 믿지 않고, 덮지 않은 대상 상태·우회 경로를 새 클래스 4개로 쳤다(두 매트릭스는 손대지 않음).
> 앞 절의 수용된 위험(S-02·S-03·P3-S-02)은 다시 보고하지 않는다 — 같은 성격이 새 엔드포인트에 있으면 "관찰"에 적는다.

## P4-1. 검토 범위 — Phase 4 의 13개 오퍼레이션 + Task 변경 경로

| 묶음 | 오퍼레이션 (필요한 역할 — 계약 설명·D-013·D-039) |
|---|---|
| workflow (5) | `createWorkflowStatus`·`replaceWorkflowTransitions`(프로젝트 경로, 유효 MANAGER) · `updateWorkflowStatus`·`archiveWorkflowStatus`(**경로에 프로젝트 없음** `/workflow-statuses/{id}` — 상태의 프로젝트로 판정, 유효 MANAGER) · `getWorkflowTransitions`(읽기) |
| customfield (8) | `listCustomFields`(읽기) · `createCustomField`(유효 MANAGER) · `updateCustomField`·`archiveCustomField`·`restoreCustomField`·`createCustomFieldOption`(`/custom-fields/{id}`) · `updateCustomFieldOption`·`archiveCustomFieldOption`(`/custom-field-options/{id}`) — 경로에 프로젝트 없음, 유효 MANAGER |
| task (Phase 4 변경) | `createTask`·`updateTask` 의 `customFieldValues`(MEMBER 이상 — 해석·유형·옵션(D-062)·USER·필수), `updateTask` 의 상태 변경(`TransitionPolicy` — `TRANSITION_NOT_ALLOWED`), `getTask`·`listTasks` 응답의 활성 필드 값·USER 의 `user` 표시 |

코드 검토: `workflow/**`(`WorkflowStatusService`·`WorkflowTransitionService`·`TransitionPolicy`·`WorkflowQueryService`·JDBC 2·요청 DTO), `customfield/**`(`CustomFieldDefinitionService`·`CustomFieldValueService`·`CustomFieldValueQuery`·`CustomFieldSettings`·JDBC 2·요청 DTO), `project/application/ProjectSettings*`, task 의 `TaskService`(전환 검사)·`TaskStatusArchivingHandler`·`CustomFieldUserLookupProvider`·`TaskViewAssembler`·`CustomFieldValueInputs`·`TaskRequests.ExactJsonValueDeserializer`, 스키마 V4·V5(`task_activities`)·V6(값 테이블 8종 복합 FK), 전역 Jackson 설정·`UuidFormatConfiguration`·`GlobalExceptionHandler`.

## P4-2. 가설별 판정

| # | 가설 (반증 시도) | 판정 | 근거(테스트) |
|---|---|---|---|
| 1 | IDOR — 경로에 프로젝트가 없는 쓰기 8종이 OTHER·NONMEM 에게 대상 상태(활성·보관된 상태/필드/옵션·보관된 필드 안의 옵션·**보관된 프로젝트**의 엔터티)와 무관하게 무작위 UUID 와 problem 필드 단위로 같은 404, 다른 종류 엔터티의 ID·Task ID 도 같음, 본문에 이름·키·라벨 없음, 부작용 없음 | **결함 없음** | `WorkflowCustomFieldIdorSecurityTest#pathlessSettingsEntitiesAreHiddenInEveryStateExactlyLikeRandomIds`(8 오퍼레이션 × 6 대상 × 2 행위자 = 96 셀). 보관된 프로젝트의 프로젝트 범위 6종(읽기 3·쓰기 3)도 같음(`#archivedProjectSettingsAreHiddenFromOutsidersAndFrozenForEveryone`). 다층 방어: `locate` 를 부숴도 `requireRole` 이 404 를 유지하지만 `detail` 이 "Project was not found." 로 달라져(존재 오라클) **필드 단위 본문 비교가 잡는다**(G1·G2) |
| 2 | 역할·판정 순서 — 쓰기 MANAGER 만, 읽기 구성원 모두, 암묵적 MANAGER 경계, 404 → 403 → 409 가 존재·보관 여부를 흘리지 않음 | **결함 없음** | 기존 매트릭스(VIEWER·MEMBER 403, MANAGER·WS_ADMIN·WS_OWNER 2xx) + 새 셀: 보관된 엔터티·보관된 프로젝트에서도 VIEWER·MEMBER 는 **403 이 먼저**(보관 여부를 보기 전), MANAGER·WS_OWNER 는 보관 프로젝트의 대상에 **409 `PROJECT_ARCHIVED` 가 먼저**(보관된 필드·상태여도, 멱등 보관이어도, `TEXT` 필드에 옵션 추가여도 — G5). 암묵적 MANAGER: 워크스페이스 ADMIN → 쓰기 201 → MEMBER 강등 직후 같은 세션 404 → 명시적 VIEWER 추가 403 → ADMIN 복귀 시 명시 VIEWER 여도 201(D-013 "또는" — `#implicitManagerRightsFollowTheWorkspaceRoleOnTheVeryNextRequest`, G4) |
| 3 | 교차 프로젝트 참조 — 남의 상태(Task 상태·대체 상태·전환 규칙), 남의 필드·옵션·다른 필드의 옵션(Task 값) 거부, 남의 `fieldKey`·이름·라벨 비노출(D-050), DB 복합 FK 가 마지막 방어선으로 500 을 내는 경로 | **결함 없음 — 지금 코드에 500 경로 없음** | 상태: 기존 `foreignStatusReferencesFailExactlyLikeMissingOnes`·TS-04. 필드: 요청자가 **읽을 수 있는** 같은 워크스페이스 프로젝트의 필드·외부 필드·없는 ID 를 정의 유형에 맞춘 값·틀린 유형·형식 오류로 생성·수정 모두 — 단계(400 → 422 `CUSTOM_FIELD_NOT_IN_PROJECT`)와 problem 이 같고 다른 것은 위치의 제출 ID 뿐(**유형 오라클 없음**), 본문의 남의 키·이름·라벨 0, 값 행 0(`CustomFieldValueAttackSecurityTest#foreignFieldIdsAreIndistinguishableFromRandomIdsAtEveryStage`, 24 셀). "P4-T02 가드 G2 가 500" 보고 확인: 앱 판정(해석의 프로젝트 범위·유형 일치·옵션 소속·USER 구성원)을 하나라도 빼면 복합 FK `(project_id, field_id, field_type)`·`(field_id, option_id)`·`(project_id, user_id)` 가 거부해 **500** 이 된다(G6b·G7·G8·G9 에서 실측) — 판정이 있는 지금은 모두 422. 경쟁: 필드 정의 쓰기 = 프로젝트 행 X, 값 쓰기 = 프로젝트 행 S 로 직렬화. 옵션 보관 ↔ 그 옵션 선택은 D-062 수용대로 잠그지 않지만 옵션은 지우지 않으므로 FK 실패가 없다(코드 검토) |
| 4 | USER 값 — 비구성원·다른 워크스페이스·제거된 구성원·VIEWER(계약대로)·응답 `user` 누출 | **결함 없음** | VIEWER 허용(계약 "명시적 구성원, 역할 무관"), `user` = `{id, displayName}` 뿐 — 수정 응답·상세·목록에 이메일 0. 다른 프로젝트의 구성원·외부인·암묵적 MANAGER·없는 ID → 같은 problem 의 422 `CUSTOM_FIELD_VALUE_INVALID`. 제거된 구성원: 값이 지워지고 이름이 응답에 남지 않으며 다시 지정하면 없는 사용자와 같은 422(`#userValuesAcceptOnlyCurrentExplicitMembersAndRevealNoMoreThanAName`, G8) |
| 5 | 대량 할당·불변 필드 | **결함 없음** | 기존(`fieldKey`·`fieldType`·`category`·`projectId`·`archived(At)`·`id`·`createdAt`·`fieldId`) + 새로: DTO 내부 표시 `colorSent`·`settings.multilineSent`·`settings.decimalPlacesSent`·`customFieldValues[i].valueSent`, `settings.foo`, 필드 수정의 `options`, 값 항목의 `fieldKey`·`projectId`·`user`·`taskId` → 모두 400 `UNKNOWN_FIELD`(바인딩되지 않음 — `ScalarCoercionSecurityTest#internalFlagsUnknownSettingsAndEmptyStringsNeverBindOrAnswer500`·`CustomFieldValueAttackSecurityTest#typeConfusion…`, G20). 상태 수정 `isDefault: false` → 400 `INVALID_VALUE`, `isDefault: ""` → 400 `REQUIRED` |
| 6 | 보관 옵션 유예(D-062) 우회 — 판정 근거가 서버 저장 값인지 | **결함 없음** | 근거는 **그 Task·그 필드의 지금 저장 값**뿐(`currentValues(taskId)` — Task 행 잠금 뒤 읽음): 다른 Task 가 가진 것(SINGLE·MULTI), 같은 Task 의 다른 필드가 가진 것(SINGLE → SINGLE, MULTI → SINGLE), 가진 것 + 안 가진 보관 옵션 섞기, 새 Task 생성, 지운 뒤 다시 고르기(활동 이력은 근거 아님) → 모두 422 `CUSTOM_FIELD_OPTION_INVALID`·저장 0(`#archivedOptionGraceRestsOnlyOnWhatThisTaskAndFieldStoreNow`, G6·G6b) |
| 7 | 입력 강제 변환(D-062 남긴 것 1) — 타입 혼동으로 검증 우회·500 | **P4-S-01 (LOW, CONFIRMED)** — 계약 이탈, 우회·500 없음 | 아래 P4-3. 사용자 정의 필드 **값**(NUMBER·BOOLEAN·DATE·선택형)은 `JsonNode` 유형 검사라 강제 변환이 없다(`"5"`·`"true"`·`1`·숫자 날짜·숫자 옵션 → 400 `INVALID_FORMAT`). 빈 문자열은 null 로 바뀌지만 `@JsonSetter(nulls = FAIL)` 이 걸려 400 `REQUIRED` — 처음 의심한 `settings.multiline: ""` → `CustomFieldSettings.Patch` 생성자 `IllegalArgumentException` → 500 경로는 **반증됨**(인증한 아무 사용자·없는 프로젝트로도 400 — `#internalFlags…`). 단 그 500 을 막는 것은 `SettingsInput.setMultiline` 의 `@JsonSetter(nulls = FAIL)` 하나뿐이다 — 지우면 비구성원·외부인이 없는 프로젝트 ID 로 500 을 낸다(G19) — 이제 테스트가 지킨다 |
| 8 | 원자성·잠금 — 상태 보관 이동·필드 정의 쓰기의 부분 반영, 무한 대기·교착 → 500 | **결함 없음**(교착은 분석만 — 부하 재현 안 함, P4-8) | E-17 실패 주입 7종 신규: 처음 옵션 포함 필드 생성(형제 위치 먼저 밀기), 필드 보관 + **감사 기록 실패**(감사 없는 보관 없음), 필드 이동의 형제 다시 매기기, 옵션 보관의 다시 매기기, 전환 규칙 교체(삭제 뒤 두 번째 INSERT), 기본 상태 전환(이전 기본 해제 뒤 지정), 기본 상태 생성 — 모두 아무것도 남지 않음 + 500 본문 은닉(`SettingsWriteAtomicitySecurityTest`, G10~G16). 기존 상태 보관 E-17 3종은 바깥 서비스를 부수면 2종 빨강, 이벤트 구독자(`MANDATORY`) 안의 실패 1종은 참여 프록시가 트랜잭션을 롤백 전용으로 표시해 여전히 원자적(G18 — 다층 방어, 약점 아님). 교착: 설정 쓰기 = 프로젝트 X(상태·정의) 또는 프로젝트 S + 필드 X(옵션), 값 쓰기 = 프로젝트 S + 자기 Task X + FK 의 부모 S 잠금이고, 값 INSERT 의 FK 검사는 보조 인덱스 순서상 `custom_field_definitions` 가 `custom_field_options` 보다 먼저라(소스 기준 추정 — 실측 아님) 순환을 찾지 못했다 |
| 9 | 오류 본문·로그 | **결함 없음** | 가드 깨뜨려 보기·E-17 에서 본 500 전부 `INTERNAL_ERROR` + 고정 문장 + `traceId` 뿐(카나리·SQL·예외·패키지 0 — `FailureTrigger.assertConcealedFailure`·`SecurityWorld.assertNoInternals`). Phase 4 모듈(workflow·customfield·task)에 로그 출력 없음, 감사 `details` 는 `fieldKey` 뿐 |
| 10 | 의존성 | **Phase 4 변경 없음** | P4-7 |
| 11 | CSRF — 실재 대상(기존 교차 검사는 없는 ID 로만 본다) | **결함 없음** | 실재 대상에 Phase 4 쓰기 11종 + 값을 쓰는 Task 쓰기 2종을 헤더 없이·`?_csrf=<token>` 쿼리로만 → 403 `CSRF_INVALID`·부작용 0, 헤더를 붙인 대조군은 200(`#tokenlessOrParameterTokenWritesOnRealTargetsAreRejectedAndChangeNothing`, G3) |
| 12 | 값의 경계 입력 | **P4-S-02 (LOW, CONFIRMED)** + 나머지 결함 없음 | DATETIME 연도 `0000`·윤초 `:60` 이 오류 없이 다른 값으로 저장(P4-3). 그 밖(임시 탐색 실측, 커밋하지 않음): `1e±2147483648`·1,200자리 숫자 → 400 `MALFORMED_REQUEST`, `1E+999999999`·`1e-999999999`·소수 10자리 → 400 `OUT_OF_RANGE`, DATE `0000-01-01`·`9999-12-31` 왕복 동일, TEXT 의 NUL 왕복 동일. 5,000단 중첩 배열 값 → 400(커밋한 테스트) |

## P4-3. 결함 표

| ID | 심각도 | 판정 | 위치(파일:줄) | 재현 테스트 | 재현 절차 | 권고 수정 | 소유 |
|---|---|---|---|---|---|---|---|
| P4-S-01 | LOW | **CONFIRMED** (11/11 사례가 2xx) | `apps/api/src/main/resources/application.yml:27-35`(`spring.jackson` — 강제 변환 설정 없음 = Jackson 3 기본값). 전역이라 모든 요청 DTO(Phase 4: `workflow/presentation/rest/WorkflowRequests.java`·`customfield/presentation/rest/CustomFieldRequests.java`·`task/presentation/rest/TaskRequests.java` 의 `version`) | `security.ScalarCoercionSecurityTest#p4s01ScalarCoercionWidensTheContractTypes` (빨강 — 계약대로 400 을 단언한 채 둔다) | 계약이 integer·boolean·string·문자열 enum 으로 정한 요청 필드에 다른 JSON 유형을 보내면 처리된다: `version: "0"`·`version: 0.9`(→ 0, **버림**)·`position: 1.5`(→ 1)·`category: 2`(→ DONE, **enum 서수**)·`fieldType: 0`(→ TEXT)·`required: 1`·`required: "true"`·`name: 123`(→ "123")·`decimalPlaces: 3.7`(→ 3)·`enforceTransitions: "true"`·Task `version: "0"`. 테스트 전략 TS-09("문자열·소수 → `INVALID_FORMAT`")와 계약 요청 스키마 위반. **보안 영향은 없다**: 변환된 값에도 권한·도메인 판정이 그대로 걸리고(DONE 을 `isDefault: 1` 로 기본 지정 422, ADMIN 의 `role: 0`(OWNER) 부여 403, MEMBER 의 서수 자기 승격 403), 사용자 정의 필드 값은 강제 변환이 없다(녹색 가드 `#coercionNeverWidensWhatTheServerAllows`, G17). 남는 위험: enum 서수가 Java 선언 순서에 묶여(예: `addWorkspaceMember` 의 `role: 0` 은 요청 enum 의 첫 값 ADMIN 으로 201 — 실측) 리팩터링이 조용히 의미를 바꿀 수 있고, 소수 버림으로 클라이언트 버그가 다른 `version` 과 맞을 수 있다 | 전역으로 스칼라 강제 변환·소수 → 정수·enum 서수를 끈다(Jackson 3 의 `ALLOW_COERCION_OF_SCALARS`·`ACCEPT_FLOAT_AS_INT`·enum 숫자 거부, 또는 `CoercionConfig` — 정확한 3.x 이름·Boot 4 속성은 수정 작업자가 확인). 프런트는 계약 유형만 보내므로 영향이 없을 것으로 보나 **전체 테스트·E2E 로 확인 필요**. 받아들이기로 하면 TS-09 문구·재현 테스트를 함께 정리(Queen 결정) | backend (shared — 전역 설정) |
| P4-S-02 | LOW | **CONFIRMED** (2/2) | `apps/api/src/main/java/com/taskflow/task/presentation/rest/CustomFieldValueInputs.java:46-47`(`DATETIME_TEXT` — 연도 `0000`·초 `60` 허용), `:173-182`(`Instant.parse` 가 `:60` 을 `:59` 로 접음), `apps/api/src/main/java/com/taskflow/shared/infrastructure/persistence/JdbcValues.java:33`(`utc` → Connector/J 의 `LocalDateTime` 바인딩이 연도 0 을 `0001-01-01` 로 저장) | `security.CustomFieldValueAttackSecurityTest#p4s02DateTimeValuesAreNeverSilentlyChanged` (빨강 — "400 이거나 왕복 값이 같다" 를 단언) | DATETIME 필드에 `0000-01-01T00:00:00Z` → 201, 저장·응답 `0001-01-01T00:00:00Z`. `2026-12-31T23:59:60Z` → 201, 저장·응답 `2026-12-31T23:59:59Z`. 둘 다 계약 입력(RFC 3339 `date-time` + 계약 패턴)인데 서버가 **오류 없이 값을 바꾼다** — 계약 설명·D-048 A-19 의 "반올림·절삭하지 않고 거부" 원칙과 어긋난다. 권한 영향 없음(MEMBER 이상만 쓴다), 무결성(제출한 값 ≠ 저장 값) | 연도 범위(예: 0001~9999 또는 MariaDB 공식 1000~9999)와 초 ≤ 59 를 400 `VALIDATION_FAILED`(`INVALID_FORMAT`)로 막고 계약 `DateTimeCustomFieldValueInput` 설명에 범위를 적는다(계약 변경 → Queen 승인). DATE 는 `0000-01-01` 도 왕복 동일(실측)이라 해당 없음 | backend (task presentation · customfield) |

CRITICAL·HIGH·MEDIUM 결함은 없다. **실패하는 테스트 2개 = 의도된 재현**(P4-S-01·P4-S-02) — 수정 라운드 뒤 녹색이 되어야 한다.

### 관찰 (결함 아님 — 수용된 성격이거나 계약·결정대로)
- **응답 시간 존재 오라클(P3-S-02 와 같은 성격 — D-059 수용)**: 경로에 프로젝트가 없는 엔드포인트의 "있지만 읽을 수 없는" 404 는 본문이 없는 ID 와 같지만(검증) 조회가 상태·필드 2회, 옵션 3회(`WorkflowStatusService.java:236`·`CustomFieldDefinitionService.java:364`, 옵션은 `:242`·`:281` 의 선조회 포함), 없는 ID 는 1회다. 재지 않음 — Phase 8 에서 P3-S-02 와 함께 판단.
- **계약 설명이 낡음**: `UserCustomFieldValue.user` 설명 "나중에 프로젝트에서 빠진 사용자도 이름을 보여 줄 수 있게" 는 D-041 P-03(제거 시 USER 값 삭제)과 맞지 않는다 — 실제로는 값이 지워지고 이름이 남지 않는다(검증). 설명만 정정(Queen).
- **암묵적 MANAGER 가 명시 VIEWER 를 이긴다**: 워크스페이스 OWNER·ADMIN 은 그 프로젝트의 명시 역할이 VIEWER 여도 설정을 쓸 수 있다(`ProjectPolicies.effectiveRole`) — D-013 "또는" 과 Phase 3 판정대로. 의도가 "명시 역할이 우선" 이라면 제품 결정이 필요하다(지금 테스트는 현 의미를 고정 — G4).
- **옵션 보관 ↔ 그 옵션 선택 경쟁**(D-062 수용): 잠그지 않아 보관 옵션을 가리키는 값 1건이 생길 수 있지만 옵션은 지우지 않으므로 FK 실패·500 이 없다(코드 검토).
- **긴 상태 보관**(D-061 남긴 것): Task 가 많은 상태 보관은 그동안 그 프로젝트의 쓰기를 프로젝트 행 잠금으로 멈추게 한다 — 서버의 잠금 대기 제한을 넘기면 기다리던 요청이 500 이 될 수 있다(재현 안 함, MANAGER 만 일으킬 수 있음). Phase 7 성능 시나리오 후보.

## P4-4. 작성·실행한 부정 테스트

위치 `apps/api/src/test/java/com/taskflow/security/`. 모든 응답이 `Client` 의 계약 검증(스키마·오퍼레이션별 오류 코드)을 거치고, 거부 뒤 DB 상태 불변·problem 의 내부 정보 없음을 함께 단언한다. 기존 두 매트릭스는 수정하지 않았고 `SecurityWorld` 에 null 안전 도우미 `fieldErrorPaths`·`fieldErrorCodes` 만 더했다(우회가 성공해 2xx 가 오면 JsonPath 예외가 아니라 "기대 위치 ↔ 실제 없음" 단언으로 실패하게). 값 경계 입력(지수·자릿수·DATE 범위·NUL)을 실측한 임시 탐색 클래스는 커밋하지 않았다(결과는 P4-2 #12 에 기록 — 바인딩·빈 문자열 실측은 `#internalFlags…` 로 정식 테스트가 됐다).

| 클래스 | 내용 | 수 | 결과 |
|---|---|---|---|
| `WorkflowCustomFieldIdorSecurityTest` | 경로에 프로젝트가 없는 쓰기 8종 × 대상 상태(활성·보관·보관 필드의 옵션·보관 프로젝트) + 다른 종류 ID·Task ID × OTHER·NONMEM(무작위 UUID 와 필드 단위 동일), 같은 대상의 VIEWER·MEMBER 403·MANAGER·WS_OWNER 409 순서 / 보관 프로젝트의 프로젝트 범위 6종 / 실재 대상 CSRF 13종 × 2 / 암묵적 MANAGER 회수·복귀 | 4 | 4 통과 |
| `CustomFieldValueAttackSecurityTest` | D-062 우회 6경로 + 이력 / 남의 필드 ID 3종 × 값 모양 4 × 생성·수정 / USER 값(VIEWER·낯선 사람 4·제거된 구성원) / 유형 혼동 11 × 2 + 위조 속성 5 + 깊은 중첩 / **P4-S-02 재현** | 5 | 4 통과 · **1 실패 = P4-S-02**(의도된 빨강) |
| `SettingsWriteAtomicitySecurityTest` | E-17 실패 주입 7종(필드 생성·보관+감사·이동, 옵션 보관, 전환 규칙 교체, 기본 상태 전환·생성) — 부분 반영 0, 500 은닉 | 7 | 7 통과 |
| `ScalarCoercionSecurityTest` | **P4-S-01 재현**(11 사례) / 강제 변환이 판정을 넓히지 않음(도메인·권한 4 + 값 엄격 5) / 바인딩 경계 — 내부 표시·모르는 설정 키·수정의 `options` 비바인딩, 빈 문자열 → 400 `REQUIRED`(500 아님, 외부인·없는 프로젝트 포함) | 3 | 2 통과 · **1 실패 = P4-S-01**(의도된 빨강) |

기존 테스트와의 관계: OTHER·NONMEM 의 404 본문 동일성(활성 엔터티)·VIEWER/MEMBER 403·대량 할당 일부·남의 옵션/필드/USER 기본형은 두 매트릭스와 `customfield.CustomFieldValueIntegrationTest` 가 이미 덮는다 — 이번 클래스는 빈 곳(보관된 엔터티·보관 프로젝트·다른 종류 ID 의 은닉, 보관 프로젝트에서의 판정 순서, 실재 대상 CSRF, 암묵적 MANAGER 회수, D-062 우회, 읽을 수 있는 남의 필드의 단계별 동일성, 제거된 구성원, 유형 혼동의 FK 미도달, 정의 쓰기·전환 규칙·기본 상태의 E-17, 강제 변환)을 채웠다.

## P4-5. 가드 깨뜨려 보기 (D-030, 테스트 전략 §14.2)

worktree 안에서 최소 변경(표식 `// GUARD-BREAK Gn`) → 해당 테스트만 실행 → 기대한 단언에서 빨강 확인 → 즉시 원복. 끝에 대상 9개 파일(`WorkflowStatusService`·`WorkflowTransitionService`·`CustomFieldDefinitionService`·`CustomFieldValueService`·`JdbcCustomFieldRepository`·`SecurityConfiguration`·`ProjectPolicies`·`CustomFieldRequests`·`application.yml`)의 sha1 이 시작 전과 같음(`shasum -c` 9/9 OK), `GUARD-BREAK` 0, `git diff -- apps/api/src/main` 비어 있음, 최종 검증은 `./gradlew clean build`(같은 길이 패치 원복의 mtime 함정 회피). G10·G12~G16 은 같은 종류(`noRollbackFor`)를 한 번에 걸었다 — 각 테스트가 실패 단계에서 자기 대상 메서드 하나만 부르므로 빨강이 어느 가드인지 갈린다(손대지 않은 G11 대상 테스트는 그 실행에서 녹색).

| # | 가드 (파일 — 무엇을 막는가) | 부순 방법 | 빨강이 된 테스트 | 실패 지점 = 기대? |
|---|---|---|---|---|
| G1 | `WorkflowStatusService.locate` — 상태의 프로젝트를 읽을 수 없으면 상태 404 | 접근 판정 무력화 | `pathlessSettings…` 16건 | 예 — 상태는 404 그대로(다층 방어 `requireRole`)지만 `detail` "Project was not found." → 본문 비교가 존재 오라클을 잡음 |
| G2 | `CustomFieldDefinitionService.locate` — 필드·옵션 경로의 같은 판정 | 접근 판정 무력화 | `pathlessSettings…` 48건 | 예 — G1 과 같은 이유 |
| G3 | `SecurityConfiguration` CSRF — 헤더 전용 토큰 | `ignoringRequestMatchers` 로 Phase 4 경로 제외 | `tokenless…` 52건(201·200 으로 반영) | 예 |
| G4 | `ProjectPolicies.effectiveRole` — 워크스페이스 OWNER·ADMIN 의 암묵적 MANAGER(D-013) | 명시 역할을 먼저 반환 | `implicitManager…`(ADMIN + 명시 VIEWER 가 403) | 예 |
| G5 | `CustomFieldDefinitionService.lockFieldForOptionWrite` — 옵션 쓰기의 보관 프로젝트 409 | `requireWritable` → `requireRole` | `pathlessSettings…` 11건(보관 프로젝트에 옵션 생성·수정 201·200) | 예 |
| G6 | `CustomFieldValueService.requireSelectableOptions` — 활성 옵션만 새로 선택 | 보관 옵션도 선택 가능 | `archivedOptionGrace…` 10건(다른 Task·새 Task·섞기가 200) | 예 |
| G6b | 같은 곳 — "이미 가진 옵션"은 **그 필드의** 저장 값만 | Task 의 모든 필드 값을 합침 | `archivedOptionGrace…` 다른 필드 2경로 → **500**(FK `(field_id, option_id)`) | 예 — 앱 판정이 없으면 FK 가 막고 500 |
| G7 | `JdbcCustomFieldRepository.findForValues` — 필드 해석의 프로젝트 범위(D-050) | `project_id` 조건을 활성 필드에만 | `foreignFieldIds…` 27건(`TYPE_MISMATCH` 유형 오라클·`fieldKey` 경로·FK 500) | 예 |
| G8 | `CustomFieldValueService.requireMembers` — USER 값은 명시적 구성원 | 판정 건너뜀 | `userValues…`·`typeConfusion…` → **500**(FK `(project_id, user_id) → project_members`) | 예 — "P4-T02 G2 → 500" 과 같은 모양 |
| G9 | `CustomFieldValueService.requireMatchingTypes` — 제출 유형 = 정의 유형 | 판정 건너뜀 | `typeConfusion…` 16건 → 500(FK `(project_id, field_id, field_type)`) | 예 |
| G10 | `CustomFieldDefinitionService.create` 트랜잭션 | `noRollbackFor = RuntimeException.class` | `creatingAField…`(형제 위치·필드·첫 옵션이 남음) | 예 — 상태 비교 단언 |
| G11 | `CustomFieldDefinitionService.archive` — 감사가 같은 트랜잭션 | `recordIndependently` + 예외 삼킴 | `archivingAFieldNeverCommitsWithoutItsAuditRecord`(500 대신 200 — 감사 없는 보관) | 예 |
| G12 | `CustomFieldDefinitionService.update` | `noRollbackFor` | `movingAField…` | 예 — 상태 비교 단언 |
| G13 | `CustomFieldDefinitionService.archiveOption` | `noRollbackFor` | `archivingAnOption…` | 예 — 상태 비교 단언 |
| G14 | `WorkflowTransitionService.replace` | `noRollbackFor` | `replacingTransitions…` | 예 — 상태 비교 단언 |
| G15 | `WorkflowStatusService.update` | `noRollbackFor` | `switchingTheDefault…` | 예 — 상태 비교 단언 |
| G16 | `WorkflowStatusService.create` | `noRollbackFor` | `creatingADefaultStatus…` | 예 — 상태 비교 단언 |
| G17 | `WorkflowStatusService.update` — 저장된 DONE/CANCELLED 는 기본이 될 수 없음(422) | 판정 건너뜀 | `coercionNeverWidens…`(`isDefault: 1` → DB CHECK → 500) | 예 |
| G18 | (기존 테스트 확인) `WorkflowStatusService.archive` | `noRollbackFor` | `workflow.WorkflowStatusArchiveIntegrationTest` E-17 3종 중 2종(상태 UPDATE·다시 매기기 실패) | 예 — 나머지 1종(이동한 Task 의 활동 이력 실패)은 `TaskStatusArchivingHandler`(`MANDATORY`) 프록시가 롤백 전용으로 표시해 여전히 되돌려짐(다층 방어 — 약점 아님) |
| G19 | `CustomFieldRequests.SettingsInput.setMultiline` 의 `@JsonSetter(nulls = FAIL)` — 빈 문자열이 null 로 바뀐 값을 400 으로 | 애너테이션 제거 | `internalFlags…` 8건 → **500**(`Patch` 생성자 `IllegalArgumentException` — 외부인·없는 프로젝트 ID 포함) | 예 — 지금은 이 애너테이션 하나가 인증한 아무 사용자의 500 을 막는다 |
| G20 | `application.yml` `fail-on-unknown-properties: true` — 내부 표시·모르는 키 바인딩 차단 | `false` | `internalFlags…` 15건(2xx 로 받아들여짐) | 예 |

## P4-6. 실행 결과

| 명령 | 결과 |
|---|---|
| `cd apps/api && ./gradlew test --tests '<새 클래스 4개>'` | 19 tests, 2 failures(P4-S-01·P4-S-02 — 의도된 빨강) |
| 가드 깨뜨려 보기 20건(위 표) | 모두 기대한 단언에서 빨강 → 원복, sha1 9/9 OK, `GUARD-BREAK` 0 |
| `cd apps/api && ./gradlew clean build` (원복 뒤 최종) | **1049 tests, 2 failures(P4-S-01·P4-S-02), 0 errors, 0 skipped**(101 스위트, 약 1분 6초) — 기준 1030 + 새 19. 의도된 빨강 외 실패 없음 → `BUILD FAILED`(의도된 2건 때문). ArchUnit·계약 드리프트·마이그레이션 포함 |
| `cd apps/web && npm audit --omit=dev --audit-level=high` | found 0 vulnerabilities |
| `cd apps/web && npm audit`(개발 의존성 포함) | 15 moderate — 모두 한 권고(`minimatch` < 11.0.1, GHSA-g3hv-75wg-m249, glob 패턴 증폭 DoS)가 eslint·typescript-eslint·@redocly/openapi-core 개발 도구로 퍼진 것. 운영 번들에 없음 |

## P4-7. 의존성

- Phase 4 는 의존성을 바꾸지 않았다(`26a42bb..f5b6d8c` 와 `f5b6d8c..main` 에서 `apps/api/build.gradle`·`apps/web/package.json`·`apps/web/package-lock.json` 변경 0).
- 프런트 운영 의존성: `npm audit --omit=dev --audit-level=high` 0(2026-10-31).
- 프런트 개발 의존성: Phase 3 시점 0 이던 전체 `npm audit` 가 이번에 **moderate 15**(권고 1개 — `minimatch` GHSA-g3hv-75wg-m249). 잠금 파일이 그대로이므로 그 사이 새로 공개된 권고다. 빌드 도구(eslint 계열)에만 있고 공격자가 glob 패턴을 넣을 경로가 없어 위험 낮음 — `npm audit fix --force` 는 typescript-eslint 를 깨는 변경이라 하지 않았다. 다음 의존성 갱신 때 eslint 계열 업데이트로 해소 권장(Queen 판단).
- 백엔드(Java): 무료 SCA 도구를 실행하지 않음 → **미검증**(Phase 2·3 과 같음).

## P4-8. 검증하지 못한 범위·남은 위험

- **교착·잠금 대기의 부하 재현**: 옵션 쓰기(프로젝트 S + 필드 X + 옵션 X) ↔ 값 쓰기(프로젝트 S + FK 의 부모 S) ↔ 정의 쓰기(프로젝트 X)의 교착은 잠금 순서·FK 검사 순서 분석으로 순환을 찾지 못했지만 배리어 경쟁으로 재현하지 않았다(UNVERIFIED). 잠금 대기 제한 초과 → 500 도 재현 안 함.
- **응답 시간 오라클**: 관찰 1 — 측정 안 함(P3-S-02 와 같이 Phase 8).
- **TEXT 의 짝 없는 서로게이트(`\ud800`)**: 201 로 받는 것까지만 봤고 저장·왕복 값은 확인하지 않았다(드라이버의 UTF-8 인코딩이 다른 문자로 바꿀 것으로 추정 — 권한 영향 없음, UNVERIFIED).
- **P4-S-01 의 수정 효과**: 권고한 전역 설정이 Boot 4·Jackson 3 에서 실제로 무엇을 거부하는지(다른 모듈 테스트·프런트 E2E 포함) 실행해 보지 않았다.
- **JSON 요청 본문 크기 상한·쓰기 레이트 리밋**: Phase 3 과 같이 없음(Phase 8). Phase 4 쓰기(`replaceWorkflowTransitions` 1,000 항목, 처음 옵션 100, `customFieldValues` 50)는 개수 상한이 있어 문장 수가 묶인다.
- Java 의존성 CVE·다중 인스턴스·세션 쿠키 심기는 Phase 2·3 과 같이 범위 밖/미검증.

### Phase 5 이후 검토 제안
1. P4-S-01·P4-S-02 수정 뒤 같은 재현 테스트로 회귀 확인. P4-S-01 을 전역 설정으로 고치면 Phase 2·3 오퍼레이션 전체에도 걸리므로 그때 `ScalarCoercionSecurityTest` 를 Phase 2·3 의 대표 필드(역할·우선순위·날짜)로 넓힌다.
2. Phase 5 `changeTaskStatus`·칸반 이동·일괄 처리가 `TransitionPolicy.assertAllowed`(D-061 — 생성·보관 이동 외 우회 경로 없음)와 상태 행 공유 잠금(D-048 A-07)을 같은 순서로 지키는지 — `StatusArchiveRaceIntegrationTest` 의 결정적 방식(행을 잡아 두고 `LockWaits` 로 대기 확인)으로. 마일스톤 쓰기와 의존성 추가(D-022 — 프로젝트 행 배타 잠금)가 옵션·값 쓰기와 교착하지 않는지도.
3. Phase 5 의 경로에 프로젝트가 없는 엔드포인트(`/milestones/{id}` 등)는 이번 `pathlessSettingsEntities…` 와 같은 "대상 상태 전부 × 무작위 UUID 필드 단위 비교" 로. 보드·타임라인·대시보드(Phase 7)의 사용자 정의 필드·상태 집계가 접근 불가 프로젝트를 섞지 않는지(TS-14).
4. Phase 6 활동 이력 API(`listTaskActivities`)가 USER 값 스냅샷의 **제거된 구성원 이름**·보관된 필드의 `fieldKey`·이름을 누구에게 보여 주는지(계약·D-046 확인 필요 — 지금은 노출 경로 없음), D-062 남긴 것 (2)(NUMBER 지수 표기 재직렬화).

## P4-9. 조치 결과 (Queen, 2026-11-01 — Phase 4 게이트)

| ID | 조치 | 확인 |
|---|---|---|
| P4-S-01 | **수정**(P4-FIX-B1, 커밋 `3cb43f2` — D-063) — 전역 Jackson 에서 스칼라 강제 변환·소수 → 정수·숫자 → enum 을 끄고(`spring.jackson.mapper.allow-coercion-of-scalars: false`·`deserialization.accept-float-as-int: false`·`datatype.enum.fail-on-numbers-for-enums: true`), 속성으로 안 되는 숫자·불리언 → 문자열·공백 문자열 → null 은 `shared.presentation.web.JsonInputConfiguration` 에서 막는다. 400 `VALIDATION_FAILED`(`INVALID_FORMAT`, enum 의 허용 목록 밖 문자열은 `INVALID_VALUE`) | 재현 `ScalarCoercionSecurityTest#p4s01…` 녹색 + Phase 2·3 대표 25 사례, `StrictJsonInputTest` 57. 가드 B1~B6(설정·Textual·공백·enum 규칙 되돌림) 모두 빨강 |
| P4-S-02 | **수정**(같은 커밋) — 날짜·시각 입력은 `shared.domain.DateTimeTexts` 로 원문을 STRICT 판정, 1000-01-01 ~ 9999-12-31 만(범위 밖 `OUT_OF_RANGE`, 윤초·`24:00`·4자리가 아닌 연도·시각 붙은 날짜 `INVALID_FORMAT`). 사용자 정의 필드 DATE·DATETIME, Task·프로젝트 날짜(엄격 `LocalDate` 역직렬화기) | 재현 `CustomFieldValueAttackSecurityTest#p4s02…` 녹색(`:60.5`·`24:00` 추가), `DateTimeTextsTest` 64, `DateTimeRangeSecurityTest`(DB 저장값까지). 가드 B7~B10 빨강. 부수 효과: 확장 연도·에포크 일 수 날짜가 내던 **500**(MariaDB 1292) → 400 |
| (관찰) 계약 `UserCustomFieldValue.user` 설명 | **정정**(같은 커밋, 설명만 — 구조 동일 검증) — 구성원이 제거되면 그 사람의 USER 값이 지워져 이름이 남지 않는다(D-041 P-03) | — |
| (관찰) 응답 시간 존재 오라클 | **위험 수용**(D-063 — P3-S-02 와 같은 판단, Phase 8 재검토) | — |
| (관찰) 암묵 MANAGER 가 명시 VIEWER 를 이김 | **유지**(D-013 그대로 — 바꾸려면 제품 결정) | G4 가 현 의미를 고정 |
| (관찰) G19 의미 변화 | 강제 변환이 꺼져 빈 문자열 `""` 은 이제 앞 단계에서 `INVALID_FORMAT` 이다 — G19 의 `@JsonSetter(nulls = FAIL)` 는 명시적 `null` 경로(`multiline: null` → 400 `REQUIRED`, 없으면 500)를 지킨다 | 수정 라운드의 G19 재확인(애너테이션 제거 → 1건 빨강) |

Phase 4 게이트 시점 결과(Queen 재실행, 2026-11-01): 백엔드 `./gradlew clean build` **1175 테스트 통과**(104 스위트 — 이 단계 보안 테스트: 구현 작업자 매트릭스 `WorkflowStatusAccessSecurityTest` 45·`CustomFieldAccessSecurityTest` 69 + 검토자 4클래스 19 + 수정 라운드의 강제 변환·날짜 범위 테스트), 프런트 469, E2E 19 연속 2회(axe serious/critical 0). 운영 의존성 `npm audit --omit=dev --audit-level=high` 0, 개발 의존성 moderate 15(`minimatch` — eslint 계열, Phase 8). Java 의존성 취약점 점검은 여전히 **미검증**. 남은 위험: 요청 본문 크기 상한·쓰기 레이트 리밋 없음(Phase 8), 옵션·값·정의 쓰기 교착 부하 재현 안 함(UNVERIFIED), 쿼리 필터 날짜는 범위 검사 제외(D-063 — 저장하지 않음).

---

# Phase 5 (P5-T06) — 업무 뷰: 리스트·칸반·간트·의존성·마일스톤 (반증형)

> 작성: security-reviewer (P5-T06) · 2026-11-01 · 기준 커밋 `38c0595`(백엔드는 `00be452` — P5-T01 `02096f5` + P5-T02 1단계 `4efbe2f` + 2단계 `00be452`, 그 뒤 main 은 프런트·문서만) · git worktree `worktree-agent-a1f54481f1fb0e788` · 방식: 반증("뚫어 보자") — `.claude/skills/taskflow-security-review`.
> 근거 결정: D-010, D-011, D-012·D-012a, D-013·D-013a, D-018, D-019, D-022, D-023, D-042, D-047, D-048 A-04·A-18·A-23, D-049, D-059, D-063, D-064, D-065, D-066, ADR-009 §3.2·§3.3, ADR-011 §3.4.
> 운영 코드는 고치지 않았다 — 가드 깨뜨려 보기 21건(가드 19 + 권고안 검증 FIX-PROBE 2)의 임시 변경은 실행기가 원래 바이트로 되돌렸고, 끝에 대상 14개 파일 sha1 일치(`shasum -c` 14/14 OK), `GUARD-BREAK` 0, `git diff -- apps/api/src/main` 비어 있음을 확인했다. 구현 작업자의 Phase 5 테스트(`MilestoneAccessIntegrationTest`·`TaskDependencyIntegrationTest`·`MilestoneTaskLinkIntegrationTest`·`TaskMilestoneWiringIntegrationTest` 등)는 믿지 않고, 덮지 않은 대상 상태·우회 경로를 새 클래스 5개로 쳤다(기존 테스트는 손대지 않음).
> 앞 절의 수용된 위험(S-02·S-03·P3-S-02·D-063 관찰)은 다시 보고하지 않는다 — 같은 성격이 새 엔드포인트에 있으면 "관찰"에 적는다.

## P5-1. 검토 범위 — Phase 5 의 14 오퍼레이션 + `listTasks` 의 `milestoneId`

| 묶음 | 오퍼레이션 (필요한 역할 — 계약 설명·D-013·D-047) |
|---|---|
| task 뷰 (2) | `getBoard`·`getTimeline` — 프로젝트 경로, 읽을 수 있으면 누구나(VIEWER 포함 — M-38) |
| task 쓰기·의존성 (5) | `changeTaskStatus`·`changeTaskSchedule`(**경로에 프로젝트 없음** `/tasks/{id}/status`·`/schedule`, MEMBER — M-11) · `listTaskDependencies`(읽기 — M-13) · `addTaskDependency`·`removeTaskDependency`(`/tasks/{id}/dependencies(/{dependencyId})`, MEMBER — M-14) |
| milestone (7) | `listMilestones`(읽기 — M-34) · `createMilestone`(MANAGER — M-35) · `updateMilestone`·`archiveMilestone`·`restoreMilestone`(**경로에 프로젝트 없음** `/milestones/{id}`, MANAGER — M-35·M-36) · `linkMilestoneTasks`·`unlinkMilestoneTask`(`/milestones/{id}/tasks(/{taskId})`, MEMBER — M-37) |
| 기존 오퍼레이션의 변경 | `listTasks`·`getBoard`·`getTimeline` 의 `milestoneId` 필터, 모든 Task 투영의 `TaskSummary.milestone`, `Timeline.milestones` — 조회 SPI `task.application.spi.TaskMilestoneLookup`(milestone 이 구현, D-064) |

코드 검토: task 의 `TaskDependencyService`·`TaskService.changeStatus/changeSchedule`(→ `update` 와 같은 경로)·`TaskQueryService`·`TaskViewAssembler`·`TaskCounting`·`TaskMilestoneLinks`·`TaskMilestoneStatistics`·`DependencyGraph`·JDBC(`JdbcTaskDependencyRepository`·`JdbcTaskQueryRepository`·`TaskFilterSql`·`JdbcTaskRepository.lockByIds`)·컨트롤러 3·요청 DTO, milestone 모듈 전부(`MilestoneService`·`MilestoneTaskService`·`MilestoneReader`·`MilestoneQueryService`·`TaskMilestoneLookupProvider`·JDBC 2·요청 DTO), `ProjectAccessService`, `HeaderOnlyCsrfTokenRequestHandler`, `JsonInputConfiguration`·`application.yml`, 스키마 V5(`task_dependencies`·`task_activities`)·V7(`milestones`·`milestone_tasks` 복합 FK). Phase 5 모듈에 로그 출력 없음(검색), DB 오류 문구는 제약 판별에만 쓰고 응답에 싣지 않는다.

## P5-2. 가설별 판정

| # | 가설 (반증 시도) | 판정 | 근거(테스트) |
|---|---|---|---|
| 1 | 권한 매트릭스 — 14 오퍼레이션 × ANON·OTHER·NONMEM·VIEWER·참여자 VIEWER·MEMBER·MANAGER·WS-ADMIN·WS-OWNER(암묵 MANAGER), 상태 + 코드, 대조군, 부작용 없음, 404 = 무작위 UUID 필드 단위 | **결함 없음** | `Phase5AccessMatrixSecurityTest` 126셀 + 계약 대조 가드(Phase 5 implemented 14 = 행 14). 참여자 VIEWER 도 상태·일정·의존성·연결 쓰기 403(D-020), 암묵 MANAGER 는 마일스톤 생성·보관·복원 허용(D-013) |
| 2 | IDOR — 경로에 프로젝트가 없는 Task 엔드포인트 5종 × 대상 상태(활성·보관·하위·의존성 있음·보관된 후행·**보관 프로젝트**의 활성·보관 Task) + 다른 종류 ID(마일스톤·상태·의존성·프로젝트·사용자) × OTHER·NONMEM | **결함 없음** | `Phase5PathlessIdorSecurityTest#pathlessTaskEndpointsHideEveryTargetStateExactlyLikeRandomIds` — 120셀 + 삭제 경로의 의존성 부분 14셀이 무작위 UUID 와 problem 필드 단위로 같고 이름 없음·DB 불변. 같은 대상에 VIEWER 쓰기는 대상 상태와 무관하게 403(역할이 먼저), MEMBER·MANAGER·WS-OWNER 는 보관 프로젝트에서 `PROJECT_ARCHIVED`, 활성 프로젝트의 보관 Task 에서 `TASK_ARCHIVED`. 경로 Task 의 의존성이 아니면 읽을 수 있는 사람에게도 404 가 역할보다 먼저(D-066 — 그 Task 의 의존성은 이미 읽을 수 있으므로 정보 없음) |
| 3 | IDOR — 경로에 프로젝트가 없는 마일스톤 엔드포인트(`/milestones/{id}…`) | **결함 없음** | 구현 작업자 `MilestoneAccessIntegrationTest#pathlessMilestoneEndpointsHideEveryTargetStateExactlyLikeRandomIds`(대상 상태 4 × 5종)를 코드로 확인하고 매트릭스 404 셀(필드 단위)로 다시 덮었다. 다층 방어: `MilestoneReader.locate` 를 부수면 `requireWritable` 이 404 를 유지하지만 `detail` 이 "Project was not found." 로 달라진다 → 필드 단위 비교가 잡는다(G2) |
| 4 | 참조의 존재·보관 비노출(D-065·D-066 "참조 판정이 보관 판정보다 먼저") — 선행 Task·연결 Task·대상 상태·해제할 Task·삭제할 의존성 ID 에 다른 프로젝트(읽을 수 있는 P2 포함)·워크스페이스·보관 프로젝트의 활성/보관 Task, 다른 마일스톤에 연결된 남의 Task, 다른 종류 ID | **결함 없음** | `#foreignReferencesAreIndistinguishableFromMissingOnes` — 선행 17·연결 48(단독 + P1 의 보관 Task·다른 마일스톤에 연결된 Task·연결 가능한 Task 와 섞어서)·상태 6·해제 16·의존성 7 이 모두 없는 ID 와 같은 problem(422 `TASK_NOT_IN_PROJECT`·422 `INVALID_STATUS`·404). 섞은 목록에서 P1 의 Task 는 연결되지 않는다(전부/전무). 대조군: 남의 ID 를 빼면 P1 판정(409 `TASK_ARCHIVED`·`TASK_ALREADY_IN_MILESTONE`)이 보인다. 순서를 뒤집으면 빨강(G3b·G4) |
| 5 | `milestoneId` 필터·`TaskSummary.milestone`·`Timeline.milestones` 로 남의 마일스톤·연결 Task 노출 | **결함 없음 — 두 층 방어** | `#milestoneFilterNeverRevealsForeignMilestones` — 남의 마일스톤 5종(읽을 수 있는 P2 의 활성·보관, P3, W2, 보관 프로젝트 P4 — 모두 연결 Task 있음)·다른 종류 ID 3종 × 리스트·보드·타임라인 응답 **전체**가 무작위 UUID 와 같다, `Timeline.milestones` 는 이 프로젝트 것만. SPI 의 프로젝트 범위만 부수면 SQL `t.project_id` 가 막아 녹색(G5a), 둘 다 부숴야 빨강(G5b). `TaskSummary.milestone` 의 SPI 조회(`milestonesOfTasks`)는 프로젝트로 거르지 않지만 응답 Task 가 이미 그 프로젝트 것이고 복합 FK `(project_id, task_id)`·`(project_id, milestone_id)` 가 같은 프로젝트를 강제한다 |
| 6 | 오류 본문의 다른 엔터티 노출(D-065 — 409 `TASK_ALREADY_IN_MILESTONE` 등) | **결함 없음** | `#rejectionBodiesNameNoOtherEntity` — 9종(`TASK_ALREADY_IN_MILESTONE`·`TASK_NOT_IN_PROJECT` 2·`TASK_ARCHIVED` 2·`MILESTONE_ARCHIVED`·`DEPENDENCY_CYCLE`·`DEPENDENCY_ALREADY_EXISTS`·`INVALID_STATUS`)의 problem(`traceId`·`instance` 제외)에 UUID·이름 0, `fieldErrors` 비어 있음(G15) |
| 7 | CSRF — 새 쓰기 10종(실재 대상) × 헤더 없음·틀린 토큰·`_csrf` 쿼리·다른 세션의 토큰·폼 본문 `_csrf` | **결함 없음** | `Phase5InputSecurityTest#forgedWritesOnRealTargetsAreRejectedAndChangeNothing` — 50셀 403 `CSRF_INVALID`·부작용 0, 대조군(헤더 있음) 10종 2xx(G6) |
| 8 | 대량 할당 — 서버 소유·모르는 속성(생성의 `status`·`version`·`id`·`projectId`·`archived(At)`·`taskCounts`, 수정의 내부 표시 `descriptionSent`, 일정의 `startDateSent`, 의존성의 `version`·`successorTaskId`·`createdBy` 등 23종) | **결함 없음** | `#serverOwnedAndUnknownPropertiesNeverBind` — 23종 400 `UNKNOWN_FIELD`(그 경로)·바인딩 0(G7) |
| 9 | D-063 이 새 요청 DTO 에도 걸리는가 — 스칼라 강제 변환·enum 서수·날짜 형식·범위(1000~9999) | **결함 없음** | `#phase5RequestBodiesAreStrictAboutTypesAndDates` — 34종 400(`INVALID_FORMAT`·`OUT_OF_RANGE`·`INVALID_VALUE`·`REQUIRED`·`DUPLICATE` — 대소문자만 다른 UUID 중복 포함, enum 상수 이름 `DEFAULT` 거부), `long` 을 넘는 `version` → 400(500 아님), DB 불변(G8·G18) |
| 10 | 쿼리 남용 — 정렬 키 4·보드에 없는 `status` 정렬·SQL 조각·대문자 방향·담당자 51·중복·우선순위 중복·`q` 0자/101자·UUID 아닌·두 번 준 `milestoneId`·불리언 아닌 값 | **결함 없음**(검사 순서 포함) + **P5-S-03** | `#viewQueriesAreBoundedAndValidatedBeforeAccess` — 보드 12·타임라인 8 사례 × 실재/무작위 프로젝트 × VIEWER·OTHER·NONMEM 모두 같은 400(쿼리 검사가 리소스 접근보다 먼저 — 존재 오라클 없음), `q` 는 코드 포인트(4바이트 문자 100개 200)(G9). 쿼리 불리언의 관대한 해석은 아래 P5-S-03 |
| 11 | 원자성(E-17) — 의존성 추가·삭제(두 번째 이력), 연결(세 번째 연결 행·두 번째 이력), 해제(이력), 상태·일정(이력 — 일정은 두 번째 필드), 마일스톤 수정·보관 | **결함 없음** | `Phase5AtomicityRaceSecurityTest` E-17 6종 — 아무것도 남지 않음 + 500 은닉(카나리·SQL 0). `noRollbackFor` 로 부수면 여러 문장 쓰기 5종 빨강, 단일 UPDATE 인 마일스톤 쓰기는 녹색(원자성이 자명 — G10) |
| 12 | 경쟁 — 순환 검사 우회(2·3 Task), Task 당 100 상한, 활성 마일스톤 500 상한, 같은 Task 를 두 마일스톤에 | **결함 없음** | 결정적(프로젝트 행을 잡아 두고 `LockWaits` 로 두 요청의 대기를 확인한 뒤 놓기): 99개에서 두 추가 → 201 하나 + 422 `LIMIT_EXCEEDED`(100 유지), A→B 가 있을 때 B→C·C→A → 201 하나 + 422 `DEPENDENCY_CYCLE`(`#theLimitAndThreeTaskCyclesHoldUnderConcurrentAdds`, G11). 2 Task 순환 50회·500 상한·두 마일스톤 20회는 구현 작업자 테스트(`TaskDependencyLockIntegrationTest`·`MilestoneLimitIntegrationTest`·`MilestoneLinkConcurrencyIntegrationTest`)를 코드로 확인하고 전체 빌드에서 녹색 |
| 13 | D-066 남긴 위험 "의존성 삭제 ↔ Task 보관" 의 실제 영향 | **P5-S-01 (LOW, CONFIRMED)** | 아래 P5-3 |
| 14 | 연결의 Task 행 잠금이 읽을 수 없는 Task 에 닿는가 | **P5-S-02 (LOW, CONFIRMED)** | 아래 P5-3 |
| 15 | 자원 소모 — 응답 상한 2,000 이 응답 크기·DB 작업을 실제로 묶는가, 의존성 그래프 비용, 큰 마일스톤의 IN 목록 | **P5-S-04 (MEDIUM, CONFIRMED)** · **P5-S-05 (MEDIUM, CONFIRMED — 운영 분포는 PLAUSIBLE)** | 아래 P5-3. IN 목록 자체는 선형(2만 연결: `listTasks?milestoneId` 438 ms·`listMilestones` 181 ms)이라 결함으로 보지 않는다 |
| 16 | 의존성 | **Phase 5 백엔드 변경 없음** | P5-7 |

## P5-3. 결함 표

| ID | 심각도 | 판정 | 위치(파일:줄) | 재현 테스트 | 재현 절차 | 권고 수정 | 소유 |
|---|---|---|---|---|---|---|---|
| P5-S-01 | LOW | **CONFIRMED** | `apps/api/src/main/java/com/taskflow/task/application/TaskDependencyService.java:162-181`(`remove` — 보관 판정 `:168` 은 잠그지 않는 읽기이고 DELETE `:171` 이 그 뒤, Task 행 잠금 없음 — D-066 이 남긴 위험) | `security.Phase5AtomicityRaceSecurityTest#p5s01ADependencyRemovalCommitsOnATaskArchivedWhileItWaited` — **현재 동작을 고정한 녹색**(204 와 "보관 뒤 이력"을 단언 — 고치면 기대를 409 로 바꾼다) | A→B 의존성 d. 별도 연결이 d 행을 `FOR UPDATE` 로 쥔다 → MEMBER 의 `DELETE /tasks/A/dependencies/d` 가 보관 판정을 지나 DELETE 에서 기다린다(`LockWaits`) → 그동안 MANAGER 가 B 를 보관(200 — 보관은 프로젝트 공유 잠금 + B 행만이라 막히지 않는다) → 쥔 연결을 놓으면 삭제 **204**, B 의 이력 끝이 `ARCHIVED → DEPENDENCY_REMOVED`. 계약 `removeTaskDependency` "둘 중 하나라도 보관된 Task 면 409 `TASK_ARCHIVED`"·D-018(보관 = 읽기 전용) 위반. 영향: 권한 우회 없음(MEMBER 의 정당한 삭제가 몇 ms 늦게 커밋될 뿐), 고아 간선 없음, 이력은 사실대로. 창은 삭제 요청의 판정 → DELETE 사이(보통 ms) | ① 수용을 유지한다면 계약 설명·D-066 에 "동시 보관과 겹치면 삭제가 커밋될 수 있다"를 적는다. ② 고친다면 DELETE 뒤 같은 트랜잭션에서 두 Task 행을 `lockByIds`(한 문장, id 순)로 잠가 다시 판정 → 보관이면 409 로 롤백. FIX-PROBE G16 으로 검증: 재현 테스트가 409 로 바뀌고 기존 의존성 테스트(`TaskDependencyIntegrationTest`·`TaskDependencyLockIntegrationTest`)는 녹색(P5-5). 남는 위험: 보관 연쇄(부모 → 하위)와 잠금 순서가 어긋나는 재배치된 부모·하위 쌍의 교착 → 500(ADR-011 정책 — 재현 안 함) | backend (P5-T01) · Queen(수용 여부) |
| P5-S-02 | LOW | **CONFIRMED** | `apps/api/src/main/java/com/taskflow/task/application/TaskMilestoneLinks.java:57-61`(`lockForLinking` — 소속 판정 `:60` 이 잠금 `:59` 뒤), `apps/api/src/main/java/com/taskflow/task/infrastructure/persistence/JdbcTaskRepository.java:78-88`(`FORCE INDEX (PRIMARY)` + `id IN (…)` `FOR UPDATE` — 요청한 ID 를 기본 키로 훑으며 잠근 뒤 `project_id` 로 거른다) | `security.Phase5AtomicityRaceSecurityTest#p5s02LinkingLocksRowsOfTasksTheCallerCannotReadBeforeCheckingTheProject` — **현재 동작을 고정한 녹색**(고치면 앞부분 기대를 "기다리지 않고 422" 로 바꾼다) | 다른 워크스페이스(W2)의 Task T 행을 별도 연결이 `FOR UPDATE` 로 쥔다 → P1 의 MEMBER 가 자기 마일스톤에 `[내 Task, T]` 연결 → 요청이 **T 의 행 잠금을 기다린다**(`LockWaits` 1, 응답 없음) → 놓으면 422 `TASK_NOT_IN_PROJECT`(본문은 없는 ID 와 같다). 뒷부분: 내 Task 행에서 기다리는 동안 T 행은 `NOWAIT` 로 바로 잠긴다 — READ COMMITTED 가 조건 불일치 행의 잠금을 곧바로 놓으므로 남의 행을 **붙잡지는 않는다**. 영향: 읽을 수 없는 Task 의 "존재 + 지금 쓰기 중" 오라클(UUIDv7 을 알아야 한다 — D-059 의 응답 시간 오라클과 같은 성격이나 대기라 더 결정적), 남의 트랜잭션에 요청이 묶인다. 데이터·권한 영향 없음. 교착은 프로젝트를 가로지르는 쓰기(워크스페이스 구성원 제거 연쇄)와만 이론상 — 재현 안 함 | `lockForLinking` 에서 잠그기 **전에** 잠그지 않는 읽기(일관 읽기 — 기다리지 않음, 예: `SELECT id FROM tasks WHERE project_id = ? AND id IN (…)`)로 소속을 판정해 422 를 먼저 내고 통과한 ID 만 잠근다. Task 는 프로젝트를 옮기지 않으므로 사전 판정이 곧 최종 판정이다(부모 변경의 "사전 판정 → 잠금" 과 같은 방식 — `TaskService.update`). FIX-PROBE G17 로 검증(P5-5) | backend (P5-T02 — `TaskMilestoneLinks`) |
| P5-S-03 | LOW | **CONFIRMED** | 쿼리 불리언 — `apps/api/src/main/java/com/taskflow/milestone/presentation/rest/MilestoneController.java:62`(`archived`), `apps/api/src/main/java/com/taskflow/task/presentation/rest/TaskViewController.java:47·60`(`unassigned`), 같은 모양의 Phase 2~4 파라미터(`TaskController.java:102·103` 등) — Spring 기본 `StringToBooleanConverter` | `security.Phase5InputSecurityTest#p5s03QueryBooleansAcceptSpringSpellingsButMapToTheSameTwoValues` — **현재 동작을 고정한 녹색**(고치면 400 으로 바꾼다) | `archived=yes·on·1·TRUE·True` = true, `no·off·0·FALSE` = false, `archived=`(빈 값) = 기본값, 두 번 주면 첫 값(`archived=true&archived=false` = true), 그 밖(`maybe`·`2`·`true,false`)만 400 `INVALID_FORMAT`. 계약 `type: boolean`(`true`/`false`)보다 넓다(D-065 가 P5-T06 판단으로 넘긴 것). 권한·범위 영향 없음 — 두 값 중 하나로만 바뀌고, 읽을 수 없는 사용자에게는 어떤 철자로도 404(테스트). 앞단 프록시·캐시가 없어 매개변수 오염(HPP) 효과도 없다 | D-063(JSON 엄격)과 같은 원칙으로 쿼리 불리언도 `true`/`false` 만 받는 전역 변환기(`Converter<String, Boolean>` — Phase 2~5 전 엔드포인트)를 두고 나머지는 400 `INVALID_FORMAT`. 받아들이기로 하면 계약 README §3 에 "쿼리 불리언은 Spring 표기도 받는다"를 적는다. Queen 결정 | backend (shared) · Queen |
| P5-S-04 | MEDIUM | **CONFIRMED** | `apps/api/src/main/java/com/taskflow/task/application/TaskViewAssembler.java:155-183`(타임라인 — `:166` 프로젝트 간선 **전부**를 순회해 양끝이 응답에 있는 것을 모두 `:172` 간선·`:174` 경고로 담는다, 상한은 Task 만), 계약 `Timeline.dependencies`·`warnings`(maxItems 없음), `apps/api/src/main/java/com/taskflow/task/application/TaskDependencyService.java:134`(의존성 추가마다 프로젝트 간선 전부 읽기 — 프로젝트 행 배타 잠금 아래) | `security.Phase5ResourceBoundsSecurityTest#p5s04TimelineEdgesAndWarningsGrowFiftyfoldBeyondTheTaskCount` — **현재 동작을 고정한 녹색**(Task 200 → 간선 8,726 + 경고 8,726 = Task 의 87배 항목, 응답 > 1.5 MB). 규모 측정은 스크래치(커밋하지 않음 — 실행 수십 초, 512 MB 테스트 JVM 을 죽인다) | 앱이 그대로 만들 수 있는 그래프(Task 2,000 × 앞 이웃 50 — 각 Task 의존성 ≤ 100, 순환 없음, 일정이 모두 겹쳐 모든 간선이 경고)에서: `getTimeline` 200·**40.8 MB**·약 1.0 s, 간선 98,725 + 경고 98,725. 서비스 단(HTTP 제외) 조립 0.65 s·할당 119 MB(붙잡는 힙 약 12 MB), 스트리밍 직렬화 할당 57 MB, MockMvc 경유 요청 하나의 할당 0.73 GB(응답 버퍼 포함). **기본 512 MB 힙의 테스트 JVM(앱 컨텍스트 포함)이 두 번째 타임라인 요청 근처에서 `OutOfMemoryError: Java heap space` 로 죽었다**(MockMvc 가 응답 본문 전체를 버퍼링하므로 Tomcat 스트리밍보다 불리한 조건 — 운영 메모리 영향은 부분 미검증). 의존성 추가 1건 ≈ 175–195 ms·할당 약 109 MB(간선 98,725 전부 읽음 — 그동안 프로젝트 행 배타 잠금이라 그 프로젝트의 모든 쓰기가 기다린다), 그래프 전체를 도는 순환 판정도 같은 비용(180 ms). 공격자 조건: 아무 가입자(개인 워크스페이스의 자기 프로젝트면 충분 — 다른 권한 불필요), 준비 요청 약 10만(추가마다 O(E) — 수 시간, 쓰기 레이트 리밋 없음 D-059). 그 뒤 동시 GET 몇 개로 힙 압박 → 서비스 전체 가용성 저하 | Queen 결정(계약·상한): ① `Timeline.dependencies`·`warnings` 에도 응답 상한(예: 간선 10,000 + `truncated`) **또는** 프로젝트당 의존성 데이터 상한(D-049 계열 — 예: 10,000) ② `warnings` 는 간선과 같은 정보(선행·후행 ID)를 되풀이한다 — `dependencyId` 만 담거나 간선의 `scheduleConflict` 로 합쳐 크기를 절반으로 ③ 의존성 추가의 그래프 판정을 프로젝트 간선 전부가 아니라 도달 가능한 부분만(재귀 CTE 또는 노드별 인접 조회 — Task 당 100 이 한 걸음을 묶는다) ④ Phase 8 의 쓰기 레이트 리밋·요청 동시성·힙 상한(운영 설정)과 함께 P5-T07 성능 시나리오에 "최악 그래프"를 넣는다 | backend (P5-T01) · Queen(계약) · qa (P5-T07) |
| P5-S-05 | MEDIUM | **CONFIRMED**(테스트 환경 측정) / 운영 데이터 분포에서는 **PLAUSIBLE** | `apps/api/src/main/java/com/taskflow/task/infrastructure/persistence/JdbcTaskQueryRepository.java:46-48`(`SUMMARY_COLUMNS` 의 `subtask_count` 상관 서브쿼리), `:154-164`(`boardRows` — `ORDER BY s.position, s.id, …` 가 조인 테이블 열이라 `LIMIT` 전에 모든 행의 서브쿼리를 계산), `:171-178`(`timelineRows`) | 스크래치 측정(커밋하지 않음 — 실행 수십 초이고 계획이 통계에 달려 CI 테스트로 고정하면 불안정하다) | 한 프로젝트에 활성 Task 20,000(부모 없음 — 가장 흔한 모양) + `ANALYZE TABLE`. `ix_tasks__project_id_parent_task_id_parent_depth` 통계가 `innodb_stats_method=nulls_equal` 아래 NULL 묶음 하나로 잡혀(카디널리티 2) 옵티마이저가 `subtask_count` 서브쿼리를 **`type=ALL`(tasks 테이블 전체 훑기, 행 추정 19,894)** 로 고른다(EXPLAIN). 측정: **`getBoard` 44–58 s**(HTTP — 열 4개, 행마다 서브쿼리), 보드 SQL(열 1개) 4,043 ms → 서브쿼리를 빼면 21 ms, 서브쿼리에 `FORCE INDEX` 를 주면 20 ms, `getTimeline` 4.0–4.6 s, `listTasks` 20건 41–64 ms(서브쿼리가 20행만). 응답 상한 2,000 은 응답 크기만 묶고 DB 작업(행 × 테이블 전체)은 묶지 않는다. VIEWER 누구나 보드를 열 때마다 DB CPU 를 수십 초 쓰고 연결 하나를 쥔다 — 풀(Hikari 기본 10)보다 많은 동시 요청이면 서비스 전체가 기다린다. 운영에서 같은 계획이 나오려면 테이블이 소수의 큰 프로젝트(부모 없는 Task 다수)로 이뤄져야 한다(단일 팀 배포·초기에 해당, 한 사용자가 자기 프로젝트에 Task 를 대량으로 만들어 전역 통계를 기울이는 경우는 재현 안 함) | `subtask_count` 를 상관 서브쿼리 대신 응답 Task ID 묶음에 대한 집계 한 문장(`SELECT parent_task_id, COUNT(*) … WHERE project_id = ? AND parent_task_id IN (:ids) AND parent_depth = 0 AND archived_at IS NULL GROUP BY parent_task_id` — E-19 의 문장 수 일정 유지)으로 바꾸거나 서브쿼리에 `FORCE INDEX (ix_tasks__project_id_parent_task_id_parent_depth)`. 보드는 열 순서 정렬을 서브쿼리 없는 문장에서. P5-T07 에 2만 Task 시나리오와 EXPLAIN 확인을 넣는다(NFR-123·124) | backend (P5-T01 · Phase 3 조회 SQL) · qa (P5-T07) |

CRITICAL·HIGH 결함은 없다. MEDIUM 2건(P5-S-04·05)은 둘 다 가용성(자원 소모)이고 권한·데이터 노출은 없다 — 운영의 쓰기 레이트 리밋·힙·동시성 설정이 없으면(지금 상태) 영향이 커지므로 Phase 5 게이트 전에 Queen 이 상한·수정 범위를 정해야 한다. 재현 테스트 4개는 **현재 동작을 단언한 녹색**이다(`@Disabled` 아님 — 빌드 녹색 유지, 테스트 이름에 결함 ID). 고치면 그 단언을 바꾸는 것이 수정의 일부다.

### 관찰 (결함 아님 — 수용된 성격이거나 계약·결정대로)
- **응답 시간 존재 오라클(D-059·D-063 수용과 같은 성격)**: `/milestones/{id}…` 의 "있지만 읽을 수 없는" 404 는 본문이 없는 ID 와 같지만(검증) 조회가 2회(`findProjectId` + 접근), 없는 ID 는 1회. `/tasks/{id}/status·schedule·dependencies…` 는 Phase 3 의 Task 와 같다. 재지 않음.
- **빈 `milestoneId=`** 는 400 이 아니라 "필터 없음"(전체 목록)이다 — Spring 이 빈 문자열을 null 로 바꾼다. 읽을 수 있는 범위 안이라 노출은 없지만, 같은 모양의 `assigneeId=` 는 400 이라 일관되지 않다(정리 후보).
- **계약에 없는 쿼리 파라미터는 무시된다**(`getBoard?archived=true`·`statusId=…` → 200, 필터 없음) — 클라이언트가 필터가 걸렸다고 오해할 수 있으나 범위 밖 데이터는 없다. 같은 정렬 키를 반복하면 첫 키만 쓴다(`sort=title&sort=title,desc` → title 오름차순).
- **암묵 MANAGER(D-013)**: 워크스페이스 ADMIN·OWNER 는 프로젝트 구성원이 아니어도 마일스톤을 생성·보관·복원한다 — 매트릭스가 현 의미를 고정한다.
- **DB 오류 문구로 고르는 최후 방어선**: `JdbcMilestoneLinkRepository.violatesPrimaryKey`("Duplicate entry"·"PRIMARY")·`JdbcTaskDependencyRepository.insert`(제약 이름)는 서버 오류 메시지 언어(`lc_messages`)가 바뀌면 409 대신 500 이 될 수 있다 — 정상 경로(잠근 뒤 판정)에서는 오지 않는 경로라 영향 없음. 오류 문구는 응답에 싣지 않는다.
- **보관된 마일스톤 목록(`archived=true`) 상한 없음**: D-049 수용 그대로.

## P5-4. 작성·실행한 부정 테스트

위치 `apps/api/src/test/java/com/taskflow/security/`. 모든 응답은 `Client` 의 계약 검증(스키마·오퍼레이션별 오류 코드)을 거친다(자원 측정 1건만 계약 검증 없이 본문 크기를 본다). 거부 뒤 DB 상태 불변(Task·의존성·마일스톤·연결 행·활동 이력)과 problem 의 내부 정보 없음을 함께 단언한다. 기존 클래스·`SecurityWorld` 는 수정하지 않았다. 동작을 실측한 임시 탐색 클래스 3개(쿼리·본문 실측, 자원 측정, EXPLAIN)는 커밋하지 않았다 — 결과는 P5-2·P5-3 에 기록했다.

| 클래스 | 내용 | 수 | 결과 |
|---|---|---|---|
| `Phase5AccessMatrixSecurityTest` | 14 오퍼레이션 × 9 행위자 매트릭스(M-11 상태·일정, M-13·M-14, M-34 ~ M-38) — 상태 + 코드·대조군·부작용 없음·404 필드 단위 동일·이메일/내부 정보 없음 + 계약 대조 가드 | 127 | 127 통과 |
| `Phase5PathlessIdorSecurityTest` | 경로에 프로젝트가 없는 Task 엔드포인트 5종 × 대상 12종 × OTHER·NONMEM + 판정 순서(VIEWER 403 → 409) / 남의 참조(선행·연결·상태·해제·의존성 94 사례) / `milestoneId` 필터 3 뷰 × 8 / 오류 본문 9종 | 4 | 4 통과 |
| `Phase5InputSecurityTest` | CSRF 10 × 5 / 대량 할당 23 / JSON 엄격·날짜 35 / 쿼리 상한·검사 순서 124 / **P5-S-03 현재 동작** | 5 | 5 통과 |
| `Phase5AtomicityRaceSecurityTest` | E-17 6종 / 100 상한·3 Task 순환 결정적 경쟁 / **P5-S-01·P5-S-02 재현(현재 동작)** | 9 | 9 통과 |
| `Phase5ResourceBoundsSecurityTest` | **P5-S-04 현재 동작**(Task 200 → 간선·경고 각 8,726) | 1 | 1 통과 |

기존 테스트와의 관계: 마일스톤의 경로 IDOR·역할별 403·연결 판정 순서·동시 연결, 의존성의 판정 순서·순환(2 Task 50회)·상한·보관, 상태·일정의 TS-04·TS-12 기본형은 구현 작업자 테스트가 이미 덮는다 — 이번 클래스는 빈 곳(Task 엔드포인트의 보관·보관 프로젝트·다른 종류 ID 은닉, 읽을 수 있는 다른 프로젝트·보관 프로젝트의 참조와 섞은 목록, 필터의 응답 전체 동일성, 오류 본문의 UUID, 실재 대상 CSRF 5방식, Phase 5 DTO 의 대량 할당·엄격성 전수, 쿼리 검사 순서, E-17, 100 상한·3 Task 경쟁, D-066 경쟁의 실제 결과, 잠금 범위, 자원)을 채웠다.

## P5-5. 가드 깨뜨려 보기 (D-030, 테스트 전략 §14.2)

worktree 안에서 실행기(스크래치 `guard_break.py`)가 파일의 원래 바이트를 저장한 뒤 최소 변경(표식 `GUARD-BREAK Gn`) → 대상 테스트만 실행 → 결과 기록 → 원래 바이트로 되돌린다. 끝에 대상 14개 파일의 sha1 이 시작 전과 같음(`shasum -c` 14/14 OK), `grep -rn GUARD-BREAK apps/api` 0, `git diff -- apps/api/src/main` 비어 있음을 확인했고, 최종 검증은 `./gradlew clean build`(되돌린 뒤 증분 빌드의 함정 회피). G16·G17 은 가드가 아니라 **권고 수정안을 임시로 넣어 본 것(FIX-PROBE)** 이다 — 재현 테스트가 빨강이 되면(현재 동작 단언이 깨지면) 그 수정이 결함을 없앤다는 뜻이고, 함께 돌린 기존 테스트가 녹색이면 수정이 다른 동작을 깨지 않는다는 뜻이다.

| # | 가드 (파일 — 무엇을 막는가) | 부순 방법 | 빨강이 된 테스트 | 실패 지점 = 기대? |
|---|---|---|---|---|
| G1 | `TaskDependencyService.locate` — 경로 Task 의 프로젝트를 읽을 수 없으면 Task 404 | 접근 판정 무력화 | 매트릭스 6셀(`listTaskDependencies` × OTHER·NONMEM 이 **200 — 의존성 목록 누출**, 추가·삭제는 404 지만 `detail` 이 "Project was not found.") + `pathlessTaskEndpoints…` 92건 | 예 — 목록은 이 판정 하나가 지킨다. 쓰기는 다층 방어(`requireRole`·`requireWritable`)가 404 를 유지하지만 본문이 달라져 필드 단위 비교가 잡는다 |
| G2 | `MilestoneReader.locate` — 마일스톤의 프로젝트를 읽을 수 없으면 마일스톤 404 | 접근 판정 무력화 | 매트릭스 10셀(수정·보관·복원·연결·해제 × OTHER·NONMEM — `detail` "Project was not found.") | 예 — G1 과 같은 이유 |
| G3 | `TaskMilestoneLinks.lockForLinking` — 하나라도 이 프로젝트 Task 가 아니면 422(전부/전무) | 개수 비교 무력화 | `foreignReferences…`(남의 ID 가 조용히 빠지고 **P1 Task 만 연결된 200**), `rejectionBodies…`, `p5s02…`(422 대신 200) | 예 |
| G3b | 같은 곳 — 참조(422)가 보관(409)보다 먼저(D-065) | 두 판정 순서 뒤집기 | `foreignReferences…` 24건("P1 의 보관 Task + 남의 Task" 가 409 `TASK_ARCHIVED`) | 예 |
| G4 | `TaskDependencyService.add` — 선행 Task 의 참조 판정이 보관 판정보다 먼저(D-066) | 보관 판정을 프로젝트 판정 앞으로 | `foreignReferences…` 6건(P2·P3·W2 의 보관 Task 를 선행으로 → 409 — **읽을 수 없는 Task 의 보관 여부 노출**) | 예 |
| G5a | `TaskMilestoneLookupProvider.linkedTaskIds` — 마일스톤 필터 SPI 의 프로젝트 범위 | 마일스톤의 실제 프로젝트로 조회(범위 무시) | **없음 — 녹색** | 예 — 다층 방어: `TaskFilterSql` 의 `t.project_id` 가 남의 Task 를 거른다(약점 아님) |
| G5b | G5a + `TaskFilterSql` 의 `t.project_id` | 마일스톤 필터가 있으면 프로젝트 조건 생략 | `milestoneFilter…` 20건(리스트·타임라인에 남의 Task — 보드는 열(이 프로젝트 상태) 범위가 한 번 더 거른다) | 예 — 두 층을 모두 부숴야 누출 |
| G6 | `HeaderOnlyCsrfTokenRequestHandler` — 토큰은 헤더로만(D-012a) | 헤더가 없으면 `_csrf` 파라미터도 읽기 | `forgedWrites…` 40건(10 쓰기 × `_csrf` 쿼리·폼 본문이 CSRF 를 통과) | 예 |
| G7 | `application.yml` `fail-on-unknown-properties: true` | `false` | `serverOwned…` 92건(23 사례가 2xx 로 받아들여짐) | 예 |
| G8 | `application.yml` 강제 변환 차단 3속성(D-063) | 세 값 되돌림 | `phase5RequestBodies…` 24건 | 예 |
| G9 | `TaskViewController` `q` ≤ 100 코드 포인트 | 상한 1000 | `viewQueries…` 48건(101자 `q` 가 200) | 예 |
| G10 | Phase 5 쓰기 트랜잭션 경계(E-17) | 8개 메서드에 `noRollbackFor = RuntimeException.class` | 6종 중 4종 — 의존성 추가·삭제, 연결, 상태·일정 | 예 — 녹색 2종은 설명된다: 해제는 유일한 실패 지점(이력)이 `TaskMilestoneLinks.recordMilestoneChange` 의 `MANDATORY` 프록시 안이라 참여한 트랜잭션을 롤백 전용으로 표시해 여전히 원자적(P4 G18 과 같은 다층 방어), 마일스톤 수정·보관은 UPDATE 한 문장이라 원자성이 자명 |
| G11 | `TaskDependencyService.add` 의 프로젝트 행 `FOR UPDATE`(ADR-009 §3.2) | 잠금 줄 주석 | `theLimitAndThreeTaskCycles…`(두 요청 모두 201 — 의존성 101개·순환 생성) | 예 — 공유 잠금(`requireWritable`)만으로는 직렬화되지 않는다 |
| G12 | `ProjectAccessService.requireWritable` — 역할(403)이 보관(409)보다 먼저 | 보관 판정을 역할 앞으로 | `pathlessTaskEndpoints…` 6건(VIEWER 가 보관 프로젝트에서 409) | 예 |
| G13 | 역할 하한 — 마일스톤 생성·복원 MANAGER, 연결·해제 MEMBER | MEMBER·VIEWER 로 낮춤 | 매트릭스 6셀(MEMBER 생성 201·복원 200, VIEWER·참여자 VIEWER 연결 200·해제 204) | 예 |
| G14 | `JdbcTaskDependencyRepository.findForTask` — 경로 Task 가 선행·후행인 의존성만 | Task 조건 제거 | `foreignReferences…`(다른 Task 의 의존성 삭제가 404 대신 **204 — 실제로 지워짐**) | 예 |
| G15 | `MilestoneTaskService.link` — 409 본문에 다른 마일스톤을 담지 않는다(D-065) | `detail` 에 연결된 마일스톤 ID | `rejectionBodies…`(problem 안 UUID 발견) | 예 |
| G16 | **FIX-PROBE** P5-S-01 — DELETE 뒤 두 Task 행을 `lockByIds` 로 잠가 다시 판정 | 권고안 임시 적용 | `p5s01…`(204 → 409 `TASK_ARCHIVED` — 재현이 사라짐). 함께 돌린 `task.TaskDependencyIntegrationTest` 13·`TaskDependencyLockIntegrationTest` 3 녹색 | 예 — 권고안이 결함을 없애고 기존 동작을 깨지 않는다(교착 부하는 미검증) |
| G17 | **FIX-PROBE** P5-S-02 — 잠그기 전에 잠그지 않는 읽기로 소속 판정 | 권고안 임시 적용(ID 별 `findProjectId`) | `p5s02…`(30초 동안 잠금 대기 0 — 오라클이 사라짐). 함께 돌린 `milestone.MilestoneTaskLinkIntegrationTest` 9·`MilestoneLinkConcurrencyIntegrationTest` 8·`foreignReferences…` 녹색 | 예 — 같은 결론. 권고 형태는 ID 별 조회 대신 한 문장 일관 읽기(문장 수 일정 — E-19) |
| G18 | `JsonInputConfiguration` 엄격 `LocalDate` 역직렬화기(D-063) | 등록 제거 | `phase5RequestBodies…` 20건(배열·숫자·시각 붙은 날짜·0999 년이 받아들여짐) | 예 |
| G20 | `MilestoneTaskService.unlink` — 잠그기 전 연결 판정 | 판정 건너뜀 | `foreignReferences…` 4건(연결 안 된 P1 Task 의 해제가 "없는 ID" 와 다른 본문 — 보관 Task 는 409) | 예 — 이 사전 판정이 해제 경로에서 P5-S-02 같은 남의 행 잠금 대기도 막는다 |

## P5-6. 실행 결과

| 명령 | 결과 |
|---|---|
| `cd apps/api && ./gradlew test --tests 'com.taskflow.security.*'` (시작 기준) | 393 tests, 0 failures (12 클래스, 31 s) |
| 같은 명령(최종 — 새 클래스 포함) | **539 tests, 0 failures, 0 errors, 0 skipped**(17 클래스 — 새 146: 매트릭스 127·경로 IDOR 4·입력 5·원자성/경쟁 9·자원 1, 37 s). 재현 테스트 4개는 현재 동작을 단언한 녹색 |
| 가드 깨뜨려 보기 21건(위 표) | 가드 19건 중 18건 기대한 단언에서 빨강 + 1건 녹색(G5a — 다층 방어로 설명됨), FIX-PROBE 2건 빨강(재현이 사라짐)·함께 돌린 기존 테스트 녹색. 원복: sha1 14/14 OK, `GUARD-BREAK` 0, `git diff -- apps/api/src/main` 비어 있음 |
| `cd apps/api && ./gradlew clean build` (원복 뒤 최종) | **1,452 tests, 0 failures, 0 errors, 0 skipped**(133 스위트, BUILD SUCCESSFUL 1m 51s) — ArchUnit·계약 드리프트·마이그레이션 포함, 의도된 빨강 없음 |
| 스크래치 측정 3종(커밋하지 않음 — 쿼리·본문 실측, 자원, EXPLAIN) | P5-2·P5-3 의 수치. 자원 측정의 첫 실행은 512 MB 테스트 JVM 의 `OutOfMemoryError` 로 끝났다(P5-S-04 증거) |
| `cd apps/web && npm audit --omit=dev --audit-level=high` | found 0 vulnerabilities |
| `cd apps/web && npm audit` | 15 moderate — `minimatch` GHSA-g3hv-75wg-m249 하나(개발 도구) |

## P5-7. 의존성

- Phase 5 백엔드는 의존성을 바꾸지 않았다(`85b505e..38c0595` 에서 `apps/api/build.gradle`·`apps/web/package.json`·`apps/web/package-lock.json` 변경 0). 프런트 Phase 5 의 새 패키지(P5-T00 결정 — 드래그·간트)는 이 기준 커밋에 아직 없다 → **병합 뒤 다시 점검**(P5-8).
- 프런트 운영 의존성: `npm audit --omit=dev --audit-level=high` → found 0 vulnerabilities(2026-11-01).
- 프런트 개발 의존성: 전체 `npm audit` moderate 15 — Phase 4 와 같은 권고 1개(`minimatch` < 11.0.1, GHSA-g3hv-75wg-m249 — eslint 계열 개발 도구, 운영 번들 없음, D-063 기록대로 Phase 8).
- 백엔드(Java): 무료 SCA 도구를 실행하지 않음 → **미검증**(Phase 2~4 와 같음).

## P5-8. 검증하지 못한 범위·남은 위험

- **P5-S-04 의 운영 메모리**: 측정은 MockMvc(응답 본문 전체 버퍼링)와 서비스 단(조립·스트리밍 직렬화)에서 했다. 실제 Tomcat + 느린 클라이언트 + 동시 요청에서 힙이 얼마나 되는지는 재지 않았다(UNVERIFIED). 512 MB 테스트 JVM 의 OOM 은 확인된 사실이지만 운영 힙 크기는 아직 정해지지 않았다(배포 단계).
- **P5-S-05 의 운영 계획**: 여러 테넌트가 섞인 큰 테이블에서 옵티마이저가 같은 `ALL` 계획을 고르는지, 한 사용자가 Task 를 대량으로 만들어 전역 통계를 기울일 수 있는지는 재현하지 않았다(PLAUSIBLE).
- **P5-S-02 의 교착**: 남의 Task 행을 순간 잠그는 연결 요청과 프로젝트를 가로지르는 쓰기(워크스페이스 구성원 제거 연쇄)의 교착은 분석만 했다(UNVERIFIED — 부하 재현 안 함).
- **D-066 의 다른 남긴 위험**: 보드·타임라인의 여러 문장 읽기 사이 동시 쓰기로 열 `taskCount` 와 카드가 잠깐 어긋나는 것 — 보안 영향이 없어 재지 않았다.
- **쓰기 레이트 리밋·JSON 본문 크기 상한**: Phase 3·4 와 같이 없음(Phase 8) — P5-S-04 의 준비 비용(요청 약 10만)을 막는 장치가 지금은 없다.
- **프런트 의존성**: Phase 5 프런트 패키지 병합 뒤 `npm audit` 재실행 필요. Java 의존성 CVE·다중 인스턴스·세션 쿠키 심기는 앞 단계와 같이 범위 밖/미검증.

### Phase 6 이후 검토 제안
1. P5-S-01·02·04·05 를 고치면 같은 재현 테스트의 "현재 동작" 단언을 계약 동작으로 바꿔 회귀를 고정한다(P5-S-01 은 409, P5-S-02 는 대기 없는 422, P5-S-04 는 상한·`truncated`). P5-S-03 을 엄격화하면 Phase 2~4 의 같은 모양 파라미터 전체에 걸린다.
2. Phase 6 활동 이력 API(`listTaskActivities`)가 `DEPENDENCY_*`·`MILESTONE` 이력의 상대 Task 제목·마일스톤 이름(스냅샷)을 누구에게 보여 주는지, P5-S-01 이 남기는 "보관 뒤 이력"을 화면이 어떻게 보이는지.
3. Phase 7 대시보드가 `TaskCounting.byGroup`·`countsByTask`(IN 목록)와 `subtask_count` 를 재사용하면 P5-S-05 와 같은 계획 문제를 다시 본다(접근 가능한 모든 프로젝트를 모으므로 행 수가 더 크다).
4. 프런트 Phase 5 병합 뒤 드래그·간트 라이브러리의 의존성 점검과, 칸반·간트가 서버 판정(전환 규칙·권한)을 우회하는 직접 호출을 만들지 않는지(프런트는 숨김일 뿐 — 서버 판정은 이번 매트릭스가 고정).

## P5-9. 조치 결과 (Queen, 2026-11-01 — 수정 라운드 P5-FIX-B1, 결정 D-069·D-071)
| ID | 조치 | 회귀 테스트(재현 테스트를 계약 동작으로 뒤집음) | 수정 전 → 후 (Testcontainers MariaDB, 이 Mac) |
|---|---|---|---|
| P5-S-05 MEDIUM | `subtask_count` 상관 서브쿼리 → 응답 Task ID 묶음의 집계 한 문장(`FORCE INDEX` 로 하위 Task 인덱스 고정), 모든 Task 투영 | `task.TaskSubtaskCountIntegrationTest`(투영 전부의 값 + "응답마다 고정된 집계 한 문장") | 활성 2만 Task: 보드 50.8~55.3 s → 64~87 ms, 타임라인 51.8 s → 74~92 ms, 리스트 20행 49.5 s → 41~48 ms |
| P5-S-04 MEDIUM | `Timeline.dependencies` 응답 상한 5,000(의존성 `id` 순, 상한 + 1 을 같은 문장으로 — `truncated`), `warnings` 는 담긴 간선에서만, 의존성 추가는 두 Task 에 닿은 간선·도달 가능한 부분만 두 열로 | `security.Phase5ResourceBoundsSecurityTest`(5,000 · 5,001 → truncated 경계), `task.TaskDependencyGraphReadIntegrationTest`, `ReachableSuccessorsTest` | 간선 98,725: 타임라인 1,001 ms·40.8 MB·726 MB 할당 → 149~154 ms·3.56 MB·65.7 MB, 의존성 추가 185~216 ms·109 MB → 14~38 ms·0.3~0.8 MB(최악 도달 1,994 Task 는 129~199 ms·40.6 MB) |
| P5-S-01 LOW | 의존성 삭제도 프로젝트 행 `FOR UPDATE`(403 뒤) — Task 보관과 직렬화 | `Phase5AtomicityRaceSecurityTest`(보관이 먼저면 409 `TASK_ARCHIVED`·간선 유지·보관 뒤 이력 없음 / 삭제가 먼저면 보관이 기다리고 이력 `DEPENDENCY_REMOVED → ARCHIVED`) | — |
| P5-S-02 LOW | 연결 전 잠그지 않는 읽기로 소속 판정 → 확인된 ID 만 잠금. 같은 결함인 `createTask` 의 `parentTaskId` 도 수정 | 같은 클래스(남의 행이 잠겨 있어도 즉시 422, 자기 프로젝트 행은 여전히 잠금 — 대조군) | — |
| P5-S-03 LOW | 모든 불리언 쿼리 값 `true`·`false` 만(원래 값으로 판정 — `QueryBooleanBindingAdvice`), 그 밖·빈 값·이름만 → 400 `INVALID_FORMAT` | `Phase5InputSecurityTest`(8개 불리언 파라미터 × 철자, 비구성원도 같은 400), `QueryBooleanBindingAdviceTest` | — |

- 수정마다 가드 깨뜨려 보기 17회(B1~B17) 모두 의도한 단언에서 빨강 → 원복 sha1 일치·`GUARD-BREAK` 0(작업자). 계약은 설명 3곳만(`getTimeline`·`Timeline.dependencies`·`Timeline.truncated`, 구조 동일 — Queen 비교), README §4.1·§7 한 줄씩.
- **같은 종류 추가 조치(P5-FIX-B2)**: workflow 의 상태 공유 잠금이 다른 워크스페이스·프로젝트 상태 ID 의 행 잠금을 기다리던 것(Task 쓰기 3종 + 상태 보관의 대체 상태 — 수정 전 8/8 대기 실측) → 잠그지 않는 소속 판정 뒤 확인된 한 행만 잠금. 회귀 `security.ForeignStatusLockSecurityTest`(3 — 남의 상태 즉시 422·본문이 임의 UUID 와 같음, 대조군은 자기 프로젝트 상태 행을 여전히 공유 잠금 — A-07 방어 유지), 가드 깨뜨려 보기 4건 빨강. 잠금 SELECT 14문장 전수 조사 — 남김 1(구성원 추가의 대상 사용자 행 잠금, 설계상 필요 — D-071).

---

# Phase 6 (P6-T06) — 협업: 첨부·알림·활동 이력 (반증형, 1단계)

> 작성: security-reviewer (P6-T06 1단계) · 2026-11-02 · 기준 커밋 `c10b20d`(P6-T01 attachment·P6-T03 notification·활동 이력 병합 뒤 — P6-T02 collaboration 은 아직 없다) · git worktree `worktree-agent-af744a5f7227e20dc` · 방식: 반증("뚫어 보자") — `.claude/skills/taskflow-security-review`.
> 근거 결정: D-010, D-011, D-012·D-012a, D-013·D-044, D-018, D-019, D-020, D-025, D-026·D-026a, D-027, D-033, D-046, D-048 A-17·A-20·A-22·A-23, D-049, D-050, D-052, D-059, D-063, D-069·D-071, D-073, D-074, D-075, D-076, ADR-008 전부, ADR-012 §3.3~§3.7.
> 운영 코드는 고치지 않았다 — 가드 깨뜨려 보기 27회(가드 26 + 권고안 검증 FIX-PROBE 1)의 임시 변경은 실행기(스크래치 `p6-t06/guard_break.py`)가 원래 바이트로 되돌렸고, 끝에 대상 18개 파일이 시작 전과 같음(`shasum -c` 17/17 OK + `TaskActivityRecorder` 는 `git diff` 0), `GUARD-BREAK`·`FIX-PROBE` 표식 0, `git diff -- apps/api/src/main` 비어 있음을 확인했다. 구현 작업자의 Phase 6 테스트(`attachment` 통합 7·`notification` 통합 5(`DueReminderServiceIntegrationTest` 포함)·`task.TaskActivityListIntegrationTest`·단위 테스트)는 믿지 않고, 덮지 않은 행위자·대상 상태·우회 경로를 새 클래스 5개로 쳤다(기존 테스트·`SecurityWorld` 는 손대지 않음 — 실제 HTTP 도우미 `RealHttpBrowser` 하나를 더했다).
> **2단계(댓글 4 오퍼레이션 + `uploadCommentAttachment`)는 P6-T02 가 main 에 들어온 뒤** — 아래 표의 해당 칸은 "2단계에서".
> 앞 절의 수용된 위험(S-02·S-03·P3-S-02·D-063·D-069 관찰)은 다시 보고하지 않는다 — 같은 성격이 새 엔드포인트에 있으면 "관찰"에 적는다.

## P6-1. 검토 범위 — Phase 6 백엔드 10 오퍼레이션 + 알림 생성 사건

| 묶음 | 오퍼레이션 (필요한 역할 — 계약 설명·D-013·D-044) |
|---|---|
| attachment (5) | `listTaskAttachments`(읽기 — M-26) · `uploadTaskAttachment`(MEMBER 이상 — M-29) · `previewAttachment`·`downloadAttachment`(**경로에 프로젝트 없음** `/attachments/{id}/*`, 읽기 — M-27·M-28, 비래스터 미리보기 422 는 권한 뒤 — TS-10) · `deleteAttachment`(`/attachments/{id}`, 업로더 또는 MANAGER — M-32·M-33) |
| notification (4) | `listNotifications`·`getUnreadNotificationCount`(본인 + 지금 접근할 수 있는 프로젝트만 — N-01·N-02·N-05) · `markNotificationRead`(**경로에 프로젝트 없음** `/notifications/{id}/read`, 본인 것만 — N-03) · `markAllNotificationsRead`(N-04) |
| task (1) | `listTaskActivities`(`/tasks/{id}/activities`, 읽기 — M-15) |
| 사건 | `TaskAssigneeChanged` → `TASK_ASSIGNED`, `CommentCreated` → `COMMENT_REPLIED`/`TASK_COMMENTED`(이음매 이벤트 — 댓글 API 는 2단계라 테스트에서 직접 발행), 마감 작업 `DueReminderService`(스케줄 — 테스트에서 직접 호출) |
| 2단계에서 | `listComments`·`createComment`·`updateComment`·`deleteComment`·`uploadCommentAttachment`(M-20 ~ M-25·M-30·M-31, TS-11, `/comments/{id}` IDOR) |

코드 검토: attachment 모듈 전부(`AttachmentService`·`AttachmentReader`·`AttachmentContentService`·`AttachmentQueryService`·`AttachmentErrors`·`AttachmentUploadForm`·`FileKindDetector`·`FileTypePolicy`·`AttachmentFileNames`·`StorageKeys`·`LocalFileStorage`·`JdbcAttachmentRepository`·`AttachmentController`·`AttachmentContentResponses`), `task.application.TaskAttachments`·`TaskNotificationQueries`·`TaskQueryService.activities`·`TaskService`(배정 이벤트·설명 이력)·`TaskActivityController`·`JdbcTaskActivityRepository`·`JdbcTaskQueryRepository.references/audience/dueCandidates`, notification 모듈 전부, `ProjectAccessService`, `SecurityConfiguration`·`HeaderOnlyCsrfTokenRequestHandler`, `GlobalExceptionHandler`(multipart), `application.yml`(multipart·tomcat·storage·notification), 스키마 V8(`attachments`)·V9(`notifications`). Spring `StandardMultipartHttpServletRequest#parseRequest/handleParseFailure`(바이트코드로 확인 — 모든 해석 예외를 잡아 `MultipartException`/크기 초과로 바꾼다), Boot 4.1.2 Tomcat 기본값(`max-part-count` 50·`max-swallow-size` 2MB·`max-http-form-post-size` 2MB·스레드 200 — 설정 메타데이터). 모듈 로그 출력: 업로드 실패 정리의 키·ID(파일명 없음)뿐.

## P6-2. 가설별 판정

| # | 가설 (반증 시도) | 판정 | 근거(테스트) |
|---|---|---|---|
| 1 | 권한 매트릭스 — 첨부 5 오퍼레이션 × ANON·OTHER·NONMEM·**프로젝트에서 제거된 이전 업로더·워크스페이스에서 제거된 이전 업로더**·VIEWER·참여자 VIEWER·MEMBER·MANAGER·WS-ADMIN·WS-OWNER, 상태 + 코드·대조군·부작용 없음(첨부 행·저장 파일·삭제 흔적)·404 = 무작위 UUID 필드 단위 | **결함 없음** | `Phase6AttachmentAccessSecurityTest#everyAttachmentOperationAnswersEveryActorAsTheMatrixSays`(7행 × 최대 11열 = 74셀) + 계약 대조(Phase 6 implemented 첨부 5 ⊆ 행). 이전 업로더는 **자기가 올린 첨부도** 404(§6.2 각주 ²), MEMBER 로 올린 뒤 VIEWER 로 강등된 업로더는 자기 것을 지운다(D-044), 참여자 VIEWER 업로드 403(D-020), 암묵 MANAGER 는 남의 것 삭제 204 |
| 2 | 접근 회수 × 대상 상태 — 제거된 이전 업로더·강등된 워크스페이스 ADMIN(암묵 MANAGER 를 잃음)이 활성 이미지·PDF·삭제됨·보관 Task·하위 Task·보관 프로젝트의 활성/보관 Task 첨부와 그 Task 의 목록·업로드에서 무엇이든 구별할 수 있는가, 회수·복귀가 즉시인가 | **결함 없음** | `#revokedAccessHidesEveryAttachmentStateExactlyLikeARandomIdUntilAccessReturns` — 2명 × (첨부 8 × 3 + Task 4 × 2) 셀이 무작위 UUID 와 같고 부작용 0, 다시 VIEWER 가 되면 다음 요청부터 다운로드 200·남의 것 403·자기 것 204, ADMIN 복귀 시 보관 프로젝트의 보관 Task 첨부 미리보기 200(§6.1 규칙 5) |
| 3 | TS-10 "형식보다 권한 먼저" — 비구성원의 PDF 미리보기가 422 로 존재를 드러내는가 | **결함 없음** | 매트릭스 "TS-10 PDF" 행 — 읽는 사람 422 `PREVIEW_NOT_SUPPORTED`, 나머지 404 = 무작위(G2 로 순서를 뒤집으면 빨강) |
| 4 | `HEAD`·`OPTIONS` 가 권한 판정을 건너뛰거나 헤더(파일명·크기)로 새는가 | **결함 없음** | `#headAndOptionsFollowTheSameRulesAsGet`(MockMvc) + `Phase6UploadHttpSecurityTest#oddUrlsNeverReach500OrBypassTheReadCheck`(실제 Tomcat HEAD) — 외부인 HEAD 404·`Content-Disposition` 없음·길이 = 무작위 UUID 의 것, VIEWER HEAD 200 + 계약 헤더. `OPTIONS` 는 실재·무작위 ID 가 같은 `Allow` |
| 5 | 저장 키·저장소 경로·`.staging`·내용 해시가 응답(본문·헤더)에 실리는가 — 저장 파일이 사라진 500 포함 | **결함 없음** | `#storageKeysPathsAndHashesNeverLeaveTheServerEvenWhenTheFileIsGone` — 업로드·목록·미리보기·다운로드·활동 이력·403·415·404, 파일 삭제 뒤 다운로드·미리보기 500 = `INTERNAL_ERROR` + 고정 문장(경로·예외 이름·ID 문장 없음). 500 의 로그에는 키가 남는다(ADR-008 §6 허용) |
| 6 | 파트 헤더의 파일명 해석 — RFC 5987 `filename*` 의 깨진 퍼센트 인코딩·모르는/잘못된 문자 집합·따옴표 하나, RFC 2047 인코딩 단어(`=?UTF-8?B?…?=` 로 `.exe`·CR/LF 숨기기), `filename` + `filename*` 동시, 빈 파일명 — 500·검사 우회·검사한 이름 ≠ 저장한 이름 | **결함 없음** + 관찰 1 | `Phase6UploadAttackSecurityTest#fileNameHeaderTricksNeverAnswer500AndTheCheckedNameIsTheStoredName`(17 사례) — 해석 실패는 모두 400 `MALFORMED_REQUEST`(Spring 이 해석 예외를 모두 잡는다), 인코딩 단어는 디코드된 이름으로 정규화·이중 검사(`.exe` 415, CR/LF 제거), `filename*` 이 이기고 응답·DB·검사 이름이 하나다, 201 만 행·파일을 남기고 `.staging` 은 늘 빈다. 실제 Tomcat 의 파트 헤더(이름 없음·빈 이름·따옴표 없는 이름·대문자 매개변수·앞의 `;;;;`·CR·`..\..\`·NUL·RTLO `.exe`)도 500 없음(`Phase6UploadHttpSecurityTest#partHeaderShapes…`). 관찰: 아래 P6-3 관찰 1 |
| 7 | 다운로드 헤더 주입·문법 — 따옴표·세미콜론·쉼표·역슬래시·`%`·`'`·CR/LF·인코딩 단어 흉내·두 번째 `filename=` | **결함 없음** | `#contentDispositionIsOneStrictRfc5987ValueThatDecodesToTheStoredName`(15 이름 × 미리보기·다운로드) — 헤더 하나, `^(inline\|attachment); filename\*=UTF-8''(attr-char\|%XX)+$`, 퍼센트 디코드 = 저장된 이름(한글·이모지·U+2028 포함), ASCII `filename=` 없음 |
| 8 | 다형식·바이트 경계 — 래스터 시그니처 + HTML/SVG/ZIP, 앞에 HTML, BOM 붙은 HTML·SVG 를 `.txt`·`.csv` 로, UTF-8 경계(초과 길이·서로게이트·U+10FFFF 초과·끊김·NUL·UTF-16), OOXML 위장(`[Content_Types].xml` 만·소문자 이름·두 계열·로컬 헤더만), PDF + ZIP, 끝 `.`·맨 앞 `.`·키릴 확장자·NTFS 스트림 표기 | **결함 없음**(설계대로) | `#polyglotsAreServedOnlyAsTheirDetectedTypeBehindTheProtectiveHeaders` — 이미지 다형식은 판별한 이미지 형식으로만, `nosniff`·CSP `sandbox; default-src 'none'`·`inline`·`private, no-store` 뒤에서(어떤 응답도 html·svg·xml+·javascript 형식이 아님), 텍스트는 미리보기 422·다운로드 `text/*;charset=UTF-8` `attachment`. `#textAndArchiveEdgeCasesFollowTheByteRules` — 16 거부 415·저장 0, 7 허용(BOM 만·U+10FFFF·`[Content_Types].xml` 만 있는 `.zip`·로컬 헤더만인 `.zip`·ZIP+PDF `.zip`·PDF+ZIP `.pdf`·`..png`). OOXML 안의 HTML·매크로 이름은 받는다 — 서버는 압축을 풀지 않는다(D-025·ADR-008 §3.4, 운영 악성 파일 검사 §3.10) |
| 9 | CSRF — 실재 대상(업로드·삭제·읽음·모두 읽음)에 헤더 없이·`?_csrf=` 쿼리·폼 본문·multipart `_csrf` 필드·**다른 세션의 토큰**·틀린 토큰 | **결함 없음** | `#csrfTokensCountOnlyInTheHeaderAndOnlyForTheirOwnSession`(첨부 7 방식) · `Phase6NotificationSecurityTest#forgedReadWritesAreRejectedAndChangeNothing`(2 오퍼레이션 × 5 방식) · `Phase6UploadHttpSecurityTest#csrfTokenInTheQueryOrFromAnotherSessionNeverPassesOverRealHttp`(실제 컨테이너) — 모두 403 `CSRF_INVALID`·부작용 0, 대조군 2xx(G10) |
| 10 | 413·깨진 multipart 와 404 의 순서(D-052·D-076)가 **있지만 읽을 수 없는 Task** 의 존재를 드러내는가 | **결함 없음** | `Phase6UploadHttpSecurityTest#sizeAndStructureErrorsAnswerTheSameWhetherTheTaskIsReadableUnreadableOrMissing`(실제 Tomcat) — 읽을 수 있는·다른 워크스페이스의·없는 Task·UUID 아닌 경로가 413·400 에서 필드 단위로 같다. 핸들러 안 본문 판정(415·다른 이름 파트 400)도 읽을 수 없는 Task = 없는 Task, 본문이 멀쩡하면 404 = 무작위(G20) |
| 11 | 임시 파일·디스크 — 실패 경로에서 Tomcat 임시 파일·저장소 `.staging`·저장 파일이 남는가 | **결함 없음**(요청 단위) | `#containerTemporaryFilesAndStagingNeverOutliveTheRequest` — 201·413(파일 20MB + 1·텍스트 파트 2MB 초과·파트 52개)·깨진 multipart·`file` 없음·빈 파일·415·404·403·409·CSRF 403·401 의 13 경로에서 Tomcat 임시 디렉터리 차이 0·`.staging` 빈 상태·저장 파일은 201 하나만(G19). 관찰 2(요청 상한 초과 → 연결 종료) |
| 12 | 이상한 URL — `;` 경로 매개변수·`//`·`%2e%2e`·`%2F`·`%00`·끝 `/`·대소문자·`%20`, 여러 `Range`·조건부 요청 | **결함 없음** | `#oddUrlsNeverReach500OrBypassTheReadCheck` — 외부인은 400(방화벽·Tomcat) 또는 404, 500 없음, 200 은 대문자 UUID 로 같은 첨부를 읽는 구성원뿐(D-049). `Range` 8개·`If-None-Match: *` 는 무시되고 200 전체(206·304·`ETag`·`Last-Modified` 없음). 관찰 3 |
| 13 | **디스크 사용의 상한** — 개수 상한(Task 100)이 저장량을 묶는가, 삭제가 공간을 돌려주는가 | **P6-S-01 (MEDIUM, CONFIRMED) → 조치됨**(P6-FIX-B1 `52afe8d` — P6-9.9) | 아래 P6-3 |
| 14 | 알림 읽음 IDOR — 남의 알림(같은 프로젝트 구성원·비구성원·외부인이 보낼 때)·접근을 잃은 프로젝트의 내 알림·다른 종류의 ID(Task·프로젝트·워크스페이스·사용자·첨부) | **결함 없음** | `Phase6NotificationSecurityTest#markingAnythingButMyOwnVisibleNotificationReadIsTheSame404AsARandomId` — 요청자 4 × 대상 7~8 이 무작위 UUID 와 필드 단위로 같고 어떤 `read_at` 도 바뀌지 않음, 남의 알림은 누구의 목록에도 없음(N-01). 다층 방어: 조회의 수신자 조건을 부숴도 UPDATE 의 수신자 조건이 쓰기를 막는다(G14 — 그래도 응답이 204 로 바뀌어 빨강) |
| 15 | 알림 접근 필터의 **다른 길** — 워크스페이스에서 제거, 워크스페이스 ADMIN 강등(구성원 행 없이 쓴 댓글의 `COMMENT_REPLIED`), 보관 프로젝트, 복귀 | **결함 없음** | `#losingAccessByAnyRouteHidesTheNotificationsEverywhereUntilAccessReturns` — 목록·`totalElements`·`unreadOnly`·미읽음 수에서 빠지고 제목·프로젝트 이름 카나리 없음, 숨은 알림 읽음 = 없는 알림 404, 모두 읽음이 건드리지 않음, 보관 프로젝트 알림은 보이고 읽힌다, 복귀하면 같은 알림이 미읽음으로(G11·G12·G13) |
| 16 | 알림 쿼리 엄격성(D-069·D-071) — `unreadOnly` 철자·빈 값·이름만·쉼표, 페이지 범위, `sort` 로 순서 바꾸기 | **결함 없음** | `#notificationQueriesAreStrictAndTheOrderCannotBeChanged` — 7 철자 400 `INVALID_FORMAT`(위치 `unreadOnly`, 알림 유무와 같은 본문), 6 페이지 오류 400, `sort` 4종은 무시되고 순서 고정, `page=2^31−1` 빈 페이지 |
| 17 | 마감 작업이 **엉뚱한 사람**에게 — 강등(배정 해제)·제거·재배정된 이전 담당자, 보관 Task·보관 프로젝트·완료 Task | **결함 없음** | `#dueRemindersReachOnlyWhoeverHoldsTheTaskWhenTheJobRuns`(먼 미래 2471 년 창 — 다른 테스트와 분리) — 이전 담당자 0, 새 담당자·그대로인 담당자 1, 보관·완료 0(G18). 경계 시간대·같은 시각 두 번·동시 실행은 구현 작업자 `DueReminderServiceIntegrationTest` 가 덮는다(코드 확인 + 전체 빌드 녹색) |
| 18 | 마감 작업의 비용 — 후보 창의 Task 수에 비례하는가 | **P6-S-02 (LOW, CONFIRMED — 측정)** → **조치됨**(P7-T01 2단계 — 쌍 키셋, D-087) | 아래 P6-3 |
| 19 | 활동 이력 IDOR — OTHER·NONMEM·제거된 이전 구성원·워크스페이스에서 제거된 이전 구성원·강등된 ADMIN × 대상 상태(활성·보관 Task·하위 Task·보관 프로젝트 활성/보관) + 다른 종류 ID(첨부·프로젝트·마일스톤·의존성·상태·사용자·워크스페이스), 쿼리 판정 순서 | **결함 없음** | `Phase6ActivitySecurityTest#historyIsHiddenExactlyLikeARandomIdFromEveryoneWhoCannotReadIt` — 5 × 12 셀이 무작위 UUID 와 같음, 읽는 사람 5명(VIEWER 는 그 Task 의 참여자이기도 하다)은 보관 포함 모두 200(G15). `#historyQueriesAreCheckedBeforeAccessAndBoundTheWork` — 13 쿼리 오류가 읽는 사람·외부인·무작위 UUID 에 같은 400(쿼리 판정이 접근보다 먼저 — G16) |
| 20 | 활동 이력 노출 — 설명 본문(D-044), 스냅샷이 다른 프로젝트·워크스페이스의 정보를 담는가(P5-T06 제안 — `DEPENDENCY_*`·`MILESTONE`·`PARENT_TASK`·`ASSIGNEE`·`PARTICIPANTS`·`CUSTOM_FIELD`·첨부), 이메일 | **결함 없음** + 관찰 4 | `#descriptionTextNeverEntersTheHistory`(설명 두 번 변경 → 값 null 2건, 카나리가 응답·DB 에 없음 — DB CHECK 가 마지막 방어선, G17) · `#snapshotsOnlyEverNameEntitiesOfTheSameProject` — 종류 6·항목 8 이 있는 이력에서 스냅샷의 모든 엔터티 ID 가 그 프로젝트의 것(Task·마일스톤·상태·첨부·필드 — 삭제된 의존성은 행이 없어 이 Task 의 것인지로), 사람은 행위자·배정·참여·값의 사람뿐, 다른 프로젝트 미끼 없음, 이메일 없음 |
| 21 | 로그·감사의 파일명·내용(V-12, ADR-008 §6) | **결함 없음** | `#uploadAndDownloadFlowsNeverLogFileNamesOrContents`(캡처 로그) — 업로드·목록·미리보기 422·다운로드·404·415·500(파일 없음)·삭제 동안 파일명·내용 카나리 0, 감사 `details` 에 파일명 없음 |
| 22 | 알림 중복·원자성 — 같은 사건 두 번·동시 처리·원 변경 롤백·리스너 실패 | **결함 없음**(구현 작업자 테스트로 확인) | `notification.NotificationCommentIntegrationTest#concurrentProcessingOfTheSameEventNeitherFailsNorDuplicates`·`#rollingBackTheCommentRollsBackItsNotifications`·`NotificationAssignmentIntegrationTest#whenTheOriginalChangeFailsAfterTheNotificationNothingIsCommitted`·`#whenTheNotificationFailsTheOriginalChangeIsRolledBack`·`DueReminderServiceIntegrationTest#concurrentRunsNeitherFailNorDuplicate` 를 코드로 읽고 전체 빌드에서 녹색 확인. `INSERT … ON DUPLICATE KEY UPDATE id = id`(`INSERT IGNORE` 없음 — 검색) |
| 23 | 의존성 — 운영(npm)·Java(이번에 처음 — OSV) | **P6-S-03 (MEDIUM, CONFIRMED / 악용 PLAUSIBLE) → 조치됨**(P6-FIX-B1 `2dac2e0` — P6-9.9) | P6-3·P6-7 |

## P6-3. 결함 표

| ID | 심각도 | 판정 | 위치(파일:줄) | 재현 테스트 | 재현 절차 | 권고 수정 | 소유 |
|---|---|---|---|---|---|---|---|
| P6-S-01 | MEDIUM | **조치됨**(P6-FIX-B1 `52afe8d` — 삭제·댓글 삭제 연쇄 모두 커밋 뒤 파일 삭제, P6-9.9) · 검토 때 **CONFIRMED**(기제) / 운영 영향은 디스크 크기·대역폭에 달려 **PLAUSIBLE** | `apps/api/src/main/java/com/taskflow/attachment/application/AttachmentService.java:172-199`(`delete` — 메타데이터만 소프트 삭제, 바이너리는 그대로 — D-025 "물리 정리는 P2"), `:297-303`(`insert` — 개수 상한은 삭제되지 않은 첨부만 센다), `apps/api/src/main/java/com/taskflow/attachment/infrastructure/persistence/JdbcAttachmentRepository.java:84`(`countActiveByTask` — `deleted_at IS NULL`). 사용자·워크스페이스 단위 저장 용량 상한 없음(계약·결정 어디에도 없다), 쓰기 레이트 리밋 없음(Phase 8) | `security.Phase6UploadAttackSecurityTest#p6s01DeletedAttachmentBytesLeaveTheDiskOnceTheDeletionCommits` — P6-FIX-B1 이 뒤집은 **회귀 테스트**(지운 첨부의 파일·바이트 0). 검토 때의 재현(현재 동작 녹색)은 옛 이름 `#p6s01DeletedAttachmentBytesStayOnDiskSoTheCountLimitDoesNotBoundStorage` | 가입만 하면 생기는 개인 워크스페이스(본인 OWNER)의 기본 프로젝트에 Task 하나를 만들고 업로드(201) → 삭제(204)를 105번 → 남은(삭제되지 않은) 첨부 0 이라 상한 판정은 늘 통과, 그런데 **105개 파일과 그 바이트가 모두 디스크에 남는다**(Task 100 상한 초과) → 106번째 업로드도 201. 실제 공격은 매번 정확히 20MB(U-08 — 받아들임)로 같은 일을 하고, 삭제하지 않아도 Task 를 무제한 만들 수 있어 Task 당 100 × 20MB 씩 쌓인다(상한이 저장량을 묶지 못한다). 지운 바이트는 어떤 API 로도 다시 읽히지 않는데(A-17 — 404) 공간만 차지한다. 영향: 저장소 디스크가 차면 모든 업로드가 500(파일 이동 실패), 저장소와 DB 가 같은 디스크면 서비스 전체 장애. 공격자 조건: 아무 가입자(다른 권한 불필요), 비용은 업로드 대역폭뿐. 요청 단위 임시 공간도 상한이 없다: 인증·CSRF 를 통과한 요청마다 Tomcat 임시 ≤ 21MB + `.staging` ≤ 20MB, 스레드 200 → 순간 약 8GB(D-076 이 수용한 "21MB 까지 받는다"의 동시 합) | Queen 결정(제품·운영): ① 소프트 삭제가 **커밋된 뒤** 바이너리를 지운다(`TransactionSynchronization.afterCommit` — 삭제된 첨부는 어디에도 나오지 않으므로 잃을 것이 없다, D-048 A-17). FIX-PROBE F1 로 확인: 재현 테스트가 빨강으로 바뀌고 구현 작업자의 첨부 테스트는 모두 녹색(`com.taskflow.attachment.*` 14 클래스 187 테스트)(P6-5). 댓글 삭제 연쇄(`softDeleteByComment` — 2단계)도 같게 ② 사용자·워크스페이스 단위 저장 용량 상한(바이트 — 소프트 삭제분 포함, 넘으면 413 또는 422 `LIMIT_EXCEEDED` — 계약 변경) ③ Phase 8 의 쓰기 레이트 리밋에 업로드(사용자당 바이트·횟수)를 넣고, 운영은 저장소를 DB 와 다른 볼륨에 두고 사용량 경보(ADR-008 §6). ①만으로도 "지우고 다시 올리기" 경로는 막히지만 ②·③ 없이는 Task 를 늘리는 경로가 남는다 | backend (P6-T01 — attachment) · Queen(용량 상한·계약) · devops(볼륨·경보) |
| P6-S-02 | LOW | **CONFIRMED**(테스트 DB 측정) / 운영 규모는 **PLAUSIBLE** | `apps/api/src/main/java/com/taskflow/task/infrastructure/persistence/JdbcTaskQueryRepository.java:322-347`(`dueCandidates` — `FORCE INDEX (ix_tasks__archived_at_status_category_due_date)` 범위 + `t.id > :afterId ORDER BY t.id LIMIT :limit`), `apps/api/src/main/java/com/taskflow/notification/application/DueReminderService.java:110-129`(청크 반복) | 스크래치 측정(커밋하지 않음 — 수 초~수십 초, 수치는 기계에 달려 CI 로 고정하지 않는다. 측정 클래스는 스크래치 `p6-t06/probes/Phase6DueCostScratchTest.java`) | 후보 창(UTC 날짜 U 기준 [U − 8, U + 4])에 담당자 있는 Task N 개를 넣고(SQL 픽스처 — 앱이 만들 수 있는 값) `DueReminderService.run` 을 두 번: N = 2,000 / 10,000 / 20,000 / 40,000 → 첫 실행 131 / 471 / 1,104 / 3,264 ms, **같은 시각 두 번째 실행(새 알림 0)도 102 / 435 / 1,063 / 3,085 ms**. EXPLAIN: `t` = `range`(그 인덱스) + `Using index condition; Using where; Using temporary; Using filesort` — 청크(500)마다 창 전체를 다시 읽어 정렬하므로 한 번 실행이 O(N²/500)(N 이 2배면 약 3배). 창의 Task 는 모든 테넌트의 것이고, 아무 가입자가 개인 프로젝트에 마감일만 있는 Task 를 무제한 만들 수 있다(쓰기 레이트 리밋 없음). 영향: 15분마다(`fixed-delay`) 도는 작업이 길어져 마감 알림이 늦고 DB CPU·연결 하나를 오래 쓴다. 요청 경로·권한·데이터 영향 없음 | 창을 한 번만 훑는다: (상태 카테고리 2 × 창의 날짜 13) 쌍마다 `archived_at IS NULL AND status_category = ? AND due_date = ? AND id > ? ORDER BY id LIMIT 500` — 보조 인덱스 끝의 기본 키로 정렬이 그대로라 filesort 가 없고 전체 O(N), 또는 창 전체를 스트리밍으로 한 번 읽고 삽입만 청크로. P7 성능 시나리오에 "마감 창 대량 Task" 를 넣는다(NFR-123 계열) | backend (P6-T03 — notification·task 조회) · qa(Phase 7 성능) |
| P6-S-03 | MEDIUM | **조치됨**(P6-FIX-B1 `2dac2e0` — Connector/J 3.5.11 + JDBC URL `allowLocalInfile=false`, P6-9.9) · 검토 때 **CONFIRMED**(취약 버전 사용·취약 기능 기본 켜짐) / 악용은 DB 연결의 중간자 또는 악성 DB 서버가 전제라 **PLAUSIBLE**(배포 환경에 달림) | `apps/api/build.gradle`(Boot 4.1.2 BOM 이 `mariadb-java-client` 3.5.10 을 고른다 — D-002), `apps/api/src/main/resources/application.yml:15`(JDBC URL — `allowLocalInfile`·`sslMode` 를 정하지 않아 드라이버 기본 `allowLocalInfile=true`·`sslMode=DISABLE` — 3.5.10 jar 의 `Configuration.parse` 로 jshell 실측) | 회귀: `shared.infrastructure.persistence.LocalInfileRefusalIntegrationTest`(P6-FIX-B1 — 3: 정상 서버 대조·중간자 파일 요청 거부·드라이버 ≥ 3.5.11). 검토 때는 없음(의존성 — OSV 조회 결과 스크래치 `p6-t06/osv-runtime.json`·`osv/*.json`) | OSV 권고 4건(2026-10-30 공개, 모두 **3.5.11 에서 수정** — Maven Central 에 있음): **GHSA-fhx5-2xqw-2cgm**(CVE-2026-119210, CVSS 3.1 AV:N/AC:H/PR:N/C:H — `LOAD DATA LOCAL INFILE` 요청 확인이 인용 식별자·문자열 안의 글자로도 만족돼 **악성·중간자 서버가 API 호스트에서 JVM 이 읽을 수 있는 아무 파일이나 가져간다** — 첨부 저장소·환경 변수의 비밀 포함), GHSA-grfq-r75j-rw9x(CVE-2026-119281 — 서버가 `character_set_results` 를 몰래 바꿔 결과를 잘못 디코드, I:H), GHSA-h599-m3w5-9m7x(CVE-2026-119276 — OK 패킷의 길이로 큰 힙 할당, A:H), GHSA-4jq2-8v3c-97w8(CVE-2026-119280 — XA recover, LOW — 앱은 XA 를 쓰지 않아 해당 없음). 앱은 `LOAD DATA` 를 쓰지 않는다(검색 0)지만 기능이 켜져 있어 서버가 요청할 수 있다. 공격자는 API ↔ DB 사이 네트워크 위치 또는 DB 서버 장악이 필요하다 — 개발 compose(루프백 바인딩·같은 호스트 — D-037)에서는 현실성이 낮고, DB 가 다른 호스트·관리형 서비스로 나가는 운영 배치에서 TLS 없이(`sslMode=DISABLE`) 연결하면 현실적이다 | ① `mariadb-java-client` 를 3.5.11 로 — BOM 관리 버전을 덮어쓰는 것이라(D-002 "덮어쓰지 않는다") Queen 결정(예: `ext['mariadb.version'] = '3.5.11'` 뒤 전체 빌드·마이그레이션·E2E 재실행) 또는 3.5.11 을 담은 Boot 패치 출시를 기다린다 ② 버전과 무관하게 JDBC URL 에 `allowLocalInfile=false`(앱이 쓰지 않는 기능 — GHSA-fhx5 의 경로를 닫는다) ③ 운영 DB 연결 TLS(`sslMode=verify-full` + 신뢰 저장소 — Phase 8 devops) — 네 권고의 공통 전제(중간자)를 닫는다 | Queen(D-002 버전) · backend(JDBC URL) · devops(운영 TLS) |

CRITICAL·HIGH 결함은 없다. MEDIUM 2건 — P6-S-01(가용성 — 디스크)·P6-S-03(의존성 — DB 드라이버, 악성·중간자 DB 전제), LOW 1건 — P6-S-02(가용성 — 마감 작업 비용). 권한 우회·데이터 노출은 찾지 못했다. 재현 테스트는 **현재 동작을 단언한 녹색**이다(P6-S-01 — `@Disabled` 아님, 테스트 이름에 결함 ID). → **P6-S-01·P6-S-03 은 P6-FIX-B1 이 조치했다**(P6-9.9 — P6-S-01 의 재현은 뒤집혀 회귀 테스트가 됐다, P6-S-02 는 Phase 7 그대로 — D-078). P6-S-02 는 측정만 했다(수치가 기계에 달려 고정하지 않음), P6-S-03 은 의존성 조회 결과다.

### 관찰 (결함 아님 — 수용된 성격이거나 계약·결정대로)
1. **multipart 해석 실패의 분류가 예외 문구를 따른다**: Spring `StandardMultipartHttpServletRequest#handleParseFailure` 는 예외 문자열에 `exceed`·`limit` + `size`/`length`/`count` 가 있으면 크기 초과(413)로 본다. 모르는 문자 집합 이름은 예외 메시지에 그대로 실리므로 `filename*=exceed-limit-size''a.png` 인 68바이트 요청이 413 `PAYLOAD_TOO_LARGE` 다(같은 모양의 `plain-unknown` 은 400). 요청자가 자기 요청의 400 ↔ 413 을 고를 뿐 권한·존재·저장 영향 없음 — `#observationMultipartFailureClassificationFollowsTheExceptionWording` 가 현재 동작을 고정한다.
2. **요청 상한(21MB)을 넘는 `Content-Length`·인증/CSRF 에서 거부되는 큰 본문은 끝까지 읽지 않는다**(ADR-008 §3.9 의 확인 항목): Tomcat 이 응답을 쓴 뒤 남은 본문을 `max-swallow-size`(2MB)만 읽고 연결을 닫아 클라이언트가 413·401 problem 을 못 받을 수 있다(JDK 클라이언트 — 쓰기 중 끊김). 파일 20MB + 1(요청은 21MB 미만)은 413 problem 이 도착한다. 서버 쪽 결과는 같다(저장·임시 파일 없음 — `#observationOversizedOrRejectedLargeBodiesAreNotReadToTheEnd`). 화면은 20MB 를 넘으면 보내지 않는다(D-075). 비인증 큰 업로드의 본문을 읽지 않는 것은 오히려 DoS 에 유리하다(D-076 확인).
3. **컨테이너 수준 400 은 problem 형식이 아니다**: 경로의 `%2F`·`%00` 은 Tomcat 이 앱 전에 400(본문 problem 아님)으로 막는다 — `;`·`//`·`%2e%2e` 는 Spring Security 방화벽이 400 `MALFORMED_REQUEST` problem 으로. 정보 노출 없음, 계약의 "모든 오류는 problem" 과의 차이만(Phase 8 — nginx 앞단에서 같은 처리 여부 확인).
4. **스냅샷은 그 시점의 표시 값이다(계약 `TaskActivity` 표)**: 지운 첨부의 파일명(`ATTACHMENT_DELETED.oldValue.fileName`)과 프로젝트에서 제거된 사람의 표시 이름(`ASSIGNEE`·`PARTICIPANTS`·USER 필드 `display`)이 이력에 영구히 남고, 나중에 들어온 VIEWER 도 읽는다 — `#snapshotsOnlyEverNameEntitiesOfTheSameProject` 가 이 기록을 고정한다. **2단계에서 판단할 것**: 댓글 삭제(D-046 — "사용자가 지운 내용이 남지 않게")가 연쇄로 지우는 댓글 첨부의 파일명도 `ATTACHMENT_ADDED`·`ATTACHMENT_DELETED` 이력에 남는다 — 파일명이 D-046 의 "지운 내용"에 드는지 Queen 판단.
5. **표시 위장**: 파일명 정규화는 계약대로 Cc·Cf·경로 구분자만 지운다 — Hangul filler(U+3164, Lo)·내부 공백·U+2028(Zl, 내부)은 남아 `a.pdfㅤㅤㅤ.zip` 처럼 앞 확장자를 보이게 할 수 있다. 실제 확장자는 판별 형식과 맞는 12개 중 하나뿐(실행 형식 불가)이라 위험 낮음 — 화면의 이름 말줄임이 확장자를 숨기지 않게(프런트, Phase 8 후보).
6. **알림 폭주**: `TASK_ASSIGNED` 키가 배정 활동 행이라(D-052) 같은 프로젝트의 MEMBER 가 남을 배정·해제하기를 되풀이하면 매번 새 알림이 생긴다(자기 행동 제외만 있다 — ADR-012 §6). 미읽음 수 조회는 `COUNT(*)` 라 행이 많아지면 그 사람의 60초 폴링이 무거워진다. 쓰기 레이트 리밋(Phase 8)과 함께 판단.
7. **`?sort`(이름만) → MockMvc 500 은 가공물**: MockMvc 는 값 없는 파라미터를 `null` 로 넣어 `SortParameters` 가 NPE 를 낸다 — 실제 Tomcat 은 빈 문자열이라 400 `INVALID_VALUE`(5 엔드포인트 실측). 반증됨(결함 아님). 서블릿 컨테이너가 바뀌어도 안전하게 하려면 `null` 을 빈 값처럼 거부하는 한 줄(선택).
8. **응답 시간 존재 오라클**(D-059·D-063 수용과 같은 성격): `/attachments/{id}/*`·`/notifications/{id}/read` 의 "있지만 읽을 수 없는" 404 는 본문이 같지만 조회 수가 다르다 — 재지 않음.
9. **`Cross-Origin-Resource-Policy` 없음**: 다른 사이트가 미리보기 URL 을 `<img>` 로 걸어도 `SameSite=Lax` 세션 쿠키가 교차 사이트 하위 요청에 실리지 않아 401 — 방어됨. 같은 사이트(형제 서브도메인) 대비 `CORP: same-origin` 은 Phase 8 강화 후보.

## P6-4. 작성·실행한 부정 테스트

위치 `apps/api/src/test/java/com/taskflow/security/`. JSON 응답은 `Client` 의 계약 검증(스키마·오퍼레이션별 오류 코드)을 거치고, 바이너리 응답은 `AttachmentApi` 가 계약 헤더 넷을 본다. 실제 HTTP 클래스는 MockMvc 로 가입한 사용자의 세션 쿠키를 옮겨 쓴다(`RealHttpBrowser` — 127.0.0.1 의 `login:ip` 레이트 리밋을 다른 실제 HTTP 테스트와 나눠 쓰지 않게). 거부 뒤 DB·저장소 불변과 problem 의 내부 정보 없음을 함께 단언한다. 기존 클래스·`SecurityWorld` 는 수정하지 않았다. 탐색·측정용 임시 클래스 3개(MockMvc 탐색·실제 HTTP 탐색·마감 작업 비용)는 커밋하지 않았다 — 결과는 P6-2·P6-3 에 적었고 스크래치 `p6-t06/probes/` 에 있다.

| 클래스 | 내용 | 수 | 결과 |
|---|---|---|---|
| `Phase6AttachmentAccessSecurityTest` | 첨부 5 오퍼레이션 × 11 행위자 매트릭스(7행) + 계약 대조 / 접근 회수 3종 × 대상 상태 8 + 복귀 / HEAD·OPTIONS / 저장 위치·해시 비노출(500 포함) | 11 | 11 통과 |
| `Phase6UploadAttackSecurityTest` | 파트 헤더 파일명 해석 17 / 분류 관찰 / Content-Disposition 문법 15 × 2 / 다형식 9 / 바이트 경계 23 / CSRF 7 / **P6-S-01 재현(검토 때 현재 동작) → P6-FIX-B1 이 회귀로 뒤집음**(`#p6s01DeletedAttachmentBytesLeaveTheDiskOnceTheDeletionCommits`) / 로그 카나리 | 8 | 8 통과 |
| `Phase6UploadHttpSecurityTest`(실제 Tomcat) | 413·400 의 존재 비노출(4 경로) / 임시 파일 정리 13 경로 / 연결 종료 관찰 / 파트 헤더 모양 10 / 이상한 URL 11 + Range·조건부 / 쿼리·다른 세션 CSRF | 6 | 6 통과 |
| `Phase6NotificationSecurityTest` | 읽음 IDOR(요청자 4 × 대상 종류) / 접근을 잃는 다른 길(워크스페이스 제거·ADMIN 강등) + 보관 프로젝트 + 복귀 / CSRF 2 × 5 / 쿼리 엄격성 / 마감 작업 수신자 7 경우 | 5 | 5 통과 |
| `Phase6ActivitySecurityTest` | 접근 회수 3종 + OTHER·NONMEM × 대상 12 / 쿼리 판정이 접근보다 먼저 13 / 설명 카나리 / 스냅샷의 같은 프로젝트 불변식 | 4 | 4 통과 |
| `RealHttpBrowser`(도우미) | 실제 HTTP 브라우저 — MockMvc 세션 쿠키 이전, 원시 multipart 조각 | — | — |

기존 테스트와의 관계: 첨부의 OTHER·NONMEM 404 본문 동일성(활성·삭제·보관·보관 프로젝트)·업로드 공격 기본형(확장자 위장·SVG·RTLO·이중 확장자·경로 구분자·255자·빈 파일·파트 개수)·크기 경계(정확히 20MB·20MB + 1)·413 ↔ 경로 404 순서·개수 상한 경쟁·원자성, 알림의 기본 IDOR·제거 1경로·dedupe 경쟁·원자성·마감 경계 시간대, 활동 이력의 OTHER·NONMEM·`cause`·정렬은 구현 작업자 테스트가 이미 덮는다 — 이번 클래스는 빈 곳(제거된·나간 이전 업로더·강등된 ADMIN·참여자 VIEWER·암묵 MANAGER 열, HEAD·OPTIONS, 500 의 저장 위치, 파트 헤더 해석·인코딩 단어, 헤더 문법, 다형식·UTF-8·OOXML 경계, 쿼리·다른 세션 CSRF, 읽을 수 없는 Task 의 413 동일성, Tomcat 임시 디렉터리, 이상한 URL, 디스크 상한, 알림 IDOR 의 대상 종류·다른 회수 경로·보관 프로젝트, 마감 작업의 이전 담당자, 활동 이력의 회수 3종·다른 종류 ID·쿼리 순서·스냅샷 불변식·설명 DB 카나리, 로그)을 채웠다.

## P6-5. 가드 깨뜨려 보기 (D-030, 테스트 전략 §14.2)

worktree 안에서 실행기가 파일의 원래 바이트를 저장한 뒤 최소 변경(표식 `GUARD-BREAK Gn`) → 대상 테스트 클래스만 실행 → 결과(JUnit XML) 기록 → 원래 바이트로 되돌린다(sha1 비교). G3a·G4a·G17 은 **한 층만** 부수면 다른 층이 막는지 보려고 일부러 나눴다(녹색 = 다층 방어 확인 — 약점 아님). F1 은 가드가 아니라 **권고 수정안을 임시로 넣어 본 것(FIX-PROBE)** — 재현 테스트(현재 동작 단언)가 빨강이 되면 그 수정이 결함을 없앤다는 뜻이고, 함께 돌린 기존 테스트가 녹색이면 다른 동작을 깨지 않는다는 뜻이다. 최종 검증은 `./gradlew clean build`(되돌린 뒤 증분 빌드의 함정 회피).

| # | 가드 (파일 — 무엇을 막는가) | 부순 방법 | 빨강이 된 테스트 | 실패 지점 = 기대? |
|---|---|---|---|---|
| G1 | `AttachmentReader.locate` — 첨부 경로의 읽기 판정은 **요청자** 기준 | 업로더 기준으로 판정 | `Phase6AttachmentAccess…` 6(미리보기 PNG·PDF·다운로드 행에서 OTHER·NONMEM 이 200, 남의 것 삭제가 404 대신 403, 복귀 단계, HEAD 32건) | 예 |
| G1b | `AttachmentQueryService.listByTask` — 목록의 Task 읽기 판정 | 판정 줄 주석 | `…Access…` 2(M-26 — 읽을 수 없는 사람이 목록 200, 접근 회수의 목록 셀) | 예 |
| G2 | `AttachmentContentService.openPreview` — 권한(404)이 형식(422)보다 먼저(TS-10) | 형식 판정을 읽기 판정 앞으로 | `…Access…` 2("TS-10 PDF" 행 — 읽을 수 없는 사람이 422, 회수된 업로더의 PDF 미리보기) | 예 |
| G3a | `AttachmentService.delete` — 남의 첨부는 MANAGER(잠그기 전 판정) | MANAGER → MEMBER | **없음 — 녹색** | 예 — 다층 방어: 트랜잭션 안 `requireWritable(MANAGER)` 가 403 을 유지 |
| G3b | 같은 곳 — 두 판정 모두 | + `requireWritable` 최소 역할 MEMBER | `…Access…` 1(M-33 — MEMBER 가 남의 첨부를 204 로 지움) | 예 |
| G4a | `AttachmentService.uploadToTask` — MEMBER 이상(잠그기 전 판정) | MEMBER → VIEWER | **없음 — 녹색** | 예 — 다층 방어: 트랜잭션 안 `requireWritable(MEMBER)` 가 403 + 옮긴 파일 정리(저장 파일 수 불변까지 단언이 녹색) |
| G4b | 같은 곳 — 두 판정 모두 | + 트랜잭션 최소 역할 VIEWER | `…Access…` 1(M-29 — VIEWER·참여자 VIEWER 업로드 201) | 예 |
| G5 | `AttachmentContentResponses` — CSP `sandbox; default-src 'none'` | 헤더 줄 주석 | `…Access…` 5 + `Phase6UploadAttack…` 3(계약 헤더 검사·CSP 단언) | 예 |
| G5b | 같은 곳 — RFC 5987 퍼센트 인코딩 | 인코딩 없이 `filename="<이름>"` | `…UploadAttack…` 2(헤더 문법 90건·다형식) | 예 |
| G7 | `FileTypePolicy` ③ — 확장자 ↔ 판별 형식 일치 | 아는 확장자면 형식 무관 | `…UploadAttack…` 1(바이트 경계 11건 — `types-only.docx`·`two-families.docx` 등 201) | 예 — `html-png.png` 415 는 ①(허용 목록 — PNG 바이트가 섞여 텍스트도 아님)이 지켜 녹색 |
| G8 | `FileKindDetector.isUtf8WithoutNul` — 서로게이트(ED A0..BF) 금지 | 상한 9F → BF | `…UploadAttack…` 1(`surrogate.txt` 201) | 예 |
| G9 | `FileKindDetector.classifyZip` — OOXML 은 계열 정확히 하나 | `!= 1` → `< 1` | `…UploadAttack…` 1(`two-families.docx` 201) | 예 |
| G10 | `HeaderOnlyCsrfTokenRequestHandler` — 토큰은 헤더로만(D-012a) | 헤더가 없으면 `_csrf` 파라미터 | `…UploadAttack…` 1 · `Phase6Notification…` 1 · `Phase6UploadHttp…` 1(쿼리·폼 `_csrf` 가 통과 — MockMvc·실제 Tomcat) | 예 |
| G11 | `NotificationService.markRead` — 지금 볼 수 있는 알림만 | 접근 판정 제거 | `…Notification…` 2(숨은 알림 읽음 204 — 접근 회수·IDOR) | 예 — 첫 실행은 204 빈 본문의 JsonPath 예외로 빨강이라 단언을 null 안전하게 고쳤고(`903b2bc`), 다시 부숴 그 단언에서 빨강 확인 |
| G12 | `JdbcNotificationRepository.where` — 목록·수의 접근 필터 | 프로젝트 조건 무력화 | `…Notification…` 1(10건 — 목록·`totalElements`·미읽음 수·제목) | 예 |
| G13 | `JdbcNotificationRepository.markAllRead` — 모두 읽음의 접근 필터 | 프로젝트 조건 무력화 | `…Notification…` 1(숨은 알림이 읽음이 됨) | 예 |
| G14 | `JdbcNotificationRepository.findOwned` — 본인 알림만 | 수신자 조건 무력화 | `…Notification…` 1(남의 알림 읽음 204) | 예 — `read_at` 은 그대로(UPDATE 의 수신자 조건 — 다층 방어)지만 응답이 404 가 아니라 204 |
| G15 | `TaskQueryService.activities` — 활동 이력의 읽기 판정 | 판정 블록 제거 | `Phase6Activity…` 1(25건 — 외부인 200) | 예 |
| G16 | `TaskActivityController` — 쿼리 판정이 접근보다 먼저 | 접근 판정을 정렬 판정 앞으로 | `…Activity…` 1(8건 — 외부인의 정렬 오류가 404) | 예 |
| G17 | `TaskService.recordUpdates` — 설명 변경은 값 없이(D-044) | 이전·이후 본문을 넘김 | **없음 — 녹색** | 예 — 다층 방어: `TaskActivityRecorder.updated` 가 DESCRIPTION 값을 강제로 null |
| G17b | G17 + `TaskActivityRecorder.updated` | 두 층 모두 값을 넘김 | `…Activity…` 전체(`@BeforeAll` 의 설명 PATCH 가 500) | 예 — 세 번째 층 DB CHECK `ck_task_activities__description_without_values` 가 본문 저장을 막는다(요청은 500) |
| G18 | `JdbcTaskQueryRepository.dueCandidates` — 보관 프로젝트 제외 | 조건 무력화 | `…Notification…` 1(보관 프로젝트 Task 에 `TASK_DUE_SOON`) | 예 |
| G19 | `LocalFileStorage` — 옮기지 않은 임시 파일 삭제 | 지우지 않음 | `…UploadHttp…` 3 · `…UploadAttack…` 2(`.staging` 잔여 16건 등) | 예 |
| G20 | `application.yml` `spring.servlet.multipart.resolve-lazily: false` | true | `…UploadHttp…` 3(UUID 아닌 경로가 413 대신 404 — 존재 비노출 비교·임시 파일·파트 헤더) | 예 |
| G21 | `GlobalExceptionHandler.handleUnexpected` — 500 은 고정 문장 | 예외 메시지를 `detail` 에 | `…Access…` 1(저장 파일이 사라진 500 의 `detail`) | 예 |
| G22 | `GlobalExceptionHandler.handleMultipartException` — 깨진 multipart 400 | 400 → 500 | `…UploadHttp…` 3 · `…UploadAttack…` 2 | 예 |
| F1 | **FIX-PROBE** P6-S-01 — 소프트 삭제가 커밋된 뒤 바이너리 삭제(`TransactionSynchronization.afterCommit`) — P6-FIX-B1 이 같은 방식으로 고쳤다(`52afe8d`) | 권고안 임시 적용 | `…UploadAttack…` 1(`p6s01…` — 디스크에 남은 지운 파일 105 → 0: 재현이 사라짐). 함께 돌린 `com.taskflow.attachment.*` 14 클래스 187 테스트·`Phase6AttachmentAccess…` 11 녹색 | 예 — 권고 ①이 "지우고 다시 올리기" 경로를 없애고 기존 동작을 깨지 않는다 |

## P6-6. 실행 결과

| 명령 | 결과 |
|---|---|
| `cd apps/api && ./gradlew test --tests 'com.taskflow.security.*'` (시작 기준 `c10b20d`) | 544 tests, 0 failures(18 클래스, BUILD SUCCESSFUL 38 s) |
| 같은 명령(최종 — 새 5 클래스 포함) | **578 tests, 0 failures, 0 errors, 0 skipped**(23 클래스 — 새 34: 첨부 권한 11·업로드 공격 8·실제 HTTP 6·알림 5·활동 이력 4, BUILD SUCCESSFUL 40 s). 재현 테스트 1개(P6-S-01)·관찰 2개는 현재 동작을 단언한 녹색 |
| 가드 깨뜨려 보기 27회 + G11 재확인 1회(위 표) | 가드 26 중 23 이 기대한 단언에서 빨강 + 3 녹색(G3a·G4a·G17 — 한 층만 부숴 다층 방어 확인), FIX-PROBE F1 빨강(재현이 사라짐)·함께 돌린 첨부 테스트 녹색. 원복: sha1 17/17 OK + `TaskActivityRecorder` `git diff` 0, `GUARD-BREAK`·`FIX-PROBE` 0, `git diff -- apps/api/src/main` 비어 있음 |
| `cd apps/api && ./gradlew clean build` (원복 뒤 최종) | **1,747 tests, 0 failures, 0 errors, 0 skipped**(169 스위트, BUILD SUCCESSFUL 1m 53s) — ArchUnit·계약 드리프트·마이그레이션 포함, 의도된 빨강 없음 |
| 스크래치 탐색·측정 3종(커밋하지 않음 — `p6-t06/probes/`) | P6-2·P6-3 의 수치·관찰: 파일명 헤더 25종·형식 43종·HEAD/OPTIONS·쿼리 24종(MockMvc), 파트 헤더 11종·URL 13종·임시 파일·요청 상한 초과(실제 Tomcat), 마감 작업 N = 2k / 10k / 20k / 40k |
| `cd apps/web && npm audit --omit=dev --audit-level=high` | found 0 vulnerabilities |
| `cd apps/web && npm audit` | 15 moderate — `minimatch` GHSA-g3hv-75wg-m249 하나(개발 도구) |
| OSV `querybatch`(Gradle `runtimeClasspath` 87·`testRuntimeClasspath` 157 패키지) | `org.mariadb.jdbc:mariadb-java-client` 3.5.10 권고 4건, 그 밖 0 → P6-S-03 |

## P6-7. 의존성

- Phase 6 는 의존성을 바꾸지 않았다(`23b1c4f`(Phase 5 게이트)`..c10b20d` 에서 `apps/api/build.gradle`·`apps/web/package.json`·`apps/web/package-lock.json` 변경 0).
- 프런트 운영 의존성: `npm audit --omit=dev --audit-level=high` → found 0 vulnerabilities(2026-11-02).
- 프런트 개발 의존성: 전체 `npm audit` → moderate 15 — Phase 4·5 와 같은 권고 1개(`minimatch` GHSA-g3hv-75wg-m249 — eslint·typescript-eslint·@redocly/openapi-core 개발 도구, 운영 번들 없음, D-063 기록대로 Phase 8).
- 백엔드(Java): **처음으로 확인했다**(Phase 2~5 는 미검증) — 로컬 SCA 도구(osv-scanner·trivy·grype·dependency-check)가 없어 OSV 공개 API(`api.osv.dev/v1/querybatch` — 무료, 보낸 것은 Maven 좌표 `group:artifact:version` 뿐)로 `./gradlew dependencies` 의 `runtimeClasspath` 87·`testRuntimeClasspath` 157 패키지를 조회했다(2026-11-02, 스크래치 `p6-t06/osv_query.py`·`osv-*.json`). 결과: **`org.mariadb.jdbc:mariadb-java-client` 3.5.10 에 권고 4건 → P6-S-03**, 그 밖 0건(Spring Framework 7.0.10·Security 7.1.2·Session 4.1.1·Tomcat 11.0.27·Jackson 3.1.7·Flyway 12.4.0·Logback 1.5.38·SnakeYAML 2.6 등). 한계: OSV 에 없는 권고, 도달 가능성 분석, Gradle 플러그인·빌드 도구 클래스패스는 보지 않았다(UNVERIFIED).

## P6-8. 검증하지 못한 범위·남은 위험

- **P6-S-01 의 운영 영향**: 실제 디스크 크기·업로드 대역폭·저장소와 DB 의 볼륨 배치는 배포 단계에서 정해진다 — 디스크가 찬 뒤의 동작(파일 이동 실패 500, DB 쓰기 실패)은 재현하지 않았다(UNVERIFIED).
- **P6-S-02 의 운영 규모**: 측정은 테스트 DB(Testcontainers, 사용자 수 적음 — `users` 조인이 BNL)에서 4만 Task 까지. 수십만 건·여러 테넌트 분포·스케줄러 스레드 경합은 재지 않았다(PLAUSIBLE).
- **이미지 디코드 폭탄(U-11)**: 치수 상한 없음(D-073 수용) — 서버는 디코드하지 않는다. 브라우저 쪽 영향은 재지 않았다(UNVERIFIED, Phase 8 재검토).
- **악성 내용**: ZIP·OOXML 내용·PDF 스크립트는 검사하지 않는다(설계 — ADR-008 §3.10 운영 과제).
- **느린 업로드(slowloris)·동시 업로드의 스레드 고갈**: Tomcat 스레드 200·연결 시간 제한 기본값 — 앞단(nginx) 없이 재지 않았다(UNVERIFIED, Phase 8).
- **파일 이동 ↔ 커밋 사이 프로세스 종료의 고아 파일**(D-076 남긴 위험), **커밋 응답 유실 시 정리로 파일이 지워져 메타데이터만 남는 경우**(드라이버가 커밋 성공을 실패로 보고할 때 — 이론상, 재현 안 함): 둘 다 UNVERIFIED.
- **알림 수신자 규칙의 댓글 경로**: `CommentCreated` 는 테스트에서 직접 발행했다 — collaboration 의 실제 발행(작성자 = 세션, 부모 작성자, 프로젝트 ID 일치)은 2단계에서.
- Java 의존성 CVE 의 도달 가능성 분석, 다중 인스턴스(스케줄 중복 — dedupe 로 안전하나 비용 2배), 세션 쿠키 심기는 앞 단계와 같이 범위 밖/미검증.

### 2단계(댓글 — P6-T02 병합 뒤)에서 볼 것
1. 댓글 4 오퍼레이션 + `uploadCommentAttachment` 매트릭스(M-20 ~ M-25·M-30·M-31 — 작성자 = 세션, 수정은 작성자만(MANAGER 도 403), 삭제는 작성자 또는 MANAGER, 이미 삭제된 댓글 204 — D-048 A-17), 경로에 프로젝트가 없는 `/comments/{id}`·`/comments/{id}/attachments` IDOR(대상 상태 전부 × 무작위 UUID 필드 단위), 댓글 첨부 업로드의 판정 순서(본문 400·413·415 → 404 → 403 → 409 `COMMENT_DELETED` → 422 댓글 10·Task 100)와 413 ↔ 404 순서.
2. 댓글 삭제 연쇄: `task_comments.body IS NULL`·첨부 소프트 삭제·활동 이력과 감사 로그에 본문 카나리 없음(TS-11·D-046), **삭제된 댓글 첨부의 파일명이 이력에 남는 것**(관찰 4)과 그 바이트(P6-S-01 과 같은 성격 — `softDeleteByComment`).
3. `CommentCreated` 의 실제 발행값(작성자·부모 작성자·프로젝트) — 남의 Task 에 답글·다른 Task 의 부모 댓글(422 `INVALID_PARENT_COMMENT` + 복합 FK)로 알림 수신자를 조작할 수 있는지, 삭제된 부모에 답글 409, 대댓글 500 상한(L-13) 경쟁.
4. 댓글 본문의 XSS 는 프런트(텍스트 렌더링 — D-024) — E2E-10 확인, 서버는 본문을 그대로 저장·반환하는지(정규화·잘림 없음)와 10,000자 경계(코드 포인트).
5. 댓글 목록의 N+1(첨부 `listByComments` 한 문장)·대댓글 페이지 상한 남용.

→ 2단계 결과는 아래 P6-9.

---

## P6-9. 2단계 — 댓글·댓글 첨부 (반증형, P6-T06 2단계)

> 작성: security-reviewer (P6-T06 2단계 — 앞 검토자의 탐색을 이어받음) · 2026-11-02 · 기준 커밋 `49f277f`(main — P6-T02 collaboration 병합 뒤, 녹색) → main `5987266`(P6-FIX-B1 — P6-S-01·P6-S-03 조치) 위로 리베이스해 가드 전부와 전체 빌드를 다시 돌렸고, 마지막에 main `0940722`(D-079 문서·E2E teardown — `apps/api/src/main` 변경 0 이라 가드는 다시 돌리지 않음) 위로 한 번 더 리베이스해 전체 빌드를 확인했다 · git worktree `worktree-agent-a9517edd71f0e8963` · 방식: 반증 — `.claude/skills/taskflow-security-review`.
> 근거 결정: D-010, D-012·D-012a, D-013·D-044, D-018, D-020, D-024, D-025, D-026, D-027, D-033, D-045, D-046, D-048 A-01·A-04·A-17·A-23, D-049, D-063, D-069, D-073, D-075, D-076, D-077, D-078, ADR-008 §6, ADR-012 §3.3.
> 운영 코드는 고치지 않았다 — 가드 깨뜨려 보기(리베이스 전 22회 + 재확인 3회, 리베이스 뒤 가드 22 + FIX-PROBE 1 = 23회 전부 다시)의 임시 변경은 실행기(스크래치 `p6-t06/s2-guard_break.py`)가 원래 바이트로 되돌렸고 끝에 대상 15개 파일이 시작 전과 같음(`shasum -c` 15/15 OK — 리베이스 전·뒤 각각), `GUARD-BREAK`·`FIX-PROBE` 표식 0, `apps/api/src/main` 의 작업 트리 차이가 비어 있음을 확인했다. 구현 작업자의 `collaboration.*IntegrationTest` 12개(매트릭스 8열·경로 없는 IDOR·CSRF 헤더 없음·multipart `_csrf`·작성의 서버 소유 필드 10개·본문 경계·잠금 오라클·경쟁 9종·알림·삭제 카나리·정상 경로 DEBUG 로그)는 코드로 읽고 전체 빌드에서 녹색을 확인했으며 **되풀이하지 않고 빈 칸만** 새 클래스 3개로 쳤다(기존 테스트·`SecurityWorld`·`RealHttpBrowser` 는 손대지 않음). 1단계 끝의 `49f277f`(앞 검토자 — `Phase6AttachmentAccessSecurityTest` 에 `uploadCommentAttachment` 5행)는 그대로 믿지 않고 실제 HTTP 순서 테스트로 보탰다.
> 탐색 결과 두 가지를 다시 확인했다: 이번 첫 DEBUG 전수의 "CSRF 토큰은 남지 않는다"는 로그인 뒤 회전한 토큰을 카나리로 써서 생긴 착오였다(`GET /auth/csrf` 응답에 남는다 — P6-S-05에 넣었다). 앞 검토자 탐색의 "짝 없는 서로게이트가 `?` 가 된다"는 MockMvc 가 테스트 쪽 Java 문자열을 UTF-8 로 바꿀 때도 같은 일이 생겨 가공물일 수 있었다 — JSON 이스케이프 원문으로 다시 보내 서버의 동작임을 확인했다(P6-S-06).

### P6-9.1 검토 범위 — 댓글 4 오퍼레이션 + `uploadCommentAttachment` + 알림 생성 사건

| 묶음 | 오퍼레이션 (필요한 역할 — 계약 설명·D-013·D-044) |
|---|---|
| collaboration (4) | `listComments`(`/tasks/{id}/comments`, 읽기 — M-20, 최상위 페이지 + 대댓글 전부) · `createComment`(VIEWER 이상 — M-21, 답글의 부모는 같은 Task 의 최상위 댓글) · `updateComment`(**경로에 프로젝트 없음** `/comments/{id}`, 작성자만 — MANAGER 도 403, M-22·M-23) · `deleteComment`(`/comments/{id}?version=`, 작성자 또는 유효 MANAGER, 이미 삭제면 204 — M-24·M-25) |
| attachment (1) | `uploadCommentAttachment`(`/comments/{id}/attachments`, 그 댓글 작성자만 — VIEWER 작성자 포함, M-30·M-31, D-076 판정 순서) |
| 사건 | `CommentCreated` → `COMMENT_REPLIED`(부모 작성자)·`TASK_COMMENTED`(담당자·참여자) — 실제 발행(1단계는 테스트에서 직접 발행했다) |

코드 검토: collaboration 모듈 전부(`CommentService`·`CommentQueryService`·`CommentAttachmentService`·`CommentReader`·`CommentErrors`·`CommentViews`·`Comment`·`CommentPolicies`·`JdbcCommentRepository`·`CommentController`·`CommentRequests`·`CommentResponses`·`CommentCreated`), `task.application.TaskComments`·`JdbcTaskCommentLockRepository`, `notification.application.CommentNotificationListener`, `attachment.application.AttachmentService#storeForComment/softDeleteByComment`, `identity.presentation.rest.AuthRequests`·`IdentityResponses`, `shared.presentation.web.JsonInputConfiguration`, `GlobalExceptionHandler`, `application.yml`(logging·multipart), 스키마 V8(`task_comments`), 프런트 `features/comments/*`(읽기만 — 본문은 `{comment.body}` 텍스트, `dangerouslySetInnerHTML`·`innerHTML` 0, 페이지 크기 20).

### P6-9.2 가설별 판정

| # | 가설 (반증 시도) | 판정 | 근거(테스트) |
|---|---|---|---|
| 1 | 권한 매트릭스 — 댓글 4 오퍼레이션 × **13열**(ANON·OTHER·NONMEM·프로젝트에서 제거된/워크스페이스에서 제거된/ADMIN 에서 강등된 이전 작성자·VIEWER·참여자 VIEWER·MEMBER·VIEWER 로 강등된 MANAGER·MANAGER·WS_ADMIN·WS_OWNER), 상태 + 코드·대조군·부작용 없음(댓글 행·첨부·알림·삭제 감사)·404 = 무작위 UUID 필드 단위 | **결함 없음** | `Phase6CommentAccessSecurityTest#everyCommentOperationAnswersEveryActorAsTheMatrixSays`(7행 × 13열 = 91셀) + `#theMatrixCoversEveryImplementedCommentOperation`(계약의 Phase 6 implemented collaboration 4 ⊆ 행, 행 이름 = 실제 요청의 오퍼레이션). 접근을 잃은 이전 작성자는 **자기 댓글도** 404(§6.2 각주 ²), VIEWER 로 강등된 MANAGER 는 자기 댓글 수정·삭제 2xx·남의 댓글 삭제 403(매 요청 판정), 참여자 VIEWER = VIEWER(D-020), 암묵 MANAGER 는 남의 댓글 삭제 204·수정 403 |
| 2 | 접근 회수 × 대상 상태 × **같은 세션**의 즉시 반영(양방향) — 제거·나감·ADMIN 강등 뒤 자기 활성 댓글·자기 답글·자기가 지운 댓글·보관 Task 의 자기 댓글·남의 댓글·남의 부모에 수정·삭제·첨부, 그 Task 의 목록·작성·답글 | **결함 없음** | `#losingAccessByAnyRouteHidesEveryCommentStateLikeARandomIdAndReturningRestoresItAtOnce` — 3경로 × (댓글 6 × 3 + Task 2 × 3) = 72셀이 무작위 UUID 와 같고 부작용 0. 복귀(VIEWER 로 재가입·워크스페이스 재가입·ADMIN 복귀) 다음 요청부터: 목록 200·자기 것 수정 200·첨부 201(VIEWER 작성자 — D-044)·남의 것 수정 403·지운 댓글 재삭제 204·보관 Task 409·남의 것 삭제(ADMIN 만 204) |
| 3 | 알림 수신자 조작(`CommentCreated`) — 남의 부모(같은 프로젝트의 다른 Task·다른 워크스페이스·답글인 부모)·삭제된 부모·보관 Task 로 답글을 시도해 부모 작성자에게 "답글" 알림을 쏘기, 행위자·프로젝트 위조 | **결함 없음** | `#commentNotificationsReachOnlyThePeopleTheCommentConcerns` — 거부(422 = 없는 부모와 같은 problem·409)는 누구에게도 알림 0·댓글 0. 정상 답글 = 부모 작성자 `COMMENT_REPLIED` 1 + 담당자·참여자 `TASK_COMMENTED` 1, 행위자 자신 0, 담당자가 쓰면 담당자 제외, 알림 행의 행위자·프로젝트·Task 는 서버 값. 제거된 부모 작성자에게도 행은 생기지만(ADR-012 §3.3 — 생성 때 권한 검사 없음) 목록·미읽음 수·제목에 없고 복귀하면 보인다. 다층 방어: 부모 정책만 부수면 잠금 조회의 Task 조건이 422 를 지키고(C5a 녹색), 둘 다 부수면 DB 복합 FK `fk_task_comments__task_comments__parent` 가 막는다(C5b — 500) |
| 4 | 삭제 표면(D-046·D-048 A-17) — MANAGER 가 남의 댓글(첨부·답글 있음)을 지운 뒤 목록·DB·첨부 미리보기/다운로드/목록·**디스크**·활동 이력·알림·감사에 본문·첨부가 남는가, 삭제한 사람이 드러나는가 | **결함 없음** + 관찰 1 | `#deletingACommentLeavesOnlyTheContractPlaceholderOnEverySurface` — 자리 표시(`body=null`·`attachments=[]`·작성자 남음 — 계약), `deletedBy` 키 없음·삭제자 ID 없음, 답글 본문 그대로, 첨부는 작성자·MANAGER·VIEWER 모두 무작위와 같은 404·목록에 없음, 그 첨부의 파일은 커밋 뒤 디스크에서 사라지고 같은 Task 의 다른 첨부 파일은 남음(P6-S-01 조치 — FIX-B1 의 연쇄 테스트가 보지 않는 MANAGER 경로, C20), 본문 카나리는 응답 3종·DB·감사 어디에도 없음, 알림은 댓글 ID 만. 지운 뒤 수정·첨부·답글 409 `COMMENT_DELETED`, 재삭제 204·감사 1건. 파일명은 활동 이력에 두 번(관찰 1) |
| 5 | CSRF 우회 — 실재 대상(자기 Task·자기 댓글) × 쓰기 4종 × `?_csrf=` 쿼리·폼 본문 `_csrf`·**다른 세션의 토큰**·틀린 토큰 | **결함 없음** | `Phase6CommentInputSecurityTest#csrfTokensCountOnlyInTheHeaderAndOnlyForTheirOwnSession` — 14 시도 모두 403 `CSRF_INVALID`·댓글/첨부 변경 0, 대조군(자기 토큰 헤더) 201·200·201·204(C15). 헤더 없음·multipart `_csrf` 는 구현 작업자 `CommentAccessIntegrationTest#writesWithoutTheCsrfHeaderAreRejectedWithoutEffect` |
| 6 | 서버 소유 필드(대량 할당) — **수정**으로 부모·Task·작성자·삭제·시각·첨부·답글·id 바꾸기(답글을 다른 부모·다른 Task 로 옮기기), 작성의 나머지 필드 | **결함 없음** + 관찰 2 | `#serverOwnedFieldsCannotBeWrittenThroughEditOrCreate` — 수정 13필드·작성 4필드 모두 그 위치의 400 `UNKNOWN_FIELD`, 댓글·부모 그대로. JSON 중복 키는 마지막 값(관찰 2 — `#observationDuplicateJsonKeysTakeTheLastValue`) |
| 7 | 본문 경계·정규화 — 결합 문자(NFC 로 합치는가)·공백 코드 포인트뿐·보이지 않는 비공백·제어 문자·RTLO | **결함 없음**(원문 그대로 — D-077) + 관찰 5 | `#bodiesAreStoredExactlyAsSentAndCountedInCodePoints` — e + U+0301 5,000쌍(10,000 코드 포인트) 201·그대로(합치지 않음), 10,002 → 400 `TOO_LONG`, 공백 7종 400 `REQUIRED`, ZWSP·ZWJ·RTLO·WJ·한글 채움 문자만 201, NUL·ESC·CR·LF·TAB·DEL·RTLO 섞인 본문이 응답·DB 와 같다(응답은 Jackson 으로 읽음 — 관찰 8). 빈 본문·10,001자·이모지 경계는 구현 작업자 테스트 |
| 8 | 짝 없는 서로게이트 — 검증한 값과 저장한 값이 같은가 | **P6-S-06 (LOW, CONFIRMED)** | 아래 P6-9.3 |
| 9 | 강제 변환·깨진 JSON(탐색) — `parentCommentId` 빈 문자열·공백·중괄호·대시 없음·숫자·객체, 본문 배열·객체·불리언, 꼬리 쓰레기·끝 쉼표·주석·작은따옴표·NaN·최상위 배열, `version` 문자열·소수·`0e0`·불리언·null·−1·2^63 | **결함 없음** | 스크래치 탐색(커밋 안 함 — `p6-t06/s2-probe.txt`): 모두 400(500 없음), `version` 2^63−1 은 409, 대문자 UUID 부모는 같은 부모로 201(D-049). D-063 의 엄격 JSON 이 댓글에도 적용된다 |
| 10 | 댓글 첨부의 413·깨진 multipart 400·형식 415 와 404·403·409 의 순서(D-076·D-077) — 있지만 읽을 수 없는 댓글·작성자가 아닌 댓글·지운 댓글을 크기·구조·형식으로 캐기, 실제 Tomcat | **결함 없음** | `Phase6CommentHttpSecurityTest#commentAttachmentSizeStructureAndTypeErrorsAnswerTheSameForEveryComment` — 6경로(자기·남의·지운 자기·다른 워크스페이스·없는·UUID 아님)에서 413·400 이 필드 단위로 같고 415 는 UUID 아닌 경로(경로 형식 404 가 먼저)만 다름, 멀쩡하면 201·403·409·404 = 404, 첨부 행은 201 하나, Tomcat 임시 파일·`.staging` 0(C13·C14) |
| 11 | Task 첨부 100 상한의 **경로 간 경쟁**(D-049 "댓글 첨부 포함") — Task 첨부(MEMBER)·VIEWER 의 자기 댓글 첨부·MEMBER 의 자기 댓글 첨부를 99에서 동시에 | **결함 없음** | `Phase6CommentInputSecurityTest#theTaskAttachmentLimitHoldsAcrossTaskAndCommentUploadsUnderRace` — 4라운드 모두 201 하나·422 `LIMIT_EXCEEDED` 둘·500 없음·살아 있는 첨부 100(C16·C17). 댓글 하나의 10 경쟁·대댓글 500 경쟁(L-13)·부모 삭제 경쟁은 구현 작업자 `CommentAttachmentRaceIntegrationTest`·`CommentReplyLimitIntegrationTest`(코드 확인 + 녹색) |
| 12 | 목록 한 페이지의 크기 — 페이지(≤ 100) × 대댓글 전부(≤ 500) × 본문(≤ 10,000)이 응답·메모리를 묶는가 | **P6-S-04 (MEDIUM, CONFIRMED — 측정)** | 아래 P6-9.3 |
| 13 | 로그 — `org.springframework.web` 등을 DEBUG 로 켰을 때 비밀번호·토큰·세션·본문이 남는가(D-077 남긴 위험의 판정) | **P6-S-05 (LOW, CONFIRMED)** — 받아들여진 요청은 결함 없음 | 아래 P6-9.3 · 기준선 `#acceptedSecretsStayOutOfDebugLogs`(`org.springframework` 전체·`com.taskflow` DEBUG 에서 가입·로그인·변경·재설정·댓글 작성/수정/답글의 비밀번호·토큰·살아 있는 세션 ID·쿠키·본문 0 — C18·C19) · 관찰 `#observationRotatedSessionIdsReachSecurityDebugButAreAlreadyDead` |
| 14 | 잠금 오라클 — 남의 부모·읽을 수 없는 댓글 행의 잠금을 기다리게 해 존재를 캐기 | **결함 없음**(구현 작업자 테스트로 확인) | `collaboration.CommentLockIntegrationTest#foreignParentRowsAreNotLockedBeforeMembershipIsConfirmed`·`#unreadableRowsAreNotLockedBeforeAccessIsConfirmed` 코드 확인 + 전체 빌드 녹색. 코드: 부모 후보는 잠그지 않는 읽기로 판정 뒤 Task 로 범위를 묶은 행만 잠근다(`CommentService.lockParentForReply`) |
| 15 | 본문의 XSS — 서버가 바꾸거나 화면이 HTML 로 그리는가 | **결함 없음**(서버·코드) / 화면 E2E 는 이번에 안 돌림 | 서버는 원문 그대로(가설 7), 프런트는 `{comment.body}` 텍스트 렌더링·`dangerouslySetInnerHTML` 0(검색). E2E-10 은 Queen 지시로 실행하지 않음 — UNVERIFIED(화면) |
| 16 | 목록의 N+1·쿼리 판정 순서 — 댓글·첨부 수에 비례하는 문장, 정렬·페이지 오류로 읽을 수 없는 Task 의 존재 캐기 | **결함 없음** | `collaboration.CommentSqlStatementCountIntegrationTest#listComments`(문장 수가 결과 행 수와 무관 — 첨부는 `listByComments` 한 문장, 코드 확인 + 녹색). 정렬·페이지 오류는 접근 판정보다 먼저 400 이라 읽는 사람·외부인·없는 Task 에 같다(README §2.2 — 1단계 활동 이력과 같은 순서, 앞 검토자 탐색 `probe-comment.txt`), `page=2^31−1` 은 200 빈 페이지(넘침 없음 — 탐색) |

### P6-9.3 결함 표

| ID | 심각도 | 판정 | 위치(파일:줄) | 재현 테스트 | 재현 절차 | 권고 수정 | 소유 |
|---|---|---|---|---|---|---|---|
| P6-S-04 | MEDIUM | **조치됨**(P6-FIX-B2 `4aaa70a` — 대댓글 미리보기 5건 + `replyCount` + `listCommentReplies`, P6-9.10) · 검토 때 **CONFIRMED**(측정 — 증폭) / 운영 OOM 은 힙·동시 요청에 달려 **PLAUSIBLE** | `apps/api/src/main/java/com/taskflow/collaboration/application/CommentQueryService.java:39-61`(`listByTask` — 페이지의 최상위 댓글마다 대댓글 **전부**를 붙인다), `apps/api/src/main/java/com/taskflow/collaboration/infrastructure/persistence/JdbcCommentRepository.java:176-191`(`repliesOf` — 페이지의 최상위 ID 전부에 대한 대댓글을 본문과 함께 한 문장으로, 상한 없음 — 드라이버가 결과를 메모리에 모두 읽는다), `apps/api/src/main/java/com/taskflow/collaboration/presentation/rest/CommentController.java:82`(`size` ≤ 100), `apps/api/src/main/java/com/taskflow/collaboration/domain/CommentPolicies.java:17,20`(본문 10,000·대댓글 500). 계약 `listComments` 설명이 "대댓글 전체(최대 500)"를 요구한다 | `security.Phase6CommentHttpSecurityTest#p6s04OneListPageCarriesEveryReplyInFullSoItsSizeHasNoBound` — **현재 동작을 고정한 녹색**(고치면 "답글 전부·본문 전부" 단언을 뒤집는다). 측정은 스크래치(`p6-t06/s2-probes/Phase6S2HttpProbeScratchTest.java` — 수치가 기계에 달려 고정하지 않음) | 아무 가입자가 개인 워크스페이스(본인 OWNER — 다른 권한 불필요)의 Task 하나에 최상위 댓글 K 개 × 각 대댓글 500 × 본문 10,000자(한글 — UTF-8 3바이트)를 쓴다(쓰기 레이트 리밋 없음 — K=20 이면 POST 약 10,000건·업로드 약 300 MB). 그 뒤 `GET …/comments?size=K` 한 번이 K × 501 × 10,000자를 돌려준다. 실측(실제 HTTP 스트리밍·512 MB 테스트 JVM·두 번씩): K=1 **14.5 MB**·할당 86 MB·힙 정점 +85 MB·0.1 s / K=4 58 MB·337 MB·+137 MB·0.2 s / K=8 116 MB·672 MB·+251~294 MB·0.8~1.1 s / K=12 **174 MB·할당 1,008 MB·힙 정점 +380~388 MB**·1.3 s — 선형. 외삽: 화면 기본 `size=20` 이면 약 290 MB·할당 약 1.7 GB·힙 정점 약 +630 MB(512 MB 힙을 넘는다 — P5-S-04 의 OOM 과 같은 영역), `size=100` 이면 약 1.45 GB·할당 약 8.4 GB·정점 약 +3 GB·요청 하나 약 11 s. 몇 개를 동시에 보내면 운영 힙(배포 미정)도 고갈 → 전체 장애(요청 경로 — 백그라운드 작업이 아님). 공유 프로젝트에서는 VIEWER 도 만들 수 있고(D-013), 그 Task 를 여는 모든 구성원의 화면이 같은 응답을 받는다(Task 상세가 댓글 첫 페이지 `size=20` 을 받고 Task 를 저장할 때마다 다시 받는다 — D-075) | 응답 상한(D-048 A-04·D-069 P5-S-04 와 같은 원칙 — 데이터 상한이 아니라 응답 상한): ① `replies` 를 스레드당 앞 N 개(예: 20)로 자르고 `replyCount`·`repliesTruncated` 를 더해 나머지는 대댓글 페이지 오퍼레이션(예: `GET /comments/{id}/replies?page=`)으로 — 계약 변경(Queen 승인 → 계약 → 백엔드 → 프런트) ② 또는 한 응답의 댓글 수(최상위 + 대댓글) 상한(예: 1,000)과 `truncated` ③ `size` 상한만 낮추는 것은 부족(`size=20` 도 290 MB) ④ Phase 8 쓰기 레이트 리밋(댓글 작성)·사용자/워크스페이스별 쓰기 상한 ⑤ 대댓글 조회를 스트리밍(fetch size)으로 바꾸면 메모리 정점은 줄지만 일(DB·CPU·네트워크·브라우저)은 그대로라 ①·②가 본질. Phase 7 성능 시나리오에 "대댓글 가득 찬 스레드" 를 넣는다 | Queen(계약·상한) · solution-architect(계약) · backend(P6-T02 — collaboration) · frontend(대댓글 더 보기) · qa(Phase 7) |
| P6-S-05 | LOW | **조치됨**(P6-FIX-B2 `fce9dcf` — 두 로거 INFO 고정 + `CsrfTokenResponse.toString`, P6-9.10) · 검토 때 **CONFIRMED**(DEBUG 를 켰을 때의 기제) / 운영 노출은 로그 수준 변경·로그 열람이 전제라 **PLAUSIBLE** | Spring MVC 의 `ExceptionHandlerExceptionResolver`(DEBUG "Resolved [" + 예외 + "]" — `MethodArgumentNotValidException` 의 `rejected value […]`, `HttpMessageNotReadableException` 의 Jackson 메시지)·`HandlerMethod`(DEBUG "Could not resolve parameter …: " + 예외 메시지)·`RequestResponseBodyMethodProcessor`(DEBUG "Writing [" + 응답 `toString`(100자까지) + "]"). 앱 쪽: `apps/api/src/main/java/com/taskflow/shared/presentation/rest/GlobalExceptionHandler.java:40`(`ResponseEntityExceptionHandler` — 위 해석기로 처리된다), `apps/api/src/main/resources/application.yml:113`(`logging` 절 — 이 로거들의 수준을 고정하지 않는다), `apps/api/src/main/java/com/taskflow/identity/presentation/rest/IdentityResponses.java:16`(`CsrfTokenResponse` 가 `toString` 을 가리지 않는다 — 요청 record 들은 가린다), `apps/api/src/main/java/com/taskflow/identity/presentation/rest/AuthRequests.java:118-121`(재설정 토큰 1~128자 — 넘으면 값 전체가 거부 값) | `security.Phase6CommentInputSecurityTest#p6s05RejectedSecretsReachTheDebugWebLogVerbatim` — **현재 동작을 고정한 녹색**(고치면 "DEBUG 에 남는다" 단언을 뒤집는다 — 같은 테스트의 INFO 기준선은 그대로 녹색). 기준선 `#acceptedSecretsStayOutOfDebugLogs`, 관찰 `#observationRotatedSessionIdsReachSecurityDebugButAreAlreadyDead` | `org.springframework.web` 을 DEBUG 로 켜면(운영자가 환경 변수 `LOGGING_LEVEL_ORG_SPRINGFRAMEWORK_WEB=DEBUG` 등으로 — Actuator `loggers` 는 노출되지 않아 원격 변경은 안 된다, D-033; 어떤 프로필도 DEBUG 를 켜지 않는다) 다음이 원문으로 남는다: (a) 정책을 어긴 비밀번호 — 가입(8자 미만·64자 초과)·비밀번호 변경의 새 비밀번호·재설정 확정의 새 비밀번호 (b) 128자를 넘긴 재설정 토큰 — **진짜 토큰 뒤에 무엇이 붙은 값이면 진짜 토큰이 남고, 그 요청은 400 이라 토큰은 소비되지 않는다**: 테스트에서 로그에 남은 토큰으로 비밀번호를 바꾸고 로그인했다(30분 창 — 로그 열람자의 계정 탈취 경로, 다만 SPA 는 링크의 fragment 에서 토큰만 읽으므로 128자를 넘기려면 86자 이상이 붙어야 한다 — 드묾) (c) 깨진 JSON 의 토큰 근처 값(따옴표 없는 비밀번호 — `Unrecognized token '…'`)·문자열 자리의 숫자(`Cannot coerce Integer value (…)`) (d) 10,000자를 넘는 댓글 본문(D-046 "본문은 어떤 로그에도") (e) `GET /auth/csrf` 응답의 CSRF 토큰(= `XSRF-TOKEN` 쿠키 값 — D-033 의 "쿠키" 문면, 교차 출처 공격자에게는 쓸모없다 — D-012a). 받아들여진 요청의 비밀번호·토큰·살아 있는 세션 ID·쿠키·본문은 남지 않는다(요청 record 의 `toString` 가림 — 기준선). `org.springframework.security` DEBUG 의 "Changed session id from …" 는 **교체 전** ID 라 이미 무효(로그의 ID 로 재생 → 401 — 관찰 테스트). TRACE 는 더 넓다: `org.springframework.jdbc.core.StatementCreatorUtils` 가 모든 바인딩 값(댓글 본문·비밀번호 해시·재설정 토큰 해시)을 남긴다(탐색 — 댓글 본문 카나리 확인). "Writing […]" 은 Spring `LogFormatUtils` 가 DEBUG 에서 100자로 자르고 TRACE 에서는 자르지 않으므로 TRACE 에서는 응답 전체(첨부 파일명 — ADR-008 §6)가 남을 것으로 본다(코드로 추론 — 재지 않음, UNVERIFIED). 기본 INFO 에서는 위 어느 것도 없다(같은 테스트) | ① `application.yml`(모든 프로필 — 운영 logback 포함)에 `logging.level.org.springframework.web.servlet.mvc.method.annotation.ExceptionHandlerExceptionResolver: INFO` 와 `logging.level.org.springframework.web.method.HandlerMethod: INFO` 를 고정 — 자식 로거에 명시한 수준은 부모 `org.springframework.web` 을 DEBUG 로 켜도 바뀌지 않는다(FIX-PROBE F2: 재현 테스트가 빨강으로 바뀌고 기준선·`collaboration.*`·`identity.*` 는 녹색 — P6-9.6) ② `CsrfTokenResponse.toString` 을 가린다(요청 record 와 같게 — F2 에 포함) ③ 이 재현 테스트를 뒤집어 회귀 테스트로(DEBUG 를 켜도 거부 값·CSRF 토큰 없음) ④ 운영 문서(Phase 8 devops)에 "운영에서 `org.springframework.web`·`org.springframework.security` DEBUG, `org.springframework.jdbc` TRACE 를 켜지 않는다 — 켜야 하면 ① 을 유지한 채 짧게, 로그 접근 통제" ⑤ (선택) `org.springframework.security.web.authentication.session.ChangeSessionIdAuthenticationStrategy: INFO` — 교체 전 ID 는 무효지만 D-033 문면 | backend(identity·shared — `application.yml` 로깅 절) · devops(운영 로깅 정책) |
| P6-S-06 | LOW | **조치됨**(P6-FIX-B2 `3ec6271` — 본문의 모든 문자열 값·enum·맵 키·JSON 트리에서 400 `INVALID_FORMAT`, P6-9.10) · 검토 때 **CONFIRMED** | `apps/api/src/main/java/com/taskflow/shared/presentation/web/JsonInputConfiguration.java:53-60`(엄격 JSON — 짝 없는 서로게이트는 보지 않는다). Jackson 이 JSON 이스케이프 `\ud800` 을 짝 없는 UTF-16 단위로 받고, MariaDB Connector/J 가 문자열을 UTF-8 로 보낼 때 `?`(0x3F)로 바꾼다(오류 없음). 파일명만 `AttachmentFileNames` 가 지운다(D-076) | `security.Phase6CommentInputSecurityTest#p6s06UnpairedSurrogatesAreSilentlyReplacedInEveryTextField` — **현재 동작을 고정한 녹색**(고치면 400 으로 뒤집는다) | `POST /tasks/{id}/comments` 본문 `{"body":"a\ud800b"}`(JSON 이스케이프 원문) → 201, 응답·DB 가 `a?b`(HEX `613F62`). Task 제목·설명·프로젝트·워크스페이스·표시 이름도 같다(테스트 + 탐색). 비밀번호도 BCrypt 입력이 같은 인코딩이라 `Passw0rd\ud800x` 로 가입하면 `Passw0rd?x`·`Passw0rd\udfffx` 로 로그인된다. 영향: 무결성 — 검증한 값 ≠ 저장한 값, 사용자는 오류 없이 다른 값을 받는다(AC-203 "원문 그대로"·D-077 위반 — 프런트가 이모지 중간을 자른 문자열을 보내면 생길 수 있다). 보안 우회는 찾지 못했다(길이·공백 판정은 `?` 와 결과가 같고, 비밀번호 동치는 키보드로 만들 수 없는 값) | 요청 JSON 의 모든 문자열에서 짝 없는 서로게이트를 400 `VALIDATION_FAILED`(`INVALID_FORMAT`, 위치 = 그 속성)로 거부 — `JsonInputConfiguration` 의 전역 문자열 역직렬화 검사(D-063 엄격 JSON 과 같은 자리). 파일명처럼 지우는 쪽은 "원문 그대로"와 어긋난다. FIX-PROBE 는 하지 않았다(전역 역직렬화기 교체라 별도 작업) | backend(shared — JSON 입력) |

CRITICAL·HIGH 결함은 없다. 권한 우회·데이터 노출(다른 워크스페이스·비구성원·접근을 잃은 사람·작성자가 아닌 사람)은 찾지 못했다. MEDIUM 1건 — P6-S-04(가용성 — 목록 응답), LOW 2건 — P6-S-05(DEBUG 로그의 거부 값·CSRF 토큰)·P6-S-06(무결성 — 서로게이트). 재현 테스트 셋은 모두 **현재 동작을 단언한 녹색**이다(테스트 이름에 결함 ID — 고치는 작업자가 뒤집는다). 댓글 삭제 연쇄의 파일이 디스크에 남던 것(P6-S-01 과 같은 기제)은 P6-FIX-B1(`52afe8d`)이 댓글 경로까지 고쳤다 — 재현은 FIX-B1 담당이라 쓰지 않았고(Queen 지시), 리베이스 뒤 삭제 표면 테스트에 FIX-B1 의 연쇄 테스트가 보지 않는 MANAGER 경로의 디스크 단언을 더했다(C20 으로 확인). 1단계 결함의 조치 상태는 P6-9.9.

### P6-9.4 관찰 (결함 아님 — 계약·결정대로이거나 수용된 성격)
1. **지운 댓글의 첨부 파일명이 활동 이력에 두 번 남는다**(`ATTACHMENT_ADDED` 의 new·`ATTACHMENT_DELETED` 의 old): 계약 `TaskActivity` 표("그 시점의 표시용 스냅샷 — `{"attachmentId","fileName"}`")대로이고 Task 첨부 삭제와 같다(1단계 관찰 4). 첨부 행의 `file_name` 도 남는다(소프트 삭제 — D-025, 어떤 API 로도 다시 보이지 않음 — 404). 파일(바이트)은 P6-FIX-B1 뒤로 커밋되면 지워진다(D-078 — 삭제 표면 테스트가 확인). 본문은 어디에도 없다(가설 4). **Queen 판단**: D-046 의 "사용자가 지운 내용이 남지 않게"를 댓글에 붙은 첨부의 파일명까지 넓힐지 — 넓히면 댓글 삭제 연쇄가 그 첨부의 이력 스냅샷 `fileName` 을 지우거나(추가만 되는 표라 갱신이 필요) 연쇄 `ATTACHMENT_DELETED` 에 이름 없이 남기는 계약 변경. `#deletingACommentLeavesOnlyTheContractPlaceholderOnEverySurface` 가 지금 동작(두 번)을 고정한다.
2. **JSON 중복 키는 마지막 값**(Jackson 기본 — 전역): `{"parentCommentId":"<남의 부모>","parentCommentId":null}` 은 최상위 댓글 201. 앱 안의 판정·사용은 같은 해석 결과라 우회는 없지만, 앞단 장비(WAF·감사 프록시)가 첫 값을 본다면 어긋난다 — `StreamReadFeature.STRICT_DUPLICATE_DETECTION` 은 D-063 엄격 JSON 과 같은 강화 후보(Phase 8). 쿼리 파라미터 반복은 첫 값(`size`·`version` — 1단계 관찰과 같다).
3. **VIEWER 가 댓글 첨부로 Task 의 첨부 100 칸을 채울 수 있다**: D-044(VIEWER 작성자도 댓글 첨부) × D-049(Task 100 은 댓글 첨부 포함) — 댓글 10개 × 첨부 10개면 그 Task 에 MEMBER 의 Task 첨부가 422. MANAGER 가 그 댓글들을 지우면 회복(연쇄 소프트 삭제 — 경로 간 상한은 경쟁 테스트가 확인). 내부자 방해·쓰기 레이트 리밋 없음(Phase 8)과 같은 성격 — 댓글 첨부 칸을 따로 셀지는 제품 판단.
4. **댓글 스팸 → 알림 폭주**: VIEWER 도 댓글마다 담당자·참여자에게 `TASK_COMMENTED` 1건(사건마다 키 — 의도, 탐색 20건 → 미읽음 21). 1단계 관찰 6 과 같은 성격(Phase 8).
5. **공백 판정이 계약보다 엄격**: FS(U+001C)만 있는 본문 → 400(Java 공백 — 계약 `pattern: '\S'` 의 ECMAScript `\s` 밖). 계약을 따른 클라이언트가 그런 본문을 보내면 서버만 거부 — 무해.
6. **삭제 자리표시는 작성자·작성 시각·`editedAt` 을 보인다**(계약 `Comment` — 화면은 숨긴다, D-075). 삭제한 사람은 응답에 없다(MANAGER 가 지웠는지 드러나지 않음 — 감사 로그에만).
7. **UUID 가 아닌 경로의 404 detail 은 공통 문장**("The requested resource was not found.")이라 경로별 문장("Comment was not found.")과 다르다 — 요청 자신의 형식만 드러나고 자원 정보는 없다(D-045 — 상태·코드 같음).
8. **테스트 도구 가공물(반증됨)**: JsonPath(json-smart)는 이스케이프(`\t`·`\n`) 바로 뒤의 DEL(U+007F)을 버린다 — 서버는 그대로 보낸다(응답 바이트 `5C 74 7F`, DB `09 7F` 실측). 응답 원문 비교는 Jackson 으로 했다(`#bodiesAreStoredExactlyAsSentAndCountedInCodePoints`).
9. **응답 시간 오라클**(D-059·D-063 수용과 같은 성격): `/comments/{id}…` 의 "있지만 읽을 수 없는" 404 는 본문이 같지만 조회 수가 다르다 — 재지 않음.

### P6-9.5 작성·실행한 부정 테스트

위치 `apps/api/src/test/java/com/taskflow/security/`. JSON 응답은 `Client` 의 계약 검증(스키마·오퍼레이션별 오류 코드)을 거친다. 거부 뒤 DB 상태 불변(댓글 행·첨부·알림·삭제 감사)과 problem 의 내부 정보·이메일·카나리 없음을 함께 단언한다. 기존 클래스·`SecurityWorld`·`RealHttpBrowser` 는 수정하지 않았다. 탐색·측정용 임시 클래스 2개(MockMvc 탐색 — DEBUG 로거 전수·서로게이트·강제 변환·DEL, 실제 HTTP — 첨부 순서·Tomcat DEBUG·목록 크기 측정)는 커밋하지 않았다 — 결과는 이 절에 적었고 스크래치 `p6-t06/s2-probes/`·`s2-probe.txt`·`s2-http-probe.txt` 에 있다.

| 클래스 | 내용 | 수 | 결과 |
|---|---|---|---|
| `Phase6CommentAccessSecurityTest` | 매트릭스 7행 × 13열(91셀) + 계약 대조 / 접근 회수 3경로 × (댓글 6 × 3 + Task 2 × 3) + 같은 세션 복귀 / 알림 수신자 조작 5종 + 정상·자기·담당자 자신·제거된 부모 작성자 / 삭제 표면(디스크 포함 — MANAGER 경로) | 11 | 11 통과 |
| `Phase6CommentInputSecurityTest` | CSRF 4쓰기 × 3~4방식 + 대조군 / 대량 할당(수정 13·작성 4) / 중복 키 관찰 / 본문 경계 / **P6-S-06 재현** / **P6-S-05 재현**(INFO 기준선 포함) / DEBUG 기준선 / 교체 세션 ID 관찰 / Task 100 경로 간 경쟁 4회 | 9 | 9 통과 |
| `Phase6CommentHttpSecurityTest`(실제 Tomcat) | 댓글 첨부 6경로 × 413·400·415 + 멀쩡한 본문 6 + 임시 파일 / **P6-S-04 재현** | 2 | 2 통과 |

기존 테스트와의 관계: 8열 매트릭스·OTHER/NONMEM 의 경로 없는 IDOR(대상 상태 전부)·남의 부모 422 동일성·CSRF 헤더 없음·multipart `_csrf`·작성의 서버 소유 필드 10개·빈/공백/10,001자/이모지 본문·원문 HTML·자리 표시·삭제 DB 본문 NULL·감사·본문 카나리(기본·DEBUG 정상 경로)·잠금 오라클·경쟁 9종·대댓글 500(경쟁 포함)·댓글 첨부 10(경쟁 포함)·Task 100(순차)·알림 기본 규칙·원자성은 구현 작업자 테스트가 덮는다 — 이번 클래스는 빈 곳(접근을 잃은 세 경로·강등된 MANAGER·참여자 VIEWER 열, 같은 세션의 회수·복귀, 알림 수신자 조작·제거된 부모 작성자, 삭제 뒤 다른 표면, 쿼리·폼·다른 세션 CSRF, 수정의 서버 소유 필드, 결합·보이지 않는 문자·제어 문자, 서로게이트, 거부 값·CSRF 토큰의 DEBUG 로그, 교체 전 세션 ID, 경로 간 Task 100 경쟁, 실제 HTTP 댓글 첨부 순서, 목록 크기)을 채웠다.

### P6-9.6 가드 깨뜨려 보기 (D-030, 테스트 전략 §14.2)

worktree 안에서 실행기가 파일의 원래 바이트를 저장한 뒤 최소 변경(표식 `GUARD-BREAK Cn`) → 대상 테스트 클래스만 실행 → 결과(JUnit XML) 기록 → 원래 바이트로 되돌린다(sha1 비교). C5a 는 **한 층만** 부수면 다른 층이 막는지 보려고 일부러 나눴다(녹색 = 다층 방어 확인 — 약점 아님). F2 는 가드가 아니라 **권고 수정안을 임시로 넣어 본 것(FIX-PROBE)** — 재현 테스트(현재 동작 단언)가 빨강이 되면 그 수정이 결함을 없앤다는 뜻이고, 함께 돌린 기존 테스트가 녹색이면 다른 동작을 깨지 않는다는 뜻이다. 최종 검증은 `./gradlew clean build`. 리베이스(main `5987266` — P6-FIX-B1) 뒤 23회를 모두 다시 돌렸고(`p6-t06/s2-guard-results-rebased.jsonl`) 결과는 리베이스 전 22회와 같다 — C20 은 리베이스 뒤 더한 디스크 단언의 가드다.

| # | 가드 (파일 — 무엇을 막는가) | 부순 방법 | 빨강이 된 테스트 | 실패 지점 = 기대? |
|---|---|---|---|---|
| C1 | `CommentReader.locateComment` — `/comments/{id}…` 의 읽기 판정은 요청자 기준 | 작성자 기준으로 판정 | `Phase6CommentAccess…` 6(매트릭스 4행 — OTHER·NONMEM 이 404 대신 403, 회수 36건 — 남의 댓글에 403, 삭제 표면 — MANAGER 가 작성자의 역할로 403) | 예 |
| C2 | `CommentReader.locateTask` — `/tasks/{id}/comments` 의 읽기 판정 | 판정 블록 제거 | `…Access…` 4(M-20 — 외부인 목록 200, M-21 두 행 — 여전히 404 지만 본문이 프로젝트 판정의 문장이라 무작위와 다름, 회수 30건) | 예 — 작성은 `requireWritable` 이 404 로 막는 다층이지만 404 본문이 무작위와 달라져 존재 은닉 단언이 잡았다 |
| C3 | `CommentPolicies.canEdit` — 수정은 작성자만(MANAGER 도) | 누구나 | `…Access…` 2(M-23 28건 — 읽는 사람 모두 남의 댓글 200, 복귀 단계) | 예 |
| C4 | `CommentPolicies.canDelete` — 남의 댓글 삭제는 유효 MANAGER 만 | 누구나 | `…Access…` 2(M-25 12건 — VIEWER·참여자 VIEWER·MEMBER·강등된 MANAGER 204, 복귀 단계) | 예 |
| C4b | 같은 곳 — MANAGER 판정 | MANAGER 무시(작성자만) | `…Access…` 3(M-25 — MANAGER·WS_ADMIN·WS_OWNER 403, 삭제 표면, ADMIN 복귀) | 예 — 첫 실행은 삭제 확인 도우미의 null 예외로 끊긴 셀이 있어 null 안전하게 고치고(`e72d7d0`) 다시 부숴 상태 단언에서 빨강 확인 |
| C5a | `CommentPolicies.requireValidParent` — 부모는 같은 Task(정책 한 층만) | Task 비교 제거 | **없음 — 녹색** | 예 — 다층 방어: 부모 행 잠금 조회(`JdbcCommentRepository.lockById` — Task 로 범위)와 그 결과의 재판정이 422 를 지킨다 |
| C5b | C5a + 잠금 조회의 Task 조건 | 둘 다 Task 무시 | `…Access…` 1(남의 Task 부모 → 500 `INTERNAL_ERROR`) | 예 — 세 번째 층 DB 복합 FK `fk_task_comments__task_comments__parent` 가 행을 막는다(요청은 500, 알림 0 은 유지) |
| C6 | `CommentService.lockParentForReply` — 삭제된 부모에 답글 금지 | 판정 줄 주석 | `…Access…` 2(알림 조작 — 409 대신 201, 삭제 표면) | 예 |
| C7 | `TaskComments.lockForCommentWrite` — 보관 Task 의 댓글 쓰기 409 | 판정 무력화 | `…Access…` 2(보관 Task 답글 201, 복귀 단계의 보관 Task 수정 200) | 예 |
| C8 | `CommentNotificationListener` — 행위자 자신은 `TASK_COMMENTED` 에서 뺀다 | 행위자 제외 제거 | `…Access…` 1(담당자가 쓴 댓글이 담당자에게) | 예 |
| C9 | 같은 곳 — 자기 댓글에 답글이면 `COMMENT_REPLIED` 없음 | 자기 자신 제외 제거 | `…Access…` 1(자기 답글로 자기에게) | 예 |
| C10 | `JdbcNotificationRepository.where` — 접근을 잃은 프로젝트의 알림 숨김 | 프로젝트 조건 무력화 | `…Access…` 1(제거된 부모 작성자의 목록에 보임) | 예 |
| C11 | `JdbcCommentRepository.softDelete` — 삭제는 본문을 지운다(D-046) | `body = body` | `…Access…` 5(삭제마다 500) | 예 — 두 번째 층 DB CHECK `ck_task_comments__body_matches_deleted` 가 본문 남기기를 막는다(요청은 500). C4b 와 같이 도우미를 고친 뒤 재확인 |
| C12 | `CommentAttachmentService.lockForUpload` — 삭제된 댓글 첨부 409 | 판정 줄 주석 | `…Access…` 1 · `Phase6CommentHttp…` 1(지운 댓글에 201) | 예 |
| C13 | `AttachmentService.storeForComment` — 본문 판정(413·400·415)이 댓글 판정(404·403)보다 먼저(D-076) | 댓글 판정을 앞으로 | `…Http…` 1(남의 댓글·외부 댓글의 HTML 이 415 대신 403·404) | 예 |
| C14 | `application.yml` `resolve-lazily: false`(댓글 첨부 경로) | true | `…Http…` 1(413·깨진 multipart 가 500 `INTERNAL_ERROR`) | 예 — 지연 해석이면 해석 실패가 핸들러 안에서 처리되지 않은 예외가 된다 |
| C15 | `HeaderOnlyCsrfTokenRequestHandler` — 토큰은 헤더로만(D-012a, 댓글 쓰기) | 헤더가 없으면 `_csrf` 파라미터 | `Phase6CommentInput…` 1(쿼리·폼 `_csrf` 6시도가 통과 — 단언 12건) | 예 |
| C16 | `TaskAttachments.lockForAttachmentWrite` — Task 행 배타 잠금이 경로 간 업로드를 직렬화 | 잠그지 않는 읽기 | `…Input…` 1(경쟁 라운드 1 — 201 둘 → 101) | 예 |
| C17 | `AttachmentService.insert` — Task 100(댓글 첨부 포함) | `>=` → `>` | `…Input…` 1(라운드 0 — 201 둘) | 예 |
| C18 | `AuthRequests.LoginRequest.toString` — 비밀번호 가림 | 비밀번호를 싣는다 | `…Input…` 1(DEBUG 기준선 — 로그인 비밀번호가 "Read …" 에) | 예 |
| C19 | `CommentRequests.CreateCommentRequest.toString` — 본문 가림 | 본문을 싣는다 | `…Input…` 1(DEBUG 기준선 — 댓글 본문) | 예 |
| C20 | `AttachmentService.softDeleteByComment` — 댓글 삭제 연쇄의 파일은 커밋 뒤 지운다(P6-S-01 조치 — D-078, `52afe8d`) | 커밋 뒤 삭제 등록(`deleteFilesAfterCommit`) 제거 | `…Access…` 1(삭제 표면 — MANAGER 가 지운 댓글의 첨부 파일이 디스크에 남음) | 예 — 리베이스 뒤 추가 |
| F2 | **FIX-PROBE** P6-S-05 — `ExceptionHandlerExceptionResolver`·`HandlerMethod` 를 INFO 로 고정(`application.yml`) + `CsrfTokenResponse.toString` 가림 | 권고안 임시 적용 | `…Input…` 1(`p6s05…` 8단언 — 거부 값 6·진짜 재설정 토큰·CSRF 토큰이 모두 사라짐: 재현이 뒤집힘). 함께 돌린 `Phase6CommentInput…` 나머지 8·`com.taskflow.collaboration.*` 12 클래스 71(리베이스 전 69 — P6-FIX-B1 이 연쇄 테스트 2개를 더했다)·`com.taskflow.identity.*` 12 클래스 85 녹색 | 예 — 권고 ①②가 누출을 없애고 정상 경로 DEBUG 로그(구현 작업자 `CommentBodyConcealmentIntegrationTest#commentBodiesStayOutOfDebugWebLogs` 의 "Read …" 전제 포함)를 깨지 않는다 |

### P6-9.7 실행 결과

| 명령 | 결과 |
|---|---|
| `cd apps/api && ./gradlew test --tests 'com.taskflow.security.*' --tests 'com.taskflow.collaboration.*'` (시작 기준 `49f277f`) | 652 tests, 0 failures(35 스위트, BUILD SUCCESSFUL 1 m) |
| `./gradlew test --tests 'com.taskflow.security.*'` (리베이스 전 — 새 3 클래스 포함) | 605 tests, 0 failures(26 클래스 — 새 22: 접근 11·입력 9·실제 HTTP 2, 57 s) |
| 같은 명령(리베이스 뒤 — main `5987266` + 디스크 단언) | **605 tests, 0 failures, 0 errors, 0 skipped**(26 클래스 — 최종 clean build 결과에서 집계, 수는 리베이스 전과 같다: P6-FIX-B1 은 P6-S-01 메서드를 뒤집었고 디스크 단언은 기존 메서드에 더했다). 재현 3개(P6-S-04·05·06)·관찰 2개는 현재 동작을 단언한 녹색 |
| 가드 깨뜨려 보기 — 리베이스 전 22회 + 재확인 3회, 리베이스 뒤 23회(위 표) | 리베이스 뒤: 가드 22 중 21 이 기대한 단언에서 빨강 + 1 녹색(C5a — 한 층만 부숴 다층 방어 확인), FIX-PROBE F2 빨강(재현이 뒤집힘)·함께 돌린 기존 테스트 녹색 — 리베이스 전 결과와 같다. 원복: 각 회차 끝에 sha1 15/15 OK, `GUARD-BREAK`·`FIX-PROBE` 0, `git diff -- apps/api/src/main` 비어 있음 |
| `cd apps/api && ./gradlew clean build` (리베이스 전) | 1,843 tests, 0 failures(184 스위트, 2m 7s) |
| 같은 명령(최종 — main `0940722` 위, 원복 뒤) | **1,870 tests, 0 failures, 0 errors, 0 skipped**(187 스위트, BUILD SUCCESSFUL 2m 11s — `5987266` 위에서도 같은 수·2m 12s) — ArchUnit·계약 드리프트·마이그레이션·P6-FIX-B1 회귀(`LocalInfileRefusalIntegrationTest` 등) 포함, 의도된 빨강 없음 |
| 스크래치 탐색·측정 2종(커밋하지 않음 — `p6-t06/s2-probes/`) | DEBUG 로거 전수(카나리 13 — `org.springframework`·`org.mariadb`·`com.zaxxer`·`com.taskflow`)·TRACE JDBC·`GET /auth/csrf` DEBUG·서로게이트(댓글 5형·텍스트 필드 5·비밀번호)·DEL·강제 변환/깨진 JSON 29·목록 쿼리 9(MockMvc), 댓글 첨부 순서 6경로 × 4·Tomcat(`org.apache`) DEBUG·목록 크기 K = 1/2/4/8/12 × 2회(실제 HTTP) |
| `cd apps/web && npm audit --omit=dev --audit-level=high` | found 0 vulnerabilities(2026-11-02) |
| `cd apps/web && npm audit` | moderate 15 — `minimatch` GHSA-g3hv-75wg-m249 하나(개발 도구 — 1단계와 같다) |
| 의존성 변경 | `c10b20d..49f277f` 에서 `apps/api/build.gradle`·`apps/web/package.json`·`package-lock.json` 변경 0. `49f277f..5987266` 은 P6-FIX-B1 의 `mariadb-java-client` 3.5.10 → 3.5.11 하나(P6-S-03) — OSV `query` 에 그 좌표만 다시 보내 **3.5.11 권고 0건**(대조 3.5.10 은 4건, 2026-11-02) |

### P6-9.8 검증하지 못한 범위·남은 위험
- **P6-S-04 의 운영 영향**: 측정은 512 MB 테스트 JVM·K ≤ 12(나머지는 선형 외삽 — 정점은 GC 시점에 따라 흔들린다), DB 서버 쪽 비용(오프페이지 TEXT 읽기)·동시 요청·운영 힙 크기는 재지 않았다(PLAUSIBLE). 브라우저가 수백 MB JSON 을 받을 때의 동작도 보지 않았다(E2E 미실행).
- **E2E(Playwright)**: Queen 지시로 돌리지 않았다 — 댓글 본문 XSS(E2E-10)·큰 스레드의 화면 동작은 UNVERIFIED.
- **P6-S-05 의 범위**: `org.springframework` 전체·`org.mariadb`·`com.zaxxer`·`com.taskflow` DEBUG, `org.apache`(Tomcat) DEBUG, `org.springframework.jdbc` TRACE 까지 탐색했다 — 다른 라이브러리의 TRACE·운영 로그 수집 경로(전송·보관·접근 통제)는 범위 밖.
- **P6-S-06 의 다른 입력 경로**: 쿼리 파라미터(`q` 등)·multipart 텍스트 파트·사용자 정의 필드 TEXT 값·이메일은 탐색하지 않았다(UNVERIFIED — JSON 본문 문자열은 모두 같은 경로라 같을 것으로 본다).
- **P6-S-01 의 남은 경로**(조치 뒤): 사용자·워크스페이스 용량 상한·업로드 레이트 리밋(Phase 8 — Task 를 늘려 쌓는 경로), 커밋 뒤 지우기 전 프로세스 종료·지우기 실패로 남는 고아 파일(정리는 P2) — D-078 그대로, 재현하지 않았다.
- **D-077 남긴 위험의 잠금 순서**(알림 리스너의 FK 검사가 프로젝트 행 다음에 `users` 행을 공유 잠금): 교착 경로를 찾아보지 않았다(UNVERIFIED).
- **응답 시간 오라클**, 다중 인스턴스, 세션 쿠키 심기 — 앞 단계와 같이 범위 밖/미검증.
- **Java 의존성**: 2단계 검토 범위(P6-T02)는 의존성을 바꾸지 않았다. 리베이스로 들어온 P6-FIX-B1 의 3.5.11 만 OSV 로 다시 봤다 — 전체 클래스패스 재조회·도달 가능성 분석은 하지 않았다(UNVERIFIED).

### P6-9.9 1단계 결함의 조치 상태 (P6-FIX-B1 — main `52afe8d`..`5987266`, D-078·D-079)

| ID | 상태 | 조치(커밋) | 회귀 테스트 | 남은 것 |
|---|---|---|---|---|
| P6-S-01 | **조치됨** | `52afe8d` — `deleteAttachment` 와 댓글 삭제 연쇄(`softDeleteByComment`) 모두 소프트 삭제 트랜잭션이 **커밋된 뒤** 파일을 지운다(`AttachmentService` 의 `TransactionSynchronization.afterCommit` 콜백 — 롤백되면 남김, 지우기 실패는 첨부 ID·저장 키만 WARN). 판정 뒤 삭제와 경쟁한 다운로드·미리보기는 404(`AttachmentContentService` — 500 아님) | `security.Phase6UploadAttackSecurityTest#p6s01DeletedAttachmentBytesLeaveTheDiskOnceTheDeletionCommits`(재현이 뒤집혀 회귀 — 옛 이름 `#p6s01DeletedAttachmentBytesStayOnDiskSoTheCountLimitDoesNotBoundStorage`), `attachment.AttachmentFileDeletionIntegrationTest`(4 — 커밋 뒤 삭제·소프트 삭제 뒤 롤백이면 유지·보관 거부면 유지·지우기 실패가 응답을 바꾸지 않음), `collaboration.CommentAttachmentCascadeIntegrationTest`(작성자 연쇄·연쇄 뒤 롤백이면 유지·지우기 실패), `attachment.application.AttachmentContentServiceTest`(판정 뒤 커밋된 삭제로 파일이 사라지면 삭제된 첨부와 같은 404, 살아 있는 첨부의 파일이 없으면 여전히 500). 2단계 추가: `security.Phase6CommentAccessSecurityTest#deletingACommentLeavesOnlyTheContractPlaceholderOnEverySurface` — **MANAGER 가 남의 댓글을 지운 연쇄**의 디스크(C20) | 사용자·워크스페이스 용량 상한과 업로드 레이트 리밋(Phase 8 — Task 를 늘려 Task 당 100 × 20MB 씩 쌓는 경로), 고아 파일 정리(P2) |
| P6-S-03 | **조치됨** | `2dac2e0` — `mariadb-java-client` 3.5.11(`apps/api/build.gradle` 의 `ext['mariadb.version']` — D-002 의 예외로 기록), JDBC URL `allowLocalInfile=false`(`application.yml`·`application-prod.yml` — 테스트·E2E 는 같은 URL) | `shared.infrastructure.persistence.LocalInfileRefusalIntegrationTest`(3 — 정상 서버에서 앱 연결은 거부·대조 연결은 적재, 중간자가 파일을 요청해도 한 바이트도 보내지 않음, 쓰는 드라이버 ≥ 3.5.11). OSV: 3.5.11 권고 0건(2단계 재조회) | 운영 DB 연결 TLS(`sslMode=verify-full` — Phase 8 devops, D-078) |
| P6-S-02 | **조치됨**(Phase 7 — P7-T01 2단계) | `JdbcTaskQueryRepository#dueCandidates`·`TaskNotificationQueries`(`DueCursor`)·`DueReminderService`(진행 가드) | `DueReminderChunkingIntegrationTest`·`TaskNotificationDueChunksTest` | (카테고리, 날짜) 쌍 키셋 + 조인 고정 — 40k 첫 실행 3,065 → 1,236 ms(O(N)), 고정 26문장 수용(D-087) |

2단계 발견(P6-S-04 MEDIUM·P6-S-05 LOW·P6-S-06 LOW)은 **권고만** 적었다 — 조치는 다음 수정 라운드(Queen 지시). 재현 테스트 셋은 고치는 작업자가 뒤집는다(P6-S-05 는 FIX-PROBE F2 로 권고안이 재현을 뒤집고 다른 테스트를 깨지 않음을 확인했다).

### P6-9.10 2단계 결함의 조치 상태 (P6-FIX-B2·F2 — main `70ae28f`..`0ec4daf`, D-080 — Queen 기록)

| ID | 상태 | 조치(커밋) | 회귀 테스트 | 남은 것 |
|---|---|---|---|---|
| P6-S-04 | **조치됨** | `70ae28f`(계약 — Queen 승인 패치: `CommentThread.replyCount`·`CommentPage`·`listCommentReplies`, 오퍼레이션 88 → 89) · `4aaa70a` — `listComments` 는 스레드마다 대댓글 앞쪽 `taskflow.collaboration.reply-preview-size`(기본 5, 1~100 밖이면 기동 안 함)건 + `replyCount`(한 문장 — 파생 표의 `ROW_NUMBER`·`COUNT OVER`), 나머지는 `GET /comments/{id}/replies`(작성순 고정, `listComments` 와 같은 권한 — 읽을 수 없으면 무작위 ID 와 같은 404, 대댓글 ID 는 빈 페이지). 목록 문장 계획은 `FORCE INDEX` 로 고정(작은 팀·낡은 통계에서 users 를 먼저 읽어 모든 댓글을 훑던 계획 0.7~1.3 s 를 실측). 프런트 `c180c32`·`0ec4daf` — "답글 N개 더 보기" | `security.Phase6CommentHttpSecurityTest#p6s04OneListPageCarriesOnlyAReplyPreviewAndTheRestPagesThroughListCommentReplies`(뒤집음), `Phase6CommentAccessSecurityTest` 매트릭스 `listCommentReplies` 행(13열), `collaboration.CommentReplyPreviewIntegrationTest`·`CommentListPlanIntegrationTest`, E2E-10 긴 스레드(실제 서버 — 미리보기 10 으로 띄우면 빨강) | 바이트 단위 상한·레이트 리밋은 Phase 8(최악 응답 ≈ 최상위 100 × 6 × 약 33 KB ≈ 20 MB) |
| P6-S-05 | **조치됨** | `fce9dcf` — `application.yml` 에서 `org.springframework.web.servlet.mvc.method.annotation.ExceptionHandlerExceptionResolver`·`org.springframework.web.method.HandlerMethod` 를 INFO 로 고정(부모를 DEBUG 로 켜도 바뀌지 않는다), `CsrfTokenResponse.toString` 이 토큰을 가림 | `security.Phase6CommentInputSecurityTest#p6s05RejectedSecretsAndCsrfTokensStayOutOfTheDebugWebLog`(뒤집음) | 운영 로깅 정책 전반은 Phase 8 |
| P6-S-06 | **조치됨** | `3ec6271` — Jackson 모듈 하나(`JsonInputConfiguration`): 문자열 값·enum·맵 키 역직렬화기를 감싸고 `JsonNode` 트리도 검사 → 400 `VALIDATION_FAILED`(`INVALID_FORMAT`, 위치 = 속성 경로), 정상 서로게이트 쌍은 그대로. 작업자가 주간 한도로 멈춘 뒤 Queen 이 테스트를 돌려 커밋하고 가드 3가지(판정 함수 무력화 16 빨강·트리 검사 제거 4·키 검사 제거 1)를 확인 | `security.Phase6CommentInputSecurityTest#p6s06UnpairedSurrogatesAreRejectedInEveryTextField`(뒤집음), `shared.presentation.rest.UnpairedSurrogateInputTest`(16), `shared.domain.TextAndEmailTest` | 쿼리·multipart 텍스트 파트는 JSON 이스케이프가 없어 해당 없음으로 보지만 실측은 하지 않았다(UNVERIFIED) |

---

# Phase 7 (P7-T05) — 통합 대시보드 (반증형)

> 작성: security-reviewer (P7-T05) · 2026-11-07 · 기준 커밋 `61e6575`(main — P7-T01 1단계 병합: dashboard 4 오퍼레이션·`TaskDashboardQueries`·`ProjectScopeQueries`) · git worktree `worktree-agent-a009c9d9c32af437c` · 방식: 반증("뚫어 보자") — `.claude/skills/taskflow-security-review`.
> 근거 결정: D-010, D-011, D-012·D-012a, D-013·D-013a·D-044, D-015, D-018, D-019a, D-020, D-026a, D-033, D-045, D-046, D-049, D-055, D-063, D-064 ~ D-071, D-076, D-080, D-081, D-082, D-083, ADR-011 §3.3.
> 운영 코드는 고치지 않았다 — 가드 깨뜨려 보기의 임시 변경은 실행기(스크래치 `p7-t05/guard_break.py`)가 원래 바이트로 되돌렸고(회차마다 sha1 비교), 끝에 `git diff -- apps/api/src/main` 비어 있음·`GUARD-BREAK`·`FIX-PROBE` 표식 0 을 확인했다(P7-5). 구현 작업자의 `dashboard.*IntegrationTest` 6개(집계 오라클·API 규칙·시계·임박 창·스냅샷·문장 수)는 코드로 읽고 전체 빌드에서 녹색을 확인했으며 되풀이하지 않고 **빈 칸만** 새 클래스 3개로 쳤다(기존 테스트·`SecurityWorld`·`RealHttpBrowser` 는 손대지 않음). 탐색·측정용 임시 클래스 4개(MockMvc 탐색·비용 측정·실제 HTTP 탐색 2)는 커밋하지 않았다 — 결과는 이 절에, 원본은 스크래치 `p7-t05/probes/`·`probe1~4.txt`.
> 앞 절의 수용된 위험(S-02·S-03·P3-S-02·D-063·D-069 관찰)은 다시 보고하지 않는다. 작업 중 사용량 한도로 한 번 끊겼다가(탐색 단계) 진행 메모·탐색 결과 파일로 이어 받았다.

## P7-1. 검토 범위

| 묶음 | 오퍼레이션 (필요한 역할 — 계약 설명·D-013·D-081) |
|---|---|
| dashboard (4) | `getDashboardOverview`(범위 `workspaceId` — 구성원이 아니면 404) · `listMyTasks`(범위 `workspaceId`·`projectId` — 각각 읽을 수 없으면 404, 둘 다면 교집합, 담당 = 나) · `listOverdueTasks`(같은 범위, `assigneeId` 는 일반 필터 — 일치 없음 = 빈 결과) · `getProjectDashboard`(읽을 수 있으면 200 — VIEWER·보관 프로젝트 포함, 아니면 404) — 모두 GET(CSRF 대상 아님) |
| project (1) | `listProjects` 의 `taskCounts`(통합 대시보드의 프로젝트 진행률 — TS-14) |
| Phase 6 인계 | 짝 없는 서로게이트의 쿼리 문자열·multipart 파일명·텍스트 파트(P6-9.8·P6-9.10 의 UNVERIFIED) |

코드 검토: dashboard 모듈 전부(`DashboardQueryService`·`DashboardViews`·`DashboardController`·`DashboardResponses` — SQL 없음), `task.application.TaskDashboardQueries`·`TaskCounting`·`TaskViewAssembler.summaries`, `JdbcTaskQueryRepository` 의 대시보드 메서드(`countsByAssignee`·`countsByStatusAndAssignee`·`dashboardPage`·`activeSubtaskCountsAcrossProjects`)와 공용 `counts`, `project.application.ProjectScopeQueries`·`ProjectAccessService`·`JdbcProjectRepository#accessibleScope`(`VIEWER_FROM`·`ACCESSIBLE`)·`ProjectPolicies.effectiveRole`, `WorkspaceAccessService.requireMember`, `WorkflowQueryService.list`(프로젝트 대시보드의 두 번째 접근 판정 — D-083), `TaskMembershipCleanup`(제거·VIEWER 강등의 담당 해제 — 보관 Task 포함), 스키마 V5 `fk_tasks__project_members`(담당자는 현재 구성원), 공용 바인딩(`UuidFormatConfiguration`·`QueryBooleanBindingAdvice`·`EnumListParameters`·`SortParameters`·`RequestErrors`·`GlobalExceptionHandler`), `AttachmentFileNames`. Phase 7 는 의존성을 바꾸지 않았다(`5e57746..61e6575` 에서 `apps/api/build.gradle`·`apps/web/package.json`·`package-lock.json` 변경 0).

## P7-2. 가설별 판정

| # | 가설 (반증 시도) | 판정 | 근거(테스트) |
|---|---|---|---|
| 1 | TS-14 — 비구성원 P2·다른 워크스페이스 P3·U 가 구성원인 보관 P4·보관 Task 가 overview·my-tasks·overdue·`listProjects` 에 수·제목·ID 로 나온다 | **결함 없음** | `DashboardAccessSecurityTest#ts14InaccessibleAndArchivedDataReachNoDashboardResponse` — 8필드 수·항목 집합·`totalElements` 가 시드 정의에서 계산한 오라클과 정확히 같고(my-tasks 6 질의 × overdue 7 질의 — 정렬·카테고리·날짜·`dueSoon`·담당자 조합) 모든 `projectId ∈ {P1, 개인}`, 응답 본문 어디에도 카나리(`secret-`·`archived-`) 없음, P2·P3 대시보드 404 = 무작위 UUID, P4 대시보드 200(계약 — D-081, 그 프로젝트의 보관되지 않은 Task), `listProjects` 기본은 P1·개인뿐이고 P1 `taskCounts` = 오라클, `archived=true` 는 P4 만 |
| 2 | 추론 — 비접근 데이터를 바꾸면 U 의 응답이 바뀌는가 | **결함 없음** | `#ts14ChangingInaccessibleDataChangesNothingTheViewerSees` — P2·P3·새 비구성원 프로젝트·다른 워크스페이스 프로젝트에 지연·임박·완료 Task 추가, 상태 변경·보관, 보관 P4 를 잠깐 복원해 U 에게 지연·임박을 배정하고 다시 보관 → U 의 응답 26개(overview 4·my-tasks 8·overdue 8·대시보드 4·목록 2 — 404 포함)가 바이트 단위로 같다(`traceId`·`instance` 제외). 대조군: P1 에 하나 더하면 바뀐다 |
| 3 | 추론 — 범위를 좁히고 넓혀 숫자 차이로 셀 수 있는가, `assigneeId` 로 비접근 Task 를 셀 수 있는가 | **결함 없음** | `#ts14NarrowingOrWideningTheRangeOnlyEverSplitsWhatIsReadable` — 전체 = W1 + 개인(8필드·`projectCount`·두 목록의 `totalElements`), W1 ≡ P1 ≡ P1 대시보드(같은 워크스페이스에 P2·보관 P4 가 있어도), W1 ∩ P1 ≡ P1, 개인 ∩ P1 = 200 빈 결과, 보관 P4 `projectId` → 200 빈 결과(D-081), 지연 Task 가 P2·P3 에만 있는 사람(동료·외부인)·리드·무작위 UUID × 범위 3 의 `assigneeId` 지연 목록 = 범위 안 오라클(동료·외부인은 0) |
| 4 | M-39·M-40 — 역할 열 전부(비로그인·다른 워크스페이스·비구성원·VIEWER·참여자 VIEWER·MEMBER·MANAGER·워크스페이스 ADMIN·OWNER 의 암묵 MANAGER) | **결함 없음** | `#everyDashboardOperationAnswersEveryActorAsTheMatrixSays` 36셀(4행 × 9열) — 셀마다 새 프로젝트 P 에 지연·임박 Task 를 만들기 **전후** 행위자의 Δ(overview 의 `allTasks.total`·`overdue`·`dueSoon`·`projectCount`·`myTasks.total`, 두 목록의 `totalElements`), `projectId=P` 200 ↔ 404(= 무작위), 담당자 필터로 P 의 Task 를 셀 수 있는가, 프로젝트 대시보드 200(카운트) ↔ 404(= 무작위), 비로그인은 범위 파라미터·형식 오류가 있어도 401, 거부·제외 셀마다 대조군(MANAGER 는 P 를 본다), 내부 정보·이메일·카나리 없음. 참여자 VIEWER 의 내 업무 Δ = 0(참여 ≠ 담당 — D-020), 암묵 MANAGER 는 범위에 들지만 담당자가 될 수 없어 내 업무 Δ = 0(D-057). `#theMatrixCoversEveryPhase7DashboardOperation` — 계약의 implemented phase 7 dashboard 4개 = 행, 각 행의 경로 = 그 operationId |
| 5 | 권한 변화 직후 — 같은 세션의 다음 요청부터 반영되는가(§6.1 규칙 5 — 캐시 없음) | **결함 없음** | `#revokedAccessDisappearsFromTheVeryNextDashboardRequest` — (a) P1 에서 제거 → overview·내 업무·지연·`listProjects` 에서 빠지고 `projectId=P1`·P1 대시보드가 무작위 UUID 와 같은 404, P1 배정 알림이 목록·미읽음 수에서 빠지되 행은 남는다(D-046 — TS-14) (b) VIEWER 강등 → 읽는 범위 그대로·P1 대시보드 200, 담당만 해제돼 내 담당 수 −3(D-044) (c) 구성원 행 없는 워크스페이스 ADMIN → MEMBER → 암묵 MANAGER 와 함께 P1·P2 가 404 (d) 워크스페이스에서 제거 → `workspaceId=W1` 404 (e) 다시 들이면 다음 요청부터 보인다. 가드 G13(범위 캐시)에서 빨강 |
| 6 | V-14 — 범위 파라미터의 존재 은닉·형식·순서 | **결함 없음** | `#v14RangeParametersOutsideTheViewersAccessAreNotFoundExactlyLikeUnknownIds` — `workspaceId` 5종(다른 워크스페이스·남의 개인 워크스페이스·프로젝트 ID·Task ID·사용자 ID) × 3 엔드포인트, `projectId` 8종(같은 워크스페이스 비구성원·보관된 비구성원·다른 워크스페이스·남의 개인 프로젝트·워크스페이스 ID·Task ID·자기 개인 워크스페이스 ID·사용자 ID) × 2 — 무작위 UUID 와 problem 필드 단위로 같고 대문자 UUID 도 같다. 대조: 읽을 수 있는 범위는 대문자·소문자가 같은 200. 형식 오류 8종(UUID 아님·하이픈 없음·짧은 형식·`urn:uuid:`·37자·35자·중괄호·쉼표) + 반복(같은 값 두 번·숨은 값 + 읽을 수 있는 값)은 400 `INVALID_FORMAT`(위치 = 파라미터), 비로그인은 형식보다 401 이 먼저, 쿼리 형식 400 이 범위 404 보다 먼저(G17). 빈 값은 P7-S-02 |
| 7 | 응답 시간 존재 오라클(P3-S-02 기준 — "있지만 읽을 수 없음"이 SQL 을 더 실행하는가) | **결함 없음**(반증) | `Phase7DashboardInputSecurityTest#existingButUnreadableRangesRunExactlyTheSameSqlAsUnknownOnes` — 프로젝트 대시보드·`projectId`·`workspaceId` 의 "있지만 읽을 수 없음"(같은 워크스페이스 비구성원·보관된 비구성원·다른 워크스페이스·남의 개인 워크스페이스)이 무작위 UUID 와 같은 SQL(접근 판정 한 문장 — 세션 문장 제외, 수·순서·모양)을 실행한다(G16 에서 빨강). 실제 HTTP 측정(스크래치 — 쌍 600개 교차 × 4종): 중앙값 차이 −0.10 ~ +0.08 ms, Mann-Whitney \|z\| ≤ 1.03 — 구별되지 않는다 |
| 8 | 입력 엄격성·비용 상한 — 정렬 주입·허용 목록·개수 상한·대량 반복 | **결함 없음** + P7-S-05 | `#sortFiltersAndPagesAreStrictAndRejectedOnesNeverReachTheTaskSql` — 정렬 20종(다른 오퍼레이션의 필드·열 이름 `t.title`·`due_date`·`;DROP TABLE`·`(select 1)`·`CASE WHEN`·대문자 방향·빈 방향·`title asc`) 400 `sort` 이고 **거부된 요청은 `tasks` 를 읽는 SQL 을 하나도 실행하지 않는다**(측정 — 대조군: 허용된 정렬은 실행), 키 4개 `TOO_LONG`, 카테고리 5개·중복·소문자·쉼표 400, 담당자 50개 200·51개 `TOO_LONG`·대소문자만 다른 중복 `DUPLICATE`·**1,000개도 400 이고 SQL 없음**, `size`·`page` 경계(int32 끝은 빈 페이지 — 500 없음). 실제 HTTP: 51개는 앱 400, 요청 줄 약 14 KB(300개)는 컨테이너 400(헤더 상한 8 KB — ERROR 없음). 정수 표기의 관대함은 P7-S-05 |
| 9 | 빈 값·날짜 경계 | **P7-S-02·P7-S-03 (LOW)** | P7-3 |
| 10 | 거부 본문의 값 반사·캐시 | **결함 없음** | `#rejectionsNeverEchoTheValueAndDashboardResponsesAreNeverCached` — 7 파라미터에 카나리 `<script>` 값 → 400 본문에 값 없음·내부 정보 없음, 200·404·400·401 모두 `Cache-Control: no-store`·`X-Content-Type-Options: nosniff`(사용자별 집계가 공유 캐시에 남지 않음) |
| 11 | 성능 공격면 — 큰 접근 목록, 다른 테넌트의 소음 | **P7-S-04 (LOW)** + 소음은 결함 없음 | P7-3. 다른 테넌트 프로젝트의 지연 10만·임박 2.5만 Task 는 피해자의 대시보드(6~8 ms)를 바꾸지 않는다(측정 — 범위 `IN` 의 인덱스 다이브가 정확해 프로젝트 인덱스를 고른다, 소음 0 일 때만 전역 인덱스 `ix_tasks__archived_at_status_category_due_date` 를 고르지만 행이 없어 무해) |
| 12 | Phase 6 인계 — 쿼리 문자열의 서로게이트 | **P7-S-01 (MEDIUM, CONFIRMED)** | P7-3 |
| 13 | Phase 6 인계 — multipart 파일명·텍스트 파트의 서로게이트 | **결함 없음** | `Phase7QueryDecodingHttpSecurityTest#surrogateBytesInMultipartFileNamesAndPartsNeverReachStorageAsLoneSurrogates`(실제 Tomcat) — 8 표기(RFC 5987 `filename*` 의 CESU 단독·쌍, 따옴표 안 원시 바이트, RFC 2047 UTF-8 B·Q, UTF-16, UTF-16BE, CESU-8)가 모두 201 이고 응답 `fileName` = DB `file_name` = 다운로드 `Content-Disposition` 을 디코드한 이름, 서로게이트·`?` 없음. 디코더가 U+FFFD 로 바꾸지 않는 것은 CESU-8 인코딩 단어뿐 — 앱 안에 진짜 짝 없는 서로게이트가 생기고 `AttachmentFileNames`(Cs 제거 — D-076)가 지운다("ab.txt", G15 에서 빨강). `filename*=UTF-16''…` 400, 텍스트 파트의 깨진 값·이름은 무시(201), 이름이 깨진 파일 파트는 400 `UNKNOWN_FIELD`, 500·ERROR 0 |
| 14 | 경로·HEAD | **결함 없음** | `#pathsHeadAndRepetitionAreBoundedBeforeTheApplicationDoesAnyWork` — 경로 세그먼트의 잘못된 UTF-8 은 앱 전에 컨테이너 400(서버 정보·스택 없음 — P6 관찰 3), `HEAD` 는 읽을 수 없는 프로젝트 대시보드 = 무작위 UUID(상태·`Content-Length`·본문 없음) |
| 15 | 데이터 노출 — `byAssignee`·`TaskSummary` 의 사람·부모·마일스톤 | **결함 없음**(코드·스키마 + 테스트) | 담당자는 `fk_tasks__project_members`(현재 구성원)라 `byAssignee` 의 사람은 그 프로젝트 구성원뿐(이미 `listProjectMembers` 로 보이는 이름) — 제거·강등 때 담당이 해제된다(`TaskMembershipCleanup`). 부모 Task·마일스톤은 같은 프로젝트(복합 FK — D-019). 응답은 `UserSummary`(이메일 없음 — 매트릭스·TS-14 가 `@example.com` 0 확인) |
| 16 | 의존성 | **결함 없음** | OSV 재조회 0건(runtime 87·test 157 패키지 — 대조: 3.5.10 은 4건), `npm audit --omit=dev` 0, 전체 moderate 7(개발 도구 — 권고 1개). P7-7 |

## P7-3. 결함 표

| ID | 심각도 | 판정 | 위치(파일:줄) | 재현 테스트 | 재현 절차 | 권고 수정 | 소유 |
|---|---|---|---|---|---|---|---|
| P7-S-01 | MEDIUM | **CONFIRMED**(실제 Tomcat 11.0.27 — 결정적) | Tomcat `Parameters` 가 첫 `getParameter*` 호출에서 디코딩 실패를 `org.apache.tomcat.util.http.InvalidParameterException`(메시지에 파라미터 이름과 **손상된 값**)으로 던진다 → 호출자: `apps/api/src/main/java/com/taskflow/shared/presentation/web/QueryBooleanBindingAdvice.java:33`(모든 바인더의 `@InitBinder` — `getParameterValues`), 모든 `@RequestParam`·`HttpServletRequest#getParameterValues`(예: `dashboard/presentation/rest/DashboardController.java:137`) → 전용 처리 없음 → `shared/presentation/rest/GlobalExceptionHandler.java:105-111`(`handleUnexpected` — 500 `INTERNAL_ERROR` + `log.error(…, ex)`; `:107` 주석은 "쿼리 문자열에는 토큰이 실릴 수 있어 경로만 남긴다"고 의도) | `security.Phase7QueryDecodingHttpSecurityTest#p7s01MalformedPercentEncodingAnywhereInTheQueryAnswers500AndLogsTheValue`·`#p7s01AnonymousRequestsReachTheSame500AndCanForgeLogLines` — **현재 동작을 고정한 녹색**(고치면 400 으로 뒤집는다) | (로그인) `GET /api/v1/dashboard/my-tasks?sort=%ED%A0%80`(짝 없는 서로게이트 U+D800 의 CESU 꼴) → 500. 값·이름 어디든(`?%ED%A0%80=1`), `%ED%B0%80`·`%FF`·`%C0%AF`(초과 길이)·`%E2%82`(끊김)·`%D8%00`, 원시 소켓의 `%ZZ`·`%`·`%u0041` 모두 같다 — 대시보드 4개·`listProjects`·`listTasks`·쓰기(`POST /workspaces?x=%FF` — 아무것도 만들지 않음) 전부. (비로그인) `GET /actuator/health?x=%FF` → 500, `GET /auth/csrf` 로 받은 토큰을 붙인 `POST /auth/login?x=%FF`·`/auth/register?x=%FF` → 500(보호된 GET 은 401, 토큰 없는 POST 는 403 이 먼저라 닿지 않는다). 요청 하나 = ERROR 1건 + 스택 약 140줄(탐색 실측). 값에 `%0A` 를 넣으면 공격자가 고른 글자가 **새 로그 줄의 처음부터** 찍힌다(테스트: `2026-01-01T00:00:00.000+09:00  INFO 1 --- [taskflow-api] P7S01-FORGED …`). 영향: ① 계약 위반 — 요청 형식 오류는 400(README §2.2)인데 아무나 500 을 만든다(경보·가용성 지표 오염) ② 로그 증폭 — 비로그인 요청 하나(수십 바이트)가 로그 약 140줄(레이트 리밋 없는 health — 디스크·로그 파이프라인 비용, 로그와 DB 가 같은 디스크면 P6-S-01 과 같은 장애 경로) ③ 로그 위조(CWE-117) — 기본 설정에서 비로그인이 진짜처럼 보이는 줄을 끼워 넣는다(감사·사고 분석 오도) ④ 처리기의 의도("쿼리 값은 로그에 남기지 않는다") 위반 — 남는 값은 요청자가 보낸 것이라 다른 사람의 비밀은 아니다. 응답 본문은 고정 문장(내부 정보 없음 — 테스트) | ① 컨테이너의 디코딩 실패를 앱의 400 으로: 보안 체인보다 앞의 서블릿 필터가 `request.getParameterMap()` 을 한 번 읽어 실패하면 400 `MALFORMED_REQUEST` problem(값·예외 메시지 없이, DEBUG 에 파라미터 이름만 — 필터라 액추에이터·다른 필터의 읽기까지 덮는다), 또는 `GlobalExceptionHandler` 가 `InvalidParameterException`(클래스 이름으로 — Tomcat 에 컴파일 의존하지 않게)을 400 으로. FIX-PROBE F1(처리기 쪽)로 확인: 재현 2개가 빨강으로 뒤집히고 보안 테스트 나머지는 녹색(P7-5) ② 로그 형식이 메시지·예외의 CR/LF 를 이스케이프(logback `%replace` 또는 구조화 JSON 로그 — Phase 8 운영 로깅, P6-S-05 ④와 함께) ③ 회귀: 재현을 400·로그에 값·위조 줄 없음으로 뒤집는다 | backend(shared — 웹 입력) · devops(로그 형식) |
| P7-S-02 | LOW | **CONFIRMED** | `apps/api/src/main/java/com/taskflow/shared/presentation/web/UuidFormatConfiguration.java:51-52`(`StrictUuidEditor` — 빈 값·공백은 null = "주지 않음"), 그 편집기를 쓰는 단일 UUID 쿼리: `dashboard/presentation/rest/DashboardController.java:78,89-90,112-113`, `project/presentation/rest/ProjectController.java:74-75`(`workspaceId`·`teamId`), `task/presentation/rest/TaskController.java:106`·`TaskViewController.java:48,61`(`milestoneId`). 빈 날짜(`dueBefore=`)도 Spring 기본으로 같다 | `security.Phase7DashboardInputSecurityTest#p7s02EmptyRangeParametersAreReadAsAbsentAndWidenTheRange` — **현재 동작을 고정한 녹색** | `GET /api/v1/dashboard/overview?workspaceId=` → 200, `workspaceId: null`, 범위 없는 요청과 같은 수(모든 워크스페이스). `projectId=`·공백(`"   "`)·`listProjects?workspaceId=`·`teamId=`·`my-tasks?dueBefore=` 도 "없음". 같은 요청의 다른 빈 값(`assigneeId=`·`statusCategory=`·`sort=`·`dueSoon=`)은 400. 영향: 범위를 좁히려던 클라이언트가 오류 없이 넓은 결과를 받는다(예: "W1" 제목 아래 모든 워크스페이스의 수). 요청자가 읽을 수 있는 것뿐이라 기밀성 영향 없음. 계약 `format: uuid`·README §3(형식 오류 400)·D-071 원칙과 어긋난다. 프런트는 지금 빈 값을 보내지 않는다(D-082) | D-071 의 원칙을 UUID·날짜 쿼리로 넓혀 빈 값·공백은 400 `INVALID_FORMAT`(위치 = 파라미터) — 경로 변수는 지금처럼 404(D-045). FIX-PROBE F2(편집기가 빈 값을 형식 오류로)로 확인(P7-5). README §4 문구와 Queen 결정(쿼리 일반 규칙) | backend(shared) · Queen(규칙) |
| P7-S-03 | LOW | **CONFIRMED** | `apps/api/src/main/java/com/taskflow/dashboard/presentation/rest/DashboardController.java:91-92`·`task/presentation/rest/TaskController.java:104-105`(`@DateTimeFormat(iso = ISO.DATE)` = `DateTimeFormatter.ISO_DATE` — 오프셋을 받고 연도 범위를 보지 않는다), 값은 그대로 바인딩(`task/infrastructure/persistence/JdbcTaskQueryRepository.java:423-430`·`TaskFilterSql`) | `security.Phase7DashboardInputSecurityTest#p7s03QueryDatesAcceptOutOfRangeYearsAndOffsetsAndYear10000InvertsTheFilter` — **현재 동작을 고정한 녹색** | `GET /api/v1/dashboard/my-tasks?dueBefore=%2B10000-01-01` → 200 **빈 결과**(마감일 있는 내 Task 전부가 나와야 한다), `dueAfter=%2B10000-01-01` → **전부**(없어야 한다) — DB 가 범위 밖 날짜를 이른 날짜처럼 비교해 필터가 뒤집힌다. `listTasks` 도 같다. `0999-12-31`·`0000-01-01`·`-0001-01-01`·`-999999999-01-01` → 200(결과는 우연히 맞다), `2026-11-05+09:00`·`Z`·`-12:00`·`+14:00` → 200(오프셋을 버린다). 영향: 요청자 범위 안의 결과가 틀릴 뿐 — 권한·500 영향 없음. 본문 날짜는 D-063 P4-S-02 로 400 인데 쿼리만 빈 곳 | 쿼리 `LocalDate` 를 엄격 해석(`uuuu-MM-dd`, 4자리 연도, `ResolverStyle.STRICT`) + 범위 1000-01-01 ~ 9999-12-31 → 밖은 400 `OUT_OF_RANGE`, 형식 밖은 `INVALID_FORMAT` — `QueryBooleanBindingAdvice` 와 같은 전역 `@InitBinder` 편집기(D-071 방식 — 원래 값으로 판정). 주의: `@DateTimeFormat(pattern = "uuuu-MM-dd")` 만으로는 `+10000` 이 통과한다(부호 있는 확장 연도). P7-S-02·P7-S-05 와 한 작업 | backend(shared — 쿼리 바인딩) |
| P7-S-04 | LOW | **CONFIRMED**(테스트 DB 측정 — 43만 개에서 500 까지) / 운영 영향(동시 부하·풀) **PLAUSIBLE** | `apps/api/src/main/java/com/taskflow/dashboard/application/DashboardQueryService.java:108-124`(요청마다 접근 가능한 프로젝트 **전부 — 보관 포함** — 를 앱으로 읽어 걸러 `IN` 목록을 만든다), `project/application/ProjectScopeQueries.java:40-44`·`project/infrastructure/persistence/JdbcProjectRepository.java:209-215`(상한 없음), `task/infrastructure/persistence/JdbcTaskQueryRepository.java:373`·`:411`(`project_id IN (:ids)` — 프로젝트 수만큼의 자리, 개수·항목 두 문장). 워크스페이스당 프로젝트 상한 없음(README §4.1 에 없다 — 워크스페이스 MEMBER 누구나 만든다, D-013a), 쓰기 레이트 리밋 없음(Phase 8) | 스크래치 측정(커밋하지 않음 — 수치가 기계에 달려 CI 로 고정하지 않는다: `p7-t05/probes/Phase7CostProbeScratchTest.java`·`Phase7PacketProbeScratchTest.java`, 결과 `probe2.txt`·`probe5.txt`) | 피해자 = 워크스페이스 OWNER(암묵 MANAGER — 워크스페이스의 모든 프로젝트가 범위), 내부자 = 같은 워크스페이스 MEMBER 가 프로젝트를 만든다(SQL 픽스처 — 앱이 만들 수 있는 행). 접근 프로젝트 1 / 1천 / 5천 / 2만 / 5만 개의 p50(MockMvc 순차): overview 7.7 / 33.9 / 54.4 / 141 / 259 ms, my-tasks 12.7 / 21.4 / 72.1 / 294 / 594 ms, overdue 11.1 / 30.5 / 138 / 534 / 1,074 ms(p95 1,729 ms) — 같은 조건의 `listProjects?size=100` 은 5.7 / 20.9 / 19.0 / 47.6 / 96.8 ms(SQL 접근 조건 + 페이지), 프로젝트 대시보드는 약 10 ms 그대로. 선형이고 상한이 없다. 20만 / 38만 개: 200 이지만 1.6 ~ 3.1 s, **43만 개: overview·my-tasks·overdue 가 500** — `IN` 문장이 서버 `max_allowed_packet`(16 MiB)을 넘어 MariaDB 가 `Got a packet bigger than 'max_allowed_packet' bytes` 로 **연결을 끊는다**(요청마다 풀 연결 하나를 잃는다), ERROR 로그에 자리표시자 43만 개짜리 SQL 이 통째로 남는다(값은 없다). `listProjects` 는 43만 개에서도 200(약 1 s). 영향: 가용성 — 내부자가 OWNER·ADMIN 의 대시보드(120초 폴링 — D-082)를 느리게 하다가 끝내 쓸 수 없게 한다. 되돌리기도 어렵다: 프로젝트 삭제 API 가 없고(D-018 — 보관만), 프로젝트를 소유한 구성원은 워크스페이스에서 제거할 수 없다(`ProjectMembershipCleanup` — 422 전체 거부) — 수십만 건을 하나씩 보관·이전해야 한다. 다른 테넌트의 데이터 양은 영향 없음(가설 11). NFR-122 대표 규모(측정 사용자 약 12 프로젝트)는 무관. 전제: 내부자가 프로젝트 생성 요청 수만 ~ 수십만 번(쓰기 레이트 리밋 없음 — Phase 8) | ① 범위를 SQL 로: 접근 조건(`VIEWER_FROM`·`ACCESSIBLE`)을 project 가 SQL 조각·뷰로 내주고 task 가 조인(역할 규칙의 정본은 project 에 남는다 — overview R2, D-083 이 택하지 않은 대안이라 Queen 판단) ② 또는 워크스페이스당 활성 프로젝트 상한(예: 1,000 — D-048 A-23 방식, 계약 변경) ③ Phase 8 쓰기 레이트 리밋에 프로젝트 생성 ④ 최소한 범위 조회에서 보관 프로젝트를 SQL 로 빼기(지금은 읽은 뒤 버린다). P7-T03 2단계 성능 측정에 "접근 프로젝트 수" 축을 더한다 | backend(dashboard·project) · Queen(상한·경계) · database-engineer(측정) |
| P7-S-05 | LOW | **CONFIRMED** | Spring 기본 문자열 → 정수 변환(`StringToNumberConverterFactory` → `NumberUtils.parseNumber` — `0x`·`#` 16진수, `trimAllWhitespace`, `+` 부호): `apps/api/src/main/java/com/taskflow/dashboard/presentation/rest/DashboardController.java:94-95,114-115` 외 모든 페이지 목록의 `page`·`size`, 삭제의 `version`(`long` — 같은 변환, 코드로 확인) | `security.Phase7DashboardInputSecurityTest#p7s05QueryIntegersAcceptHexInnerWhitespaceAndAPlusSign` — **현재 동작을 고정한 녹색** | `GET /api/v1/dashboard/my-tasks?size=0x64` → 200 `size: 100`, `size=%2364`(#64)·`0X0A`·`1%200`(→ 10)·`%2B20`·`%205%20`, `overdue?page=0x10` → `page: 16`. 범위 검사는 해석한 값에 걸린다(`0x65` = 101 → 400 `OUT_OF_RANGE`) — 우회 없음. 계약 `type: integer` 보다 넓은 해석(D-069 P5-S-03 불리언과 같은 부류 — 앞단 장비·감사가 다른 값을 본다) | 전역 `@InitBinder` 편집기로 정수 쿼리를 `-?[0-9]+` 만(D-071 방식) — P7-S-02·P7-S-03 과 한 작업 | backend(shared) |

CRITICAL·HIGH 결함은 없다. 권한 우회·데이터 노출(다른 워크스페이스·비구성원·보관 프로젝트·보관 Task·접근을 잃은 사람)은 찾지 못했다 — TS-14·M-39·M-40·V-14 전부 결함 없음. MEDIUM 1건 — P7-S-01(쿼리 디코딩 실패의 500·ERROR 로그·로그 위조, 비로그인 도달 — Phase 6 인계의 답), LOW 4건 — P7-S-02(빈 범위 파라미터)·P7-S-03(쿼리 날짜)·P7-S-04(접근 프로젝트 수에 선형인 비용)·P7-S-05(쿼리 정수 표기). 재현 테스트는 모두 **현재 동작을 단언한 녹색**이다(이름·Javadoc 에 결함 ID — 고치는 작업자가 뒤집는다), P7-S-04 는 측정만 했다(수치가 기계에 달려 고정하지 않음).

### 관찰 (결함 아님 — 계약·결정대로이거나 수용된 성격)
1. **프로젝트 대시보드의 접근 판정은 두 번**(`DashboardQueryService.project` 의 `requireRead` + `WorkflowQueryService.list` 의 `requireRead` — D-083 수용) — 한 겹을 빼도 같은 404 본문(코드 확인). 두 겹이 함께 기대는 유효 역할 규칙(`ProjectPolicies.effectiveRole`)은 G5 로 확인.
2. **`TaskDashboardQueries` 는 권한을 보지 않는 공개 API**(호출자가 범위를 정한다 — `TaskNotificationQueries` 선례): 지금 호출자는 dashboard 하나이고 범위 판정 뒤에만 부른다. 범위 판정 없이 부르는 새 호출자가 생기면 비접근 집계가 새는 구조 — 새 호출자를 더하는 변경은 보안 검토 대상(ArchUnit 허용 목록이 지금 다른 모듈의 사용을 막는다).
3. **범위와 집계 사이 한순간**(READ COMMITTED — overview·목록은 범위 한 문장 + 집계 한 문장): 범위를 읽은 직후 접근을 잃으면 그 응답 하나는 방금까지 읽을 수 있던 프로젝트를 센다 — 다음 요청부터 빠진다(가설 5). 수용(정보는 직전까지 볼 수 있던 것). 프로젝트 대시보드는 `REPEATABLE_READ` 한 스냅샷(D-083).
4. **같은 범위 파라미터를 두 번 주면 400**(Spring 이 쉼표로 합쳐 형식 오류 — `workspaceId=A&workspaceId=B`) — 첫 값을 쓰는 `size`·`page`·`dueSoon`(D-069 기록)과 다르다. 범위 쪽은 안전한 쪽(우회 없음 — 판정과 사용이 같은 값).
5. **모르는 쿼리 이름은 무시**(`workspaceid=`·이모지 이름 → 200, 범위 없음) — 계약이 쿼리의 추가 파라미터를 정하지 않는다(P7-S-02 와 같은 "조용히 넓어짐" 성격 — 클라이언트는 생성 타입을 쓴다).
6. **컨테이너 수준 400 은 problem 이 아니다**(경로의 잘못된 UTF-8·요청 줄 8 KB 초과) — P6 관찰 3 과 같음, 정보 노출 없음(테스트).
7. **짝 없는 서로게이트가 검색어 `q` 에 닿으면**(서블릿 컨테이너가 넘긴다고 가정 — MockMvc `param`) 거부되지 않고 드라이버가 `?`(0x3F)로 바꿔 `LIKE` 에 쓴다 — "a?b" 이름이 맞는다(P6-S-06 과 같은 기제, P6-FIX-B2 는 JSON 본문만 고쳤다). 대시보드의 UUID·enum·정렬·날짜·담당자 파라미터는 같은 값에 400. Tomcat 은 그런 값을 넘기지 않으므로(P7-S-01 — 디코딩 실패) 실제 영향은 없다 — `#unpairedSurrogatesThatReachQueryParametersAreRejectedOrObservedButNever500` 이 지금 동작을 고정한다(컨테이너를 바꾸면 다시 볼 것).
8. **이름이 깨진 파일 파트의 400 은 손상된 파트 이름("f�")을 `fieldErrors[].field` 로 되돌린다** — 요청자 자신이 보낸 이름이고 JSON 이라 무해(D-076 의 알 수 없는 파트 규칙).
9. **응답 시간**: 같은 SQL 이라 구별하지 못했다(가설 7) — DB 안의 일은 조금 다르다(있는 행은 조인 3번 더 — 마이크로초 수준). P3-S-02 와 달리 문장 수 차이가 없어 Phase 8 재검토 대상에 넣지 않는다.

## P7-4. 작성·실행한 부정 테스트

위치 `apps/api/src/test/java/com/taskflow/security/`. JSON 응답은 `Client` 의 계약 검증(스키마·오퍼레이션별 오류 코드)을 거친다. 기대값은 시드 정의에서 테스트가 직접 계산한다(제품 SQL·판정식을 쓰지 않는다). 존재 은닉은 무작위 UUID 의 problem 과 필드 단위로(`traceId`·`instance` 제외) 비교하고, 응답 본문에서 카나리·내부 정보·이메일을 찾는다. 테스트마다 새 사용자·워크스페이스(셀 순서와 무관). 기존 클래스·`SecurityWorld`·`RealHttpBrowser` 는 수정하지 않았다.

| 클래스 | 내용 | 수 | 결과 |
|---|---|---|---|
| `DashboardAccessSecurityTest` | TS-14 3(오라클·카나리 / 비접근 데이터 변경 차분 / 좁히기·넓히기·`assigneeId`) · M-39·M-40 매트릭스 36셀(4행 × 9열 — 참여자 VIEWER·암묵 MANAGER 2종 포함) · 계약 대조 가드 · 권한 회수 5단계(알림 포함) · V-14 | 42 | 42 통과 |
| `Phase7DashboardInputSecurityTest` | **P7-S-02·P7-S-03·P7-S-05 재현** · 정렬·필터·페이지·반복 상한(거부 시 `tasks` SQL 없음) · 값 반사·캐시 헤더 · "있지만 읽을 수 없음" = "없음"의 SQL · 앱 계층 서로게이트(관찰 7) | 7 | 7 통과 |
| `Phase7QueryDecodingHttpSecurityTest`(실제 Tomcat) | **P7-S-01 재현 2**(로그인 — 값·이름·쓰기, 비로그인 — health·로그인 + 로그 위조) · multipart 파일명 8 표기·텍스트 파트·파일 파트 이름 · 경로·HEAD·반복 상한 | 4 | 4 통과 |

기존 테스트와의 관계: 구현 작업자 테스트가 덮은 것 — MEMBER 한 사람의 기본 제외(비구성원·다른 워크스페이스·보관 프로젝트·보관 Task)·범위 404 몇 가지(다른 워크스페이스 `workspaceId`, 비구성원·다른 워크스페이스 `projectId`, 프로젝트 대시보드)·형식 400 22종·N+1(문장 수)·한 스냅샷·시간대 경계·임박 창 하나. 이번 클래스는 빈 곳(역할 열 전부와 전후 차분, 참여자 ≠ 담당, 암묵 MANAGER 의 범위·담당, 비접근 데이터 변경 차분, 좁히기·넓히기 합, `assigneeId` 추론, 회수 5단계·알림, 다른 종류 ID·남의 개인 워크스페이스·보관된 비구성원 프로젝트, 대문자·반복·빈 값, 쿼리 형식 ↔ 범위 순서, 정렬 주입과 거부 시 SQL 0, 반복 1,000, 값 반사·캐시, SQL 동일성(오라클), 날짜·정수 표기, 실제 Tomcat 의 디코딩·multipart·경로·HEAD)을 채웠다.

## P7-5. 가드 깨뜨려 보기 (D-030, 테스트 전략 §14.2)

worktree 안에서 실행기가 파일의 원래 바이트를 저장한 뒤 최소 변경(표식 `GUARD-BREAK Gn` / `FIX-PROBE Fn`) → 대상 테스트 클래스만 실행 → 결과(JUnit XML) 기록 → 원래 바이트로 되돌린다(회차마다 sha1 비교 — 모두 일치). F1·F2 는 가드가 아니라 **권고 수정안을 임시로 넣어 본 것(FIX-PROBE)** — 재현 테스트(현재 동작 단언)가 빨강이 되면 그 수정이 결함을 없앤다는 뜻이고, 함께 돌린 다른 테스트가 녹색이면 다른 동작을 깨지 않는다는 뜻이다. 최종 검증은 `./gradlew clean build`(되돌린 뒤 증분 빌드의 함정 회피). 결과 원본: 스크래치 `p7-t05/guard-results.jsonl`.

| # | 가드 (파일 — 무엇을 막는가) | 부순 방법 | 빨강이 된 테스트 | 실패 지점 = 기대? |
|---|---|---|---|---|
| G1 | `DashboardQueryService.scope` — 보관 프로젝트 제외(D-018) | `!project.archived()` → `true` | `DashboardAccess…` 5(TS-14 `projectCount` 2 → 3·보관 P4 의 Task 노출, 차분, 좁히기, 회수, V-14 의 "보관 P4 → 200 빈 결과") | 예 |
| G2 | 같은 곳 — `workspaceId` 교집합 | 조건 → `true` | `…Access…` 2(좁히기 — 전체 ≠ W1 + 개인, 회수 (a) 의 W1 범위 수) | 예 |
| G3 | 같은 곳 — `workspaceId` 의 `requireMember`(404) | 줄 주석 | `…Access…` 2(V-14 — 다른 워크스페이스 200, 회수 (d)) · `Phase7DashboardInput…` 1(SQL 동일성 — 404 가 아니다) | 예 |
| G4 | 같은 곳 — `projectId` 의 `requireRead`(404) | 줄 주석 | `…Access…` 6(V-14, 매트릭스 OTHER·NONMEM × 내 업무·지연의 `projectId=P` 200, 회수 (a)) · `…Input…` 1 | 예 — 비구성원·다른 워크스페이스 `projectId` 가 404 대신 200 빈 결과(존재 오라클) |
| G5 | `ProjectPolicies.effectiveRole` — 워크스페이스 MEMBER 의 비구성원은 역할 없음(두 겹 판정이 함께 기대는 규칙) | 명시 역할이 없으면 VIEWER | `…Access…` 7(매트릭스 NONMEM × 프로젝트 대시보드 404 → 200·내 업무·지연 `projectId`, TS-14 — P2 대시보드 200 에 카나리, 차분, 회수, V-14) · `…Input…` 1 | 예 — 범위 SQL(`ACCESSIBLE`)은 따로라 overview·목록의 Δ 는 그대로 0(다층 방어) |
| G6 | `JdbcProjectRepository.ACCESSIBLE` — 범위 SQL 의 접근 조건 | `('OWNER','ADMIN')` → `+ 'MEMBER'` | `…Access…` 6(매트릭스 NONMEM × overview·지연 Δ ≠ 0, TS-14·차분·좁히기·회수) | 예 — 프로젝트 대시보드·`projectId` 는 `requireRead`(유효 역할) 가 막아 녹색(다층 방어) |
| G7 | `JdbcTaskQueryRepository.dashboardPage` — 보관 Task 제외 | 조건 제거 | `…Access…` 2(TS-14 — 보관 Task 가 내 업무·지연에, 좁히기의 담당자별 지연) | 예 |
| G8 | `JdbcTaskQueryRepository.counts` — 집계의 보관 Task 제외(`Project.taskCounts` 와 같은 조각) | 조건 제거 | `…Access…` 2(TS-14 allTasks ≠ 오라클, W1 ≡ P1 대시보드) | 예 |
| G9 | `TaskDashboardQueries.myTasks` — 담당 = 나 | 담당자 집합 비움 | `…Access…` 6(매트릭스 VIEWER·참여자 VIEWER·WS-ADMIN·WS-OWNER 의 내 업무 Δ 0 → 2, TS-14, 회수 (b)) | 예 |
| G10 | `TaskDashboardQueries.overview` — `myTasks` 는 내 행만 | 모든 행 | `…Access…` 6(매트릭스 Δ myTasks, TS-14 myTasks ≠ 오라클, 회수 (b)) | 예 |
| G11 | `DashboardController.uuidList` — `assigneeId` 50개 상한 | 검사 끔 | `…Input…` 1(51개·1,000개) · `Phase7QueryDecodingHttp…` 1(실제 HTTP 51개) | 예 |
| G12 | `DashboardController.OVERDUE_SORT_FIELDS` — 지연 목록 정렬 허용 목록 | `title` 추가 | `…Input…` 1(`overdue sort=title` 200) | 예 |
| G13 | `ProjectScopeQueries.accessibleProjects` — 캐시 없음(권한 변경이 다음 요청부터) | 사용자별 정적 캐시 | `…Access…` 31(회수 (a) — 제거 뒤에도 P1 이 범위에: `projectCount` 기대 1 → 3, 매트릭스에서 새 프로젝트가 보이지 않는 셀 26, TS-14·차분·좁히기·V-14). 첫 실행은 패치가 `@Transactional` 과 메서드 사이에 필드를 넣어 컴파일 오류(테스트 0)였고 고쳐 다시 돌렸다 | 예 — 결과를 캐시하면 회수 시험이 잡는다 |
| G14 | `JdbcTaskQueryRepository.dashboardPage` — 프로젝트 범위 | `1 = 1 OR …` | `…Access…` 24(매트릭스 거부·제외 셀의 Δ·대조군, TS-14 카나리·오라클 등) | 예 |
| G15 | `AttachmentFileNames.isRemoved` — 짝 없는 서로게이트(Cs) 제거 | Cs 조건 제거 | `…QueryDecodingHttp…` 1(단언 3건 — 첫째 "RFC 2047 CESU-8 — 저장한 이름 = 응답한 이름": DB 는 드라이버가 `?` 로 바꿔 저장하고 응답은 짝 없는 서로게이트를 실은 다른 값) | 예 — 다른 표기는 디코더가 이미 U+FFFD 로 바꾸므로 이 층에 기대지 않는다(정규화가 CESU-8 경로의 유일한 방어) |
| G16 | `ProjectAccessService.access` — "있지만 읽을 수 없음"이 없는 ID 와 같은 일(오라클 흉내) | 읽을 수 없으면 문장 하나 더 | `…Input…` 1(SQL 동일성 8건) | 예 — 응답 본문은 그대로라 V-14·매트릭스는 녹색(문장 비교만 잡는다) |
| G17 | `DashboardController.listMyTasks` — 쿼리 형식 400 이 범위 404 보다 먼저(README §2.2) | 범위 판정을 정렬 판정 앞으로 | `…Access…` 1(V-14 의 `projectId=P2&sort=bogus` 400 → 404) | 예 |
| F1 | **FIX-PROBE** P7-S-01 — `GlobalExceptionHandler.handleUnexpected` 가 `InvalidParameterException`(클래스 이름)을 400 `MALFORMED_REQUEST` 로(값 없이 DEBUG) | 권고안 임시 적용 | `…QueryDecodingHttp…` 2(재현 — 로그인 9경로·쓰기·익명 health·로그인이 500 → 400, ERROR 0, 위조 줄 없음). 함께 돌린 `com.taskflow.security.*` 나머지 657 녹색(659 중 2) | 예 — 권고 ①(처리기 쪽)이 결함을 없애고 보안 테스트를 깨지 않는다. 필터 쪽은 MVC 밖에서 파라미터를 읽는 경로까지 덮는다 |
| F2 | **FIX-PROBE** P7-S-02 — `StrictUuidEditor` 가 빈 값·공백을 형식 오류로 | 권고안 임시 적용 | `…Input…` 1(재현 — `workspaceId=` 가 400 `INVALID_FORMAT`). 함께 돌린 `security.*`·`dashboard.*`·`project.*`·`task.*` 나머지 929 녹색(930 중 1) | 예 — 빈 UUID 쿼리를 형식 오류로 바꿔도 기존 동작(경로 변수 404 포함)을 깨지 않는다 |

## P7-6. 실행 결과

| 명령 | 결과 |
|---|---|
| `cd apps/api && ./gradlew test --tests 'com.taskflow.security.*'` (시작 기준 `61e6575`) | 606 tests, 0 failures(26 클래스, BUILD SUCCESSFUL 1m 16s) |
| 같은 명령(최종 — 새 3 클래스 포함, `clean build` 뒤) | **659 tests, 0 failures, 0 errors, 0 skipped**(29 클래스 — 새 53: 접근 42·입력 7·실제 HTTP 4, BUILD SUCCESSFUL 1m 8s). 재현 6개(P7-S-01 × 2·P7-S-02·P7-S-03·P7-S-05, 관찰 1)는 현재 동작을 단언한 녹색 |
| 가드 깨뜨려 보기 20회(가드 17 + FIX-PROBE 2 + G13 재실행 1 — 위 표) | 가드 17 모두 기대한 단언에서 빨강(G5·G6·G15·G16 은 다른 층이 막는 셀이 녹색으로 남는 모습도 표에 적었다 — 다층 방어), FIX-PROBE F1·F2 는 재현만 빨강·함께 돌린 테스트 녹색. 원복: 회차마다 sha1 일치, 끝에 `git diff -- apps/api/src/main` 비어 있음, `GUARD-BREAK`·`FIX-PROBE` 표식 0 |
| `cd apps/api && ./gradlew clean build` (원복 뒤 최종) | **1,978 tests, 0 failures, 0 errors, 0 skipped**(200 스위트, BUILD SUCCESSFUL 4m) — 기준 1,925 + 새 53. ArchUnit·계약 드리프트·마이그레이션 포함, 의도된 빨강 없음(재현 테스트는 현재 동작을 단언한 녹색) |
| 스크래치 탐색·측정 5종(커밋하지 않음 — `p7-t05/probes/`) | MockMvc 탐색(범위 파라미터 경계 40·날짜 17 × 3·문장 순서·헤더·반사·HEAD/OPTIONS), 비용(다른 테넌트 소음 0/2만/10만 + EXPLAIN, 접근 프로젝트 1/1천/5천/2만/5만), 패킷 경계(접근 프로젝트 20만/38만/43만), 실제 HTTP 1(쿼리 바이트 11종 × 9 경로·multipart 파일명 12·파트 4·로그·응답 시간 600쌍 × 4), 실제 HTTP 2(익명 도달 11 경로·CSRF 순서·원시 소켓 `%ZZ`·`%`·`%u0041`·로그 위조·요청당 로그 줄 수) |
| `cd apps/web && npm audit --omit=dev --audit-level=high` | found 0 vulnerabilities(2026-11-07) |
| `cd apps/web && npm audit` | moderate 7 — `minimatch` GHSA-g3hv-75wg-m249 하나(개발 도구 — Phase 6 의 15건과 같은 권고, 의존성 파일 변경 0) |
| OSV `querybatch`(Gradle `runtimeClasspath` 87·`testRuntimeClasspath` 157 패키지 — 보낸 것은 Maven 좌표뿐) | 권고 0건. 대조 질의 `mariadb-java-client` 3.5.10 → 4건·3.5.11 → 0건(도구가 동작함) |

## P7-7. 의존성

- Phase 7 는 의존성을 바꾸지 않았다(`5e57746`(Phase 6 게이트)`..61e6575` 에서 `apps/api/build.gradle`·`apps/web/package.json`·`package-lock.json` 변경 0).
- 백엔드(Java): OSV 공개 API(`api.osv.dev/v1/querybatch` — 무료, 보낸 것은 `group:artifact:version` 뿐)로 `./gradlew dependencies` 의 `runtimeClasspath` 87·`testRuntimeClasspath` 157 패키지를 다시 조회했다(2026-11-07, 스크래치 `p7-t05/osv_query.py`·`osv-result.json`) — **0건**(Spring Framework 7.0.10·Security 7.1.2·Session 4.1.1·Tomcat 11.0.27·Jackson 3.1.7·Flyway 12.4.0·Logback 1.5.38·HikariCP 7.0.2·MariaDB Connector/J 3.5.11 등). 한계: OSV 에 없는 권고, 도달 가능성 분석, Gradle 플러그인·빌드 도구 클래스패스는 보지 않았다(UNVERIFIED).
- 프런트: 운영 의존성 0, 개발 의존성 moderate 7(위 — D-063 기록대로 Phase 8).

## P7-8. 검증하지 못한 범위·남은 위험

- **P7-S-04 의 운영 영향**: 측정은 테스트 DB(Testcontainers·MockMvc 순차)에서 접근 프로젝트 43만 개까지(시간은 5만 개까지 반복 측정, 20만·38만·43만은 한 번씩). 동시 요청·120초 폴링의 누적 부하, 43만 개의 연결 끊김이 풀·다른 사용자에게 주는 영향, 운영 DB 의 `max_allowed_packet` 값은 재지 않았다(PLAUSIBLE). 대표 규모(NFR-122)는 P7-T03 2단계 몫.
- **P7-S-01 의 다른 서블릿 컨테이너·앞단**: Tomcat 11.0.27 에서만 확인. nginx 등 앞단이 잘못된 퍼센트 인코딩을 먼저 거르는지(Phase 8 배포)와 로그 수집 경로(전송·보관·접근 통제)는 범위 밖. 로그 위조는 콘솔 패턴(기본 Logback)에서 확인 — 운영 로그 형식(JSON 등)에서의 모양은 UNVERIFIED.
- **E2E(Playwright)**: 돌리지 않았다(다른 작업자가 E2E 포트·DB 를 쓰는 중 — Queen 지시). 화면의 비접근 데이터 비노출은 P7-T04 의 E2E-11.
- **응답 시간 오라클**: 같은 기계·작은 DB 의 교차 측정에서 구별되지 않았다 — 원격·부하·큰 DB 에서의 통계적 측정은 하지 않았다(문장 수가 같아 위험 낮음).
- **`TaskDashboardQueries` 의 다른 호출자**: 없다(관찰 2) — 새 호출자는 검토 대상.
- 다중 인스턴스·세션 쿠키 심기·Java 의존성의 도달 가능성 — 앞 단계와 같이 범위 밖/미검증.

### 수정 라운드·다음 단계에 넘길 것
1. P7-S-01(MEDIUM): 쿼리 디코딩 실패 → 400 `MALFORMED_REQUEST`(앞단 필터 권장), ERROR·값·스택 없음, 로그의 CR/LF 이스케이프(devops — Phase 8 운영 로깅과 함께). 재현 2개를 뒤집는다.
2. P7-S-02·P7-S-03·P7-S-05(LOW): 쿼리 스칼라 엄격화 한 작업 — 빈 UUID·날짜 400, 날짜 `uuuu-MM-dd` + 1000 ~ 9999 범위, 정수 `-?[0-9]+`(D-071 의 전역 `@InitBinder` 편집기 방식). README §4 문구(Queen). 재현 3개를 뒤집는다.
3. P7-S-04(LOW): 범위를 SQL 로 옮기거나 워크스페이스당 프로젝트 상한 — Queen 판단(모듈 경계·계약). P7-T03 2단계 성능에 "접근 프로젝트 수" 축.
4. testing-strategy 갱신 목록(보고 — 이 작업은 고치지 않았다): §5.2 TS-14 의 예정 클래스를 실제 이름으로, §6.2 M-39·M-40 의 "포함" 뜻(내 업무 = 범위에 들고 담당일 때만 — 참여 ≠ 담당, 암묵 MANAGER 는 담당자가 될 수 없다), §6.8 V-14 를 `projectId`·대시보드 3 목록·대문자·반복·빈 값(P7-S-02)까지, §6.9 의 M-39 ~ M-40 행을 구현된 3 클래스로, 새 V 행 제안(쿼리의 잘못된 퍼센트 인코딩 400 — P7-S-01, 쿼리 날짜·정수 표기 — P7-S-03·05), §12 에 접근 프로젝트 수 축(P7-S-04).

## P7-9. 조치 결과 (P7-FIX-B1 — 2026-11-07, D-086·D-089)

| ID | 상태 | 고친 곳 | 회귀 테스트 | 메모 |
|---|---|---|---|---|
| P7-S-01 | **조치됨** | `shared.presentation.web.QueryDecodingFilter`(보안 체인·세션 앞 — Tomcat 11.0.27 과 같은 판정 `QueryStrings` + 폼·multipart 밖에서 컨테이너 해석 강제), `GlobalExceptionHandler`(Tomcat `InvalidParameterException` 안전망) | 재현 2개 뒤집음(`Phase7QueryDecodingHttpSecurityTest#p7s01…`), `MalformedQueryHttpSecurityTest`·`QueryStringsTest`·`QueryDecodingFilterTest`·`QueryDecodingFilterOrderTest`·`ContainerParameterFailureTest` | 400 `MALFORMED_REQUEST`(인증·CSRF 판정보다 먼저, 쿠키 없음, 보안 헤더 동일), 로그는 값·쿼리·스택 없는 INFO 한 줄. 새로 덮은 변종: `?=1`, 파라미터 1,001개(전에는 500). 같은 종류로 **PUT·PATCH·DELETE 폼 본문의 깨진 `%`**(Boot `FormContentFilter` — 비로그인 500 + ERROR)도 필터를 꺼서 조치(`FormContentHttpSecurityTest`). 로그 전반의 CR/LF 이스케이프는 Phase 8 운영 로깅 |
| P7-S-02 | **조치됨** | `QueryScalarBindingAdvice`(전역 `@InitBinder`)·`RequestErrors` | 재현 뒤집음(`Phase7DashboardInputSecurityTest#p7s02…`), `QueryScalarStrictnessSecurityTest`·`QueryScalarBindingAdviceTest` | 빈 값·공백 UUID·날짜 → 400 `INVALID_FORMAT`(필수 파라미터의 빈 값은 기존대로 `REQUIRED`) |
| P7-S-03 | **조치됨** | 같은 곳(`DateTimeTexts` STRICT) | `#p7s03…` 뒤집음 | 오프셋·시각 꼬리·5자리 연도 → `INVALID_FORMAT`, 0000~0999 년 → `OUT_OF_RANGE` — D-063 의 쿼리 날짜 예외는 D-086 으로 Superseded |
| P7-S-04 | 미조치(Phase 8) | — | — | 접근 프로젝트 수 비용 — 프로젝트 생성 레이트 리밋·워크스페이스당 상한과 함께(D-086). P7-T03 2단계가 "접근 프로젝트 수" 축을 기록 |
| P7-S-05 | **조치됨** | 같은 곳 | `#p7s05…` 뒤집음 | 정수 `-?[0-9]+` 만 — 16진수·`#`·`+`·공백·전각 숫자 → `INVALID_FORMAT` |

실행: 작업자 clean build 2,128(새 150), 가드 13곳 빨강(필터 등록·컨테이너 해석 강제·판정기·보안 헤더·로그 값·안전망·빈 UUID·편집기·날짜 파서·필수 구별·FormContentFilter·`+` 허용·필터 순서). **Queen 재실행 main clean build 2,138·210 묶음 녹색**, Queen 가드(필터 무력화) → 4 빨강. 이로써 Phase 7 의 CRITICAL·HIGH 0, MEDIUM 0(P7-S-01 조치), LOW 미조치 1(P7-S-04 — Phase 8).


---

# Phase 8 (P8-T20) — 1단계: 미룬 항목 판정 (반증형)

> 작성: security-reviewer (P8-T20 1단계 — 팩토리 task `T-20261108-103657-f179`) · 2026-11-08 · 기준 커밋 `32e923e`(main) · worktree `JARVIS-Dev-Factory/runtime/worktrees/taskflow/T-20261108-103657-f179`(브랜치 `jf/T-20261108-103657-f179`) · 방식: 반증 — `.claude/skills/taskflow-security-review`.
> 범위: Phase 3~7 이 Phase 8 로 미룬 항목 + D-095·D-096 이 넘긴 입력. 2단계(Phase 8 변경의 반증 검토 — T01~T07·T14~T16 병합 뒤)는 따로 쓴다. 로그 주입 판정은 P8-T05·2단계 몫.
> 운영 코드는 고치지 않았다 — 가드 깨뜨려 보기의 임시 변경은 실행기(스크래치 `p8/t20-guards/guard_break.py`)가 원래 바이트로 되돌렸고(회차마다 sha1 일치), 끝에 `git status` 는 새 테스트 파일뿐이었다. 작업자 두 명이 이어서 했다 — 1번째가 HIGH(P8-S-01)를 찾아 중단 규칙대로 멈췄고, Queen 결정(수정 카드 **P8-FIX-B3**, 회귀 테스트도 그 카드 소유) 뒤 2번째가 나머지를 했다. 앞 절의 수용된 위험(S-02·S-03·D-063·D-069 관찰)은 다시 보고하지 않는다.

## P8-1. 기준선

| 항목 | 결과 |
|---|---|
| `cd apps/api && ./gradlew test --tests 'com.taskflow.security.*'`(`32e923e`, 11:19~11:21 KST) | 36 클래스 · **692 테스트, 실패·오류·건너뜀 0**(1m 15s) |
| 결함 ID ↔ 회귀 테스트(grep) | S-01~03, P3-S-01·02, P4-S-01·02, P5-S-01~05, P6-S-01~06, P7-S-01~05 모두 테스트 이름·Javadoc 에 ID 가 있다. 각 Phase 의 가드 기록은 다시 돌리지 않았다(그 Phase 의 기록 그대로) |
| 의존성 파일 | `32e923e` 대비 `apps/api/build.gradle`·`apps/web/package.json`·`package-lock.json` 변경 0 |

## P8-2. 항목별 판정

| # | 항목 (출처) | 판정 | 근거 (테스트·측정) | 권고 |
|---|---|---|---|---|
| 1 | JSON 요청 본문 크기 상한 (Phase 3 남은 위험) | **P8-S-01 · HIGH · CONFIRMED** | P8-3 — 비로그인 OOM(측정) | **P8-FIX-B3**(Queen) |
| 2 | 응답 시간 존재 오라클 (P3-S-02 · D-059 · D-063 — "조인 1회로 합칠지") | **CONFIRMED(구조) · LOW · D-059 수용 유지** | `Phase8DeferredItemsSecurityTest#p3s02…` — 경로에 프로젝트가 없는 읽기의 "있지만 읽을 수 없는" ID 는 없는 ID 보다 문장이 많다: `/tasks/{id}`·`/comments`·`/attachments`·`/activities` 1 → 2, `/attachments/{id}/preview` 1 → 3(앞부분은 같은 문장). 대조 `/projects/{id}` 1 = 1. 시간은 재지 않았다 — 더 붙는 것은 PK 조회 1~2개(P7 가설 7 의 600쌍 측정에서 같은 문장 수는 구별되지 않았다) | 합치지 않는다(T21 범위 아님) — 경로 5종의 접근 판정을 모듈마다 다시 짜야 하고(회귀 위험), 얻는 정보는 UUIDv7 ID 를 이미 아는 공격자에게 "존재 여부"뿐. 원격·부하 상태의 통계 측정은 UNVERIFIED |
| 3 | JSON 중복 키 (P6-9.4 #2) | **P8-S-03 · LOW · CONFIRMED** | P8-3 | P8-T21 ③ 채택 |
| 4 | `Cross-Origin-Resource-Policy` (P6-3 관찰 9) | **P8-S-04 · LOW · CONFIRMED** | P8-3 | P8-T21 ② 채택 |
| 5 | 이미지 디코드 폭탄 (U-11) | 서버 **NOT-A-DEFECT** / 브라우저 **UNVERIFIED** | main 에 `javax.imageio`·`java.awt`·`BufferedImage` 0(grep) — 서버는 바이트로 형식만 판별하고 디코드하지 않는다. 미리보기 `<img>` 의 브라우저 디코드는 E2E 없이 보지 않았다. 고정 테스트(ArchUnit)는 쓰지 않았다 | 브라우저 쪽은 E2E 슬롯이 있을 때(P8-T15) |
| 6 | slowloris · 스레드 고갈 (P6-8 — 앞단 없이 미측정) | API 단독 **P8-S-02 · LOW · CONFIRMED(동작)** / 배포(nginx 뒤) 악용은 **PLAUSIBLE → 낮음** | P8-3. nginx(설정 읽기): `proxy_request_buffering` 기본 on(본문을 다 받은 뒤 API 로), `client_header_timeout`·`client_body_timeout` 기본 60 s, `limit_conn`·`limit_req` 없음, `worker_connections 1024`(`nginx.conf:22`, `worker_processes auto`) — 느린 연결은 nginx 의 연결 칸(이벤트 기반)을 쓰고 API 스레드는 쥐지 못한다. nginx 연결 고갈은 재지 않았다(UNVERIFIED) | nginx 카드(T25·T15 — C-8): 머리·본문 시간 제한 10~15 s, IP 당 `limit_conn`. API 포트를 앞단 밖에 노출하지 않음(2단계 compose 점검) |
| 7 | D-095 — 방화벽·ERROR 디스패치 400 에 보안 헤더 없음 | **P8-S-05 · LOW · CONFIRMED** | P8-3 | Queen(P8-T07 의 헤더 기준 결정을 바꾸는 일) |
| 8 | D-095 — 방화벽 거부가 세션 `LAST_ACCESS_TIME` 을 갱신 | **NOT-A-DEFECT** | `Phase8HttpEdgeSecurityTest#d095AFirewallRejectionTouchesTheSession…` — 쿠키 실은 `//` 거부 400 이 마지막 접근 시각을 바꾼다(측정 …510921 → …510958, 받아들인 요청 뒤 …510989). 받아들여진 요청과 같다 — 쿠키 주인, 또는 `SameSite=Lax` 가 쿠키를 싣는 최상위 이동(교차 사이트 링크)만 보낼 수 있고, 그 링크를 `/api/v1/auth/me` 로 걸어도 같은 일(유휴 만료 연장)이 된다. 쿠키 없는 거부는 세션을 만들지 않고 세션 쿠키를 내리지 않는다 | 없음(컨테이너 거부는 이미 쿠키를 지운다 — P8-T07) |
| 9 | D-095 — nginx 가 인증 전 21 MiB 본문을 버퍼링 | **P8-S-01 에 흡수** | `nginx.conf:122` `client_max_body_size 21m` 이 `/api/` 전체(업로드용 하나뿐) — P8-S-01 은 16 MiB 로 재현 | P8-FIX-B3 ③ |
| 10 | D-095 — nginx 자체 오류(502·413·`%00`·`%ZZ`)는 HTML | **P8-S-06 · LOW · CONFIRMED(실측)** | P8-3 | nginx 카드(T25·T15) |
| 11 | Connector/J `VERIFY_FULL` 의 redirect (D-096) | **NOT-A-DEFECT**(바이트코드) | mariadb-java-client 3.5.11 `StandardClient.redirect`(javap): `permitRedirect` 가 없으면 `redirectByDefault()` = `sslMode == VERIFY_FULL` 또는 (허용 + SSL) → 켜짐. 새 설정 = `context.getConf().toBuilder()` + `addresses`(호스트·포트) + `user`/`password`(있을 때만) — **TLS 옵션(`sslMode`·`serverSslCert`·`fallbackToSystemTrustStore`)은 그대로 상속**, 새 호스트도 같은 CA·호스트 이름 검증. redirect 값은 이미 검증된 TLS 연결의 OK 패킷으로만 온다. 남는 것: 진짜(또는 같은 CA 가 서명한) 서버가 자격 증명을 다른 인증 호스트로 보내게 할 수 있음 | 선택적 다층 방어 `permitRedirect=false`(P8-FIX-B2·D-097 과 함께 — `application-prod.yml`, C-8) |
| 12 | `Accept-Language` 엔진 밸브의 비동기 재디스패치 (D-096) | **NOT-A-DEFECT**(바이트코드) | tomcat-embed-core 11.0.27 `CoyoteAdapter.asyncDispatch` 가 `Engine.getPipeline().getFirst().invoke` 를 부른다(javap) → 엔진 밸브가 다시 돈다. main 에 비동기 엔드포인트 없음(`StreamingResponseBody`·`DeferredResult`·`Callable<`·`SseEmitter`·`startAsync`·`WebAsyncTask` grep 0) | 없음 |
| 13 | 다중 인스턴스 가정 (S-03 · D-053) | **릴리스 한계**(결함 아님 — 설계 범위) | 인스턴스마다 따로인 상태: 레이트 리밋 인메모리(D-031·D-053 — 한도 N배, 재기동 시 초기화, 키 축출 S-03), 마감 알림 스케줄(인스턴스마다 돈다 — dedupe 로 중복 알림은 없고 비용 N배, P6-8), 첨부 로컬 파일 저장소(`taskflow.storage.dir` — 같은 볼륨 공유 필요, ADR-008). 세션(Spring Session JDBC)·CSRF(쿠키)는 공유돼 문제없다 | 릴리스 문서 문구(제안): "TaskFlow 는 API 인스턴스 1개를 전제로 한다. 2개 이상이면 레이트 리밋이 인스턴스마다 따로 세어져 한도가 인스턴스 수만큼 늘고 재기동하면 초기화되며, 첨부 저장소는 모든 인스턴스가 같은 볼륨을 써야 하고, 마감 알림 작업이 인스턴스마다 돈다(중복 알림은 막지만 비용이 는다)." |
| 14 | `users.findById` 가 `password_hash` 를 읽음 (Phase 3 관찰 — P8-T21 ④) | **NOT-A-DEFECT** | `JdbcUserRepository.java:25-26`(`COLUMNS` 에 `password_hash`)·`:64-65`(`findById`). 호출자: `UserQueryService.java:32`(요약 — 해시를 버린다)·`:61`, `UserSettingsService:38·51`, `PasswordResetService:113`·`PasswordChangeService:68`(해시가 필요). `User.toString` 이 해시를 가리고(`User.java:42-44`) 응답은 DTO — 해시가 응답·로그로 나가는 경로를 찾지 못했다(코드 읽기). 남는 것은 BCrypt 해시가 힙에 더 자주 있다는 것뿐 | T21 에서 하지 않음(P8-8) |
| 15 | 의존성 (OSV 재조회 · `npm audit`) | **결함 없음** | P8-7 — OSV 87 좌표 0건(대조 4건), `npm audit --omit=dev` 0 | — |

## P8-3. 결함 표

| ID | 심각도 | 판정 | 위치(파일:줄) | 재현 테스트 | 재현 절차·증거 | 권고 수정 | 소유 |
|---|---|---|---|---|---|---|---|
| P8-S-01 | **HIGH** | **CONFIRMED**(측정) | `apps/api/src/main/java/com/taskflow/shared/presentation/web/JsonInputConfiguration.java:78-84`(본문 상한·`StreamReadConstraints` 설정 없음 — jackson-core 3.1.7 기본 `DEFAULT_MAX_STRING_LEN = 100000000`·`DEFAULT_MAX_DOC_LEN = -1`·`DEFAULT_MAX_TOKEN_COUNT = -1`, javap). 서버 차원 본문 상한 없음(Tomcat `maxPostSize` 는 폼만 — 254자 상한은 Bean Validation 이 문자열을 다 만든 뒤 판정). `deploy/docker/web/nginx.conf:122`(`client_max_body_size 21m` — `/api/` 전체). `apps/api/Dockerfile:61`(`-XX:+ExitOnOutOfMemoryError`) | **회귀 테스트: P8-FIX-B3**(Queen 결정 — 이 카드는 두지 않는다). 측정 원본: 스크래치 `p8/t20-probes/ScratchP8T20BodyProbeTest.java`·`probe-body-oom.log`(커밋 안 함) | ① MockMvc: 비로그인(공개 `/auth/csrf` 토큰만) `POST /api/v1/auth/login` 본문의 8 MiB 이메일 — **본문 8,388,664 B → 요청 스레드 할당 160,009,736 B(19.1배)**, 400 `VALIDATION_FAILED`(email 길이·형식), 413 아님. ② 실제 Tomcat(RANDOM_PORT, 테스트 JVM 힙 512 MiB, load 3.0~3.6): 16 MiB 이메일 로그인 K개 동시 — K = 1·2·4·6 은 400(힙 정점 합 331·578·579·610 MiB), **K = 8 → `java.lang.OutOfMemoryError: Java heap space`**(요청 스레드 — 응답 500 × 2·연결 실패 1·400 × 5, ERROR 스택). 같은 IP 약 3초 21요청에 429 없음(검증 400 이 레이트 리밋보다 먼저). 영향: 비로그인 공격자가 nginx 21m 안쪽 본문 몇 개로 힙을 고갈시킨다 → 운영 JVM 종료(`ExitOnOutOfMemoryError`) → 단일 인스턴스(D-053) API 전체 중단(재시작 정책까지). 힙이 크면 필요한 동시 요청 수만 는다(운영 메모리 한도는 P8-T15 미정). 로그인 사용자(가입 자유)는 모든 JSON 엔드포인트. 19배 할당의 구성은 분해하지 않았다(UNVERIFIED) | ① `JsonInputConfiguration` 에서 JsonFactory `StreamReadConstraints`(`maxDocumentLength` 예 1 MiB, `maxStringLength` = 계약 최대 문자열 × 4 바이트 여유) ② multipart 밖 요청 본문 상한 필터(`Content-Length` 초과 → 413 `PAYLOAD_TOO_LARGE`, chunked 는 세는 스트림) ③ nginx `/api/` 기본 `client_max_body_size 1m` + 업로드 두 경로만 21m(C-8 nginx 묶음). 회귀: 413·작은 할당 + 동시 요청 프로브 | **P8-FIX-B3**(Queen) |
| P8-S-02 | LOW | **CONFIRMED**(API 단독 동작) / 배포 악용 PLAUSIBLE(낮음 — nginx 가 본문을 버퍼링) | `apps/api/src/main/resources/application.yml:88-91`(`server.tomcat` 은 `max-part-header-size` 뿐 — 커넥터 기본값) | `Phase8HttpEdgeSecurityTest#slowlorisConnectorLimitsAreTheContainerDefaults`·`#slowlorisASlowBodyHoldsARequestThreadWhileSlowHeadersDoNot`(현재 동작) | 커넥터 실측: `Http11NioProtocol`, `connectionTimeout` 60000·`keepAliveTimeout` 60000·`maxThreads` 200·`maxConnections` 8192·`acceptCount` 100, 플랫폼 스레드 풀. 머리를 끝내지 않은 연결 3개 → 활성 요청 스레드 0(NIO 폴러가 기다린다), 공개 CSRF 토큰으로 로그인 머리를 끝내고 본문 몇 바이트만 보낸 연결 3개 → 1.5 s 뒤에도 활성 3(풀 10/200). 본문 읽기의 시간 제한은 바이트마다 다시 세는 60 s — 바이트를 60 s 안에 하나씩 흘리면 스레드를 계속 쥔다. API 포트에 직접 닿으면 연결 200개로 API 전체가 멈춘다는 뜻 | nginx: `client_body_timeout`·`client_header_timeout` 10~15 s, IP 당 `limit_conn`, 요청 본문 버퍼링 유지(끄지 않는다). API 포트 비노출. 필요하면 API `server.tomcat.connection-timeout` 을 줄인다(C-8 yml) | devops(nginx — T25·T15) |
| P8-S-03 | LOW | **CONFIRMED** | `JsonInputConfiguration.java:78-84`(`STRICT_DUPLICATE_DETECTION` 꺼짐 — Jackson 기본) | `Phase8DeferredItemsSecurityTest#p8s03DuplicateJsonKeysAreAcceptedAndTheLastValueWins`(현재 동작) | `{"title":"p8t20-first","title":"p8t20-second"}` → 201, `title` = second. 앞단 nginx 는 JSON 을 해석하지 않아 해석기 차이로 판정을 우회할 중간 계층은 지금 없다(감사·WAF 를 앞에 두면 생긴다) | `StreamReadFeature.STRICT_DUPLICATE_DETECTION` 켬 → 400(D-063 엄격 JSON 계열). FIX-PROBE F1: p8s03 과 기존 `Phase6CommentInputSecurityTest#observationDuplicateJsonKeysTakeTheLastValue`(P6-9.4 #2 관찰 고정) **둘만** 빨강 → T21 이 둘을 함께 뒤집는다. 400 의 `code` 는 확인하지 않았다(계약 README 와 맞출 것) | backend — P8-T21 |
| P8-S-04 | LOW | **CONFIRMED** | `apps/api/src/main/java/com/taskflow/identity/infrastructure/security/SecurityConfiguration.java:60-88`(`headers` 설정 없음 — Spring Security 기본에 CORP 없음) | `#p8s04CrossOriginResourcePolicyIsAbsentOnApiAndAttachmentResponses`(현재 동작) | `/auth/me`·첨부 미리보기·다운로드에 CORP 없음, `nosniff` 있음(대조). 교차 사이트 하위 요청에는 `SameSite=Lax` 쿠키가 실리지 않아 401 — 지금은 방어된다. 같은 사이트(형제 서브도메인) 대비 강화 | `crossOriginResourcePolicy(SAME_ORIGIN)` — SPA 와 API 가 같은 출처(nginx). FIX-PROBE F2: p8s04 만 빨강 | backend — P8-T21 |
| P8-S-05 | LOW | **CONFIRMED** | Spring Security 7.1.2 `FilterChainProxy` 의 방화벽 거부(`StrictHttpFirewall` → 기본 거부 처리기 `sendError(400)`)가 `HeaderWriterFilter` 보다 앞이고, 그 ERROR 디스패치(`ProblemErrorController`)의 응답에도 헤더가 붙지 않는다(실측). 컨테이너 거부도 같은 헤더 집합(P8-T07 결정 — `ContainerPathRejectionHttpSecurityTest`) | `Phase8HttpEdgeSecurityTest#d095FirewallRejectionsCarryNoneOfTheSecurityHeadersOtherApiResponsesHave`(현재 동작) | 비로그인·로그인 `GET /api/v1//auth/me` → 400 `MALFORMED_REQUEST`(`application/problem+json`) — `Cache-Control`·`Pragma`·`Expires`·`X-Content-Type-Options`·`X-Frame-Options`·`X-XSS-Protection` **6종 모두 없음**. 대조: 같은 클라이언트의 401·404 problem 은 6종 다 있다. 영향 낮음: 본문이 problem+json 이라 브라우저가 HTML 로 렌더하지 않고, 400 은 휴리스틱 캐시 대상 상태가 아니며, 반사되는 `instance` 는 JSON 문자열이다 | 거부 처리기(`RequestRejectedHandler` 빈) 또는 ERROR 디스패치 응답이 보통 응답과 같은 헤더를 쓰게 — P8-T07 의 "헤더 기준 = 방화벽 응답" 결정을 바꾸므로 Queen 결정, `ContainerPathRejectionHttpSecurityTest`·`MalformedQueryHttpSecurityTest` 의 헤더 대조와 이 재현이 함께 바뀐다 | Queen · backend(shared) |
| P8-S-06 | LOW | **CONFIRMED**(실측) | `deploy/docker/web/nginx.conf:103`(`location /api/` — `error_page` 없음, `static-headers.conf` 를 넣지 않음) | 측정(스크래치 — CI 고정 없음): 로컬 이미지 `taskflow-web:main-dc49e8d`(`nginx.conf`·`static-headers.conf` md5 = `32e923e` 의 파일), 127.0.0.1:18089, 사용자 정의 네트워크, 끝나고 컨테이너·네트워크 제거 | `/api/v1/auth/me`(API 없음) → 502, `…/me%00` → 400, `…/auth/%ZZ` → 400, 22 MiB `POST /api/v1/auth/login` → 413 — 모두 nginx 고정 HTML(`Content-Type: text/html`, 150~176 B), **보안 헤더 없음**, 입력 반사 없음, `Server: nginx`(버전 없음 — `server_tokens off`). 대조: `/`·`/actuator`(404) 는 static-headers 3종이 붙는다. 영향: SPA 의 API 클라이언트가 problem+json 이 아닌 오류를 받는다(프런트 처리 UNVERIFIED), 고정 HTML 이라 XSS 표면 없음 | `/api/` 에 `error_page 400 413 502 503 504 = @api_problem` + 고정 problem+json(`default_type application/problem+json`, `code` 는 계약 enum 안 — 502~504 코드는 Queen 확인) + 보안 헤더 `always`. P8-FIX-B3 ③ 과 같은 파일(C-8) | devops(nginx — T25·T15) |

CRITICAL 0 · **HIGH 1(P8-S-01 → P8-FIX-B3, 중단 규칙대로 즉시 보고함)** · MEDIUM 0 · LOW 5(P8-S-02~06). 재현 테스트는 모두 **현재 동작을 단언한 녹색**이다(고치는 카드가 뒤집는다). P8-S-01 의 회귀 테스트는 P8-FIX-B3 가 가진다.

## P8-4. 작성·실행한 부정 테스트

위치 `apps/api/src/test/java/com/taskflow/security/`. 기존 클래스·`SecurityWorld`·`RealHttpBrowser` 는 수정하지 않았다.

| 클래스 | 내용 | 수 | 결과 |
|---|---|---|---|
| `Phase8DeferredItemsSecurityTest`(MockMvc) | P3-S-02 문장 구조(5경로 + 대조) · P8-S-03 중복 키 · P8-S-04 CORP | 3 | 3 통과 |
| `Phase8HttpEdgeSecurityTest`(실제 Tomcat — 기존 실제 HTTP 컨텍스트 공유) | P8-S-02 커넥터 한도 · 느린 본문 ↔ 느린 머리 · P8-S-05 방화벽 400 헤더(대조 401·404) · D-095 `LAST_ACCESS_TIME`(NOT-A-DEFECT 고정 — 세션 생성 없음 포함) | 4 | 4 통과 |

## P8-5. 가드 깨뜨려 보기 (D-030, 테스트 전략 §14.2)

worktree 안에서 실행기가 파일의 원래 바이트를 저장 → 최소 변경(표식 `GUARD-BREAK Gn` / `FIX-PROBE Fn`) → 대상 테스트만 실행 → JUnit XML 기록 → 원래 바이트로 되돌림(회차마다 sha1 비교 — 모두 일치). 재현 테스트(현재 동작 단언)의 "가드"는 단언이 바뀐 동작을 잡는가이다 — FIX-PROBE 는 권고 수정안을 임시로 넣어 본 것이다. 결과 원본: 스크래치 `p8/t20-guards/guard-results.jsonl`.

| # | 대상 (파일 — 무엇을 보는가) | 부순 방법 | 빨강이 된 테스트 | 기대? |
|---|---|---|---|---|
| G1 | `project/application/ProjectAccessService.access` — P3-S-02 대조군(경로에 프로젝트가 있으면 같은 SQL) | 행은 있는데 읽을 수 없으면 같은 조회 한 번 더 | `p3s02…` 1(대조군 "같은 SQL" — 실재 ID 2문장 ≠ 1) | 예 |
| G2 | P3-S-02 본 단언(테스트 사본 — 임시 수정 뒤 원복) | 실재 ID 대신 무작위 ID(고친 상태 흉내 — 같은 문장) | `p3s02…` 1(5경로 모두 "1 > 1" 실패) | 예 |
| F1 | **FIX-PROBE** P8-S-03 — `JsonInputConfiguration` | `.enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)` | `security.*` 699 중 2: `p8s03…`(201 → 400)·`Phase6CommentInputSecurityTest#observationDuplicateJsonKeysTakeTheLastValue`(201 → 400) | 예 — 나머지 697 녹색 |
| F2 | **FIX-PROBE** P8-S-04 — `SecurityConfiguration` | `headers.crossOriginResourcePolicy(SAME_ORIGIN)` | `security.*` 699 중 1: `p8s04…`(3 응답 모두 `same-origin`) | 예 — 나머지 698 녹색 |
| G5 | `SecurityConfiguration` — 보통 응답의 `nosniff`(두 클래스의 대조군) | `contentTypeOptions(disable)` | `p8s04…`(대조 nosniff) · `d095FirewallRejections…`(대조 401·404 의 `X-Content-Type-Options`) | 예 — 헤더를 읽는 방식이 맞다 |
| G6 | D-095 `LAST_ACCESS_TIME` 단언(테스트 사본) | 거부 요청을 쿠키 없는 클라이언트로 | `d095AFirewallRejectionTouchesTheSession…`(전 = 후) | 예 |
| G7 | `application.yml` — 커넥터 시간 제한 | `server.tomcat.connection-timeout: 300ms` | `slowlorisConnectorLimits…`(60000 → 300) · `slowlorisASlowBody…`(본문 흘림 활성 3 → 0 — 300 ms 읽기 시간 제한이 스레드를 놓는다). 대기 보강 뒤 다시 돌려 같은 결과 | 예 |

P8-S-01 은 이 카드에 테스트가 없어 가드도 없다(P8-FIX-B3 몫 — 1번째 작업자의 현재 동작 재현 `p8s01…` 은 Queen 지시로 지웠다).

## P8-6. 실행 결과

| 명령 | 결과 |
|---|---|
| `./gradlew test --tests 'com.taskflow.security.*'`(시작 기준) | 692 tests, 0 failures(36 클래스, 1m 15s) |
| `./gradlew test --tests '…Phase8HttpEdgeSecurityTest' --tests '…Phase8DeferredItemsSecurityTest'` | 4 + 3 통과, 실패·건너뜀 0(JUnit XML) |
| 가드 7회 + G7 재실행(P8-5) | 모두 기대한 단언에서 빨강, sha1 일치, 끝에 `git status` = 새 파일 2개뿐 |
| `cd apps/api && ./gradlew clean build`(최종) | **BUILD SUCCESSFUL in 6m 20s**(13:06~13:12 KST, 시작 load 5.6 — 다른 카드의 빌드와 동시), exit 0 — **2,177 tests, 0 failures, 0 errors, 0 skipped**(219 스위트 — `com.taskflow.security.*` 38 클래스 699 = 기준 692 + 새 7). ArchUnit·계약 드리프트·마이그레이션 포함, 의도된 빨강 없음 |
| `cd apps/web && npm audit --omit=dev` | found 0 vulnerabilities, exit 0(npm 11.17.0, 2026-11-08 12:47 KST) |
| OSV `querybatch`(`runtimeClasspath` 87 좌표 + 대조 1) | 87개 0건, 대조 `mariadb-java-client` 3.5.10 → 4건 |
| nginx 실측(P8-S-06) | 502·400 × 2·413 = nginx HTML·보안 헤더 없음, 대조 `/`·`/actuator` 는 3종 |

## P8-7. 의존성

- 백엔드(Java): `./gradlew dependencies --configuration runtimeClasspath`(exit 0)의 해석된 좌표 **87개**를 OSV 공개 API(`https://api.osv.dev/v1/querybatch`)에 2026-11-08 12:46:55 KST 한 번 보냈다. **보낸 것은 `{"package":{"ecosystem":"Maven","name":"<group>:<artifact>"},"version":"<version>"}` 88개뿐**(87 + 도구 확인용 대조 `org.mariadb.jdbc:mariadb-java-client` 3.5.10) — 요청 본문 9,664 B, 스크래치 `p8/t20-deps/osv-request.json`·`osv-response.json`. 결과 **0건**(Spring Boot 4.1.2·Framework 7.0.10·Security 7.1.2·Session JDBC 4.1.1·Tomcat 11.0.27·Jackson 3.1.7·Flyway 12.4.0·Logback 1.5.38·HikariCP 7.0.2·MariaDB Connector/J 3.5.11 등), 대조는 GHSA-4jq2-8v3c-97w8·GHSA-fhx5-2xqw-2cgm·GHSA-grfq-r75j-rw9x·GHSA-h599-m3w5-9m7x 4건(P6-S-03 — 도구가 동작함). `testRuntimeClasspath` 는 이번에 보내지 않았다(P7 은 157 패키지 0건).
- 프런트: `cd apps/web && npm audit --omit=dev` — **found 0 vulnerabilities**(exit 0, 두 번 실행 12:47:07·12:47:17). 보낸 것은 npm 이 하는 요청(운영 의존성 트리의 패키지 이름·버전을 npm 레지스트리 감사 API 로) 그것뿐. 개발 의존성을 포함한 전체 `npm audit`(D-063 의 moderate)은 이번 범위 밖이라 돌리지 않았다(P7: moderate 7 — `minimatch` 권고 1, 의존성 파일 변경 0 이라 같을 것으로 보지만 UNVERIFIED).
- 한계: OSV 에 없는 권고, 도달 가능성 분석, Gradle 플러그인·빌드 도구 클래스패스는 보지 않았다(UNVERIFIED).

## P8-8. P8-T21 범위 판정

| T21 항목 | 판정 | 이유 |
|---|---|---|
| ① JSON 요청 본문 크기 상한 | **T21 에서 뺀다 → P8-FIX-B3** | HIGH(P8-S-01) — Queen 이 수정 카드로 앞당겼다(nginx ③ 포함 여부는 그 카드가 정한다) |
| ② `Cross-Origin-Resource-Policy: same-origin` | **채택** | 헤더 하나, SPA 와 API 가 같은 출처(프런트는 상대 경로 `/api/v1` 만 — CLAUDE.md §4), F2 에서 다른 보안 테스트 영향 0. 회귀: `p8s04…` 를 `same-origin` 으로 뒤집는다. `SecurityConfiguration.java` 는 T06 과 같은 묶음(C-8) |
| ③ Jackson 중복 키 엄격 | **채택** | D-063 엄격 JSON 원칙과 같은 계열, F1 에서 영향은 의도한 두 테스트뿐(`p8s03…`·`Phase6CommentInputSecurityTest#observationDuplicateJsonKeysTakeTheLastValue` — 둘 다 뒤집는다). 400 의 `code` 를 계약 README 와 맞춘다(확인 안 함) |
| ④ `users.findById` 의 `password_hash` | **채택하지 않음** | NOT-A-DEFECT(P8-2 #14) — 해시가 응답·로그로 나가는 경로가 없고 해시가 필요한 호출자가 있어, 조회를 나눠 얻는 것이 작다. 사용자 조회 경로를 다시 짜는 다른 변경이 생기면 그때 함께 |

T21 에 넣지 않은 새 강화 후보: P8-S-05(방화벽 400 헤더 — Queen 결정), P8-S-02·P8-S-06(nginx 카드).

## P8-9. 검증하지 못한 범위·남은 위험

- **P8-S-01**: 19배 할당의 구성 분해, 운영 힙 크기에서 필요한 동시 요청 수(P8-T15 메모리 한도 미정), 다른 JSON 엔드포인트별 배율 — UNVERIFIED. 동시 OOM 프로브는 다시 돌리지 않았다(기계 부하 — Queen 지시).
- **nginx 연결 고갈**(`worker_connections 1024` × 워커, 시간 제한 60 s)형 slowloris — 재지 않았다(P8-T15 풀스택·T25).
- **브라우저 이미지 디코드 폭탄**, 프런트가 nginx HTML 오류(P8-S-06)를 어떻게 보여 주는지 — E2E 없음.
- **P3-S-02 의 원격·부하 상태 통계 측정** — 하지 않았다(문장 차이 PK 조회 1~2개).
- **다중 인스턴스** — 릴리스 한계 문구만 제안(P8-2 #13), 다중 인스턴스 실행은 범위 밖.
- 전체 `npm audit`(개발 의존성)·`testRuntimeClasspath` OSV — 이번에 하지 않았다.
- Phase 2~7 가드 기록의 재실행 — 하지 않았다(기준선은 회귀 녹색 + ID 대조).
- 로그 주입·민감 정보 — P8-T05·2단계.

### 다른 카드·2단계로 넘길 것
1. **P8-FIX-B3**(Queen) — P8-S-01: Jackson 제약 + 본문 상한 필터(413) + nginx `/api/` 기본 1m(업로드만 21m). 회귀 테스트와 동시 요청 프로브는 그 카드 소유.
2. **P8-T21** — ② CORP, ③ 중복 키(두 테스트 뒤집기). ④ 는 하지 않는다.
3. **Queen** — P8-S-05(방화벽·ERROR 400 에 보안 헤더를 붙일지 — P8-T07 결정 변경).
4. **nginx 카드(T25·T15 — C-8)** — P8-S-02(머리·본문 시간 제한, `limit_conn`), P8-S-06(`/api/` problem+json 오류 페이지 + 보안 헤더), P8-FIX-B3 ③ 과 같은 파일.
5. **릴리스 문서** — 다중 인스턴스 한계 문구(S-03·D-053).
6. **2단계** — compose 의 API 포트 비노출(P8-S-02 의 전제), Connector/J `permitRedirect=false`(선택 — P8-FIX-B2·D-097).


---

# Phase 8 (P8-T20) — 2단계: Phase 8 변경의 반증 검토

> 작성: security-reviewer (P8-T20 2단계 — 팩토리 task `T-20261119-073318-ceec`) · 2026-11-19 · 기준 커밋 `9bd3ee9`(main) · worktree `JARVIS-Dev-Factory/runtime/worktrees/taskflow/T-20261119-073318-ceec`(브랜치 `jf/T-20261119-073318-ceec`) · 방식: 반증 — `.claude/skills/taskflow-security-review`.
> 범위: 1단계 뒤에 병합된 Phase 8 변경(D-095…D-112 — P8-T01·T02·T04·T05·T06·T07·T14·T15·T16·T21·T22·T25·T26, P8-FIX-B1~B10)과 P8-T23 표가 이 단계로 넘긴 T23-G07(2단계 검토)·G12(보안 테스트 21 클래스의 가드 기록 지도)·G13(U-11 브라우저 디코드 폭탄). 작업자 두 명이 이어서 쓴다 — **S1**(덩어리 T20-A: P8-10~P8-16 — 기준선·영역 (a)~(k)·결함 표·테스트·가드·의존성), **S2**(덩어리 T20-B: P8-17~P8-20 — G12 지도·G13·남은 위험·넘길 것, 최종 빌드).
> 운영 코드는 고치지 않았다 — 가드의 임시 변경은 스크래치 실행기(팩토리 `runtime/reports/T-20261119-073318-ceec/scratch/guard.py`)가 원래 바이트로 되돌렸다(회차마다 sha1 일치). Gradle 실행은 실행기 밖에서 그대로 보이게 돌렸다(스위트 한도). 기록된 남은 위험 D-112(데이터소스 URL 덮어쓰기·URL 변수 덧붙이기 — 덧붙이기 경로는 이번 차수 P8-FIX-B11 ① 이 완화), S-02·S-03·D-063·D-069 와 1단계의 P8-S-01~06 은 다시 보고하지 않는다.
> **cycle 2**(덩어리 T20-C — 리뷰 c1 REQUEST_CHANGES 의 R1~R8, 2026-11-20): P8-S-07 의 범위를 실행으로 넓혀 고정(h3·P8-12 — 토큰 없는 GET·OPTIONS, 방화벽 거부 URL 의 ERROR 디스패치), 심각도를 nginx 요청 버퍼링·tmpfs 메모리 계산으로 다시 봄(LOW 그대로), h5(CORP)·h6(중복 JSON 키) 추가, (d) 주장을 좁힘, gzip 사례를 줄임, 가드 G19~G22(P8-14·P8-17), P8-FIX-B12 명세 고침(P8-20 #1), 실행 기록 P8-21. 1단계 부분과 이 부분의 다른 판정은 그대로다.
> **cycle 3**(덩어리 T20-D — 리뷰 c2 R1~R7, 2026-11-20): 문서만 — P8-FIX-B12 명세(P8-12 의 권고 수정 칸·P8-20 #1)에 D-052 변경과 그 승인, `{id}` 규칙, 판정 자리(방화벽 뒤)·디스패치 종류·Tomcat 자신의 `getParameter*` 해석, ③ 의 양성 대조, 공개 액추에이터 경로를 더했다; h3·P8-14 의 문구. 테스트·운영 코드는 바꾸지 않았다.

## P8-10. 기준선

| 항목 | 결과 |
|---|---|
| `cd apps/api && ./gradlew test --tests 'com.taskflow.security.*'`(`9bd3ee9`, 07:39~07:41 KST) | **BUILD SUCCESSFUL in 1m 42s**, exit 0 — JUnit XML 49 파일(중첩 클래스는 따로 — 테스트 클래스 48) · **745 테스트, 실패·오류·건너뜀 0**(1단계 끝 699 → Phase 8 카드들이 더함) |
| 의존성 파일 (`32e923e` 대비) | `apps/api/build.gradle` +2 줄뿐 — 둘 다 테스트 태스크의 `systemProperty`(P-21 보고서 경로, P8-FIX-B4). **좌표 변경 0**. `apps/web/package.json`·`package-lock.json` 변경 0 |
| 1단계 뒤 운영 쪽 변경 | `git diff --stat 32e923e 9bd3ee9 -- apps/api/src/main deploy docker-compose.yml .github apps/api/Dockerfile apps/web/Dockerfile` = 59 파일 +2988 −174 — P8-11 의 영역 (a)~(k) 가 나눠 본다 |

## P8-11. 영역별 가설·증거·판정 (T23-G07)

증거 낱말: **실행**(이번에 돌린 새 테스트·명령) · **기존 테스트**(P8-10 기준선 745 녹색 안의 클래스 — 이번에 다시 돌렸다, 가드는 그 카드의 기록) · **코드 읽기** · **설정 읽기** · **바이트코드 읽기**(1단계 기록 인용 — 좌표가 같다).

| # | 영역 (카드·결정) | 가설 (반증하려 한 것) | 증거 | 판정 |
|---|---|---|---|---|
| a1 | P8-T02 쓰기 한도의 키 (D-093) | 한도 키가 워크스페이스·프로젝트마다라서 워크스페이스를 늘리면 한도가 는다 | **실행** `Phase8Stage2WriteLimitSecurityTest#theProjectCreateLimitIsOneBucketPerUserAcrossAllOfTheirWorkspaces` — 두 워크스페이스에 10개씩(= 20) 만든 뒤 A·B·새로 만든 C 모두 429 `RATE_LIMITED`(`Retry-After` 1~3600), 프로젝트 수 그대로. 코드 읽기: 네 한도 모두 주체가 `actorId`(`ProjectService.java:111·115`, `TaskService.java:175·206`, `CommentService.java:105·112`, `TaskAttachments.java:99·112`) | **NOT-A-DEFECT** |
| a2 | 여러 계정 | 계정을 늘려 사용자별 한도를 곱한다 | 코드 읽기: 가입은 `register:ip` 10회/1시간(`RateLimitRules.defaults`) — IP 를 여럿 가진 공격자만 곱한다. 사용자별 한도는 설계 범위(D-093), IP 위조는 (g) | **NOT-A-DEFECT**(설계 범위) |
| a3 | 세지 않는 이른 판정 ↔ 세는 판정 | `check` 를 함께 지난 동시 요청들이 `acquireForWrite` 에서 한도를 넘긴다 | 코드 읽기 `RateLimiter.java:64-125`: `acquire` 가 `synchronized` 안에서 `count >= limit` 을 다시 보고 넘으면 던진다 — 세는 단계에서 정확히 한도까지. 남는 것은 비용(일을 한 뒤의 429 — 업로드는 파일 이동·해시 뒤)뿐이고 T02 리뷰 c2 N1·N2 로 기록됨 | **NOT-A-DEFECT** |
| a4 | 트랜잭션에 묶인 되돌림 | 커밋된 쓰기가 세기를 빠져나가거나, 거절된 요청이 세어진다 | 코드 읽기: 되돌림은 `afterCompletion(status != STATUS_COMMITTED)` 뿐(`RateLimiter` `RefundUnlessCommitted`) — 커밋되면 남는다. 트랜잭션 밖 호출은 `IllegalStateException`(조용히 세지 않는 길 없음). 기존 테스트 `WriteRateLimitIntegrationTest`(넷 — 404·400·422·403·415 로 거절된 요청은 세지 않는다, 창이 지나면 다시). `STATUS_UNKNOWN`(커밋 결과를 모름)이면 되돌린다 = 한 번 덜 센다 — 휴리스틱 실패에서만 | **NOT-A-DEFECT** |
| a5 | 업로드 공용 키 | Task 첨부·댓글 첨부가 따로 세어 한도가 두 배다 | 기존 테스트 `WriteRateLimitIntegrationTest#attachmentUploadLimitIsSharedByBothUploadsSkipsRefusedRequestsAndResetsWithTheWindow`. 코드 읽기: 두 업로드가 `task.application.TaskAttachments` 한 곳을 지난다 | **NOT-A-DEFECT** |
| a6 | 워크스페이스 첨부 용량의 경쟁 (D-092) | 한 워크스페이스의 다른 Task·다른 프로젝트로 동시에 올려 용량을 넘긴다 | 기존 테스트 `AttachmentWorkspaceQuotaIntegrationTest#twoConcurrentUploadsToTwoTasksOfOneWorkspaceAtTheEdgeLetExactlyOneIn`(16차 Queen 가드 — 용량 검사를 끄면 5/7 빨강). 코드 읽기: 첫 잠금이 프로젝트가 아니라 **워크스페이스 행** `FOR UPDATE`(`ProjectAccessService.lockWorkspaceForUpdate`) → 다른 프로젝트의 업로드도 같은 줄에 선다 | **NOT-A-DEFECT** |
| a7 | 보관 프로젝트 | 프로젝트를 보관하면 용량에서 빠져 다시 채울 수 있다 | 기존 테스트 `AttachmentWorkspaceQuotaIntegrationTest#deletedAttachmentsDoNotCountArchivedProjectsDoAndAnotherWorkspaceIsUnaffected` | **NOT-A-DEFECT** |
| a8 | 기본 프로젝트 = 세지 않는 길 | 워크스페이스 생성(쓰기 한도 없음 — 사용자당 100개 상한 `WorkspacePolicies.MAX_WORKSPACES_PER_USER` 뿐)마다 세지 않는 기본 프로젝트가 생겨 프로젝트 한도를 비켜 간다 | **실행** `Phase8Stage2WriteLimitSecurityTest#creatingTeamWorkspacesAddsNoUncountedProjectsAfterTheLimitIsFull` — 한도가 찬 사용자가 팀 워크스페이스 3개를 만들어도 프로젝트 0. 코드 읽기: `DefaultProjectInitializer.java:37`(PERSONAL 만), `WorkspaceService.createTeamWorkspace`(TEAM 고정), PERSONAL 은 가입 때 하나(DB 부분 유니크 — D-041 P-05, 가입은 IP 한도) | **NOT-A-DEFECT** |
| a9 | 워크스페이스를 건너는 이동 | Task·첨부를 다른 워크스페이스로 옮겨 용량·한도를 비켜 간다 | 코드 읽기: Task 수정은 `projectId` 를 바꿀 수 없다(`TaskRequests.java:160` — 보내면 400), 첨부·댓글을 옮기는 오퍼레이션이 없다(`@PostMapping`·`@PatchMapping` 목록) | **NOT-A-DEFECT**(이동 경로 없음) |
| b | P8-T01 응답 압축 — BREACH (D-106) | 압축되는 응답에 비밀(CSRF 토큰·재설정 링크·세션 ID)과 공격자가 반사시키는 입력이 함께 실린다 | 설정 읽기 `application.yml:95`(`min-response-size: 2KB`, mime = `application/json`·`application/problem+json` 만). 코드 읽기: 응답 본문에 실리는 비밀은 `GET /auth/csrf` 의 `token` 하나(`IdentityResponses.CsrfTokenResponse` — 76 B, 길이가 선언되고 2 KB 아래라 압축 안 됨). 재설정 링크는 메일로만, 세션 ID 는 `Set-Cookie` 머리(본문 압축 밖). 기존 테스트 `ResponseCompressionHttpSecurityTest#csrfTokenResponseIsNotCompressedForAcceptEncodingGzip`·`#csrfTokenResponseHasNoTransferEncodingGzipForTe`·`#percentEncodedCsrfPathsAreNotRoutedToTheHandlerOrAnsweredUncompressed`. 남는 것: 2 KB 넘는 목록 응답은 압축되고 같은 워크스페이스 사용자가 쓴 글이 실린다 — 그 응답에 자격 증명은 없고(피해자가 볼 수 있는 업무 데이터뿐), 교차 사이트 하위 요청에는 `SameSite=Lax` 쿠키가 실리지 않는다 | **NOT-A-DEFECT** — 압축 응답에 비밀이 없다. 업무 데이터의 길이 오라클(MITM + 최상위 이동 + 반사가 모두 필요)은 재지 않았다 — UNVERIFIED |
| c | P8-T04 + P8-FIX-B2 ⑤ DB TLS (D-097·D-112) — 1단계 넘길 것 #6 | 검증 모드를 강제해도 Connector/J redirect 로 자격 증명이 검증 안 된 호스트로 간다 | 설정 읽기 `application-prod.yml:22` — URL 에 `permitRedirect` 없음(드라이버 기본). 바이트코드 읽기(1단계 P8-2 #11, `mariadb-java-client` 3.5.11 그대로): redirect 는 이미 검증된 TLS 연결의 OK 패킷으로만 오고, 새 연결은 `sslMode`·`serverSslCert`·`fallbackToSystemTrustStore=false` 를 상속한다. ⑤ 로 prod `sslMode` 는 검증 모드만(기존 테스트 `ProductionSettingsInitializerTest`) → redirect 대상도 같은 CA·(verify-full 이면) 호스트 이름으로 검증된다. 남는 것: 진짜(또는 같은 CA 가 서명한) 서버가 자격 증명을 다른 인증 호스트로 보내게 할 수 있다. D-112 남은 위험은 다시 보고하지 않는다 | **NOT-A-DEFECT** · 선택적 다층 방어 `permitRedirect=false` 는 여전히 권고(P8-20) |
| d | P8-T05 로그 (D-098, D-027·D-080) | 공격자 값의 CR/LF·제어 문자가 새 로그 줄을 만들거나, 비밀번호·토큰·쿠키 값·재설정 링크·`Authorization` 이 로그에 남는다 | 설정 읽기 `logback-spring.xml` — prod = Boot ECS `StructuredLogEncoder`(JSON 문자열 이스케이프), prod 아님 = Boot 기본 패턴(이스케이프 없음 — 파일 머리 주석이 "수집하는 로그에는 쓰지 않는다"로 기록한 선택). 코드 읽기 — grep `log.(info\|warn\|error)` × request·header·cookie·token·password·email 로 찾은 **아래 자리만**(cycle 2 에서 좁히고 넓힘 — 리뷰 c1 R6): `GlobalExceptionHandler.java:140`(파라미터 해석 실패 INFO — 메서드 + `getRequestURI()`, 디코드하지 않은 원문이라 CR/LF 바이트가 들어갈 수 없다)·`:96`(낙관적 잠금 WARN — 메서드 + URI)·`:55`(도메인 예외 `INTERNAL` — 코드·메서드·URI + 예외 스택)·`:129`(처리되지 않은 예외 — 메서드·URI + 예외 스택)·`:169`(5xx `Request failed with {}` — 상태 + 예외 스택), `DuplicateCookieFilter.java:175`(쿠키 **이름**만 — 값 없음), `PasswordResetMailDispatcher.java:57·71`(사용자 ID + 예외 **종류**만 — 수신 주소·링크 없음). 4xx 는 예외 **종류**(단순 이름)만 DEBUG(`:109`·`:171`) — 그래서 Tomcat(파라미터·multipart)·Jackson(본문 해석) 예외의 메시지는 4xx 로 끝나면 남지 않는다. **5xx 자리(`:55`·`:129`·`:169`)는 예외 메시지와 스택을 남긴다** — 고려한 출처는 JDBC 드라이버의 SQL 오류 메시지(열 값이 실릴 수 있다), 5xx 로 새는 Jackson·Tomcat 예외; 그 메시지에 비밀이 실릴 수 있는지는 원인별로 보지 않았다. 접근 로그 설정 없음. P8-T05·D-080 의 로그 테스트(`SensitiveDataIntegrationTest` — G9)는 기준선 녹색 | **NOT-A-DEFECT**(코드 읽기 — 위 자리) · 5xx 예외 메시지의 내용은 **UNVERIFIED**(P8-19) |
| e | P8-T06 + P8-T26 + P8-FIX-B10 쿠키 심기·`__Host-`·`DuplicateCookieFilter` (D-100·D-111·D-112) | 형제·상위 도메인이 세션·CSRF 쿠키를 심거나, 대소문자 변종·지우는 줄로 필터를 비켜 간다 | 기존 테스트: `SessionCookieTossingHttpSecurityTest`, `SessionCookieNameIsolationTest`, `ProductionHostPrefixCookieHttpSecurityTest`, `ProductionCookieNameContextParameterHttpSecurityTest`(이 둘은 이번 차수 P8-FIX-B11 소유 — 손대지 않음). 코드 읽기: prod 이름 `__Host-TASKFLOW_SESSION`·`__Host-XSRF-TOKEN`(`application-prod.yml`) — 브라우저는 `Secure`·`Path=/`·Domain 없음일 때만 이 이름을 받으므로 형제 도메인이 같은 이름을 심을 수 없다. `__HOST-…` 같은 대소문자 변종은 서버의 이름 비교(대소문자 구별)에서 다른 이름이라 심어도 읽히지 않는다. 이름·`Secure` 를 덮어쓰면 기동 거부(`ProductionSettingsInitializer` — ⑫ 컨텍스트 매개변수 경로 포함). 비정본 `__Host-` 지우는 줄은 규칙을 무시하는 클라이언트에서만 효과(D-112 — 동작 불변) | **NOT-A-DEFECT** |
| f | P8-T07 경로 오류 형식 + P8-FIX-B1 `Accept-Language` | 컨테이너·방화벽 거부가 HTML·스택·입력 반사를 내거나, 밸브가 비동기 재디스패치에서 빠진다 | 기존 테스트: `ContainerPathRejectionHttpSecurityTest`, `RejectedPathErrorPageValveTest`, `MalformedQueryHttpSecurityTest`, `AcceptLanguageHttpSecurityTest`, `AcceptLanguageRemovalValveTest`, `Phase8HttpEdgeSecurityTest`. 바이트코드 읽기 1단계 P8-2 #12(비동기 재디스패치도 엔진 밸브를 지난다, Tomcat 좌표 그대로). 거부 응답의 보안 헤더는 P8-FIX-B5 ① 로 보안 체인과 같은 작성기(`WebFilterConfiguration` — 빈 `SECURITY_HEADER_WRITER`) | **NOT-A-DEFECT**(P8-S-05 는 1단계 기록 그대로) |
| g | P8-T25 전달 머리·신뢰 프록시 (D-099·D-105) | 신뢰하지 않는 피어가 `X-Forwarded-For`·`Forwarded` 로 IP 를 위조해 IP 기준 한도(login-ip·register-ip·reset-ip)를 비켜 간다; nginx 가 클라이언트 값을 이어 붙인다 | 기존 테스트 `ForwardedClientIpHttpSecurityTest`(위조 머리 무시·`Forwarded` 무시·가장 오른쪽 비신뢰 주소·피어의 login-ip 한도 유지). 설정 읽기 `application-prod.yml`(`forward-headers-strategy: native`, `internal-proxies: ${TASKFLOW_TRUSTED_PROXIES}` — 기본값 없음; `.*`·접두사 0·`/` 없는 항목·`trusted-proxies` 덮어쓰기는 기동 거부 — `ProductionSettingsInitializer`), `deploy/docker/web/nginx.conf:117`(`X-Forwarded-For $remote_addr` — 덮어쓰기)·`:125-129`(`Forwarded`·`X-Forwarded-Host/-Port/-Prefix`·`X-Real-IP` 지움), compose `TASKFLOW_TRUSTED_PROXIES: 172.30.0.10/32`(web 의 고정 주소 하나). **Linux 호스트의 Docker 뒤 실제 클라이언트 IP**(userland-proxy·DNAT 설정에 따라 nginx 의 `$remote_addr` 가 게이트웨이 주소일 수 있다 — 그러면 모든 사용자가 IP 한도를 함께 쓴다)는 이 Mac 에서 잴 수 없다 | API 쪽 **NOT-A-DEFECT** · 배포의 IP 보존은 **UNVERIFIED**(Linux 호스트 없음) |
| h1 | P8-FIX-B3 본문 상한 — 청크 전송 | `Content-Length` 없는 청크 본문은 문서 길이 상한을 비켜 간다 | **실행** `Phase8Stage2RequestBodyHttpSecurityTest#aChunkedJsonBodyWithoutContentLengthStopsAtTheDocumentLimit` — 청크(길이 없음) 2 MiB + 64 KiB → 400 `MALFORMED_REQUEST`, 작은 청크 → 404(JSON 으로 읽힘), 실재 Task 는 바뀌지 않음 | **NOT-A-DEFECT** — 1단계 HIGH(P8-S-01)의 수정이 버틴다 |
| h2 | 요청 `Content-Encoding` | 서버가 gzip 요청 본문을 풀어 작은 본문이 상한 검사 뒤에 커진다(압축 폭탄) | **실행** `…#aGzipContentEncodedRequestBodyIsNotInflated` — gzip 본문 → 400 `MALFORMED_REQUEST`(풀지 않음), 같은 머리 + 평문 JSON → 404(머리를 무시하고 받은 바이트를 읽는다) — **이 대조가 증거다**. 풀면 상한(2 MiB)을 조금 넘는 작은 압축 본문 → 400 은 일관성 확인일 뿐 판별하지 않는다(누가 요청을 풀어도 문서 상한이 같은 400 — cycle 2 에서 64 MiB 를 2 MiB + 64 KiB 로 줄였다, 리뷰 c1 R4). nginx 도 요청 본문을 풀지 않는다(`gzip` 은 응답 모듈, `/api/` 는 `gzip off` — `nginx.conf:141`) | **NOT-A-DEFECT** |
| h3 | multipart — 업로드 경로 밖 (cycle 2 에서 넓힘 — 리뷰 c1 R1) | multipart 는 업로드 두 경로에서만 해석된다 | **실행** 현재 동작 고정 셋(`Phase8Stage2RequestBodyHttpSecurityTest`): ① `#currentBehaviourP8S07MultipartIsParsedOnAnAnonymousNonUploadPath` — 비로그인(공개 CSRF 토큰) `POST /auth/login` 의 닫히지 않은 multipart → 400 `MALFORMED_REQUEST`, 대조 `text/plain` → 415. ② `#currentBehaviourP8S07MultipartIsParsedOnATokenlessGetToAPublicAuthPath` — 쿠키·토큰이 **하나도 없는** `GET /auth/csrf` + 닫히지 않은 multipart → 200 이 아니라 400 `MALFORMED_REQUEST` + 처리기 DEBUG 줄 1(`Malformed multipart request rejected` — 해석 표식), `OPTIONS /auth/login` 도 400·표식 1; 대조 본문 없는 GET → 200·표식 0; 경계 `GET /auth/me`(인증 경로) → 401·표식 0. ③ `#currentBehaviourP8S07MultipartIsParsedInTheErrorDispatchOfAFirewallRejectedUploadShapedUrl` — 쿠키·토큰 없는 `POST /api/v1/tasks/{id};p8s2/attachments`·`POST /api/v1/tasks/{id}//attachments`(방화벽 거부 `;`·`//`) + 닫히지 않은 multipart → 400 `MALFORMED_REQUEST`(방화벽 거부와 같은 응답 — 상태로는 구별되지 않는다) + 표식 2 = `sendError(400)` 뒤 ERROR 디스패치에서 해석했다; 대조 같은 URL 의 `text/plain` → 같은 400·표식 0. ②·③(`CapturedOutput` 을 받는 둘) 모두 그 창의 로그에 WARN·ERROR 줄·스택 줄·패키지가 붙은 예외 이름 0 — 리뷰의 "오류 페이지 예외 로그" 가설은 **반증**(ERROR 디스패치의 `MultipartException` 도 전역 처리기가 받아 DEBUG 한 줄). 가드 G4·G19·G20(P8-14) | **P8-S-07 · LOW · CONFIRMED**(P8-12 — 범위: 공개 경로의 모든 메서드 + 방화벽이 거부한 URL 의 ERROR 디스패치) |
| h4 | 폼 본문·multipart 파일 아닌 파트·네 JSON 제약 | 8 KB 폼 상한을 청크로 비켜 가거나, 다른 JSON 제약이 경계에서 샌다 | 기존 테스트 `FormPostSizeHttpSecurityTest`(청크 포함 — P8-FIX-B5), `JsonBodyReadLimitsHttpSecurityTest`(네 제약 × 다섯 대상, 경계, 계약의 가장 큰 요청) | **NOT-A-DEFECT** |
| h5 | P8-T21 ②·⑤ + P8-FIX-B5 ① CORP (P8-S-04·P8-S-05) — cycle 2 추가(리뷰 c1 R2) | `Cross-Origin-Resource-Policy: same-origin` 이 빠지는 응답 길이 있다 — 방화벽 400, 컨테이너 경로 거부(밸브), `QueryDecodingFilter` 의 이른 400, ERROR 디스패치 | 기존 테스트: `ContainerPathRejectionHttpSecurityTest`(보안 헤더 목록에 CORP — `:88-92`; 밸브가 넘긴 거부 + 방화벽 `//` 비로그인·로그인이 401 과 같은 헤더 — `:137-147`), `MalformedQueryHttpSecurityTest`(`:75`·`:370-371` — 이른 400 의 CORP, D-103 가드: 작성기 사본으로 되돌리면 5 빨강), `Phase8HttpEdgeSecurityTest:63`, `ResponseCompressionHttpSecurityTest:84`, `Phase8DeferredItemsSecurityTest`(API JSON·첨부 미리보기·다운로드). **실행**(cycle 2): h3 ②·③ 이 모든 응답의 CORP 를 단언 — 공개 경로 200·REQUEST 디스패치의 처리기 400·401, 방화벽 거부의 ERROR 디스패치(오류 컨트롤러의 400 과 ERROR 디스패치 안의 처리기 400 둘 다). 코드 읽기: 작성기 정본 하나(`SecurityConfiguration.securityHeaderWriters`)를 체인의 `AllDispatchHeaderWriterFilter`(ERROR 디스패치 포함)와 `QueryDecodingFilter`(빈 `SECURITY_HEADER_WRITER`)가 함께 쓴다; `AcceptLanguageRemovalValve` 는 응답을 쓰지 않는다. 남는 것: 컨테이너가 앱에 넘기지 않는 자신의 400(요청 줄을 읽을 수 없음 — `ContainerPathRejectionHttpSecurityTest#requestsWhosePathCannotBeReadStayTheContainersOwn400`, P8-T07 이 범위 밖으로 기록)에는 앱의 헤더가 없다(코드 읽기 — 앱으로 가지 않는다; 본문은 Tomcat 의 것, 앱 데이터 없음) | **NOT-A-DEFECT** · 컨테이너 자신의 400 은 기록된 범위 밖 |
| h6 | P8-T21 ③ 중복 JSON 키 (P8-S-03) — cycle 2 추가(리뷰 c1 R2) | 중복 키가 공용 팩토리 밖의 JSON 읽기(따로 만든 `ObjectMapper`·`JsonMapper`, `Map`·`JsonNode` 본문)에 닿아 마지막 값이 이긴다 | 기존 테스트 `StrictJsonDuplicateKeySecurityTest`(셋 — DTO 최상위·배열 항목·중첩 객체·JSON 트리로 받는 사용자 정의 필드 값 안의 객체까지 400 `MALFORMED_REQUEST`, 중복을 뺀 대조, `#theAutoConfiguredJsonMapperRejectsDuplicateKeys`). 코드 읽기(grep `apps/api/src/main`): `new ObjectMapper`·`new JsonMapper`·`JsonMapper.builder`·따로 만든 `JsonFactory` **0**, `@RequestBody Map` 0. JSON 을 읽는 곳은 MVC 변환기, `TaskRequests.java:463`(`context.readTree(parser)` — 같은 파서), 그리고 자동 구성 `JsonMapper` 를 주입받는 저장소(`JdbcCustomFieldRepository:243` — 서버가 저장한 설정 JSON, 요청 본문 아님; `JdbcAuditLogRepository`·`JdbcTaskActivityRepository`) — 모두 `STRICT_DUPLICATE_DETECTION` 을 켠 같은 팩토리(`JsonInputConfiguration.java:128`) | **NOT-A-DEFECT** |
| i | P8-T22 고아 파일 정리 (D-105) | 심볼릭 링크·`..`·루트 밖 파일을 지우거나, 운영에서 기본으로 지운다 | 코드 읽기 `LocalFileStorage.java:173-190`(`walkFileTree` 에 `FOLLOW_LINKS` 없음, 키 깊이까지, 일반 파일 + 키 형식만 목록), `:267-287`(지우기 직전 부모의 실제 경로·`NOFOLLOW_LINKS` 속성·일반 파일 재확인), `:309-311`(정규화 경로가 실제 루트 안·루트 자신 아님·임시 영역 아님). 기존 테스트 `LocalFileStorageInventoryTest#scanNeverFollowsLinksAndSkipsEverythingTheStorageCouldNotHaveWritten`·`#removeIfOlderRefusesLinksSwappedParentsAndNamesOutsideTheFormat`·`#aRootReplacedByAFileOrALinkIsSignalledAndNotOpened`, `AttachmentOrphanCleanupIntegrationTest#theApplicationContextBuildsTheServiceWithTheSafeDefaultsAndNoTrigger`. 설정 읽기 `application.yml:301·303` — 기본 꺼짐·`dry-run: true`(prod 프로필이 바꾸지 않는다), 유예 하한 PT1H | **NOT-A-DEFECT** · 남는 것: 재확인과 삭제 사이의 디렉터리 바꿔치기(TOCTOU)는 저장소 볼륨에 쓸 수 있는 로컬 공격자만 — 범위 밖 |
| j | P7-S-04 — D-110 뒤 (P8-T03 닫힘) | 접근 프로젝트 수 비용을 프로젝트 생성 한도가 실제로 묶는가 | **실행** a1·a8(사용자당 20/1시간, 워크스페이스를 늘려도 늘지 않음). 접근 행렬 테스트(`Phase5AccessMatrixSecurityTest` 등)는 기준선 녹색 | **조치됨(생성 속도)** — 남는 것: 사용자 하나가 접근하는 프로젝트 수의 상한은 없다(스스로 만들면 하루 480, 다른 사람이 추가하면 그 사람의 한도 — 구성원 워크스페이스 100개 상한). 그 비용은 P8-T09 2단계(성능) 몫 |
| k1 | P8-T14 Dockerfile | root 로 돈다·비밀이 층이나 빌드 인자에 남는다·불필요한 포트 | 설정 읽기 `apps/api/Dockerfile:29·51`(기반 이미지 다이제스트 고정)·`:73`(`USER 10001:10001`)·`:77`(`SPRING_PROFILES_ACTIVE=prod`)·`:80`(`EXPOSE 8090`), `ARG` 없음 · `apps/web/Dockerfile:13·39`(다이제스트)·`:52`(`USER 101:101`)·`:55`(`EXPOSE 8080`). `docker image inspect`·`docker history`(읽기만): `taskflow-api:local`(2026-11-18 15:03 KST 빌드 — 기준 `9bd3ee9` 보다 앞선 이미지) User 10001:10001, ExposedPorts 8090, Env 에 비밀 없음(PATH·JAVA·LANG·`SPRING_PROFILES_ACTIVE`), history 에 password·secret·token·build-arg 0 · `taskflow-web:local`(같은 날 15:03) User 101:101, ExposedPorts 80·8080(80 은 nginx 기반 이미지가 물려준 메타데이터 — nginx 는 8080 에서 듣는다), history 0 | **NOT-A-DEFECT** |
| k2 | P8-T15 compose (1단계 넘길 것 #6 — API 포트 비노출) | API 포트가 앞단 밖에 열려 P8-S-02(느린 본문)·IP 위조가 직접 닿는다; 0.0.0.0 바인드; 비밀이 이미지에 | 설정 읽기 `docker-compose.yml:174-226` — `api` 에 `ports:` **없음**(앞단 망·DB 망·기본 망만), `read_only`·`cap_drop: [ALL]`·`no-new-privileges`·`mem_limit: 1536m`; 사용자가 닿는 포트는 `web` 의 `127.0.0.1:8088` 하나(`:237-238`), DB·Mailpit 도 127.0.0.1. 비밀: 풀스택 DB 비밀번호는 저장소에 공개된 로컬 전용 값(이미지 밖, 환경 변수) — 운영 값은 `deploy/env/taskflow.env.example`(예시만). `/tmp` 는 tmpfs 256m(`:211-212`) — P8-S-07 의 임시 파일 자리 | **NOT-A-DEFECT** — 넘길 것 #6 의 포트 항목 닫힘 |
| k3 | P8-T16 CI | `permissions` 가 넓다·`persist-credentials`·액션 고정·로그의 비밀·`pull_request_target` | 설정 읽기 `.github/workflows/ci.yml:30-31`(`permissions: contents: read` — 워크플로 전체), 체크아웃 넷 모두 `persist-credentials: false`(`:56·115·374·395`), `pull_request_target` 없음, `run:` 에 `${{ … }}` 끼워 넣기 없음, `secrets.` 참조 0(grep). 액션은 **메이저 태그**(`actions/checkout@v7` 등 — 머리 주석 `:11-15` 가 기록한 선택), 도구 이미지는 다이제스트. 실패 때 올리는 산출물은 `apps/api/build/reports/tests/`(7일) — 테스트용 일회 CSRF 값이 찍힐 수 있으나 운영 비밀이 아니다 | **NOT-A-DEFECT**(토큰이 읽기 전용이고 비밀이 없어 태그가 움직여도 얻는 것이 작다) · 다층 방어로 커밋 SHA 고정 권고(P8-20 — P8-T16 2단계) |

**G07**: 영역 (a)~(k) 모두 판정했다(cycle 2 에서 h5 CORP·h6 중복 키를 더함 — 리뷰 c1 R2). 남은 틈: (g) Linux 호스트에서 Docker 뒤의 실제 클라이언트 IP, (b) 업무 데이터 길이 오라클의 측정, (d) 5xx 경로가 남기는 예외 메시지의 내용(셋 다 UNVERIFIED, 이유는 표에).

## P8-12. 결함 표 (P8-S-06 에서 이어서)

| ID | 심각도 | 판정 | 위치(파일:줄) | 재현 테스트 | 재현 절차·증거 | 권고 수정 | 소유 |
|---|---|---|---|---|---|---|---|
| P8-S-07 | LOW | **CONFIRMED**(실행 — 세 변종, cycle 2 에서 범위를 넓힘 — 리뷰 c1 R1·R5) · tmpfs 채우기·메모리 압박은 PLAUSIBLE(재지 않음) | 근본: `apps/api/src/main/resources/application.yml:66`(`spring.servlet.multipart.resolve-lazily: false` — D-052: 413·400 이 경로 ID 404 보다 먼저)·`:61-63`(요청 21MB, 파트는 바로 디스크 — `file-size-threshold: 0B`) + `StandardServletMultipartResolver.isMultipart`(spring-web 7.0.10 — `multipart/` 접두사만 보고 **메서드를 보지 않는다**) + `DispatcherServlet.checkMultipart`(spring-webmvc 7.0.10 — **디스패치 종류를 보지 않는다**)(바이트코드 읽기는 리뷰 c1 R1 — 이번 실행이 확인). 닿는 길 둘: ① 보안 체인을 지나는 **공개 경로**(`/auth/csrf`·`register`·`login`·`logout`·`password-reset/**`, 그리고 공개 액추에이터 `/actuator/health`·`/actuator/health/**`·`/actuator/info` — `SecurityConfiguration.java:70·117`, 같은 API 포트의 DispatcherServlet·관리 포트 없음; 액추에이터는 코드 읽기만, 앞단 nginx 는 `/actuator` 에 404(`nginx.conf:88-91`)이고 compose 는 API 포트를 열지 않아 내부망에서만 닿는다 — 리뷰 c2 R5)의 **모든 메서드** — GET·OPTIONS(실행)·HEAD(실행하지 않음)는 CSRF 를 받지 않아 쿠키·토큰 없이, POST 등은 공개 CSRF 토큰으로; ② **방화벽이 거부한 URL**(`StrictHttpFirewall` — 실행은 `;`·`//`) 의 ERROR 디스패치 — `FilterChainProxy` 의 `sendError(400)` → `/error`(permitAll, CSRF 필터는 ERROR 디스패치를 건너뛴다) → DispatcherServlet 이 해석; 인증·CSRF 와 무관(실행은 비로그인 POST). 경계: 인증 경로의 비로그인 요청은 보안 체인이 401 을 `sendError` 없이 써서 해석되지 않는다(실행), 컨테이너 경로 거부(`%2F`·`%00`)는 밸브가 `Content-Type` 을 지워 해석되지 않는다(기존 `ContainerPathRejectionHttpSecurityTest#aRoutedRequestsBodyIsNeverParsed`). 잠재된 둘째 해석 자리: Tomcat `Request.parseParameters` 도 `multipart/form-data` 면 메서드 판정 전에 `parseParts(false)` 를 부른다(tomcat-embed-core 11.0.27 — 리뷰 c2 R2 의 바이트코드 읽기; 실패는 기록만 하고 던지지 않아 처리기의 DEBUG 표식에 보이지 않는다) — 지금은 오류 컨트롤러가 요청 속성만 읽고 `QueryDecodingFilter.hasParameterBody` 가 multipart 에서 `getParameterMap` 을 피해 닿지 않는다 | `Phase8Stage2RequestBodyHttpSecurityTest#currentBehaviourP8S07MultipartIsParsedOnAnAnonymousNonUploadPath`·`#currentBehaviourP8S07MultipartIsParsedOnATokenlessGetToAPublicAuthPath`·`#currentBehaviourP8S07MultipartIsParsedInTheErrorDispatchOfAFirewallRejectedUploadShapedUrl`(현재 동작 단언 — 고치는 카드가 뒤집는다; 가드 G4·G19·G20) | (P8-11 h3) 닫히지 않은 multipart → 400 `MALFORMED_REQUEST` + 처리기의 multipart DEBUG 줄(해석 표식); 대조(`text/plain`·본문 없음)는 표식 0. 오류 페이지 예외 로그·스택 없음(반증). 핸들러에 닿지 않아 로그인 IP 한도도 쓰지 않는다. **영향(설정 읽기 — 재지 않음)**: 파일 파트는 요청이 끝날 때까지 api 컨테이너의 임시 디렉터리(`multipart.location` 미설정 → Tomcat 컨텍스트 임시 디렉터리, `java.io.tmpdir` 아래 = compose 의 tmpfs `/tmp` 256m — `docker-compose.yml:211-212`)에 쓰이고, tmpfs 페이지는 api 컨테이너의 `mem_limit: 1536m`(`:216`) 안에서 JVM 과 함께 세어진다(힙 상한 75 % ≈ 1152m — `apps/api/Dockerfile:65-67`; tmpfs 가 차면 cgroup 메모리 압박·OOM 위험이 늘어난다 — 재지 않음). 요청당 상한: 앞단 nginx 의 `/api/` 2m(`nginx.conf:138`) — 단 **방화벽 거부 변종은 업로드 location 정규식 `^/api/v1/(tasks\|comments)/[^/]+/attachments$`(`:153-156`, 21m)에 맞출 수 있어 비로그인으로 요청당 21 MB**(`;` 는 `[^/]+` 안, `//` 는 nginx 가 합친 경로로 맞는다 — nginx 설정 읽기, 앞단은 재지 않음). 그러나 nginx `/api/` 에는 `proxy_request_buffering` 이 없어 기본값 `on` — 본문을 앞단(web 컨테이너의 `client_body_temp_path /tmp/client_temp`, 그 컨테이너의 tmpfs)에 다 받은 뒤에만 API 로 보낸다. 그래서 느리게 흘려 API 의 임시 파일을 오래 붙잡을 수 없고, api 의 256m 를 채우려면 해석 중인 요청이 동시에 약 13 개(21 MB)~128 개(2 MB) 있어야 한다 — 내부망 속도로 끝나는 해석 동안 그만큼을 계속 대려면 큰 처리량이 든다. 느린 본문으로 앞단의 임시 영역을 채우는 것은 multipart 와 무관한 P8-S-02(앞단 `limit_conn` 없음)다. API 포트에 직접 닿으면 요청당 21 MB(compose 는 포트를 열지 않는다 — k2). 로그인 사용자(가입 자유 — IP 한도)는 업로드 경로로 이미 21 MB 해석을 시킬 수 있다(쓰기 한도의 429 는 해석 뒤). **새로 생기는 것은 "계정·토큰 없이"와 앞단의 21m 자리뿐 — 심각도 LOW 그대로** | P8-20 #1(P8-FIX-B12 명세 — cycle 3 에서 고침, 리뷰 c2 R1~R5): 모든 메서드에서 `multipart/` 를 대소문자 없이 보고, **REQUEST 디스패치 ∧ `POST` ∧ 업로드 두 경로**(`{id}` = 비어 있지 않은 경로 조각 하나 — UUID 검사 없음)가 아니면 해석하지 않는다. REQUEST 디스패치는 방화벽(`FilterChainProxy`) **뒤**에서 본문을 읽기 전에 415 `UNSUPPORTED_MEDIA_TYPE` 를 `sendError` 없이 쓰고, ERROR·FORWARD·INCLUDE·ASYNC 디스패치는 어느 해석 자리(Spring 의 resolver, Tomcat 의 `getParameter*`·`getParts`)로도 해석하지 않는다. **이것은 업로드 경로 밖의 D-052 를 바꾼다** — 매핑 없는 경로의 multipart 413(`AttachmentUploadLimitHttpIntegrationTest:118-119`)이 415 가 되고, decision-log(D-052·규칙을 적은 D-076 `decision-log.md:674`)·`application.yml:64-65` 주석·계약 README `docs/api/README.md` §2.2 의 예외·그 테스트의 JavaDoc 이 함께 바뀐다 — 카드를 쓸 때 Queen·사용자 승인이 필요하다. 다층 방어로 nginx 의 `/api/v1/auth/` 에 작은 `client_max_body_size`(C-8). G4·G19 가 방향을 확인했다(`resolve-lazily: true` 면 셋 다 빨강 — 다만 그것은 업로드 경로 안의 D-052 순서까지 깨므로 권고가 아니다) | Queen → backend(shared web) · devops(nginx — C-8) |

CRITICAL 0 · HIGH 0 · MEDIUM 0 · **LOW 1**(P8-S-07). 재현 테스트는 현재 동작을 단언한 녹색이다.

## P8-13. 작성·실행한 부정 테스트

위치 `apps/api/src/test/java/com/taskflow/security/`. 기존 클래스·`SecurityWorld`·`RealHttpBrowser` 는 수정하지 않았다(`RealHttpBrowser` 는 그대로 쓴다).

| 클래스 | 영역 | 내용 | 수 | 결과 |
|---|---|---|---|---|
| `Phase8Stage2WriteLimitSecurityTest`(MockMvc — 이 클래스의 컨텍스트만 운영 기본 한도 리미터 `@Primary`, 실제 시계; 가입 2회) | (a)·(j) | 프로젝트 생성 한도는 사용자 하나의 창(두 워크스페이스 10 + 10 뒤 A·B·새 C 모두 429, 수 그대로) · 한도가 찬 뒤 팀 워크스페이스 3개 → 프로젝트 0 | 2 | 2 통과 |
| `Phase8Stage2RequestBodyHttpSecurityTest`(실제 Tomcat — 다른 실제 HTTP 보안 테스트와 같은 컨텍스트 설정; cycle 2 부터 `CapturedOutput`) | (h) | 청크 본문의 문서 상한(대조: 작은 청크 404, 실재 Task 불변) · gzip 요청 본문을 풀지 않음(대조: 같은 머리 + 평문 404; 풀면 상한을 조금 넘는 본문의 400 은 일관성 확인 — cycle 2 에서 64 MiB 를 줄임) · P8-S-07 현재 동작 셋: 공개 CSRF 토큰의 POST(대조 `text/plain` 415), 토큰 없는 GET·OPTIONS(대조 본문 없음 200, 경계 인증 경로 401), 방화벽 거부 URL 의 ERROR 디스패치(대조 `text/plain` 같은 400) — 해석 표식(처리기 DEBUG 줄)·그 창의 WARN·ERROR·스택 0·모든 응답의 CORP(cycle 2 의 둘) | 5 | 5 통과 |

## P8-14. 가드 깨뜨려 보기 (D-030, 테스트 전략 §14.2)

실행기가 파일의 원래 바이트를 `scratch/guards/<G>.orig` 에 저장 → 한 곳만 바꿈 → 대상 클래스만 `./gradlew test --tests '…'` → JUnit XML 의 실패 이름 → 원래 바이트로 되돌림 → sha1 비교(기록 `scratch/guards/restores.jsonl`). 되돌린 뒤 `security.*` 전체를 다시 돌려 녹색(P8-15). cycle 2(G19~G22)부터 실행기는 복원한 파일을 **git 기준 blob**(`git -C <worktree> show 9bd3ee9673:<파일>`)과 부수기 전 해시 둘 다와 비교하고, 부수기 전 파일이 기준 blob 과 다르면 부수지 않는다(리뷰 c1 R8 — 전에는 저장한 사본과 방금 덮어쓴 파일을 비교해 늘 같았다; 리뷰어가 18 사본 모두 기준 blob 과 같음을 따로 확인했다).

| # | 대상 (파일 — 무엇을 보는가) | 부순 방법 | 빨강이 된 테스트 | 복원 sha1 | 기대? |
|---|---|---|---|---|---|
| G1 | `project/application/ProjectService.java:115` — 한도의 주체 | `acquireForWrite` 의 주체 `actorId` → `draft.workspaceId()`(워크스페이스별 키 흉내 — 이른 판정은 사용자 키라 차지 않는다) | 2 중 1: `theProjectCreateLimitIsOneBucketPerUserAcrossAllOfTheirWorkspaces`(A 11번째가 429 아님) | `f0d418c168fe…` = | 예 — 다른 하나(한 워크스페이스에 21번째)는 워크스페이스 키로도 429 라 녹색 |
| G2 | `project/application/DefaultProjectInitializer.java:37` — 기본 프로젝트는 PERSONAL 만 | `event.type() != WorkspaceType.PERSONAL` → `event.type() == null`(모든 워크스페이스에 기본 프로젝트) | 2 중 2: 위(10 → 11) + `creatingTeamWorkspacesAddsNoUncountedProjectsAfterTheLimitIsFull`(0 → 1 — 세지 않는 프로젝트가 생겼다) | `70068295bb02…` = | 예 |
| G3 | `shared/presentation/web/JsonInputConfiguration.java` `requestBodyReadLimitsCustomizer` — 문서 길이 상한 | `.maxDocumentLength(MAX_DOCUMENT_BYTES)` → `.maxDocumentLength(-1L)`(Jackson 기본 — 무제한) | 3 중 1: `aChunkedJsonBodyWithoutContentLengthStopsAtTheDocumentLimit`(400 기대 → 404 — 청크 본문을 끝까지 읽었다) | `c357dc0f7cae…` = | 예 — gzip·multipart 사례는 이 상한과 무관 |
| G4 | `application.yml:66` — multipart 를 핸들러 선택 전에 해석 | `resolve-lazily: false` → `true` | 3 중 1: `currentBehaviourP8S07MultipartIsParsedOnAnAnonymousNonUploadPath`(400 기대 → 415 — 해석하지 않았다) | `1f5f26cd5a5b…` = | 예 |
| G19 (cycle 2) | `application.yml:66` — G4 와 같은 곳(세 고정이 모두 무는가) | `resolve-lazily: false` → `true` | 5 중 3: `currentBehaviourP8S07MultipartIsParsedOnAnAnonymousNonUploadPath`·`…OnATokenlessGetToAPublicAuthPath`·`…InTheErrorDispatchOfAFirewallRejectedUploadShapedUrl` | `1f5f26cd5a5b…` = 기준 blob | 예 |
| G20 (cycle 2) | `identity/infrastructure/security/SecurityConfiguration.java:116` — ERROR 디스패치 permitAll | `.dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()` → `.denyAll()`(ERROR 디스패치를 보안 체인이 끝내 DispatcherServlet 에 닿지 않는다) | 5 중 1: `currentBehaviourP8S07MultipartIsParsedInTheErrorDispatchOfAFirewallRejectedUploadShapedUrl` | `a3a742e61be7…` = 기준 blob | 예 — 다른 넷은 REQUEST 디스패치라 녹색(이 고정이 ERROR 디스패치를 본다) |

`aGzipContentEncodedRequestBodyIsNotInflated` 에는 부술 운영 코드가 없다 — 요청 본문을 푸는 코드가 없다는 것을 단언한다. 판별력은 테스트 안의 대조(같은 `Content-Encoding: gzip` 머리 + 평문 JSON → 404, 즉 머리만으로 거절되지 않는다)가 보인다. 누가 요청 본문을 푸는 필터를 넣으면 첫 단언(400)이 404 로 빨강이 된다. 이 클래스 자체는 G3·G4 로 빨강이 됐다.

G19·G20 이 ③ 에 대해 보이는 것(리뷰 c2 R7): G19 는 ③ 에서 **표식이 판별한다**는 증거다 — 느슨한 해석이면 오류 컨트롤러가 여전히 400 `MALFORMED_REQUEST` 를 내므로 빨강이 될 수 있는 단언은 표식 수뿐이다. G20 은 ③ 이 **ERROR 디스패치가 보안 체인을 지나는 데 기댄다**는 것을 보인다 — denyAll 이면 대조의 상태도 바뀔 것이라(실행 로그는 이름만 남겨 어느 단언이 빨강인지 적지 않았다) 표식 단언을 따로 증명하지는 않는다.

## P8-15. 실행 결과 (S1)

| 명령 | 결과 |
|---|---|
| `./gradlew test --tests 'com.taskflow.security.*'`(시작 기준, `9bd3ee9`) | BUILD SUCCESSFUL in 1m 42s — 745 tests, 0 failures·errors·skipped(JUnit XML 49) |
| `./gradlew test --tests '…Phase8Stage2WriteLimitSecurityTest' --tests '…Phase8Stage2RequestBodyHttpSecurityTest'`(07:48~07:49) | BUILD SUCCESSFUL in 15s — 2 + 3 통과, 실패·건너뜀 0 |
| 가드 G1~G4(P8-14) | 모두 기대한 단언에서 빨강(gradle exit 1), sha1 일치 |
| `./gradlew test --tests 'com.taskflow.security.*'`(가드 뒤, 새 2 클래스 포함, 07:54~07:56) | **BUILD SUCCESSFUL in 1m 31s**, exit 0 — **750 tests**(745 + 새 5), 0 failures·errors·skipped(JUnit XML 51) |
| `cd apps/web && npm audit --omit=dev`(07:50:42) | found 0 vulnerabilities, exit 0 |
| `cd apps/web && npm audit`(전체 — 정보, 07:50:43) | 7 moderate severity vulnerabilities, exit 1 |
| OSV `querybatch`(07:50:31) | http 200 — 87 좌표 0건, 대조 4건 |

전체 `./gradlew clean build` 는 S2 가 끝에 한 번 돌린다(F8).

## P8-16. 의존성

- **백엔드(Java)**: `./gradlew -q dependencies --configuration runtimeClasspath`(exit 0)의 해석된 좌표 **87개**(1단계와 같은 수 — 좌표 변경 0)를 OSV 공개 API(`https://api.osv.dev/v1/querybatch`)에 2026-11-19 07:50:31 KST 한 번 보냈다. **보낸 것은 `{"package":{"ecosystem":"Maven","name":"<group>:<artifact>"},"version":"<version>"}` 88개뿐**(87 + 1단계와 같은 대조 `org.mariadb.jdbc:mariadb-java-client` 3.5.10) — 요청 본문 9,664 B, 팩토리 `runtime/reports/T-20261119-073318-ceec/scratch/deps/osv-request.json`·`osv-response.json`·`coords.txt`. 결과(http 200, 응답 566 B): **87개 0건**(Spring Boot 4.1.2·Framework 7.0.10·Security 7.1.2·Tomcat 11.0.27·Jackson 3.1.7·Flyway 12.4.0·Logback 1.5.38·HikariCP 7.0.2·MariaDB Connector/J 3.5.11 등), 대조 4건 GHSA-4jq2-8v3c-97w8·GHSA-fhx5-2xqw-2cgm·GHSA-grfq-r75j-rw9x·GHSA-h599-m3w5-9m7x(도구가 동작함 — 1단계와 같은 4건).
- **프런트**: `cd apps/web && npm audit --omit=dev`(npm 11.17.0 — `node_modules` 없이 잠금 파일로) — **found 0 vulnerabilities**, exit 0. 전체 `npm audit`(개발 의존성 포함 — 정보): **7 moderate severity vulnerabilities**, exit 1 — 권고 하나 `minimatch` 7.0.0 - 11.0.0 GHSA-g3hv-75wg-m249(globparts 증폭 DoS)가 `@typescript-eslint/typescript-estree` → `parser`·`type-utils`·`utils`·`eslint-plugin`·`typescript-eslint` 사슬로 7개(린트 도구 — 운영 번들에 없다, D-063 의 moderate 와 같은 계열; 수정은 `npm audit fix --force` = `typescript-eslint@8.73.0`, 범위 밖 메이저 고정 변경). 1단계가 UNVERIFIED 로 남긴 "P7 과 같을 것"이 실행으로 확인됐다(권고 1·7개). 보낸 것은 npm 이 하는 감사 요청(잠금 파일의 패키지 이름·버전을 npm 레지스트리 감사 API 로) 두 번뿐.
- 한계: OSV 에 없는 권고, 도달 가능성, Gradle 플러그인·빌드 도구·`testRuntimeClasspath` 는 보지 않았다(UNVERIFIED).

## P8-17. 보안 테스트 21 클래스의 가드 기록 지도 (T23-G12) — S2

대상: testing-strategy §13.9.1 16행이 "이름으로 찾지 못한" 21 클래스. 기록 찾기(문서 읽기): security-review 의 "가드 깨뜨려 보기" 절, decision-log, current-status, testing-strategy 를 **클래스 이름**과 그 클래스가 지키는 **운영 코드 이름**(필터·밸브·설정)으로 읽었다. Phase 2 §3 의 "(기존 테스트가 가드)" 는 그 클래스를 덮는 테스트로 인용한 것이지 부숴 본 기록이 아니라서 인정하지 않았다. 기록이 없거나 기록의 가드가 다른 클래스만 돌린 경우에는 이번에 **새 가드**를 돌렸다(G5~G18 — S1 의 G1~G4 에 이어서): 실행기 `scratch/guard.py` 가 원래 바이트 저장 → 한 곳만 바꿈 → 대상 클래스만 `./gradlew test --tests '<클래스>'` → JUnit XML 의 실패 이름 → 원래 바이트로 되돌림 → sha1 비교(`scratch/guards/restores.jsonl`). 가드마다 Gradle 은 BUILD FAILED(테스트 실패)였다.

| # | 클래스 | 지키는 것 | 가드 기록 | 종류 |
|---|---|---|---|---|
| 1 | `security.AcceptLanguageRemovalValveTest` | P8-FIX-B1 엔진 밸브가 `Accept-Language` 줄을 지운다 | **G17**(아래) — D-096 의 Queen 가드는 같은 밸브(`removeHeader` 빼기)를 부쉈지만 `AcceptLanguageHttpSecurityTest` 만 돌렸다 | 새 |
| 2 | `security.ContainerPathRejectionHttpSecurityTest` | P8-T07 컨테이너 경로 거부의 problem 형식(`RejectedPathErrorPageValve`) | **G18**(아래) — D-095 의 Queen 가드 "T07 `Accept-Language` 제거 빼기 → 1 빨강" 은 빨강이 된 테스트 이름을 적지 않았다 | 새 |
| 3 | `security.FormContentHttpSecurityTest` | `FormContentFilter` 끔(PUT·PATCH·DELETE 폼 본문의 깨진 `%` → 500 아님) | **G21**(아래 — cycle 2, 리뷰 c1 R7) · 그 전 기록 D-089 · 이 문서 P7-9(P7-FIX-B1 작업자 가드 13곳 중 "FormContentFilter")는 필터 이름만 | 새 |
| 4 | `security.JsonBodyReadLimitsHttpSecurityTest` | P8-FIX-B3 JSON 읽기 상한 | D-098 Queen 재검증 "FIX-B3 읽기 상한 4줄 빼기 → 3 빨강/4"(이 클래스의 테스트가 넷 — 계약의 가장 큰 요청 성공은 녹색이 맞다) | 기존(대상 이름) |
| 5 | `security.MalformedQueryHttpSecurityTest` | `QueryDecodingFilter` 의 이른 400 | D-103 P8-FIX-B5 ① — **클래스 이름**: 작성기 사본으로 되돌리면 CORP 5 빨강. 그 전 D-089(Queen 가드 — 필터 무력화 → 4 빨강) | 기존(클래스 이름) |
| 6 | `security.QueryScalarStrictnessSecurityTest` | 쿼리 스칼라 엄격화(P7-S-02·03·05) | **G22**(아래 — cycle 2) · 그 전 기록 D-089("가드로 확인")·P7-9 가드 목록("빈 UUID·편집기·날짜 파서·필수 구별·`+` 허용")은 대상 이름만 | 새 |
| 7 | `security.RejectedPathErrorPageValveTest` | `RejectedPathErrorPageValve.normalise()` | D-102 P8-FIX-B2 ④ — 그 줄 빼기 → 새 단위 테스트(`aRejectedPathRequestReachesTheNextValveWithoutAcceptLanguage`)만 빨강 | 기존(대상 이름) |
| 8 | `attachment.AttachmentAccessIntegrationTest` | 첨부를 읽을 수 없으면 무작위 ID 와 같은 404 | **G13** | 새 |
| 9 | `attachment.AttachmentPathlessIdorIntegrationTest` | 경로에 프로젝트가 없는 `/attachments/{id}/*` 의 숨김 | **G13**(같은 가드) | 새 |
| 10 | `collaboration.CommentAttachmentIntegrationTest` | 댓글당 첨부 10(L-10) | **G14** | 새 |
| 11 | `notification.NotificationApiIntegrationTest` | 접근을 잃은 프로젝트의 알림 숨김(N-05) | **G16** | 새 |
| 12 | `attachment.AttachmentAtomicityIntegrationTest` | 업로드가 실패하면 옮긴 파일을 지운다 | **G15** | 새 |
| 13 | `contract.ContractSecurityCrossCheckTest` | P-18 — 계약의 보안 선언 = 실제 체인 | **G12** | 새 |
| 14 | `identity.LoginLogoutIntegrationTest` | 로그인 때 CSRF 토큰 교체 | **G5** | 새 |
| 15 | `identity.PasswordResetIntegrationTest` | 재설정 확정이 모든 세션을 지운다 | **G8** | 새 |
| 16 | `identity.PasswordChangeIntegrationTest` | 새 비밀번호 정책(UTF-8 72바이트) | **G7** | 새 |
| 17 | `identity.RegistrationIntegrationTest` | 비밀번호 정책 경계 | **G7**(같은 가드) | 새 |
| 18 | `identity.CsrfTokenIntegrationTest` | `GET /auth/csrf` 의 토큰 = 쿠키 | **G10** | 새 |
| 19 | `identity.SensitiveDataIntegrationTest` | 로그·감사 기록에 비밀 없음 | **G9** | 새 |
| 20 | `identity.SecureCookieIntegrationTest` | 세션 쿠키 `Secure` | **G6** | 새 |
| 21 | `shared.presentation.rest.RequestValidationTest` | UUID 가 아닌 경로 ID → 형식을 드러내지 않는 404 | **G11** | 새 |

새 가드(운영 코드 경로는 `apps/api/src/main/java/com/taskflow/` 아래):

| # | 대상 (파일 — 무엇을 보는가) | 부순 방법 | 빨강이 된 테스트 | 복원 sha1 |
|---|---|---|---|---|
| G5 | `identity/infrastructure/security/SecurityConfiguration.java` `sessionAuthenticationStrategy` | 목록에서 `csrfRotation` 을 뺌 | LoginLogout 12 중 1: `loginEstablishesANewSessionAndRotatesTheCsrfToken` | `a3a742e61be7…` = |
| G6 | `identity/infrastructure/security/SessionCookieConfiguration.java` `cookieSerializer` | `setUseSecureCookie(secure)` → `(false)` | SecureCookie 1 중 1: `sessionAndCsrfCookiesAreSecureWhenConfigured` | `a2e83633a98d…` = |
| G7 | `identity/domain/PasswordPolicy.java` | `MAX_UTF8_BYTES` 72 → 75 | 15 중 2: Registration `passwordPolicyBoundaries`, PasswordChange `newPasswordFollowsThePolicy` | `47643013dd32…` = |
| G8 | `identity/application/PasswordResetService.java` `confirm` | `deleteAllSessions(userId)` → `0` | PasswordReset 11 중 1: `confirmChangesThePasswordInvalidatesEverySessionAndConsumesTheToken` | `46c82eec2855…` = |
| G9 | 같은 파일 `confirm` 의 감사 | 감사 세부 값을 받은 재설정 토큰 원문으로 | SensitiveData 2 중 1: `secretsNeverReachLogsOrAuditRecords`(실패 메시지에 시험용 일회 토큰이 실리므로 실행 로그에는 테스트 이름만 남겼다) | `46c82eec2855…` = |
| G10 | `identity/presentation/rest/AuthController.java` `csrf` | 본문 토큰 뒤에 한 글자 | CsrfToken 2 중 2 | `9c2541a1a791…` = |
| G11 | `shared/presentation/rest/RequestErrors.java` | 경로 변수 형 불일치 404 → `MALFORMED_REQUEST` | RequestValidation 49 중 1: `nonUuidPathVariableIsNotFoundWithoutRevealingTheFormat` | `a27acb94c18e…` = |
| G12 | `identity/infrastructure/security/SecurityConfiguration.java` `PUBLIC_API_PATTERNS` | `/api/v1/auth/password-reset/**` 를 뺌 | ContractSecurityCrossCheck 3 중 1: `operationsWithoutSessionRequirementAreReachableWithoutASession` | `a3a742e61be7…` = |
| G13 | `attachment/application/AttachmentReader.java` `locate` | 읽을 수 없는 프로젝트의 첨부 → `accessDenied`(403) | 10 중 4: AttachmentAccess `readersSeeListPreviewAndDownloadAndOthersGetTheSame404AsARandomId`·`uploaderOrManagerDeletesOthersGet403Or404WithoutSideEffects`·`anUploaderDemotedToViewerStillDeletesTheirOwnButARemovedOneCannot`, AttachmentPathlessIdor `attachmentIdEndpointsHideEveryTargetStateExactlyLikeARandomId` | `8b583519c7e5…` = |
| G14 | `attachment/application/AttachmentService.java` 댓글당 상한 | `>=` → `>` | CommentAttachment 7 중 1: `aCommentHoldsTenAttachments` | `d013f71c416a…` = |
| G15 | 같은 파일 `store` | 실패 때 `discardStored` 호출을 뺌 | AttachmentAtomicity 4 중 2: `failingActivityRecordRollsBackTheRowAndRemovesTheMovedFile`·`failingMetadataInsertRemovesTheMovedFile` | `d013f71c416a…` = |
| G16 | `notification/infrastructure/persistence/JdbcNotificationRepository.java` 목록·수 조건 | 접근 프로젝트 필터를 `OR TRUE` 로 | NotificationApi 6 중 1: `notificationsOfAProjectYouLostAccessToAreHiddenButKept` | `10b50fcfb4d6…` = |
| G17 | `shared/infrastructure/config/AcceptLanguageRemovalValve.java` `invoke` | `removeHeader(HEADER)` 를 뺌 | AcceptLanguageRemovalValve 4 중 1: `theNextValveSeesNoAcceptLanguageLineAndEveryOtherHeader` | `17b9cb496809…` = |
| G18 | `shared/infrastructure/config/RejectedPathErrorPageValve.java` `invoke` | `isRejectedPath` 판정을 끔(`false &&`) | ContainerPathRejection 9 중 7: `everyContainerRejectedPathAnswersTheFirewallsMalformedRequestProblem`·`anEncodedSlashBackslashOrNulNeverReachesAHandlerOrTheSessionStore`·`theRejectionLogsNoValueNoStackAndNoWarning`·`requestStateTheApplicationNeverNormalisedCannotBreakTheProblem`·`tooManyLocalesCannotBreakTheProblem`·`aRoutedRequestsBodyIsNeverParsed`·`headerLevelRejectionsWithAnIntactRequestLineGetTheSameProblem`. 녹색 2 는 기대대로 — `requestsWhosePathCannotBeReadStayTheContainersOwn400`(밸브가 손대지 않는 컨테이너 자신의 400), `theValveSitsOnceOnTheApplicationsHostAndKeepsItAsyncCapable`(등록 검사) | `c924bd432e47…` = |
| G21 (cycle 2) | `apps/api/src/main/resources/application.yml:84` `spring.mvc.formcontent.filter.enabled` | `false` → `true`(필터를 다시 켬) | FormContent 3 중 2: `theFormContentFilterIsNotRegistered`·`brokenEscapesInPutPatchAndDeleteFormBodiesAreNever500AndLeaveNoErrorLog` | `1f5f26cd5a5b…` = 기준 blob |
| G22 (cycle 2) | `shared/presentation/web/QueryScalarBindingAdvice.java` `StrictIntegerEditor.DECIMAL` | `-?[0-9]+` → `[-+]?[0-9]+`(정수 편집기가 `+` 부호를 받는다) | QueryScalarStrictness 4 중 3: `everyPagedListTakesOnlyDecimalPageAndSize`·`theRequiredDeleteVersionKeepsRequiredForAnEmptyValueAndIsStrictOtherwise`·`queryScalarsAreJudgedBeforeTheResourceSoHiddenAndUnknownLookTheSame` | `80d56090fe58…` = 기준 blob |

되돌린 뒤: `git diff HEAD -- apps/api/src apps/web/src` 비어 있음, 운영 코드의 `GUARD-BREAK` 0, 복원 기록 18행(G1~G18) 모두 sha1 일치. 녹색(F8): `cd apps/api && ./gradlew clean build`(08:59~09:03 KST, exit 0) — **BUILD SUCCESSFUL in 4m 15s**, JUnit XML 260 파일 · **2369 테스트**(기준 2364 + S1 새 5), 실패·오류·건너뜀 0, P-21 "관측 54개 · 아직 관측하지 않음 (0)". 그 안에서 위 21 클래스 + S1 의 새 2 클래스 = 161 테스트 모두 통과. `cd apps/web && npm audit --omit=dev`(09:04) — found 0 vulnerabilities(전체 감사는 S1 의 P8-16 기록 — 잠금 파일 변경 0).

**G12**: 21 클래스 모두 가드 기록이 있다 — 기존 3(클래스 이름 1 · 대상 이름 2), 새 18(가드 16회 — G5~G18, cycle 2 의 G21·G22). 한계는 P8-19.

## P8-18. U-11 브라우저 이미지 디코드 폭탄 (T23-G13) — S2

| 항목 | 증거 | 판정 |
|---|---|---|
| 서버 쪽 (1단계 P8-2 #5 다시 확인) | 코드 읽기(grep): `apps/api/src/main` 에 `javax.imageio`·`java.awt`·`BufferedImage`·`ImageIO` **0** — 서버는 이미지를 풀지 않는다. 형식은 바이트 판별, 파일 상한 20MB(`application.yml:58·215`), 가로·세로 크기는 읽지 않는다(`attachment` 패키지에 width·height·`IHDR` 0). 미리보기 응답은 `nosniff` + CSP `sandbox`(`AttachmentContentResponses`) | **NOT-A-DEFECT**(서버) 그대로 |
| 웹 미리보기 | 코드 읽기 `apps/web/src/features/attachments/AttachmentListing.tsx:247-289`·`api.ts:33-45`: 목록에는 썸네일·자동 로드가 없다. 래스터(`previewable`)에만 있는 "미리보기"를 누르면 Mantine `Modal size="xl"` 안에 `<img src={attachmentPreviewUrl(id)}>` 하나가 뜬다 — `maxWidth: 100%`·`height: auto`, `width`·`height` 속성 없음, `loading`·`decoding` 없음, `onError` → 안내 문구 + 내려받기 링크 | — |
| 실험 (설치된 Chromium, 로컬 정적 페이지) | **하지 않았다.** 이 세션에서 실험 입력(머리에 큰 크기를 적은 작은 이미지 파일)을 만드는 스크래치 생성기를 쓰는 단계가 2026-11-19 08:14 KST 에 안전 분류기로 중단됐다. 그 중단을 따라 다시 시도하거나 바꿔 쓰지 않았고, 부분 파일은 지웠다(팩토리 보고 폴더 `scratch/` — 저장소 밖). 실험이 없어 `npm ci`·Chromium 도 돌리지 않았다 | **UNVERIFIED** — 이유: 실험 입력을 만들지 못했다 |
| 위협 모델 (코드 읽기) | **누가 일으키나**: 그 프로젝트에 업로드할 수 있는 워크스페이스 구성원(MEMBER 이상 — 인증·업로드 한도·워크스페이스 용량 안, 업로드는 감사·활동 기록에 남는다). **누가 영향받나**: 그 첨부의 "미리보기"를 누른 구성원의 그 브라우저 탭(목록만 보는 사용자는 영향 없음). 서버·DB·다른 사용자의 세션에는 닿지 않는다. 첨부는 올린 사람·MANAGER 가 지울 수 있다. 최악의 경우(가정 — 재지 않음): 그 탭이 느려지거나 렌더러가 메모리 부족으로 죽는다 | 심각도 추정 **LOW**(PLAUSIBLE — 실증이 없어 결함 ID 를 붙이지 않는다) |
| 권고 | 측정 카드(P8-20 #4): Queen 이 실험 입력을 마련할 방법을 정하면 같은 로컬 정적 페이지 실험(로드·오류 이벤트까지 시간, 탭 응답, 충돌, 렌더러 메모리)을 다시 한다. 측정에서 탭이 죽거나 오래 멈추면 완화 후보: 업로드 때 서버가 PNG·JPEG·GIF·WebP 머리의 가로·세로만 읽어(디코드 없음) 픽셀 수 상한을 넘으면 `previewable=false`(내려받기는 그대로) | Queen |

**G13**: 서버 쪽은 NOT-A-DEFECT(코드 읽기), 브라우저 쪽은 **UNVERIFIED**(위 이유) — 남은 틈이다.

## P8-19. 검증하지 못한 범위·남은 위험

- **(g)** Linux 호스트에서 Docker 뒤의 실제 클라이언트 IP — 이 Mac 에서 잴 수 없다(UNVERIFIED, P8-11 g).
- **(b)** 2 KB 넘는 압축 응답의 업무 데이터 길이 오라클 — 재지 않았다(UNVERIFIED — 비밀은 압축 응답에 없다).
- **(d)** 5xx 경로(`GlobalExceptionHandler.java:55·129·169`)가 남기는 예외 메시지 — 원인별(JDBC 드라이버·5xx 로 새는 Jackson·Tomcat 예외)로 비밀이 실릴 수 있는지 보지 않았다(UNVERIFIED — P8-11 d, 리뷰 c1 R6).
- **P8-S-07** — tmpfs 채우기·api `mem_limit` 안의 메모리 압박(동시 해석 수, 다른 업로드의 해석 실패)은 설정 읽기만(PLAUSIBLE). nginx 업로드 location 정규식이 방화벽 거부 모양(`;`·`//`)을 21m 로 받는지는 nginx 설정 읽기(앞단을 재지 않았다). 방화벽 거부는 `;`·`//` 두 모양, 메서드는 GET·OPTIONS·POST 만 실행했다(HEAD 등은 코드 읽기). 수정 카드 P8-FIX-B12 가 경로 자체를 막는다(P8-20 #1).
- **U-11 브라우저 쪽** — 실험을 하지 못했다(UNVERIFIED, P8-18).
- **(i)** 재확인과 삭제 사이의 디렉터리 바꿔치기 — 저장소 볼륨에 쓸 수 있는 로컬 공격자만(범위 밖).
- **(j)** 사용자 하나가 접근하는 프로젝트 수의 상한 없음 — 그 비용은 P8-T09 2단계.
- **G12 기록의 깊이**: P8-17 에서 인용한 기존 기록 3개 중 `JsonBodyReadLimitsHttpSecurityTest`(D-098 — "읽기 상한 4줄 빼기 → 3 빨강/4")·`RejectedPathErrorPageValveTest`(D-102 — 7행의 메서드 이름은 작업자의 추론)의 기록은 클래스 이름을 적지 않았다. `FormContentHttpSecurityTest`·`QueryScalarStrictnessSecurityTest` 는 cycle 2 에서 G21·G22 로 이름 있는 빨강을 얻었다(리뷰 c1 R7). 새 가드는 클래스마다 한 성질만 부쉈다 — 클래스의 모든 단언이 무는지는 보이지 않는다.
- **의존성**: `testRuntimeClasspath`·Gradle 플러그인의 OSV, 도달 가능성 — 보지 않았다.
- **Docker 이미지**: 읽은 이미지(`taskflow-api:local`·`taskflow-web:local`, 2026-11-18 15:03 KST)는 기준 `9bd3ee9` 보다 앞선다(k1).
- **다중 인스턴스** — 범위 밖(1단계 그대로).

## P8-20. 다른 카드로 넘길 것

1. **P8-FIX-B12**(Queen 결정 — 다음 차수, backend shared web · devops nginx) — P8-S-07, cycle 2 에서 넓힌 범위(P8-12 — 리뷰 c1 R1). 명세(cycle 3 에서 고침 — 리뷰 c2 R1~R5):
   - **판정 기준**: `Content-Type` 이 `multipart/` 로 시작하면(대소문자 무시 — `StandardServletMultipartResolver.isMultipart` 와 같은 기준) **메서드와 무관하게** 대상이다. 해석을 허락하는 것은 **REQUEST 디스패치 ∧ `POST` ∧ 업로드 두 경로**(`/api/v1/tasks/{id}/attachments`·`/api/v1/comments/{id}/attachments`)뿐이다. `{id}` 는 **비어 있지 않은 경로 조각 하나**(`/` 없음)이고 **UUID 인지 보지 않는다** — 그래야 `AttachmentUploadLimitHttpIntegrationTest` 의 `/api/v1/tasks/not-a-uuid/attachments` 줄(`:114`·`:121`·`:125` — 413·400·404)이 그대로다(UUID 판정은 지금처럼 핸들러 쪽 404).
   - **자리 — 방화벽 뒤**: REQUEST 디스패치의 415 판정은 `FilterChainProxy`(방화벽과 보안 체인) **뒤**, DispatcherServlet 의 해석 앞에 둔다(체인 뒤의 서블릿 필터, 또는 resolver). 그래서 방화벽이 거부하는 `;`·`//` 모양은 방화벽의 400 `MALFORMED_REQUEST` 그대로이고(회귀 ③), 인증 경로의 비로그인 요청은 401, 토큰 없는 쓰기는 CSRF 403 이 지금처럼 먼저다. 판정을 방화벽 앞에 두면 그 모양도 415 가 된다 — 이 명세는 그 길을 고르지 않는다.
   - **REQUEST 디스패치의 응답**: 본문을 읽기 전에 415 `UNSUPPORTED_MEDIA_TYPE` problem — **`sendError` 를 쓰지 않고** 직접 쓴다(`QueryDecodingFilter`·`ProblemSecurityHandler` 처럼 `HandlerExceptionResolver` 로 problem; 체인 밖이므로 정본 보안 헤더 `SECURITY_HEADER_WRITER` — CORP 포함, h5). `sendError` 면 ERROR 디스패치가 그 본문을 다시 해석한다.
   - **그 밖의 디스패치 — ERROR·FORWARD·INCLUDE·ASYNC 는 어떤 경우에도 해석하지 않는다.** `OncePerRequestFilter` 는 기본값으로 ASYNC·ERROR 디스패치를 건너뛰므로(`shouldNotFilterAsyncDispatch`·`shouldNotFilterErrorDispatch` = true) REQUEST 디스패치 필터만으로는 이 줄을 채우지 못한다 — 디스패치 쪽 판정이 따로 있어야 한다. 해석하는 자리는 둘이다: ⓐ Spring `DispatcherServlet.checkMultipart` → `MultipartResolver`(예: 감싼 resolver 의 `isMultipart` 가 REQUEST 디스패치 + 업로드 경로에서만 참), ⓑ **Tomcat 자신** — `Request.parseParameters` 가 `multipart/form-data` 면 메서드 판정 전에 `parseParts(false)` 를 부른다(tomcat-embed-core 11.0.27 — 리뷰 c2 R2 의 바이트코드 읽기; 실패는 기록만 하고 던지지 않는다). 그래서 **조치는 `getParameter*`·`getParts` 에도 성립해야 한다** — 예: 서블릿 래퍼가 `getContentType`·`Content-Type` 머리와 함께 `getParameter*`·`getParts`·`getPart` 도 덮는다(Tomcat 은 자기 `Request` 를 읽으므로 `getContentType` 만 숨기는 래퍼는 ⓑ 를 닫지 못한다), 또는 `RejectedPathErrorPageValve` 처럼 컨테이너 단계에서 `Content-Type` 을 지운다. 선례: `QueryDecodingFilter.hasParameterBody` 가 multipart·폼 본문이면 `getParameterMap` 을 부르지 않는다. 방화벽 거부만 막는 `RequestRejectedHandler`(problem 을 직접 씀)는 한 원인만 닫는다 — 다른 `sendError`(보안 처리기·쿼리 필터의 대비 경로, 컨테이너 자신의 오류)도 ERROR 디스패치를 만든다(함께 써도 된다). ERROR 디스패치의 응답은 원래 오류 그대로(방화벽 400 `MALFORMED_REQUEST`).
   - **D-052 를 업로드 경로 밖에서 바꾼다(리뷰 c2 R1)**: 지금은 multipart 크기 초과·구조 오류가 **매핑 없는 경로의 404 보다도** 먼저다(`AttachmentUploadLimitHttpIntegrationTest` JavaDoc `:40-43`, `:118-119` — 회원의 큰 multipart `POST /api/v1/no-such-endpoint` → 413 `PAYLOAD_TOO_LARGE`). B12 에서는 415 `UNSUPPORTED_MEDIA_TYPE` 가 된다. 함께 바꿀 것: decision-log(README·`application.yml` 이 인용하는 D-052, 규칙을 적은 D-076 `decision-log.md:674`), `apps/api/src/main/resources/application.yml:64-65` 주석, 계약 README `docs/api/README.md` §2.2 의 예외(`:128`), 그 테스트의 JavaDoc. **결정 변경이라 카드를 쓸 때 Queen·사용자 승인이 필요하다.** 업로드 두 경로 안의 D-052 순서(413·400 이 경로 ID 404 보다 먼저)는 그대로다.
   - **회귀 — 뒤집을 단언**: ① `Phase8Stage2RequestBodyHttpSecurityTest#currentBehaviourP8S07MultipartIsParsedOnAnAnonymousNonUploadPath` → 415; ② `#currentBehaviourP8S07MultipartIsParsedOnATokenlessGetToAPublicAuthPath` → `GET /auth/csrf`·`OPTIONS /auth/login` 415·해석 표식 0, 인증 경로 경계 401 그대로·표식 0; ③ `#currentBehaviourP8S07MultipartIsParsedInTheErrorDispatchOfAFirewallRejectedUploadShapedUrl` → `;`·`//` 둘 다 방화벽 400 그대로·표식 0 — **같은 캡처 창에 양성 대조를 둔다(리뷰 c2 R3)**: 로그인한 사용자의 닫히지 않은 multipart `POST` 를 실제 업로드 경로(B12 도 REQUEST 디스패치에서 해석한다)에 보내 표식 1, 그 뒤의 ERROR 디스패치 요청들은 표식을 더하지 않는다(대조가 없으면 DEBUG 줄이 사라져도 — 로그 수준·문구·로거 이름이 바뀌어도 — 0 으로 녹색이 된다); ④ `AttachmentUploadLimitHttpIntegrationTest#multipartSizeAndStructureErrorsComeBeforePathErrors` 의 `:118-119`(매핑 없는 경로) 413 → 415 `UNSUPPORTED_MEDIA_TYPE` — 같은 테스트의 업로드 경로 줄(`not-a-uuid`·`RANDOM_TASK`)은 그대로.
   - **더할 것**: 대소문자 변종(`Multipart/Form-Data`·`MULTIPART/mixed`), 공개 경로의 `HEAD`·`PUT`·`PATCH`·`DELETE`, 공개 액추에이터 `/actuator/health`·`/actuator/health/**`·`/actuator/info`(모든 메서드 permitAll → 415; 컨테이너 HEALTHCHECK 는 multipart 없는 `curl` GET 이라 영향 없다 — `apps/api/Dockerfile:84-85`), 방화벽의 **경로 아닌 거부 하나**(허용 목록 밖의 메서드 또는 거부되는 머리 값 — 같은 `requestRejectedHandler` 의 `sendError(400)` → ERROR 디스패치, 코드 읽기) → 400 그대로·표식 0, 로그인한 사용자의 업로드 아닌 경로, 415 응답의 보안 헤더(CORP), 업로드 경로의 GET multipart, 그리고 **표식에 기대지 않는 단위 회귀**(리뷰 c2 R2) — ERROR·FORWARD·INCLUDE·ASYNC 디스패치와 업로드 밖 경로에서 resolver 의 `isMultipart` 가 거짓이고 `getParameter*`·`getParts` 가 본문을 읽지 않는다(예: 읽으면 실패하는 입력 스트림을 단 요청으로).
   - **녹색 그대로**: `AttachmentUploadLimitHttpIntegrationTest` 의 업로드 경로 줄(④ 밖), `ContainerPathRejectionHttpSecurityTest#aRoutedRequestsBodyIsNeverParsed`, 업로드 테스트(`Phase6UploadAttackSecurityTest`·`CommentAttachmentIntegrationTest`·`AttachmentAtomicityIntegrationTest`).
   - **다층 방어(devops — C-8)**: nginx `/api/v1/auth/` 에 작은 `client_max_body_size`(예 64k). 업로드 location 정규식은 방화벽이 거부할 모양도 21m 로 받는다 — 정규식을 좁히는 것(ID 자리를 UUID 모양으로)은 선택이다(API 쪽 판정이 정본).
   - 이 카드는 고치지 않았다.
2. **선택적 다층 방어** — Connector/J `permitRedirect=false`(`application-prod.yml` 의 URL — 1단계 넘길 것 #6 의 남은 절반, C-8). 같은 URL 을 이번 차수 P8-FIX-B11 ① 이 다루므로 그 뒤에 함께 볼 것.
3. **P8-T16 2단계** — CI 액션을 메이저 태그 대신 커밋 SHA 로 고정할지(지금은 머리 주석에 기록된 선택, 토큰 읽기 전용·비밀 없음 — k3).
4. **U-11 측정**(Queen) — 브라우저 디코드 실험의 입력을 마련할 방법을 정하고 P8-18 의 실험을 다시 한다. 그 결과로 완화(업로드 때 머리의 크기만 읽어 `previewable=false`)가 필요한지 정한다.
5. **testing-strategy §13.9.1 갱신**(Queen — 이 카드는 그 문서를 고치지 않는다): 16행 → P8-17 의 대응표(21 클래스 모두 가드 기록), 빈칸 T23-G07 해소(P8-11 — 남은 틈 (g)·(b)), T23-G12 해소(P8-17), T23-G13 부분(서버 NOT-A-DEFECT, 브라우저 UNVERIFIED — #4).
6. **릴리스·운영 문서**(P8-T18 계열) — (g) Linux 호스트의 Docker 뒤 클라이언트 IP 보존을 배포 때 확인할 항목으로.
7. 1단계 넘길 것 #6 의 compose API 포트 비노출 — **닫힘**(k2).

## P8-21. cycle 2 실행 기록 (덩어리 T20-C — 리뷰 c1 R1~R8)

| 명령 (2026-11-20 KST) | 결과 |
|---|---|
| `./gradlew test --tests '…Phase8Stage2RequestBodyHttpSecurityTest'`(새 고정 둘 + gzip 사례 줄임, 17:50 · 고정 (a) 에 OPTIONS·인증 경로 경계를 더한 뒤 다시) | BUILD SUCCESSFUL in 11s · 9s — 5 테스트, 실패 0 |
| 가드 G19·G20(P8-14), G21·G22(P8-17) | 모두 기대한 단언에서 빨강(gradle exit 1) — 3/5 · 1/5 · 2/3 · 3/4, 복원 sha1 = git 기준 blob = 부수기 전. 운영 코드의 `GUARD-BREAK` 0, `git diff 9bd3ee9673 -- apps/api/src/main` 비어 있음 |
| `cd apps/api && ./gradlew clean build`(17:59~18:02) | **BUILD SUCCESSFUL in 2m 42s**, exit 0 — JUnit XML 260 · **2371 테스트**(기준 2364 + 이 카드의 새 7 — WriteLimit 2 · RequestBody 5), 실패·오류·건너뜀 0 · P-21 "관측 54개 · 아직 관측하지 않음 (0)" |
| cycle 3(덩어리 T20-D — 문서만): `./gradlew test --tests 'com.taskflow.security.*'`(18:26~18:30) | **BUILD SUCCESSFUL in 3m 22s**, exit 0 — JUnit XML 51 · **752 테스트**(기준선 745 + 이 카드의 새 7), 실패·오류·건너뜀 0. 테스트 파일을 바꾸지 않아 `clean build` 는 다시 돌리지 않았다(리뷰 c2 R3 의 양성 대조는 테스트에 넣지 않고 P8-20 #1 의 회귀 요구로 적었다) |

실행 로그는 팩토리 `runtime/reports/T-20261119-073318-ceec/scratch/`(`guard-G19.log`~`guard-G22.log`, `clean-build-c2.log`)에 테스트 이름과 수만 남겼다(리뷰 c1 R3 — 단언 메시지·토큰·쿠키 값은 싣지 않는다). 결론: CRITICAL 0 · HIGH 0 · MEDIUM 0 · LOW 1(P8-S-07 — 범위를 넓혀 고정, 심각도 그대로). U-11 브라우저 쪽은 UNVERIFIED 그대로(Queen 결정).

## P8-22. 조치 상태 (P8-FIX-B12 — main `9038574`·`5fb4488`, D-114 — Queen 기록)

| 결함 | 조치 | 회귀 |
|---|---|---|
| P8-S-07 (LOW) 로그인 없는 multipart 해석 | ✅ `MultipartGateFilter` — 보안 체인 뒤에서 업로드 두 경로의 POST REQUEST 디스패치만 multipart 해석, 그 밖 415 (`sendError` 없이, 보안 헤더·CORP), ERROR·FORWARD·INCLUDE·ASYNC 디스패치는 `Content-Type` 을 숨기고 `getParameter*`·`getParts`·`getPart` 를 Tomcat 에 넘기지 않는다. 업로드 경로 밖의 D-052 를 바꿈 (사용자 승인 2026-11-20) | `Phase8Stage2RequestBodyHttpSecurityTest` 의 고정 셋을 뒤집음 (① 업로드 경로 밖 POST·PUT·PATCH·DELETE 415, ② 토큰 없는 GET·OPTIONS·HEAD·공개 액추에이터 415, ③ 방화벽 거부 — `;`·`//`·`X-XSRF-TOKEN` C1 바이트 — 의 ERROR 디스패치 해석 0 + 양성 대조) · `MultipartGateFilterTest` 46 · `AttachmentUploadLimitHttpIntegrationTest` ④. 가드 GA1~GA11·GB1·GB2 (팩토리 `runtime/reports/T-20261120-225611-fb0c/progress.md`) |

남은 것: 2 MB 넘게 계속 보내는 클라이언트는 Tomcat 의 swallow 한도로 이른 415 를 놓칠 수 있다 (지금의 이른 401·403 과 같음) · nginx `/api/v1/auth/` 본문 상한 (C-8) 권고 · 등록의 디스패치 유형을 고정하는 테스트는 P8-FIX-B14.

## P8-23. 조치 상태 (P8-T27 — main `6c1ea30`..`4548d5b`, D-119 — Queen 기록)

| 결함 | 조치 | 확인 |
|---|---|---|
| P8-S-02 (LOW) 느린 연결 | ✅ nginx `client_header_timeout 10s`·`client_body_timeout 15s`·IP 당 `limit_conn 256`(→ 429 `RATE_LIMITED`·`Retry-After: 1`), 본문 버퍼링 유지 | 작업자 측정(nginx 만 — 느린 머리 10.0 s·느린 본문 15.0 s 에 끊김, 256 + 1 → 429) · Queen 풀스택 E2E 133 에서 429 줄 0 / 18,329. 남은 것: IP 당 열린 연결 수 상한 없음 |
| P8-S-06 (LOW) nginx 자체 오류 HTML·헤더 없음 | ✅ `/api/` 의 nginx 자체 400·494·413·429·502·503·504 → 계약 `Problem` 의 problem+json(502~504 `INTERNAL_ERROR` — 사용자 결정, `instance` 고정 `"/api/"`, `traceId` = `$request_id` — 접근 로그 줄 끝에도) + 정적 보안 헤더, 입력 반사 없음 | 작업자 측정(전후 대조) · 리뷰 c2·c3 가 여섯 본문을 계약 스키마로 대조 · Queen 풀스택에서 `%ZZ` → 400 problem·헤더 3종·추적 ID 가 로그에 1 줄. 남은 것: 414 HTML, 503 은 재지 않음 |

---

# Phase 9 (W14) — 위키 보안 검토 (반증형, AC-376)

> 작성: developer (W14 phase B, 작업 T-20261205-184519-c962) · 2026-12-05 · 방식: `.claude/skills/taskflow-security-review` — 가설을 세우고 기존 테스트·E2E·코드 읽기로 반증한다.
> 근거 결정: D-010(404), D-012a(CSRF 헤더 전용), D-025·D-050(파일), D-123~D-127(위키), ADR-013 §3.5~§3.10a.
> 대상: 기준 `31b8df9`(W13) + W14 작업 트리(phase A 코드 후속 + phase B). 서버 프로덕션 코드는 고치지 않았다(고칠 결함이 없었다).

## W14-1. 범위

위키 오퍼레이션 15개(`listWikiPages`·`createWikiPage`·`getWikiPage`·`updateWikiPage`·`replaceWikiPageContent`·`moveWikiPage`·`trashWikiPage`·`listWikiTrash`·`restoreWikiPage`·`purgeWikiPage`·`listWikiPageFiles`·`uploadWikiPageFile`·`downloadWikiFile`·`previewWikiFile`·`deleteWikiFile`)와 웹의 위키 화면(트리·보기·편집기·Markdown 원문·붙여넣기·업로드·휴지통). 권한: 워크스페이스 구성원은 읽기·쓰기(FR-364), 휴지통 복원은 옮긴 사람 또는 ADMIN 이상, 영구 삭제는 ADMIN 이상, 비구성원은 무엇이든 404(D-010).

## W14-2. 영역별 가설·증거·판정

| # | 영역 | 반증 가설 | 증거(실행한 것·읽은 것) | 판정 |
|---|---|---|---|---|
| 1 | XSS 벡터 | 저장된 문서나 클라이언트 렌더링을 거쳐 앱 오리진에서 스크립트가 돈다 | 서버는 허용 목록 밖 노드·마크·속성·키를 400 으로 거부하고 정규형으로 다시 쓴다(`StreamingWikiDocumentCodecTest`·`WikiContentIntegrationTest`·`WikiSchemaFixtureRoundTripTest`, 공유 어긋남 픽스처 sha1 `14ad6803dd61b66bf860269374d4227a8d8b396c` 그대로). 웹은 문서를 ProseMirror DOM 직렬화로만 그린다 — `apps/web/src` 에 `innerHTML`·`dangerouslySetInnerHTML`·`insertAdjacentHTML`·`DOMParser`·`outerHTML` 0건(2026-12-05 grep), 걸림 테스트 `tests/features/wiki/no-html-rendering.test.ts` 녹색(phase A 의 R14 첫 구현이 DOMParser 를 쓰자 이 테스트가 거부해 `view.pasteHTML` 로 바꿨다 — 가드가 실제로 동작함). 외부 링크 `rel="noopener noreferrer nofollow"`·`target` 은 확장이 고정(AC-371) | 반증 실패 — 결함 없음 |
| 2 | 링크 스킴 | `javascript:`·`data:`·`vbscript:`·`//host`·역슬래시·제어 문자 링크가 저장되거나, 스킴 없는 주소가 서버가 거부하는 모양으로 저장된다 | 서버 `WikiLinkPolicy`(http·https·mailto·`/` 상대 경로만, `\`·제어·공백 문자 거부, 2,048 코드 포인트 — `WikiLinkPolicyTest`), 웹 `url-policy`(같은 벡터 — 공유 픽스처). phase A 의 `www.` 규칙(TipTap Link `isAllowedUri` 가 스킴 없는 호스트를 `https://…` 로 판정 — `wiki-schema.ts`)을 다시 확인: autolink·linkOnPaste 는 linkify 의 `href`(기본 프로토콜을 붙인 값)를 저장한다 — 단위 `wiki-paste.test.ts`("a typed or pasted www. address becomes an https link") 와 **E2E-15 가 실제 브라우저에서 `www.example.com/docs` 를 입력 → 링크 `href` = `https://www.example.com/docs` → 저장 200 → 저장된 정규형 문서의 href 가 같은 값**(서버 `WikiLinkPolicy` 가 받았다). 붙여넣은 HTML 의 `<a href="www.…">` 는 `normalisedSlice` 가 버린다(단위 테스트). 손으로 쓴 요청이 맨 `www.…` 를 보내면 서버가 400(실패하면 닫힘). 붙여넣기·autolink 의 `javascript:`·`data:` 는 링크가 되지 않는다(phase A I4 테스트) | 반증 실패 — 결함 없음. 공유 픽스처 추가 불필요 |
| 3 | 붙여넣은 HTML | Office/웹 HTML 의 `style`·`class`·이벤트 속성·알 수 없는 태그가 문서에 남는다 | `cleanPastedHtml`(주석·`<style>`·Office 네임스페이스·`class`·`style` 제거) → 스키마 파싱(허용 속성만, 범위 안) — `clean-html.test.ts`·`pasted-attributes.test.ts`·`wiki-paste.test.ts`(AC-372). E2E-15 가 합성 paste 이벤트(실제 Excel 형식 픽스처의 text/html + TSV)로 병합 셀 표를 만들고 저장 → 서버가 거부 없이 정규형으로 받았다 | 반증 실패 — 결함 없음 |
| 4 | 파일 참조 | 다른 워크스페이스·지운·없는 파일, 또는 임의 경로를 이미지 `src`·링크로 넣는다 | 이미지 `src` 는 `/api/v1/wiki/files/{uuid}/preview` 한 모양만, 파일 링크는 `…/download`(서버 `checkImageSrc`·`checkHref`). 다른 워크스페이스·없는 파일 참조 → 422 `WIKI_FILE_REFERENCE_INVALID`, 409 가 422 보다 먼저(`WikiContentIntegrationTest` — AC-364) | 반증 실패 — 결함 없음 |
| 5 | 권한 | 비구성원이 ID 로 페이지·트리·휴지통·파일을 읽는다, MEMBER 가 영구 삭제한다 | `WikiPageAccessIntegrationTest`·`WikiTrashAccessIntegrationTest`(AC-356·AC-361 — 무작위 UUID 와 같은 404 본문, MEMBER 영구 삭제 403·ADMIN 204, 가드 깨뜨려 보기는 W5 기록), `WikiFileApiIntegrationTest`(파일 바이트도 권한 검사). **E2E-15**: 비구성원이 페이지 주소를 열면 "찾을 수 없거나 권한 없음" 화면(API 404), 제목이 화면에 없다 | 반증 실패 — 결함 없음 |
| 6 | 업로드 | multipart `_csrf` 필드로 CSRF 우회, 형식 위조(`.png` 이름의 HTML/SVG/PDF), 경로 탐색 파일명, 크기·개수 경계, 미리보기로 스크립트 실행 | `WikiFileUploadHttpIntegrationTest`(CSRF 헤더 전용·20 MB 정확히 허용·+1 바이트 413·바이트 판별 415·`../`·RTLO 정규화 — AC-365), `WikiFileLimitIntegrationTest`(101번째 422, 99 에서 경쟁), 미리보기 `X-Content-Type-Options: nosniff`·`Content-Security-Policy: sandbox; default-src 'none'`·내려받기 `Content-Disposition: attachment`(`WikiFileApiIntegrationTest:90·248-249`). **E2E-15**: 도구 모음 단추로 올린 PDF 의 링크가 200·`Content-Disposition: attachment;`·올린 바이트 그대로 | 반증 실패 — 결함 없음 |
| 7 | 고아 정리 | 위키 파일 blob 을 고아로 보고 지우거나, 지운 행의 blob 이 남는다 | `AttachmentOrphanCleanupIntegrationTest`·`OrphanFileCleanupServiceTest`(`ActiveStorageKeys.hasAnyRow()` 가 `wiki_files` 를 센다 — AC-366), `WikiFilePurgeIntegrationTest`(행 삭제 뒤 커밋 후 blob 삭제, 롤백이면 둘 다 남음 — AC-367) | 반증 실패 — 결함 없음 |
| 8 | Markdown 이 만든 HTML | Markdown 원문의 HTML 블록·링크가 스키마를 우회한다, 거대한 입력이 탭을 멈춘다 | marked 의 출력은 같은 스키마 파싱으로만 문서가 된다(innerHTML 없음 — 걸림 테스트), 허용되지 않은 링크·이미지는 버리고 알린다(AC-374), 태그 500 개 한도는 marked 토큰으로 센다(phase A F1 — 펜스 어긋남 우회 닫힘), 중첩 32 단계 초과는 tooDeep(F5). 알려진 남은 것: marked 의 인라인 구분자 이차 시간(ADR-013 §3.10a ② — 입력한 사용자 자신의 탭만, 서버 영향 없음) | 반증 실패 — 보안 결함 없음(가용성 메모는 ADR 에 기록) |

## W14-3. 결함 표

| ID | 심각도 | 판정 | 위치 | 재현·증거 | 권고 | 소유 |
|---|---|---|---|---|---|---|
| — | — | — | — | 위키 영역에서 새 CRITICAL·HIGH·MEDIUM·LOW 결함 없음 | — | — |

**위키의 열린 CRITICAL/HIGH 0**(AC-376). E2E 가 찾은 두 결함은 보안이 아니라 접근성(axe serious)이며 이 작업에서 고쳤다: ① 부모 트리 항목의 `label-content-name-mismatch`(treeitem 이 자식 제목까지 보이는 글자로 품음 → treeitem 을 행으로 옮김, `WikiTree.tsx`) ② 영어 휴지통 "Delete permanently" 단추 이름 불일치(`en/wiki.json` `trash.purgeFor`). 둘 다 테스트(`WikiTree.test.tsx` 구조 단언, `wiki-labels.test.ts`)가 옛 코드에서 빨강이다.

## W14-4. 의존성 (2026-12-05 실행)

- `cd apps/web && npm audit --omit=dev` — exit 1, **1 high**: `react-router` 8.0.0–8.5.0(설치 8.5.0, 운영 의존성), 수정 8.5.3(`npm audit fix --force` — 고정 버전 밖이라 사용자 승인 필요, CLAUDE.md §1). 이 잠금 파일의 8.5.0 은 위키 이전(`4d4bd99` W1 시점)과 같다 — 위키가 들인 것이 아니라 새로 공개된 권고다(W10 때 0).
  - **GHSA-2rq8-3rm6-2w8f**(SSR 문서 렌더링 중 route-manifest 경로 확장 DoS): **해당 없음**. TaskFlow 웹은 `createBrowserRouter` + `RouterProvider`(`src/app/router/router.ts`·`src/main.tsx`)의 순수 SPA 이고 서버 렌더링이 없다 — nginx 가 정적 파일을 주고 API 는 Spring 이다. 취약 경로(React Router 서버의 SSR 문서 요청)가 존재하지 않는다.
  - **GHSA-qhgm-jj2j-75wj**(내장 turbo-stream 역직렬화기의 프로토타입 오염): **해당 없음(실질)**. turbo-stream 은 프레임워크 모드의 single-fetch(`.data` 응답)·SSR 수화 스트림을 풀 때 쓰인다. 이 앱에는 loader·action·`HydratedRouter`·서버 스트림이 없고(`src` 에 `loader:`·`useLoaderData`·`hydrateRoot`·`createStaticHandler` 0건 — grep), React Router 가 공격자가 만든 turbo-stream 을 받을 경로가 없다. 코드는 번들에 있을 수 있으나 도달하지 않는다(PLAUSIBLE-unreachable).
  - **권고**: 실제 위험은 낮지만 HIGH 표시가 감사 게이트에 남으므로, 다음 의존성 창에서 `react-router` 8.5.0 → **8.5.3**(같은 마이너의 패치) 고정 변경을 사용자에게 제안한다. 이 작업은 버전을 바꾸지 않았다.
  - **조치됨(2026-12-06 — `T-20261206-081309-9b5d`, 사용자 승인)**: `apps/web/package.json` 의 `react-router` 를 **8.5.3** 으로 고정(`npm install --save-exact react-router@8.5.3` — D-002 표). 8.5.3 은 MIT, 의존성·peer 가 8.5.0 과 같아 lock 변경은 `node_modules/react-router` 한 항목(버전·resolved·integrity)과 루트 의존성 줄뿐이다. 그 뒤 `npm ls react-router` → 8.5.3 하나, `cd apps/web && npm audit --omit=dev` → **found 0 vulnerabilities**(exit 0) — **GHSA-2rq8-3rm6-2w8f·GHSA-qhgm-jj2j-75wj 둘 다 해소**. 같은 명령을 옛 lock(`263fb78`)에 돌리면 두 권고가 그대로 나온다(exit 1, 1 high — 대조 확인). 전체 `npm audit` 은 **8 vulnerabilities (7 moderate, 1 critical)** 로 high 가 빠졌고, 남은 critical `cross-spawn`·moderate `minimatch` 사슬은 아래와 같이 dev 전용(이번에 손대지 않음 — dev `npm audit fix` 는 승인 범위 밖).
- 전체 `npm audit`(개발 포함, 정보) — exit 1, **9 vulnerabilities (7 moderate, 1 high, 1 critical)**: high 는 위 react-router. **critical `cross-spawn` 7.0.0–7.1.0**(설치 7.0.6, `dev`) — 개발 도구 사슬 안의 것으로 운영 번들에 없다; `npm audit fix` 로 고칠 수 있다(잠금 파일 변경 — 이 작업 범위 밖). **moderate 7** — `minimatch`(설치 10.2.6, `dev`) ← `@typescript-eslint/typescript-estree` 사슬(린트 도구, P8-16 과 같은 계열). 세 패키지의 잠금 버전은 위키 이전(`4d4bd99`)과 같다 — **모두 위키 작업 이전부터 있던 것**이고, critical 은 그 뒤 공개된 권고다.
- Java: 이번에는 OSV 조회를 하지 않았다(위키는 새 Java 의존성을 들이지 않았다 — 좌표 변경 0 은 확인하지 않음, UNVERIFIED).

## W14-5. 작성·실행한 테스트

- `apps/web/e2e/e2e-15-wiki.spec.ts`(새로 — ko·en 각 2 테스트): 비구성원 404 화면, 업로드 링크 200·`attachment`·바이트 동일, www. 링크 저장 왕복, 붙여넣은 Excel HTML 저장, axe(트리·보기·편집기·휴지통) serious/critical 0.
- 가드 깨뜨려 보기: 두 접근성 수정의 테스트는 옛 코드에서 실패함을 확인했다(트리 구조 단언은 옛 `li` 구조에서 그룹을 찾아 실패, 레이블 테스트는 옛 문구 "Delete '…' permanently" 에서 실패).
- 새 백엔드 보안 테스트는 쓰지 않았다 — 위 8 영역 모두 기존 위키 통합 테스트가 부정 경로를 덮고 있다.

## W14-6. 검증하지 못한 범위·남은 위험

- 실제 Excel(Windows·macOS)·Google Sheets·LibreOffice·Firefox/Safari 클립보드(사람의 확인 항목 — implementation-plan §5H W14).
- 트리의 새 페이지·이름 바꾸기 입력 상태(treeitem 안의 입력·단추)는 axe 로 재지 않았다 — 입력 중에만 보이는 상태라 `label-content-name-mismatch`·`nested-interactive` 가 걸릴 수 있다(접근성, 보안 아님 — 후속 후보).
- ~~react-router 8.5.3 고정 변경(사용자 결정)~~ → 2026-12-06 조치됨(W14-4 "조치됨" — `npm audit --omit=dev` 0), dev 의존성 `npm audit fix`(사용자 결정 — 아직 열림).
- Java 의존성 OSV 재조회(UNVERIFIED).

---

# Phase 9 (WBS-14) — WBS 계층 경로 보안 검토 (반증형)

> 작성: developer (WBS-14 part A1, 작업 T-20261208-090148-0016) · 2026-12-08 · 방식: `.claude/skills/taskflow-security-review` — 가설을 세우고 코드 읽기·기존 테스트·새 부정 테스트로 반증한다.
> 근거 결정: D-010(404), D-013a(역할), D-019(같은 프로젝트 복합 FK), D-031·D-093(레이트 리밋), D-042(READ COMMITTED), D-069 P5-S-02·D-071(남의 행 잠금 오라클), D-086(쿼리 스칼라 엄격), D-128~D-133, ADR-014, ADR-011 §3.4.
> 대상: 기준 `cc5fe07`(WBS-13) + 이 작업의 새 보안 테스트 3 클래스. **서버 프로덕션 코드는 바꾸지 않았다** — 가설 5 의 판정으로 `moveTask` 레이트 리밋을 넣지 않았다(아래 WBS14-2 #5). 웹 코드는 이 부분의 범위 밖(part A2).

## WBS14-1. 범위

| 오퍼레이션 (WBS 카드) | 리소스 → 소속 | 필요한 역할 (계약) |
|---|---|---|
| `moveTask` POST `/tasks/{taskId}/move` (WBS-05) — `parentTaskId`·`afterTaskId` | Task → 프로젝트 | MEMBER 이상 (VIEWER 403, 비구성원 404) |
| `getTaskTree` GET `/projects/{projectId}/task-tree` (WBS-08) | 프로젝트 | VIEWER 이상 (보관된 프로젝트도 읽기) |
| `createTask`·`updateTask` 의 다단계 `parentTaskId` (WBS-04) | Task → 프로젝트 | MEMBER 이상 |
| `rootTaskId`·`leafOnly` — `listTasks`·`getBoard`·`getTimeline`·`getTaskTree` (WBS-08) | 프로젝트 | VIEWER 이상 |
| `archiveTask`·`restoreTask` 의 5단계 연쇄 (WBS-03) | Task → 프로젝트 | MEMBER 이상 |
| 요약 집계·`SCHEDULE_DERIVED` — `updateTask`·`changeTaskSchedule` (WBS-06) | Task → 프로젝트 | MEMBER 이상 |
| `addTaskDependency` 의 조상·자손 순환 (WBS-03) | Task → 프로젝트 | MEMBER 이상 |
| 마일스톤 Task 연결 POST `/milestones/{milestoneId}/tasks` 의 새 잠금 순서 (WBS-03 — 깊이, `id` 순) | 마일스톤 → 프로젝트 | 계약 그대로 (바뀌지 않음) |

## WBS14-2. 가설별 증거·판정

| # | 영역 | 반증 가설 | 증거 (읽은 것·실행한 것) | 판정 |
|---|---|---|---|---|
| 1 | 남의 ID 존재·잠금 대기 오라클 (`parentTaskId`·`afterTaskId`·`rootTaskId`) | 다른 워크스페이스·같은 워크스페이스 다른 프로젝트·없는 ID 의 답(상태·코드·본문)이 다르거나, 접근 판정 전에 남의 행 잠금을 잡거나 기다린다 | **순서(코드)**: 이동·부모 변경은 `lockForShapeChange`(`TaskService.java:698`) — 역할 403 → `idsInProject`(`JdbcTaskRepository.java:78` — `SELECT id FROM tasks WHERE project_id = :p AND id IN (:ids)`, 잠그지 않는 한 문장, `TaskService.java:703`) → 보관·version 사전 판정 → 그다음에야 자기 프로젝트 행 `FOR UPDATE`(`:715`). 생성은 자기 프로젝트 공유 잠금(`requireWritable`) 뒤 `requireInProject`(`:231` — 같은 `idsInProject`)를 사슬 잠금(`lockChain`)보다 먼저. 잠그는 행은 모두 자기 프로젝트의 것이다. `afterTaskId` 는 잠금 뒤에도 `findById(...).filter(프로젝트)`(`:458`)로 다시 거른다. 읽기 `rootTaskId` 는 그 프로젝트 골격의 하위 트리 집합으로만 푼다(`TaskViewAssembler.java:473` — 남의 행을 읽지도 잠그지도 않음), 읽기 서비스는 `@Transactional(readOnly = true)`(`TaskQueryService.java:100`). **기존 테스트**: `HierarchyAccessMatrixSecurityTest#foreignParentAndAfterTaskIdsLookLikeRandomIds`·`#foreignRootTaskIdsLookLikeRandomIdsInEveryView`, `TaskMoveIntegrationTest#rejectedMovesChangeNothing`, `TaskHierarchyConcurrencyIntegrationTest#aForeignParentIsRejectedLikeARandomIdWithoutWaitingForItsRowLock` — 이것은 **같은 워크스페이스 다른 프로젝트의 Task 행만** 쥐고 **쓰기만** 본다(빈칸). **새 테스트** `ForeignHierarchyIdLockSecurityTest`: 다른 워크스페이스·같은 워크스페이스 다른 프로젝트 Task 마다 **그 Task 행과 그 프로젝트 행**을 다른 연결이 `FOR UPDATE` 로 쥔 채 — 쓰기 4(생성·부모 변경·이동 `parentTaskId`·이동 `afterTaskId`)는 곧바로(잠금 대기 0 — 요청이 도는 동안 200 ms 마다 잠금 대기를 표본으로 잰다(`LockWaits.maxUntilDone` — 표본 사이 간격이 InnoDB 캐시의 100 ms 최소 유휴 시간보다 길다), 완료 한도 15 초, 클래스 시작에 `@@innodb_lock_wait_timeout` > 15 초를 단언 — 짧으면 남의 잠금을 기다린 요청이 한도 안에 1205 로 끝나 "곧바로 끝났다"처럼 보인다(WBS-14 리뷰 R1 → WBS-15)) 무작위 UUID 와 같은 422 `INVALID_PARENT_TASK` 본문, 읽기 4(`getTaskTree`·`listTasks`·`getBoard`·`getTimeline` 의 `rootTaskId`)는 곧바로 무작위 UUID 와 같은 200 본문(빈 결과), 어느 본문에도 남의 제목 없음, 변화 없음 | 반증 실패 — 결함 없음 (가드 깨뜨려 보기 GB1·GB2·GB3 — WBS14-5) |
| 2 | IDOR·역할 | VIEWER 가 이동·쓰기를 한다, 비구성원이 이동·트리로 존재를 안다, 목록·트리·보드·타임라인(`rootTaskId` 포함)이 접근 불가 프로젝트의 Task 를 담는다 | `HierarchyAccessMatrixSecurityTest#moveTaskCells`(ANON 401 · OTHER·NONMEM 404 = 무작위 UUID 본문 · VIEWER·참여 VIEWER 403 · MEMBER·MANAGER·WS-ADMIN·WS-OWNER 200, 거부 뒤 부모·version·활동 그대로), `#getTaskTreeCells`, `#anArchivedProjectRejectsMovesWithProjectArchived`. **새 테스트** `HierarchyInputSecurityTest#viewersAndNonMembersCannotTellForeignReferenceIdsFromRandomOnes`: VIEWER 는 `moveTask`(`parentTaskId`·`afterTaskId`)·`updateTask`·`createTask` 의 참조가 다른 워크스페이스·다른 프로젝트·무작위·이 프로젝트 Task 어느 것이든 **같은 403**(역할이 소속 사전 판정과 배타 잠금보다 먼저 — VIEWER 는 프로젝트 행 배타 잠금을 잡지 못한다), 비구성원은 같은 404(Task 경로·프로젝트 경로·`getTaskTree?rootTaskId`). 읽기 범위: 행은 `summariesByIds(projectId, …)`·골격(`projectId`)에서만 — 다른 프로젝트 행이 섞일 문장이 없다 | 반증 실패 — 결함 없음 (GB4) |
| 3 | 순환·깊이 경쟁 | 동시 모양 변경 둘이 서로를 보지 못해 고리나 6단계가 커밋된다 | 기존: `TaskHierarchyConcurrencyIntegrationTest` — 순환 50회·최대 깊이 50회(**둘 다 `updateTask.parentTaskId` 경로**)·WBS-03 c2 N1 의 결정적 세 요청, `TaskLockOrderIntegrationTest#archiveCascadeLeafScheduleChangeAndMilestoneLinkOnAMovedDeepTreeNeverDeadlockInFiftyRounds`(보관 연쇄 ∥ 잎 일정 ∥ 마일스톤 연결 ∥ `moveTask` — 1213·5xx 0, 순환·깊이는 단언하지 않음), `TaskAccessSecurityTest#swappingTwoTasksParentsConcurrentlyNeverAnswers500`, `migration/ParentFkConcurrencyTest`. 실제로 성질을 증명한다: 매회 200 하나·422 하나, 끝에 네 Task 사슬이 뿌리에서 끝나고 깊이 ≤ 4, 프로젝트 최대 깊이 ≤ 4. **빈칸**: `moveTask` 진입점(트리 규칙 사이에 `afterTaskId` 판정을 끼우는 다른 경로)으로의 순환·깊이 경쟁. **새 테스트** `HierarchyMoveRaceSecurityTest`: 순환 50회(짝수 회 이동 ∥ 이동, 홀수 회 이동 ∥ 부모 변경 — 분포 `{이동 a→b=25, 섞임 c→d=25}`: `moveTask` 가 이긴 쪽·진 쪽 모두로 돈다), 최대 깊이 50회(생성 ∥ 이동 — `{생성 성공=25, 이동 성공=25}`). 둘 다 `projects` 행 `FOR UPDATE`(`TaskService.java:715`)로 직렬화된다 | 반증 실패 — 결함 없음 (GB8) |
| 4 | 연쇄 크기 (한도 안의 DoS) | 한도 안에서 요청 하나가 서버에 묶이지 않은 일을 시킨다 | 한도: 깊이 5(단계별 문장 ≤ 4, `requireCascadeDepth`), 자식 200(보관 포함), 보관되지 않은 자손 1,999(생성·부모 변경·다른 뿌리로의 이동). 깊이 판정은 들어갈 수 있는 높이 + 1 단계까지만 내려가고(`subtreeHeight` 상한), 의존성 규칙은 간선 끝점만 올라간다(`withinSubtree`). 보관·복원은 단계마다 묶음 한 문장(`TaskSubtreeCascadeIntegrationTest#archiveAndRestoreWalkAMovedFiveLevelTreeOneBatchPerLevelAndStopAtASelfArchivedNode`). 응답은 2,000 상한(`truncated`). **측정(testing-strategy §12 "WBS-13 실행 결과")**: 2,000 노드 하위 트리 보관 최대 121.2 ms · 복원 최대 147.3 ms(목표 < 3 s), 5단계 2,000 트리·보드·타임라인 p95 ≤ 58.7 ms, 최상위 18,000 묶음(17,999 행 다시 매기기) p95 37.3 ms. **그러나** 복원은 자손 한도를 보지 않는다(부드러운 한도 — README §4.1 한도 표, ADR-014 L81). 보관 → 빈자리 채우기 → 복원을 되풀이하면 보관된 하위 트리가 쌓였다가 한꺼번에 돌아와 보관되지 않은 자손이 1,999 를 계속 넘을 수 있다 — 남는 상한은 자식 200 × 깊이 5 와 생성 한도(사용자당 60회/분)뿐. 그 하위 트리의 보관·복원은 요청 하나가 O(N) 행을 잠그고 쓰며, 보관·복원은 세는 쓰기가 아니다 | **WBS14-S-01** (LOW · PLAUSIBLE — 코드·문서로 추론, 2,000 넘는 규모는 재지 않음) |
| 5 | `moveTask` 쓰기 레이트 리밋 (P8-T02, D-031) | 비슷한 Task 쓰기는 세는데 `moveTask` 만 빠졌다 | 쓰기 한도 키는 넷뿐 — `comment-create`·`attachment-upload`·`task-create`·`project-create`(`RateLimitKey`, `RateLimitRules.java:58`), 네 키 모두 `acquireForWrite` 로 판정 순서 마지막에 센다(`TaskService` 생성·`CommentService`·`ProjectService`·`TaskAttachments`). D-093 사용자 결정 ①: "Task 수정 등 다른 쓰기는 제한하지 않는다(보드 끌기처럼 정상 사용에서도 잦다)". 그래서 `updateTask`(부모 변경 포함 — `moveTask` 와 같은 모양 변경·같은 `projects` 배타 잠금)·`changeTaskStatus`·`changeTaskSchedule`·`archiveTask`·`restoreTask`·`addTaskDependency`(역시 `projects` 배타 잠금 — D-022) 모두 세지 않는다. `moveTask` 가 빠진 것은 이 정책과 같다 — 카드 기준의 "비슷한 쓰기는 세는데 빠짐"이 아니다. 넣으려면 새 키·한도 값·계약 429·E2E 런처 상향이 필요하다(정책 선택) → 코드 변경 없음, 사용자 질문 → 사용자 결정(2026-12-08): D-093 ① 그대로(D-134). 남는 가용성 메모는 WBS14-S-02 | 반증 — 정책상 빈칸 아님(코드 그대로). **WBS14-S-02** (LOW · PLAUSIBLE) |
| 6 | 엄격한 쿼리 불리언·입력 검증 | `leafOnly`·`rootTaskId` 의 이상한 값, 반복, 알 수 없는 본문 필드, 형제가 아닌 `afterTaskId`, 거대·괴상한 값이 500·내부 정보·접근 오라클을 낸다 | 기존: `TaskTreeIntegrationTest#leafOnlyKeepsTasksWithoutActiveChildrenAndQueryValuesAreStrict`(트리 `TRUE`·`yes`·`1`·빈 값, 다른 셋 `on`·`x`), `TaskMoveIntegrationTest#rejectedMovesChangeNothing`(자기 자신·다른 부모의 자식·남의 `afterTaskId` 422@`afterTaskId`, 빠진 속성 `REQUIRED`), 전역 `StrictJsonDuplicateKeySecurityTest`·`JsonBodyReadLimitsHttpSecurityTest`·`QueryScalarStrictnessSecurityTest`. **새 테스트** `HierarchyInputSecurityTest`: ① `leafOnly` 12값(`TRUE`·`True`·`1`·`0`·`yes`·`on`·빈 값·앞뒤 공백·`tru`·`false1`·`null`) + `rootTaskId` 11값(`x`·빈 값·중괄호·대시 없음·꼬리 공백·`urn:uuid:`·37자·Base64·`1-2-3-4-5`·4,000자·반복) × 네 읽기 × 세 프로젝트(읽을 수 있음·비구성원·없음) = 276 요청 모두 400 `VALIDATION_FAILED`(`INVALID_FORMAT`, 위치 그 파라미터 하나)이고 **세 프로젝트가 같은 본문**(쿼리 판정이 접근보다 먼저) ② 같은 `leafOnly` 두 번은 첫 값(README §4 — 같은 `rootTaskId` 두 번은 400 `INVALID_FORMAT`; WBS-15 에서 §2.2 → §4 로 바로잡음) ③ `moveTask` 본문 43가지(알 수 없는·서버 소유 필드 8 `UNKNOWN_FIELD`, `version` null `REQUIRED`·−1 `OUT_OF_RANGE`·형 다름 7 `INVALID_FORMAT`·int64 넘침 2, `parentTaskId`·`afterTaskId` 형식 9 × 2 `INVALID_FORMAT`, 깨진 본문 6) — 모두 400, 없는 Task 경로와 있는 Task 경로가 같은 본문(본문 판정이 Task 조회보다 먼저), 내부 정보 없음, Task 그대로 | 반증 실패 — 결함 없음 (GB5·GB6·GB7). 관찰 O-1 |
| 7 | 민감 정보 | 접근 불가 Task 의 제목이 오류 상세나 트리의 `ancestors`·`matched=false` 노드로 샌다 | `TaskErrors` 의 `detail` 은 모두 고정 문장(요청 값·제목 없음), 트리의 맥락 노드는 그 프로젝트 골격의 부모 사슬(`TaskViewAssembler#tree`)이고 `Task.ancestors` 는 같은 프로젝트 FK 사슬(D-019). 새 테스트 셋이 모든 거부 본문과 `rootTaskId` 응답에서 남의 제목(`secret-…`·`외부 Task`) 없음과 `assertNoInternals`(예외·SQL·스택·패키지 이름 없음)를 단언 | 반증 실패 — 결함 없음 |
| 8 | 나머지 범위 — 보관·복원 연쇄, 집계·`SCHEDULE_DERIVED`, 조상·자손 의존성, 마일스톤 연결 | 연쇄가 다른 프로젝트로 넘어간다, `SCHEDULE_DERIVED` 가 볼 수 없는 정보를 드러낸다, 의존성 조상 판정이 남의 사슬을 읽는다, 새 잠금 순서의 연결이 남의 행을 잠근다 | 연쇄의 단계 잠금은 `lockChildLevel(projectId, …)` — 프로젝트 범위, 보관된 부모 아래 복원 409(`TaskSubtreeCascadeIntegrationTest#archivingAMiddleLevelCascadesOnlyDownwardAndADeepTaskUnderAnArchivedParentCannotBeRestoredAlone`), VIEWER 403 은 `TaskAccessSecurityTest` 행렬. `SCHEDULE_DERIVED` 는 "보관되지 않은 자식이 있다"만 알리는데 그것은 그 Task 를 읽을 수 있는 MEMBER 가 이미 아는 값이고 VIEWER 는 403 이 먼저(`TaskRollupIntegrationTest`·`TaskRollupInvariantTest`·`TaskScheduleChangeIntegrationTest`). 의존성: 남의 선행 Task 는 없는 ID 와 같은 422 `TASK_NOT_IN_PROJECT`(기존 AC-108), 조상 판정은 `ancestorIds(projectId, …)`(`TaskDependencyIntegrationTest#anEdgeBetweenATaskAndItsAncestorOrDescendantIsACycleInEitherDirection`), 잠금은 자기 프로젝트 행뿐. 마일스톤 연결: `lockForLinking`(`TaskMilestoneLinks.java:69`)이 `idsInProject` 사전 판정 뒤에야 `lockByDepth`, 교착 없음(`TaskLockOrderIntegrationTest` 318–479, `MilestoneLinkConcurrencyIntegrationTest`) | 반증 실패 — 결함 없음 |

## WBS14-3. 결함 표

| ID | 심각도 | 판정 | 위치 | 재현·증거 | 권고 | 소유 |
|---|---|---|---|---|---|---|
| WBS14-S-01 | LOW | PLAUSIBLE | `TaskService#restore`(복원은 자손 한도를 보지 않음 — README §4.1 한도 표 "부드러운 한도", ADR-014 L81) · `TaskService.java:952` 연쇄 | 뿌리 R 아래 활성 1,999 → 자식 하위 트리 S₁ 보관(스스로) → 같은 수만큼 새로 만들기 → S₂ 보관 → 채우기 … → S₁..Sₙ 복원 = 활성 1,999 + ΣSᵢ. 되풀이로 한 뿌리의 활성 하위 트리가 묶이지 않고 커지고(상한은 자식 200 × 깊이 5·생성 60회/분/사용자), 그 뿌리의 보관·복원 한 요청이 O(N) 행을 잠그고 쓴다(프로젝트 공유 잠금 + N 행 잠금, 레이트 리밋 없음). 2,000 노드 = 0.12~0.15 s(측정), 그 위는 재지 않음. 영향: 그 프로젝트 안의 지연·잠금 경합, 데이터 무결성은 그대로, 구성원(MEMBER 이상)만 가능 | 선택지였던 것: (a) 그대로 두고 릴리스 한계에 적는다 (b) 복원도 자손 한도로 422 `LIMIT_EXCEEDED`(D-128·AC 변경) (c) 보관·복원을 세는 쓰기에 넣는다. **사용자 결정(2026-12-08): (a) 그대로 — 문서화한 릴리스 한계(LOW), 코드 변경 없음(D-134)** | ✅ 결정됨 — 사용자 |
| WBS14-S-02 | LOW | PLAUSIBLE | `TaskService#move`(`:416`) — `projects` 행 `FOR UPDATE`(`:715`), 다시 매기기(`:475` — 최상위 묶음은 상한 없음, D-130) | 레이트 리밋 없는 `moveTask` 를 한 구성원이 되풀이하면 요청마다 프로젝트의 다른 모든 Task 쓰기가 그 배타 잠금 뒤에 줄을 선다. 같은 틈으로 약 16번 옮기면 간격 65,536 이 다 써져 형제 묶음 전체를 다시 매긴다(최상위 18,000 묶음(17,999 행 다시 매기기) p95 37.3 ms — 측정). 같은 성격의 길이 이미 있다 — `updateTask.parentTaskId`(같은 모양 변경), `addTaskDependency`·`removeTaskDependency`(같은 배타 잠금 — D-022·D-066·D-069 P5-S-01), 모두 D-093 에 따라 세지 않는다. 영향: 그 프로젝트 쓰기의 지연(큐 — 중단 아님), 재지 않음 | 선택지였던 것(D-093 범위 변경): 넣는다면 새 키(예: `task-move:user` 또는 모양 변경·의존성을 함께 세는 한 키)와 한도 값, 계약 `moveTask`·`updateTask` 429, E2E 런처 상향. 그대로 두면 릴리스 한계에 적는다. **사용자 결정(2026-12-08): D-093 ① 그대로("Task 수정 등 다른 쓰기는 제한하지 않는다") — 새 한도 없음, 코드·계약 변경 없음(D-134)** | ✅ 결정됨 — 사용자 |

**WBS 계층 경로의 열린 CRITICAL/HIGH/MEDIUM 0.** 프로덕션 코드 변경 없음. LOW 둘은 사용자가 2026-12-08 에 둘 다 그대로 두기로 결정했다(D-134 — 열린 결정 없음).

### 관찰 (결함 아님)

- **O-1**: `moveTask` 의 `version` 이 int64 를 넘으면(`9223372036854775808`) 위치 없는 400 `MALFORMED_REQUEST` 다 — 파서가 본문을 읽는 단계의 공통 처리(`RequestErrors` 기본 분기)이고 `Phase5InputSecurityTest`(L324, 마일스톤 수정의 같은 넘침 — 400 만 단언)와 같다. WBS 가 들인 것이 아니다. 500·내부 정보 없음.
- **O-2**: 남의 `parentTaskId` 를 막는 422 는 소속 사전 판정(`idsInProject`) 하나가 만든다. 그 판정을 빼면(GB2) 부모 변경·이동이 트리 규칙을 지나 UPDATE 에서 같은 프로젝트 복합 FK(D-019)에 걸리고, 그 위반이 매핑되지 않아 **500** 이 된다(무작위 UUID 는 422 — 존재 오라클). FK 는 무결성을 지키지만 오라클은 막지 못한다 — 이제 `ForeignHierarchyIdLockSecurityTest` 가 이 판정을 고정한다.
- **O-3**: 읽기 경로(`@Transactional(readOnly = true)`)에 잠금 읽기를 넣으면(GB3) MariaDB 가 그 문장을 거부해 500 이다 — 읽기가 남의 행 잠금을 기다리게 바뀔 수 없다는 구조적 보장. 그 대신 그런 회귀는 500 으로 드러난다(같은 테스트가 빨강).

## WBS14-4. 의존성 (2026-12-08 실행)

- `cd apps/web && npm audit --omit=dev --audit-level=high` — exit 0, 출력 그대로: `found 0 vulnerabilities`.
- **다시 실행 (part B2, 2026-12-08)**: `cd apps/web && npm audit --omit=dev` — exit 0, 출력 그대로: `found 0 vulnerabilities`(운영 의존성).
- **전체 트리 (개발 포함, part B2, 2026-12-08)**: `cd apps/web && npm audit` — exit 1, 출력 끝 줄 그대로: `8 vulnerabilities (7 moderate, 1 critical)`. high 0.
  - **critical `cross-spawn` 7.0.0 - 7.1.0**(설치 7.0.6 — GHSA-ghv9-86vm-4v8m·GHSA-m6qr-m48x-3xhh·GHSA-w3gc-668g-rf8f, 모두 Windows 의 배치 파일·인자 주입, `fix available via npm audit fix`): `npm ls cross-spawn` → `eslint@9.39.5` → `cross-spawn@7.0.6` 하나, lock 의 `dev: true`, `npm ls cross-spawn --omit=dev` → `(empty)`. `eslint` 는 `devDependencies` — **dev 전용**.
  - **moderate 7**: `minimatch` 7.0.0 - 11.0.7(설치 10.2.6 — `@typescript-eslint/typescript-estree` 아래, GHSA-g3hv-75wg-m249·GHSA-c859-jr93-m5j4) · 그것에 기대는 `@typescript-eslint/typescript-estree`·`@typescript-eslint/parser`·`@typescript-eslint/type-utils`·`@typescript-eslint/eslint-plugin`·`@typescript-eslint/utils`·`typescript-eslint`(모두 8.72.0, lock `dev: true`, `npm ls minimatch --omit=dev` → `(empty)` — 고치려면 `npm audit fix --force` 가 범위 밖 `typescript-eslint@8.75.0` 을 넣는다).
  - **판정**: 운영 번들 영향 없음 — dev 도구 사슬(린트). 잠금 파일은 WBS 동안 바뀌지 않았다(마지막 변경 `d6351d8` react-router — W14-4 의 critical·moderate 와 같은 버전). `npm audit fix`(또는 `--force`)는 사용자 결정(그때 열림 — 2026-12-08 승인, 아래 WBS-15) — 이 작업은 고치거나 올리지 않았다. 출력 원본: 팩토리 `runtime/reports/T-20261208-090148-0016/b2-npm-audit-full.txt`·`b2-npm-audit-omit-dev.txt`·`b2-npm-ls-cross-spawn.txt`.
- **고침 — 카드 WBS-15 part A (2026-12-08, 사용자 승인 — D-134 와 같은 날, `T-20261208-162758-33a6`)**: `cd apps/web && npm audit fix`(exit 1 — `cross-spawn` 7.0.6 → 7.1.2, lock 만, 남은 moderate 7) → `npm audit fix --force`(exit 0 — "Updating typescript-eslint to 8.75.0": `typescript-eslint`·`@typescript-eslint/*` 8.72.0 → 8.75.0, `minimatch` 10.2.6 → 11.0.11, 새 전이 의존성 `@isaacs/nonrecursive-glob-match` 1.1.0).
  - **전**: `npm audit` exit 1 — `8 vulnerabilities (7 moderate, 1 critical)`. **뒤**: `npm audit` exit 0 — `found 0 vulnerabilities`. `npm audit --omit=dev` 전·뒤 모두 exit 0 — `found 0 vulnerabilities`.
  - `package.json` 은 `devDependencies` 의 `typescript-eslint` 한 줄("8.72.0" → "8.75.0", 정확한 버전 고정 그대로). lock 의 바뀐 항목 17개 모두 `dev: true`, 루트 `dependencies` 같음 — 운영 의존성 그대로(`react-router` 8.5.3, `eslint` 9.39.5 그대로). 규칙·설정·코드 변경 없이 `npm run lint`·`typecheck`·`test`(1807)·`build` 모두 exit 0. 버전 정본은 D-002 프런트 표. 출력 원본: 팩토리 `runtime/reports/T-20261208-162758-33a6/artifacts/a-audit-*.txt`.
- WBS 범위(`d38fe89^..cc5fe07`)에서 `apps/api/build.gradle.kts`·`apps/web/package.json`·`apps/web/package-lock.json` 을 바꾼 커밋 0(`git log` — 새 의존성 없음, 요구사항 "No new npm or Gradle dependency" 와 같다).
- Java 의존성 취약점: **미검증** — 이 환경에 무료 로컬 점검 수단이 없다(W14-4 와 같음).

## WBS14-5. 작성·실행한 테스트

새 클래스 3·테스트 8 (`apps/api/src/test/java/com/taskflow/security/`):

| 클래스 | 테스트 | 가설 |
|---|---|---|
| `ForeignHierarchyIdLockSecurityTest` | `writesNamingAForeignParentOrAfterTaskAnswerAtOnceWhileItsTaskAndProjectRowsAreLocked` · `viewsFilteredByAForeignRootTaskIdAnswerAtOnceWhileItsTaskAndProjectRowsAreLocked` | 1·7 |
| `HierarchyInputSecurityTest` | `hierarchyQueryValuesAreStrictAndJudgedBeforeProjectAccess` · `aRepeatedLeafOnlyUsesTheFirstValue` · `oddMoveTaskBodiesAre400sBeforeTheTaskIsLookedUp` · `viewersAndNonMembersCannotTellForeignReferenceIdsFromRandomOnes` | 2·6·7 |
| `HierarchyMoveRaceSecurityTest` | `twoMovesThatWouldCloseACycleNeverBothCommitInFiftyRounds` · `creatingAChildAtMaxDepthWhileAMoveDeepensItsParentNeverExceedsFiveLevelsInFiftyRounds` | 3 |

**실행 (2026-12-08, worktree, Testcontainers)**: `./gradlew test --tests` 새 3 클래스 + `HierarchyAccessMatrixSecurityTest`·`ForeignStatusLockSecurityTest`·`TaskHierarchyConcurrencyIntegrationTest` — exit 0, 6 클래스 23 테스트 모두 통과(실패·오류·건너뜀 0). 첫 실행은 테스트 쪽 실수 둘(목록 응답 키 `items`, int64 넘침의 기대 위치 — O-1)로 6/8, 고친 뒤 녹색. 전체 `./gradlew test` 는 돌리지 않았다(게이트가 돈다 — 스위트 한도).

**가드 깨뜨려 보기 (D-030, 테스트 전략 §14.2)** — 세 차례, 차례마다 서로 다른 테스트를 겨눈 가드를 함께 부수고 그 두 클래스만 돌림. 끝난 뒤 네 프로덕션 파일(`TaskService.java`·`TaskRequests.java`·`QueryBooleanBindingAdvice.java`·`TaskViewAssembler.java`)을 `HEAD` 원본으로 되돌렸고 sha256 이 `HEAD` 블롭과 같음(`shasum -c` OK), `git diff` 0 줄:

| 부순 가드 | 빨강이 된 테스트 | 관찰 |
|---|---|---|
| GB1 생성의 `requireInProject` 제거 (`TaskService.java:231`) | `ForeignHierarchyIdLock…#writes…` | 생성이 남의 Task 행 잠금을 15 초 넘게 기다림(LOCK WAIT > 0) — `lockChain` 이 남의 ID 를 기본 키로 잠근다(D-069 P5-S-02 와 같은 오라클). 같은 테스트의 뒤 요청들의 "대기 0" 실패는 그 기다리는 생성 때문 |
| GB2 `lockForShapeChange` 의 `idsInProject` 사전 판정 끔 | `ForeignHierarchyIdLock…#writes…` | 부모 변경·이동의 남의 `parentTaskId` → 500(FK) vs 무작위 422 — O-2. `afterTaskId` 는 `requireAfterTask` 의 프로젝트 필터로 여전히 같은 422 |
| GB3 `TaskViewAssembler.scope` 에 `rootTaskId` 잠금 읽기 삽입 | `ForeignHierarchyIdLock…#views…` | 500 — O-3 |
| GB4 `requireRole` 을 사전 판정 뒤로 | `HierarchyInput…#viewersAndNonMembers…` | VIEWER 가 403 대신 422(참조 판정이 역할보다 먼저 — 21 실패) |
| GB5 `MoveTaskRequest.version` 의 `@Min(0)` 제거 | `HierarchyInput…#oddMoveTaskBodies…` | `version` −1 이 있는 Task 409·없는 Task 404 — 400 아님, 두 경로 본문이 다름 |
| GB6 쿼리 불리언 대소문자 무시 (`QueryBooleanBindingAdvice`) | `HierarchyInput…#hierarchyQueryValues…` | `leafOnly=TRUE` 가 읽을 수 있는 프로젝트 200·비구성원 404 — 400 이 아니고 프로젝트마다 다름 |
| GB7 반복 불리언의 마지막 값 | `HierarchyInput…#aRepeatedLeafOnly…` | `true&false` 가 필터 없음(두 Task) |
| GB8 `lockForShapeChange` 의 `projects` 행 `FOR UPDATE` 제거 (`:715`) | `HierarchyMoveRace…` 두 테스트 | 순환 0회차에 두 이동 모두 200(고리), 깊이 경쟁에서 6단계 생성(계약 검증기가 `depth` > 4 로 거부) |

**WBS-15 다시 확인 (WBS-14 리뷰 R1 — 2026-12-08, `T-20261208-162758-33a6`)**: `ForeignHierarchyIdLockSecurityTest`·`TaskHierarchyConcurrencyIntegrationTest` 의 대기 0 판정이 50 ms 루프 대신 `LockWaits.maxUntilDone`(조회 **전에** 200 ms 쉼 — 완료 한도 15 초)을 쓰고, 두 클래스 모두 시작에 `@@innodb_lock_wait_timeout` > 15 초를 단언한다(지금 MariaDB 기본 50 초, `src/main` 이 바꾸지 않음). GB1 을 다시 부숨 → `writes…` 빨강(소프트 실패 10 — 남의 Task 마다 생성은 "15초 안에 끝난다"·"잠금 대기 0" 둘 다, 뒤의 부모 변경·이동 ×2 는 15 초 안에 끝나고 잠금 대기 표본으로만 실패). 같은 부숨에서 옛 50 ms 루프도 같은 10 실패 — 조회마다 root 연결을 여는 시간이 실제 간격을 100 ms 캐시 유휴 시간보다 늘려 준 덕이다. R1 은 관찰된 놓침이 아니라 견고성 빈칸이었고, 이제 간격이 명시적이다. `TaskService.java` 는 sha256 으로 원복 확인(출력 원본: 팩토리 `runtime/reports/T-20261208-162758-33a6/artifacts/bb1-*.txt`).

## WBS14-6. 검증하지 못한 범위·남은 위험

- 2,000 노드를 넘는 하위 트리의 보관·복원 시간(WBS14-S-01 — 재지 않음, 2,000 노드 측정에서 선형 추정만).
- `moveTask` 를 되풀이할 때 같은 프로젝트의 다른 쓰기 지연(WBS14-S-02 — 재지 않음).
- 레이트 리밋의 다중 인스턴스 한계(ADR-005 — 그대로).
- 웹(트리그리드·간트·보드의 계층 화면)은 이 부분에서 보지 않았다 — part A2.
- Java 의존성 OSV 조회(미검증), 전체 백엔드·E2E 스위트(이 부분에서 돌리지 않음 — 게이트).

### 넘길 것

- ~~**사용자 결정 둘**: WBS14-S-02(`moveTask`·모양 변경 쓰기 레이트 리밋 — D-093 범위 변경 여부와 값), WBS14-S-01(복원의 부드러운 자손 한도를 유지할지 — 릴리스 한계 vs 422 vs 세는 쓰기).~~ → **결정됨(사용자, 2026-12-08 — D-134)**: S-01 그대로(문서화한 릴리스 한계, LOW), S-02 는 D-093 ① 그대로(새 한도 없음). 개발 전용 `npm audit` 도 같은 날 승인·고침(WBS14-4 — WBS-15 part A).
- part B(문서 마무리): 백엔드 테스트 수 +8(클래스 +3 — 이 작업의 새 보안 테스트), testing-strategy §6 의 보안 테스트 지도에 세 클래스. → part B2 에서 반영: 전체 `./gradlew test` 2785 / 300 클래스(실패·오류·건너뜀 0 — 2026-12-08), testing-strategy §6.9 "WBS 계층 경로" 행.
