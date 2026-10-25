# ADR-003: MariaDB 와 Flyway — 영속성 접근·식별자·시간·콜레이션·마이그레이션 규칙

| 항목 | 내용 |
|---|---|
| 날짜 | 2026-10-25 |
| 근거 결정 | D-002(버전), D-005(JdbcClient), D-006(UUID), D-007(시간), D-008(명명), D-012(세션 JDBC), D-019(복합 FK), D-030(Testcontainers), D-035(콜레이션), D-036(환경 변수), D-038(D-007a `Instant` 바인딩·Flyway 경고), D-041(P-06 FK 이름, P-07 복합 키 순서, P-08 `utf8mb4_nopad_bin`, P-10 FK 동작), D-042(READ COMMITTED), D-049(JDBC URL 격리 수준) |
| 관련 | ADR-011(격리 수준·잠금 상세), `architecture-overview.md` §7·§9, `docs/database/schema-specification.md`(테이블·컬럼·제약의 정본) |
| 갱신 | 2026-10-25 P0-T08-ADR — D-041·D-042·D-049 와 P1 실제 설정(`application.yml`) 반영 |

## 1. 상태

**Accepted** — MariaDB 12.3(Flyway 12.4 는 "검증된 최신보다 새 버전" 경고만 내고 동작 — D-038) + Flyway 단독 스키마 소유, `JdbcClient` + 명시적 SQL, 네이티브 `UUID`, `DATETIME(6)` UTC, 기본 `utf8mb4_uca1400_ai_ci` / 정확 일치 컬럼 **`utf8mb4_nopad_bin`**(D-035·D-041 P-08), 커밋된 마이그레이션 불변, 복합 키 `(project_id, id)` 순서(D-041 P-07), FK 기본 `RESTRICT`·`SET NULL` 미사용(D-041 P-10), 시간 컬럼에 DB 기본값 없음 — 앱이 `Clock` 으로 넣는다(스키마 명세 §1.6).
**Accepted (D-042·D-049)** — 격리 수준 READ COMMITTED(§3.6): Hikari 풀 설정 **그리고** JDBC URL `transactionIsolation=READ_COMMITTED`, 공용 cnf, 오류 1020 → 409 방어 번역.
**Accepted (D-038 D-007a)** — 시간 바인딩 헬퍼 `JdbcValues.utc()`(§3.4).
**Accepted (D-041 기타 실측)** — Spring Session 테이블은 공식 DDL 그대로(§3.8).
**Proposed** — 제약 위반 번역 위치(§3.9), 운영 DB 계정 분리(§6).

## 2. 문맥과 문제

- 원본 요구: MariaDB · Flyway · utf8mb4, 운영과 같은 종류의 DB 로 통합 테스트(H2 금지). 무결성이 우선순위 1(§19).
- MariaDB 는 MySQL 과 갈라진 부분이 많아 "MySQL 이면 되던 것"이 안 될 수 있다. 이번 작업에서 `mariadb:12.3` 임시 컨테이너(12.3.3-MariaDB)로 확인한 사실 [실측]:

| 확인 항목 | 결과 | 영향 |
|---|---|---|
| 서버 기본 문자셋·콜레이션 | `utf8mb4` / `utf8mb4_uca1400_ai_ci` | D-035 와 일치 |
| `uca1400_ai_ci` 의 비교·정렬 | `'APPLE' = 'apple'` 이 참(2행 일치), 한글 `가나 < 나무 < 하늘` 정렬 정상 | 정확히 같아야 하는 값은 `utf8mb4_nopad_bin`(D-035·D-041 P-08 — `utf8mb4_bin` 은 PAD SPACE 라 끝 공백을 무시해 `'DONE '` 이 `'DONE'` 과 같게 비교된다, DB 담당 실측) |
| 네이티브 `UUID` 컬럼 정렬 | UUIDv7 5개가 생성(문자열) 순서 그대로 정렬 — 재배치 없음(재배치됐다면 끝 12자리 기준 `3,4,5,2,1` 이 나왔어야 함). v1 값만 세그먼트가 재배치되어 문자열 순서와 다르게 정렬됨 | 앱 생성 v7 PK 삽입이 순차적(페이지 분할 적음) |
| `WHERE id = '<uuid 문자열>'` | PK `const` 조회 | 문자열 바인딩도 인덱스를 쓴다 |
| `UUID_v7()`·`UUID_v4()` 함수 | 존재 | 앱은 쓰지 않는다(ID 는 앱이 생성, D-006) |
| 기본 격리 수준 | `REPEATABLE-READ`, `innodb_snapshot_isolation=ON` | 낙관적 잠금 흐름이 오류 1020 을 낸다 → §3.6 |
| `SELECT … FOR SHARE` | **문법 오류(1064)** — P0-T08-ADR 에서 12.3.3 으로 재확인(`ERROR 1064 … near 'share'`, 같은 문장의 `LOCK IN SHARE MODE` 는 성공) | 공유 잠금은 `LOCK IN SHARE MODE`. 결정 로그 D-048 A-07 의 "`FOR SHARE`"는 공유 잠금이라는 **뜻**으로 읽고 SQL 은 이것으로 쓴다(ADR-011 §3.4) |
| `lower_case_table_names` | `0` | 테이블 이름 대소문자 구분 → Spring Session 테이블 이름 주의(§3.8) |
| `binlog_format` / `log_bin` | `ROW` / 꺼짐 | READ COMMITTED 와 호환 |
| `@@time_zone` | `SYSTEM`(빈 컨테이너 기본) | 공용 cnf 가 전역 `default-time-zone = '+00:00'` 을 두고, JDBC 세션도 `+00:00` 을 명시한다(§3.4, D-007a) |

## 3. 선택한 결정

### 3.1 서버와 드라이버 (D-002)

MariaDB **12.3**(Docker `lts` 와 같은 digest), Connector/J 3.5.10(Boot 관리), Flyway 12.4.0 + `flyway-mysql`(MariaDB 지원 모듈), Boot 4 에서는 `spring-boot-starter-flyway` 가 있어야 자동 구성된다. [실측 — D-038] Flyway 12.4 는 12.3 에 "검증된 최신 버전(11.7)보다 새 버전" **경고만** 내고 동작한다. 11.8 LTS 로 내려도 같은 경고 대상이라 이득이 없어 12.3 을 유지하고, 실제 12.3 에 대한 마이그레이션 테스트로 위험을 관리한다.

### 3.2 영속성 접근: Spring JDBC `JdbcClient` (D-005)

- JPA 를 쓰지 않는다. 각 모듈의 `infrastructure.persistence` 가 `JdbcClient` 로 SQL 을 직접 쓰고 도메인 객체(record)로 매핑한다. RowMapper 는 모듈별, UUID·시간 변환 헬퍼는 `shared.infrastructure`.
- 숨은 쿼리가 없다(N+1·지연 로딩·OSIV 없음). 대신 목록 화면의 연관 데이터(사용자 정의 필드 값 등)는 **ID 목록으로 일괄 조회**한다(`valuesFor(taskIds)`).
- 낙관적 잠금은 명시적 `UPDATE … WHERE id = ? AND version = ?`(D-009, ADR-011).

### 3.3 식별자 (D-006)

- 모든 PK 는 앱이 만든 **UUIDv7**(`shared.domain.IdGenerator`), 컬럼은 네이티브 `UUID`. DB 의 `UUID()`·`UUID_v7()` 로 앱 데이터의 ID 를 만들지 않는다(테스트에서 ID 를 고정할 수 없게 된다).
- 바인딩·조회 방식 [구현 — `shared.infrastructure.persistence.JdbcValues`]: UUID 는 그대로 바인딩하고(드라이버가 문자열로 보낸다) 네이티브 `UUID` 컬럼은 `getObject(col, UUID.class)` 로 읽는다. 왕복은 `TimeAndUuidRoundTripTest` 가 고정한다(문자열 비교도 PK 조회가 됨을 확인함).

### 3.4 시간 (D-007, D-038 D-007a)

- 타임스탬프 `DATETIME(6)` UTC, 날짜 `DATE`. Java 는 `Instant` / `LocalDate`.
- **바인딩 [Accepted — D-007a, 구현 `JdbcValues.utc()`]**: [실측] MariaDB Connector/J 3.5.10 의 `InstantCodec` 은 URL 의 시간대 옵션(`connectionTimeZone`·`preserveInstants`)을 **무시하고 JVM 기본 시간대**로 벽시계 값을 만든다 — Asia/Seoul JVM 에서는 UTC+9 값이 저장된다. 그래서 `Instant` 는 반드시 `JdbcValues.utc()`(마이크로초로 끊은 UTC `LocalDateTime`)로 바인딩하고, 읽을 때도 `LocalDateTime` 으로 받아 UTC 로 해석한다(`JdbcValues.getInstant`). 서버 전역 시간대를 `+09:00` 으로 바꿔도 통과하는 왕복 테스트로 증명했다(D-007a).
- JDBC URL 옵션 [구현 — `application.yml`]: `connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true&preserveInstants=true` — 연결마다 세션 `time_zone='+00:00'`(진단 SQL 의 `NOW()` 도 UTC), `java.sql.Timestamp` 는 UTC 로 변환. 이것은 **이중 안전장치**일 뿐이고 앱 데이터의 시각은 위 헬퍼로만 넣는다.
- **시간 컬럼에 DB 기본값을 두지 않는다**(스키마 명세 §1.6): `DEFAULT CURRENT_TIMESTAMP`·`ON UPDATE CURRENT_TIMESTAMP` 없음, `NOT NULL` + 기본값 없음이라 앱이 빠뜨리면 즉시 오류다(`MigrationFilesTest` 가 마이그레이션의 `CURRENT_TIMESTAMP`·`NOW(` 를 금지). 앱 데이터의 시각은 SQL 의 `NOW()` 가 아니라 주입된 `Clock`(`MicrosecondClock` — D-007a)으로 만든 값을 바인딩한다(고정 Clock 테스트가 가능하도록).

### 3.5 문자셋·콜레이션 (D-035, D-041 P-08)

- 서버·DB 기본 `utf8mb4` + `utf8mb4_uca1400_ai_ci`, **모든 `CREATE TABLE` 에 문자셋·콜레이션을 명시**한다.
- 정확히 일치해야 하는 식별 문자열은 **`utf8mb4_nopad_bin`**(D-041 P-08 → D-035 보정): 정규화된 이메일, `field_key`, 저장 키, dedupe 키, 모든 enum 코드 컬럼(역할·상태·카테고리·우선순위·유형 등), `content_type`, 색상, 감사 이벤트 코드 등 — 명세 §1.3 의 목록(37개)이 정본. 이유: `utf8mb4_bin` 은 PAD SPACE 라 끝 공백을 무시한다 — `'OWNER '` 가 `CHECK (role IN ('OWNER', …))` 를 통과하고 UNIQUE 는 `'k'`·`'k '` 를 같은 키로 본다(실측). 코드 컬럼이 기본(대소문자 무시) 콜레이션이면 `'done'` 이 `IN ('DONE')` 을 통과한다(실측).
- 토큰 해시·첨부 해시는 문자열이 아니라 `BINARY(32)`(콜레이션 무관). MariaDB `JSON` 별칭 컬럼은 `utf8mb4_bin` 이 강제로 붙는다(명세 §1.3 — 예외).
- compose MariaDB 설정과 Testcontainers 설정이 같은 cnf 파일을 쓴다(D-035).

### 3.6 격리 수준: READ COMMITTED [Accepted — D-042, D-049]

[실측] 서버 기본(REPEATABLE READ + `innodb_snapshot_isolation=ON`)에서는 "먼저 읽고 나중에 버전 조건 UPDATE"가 동시 수정 시 `ERROR 1020 Record has changed since last read` 가 되고, 스냅샷 격리를 끄면 0행 후 일반 재조회가 오래된 version 을 돌려준다. READ COMMITTED 에서만 0행 + 최신 version 재조회가 된다(overview §7.2 표).
→ 애플리케이션 연결의 격리 수준을 READ COMMITTED 로 **세 겹으로** 고정한다 [구현 — `application.yml`·`application-prod.yml`·cnf]:

| 장치 | 설정 | 왜 필요한가 |
|---|---|---|
| Hikari 풀 기본값 | `spring.datasource.hikari.transaction-isolation: TRANSACTION_READ_COMMITTED` | 다른 격리 수준으로 쓴 연결이 풀에 돌아올 때 이 값으로 되돌린다(D-042) |
| JDBC URL | `transactionIsolation=READ_COMMITTED` | [실측 — D-049] HikariCP 7.0.2 는 풀 설정값이 첫 연결에서 읽은 서버 기본값과 **같으면 SET 을 생략**한다 — 서버 기본(cnf)이 이미 READ-COMMITTED 면 그 뒤 서버 기본이 바뀌어도 새 연결이 REPEATABLE-READ 가 된다. 드라이버가 물리 연결마다 SET 을 보내게 해 서버 설정에 기대지 않는다 |
| 공용 cnf | `transaction-isolation = READ-COMMITTED` | 수동 조회·도구의 동작을 앱과 맞춘다(앱은 이 값에 기대지 않는다) |

오류 1020 은 안전망으로 `MariaDbSqlExceptionTranslator` 가 `OptimisticLockingFailureException` 으로 바꾸고 전역 예외 처리기가 409 `VERSION_CONFLICT` 로 응답한다 — 어느 행인지 모르므로 이 경로의 `currentVersion` 은 `null` 이다(overview §11). `TransactionIsolationTest` 가 풀 설정·세션 값(`@@transaction_isolation = READ-COMMITTED`)·서버 기본이 REPEATABLE READ 여도 새 물리 연결이 READ COMMITTED 임·1020 재현과 번역을 고정한다. 상세·근거·비용은 ADR-011 §3.3.

### 3.7 스키마 소유와 마이그레이션 불변 규칙

| 규칙 | 설정·방법 |
|---|---|
| 스키마는 Flyway 만 만든다 | `spring.sql.init.mode=never`, `spring.session.jdbc.initialize-schema=never`(Boot 4.1.2 기본값은 `embedded` 라 MariaDB 에서는 어차피 안 돌지만 명시) |
| 위치·이름 | `apps/api/src/main/resources/db/migration/V<번호>__<설명>.sql` |
| **커밋된 마이그레이션은 수정하지 않는다** | Flyway 체크섬 검증(`validate-on-migrate` 기본 true)이 수정을 기동 실패로 드러낸다. 고칠 것은 새 버전으로 |
| 운영에서 스키마 삭제 불가 | `spring.flyway.clean-disabled=true` 명시 |
| 순서 | `out-of-order=false`(기본) — 병렬 작업자는 Queen 이 번호를 배정한다 |
| 반복 마이그레이션(`R__`) | 쓰지 않는다(뷰·프로시저를 만들지 않으므로) |
| 시드 | 앱 동작에 필요한 기준 데이터는 없다(기본 상태는 프로젝트 생성 시 앱이 만든다, overview §4). 개발용 예시 데이터는 `database/seed/**` 에 두고 Flyway 에 넣지 않는다 |
| 검증 | 모든 마이그레이션을 빈 MariaDB(Testcontainers 싱글턴, D-030)에 처음부터 적용하는 테스트 + 핵심 제약 부정 테스트 |
| 변경 패턴 | 무중단을 위해 확장 → 이행 → 축소: 새 컬럼은 NULL 허용으로 추가 → 백필 → NOT NULL·제약은 다음 버전 |

### 3.8 명명 (D-008, D-041 P-06)과 라이브러리 테이블 예외 [Accepted — D-041 기타 실측]

- 앱 테이블은 D-008 그대로(snake_case 복수형, `fk_`·`uq_`·`ix_`·`ck_` 접두). 같은 테이블을 두 번 참조하거나 자기 참조인 FK 는 역할 접미사 `fk_<table>__<ref>__<role>`(D-041 P-06·D-046 — 예: `fk_tasks__users__archived_by`), 64자를 넘는 이름의 축약 규칙과 FK 이름의 스키마 전체 유일성은 명세 §1.4.
- **Spring Session 테이블은 라이브러리 기본 이름·형식을 그대로 쓴다**(V1 마이그레이션이 공식 DDL 을 글자 그대로 — 명세 §2.3·§2.4·부록 B): `SPRING_SESSION`, `SPRING_SESSION_ATTRIBUTES`, 제약 `SPRING_SESSION_PK` 등, 컬럼 `CHAR(36)`·`BIGINT`(밀리초). [실측] Spring Session JDBC 4.1.1 jar 에는 MariaDB 전용 스키마가 없고 `schema-mysql.sql` 을 쓴다(D-041 — 체크섬 확인). 테이블 이름을 바꾸면(`spring.session.jdbc.table-name`) 속성 테이블 이름이 `<이름>_ATTRIBUTES` 로 대소문자가 섞이고, `lower_case_table_names=0` 인 MariaDB 에서 그대로 구분된다 → 예외로 두는 편이 안전하다. D-006(UUID)·D-007(DATETIME) 도 이 두 테이블에는 적용하지 않는다.

### 3.9 무결성 (D-019)과 제약 위반 번역 [Proposed: 번역 위치]

- 같은 프로젝트 무결성은 복합 FK, 열거형은 CHECK, 중복 방지는 UNIQUE. 앱 검증(친절한 오류)과 DB 제약(최후 방어선)을 **둘 다** 둔다.
- **복합 키는 범위 컬럼이 앞**(D-041 P-07): 부모 `UNIQUE (project_id, id[, 속성])`, 자식 FK `(project_id, x_id[, 속성])` — 예: `tasks (project_id, status_id, status_category) → workflow_statuses (project_id, id, category)`, `tasks (project_id, assignee_id) → project_members (project_id, user_id)`. 이 순서여야 자식 쪽 FK 인덱스가 `WHERE project_id = ? AND …` 조회 인덱스를 겸한다(명세 §1.7).
- 복합 FK 는 MATCH SIMPLE — nullable 컬럼 하나가 NULL 이면 나머지를 검사하지 않는다. 그래서 프로젝트 소유 엔티티는 `project_id → projects(id)` 단순 FK 를 따로 두고, 짝이 모두 nullable 이면 CHECK 로 짝을 강제한다(명세 §1.7).
- FK 동작은 기본 `ON DELETE RESTRICT ON UPDATE RESTRICT`, `CASCADE` 는 2곳(Spring Session 속성, 재설정 토큰)뿐, **`SET NULL` 은 쓰지 않는다**(복합 FK 의 SET NULL 은 NOT NULL `project_id` 까지 비우려 해 테이블 생성부터 실패 — D-041 P-10). 담당자·참여자·USER 값 정리는 앱이 먼저 한다(D-019a·D-041 P-03). `audit_logs` 는 FK 를 두지 않는다(D-041 P-09).
- 제약 위반(`DuplicateKeyException`·`DataIntegrityViolationException`)은 **그 테이블을 소유한 모듈의 infrastructure 어댑터**가 제약 이름으로 도메인 예외로 번역한다(예: `uq_users__email` → 409 `EMAIL_ALREADY_REGISTERED`, 가입 경쟁). 번역되지 않은 위반은 500 `INTERNAL_ERROR`, 제약 이름은 로그에만.

### 3.10 MariaDB 문법·관용구

| 하지 않는 것 | 대신 | 이유 |
|---|---|---|
| `SELECT … FOR SHARE` | `LOCK IN SHARE MODE` | 12.3 에서 문법 오류 [실측 — P0-T08-ADR 재확인] |
| `INSERT IGNORE` | 중복만 무시할 때 `INSERT … ON DUPLICATE KEY UPDATE id = id` | IGNORE 는 중복 키 외의 오류도 경고로 낮출 수 있어 무결성 위반을 숨긴다 |
| 카운터 `+1/-1` 컬럼 | `COUNT(*)` 로 다시 센다(예: 읽지 않은 알림 수) | 중복 무시로 삽입이 안 됐는데 카운터만 오르는 조용한 고장(Forge 교훈) |
| 사용자 입력을 그대로 `LIKE` 에 | `%`·`_`·`\` 이스케이프 | 와일드카드 주입 |
| 앱 시각에 `NOW()` | 주입된 `Clock` 값 바인딩 | 테스트 결정성, 시간대 |

## 4. 대안

| 대안 | 기각 이유 |
|---|---|
| Spring Data JPA / Hibernate | D-005: 도메인과 JPA Entity 이중 모델, 복합 FK·집계 SQL 이 간접화, 숨은 쿼리 |
| Spring Data JDBC | 애그리거트 매핑 규칙(집합체 단위 저장)이 복합 FK·부분 갱신(버전 조건 UPDATE)과 맞지 않는 곳이 있고, 결국 `@Query` 로 SQL 을 쓰게 된다 |
| jOOQ | 타입 안전 SQL 은 매력적이지만 스택 밖(사용자 승인), 코드 생성 단계가 빌드에 추가된다 |
| `BINARY(16)` UUID(원본 §6 이 허용) | D-006: MariaDB 에는 MySQL 의 `BIN_TO_UUID()` 가 없어 수동 조회·디버깅이 고통스럽다. 네이티브 `UUID` 는 16바이트 저장 + 문자열 표시 + v7 순서 정렬[실측] |
| Liquibase | 원본이 Flyway 로 고정 |
| H2 등 내장 DB 테스트 | 원본·D-030 금지. 복합 FK·CHECK·콜레이션·격리 동작이 다르다(위 실측이 그 예) |
| 서버 기본 격리 수준 유지(REPEATABLE READ) + 오류 1020 번역 + 잠금 읽기 | 개발자가 매번 "잠금 후 일반 SELECT 는 오래된 스냅샷일 수 있다"를 기억해야 한다. 실패가 조용하고 동시성 조건에서만 나타난다(ADR-011 §4) |

## 5. 장점과 단점

| 장점 | 단점 |
|---|---|
| SQL 이 코드에 그대로 있어 무엇이 실행되는지 보인다 | 매핑 보일러플레이트(RowMapper·헬퍼) |
| 복합 FK·CHECK·UNIQUE 로 DB 가 무결성을 강제한다 | 제약 위반 번역을 모듈마다 작성해야 한다 |
| Flyway 체크섬이 스키마 드리프트를 기동 실패로 드러낸다 | 잘못 커밋한 마이그레이션도 고치지 못하고 새 버전으로 보정해야 한다 |
| v7 + 네이티브 UUID 로 사람이 읽는 ID 와 순차 삽입을 동시에 얻는다 | MariaDB 전용 기능(UUID 타입)에 묶인다 — 다른 DB 로 옮기기 어렵다 |

## 6. 보안 및 운영 영향

- **DB 계정 분리 [Proposed]**: Flyway 는 DDL 권한이 필요하다. 운영에서는 마이그레이션 계정(`spring.flyway.user`)과 앱 계정(DML 만)을 분리하고, 앱 계정에는 `audit_logs` 의 UPDATE/DELETE 권한을 주지 않는다(추가 전용, ADR-011). 개발은 단일 계정(D-036).
- **백업**: DB 와 첨부 저장소를 같은 시점 기준으로 함께 백업해야 메타데이터와 파일이 어긋나지 않는다(ADR-008). 시점 복구(PITR)를 위해 이진 로그를 켤 때 `binlog_format=ROW`(READ COMMITTED 와 호환).
- **기동 실패 = 안전장치**: 체크섬 불일치·마이그레이션 실패 시 앱이 뜨지 않는다. 운영 절차(롤백 = 이전 이미지 + 보정 마이그레이션)를 Phase 8 문서에 적는다.
- **세션 테이블 정리**: Spring Session 의 만료 세션 정리 작업(기본 cron `0 * * * * *` — Boot 4.1.2 메타데이터 확인)이 인스턴스마다 돈다. 다중 인스턴스에서도 DELETE 중복이라 무해하다.
- **비밀**: DB 비밀번호는 `.env`/환경 변수로만(D-036), 로그·예외 메시지에 JDBC URL 의 비밀번호가 찍히지 않게 한다.

## 7. 변경 시 마이그레이션 영향

| 변경 | 영향 |
|---|---|
| MariaDB 11.8 LTS 로 하향 | `utf8mb4_uca1400_ai_ci` 를 그대로 쓸 수 있는지 11.8 컨테이너로 확인 후 진행(D-035 는 11.4+ 기본이라고 기록). `innodb_snapshot_isolation` 기본값이 달라도 READ COMMITTED 고정이면 영향 없음. 전체 마이그레이션 테스트 재실행 |
| 격리 수준 변경 | 설정 세 곳(Hikari·JDBC URL·cnf — §3.6, `application.yml`·`application-prod.yml` 둘 다). 단 동시성 테스트(낙관적 잠금·순환 검사·마지막 OWNER·소유권 이전·상태 보관 ↔ 지정) 전부 재실행 |
| UUID → BINARY(16) | 모든 PK·FK·인덱스 재작성 — 사실상 불가능한 비용. 지금 결정이 장기 고정이라는 뜻 |
| 콜레이션 변경 | 테이블·인덱스 재구성, 유니크 판정이 바뀌어 기존 데이터가 충돌할 수 있다(사전 중복 검사 필요) |
| 컬럼 추가·제약 강화 | 확장 → 이행 → 축소(§3.7) |
| Spring Session 버전 업 | 라이브러리 스키마 변경 여부를 릴리스 노트로 확인하고 Flyway 새 버전으로 반영 |

## 8. 구현 시 확인할 항목

- [x] `spring-boot-starter-flyway` + `flyway-mysql` 이 의존성에 있고(`build.gradle`), Flyway·MariaDB 12.3 호환 경고(경고만, 동작함)를 기록했다(D-038).
- [ ] 빈 MariaDB(Testcontainers 싱글턴)에 전체 마이그레이션이 적용되고, 모든 테이블에 `utf8mb4` 와 명시 콜레이션이 붙었다 — 테스트 있음(`migration.SchemaSnapshotTest`·`MigrationHistoryTest`, P1-T02).
- [ ] 정확 일치 컬럼(이메일·`field_key`·저장 키·dedupe 키·코드 컬럼 등 명세 §1.3 의 37개)이 `utf8mb4_nopad_bin` 이고 해시는 `BINARY(32)` 다 — 테스트 있음(`SchemaSnapshotTest.NOPAD_COLUMNS`, `NopadCollationTest`).
- [ ] UUID 왕복 테스트(`getObject(UUID.class)`), v7 삽입 순서 = `ORDER BY id` 순서 — 테스트 있음(`TimeAndUuidRoundTripTest`).
- [ ] 시간 왕복 테스트를 JVM 기본 시간대 **Asia/Seoul** 상태에서 통과한다(`-Duser.timezone=UTC` 없이 — 테스트 JVM 은 일부러 Asia/Seoul, D-045 P-05). `SELECT @@session.time_zone` = `+00:00`.
- [ ] 애플리케이션 커넥션에서 `SELECT @@transaction_isolation` = `READ-COMMITTED`, 서버 기본이 REPEATABLE READ 여도 새 물리 연결이 READ COMMITTED — 테스트 있음(`TransactionIsolationTest`, D-042·D-049).
- [ ] 오류 1020 이 409 `VERSION_CONFLICT`(`currentVersion` = null)로 번역된다(REPEATABLE READ 로 강제한 테스트로 재현) — 테스트 있음(`TransactionIsolationTest`·`MariaDbSqlExceptionTranslatorTest`·`ProblemResponseTest`).
- [ ] `SPRING_SESSION`·`SPRING_SESSION_ATTRIBUTES` 가 Flyway 마이그레이션으로 생성되고 이름·컬럼이 `schema-mysql.sql` 과 같다.
- [ ] `spring.flyway.clean-disabled=true`, `spring.session.jdbc.initialize-schema=never`, `spring.sql.init.mode=never` 가 설정에 있다.
- [ ] 코드에 `FOR SHARE`, `INSERT IGNORE` 가 없다(grep).
- [ ] 제약 위반 번역 테스트: 가입 경쟁(동시 같은 이메일) → 하나는 201, 하나는 409 `EMAIL_ALREADY_REGISTERED`.
