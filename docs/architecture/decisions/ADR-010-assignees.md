# ADR-010: 주 담당자 1명과 복수 참여자

| 항목 | 내용 |
|---|---|
| 날짜 | 2026-10-25 |
| 근거 결정 | D-020(담당자·참여자), D-019·D-019a(복합 FK·구성원 제거), D-019b(소유자 불변식), D-013(역할), D-014(내 업무), D-009(version), D-026(`TASK_ASSIGNED`), D-027(활동 이력), D-041 P-03(구성원 제거 절차 — USER 값·보관된 Task 포함), D-044(VIEWER 강등 시 담당 해제, 활동 원인), D-047(참여자 50), D-048 A-02(`cause` enum) |
| 관련 | ADR-011(동시성·활동 이력), ADR-012(알림), `architecture-overview.md` §4.3, 계약 `createTask`·`updateTask`·`replaceTaskParticipants`·`listProjectMembers`·`updateProjectMember`·`removeProjectMember` |
| 갱신 | 2026-10-25 P0-T08-ADR — 오류 코드를 계약에, 활동 이력 값을 계약 `TaskActivity` 스냅샷 형식에 맞춤 |

## 1. 상태

**Accepted** — 주 담당자 `assignee_id` 1명(NULL 허용, 프로젝트의 **명시적** 구성원 + 역할 MANAGER/MEMBER — 아니면 422 `ASSIGNEE_NOT_ALLOWED`), 참여자 `task_participants`(구성원, 역할 무관, 중복 불가 — 아니면 422 `PARTICIPANT_NOT_ALLOWED`), 참여자는 권한을 주지 않음, 담당자와 참여자 중복 허용, `PUT …/participants` 전체 교체(멱등), 구성원 제거 시 배정 해제·참여 삭제·USER 값 삭제를 **보관된 Task 포함**해 같은 트랜잭션에서(D-019a·D-020·D-041 P-03).
**Accepted (D-044·D-047·D-048 A-02)** — 역할이 VIEWER 로 바뀌면 담당 해제(§3.5, `cause = ROLE_CHANGED`), 참여자 최대 50명(§3.3 — 스키마 `maxItems` 라 400), 시스템 연쇄 변경의 활동 원인 `cause`.
**계약에 정의됨** — 담당자 후보 목록은 명시적 구성원만(§3.5, `listProjectMembers`), 참여자 교체는 변경이 있을 때만 활동 이력(`replaceTaskParticipants`).
**Proposed** — 같은 집합 교체 시 `version` 을 올리지 않는 no-op 규칙(§3.3).

## 2. 문맥과 문제

- 원본 §1.4: "업무 참여자와 리소스 접근 권한을 동일한 개념으로 취급하지 않는다." 필수 시나리오 2(담당자 한 명), 3(참여자 중복 방지).
- 책임은 한 사람이 지고(“내 업무” = 나에게 배정된 Task, D-014), 함께 일하는 사람은 여럿일 수 있다.
- 구성원 구조가 바뀔 때(제거·역할 변경) 담당·참여 데이터가 규칙을 어긴 채 남으면 안 된다 — 그리고 그 정리는 project 모듈의 사건이 task 모듈 데이터를 바꾸는 **순환 함정**이다.

## 3. 선택한 결정

### 3.1 주 담당자 (D-020)

| 규칙 | 강제 방법 |
|---|---|
| Task 당 0~1명 | `tasks.assignee_id` 단일 컬럼(NULL 허용) — 구조상 둘을 넣을 수 없다 |
| 프로젝트 구성원이어야 한다 | 복합 FK `(project_id, assignee_id) → project_members(project_id, user_id)`(`fk_tasks__project_members`, D-019). API: 명시적 구성원이 아니면 422 `ASSIGNEE_NOT_ALLOWED` — 사용자가 아예 없든 다른 곳에만 있든, 구성원 행이 없는 워크스페이스 OWNER/ADMIN(암묵적 MANAGER)이든 같은 응답(존재 여부 비공개, overview §6) |
| 역할이 MANAGER 또는 MEMBER | 앱 검사 — 역할은 FK 로 표현할 수 없다. VIEWER → 422 `ASSIGNEE_NOT_ALLOWED`(비구성원과 같은 코드 — 계약) |

### 3.2 참여자 (D-020)

| 규칙 | 강제 방법 |
|---|---|
| 중복 불가 | PK `(task_id, user_id)` |
| 프로젝트 구성원(역할 무관) | 복합 FK `(project_id, task_id) → tasks(project_id, id)`, `(project_id, user_id) → project_members(project_id, user_id)` — 범위 컬럼이 앞(D-041 P-07). API: 구성원이 아니면 422 `PARTICIPANT_NOT_ALLOWED` |
| **권한을 주지 않는다** | 접근 서비스(`ProjectAccessService`·`TaskAccessService`)는 `task_participants` 를 읽지 않는다. 참여자인 VIEWER 도 Task 를 수정할 수 없다(403) |
| 담당자와 별개 | 담당자가 자동으로 참여자가 되지 않고, 둘 다여도 된다 |

### 3.3 API 의미

| 동작 | 엔드포인트 | 규칙 |
|---|---|---|
| 담당자 지정·해제 | 생성 시 `assigneeId`, 수정 `PATCH /tasks/{id}` 의 `assigneeId`(생략=유지, `null`=해제 — ADR-006 §3.2) | `version` 필수 |
| 참여자 교체 | `PUT /tasks/{id}/participants` `{participantIds: [...], version}`(계약 `ReplaceTaskParticipantsRequest`) | 전체 교체·멱등(D-020). 요청 안 중복 ID → 400 `VALIDATION_FAILED`(필드 오류 `DUPLICATE`). 비구성원 → 422 `PARTICIPANT_NOT_ALLOWED`. 변경이 있을 때만 활동 이력(계약). **[Proposed]** 결과 집합이 지금과 같으면 no-op — `version` 일치 확인은 하되 증가하지 않는다. 불일치는 집합이 같아도 409 `VERSION_CONFLICT`(규칙 일관성) |
| 참여자 수 상한 (D-047) | | Task 당 **50명** — 요청 목록 길이라 스키마 `maxItems: 50` → 51명 이상은 400 `VALIDATION_FAILED`(`TOO_LONG`), `LIMIT_EXCEEDED` 아님(원칙 ①). 생성(`createTask`)도 같다 |

담당자·참여자 변경은 Task 애그리거트 변경이다 → `tasks.version` +1, 활동 이력(계약 `TaskActivity`: `type=UPDATED`, `field=ASSIGNEE` 또는 `PARTICIPANTS`), 보관된 Task 는 409 `TASK_ARCHIVED`(D-018). 이력의 `oldValue`/`newValue` 는 **그 시점의 표시용 스냅샷**이다 — 담당자 `{"id","displayName"}` 또는 null, 참여자 `[{"id","displayName"}]` — 이후 그 사람의 표시 이름이 바뀌어도 이력은 기록된 이름 그대로 보인다(계약 `TaskActivity` 표, ADR-011 §3.6).

### 3.4 알림 (D-026)

- 새 담당자가 행위자가 아니면 `TASK_ASSIGNED`(task 의 `TaskAssigneeChanged` 이벤트 → notification 리스너, 같은 트랜잭션).
- 참여자 추가·제거 알림은 MVP 에 없다(D-026 유형 목록에 없음). 참여자는 댓글 알림(`TASK_COMMENTED`)의 수신자다(ADR-012).

### 3.5 구성원 구조 변화와의 상호작용

| 사건 | 처리 | 근거 |
|---|---|---|
| 프로젝트 구성원 제거 | 소유자면 먼저 422 `PROJECT_OWNER_NOT_MANAGER`(소유권 이전 필요 — D-019b). 아니면 `ProjectMemberRemoving`(멤버십 삭제 **전**) → task 리스너: **보관된 Task 를 포함해**(FK 는 보관 여부를 모른다 — D-041 P-03) ① 그 사람이 담당인 Task 배정 해제 ② 참여 행 삭제 ③ 그 사람을 가리키는 USER 필드 값 삭제(`customfield` API), 바뀐 Task 마다 `version` +1·활동 기록(`cause = MEMBER_REMOVED`, `actor` = 제거한 사람). 그 뒤 ④ 멤버십 삭제 — 순서가 바뀌면 복합 FK 가 막는다. 보관된 Task 의 이 정리는 `TASK_ARCHIVED` 검사의 예외인 시스템 경로다 | D-019a, D-041 P-03, overview §4.3 |
| 워크스페이스 구성원 제거 | 그 워크스페이스의 모든 프로젝트(보관된 프로젝트·Task 포함)에서 위 절차 + 팀 구성원 삭제 → 워크스페이스 멤버십 삭제. 어느 프로젝트의 소유자면 422 `PROJECT_OWNER_NOT_MANAGER` | D-019a, D-041 P-03 |
| 프로젝트 역할이 VIEWER 로 변경 (D-044) | 소유자를 강등하면 먼저 422 `PROJECT_OWNER_NOT_MANAGER`. 아니면 `ProjectMemberRoleChanged` → 그 사람이 담당인 Task(보관된 Task 포함 — 계약 `updateProjectMember`)의 배정 해제(참여는 유지 — 역할 무관), `version` +1, 활동 기록(`cause = ROLE_CHANGED`) | D-020 "VIEWER 는 담당자 불가"를 사후에도 유지(D-044) |
| 워크스페이스 역할 변경(OWNER/ADMIN ↔ MEMBER) | 영향 없음 — 담당·참여 자격은 `project_members` 기준 | D-013 |

- **담당자 후보 목록(계약 `listProjectMembers`)**: 구성원 목록 응답은 **명시적 구성원만** 담는다 — 워크스페이스 OWNER/ADMIN 의 암묵적 MANAGER 권한은 나타나지 않는다. 담당자 선택 UI 는 그중 MANAGER·MEMBER 를 보여 주고, 참여자·USER 필드 선택기는 역할과 무관하게 보여 준다. 암묵적 MANAGER 인 사람은 `project_members` 행이 없으면 담당·참여 대상이 아니다(FK) → 먼저 프로젝트 구성원으로 추가해야 한다.

### 3.6 동시성 (D-009)

두 사람이 동시에 담당자를 바꾸면 버전 조건 UPDATE 로 한쪽만 성공하고 다른 쪽은 409 `VERSION_CONFLICT`. 구성원 제거가 진행 중인 Task 를 다른 사람이 수정하면, 제거 쪽이 올린 `version` 때문에 그 수정이 409 가 된다 — 제거된 사람을 다시 배정하는 덮어쓰기가 생기지 않는다(그리고 FK 도 막는다).

## 4. 대안

| 대안 | 기각 이유 |
|---|---|
| 복수 담당자(`task_assignees` 테이블) | 책임이 흐려지고 "내 업무"·지연 알림 수신자가 모호해진다. 원본이 "주 담당자 1명"을 요구 |
| 참여자 = 접근 권한 부여 | 원본 §1.4 위반. 프로젝트 비구성원에게 Task 단위 공유를 주면 권한 모델(D-013)이 Task 단위로 쪼개진다 |
| 프로젝트 밖 사용자 배정 허용 | 볼 수 없는 Task 의 담당자가 생긴다 |
| 역할 검사도 DB 로(구성원 테이블에 역할별 컬럼 등) | 스키마 왜곡. 역할 변경 처리(§3.5)가 어차피 필요하다 |
| 구성원 제거 시 배정을 그대로 두고 표시만 "탈퇴" | 복합 FK 와 충돌하고, 볼 수 없는 사람에게 업무가 남는다 |
| VIEWER 강등 시 차단(먼저 배정을 풀어야 강등 가능) | 관리자가 Task 를 하나하나 찾아야 한다. 자동 해제 + 활동 기록(`cause = ROLE_CHANGED`)이 추적 가능하고 덜 번거롭다 — D-044 로 자동 해제를 채택 |

## 5. 장점과 단점

| 장점 | 단점 |
|---|---|
| "한 명" 규칙이 스키마로 보장된다 | 공동 책임 업무를 표현하려면 참여자를 써야 한다 |
| 구성원 자격을 DB 가 최후 방어 | 구성원 제거가 Task 수에 비례하는 쓰기를 만든다 |
| 참여자가 권한과 분리돼 접근 판정이 단순하다 | 사용자에게 "참여자인데 왜 수정 못 하나"를 UI 로 설명해야 한다 |

## 6. 보안 및 운영 영향

- 접근 판정이 `task_participants` 를 보지 않으므로, 참여자 등록으로 권한이 새는 경로가 없다 — 이를 부정 테스트로 고정한다(VIEWER 참여자 수정 → 403).
- 담당자·참여자 선택 목록은 그 프로젝트 구성원만 노출한다 — 워크스페이스 전체 사용자 목록을 내려 주지 않는다.
- 구성원 제거는 감사 로그(D-027) + 영향받은 Task 의 활동 이력으로 추적된다.

## 7. 변경 시 마이그레이션 영향

| 변경 | 영향 |
|---|---|
| 복수 담당자로 전환 | `task_assignees` 테이블 + `assignee_id` 이관, "내 업무"·알림·대시보드 쿼리 변경, 계약 파괴적 변경 |
| "관심 있는 사람(watcher)" 추가 | 참여자와 별개 테이블(알림 전용) — 참여자 의미를 바꾸지 않는다 |
| VIEWER 강등 처리 방식 변경(자동 해제 ↔ 차단) | task 리스너 하나와 오류 코드 |

## 8. 구현 시 확인할 항목

- [ ] VIEWER·비구성원·없는 사용자·암묵적 MANAGER(구성원 행 없음)를 담당자로 지정 → 모두 422 `ASSIGNEE_NOT_ALLOWED`(같은 응답 — 존재 여부 비공개). 비구성원 참여자 → 422 `PARTICIPANT_NOT_ALLOWED`.
- [ ] 마이그레이션 제약 테스트: 비구성원 `assignee_id` UPDATE → FK 위반, 같은 참여자 두 번 INSERT → PK 위반 — 테스트 있음(`migration.TaskConstraintsTest`·`MemberRemovalOrderTest`, P1-T02).
- [ ] 참여자 요청 안 중복 → 400 `VALIDATION_FAILED`(`DUPLICATE`), 51명 → 400 `VALIDATION_FAILED`(`TOO_LONG`), 같은 집합 재요청 → 200 no-op(활동 이력 없음, `version` 불변은 §3.3 승인 시), 오래된 `version` → 409 `VERSION_CONFLICT`.
- [ ] VIEWER 참여자의 Task 수정 → 403 `ACCESS_DENIED`(참여자가 권한을 주지 않음).
- [ ] 구성원 제거 후 그 사람의 담당 Task 수·참여 행 수·USER 값이 **보관된 Task 포함** 0, 바뀐 Task 마다 `version` 증가·활동 기록(`cause = MEMBER_REMOVED`), 그 사람에게 알림이 생기지 않는다. 소유자 제거 → 422 `PROJECT_OWNER_NOT_MANAGER`.
- [ ] 역할 VIEWER 변경 후 담당 해제(보관된 Task 포함, `cause = ROLE_CHANGED` — D-044). 소유자 강등 → 422 `PROJECT_OWNER_NOT_MANAGER`.
- [ ] 활동 이력의 담당자·참여자 값이 `{id, displayName}` 스냅샷이고, 그 사람이 표시 이름을 바꾼 뒤에도 이력은 옛 이름을 보여 준다.
- [ ] 담당자 변경 → 새 담당자에게 `TASK_ASSIGNED` 1건, 자기 자신 배정 → 알림 없음.
- [ ] 동시 담당자 변경 → 하나 200, 하나 409(`currentVersion` = 실제 최신값).
