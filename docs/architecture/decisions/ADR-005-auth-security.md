# ADR-005: 인증·인가와 세션 보안

| 항목 | 내용 |
|---|---|
| 날짜 | 2026-10-25 |
| 근거 결정 | D-012(인증·세션·CSRF·비밀번호·재설정·가입), **D-012a(CSRF 토큰은 헤더로만)**, D-013(권한 모델), D-010(404/403), D-031(레이트 리밋), D-033(로깅), D-036(환경 변수), D-038(D-012a 보강 — `csrf().spa()` 우회 실측·헤더 원문 비교 핸들러, prod 프로필 기동 검사), D-044(principal = 사용자 ID, 재설정 링크 fragment, 커밋 뒤 메일, BCrypt 트랜잭션 밖, `password-change:account`), D-047(레이트 리밋 키·한도, 보안 필터 체인 위치), D-048 A-03(로그아웃 공개 경로), D-049(E-2 자격 증명 입력 오류 400, `reset:account` 는 제출 이메일로), D-051(감사 이벤트 표 — 로그인 실패·로그아웃 기록 규칙). 오류 코드·HTTP 상태는 계약 `ErrorCode` 가 정본 |
| 관련 | ADR-008(파일), ADR-011(감사 로그), `architecture-overview.md` §2.3·§6·§10, 실제 코드 `identity.infrastructure.security`(`SecurityConfiguration`·`HeaderOnlyCsrfTokenRequestHandler`·`ProblemSecurityHandler`) |
| 갱신 | 2026-10-25 P0-T08-ADR — D-038·D-044·D-047~D-049 와 P1 보안 골격 반영 |

## 1. 상태

**Accepted** — 서버 세션(Spring Session JDBC), CSRF 토큰과 **헤더 전용 해석(D-012a)** — P1 에 구현됨(헤더 원문 비교 핸들러, D-038), BCrypt, 재설정 토큰 규칙, 레이트 리밋 단일 인스턴스 구현과 키·기본 한도(D-031·D-047, `reset:account` 는 가입 여부와 무관하게 제출 이메일로 — D-049), 가입 단계 계정 열거 트레이드오프, 404/403 규칙(D-010·D-012·D-012a·D-013).
**Accepted (D-044)** — 세션 principal = 사용자 ID(§3.1), 재설정 링크의 토큰을 URL **fragment**(`#token=`)로(§3.5), 재설정 메일의 커밋 후 비동기 발송(§3.5), BCrypt 를 트랜잭션 밖에서(§3.4), 비밀번호 변경 레이트 리밋 키 `password-change:account`.
**Accepted (D-048 A-03·D-049·D-038)** — 로그아웃은 인증이 필요 없는 공개 경로(CSRF 는 필요)·멱등 204(§3.1), 비밀번호·재설정 토큰 입력 오류 3종은 400(원칙의 승인된 예외 E-2, §3.4·§3.5), 운영 프로필 기동 검사(§6, `ProductionSettingsInitializer`).
**Proposed** — 레이트 리밋의 키 수 상한·신뢰 프록시 규칙(§3.6), 로그인 실패 감사 기록에서 입력 문자열 비저장(§3.9 — 행위자 규칙은 명세 §2.5 표로 확정, D-051), 보안 헤더 소유권(§3.10).

## 2. 문맥과 문제

- 브라우저 SPA + 이메일·비밀번호 인증(원본 §8). 쿠키 기반 서버 세션이 우선.
- 위협: CSRF(같은 호스트의 다른 포트는 같은 사이트 — SameSite 만으로 부족), **같은 사이트의 쿠키 심기(cookie tossing)** — 쿠키 이중 제출 방식은 "쿠키 값 = 제출 값"만 확인하므로 같은 사이트가 심은 `XSRF-TOKEN` 과 같은 값을 폼 필드로 보내면 통과할 수 있다(D-012a), 세션 고정, 크리덴셜 스터핑·무차별 대입, 계정 열거, IDOR(UUID 를 알면 읽힘), 토큰·링크 유출(로그·Referer·히스토리), "보안 조치 + 예외"의 롤백 함정(Forge 교훈).
- 요구: 비밀번호 재설정 시 그 사용자의 **모든 세션 무효화**(D-012) → 세션이 서버 저장소에 있어야 한다.

## 3. 선택한 결정

### 3.1 세션 (D-012)

| 항목 | 값 |
|---|---|
| 저장소 | Spring Session JDBC(MariaDB). 테이블은 Flyway 가 생성(`SPRING_SESSION`, `SPRING_SESSION_ATTRIBUTES` — ADR-003 §3.8), 자동 스키마 초기화 끔 |
| 쿠키 | `TASKFLOW_SESSION`, `HttpOnly`, `SameSite=Lax`, 운영 `Secure`(`TASKFLOW_COOKIE_SECURE=true`), `Path=/` |
| 만료 | 유휴 60분(`TASKFLOW_SESSION_TIMEOUT`) |
| 로그인 성공 | 세션 ID 교체(고정 공격 방지) + CSRF 토큰 교체 → 클라이언트는 `/auth/csrf` 를 다시 받는다 |
| 로그아웃 | `POST /auth/logout` — **인증이 필요 없는 공개 경로**(D-048 A-03): 세션이 없거나 만료돼도 401 이 아니라 204(멱등). CSRF 헤더는 필수(없으면 403 `CSRF_INVALID`). 세션 무효화 + 쿠키 삭제 + CSRF 교체 + 감사 로그 `LOGOUT`(D-027a — 로그인 상태였을 때만, 세션 없는 204 는 기록하지 않음: 명세 §2.5). [구현] `SecurityConfiguration.PUBLIC_API_PATTERNS` 에 `/api/v1/auth/logout` 이 있고, Spring Security 기본 `/logout` 필터는 끈다(엔드포인트는 Phase 2) |
| principal (D-044) | 세션에는 최소 정보만: `AuthenticatedUser(userId)`(`shared.application`, `Serializable`, 필드 추가 금지). `java.security.Principal` 을 구현해 `getName()` 이 userId 문자열을 돌려주게 한다 — 그래야 `Authentication.getName()` 이 `toString()` 이 아닌 ID 가 되고, Spring Session 의 `PRINCIPAL_NAME` 인덱스(`VARCHAR(100)`)에 이메일 대신 ID 가 들어간다. 이메일 변경과 무관하고(전체 세션 무효화 색인 키) 세션 테이블에 PII 가 남지 않는다 |
| 모든 세션 무효화 | 재설정 확정: 그 사용자의 세션 전부. 비밀번호 변경(계약 `changePassword`): **현재 세션을 제외한** 전부. 방법은 `FindByIndexNameSessionRepository.findByPrincipalName(userId)` 로 찾아 삭제하거나, ERD 가 적은 `DELETE FROM SPRING_SESSION WHERE PRINCIPAL_NAME = :userId`(현재 세션 제외 시 `AND SESSION_ID <> :current`, 속성은 CASCADE) — 구현에서 한 방식으로 통일 |

### 3.2 CSRF (D-012, D-012a)

- **저장·전달**: `CookieCsrfTokenRepository.withHttpOnlyFalse()` — 쿠키 `XSRF-TOKEN`, 헤더 `X-XSRF-TOKEN`([실측] Spring Security 7.1.2 의 기본 이름이 이 둘). [구현] 쿠키에 `Secure`(운영)·`SameSite=Lax` 를 붙인다(`SecurityConfiguration.csrfTokenRepository`). 프런트는 쿠키 값을 헤더로 복사한다(구현됨: `apps/web/src/api/csrf.ts`). `GET /api/v1/auth/csrf`(Phase 2)가 토큰을 로드해 본문 `token` 으로도 돌려준다 — 쿠키와 같은 **원문**(계약).
- **토큰은 `X-XSRF-TOKEN` 헤더에서만 읽는다. `_csrf` 파라미터는 받지 않는다(D-012a).**
  - [실측] Spring Security 7.1.2 의 기본 `CsrfTokenRequestHandler.resolveCsrfTokenValue` 는 헤더가 없으면 `request.getParameter("_csrf")` 로 폴백한다. `csrf.spa()` 가 설정하는 `SpaCsrfTokenRequestHandler` 도 헤더가 없으면 XOR 핸들러를 거쳐 **같은 파라미터 폴백**에 도달한다 — XOR 마스킹은 비밀이 아니어서 토큰 값을 아는 공격자는 유효한 마스킹 값을 직접 만들 수 있다. [실측 — D-038] Spring Security 7.1 의 `csrf().spa()` 는 XOR 마스킹된 `_csrf` 폼/multipart 파라미터로 **실제로 우회됐다**.
  - 그래서 `csrf.spa()` 를 쓰지 않는다. [구현] `identity.infrastructure.security.HeaderOnlyCsrfTokenRequestHandler`(보안 설정 위치 — D-047)를 `csrf.csrfTokenRepository(...)`·`csrf.csrfTokenRequestHandler(...)` 로 직접 설정했다: `handle(…)` 은 `CsrfTokenRequestAttributeHandler`(평문, 요청 속성 이름 `null` → 요청마다 토큰을 즉시 로드해 쿠키가 없으면 심는다)에 위임하고, `resolveCsrfTokenValue(request, token)` 은 `request.getHeader(token.getHeaderName())` **만** 돌려준다(파라미터·XOR 해석 없음, 비교는 계약대로 마스킹 없는 원문).
  - 왜 막히는가: 같은 사이트(같은 호스트의 다른 포트, 형제 서브도메인)는 `XSRF-TOKEN` 쿠키를 심을 수 있고, 사전 요청(preflight) 없이 보낼 수 있는 폼·multipart POST 에 같은 값을 `_csrf` 로 넣을 수 있다 — **첨부 업로드가 대표 표면**. 하지만 사용자 정의 헤더(`X-XSRF-TOKEN`)는 다른 오리진이 CORS 승인 없이 붙일 수 없고 CORS 는 꺼져 있다(D-012) → 헤더 전용이면 쿠키를 심어도 통과하지 못한다.
  - 부수 효과: 원문 토큰이라 XOR 마스킹의 BREACH 완화가 없다. 토큰이 본문에 실리는 응답은 공격자 입력을 되비추지 않는 `/auth/csrf` JSON 뿐이라 위험이 낮다 — 다른 응답 본문에 토큰을 넣지 않는다. 필터 단계에서 `getParameter` 를 부르지 않으므로 multipart 본문을 보안 필터가 미리 파싱하는 일도 없다.
- GET/HEAD/OPTIONS 외 **모든** 요청에 헤더 필수 — 로그인·가입·재설정·로그아웃·비밀번호 변경 포함. SameSite 에만 기대지 않는다.
- 프런트: 앱 시작과 로그인·가입·로그아웃·비밀번호 변경 뒤 `/auth/csrf` 재호출, 403 `CSRF_INVALID` 면 토큰을 다시 받아 **한 번만** 재시도(계약).

### 3.3 인증 실패·인가 실패의 응답 형식

코드 이름과 HTTP 상태는 계약 `ErrorCode` 표 그대로다(코드마다 상태 하나).

| 상황 | 응답 | 처리 위치 |
|---|---|---|
| 세션 없음·만료로 보호 API 호출 | 401 `AUTHENTICATION_REQUIRED` | `AuthenticationEntryPoint` — 로그인 페이지 리다이렉트 금지(API) |
| CSRF 토큰 없음·불일치(헤더 없이 `_csrf` 만 보낸 경우 포함) | 403 `CSRF_INVALID` | `AccessDeniedHandler` |
| 체인에 적지 않은 경로 | 거부(`denyAll`) — 공개 경로는 `/api/v1/auth/{csrf, register, login, logout, password-reset/**}`·`/actuator/health`·`/actuator/info` 뿐, `/api/v1/**` 는 인증 필요 | [구현] `SecurityConfiguration` — 매처 순서가 곧 인가 규칙 |
| 로그인 실패 | 401 `INVALID_CREDENTIALS` — 계정 존재 여부와 무관하게 같은 응답 | identity |
| 읽을 수 없는 리소스(다른 워크스페이스·비구성원) | 404 `RESOURCE_NOT_FOUND` | application 의 접근 서비스(overview §10) |
| 읽을 수 있으나 동작 권한 없음 | 403 `ACCESS_DENIED` | 상동 |
| 한도 초과 | 429 `RATE_LIMITED` + `Retry-After` | identity |

보안 필터 단계의 401·403 도 같은 problem 형식과 `traceId` 를 갖는다(overview §6). [구현] 진입점·거부 처리기 `identity.infrastructure.security.ProblemSecurityHandler` 가 예외를 `HandlerExceptionResolver` 로 넘기고, `shared.presentation.rest.GlobalExceptionHandler`(`@RestControllerAdvice`)가 다른 오류와 같은 problem 을 만든다 — 응답 형식을 만드는 곳은 하나다. `TraceIdFilter` 가 보안 체인보다 먼저 돌아 이 응답에도 `traceId` 가 들어간다.

### 3.4 비밀번호 (D-012)

- `DelegatingPasswordEncoder`, 기본 `{bcrypt}` strength 12. 자체 암호화 금지.
- 정책: 8~64자 **그리고** UTF-8 72바이트 이하(BCrypt 입력 한계 — 넘는 부분이 조용히 잘리는 것을 막는다), 정규화된 이메일과 같으면 거부. 길이 위반은 계약 스키마 → 400 `VALIDATION_FAILED`, 72바이트 초과·이메일과 같음은 400 `PASSWORD_POLICY_VIOLATION`(계약 — 서버 값과 비교하는 경우도 400 인 원칙의 승인된 예외 E-2, D-049: 형식 오류와 구분하지 않아 추측 단서를 줄인다).
- **해시는 DB 트랜잭션 밖에서 (D-044)**: strength 12 는 요청당 수백 ms 다. 트랜잭션 안에서 해시하면 그동안 커넥션을 쥐어 풀(기본 10)이 마른다. 가입·재설정 확정은 해시 후 쓰기 구간만 트랜잭션, 로그인은 트랜잭션 없이 조회 1회.
- **로그인 타이밍 균일화**: 없는 이메일이어도 더미 해시와 비교해 응답 시간을 맞춘다(계정 열거 방지). 로그인을 직접 구현하면 이 처리를 빠뜨리기 쉽다 — `DaoAuthenticationProvider` 를 쓰면 기본 제공.
- 로그인은 JSON `POST /auth/login` 컨트롤러가 `AuthenticationManager` 로 인증한 뒤 `SecurityContextRepository` 에 **명시적으로 저장**하고(Spring Security 6+ 는 자동 저장하지 않는다) 세션 ID·CSRF 를 교체한다.

### 3.5 비밀번호 재설정 (D-012)

| 단계 | 규칙 |
|---|---|
| 요청 `POST /auth/password-reset/request` | **항상 202**(계정 존재 여부 비공개). 레이트 리밋 `reset:ip`·`reset:account` — `reset:account` 는 **가입 여부와 무관하게 정규화한 제출 이메일로 센다**(D-049 — 429 가 나오는지로 가입 여부가 드러나지 않게) |
| 토큰 | `SecureRandom` 256비트, base64url. DB 에는 **SHA-256 해시만**(`password_reset_tokens.token_hash BINARY(32)`), 유효 30분, 1회용 |
| 메일 발송 (D-044) | 토큰 저장 트랜잭션이 **커밋된 뒤 비동기**로 보낸다(`@TransactionalEventListener(AFTER_COMMIT)` + 별도 실행기, `identity.infrastructure` — AR-11c). 동기로 보내면 "계정 있음"만 SMTP 왕복 시간만큼 느려져 **응답 시간으로 계정 존재가 드러난다**. 롤백된 토큰으로 메일이 나가는 일도 없다 |
| 링크 형식 (D-044) | `${TASKFLOW_APP_BASE_URL}/password-reset/confirm#token=<토큰>`(프런트 라우트·백엔드 `PasswordResetMailComposer.CONFIRM_PATH` 와 같음) — **fragment(#)** 는 브라우저가 서버로 보내지 않는다 → nginx·Vite 접근 로그, 프록시, `Referer` 어디에도 토큰이 남지 않는다(D-012 "링크는 로그에 남기지 않는다"를 구조적으로 보장). SPA 는 fragment 에서 토큰을 읽은 즉시 `history.replaceState` 로 주소에서 지운다 |
| 확정 `POST /auth/password-reset/confirm` | 토큰은 요청 **본문**으로. `UPDATE … SET used_at = ? WHERE token_hash = ? AND used_at IS NULL AND expires_at > ?` 가 1행일 때만 성공(동시 이중 사용 차단) → 새 해시 저장 + 그 사용자의 **모든 세션 무효화** + 남은 재설정 토큰 무효화 + 감사 로그. 성공 204, 자동 로그인 없음. 없음·만료·사용됨은 구분하지 않고 400 `PASSWORD_RESET_TOKEN_INVALID`(계약 — E-2, D-049) |
| 비밀번호 변경 `POST /auth/me/password`(계약 `changePassword`) | 현재 비밀번호 확인(틀리면 400 `CURRENT_PASSWORD_MISMATCH`, `fieldErrors` 에 `currentPassword` — E-2, D-049. 401 은 "세션 없음"에만), 새 비밀번호 정책은 가입과 같음, 성공 시 **현재 세션을 제외한** 모든 세션 무효화 + 현재 세션 ID·CSRF 교체 + 감사 로그(D-027a). 레이트 리밋 `password-change:account` 5회/15분(D-044·D-047) |
| 비밀값 취급 | 토큰을 담는 이벤트·DTO 는 `toString()` 이 값을 가리는 타입으로 감싼다(record 기본 `toString()` 은 모든 필드를 출력). 메일 발송 실패 로그에도 링크를 넣지 않는다 |

### 3.6 레이트 리밋 (D-031, D-047, D-049)

- 단일 인스턴스 인메모리 **고정 창** 카운터, `Clock` 주입. 초과 시 429 `RATE_LIMITED` + `Retry-After`(초). 키와 기본 한도(설정값 — D-047, 계약 README §1.3):

| 오퍼레이션 | 키 | 기본 한도 |
|---|---|---|
| `login` | `login:ip:<ip>` / `login:account:<정규화 이메일>` | 20회/10분 / 5회/15분 |
| `register` | `register:ip:<ip>` | 10회/시간 |
| `requestPasswordReset` | `reset:ip:<ip>` / `reset:account:<정규화 제출 이메일>` | 10회/시간 / 3회/시간 |
| `changePassword` | `password-change:account:<사용자>`(D-044) | 5회/15분 |
| `addWorkspaceMember` | `member-add:actor:<요청한 OWNER·ADMIN>`(D-013a — 가입 여부 확인 남용 완화) | 30회/10분 |
| `createComment`(대댓글 포함) | `comment-create:user:<요청한 사용자>`(D-093, P8-T02) | 20회/분 |
| `uploadTaskAttachment`·`uploadCommentAttachment` | `attachment-upload:user:<요청한 사용자>`(두 업로드 공용) | 10회/분 |
| `createTask`(빠른 추가·하위 Task 포함) | `task-create:user:<요청한 사용자>` | 60회/분 |
| `createProject`(가입·워크스페이스 생성 때의 기본 프로젝트는 세지 않음) | `project-create:user:<요청한 사용자>`(D-092) | 20회/시간 |

- **쓰기 한도 넷(P8-T02 — D-112)**: 창이 이미 차 있으면 요청 형식 판정 다음, 자원·역할·상태·도메인 판정 **앞**에서 세지 않는 검사(`RateLimiter.check`)가 429 — 일하기 전에 거절한다. 세는 것은 맨 끝의 `acquireForWrite` 이고 트랜잭션에 묶여 **커밋된 쓰기만** 센다(롤백되면 되돌림) — 다른 이유로 거절된 요청은 한도를 쓰지 않는다. 업로드의 두 호출은 attachment 가 identity 를 쓸 수 없어(AR-07) `task.application.TaskAttachments` 를 거친다.

- 계정 키는 **정규화된 이메일**(trim + `toLowerCase(Locale.ROOT)`) — 대소문자·공백만 바꾼 우회를 막는다. `Locale.ROOT` 를 쓰지 않으면 터키어 로캘의 `I` 같은 변환 함정이 있다.
- **`reset:account` 는 가입 여부와 관계없이 제출된 이메일로 센다**(D-049): 가입된 계정만 세면 같은 이메일로 4번째 요청에 429 가 나오는지로 가입 여부를 알아낼 수 있다 — 재설정 요청이 항상 202 인 것(D-012)과 같은 이유다.
- **메모리 상한 [Proposed]**: 공격자가 무작위 이메일·IP 로 키를 무한히 만들 수 있다 → 만료된 창은 주기적으로 지우고, 키 수 상한을 넘으면 가장 오래된 것부터 버린다.
- **클라이언트 IP [Accepted — P8-T25, D-099]**: 앱 코드에서 `X-Forwarded-For` 를 직접 읽지 않는다. 운영(nginx 뒤)에서만 `server.forward-headers-strategy=native` + 신뢰 프록시 대역으로 컨테이너가 `getRemoteAddr()` 를 바로잡게 한다. 헤더를 그대로 믿으면 요청마다 IP 를 바꿔 한도를 무력화할 수 있다. 구현: prod 프로필 `server.forward-headers-strategy: native` + `server.tomcat.remoteip.internal-proxies: ${TASKFLOW_TRUSTED_PROXIES}`(기본값 없는 필수 CIDR 목록 — nginx 의 /32 권장, API 포트는 게시하지 않는다) + `remote-ip-header: X-Forwarded-For`, `framework` 전략은 쓰지 않는다(`Forwarded` 위조). nginx 는 XFF 를 `$remote_addr` 로 덮어쓰고 `Forwarded`·`X-Forwarded-Host/-Port/-Prefix`·`X-Real-IP` 를 지운다. 신뢰 대역 밖의 XFF·`Forwarded` 는 무시된다(`security.ForwardedClientIpHttpSecurityTest`). 개발은 직접 접속이라 그대로 소켓 피어.
- **한계**: 인스턴스마다 카운터가 따로라 N 개 인스턴스면 한도가 N 배. 재기동하면 초기화. 계정 키 한도는 피해자 계정 로그인을 일시적으로 막는 데 악용될 수 있다 → 창을 짧게(분 단위), 영구 잠금은 하지 않는다.

### 3.7 계정 열거 — 단계별 트레이드오프 (D-012)

| 단계 | 응답 | 열거 가능성 |
|---|---|---|
| 로그인 | 같은 401 + 타이밍 균일화 | 없음 |
| 재설정 요청 | 항상 202 + 커밋 후 비동기 메일 | 없음 |
| 가입 | 중복 이메일 409 `EMAIL_ALREADY_REGISTERED` | **있음 — 의도적으로 수용**. 가입 화면에서 "이미 가입됨"을 알려 주는 사용성을 택했고 `register:ip` 한도로 대량 조회를 늦춘다. 완전히 막으려면 "메일 인증 후 가입 완료" 흐름이 필요하다(범위 밖, P2 후보) |

### 3.8 인가 (D-013, D-010)

- 모든 검사는 서버 application 계층에서, 접근 서비스로 일원화(overview §10). 프런트의 숨김은 편의.
- **판정 순서**: 404(읽기 불가) → 403(동작 권한 없음) → 409/422(비즈니스 규칙). 읽을 수 없는 리소스에 409·422 를 주면 존재가 드러난다.
- 요청 본문의 참조 ID 는 대상 프로젝트 범위 안에서만 조회하고, 다른 프로젝트에 있든 없든 같은 오류를 준다.
- 목록·대시보드·알림은 접근 가능한 프로젝트로 SQL 에서 먼저 제한한다.
- 참여자·팀은 권한을 주지 않는다(D-013, D-020).

### 3.9 민감정보와 감사 (D-027, D-033)

- 비밀번호·토큰·세션 ID·쿠키·재설정 링크·파일 내용은 로그·예외 메시지·problem `detail` 어디에도 남기지 않는다. `/auth/**` 요청 본문 로깅 금지. 운영에서 Spring Security 디버그 로깅 끔.
- 감사 대상(D-027·D-027a): 로그인 성공·실패, **로그아웃**, 비밀번호 재설정 요청·확정, **비밀번호 변경**, 역할·구성원 변경 등(전체 목록은 ADR-011 §3.7).
- 로그인 실패·재설정 남용 같은 **거부와 함께 남기는 감사 기록**은 `AuditLogService.recordIndependently`(`REQUIRES_NEW`)로 — 거부 예외의 롤백에 휩쓸리지 않게(D-012, Forge 교훈).
- **로그인 실패 기록 방식**: 존재하는 계정이면 `actor_id` = 그 사용자, 없는 계정이면 NULL(감사 이벤트 표 — 스키마 명세 §2.5, D-051). **[Proposed]** 입력한 이메일 문자열은 `details` 에도 저장하지 않고 IP 만 남긴다 — 사용자가 비밀번호를 이메일 칸에 잘못 입력하는 일이 흔해 원문 저장은 비밀번호 유출 경로가 된다.

### 3.10 보안 헤더 소유권 [Proposed]

- API 응답: Spring Security 기본 헤더(`X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `Cache-Control: no-store` 계열) + 첨부 미리보기·다운로드 전용 헤더(ADR-008). HSTS 는 TLS 를 끝내는 쪽(nginx 또는 LB)이 붙인다.
- 정적 SPA 응답: nginx 가 CSP(`default-src 'self'; script-src 'self'; connect-src 'self'; frame-ancestors 'none'; base-uri 'self'; form-action 'self'` 기준, Mantine 이 필요로 하는 `style-src` 허용 범위는 Phase 1 에서 실측), `Referrer-Policy`.
- nginx 는 `/api/` 응답에 보안 헤더를 덧붙이지 않는다(이중 설정 금지).

## 4. 대안

| 대안 | 기각 이유 |
|---|---|
| JWT 를 localStorage 에 | XSS 한 번이면 토큰 탈취. 서버 측 즉시 무효화가 어렵다 |
| JWT 를 HttpOnly 쿠키에 | CSRF 방어는 여전히 필요하고, "모든 세션 무효화"를 하려면 결국 서버 저장소(차단 목록)가 필요하다 — 서버 세션보다 복잡하기만 하다 |
| 인메모리 세션(기본 HttpSession) | 재설정 시 다른 기기 세션 무효화·재기동 후 유지·다중 인스턴스가 안 된다(D-012) |
| Redis 세션 | 인프라 추가. MVP 규모에서 JDBC 로 충분 |
| Argon2id(원본 §8 이 허용) | Spring Security 의 `Argon2PasswordEncoder` 는 BouncyCastle 의존이 추가된다. BCrypt + 72바이트 정책으로 충분. `DelegatingPasswordEncoder` 라 나중에 전환 가능(§7) |
| `SameSite=Strict` | 메일 등 외부 링크로 들어오면 로그인 상태가 안 보이는 사용성 문제. 같은 사이트 공격자(다른 포트·형제 서브도메인)에게는 Strict 도 소용없다. CSRF 는 토큰이 막는다 |
| CSRF 토큰 대신 커스텀 헤더 존재만 확인 | D-012 가 토큰 방식을 정함. 헤더 검사만으로는 일부 환경(플러그인·리다이렉트)에서 우회 사례가 있다 |
| Spring 기본 핸들러 또는 `csrf.spa()` 그대로(헤더 **또는 `_csrf` 파라미터**) | 쿠키 이중 제출 + 파라미터 폴백 = 같은 사이트가 `XSRF-TOKEN` 쿠키를 심고 preflight 없는 폼·multipart POST 에 같은 값을 넣으면 통과(D-012a). [실측] `spa()` 도 헤더가 없으면 XOR 경로로 파라미터를 읽는다 |
| **세션 저장 synchronizer 토큰** — `HttpSessionCsrfTokenRepository`, 토큰은 `/auth/csrf` 본문으로만 전달해 SPA 가 메모리에 보관 | 토큰이 서버 세션에 묶여 있어 CSRF 쿠키를 심는 공격 자체가 성립하지 않는다(파라미터 폴백이 있어도 공격자는 값을 모름) — 방어 원리는 가장 단단하다. 그러나 ① 로그인·가입 전 익명 방문자에게도 세션을 만들어야 해 방문마다 `SPRING_SESSION` 행이 생긴다(DB 쓰기·정리 부하, 세션 남발) ② SPA 가 토큰을 메모리에 들고 다녀야 해 새로고침·새 탭마다 재발급, 로그인 시 세션 ID 교체와 함께 재발급 동기화가 필요 ③ 세션 쿠키 자체를 심는 공격(계정 혼동)은 여전히 남는다. 헤더 전용 쿠키 방식이 "다른 오리진은 사용자 정의 헤더를 못 붙인다"는 같은 근거로 세션 없이 막으므로 **보류** — CORS 를 켜야 하는 사정이 생기면(헤더 전용의 전제가 무너짐) 이것으로 전환한다(§7) |
| `Origin`/`Referer` 헤더 검사만 | 단독으로는 헤더가 빠지는 경우(일부 프라이버시 설정·리다이렉트) 판단이 애매하다. 토큰의 **보조 방어**로는 유용 — Phase 8 강화 후보(§6) |
| 재설정 토큰을 쿼리 문자열(`?token=`)로 | 서버·프록시 접근 로그와 `Referer` 로 새어 나간다 |

## 5. 장점과 단점

| 장점 | 단점 |
|---|---|
| 세션 즉시 무효화(재설정·로그아웃)가 확실하다 | 요청마다 세션 테이블 조회·갱신(DB 부하) |
| 토큰이 JS 에 노출되지 않는다(HttpOnly) | CSRF 토큰 수명 주기(로그인·로그아웃 후 재발급)를 프런트가 관리해야 한다 |
| 재설정 토큰이 로그·Referer 에 구조적으로 남지 않는다(fragment) | SPA 가 fragment 를 읽고 지우는 처리를 빠뜨리면 히스토리에 남는다 |
| 레이트 리밋이 의존성 없이 테스트 가능하다 | 단일 인스턴스 한계, 재기동 시 초기화 |
| 같은 사이트가 `XSRF-TOKEN` 을 심어도 헤더 전용이라 CSRF 를 통과하지 못한다(D-012a) | "CORS 는 끈다"가 보안 전제가 된다 — 열려면 CSRF 방식부터 바꿔야 한다. 기본 `csrf.spa()` 대신 직접 만든 핸들러를 유지해야 한다 |

## 6. 보안 및 운영 영향

- **운영 프로필 기동 검사 (D-038)** [구현]: `prod` 프로필에서 필수 환경 변수(DB 접속 5종·메일 3종·`TASKFLOW_APP_BASE_URL`·`TASKFLOW_STORAGE_DIR`)가 없거나 비어 있으면 기동 **전에** 빠진 이름을 모두 알려 주고 거부한다(`shared.infrastructure.config.ProductionSettingsInitializer` — 값은 출력하지 않는다, D-036 "운영은 기본값 없이 필수 주입"). 운영 세션 쿠키는 `application-prod.yml` 에서 **항상 Secure** 다(`TASKFLOW_COOKIE_SECURE` 로 끌 수 없다).
- **세션 직렬화 호환성**: 세션 속성은 Java 직렬화로 저장된다. principal 클래스를 바꾸면 배포 후 기존 세션 역직렬화가 실패한다 → `AuthenticatedUser` 를 최소·고정으로 유지하고, 바꿔야 하면 배포 시 세션 전체 무효화(사용자 재로그인)를 공지한다.
- **세션 테이블**: 만료 세션 정리 cron(기본 매분), 테이블 크기 모니터링.
- **SMTP 자격 증명**: 운영 SMTP 는 사용자 승인 필요(current-status). 개발은 Mailpit.
- **폴링과 유휴 만료**: 화면이 보이는 동안 폴링 요청이 세션을 계속 연장한다(ADR-006 §6).
- **CORS 는 계속 끈다**: 헤더 전용 CSRF(D-012a)의 전제다. 어떤 이유로든 다른 오리진에 CORS 를 열면 그 오리진은 `X-XSRF-TOKEN` 을 붙일 수 있게 되므로, 그 변경은 CSRF 방식 재검토(§4 synchronizer 토큰)와 함께 Queen 승인을 받는다.
- **Phase 8 보안 강화 항목 — 세션 쿠키 심기(계정 혼동) 방어(D-012a)**: 같은 사이트가 공격자 자신의 `TASKFLOW_SESSION` 을 심으면 피해자가 공격자 계정 안에서 작업(예: 파일을 공격자 워크스페이스에 업로드)하게 될 수 있다. CSRF 토큰으로는 막히지 않는다(공격자 세션의 토큰과 쿠키도 공격자가 맞출 수 있음). 후보: ① `Cookie` 헤더에 같은 이름 쿠키가 둘 이상이면 요청 거부 + 해당 쿠키 삭제 응답 ② 운영 쿠키 이름에 `__Host-` 접두어(Secure·`Path=/`·Domain 없음 강제 → 형제 서브도메인이 심을 수 없음 — 쿠키 이름이 D-012 에 있으므로 결정 변경 필요) ③ 상태 변경 요청의 `Origin` 검사. **적용**: ① P8-T06(D-099) · ② P8-T26(D-100·D-111 — 운영 프로필만 `__Host-TASKFLOW_SESSION`·`__Host-XSRF-TOKEN`, 이름·`Secure` 를 덮어쓰면 기동 거부, 웹은 `GET /auth/csrf` 응답으로 CSRF 쿠키 이름을 배움). 같은 호스트의 다른 포트는 `__Host-` 로도 막히지 않으므로 운영에서 같은 호스트에 다른 서비스를 두지 않는 배치 규칙도 함께 검토.

## 7. 변경 시 마이그레이션 영향

| 변경 | 영향 |
|---|---|
| Redis 세션으로 전환 | 의존성·설정 교체, 세션 테이블 제거 마이그레이션. 기존 세션은 모두 끊긴다 |
| 다중 인스턴스 레이트 리밋 | 카운터 저장소(DB 테이블 + Flyway, 또는 Redis) 추가. 키 규칙은 그대로 |
| BCrypt strength 변경·Argon2 전환 | `DelegatingPasswordEncoder` 가 접두어로 구분 → 로그인 성공 시 `upgradeEncoding` 으로 점진 재해시. 마이그레이션 불필요 |
| 메일 인증 가입 도입 | `users` 에 상태 컬럼, 인증 토큰 테이블, 가입 409 제거 가능 |
| principal 구조 변경 | 배포 시 세션 전체 무효화 |
| CSRF 를 세션 저장 synchronizer 토큰으로 전환(CORS 를 열어야 할 때 등) | 저장소를 `HttpSessionCsrfTokenRepository` 로, 프런트는 쿠키 복사 대신 `/auth/csrf` 본문 토큰을 메모리에 보관. 익명 세션 생성 증가에 대비해 세션 정리·용량 점검. 계약의 `/auth/csrf` 설명(“쿠키와 같은 원문”) 변경 |
| 쿠키 이름에 `__Host-` 접두어(✅ P8-T26 — D-111, 운영만) | 이 이름으로 처음 배포할 때 모든 세션 끊김(한 번) — 프런트는 쿠키 이름을 `GET /auth/csrf` 응답으로 배우므로 상수 변경 없음, D-012 의 이름은 개발·테스트 이름 |

## 8. 구현 시 확인할 항목

- [ ] 의존성에 Spring Session JDBC 가 있고(현재 `build.gradle` 에는 아직 없음 — Phase 2), `spring.session.jdbc.initialize-schema=never`, 테이블은 Flyway 가 만든다(V1 에 이미 있음).
- [ ] 쿠키 속성 테스트: `TASKFLOW_SESSION` 의 HttpOnly·SameSite=Lax, `prod` 프로필에서 Secure.
- [ ] 로그인 전후 세션 ID 가 다르고, 로그인 후 이전 CSRF 토큰이 거부된다.
- [ ] 토큰 없는 POST/PATCH/DELETE(로그인·가입·로그아웃·재설정·비밀번호 변경 포함)가 403 `CSRF_INVALID` problem + traceId.
- [ ] **D-012a 부정 테스트**: `XSRF-TOKEN` 쿠키와 같은 값을 헤더 없이 `_csrf` 폼 필드로 보낸 POST — `application/x-www-form-urlencoded` 와 `multipart/form-data`(첨부 업로드 경로) 둘 다 — 가 403 `CSRF_INVALID`. 같은 값을 `X-XSRF-TOKEN` 헤더로 보내면 통과. 핸들러를 기본값(`csrf.spa()`)으로 되돌리면 이 테스트가 실패하는지 한 번 확인(가드 부수기, D-030) — 테스트 있음(`identity.infrastructure.security.SecurityChainTest`, P1-T01·D-038 실측).
- [ ] 로그아웃: 세션 없이(CSRF 헤더만) 보내도 204, CSRF 헤더 없으면 403 `CSRF_INVALID`(D-048 A-03).
- [ ] CORS 설정이 없다(교차 출처 요청에 `Access-Control-Allow-*` 응답 헤더가 붙지 않는다).
- [ ] 401 `AUTHENTICATION_REQUIRED`·403 `CSRF_INVALID` 가 HTML 리다이렉트가 아니라 problem+json 이다.
- [ ] 로그인 실패: 없는 이메일과 틀린 비밀번호의 응답 본문·상태가 같고, 처리 시간 차이가 BCrypt 1회 수준 이내다.
- [ ] 재설정: 항상 202, 토큰 해시만 저장, 30분 만료, 동시 확정 두 번 중 하나만 성공(다른 하나는 400 `PASSWORD_RESET_TOKEN_INVALID`), 확정 후 그 사용자의 다른 세션이 무효(다른 쿠키로 401 `AUTHENTICATION_REQUIRED`).
- [ ] 비밀번호 변경: 현재 비밀번호 틀림 → 400 `CURRENT_PASSWORD_MISMATCH`(`fieldErrors` 에 `currentPassword`), 성공 시 다른 기기 세션 401·현재 세션 유지(세션 ID 는 교체).
- [ ] 재설정 메일 링크가 `#token=` 형식이고, 서버·Mailpit 외 어떤 로그에도 토큰·링크가 없다(로그 캡처 테스트).
- [ ] 레이트 리밋: 정규화 전후 이메일 변형이 같은 키, 429 + `Retry-After`, `X-Forwarded-For` 위조가 효과 없음, 키 수 상한 동작, 기본 한도가 §3.6 표와 같다(D-047).
- [ ] `reset:account`: **가입되지 않은** 이메일로도 4번째 요청에서 429 가 나온다 — 가입된 이메일과 응답(202·429 시점)이 같다(D-049, 가입 여부 비공개 부정 테스트).
- [ ] 운영 프로필 기동 검사: 필수 환경 변수가 빠지면 기동 전 거부 — 구현·테스트 있음(`ProductionSettingsInitializer`·`ProductionSettingsInitializerTest`, D-038), 통과 여부는 Phase 1 게이트 실행 기록으로 확인.
- [ ] 로그인 실패 감사 기록이 예외 응답에도 남고(REQUIRES_NEW), 없는 계정 실패 기록에 입력 문자열이 없다.
- [ ] 다른 워크스페이스 리소스 ID 로 읽기·쓰기 → 404 `RESOURCE_NOT_FOUND`, VIEWER 의 쓰기 → 403 `ACCESS_DENIED` (가드를 부숴 빨간불 확인, D-030).
- [ ] 비밀번호 정책 경계: 7자 → 400 `VALIDATION_FAILED`, 64자 허용, 72바이트 초과(한글 25자 = 75바이트) → 400 `PASSWORD_POLICY_VIOLATION`, 이메일과 같은 값 → 400 `PASSWORD_POLICY_VIOLATION`.
