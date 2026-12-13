# TaskFlow 수용 기준 (Acceptance Criteria)

| 항목 | 내용 |
|---|---|
| 작업 ID | P0-T02 (product-analyst) |
| 작성일 | 2026-10-25 |
| 상태 | P0-T08 반영(2026-10-25) — P0-T07 일관성 검토(B-01~B-33)·D-047~D-050 반영본, Queen 검토 대상. testing-strategy(P0-T06)가 AC ID 를 테스트 ID 로 매핑한다. 바뀐 ID 는 `requirements-v1.md` §11 |
| 짝 문서 | `requirements-v1.md`(FR·NFR·오류 코드 §4.2·권한 §4.1·가정 A-xx), `user-stories.md`(US-xxx) |

> 형식: **Given**(전제) / **When**(동작) / **Then**(관찰 가능한 결과: HTTP 상태·오류 코드·DB 상태·화면 표시).
> ID 블록: 핵심 기능 n 마다 `AC-((n-1)×20+1)` ~ `AC-(n×20)` (FR 과 같은 범위). ID 는 재사용·재번호하지 않는다.
> 머리줄: `US` · 우선순위 · Phase · 검증 수준(API = Testcontainers MariaDB 통합 테스트, DB = 마이그레이션·제약 테스트, UI = 컴포넌트 테스트, E2E = Playwright, UNIT = 단위 테스트).
> **필수 시나리오 #n** = 원본 §12 필수 테스트 시나리오 번호. **E2E #n** = 원본 §12 E2E 필수 흐름 번호.
> 오류 코드는 계약 `contracts/openapi.yaml` 의 `ErrorCode` enum 이름을 그대로 쓰고, 함께 적은 HTTP 상태는 계약 `ErrorCode` 표의 상태와 같다(정본은 계약 — 2026-10-25 최종 계약 `ErrorCode` 54개와 대조, `requirements-v1.md` §4.2). 성공 상태 코드(200/201/204)·경로·속성 이름도 계약이 정본이며, 계약이 바뀌면 AC 를 함께 고친다.
> 폐기한 AC 는 머리줄에 `폐기(사유)` 를 적고 Given/When/Then 을 두지 않는다(ID 재사용 금지 — AC-012).

## 0. 공통 기준 데이터와 규칙

**기준 데이터(fixture)** — 별도 언급이 없으면 이 상태에서 시작한다.

| 이름 | 설명 |
|---|---|
| `W1` | TEAM 워크스페이스. `owner1`=OWNER, `admin1`=ADMIN, `manager1`·`pmember1`·`viewer1`·`wsmember2`=MEMBER |
| `W2` | TEAM 워크스페이스. `outsider`=OWNER (W1 비구성원) |
| `P1` | W1 의 프로젝트. 명시적 구성원: `manager1`=MANAGER, `pmember1`=MEMBER, `viewer1`=VIEWER. `wsmember2`·`owner1`·`admin1` 은 구성원 행 없음 |
| `P2` | W1 의 다른 프로젝트. `manager1`=MANAGER 만 |
| `P3` | W2 의 프로젝트. `outsider`=MANAGER |
| `T1` | P1 의 최상위 Task, 상태 "할 일"(NOT_STARTED), `version=0`, 담당자 없음 |
| `T2` | P1 의 다른 최상위 Task(활성) |
| `T8` | P1 의 **보관된** Task — 구성원 제거·역할 강등의 연쇄 처리가 보관된 Task 에도 적용되는지 확인용(D-041 P-03) |
| `reviewer` | P1 의 USER 유형 사용자 정의 필드(`fieldKey=reviewer`, Phase 4 부터) — 구성원 제거 시 그 사람을 가리키는 값 삭제 확인용 |
| `PW-x` | 사용자 x 의 PERSONAL 워크스페이스, 그 기본 프로젝트 `PP-x`(x 가 소유자·명시적 MANAGER) |
| 시계 | 고정 `2026-10-25T03:00:00Z`(= Asia/Seoul 2026-10-25 12:00). 사용자 시간대 기본 `Asia/Seoul` |

**공통 규칙**
- 모든 비안전 요청(POST·PATCH·PUT·DELETE)은 유효한 CSRF 토큰과 세션을 가진다(AC-305·AC-307 은 예외로 일부러 뺀다).
- "변화 없음" = 같은 리소스를 다시 조회했을 때 `version` 과 값이 요청 전과 같다.
- `version` 을 받는 요청(계약 README §5 — PATCH·PUT·상태/일정 변경·보관/복원, 계정 설정·구성원 역할 변경·팀 수정·전환 규칙 교체)은 별도 언급이 없으면 그 리소스의 최신 `version` 을 함께 보낸다(D-009, D-041 C-01).
- 활동 이력 단언은 Phase 3~5 에서는 저장된 행(`task_activities`)으로, Phase 6 부터는 `GET /tasks/{taskId}/activities` 로도 확인한다. 이름은 계약 `TaskActivity`(`type`·`field`·`oldValue`·`newValue`·`cause`·`actor`)를 쓴다.
- "404 동일 응답" = 무작위 UUID 로 같은 요청을 보냈을 때와 `status`·`code`·`title` 이 같고 본문에 대상 리소스 정보가 없다(`traceId`·`instance` 는 비교에서 제외).
- 모든 오류 응답은 `Content-Type: application/problem+json` 이고 `traceId` 가 있다(NFR-182).

---

## F1 개인 및 팀 워크스페이스 (AC-001~020)

- **AC-001** · US-001 · P0 · Ph2 · API
  - Given 처음 보는 이메일 / When 가입(`POST /auth/register`, locale `ko`) 후 `GET /workspaces`
  - Then `type=PERSONAL` 워크스페이스가 정확히 1개, 내 역할 `OWNER` · 그 안에 프로젝트 1개("내 할 일") · 그 프로젝트의 상태 4개(카테고리 `NOT_STARTED`·`IN_PROGRESS`·`DONE`·`CANCELLED`, 기본 상태는 `NOT_STARTED` 인 "할 일"/"To Do") · 가입이 실패(예: 강제 예외)하면 사용자·워크스페이스·프로젝트 어느 것도 남지 않는다
- **AC-002** · US-001 · P0 · Ph2 · API
  - Given `PW-owner1` / When owner1 이 다른 사용자를 PW-owner1 구성원으로 추가 · `DELETE /workspaces/PW-owner1`
  - Then 422 `PERSONAL_WORKSPACE_RESTRICTED`(구성원 수 1 그대로) · 405 `METHOD_NOT_ALLOWED`(워크스페이스 삭제 오퍼레이션 없음, 워크스페이스 그대로)
- **AC-003** · US-002 · P0 · Ph2 · API+E2E · **E2E #3**
  - Given 로그인한 사용자 / When `POST /workspaces {name:"디자인팀"}`
  - Then 201, `type=TEAM`, 생성자 역할 `OWNER` · `GET /workspaces` 에 포함 · 화면(SCR-06): 목록에 즉시 나타나고 저장 성공 토스트
- **AC-004** · US-002 · P0 · Ph2 · API+UI
  - Given 로그인한 사용자 / When 이름이 빈 문자열·공백만·101자인 생성 요청
  - Then 400 `VALIDATION_FAILED`, `fieldErrors[0].field="name"` · 화면은 이름 입력 아래 오류 표시, 입력값 유지
- **AC-005** · US-003 · P0 · Ph2 · API
  - Given W1 의 `admin1`, 주입된 시계 / When 가입된 사용자 `newbie@example.com` 을 MEMBER 로 추가 → 같은 요청 반복 → 미가입 `ghost@example.com` 추가 → (별도) admin1 이 10분 안에 구성원 추가 요청을 31번 보냄
  - Then 순서대로 201(newbie 의 `GET /workspaces` 에 W1 포함) → 409 `MEMBER_ALREADY_EXISTS` → 422 `USER_NOT_REGISTERED` · 추가·역할 변경은 감사 로그에 1행씩 남는다 · 31번째 요청은 429 `RATE_LIMITED` + `Retry-After`(양의 정수 초) — `member-add:actor` 30회/10분(D-047, 가입 여부 노출 완화)
- **AC-006** · US-003 · P0 · Ph2 · API+UI
  - Given W1 의 `member`(예: pmember1) / When 구성원 추가·역할 변경·이름 수정 요청
  - Then 403 `ACCESS_DENIED`, 변화 없음 · 화면: MEMBER 에게는 관리 버튼이 보이지 않는다
- **AC-007** · US-003 · P0 · Ph2 · API
  - Given OWNER 가 owner1 한 명인 W1 / When owner1 이 자신을 ADMIN 으로 강등·자신을 제거 · admin1 이 다른 사용자를 OWNER 로 지정 · owner1 이 옛 `version` 으로 admin1 의 역할 변경 — 역할 변경 요청은 대상 구성원 행의 `version` 포함
  - Then 강등·제거는 422 `LAST_OWNER_REQUIRED` · 지정은 403 `ACCESS_DENIED` · 옛 `version` 은 409 `VERSION_CONFLICT`(`currentVersion` 포함, D-041 C-01) · 모두 변화 없음 · owner1 이 admin1 을 OWNER 로 지정한 뒤에는 owner1 강등 200
- **AC-008** · US-004 · P0 · Ph3/4 · API
  - Given pmember1 이 P1 에서 T1 담당자·T2 참여자·보관된 T8 담당자이고, T2 의 `reviewer`(USER 필드) 값이 pmember1(Phase 4 부터), pmember1 은 W1 의 팀 "백엔드" 구성원 / When owner1 이 `DELETE /workspaces/W1/members/<pmember1>` · owner1 이 P1 소유자인 manager1 을 W1 에서 제거
  - Then pmember1 제거: 204 · T1·T8 `assigneeId=null`(보관된 Task 포함), T2 참여자 목록에 pmember1 없음, T2 의 `reviewer` 값 삭제, P1 멤버십·팀 "백엔드" 구성원 행·W1 멤버십 없음(한 트랜잭션 — D-041 P-03) · 바뀐 Task(T1·T2·T8)마다 `version` 이 증가하고 활동 이력 `cause=MEMBER_REMOVED`·`actor`=owner1 · 감사 로그에 제거 기록 · 이후 pmember1 의 `GET /projects/P1`·`GET /tasks/T1`·`GET /workspaces/W1` → 404 · manager1 제거: 422 `PROJECT_OWNER_NOT_MANAGER`, 변화 없음(먼저 소유권 이전 — AC-035)
- **AC-009** · US-004 · P0 · Ph3 · API
  - Given AC-008 과 같음 / When 제거 처리 도중 마지막 단계(워크스페이스 멤버십 삭제)에서 예외가 나도록 주입
  - Then 오류 응답, 담당·참여·USER 필드 값·프로젝트/팀/워크스페이스 멤버십·활동 이력 모두 요청 전과 같다(부분 반영 없음)
- **AC-010** · US-005 · P0 · Ph2 · API · (필수 시나리오 #1 보조)
  - Given `outsider` / When `GET /workspaces/W1`, `GET /workspaces/W1/members`
  - Then 404 `RESOURCE_NOT_FOUND`(404 동일 응답) · outsider 의 `GET /workspaces` 에 W1 없음
- **AC-011** · US-006 · P1 · Ph3 · API
  - Given admin1 이 팀 "백엔드"(구성원 wsmember2)를 만듦 / When wsmember2 가 `GET /projects/P1` · 팀 구성원으로 W1 비구성원 outsider 추가 · 프로젝트 생성·수정에 W2 의 팀 ID 지정
  - Then 404 — 팀 소속은 프로젝트 접근 권한을 주지 않는다 · 422 `NOT_WORKSPACE_MEMBER` · 422 `TEAM_NOT_IN_WORKSPACE`
- **AC-012** · US-007 · 폐기(D-018a) — 워크스페이스 보관·복원 기준. 워크스페이스 보관은 P2(범위 밖)라 계약에 오퍼레이션이 없다(FR-010·US-007 함께 폐기, ID 재사용 금지)
- **AC-013** · US-005 · P0 · Ph2 · UI+E2E
  - Given W1·W2 에 모두 속한 사용자 / When 워크스페이스 전환기에서 W2 선택 후 새로고침
  - Then URL 경로와 프로젝트 목록이 W2 기준으로 바뀌고 새로고침 후에도 W2 유지 · 키보드(Tab·Enter·화살표)만으로 전환 가능
- **AC-014** · US-003 · P0 · Ph2 · API+UI · (필수 시나리오 #9 보조)
  - Given W1(`version=0`) / When admin1 이 `PATCH /workspaces/W1 {name:"디자인본부", version:0}` · 같은 요청을 `version:0` 으로 다시 · 이름을 공백만으로
  - Then 200(`version=1`, 모든 구성원의 `GET /workspaces` 에 새 이름) · 409 `VERSION_CONFLICT`(`currentVersion=1`, 이름은 "디자인본부" 그대로 — 조용한 덮어쓰기 없음) · 400 `VALIDATION_FAILED`(field `name`) · 화면(SCR-06): 저장 성공 토스트, 충돌 시 충돌 대화상자 — Phase 2 에서 필수 시나리오 #9 를 시작하는 기준(Task 충돌은 AC-345, Phase 3)
- **AC-015** · US-002, US-003 · P0 · Ph2 · API
  - Given 소속 워크스페이스가 PERSONAL 포함 100개인 사용자 u100 · 99개인 사용자 u99 · 구성원이 1,000명인 TEAM 워크스페이스 W9(OWNER owner9)와 구성원 999명인 W7(OWNER owner7), W9·W7 의 비구성원인 가입 사용자 newbie / When u100 이 `POST /workspaces` · u99 가 `POST /workspaces` · owner9 이 newbie 를 W9 에 추가 · owner7 이 u100 을 W7 에 추가 · owner7 이 newbie 를 W7 에 추가
  - Then 422 `LIMIT_EXCEEDED`, 워크스페이스 미생성 · 201 · 422 `LIMIT_EXCEEDED`, W9 구성원 1,000 그대로 · 422 `LIMIT_EXCEEDED`(**추가되는** u100 의 소속 한도 — PERSONAL 포함, D-049), W7 그대로 · 201 — 페이지 없는 목록의 상한(D-048 A-23)
- **AC-016** · US-006 · P1 · Ph3 · API
  - Given W1 의 팀 "백엔드"(`version=0`), 팀이 이미 200개인 TEAM 워크스페이스 W8(OWNER owner8) / When admin1 이 `PATCH /teams/<백엔드> {name:"플랫폼", version:0}` → 같은 요청을 `version:0` 으로 다시 · owner8 이 W8 에 팀 생성 · admin1 이 `DELETE /teams/<백엔드>`
  - Then 200(`version=1`) → 409 `VERSION_CONFLICT`(`currentVersion=1`, D-041 C-01) · 422 `LIMIT_EXCEEDED`(팀 수 200 그대로 — D-048 A-23) · 405 `METHOD_NOT_ALLOWED`(팀 삭제·보관 오퍼레이션 없음 — D-044), 팀 그대로

## F2 프로젝트와 프로젝트 구성원 관리 (AC-021~040)

- **AC-021** · US-011 · P0 · Ph3 · API+E2E · **E2E #4**
  - Given W1 의 `wsmember2` / When `POST /projects {workspaceId:W1, name:"모바일 앱", startDate:"2026-11-01", dueDate:"2026-12-31"}`
  - Then 201 · 응답 `status=ACTIVE`, `version=0` · 생성자가 명시적 `MANAGER`, 소유자 · 상태 4종 생성(기본 "할 일") · 화면: 프로젝트 상세로 이동
- **AC-022** · US-011 · P0 · Ph3 · API
  - Given `outsider` / When `POST /projects {workspaceId:W1, ...}`
  - Then 404 `RESOURCE_NOT_FOUND`, 프로젝트 생성 안 됨
- **AC-023** · US-011 · P0 · Ph3 · API+UI
  - Given 프로젝트 생성·수정 / When `startDate=2026-12-01`, `dueDate=2026-11-01`
  - Then 422 `INVALID_SCHEDULE`, 생성·변경 없음 · `startDate=dueDate` 는 201/200 · 화면은 날짜 입력 옆에 오류 표시
- **AC-024** · US-012 · P0 · Ph3 · API+E2E · **E2E #4**
  - Given P1 의 `manager1` / When wsmember2 를 MEMBER 로 추가 → 역할을 VIEWER 로 변경(구성원 행의 `version` 포함) → 같은 사람 다시 추가 → W1 비구성원 outsider 추가
  - Then 201(wsmember2 의 `GET /projects` 에 P1 포함) → 200(역할 VIEWER, 구성원 `version` +1) → 409 `MEMBER_ALREADY_EXISTS` → 422 `NOT_WORKSPACE_MEMBER` · 각 변경은 감사 로그에 남는다
- **AC-025** · US-012 · P0 · Ph3 · API
  - Given P1 의 `pmember1`·`viewer1` / When 구성원 추가·역할 변경·**다른 구성원**(예: wsmember2·manager1) 제거 요청
  - Then 403 `ACCESS_DENIED`, 변화 없음 (자기 자신의 탈퇴는 허용 — `requirements-v1.md` §4.1)
- **AC-026** · US-012 · P0 · Ph3 · API
  - Given P1 의 소유자이자 유일한 명시적 MANAGER 인 manager1, T1·보관된 T8 의 담당자 pmember1 / When (a) owner1 이 wsmember2 를 MANAGER 로 추가한 뒤 manager1(소유자)을 MEMBER 로 강등 (b) manager1 이 wsmember2(소유자 아닌 MANAGER)를 MEMBER 로 강등 (c) manager1 이 pmember1 을 VIEWER 로 변경 (d) (b) 이후 명시적 MANAGER 가 manager1 하나뿐인 상태에서 owner1 이 manager1 을 강등·제거 — 역할 변경 요청은 모두 구성원 행의 `version` 포함
  - Then (a) 422 `PROJECT_OWNER_NOT_MANAGER`, 변화 없음 · (b) 200 · (c) 200, T1·T8 `assigneeId=null`(보관된 Task 포함, 같은 트랜잭션), 두 Task 의 활동 이력 `field=ASSIGNEE`·`cause=ROLE_CHANGED`·`actor`=manager1 · (d) 강등·제거 모두 422 `PROJECT_OWNER_NOT_MANAGER`, 변화 없음 — 소유자는 항상 명시적 MANAGER 이므로(D-019b) 명시적 MANAGER 가 0명이 되는 일이 없고 별도 코드(옛 "마지막 MANAGER" 코드)는 없다
- **AC-027** · US-013 · P0 · Ph3/4 · API
  - Given pmember1 이 T1 담당자·T2 참여자·보관된 T8 담당자이고 T2 의 `reviewer`(USER 필드) 값이 pmember1(Phase 4 부터) / When manager1 이 `DELETE /projects/P1/members/<pmember1>` · P1 소유자인 manager1 이 자기 자신을 제거(탈퇴)
  - Then pmember1 제거: 204 · 한 트랜잭션으로 T1·T8 담당 해제(보관된 Task 포함)·T2 참여 삭제·T2 `reviewer` 값 삭제·멤버십 삭제(D-041 P-03) · 바뀐 Task 마다 `version` 증가·활동 이력 `cause=MEMBER_REMOVED`·`actor`=manager1 · 감사 로그에 제거 기록 · pmember1 의 `GET /projects/P1` → 404 · pmember1 의 W1 멤버십은 유지 · manager1 탈퇴: 422 `PROJECT_OWNER_NOT_MANAGER`, 변화 없음(먼저 소유권 이전 — AC-035)
- **AC-028** · US-014 · P0 · Ph3 · API · (필수 시나리오 #1 보조)
  - Given `wsmember2`(W1 MEMBER, P1 비구성원)와 `admin1`(W1 ADMIN, P1 구성원 행 없음) / When 각자 `GET /projects?workspaceId=W1`, `GET /projects/P1`, `PATCH /projects/P1`
  - Then wsmember2: 목록에 P1 없음, 상세·수정 404 · admin1: 목록에 P1 포함, 상세 200, 수정 200(암묵적 MANAGER)
- **AC-029** · US-015 · P0 · Ph3 · API
  - Given P1 의 manager1 / When `POST /projects/P1/archive {version}`
  - Then 200, `archivedAt` 설정 · `GET /projects` 기본 목록에서 제외, `archived=true` 목록에 포함 · 대시보드 집계에서 P1 Task 제외 · P1 에 Task 생성·T1 수정 → 409 `PROJECT_ARCHIVED` · `GET /projects/P1`·`GET /tasks/T1` 은 200 · 감사 로그 1행
- **AC-030** · US-015 · P0 · Ph3 · API
  - Given 보관된 P1 / When manager1 이 복원
  - Then 200, `archivedAt=null`, 기본 목록 복귀, Task 생성 201
- **AC-031** · US-015 · P0 · Ph3 · API+UI
  - Given P1 의 pmember1 / When 프로젝트 보관 요청
  - Then 403 `ACCESS_DENIED` · 화면: MEMBER·VIEWER 에게 보관 버튼이 없다
- **AC-032** · US-012 · P0 · Ph3 · API
  - Given `PP-owner1`(PERSONAL 워크스페이스 PW-owner1 의 프로젝트) / When owner1 이 다른 사용자(예: pmember1)를 PP-owner1 구성원으로 추가
  - Then 422 `PERSONAL_WORKSPACE_RESTRICTED`, 구성원 수 1 그대로 — PERSONAL 워크스페이스의 프로젝트는 소유자 1인만 구성원이다(FR-031, 계약 `addProjectMember`; 워크스페이스 쪽은 AC-002)
- **AC-033** · US-016 · P1 · Ph3 · API
  - Given 팀 "백엔드"(wsmember2, pmember1) / When manager1 이 팀을 P1 에 MEMBER 로 일괄 추가
  - Then 200, 결과 `added=1`(wsmember2), `skipped=1`(pmember1 기존 구성원), pmember1 역할은 그대로
- **AC-034** · US-012 · P0 · Ph3 · UI
  - Given P1 상세(SCR-08) / When viewer1·pmember1 으로 열람
  - Then "구성원 추가"·역할 변경·제거·설정 편집 컨트롤이 보이지 않는다 · manager1 에게는 보인다
- **AC-035** · US-011 · P0 · Ph3 · API+UI
  - Given P1(소유자 manager1, `version=v`), P1 의 MEMBER pmember1, 구성원 행이 없는 owner1(암묵적 MANAGER), 이어서 MANAGER 로 추가된 wsmember2 / When manager1 이 `PATCH /projects/P1 {ownerId:<pmember1>, version:v}` · `{ownerId:<owner1>, version:v}` · `{ownerId:<wsmember2>, version:v}` → 이전된 뒤 wsmember2 가 manager1 을 MEMBER 로 강등 → pmember1 이 `PATCH /projects/P1 {ownerId:<manager1>, version}`
  - Then 422 `PROJECT_OWNER_NOT_MANAGER` · 422 `PROJECT_OWNER_NOT_MANAGER`(새 소유자는 **명시적** MANAGER 여야 함) · 앞의 둘은 변화 없음 · 200, `ownerId=wsmember2`, `version=v+1`, manager1 의 역할은 MANAGER 그대로 → 200(이제 소유자가 아니므로 강등 가능) → 403 `ACCESS_DENIED`(MEMBER 는 프로젝트 수정 불가) · 화면(SCR-08): 소유자 선택지에는 명시적 MANAGER 만 나온다(D-019b)

## F3 Todo 및 Task 생성·수정·보관·복원 (AC-041~060)

- **AC-041** · US-021 · P0 · Ph3 · API+E2E · **E2E #2**
  - Given 로그인한 사용자의 `PP-x` 리스트 화면 / When 빠른 추가에 "우유 사기" 입력 후 Enter
  - Then `POST /projects/PP-x/tasks` 201 · 생성된 Task: 상태 = 기본 상태("할 일"), `priority=NONE`, `assigneeId`=본인, `version=0` · 목록 맨 위에 표시(기본 정렬 `createdAt,desc`) · 입력란이 비워지고 포커스 유지
- **AC-042** · US-021 · P0 · Ph3 · API+UI
  - Given P1 / When 제목이 빈 문자열·공백만·201자인 생성
  - Then 400 `VALIDATION_FAILED`, `fieldErrors[].field="title"`, Task 미생성 · 화면은 제목 아래 오류, 입력값 유지
- **AC-043** · US-022 · P0 · Ph4 · API+E2E · **E2E #6**
  - Given P1 의 pmember1, 활성 사용자 정의 필드 `story_points`(NUMBER) / When 제목·설명·상태 "진행 중"·담당자 manager1·참여자 [viewer1]·`priority=HIGH`·`startDate=2026-10-26`·`dueDate=2026-10-30`·부모 T1·`customFieldValues:[{fieldId:<story_points>, fieldType:"NUMBER", value:5}]` 로 생성(참여자는 `participantIds`)
  - Then 201 · 응답과 이어지는 `GET /tasks/{id}` 가 제출 값과 같고 `version=0`, `createdAt`·`updatedAt` 은 `Z` 로 끝나는 UTC · T1 상세의 하위 Task 목록에 포함
- **AC-044** · US-022 · P0 · Ph3 · API
  - Given P1 / When viewer1 이 Task 생성 · wsmember2(비구성원)가 Task 생성
  - Then viewer1 403 `ACCESS_DENIED` · wsmember2 404 `RESOURCE_NOT_FOUND` · 둘 다 Task 미생성
- **AC-045** · US-023 · P0 · Ph3 · API
  - Given T1(`version=0`, 설명 "A") / When pmember1 이 `PATCH /tasks/T1 {title:"새 제목", version:0}`
  - Then 200, `title="새 제목"`, 설명 "A" 그대로, `version=1`, `updatedAt` 증가
- **AC-046** · US-024 · P0 · Ph3 · API
  - Given T1(P1 최상위), T1 의 하위 S1, P1 의 최상위 T9, P2 의 Task X / When (a) parentTaskId=X 로 P1 Task 생성 (a′) 존재하지 않는 UUID 로 생성 (b) parentTaskId=S1 로 생성 (c) T1 의 부모를 T1 으로 PATCH (d) 하위를 가진 T1 의 부모를 T9 로 PATCH (e) parentTaskId=T1 로 생성
  - Then (a)·(a′)·(b)~(d) 모두 422 `INVALID_PARENT_TASK`((a) 와 (a′) 는 같은 응답 구조 — 다른 프로젝트 Task 의 존재를 드러내지 않음) · (a)~(d) 모두 변화 없음 · (e) 201
- **AC-047** · US-024 · P0 · Ph1 · DB
  - Given 마이그레이션이 적용된 빈 DB / When 애플리케이션을 거치지 않고 `parent_task_id` 가 다른 프로젝트 Task 인 행을 INSERT
  - Then FK 위반으로 실패(복합 FK `tasks(parent_task_id, project_id) → tasks(id, project_id)`)
- **AC-048** · US-025 · P0 · Ph3 · API · (필수 시나리오 #12 보조)
  - Given T1 의 하위 S1(활성), S2(이미 개별 보관) / When pmember1(MEMBER)이 `POST /tasks/T1/archive {version}` · (보관 전 상태에서) viewer1 이 같은 요청 · (보관 후) pmember1 이 같은 요청을 다시
  - Then pmember1: 200 · T1 `archivedAt` 설정·`archivedBy.id=pmember1` · S1 `archivedAt` 설정·`archivedViaParent=true` · S2 `archivedViaParent=false` 그대로 · 활동 이력 T1 `type=ARCHIVED`·`cause=USER`, S1 `type=ARCHIVED`·`cause=PARENT_ARCHIVED`(둘 다 `actor`=pmember1) · 감사 로그 기록 · viewer1: 403 `ACCESS_DENIED`, 변화 없음(D-013a — MANAGER·MEMBER 허용) · 다시 보관: 200, 변화 없음(멱등)
- **AC-049** · US-025 · P0 · Ph3/5/7 · API · **필수 시나리오 #12**
  - Given 보관된 T1 / When `GET /projects/P1/tasks`(기본), `GET /projects/P1/board`, `GET /projects/P1/timeline`, `GET /dashboard/overview`·`/dashboard/projects/P1`, `GET /projects/P1/tasks?archived=true`
  - Then 앞의 다섯 응답·집계 수에 T1 없음 · 마지막 응답에는 T1(과 S1) 만 있음
- **AC-050** · US-025 · P0 · Ph3 · API · (필수 시나리오 #12 보조)
  - Given AC-048 결과 / When viewer1 이 T1 복원 · pmember1 이 T1 복원
  - Then viewer1: 403 `ACCESS_DENIED`, 변화 없음 · pmember1: 200 · T1·S1 `archivedAt=null`(S1 `archivedViaParent=false`) · S2 는 보관 유지 · 활동 이력 T1 `type=RESTORED`·`cause=USER`, S1 `type=RESTORED`·`cause=PARENT_RESTORED` · 감사 로그 기록
- **AC-051** · US-025 · P0 · Ph3 · API · (필수 시나리오 #12 보조)
  - Given 보관된 T1 과 부모 경유 보관된 S1 / When S1 단독 복원 · 보관된 T1 아래 새 하위 생성 · 활성 Task 의 부모를 T1 으로 PATCH
  - Then 모두 409 `PARENT_ARCHIVED`, 변화 없음
- **AC-052** · US-026 · P0 · Ph3/5/6 · API+UI · **필수 시나리오 #12**
  - Given 보관된 T1 / When `PATCH /tasks/T1`, `PATCH .../status`, `PATCH .../schedule`, `PUT .../participants`, 필드 값 제출, 의존성 추가, 마일스톤 연결, 댓글 작성, 첨부 업로드
  - Then 모두 409 `TASK_ARCHIVED`, 변화 없음 · `GET /tasks/T1`·첨부 다운로드는 200 · 화면(SCR-14): "보관됨(읽기 전용)" 배너, 편집 컨트롤 비활성, "복원" 버튼은 MANAGER·MEMBER 에게만 보이고 VIEWER 에게는 없다(D-013a)
- **AC-053** · US-025 · P0 · Ph3 · API
  - Given 계약(`contracts/openapi.yaml`)과 T1 / When Task 오퍼레이션 목록 확인 · `DELETE /tasks/T1` 요청
  - Then 계약에 Task 삭제 오퍼레이션이 없다(구현 엔드포인트도 계약 드리프트 테스트로 확인) · 요청은 405 `METHOD_NOT_ALLOWED`(`Allow` 헤더), T1 그대로
- **AC-054** · US-024 · P0 · Ph3 · API
  - Given 하위 Task 가 200개(활성 199 + 개별 보관 1)인 부모 Tp, 모두 활성인 하위 Task 199개의 부모 Tq, P1 의 다른 최상위 Task Tr / When pmember1 이 `parentTaskId=Tp` 로 Task 생성 · `PATCH /tasks/Tr {parentTaskId:Tp, version}` · `parentTaskId=Tq` 로 Task 생성
  - Then 422 `LIMIT_EXCEEDED`, Task 미생성 — 보관된 하위 Task 도 센다(`Task.subtasks` 가 보관된 것도 담으므로) · 422 `LIMIT_EXCEEDED`, Tr 그대로(부모 변경도 검사) · 201 — 부모 Task 하나의 하위 Task 200(D-049)

## F4 칸반 보드 (AC-061~080)

- **AC-061** · US-031 · P0 · Ph5 · API
  - Given P1 의 활성 상태 4개(+보관 상태 1개), 활성 Task 5개, 보관 Task 1개 / When `GET /projects/P1/board`
  - Then 열 4개가 `position` 오름차순, 보관 상태 열 없음 · 카드 합계 5(보관 Task 제외) · 열별 개수가 카드 수와 같음 · 비구성원 요청은 404
- **AC-062** · US-031 · P0 · Ph5 · API
  - Given 한 열에 (URGENT, 마감 없음), (URGENT, 10-27), (LOW, 10-26), (URGENT, 10-27, 더 늦게 생성) / When 보드 조회
  - Then 순서: (URGENT,10-27,먼저 생성) → (URGENT,10-27,나중 생성) → (URGENT,마감 없음) → (LOW,10-26)
- **AC-063** · US-031 · P0 · Ph5 · UI
  - Given 담당자 없는 HIGH 카드(마감 지남) / When 보드 렌더링
  - Then 카드에 제목, "미배정", 우선순위 아이콘+"높음"/"High" 텍스트, 마감일이 보인다 · 색을 제거해도(그레이스케일) 우선순위를 텍스트로 구분 가능 (지연 라벨은 AC-264, P1)
- **AC-064** · US-032 · P0 · Ph5 · API+E2E · **E2E #7**
  - Given T1 이 "할 일" 열 / When pmember1 이 T1 카드를 "진행 중" 열로 끌어 놓기
  - Then `PATCH /tasks/T1/status {statusId:<진행 중>, version:0}` 200 · 카드가 "진행 중" 열에 남고 두 열 개수 갱신 · 새로고침 후에도 유지 · 리스트 뷰(SCR-09)와 상세(SCR-14)에서도 T1 상태가 "진행 중"(뷰 간 일관성)
- **AC-065** · US-032 · P0 · Ph5 · API
  - Given T1 "진행 중" / When "완료"(DONE)로 이동 → 다시 "진행 중"으로 → "취소"(CANCELLED)로 이동
  - Then 순서대로 `completedAt` 이 현재 시각(고정 시계)으로 설정 → `null` → `null` 유지 · 각 이동마다 `version` +1
- **AC-066** · US-032 · P0 · Ph5 · UI+E2E
  - Given 보드를 연 뒤 다른 사용자가 T1 을 수정(version 1) / When 이전 화면에서 T1 을 다른 열로 끌어 놓음
  - Then 409 `VERSION_CONFLICT` · 카드가 원래 열로 돌아가고 "다른 사용자가 먼저 변경했습니다" 안내 · 보드를 다시 조회해 최신 상태 표시 · viewer1 화면에서는 카드 끌기·상태 메뉴가 비활성이며, API 를 직접 호출하면 403
- **AC-067** · US-033 · P0 · Ph5 · UI+E2E
  - Given 키보드만 쓰는 pmember1 / When Tab 으로 T1 카드에 포커스 → Enter 로 "상태 변경" 메뉴 → 화살표로 "진행 중" → Enter
  - Then AC-064 와 같은 API 호출·결과 · 포커스는 이동한 카드에 남는다 · 라이브 영역이 "'진행 중'으로 이동했습니다"(en: "Moved to 'In Progress'")를 알린다
- **AC-068** · US-031 · P0 · Ph5 · API+UI
  - Given P1 의 활성 Task 2,000개 / When 1개 더 생성 → 보드 조회
  - Then 생성 201(2,000 은 응답 상한일 뿐 데이터 상한이 아니다 — D-048 A-04) · 응답 카드 수 2,000, `truncated=true`, 열마다 `taskCount` 는 실제 개수(합계 2,001) · 화면에 "일부만 표시됩니다 — 리스트 뷰에서 필터를 사용하세요" 안내 · 2,000개 이하면 `truncated=false`
- **AC-069** · US-034 · P1 · Ph5 · API+UI
  - Given `enforceTransitions=true`, 허용 전환은 할 일→진행 중, 진행 중→완료 뿐 / When T1(할 일)을 "완료" 열로 이동
  - Then 422 `TRANSITION_NOT_ALLOWED`, T1 상태 그대로, 카드 원위치+안내 · 끄는 중(드래그 중) "완료" 열에 "이동 불가" 텍스트/아이콘 · `enforceTransitions=false` 면 같은 이동이 200
- **AC-070** · US-035 · P1 · Ph5 · UI
  - Given 보드(담당 pmember1 카드, 미배정 카드 포함) / When 담당자 필터에서 pmember1 선택 · "미배정"만 선택(`unassigned=true`)
  - Then pmember1 담당 카드만 보이고 열 개수도 필터 기준 · 미배정 카드만 보인다 · URL 쿼리에 필터가 반영되어 새로고침 후 유지

## F5 리스트 뷰 (AC-081~100)

- **AC-081** · US-041 · P0 · Ph5 · API
  - Given P1 의 Task 25개(보관 2개 포함) / When `GET /projects/P1/tasks`
  - Then 200, `page=0`, `size=20`, `totalElements=23`, `totalPages=2`, `items` 20개가 `createdAt` 내림차순, 보관 Task 없음 · 하위 Task 행에는 부모 제목이 함께 온다
- **AC-082** · US-041 · P0 · Ph5 · API
  - Given P1 / When `size=100` · `size=101` · `page=-1`
  - Then 200(최대 100개) · 400 `VALIDATION_FAILED`(field `size`) · 400(field `page`)
- **AC-083** · US-041 · P0 · Ph5 · API
  - Given P1(우선순위·마감일이 같은 Task 여러 개 포함) / When `sort=priority,desc&sort=dueDate,asc`(size 2 로 페이지를 넘기며 두 번 조회) · `sort=description,asc`
  - Then 첫 요청은 우선순위 랭크 내림차순, 같은 우선순위는 마감일 오름차순, 그래도 같으면 `id` 오름차순(서버가 덧붙이는 마지막 정렬 키 — 방향은 마지막 지정 키 `dueDate,asc` 를 따른다, D-045 P-09·D-049) · 두 번 조회한 페이지 경계의 순서가 같고 빠지거나 겹치는 Task 가 없다 · 두 번째는 400 `VALIDATION_FAILED`(field `sort`)
- **AC-084** · US-041 · P0 · Ph5 · API
  - Given 상태·담당자·우선순위가 섞인 Task / When 상태 필터 두 값(할 일·진행 중) + `priority=HIGH` + `assigneeId=<pmember1>&assigneeId=<manager1>` 로 조회
  - Then (상태가 둘 중 하나) AND `HIGH` AND (담당 pmember1 또는 manager1) 인 Task 만 — 서로 다른 필터는 AND, 같은 필터 반복은 OR
- **AC-085** · US-041 · P0 · Ph5 · API
  - Given 마감일 10-24, 10-25, 10-31, 11-01, 없음 인 Task 5개 / When `dueAfter=2026-10-25&dueBefore=2026-10-31`
  - Then 10-25, 10-31 두 개만(경계 포함, 마감일 없는 Task 제외)
- **AC-086** · US-041 · P0 · Ph5 · API
  - Given 제목 "주간 보고서 작성", "Weekly Report", "회의" / When `q=보고서` · `q=REPORT` · 101자 `q`
  - Then 첫 번째만 · "Weekly Report" 만(대소문자 무시) · 400 `VALIDATION_FAILED`
- **AC-087** · US-042 · P0 · Ph5 · E2E
  - Given SCR-09 에서 상태·우선순위 필터, 마감일 정렬, 2페이지 선택 / When 주소를 복사해 새 브라우저 컨텍스트(같은 권한 사용자)에서 연다
  - Then 같은 필터·정렬·페이지와 같은 결과가 보이고, 필터 UI 도 그 값으로 채워져 있다
- **AC-088** · US-043 · P0 · Ph5 · API
  - Given 보관 Task 2개, 활성 23개 / When `archived=true`
  - Then 보관 Task 2개만 · 다른 필터와 AND 로 함께 적용
- **AC-089** · US-041 · P0 · Ph5 · UI
  - Given Task 0개인 프로젝트 · 결과 0개인 필터 / When 리스트 표시
  - Then 각각 "아직 Task 가 없습니다"+(권한자에게) "새 Task" 버튼 · "조건에 맞는 Task 가 없습니다"+"필터 초기화" 버튼 · viewer1 에게는 "새 Task" 버튼 없음
- **AC-090** · US-044 · P1 · Ph5 · UI
  - Given 활성 필드 `story_points`, 보관 필드 `legacy_code` / When 표시 열 선택을 연다
  - Then `story_points` 만 선택지로 나오고, 선택하면 열과 값이 표에 나타난다
- **AC-091** · US-041 · P0 · Ph5 · API
  - Given P1 의 Ta(담당 pmember1), Tb(미배정), Tc(담당 manager1) / When `GET /projects/P1/tasks?unassigned=true` · `?assigneeId=<pmember1>&unassigned=true` · `?assigneeId=<pmember1>` · `?unassigned=true&priority=HIGH`(Tb 는 `NONE`)
  - Then Tb 만 · Ta·Tb(미배정은 담당자와 같은 차원이라 `assigneeId` 와 OR) · Ta 만 · 0건(서로 다른 필터는 AND) — 계약 `unassigned`(A-20)

## F6 간트 차트와 일정 관리 (AC-101~120)

- **AC-101** · US-051 · P1 · Ph5 · API+UI
  - Given T1(10-26~10-30), T2(시작일만 10-28), T3(일정 없음), 보관 T4 / When `GET /projects/P1/timeline` 후 간트 표시
  - Then 응답에 T1·T2·T3 포함(T4 제외), 각 Task 의 `startDate`·`dueDate`·상태 카테고리·의존성 · 화면: T1 막대 5일, T2 는 10-28 의 1일 표시, T3 는 "일정 없음" 목록
- **AC-102** · US-052 · P1 · Ph5 · API+E2E · **E2E #8**
  - Given T1(10-26~10-30, version 0) / When 막대를 2일 뒤로 끌기
  - Then `PATCH /tasks/T1/schedule {startDate:"2026-10-28", dueDate:"2026-11-01", version:0}` 200 · 새로고침 후 유지 · 리스트·상세에서도 같은 날짜(뷰 간 일관성)
- **AC-103** · US-052 · P1 · Ph5 · API+UI
  - Given T1 / When 일정 변경 요청 `startDate=2026-11-05, dueDate=2026-11-01`
  - Then 422 `INVALID_SCHEDULE`, 변화 없음 · 막대가 원래 자리로 돌아가고 안내 표시
- **AC-104** · US-052 · P1 · Ph5 · UI+E2E
  - Given 키보드만 쓰는 manager1 / When T1 막대에 Tab 포커스 → Enter → 날짜 대화상자에서 마감일 변경 → 저장
  - Then AC-102 와 같은 API 결과 · 대화상자가 닫히면 포커스가 T1 막대로 돌아온다 · Esc 는 변경 없이 닫는다
- **AC-105** · US-053 · P1 · Ph5 · API+E2E · **E2E #9**
  - Given P1 의 A, B / When pmember1 이 `POST /tasks/B/dependencies {predecessorTaskId:A}`(A-37)
  - Then 201, 의존성 A→B 가 B·A 상세와 timeline 응답에 나타난다 · viewer1 의 같은 요청은 403
- **AC-106** · US-053 · P1 · Ph5 · API+E2E · **필수 시나리오 #8** · **E2E #9**
  - Given A→B, B→C / When C→A 추가(`POST /tasks/A/dependencies {predecessorTaskId:C}`) · A→A 추가 · 화면(SCR-11·SCR-14)에서 C→A 연결 시도
  - Then 둘 다 422 `DEPENDENCY_CYCLE`, 의존성 수 2 그대로 · 화면은 연결선을 만들지 않고 "순환 의존성은 만들 수 없습니다" 안내
- **AC-107** · US-053 · P1 · Ph5 · API · (필수 시나리오 #8 보조)
  - Given 의존성 없는 A, B / When A→B 와 B→A 추가 요청을 동시에 보낸다(50회 반복)
  - Then 매번 정확히 하나만 201, 나머지는 422 `DEPENDENCY_CYCLE` · 최종 그래프에 순환 0건
- **AC-108** · US-053 · P1 · Ph5 · API
  - Given A→B 존재, P2 의 Task X, 보관된 P1 Task Z / When A→B 재등록 · X 를 선행으로 등록 · 존재하지 않는 UUID 를 선행으로 등록 · Z 를 선행으로 등록
  - Then 409 `DEPENDENCY_ALREADY_EXISTS` · 422 `TASK_NOT_IN_PROJECT` · 422 `TASK_NOT_IN_PROJECT`(앞과 같은 응답) · 409 `TASK_ARCHIVED`
- **AC-109** · US-053 · P1 · Ph5 · API
  - Given A→B 의존성 D1, C→E 의존성 D2 / When `DELETE /tasks/B/dependencies/D1` · `DELETE /tasks/B/dependencies/D2`
  - Then 204, D1 삭제 · 404(D2 는 B 의 의존성이 아님)
- **AC-110** · US-054 · P1 · Ph5 · API+UI
  - Given A(10-26~11-10), B(11-05~11-20) / When A→B 등록 후 timeline 조회
  - Then 등록 201(막지 않음, 응답 `scheduleConflict=true`), B·A 날짜 그대로(자동 조정 없음) · timeline 응답 경고 목록에 (A→B) 포함 · 간트에 경고 아이콘과 "선행 작업이 끝나기 전에 시작합니다" 텍스트(툴팁/접근 가능한 이름)
- **AC-111** · US-055 · P0 · Ph3 · API+UI
  - Given T1 상세(SCR-14) / When 시작일만 입력 · 마감일만 입력 · 시작일=마감일 · 시작일>마감일 저장
  - Then 200 · 200 · 200 · 422 `INVALID_SCHEDULE`(날짜 입력 옆 오류, 입력값 유지)
- **AC-112** · US-052 · P1 · Ph5 · API+UI
  - Given viewer1 / When 간트 화면을 열고 `PATCH /tasks/T1/schedule` 을 직접 호출
  - Then 화면에 막대 이동·기간 조정 핸들이 없다 · API 는 403 `ACCESS_DENIED`
- **AC-113** · US-053 · P1 · Ph5 · API
  - Given 의존성(선행+후행)이 100개인 Task Da(그중 일부는 보관된 Task 와의 의존성), 99개인 Task Db, 의존성 없는 Task E·F·G / When pmember1 이 `POST /tasks/E/dependencies {predecessorTaskId:Da}`(Da 가 선행 쪽) · `POST /tasks/Da/dependencies {predecessorTaskId:G}`(Da 가 경로·후행 쪽) · `POST /tasks/F/dependencies {predecessorTaskId:Db}`
  - Then 422 `LIMIT_EXCEEDED` · 422 `LIMIT_EXCEEDED`(경로 Task·선행 Task 중 어느 쪽이든 100개면 거부 — 보관된 상대도 센다), 두 경우 의존성 수 그대로 · 201(Db 는 100개가 됨) — Task 하나의 의존성은 선행과 후행을 합쳐 100(D-049)

## F7 프로젝트 마일스톤 (AC-121~140)

- **AC-121** · US-061 · P1 · Ph5 · API+E2E · **E2E #9**
  - Given P1 의 manager1 / When `POST /projects/P1/milestones {name:"베타 출시", dueDate:"2026-11-30"}` · `dueDate` 없이 생성 · `{name:"알파", dueDate:"2026-11-15", status:"COMPLETED"}` 로 생성
  - Then 201, `status=OPEN`, `version=0` · `GET /projects/P1/milestones` 에 마감일 순으로 포함 · 화면(SCR-12) 목록에 표시 · `dueDate` 없음: 400 `VALIDATION_FAILED`(field `dueDate` — 마감일 필수) · `status` 포함: 400 `VALIDATION_FAILED`(`UNKNOWN_FIELD` — 생성은 항상 `OPEN`, D-048 A-18) · 뒤의 둘은 미생성
- **AC-122** · US-061 · P1 · Ph5 · API+UI
  - Given P1 의 pmember1(MEMBER)·viewer1, manager1 이 만든 마일스톤 M(활성)과 M′(보관됨) / When pmember1·viewer1 이 각각 마일스톤 생성 · M 수정 · M 완료(`status:COMPLETED`) · M 보관 · M′ 복원
  - Then 모두 403 `ACCESS_DENIED`, 변화 없음 — 마일스톤 생성·수정(완료 포함)·보관·복원은 MANAGER(D-047) · pmember1 의 Task 연결·해제는 허용된다(AC-124·AC-126) · 화면(SCR-12): MEMBER·VIEWER 에게 생성·수정·완료·보관·복원 컨트롤이 없다
- **AC-123** · US-061 · P1 · Ph5 · API
  - Given 마일스톤 M(`version=0`) / When manager1 이 `{status:COMPLETED, version:0}` 로 수정 → 같은 `version:0` 으로 다시 수정
  - Then 200(`version=1`, 연결 Task 가 미완료여도 허용) → 409 `VERSION_CONFLICT`(`currentVersion=1`)
- **AC-124** · US-062 · P1 · Ph5 · API+E2E · **E2E #9**
  - Given P1 의 M1, M2, 보관된 마일스톤 M3, P1 의 T1·T2, P2 의 X, 보관된 T9 / When pmember1 이 (a) T1 을 M1 에 연결 (b) T1 을 M2 에 연결 (c) T1 을 M1 에서 해제(`DELETE /milestones/M1/tasks/T1`)한 뒤 M2 에 연결 (d) `{taskIds:[T2, X]}` 를 M1 에 연결 (e) T9 를 M1 에 연결 (f) T2 를 M3 에 연결 (g) T1 을 M2 에 다시 연결 · viewer1 이 T2 를 M1 에 연결·T1 을 M2 에서 해제
  - Then (a) 200(T1 상세 `milestone.id=M1`) · (b) 409 `TASK_ALREADY_IN_MILESTONE`, T1 은 M1 에 그대로 — **자동으로 옮기지 않는다**(Task 당 1개, D-047) · (c) 해제 204·연결 200(`milestone.id=M2`) · (d) 422 `TASK_NOT_IN_PROJECT`, T2 도 연결되지 않음(전부 성공 또는 전부 실패) · (e) 409 `TASK_ARCHIVED` · (f) 409 `MILESTONE_ARCHIVED` · (g) 200, 변화 없음(이미 이 마일스톤에 연결 — 멱등) · viewer1 은 둘 다 403 · 화면(SCR-12·SCR-14): 다른 마일스톤에 연결된 Task 를 고르면 "기존 마일스톤에서 해제하고 연결할까요?" 확인 후 해제 → 연결을 이어서 수행한다
- **AC-125** · US-062 · P1 · Ph5 · API
  - Given M1 에 연결된 Task 6개: DONE 2, CANCELLED 1, IN_PROGRESS 2, 보관 1 / When M1 조회
  - Then 진행률 = 2 ÷ (5 − 1) = 0.5(화면 "50%") · 연결 Task 가 모두 CANCELLED 면 `null`(화면 "—")
- **AC-126** · US-061 · P1 · Ph5 · API
  - Given T1 이 연결된 M1, 연결 안 된 T2 / When M1 보관 → T2 를 M1 에 연결 → T1 연결 해제 → M1 복원
  - Then 보관 200, 기본 목록·간트에서 M1 제외, T1 연결 유지 · T2 연결 409 `MILESTONE_ARCHIVED` · 보관 중에도 해제는 204 · 복원 200, M1 다시 보임
- **AC-127** · US-062 · P1 · Ph5 · UI
  - Given M1(마감 11-30) / When 간트 표시
  - Then 11-30 위치에 마일스톤 마커(아이콘+이름 "베타 출시")가 보이고 키보드 포커스로 이름을 읽을 수 있다
- **AC-128** · US-061 · P1 · Ph5 · API
  - Given 활성(보관되지 않은) 마일스톤이 500개이고 보관된 마일스톤 Ma 가 있는 프로젝트 P5(MANAGER m5) / When m5 가 마일스톤 생성 · Ma 복원 · 활성 하나를 보관해 499개가 된 뒤 생성
  - Then 422 `LIMIT_EXCEEDED`, 마일스톤 수 그대로 · 422 `LIMIT_EXCEEDED`(복원도 활성 500 을 검사 — D-049), Ma 는 보관 그대로 · 201 — 프로젝트당 활성 마일스톤 500(페이지 없는 목록 상한, D-048 A-23). 보관된 마일스톤 수는 제한하지 않는다

## F8 Task 상태 및 워크플로 커스터마이징 (AC-141~160)

- **AC-141** · US-071 · P0 · Ph3 · API
  - Given 방금 만든 프로젝트 / When `GET /projects/{projectId}/workflow-statuses`
  - Then 4개: (`position` 0) 할 일/To Do `NOT_STARTED` `isDefault=true` · (1) 진행 중/In Progress `IN_PROGRESS` · (2) 완료/Done `DONE` · (3) 취소/Cancelled `CANCELLED` · 각 항목에 `nameKo`·`nameEn`·`version`
- **AC-142** · US-071 · P0 · Ph3 · API+DB · **필수 시나리오 #4**
  - Given P1 의 T1, P2 의 상태 S2 / When (a) `statusId=S2` 로 P1 Task 생성 (b) `PATCH /tasks/T1 {statusId:S2}` (c) `PATCH /tasks/T1/status {statusId:S2}` (d) 존재하지 않는 UUID 로 (c)
  - Then 모두 422 `INVALID_STATUS`(a~d 같은 응답 구조 — 없음과 다른 프로젝트를 구분하지 않음), T1 상태 그대로, (a) Task 미생성 · DB: 애플리케이션을 거치지 않고 `tasks.status_id` 를 다른 프로젝트 상태로 바꾸는 UPDATE 는 복합 FK 위반으로 실패
- **AC-143** · US-071 · P1 · Ph4 · API · (필수 시나리오 #4 보조)
  - Given P1 의 보관된 상태 Sx / When (a) `PATCH /tasks/T1/status {statusId:Sx}` (b) `PATCH /tasks/T1 {statusId:Sx}` (c) `statusId=Sx` 로 P1 Task 생성 (d) manager1 이 Sx 자체의 이름 수정(`PATCH /workflow-statuses/Sx`)
  - Then (a)~(c) 422 `INVALID_STATUS`, T1 상태 그대로·Task 미생성 — 보관된 상태를 **지정**하는 것은 다른 쓰기에서 보관된 리소스를 참조하는 것이다(D-048 A-16) · (d) 409 `STATUS_ARCHIVED`(보관된 상태 **자체**를 수정)
- **AC-144** · US-072 · P0 · Ph3/7 · API · **필수 시나리오 #7**
  - Given P1 의 보관되지 않은 Task 10개: DONE 3, CANCELLED 2, NOT_STARTED 3, IN_PROGRESS 2 / When 상태 변경으로 이 분포를 만든 뒤 프로젝트 대시보드·Task 조회
  - Then 진행률 = 3 ÷ (10 − 2) = 0.375(화면 "38%") · DONE Task 3개는 `completedAt` 있음, CANCELLED 2개는 `completedAt=null` · 카테고리별 집계에서 DONE 3 과 CANCELLED 2 가 따로 나온다
- **AC-145** · US-072 · P0 · Ph3 · API
  - Given 테스트 데이터로 P1 에 `DONE` 카테고리 상태 "끝"/"Finished" 와 `IN_PROGRESS` 카테고리 상태 "완료 대기"/"Awaiting done" 을 직접 구성(상태 편집 API 는 P1 이므로 사용하지 않음), 각 상태에 Task 1개 / When 진행률·`completedAt`·지연 판정 계산
  - Then "끝" 상태 Task 만 완료로 센다 — 이름은 판정에 영향 없음(카테고리만 사용)
- **AC-146** · US-073 · P1 · Ph4 · API+UI
  - Given P1 의 manager1 / When `{nameKo:"검토", nameEn:"Review", category:IN_PROGRESS}` 추가 · `nameEn` 을 비운 추가 · 화면에서 `nameKo` 만 입력
  - Then 201(`position` 은 맨 끝) · 400 `VALIDATION_FAILED`(field `nameEn`) · 화면은 `nameEn` 칸에 "검토" 를 채워 제안하고 사용자가 고칠 수 있다
- **AC-147** · US-073 · P1 · Ph4 · API
  - Given 기본 상태 "할 일" / When "진행 중" 을 기본으로 지정 · "완료"(DONE) 를 기본으로 지정 · `{nameKo:"보류", nameEn:"On hold", category:CANCELLED, isDefault:true}` 로 상태 생성
  - Then 200, "진행 중" `isDefault=true`·"할 일" `false`(기본 정확히 1개) · 422 `INVALID_DEFAULT_STATUS`(저장된 카테고리와 비교), 변화 없음 · 400 `VALIDATION_FAILED`(field `isDefault` — 요청만으로 판정되는 조합 오류, D-049), 상태 미생성
- **AC-148** · US-073 · P1 · Ph4 · API
  - Given "검토" 상태에 보관되지 않은 Task 3개와 보관된 Task Tz, 기본 상태 "할 일" / When manager1 이 (a) "검토" 를 대체 상태 없이 보관 (b) 대체 "진행 중" 을 지정해 보관 (c) "할 일"(기본) 보관 (d) pmember1 이 Tz 복원
  - Then (a) 422 `STATUS_REPLACEMENT_REQUIRED`, 변화 없음 · (b) 200 이고 보관되지 않은 Task 3개가 "진행 중" 으로 이동(전환 규칙 미적용, 각 Task `version` 증가, 활동 이력 `field=STATUS`·`cause=STATUS_ARCHIVED`·`actor`=manager1), Tz 는 "검토" 를 그대로 가리킨다(D-046) · (c) 422 `INVALID_DEFAULT_STATUS`(먼저 다른 상태를 기본으로 지정해야 함) · (d) 200, Tz 의 상태가 프로젝트 기본 상태 "할 일" 로 바뀐다(활동 이력 `type=RESTORED`·`cause=USER` 와 `field=STATUS`·`cause=STATUS_ARCHIVED`)
- **AC-149** · US-074 · P1 · Ph4 · API
  - Given P1 `enforceTransitions=true`, 전환 (할 일→진행 중) 만 등록(전환 설정 `version=s`) / When T1(할 일)을 "완료" 로 · "진행 중" 으로 변경 · `PUT /projects/P1/workflow-transitions {enforceTransitions:false, transitions:[…], version:s}` 로 끈 뒤 "완료" 로 변경 · 옛 `version:s` 로 전환 규칙을 다시 교체
  - Then 422 `TRANSITION_NOT_ALLOWED`(변화 없음) · 200 · 교체 200 후 변경 200 · 409 `VERSION_CONFLICT`(D-041 C-01)
- **AC-150** · US-073 · P1 · Ph4 · API+UI
  - Given P1 의 pmember1 / When 상태 추가·이름 변경·전환 규칙 변경
  - Then 403 `ACCESS_DENIED` · 화면: 워크플로 설정 탭이 읽기 전용
- **AC-151** · US-073 · P1 · Ph4 · API
  - Given "검토"(IN_PROGRESS) / When 수정 요청에 `category:"DONE"` 을 포함
  - Then 400 `VALIDATION_FAILED`(`fieldErrors[].code=UNKNOWN_FIELD`), 카테고리 그대로(D-015a)
- **AC-152** · US-073 · P1 · Ph4 · API
  - Given manager1 이 방금 만든 Task 없는 프로젝트(기본 상태 4종, 기본 = "할 일") / When manager1 이 "진행 중"·"완료"·"취소" 를 차례로 보관 → 마지막으로 남은 활성 상태 "할 일"(기본 상태이기도 함)을 보관
  - Then 앞의 세 보관은 200 · 마지막 보관은 422 `LAST_ACTIVE_STATUS` — 기본 상태 검사보다 먼저 판정하므로 `INVALID_DEFAULT_STATUS` 가 아니다(계약 `archiveWorkflowStatus` 검사 순서, FR-150) · "할 일" 은 활성·기본 그대로, 활성 상태는 1개 이상 유지
- **AC-153** · US-073 · P1 · Ph4 · API
  - Given 활성 상태가 30개인 P1(보관된 상태 2개 별도) / When manager1 이 상태 추가 · 활성 상태 하나를 보관해 29개가 된 뒤 추가
  - Then 422 `LIMIT_EXCEEDED`, 상태 수 그대로 · 201 — 프로젝트당 활성 상태 30개, 보관된 상태는 세지 않는다(FR-145)

## F9 기본 컬럼과 사용자 정의 필드 (AC-161~180)

- **AC-161** · US-081 · P0 · Ph4 · API+E2E · **E2E #5**
  - Given P1 의 manager1 / When `POST /projects/P1/custom-fields {fieldKey:"story_points", name:"스토리 포인트", fieldType:NUMBER, required:false}`
  - Then 201, `version=0` · `GET /projects/P1/custom-fields` 에 포함 · Task 생성·상세 폼의 "사용자 정의 필드" 영역에 숫자 입력란이 나타난다(기본 컬럼 영역과 분리)
- **AC-162** · US-081 · P0 · Ph4 · API
  - Given P1 에 `story_points` 존재(보관된 `legacy_code` 도 있음), P2 / When P1 에 `fieldKey` = "Story-Points" · "a" · 51자 · "story_points" · "legacy_code" 로 생성, P2 에 "story_points" 로 생성
  - Then 400 `VALIDATION_FAILED`(field `fieldKey`) ×3 · 409 `CUSTOM_FIELD_KEY_DUPLICATE` ×2(`fieldErrors[].field=fieldKey`, 보관된 필드의 키도 다시 쓸 수 없음) · P2 는 201(프로젝트별 유일)
- **AC-163** · US-081 · P0 · Ph4 · API
  - Given P1 에 활성 필드 50개(보관 필드 3개 별도) / When 51번째 생성
  - Then 422 `LIMIT_EXCEEDED` · 활성 49개 상태에서는 201
- **AC-164** · US-083 · P0 · Ph4 · API
  - Given `story_points`(NUMBER) / When `PATCH /custom-fields/{id}` 에 `fieldType:"TEXT"` 또는 `fieldKey:"points"` 포함 · `name`·`required` 만 제출 · 이 유형에 해당하지 않는 `settings` 키 제출
  - Then 400 `VALIDATION_FAILED`(`UNKNOWN_FIELD`), 유형·키 그대로 · 200(`version` +1) · 422 `CUSTOM_FIELD_TYPE_MISMATCH`
- **AC-165** · US-082 · P0 · Ph4 · API+UI
  - Given SINGLE_SELECT `stage` 옵션 [기획, 개발, 출시], T1 값 = "개발" / When "개발" 옵션 보관 → T2 에 "개발" 지정 → T1 조회 → 옵션 순서 변경
  - Then 보관 200 · T2 지정은 422 `CUSTOM_FIELD_OPTION_INVALID` · T1 은 여전히 "개발"(라벨 유지) · 순서 변경 후 폼 선택지 순서가 바뀌고 보관 옵션은 선택지에 없다
- **AC-166** · US-083 · P0 · Ph4 · API+UI
  - Given 필수 필드 `budget`(NUMBER), T1 의 값 100, 옵션 o1 을 가진 SINGLE_SELECT 필드 `old_stage` / When `POST /custom-fields/{budget}/archive` → T1 조회 → 새 Task 를 `budget` 없이 생성 → T1 에 `budget` 값 제출 → 보관된 `budget` 의 이름 수정(`PATCH /custom-fields/{budget}`) · `old_stage` 보관 후 그 필드에 옵션 추가·o1 라벨 수정·o1 보관
  - Then 보관 200(감사 로그 1행) · T1 응답 `customFieldValues` 에 `budget` 없음(값은 DB 에 보존 — 복원은 AC-174) · 생성 201(보관 필드는 필수 아님) · 값 제출 422 `CUSTOM_FIELD_NOT_IN_PROJECT`(이 프로젝트의 **활성** 필드가 아님 — 다른 쓰기에서 보관된 필드 참조, D-049, `fieldErrors[].field=customFieldValues.budget` — 이 프로젝트의 필드라 `fieldKey`, D-050), T1 값 그대로 · 이름 수정 409 `CUSTOM_FIELD_ARCHIVED`(보관된 필드 자신의 수정 — 먼저 복원) · 옵션 추가·수정·보관 모두 409 `CUSTOM_FIELD_ARCHIVED`(옵션을 담은 필드가 보관됨), 변화 없음 · 화면: 입력 폼·상세에서 `budget` 이 보이지 않는다
- **AC-167** · US-084 · P0 · Ph4 · API+DB · **필수 시나리오 #5**
  - Given P2 의 필드 F2 / When P1 의 Task 생성·T1 수정 요청의 `customFieldValues` 에 F2 의 `fieldId` · 존재하지 않는 UUID 를 담아 제출
  - Then 모두 422 `CUSTOM_FIELD_NOT_IN_PROJECT`(같은 응답 구조), `fieldErrors[].field` 는 각각 제출한 그대로의 `customFieldValues.<F2 의 fieldId>`·`customFieldValues.<제출한 UUID>` — 응답 어디에도 F2 의 `fieldKey`·이름이 나오지 않는다(D-050), 변화 없음 · DB: 애플리케이션을 거치지 않고 P1 Task 에 F2 값 행을 INSERT 하면 복합 FK 위반
- **AC-168** · US-084 · P0 · Ph4 · API+DB · **필수 시나리오 #13**
  - Given P1 의 NUMBER 필드 N(`fieldKey=points`), SINGLE_SELECT 필드 S(`stage`)와 다른 SINGLE_SELECT 필드 S2 의 옵션 o9, MULTI_SELECT 필드 M(`labels`), USER 필드 U(`reviewer`) / When `customFieldValues` 에 (a) `{fieldId:N, fieldType:"TEXT", value:"abc"}` (b) `{fieldId:N, fieldType:"NUMBER", value:"abc"}` (c) `{fieldId:S, fieldType:"SINGLE_SELECT", value:o9}` (d) `{fieldId:M, fieldType:"MULTI_SELECT", value:"o1"}`(배열 아님) (e) `{fieldId:U, fieldType:"USER", value:<P1 비구성원 ID>}`
  - Then (a) 422 `CUSTOM_FIELD_TYPE_MISMATCH` · (b)·(d) 400 `VALIDATION_FAILED`(`fieldErrors[].field` = 각각 `customFieldValues.<N 의 fieldId>`·`customFieldValues.<M 의 fieldId>` — 400 은 프로젝트 접근 확인 전에 판정하므로 이 프로젝트 필드여도 제출한 `fieldId` 경로이고 `points`·`labels` 가 아니다. 해석 뒤 판정하는 422 인 (a)·(c)·(e) 는 `customFieldValues.<fieldKey>`(차례로 `points`·`stage`·`reviewer`), 해석되지 않는 필드는 AC-167 — D-060) · (c) 422 `CUSTOM_FIELD_OPTION_INVALID` · (e) 422 `CUSTOM_FIELD_VALUE_INVALID`(USER 값이 프로젝트 명시적 구성원이 아님) · 모두 저장 값 변화 없음 · DB: NUMBER 필드에 대한 값 행을 TEXT 값 테이블에 INSERT 하면 FK/CHECK 위반(유형 일치를 DB 가 강제)
- **AC-169** · US-084 · P0 · Ph4 · API · (필수 시나리오 #13 보조)
  - Given P1 의 8개 유형 필드 / When TEXT `"👍한글 5,000자"`(정확히 5,000자) · NUMBER `12345.123456789` · DATE `2026-10-25` · DATETIME `2026-10-25T15:30:00Z` · BOOLEAN `false` · SINGLE_SELECT 활성 옵션 · MULTI_SELECT 활성 옵션 3개 · USER pmember1 을 저장 후 조회
  - Then 모든 값이 제출한 그대로 돌아온다(NUMBER 소수 9자리 보존, DATETIME `Z`, 이모지 보존)
- **AC-170** · US-084 · P0 · Ph4 · API+UI · **필수 시나리오 #6**
  - Given P1 의 활성 필수 필드 `severity`(SINGLE_SELECT, id `F_sev`) / When `customFieldValues` 에 `severity` 없이 Task 생성 · `{fieldId:F_sev, fieldType:"SINGLE_SELECT", value:null}` 로 생성
  - Then 둘 다 422 `CUSTOM_FIELD_REQUIRED`, `fieldErrors[].field="customFieldValues.severity"`(빠진 필수 필드도 `fieldKey` 로 가리킨다), Task 미생성 · 화면: `severity` 입력 옆에 "필수 항목입니다", 다른 입력값 유지
- **AC-171** · US-084 · P0 · Ph4 · API · (필수 시나리오 #6 보조)
  - Given `severity` 가 생기기 전에 만든 T1(값 없음), 이후 `severity` 를 필수로 추가 / When (a) `PATCH /tasks/T1 {title, version}` (b) `customFieldValues` 에 `story_points` 값만 담아 PATCH (c) `severity` 값을 담아 PATCH (d) `severity` 값이 있는 T2 에 `severity` 를 `value:null` 로 PATCH
  - Then (a) 200(필드 값을 건드리지 않으면 막지 않음) · (b) 422 `CUSTOM_FIELD_REQUIRED`(제출 후 상태에 `severity` 없음) · (c) 200 · (d) 422 `CUSTOM_FIELD_REQUIRED`
- **AC-172** · US-084 · P0 · Ph4 · API
  - Given TEXT·NUMBER·MULTI_SELECT 필드 / When TEXT 5,001자 · NUMBER `1e40`(유효 숫자 15자리 범위 밖 — 정밀도 경계는 AC-175) · MULTI_SELECT 옵션 51개 · MULTI_SELECT 같은 옵션 2번 · 같은 `fieldId` 를 두 항목으로 제출
  - Then 모두 400 `VALIDATION_FAILED`(`fieldErrors[].code` 는 차례로 `TOO_LONG`·`OUT_OF_RANGE`·`TOO_LONG`·`DUPLICATE`·`DUPLICATE`, `field` 는 해당 필드의 `customFieldValues.<제출한 fieldId>` — 프로젝트 접근 확인 전 판정이라 `fieldKey` 가 아니다, D-060), 변화 없음
- **AC-173** · US-081 · P0 · Ph4 · API+UI
  - Given P1 의 pmember1·viewer1 / When pmember1 이 필드 정의 생성·수정·보관, viewer1 이 T1 의 필드 값 수정
  - Then 정의 변경 403 · 값 수정 403 · pmember1 의 필드 **값** 수정은 200 · 화면(SCR-13): MANAGER 가 아니면 읽기 전용 표
- **AC-174** · US-083 · P1 · Ph4 · API
  - Given 보관된 `budget`(T1 값 100) / When 복원 · 활성 필드가 50개인 프로젝트에서 보관 필드 복원
  - Then 200, 같은 `fieldKey`·유형, T1 응답 `customFieldValues` 에 `budget=100` 이 다시 나타나고 편집 가능 · 422 `LIMIT_EXCEEDED`
- **AC-175** · US-084 · P0 · Ph4 · API+DB
  - Given P1 의 NUMBER 필드 `points` / When T1 에 값 (a) `123456789012345`(유효 숫자 15자리) (b) `123456.123456789`(유효 15자리·소수 9자리) (c) `-0.000000001`(소수 9자리) (d) `1234567890123456`(유효 16자리) (e) `1.1234567891`(소수 10자리) (f) `123456789.1234567`(유효 16자리)를 각각 제출
  - Then (a)~(c) 200, 다시 조회한 값이 제출 값과 정확히 같다(반올림·지수 표기 변환 없음) · (d)~(f) 400 `VALIDATION_FAILED`(`fieldErrors[].field=customFieldValues.<points 의 fieldId>`, `code=OUT_OF_RANGE` — 400 은 제출한 `fieldId` 경로, D-060), 저장 값 변화 없음 — 서버는 BigDecimal 로 파싱해 반올림하지 않고 거부한다(D-021b) · DB: 값 테이블에 소수 10자리 이상이 반올림돼 저장된 행이 없다(MariaDB 는 오류 없이 반올림하므로 앱이 막아야 한다)
- **AC-176** · US-084 · P0 · Ph4 · API
  - Given P1 의 DATETIME 필드 `due_at` / When T1 에 값 (a) `2026-10-25T15:30:00.123456Z`(소수 초 6자리) (b) `2026-10-25T15:30:00.1234567Z`(7자리) (c) `2026-10-25T15:30:00+09:00`(오프셋 표기)를 각각 제출
  - Then (a) 200, 조회하면 `2026-10-25T15:30:00.123456Z`(6자리 보존) · (b) 400 `VALIDATION_FAILED`(`fieldErrors[].field=customFieldValues.<due_at 의 fieldId>`, `code=INVALID_FORMAT`) — 소수 초는 최대 6자리(`DATETIME(6)`, 반올림·절삭하지 않고 거부 — D-048 A-19) · (c) 400 `VALIDATION_FAILED`(`fieldErrors[].field=customFieldValues.<due_at 의 fieldId>`, `code=INVALID_FORMAT` — UTC `Z` 만 받는다) · (b)·(c) 저장 값 변화 없음, 400 의 위치는 프로젝트 접근 확인 전 판정이라 제출한 `fieldId` 경로(D-060)

## F10 주 담당자 1명과 복수 참여자 (AC-181~200)

- **AC-181** · US-091 · P0 · Ph3 · API+E2E · **필수 시나리오 #2** · **E2E #6**
  - Given T1 / When `assigneeId=manager1` 로 수정 → `assigneeId=pmember1` 로 수정 → `assigneeId:[manager1, pmember1]`(배열) → `assigneeId:null`
  - Then 200(담당 manager1) → 200(담당 pmember1, manager1 은 더 이상 담당자 아님 — 응답·조회 모두 단일 값) → 400 `VALIDATION_FAILED`(field `assigneeId`, 변화 없음) → 200(미배정) · 스키마에 Task 담당자 컬럼은 `assignee_id` 하나뿐(DB 테스트)
- **AC-182** · US-091 · P0 · Ph3 · API+DB · (필수 시나리오 #2 보조)
  - Given P1 / When 담당자로 viewer1 · wsmember2(W1 구성원, P1 비구성원) · owner1(암묵적 MANAGER, 구성원 행 없음) · outsider 지정
  - Then 넷 모두 422 `ASSIGNEE_NOT_ALLOWED`(VIEWER·같은 워크스페이스 비구성원·구성원 행이 없는 암묵적 MANAGER·다른 워크스페이스 사용자를 구분하지 않음 — 계약 `createTask`·`updateTask`) · 모두 변화 없음 · DB: 비구성원을 `assignee_id` 로 넣는 UPDATE 는 복합 FK 위반
- **AC-183** · US-092 · P0 · Ph3 · API+DB · **필수 시나리오 #3**
  - Given T1 / When `PUT /tasks/T1/participants {participantIds:[viewer1, viewer1], version}` · `{participantIds:[viewer1, pmember1], version}` 를 두 번(두 번째는 새 version)
  - Then 첫 요청 400 `VALIDATION_FAILED`(`fieldErrors[].code=DUPLICATE`), 변화 없음 · 두 번 모두 200, 참여자는 정확히 {viewer1, pmember1}(멱등) · DB: 같은 (task_id, user_id) 두 번째 INSERT 는 PK 위반
- **AC-184** · US-092 · P0 · Ph3 · API · (필수 시나리오 #3 보조)
  - Given T1, (경계용) 명시적 구성원 50명을 둔 프로젝트의 Task T50 / When T1 참여자에 wsmember2(P1 비구성원) · T1 참여자 51명(서로 다른 ID) · T50 참여자 정확히 50명 · T1 참여자 viewer1(VIEWER)
  - Then 422 `PARTICIPANT_NOT_ALLOWED` · 400 `VALIDATION_FAILED`(field `participantIds`, `TOO_LONG` — 상한 50, D-047) · 200 · 200(VIEWER 도 참여자 가능) · 실패한 요청은 모두 변화 없음
- **AC-185** · US-092 · P0 · Ph3 · API
  - Given T1 / When 담당자 pmember1 지정 → 참여자 조회 → 참여자 [pmember1, viewer1] 설정
  - Then 담당 지정만으로 참여자 목록은 비어 있다(자동 추가 없음) · 참여자 설정 200(담당자와 중복 허용)
- **AC-186** · US-093 · P0 · Ph3 · API
  - Given viewer1 이 T1 참여자 / When manager1 이 viewer1 을 P1 에서 제거 → viewer1 이 `GET /tasks/T1`
  - Then T1 참여자 목록에서 viewer1 사라짐 · 404 — 참여자였다는 사실은 접근 근거가 아니다 · (AC-184 와 함께) 비구성원은 참여자로 등록될 수 없다
- **AC-187** · US-091 · P0 · Ph3 · UI
  - Given P1 의 T1 상세(SCR-14) / When 담당자 선택기와 참여자 선택기를 연다
  - Then 담당자 후보 = manager1, pmember1(viewer1·비구성원 없음) · 참여자 후보 = P1 구성원 전원 · 이름 일부 입력으로 검색 · 저장 후 성공 토스트

## F11 댓글과 대댓글 (AC-201~220)

- **AC-201** · US-101 · P0 · Ph6 · API+E2E · **E2E #10** · (필수 시나리오 #11 보조)
  - Given T1 / When pmember1 이 `POST /tasks/T1/comments {body:"확인했습니다"}` · 같은 본문에 `authorId:<manager1>` 를 덧붙인 요청
  - Then 201, `author.id=pmember1`(작성자는 서버가 세션 사용자로 정한다), `parentCommentId=null`, `editedAt=null` · `GET /tasks/T1/comments` 와 화면(SCR-15)에 작성자 표시 이름·작성 시각과 함께 표시 · `authorId` 를 덧붙인 요청은 400 `VALIDATION_FAILED`(`UNKNOWN_FIELD` — 클라이언트가 작성자를 정할 수 없다), 댓글 미생성
- **AC-202** · US-101 · P0 · Ph6 · API+DB+E2E · **필수 시나리오 #11** · **E2E #10**
  - Given T1 의 최상위 댓글 C1(작성자 pmember1), T2 의 댓글 Cx / When manager1 이 C1 에 답글 R1 → viewer1 이 R1 에 답글 → manager1 이 T1 에 `parentCommentId=Cx` 로 답글
  - Then R1: 201, `parentCommentId=C1`, `author.id=manager1`(부모 작성자 아님), 목록에서 C1 바로 아래 들여쓰기 · R1 에 대한 답글: 422 `INVALID_PARENT_COMMENT` · Cx 부모: 422 `INVALID_PARENT_COMMENT` · DB: 다른 Task 댓글을 부모로 하는 INSERT 는 복합 FK 위반
- **AC-203** · US-101 · P0 · Ph6 · UI+E2E
  - Given 본문 `<script>alert(1)</script><img src=x onerror=alert(2)>` 인 댓글 / When 댓글 목록 렌더링
  - Then 저장된 본문은 원문 그대로 · 화면에는 같은 문자열이 텍스트로 보이고 DOM 에 `script`·`img` 요소가 생기지 않으며 대화상자가 뜨지 않는다
- **AC-204** · US-101 · P0 · Ph6 · API
  - Given T1 / When 본문 빈 문자열 · 공백만 · 10,001자 · 정확히 10,000자
  - Then 400 `VALIDATION_FAILED`(field `body`) ×3 · 201
- **AC-205** · US-102 · P0 · Ph6 · API+UI
  - Given C1(작성자 pmember1, `version=0`) / When pmember1 이 `PATCH /comments/C1 {body:"수정함", version:0}` · manager1 이 C1 수정
  - Then 200, `editedAt` 설정, 화면에 "수정됨" 표시 · manager1 은 403 `ACCESS_DENIED`(MANAGER 도 남의 댓글 수정 불가)
- **AC-206** · US-102 · P0 · Ph6 · API+DB+UI
  - Given C1(작성자 pmember1, 본문 "비밀 메모", 답글 R1 있음, 첨부 1개) / When pmember1 이 `DELETE /comments/C1?version=0` · viewer1 이 남의 댓글 R1 삭제
  - Then 204 · `GET /tasks/T1/comments` 에서 C1 은 `deleted=true`·`body=null`·`attachments=[]` 로 자리를 지키고 R1 은 그대로 C1 아래에 있다 · 화면은 C1 자리에 "삭제된 댓글입니다" · DB 의 C1 본문은 NULL 이고 "비밀 메모" 는 DB·로그 어디에도 남지 않는다(본문 **제거** — D-046, D-048 A-01) · C1 의 첨부는 소프트 삭제 · viewer1 은 403
- **AC-207** · US-102 · P0 · Ph6 · API
  - Given 삭제된 C1 / When C1 수정 · C1 에 첨부 업로드 · C1 에 새 답글 · C1 을 다시 삭제
  - Then 409 `COMMENT_DELETED` · 409 `COMMENT_DELETED` · 409 `COMMENT_DELETED`(삭제된 댓글을 부모로 지정 — 계약 `createComment`) · 204(멱등, 변화 없음 — D-048 A-17)
- **AC-208** · US-103 · P0 · Ph6 · API
  - Given pmember1 의 댓글 C2 / When manager1 이 C2 삭제 · pmember1 이 manager1 의 댓글 삭제
  - Then 204 · 403 `ACCESS_DENIED`
- **AC-209** · US-104 · P0 · Ph6 · API+UI
  - Given viewer1 / When T1 에 댓글 작성 · T1 제목 수정
  - Then 201 · 403 · 화면: viewer1 에게 댓글 입력란은 보이고 Task 편집 컨트롤은 비활성
- **AC-210** · US-101 · P0 · Ph6 · API
  - Given 보관된 T1 과 그 댓글 C1(작성자 pmember1) / When 새 댓글 작성 · C1 수정 · C1 삭제
  - Then 모두 409 `TASK_ARCHIVED` · 댓글 조회는 200
- **AC-211** · US-101 · P0 · Ph6 · API
  - Given wsmember2(P1 비구성원)·outsider / When `GET /tasks/T1/comments`, 댓글 작성, `PATCH /comments/C1`
  - Then 모두 404 `RESOURCE_NOT_FOUND`(404 동일 응답)
- **AC-212** · US-101 · P0 · Ph6 · API
  - Given 대댓글이 500개(삭제되지 않은 499 + 삭제된 1)인 최상위 댓글 Cr, 삭제되지 않은 대댓글 499개인 최상위 댓글 Cs / When pmember1 이 Cr 에 답글 · Cs 에 답글
  - Then 422 `LIMIT_EXCEEDED`, 답글 미생성 — 삭제된 대댓글도 자리 표시로 `replies` 에 남으므로 센다 · 201 — 최상위 댓글 하나의 대댓글 500(D-049)

## F12 이미지 및 파일 첨부, 미리보기, 다운로드 (AC-221~240)

- **AC-221** · US-111 · P0 · Ph6 · API+E2E · **E2E #10**
  - Given T1 / When pmember1 이 100KB PNG `설계도.png` 를 `POST /tasks/T1/attachments`
  - Then 201, 메타데이터 `fileName="설계도.png"`, `sizeBytes=102400`(실제 바이트 수), `contentType="image/png"`, `previewable=true`, `uploadedBy.id=pmember1` · 첨부 목록과 화면(SCR-15)에 이름·크기·업로더·시각 표시
- **AC-222** · US-111 · P0 · Ph6 · API
  - Given T1 / When (a) 내용이 HTML 인데 이름 `a.png`·`Content-Type: image/png` (b) `.svg` (c) `.html` (d) 실행 파일(ELF/PE 헤더) (e) 셸 스크립트 `.sh` (f) 정상 PDF `report.pdf` 를 `Content-Type: application/octet-stream` 으로 (g) 0바이트 파일 (h) multipart 가 아닌 JSON 본문으로 업로드 (i) 정상 ZIP 바이트를 `app.jar` 로 (j) 정상 PNG 바이트를 `photo.pdf` 로(확장자와 판별 형식 불일치)
  - Then (a)~(e) 415 `FILE_TYPE_NOT_ALLOWED`, 메타데이터·저장 파일 없음 · (f) 201, `contentType="application/pdf"`(바이트 판별 결과) · (g) 400 `VALIDATION_FAILED`(field `file`, `REQUIRED` — 빈 파일 거부, D-048 A-20), 메타데이터·저장 파일 없음 · (h) 415 `UNSUPPORTED_MEDIA_TYPE` · (i)·(j) 415 `FILE_TYPE_NOT_ALLOWED`(확장자 거부 목록·확장자-형식 일치 이중 검사 — D-050, 계약 `uploadTaskAttachment`), 메타데이터·저장 파일 없음
- **AC-223** · US-111 · P0 · Ph6 · API
  - Given T1, 한도 20MB / When 정확히 20MB(20,971,520바이트) PDF · 20MB+1바이트 PDF
  - Then 201 · 413 `PAYLOAD_TOO_LARGE`(저장 디렉터리에 남는 파일 없음)
- **AC-224** · US-111 · P0 · Ph6 · API
  - Given T1 / When 파일명 `../../etc/passwd.txt`(TXT 내용) 업로드
  - Then 201 · 저장 경로는 `TASKFLOW_STORAGE_DIR` 하위의 서버 생성 UUID 키(사용자 파일명 미포함), 저장 디렉터리 밖에 파일이 생기지 않음 · 표시 파일명(`fileName`)은 경로 구분자 문자만 지운 `....etcpasswd.txt` 이고 `/`·`\` 를 포함하지 않는다(FR-230 ② — 계약 `uploadTaskAttachment`, D-049)
- **AC-225** · US-112 · P0 · Ph6 · API+UI
  - Given PNG 첨부 A1, PDF 첨부 A2 / When `GET /attachments/A1/preview` · `GET /attachments/A2/preview` · 첨부 목록 화면
  - Then A1: 200, `Content-Type: image/png`, `Content-Disposition: inline; filename*=UTF-8''…`, `X-Content-Type-Options: nosniff`, `Content-Security-Policy: sandbox; default-src 'none'`, `Cache-Control: private, no-store` · A2: 422 `PREVIEW_NOT_SUPPORTED`(래스터 이미지가 아님 — 다운로드는 200) · 화면: `previewable=false` 인 A2 에는 미리보기 버튼이 없고 다운로드만 있다
- **AC-226** · US-112 · P0 · Ph6 · API+E2E
  - Given 한글 이름 `보고서 최종.pdf` 첨부 / When `GET /attachments/{id}/download`
  - Then 200, `Content-Disposition: attachment; filename*=UTF-8''%EB%B3%B4%EA%B3%A0%EC%84%9C%20%EC%B5%9C%EC%A2%85.pdf`, `X-Content-Type-Options: nosniff` · 받은 바이트의 SHA-256 이 업로드 원본과 같음 · 브라우저 저장 파일명이 `보고서 최종.pdf`
- **AC-227** · US-113 · P0 · Ph6 · API+E2E · **필수 시나리오 #10**
  - Given P1 T1 의 첨부 A1 / When outsider(타 워크스페이스)·wsmember2(같은 워크스페이스, P1 비구성원)가 A1 의 메타 조회·preview·download · 로그아웃 상태에서 download
  - Then 앞의 요청 모두 404 `RESOURCE_NOT_FOUND`(404 동일 응답, 본문에 파일 바이트·파일명 없음) · 로그아웃 상태 401 `AUTHENTICATION_REQUIRED`
- **AC-228** · US-113 · P0 · Ph6 · API
  - Given viewer1 / When T1 에 파일 업로드 · A1 다운로드 · 자기 댓글에 파일 첨부
  - Then 403 `ACCESS_DENIED` · 200 · 201(댓글 첨부는 그 댓글 작성자 — VIEWER 포함, D-044)
- **AC-229** · US-111 · P0 · Ph6 · API+DB
  - Given T1 의 댓글 C1(작성자 pmember1) / When pmember1 이 `POST /comments/C1/attachments` · manager1 이 C1 에 첨부
  - Then 201, 첨부의 `taskId=T1`, `commentId=C1` · manager1 은 403 · DB: 다른 Task 의 댓글과 묶는 INSERT 는 복합 FK 위반
- **AC-230** · US-114 · P0 · Ph6 · API
  - Given pmember1 이 올린 A1 / When viewer1 이 A1 삭제 · pmember1 이 A1 삭제 → A1 download → A1 을 다시 삭제
  - Then 403 · 204(소프트 삭제, 감사 로그 1행) → 404 → 404(삭제된 첨부는 보이지 않으므로 — 댓글 재삭제 204 와의 의도된 차이, D-048 A-17) · manager1 은 남이 올린 첨부도 삭제 가능(204)
- **AC-231** · US-114 · P0 · Ph6 · API
  - Given 보관된 T1 과 그 첨부 A1 / When 업로드 · A1 삭제 · A1 download
  - Then 409 `TASK_ARCHIVED` · 409 `TASK_ARCHIVED` · 200
- **AC-232** · US-113 · P0 · Ph6 · API · (필수 시나리오 #10 보조)
  - Given pmember1 이 A1 다운로드 URL 을 알고 있음 / When pmember1 을 P1 에서 제거한 뒤 같은 URL 요청
  - Then 404 — 권한은 매 요청 검사(URL 을 아는 것은 접근 근거 아님)
- **AC-233** · US-111 · P0 · Ph6 · API
  - Given T1, pmember1, 각 이름의 확장자와 맞는 허용 형식 내용(TXT·PDF) / When 파일명 (a) NFD 로 조합한 `한글.txt` (b) `  보고서.txt  `(앞뒤 공백) (c) 제어 문자 U+0007 이 섞인 `a<U+0007>b.txt` (d) `..\..\notes.txt`(역슬래시 경로) (e) ` / `(공백과 구분자뿐) (f) `.pdf` 로 끝나는 300자 이름 (g) 양방향 재정의 U+202E 가 든 `abc<U+202E>gnp.pdf` (h) 영폭 공백 U+200B 가 든 `a<U+200B>b.pdf` 로 각각 업로드
  - Then (a) 201, `fileName` 이 NFC 로 정규화된 `한글.txt` · (b) 201, `보고서.txt` · (c) 201, `ab.txt`(유니코드 Cc 제거) · (d) 201, `....notes.txt`(구분자 문자 제거) · (g) 201, `abcgnp.pdf` · (h) 201, `ab.pdf`(유니코드 Cf 제거 — RTLO 확장자 위장 방지, D-050) · (a)~(d)·(g)·(h) 의 `fileName` 에 `/`·`\`·제어 문자·서식 문자가 없다 · (e) 400 `VALIDATION_FAILED`(field `file`, `INVALID_VALUE` — 정규화 결과가 빈 이름), 저장 파일 없음 · (f) 201, `fileName` 이 255자(코드 포인트)이고 `.pdf` 로 끝난다(확장자 = 마지막 `.` 부터 보존, 기본 이름 쪽을 자름) · 모두 저장 키는 서버 생성 UUID(파일명과 무관 — FR-230, D-048 A-20, D-049)
- **AC-234** · US-111 · P0 · Ph6 · API
  - Given Task Tm 의 첨부가 직접 첨부 95개 + pmember1 의 댓글 Cx 첨부 5개 = 100개, 첨부가 10개인 pmember1 의 댓글 Cm(T1 에 있음 — T1 의 첨부 합계 10), 첨부가 99개인 Task T99(댓글 없음), 이 데이터에는 삭제된 첨부가 없다 / When pmember1 이 Tm 에 파일 업로드 · Cx 에 파일 첨부 · Cm 에 파일 첨부 · T99 에 파일 업로드
  - Then 422 `LIMIT_EXCEEDED`, 메타데이터·저장 파일 없음 · 422 `LIMIT_EXCEEDED`(Cx 는 5개뿐이지만 Task 상한 100 은 **댓글 첨부를 포함** — D-049) · 422 `LIMIT_EXCEEDED`(댓글 첨부 10) · 201 — Task 첨부 100·댓글 첨부 10(페이지 없는 목록 상한, D-048 A-23)

## F13 개인·프로젝트 통합 대시보드 (AC-241~260)

- **AC-241** · US-121 · P0 · Ph7 · API
  - Given 고정 시계(Seoul 10-25), pmember1 담당 활성 Task: P1 NOT_STARTED 2(마감 10-24·10-27) · IN_PROGRESS 1(마감 10-25) · DONE 1(마감 10-20) · CANCELLED 1, PP-pmember1 NOT_STARTED 1(마감 없음), 보관 1 / When pmember1 이 `GET /dashboard/overview`
  - Then `myTasks` 의 카테고리별 수 NOT_STARTED 3·IN_PROGRESS 1·DONE 1·CANCELLED 1 · 보관 Task 미포함 · 같은 시점 pmember1 의 `GET /projects` 각 항목 `taskCounts.progress` 가 그 프로젝트의 보관되지 않은 Task 로 계산한 `done ÷ (total − cancelled)` 와 같다(프로젝트별 진행률은 overview 가 아니라 이 값 — FR-241) · 화면(SCR-04)에 같은 수와 프로젝트별 진행률 카드 (지연·임박 수는 AC-267, P1)
- **AC-242** · US-122 · P0 · Ph7 · API
  - Given pmember1 이 P1·PP-pmember1 에 담당 Task, 보관 프로젝트 P9 에도 담당 Task / When `GET /dashboard/my-tasks`
  - Then P1·개인 프로젝트 Task 만, 보관 Task·P9 Task 제외 · 기본 정렬 `dueDate,asc`(없음은 뒤) → `priority,desc` → `id` · 페이지 형식 `{items, page, size, totalElements, totalPages}`
- **AC-243** · US-123 · P0 · Ph7 · API+UI · (필수 시나리오 #7 보조)
  - Given AC-144 데이터 / When `GET /dashboard/projects/P1`
  - Then 상태별 수(각 상태 id·이름 ko/en·카테고리)와 카테고리별 수, `progress=0.375` · 화면 "38%" · 모든 Task 가 CANCELLED 인 프로젝트는 `progress=null`, 화면 "—"
- **AC-244** · US-124 · P0 · Ph7 · API · **필수 시나리오 #14**
  - Given pmember1 은 P1 구성원, P2(같은 워크스페이스) 비구성원, P3(W2) 비구성원 — P2·P3 에 지연·임박 Task 다수 / When pmember1 이 overview·my-tasks·overdue·`/dashboard/projects/P1` 조회, `/dashboard/projects/P2`·`/P3` 조회
  - Then 모든 집계 수·목록이 P1·개인 프로젝트 데이터만으로 계산한 기대값과 정확히 같다(P2·P3 Task·프로젝트명·진행률이 응답 어디에도 없음) · P2·P3 대시보드는 404 `RESOURCE_NOT_FOUND`
- **AC-245** · US-124 · P0 · Ph7 · API · (필수 시나리오 #14 보조)
  - Given pmember1 이 볼 수 있는 P1 / When P1 보관 → 대시보드 조회 · pmember1 을 P1 에서 제거 → 조회
  - Then 두 경우 모두 즉시 P1 데이터가 집계·목록에서 빠진다(캐시로 남지 않음)
- **AC-246** · US-121 · P0 · Ph7 · UI
  - Given 담당 Task 0개·프로젝트 0개인 새 사용자 / When SCR-04 진입
  - Then "배정된 업무가 없습니다" + 개인 Todo 빠른 추가 입력, 프로젝트 영역에 "프로젝트 만들기" 안내 · 로딩 중에는 골격 표시

## F14 지연 업무 및 마감 임박 업무 확인 (AC-261~280)

- **AC-261** · US-131 · P1 · Ph5 · API+UNIT
  - Given 시계 `2026-10-25T15:30:00Z`(= Seoul 10-26 00:30, New York 10-25 11:30), Task 마감 10-25(IN_PROGRESS), 담당·조회자 시간대 Seoul 인 사용자와 America/New_York 인 사용자 / When 각자 지연 판정 조회
  - Then Seoul 사용자: 지연(오늘 = 10-26) · New York 사용자: 지연 아님, 마감 임박(오늘 = 10-25)
- **AC-262** · US-131 · P1 · Ph5 · API · (필수 시나리오 #7 보조)
  - Given 마감 10-20 인 DONE·CANCELLED·보관(IN_PROGRESS) Task / When 리스트·overview 지연 판정
  - Then 셋 다 지연 아님(지연 라벨 없음, 지연 수 미포함)
- **AC-263** · US-131 · P1 · Ph5 · UNIT+API
  - Given Seoul 오늘 = 10-25, 활성 Task 마감 10-24·10-25·10-28·10-29 / When 판정
  - Then 10-24 지연 · 10-25 임박(지연 아님) · 10-28 임박(오늘+3, 경계 포함) · 10-29 해당 없음
- **AC-264** · US-131 · P1 · Ph5 · UI+E2E
  - Given 지연 Task·임박 Task / When 리스트(SCR-09)·보드(SCR-10)·내 업무(SCR-05)·상세(SCR-14) 표시
  - Then 지연은 "지연"/"Overdue", 임박은 "마감 임박"/"Due soon" 텍스트 라벨과 아이콘이 함께 보인다 · 스크린리더 접근 가능한 이름에 같은 문구
- **AC-265** · US-132 · P1 · Ph7 · API+E2E · **E2E #11**
  - Given 고정 시계 Seoul 10-25, P1 지연 Task: 담당 pmember1 마감 10-20, 담당 manager1 마감 10-23 / When manager1 이 대시보드 지연 섹션(`GET /dashboard/overdue`) 확인
  - Then 두 Task 가 지연 일수 내림차순(5일 → 2일)으로 프로젝트명·제목·담당자·마감일·지연 일수와 함께 표시 · 항목을 누르면 SCR-14 로 이동
- **AC-266** · US-132 · P1 · Ph7 · API+UI
  - Given AC-265 / When "내 담당만" 켜기
  - Then manager1 담당(10-23) 1건만 · 끄면 다시 2건 · 마감 임박 목록(FR-264)은 마감일 오름차순
- **AC-267** · US-132 · P1 · Ph7 · API+UI
  - Given AC-241 데이터(고정 시계 Seoul 10-25) / When pmember1 이 `GET /dashboard/overview`
  - Then 지연 수 1(마감 10-24 NOT_STARTED) · 마감 임박 수 2(10-25 IN_PROGRESS, 10-27 NOT_STARTED) — DONE(10-20)·CANCELLED·보관 Task 는 세지 않음 · 화면(SCR-04)의 수를 누르면 해당 목록으로 이동

## F15 알림과 활동 이력 (AC-281~300)

- **AC-281** · US-144 · P1 · Ph3 · API+DB
  - Given T1(title "A", 설명 "옛 설명") / When pmember1 이 title 을 "B" 로 수정 · 설명을 "새 설명" 으로 수정 · 수정 트랜잭션이 끝에서 실패하도록 주입한 수정
  - Then 제목 수정: 활동 이력 1행(`type=UPDATED`, `field=TITLE`, `oldValue="A"`, `newValue="B"`, `cause=USER`, `actor`=pmember1, UTC 시각) · 설명 수정: 1행(`field=DESCRIPTION`, `oldValue=null`, `newValue=null` — 본문을 두 벌 남기지 않고 "변경됨"만, D-044) · 실패 건: Task 와 활동 이력 모두 변화 없음 · DB: 모든 활동 이력 행의 `cause` 는 NULL 이 아니고 6종(`USER`·`MEMBER_REMOVED`·`ROLE_CHANGED`·`STATUS_ARCHIVED`·`PARENT_ARCHIVED`·`PARENT_RESTORED`) 중 하나다(D-048 A-02 — 연쇄 변경의 `cause` 단언은 AC-008·026·027·048·050·148)
- **AC-282** · US-144 · P1 · Ph6 · API+UI
  - Given T1 에 변경 3건(그중 1건은 구성원 제거에 따른 담당 해제) / When `GET /tasks/T1/activities` · wsmember2 의 같은 요청
  - Then 최신순 3건(행위자 표시 이름·필드 번역 라벨·이전/이후 값·`cause`) · 연쇄 변경은 화면에 원인(예: "구성원 제거로 담당 해제")이 번역된 문구로 보인다 · wsmember2 404 · 화면 활동 이력 탭에 같은 내용
- **AC-283** · US-141 · P1 · Ph6 · API
  - Given T1 / When manager1 이 담당자를 pmember1 으로 지정 · pmember1 이 자기 자신을 담당자로 지정(다른 Task)
  - Then pmember1 에게 `TASK_ASSIGNED` 1건(actor manager1, task T1) · 자기 지정은 알림 없음
- **AC-284** · US-141 · P1 · Ph6 · API
  - Given T1 담당 pmember1, 참여자 viewer1·manager1, viewer1 의 댓글 C1 / When manager1 이 T1 에 새 댓글 · pmember1 이 C1 에 답글
  - Then 새 댓글: pmember1·viewer1 에게 `TASK_COMMENTED` 각 1건(manager1 은 행위자라 제외) · 답글: viewer1 에게 `COMMENT_REPLIED` 1건만(같은 사건의 `TASK_COMMENTED` 중복 없음), manager1 에게 `TASK_COMMENTED` 1건, pmember1(행위자) 없음
- **AC-285** · US-141 · P1 · Ph6 · API
  - Given 댓글 작성이 커밋 직전에 실패하도록 주입 / When 댓글 작성
  - Then 댓글도 알림도 생성되지 않는다(같은 트랜잭션)
- **AC-286** · US-142 · P1 · Ph6 · API
  - Given 시계 Seoul 10-25, T1 마감 10-27 담당 pmember1 / When 알림 스케줄 작업을 2번 실행 → 마감을 10-28 로 변경 후 다시 실행
  - Then 첫 두 실행 뒤 `TASK_DUE_SOON` 정확히 1건(dedupe 키 `due_soon:T1:2026-10-27`) · 마감 변경 후 새 dedupe 키로 1건 추가(총 2건)
- **AC-287** · US-142 · P1 · Ph6 · API
  - Given T1 마감 10-24, 상태 IN_PROGRESS, 담당 pmember1 / When 스케줄 작업 3번 실행 · T1 이 DONE 인 경우 실행
  - Then `TASK_OVERDUE` 정확히 1건 · DONE 이면 생성 안 됨
- **AC-288** · US-143 · P1 · Ph6 · API
  - Given pmember1 의 미읽음 알림 3건(N1~N3), manager1 의 알림 N9 / When `POST /notifications/N1/read` · `POST /notifications/N9/read` · `POST /notifications/read-all`
  - Then N1 `readAt` 설정, 미읽음 2 · N9 는 404 · 전체 읽음 후 미읽음 0
- **AC-289** · US-143 · P1 · Ph6 · API
  - Given pmember1 이 P1 알림 2건·P2 알림 1건을 받은 뒤 P2 에서 제거됨 / When `GET /notifications`
  - Then 최신순으로 P1 알림 2건만, 미읽음 수도 P2 알림 제외
- **AC-290** · US-143 · P1 · Ph6 · UI
  - Given 헤더 미읽음 배지(가짜 타이머) / When 59초 경과 · 60초 경과 · 탭을 백그라운드로 전환 후 60초
  - Then 59초에는 요청 없음 · 60초에 알림 수 재요청 후 배지 갱신 · 백그라운드에서는 요청 없음

## F16 이메일·비밀번호 인증 (AC-301~320)

- **AC-301** · US-151 · P0 · Ph2 · API+E2E · **E2E #1**
  - Given `GET /auth/csrf` 로 받은 토큰 / When `POST /auth/register {email:" User@Example.com ", password:"Passw0rd!x", displayName:"홍길동", locale:"ko"}`
  - Then 201 · 저장된 이메일 `user@example.com` · `Set-Cookie: TASKFLOW_SESSION=…; HttpOnly; SameSite=Lax`(운영 설정이면 `Secure`) · 곧바로 `GET /auth/me` 200(locale `ko`, timeZone `Asia/Seoul`) · DB 비밀번호 값이 `{bcrypt}$2` 로 시작 · 화면: 대시보드로 이동
- **AC-302** · US-151 · P0 · Ph2 · API
  - Given `user@example.com` 가입됨 / When `USER@example.com` 으로 가입 · 같은 이메일 가입 요청 2건 동시
  - Then 409 `EMAIL_ALREADY_REGISTERED` · 동시 요청은 하나 201·하나 409(500 없음)
- **AC-303** · US-151 · P0 · Ph2 · API+UI
  - Given 가입 / When 비밀번호 7자 · 65자 · 한글 25자(75바이트, 72바이트 초과) · 이메일과 같은 값 · 정확히 8자 · 64자(ASCII)
  - Then 400 `VALIDATION_FAILED`(`TOO_SHORT`) · 400(`TOO_LONG`) · 400 `PASSWORD_POLICY_VIOLATION` · 400 `PASSWORD_POLICY_VIOLATION` · 201 · 201 · 화면: 비밀번호 아래 정책 안내와 오류
- **AC-304** · US-152 · P0 · Ph2 · API+E2E · **E2E #1**
  - Given 가입된 계정 / When 올바른 자격으로 로그인 · 틀린 비밀번호 · 없는 이메일
  - Then 200, 로그인 전후 세션 ID 가 다르고 이전 세션 ID 로 `GET /auth/me` 는 401, `XSRF-TOKEN` 새로 발급 · 틀린 비밀번호와 없는 이메일 둘 다 401 `INVALID_CREDENTIALS` 이고 본문이 같다(`traceId`·`instance` 제외) · 성공·실패 각각 감사 로그 1행
- **AC-305** · US-152 · P0 · Ph2 · API
  - Given 세션은 있으나 CSRF 헤더 없음 또는 틀린 값 / When `POST /auth/login`, `POST /auth/register`, `POST /auth/logout`, `PATCH /tasks/T1`, `DELETE /comments/C1`
  - Then 모두 403 `CSRF_INVALID`, 변화 없음 · `GET` 요청은 CSRF 없이 200
- **AC-306** · US-152 · P0 · Ph2 · API+E2E · **E2E #1**
  - Given 로그인 상태 / When `POST /auth/logout` 후 같은 쿠키로 `GET /auth/me` · 이어서 CSRF 토큰만 붙여(세션 없이) `POST /auth/logout` 을 다시
  - Then 로그아웃 204(세션 쿠키 삭제, 감사 로그 1행) · 이후 401 `AUTHENTICATION_REQUIRED` · 세션 없는 로그아웃도 204(인증이 필요 없는 공개 경로·멱등 — D-048 A-03, CSRF 는 여전히 필요: AC-305) · 화면은 로그인 화면으로
- **AC-307** · US-152 · P0 · Ph2 · API+E2E
  - Given 로그아웃 상태 / When `GET /projects` · 브라우저로 `/projects/P1/board` 접근 후 로그인 · `returnTo` 에 `https://evil.example` · `//evil.example` · `javascript:alert(1)`
  - Then 401 `AUTHENTICATION_REQUIRED` · 로그인 화면 → 로그인 후 `/projects/P1/board` 로 복귀 · 외부·스킴 값은 무시하고 대시보드로 이동
- **AC-308** · US-152 · P0 · Ph2 · API+E2E
  - Given 세션 유휴 만료를 테스트용으로 짧게(예: 1분) 설정 / When 만료 시간 경과 후 요청 · 화면에서 저장 시도
  - Then 401 `AUTHENTICATION_REQUIRED` · 화면은 "세션이 만료되었습니다. 다시 로그인하세요" 안내와 함께 로그인 화면(현재 경로를 `returnTo` 로 보존)
- **AC-309** · US-153 · P0 · Ph2 · API
  - Given 가입된 `user@example.com`, 미가입 `nobody@example.com`, 가짜 `EmailSender` / When 두 이메일로 `POST /auth/password-reset/request`
  - Then 둘 다 202, 본문 같음 · 메일은 가입 계정에만 1통(사용자 로케일 언어) · 메일의 링크는 `TASKFLOW_APP_BASE_URL` 로 시작하는 프런트 경로이고 토큰은 **URL fragment 에만** 있다(`…#token=<토큰>` 형식 — `?` 쿼리 문자열이 없고 `#` 뒤에만 토큰, D-044) · DB 에는 토큰 해시만 · 애플리케이션 로그에 토큰·링크 문자열 없음
- **AC-310** · US-153 · P0 · Ph2 · API+E2E
  - Given 재설정 메일의 링크(`…#token=<토큰>`), 그 사용자의 세션 2개 / When 링크를 열어(SCR-03 이 fragment 의 토큰을 읽어 본문 `token` 으로 보냄) 새 비밀번호로 확정 → 같은 토큰 재사용 → (별도) 발급 31분 뒤 토큰으로 확정
  - Then 확정 204(자동 로그인 없음), 기존 두 세션 모두 이후 401, 새 비밀번호 로그인 200·옛 비밀번호 401, 감사 로그 1행 · 재사용 400 `PASSWORD_RESET_TOKEN_INVALID` · 만료 400 `PASSWORD_RESET_TOKEN_INVALID`(같은 응답)
- **AC-311** · US-154 · P0 · Ph2 · API
  - Given 기본 한도(D-047, 설정값)와 주입된 시계 / When (a) 같은 계정으로 틀린 비밀번호 6회(`login:account` 5회/15분) (b) 15분 경과 후 올바른 비밀번호 (c) 같은 IP 에서 서로 다른 계정으로 로그인 실패 21회(`login:ip` 20회/10분) (d) 같은 IP 에서 서로 다른 이메일로 가입 11회(`register:ip` 10회/시간) (e) 가입된 `user@example.com` 과 미가입 `nobody@example.com` 각각으로 재설정 요청 4회(`reset:account` 3회/시간 — IP 는 서로 다르게) (f) 같은 IP 에서 서로 다른 이메일로 재설정 요청 11회(`reset:ip` 10회/시간)
  - Then (a) 6번째는 429 `RATE_LIMITED` + `Retry-After`(양의 정수 초) · (b) 200 · (c)~(f) 각 한도+1 번째 요청이 429 + `Retry-After` 이고 그 전 요청은 정상 응답(재설정 요청은 가입 여부와 무관하게 202) · (e) 가입·미가입 이메일 모두 4번째가 429 로 같다 — `reset:account` 는 가입 여부와 무관하게 정규화된 제출 이메일로 세므로 429 로 가입 여부가 드러나지 않는다(D-049) · 비밀번호 변경(`password-change:account`)은 AC-313, 워크스페이스 구성원 추가(`member-add:actor`)는 AC-005
- **AC-312** · US-155 · P0 · Ph2 · API+UI
  - Given 로그인 사용자(`GET /auth/me` 의 `version=v`) / When `PATCH /auth/me {displayName:"길동", timeZone:"America/New_York", version:v}` · 같은 `version:v` 로 다시 수정 · `{timeZone:"Mars/Base", version}` · `{timeZone:"+09:00", version}` · `{displayName:<51자>, version}` · `version` 없이 `{displayName:"홍"}`
  - Then 200(`version=v+1`) 후 `GET /auth/me` 에 반영, 화면 시각 표시가 New York 기준으로 바뀜 · 409 `VERSION_CONFLICT`(`currentVersion=v+1` — 다른 탭에서 먼저 바꾼 설정을 덮어쓰지 않음, D-041 C-01) · 400 `VALIDATION_FAILED`(field `timeZone`) · 400(field `timeZone` — 고정 오프셋 불가) · 400(field `displayName`) · 400(field `version`)
- **AC-313** · US-156 · P1 · Ph2 · API
  - Given 세션 A·B 로 로그인한 사용자, 주입된 시계 / When 세션 A 에서 현재 비밀번호를 틀리게 변경 요청 · 올바르게 변경 · (별도 계정) 15분 안에 비밀번호 변경 요청 6회
  - Then 400 `CURRENT_PASSWORD_MISMATCH`(`fieldErrors[].field=currentPassword`, 세션 A 는 유지 — 401 아님) · 204, 세션 A 유지·세션 B 401, 감사 로그 1행 · 6번째 요청은 429 `RATE_LIMITED` + `Retry-After`(`password-change:account` 5회/15분 — D-047)
- **AC-314** · US-154 · P0 · Ph2/6 · API
  - Given 로그 캡처 / When 가입·로그인 실패·로그인·재설정 요청·확정·파일 업로드 수행
  - Then 캡처된 애플리케이션 로그·감사 로그·활동 이력 어디에도 평문 비밀번호, 재설정 토큰·링크, 세션 ID, 쿠키 값, 파일 내용이 없다 · 각 요청 로그 줄에 `traceId` 가 있다

## F17 한국어·영어 UI (AC-321~340)

- **AC-321** · US-161 · P0 · Ph2 · E2E · **E2E #13** · (필수 시나리오 #15 보조)
  - Given 저장된 언어 없는 새 브라우저 / When 로그인 화면 진입 → "English" 선택 → 새로고침
  - Then 처음엔 한국어 · 선택 즉시(새로고침 없이) 모든 문구가 영어 · 새로고침 후에도 영어 · `<html lang>` 이 `ko` → `en` 으로 바뀜
- **AC-322** · US-161 · P0 · Ph2 · API+E2E
  - Given locale `ko` 계정 / When 설정(SCR-17)에서 English 선택 → 로그아웃 → 다른 브라우저 컨텍스트에서 로그인
  - Then 계정 수정 `PATCH /auth/me {locale:"en", version}` 200(`locale=en`, `version` 증가) · 새 컨텍스트 로그인 직후부터 영어 UI
- **AC-323** · US-162 · P0 · Ph1~8 · UNIT+E2E
  - Given ko·en 번역 리소스 / When 키 집합 비교 테스트 · E2E 에서 17개 화면을 en·ko 로 순회
  - Then 두 언어 키 집합이 같다 · 화면 텍스트에 번역 키 형태(예: `task.form.title`)나 다른 언어 하드코딩 문구가 나타나지 않는다
- **AC-324** · US-162 · P0 · Ph8 · E2E · **필수 시나리오 #15** · **E2E #13**
  - Given 같은 시나리오를 ko 와 en 으로 각각 / When 로그인 → 개인 Todo 생성 → TEAM 워크스페이스·프로젝트에서 Task 생성·담당자 지정 → 칸반 상태 변경 → 댓글 작성 → 대시보드 확인
  - Then 두 언어 모두 흐름이 성공한다 · en 에서는 화면 제목·버튼·상태 이름(To Do/In Progress/Done)·우선순위·빈 상태·성공 토스트·검증 오류 문구가 영어, ko 에서는 한국어 · API 요청·응답의 코드 값(`IN_PROGRESS`, `HIGH` 등)은 언어와 무관하게 같다
- **AC-325** · US-163 · P0 · Ph2~7 · UNIT
  - Given 날짜 `2026-11-03`, 숫자 `12345.5`, 비율 `0.375` / When ko·en 으로 형식화
  - Then 날짜 ko `2026. 11. 3.` · en `Nov 3, 2026`(`Intl.DateTimeFormat` dateStyle medium) · 숫자 ko·en `12,345.5` · 비율 `38%`
- **AC-326** · US-163 · P0 · Ph2~7 · UNIT+UI
  - Given 타임스탬프 `2026-10-25T15:30:00Z` / When 시간대 Asia/Seoul·ko, America/New_York·en 으로 표시
  - Then ko 화면 `2026. 10. 26. 오전 12:30` · en 화면 `Oct 25, 2026, 11:30 AM`(같은 순간을 사용자 시간대로)
- **AC-327** · US-165 · P0 · Ph3 · UI · (필수 시나리오 #15 보조)
  - Given 상태 `{nameKo:"진행 중", nameEn:"In Progress", category:IN_PROGRESS}`, 우선순위 `HIGH`, 역할 `VIEWER`, 알림 `TASK_ASSIGNED` / When ko·en 화면 표시
  - Then 각각 "진행 중"/"In Progress", "높음"/"High", "열람자"/"Viewer", 번역된 알림 문구로 보인다 · API 값은 코드 그대로
- **AC-328** · US-164 · P0 · Ph1/2 · UNIT+UI · (필수 시나리오 #15 보조)
  - Given 계약 `ErrorCode` 전체 / When 타입 검사 · 409 `VERSION_CONFLICT` 수신 · 매핑에 없는 코드(테스트용) 수신
  - Then 모든 코드에 ko·en 메시지가 있어야 tsc 통과(하나라도 빠지면 실패) · 현재 언어 메시지 표시(원시 코드 문자열 미노출) · 알 수 없는 코드는 "알 수 없는 오류가 발생했습니다"/"Something went wrong" + `traceId`
- **AC-329** · US-161 · P0 · Ph2 · API
  - Given locale `en` 계정 / When 비밀번호 재설정 요청
  - Then 메일 제목·본문이 영어 · locale `ko` 계정은 한국어
- **AC-330** · US-165 · P0 · Ph2 · API
  - Given 새 이메일 2개 / When 각각 locale `ko`·`en` 으로 가입
  - Then 기본 프로젝트 이름이 "내 할 일" · "My Tasks" · 두 경우 모두 기본 상태는 `nameKo`·`nameEn` 을 둘 다 가진다 · 이후 UI 언어를 바꿔도 프로젝트 이름은 그대로(사용자 데이터)

## F18 권한 검증과 동시 수정 충돌 방지 (AC-341~360)

> 이 블록의 AC-352~360 은 `requirements-v1.md` §0 예외로 F19 위키가 쓴다(아래 F19).

- **AC-341** · US-171 · P0 · Ph2/3/5/6 · API · **필수 시나리오 #1** · **E2E #12**
  - Given `outsider`(W2 OWNER, W1 비구성원), W1 의 P1·T1 / When `GET /projects/P1`, `GET /projects/P1/tasks`, `GET /projects/P1/board`, `GET /tasks/T1`, `PATCH /tasks/T1`, `PATCH /tasks/T1/status`, `PUT /tasks/T1/participants`, `POST /tasks/T1/archive`, `GET·POST /tasks/T1/comments`, `POST /projects/P1/tasks`, `PATCH /projects/P1`
  - Then 모두 404 `RESOURCE_NOT_FOUND`(404 동일 응답) · 각 요청 뒤 P1·T1 변화 없음 · outsider 의 `GET /projects` 와 검색 결과에 P1·T1 없음
- **AC-342** · US-171 · P0 · Ph3 · API · (필수 시나리오 #1 보조)
  - Given `wsmember2`(같은 W1 의 MEMBER, P1 비구성원) / When AC-341 과 같은 요청 집합
  - Then 결과도 AC-341 과 같다(같은 워크스페이스라도 프로젝트 비구성원은 404)
- **AC-343** · US-172 · P0 · Ph2/3 · API
  - Given `requirements-v1.md` §4.1 매트릭스 / When 각 행의 동작을 허용 역할과 거부 역할로 각각 실행(매개변수화)
  - Then 허용 역할은 2xx, 읽을 수 있는 거부 역할은 403 `ACCESS_DENIED`, 읽을 수 없는 사용자는 404 · 예: viewer1 `PATCH /tasks/T1` 403, pmember1 필드 정의 생성 403, pmember1 프로젝트 설정 수정 403
- **AC-344** · US-172 · P0 · Ph3/8 · E2E · **E2E #12**
  - Given outsider 로 로그인 / When 브라우저 주소창에 W1 의 `/projects/P1/tasks/T1` 직접 입력 · viewer1 로 같은 Task 열기
  - Then outsider: "찾을 수 없거나 접근 권한이 없습니다" 화면, 제목·설명 등 데이터가 DOM 에 없음, 홈으로 이동 버튼 · viewer1: Task 내용은 보이고 편집 컨트롤 비활성, 저장 시도 UI 없음, 댓글 입력은 가능
- **AC-345** · US-173 · P0 · Ph3 · API · **필수 시나리오 #9**
  - Given T1 `version=3` 을 pmember1·manager1 이 각자 조회 / When pmember1 `PATCH {title:"A", version:3}` → manager1 `PATCH {title:"B", version:3}`
  - Then pmember1 200(`version=4`) · manager1 409 `VERSION_CONFLICT`, `currentVersion=4` · `GET /tasks/T1` 의 `title="A"`(B 는 저장되지 않음 — 조용한 덮어쓰기 없음)
- **AC-346** · US-173 · P0 · Ph2~6 · API · (필수 시나리오 #9 보조)
  - Given 각 리소스의 최신 version 보다 1 작은 version / When 상태 변경, 일정 변경, 참여자 교체, Task 보관·복원, 프로젝트 수정, 워크스페이스 이름 수정, 필드 정의 수정, 마일스톤 수정(P1), 워크플로 상태 수정(P1), 댓글 수정·삭제(삭제는 `version` 쿼리), 그리고 계정 설정 수정(`PATCH /auth/me`)·워크스페이스 구성원 역할 변경·프로젝트 구성원 역할 변경·팀 수정(P1)·전환 규칙 교체(P1)(D-041 C-01)
  - Then 모두 409 `VERSION_CONFLICT` + `currentVersion`, 변화 없음
- **AC-347** · US-173 · P0 · Ph3 · API
  - Given T1 / When `version` 없이 `PATCH /tasks/T1 {title:"C"}` · `PUT /tasks/T1/participants {participantIds:[]}`
  - Then 400 `VALIDATION_FAILED`(field `version`), 변화 없음
- **AC-348** · US-173 · P0 · Ph3 · UI+E2E
  - Given SCR-14 에서 T1 편집 중, 다른 사용자가 T1 을 먼저 저장 / When 저장
  - Then 409 수신 → 최신 T1 을 다시 받아 충돌 대화상자 표시("다른 사용자가 먼저 변경했습니다") · "내 변경 다시 적용" 선택 시 최신 `version` 으로 내 입력값을 재전송해 200 · "버리기" 선택 시 최신 값 표시 · 선택 전에는 추가 저장 요청 없음 · 대화상자는 포커스를 가두고 닫히면 저장 버튼으로 포커스 복귀
- **AC-349** · US-173 · P0 · Ph3 · API · (필수 시나리오 #9 보조)
  - Given T1 `version=0` / When 같은 `version:0` 으로 서로 다른 PATCH 2건을 동시에(100회 반복)
  - Then 매번 정확히 1건 200, 1건 409 · 최종 `version=1` · 결과 값은 200 받은 요청의 값
- **AC-350** · US-174 · P1 · Ph5 · UI
  - Given AC-348 상황에서 제목·마감일이 서로 다르게 바뀜 / When 충돌 대화상자 표시
  - Then 바뀐 필드마다 "내 값 / 최신 값" 이 나란히 보이고(색 외에 라벨로 구분), 같은 필드는 표시하지 않는다
- **AC-351** · US-171 · P0 · Ph3/6 · API
  - Given viewer1 화면에는 숨겨진 동작(Task 보관, 첨부 업로드, 필드 정의 생성) / When 같은 API 를 직접 호출
  - Then 403 `ACCESS_DENIED`, 변화 없음 — 서버가 권한을 검사한다(숨김은 보안 수단이 아님)

## F19 위키 — v1.0 뒤 기능 (AC-352~377)

> 결정 D-123~D-127, 설계 ADR-013, 요구 FR-349~366·NFR-224~233(`requirements-v1.md` §5.19·§6.13). 번호는 블록 규칙의 예외로 연속(`requirements-v1.md` §0) — 위키 umbrella 의 AC-W01~26 과의 대응은 ADR-013 §9(AC-W*n* = AC-(351 + *n*)).
> 머리줄: US 없음(`—`) · 우선순위 `—`(v1.0 뒤 기능 — §5.19) · Ph9 · 검증 수준 · **카드**(구현 계획 §5H). 이 블록에만 쓰는 검증 수준: DOC = 문서 확인(grep), CONTRACT = 계약 lint·계약 드리프트 테스트, GATE = 팩토리 전체 게이트.
> 기준 데이터: 별도 언급이 없으면 §0 의 `W1`(TEAM)·`W2`(`outsider`) 를 쓰고, `W1` 의 위키에 페이지가 있다. 오류 코드 `WIKI_MOVE_INVALID`·`WIKI_FILE_REFERENCE_INVALID` 는 카드 W2 가 계약 `ErrorCode` 에 넣는다.

- **AC-352** · — · — · Ph9 · DOC · W1
  - Given 카드 W1 의 문서 변경 / When `grep -c 'D-12[3-7] ·' docs/development/decision-log.md` 와 문서 확인
  - Then 5 · `docs/architecture/decisions/ADR-013-wiki.md` 존재 · `requirements-v1.md` 와 이 문서에 FR-349·NFR-224·AC-352 부터 매긴 위키 항목 · `implementation-plan.md` §5H 에 카드 W1~W14
- **AC-353** · — · — · Ph9 · CONTRACT · W2
  - Given 카드 W2 의 계약 변경 / When `REDOCLY_TELEMETRY=off npx --yes @redocly/cli@2.71.0 lint contracts/openapi.yaml` · `cd apps/api && ./gradlew test --tests 'com.taskflow.contract.*'` · `cd apps/web && npm run typecheck && npm run test`
  - Then `contracts/openapi.yaml` 에 위키 오퍼레이션 15개(`listWikiPages`·`createWikiPage`·`getWikiPage`·`updateWikiPage`·`replaceWikiPageContent`·`moveWikiPage`·`trashWikiPage`·`listWikiTrash`·`restoreWikiPage`·`purgeWikiPage`·`listWikiPageFiles`·`uploadWikiPageFile`·`downloadWikiFile`·`previewWikiFile`·`deleteWikiFile`) — 각각 `x-taskflow-status: planned`·`x-taskflow-phase: 9` — 와 `ErrorCode` 값 `WIKI_MOVE_INVALID`·`WIKI_FILE_REFERENCE_INVALID` · redocly exit 0 · 계약 테스트 통과 · typecheck·웹 테스트 통과
- **AC-354** · — · — · Ph9 · DB · W3
  - Given 빈 MariaDB(Testcontainers) / When 마이그레이션 테스트가 `V10__create_wiki_tables.sql` 까지 적용하고 제약을 시험
  - Then Flyway 버전 10, `flyway_schema_history` 10행 · 다른 워크스페이스의 부모 → FK 오류 1452 · `parent_id = id` → CHECK 실패 · `deleted_at`·`deleted_by`·`trash_root_id` 는 셋이 함께 NULL 이거나 함께 값(아니면 실패) · `content` 는 `JSON_VALID` 이고 1,048,576 바이트 이하(아니면 실패) · `wiki_files` 행은 같은 워크스페이스의 페이지만 가리킬 수 있다
- **AC-355** · — · — · Ph9 · UNIT · W3
  - Given `ArchitectureRulesTest` 의 `MODULES` 에 `wiki`, 허용 목록에 wiki → attachment, workspace, identity, shared / When `cd apps/api && ./gradlew test --tests 'com.taskflow.architecture.*'`
  - Then 통과 · ADR-001 §3.3 표에 같은 줄
- **AC-356** · — · — · Ph9 · API · W4
  - Given `outsider`(W1 비구성원)와 W1 의 존재하는 페이지 ID / When 그때까지 구현된 모든 위키 엔드포인트를 호출
  - Then 모두 404 `RESOURCE_NOT_FOUND`, 무작위 UUID 와 같은 본문(404 동일 응답) · 다른 워크스페이스의 ID 로 제목이 새지 않는다
- **AC-357** · — · — · Ph9 · API · W4
  - Given W1 의 페이지들 / When `listWikiPages` · `afterPageId` 를 준 `createWikiPage` · 낡은 `version` 으로 이름 바꾸기
  - Then 목록은 부모·position 순 · 새 페이지가 맞는 위치에 들어가고 형제가 빽빽하게 다시 매겨진다 · 이름 바꾸기는 409 `VERSION_CONFLICT`, 제목 그대로
- **AC-358** · — · — · Ph9 · API · W4
  - Given W1 의 트리 / When 자기 아래 또는 자손 아래로 이동 · 결과 깊이가 11 인 이동 · 대상 부모의 자식이 아닌 `afterPageId` 로 이동 · (동시성) 합치면 순환이 되는 두 이동 — A 를 B 의 자손 아래로, B 를 A 의 자손 아래로 — 을 동시에
  - Then 422 `WIKI_MOVE_INVALID` · 422 `LIMIT_EXCEEDED` · 409 · 동시 이동은 정확히 하나만 성공하고 트리는 비순환
- **AC-359** · — · — · Ph9 · API · W4
  - Given 페이지가 2,000개인 워크스페이스(휴지통 페이지 포함 셈) / When 2,001번째 페이지 생성
  - Then 422 `LIMIT_EXCEEDED`
- **AC-360** · — · — · Ph9 · API · W5
  - Given 자손이 3단계인 페이지 / When 휴지통으로 보냄 → 목록·GET → 복원(원래 부모가 살아 있을 때 / 그사이 그 부모가 휴지통에 갔을 때) → MEMBER 가 영구 삭제 → ADMIN 이 영구 삭제 · 10단계 묶음 영구 삭제 · 부모가 영구 삭제된 다른 휴지통 묶음 확인
  - Then 자손까지 모두 숨는다(목록에서 빠지고 GET 404) · 복원은 원래 부모 아래로, 부모가 휴지통이면 루트의 맨 뒤로 · MEMBER 403, ADMIN 204 이고 행이 없어진다 · 10단계 묶음이 FK 오류 없이 잎부터 지워진다 · 그 다른 묶음은 `parent_id` NULL · 감사 행 `WIKI_PAGE_TRASHED`·`WIKI_PAGE_RESTORED`·`WIKI_PAGE_PURGED` 가 있다
- **AC-361** · — · — · Ph9 · API · W5
  - Given 역할 표(FR-364) / When MEMBER 가 남이 만든 페이지를 휴지통으로 · 만든 사람이 휴지통으로 · 그 묶음을 보내지 않은 MEMBER 가 복원 · ADMIN/OWNER 가 복원·영구 삭제
  - Then 403 · 200 · 403 · 허용 · 가드 깨뜨려 보기(역할 검사를 빼면 테스트가 빨강) 기록
- **AC-362** · — · — · Ph9 · API · W6
  - Given 페이지 / When `replaceWikiPageContent` 를 낡은 `version` · 1 MiB 를 넘는 본문 · JSON 이 아닌 Content-Type · CSRF 헤더 없이 · 휴지통 페이지에
  - Then 409, 본문 그대로 · 413 `PAYLOAD_TOO_LARGE`, 서버는 상한 + 1 바이트까지만 읽는다 · 415 `UNSUPPORTED_MEDIA_TYPE` · 403 `CSRF_INVALID` · 404
- **AC-363** · — · — · Ph9 · API · W6
  - Given 페이지 / When 다음을 담은 문서를 저장: 알 수 없는 노드 유형 · 알 수 없는 속성이나 키 · 텍스트가 아닌 노드의 마크 · 빈 텍스트 노드 · 표 안의 표 · href `javascript:alert(1)`·`␠JaVaScRiPt:x`(앞 공백)·`java<TAB>script:x`·`data:text/html,x`·`vbscript:x`·`//evil.example`·`/\evil`·2,049자 URL · `/api/v1/wiki/files/{uuid}/preview` 밖의 이미지 src · 중복 키 · 위키 파일 경로 벡터(href 와 src 각각 — ADR-013 §3.7): `/api/v1/wiki/files/{id}/preview?x=1`·`/api/v1/wiki/files/{id}/download#a`·`/api/v1/wiki/files/{id}/download/`(끝 `/`)·대문자 UUID·`/API/V1/WIKI/FILES/{id}/download`·`/api/v1/wiki/files/{id}/other`·`/api/v1/wiki/files/not-a-uuid/download`·`/api/v1/wiki/%66iles/{id}/preview`(퍼센트 인코딩)·`/api/v1/wiki/x/../files/{id}/preview`(점 조각)·퍼센트 인코딩한 점 조각(한 번 디코드한 뒤 판정 — 대소문자 무관): `/api/v1/wiki/x/%2e%2e/files/{id}/download`·`/api/v1/wiki/x/.%2e/files/{id}/download`·`/api/v1/wiki/x/%2E./files/{id}/preview`·`/api/v1/wiki/x/%2E%2E/files/{id}/download`·`/docs/%2e/x`·`https://<앱 호스트>/api/v1/wiki/files/{id}/download`(절대 URL)·이미지 src `/api/v1/wiki/files/{id}/download` · 노드 깊이 33 · ADR-013 §3.5 표에 없는 노드·마크·속성 · §3.5 범위 밖 속성 값(링크 `rel="nofollow"`·`target="_self"`·`class` 문자열, `codeBlock` `language` `JSON`·`c_cpp`, 501 자 `alt`) / (정상) 제목·중첩 목록·링크·colspan/rowspan 표가 있는 문서 · 노드 깊이 32 문서
  - Then 거부는 모두 400 `VALIDATION_FAILED` 와 `doc` 아래 필드 경로 · 정상 문서는 저장되고 GET 이 같은 정규형 JSON 을 돌려준다 · 가드 깨뜨려 보기 기록
- **AC-364** · — · — · Ph9 · API · W6
  - Given 다른 워크스페이스의 위키 파일 ID·무작위 UUID·저장된 본문에 이미 있는 파일 참조 / When 앞의 둘을 새 참조로 넣어 저장 — 세 형식 각각: href `/api/v1/wiki/files/{id}/download`·href `/api/v1/wiki/files/{id}/preview`·이미지 src `/api/v1/wiki/files/{id}/preview` · 이미 있던 참조의 파일을 지우거나 영구 삭제한 뒤 다시 저장 · 낡은 `version` 과 무효 참조를 한 요청에
  - Then 세 형식 모두 422 `WIKI_FILE_REFERENCE_INVALID` · 저장된다(이미 있던 참조는 계속 저장할 수 있다) · 409 `VERSION_CONFLICT`(409 가 422 보다 먼저 — ADR-013 §3.6)
- **AC-365** · — · — · Ph9 · API · W7
  - Given W1 의 위키 페이지 / When ADR-008 §8 점검표를 그대로 옮긴 업로드·미리보기·내려받기 시험
  - Then CSRF 는 헤더로만(multipart `_csrf` 필드 → 403) · 정확히 20 MB 허용, 20 MB + 1 바이트는 413 problem · `.png` 이름의 HTML/SVG/PDF → 415 `FILE_TYPE_NOT_ALLOWED` · 파일명 정규화(`../`·RTLO) · 한 페이지의 101번째 살아 있는 파일 422 `LIMIT_EXCEEDED`(99 에서 동시 경쟁 포함) · 미리보기는 계약 헤더, PDF 미리보기 422 `PREVIEW_NOT_SUPPORTED` · 비구성원 404 · 휴지통 페이지의 파일 404 · 지운 파일 404, 다시 지우기도 404 · MEMBER 가 남의 파일 삭제 403
- **AC-366** · — · — · Ph9 · API · W7
  - Given 고아 파일 정리 켬·드라이런 끔(P8-T22), 살아 있는 위키 파일과 진짜 고아 파일 / When 정리 실행
  - Then 위키 파일의 blob 은 남고 진짜 고아는 지워진다 · `ActiveStorageKeys.hasAnyRow()` 가 `wiki_files` 를 센다
- **AC-367** · — · — · Ph9 · API · W7
  - Given 파일이 있는 휴지통 묶음 / When 영구 삭제 · 롤백을 강제한 영구 삭제 · multipart 요청을 여러 경로로
  - Then `wiki_files` 행이 지워지고 커밋 뒤 blob 도 지워진다 · 롤백이면 행과 blob 이 모두 남는다 · `MultipartGateFilter` 는 기존 두 경로 말고는 POST `/api/v1/wiki/pages/{id}/files` 에서만 multipart 를 받는다(그 테스트를 넓힌다)
- **AC-368** · — · — · Ph9 · UI · W8
  - Given Vitest + RTL, FakeApi / When MainNavigation·트리·휴지통 화면을 렌더하고 키보드로 조작
  - Then MainNavigation 이 "위키"(ko)·"Wiki"(en)를 보이고 `/workspaces/{currentId}/wiki` 로 연결 · 트리는 `role=tree`, 항목에 `aria-level`·`aria-setsize`·`aria-posinset`·`aria-expanded` · Up·Down·Left·Right·Home·End·Enter 가 APG 대로 · 생성·이름 바꾸기·휴지통이 키보드만으로 된다 · 휴지통 화면이 목록·복원·(ADMIN 으로) 영구 삭제 · 제목 필터가 트리를 좁힌다
- **AC-369** · — · — · Ph9 · UI · W9
  - Given Vitest, 트리 / When Alt+Shift+Up/Down/Right/Left · 이동 대화상자를 키보드로 · 포인터 끌기 중 놓을 곳 확인과 Escape
  - Then 순서 바꾸기·들여쓰기·내어쓰기가 되고 기대한 `{parentId, afterPageId}` 로 `moveWikiPage` 를 부른다 · 라이브 영역이 이동마다 알린다 · 대화상자가 키보드로 동작한다 · 끌기 중에 그 페이지와 자손은 놓을 곳이 아니고 Escape 는 요청 없이 취소한다
- **AC-370** · — · — · Ph9 · UI · W10
  - Given Vitest, 편집기 / When `# `·`- `·`1. `·`> `·`**b**`·`` `c` `` 입력 · 저장 · 저장 응답 409 · 저장하지 않은 채 다른 곳으로 이동 · 1 MiB 를 넘는 문서 저장
  - Then 제목·글머리 목록·번호 목록·인용·굵게·코드가 된다 · 저장은 페이지 `version` 을 보낸다 · 충돌 대화상자가 열리고 초안이 남는다 · 확인을 묻는다 · 저장할 수 없고 크기 안내가 보인다
- **AC-371** · — · — · Ph9 · UNIT · W10
  - Given `apps/web/src/features/wiki`, 클라이언트 링크 규칙, 고정한 TipTap 클라이언트 스키마 / When `dangerouslySetInnerHTML`·`innerHTML`·`generateHTML` 기반 렌더링을 넣음 · AC-363 의 href 벡터(위키 파일 경로 벡터 포함)와 http·https·mailto·`/` 상대 링크를 규칙에 넣음 · 외부 링크를 렌더 · 스키마의 모든 노드·마크를 한 번씩 담은 문서를 직렬화한 공유 픽스처를 프런트 테스트와 백엔드 검증기에 넣음(ADR-013 §3.5) · `rel="nofollow"`·`target="_self"`·`class` 가 든 `<a>`, `language-JSON`·`language-c_cpp` 코드 블록, 501 자 `alt`·`title` 의 `<img>` 를 HTML 로 스키마에 해석해 `getJSON()` 한 문서를 같은 공유 픽스처에 더함
  - Then 테스트가 실패한다 · 같은 벡터를 거부하고 http·https·mailto·`/` 상대 링크는 받는다 · 외부 링크는 `rel="noopener noreferrer nofollow"` · 스키마의 노드·마크·속성 키 집합이 ADR-013 §3.5 표와 같고 서버가 그 픽스처를 거부 없이 정규형으로 왕복한다 · 해석한 문서의 링크 `rel`·`target`·`class` 는 확장이 고정한 값, `language` 는 `json` 과 null, `alt`·`title` 은 500 자이고 서버 검증기가 거부 없이 받는다(ADR-013 §3.5 클라이언트 정규화)
- **AC-372** · — · — · Ph9 · UNIT · W11
  - Given Vitest, Excel 형식 클립보드 픽스처(StartFragment 주석·`<style>`·`class=xl..`·colspan/rowspan·`<th>` 가 있는 text/html, 따옴표 안 여러 줄 셀이 있는 text/plain TSV), 웹 페이지 클립보드 픽스처(`rel`·`target`·`class` 가 든 링크 하나) / When 붙여넣기 · TSV 만 · 기존 표 안에 · 10,000 셀을 넘는 붙여넣기 · Mod+Shift+V · 코드 블록 안 · Excel·웹 페이지 픽스처를 붙여넣은 문서를 `getJSON()` 해 공유 픽스처(AC-371)에 더함
  - Then 병합 셀을 지킨 기대한 셀 격자, style 속성 없음 · TSV 만 있어도 표 · 기준 셀부터 덮어쓰고 표를 늘린다 · 거부되고 문서 그대로 · 일반 텍스트 · 텍스트로 남는다 · 모든 속성이 ADR-013 §3.5 범위 안이고(링크 `rel`·`target`·`class` 는 확장이 고정한 값) 서버 검증기가 거부 없이 받는다
- **AC-373** · — · — · Ph9 · UI · W12
  - Given Vitest, FakeApi / When PNG 와 PDF 를 편집기에 끌어 놓기 · 업로드 단추 · 실패하는 업로드(415·413·422 상한) · 페이지 파일 패널에서 삭제
  - Then 업로드 뒤 놓은 위치에 인라인 이미지(미리보기 src, alt = 이름)와 링크(내려받기 href) · 단추는 커서 위치에 넣는다 · 대응 문구를 보이고 아무것도 넣지 않는다 · 패널이 파일을 나열하고 삭제 때 죽은 링크 경고를 보인다
- **AC-374** · — · — · Ph9 · UNIT · W13
  - Given Vitest, 서식 문서 / When 서식 → Markdown → 서식 · 병합 셀이나 밑줄이 있는 문서에서 Markdown 편집 시작 · Markdown 에 `javascript:` 링크 입력 · 정보 문자열이 `JSON`·`c_cpp`·`ts` 인 펜스와 링크·위키 이미지를 담은 Markdown 을 서식으로 바꿔 `getJSON()` 해 공유 픽스처(AC-371)에 더함
  - Then 제목 1~6·중첩 목록·굵게·기울임·취소선·인라인 코드·코드 블록·인용·링크·위키 이미지·병합 없는 GFM 표가 보존된다 · 평탄화 경고가 먼저 보인다 · 그 링크는 버려지고 저장할 수 없다 · `language` 는 `json`·null·`ts` 이고 모든 속성이 ADR-013 §3.5 범위 안이며 서버 검증기가 거부 없이 받는다
- **AC-375** · — · — · Ph9 · E2E · W14
  - Given 실제 스택 / When `cd apps/web && CI=1 npm run e2e`(ko 다크·en 라이트 두 프로젝트, 새 `e2e-15-wiki` 스펙)
  - Then 두 프로젝트에서 통과: 3단계 트리 만들기 · 키보드와 끌기로 이동 · Markdown 입력 규칙으로 편집·저장 · 합성 paste 이벤트(text/html + text/plain 의 DataTransfer)로 Excel 형식 붙여넣기 → 병합 셀이 있는 표 · 단추로 파일 업로드 → 링크가 200·`Content-Disposition: attachment` 로 내려받아진다 · PNG 끌어 놓기 → 인라인 이미지 · 비구성원 URL → 접근 불가 화면(404) · 휴지통·복원 · 위키 화면 axe serious/critical 0 · 기존 143 테스트 그대로 통과
- **AC-376** · — · — · Ph9 · GATE · W14
  - Given 마지막 브랜치 / When 팩토리 전체 게이트
  - Then 빌드·`./gradlew test`·`npm run test`·lint·typecheck·redocly lint 통과 · 위키 오퍼레이션 15개 모두 `x-taskflow-status: implemented` · 보안 검토에 위키(XSS·링크 스킴·붙여넣은 HTML·파일 참조·권한·업로드)의 열린 CRITICAL/HIGH 0
- **AC-377** · — · — · Ph9 · DOC · W14
  - Given 마지막 브랜치 / When 문서 확인
  - Then `current-status.md`(결과·수·위키 청크 크기)·CLAUDE.md §3 수·`docs/api/README.md` 단계 표와 §16·§17·`testing-strategy.md`·`security-review.md`·`architecture-overview.md`(남은 카드 표시 0 — 구체적인 카드 번호를 찾는 `grep -c '계획 — 카드 W[0-9]' docs/architecture/architecture-overview.md` 가 0. 표기 줄과 작성 줄의 일반형 "[계획 — 카드 Wn]" 은 숫자가 없어 세지 않는다)가 갱신됐다 · P-12 추적성 점검에서 검증 수준이 API·DB·UNIT·UI·E2E·CONTRACT 인 위키 AC 가운데 테스트 태그가 없는 것 0 — DOC·GATE 수준인 AC-352·AC-376·AC-377 은 테스트 태그 대상이 아니고 문서 확인(grep)과 팩토리 게이트 기록으로 검증한다


## WBS — v1.0 뒤 기능 (AC-378~393)

> 결정 D-128~D-133, 설계 ADR-014, 요구 FR-367~380·NFR-234~241(`requirements-v1.md` §5.20·§6.14). 번호는 블록 규칙의 예외로 연속(`requirements-v1.md` §0) — WBS umbrella 의 AC 16개(순서대로 1~16)와의 대응은 ADR-014 §9(umbrella *n* 번째 = AC-(377 + *n*)).
> 머리줄: `US` · 우선순위 `—`(v1.0 뒤 기능 — §5.20) · Ph9 · 검증 수준 · **카드**(구현 계획 §5I). umbrella AC 가 여러 카드에 걸치면 카드를 모두 적고, 본문의 (a)(b)… 앞에 그 부분을 맡는 카드를 적는다 — 마지막에 적은 카드가 그 AC 를 완성한다. 검증 수준 DOC·CONTRACT·GATE 는 F19 블록과 같은 뜻. PERF = `./gradlew perfTest` 기록(게이트 아님 — NFR-123 방식).
> 기준 데이터: 별도 언급이 없으면 §0 의 `P1`(MEMBER `pmember1`·VIEWER `viewer1`·비구성원 `wsmember2`)·`P2`. "깊이 d" 는 최상위 = 0 인 깊이, "n단계" 는 n = d + 1. 오류 코드 `SCHEDULE_DERIVED` 는 카드 WBS-06 이 계약 `ErrorCode` 에 넣었다(57개). 카드별 main 커밋은 ADR-014 §8, 잰 수치(AC-389)는 D-128~D-131 의 "구현 결과"·testing-strategy §12 "WBS-13 실행 결과".

- **AC-378** · — · — · Ph9 · DB · WBS-02
  - Given 빈 MariaDB(Testcontainers) / When `cd apps/api && ./gradlew test --tests 'com.taskflow.migration.*'`
  - Then 통과 · V11 이 V10 뒤에 적용되고 `MigrationFilesTest`·`MigrationHistoryTest` 가 V1~V11 을 나열 · `tasks` 에 `depth`·`parent_depth` 컬럼이 없고 `wbs_position` 이 있다 · `fk_tasks__tasks__parent` = `(project_id, parent_task_id)` → `tasks(project_id, id)` · `ck_task_activities__cause` 가 `SUBTASK_ROLLUP` 을 받는다
- **AC-379** · — · — · Ph9 · DB · WBS-02
  - Given 앞 버전(V10)까지 적용하고 한 단계 부모들을 넣은 DB(한쪽 날짜만 있는 자식들만 가진 부모 포함, 그리고 자식과 맞지 않는 날짜를 가진 **보관된 부모** — 함께 보관된 자식(`archived_via_parent=true`)과 스스로 보관된 자식(`archived_via_parent=false`)을 가짐) / When V11 적용
  - Then 모든 형제 묶음의 `wbs_position` = 65,536 × (`created_at`, `id`) 순위 · 보관되지 않은 자식이 있는 보관되지 않은 부모의 시작/마감 = 자식 구간의 최소/최대(그 픽스처도 시작 ≤ 마감) · 보관된 부모의 시작/마감 = `archived_via_parent=true` 자식들의 구간(스스로 보관된 자식은 세지 않는다) · 행의 다른 컬럼(`version`·`updated_at`)은 그대로, 활동·알림 행 없음
- **AC-380** · US-027·US-046 · — · Ph9 · API · WBS-04·WBS-05
  - Given P1 / When (a) WBS-04: 사슬 1 → 1.1 → 1.1.1 → 1.1.1.1 → 1.1.1.1.1 을 `createTask` 로 만들고 6단계를 만든다 · 201번째 자식(보관된 것 포함해 셈)·뿌리의 2,000번째 보관되지 않은 자손(뿌리를 포함한 하위 트리 2,001)을 만든다 · P2 의 Task 를 `parentTaskId` 로 준다 · 보관되지 않은 자손이 1,999 인 뿌리 R 의 자손 S(와 그 하위 트리)를 `updateTask` 로 R 안의 다른 부모 아래로 옮기고, 같은 S 를 보관되지 않은 자손이 1,999 인 다른 뿌리 R2 아래로 옮긴다 (b) WBS-05: 높이 2 인 하위 트리를 깊이 3 Task 아래로 `moveTask` · 자기 자손 아래로 `moveTask` · `afterTaskId` = `taskId` · P2 의 Task 를 `afterTaskId` 로 준다 · 낡은 `version` 과 P2 의 Task 를 `parentTaskId` 로 함께 준다 · (c) 의 S 를 보관되지 않은 자손이 1,999 인 다른 뿌리 R2 아래로 `moveTask` (c) WBS-05 — 성공 경로: 다른 부모 아래 `afterTaskId` 뒤로 `moveTask` · `afterTaskId` = null 로 `moveTask` · 같은 부모 안에서 순서만 바꾸는 `moveTask` · 지금 자리 그대로인 `moveTask`(같은 부모, `afterTaskId` = 보관되지 않은 바로 앞 형제) · 보관되지 않은 자손이 1,999 인 뿌리 R 의 자손 S(와 그 하위 트리)를 R 안의 다른 부모 아래로 `moveTask`(같은 뿌리 안의 들여쓰기·내어쓰기)
  - Then (a) 5단계까지 201 · 6단계는 422 `INVALID_PARENT_TASK` · 201번째 자식과 2,000번째 자손은 422 `LIMIT_EXCEEDED`(1,999번째 자손까지는 201) · S 를 R 안에서 옮기는 `updateTask` 는 200(같은 뿌리 — 뿌리의 자손 수가 그대로라 자손 한도를 보지 않는다, D-128) · S 를 R2 아래로 옮기는 `updateTask` 는 422 `LIMIT_EXCEEDED` (b) 깊이 초과·순환 이동·`afterTaskId` = `taskId` 는 422 `INVALID_PARENT_TASK` · 다른 프로젝트 `parentTaskId`·`afterTaskId` 는 무작위 UUID 와 같은 422 본문이고 남의 행 잠금을 기다리지 않는다(`LockWaits`) · 낡은 `version` + 다른 프로젝트 부모는 409 가 아니라 422(소속 사전 판정이 먼저 — D-131) · S 를 R2 아래로 옮기는 `moveTask` 는 422 `LIMIT_EXCEEDED` · (a)(b) 의 거부는 모두 변화 없음 (c) 옮긴 Task 는 `afterTaskId` 바로 뒤(null 이면 형제 맨 앞)이고 version+1 · 부모가 바뀐 이동만 활동 UPDATED `PARENT_TASK`, 순서만 바꾼 이동은 활동 없음 · 지금 자리 그대로인 이동은 200 이고 version·활동 변화 없음 · 옮긴 Task 의 자손은 부모·version 이 그대로이고 새 자리 아래에 따라온다(`getTask` 의 `ancestors`·`subtasks`) · 자손이 1,999 인 R 안에서 S 를 옮기는 `moveTask` 는 200(같은 뿌리 안은 자손 한도를 보지 않는다 — D-128)이고 R 의 보관되지 않은 자손은 1,999 그대로
- **AC-381** · US-046 · — · Ph9 · API · WBS-03·WBS-04·WBS-05·WBS-06
  - Given P1 의 트리, 경쟁마다 50회 / When (a) WBS-04: 두 이동의 순환 경쟁 — `a` 를 `b` 아래로 ∥ `c` 를 `d` 아래로(`b` 는 `c` 의 자식, `d` 는 `a` 의 자식) · 최대 깊이에서 자식 생성 ∥ 그 부모를 깊게 하는 이동 (b) WBS-03 → WBS-06(카드마다 자기 경로를 더한다): 보관 연쇄 ∥ 잎 일정 변경 ∥ 마일스톤 연결 ∥ `moveTask` (c) WBS-03 → WBS-06 — `support/LockWaits` 결정적 경우: 옮겨져 조상 `id` 가 자손보다 큰 A(깊이 0)·B(A 의 자식 — SQL 픽스처)에서 마일스톤 연결 {A, B} ∥ 사슬 잠금 A → B(WBS-03: A 의 보관 연쇄, WBS-06: B 아래 잎 일정 변경의 집계 사슬)를 한쪽이 기다리는 상태로 차례로
  - Then 두 이동이 함께 커밋되지 않는다 · 깊이 > 5 가 생기지 않는다 · 500·1213 이 0 · (c) 마일스톤 연결이 깊이 단계마다 한 문장으로 A 를 B 보다 먼저 잠가 두 요청 모두 1213 없이 끝난다
- **AC-382** · US-027 · — · Ph9 · API · WBS-03·WBS-06
  - Given 5단계 트리, 그중 3단계 Task 하나(와 그 하위 트리)는 사용자가 먼저 보관해 둠 / When (a) WBS-03: 최상위 Task 보관 → 복원 · (따로) 부모가 보관된 4단계 Task 복원 (b) WBS-06: 저장된 날짜가 함께 보관된 자식들과 맞지 않는 보관된 요약 P(그 하위 트리 안의 요약 하나도 맞지 않음 — V11 전 데이터처럼 SQL 픽스처)를 복원
  - Then (a) 보관: 보관되지 않았던 모든 자손이 `archivedViaParent=true`·활동 원인 `PARENT_ARCHIVED` · 복원: 바로 그 행들만 복원되고 version 이 오른다, 먼저 보관한 3단계 Task 와 그 하위 트리에서 멈춘다 · 4단계 단독 복원은 409 `PARENT_ARCHIVED` (b) 같은 트랜잭션에서 복원된 하위 트리의 요약이 아래에서 위로(가장 깊은 단계부터 P 까지) 다시 계산되고 그다음 P 의 조상 사슬 — 끝에 P·그 안의 요약·조상의 저장된 날짜 = 새로 계산한 값, 바뀐 요약마다 활동 원인 `SUBTASK_ROLLUP`
- **AC-383** · US-028 · — · Ph9 · API · WBS-06
  - Given 5단계 트리 / When 깊이 4 잎의 날짜 변경 · 깊이 3 Task 아래 날짜 있는 자식 생성 · 날짜 있는 하위 트리를 다른 부모 아래로 `moveTask` · 날짜 있는 유일한 자식 보관 → 다시 복원 · 날짜 있는 잎이 첫 자식을 얻음(날짜 없는 자식 / 날짜 있는 자식 — 생성·이동) · 요약에 `startDate` 나 `dueDate` 를 담은 `PATCH /tasks/{요약}`(지금과 같은 값 포함) · 요약에 `changeTaskSchedule` · 무작위 연산 ≥ 500 개(속성 테스트)
  - Then 조상 4개의 시작/마감이 같은 트랜잭션에서 바뀐다 · 생성은 새 자식의 사슬, 이동은 옛 사슬과 새 사슬, 보관·복원은 그 Task 의 사슬이 다시 계산된다 · 보관 뒤 부모는 남은 자식들의 범위 또는 null · 첫 자식을 얻은 잎은 자식들의 범위를 갖는다(날짜 없는 자식뿐이면 시작·마감 null) · `SCHEDULE_DERIVED` 는 둘 다 422, 값이 지금과 같아도 422, 변화 없음 · 요약의 version 은 날짜가 실제로 바뀔 때만 오르고 그때 활동 UPDATED `START_DATE`/`DUE_DATE`·원인 `SUBTASK_ROLLUP` · 집계는 알림 행을 만들지 않는다(`notifications` 행 수 그대로) · 끝에 모든 요약의 저장된 날짜 = 새로 계산한 값
- **AC-384** · US-028 · — · Ph9 · API · WBS-07
  - Given 잎이 DONE 2·IN_PROGRESS 1·CANCELLED 1·보관 1 인 요약, 잎이 모두 CANCELLED 인 요약, 잎 하나 / When 리스트·트리·보드·타임라인·상세 조회
  - Then 요약 `progress = {done: 2, total: 3}` · 잎이 모두 CANCELLED 인 요약은 `{done: 0, total: 0}` · 잎 `progress = null` · 다섯 응답이 같은 값(`TaskViewConsistencyIntegrationTest`)
- **AC-385** · US-057 · — · Ph9 · API · WBS-03·WBS-06
  - Given 트리와 서로 관계없는 요약 둘 / When (a) WBS-03: Task 와 그 조상 사이, 그 자손 사이의 `addTaskDependency` · 관계없는 두 요약 사이의 `addTaskDependency` (b) WBS-06: 그 간선의 `scheduleConflict`
  - Then 조상·자손 간선은 422 `DEPENDENCY_CYCLE` · 두 요약 사이는 201 · `scheduleConflict` 는 집계된 날짜로 계산된다
- **AC-386** · US-045 · — · Ph9 · API · WBS-04·WBS-07·WBS-08
  - Given 형제 1.1·1.2·1.3 이 있는 트리 / When (a) WBS-04: `getTask` 의 `subtasks`, 깊이 3 Task 의 `getTask` 와 그 아래 `createTask` 응답의 `ancestors` (b) WBS-07: 목록·타임라인의 코드, 1.2 보관 뒤 코드, 대시보드 목록 (c) WBS-08: 담당자 필터를 건 `getTaskTree` · 다른 프로젝트 `rootTaskId` · 맞는 노드와 맥락 행이 합쳐 2,000 을 넘는 필터
  - Then (a) `subtasks` 는 (`wbs_position`, `id`) 순 · `ancestors` 는 뿌리 → 부모 순서의 `TaskRef`(깊이 3 이면 셋, 최상위면 빈 배열) (b) 코드는 보관되지 않은 형제의 (`wbs_position`, `id`) 순이고 1.2 를 보관하면 1.3 이 1.2 가 된다 · 보관된 Task 와 대시보드 목록의 코드는 null · `Timeline.tasks` 는 WBS 전위 (c) 트리는 맞는 노드와 그 조상(`matched=false`) · 다른 프로젝트 `rootTaskId` 는 빈 결과 · 필터가 있어도 노드는 최대 2,000 이고 맥락 행도 센다(전위 앞부분, `truncated: true`)
- **AC-387** · — · — · Ph9 · CONTRACT · WBS-05·WBS-06·WBS-08
  - Given 그 카드의 계약 변경 / When `REDOCLY_TELEMETRY=off npx --yes @redocly/cli@2.71.0 lint contracts/openapi.yaml` · `cd apps/api && ./gradlew test --tests 'com.taskflow.contract.*' --tests 'com.taskflow.security.*'`
  - Then redocly exit 0 · 계약 드리프트 테스트 통과(구현 ⊆ 매핑, `ErrorCode` enum 에 `SCHEDULE_DERIVED` — WBS-06, P-21 오류 코드 보고 갱신) · `moveTask`(WBS-05)·`getTaskTree`(WBS-08)가 `x-taskflow-status: implemented` · 새 접근 행렬 테스트(`HierarchyAccessMatrixSecurityTest`)가 둘 다를 덮는다: `moveTask` VIEWER 403, 둘 다 비구성원 404, `parentTaskId`·`afterTaskId`·`rootTaskId` 존재 오라클 없음
- **AC-388** · — · — · Ph9 · API · WBS-07·WBS-08
  - Given Task 20·100·2,000 개 프로젝트 / When `ListSqlStatementCountIntegrationTest` 와 보드·타임라인(WBS-07)·트리(WBS-08) 변형 · 깊이 4 잎의 `changeTaskSchedule` 과 `moveTask` 의 쓰기 응답(WBS-07) · perfTest 계획 가드
  - Then 세 크기에서 문장 수가 같다(쓰기 응답 포함 — 쓰기 응답은 골격 문장을 내지 않는다, D-131) · 새 문장의 `tasks` 전체 훑기 0
- **AC-389** · — · — · Ph9 · PERF · WBS-03·WBS-05·WBS-06·WBS-07·WBS-08·WBS-13
  - Given 대표 규모 시드 + 5단계 트리로 묶은 활성 2,000 Task 프로젝트 / When `cd apps/api && ./gradlew perfTest`(WBS-13 이 한 번 — 앞 카드는 자기 시나리오: WBS-03 보관·복원, WBS-05 최상위 다시 매기기, WBS-06 잎 일정 변경, WBS-07·WBS-08 읽기)
  - Then 기록: 보드·타임라인·트리 p95 < 1,000 ms · `listTasks` p95 < 500 ms(NFR-122) · 20,000 Task 시나리오에서 전체 훑기 없음 · 깊이 4 잎 일정 변경 p95 < 200 ms(응답 조립 포함) · 2,000 노드 하위 트리의 보관·복원 시간(목표 < 3 s) · 대표 규모 20,000 Task 프로젝트의 최상위 `wbs_position` 다시 매기기를 일으키는 `moveTask` 시간(기록 — 상한 없는 비용의 수용, NFR-238)
- **AC-390** · US-036·US-045·US-046·US-056 · — · Ph9 · UI · WBS-09·WBS-10·WBS-11·WBS-12
  - Given Vitest, FakeApi / When `cd apps/web && npm run test`
  - Then (a) WBS-09: 트리그리드 키 ↑ ↓ → ← Home End Enter · ARIA(`aria-level`·`aria-setsize`·`aria-posinset`·`aria-expanded`, 가상화 아래 `aria-rowindex`) · 5단계 행에 "하위 추가" 없음 · 트리/평평 모드가 새로고침(URL)에 남는다 (b) WBS-10: Alt+Shift+→ ← ↑ ↓ 와 행 메뉴의 들여쓰기·내어쓰기·이동(첫 형제 들여쓰기·최상위 내어쓰기·깊이 5 는 막힘), 409/422 되돌리기, 날짜 있는 잎 아래로 들여쓰면 그 잎의 날짜가 자식 범위(또는 빈 값)로 바뀐 것을 라이브 영역이 알린다 (c) WBS-11: 간트 요약 막대는 끌기 손잡이가 없고 접근 가능한 이름에 "요약" 과 진척, 접힌 행과 그 화살표는 그리지 않는다 (d) WBS-12: 보드 카드의 WBS 코드와 요약 배지, `rootTaskId`·`leafOnly` 가 새로고침(URL)에 남는다
- **AC-391** · US-036·US-045·US-046·US-056 · — · Ph9 · E2E · WBS-13
  - Given 실제 스택 / When `cd apps/web && CI=1 npm run e2e`(ko 다크·en 라이트 두 프로젝트, 새 `e2e-16-wbs.spec.ts`)
  - Then 두 프로젝트에서: 리스트에서 3단계 트리를 만들고 키보드로 들여쓰기·내어쓰기 → 코드 1·1.1·1.1.1 · 간트에서 잎의 날짜를 바꾸면 요약 막대가 움직인다 · 보드를 최상위 노드와 잎만으로 거른다 · 리스트·타임라인·보드 axe serious/critical 0 · 모든 spec(기존 147 + 새것) 통과, 기대 밖 실패 0
- **AC-392** · — · — · Ph9 · GATE · WBS-02~WBS-14(카드마다) · 마지막 WBS-14
  - Given 각 카드의 브랜치 / When `cd apps/web && npm run lint && npm run typecheck && npm run build` · `cd apps/api && ./gradlew build`(ArchUnit 포함) · 팩토리 게이트
  - Then 모두 통과 · `apps/web/package.json`·`apps/api` 빌드 파일에 새 의존성 없음 · WBS-14 에서 계층 경로 보안 검토의 열린 CRITICAL/HIGH 0
- **AC-393** · — · — · Ph9 · DOC · WBS-01·WBS-14
  - Given 그 카드의 문서 변경 / When 문서 확인
  - Then (a) WBS-01: `grep -cE '^## D-1(2[89]|3[0-3]) ·' docs/development/decision-log.md` = 6, D-017 이 `Superseded by D-128`, D-018 개정 · `requirements-v1.md`·이 문서에 FR-367·NFR-234·AC-378 부터 매긴 WBS 항목 · 명세·ERD 에 V11 설계 · `docs/api/README.md` 의 한도·오류 표에 깊이 5·자손 1,999·`SCHEDULE_DERIVED`(계획) · ADR-011 §3.4 와 `architecture-overview.md` §7.3 L3b 에 새 잠금 순서 · `implementation-plan.md` §5I 에 카드 WBS-01~14 (b) WBS-14: D-128~D-133 에 잰 수치, "계획" 표시 정리(`architecture-overview.md` §7.3 L3b 포함 — §5I.3 WBS-14 목록), `current-status.md`·CLAUDE.md §3 의 검증된 수(백엔드 테스트·vitest·E2E·perfTest)·README 기능 목록 갱신


## 위키 UX — UX-01 개정 (AC-394~416)

> 결정 D-138(사용자 요청·결정 2026-12-13), 요구 FR-366·FR-362 개정(`requirements-v1.md` §5.19 — FR 추가 없음). 번호는 WBS 다음부터 연속(`requirements-v1.md` §0) — 카드 요구 산출물의 AC-A~AC-W 를 글자 순서대로 매겼다(AC-A = AC-394 … AC-W = AC-416).
> 머리줄: US 없음(`—`) · 우선순위 `—` · Ph9 · 검증 수준 · 카드 UX-01(`T-20261213-111850-8acf`). 검증 수준 DOC·GATE 는 F19 블록과 같은 뜻. E2E 는 `e2e-15-wiki.spec.ts` 의 새 테스트 하나(ko 다크·en 라이트), 1280 × 800.

- **AC-394** · — · — · Ph9 · E2E · UX-01
  - Given 실제 스택, 자식이 있고 접힌 부모 페이지 / When 실제 마우스로 그 화살표를 두 번 누르고(`locator.click()`·`page.mouse`), 그다음 부모의 제목을 누름
  - Then 첫 누름에 `aria-expanded=true`·자식 보임, 둘째에 `false`·자식 숨음 · 그동안 주소 그대로·`POST …/move` 0 · 제목 누름은 그 페이지 주소로 간다
- **AC-395** · — · — · Ph9 · UI · UX-01
  - Given Vitest, `Element.prototype.setPointerCapture` 를 `vi.fn()` 으로 / When 부모 화살표에 마우스 pointerdown(`pointerType` mouse, button 0) · 행 제목에 pointerdown · 화살표 클릭
  - Then 화살표 누름은 캡처를 부르지 않고 제목 누름은 부른다 · 화살표 클릭은 `aria-expanded` 를 바꾸고 페이지를 열지 않는다(경로 그대로) — 고침을 빼면 빨강
- **AC-396** · — · — · Ph9 · UI · UX-01
  - Given 트리(Vitest·E2E) / When 행의 "+"(`wiki:actions.addChildFor({title})`)를 누르고 제목을 쳐 Enter
  - Then 그 단추는 `tabIndex -1` · 그 페이지의 그룹 안에 `wiki:form.newTitle` 입력(`aria-level` = 부모 + 1, 부모 `aria-expanded=true`) · Enter 로 자식이 생긴다(E2E 는 API 로 다시 읽어 `childTitles(parent)` 에 있음) · 주소 그대로 · 새 제목 행과 이름 바꾸는 행에는 "+" 가 없다
- **AC-397** · — · — · Ph9 · UI · UX-01
  - Given Vitest / When 트리 머리의 마지막 컨트롤에서 Tab, 다시 Tab
  - Then 트리 항목 하나에 닿고 다음 Tab 은 트리를 떠난다 · 트리 항목 안의 모든 단추는 `tabIndex -1` · 화살표는 `aria-hidden=true` 이고 tabindex 없음 · 기존 `WikiTree.test.tsx`·`WikiTreeMove.test.tsx`(APG 키·Shift+F10·문맥 메뉴·Alt+Shift 이동·끌기)가 그대로 통과(선택자 변경 없음)
- **AC-398** · — · — · Ph9 · UI · UX-01
  - Given 트리(Vitest·E2E) / When 머리의 "모두 펼치기"(`wiki:tree.expandAll`) · "모두 접기"(`wiki:tree.collapseAll`) — 제목 필터 없이, 그리고 필터 중에
  - Then 펼치기 뒤 자식 있는 모든 페이지의 항목이 `aria-expanded=true` · 접기 뒤 `aria-level=1` 항목만 그려진다(필터 중에는 보이는 부모 모두 접힘, 검색어 그대로) · 누른 단추가 포커스를 지킨다
- **AC-399** · — · — · Ph9 · UI · UX-01
  - Given 트리 / When 렌더(Vitest) · 화면(E2E)
  - Then `role=tree` 의 접근 가능한 설명이 `wiki:tree.hint` 이고 그 글을 가진 요소는 Mantine `VisuallyHidden` · E2E 에서 그 요소의 상자는 1 × 1 px 이하 · grep: `WikiTree.tsx` 가 보이는 `Text` 로 `tree.hint` 를 그리지 않는다
- **AC-400** · — · — · Ph9 · UI · UX-01
  - Given Vitest / When 토글 `wiki:tree.filterToggle` 로 필터를 접고 펴기 · 검색어를 친 채 접기 · 다시 마운트
  - Then 토글에 `aria-expanded`·`aria-controls` · 접히면 `wiki:tree.filterLabel` 입력이 DOM 에 없다 · 펴면 그 입력에 포커스 · 검색어를 친 채 접으면 검색어가 지워지고(모든 행이 돌아옴, `role=status` 영역은 마운트된 채 비어 있음) 포커스는 토글 · 다시 마운트하면 접힘이 localStorage 에서 돌아온다
- **AC-401** · — · — · Ph9 · E2E · UX-01
  - Given 1280 × 800, ko·en / When 패널 토글 `wiki:tree.panelToggle` 을 누름 · `page.reload()` · 다시 누름 · 800 px 너비
  - Then 처음 `aria-expanded=true`, 누른 뒤 nav 상자 너비 ≤ 48 px·트리와 휴지통 링크 안 보임·화면 열이 넓어짐·`aria-expanded=false`·포커스는 토글 · 새로고침 뒤에도 접힘 · 펴면 접기 전 펼친 가지가 그대로 펼쳐져 있고 필터 글도 그대로 · md 아래 접힌 패널은 토글 한 줄 막대(높이 ≤ 60 px). Vitest(`WikiPages.test.tsx`): 같은 토글, 숨겨진 채 마운트된 트리, 다시 마운트 뒤 복원
- **AC-402** · — · — · Ph9 · UI · UX-01
  - Given `WikiFiles.test.tsx` 와 E2E / When 파일 영역의 토글 `wiki:files.toggle` 로 접고 다른 페이지·편집기를 엶
  - Then 영역 이름 `wiki:files.title` 그대로(기존 테스트 그대로) · 목록을 받으면 두 상태 모두 제목 옆에 `wiki:files.count({count})` · 토글에 `aria-expanded`·`aria-controls` · 접으면 목록이 접근성 트리에 없다 · 다른 페이지와 편집기에서도 접힌 채 · 빈 localStorage 의 기본은 펼침
- **AC-403** · — · — · Ph9 · E2E · UX-01
  - Given 2단계 항목과 1단계 항목 / When 연결선 의사 요소의 계산된 스타일을 읽음 · `wiki-tree.css` grep
  - Then 2단계 노드는 점선(`dotted` — 세로 inline-start 테두리와 가로 눈금)·`pointer-events: none`, 1단계 노드는 연결선 없음 · 새 규칙에 `#hex`·`rgb(` 색 리터럴이 없고 `.tf-wiki-tree-ghost` 규칙 밖에 물리 left/right 속성이 없다
- **AC-404** · — · — · Ph9 · E2E · UX-01
  - Given 중첩 행 / When `dragWithMouse(…, { whileDragging })` 로 그 행의 가운데와 위쪽 4분의 1 위
  - Then 그 행이 `data-drop='inside'`·`'before'` 이고 계산된 outline 또는 box-shadow 가 `none` 이 아니다 · Escape 는 아무것도 옮기지 않는다 · 기존 E2E-15 키보드·마우스 이동이 그대로 통과
- **AC-405** · — · — · Ph9 · E2E · UX-01
  - Given 1280 × 800 / When 행과 단추의 계산된 스타일·상자
  - Then `.tf-wiki-tree-row` 의 font-size 14px·min-height ≥ 28px · 화살표·"+"·"…"·머리 단추(필터 토글·모두 펼치기·모두 접기)·패널 토글·파일 토글이 각각 24 × 24 px 이상
- **AC-406** · — · — · Ph9 · E2E · UX-01
  - Given 정밀 포인터 / When 현재도·포커스도·호버도 아닌 행 · 그 행에 `hover()` · 현재 페이지의 행
  - Then "+"·"…" 의 계산된 불투명도 0 → 1 · 현재 페이지 행은 1 · grep: `wiki-tree.css` 에 `@media (hover: none), (pointer: coarse)` 에서 1 로 두는 규칙과 전환을 없애는 `prefers-reduced-motion` 규칙
- **AC-407** · — · — · Ph9 · E2E · UX-01
  - Given 1280 × 800, API 로 만든 약 40 페이지 / When nav 와 트리 스크롤 상자를 재고 그 위에서 휠
  - Then nav 의 position 은 sticky, 높이 ≤ 화면 높이 − 56 px · 트리 상자는 `overflow-y: auto` 이고 scrollHeight > clientHeight · 휠은 트리만 스크롤하고 `window.scrollY` 는 그대로
- **AC-408** · — · — · Ph9 · E2E · UX-01
  - Given 새 E2E 테스트, ko(다크)·en(라이트) / When `checkScreen` — 연결선과 호버한 행, "+" 로 연 새 제목 입력, 접힌 필터, 접힌 패널, 파일을 접은 페이지
  - Then 모두 axe serious/critical 0 (인라인 제목 입력의 저장·취소는 이름 있는 아이콘 단추 — Vitest 가 새 제목 행과 이름 바꾸는 행 안에 항목 이름 밖의 글자가 없음을 확인)
- **AC-409** · — · — · Ph9 · UI · UX-01
  - Given Vitest, 2,000 페이지 / When `WikiTree` 를 그리고 모두 펼치기
  - Then 트리 항목 2,000 · 문서 전체에 `.mantine-Menu-dropdown`·`role=tooltip` 0 · 위키 패널 안 `.mantine-Popover-dropdown` 0, 문서 전체 Popover 수는 펼치기 전과 같다(앱 머리의 언어 선택이 닫힌 Popover 하나를 늘 둔다) · grep: `WikiTree.tsx` 에 Tooltip·Popover·Collapse import 없음
- **AC-410** · — · — · Ph9 · UNIT · UX-01
  - Given 새 문자열 / When `tests/i18n/keys.test.ts` · `npm run lint`
  - Then 새 키가 모두 `src/i18n/ko/wiki.json`·`en/wiki.json` 에 있다 · lint(jsx-a11y 포함) 0
- **AC-411** · — · — · Ph9 · GATE · UX-01
  - Given 이 카드의 diff(실제 기준 `e6d0b05` — INF-01 이 `apps/web/package.json` 스크립트와 `apps/api` 테스트를 바꾼 뒤) / When `git diff --stat`
  - Then `apps/web/package.json`·`package-lock.json` 변경 없음(새 의존성 없음) · `apps/api`·`contracts/`·`database/` 아래 변경 없음
- **AC-412** · — · — · Ph9 · GATE · UX-01
  - Given worktree / When `cd apps/web && npm run lint && npm run typecheck && npm run test && npm run build` · 팩토리 전체 게이트(빌드·테스트·lint·`integration_test` = E2E 전체)
  - Then 모두 통과 — E2E 에 새 E2E-15 테스트(ko·en) 포함
- **AC-413** · — · — · Ph9 · DOC · UX-01
  - Given 문서 / When grep
  - Then `requirements-v1.md` 의 FR-366 개정(①~⑧ — 화살표 클릭·"+"·모두 펼치기/접기·필터 접기·숨긴 키 안내·연결선·옆 패널 레일·sticky·기억하는 접기)과 FR-362 개정(파일 접기와 수), §0 의 다음 빈 번호 문장 · 이 문서의 AC-394~416 · 새 테스트마다 `AC-nnn` 이름이나 `@AC-nnn` 태그
- **AC-414** · — · — · Ph9 · DOC · UX-01
  - Given 문서 / When grep
  - Then `decision-log.md` 에 D-138(사용자 결정 2026-12-13·고른 기본값)과 변경 이력 행 · `testing-strategy.md` §5.5 에 AC-394~416 → 테스트 표와 E2E-15 행의 새 테스트 · `current-status.md` 에 이 카드 줄 · CLAUDE.md §3 의 web 테스트·E2E 수가 이 카드에서 잰 수
- **AC-415** · — · — · Ph9 · DOC · UX-01
  - Given README / When grep
  - Then 영어 "Wiki editor"·"### Wiki" 와 한국어 "위키 편집기"·"### 위키" 의 페이지 트리 줄이 화살표 누르기로 접기/펴기, 하위 페이지 "+", 모두 펼치기/접기, 트리 패널·검색·파일 접기를 말한다 · 보이는 키 안내가 있다고 쓰지 않는다
- **AC-416** · — · — · Ph9 · DOC · UX-01
  - Given E2E 스택(원격 샌드박스) / When `npm run readme:gifs -- -g '12-|13-'`
  - Then `docs/images/readme/12-wiki-editor.gif`·`13-wiki-files-trash.gif` 가 다시 만들어지고(git diff 에 둘 다) 다른 GIF 는 그대로 · `e2e/readme/readme.capture.ts` 가 두 장면을 그대로 돈다

---

## 부록 A. 필수 테스트 시나리오 15종 → AC 색인

| # | 시나리오 | 대표 AC | 보조 AC |
|---|---|---|---|
| 1 | 다른 워크스페이스 사용자의 프로젝트·Task 읽기·수정 차단 | AC-341 | AC-010, AC-028, AC-342 |
| 2 | 주 담당자 1명 | AC-181 | AC-182 |
| 3 | 참여자 중복 방지 | AC-183 | AC-184 |
| 4 | 프로젝트에 속하지 않은 상태 지정 차단 | AC-142 | AC-143 |
| 5 | 다른 프로젝트 사용자 정의 필드 사용 차단 | AC-167 | — |
| 6 | 필수 사용자 정의 필드 누락 시 저장 거부 | AC-170 | AC-171 |
| 7 | 완료·취소 구분 | AC-144 | AC-243, AC-262 |
| 8 | 의존성 순환 차단 | AC-106 | AC-107 |
| 9 | 오래된 버전 수정 시 충돌 | AC-345 | AC-014, AC-346, AC-349 |
| 10 | 권한 없는 사용자의 파일 미리보기·다운로드 차단 | AC-227 | AC-232 |
| 11 | 댓글·대댓글 작성자와 부모 관계 | AC-202 | AC-201 |
| 12 | 보관된 Task 처리 정책 일관성 | AC-049, AC-052 | AC-048, AC-050, AC-051 |
| 13 | 사용자 정의 필드 유형과 값 일치 | AC-168 | AC-169 |
| 14 | 대시보드의 접근 불가 프로젝트 데이터 비노출 | AC-244 | AC-245 |
| 15 | 한국어·영어 모두에서 주요 흐름 작동 | AC-324 | AC-321, AC-327, AC-328 |

## 부록 B. 블록별 AC 수

| 기능 | AC 범위 | 수 |
|---|---|---|
| F1 | AC-001~016 | 16 (폐기 1: AC-012) |
| F2 | AC-021~035 | 15 |
| F3 | AC-041~054 | 14 |
| F4 | AC-061~070 | 10 |
| F5 | AC-081~091 | 11 |
| F6 | AC-101~113 | 13 |
| F7 | AC-121~128 | 8 |
| F8 | AC-141~153 | 13 |
| F9 | AC-161~176 | 16 |
| F10 | AC-181~187 | 7 |
| F11 | AC-201~212 | 12 |
| F12 | AC-221~234 | 14 |
| F13 | AC-241~246 | 6 |
| F14 | AC-261~267 | 7 |
| F15 | AC-281~290 | 10 |
| F16 | AC-301~314 | 14 |
| F17 | AC-321~330 | 10 |
| F18 | AC-341~351 | 11 |
| F19 위키(v1.0 뒤) | AC-352~377 | 26 |
| WBS(v1.0 뒤) | AC-378~393 | 16 |
| 위키 UX(UX-01 — v1.0 뒤 개정) | AC-394~416 | 23 |
| **합계** | | **272** (유효 271 — P0-T08 에서 14 추가·1 폐기, 2026-11-24 위키 카드 W1 에서 26 추가, 2026-12-06 WBS 카드 WBS-01 에서 16 추가, 2026-12-13 UX-01 에서 23 추가 — D-138) |
