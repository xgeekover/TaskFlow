# ADR-006: REST API 와 Polling

| 항목 | 내용 |
|---|---|
| 날짜 | 2026-10-25 |
| 근거 결정 | 원본 §2(REST·`/api/v1`)·§9(API 계약)·§18(WebSocket 은 P2), D-007(날짜·시각 형식), D-008(경로·JSON 명명), D-009(version), D-010(problem), D-011(페이지), D-026(알림 폴링 60초), D-028(계약 우선), D-045(P-09 정렬 마지막 키 `id`, 비UUID 경로 → 404), D-048(A-04 응답 상한, A-16 오류 코드 경계, A-22 정렬), D-049(검사 순서·원칙 예외·백엔드 규약) |
| 관련 | ADR-005(세션), ADR-011(충돌 UX), ADR-012(알림), `architecture-overview.md` §3.3·§11, 계약 README §2·§4·§7 |
| 갱신 | 2026-10-25 P0-T08-ADR — 201 응답 규칙·응답 상한·P1-T06 실측 반영 |

## 1. 상태

**Accepted** — REST `/api/v1` + JSON, 계약 우선(OpenAPI 3.1), 갱신은 폴링, WebSocket·SSE 는 P2. 알림 폴링 60초(D-026). 보드·타임라인 2,000건은 **응답 상한**(`truncated`, 데이터 상한 아님 — D-048 A-04). 모든 목록 정렬의 마지막 키 `id`(D-045 P-09·D-048 A-22). 오류 상태 경계는 D-048 A-16 원칙 + 승인된 예외(D-049).
**계약에 명시됨(정본)** — PATCH 의 3상태 의미("보낸 필드만 바뀐다 — 생략 = 그대로, `null` = 비움, nullable 필드만")와 요청 본문의 알 수 없는 필드 거부(`additionalProperties: false` → 400 `VALIDATION_FAILED`(`UNKNOWN_FIELD`) — P1 에 구현됨, §3.2), **생성 201 은 만든 리소스 표현을 본문으로만 돌려주고 `Location` 헤더를 쓰지 않는다**(계약 README §7·§17.4-3), 오류 코드·HTTP 상태 표(`ErrorCode`).
**Accepted(구현 채택)** — 상향 데이터의 조회 SPI(§3.4): 규칙 AR-15 가 P1-T06 이식으로 빌드에 들어갔다(ADR-002).
**Proposed** — 화면별 폴링 주기·재조회 규칙(§3.3), 편집 중 폴링 보호(§3.3), 3상태를 구분하는 백엔드 타입(§3.2).

## 2. 문맥과 문제

- 여러 사람이 같은 보드·Task 를 동시에 본다. 다른 사람의 변경이 늦게 보이면 오래된 화면 위에서 수정해 409 가 잦아진다.
- MVP 는 단일 인스턴스·단순 운영이 목표이고, 실시간 푸시(WebSocket)는 원본이 P2 로 미뤘다.
- 프런트 서버 상태는 TanStack Query 5 가 맡는다(CLAUDE.md §1, D-002) — 캐시·재조회·무효화가 이미 있다.
- 함정: 백그라운드 재조회가 **편집 중인 폼을 덮어쓰면** 사용자 입력이 사라지고, 반대로 폼이 오래된 값을 저장하면 다른 사람 변경을 덮는다.

## 3. 선택한 결정

### 3.1 REST 규약 (요약 — 정본은 `contracts/openapi.yaml`)

| 항목 | 규칙 | 근거 |
|---|---|---|
| 기본 경로 | `/api/v1`, 프런트는 상대 경로만 | D-012 |
| 리소스·필드 | 경로 kebab-case 복수 명사, JSON camelCase, enum UPPER_SNAKE | D-008 |
| 날짜·시각 | `YYYY-MM-DD`, ISO-8601 UTC `…Z` | D-007 |
| 페이지 | `page`(0부터)·`size`(기본 20, 최대 100)·`sort`(허용 목록) → `{items, page, size, totalElements, totalPages}`. 모든 정렬의 마지막 키는 서버가 덧붙이는 `id`(방향은 마지막 정렬 키를 따름). 보드·타임라인은 페이지 대신 **응답 상한** 2,000건 — 넘으면 정해진 순서로 앞에서부터 채우고 `truncated: true`(데이터 상한이 아니다 — 생성·복원에 `LIMIT_EXCEEDED` 없음) | D-011, D-045 P-09, D-048 A-04·A-22 |
| 오류 | `application/problem+json` + `code`·`fieldErrors`·`traceId`·`currentVersion`. 코드 이름과 HTTP 상태(코드마다 하나)의 정본은 계약 `ErrorCode`, 필드 오류는 `FieldErrorCode`. 400·422·409 경계는 D-048 A-16 원칙(① 요청만으로 판정 400 ② 서버 상태와 비교 422 ③ 보관된 자신·상위의 수정 409 `*_ARCHIVED` ④ 다른 쓰기에서 보관된 리소스 참조 422)과 승인된 예외(E-2·E-3 — D-049) | D-010, D-028, D-048, D-049 |
| 검사 순서 | CSRF(403) → 인증(401) → 요청 형식(**경로 → 쿼리 → 본문** — 경로 ID 형식 오류는 404, 그 밖 400·413·415) → 리소스 접근(404) → 역할(403) → 상태 충돌(409)·도메인 규칙(422) | 계약 README §2.2, D-049 |
| 동시성 | 바꾸는 요청은 본문에 `version` 필수, 응답에 `version` 포함 | D-009 |
| 응답 필드 | 항상 존재 + nullable(누락 대신 `null`) | D-028 |
| 상태 코드 | 200 조회·수정, **201 생성(만든 리소스 표현을 본문으로 — `Location` 헤더 없음)**, 202 재설정 요청, 204 본문 없는 삭제·로그아웃·알림 읽음, 400 `VALIDATION_FAILED`·`MALFORMED_REQUEST`·자격 증명 입력 오류 3종(E-2), 401 `AUTHENTICATION_REQUIRED`·`INVALID_CREDENTIALS`, 403 `ACCESS_DENIED`·`CSRF_INVALID`, 404 `RESOURCE_NOT_FOUND`, 405 `METHOD_NOT_ALLOWED`, 409 충돌·보관·이미 있음(`VERSION_CONFLICT`·`*_ARCHIVED`·`MEMBER_ALREADY_EXISTS`·`DEPENDENCY_ALREADY_EXISTS`·`CUSTOM_FIELD_KEY_DUPLICATE`·`TASK_ALREADY_IN_MILESTONE`·`EMAIL_ALREADY_REGISTERED`·`COMMENT_DELETED`), 413 `PAYLOAD_TOO_LARGE`, 415 `UNSUPPORTED_MEDIA_TYPE`·`FILE_TYPE_NOT_ALLOWED`, 422 업무 규칙 위반(개수 상한 `LIMIT_EXCEEDED` 포함), 429 `RATE_LIMITED`, 500 `INTERNAL_ERROR` — 전체 목록은 계약 | 계약 |
| 전용 엔드포인트 | 상태 변경(`PATCH /tasks/{id}/status`)·일정 변경(`…/schedule`)·참여자 교체(`PUT …/participants`)는 칸반·간트·참여자 UI 의 원자적 동작을 위해 따로 둔다 — 본문 전체가 그 동작의 입력 | 원본 §9 |

### 3.2 PATCH 의 3상태 (의미는 계약에 명시, 구현 방식은 Proposed)

`PATCH /tasks/{id}` 같은 부분 수정에서(계약: "보낸 필드만 바뀐다 — 생략 = 그대로, `null` = 비움(nullable 필드만)")

| 요청 본문 | 의미 |
|---|---|
| 필드 없음 | 변경하지 않는다 |
| `"assigneeId": null` | 지운다(nullable 필드만, 그 외는 400 `VALIDATION_FAILED`) |
| `"assigneeId": "…"` | 그 값으로 바꾼다 |
| 계약에 없는 필드 | 400 `VALIDATION_FAILED`(필드 오류 `UNKNOWN_FIELD`) — 오타·바꿀 수 없는 필드(`fieldType` 등)가 조용히 무시되지 않는다 |

- 백엔드는 이 셋을 구분하는 타입(`shared.presentation` 의 `PatchField<T>` 와 Jackson 3 역직렬화기)을 쓴다 **[Proposed]**. **평범한 record 필드는 "없음"과 `null` 이 둘 다 `null` 이 되어 "안 보낸 필드를 지우는" 조용한 데이터 손실**이 생긴다.
- 알 수 없는 필드 거부는 **Spring Boot 기본값과 다르다**(Boot 의 Jackson 구성은 알 수 없는 속성을 무시 — `FAIL_ON_UNKNOWN_PROPERTIES=false`) → [구현 — P1-T06] `application.yml` 의 `spring.jackson.deserialization.fail-on-unknown-properties: true` 로 켜고, `shared.presentation.rest.RequestErrors` 가 그 예외를 400 `VALIDATION_FAILED` + 필드 오류 `UNKNOWN_FIELD` 로 바꾼다(`RequestValidationTest`). 응답 직렬화에는 영향이 없다. 본문 자체를 해석할 수 없으면(깨진 JSON·빈 본문·뒤에 붙은 토큰·최상위 타입 불일치) 400 `MALFORMED_REQUEST`.
- 필수 요청 필드는 primitive 대신 wrapper + `@NotNull` 로 선언한다(D-049 — Jackson 3 에서 primitive 의 null·누락은 `REQUIRED` 가 아니라 `INVALID_FORMAT` 이 된다, ADR-002 §3.5).
- 사용자 정의 필드 값 목록은 같은 원리의 병합 의미를 따른다(ADR-004 §3.4).

### 3.3 폴링 — 화면별 주기 [Proposed, 알림 60초만 D-026]

전역 기본값(TanStack Query):

| 옵션 | 값 | 이유 |
|---|---|---|
| `staleTime` | 30초 | 화면 전환마다 같은 데이터를 다시 받지 않는다 |
| `refetchOnWindowFocus` | `true` | 다른 탭·앱에서 돌아오면 최신으로 |
| `refetchIntervalInBackground` | `false` | 보이지 않는 탭은 폴링하지 않는다(서버 부하·세션 연장 억제) |
| `retry`(조회) | 4xx 는 0회, 네트워크·5xx 는 최대 2회 | 401·403·404 를 재시도해도 결과는 같다 |
| `retry`(변경) | 0회 | 같은 변경이 두 번 적용되는 것을 막는다 |

화면별:

| 화면 | 조회 | 주기 | 그 밖의 재조회 계기 |
|---|---|---|---|
| 전역 헤더 알림 배지 | 읽지 않은 알림 수 | **60초**(D-026) | 포커스, 알림 읽음 처리 후 |
| 알림 목록(열려 있을 때) | 알림 페이지 | 60초 | 포커스 |
| 칸반 보드 | `GET /projects/{id}/board` | 30초 | 포커스, 상태 변경 성공 후 무효화. **드래그 중에는 재조회를 미룬다** |
| Task 상세(열려 있을 때) | Task + 댓글 | 30초 | 포커스, 수정·댓글 작성 후 |
| Task 리스트 | 목록 페이지 | 없음 | 포커스, 생성·수정 후 무효화 |
| 간트 | 타임라인 + 마일스톤 | 없음 | 포커스(드래그 중 제외), 일정 변경 후 |
| 대시보드·내 업무 | 각 집계 | 120초 | 포커스 |
| 목록·설정 화면(워크스페이스·프로젝트·필드·상태) | 각 목록 | 없음 | 포커스, 변경 후 |

**편집 중 보호**:
- 폼(RHF)은 편집을 시작할 때의 값과 `version` 을 스냅숏으로 잡는다. 백그라운드 재조회는 읽기 화면만 갱신하고 **폼을 리셋하지 않는다**.
- 재조회로 더 새 `version` 이 보이면 "다른 사용자가 이 Task 를 바꿨습니다" 배너를 띄울 수 있다(선택). 저장 시 서버가 `version` 으로 판정해 409 → 충돌 UI(ADR-011 §3.5).

**폴링 중 오류**:
- 401 → 폴링을 멈추고 로그인 화면으로(세션 만료).
- 404 → "접근할 수 없거나 삭제됨" 상태 화면(권한이 회수됐을 수 있다).
- 5xx·네트워크 → 화면 유지 + 조용한 재시도, 계속되면 오류 표시.

**변경 후 무효화**: 변경 성공 시 영향받는 쿼리 키(그 Task 상세, 그 프로젝트의 리스트·보드·타임라인, 대시보드)를 `invalidateQueries` 한다. 다른 사용자 화면은 위 주기·포커스로 따라온다.

### 3.4 상향 데이터가 든 응답 [구현 채택 — AR-15]

계약은 하위 모듈 응답에 상위 모듈 데이터를 필수로 넣는 곳이 4개다(`CurrentUser.personalWorkspaceId`, `Project.taskCounts`, `WorkflowStatus.taskCount`, `TaskSummary.milestone`·`Timeline.milestones`). 하위 모듈이 상위 모듈을 부르면 순환이므로 **조회 SPI** 로 채운다(overview §3.3·§4.2 E8). 새 상향 필드를 계약에 넣을 때는 먼저 프런트 조합으로 풀 수 있는지 본다 — 폴링 주기가 있는 화면(보드·Task 상세)에서 항목마다 추가 요청이 생기면 부하가 커지므로, 그런 경우에만 SPI 를 추가한다.

### 3.5 부하 추정

동시 사용자 100명이 모두 보드를 열어 둔 최악의 경우: 배지(1/60초) + 보드(1/30초) ≈ 100 × (1/60 + 1/30) ≈ **5 요청/초**. 단일 인스턴스로 충분하다. 보드 응답은 **응답 상한** 2,000건(`truncated` — D-048 A-04)이 있으므로 한 응답의 크기는 묶여 있다 — 다만 프로젝트의 활성 Task 수 자체는 제한하지 않으므로 그보다 큰 프로젝트의 조회 비용은 Phase 7 성능 시나리오에서 측정하고, 응답 크기가 문제면 필드 축소·조건부 요청(ETag)을 검토한다(Phase 5·7 측정).

### 3.6 WebSocket·SSE 는 P2

도입 기준(그때 결정): 폴링 지연(최대 30초)이 업무에 실제 문제를 일으킨다는 사용자 피드백, 또는 폴링 부하가 측정상 병목. 도입하더라도 REST 를 진실의 원천으로 두고 푸시는 "이 쿼리 키를 무효화하라"는 신호만 보낸다(§7).

## 4. 대안

| 대안 | 기각 이유 |
|---|---|
| WebSocket(STOMP 등) | 원본 P2. 인증(세션 쿠키 + CSRF)·재연결·다중 인스턴스(브로커/스티키 세션) 설계가 필요하다 |
| SSE | WebSocket 보다 단순하지만 장기 연결이 nginx 버퍼링·타임아웃 설정과 스레드/연결 수를 요구한다. P2 와 함께 검토 |
| 롱 폴링 | 서블릿 스레드·연결을 오래 쥔다. 이점이 적다 |
| ETag/304 조건부 GET | 대역폭은 줄지만 서버 쿼리는 그대로. 측정 후 필요하면 추가(D-009 의 `If-Match` 동시성 기각과는 별개) |
| GraphQL | 스택 밖. 계약 우선 OpenAPI 체계(D-028)와 중복 |
| 모든 화면 짧은 주기(5~10초) | 부하 대비 이득이 작고, 편집 중 깜빡임과 세션 연장 문제가 커진다 |

## 5. 장점과 단점

| 장점 | 단점 |
|---|---|
| 서버에 상태 없는 연결 — 단일 인스턴스·재기동에 강하다 | 다른 사람의 변경이 최대 30~120초 늦게 보인다 |
| TanStack Query 기본 기능만으로 구현된다 | 화면이 열려 있는 동안 주기적 부하가 생긴다 |
| REST·계약 테스트 체계를 그대로 쓴다 | 보이는 탭의 폴링이 세션 유휴 만료를 늦춘다(§6) |

## 6. 보안 및 운영 영향

- **세션 유휴 만료가 사실상 "탭을 닫거나 숨길 때까지"로 바뀐다**: 화면이 보이는 동안 폴링 요청이 세션을 계속 갱신한다. 공용 PC 에서 로그인한 채 자리를 비우면 세션이 살아 있다 → 완화 **[Proposed, P1]**: 프런트 무입력 감지(예: 60분 동안 키·마우스 입력 없음) 시 자동 로그아웃.
- 폴링 엔드포인트는 인증 필요, CSRF 불필요(GET). 레이트 리밋은 인증 엔드포인트에만(D-031).
- 접근 로그 양이 늘어난다 — 폴링 요청을 INFO 로 하나하나 남기지 않는다(접근 로그는 nginx 에서 샘플링·보존 기간 관리).
- 권한이 회수된 사용자는 다음 폴링에서 404 를 받는다(서버가 매 요청 인가).

## 7. 변경 시 마이그레이션 영향

| 변경 | 영향 |
|---|---|
| SSE/WebSocket 추가 | 서버: 변경 이벤트(이미 있는 도메인 이벤트) → 커밋 후 "무효화 대상 쿼리 키" 푸시. 프런트: 해당 키 `invalidateQueries`. 폴링 주기는 길게 늘려 안전망으로 유지. REST 계약 변경 없음 |
| 폴링 주기 조정 | 프런트 설정만 |
| 파괴적 API 변경 | `/api/v2` 신설 또는 새 필드 추가 방식. 계약 → 백엔드 → 프런트 → 테스트 순(D-028) |

## 8. 구현 시 확인할 항목

- [ ] TanStack Query 전역 기본값(§3.3 표)이 한 곳(`QueryClient` 생성부)에 있다.
- [ ] 알림 배지 60초, 보드·Task 상세 30초, 대시보드 120초, 그 외 주기 없음 — 화면별 쿼리 옵션 테스트 또는 리뷰. — 알림 배지 60초(P6-T04 RTL)·**대시보드 120초**(통합 대시보드·내 업무·프로젝트 개요 탭 — P7-T02 RTL, D-082) 검증. 남음: 보드·Task 상세 30초(D-075 — 아직 Proposed).
- [x] 보이지 않는 탭에서 폴링이 멈춘다(`refetchIntervalInBackground: false`). — 폴링하는 화면 전부(알림 배지 — P6-T04, 대시보드 — P7-T02)에서 가짜 타이머 RTL 로 검증(숨은 탭 멈춤·다시 보이면 즉시 — D-082).
- [ ] 편집 중인 Task 폼이 백그라운드 재조회로 리셋되지 않는다(RTL 테스트: 입력 후 쿼리 데이터 갱신 → 입력 유지).
- [ ] 보드 드래그 중 재조회가 카드 위치를 되돌리지 않는다.
- [ ] 401 응답 시 폴링이 멈추고 로그인으로 이동한다.
- [ ] PATCH 3상태: 필드 생략 → 값 유지, `null` → 지움, nullable 아닌 필드에 `null` → 400 `VALIDATION_FAILED` (백엔드 통합 테스트).
- [ ] 알 수 없는 필드가 든 요청 본문 → 400 `VALIDATION_FAILED` + 필드 오류 `UNKNOWN_FIELD`(Boot 기본값인 "무시"가 아님을 테스트로 고정) — P1-T06 구현·테스트 있음(`application.yml`, `RequestValidationTest`), 통과 여부는 Phase 1 게이트 실행 기록으로 확인(이 작업에서는 실행하지 않음).
- [ ] 계약의 모든 바꾸는 요청에 `version` 이 필수로 표시돼 있다.
- [ ] 생성(201) 응답에 `Location` 헤더가 없고 본문이 만든 리소스 표현이다(계약 README §7).
- [ ] 보드·타임라인이 2,000건을 넘으면 정해진 순서로 앞에서부터 채우고 `truncated: true` — 오류가 아니다(D-048 A-04).
