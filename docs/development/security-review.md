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
