# ADR-004: 사용자 정의 필드 저장 모델

| 항목 | 내용 |
|---|---|
| 날짜 | 2026-10-25 |
| 근거 결정 | D-021(사용자 정의 필드), D-021a(활성 필드 50), D-021b(NUMBER 유효 15자리·소수 9자리), D-019(복합 FK), D-018(보관), D-009(version), D-035·D-041 P-08(`field_key` 는 `utf8mb4_nopad_bin`), D-041(P-03 USER 값 정리, P-07 복합 키 순서, C-04), D-044(값 변경 이력), D-046(값 테이블 소유 = customfield), D-048(A-16 오류 코드 경계, A-19 DATETIME 소수 초, A-23 옵션 100), D-049(`CUSTOM_FIELD_ARCHIVED` 409 · 보관된 필드에 값 쓰기 422 `CUSTOM_FIELD_NOT_IN_PROJECT`), D-050(필드 오류의 `field` 경로 — Q-18), D-060(오류 위치의 정본), D-062(보관 옵션 판정·응답 순서·잠금) |
| 관련 | ADR-002(모듈 경계), ADR-010(USER 값과 구성원), ADR-011(활동 이력 형식), `architecture-overview.md` §3·§4, `docs/database/schema-specification.md` §2.20~§2.29 |
| 갱신 | 2026-10-25 P0-T08-ADR — 오류 코드·HTTP 상태를 계약(D-049)에, 컬럼 이름을 스키마 명세에 맞춤, 전체 Accepted · 2026-10-31 P4-T06 — §3.3 5 번 보관 옵션 판정(D-062), §3.4 MULTI_SELECT 응답 순서·§3.5 `apply` 인자 순서를 코드에 맞춤 |

## 1. 상태

**Accepted** — 타입별 값 테이블, `field_type`·`field_key` 불변, 삭제 대신 보관, 필수 검증 범위(D-021), 활성 필드 50(D-021a)·필드당 활성 옵션 100(D-048 A-23), **NUMBER 는 유효 숫자 15자리 이하·소수 9자리 이하**(D-021b — 이 ADR 의 초안 제안이 채택됨), 값 테이블 8종의 소유 모듈 = `customfield` 와 그 쓰기 경로(§3.5, D-046), 보관된 필드 자신·옵션의 수정은 409 `CUSTOM_FIELD_ARCHIVED`·보관된 필드에 값 쓰기는 422 `CUSTOM_FIELD_NOT_IN_PROJECT`(D-049).
**계약·스키마에 반영됨** — USER 값의 구성원 복합 FK(`fk_task_field_user_values__project_members`), 요청 형식 `customFieldValues: [{fieldId, fieldType, value}]`(계약 `CustomFieldValueInput`)와 "요청은 보낸 필드만 바꾼다"는 병합 의미(계약 README §9), 오류 코드·HTTP 상태(계약 `ErrorCode` — 이 ADR 의 코드는 그것을 옮긴 것).
**Proposed** — 없음.

## 2. 문맥과 문제

- 프로젝트마다 다른 속성(고객사, 예상 공수, 검토자…)을 붙여야 한다. 기본 컬럼(`title`·`priority`·`due_date` 등)과는 분리한다(원본 §1.4).
- 원본 §6 은 타입별 값 테이블 8종을 명시하고 "모든 값을 단일 JSON 컬럼에 저장하는 방식은 기본 설계로 채택하지 않는다"고 했다.
- 지켜야 할 무결성(원본 필수 시나리오 5·6·13): 필드와 Task 가 같은 프로젝트, 옵션이 그 필드 소속, 값이 필드 타입과 일치, 필수 필드 누락 거부, 필드 보관·유형 변경으로 기존 값이 손상되지 않음.
- 함정: 필드가 **나중에** 필수가 되면, 값이 없는 기존 Task 의 무관한 수정(제목 변경)까지 막히면 안 된다(D-021).

## 3. 선택한 결정

### 3.1 저장 구조 — 정의 1 + 옵션 1 + 값 8

컬럼·제약의 정본은 `docs/database/schema-specification.md` §2.20~§2.29 다(아래는 그 요약 — 이름은 명세 그대로).

| 테이블 | 핵심 컬럼 | 무결성 |
|---|---|---|
| `custom_field_definitions` | `id`, `project_id`, `field_key`(`^[a-z][a-z0-9_]{1,49}$`, `utf8mb4_nopad_bin`), `name`, `field_type`, `required`, `position`, `settings`(JSON 객체), `archived_at`, `version` | `uq_custom_field_definitions__project_id_field_key` — 보관 포함 유니크. `uq_custom_field_definitions__project_id_id_field_type` `(project_id, id, field_type)` 를 값 테이블 FK 대상으로 |
| `custom_field_options` | `id`, `field_id`, `label`, `color`, `position`, `archived_at`, `version` | `uq_custom_field_options__field_id_id` `(field_id, id)` |
| `task_field_text_values` | `text_value TEXT` | 아래 공통 + CHECK 1~5,000자 |
| `task_field_number_values` | `number_value DECIMAL(38,9)` | 앱이 유효 15자리·소수 9자리로 먼저 거른다(D-021b — DB 는 소수 10자리 이상을 오류 없이 반올림하므로) |
| `task_field_date_values` | `date_value DATE` | |
| `task_field_datetime_values` | `datetime_value DATETIME(6)` UTC | |
| `task_field_boolean_values` | `boolean_value BOOLEAN` | CHECK `IN (0, 1)` |
| `task_field_option_values` | `option_id` | `(field_id, option_id) → custom_field_options(field_id, id)` |
| `task_field_multi_option_values` | `option_id` — 값 하나당 행 하나, PK `(task_id, field_id, option_id)` | 같은 옵션 FK, 앱 검증 ≤ 50개 |
| `task_field_user_values` | `user_id` | `(project_id, user_id) → project_members(project_id, user_id)`(`fk_task_field_user_values__project_members`) — 구성원 제거 때 앱이 먼저 지운다(D-041 P-03) |

값 테이블 공통(D-019, 복합 키 순서는 D-041 P-07 — 범위 컬럼이 앞):
- 컬럼 `task_id`, `field_id`, `project_id`, `field_type`(테이블마다 고정값 DEFAULT + CHECK, 예: `ck_task_field_number_values__field_type` = `'NUMBER'`).
- `(project_id, task_id) → tasks(project_id, id)` — Task 와 필드가 **같은 프로젝트**.
- `(project_id, field_id, field_type) → custom_field_definitions(project_id, id, field_type)` — 필드가 그 프로젝트 소속이고 **타입이 테이블과 일치**. 값이 하나라도 있으면 필드 `field_type` 변경도 이 FK 가 막는다(ON UPDATE RESTRICT).
- 단일 값 테이블은 PK `(task_id, field_id)` — 한 Task 에 한 필드 값 하나. 값 테이블에는 `version` 이 없다 — 값 변경은 Task 수정이라 `tasks.version` 을 올린다(명세 §1.5).

결과: 다른 프로젝트 필드에 값을 쓰거나, NUMBER 필드 값을 TEXT 테이블에 넣는 SQL 은 **애플리케이션 버그가 있어도 DB 가 거부**한다.

### 3.2 불변·보관 규칙 (D-021)

| 대상 | 규칙 | 위반 시 |
|---|---|---|
| `field_type` | 바꿀 수 없다 — 수정 요청 스키마에 필드 자체가 없고, 보내면 알 수 없는 필드로 거부된다. 바꾸려면 보관 후 새 필드 | 400 `VALIDATION_FAILED`(필드 오류 `UNKNOWN_FIELD`) |
| `field_key` | 바꿀 수 없다(위와 같음), 보관 포함 프로젝트 안 유니크 | 생성 시 중복 → 409 `CUSTOM_FIELD_KEY_DUPLICATE` |
| 필드 보관 — 필드 **자신**의 수정 | 보관된 필드의 수정·옵션 추가·옵션 수정·옵션 보관은 거부(보관된 리소스 자신 또는 그것이 담은 것의 수정 — 원칙 ③, D-049) | 409 `CUSTOM_FIELD_ARCHIVED` |
| 필드 보관 — **값** | 값 보존, 폼·**Task 응답의 `customFieldValues` 에서 빠짐**, **필수 해제로 취급**, 새 값 쓰기 불가. 값 쓰기는 "다른 쓰기에서 보관된 리소스를 참조"(원칙 ④)라 "이 프로젝트의 활성 필드가 아님"으로 묶는다(D-049). 복원(`/custom-fields/{id}/restore`)하면 보존된 값이 다시 보인다(계약) | 422 `CUSTOM_FIELD_NOT_IN_PROJECT` |
| 옵션 보관 | 기존 값은 표시용으로 유지, 새로 선택 불가(원칙 ④) | 422 `CUSTOM_FIELD_OPTION_INVALID` |
| 개수 상한 | 프로젝트당 **활성** 필드 50개(D-021a), 필드당 활성 옵션 100개(D-048 A-23) — 복원도 상한 검사. 동시 요청이 경쟁해도 넘지 않게 부모 행 잠금(ADR-011 §3.4) | 422 `LIMIT_EXCEEDED` |
| Task 보관 | 보관된 Task 의 값 쓰기 불가(D-018) | 409 `TASK_ARCHIVED` |

### 3.3 검증 순서와 오류 코드

Task 생성·수정의 사용자 정의 필드 부분은 이 순서로 검사한다(앞에서 실패하면 뒤는 보지 않는다). 순서는 계약 README §2.2 의 검사 순서(요청 형식 → 리소스 접근 → 역할 → 409 → 422, D-049)를 따른다.

| 순서 | 검사 | 오류 |
|---|---|---|
| 0 | 요청 스키마: `fieldType` 판별자별 값 형식, TEXT ≤ 5,000자, MULTI_SELECT 1~50개·중복 없음, NUMBER 유효 15자리·소수 9자리 이하(D-021b), DATETIME 소수 초 6자리 이하(D-048 A-19), 같은 `fieldId` 두 번 | 400 `VALIDATION_FAILED`(필드 오류 `TOO_LONG`·`OUT_OF_RANGE`·`INVALID_FORMAT`·`DUPLICATE` 등) — 프로젝트 접근 확인 **전**이라 필드를 아직 해석하지 않았으므로 `field = customFieldValues.<제출한 fieldId>`(D-050) |
| 1 | 권한: Task 의 프로젝트를 읽을 수 있는가 / MEMBER 이상인가(ADR-005) | 404 `RESOURCE_NOT_FOUND` / 403 `ACCESS_DENIED` |
| 2 | 프로젝트·Task 보관 여부(바깥부터) | 409 `PROJECT_ARCHIVED` → 409 `TASK_ARCHIVED` |
| 3 | `fieldId` 가 **이 프로젝트의 활성** 정의인가 — 프로젝트 범위 안에서만 조회, 없음·다른 프로젝트·**보관됨**을 한 코드로(D-049, 원칙 ④) | 422 `CUSTOM_FIELD_NOT_IN_PROJECT` |
| 4 | 제출한 `fieldType` 이 필드 정의의 유형과 같은가 | 422 `CUSTOM_FIELD_TYPE_MISMATCH` |
| 5 | 옵션이 그 필드의 **활성** 옵션이거나 **그 Task 가 이미 가진** 옵션인가 — 이미 가진 보관 옵션은 다시 보내도 유지, 보관 옵션을 새로 지정하면 거부(D-062) / USER 값이 프로젝트의 명시적 구성원인가 | 422 `CUSTOM_FIELD_OPTION_INVALID` / 422 `CUSTOM_FIELD_VALUE_INVALID` |
| 6 | 제출 후 상태에 활성 필수 필드가 모두 있는가(§3.4) | 422 `CUSTOM_FIELD_REQUIRED`(`fieldErrors` 에 빠진 필드) |

3 번에서 다른 프로젝트의 필드든 존재하지 않는 ID 든 보관된 필드든 **같은 오류**를 준다(UUID 존재 여부를 흘리지 않는다, overview §6). **오류 위치 `fieldErrors[].field`(D-050)**: 이 프로젝트의 필드(보관 포함)로 해석되면 `customFieldValues.<fieldKey>`, 해석되지 않으면(없음·다른 프로젝트) 클라이언트가 보낸 값 그대로 `customFieldValues.<제출한 fieldId>` — 다른 프로젝트 필드의 존재·`fieldKey` 를 드러내지 않는다. 0 번(접근 확인 전)도 `fieldId` 경로다. 초안의 "필드 보관 → 409 `CUSTOM_FIELD_ARCHIVED`" 단계는 D-049 로 3 번에 흡수됐다 — `CUSTOM_FIELD_ARCHIVED`(409)는 필드 관리 오퍼레이션(필드 수정·옵션 추가·수정·보관)에서만 나온다.

5 번의 보관 옵션 판정(D-062)은 D-021 의 "쓰기 시 활성 옵션만 허용"을 계약 원문("보관된 옵션은 **새로** 선택할 수 없고 이미 저장된 값의 표시는 유지된다" — `archiveCustomFieldOption`)에 맞춰 정밀화한 것이다. 판정 집합 = 그 필드의 활성 옵션 ∪ 그 Task 에 지금 저장된 옵션(SINGLE_SELECT·MULTI_SELECT 모두, 생성 때는 저장된 값이 없으므로 활성 옵션만). 엄격하게 읽으면 보관 옵션 값을 가진 MULTI_SELECT 에 옵션 하나를 더하려 해도 보관 옵션을 먼저 빼야 하고, 폼이 바뀌지 않은 값을 다시 보내기만 해도 저장이 막힌다. 판정 근거가 서버에 저장된 값이라 무결성·권한 영향은 없다. 한 번 뺀 보관 옵션은 다시 고를 수 없다(새 지정). 구현: `CustomFieldValueService.apply` 의 ⑤.

### 3.4 API 값 표현과 필수 검증 범위

요청: `customFieldValues: [{ "fieldId": "…", "fieldType": "NUMBER", "value": … }]` — `fieldType` 을 판별자로 하는 `oneOf`(계약 `CustomFieldValueInput`). 형식·응답의 정본은 계약이고, 아래는 의미 규칙이다.

| 타입 | JSON 값 | 비고 |
|---|---|---|
| TEXT | string(≤ 5,000자) | 일반 텍스트로 렌더링(HTML 아님) |
| NUMBER | number | **유효 숫자 15자리 이하·소수점 이하 9자리 이하**(D-021b — 초안 제안 채택), 넘으면 400 `VALIDATION_FAILED`(`OUT_OF_RANGE`). 서버는 `BigDecimal` 로 파싱한다(double 경유 금지). 저장은 `DECIMAL(38,9)` 그대로(D-021). 이유: 브라우저는 JSON number 를 IEEE 754 double 로 읽는다 — 15자리를 넘으면 화면에 보이는 값이 저장값과 달라지고, 그 값을 다시 저장하면 **조용히 바뀐다**. 15자리 이하는 10진 → double → 10진 왕복이 보존된다. 그리고 MariaDB 는 소수 10자리 이상을 오류 없이 반올림하므로(실측) 앱이 먼저 거부해야 한다 |
| DATE | `"YYYY-MM-DD"` | |
| DATETIME | ISO-8601 UTC `"…Z"` | 소수 초 최대 6자리(`DATETIME(6)`) — 7자리 이상은 반올림·절삭하지 않고 400 `VALIDATION_FAILED`(`INVALID_FORMAT`)(D-048 A-19) |
| BOOLEAN | `true`/`false` | |
| SINGLE_SELECT | optionId | |
| MULTI_SELECT | optionId 배열(1~50개, 중복 금지) | 값 = 집합(응답 순서는 필드 정의의 `options` 와 같다 — 활성 먼저 → `position` → `id`, D-062). 모두 비우려면 빈 배열이 아니라 `null`(계약) |
| USER | userId | 프로젝트의 명시적 구성원(역할 무관) — 아니면 422 `CUSTOM_FIELD_VALUE_INVALID` |

- `value: null` = 값 지우기(계약). **목록에 없는 필드 = 변경 없음**(병합 의미 — 계약 README §9 "요청은 보낸 필드만 바꾼다") — D-021 의 "제출 후 상태"를 그대로 구현하는 방식.
- 필수 검증(D-021):
  - **생성**: 활성 필수 필드가 모두 non-null 이어야 한다.
  - **사용자 정의 필드를 제출하는 수정**: (기존 값 + 이번 변경)을 합친 상태에 활성 필수 필드가 모두 있어야 한다.
  - **사용자 정의 필드를 제출하지 않는 수정**(제목·상태·일정 등): 필수 검증을 하지 않는다 — 나중에 필수가 된 필드 때문에 무관한 수정이 막히지 않게.
  - 보관된 필드는 필수로 보지 않는다.

### 3.5 모듈 경계와 쓰기 경로 [Accepted — D-046]

- `customfield` 모듈이 정의·옵션·**값 8개 테이블**을 소유하고 타입별 검증을 한다 — 값 쓰기·검증은 `customfield` 의 application API 로만(D-046). 값은 Task 의 트랜잭션 안에서 쓰여야 하므로 `task` 가 `customfield` 를 부른다(task → customfield, 허용 목록 안).
  - `CustomFieldValueService.apply(projectId, taskId, inputs, mode)` → 검증 + upsert/delete + **변경 내역(필드별 이전/이후)** 반환. task 가 이것으로 활동 이력을 쓰고 `tasks.version` 을 올린다(값은 Task 애그리거트의 일부 — 수정 요청의 `version` 하나로 충돌을 판정).
  - 목록 화면: `CustomFieldValueQuery.valuesFor(taskIds)` 로 **일괄 조회**(N+1 금지).
  - 구성원 제거(D-019a·D-041 P-03): task 의 `ProjectMemberRemoving` 리스너가 `CustomFieldValueService.clearUserValues(projectId, userId)` 를 불러 그 사람을 가리키는 USER 값을 **보관된 Task 까지 포함해** 지우고(FK 는 보관 여부를 모른다) 활동 이력(`cause = MEMBER_REMOVED`)을 남긴다(customfield 는 task 를 모르므로 활동 기록은 task 가 한다).
- 필드 정의 관리(생성·수정·보관·옵션)는 프로젝트 MANAGER(D-013).
- `settings` JSON 은 타입별 설정 record 로 역직렬화해 검증한다 — 알 수 없는 키 거부, 값은 절대 넣지 않는다.

## 4. 대안

| 대안 | 기각 이유 |
|---|---|
| 단일 JSON 컬럼(`tasks.custom_values`) | 원본 §6 이 기본 설계로 금지. 타입·옵션·구성원 FK 를 걸 수 없고 값 검색·정렬 인덱스가 어렵다 |
| 값 테이블 하나 + 타입별 nullable 컬럼(EAV 변형) | "타입과 값 컬럼 일치"를 CHECK 로 걸 수는 있으나 옵션·사용자 FK 가 같은 테이블의 nullable 컬럼에 몰리고 MULTI_SELECT 는 어차피 별도 테이블이 필요하다. 원본·D-021 이 8개 테이블을 명시 |
| 필드마다 `tasks` 에 컬럼 추가(`ALTER TABLE`) | 런타임 DDL — Flyway 단독 스키마 소유(ADR-003) 위반 |
| 필드 타입 변경 허용 + 값 변환 | 변환 불가 값의 손실·부분 실패. D-021 이 금지 |
| 필드 삭제(물리) | 기존 값·활동 이력이 깨진다. 보관으로 대체(원본 §6) |

## 5. 장점과 단점

| 장점 | 단점 |
|---|---|
| 프로젝트·타입·옵션·구성원 일치를 DB 가 강제한다 | 테이블 10개, 조회 시 타입별로 나눠 읽어야 한다(일괄 조회로 상쇄) |
| 타입별 컬럼이라 나중에 값 필터·정렬 인덱스를 걸 수 있다 | 새 타입 추가 = 새 테이블 + 계약 + UI 렌더러 |
| 보관으로 과거 값·이력이 보존된다 | 보관된 필드가 쌓이면 50개 상한·화면 정리 규칙이 필요하다 |

## 6. 보안 및 운영 영향

- 값의 읽기·쓰기 권한은 Task 의 프로젝트 권한을 상속한다(D-013). 필드 정의 관리는 MANAGER.
- TEXT 값과 필드 이름은 사용자 입력이다 — 프런트는 HTML 로 렌더링하지 않는다(XSS). `settings` 는 허용 키만.
- 상한(활성 필드 50 — D-021a, 필드당 활성 옵션 100 — D-048 A-23, 다중 선택 50, TEXT 5,000자)이 저장 공간 남용을 막는다.
- 활동 이력에 값 변경이 남는다(ADR-011 §3.6) — 사용자 정의 필드 값은 그 시점의 표시용 스냅샷 `{fieldKey, name, fieldType, value, display}` 로 **값을 기록**한다(TEXT 포함 — D-044 "설명 외의 텍스트 필드는 값 기록", 계약 `TaskActivity`). 값을 남기지 않는 것은 Task 설명(`DESCRIPTION`)뿐이다.

## 7. 변경 시 마이그레이션 영향

| 변경 | 영향 |
|---|---|
| 새 필드 타입 | 새 값 테이블 마이그레이션 + `custom_field_definitions.field_type` CHECK 확장 + 계약 enum + 프런트 렌더러·Zod 스키마 + 검증기 |
| 필드 값으로 Task 필터·정렬(현재 범위 밖) | 값 테이블에 `ix_…__field_id__value_*` 인덱스 추가 — 구조 변경 없음 |
| NUMBER 를 문자열 표현으로 전환 | 계약 변경(파괴적) → `/api/v1` 안에서는 새 필드 추가 방식으로 |
| 보관 필드 물리 정리(P2) | 값·옵션·이력 참조를 함께 지우는 배치 작업 |

## 8. 구현 시 확인할 항목

- [ ] 마이그레이션 제약 테스트: 다른 프로젝트 필드에 값 INSERT → FK 위반, NUMBER 필드 ID 로 TEXT 테이블 INSERT → FK 위반(`field_type` 불일치), 다른 필드의 옵션 → FK 위반 — 테스트 있음(`migration.CustomFieldConstraintsTest`, P1-T02).
- [ ] API 부정 테스트(코드·상태는 계약 그대로): 다른 프로젝트·없는·**보관된** 필드에 값 → 422 `CUSTOM_FIELD_NOT_IN_PROJECT`(셋이 같은 본문 구조), `fieldType` 불일치 → 422 `CUSTOM_FIELD_TYPE_MISMATCH`, 보관·남의 옵션 → 422 `CUSTOM_FIELD_OPTION_INVALID`, USER 비구성원 → 422 `CUSTOM_FIELD_VALUE_INVALID`, 필수 누락(생성) → 422 `CUSTOM_FIELD_REQUIRED`, 51번째 활성 필드 → 422 `LIMIT_EXCEEDED`, `fieldKey` 중복 → 409 `CUSTOM_FIELD_KEY_DUPLICATE`.
- [ ] 보관된 필드의 수정·옵션 추가·옵션 수정·옵션 보관 → 409 `CUSTOM_FIELD_ARCHIVED`(D-049).
- [ ] 필드를 나중에 필수로 바꾼 뒤 값 없는 기존 Task 의 제목 수정이 성공하고, 사용자 정의 필드를 제출하는 수정은 필수 검증을 받는다.
- [ ] 필드 보관 후 그 값이 Task 응답의 `customFieldValues` 에서 빠지고(DB 에는 보존), 새 값 쓰기는 422 `CUSTOM_FIELD_NOT_IN_PROJECT`, 복원하면 같은 값이 다시 보인다. PATCH 에 `fieldType`·`fieldKey` 를 보내면 400 `VALIDATION_FAILED`(`UNKNOWN_FIELD`).
- [ ] NUMBER: 유효 16자리 이상·소수 10자리 이상 값 거부 → 400 `VALIDATION_FAILED`(`OUT_OF_RANGE`)(D-021b), `0.1`·`123456789.123456789`(18자리 → 거부) 경계 테스트, Jackson 이 NUMBER 를 `BigDecimal` 로 읽는다(double 경유 금지). DATETIME 소수 초 7자리 → 400(`INVALID_FORMAT`).
- [ ] 목록 조회에서 사용자 정의 필드 값 조회 쿼리 수가 Task 수와 무관하다(일괄 조회).
- [ ] 구성원 제거 후 그 사람을 가리키는 USER 값이 **보관된 Task 를 포함해** 0개이고 활동 이력(`cause = MEMBER_REMOVED`)이 남는다.
