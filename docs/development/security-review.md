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

테스트 하네스 메모(재사용 가치): `information_schema.INNODB_TRX` 는 InnoDB 캐시에서 나오며 **마지막 조회 뒤 100ms 가 지나야 다시 채워진다** — 25ms 간격으로 폴링하면 첫 조회 때의 상태가 계속 돌아와 잠금 대기를 영원히 못 본다(실측: 60초 동안 못 봄). 그래서 200ms 간격으로 폴링한다(`TaskAccessSecurityTest.awaitLockWaits`). 같은 방식의 기존 헬퍼 `migration/DepthGuardConcurrencyTest.awaitLockWait`(50ms 간격)는 첫 조회 때 이미 대기 중이어야만 동작한다 — 지금은 root 연결을 여는 시간 덕에 통과하지만 간헐 실패 위험이 있어 소유 작업자(database-engineer)가 간격을 100ms 넘게 늘리는 것을 권한다(보안 결함 아님).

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
| (하네스) | `INNODB_TRX` 100ms 캐시 때문에 50ms 폴링은 대기 진입을 놓칠 수 있음 → 공용 `support/LockWaits`(조회 간격 > 100ms)로 통합, `migration.DepthGuardConcurrencyTest` 도 사용 | 0~90ms 간격은 대기를 못 보고 120·200ms 는 첫 조회에서 봄(실측) |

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
