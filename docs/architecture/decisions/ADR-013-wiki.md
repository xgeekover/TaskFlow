# ADR-013: 위키 — 워크스페이스 페이지 트리, 검증한 TipTap JSON 본문, attachment 를 거치는 파일

| 항목 | 내용 |
|---|---|
| 날짜 | 2026-11-24 |
| 근거 결정 | D-123(범위·모델·역할·휴지통·V10), D-124(본문 형식·보안·1 MiB 스트리밍 판독), D-125(위키 파일 — attachment 소유), D-126(프런트 의존성), D-127(계약 15·오류 코드 둘). 따르는 기존 결정: D-008(명명)·D-009(낙관적 잠금)·D-010(404/403)·D-012a(CSRF 헤더 전용)·D-013(워크스페이스 역할)·D-019(같은 범위 복합 FK)·D-025·D-050(파일 규칙)·D-027(감사 로그)·D-028(계약 드리프트)·D-029(모듈·계층)·D-067(자체 끌기)·D-078(커밋 뒤 파일 삭제)·D-099(전역 JSON 입력 상한)·D-105(고아 파일 정리)·D-114(업로드 경로 밖 multipart 415)·D-121(두 색 스킴) |
| 관련 | ADR-001 §3.3(허용 목록 — 카드 W3), ADR-002(계층 규칙), ADR-008(파일 저장 — 카드 W7 이 노트), ADR-011 §3.4(잠금 순서), `architecture-overview.md` §3.1~§3.3·§7.3, 요구사항 FR-349~366·NFR-224~233·AC-352~377(§9 대응표), 구현 계획 §5H |
| 갱신 | 2026-11-24 카드 W1(팩토리 task `T-20261124-101738-7c1e`) — 최초 작성. 코드·계약·마이그레이션은 아직 없다 · 2026-11-24 카드 W3(`T-20261124-131058-f104`) — §3.2 에 더한 FK 자식 인덱스와 본문 JSON CHECK 의 깊이 실측, §3.3 영구 삭제 순서를 INV-48 실측 순서로 · 2026-11-24 카드 W5(`T-20261124-155503-c3da`) — §3.3 영구 삭제 순서(다른 묶음 뿌리 옮기기를 잎부터 지우기 **앞**으로 — W3 C2-1)·보내기/복원의 version, 잠금 경합 실측(W4 리뷰 R1) |

## 1. 상태

**Accepted(사용자 결정 2026-11-24)** — 워크스페이스마다 위키 하나(TEAM·PERSONAL), 권장 기본값(구성원은 읽고 편집 · 휴지통과 복원 · 영구 삭제는 ADMIN 이상 · 휴지통 보내기는 만든 사람 또는 ADMIN 이상 · 명시적 저장 · 개정 이력은 나중 · 깊이 10·페이지 2,000), 본문 = 검증한 TipTap JSON, TipTap·`@tiptap/markdown` + `marked`(라이선스 MIT — W10·W13 이 `npm view` 로 확인, D-002).
**Accepted(계획 채택 — Queen, umbrella `T-20261124-085218-793a`)** — 모듈 배치(§3.1), 저장 구조(§3.2), 트리 잠금(§3.3), 본문 판독 방식(§3.6), 파일 배치(§3.8), 계약(§3.9).
**구현 전** — 카드 W2~W14(구현 계획 §5H)가 차례로 들여온다. 구현한 카드가 §8 의 항목을 체크한다.
**W10 확인** — TipTap 3.35.1 패키지 이름·버전·MIT·React 19.3 peer·위키 청크 크기(D-002·current-status), 확장·옵션 이름 StarterKit·TableKit·Image·Link·`protocols`·`isAllowedUri`(§3.5 "W10 확인"). **W11 확인** — prosemirror-view 1.44.0 의 `transformPastedHTML`·`handlePaste`, prosemirror-tables 1.8.5 의 `handlePaste` 가 병합 셀이 있는 기존 표에 계획대로 붙여넣는다(§3.10 "W11 확인"). **W13 확인** — `@tiptap/markdown` 3.35.1·`marked` 17.0.6 의 이름·버전·MIT·peer(D-002), `MarkdownManager` 의 `parse`·`serialize`, 3.35.1 확장들의 Markdown 규칙과 표·병합 셀 동작(§3.10 "W13 구현이 정한 것"). **미검증** — ~~Markdown 패키지의 이름·버전·라이선스·peer(W13), W13 의 확장·옵션 이름~~, ~~§3.5 허용 목록 표의 PROVISIONAL~~(W10 이 TipTap 3.35.1 로 확정 — §3.5), ~~`@tiptap/markdown` 의 표·병합 셀 동작~~(W13 이 시험으로 확인 — 병합은 직렬화가 무시해 열이 어긋나므로 평탄화가 먼저 나눈다, §3.10), 실제 Excel(Windows·macOS)·Google Sheets·LibreOffice 클립보드(W14 의 사람 수동 확인).
**D-136 개정(2026-12-12 — 카드 FU-01, 사용자 결정)** — 붙여넣기가 새 표를 만들면 첫 행이 머리 행이다(§3.10 "새 표의 머리 행"). 표 단추의 접근 이름에 든 글자·숫자는 설계대로다(WCAG 2.5.3 — 코드 변경 없음).

## 2. 문맥과 문제

- v1.0.0(D-120) 뒤 사용자가 Confluence 같은 위키를 요청했다(2026-11-24): 워크스페이스 구성원이 함께 쓰는 페이지 트리, 서식 편집, Markdown 입력과 원문 보기, Excel 표 붙여넣기, 파일 끌어 놓기.
- 사용자가 쓴 서식 문서를 앱 오리진에서 보여 준다 → 본문 형식·링크·렌더링 어디에 틈이 있어도 **앱 오리진의 저장형 XSS** 다. ADR-008 §2 의 위험(사용자 파일)이 본문 전체로 넓어진다.
- 서식 문서는 크다. 전역 JSON 입력 상한(`shared.presentation.web.JsonInputConfiguration` — 문서 2 MiB·문자열 64 Ki·깊이 32·토큰 20,000)은 힙 보호를 위해 있고(D-099) 표·중첩 목록이 많은 문서는 그것을 넘는다.
- 파일 파이프라인(ADR-008)은 Task·댓글 첨부에 묶여 있고, 고아 파일 정리(P8-T22 — D-105)의 활성 키 출처 `ActiveStorageKeys` 는 `JdbcAttachmentRepository` 가 구현하며 `attachments` 만 본다.
- 트리 구조 변경(이동·휴지통·복원)이 동시에 일어나면 순환·깊이 초과·순서 충돌이 생길 수 있다.
- 커밋된 마이그레이션은 고칠 수 없다(CLAUDE.md §6). 지금 마지막은 V9 이고, 같은 시기에 WBS 가 별도 umbrella(`T-20261124-085218-6bcc`)로 계획되고 있다.

## 3. 선택한 결정

### 3.1 모듈 배치 [D-123 — 허용 목록 반영은 카드 W3]

- 새 백엔드 모듈 `com.taskflow.wiki`(`domain`·`application`·`infrastructure`·`presentation.rest`). 허용 목록 한 줄: **wiki → attachment, workspace, identity, shared**. W3 가 `ArchitectureRulesTest` 의 `MODULES`(AR-01)·`ALLOWED`(AR-07), ADR-001 §3.3 표, ADR-002 의 허용 목록 코드 블록, `architecture-overview.md` §3.2 에 글자 그대로 같은 줄을 넣는다(overview §3.2 — 함께 바꾸는 규칙). 그 전까지 overview 의 wiki 행·간선은 "[계획 — 카드 W3]" 표시이고 간선 42개 대조에서 빠진다(overview 표기 줄).
- `wiki.domain` 은 순수 규칙만: 트리 검증(순환·깊이), 제목 정규화, 링크·이미지 URL 규칙, 문서 허용 목록 표, 노드·표 개수. Jackson 은 domain 에 들어가지 않는다(AR-02).
- 권한: `WorkspaceAccessService.requireMember / requireRole`(비구성원 404, 역할 부족 403 — D-010). 위키는 프로젝트에 속하지 않으므로 `ProjectAccessService` 를 쓰지 않는다.
- attachment 는 새 모듈 의존을 얻지 않는다(§3.8 — wiki → attachment 한 방향).
- 프런트: `features/wiki`(`api.ts` — 생성 타입 위의 openapi-fetch·TanStack Query, `tree/`·`editor/`·`paste/`·`files/`·`markdown/`)와 `pages/wiki`. `MainNavigation` 에 `wiki` 항목(프로젝트 항목처럼 현재 워크스페이스를 따른다), `routes.tsx` 에 지연 로딩 경로 셋 — `/workspaces/:workspaceId/wiki`(트리 + 첫 루트 페이지 또는 빈 상태)·`/workspaces/:workspaceId/wiki/:pageId`·`/workspaces/:workspaceId/wiki/trash`.

### 3.2 저장 구조 — 마이그레이션 V10 [D-123·D-125 — 카드 W3]

| 테이블 | 쓰기 소유 | 컬럼·제약(정본은 W3 이 갱신하는 스키마 명세) |
|---|---|---|
| `wiki_pages` | wiki | `id` · `workspace_id`(FK workspaces) · `parent_id`(복합 FK `(workspace_id, parent_id) → wiki_pages(workspace_id, id)`) · `position` INT ≥ 0 · `title` VARCHAR(200)(공백만 거부 CHECK) · `content` MEDIUMTEXT(CHECK `JSON_VALID`, CHECK `OCTET_LENGTH ≤ 1,048,576`) · `content_schema` SMALLINT = 1 · `created_by`/`created_at` · `updated_by`/`updated_at` · `version` · `deleted_at`·`deleted_by`·`trash_root_id`(복합 자기 FK — 셋이 함께 NULL 이거나 함께 값) · UNIQUE `(workspace_id, id)` · CHECK `parent_id <> id` · KEY `(workspace_id, deleted_at, parent_id, position)` · KEY `(workspace_id, trash_root_id)` |
| `wiki_files` | **attachment** | V8 `attachments` 와 같은 모양: `id` · `workspace_id` · `page_id` · `uploaded_by` · `file_name` · `storage_key`(UNIQUE) · `content_type` · `size_bytes` > 0 · `sha256` · `deleted_at`/`deleted_by` · `created_at`, 같은 CHECK · 복합 FK `(workspace_id, page_id) → wiki_pages(workspace_id, id)` |

- FK 는 RESTRICT(D-008). 이름은 D-008, 문자셋·콜레이션은 D-035(정확 일치 문자열 — 저장 키·`content_type` — 은 `utf8mb4_nopad_bin`). 같은 워크스페이스 무결성은 앱 판정과 복합 FK 둘 다로(D-019 방식).
- **위 두 KEY 에 더한 인덱스(카드 W3)**: `wiki_pages` 에 FK 자식 인덱스 `ix_wiki_pages__workspace_id_parent_id (workspace_id, parent_id)` 가 하나 더 있다 — 부모 복합 FK 는 `(workspace_id, parent_id)` 가 맨 앞 컬럼인 인덱스가 필요하고(위 KEY 는 사이에 `deleted_at` 이 있다), `SchemaSnapshotTest` 가 InnoDB 의 자동 FK 인덱스를 금지한다. 사용자 FK 의 자식 인덱스(`created_by`·`updated_by`·`deleted_by`)도 같은 이유로 있다. 두 테이블의 전체 인덱스 목록은 스키마 명세 §2.35·§2.36 이 정본이다.
- **본문 JSON CHECK 의 깊이(카드 W3 실측, MariaDB 12.3.3)**: `JSON_VALID` CHECK 는 노드 깊이 32(§3.5 — 저장되는 `doc` 의 JSON 66단계) 문서를 1,048,576 바이트 상한 크기에서도 받는다(INV-46 이 고정). 같은 서버에서 `JSON_VALID` 함수는 100,000단계로 중첩한 배열·객체도 유효로 봤다(일회 탐침 — 고정하지 않는다). DB 쪽 중첩 상한이 문서 한도보다 먼저 걸리지 않는다.
- 두 테이블을 V10 하나에 처음부터 다 넣는다 — 커밋된 V10 은 고칠 수 없어 빠진 컬럼은 V12 가 된다. 그래서 W3 는 "처음에 맞게"가 완료 조건이다.
- **번호 — 위키 V10, WBS V11**: V10 은 모든 DB(main·내부망 배포)에 V11 보다 먼저 적용돼야 한다. Flyway 는 기본 설정에서 이미 적용된 번호보다 낮은 대기 마이그레이션을 거부하므로, V11 이 먼저 닿은 DB 는 V10 을 받지 못한다. Queen 이 V10 을 V11 보다 먼저 main 에 합치거나 커밋 전에 번호를 바꾼다. W3 는 Queen 이 순서를 확인하기 전에 V10 을 커밋하지 않는다.
- 가정: 워크스페이스는 지워지지 않고(삭제 오퍼레이션 없음 — FR-002) 사용자도 실제로 지워지지 않는다 → `workspaces`·`users` 로의 RESTRICT FK 가 수명 주기를 막지 않는다.

### 3.3 트리·순서·잠금 [D-123 — 카드 W4·W5]

- **순서**: 형제마다 빽빽한 `position` 0..n−1. 생성(`afterPageId` 뒤 — 기본 맨 뒤)과 이동 때 해당 형제들을 다시 매긴다. 2,000 페이지 상한과 워크스페이스 단위 잠금 덕에 다시 매기기가 싸고 결정적이다.
- **구조 변경**(생성·이동·휴지통·복원·영구 삭제): `WorkspaceAccessService.lockForUpdate(workspaceId)` → 관련 페이지 행 `FOR UPDATE` → 다시 판정(순환·깊이·2,000·살아 있는 부모·`afterPageId`) → 쓰기. 워크스페이스 행이 먼저인 것은 ADR-011 §3.4 의 잠금 순서이고, 팀 200 상한이 이미 같은 방식이다. 그래서 "A 를 B 의 자손 아래로"와 "B 를 A 의 자손 아래로"가 동시에 와도 하나만 성공하고 트리는 비순환이다(AC-358).
- **편집**: 제목·본문은 `UPDATE … WHERE id = ? AND version = ?` → 0행이면 409 `VERSION_CONFLICT`(D-009). 이동은 페이지의 `version` 을 바꾸지 않는다.
- **이동 판정**: 자기 아래·자손 아래 → 422 `WIKI_MOVE_INVALID` · 결과 깊이 > 10(루트 = 1) → 422 `LIMIT_EXCEEDED` · 부모가 같은 워크스페이스의 살아 있는 페이지가 아님 → 404 · `afterPageId` 가 대상 부모의 살아 있는 자식이 아님 → 409 `VERSION_CONFLICT`(화면이 트리를 다시 받는다).
- **목록**: `GET /workspaces/{workspaceId}/wiki/pages` 는 살아 있는 페이지 전부를 본문 없이 평평하게, 부모·`position` 순으로 SQL 한 문장(2,000 페이지에서도 N+1 없음 — NFR-227).
- **휴지통**: 페이지와 그 살아 있는 자손 전부가 한 묶음(`deleted_at`·`deleted_by`·`trash_root_id` = 묶음의 뿌리). 휴지통의 페이지·파일은 GET 404, 트리에서 빠진다. 휴지통 목록은 묶음 뿌리만(제목·`deletedAt`·`deletedBy`·`pageCount`). 복원은 원래 부모가 살아 있고 깊이가 맞으면 그 아래, 아니면 루트의 맨 뒤. **영구 삭제 순서**(한 트랜잭션 — 카드 W3 가 실측해 INV-48 로 고정, 모든 FK 가 RESTRICT 라 순서를 어기면 1451; 카드 W5 `WikiTrashService.purge` 가 이 순서 그대로): ① 묶음 페이지들의 **파일 행**(`wiki_files` → 페이지 FK — W7 이 채울 `WikiPurgeFileCleanup` 자리) → ② 부모가 이 묶음 안의 페이지인 **다른 휴지통 묶음**의 뿌리를 `parent_id = NULL`(루트)로 옮긴다 — **페이지를 지우기 전에**(W3 C2-1: 잎부터 지우는 ③ 이 그 부모를 먼저 지우면 1451) → ③ 묶음의 뿌리 아래 페이지를 **잎부터**(가장 깊은 층부터 한 층씩, 뿌리는 남긴다) → ④ 묶음 뿌리의 휴지통 세 컬럼(`deleted_at`·`deleted_by`·`trash_root_id`)을 **한 UPDATE** 로 비운 뒤 뿌리를 DELETE(뿌리의 `trash_root_id` = 자기 id 인 자기 FK 도 InnoDB 가 참조로 센다 — 세 컬럼을 함께 비워 CHECK 를 지킨다) → ⑤ **커밋 뒤** 저장된 파일을 지운다(D-078 — W7). 휴지통 엔드포인트에 살아 있는 페이지 ID·묶음 안의 뿌리가 아닌 페이지 ID 를 주면 404. 휴지통으로 보내기·복원은 어느 페이지의 `version`·`updatedAt`·`updatedBy` 도 바꾸지 않는다(이동과 같다 — README §17.5).
- **잠금 경합**: 구조 변경이 워크스페이스 행을 잠그는 동안 같은 워크스페이스의 구성원·팀 작업과 잠깐 직렬화된다 — 트랜잭션이 짧아 받아들인다(계획의 위험 LOW). 살아 있는 페이지 행 전부를 `FOR UPDATE` 하므로 그동안 같은 워크스페이스의 제목·본문 쓰기(페이지 행 UPDATE)도 기다린다.
  - **실측**(카드 W5 — W4 리뷰 R1, `performance/WikiTreeLockContentionPerformanceTest`, `./gradlew perfTest --tests …` 1회, 2026-11-24 16:22 KST, Apple M4 · 16 GiB · Testcontainers MariaDB 12.3.3, load 1분 1.74, 실제 HTTP 순차, 워밍업 5 + 측정 45, 최근접 순위 백분위 — 기록이지 게이트가 아니다): 페이지 1,950 → 2,000 에서 **생성** p50 7.3 · p95 10.7 · 최대 14.4 ms, 2,000 에서 **이동**(잎 하나를 두 부모 사이 왕복) p50 6.7 · p95 9.7 · 최대 12.7 ms, 2,000 → 1,950 **휴지통**(잎 하나씩) p50 6.5 · p95 7.9 · 최대 9.5 ms, 같은 워크스페이스의 **이름 바꾸기 혼자** p50 3.6 · p95 4.8 · 최대 5.8 ms.
  - **동시 이름 바꾸기의 기다림**: 이동을 보내고 0~10 ms 뒤(1 ms 간격 × 4회 = 44회) 다른 사용자가 다른 잎 이름을 바꾸면 이름 바꾸기 p50 3.6 · p95 6.9 · 최대 7.7 ms — 혼자 p50 을 뺀 기다림 추정 p95 3.4 · 최대 4.1 ms. 서버의 행 잠금 대기(`Innodb_row_lock_waits`)는 44회 중 9회(이동을 보낸 뒤 1~3 ms 에 보낸 회차)에 일어났고 `Innodb_row_lock_time` 합 8 ms · 회차 최대 3 ms(ms 정수). 2,000 페이지에서도 구조 변경 트랜잭션의 잠금은 몇 ms 라 받아들인다. 수치는 이 장비·이 부하의 기록이다.
  - **재측정**(카드 W14 — `./gradlew perfTest` 전체 1회, 2026-12-05 19:38~19:50 KST, 같은 기기, load 1분 4~6 — 다른 작업과 겹쳐 W5 때보다 높다, 기록이지 게이트가 아니다): 생성 p50 5.6 · p95 7.1 · 최대 7.9 ms, 이동 p50 6.1 · p95 8.4 · 최대 12.5 ms(살아 있는 2,000). 동시 이름 바꾸기 — 혼자 p50 2.5 ms, 이동 중 44회 p50 3.2 · p95 7.5 · 최대 8.1 ms → 기다림 추정 p95 5.0 · 최대 5.6 ms, 행 잠금 대기 14/44회 · `Innodb_row_lock_time` 합 18 ms. W5 의 결론(구조 잠금의 기다림은 한 자리 ms) 그대로.
  - **공유 할당량 합에 위키 파일(W7 R2 → W14)**: `JdbcAttachmentRepository#sumActiveSizeByWorkspace` 는 W7 부터 `wiki_files` 합을 더하고 워크스페이스 FOR UPDATE 잠금 아래서 돈다(업로드마다). `AttachmentWorkspaceUsagePerformanceTest#sumWithWikiFilesAtOneHundredFiftyThousandRows` — 대상 워크스페이스 위키 파일 150,000행(삭제 30,000)·첨부 1,000행, 잡음 워크스페이스 위키 파일 20,000행: 중앙값 19.2 · p95 20.6 · 최대 25.3 ms(전체 실행) / 16.6 · 17.6 · 24.4 ms(그 클래스만 다시). 계획은 `wiki_files` **전체 훑기**(`type=ALL`, 170,000행 읽고 70.6 % 통과) — 대상이 행의 88 % 를 가진 분포라 옵티마이저가 (workspace_id, page_id, created_at) 인덱스보다 싸다고 본 것. 비교: 첨부만 50,000행은 22.7 ms, 5,000행은 2.1 ms. 판정: 업로드 한 번(최대 20 MB 전송)에 비하면 작지만 잠금을 쥔 동안의 시간이고 행 수에 비례한다 — 한 워크스페이스의 위키 파일이 수십만 행으로 늘 기미가 보이면 **다음 마이그레이션에서 덮는 인덱스 `(workspace_id, deleted_at, size_bytes)`**(첨부 쪽은 P8-T02 의 사용량 표 후보와 함께)를 검토한다. 지금은 마이그레이션을 더하지 않는다(페이지당 100·워크스페이스 2,000 페이지 상한이라 이론상 최대 200,000 행 — 이 측정의 범위).

### 3.4 역할 [D-123 — 카드 W4·W5·W7]

| 동작 | MEMBER | ADMIN·OWNER | 비고 |
|---|---|---|---|
| 트리·페이지·파일·휴지통 목록 읽기 | ✓ | ✓ | |
| 생성·이름 바꾸기·이동·본문 편집·업로드 | ✓ | ✓ | |
| 휴지통 보내기 | 그 페이지를 만든 사람만 | ✓ | 자손 전체에 미친다 — 복원할 수 있으므로 |
| 복원 | 그 묶음을 휴지통에 보낸 사람만 | ✓ | |
| 영구 삭제 | ✗ 403 | ✓ | 되돌릴 수 없다 |
| 파일 삭제 | 올린 사람만 | ✓ | 확인 문구가 "본문의 링크가 끊긴다"고 알린다 |

비구성원은 **모든** 위키 엔드포인트에서 404 `RESOURCE_NOT_FOUND`(무작위 ID 와 같은 본문 — D-010), 구성원인데 역할이 모자라면 403 `ACCESS_DENIED`. 감사 로그(D-027 방식, `AuditLogService`): `WIKI_PAGE_TRASHED`·`WIKI_PAGE_RESTORED`·`WIKI_PAGE_PURGED`·`WIKI_FILE_DELETED` — workspaceId·행위자·페이지/파일 ID, 제목·본문은 넣지 않는다. `audit_logs.event_type` 은 형식 CHECK(`ck_audit_logs__event_type_format`, V1)뿐이라 마이그레이션이 필요 없다.

### 3.5 본문 형식과 허용 목록 [D-124 — 카드 W6(서버)·W10(클라이언트)]

- 저장 = ProseMirror/TipTap 문서 JSON 의 **정규형**. 서버가 검증한 것만 `wiki_pages.content` 에 들어간다. `content_schema` = 1 은 나중에 노드가 바뀔 때의 이전 표지다.
- 편집기 범위(FR-357): 문단, 제목 1~6, 굵게·기울임·밑줄·취소선·인라인 코드, 코드 블록(일반 텍스트), 인용, 글머리·번호 목록(중첩), 가로줄, 줄바꿈, 링크, 표(머리 행, 셀 병합·나누기), 위키 파일 이미지.
- 허용 목록 규칙(어기면 400 `VALIDATION_FAILED`, 필드 경로 `doc…`): 아래 표의 유형·부모·내용·속성만 · 마크는 `text` 에만 · 알 수 없는 노드·마크·속성·키 거부 · 빈 `text` 거부 · 표 안의 표 거부 · 중복 키 거부. 노드 객체의 키는 `type`·`attrs`·`content`·`marks`(`text` 만)·`text`(`text` 만), 마크 객체의 키는 `type`·`attrs` 뿐이다. 속성이 없는 유형에 빈 `attrs` 객체가 오면 받을지는 W10 이 본 출력으로 정한다.

**허용 목록 표 — 확정(카드 W10, TipTap 3.35.1).** W6 이 이 표대로 서버 허용 목록을 만들었고, W10 이 TipTap 을 고정한 클라이언트 스키마의 노드·마크·속성 키 집합이 이 표와 같고(순서 포함) 실제 `getJSON()` 으로 만든 공유 픽스처를 서버 검증기가 거부 없이 같은 정규형으로 왕복함을 확인했다(아래 "어긋남 검사"). 서버 쪽 변경은 없다 — TipTap 이 표와 다른 곳은 아래 "W10 확인" 의 클라이언트 정규화로 맞췄다. 표에 남은 "예상" 표시는 W10 이 확인한 값이다. **블록 용기** = `doc`·`blockquote`·`listItem`·`tableCell`·`tableHeader`.

| 노드 `type` | 그룹 | 내용(허용 자식) | 허용 부모 | 속성(형식 · 범위 · null) |
|---|---|---|---|---|
| `doc` | 뿌리 | 블록 1개 이상 | 없음(최상위만) | 없음 |
| `paragraph` | 블록 | 인라인 0개 이상 | 블록 용기 | 없음 |
| `heading` | 블록 | 인라인 0개 이상 | 블록 용기 | `level` 정수 1~6, 필수 |
| `blockquote` | 블록 | 블록 1개 이상 | 블록 용기 | 없음 |
| `bulletList` | 블록 | `listItem` 1개 이상 | 블록 용기 | 없음 |
| `orderedList` | 블록 | `listItem` 1개 이상 | 블록 용기 | `start` 정수 0 이상 Java `int` 범위(예상 기본 1) · `type` 문자열 또는 null(예상 — 값 목록은 W10 확인) |
| `listItem` | — | 첫 자식 `paragraph`, 그 뒤 블록 0개 이상 | `bulletList`·`orderedList` | 없음 |
| `codeBlock` | 블록 | `text` 0개 이상, 마크 없음 | 블록 용기 | `language` 문자열 `[a-z0-9+#-]{0,32}` 또는 null |
| `horizontalRule` | 블록 | 없음(잎) | 블록 용기 | 없음 |
| `table` | 블록 | `tableRow` 1개 이상 | `doc`·`blockquote`·`listItem` — 셀 안은 안 된다 | 없음 |
| `tableRow` | — | `tableCell`·`tableHeader` 1개 이상(W10 확인 — TipTap 의 `(tableCell \| tableHeader)*` 에서 빈 행은 나오지 않는다) | `table` | 없음 |
| `tableCell`·`tableHeader` | — | `table` 을 뺀 블록 1개 이상 | `tableRow` | `colspan` 정수 1~50, 필수 · `rowspan` 정수 1~500, 필수 · `colwidth` null 만(열 크기 조절을 끄므로 — 켜려면 이 표를 바꾸는 결정이 먼저) |
| `image` | 블록(W10 — TipTap Image `inline: false`). 서버는 인라인도 받는다(좁히지 않음 — W6 리뷰 R1) | 없음(잎) | 그룹에 맞는 부모 | `src` 문자열, 필수 — §3.7 · `alt` 문자열 ≤ 500, 빈 문자열 또는 null(스키마는 셋 다 받는다. 화면에서는 필수 — 업로드 때 클라이언트가 파일 이름으로 채운다, R18) · `title` 문자열 ≤ 500 또는 null · `width`·`height` null 만(크기 조절 없음 — W10 확인) |
| `hardBreak` | 인라인 | 없음(잎) | `paragraph`·`heading` | 없음 |
| `text` | 인라인 | 문자열 `text` 1자 이상 | `paragraph`·`heading`·`codeBlock` | 없음 — `marks` 는 아래 표(`codeBlock` 안에서는 없음) |

| 마크 `type` | 속성(형식 · 범위 · null) | 규칙 |
|---|---|---|
| `bold`·`italic`·`underline`·`strike` | 없음 | `text` 에만, 한 `text` 에 같은 마크는 한 번 |
| `code` | 없음 | 다른 마크와 함께 쓰지 않는다(W10 확인 — TipTap Code 의 `excludes: "_"`) |
| `link` | `href` 문자열, 필수 — §3.7 · `target` null 또는 `"_blank"` · `rel` null 또는 정확히 `"noopener noreferrer nofollow"` · `class` null 만(W10 확인 — 클라이언트는 늘 `_blank`·그 `rel`·null) | 다른 값은 거부 |

- **W6 구현이 정한 것**(표가 비워 둔 자리 — W10 이 TipTap 출력으로 확인·조정): 노드·마크 객체의 **첫 키는 `type`**(스트리밍으로 자식을 부모 유형에 비추어 보려면 유형이 먼저다 — ProseMirror·TipTap `toJSON()` 은 늘 그렇다, 나머지 키는 순서 무관) · 속성이 없는 유형의 `attrs` 는 빈 객체여도 거부 · `image` 는 그룹이 정해질 때까지 블록 용기와 `paragraph`·`heading` 둘 다 받는다 · `orderedList.type` 은 null 또는 HTML `<ol type>` 의 `1`·`a`·`A`·`i`·`I`, `start` 는 생략 가능하지만 null 은 아니다 · 선택 속성이 빠지면 채우지 않는다. 정규형 = 공백 없음, 노드 키 `type`·`attrs`·`content`·`marks`·`text` 순, `attrs` 안은 이 표의 순서(받은 키만), 빈 `content`·`marks` 배열은 쓰지 않음, 마크 순서는 받은 그대로. 표의 열 수는 병합을 반영한 격자 폭이다(위 행의 `rowspan` 이 차지한 칸을 건너뛴다). alt·title·href·src 의 길이는 코드 포인트(R16), 짝 없는 서로게이트는 400.
- **W10 확인(TipTap 3.35.1 의 실제 `getJSON()` — `apps/web/tests/features/wiki/editor/schema-drift.test.ts`)**: W6 이 정한 것 다섯 가지가 모두 맞다 — 노드·마크의 첫 키는 `type`, 키 순서는 `type`·`attrs`·`content`·`marks`·`text`(ProseMirror `toJSON`), 속성이 없는 유형에는 `attrs` 를 쓰지 않고 빈 `content`·`marks` 도 쓰지 않는다, `orderedList` 는 `start` 를 늘 쓰고(기본 1, null 없음) `type` 은 null 또는 `1 a A i I`, 이미지는 클라이언트에서 블록이다. 빈 편집기의 `getJSON()` 은 정규 빈 문서 `{"type":"doc","content":[{"type":"paragraph"}]}` 다(W2 R1). TipTap 이 표와 다른 곳은 **클라이언트 스키마**(`features/wiki/editor/wiki-schema.ts`)가 맞춘다 — 서버·허용 목록은 그대로:
  - Link 마크에는 다섯째 속성 `title`(기본 null)이, `tableCell`·`tableHeader` 에는 `align` 이 있다 → 클라이언트 스키마에서 뺐다(표에 없는 키라 서버가 거부한다). 그래서 붙여넣은 `<a title>`·`<td align>` 의 값은 남지 않는다.
  - TipTap 의 기본 속성 해석은 같은 이름의 HTML 속성을 읽고 숫자처럼 보이는 문자열을 숫자로 바꾼다(`fromString` — `<img alt="123">` 이 숫자 123). 그래서 **모든 속성에 명시적 `parseHTML`** 을 두었다: 링크 `target`·`rel`·`class` 는 HTML 에서 읽지 않고 `_blank`·`noopener noreferrer nofollow`·null 로 고정, `language` 는 `language-` 클래스를 소문자로(범위 밖이면 null — `language-JSON` → `json`, `language-c_cpp` → null), `alt`·`title` 은 문자열로 500 코드 포인트에서 자르고(짝 없는 서로게이트는 U+FFFD — R16), `colwidth`·`width`·`height` 는 늘 null(`<td colwidth>`·`<col width>`·`<img width>` — R15), `colspan` 1~50·`rowspan` 1~500·`start` 0 이상으로 자르고(`<ol start="-1">` → 0) `type` 은 값 목록 밖이면 null.
  - 이미지 `src` 가 §3.7 을 지나지 않는 `<img>`(외부·`/download`·`data:`)와 href 가 §3.7 을 지나지 않는 링크는 해석에서 버린다(TipTap Link 의 `isAllowedUri` = `url-policy.ts`).
  - 셀 안 표: 셀 내용 식이 `table` 을 빼고, 셀 안의 인용·목록 속에 표가 들어가게 하는 변경은 거래 필터가 거부한다.
  - 속성 범위가 아닌 **문서 한도**(표 격자 50 열 등 — FR-355)는 정규화 대상이 아니다. 붙여넣기에서 넘는 표는 W11 의 한도 검사가 막는다.
- **문서 한도**(FR-355): 노드 깊이 ≤ 32 — `doc` = 1 부터 `text` 까지 센다 · 문서당 노드 ≤ 100,000 · 표 하나 ≤ 500 행·≤ 50 열·≤ 10,000 셀 · href·src ≤ 2,048 자 · 요청 본문 ≤ 1 MiB 이고 저장되는 정규형 `doc` ≤ 1,048,576 UTF-8 바이트(§3.6).
- **JSON 중첩 상한 = 67** — 노드 깊이 32 에서 끌어낸다: 감싼 요청 객체 `{version, doc}` 1단계, 노드 한 단계마다 노드 객체와 그 `content` 배열 2단계(깊이 *d* 의 노드 객체는 JSON 2*d* 단계 — 깊이 32 면 64), 가장 깊은 `text` 아래의 `marks` 배열·마크 객체·마크 `attrs` 객체 3단계 → 64 + 3. 노드 `attrs` 객체(65)는 그 안이다. 위키 전용 `StreamReadConstraints` 의 중첩 상한을 이 값으로 두되, Jackson 이 뿌리를 세는 방식에 맞추는 것은 W6 이 하고 경계(노드 깊이 32 통과 · 33 은 400)를 시험한다. 노드 깊이 판정은 검증기가 따로 세고, JSON 상한은 그것을 넘는 입력을 파서 단계에서 끊는 바깥 울타리다. 문자열 하나의 상한은 본문 상한(1 MiB)으로 충분하다 — 값 하나가 본문보다 길 수 없다(전역 64 Ki 문자열 상한은 쓰지 않는다).
- **클라이언트 정규화(W10·W11·W13)**: 서버 허용 목록은 엄격한 그대로 둔다(D-124 — 범위 밖 값은 400, 서버가 고쳐 받아 주지 않는다). 그 대신 클라이언트 스키마가 붙여넣은 HTML·Markdown 을 해석할 때 **모든 속성을 이 표의 범위로 맞춘다**: 링크의 `rel`·`target`·`class` 는 확장이 고정하고 HTML 에서 읽지 않는다 · `codeBlock` 의 `language` 는 소문자로 바꾸고 `[a-z0-9+#-]{0,32}` 에 맞지 않으면 null · `image` 의 `alt`·`title` 은 500 자에서 자른다. TipTap 의 기본 속성 해석은 같은 이름의 HTML 속성을 읽으므로(계획의 이해 — 미검증, W10 확인) 이 정규화가 없으면 `<a rel="nofollow" target="_self">` 가 든 웹 페이지나 `JSON`·`c_cpp` 로 표시한 Markdown 펜스를 붙여넣은 보통 문서를 저장할 수 없다.
- **어긋남 검사(W10)**: 고정한 클라이언트 스키마의 모든 노드·마크를 한 번씩(속성이 있으면 기본값과 경계값으로) 담은 문서를 `getJSON()` 으로 직렬화해 공유 픽스처로 둔다(위치는 W10 이 정한다). 프런트 테스트는 그 스키마의 노드·마크·속성 키 집합이 이 표와 같은지 확인하고, 백엔드 테스트는 같은 픽스처를 서버 검증기에 넣어 거부 없이 정규형으로 왕복하는지 확인한다. 키 집합만이 아니라 **값의 범위**도 본다 — W10 은 `rel`·`target`·`class` 가 든 링크 HTML, 대문자·범위 밖 `language` 의 코드 블록 HTML, 500 자를 넘는 `alt`·`title` 을 스키마로 해석한 문서를 픽스처에 더하고, W11 은 붙여넣기 픽스처(Excel, 그리고 `rel`·`target`·`class` 가 든 웹 페이지 링크 하나)에서, W13 은 Markdown 펜스(`JSON`·`c_cpp` 포함)에서 만든 문서를 더한다. 모두 서버 검증기의 벡터를 거부 없이 지나야 한다(AC-371·AC-372·AC-374). 어긋나면 W10 은 멈추고 보고한다(AC-371).

### 3.6 본문 판독 — 상한 있는 스트리밍 [D-124 — 카드 W6]

- `PUT /wiki/pages/{pageId}/content` 만 전역 MVC JSON 변환기를 거치지 않는다. 전역 상한(`JsonInputConfiguration` 의 `MAX_DOCUMENT_BYTES` 2 MiB·`MAX_STRING_CHARS` 64 Ki·`MAX_NESTING_DEPTH` 32·`MAX_TOKENS` 20,000)을 서식 문서가 넘는다 — 계획의 예: 1,000 셀 표, 6 단계 목록. 전역 상한을 올리면 P8-T09·P8-T21 의 힙 보호(D-099)가 풀리고, 본문을 JSON 문자열 필드 하나로 보내도 64 Ki 문자열 상한에 걸린다.
- 처리 단계(CSRF·인증은 필터가 먼저):
  1. Content-Type 이 JSON 이 아니면 415 `UNSUPPORTED_MEDIA_TYPE`.
  2. **원본 요청 본문 전체**(`{version, doc}`)를 상한 있는 스트림으로 읽는다 — 최대 1 MiB + 1 바이트, 넘으면 413 `PAYLOAD_TOO_LARGE`(그 이상 읽지 않는다).
  3. 위키 전용 Jackson `JsonFactory`(스트리밍 파서, `STRICT_DUPLICATE_DETECTION`, 위키 전용 `StreamReadConstraints` — 중첩 상한 67·문자열 상한은 §3.5)로 토큰마다 허용 목록(§3.5)·href/src 규칙(§3.7)·개수를 확인하며 **정규형 `doc` 버퍼**로 옮긴다 — 위반은 400 `VALIDATION_FAILED`(`doc` 안의 중복 키 포함). 해석할 수 없는 JSON 과 **봉투 `{version, doc}` 의 중복 키·파서 제약 위반(중첩 67 초과 등 `StreamReadConstraints`)은 400 `MALFORMED_REQUEST`** 다(W6 리뷰 R5 — 카드 W7 에서 문서화, 동작은 W6 그대로). 전체 트리를 만들지 않아 요청당 메모리는 문서 크기에 비례한다. 버퍼가 끝나면 정규형 `doc` 의 길이를 다시 재 1,048,576 바이트를 넘으면 413 — 정규형은 원본과 길이가 다를 수 있고, 저장 CHECK(`OCTET_LENGTH ≤ 1,048,576`)는 마지막 방어선일 뿐이다(그 위반이 500 으로 새지 않게).
  4. 페이지 접근(비구성원·휴지통 404)과 역할(구성원이면 된다 — §3.4).
  5. 저장된 행의 `version` 과 비교 — 다르면 409 `VERSION_CONFLICT`.
  6. 새로 넣은 파일 참조 판정(§3.7) — 422 `WIKI_FILE_REFERENCE_INVALID`.
  7. `version` 조건 UPDATE — 그사이 다른 저장이 끼어 0행이면 409.
- **409 와 422**: 계약 README §2.2 는 "상태 충돌(409)·도메인 규칙(422)" 을 한데 적고 둘 사이 순서를 정하지 않는다. 이 오퍼레이션은 **409 가 먼저**다 — 낡은 `version` 과 무효 참조가 한 요청에 있으면 409(업로드의 "상태 충돌 → 개수 상한", ADR-008 §3.3 과 같은 방향). 낡은 판으로 판정한 참조 오류를 보여 주면 사용자가 고쳐도 다시 409 를 받는다. 댓글 규칙(D-065)이 422 `INVALID_PARENT_COMMENT` 를 409 `COMMENT_DELETED` 보다 먼저 보는 것은 참조한 다른 엔터티의 상태 409 라 이 페이지 자신의 `version` 409 와 다르므로, 이 순서의 반대 선례로 인용하지 않는다. 그 밖의 순서는 README §2.2 그대로(요청 형식 → 리소스 접근 → 역할). 본문 크기·형식 오류의 실제 순서와 이 겹침은 W6 테스트가 고정한다.
- **크기의 세 지점**: 서버 상한은 원본 요청 본문 전체에(2단계), 저장 한도는 정규형 `doc` 에(3단계 끝과 DB CHECK) 걸린다. 화면의 크기 측정(FR-358)은 보낼 요청 본문 전체의 UTF-8 바이트를 잰다 — 서버가 재는 것과 같은 대상이다. 감싼 부분(`version`)은 작아 두 한도의 차이는 무시할 만하다.
- Jackson 코드는 AR-02 가 허용하는 곳(domain 밖)에 둔다. 허용 목록 표와 URL 규칙은 `wiki.domain` 의 순수 코드라 단위 테스트한다.

### 3.7 링크·이미지·파일 참조 [D-124 — 카드 W6·W10·W13]

| 대상 | 허용 | 거부 |
|---|---|---|
| 링크 href | `http:`·`https:`·`mailto:`, `/` 하나로 시작하는 같은 오리진 상대 경로 | `javascript:`·`data:`·`vbscript:`·`file:`·그 밖의 스킴, 제어 문자·공백·백슬래시가 든 값, `//` 로 시작하는 값, `/` 상대 경로와 절대 `http(s)` URL 경로의 점 조각(한 번 퍼센트 디코드한 경로에서 `.`·`..` — 그래서 `%2e`·`.%2e`·`%2e.`·`%2e%2e` 도, 대소문자 무관 — 절대 URL 쪽은 R17), 2,048 자 초과, 아래 위키 파일 경로 규칙 위반. 스킴은 앞뒤 공백을 걷은 뒤 대소문자 구분 없이 읽는다 |
| 이미지 src | 정확히 `/api/v1/wiki/files/{uuid}/preview`(소문자 UUID) | 그 밖의 모든 값(외부 이미지 URL·`/download` 형식 포함) |

- **위키 파일 경로 규칙**(href·src 모두): 경로 부분을 한 번 퍼센트 디코드하고(잘못된 인코딩은 400) 대소문자를 가리지 않고 봤을 때 `/api/v1/wiki/files/` 로 시작하는 값은, **원래 값이** 정확히 `^/api/v1/wiki/files/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/(download|preview)$` 여야 한다 — 쿼리·조각·끝 `/`·대문자 UUID·다른 끝 조각·퍼센트 인코딩 없이. 아니면 400 `VALIDATION_FAILED`. 그 경로를 담은 절대 URL(`http(s)://호스트/api/v1/wiki/files/…`)은 **호스트와 관계없이** 400 — 서버는 프록시 뒤에서 자기 오리진을 믿을 만하게 알 수 없고, 위키 파일 링크는 상대 경로로만 쓴다(정규화해 받아 주지 않는다). 점 조각은 브라우저가 풀어(`/api/v1/wiki/x/../files/…`) 다른 경로가 되므로 `/` 상대 경로 어디서든 400. 점 조각 판정은 **한 번 퍼센트 디코드한 뒤의 경로**를 `/` 로 나눈 조각마다 한다 — 브라우저는 `%2e`·`.%2e`·`%2e.`·`%2e%2e`(대소문자 무관)도 점 조각으로 풀므로(WHATWG URL) `/api/v1/wiki/x/%2e%2e/files/{id}/download` 도 400. 이 규칙은 **무결성 규칙**이다 — 쿼리·조각·대문자·`/preview` 형식의 href·절대 URL·점 조각이 보통 링크로 저장되어 파일 참조 판정(아래)을 비켜 가지 않게 한다. 접근 경계는 아니다: 허용된 외부 `https` 링크도 `/api/v1/wiki/files/{id}/download` 로 리다이렉트할 수 있으므로 href 쪽 참조 판정은 완전할 수 없고, 파일을 지키는 것은 내려받기·미리보기 때 요청마다 하는 권한 검사(§3.8)다.
- 서버(`wiki.domain`)와 클라이언트(`features/wiki/url-policy.ts` — TipTap Link 의 `protocols`·`isAllowedUri`)가 **같은 시험 벡터**를 쓴다(AC-363·AC-371). Markdown 에서 태어난 링크·이미지도 같은 규칙을 지난다(W13). 외부 링크는 `rel="noopener noreferrer nofollow"`, 편집 중에는 클릭으로 열지 않는다.
- **파일 참조**: 위 규칙을 지난 href·src 의 두 형식(`…/{id}/download`·`…/{id}/preview` — src 는 `/preview` 만) **모두**에서 ID 를 모은다. 저장된 본문에 **없던** ID 는 같은 워크스페이스의 위키 파일이어야 한다(상태 무관 — attachment 의 읽기 전용 `WikiFileQueryService`, W6) — 아니면 422 `WIKI_FILE_REFERENCE_INVALID`. 이미 있던 참조는 그 파일이 지워지거나 영구 삭제된 뒤에도 저장된다. 죽은 링크·이미지는 404 이고 화면은 이미지 대신 alt 글을 보인다(위험 LOW — 파일 패널의 확인 문구로 알린다).
- **렌더링**: 저장된 JSON 을 같은 TipTap 스키마로만 그린다(보기 = `editable=false`). `features/wiki` 에서 `dangerouslySetInnerHTML`·`innerHTML`·`generateHTML` 기반 렌더링을 쓰면 테스트가 실패한다(W10 — AC-371). 붙여넣은 HTML 은 ProseMirror 가 떨어진 문서에서 해석해 스키마로 줄인다 — 스키마 밖은 남지 않는다.

### 3.8 파일 — attachment 를 거친다 [D-125 — 카드 W7(서버)·W12(화면)]

- 댓글 첨부 선례(ADR-008 §3.8 — collaboration 이 검증하고 `attachment.application.CommentAttachmentTarget` 로 위임)를 따른다. attachment 에 `WikiFileService`(저장 · 페이지별 목록 · 내려받기/미리보기 열기 · 소프트 삭제와 커밋 뒤 파일 삭제 · 페이지 ID 묶음 영구 삭제), 읽기 전용 `WikiFileQueryService`(참조된 파일 ID → 워크스페이스, §3.7)와 콜백 인터페이스 `WikiPageFileTarget` 을 둔다. W6 은 W7 보다 먼저라 `WikiFileQueryService` 와 그것이 쓰는 **최소 `wiki_files` 읽기 어댑터**(attachment 의 port·`infrastructure.persistence` — 이름은 작업자가 보고)를 W6 이 들이고, W7 이 그것을 `JdbcWikiFileRepository` 로 넓힌다.
- wiki 가 `WikiPageFileTarget` 을 구현한다: `resolveWorkspaceId`(잠그지 않는다 — 잠금 전에 404/403) · `lockForUpload`(**워크스페이스 행 배타 잠금이 첫 행 잠금** — 아래 용량·개수 판정을 직렬화하고 L3a 규칙 "workspaces 행보다 먼저 wiki_pages 행을 잠그지 않는다"를 지킨다 → 구성원 재판정 → 페이지 행 `FOR UPDATE`, 살아 있는지 다시 확인, 아니면 404 — 카드 W7 구현) · `notFound`.
- 업로드 단계는 ADR-008 §3.3 그대로: 트랜잭션 밖에서 임시 파일·형식 판별·정규화 → 트랜잭션 안에서 콜백이 워크스페이스 행 → 페이지 행을 잠그고 다시 확인 → 페이지당 살아 있는 파일 100 판정 → 워크스페이스 첨부 용량 판정 → 올리기 한도 → INSERT → 롤백이면 옮긴 파일 삭제. 파일 규칙(바이트 판별·형식 이중 검사 D-050·파일명 정규화·20 MB(정확히 20 MB 허용)·응답 헤더 `nosniff`·CSP `sandbox; default-src 'none'`·`Cache-Control: private, no-store`·다운로드 `Content-Disposition: attachment`·미리보기는 래스터 이미지만, 그 외 422 `PREVIEW_NOT_SUPPORTED`)는 모두 attachment 에 남는다. attachment 는 위키 페이지가 무엇인지 모른다.
- 위키 REST 컨트롤러가 파일 엔드포인트 다섯(§3.9)을 맡아 권한(§3.4)을 먼저 보고 위임한다. 접근 = 워크스페이스 구성원 + 살아 있는 페이지 — 비구성원·휴지통 페이지의 파일·지운 파일은 404.
- **공유 지점 둘**(W7 한 카드에서 함께): ① `MultipartGateFilter.UPLOAD_PATH`(`shared.presentation.web` — W7 전 `/api/v1/(?:tasks|comments)/[^/]+/attachments`, W7 뒤 `/api/v1/(?:(?:tasks|comments)/[^/]+/attachments|wiki/pages/[^/]+/files)`)가 POST `/api/v1/wiki/pages/{id}/files` 도 받는다(그 밖의 multipart 는 415 — D-114). 계약 README §2.2 의 multipart 예외(D-052 — 업로드 두 경로는 본문 크기·구조 오류가 경로 404 보다 먼저)에도 POST `/wiki/pages/{pageId}/files` 를 더한다 — 문서는 W2, 실제 순서를 고정하는 테스트는 W7 ② `ActiveStorageKeys`(`attachment.application.port` — `activeAmong`·`hasAnyRow`)를 `attachments` ∪ `wiki_files` 로. ②를 빠뜨리고 정리를 켜면 살아 있는 위키 파일이 지워진다(§6). **W7 이 빠뜨린 셋째 공유 지점 — web 이미지의 nginx(D-145)**: `deploy/docker/web/nginx.conf` 의 업로드 location(본문 21m — `location ~ ^/api/v1/(?:(?:tasks|comments)/[^/]+/attachments|wiki/pages/[^/]+/files)$`)도 ①과 같은 세 경로여야 한다. W7 은 ①만 넓혀, nginx 를 거치는 배포에서는 2 MiB 를 넘는 위키 파일이 API 에 닿기 전에 `/api/` 의 2m 에서 413 `PAYLOAD_TOO_LARGE` 였다(API 통합 시험은 nginx 를 거치지 않는다. E2E 가 올리는 위키 파일은 작은 PDF·PNG 뿐(`e2e-15-wiki.spec.ts` — 화면으로 PDF·PNG 하나씩, API 로 PDF 하나 더)이고, 기본 E2E 는 nginx 가 아니라 Vite 개발 프록시를 거친다 — nginx 를 거치는 것은 풀스택 E2E 뿐이다. 그래서 드러나지 않았다). D-145 가 그 정규식을 `UPLOAD_PATH` 와 같게 고쳤다 — 업로드 경로를 더하거나 빼면 ①과 nginx 를 함께 고친다.
- 업로드는 `RateLimitKey.ATTACHMENT_UPLOAD_USER`(`attachment-upload:user`)를 Task 첨부와 함께 쓴다.
- **워크스페이스 첨부 용량(D-092) — Queen 결정(카드 W7, 2026-11-28)**: 위키 파일은 Task·댓글 첨부와 **한 용량**(기본 2 GiB)에 든다 — 판정 합은 그 워크스페이스의 삭제되지 않은 첨부(보관된 프로젝트 포함)와 삭제되지 않은 위키 파일 바이트의 합이다(`JdbcAttachmentRepository.sumActiveSizeByWorkspace` 의 두 부분 합). 같은 저장소·같은 디스크를 쓰므로 따로 세면 용량이 두 배로 새고, 위키 전용 한도를 따로 두면 설정·문구가 둘이 된다. 업로드는 같은 워크스페이스 행 배타 잠금 뒤에서 판정하므로 세 업로드 경로 사이의 경쟁도 직렬화된다. 지운 위키 파일과 영구 삭제된 묶음의 파일은 세지 않는다.
- **구현(카드 W7)**: 위 다섯 오퍼레이션과 두 공유 지점(①·②)이 구현됐다 — 테스트는 `WikiFileApiIntegrationTest`(계약 모양·헤더·형식·이름·404·삭제 권한·감사·CSRF)·`WikiFileUploadHttpIntegrationTest`(20 MB 경계·D-052 순서·`_csrf` 필드)·`WikiFileLimitIntegrationTest`(100·용량·잠금 순서)·`WikiFilePurgeIntegrationTest`(AC-367)·`AttachmentOrphanCleanupIntegrationTest`(AC-366)·`WriteRateLimitIntegrationTest`(한 한도). 파일 삭제의 감사는 `WIKI_FILE_DELETED`(대상 `WIKI_FILE`, `details.pageId` — 파일명 없음).
- 화면(W12): 편집기에 끌어 놓기(놓은 위치)·파일 붙여넣기·도구 모음 업로드 단추(커서 위치), 한 번에 10개까지 차례로 진행 표시와 자리표시. 성공하면 링크(글 = 파일 이름, href = 내려받기 URL), 미리보기 가능한 래스터 이미지(PNG·JPEG·GIF·WebP)는 인라인 이미지(src = 미리보기 URL, alt = 파일 이름 — 고칠 수 있음). 실패는 기존 첨부 업로드 오류 문구(`features/attachments/upload-errors.ts`)를 쓰고 아무것도 넣지 않는다. 페이지 파일 패널(목록·내려받기·삭제). 이미지 URL 은 Task 첨부처럼 같은 오리진 상대 URL(`features/attachments/api.ts` 의 `attachmentPreviewUrl` 방식 — 세션 쿠키가 따라가고 서버가 매번 권한을 본다).
- **W12 구현이 정한 것**(`apps/web/src/features/wiki/files/`): ① 파일 처리기는 편집기의 view 속성(`editorProps.handleDrop`·`handlePaste`)이라 W11 플러그인보다 먼저 돈다 — 파일이 없으면 false 로 W11 에 그대로 넘긴다. 파일과 함께 **내용 있는 HTML** 이 오면(Excel 은 복사한 셀의 그림을 HTML 곁에 둔다) HTML 이 뜻한 것이므로 올리지 않고 W11 에 넘긴다. 스키마가 남기지 않는 HTML(웹 페이지의 바깥 주소 `<img>`)뿐이면 파일을 올린다. ② 한 동작에 11개 이상이면 앞의 10개만 올리고 나머지 수를 알린다. ③ 넣을 자리는 동작마다 플러그인 상태의 **위치 숫자** 하나로, 모든 트랜잭션에 `mapping.map(pos, 1)` 로 옮긴다(W12 리뷰 R1 — 위젯 장식만 옮기면 옆 글자를 앞으로 지우거나 그 자리에서 시작하는 선택을 덮어 쓸 때 장식이 사라져 파일이 안 들어갔다). 보이는 자리표시는 그 숫자로 그리는 위젯(`getJSON()` 에 없음, 되돌리기 단계 없음). 자리 앞뒤의 글을 치거나 지우거나 바꿔도 자리는 남고, **문서 전체를 바꾸는 단계**(`setContent` — "최신 판 불러오기")만 자리를 잃는다 — 그 뒤 도착한 파일은 넣지 않고 "올렸지만 본문에 넣지 못함(파일 목록에 있음)" 을 알린다. 넣기 중 오류도 같은 알림이고 "올리지 못함" 이 아니다(R6). 도착한 파일은 그 자리에 넣고 자리를 넣은 것 바로 뒤로 옮겨 순서를 지킨다. 이미지(블록)는 글 블록의 처음·끝이면 그 블록 앞·뒤에, 글 가운데면 블록을 나눠 넣고, 링크는 앞뒤 낱말과 공백 하나로 띄운다. 링크 마크를 못 가지는 블록(코드 블록) 안이면 링크는 그 블록 바로 뒤 새 문단에 넣는다(R4). 단추·붙여넣기는 커서(`selection.from`)에 넣고 선택한 글을 지우지 않는다. ④ 오류 문구는 첨부 `uploadReasonKey`(413·415 형식 안내·400) 그대로, 422 `LIMIT_EXCEEDED`(페이지 100개 또는 공유 용량 — 한 문구)와 404(휴지통 페이지)만 위키 문구. 20 MB 를 넘는 파일은 보내기 전에 거부(첨부와 같음). ⑤ 이미지는 노드 뷰로 그린다(읽기 보기·편집기 모두) — 미리보기가 실패하면(`error`) alt 글로, alt 가 없으면 일반 안내 글로 바꾼다. 대체 글은 `role="img"` 와 "이미지를 불러올 수 없음: <alt>" 이름을 가진다(R7). `renderHTML`(복사·끌기 직렬화)과 노드 뷰가 같은 R4 속성 판정을 쓴다. ⑥ 파일 패널은 읽기 보기와 편집기 아래에 — 삭제 확인의 참조 수는 화면에 있는 문서(편집 중이면 초안)에서 센다(§3.7 두 형식, 다른 마크로 나뉜 한 링크는 한 곳 — R8). ⑦ 올리는 중(대기 동작 포함)은 저장 안 한 변경과 같다(R2) — 닫기·앱 안 이동(라우터 차단)·탭 닫기(`beforeunload`)가 먼저 묻고, 확인 문구는 "올리기가 취소된다" 고 말한다. 나가면 진행 중인 XHR 을 취소하고 넣지도 알리지도 않는다. ⑧ 편집 중 편집기 틀(`.tf-wiki-editor-frame`)은 파일 끌기를 받는다 — ProseMirror 가 자리를 못 찾은 파일 놓기(여백)는 브라우저가 파일을 여는 대신 커서 자리에 올린다(R9). 동작이 끝나면 polite 영역이 "파일 N개를 본문에 넣었습니다" 를 알린다(R7).

### 3.9 계약 [D-127 — 카드 W2]

- tag `wiki`, 오퍼레이션 15개, 모두 `x-taskflow-phase: 9`(v1.0 뒤 기능 — `docs/api/README.md` §12 의 "1~8" 문장을 W2 가 고친다), `planned` 로 시작해 구현 카드가 `implemented` 로 바꾼다. 계약 오퍼레이션 89 → 104.

| operationId | 메서드·경로 | 구현 카드 |
|---|---|---|
| `listWikiPages` | GET `/workspaces/{workspaceId}/wiki/pages` | W4 |
| `createWikiPage` | POST `/workspaces/{workspaceId}/wiki/pages` | W4 |
| `getWikiPage` | GET `/wiki/pages/{pageId}`(본문 포함) | W4 |
| `updateWikiPage` | PATCH `/wiki/pages/{pageId}` `{version, title}` | W4 |
| `moveWikiPage` | POST `/wiki/pages/{pageId}/move` `{parentId, afterPageId}` | W4 |
| `trashWikiPage` | POST `/wiki/pages/{pageId}/trash`(`VersionRequest` — `archiveTask` 처럼) | W5 |
| `listWikiTrash` | GET `/workspaces/{workspaceId}/wiki/trash` | W5 |
| `restoreWikiPage` | POST `/wiki/trash/{pageId}/restore` | W5 |
| `purgeWikiPage` | DELETE `/wiki/trash/{pageId}` | W5 |
| `replaceWikiPageContent` | PUT `/wiki/pages/{pageId}/content` `{version, doc}`(application/json, 1 MiB, 413) | W6 |
| `listWikiPageFiles` | GET `/wiki/pages/{pageId}/files` | W7 |
| `uploadWikiPageFile` | POST `/wiki/pages/{pageId}/files`(multipart — `uploadTaskAttachment` 규칙) | W7 |
| `downloadWikiFile` | GET `/wiki/files/{fileId}/download` | W7 |
| `previewWikiFile` | GET `/wiki/files/{fileId}/preview` | W7 |
| `deleteWikiFile` | DELETE `/wiki/files/{fileId}` | W7 |

- 스키마: `WikiPageSummary`·`WikiPage`·`WikiDocument`(재귀 — 설명에 허용 목록)·`CreateWikiPageRequest`·`UpdateWikiPageRequest`·`ReplaceWikiPageContentRequest`·`MoveWikiPageRequest`·`WikiTrashEntry`·`WikiFile`.
- 새 오류 코드: `WIKI_MOVE_INVALID`(422)·`WIKI_FILE_REFERENCE_INVALID`(422) — 계약·백엔드 `ErrorCode`·웹 `apiErrors` ko/en·소진 매핑을 한 변경에서(D-028). 나머지는 있는 코드(D-127). 휴지통은 따로 된 리소스라 "휴지통에 없는 페이지" 코드가 필요 없다(404).

### 3.10 프런트 — 트리·편집기·붙여넣기·Markdown [D-126 — 카드 W8~W13]

- **트리(W8·W9)**: 직접 만든 WAI-ARIA APG 트리 — `role=tree`(접근 가능한 이름), `treeitem` 에 `aria-level`·`aria-setsize`·`aria-posinset`·부모의 `aria-expanded`, 열린 페이지 `aria-current=page`, 자식은 `role=group`, 로빙 tabindex, 키 Up/Down·Right(펼침 → 첫 자식)·Left(접음 → 부모)·Home/End·Enter. Mantine 9.7.3 `Tree` 는 HTML5 끌어 놓기(`use-tree-node-drag-drop.mjs` — `onDragDrop`·`allowDrop`, 앞·뒤·안)는 있지만 Home/End·aria-level/setsize/posinset·키보드 이동이 없어 쓰지 않는다 — 끌기도 보드와 같은 포인터 방식으로 맞춘다(D-067, D-126). 항목마다 동작 메뉴(하위 페이지 추가·이름 바꾸기·이동…·휴지통), 이동 대화상자(부모 선택 + 위치), Alt+Shift+Up/Down(순서)·Right(앞 형제 아래로 들여쓰기)·Left(부모 뒤로 내어쓰기). 포인터 끌기는 보드 `use-board-drag` 방식(D-067 — 앞·뒤·안 놓을 곳, 자기·자손·깊이 초과는 놓을 수 없음, Escape 취소). 라이브 영역이 이동을 알린다. 제목 필터 상자(클라이언트).
- **편집기(W10)**: TipTap. 확장·옵션 이름은 계획의 이름이고 W10 이 고정한 버전에서 확인한다(미검증) — StarterKit(Markdown 입력 규칙 포함), 표 확장(계획 이름 `TableKit` — 크기 조절 끔, 셀 안 표 없음), Image(src 를 위키 미리보기 형식으로 제한, alt 필수), Link(§3.7). 노드·마크 출력은 §3.5 의 표와 직렬화 테스트로 맞춘다. 도구 모음은 키보드로 닿고 단추마다 접근 가능한 이름. Mod+B/I/U·Mod+K·Mod+Z·Mod+Shift+Z·Mod+S(저장). 충돌은 기존 `ConflictDialog` 계열, 404 는 `InaccessiblePanel`. 저장 전 UTF-8 크기 측정(90% 경고, 1 MiB 초과 차단). 내용 CSS 는 Mantine CSS 변수로 두 스킴(D-121)에서 대비 규칙을 지킨다.
  - **내용 간격과 너비(D-146 — 사용자 결정 2026-12-20)**: 읽기와 편집이 같은 `wiki-content.css` 를 쓴다 — 줄 높이 1.5(제목 1.3), 문단 사이 0.25em, 목록·인용·코드 블록·표·구분선·이미지의 앞뒤 0.75em(표는 TipTap 의 `TableView` 가 그리는 `div.tableWrapper`, 이미지는 위키 이미지 확장의 node view 가 그리는 `div.tf-wiki-image` 로 — 읽기·편집 모두 문서의 자식은 맨 `table`·`img` 가 아니라 그 둘이라 블록 목록이 이 둘을 적는다), 제목 앞 `max(1.25em, 1.25rem)`(16 px 에서 문단 간격의 다섯 배 이상 — 제목 아래 0.25em 그대로), 목록 항목·인용·표 칸 안의 블록 사이와 목록 항목 사이 0.25em. Mantine 의 `baseline.css` 는 body 여백만 지우므로 브라우저의 블록 여백(`p`·`ul`·`ol`·`blockquote`·`pre` 의 1em)을 `.tf-wiki-content :where(…) { margin-block: 0 }` 으로 먼저 지우고, 초기화와 간격 규칙을 모두 특이도 (0,1,0) 로 두어 소스 순서(초기화 → 문단 → 블록 → 제목 → 안쪽)가 이기게 한다. 위키 화면(`WikiLayout`)은 너비 상한 없이 AppShell 본문의 내용 폭을 다 쓴다 — 옆 패널 320 px·접힌 레일 48 px(`wiki-layout.css`)는 그대로, 문서 열이 나머지를 채운다. 표는 그대로(너비 100%·`table-layout: fixed`), 편집기 동작·키·스키마·Markdown 변환·저장 문서는 바뀌지 않는다. 시험: `tests/features/wiki/wiki-content-css.test.ts`(값·순서·특이도, 블록 목록 = 스키마가 jsdom 에서 실제로 그리는 문서 자식), E2E-15 편집 테스트의 읽기 화면 점검(첫 문단 아래 0px, 다음 문단 위 0.25 × 글자 크기, 줄 높이 1.5 × 글자 크기, `div.tableWrapper`·`div.tf-wiki-image` 위 0.75 × 글자 크기, 문단 뒤 h2 위 20 px 이상, 1920 × 1080 에서 `.tf-wiki-layout` = `main` 의 내용 폭 > 1200).
- **Excel 붙여넣기(W11)**: 작은 ProseMirror 플러그인(훅 이름 `transformPastedHTML`·`handlePaste` 와 `prosemirror-tables` 의 동작은 계획 기준 — W10·W11 이 확인). `transformPastedHTML` 이 `<style>`·주석·Office 이름공간·class·style 을 걷어낸다. HTML 에 `<table>` 이 있으면 스키마로 해석(colspan·rowspan·`<th>` 유지, 글과 b/i/u/s/a 만). 없으면 TSV(모든 비지 않은 줄에 탭 — Excel 따옴표 규칙, CRLF/LF, 모자란 칸 채우기, 끝 빈 행·열 자르기)로 표 Slice 를 만들고 기존 표 안에서는 `prosemirror-tables` 가 기준 셀부터 덮어쓰며 늘린다. 표 한도를 넘는 붙여넣기는 아무것도 바꾸지 않고 알린다. Mod+Shift+V·코드 블록 안은 일반 텍스트.
  - **W11 확인**(prosemirror-view 1.44.0·prosemirror-tables 1.8.5 — `features/wiki/editor/paste/`): 확장 `WikiPaste` 가 공유 스키마 `wikiExtensions()` 에 들어간다(우선순위 500 — Link 의 "선택 위에 URL" 붙여넣기 뒤, 표 확장의 붙여넣기 앞). 노드·마크·속성은 더하지 않는다.
  - 정리는 **문자열**에서 한다 — 위키 소스는 HTML 문자열로 DOM 을 만들지 않는다(§3.7 렌더링 금지 tripwire). 안전 경계는 그대로 스키마 해석이고 정리는 위생이다. 예외 하나: `<pre>`·`<code>` 의 `language-*` 토큰은 남긴다(§3.5 의 `language-JSON` → `json` 정규화가 읽는 값). style 에서만 오는 값(목록의 `list-style-type`)은 붙여넣기에서 남지 않는다. 정리의 모든 단계는 HTML 길이에 **선형**이다(W11 리뷰 R1 — 페이지의 copy 처리기가 클립보드에 아무 HTML 이나 쓸 수 있다): 따옴표 밖 문자 묶음은 `<`·`>` 를 넘지 않고, `<style>`·`<script>`·`<title>`·`<xml>` 의 본문은 끝 태그를 한 번 앞으로 찾아 지우며, 끝 태그가 없는 요소는 그대로 둔다(브라우저도 나머지를 그 요소의 글로 읽는다). 약 1 MB 의 적대적 입력 각각이 1000 ms 안(실측 수 ms~수십 ms — 동시 스위트 둘의 게이트 부하에도 여유, W11 리뷰 L1), 실제 Excel 출력은 바이트 단위로 이전과 같다.
  - **붙여넣은 조각의 속성 재정규화**(W11 리뷰 R3): `transformPasted` 가 붙여넣거나 끌어 놓은 조각의 모든 노드·마크 속성을 §3.5 규칙에 다시 통과시킨다(`normalise.ts` 의 `nodeAttributes`·`markAttributes` — 스키마 해석 규칙과 같은 값 함수, 제목 `level` 1~6 은 새로 더함). ProseMirror 는 `data-pm-slice` 표지의 문맥 노드를 클립보드의 JSON 으로 해석 규칙 없이 만들기 때문에(`type.create(attrs)`), 이것이 없으면 아무 페이지의 HTML 이 `language: "EVIL lang"` 코드 블록이나 `colwidth` 가 든 셀을 문서에 넣을 수 있었다. §3.7 이 거부하는 href 의 링크 마크(글은 남는다)와 src 의 이미지는 버린다. 범위 안의 조각은 그대로 돌려준다(픽스처 `getJSON()` 불변).
  - 표 판정은 스키마가 해석한 붙여넣기 조각에 표가 있는지로 한다. TSV 의 "비지 않은 줄" 은 따옴표를 따라 읽은 행이다. 따옴표 필드는 `"` 로 시작하고 닫는 `"` 뒤가 탭·줄 끝·끝일 때만이라, 줄바꿈 없이 통째로 따옴표인 값 `"x"` 는 `x` 다(Excel 의 텍스트 가져오기와 같은 모호함).
  - **TSV 가 HTML 을 이기는 때**(W11 리뷰 R4 — Queen 결정, 계획 §5H 의 "아니면 TSV" 를 좁힘): HTML 조각에 표가 없고 text/plain 이 TSV 일 때, 다음 중 하나일 때만 TSV 표로 바꾼다 — 클립보드에 HTML 이 없다 · HTML 이 스프레드시트에서 왔다(Excel 의 `ProgId Excel.Sheet`·`urn:schemas-microsoft-com:office:excel` 이름공간·`class=xl…`, Google Sheets 의 `<google-sheets-html-origin>`·`data-sheets-root`/`data-sheets-value`) · 해석한 조각이 문단·글·줄바꿈뿐이다. 코드 블록·목록·제목·인용 등 HTML 이 가진 구조는 지킨다 — 웹 페이지 `<pre>` 의 탭 들여쓴 코드는 코드 블록으로 남는다. 코드 편집기의 클립보드(VS Code 의 `vscode-editor-data` — HTML 은 `<div>` 줄이라 문단으로 읽힌다)는 그 text/plain 을 코드 블록 하나로 넣고 `mode` 를 §3.5 로 정규화한다(`TypeScript` → `typescript`, 범위 밖은 null). TipTap CodeBlock 에 딸린 같은 일의 처리기는 `mode` 를 그대로 저장하므로 스키마에서 뺐다. Mod+Shift+V 면 VS Code 클립보드도 일반 텍스트다.
  - Mod+Shift+V: ProseMirror 는 "붙여넣을 때 Shift 가 눌려 있고 마지막 키가 Insert 가 아님" 을 일반 텍스트로 본다. 플러그인은 같은 키·마우스 이벤트로 그 상태를 따라 둔다(뷰 내부 값은 읽지 않는다). 코드 블록 안은 ProseMirror 가 이미 text/plain 을 글로 넣는다. text/plain 없이 HTML 만 있는 클립보드는 ProseMirror 가 코드 블록 안에서도 HTML 로 해석하므로(W11 리뷰 R2), 플러그인이 먼저 한도를 재고(넘으면 거부) 해석된 조각의 글(블록마다 한 줄, 줄바꿈 노드는 줄바꿈)을 넣는다 — 코드 블록 안은 늘 글이다.
  - 기존 표 안: `prosemirror-tables` 의 `handlePaste` 를 거래를 붙잡는 뷰로 부른다 — 기준 셀부터 덮어쓰고 늘리며 붙여넣는 영역이 가로지르는 병합 셀을 나눈다(시험으로 확인, 계획과 같다).
  - **새 표의 머리 행**(D-136 — 사용자 결정 2026-12-12, 카드 FU-01): 붙여넣기가 **새 표**를 만들면 첫 행에서 시작하는 칸이 tableHeader 가 된다(`wiki-paste.ts` 의 `withHeaderRow`·`withHeaderRows` — colspan·rowspan·내용·마크 그대로). 대상은 TSV 격자로 만든 표와 머리 칸이 하나도 없는 HTML 표다 — 실제 Excel·Google Sheets 는 모든 칸을 `<td>` 로 쓴다. 조각 안의 온전한 표마다 보고(표가 아닌 블록 속도 찾는다), 조각 가장자리에서 열린 표는 건드리지 않는다. 머리 칸이 하나라도 있는 표는 그대로다.
    - 지금 동작 그대로인 곳: Mod+Shift+V, 코드 블록 안, 끌어 놓기(`handleDrop` — 위 한도 ①만), ProseMirror 클립보드 HTML(`data-pm-slice` 표지 — 위키 자신의 복사와 다른 ProseMirror 기반 편집기(예: TipTap 앱), 그 클립보드의 TSV 로 만든 표도, Queen 결정 — 복사한 구조 그대로), 선택이 표에 닿을 때(기존 표 안 붙여넣기는 머리 행을 새로 만들지 않는다 — 위 "기존 표 안" 처럼 붙인 칸이 덮은 칸을 머리 칸까지 붙인 그대로 바꾼다). 선택 규칙은 `isInTable`(prosemirror-tables — 선택의 head 만 본다) **또는** `selectionTouchesTable`(선택의 `$from`·`$to` 중 하나라도 표 행 안)이다 — 칸에서 표 뒤 문단까지 걸친 선택도 ProseMirror 의 붙여넣기 그대로다(Queen 결정, 보수적).
    - 머리 행을 넣을 것이 없고 TSV 로 만든 표도 아니면 `false` 를 돌려 ProseMirror 가 지금처럼 붙인다. 바꿨으면 ProseMirror 처럼 넣는다(닫힌 노드 하나면 `replaceSelectionWith(node, false)`, 아니면 `replaceSelection(slice)`, 붙여넣기 거래 표시 그대로). 한도 ①~③ 과 거부는 그대로다(머리 행은 격자 크기를 바꾸지 않는다). 붙여넣기 한 번은 되돌리기 한 번이다.
    - 그래서 스프레드시트를 붙여넣은 표는 Markdown 평탄화의 "머리글이 첫 행이 아닌 표"(아래 W13)에 걸리지 않는다 — 다른 손실(병합 셀 등)이 없으면 *Markdown 원문* 이 대화상자 없이 열린다.
  - 한도(FR-355): 세 군데서 잰다 — 모두 `fixTables` 가 짧은 행을 채울 빈 셀까지 센다. ① 붙여넣거나 끌어 놓는 표 자체를 넣기 전에(TSV 는 노드를 만들기 전 격자 크기, HTML 표는 `TableMap`) — `handlePaste`(코드 블록 안에서도 먼저)와 `handleDrop`(ProseMirror 의 drop 은 `transformPastedHTML`·`transformPasted` 는 거치지만 `handlePaste` 는 부르지 않는다 — W11 리뷰 R2, 놓은 TSV 는 표로 바꾸지 않고 글로 들어간다). ② 기존 표 안에서 `prosemirror-tables` 가 넣을 때는 붙잡은 그 거래가 바꾼 표를 dispatch 전에. ③ dispatch 되는 모든 붙여넣기·끌어 놓기 거래(meta `uiEvent` 가 `paste`·`drop`) — 특히 ProseMirror 자신의 replace 는 열린 조각(`data-pm-slice` 표지 — 편집기 자신의 복사·끌기)을 기존 표에 합치거나 표 안에서 표 뒤 문단까지 걸친 선택을 바꿔, 조각의 표만으로는 결과가 보이지 않는다 — 은 플러그인의 `filterTransaction` 이 거래가 바꾼 표를 재어 넘으면 거래를 버린다(W11 리뷰 N1). 표를 바꾸지 않거나 한도 안에서만 바꾸는 거래는 그대로 지나간다(파일 끌어 놓기는 그 처리기 몫 — W12). 넘으면 이벤트를 소비하고(브라우저도 붙이지 않는다) 문서는 그대로 두며, 편집기가 알림(`role="alert"`)으로 그 표의 행·열·셀 수와 한도를 한 번 알린다. 붙여넣는 표는 잘라 내기 전에 재므로, 한도를 넘는 표는 `prosemirror-tables` 가 선택한 셀만큼 잘라 넣었을 셀 선택(`CellSelection`)에도 거부된다(W11 리뷰 R7 — 의도한 보수적 동작). 붙여넣기 한 번은 되돌리기 한 번이다(TSV 표, 기존 표 안 — 시험으로 확인).
  - 픽스처: 손으로 쓴 Excel·웹 페이지 클립보드(`apps/web/tests/features/wiki/editor/paste/fixtures/` — 각 특이점의 출처는 그 README)를 붙여넣은 문서 셋(`pasted-excel-html`·`pasted-excel-tsv`·`pasted-web-page-link`)을 §3.5 공유 픽스처 뒤에 더했다. 서버 검증기가 거부 없이 같은 정규형으로 왕복한다(AC-372). 실제 Excel·Google Sheets·LibreOffice 클립보드는 W14 의 사람 확인으로 남는다. D-136 뒤 `pasted-excel-tsv` 는 첫 행 세 칸이 tableHeader 다 — 픽스처의 문서화된 명령(`UPDATE_WIKI_FIXTURE=1`)으로 다시 만들었고 서버 왕복 테스트는 그대로 통과한다.
- **Markdown(W13)**: 서식 ↔ 고정폭 Markdown(GFM) 입력란 전환, 변환은 클라이언트에서 양방향(`@tiptap/markdown` + `marked`), 서버는 JSON 만 받는다. Markdown 이 담지 못하는 것(병합 셀·밑줄·이미지 alt·크기 세부)이 있으면 Markdown 편집 전에 평탄화를 경고한다.
  - **W13 구현이 정한 것(§3.10a — 카드 W13, AC-374)**: 코드는 `apps/web/src/features/wiki/editor/markdown/`(`wiki-markdown.ts` 변환·손실 판정·평탄화, `replace-document.ts` 되돌리기 경계), 편집기 연결은 `WikiEditor.tsx`.
    - **변환기**: 편집기의 확장 목록에 `Markdown` 확장을 넣지 않고, `@tiptap/markdown` 의 `MarkdownManager` 를 위키 확장(`wikiExtensions()`)으로 따로 만들어 `parse`·`serialize` 만 쓴다 — 노드·마크마다 Markdown 규칙이 공유 스키마의 것이고, 편집기·읽기 보기·어긋남 검사의 스키마는 그대로다. Markdown 안의 HTML 은 `@tiptap/markdown` 이 떨어진 문서(`window.DOMParser`)에서 스키마의 해석 규칙으로 읽는다(페이지에 넣지 않는다).
    - **Markdown → 서식**: `marked` 가 읽은 것은 붙여넣기(W11)처럼 §3.5 범위로 맞춘다. ① 줄 안에 쓴 이미지(`글 ![a](…) 글`, 표 칸, 목록 항목)는 블록으로 꺼낸다(스키마의 이미지는 블록 — 앞뒤 글은 같은 종류 블록에 남고, 목록 항목은 여전히 문단으로 시작). ② 모든 노드·마크를 `normalisedSlice`(W11 의 §3.5 재정규화 — `paste/pasted-attributes.ts`)에 지나게 한다: 펜스 정보 문자열은 소문자 또는 null(`JSON` → `json`, `c_cpp` → null), 링크 `target`·`rel`·`class` 는 고정값, `alt`·`title` 500 코드 포인트, `url-policy` 가 거부하는 링크(`javascript:` 등 — 글은 남는다)·이미지(외부 그림·`/download`)는 뺀다. 뺀 수는 편집기 알림(`role="alert"`)으로 알린다. 그래서 거부된 주소는 저장되는 문서에 들 수 없다. ③ 결과가 스키마에 맞지 않거나 표 안에 표가 생기면(HTML 로만 가능) 바꾸지 않고 Markdown 보기에 머문 채 이유를 보인다.
    - **서식 → Markdown 과 평탄화**: GFM 이 담지 못하는 것 여섯 가지를 센다 — 병합 셀(`colspan`·`rowspan` > 1), 밑줄(`@tiptap/markdown` 은 `<u>` HTML 로 쓰지만 GFM 이 아니므로 평탄화한다), 글자·로마 숫자이거나 0 에서 시작하는 번호 목록(직렬화가 `c.` 처럼 써서 목록이 아닌 글로 돌아오거나 0 을 1 로 쓴다), 문단 하나·이미지 하나가 아닌 것이 든 표 칸, 머리글이 첫 행이 아닌 표, 제목 안의 줄바꿈(ATX 제목은 한 줄 — 평탄화하면 빈칸, W13 리뷰 R2). 하나라도 있으면 Markdown 을 열기 전에 평탄화 경고(`ConfirmDialog` — 무엇이 어떻게 바뀌는지 종류별 수)를 보이고, 취소하면 그대로, 확인하면 평탄화한 문서에서 Markdown 을 만든다: 병합 셀은 나누고 내용은 왼쪽 위 칸에(직렬화는 병합을 무시해 열이 어긋나므로 먼저 나눈다), 밑줄은 지우고, 번호 목록은 1 부터의 숫자로. 칸의 여러 블록은 직렬화가 줄바꿈으로 이은 글로, 머리글 배치는 첫 행만 머리글(없으면 빈 머리글 행)로 만든다. FR-359 의 "이미지 alt·크기 세부"는 이 스키마에서 잃지 않는다 — `alt`·`title` 은 Markdown 이 담고 `width`·`height` 는 늘 null(§3.5)이다. 그 밖에 내용이 아닌 차이(빈 문단, 끝의 빈 줄)는 경고하지 않는다.
    - **되돌리기**: 전환이 하나의 분명한 경계다. Markdown 입력란의 되돌리기는 브라우저 기본(입력란을 열 때 새로 시작하므로 전환 너머로 가지 않는다). 서식으로 돌아올 때 글이 바뀌었거나 평탄화가 있었으면 변환한 문서를 **양쪽이 닫힌 되돌리기 한 단계**(`closeHistory`)로 넣는다 — 돌아온 뒤 한 번 되돌리면 Markdown 에서 바꾼 것 전체(평탄화 포함)가 취소되고, 그다음은 전환 전 서식 기록으로 이어지며, 돌아온 뒤의 입력은 따로 된 단계다. 아무것도 바꾸지 않고 열었다 닫으면 문서도 기록도 그대로다(저장 안 된 변경도 생기지 않는다).
    - **저장**: Markdown 보기에서 저장(단추·Mod+S)하면 먼저 같은 방식으로 문서로 바꿔 편집기에 넣고, 그다음은 서식 저장과 같은 길(`version`·409 대화상자·1 MiB 크기 차단·404 알림)이다. 보기는 Markdown 그대로 남는다. 크기 표시는 Markdown 글을 잠깐 멈춘 뒤 변환해 잰다 — 글만으로 이미 1 MiB(UTF-8)를 넘으면 변환하지 않고 그 크기로 크기 차단을 보이며, 서식으로 돌아가기·저장도 변환 없이 막고 이유를 보인다(리뷰 R3). 409 의 "최신 불러오기"는 서식 보기로 돌아가 최신 판을 보인다.
    - **기타**: Markdown 보기에서는 서식 도구 모음과 Mod+K 가 없고, 파일 올리기는 서식 보기에서만(올리는 중에는 전환 단추가 꺼진다 — 끝난 뒤 넣을 자리가 Markdown 글과 어긋나지 않게; 입력란에 놓은 파일은 브라우저가 열지 않게 막는다). 파일 패널의 참조 수는 Markdown 보기에서 그 글을 변환한 문서로 센다. 409·404 의 "내 초안 복사"는 Markdown 으로 복사하고(Markdown 보기에서는 입력란의 글 그대로), 변환이 실패하면 일반 텍스트로 복사한다(W10 후속).
    - **되읽으면 다른 내용이 되는 것을 막는 이스케이프(리뷰 c1 R1·R2 — 사이클 2)**: `@tiptap/markdown` 3.35.1 의 직렬화는 글자 `\`*_[]~`·`<>&` 만 이스케이프한다. 변환기는 쓰기 전용 `MarkdownManager` 에 노드 몇 개의 `renderMarkdown` 을 덮어쓴 확장(공유 스키마는 그대로 — 쓰기에는 스키마가 쓰이지 않는다)을 주어: ① 코드 블록 펜스를 내용의 가장 긴 백틱 연속보다 길게(최소 3) — 안의 ```` ``` ````·```` ```` ```` 줄이 블록을 끊지 않는다. ② 문단의 각 줄(줄바꿈 뒤 포함) 머리가 블록 시작이면 이스케이프 — `# `(1~6)·`- `·`+ `·`1. `/`1) `·`===`·`-`/`|`/`:` 와 빈칸만으로 된 줄(`---`·`- - -`·표 구분 행), 앞 빈칸은 문자 참조(`&#32;`·`&#9;` — 넷이면 들여쓴 코드가 된다; `>` 와 `*` 는 원래 `&gt;`·`\*`). 목록·인용·칸 안 문단도 같다. ③ 제목 끝의 `#` 연속(닫는 표시로 읽힌다)과 앞 빈칸을 이스케이프하고, 빈 제목은 `#` 만 쓴다(전에는 사라짐). ④ 그림 `alt` 는 `\`·`[`·`]`·`` ` `` 를, `title` 은 `\`·`"` 를 백슬래시로 — `marked` 는 alt 에서 `\[`·`\]` 만 풀므로 읽는 쪽 이미지 `parseMarkdown` 이 CommonMark 대로 `\`+문장부호를 푼다(손으로 쓴 `![a\*b](…)` 도 alt `a*b`). ⑤ 링크·그림 주소는 빈칸이 있으면 `<…>`(`<`·`>`·`\` 이스케이프), 아니면 괄호를 이스케이프 — `https://…/Foo_(bar)`·짝 없는 괄호가 그대로 돌아온다. 빈칸 든 주소는 `url-policy`(서버 `WikiLinkPolicy` 와 같은 규칙)가 거부하므로 저장된 문서에는 없다 — 쓰더라도 통째로 돌아와 거부된 링크 하나로 세고 글은 남는다(주소 꼬리가 글로 남지 않는다).
    - **변환 전 한도(리뷰 R3)** — `checkMarkdownBounds`, 한도로 묶인 검사(줄 검사는 선형; F-FU02-1 — D-141 — 부터는 `marked` 의 블록 단계로도 읽는다 — 그 단계는 `marked` 자신의 몫이라 선형이 아닌 글도 있고(아래 알려진 한계 — 열 수가 맞지 않는 표 모양 쌍의 반복, D-141 남은 한계 ①; 번호 목록이 머리 줄을 가져간 표 모양 쌍 뒤 문단 줄의 반복(⑦)은 D-143 부터 선형이다 — 읽기 변환기의 문단 규칙은 `marked` 의 GFM 문단 규칙에서 표 끼어듦의 행 훑기만 뺀 것이고, 읽기는 같다), 변환기 자신이 더하는 몫은 선형이다(표 확장의 줄 안 코드 스팬 이스케이프 제외); 그 전에는 아래 밑줄·표 토크나이저 때문에 제곱·세제곱까지 자랐다), 넘으면 `MarkdownConversionError`(편집기는 Markdown 보기에 머물고 한도를 말한다): 글 UTF-8 > 1 MiB → `tooLarge`(파싱하지 않음); 목록·인용 중첩 > **32**(FR-355 노드 깊이 한도 — 넘으면 어차피 저장할 수 없다) → `tooDeep` — 줄마다 `>`·목록 표시 수 + 마지막 표시 앞 빈칸 두 칸당 한 단계(중첩 항목은 단계마다 두 칸 이상 들여 쓰므로 실제 깊이의 상한), 컨테이너를 여는 줄만 잰다; HTML 태그 > **500** → `tooManyTags` — W14(W13 리뷰 F1)부터 줄 단위로 세지 않고 `marked` 의 토큰(`@tiptap/markdown` 이 쓰는 그 토크나이저 — 변환기 자신의 몫이 선형인 것은 D-141 부터: 그 전에는 두 변환기가 `marked` 의 전역 인스턴스에 토크나이저를 두 번 등록했고, `@tiptap/extension-underline` 의 `start` 가 글 조각마다 남은 글 전체를, 표의 `start`·`tokenize` 가 문단·블록마다 남은 글을 훑어 태그 많은 글·빈 줄 없는 블록이 제곱으로 자랐다; 지금은 변환기마다 자기 `new Marked()`, 읽기 전용 밑줄·표의 `start` 는 -1, 표 `tokenize` 는 구분 행을 먼저 보고, 머리 줄과 구분 행 두 줄이 표를 이룰 때만 — 두 줄은 읽기 변환기 자신의 블록 토크나이저(위키 번호 목록 토크나이저 포함, 표 토크나이저만 빼고)로 읽는다, 사이클 4 — 그 표와 다음 줄을 확장에 넘긴다 — D-141 사이클 3·4)으로 센다: 인라인 HTML 토큰(태그·주석)은 하나씩, HTML 블록은 그 안의 `<이름`·`</이름` 수, 코드(펜스·들여쓴 블록·코드 스팬) 안은 0. 줄 단위 세기는 HTML 블록 안의 ``` 줄을 펜스로 잘못 알아 그 뒤 태그를 건너뛸 수 있었다(사용자 자신의 탭에서 약 10–30 초). 500 은 몇백 칸의 HTML 표를 담은 페이지는 통과시키는 수이고, 한도는 시간이 아니라 **개수**다 — 최악(한 문단에 닫히지 않은 태그 500개)은 jsdom 에서 짧은 문단 약 0.9 초·1 MiB 가까운 문단 약 1.8 초로 측정됐지만(D-141 — 이 기계) 기계·부하에 따라 달라지므로 시간 보장이 아니다(시험은 시간 예산이 아니라 n 대 4n 복잡도 검사 — D-139·D-141). 인라인 글이 너무 촘촘하면 → `tooDenseParagraph`(D-141, 사용자 결정): `marked` 의 블록 단계가 나눈 인라인 글(문단·제목·표 칸·번호 목록 항목 글 …)마다 `\`·`` ` ``·`<`·`[` 수 × 그 길이 > **2³¹**(`MAX_MARKDOWN_MASKING_COST`) — `marked` 17.0.6 은 인라인으로 읽기 전에 이 글자에서 시작하는 일치마다 문단 전체를 새로 복사하므로(1 MiB 한 문단 `x \*` 는 plain `marked` 에서 약 21 초 — Node) 그 비용을 읽기 전에 선형으로 잰다; 46,340 자(√2³¹) 이하는 결코 거부되지 않고, 경계에서 마스킹은 Node 에서 약 0.05–0.3 초. 깊이 검사는 W14(F2)부터 이 검사가 `marked` 와 똑같이 따라가는 펜스 — 줄 첫 글자에서 열고, HTML 블록을 열 수 있는 줄(`<` 로 시작) 앞이며, 따라가지 못한 펜스 뒤가 아닌 것, `marked` 의 닫기 규칙(``` 뒤 `~`·`` ` ``·빈칸만) — 안의 줄은 재지 않는다. 그 밖의 펜스(들여쓴 것, 정보 문자열에 U+2028 이 있는 것 등) 안은 계속 재므로 상한은 그대로 안전하다. `marked` 처럼 CR·CRLF 도 줄 바꿈으로 본다(전에는 CR 뒤 줄을 재지 않았다). 변환한 문서의 노드 깊이가 FR-355 의 32 를 넘으면(HTML 로 쓴 중첩 — `<blockquote>` × 40 — 이나 15 단계 넘는 목록) 역시 `tooDeep`(F5 — 그런 문서는 어차피 저장되지 않는다). 깊은 중첩·`RangeError` 는 파서에 닿기 전에 거부되고, 그 밖의 모든 실패도 `markdownToDoc` 밖으로는 `MarkdownConversionError('invalid')` 로만 나간다(리뷰 R6 — 파싱도 `try` 안, 서식 → Markdown 실패는 서식 보기에 머문 채 알림).
    - **알려진 한계(사이클 2에서 기록)**: ① `@tiptap/markdown` 3.35.1 의 인라인 HTML 병합(`parseInlineTokens`)은 닫히지 않은 여는 태그마다 문단의 나머지 토큰을 훑고, 인라인 태그마다 떨어진 문서에서 따로 파싱한다 — 비용이 태그 수 × 문단 길이로 자라므로 위 500 한도로 묶었다(의존성 고정 — 고치지 않음). ② `marked` 17.0.6 의 인라인 렉서는 한 문단에 닫히지 않은 강조 구분자(`_`·`*`·`` ` ``·`~` 로 시작하는 단어)가 아주 많으면 제곱으로 느려진다(측정: `'_a '` × 10,000 = 30 KB 한 문단 약 4 초 — F-FU02-1 계획의 재측정 5.2 초). 서식에서 만든 글은 이 글자들이 이스케이프되어 이 경로는 타지 않고(같은 내용 왕복 약 0.1 초), 낱말 안 밑줄(`user_name`)도 선형이다 — 이 경로는 손으로 그런 문단을 쓰거나 붙여 넣은 사용자의 탭만 느리게 하고, 이 검사는 따로 막지 않는다. 그러나 **이스케이프가 공짜는 아니다**(D-141 — 리뷰 c2-R4 의 답): 이스케이프는 `\` 를 더하므로 그런 글자가 촘촘한 아주 긴 문단은 저장된 페이지라도 Markdown 보기를 여는 누구에게나 `marked` 의 마스킹 비용(위 `tooDenseParagraph`)이 된다 — 지금은 그 한도로 묶이고, 넘는 문단은 거부된다(문단을 빈 줄로 나누면 된다). D-141 이 남긴 것: 빈 줄 없이 이어지는, 열 수가 맞지 않는 표 모양 줄 쌍은 `marked` 의 블록 단계 자체가 제곱이고(출하 코드, jsdom: 40 KB plain 0.61 s, 변환기 `markdownTokens` 0.62 s — 변환기가 더하는 것은 없다, D-141 사이클 3; 사이클 1·2 는 약 3 배, 코드 스팬이 있으면 세제곱이었다; 저장된 페이지는 구분 행을 이스케이프하므로 붙여 넣거나 친 글에서만 — 잰 모양 가운데 plain `marked` 가 선형인 것은 변환기도 선형이다 — 구분 행 앞 제목 줄의 반복(표 `tokenize` 는 머리 줄과 구분 행이 표를 이룰 때만 그 표와 다음 줄을 확장에 넘긴다, D-141 사이클 2·3)과, D-143 부터 번호 목록이 머리 줄을 가져간 표 모양 쌍 뒤 `$$` 줄의 반복(D-141 ⑦ — 204,800 자 `markdownTokens` 1.57 s → 74 ms, plain `marked` 39 ms; 그 전에는 `marked` 의 문단 규칙이 `$$` 문단마다 행을 글 끝까지 맞췄다); plain `marked` 가 선형인 모든 모양을 잰 것은 아니다; 원래 `tokenize` 가 나머지를 다시 읽으며 남긴 흔적 — 삼킨 줄·잘린 글·빠진 링크 정의 — 은 재현하지 않고 plain `marked` 처럼 읽는다), 중첩 강조는 마스킹 비용을 깊이만큼 곱하며, 한도는 문단마다라 그 합은 묶지 않는다; 확장이 직접 읽는 표(코드 스팬 `|`)를 빈 줄 없이 끝낸 제목·인용·목록·펜스·구분선·들여쓴 코드·HTML 줄이 표에 삼켜지던 `@tiptap/extension-table` 3.35.1 의 동작(D-141 남은 한계 ⑤ — 붙여 넣거나 친 글에서만, 저장된 페이지는 표 뒤에 빈 줄)은 **D-144 에서 풀렸다**: 읽기 변환기가 확장에 넘기는 helper 가 표 토큰의 끝 줄바꿈 하나를 빼, 확장이 표 원문을 표 자신의 줄 수로 센다 — 그 줄은 plain `marked` 가 표 뒤에서 읽듯 제 블록이고(인용·목록은 게으른 이어짐 줄까지, 펜스는 닫는 줄까지), 공백만 있는 줄은 빈 줄로 읽힌다; 그 밖의 읽기는 토큰까지 그대로다. 확장의 코드 스팬 이스케이프는 한 줄 안에서 백틱 묶음 수 × 줄 길이다(plain `marked` 의 같은 줄 읽기와 같은 차수 — D-141 남은 한계 ⑥). ③ 깊이 검사는 코드를 파싱하지 않으므로, 위에서 말한 따라가는 펜스 밖에서는(들여쓴 펜스, HTML 블록 뒤의 펜스 등) 코드 안이라도 `>` 33개로 시작하는 줄이나 66칸 넘게 들여 쓴 목록 모양 줄은 `tooDeep` 로 거부된다(상한을 안전하게 지키는 대가). 그래서 Markdown 보기에는 "Markdown 편집 취소"가 있다(W14, F2 Queen 결정) — 열기 전의 서식 문서·되돌리기 기록·저장 안 함 상태로 돌아가고 아무것도 반영하지 않으므로, 평탄화 경고 뒤 한도에 걸린 글이라도 고치지 않고 나올 수 있다.
    - **`marked` 내부에 기대는 것(업그레이드 민감 — F-FU02-1 리뷰 c4-R5, D-143·D-144)**: 읽기 변환기는 `marked` 17.0.6 의 문서화되지 않은 동작에 기댄다 — `formsTable`(Lexer 생성자가 `options.tokenizer`·`tokenizer.lexer` 를 적음, 인스턴스의 `inlineTokens` 재정의, `Lexer.rules.block.gfm.table`), D-143 의 `READER_PARAGRAPH_RULE`(`marked` 자신의 GFM 문단·표 규칙 원문에서 만든다 — 모양이 다르면 `null` 이라 `marked` 의 규칙으로 읽고 ⑦ 은 다시 제곱), D-144 의 `countedTableLines`(`@tiptap/extension-table` 3.35.1 이 표 토큰의 줄 수를 세는 방식). `marked` 나 `@tiptap/markdown`(그리고 `@tiptap/*`)을 올리면 `wiki-markdown.test.ts` 의 F-FU02-1·D-143·D-144 차분·선형 시험을 다시 돌린다(자세히는 decision-log D-143·D-144).
    - **뺀 주소 수(리뷰 R4)**: 링크는 같은 거부 주소를 단 인라인 노드 한 줄기에 하나(`[**a** b](javascript:x)` 는 한 번), 그림은 하나씩, 그리고 Markdown 안 HTML 의 `<a href>`·`<img src>` 를 스키마 해석 규칙이 거부한 것도 센다 — 읽기 전용 `MarkdownManager` 의 링크·그림 확장이 `parseHTML` 규칙의 `getAttrs` 가 false 를 낸 횟수를 센다(받아들이고 거부하는 것은 그대로). 적대적 HTML(`<script>`·`<iframe>`·`onerror`·`style`)은 허용 노드·마크·속성만 남는다는 변환기 테스트가 있다(리뷰 R7 — 의존성을 올려 HTML 경로가 바뀌면 잡힌다).
    - **접근성(리뷰 R5)**: 올리는 중의 전환 단추는 `disabled` 가 아니라 `aria-disabled`(초점은 받고 누르면 아무 일도 없음)이고, 이유는 늘 있는 설명(`aria-describedby` — 평소엔 무엇을 하는 단추인지, 올리는 중엔 왜 못 쓰는지)으로 읽힌다. 변환 실패 이유는 입력란의 `error`(Mantine 이 `aria-describedby` 로 잇는다, 처음 한 번 `role="alert"` 로 알림)다.
    - **픽스처**: `JSON`·`c_cpp`·`ts` 펜스, 링크 둘(외부·위키 파일 내려받기)과 `javascript:` 링크 하나, 위키 그림 하나를 담은 Markdown 을 편집기에 넣어(`markdownToDoc` → `replaceDocument`) `getJSON()` 한 문서(`markdown-fences-links-image`)를 §3.5 공유 픽스처 끝에 더했다(기존 문서는 글자 그대로). 서버 검증기가 거부 없이 같은 정규형으로 왕복한다(AC-374).
- **번들**: TipTap 은 위키 경로 청크에만. 메인 진입 청크 증가 목표 < 5 KB gzip, 위키 청크 크기는 current-status 에(W10 이 `npm run build` 로 잰다 — 지금 수치 없음).
- **i18n·접근성**: 새 네임스페이스 `wiki`(ko 기본·en), `nav.items.wiki`, 새 오류 코드의 `apiErrors` ko/en. 핵심 동작은 모두 키보드로, 화면 전환 때 h1 으로 초점. axe serious/critical 0(트리·보기·편집기(도구 모음·표 포함)·휴지통, ko 다크·en 라이트).

## 4. 대안

| 대안 | 기각 이유 |
|---|---|
| 정화한 HTML 로 저장 | 서버 정화기(OWASP Java HTML Sanitizer, Apache-2.0 — 새 의존성, 과거에 Guava 를 끌어왔다는 점은 확인 필요)의 정책이 HTML 표면 전체를 덮어야 하고, HTML 로 그리려면 클라이언트 정화기(DOMPurify)도 필요하다. colspan/rowspan 은 왕복되지만 XSS 방어가 TipTap 스키마와 맞춰야 하는 정화기 설정 두 벌에 기댄다 — 공격면과 의존성만 늘고 JSON 보다 나은 점이 없다 |
| Markdown(GFM)으로 저장 | 읽기·비교는 쉽지만 병합 셀·밑줄·이미지 속성·인라인 글 밖의 셀 내용을 담지 못한다 — 병합이 있는 Excel 붙여넣기가 저장 때 깨진다. Markdown 안의 원시 HTML 은 어차피 정화기가 필요하다. Markdown 은 파생 보기·편집 방식으로만 둔다 |
| 본문을 보통의 `@RequestBody` JSON 변환기로 | 전역 상한(토큰 20,000·깊이 32·문자열 64 Ki)에 막힌다. 전역으로 올리면 P8-T09·P8-T21 의 힙 보호(D-099)가 풀리고, JSON 문자열 필드 하나로 보내도 64 Ki 문자열 상한에 걸린다 → 오퍼레이션 하나만 전용 상한 스트리밍 판독 |
| `attachments` 를 고쳐(`task_id` NULL 허용 + `wiki_page_id`) 함께 쓰기 | 출하되어 많이 시험된 테이블의 불변식·질의(Task 당 개수·댓글 FK·활동 이력)가 바뀐다. attachment 가 소유하는 따로 된 `wiki_files` 는 V8 의 뜻을 지키면서 고아 정리가 한 모듈 안에서 모든 키를 보게 한다 |
| wiki 가 `wiki_files` 를 소유하고 attachment 파이프라인을 직접 쓰기 | `FileStorage` 는 `attachment.application` 의 포트이고 AR-06 은 다른 모듈의 포트 사용을 막는다. 고아 정리가 위키 키를 알려면 SPI 도 더 필요하다 → 이미 있는 `CommentAttachmentTarget` 식 위임 |
| 페이지와 하위 트리를 바로 물리 삭제 | 단순하지만 되돌릴 수 없고 개정 이력도 없다 → 휴지통·복원, 영구 삭제는 ADMIN/OWNER |
| Mantine `Tree` 또는 DnD 라이브러리(`@dnd-kit/core`, MIT) | Mantine 9.7.3 `Tree` 는 HTML5 끌어 놓기(`onDragDrop`·`allowDrop`)는 있지만 APG 의 Home/End·aria-level/setsize/posinset 과 키보드 이동이 없다(§3.10) — 빠진 것을 덧대느니 직접 만들고, 끌기는 보드의 포인터 방식(D-067)과 맞춘다. `@dnd-kit` 은 승인되지 않은 의존성을 하나 더 들이고, 보드가 이미 의존성 없는 포인터 끌기 방식을 보여 준다(D-067) |
| 성긴 BIGINT 순서(Task 처럼 — V5) | 2,000 페이지 상한과 워크스페이스 단위 잠금이면 빽빽한 다시 매기기가 싸고 결정적이다. 나중에 성긴 순서로 바꿔도 API 는 그대로다 |
| 자동 저장 | 낙관적 잠금과 겹치면 충돌 소음과 부분 저장이 계속 생긴다 → 명시적 저장 + 저장 안 한 변경 경고 |
| 개정 이력을 지금 | 테이블·엔드포인트 묶음·보존 한도·비교 화면 — 카드가 대략 둘 더. 미룬다 — V10 이 나중 추가를 막지 않는다(§7) |

## 5. 장점과 단점

| 장점 | 단점 |
|---|---|
| 저장된 본문이 허용 목록을 지난 정규형 JSON 뿐이고 HTML 로 그리지 않는다 — 정화기 의존성이 없다 | 허용 목록이 스키마와 함께 움직여야 한다 — 노드를 더할 때마다 서버 표·클라이언트 스키마·계약 설명·시험 벡터를 함께 고친다(`content_schema`) |
| 전역 JSON 상한(힙 보호)을 건드리지 않고 큰 문서를 받는다, 메모리는 문서 크기에 비례 | 본문 엔드포인트 하나에 전용 판독기가 생긴다 — 오류 순서·응답 모양을 따로 시험해야 한다 |
| 파일 규칙(판별·정규화·헤더·롤백)이 attachment 한 곳에 남고 attachment 의 의존이 늘지 않는다 | 공유 지점 둘(multipart 관문·고아 정리 키)을 빠뜨리면 업로드가 415 이거나 정리가 위키 파일을 지운다 — W7 한 카드에 묶었다 |
| 워크스페이스 행 잠금 하나로 트리 불변식(순환·깊이·2,000·순서)이 직렬화된다 | 같은 워크스페이스의 구성원·팀 작업과 잠깐 직렬화된다 |
| 휴지통으로 실수를 되돌릴 수 있다 | 개정 이력이 없어 저장한 본문의 옛 판은 되살릴 수 없다(범위 밖 — §7) |
| 새 화면이 기존 공용 부품(충돌 대화상자·접근 불가 화면·업로드 오류 문구)을 쓴다 | TipTap·ProseMirror 가 큰 청크를 더한다(지연 로딩으로 위키 경로에만 — 크기 미측정) |

## 6. 보안 및 운영 영향

- **저장형 XSS(HIGH)**: 실패하면 닫히는 서버 검증(허용 목록·href/src 규칙), HTML 렌더링 금지(테스트가 강제), 서버·클라이언트 공유 시험 벡터, 붙여넣은 HTML 의 스키마 축소, 새 보안 테스트마다 가드 깨뜨려 보기(CLAUDE.md §5), W14 의 위키 보안 검토(XSS·링크 스킴·붙여넣은 HTML·파일 참조·권한·업로드 — 열린 CRITICAL/HIGH 0 이 게이트, AC-376).
- **데이터 손실(HIGH)**: 고아 파일 정리(P8-T22)는 활성 키를 `attachments` 에서만 읽는다. 위키 파일을 처음 저장하는 카드(W7)가 같은 변경에서 `ActiveStorageKeys.activeAmong`·`hasAnyRow` 를 `wiki_files` 까지 넓히고, 정리를 켠 상태(드라이런 끔)에서 위키 파일이 남고 진짜 고아만 지워짐을 시험한다(AC-366).
- **권한**: 모든 위키 요청에서 서버가 워크스페이스 구성원·역할·페이지 상태를 본다. 위키 파일의 접근 경계는 내려받기·미리보기 때의 이 검사다 — 본문의 파일 참조 판정(§3.7)은 무결성 규칙이고, 리다이렉트하는 외부 링크까지 막지는 못한다. UUID 를 알아도 다른 워크스페이스는 404(무작위 ID 와 같은 본문), 제목이 새지 않는다(AC-356). CSRF 는 헤더로만(multipart `_csrf` 필드 무시 — D-012a).
- **로그·감사**: 감사 로그에 제목·본문을 넣지 않는다. 파일 내용·본문은 애플리케이션 로그에 남기지 않는다(CLAUDE.md §5, ADR-008 §6 과 같다).
- **자원**: 본문 요청은 1 MiB + 1 바이트까지만 읽고 트리를 만들지 않는다. 트리 목록은 한 문장. 업로드는 Task 첨부와 같은 레이트 리밋 키를 나눠 쓴다.
- **백업·디스크**: 위키 파일도 attachment 의 `FileStorage`(`TASKFLOW_STORAGE_DIR`)에 들어가므로 백업·정합성 점검 범위는 ADR-008 §6 과 같다. 워크스페이스 용량 할당량은 Task·댓글 첨부와 한 용량이다(§3.8 — 카드 W7 Queen 결정, D-092). 악성 파일 검사는 Task 첨부와 같은 위치(ADR-008 §3.10 — 범위 밖).
- **마이그레이션 순서(MEDIUM)**: V10(위키)이 모든 DB 에 V11(WBS)보다 먼저 닿아야 한다(§3.2). 내부망 배포에도 V11 이 먼저 들어가지 않게 Queen 이 합치는 순서를 지킨다.

## 7. 변경 시 마이그레이션 영향

| 변경 | 영향 |
|---|---|
| 개정 이력·비교·옛 판 복원 | 새 테이블(계획 이름 `wiki_page_revisions`)을 V12 이후 마이그레이션으로, 저장 경로에 판 기록, 보존 한도, 엔드포인트 묶음, 비교 화면. `wiki_pages` 는 그대로 |
| 노드·마크 추가(체크박스 목록·구문 강조 등) | 허용 목록 표 + `content_schema` 올림 + 계약 `WikiDocument` 설명 + 클라이언트 스키마 + 시험 벡터. 옛 문서는 그대로 읽히거나 변환 작업 |
| 전체 텍스트 검색 | JSON 에서 뽑은 텍스트 컬럼을 나중 마이그레이션으로 더하고 채운다 |
| 성긴 순서 | `position` 의 뜻만 바뀐다 — API(`afterPageId`)는 그대로 |
| 페이지 단위 권한·공유 | 새 테이블과 판정 — 지금의 "비구성원 404" 규칙은 그대로 둔다 |
| 자동 영구 삭제(N일) | 스케줄 작업(D-032 방식) + 설정값. 스키마 변경 없음(`deleted_at` 이 있다) |
| 저장소를 오브젝트 스토리지로 | ADR-008 §7 과 같다 — `wiki_files` 도 같은 키 형식 |

## 8. 구현 시 확인할 항목

- [x] (W1) 결정 D-123~D-127, 이 ADR, FR-349~366·NFR-224~233·AC-352~377, 구현 계획 §5H, `architecture-overview.md` 의 wiki 모듈 — AC-352.
- [x] (W2) 계약 15 오퍼레이션(`planned`·phase 9)·스키마·오류 코드 둘, redocly·계약 테스트·웹 typecheck/test 통과 — AC-353. README §2.2 multipart 예외에 위키 업로드 경로.
- [x] (W3) V10 이 빈 MariaDB 에 적용되고 제약(다른 워크스페이스 부모 FK 1452·`parent_id <> id`·휴지통 세 컬럼 함께 NULL·`JSON_VALID`·1,048,576 바이트·`wiki_files` 같은 워크스페이스)이 시험된다 — AC-354. ArchUnit 에 wiki 허용 목록, ADR-001 §3.3·ADR-002 같은 줄 — AC-355. 지금 스키마를 박아 둔 테스트·목록(`MigrationHistoryTest`·`SchemaSnapshotTest`·대표 시드의 테이블 목록)과 CLAUDE.md §2 모듈 목록을 V10·wiki 에 맞췄다.
- [x] (W4) 비구성원 404 동일 응답(구현된 모든 위키 엔드포인트) — AC-356. 순서·다시 매기기·이름 409 — AC-357. 이동 422/409 와 동시 순환 경쟁 — AC-358. 2,001 번째 페이지 422 — AC-359. 목록 SQL 문장 수(N+1 없음).
- [x] (W5) 휴지통·복원 대체 위치·영구 삭제 잎부터·다른 묶음 루트로·감사 행 — AC-360. 역할 표와 가드 깨뜨려 보기 — AC-361.
- [x] (W6) 본문 409·413(상한 + 1 바이트만 읽음)·415·CSRF 403·휴지통 404 — AC-362. 허용 목록(§3.5 표대로)·href 벡터·위키 파일 경로 벡터(퍼센트 인코딩한 점 조각 포함)·JSON 중첩 경계·정규형 왕복·가드 깨뜨려 보기 — AC-363. 두 형식의 파일 참조 422·이미 있던 참조 유지·409 가 422 보다 먼저 — AC-364. `WikiFileQueryService` 와 최소 `wiki_files` 읽기 어댑터.
- [x] (W7) ADR-008 §8 을 옮긴 업로드·미리보기·내려받기 시험 — AC-365. 고아 정리가 위키 파일을 지키는 시험 — AC-366. 파일 있는 묶음 영구 삭제(롤백 포함)·multipart 관문 — AC-367. 위키 업로드 경로의 multipart 오류 순서(README §2.2 예외)를 테스트로 고정. W6 의 읽기 어댑터를 `JdbcWikiFileRepository` 로 넓혔다. ADR-008 에 노트.
- [ ] (W8~W13) 화면 AC-368~374(트리 APG·이동·편집기·HTML 렌더링 금지·붙여넣기·파일·Markdown). W10 이 패키지 버전·라이선스를 D-002 에, 청크 크기를 current-status 에 적었고, 클라이언트 스키마 직렬화 픽스처가 서버 허용 목록과 맞음을 확인한 뒤 §3.5 의 PROVISIONAL 표시를 지웠다(AC-371). 붙여넣기(W11)·Markdown(W13)에서 만든 문서도 §3.5 의 클라이언트 정규화를 거쳐 서버 검증기를 거부 없이 지난다(AC-372·AC-374).
- [x] (W14) E2E 두 프로젝트·axe 0 — AC-375. 전체 게이트·15 오퍼레이션 `implemented`·보안 검토 CRITICAL/HIGH 0 — AC-376. 문서 마무리 — AC-377(P-12 태그 점검은 API·DB·UNIT·UI·E2E·CONTRACT 수준의 위키 AC 만, AC-352·376·377 은 문서·게이트 확인으로 검증). 사람의 실제 Excel 붙여넣기 확인은 열린 확인 항목으로 남긴다.

## 9. 요구사항 ID 대응표 (umbrella → 저장소)

umbrella `T-20261124-085218-793a` 의 요구사항 산출물(저장소 밖)이 쓴 ID 와 저장소 문서의 ID. 뒤 카드는 어느 쪽을 인용해도 된다 — 같은 요구다. 저장소 ID 는 요구사항 §0 의 블록 규칙 예외로 마지막 번호 다음부터 연속으로 매겼다(D-123).

**기능(FR)** — `requirements-v1.md` §5.19

| umbrella | 저장소 | 요지 |
|---|---|---|
| FR-W01 | FR-349 | 워크스페이스마다 위키, 내비 항목, 경로 셋, 지연 로딩 |
| FR-W02 | FR-350 | 페이지 모델·평평한 목록 한 쿼리 |
| FR-W03 | FR-351 | 페이지 만들기(루트·자식·`afterPageId`) |
| FR-W04 | FR-352 | 이름 바꾸기(`version`) |
| FR-W05 | FR-353 | 이동·판정·워크스페이스 단위 직렬화 |
| FR-W06 | FR-354 | 휴지통·복원·영구 삭제 |
| FR-W07 | FR-355 | 한도 |
| FR-W08 | FR-356 | 페이지 보기 |
| FR-W09 | FR-357 | 서식 편집(TipTap)·입력 규칙·단축키 |
| FR-W10 | FR-358 | 명시적 저장·409·저장 안 한 변경 |
| FR-W11 | FR-359 | Markdown 원문 모드 |
| FR-W12 | FR-360 | Excel·TSV 붙여넣기 |
| FR-W13 | FR-361 | 편집기 안 파일 업로드·삽입 |
| FR-W14 | FR-362 | 페이지 파일 패널 |
| FR-W15 | FR-363 | 파일 저장·권한(ADR-008 재사용) |
| FR-W16 | FR-364 | 역할 |
| FR-W17 | FR-365 | 감사 로그 |
| FR-W18 | FR-366 | 접근 가능한 트리(APG)·이동 수단 |

**비기능(NFR)** — `requirements-v1.md` §6.13

| umbrella | 저장소 | 요지 |
|---|---|---|
| NFR-W01 | NFR-224 | 보안(허용 목록·href/src·파일 참조·HTML 렌더링 금지) |
| NFR-W02 | NFR-225 | i18n |
| NFR-W03 | NFR-226 | 두 색 스킴·axe |
| NFR-W04 | NFR-227 | 자원 한도(상한 스트리밍·한 쿼리 목록) |
| NFR-W05 | NFR-228 | 번들 |
| NFR-W06 | NFR-229 | 의존성(정확한 버전·실측) |
| NFR-W07 | NFR-230 | 아키텍처(모듈·허용 목록) |
| NFR-W08 | NFR-231 | 마이그레이션 V10 |
| NFR-W09 | NFR-232 | 키보드 |
| NFR-W10 | NFR-233 | 계약 우선 |

**수용 기준(AC)** — `acceptance-criteria.md` F19

| umbrella | 저장소 | 카드 | umbrella | 저장소 | 카드 |
|---|---|---|---|---|---|
| AC-W01 | AC-352 | W1 | AC-W14 | AC-365 | W7 |
| AC-W02 | AC-353 | W2 | AC-W15 | AC-366 | W7 |
| AC-W03 | AC-354 | W3 | AC-W16 | AC-367 | W7 |
| AC-W04 | AC-355 | W3 | AC-W17 | AC-368 | W8 |
| AC-W05 | AC-356 | W4 | AC-W18 | AC-369 | W9 |
| AC-W06 | AC-357 | W4 | AC-W19 | AC-370 | W10 |
| AC-W07 | AC-358 | W4 | AC-W20 | AC-371 | W10 |
| AC-W08 | AC-359 | W4 | AC-W21 | AC-372 | W11 |
| AC-W09 | AC-360 | W5 | AC-W22 | AC-373 | W12 |
| AC-W10 | AC-361 | W5 | AC-W23 | AC-374 | W13 |
| AC-W11 | AC-362 | W6 | AC-W24 | AC-375 | W14 |
| AC-W12 | AC-363 | W6 | AC-W25 | AC-376 | W14 |
| AC-W13 | AC-364 | W6 | AC-W26 | AC-377 | W14 |
