# TaskFlow ERD v1

> 작성 database-engineer · P0-T04(설계) → P1-T02(마이그레이션 구현) → **P0-T08-DB(Phase 0 데이터·계약 검토 P0-T07-A 반영)** · 상태 **확정**(D-041·D-042·D-044·D-046·D-048·D-049 반영, 2026-10-25)
>
> - 교차 결정의 정본은 `docs/development/decision-log.md` 다. 테이블·컬럼·제약·인덱스의 정확한 정의는 `schema-specification.md`(이하 **명세**)가 정본이고, 이 문서는 **관계·DB 가 강제하는 불변식·앱이 강제하는 상한·삭제/보관 정책**을 한눈에 보이게 한다.
> - 관계와 불변식은 실제 마이그레이션 `apps/api/src/main/resources/db/migration/V1~V12` 이 만든다(V1~V9 는 첫 커밋 전에 P0-T08-DB 가 V5·V8 을 직접 고쳤다 — D-048. V10 = 위키, 카드 W3 — ADR-013 §3.2. V11 = WBS 다단계 트리, 카드 WBS-02 `a25cf8d` — §2.3.1. V12 = 첨부 한도 설정 컬럼, 카드 b4ad — D-148). 설계 단계에 DDL 초안을 **MariaDB 12.3.3**·폴백 11.8.9 에서 사례 169건으로 확인했고(명세 부록 A — 표의 `N..`/`R..`/`A..`), 구현 단계에서는 **불변식 INV-01~INV-49 각각을 자동 테스트**(`apps/api/src/test/java/com/taskflow/migration/**`, 테스트 `@DisplayName` 에 같은 INV 번호 — `InvariantCoverageTest` 가 빠짐없음을 강제)로 고정했다(명세 §6).
> - `contracts/openapi.yaml`(계약 정본)과 컬럼 이름을 대조해 스키마를 계약에 맞췄다(명세 §8.1: 멤버십 `joined_at`, 첨부 `file_name`·`uploaded_by`, 활동 `type`·`field`·`custom_field_id`, 의존성 `type`, Task 설명 20,000자, 색 형식). P0-T08-DB 에서 현재 계약(스키마 138개)으로 다시 대조했고, 남았던 계약 쪽 후속(C-01·C-03·C-04·C-08)은 모두 반영됐다(명세 §8.2). 코드 CHECK 목록과 계약 enum 의 일치는 `ContractEnumAlignmentTest` 가 강제한다.
> - P0-T04 의 제안 P-01~P-10 은 D-041 로 모두 수락됐다(명세 §7.2). MVP 에서 쓰지 않는 테이블·컬럼(`project_views`, `teams.archived_at`, `workspaces.archived_at`, 서버만 채우는 `tasks.position`)은 명세 §1.12.

## 1. 범위와 표기

- 테이블 **34개** = 원본 요구사항 §6.1 의 **31개**(`audit_logs` 포함) + 결정 로그가 요구한 **3개**(`password_reset_tokens` — D-012, `SPRING_SESSION`·`SPRING_SESSION_ATTRIBUTES` — D-012 Spring Session JDBC). `dashboard` 모듈은 자기 테이블이 없다(다른 모듈 테이블을 읽기만 한다).
- 다이어그램은 Mermaid `erDiagram`. **실선 = DB 외래 키, 점선 = FK 없는 논리 참조**(감사 로그·세션 주체). 공통 컬럼 `version`·`created_at`·`updated_at` 은 그림에서 생략했다.
- Mermaid 는 복합 FK 를 그리지 못하므로 관계 라벨에 FK 컬럼을 적었다(예: `(project_id, status_id, status_category)`). 복합 FK 의 참조 쪽 컬럼 순서는 항상 **(범위, id[, 속성])** 이다(명세 §1.7).
- 카디널리티: `||` 정확히 1 · `|o` 0 또는 1 · `o{` 0 이상 · `|{` 1 이상.

### 1.1 모듈별 테이블

| 모듈 (D-029) | 테이블 | 수 |
|---|---|---|
| `identity` | `users`, `password_reset_tokens`, `SPRING_SESSION`, `SPRING_SESSION_ATTRIBUTES` | 4 |
| `shared` | `audit_logs` (여러 모듈이 기록 — 순환 방지, D-041 P-09) | 1 |
| `workspace` | `workspaces`, `workspace_members` | 2 |
| `team` | `teams`, `team_members` | 2 |
| `project` | `projects`, `project_members`, `project_settings`, `project_views` | 4 |
| `workflow` | `workflow_statuses`, `workflow_transitions` | 2 |
| `task` | `tasks`, `task_participants`, `task_dependencies`, `task_activities` | 4 |
| `customfield` | `custom_field_definitions`, `custom_field_options`, `task_field_text_values`, `task_field_number_values`, `task_field_date_values`, `task_field_datetime_values`, `task_field_boolean_values`, `task_field_option_values`, `task_field_multi_option_values`, `task_field_user_values` | 10 |
| `milestone` | `milestones`, `milestone_tasks` | 2 |
| `collaboration` | `task_comments` | 1 |
| `attachment` | `attachments`, `wiki_files` (V10 — 쓰기 소유, 위키 페이지는 콜백으로 — D-125) | 2 |
| `notification` | `notifications` | 1 |
| `wiki` | `wiki_pages` (V10 — D-123) | 1 |
| `dashboard` | (없음 — 읽기 전용 집계) | 0 |
| **합계** | | **36** |

값 테이블 8종을 `customfield` 가 소유하는 이유: 타입 검증·옵션 검증·보관 규칙이 모두 필드 정의 쪽 규칙이다. `task` 모듈은 `customfield` 의 application API 로 값을 읽고 쓴다(D-029 · **D-046 확정**).

## 2. 다이어그램

### 2.1 Identity · 세션 · 감사 (`identity`, `shared`)

```mermaid
erDiagram
    users ||--o{ password_reset_tokens : "user_id (ON DELETE CASCADE)"
    SPRING_SESSION ||--o{ SPRING_SESSION_ATTRIBUTES : "SESSION_PRIMARY_ID (ON DELETE CASCADE)"
    users |o..o{ SPRING_SESSION : "PRINCIPAL_NAME = users.id 문자열 (FK 아님)"
    users |o..o{ audit_logs : "actor_id (FK 아님)"

    users {
        uuid id PK "UUIDv7"
        varchar email UK "utf8mb4_nopad_bin, 소문자 정규화"
        varchar password_hash "bcrypt"
        varchar display_name
        varchar locale "ko 또는 en"
        varchar time_zone "IANA, 기본 Asia/Seoul"
    }
    password_reset_tokens {
        uuid id PK
        uuid user_id FK
        binary token_hash UK "SHA-256 32바이트"
        datetime expires_at "발급 + 30분"
        datetime used_at "NULL 이면 미사용"
    }
    SPRING_SESSION {
        char PRIMARY_ID PK
        char SESSION_ID UK
        bigint EXPIRY_TIME
        varchar PRINCIPAL_NAME
    }
    SPRING_SESSION_ATTRIBUTES {
        char SESSION_PRIMARY_ID PK, FK
        varchar ATTRIBUTE_NAME PK
        blob ATTRIBUTE_BYTES
    }
    audit_logs {
        uuid id PK
        varchar event_type
        uuid actor_id "FK 없음"
        uuid workspace_id "FK 없음"
        uuid project_id "FK 없음"
        json details
        datetime created_at
    }
```

### 2.2 워크스페이스 · 팀 · 프로젝트 (`workspace`, `team`, `project`)

```mermaid
erDiagram
    users ||--o{ workspaces : "created_by"
    workspaces ||--o{ workspace_members : "(workspace_id, workspace_type) → (id, type)"
    users ||--o{ workspace_members : "user_id"
    workspaces ||--o{ teams : "workspace_id"
    teams ||--o{ team_members : "(workspace_id, team_id)"
    workspace_members ||--o{ team_members : "(workspace_id, user_id)"
    workspaces ||--o{ projects : "workspace_id"
    teams |o--o{ projects : "(workspace_id, team_id) 선택"
    workspace_members ||--o{ projects : "소유자 (workspace_id, owner_id)"
    projects ||--o{ project_members : "(workspace_id, project_id)"
    workspace_members ||--o{ project_members : "(workspace_id, user_id)"
    projects ||--|| project_settings : "project_id 1:1"
    projects ||--o{ project_views : "project_id"
    users ||--o{ project_views : "created_by"

    workspaces {
        uuid id PK
        varchar type "PERSONAL 또는 TEAM, 불변"
        varchar name
        uuid created_by FK
        uuid personal_owner_id UK "생성 STORED, PERSONAL 이면 created_by"
        datetime archived_at "미사용, P2 예약"
        bigint attachment_max_file_size_bytes "NULL = 서버 값, V12"
        bigint attachment_quota_bytes "NULL = 서버 값, V12"
    }
    workspace_members {
        uuid workspace_id PK, FK
        uuid user_id PK, FK
        varchar workspace_type FK "type 사본"
        varchar role "OWNER, ADMIN, MEMBER"
        uuid personal_workspace_id UK "생성 STORED, PERSONAL 가드"
    }
    teams {
        uuid id PK
        uuid workspace_id FK
        varchar name
        uuid created_by FK
        datetime archived_at "미사용, MVP 보관 없음"
    }
    team_members {
        uuid team_id PK, FK
        uuid user_id PK, FK
        uuid workspace_id FK "사본"
    }
    projects {
        uuid id PK
        uuid workspace_id FK
        uuid team_id FK "선택"
        varchar name
        varchar status "PLANNED, ACTIVE, ON_HOLD, COMPLETED, CANCELLED"
        date start_date
        date due_date
        uuid owner_id FK
        datetime archived_at
        bigint attachment_max_file_size_bytes "Task와 댓글 첨부, NULL = 워크스페이스 값, V12"
    }
    project_members {
        uuid project_id PK, FK
        uuid user_id PK, FK
        uuid workspace_id FK "사본"
        varchar role "MANAGER, MEMBER, VIEWER"
    }
    project_settings {
        uuid project_id PK, FK
        boolean enforce_transitions
    }
    project_views {
        uuid id PK
        uuid project_id FK
        varchar view_type "LIST, BOARD, TIMELINE"
        json config "앱이 검증하는 JSON 객체, 테이블은 미사용"
        uuid created_by FK
    }
```

### 2.3 워크플로 · Task · 마일스톤 (`workflow`, `task`, `milestone`)

```mermaid
erDiagram
    projects ||--o{ workflow_statuses : "project_id"
    workflow_statuses ||--o{ workflow_transitions : "출발 (project_id, from_status_id)"
    workflow_statuses ||--o{ workflow_transitions : "도착 (project_id, to_status_id)"
    projects ||--o{ tasks : "project_id"
    workflow_statuses ||--o{ tasks : "(project_id, status_id, status_category)"
    tasks |o--o{ tasks : "부모 (project_id, parent_task_id) - 깊이는 앱"
    project_members |o--o{ tasks : "담당자 (project_id, assignee_id)"
    tasks ||--o{ task_participants : "(project_id, task_id)"
    project_members ||--o{ task_participants : "(project_id, user_id)"
    tasks ||--o{ task_dependencies : "선행 (project_id, predecessor_task_id)"
    tasks ||--o{ task_dependencies : "후행 (project_id, successor_task_id)"
    tasks ||--o{ task_activities : "(project_id, task_id)"
    projects ||--o{ milestones : "project_id"
    milestones ||--o{ milestone_tasks : "(project_id, milestone_id)"
    tasks ||--o| milestone_tasks : "(project_id, task_id) Task 당 최대 1"

    workflow_statuses {
        uuid id PK
        uuid project_id FK
        varchar category "NOT_STARTED, IN_PROGRESS, DONE, CANCELLED"
        varchar name_ko
        varchar name_en
        int position "열 순서"
        varchar color "선택, #rrggbb"
        boolean is_default
        tinyint default_marker UK "생성 STORED, 기본 1개"
        datetime archived_at
    }
    workflow_transitions {
        uuid project_id PK, FK
        uuid from_status_id PK, FK
        uuid to_status_id PK, FK
    }
    tasks {
        uuid id PK
        uuid project_id FK
        uuid parent_task_id FK "같은 프로젝트, 깊이는 앱 불변식"
        uuid status_id FK
        varchar status_category FK "상태 category 사본"
        varchar title
        mediumtext description "20000자 이하"
        uuid assignee_id FK "주 담당자 1명"
        varchar priority "NONE, LOW, MEDIUM, HIGH, URGENT"
        date start_date
        date due_date
        bigint position "열 안 순서, 서버만 채움"
        bigint wbs_position "형제 순서, 서버만 채움"
        datetime completed_at "DONE 일 때만"
        datetime archived_at
        uuid archived_by FK
        boolean archived_via_parent
        uuid created_by FK
    }
    task_participants {
        uuid task_id PK, FK
        uuid user_id PK, FK
        uuid project_id FK "사본"
    }
    task_dependencies {
        uuid id PK
        uuid project_id FK
        uuid predecessor_task_id FK
        uuid successor_task_id FK
        varchar type "FINISH_TO_START"
        uuid created_by FK
    }
    task_activities {
        uuid id PK
        uuid project_id FK
        uuid task_id FK
        uuid actor_id FK "시스템이면 NULL"
        varchar type "CREATED, UPDATED, ARCHIVED 등"
        varchar field "UPDATED 일 때만, UPDATED 면 필수"
        uuid custom_field_id "field 가 CUSTOM_FIELD 일 때"
        varchar cause "NOT NULL, 기본 USER, 계약 6값"
        json old_value
        json new_value
    }
    milestones {
        uuid id PK
        uuid project_id FK
        varchar name
        date due_date
        varchar status "OPEN, COMPLETED"
        datetime archived_at
    }
    milestone_tasks {
        uuid task_id PK, FK
        uuid milestone_id FK
        uuid project_id FK "사본"
    }
```


#### 2.3.1 V11 — WBS 다단계 트리 (카드 WBS-02 가 만들었다, D-128·D-130)

위 그림은 V1~V11 을 적용한 관계다(WBS-02, 2026-12-06). V11 이 `tasks` 의 자기 참조를 아래처럼 바꿨다 — V5 의 깊이 1 장치(`depth`·`parent_depth`·복합 부모 FK)는 없다(정확한 컬럼·제약·채우기는 명세 §2.16.1).

```mermaid
erDiagram
    tasks |o--o{ tasks : "부모 (project_id, parent_task_id) - 5단계, 깊이는 앱"
    tasks {
        uuid id PK
        uuid project_id FK
        uuid parent_task_id FK "같은 프로젝트, 깊이 0..4 는 앱 불변식"
        bigint wbs_position "형제 순서, 서버만 채움"
        bigint position "칸반 열 안 순서 그대로"
    }
```

- **사라지는 것**: `depth`·`parent_depth` 컬럼, `uq_tasks__project_id_id_depth`, 깊이 CHECK 둘, 옛 부모 인덱스. 부모 FK 는 `(project_id, parent_task_id) → tasks(project_id, id)`(§3 23번이 바뀐다).
- **더하는 것**: `wbs_position`(+ 범위 CHECK), 인덱스 `ix_tasks__project_id_parent_task_id_wbs_position`·`ix_tasks__project_id_archived_at_parent_task_id_wbs_position`, `ck_task_activities__cause` 의 `SUBTASK_ROLLUP`.
- **DB 에서 앱으로 옮겨 가는 불변식**: INV-14 의 "깊이 1" 부분 → 깊이 ≤ 5·순환 없음(§5 의 새 행). 같은 프로젝트·자기 자신 금지는 그대로 DB(INV-14 를 그렇게 줄인다 — WBS-02 가 테스트와 함께).
- 요약 Task(보관되지 않은 자식이 있는 Task)의 `start_date`/`due_date` 는 자식에서 집계해 저장한 값이다(D-129) — 컬럼은 그대로, 쓰는 규칙만 바뀐다. V11 은 보관되지 않은 부모와 함께 보관된 자식(`archived_via_parent`)을 가진 보관된 부모의 날짜를 한 번 채우고, 복원은 복원된 하위 트리부터 다시 계산한다.
- `wbs_position` 은 UNIQUE 가 아니다 — 형제 순서는 (`wbs_position`, `id`)(같은 값 허용, 형제는 보관 포함 — D-130).
- V11 은 WBS-14 가 끝나기 전에는 공유·배포 DB 에 적용하지 않고 그때까지 main 을 배포하지 않는다(D-128 배포 메모 — 배포 전 서버 DB 덤프).

### 2.4 사용자 정의 필드 (`customfield`)

값 테이블 8종은 같은 모양이다: `(task_id, field_id)` PK(MULTI 는 `option_id` 포함), Task 쪽 FK `(project_id, task_id)`, 필드 쪽 FK `(project_id, field_id, field_type)` — `field_type` 은 테이블마다 고정값이라 **필드 타입과 값 테이블 타입이 다르면 FK 가 거부**한다.

```mermaid
erDiagram
    projects ||--o{ custom_field_definitions : "project_id"
    custom_field_definitions ||--o{ custom_field_options : "field_id"
    tasks ||--o{ task_field_text_values : "(project_id, task_id)"
    tasks ||--o{ task_field_number_values : "(project_id, task_id)"
    tasks ||--o{ task_field_date_values : "(project_id, task_id)"
    tasks ||--o{ task_field_datetime_values : "(project_id, task_id)"
    tasks ||--o{ task_field_boolean_values : "(project_id, task_id)"
    tasks ||--o{ task_field_option_values : "(project_id, task_id)"
    tasks ||--o{ task_field_multi_option_values : "(project_id, task_id)"
    tasks ||--o{ task_field_user_values : "(project_id, task_id)"
    custom_field_definitions ||--o{ task_field_text_values : "TEXT"
    custom_field_definitions ||--o{ task_field_number_values : "NUMBER"
    custom_field_definitions ||--o{ task_field_date_values : "DATE"
    custom_field_definitions ||--o{ task_field_datetime_values : "DATETIME"
    custom_field_definitions ||--o{ task_field_boolean_values : "BOOLEAN"
    custom_field_definitions ||--o{ task_field_option_values : "SINGLE_SELECT"
    custom_field_definitions ||--o{ task_field_multi_option_values : "MULTI_SELECT"
    custom_field_definitions ||--o{ task_field_user_values : "USER"
    custom_field_options ||--o{ task_field_option_values : "(field_id, option_id)"
    custom_field_options ||--o{ task_field_multi_option_values : "(field_id, option_id)"
    project_members ||--o{ task_field_user_values : "(project_id, user_id)"

    custom_field_definitions {
        uuid id PK
        uuid project_id FK
        varchar field_key UK "프로젝트 안 유일, 불변"
        varchar name
        varchar field_type "8종, 불변"
        boolean required
        int position
        json settings
        datetime archived_at
    }
    custom_field_options {
        uuid id PK
        uuid field_id FK
        varchar label
        varchar color
        int position
        datetime archived_at
    }
    task_field_text_values {
        uuid task_id PK, FK
        uuid field_id PK, FK
        uuid project_id FK
        varchar field_type FK "TEXT 고정"
        text text_value "1 ~ 5000자"
    }
    task_field_number_values {
        uuid task_id PK, FK
        uuid field_id PK, FK
        uuid project_id FK
        varchar field_type FK "NUMBER 고정"
        decimal number_value "DECIMAL(38,9)"
    }
    task_field_date_values {
        uuid task_id PK, FK
        uuid field_id PK, FK
        uuid project_id FK
        varchar field_type FK "DATE 고정"
        date date_value
    }
    task_field_datetime_values {
        uuid task_id PK, FK
        uuid field_id PK, FK
        uuid project_id FK
        varchar field_type FK "DATETIME 고정"
        datetime datetime_value "UTC"
    }
    task_field_boolean_values {
        uuid task_id PK, FK
        uuid field_id PK, FK
        uuid project_id FK
        varchar field_type FK "BOOLEAN 고정"
        boolean boolean_value
    }
    task_field_option_values {
        uuid task_id PK, FK
        uuid field_id PK, FK
        uuid project_id FK
        varchar field_type FK "SINGLE_SELECT 고정"
        uuid option_id FK
    }
    task_field_multi_option_values {
        uuid task_id PK, FK
        uuid field_id PK, FK
        uuid option_id PK, FK "1행 = 1옵션"
        uuid project_id FK
        varchar field_type FK "MULTI_SELECT 고정"
    }
    task_field_user_values {
        uuid task_id PK, FK
        uuid field_id PK, FK
        uuid project_id FK
        varchar field_type FK "USER 고정"
        uuid user_id FK "프로젝트 구성원"
    }
```

### 2.5 협업 · 첨부 · 알림 (`collaboration`, `attachment`, `notification`)

```mermaid
erDiagram
    tasks ||--o{ task_comments : "task_id"
    task_comments |o--o{ task_comments : "대댓글 (task_id, parent_comment_id)"
    users ||--o{ task_comments : "author_id"
    tasks ||--o{ attachments : "task_id"
    task_comments |o--o{ attachments : "댓글 첨부 (task_id, comment_id)"
    users ||--o{ attachments : "uploaded_by"
    users ||--o{ notifications : "recipient_id"
    users |o--o{ notifications : "actor_id"
    projects |o--o{ notifications : "project_id"
    tasks |o--o{ notifications : "(project_id, task_id)"
    task_comments |o--o{ notifications : "(task_id, comment_id)"

    task_comments {
        uuid id PK
        uuid task_id FK
        uuid parent_comment_id FK "한 단계"
        uuid author_id FK
        text body "1~10000자, 삭제되면 NULL"
        datetime edited_at
        datetime deleted_at "소프트 삭제, 본문도 지움"
        uuid deleted_by FK
    }
    attachments {
        uuid id PK
        uuid task_id FK
        uuid comment_id FK "댓글 첨부면"
        uuid uploaded_by FK
        varchar file_name "표시용 원본 파일명"
        varchar storage_key UK "서버 생성 경로"
        varchar content_type "바이트로 판별"
        bigint size_bytes "1 이상, 빈 파일 거부"
        binary sha256
        datetime deleted_at "소프트 삭제"
        uuid deleted_by FK
    }
    notifications {
        uuid id PK
        uuid recipient_id FK
        varchar type "5종"
        uuid actor_id FK
        uuid project_id FK
        uuid task_id FK
        uuid comment_id FK
        varchar dedupe_key "recipient_id 와 UNIQUE"
        datetime read_at
    }
```

### 2.6 위키 (`wiki`, `attachment`) — V10, 카드 W3

```mermaid
erDiagram
    workspaces ||--o{ wiki_pages : "workspace_id"
    wiki_pages |o--o{ wiki_pages : "부모 (workspace_id, parent_id)"
    wiki_pages |o--o{ wiki_pages : "휴지통 묶음 뿌리 (workspace_id, trash_root_id)"
    users ||--o{ wiki_pages : "created_by, updated_by, deleted_by"
    wiki_pages ||--o{ wiki_files : "(workspace_id, page_id)"
    users ||--o{ wiki_files : "uploaded_by, deleted_by"

    wiki_pages {
        uuid id PK
        uuid workspace_id FK
        uuid parent_id FK "같은 워크스페이스, NULL = 루트"
        int position "형제 안 0..n-1"
        varchar title "1~200자"
        mediumtext content "정규형 JSON, 1 MiB 이하, 기본값 없음"
        smallint content_schema "1 이상"
        uuid created_by FK
        uuid updated_by FK
        datetime deleted_at "휴지통 — 세 컬럼 함께"
        uuid deleted_by FK
        uuid trash_root_id FK "묶음 뿌리, 뿌리는 자기 id"
    }
    wiki_files {
        uuid id PK
        uuid workspace_id FK "페이지의 사본"
        uuid page_id FK
        uuid uploaded_by FK
        varchar file_name
        varchar storage_key UK
        varchar content_type
        bigint size_bytes "1 이상"
        binary sha256
        datetime deleted_at "소프트 삭제"
        uuid deleted_by FK
    }
```

## 3. 관계 목록

FK 79개를 관계 단위로 정리했다(71~79 는 V10 위키). **ON DELETE / ON UPDATE 는 77개가 RESTRICT / RESTRICT**, 예외는 표에 적은 CASCADE 2개뿐이다(명세 §1.8). "사본"은 복합 FK 를 위해 자식이 들고 있는 부모 쪽 값이다(바뀔 수 없음).

| # | 부모 (1) | 자식 (N) | 자식 FK 컬럼 → 부모 컬럼 | 카디널리티 | ON DELETE | 소유 모듈 | 의미·삭제 시 |
|---|---|---|---|---|---|---|---|
| 1 | users | password_reset_tokens | `user_id` → `id` | 1 : 0..N | **CASCADE** | identity | 자격 증명 부산물 |
| 2 | SPRING_SESSION | SPRING_SESSION_ATTRIBUTES | `SESSION_PRIMARY_ID` → `PRIMARY_ID` | 1 : 0..N | **CASCADE** | identity | 공식 DDL |
| 3 | users | workspaces | `created_by` → `id` | 1 : 0..N | RESTRICT | workspace | PERSONAL 이면 소유자 |
| 4 | workspaces | workspace_members | `(workspace_id, workspace_type)` → `(id, type)` | 1 : 1..N | RESTRICT | workspace | type 사본 일치, type 변경 차단 |
| 5 | users | workspace_members | `user_id` → `id` | 1 : 0..N | RESTRICT | workspace | |
| 6 | workspaces | teams | `workspace_id` → `id` | 1 : 0..N | RESTRICT | team | |
| 7 | users | teams | `created_by` → `id` | 1 : 0..N | RESTRICT | team | 생성자 |
| 8 | teams | team_members | `(workspace_id, team_id)` → `(workspace_id, id)` | 1 : 0..N | RESTRICT | team | 같은 워크스페이스 |
| 9 | workspace_members | team_members | `(workspace_id, user_id)` → `(workspace_id, user_id)` | 1 : 0..N | RESTRICT | team | 팀 구성원 ∈ 워크스페이스 구성원 |
| 10 | workspaces | projects | `workspace_id` → `id` | 1 : 0..N | RESTRICT | project | |
| 11 | teams | projects | `(workspace_id, team_id)` → `(workspace_id, id)` | 0..1 : 0..N | RESTRICT | project | 선택, 같은 워크스페이스 |
| 12 | workspace_members | projects | `(workspace_id, owner_id)` → `(workspace_id, user_id)` | 1 : 0..N | RESTRICT | project | 소유자 ∈ 워크스페이스 구성원 |
| 13 | projects | project_members | `(workspace_id, project_id)` → `(workspace_id, id)` | 1 : 1..N | RESTRICT | project | workspace_id 사본 일치 |
| 14 | workspace_members | project_members | `(workspace_id, user_id)` → `(workspace_id, user_id)` | 1 : 0..N | RESTRICT | project | 프로젝트 구성원 ∈ 워크스페이스 구성원 (D-019) |
| 15 | projects | project_settings | `project_id` → `id` | 1 : 1 | RESTRICT | project | 생성 시 함께(앱) |
| 16 | projects | project_views | `project_id` → `id` | 1 : 0..N | RESTRICT | project | |
| 17 | users | project_views | `created_by` → `id` | 1 : 0..N | RESTRICT | project | |
| 18 | projects | workflow_statuses | `project_id` → `id` | 1 : 1..N | RESTRICT | workflow | 활성 1개 이상(앱) |
| 19 | workflow_statuses | workflow_transitions | `(project_id, from_status_id)` → `(project_id, id)` | 1 : 0..N | RESTRICT | workflow | 같은 프로젝트 |
| 20 | workflow_statuses | workflow_transitions | `(project_id, to_status_id)` → `(project_id, id)` | 1 : 0..N | RESTRICT | workflow | 같은 프로젝트 |
| 21 | projects | tasks | `project_id` → `id` | 1 : 0..N | RESTRICT | task | |
| 22 | workflow_statuses | tasks | `(project_id, status_id, status_category)` → `(project_id, id, category)` | 1 : 0..N | RESTRICT | task | 같은 프로젝트 상태 + 카테고리 사본, 참조 중 category 불변 |
| 23 | tasks | tasks | `(project_id, parent_task_id)` → `(project_id, id)`(V11 — 그 전 V5 는 `(…, parent_depth)` → `(…, depth)`, §2.3.1) | 0..1 : 0..N | RESTRICT | task | 같은 프로젝트(깊이·순환은 앱 불변식 — D-128) |
| 24 | project_members | tasks | `(project_id, assignee_id)` → `(project_id, user_id)` | 0..1 : 0..N | RESTRICT | task | 담당자 ∈ 프로젝트 구성원 |
| 25 | users | tasks | `created_by` → `id` | 1 : 0..N | RESTRICT | task | 작성자 |
| 26 | users | tasks | `archived_by` → `id` | 0..1 : 0..N | RESTRICT | task | 보관자 |
| 27 | tasks | task_participants | `(project_id, task_id)` → `(project_id, id)` | 1 : 0..N | RESTRICT | task | |
| 28 | project_members | task_participants | `(project_id, user_id)` → `(project_id, user_id)` | 1 : 0..N | RESTRICT | task | 참여자 ∈ 프로젝트 구성원 |
| 29 | tasks | task_dependencies | `(project_id, predecessor_task_id)` → `(project_id, id)` | 1 : 0..N | RESTRICT | task | 선행 |
| 30 | tasks | task_dependencies | `(project_id, successor_task_id)` → `(project_id, id)` | 1 : 0..N | RESTRICT | task | 후행 |
| 31 | users | task_dependencies | `created_by` → `id` | 1 : 0..N | RESTRICT | task | |
| 32 | tasks | task_activities | `(project_id, task_id)` → `(project_id, id)` | 1 : 0..N | RESTRICT | task | 추가 전용 이력 |
| 33 | users | task_activities | `actor_id` → `id` | 0..1 : 0..N | RESTRICT | task | 시스템이면 NULL |
| 34 | projects | custom_field_definitions | `project_id` → `id` | 1 : 0..50 | RESTRICT | customfield | 50개 상한(앱) |
| 35 | custom_field_definitions | custom_field_options | `field_id` → `id` | 1 : 0..N | RESTRICT | customfield | |
| 36–43 | tasks | `task_field_*_values` (8) | `(project_id, task_id)` → `(project_id, id)` | 1 : 0..N | RESTRICT | customfield | 같은 프로젝트 Task |
| 44–51 | custom_field_definitions | `task_field_*_values` (8) | `(project_id, field_id, field_type)` → `(project_id, id, field_type)` | 1 : 0..N | RESTRICT | customfield | 같은 프로젝트 필드 + 타입 일치, 값 존재 시 field_type 불변 |
| 52–53 | custom_field_options | `task_field_option_values`, `task_field_multi_option_values` | `(field_id, option_id)` → `(field_id, id)` | 1 : 0..N | RESTRICT | customfield | 옵션 ∈ 그 필드 |
| 54 | project_members | task_field_user_values | `(project_id, user_id)` → `(project_id, user_id)` | 1 : 0..N | RESTRICT | customfield | USER 값 ∈ 프로젝트 구성원 |
| 55 | projects | milestones | `project_id` → `id` | 1 : 0..N | RESTRICT | milestone | |
| 56 | milestones | milestone_tasks | `(project_id, milestone_id)` → `(project_id, id)` | 1 : 0..N | RESTRICT | milestone | 같은 프로젝트 |
| 57 | tasks | milestone_tasks | `(project_id, task_id)` → `(project_id, id)` | 1 : 0..1 | RESTRICT | milestone | Task 당 마일스톤 최대 1(PK) |
| 58 | tasks | task_comments | `task_id` → `id` | 1 : 0..N | RESTRICT | collaboration | |
| 59 | task_comments | task_comments | `(task_id, parent_comment_id)` → `(task_id, id)` | 0..1 : 0..N | RESTRICT | collaboration | 부모 댓글 = 같은 Task |
| 60–61 | users | task_comments | `author_id`, `deleted_by` → `id` | 1 : 0..N | RESTRICT | collaboration | |
| 62 | tasks | attachments | `task_id` → `id` | 1 : 0..N | RESTRICT | attachment | |
| 63 | task_comments | attachments | `(task_id, comment_id)` → `(task_id, id)` | 0..1 : 0..N | RESTRICT | attachment | 댓글 첨부 = 같은 Task |
| 64–65 | users | attachments | `uploaded_by`, `deleted_by` → `id` | 1 : 0..N | RESTRICT | attachment | |
| 66–67 | users | notifications | `recipient_id`, `actor_id` → `id` | 1 : 0..N | RESTRICT | notification | |
| 68 | projects | notifications | `project_id` → `id` | 0..1 : 0..N | RESTRICT | notification | |
| 69 | tasks | notifications | `(project_id, task_id)` → `(project_id, id)` | 0..1 : 0..N | RESTRICT | notification | Task ∈ 그 프로젝트 |
| 70 | task_comments | notifications | `(task_id, comment_id)` → `(task_id, id)` | 0..1 : 0..N | RESTRICT | notification | 댓글 ∈ 그 Task |
| 71 | workspaces | wiki_pages | `workspace_id` → `id` | 1 : 0..2000 | RESTRICT | wiki | 2,000 상한(살아 있는 + 휴지통 — 앱) |
| 72 | wiki_pages | wiki_pages | `(workspace_id, parent_id)` → `(workspace_id, id)` | 0..1 : 0..N | RESTRICT | wiki | 부모 = 같은 워크스페이스, 영구 삭제는 잎부터 |
| 73 | wiki_pages | wiki_pages | `(workspace_id, trash_root_id)` → `(workspace_id, id)` | 0..1 : 0..N | RESTRICT | wiki | 휴지통 묶음 뿌리(뿌리는 자기 자신 — 지우기 전에 비운다) |
| 74–76 | users | wiki_pages | `created_by`, `updated_by`, `deleted_by` → `id` | 1 : 0..N | RESTRICT | wiki | |
| 77 | wiki_pages | wiki_files | `(workspace_id, page_id)` → `(workspace_id, id)` | 1 : 0..N | RESTRICT | attachment | 파일의 페이지 = 같은 워크스페이스 |
| 78–79 | users | wiki_files | `uploaded_by`, `deleted_by` → `id` | 1 : 0..N | RESTRICT | attachment | |

`audit_logs` 에는 **FK 가 없다**(의도 — 감사 기록은 참조 대상보다 오래 살아야 하고, 실패한 로그인처럼 대상이 없을 수도 있다. 명세 §2 audit_logs).

## 4. DB 가 강제하는 불변식

"강제 수단"이 FK·UNIQUE·CHECK·NOT NULL 인 것만 적었다. **각 행은 `com.taskflow.migration` 의 같은 INV 번호 테스트가 고정한다**(올바른 행 통과 + 잘못된 행을 기대한 오류 코드와 제약 이름으로 거부). '실측 사례'는 설계 단계 스파이크 ID(명세 부록 A.3, 12.3.3·11.8.9 모두 기대 결과) 또는 P0-T08-DB 실측(E16)이다. 오류 코드: 1048 NOT NULL 컬럼에 NULL, 1062 유니크 위반, 1451 부모 행 삭제/변경 차단, 1452 자식 행 FK 위반, 4025 CHECK 위반, 1264 범위 초과, 1406 길이 초과. 코드 CHECK 의 허용 목록이 계약 enum 과 같은지는 `ContractEnumAlignmentTest` 가 따로 강제한다.

| ID | 불변식 | 강제 수단 | 근거 | 실측 사례 |
|---|---|---|---|---|
| INV-01 | 사용자당 PERSONAL 워크스페이스 **최대 1개** | 생성 컬럼 `personal_owner_id` + `uq_workspaces__personal_owner_id` | D-012·D-013 | N09 (1062) |
| INV-02 | PERSONAL 워크스페이스 구성원은 **OWNER 1명 이하** | `workspace_type` 사본 + `fk_workspace_members__workspaces` + 생성 컬럼 UNIQUE + `ck_workspace_members__personal_owner_only` | D-013 · D-041 P-05 | N12 (1062), N13 (1452), N24 (1452, 프로젝트 쪽 파급) |
| INV-03 | 구성원이 있는 워크스페이스의 `type` 은 바뀌지 않는다 | 복합 FK ON UPDATE RESTRICT | D-013 | N15 (1451) |
| INV-04 | 팀 구성원 ∈ 같은 워크스페이스 구성원, 팀과 같은 워크스페이스 | `fk_team_members__teams`, `fk_team_members__workspace_members` | D-013 | N16, N17 (1452) |
| INV-05 | 프로젝트의 팀은 같은 워크스페이스 | `fk_projects__teams` | §6.1 | N18 (1452) |
| INV-06 | 프로젝트 소유자 ∈ 그 워크스페이스 구성원 | `fk_projects__workspace_members` | §6.1 | N19 (1452), R12 (1451) |
| INV-07 | 프로젝트 구성원 ∈ 그 워크스페이스 구성원 | `fk_project_members__workspace_members` + `workspace_id` 사본 FK | **D-019** | N22, N23, N24 (1452) |
| INV-08 | 프로젝트당 기본 상태 **최대 1개**, 기본은 활성 + NOT_STARTED/IN_PROGRESS | 생성 컬럼 `default_marker` UNIQUE + `ck_workflow_statuses__default_active_open` | D-015 | N30 (1062), N31, N32 (4025) |
| INV-09 | 전환 규칙의 두 상태는 같은 프로젝트, 자기 전환·중복 없음 | 복합 FK 2개 + PK + CHECK | D-015·D-019 | N36 (1452), N37 (4025), N38 (1062) |
| INV-10 | **Task 상태는 그 프로젝트의 상태** | `fk_tasks__workflow_statuses` | **D-019, 필수 시나리오 4** | N40 (1452) |
| INV-11 | `tasks.status_category` = 상태의 `category`, 참조되는 동안 상태 `category` 불변 | 같은 복합 FK(카테고리 포함) | D-015a · D-041 P-02 | N41 (1452), N44 (1451) |
| INV-12 | `completed_at` 은 DONE 일 때만, DONE 이면 반드시 | `ck_tasks__completed_at_matches_category` | D-041 P-02 | N42, N43 (4025) |
| INV-13 | 주 담당자 ∈ 그 프로젝트 구성원 | `fk_tasks__project_members` | **D-019·D-020** | N49, N50 (1452) |
| INV-14 | 부모 Task 는 같은 프로젝트 + 자기 자신 불가 — V11(WBS-02, D-128)이 깊이 1 장치(`depth`/`parent_depth`·복합 FK·CHECK 2개)를 지웠다, 깊이·순환은 §5 앱 불변식(5단계 — 카드 WBS-04 부터) | `fk_tasks__tasks__parent` `(project_id, parent_task_id) → (project_id, id)` + `ck_tasks__not_own_parent` | D-017(Superseded by **D-128**) · D-041 P-01 | N51 (4025), N52, N53 (1452), N54 (1451), N55 (4025), 동시성 E13 |
| INV-15 | 참여자 중복 없음, 참여자 ∈ 프로젝트 구성원, 참여 행과 Task 같은 프로젝트 | PK `(task_id, user_id)` + 복합 FK 2개 | **D-020, 필수 시나리오 3** | N58 (1062), N59–N61 (1452) |
| INV-16 | 의존성: 같은 프로젝트, 중복·자기 참조 없음 (순환은 앱) | 복합 FK 2개 + UNIQUE + CHECK | D-022 | N62 (1062), N63 (4025), N64 (1452) |
| INV-17 | `field_key` 는 프로젝트 안에서 보관 포함 유일, 형식 고정 | `uq_custom_field_definitions__project_id_field_key` + REGEXP CHECK | D-021 | N70 (1062), N71 (4025) |
| INV-18 | **필드 값의 Task 와 필드는 같은 프로젝트** | 값 테이블의 두 복합 FK 가 같은 `project_id` 사용 | **D-019, 필수 시나리오 5** | N76, N77 (1452) |
| INV-19 | **값 테이블 타입 = 필드 타입**, 값이 있으면 `field_type` 불변 | `field_type` 고정값(DEFAULT+CHECK) + `(project_id, field_id, field_type)` FK | **D-019·D-021, 필수 시나리오 13** | N74, N82 (1452), N75 (4025), N86 (1451) |
| INV-20 | 선택 값의 옵션은 그 필드의 옵션 | `(field_id, option_id)` FK | D-021 | N81, N84 (1452) |
| INV-21 | USER 값 ∈ 그 프로젝트 구성원 | `fk_task_field_user_values__project_members` | D-021 | N85 (1452) |
| INV-22 | Task 당 필드 값 1개, MULTI 옵션 중복 없음 | PK | D-021 | N80, N83 (1062) |
| INV-23 | 마일스톤 연결: 같은 프로젝트, Task 당 최대 1개 | 복합 FK 2개 + PK `(task_id)` | D-023 | N87 (1062), N88, N89 (1452) |
| INV-24 | 대댓글의 부모 댓글은 같은 Task | `fk_task_comments__task_comments__parent` | D-024 | N90 (1452) |
| INV-25 | 댓글 첨부는 같은 Task 의 댓글 | `fk_attachments__task_comments` | D-025 | N93 (1452) |
| INV-26 | 저장 키 유일, 경로 탐색·절대 경로 불가, MIME 형식 | UNIQUE + REGEXP CHECK | D-025 | N94 (1062), N95–N97 (4025) |
| INV-27 | 알림 중복 생성 없음 | `uq_notifications__recipient_id_dedupe_key` (`dedupe_key` NOT NULL) | **D-026** | N98 (1062) |
| INV-28 | 알림 참조 정합: 댓글 ∈ Task ∈ 프로젝트, 유형별 필수 참조 | 복합 FK 2개 + CHECK 4개 | D-026 | N99, N100 (4025), N101, N102 (1452) |
| INV-29 | 재설정 토큰 해시 유일·32바이트, 만료 > 발급 | UNIQUE + `BINARY(32)` + CHECK | D-012 | N06 (1062), N07 (4025), N08 (1406) |
| INV-30 | 이메일 유일 + 정규화(ASCII 대문자·공백 없음) | UNIQUE(`utf8mb4_nopad_bin`) + CHECK | D-012 | N01 (1062), N02, N05 (4025) |
| INV-31 | 보관·삭제 짝(`archived_at`/`archived_by`, `deleted_at`/`deleted_by`), `archived_via_parent` 는 보관된 하위 Task 만, PERSONAL 보관 불가 | CHECK | D-018·D-024·D-025 | N11, N56, N57, N92 (4025) |
| INV-32 | 코드 값은 허용 목록만, **대소문자·끝 공백까지 정확** | `utf8mb4_nopad_bin` 컬럼 + `IN (…)` CHECK | D-008·D-016·D-041 P-08 | N10, N14, N21, N26, N35, N45, N72 (4025) |
| INV-33 | 시작일 ≤ 마감일 | CHECK | D-022 | N20, N46 (4025) |
| INV-34 | 텍스트 길이 상한·공백만 금지, JSON 은 객체 | CHECK | D-021·D-024 | N33, N48, N78, N91, N25, N73 (4025) |
| INV-35 | `position` 은 JS 안전 정수 범위, 숫자 필드는 DECIMAL(38,9) 범위 | CHECK, 타입 | 명세 §4 | N47 (4025), N79 (1264) |
| INV-36 | 세션 삭제 시 속성도 삭제 | 공식 DDL CASCADE | D-012 | F03·F04 → R18 |
| INV-37 | 활동 이력: `field = 'CUSTOM_FIELD'` ⇔ `custom_field_id` 있음, 코드 형식 | `ck_task_activities__custom_field_pair`(null-safe `<=>`) + 형식 CHECK | D-027·계약 `TaskActivity` | A09, A10, A11, A12 (4025) |
| INV-38 | 의존성 유형은 `FINISH_TO_START` 만, 색은 `#rrggbb`(계약 패턴), Task 설명 ≤ 20,000자 | CHECK | D-022·계약 | A06, A04, A02 (4025) |
| INV-39 | 활동 원인 `cause` 는 계약 `TaskActivityCause` 6값 중 하나 — **NULL 없음**(생략하면 `USER` = 사람의 직접 변경), 대소문자·끝 공백까지 정확 *(P0-T08-DB 재정의 — 이전: NULL 또는 UPPER_SNAKE 형식)* | `cause` NOT NULL DEFAULT `'USER'` + `ck_task_activities__cause`(`IN` 6값, `utf8mb4_nopad_bin`) | D-044 · **D-048 A-02** | E16 · P0-T08-DB 테스트 (1048, 4025) |
| INV-40 | 설명(`DESCRIPTION`) 변경 이력은 값 없이(`old_value`·`new_value` SQL NULL) | `ck_task_activities__description_without_values` | D-044 | P1-T02 테스트 (4025) |
| INV-41 | 활동 `field` 는 `type = 'UPDATED'` 일 때만 있고, `UPDATED` 면 반드시 있다 | `ck_task_activities__field_matches_type` — `(type = 'UPDATED') = (field IS NOT NULL)`(양방향 — 명세 §7.4 X-05) | **D-048 A-21** · 계약 `TaskActivity.field` | E16 · P0-T08-DB 테스트 (4025) |
| INV-42 | 삭제되지 않은 댓글의 본문은 1~10,000자, **삭제된 댓글의 본문은 NULL**(삭제하면 본문을 지운다) | `body` NULL 허용 + `ck_task_comments__body_matches_deleted`(`body IS NOT NULL` 명시 — CHECK 는 UNKNOWN 을 통과시키므로, 명세 §1.14·§7.4 X-04) | D-024 · **D-046** · **D-048 A-01** | E16 · P0-T08-DB 테스트 (4025) |
| INV-43 | 첨부 크기는 1바이트 이상(빈 파일 없음) | `ck_attachments__size_positive` | **D-048 A-20** · 계약 `Attachment.sizeBytes` minimum 1 | E16(N97b 의 −1 도) · P0-T08-DB 테스트 (4025) |
| INV-44 | 위키 페이지의 부모는 **같은 워크스페이스**의 페이지, 자기 자신은 부모가 될 수 없다(더 긴 순환·깊이 10 은 앱 — §5) | `fk_wiki_pages__wiki_pages__parent` + `ck_wiki_pages__not_own_parent` | D-019 · D-123 | 카드 W3 테스트 (1452, 1451, 4025) |
| INV-45 | 휴지통 세 컬럼 `deleted_at`·`deleted_by`·`trash_root_id` 는 함께 NULL 이거나 함께 값, 묶음 뿌리는 같은 워크스페이스의 페이지 | `ck_wiki_pages__deleted_triple` + `fk_wiki_pages__wiki_pages__trash_root` | D-123 · ADR-013 §3.3 | 카드 W3 테스트 (4025, 1452) |
| INV-46 | 위키 본문은 유효한 JSON 이고 **1,048,576 바이트 이하**(문자 수가 아니다), DB 기본값 없음 · 노드 깊이 32(JSON 66단계) 문서는 상한 크기에서도 받는다(JSON 검사가 문서 한도보다 먼저 막지 않는다 — MariaDB 12.3.3 실측) · 제목 공백만 금지 · `position ≥ 0` · `content_schema ≥ 1` | `ck_wiki_pages__content_json`·`__content_size`·`__title_not_blank`·`__position_not_negative`·`__content_schema_positive` + `content` NOT NULL 기본값 없음 | D-124 · FR-355 | 카드 W3 테스트 (4025, 1048, 1364, 1406) |
| INV-47 | 위키 파일의 페이지는 같은 워크스페이스, 저장 키 유일·형식, MIME 형식, 크기 1 이상, 삭제 짝(V8 첨부와 같은 규칙) | `fk_wiki_files__wiki_pages` + UNIQUE + CHECK 5 | D-125 · ADR-013 §3.8 | 카드 W3 테스트 (1452, 1451, 1062, 4025) |
| INV-48 | 자식·묶음 구성원·파일이 가리키는 위키 페이지는 지울 수 없다 — 영구 삭제는 파일 → 부모가 지워지는 다른 묶음은 루트로 → 잎부터 → 뿌리의 휴지통 표시를 비운 뒤 뿌리 삭제(뿌리의 `trash_root_id = id` 자기 참조도 RESTRICT 에 걸린다 — 실측) | RESTRICT 자기 FK 2 + `fk_wiki_files__wiki_pages` | ADR-013 §3.3 | 카드 W3 테스트 (1451) |
| INV-49 | 첨부 한도 설정값(`workspaces.attachment_max_file_size_bytes`·`workspaces.attachment_quota_bytes`·`projects.attachment_max_file_size_bytes`)은 NULL 이거나 1 MiB(1,048,576) 이상이고 1 MiB 의 배수다 — 서버 값·워크스페이스 값·1 TiB 상한과 "프로젝트 값 ≤ 워크스페이스 값"은 앱(§5) | CHECK 3 (V12) | D-148 | 카드 b4ad 테스트 (4025) |

## 5. 애플리케이션이 강제하는 불변식 (DB 미강제) — 그리고 이유

| 규칙 | 왜 DB 가 못/안 하나 | 담당 |
|---|---|---|
| PERSONAL 워크스페이스·기본 상태 '**정확히** 1개'의 최소 쪽, 활성 상태 최소 1개, TEAM OWNER 최소 1명, 명시적 MANAGER 최소 1명 | 개수 하한은 제약으로 표현 불가 | 앱 — 부모 행 `FOR UPDATE` 후 검사 |
| 의존성 순환 금지 | 그래프 성질 | 앱 — 프로젝트 행 잠금 후 탐색(D-022) |
| 첨부 한도 설정은 상위 값을 넘지 않는다 — 워크스페이스 값 ≤ 서버 값, 프로젝트 값(`projects.attachment_max_file_size_bytes`) ≤ `min(서버 값, 워크스페이스 값)`, 워크스페이스 파일 상한을 그 워크스페이스의 가장 큰 프로젝트 값(보관 포함)보다 낮추지 않는다 | 서버 값은 설정이라 바뀌고, 다른 테이블 값과의 비교는 CHECK 로 못 한다 | 앱 — D-148: 워크스페이스 행 `FOR UPDATE`(워크스페이스 수정) / `LOCK IN SHARE MODE` 뒤 프로젝트 행 `FOR UPDATE`(관리자 쓰기)로 직렬화, 업로드는 유효 값으로 다시 깎는다 |
| 위키 트리: 자손 아래로 옮기기 금지(순환), 깊이 ≤ 10(루트 = 1, 하위 트리 포함), 워크스페이스당 페이지 ≤ 2,000(휴지통 포함), 형제 `position` 0..n−1 | 그래프·행 사이 성질(자기 참조 CHECK 는 길이 1 순환만 — INV-44) | 앱 — 워크스페이스 행 → 페이지 행 잠금 후 `WikiTreeRules`(D-123, ADR-013 §3.3) |
| 담당자는 VIEWER 불가, 역할이 VIEWER 로 바뀌면 그 사람의 담당 배정 해제(D-044, 활동 `cause = ROLE_CHANGED`) | FK 는 역할 값을 볼 수 없다(역할 사본을 두면 역할 변경마다 Task 갱신 필요) | 앱 — 422 `ASSIGNEE_NOT_ALLOWED` |
| 보관되지 않은 Task 는 보관되지 않은 상태를 가리킨다 — 상태 보관 시 비보관 Task 만 대체 상태로, 보관된 Task 는 복원 때 기본 상태로(활동 `cause = STATUS_ARCHIVED`) | FK 는 보관 여부를 모른다(`archived_at` 을 키에 넣으면 보관이 키 변경이 된다) | 앱 — D-046, 보관과 지정의 경쟁은 상태 행 `FOR UPDATE`/`FOR SHARE` 재검사(D-048 A-07) |
| 대댓글의 부모는 최상위 | D-024 결정(댓글은 생성 후 부모가 바뀌지 않아 생성 시 검사로 충분) | 앱 + 테스트 |
| 보관된 Task·프로젝트 읽기 전용, 하위 Task 연쇄 보관/복원(어느 깊이든 — D-128, 카드 WBS-03), 보관된 부모 아래 생성·이동 금지 | 상태 전이 규칙 | 앱 — 409 `TASK_ARCHIVED`/`PARENT_ARCHIVED` |
| Task 트리 — V11(WBS-02) 부터 DB 는 같은 프로젝트·자기 자신 금지만(INV-14), 나머지는 앱(카드 WBS-04 `1b95435`·WBS-05 `b5a7171`·WBS-06 `912ff12`): 깊이 ≤ 5(새 부모 깊이 + 1 + 하위 트리 높이), 순환 없음, 보관되지 않은 자손 ≤ 1,999(하위 트리 ≤ 2,000 — 같은 뿌리 안의 이동·최상위로 옮기기·복원은 보지 않음), 이동으로 조상–자손이 될 의존성 없음, 요약 날짜 = 자식 집계(D-129) | 그래프·행 사이 성질 — V5 의 깊이 FK 는 하위 트리 이동을 막아 V11 이 지웠다(§2.3.1) | 앱 — `projects` 행 배타 잠금(모양 변경) 또는 사슬 잠금(깊이 단계마다 한 문장) 뒤 판정(D-133), 422 `INVALID_PARENT_TASK`·`LIMIT_EXCEEDED` |
| 필수 필드 충족, 활성 옵션만 선택, 보관 필드 쓰기 금지, 옵션은 선택형 필드에만 | 행 사이·상태 의존 규칙 | 앱 — D-021 오류 코드 |
| 전환 규칙(`enforce_transitions`) | 설정 의존 | 앱 — 422 `TRANSITION_NOT_ALLOWED` |
| 개수 상한 15종 — 아래 §5.1 표 | 행 사이 개수는 CHECK·FK 로 표현할 수 없다(트리거 안 씀) | 앱 — 부모 행 잠금 후 세기, 422 `LIMIT_EXCEEDED`(요청 목록 길이는 400) |
| 프로젝트 소유자는 MANAGER | 프로젝트↔멤버십 상호 FK 는 지연 제약이 없어 첫 행 삽입 불가 | 앱 |
| 팀은 TEAM 워크스페이스에만 | 가치 대비 비용(사본 컬럼 추가) | 앱 |
| `config`·`settings` JSON 의 구조, 시간대 실재성, 이메일 형식, NUMBER 소수부 ≤ 9자리(DB 는 조용히 반올림), 첨부 파일명 정규화(D-048 A-20) | 스키마 검증·외부 데이터 | 앱 |
| 감사 `event_type`·활동 `type`·`field` 의 목록 | DB 는 형식만 본다(목록을 고정하면 이벤트·유형마다 마이그레이션) — 감사 목록의 정본은 명세 §2.5 표, 활동은 계약 enum | 앱 enum |
| 모든 권한(읽기 404/쓰기 403), 알림의 자기 행동 제외, 접근을 잃은 수신자의 알림 조회 제외(D-046) | 사용자 맥락 | 앱(D-013) |

### 5.1 앱이 강제하는 개수 상한 (P0-T07-A A-13 · D-048 A-23 · D-049)

값의 정본은 **계약**(오퍼레이션 설명·`docs/api/README.md` §4.1). 각 상한을 어떤 인덱스로 세는지는 명세 §1.13.

| 상한 | 값 | 세는 것 | 근거 |
|---|---|---|---|
| 사용자당 소속 워크스페이스 | 100 | PERSONAL 포함 | D-048 A-23 |
| 워크스페이스 구성원 | 1,000 | | D-048 A-23 |
| 워크스페이스당 팀 | 200 | 팀은 삭제·보관 없음 | D-048 A-23 |
| 프로젝트 구성원 | 1,000 | 명시적 구성원 | D-048 A-23 |
| 프로젝트당 활성 상태 | 30 | 보관 제외 | D-048 A-23 |
| 프로젝트당 활성 사용자 정의 필드 | 50 | 보관 제외 | D-021a |
| 필드당 활성 옵션 | 100 | 보관 제외 | D-048 A-23 |
| 프로젝트당 활성 마일스톤 | 500 | 보관 제외(복원 포함) | D-048 A-23 |
| Task 첨부 | 100 | 삭제되지 않은 첨부, **댓글 첨부 포함** | D-048 A-23 · D-049 |
| 댓글 첨부 | 10 | 삭제되지 않은 첨부 | D-048 A-23 |
| 부모 Task 당 하위 Task | 200 | 보관된 하위 Task 포함 | D-049 |
| Task 트리 깊이(앱 — 카드 WBS-04·WBS-05, DB 는 V11 부터 강제하지 않음) | 5단계 | 깊이 0..4, 옮기는 하위 트리 포함 | D-128 |
| Task 당 보관되지 않은 자손(앱 — 카드 WBS-04·WBS-05) | 1,999 | 새 사슬의 뿌리 기준(뿌리를 포함한 하위 트리 ≤ 2,000), 같은 뿌리 안의 이동·최상위로 옮기기·복원은 보지 않음 | D-128 |
| 최상위 댓글당 대댓글 | 500 | 삭제된 대댓글 포함 | D-049 |
| Task 당 의존성 | 100 | 선행 + 후행, 보관된 상대 포함 | D-049 |
| Task 참여자 | 50 | 요청 목록 길이(→ 400) | D-047 |
| MULTI_SELECT 선택 수 | 50 | 요청 값 목록 길이(→ 400) | D-021 |

**데이터 상한이 아닌 것**: "프로젝트당 활성 Task 2,000" 은 보드·타임라인 한 응답에 담는 **응답 상한**(`truncated`)이다 — 프로젝트의 활성 Task 수는 제한하지 않고 생성·복원에 `LIMIT_EXCEEDED` 가 없다(D-011 정정 — D-048 A-04·D-049). 2,000 을 넘는 프로젝트에서의 인덱스·정렬 비용(리스트 기본 정렬 `createdAt,desc` 는 받쳐 주는 인덱스가 없어 프로젝트 행 전체를 filesort — 명세 §3 Q12·Q13)은 **Phase 7 성능 시나리오의 위험**으로 관리한다(명세 §9 U-06). 보관된 상태·필드·옵션·마일스톤의 개수도 제한하지 않는다(D-049 — 위험 수용).

## 6. 삭제·보관 정책

### 6.1 테이블별

| 테이블 | 물리 삭제(DELETE) | 보관·소프트 삭제 | 비고 |
|---|---|---|---|
| users | 없음(MVP) | — | 탈퇴·익명화는 P2 — 모든 users FK 가 RESTRICT |
| workspaces | 없음 | `archived_at` — **미사용**(워크스페이스 보관은 P2, D-018a) | PERSONAL 삭제·보관 불가(CHECK) |
| workspace_members | 구성원 제거 | — | §6.3 절차 |
| teams | 없음 | `archived_at` — **미사용**(MVP 에서 팀 보관·삭제 없음, D-044) | 이름 변경·구성원 관리만 |
| team_members | 팀에서 제거, 워크스페이스 구성원 제거 | — | |
| projects | 없음 | `archived_at` | 보관 = 읽기 전용 |
| project_members | 구성원 제거 | — | §6.3 절차 |
| project_settings | 없음 | — | 프로젝트와 수명 같음 |
| project_views | (API 생기면) 사용자가 뷰 삭제 | — | **테이블 미사용** — 저장된 뷰는 P2(요구사항 FR-033·A-17, D-041 C-05) |
| workflow_statuses | 없음 | `archived_at` | Task 가 남았으면 대체 상태로 이동 후 보관 |
| workflow_transitions | 규칙 편집(전체 교체) | — | |
| tasks | 없음 | `archived_at`·`archived_by`·`archived_via_parent` | D-018(D-128 개정 — 어느 깊이든 연쇄) |
| task_participants | 전체 교체, 구성원 제거 | — | |
| task_dependencies | 의존성 삭제 API | — | |
| task_activities | 없음 | — | 추가 전용 |
| custom_field_definitions / custom_field_options | 없음 | `archived_at` | 값 보존 |
| `task_field_*_values` | 값 지우기·MULTI 교체·(USER) 구성원 제거 | — | 값 행 없음 = 값 없음 |
| milestones | 없음 | `archived_at` | |
| milestone_tasks | 연결 해제 | — | |
| task_comments | 없음 | `deleted_at`·`deleted_by` + **본문 NULL**(D-046) | 행은 남아 대댓글 구조 유지, 지운 본문은 DB 에도 남지 않음(CHECK — INV-42) |
| attachments | 없음 | `deleted_at`·`deleted_by` | 물리 파일 정리 P2 |
| notifications | 없음(MVP) | — | 보존 정리 P2 |
| wiki_pages | 영구 삭제(ADMIN 이상 — 휴지통 묶음 단위, 잎부터, INV-48) | 휴지통 `deleted_at`·`deleted_by`·`trash_root_id`(묶음 — 복원 가능) | 자동 영구 삭제 없음(ADR-013 §7) |
| wiki_files | 묶음 영구 삭제 때 파일 행부터(커밋 뒤 파일 — D-078) | `deleted_at`·`deleted_by` | 고아 정리는 W7 이 `wiki_files` 까지 넓힌다 |
| audit_logs | 없음 | — | 추가 전용 |
| password_reset_tokens | 만료 정리 | `used_at`(1회용) | users 삭제 시 CASCADE |
| SPRING_SESSION(+ATTRIBUTES) | 만료·로그아웃·무효화 | — | 속성은 CASCADE |

### 6.2 ON DELETE 원칙
- RESTRICT 기본: 물리 삭제하지 않는 엔티티를 참조하므로 실수로 인한 삭제를 막는 안전망이 된다. 물리 삭제가 정상 흐름인 테이블(멤버십·링크·값·뷰·전환·의존성)은 **자식이 없거나**, 자식이 있으면(멤버십) 앱이 먼저 정리한다.
- CASCADE 는 2개뿐(세션 속성, 재설정 토큰).
- **SET NULL 금지**: 복합 FK 의 SET NULL 은 FK 의 모든 컬럼을 NULL 로 만들려 해서 NOT NULL `project_id` 와 함께 쓸 수 없다(생성 실패, errno 150 — 명세 부록 E02). 그래서 담당자 해제 같은 정리는 앱의 명시적 UPDATE 다.

### 6.3 구성원 제거 절차와 FK 차단 지점 (D-019a + 보강)

**InnoDB 는 막고 있는 FK 중 하나만 보고한다**(실측: 담당 해제·참여 삭제를 마친 뒤에도 첫 시도와 같은 USER 값 FK 이름이 나왔다). 앱은 오류 메시지로 남은 단계를 추측하지 말고 **아래 단계를 전부 수행한 뒤** 멤버십을 지운다. 모두 한 트랜잭션이며, 각 Task 변경은 `version` 을 올리고 활동 이력을 남긴다 — 별도 활동 유형은 없고 `UPDATED` + `field`(`ASSIGNEE`·`PARTICIPANTS`·`CUSTOM_FIELD`) + **`cause = MEMBER_REMOVED`**(계약 `TaskActivityCause`, INV-39).

**프로젝트 구성원 제거 — 사용자 U, 프로젝트 P** (실측 R01~R07)

| 단계 | SQL (개요) | 하지 않으면 막는 FK | 결정 로그 |
|---|---|---|---|
| 0 | 프로젝트 행 `SELECT … FOR UPDATE`, 명시적 MANAGER 최소 1명 검사 | — | D-019a |
| 1 | `UPDATE tasks SET assignee_id = NULL, version = version + 1, updated_at = :now WHERE project_id = :P AND assignee_id = :U` — **보관된 Task 포함** | `fk_tasks__project_members` | D-019a · D-041 P-03(보관 Task 포함) |
| 2 | `DELETE FROM task_participants WHERE project_id = :P AND user_id = :U` | `fk_task_participants__project_members` | D-019a |
| 3 | `DELETE FROM task_field_user_values WHERE project_id = :P AND user_id = :U` (해당 Task `version`+1) | `fk_task_field_user_values__project_members` | **D-041 P-03 으로 추가된 단계** |
| 4 | `DELETE FROM project_members WHERE project_id = :P AND user_id = :U` + 감사 `PROJECT_MEMBER_REMOVED` | — | D-019a |

**워크스페이스 구성원 제거 — 사용자 U, 워크스페이스 W** (실측 R10~R16)

| 단계 | SQL (개요) | 하지 않으면 막는 FK | 결정 로그 |
|---|---|---|---|
| 0 | 워크스페이스 행 `FOR UPDATE`; PERSONAL 이면 거부, TEAM 의 OWNER 최소 1명 검사 | — | D-013 |
| 1 | U 가 구성원인 W 의 모든 프로젝트(`project_members WHERE workspace_id = :W AND user_id = :U`)에 위 1~4 | `fk_project_members__workspace_members` | D-019a |
| 2 | U 가 소유자인 프로젝트가 있으면 **제거를 거부**한다 — 계약: 422 `PROJECT_OWNER_NOT_MANAGER`, 클라이언트가 먼저 `updateProject` 로 `ownerId` 를 바꾼다(`UPDATE projects SET owner_id = :new, version = version + 1 …`) | `fk_projects__workspace_members` | **보강 P-03(새 단계)** — 계약과 일치 |
| 3 | `DELETE FROM team_members WHERE workspace_id = :W AND user_id = :U` | `fk_team_members__workspace_members` | D-019a(팀 구성원 삭제) |
| 4 | `DELETE FROM workspace_members WHERE workspace_id = :W AND user_id = :U` + 감사 `WORKSPACE_MEMBER_REMOVED` | — | D-019a |

**막지 않는 참조**: 작성자(`tasks.created_by`, `task_comments.author_id`, `attachments.uploaded_by`, `project_views.created_by` …), 보관자·삭제자, 활동·알림의 행위자, 알림 수신자는 모두 `users` 를 참조하므로 멤버십 제거와 무관하다(실측 R17 — 댓글 작성자로 남은 채 제거 성공). 제거된 사람의 이름은 계속 표시된다.

**보관된 Task 의 예외**: D-018 은 보관된 Task 를 읽기 전용으로 두지만, 1~3단계는 보관된 Task 도 바꿔야 FK 가 풀린다(실측: 보관된 Task 의 담당자 때문에 R01 차단). 이 정리 경로는 `TASK_ARCHIVED` 검사의 **시스템 예외**로 둔다(D-041 P-03). 정리로 바뀐 Task 의 활동 이력에는 `cause = MEMBER_REMOVED`(D-044)를 남긴다. 이 절차 전체를 `MemberRemovalOrderTest` 가 고정한다.

**계약과 일치(명세 §8.2 C-03 — 반영됨)**: 계약의 `removeProjectMember` 는 "보관된 Task 를 포함해 ① 담당 배정 해제 ② 참여 행 삭제 ③ 그 사람을 가리키는 USER 필드 값 삭제 ④ 구성원 삭제, 바뀐 Task 마다 `version` 증가·활동 이력(`cause = MEMBER_REMOVED`)·감사 로그"를, `removeWorkspaceMember` 는 그 워크스페이스의 모든 프로젝트(보관된 프로젝트·Task 포함)에 같은 절차 + 팀 소속 삭제를 명시한다 — 위 단계표와 같다. (P1-T02 시점에는 3단계와 보관된 Task 포함이 계약에 없어 설명대로 구현하면 실측 R05 처럼 1451 로 실패했다.)

### 6.4 그 밖의 정리 순서

| 작업 | 순서 | FK 영향 |
|---|---|---|
| 상태 보관 | (프로젝트 행 잠금 → 상태 행 `FOR UPDATE` — D-048 A-07) ① 기본 상태면 다른 상태를 기본으로(해제 → 지정) ② 남은 **보관되지 않은** Task 를 대체 상태로 이동(`status_id`·`status_category`·`completed_at`·`position` 함께, 활동 `cause = STATUS_ARCHIVED`) — 보관된 Task 는 그대로 두고 **복원할 때** 기본 상태로 옮긴다(D-046) ③ `archived_at` 설정 ④ 그 상태가 들어간 전환 규칙 정리(앱 정책) | 보관은 키를 바꾸지 않으므로 FK 무관 |
| 댓글 삭제 | 한 UPDATE 로 `deleted_at`·`deleted_by` 설정 + `body = NULL`(D-046) → 같은 트랜잭션에서 그 댓글의 첨부 소프트 삭제. 삭제 사실을 어디에 기록하더라도 본문은 남기지 않는다(D-046·FR-205 — 현재 감사 목록·활동 유형에는 댓글 삭제가 없다) | 행은 남는다(대댓글 FK 유지). 본문을 남긴 삭제·되살리기는 CHECK 가 거부(INV-42) |
| 상태 카테고리 변경 | 지원하지 않는다(D-015a) — 새 상태 생성 → Task 이동(활동 `cause = STATUS_ARCHIVED`) → 기존 상태 보관 | 참조 Task 가 있으면 1451 |
| 필드·옵션 보관 | `archived_at` 만 설정, 값 유지 | FK 무관 |
| 필드 타입 변경 | 지원하지 않는다 — 보관 후 새 필드(D-021) | 값이 있으면 1451 |
| 의존성·마일스톤 연결·참여자·값 해제 | 해당 행 DELETE | 자식 없음 |
| 세션 무효화(재설정 확정) | `DELETE FROM SPRING_SESSION WHERE PRINCIPAL_NAME = :userId` | 속성 CASCADE |
| 재설정 토큰 정리 | `DELETE … WHERE expires_at < :cutoff` | 자식 없음 |
