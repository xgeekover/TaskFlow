# TaskFlow API 계약 안내

> **정본은 `contracts/openapi.yaml`(OpenAPI 3.1.1)** 이다. 이 문서는 그 계약의 규칙을 사람이 읽기 쉽게 요약하고, 원본 요구사항 §9 대비
> 변경 목록·오류 코드 이름 대응표·검증/변경 절차를 담는다. 이 문서와 계약이 다르면 **계약**이, 계약과 결정 로그가 다르면 **결정 로그**가
> 우선한다(먼저 결정 로그를 고치고 계약을 따라 고친다 — `docs/development/decision-log.md`).
>
> 작성: P0-T05(solution-architect, API) · 갱신: P0-T08-API(Phase 0 일관성 검토 P0-T07 반영) · 계약 버전 `0.1.0-draft` ·
> 반영한 결정: D-001 ~ D-050(D-012a, D-013a, D-015a, D-018a, D-019b, D-021a/b, D-026a, D-027a, D-040, D-041 C-01~C-07,
> D-045 P-09, D-046, D-047, D-048 A-03·A-04·A-16~A-23, D-049, D-050 포함) · 갱신: P4-T06(2026-10-31 — D-060 ~ D-062 의
> 고정 순서·위치 재번호·사용자 정의 필드 값 규칙, §4·§5·§8·§9) · 갱신: 카드 W2(2026-11-24 — 위키 15 오퍼레이션·오류 코드 둘, D-123~D-127·ADR-013 —
> §0·§1.3·§2.2·§4.1·§12·§15·§16.3·§17.3·§17.5·§19) · 갱신: 카드 W14(2026-12-05 — 위키 15개 모두 `implemented`, §0·§2.2·§4.1·§12·§16.3·§17.3·§17.5 의 "계획" 표시 정리, `LIMIT_EXCEEDED` 의미 칸에 D-092 할당량) · 갱신: WBS 카드 WBS-01(2026-12-06 — 계약 변경 없음, **계획**만: §4.1 에 트리 깊이 5·자손 1,999 행과 `moveTask`·`getTaskTree`, §16.4 `SCHEDULE_DERIVED`·넓히는 뜻·동작 변경 다섯 — D-128~D-133, ADR-014) · 갱신: WBS 카드 WBS-06(2026-12-06 — §16.4 `SCHEDULE_DERIVED` 구현 표시, 계약 `ErrorCode` 56 → 57 — D-129) · 갱신: WBS 카드 WBS-14(2026-12-08 — §4 쿼리 표기 표에 `leafOnly`·`rootTaskId`, 계층 필터 규칙(`archived=true` + `rootTaskId` 는 늘 빈 결과), 고정 순서 표의 `Timeline.tasks`·`Task.subtasks`·`TaskTree.nodes`, §4.1·§16.4 의 "계획" 정리·`LIMIT_EXCEEDED` 자식 200·자손 1,999(복원은 부드러운 한도), §18·§19 의 원인 7값·`ErrorCode` 57·WBS 열린 항목 — D-131·D-134)

## 0. 한눈에

| 항목 | 값 |
|---|---|
| 기본 경로 | `servers: [{url: /api/v1}]` — 프런트는 같은 오리진의 **상대 경로**만(D-012) |
| 오퍼레이션 | **105개** = 원본 §9 **48개** + 화면 17종 구현에 필요한 **추가 41개**(§15 — 41번째 `listCommentReplies` 는 Phase 6 보안 검토의 응답 상한, D-080) + v1.0 뒤 위키 **15개**(Phase 9 — §17.5, D-127) + WBS **1개**(Phase 9 — `moveTask`, 카드 WBS-05, D-131 · WBS-08 의 `getTaskTree` 로 106 — §16.4) + 시스템 관리 **1개**(Phase 9 — `listAdminProjects`, tag `project`, D-147 — §3.1) = **107** + 첨부 한도 **3개**(Phase 9 — `getProjectAttachmentLimits`·`getWorkspaceAttachmentLimits`(tag `attachment`)·`updateAdminProjectAttachmentLimit`(tag `project`), D-148 — §3.1·§15) = **110** |
| 태그 | 모듈 13개: `identity` `workspace` `team` `project` `workflow` `customfield` `task` `milestone` `collaboration` `attachment` `notification` `dashboard` `wiki`(Phase 9 — D-123) |
| 오류 코드 | `components.schemas.ErrorCode` enum **56개**(정본 — 위키 둘 `WIKI_MOVE_INVALID`·`WIKI_FILE_REFERENCE_INVALID` 포함, D-127·§16.3) + `FieldErrorCode` 8개 — 400·422·409 경계 원칙은 §17.1(D-048 A-16), 승인된 예외는 §17.3(D-049) |
| 개수 상한 | 페이지 없는 목록·응답 배열과 생성·추가 상한 표 §4.1(D-048 A-23·D-049) — 보드·타임라인 2,000건·댓글 스레드의 대댓글 앞쪽 5건은 응답 상한(D-048 A-04·D-080), 댓글 목록 한 응답의 대댓글 본문 합 1 MiB 는 바이트 응답 상한(D-106) |
| 응답 압축 | `Accept-Encoding: gzip` 요청에 JSON 응답(`application/json`·`application/problem+json`)을 gzip 으로 — 앱에서 한다. 길이가 선언된 2 KB 미만의 작은 응답·첨부 본문·`getCsrfToken` 은 압축하지 않는다(§17.4 의 21, D-106) |
| 구현 상태 | **106개 모두 `x-taskflow-status: implemented`** — Phase 2~7 의 89개와 위키 15개(Phase 9 — 카드 W4 트리 5·W5 휴지통 4·W6 본문 1·W7 파일 5, 구현 계획 §5H, D-127), WBS 2개 — `moveTask`(Phase 9 — 카드 WBS-05 `b5a7171`)·`getTaskTree`(Phase 9 — 카드 WBS-08 `ff0959b`), 둘 다 구현하면서 바로 `implemented` 로 넣었다(구현 계획 §5I.3). `planned` 0(W14 확인 — `WikiContractPhaseTest`, WBS 는 `HierarchyAccessMatrixSecurityTest` 가 단계 9 `task` 오퍼레이션을 대조 · WBS-14 재확인 2026-12-08 — 계약 `operationId` 106·`implemented` 106·`planned` 0) · 시스템 관리 `listAdminProjects`(Phase 9 — D-147)도 구현하면서 바로 `implemented` 로 넣었다 → 107·107·0 · 첨부 한도 셋(Phase 9 — D-148)도 같다 → **110·110·0**(카드 b4ad, 2026-12-21 — 계약의 `operationId` 수) |

| Phase(`x-taskflow-phase`) | 2 | 3 | 4 | 5 | 6 | 7 | 9(v1.0 뒤 — 위키·WBS·시스템 관리·첨부 한도) | 합계 |
|---|---|---|---|---|---|---|---|---|
| 오퍼레이션 수 | 16 | 26 | 13 | 14 | 16 | 4 | 21(위키 15 + WBS 2 + 시스템 관리 1 + 첨부 한도 3) | 110 |
| 그중 `implemented` | 16 | 26 | 13 | 14 | 16 | 4 | 21(W4·W5·W6·W7 — W14 확인 · `moveTask` WBS-05 · `getTaskTree` WBS-08 · `listAdminProjects` D-147 · 첨부 한도 셋 D-148) | 110 |

## 1. 인증·세션·CSRF

### 1.1 보안 스킴과 적용

| 스킴 | 위치 | 의미 |
|---|---|---|
| `sessionCookie` | 쿠키 `TASKFLOW_SESSION`(개발·테스트) · 운영 `__Host-TASKFLOW_SESSION` | Spring Session JDBC 세션. HttpOnly·SameSite=Lax·운영 Secure·유휴 60분(D-012). 운영 이름은 `__Host-` 접두사(D-100, P8-T26) — 항상 Secure·`Path=/`·Domain 없음, 설정으로 바꿀 수 없다(바꾸면 기동 거부) |
| `csrfHeader` | 헤더 `X-XSRF-TOKEN` | CSRF 토큰. **헤더로만** 받는다 — `_csrf` 폼 필드(multipart 포함)·쿼리 파라미터는 읽지 않는다(**D-012a**). 값을 읽는 쿠키는 `XSRF-TOKEN`(개발·테스트) · 운영 `__Host-XSRF-TOKEN`(D-100 — 항상 Secure·`Path=/`·Domain 없음). 헤더 이름은 프로필과 무관 |

| 오퍼레이션 묶음 | `security` |
|---|---|
| `GET /auth/csrf` | `[]` (인증 없음) |
| 가입·로그인·재설정 요청/확정 | `[{csrfHeader}]` — 세션 없이 CSRF 만 |
| 로그아웃 | `[{sessionCookie, csrfHeader}, {csrfHeader}]` — **인증이 필요 없는 공개 경로**(D-048 A-03): 세션이 없거나 만료돼도 401 이 아니라 204(멱등), 401 응답 없음. CSRF 헤더는 필수(없으면 403 `CSRF_INVALID`) |
| 그 밖의 GET | `[{sessionCookie}]` |
| 그 밖의 변경(POST·PUT·PATCH·DELETE, 첨부 업로드 포함) | `[{sessionCookie, csrfHeader}]` |

### 1.2 흐름
1. 앱 시작: `GET /auth/csrf` → `XSRF-TOKEN` 쿠키(운영 `__Host-XSRF-TOKEN` — D-100. 스크립트가 읽을 수 있음) + 본문 `{headerName: "X-XSRF-TOKEN", token}`.
   `token` 은 쿠키와 **같은 원문 값**이다 — 서버는 헤더 값을 원문 그대로 쿠키 토큰과 비교한다(D-012a·D-038 보강: 헤더 원문 비교 핸들러).
   이어서 `GET /auth/me` → 200(로그인됨) 또는 401 `AUTHENTICATION_REQUIRED`(미로그인).
2. GET·HEAD·OPTIONS 외 **모든** 요청은 `X-XSRF-TOKEN: <token>` 을 붙인다. 첨부 업로드도 브라우저 기본 폼 전송이 아니라 스크립트(fetch)로 헤더를 붙여 보낸다.
3. 로그인(`POST /auth/login`)·가입(`POST /auth/register`, 자동 로그인)·로그아웃·비밀번호 변경 뒤에는 세션 ID 와 CSRF 토큰이 바뀐다 → `GET /auth/csrf` 를 다시 부른다.
4. 403 `CSRF_INVALID` → 토큰을 다시 받아 **한 번만** 재시도. 401 `AUTHENTICATION_REQUIRED` → 로그인 화면(돌아갈 경로 보존).
5. 비밀번호 재설정: `POST /auth/password-reset/request` 는 가입 여부와 무관하게 항상 202. 메일 링크는 `TASKFLOW_APP_BASE_URL` 기준 프런트 경로이고
   토큰은 **URL fragment `#token=…`** 에 싣는다(서버 로그·Referer 유출 방지 — D-044). 프런트는 fragment 의 토큰을 `POST /auth/password-reset/confirm`
   본문 `token` 으로 보내고, 성공(204)하면 그 사용자의 **모든 세션이 무효화**된다(자동 로그인 없음).
6. 비밀번호 변경(`POST /auth/me/password`): 현재 비밀번호 확인 → 성공 시 **현재 세션을 제외한** 모든 세션 무효화(A-29).

### 1.3 레이트 리밋 (429 `RATE_LIMITED` + `Retry-After` 초)
키와 기본 한도는 D-031·D-047 표를 그대로 옮겼다. 한도는 설정값이고 아래는 기본값이다. 단일 인스턴스 인메모리 고정 창(D-031 — 다중
인스턴스는 공유 저장소 필요, ADR-005).

| 오퍼레이션 | 키 | 기본 한도 |
|---|---|---|
| `login` | `login:ip` / `login:account` | 20회/10분 / 5회/15분 |
| `register` | `register:ip` | 10회/시간 |
| `requestPasswordReset` | `reset:ip` / `reset:account` | 10회/시간 / 3회/시간 |
| `changePassword` | `password-change:account`(D-044) | 5회/15분 |
| `addWorkspaceMember` | `member-add:actor` — 요청한 OWNER·ADMIN 기준(D-013a 의 "레이트 리밋으로 완화", D-047 로 확정) | 30회/10분 |
| `createComment`(답글 포함) | `comment-create:user` — 요청한 사용자 기준(D-093) | 20회/1분 |
| `uploadTaskAttachment`·`uploadCommentAttachment`·`uploadWikiPageFile`(위키 — 카드 W7) | `attachment-upload:user` — 요청한 사용자 기준, **이 오퍼레이션들이 한 한도를 함께 쓴다**(D-093, 위키 업로드는 D-125 — 새 키 없음) | 10회/1분 |
| `createTask`(하위 Task·빠른 추가 포함 — Task 를 만드는 모든 요청) | `task-create:user` — 요청한 사용자 기준(D-093) | 60회/1분 |
| `createProject` | `project-create:user` — 요청한 사용자 기준(D-093) | 20회/1시간 |

- `reset:account` 는 **가입 여부와 관계없이 정규화한(앞뒤 공백 제거·소문자) 제출 이메일로 센다** — 429 가 나오는지로 가입 여부가 드러나지
  않게(D-049, 재설정 요청이 항상 202 인 것과 같은 이유 — D-012).
- 쓰기 한도 넷(`comment-create:user`·`attachment-upload:user`·`task-create:user`·`project-create:user` — D-093, P8-T02)은 **판정 순서의 마지막**이다:
  다른 이유(400·403·404·409·413·415·422 — 개수 상한·워크스페이스 첨부 용량 포함)로 거절될 요청은 한도를 쓰지 않고, 센 뒤 쓰기가 실패하면(롤백)
  되돌린다 — 폼을 고쳐 다시 보내도 막히지 않는다. 429 이면 아무것도 쓰지 않는다. 한도가 이미 찬 요청은 요청 형식 단계(CSRF 403·인증 401·
  경로 ID 형식 404·쿼리·본문 400·요청 Content-Type 415·multipart 본문 413·400) 바로 뒤에, 리소스 접근 404·역할 403·상태 409·도메인 422 보다
  먼저 거절한다(세지 않는 이른 429 — §2 검사 순서의 예외. 업로드는 첨부 본문 판정 — 크기 413·빈 파일·파일명 400·형식 415 — 보다도 먼저, 곧
  애플리케이션이 파일을 임시 저장·해시·형식 판별하기 전이다. 서블릿 컨테이너는 multipart 본문을 이미 읽었다 — D-052). 한도는 커밋된 쓰기만 센다. 환경 변수 이름은 완화 바인딩(예: `TASKFLOW_RATELIMIT_TASKCREATEUSER_LIMIT`).

## 2. 오류 응답

### 2.1 형식 — `Problem` (`application/problem+json`, RFC 9457 + 확장, D-010)
모든 필드가 **항상 존재**한다(값이 없으면 `null`·빈 배열 — D-028).

| 필드 | 타입 | 설명 |
|---|---|---|
| `type` | URI | `urn:taskflow:problem:` + `code` 의 소문자 kebab (`VERSION_CONFLICT` → `urn:taskflow:problem:version-conflict`) |
| `title` | string | 코드별 고정 요약(영어, 개발자용 — D-043) |
| `status` | int | HTTP 상태(코드마다 하나로 고정) |
| `detail` | string\|null | 발생 건별 보조 설명(개발자용). 예외 메시지·SQL·스택·민감정보 금지 |
| `instance` | string | 요청 경로(쿼리 제외) |
| `code` | `ErrorCode` | 안정 코드 — **UI 는 이것으로만 메시지를 만든다**(`Record<ErrorCode, …>` 소진 매핑, D-028·D-043) |
| `fieldErrors` | `FieldError[]` | `{field: string\|null, code: FieldErrorCode, message}`. 객체 전체 오류면 `field = null` |
| `traceId` | string | 서버가 요청마다 만든 추적 ID(D-033) |
| `currentVersion` | int\|null | `VERSION_CONFLICT` 일 때 서버의 현재 `version`, 그 밖에는 null(D-009) |

- **오류 코드 목록의 정본**: `contracts/openapi.yaml` → `components.schemas.ErrorCode` 의 `enum`(56개 — 위키 둘 포함, D-127). 같은 스키마의 `description` 표에
  코드별 HTTP 상태·의미·주요 발생 오퍼레이션이 있다. 이 문서는 목록을 복제하지 않는다(드리프트 방지) — §16 은 이름 대응만 다룬다.
- **`FieldErrorCode`**(`fieldErrors[].code`): `REQUIRED` `INVALID_FORMAT` `TOO_SHORT` `TOO_LONG` `OUT_OF_RANGE` `INVALID_VALUE` `DUPLICATE` `UNKNOWN_FIELD`.
  백엔드는 Bean Validation 제약 이름(`NotBlank`, `Size` …)을 이 값으로 매핑해 내보낸다(백엔드 `FieldErrorCodes` — P1-T06 에서 구현, 소스 기준).
- **사용자 정의 필드 오류의 `field`**(D-050)는 배열 인덱스가 아니라 필드로 가리킨다 — 제출한 필드가 이 프로젝트의 필드(보관 포함)로 해석되면
  `customFieldValues.<fieldKey>`, 해석되지 않으면(없음·다른 프로젝트) `customFieldValues.<제출한 fieldId>`. 후자는 클라이언트가 보낸 값 그대로라
  다른 프로젝트 필드의 존재·`fieldKey` 를 드러내지 않는다(프로젝트 접근을 확인하기 전에 판정하는 오류도 아직 해석 전이므로 `fieldId` 경로).
  빠진 필수 필드(`CUSTOM_FIELD_REQUIRED`)는 항상 `fieldKey` 경로다. 프런트는 자기가 보낸 `fieldId` 와 필드 정의의 `fieldKey` 를 모두 알므로
  어느 경로든 입력 칸에 바로 대응시킬 수 있다.
- **오퍼레이션별 가능한 코드**는 각 응답(`'409'`, `'422'` …)의 `description` 에 백틱으로 적혀 있다(3.1 Reference Object 의 description 재정의).
- **앞단 nginx 자신의 오류**(web 이미지 — `deploy/docker/web/nginx.conf`, P8-T27 · P8-S-06): 요청이 API 에 닿기 전에 nginx 가 `/api/` 에서 직접 답하는
  오류도 `application/problem+json` 이고 같은 아홉 필드를 갖는다 — 400 `MALFORMED_REQUEST`(요청 줄·머리를 해석할 수 없음: 경로의 `%ZZ`·`%00`, 너무 큰 머리·쿠키,
  깨진 chunked 본문 — 그래서 nginx 를 거치면 §2.2 끝의 `%ZZ` 는 API 에 닿지 않고 이 problem 이다. 리터럴 `\`·`{` 는 nginx 가 그대로 넘긴다. 8 KB 를 넘는 요청 줄은
  nginx 의 414 고정 HTML 이다 — 맞는 계약 코드가 없다), 413 `PAYLOAD_TOO_LARGE`(본문 상한: `/api/v1/auth/` 64k · 업로드 세 경로
  `POST /api/v1/tasks/{taskId}/attachments`·`/api/v1/comments/{commentId}/attachments`·`/api/v1/wiki/pages/{pageId}/files` 21m(`MultipartGateFilter.UPLOAD_PATH`
  와 같은 경로 — D-145) · 그 밖의 `/api/` 2m), 429 `RATE_LIMITED`(IP 당 처리 중 요청 수 초과 — `Retry-After: 1`; API 의 레이트 리밋과 별개), 502·503·504 `INTERNAL_ERROR`(api 에 닿지
  못함·시간 초과 — **상태는 502·503·504 그대로**이고 코드 표의 500 과 다르다, 사용자 결정 2026-11-22 · 계약 변경 없음). 본문에는 요청에서 온 값이 없다:
  `instance` 는 고정 `"/api/"`(요청 경로가 아니다), `traceId` 는 **nginx 자신의 요청 ID**(`$request_id` — 16진 32자, 응답마다 다름; API 의 `traceId` 가 아니라 API 로그에는
  없고, **web 컨테이너의 nginx access log 줄 끝**에 같은 값이 남는다 — operations §11), `detail` 은 `null`, `fieldErrors` 는 `[]`. 헤더는 정적 응답의 보안 헤더 세 개다. API 가 돌려준
  오류는 nginx 가 바꾸지 않는다. 프런트는 상태와 `code` 로 처리하므로 따로 다루지 않는다.

### 2.2 상태 코드 구분 규칙
400·422·409 의 경계는 **D-048 A-16 원칙**(§17.1)을 따른다. 원칙의 승인된 예외(D-049)는 §17.3 에 있다.

| 상태 | 쓰는 경우 |
|---|---|
| 400 | 요청(본문·경로·쿼리)만으로 판정되는 오류(원칙 ①): 계약 스키마 위반과 요청 본문 안의 형식·조합 오류(`VALIDATION_FAILED`), 해석 불가(`MALFORMED_REQUEST` — 본문, 그리고 **쿼리 문자열** 자체: 잘못된 퍼센트 인코딩·UTF-8, 이름 없는 값 `?=1`, 파라미터 수 상한 초과 — D-086), 비밀번호·재설정 토큰 입력 오류(`PASSWORD_POLICY_VIOLATION`·`PASSWORD_RESET_TOKEN_INVALID`·`CURRENT_PASSWORD_MISMATCH` — 서버 값과 비교하지만 400 인 승인된 예외 E-2, D-049 · §17.3) |
| 401 | 세션 없음·만료(`AUTHENTICATION_REQUIRED`), 로그인 실패(`INVALID_CREDENTIALS`) |
| 403 | 읽을 수 있지만 동작 권한 없음(`ACCESS_DENIED`), CSRF 실패(`CSRF_INVALID`) |
| 404 | 없음 또는 **읽을 권한 없음**(`RESOURCE_NOT_FOUND`) — §3. 이미 삭제된 첨부도 404(§8 삭제 재요청) |
| 409 | 리소스의 현재 상태와 충돌: `VERSION_CONFLICT`, 보관된 리소스 자신(또는 그것을 담은 상위 리소스)의 수정(`*_ARCHIVED` — 원칙 ③), 삭제됨(`COMMENT_DELETED`), 이미 있음(`*_ALREADY_*`, `CUSTOM_FIELD_KEY_DUPLICATE`, `EMAIL_ALREADY_REGISTERED`) |
| 413 / 415 | 크기 초과 / 요청 Content-Type 불가 · 첨부 형식 불가(`FILE_TYPE_NOT_ALLOWED` — 바이트 판별 허용 목록·확장자 거부 목록·확장자와 형식 일치의 이중 검사, D-050) |
| 422 | 형식은 맞지만 서버 상태와 비교해야 판정되는 의미 오류(참조 무효·불변식·개수 상한 — 원칙 ②), 다른 쓰기에서 보관된 리소스를 참조(원칙 ④ — `INVALID_STATUS`·`CUSTOM_FIELD_OPTION_INVALID`·`CUSTOM_FIELD_NOT_IN_PROJECT`). 요청만으로 판정되지만 422 인 승인된 예외 E-3(D-049)은 §17.3 |
| 429 / 500 | 레이트 리밋 / 예상하지 못한 오류(`INTERNAL_ERROR`, `traceId` 만) |

- **동시 수정 경쟁은 항상 409 `VERSION_CONFLICT`** — DB 오류(예: MariaDB 1020)·내부 메시지를 노출하지 않는다(D-042).
- **검사 순서**(같은 요청에 여러 문제가 있을 때): CSRF(403) → 인증(401) → 요청 형식 — **경로 변수 → 쿼리 파라미터 → 본문** 순서
  (경로 ID 형식 오류는 404 `RESOURCE_NOT_FOUND`, 쿼리·본문 오류는 400·413·415) → 리소스 접근(404) → 역할 권한(403)
  → 상태 충돌(409)·도메인 규칙(422). 요청 형식 단계의 순서는 Spring 이 핸들러 파라미터를 선언 순서대로 해석하는 실제 동작이다
  (D-049, P1-T06 실측) — 그래서 **경로 ID 형식 오류(404)가 본문 오류(400)보다 먼저** 나온다. 보관 상태는 바깥부터:
  `PROJECT_ARCHIVED` → `TASK_ARCHIVED`.
  - **예외 — 업로드 경로의 multipart 본문 크기 초과·구조 오류(D-052, P6-T01 실측)**: `POST /tasks/{taskId}/attachments`·`POST /comments/{commentId}/attachments`·
    `POST /wiki/pages/{pageId}/files`(위키 — D-125: 카드 W7 이 `MultipartGateFilter` 업로드 경로에 더했고 `WikiFileUploadHttpIntegrationTest` 가 이 순서를 고정한다)
    (경로 ID 자리는 비어 있지 않은 경로 조각 하나면 맞는다 — UUID 인지는 보지 않는다)는 서블릿이 핸들러를 고르기 전에 multipart 본문을 해석하므로 413
    `PAYLOAD_TOO_LARGE`·400 `MALFORMED_REQUEST`(깨진 multipart)가 경로 ID 형식 오류의 404 보다 **먼저**다(CSRF 403·인증 401 은 그보다도 먼저). 그 밖의 첨부
    본문 판정(`file` 파트 400·빈 파일·파일명·형식 415)은 위 일반 순서다.
  - **예외 — 업로드 경로 밖의 multipart(P8-FIX-B12 — P8-S-07, 업로드 경로 밖의 D-052 를 바꾼 사용자 승인 2026-11-20)**: 그 밖의 모든 경로·메서드(없는 경로,
    업로드 경로의 `POST` 아닌 메서드, 공개 인증 경로·공개 액추에이터 포함)에서 `Content-Type` 이 `multipart/` 로 시작하면(대소문자 무시) 본문을 해석하지 않고
    415 `UNSUPPORTED_MEDIA_TYPE` 이다 — 해석할 수 없는 쿼리의 400(D-086)과 보안 체인(방화벽이 거부한 URL·머리 값의 400 `MALFORMED_REQUEST`·CSRF 403·인증 401) 뒤, 없는 경로·경로 ID 404 를 포함한 다른
    모든 판정보다 앞이다(고치기 전에는 없는 경로의 큰 multipart 도 413 이었다). 오류 응답을 만드는 서버 안의 디스패치는 multipart 를 해석하지 않는다.
  - **예외 — 한도가 이미 찬 쓰기의 이른 429(D-093, P8-T02 — §1.3)**: `createProject`·`createTask`·`createComment`·`uploadTaskAttachment`·
    `uploadCommentAttachment`(그리고 같은 키를 쓰는 위키 `uploadWikiPageFile` — D-125, 카드 W7) 는 사용자의 쓰기 한도 창이 이미 찼으면 요청 형식 단계(CSRF 403·인증 401·경로 ID 404·쿼리·본문 400·415, multipart
    본문 413·400) 바로 뒤에 429 `RATE_LIMITED` 로 답한다 — 리소스 접근 404·역할 403·상태 409·도메인 422 보다 **먼저**다(업로드는 `file` 파트 400
    뒤, 첨부 본문 판정 — 크기 413·빈 파일·파일명 400·형식 415 — 보다도 먼저). 이 판정은 세지 않는다. 창이 차지 않았으면 한도는 판정 순서의
    마지막에 센다(§1.3).
  - **예외 — 해석할 수 없는 쿼리 문자열(D-086, P7-FIX-B1)**: 보안 체인 앞에서 판정하므로 400 `MALFORMED_REQUEST` 가 **모든 판정보다 먼저**다 — CSRF 403·
    인증 401·없는 경로·경로 ID 404·multipart 본문 해석보다 앞이고, 어느 경로·메서드·인증 상태든(비로그인 `/actuator/health`·로그인·CSRF 토큰 경로 포함) 같은
    본문이다(`fieldErrors` 없음 — 존재·권한 정보 없음, 세션·CSRF 쿠키를 만들지 않는다). 기준은 서블릿 컨테이너(Tomcat)의 쿼리 해석과 같다: `&` 로 나눈 조각의
    첫 `=` 앞이 이름(이름 없는 값 `?=1` 은 해석 불가, 빈 조각 `&&` 는 무시), `+` 는 공백, `%XX` 는 16진 두 자리(`%ZZ`·끝의 `%` 는 해석 불가), 이름·값은 엄격한
    UTF-8(`%FF`·초과 길이 `%C0%AF`·서로게이트 `%ED%A0%80`·끊긴 `%E2%82` 는 해석 불가), 파라미터 수는 서버 설정 상한(기본 1,000 — 쿼리 + 본문)까지(폼·multipart
    요청은 본문을 인증 전에 해석하지 않으려고 수 상한만 핸들러 단계에서 같은 400 으로 판정한다). 서버 로그에는 값 없는 한 줄만 남는다. 경로의 인코딩된
    슬래시(`%2F`)·역슬래시(`%5C`)·NUL(`%00`)·잘못된 UTF-8·루트 위 `..` 는 앱 전에 컨테이너가 거부하고 400 `MALFORMED_REQUEST` problem 으로 답한다(방화벽이 거부한
    URL 과 같은 본문·헤더, 쿠키 없음, 세션을 읽지 않음 — P8-T07, D-095). 예외: 경로의 퍼센트 이스케이프 문법 오류(`%`·`%ZZ`)·요청 줄 문법 오류(리터럴 `\`·`{`·비
    ASCII 바이트)·8 KB 를 넘는 요청 줄은 컨테이너의 400 이다(problem 형식이 아니다).
  - **예외 — 시스템 관리 영역 `/api/v1/admin/**`(D-147)**: 로그인했지만 시스템 관리자가 아닌 사용자의 이 영역 요청은 모두(없는 경로·없는 메서드 포함) 404 `RESOURCE_NOT_FOUND` 다. 이 판정은 보안 체인 안, 인증 바로 뒤에 있으므로 순서는 해석할 수 없는 쿼리의 400(D-086 — 체인 앞) → CSRF 403 → 인증 401 → **관리자 아님 404** → 업로드 경로 밖 multipart 415(P8-FIX-B12 — 체인 뒤) → 경로·쿼리·본문 형식(404·400·413·415) → 그 뒤 일반 순서다. 그래서 관리자가 아니면 `GET /admin/projects?page=abc` 도 400 이 아니라 404 이고, 관리자에게만 400 `VALIDATION_FAILED` 가 보인다 (`SystemAdminAreaSecurityTest` 가 고정). 관리 영역의 application 서비스도 첫 문장에서 같은 판정을 다시 한다(이중 방어).
  - **첨부 한도(D-148)**: 설정 저장(`updateWorkspace` 의 `attachmentMaxFileSizeBytes`·`attachmentQuotaBytes`, `updateAdminProjectAttachmentLimit`)은
    값의 형식(1 MiB 배수·1 MiB~1 TiB)을 400 으로 보고, 상위 값과의 비교(서버 값·워크스페이스 값·그 워크스페이스의 가장 큰 프로젝트 파일 상한)는
    리소스 접근 404 → 역할 403 → 409 `VERSION_CONFLICT` **다음**의 422 `LIMIT_EXCEEDED`(`fieldErrors` 의 `OUT_OF_RANGE`)로 본다 — 비구성원·관리자가
    아닌 사용자는 서버 설정값을 알 수 없다. 업로드에서 서버 상한(기본 20MB) 이하이지만 유효 파일 상한을 넘는 파일의 413 은 트랜잭션 안에서 404·403·409
    다음, 개수·용량 422 와 한도를 세는 429 보다 먼저다(이 413 은 한도를 쓰지 않는다). 서버 상한을 넘는 파일의 413 은 위 첨부 본문 판정 그대로다.
  - **409 와 422 사이**: 위 일반 순서는 상태 충돌(409)과 도메인 규칙(422) 사이 순서를 정하지 않는다. 위키 `replaceWikiPageContent` 는 낡은 `version` 의
    409 `VERSION_CONFLICT` 가 무효 파일 참조의 422 `WIKI_FILE_REFERENCE_INVALID` 보다 **먼저**다(ADR-013 §3.6 — 카드 W6 이 `WikiContentIntegrationTest` 로 고정).
    이 오퍼레이션은 전역 JSON 변환기 대신 상한 있는 스트리밍 판독(1 MiB)을 쓰지만 판정은 요청 형식(415 → 413 → 400) → 리소스 접근(404) → 409 → 422 다.

## 3. 404 / 403 정책 (D-010·D-013)
- 다른 워크스페이스·비구성원 프로젝트와 그 하위 리소스는 존재를 숨기고 **404**. 읽을 수 있지만 그 동작의 역할이 없으면 **403**.
- 경로 ID 가 UUID 형식이 아니어도 **404**(존재하지 않는 리소스와 같게, `fieldErrors` 없음). UUID 는 8-4-4-4-12 하이픈 형식만 받는다
  (대소문자는 구분하지 않고, 응답의 ID 는 소문자 — D-006·D-049). 본문·쿼리의 UUID 형식 오류는 400 `VALIDATION_FAILED`(`INVALID_FORMAT`).
- 쿼리의 **범위 파라미터**(`workspaceId`, `projectId`)가 접근할 수 없는 대상이면 404. 그 밖의 필터 ID(`teamId`, `statusId`, `assigneeId`, `milestoneId`)는
  일치하는 것이 없을 뿐이므로 빈 결과.
- 목록·집계는 접근 가능한 프로젝트로 SQL 에서 먼저 제한한다(대시보드 포함).

### 3.1 시스템 관리 영역 `/admin/**` (D-147)
- **시스템 관리자** = 서버 설정 `TASKFLOW_SYSTEM_ADMIN_EMAILS`(쉼표 구분 이메일 목록 — 앞뒤 공백·대소문자 무관, 빈 항목 무시, 형식이 틀린 항목이 있으면 서버가 기동하지 않는다)에 이메일이 있는 **가입된 계정**. API·화면으로 주거나 바꿀 수 없고 설정을 고친 뒤 서버를 다시 시작해야 바뀐다. 판정은 요청마다 한다(세션에 넣지 않는다 — 목록에서 빼고 다시 시작하면 열린 세션도 바로 권한을 잃는다). `CurrentUser.systemAdmin` 이 같은 판정이다.
- 관리 영역은 관리자에게만 **존재한다**: 로그인했지만 관리자가 아닌 사용자는 이 영역의 모든 요청에 404 `RESOURCE_NOT_FOUND`(없는 리소스와 같은 본문), 비로그인은 401, 상태를 바꾸는 요청의 CSRF 토큰이 없으면 403 이 먼저다. 검사 순서의 예외는 §2.2.
- 첫 오퍼레이션은 읽기 전용 `GET /admin/projects`(`listAdminProjects`, tag `project`) — 모든 워크스페이스(개인 포함)의 모든 프로젝트(보관 포함), 워크스페이스 이름·유형과 소유자 표시 이름(이메일 없음). 고정 순서 워크스페이스 이름 → 워크스페이스 `id` → 프로젝트 이름 → 프로젝트 `id`, `sort` 없음, 읽기라 레이트 리밋·감사 기록 없음. 원본 §9 와 관계없는 v1.0 뒤 기능이라 §15.1 목록에 넣지 않는다(위키와 같다).
- 두 번째 오퍼레이션은 `PUT /admin/projects/{projectId}/attachment-limits`(`updateAdminProjectAttachmentLimit`, tag `project`, D-148) — 어느 프로젝트든
  Task·댓글 첨부의 파일 상한을 둔다(`version` 필수, 같은 값이면 변경 없이 200, 바꾸면 감사 `PROJECT_ATTACHMENT_LIMIT_CHANGED`). `AdminProjectSummary` 에
  `version`·설정값·워크스페이스 파일 상한·유효 파일 상한이 들어 있다. 프로젝트 구성원의 `updateProject` 는 이 값을 받지 않는다(알 수 없는 필드 400).

## 4. 페이지네이션·정렬·필터 (D-011)
- 쿼리 `page`(0부터, 기본 0)·`size`(기본 20, 최대 100 — 넘으면 400)·`sort`(`field` 또는 `field,asc|desc`, 반복 가능, 앞이 우선, 엔드포인트별 허용 목록 —
  허용 밖은 400). 응답 `{items, page, size, totalElements, totalPages}`.
- **쿼리 스칼라는 계약의 표기 그대로만 받는다(D-071·D-086)** — 모든 오퍼레이션. 위반은 400 `VALIDATION_FAILED`(위치 = 파라미터 이름)이고 리소스 접근(404)보다
  먼저 판정한다(읽을 수 없는 대상·없는 대상·읽을 수 있는 대상이 같은 400 — 존재 오라클 없음).

  | 종류 | 받는 표기 | 거부(코드) |
  |---|---|---|
  | 불리언(`archived`·`includeArchived`·`unassigned`·`dueSoon`·`unreadOnly`·`leafOnly`) | `true`·`false`(소문자 그대로) | 그 밖의 값(`yes`·`1`·`TRUE` …) — `INVALID_FORMAT`(D-071, §7) |
  | 정수(`page`·`size`·`version`) | ASCII 10진 숫자 `-?[0-9]+` | 16진수(`0x10`·`#10`)·`+` 부호·공백(`" 20"`·`"1 0"`)·소수·지수·전각 숫자, 형(int32·int64)의 범위 밖 — `INVALID_FORMAT`. 계약 범위(`minimum`·`maximum`) 밖 — `OUT_OF_RANGE` |
  | 날짜(`dueBefore`·`dueAfter`) | `YYYY-MM-DD`(4자리 연도, 달력에 있는 날), 1000-01-01 ~ 9999-12-31 | 오프셋·시각 꼬리(`2026-10-25Z`·`2026-10-25+09:00`·`T00:00:00`)·부호 있는 확장 연도(`+10000-01-01`)·5자리 연도 — `INVALID_FORMAT`. 0000~0999 년 — `OUT_OF_RANGE`(본문 날짜와 같은 판정 — D-063, §7) |
  | UUID(`workspaceId`·`projectId`·`teamId`·`milestoneId`·`rootTaskId`) | 8-4-4-4-12 16진(대소문자 무관 — §3) | 그 밖의 값·공백뿐인 값 — `INVALID_FORMAT` |

  - **빈 값**(`?x=`, 이름만 `?x`)은 "보내지 않음"이나 기본값으로 바꿔 읽지 않는다: 선택·기본값 있는 파라미터는 `INVALID_FORMAT`(빈 `workspaceId=` 가 범위를 넓히거나
    빈 `page=` 가 0 이 되지 않는다), 필수 파라미터(`version`)는 보내지 않은 것과 같은 `REQUIRED`.
  - **같은 스칼라를 두 번** 주면 불리언·정수·날짜는 첫 값, UUID 는 400 `INVALID_FORMAT`. 반복 목록 파라미터(`statusCategory`·`statusId`·`assigneeId`·`priority`·
    `status`·`sort`)는 각 파라미터의 규칙(개수 상한·중복·허용 값 — 계약)을 따른다. 모르는 이름은 무시한다.
  - 쿼리 문자열 자체를 해석할 수 없으면(잘못된 퍼센트 인코딩·UTF-8 등) 이 규칙들보다 먼저 400 `MALFORMED_REQUEST` 다(§2.2).
- **모든 목록 정렬의 마지막 키는 `id`**(D-045 P-09 → D-048 A-22 로 계약의 일반 규칙): 목록 API(페이지·`{items}`), 보드 열과 열 안,
  타임라인, 그리고 순서를 명시한 응답 안 배열은 정해진 키 뒤에 `id` 를 덧붙여 끊는다 — 같은 요청은 항상 같은 순서·같은 페이지를
  돌려준다(동률 때문에 페이지 사이에서 항목이 겹치거나 빠지지 않는다). `id` 의 방향은 **마지막 정렬 키의 방향**을 따른다
  (`createdAt,desc` → `id` 내림차순). 클라이언트는 `sort` 로 `id` 를 지정하지 않는다(서버가 항상 덧붙인다). ID 는 UUIDv7 이라
  `id` 오름차순 = 생성 순이다.
- 날짜 정렬에서 null 은 방향과 관계없이 마지막.
- 페이지가 있는 목록: 프로젝트, 워크스페이스 구성원, Task, 활동 이력, 댓글(최상위 기준), 알림, 내 업무, 지연 업무.
  페이지 없이 `{items}` 인 목록: 내 워크스페이스, 팀·팀 구성원, 프로젝트 구성원, 상태, 사용자 정의 필드, 마일스톤, 첨부 — 모두 **개수 상한**이
  있다(§4.1).
- 보드·타임라인은 페이지 대신 **응답 상한 2,000건**(D-011): 넘으면 `truncated: true`(보드는 열 순서 → 열 안 정렬 순서로, 타임라인은
  `Timeline.tasks` 정렬 순서로 앞에서부터 채우고, 보드 열의 `taskCount` 는 실제 개수). 이것은 **응답 상한이지 데이터 상한이 아니다**
  (D-048 A-04) — 프로젝트당 활성 Task 수는 제한하지 않으며 이 수 때문에 Task 생성·복원이 `LIMIT_EXCEEDED` 로 거부되지 않는다(부모 Task 당
  하위 Task 200 상한은 별개 — §4.1). 응답에서 빠진 Task 는 리스트(페이지)나
  더 좁은 필터로 본다. 활성 Task 2,000건을 넘는 프로젝트의 성능은 Phase 7 성능 시나리오에서 다룬다.
- 필터끼리는 AND, 같은 필터 반복은 OR. `dueBefore`/`dueAfter` 는 경계 포함이고 지정하면 마감일 없는 Task 는 빠진다. `q` 는 부분 일치·대소문자 무시
  (Task 는 제목만). `unassigned=true` 는 담당자 필터에 "담당자 없음"을 더한다(FR-082).
- 보관 필터: 콘텐츠 목록(프로젝트·Task·마일스톤)은 `archived`(기본 false = 보관 안 된 것만, true = 보관된 것만), 설정 목록(상태·필드)은
  `includeArchived`(true 면 보관된 것도 함께).
- 계층 필터(WBS — D-131, `listTasks`·`getBoard`·`getTimeline`·`getTaskTree`): `rootTaskId` = 그 Task 와 하위 트리 — 보관되지 않은 트리(골격)에서 찾으므로 없는·보관된·다른 프로젝트의 ID 는 빈 결과(`milestoneId` 와 같다 — D-064)이고, **`archived=true` 와 함께면 늘 빈 결과**다(보관된 자식을 부모로 거르는 길은 없다). `leafOnly=true` = 보관되지 않은 자식이 없는 Task — `archived=true` 범위에서는 자식이 모두 보관된 보관된 요약도 잎이다. 읽기는 골격을 먼저 읽고 행을 읽는다(READ COMMITTED — D-042): 그 사이에 생긴 Task 는 `getTaskTree` 에 없고(다음 읽기에 나온다), 타임라인은 전위 뒤에 붙이고, 리스트·보드는 `depth`·`wbsCode`·`progress` 를 null 로 보인다.

정렬 파라미터가 있는 목록(지정한 정렬과 기본 정렬 모두 뒤에 `id` 가 붙는다):

| 엔드포인트 | 허용 정렬 | 기본(→ `id`) |
|---|---|---|
| `listProjects` | name, status, startDate, dueDate, createdAt, updatedAt | `name,asc` |
| `listWorkspaceMembers` | displayName, email, joinedAt | `displayName,asc`(→ 사용자 `id`) |
| `listTasks` | title, priority, status, startDate, dueDate, createdAt, updatedAt | `createdAt,desc` |
| `getBoard`(열 안) | title, priority, startDate, dueDate, createdAt, updatedAt | `priority,desc` → `dueDate,asc` → `createdAt,asc`(FR-065) |
| `listMyTasks` | title, priority, startDate, dueDate, createdAt, updatedAt | `dueDate,asc` → `priority,desc`(요구사항 A-23) |
| `listOverdueTasks` | dueDate, priority, updatedAt | `dueDate,asc` |
| `listComments` / `listTaskActivities` | createdAt | 작성순(`asc`) / 최신순(`desc`) |

정렬 파라미터가 없는 목록과 응답 안 배열(고정 순서):

| 대상 | 순서 |
|---|---|
| `listWorkspaces` | PERSONAL 먼저 → 이름 오름차순 → `id` |
| `listTeams` | 이름 오름차순 → `id` |
| `listTeamMembers` · `listProjectMembers` | 표시 이름 오름차순 → 사용자 `id` |
| `listWorkflowStatuses` · `listCustomFields`(필드의 `options` 포함) | 활성 먼저 → `position` 오름차순 → `id` |
| `WorkflowTransitionConfig.transitions`(`getWorkflowTransitions`·`replaceWorkflowTransitions` 응답) | `(fromStatusId, toStatusId)` 오름차순(D-061) |
| `Task.customFieldValues` · `TaskListItem.customFieldValues` | 필드 `position` → `id`(값이 있는 활성 필드만). MULTI_SELECT 의 `value` 는 필드의 `options` 와 같은 순서(활성 먼저 → `position` → `id`) — D-062 |
| `listMilestones` · `Timeline.milestones` | `dueDate` 오름차순 → `id` |
| `listTaskAttachments` | `createdAt` 내림차순 → `id` 내림차순(최신순) |
| `listNotifications` | **`createdAt` 내림차순 → `id` 내림차순 고정 — `sort` 파라미터 없음**(D-048 A-22) |
| `Board.columns` · `ProjectDashboard.byStatus` | `position` → `id` |
| `Timeline.tasks` · `TaskTree.nodes` | WBS 전위 — 뿌리들의 형제 순서 → 각 뿌리 아래 깊이 우선, 형제는 (`wbs_position`, `id`)(WBS-07·WBS-08 — 그 전 타임라인은 `startDate` → `createdAt` → `id`, D-131) |
| `CommentThread.replies` · `Comment.attachments` | `createdAt` 오름차순 → `id` |
| `Task.subtasks` | (`wbs_position`, `id`) — 보관된 자식 포함(WBS-04 — 그 전 `createdAt` → `id`, D-131) |
| `ProjectDashboard.byAssignee` | 표시 이름 → 사용자 `id`, "담당자 없음"은 마지막 |

### 4.1 개수 상한 (D-048 A-23·D-049)
페이지 없는 `{items}` 목록과 페이지 없는 응답 안 배열이 끝없이 커지지 않도록 앱이 개수를 제한한다. 상한을 넘기는 생성·추가(·복원·부모 변경)는 **422 `LIMIT_EXCEEDED`** 다
(서버 상태의 개수와 비교 — 원칙 ②). 요청 목록 자체의 길이 상한은 스키마(`maxItems`)라 400 `VALIDATION_FAILED`(원칙 ①).
동시 요청이 경쟁해도 상한을 넘지 않아야 한다(구현은 집합 불변식 잠금 — D-042·ADR-011).

| 상한 | 값 | 세는 것 | 넘으면 거부하는 오퍼레이션 | 묶이는 목록 | 근거 |
|---|---|---|---|---|---|
| 사용자당 소속 워크스페이스 | 100 | 그 사용자가 구성원인 워크스페이스(PERSONAL 포함) | `createWorkspace`(생성자), `addWorkspaceMember`(**추가되는 사용자** 기준) | `listWorkspaces` | D-048 A-23 |
| 워크스페이스 구성원 | 1,000 | 그 워크스페이스의 구성원 | `addWorkspaceMember` | `listTeamMembers`·`listProjectMembers` 도 이 안에 묶인다(`listWorkspaceMembers` 는 페이지) | D-048 A-23 |
| 워크스페이스당 팀 | 200 | 그 워크스페이스의 팀(팀은 삭제·보관하지 않음 — D-044) | `createTeam` | `listTeams` | D-048 A-23 |
| 프로젝트 구성원 | 1,000 | 명시적 프로젝트 구성원 | `addProjectMember`, `addProjectMembersFromTeam`(넘으면 아무도 추가하지 않음) | `listProjectMembers` | D-048 A-23 |
| 프로젝트당 활성 마일스톤 | 500 | 보관되지 않은 마일스톤 | `createMilestone`, `restoreMilestone` | `listMilestones`(기본), `Timeline.milestones` | D-048 A-23 |
| Task 첨부 | 100 | 그 Task 의 삭제되지 않은 첨부 — **댓글 첨부 포함**(§17.4-15) | `uploadTaskAttachment`, `uploadCommentAttachment` | `listTaskAttachments` | D-048 A-23 |
| 댓글 첨부 | 10 | 그 댓글의 삭제되지 않은 첨부 | `uploadCommentAttachment` | `Comment.attachments` | D-048 A-23 |
| 워크스페이스 첨부 용량 | 2 GiB = 2,147,483,648바이트(서버 설정) | 그 워크스페이스의 모든 프로젝트(**보관된 프로젝트 포함**)의 삭제되지 않은 첨부 바이트 합 + **삭제되지 않은 위키 파일 바이트 합**(카드 W7 Queen 결정 — 한 용량) + 올리는 파일 — PERSONAL 포함, 사용자별 용량은 없음 | `uploadTaskAttachment`, `uploadCommentAttachment`, `uploadWikiPageFile` | (목록과 무관 — 저장 용량) | D-092 |
| 부모 Task 당 하위 Task | 200 | 그 부모의 자식(어느 깊이든) — **보관된 것 포함**(`Task.subtasks` 가 보관된 자식도 담으므로) | `createTask`(`parentTaskId`), `updateTask`(부모 변경 — 새 부모 기준), `moveTask`(부모가 바뀔 때 — 새 부모 기준, WBS-05) | `Task.subtasks` | D-049 |
| Task 트리 깊이(WBS — **구현 WBS-04**: `createTask`·`updateTask`, **WBS-05**: `moveTask`) | 5단계(깊이 0..4) | 결과 트리에서 옮기거나 만드는 Task 의 하위 트리 가장 깊은 곳 — 새 부모 깊이 + 1 + 하위 트리 높이 ≤ 4 | `createTask`·`updateTask`·`moveTask` — 넘으면 **422 `INVALID_PARENT_TASK`**(트리 모양 규칙 — `LIMIT_EXCEEDED` 아님) | (트리 모양) | D-128(FR-367) — 카드 WBS-04·WBS-05 |
| Task 당 보관되지 않은 자손(WBS — **구현 WBS-04**: `createTask`·`updateTask`, **WBS-05**: `moveTask`) | 1,999(뿌리를 포함한 하위 트리 ≤ 2,000 = `MAX_VIEW_TASKS`) | 새 사슬의 뿌리의 보관되지 않은 자손 + 들어오는 Task(이동이면 하위 트리의 보관되지 않은 행) — **같은 뿌리 안의 이동**(옮기는 Task 의 뿌리 = 새 부모의 뿌리)은 뿌리의 자손 수가 그대로라 세지 않는다(거부하지 않음), 최상위로 옮기는 것도 다른 뿌리에 자손을 더하지 않아 세지 않는다 | `createTask`(`parentTaskId`), `updateTask`(부모 변경), `moveTask`(부모가 바뀔 때) — 이동은 하위 트리가 다른 뿌리의 트리로 들어갈 때만, 복원(`restoreTask`)은 거부하지 않는다(부드러운 한도) | 뿌리 + 자손 ≤ 2,000 이라 한 하위 트리가 늘 `getBoard`·`getTimeline`·`getTaskTree` 한 응답에 든다(`rootTaskId`) | D-128(FR-367) — 카드 WBS-04·WBS-05 |
| 최상위 댓글당 대댓글 | 500 | 그 댓글의 대댓글 — **삭제된 것 포함**(자리 표시로 남으므로) | `createComment`(답글) | `listCommentReplies`(페이지 — `totalElements` = `CommentThread.replyCount`) | D-049 |
| Task 당 의존성 | 100 | 그 Task 의 선행+후행 의존성 — 상대 Task 가 보관된 것 포함. 추가할 때 양쪽 Task 를 모두 검사 | `addTaskDependency` | `listTaskDependencies`(`predecessors`+`successors`) | D-049 |
| 프로젝트당 활성 상태 | 30 | 보관되지 않은 상태 | `createWorkflowStatus` | `listWorkflowStatuses`(기본), `Board.columns` | D-048 A-23(기존 상한 확정) |
| 프로젝트당 활성 사용자 정의 필드 | 50 | 보관되지 않은 필드 | `createCustomField`, `restoreCustomField` | `listCustomFields`(기본) | D-021a |
| 필드당 활성 옵션 | 100 | 보관되지 않은 옵션 | `createCustomFieldOption`(생성 요청의 처음 `options` 는 스키마 `maxItems: 100` → 400) | `CustomFieldDefinition.options` | D-048 A-23(기존 상한 확정) |
| Task 참여자 | 50 | 요청 목록의 길이 | `createTask`·`replaceTaskParticipants` — 본문만으로 판정하므로 **400 `VALIDATION_FAILED`**(`TOO_LONG`), `LIMIT_EXCEEDED` 아님 | `Task.participants` | D-047 |
| 보드·타임라인 Task | 2,000 | 한 응답에 담는 Task | (거부 없음 — **응답 상한**, `truncated`) | `getBoard`, `getTimeline`, `getTaskTree`(WBS-08 — 전위 앞부분, 필터가 있어도 같은 상한이고 맥락(조상, `matched=false`) 행도 센다). WBS 뒤 `getTimeline` 도 전위 앞부분(D-130) | D-011, D-048 A-04 |
| 댓글 스레드의 대댓글 | 5(서버 설정) | `listComments` 의 스레드 하나에 싣는 대댓글(작성순 앞쪽부터) | (거부 없음 — **응답 상한**, 전체 수는 `replyCount`, 나머지는 `listCommentReplies`) | `listComments`(`CommentThread.replies`) | D-080 |
| 댓글 목록 한 응답의 대댓글 본문 | 1 MiB(서버 설정, 64 KiB ~ 16 MiB) | `listComments` 한 응답에 싣는 대댓글 `body` 의 합 — JSON 으로 실리는 바이트(이스케이프 포함), 삭제된 자리 표시는 0 | (거부 없음 — **바이트 응답 상한**: 넘기게 되는 대댓글부터 그 스레드의 `replies` 를 끊는다 — 0건일 수 있다. 전체 수는 `replyCount`, 나머지는 `listCommentReplies`) | `listComments`(`CommentThread.replies`) | D-106 |
| 워크스페이스당 위키 페이지 | 2,000 | 그 워크스페이스의 살아 있는 + **휴지통** 페이지 | `createWikiPage` | `listWikiPages`·`listWikiTrash` | D-123(FR-355) — 카드 W4 |
| 위키 페이지 깊이 | 10(루트 = 1) | 결과 트리에서 가장 깊은 페이지의 깊이(옮기는 하위 트리 포함) | `createWikiPage`, `moveWikiPage`(복원은 거부하지 않고 원래 부모 대신 루트로 — FR-354) | (트리 모양) | D-123(FR-355) — 카드 W4 |
| 페이지당 위키 파일 | 100 | 그 페이지의 삭제되지 않은 위키 파일 | `uploadWikiPageFile` | `listWikiPageFiles` | D-123(FR-355) — 카드 W7 |
| 타임라인 의존성 간선 | 5,000 | 한 응답에 담는 간선 — 응답에 담긴 Task 사이의 간선을 의존성 `id` 순으로(`warnings` 는 담긴 간선에서만 계산) | (거부 없음 — **응답 상한**, `truncated`) | `getTimeline`(`Timeline.dependencies`·`warnings`) | D-069 |

- 프로젝트 구성원은 같은 워크스페이스의 구성원이어야 하므로(D-019 복합 FK) 프로젝트 구성원 1,000 은 워크스페이스 구성원 1,000 의 부분집합이라
  실제로는 넘을 수 없다 — 그래도 검사(`addProjectMember`·`addProjectMembersFromTeam` 의 422)는 방어적으로 둔다.
- **보관분은 상한이 없다 — 위험 수용**(D-049): 보관된 항목을 함께 보는 목록(`includeArchived=true`·`archived=true` 로 보는 상태·필드·옵션·
  마일스톤)은 보관이 쌓인 만큼 커질 수 있다. 실사용 규모에서는 문제가 되지 않는다고 보고 받아들였으며, 필요해지면 P2 에서 페이지네이션을 둔다.
  (하위 Task·대댓글·의존성은 응답 배열을 묶으려고 보관·삭제된 것까지 센다 — 위 표.)
- 상한은 오퍼레이션 설명에도 적혀 있다 — 계약과 이 표가 다르면 계약이 정본이다.
- **첨부 바이트 한도는 설정할 수 있다(D-148)** — 개수 상한과 달리 파일 하나의 상한과 워크스페이스 첨부 용량은 서버 값(기본 20MB·2 GiB)을 상한으로
  워크스페이스(`updateWorkspace` — OWNER·ADMIN)와 프로젝트(`updateAdminProjectAttachmentLimit` — 시스템 관리자, Task·댓글 첨부만)가 낮출 수 있다.
  유효 값은 Task·댓글 `min(서버, 워크스페이스 ?? 서버, 프로젝트 ?? 서버)`, 위키 `min(서버, 워크스페이스 ?? 서버)`, 용량 `min(서버, 워크스페이스 ?? 서버)`
  이고 업로드 때마다 다시 깎는다(`getProjectAttachmentLimits`·`getWorkspaceAttachmentLimits`). 상위 값을 어기는 저장은 422 `LIMIT_EXCEEDED` 에
  `fieldErrors`(`OUT_OF_RANGE`)를 담는다(어느 필드가 어겼는지). 새 오류 코드는 없다.

## 5. 낙관적 잠금 — `version` (D-009 + D-041 C-01 + D-042)
- **`version` 을 가진 리소스**(응답에 항상 포함): workspaces, projects, tasks, workflow_statuses, custom_field_definitions, custom_field_options,
  milestones, task_comments(D-009) + **users(`CurrentUser`), teams, workspace_members, project_members, project_settings(`WorkflowTransitionConfig`)**(D-041 C-01).
- **본문에 `version` 필수**: 모든 `PATCH`, `PUT /tasks/{taskId}/participants`, `PATCH …/status`, `PATCH …/schedule`, `PUT …/workflow-transitions`,
  모든 `…/archive`·`…/restore`, `archiveWorkflowStatus`. `DELETE /comments/{commentId}` 는 본문을 쓰지 않으므로 **쿼리** `?version=`.
- **`version` 을 받지 않는 변경**(근거): 생성 요청 전부 / 구성원·팀 구성원 **추가·제거**(관계 생성·삭제 — 대상 행의 상태와 무관, `team_members` 에는 version 없음)
  / 의존성·마일스톤 연결 **추가·삭제**(증분 연산 — 잃어버릴 동시 변경이 없다) / 알림 읽음 / 첨부 삭제 / 비밀번호 변경(프로필 필드가 아님).
- 불일치 → 409 `VERSION_CONFLICT` + `currentVersion`. 프런트는 최신 데이터를 다시 받아 "내 변경 다시 적용 / 버리기"를 고르게 한다(D-009, FR-345).
- **보관·복원은 멱등**: 이미 그 상태면 변경 없이 200(그때는 version 검사도 하지 않는다 — 목표 상태가 이미 이뤄졌으므로).
- **정렬 위치(`position`)**: 상태·필드·옵션의 `position` 은 활성 형제들 사이의 목표 위치(0부터)다. 하나를 옮기면 서버가 나머지 형제의 `position` 을
  다시 매기지만 **그들의 `version` 은 바뀌지 않는다**(위치는 형제 간 version 보호 대상이 아님).
  활성 형제의 `position` 은 늘 0..n-1 이다 — 만들기·옮기기뿐 아니라 **상태·필드·옵션을 보관할 때도 남은 활성 항목의 위치를 0..n-1 로 다시 매긴다**
  (이때도 형제의 `version` 은 그대로). 목표 위치가 활성 개수를 넘으면 맨 뒤, 복원한 필드는 활성 필드의 맨 뒤로 간다. 예외: **보관된 옵션의
  `position` 수정은 형제를 다시 매기지 않는다** — 그 옵션의 값만 바뀐다(보관된 항목은 목록에서 활성 항목 뒤에 놓일 뿐이다 — D-061·D-062).

## 6. 날짜·시간·"오늘" (D-007, D-026a)
- 날짜 `YYYY-MM-DD`(`format: date`), 타임스탬프 ISO-8601 UTC `Z`(`format: date-time`). DATETIME 사용자 정의 필드 입력은 `Z` 형식만이고
  **소수 초는 최대 6자리**(마이크로초 — DB `DATETIME(6)`). 7자리 이상은 400 `VALIDATION_FAILED`(`INVALID_FORMAT`) — 반올림·절삭하지 않고
  거부한다(D-048 A-19).
- "오늘"은 **요청한 사용자의 시간대**(`CurrentUser.timeZone`, 기본 `Asia/Seoul`) 기준이다.
  - 지연(`overdue`) = `dueDate < 오늘` 이고 카테고리가 DONE·CANCELLED 아님.
  - 마감 임박(`dueSoon`) = **오늘부터 3일 이내**(D-026a): `오늘 ≤ dueDate ≤ 오늘 + dueSoonDays`(경계 포함, 기본 3 — 서버 설정, `DashboardOverview.dueSoonDays`),
    DONE·CANCELLED 아님. 둘은 동시에 true 가 되지 않는다.
- 진행률 `TaskCounts.progress` = `done ÷ (total − cancelled)`(0~1 비율), 분모 0 이면 null(화면 "—", A-08). 완료와 취소를 섞지 않는다(D-015).

## 7. 요청 본문 규칙
- 요청 스키마는 `additionalProperties: false` — 알 수 없는 필드는 400 `VALIDATION_FAILED`(`UNKNOWN_FIELD`).
  Spring Boot 기본(`FAIL_ON_UNKNOWN_PROPERTIES=false`)과 다르므로 백엔드가 켜야 한다.
- **JSON 타입은 계약 그대로만 받는다(D-063)**: 문자열 ↔ 숫자·불리언(`"0"`, `"true"`), 숫자 → 문자열(`123`), 소수 → 정수(`0.9`, `1.0`),
  숫자 → enum(서수), 공백 문자열 → null 은 모두 400 `VALIDATION_FAILED`(`INVALID_FORMAT`; enum 의 허용 목록 밖 문자열은 `INVALID_VALUE`).
  오류 위치는 그 속성 경로(`version`, `settings.decimalPlaces` …). 한 요청의 Jackson 단계 오류는 하나만 알린다.
- **문자열에 짝 없는 서로게이트(U+D800~U+DFFF 단독 — JSON 의 `\ud800` 같은 이스케이프)는 400 `VALIDATION_FAILED`(`INVALID_FORMAT`)(D-080)** —
  저장하면 드라이버가 `?` 로 바꿔 조용히 다른 값이 되기 때문이다(보안 검토 P6-S-06). 본문의 모든 문자열 값(사용자 정의 필드 값·비밀번호 포함)에
  적용하고, 오류 위치는 그 속성 경로다.
- **쿼리 불리언도 `true`·`false`(소문자 그대로)만 받는다(D-069)** — 모든 오퍼레이션(`archived`·`includeArchived`·`unassigned` …): `yes`·`on`·`1`·`TRUE` 등 그 밖의 값, 빈 값(`?archived=`), 값 없는 이름(`?archived`)은 400 `VALIDATION_FAILED`(`INVALID_FORMAT`, 위치 = 파라미터 이름). 같은 파라미터를 두 번 주면 첫 값을 쓴다. 정수·날짜·UUID 쿼리도 같은 원칙이다(§4 — D-086).
- **날짜·시각 범위(D-063)**: 본문의 날짜(`YYYY-MM-DD`)·시각(UTC `Z`) 입력은 **1000-01-01 ~ 9999-12-31**(시각은 `23:59:59.999999Z` 까지)만 받는다 —
  범위 밖 400 `OUT_OF_RANGE`, 윤초(`:60`)·`24:00`·4자리가 아닌 연도·시각이 붙은 날짜 400 `INVALID_FORMAT`(형식 검사가 범위보다 먼저).
  값을 조용히 바꾸지 않는다. 쿼리 날짜(`dueBefore`·`dueAfter`)도 같은 판정이다(D-086 — 범위 검사를 빼 두었더니 연도 10000 이상에서 필터가 뒤집혔다, §4).
- **불변 필드는 수정 스키마에 없다**: 사용자 정의 필드 `fieldKey`·`fieldType`(D-021), 상태 `category`(D-015a), Task `projectId`. 보내면 400(`UNKNOWN_FIELD`).
- **생성 때 서버가 정하는 값은 생성 스키마에 없다**: 마일스톤 `status` — 새 마일스톤은 항상 `OPEN` 으로 시작한다(D-048 A-18). 보내면 400(`UNKNOWN_FIELD`),
  완료는 `PATCH /milestones/{milestoneId}` 의 `status`.
- `PATCH`: 생략 = 그대로, nullable 필드의 `null` = 비움. `version` 외에 바꿀 필드가 하나 이상(`minProperties`).
- 응답 필드는 required + nullable(D-028) — 클라이언트(Zod)는 `.optional()` 이 아니라 `.nullable()`.
- 생성(201)은 만든 리소스 표현을 본문으로 돌려준다(`Location` 헤더는 쓰지 않는다).
- 문자열 길이 상한(계약 = DB 명세, §18): 표시 이름 50, 워크스페이스·팀·프로젝트·마일스톤 이름 100, 워크스페이스·팀 설명 1,000, 프로젝트 설명 5,000,
  마일스톤 설명 2,000, Task 제목 200·설명 20,000, 댓글 10,000, 상태 이름 50, 필드 이름·옵션 라벨 100, 검색어 100.

## 8. 보관(Archive)·권한 요약
- 보관 가능한 리소스는 `archived`(편의) + `archivedAt` 을 함께 준다. Task 는 `archivedBy`·`archivedViaParent` 도(D-018).
- 보관된 프로젝트·Task·마일스톤은 읽기 전용 → 쓰기 409(`PROJECT_ARCHIVED`·`TASK_ARCHIVED`·`MILESTONE_ARCHIVED`). 보관된 상태 수정 409 `STATUS_ARCHIVED`,
  보관된 필드 자신·그 옵션의 수정(필드 수정, 옵션 추가·수정·보관) 409 `CUSTOM_FIELD_ARCHIVED`(원칙 ③ — 보관된 리소스 자신 또는 그것을 담은
  상위의 수정, D-049). 보관된 상태·필드·옵션을 다른 쓰기에서 **지정·참조**하면 422(`INVALID_STATUS`·`CUSTOM_FIELD_NOT_IN_PROJECT`·
  `CUSTOM_FIELD_OPTION_INVALID` — 원칙 ④). 옵션은 **새로** 지정할 때만이다 — 그 Task 가 이미 가진 보관 옵션은 유지된다(§9, D-062).
- 권한(D-013·D-013a·D-044·D-047): Task 보관·복원 = `MEMBER` 이상(VIEWER 403). 프로젝트·상태·필드/옵션·마일스톤 보관 = `MANAGER`.
  마일스톤 생성·수정(완료 포함)·보관·복원 = `MANAGER`, Task 연결·해제 = `MEMBER` 이상. 다른 마일스톤에 이미 연결된 Task 를 연결하면
  409 `TASK_ALREADY_IN_MILESTONE` — 자동으로 옮기지 않는다(먼저 해제, D-047). TEAM 워크스페이스의 `MEMBER` 도 프로젝트 생성(생성자 = 소유자 + MANAGER).
  첨부: Task 첨부 업로드 `MEMBER` 이상, 댓글 첨부는 그 댓글 작성자(VIEWER 포함), 삭제는 업로더 또는 `MANAGER`.
- **삭제 재요청(D-048 A-17)** — 의도된 차이다:
  - 이미 삭제된 **댓글** `DELETE` = **204**(멱등). 삭제된 댓글은 대댓글을 지키려고 목록에 자리 표시(`deleted=true`, `body=null`)로 계속
    보이는 리소스라, 다시 지워도 목표 상태가 이미 이뤄진 것으로 본다(`version` 검사도 하지 않는다).
  - 이미 삭제된 **첨부** `DELETE` = **404**. 삭제된 첨부는 목록·미리보기·다운로드 어디에도 나오지 않아 없는 리소스와 같다.
- **프로젝트 소유자 불변식(D-019b)**: 소유자는 항상 명시적 MANAGER. 강등·제거 → 422 `PROJECT_OWNER_NOT_MANAGER`, 먼저
  `PATCH /projects/{projectId}` 의 `ownerId` 로 다른 MANAGER 에게 넘긴다(이 불변식이 "명시적 MANAGER 최소 1명"을 보장 — `LAST_MANAGER_REQUIRED` 없음).
- **구성원 제거(D-019a·D-041 P-03)**: 같은 트랜잭션에서 보관된 Task 를 포함해 담당 해제 → 참여 삭제 → 그 사람을 가리키는 USER 필드 값 삭제 → 멤버십 삭제.
  워크스페이스 구성원 제거는 모든 프로젝트에 같은 절차 + 팀 구성원 삭제. 역할이 VIEWER 로 바뀌면 담당 해제(D-044).
- **범위 밖**: 워크스페이스 보관(P2 — D-018a), 팀 삭제·보관(D-044), 저장된 뷰 `project_views`(P1/P2 — D-041 C-05), 칸반 수동 순서(P1 — D-041 C-02).

## 9. 사용자 정의 필드 값 (D-021·D-021b·D-049·D-050·D-060·D-062)
값은 **`fieldType` 판별 유니온**이다(`oneOf` + `discriminator`). 응답은 값이 있는 **활성** 필드만 담고(`value` 는 null 아님), 요청은 보낸 필드만 바꾼다.

```json
// 응답 (Task.customFieldValues / TaskListItem.customFieldValues)
[{"fieldId": "0192f1a0-…", "fieldKey": "story_points", "fieldType": "NUMBER", "value": 5},
 {"fieldId": "0192f1a0-…", "fieldKey": "reviewer", "fieldType": "USER", "value": "<userId>", "user": {"id": "<userId>", "displayName": "길동"}}]

// 요청 (CreateTaskRequest / UpdateTaskRequest .customFieldValues) — null 은 값 삭제
[{"fieldId": "0192f1a0-…", "fieldType": "MULTI_SELECT", "value": ["<optionId>", "<optionId>"]},
 {"fieldId": "0192f1a0-…", "fieldType": "TEXT", "value": null}]
```

- `fieldType` 이 정의와 다르면 422 `CUSTOM_FIELD_TYPE_MISMATCH`. 필수 검증은 생성 때와, 수정 요청에 `customFieldValues` 가 있을 때만(D-021).
- `fieldId` 가 이 프로젝트의 **활성** 필드가 아니면(없음·다른 프로젝트·보관됨) 422 `CUSTOM_FIELD_NOT_IN_PROJECT` — 보관된 필드에 값을 쓰는
  것도 이것이다(다른 쓰기에서 보관된 필드를 참조 — 원칙 ④, D-049).
- **보관된 옵션 판정**(D-062): SINGLE_SELECT·MULTI_SELECT 값의 옵션은 "그 필드의 활성 옵션 + **그 Task 가 이미 가진** 옵션" 안에 있어야 한다.
  보관된 옵션을 **새로** 지정하면 422 `CUSTOM_FIELD_OPTION_INVALID`, 이미 가진 보관 옵션은 다시 보내도 그대로 둘 수 있다 — 예: 보관된 옵션
  값을 가진 MULTI_SELECT 에 옵션 하나를 더할 때 보관된 옵션을 먼저 빼지 않아도 된다. 한 번 뺀 보관 옵션은 다시 고를 수 없다(이제 새 지정이므로).
  다른 필드의 옵션·없는 옵션은 언제나 422. 판정 근거는 서버에 저장된 값이다(계약 `archiveCustomFieldOption` "새로 선택할 수 없고 저장된 값의
  표시는 유지" 의 정밀화 — D-021).
- 오류 위치(`fieldErrors[].field`)는 이 프로젝트의 필드(보관 포함)면 `customFieldValues.<fieldKey>`, 이 프로젝트에서 해석되지 않는 필드(없음·
  다른 프로젝트)면 `customFieldValues.<제출한 fieldId>`(D-050, §2.1). 예: 다른 프로젝트의 필드 ID 를 보내면 422 `CUSTOM_FIELD_NOT_IN_PROJECT` +
  `field = customFieldValues.<그 ID>`(그 필드의 `fieldKey` 는 드러나지 않는다), 보관된 이 프로젝트 필드면 같은 코드 + `customFieldValues.<fieldKey>`.
  **400 `VALIDATION_FAILED`**(값 형식·길이·범위·개수·중복)는 프로젝트 접근 확인 전에 판정하므로 이 프로젝트의 필드여도 항상
  `customFieldValues.<제출한 fieldId>` 다. 항목에 `fieldId` 가 없거나 UUID 형식이 아니거나 알 수 없는 속성이 있으면 가리킬 필드가 없으므로
  배열 경로 `customFieldValues[<i>].fieldId`·`customFieldValues[<i>].<속성>` 이다(D-057·D-060).
- **422 와 함께 오는 `fieldErrors[].code`**(D-060 보완): `CUSTOM_FIELD_REQUIRED` → `REQUIRED`, 나머지 4종(`CUSTOM_FIELD_NOT_IN_PROJECT`·
  `CUSTOM_FIELD_TYPE_MISMATCH`·`CUSTOM_FIELD_OPTION_INVALID`·`CUSTOM_FIELD_VALUE_INVALID`) → `INVALID_VALUE`. 화면 문구는 문제의 `code` 로 정하고
  이 값에 기대지 않는다.
- **응답 순서**(D-062): `customFieldValues` 는 값이 있는 활성 필드만 필드 `position` → `id` 순, MULTI_SELECT 의 `value` 는 필드 정의의 `options`
  와 같은 순서(활성 옵션 먼저 → `position` → `id` — 이미 가진 보관 옵션은 뒤에 남는다). 필드 정의의 `options` 도 활성 먼저 → `position` → `id`(§4).
- NUMBER: JSON number, **유효 숫자 15자리 이하·소수점 이하 9자리 이하**(D-021b) — 넘으면 400 `VALIDATION_FAILED`(`OUT_OF_RANGE`). 서버는 BigDecimal 로 파싱.
  **응답은 지수 표기 없이 끝의 0 을 지운** JSON number 다 — 저장값 `5.000000000`(`DECIMAL(38,9)`) → `5`, `-0.000000001` 은 `-1E-9` 가 아니라
  그대로(D-062). 같은 수로의 제출(`5` = `5.0`)은 변경이 아니다(활동 이력·`version` 없음 — D-055).
- DATETIME: UTC `Z` 만, **소수 초 최대 6자리**(D-048 A-19) — 넘으면 400 `VALIDATION_FAILED`(`INVALID_FORMAT`).
- MULTI_SELECT 를 모두 비우려면 빈 배열이 아니라 `null`. USER 값은 프로젝트의 명시적 구성원(아니면 422 `CUSTOM_FIELD_VALUE_INVALID`).
- 필드 정의의 `settings`(`multiline`, `decimalPlaces`)는 **표시 힌트**일 뿐 값 검증·저장에 영향이 없다. 수정(`updateCustomField`)의 `settings` 는
  **키 단위 병합**이다 — 보낸 키만 바뀌고 보내지 않은 키는 그대로, `settings: {}` 는 변경 없음(`decimalPlaces: null` 은 "입력값 그대로"로). 응답의
  `settings` 는 두 키 `multiline`·`decimalPlaces` 를 항상 담는다(해당 유형이 아닌 키는 null — D-062).

## 10. 첨부 (D-025·D-012a·D-044·D-048·D-050)
- 업로드: `multipart/form-data` 의 `file` 파트 1개, **CSRF 는 헤더로만**. 파일 ≤ 20MB(정확히 20MB 허용, 초과 413 `PAYLOAD_TOO_LARGE`).
  판별한 `contentType` 은 최대 127자(D-041 C-07).
- **빈 파일(0바이트)은 400 `VALIDATION_FAILED`**(field `file`, `REQUIRED`) — 저장되는 첨부는 항상 `sizeBytes ≥ 1`(D-048 A-20).
- **파일명 정규화**(D-048 A-20·D-050) — 파트의 파일명을 `fileName`(표시·다운로드 이름)으로 저장하기 전에, 그리고 확장자 검사보다 먼저:
  ① 유니코드 NFC ② 경로 구분자(`/`·`\`), 제어 문자(유니코드 Cc), **서식 문자(유니코드 Cf — 양방향 재정의 U+202A–U+202E·U+2066–U+2069,
  영폭 문자 등)** 제거 — 오른쪽→왼쪽 재정의(RTLO)로 `….pdf` 처럼 보이게 한 `….exe` 같은 확장자 위장을 막는다 ③ 앞뒤 공백 제거
  ④ 비면 400 `VALIDATION_FAILED`(field `file`, `INVALID_VALUE`) ⑤ 255자(코드 포인트)를 넘으면 **확장자를 보존해** 기본 이름 쪽을 잘라 255자로
  (확장자 = 마지막 `.` 부터, 맨 앞 `.` 은 확장자가 아님 — 세부는 계약 `uploadTaskAttachment`). **저장 키는 파일명과 무관**한 서버 생성 UUID 경로다(D-025).
- **형식 이중 검사**(D-025·D-050) — 셋 다 만족해야 하고 하나라도 어기면 **415 `FILE_TYPE_NOT_ALLOWED`**:
  1. **바이트로 판별한** 형식이 허용 목록(PNG·JPEG·GIF·WebP·PDF·TXT·CSV·DOCX·XLSX·PPTX·ZIP)에 있다 — 클라이언트의 Content-Type 은 믿지 않는다.
  2. 정규화한 파일명의 **확장자가 거부 목록에 없다**: `exe` `msi` `bat` `cmd` `com` `scr` `ps1` `sh` `js` `mjs` `jar` `apk` `app` `dmg` `pkg` `vbs`
     `wsf` `html` `htm` `xhtml` `svg` 등(전체 목록은 서버 설정).
  3. **확장자가 판별 형식과 맞는다**: `png`=PNG, `jpg`·`jpeg`=JPEG, `gif`=GIF, `webp`=WebP, `pdf`=PDF, `docx`=DOCX, `xlsx`=XLSX, `pptx`=PPTX,
     `zip`=ZIP(ZIP 바이트라도 `.zip` 만 — `.jar`·`.apk` 거부), 텍스트 바이트는 `txt`(→ `text/plain`)·`csv`(→ `text/csv`). 대소문자는 구분하지
     않고, 확장자가 없으면 맞지 않는 것으로 본다.
  - 서버는 압축을 풀지 않는다(ZIP·OOXML 의 내용물은 검사하지 않음). 운영 악성 파일 검사는 ADR-008(운영 과제). Phase 6 보안 검토 항목.
- 개수 상한(§4.1): Task 하나의 첨부(댓글 첨부 포함) 100개, 댓글 하나의 첨부 10개, 그리고 워크스페이스 첨부 용량(기본 2 GiB — 보관된
  프로젝트 포함, 삭제된 첨부 제외, **위키 파일도 같은 용량에 든다** — 카드 W7) → 넘으면 422 `LIMIT_EXCEEDED`(같은 코드 — D-092). 올리기 한도 `attachment-upload:user` 10회/1분(§1.3)은 그 뒤 429.
- 미리보기(`…/preview`): 래스터 이미지(PNG·JPEG·GIF·WebP)만, 그 외 422 `PREVIEW_NOT_SUPPORTED`. 헤더 `Content-Disposition: inline; filename*=UTF-8''…`,
  `X-Content-Type-Options: nosniff`, `Content-Security-Policy: sandbox; default-src 'none'`, `Cache-Control: private, no-store`.
- 다운로드(`…/download`): `Content-Disposition: attachment; filename*=UTF-8''…` + 같은 보안 헤더. 보관된 Task 의 첨부도 미리보기·다운로드 가능.
- 권한은 매 요청 검사(읽을 수 없으면 404). 저장 경로·저장 키는 응답에 없다.

## 11. 활동 이력 — `TaskActivity` (D-027·D-044)
- `type`(CREATED·UPDATED·ARCHIVED·RESTORED·DEPENDENCY_ADDED/REMOVED·ATTACHMENT_ADDED/DELETED) + `field`(UPDATED 일 때) + **`cause`**.
- `cause` 로 사용자 직접 변경(`USER`)과 시스템 연쇄 변경(`MEMBER_REMOVED`, `ROLE_CHANGED`, `STATUS_ARCHIVED`, `PARENT_ARCHIVED`, `PARENT_RESTORED`, `SUBTASK_ROLLUP` — 요약 날짜 집계, D-129·WBS-06)을
  구분한다. 연쇄 변경의 `actor` 는 그 연쇄를 일으킨 사용자다.
- `oldValue`/`newValue` 는 그 시점의 **표시용 스냅샷**(형식은 계약의 `TaskActivity` 설명 표). **Task 설명(`DESCRIPTION`) 변경은 둘 다 null** —
  "변경됨"만 남긴다(D-044).

## 12. 확장 필드
- `x-taskflow-status`: `planned`(아직 구현 안 됨 — 지금은 0개) | `implemented`(백엔드에 실제 매핑됨 — Phase 2~7 의 89개와 위키 15개(W14 확인), WBS 2개, 시스템 관리 `listAdminProjects` 1개 — D-147). 백엔드 계약 테스트가 ① 구현 엔드포인트 ⊆ 계약,
  ② `implemented` ⊆ 실제 매핑, ④ 백엔드 오류 enum = 계약 `ErrorCode` 를 강제한다(D-028). 오퍼레이션을 구현해 통합 테스트까지 통과한 작업만
  같은 변경에서 `implemented` 로 바꾼다.
- `x-taskflow-phase`: 그 오퍼레이션을 처음 구현하는 단계(1~8, `implementation-plan.md`). **9 는 v1.0(D-120) 뒤 기능**이다 — 지금은 위키 15개(tag `wiki`,
  D-127 — 구현 계획 §5H 의 카드 W4~W7 이 구현했다)와 WBS `moveTask`·`getTaskTree`(tag `task`, D-131 — 카드 WBS-05 `b5a7171` 이 `moveTask` 를, WBS-08 `ff0959b` 이 `getTaskTree` 를 더했다), 시스템 관리 `listAdminProjects`(tag `project`, D-147 — §3.1). 일부 파라미터·필드가 더 늦게 완성되면 오퍼레이션 설명에 적었다
  (예: `listTasks` 의 필터·정렬은 Phase 5, Task 의 `customFieldValues` 는 Phase 4).

## 13. 계약 검증 방법
저장소 루트에 `package.json`·`node_modules` 를 만들지 않도록 **저장소 밖(스크래치) 디렉터리**에서 실행한다.

```bash
REDOCLY_TELEMETRY=off npx --yes @redocly/cli@2.71.0 lint <repo>/contracts/openapi.yaml
npx --yes openapi-typescript@7.13.0 <repo>/contracts/openapi.yaml -o <scratch>/schema.d.ts
```

마지막 실행(2026-10-25, P0-T08-API + D-049·D-050 판)의 실제 결과: Redocly **오류 0 · 경고 1**(`info-license` — 비공개 로컬 프로젝트라 라이선스가
정해지지 않았다. 임의로 정하지 않고 경고로 둔다 — 2026-11-22 MIT 로 정해 `info.license` 를 넣었고 경고 0, D-120), openapi-typescript **생성 성공**(종료 코드 0). 스크래치 규칙 검사(아래 (1), P0-T05 스크립트
재사용) 위반 0 — 오퍼레이션 88(원본 48 + 추가 40), `ErrorCode` 54. P0-T08-API 수정 전 판과의 비교 검사: `ErrorCode` 이름·순서 동일, HTTP 상태는
`CUSTOM_FIELD_ARCHIVED` 422→409 **1건만** 다름(D-049), 오퍼레이션·operationId·메서드/경로·`x-taskflow-*`·`security`·파라미터 동일, 구조 변경은
`CreateMilestoneRequest`(`status` 제거)·`DateTimeCustomFieldValueInput`(소수 초 6자리 패턴), 422 응답 추가 5건(`LIMIT_EXCEEDED`), 422 응답 제거
2건(`updateCustomFieldOption`·`archiveCustomFieldOption` — 유일한 코드였던 `CUSTOM_FIELD_ARCHIVED` 가 409 로 옮겨감), `LIMIT_EXCEEDED` 선언
17개 오퍼레이션. 생성 타입 TypeScript 6.0.3 `--strict` 컴파일 통과(`Record<ErrorCode, …>` 54개 소진, `CreateMilestoneRequest` 에 `status` 를 넣으면
컴파일 오류, 새 422 응답 타입 존재 — 같은 검사를 수정 전 판에 돌리면 실패함을 확인). P0-T05 작성 중에는 추가로 스크래치에서
(1) 원본 §9 48개 경로 전부 존재, 오퍼레이션마다 `operationId`·단일 모듈 태그·`summary`·`x-taskflow-*`·명시적 `security`,
변경 요청의 CSRF, 본문 오퍼레이션의 400/415, 경로 ID 의 404, 모든 응답 속성 required(D-028), 요청 스키마 `additionalProperties: false`,
PATCH/PUT/보관·복원 본문의 `version` 필수, 응답 설명에 적힌 코드가 `ErrorCode` 에 있고 그 HTTP 상태와 일치하는지, `ErrorCode` 표 행 = enum 을 검사했고
(2) 생성 타입을 TypeScript 6.0.3 `--strict` 로 컴파일해 판별 유니온 좁히기·`Record<ErrorCode, …>` 소진 매핑을 확인했다(스크래치 전용 — 저장소에 두지 않음).

후속 게이트: 백엔드 `ContractDriftTest`(D-028 ①②④), 프런트 `gen:api`(`openapi-typescript` 생성 → typecheck).

## 14. 변경 절차
1. 변경 제안(이유·영향 오퍼레이션·호환성) → **Queen 승인**. 교차 결정이 바뀌면 결정 로그부터.
2. `contracts/openapi.yaml` 수정 → §13 검증 두 개를 다시 실행(오류 0).
3. **같은 변경 묶음에서** 백엔드(DTO·오류 enum·매핑) → 프런트(`gen:api`·`Record<ErrorCode, …>` 메시지·화면) → 테스트를 함께 갱신(D-028).
   `ErrorCode` 를 바꾸면 백엔드 enum 과 프런트 매핑이 테스트·타입 검사로 즉시 깨지므로 반드시 함께 바꾼다.
4. 원본 §9 대비 변경이면 §15 표, 오류 코드 이름을 바꾸면 §16 표, 새 규칙이면 §17 을 고친다.
5. 구현이 끝난 오퍼레이션만 `x-taskflow-status: implemented` 로 바꾼다(미구현을 완성으로 보고하지 않는다).

## 15. 원본 §9 대비 변경 목록 (Queen 승인 대상)
경로는 원본 그대로 두었다(기본 경로 `/api/v1` 은 `servers`). 아래는 **추가**와 원본 오퍼레이션의 **변경·구체화**다. v1.0 뒤 위키 15개(Phase 9)는 원본 §9 와
관계없는 새 기능이라 이 목록에 넣지 않고 §17.5 에 둔다.

### 15.1 추가한 오퍼레이션 (41)

| # | 메서드·경로 | operationId | Phase | 이유 |
|---|---|---|---|---|
| 1 | `PATCH /auth/me` | updateCurrentUser | 2 | 화면 17: 표시 이름·언어(locale)·시간대 저장(FR-312·FR-322, D-007) |
| 2 | `POST /auth/me/password` | changePassword | 2 | 화면 17: 로그인 상태 비밀번호 변경(FR-311, A-29) |
| 3 | `GET /workspaces/{workspaceId}` | getWorkspace | 2 | 화면 6: 워크스페이스 상세(FR-004) |
| 4 | `PATCH /workspaces/{workspaceId}` | updateWorkspace | 2 | 화면 6: 이름·설명 수정(FR-005) |
| 5 | `GET /workspaces/{workspaceId}/members` | listWorkspaceMembers | 2 | 화면 6 구성원 목록, 프로젝트 구성원 추가 후보 |
| 6 | `POST /workspaces/{workspaceId}/members` | addWorkspaceMember | 2 | 가입된 사용자를 이메일로 추가 — 초대 메일 없음(FR-006, D-013a) |
| 7 | `PATCH /workspaces/{workspaceId}/members/{userId}` | updateWorkspaceMember | 2 | 역할 변경(FR-007) |
| 8 | `DELETE /workspaces/{workspaceId}/members/{userId}` | removeWorkspaceMember | 3 | 구성원 제거·탈퇴 — 프로젝트 연쇄 처리가 있어 Phase 3(FR-008, D-019a) |
| 9 | `GET /workspaces/{workspaceId}/teams` | listTeams | 3 | 팀 목록·프로젝트의 선택적 팀(§6, FR-009) |
| 10 | `POST /workspaces/{workspaceId}/teams` | createTeam | 3 | 팀 생성(FR-009) |
| 11 | `PATCH /teams/{teamId}` | updateTeam | 3 | 팀 이름·설명 수정(삭제·보관은 범위 밖 — D-044) |
| 12 | `GET /teams/{teamId}/members` | listTeamMembers | 3 | 팀 구성원(§6 team_members) |
| 13 | `POST /teams/{teamId}/members` | addTeamMember | 3 | 〃 |
| 14 | `DELETE /teams/{teamId}/members/{userId}` | removeTeamMember | 3 | 〃 |
| 15 | `POST /projects/{projectId}/archive` | archiveProject | 3 | 프로젝트 보관(FR-029, D-018) |
| 16 | `POST /projects/{projectId}/restore` | restoreProject | 3 | 〃 복원 |
| 17 | `GET /projects/{projectId}/members` | listProjectMembers | 3 | 화면 8, 담당자·참여자·USER 필드 선택기(D-020) |
| 18 | `POST /projects/{projectId}/members` | addProjectMember | 3 | 구성원 추가(FR-025, E2E 4) |
| 19 | `POST /projects/{projectId}/members/from-team` | addProjectMembersFromTeam | 3 | 팀 구성원 일괄 추가(FR-032, AC-033, D-013 편의 기능) |
| 20 | `PATCH /projects/{projectId}/members/{userId}` | updateProjectMember | 3 | 역할 변경(FR-026) |
| 21 | `DELETE /projects/{projectId}/members/{userId}` | removeProjectMember | 3 | 구성원 제거(FR-027, D-019a·D-041 P-03) |
| 22 | `GET /projects/{projectId}/workflow-statuses` | listWorkflowStatuses | 3 | Task 폼·보드 열·필터의 상태 목록(FR-142) — Phase 3 부터 필요 |
| 23 | `POST /projects/{projectId}/workflow-statuses` | createWorkflowStatus | 4 | 워크플로 커스터마이징(§1.3-8, FR-145) |
| 24 | `PATCH /workflow-statuses/{statusId}` | updateWorkflowStatus | 4 | 이름·색·순서·기본 상태(FR-145·FR-146) |
| 25 | `POST /workflow-statuses/{statusId}/archive` | archiveWorkflowStatus | 4 | 대체 상태 지정 보관(D-015, FR-147) |
| 26 | `GET /projects/{projectId}/workflow-transitions` | getWorkflowTransitions | 4 | 전환 규칙 조회(D-015, FR-148) |
| 27 | `PUT /projects/{projectId}/workflow-transitions` | replaceWorkflowTransitions | 4 | 강제 여부(`enforceTransitions` — "프로젝트 설정", FR-030) + 허용 전환 전체 교체 |
| 28 | `POST /custom-fields/{fieldId}/restore` | restoreCustomField | 4 | 보관 필드 복원(FR-167, A-22) — 값이 보존되고 `fieldKey` 는 재사용 불가 |
| 29 | `POST /custom-fields/{fieldId}/options` | createCustomFieldOption | 4 | 화면 13 옵션 관리(FR-165) |
| 30 | `PATCH /custom-field-options/{optionId}` | updateCustomFieldOption | 4 | 〃 |
| 31 | `POST /custom-field-options/{optionId}/archive` | archiveCustomFieldOption | 4 | 〃 옵션 보관(D-021) |
| 32 | `GET /tasks/{taskId}/activities` | listTaskActivities | 6 | 화면 14 활동 이력(FR-282, D-027) — 기록은 Phase 3 부터 |
| 33 | `GET /tasks/{taskId}/dependencies` | listTaskDependencies | 5 | 화면 14 의존성 표시·삭제 대상 확인(D-022) |
| 34 | `PATCH /milestones/{milestoneId}` | updateMilestone | 5 | 마일스톤 수정·완료(FR-122) |
| 35 | `POST /milestones/{milestoneId}/archive` | archiveMilestone | 5 | 마일스톤 보관(FR-123, D-023 `archived_at`) |
| 36 | `POST /milestones/{milestoneId}/restore` | restoreMilestone | 5 | 〃 복원 |
| 37 | `DELETE /milestones/{milestoneId}/tasks/{taskId}` | unlinkMilestoneTask | 5 | Task 연결 해제(FR-124) |
| 38 | `GET /tasks/{taskId}/attachments` | listTaskAttachments | 6 | 화면 15 첨부 목록(FR-224) |
| 39 | `DELETE /attachments/{attachmentId}` | deleteAttachment | 6 | 첨부 삭제(FR-228, D-025 소프트 삭제) |
| 40 | `GET /notifications/unread-count` | getUnreadNotificationCount | 6 | 화면 16 알림 배지 — 60초 폴링을 가볍게(D-026, FR-287) |
| 41 | `GET /comments/{commentId}/replies` | listCommentReplies | 6 | 댓글 목록의 대댓글 응답 상한(보안 검토 P6-S-04) — 나머지 대댓글을 페이지로(D-080) |

v1.0 뒤에 더한 첨부 한도 오퍼레이션 셋(D-148 — `getProjectAttachmentLimits`·`getWorkspaceAttachmentLimits`·`updateAdminProjectAttachmentLimit`)은 원본 §9 와
관계없는 기능이라 위키·시스템 관리 목록(§3.1)처럼 이 표에 넣지 않는다.

### 15.2 원본 오퍼레이션의 변경·구체화

| 메서드·경로 | 변경·구체화 | 근거 |
|---|---|---|
| `GET /auth/csrf` | 응답 `{headerName, token}`(token = 쿠키와 같은 원문). 토큰은 헤더로만 | D-012, D-012a |
| `POST /auth/register` | 201 + 자동 로그인, 본문 `CurrentUser`. 비밀번호 정책 위반 400 | D-012 |
| `POST /auth/login` | 200 `CurrentUser`, 세션 ID·CSRF 토큰 교체 | D-012 |
| `POST /auth/logout` | 인증 불필요 공개 경로 — 204, 세션이 없어도 204(CSRF 는 필수) | D-012, D-048 A-03 |
| `GET /auth/me` | `locale`·`timeZone`·`personalWorkspaceId`·`version` 포함 | FR-304, D-041 C-01 |
| `POST /auth/password-reset/request` | 항상 202, 링크 토큰은 URL fragment, `reset:account` 는 가입 여부와 무관하게 정규화한 제출 이메일로 셈 | D-012, D-044, D-049 |
| `POST /auth/password-reset/confirm` | 204, 자동 로그인 없음, 모든 세션 무효화, 토큰 오류 400 | D-012 |
| `GET /workspaces` | 페이지 없이 `{items}`(PERSONAL 먼저 → 이름 → `id`), 최대 100건 | D-048 A-22·A-23 |
| `POST /workspaces` | TEAM 만 만든다(PERSONAL 은 가입 시 1개). 사용자당 소속 100개 상한 → 422 `LIMIT_EXCEEDED` | D-013, FR-001~003, D-048 A-23 |
| `GET /projects` | 페이지, 필터 `workspaceId`·`teamId`·`status`·`archived`·`q`, 항목마다 `taskCounts`(진행률 포함) | D-011, FR-022·FR-241 |
| `POST /projects` | 생성자 = 소유자 + 명시적 MANAGER, 기본 상태 4종 생성, 상태 기본 `ACTIVE` | D-013a, D-015, D-040 |
| `PATCH /projects/{projectId}` | `version` 필수, `ownerId` 로 소유권 이전(새 소유자는 명시적 MANAGER) | D-009, D-019b |
| `GET /projects/{projectId}/tasks` | 필터 `status` → **`statusId`**(+ `statusCategory`·`milestoneId`·`unassigned`·`archived`), `dueBefore`/`dueAfter` 경계 포함, `q` 는 제목만, 정렬 허용 목록, 응답 항목에 활성 필드 값 | FR-081~083, A-20 |
| `POST /projects/{projectId}/tasks` | 사용자 정의 필드 값은 `fieldType` 판별 유니온 배열(보관된 필드 → 422 `CUSTOM_FIELD_NOT_IN_PROJECT`), 참여자 최대 50(넘으면 400), 부모당 하위 Task 200(넘으면 422) | D-021, D-047, D-049 |
| `PATCH /tasks/{taskId}` | 상태·일정도 받는다(전용 API 와 같은 규칙 — 폼을 한 번에 저장), 참여자는 제외, 부모 변경 시 새 부모의 하위 Task 200 상한 | 화면 14, D-049 |
| `POST /tasks/{taskId}/archive`·`restore` | 본문 `version`, 멱등, MEMBER 이상, 하위 Task 연쇄 | D-009, D-013a, D-018 |
| `PUT /tasks/{taskId}/participants` | 본문 `{version, participantIds}`(최대 50, 중복 400), 응답 `Task` | D-020, D-047 |
| `GET /projects/{projectId}/board` | 열(활성 상태)·전환 규칙 포함, **응답 상한** 2,000 + `truncated`(데이터 상한 아님) | D-011, 요구사항 A-19, D-048 A-04 |
| `PATCH /tasks/{taskId}/status` | 본문 `{version, statusId}`, 응답 `Task` | D-015 |
| `GET /projects/{projectId}/timeline` | Task·의존성 간선·마일스톤·경고(`DEPENDENCY_SCHEDULE_CONFLICT`)·`today` 를 한 번에, Task **응답 상한** 2,000 + `truncated` | D-022, D-011, D-048 A-04 |
| `PATCH /tasks/{taskId}/schedule` | 본문 `{version, startDate, dueDate}` — 두 날짜 모두 필수(null = 비움) | D-022 |
| `POST /tasks/{taskId}/dependencies` | 경로 Task = 후행, 본문 `predecessorTaskId`, FS 만, Task 당 의존성 100(양쪽 검사, 넘으면 422) | D-022, A-37, D-049 |
| `DELETE /tasks/{taskId}/dependencies/{dependencyId}` | 경로 Task 가 선행·후행 어느 쪽이어도 된다 | 화면 14 |
| `GET`·`POST /projects/{projectId}/milestones` | 항목에 `taskCounts`(진행률), 생성 = MANAGER, `dueDate` 필수, 생성 요청에 `status` 없음(항상 `OPEN`), 활성 500개 상한 | D-013a, D-023, D-047, D-048 A-18·A-23 |
| `POST /milestones/{milestoneId}/tasks` | 본문 `{taskIds}`(여러 개), 다른 마일스톤에 연결된 Task 는 409 `TASK_ALREADY_IN_MILESTONE`(자동으로 옮기지 않음) | D-023, D-047 |
| `GET`·`POST /projects/{projectId}/custom-fields` | 옵션 포함, `includeArchived`, 활성 50개 상한 | D-021, D-021a |
| `PATCH /custom-fields/{fieldId}` | `fieldKey`·`fieldType` 불변(스키마에 없음), `version` 필수, 보관된 필드 수정 409 `CUSTOM_FIELD_ARCHIVED` | D-021, D-049 |
| `POST /custom-fields/{fieldId}/archive` | 본문 `version`, 멱등 | D-009, D-021 |
| `GET`·`POST /tasks/{taskId}/comments` | 최상위 댓글 페이지 + 각 댓글의 `replies`(최상위 댓글당 대댓글 500 — 넘는 답글 생성은 422) | D-024, D-049 |
| `PATCH`·`DELETE /comments/{commentId}` | 수정은 작성자만(`version`), 삭제는 작성자·MANAGER + 쿼리 `?version=`, 이미 삭제된 댓글 204(멱등) | D-009, D-024, D-048 A-17 |
| `POST /tasks/{taskId}/attachments`·`/comments/{commentId}/attachments` | multipart `file`, 형식 이중 검사(바이트 판별 + 확장자 — 위반 415 `FILE_TYPE_NOT_ALLOWED`), CSRF 헤더만, 빈 파일 400·파일명 정규화(Cc·Cf 제거), 개수 상한(Task 100·댓글 10) | D-025, D-012a, D-044, D-048 A-20·A-23, D-050 |
| `GET /attachments/{attachmentId}/preview`·`download` | 보안 헤더 명시, 미리보기는 래스터 이미지만(그 외 422) | D-025 |
| `GET /dashboard/overview` | `workspaceId` 범위, `today`·`dueSoonDays`·내 Task·전체 Task 집계(프로젝트별 진행률은 `GET /projects`) | FR-241 |
| `GET /dashboard/my-tasks` | `dueSoon` 필터(대시보드 마감 임박 목록), 기본 정렬 | FR-264, A-23 |
| `GET /dashboard/overdue` | `assigneeId` 로 "내 담당만" | FR-263, A-24 |
| `GET /dashboard/projects/{projectId}` | `taskCounts`(progress)·상태별·담당자별 집계 | FR-243, AC-243 |
| `GET /notifications` | `unreadOnly`, 접근을 잃은 프로젝트의 알림 제외, 정렬 `createdAt desc → id desc` 고정(`sort` 없음) | A-27, D-046, D-048 A-22 |
| `POST /notifications/{notificationId}/read`·`read-all` | 204, 멱등 | FR-286 |

## 16. 오류 코드 이름 대응표 — 다른 문서의 이름 → 정본 이름
정본은 `ErrorCode` enum 하나다(D-010·D-028). 요구사항·ADR·테스트 전략·첫 계약 초안이 쓰던 이름은 아래처럼 바꿔 쓴다. 결정 로그가 이름을 정한
코드 23개 중 22개(`VERSION_CONFLICT`·`CSRF_INVALID`·`TASK_ARCHIVED`·`PROJECT_OWNER_NOT_MANAGER` 등)는 그대로 썼고, `LAST_MANAGER_REQUIRED` 만 D-019b 에
따라 없앴다. 작업 카드가 정한 공통 코드(`AUTHENTICATION_REQUIRED`·`MALFORMED_REQUEST`·`PASSWORD_POLICY_VIOLATION` 등)도 그대로다.

### 16.1 다른 문서에서 쓰던 이름

| 쓰던 이름 | 쓰인 곳 | 정본 (HTTP) | 비고 |
|---|---|---|---|
| `CSRF_TOKEN_INVALID` | requirements-v1, acceptance-criteria, testing-strategy | `CSRF_INVALID` (403) | D-012a·백엔드 enum 의 이름 |
| `FILE_TOO_LARGE` | requirements-v1, acceptance-criteria, testing-strategy | `PAYLOAD_TOO_LARGE` (413) | 같은 의미 |
| `RESET_TOKEN_INVALID` | requirements-v1, acceptance-criteria | `PASSWORD_RESET_TOKEN_INVALID` (400) | 상태 400 은 같음 |
| `CUSTOM_FIELD_LIMIT_EXCEEDED` | requirements-v1, acceptance-criteria | `LIMIT_EXCEEDED` (422) | §4.1 의 모든 개수 상한 공용(D-048 A-23·D-049) |
| 보관된 필드에 **값을 쓸 때**의 `CUSTOM_FIELD_ARCHIVED`(409) | requirements-v1(FR-166·FR-168), testing-strategy | `CUSTOM_FIELD_NOT_IN_PROJECT` (422) | D-049 — 원칙 ④(다른 쓰기에서 보관된 필드 참조). `CUSTOM_FIELD_ARCHIVED`(409)는 보관된 필드 자신·옵션 수정 전용 |
| `CUSTOM_FIELD_IMMUTABLE`, `CUSTOM_FIELD_TYPE_IMMUTABLE` | requirements-v1, acceptance-criteria / testing-strategy | `VALIDATION_FAILED` (400, `UNKNOWN_FIELD`) | 수정 스키마에 `fieldKey`·`fieldType` 이 없다 |
| `STATUS_CATEGORY_IMMUTABLE` | requirements-v1, acceptance-criteria | `VALIDATION_FAILED` (400, `UNKNOWN_FIELD`) | D-015a — 수정 스키마에 `category` 없음 |
| `WORKSPACE_ARCHIVED` | requirements-v1, acceptance-criteria | (없음) | 워크스페이스 보관은 P2(D-018a) |
| `LAST_MANAGER_REQUIRED` | requirements-v1, acceptance-criteria, 첫 계약 초안 | `PROJECT_OWNER_NOT_MANAGER` (422) | D-019b — 도달 불가 코드 제거 |
| `COMMENT_PARENT_INVALID`, `COMMENT_DEPTH_EXCEEDED` | testing-strategy | `INVALID_PARENT_COMMENT` (422) | 부모가 삭제된 경우는 `COMMENT_DELETED`(409) |
| `FILE_EMPTY` | testing-strategy | `VALIDATION_FAILED` (400, field `file`, `REQUIRED`) | D-048 A-20 |
| `INVALID_SORT`, `INVALID_PAGE_REQUEST` | testing-strategy | `VALIDATION_FAILED` (400) | |
| `DEPENDENCY_SELF_REFERENCE` | testing-strategy | `DEPENDENCY_CYCLE` (422) | 자기 참조 = 길이 1 순환(D-022, AC-106). 원칙 ①과의 관계는 §17.3 E-3 |
| `DEPENDENCY_DUPLICATE` | testing-strategy | `DEPENDENCY_ALREADY_EXISTS` (409) | |
| `DEPENDENCY_CROSS_PROJECT` | testing-strategy | `TASK_NOT_IN_PROJECT` (422) | |
| AC-313 의 `VALIDATION_FAILED`(field `currentPassword`) | acceptance-criteria | `CURRENT_PASSWORD_MISMATCH` (400, field `currentPassword`) | 전용 코드 — 메시지를 구분하려고 |
| `ASSIGNEE_CHANGED`, `PARTICIPANTS_CHANGED` | ADR-010 | (오류 코드 아님) `TaskActivity.type = UPDATED` + `field = ASSIGNEE`/`PARTICIPANTS` | 활동 이력 표현 |
| `MEMBER_REMOVED` | ADR-011 | (오류 코드 아님) 감사 이벤트 이름은 계약 밖, 활동 이력에서는 `TaskActivity.cause = MEMBER_REMOVED` | |

같은 이름이지만 HTTP 상태를 확정한 것: `FILE_TYPE_NOT_ALLOWED` 415, `CUSTOM_FIELD_ARCHIVED` 409(D-049 — 보관된 필드 자신·옵션 수정 전용,
§17.2), `PASSWORD_RESET_TOKEN_INVALID` 400(테스트 전략의 "400/410" 중 400), `PREVIEW_NOT_SUPPORTED` 422. `CUSTOM_FIELD_VALUE_INVALID` 는
"USER 값이 프로젝트 구성원이 아님"으로 의미를 좁혔다 — 길이·개수·범위처럼 스키마로 표현되는 위반은 400 `VALIDATION_FAILED`.

**정본 이름은 이 대응표(§16.1·§16.2) 기준으로 확정됐다** — 정본은 `ErrorCode` enum 하나다(D-010·D-028). 다른 문서(요구사항·인수 기준·테스트
전략·ADR)에 표 왼쪽의 이름 — §16.2 의 첫 계약 초안 이름(`ALREADY_EXISTS`, `USER_NOT_IN_PROJECT`, `STATUS_NOT_IN_PROJECT`, `DEFAULT_STATUS_INVALID`,
`REPLACEMENT_STATUS_REQUIRED` 등) 포함 — 이 남아 있으면 오른쪽 정본 이름으로 바꾼다(요구사항·인수 기준·테스트 전략은 P0-T08 에서 정본 이름으로 갱신됐다). 같은 이름이라도 HTTP 상태는
이 계약의 `ErrorCode` 표가 정본이고, 같은 상황에 쓰는 코드도 이 계약을 따른다(예: 보관된 필드에 값 쓰기 — 요구사항의 409
`CUSTOM_FIELD_ARCHIVED` → 계약 422 `CUSTOM_FIELD_NOT_IN_PROJECT`, D-049).

### 16.2 첫 계약 초안(2026-10-25 09:28 판)에서 바뀐 이름 — 그 판으로 타입을 생성했다면 갱신

| 초안 이름 | 정본 |
|---|---|
| `ALREADY_EXISTS` | `MEMBER_ALREADY_EXISTS`(구성원) / `DEPENDENCY_ALREADY_EXISTS`(의존성) / `CUSTOM_FIELD_KEY_DUPLICATE`(필드 키) |
| `EMAIL_NOT_REGISTERED` | `USER_NOT_REGISTERED` |
| `USER_NOT_IN_WORKSPACE` | `NOT_WORKSPACE_MEMBER` |
| `USER_NOT_IN_PROJECT` | `ASSIGNEE_NOT_ALLOWED`(담당자) / `PARTICIPANT_NOT_ALLOWED`(참여자) / `CUSTOM_FIELD_VALUE_INVALID`(USER 값) |
| `STATUS_NOT_IN_PROJECT` | `INVALID_STATUS`(보관된 상태를 지정하는 경우도 포함 — 초안의 409 `STATUS_ARCHIVED` 일부를 흡수) |
| `DEFAULT_STATUS_INVALID` | `INVALID_DEFAULT_STATUS` |
| `REPLACEMENT_STATUS_REQUIRED` | `STATUS_REPLACEMENT_REQUIRED` |
| `LAST_MANAGER_REQUIRED` | (삭제) `PROJECT_OWNER_NOT_MANAGER` |
| 상태 변경 | `PASSWORD_POLICY_VIOLATION`·`PASSWORD_RESET_TOKEN_INVALID`·`CURRENT_PASSWORD_MISMATCH` 422→400, `CUSTOM_FIELD_ARCHIVED` 409→422(P0-T05)→**409**(D-049 — 이제 보관된 필드 자신·옵션 수정 전용, 값 쓰기는 422 `CUSTOM_FIELD_NOT_IN_PROJECT`), `FILE_TYPE_NOT_ALLOWED` 422→415 |
| 새 코드 | `TASK_ALREADY_IN_MILESTONE`, `LAST_ACTIVE_STATUS`, `PREVIEW_NOT_SUPPORTED`(+ 위 이름 변경분) |
| 사용처 변경 | 부모 Task 가 다른 프로젝트·없음 → `INVALID_PARENT_TASK`(초안은 `TASK_NOT_IN_PROJECT`) |

### 16.3 v1.0 뒤에 더한 코드 (Phase 9 — 위키, D-127)

카드 W2 가 계약 `ErrorCode`·백엔드 `ErrorCode`·웹 `apiErrors` ko/en·소진 매핑(`apps/web/src/api/error-messages.ts`)에 한 변경으로 더했다(D-028).
다른 문서(ADR-013·요구사항 FR-353·FR-364·D-124)도 같은 이름을 쓰므로 바꿔 쓸 이름은 없다.

| 코드 | HTTP | 원칙(§17.1) | 쓰는 오퍼레이션 | 결정 |
|---|---|---|---|---|
| `WIKI_MOVE_INVALID` | 422 | ② 트리 상태와 비교(자손 아래로). 자기 자신을 부모로 지정하는 것도 같은 코드 — §17.3 E-3 과 같은 이유 | `moveWikiPage` | D-127 |
| `WIKI_FILE_REFERENCE_INVALID` | 422 | ② 저장된 본문·위키 파일 행과 비교(새로 넣은 참조만) | `replaceWikiPageContent` | D-124·D-127 |

위키의 나머지 오류는 있는 코드를 쓴다(D-127): 404 `RESOURCE_NOT_FOUND`·403 `ACCESS_DENIED`·409 `VERSION_CONFLICT`·422 `LIMIT_EXCEEDED`·
413 `PAYLOAD_TOO_LARGE`·415 `UNSUPPORTED_MEDIA_TYPE`/`FILE_TYPE_NOT_ALLOWED`·422 `PREVIEW_NOT_SUPPORTED`. 휴지통은 따로 된 리소스(`/wiki/trash/{pageId}`)라
"휴지통에 없는 페이지" 코드를 만들지 않는다 — 그런 ID 는 404 다.


### 16.4 WBS 가 더한 코드와 넓힌 뜻 (Phase 9 — 구현 WBS-03~WBS-08, D-131)

계약 `ErrorCode` 가 정본이다 — 새 코드는 그 카드가 계약·백엔드 `ErrorCode`·웹 `apiErrors` ko/en·소진 매핑에 한 변경으로 넣은 뒤에야 쓸 수 있다(D-028). `SCHEDULE_DERIVED` 는 WBS-06 이 넣었다(2026-12-06 — 계약 `ErrorCode` 57개).

| 코드 | HTTP | 원칙(§17.1) | 쓰는 오퍼레이션 | 결정 · 카드 |
|---|---|---|---|---|
| `SCHEDULE_DERIVED`(새 — **구현 WBS-06**, 계약 `ErrorCode` 표·`updateTask`·`changeTaskSchedule` 설명) | 422 | ② 서버 상태(그 Task 에 보관되지 않은 자식이 있는가)와 비교 — 요약 Task 에 `startDate`·`dueDate` 를 보냈다(값이 지금과 같아도). 판정 순서는 일정 422 자리의 `INVALID_SCHEDULE` 앞 | `updateTask`, `changeTaskSchedule` | D-129·D-131 · WBS-06 |
| `INVALID_PARENT_TASK`(뜻 넓힘 — **구현 WBS-04**: `createTask`·`updateTask` 의 순환·깊이 > 5·새 조상–하위 트리 의존성, 계약 설명·`ErrorCode` 표 · **구현 WBS-05**: `moveTask` 와 `afterTaskId` 경우) | 422 | ② 트리 상태와 비교 — 지금의 없는·다른 프로젝트·자기 자신 + 자기 자손 아래(순환)·깊이 > 5·대상 부모의 보관되지 않은 자식이 아닌 `afterTaskId`(위치 `afterTaskId`)·`afterTaskId` = `taskId`(자기 자신과 같은 코드 — 요청만으로 판정되지만 422, §17.3 E-3 행)·이동하면 조상–자손이 되는 의존성 | `createTask`, `updateTask`, `moveTask` | D-128·D-131 · WBS-04·WBS-05 |
| `DEPENDENCY_CYCLE`(뜻 넓힘 — **구현 WBS-03**, 계약 `addTaskDependency` 설명·`ErrorCode` 표) | 422 | ② — 지금의 순환·자기 참조 + Task 와 자기 조상·자손 사이의 **새** 간선(방향 무관 — 선행이 조상이든 자손이든). 판정 순서는 그대로 같은 쌍 409 `DEPENDENCY_ALREADY_EXISTS` 뒤·`LIMIT_EXCEEDED` 앞이다. V11 전에 만든 부모–자식 간선은 남는다(지우지 않는다) | `addTaskDependency` | D-131 · WBS-03 |
| `LIMIT_EXCEEDED`(뜻 넓힘 — **구현 WBS-04**: `createTask`·`updateTask`, **WBS-05**: `moveTask`) | 422 | ② — §4.1 의 자식 200(그대로 — D-049)·자손 1,999 행(뿌리를 포함한 하위 트리 ≤ 2,000, 복원은 거부하지 않는다 — 부드러운 한도, D-134) | `createTask`, `updateTask`, `moveTask` | D-128 · WBS-04·WBS-05 |

- 계약 `ErrorCode` 는 56 → 57(`SCHEDULE_DERIVED`), 오퍼레이션은 104 → 106(`moveTask` POST `/tasks/{taskId}/move` — WBS-05, `getTaskTree` GET `/projects/{projectId}/task-tree` — WBS-08, 둘 다 `x-taskflow-phase: 9`). `TaskActivityCause` 에 `SUBTASK_ROLLUP`(WBS-02).
- **WBS-04 에서 바뀐 것**(2026-12-06): 다단계 `parentTaskId`(`createTask`·`updateTask` — 깊이 5·자식 200·자손 1,999·순환·새 조상 의존성), `subtaskCount` = 보관되지 않은 자식 수(어느 단계든), `Task.subtasks` = (`wbs_position`, `id`) 순(어느 단계든), 새 필수 필드 `Task.ancestors`(`TaskRef` 뿌리 → 부모 — 쓰기 응답도 부모 사슬만 읽는다). 부모 변경은 프로젝트 행 배타 잠금이 첫 잠금이라(D-133) 같은 프로젝트의 다른 Task 쓰기와 차례로 판정된다. `updateTask` 의 새 부모 소속 사전 판정(없는·다른 프로젝트 → 422 `INVALID_PARENT_TASK`)은 `moveTask` 와 같이 403 바로 뒤·409(`PROJECT_ARCHIVED`·`TASK_ARCHIVED`·`VERSION_CONFLICT`) 앞이다(D-131 판정 순서 — 낡은 `version` + 다른 프로젝트 부모는 이제 409 가 아니라 422). 그 밖의 트리 규칙(자기 자신·순환·깊이·보관된 부모·한도·의존성)은 409 뒤.
- **문서에 적는 동작 변경 다섯**(`/api/v1` 그대로 — D-131): 다단계 `parentTaskId` · `subtaskCount` = 보관되지 않은 자식 수(어느 단계든) · `Task.subtasks`(createdAt → WBS 순서)와 `Timeline.tasks`(startDate → WBS 전위) 순서 · 요약 날짜 읽기 전용(`SCHEDULE_DERIVED`) · 부모·자식 사이 새 의존성 거부(`DEPENDENCY_CYCLE`).
- `moveTask`(**구현 WBS-05** — 2026-12-06, 계약 `implemented`) 판정 순서(정본 D-131 — §2.2 를 따르고, 여러 문제가 겹치면 앞의 것이 이긴다): 400 → 404(Task) → 403 → **`parentTaskId`·`afterTaskId` 소속 사전 판정**(없는·다른 프로젝트 ID 는 무작위 UUID 와 같은 422 `INVALID_PARENT_TASK` 본문 — 잠그지 않고, 잠근 뒤 다시) → 프로젝트 행 `FOR UPDATE` → 409 `PROJECT_ARCHIVED` → 409 `TASK_ARCHIVED` → 409 `VERSION_CONFLICT` → 트리 규칙(422 `INVALID_PARENT_TASK` — 자기 자신·순환·깊이, 그다음 `afterTaskId`(대상 부모의 보관되지 않은 자식이 아님·`taskId` 자신 — `fieldErrors[].field` = `afterTaskId`) · 409 `PARENT_ARCHIVED` · 422 `LIMIT_EXCEEDED` — 부모가 바뀔 때만(자손 1,999 는 하위 트리가 다른 뿌리의 트리로 들어갈 때만 — 같은 뿌리 안은 보지 않는다, §4.1) · 422 `INVALID_PARENT_TASK` — 의존성 규칙) → 같은 자리(같은 부모이고 `afterTaskId` = 보관되지 않은 바로 앞 형제, 맨 앞이면 null)면 200·version·활동 그대로(D-055). 그래서 낡은 `version` + 다른 프로젝트 `parentTaskId` 는 422, 낡은 `version` + 같은 자리는 409 다. 자리는 D-130(형제는 보관 포함 — 간격이 없으면 그 형제 묶음 전체를 다시 매기고 다른 Task 의 version 은 그대로). 성공하면 옮긴 Task 는 `afterTaskId` 바로 뒤(null 이면 맨 앞), version+1, 부모가 바뀔 때만 활동 `PARENT_TASK`. `rootTaskId` 필터는 빈 결과(`milestoneId` 처럼 — D-064).
- `Task` 를 돌려주는 쓰기(`createTask`·`updateTask`·`changeTaskSchedule`·`moveTask`·`archiveTask`·`restoreTask`)의 `depth`·`ancestors`·`wbsCode`·`progress` 는 프로젝트 전체 골격이 아니라 사슬만 읽는 문장으로 채운다(D-131 — 쓰기 비용 NFR-238).
- `getTaskTree`(**구현 WBS-08** — 2026-12-07, 계약 `implemented`): 응답 `TaskTree {projectId, today, nodes, truncated}`, `TaskTreeNode` = `TaskListItem` + `matched`. 계층 필터·읽기 경쟁 규칙은 §4(`archived=true` + `rootTaskId` 는 늘 빈 결과). 한도·오류 표: 깊이 5·자식 200·자손 1,999 는 §4.1, `SCHEDULE_DERIVED` 는 위 표.

## 17. 오류 코드 경계 원칙과 계약 규칙

### 17.1 오류 코드 경계 원칙 (D-048 A-16, 적용 기준은 D-049 로 승인)
같은 종류의 오류가 오퍼레이션마다 다른 상태로 나오지 않도록 400·422·409 를 아래 원칙으로 가른다.

| # | 상황 | 상태·코드 | 예 |
|---|---|---|---|
| ① | 요청(본문·경로·쿼리)만으로 판정되는 형식·조합 오류 | 400 `VALIDATION_FAILED` | 스키마 위반·목록 안 중복, 유형에 맞지 않는 필드 `settings`·`options`(필드 생성), `isDefault=true` + DONE/CANCELLED(상태 생성), 자기 자신을 대체 상태로(`archiveWorkflowStatus`), `fromStatusId = toStatusId`, 빈 파일·정규화 후 빈 파일명, DATETIME 소수 초 7자리 이상, 참여자 51명 이상 |
| ② | 서버 상태와 비교해야 판정되는 의미 오류 | 422 | 참조 무효(`TEAM_NOT_IN_WORKSPACE`·`INVALID_STATUS`·`TASK_NOT_IN_PROJECT` …), 불변식(`LAST_OWNER_REQUIRED`·`PROJECT_OWNER_NOT_MANAGER`·`DEPENDENCY_CYCLE` …), 개수 상한(`LIMIT_EXCEEDED` — §4.1), 저장된 불변 값과 비교(필드 수정의 `CUSTOM_FIELD_TYPE_MISMATCH`, 상태 수정의 `INVALID_DEFAULT_STATUS`) |
| ③ | **자기 자신이 보관된 리소스를 수정** | 409 `*_ARCHIVED` | `PROJECT_ARCHIVED`·`TASK_ARCHIVED`·`PARENT_ARCHIVED`·`STATUS_ARCHIVED`·`MILESTONE_ARCHIVED`·`CUSTOM_FIELD_ARCHIVED` |
| ④ | **다른 쓰기에서 보관된 리소스를 참조** | 422 | 보관된 상태 지정 `INVALID_STATUS`, 보관된 옵션 선택 `CUSTOM_FIELD_OPTION_INVALID`, 보관된 필드에 값 `CUSTOM_FIELD_NOT_IN_PROJECT` |

적용 기준(D-049 로 승인):
- ①의 "요청"은 본문·경로·쿼리다(경로·쿼리의 형식 오류도 요청만으로 판정 — 단 경로 ID 형식 오류는 존재를 숨기려고 404, §3).
- ③ 의 "자기 자신"에는 쓰기 대상을 **담는 상위 리소스**가 포함된다 — 보관은 그 안의 것까지 읽기 전용으로 만들기 때문이다(D-018).
  담는 관계: 프로젝트 → 그 안의 모든 리소스, Task → 하위 Task·참여자·필드 값·의존성·마일스톤 연결·댓글·첨부, 마일스톤 → Task 연결,
  필드 → 옵션. 그래서 보관된 Task 에 댓글을 달거나(`TASK_ARCHIVED`) 보관된 부모 아래 하위 Task 를 만들거나(`PARENT_ARCHIVED`) 보관된 필드에
  옵션을 추가하는 것(`CUSTOM_FIELD_ARCHIVED`)도 409 다. 의존성·마일스톤 연결은 양쪽 Task 의 일부이므로 상대 Task 가 보관돼 있어도
  409 `TASK_ARCHIVED`(D-018).
- ④ 는 쓰기 대상이 속성 값으로 **가리키기만** 하는 리소스(Task 의 상태, 필드 값의 필드·옵션, 상태 보관의 대체 상태, 전환 규칙의 상태)가
  보관된 경우다. 쓰기 대상 자체는 읽기 전용이 아니므로 "참조가 무효"인 422 다. 상태·필드·옵션 모두 "없음·다른 프로젝트(필드)·보관됨"을
  한 코드(`INVALID_STATUS`·`CUSTOM_FIELD_NOT_IN_PROJECT`·`CUSTOM_FIELD_OPTION_INVALID`)로 묶는다.
- **필드 생성 400 / 수정 422 의 차이는 원칙에 맞다**: `createCustomField` 에서 `fieldType` 과 맞지 않는 `settings`·`options` 는 같은 본문 안의
  조합이라 ①(400 `VALIDATION_FAILED`), `updateCustomField` 에서 맞지 않는 `settings` 는 저장된 불변 `fieldType` 과 비교해야 판정되므로
  ②(422 `CUSTOM_FIELD_TYPE_MISMATCH`)다. 상태의 `isDefault` 도 같은 구조다 — 생성 요청 안의 `isDefault=true` + DONE/CANCELLED 는 ①(400),
  저장된(불변 — D-015a) DONE/CANCELLED 상태를 기본으로 지정하는 수정은 ②(422 `INVALID_DEFAULT_STATUS`).
- 검사 순서(§2.2): CSRF → 인증 → 요청 형식(경로 변수 → 쿼리 → 본문, 경로 형식 오류는 404) → 리소스 접근(404) → 역할 권한(403) → 409·422.

### 17.2 보관된 사용자 정의 필드에 관한 코드 (D-049)
`CUSTOM_FIELD_ARCHIVED`(409)는 원칙 ③ 전용이다 — 보관된 필드 자신이나 그것이 담은 옵션을 고치려 할 때. 보관된 필드에 **값을 쓰는** 것(④)은
422 `CUSTOM_FIELD_NOT_IN_PROJECT`("이 프로젝트의 **활성** 필드가 아님" — 없음·다른 프로젝트·보관됨)다. 상태(`INVALID_STATUS`)·옵션
(`CUSTOM_FIELD_OPTION_INVALID`)이 보관된 대상 참조를 흡수하는 방식과 같다. 사용처 전체:

| 오퍼레이션 | 상황 | 분류 | 코드 |
|---|---|---|---|
| `createTask`·`updateTask`(`customFieldValues`) | 보관된 필드에 값을 씀 | ④ 참조 | 422 `CUSTOM_FIELD_NOT_IN_PROJECT` |
| `updateCustomField` | 보관된 필드 자신을 수정 | ③ | 409 `CUSTOM_FIELD_ARCHIVED` |
| `createCustomFieldOption` | 보관된 필드에 옵션 추가(필드가 옵션을 담는다) | ③ | 409 `CUSTOM_FIELD_ARCHIVED` |
| `updateCustomFieldOption` | 보관된 필드의 옵션 수정 | ③ | 409 `CUSTOM_FIELD_ARCHIVED` |
| `archiveCustomFieldOption` | 보관된 필드의 옵션 보관 | ③ | 409 `CUSTOM_FIELD_ARCHIVED` |

상태가 바뀐 경과는 §16.2 "상태 변경" 행에 있다.

### 17.3 원칙의 승인된 예외 (D-049)

| # | 사용처 | 원칙상 | 실제 | 승인 근거(D-049) |
|---|---|---|---|---|
| E-2 | 자격 증명 입력 오류 — `CURRENT_PASSWORD_MISMATCH`(저장된 해시와 비교), `PASSWORD_RESET_TOKEN_INVALID`(저장된 토큰과 비교), `PASSWORD_POLICY_VIOLATION` 중 "이메일과 같음"(비밀번호 변경·재설정 확정에서 저장된 이메일과 비교) | 422(②) | 400 | 형식 오류와 구분하지 않아 추측 단서를 줄인다. 클라이언트는 폼 입력 오류로 다루고, 401 은 "세션 없음" 전용으로 남긴다(§16.2 "422→400"). |
| E-3 | 요청만으로 판정되지만 422 인 도메인 규칙 — 두 날짜를 모두 보낸 `startDate > dueDate`(`createProject`·`createTask`·`changeTaskSchedule`, 두 날짜를 다 보낸 수정 — `INVALID_SCHEDULE`, D-022), 자기 자신을 선행으로(`addTaskDependency` — `DEPENDENCY_CYCLE`, AC-106), 자기 자신을 부모로(`updateTask`·`moveTask` — `INVALID_PARENT_TASK`, FR-047), 자기 자신 뒤로(`moveTask` 의 `afterTaskId` = 경로의 `taskId` — `INVALID_PARENT_TASK`, 위치 `afterTaskId`, D-131 · WBS-05) | 400(①) | 422 | 같은 규칙의 다른 경우(수정에서 저장된 값과 합쳐 판정, 길이 2 이상 순환, 하위 Task 를 부모로, 대상 부모의 보관되지 않은 자식이 아닌 `afterTaskId`)와 코드를 통일한다. (같은 "자기 자신 지정"이라도 `archiveWorkflowStatus` 의 대체 상태·`replaceWorkflowTransitions` 의 `from = to` 는 도메인 규칙이 아니라 400 이다.) |

(예외 번호 E-2·E-3 은 D-049·계약 설명에서 쓰는 이름 그대로 둔다.)

위키 `moveWikiPage` 에서 자기 자신을 부모로 지정하는 것(`parentId` = 경로의 `pageId` — 요청만으로 판정된다)도 E-3 과 같은 이유로 422 `WIKI_MOVE_INVALID` 다 —
같은 규칙의 다른 경우(자손 아래로)와 한 코드(D-127 — 카드 W4 구현).

### 17.4 결정 로그 밖에서 정한 계약 규칙
D-039·D-041·D-044~D-049 로 대부분 확정됐다(Task 보관 권한, 소유자 불변식, 워크스페이스 보관 범위 밖, 상태 카테고리 불변, 활성 필드 50,
마감 임박 3일, 프로젝트 상태 5종, version 범위, 구성원 제거 절차, NUMBER 정밀도, 활동 이력 원인, 첨부 권한, 비UUID 경로 ID → 404(D-045),
보관된 Task 의 상태 처리·접근을 잃은 알림 제외(D-046), 마일스톤 권한·참여자 50·레이트 리밋 한도(D-047), 오류 코드 경계·개수 상한·정렬
마지막 키·로그아웃 공개 경로(D-048), 오류 코드 경계 적용 기준·예외·추가 상한·검사 순서(D-049), 필드 오류 경로·첨부 파일명 서식 문자 제거·
형식 이중 검사(D-050)). 아래 목록에서 "확정"·"승인" 표시가 없는 항목과 부분(2·3·4·7·8 의 `settings` 부분·10·19·20)은 결정 로그에
아직 없는 이 계약의 규칙이다(Queen 확인 대상).

1. (D-049 로 확정) 검사 순서(§2.2) — CSRF → 인증 → 요청 형식(경로 변수 → 쿼리 → 본문) → 리소스 접근 → 역할 권한 → 상태 충돌·도메인 규칙.
   접근할 수 없는 범위 파라미터 → 404.
2. `FieldErrorCode` enum(8개)을 `fieldErrors[].code` 의 정본으로 둔다 — 백엔드는 Bean Validation 제약 이름을 매핑한다.
3. 보관·복원 멱등(이미 그 상태면 200, version 검사 생략), 생성 201 은 본문만(`Location` 없음).
4. `position` 의 의미(목표 위치, 형제의 version 은 그대로). 상태 보관·Task 생성에는 전환 규칙을 적용하지 않는다.
5. (D-046 으로 확정) 보관된 Task 는 상태가 보관돼도 원래 상태를 유지하고, 복원 때 그 상태가 보관돼 있으면 기본 상태로 옮긴다(`cause = STATUS_ARCHIVED`).
6. (D-048 A-17 로 확정) 댓글 삭제의 `version` 은 쿼리 파라미터(DELETE 본문 미사용), 첨부 삭제는 version 없음, 재삭제는 댓글 204·첨부 404(§8).
7. 보드·타임라인 응답 상한(D-011·D-048 A-04)을 넘을 때 채우는 순서(보드: 열 순서 → 열 안 정렬, 타임라인: `Timeline.tasks` 정렬)와 `truncated`.
8. 사용자 정의 필드 `settings` 키(`multiline`, `decimalPlaces`)와 "표시 힌트일 뿐" 원칙. 값은 `fieldType` 판별 유니온 배열 `customFieldValues` 로
   주고받으며 응답 값에 `fieldKey` 를 동봉하고 요청 값은 `fieldId` 로 지정한다(요구사항 FR-161 과 같다). (D-050 으로 확정) 오류 경로는
   이 프로젝트의 필드면 `customFieldValues.<fieldKey>`, 해석되지 않는 필드(없음·다른 프로젝트)면 `customFieldValues.<제출한 fieldId>`(§2.1).
   (D-060 으로 정리) 접근 확인 전 400 은 항상 제출한 `fieldId` 경로, 가리킬 `fieldId` 가 없으면 배열 경로(§9).
9. (D-047·D-048 A-23 으로 확정) 상한 — 활성 상태 30·필드당 활성 옵션 100·Task 참여자 50. 전체 표는 §4.1.
10. 미배정 필터를 `assigneeId=none` 이 아니라 `unassigned=true` 로(A-20 이 계약에 위임), 내 업무 `dueSoon` 필터, 팀 일괄 추가 경로 `…/members/from-team` 과 결과 `{added, skipped}`.
11. (D-047 로 확정) 워크스페이스 구성원 추가의 레이트 리밋 키 `member-add:actor`, 기본 30회/10분.
12. (D-046 으로 일부 확정) 알림: 접근을 잃은 프로젝트의 알림 제외. 지연 알림 dedupe 키 `overdue:<taskId>:<dueDate>`(D-026 은 마감 임박 키만 명시)는 계약 규칙.
13. (D-049 승인) 정렬 마지막 키 `id` 의 방향은 마지막 정렬 키의 방향을 따른다(D-048 A-22 의 알림 `createdAt desc, id desc` 를 일반화).
    설정 목록(상태·필드·옵션)의 고정 순서는 "활성 먼저 → `position` → `id`"(보관된 항목의 `position` 은 의미가 없어서).
14. (D-049 승인, D-050 보강) 파일명 정규화의 세부(D-048 A-20 의 구체화): 제어 문자 = 유니코드 Cc, **서식 문자 = 유니코드 Cf(양방향 재정의·영폭
    문자 — D-050)도 제거**, 255자 = 코드 포인트, 확장자 = 마지막 `.` 부터(맨 앞 `.` 은 제외), 확장자만으로 255자를 넘으면 앞에서부터 255자.
    정규화 후 빈 파일명 → 400 `VALIDATION_FAILED`(fieldErrors `INVALID_VALUE`), 빈 파일 → 400 `VALIDATION_FAILED`(fieldErrors `REQUIRED`).
15. (D-049 승인) "Task 첨부 100" 은 그 Task 의 첨부 **전체(댓글 첨부 포함)** 다 — `listTaskAttachments` 가 댓글 첨부까지 돌려주므로 그래야
    페이지 없는 이 목록의 상한이 성립한다. 댓글 첨부 업로드는 댓글 10개와 Task 100개를 모두 검사한다.
16. (D-049 승인) 사용자당 소속 워크스페이스 100 에 PERSONAL 을 포함한다. `addWorkspaceMember` 는 워크스페이스 구성원 1,000 과 **추가되는
    사용자**의 소속 100 을 모두 검사한다.
17. (D-049 승인) `restoreMilestone` 도 활성 마일스톤 500 을 검사한다(422 — `restoreCustomField` 의 활성 필드 50 과 같은 방식).
    `addProjectMembersFromTeam` 은 상한을 넘으면 아무도 추가하지 않는다(전부 아니면 전무).
18. (D-049 승인) 상태 생성의 `isDefault=true` + DONE/CANCELLED 는 400 `VALIDATION_FAILED`(`INVALID_VALUE`) — 요청만으로 판정(원칙 ①).
19. **(P0-T08-API, D-049 반영 중 정한 세부)** D-049 추가 상한의 세는 범위 — 응답 배열을 묶으려고 부모당 하위 Task 는 **보관된 하위 Task 포함**,
    최상위 댓글당 대댓글은 **삭제된 대댓글 포함**, Task 당 의존성은 **상대가 보관된 의존성 포함**으로 센다. 의존성 추가는 양쪽 Task 를 모두
    검사하고, Task 의 부모 변경은 새 부모 기준으로 검사한다. (보관·삭제할 수는 있어도 지울 수는 없으므로 이 상한은 되돌릴 수 없게 찰 수 있다 —
    그 규모에 이를 일은 드물다고 본다.)
20. **(P0-T08-API, D-050 반영 중 정한 세부)** 첨부 형식 이중 검사의 구체화 — 확장자 검사는 **정규화한** 파일명으로 한다(Cf 제거 뒤라 RTLO 위장이
    드러난다). 확장자·형식 대응: `png`=PNG, `jpg`·`jpeg`=JPEG, `gif`=GIF, `webp`=WebP, `pdf`=PDF, `docx`=DOCX, `xlsx`=XLSX, `pptx`=PPTX,
    `zip`=ZIP, 텍스트 바이트는 `txt`·`csv` 이고 이 확장자가 `contentType`(`text/plain`·`text/csv`)을 정한다(바이트로는 둘을 가를 수 없어서).
    확장자는 대소문자를 구분하지 않고, 확장자가 없으면 맞지 않는 것으로 본다(415). 서식 문자 예시 범위는 U+202A–U+202E·U+2066–U+2069(양방향)과
    U+200B–U+200D·U+2060·U+FEFF(영폭) — 제거 대상은 Cf 전체다. 사용자 정의 필드 오류에서 프로젝트 접근을 확인하기 전에 판정하는 오류는
    아직 해석 전이므로 `fieldId` 경로를 쓴다(D-050 의 비노출 취지).
21. **(P8-T01, D-106)** 응답 압축과 바이트 응답 상한 — ① `Accept-Encoding: gzip` 을 보낸 요청에는 JSON
    응답(`application/json`·`application/problem+json`)을 gzip 으로
    돌려준다(`Content-Encoding: gzip`, `Vary: accept-encoding` — 앱에서 한다, 웹 컨테이너 nginx 는 다시 압축하지 않는다). 길이가 선언된 2 KB
    미만의 작은 응답은 압축하지 않는다(그 응답에는 `Vary` 도 없다) — 클라이언트는 응답마다 `Content-Encoding` 을 본다. 보내지
    않으면 본문은 지금과 같다(압축 대상이 될 수 있는 응답에 `Vary: accept-encoding` 만 붙는다) — 계약의 스키마·상태 코드는
    달라지지 않는다. ② 압축하지 않는 것: 첨부 본문(`previewAttachment`·`downloadAttachment` — 이미 압축된 형식이
    대부분이고 JSON 이 아니다)과 `getCsrfToken`(본문에 CSRF 토큰이 실리는 유일한 응답 — ① 의 작은 응답이라 압축되지 않고,
    실제 HTTP 테스트가 그것을 고정한다. 이 응답에는 요청이 고르는 입력이 실리지 않아 압축 부채널(BREACH)이 성립하지 않지만 겹방어로
    지킨다). **응답 본문에 비밀을 싣는 오퍼레이션을 새로 만들면 그 응답이 압축되지 않는다는 단언을 같은 테스트에 더한다 — 작은 응답으로 빠지지
    않으면 압축 제외 장치부터 만든다.** ③ `listComments` 한 응답의 대댓글 본문 합은 1 MiB(서버 설정)를 넘지 않는다(§4.1)
    — 최상위 댓글 본문은 개수 상한(`size` ≤ 100)만 받는다.

### 17.5 위키 계약 규칙 (Phase 9 — D-123~D-127, ADR-013)
tag `wiki` 의 15 오퍼레이션은 모두 `x-taskflow-status: planned`·`x-taskflow-phase: 9` 로 들어왔다(카드 W2). 구현한 카드(W4 — 트리 5 · W5 — 휴지통 4 ·
W6 — 본문 1 · W7 — 파일 5, 구현 계획 §5H)가 자기 오퍼레이션만 `implemented` 로 바꾼다 — W4 의 다섯(`listWikiPages`·`createWikiPage`·`getWikiPage`·
`updateWikiPage`·`moveWikiPage`)과 W5 의 넷(`trashWikiPage`·`listWikiTrash`·`restoreWikiPage`·`purgeWikiPage`)은 `implemented`(W5 카드 글의 "3
오퍼레이션"은 셈 실수 — 5 + 4 + 1 + 5 = 15). W6 의 하나(`replaceWikiPageContent`)와 W7 의 다섯(`listWikiPageFiles`·`uploadWikiPageFile`·
`downloadWikiFile`·`previewWikiFile`·`deleteWikiFile`)도 `implemented` — **15개 모두 구현**(W14 확인, `WikiContractPhaseTest` 가 단계 9·`implemented` 를 고정). 아래는 계약 설명에 흩어진 규칙의 요약이고, 다르면 계약이 정본이다.

**권한**(FR-364 — D-123 역할 표, 워크스페이스 역할 D-013):

| 동작 | 오퍼레이션 | MEMBER | ADMIN·OWNER |
|---|---|---|---|
| 읽기 — 트리·페이지·파일·휴지통 목록, 내려받기·미리보기 | `listWikiPages`·`getWikiPage`·`listWikiTrash`·`listWikiPageFiles`·`downloadWikiFile`·`previewWikiFile` | ✓ | ✓ |
| 생성·이름 바꾸기·이동·본문 편집·업로드 | `createWikiPage`·`updateWikiPage`·`moveWikiPage`·`replaceWikiPageContent`·`uploadWikiPageFile` | ✓ | ✓ |
| 휴지통 보내기(하위 트리 전체) | `trashWikiPage` | 그 페이지를 만든 사람만 | ✓ |
| 복원 | `restoreWikiPage` | 그 묶음을 보낸 사람만 | ✓ |
| 영구 삭제 | `purgeWikiPage` | ✗ 403 | ✓ |
| 파일 삭제 | `deleteWikiFile` | 올린 사람만 | ✓ |

비구성원은 **모든** 위키 엔드포인트에서 404 `RESOURCE_NOT_FOUND`(무작위 ID 와 같은 본문 — D-010), 역할이 모자란 구성원은 403 `ACCESS_DENIED`.
휴지통의 페이지와 그 파일, 지운 파일은 GET·쓰기 모두 404 다. 위키 파일의 접근 경계는 내려받기·미리보기 때 요청마다 하는 이 검사다(ADR-013 §3.7·§3.8).

**한도**(FR-355): 워크스페이스당 페이지 2,000(휴지통 포함)·깊이 10·페이지당 위키 파일 100 — 넘으면 422 `LIMIT_EXCEEDED`(§4.1) · 파일 20MB(413) ·
본문 저장 요청 전체 1 MiB 와 정규형 문서 1,048,576 UTF-8 바이트(413) · 노드 깊이 32·문서당 노드 100,000·표 하나 500 행·50 열·10,000 셀·
`href`·`src` 2,048 자(400 `VALIDATION_FAILED`). 문서 허용 목록은 ADR-013 §3.5(**PROVISIONAL** — 카드 W10 이 확정)이고 계약의 `WikiDocument` 설명이 그것을 가리킨다.

**판정 순서**: §2.2 그대로. 더한 것 — 위키 업로드 경로의 multipart 크기·구조 오류가 경로 404 보다 먼저(§2.2 의 업로드 경로 예외 — W7 이 테스트로
고정), `replaceWikiPageContent` 는 409 가 422 보다 먼저(§2.2, ADR-013 §3.6 — W6 이 테스트로 고정), 위키 업로드는 첨부와 같은 레이트 리밋 키(§1.3).
- **트리 구조 변경의 순서**(Queen 결정 R2 — `createWikiPage`·`moveWikiPage` 같다, W4 테스트가 고정): 요청 형식 400 → 리소스 접근 404(워크스페이스·옮기는
  페이지 — 비구성원 포함) → `parentId` 가 같은 워크스페이스의 살아 있는 페이지가 아님 404 → `afterPageId` 가 대상 부모의 살아 있는 자식이 아님 409
  `VERSION_CONFLICT`(낡은 트리가 먼저 — 본문 저장의 "409 가 422 보다 먼저"와 같은 이유: 낡은 트리로 판정한 422 는 고쳐도 다시 409 다) → 이동만:
  422 `WIKI_MOVE_INVALID`(자기 뒤·자기 아래·자손 아래) → 422 `LIMIT_EXCEEDED`(결과 깊이 10, 생성은 그다음 페이지 2,000). 구조 변경은
  워크스페이스 행을 잠근 뒤 다시 읽은 트리로 판정한다(ADR-013 §3.3).
- **`afterPageId` = 옮기는 페이지 자신**(Queen 결정 R3): 422 `WIKI_MOVE_INVALID`. 단 판정 순서대로 409 를 먼저 보므로, 그 페이지가 대상 부모의 살아
  있는 자식이 아니면(화면의 트리가 낡았다) 409 다.
- **version**: 이름 바꾸기(`updateWikiPage`)는 바뀌면 `version` + 1·`updatedAt`·`updatedBy`(같은 제목이면 바꾸지 않고 200 — `version` 그대로).
  생성·이동의 형제 다시 매기기와 이동 자체는 어느 페이지의 `version`·`updatedAt`·`updatedBy` 도 바꾸지 않는다(§17.4-4 와 같다 — ADR-013 §3.3).
  **휴지통 보내기·복원은 어느 페이지의 `version`·`updatedAt`·`updatedBy` 도 바꾸지 않는다**(카드 W5 가 정함 — 묶음의 모든 페이지, 남은 형제의 다시
  매기기 포함, 테스트가 고정): 이동과 같은 구조 변경이라 제목·본문이 바뀌지 않고, 휴지통의 페이지는 GET·쓰기가 모두 404 라 그사이 잃을 쓰기가 없다.
  그래서 복원한 뒤에도 화면이 들고 있던 `version` 으로 이름·본문을 저장할 수 있다. `trashWikiPage` 의 `version` 은 뿌리 페이지의 지금 판을 본
  사람만 보내게 하는 확인이다(낡으면 409 `VERSION_CONFLICT` + `currentVersion` — 아무것도 바꾸지 않는다).
- **휴지통 판정 순서**(카드 W5): 요청 형식 400 → 리소스 접근 404(비구성원 포함 — 휴지통 경로는 휴지통 묶음의 뿌리만) → 역할 403(FR-364 표) →
  워크스페이스 행을 잠근 뒤 같은 판정을 다시(그사이 구성원에서 빠졌거나 강등됐거나 묶음이 복원·영구 삭제됐으면 404·403) → `trashWikiPage` 만 409.
  보내기는 이미 따로 휴지통에 있던 아래 묶음을 그대로 따로 둔다(그 묶음의 `pageCount` 는 그대로). 복원은 원래 부모가 살아 있고 결과 깊이가 10
  이하면 그 아래 맨 뒤, 아니면(부모가 휴지통·영구 삭제로 떼어짐·깊이 초과) 루트의 맨 뒤다 — 묶음 안의 모양·순서는 그대로. 영구 삭제의 순서는
  ADR-013 §3.3(① 위키 파일 행 — 카드 W7 의 자리 → ② 부모가 이 묶음 안인 다른 휴지통 묶음을 루트로 → ③ 잎부터 → ④ 뿌리 → ⑤ 커밋 뒤 파일).
- **휴지통 보내기·복원은 멱등이 아니다**(Queen 결정 R4 — §17.4-3 "보관·복원 멱등"의 예외): 휴지통 항목은 `/wiki/trash/{pageId}` 의 따로 된
  리소스라, 다시 보낸 `trashWikiPage` 는 살아 있는 페이지가 없어 404, 다시 보낸 `restoreWikiPage` 는 휴지통 항목이 없어 404 다(보관·복원처럼 200 이
  아니다). 화면은 404 를 받으면 트리·휴지통 목록을 다시 받는다. `restoreWikiPage` 는 `VersionRequest` 를 받지 않는다 — 휴지통 묶음은 편집할 수
  없어(GET·쓰기 404) 그사이 바뀔 판이 없고, 복원 자리는 서버가 정한다(원래 부모가 살아 있고 깊이가 맞으면 그 아래, 아니면 루트 맨 뒤 — ADR-013 §3.3).

**결정 로그 밖에서 정한 계약 규칙(카드 W2 — Queen 확인 대상)**:
1. 응답 모양 — `createWikiPage`·`getWikiPage` 는 본문이 든 `WikiPage`, `updateWikiPage`·`moveWikiPage`·`replaceWikiPageContent`·`restoreWikiPage` 는
   본문 없는 `WikiPageSummary`(본문 저장 응답에 1 MiB 문서를 되돌려 보내지 않는다), `trashWikiPage` 는 `WikiTrashEntry`, `purgeWikiPage`·`deleteWikiFile` 은 204.
2. `MoveWikiPageRequest` 는 `parentId`·`afterPageId` 둘 다 필수(null 가능)이고 `afterPageId` = null 은 **맨 앞**이다. `createWikiPage` 는 둘 다 생략할 수 있고
   `afterPageId` 생략·null 은 **맨 뒤**다(FR-351 의 기본값) — 이동에서 맨 앞으로 옮기는 길이 null 뿐이라 두 오퍼레이션의 뜻이 다르다.
3. 정렬(고정, 마지막 키 `id` — §17.4-13): `listWikiPages` 부모(루트 먼저) → `position` → `id`, `listWikiTrash` `deletedAt` 내림차순 → `id` 내림차순,
   `listWikiPageFiles` `createdAt` 내림차순 → `id` 내림차순(`listTaskAttachments` 와 같다).
4. 휴지통 항목은 묶음의 뿌리다 — `restoreWikiPage`·`purgeWikiPage` 에 살아 있는 페이지나 묶음 안의 뿌리가 아닌 페이지 ID 를 주면 404.
5. `createWikiPage` 의 `parentId`·`afterPageId` 판정은 `moveWikiPage` 와 같다(부모가 같은 워크스페이스의 살아 있는 페이지가 아니면 404, `afterPageId` 가
   그 부모의 살아 있는 자식이 아니면 409 `VERSION_CONFLICT`). 이 409 의 `currentVersion` 은 (카드 W4 가 정함) `moveWikiPage` 면 옮기는 페이지의
   지금 `version`, `createWikiPage` 면 0(아직 없는 페이지 — 가리킬 판이 없다)이다. 화면은 이 값을 쓰지 않고 트리를 다시 받는다.
6. `WikiDocument` 안의 노드·마크 객체는 "응답 필드는 항상 존재"(D-028)의 예외다 — 저장된 정규형 그대로라 없는 키는 응답에도 없다. 노드 모양은 재귀
   스키마 `WikiNode`·`WikiMark`(계약이 더한 이름)로 적고, 유형별 키·속성은 서버가 허용 목록으로 판정한다.
7. 제목은 공용 스키마 `WikiPageTitle`(1~200자, 공백뿐 거부 — 앞뒤 공백 제거·제어 문자 거부는 서버 규칙, FR-350)을 요청·응답이 함께 쓴다.

## 18. DB 설계(`docs/database/schema-specification.md` §8.3)와의 정합
- 이름은 명세의 대응표와 일치한다(`joinedAt`←`joined_at`, `fileName`←`file_name`, `uploadedBy`←`uploaded_by`, `TaskActivity.type/field/customFieldId`,
  `TaskDependency.type`, `personalWorkspaceId`←`workspaces.personal_owner_id`, `projects.status` 5종 CHECK = D-040).
- 길이: Task 설명 20,000(`MEDIUMTEXT`), 프로젝트 설명 5,000, 마일스톤 `due_date` NOT NULL — 모두 명세와 같고, 요구사항도 같은 값을 쓴다
  (입력 한도 가정 A-13 은 폐기되어 계약 요청 스키마가 정본, FR-121 의 마감일은 필수).
- 명세 §8.3 대응표는 `users`·`teams`·`workspace_members`·`project_members`·`project_settings` 의 `version` 노출(D-041 C-01)과
  `task_activities.cause` 를 반영했다. C-04 정밀도는 앱 검증(BigDecimal, 유효 15자리·소수 9자리)으로 해소했다.
- ~~남은 차이: 명세 §2 의 `task_activities.cause` 설명이 "NULL 허용"~~ — 해소: 명세 §2.19 는 D-048 A-02 대로 `NOT NULL DEFAULT 'USER'` + `CHECK IN`이고, V11 부터 7값(계약 `TaskActivityCause`:
  `USER`·`MEMBER_REMOVED`·`ROLE_CHANGED`·`STATUS_ARCHIVED`·`PARENT_ARCHIVED`·`PARENT_RESTORED`·`SUBTASK_ROLLUP` — D-129, 2026-12-08 WBS-14 확인).

## 19. 미해결·후속
- 백엔드 `ErrorCode` enum 57개(위키 둘 — 카드 W2, `SCHEDULE_DERIVED` — WBS-06, `ContractDriftTest` 녹색)의 이름·HTTP 상태는 이 계약의 표와 같다(D-049 의 `CUSTOM_FIELD_ARCHIVED` 409 포함 — 2026-10-25 소스 대조,
  백엔드 테스트 실행 결과는 백엔드 작업 보고를 따른다). `ApiProblem` 의 `currentVersion` 항상 출력과 `FieldErrorCode` 매핑(`FieldErrorCodes`)도
  P1-T06 에서 들어갔다(소스 기준).
- D-050 의 첨부 검사(서식 문자 제거·형식 이중 검사)와 필드 오류 경로 규칙은 첨부(Phase 6)·사용자 정의 필드(Phase 4) 구현에서 테스트로 고정한다 —
  RTLO 파일명·`.jar`·`.apk`·확장자 없음·대문자 확장자·다른 프로젝트 필드 ID 의 경로(`fieldKey` 비노출)가 부정 테스트 후보다. Phase 6 보안 검토 항목.
- ~~깨진 multipart 는 백엔드에서 현재 500 이다~~ — Phase 6(P6-T01 — D-076)에서 계약대로 400 `MALFORMED_REQUEST` 로 맞췄다. 쿼리 문자열 해석 실패도 Phase 7 에서 400 `MALFORMED_REQUEST`(D-086).
- ✅ `info-license` 경고 — MIT 로 정해 `info.license` 추가(D-120 — Redocly 경고 0).
- **위키(Phase 9) — 열린 항목**: §17.5 의 "결정 로그 밖 계약 규칙" 일곱 가지는 Queen 확인 대상이다. (닫힘 — 카드 W7: 위키 파일은 워크스페이스 첨부
  용량(2 GiB — D-092)에 Task·댓글 첨부와 **한 용량**으로 든다 — Queen 결정, §4.1·계약 `uploadWikiPageFile`·ADR-013 §3.8·D-125.)
- **WBS(Phase 9) — 열린 항목**(D-134, 사용자 결정): 복원의 부드러운 자손 한도(WBS14-S-01 — 복원도 422 `LIMIT_EXCEEDED` 로 할지), `moveTask` 쓰기 레이트 리밋(WBS14-S-02 — D-093 범위를 넓혀 429 를 더할지). (닫힘 — 2026-12-08 사용자 결정: 둘 다 그대로 — 복원은 자손 한도를 보지 않는 릴리스 한계, `moveTask` 는 D-093 ① 대로 세지 않는다. 계약 변경 없음, D-134.)
- 범위 밖으로 남긴 것: 워크스페이스 보관(P2), 팀 삭제·보관(P2), 저장된 뷰(P1/P2), 칸반 수동 순서(P1), 옵션·상태 복원, 사용자 정의 필드로 필터·정렬,
  이메일 변경, 프로젝트·Task 삭제(보관·복원만 제공), 보관분 목록의 페이지네이션(위험 수용 — §4.1, 필요하면 P2).
