# ADR-011: 감사 이력과 동시 수정 충돌

| 항목 | 내용 |
|---|---|
| 날짜 | 2026-10-25 |
| 근거 결정 | D-009(낙관적 잠금, If-Match 기각), D-027·D-027a(활동 이력·감사 로그·감사 대상 추가), D-012(보안 기록의 트랜잭션 분리), D-018(보관), D-019b(소유자 불변식), D-022(의존성 잠금), D-041(P-03 구성원 제거, P-04·C-01 `version` 범위, P-09 `audit_logs`), **D-042(READ COMMITTED·집합 불변식 부모 행 잠금)**, **D-044(활동 원인·설명 이력·VIEWER 강등)**, D-046(상태 보관과 보관된 Task), **D-048(A-02 `cause` NOT NULL 6종, A-07 상태 보관 경쟁, A-23 개수 상한)**, D-049(JDBC URL 격리 수준·1020 방어·추가 상한), D-050(추가 상한의 계수 기준), D-051(`field` 양방향, 감사 이벤트 목록·댓글 삭제 = 감사 이벤트), D-052(공유 잠금 문법·잠금 설계 승인·필드 보관 경쟁 수용), D-059(Task 행끼리의 잠금 순서, 기본 상태 잠금 범위), D-061(상태·전환 규칙 쓰기의 잠금 순서, 기본 상태 단건 잠금), D-062(필드·옵션 쓰기 잠금, D-052 경쟁 해소) |
| 관련 | ADR-003(격리 수준 설정), ADR-005(보안 기록), ADR-009(순환 검사), `architecture-overview.md` §7·§8, 계약 `TaskActivity`, `docs/database/schema-specification.md` §1.5·§2.5·§2.19 |
| 갱신 | 2026-10-25 P0-T08-ADR — D-042·D-044·D-048~D-051 반영, 잠금 표에 소유권 이전·상태 보관 ↔ 지정·개수 상한 추가, 활동 이력을 계약 스냅샷 형식으로, 감사 이벤트 목록을 명세 §2.5 표로 · 2026-10-31 P4-T06 — §3.4 잠금 표에 상태·전환 규칙·필드 정의·옵션 쓰기 행, 상태 행 단건 잠금(D-059 해소), D-052 필드 보관 경쟁 해소, §8 Phase 4 항목 완료 표시(D-061·D-062) · 2026-12-06 WBS 카드 WBS-01(`T-20261206-083724-343b`) — §3.4 에 작업 트리 모양 불변식 행·자손 1,999 행과 "WBS 부록"(모양 변경은 `projects` 배타 첫 잠금, 조상 → 자손, 여러 행은 (깊이, `id`) — 깊이 단계마다 한 문장, D-133, ADR-014) · 2026-12-08 WBS 카드 WBS-14(`T-20261208-090148-0016`) — §3.4 WBS 행·부록의 "계획" 을 구현으로(카드 WBS-03~WBS-06), 부록에 WBS-03 의 중간 `lockByDepth`·집계 쓰기 면제·시험 결과, 자손 1,999 행의 면제(최상위로 옮기기·복원)를 D-128 에 맞춤, §1·§3.6 활동 원인 7종(`SUBTASK_ROLLUP` — D-129) |

## 1. 상태

**Accepted** — `version` 낙관적 잠금과 409 `VERSION_CONFLICT`(+`currentVersion`), 바꾸는 모든 요청의 `version` 필수, 조용한 덮어쓰기 금지, `If-Match` 대안 기각(D-009). 활동 이력 같은 트랜잭션 기록, 감사 로그 추가 전용·민감정보 금지(D-027).
**Accepted (D-042·D-049)** — 격리 수준 READ COMMITTED(풀·JDBC URL·cnf)와 오류 1020 의 409 방어 번역(§3.3), 집합 불변식의 부모 행 잠금·잠금 순서(§3.4 — D-042 가 "잠금 순서는 ADR-011 을 따른다"로 채택).
**Accepted (D-048 A-07)** — 상태 보관 ↔ 상태를 지정하는 쓰기의 잠금 쌍(§3.4).
**Accepted (계약·D-044·D-046)** — 시스템 변경의 version 증가(§3.1), 활동 이력 형식 — 그 시점의 표시용 스냅샷, `cause` NOT NULL 7종(D-048 A-02 의 6종 + V11 의 `SUBTASK_ROLLUP` — D-129), 설명 변경은 값 없이(§3.6), `type`↔`field` 양방향(D-051), 감사 대상과 `event_type` 목록(D-027a·D-051 — 명세 §2.5 표, §3.7).
**Proposed** — 개수 상한별로 잠그는 부모 행(§3.4 의 세부 표), 감사 로그 쓰기 메서드 구성(`record`/`recordIndependently`)·로그인 실패 때 입력 문자열 비저장·DB 권한 분리(§3.7).

## 2. 문맥과 문제

- 원본 §8: "낙관적 잠금 또는 `If-Match` 로 충돌을 감지한다. 최신 데이터를 조용히 덮어쓰지 않고 명확한 충돌 응답을 반환한다." 필수 시나리오 9.
- 원본 §1.4: "중요한 변경은 감사 이력에 남긴다."
- MariaDB 12.3 기본 설정에서 D-009 의 SQL 패턴이 기대대로 동작하는지 확인이 필요했다 → §3.3 실측.
- 낙관적 잠금은 **같은 행**을 두 사람이 바꾸는 경우만 잡는다. "마지막 OWNER 두 명을 동시에 강등"이나 "소유권을 B 에게 넘기는 동안 다른 MANAGER 가 B 를 강등"처럼 **서로 다른 행**을 바꿔 집합 규칙을 깨는 경우(write skew)는 못 잡는다.

## 3. 선택한 결정

### 3.1 낙관적 잠금 (D-009)

- 대상(스키마 명세 §1.5 — **14개**): D-009 의 8개 `workspaces`, `projects`, `tasks`, `workflow_statuses`, `custom_field_definitions`, `custom_field_options`, `milestones`, `task_comments` + D-041 P-04 의 6개 `users`, `teams`, `workspace_members`, `project_members`, `project_settings`, `project_views`(미사용 예약 테이블) — `version BIGINT NOT NULL DEFAULT 0`. 앞의 13개는 API 응답에 `version` 이 있고, 그것을 바꾸는 요청(계정 설정·팀 수정·구성원 역할 변경·전환 규칙 교체 포함 — D-041 C-01)은 본문에 `version` 필수.
- 응답에 `version`, 바꾸는 모든 요청(PATCH·상태 변경·일정 변경·참여자 교체·보관/복원)의 본문에 `version` 필수(댓글 삭제는 쿼리 `?version=` — 계약 README §5).
- SQL: `UPDATE … SET …, version = version + 1 WHERE id = ? AND version = ?` → 0행이면 재조회 → 있으면 409 `VERSION_CONFLICT` + `currentVersion`(재조회한 최신값 — `DomainException.versionConflict`), 없으면 404 `RESOURCE_NOT_FOUND`. (계약: `currentVersion` 은 `VERSION_CONFLICT` 가 아닐 때도 생략하지 않고 `null`. MariaDB 1020 방어 경로의 409 는 어느 행인지 모르므로 `currentVersion = null` — §3.3.)
- **Task 애그리거트**: 참여자 목록·사용자 정의 필드 값은 Task 의 일부다 → 이것들을 바꾸면 `tasks.version` 이 오른다(값 테이블에는 `version` 이 없다). 댓글은 자기 `version` 을 가진 별도 리소스라 Task 버전을 올리지 않는다(댓글 작성이 Task 편집과 충돌하지 않게).
- 버전이 없는 리소스: 의존성(생성·삭제만, 프로젝트 잠금 — ADR-009), 첨부(불변, 소프트 삭제만), 마일스톤 연결(생성·삭제), 팀 구성원(추가·삭제), 알림 읽음(멱등), 전환 규칙 행(`workflow_transitions` — 교체는 `project_settings.version` 으로).
- **시스템 변경도 version 을 올린다**: 상태 보관에 따른 **보관되지 않은** Task 이동(계약 `archiveWorkflowStatus`·D-046), 복원 시 그사이 보관된 상태 → 기본 상태 이동(계약 `restoreTask`·D-046), 구성원 제거에 따른 담당 해제·참여·USER 값 삭제(**보관된 Task 포함** — D-041 P-03), 부모 보관·복원에 따른 하위 Task 보관·복원, VIEWER 강등에 따른 담당 해제(D-044). 그 Task 를 열어 둔 사용자가 옛 값으로 저장하면 409 가 되어야 한다(조용히 되살아나지 않게).

### 3.2 `If-Match` + ETag 를 쓰지 않는 이유 (D-009)

| 이유 | 설명 |
|---|---|
| TanStack Query 는 본문을 캐시한다 | ETag 는 응답 **헤더**라 리소스마다 별도로 보관·전달하는 코드가 필요하다. 본문의 `version` 은 캐시된 데이터에 이미 있다 |
| 생성 타입으로 강제된다 | `version` 은 계약 스키마의 필수 필드라 `openapi-typescript` 생성 타입이 빠뜨림을 컴파일 단계에서 잡는다. 헤더는 타입 체계 밖이다 |
| 부분 응답·목록 | 목록·보드 항목마다 ETag 를 줄 수 없다 — 보드에서 바로 상태를 바꾸려면 항목별 버전이 본문에 있어야 한다 |
| 의미의 명확성 | 약한/강한 ETag, 표현 기반 해시와 행 버전의 차이, 프록시의 헤더 변형을 다룰 필요가 없다 |
| 테스트 | 요청 본문 하나로 재현된다 |

GET 캐시용 ETag(대역폭 절감)는 이와 별개이며 MVP 에서는 쓰지 않는다(ADR-006 §4).

### 3.3 격리 수준 — READ COMMITTED [실측 + Accepted — D-042·D-049]

[실측] 2026-10-25, `mariadb:12.3`(12.3.3) 임시 컨테이너, 두 세션. A 가 행을 먼저 읽고 → B 가 `version` 0→1 커밋 → A 가 `UPDATE … WHERE id = ? AND version = 0`.

| A 의 격리 수준 | A 의 UPDATE | 이어서 A 의 일반 SELECT | A 의 `LOCK IN SHARE MODE` |
|---|---|---|---|
| REPEATABLE READ (서버 기본, `innodb_snapshot_isolation=ON` 기본) | **ERROR 1020** `Record has changed since last read in table` | — | — |
| REPEATABLE READ, `innodb_snapshot_isolation=OFF` | 0행 | **0 (오래된 스냅샷)** | 1 |
| READ COMMITTED | 0행 | **1** | 1 |

- 서버 기본값이면 "권한 검사·검증을 위해 먼저 읽고 → 버전 조건 UPDATE"하는 정상 흐름이 동시 수정 시 SQL 오류(1020)가 된다. 번역하지 않으면 500.
- 스냅샷 격리를 끄면 0행 뒤 재조회가 **클라이언트가 보낸 것과 같은 옛 version** 을 돌려준다 → `currentVersion` 이 틀리고, 클라이언트가 그 값으로 재시도해도 계속 충돌한다.
- ADR-009 의 순환 검사도 "잠금 후 최신 읽기"를 전제로 한다.

**결정 (D-042, D-049)**: 앱 연결의 격리 수준을 **READ COMMITTED** 로 고정한다 — Hikari 풀 설정(`TRANSACTION_READ_COMMITTED`) **그리고** JDBC URL `transactionIsolation=READ_COMMITTED`(HikariCP 7.0.2 는 풀 설정값이 서버 기본과 같으면 SET 을 생략해, 서버 기본이 바뀌면 새 연결이 REPEATABLE-READ 가 되는 것을 실측 — D-049) + 공용 cnf(설정 상세는 ADR-003 §3.6). 안전망으로 MariaDB 오류 1020 은 `MariaDbSqlExceptionTranslator` → `OptimisticLockingFailureException` → 409 `VERSION_CONFLICT` 로 번역한다 — 이 경로는 어느 행인지 모르므로 **`currentVersion` 은 `null`** 이다(저장소가 재조회해 알 수 있으면 `DomainException.versionConflict(detail, currentVersion)` 을 던진다). [구현] P1-T06 — `application.yml`, `TransactionIsolationTest`, `ProblemResponseTest`.
**비용**: 한 트랜잭션 안의 두 SELECT 가 서로 다른 시점을 볼 수 있다(반복 불가능 읽기). 한 시점의 일관된 숫자가 필요한 집계(대시보드 카드 여러 개)는 단일 SQL 로 계산하거나 그 조회만 `@Transactional(readOnly = true, isolation = REPEATABLE_READ)` 로 둔다(읽기 전용이라 1020 이 나지 않는다). 첫 실제 사용: 프로젝트 대시보드(`DashboardQueryService.project` — 상태 목록과 집계를 한 스냅샷에서, 결정적 끼워넣기 시험 `DashboardSnapshotIntegrationTest` — D-083). 이진 로그는 ROW/MIXED 형식이어야 한다.

### 3.4 집합 불변식과 잠금 순서 [Accepted — D-042, A-07 쌍은 D-048]

| 불변식 | 잠그는 행 | 위반 시(계약) | 근거 |
|---|---|---|---|
| TEAM 워크스페이스 OWNER 최소 1명 | `workspaces` | 422 `LAST_OWNER_REQUIRED` | D-013 |
| **프로젝트 소유자는 항상 명시적 MANAGER** — 소유권 이전(`updateProject` 의 `ownerId`), 구성원 역할 변경, 구성원 제거, 워크스페이스 구성원 제거가 모두 이 불변식을 본다. 이 불변식이 "명시적 MANAGER 최소 1명"(D-019a)을 함축하므로 별도 검사·오류 코드가 없다(초안의 "마지막 MANAGER" 전용 코드는 도달 불가라 D-019b 로 계약에서 제거됐다) | `projects` | 422 `PROJECT_OWNER_NOT_MANAGER` | D-019b |
| 기본 상태 정확히 1개(활성 NOT_STARTED/IN_PROGRESS), 활성 상태 최소 1개 | `projects` | 422 `INVALID_DEFAULT_STATUS` / `LAST_ACTIVE_STATUS`(마지막 활성 상태 보관 — 먼저 검사) | D-015 |
| 의존성 순환 금지 | `projects` | 422 `DEPENDENCY_CYCLE` | D-022 |
| 보관된 부모 아래 하위 Task 생성 금지, 부모 보관 시 하위 연쇄 | 부모 `tasks`(WBS 뒤: 사슬 뿌리 → 부모 — 아래 WBS 부록) | 409 `PARENT_ARCHIVED` | D-017(→ D-128), D-018 |
| **작업 트리 모양**(WBS — 깊이 ≤ 5·순환 없음·자손 1,999·이동으로 조상–자손이 될 간선 없음) [구현 — D-133, 카드 WBS-04·WBS-05] | 모양 변경(부모 변경·`moveTask`): `projects` 행 `FOR UPDATE`(첫 잠금) / 부모가 있는 생성: `projects` 공유 → 사슬 뿌리 → 부모 | 422 `INVALID_PARENT_TASK`·`LIMIT_EXCEEDED` · 409 `PARENT_ARCHIVED` | D-128, D-133 |
| **상태 보관 ↔ 상태를 지정하는 쓰기** — 보관과 지정이 동시에 커밋되어 보관되지 않은 Task 가 보관된 상태를 가리키는 일 | 보관(`archiveWorkflowStatus`): `projects` → 그 상태 행 `FOR UPDATE` / 지정(Task 생성·상태 변경(전용 API·PATCH)·복원): 그 상태 행을 **공유 잠금**으로 읽어 `archived_at IS NULL` 재검사 — **Task 행을 쓰기 전에** | 지정 쪽 422 `INVALID_STATUS` / 보관 쪽은 먼저 커밋된 Task 를 대체 상태로 옮기거나 422 `STATUS_REPLACEMENT_REQUIRED` | D-048 A-07 |
| 개수 상한(페이지 없는 목록·응답 배열 — 아래 세부 표) | 세는 집합의 부모 행 | 422 `LIMIT_EXCEEDED` | D-048 A-23, D-049 |
| **상태 쓰기**(생성·수정·보관)와 **전환 규칙 교체** [구현 — P4-T01] — 기본 상태 정확히 1개·활성 최소 1개·활성 30·형제 위치 0..n-1, 보관 시 Task 이동, 전환 규칙과 설정 `version` | 순서(각 경로는 필요한 단계만): `projects` 행 `FOR UPDATE` → 상태 행 `FOR UPDATE`(수정·보관은 그 상태 행을 기본 키로 한 행만) → (보관) 대체 상태 행 공유 잠금 → 옮길 Task 행(`id` 순, 기본 키 범위 — 아래 ④). 전환 규칙 교체는 `projects` 행 다음 `project_settings`·`workflow_transitions` 쓰기만 | 422 `LIMIT_EXCEEDED`·`LAST_ACTIVE_STATUS`·`INVALID_DEFAULT_STATUS`·`INVALID_STATUS`·`STATUS_REPLACEMENT_REQUIRED`, 기본 상태 동시 지정의 뒤 요청은 409 `VERSION_CONFLICT`(앞 요청이 그 상태의 기본을 해제하며 `version` 을 올림 — 조용히 덮어쓰지 않는다) | D-061 |
| **필드 정의 쓰기**(생성·수정·보관·복원) [구현 — P4-T02] — 활성 필드 50·`fieldKey` 유일(보관 포함)·형제 위치 | `projects` 행 `FOR UPDATE`(같은 트랜잭션의 `requireWritable` 공유 잠금은 이미 쥔 배타 잠금 안에서 바로 얻는다 — 공유 잠금을 먼저 쥔 둘이 배타로 올리면 교착이므로 배타 잠금을 먼저) | 422 `LIMIT_EXCEEDED` · 409 `CUSTOM_FIELD_KEY_DUPLICATE` | D-062 |
| **옵션 쓰기**(추가·수정·보관) [구현 — P4-T02] — 필드당 활성 옵션 100·형제 위치·"옵션을 담은 필드가 보관됐는가" | `projects` 행 공유 잠금(`requireWritable`) → 그 필드 행 `FOR UPDATE` | 422 `LIMIT_EXCEEDED` · 409 `CUSTOM_FIELD_ARCHIVED` | D-062 |

- 절차: 트랜잭션 첫머리에 부모 행 `SELECT … FOR UPDATE` → 불변식 검사 → 쓰기. 같은 부모를 건드리는 트랜잭션이 직렬화된다. 검사는 잠금을 얻은 **뒤**에 한다(READ COMMITTED 라 잠금 뒤 읽기가 최신 커밋을 본다 — §3.3).
- **소유권 이전 경쟁(D-019b)**: 소유자 A, MANAGER B 인 프로젝트에서 요청 1 "소유자를 B 로"(`projects` 행 UPDATE)와 요청 2 "B 를 MEMBER 로 강등"(`project_members` 행 UPDATE)이 동시에 오면, 서로 다른 행이라 낙관적 잠금이 못 잡고 둘 다 "아직 괜찮다"를 본다 — 둘 다 커밋되면 소유자가 MANAGER 가 아니다. 둘 다 `projects` 행을 먼저 `FOR UPDATE` 로 잠그면 직렬화되어, 뒤에 온 쪽이 바뀐 상태를 보고 422 `PROJECT_OWNER_NOT_MANAGER` 가 된다(B 제거·워크스페이스에서 B 제거와 이전의 경쟁도 같다. 워크스페이스 제거 쪽은 `fk_projects__workspace_members` 가 최후 방어선).
- **상태 보관 ↔ 지정(D-048 A-07)** — 결과는 둘 중 하나다: ⓐ 지정 쓰기가 상태 행 공유 잠금을 먼저 얻으면 보관은 `FOR UPDATE` 에서 기다렸다가, 지정 쪽 커밋 뒤 그 Task 까지 보고 대체 상태로 옮긴다(대체 상태 필요 여부·이동 대상은 잠금을 얻은 뒤 판정). ⓑ 보관이 먼저 `FOR UPDATE` 를 얻으면 지정 쓰기는 공유 잠금에서 기다렸다가 보관 커밋 뒤 `archived_at IS NOT NULL` 을 보고 422 `INVALID_STATUS`. 공유 잠금끼리는 서로 막지 않으므로 같은 상태를 지정하는 일반 쓰기는 직렬화되지 않는다. 복원은 Task 의 현재 상태 행을(보관돼 있어 기본 상태로 옮긴다면 기본 상태 행도) 공유 잠금으로 읽는다. FK(`tasks → workflow_statuses`)는 보관 여부를 모르므로 이 경쟁은 앱 잠금이 유일한 방어선이다. 실제 요청끼리는 이보다 바깥에서 이미 직렬화된다 — 상태 보관은 `projects` 행 배타 잠금, Task 쓰기는 `projects` 행 공유 잠금(`requireWritable`)이므로 — 그래서 상태 행 공유 잠금은 **안쪽 방어선**이고, 배리어 경쟁 테스트로는 드러나지 않으며 별도 연결이 상태 행만 잠그는 결정적 테스트에서만 보인다(D-061, §8).
- **상태 행을 잠그는 문장은 한 행만 [구현 — D-061, D-059 해소]**: 상태 행 잠금은 기본 키(`id`) 또는 유일 키의 전체 값으로 찾는다 — 상태를 지정하는 쓰기는 지정한 상태 행만 공유 잠금하고, 상태를 생략한 Task 생성의 **기본 상태는 유일 키 `(project_id, default_marker)`(`uq_workflow_statuses__project_id_default_marker`)로 한 행만 잠근다**(`default_marker` = `IF(is_default = 1, 1, NULL)` 생성 컬럼). 상태 수정·보관의 배타 잠금도 기본 키로 한 행(`FORCE INDEX (PRIMARY)`). 옛 기본 상태 조회(`is_default = 1`)는 그 인덱스를 못 써 `project_id` 접두로 프로젝트의 상태 행을 모두 공유 잠금하며 훑었고, 다른 상태 행이 배타 잠금된 동안(상태 수정·보관) Task 생성이 기다렸다(교착은 아님 — D-059). 아래 ④ 의 "잠글 행만 읽는 계획" 을 상태 행에 적용한 것이다.
- **필드 보관 ↔ 그 필드에 값 쓰기 — D-052 의 위험 수용은 직렬화로 해소됐다(D-062)**: 필드 정의 쓰기(보관 포함)는 `projects` 행 배타 잠금이고 값 쓰기를 포함한 Task 쓰기는 `projects` 행 공유 잠금이므로 둘은 직렬화된다 — 보관이 먼저 커밋되면 값 쓰기는 잠금 뒤 다시 읽은 정의로 422 `CUSTOM_FIELD_NOT_IN_PROJECT`, 값 쓰기가 먼저면 보관은 그 뒤에 이뤄진다(값은 보존·숨김). D-052 가 받아들였던 "보관된 필드에 숨겨진 값 1건"은 생기지 않는다. **남은 수용**: 옵션 보관 ↔ 그 옵션 선택은 잠그지 않는다(옵션 쓰기는 `projects` 행을 공유 잠금으로만 쥐므로 Task 쓰기와 직렬화되지 않는다) — 보관된 옵션을 가리키는 값 1건이 생길 수 있으나 무결성 위반이 아니다(보관된 옵션도 표시용으로 남는 값이다 — D-062, D-052 와 같은 판단).
- **공유 잠금 문법**: MariaDB 12.3 은 `SELECT … FOR SHARE` 를 문법 오류(1064)로 거부한다 — `LOCK IN SHARE MODE` 를 쓴다([실측], P0-T08-ADR 에서 12.3.3 으로 재확인). 결정 로그 D-048 A-07·테스트 전략의 "`FOR SHARE`"는 공유 잠금이라는 **뜻**이고, SQL 은 `LOCK IN SHARE MODE` 다.
- **잠금 순서**: workspaces → users → projects → 프로젝트 안의 설정 행(`workflow_statuses`·`custom_field_definitions`(→ 그 필드의 `custom_field_options`)·`milestones`) → tasks → task_comments, 같은 종류는 id 오름차순. 특히 상태 지정 쓰기는 **상태 행 공유 잠금 → Task 행 쓰기** 순서다 — 상태 보관(상태 행 배타 잠금 → 그 상태의 Task 행 이동)과 순서가 같아 교착이 생기지 않는다(반대로 Task 행을 먼저 바꾸고 상태 행을 잠그면 보관과 서로 기다린다). 워크스페이스 구성원 제거의 이벤트 연쇄도 이 순서다(overview §4.4). 교착(MariaDB 1213)은 자동 재시도하지 않는다 — 계약에 교착 전용 코드가 없으므로 500 `INTERNAL_ERROR` 로 드러나고, 반복되면 잠금 순서 위반을 찾는다.
- **Task 행끼리의 잠금 [실측 + Accepted — D-059, P3-T05 결함 P3-S-01 수정]**: "부모 → 하위" 는 관계가 고정돼 있을 때만 전체 순서다 — 관계 자체를 바꾸는 요청에서는 요청마다 부모가 달라 서로 반대 순서가 된다(`PATCH A {parent:B}` ∥ `PATCH B {parent:A}` 가 1213 교착 → 500 으로 실측).
  ① 보관·복원 연쇄는 부모 → 하위(`id` 오름차순), 하위 Task 단독 복원은 상태 행(공유) → 부모 → 자기.
  ② 부모 변경은 자기·새 부모를 **한 문장**으로 `id` 오름차순(`lockByIds`, `FORCE INDEX (PRIMARY)`) 잠그고 잠근 값으로 다시 판정한다. 이전 부모는 잠그지 않는다.
  ③ 새 부모는 잠그기 **전에도** 판정해, 잘못된 부모(예: 자기의 하위)로는 Task 행을 잠그지 않는다 — ②만 하면 "자기의 하위를 부모로" 요청이 보관 연쇄와 교착한다(실측: 하위 `id` 가 부모보다 작은 쌍에서 `id` 순과 "부모 → 하위" 가 엇갈림).
  ④ 여러 행을 잠그는 문장은 **잠글 행만 읽는 계획**이어야 한다 — 범위를 훑는 계획(인덱스만으로 답하는 `SELECT id …`)은 READ COMMITTED 에서도 읽는 행마다 잠금을 얻어 무관한 잠긴 행에서 1205 까지 기다렸다(실측). 그래서 잠금 문장은 기본 키 범위로 고정한다.
  ⑤ 상태 행 공유 잠금은 모든 경로에서 Task 행보다 먼저.
  결정적 재현(타이밍 운 없이): 별도 연결이 한 행을 `FOR UPDATE` 로 쥔 채 요청들을 차례로 보내고, 대기 진입을 root 연결로 `information_schema.INNODB_TRX` 의 `LOCK WAIT` 로 확인한다 — ⚠ 이 표는 InnoDB 캐시라 **마지막 조회 뒤 100ms 가 지나야** 갱신되므로 조회 간격은 100ms 보다 길게(테스트 지원 `support/LockWaits`).

- **WBS 부록 — 다단계 트리의 잠금 순서 [구현 — D-133, 카드 WBS-03·WBS-04·WBS-05·WBS-06 · 위 ②는 모양 변경에서 ⓐ 가 대신한다]**: 트리가 5단계가 되면(D-128) 위의 ②(자기·새 부모 두 행 `lockByIds`)는 길이 2 를 넘는 순환을 보지 못하고, 다른 부모 아래로 옮겨진 Task 는 조상의 UUIDv7 이 자손보다 클 수 있어 "부모 → 하위" 와 `id` 순이 엇갈린다(1213 → 500). 그래서:
  ⓐ **모양 변경**(`updateTask` 의 부모 변경·`moveTask`)은 `projects` 행 `FOR UPDATE` 가 **첫 잠금**이다(의존성 변경과 같은 방식 — §3.4 표·ADR-009 §3.2). ②를 이 경로에서 대신한다. 다른 Task 쓰기는 `requireWritable` 로 같은 행을 공유 잠금하므로 모양 변경 중에는 돌지 않고, 순환·깊이·한도·의존성 판정은 얼어 있는 트리를 읽는다. 같은 트랜잭션의 `requireWritable` 은 이미 쥔 배타 잠금 안에서 얻는다(배타를 먼저 — D-062).
  ⓑ **그 밖의 계층 쓰기는 조상 → 자손**: 뿌리 → … → 부모 → 자기 → 자손(단계마다 한 문장, 단계 안은 `id` 오름차순, 기본 키 범위 — ④). 사슬은 먼저 잠그지 않고 읽는다(ⓐ 때문에 이 쓰기 동안 안정). 부모가 있는 생성(사슬 → 다시 판정 → 삽입), 일정 변경·날짜를 담은 수정(집계할 사슬 → 자기 — D-129), 보관(사슬 → 자기 → 자손 단계별 — ①의 연쇄를 어느 깊이로든), 복원(상태 행 공유 → 사슬 → 자기 → 자손 — ⑤ 그대로).
  ⓒ **여러 행을 한꺼번에 잠그는 다른 경로**(마일스톤 연결 `TaskMilestoneLinks.lockForLinking`, 남은 `lockByIds`)는 **(깊이, `id`) 오름차순 — 깊이 단계마다 한 문장, 얕은 단계부터, 한 문장 안은 기본 키(`id`) 순(ⓑ·④ 와 같다). 여러 깊이를 한 `IN` 목록에 담지 않는다**: 지금의 `lockByIds`(`… FORCE INDEX (PRIMARY) WHERE project_id = ? AND id IN (…) ORDER BY id FOR UPDATE`)는 넘긴 순서와 상관없이 기본 키 순으로 잠그므로, 옮겨져 조상 `id` 가 자손보다 큰 쌍을 한 문장에 담으면 자손을 먼저 잠가 사슬 경로(조상 → 자손)와 엇갈린다 — 그래서 행을 깊이로 묶어 단계마다 `lockByIds` 를 부른다. 깊이는 저장하지 않으므로 잠그기 전에 잠금 없이 사슬로 구한다. 그러면 모든 Task 행 잠금이 (깊이, `id`) 하나의 전체 순서를 따른다(사슬은 단계마다 한 행, 연쇄는 단계 순서).
  ⓓ **전체 순서**: workspaces → users → projects(모양 변경은 배타, 그 밖은 공유) → 설정 행(상태 공유·필드·마일스톤) → tasks((깊이, `id`)) → task_comments.
  ⓔ **다른 프로젝트 ID**(`parentTaskId`·`afterTaskId`·`rootTaskId`)는 잠그기 **전에**(`projects` 행 잠금보다도 앞) 프로젝트 범위 조회로 판정한다 — ③과 같은 소속 사전 판정이고 잠근 뒤 다시 판정한다. 남의 행 잠금 대기로 존재가 드러나지 않는다. `moveTask` 의 판정 순서 정본은 D-131.
  시험(50회씩 — 1213·500·순환·깊이 > 5 가 0, AC-381): `TaskLockOrderIntegrationTest`(보관 연쇄 ↔ 잎 일정 변경 ↔ 마일스톤 연결 ↔ `moveTask`)·`TaskHierarchyConcurrencyIntegrationTest`(두 이동의 순환 경쟁 — `a` 를 `b` 아래로 ∥ `c` 를 `d` 아래로, `b` 는 `c` 의 자식·`d` 는 `a` 의 자식 — 와 최대 깊이 경쟁). 결정적 재현(`support/LockWaits` — AC-381(c)): 옮겨져 조상 `id` 가 자손보다 큰 A(깊이 0)·B(A 의 자식)에서 마일스톤 연결 {A, B} ∥ 사슬 잠금 A → B(WBS-03 보관 연쇄, WBS-06 집계 사슬). 수용한 비용: 모양 변경 동안 같은 프로젝트의 다른 Task 쓰기가 잠깐 기다린다(이동은 보통 Task 행 O(1) 쓰기 — `wbs_position` 간격이 다하면 형제 묶음 전체를 다시 쓰고 최상위 묶음은 상한이 없다, D-130 — NFR-238 이 잰다). 대안은 ADR-014 §4.
  **구현 결과(WBS-03 `95c5050`~WBS-06 `912ff12` — WBS-14 가 적음, 정본 D-133)**: ① **중간 단계** — WBS-03 의 부모 변경은 아직 `projects` 공유 잠금만 쥐어, ②의 한 문장 `lockByIds`(자기·새 부모)가 "자기 `id` 가 새 부모보다 작은 하위 Task 를 최상위 새 부모 아래로" ∥ 마일스톤 연결 {새 부모, 자기} 에서 1213 이었다(WBS-03 리뷰 R1). Queen 결정 R1(a)로 `lockSelfAndNewParent` 를 `TaskHierarchyLocks.lockByDepth`(ⓒ — 깊이 단계마다 한 문장)로 바꿨고, WBS-04 가 ⓐ(`projects` 배타 첫 잠금 → 자기 행 하나)로 그것을 대신했다 — 지금 `lockByDepth` 의 호출자는 마일스톤 연결뿐이다. ② **집계 쓰기의 면제**(WBS-06 리뷰 c1 R5): 이동·부모 변경의 옛·새 사슬 요약 UPDATE 는 아래에서 위로라 (깊이, `id`) 순이 아니다 — 근거는 ⓐ 의 배타 잠금뿐이고, `projects` 행 잠금을 건너뛰는 새 Task 행 쓰기는 교착할 수 있다. ③ **시험**: 위 50회 경쟁과 `LockWaits` 결정적 경우(WBS-03 보관 연쇄·WBS-06 집계 사슬, WBS-03 R1 의 부모 변경 ∥ 연결)가 카드 게이트마다 녹색. WBS-14 보안 검토가 `moveTask` 의 순환·깊이 경쟁(`HierarchyMoveRaceSecurityTest`)과 다른 프로젝트 ID 의 잠금 대기 없음(`ForeignHierarchyIdLockSecurityTest`)을 더했다 — `projects` 행 배타 잠금을 빼면 빨강(가드 깨뜨려 보기). ④ 실측: 최상위 다시 매기기(17,999 행) p95 37.3 ms, 2,000 노드 보관·복원 최대 121.2·147.3 ms, 깊이 4 잎 일정 변경 p95 10.6 ms(WBS-13 perfTest — testing-strategy §12).

개수 상한별로 잠그는 부모 행 **[세부 Proposed — D-042 원칙을 D-048 A-23·D-049 상한에 적용, 구현 단계에서 동시성 테스트로 고정]** (계약 README §4.1 "동시 요청이 경쟁해도 상한을 넘지 않아야 한다"):

| 상한 | 잠그는 행 |
|---|---|
| 사용자당 소속 워크스페이스 100(PERSONAL 포함) | 그 사용자의 `users` 행 — `createWorkspace` 는 생성자, `addWorkspaceMember` 는 **추가되는 사용자**(워크스페이스 행 다음) |
| 워크스페이스 구성원 1,000 · 워크스페이스당 팀 200 | `workspaces` |
| 프로젝트 구성원 1,000 · 활성 마일스톤 500 · 활성 상태 30 · 활성 사용자 정의 필드 50 | `projects` |
| 필드당 활성 옵션 100 | `custom_field_definitions`(그 필드 — 필드 보관과도 직렬화되어 409 `CUSTOM_FIELD_ARCHIVED` 판정이 경쟁에 안전) |
| Task 첨부 100(댓글 첨부 포함) · 부모 Task 당 하위 Task 200 | `tasks`(첨부는 그 Task, 하위 Task 는 부모 — `PARENT_ARCHIVED` 와 같은 잠금. WBS 뒤 부모 변경·이동은 `projects` 배타 — D-133) |
| Task 당 보관되지 않은 자손 1,999(WBS — 하위 트리 ≤ 2,000, 새 사슬의 뿌리 기준 — 생성과 다른 뿌리의 트리로 들어가는 이동만 본다: 같은 뿌리 안의 이동·최상위로 옮기기는 보지 않고, 복원도 보지 않는다(부드러운 한도 — D-128·D-134)) [구현 — D-128·D-133, 카드 WBS-04·WBS-05] | 생성: 사슬 뿌리 → 부모(`projects` 공유 잠금 아래) · 이동·부모 변경: `projects` 배타 |
| Task 당 의존성 100 | `projects`(의존성 변경은 이미 프로젝트 행으로 직렬화 — ADR-009 §3.2) |
| 최상위 댓글당 대댓글 500 · 댓글 첨부 10 | `task_comments`(부모 댓글 / 그 댓글 — `tasks` 다음) |
| 워크스페이스 첨부 용량 2 GiB(바이트 합 — P8-T02, D-112) | `workspaces`(그 워크스페이스 — 두 업로드 트랜잭션의 **첫** 행 잠금, `ProjectAccessService.lockWorkspaceForUpdate` → `WorkspaceAccessService.lockForUpdate`; 그 뒤 projects(S) → tasks → task_comments. 워크스페이스 행을 잠그는 다른 경로도 모두 그것을 첫 잠금으로 잡는다 — 동시성 테스트·교착 테스트로 고정) |

Phase 4 에서 구현하고 동시성 테스트로 고정한 행: 활성 상태 30·활성 사용자 정의 필드 50(`projects`), 필드당 활성 옵션 100(그 필드 행) — §8, D-061·D-062.

### 3.5 프런트의 충돌 처리 (D-009)

| 상황 | 동작 |
|---|---|
| 폼 저장 409 | 최신 데이터를 다시 받고 "다른 사용자가 먼저 수정했습니다" 대화상자: **내 변경 다시 적용**(내가 바꾼 필드만 최신 `version` 위에 다시 제출) / **버리기**(최신으로 새로 고침). 무엇이 달라졌는지 필드 단위로 보여 주면 좋다 |
| 칸반 드래그 409 | 카드를 원래 열로 되돌리고 알림 토스트, 보드 재조회 |
| 간트 드래그 409 | 막대를 되돌리고 토스트, 타임라인 재조회 |
| 409 `TASK_ARCHIVED` | 읽기 전용 상태로 전환하고 안내 |

자동 재시도로 덮어쓰지 않는다 — "내 변경 다시 적용"도 사용자의 명시적 선택이다.

### 3.6 활동 이력 `task_activities` (D-027, D-044, D-048 A-02·A-21 — 형식의 정본은 계약 `TaskActivity`)

- 소유: task 모듈. 원 변경과 **같은 트랜잭션**에서 기록 — 롤백되면 이력도 없다. 추가 전용.
- 기록 경로: task 내부 변경은 직접, 상위 모듈(마일스톤 연결·첨부 등)은 `TaskActivityRecorder` 호출, 하위 모듈 사건(구성원 제거·역할 강등·상태 보관)은 task 의 이벤트 리스너(overview §8).
- 형식은 **계약 `TaskActivity`** 를 따른다: `type` ∈ {`CREATED`, `UPDATED`, `ARCHIVED`, `RESTORED`, `DEPENDENCY_ADDED`, `DEPENDENCY_REMOVED`, `ATTACHMENT_ADDED`, `ATTACHMENT_DELETED`}, `field` 는 `type` 과 **양방향**으로 묶인다 — `UPDATED` 면 반드시 값, 그 밖이면 null(`(type = 'UPDATED') = (field IS NOT NULL)` — D-048 A-21 을 D-051 이 양방향으로 보정) ∈ {`TITLE`, `DESCRIPTION`, `STATUS`, `ASSIGNEE`, `PARTICIPANTS`, `PRIORITY`, `START_DATE`, `DUE_DATE`, `PARENT_TASK`, `MILESTONE`, `CUSTOM_FIELD`}(`CUSTOM_FIELD` 면 `customFieldId`), `cause`, `oldValue`/`newValue`, `actor`.
- **값은 그 시점의 표시용 스냅샷이다**(계약 `TaskActivity` 표 — 이후 이름이 바뀌거나 대상이 보관돼도 기록된 그대로 보인다). 초안의 "ID·코드만 저장하고 조회 시 현재 이름으로 풀기"는 계약과 달라 폐기했다.

| type / field | `oldValue`·`newValue` |
|---|---|
| `CREATED`·`ARCHIVED`·`RESTORED` | 둘 다 null(부모 연쇄 여부는 `cause`) |
| `UPDATED` + `TITLE` | 문자열 |
| `UPDATED` + `DESCRIPTION` | **둘 다 null** — "변경됨"만(D-044) |
| `UPDATED` + `PRIORITY` / `START_DATE`·`DUE_DATE` | 우선순위 코드 / `YYYY-MM-DD` 또는 null |
| `UPDATED` + `STATUS` | `{"id","category","nameKo","nameEn"}` |
| `UPDATED` + `ASSIGNEE` / `PARTICIPANTS` | `{"id","displayName"}` 또는 null / `[{"id","displayName"}]` |
| `UPDATED` + `PARENT_TASK` / `MILESTONE` | `{"id","title"}` 또는 null / `{"id","name"}` 또는 null |
| `UPDATED` + `CUSTOM_FIELD` | `{"fieldKey","name","fieldType","value","display"}` 또는 null — TEXT 값도 그대로 기록 |
| `DEPENDENCY_ADDED`·`DEPENDENCY_REMOVED` | 추가는 new, 삭제는 old 에 `{"dependencyId","role","task":{"id","title"}}` |
| `ATTACHMENT_ADDED`·`ATTACHMENT_DELETED` | 추가는 new, 삭제는 old 에 `{"attachmentId","fileName"}` |

- **원인 `cause`(D-044, D-048 A-02)**: **NOT NULL** enum 7종(V11 부터 — D-048 A-02 의 6종 + `SUBTASK_ROLLUP`) — 사람이 이 Task 를 직접 바꾼 것은 `USER`(NULL 을 쓰지 않는다), 시스템 연쇄 변경은 `MEMBER_REMOVED`(구성원 제거에 따른 담당 해제·참여 삭제·USER 값 삭제), `ROLE_CHANGED`(VIEWER 강등에 따른 담당 해제), `STATUS_ARCHIVED`(상태 보관에 따른 이동, 복원 때 보관된 상태 → 기본 상태), `PARENT_ARCHIVED`·`PARENT_RESTORED`(부모 연쇄 보관·복원), `SUBTASK_ROLLUP`(요약 날짜 집계 — D-129, V11). 연쇄 변경의 `actor` 는 그 연쇄를 일으킨 사용자다(사용자 없는 시스템 작업이면 null). DB 는 `NOT NULL DEFAULT 'USER'` + `ck_task_activities__cause`(7값 — V11), `type`↔`field` 는 `ck_task_activities__field_matches_type`(양방향) — V5 에 반영됨(P0-T08-DB, 명세 §2.19).
- **Task 설명(`DESCRIPTION`) 변경은 이전·이후 값을 둘 다 null 로**(D-044) — 최대 20,000자 본문이 수정마다 두 벌씩 쌓이지 않게 "변경됨"만 남긴다. DB CHECK `ck_task_activities__description_without_values` 가 강제한다. **설명 외의 텍스트 필드는 값을 기록한다**(제목, TEXT 사용자 정의 필드 — 초안의 "TEXT 앞부분 200자만" 제안은 D-044 로 폐기).
- 읽기 권한 = Task 읽기 권한. 목록은 최신순(`createdAt desc` → `id desc`). 비밀값은 들어갈 일이 없지만, 들어가지 않음을 테스트로 고정한다.

### 3.7 감사 로그 `audit_logs` (D-027·D-027a·D-051)

- 소유: shared 모듈(가장 아래 모듈이어야 identity 를 포함한 모든 모듈이 쓸 수 있다 — D-041 P-09). **FK 를 두지 않는다**(대상이 사라져도 기록 보존, 실패한 로그인처럼 대상이 없을 수 있음 — D-041 P-09).
- 대상(D-027·D-027a·D-051): 로그인 성공·실패, **로그아웃**(로그인 상태였을 때만), 비밀번호 재설정 요청·확정, **비밀번호 변경**, 역할·구성원 변경(워크스페이스·프로젝트), 보관·복원(프로젝트, **Task 보관/복원**), 사용자 정의 필드 보관, 첨부 삭제, **댓글 삭제**(`COMMENT_DELETED` — 본문 없이 댓글·Task ID 만, D-051: 댓글 삭제는 Task 활동 이력이 아니라 감사 이벤트로 남긴다). **`event_type` 허용 목록의 정본은 스키마 명세 §2.5 의 표(19개 코드 — 행위자·대상 종류 포함, D-051 승인)**이고 앱 enum(`shared`)은 그것과 같아야 한다. DB CHECK 는 UPPER_SNAKE 형식만 본다(이벤트를 늘려도 마이그레이션 불필요).
- 컬럼(스키마 명세 §2.5 가 정본): `id`, `event_type`, `actor_id`(NULL 가능 — 미식별 로그인 실패 등), `workspace_id`·`project_id`(있으면), `target_type`·`target_id`(짝으로 — CHECK), `ip_address`(최대 45자), `user_agent`(500자로 절단), `details`(JSON 객체 — 요청의 `traceId` 는 `details.traceId`, 비밀·댓글 본문·파일 내용 없음), `created_at`.
- **쓰기 방식 [메서드 구성 Proposed — 원칙은 D-012 의 트랜잭션 분리]**:

| 메서드 | 전파 | 언제 |
|---|---|---|
| `AuditLogService.record(…)` | `MANDATORY` — 호출자 트랜잭션에 합류 | 변경과 운명을 같이해야 할 때(역할 변경이 롤백되면 그 기록도 없어야 한다) |
| `AuditLogService.recordIndependently(…)` | `REQUIRES_NEW` — 별도 빈 | 거부와 함께 남겨야 할 때(로그인 실패, 재설정 남용) — 거부 예외의 롤백에 휩쓸리지 않게(D-012, Forge 교훈). 바깥 트랜잭션이 없는 경로(로그인 성공 — ADR-005 §3.4)도 이것을 쓴다. 같은 빈 내부 호출이면 새 트랜잭션이 생기지 않는다 |

- **로그인 실패**: 계정이 있으면 `actor_id` = 그 사용자, 없으면 NULL, 대상(`target_*`)은 없음(명세 §2.5 표 — D-051 승인). 입력한 이메일 문자열은 `details` 에도 저장하지 않고 IP 만 남긴다 **[Proposed]**(사용자가 비밀번호를 이메일 칸에 잘못 입력하는 일이 흔해 원문 저장은 비밀번호 유출 경로 — ADR-005 §3.9).
- 추가 전용: 앱은 UPDATE/DELETE 하지 않는다. 운영에서는 앱 DB 계정에 `audit_logs` 의 UPDATE·DELETE 권한을 주지 않는다 **[Proposed]**(ADR-003 §6).
- 조회 API 는 MVP 에 없다(원본 화면 목록에 없음) — DB 로만 조회.
- **금지**: 비밀번호·토큰·세션 ID·쿠키·재설정 링크(D-027). IP 는 개인정보 — 보존 기간 정책은 운영 문서(Phase 8)에서 정한다.

## 4. 대안

| 대안 | 기각 이유 |
|---|---|
| 비관적 잠금(편집 시작 시 잠금) | HTTP 요청 사이(사용자가 생각하는 시간)에 DB 잠금을 쥘 수 없다. 잠금 테이블 + 만료를 만들면 복잡하고 "잠긴 채 떠난 사용자" 문제가 생긴다 |
| 마지막 쓰기 승리 | 원본이 금지("조용히 덮어쓰지 않는다") |
| 필드 단위 자동 병합 | 서로 다른 필드면 병합 가능하지만 규칙(상태 ↔ completed_at, 일정 쌍)이 엮여 있어 오병합 위험. 사용자 선택(§3.5)으로 대체 |
| `If-Match`/ETag | §3.2 |
| 서버 기본 격리(REPEATABLE READ) 유지 + 1020 번역 + 잠금 읽기 | 1020 은 잡을 수 있어도 "잠금 뒤 일반 SELECT 가 오래된 스냅샷"이라는 함정(순환 검사·재조회)은 개발자가 매번 기억해야 하고, 동시성 조건에서만 조용히 틀린다 |
| 집합 불변식을 DB 제약으로만 | "최소 1명"·"정확히 1개(활성 중)"는 일반 UNIQUE·CHECK 로 표현이 어렵다. "최대 1개" 쪽은 DB 가 맡는다 — 생성 컬럼 + 유니크로 "프로젝트당 기본 상태 최대 1개"·"사용자당 PERSONAL 최대 1개"를 강제하고(명세 §1.10), 최소 쪽은 앱이 부모 행 잠금으로 보장한다. 소유자 = MANAGER 는 프로젝트↔멤버십 상호 참조라 지연 제약이 없는 MariaDB 에서 FK 로 표현할 수 없다(명세 §2.10) |
| 상태 보관 경쟁을 FK 로 막기 | FK 는 참조 대상의 보관 여부를 모른다(행은 그대로 있다). 공유 잠금 재검사(§3.4)가 유일한 방어선이다 |
| 감사 로그를 DB 트리거로 | 행위자·IP 를 모른다, 동작이 코드에 보이지 않는다 |
| 이벤트 소싱으로 이력 | 이 규모에 과하다 |

## 5. 장점과 단점

| 장점 | 단점 |
|---|---|
| 조용한 덮어쓰기가 구조적으로 불가능하다 | 사용자가 충돌 대화상자를 볼 일이 생긴다 |
| `currentVersion` 이 실제 최신값이라 "다시 적용"이 한 번에 성공한다 | 격리 수준을 서버 기본에서 바꾸는 설정 관리가 필요하다 |
| write skew 경쟁이 부모 잠금으로 막힌다 | 같은 프로젝트의 관리 작업(구성원·상태·의존성 변경)이 직렬화된다 |
| 이력이 원 변경과 함께 커밋·롤백된다 | 활동·감사 테이블이 계속 커진다(보존 정책 필요) |

## 6. 보안 및 운영 영향

- 감사 로그는 보안 사건 추적의 근거다 — 추가 전용 + DB 권한 분리로 앱이 침해돼도 기록 삭제가 어렵게.
- 로그인 실패를 별도 트랜잭션으로 남기므로 커넥션을 하나 더 쓴다 — 로그인 경로는 바깥 트랜잭션이 없게 설계(ADR-005 §3.4).
- 409 비율·교착(1213) 발생 수를 운영 지표로 본다(높으면 폴링 주기나 UI 흐름 문제).
- 활동·감사 테이블 인덱스(명세가 확정 — 실측 EXPLAIN): `ix_task_activities__project_id_task_id_created_at`(Task 활동 이력 최신순, filesort 없음), `ix_audit_logs__actor_id_created_at`(사용자별 보안 이벤트), `ix_audit_logs__workspace_id_created_at`(워크스페이스 감사 최신순).

## 7. 변경 시 마이그레이션 영향

| 변경 | 영향 |
|---|---|
| 새 엔티티에 `version` 추가 | `ADD COLUMN version BIGINT NOT NULL DEFAULT 0` — 기존 행은 0. 계약에 필수 필드 추가(파괴적이면 버전 관리) |
| 격리 수준 변경 | 설정 세 곳(풀·JDBC URL·cnf — ADR-003 §3.6). 동시성 테스트(§8) 전부 재실행 |
| 감사 로그를 외부 저장소로 | `AuditLogService` 구현 교체. 같은 트랜잭션 보장(`record`)이 깨지므로 아웃박스가 필요 |
| 활동 이력 형식 변경 | 기존 JSON 과 공존하도록 `type`·버전 필드로 판독기 분기 |

## 8. 구현 시 확인할 항목

- [ ] 동시 수정 통합 테스트: 같은 Task 를 두 요청이 같은 `version` 으로 PATCH → 하나 200, 하나 409, 409 의 `currentVersion` = DB 의 실제 값(재시도 1회로 성공).
- [ ] 앱 커넥션 `@@transaction_isolation` = `READ-COMMITTED`, 서버 기본이 REPEATABLE READ 여도 새 연결이 READ COMMITTED — 테스트 있음(`TransactionIsolationTest`, D-042·D-049). REPEATABLE READ 로 바꾸면 위 동시 수정 테스트가 실패(1020 또는 틀린 `currentVersion`)하는지 한 번 확인 — 가드 부수기(D-030).
- [ ] MariaDB 오류 1020 → 409 `VERSION_CONFLICT`(`currentVersion` = null) 번역 테스트 — 테스트 있음(`MariaDbSqlExceptionTranslatorTest`·`ProblemResponseTest`).
- [ ] write skew 테스트 ① OWNER: OWNER 2명인 TEAM 워크스페이스에서 두 OWNER 를 동시에 MEMBER 로 강등 → 하나만 성공, 다른 하나는 422 `LAST_OWNER_REQUIRED`.
- [ ] write skew 테스트 ② **소유권 이전 경쟁**(D-019b): 소유자 A·MANAGER B 인 프로젝트에서 `PATCH /projects/{id}`(`ownerId = B`)와 `PATCH /projects/{id}/members/B`(`role = MEMBER`)를 배리어로 동시에(반복) → 매회 정확히 하나만 성공, 다른 하나는 422 `PROJECT_OWNER_NOT_MANAGER`, 끝난 뒤 SQL 로 "소유자가 명시적 MANAGER 가 아닌 프로젝트 0건". 같은 방식으로 `DELETE /projects/{id}/members/B` 와의 경쟁. `projects` 행 잠금을 일부러 빼면 둘 다 성공해 불변식이 깨지는지 확인(가드 부수기, D-030).
- [x] **상태 보관 ↔ 지정 경쟁(D-048 A-07, Phase 4)**: ① 결정적 검증 — 별도 연결이 상태 행을 `FOR UPDATE` 로 잡고 `archived_at` 을 채운 채 커밋을 미루는 동안 그 상태를 지정하는 `createTask` 가 끝나지 않고, 커밋 뒤 422 `INVALID_STATUS` 로 끝난다(공유 잠금 재검사를 빼면 즉시 201 이 나와 실패). ② 경쟁 — 상태 S 보관(대체 R)과 `statusId = S` 인 Task 생성·상태 변경, 상태가 S 인 보관된 Task 의 복원을 배리어로 반복 → 매회 "보관되지 않은 Task 가 보관된 상태를 가리키는 행" 0건(SQL), 교착·500 없음(테스트 전략 TS-04 와 같은 시나리오). 근거(P4-T01): `workflow.StatusArchiveRaceIntegrationTest` — ① `creatingATaskOnAStatusBeingArchivedWaitsForTheStatusRowThenFails`·`changingATaskToAStatusBeingArchivedWaitsForTheStatusRowThenFails`·`restoringATaskWhoseStatusIsBeingArchivedWaitsThenMovesItToTheDefaultStatus`(대기 진입은 `support/LockWaits`), ② `archivingAStatusWhileTasksAreCreatedOnItNeverLeavesAnActiveTaskOnIt`·`archivingAStatusWhileTasksMoveOntoItNeverLeavesAnActiveTaskOnIt`·`archivingAStatusWhileArchivedTasksOnItAreRestoredNeverLeavesAnActiveTaskOnIt`(각 20회). 상태 행 공유 잠금(안쪽 방어선)을 지키는 것은 ① 이다 — ② 는 `projects` 행 잠금으로 이미 직렬화돼 그 가드를 빼도 드러나지 않는다(D-061, 가드 G5).
- [x] **상태 행 단건 잠금(D-059 해소, D-061)**: 상태 행 하나가 배타 잠금된 동안(상태 수정·보관이 하듯) 상태를 생략한 생성(기본 상태)·다른 상태를 지정한 생성·다른 상태인 보관된 Task 의 복원이 그 행을 기다리지 않는다 — `workflow.StatusArchiveRaceIntegrationTest#taskWritesLockOnlyTheStatusRowsTheyNameNotOtherStatusRows`(옛 기본 상태 조회에서 먼저 실패한 회귀 테스트 — D-061).
- [x] **Task 행끼리의 잠금 순서(D-059)**: 부모 맞바꾸기·세 Task 고리 지정·"자기의 하위를 부모로" ↔ 보관 연쇄·하위 복원 ↔ 부모 잠금·잠금 문장의 잠금 집합을 결정적으로 재현하는 회귀 테스트(`task.TaskLockOrderIntegrationTest`, `security.TaskAccessSecurityTest#swappingTwoTasksParentsConcurrentlyNeverAnswers500`) — 맞바꾸기는 정확히 200 하나 + 422 `INVALID_PARENT_TASK`, 500 없음. 가드 부수기 G1~G4(옛 순서·사전 판정 제거·옛 복원 순서·범위 훑기 계획) 모두 빨강 확인(P3-FIX-B1).
- [x] 개수 상한 경쟁 — **상태·필드·옵션(Phase 4)**: 활성 상태 29개에서 생성 두 건을 동시에 → 매회 201 하나 + 422 `LIMIT_EXCEEDED`, 끝에 활성 30(`workflow.StatusArchiveRaceIntegrationTest#twoConcurrentCreatesAtTwentyNineActiveStatusesLetExactlyOneIn`, 5라운드). 활성 필드 49개·필드당 활성 옵션 99개에서 두 건 — 별도 연결이 부모 행(`projects` / 그 필드 행)을 **공유** 잠금으로 쥔 동안 두 요청 모두 배타 잠금에서 기다리고, 놓으면 201 하나 + 422 하나, 끝에 정확히 50 / 100(`customfield.CustomFieldLockIntegrationTest#concurrentFieldCreatesWaitForTheProjectRowAndNeverExceedFifty`·`#concurrentOptionCreatesWaitForTheFieldRowAndNeverExceedOneHundred`). blocker 를 공유 잠금으로 쥐는 이유: 배타 잠금이면 FK 검사 때문에 가드를 빼도 기다려 빨강이 나지 않는다(D-062 실측).
- [ ] 개수 상한 경쟁 — 첨부(Phase 6)·의존성(Phase 5): 상한 직전에서 생성 두 건을 동시에 → 하나만 성공, 다른 하나는 422 `LIMIT_EXCEEDED`.
- [x] 시스템 변경 — **상태 보관 이동(Phase 4)**: 옮겨진 Task 마다 `version` +1, 그 Task 를 옛 `version` 으로 PATCH → 409 `VERSION_CONFLICT`(`currentVersion` = 1), 보관된 Task 는 원래 상태·`version` 그대로(`workflow.WorkflowStatusArchiveIntegrationTest#archivingAStatusWithTasksNeedsAReplacementAndMovesOnlyUnarchivedTasks`).
- [ ] 시스템 변경 — 복원 시 기본 상태 이동·구성원 제거 해제·VIEWER 강등 해제 후 해당 Task `version` 이 올랐고, 옛 `version` 으로 PATCH → 409 `VERSION_CONFLICT`(Phase 3 구현 — 이 갱신에서는 근거 테스트를 확인하지 않았다).
- [ ] 활동 이력이 원 변경 롤백 시 남지 않는다. 설명 변경 이력의 `oldValue`·`newValue` 가 둘 다 null 이고, 제목·TEXT 필드 변경은 값이 남는다. 사람의 직접 변경은 `cause = USER`, 연쇄 변경은 해당 원인이다(NULL 없음). 담당자 이름을 바꾼 뒤에도 이력은 기록 당시 이름을 보여 준다(스냅샷).
- [ ] 로그인 실패 감사 기록이 401 응답에도 커밋돼 있다(REQUIRES_NEW), 없는 계정의 입력 문자열이 저장되지 않았다. 로그아웃·비밀번호 변경·Task 보관/복원(D-027a)과 댓글 삭제(`COMMENT_DELETED`, 본문 없음 — D-051)가 감사 로그에 남는다. 앱의 감사 이벤트 enum 이 명세 §2.5 표(20개 — D-053 `WORKSPACE_MEMBER_ADD_REJECTED` 포함)와 같다.
- [ ] 활동 이력의 `type`·`field` 양방향 규칙: `UPDATED` 인데 `field` 가 null 이거나, 다른 유형인데 `field` 가 있으면 DB 가 거부한다(D-051 — 마이그레이션 제약 테스트).
- [ ] 감사·활동 기록 어디에도 비밀번호·토큰·세션 ID·재설정 링크가 없다(기록 내용 검사 테스트).
- [ ] 프런트: 409 대화상자의 "다시 적용"이 최신 `version` 으로 내가 바꾼 필드만 보낸다(RTL 테스트).
