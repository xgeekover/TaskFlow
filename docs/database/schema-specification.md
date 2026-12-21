# TaskFlow 스키마 명세 v1

> 작성 database-engineer · P0-T04(설계) → P1-T02(마이그레이션 구현) → **P0-T08-DB(Phase 0 데이터·계약 검토 P0-T07-A 반영)** · 상태 **확정**(D-041·D-042·D-044·D-046·D-048·D-049 반영, 2026-10-25)
>
> - 교차 결정의 정본은 `docs/development/decision-log.md` 다. 이 문서는 그 결정을 MariaDB 스키마로 옮긴 **테이블·컬럼·제약·인덱스의 정본**이고, 실제 스키마는 `apps/api/src/main/resources/db/migration/V1~V11`(V10 = 위키 — 카드 W3, §2.35·§2.36 · V11 = WBS 다단계 트리 — 카드 WBS-02 `a25cf8d`, §2.16.1)이 만든다 — **§2 는 그 마이그레이션 파일을 빈 DB 에 적용한 결과에서 생성**했으므로 둘은 같다. 관계 그림·불변식 목록·삭제 정책은 `erd-v1.md`. 감사 로그 `event_type` 허용 목록의 정본도 이 문서(§2.5 표)다.
> - 스키마를 바꿀 때는 이 명세 → 새 버전 마이그레이션(다음은 V12, 커밋한 파일은 고치지 않음 — V1~V9 는 아직 한 번도 커밋되지 않아 P0-T08-DB 가 V5·V8 을 직접 고쳤다, 첫 커밋 뒤에는 불변) → `com.taskflow.migration` 테스트(스냅샷 포함) 순서로 함께 바꾼다. 계약(OpenAPI) 이름 정합은 **§8**, 미해결 문제는 **§9**.

## 목차
0. 이 명세는 어떻게 검증됐나 · 1. 공통 규칙(1.13 앱이 강제하는 개수 상한 · 1.14 CHECK 와 NULL) · 2. 테이블 명세(36개) · 3. 조회 패턴 → 인덱스 · 4. 칸반 순서 `position` · 5. 제목 검색 `q` · 6. 마이그레이션(구현)과 테스트 · 7. 결정 로그와의 관계 · 8. 계약 이름 정합 · 9. 미해결 문제 · 부록 A 실측 기록 · 부록 B Spring Session 공식 DDL

## 0. 이 명세는 어떻게 검증됐나

- **설계 단계(P0-T04)**: DDL 초안을 **MariaDB 12.3.3** 과 폴백 후보 **11.8.9**(D-002) 빈 DB 에 적용하고 무결성 사례 **169건**(정상 51 · 위반 101 · 구성원 제거 절차 17)을 두 버전 모두 기대 결과대로 통과시켰다. 조회 계획(EXPLAIN)은 12.3.3 표본 데이터로 확인했다(부록 A).
- **구현 단계(P1-T02)**: 확정 결정(D-041: `utf8mb4_nopad_bin`, FK 역할 접미사 `__<역할>` 등, D-044: 활동 `cause`·설명 값 없음)을 반영한 **실제 마이그레이션 V1~V9** 를 작성했다. **§2 는 그 파일을 공용 cnf(D-035·D-042)로 띄운 12.3.3 빈 DB 에 적용한 뒤 `information_schema` 에서 읽어 생성**했다 — 타입·NULL·기본값·제약 식은 서버가 실제로 만든 값이고, 설명이 없는 객체가 하나라도 있으면 생성이 실패한다(34 테이블 · 270 컬럼 · 123 인덱스 · 70 FK · 93 CHECK 전부 설명됨).
- **자동 테스트(P1-T02)**: `apps/api/src/test/java/com/taskflow/migration/**` 65건 — ① Spring Boot 기동 Flyway 와 빈 DB 의 처음부터 적용(앱 사용자 권한) ② erd-v1 의 DB 강제 불변식 **INV-01~INV-40 각각에 부정 테스트**(올바른 행 통과 + 잘못된 행을 기대한 오류 코드와 **제약 이름**으로 거부) ③ `nopad_bin` 재검증 ④ 개수·성질 스냅샷. `./gradlew test` 전체 143건 중 142건 통과 — 실패 1건은 Queen 이 예고한 `ContractDriftTest.errorCodesMatchTheContract`(계약 확정 전). 마이그레이션을 4번에 걸쳐 8곳(FK 2 · 콜레이션 2 · UNIQUE 1 · CHECK 2 · Spring Session 원문 1) 일부러 깨서 해당 테스트가 실패함을 확인한 뒤 원복했다(§6.3).
- **데이터·계약 검토 반영(P0-T08-DB)**: P0-T07-A 검토 결과로 정한 D-046·D-048(A-01·A-02·A-20·A-21)을 V5·V8 에 **직접** 반영했다(첫 커밋 전이라 새 버전 대신 — D-048). 제약 4개를 바꾸거나 더했고(`ck_task_activities__cause`·`ck_task_activities__field_matches_type`·`ck_task_comments__body_matches_deleted`·`ck_attachments__size_positive`, 컬럼 `task_activities.cause` NOT NULL DEFAULT `'USER'`·`task_comments.body` NULL 허용), 결정 로그의 식 하나는 3값 논리 구멍을 막아 구현했다(§7.4 X-04). §2 는 같은 방식(공용 cnf 의 12.3.3 빈 DB → `information_schema` → 생성기)으로 **다시 생성**했다 — 34 테이블 · 270 컬럼 · 123 인덱스 · 70 FK · **94 CHECK** 전부 설명됨. 마이그레이션 테스트 65 → **69건**(INV-01~**INV-43** + 계약 enum 일치), 일부러 깨기 4회(§6.3 E~H). 계약 이름 정합은 현재 계약(스키마 138개)으로 다시 대조했다(§8). 실행 결과는 §6.2.

## 1. 공통 규칙

### 1.1 테이블 옵션
- 모든 업무 테이블: `ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci` 를 **명시**한다(D-035). 행 형식은 서버 기본 `DYNAMIC`(실측 `@@innodb_default_row_format = dynamic`).
- 예외: Spring Session 2개 테이블은 공식 DDL 을 고치지 않는다(§2.3·§2.4, 부록 B) — 문자셋은 DB 기본값을 상속한다.
- 마이그레이션 SQL 에 DB 이름을 쓰지 않는다(`USE`·`CREATE DATABASE` 금지 — Flyway 가 연결한 DB 기준). 데이터 시드·`DROP`·검사 끄기(`FOREIGN_KEY_CHECKS`)도 넣지 않는다(`MigrationFilesTest` 가 검사).

### 1.2 타입 규칙

| 용도 | MariaDB 타입 | 규칙·근거 |
|---|---|---|
| 식별자 | `UUID` | D-006. 앱이 UUIDv7 생성, **DB 기본값 없음**. 문자열 입력은 대소문자 무관(표시는 소문자), 잘못된 문자열은 1292(실측 E01). UUIDv7 은 `UUID` 타입에서 시간순으로 정렬된다(실측 E01) → PK 삽입이 인덱스 끝에 모인다 |
| 시각 | `DATETIME(6)` | UTC(D-007). §1.6 |
| 날짜 | `DATE` | 일정·마일스톤·DATE 필드 |
| 참/거짓 | `BOOLEAN` (= `TINYINT(1)`) + `CHECK (col IN (0, 1))` | MariaDB `BOOLEAN` 은 7 같은 값도 저장하고, 그러면 `col = TRUE` 는 거짓인데 `IF(col, …)` 는 참이 된다(실측 E05) |
| 코드(enum) | `VARCHAR(n) COLLATE utf8mb4_nopad_bin` + `CHECK (col IN (…))` | D-008·D-016·D-041 P-08. 테이블 기본 콜레이션(`_ci`) 그대로면 `'done'` 이 `CHECK (x IN ('DONE'))` 를 **통과해 저장되고**(실측 E05), `utf8mb4_bin` 이면 `'DONE '`(끝 공백)이 통과한다(PAD SPACE, 실측 E05) → `utf8mb4_nopad_bin` |
| 짧은 텍스트 | `VARCHAR(n)` | 이름·라벨 등. n 은 문자 수 |
| 긴 텍스트 | `TEXT`/`MEDIUMTEXT` + `CHECK (CHAR_LENGTH(col) <= n)` | 한 행의 VARCHAR 선언 합이 65,535바이트를 넘으면 테이블 생성이 실패한다(1118, 실측 E06). `TEXT` 는 65,535바이트 = utf8mb4 로 **최소 16,383자**(이모지 16,384자는 1366, 실측) → n ≤ 16,383 이면 `TEXT`, 넘으면 `MEDIUMTEXT`(유일한 예: `tasks.description` 20,000자 — 계약, 테스트 INV-38: 이모지 20,000자 = 80,000바이트 저장) |
| JSON | `JSON` | MariaDB 의 `JSON` 은 `LONGTEXT … COLLATE utf8mb4_bin` + 자동 `CHECK (json_valid(col))` 다(실측 E06). 객체여야 하는 컬럼은 `CHECK (JSON_TYPE(col) = 'OBJECT')` 를 더한다. 자동 CHECK 의 이름은 컬럼명(이름 규칙 예외), 콜레이션은 별칭이 정하므로 nopad 규칙의 예외 |
| 수치 | `DECIMAL(38,9)` | NUMBER 필드(D-021). 정수부 30자리 이상은 1264, **소수부 10자리 이상은 오류 없이 반올림**(Note 1265, strict 모드에서도 — 실측 E06) → **D-021b**: 앱이 유효 숫자 15자리·소수 9자리 이하만 받는다 |
| 해시 | `BINARY(32)` | SHA-256(재설정 토큰, 첨부). 정확 비교·고정 길이·콜레이션 무관. 33바이트는 1406(테스트 INV-29) |
| 순서 | `INT`(상태·필드·옵션), `BIGINT`(Task) | §4 |

### 1.3 문자셋·콜레이션 (D-035 · D-041 P-08)
- 기본 `utf8mb4` / `utf8mb4_uca1400_ai_ci` — 서버 기본값과 같다(공용 cnf `collation-server`). 이름·제목·설명처럼 사람이 읽고 검색하는 텍스트. 대소문자·악센트 무시(`'owner' = 'OWNER'`, `'résumé' = 'resume'` — 실측).
- **정확 일치 컬럼 39개는 `COLLATE utf8mb4_nopad_bin`**: `users.email`·`password_hash`·`locale`·`time_zone`, 모든 코드 컬럼(`type`·`role`·`status`·`category`·`priority`·`view_type`·`field_type`·`workspace_type`·`status_category`, 활동의 `type`·`field`·`cause`, 의존성의 `type`), `field_key`, `color`, `storage_key`·`content_type`(첨부·위키 파일), `dedupe_key`, 감사의 `event_type`·`target_type`·`ip_address`. 정확한 목록은 `SchemaSnapshotTest.NOPAD_COLUMNS`. 해시는 `BINARY(32)`.
- **왜 `utf8mb4_bin` 이 아닌가**: `utf8mb4_bin` 은 PAD SPACE 라 끝 공백을 무시하고 비교한다(`'OWNER ' = 'OWNER'` → 1). 그래서 `CHECK (role IN ('OWNER', …))` 가 `'OWNER '` 를 통과시키고, UNIQUE 는 `'k'`·`'k '` 를 같은 키로 본다(실측 E05). `utf8mb4_nopad_bin` 은 끝 공백까지 구분한다 — **P1-T02 에서 재검증**(`NopadCollationTest`: 끝 공백 코드 값 4025 거부, 끝 공백만 다른 `dedupe_key` 두 개 공존·`=` 조회 구분, 서버 비교 동작 고정).
- `utf8mb4_bin` 이 남는 곳은 MariaDB 의 `JSON` 별칭이 강제로 붙이는 JSON 컬럼 5개뿐이다(`SchemaSnapshotTest.JSON_COLUMNS`).
- FK 로 묶이는 문자열 컬럼(`workspace_type`↔`type`, `status_category`↔`category`, 값 테이블 `field_type`↔정의 `field_type`)은 문자셋·콜레이션이 같아야 한다(다르면 errno 150, 실측 E07) — 양쪽 모두 `nopad_bin`.

### 1.4 이름 규칙 (D-008 + D-041 P-06)
- 테이블 snake_case 복수형, PK `id`, FK 컬럼 `<단수>_id`, 인덱스 `ix_<table>__<cols>`, 유니크 `uq_<table>__<cols>`, FK `fk_<table>__<ref>`, CHECK `ck_<table>__<rule>`. `<cols>` 는 컬럼명을 `_` 로 이어 붙인다.
- **역할 접미사**(D-041 P-06): 한 테이블에서 같은 참조 테이블로 FK 가 둘 이상이거나 자기 참조이면 `fk_<table>__<ref>__<역할>` — 예: `fk_tasks__users__created_by`, `fk_tasks__users__archived_by`, `fk_tasks__tasks__parent`, `fk_task_dependencies__tasks__predecessor`, `fk_workflow_transitions__workflow_statuses__from`, `fk_notifications__users__recipient`(14개).
- **64자 제한**: 식별자는 64자까지(초과 1059, 실측 E07). 넘으면 `<cols>` 의 각 컬럼명에서 `_id` 를 뺀다. 해당 1건: `ix_task_field_multi_option_values__project_field_field_type`. 현재 최장 이름 61자.
- **FK 이름은 스키마 전체에서 유일**: 12.3.3 은 다른 테이블의 같은 FK 이름을 허용하지만 **11.8.9 는 errno 121 로 거부**한다(실측 E07·E14) — 폴백(D-002)을 위해 지키고, `SchemaSnapshotTest` 가 검사한다.
- **FK 자식 컬럼에는 이름 있는 인덱스를 명시**한다. 없으면 InnoDB 가 FK 제약 이름(`fk_…`)으로 인덱스를 자동 생성해 규칙이 깨진다(실측 E07). 자동 생성 인덱스 0개를 `SchemaSnapshotTest` 가 단언한다.
- 예외: JSON 자동 CHECK(컬럼명), Spring Session 공식 이름, PK(MariaDB 는 항상 `PRIMARY` — `CONSTRAINT 이름 PRIMARY KEY` 의 이름은 무시하고 Warning 1280).

### 1.5 `version` — 낙관적 잠금 (D-009 + D-041 P-04)
- `version BIGINT NOT NULL DEFAULT 0`. 갱신은 `UPDATE … SET …, version = version + 1 WHERE id = ? AND version = ?` → 0행이면 재조회해 있으면 409 `VERSION_CONFLICT`, 없으면 404. (D-042: READ COMMITTED 에서만 이 방식이 의도대로 동작한다 — §1.11)
- 대상 14개: D-009 의 8개(`workspaces`, `projects`, `tasks`, `workflow_statuses`, `custom_field_definitions`, `custom_field_options`, `milestones`, `task_comments`) **+ D-041 P-04 의 6개**(`users`, `teams`, `workspace_members`, `project_members`, `project_settings`, `project_views`). C-01 결정에 따라 이들을 바꾸는 요청(계정 설정, 팀 수정, 구성원 역할 변경, 전환 규칙 교체 등)도 본문에 `version` 이 **필수**다 — 계약 반영은 Queen 이 동기화한다(§8.2).
- 값 테이블·링크 테이블·이력·로그·토큰에는 없다. 사용자 정의 필드 값 변경은 **Task 수정**이므로 `tasks.version` 을 올린다(D-021 PATCH).

### 1.6 시간 컬럼
- 모든 `DATETIME(6)` 에 **DB 기본값·`ON UPDATE CURRENT_TIMESTAMP` 를 두지 않는다.** 앱이 주입받은 `Clock`(UTC)으로 값을 넣는다(D-007).
- 이유: `CURRENT_TIMESTAMP`/`NOW()` 는 **세션 `time_zone` 을 따른다** — 실측 E06 에서 같은 순간이 `+00:00` 세션에서는 `2026-10-24 23:59:41`, `+09:00`·`Asia/Seoul` 세션에서는 `2026-10-25 08:59:41` 로 나왔다. 연결 설정 실수 하나로 KST 값이 조용히 섞이고, 테스트에서 시계를 고정할 수도 없다. `NOT NULL` + 기본값 없음이면 앱이 빠뜨린 순간 오류가 난다.
- 공용 cnf 가 전역 `default-time-zone = '+00:00'` 을 두고 JDBC 세션도 `time_zone = '+00:00'` 을 명시한다(D-007·D-007a) — 진단 SQL 의 `NOW()` 도 UTC 다. 그래도 위 이유로 DB 기본값은 두지 않는다(`MigrationFilesTest` 가 `CURRENT_TIMESTAMP`·`NOW(` 를 금지).
- 서로 다른 순간의 시각 비교 CHECK(예: `read_at >= created_at`)는 두지 않는다 — 시계가 NTP 보정으로 뒤로 갈 수 있다. 같은 판독에서 계산한 `expires_at > created_at` 만 둔다.

### 1.7 복합 키와 컬럼 순서 (D-019 · D-041 P-07)
- 같은 프로젝트·같은 Task·타입 일치·구성원 소속은 **복합 FK** 로 강제한다. 참조되는 쪽에는 그 컬럼들이 **같은 순서로 앞에 오는 인덱스**가 있어야 하고 없으면 errno 150 이다(실측 E07 — 순서만 다른 인덱스로도 실패).
- **순서 규칙 — 범위 컬럼이 앞**(D-041 P-07): 부모 `UNIQUE (project_id, id[, 속성])`, 자식 FK `(project_id, x_id[, 속성])`. 이 순서여야 자식 쪽 FK 인덱스가 `WHERE project_id = ? AND …` 조회 인덱스를 겸한다(예: `(project_id, status_id, status_category)`, `(project_id, assignee_id)`, `(project_id, user_id)`).
- MariaDB 는 참조 쪽이 UNIQUE 가 아닌 일반 인덱스여도, 더 긴 UNIQUE 의 앞부분이어도 FK 를 허용한다(실측 E07 — InnoDB 확장). 이 스키마는 **항상 정확히 그 컬럼들의 UNIQUE** 를 둔다: 참조 대상은 후보 키라는 표준 의미를 지키고, 비유일 키 참조를 기본으로 막는 MySQL 8.4(공식 문서 기준 — 실측하지 않음)와도 같은 모양이다.
- 복합 FK 는 **MATCH SIMPLE** — 자식 FK 컬럼 중 하나라도 NULL 이면 **나머지 컬럼도 검사하지 않는다**(실측 E02: `assignee_id` 가 NULL 이면 존재하지 않는 `project_id` 도 통과). 그래서 ① 프로젝트 소유 엔티티에는 `project_id → projects(id)` 단순 FK 를 따로 두고 ② 알림처럼 짝이 모두 nullable 이면 CHECK 로 짝을 강제한다(`ck_notifications__task_requires_project` 등 — 테스트 INV-28).
- **사본 컬럼**(`project_id`, `workspace_id`, `workspace_type`, `status_category`, `field_type`)은 복합 FK 에 들어 있어 원본과 다를 수 없고, 원본을 바꾸려 하면 ON UPDATE RESTRICT 가 막는다 — 이것이 불변 규칙(워크스페이스 `type`, 상태 `category`(D-015a), 필드 `field_type`, 소속 프로젝트)의 DB 쪽 근거다(테스트 INV-03·11·19).
- **생성 컬럼과 FK**(D-041 P-10 정정 기록): 12.3.3·11.8.9 모두 생성 컬럼(VIRTUAL/STORED)이 들어간 FK 를 `RESTRICT`·`ON DELETE CASCADE` 로는 **허용하고 강제한다**(실측 E03·E14). `ON DELETE SET NULL`·`ON UPDATE CASCADE` 만 1905 로 거부된다. 그래도 이 스키마는 **FK 에 생성 컬럼을 쓰지 않는다** — 문서화된 지원 범위가 분명하지 않고, 일반 컬럼 + `DEFAULT` + `CHECK` 로 같은 보장을 얻는다(`field_type`, `parent_depth`). 생성 컬럼은 부분 유니크 3곳에만 쓴다(§1.10).

### 1.8 FK 동작 — ON DELETE / ON UPDATE
- **기본 `ON DELETE RESTRICT ON UPDATE RESTRICT`(70개 중 68개).** 업무 엔티티(워크스페이스·프로젝트·Task·상태·필드·옵션·마일스톤·댓글·첨부·사용자)는 물리 삭제하지 않고 보관·소프트 삭제하므로(D-018), RESTRICT 는 실수로 지우는 것을 막는 안전망이다.
- **`ON DELETE CASCADE` 는 2개**: `SPRING_SESSION_ATTRIBUTES → SPRING_SESSION`(공식 DDL), `password_reset_tokens → users`(자격 증명 부산물). `SchemaSnapshotTest` 가 정확히 이 2개임을 단언한다.
- **`ON DELETE SET NULL` 은 쓰지 않는다** (실측 E02, D-041 P-10): 복합 FK 의 SET NULL 은 FK 의 **모든 컬럼**을 NULL 로 만들려 하므로 NOT NULL `project_id` 가 들어가면 테이블 생성 자체가 실패하고(errno 150), `project_id` 를 nullable 로 바꾸면 삭제 시 `project_id` 까지 NULL 이 되어 행이 고아가 된다. → 담당자·참여자·USER 값 정리는 앱이 먼저 한다(D-019a·D-041 P-03, `erd-v1.md` §6.3, 테스트 `MemberRemovalOrderTest`).
- **`ON UPDATE CASCADE` 는 쓰지 않는다**: PK 는 불변 UUID 이고, 복합 키의 속성(`type`, `category`, `field_type`, `depth`)은 바뀌면 안 되는 값이다 — RESTRICT 가 그 불변식을 지킨다.
- 앱 코드는 `foreign_key_checks`·`check_constraint_checks` 를 **절대 끄지 않는다** — 세션 단위로 꺼지고, 끄면 CHECK 위반 값(`'garbage'`, `5`)도 그대로 들어간다(실측 E05). CHECK 는 앱 검증을 대체하지 않는 최후 방어선이다(D-041).

### 1.9 인덱스 원칙
- 실제 조회 패턴 기준(§3). FK 자식 인덱스가 조회 인덱스를 겸하도록 컬럼 순서를 맞췄다(§1.7).
- `archived_at IS NULL` 은 등치처럼 인덱스 접근(ref)에 쓰인다(실측 E11: 보드 쿼리 `ref const,const`, filesort 없음) → 보관 제외 조건이 있는 조회 인덱스는 `(범위, archived_at, …)` 순서.
- 프로젝트 범위 조회의 나머지 필터(우선순위·제목 `LIKE`)는 그 프로젝트의 활성 Task 안에서 거른다 — 필터 조합마다 인덱스를 만들지 않는다(쓰기 비용). ⚠ 프로젝트당 활성 Task 수에는 **상한이 없다** — 2,000 은 보드·타임라인 한 응답의 **응답 상한**(`truncated`)이지 데이터 상한이 아니다(D-011 정정, D-048 A-04·D-049). 그래서 이 선택의 비용(정렬·필터 시간)은 Task 수에 비례해 커질 수 있고, 2,000 을 넘는 프로젝트의 비용은 **Phase 7 성능 시나리오의 위험**으로 관리한다(§3 Q12·Q13 실측, §9 U-06).
- 사용자 정의 필드 값으로 필터·정렬하는 인덱스는 두지 않는다(MVP API 에 없음 — 필요해지면 값 테이블에 `(field_id, <값 컬럼>)` 추가).

### 1.10 부분 유니크 — NULL 은 중복 허용
UNIQUE 인덱스에서 NULL 끼리는 같지 않다(실측 E04). 그래서 '조건을 만족하는 행 중에서만 유일'을 **STORED 생성 컬럼 + UNIQUE** 로 만든다(VIRTUAL 도 동작했지만 STORED 로 통일 — 인덱스가 일반 값 인덱스가 되어 단순하다).

| 규칙 | 생성 컬럼 (STORED) | UNIQUE | 테스트 |
|---|---|---|---|
| 사용자당 PERSONAL 워크스페이스 최대 1개 | `workspaces.personal_owner_id UUID AS (IF(type = 'PERSONAL', created_by, NULL))` | `uq_workspaces__personal_owner_id` | INV-01 |
| PERSONAL 워크스페이스 구성원 최대 1명 (D-041 P-05) | `workspace_members.personal_workspace_id UUID AS (IF(workspace_type = 'PERSONAL', workspace_id, NULL))` | `uq_workspace_members__personal_workspace_id` | INV-02 |
| 프로젝트당 기본 상태 최대 1개 | `workflow_statuses.default_marker TINYINT AS (IF(is_default = 1, 1, NULL))` | `uq_workflow_statuses__project_id_default_marker` | INV-08 |

'정확히 1개'의 **최소 쪽**은 제약으로 표현할 수 없어 앱이 같은 트랜잭션에서 부모 행 `FOR UPDATE` 로 보장한다(D-042). 기본 상태 교체는 **기존 해제 → 새 지정** 순서(반대면 즉시 1062 — MariaDB 는 유니크를 문장·트랜잭션 끝까지 미루지 않는다). 생성 컬럼은 API 에 노출하지 않는다.

### 1.11 세션·서버 설정 전제 (backend·devops 와 공유)
- 서버 설정 정본은 `deploy/docker/mariadb/conf.d/taskflow.cnf`(devops 소유, compose 와 Testcontainers 가 같은 파일을 씀 — D-035): `character-set-server = utf8mb4`, `collation-server = utf8mb4_uca1400_ai_ci`, `default-time-zone = '+00:00'`, **`transaction-isolation = READ-COMMITTED`**(D-042). `sql_mode` 는 건드리지 않는다.
- `sql_mode` 에 `STRICT_TRANS_TABLES` 가 있어야 한다. 12.3.3 기본값: `STRICT_TRANS_TABLES,ERROR_FOR_DIVISION_BY_ZERO,NO_AUTO_CREATE_USER,NO_ENGINE_SUBSTITUTION`(실측). 이 명세의 길이·범위 보장(1264·1406)은 strict 모드 전제다.
- **격리 수준 READ COMMITTED(D-042)**: 앱 연결 풀이 명시한다(서버 설정에 기대지 않음). 부모 FK 가드의 동시성 안전은 이 격리 수준에서 다시 확인했다 — `ParentFkConcurrencyTest`(V11 뒤 — 깊이 1 장치는 V11 이 지웠다, P-01·D-128): 커밋 전 부모를 가리키는 자식은 부모 롤백 뒤 1452, 커밋 전 자식이 있는 부모를 다른 프로젝트로 옮기기는 1451, 반대 순서는 1452 — 모두 뒤쪽 세션이 실제 `LOCK WAIT` 에 들어간 뒤 앞쪽을 끝낸다(FK 검사는 격리 수준과 무관하게 잠금 읽기를 쓴다).
- `check_constraint_checks = 1`, `foreign_key_checks = 1`(기본값, 실측) — 앱은 끄지 않는다.
- JDBC 세션 `time_zone = '+00:00'`(D-007a). `lower_case_table_names = 0`(리눅스 컨테이너 기본, 실측) — SQL 의 테이블 이름은 이 문서와 **정확히 같은 대소문자**로 쓴다(특히 `SPRING_SESSION`).
- DB 기본 문자셋·콜레이션 `utf8mb4` / `utf8mb4_uca1400_ai_ci` — Spring Session 테이블이 이것을 상속한다(`SchemaSnapshotTest` 가 전 테이블 콜레이션을 단언).

### 1.12 미사용(예약) 테이블·컬럼
원본 §6 과 결정에 따라 만들었지만 **MVP API 가 쓰지 않는** 객체다. 지금은 비어 있거나 서버만 채운다 — 기능을 넣을 때 마이그레이션 없이 쓸 수 있게 미리 둔다. 쓰기 시작하면 이 표에서 지운다.

| 객체 | 상태 | 근거 |
|---|---|---|
| `project_views`(테이블 전체) | 미사용 — 저장된 뷰는 P2(요구사항 FR-033·A-17) | 원본 §6.1, D-041 C-05 |
| `teams.archived_at` | 미사용 — MVP 에서 팀은 삭제·보관하지 않음 | D-044 |
| `workspaces.archived_at` | 미사용 — 워크스페이스 보관은 P2. 'PERSONAL 보관 불가' CHECK 만 유효 | D-018a |
| `tasks.position` | **서버만 채움**(생성·상태 변경 시 열 끝 값), API 미노출 — 열 안 수동 정렬은 P1·Phase 미배정(FR-065·A-10) | D-041 C-02, §4 |

(`task_activities.cause` 는 이 표에서 뺐다 — 계약 `TaskActivity.cause` 가 필수 필드가 됐다, D-048 A-02.)

### 1.13 앱이 강제하는 개수 상한 (DB 미강제) — 그리고 세는 인덱스
개수 상한은 행 사이의 성질이라 CHECK·FK 로 표현할 수 없다(트리거는 쓰지 않는다). 앱이 같은 트랜잭션에서 부모 행을 `FOR UPDATE` 로 잠근 뒤 세고(동시 요청 경쟁 방지 — D-042·ADR-011), 넘으면 **422 `LIMIT_EXCEEDED`**(요청 목록 길이만으로 판정하는 참여자·MULTI 선택 수는 400 `VALIDATION_FAILED`). 값의 정본은 **계약**(오퍼레이션 설명·`docs/api/README.md` §4.1)이고, 아래는 DB 쪽에서 본 같은 목록 — 각 개수를 어떤 인덱스로 세는지(풀 스캔이 없는지)를 함께 적었다. `erd-v1.md` §5.1 과 같은 값이다.

| 상한 | 값 | 세는 것 | 세는 인덱스(접두) | 근거 |
|---|---|---|---|---|
| 사용자당 소속 워크스페이스 | 100 | 그 사용자의 워크스페이스 멤버십(PERSONAL 포함) | `ix_workspace_members__user_id` | D-048 A-23 |
| 워크스페이스 구성원 | 1,000 | 그 워크스페이스의 멤버십 | PK `workspace_members (workspace_id, …)` | D-048 A-23 |
| 워크스페이스당 팀 | 200 | 그 워크스페이스의 팀(팀은 삭제·보관 없음 — D-044) | `uq_teams__workspace_id_id` | D-048 A-23 |
| 프로젝트 구성원 | 1,000 | 명시적 프로젝트 멤버십 | PK `project_members (project_id, …)` | D-048 A-23 |
| 프로젝트당 활성 상태 | 30 | `archived_at IS NULL` 인 상태 | `uq_workflow_statuses__project_id_id` | D-048 A-23(기존 확정) |
| 프로젝트당 활성 사용자 정의 필드 | 50 | `archived_at IS NULL` 인 필드 | `uq_custom_field_definitions__project_id_field_key` | D-021a |
| 필드당 활성 옵션 | 100 | `archived_at IS NULL` 인 옵션 | `uq_custom_field_options__field_id_id` | D-048 A-23(기존 확정) |
| 프로젝트당 활성 마일스톤 | 500 | `archived_at IS NULL` 인 마일스톤(복원 포함) | `uq_milestones__project_id_id` | D-048 A-23 |
| Task 첨부 | 100 | 그 Task 의 삭제되지 않은 첨부 — **댓글 첨부 포함** | `ix_attachments__task_id_comment_id_created_at` | D-048 A-23, D-049 |
| 댓글 첨부 | 10 | 그 댓글의 삭제되지 않은 첨부 | `ix_attachments__task_id_comment_id_created_at` | D-048 A-23 |
| 워크스페이스당 위키 페이지 | 2,000 | 살아 있는 + 휴지통 페이지(워크스페이스 행 잠금 뒤 — ADR-013 §3.3) | `uq_wiki_pages__workspace_id_id` | D-123 · FR-355 |
| 위키 페이지당 파일 | 100 | 그 페이지의 삭제되지 않은 파일 | `ix_wiki_files__workspace_id_page_id_created_at` | D-125 · FR-355 |
| 위키 페이지 깊이 | 10 | 루트 = 1, 하위 트리 포함(행 사이 성질 — `WikiTreeRules`) | — | D-123 · FR-355 |
| 부모 Task 당 하위 Task | 200 | 보관된 하위 Task 포함 | `ix_tasks__project_id_parent_task_id_wbs_position`(V11 — 그 전 `ix_tasks__project_id_parent_task_id_parent_depth`, §2.16.1) | D-049 |
| Task 트리 깊이(WBS) | 5단계(깊이 0..4) — 앱(카드 WBS-04 `1b95435`·WBS-05 `b5a7171`). V11(WBS-02) 뒤 DB 는 깊이를 강제하지 않는다(§2.16 비고) | 새 부모의 깊이 + 1 + 옮기는 하위 트리 높이(행 사이 성질 — `TaskHierarchy`, 단계별 순회 ≤ 4 문장) | `ix_tasks__project_id_parent_task_id_wbs_position` | D-128 · FR-367 |
| Task 당 보관되지 않은 자손(WBS) — 카드 WBS-04·WBS-05 | 1,999 | 새 사슬의 뿌리의 보관되지 않은 자손 — 뿌리를 포함한 하위 트리 ≤ 2,000(생성·다른 뿌리의 트리로 이동해 들어올 때 — 같은 뿌리 안의 이동·최상위로 옮기기·복원은 보지 않음) | `ix_tasks__project_id_archived_at_parent_task_id_wbs_position`(골격) | D-128 · FR-367 |
| 최상위 댓글당 대댓글 | 500 | 삭제된 대댓글 포함 | `ix_task_comments__task_id_parent_comment_id_created_at` | D-049 |
| Task 당 의존성 | 100 | 선행 + 후행(보관된 상대 포함) | `uq_task_dependencies__predecessor_task_id_successor_task_id` + `ix_task_dependencies__project_id_successor_task_id` | D-049 |
| Task 참여자 | 50 | 요청 목록의 길이(본문만으로 판정 → 400) | — | D-047 |
| MULTI_SELECT 값의 선택 수 | 50 | 요청 값 목록의 길이(→ 400) | — | D-021 |

- **상한이 아닌 것**: 보드·타임라인의 2,000 은 한 응답에 담는 Task 수다(`truncated`). **프로젝트당 활성 Task 수는 제한하지 않는다** — Task 생성·복원에 `LIMIT_EXCEEDED` 가 없다(D-011 정정 — D-048 A-04·D-049). 2,000 을 넘는 프로젝트의 정렬·필터 비용은 §3 Q12·Q13, §9 U-06. 보관된 상태·필드·옵션·마일스톤의 개수도 제한하지 않는다(D-049 — 위험 수용).

### 1.14 CHECK 와 NULL — UNKNOWN 은 위반이 아니다
- CHECK 는 식이 **거짓(0)일 때만** 위반이다. 식이 NULL(UNKNOWN)이면 통과한다(SQL 표준 — 실측 E16). 예: D-048 A-01 이 정한 식 `(deleted_at IS NULL AND char_length(body) BETWEEN 1 AND 10000) OR (…)` 은 `body` 를 NULL 허용으로 바꾸자 **살아 있는 댓글의 NULL 본문을 통과시켰다**(`char_length(NULL)` → NULL → 식 전체 UNKNOWN).
- 그래서 nullable 컬럼이 들어간 CHECK 는 NULL 인 경우를 식에서 직접 다룬다: `IS [NOT] NULL` 항을 명시하거나(`ck_task_comments__body_matches_deleted` 의 `body IS NOT NULL`), null-safe `<=>` 를 쓰거나(`ck_task_activities__custom_field_pair`), 양쪽을 `IS NULL` 비교로 만든다(`(a IS NULL) = (b IS NULL)` — 짝 CHECK 들). 'X 이면 Y 는 NULL 이 아니다' 같은 규칙은 NULL 로 위반하는 행을 **부정 테스트로 꼭 넣는다**(INV-42).
- NOT NULL 컬럼만 쓰거나 nullable 컬럼을 `IS [NOT] NULL` 로만 다루는 CHECK(`cause IN (…)`, `size_bytes > 0`, `(type = 'UPDATED') = (field IS NOT NULL)` — `type` 은 NOT NULL)는 UNKNOWN 이 생기지 않는다. 반대로 nullable 코드 컬럼의 `IN (…)` CHECK 는 NULL 을 통과시킨다 — 그래서 `cause` 는 NOT NULL 로 두었다(D-048 A-02).

## 2. 테이블 명세

> 마이그레이션 순서(= 모듈 순서)로 적었다. 표의 타입·NULL·기본값·제약 식은 **실제 마이그레이션 V1~V9 를 적용한 서버**가 만든 값이다(§0). §2.35·§2.36(V10 — 카드 W3)도 같은 방식으로 Testcontainers 빈 DB 의 `information_schema` 에서 옮겼다. 서버는 `BOOLEAN` 을 `tinyint(1)`, `JSON` 을 `longtext … utf8mb4_bin` 으로 보여 준다. "—" 는 기본값 없음(NOT NULL 이면 반드시 값을 넣어야 함). 공통 컬럼 `id`·`version`·`created_at`·`updated_at` 의 규칙은 §1.2·§1.5·§1.6. 비고의 "실측"은 P0-T04 스파이크(부록 A), "테스트 INV-xx"는 P1-T02 자동 테스트다.

### 2.1 `users`

- **목적**: 로그인 계정과 프로필(표시 이름·UI 언어·시간대).
- **소유 모듈**: `identity` · **마이그레이션**: V1 · **version**: 있음 (D-041 P-04 — 계정 설정 수정 요청에 `version` 필수)

| 컬럼 | 타입 | NULL | 기본값 | 설명 |
|---|---|---|---|---|
| `id` | `UUID` | NOT NULL | — | PK. UUIDv7 — 애플리케이션 생성(D-006). DB 기본값 없음 |
| `email` | `VARCHAR(254)` `COLLATE utf8mb4_nopad_bin` | NOT NULL | — | 로그인 ID. 소문자·trim 정규화 후 저장(D-012), 정확 일치 비교 |
| `password_hash` | `VARCHAR(255)` `COLLATE utf8mb4_nopad_bin` | NOT NULL | — | `DelegatingPasswordEncoder` 출력(`{bcrypt}$2a$12$…`, 약 68자, D-012). 다른 알고리즘 접두어도 수용하도록 255자 |
| `display_name` | `VARCHAR(50)` | NOT NULL | — | 표시 이름(≤50자) |
| `locale` | `VARCHAR(5)` `COLLATE utf8mb4_nopad_bin` | NOT NULL | `'ko'` | UI 언어 `ko`/`en`(기본 `ko`, D-007·프롬프트 §10) |
| `time_zone` | `VARCHAR(64)` `COLLATE utf8mb4_nopad_bin` | NOT NULL | `'Asia/Seoul'` | IANA 시간대 ID(기본 `Asia/Seoul`) — '오늘'·지연·마감 임박 판정 기준(D-007). 실재 여부는 앱이 `ZoneId.of` 로 검증 |
| `version` | `BIGINT` | NOT NULL | `0` | 낙관적 잠금(D-009): `UPDATE … SET version = version + 1 WHERE id = ? AND version = ?` |
| `created_at` | `DATETIME(6)` | NOT NULL | — | 생성 시각(UTC, 앱 `Clock`) — DB 기본값 없음(§1.6) |
| `updated_at` | `DATETIME(6)` | NOT NULL | — | 마지막 수정 시각(UTC, 앱 `Clock`) |

- **PK**: `(id)`
- **FK**: 없음
- **UNIQUE**

| 이름 | 컬럼 | 목적 |
|---|---|---|
| `uq_users__email` | `(email)` | 로그인 조회(`email = ?`), 중복 가입 차단(409 `EMAIL_ALREADY_REGISTERED`) |

- **CHECK**

| 이름 | 식 (서버가 정규화한 형태) | 의미 |
|---|---|---|
| `ck_users__display_name_not_blank` | `char_length(trim(display_name)) > 0` | 공백만 있는 값 금지(앱은 유니코드 공백까지 검증) |
| `ck_users__email_normalized` | `email regexp '^[^[:space:]A-Z]+@[^[:space:]A-Z]+$'` | ASCII 대문자·공백 없음 + `@` 포함 — 정규화 누락 방어(형식 검증 자체는 앱). 실측 4025 |
| `ck_users__locale` | `locale in ('ko','en')` | `ko`/`en` 만 · 목록 = 계약 `Locale`(`ContractEnumAlignmentTest`) |
| `ck_users__time_zone_format` | `time_zone regexp '^[A-Za-z][A-Za-z0-9_+/-]*$'` | IANA ID 문자 집합만(실재 여부는 앱) |

- **비고**
  - 사용자 **물리 삭제는 MVP 범위 밖**(탈퇴·익명화는 P2). 그래서 `users` 를 참조하는 FK 는 모두 RESTRICT 이고(재설정 토큰만 CASCADE), 구성원 제거는 users 행을 건드리지 않는다.
  - Spring Session `PRINCIPAL_NAME` 은 이메일이 아니라 **이 테이블의 `id` 문자열**이다(D-044 확정 — 이메일 변경·대소문자 정규화와 무관, 36자 ≤ `VARCHAR(100)`). 비밀번호 재설정 시 `DELETE FROM SPRING_SESSION WHERE PRINCIPAL_NAME = ?` 로 모든 세션을 무효화한다(D-012).
  - `password_hash` 는 어떤 API 응답·로그에도 나가지 않는다.

### 2.2 `password_reset_tokens`

- **목적**: 비밀번호 재설정 토큰(D-012). 토큰 원문은 저장하지 않고 SHA-256 해시만 저장한다.
- **소유 모듈**: `identity` · **마이그레이션**: V1 · **version**: 없음 (1회용 상태만 `used_at` 으로 기록)

| 컬럼 | 타입 | NULL | 기본값 | 설명 |
|---|---|---|---|---|
| `id` | `UUID` | NOT NULL | — | PK. UUIDv7 — 애플리케이션 생성(D-006). DB 기본값 없음 |
| `user_id` | `UUID` | NOT NULL | — | 대상 사용자 |
| `token_hash` | `BINARY(32)` | NOT NULL | — | 토큰 원문(256비트 난수, URL-safe)의 SHA-256 32바이트. 원문·링크는 DB·로그 어디에도 남기지 않는다(D-012) |
| `expires_at` | `DATETIME(6)` | NOT NULL | — | 만료 시각 = 발급 + 30분(D-012) |
| `used_at` | `DATETIME(6)` | NULL | NULL | 사용(또는 무효화) 시각. NULL = 미사용 |
| `created_at` | `DATETIME(6)` | NOT NULL | — | 발급 시각 |

- **PK**: `(id)`
- **FK**

| 이름 | 컬럼 → 참조 | ON DELETE / ON UPDATE | 이유 |
|---|---|---|---|
| `fk_password_reset_tokens__users` | `(user_id)` → `users(id)` | CASCADE / RESTRICT | 토큰은 사용자에 종속된 자격 증명 부산물 → 사용자 삭제 시 함께 제거(업무 테이블 중 유일한 CASCADE) |

- **UNIQUE**

| 이름 | 컬럼 | 목적 |
|---|---|---|
| `uq_password_reset_tokens__token_hash` | `(token_hash)` | 확정 요청의 토큰 조회(`token_hash = ?`), 충돌 방지 |

- **CHECK**

| 이름 | 식 (서버가 정규화한 형태) | 의미 |
|---|---|---|
| `ck_password_reset_tokens__expires_after_created` | `expires_at > created_at` | 만료는 발급 이후(같은 Clock 판독으로 계산되므로 안전) |

- **인덱스**

| 이름 | 컬럼 | 위한 조회 |
|---|---|---|
| `ix_password_reset_tokens__expires_at` | `(expires_at)` | 만료 토큰 정리 작업(범위 삭제) |
| `ix_password_reset_tokens__user_id` | `(user_id)` | FK 자식 + 사용자의 미사용 토큰 일괄 무효화 |

- **비고**
  - 1회용 처리: `UPDATE password_reset_tokens SET used_at = :now WHERE token_hash = :h AND used_at IS NULL AND expires_at > :now` 의 영향 행이 1 이면 성공 — 동시에 두 번 제출돼도 한 번만 성공한다.
  - 재설정 확정 시 같은 사용자의 다른 미사용 토큰도 `used_at` 으로 무효화하고, 그 사용자의 세션을 모두 삭제한다(D-012). 새 토큰 발급 시 이전 미사용 토큰을 무효화할지는 앱 정책(권장: 무효화).
  - 만료·사용된 토큰의 정리 작업(예: 7일 지난 행 삭제)은 `ix_password_reset_tokens__expires_at` 으로 범위 삭제한다.

### 2.3 `SPRING_SESSION`

- **목적**: Spring Session JDBC 4.1.1 세션 저장소. jar 안의 공식 `org/springframework/session/jdbc/schema-mysql.sql` 을 **글자 그대로** 쓴다(4.1.1 jar 에는 `schema-mariadb.sql` 이 없다 — 부록 B).
- **소유 모듈**: `identity (Spring Session 인프라)` · **마이그레이션**: V1 · **version**: 없음 (라이브러리 소유)

| 컬럼 | 타입 | NULL | 기본값 | 설명 |
|---|---|---|---|---|
| `PRIMARY_ID` | `CHAR(36)` | NOT NULL | — | 내부 PK(UUID 문자열) |
| `SESSION_ID` | `CHAR(36)` | NOT NULL | — | 세션 ID(쿠키 `TASKFLOW_SESSION` 값에 대응). 로그인 시 교체(D-012) |
| `CREATION_TIME` | `BIGINT` | NOT NULL | — | 생성 시각(epoch ms) |
| `LAST_ACCESS_TIME` | `BIGINT` | NOT NULL | — | 마지막 접근 시각(epoch ms) |
| `MAX_INACTIVE_INTERVAL` | `INT` | NOT NULL | — | 유휴 만료(초, `TASKFLOW_SESSION_TIMEOUT` 기본 60분 = 3600) |
| `EXPIRY_TIME` | `BIGINT` | NOT NULL | — | 만료 시각(epoch ms) |
| `PRINCIPAL_NAME` | `VARCHAR(100)` | NULL | NULL | 인증 주체 이름 — 사용자 `id` 문자열(D-044 확정, §2.1 users 비고) |

- **PK**: `(PRIMARY_ID)` — 공식 DDL
- **FK**: 없음
- **UNIQUE**

| 이름 | 컬럼 | 목적 |
|---|---|---|
| `SPRING_SESSION_IX1` | `(SESSION_ID)` | 요청마다 세션 ID 조회(공식 DDL) |

- **인덱스**

| 이름 | 컬럼 | 위한 조회 |
|---|---|---|
| `SPRING_SESSION_IX2` | `(EXPIRY_TIME)` | 만료 세션 정리(`EXPIRY_TIME < now`, 공식 DDL) |
| `SPRING_SESSION_IX3` | `(PRINCIPAL_NAME)` | 사용자별 세션 조회·일괄 무효화(D-012, 공식 DDL) |

- **비고**
  - D-008 이름 규칙·D-035 콜레이션 명시의 **예외**: 라이브러리가 대문자 테이블·컬럼 이름으로 SQL 을 만들고, 리눅스 MariaDB 는 `lower_case_table_names=0` 이라 테이블 이름 대소문자를 구분한다(실측). DDL 을 고치지 않는다.
  - 문자셋 절이 없으므로 **DB 기본값**(`utf8mb4` / `utf8mb4_uca1400_ai_ci`)을 따른다(실측: 생성된 테이블이 DB 기본 콜레이션을 상속). compose·Testcontainers 가 DB 를 이 기본값으로 만들어야 한다(D-035).
  - MariaDB 는 PK 제약 이름(`SPRING_SESSION_PK`)을 무시하고 Warning 1280 을 낸다 — 무해.
  - 백엔드 설정: `spring.session.jdbc.initialize-schema=never`(스키마는 Flyway 만 소유 — D-005·D-012). 만료 세션 정리는 Spring Session 의 정리 작업이 `SPRING_SESSION_IX2` 로 수행.

### 2.4 `SPRING_SESSION_ATTRIBUTES`

- **목적**: 세션 속성(SecurityContext, CSRF 토큰 등 직렬화 바이트). 공식 DDL 그대로.
- **소유 모듈**: `identity (Spring Session 인프라)` · **마이그레이션**: V1 · **version**: 없음 (라이브러리 소유)

| 컬럼 | 타입 | NULL | 기본값 | 설명 |
|---|---|---|---|---|
| `SESSION_PRIMARY_ID` | `CHAR(36)` | NOT NULL | — | 세션(`SPRING_SESSION.PRIMARY_ID`) |
| `ATTRIBUTE_NAME` | `VARCHAR(200)` | NOT NULL | — | 속성 이름 |
| `ATTRIBUTE_BYTES` | `BLOB` | NOT NULL | — | 직렬화된 속성 값 |

- **PK**: `(SESSION_PRIMARY_ID, ATTRIBUTE_NAME)` — 공식 DDL
- **FK**

| 이름 | 컬럼 → 참조 | ON DELETE / ON UPDATE | 이유 |
|---|---|---|---|
| `SPRING_SESSION_ATTRIBUTES_FK` | `(SESSION_PRIMARY_ID)` → `SPRING_SESSION(PRIMARY_ID)` | CASCADE / RESTRICT | 공식 DDL 그대로 — 세션 삭제 시 속성 삭제(실측) |

- **비고**
  - 세션 행 삭제 시 속성이 함께 삭제된다(공식 DDL 의 ON DELETE CASCADE — 실측 확인).
  - `ATTRIBUTE_BYTES` 는 `BLOB`(최대 65,535바이트)이다. 세션에 큰 객체를 넣지 않는다(사용자 ID·권한 정도).

### 2.5 `audit_logs`

- **목적**: 보안·관리 감사 로그(D-027·D-027a): 로그인 성공·실패·로그아웃, 비밀번호 변경·재설정, 구성원 추가·역할 변경·제거, 프로젝트·Task 보관·복원, 필드 보관, 첨부 삭제 — 정확한 목록은 비고의 표(정본).
- **소유 모듈**: `shared` · **마이그레이션**: V1 · **version**: 없음 (추가 전용)

| 컬럼 | 타입 | NULL | 기본값 | 설명 |
|---|---|---|---|---|
| `id` | `UUID` | NOT NULL | — | PK. UUIDv7 — 애플리케이션 생성(D-006). DB 기본값 없음 |
| `event_type` | `VARCHAR(50)` `COLLATE utf8mb4_nopad_bin` | NOT NULL | — | 이벤트 코드 — 허용 목록의 **정본은 이 절 비고의 표**(앱 enum 은 같아야 함), CHECK 는 형식만 |
| `actor_id` | `UUID` | NULL | NULL | 행위자(미식별 — 예: 존재하지 않는 계정의 로그인 실패 — 이면 NULL). FK 없음 |
| `workspace_id` | `UUID` | NULL | NULL | 관련 워크스페이스(로그인 등은 NULL). FK 없음 |
| `project_id` | `UUID` | NULL | NULL | 관련 프로젝트. FK 없음 |
| `target_type` | `VARCHAR(50)` `COLLATE utf8mb4_nopad_bin` | NULL | NULL | 대상 종류 코드(`USER`·`PROJECT`·`TASK`·`CUSTOM_FIELD`·`ATTACHMENT`·`COMMENT`·`WIKI_PAGE`·`WIKI_FILE` — 이벤트별 값은 비고의 표) |
| `target_id` | `UUID` | NULL | NULL | 대상 ID(`target_type` 과 함께 설정) |
| `ip_address` | `VARCHAR(45)` `COLLATE utf8mb4_nopad_bin` | NULL | NULL | 요청 IP(IPv6 표기 최대 45자). 프록시 뒤에서는 신뢰 가능한 헤더만 사용(앱) |
| `user_agent` | `VARCHAR(500)` | NULL | NULL | User-Agent(앱이 500자로 절단) |
| `details` | `JSON` | NULL | NULL | 이벤트별 추가 정보(JSON 객체). 비밀번호·토큰·세션 ID·재설정 링크 금지(D-027) |
| `created_at` | `DATETIME(6)` | NOT NULL | — | 발생 시각(UTC) |

- **PK**: `(id)`
- **FK**: 없음 (의도 — 비고 참고)
- **CHECK**

| 이름 | 식 (서버가 정규화한 형태) | 의미 |
|---|---|---|
| `ck_audit_logs__details_object` | `details is null or json_type(details) = 'OBJECT'` | `details` 는 JSON 객체 |
| `ck_audit_logs__event_type_format` | `event_type regexp '^[A-Z][A-Z0-9_]*$'` | UPPER_SNAKE 형식(목록은 앱 enum) |
| `ck_audit_logs__target_pair` | `target_type is null = (target_id is null)` | `target_type` 과 `target_id` 는 함께 설정 |
| `ck_audit_logs__target_type_format` | `target_type is null or target_type regexp '^[A-Z][A-Z0-9_]*$'` | UPPER_SNAKE 형식 |
| `details` | `json_valid(details)` | `JSON` 별칭이 자동으로 만든 `json_valid` (이름은 MariaDB 가 컬럼명으로 붙임 — 이름 규칙 예외) |

- **인덱스**

| 이름 | 컬럼 | 위한 조회 |
|---|---|---|
| `ix_audit_logs__actor_id_created_at` | `(actor_id, created_at)` | 사용자별 보안 이벤트(로그인 이력) 조사 |
| `ix_audit_logs__workspace_id_created_at` | `(workspace_id, created_at)` | 워크스페이스 감사 로그 최신순(`WHERE workspace_id = ? ORDER BY created_at DESC`) — filesort 없음(실측) |

- **비고**
  - **FK 를 두지 않는다**(의도): 감사 기록은 참조 대상보다 오래 살아야 하고(CASCADE 는 증거 소실, RESTRICT 는 향후 정리 차단), 실패한 로그인처럼 대상이 없을 수도 있다. ID 는 '그 시점의 값'으로만 해석한다.
  - 소유 모듈을 `shared` 로 둔다: identity·workspace·project·customfield·attachment 가 모두 기록하므로 특정 업무 모듈에 두면 모듈 순환이 생길 수 있다(D-029). — D-041 P-09 확정.
  - UPDATE/DELETE 하지 않는다(보존 기간·정리는 P2). `details` 에 비밀번호·토큰·세션 ID·쿠키·재설정 링크·파일 내용을 넣지 않는다(D-027·D-033).
  - **`event_type` 허용 목록의 정본은 아래 표다**(D-027·D-027a·요구사항 NFR-161, P0-T07-A A-11). 앱의 감사 이벤트 enum(`shared` 모듈)은 이 표와 **같아야 하고**, 이벤트를 늘리거나 바꿀 때는 이 표를 먼저 고친다. DB CHECK 는 형식(UPPER_SNAKE)만 본다 — 추가 전용 로그라 목록을 DB 에 고정하면 이벤트를 늘릴 때마다 마이그레이션이 필요하고, 옛 코드가 남아도 해가 없기 때문이다.
  - 공통 기록 규칙: `created_at`(UTC), 요청이 있으면 `ip_address`·`user_agent`, **요청의 `traceId` 는 `details.traceId`**(NFR-161 — 전용 컬럼 없음), 구성원·프로젝트 범위 이벤트는 `workspace_id`·`project_id` 도 채운다. `details` 에 비밀번호·토큰·세션 ID·재설정 링크·댓글 본문·파일 내용을 넣지 않는다(D-027·D-046). 표에 없는 동작(필드·마일스톤 복원, 상태·마일스톤 보관 등)은 감사 대상이 아니다 — 댓글 삭제는 D-051 로 `COMMENT_DELETED` 를 기록한다(계약·NFR-161 범위).

- **`event_type` 허용 목록 (정본 — A-11)**

| `event_type` | 기록하는 때 (계약 오퍼레이션) | `actor_id` | `target_type` | 근거 |
|---|---|---|---|---|
| `LOGIN_SUCCEEDED` | `login` 성공 | 로그인한 사용자 | — | D-027, FR-302 |
| `LOGIN_FAILED` | `login` 실패(존재하지 않는 계정 포함 — 응답은 같은 401) | 계정이 있으면 그 사용자, 없으면 NULL | — | D-027, FR-302 |
| `LOGOUT` | `logout` — 로그인 상태였을 때만(세션 없는 204 는 기록 안 함) | 로그아웃한 사용자 | — | D-027a, FR-303 |
| `PASSWORD_CHANGED` | `changePassword` 성공 | 본인 | — | D-027a, FR-311 |
| `PASSWORD_RESET_REQUESTED` | `requestPasswordReset`(응답은 가입 여부와 무관하게 202) | 가입된 이메일이면 그 사용자, 아니면 NULL | — | D-027, NFR-161 |
| `PASSWORD_RESET_COMPLETED` | `confirmPasswordReset` 성공(모든 세션 무효화와 같은 트랜잭션) | 비밀번호가 바뀐 사용자 | — | D-012, FR-307 |
| `WORKSPACE_MEMBER_ADDED` | `addWorkspaceMember` | 추가한 OWNER·ADMIN | `USER`(추가된 사람) | D-027, D-013a |
| `WORKSPACE_MEMBER_ADD_REJECTED` | `addWorkspaceMember` 가 미가입 이메일로 422 `USER_NOT_REGISTERED` — 별도 트랜잭션으로 기록(예외 롤백과 무관), `details.reason`, **시도한 이메일은 기록하지 않음** | 시도한 OWNER·ADMIN | — | D-013a, D-053 |
| `WORKSPACE_MEMBER_ROLE_CHANGED` | `updateWorkspaceMember` | 바꾼 사람 | `USER` | D-027 |
| `WORKSPACE_MEMBER_REMOVED` | `removeWorkspaceMember`(본인 탈퇴 포함) | 제거한 사람(탈퇴면 본인) | `USER` | D-027, FR-008 |
| `PROJECT_MEMBER_ADDED` | `addProjectMember`, `addProjectMembersFromTeam`(추가된 사람마다 1건) | 추가한 MANAGER | `USER` | D-027 |
| `PROJECT_MEMBER_ROLE_CHANGED` | `updateProjectMember` | 바꾼 MANAGER | `USER` | D-027 |
| `PROJECT_MEMBER_REMOVED` | `removeProjectMember`(본인 탈퇴 포함) | 제거한 사람(탈퇴면 본인) | `USER` | D-027, FR-027 |
| `PROJECT_ARCHIVED` / `PROJECT_RESTORED` | `archiveProject` / `restoreProject` | MANAGER | `PROJECT` | D-027, FR-029 |
| `PROJECT_ATTACHMENT_LIMIT_CHANGED` | `updateAdminProjectAttachmentLimit`(값이 바뀐 때만 — 같은 값의 200·거부는 기록 안 함) — `details.previousMaxFileSizeBytes`·`details.newMaxFileSizeBytes`(숫자, 값이 null 이면 그 키를 뺀다). `workspace_id`·`project_id` 를 채운다 | 시스템 관리자 | `PROJECT` | D-148 |
| `TASK_ARCHIVED` / `TASK_RESTORED` | `archiveTask` / `restoreTask`(요청한 Task 1건 — 함께 보관·복원된 하위 Task 는 활동 이력 `PARENT_*` 로 남는다) | MANAGER·MEMBER | `TASK` | D-027a, FR-048·049 |
| `CUSTOM_FIELD_ARCHIVED` | `archiveCustomField` | MANAGER | `CUSTOM_FIELD` | D-027, FR-166 |
| `ATTACHMENT_DELETED` | `deleteAttachment` | 업로더 또는 MANAGER | `ATTACHMENT` | D-027, FR-228 |
| `COMMENT_DELETED` | `deleteComment`(이미 삭제된 댓글의 멱등 204 는 기록 안 함) — `details` 에 `taskId`, **본문 없음** | 작성자 또는 MANAGER | `COMMENT` | D-046, D-051 |
| `WIKI_PAGE_TRASHED` | `trashWikiPage`(묶음의 뿌리 1건 — `details.pageCount` = 묶음의 페이지 수), **제목·본문 없음** | 그 페이지를 만든 사람 또는 ADMIN·OWNER | `WIKI_PAGE`(묶음의 뿌리) | D-123, FR-365 |
| `WIKI_PAGE_RESTORED` | `restoreWikiPage` — `details.pageCount`·`details.toRoot` — 뿌리 행에 원래 부모(`parent_id`)가 남아 있는데 그 부모가 살아 있지 않아 루트로 갔으면 true. 원래 루트 페이지였거나, 다른 묶음의 영구 삭제가 이 묶음을 이미 루트로 뗀(`parent_id = NULL` — 영구 삭제 ②) 경우는 루트로 돌아가도 **false** 다("루트로 대신 갔는가" 가 아니라 "원래 부모를 잃어 루트로 갔는가" — W5 리뷰 R4), **제목·본문 없음** | 그 묶음을 보낸 사람 또는 ADMIN·OWNER | `WIKI_PAGE`(묶음의 뿌리) | D-123, FR-365 |
| `WIKI_PAGE_PURGED` | `purgeWikiPage` — `details.pageCount`·`details.detachedBundles`(부모가 지워져 루트로 뗀 다른 휴지통 묶음 수 — 영구 삭제 ②, W5 리뷰 R5), **제목·본문 없음**(행이 사라진 뒤에도 남는 유일한 기록) | ADMIN·OWNER | `WIKI_PAGE`(지운 묶음의 뿌리 ID) | D-123, FR-365 |
| `WIKI_FILE_DELETED` | `deleteWikiFile` — `details.pageId`(그 파일의 페이지), **파일명 없음**. 영구 삭제의 파일 정리(영구 삭제 ①)는 따로 남기지 않는다 — 호출자의 `WIKI_PAGE_PURGED` 가 기록한다 | 올린 사람 또는 ADMIN·OWNER | `WIKI_FILE`(지운 위키 파일 ID) | D-125, FR-365 |

`target_type` 이 — 이면 `target_type`·`target_id` 모두 NULL(CHECK `ck_audit_logs__target_pair`). 25개 코드 — P1-T02 초안 15개에 D-027a 의 `PASSWORD_CHANGED`·`TASK_ARCHIVED`·`TASK_RESTORED`, D-051 의 `COMMENT_DELETED`, D-053 의 `WORKSPACE_MEMBER_ADD_REJECTED`, 위키 카드 W5(D-123·FR-365)의 `WIKI_PAGE_TRASHED`·`WIKI_PAGE_RESTORED`·`WIKI_PAGE_PURGED`, 위키 카드 W7(D-125)의 `WIKI_FILE_DELETED`, 첨부 한도 카드(D-148)의 `PROJECT_ATTACHMENT_LIMIT_CHANGED` 를 더했다(형식 CHECK 만 있으므로 마이그레이션 변경 없음). 백엔드 `AuditEventType` 은 이 표와 같아야 한다(`TextAndEmailTest` 가 개수·이름을 검사).

### 2.6 `workspaces`

- **목적**: 개인(`PERSONAL`)·팀(`TEAM`) 워크스페이스. 사용자는 여러 워크스페이스에 속할 수 있다(§6.1).
- **소유 모듈**: `workspace` · **마이그레이션**: V2(+ V12 첨부 한도 — D-148) · **version**: 있음 (D-009)

| 컬럼 | 타입 | NULL | 기본값 | 설명 |
|---|---|---|---|---|
| `id` | `UUID` | NOT NULL | — | PK. UUIDv7 — 애플리케이션 생성(D-006). DB 기본값 없음 |
| `type` | `VARCHAR(10)` `COLLATE utf8mb4_nopad_bin` | NOT NULL | — | `PERSONAL`/`TEAM` — 생성 후 불변 |
| `name` | `VARCHAR(100)` | NOT NULL | — | 이름(≤100자) |
| `description` | `VARCHAR(1000)` | NULL | NULL | 설명(≤1,000자) |
| `attachment_max_file_size_bytes` | `BIGINT` | NULL | NULL | 첨부 파일 하나의 상한 설정(바이트, V12 — D-148). NULL = 서버 값. Task·댓글 첨부와 위키 파일에 적용, 유효 값 `min(서버 값, 이 값)` |
| `attachment_quota_bytes` | `BIGINT` | NULL | NULL | 워크스페이스 첨부 용량 설정(바이트, V12 — D-148). NULL = 서버 값. 유효 값 `min(서버 값, 이 값)` |
| `created_by` | `UUID` | NOT NULL | — | 생성자. PERSONAL 이면 곧 소유자 |
| `personal_owner_id` | `UUID`<br>생성 `if(type = 'PERSONAL',created_by,NULL)` STORED | NULL | (생성) | **생성 컬럼(STORED)**: PERSONAL 이면 `created_by`, 아니면 NULL — '사용자당 PERSONAL 최대 1개' 부분 유니크용. API 비노출 |
| `archived_at` | `DATETIME(6)` | NULL | NULL | **미사용(P2 예약 — D-018a)**. PERSONAL 은 보관 불가(CHECK) |
| `version` | `BIGINT` | NOT NULL | `0` | 낙관적 잠금(D-009): `UPDATE … SET version = version + 1 WHERE id = ? AND version = ?` |
| `created_at` | `DATETIME(6)` | NOT NULL | — | 생성 시각(UTC, 앱 `Clock`) — DB 기본값 없음(§1.6) |
| `updated_at` | `DATETIME(6)` | NOT NULL | — | 마지막 수정 시각(UTC, 앱 `Clock`) |

- **PK**: `(id)`
- **FK**

| 이름 | 컬럼 → 참조 | ON DELETE / ON UPDATE | 이유 |
|---|---|---|---|
| `fk_workspaces__users` | `(created_by)` → `users(id)` | RESTRICT / RESTRICT | 사용자는 MVP 에서 물리 삭제하지 않는다 — RESTRICT 는 실수로 인한 삭제를 막는 안전망 |

- **UNIQUE**

| 이름 | 컬럼 | 목적 |
|---|---|---|
| `uq_workspaces__id_type` | `(id, type)` | `workspace_members (workspace_id, workspace_type)` 복합 FK 의 참조 키 |
| `uq_workspaces__personal_owner_id` | `(personal_owner_id)` | 사용자당 PERSONAL 워크스페이스 최대 1개(부분 유니크 — NULL 은 중복 허용) |

- **CHECK**

| 이름 | 식 (서버가 정규화한 형태) | 의미 |
|---|---|---|
| `ck_workspaces__attachment_max_file_size_bytes` | `attachment_max_file_size_bytes is null or attachment_max_file_size_bytes >= 1048576 and attachment_max_file_size_bytes MOD 1048576 = 0` | NULL 또는 1 MiB 이상·1 MiB 의 배수(계약 `AttachmentLimitBytes`, D-148 — 서버 값·1 TiB 상한은 앱). 테스트 INV-49 |
| `ck_workspaces__attachment_quota_bytes` | `attachment_quota_bytes is null or attachment_quota_bytes >= 1048576 and attachment_quota_bytes MOD 1048576 = 0` | 〃(D-148). 테스트 INV-49 |
| `ck_workspaces__name_not_blank` | `char_length(trim(name)) > 0` | 공백만 있는 값 금지(앱은 유니코드 공백까지 검증) |
| `ck_workspaces__personal_not_archived` | `type = 'TEAM' or archived_at is null` | PERSONAL 은 보관 불가(D-013 '삭제 불가'의 연장). 실측 4025 |
| `ck_workspaces__type` | `type in ('PERSONAL','TEAM')` | 허용 코드 목록 — 컬럼이 `utf8mb4_nopad_bin` 이라 소문자·끝 공백 위장도 거부(테스트 INV-32·nopad) · 목록 = 계약 `WorkspaceType`(`ContractEnumAlignmentTest`) |

- **인덱스**

| 이름 | 컬럼 | 위한 조회 |
|---|---|---|
| `ix_workspaces__created_by` | `(created_by)` | FK 자식 인덱스 |

- **비고**
  - '사용자당 PERSONAL 정확히 1개' 중 **최대 1개**는 DB(부분 유니크), **최소 1개**는 가입 트랜잭션(앱)이 보장한다. PERSONAL 은 삭제·보관 불가(D-013, CHECK).
  - `type` 은 생성 후 바꾸지 않는다. 구성원이 있으면 `fk_workspace_members__workspaces` 가 변경을 막는다(ON UPDATE RESTRICT, 실측 1451).
  - 워크스페이스 보관은 **P2(D-018a)** — `archived_at` 은 **미사용(예약) 컬럼**이고, 지금 유효한 것은 'PERSONAL 은 보관 불가' CHECK 뿐이다.
  - 첨부 한도 두 컬럼(V12, D-148)은 OWNER·ADMIN 이 `updateWorkspace` 로 바꾼다(`version` + 1). 서버 값보다 큰 값·그 워크스페이스의 가장 큰 프로젝트
    파일 상한(`projects.attachment_max_file_size_bytes`, 보관 포함)보다 낮은 파일 상한은 앱이 422 로 거부한다 — 판정은 이 행 `FOR UPDATE` 아래에서
    하고, 프로젝트 값 쓰기는 이 행 `LOCK IN SHARE MODE` 를 먼저 잡는다. 업로드는 저장값을 서버 값으로 다시 깎는다(서버 값이 나중에 낮아질 수 있다).

### 2.7 `workspace_members`

- **목적**: 워크스페이스 구성원과 역할(`OWNER`/`ADMIN`/`MEMBER`, D-013).
- **소유 모듈**: `workspace` · **마이그레이션**: V2 · **version**: 있음 (D-041 P-04 — 역할 변경 요청에 `version` 필수)

| 컬럼 | 타입 | NULL | 기본값 | 설명 |
|---|---|---|---|---|
| `workspace_id` | `UUID` | NOT NULL | — | 워크스페이스 |
| `user_id` | `UUID` | NOT NULL | — | 구성원 |
| `workspace_type` | `VARCHAR(10)` `COLLATE utf8mb4_nopad_bin` | NOT NULL | — | 워크스페이스 `type` 사본 — 복합 FK 로 실제 값과 일치 강제. PERSONAL 가드용, API 비노출 |
| `role` | `VARCHAR(10)` `COLLATE utf8mb4_nopad_bin` | NOT NULL | — | `OWNER`/`ADMIN`/`MEMBER`(D-013) |
| `personal_workspace_id` | `UUID`<br>생성 `if(workspace_type = 'PERSONAL',workspace_id,NULL)` STORED | NULL | (생성) | **생성 컬럼(STORED)**: PERSONAL 이면 `workspace_id`, 아니면 NULL — PERSONAL 워크스페이스 구성원 최대 1명. API 비노출 |
| `version` | `BIGINT` | NOT NULL | `0` | 역할 변경용 낙관적 잠금(D-041 P-04) |
| `joined_at` | `DATETIME(6)` | NOT NULL | — | 구성원 추가(가입) 시각 — API `joinedAt` |
| `updated_at` | `DATETIME(6)` | NOT NULL | — | 마지막 수정 시각(UTC, 앱 `Clock`) |

- **PK**: `(workspace_id, user_id)` — D-019 복합 키. `project_members`·`team_members`·`projects(owner)` 의 참조 대상
- **FK**

| 이름 | 컬럼 → 참조 | ON DELETE / ON UPDATE | 이유 |
|---|---|---|---|
| `fk_workspace_members__users` | `(user_id)` → `users(id)` | RESTRICT / RESTRICT | 사용자는 MVP 에서 물리 삭제하지 않는다 — RESTRICT 는 실수로 인한 삭제를 막는 안전망 |
| `fk_workspace_members__workspaces` | `(workspace_id, workspace_type)` → `workspaces(id, type)` | RESTRICT / RESTRICT | `workspace_type` 사본이 실제 type 과 같음을 강제하고, 구성원이 있는 워크스페이스의 type 변경을 막는다(ON UPDATE RESTRICT, 실측 1451) |

- **UNIQUE**

| 이름 | 컬럼 | 목적 |
|---|---|---|
| `uq_workspace_members__personal_workspace_id` | `(personal_workspace_id)` | PERSONAL 워크스페이스 구성원 최대 1명(부분 유니크) |

- **CHECK**

| 이름 | 식 (서버가 정규화한 형태) | 의미 |
|---|---|---|
| `ck_workspace_members__personal_owner_only` | `workspace_type = 'TEAM' or role = 'OWNER'` | PERSONAL 워크스페이스 구성원은 OWNER 만(실측 4025) |
| `ck_workspace_members__role` | `role in ('OWNER','ADMIN','MEMBER')` | 허용 코드 목록 — 컬럼이 `utf8mb4_nopad_bin` 이라 소문자·끝 공백 위장도 거부(테스트 INV-32·nopad) · 목록 = 계약 `WorkspaceRole`(`ContractEnumAlignmentTest`) |
| `ck_workspace_members__workspace_type` | `workspace_type in ('PERSONAL','TEAM')` | 허용 코드 목록 — 컬럼이 `utf8mb4_nopad_bin` 이라 소문자·끝 공백 위장도 거부(테스트 INV-32·nopad) · 목록 = 계약 `WorkspaceType`(`ContractEnumAlignmentTest`) |

- **인덱스**

| 이름 | 컬럼 | 위한 조회 |
|---|---|---|
| `ix_workspace_members__user_id` | `(user_id)` | 내 워크스페이스 목록(`user_id = ?`), 접근 가능한 프로젝트 계산(OWNER/ADMIN 암묵 권한, D-013) |
| `ix_workspace_members__workspace_id_workspace_type` | `(workspace_id, workspace_type)` | FK(→workspaces) 자식 인덱스 |

- **비고**
  - **PERSONAL 가드(D-041 P-05)**: `workspace_type` 사본(복합 FK 로 실제 type 과 일치) + 생성 컬럼 `personal_workspace_id` 의 UNIQUE + CHECK 로 'PERSONAL 워크스페이스에는 OWNER 1명만'을 DB 가 강제한다. 개인 Todo 의 사생활 보호가 이 한 곳에 걸려 있고, 프로젝트 구성원·담당자·참여자는 모두 이 테이블을 거쳐 FK 로 연결되므로 이 가드가 개인 공간 전체를 지킨다(실측: 2번째 구성원 1062, 위장 타입 1452, 비OWNER 4025).
  - TEAM 의 'OWNER 최소 1명'(D-013)은 앱이 워크스페이스 행을 잠근 뒤 검사한다(개수 제약은 DB 로 표현 불가).
  - 구성원 제거 절차와 FK 차단 지점은 `erd-v1.md` §6.3.

### 2.8 `teams`

- **목적**: 워크스페이스 안의 조직·그룹핑 단위. 권한을 주지 않는다(D-013).
- **소유 모듈**: `team` · **마이그레이션**: V2 · **version**: 있음 (D-041 P-04 — 팀 수정 요청에 `version` 필수)

| 컬럼 | 타입 | NULL | 기본값 | 설명 |
|---|---|---|---|---|
| `id` | `UUID` | NOT NULL | — | PK. UUIDv7 — 애플리케이션 생성(D-006). DB 기본값 없음 |
| `workspace_id` | `UUID` | NOT NULL | — | 소속 워크스페이스(불변) |
| `name` | `VARCHAR(100)` | NOT NULL | — | 팀 이름(≤100자) |
| `description` | `VARCHAR(1000)` | NULL | NULL | 설명(≤1,000자) |
| `created_by` | `UUID` | NOT NULL | — | 생성자 |
| `archived_at` | `DATETIME(6)` | NULL | NULL | **미사용(P2 예약 — D-044: MVP 팀 보관·삭제 없음)** |
| `version` | `BIGINT` | NOT NULL | `0` | 낙관적 잠금(D-009): `UPDATE … SET version = version + 1 WHERE id = ? AND version = ?` |
| `created_at` | `DATETIME(6)` | NOT NULL | — | 생성 시각(UTC, 앱 `Clock`) — DB 기본값 없음(§1.6) |
| `updated_at` | `DATETIME(6)` | NOT NULL | — | 마지막 수정 시각(UTC, 앱 `Clock`) |

- **PK**: `(id)`
- **FK**

| 이름 | 컬럼 → 참조 | ON DELETE / ON UPDATE | 이유 |
|---|---|---|---|
| `fk_teams__users` | `(created_by)` → `users(id)` | RESTRICT / RESTRICT | 사용자는 MVP 에서 물리 삭제하지 않는다 — RESTRICT 는 실수로 인한 삭제를 막는 안전망 |
| `fk_teams__workspaces` | `(workspace_id)` → `workspaces(id)` | RESTRICT / RESTRICT | 워크스페이스는 삭제하지 않는다(워크스페이스 보관도 범위 밖 — P2, D-018a) |

- **UNIQUE**

| 이름 | 컬럼 | 목적 |
|---|---|---|
| `uq_teams__workspace_id_id` | `(workspace_id, id)` | `projects`·`team_members` 의 `(workspace_id, team_id)` 복합 FK 참조 키 + FK(workspace_id) 자식 + 워크스페이스별 팀 목록 |

- **CHECK**

| 이름 | 식 (서버가 정규화한 형태) | 의미 |
|---|---|---|
| `ck_teams__name_not_blank` | `char_length(trim(name)) > 0` | 공백만 있는 값 금지(앱은 유니코드 공백까지 검증) |

- **인덱스**

| 이름 | 컬럼 | 위한 조회 |
|---|---|---|
| `ix_teams__created_by` | `(created_by)` | FK 자식 인덱스 |

- **비고**
  - MVP 에서 팀은 **삭제·보관하지 않는다**(D-044 — 이름 변경·구성원 관리만). `archived_at` 은 **미사용(P2 예약) 컬럼**이다. 팀을 참조하는 프로젝트가 있으므로 물리 삭제는 RESTRICT 로 막힌다.
  - PERSONAL 워크스페이스에는 팀을 만들지 않는다(앱 검사 — DB 미강제).

### 2.9 `team_members`

- **목적**: 팀 구성원. 팀 구성원은 같은 워크스페이스의 구성원이어야 한다.
- **소유 모듈**: `team` · **마이그레이션**: V2 · **version**: 없음 (수정할 속성 없음)

| 컬럼 | 타입 | NULL | 기본값 | 설명 |
|---|---|---|---|---|
| `team_id` | `UUID` | NOT NULL | — | 팀 |
| `user_id` | `UUID` | NOT NULL | — | 구성원 |
| `workspace_id` | `UUID` | NOT NULL | — | 팀의 워크스페이스 — 복합 FK 용 사본(불변) |
| `joined_at` | `DATETIME(6)` | NOT NULL | — | 팀 합류 시각 — API `joinedAt` |

- **PK**: `(team_id, user_id)` — 팀 중복 가입 방지 + 팀 구성원 목록
- **FK**

| 이름 | 컬럼 → 참조 | ON DELETE / ON UPDATE | 이유 |
|---|---|---|---|
| `fk_team_members__teams` | `(workspace_id, team_id)` → `teams(workspace_id, id)` | RESTRICT / RESTRICT | 팀과 구성원 행이 같은 워크스페이스(실측: 다른 워크스페이스 팀 1452) |
| `fk_team_members__workspace_members` | `(workspace_id, user_id)` → `workspace_members(workspace_id, user_id)` | RESTRICT / RESTRICT | 팀 구성원은 그 워크스페이스 구성원 — 워크스페이스 구성원 제거 전에 이 행을 지워야 한다 |

- **인덱스**

| 이름 | 컬럼 | 위한 조회 |
|---|---|---|
| `ix_team_members__workspace_id_team_id` | `(workspace_id, team_id)` | FK(→teams) 자식 인덱스 |
| `ix_team_members__workspace_id_user_id` | `(workspace_id, user_id)` | FK(→workspace_members) 자식 + 워크스페이스 구성원 제거 시 그 사람의 팀 소속 조회 |

- **비고**
  - 팀 구성원 일괄 프로젝트 추가(D-013 편의 기능)는 이 테이블을 읽어 `project_members` 에 넣는 앱 기능이다.
  - 워크스페이스 구성원 제거 전에 이 행을 지워야 한다(`fk_team_members__workspace_members`, RESTRICT).

### 2.10 `projects`

- **목적**: 프로젝트: 소속 워크스페이스, 선택적 팀, 이름, 설명, 상태, 시작일, 마감일, 소유자(§6.1).
- **소유 모듈**: `project` · **마이그레이션**: V3(+ V12 첨부 파일 상한 — D-148) · **version**: 있음 (D-009)

| 컬럼 | 타입 | NULL | 기본값 | 설명 |
|---|---|---|---|---|
| `id` | `UUID` | NOT NULL | — | PK. UUIDv7 — 애플리케이션 생성(D-006). DB 기본값 없음 |
| `workspace_id` | `UUID` | NOT NULL | — | 소속 워크스페이스(불변) |
| `team_id` | `UUID` | NULL | NULL | 선택적 팀(같은 워크스페이스) |
| `name` | `VARCHAR(100)` | NOT NULL | — | 프로젝트명(≤100자) |
| `description` | `TEXT` | NULL | NULL | 설명(≤5,000자, 일반 텍스트) |
| `status` | `VARCHAR(20)` `COLLATE utf8mb4_nopad_bin` | NOT NULL | `'ACTIVE'` | 프로젝트 상태(D-040) `PLANNED`/`ACTIVE`/`ON_HOLD`/`COMPLETED`/`CANCELLED`, 기본 `ACTIVE` |
| `start_date` | `DATE` | NULL | NULL | 시작일 |
| `due_date` | `DATE` | NULL | NULL | 마감일 |
| `owner_id` | `UUID` | NOT NULL | — | 소유자 — 같은 워크스페이스 구성원(복합 FK). MANAGER 여부는 앱 |
| `archived_at` | `DATETIME(6)` | NULL | NULL | 보관 시각(D-018) — 읽기 전용·기본 목록·대시보드 제외 |
| `attachment_max_file_size_bytes` | `BIGINT` | NULL | NULL | Task·댓글 첨부의 파일 하나 상한 설정(바이트, V12 — D-148). NULL = 워크스페이스 값. 시스템 관리자만 `updateAdminProjectAttachmentLimit` 로 바꾼다(감사 `PROJECT_ATTACHMENT_LIMIT_CHANGED`). 위키 파일에는 적용하지 않는다. API 의 `Project` 에는 없다 |
| `version` | `BIGINT` | NOT NULL | `0` | 낙관적 잠금(D-009): `UPDATE … SET version = version + 1 WHERE id = ? AND version = ?` |
| `created_at` | `DATETIME(6)` | NOT NULL | — | 생성 시각(UTC, 앱 `Clock`) — DB 기본값 없음(§1.6) |
| `updated_at` | `DATETIME(6)` | NOT NULL | — | 마지막 수정 시각(UTC, 앱 `Clock`) |

- **PK**: `(id)`
- **FK**

| 이름 | 컬럼 → 참조 | ON DELETE / ON UPDATE | 이유 |
|---|---|---|---|
| `fk_projects__teams` | `(workspace_id, team_id)` → `teams(workspace_id, id)` | RESTRICT / RESTRICT | 다른 워크스페이스의 팀 지정 불가(실측 1452). `team_id` 가 NULL 이면 검사 생략(MATCH SIMPLE) |
| `fk_projects__workspaces` | `(workspace_id)` → `workspaces(id)` | RESTRICT / RESTRICT | 워크스페이스는 삭제하지 않는다 |
| `fk_projects__workspace_members` | `(workspace_id, owner_id)` → `workspace_members(workspace_id, user_id)` | RESTRICT / RESTRICT | 소유자는 같은 워크스페이스 구성원 — 구성원 제거 전에 소유권 이전 필요(실측 1451) |

- **UNIQUE**

| 이름 | 컬럼 | 목적 |
|---|---|---|
| `uq_projects__workspace_id_id` | `(workspace_id, id)` | `project_members (workspace_id, project_id)` 복합 FK 참조 키 + FK(workspace_id) 자식 + 워크스페이스별 프로젝트 목록 |

- **CHECK**

| 이름 | 식 (서버가 정규화한 형태) | 의미 |
|---|---|---|
| `ck_projects__attachment_max_file_size_bytes` | `attachment_max_file_size_bytes is null or attachment_max_file_size_bytes >= 1048576 and attachment_max_file_size_bytes MOD 1048576 = 0` | NULL 또는 1 MiB 이상·1 MiB 의 배수(D-148 — 워크스페이스 파일 상한 이하는 앱). 테스트 INV-49 |
| `ck_projects__description_length` | `description is null or char_length(description) <= 5000` | 길이 상한(문자 수, 이모지 포함 1글자 = 1) |
| `ck_projects__name_not_blank` | `char_length(trim(name)) > 0` | 공백만 있는 값 금지(앱은 유니코드 공백까지 검증) |
| `ck_projects__schedule` | `start_date is null or due_date is null or start_date <= due_date` | 시작일 ≤ 마감일(D-022) |
| `ck_projects__status` | `status in ('PLANNED','ACTIVE','ON_HOLD','COMPLETED','CANCELLED')` | 허용 코드 목록 — 컬럼이 `utf8mb4_nopad_bin` 이라 소문자·끝 공백 위장도 거부(테스트 INV-32·nopad) · 목록 = 계약 `ProjectStatus`(`ContractEnumAlignmentTest`) |

- **인덱스**

| 이름 | 컬럼 | 위한 조회 |
|---|---|---|
| `ix_projects__workspace_id_owner_id` | `(workspace_id, owner_id)` | FK(→workspace_members) 자식 + 구성원 제거 시 소유 프로젝트 조회(소유권 이전 대상) |
| `ix_projects__workspace_id_team_id` | `(workspace_id, team_id)` | FK(→teams) 자식 + 팀별 프로젝트 |

- **비고**
  - `status` 값 집합은 **D-040 으로 확정**: `PLANNED`/`ACTIVE`/`ON_HOLD`/`COMPLETED`/`CANCELLED`, 기본 `ACTIVE` — 계약 `ProjectStatus` 와 같은 목록이다(`ContractEnumAlignmentTest`). 보관(`archived_at`)과는 별개다.
  - 소유자는 **같은 워크스페이스 구성원**까지만 DB 가 강제한다. '소유자는 프로젝트 MANAGER' 는 앱 검사: 프로젝트↔멤버십 상호 참조 FK 는 MariaDB 에 지연(deferred) 제약이 없어 첫 행을 넣을 수 없다.
  - 의존성 변경(D-022)은 이 행을 `SELECT … FOR UPDATE` 로 잠근 뒤 수행한다(동시 순환 생성 방지).
  - 물리 삭제하지 않는다(보관 — D-018). 보관된 프로젝트는 읽기 전용·기본 목록·대시보드 제외(앱).

### 2.11 `project_members`

- **목적**: 프로젝트 구성원과 역할(`MANAGER`/`MEMBER`/`VIEWER`, D-013). 유효 권한 계산의 기준.
- **소유 모듈**: `project` · **마이그레이션**: V3 · **version**: 있음 (D-041 P-04 — 역할 변경 요청에 `version` 필수)

| 컬럼 | 타입 | NULL | 기본값 | 설명 |
|---|---|---|---|---|
| `project_id` | `UUID` | NOT NULL | — | 프로젝트 |
| `user_id` | `UUID` | NOT NULL | — | 구성원 |
| `workspace_id` | `UUID` | NOT NULL | — | 프로젝트의 워크스페이스 — 복합 FK 용 사본(불변) |
| `role` | `VARCHAR(10)` `COLLATE utf8mb4_nopad_bin` | NOT NULL | — | `MANAGER`/`MEMBER`/`VIEWER`(D-013) |
| `version` | `BIGINT` | NOT NULL | `0` | 역할 변경용 낙관적 잠금(D-041 P-04) |
| `joined_at` | `DATETIME(6)` | NOT NULL | — | 구성원 추가 시각 — API `joinedAt` |
| `updated_at` | `DATETIME(6)` | NOT NULL | — | 마지막 수정 시각(UTC, 앱 `Clock`) |

- **PK**: `(project_id, user_id)` — D-019 복합 키. 담당자·참여자·USER 필드 값의 참조 대상
- **FK**

| 이름 | 컬럼 → 참조 | ON DELETE / ON UPDATE | 이유 |
|---|---|---|---|
| `fk_project_members__projects` | `(workspace_id, project_id)` → `projects(workspace_id, id)` | RESTRICT / RESTRICT | `workspace_id` 사본이 프로젝트의 워크스페이스와 같음을 강제 |
| `fk_project_members__workspace_members` | `(workspace_id, user_id)` → `workspace_members(workspace_id, user_id)` | RESTRICT / RESTRICT | 프로젝트 구성원은 그 워크스페이스 구성원(D-019) — PERSONAL 가드와 함께 개인 프로젝트에 남이 들어오지 못하게 한다(실측 1452) |

- **CHECK**

| 이름 | 식 (서버가 정규화한 형태) | 의미 |
|---|---|---|
| `ck_project_members__role` | `role in ('MANAGER','MEMBER','VIEWER')` | 허용 코드 목록 — 컬럼이 `utf8mb4_nopad_bin` 이라 소문자·끝 공백 위장도 거부(테스트 INV-32·nopad) · 목록 = 계약 `ProjectRole`(`ContractEnumAlignmentTest`) |

- **인덱스**

| 이름 | 컬럼 | 위한 조회 |
|---|---|---|
| `ix_project_members__user_id` | `(user_id)` | 내 프로젝트·접근 가능한 프로젝트 집합(대시보드·내 업무의 권한 범위, D-013) |
| `ix_project_members__workspace_id_project_id` | `(workspace_id, project_id)` | FK(→projects) 자식 인덱스 |
| `ix_project_members__workspace_id_user_id` | `(workspace_id, user_id)` | FK(→workspace_members) 자식 + 워크스페이스 구성원 제거 시 그 사람의 프로젝트 멤버십 일괄 조회(D-019a) |

- **비고**
  - 워크스페이스 `OWNER`/`ADMIN` 의 암묵적 MANAGER 권한은 행으로 만들지 않는다(D-013) — 담당자·참여자로 지정하려면 실제 구성원 행이 있어야 한다(FK).
  - 명시적 MANAGER 최소 1명(D-019a)은 앱이 검사한다.
  - 구성원 제거 절차와 FK 차단 지점은 `erd-v1.md` §6.3.

### 2.12 `project_settings`

- **목적**: 프로젝트별 설정(1:1). MVP 는 `enforce_transitions` 하나(D-015).
- **소유 모듈**: `project` · **마이그레이션**: V3 · **version**: 있음 (D-041 P-04 — 전환 규칙 교체 요청에 `version` 필수)

| 컬럼 | 타입 | NULL | 기본값 | 설명 |
|---|---|---|---|---|
| `project_id` | `UUID` | NOT NULL | — | PK 겸 FK — 프로젝트와 1:1 |
| `enforce_transitions` | `BOOLEAN` | NOT NULL | `0` | true 면 `workflow_transitions` 에 있는 전환만 허용(D-015, 기본 false) |
| `version` | `BIGINT` | NOT NULL | `0` | 낙관적 잠금(D-009): `UPDATE … SET version = version + 1 WHERE id = ? AND version = ?` |
| `created_at` | `DATETIME(6)` | NOT NULL | — | 생성 시각(UTC, 앱 `Clock`) — DB 기본값 없음(§1.6) |
| `updated_at` | `DATETIME(6)` | NOT NULL | — | 마지막 수정 시각(UTC, 앱 `Clock`) |

- **PK**: `(project_id)` — 프로젝트와 1:1
- **FK**

| 이름 | 컬럼 → 참조 | ON DELETE / ON UPDATE | 이유 |
|---|---|---|---|
| `fk_project_settings__projects` | `(project_id)` → `projects(id)` | RESTRICT / RESTRICT | 프로젝트는 삭제하지 않는다 |

- **CHECK**

| 이름 | 식 (서버가 정규화한 형태) | 의미 |
|---|---|---|
| `ck_project_settings__enforce_transitions_bool` | `enforce_transitions in (0,1)` | BOOLEAN(TINYINT) 에 0/1 외 값 금지 — 없으면 7 같은 값도 저장된다(실측) |

- **비고**
  - 프로젝트 생성 트랜잭션에서 함께 만든다(앱). 설정이 늘면 컬럼을 추가한다(새 마이그레이션).

### 2.13 `project_views`

- **목적**: 저장된 뷰(최소 설계): 리스트·보드·타임라인 별 필터·정렬·표시 설정. 프로젝트 공용.
- **소유 모듈**: `project` · **마이그레이션**: V3 · **version**: 있음 (D-041 P-04)

| 컬럼 | 타입 | NULL | 기본값 | 설명 |
|---|---|---|---|---|
| `id` | `UUID` | NOT NULL | — | PK. UUIDv7 — 애플리케이션 생성(D-006). DB 기본값 없음 |
| `project_id` | `UUID` | NOT NULL | — | 프로젝트 |
| `name` | `VARCHAR(100)` | NOT NULL | — | 뷰 이름(≤100자) |
| `view_type` | `VARCHAR(10)` `COLLATE utf8mb4_nopad_bin` | NOT NULL | — | `LIST`/`BOARD`/`TIMELINE` |
| `config` | `JSON` | NOT NULL | `'{}'` | 필터·정렬·표시 설정(JSON 객체) — 앱이 `view_type` 별로 검증 |
| `created_by` | `UUID` | NOT NULL | — | 만든 사람(프로젝트를 떠나도 유지 — users 참조) |
| `version` | `BIGINT` | NOT NULL | `0` | 낙관적 잠금(D-009): `UPDATE … SET version = version + 1 WHERE id = ? AND version = ?` |
| `created_at` | `DATETIME(6)` | NOT NULL | — | 생성 시각(UTC, 앱 `Clock`) — DB 기본값 없음(§1.6) |
| `updated_at` | `DATETIME(6)` | NOT NULL | — | 마지막 수정 시각(UTC, 앱 `Clock`) |

- **PK**: `(id)`
- **FK**

| 이름 | 컬럼 → 참조 | ON DELETE / ON UPDATE | 이유 |
|---|---|---|---|
| `fk_project_views__projects` | `(project_id)` → `projects(id)` | RESTRICT / RESTRICT | 프로젝트는 삭제하지 않는다(뷰 자체는 삭제 가능 — 자식 없음) |
| `fk_project_views__users` | `(created_by)` → `users(id)` | RESTRICT / RESTRICT | 사용자는 MVP 에서 물리 삭제하지 않는다 — RESTRICT 는 실수로 인한 삭제를 막는 안전망 |

- **CHECK**

| 이름 | 식 (서버가 정규화한 형태) | 의미 |
|---|---|---|
| `ck_project_views__config_object` | `json_type(config) = 'OBJECT'` | JSON 객체만(배열·문자열 금지 — 실측 4025) |
| `ck_project_views__name_not_blank` | `char_length(trim(name)) > 0` | 공백만 있는 값 금지(앱은 유니코드 공백까지 검증) |
| `ck_project_views__view_type` | `view_type in ('LIST','BOARD','TIMELINE')` | 허용 코드 목록 — 컬럼이 `utf8mb4_nopad_bin` 이라 소문자·끝 공백 위장도 거부(테스트 INV-32·nopad) |
| `config` | `json_valid(config)` | `JSON` 별칭이 자동으로 만든 `json_valid` (이름은 MariaDB 가 컬럼명으로 붙임 — 이름 규칙 예외) |

- **인덱스**

| 이름 | 컬럼 | 위한 조회 |
|---|---|---|
| `ix_project_views__created_by` | `(created_by)` | FK 자식 인덱스 |
| `ix_project_views__project_id_view_type` | `(project_id, view_type)` | 프로젝트(·유형)별 저장된 뷰 목록 + FK 자식 |

- **비고**
  - `config` 구조는 앱이 `view_type` 별 화이트리스트로 검증한다(DB 는 'JSON 객체'까지만). 예: `{"filters": {"statusIds": [...], "assigneeIds": [...], "priorities": [...], "dueBefore": "2026-11-01"}, "sort": ["dueDate,asc"], "columns": [...]}` — 키 이름은 API 쿼리 파라미터(D-011)와 같게 한다.
  - `config` 안의 상태·필드·사용자 ID 는 FK 로 보호되지 않는다 → 뷰를 열 때 앱이 존재·보관·권한을 다시 확인하고 사라진 항목은 무시한다.
  - 개인 전용 뷰·기본 뷰 지정·탭 순서는 범위 밖(필요 시 컬럼 추가).
  - **미사용(예약) 테이블** — 저장된 뷰는 P2(요구사항 FR-033·A-17, D-041 C-05). 테이블은 원본 §6.1 에 따라 미리 두고, API 가 생기면 이 구조로 노출한다.

### 2.14 `workflow_statuses`

- **목적**: 프로젝트별 워크플로 상태(D-015). 표시 이름은 한·영, 완료 판정은 `category` 만 본다.
- **소유 모듈**: `workflow` · **마이그레이션**: V4 · **version**: 있음 (D-009)

| 컬럼 | 타입 | NULL | 기본값 | 설명 |
|---|---|---|---|---|
| `id` | `UUID` | NOT NULL | — | PK. UUIDv7 — 애플리케이션 생성(D-006). DB 기본값 없음 |
| `project_id` | `UUID` | NOT NULL | — | 프로젝트 |
| `category` | `VARCHAR(20)` `COLLATE utf8mb4_nopad_bin` | NOT NULL | — | 안정 코드 `NOT_STARTED`/`IN_PROGRESS`/`DONE`/`CANCELLED` — 완료 판정은 이것만(D-015). 참조 Task 가 있으면 변경 불가 |
| `name_ko` | `VARCHAR(50)` | NOT NULL | — | 한국어 이름(≤50자, 공백 불가 — D-015) |
| `name_en` | `VARCHAR(50)` | NOT NULL | — | 영어 이름(≤50자, 공백 불가 — D-015) |
| `position` | `INT` | NOT NULL | — | 보드 열 순서(0부터, 조밀 정수 — 재정렬 시 앱이 0..n-1 로 다시 매김) |
| `color` | `VARCHAR(7)` `COLLATE utf8mb4_nopad_bin` | NULL | NULL | 선택: `#rrggbb` hex — 계약 패턴 `^#[0-9a-fA-F]{6}$` 와 같다(대소문자 허용) |
| `is_default` | `BOOLEAN` | NOT NULL | `0` | 기본 상태 여부(새 Task 의 상태) |
| `default_marker` | `TINYINT`<br>생성 `if(is_default = 1,1,NULL)` STORED | NULL | (생성) | **생성 컬럼(STORED)**: `is_default = 1` 이면 1, 아니면 NULL — 프로젝트당 기본 최대 1개. API 비노출 |
| `archived_at` | `DATETIME(6)` | NULL | NULL | 보관 시각 |
| `version` | `BIGINT` | NOT NULL | `0` | 낙관적 잠금(D-009): `UPDATE … SET version = version + 1 WHERE id = ? AND version = ?` |
| `created_at` | `DATETIME(6)` | NOT NULL | — | 생성 시각(UTC, 앱 `Clock`) — DB 기본값 없음(§1.6) |
| `updated_at` | `DATETIME(6)` | NOT NULL | — | 마지막 수정 시각(UTC, 앱 `Clock`) |

- **PK**: `(id)`
- **FK**

| 이름 | 컬럼 → 참조 | ON DELETE / ON UPDATE | 이유 |
|---|---|---|---|
| `fk_workflow_statuses__projects` | `(project_id)` → `projects(id)` | RESTRICT / RESTRICT | 프로젝트는 삭제하지 않는다 |

- **UNIQUE**

| 이름 | 컬럼 | 목적 |
|---|---|---|
| `uq_workflow_statuses__project_id_default_marker` | `(project_id, default_marker)` | 프로젝트당 기본 상태 최대 1개(부분 유니크) |
| `uq_workflow_statuses__project_id_id` | `(project_id, id)` | `workflow_transitions` 복합 FK 참조 키 + FK(project_id) 자식 + 프로젝트 상태 목록 |
| `uq_workflow_statuses__project_id_id_category` | `(project_id, id, category)` | `tasks (project_id, status_id, status_category)` 복합 FK 참조 키 |

- **CHECK**

| 이름 | 식 (서버가 정규화한 형태) | 의미 |
|---|---|---|
| `ck_workflow_statuses__category` | `category in ('NOT_STARTED','IN_PROGRESS','DONE','CANCELLED')` | 허용 코드 목록 — 컬럼이 `utf8mb4_nopad_bin` 이라 소문자·끝 공백 위장도 거부(테스트 INV-32·nopad) · 목록 = 계약 `StatusCategory`(`ContractEnumAlignmentTest`) |
| `ck_workflow_statuses__color_format` | `color is null or color regexp '^#[0-9a-fA-F]{6}$'` | `#rrggbb` hex — 계약 패턴과 같다(대소문자 허용, 실측 A03·A04) |
| `ck_workflow_statuses__default_active_open` | `is_default = 0 or archived_at is null and category in ('NOT_STARTED','IN_PROGRESS')` | 기본 상태는 활성 + `NOT_STARTED`/`IN_PROGRESS`(D-015, 실측 4025) |
| `ck_workflow_statuses__is_default_bool` | `is_default in (0,1)` | BOOLEAN(TINYINT) 에 0/1 외 값 금지 — 없으면 7 같은 값도 저장된다(실측) |
| `ck_workflow_statuses__name_en_not_blank` | `char_length(trim(name_en)) > 0` | 공백만 있는 값 금지(앱은 유니코드 공백까지 검증) |
| `ck_workflow_statuses__name_ko_not_blank` | `char_length(trim(name_ko)) > 0` | 공백만 있는 값 금지(앱은 유니코드 공백까지 검증) |
| `ck_workflow_statuses__position_non_negative` | `position >= 0` | 순서 값 ≥ 0 |

- **비고**
  - '프로젝트당 기본 상태 **정확히** 1개'와 '활성 상태 최소 1개'는 앱이 프로젝트 행을 잠근 뒤 보장한다. DB 는 **최대 1개**(부분 유니크)와 '기본은 활성 + NOT_STARTED/IN_PROGRESS'(CHECK)를 강제한다.
  - 기본 상태 교체는 한 트랜잭션에서 **기존 해제 → 새 지정** 순서로 한다(반대 순서는 즉시 1062 — MariaDB 는 유니크를 문장 끝까지 미루지 않는다, 실측).
  - **`category` 는 생성 후 바꾸지 않는다(D-015a·D-041 P-02 확정)**: Task 가 `(project_id, status_id, status_category)` 로 참조하므로 참조 Task 가 있으면 ON UPDATE RESTRICT 로 막힌다(실측 1451). 카테고리를 바꾸려면 새 상태를 만들고 Task 를 옮긴 뒤 기존 상태를 보관한다 — `completed_at` 이 항상 옳게 유지된다.
  - Task 가 남은 상태를 보관하려면 **보관되지 않은 Task 만** 대체 상태로 옮긴다(D-015·D-046): `UPDATE tasks SET status_id = :to, status_category = :toCat, completed_at = CASE … END, version = version + 1 … WHERE project_id = ? AND status_id = :from AND archived_at IS NULL`. 보관된 Task 는 보관된 상태를 그대로 가리키고(FK 는 보관 여부를 모른다), **복원할 때** 그 상태가 보관돼 있으면 프로젝트 기본 상태로 옮긴다(활동 `cause = STATUS_ARCHIVED`). 보관과 지정이 동시에 커밋되는 경쟁은 상태 행 잠금으로 막는다(보관 `FOR UPDATE`, 지정 `FOR SHARE` 후 `archived_at IS NULL` 재검사 — D-048 A-07).
  - 물리 삭제하지 않는다. 기본 시드 4종(D-015)은 프로젝트 생성 시 앱이 만든다(마이그레이션 시드 아님).

### 2.15 `workflow_transitions`

- **목적**: 허용 전환 규칙(D-015). `project_settings.enforce_transitions = true` 일 때만 적용된다.
- **소유 모듈**: `workflow` · **마이그레이션**: V4 · **version**: 없음 (전체 교체로 편집)

| 컬럼 | 타입 | NULL | 기본값 | 설명 |
|---|---|---|---|---|
| `project_id` | `UUID` | NOT NULL | — | 프로젝트 |
| `from_status_id` | `UUID` | NOT NULL | — | 출발 상태(같은 프로젝트) |
| `to_status_id` | `UUID` | NOT NULL | — | 도착 상태(같은 프로젝트) |
| `created_at` | `DATETIME(6)` | NOT NULL | — | 규칙 생성 시각 |

- **PK**: `(project_id, from_status_id, to_status_id)` — 전환 중복 방지 + 프로젝트별 전환 목록 + FK(출발 상태) 자식
- **FK**

| 이름 | 컬럼 → 참조 | ON DELETE / ON UPDATE | 이유 |
|---|---|---|---|
| `fk_workflow_transitions__workflow_statuses__from` | `(project_id, from_status_id)` → `workflow_statuses(project_id, id)` | RESTRICT / RESTRICT | 출발 상태가 같은 프로젝트(D-019, 실측 1452). 상태는 삭제하지 않는다 |
| `fk_workflow_transitions__workflow_statuses__to` | `(project_id, to_status_id)` → `workflow_statuses(project_id, id)` | RESTRICT / RESTRICT | 도착 상태가 같은 프로젝트 |

- **CHECK**

| 이름 | 식 (서버가 정규화한 형태) | 의미 |
|---|---|---|
| `ck_workflow_transitions__not_self` | `from_status_id <> to_status_id` | 자기 자신 참조 금지 |

- **인덱스**

| 이름 | 컬럼 | 위한 조회 |
|---|---|---|
| `ix_workflow_transitions__project_id_to_status_id` | `(project_id, to_status_id)` | FK(도착 상태) 자식 인덱스 |

- **비고**
  - 규칙 편집은 프로젝트 단위 전체 교체(삭제 후 삽입, 한 트랜잭션). 보관된 상태로의 전환 허용 여부는 앱이 판단한다.
  - API 가 개별 전환에 ID 가 필요하면 `(fromStatusId, toStatusId)` 쌍을 식별자로 쓴다(대리 키 없음).

### 2.16 `tasks`

- **목적**: Task — 개인 Todo·팀 Task 의 단일 정식 모델(D-014). 리스트·칸반·타임라인이 모두 이 테이블을 본다.
- **소유 모듈**: `task` · **마이그레이션**: V5 · V11(WBS — 깊이 장치 삭제·`wbs_position`, §2.16.1) · **version**: 있음 (D-009)

| 컬럼 | 타입 | NULL | 기본값 | 설명 |
|---|---|---|---|---|
| `id` | `UUID` | NOT NULL | — | PK. UUIDv7 — 애플리케이션 생성(D-006). DB 기본값 없음 |
| `project_id` | `UUID` | NOT NULL | — | 소속 프로젝트(불변 — 프로젝트 간 이동 미지원) |
| `parent_task_id` | `UUID` | NULL | NULL | 부모 Task(같은 프로젝트 — 복합 FK). 깊이·순환은 V11 부터 앱 불변식(D-128·D-133 — 5단계, 카드 WBS-04 부터) |
| `status_id` | `UUID` | NOT NULL | — | 현재 상태(같은 프로젝트) |
| `status_category` | `VARCHAR(20)` `COLLATE utf8mb4_nopad_bin` | NOT NULL | — | 상태 `category` 사본 — 복합 FK 로 일치 강제(D-015 보강). 읽기 전용으로 노출 가능(`statusCategory`) |
| `title` | `VARCHAR(200)` | NOT NULL | — | 제목(≤200자) |
| `description` | `MEDIUMTEXT` | NULL | NULL | 설명(≤20,000자 — 계약 `maxLength: 20000`, 일반 텍스트). `TEXT` 는 4바이트 문자 16,383자까지라 `MEDIUMTEXT`(실측 E15) |
| `assignee_id` | `UUID` | NULL | NULL | 주 담당자 1명(D-020) — 프로젝트 구성원(복합 FK). VIEWER 금지는 앱(422 `ASSIGNEE_NOT_ALLOWED`) |
| `priority` | `VARCHAR(10)` `COLLATE utf8mb4_nopad_bin` | NOT NULL | `'NONE'` | `NONE`/`LOW`/`MEDIUM`/`HIGH`/`URGENT`(D-016). 정렬은 앱의 랭크 식 |
| `start_date` | `DATE` | NULL | NULL | 시작일 |
| `due_date` | `DATE` | NULL | NULL | 마감일(지연·마감 임박 판정 대상) |
| `position` | `BIGINT` | NOT NULL | — | 칸반 열(같은 `status_id`) 안 순서 — 간격 기반 정수(§4). **API 미노출·서버만 채움(D-041 C-02)** |
| `wbs_position` | `BIGINT` | NOT NULL | — | 형제(같은 `project_id`·`parent_task_id`, 보관 포함) 사이 순서 — 간격 65,536, 순서는 (`wbs_position`, `id`)(같은 값 허용). 생성·부모 변경 = 형제 맨 뒤(최댓값 + 65,536, 없으면 65,536). **API 미노출·서버만 채움**(V11, D-130) |
| `completed_at` | `DATETIME(6)` | NULL | NULL | DONE 진입 시각, 나가면 NULL(D-015) — CHECK 로 `status_category` 와 일치 강제 |
| `archived_at` | `DATETIME(6)` | NULL | NULL | 보관 시각(D-018). NULL = 활성 |
| `archived_by` | `UUID` | NULL | NULL | 보관한 사용자(`archived_at` 과 짝) |
| `archived_via_parent` | `BOOLEAN` | NOT NULL | `0` | 부모 보관에 딸려 보관됐는지(D-018) — 부모 복원 시 함께 복원할 대상 |
| `created_by` | `UUID` | NOT NULL | — | 작성자(프로젝트를 떠나도 유지 — users 참조) |
| `version` | `BIGINT` | NOT NULL | `0` | 낙관적 잠금(D-009): `UPDATE … SET version = version + 1 WHERE id = ? AND version = ?` |
| `created_at` | `DATETIME(6)` | NOT NULL | — | 생성 시각(UTC, 앱 `Clock`) — DB 기본값 없음(§1.6) |
| `updated_at` | `DATETIME(6)` | NOT NULL | — | 마지막 수정 시각(UTC, 앱 `Clock`) |

- **PK**: `(id)`
- **FK**

| 이름 | 컬럼 → 참조 | ON DELETE / ON UPDATE | 이유 |
|---|---|---|---|
| `fk_tasks__projects` | `(project_id)` → `projects(id)` | RESTRICT / RESTRICT | Task 는 물리 삭제하지 않는다(보관 — D-018) |
| `fk_tasks__project_members` | `(project_id, assignee_id)` → `project_members(project_id, user_id)` | RESTRICT / RESTRICT | 담당자는 그 프로젝트 구성원(D-019·D-020, 실측 1452). 복합 FK 라 SET NULL 불가(부록 E02) → 구성원 제거 전 앱이 배정 해제(D-019a) |
| `fk_tasks__tasks__parent` | `(project_id, parent_task_id)` → `tasks(project_id, id)` | RESTRICT / RESTRICT | 같은 프로젝트(D-019 — V11 이 다시 만듦, 참조 키 `uq_tasks__project_id_id`). `parent_task_id` NULL 이면 검사 생략. 깊이는 앱(D-128) |
| `fk_tasks__users__archived_by` | `(archived_by)` → `users(id)` | RESTRICT / RESTRICT | 사용자는 MVP 에서 물리 삭제하지 않는다 — RESTRICT 는 실수로 인한 삭제를 막는 안전망 |
| `fk_tasks__users__created_by` | `(created_by)` → `users(id)` | RESTRICT / RESTRICT | 사용자는 MVP 에서 물리 삭제하지 않는다 — RESTRICT 는 실수로 인한 삭제를 막는 안전망 |
| `fk_tasks__workflow_statuses` | `(project_id, status_id, status_category)` → `workflow_statuses(project_id, id, category)` | RESTRICT / RESTRICT | 같은 프로젝트의 상태(필수 시나리오 4, 실측 1452) + 카테고리 사본 일치(실측 1452). 참조 Task 가 있으면 상태 `category` 변경 차단(ON UPDATE RESTRICT, 실측 1451) |

- **UNIQUE**

| 이름 | 컬럼 | 목적 |
|---|---|---|
| `uq_tasks__project_id_id` | `(project_id, id)` | Task 하위 테이블(참여자·의존성·활동·필드 값·마일스톤 연결·알림)의 `(project_id, task_id)` 복합 FK 참조 키 + FK(project_id) 자식 |

- **CHECK**

| 이름 | 식 (서버가 정규화한 형태) | 의미 |
|---|---|---|
| `ck_tasks__archived_pair` | `archived_at is null = (archived_by is null)` | `archived_at`·`archived_by` 함께 설정/해제 |
| `ck_tasks__archived_via_parent_bool` | `archived_via_parent in (0,1)` | BOOLEAN(TINYINT) 에 0/1 외 값 금지 — 없으면 7 같은 값도 저장된다(실측) |
| `ck_tasks__archived_via_parent_scope` | `archived_via_parent = 0 or archived_at is not null and parent_task_id is not null` | 부모 경유 보관 표시는 보관된 하위 Task 에만(D-018) |
| `ck_tasks__completed_at_matches_category` | `status_category = 'DONE' = (completed_at is not null)` | `completed_at` 은 DONE 일 때만, DONE 이면 반드시(D-015, 실측 4025) |
| `ck_tasks__description_length` | `description is null or char_length(description) <= 20000` | 길이 상한(문자 수, 이모지 포함 1글자 = 1) |
| `ck_tasks__not_own_parent` | `parent_task_id is null or parent_task_id <> id` | 자기 자신 참조 금지 |
| `ck_tasks__position_range` | `position between -9007199254740991 and 9007199254740991` | JS 안전 정수 범위(±2^53−1) — JSON 으로 노출해도 정밀도 손실 없음(실측 4025) |
| `ck_tasks__priority` | `priority in ('NONE','LOW','MEDIUM','HIGH','URGENT')` | 허용 코드 목록 — 컬럼이 `utf8mb4_nopad_bin` 이라 소문자·끝 공백 위장도 거부(테스트 INV-32·nopad) · 목록 = 계약 `Priority`(`ContractEnumAlignmentTest`) |
| `ck_tasks__schedule` | `start_date is null or due_date is null or start_date <= due_date` | 시작일 ≤ 마감일(D-022) |
| `ck_tasks__status_category` | `status_category in ('NOT_STARTED','IN_PROGRESS','DONE','CANCELLED')` | 허용 코드 목록 — 컬럼이 `utf8mb4_nopad_bin` 이라 소문자·끝 공백 위장도 거부(테스트 INV-32·nopad) · 목록 = 계약 `StatusCategory`(`ContractEnumAlignmentTest`) |
| `ck_tasks__title_not_blank` | `char_length(trim(title)) > 0` | 공백만 있는 값 금지(앱은 유니코드 공백까지 검증) |
| `ck_tasks__wbs_position_range` | `wbs_position between -9007199254740991 and 9007199254740991` | `position` 과 같은 JS 안전 정수 범위(V11, D-130) |

- **인덱스**

| 이름 | 컬럼 | 위한 조회 |
|---|---|---|
| `ix_tasks__archived_at_status_category_due_date` | `(archived_at, status_category, due_date)` | 마감 임박·지연 알림 스케줄러(D-026)의 전체 범위 조회(실측: range) |
| `ix_tasks__archived_by` | `(archived_by)` | FK 자식 인덱스 |
| `ix_tasks__assignee_id_archived_at_status_category_due_date` | `(assignee_id, archived_at, status_category, due_date)` | **내 업무·통합 대시보드**: 담당자의 미완료 활성 Task(마감순), 사용자별 지연·마감 임박(실측: range) |
| `ix_tasks__created_by` | `(created_by)` | FK 자식 인덱스 |
| `ix_tasks__project_id_archived_at_due_date` | `(project_id, archived_at, due_date)` | 리스트 마감 범위 필터(`dueBefore`/`dueAfter`)·마감순 정렬(range, filesort 없음 — 실측), 타임라인, 프로젝트 대시보드의 지연 Task |
| `ix_tasks__project_id_archived_at_created_at` | `(project_id, archived_at, created_at)` | **리스트 기본 정렬** `createdAt,desc` → `id` desc(Q12) — InnoDB 보조 인덱스 끝에 PK(`id`)가 붙어 역방향 스캔으로 filesort 없이 page 0 을 20행만 읽는다(스파이크 실측 0.03ms vs 인덱스 없음 6.3ms). Queen 결정 D-051 로 V5 첫 커밋 전에 추가 |
| `ix_tasks__project_id_archived_at_status_id_position` | `(project_id, archived_at, status_id, position)` | **보드**: 활성 Task 를 상태·순서대로(ref, filesort 없음, 커버링 — 실측) + 리스트 기본·상태 필터 + 진행률(status_id 별 COUNT, 커버링) |
| `ix_tasks__project_id_assignee_id` | `(project_id, assignee_id)` | FK(→project_members) 자식 + 프로젝트 안 담당자 필터 + 구성원 제거 시 배정 해제 대상(D-019a) |
| `ix_tasks__project_id_archived_at_parent_task_id_wbs_position` | `(project_id, archived_at, parent_task_id, wbs_position)` | **골격 문장**(D-130 — `WHERE project_id = ? AND archived_at IS NULL`, `FORCE INDEX`, 카드 WBS-07 이 쓴다). 대표 규모 실측(WBS-02, 2026-12-06): 활성 2,500 프로젝트 ref 2,500행 · `status_category` 기본 키 조회 포함 서버 1.67 ms(인덱스만 0.29 ms) — 30 ms 기준 아래라 `status_category` 를 더하지 않았다. 쓰기 비용(같은 날, 측정 DB 에서만 이 인덱스 있음 → 없음 → 있음, P101 활성 1,000행 묶음 문장 5회 중앙값): 생성 INSERT +1.5 ms/1,000행(+7.9%)·보관(인덱스 키 변경) +1.2 ms(+8.2%)·시작/마감 +3.1%·상태 +2.7%·제목 −17.8%(인덱스를 건드리지 않음 — 잡음 폭) |
| `ix_tasks__project_id_parent_task_id_wbs_position` | `(project_id, parent_task_id, wbs_position)` | FK(부모) 자식 + 하위 Task 목록·자식 수(`FORCE INDEX`)·형제 맨 뒤 값·부모 보관/복원 시 하위 조회(V11 — 옛 `ix_tasks__project_id_parent_task_id_parent_depth` 를 잇는다. 지우면 InnoDB 가 FK 를 위해 같은 앞부분의 인덱스를 스스로 만들므로 늘어난 인덱스가 아니라 쓰기 비용을 따로 재지 않았다) |
| `ix_tasks__project_id_status_id_status_category` | `(project_id, status_id, status_category)` | FK(→workflow_statuses) 자식 + 상태 보관 시 그 상태의 Task 일괄 이동(`project_id = ? AND status_id = ?`) |

- **비고**
  - **계층 깊이 — V11 부터 앱 불변식**(D-128·D-133): V5 는 깊이 1(D-017)을 `depth`·`parent_depth`·복합 부모 FK 로 DB 가 강제했다(D-041 P-01). V11 이 그 장치를 지웠다 — `ON UPDATE RESTRICT` 로는 하위 트리를 옮길 수 없다. DB 는 같은 프로젝트(부모 FK)·자기 자신 금지(`ck_tasks__not_own_parent`)만 강제하고(INV-14, `ParentFkConcurrencyTest` — 커밋 전 부모·부모 이동과의 경쟁), 깊이·순환·한도는 잠금 아래 앱이 판정한다(카드 WBS-04 부터 5단계 — `TaskService` 의 부모 판정·`moveTask`, D-128·D-133).
  - **상태 카테고리 사본(D-041 P-02)**: `status_category` 를 복합 FK 로 상태와 일치시켜, 대시보드·지연 판정이 조인 없이 미완료(NOT_STARTED/IN_PROGRESS)만 거르고, `completed_at` 이 `DONE` 과 정확히 일치함을 CHECK 로 강제한다. 상태 변경 UPDATE 는 `status_id`·`status_category`·`completed_at`·`position` 을 함께 바꾼다.
  - 보관된 Task 는 읽기 전용(D-018)이지만 **구성원 제거 정리(D-019a)는 보관된 Task 의 담당자·참여자·USER 값도 바꿔야** FK 가 풀린다 → 그 시스템 정리 경로는 `TASK_ARCHIVED` 검사의 예외로 둔다(D-041 P-03 확정).
  - 프로젝트 간 이동은 지원하지 않는다(`project_id` 불변 — 모든 하위 행이 같은 project_id 를 복합 FK 로 갖고 있다).
  - 프로젝트당 활성 Task 수는 **제한하지 않는다** — 2,000 은 보드·타임라인 한 응답에 담는 **응답 상한**(`truncated`)이지 데이터 상한이 아니다(D-011 정정, D-048 A-04·D-049). 그래서 프로젝트 범위 조회의 정렬·필터 비용은 Task 수에 비례해 커질 수 있다 — 위험과 측정 계획은 §3·§9 U-06. 부모 Task 당 하위 Task 200개(보관 포함, D-049) 상한과 하위 Task 연쇄 보관/복원(D-018)은 앱이 한다(§1.13). DB 는 `archived_via_parent` 가 '보관된 하위 Task' 에만 쓰이도록 강제한다.
  - `position` 규칙은 §4 — **현재 계약은 열 안 수동 순서를 MVP 범위 밖으로 두고 `sort` 파라미터로 정렬한다**(계약 `BoardSort` 기본: `priority,desc` → `dueDate,asc` → `createdAt,asc` → `id`). 그래서 MVP 에서 `position` 은 서버가 생성·상태 변경 시 열 끝 값으로만 채운다(§4·§8). 제목 검색 `q` 는 §5.


#### 2.16.1 V11 설계 — WBS 다단계 트리 (카드 WBS-02 가 `V11__task_hierarchy_multi_level.sql` 로 만들었다, D-128~D-130)

> 위 표는 V1~V11 을 적용한 스키마다(WBS-02, 2026-12-06 — `SchemaSnapshotTest`: `tasks` 컬럼 21·인덱스 13·FK 6·CHECK 12, 합계 296·137·79·105). 이 절은 V11 의 설계와 순서이고, 마이그레이션은 이 순서 그대로다(골격 인덱스는 대표 규모 실측 1.67 ms 로 넓히지 않았다). 커밋되면 고칠 수 없으므로 V11 의 모든 컬럼·제약을 한 파일에 넣는다(빠진 것은 V12). V10(위키)이 모든 DB 에 먼저 닿는다.

| 바뀌는 것 | V11 뒤 | 이유 |
|---|---|---|
| `depth`·`parent_depth` 컬럼 | **삭제** | 깊이 1 을 DB 로 강제하던 장치(D-041 P-01). `ON UPDATE RESTRICT` 로는 자식이 있는 부모의 깊이를 바꿀 수 없어 하위 트리 이동이 불가능하고, `ON UPDATE CASCADE` 는 자식 자신의 깊이를 다시 계산하지 못한다(D-128) |
| `ck_tasks__depth`·`ck_tasks__parent_depth` | **삭제** | 위 컬럼과 함께 |
| `uq_tasks__project_id_id_depth` | **삭제** | 깊이 FK 의 참조 키였다 |
| `ix_tasks__project_id_parent_task_id_parent_depth` | **삭제** → 아래 `ix_tasks__project_id_parent_task_id_wbs_position` 이 FK 자식 인덱스를 잇는다 | |
| `fk_tasks__tasks__parent` | `(project_id, parent_task_id)` → `tasks(project_id, id)`, RESTRICT / RESTRICT(참조 키 `uq_tasks__project_id_id`) | 같은 프로젝트는 계속 DB 가 강제(D-019). 깊이 ≤ 5·순환 없음·한도는 잠금 아래 앱 불변식(D-133) |
| `wbs_position` | **새 컬럼** `BIGINT NOT NULL` — 형제(같은 `project_id`·`parent_task_id`, 보관 포함) 사이 순서, 간격 65,536, 서버만 채움·API 비노출. 순서는 (`wbs_position`, `id`) — 같은 값 허용(UNIQUE 아님). 맨 뒤 = 최댓값 + 65,536, 맨 앞 = 첫 형제 − 65,536, 정수가 없으면 형제 묶음 전체를 다시 매김(최상위 묶음은 상한 없음) | D-130 — 칸반 `position` 과 다른 컬럼 |
| `ck_tasks__wbs_position_range` | **새 CHECK** `wbs_position between -9007199254740991 and 9007199254740991` | `ck_tasks__position_range` 와 같은 JS 안전 정수 범위 |
| `ix_tasks__project_id_parent_task_id_wbs_position` | **새 인덱스** `(project_id, parent_task_id, wbs_position)` | 부모 FK 자식 + 자식 목록 순서·형제 맨 뒤 값·자식 수·단계별 순회·집계(부모 단위) |
| `ix_tasks__project_id_archived_at_parent_task_id_wbs_position` | **새 인덱스** `(project_id, archived_at, parent_task_id, wbs_position)` | 골격 문장(`WHERE project_id = ? AND archived_at IS NULL` — D-130). 대표 규모 EXPLAIN 에서 `status_category` 조회로 30 ms 를 넘으면 WBS-02 가 병합 전에 `status_category` 를 더한다 — 넘지 않아 더하지 않았다(실측은 위 인덱스 표) |
| 그대로 | `ck_tasks__not_own_parent`·`ck_tasks__archived_via_parent_scope`·`position`·그 인덱스 | 자기 자신 금지·부모 경유 보관 표시 범위는 깊이와 무관 |
| `task_activities.cause`·`ck_task_activities__cause` | 허용 값에 `SUBTASK_ROLLUP`(7값) | 요약 날짜 집계의 활동 원인(D-129) — 계약 `TaskActivityCause`·Java enum·ko/en 문구와 한 변경(`ContractEnumAlignmentTest`) |

- **채우기(한 번, V11 안)**: ① `wbs_position = 65536 × ROW_NUMBER() OVER (PARTITION BY project_id, parent_task_id ORDER BY created_at, id)` — 지금 `Task.subtasks` 의 `createdAt` 순이라 보이는 순서가 바뀌지 않는다. ② 부모의 `start_date`/`due_date` = 자식의 `MIN(COALESCE(start_date, due_date))`/`MAX(COALESCE(due_date, start_date))`(그 자식이 모두 날짜 없음이면 null) — 보관되지 않은 부모는 보관되지 않은 자식으로, **보관된 부모는 `archived_via_parent = 1` 자식**(복원하면 함께 돌아올 자식 — 스스로 보관된 자식은 빼고)으로(D-129 — 복원 뒤 낡은 요약 날짜가 남지 않게). 그런 자식이 없는 부모는 그대로. 지금 데이터는 깊이 1 이라 한 단계 집계. 두 채우기 모두 `version`·`updated_at` 을 건드리지 않고 활동·알림을 만들지 않는다(D-129). 순서: 컬럼 추가(기본값 없이 채운 뒤 NOT NULL) → 채우기 → 옛 FK·CHECK·인덱스·컬럼 삭제 → 새 인덱스 → 새 FK.
- **배포 메모**(D-128): V11 은 되돌릴 수 없다(컬럼·제약 삭제, 부모 날짜 덮어쓰기). WBS-14(WBS 게이트)가 끝나기 전에는 V11 을 공유·배포 DB(내부망 서버(:8083), `bootRun` 의 로컬 개발 DB `taskflow`)에 적용하지 않고 main 을 배포하지 않는다 — 카드의 테스트는 Testcontainers 와 `taskflow_e2e` 만. 그 뒤 배포할 때는 먼저 서버 DB 를 덤프한다.
- **복원 재계산**(앱 — WBS-06, D-129): 복원은 복원된 하위 트리의 요약 날짜를 아래에서 위로(가장 깊은 단계부터 복원된 노드까지) 다시 계산하고 그다음 조상 사슬을 계산한다 — ②와 함께 보관된 동안 낡은 요약 날짜를 남기지 않는다.
- **함께 바꾸는 테스트·목록**(WBS-02): `MigrationFilesTest`·`MigrationHistoryTest`(V1~V11)·`SchemaSnapshotTest`(테이블 수 그대로, `tasks` 의 컬럼·인덱스·FK·CHECK 수와 합계)·`TaskConstraintsTest`(INV-14 를 새 FK·자기 참조로)·`ParentFkConcurrencyTest`(DB 깊이 경쟁 가드가 없어지므로 새 DB 가드로 다시 씀)·`InvariantCoverageTest`·`ContractEnumAlignmentTest`, 시드 SQL·성능 시드·`depth`/`parent_depth` 를 넣는 테스트 픽스처. 이 문서 §1.13·§2.16·§2.19·§3(Q11)·§6.1·§7.2 P-01 과 `erd-v1.md` §2.3·§3 23번·§4 INV-14·§5 를 실측으로.
- **앱 불변식이 되는 것**(D-128·D-133): 깊이 ≤ 5(새 부모 깊이 + 1 + 하위 트리 높이 ≤ 4), 순환 없음, 자식 200(보관 포함), 보관되지 않은 자손 1,999(새 사슬의 뿌리 기준 — 하위 트리 ≤ 2,000. 생성과 다른 뿌리의 트리로 들어가는 이동만 본다: 같은 뿌리 안의 이동·최상위로 옮기기는 보지 않고, 복원도 보지 않는다 — 부드러운 한도, D-128·D-134). 모양 변경은 `projects` 행 배타 잠금 뒤 판정. 여러 Task 행 잠금은 깊이 단계마다 한 문장(D-133).

### 2.17 `task_participants`

- **목적**: Task 참여자(D-020). 참여는 어떤 접근 권한도 주지 않는다.
- **소유 모듈**: `task` · **마이그레이션**: V5 · **version**: 없음 (전체 교체)

| 컬럼 | 타입 | NULL | 기본값 | 설명 |
|---|---|---|---|---|
| `task_id` | `UUID` | NOT NULL | — | Task |
| `user_id` | `UUID` | NOT NULL | — | 참여자 — 프로젝트 구성원(역할 무관, D-020) |
| `project_id` | `UUID` | NOT NULL | — | Task 의 프로젝트 — 복합 FK 용 사본 |
| `created_at` | `DATETIME(6)` | NOT NULL | — | 추가 시각 |

- **PK**: `(task_id, user_id)` — 참여자 중복 금지(D-020, 필수 시나리오 3)
- **FK**

| 이름 | 컬럼 → 참조 | ON DELETE / ON UPDATE | 이유 |
|---|---|---|---|
| `fk_task_participants__project_members` | `(project_id, user_id)` → `project_members(project_id, user_id)` | RESTRICT / RESTRICT | 참여자는 프로젝트 구성원(실측 1452) — 구성원 제거 전 앱이 삭제(D-019a) |
| `fk_task_participants__tasks` | `(project_id, task_id)` → `tasks(project_id, id)` | RESTRICT / RESTRICT | 참여 행과 Task 가 같은 프로젝트 |

- **인덱스**

| 이름 | 컬럼 | 위한 조회 |
|---|---|---|
| `ix_task_participants__project_id_task_id` | `(project_id, task_id)` | FK(→tasks) 자식 인덱스 |
| `ix_task_participants__project_id_user_id` | `(project_id, user_id)` | FK(→project_members) 자식 + 구성원 제거 시 참여 행 삭제 대상(D-019a) |

- **비고**
  - `PUT /tasks/{id}/participants` 전체 교체는 한 트랜잭션에서 삭제 후 삽입(멱등). 요청 목록 안 중복 ID 는 400(앱), 이미 있는 쌍은 PK 가 막는다.
  - 담당자와 참여자의 중복은 허용(D-020) — 서로 다른 테이블이므로 제약 없음.

### 2.18 `task_dependencies`

- **목적**: Task 의존성(D-022) — Finish-to-Start 만, 같은 프로젝트만.
- **소유 모듈**: `task` · **마이그레이션**: V5 · **version**: 없음 (추가·삭제만)

| 컬럼 | 타입 | NULL | 기본값 | 설명 |
|---|---|---|---|---|
| `id` | `UUID` | NOT NULL | — | PK — `DELETE /tasks/{taskId}/dependencies/{dependencyId}` 의 식별자. UUIDv7 |
| `project_id` | `UUID` | NOT NULL | — | 두 Task 의 프로젝트 |
| `predecessor_task_id` | `UUID` | NOT NULL | — | 선행 Task (FS: 선행이 끝나야 후행 시작) |
| `successor_task_id` | `UUID` | NOT NULL | — | 후행 Task |
| `type` | `VARCHAR(20)` `COLLATE utf8mb4_nopad_bin` | NOT NULL | `'FINISH_TO_START'` | 의존성 유형 — MVP 는 `FINISH_TO_START` 만(D-022, 계약 `DependencyType`) |
| `created_by` | `UUID` | NOT NULL | — | 만든 사용자 |
| `created_at` | `DATETIME(6)` | NOT NULL | — | 생성 시각 |

- **PK**: `(id)`
- **FK**

| 이름 | 컬럼 → 참조 | ON DELETE / ON UPDATE | 이유 |
|---|---|---|---|
| `fk_task_dependencies__tasks__predecessor` | `(project_id, predecessor_task_id)` → `tasks(project_id, id)` | RESTRICT / RESTRICT | 선행 Task 가 같은 프로젝트(D-022, 실측 1452) |
| `fk_task_dependencies__tasks__successor` | `(project_id, successor_task_id)` → `tasks(project_id, id)` | RESTRICT / RESTRICT | 후행 Task 가 같은 프로젝트 |
| `fk_task_dependencies__users` | `(created_by)` → `users(id)` | RESTRICT / RESTRICT | 사용자는 MVP 에서 물리 삭제하지 않는다 — RESTRICT 는 실수로 인한 삭제를 막는 안전망 |

- **UNIQUE**

| 이름 | 컬럼 | 목적 |
|---|---|---|
| `uq_task_dependencies__predecessor_task_id_successor_task_id` | `(predecessor_task_id, successor_task_id)` | 같은 의존성 중복 금지(D-022) + 선행 기준 후행 목록 |

- **CHECK**

| 이름 | 식 (서버가 정규화한 형태) | 의미 |
|---|---|---|
| `ck_task_dependencies__not_self` | `predecessor_task_id <> successor_task_id` | 자기 자신 참조 금지 |
| `ck_task_dependencies__type` | `type = 'FINISH_TO_START'` | 허용 코드 목록 — 컬럼이 `utf8mb4_nopad_bin` 이라 소문자·끝 공백 위장도 거부(테스트 INV-32·nopad) · 목록 = 계약 `DependencyType`(`ContractEnumAlignmentTest`) |

- **인덱스**

| 이름 | 컬럼 | 위한 조회 |
|---|---|---|
| `ix_task_dependencies__created_by` | `(created_by)` | FK 자식 인덱스 |
| `ix_task_dependencies__project_id_predecessor_task_id` | `(project_id, predecessor_task_id)` | FK 자식 + 순환 검사 시 프로젝트 의존성 전체 로드(`project_id = ?`) |
| `ix_task_dependencies__project_id_successor_task_id` | `(project_id, successor_task_id)` | FK 자식 + 후행 기준 선행 목록(타임라인 경고) |

- **비고**
  - **순환 금지는 DB 로 표현할 수 없다** → 의존성 추가 시 프로젝트 행을 `SELECT … FOR UPDATE` 로 잠그고 `WHERE project_id = ?` 로 전체 간선을 읽어 그래프 탐색(D-022, 422 `DEPENDENCY_CYCLE`). 역방향 쌍(A→B 가 있을 때 B→A)도 순환으로 거부된다.
  - `type` 은 계약(`DependencyType`)에 맞춰 두었다 — MVP 는 `FINISH_TO_START` 하나라 DEFAULT + CHECK 고정값이다. 유형을 늘릴 때는 CHECK 목록만 바꾸는 마이그레이션. 같은 쌍에는 유형과 관계없이 의존성 1개(UNIQUE).
  - 일정과 의존성이 어긋나도 막지 않는다(D-022) — 타임라인 응답의 경고는 `ix_task_dependencies__project_id_successor_task_id` 로 계산.
  - Task 당 의존성(선행+후행, 보관된 상대 포함) 100개 상한은 앱이 한다(D-049, §1.13) — 의존성 추가는 이미 프로젝트 행을 잠그므로 같은 잠금 안에서 센다.

### 2.19 `task_activities`

- **목적**: Task 화면에 보이는 변경 이력(D-027). 원 변경과 같은 트랜잭션에서 기록한다.
- **소유 모듈**: `task` · **마이그레이션**: V5 · V11(`ck_task_activities__cause` 7값 — §2.16.1) · **version**: 없음 (추가 전용)

| 컬럼 | 타입 | NULL | 기본값 | 설명 |
|---|---|---|---|---|
| `id` | `UUID` | NOT NULL | — | PK. UUIDv7 — 애플리케이션 생성(D-006). DB 기본값 없음 |
| `project_id` | `UUID` | NOT NULL | — | Task 의 프로젝트 — 복합 FK 용 사본 |
| `task_id` | `UUID` | NOT NULL | — | 대상 Task |
| `actor_id` | `UUID` | NULL | NULL | 행위자 — 연쇄 변경이면 그 연쇄를 일으킨 사용자, 사용자 없는 시스템 작업이면 NULL(계약 `TaskActivity.actor`) |
| `type` | `VARCHAR(50)` `COLLATE utf8mb4_nopad_bin` | NOT NULL | — | 활동 유형(계약 `TaskActivityType` — CHECK 는 형식만) |
| `field` | `VARCHAR(30)` `COLLATE utf8mb4_nopad_bin` | NULL | NULL | 바뀐 항목 코드(계약 `TaskActivityField`) — `type = 'UPDATED'` 일 때만 있고 `UPDATED` 면 반드시 있다(CHECK, D-048 A-21) |
| `custom_field_id` | `UUID` | NULL | NULL | `field = 'CUSTOM_FIELD'` 일 때 그 필드 ID(그 외 NULL — CHECK). 이력이라 FK 없음 |
| `cause` | `VARCHAR(50)` `COLLATE utf8mb4_nopad_bin` | NOT NULL | `'USER'` | 활동 원인(계약 `TaskActivityCause`, D-044·D-048 A-02): `USER`(행위자가 직접 바꿈 — 기본값), `MEMBER_REMOVED`, `ROLE_CHANGED`, `STATUS_ARCHIVED`, `PARENT_ARCHIVED`, `PARENT_RESTORED`, `SUBTASK_ROLLUP`(V11 — 요약 날짜 집계, D-129). NULL 없음 |
| `old_value` | `JSON` | NULL | NULL | 이전 값(임의 JSON) |
| `new_value` | `JSON` | NULL | NULL | 이후 값(임의 JSON) |
| `created_at` | `DATETIME(6)` | NOT NULL | — | 기록 시각 |

- **PK**: `(id)`
- **FK**

| 이름 | 컬럼 → 참조 | ON DELETE / ON UPDATE | 이유 |
|---|---|---|---|
| `fk_task_activities__tasks` | `(project_id, task_id)` → `tasks(project_id, id)` | RESTRICT / RESTRICT | 활동이 그 프로젝트의 Task 를 가리킴 |
| `fk_task_activities__users` | `(actor_id)` → `users(id)` | RESTRICT / RESTRICT | 사용자는 MVP 에서 물리 삭제하지 않는다 — RESTRICT 는 실수로 인한 삭제를 막는 안전망 |

- **CHECK**

| 이름 | 식 (서버가 정규화한 형태) | 의미 |
|---|---|---|
| `ck_task_activities__cause` | `cause in ('USER','MEMBER_REMOVED','ROLE_CHANGED','STATUS_ARCHIVED','PARENT_ARCHIVED','PARENT_RESTORED','SUBTASK_ROLLUP')` | 계약 `TaskActivityCause` 7값만(D-048 A-02 의 6값 + V11 의 `SUBTASK_ROLLUP` — D-129·§2.16.1) — 컬럼이 `utf8mb4_nopad_bin` 이라 소문자·끝 공백 위장도 거부(테스트 INV-39), 계약과의 일치는 `ContractEnumAlignmentTest` |
| `ck_task_activities__custom_field_pair` | `field <=> 'CUSTOM_FIELD' = (custom_field_id is not null)` | `field = 'CUSTOM_FIELD'` ⇔ `custom_field_id` 있음 — null-safe `<=>` 로 NULL field 도 처리(실측 A09·A10) |
| `ck_task_activities__description_without_values` | `field <=> 'DESCRIPTION' = 0 or old_value is null and new_value is null` | `field = 'DESCRIPTION'` 이면 `old_value`·`new_value` 는 SQL NULL — 본문을 두 벌 저장하지 않는다(D-044) |
| `ck_task_activities__field_format` | `field is null or field regexp '^[A-Z][A-Z0-9_]*$'` | UPPER_SNAKE 형식 또는 NULL(실측 A11: 소문자 거부) |
| `ck_task_activities__field_matches_type` | `type = 'UPDATED' = (field is not null)` | `field` 는 `type = 'UPDATED'` 일 때만, `UPDATED` 면 반드시 — 계약 `TaskActivity.field`(D-048 A-21, 테스트 INV-41) |
| `ck_task_activities__type_format` | `type regexp '^[A-Z][A-Z0-9_]*$'` | UPPER_SNAKE 형식(목록은 계약·앱 enum — 새 유형 추가에 마이그레이션 불필요) |
| `new_value` | `json_valid(new_value)` | `JSON` 별칭이 자동으로 만든 `json_valid` (이름은 MariaDB 가 컬럼명으로 붙임 — 이름 규칙 예외) |
| `old_value` | `json_valid(old_value)` | `JSON` 별칭이 자동으로 만든 `json_valid` (이름은 MariaDB 가 컬럼명으로 붙임 — 이름 규칙 예외) |

- **인덱스**

| 이름 | 컬럼 | 위한 조회 |
|---|---|---|
| `ix_task_activities__actor_id` | `(actor_id)` | FK 자식 인덱스 |
| `ix_task_activities__project_id_task_id_created_at` | `(project_id, task_id, created_at)` | Task 활동 이력 최신순 페이지(`ORDER BY created_at DESC, id DESC` — 보조 인덱스 끝에 PK 가 붙어 filesort 없음, 실측) + FK 자식 |

- **비고**
  - 컬럼은 계약 `TaskActivity` 와 1:1 이다: `type`(`TaskActivityType`: `CREATED`, `UPDATED`, `ARCHIVED`, `RESTORED`, `DEPENDENCY_ADDED`, `DEPENDENCY_REMOVED`, `ATTACHMENT_ADDED`, `ATTACHMENT_DELETED`), `field`(`TaskActivityField`: `TITLE`, `DESCRIPTION`, `STATUS`, `ASSIGNEE`, `PARTICIPANTS`, `PRIORITY`, `START_DATE`, `DUE_DATE`, `PARENT_TASK`, `MILESTONE`, `CUSTOM_FIELD`), `cause`(`TaskActivityCause`), `customFieldId`, `oldValue`/`newValue`, `actor`(← `actor_id`). `type`·`field` 목록은 계약 enum 이 정본이고 DB CHECK 는 형식만 본다(유형이 늘어도 마이그레이션 불필요). `cause` 는 계약 6값을 CHECK 로 고정한다(D-048 A-02 — 값을 늘리려면 새 버전 마이그레이션, `ContractEnumAlignmentTest` 가 계약과의 일치를 강제).
  - **원인(`cause`, D-044·D-048 A-02)**: 사람의 직접 변경은 `USER`(기본값 — INSERT 에서 생략 가능, 명시적 NULL 은 1048 로 거부). 시스템 연쇄 변경은 `actor`(그 연쇄를 일으킨 사람) + 원인 코드로 구분한다 — 구성원 제거에 따른 담당 해제·참여 삭제·USER 필드 값 삭제 `MEMBER_REMOVED`, 역할이 VIEWER 로 바뀌어 담당 해제 `ROLE_CHANGED`, 상태 보관에 따른 대체 상태 이동 또는 복원 때 보관된 상태를 기본 상태로 옮김 `STATUS_ARCHIVED`, 부모 경유 보관·복원 `PARENT_ARCHIVED`/`PARENT_RESTORED`(계약 `TaskActivityCause` 표 — 테스트 INV-39).
  - **`field` 는 `UPDATED` 일 때만(D-048 A-21)**: 계약 `TaskActivity.field` 가 '`UPDATED` 일 때 바뀐 항목, 그 밖에는 null' 이고, 계약의 type/field 표에서 `UPDATED` 행은 모두 field 를 가지며 값 형식도 field 별로만 정의된다 → **양방향** `(type = 'UPDATED') = (field IS NOT NULL)`(테스트 INV-41). `CREATED`·`ARCHIVED`·`RESTORED`(부모 연쇄 포함)·의존성·첨부 활동은 field 가 NULL 이다.
  - **설명 변경은 값 없이(D-044)**: `field = 'DESCRIPTION'` 이면 `old_value`·`new_value` 가 SQL NULL 이어야 한다(CHECK). 다른 필드의 `old_value`/`new_value` 는 임의 JSON 값(문자열·숫자·객체·null).
  - 비밀·파일 내용은 넣지 않는다. Task 를 물리 삭제하지 않으므로 FK 는 RESTRICT.

### 2.20 `custom_field_definitions`

- **목적**: 프로젝트별 사용자 정의 필드 정의(D-021).
- **소유 모듈**: `customfield` · **마이그레이션**: V6 · **version**: 있음 (D-009)

| 컬럼 | 타입 | NULL | 기본값 | 설명 |
|---|---|---|---|---|
| `id` | `UUID` | NOT NULL | — | PK. UUIDv7 — 애플리케이션 생성(D-006). DB 기본값 없음 |
| `project_id` | `UUID` | NOT NULL | — | 프로젝트 |
| `field_key` | `VARCHAR(50)` `COLLATE utf8mb4_nopad_bin` | NOT NULL | — | 안정 키 `^[a-z][a-z0-9_]{1,49}$` — 불변, 프로젝트 안에서 보관 포함 유니크(D-021) |
| `name` | `VARCHAR(100)` | NOT NULL | — | 표시 이름(≤100자) |
| `field_type` | `VARCHAR(20)` `COLLATE utf8mb4_nopad_bin` | NOT NULL | — | 8종 — 불변(값이 있으면 FK 가 변경 차단) |
| `required` | `BOOLEAN` | NOT NULL | `0` | 필수 여부(보관 필드는 필수 해제 취급 — 앱) |
| `position` | `INT` | NOT NULL | — | 폼 표시 순서(0부터) |
| `settings` | `JSON` | NOT NULL | `'{}'` | 타입별 검증된 설정(JSON 객체) |
| `archived_at` | `DATETIME(6)` | NULL | NULL | 보관 시각 — 값 보존, 폼에서 숨김, 새 값 쓰기 불가(D-021) |
| `version` | `BIGINT` | NOT NULL | `0` | 낙관적 잠금(D-009): `UPDATE … SET version = version + 1 WHERE id = ? AND version = ?` |
| `created_at` | `DATETIME(6)` | NOT NULL | — | 생성 시각(UTC, 앱 `Clock`) — DB 기본값 없음(§1.6) |
| `updated_at` | `DATETIME(6)` | NOT NULL | — | 마지막 수정 시각(UTC, 앱 `Clock`) |

- **PK**: `(id)`
- **FK**

| 이름 | 컬럼 → 참조 | ON DELETE / ON UPDATE | 이유 |
|---|---|---|---|
| `fk_custom_field_definitions__projects` | `(project_id)` → `projects(id)` | RESTRICT / RESTRICT | 프로젝트는 삭제하지 않는다 |

- **UNIQUE**

| 이름 | 컬럼 | 목적 |
|---|---|---|
| `uq_custom_field_definitions__project_id_field_key` | `(project_id, field_key)` | `field_key` 프로젝트 내 유니크(보관 포함) + FK(project_id) 자식 + 프로젝트 필드 목록 |
| `uq_custom_field_definitions__project_id_id_field_type` | `(project_id, id, field_type)` | 값 테이블 8종의 `(project_id, field_id, field_type)` 복합 FK 참조 키 |

- **CHECK**

| 이름 | 식 (서버가 정규화한 형태) | 의미 |
|---|---|---|
| `ck_custom_field_definitions__field_key_format` | `field_key regexp '^[a-z][a-z0-9_]{1,49}$'` | D-021 형식(대문자·공백 거부 — REGEXP 는 `utf8mb4_nopad_bin` 에서 대소문자 구분, 테스트 INV-17) |
| `ck_custom_field_definitions__field_type` | `field_type in ('TEXT','NUMBER','DATE','DATETIME','BOOLEAN','SINGLE_SELECT','MULTI_SELECT','USER')` | 허용 코드 목록 — 컬럼이 `utf8mb4_nopad_bin` 이라 소문자·끝 공백 위장도 거부(테스트 INV-32·nopad) · 목록 = 계약 `CustomFieldType`(`ContractEnumAlignmentTest`) |
| `ck_custom_field_definitions__name_not_blank` | `char_length(trim(name)) > 0` | 공백만 있는 값 금지(앱은 유니코드 공백까지 검증) |
| `ck_custom_field_definitions__position_non_negative` | `position >= 0` | 순서 값 ≥ 0 |
| `ck_custom_field_definitions__required_bool` | `required in (0,1)` | BOOLEAN(TINYINT) 에 0/1 외 값 금지 — 없으면 7 같은 값도 저장된다(실측) |
| `ck_custom_field_definitions__settings_object` | `json_type(settings) = 'OBJECT'` | JSON 객체만(배열·문자열 금지 — 실측 4025) |
| `settings` | `json_valid(settings)` | `JSON` 별칭이 자동으로 만든 `json_valid` (이름은 MariaDB 가 컬럼명으로 붙임 — 이름 규칙 예외) |

- **비고**
  - `field_type` 은 불변(D-021). 값이 하나라도 있으면 값 테이블의 복합 FK 가 ON UPDATE RESTRICT 로 타입 변경을 막는다(실측 1451). 바꾸려면 보관 후 새 필드.
  - 프로젝트당 **활성** 필드 50개(D-021a)·필드당 활성 옵션 100개(D-048 A-23) 상한, 보관 필드는 '필수 해제 취급'·새 값 쓰기 불가 — 앱(D-021, §1.13).
  - `settings` 는 계약 `CustomFieldSettings` 의 키만 담는다: TEXT `{"multiline": true}`, NUMBER `{"decimalPlaces": 2}`(0~9 — `DECIMAL(38,9)` 의 소수부 상한과 같다), 그 밖의 유형 `{}`. 앱이 타입별로 검증하고 모르는 키는 거부한다.
  - 물리 삭제하지 않는다(보관).

### 2.21 `custom_field_options`

- **목적**: 선택형(SINGLE_SELECT·MULTI_SELECT) 필드의 옵션(D-021).
- **소유 모듈**: `customfield` · **마이그레이션**: V6 · **version**: 있음 (D-009)

| 컬럼 | 타입 | NULL | 기본값 | 설명 |
|---|---|---|---|---|
| `id` | `UUID` | NOT NULL | — | PK. UUIDv7 — 애플리케이션 생성(D-006). DB 기본값 없음 |
| `field_id` | `UUID` | NOT NULL | — | 소속 필드(선택형) |
| `label` | `VARCHAR(100)` | NOT NULL | — | 라벨(≤100자) |
| `color` | `VARCHAR(7)` `COLLATE utf8mb4_nopad_bin` | NULL | NULL | 선택: `#rrggbb` hex(대소문자 허용 — 계약 패턴) |
| `position` | `INT` | NOT NULL | — | 표시 순서(0부터) |
| `archived_at` | `DATETIME(6)` | NULL | NULL | 보관 시각 — 기존 값 표시용으로 유지, 새 선택 불가 |
| `version` | `BIGINT` | NOT NULL | `0` | 낙관적 잠금(D-009): `UPDATE … SET version = version + 1 WHERE id = ? AND version = ?` |
| `created_at` | `DATETIME(6)` | NOT NULL | — | 생성 시각(UTC, 앱 `Clock`) — DB 기본값 없음(§1.6) |
| `updated_at` | `DATETIME(6)` | NOT NULL | — | 마지막 수정 시각(UTC, 앱 `Clock`) |

- **PK**: `(id)`
- **FK**

| 이름 | 컬럼 → 참조 | ON DELETE / ON UPDATE | 이유 |
|---|---|---|---|
| `fk_custom_field_options__custom_field_definitions` | `(field_id)` → `custom_field_definitions(id)` | RESTRICT / RESTRICT | 필드는 삭제하지 않는다(보관) |

- **UNIQUE**

| 이름 | 컬럼 | 목적 |
|---|---|---|
| `uq_custom_field_options__field_id_id` | `(field_id, id)` | 옵션 값 테이블의 `(field_id, option_id)` 복합 FK 참조 키 + FK(field_id) 자식 + 필드별 옵션 목록 |

- **CHECK**

| 이름 | 식 (서버가 정규화한 형태) | 의미 |
|---|---|---|
| `ck_custom_field_options__color_format` | `color is null or color regexp '^#[0-9a-fA-F]{6}$'` | `#rrggbb` hex — 계약 패턴과 같다(대소문자 허용, 실측 A03·A04) |
| `ck_custom_field_options__label_not_blank` | `char_length(trim(label)) > 0` | 공백만 있는 값 금지(앱은 유니코드 공백까지 검증) |
| `ck_custom_field_options__position_non_negative` | `position >= 0` | 순서 값 ≥ 0 |

- **비고**
  - 옵션이 선택형 필드에만 생기는 것은 앱이 검사한다. DB 는 '값 → 옵션 → 필드' 일치를 강제하므로 다른 타입 필드의 옵션이 값으로 쓰일 수는 없다.
  - 보관된 옵션은 기존 값 표시용으로 남고 새 선택은 앱이 거부한다(D-021). 물리 삭제하지 않는다.

### 2.22 `task_field_text_values`

- **목적**: TEXT 필드 값.
- **소유 모듈**: `customfield` · **마이그레이션**: V6 · **version**: 없음 (값 변경 = Task 수정)

| 컬럼 | 타입 | NULL | 기본값 | 설명 |
|---|---|---|---|---|
| `task_id` | `UUID` | NOT NULL | — | 값을 가진 Task |
| `field_id` | `UUID` | NOT NULL | — | 필드 정의 |
| `project_id` | `UUID` | NOT NULL | — | Task·필드의 프로젝트 — 두 복합 FK 가 같은 값을 쓰므로 Task 와 필드가 같은 프로젝트임이 강제된다 |
| `field_type` | `VARCHAR(20)` `COLLATE utf8mb4_nopad_bin` | NOT NULL | `'TEXT'` | 이 테이블의 고정 타입(DEFAULT + CHECK). `(project_id, field_id, field_type)` 복합 FK 로 필드 타입 일치 강제 — 앱은 생략 가능 |
| `text_value` | `TEXT` | NOT NULL | — | 1~5,000자(D-021). 빈 값은 행 없음 |

- **PK**: `(task_id, field_id)` — Task 당 필드 값 1개
- **FK**

| 이름 | 컬럼 → 참조 | ON DELETE / ON UPDATE | 이유 |
|---|---|---|---|
| `fk_task_field_text_values__custom_field_definitions` | `(project_id, field_id, field_type)` → `custom_field_definitions(project_id, id, field_type)` | RESTRICT / RESTRICT | 필드가 같은 프로젝트 + 필드 타입 = 테이블 타입(필수 시나리오 5·13, 실측 1452/4025). 값이 있으면 필드 `field_type` 변경 차단(실측 1451) |
| `fk_task_field_text_values__tasks` | `(project_id, task_id)` → `tasks(project_id, id)` | RESTRICT / RESTRICT | 값의 Task 가 그 프로젝트의 것 |

- **CHECK**

| 이름 | 식 (서버가 정규화한 형태) | 의미 |
|---|---|---|
| `ck_task_field_text_values__field_type` | `field_type = 'TEXT'` | 이 테이블의 타입 고정 — 위장 타입 삽입 차단(실측 4025) |
| `ck_task_field_text_values__text_value_length` | `char_length(text_value) between 1 and 5000` | 길이 상한(문자 수, 이모지 포함 1글자 = 1) |

- **인덱스**

| 이름 | 컬럼 | 위한 조회 |
|---|---|---|
| `ix_task_field_text_values__project_id_field_id_field_type` | `(project_id, field_id, field_type)` | FK(→custom_field_definitions) 자식 + 필드별 값 조회 |
| `ix_task_field_text_values__project_id_task_id` | `(project_id, task_id)` | FK(→tasks) 자식 + 프로젝트 범위 Task 값 일괄 로드 |


### 2.23 `task_field_number_values`

- **목적**: NUMBER 필드 값.
- **소유 모듈**: `customfield` · **마이그레이션**: V6 · **version**: 없음 (값 변경 = Task 수정)

| 컬럼 | 타입 | NULL | 기본값 | 설명 |
|---|---|---|---|---|
| `task_id` | `UUID` | NOT NULL | — | 값을 가진 Task |
| `field_id` | `UUID` | NOT NULL | — | 필드 정의 |
| `project_id` | `UUID` | NOT NULL | — | Task·필드의 프로젝트 — 두 복합 FK 가 같은 값을 쓰므로 Task 와 필드가 같은 프로젝트임이 강제된다 |
| `field_type` | `VARCHAR(20)` `COLLATE utf8mb4_nopad_bin` | NOT NULL | `'NUMBER'` | 이 테이블의 고정 타입(DEFAULT + CHECK). `(project_id, field_id, field_type)` 복합 FK 로 필드 타입 일치 강제 — 앱은 생략 가능 |
| `number_value` | `DECIMAL(38,9)` | NOT NULL | — | 정수부 ≤ 29자리, 소수부 ≤ 9자리(D-021) |

- **PK**: `(task_id, field_id)` — Task 당 필드 값 1개
- **FK**

| 이름 | 컬럼 → 참조 | ON DELETE / ON UPDATE | 이유 |
|---|---|---|---|
| `fk_task_field_number_values__custom_field_definitions` | `(project_id, field_id, field_type)` → `custom_field_definitions(project_id, id, field_type)` | RESTRICT / RESTRICT | 필드가 같은 프로젝트 + 필드 타입 = 테이블 타입(필수 시나리오 5·13, 실측 1452/4025). 값이 있으면 필드 `field_type` 변경 차단(실측 1451) |
| `fk_task_field_number_values__tasks` | `(project_id, task_id)` → `tasks(project_id, id)` | RESTRICT / RESTRICT | 값의 Task 가 그 프로젝트의 것 |

- **CHECK**

| 이름 | 식 (서버가 정규화한 형태) | 의미 |
|---|---|---|
| `ck_task_field_number_values__field_type` | `field_type = 'NUMBER'` | 이 테이블의 타입 고정 — 위장 타입 삽입 차단(실측 4025) |

- **인덱스**

| 이름 | 컬럼 | 위한 조회 |
|---|---|---|
| `ix_task_field_number_values__project_id_field_id_field_type` | `(project_id, field_id, field_type)` | FK(→custom_field_definitions) 자식 + 필드별 값 조회 |
| `ix_task_field_number_values__project_id_task_id` | `(project_id, task_id)` | FK(→tasks) 자식 + 프로젝트 범위 Task 값 일괄 로드 |

- **비고**
  - MariaDB 는 소수부 10자리 이상을 **오류 없이 반올림**한다(Note 1265, strict 모드에서도 — 실측). 그래서 **D-021b**: 앱이 BigDecimal 로 파싱(double 경유 금지)해 **유효 숫자 15자리 이하·소수점 이하 9자리 이하**만 받는다(그 밖은 400 `VALIDATION_FAILED`, fieldErrors `OUT_OF_RANGE`) — JS double 왕복에서도 값이 보존된다. 정수부 30자리 이상은 DB 도 1264 로 거부.

### 2.24 `task_field_date_values`

- **목적**: DATE 필드 값.
- **소유 모듈**: `customfield` · **마이그레이션**: V6 · **version**: 없음 (값 변경 = Task 수정)

| 컬럼 | 타입 | NULL | 기본값 | 설명 |
|---|---|---|---|---|
| `task_id` | `UUID` | NOT NULL | — | 값을 가진 Task |
| `field_id` | `UUID` | NOT NULL | — | 필드 정의 |
| `project_id` | `UUID` | NOT NULL | — | Task·필드의 프로젝트 — 두 복합 FK 가 같은 값을 쓰므로 Task 와 필드가 같은 프로젝트임이 강제된다 |
| `field_type` | `VARCHAR(20)` `COLLATE utf8mb4_nopad_bin` | NOT NULL | `'DATE'` | 이 테이블의 고정 타입(DEFAULT + CHECK). `(project_id, field_id, field_type)` 복합 FK 로 필드 타입 일치 강제 — 앱은 생략 가능 |
| `date_value` | `DATE` | NOT NULL | — | 날짜 |

- **PK**: `(task_id, field_id)` — Task 당 필드 값 1개
- **FK**

| 이름 | 컬럼 → 참조 | ON DELETE / ON UPDATE | 이유 |
|---|---|---|---|
| `fk_task_field_date_values__custom_field_definitions` | `(project_id, field_id, field_type)` → `custom_field_definitions(project_id, id, field_type)` | RESTRICT / RESTRICT | 필드가 같은 프로젝트 + 필드 타입 = 테이블 타입(필수 시나리오 5·13, 실측 1452/4025). 값이 있으면 필드 `field_type` 변경 차단(실측 1451) |
| `fk_task_field_date_values__tasks` | `(project_id, task_id)` → `tasks(project_id, id)` | RESTRICT / RESTRICT | 값의 Task 가 그 프로젝트의 것 |

- **CHECK**

| 이름 | 식 (서버가 정규화한 형태) | 의미 |
|---|---|---|
| `ck_task_field_date_values__field_type` | `field_type = 'DATE'` | 이 테이블의 타입 고정 — 위장 타입 삽입 차단(실측 4025) |

- **인덱스**

| 이름 | 컬럼 | 위한 조회 |
|---|---|---|
| `ix_task_field_date_values__project_id_field_id_field_type` | `(project_id, field_id, field_type)` | FK(→custom_field_definitions) 자식 + 필드별 값 조회 |
| `ix_task_field_date_values__project_id_task_id` | `(project_id, task_id)` | FK(→tasks) 자식 + 프로젝트 범위 Task 값 일괄 로드 |


### 2.25 `task_field_datetime_values`

- **목적**: DATETIME 필드 값(UTC).
- **소유 모듈**: `customfield` · **마이그레이션**: V6 · **version**: 없음 (값 변경 = Task 수정)

| 컬럼 | 타입 | NULL | 기본값 | 설명 |
|---|---|---|---|---|
| `task_id` | `UUID` | NOT NULL | — | 값을 가진 Task |
| `field_id` | `UUID` | NOT NULL | — | 필드 정의 |
| `project_id` | `UUID` | NOT NULL | — | Task·필드의 프로젝트 — 두 복합 FK 가 같은 값을 쓰므로 Task 와 필드가 같은 프로젝트임이 강제된다 |
| `field_type` | `VARCHAR(20)` `COLLATE utf8mb4_nopad_bin` | NOT NULL | `'DATETIME'` | 이 테이블의 고정 타입(DEFAULT + CHECK). `(project_id, field_id, field_type)` 복합 FK 로 필드 타입 일치 강제 — 앱은 생략 가능 |
| `datetime_value` | `DATETIME(6)` | NOT NULL | — | UTC 시각 |

- **PK**: `(task_id, field_id)` — Task 당 필드 값 1개
- **FK**

| 이름 | 컬럼 → 참조 | ON DELETE / ON UPDATE | 이유 |
|---|---|---|---|
| `fk_task_field_datetime_values__custom_field_definitions` | `(project_id, field_id, field_type)` → `custom_field_definitions(project_id, id, field_type)` | RESTRICT / RESTRICT | 필드가 같은 프로젝트 + 필드 타입 = 테이블 타입(필수 시나리오 5·13, 실측 1452/4025). 값이 있으면 필드 `field_type` 변경 차단(실측 1451) |
| `fk_task_field_datetime_values__tasks` | `(project_id, task_id)` → `tasks(project_id, id)` | RESTRICT / RESTRICT | 값의 Task 가 그 프로젝트의 것 |

- **CHECK**

| 이름 | 식 (서버가 정규화한 형태) | 의미 |
|---|---|---|
| `ck_task_field_datetime_values__field_type` | `field_type = 'DATETIME'` | 이 테이블의 타입 고정 — 위장 타입 삽입 차단(실측 4025) |

- **인덱스**

| 이름 | 컬럼 | 위한 조회 |
|---|---|---|
| `ix_task_field_datetime_values__project_id_field_id_field_type` | `(project_id, field_id, field_type)` | FK(→custom_field_definitions) 자식 + 필드별 값 조회 |
| `ix_task_field_datetime_values__project_id_task_id` | `(project_id, task_id)` | FK(→tasks) 자식 + 프로젝트 범위 Task 값 일괄 로드 |


### 2.26 `task_field_boolean_values`

- **목적**: BOOLEAN 필드 값.
- **소유 모듈**: `customfield` · **마이그레이션**: V6 · **version**: 없음 (값 변경 = Task 수정)

| 컬럼 | 타입 | NULL | 기본값 | 설명 |
|---|---|---|---|---|
| `task_id` | `UUID` | NOT NULL | — | 값을 가진 Task |
| `field_id` | `UUID` | NOT NULL | — | 필드 정의 |
| `project_id` | `UUID` | NOT NULL | — | Task·필드의 프로젝트 — 두 복합 FK 가 같은 값을 쓰므로 Task 와 필드가 같은 프로젝트임이 강제된다 |
| `field_type` | `VARCHAR(20)` `COLLATE utf8mb4_nopad_bin` | NOT NULL | `'BOOLEAN'` | 이 테이블의 고정 타입(DEFAULT + CHECK). `(project_id, field_id, field_type)` 복합 FK 로 필드 타입 일치 강제 — 앱은 생략 가능 |
| `boolean_value` | `BOOLEAN` | NOT NULL | — | 0/1 |

- **PK**: `(task_id, field_id)` — Task 당 필드 값 1개
- **FK**

| 이름 | 컬럼 → 참조 | ON DELETE / ON UPDATE | 이유 |
|---|---|---|---|
| `fk_task_field_boolean_values__custom_field_definitions` | `(project_id, field_id, field_type)` → `custom_field_definitions(project_id, id, field_type)` | RESTRICT / RESTRICT | 필드가 같은 프로젝트 + 필드 타입 = 테이블 타입(필수 시나리오 5·13, 실측 1452/4025). 값이 있으면 필드 `field_type` 변경 차단(실측 1451) |
| `fk_task_field_boolean_values__tasks` | `(project_id, task_id)` → `tasks(project_id, id)` | RESTRICT / RESTRICT | 값의 Task 가 그 프로젝트의 것 |

- **CHECK**

| 이름 | 식 (서버가 정규화한 형태) | 의미 |
|---|---|---|
| `ck_task_field_boolean_values__boolean_value_bool` | `boolean_value in (0,1)` | BOOLEAN(TINYINT) 에 0/1 외 값 금지 — 없으면 7 같은 값도 저장된다(실측) |
| `ck_task_field_boolean_values__field_type` | `field_type = 'BOOLEAN'` | 이 테이블의 타입 고정 — 위장 타입 삽입 차단(실측 4025) |

- **인덱스**

| 이름 | 컬럼 | 위한 조회 |
|---|---|---|
| `ix_task_field_boolean_values__project_id_field_id_field_type` | `(project_id, field_id, field_type)` | FK(→custom_field_definitions) 자식 + 필드별 값 조회 |
| `ix_task_field_boolean_values__project_id_task_id` | `(project_id, task_id)` | FK(→tasks) 자식 + 프로젝트 범위 Task 값 일괄 로드 |

- **비고**
  - 행 없음 = 값 없음(미입력), `0` = false. 필수 BOOLEAN 필드는 행이 있어야 충족(앱).

### 2.27 `task_field_option_values`

- **목적**: SINGLE_SELECT 필드 값(옵션 1개).
- **소유 모듈**: `customfield` · **마이그레이션**: V6 · **version**: 없음 (값 변경 = Task 수정)

| 컬럼 | 타입 | NULL | 기본값 | 설명 |
|---|---|---|---|---|
| `task_id` | `UUID` | NOT NULL | — | 값을 가진 Task |
| `field_id` | `UUID` | NOT NULL | — | 필드 정의 |
| `project_id` | `UUID` | NOT NULL | — | Task·필드의 프로젝트 — 두 복합 FK 가 같은 값을 쓰므로 Task 와 필드가 같은 프로젝트임이 강제된다 |
| `field_type` | `VARCHAR(20)` `COLLATE utf8mb4_nopad_bin` | NOT NULL | `'SINGLE_SELECT'` | 이 테이블의 고정 타입(DEFAULT + CHECK). `(project_id, field_id, field_type)` 복합 FK 로 필드 타입 일치 강제 — 앱은 생략 가능 |
| `option_id` | `UUID` | NOT NULL | — | 선택된 옵션(이 필드의 옵션) |

- **PK**: `(task_id, field_id)` — Task 당 필드 값 1개
- **FK**

| 이름 | 컬럼 → 참조 | ON DELETE / ON UPDATE | 이유 |
|---|---|---|---|
| `fk_task_field_option_values__custom_field_definitions` | `(project_id, field_id, field_type)` → `custom_field_definitions(project_id, id, field_type)` | RESTRICT / RESTRICT | 필드가 같은 프로젝트 + 필드 타입 = 테이블 타입(필수 시나리오 5·13, 실측 1452/4025). 값이 있으면 필드 `field_type` 변경 차단(실측 1451) |
| `fk_task_field_option_values__custom_field_options` | `(field_id, option_id)` → `custom_field_options(field_id, id)` | RESTRICT / RESTRICT | 옵션이 그 필드의 것(실측: 다른 필드 옵션 1452) |
| `fk_task_field_option_values__tasks` | `(project_id, task_id)` → `tasks(project_id, id)` | RESTRICT / RESTRICT | 값의 Task 가 그 프로젝트의 것 |

- **CHECK**

| 이름 | 식 (서버가 정규화한 형태) | 의미 |
|---|---|---|
| `ck_task_field_option_values__field_type` | `field_type = 'SINGLE_SELECT'` | 이 테이블의 타입 고정 — 위장 타입 삽입 차단(실측 4025) |

- **인덱스**

| 이름 | 컬럼 | 위한 조회 |
|---|---|---|
| `ix_task_field_option_values__field_id_option_id` | `(field_id, option_id)` | FK(→custom_field_options) 자식 + 옵션 사용 여부 확인 |
| `ix_task_field_option_values__project_id_field_id_field_type` | `(project_id, field_id, field_type)` | FK(→custom_field_definitions) 자식 + 필드별 값 조회 |
| `ix_task_field_option_values__project_id_task_id` | `(project_id, task_id)` | FK(→tasks) 자식 + 프로젝트 범위 Task 값 일괄 로드 |


### 2.28 `task_field_multi_option_values`

- **목적**: MULTI_SELECT 필드 값 — 선택한 옵션 1개당 1행.
- **소유 모듈**: `customfield` · **마이그레이션**: V6 · **version**: 없음 (값 변경 = Task 수정)

| 컬럼 | 타입 | NULL | 기본값 | 설명 |
|---|---|---|---|---|
| `task_id` | `UUID` | NOT NULL | — | 값을 가진 Task |
| `field_id` | `UUID` | NOT NULL | — | 필드 정의 |
| `project_id` | `UUID` | NOT NULL | — | Task·필드의 프로젝트 — 두 복합 FK 가 같은 값을 쓰므로 Task 와 필드가 같은 프로젝트임이 강제된다 |
| `field_type` | `VARCHAR(20)` `COLLATE utf8mb4_nopad_bin` | NOT NULL | `'MULTI_SELECT'` | 이 테이블의 고정 타입(DEFAULT + CHECK). `(project_id, field_id, field_type)` 복합 FK 로 필드 타입 일치 강제 — 앱은 생략 가능 |
| `option_id` | `UUID` | NOT NULL | — | 선택된 옵션 하나(1행 = 1옵션) |

- **PK**: `(task_id, field_id, option_id)` — 같은 옵션 중복 선택 금지
- **FK**

| 이름 | 컬럼 → 참조 | ON DELETE / ON UPDATE | 이유 |
|---|---|---|---|
| `fk_task_field_multi_option_values__custom_field_definitions` | `(project_id, field_id, field_type)` → `custom_field_definitions(project_id, id, field_type)` | RESTRICT / RESTRICT | 필드가 같은 프로젝트 + 필드 타입 = 테이블 타입(필수 시나리오 5·13, 실측 1452/4025). 값이 있으면 필드 `field_type` 변경 차단(실측 1451) |
| `fk_task_field_multi_option_values__custom_field_options` | `(field_id, option_id)` → `custom_field_options(field_id, id)` | RESTRICT / RESTRICT | 옵션이 그 필드의 것(실측 1452) |
| `fk_task_field_multi_option_values__tasks` | `(project_id, task_id)` → `tasks(project_id, id)` | RESTRICT / RESTRICT | 값의 Task 가 그 프로젝트의 것 |

- **CHECK**

| 이름 | 식 (서버가 정규화한 형태) | 의미 |
|---|---|---|
| `ck_task_field_multi_option_values__field_type` | `field_type = 'MULTI_SELECT'` | 이 테이블의 타입 고정 — 위장 타입 삽입 차단(실측 4025) |

- **인덱스**

| 이름 | 컬럼 | 위한 조회 |
|---|---|---|
| `ix_task_field_multi_option_values__field_id_option_id` | `(field_id, option_id)` | FK(→custom_field_options) 자식 + 옵션 사용 여부 확인 |
| `ix_task_field_multi_option_values__project_field_field_type` | `(project_id, field_id, field_type)` | FK(→custom_field_definitions) 자식 + 필드별 값 조회 (64자 초과로 축약된 이름 — §1.4) |
| `ix_task_field_multi_option_values__project_id_task_id` | `(project_id, task_id)` | FK(→tasks) 자식 + 프로젝트 범위 Task 값 일괄 로드 |

- **비고**
  - 선택 개수 ≤ 50(D-021)은 앱. 교체는 해당 `(task_id, field_id)` 행 삭제 후 삽입.
  - FK 자식 인덱스 이름이 64자를 넘어 이름 규칙의 축약 규칙(§1.4)을 적용했다: `ix_task_field_multi_option_values__project_field_field_type`.

### 2.29 `task_field_user_values`

- **목적**: USER 필드 값(단일 사용자, 그 프로젝트 구성원).
- **소유 모듈**: `customfield` · **마이그레이션**: V6 · **version**: 없음 (값 변경 = Task 수정)

| 컬럼 | 타입 | NULL | 기본값 | 설명 |
|---|---|---|---|---|
| `task_id` | `UUID` | NOT NULL | — | 값을 가진 Task |
| `field_id` | `UUID` | NOT NULL | — | 필드 정의 |
| `project_id` | `UUID` | NOT NULL | — | Task·필드의 프로젝트 — 두 복합 FK 가 같은 값을 쓰므로 Task 와 필드가 같은 프로젝트임이 강제된다 |
| `field_type` | `VARCHAR(20)` `COLLATE utf8mb4_nopad_bin` | NOT NULL | `'USER'` | 이 테이블의 고정 타입(DEFAULT + CHECK). `(project_id, field_id, field_type)` 복합 FK 로 필드 타입 일치 강제 — 앱은 생략 가능 |
| `user_id` | `UUID` | NOT NULL | — | 선택된 사용자(이 프로젝트 구성원) |

- **PK**: `(task_id, field_id)` — Task 당 필드 값 1개
- **FK**

| 이름 | 컬럼 → 참조 | ON DELETE / ON UPDATE | 이유 |
|---|---|---|---|
| `fk_task_field_user_values__custom_field_definitions` | `(project_id, field_id, field_type)` → `custom_field_definitions(project_id, id, field_type)` | RESTRICT / RESTRICT | 필드가 같은 프로젝트 + 필드 타입 = 테이블 타입(필수 시나리오 5·13, 실측 1452/4025). 값이 있으면 필드 `field_type` 변경 차단(실측 1451) |
| `fk_task_field_user_values__project_members` | `(project_id, user_id)` → `project_members(project_id, user_id)` | RESTRICT / RESTRICT | USER 값은 프로젝트 구성원(실측 1452) — 구성원 제거 전 앱이 삭제(D-019a 보강) |
| `fk_task_field_user_values__tasks` | `(project_id, task_id)` → `tasks(project_id, id)` | RESTRICT / RESTRICT | 값의 Task 가 그 프로젝트의 것 |

- **CHECK**

| 이름 | 식 (서버가 정규화한 형태) | 의미 |
|---|---|---|
| `ck_task_field_user_values__field_type` | `field_type = 'USER'` | 이 테이블의 타입 고정 — 위장 타입 삽입 차단(실측 4025) |

- **인덱스**

| 이름 | 컬럼 | 위한 조회 |
|---|---|---|
| `ix_task_field_user_values__project_id_field_id_field_type` | `(project_id, field_id, field_type)` | FK(→custom_field_definitions) 자식 + 필드별 값 조회 |
| `ix_task_field_user_values__project_id_task_id` | `(project_id, task_id)` | FK(→tasks) 자식 + 프로젝트 범위 Task 값 일괄 로드 |
| `ix_task_field_user_values__project_id_user_id` | `(project_id, user_id)` | FK(→project_members) 자식 + 구성원 제거 시 정리 대상(D-019a 보강) |

- **비고**
  - **D-019a 보강**: 구성원을 제거하려면 그 사람을 가리키는 USER 필드 값도 먼저 지워야 한다(`fk_task_field_user_values__project_members`, RESTRICT — 실측). 이 단계는 D-041 P-03 으로 결정 로그와 계약(`removeProjectMember`·`removeWorkspaceMember`)의 정리 절차에 들어갔다(`erd-v1.md` §6.3).

### 2.30 `milestones`

- **목적**: 프로젝트 마일스톤(D-023).
- **소유 모듈**: `milestone` · **마이그레이션**: V7 · **version**: 있음 (D-009)

| 컬럼 | 타입 | NULL | 기본값 | 설명 |
|---|---|---|---|---|
| `id` | `UUID` | NOT NULL | — | PK. UUIDv7 — 애플리케이션 생성(D-006). DB 기본값 없음 |
| `project_id` | `UUID` | NOT NULL | — | 프로젝트 |
| `name` | `VARCHAR(100)` | NOT NULL | — | 이름(≤100자) |
| `description` | `VARCHAR(2000)` | NULL | NULL | 설명(≤2,000자) |
| `due_date` | `DATE` | NOT NULL | — | 목표일(필수 — 계약 `Milestone.dueDate` 와 일치) |
| `status` | `VARCHAR(10)` `COLLATE utf8mb4_nopad_bin` | NOT NULL | `'OPEN'` | `OPEN`/`COMPLETED`(D-023) |
| `archived_at` | `DATETIME(6)` | NULL | NULL | 보관 시각 |
| `version` | `BIGINT` | NOT NULL | `0` | 낙관적 잠금(D-009): `UPDATE … SET version = version + 1 WHERE id = ? AND version = ?` |
| `created_at` | `DATETIME(6)` | NOT NULL | — | 생성 시각(UTC, 앱 `Clock`) — DB 기본값 없음(§1.6) |
| `updated_at` | `DATETIME(6)` | NOT NULL | — | 마지막 수정 시각(UTC, 앱 `Clock`) |

- **PK**: `(id)`
- **FK**

| 이름 | 컬럼 → 참조 | ON DELETE / ON UPDATE | 이유 |
|---|---|---|---|
| `fk_milestones__projects` | `(project_id)` → `projects(id)` | RESTRICT / RESTRICT | 프로젝트는 삭제하지 않는다 |

- **UNIQUE**

| 이름 | 컬럼 | 목적 |
|---|---|---|
| `uq_milestones__project_id_id` | `(project_id, id)` | `milestone_tasks` 복합 FK 참조 키 + FK(project_id) 자식 + 프로젝트 마일스톤 목록 |

- **CHECK**

| 이름 | 식 (서버가 정규화한 형태) | 의미 |
|---|---|---|
| `ck_milestones__name_not_blank` | `char_length(trim(name)) > 0` | 공백만 있는 값 금지(앱은 유니코드 공백까지 검증) |
| `ck_milestones__status` | `status in ('OPEN','COMPLETED')` | 허용 코드 목록 — 컬럼이 `utf8mb4_nopad_bin` 이라 소문자·끝 공백 위장도 거부(테스트 INV-32·nopad) · 목록 = 계약 `MilestoneStatus`(`ContractEnumAlignmentTest`) |

- **비고**
  - `due_date` 는 필수다 — 마일스톤은 날짜 표지이고 타임라인에 그려야 한다(계약 `Milestone.dueDate` 도 필수, 일치). 새 마일스톤은 항상 `OPEN` 으로 시작한다(D-048 A-18 — 생성 요청에 `status` 없음). 프로젝트당 활성 마일스톤 500개 상한은 앱(§1.13).
  - 물리 삭제하지 않는다(보관).

### 2.31 `milestone_tasks`

- **목적**: 마일스톤–Task 연결(D-023). Task 당 마일스톤 최대 1개.
- **소유 모듈**: `milestone` · **마이그레이션**: V7 · **version**: 없음 (연결·해제만)

| 컬럼 | 타입 | NULL | 기본값 | 설명 |
|---|---|---|---|---|
| `task_id` | `UUID` | NOT NULL | — | 연결된 Task(PK — Task 당 1개) |
| `milestone_id` | `UUID` | NOT NULL | — | 마일스톤 |
| `project_id` | `UUID` | NOT NULL | — | 둘의 프로젝트 — 복합 FK 용 사본 |
| `created_at` | `DATETIME(6)` | NOT NULL | — | 연결 시각 |

- **PK**: `(task_id)` — = D-023 의 `UNIQUE(task_id)`: Task 당 마일스톤 최대 1개
- **FK**

| 이름 | 컬럼 → 참조 | ON DELETE / ON UPDATE | 이유 |
|---|---|---|---|
| `fk_milestone_tasks__milestones` | `(project_id, milestone_id)` → `milestones(project_id, id)` | RESTRICT / RESTRICT | 마일스톤이 같은 프로젝트(D-023, 실측 1452) |
| `fk_milestone_tasks__tasks` | `(project_id, task_id)` → `tasks(project_id, id)` | RESTRICT / RESTRICT | Task 가 같은 프로젝트 |

- **인덱스**

| 이름 | 컬럼 | 위한 조회 |
|---|---|---|
| `ix_milestone_tasks__project_id_milestone_id` | `(project_id, milestone_id)` | FK 자식 + 마일스톤의 Task 목록·진행률 |
| `ix_milestone_tasks__project_id_task_id` | `(project_id, task_id)` | FK(→tasks) 자식 인덱스 |

- **비고**
  - 연결 변경 = 행 UPDATE 대신 삭제 후 삽입(또는 `milestone_id` UPDATE — FK 가 같은 프로젝트를 다시 검사). 보관된 Task 의 연결 변경 금지는 앱(409 `TASK_ARCHIVED`).

### 2.32 `task_comments`

- **목적**: Task 댓글과 한 단계 대댓글(D-024).
- **소유 모듈**: `collaboration` · **마이그레이션**: V8 · **version**: 있음 (D-009)

| 컬럼 | 타입 | NULL | 기본값 | 설명 |
|---|---|---|---|---|
| `id` | `UUID` | NOT NULL | — | PK. UUIDv7 — 애플리케이션 생성(D-006). DB 기본값 없음 |
| `task_id` | `UUID` | NOT NULL | — | 대상 Task |
| `parent_comment_id` | `UUID` | NULL | NULL | 대댓글이면 부모 댓글(같은 Task). 부모가 최상위인지는 앱(D-024) |
| `author_id` | `UUID` | NOT NULL | — | 작성자(수정은 작성자만 — D-013) |
| `body` | `TEXT` | NULL | NULL | 본문(일반 텍스트 1~10,000자, D-024). **삭제하면 NULL 로 지운다**(D-046 — 지운 내용이 DB 에 남지 않게). 삭제 여부와의 일치는 CHECK(D-048 A-01) |
| `edited_at` | `DATETIME(6)` | NULL | NULL | 본문 수정 시각(NULL = 수정 안 함) |
| `deleted_at` | `DATETIME(6)` | NULL | NULL | 소프트 삭제 시각 |
| `deleted_by` | `UUID` | NULL | NULL | 삭제한 사용자(작성자 또는 MANAGER) |
| `version` | `BIGINT` | NOT NULL | `0` | 낙관적 잠금(D-009): `UPDATE … SET version = version + 1 WHERE id = ? AND version = ?` |
| `created_at` | `DATETIME(6)` | NOT NULL | — | 생성 시각(UTC, 앱 `Clock`) — DB 기본값 없음(§1.6) |
| `updated_at` | `DATETIME(6)` | NOT NULL | — | 마지막 수정 시각(UTC, 앱 `Clock`) |

- **PK**: `(id)`
- **FK**

| 이름 | 컬럼 → 참조 | ON DELETE / ON UPDATE | 이유 |
|---|---|---|---|
| `fk_task_comments__tasks` | `(task_id)` → `tasks(id)` | RESTRICT / RESTRICT | Task 는 물리 삭제하지 않는다 |
| `fk_task_comments__task_comments__parent` | `(task_id, parent_comment_id)` → `task_comments(task_id, id)` | RESTRICT / RESTRICT | 부모 댓글은 같은 Task(D-024, 실측 1452). 댓글은 소프트 삭제라 부모 행이 사라지지 않는다 |
| `fk_task_comments__users__author` | `(author_id)` → `users(id)` | RESTRICT / RESTRICT | 사용자는 MVP 에서 물리 삭제하지 않는다 — RESTRICT 는 실수로 인한 삭제를 막는 안전망 |
| `fk_task_comments__users__deleted_by` | `(deleted_by)` → `users(id)` | RESTRICT / RESTRICT | 사용자는 MVP 에서 물리 삭제하지 않는다 — RESTRICT 는 실수로 인한 삭제를 막는 안전망 |

- **UNIQUE**

| 이름 | 컬럼 | 목적 |
|---|---|---|
| `uq_task_comments__task_id_id` | `(task_id, id)` | 대댓글·첨부·알림의 `(task_id, comment_id)` 복합 FK 참조 키 |

- **CHECK**

| 이름 | 식 (서버가 정규화한 형태) | 의미 |
|---|---|---|
| `ck_task_comments__body_matches_deleted` | `deleted_at is null and body is not null and char_length(body) between 1 and 10000 or deleted_at is not null and body is null` | 삭제되지 않은 댓글은 본문 1~10,000자, 삭제된 댓글은 본문 NULL(D-046·D-048 A-01, 테스트 INV-34·INV-42). `body is not null` 이 있어야 살아 있는 댓글의 NULL 본문이 거부된다 — CHECK 는 UNKNOWN 을 통과시킨다(실측, 비고) |
| `ck_task_comments__deleted_pair` | `deleted_at is null = (deleted_by is null)` | `deleted_at`·`deleted_by` 함께 설정/해제 |
| `ck_task_comments__not_own_parent` | `parent_comment_id is null or parent_comment_id <> id` | 자기 자신 참조 금지 |

- **인덱스**

| 이름 | 컬럼 | 위한 조회 |
|---|---|---|
| `ix_task_comments__author_id` | `(author_id)` | FK 자식 인덱스 |
| `ix_task_comments__deleted_by` | `(deleted_by)` | FK 자식 인덱스 |
| `ix_task_comments__task_id_parent_comment_id_created_at` | `(task_id, parent_comment_id, created_at)` | 댓글 스레드: 최상위 댓글 페이지(`parent_comment_id IS NULL ORDER BY created_at`) + 부모별 대댓글 + FK(task)·FK(부모) 자식 |

- **비고**
  - '부모 댓글은 최상위'(깊이 1)는 D-024 대로 **앱 검사 + 테스트**다. 댓글은 생성 후 부모를 바꾸지 않으므로 생성 시점 검사로 충분하다(Task 계층과 달리 DB 가드를 두지 않은 이유).
  - **소프트 삭제 + 본문 삭제(D-024·D-046)**: 한 UPDATE 로 `deleted_at`·`deleted_by` 를 설정하고 `body = NULL` 로 본문을 지운다 — 행은 남아 대댓글 구조를 지키고(API 는 자리 표시 `deleted=true`·`body=null`), 사용자가 지운 내용(민감정보 포함)은 DB 에 남지 않는다. CHECK `ck_task_comments__body_matches_deleted` 가 '삭제됨 ⇔ 본문 NULL' 을 강제해 본문을 지우지 않은 삭제·삭제된 댓글의 본문 되살리기·본문 없는 복구를 거부한다(테스트 INV-42). 그 댓글의 첨부도 같은 트랜잭션에서 소프트 삭제한다(앱). 삭제 사실을 어디에 기록하더라도 본문은 남기지 않는다(D-046·FR-205 — 현재 감사 목록(§2.5)·활동 유형에는 댓글 삭제가 없다). 수정 전 본문의 이력은 두지 않는다(`edited_at` 만).
  - **CHECK 식과 결정 로그의 차이**: D-048 A-01 의 식 `(deleted_at IS NULL AND char_length(body) BETWEEN 1 AND 10000) OR (deleted_at IS NOT NULL AND body IS NULL)` 은 살아 있는 댓글의 `body = NULL` 을 **통과시킨다** — `char_length(NULL)` 이 NULL 이라 식 전체가 UNKNOWN 이 되고, CHECK 는 UNKNOWN 을 위반으로 보지 않는다(실측 12.3.3 — 부록 A.2 E16, §1.14). 그래서 첫 항에 `body IS NOT NULL` 을 더했다(결정의 의도 그대로, 구멍만 막음). 결정 로그 식으로 일부러 되돌리면 INV-42 가 실패함을 확인했다(§6.3 회차 E). 결정 로그 문구 보정 제안은 §7.4 X-04.
  - 최상위 댓글당 대댓글 500개(삭제된 대댓글 포함, D-049) 상한은 앱(§1.13).
  - 본문은 일반 텍스트 — 프런트는 HTML 로 렌더링하지 않는다(D-024).

### 2.33 `attachments`

- **목적**: 첨부 메타데이터(D-025). 바이너리는 `FileStorage` 포트가 `storage_key` 로 저장한다.
- **소유 모듈**: `attachment` · **마이그레이션**: V8 · **version**: 없음 (소프트 삭제만)

| 컬럼 | 타입 | NULL | 기본값 | 설명 |
|---|---|---|---|---|
| `id` | `UUID` | NOT NULL | — | PK. UUIDv7 — 애플리케이션 생성(D-006). DB 기본값 없음 |
| `task_id` | `UUID` | NOT NULL | — | 소속 Task(댓글 첨부도 그 Task) |
| `comment_id` | `UUID` | NULL | NULL | 댓글 첨부면 그 댓글(같은 Task — D-025) |
| `uploaded_by` | `UUID` | NOT NULL | — | 업로드한 사용자 — API `uploadedBy`(UserSummary) |
| `file_name` | `VARCHAR(255)` | NOT NULL | — | 사용자 원본 파일명(표시·`Content-Disposition` 용) — API `fileName`. 저장 경로에 쓰지 않는다 |
| `storage_key` | `VARCHAR(255)` `COLLATE utf8mb4_nopad_bin` | NOT NULL | — | 서버가 만든 저장 키(상대 경로). API 비노출 |
| `content_type` | `VARCHAR(255)` `COLLATE utf8mb4_nopad_bin` | NOT NULL | — | 바이트로 판별한 MIME(소문자, 매개변수 없음 — 클라이언트 값 불신, D-025) |
| `size_bytes` | `BIGINT` | NOT NULL | — | 크기(바이트) ≥ 1 — 빈 파일 거부(D-048 A-20, 계약 `sizeBytes` minimum 1). 상한(20MB)은 앱 설정 |
| `sha256` | `BINARY(32)` | NOT NULL | — | 내용 SHA-256(32바이트) — 무결성 확인·향후 중복 판별 |
| `deleted_at` | `DATETIME(6)` | NULL | NULL | 소프트 삭제 시각(D-025) |
| `deleted_by` | `UUID` | NULL | NULL | 삭제한 사용자 |
| `created_at` | `DATETIME(6)` | NOT NULL | — | 업로드 시각 |

- **PK**: `(id)`
- **FK**

| 이름 | 컬럼 → 참조 | ON DELETE / ON UPDATE | 이유 |
|---|---|---|---|
| `fk_attachments__tasks` | `(task_id)` → `tasks(id)` | RESTRICT / RESTRICT | Task 는 물리 삭제하지 않는다 |
| `fk_attachments__task_comments` | `(task_id, comment_id)` → `task_comments(task_id, id)` | RESTRICT / RESTRICT | 댓글 첨부는 같은 Task(D-025, 실측 1452). `comment_id` NULL 이면 Task 첨부 |
| `fk_attachments__users__deleted_by` | `(deleted_by)` → `users(id)` | RESTRICT / RESTRICT | 사용자는 MVP 에서 물리 삭제하지 않는다 — RESTRICT 는 실수로 인한 삭제를 막는 안전망 |
| `fk_attachments__users__uploaded_by` | `(uploaded_by)` → `users(id)` | RESTRICT / RESTRICT | 사용자는 MVP 에서 물리 삭제하지 않는다 — RESTRICT 는 실수로 인한 삭제를 막는 안전망 |

- **UNIQUE**

| 이름 | 컬럼 | 목적 |
|---|---|---|
| `uq_attachments__storage_key` | `(storage_key)` | 저장 키 충돌 방지 |

- **CHECK**

| 이름 | 식 (서버가 정규화한 형태) | 의미 |
|---|---|---|
| `ck_attachments__content_type_format` | `content_type regexp '^[a-z0-9][a-z0-9.+-]*/[a-z0-9][a-z0-9.+-]*$'` | `type/subtype` 소문자, 매개변수 없음 |
| `ck_attachments__deleted_pair` | `deleted_at is null = (deleted_by is null)` | `deleted_at`·`deleted_by` 함께 설정/해제 |
| `ck_attachments__file_name_not_blank` | `char_length(trim(file_name)) > 0` | 공백만 있는 값 금지(앱은 유니코드 공백까지 검증) |
| `ck_attachments__size_positive` | `size_bytes > 0` | 빈 파일 거부 — 1바이트 이상(D-048 A-20, 계약 `sizeBytes` minimum 1, 테스트 INV-43) |
| `ck_attachments__storage_key_format` | `storage_key regexp '^[a-z0-9][a-z0-9/._-]*$' and storage_key  not like '%..%'` | 경로 탐색 방어: 소문자·숫자·`/._-` 만, `..` 금지, 절대 경로 금지(실측 4025) |

- **인덱스**

| 이름 | 컬럼 | 위한 조회 |
|---|---|---|
| `ix_attachments__deleted_by` | `(deleted_by)` | FK 자식 인덱스 |
| `ix_attachments__task_id_comment_id_created_at` | `(task_id, comment_id, created_at)` | Task 첨부 목록(`comment_id IS NULL`)·댓글별 첨부 + FK(task)·FK(comment) 자식 |
| `ix_attachments__uploaded_by` | `(uploaded_by)` | FK 자식 인덱스 |

- **비고**
  - 권한은 소속 Task 의 프로젝트 권한(D-013·D-025). 미리보기·다운로드 모두 이 행을 읽어 Task → 프로젝트 권한을 검사한다.
  - `storage_key` 는 서버가 만든 상대 경로(예: `2026/10/<uuid>`)이고 CHECK 가 `..`·절대 경로·대문자·공백을 거부한다(경로 탐색 방어의 최후 방어선 — 실측). 사용자 파일명은 경로에 쓰지 않는다.
  - 허용 형식 목록(D-025)은 앱 정책이고 CHECK 는 MIME 형식만 본다. 물리 파일 정리는 P2.
  - 빈 파일(0바이트)은 앱이 400 으로 먼저 거부하고 `ck_attachments__size_positive` 가 최후 방어선이다(D-048 A-20, 테스트 INV-43). 파일명 정규화(NFC, 경로 구분자·제어 문자 제거, 앞뒤 공백 제거, 255자 초과 시 확장자를 보존해 자름)는 앱 — DB 는 '공백만은 아님' 만 본다. Task 첨부 100개(댓글 첨부 포함)·댓글 첨부 10개 상한은 앱(D-048 A-23, §1.13).

### 2.34 `notifications`

- **목적**: 인앱 알림(D-026). 폴링으로 전달한다.
- **소유 모듈**: `notification` · **마이그레이션**: V9 · **version**: 없음 (`read_at` 만 갱신)

| 컬럼 | 타입 | NULL | 기본값 | 설명 |
|---|---|---|---|---|
| `id` | `UUID` | NOT NULL | — | PK. UUIDv7 — 애플리케이션 생성(D-006). DB 기본값 없음 |
| `recipient_id` | `UUID` | NOT NULL | — | 수신자 |
| `type` | `VARCHAR(30)` `COLLATE utf8mb4_nopad_bin` | NOT NULL | — | 알림 유형 5종(D-026) |
| `actor_id` | `UUID` | NULL | NULL | 행위자(스케줄러 생성이면 NULL) |
| `project_id` | `UUID` | NULL | NULL | 관련 프로젝트 |
| `task_id` | `UUID` | NULL | NULL | 관련 Task |
| `comment_id` | `UUID` | NULL | NULL | 관련 댓글 |
| `dedupe_key` | `VARCHAR(200)` `COLLATE utf8mb4_nopad_bin` | NOT NULL | — | 중복 방지 키 — `UNIQUE(recipient_id, dedupe_key)`. API 비노출 |
| `created_at` | `DATETIME(6)` | NOT NULL | — | 생성 시각 |
| `read_at` | `DATETIME(6)` | NULL | NULL | 읽은 시각(NULL = 안 읽음) |

- **PK**: `(id)`
- **FK**

| 이름 | 컬럼 → 참조 | ON DELETE / ON UPDATE | 이유 |
|---|---|---|---|
| `fk_notifications__projects` | `(project_id)` → `projects(id)` | RESTRICT / RESTRICT | 프로젝트는 삭제하지 않는다 |
| `fk_notifications__tasks` | `(project_id, task_id)` → `tasks(project_id, id)` | RESTRICT / RESTRICT | 알림의 Task 가 그 프로젝트의 것(실측 1452) |
| `fk_notifications__task_comments` | `(task_id, comment_id)` → `task_comments(task_id, id)` | RESTRICT / RESTRICT | 알림의 댓글이 그 Task 의 것(실측 1452) |
| `fk_notifications__users__actor` | `(actor_id)` → `users(id)` | RESTRICT / RESTRICT | 사용자는 MVP 에서 물리 삭제하지 않는다 — RESTRICT 는 실수로 인한 삭제를 막는 안전망 |
| `fk_notifications__users__recipient` | `(recipient_id)` → `users(id)` | RESTRICT / RESTRICT | 사용자는 MVP 에서 물리 삭제하지 않는다 — RESTRICT 는 실수로 인한 삭제를 막는 안전망 |

- **UNIQUE**

| 이름 | 컬럼 | 목적 |
|---|---|---|
| `uq_notifications__recipient_id_dedupe_key` | `(recipient_id, dedupe_key)` | 중복 생성 방지(D-026, 스케줄러 멱등) + FK(recipient) 자식 |

- **CHECK**

| 이름 | 식 (서버가 정규화한 형태) | 의미 |
|---|---|---|
| `ck_notifications__comment_requires_task` | `comment_id is null or task_id is not null` | 위와 같은 이유(댓글 ↔ Task) |
| `ck_notifications__comment_types_have_comment` | `type not in ('TASK_COMMENTED','COMMENT_REPLIED') or comment_id is not null` | 댓글 알림은 댓글 필수 |
| `ck_notifications__dedupe_key_not_blank` | `char_length(dedupe_key) > 0` | 빈 키 금지 |
| `ck_notifications__task_requires_project` | `task_id is null or project_id is not null` | 복합 FK 는 `project_id` 가 NULL 이면 검사를 건너뛰므로(MATCH SIMPLE) 짝을 CHECK 로 강제 |
| `ck_notifications__task_types_have_task` | `type not in ('TASK_ASSIGNED','TASK_COMMENTED','COMMENT_REPLIED','TASK_DUE_SOON','TASK_OVERDUE') or task_id is not null` | MVP 5개 유형은 모두 Task 필수 |
| `ck_notifications__type` | `type in ('TASK_ASSIGNED','TASK_COMMENTED','COMMENT_REPLIED','TASK_DUE_SOON','TASK_OVERDUE')` | 허용 코드 목록 — 컬럼이 `utf8mb4_nopad_bin` 이라 소문자·끝 공백 위장도 거부(테스트 INV-32·nopad) · 목록 = 계약 `NotificationType`(`ContractEnumAlignmentTest`) |

- **인덱스**

| 이름 | 컬럼 | 위한 조회 |
|---|---|---|
| `ix_notifications__actor_id` | `(actor_id)` | FK 자식 인덱스 |
| `ix_notifications__project_id_task_id` | `(project_id, task_id)` | FK(→tasks)·FK(→projects) 자식 인덱스 |
| `ix_notifications__recipient_id_created_at` | `(recipient_id, created_at)` | 전체 알림 최신순 페이지(실측: filesort 없음) |
| `ix_notifications__recipient_id_read_at_created_at` | `(recipient_id, read_at, created_at)` | 안 읽은 알림 목록(최신순)·안 읽은 수·모두 읽음 처리(ref, 커버링 — 실측) |
| `ix_notifications__task_id_comment_id` | `(task_id, comment_id)` | FK(→task_comments) 자식 인덱스 |

- **비고**
  - `dedupe_key` 는 NOT NULL 로 정했다 — NULL 은 UNIQUE 에서 중복이 허용되므로(실측) NULL 이면 중복 방지가 무력화된다. 예: `task_assigned:<taskId>:<activityId>`(D-052·D-073), `commented:<commentId>`, `replied:<commentId>`, `due_soon:<taskId>:<dueDate>`, `overdue:<taskId>:<dueDate>`.
  - 원 변경과 같은 트랜잭션에서 만든다(D-026). 스케줄러는 `INSERT … ON DUPLICATE KEY UPDATE id = id`(또는 `INSERT IGNORE` 대신 1062 처리)로 멱등하게 넣는다 — `INSERT IGNORE` 는 다른 오류까지 경고로 바꾸므로 쓰지 않는다.
  - 수신자가 나중에 프로젝트 접근 권한을 잃어도 알림 행은 지우지 않는다(FK 는 권한을 모름) — 목록·미읽음 수는 **현재 접근 가능한 프로젝트의 알림만** 센다(조회에서 제외 — D-046, ADR-012).
  - 보존 기간 정리는 P2.

### 2.35 `wiki_pages`

- **목적**: 워크스페이스마다 하나인 위키의 페이지 트리와 본문(D-123·D-124, ADR-013 §3.2·§3.3). 본문은 서버가 허용 목록으로 검증한 TipTap/ProseMirror JSON 의 정규형이다.
- **소유 모듈**: `wiki` · **마이그레이션**: V10(카드 W3) · **version**: 있음(제목·본문 편집 — D-009, 이동은 올리지 않는다)

| 컬럼 | 타입 | NULL | 기본값 | 설명 |
|---|---|---|---|---|
| `id` | `UUID` | NOT NULL | — | PK. UUIDv7 — 애플리케이션 생성(D-006). DB 기본값 없음 |
| `workspace_id` | `UUID` | NOT NULL | — | 소속 워크스페이스(TEAM·PERSONAL) — 위키는 프로젝트에 속하지 않는다 |
| `parent_id` | `UUID` | NULL | NULL | 부모 페이지(같은 워크스페이스), NULL = 루트 |
| `position` | `int(11)` | NOT NULL | — | 형제 안의 빽빽한 순서 0..n−1 — 생성·이동 때 형제를 다시 매긴다(ADR-013 §3.3) |
| `title` | `VARCHAR(200)` | NOT NULL | — | 제목 — 앱이 앞뒤 공백(유니코드)을 걷고 1~200 코드 포인트·제어 문자 없음을 본다(`WikiTitles`, FR-350) |
| `content` | `MEDIUMTEXT` | NOT NULL | — | 본문 — 정규형 문서 JSON(≤ 1,048,576 UTF-8 바이트). **DB 기본값 없음** — 빈 문서 `{"type":"doc","content":[{"type":"paragraph"}]}` 는 서버가 만들 때 쓴다(W4, 계약 `createWikiPage`). `JSON` 별칭이 아니라 `MEDIUMTEXT` + 이름 있는 CHECK 다 — 별칭은 `LONGTEXT … utf8mb4_bin` 이 되어 크기·콜레이션 규칙을 벗어난다(§1.3) |
| `content_schema` | `smallint(6)` | NOT NULL | `1` | 본문 형식 판(허용 목록 표 — ADR-013 §3.5). 노드를 더하면 앱이 올린다(§7 의 이전 표지) |
| `created_by` | `UUID` | NOT NULL | — | 만든 사용자 — 휴지통 보내기 권한(만든 사람 또는 ADMIN 이상 — ADR-013 §3.4) |
| `updated_by` | `UUID` | NOT NULL | — | 마지막으로 제목·본문을 바꾼 사용자 — API `updatedBy` |
| `deleted_at` | `DATETIME(6)` | NULL | NULL | 휴지통에 보낸 시각(묶음 전체가 같은 값) |
| `deleted_by` | `UUID` | NULL | NULL | 휴지통에 보낸 사용자 — 복원 권한(ADR-013 §3.4) |
| `trash_root_id` | `UUID` | NULL | NULL | 휴지통 묶음의 뿌리 페이지 — 뿌리는 자기 `id`, 자손은 뿌리의 `id` |
| `version` | `bigint(20)` | NOT NULL | `0` | 낙관적 잠금(§1.5) |
| `created_at` | `DATETIME(6)` | NOT NULL | — | 생성 시각 |
| `updated_at` | `DATETIME(6)` | NOT NULL | — | 마지막 제목·본문 변경 시각 |

- **PK**: `(id)`
- **FK**

| 이름 | 컬럼 → 참조 | ON DELETE / ON UPDATE | 이유 |
|---|---|---|---|
| `fk_wiki_pages__users__created_by` | `(created_by)` → `users(id)` | RESTRICT / RESTRICT | 사용자는 MVP 에서 물리 삭제하지 않는다 — RESTRICT 는 실수로 인한 삭제를 막는 안전망 |
| `fk_wiki_pages__users__deleted_by` | `(deleted_by)` → `users(id)` | RESTRICT / RESTRICT | 위와 같다 |
| `fk_wiki_pages__users__updated_by` | `(updated_by)` → `users(id)` | RESTRICT / RESTRICT | 위와 같다 |
| `fk_wiki_pages__wiki_pages__parent` | `(workspace_id, parent_id)` → `wiki_pages(workspace_id, id)` | RESTRICT / RESTRICT | 부모 = 같은 워크스페이스의 페이지(D-019 방식, 실측 1452). 자식이 있는 페이지는 지울 수 없고 워크스페이스를 바꿀 수 없다(1451) — 영구 삭제는 잎부터(INV-44·48) |
| `fk_wiki_pages__wiki_pages__trash_root` | `(workspace_id, trash_root_id)` → `wiki_pages(workspace_id, id)` | RESTRICT / RESTRICT | 묶음 뿌리 = 같은 워크스페이스의 페이지(1452). **뿌리 자신의 `trash_root_id = id` 도 InnoDB 는 참조로 센다** — 뿌리를 지우려면 같은 트랜잭션에서 휴지통 세 컬럼을 먼저 비운다(실측 1451 — INV-48) |
| `fk_wiki_pages__workspaces` | `(workspace_id)` → `workspaces(id)` | RESTRICT / RESTRICT | 워크스페이스는 지우지 않는다(삭제 오퍼레이션 없음 — ADR-013 §3.2) |

- **UNIQUE**

| 이름 | 컬럼 | 목적 |
|---|---|---|
| `uq_wiki_pages__workspace_id_id` | `(workspace_id, id)` | 같은 워크스페이스 복합 FK(부모·묶음 뿌리·`wiki_files`)의 참조 대상 + FK(workspace) 자식 + 워크스페이스의 페이지 수(2,000 — §1.13) |

- **CHECK**

| 이름 | 식 (서버가 정규화한 형태) | 의미 |
|---|---|---|
| `ck_wiki_pages__content_json` | `json_valid(content)` | 본문은 유효한 JSON(테스트 INV-46). 문서 모양(허용 목록)은 앱이 본다(W6). 노드 깊이 32(저장되는 `doc` 의 JSON 66단계 — ADR-013 §3.5) 문서를 상한 크기에서도 받는다(MariaDB 12.3.3 실측, INV-46 이 고정) |
| `ck_wiki_pages__content_schema_positive` | `content_schema >= 1` | 본문 형식 판은 1 이상 |
| `ck_wiki_pages__content_size` | `octet_length(content) <= 1048576` | 본문 ≤ 1,048,576 **바이트**(문자 수가 아니다 — 한글은 3바이트, INV-46). 앱의 413 뒤의 마지막 방어선(ADR-013 §3.6) |
| `ck_wiki_pages__deleted_triple` | `deleted_at is null = (deleted_by is null) and deleted_at is null = (trash_root_id is null)` | 휴지통 세 컬럼은 함께 NULL 이거나 함께 값(INV-45) |
| `ck_wiki_pages__not_own_parent` | `parent_id is null or parent_id <> id` | 자기 자신은 부모가 될 수 없다(더 긴 순환은 앱 — `WikiTreeRules`, 구조 변경 잠금) |
| `ck_wiki_pages__position_not_negative` | `position >= 0` | 순서는 0 이상 |
| `ck_wiki_pages__title_not_blank` | `char_length(trim(title)) > 0` | 공백만 있는 제목 금지(앱은 유니코드 공백까지) |

- **인덱스**

| 이름 | 컬럼 | 위한 조회 |
|---|---|---|
| `ix_wiki_pages__created_by` | `(created_by)` | FK 자식 인덱스 |
| `ix_wiki_pages__deleted_by` | `(deleted_by)` | FK 자식 인덱스 |
| `ix_wiki_pages__updated_by` | `(updated_by)` | FK 자식 인덱스 |
| `ix_wiki_pages__workspace_id_deleted_at_parent_id_position` | `(workspace_id, deleted_at, parent_id, position)` | 살아 있는 페이지 전부를 부모·순서대로 한 문장(`listWikiPages` — `deleted_at IS NULL`, NFR-227)·형제 다시 매기기 |
| `ix_wiki_pages__workspace_id_parent_id` | `(workspace_id, parent_id)` | FK(parent) 자식 인덱스 — 영구 삭제의 RESTRICT 검사와 "부모가 지워지는 다른 휴지통 묶음을 루트로" 갱신. 위 인덱스는 `deleted_at` 이 가운데에 있어 이 FK 를 덮지 못한다(없으면 InnoDB 가 `fk_` 인덱스를 만든다 — `SchemaSnapshotTest`). ADR-013 §3.2 의 두 KEY 에 더한 것 |
| `ix_wiki_pages__workspace_id_trash_root_id` | `(workspace_id, trash_root_id)` | 휴지통 묶음(복원·영구 삭제) + FK(trash_root) 자식 |

- **비고**
  - 순환(자손 아래로 옮기기)·깊이 10(루트 = 1)·워크스페이스당 살아 있는 + 휴지통 페이지 2,000 은 앱이다 — 구조 변경은 `WorkspaceAccessService.lockForUpdate` → 페이지 행 `FOR UPDATE` 아래에서 `WikiTreeRules` 로 판정한다(ADR-013 §3.3, §1.13).
  - 휴지통: 페이지와 살아 있는 자손이 한 묶음(`deleted_at`·`deleted_by` 같은 값, `trash_root_id` = 뿌리). 휴지통의 페이지는 트리·GET 에서 빠진다.
  - **영구 삭제 순서(W5 — 테스트 INV-48 이 고정, W5 리뷰 R3 로 실제 코드 순서에 맞춤)**: ① 그 묶음의 파일 행 → ② 부모가 지워지는 **다른** 휴지통 묶음의 뿌리를 루트로(`parent_id = NULL` — 자기 FK 가 RESTRICT) → ③ 묶음의 뿌리가 아닌 페이지를 잎부터(깊은 층부터) → ④ 뿌리만 남으면 휴지통 세 컬럼을 한 UPDATE 로 비우고(CHECK 를 지킨다 — 뿌리의 `trash_root_id = id` 자기 참조도 RESTRICT 에 걸린다, 실측) → ⑤ 뿌리를 지운다 → 파일(블롭)은 커밋 뒤 지운다(D-078).
  - 감사 로그·애플리케이션 로그에 제목·본문을 남기지 않는다(ADR-013 §6 — `WikiPage.toString()` 도 제목을 싣지 않는다).

### 2.36 `wiki_files`

- **목적**: 위키 페이지의 파일 메타데이터(D-125, ADR-013 §3.8). 바이너리는 attachment 의 `FileStorage` 포트가 `storage_key` 로 저장한다 — V8 `attachments` 와 같은 모양·같은 CHECK.
- **소유 모듈**: `attachment`(쓰기 소유 — 위키 페이지를 모르고 콜백 `WikiPageFileTarget` 으로 받는다) · **마이그레이션**: V10(카드 W3, 쓰기는 W7) · **version**: 없음 (소프트 삭제만)

| 컬럼 | 타입 | NULL | 기본값 | 설명 |
|---|---|---|---|---|
| `id` | `UUID` | NOT NULL | — | PK. UUIDv7 — 애플리케이션 생성(D-006). DB 기본값 없음 |
| `workspace_id` | `UUID` | NOT NULL | — | 페이지의 워크스페이스 사본(같은 워크스페이스 복합 FK — 바뀌지 않는다) |
| `page_id` | `UUID` | NOT NULL | — | 소속 페이지(같은 워크스페이스) |
| `uploaded_by` | `UUID` | NOT NULL | — | 업로드한 사용자 — 삭제 권한(올린 사람 또는 ADMIN 이상) |
| `file_name` | `VARCHAR(255)` | NOT NULL | — | 사용자 원본 파일명(표시·`Content-Disposition` 용). 저장 경로에 쓰지 않는다 |
| `storage_key` | `VARCHAR(255)` `COLLATE utf8mb4_nopad_bin` | NOT NULL | — | 서버가 만든 저장 키(상대 경로). API 비노출. 고아 파일 정리의 활성 키 출처에 이 테이블도 들어간다(W7 — ADR-013 §3.8 ②) |
| `content_type` | `VARCHAR(255)` `COLLATE utf8mb4_nopad_bin` | NOT NULL | — | 바이트로 판별한 MIME(소문자, 매개변수 없음 — D-025) |
| `size_bytes` | `bigint(20)` | NOT NULL | — | 크기(바이트) ≥ 1. 상한(20MB)은 앱 설정 |
| `sha256` | `BINARY(32)` | NOT NULL | — | 내용 SHA-256(32바이트) |
| `deleted_at` | `DATETIME(6)` | NULL | NULL | 소프트 삭제 시각 |
| `deleted_by` | `UUID` | NULL | NULL | 삭제한 사용자 |
| `created_at` | `DATETIME(6)` | NOT NULL | — | 업로드 시각 |

- **PK**: `(id)`
- **FK**

| 이름 | 컬럼 → 참조 | ON DELETE / ON UPDATE | 이유 |
|---|---|---|---|
| `fk_wiki_files__users__deleted_by` | `(deleted_by)` → `users(id)` | RESTRICT / RESTRICT | 사용자는 MVP 에서 물리 삭제하지 않는다 — RESTRICT 는 실수로 인한 삭제를 막는 안전망 |
| `fk_wiki_files__users__uploaded_by` | `(uploaded_by)` → `users(id)` | RESTRICT / RESTRICT | 위와 같다 |
| `fk_wiki_files__wiki_pages` | `(workspace_id, page_id)` → `wiki_pages(workspace_id, id)` | RESTRICT / RESTRICT | 파일의 페이지 = 같은 워크스페이스의 페이지(실측 1452 — INV-47). 파일이 있는 페이지는 지울 수 없다(1451 — 영구 삭제는 파일 행부터). 워크스페이스 FK 는 따로 두지 않는다 — 이 복합 FK 가 페이지를 거쳐 보장한다(`task_participants` 와 같은 방식) |

- **UNIQUE**

| 이름 | 컬럼 | 목적 |
|---|---|---|
| `uq_wiki_files__storage_key` | `(storage_key)` | 저장 키 충돌 방지(`attachments` 와의 교차 유일성은 서버가 만드는 키 형식이 지킨다) |

- **CHECK**

| 이름 | 식 (서버가 정규화한 형태) | 의미 |
|---|---|---|
| `ck_wiki_files__content_type_format` | `content_type regexp '^[a-z0-9][a-z0-9.+-]*/[a-z0-9][a-z0-9.+-]*$'` | `type/subtype` 소문자, 매개변수 없음 |
| `ck_wiki_files__deleted_pair` | `deleted_at is null = (deleted_by is null)` | `deleted_at`·`deleted_by` 함께 설정/해제 |
| `ck_wiki_files__file_name_not_blank` | `char_length(trim(file_name)) > 0` | 공백만 있는 값 금지(앱은 유니코드 공백까지) |
| `ck_wiki_files__size_positive` | `size_bytes > 0` | 빈 파일 거부 — 1바이트 이상 |
| `ck_wiki_files__storage_key_format` | `storage_key regexp '^[a-z0-9][a-z0-9/._-]*$' and storage_key  not like '%..%'` | 경로 탐색 방어: 소문자·숫자·`/._-` 만, `..` 금지, 절대 경로 금지 |

- **인덱스**

| 이름 | 컬럼 | 위한 조회 |
|---|---|---|
| `ix_wiki_files__deleted_by` | `(deleted_by)` | FK 자식 인덱스 |
| `ix_wiki_files__uploaded_by` | `(uploaded_by)` | FK 자식 인덱스 |
| `ix_wiki_files__workspace_id_page_id_created_at` | `(workspace_id, page_id, created_at)` | 페이지의 파일 목록(올린 순)·페이지당 살아 있는 파일 100(§1.13)·영구 삭제의 페이지 묶음 + FK(page) 자식 |

- **비고**
  - 권한은 위키 페이지의 워크스페이스 구성원 + 살아 있는 페이지(ADR-013 §3.4·§3.8). 내려받기·미리보기마다 그 검사를 한다 — 본문의 파일 참조 판정은 무결성 규칙이다(§3.7).
  - 파일 규칙(바이트 판별·정규화·20MB·응답 헤더·롤백 정리)은 V8 첨부와 같고 attachment 가 맡는다(ADR-008·ADR-013 §3.8).

## 3. 조회 패턴 → 인덱스 (실측 EXPLAIN)

표본: 프로젝트 P1 Task 10,003개(활성 2,002), P2 3,001개, 활동 30,000, 알림 6,000(약 1/3 안 읽음), 감사 5,000 — `ANALYZE TABLE … PERSISTENT FOR ALL` 후 MariaDB 12.3.3 에서 EXPLAIN(실측 E10~E12).

| # | 조회 | 대표 SQL 형태 | 사용 인덱스 | 결과 |
|---|---|---|---|---|
| Q1 | 보드 — 프로젝트 활성 Task 를 상태별로 | `WHERE project_id=? AND archived_at IS NULL ORDER BY status_id, position, id` | `ix_tasks__project_id_archived_at_status_id_position` | ref(const,const), **filesort 없음**, 커버링 |
| Q1b | 보드 한 열 | `… AND status_id=? ORDER BY position, id` | 같음 | ref, filesort 없음 |
| Q2 | 리스트 — 상태 다중 + 담당자 필터, 마감순 | `… AND status_id IN (…) AND assignee_id=? ORDER BY due_date, id LIMIT 20` | `ix_tasks__assignee_id_archived_at_status_category_due_date`(옵티마이저 선택) | filesort(표본에서 수백 행) — 프로젝트 활성 Task 수에 상한이 없으므로(D-048 A-04) 큰 프로젝트는 Phase 7 에서 측정(U-06) |
| Q3 | 리스트 — 마감 범위(`dueBefore`/`dueAfter`) | `… AND due_date BETWEEN ? AND ? ORDER BY due_date, id LIMIT 20` | `ix_tasks__project_id_archived_at_due_date` | range, filesort 없음 |
| Q3b | 리스트 — 제목 검색 `q` | `… AND title LIKE ? ORDER BY created_at DESC LIMIT 20` | 프로젝트 활성 범위 스캔 — **Phase 7 실측**: 개수 문장 `ix_tasks__project_id_parent_task_id_parent_depth`(`project_id` 접두) ref, 페이지 문장 `workflow_statuses`(4) → `ix_tasks__project_id_archived_at_status_id_position` ref | 표본의 활성 2,002행을 훑으며 거름(§5). **Phase 7 대표 규모 실측(P7-T03 — 앱이 보낸 SQL 의 ANALYZE)**: 활성 2,500 프로젝트에서 개수 문장이 그 프로젝트 행 2,778(보관 포함)을, 페이지 문장이 활성 2,500행을 읽고 Using temporary; Using filesort 뒤 20행 — 일치 없는 검색어도 같은 양(앞 `%` LIKE 는 인덱스로 줄지 않는다). HTTP p95 11.0~11.9 ms(흔한 말 — 308건)·9.4~18.2 ms(일치 없음), 대표 400 프로젝트 7.9~8.1 ms — NFR-122(< 500) 통과 |
| Q4 | 내 업무 — 담당 미완료, 마감순 | `tasks t JOIN projects p … WHERE t.assignee_id=? AND t.archived_at IS NULL AND t.status_category IN ('NOT_STARTED','IN_PROGRESS') ORDER BY t.due_date LIMIT 50` | `ix_tasks__assignee_id_archived_at_status_category_due_date` | range(41행), filesort 는 그 사용자 행만. 구현된 대시보드 문장(범위 `IN` 이 붙는다)의 대표 규모 실측은 Q16 |
| Q5 | 마감 임박·지연 스케줄러(D-026) | `WHERE archived_at IS NULL AND status_category IN (…) AND due_date BETWEEN ? AND ? AND assignee_id IS NOT NULL` | `ix_tasks__archived_at_status_category_due_date` | range(83행). **P6-S-02 수정 뒤(D-087) — P7-T03 2단계 대표 규모 실측(ANALYZE)**: 문장이 (카테고리, 마감일) 쌍마다 `… AND t.status_category = ? AND t.due_date = ? [AND t.id > ?] ORDER BY t.id LIMIT 500` + `STRAIGHT_JOIN projects p FORCE INDEX (PRIMARY)`·`users u FORCE INDEX (PRIMARY)` 로 바뀌었다 — 같은 인덱스의 한 점(ref 42·118행)·청크 경계에서 이어 읽는 점 안 범위(range 3행), 조인 eq_ref, **정렬·임시 표 없음**. 후보 1,241 에서 후보 문장 28(쌍 2 × 13일 + 경계 2)·작업 전체 34문장(1단계 9) |
| Q6 | 진행률 — 카테고리별 수 | **권장**: `GROUP BY status_id` 후 상태와 조인 | `ix_tasks__project_id_archived_at_status_id_position` | **커버링, 임시 테이블 없음**. `GROUP BY status_category` 로 쓰면 임시 테이블+filesort(실측) — 권장 형태로 쓴다 |
| Q7 | Task 활동 이력 | `WHERE project_id=? AND task_id=? ORDER BY created_at DESC, id DESC LIMIT 20` | `ix_task_activities__project_id_task_id_created_at` | ref, filesort 없음 |
| Q8 | 안 읽은 알림 목록·수 | `WHERE recipient_id=? AND read_at IS NULL ORDER BY created_at DESC LIMIT 20` / `COUNT(*)` | `ix_notifications__recipient_id_read_at_created_at` | ref, filesort 없음, 커버링 |
| Q8b | 전체 알림 최신순 | `WHERE recipient_id=? ORDER BY created_at DESC LIMIT 20` | `ix_notifications__recipient_id_created_at` | ref, filesort 없음 |
| Q9 | 워크스페이스 감사 로그 | `WHERE workspace_id=? ORDER BY created_at DESC LIMIT 50` | `ix_audit_logs__workspace_id_created_at` | ref, filesort 없음 |
| Q10 | 구성원 제거 정리 — 담당 Task | `WHERE project_id=? AND assignee_id=?` | `ix_tasks__project_id_assignee_id` | ref |
| Q11 | 하위 Task | `WHERE project_id=? AND parent_task_id=?` | `ix_tasks__project_id_parent_task_id_wbs_position`(V11 — 그 전 `…_parent_depth`) | ref |
| — | 댓글 스레드 | `WHERE task_id=? AND parent_comment_id IS NULL ORDER BY created_at` | `ix_task_comments__task_id_parent_comment_id_created_at` | (설계 — 볼륨 측정 안 함) |
| — | 첨부 목록 | `WHERE task_id=? AND comment_id IS NULL ORDER BY created_at` | `ix_attachments__task_id_comment_id_created_at` | (설계 — 볼륨 측정 안 함) |
| — | 접근 가능한 프로젝트 집합 | `project_members WHERE user_id=?` ∪ `workspace_members WHERE user_id=? AND role IN ('OWNER','ADMIN')` | `ix_project_members__user_id`, `ix_workspace_members__user_id` | (설계) |
| Q12 | **리스트 기본 정렬**(계약 `TaskSort` 기본 `createdAt,desc` → `id` desc) — P0-T08-DB 측정 | `WHERE project_id=? AND archived_at IS NULL ORDER BY created_at DESC, id DESC LIMIT 20` | `ix_tasks__project_id_archived_at_created_at`(D-051 로 추가) | 인덱스 추가 전에는 `uq_tasks__project_id_id`(range) + **filesort** 로 그 프로젝트의 행을 보관분까지 전부 읽었다: 표본 12,000행(활성 10,000)에서 12,000행·6.3ms(실측 E17). 같은 인덱스를 스파이크에서 만들면 20행·filesort 없음·0.03ms → **V5 에 반영**(Queen 의 V5 수정 뒤 마이그레이션 테스트로 적용 확인, 실행 계획 재측정은 Phase 7 성능 시나리오에서) |
| Q13 | **보드 기본 정렬**(계약 `BoardSort`: 열 → `priority,desc` → `dueDate,asc`(없음은 뒤) → `createdAt,asc` → `id`) — P0-T08-DB 측정 | `… ORDER BY status_id, FIELD(priority, …) DESC, due_date IS NULL, due_date, created_at, id LIMIT 2001` | 없음(ALL) — **Phase 7 실측**: 열(상태 4, `PRIMARY` range) → `ix_tasks__project_id_archived_at_status_id_position` ref | filesort(우선순위 큐, LIMIT 2001) — 표본 12,000행 전부 읽기·4.5ms(실측 E17). 응답은 2,000건에서 자르지만(`truncated`) **정렬 대상은 활성 Task 전체**다. **Phase 7 대표 규모 실측(P7-T03 — ANALYZE)**: 활성 2,500 프로젝트에서 카드 문장이 상태마다 625행 × 4 = 활성 2,500행을 읽고 Using temporary; Using filesort 뒤 2,001행(카드 2,000·`truncated=true`), 열 개수 문장은 같은 인덱스 range 커버링(2,500). 응답 Task 의 하위 Task 수(`FORCE INDEX` — D-071)는 212행. HTTP p95 30.8~94.9 ms(활성 2,000: 43.4~64.5 ms) — NFR-123(< 1,000) 통과라 우선순위 랭크 생성 컬럼 인덱스는 지금 필요가 보이지 않는다 |
| Q14 | **대시보드 요약 집계**(계약 `getDashboardOverview` — `myTasks`·`allTasks` 를 담당자별 한 문장에서 더한다, D-083) — P7-T03 2단계 실측 | `SELECT t.assignee_id AS group_key, <판정식 SUM 6개> FROM tasks t FORCE INDEX (ix_tasks__project_id_archived_at_due_date) WHERE t.project_id IN (:범위) AND t.archived_at IS NULL GROUP BY t.assignee_id` | `ix_tasks__project_id_archived_at_due_date`(고정 — D-087) | range = 범위 안 보관되지 않은 행만(M 4,390 · `workspaceId` 로 좁히면 3,400) + Using temporary; Using filesort(담당자 묶음), ANALYZE 약 5 ms. 고정을 빼면 ALL 20,000행(모든 테넌트 — DEF-20261107-01). V10 후보(덮는 인덱스)로 바꿔도 묶음 정렬이 남아 이득이 없다(5.2 ms). 요청의 SELECT 3개(범위 조회·사용자·집계, 좁히면 + 구성원 판정) |
| Q15 | **지연 업무**(계약 `listOverdueTasks` — 기본 `dueDate,asc` → `id`) | 개수·항목 두 문장 모두 `FROM tasks t FORCE INDEX (ix_tasks__project_id_archived_at_due_date) … WHERE t.project_id IN (:범위) AND t.archived_at IS NULL [AND t.assignee_id IN (…)] AND t.status_category IN ('NOT_STARTED','IN_PROGRESS') AND t.due_date < :today ORDER BY t.due_date IS NULL, t.due_date, t.id LIMIT …` | 같은 인덱스(고정 — D-087) | 개수 range 1,650행(범위 안 마감 지난 행 — 끝난 것 포함, 거른 뒤 234) 약 1.5 ms. 항목은 프로젝트(`PRIMARY` range 12) → t ref(프로젝트마다 137.5행) + Using temporary; Using filesort 약 1.9 ms. 고정을 빼면 개수가 전역 인덱스 `ix_tasks__archived_at_status_category_due_date` 로 **모든 테넌트의 열린 지연 996행**(0.9 ms — 비용이 서비스 전체의 지연 수에 비례). "내 담당만" 도 1,650행(담당자 인덱스면 32행·0.08 ms — D-087 이 받아들인 대가). V10 후보로 바꾸면 개수 234행·0.06 ms, 항목 0.76 ms |
| Q16 | **내 업무**(계약 `listMyTasks` — 기본 `dueDate,asc`(없음 뒤) → `priority,desc` → `id`) | `… FROM tasks t … WHERE t.project_id IN (:범위) AND t.archived_at IS NULL AND t.assignee_id IN (:나) [AND t.status_category IN (…)] [AND 임박 판정식] ORDER BY …` (고정 안 함 — D-087) | 개수: `ix_tasks__assignee_id_archived_at_status_category_due_date` range(옵티마이저 선택) · 항목: 대개 프로젝트(`PRIMARY` range) → `ix_tasks__project_id_archived_at_due_date` ref, 임박은 담당자 인덱스 | 개수 = 내 담당 행만(M: 진행 전·중 513 · 임박 27 · 전체 934 — 0.05~0.55 ms). 항목은 범위 안 보관되지 않은 행을 프로젝트마다 읽어(합 4,390) 담당자로 거른 뒤 정렬 — 범위에 비례하고 모든 테넌트는 아니다. 개수에 프로젝트 인덱스를 고정하면 4,390행·3.2 ms(지금 0.55 ms) — 고정하지 않는 D-087 의 판단과 맞다 |
| Q17 | **프로젝트 대시보드**(계약 `getProjectDashboard` — (상태, 담당자)별 한 문장, 활성 상태 목록과 한 REPEATABLE READ 스냅샷 — D-083) | `SELECT t.status_id, t.assignee_id, au.display_name, <판정식> FROM tasks t LEFT JOIN users au … WHERE t.project_id = ? AND t.archived_at IS NULL GROUP BY t.status_id, t.assignee_id, au.display_name ORDER BY t.assignee_id IS NULL, au.display_name, t.assignee_id, t.status_id` (고정 안 함 — `project_id` 등호) | 통계에 따라 다르다: P101 `ix_tasks__project_id_parent_task_id_parent_depth` ref(보관 포함 2,778행), P103 `ix_tasks__project_id_archived_at_status_id_position` ref(360) | 어느 계획도 그 프로젝트만 읽는다(D-087), Using temporary; Using filesort. 같은 요청의 활성 상태 목록(workflow `list`)이 상태별 Task 수를 한 번 더 센다(`activeTaskCountsByStatus` — P101 2,500행 커버링, 대시보드는 그 값을 쓰지 않는다 — 중복, Phase 8 정리 후보) |

- **기본 정렬은 계약이 정본**(P0-T07-A A-10): 리스트 `listTasks` = `createdAt,desc` → `id`(Q12), 보드 열 안 `getBoard` = `priority,desc` → `dueDate,asc`(없음은 뒤) → `createdAt,asc` → `id`(Q13, FR-065), 내 업무 `listMyTasks` = `dueDate,asc` → `priority,desc` → `id`(Q4). 우선순위 랭크(NONE < … < URGENT)는 코드 문자열의 알파벳 순과 달라 어떤 인덱스로도 정렬을 대신할 수 없어 보드는 활성 Task 전체를 filesort 한다. 리스트 기본 정렬은 D-051 로 추가한 `ix_tasks__project_id_archived_at_created_at` 이 받친다(Q12).
- **위험(D-048 A-04)**: 프로젝트당 활성 Task 수에는 상한이 없으므로(2,000 은 응답 상한) Q12·Q13·Q3b 의 비용은 Task 수에 비례한다 — 10,000행 표본에서는 수 ms 지만 대표 규모·동시 요청에서의 비용은 **Phase 7 성능 시나리오**에서 잰다(§9 U-06). Q12 의 인덱스는 이미 V5 에 넣었고(D-051), 측정이 필요를 보이면 우선순위 숫자 랭크 생성 컬럼(Q13) 등을 새 버전 마이그레이션으로 더한다(인덱스 추가는 데이터 변경 없이 가능).
- Q4 첫 측정에서는 한 사용자에게 6,000여 개를 몰아준 합성 데이터라 옵티마이저가 스케줄러 인덱스를 골랐다. 담당 Task 40개인 현실적 사용자로 다시 재면 담당자 인덱스를 쓴다(위 표).
- 측정은 단일 실행·작은 데이터 — **계획(plan) 확인이지 성능 수치가 아니다.** 대표 규모 성능은 Phase 7 게이트.
- **Phase 7 대표 규모 실측(P7-T03 1단계, 2026-11-07)**: 대표 시드(`database/seed/representative-seed.sql` — Task 20,000·`ANALYZE TABLE` 뒤, 측정 사용자 배치는 testing-strategy §12)에서 요청마다 서버 일반 로그로 **앱이 실제로 보낸 SQL** 을 모아 같은 DB 에서 `ANALYZE` 했다(`performance.QueryPlans` — 상세 `build/reports/performance/RepresentativeScalePerformanceTest-plans.md`). Q3b·Q13 은 위 표. 그 밖에 같은 측정에서 나온 계획(`listProjects` 집계의 `tasks` 전체 훑기, 보드·타임라인 마일스톤 연결의 인덱스 전체 훑기, 리스트 기본 정렬 페이지 문장이 D-051 인덱스를 쓰지 않음)과 수정안 비교는 testing-strategy §12 "Phase 7 실행 결과" — 수정은 backend, 새 인덱스(V10 후보)는 Queen 승인 뒤.
- **Phase 7 대표 규모 실측(P7-T03 2단계, 2026-11-07)**: 대시보드 4 오퍼레이션의 요청 12개(변형 포함)가 보낸 SELECT 67개를 같은 방식으로 `ANALYZE` 했다 — `tasks` 전체 훑기 0 · 1,000행 넘는 전체 훑기 0 · 전역 인덱스(`ix_tasks__archived_at_status_category_due_date`) 범위 0 · 앱이 `tasks` 에 고정한 인덱스 16곳(D-087 요약 집계·지연 목록 개수·항목, D-071·D-083 하위 Task 수) 모두 계획이 실제로 쓴다(이 둘은 성능 테스트의 가드). 문장 모양은 Q14~Q17, 마감 작업은 Q5. 범위 `IN` 의 원소 수(접근 프로젝트 수)가 1만이면 문장이 약 400 KB 이고 계획은 같은 range 다(MariaDB 의 `IN` → 서브쿼리 변환은 일어나지 않았다 — `in_predicate_conversion_threshold` 1000). 그때 비용은 실행(ANALYZE ≤ 10 ms)이 아니라 **해석·범위 최적화**(EXPLAIN 왕복 15~102 ms — 고정하지 않은 내 업무 문장이 고정한 지연 문장의 약 두 배)다 — testing-strategy §12 "Phase 7 실행 결과 — 2단계" 의 접근 프로젝트 수 축(P7-S-04).
- **Phase 8 측정 기록(P8-T09 1단계, 2026-11-08 — 실행 A·B, 상세 testing-strategy §12 "Phase 8 실행 결과 — 1단계")**: (1) **Q12** — P8-T08 ① 이 리스트 기본 정렬을 `FORCE INDEX (ix_tasks__project_id_archived_at_created_at)` 로 고정한 뒤, 활성 2,500(P101) 의 page 0 은 20행·정렬 없음 0.04 ms(힌트를 빼면 상태 인덱스 625행 × 4 + filesort·임시 표 3.1 ms), **마지막 페이지**(size 20 page 124 · size 100 page 24 — OFFSET 2,480·2,400)는 인덱스 역방향으로 OFFSET + LIMIT = 2,500행을 읽고 정렬 없음 2.98~3.13 ms(힌트를 빼면 3.20~3.35 ms) — OFFSET 이 가장 커도 고정이 손해가 아니다(HTTP p95 11.4~17.8 ms). 고정과 "계획이 고정한 인덱스를 쓴다" 는 성능 테스트의 가드. (2) **Q5 마감 작업 후보**(P8-T08 ② 카테고리별 `(due_date, id)` 키셋)는 한 실행에 4문장(꽉 찬 청크 2 + 카테고리 2) — 모두 정렬·임시 표 없음, 고정 인덱스 사용(가드). (3) **V10 후보** `ix_tasks__project_id_archived_at_status_category_due_date (project_id, archived_at, status_category, due_date)` — 측정 DB 에서만 만들고 지워(A 없음 → B 있음 → A′ 없음) 잰 값: 크기 97 페이지 = 1.52 MiB(다른 보조 인덱스 12개 합 26.1 MiB 의 약 6%), `CREATE INDEX` 31~37 ms, 쓰기의 서버 쪽 몫은 바뀌는 행마다 +0.8~3.7 µs(P101 활성 행을 바꾸는 묶음 문장 4종), HTTP 쓰기 4종(생성·마감일 수정·상태 변경·보관 연쇄)의 p95 차이는 잡음(±2 ms) 안이고 요청 하나의 문장 수는 같다. 읽기: 앱 그대로면 V10 을 고르는 문장은 `listTasks` 필터의 개수 하나(2,778 → 1,377행), 고정 힌트를 V10 으로 바꾼 변형의 이득은 D-087 과 같다(지연 개수 1,650 → 234행 1.05~1.42 → 0.06~0.07 ms, `listProjects` 집계 3.7~3.9 → 1.3~1.4 ms). **권고: 채택하지 않음(D-087 보류 유지)** — 쓰기 비용도 작지만 읽기 이득이 backend 힌트 교체를 전제로 하고 해당 요청 p95 가 8~17 ms 다. V10 은 마이그레이션이 아니다(번호 미배정 — 3단계는 Queen 승인 뒤, 그때 이 명세 §2.16 인덱스 표와 `SchemaSnapshotTest` 를 함께 고친다).
- **Phase 8 측정 기록(P8-T09 2단계, 2026-11-19 — 기준 `9bd3ee9` = Phase 8 병합 뒤, 실행 A·B, 작업자 수치·잠정 — D-081, 상세 testing-strategy §12 "Phase 8 실행 결과 — 2단계")**: 계획은 A·B 에서 1단계와 같다 — (1) **Q12** 고정을 page 0 (20행)·마지막 페이지 size 20·100 (OFFSET + LIMIT = 2,500행, 정렬 없음 — size 100 ANALYZE 3.28~3.36 ms) 이 모두 쓰고 size 100 도 이제 단언한다, 1단계 요청 13·SELECT 94 의 고정 14곳과 대시보드 12·SELECT 65 의 고정 16곳을 모두 쓰며 `tasks` 전체 훑기·전역 인덱스 범위 0. (2) **Q5 마감 작업 후보** 4문장 (꽉 찬 청크 2 + 2) — 정렬·임시 표 없음. (3) **워크스페이스 첨부 용량 합** (D-092 — `projects` ref `uq_projects__workspace_id_id` → `tasks` ref → `attachments` ref `ix_attachments__task_id_comment_id_created_at`, 첨부 표 전체 훑기 없음) 첨부 5,000행 p95 3.4~3.5 ms · 50,000행 32.6~34.8 ms — 새 인덱스가 필요 없다. NFR-122 p95 ≤ 24.1 ms · NFR-123 ≤ 68.2 ms (압축 없는 응답). V10 은 채택하지 않음 그대로 (D-099). **Queen 재측정 (D-081, 2026-11-20)**: 25 중 24 통과 — NFR-122 p95 ≤ 24.5 ms · NFR-123 ≤ 45.6 ms, 실패는 계획 가드 하나: `getProjectDashboard` 의 (상태 × 담당자) 집계 (`countsByStatusAndAssignee`) 에 고정이 없어 P101 에서 `tasks` 전체 훑기 (rows 16,756 → 20,000 — A·B 는 ref `ix_tasks__project_id_parent_task_id_parent_depth` 2,778), 같은 실행에서 고정 안 한 `listTasks` 필터 개수 (`page` 의 COUNT) 도 같이 — **DEF-20261120-01 → P8-FIX-B13** (D-069·D-087 처럼 고정, 원인은 통계 표본이 그럴듯하나 미확인).

## 4. 칸반 열 안 순서 — `tasks.position`

- **결정(D-041 C-02)**: 컬럼은 유지하고 **서버만 채운다**. 현재 계약은 열 안 수동 정렬을 MVP 범위 밖으로 두고(`BoardSort`: "수동 카드 순서는 MVP 범위가 아니다") 열 안을 `sort` 파라미터(기본 `priority,desc` → `dueDate,asc` → `createdAt,asc` → `id`)로 정렬하므로 `position` 은 **API 에 노출하지 않는다**. 수동 정렬 API 는 P1(Phase 미배정 — FR-065·A-10) — 그때 마이그레이션 없이 바로 쓰도록 미리 둔다(§1.12).
- 의미: 같은 `(project_id, status_id)` 안에서의 카드 순서. 열(상태) 순서는 `workflow_statuses.position`.
- 타입: `BIGINT`, 범위 CHECK `±(2^53 − 1)` — JSON 숫자로 내보내도 JavaScript 에서 정밀도가 깨지지 않는다(테스트 INV-35).
- 간격: 새 값은 **65,536(2^16) 간격**. 생성·상태 변경 시 열 끝 = 그 열 최댓값 + 65,536(빈 열이면 65,536). 맨 앞 = 최솟값 − 65,536(음수 허용).
- (P1 수동 정렬) 사이에 끼우기: 앞·뒤 카드 값의 중간 `floor((a + b) / 2)`. 차이가 1 이하라 중간이 없으면 **그 열 전체를 다시 매긴다**(`ROW_NUMBER() OVER (ORDER BY position, id) × 65,536` — 한 문장, 실측 E09) 후 다시 끼운다. 재번호는 같은 트랜잭션에서 프로젝트 행을 `FOR UPDATE` 로 잠근 뒤.
- **UNIQUE 를 두지 않는다**: MariaDB 는 유니크를 행마다 즉시 검사하므로 `SET position = position + 1` 같은 재번호가 중간에 1062 로 실패한다(실측 E09 — `ORDER BY position DESC` 를 붙일 때만 성공). 같은 값이 생겨도 **`ORDER BY position, id`** 로 순서가 결정적이다(id 는 UUIDv7).
- 보관·복원은 `position` 을 바꾸지 않는다. 하위 Task 도 같은 규칙으로 열에 놓인다.
- (P1 계약 제안) 클라이언트는 숫자 대신 **`beforeTaskId`/`afterTaskId`** 를 보내고 서버가 값을 계산한다 — 간격·재번호는 서버만 안다.

## 5. 제목 검색 `q`

- MVP: 프로젝트 범위 `title LIKE CONCAT('%', :q, '%')`. 앱이 `\`·`%`·`_` 를 이스케이프한다 — 이스케이프하지 않으면 사용자가 입력한 `%`·`_` 가 와일드카드가 된다. MariaDB 기본 이스케이프 문자는 `\`(실측 E09: `LIKE '%100\%%'` 가 리터럴 `100%` 를 찾음).
- `utf8mb4_uca1400_ai_ci` 라 대소문자·악센트를 무시한다: `release` ↔ `Release Notes`, `resume` ↔ `résumé`(실측). 한글 부분 문자열 `회의` → `주간 회의록 정리`·`회의실 예약` 모두 찾는다. 자모만(`ㅎ`)은 음절(`회`)과 맞지 않는다(실측 — 초성 검색은 범위 밖).
- 인덱스로 가속하지 않는다(앞 `%`) — 그 프로젝트의 활성 Task 를 훑으며 거른다(Q3b). 보관 포함 검색(`archived=true`)도 같은 프로젝트 범위다. 프로젝트당 활성 Task 수에는 상한이 없으므로(2,000 은 응답 상한 — D-048 A-04) 큰 프로젝트의 검색 시간은 Phase 7 에서 측정한다(§9 U-06).
- **FULLTEXT 를 쓰지 않는 이유(실측 E09)**: ① MariaDB 에는 ngram 파서가 없다 — `WITH PARSER ngram` → 1128 `Function 'ngram' is not defined`, FT 파서 플러그인 0개(Mroonga 미설치). ② 기본 파서는 공백 단위 토큰 + `innodb_ft_min_token_size = 3` 이라 **두 음절 한국어 단어(`회의`, `예약`)를 못 찾는다**(결과 없음). 조사가 붙은 단어(`회의록`)는 통째로만 맞고, 접두 검색 `회의*` 만 동작한다 — 한국어 품질이 `LIKE` 보다 나쁘다.
- 확장 경로(P2): 검색 엔진 또는 Mroonga — ADR 필요.

## 6. 마이그레이션(구현)과 테스트 — P1-T02

### 6.1 파일과 순서 (`apps/api/src/main/resources/db/migration/`)

| V | 파일 | 모듈 | 테이블(생성 순서) | 이 파일이 의존하는 앞선 테이블 | 처음 쓰는 Phase |
|---|---|---|---|---|---|
| V1 | `V1__create_identity_tables.sql` | identity, shared | `users` → `password_reset_tokens` → `SPRING_SESSION` → `SPRING_SESSION_ATTRIBUTES` → `audit_logs` | 없음 | 2 |
| V2 | `V2__create_workspace_and_team_tables.sql` | workspace, team | `workspaces` → `workspace_members` → `teams` → `team_members` | users | 2 |
| V3 | `V3__create_project_tables.sql` | project | `projects` → `project_members` → `project_settings` → `project_views` | workspaces, workspace_members, teams, users | 2 (가입 시 기본 프로젝트 — D-012) |
| V4 | `V4__create_workflow_tables.sql` | workflow | `workflow_statuses` → `workflow_transitions` | projects | 2 (기본 상태 4종 — D-012) |
| V5 | `V5__create_task_tables.sql` | task | `tasks` → `task_participants` → `task_dependencies` → `task_activities` | projects, workflow_statuses, project_members, users | 3 |
| V6 | `V6__create_custom_field_tables.sql` | customfield | `custom_field_definitions` → `custom_field_options` → 값 8종 | projects, tasks, project_members | 4 |
| V7 | `V7__create_milestone_tables.sql` | milestone | `milestones` → `milestone_tasks` | projects, tasks | 5 |
| V8 | `V8__create_comment_and_attachment_tables.sql` | collaboration, attachment | `task_comments` → `attachments` | tasks, users | 6 |
| V9 | `V9__create_notification_tables.sql` | notification | `notifications` | users, projects, tasks, task_comments | 6 |
| V10 | `V10__create_wiki_tables.sql` | wiki, attachment | `wiki_pages` → `wiki_files` | workspaces, users | 9(위키 — 카드 W3, ADR-013 §3.2. WBS 는 V11 — 모든 DB 에 V10 이 먼저) |
| V11 | `V11__task_hierarchy_multi_level.sql` | task | (새 테이블 없음) `tasks` 변경(① `wbs_position`·범위 CHECK·채움 ② 부모 날짜 채움 ③ 깊이 장치 삭제 ④ 새 인덱스 둘·새 부모 FK) + ⑤ `task_activities` CHECK — §2.16.1 | tasks, task_activities | 9(WBS — 카드 WBS-02, D-128. WBS-14 전 공유·배포 DB 적용 금지, 배포 전 서버 DB 덤프) |
| V12 | `V12__attachment_limit_settings.sql` | workspace, project | (새 테이블 없음) `workspaces` 에 첨부 한도 두 컬럼·CHECK 둘, `projects` 에 파일 상한 컬럼·CHECK 하나 — 모두 NULL 허용, 채우기 없음 | workspaces, projects | 9(첨부 한도 — 카드 b4ad, D-148. 적용하면 되돌릴 수 없다 — 개발 DB `bootRun` 금지 규칙은 V11 과 같다) |

- 모든 Phase 가 첫날부터 전체 스키마 위에서 동작한다(모듈·Phase 로 나눈 것은 리뷰 단위와 소유를 드러내기 위함). 순서는 FK 의존 순서와 같다.
- 각 파일 머리에 정본 문서·규칙·"커밋 후 수정 금지"를 주석으로 적었다. 파일에는 `CREATE TABLE` 만 있다(데이터 시드 없음 — 기본 상태 4종·기본 프로젝트는 앱이 만든다, D-012).
- **Spring Session**(V1): 공식 DDL 을 `-- spring-session-jdbc:begin` / `-- spring-session-jdbc:end` 표지 사이에 원문 그대로 두고, 원문 SHA-256 `12681613b92971e864acd78fd83f4124fa84a167585c09286ecafcc5aaa7a5f9`(jar SHA-1 `012ba9200d149037afe924f0433fe91f77959f96`)을 주석과 테스트(`MigrationFilesTest`)에 기록했다.
- **커밋한 마이그레이션은 고치지 않는다**(CLAUDE.md §6). 스키마를 바꿀 일은 새 버전 파일로 하고(V10 = 위키, V11 = WBS — 설계 §2.16.1, ADR-014), 이 명세와 `SchemaSnapshotTest` 를 함께 고친다. 예외는 첫 커밋 전뿐이다 — V1~V9 는 아직 커밋되지 않아 P0-T08-DB 가 V5·V8 을 직접 고쳤고(D-048), 두 파일 머리에 그 사실을 주석으로 남겼다. 첫 커밋 뒤에는 V1~V9 모두 불변이다.
- MariaDB DDL 은 트랜잭션이 아니다(문마다 암묵 커밋) — 파일 중간에서 실패하면 일부 테이블이 남는다. 로컬·테스트에서 실패한 마이그레이션은 DB 초기화로 복구한다(운영 DB 금지). 빈 DB 적용 테스트가 게이트다.
- **Flyway 12.4 경고(실측 그대로)** — 기동할 때마다 한 번:
  `o.f.c.internal.database.base.Database : Using MariaDB 12.3 which is newer than the version Flyway has been verified with. The latest verified version of MariaDB is 11.7.`
  (D-038 의 판단대로 경고만 내고 동작 — 12.3 에서 실제 마이그레이션 테스트로 위험을 관리.) 그 밖에 Flyway 가 V1 적용 중 서버 노트 2건을 WARN 으로 전달한다: `DB: Name 'SPRING_SESSION_PK' ignored for PRIMARY key. (SQL State:  - Error Code: 1280)`, `DB: Name 'SPRING_SESSION_ATTRIBUTES_PK' ignored for PRIMARY key. (… Error Code: 1280)` — 공식 DDL 의 PK 이름을 MariaDB 가 무시한다는 뜻으로 무해하다.

### 6.2 자동 테스트 (`apps/api/src/test/java/com/taskflow/migration/**`, 74건)

기존 싱글턴 베이스 `com.taskflow.support.IntegrationTest`/`MariaDbTestContainer`(compose 와 같은 cnf 복사, D-030·D-035)를 그대로 쓴다. 제약 테스트는 테스트마다 JDBC 연결 하나를 열어 **트랜잭션 안에서 실행하고 항상 롤백**한다 — 같은 DB 를 쓰는 다른 통합 테스트에 데이터를 남기지 않는다. 오류 코드와 함께 **거부한 제약 이름**까지 확인해 다른 제약이 우연히 막아 통과하는 거짓 녹색을 막는다.

| 클래스 | 건수 | 확인하는 것 |
|---|---|---|
| `MigrationHistoryTest` | 2 | ① 애플리케이션 DB: Spring Boot Flyway 가 V1~V11 을 순서대로 성공 적용(`flyway_schema_history` 11행, 실패 0 — V11 은 V10 뒤) ② **빈 DB**(root 로 새 DB 생성 → 앱 사용자에게만 권한)에 앱 사용자 권한으로 Flyway 실행 → 11개 성공(현재 버전 11, `flyway_schema_history` 11행 모두 성공)·`validate` 통과·테이블 36개·두 번째 실행은 할 일 없음 |
| `MigrationFilesTest` | 5 | 파일이 정확히 V1~V11, Spring Session 블록 SHA-256 = jar 원문, 금지 구문 없음(`utf8mb4_bin`, `SET NULL`, `ON UPDATE CASCADE`, `CURRENT_TIMESTAMP`/`NOW(`, `USE`·`CREATE DATABASE`, `TRUNCATE`·`RENAME`·임시 테이블, 검사 끄기, V1~V10 은 `DROP/INSERT/UPDATE/DELETE` 도), V11 은 `tasks`·`task_activities` 의 ALTER 와 `tasks` 채우기 UPDATE 셋뿐(version·`updated_at` 대입 없음), 업무 테이블 34개 옵션 명시 |
| `SchemaSnapshotTest` | 5 | ④ 테이블 36개와 테이블별 [컬럼·인덱스·FK·CHECK] 개수(합계 **296·137·79·105** — V10 이 15+12 · 8+5 · 6+3 · 7+5 를 더했고, V11 이 `tasks` 를 컬럼 −2+1 · 인덱스 −2+2 · FK 다시 만듦 · CHECK −2+1), 엔진·콜레이션(nopad **39**개 정확한 목록, utf8mb4_bin 은 JSON 5개뿐), FK 규칙(RESTRICT **77** + CASCADE 2, 이름 스키마 유일), 자동 `fk_` 인덱스 0, 생성 컬럼 3개 |
| `IdentityWorkspaceConstraintsTest` | 12 | INV-01~07, 29~32, 36 |
| `TaskConstraintsTest` | 15 | INV-08~16, 31~35, 38 — V11 뒤 INV-14 는 같은 프로젝트 부모(1452/1451)·자기 참조(4025)·DB 가 깊이 2 를 받음, INV-35 에 `wbs_position` 범위 |
| `CustomFieldConstraintsTest` | 8 | INV-17~22, 34, 35 |
| `CollaborationConstraintsTest` | 14 | INV-23~28, 31, 34, 37, **39~43**(P0-T08-DB: INV-39 재정의 — `cause` 계약 6값·NOT NULL·기본 `USER`, INV-41 `field` ⇔ `UPDATED`, INV-42 삭제된 댓글 본문 NULL, INV-43 첨부 1바이트 이상) |
| `ContractEnumAlignmentTest` | 1 | (P0-T08-DB) DB 코드 CHECK 14개의 허용 목록 = 계약 enum(`TaskActivityCause`·`Priority`·`StatusCategory`·`NotificationType` 등) — 계약 파일은 빌드가 `taskflow.contract.path` 로 넘김, 없으면 건너뜀(통과 아님) |
| `MemberRemovalOrderTest` | 2 | D-019a·P-03 절차: 프로젝트 구성원(담당 — 보관된 Task 포함 — · 참여 · USER 값을 모두 정리해야 삭제), 워크스페이스 구성원(프로젝트 멤버십 · 소유권 · 팀 소속 정리 후 삭제) |
| `ParentFkConcurrencyTest` | 4 | INV-14 동시성(READ COMMITTED, D-042) — V11 뒤 남은 DB 가드(같은 프로젝트·자기 참조, WBS-02 가 다시 씀): 커밋 전 부모 아래 자식은 부모 롤백 뒤 1452, 커밋 전 자식이 있는 부모를 다른 프로젝트로 옮기기는 1451, 반대 순서는 1452 — 뒤쪽 세션이 `LOCK WAIT` 에 들어간 것을 root 로 관찰한 뒤 앞쪽을 끝낸다 · 자기 참조 INSERT·UPDATE 4025. 이 테스트만 실제로 커밋하고 끝에 지운다 |
| `TaskHierarchyMigrationTest` | 2 | (WBS-02) AC-378: V11 뒤 구조(깊이 컬럼 없음·`wbs_position` NOT NULL·새 부모 FK·새 인덱스 둘·`SUBTASK_ROLLUP` 허용) · AC-379: 새 DB 를 Flyway `target 10` 까지 → 한 단계 부모들(한쪽 날짜만 있는 자식·보관된 부모의 함께/스스로 보관된 자식 포함) → V11: 형제 순서 65,536 × (created_at, id) 순위·부모 날짜·다른 컬럼과 활동·알림 그대로 |
| `NopadCollationTest` | 3 | ③ D-041 P-08 재검증: 끝 공백 코드 값 4025 거부, 끝 공백만 다른 키 공존·`=` 구분, 서버 비교 동작 고정 |
| `WikiSchemaMigrationTest` | 5 | (카드 W3) INV-44~48: 다른 워크스페이스의 부모 1452·`parent_id = id` 4025·워크스페이스 변경 1451/1452 · 휴지통 세 컬럼 조합 4025·다른 워크스페이스의 묶음 뿌리 1452 · 본문 `JSON_VALID`·정확히 1,048,576 바이트 통과 / +1 바이트·한글로 넘긴 바이트 4025·`content` 기본값 없음 1364·제목·`position`·`content_schema` · 위키 파일의 같은 워크스페이스 페이지 1452·저장 키·MIME·크기·삭제 짝 · 영구 삭제 순서 — 테스트가 실행하는 순서(파일 → 잎부터 → 다른 묶음 루트로 → 남은 자식 → 뿌리의 휴지통 표시를 비운 뒤 → 뿌리 삭제 — 뿌리의 자기 참조도 1451; 서비스의 순서는 §2.35·INV-48) |
| `InvariantCoverageTest` | 1 | `@DisplayName` 의 INV 번호로 INV-01~INV-48 이 모두 테스트되는지 확인(불변식을 추가하면 숫자와 테스트를 함께 늘린다) |

실행: `cd apps/api && ./gradlew test`(마이그레이션만 `./gradlew test --tests 'com.taskflow.migration.*'`). 실행 기록:
- P1-T02(2026-10-25): 마이그레이션 65건 전부 통과, 전체 143건 중 142건 통과 — 실패 1건은 `ContractDriftTest.errorCodesMatchTheContract`(계약에만 있는 ErrorCode 42개, 계약 확정 전이라 Queen 이 예고한 실패).
- **P0-T08-DB(2026-10-25)**: `./gradlew build` 성공 — 전체 **269건 전부 통과**(변경 전 기준선 265건 → +4: INV-41·42·43 테스트 3건 + `ContractEnumAlignmentTest` 1건; INV-39 는 재정의), 그중 마이그레이션 **69건**. `ContractDriftTest` 6건도 이 실행에서는 통과했다.

### 6.3 일부러 깨 본 결과 (테스트가 정말 잡는가)

마이그레이션 파일을 백업한 뒤 아래처럼 바꿔 `com.taskflow.migration` 테스트를 돌리고, 끝나면 원본으로 되돌렸다(9개 파일 SHA-256 일치 확인).

| 회차 | 바꾼 것 | 실패한 테스트 |
|---|---|---|
| A | `fk_tasks__workflow_statuses` 삭제 | INV-10, INV-11, 스냅샷(개수·FK 규칙) — 4건 |
| B | `workspace_members.role`·`tasks.priority` 를 `utf8mb4_bin` 으로 | `NopadCollationTest`(끝 공백 코드), 스냅샷(콜레이션), `MigrationFilesTest`(금지 구문) — 3건 |
| C | `fk_tasks__tasks__parent` 삭제 | INV-14, `ParentFkConcurrencyTest` 2건("잠금 대기에 들어가지 않았다"), 스냅샷 2건 — 5건 |
| D | `uq_workspace_members__personal_workspace_id`·`ck_task_field_text_values__field_type`·`ck_task_activities__description_without_values` 삭제 + Spring Session `BLOB`→`LONGBLOB` | INV-02, INV-19, INV-40, Spring Session 체크섬, nopad(값 테이블 타입 CHECK 가 없어 다른 코드로 거부), 스냅샷 — 6건 |
| E (P0-T08-DB) | 댓글 CHECK 를 **D-048 A-01 의 원래 식**으로(`body IS NOT NULL` 제거) | INV-42 1건 — 살아 있는 댓글의 NULL 본문이 통과해 "거부돼야 함" 실패. 나머지 68건 통과(개수·이름이 같아 스냅샷은 못 잡음 → 행 단위 부정 테스트가 유일한 방어선) |
| F (P0-T08-DB) | `ck_task_activities__field_matches_type` 삭제 | INV-41, 스냅샷(CHECK 개수) — 2건 |
| G (P0-T08-DB) | `cause` 를 `NULL` 허용·기본값 없음으로 + 첨부 CHECK 를 `size_bytes >= 0` 으로 | INV-39("생략하면 USER" 단언), INV-43(0바이트 통과) — 2건 |
| H (P0-T08-DB) | `cause` 허용 목록에서 `PARENT_RESTORED` 제거 | INV-39(계약 값 삽입 실패), `ContractEnumAlignmentTest`(계약 `TaskActivityCause` 와 불일치 — `could not find ["PARENT_RESTORED"]`) — 2건 |

카드 W3(2026-11-24): V10 의 네 곳 — 부모 복합 FK → 단일 FK, 휴지통 세 컬럼 CHECK → 두 컬럼, `OCTET_LENGTH` → `CHAR_LENGTH`, 파일 복합 FK → 단일 FK — 을 한 번에 깨서 `WikiSchemaMigrationTest` 5건 중 INV-44~47 의 4건이 실패함을 확인하고 원복했다(파일 비교 일치). `ArchitectureRulesTest` 는 `MODULES` 에서 `wiki` 를 빼면 AR-01, 허용 목록 줄을 빼면 AR-07 이 실패했다.

P0-T08-DB 회차(E~H)는 `./gradlew test --tests 'com.taskflow.migration.*'` 로 돌렸고, 회차마다 V1~V9 를 변경 후 상태로 되돌려 SHA-256 9개가 모두 일치함을 확인했다.

## 7. 결정 로그와의 관계

### 7.1 준수 요약

| 결정 | 이 스키마에서 |
|---|---|
| D-005 | Flyway 가 스키마의 유일한 소유자, 앱 DDL 없음, Spring Session 자동 스키마 초기화 끔 |
| D-006 | 모든 ID `UUID`(네이티브), 앱 생성 UUIDv7, DB 기본값 없음 |
| D-007 | 시각 `DATETIME(6)` UTC·DB 기본값 없음, 날짜 `DATE`, `users.time_zone`(IANA, 기본 `Asia/Seoul`) |
| D-008 | 이름 규칙 + D-041 P-06(역할 접미사 `__<역할>`, 64자 축약) |
| D-009 | `version` 14개 테이블(D-009 8 + D-041 P-04 6) |
| D-012 | `password_reset_tokens`(SHA-256 해시만·30분 만료·1회용 `used_at`), Spring Session 공식 DDL(체크섬 기록), 이메일 정규화 유니크 |
| D-013 | 역할 코드·PERSONAL 1개·PERSONAL 구성원 1명(D-041 P-05), 팀은 권한 없음 |
| D-014 | 개인 Todo 전용 테이블 없음 — PERSONAL 워크스페이스 프로젝트의 `tasks` |
| D-015·D-015a | 상태 카테고리·한영 이름·기본 1개·전환 규칙·`completed_at`, 카테고리 불변(D-041 P-02) |
| D-016 | `priority` VARCHAR + CHECK, 기본 `NONE` |
| D-017 | ~~부모 같은 프로젝트(복합 FK) + 깊이 1 DB 강제(D-041 P-01)~~ — **Superseded by D-128**: V11(WBS-02)이 깊이 장치를 지웠다. 같은 프로젝트는 부모 FK `(project_id, parent_task_id) → tasks(project_id, id)`, 깊이·순환은 앱 불변식 |
| D-018·D-018a | Task `archived_at`·`archived_by`·`archived_via_parent` + CHECK, 프로젝트·상태·필드·옵션·마일스톤 보관, 워크스페이스 보관 컬럼은 미사용(P2) |
| D-019·D-019a·D-019b | 복합 키·FK 전부 `(project_id, id)` 순서(D-041 P-07), 구성원 제거 정리 순서(P-03, `erd-v1.md` §6.3), 소유자는 워크스페이스 구성원(FK) + 명시적 MANAGER(앱) |
| D-020 | 담당자 복합 FK, `task_participants` PK `(task_id, user_id)` |
| D-021·D-021b | 정의·옵션·값 8종, 타입 고정 FK, `field_key` 규칙·보관 포함 유니크, `DECIMAL(38,9)`(유효 15자리·소수 9자리는 앱 검증), TEXT 5,000자, MULTI 행 단위, USER = 프로젝트 구성원 |
| D-022 | `task_dependencies`(같은 프로젝트·중복·자기 참조 금지, `type` = FINISH_TO_START), 순환은 앱, `start_date ≤ due_date` CHECK |
| D-023 | `milestones` + `milestone_tasks`(같은 프로젝트, Task 당 1개) |
| D-024·D-046 | 대댓글 같은 Task FK, 소프트 삭제, `edited_at`, 10,000자, **삭제 시 본문 NULL**(D-046 — `ck_task_comments__body_matches_deleted`, INV-42) |
| D-025 | 첨부 메타데이터(파일명·저장 키·판별 MIME·크기·sha256·소프트 삭제), 댓글 첨부 같은 Task FK, **크기 ≥ 1**(D-048 A-20, INV-43) |
| D-026 | `notifications` + `UNIQUE(recipient_id, dedupe_key)`. 접근을 잃은 수신자의 알림은 지우지 않고 조회에서 제외(D-046 — 앱) |
| D-027·D-027a·D-044 | `task_activities`(type·field·customFieldId·**cause**·JSON 전후 값, 설명 변경은 값 없음 CHECK), `audit_logs`(추가 전용, FK 없음 — P-09, **`event_type` 허용 목록 정본 = §2.5 표**, D-027a 의 로그아웃·비밀번호 변경·Task 보관/복원 포함) |
| D-048 | A-01 댓글 본문 삭제의 스키마 표현(§7.4 X-04), A-02 `cause` NOT NULL DEFAULT `'USER'` + 계약 6값 CHECK, A-04 2,000 은 응답 상한(§1.9·§1.13·§3), A-20 `size_bytes > 0`, A-21 `field` ⇔ `UPDATED`(§7.4 X-05), A-23 개수 상한은 앱(§1.13) |
| D-049 | 추가 상한(하위 Task 200·대댓글 500·의존성 100 — 앱, §1.13), D-011 의 2,000 = 응답 상한 정정 |
| D-029 | 테이블별 소유 모듈(`erd-v1.md` §1.1) |
| D-035·D-041 P-08 | 기본 `utf8mb4_uca1400_ai_ci` 명시, 정확 일치 37개 `utf8mb4_nopad_bin` |
| D-042 | READ COMMITTED 에서 깊이 가드 동시성 재검증(`ParentFkConcurrencyTest`) |

### 7.2 P0-T04 제안의 결정 결과 (D-041)

| ID | 제안 | 결정 | 구현 |
|---|---|---|---|
| P-01 | Task 깊이 1을 DB 가 강제(`depth`·`parent_depth`·자기 참조 FK) | 수락 → **V11 이 걷어냄**(D-128 — 하위 트리 이동이 불가능해서) | V5 → V11, 테스트 INV-14·동시성(V11 뒤 같은 프로젝트·자기 참조) |
| P-02 | `tasks.status_category` 사본 + 복합 FK, `completed_at ⇔ DONE`, 카테고리 불변 | 수락(D-015a) | V5, INV-11·INV-12 |
| P-03 | 구성원 제거에 USER 값 삭제·보관된 Task 포함·소유권 이전·팀 소속 삭제 | 수락 → D-019a 보강 | `MemberRemovalOrderTest` |
| P-04 | `version` 6개 테이블 추가 + C-01: 그 수정 요청도 `version` 필수 | 수락 | V1~V3 |
| P-05 | PERSONAL 워크스페이스 구성원 1명 DB 강제 | 수락 | V2, INV-02 |
| P-06 | 이름 규칙 보강(역할 접미사, 64자 축약) | 수락 — 역할 접미사는 결정 로그 예시대로 `fk_<table>__<ref>__<역할>` | V1~V9 FK 14개 |
| P-07 | 복합 키 `(project_id, id)` 순서 | 수락 | 전 테이블 |
| P-08 | 정확 일치 컬럼 `utf8mb4_nopad_bin` | 수락(D-035 보정) | 37개 컬럼, `NopadCollationTest` |
| P-09 | `audit_logs` FK 없음 + `shared` 소유 | 수락 | V1 |
| P-10 | "생성 컬럼에는 FK 불가" 전제 정정 기록 | 기록됨 | 설계 영향 없음 |

### 7.3 결정 로그에 없던 세부를 이 명세가 정한 것

| ID | 내용 | 현재 상태 |
|---|---|---|
| N-01 | 프로젝트 `status` 값·기본 `ACTIVE` | **D-040 으로 확정**(계약과 일치) |
| N-02 | 마일스톤 `due_date` 필수 | 계약과 일치 |
| N-03 | 길이 상한(표시 이름 50, 이름류 100, 상태 이름 50, 제목 200, 설명 1,000/2,000/5,000/20,000, 댓글 10,000, TEXT 값 5,000, 파일명 255, 이메일 254, 시간대 64) | 계약 `maxLength` 와 일치 |
| N-04 | `tasks.position` 규칙 | **D-041 C-02 로 확정**(서버만, API 미노출) |
| N-05 | 해시는 `BINARY(32)` | — |
| N-06 | 시각 컬럼에 DB 기본값 없음 | `MigrationFilesTest` 로 강제 |
| N-07 | `project_views` 최소 설계 | 미사용(§1.12, C-05) |
| N-08 | `notifications.dedupe_key` NOT NULL + 유형별 필수 참조 CHECK | INV-27·28 |
| N-09 | 값 테이블에 시각·version 없음(값 변경 = Task 수정) | — |
| N-10 | 사용자 물리 삭제 없음(MVP) → users 참조 FK 는 RESTRICT | 탈퇴는 P2(§9) |
| N-11 | 활동 `type`·`field`, 감사 `event_type` 은 형식 CHECK 만(목록은 계약 enum·§2.5 표) | **`cause` 는 D-048 A-02 로 목록 CHECK 로 바뀜**(계약 6값, NOT NULL). `field` 의 존재는 `type` 과 묶임(A-21) |
| N-12 | `storage_key`·`content_type` 형식 CHECK(경로 탐색 방어) | INV-26 |
| N-13 | Spring Session `PRINCIPAL_NAME` = 사용자 `id` | **D-044 로 확정** |
| N-14 | Task 의 프로젝트 간 이동 미지원 | — |
| N-15 | 색 형식 `#rrggbb`(대소문자 허용 — 계약 패턴) | INV-38 |
| N-16 | 설명(`DESCRIPTION`) 활동은 `old_value`·`new_value` 가 SQL NULL 이어야 함(CHECK) | D-044 를 DB 로 강제(이 명세가 추가) — INV-40 |
| N-17 | 감사 `event_type` 허용 목록(18개)·이벤트별 `actor_id`·`target_type`·공통 기록 규칙(`details.traceId` 등)의 정본 = §2.5 표 | P0-T08-DB(A-11) — 이벤트 목록은 D-027·D-027a·NFR-161, **행위자·대상·`details.traceId` 세부는 이 명세가 정함**(§9 U-09) |
| N-18 | DB 코드 CHECK 의 허용 목록 = 계약 enum 을 테스트로 강제(`ContractEnumAlignmentTest`, 14개 제약) | P0-T08-DB — D-028 드리프트 방어의 DB 쪽 |
| N-19 | 앱이 강제하는 개수 상한마다 그것을 세는 인덱스를 지정(풀 스캔 없음) | §1.13 |

### 7.4 Queen 소유 문서와의 불일치
| ID | 내용 | 상태 |
|---|---|---|
| X-01 | `CLAUDE.md` §6·`database-engineer.md` 의 `utf8mb4_unicode_ci` | **해소** — 두 문서가 `utf8mb4_uca1400_ai_ci` + `utf8mb4_nopad_bin`(D-035/D-041)으로 고쳐졌다 |
| X-02 | P0-T04 과제 카드 전제 (b) "생성 컬럼에는 FK 불가" | D-041 P-10 으로 정정 기록 |
| X-03 | 과제 카드 "칸반 열 안 순서 정의" vs 계약 `BoardSort` | D-041 C-02 로 해소(컬럼 유지·API 미노출) |
| X-04 | **D-048 A-01 의 CHECK 식** `(deleted_at IS NULL AND char_length(body) BETWEEN 1 AND 10000) OR (deleted_at IS NOT NULL AND body IS NULL)` 은 `body` 를 NULL 허용으로 바꾸면 **살아 있는 댓글의 NULL 본문을 통과시킨다**(UNKNOWN — 실측 E16, §1.14) | 구현은 첫 항에 `body IS NOT NULL` 을 더했다(결정의 의도 그대로). 원래 식으로 되돌리면 INV-42 가 실패함을 확인(§6.3 E). **결정 로그 식 보정 제안**(Queen) |
| X-05 | **D-048 A-21 문구** "`field` 는 `type = 'UPDATED'` 일 때만 값" 은 한 방향(field → UPDATED)만 말한다 | 계약 `TaskActivity.field`("`UPDATED` 일 때 바뀐 항목, 그 밖에는 null")와 type/field 표(UPDATED 행은 모두 field 가 있고 값 형식이 field 별로만 정의됨)에 따라 **양방향** `(type = 'UPDATED') = (field IS NOT NULL)` 으로 구현(INV-41). **문구 보강 제안**(Queen) |
| X-06 | `deploy/docker/mariadb/conf.d/taskflow.cnf` 주석 "정확히 일치해야 하는 식별 문자열 … 은 마이그레이션에서 컬럼에 utf8mb4_bin 을 명시한다(D-035)" | 낡음 — D-041 P-08 로 `utf8mb4_nopad_bin`. devops 소유 파일이라 고치지 않았다(주석만 — 동작 영향 없음) |

## 8. 계약(API) 이름 정합

처음(P0-T04)에는 `contracts/openapi.yaml`(0.1.0-draft, 2026-10-25 09:28 판)의 `components.schemas` 135개로, **P0-T08-DB 에서는 현재 계약(P0-T08-API 반영판 — `components.schemas` 138개)으로 다시** 파싱해, 테이블별로 **컬럼의 camelCase ↔ 그 테이블을 나타내는 스키마의 속성**을 기계적으로 대조했다(`xxx_id` ↔ `xxx` 객체·`xxxId`, `xxx_by` ↔ `xxxBy` 객체는 같은 것으로 봄). 재대조 결과: 계약에만 있는 속성은 모두 파생·확장 필드(§8.3 오른쪽 열), 컬럼에만 있는 것은 모두 의도된 내부 컬럼(§8.3 가운데 열)이고, P0-T04 때 남았던 차이(`version` 5개 리소스, `TaskActivity.cause`)는 계약 쪽에서 해소됐다(§8.2). 코드 값 목록은 `ContractEnumAlignmentTest` 가 계약 enum 과 CHECK 를 직접 비교한다(§6.2). 계약은 수정하지 않았다.

### 8.1 계약에 맞춰 스키마를 고친 것 (P0-T04 에서 해소)

| 계약 | 고치기 전 | 고친 뒤 | 테스트 |
|---|---|---|---|
| `WorkspaceMember.joinedAt`, `ProjectMember.joinedAt`, `TeamMember.joinedAt` | `created_at` | `joined_at` (3개 테이블) | 픽스처 전반 |
| `Attachment.fileName` | `original_filename` | `file_name` (+ `ck_attachments__file_name_not_blank`) | INV-26 |
| `Attachment.uploadedBy` | `uploader_id` | `uploaded_by` (+ `fk_attachments__users__uploaded_by`, `ix_attachments__uploaded_by`) | INV-25·26 |
| `TaskActivity.type` / `.field` / `.customFieldId` | `activity_type` / `field_name`(자유 문자열) | `type` / `field`(코드) / **`custom_field_id` 추가** + `field = 'CUSTOM_FIELD'` ⇔ `custom_field_id` CHECK | INV-37 |
| `TaskDependency.type` (`DependencyType`: `FINISH_TO_START`) | 컬럼 없음 | **`type` 추가**(DEFAULT `'FINISH_TO_START'` + CHECK) | INV-38 |
| `Task.description` `maxLength: 20000` | `TEXT` + ≤ 10,000 CHECK (TEXT 는 4바이트 문자 16,383자가 한계) | `MEDIUMTEXT` + ≤ 20,000 CHECK | INV-38 |
| 색 `pattern: '^#[0-9a-fA-F]{6}$'` | CHECK 가 소문자만 허용 | CHECK 를 계약 패턴과 같게 | INV-38 |

### 8.2 계약 쪽 후속 항목 (D-041 결정) — P0-T08-DB 재대조 시점 상태

| ID | 항목 | 결정 | 상태 (현재 계약 기준) |
|---|---|---|---|
| C-01 | `version` 범위 | D-009 원칙대로 P-04 의 6개 리소스 수정 요청에도 필수 | **반영됨** — `UpdateCurrentUserRequest`·`UpdateTeamRequest`·`UpdateWorkspaceMemberRequest`·`UpdateProjectMemberRequest`·`ReplaceWorkflowTransitionsRequest` 의 `required` 에 `version`, 응답에도 `version`(재대조에서 5개 리소스 모두 일치) |
| C-02 | 칸반 수동 순서 | `tasks.position` 유지·API 미노출, 수동 정렬은 P1(Phase 미배정) | 변경 없음 — 계약 `BoardSort` 가 "수동 카드 순서는 MVP 범위가 아니다"(P1 에 `beforeTaskId`/`afterTaskId` 제안 유지) |
| C-03 | 구성원 제거 설명 | P-03 절차 반영 | **반영됨** — `removeProjectMember`·`removeWorkspaceMember` 가 보관된 Task 포함·USER 필드 값 삭제·`cause = MEMBER_REMOVED` 를 명시(`erd-v1.md` §6.3) |
| C-04 | NUMBER 값 정밀도 | D-021b: 유효 15자리·소수 9자리, BigDecimal 파싱 | **반영됨** — 값 스키마 설명·`OUT_OF_RANGE` |
| C-05 | 저장된 뷰 API | P2(FR-033·A-17) — 테이블은 미사용 | 없음 |
| C-06 | 팀·워크스페이스 보관 | 팀 MVP 보관 없음(D-044), 워크스페이스 P2(D-018a) | 없음 |
| C-07 | `Attachment.contentType` 127 vs `VARCHAR(255)` | 무해 — 계약 127 이 정본 | 없음 |
| C-08 | 활동 원인 `cause`(D-044) | **D-048 A-02 로 계약이 정본**: 필수·NULL 없음, 6값 `USER`·`MEMBER_REMOVED`·`ROLE_CHANGED`·`STATUS_ARCHIVED`·`PARENT_ARCHIVED`·`PARENT_RESTORED` | **반영됨, DB 를 계약에 맞춤**(P0-T08-DB) — `cause` NOT NULL DEFAULT `'USER'` + `ck_task_activities__cause`(6값), 초안 이름 `ROLE_CHANGED_TO_VIEWER` 폐기. 일치는 `ContractEnumAlignmentTest` 가 강제 |
| C-09 | 첨부 크기·댓글 본문 | D-048 A-20 `sizeBytes` ≥ 1, D-046 삭제된 댓글 `body` null | **일치** — 계약 `Attachment.sizeBytes.minimum: 1` ↔ `ck_attachments__size_positive`, `Comment.body` `[string, null]`(삭제 시 null) ↔ `body` NULL 허용 + `ck_task_comments__body_matches_deleted` |

### 8.3 이름 대응표 (노출 컬럼 → JSON)

| 테이블 | 컬럼 → JSON (camelCase) | 노출하지 않는 컬럼(내부) | 계약의 파생·확장 필드(컬럼 없음) |
|---|---|---|---|
| users | id, email, display_name→displayName, locale, time_zone→timeZone, version, created_at, updated_at | password_hash | personalWorkspaceId(← `workspaces.personal_owner_id`) |
| workspaces | id, type, name, description, version, created_at, updated_at | created_by, personal_owner_id, archived_at(미사용) | myRole, memberCount |
| workspace_members | user_id→userId, role, joined_at→joinedAt, version | workspace_id(경로), workspace_type, personal_workspace_id, updated_at | displayName, email |
| teams | id, workspace_id, name, description, version, created_at, updated_at | created_by, archived_at(미사용) | memberCount |
| team_members | user_id, joined_at | team_id(경로), workspace_id | displayName, email |
| projects | id, workspace_id, team_id, name, description, status, start_date, due_date, owner_id→ownerId(+owner), archived_at, version, created_at, updated_at | — | workspace, team, owner, myRole, memberCount, taskCounts, archived |
| project_members | user_id, role, joined_at, version | project_id(경로), workspace_id, updated_at | displayName, email |
| project_settings | project_id→projectId, enforce_transitions→enforceTransitions, version | created_at, updated_at | transitions(← workflow_transitions) |
| workflow_statuses | id, project_id, category, name_ko→nameKo, name_en→nameEn, position, color, is_default→isDefault, archived_at, version, created_at, updated_at | default_marker | taskCount, archived |
| workflow_transitions | from_status_id, to_status_id | project_id, created_at | — |
| tasks | id, project_id, parent_task_id, status_id, title, description, assignee_id, priority, start_date, due_date, completed_at, archived_at, archived_by→archivedBy(UserSummary), archived_via_parent, created_by→createdBy(UserSummary), version, created_at, updated_at | wbs_position (D-130), position(C-02), status_category(`status.category`·`TaskRef.statusCategory` 로 노출) | project, parentTask, status, assignee, participants·participantIds(← task_participants), subtasks, subtaskCount, ancestors·depth·wbsCode·progress(← 골격 또는 사슬 — D-130·D-131, WBS), milestone(← milestone_tasks), customFieldValues(← 값 테이블), overdue, dueSoon(사용자 시간대), archived |
| task_dependencies | id, predecessor_task_id, successor_task_id, type, created_at | project_id, created_by | predecessor, successor, scheduleConflict |
| task_activities | id, task_id, actor_id→actor(UserSummary), type, field, custom_field_id, cause, old_value, new_value, created_at | project_id | — |
| custom_field_definitions | id, project_id, field_key, name, field_type, required, position, settings, archived_at, version, created_at, updated_at | — | options, archived |
| custom_field_options | id, field_id, label, color, position, archived_at, version | created_at, updated_at | archived |
| `task_field_*_values` | field_id→fieldId, field_type→fieldType, `<type>_value`/option_id/user_id → **value** | task_id, project_id | user(USER 값) |
| milestones | id, project_id, name, description, due_date, status, archived_at, version, created_at, updated_at | — | taskCounts, archived |
| milestone_tasks | (Task 의 `milestone`, `LinkMilestoneTasksRequest.taskIds`) | project_id, created_at | — |
| task_comments | id, task_id, parent_comment_id, author_id→author, body(삭제 시 null — DB 값도 NULL, D-046), edited_at, deleted_at, version, created_at, updated_at | deleted_by | attachments, deleted, replies |
| attachments | id, task_id, comment_id, uploaded_by→uploadedBy, file_name→fileName, content_type, size_bytes, created_at | storage_key, sha256, deleted_at, deleted_by | previewable |
| notifications | id, type, actor_id→actor, project_id→project, task_id→task, comment_id, created_at, read_at | recipient_id(본인), dedupe_key | read |
| audit_logs · password_reset_tokens · SPRING_SESSION* · project_views | (계약에 없음) | 전부 | — |

## 9. 미해결 문제

| ID | 문제 | 필요한 결정·작업 | 담당 |
|---|---|---|---|
| U-04 | 사용자 탈퇴·익명화 — 모든 users FK 가 RESTRICT | P2 설계(D-046 — 탈퇴는 범위 밖) | Queen |
| U-06 | 대표 규모 성능(실제 분포·동시성) + **프로젝트당 활성 Task 2,000 초과**(2,000 은 응답 상한일 뿐 데이터 상한이 아님 — D-048 A-04). 리스트 기본 정렬 `createdAt,desc`(Q12)는 받쳐 주는 인덱스가 없어 page 0 도 프로젝트 행 전체를 filesort 하고, 보드 기본 정렬(Q13)·제목 검색(Q3b)도 활성 Task 전체가 대상이다(10,000행 표본 수 ms — 실측 E17) | Phase 7 성능 시나리오에 '활성 Task 2,000 초과 프로젝트'를 넣어 측정. 필요가 보이면 `ix_tasks__project_id_archived_at_created_at` 와 우선순위 숫자 랭크 생성 컬럼을 새 버전 마이그레이션으로 추가(§3). **V5 가 첫 커밋 전인 지금 넣을지는 Queen 판단** | qa·backend·database-engineer |
| U-09 | 감사 이벤트 표(§2.5)의 행위자·대상(`target_type`)·`details.traceId` 세부는 결정 로그에 없어 이 명세가 정했다(이벤트 **목록**은 D-027·D-027a·NFR-161 그대로) | 확인. 앱 enum(`shared`)은 이 표와 같아야 한다 — Phase 2 에서 enum 과 표를 비교하는 테스트 권장 | Queen → backend |
| U-10 | D-048 A-01 식의 3값 논리 구멍(§7.4 X-04)·A-21 문구의 방향(X-05) | 결정 로그 문구 보정 | Queen |

해소: U-01 계약 동기화(C-01·C-03·C-04·C-08 모두 계약에 반영 — §8.2) · U-02 상태 보관 시 보관된 Task 는 옮기지 않고 복원 때 기본 상태로(D-046) · U-03 삭제된 댓글 본문은 DB 에서도 지운다(D-046 → `body` NULL + CHECK, INV-42) · U-05 접근을 잃은 수신자의 알림은 조회에서 제외(D-046) · U-07 값 테이블 8종의 소유 모듈 = `customfield`(D-046) · U-08 연결 격리 수준 READ COMMITTED 설정과 단언 테스트(`TransactionIsolationTest`, P1-T06 — D-049 에서 JDBC URL 로도 강제).

해소된 P0-T04 미해결: 결정 승인(→ D-041), `version` 범위(→ C-01), `position` 유지(→ C-02), NUMBER 정밀도(→ D-021b), nopad 재검증(→ `NopadCollationTest`), Flyway 12.4 경고 실측(→ §6.1).

## 부록 A. MariaDB 실측 기록

> 이 부록은 **P0-T04 설계 단계의 스파이크 기록**이다(E16·E17 만 P0-T08-DB 가 최종 스키마로 잰 기록). 그때 DDL 초안은 정확 일치 컬럼에 `utf8mb4_bin` 을, FK 역할 접미사에 밑줄 하나(`fk_tasks__users_created_by`)를 썼다 — 최종 스키마는 D-041 결정에 따라 `utf8mb4_nopad_bin`·`fk_tasks__users__created_by` 로 바뀌었고(§7.2), 그 밖의 구조·제약은 같다. 최종 스키마의 검증은 §6 의 자동 테스트다.


### A.1 환경
- 스파이크 컨테이너: `mariadb:12.3` → **12.3.3-MariaDB-ubu2404**(포트 publish 없음, 설정 파일 없이 기동), 폴백 확인용 `mariadb:11.8` → **11.8.9-MariaDB-ubu2404**(같은 조건). 11.8 이미지는 이 작업을 위해 받았다가 컨테이너와 함께 지웠다. 스파이크 컨테이너는 작업 종료 시 모두 제거한다(작업 보고서에 제거 확인 기록). compose 의 `taskflow-*` 컨테이너와 다른 프로젝트 컨테이너는 건드리지 않았다.
- 서버 기본값(12.3.3 실측): `utf8mb4` / `utf8mb4_uca1400_ai_ci`, `character_set_collations` 의 utf8mb4 → uca1400_ai_ci, `lower_case_table_names = 0`, `sql_mode = STRICT_TRANS_TABLES,ERROR_FOR_DIVISION_BY_ZERO,NO_AUTO_CREATE_USER,NO_ENGINE_SUBSTITUTION`, `innodb_ft_min_token_size = 3`, `system_time_zone = UTC`(`time_zone = SYSTEM`), `check_constraint_checks = 1`, `foreign_key_checks = 1`, `innodb_default_row_format = dynamic`. (compose 서버의 `default-time-zone = '+00:00'` 등은 devops 실측·`taskflow.cnf`.)
- 방법: DDL 초안 V1~V9 를 빈 DB(`CREATE DATABASE taskflow CHARACTER SET utf8mb4 COLLATE utf8mb4_uca1400_ai_ci`)에 순서대로 적용(`--show-warnings`) → 사례를 한 줄씩 `mariadb -e` 로 실행해 오류 코드를 기대값과 비교.
- P0-T08-DB 스파이크(E16·E17, §2 재생성): `mariadb:12.3` → 12.3.3, **공용 cnf(`taskflow.cnf`)를 컨테이너에 복사**해 기동(실측 `collation_server = utf8mb4_uca1400_ai_ci`, `time_zone = +00:00`, 전역 격리 `READ-COMMITTED`, `sql_mode` 12.3.3 기본), 포트 publish 없음, 작업 끝에 제거. compose 의 `taskflow-mariadb-1` 은 건드리지 않았다. 최종 V1~V9 적용 경고는 Spring Session PK 이름 2건(1280)뿐.

### A.2 실험

| ID | 확인한 것 | 결과 | 반영 |
|---|---|---|---|
| E00 | 서버 기본값 | A.1 | §1.3·§1.11 |
| E01 | 네이티브 `UUID`, `UUID_v7()` | `UUID_v7()` 존재(11.8.9 도). v7 값이 `ORDER BY id` 에서 시간순, 대문자 입력은 소문자로 표시, `'not-a-uuid'` → 1292 | §1.2 |
| E02 | **(a)** 복합 FK `ON DELETE SET NULL` | NOT NULL `project_id` 포함 → 생성 실패(errno 150, 경고 "You have defined a SET NULL condition but column 'project_id' is defined as NOT NULL"). nullable 로 바꾸면 부모 삭제 시 `project_id`·`assignee_id` **둘 다 NULL**. RESTRICT 는 1451 로 막고, 앱이 먼저 해제하면 삭제 성공. MATCH SIMPLE: `assignee_id` NULL 이면 없는 `project_id` 도 통과 | §1.7·§1.8, `erd-v1.md` §6 |
| E03 | **(b)** 생성 컬럼과 FK | 자식·부모 쪽 VIRTUAL/STORED 모두 **생성·강제됨**(없는 부모 1452, 생성 컬럼 값을 바꾸는 부모 갱신 1451). `ON DELETE CASCADE` 허용, `ON DELETE SET NULL`·`ON UPDATE CASCADE` → 1905 "Cannot define foreign key with … clause on a generated column" | §1.7, P-10 |
| E04 | **(c)** 부분 유니크 | STORED·VIRTUAL 생성 컬럼 + UNIQUE 모두 동작(NULL 중복 허용). UUID 타입 생성 컬럼(`IF(type='PERSONAL', created_by, NULL)`) 동작. 기본 교체는 해제 → 지정 순서만 성공(반대 1062). PERSONAL 가드: 2번째 구성원 1062, 위장 타입 1452, 비OWNER 4025, 구성원 있는 워크스페이스 type 변경 1451 | §1.10 |
| E05 | **(d)** CHECK + 콜레이션 | CHECK 강제(4025). `_ci` 컬럼은 `'done'` 이 `IN ('DONE')` 통과·저장, `utf8mb4_bin` 은 거부. `utf8mb4_bin` 은 PAD SPACE(`'DONE '` 통과, `'OWNER ' = 'OWNER'` → 1), `utf8mb4_nopad_bin` → 0. `BOOLEAN` 에 7 저장됨(`= TRUE` 거짓, `IF()` 참). REGEXP CHECK 는 대소문자·후행 공백까지 거부. `(a IS NULL) = (b IS NULL)`·`CHAR_LENGTH(TRIM())` CHECK 동작. **`SET SESSION check_constraint_checks = 0` 이면 위반 값이 들어감** | §1.2·§1.3·§1.8 |
| E06 | JSON·DECIMAL·TEXT·시간대 | `JSON` = `longtext … utf8mb4_bin` + 자동 `CHECK (json_valid(col))`(이름 = 컬럼명), `DEFAULT '{}'` 가능, `JSON_TYPE(…) = 'OBJECT'` CHECK 동작. `DECIMAL(38,9)`: 29자리 정수 OK, 1e29 → 1264, 소수 10자리 → **Note 1265 로 반올림 저장**. TEXT: 한글·이모지 5,000자 OK, 이모지 16,383자 OK, 16,384자 → 1366. VARCHAR(10000)×2 → 1118. `NOW(6)` 이 세션 시간대(`+00:00`/`+09:00`/`Asia/Seoul`)마다 다름 | §1.2·§1.6 |
| E07 | **(e)** 참조 키 인덱스·이름 | 참조 컬럼 인덱스 없음 → errno 150, **비유일 인덱스 허용**, 더 긴 UNIQUE 의 앞부분 허용, 순서가 다른 인덱스 → errno 150. FK 만 만들면 InnoDB 가 `fk_…` 이름 인덱스 자동 생성. **12.3.3 은 다른 테이블의 같은 FK 이름 허용**(둘 다 강제). CHECK 이름은 테이블 범위. 65자 이름 → 1059. FK 컬럼 콜레이션 불일치 → errno 150(길이 차이는 허용). 컬럼명 `required`·`position`·`role`·`type`·`status`·`version`·`depth`·`settings`·`config`·`label`·`color`·`category`·`value`·`level` 등 사용 가능, `key` 만 예약어 | §1.4·§1.7 |
| E08 | **(f)** 값 테이블 타입 고정 | NUMBER 필드에 TEXT 값 1452, TEXT 테이블에 `field_type='NUMBER'` 위장 4025, 다른 프로젝트 필드 1452, 값이 있는 필드 타입 변경 1451 (사례 N74~N86) | §2 값 테이블 |
| E09 | 순서·검색 | `UNIQUE(col, position)` + `position = position + 1` → 1062(`ORDER BY position DESC` 일 때만 성공), 창 함수 재번호 한 문장 성공. `LIKE` 검색 결과 §5. `WITH PARSER ngram` → 1128, FT 파서 플러그인 0개, 기본 파서는 `회의`·`예약` 못 찾음, `회의*` 접두만 동작 | §4·§5 |
| E10~E12 | 볼륨 + EXPLAIN | §3 | §3 |
| E13 | 동시성 — 깊이 가드 | 세션 1: A 아래 자식 C 삽입 후 4초간 커밋 보류. 세션 2(1초 뒤): A 를 B 의 하위로 변경 시도 → 세션 1 커밋 뒤 **1451** 로 실패, 최종 상태 일관(A 최상위·C 는 A 의 하위) | P-01 |
| E14 | 폴백 11.8.9 | 최종 DDL V1~V9 적용(경고는 Spring Session PK 이름 2건뿐), 테이블 34·FK 70·CHECK 91, **사례 169/169**. 생성 컬럼 FK 동작 12.3.3 과 같음. **다른 테이블의 같은 FK 이름 → errno 121**(12.3.3 과 다름). `UUID_v7()` 존재 | §1.4·§6 |
| E15 | 계약 정합 점검 | `field`·`type`·`joined_at` 컬럼명 사용 가능(`FIELD()` 함수와 공존). null-safe `(field <=> 'CUSTOM_FIELD') = (custom_field_id IS NOT NULL)` CHECK 가 세 가지 잘못된 조합 모두 거부. `MEDIUMTEXT` 에 이모지 20,000자(80,000바이트) 저장, 20,001자 CHECK 거부. 색 CHECK `^#[0-9a-fA-F]{6}$` 가 대문자 허용·`g` 거부. `VARCHAR(7)` 에 후행 공백 1개를 넘겨 넣으면 strict 모드에서도 **잘라서 저장**(오류 아님) | §8.1 |
| E16 | (P0-T08-DB, 12.3.3 + 공용 cnf) CHECK 와 NULL | D-048 A-01 의 원래 식은 살아 있는 댓글의 `body = NULL` 을 **저장했다**(UNKNOWN → 통과). `body IS NOT NULL` 을 더한 식은 그 행·빈 본문·10,001자·본문 남은 삭제·본문 없는 복구를 모두 4025 로 거부. `cause NOT NULL DEFAULT 'USER'` + `IN (6값)`: 생략 → `USER`, 명시적 NULL → 1048, `'user'`·`'USER '` → 4025. `(type = 'UPDATED') = (field IS NOT NULL)`: 두 방향 위반 모두 4025. `size_bytes > 0`: 0·−1 → 4025. CHECK 가 둘 이상 실패하면 **정의 순서상 첫 제약**의 이름으로 보고(테스트는 한 행이 한 규칙만 어기게 만든다) | §1.14, INV-39·41~43 |
| E17 | (P0-T08-DB) 계약 기본 정렬의 계획 — 프로젝트 1개에 Task 12,000(활성 10,000 = 응답 상한의 5배), `ANALYZE … PERSISTENT FOR ALL` 후 `ANALYZE FORMAT=JSON` | 리스트 기본(`created_at DESC, id DESC LIMIT 20`): `uq_tasks__project_id_id` range 로 12,000행 읽고 filesort(우선순위 큐) 6.3ms. 보드 기본(`status_id, FIELD(priority) DESC, due_date IS NULL, due_date, created_at, id LIMIT 2001`): ALL 12,000행 + filesort 4.5ms. 스파이크에서만 `(project_id, archived_at, created_at)` 인덱스를 만들면 리스트 기본이 20행·filesort 없음·0.03ms(인덱스는 측정 후 지움). 단일 실행·워밍된 버퍼 — 계획 확인이지 성능 수치가 아니다 | §3 Q12·Q13, U-06 |

### A.3 무결성 사례 169건 (12.3.3·11.8.9 모두 기대 결과)

오류 코드: 1062 유니크, 1264 범위, 1406 길이, 1451 부모 변경/삭제 차단, 1452 자식 FK 위반, 4025 CHECK. "OK" 는 성공해야 하는 사례. 사례는 한 DB 에서 순서대로 실행된다(앞 사례가 다음 사례의 준비 데이터). 집계: 정상 51 · 위반 101 · 구성원 제거 절차 17 — 기대 코드별 OK 61, 4025 50, 1452 32, 1062 14, 1451 10, 1264 1, 1406 1.

**① 계정·워크스페이스·팀·프로젝트** (38건: F01~F12 준비·정상, N01~N26)

| ID | 시도 | 기대 |
|---|---|---|
| F01~F12 | 사용자 4명, 재설정 토큰, 세션+속성, PERSONAL 2·TEAM 2 워크스페이스와 구성원, 팀·팀 구성원, 프로젝트 4(PERSONAL 기본 프로젝트·`team_id` NULL 포함), 설정, 프로젝트 구성원, 저장된 뷰 | OK |
| N01 | 이메일 중복 | 1062 |
| N02 · N05 | 대문자 이메일 · 앞 공백 이메일 | 4025 |
| N03 · N04 | locale `ja` · `time_zone` 에 `;` 포함 | 4025 |
| N06 · N07 · N08 | 토큰 해시 중복 · 만료 < 발급 · 33바이트 해시 | 1062 · 4025 · 1406 |
| N09 | 같은 사용자의 두 번째 PERSONAL 워크스페이스 | 1062 |
| N10 · N11 | type 소문자 `personal` · PERSONAL 보관 | 4025 |
| N12 · N13 · N14 | PERSONAL 에 2번째 구성원 · PERSONAL 을 TEAM 으로 위장한 구성원 · role `GUEST` | 1062 · 1452 · 4025 |
| N15 | 구성원 있는 워크스페이스 type 변경 | 1451 |
| N16 · N17 | 워크스페이스 비구성원을 팀에 · 다른 워크스페이스 팀에 | 1452 |
| N18 · N19 | 다른 워크스페이스 팀을 프로젝트에 · 워크스페이스 비구성원 소유자 | 1452 |
| N20 · N21 | 시작 > 마감 · 프로젝트 status `DONE` | 4025 |
| N22 · N23 · N24 | 워크스페이스 비구성원을 프로젝트 구성원으로 · `workspace_id` 위장 · 남의 PERSONAL 프로젝트에 구성원 추가 | 1452 |
| N25 · N26 | 뷰 config 가 배열 · view_type `GANTT` | 4025 |

**② 워크플로·Task·계층·참여자·의존성** (49건: F20~F34, N30~N64)

| ID | 시도 | 기대 |
|---|---|---|
| F20 · F21 · F22 · F23 | 상태 6개(두 프로젝트) · 기본 교체(해제 → 지정) 왕복 · 전환 규칙 | OK |
| N30 · N31 · N32 | 두 번째 기본 상태 · DONE 을 기본으로 · 기본 상태 보관 | 1062 · 4025 · 4025 |
| N33 · N34 · N35 | `name_ko` 공백 · 색 `red` · category 소문자 | 4025 |
| N36 · N37 · N38 | 다른 프로젝트 상태로의 전환 · 자기 전환 · 중복 전환 | 1452 · 4025 · 1062 |
| F24 | Task 3개 | OK |
| N40 | **다른 프로젝트 상태를 Task 에**(필수 시나리오 4) | 1452 |
| N41 | 카테고리 사본 불일치 | 1452 |
| N42 · N43 | DONE 으로 바꾸며 `completed_at` 누락 · DONE 에서 나가며 유지 | 4025 |
| F25 · F26 | DONE(+completed_at) · CANCELLED(completed_at 해제) | OK |
| N44 | Task 가 있는 상태의 category 변경 | 1451 |
| N45 · N46 · N47 · N48 | priority 소문자 · 시작 > 마감 · position 2^53 · 제목 공백 | 4025 |
| F27 · N49 · N50 | 담당자 지정 · 비구성원 담당자 · 다른 프로젝트 구성원 담당자 | OK · 1452 · 1452 |
| F28 | 하위 Task | OK |
| N51 · N52 · N53 | 부모 지정 + depth 0 · 하위의 하위 · 다른 프로젝트 부모 | 4025 · 1452 · 1452 |
| N54 · N55 | 하위가 있는 Task 를 하위로 · 자기 자신을 부모로 | 1451 · 4025 |
| F29 · F30 | 하위 없는 Task 를 하위로 · 다시 최상위로 | OK |
| N56 · N57 | `archived_at` 만 설정 · 최상위 Task 에 `archived_via_parent` | 4025 |
| F31 · F32 | 하위 Task 부모 경유 보관 · 복원 | OK |
| F33 · N58 | 참여자 2명 · **참여자 중복**(필수 시나리오 3) | OK · 1062 |
| N59 · N60 · N61 | 비구성원 참여자 · 다른 프로젝트 Task 에 이 프로젝트 사용자 · project_id 위장 | 1452 |
| F34 · N62 · N63 · N64 | 의존성 · 중복 · 자기 의존 · 다른 프로젝트 Task | OK · 1062 · 4025 · 1452 |

**③ 사용자 정의 필드·마일스톤·댓글·첨부·알림** (51건: F40~F56, N70~N102)

| ID | 시도 | 기대 |
|---|---|---|
| F40 · F41 | 필드 7개(두 프로젝트) · 옵션 5개 | OK |
| N70 · N71 · N72 · N73 | `field_key` 중복(보관 포함) · 형식 위반 · 유형 `RICH_TEXT` · settings 가 문자열 | 1062 · 4025 · 4025 · 4025 |
| F42 · F43 · F44 · F45 · F46 | TEXT · NUMBER · SINGLE · MULTI 2개 · USER 값 | OK |
| N74 | **NUMBER 필드에 TEXT 값**(필수 시나리오 13) | 1452 |
| N75 | TEXT 테이블에 `field_type='NUMBER'` 위장 | 4025 |
| N76 · N77 | **다른 프로젝트 필드**(필수 시나리오 5) · 다른 프로젝트로 project_id 위장 | 1452 |
| N78 · N79 | 빈 텍스트 · NUMBER 1e30 | 4025 · 1264 |
| N80 · N81 · N82 | SINGLE 두 번째 값 · 다른 필드의 옵션 · MULTI 필드에 SINGLE 값 | 1062 · 1452 · 1452 |
| N83 · N84 · N85 | MULTI 같은 옵션 중복 · MULTI 에 다른 필드 옵션 · USER 값 비구성원 | 1062 · 1452 · 1452 |
| N86 · F47 · F48 | 값이 있는 필드 타입 변경 · 필드 보관(값 유지) · BOOLEAN 빈 삽입 | 1451 · OK · OK |
| F49 · F50 · N87 · N88 · N89 | 마일스톤 2개 · 연결 · Task 를 두 번째 마일스톤에 · 다른 프로젝트 마일스톤 · 다른 프로젝트 Task | OK · OK · 1062 · 1452 · 1452 |
| F51 · F52 · N90 · N91 | 댓글 · 대댓글 · 다른 Task 댓글에 답글 · 본문 10,001자 | OK · OK · 1452 · 4025 |
| N92 · F53 | `deleted_at` 만 · 소프트 삭제(+deleted_by) | 4025 · OK |
| F54 · N93 · N94 | 첨부 2개(Task·댓글) · 다른 Task 댓글에 첨부 · storage_key 중복 | OK · 1452 · 1062 |
| N95 · N96 · N97 · N97b · F56 | `..` 포함 키 · 절대 경로 키 · MIME 대문자+매개변수 · 크기 −1 · DOCX MIME | 4025 · 4025 · 4025 · 4025 · OK |
| F55 · N98 | 알림 2개 · dedupe 중복 | OK · 1062 |
| N99 · N100 | 댓글 알림에 댓글 없음 · 지연 알림에 Task 없음 | 4025 |
| N101 · N102 | 다른 Task 의 댓글 · 다른 프로젝트의 Task | 1452 |

**④ 구성원 제거 절차 — D-019a** (19건: F60·F61 준비, R01~R19)

| ID | 시도 | 기대 |
|---|---|---|
| F60 · F61 | U2 를 P2 소유자로 · U2 담당 Task 를 보관 | OK |
| R01 | 담당·참여·USER 값이 남은 프로젝트 구성원 삭제 | 1451 |
| R02 · R03 | 담당 해제(보관된 Task 포함) · 다시 삭제 시도 | OK · 1451 |
| R04 · R05 | 참여 행 삭제 · 다시 삭제 시도(USER 값 남음) | OK · 1451 |
| R06 · R07 | USER 값 삭제 · 구성원 삭제 | OK |
| R10 · R11 · R12 | 다른 프로젝트 멤버십이 남은 워크스페이스 구성원 삭제 · 멤버십 삭제 · 다시 시도(프로젝트 소유자) | 1451 · OK · 1451 |
| R13 · R14 · R15 · R16 | 소유자 변경 · 다시 시도(팀 소속) · 팀 소속 삭제 · 워크스페이스 구성원 삭제 | OK · 1451 · OK · OK |
| R17 | 작성한 댓글은 남아 있음(users 참조는 막지 않음) | OK |
| R18 · R19 | 세션 삭제 시 속성 CASCADE 단언 · 단언 장치 자체 점검(거짓이면 4025) | OK · 4025 |

**⑤ 계약 정합 변경** (12건: A01~A12)

| ID | 시도 | 기대 |
|---|---|---|
| A01 · A02 | Task 설명 이모지 20,000자 · 20,001자 | OK · 4025 |
| A03 · A04 | 상태 색 `#1A2B3C` · `#12345g` | OK · 4025 |
| A05 · A06 | 의존성 유형 생략(기본 FS) · `START_TO_START` | OK · 4025 |
| A07 · A08 | 활동 `CREATED`(field·필드 ID 없음) · `UPDATED` + `CUSTOM_FIELD` + 필드 ID | OK |
| A09 · A10 · A11 · A12 | `CUSTOM_FIELD` 인데 필드 ID 없음 · `TITLE` 인데 필드 ID 있음 · field 소문자 · `old_value` 가 JSON 아님 | 4025 |

## 부록 B. Spring Session 4.1.1 공식 DDL (원문)

- 출처: Maven Central `org/springframework/session/spring-session-jdbc/4.1.1/spring-session-jdbc-4.1.1.jar` (SHA-1 `012ba9200d149037afe924f0433fe91f77959f96` — `.sha1` 파일과 일치, SHA-256 `669e4388684949edb0c5aef0a7f4e15af86d6c87ffb90df3145f073746870529`), MANIFEST `Implementation-Version: 4.1.1`.
- jar 안의 스키마 파일: `schema-{db2,derby,h2,hsqldb,mysql,oracle,postgresql,sqlite,sqlserver,sybase}.sql` + drop 스크립트. **`schema-mariadb.sql` 은 없다** → `schema-mysql.sql` 을 쓴다(파일 SHA-256 `12681613b92971e864acd78fd83f4124fa84a167585c09286ecafcc5aaa7a5f9`).
- V1 에 아래 원문을 **한 글자도 바꾸지 않고** 넣는다(대문자 이름 유지, 문자셋 절 없음 → DB 기본값 상속). 12.3.3·11.8.9 에서 PK 이름 무시 경고(1280) 2건 외 오류 없이 적용됐다.

```sql
CREATE TABLE SPRING_SESSION (
	PRIMARY_ID CHAR(36) NOT NULL,
	SESSION_ID CHAR(36) NOT NULL,
	CREATION_TIME BIGINT NOT NULL,
	LAST_ACCESS_TIME BIGINT NOT NULL,
	MAX_INACTIVE_INTERVAL INT NOT NULL,
	EXPIRY_TIME BIGINT NOT NULL,
	PRINCIPAL_NAME VARCHAR(100),
	CONSTRAINT SPRING_SESSION_PK PRIMARY KEY (PRIMARY_ID)
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC;

CREATE UNIQUE INDEX SPRING_SESSION_IX1 ON SPRING_SESSION (SESSION_ID);
CREATE INDEX SPRING_SESSION_IX2 ON SPRING_SESSION (EXPIRY_TIME);
CREATE INDEX SPRING_SESSION_IX3 ON SPRING_SESSION (PRINCIPAL_NAME);

CREATE TABLE SPRING_SESSION_ATTRIBUTES (
	SESSION_PRIMARY_ID CHAR(36) NOT NULL,
	ATTRIBUTE_NAME VARCHAR(200) NOT NULL,
	ATTRIBUTE_BYTES BLOB NOT NULL,
	CONSTRAINT SPRING_SESSION_ATTRIBUTES_PK PRIMARY KEY (SESSION_PRIMARY_ID, ATTRIBUTE_NAME),
	CONSTRAINT SPRING_SESSION_ATTRIBUTES_FK FOREIGN KEY (SESSION_PRIMARY_ID) REFERENCES SPRING_SESSION(PRIMARY_ID) ON DELETE CASCADE
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC;
```
