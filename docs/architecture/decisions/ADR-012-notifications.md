# ADR-012: 알림과 백그라운드 작업

| 항목 | 내용 |
|---|---|
| 날짜 | 2026-10-25 |
| 근거 결정 | D-026(알림 모델·생성·전달), D-026a(마감 임박 = 사용자 시간대 기준 오늘부터 3일 이내·수신자 규칙은 요구사항 A-26), D-032(백그라운드 작업), D-007(사용자 시간대의 "오늘"), D-015(완료·취소 카테고리), D-018(보관 제외), D-013(권한), D-035·D-041 P-08(dedupe 키 `utf8mb4_nopad_bin`), D-046(접근을 잃은 프로젝트의 알림은 조회에서 제외), D-047(참여자 50), D-048 A-22(알림 정렬 고정) |
| 관련 | ADR-006(폴링), ADR-010(배정), `architecture-overview.md` §4·§8, 계약 `listNotifications`·`getUnreadNotificationCount`·`markNotificationRead`·`markAllNotificationsRead`, 요구사항 A-07·A-26·FR-283·FR-284 |
| 갱신 | 2026-10-25 P0-T08-ADR — 마감 임박 창·후보 창 정정(D-026a), 계약의 읽음 204·`unreadOnly`·정렬 반영 |

## 1. 상태

**Accepted** — `notifications` 모델과 `UNIQUE(recipient_id, dedupe_key)`, 유형 5종, 자기 행동은 자기에게 알리지 않음, 원 변경과 **같은 트랜잭션**의 이벤트 리스너로 생성, 마감 임박·지연은 `@Scheduled` + dedupe 키(`due_soon:<taskId>:<dueDate>`)로 멱등, 전달은 60초 폴링, WebSocket P2, 단일 인스턴스 가정과 ShedLock 은 확장 시(D-026, D-032).
**Accepted (D-026a·D-046·D-048 A-22)** — 수신자 규칙(§3.3 — 요구사항 A-26), **마감 임박 = 수신자 시간대 기준 `오늘 ≤ dueDate ≤ 오늘 + dueSoonDays`**(기본 3, 서버 설정 — 계약 `DashboardOverview.dueSoonDays`, §3.6), 조회 시 접근 불가 프로젝트의 알림 제외(목록·미읽음 수 모두 — §3.7), 알림 목록 정렬 `createdAt desc → id desc` 고정(`sort` 없음).
**계약에 정의됨** — 읽지 않은 수 전용 조회 `GET /notifications/unread-count`, 필터 `unreadOnly`, 읽음 처리·모두 읽음 처리는 **204**(멱등)(§3.7), 지연 알림 dedupe 키 `overdue:<taskId>:<dueDate>`(계약 README §17.4-12).
**Accepted (D-073·D-074 — Phase 6 구현 P6-T03)** — 배정·댓글 알림의 dedupe 키 형식(`task_assigned:<taskId>:<activityId>`, `commented:<commentId>`, `replied:<commentId>` — §3.4), 지연 알림 회수 창(7일)·작업 주기(`fixed-delay` 15분·첫 실행 1분, 스위치 `taskflow.notification.due-reminder.enabled` — §3.6).
**Proposed** — 보존 기간(§3.9 — P1 이후, MVP 는 무기한).

## 2. 문맥과 문제

- 원본: 알림과 활동 이력(P1), 알림 조회·읽음 처리(Phase 7), 알림 **중복 생성 방지**(Phase 6 통과 기준).
- 알림은 Task·댓글 사건의 결과지만, notification 모듈은 Task·댓글을 조회해야 하므로 task·collaboration 이 notification 을 직접 부르면 순환이다(overview §4.1 T7).
- 마감 판정은 사용자 시간대 기준이고(D-007), 작업이 여러 번 돌거나(재기동·다중 인스턴스) 중간에 멈춰도 결과가 같아야 한다.

## 3. 선택한 결정

### 3.1 모델 (D-026)

`notifications(id, recipient_id, type, actor_id, project_id, task_id, comment_id, dedupe_key, created_at, read_at)` — notification 모듈 소유, `version` 없음(`read_at` 만 갱신) — 스키마 명세 §2.34 가 정본.
`uq_notifications__recipient_id_dedupe_key`, `dedupe_key` 는 `utf8mb4_nopad_bin`(D-035·D-041 P-08 — 끝 공백만 다른 키를 같은 키로 보지 않게)·NOT NULL(NULL 이면 UNIQUE 가 중복을 허용해 dedupe 가 무력화된다), 조회 인덱스 `ix_notifications__recipient_id_read_at_created_at`(미읽음 목록·수·모두 읽음)과 `ix_notifications__recipient_id_created_at`(전체 최신순). 유형별로 Task·댓글이 반드시 있도록 CHECK(`ck_notifications__task_types_have_task` 등).

### 3.2 생성 경로

| 유형 | 경로 | 트랜잭션 |
|---|---|---|
| `TASK_ASSIGNED` | task 의 `TaskAssigneeChanged` → notification 리스너(`@EventListener` + MANDATORY) | 원 변경과 같은 트랜잭션 — 함께 커밋·롤백(D-026) |
| `TASK_COMMENTED`, `COMMENT_REPLIED` | collaboration 의 `CommentCreated` → notification 리스너 | 상동 |
| `TASK_DUE_SOON`, `TASK_OVERDUE` | `@Scheduled` 트리거(`notification.infrastructure.scheduling`) → `DueReminderService.run(clock.instant())`(application) | 작업 자체 트랜잭션, 청크 단위 |

같은 트랜잭션 생성의 뜻: 알림만 남고 원 변경이 롤백되는 일, 원 변경만 커밋되고 알림이 사라지는 일이 둘 다 없다. 대가: 알림 리스너의 버그가 원 변경을 실패시킨다 → 리스너는 "수신자 없음"·"자기 자신" 같은 정상 상황에서 예외를 던지지 않고 건너뛴다.

### 3.3 수신자 규칙 (D-026a → 요구사항 A-26 확정)

| 유형 | 수신자 | 제외 |
|---|---|---|
| `TASK_ASSIGNED` | 새 담당자 | 행위자 본인(자기 배정) |
| `COMMENT_REPLIED` | 부모 댓글 작성자 | 행위자 본인 |
| `TASK_COMMENTED` | 담당자 + 참여자 | 행위자 본인, 이번 사건으로 `COMMENT_REPLIED` 를 받는 사람(한 사건에 알림 하나) |
| `TASK_DUE_SOON` | 담당자 | 담당자 없음, 보관된 Task·프로젝트, DONE·CANCELLED 카테고리 |
| `TASK_OVERDUE` | 담당자 | 상동 |

수신자는 모두 프로젝트 구성원이다(담당·참여는 복합 FK 로 구성원 보장, 댓글 작성자는 작성 시점 구성원). 알림 생성 시 별도 권한 검사는 하지 않고, **조회 시** 접근 가능 여부로 거른다(§3.7).

### 3.4 dedupe 키와 삽입 방식 [모든 키 확정 — 배정·댓글 키는 D-073·D-074]

| 유형 | `dedupe_key` | 의미 |
|---|---|---|
| `TASK_ASSIGNED` | `task_assigned:<taskId>:<activityId>` (**확정** — D-052·D-073, P6-T03) | 같은 배정 사건의 중복 처리만 막고, 해제 후 재배정은 새 알림. 배정 활동 행(생성의 `CREATED`, 수정의 `UPDATED`/`ASSIGNEE`)이 사건의 원천이라 사건마다 유일하다(초안의 `<taskVersion>` 안은 쓰지 않는다) |
| `TASK_COMMENTED` | `commented:<commentId>` (확정 — D-073) | 댓글 하나에 수신자당 하나 |
| `COMMENT_REPLIED` | `replied:<commentId>` (확정 — D-073) | 상동 |
| `TASK_DUE_SOON` | `due_soon:<taskId>:<dueDate>` (D-026) | 마감일당 한 번 — 마감일이 바뀌면 새로 |
| `TASK_OVERDUE` | `overdue:<taskId>:<dueDate>` (계약 README §17.4-12) | 상동 |

- 삽입: `INSERT … ON DUPLICATE KEY UPDATE id = id` — 중복이면 아무것도 바꾸지 않는다. `INSERT IGNORE` 는 중복 외 오류까지 경고로 낮출 수 있어 쓰지 않는다(ADR-003 §3.10).
- 읽지 않은 수는 카운터 컬럼이 아니라 `COUNT(*) … WHERE recipient_id = ? AND read_at IS NULL` — 중복 무시로 삽입이 안 됐는데 카운터만 오르는 고장을 피한다(Forge 교훈).

### 3.5 사건 → 알림 시퀀스

```mermaid
sequenceDiagram
    autonumber
    participant T as TaskService (task.application)
    participant N as AssignmentNotificationListener (notification.application)
    participant DB as notifications
    Note over T: 트랜잭션: PATCH /tasks/{id} assigneeId 변경
    T->>T: UPDATE tasks … version = version + 1 → task_activities INSERT
    T->>N: publish TaskAssigneeChanged(…, newAssigneeId, actorId, taskVersion)
    alt 새 담당자 없음 또는 = 행위자
        N-->>T: 아무것도 하지 않음
    else
        N->>DB: INSERT … ON DUPLICATE KEY UPDATE id = id (task_assigned:<taskId>:<activityId>)
    end
    Note over T,DB: 커밋 — Task 변경·활동·알림이 함께 확정
```

### 3.6 마감 임박·지연 작업 (판정 기준 — D-026a·D-007, 창·주기 — Accepted, D-074)

- 판정 기준(Accepted — D-026a, 요구사항 A-07, 계약 README §6): 수신자(담당자)의 시간대 `users.time_zone` 으로 계산한 **그 사람의 오늘** 기준으로
  - 마감 임박(`TASK_DUE_SOON`) = `오늘 ≤ dueDate ≤ 오늘 + dueSoonDays`(경계 포함, `dueSoonDays` 기본 **3** — 서버 설정, 대시보드의 `DashboardOverview.dueSoonDays` 와 **같은 값**을 쓴다). 오늘 마감은 임박이지 지연이 아니다.
  - 지연(`TASK_OVERDUE`) = `dueDate < 오늘`. 둘은 동시에 참이 되지 않는다.
  - 둘 다 DONE·CANCELLED 카테고리, 보관된 Task·프로젝트, 담당자 없는 Task 는 제외(D-015·D-018).
- 트리거 **[Proposed]**: `@Scheduled(fixedDelay = 15분, initialDelay = 1분)` — 설정값. `@EnableScheduling` 은 infrastructure 설정에.
- `DueReminderService.run(now)` 는 application 서비스(고정 `Clock` 으로 단위 테스트):
  1. 후보 Task: 담당자 있음, Task·프로젝트 미보관, 상태 카테고리가 DONE·CANCELLED 아님, `due_date` 가 **UTC 날짜 U 기준 [U − 8일, U + dueSoonDays + 1일]** 안 **[창 크기 Proposed]**. 근거: 시간대가 UTC−12 ~ UTC+14 이므로 어떤 사용자의 "오늘"도 [U − 1, U + 1] 안이다 → 마감 임박 창 `[오늘, 오늘 + N]` 의 합집합은 [U − 1, U + N + 1], 지연 회수 창 `[오늘 − 7, 오늘 − 1]` 의 합집합은 [U − 8, U]. (초안의 [U − 7, U + 2] 는 "오늘·내일"만 보던 옛 정의라 3일 창과 UTC−12 쪽 하루를 놓쳤다.) 인덱스 `ix_tasks__archived_at_status_category_due_date` 를 (상태 카테고리, 날짜) 쌍마다 `id` 키셋으로 읽는다(쌍 26 — 정렬 없이 O(N), P6-S-02 조치 — D-087).
  2. Task 마다 담당자의 `users.time_zone` 으로 **그 사람의 오늘**을 계산(D-007).
  3. 위 판정 기준으로 `TASK_DUE_SOON` 또는 `TASK_OVERDUE`. 지연 알림은 마감 후 7일 안에만 만든다 **[Proposed]** — 키가 마감일 기준이라 Task·마감일당 한 번만 생기고, 오래 멈췄던 작업이 재개될 때 아주 오래된 지연에 알림을 몰아 만들지 않는다.
  4. dedupe 삽입. 500건 단위 청크마다 트랜잭션.
- **멱등**: 같은 시각에 두 번 돌아도, 두 인스턴스가 동시에 돌아도 결과가 같다(UNIQUE). 작업이 멈췄다 재개되면 지연 알림은 7일 창 안에서 따라잡는다. 마감 임박 창이 통째로 지나간 뒤(마감일을 넘긴 뒤) 재개하면 임박 알림은 생략된다 — 이미 지연 알림이 대신한다.
- 실패: 청크 하나가 실패해도 다음 청크·다음 실행에서 다시 시도된다(로그 + 처리 건수 지표).

### 3.7 조회·읽음 (D-046·D-048 A-22, 계약)

- `GET /notifications`: 본인 것만(`recipient_id = 나`), 페이지(D-011), 필터 **`unreadOnly`**(기본 false), 정렬은 **`createdAt` 내림차순 → `id` 내림차순 고정**(`sort` 파라미터 없음 — D-048 A-22, 같은 시각 알림도 항상 같은 순서). **지금 접근할 수 없는 프로젝트의 알림은 제외**한다(D-046 — 행은 지우지 않는다) — 구성원에서 제거된 뒤 알림 목록으로 Task 제목이 계속 보이면 안 된다(`accessibleProjectIds` 로 SQL 에서 제한, overview §3.4 R2). 응답의 Task 제목 등은 notification 이 task 를 조회해 붙인다(상위 → 하위, 허용).
- `POST /notifications/{id}/read`: 본인 것만 — 남의 알림 ID 는 404 `RESOURCE_NOT_FOUND`. 성공 **204**, 이미 읽었으면 그대로 204(멱등). 알림은 `version` 대상이 아니다.
- `POST /notifications/read-all`: **요청 시점까지 생성된** 본인의 읽지 않은 알림 전부 `read_at = now` — 처리 중 새로 생긴 알림은 미읽음으로 남는다. **204**(멱등).
- 배지용 **읽지 않은 수 전용 조회** `GET /notifications/unread-count`(계약) — 60초 폴링(ADR-006)은 목록 페이지가 아니라 이것을 부른다. 같은 접근 필터를 적용한다(목록과 배지 숫자가 어긋나지 않게 — 계약 "집계 대상은 `listNotifications` 와 같다").

### 3.8 전달 (D-026)

- 폴링 60초(TanStack Query `refetchInterval`), 보이지 않는 탭에서는 멈춤, 포커스 시 재조회(ADR-006 §3.3).
- 메일·푸시 알림은 MVP 에 없다(재설정 메일만 발송). WebSocket·SSE 는 P2.

### 3.9 보존 [Proposed]

읽은 알림은 90일 뒤 삭제하는 정리 작업(같은 스케줄러, 설정값) — P1 이후. MVP 에서는 무기한(데이터 규모가 작다).

### 3.10 다중 인스턴스 (D-032)

결과는 dedupe 로 안전하지만 같은 작업이 인스턴스 수만큼 돈다. 다중 인스턴스 전환 시 ShedLock(JDBC 잠금 테이블 — Flyway 마이그레이션 추가)으로 한 번만 돌게 한다.

## 4. 대안

| 대안 | 기각 이유 |
|---|---|
| 커밋 후 비동기 생성(`@TransactionalEventListener(AFTER_COMMIT)` + `@Async`) | D-026 이 같은 트랜잭션을 택했다. 커밋 후 프로세스가 죽으면 알림이 사라지고, 별도 트랜잭션이라 실패 시 재시도 체계가 필요하다 |
| 트랜잭셔널 아웃박스 + 워커 | 유실 없는 비동기지만 테이블·워커·재시도가 추가된다. 외부 전달(메일·푸시)이 생길 때 검토 |
| task·collaboration 이 notification 을 직접 호출 | 순환(overview §4.1 T7) |
| Quartz | 클러스터 잠금 등 기능이 많지만 의존성·테이블이 무겁다. 단일 작업 하나에 `@Scheduled` 로 충분 |
| MariaDB `EVENT` 스케줄러 | 사용자 시간대 계산·dedupe 로직이 DB 안에 숨는다, 테스트 불가 |
| 매일 정해진 시각 한 번 실행 | 시간대마다 "오늘"이 바뀌는 시각이 달라 한 번으로는 맞지 않는다 |

## 5. 장점과 단점

| 장점 | 단점 |
|---|---|
| 알림과 원 변경의 원자성 — 유령 알림·누락 알림이 없다 | 알림 코드의 버그가 원 기능을 막을 수 있다 |
| dedupe 로 재실행·다중 실행이 안전하다 | 후보 창 밖으로 밀려난 사건(작업 7일 이상 중단)은 알림이 생기지 않는다 |
| 조회 시 접근 필터로 권한 회수가 즉시 반영된다 | 알림 조회마다 접근 가능 프로젝트 계산이 필요하다(캐시 없이 SQL 1회) |

## 6. 보안 및 운영 영향

- 알림은 Task 제목 등 프로젝트 데이터를 드러낸다 → 조회 시 접근 필터(§3.7), 본인 알림만 읽기·읽음 처리(남의 ID 404).
- 자기 행동 제외로 자기 알림 폭주가 없다. 한 Task 에 참여자가 많을 때 댓글 하나가 수신자 수만큼 행을 만든다 — 참여자 상한 50명(D-047, ADR-010 §3.3)이 이를 묶는다.
- 작업 지표: 실행 시간, 후보 수, 생성 수, 실패 청크 수를 로그로(traceId 대신 작업 실행 ID).
- 스케줄러 스레드는 기본 1개다 — 작업이 길어져도 다른 스케줄 작업(세션 정리는 Spring Session 자체 스케줄)이 밀리지 않는지 확인.

## 7. 변경 시 마이그레이션 영향

| 변경 | 영향 |
|---|---|
| 새 알림 유형 | `type` CHECK 확장 마이그레이션, 계약 enum, i18n 메시지, 수신자 규칙·dedupe 키 정의 |
| 메일·푸시 전달 추가 | 아웃박스 테이블 + 발송 워커(커밋 후), 사용자 알림 설정 테이블 |
| 다중 인스턴스 | ShedLock 테이블 마이그레이션 + 설정 |
| SSE/WebSocket | 커밋 후 "알림 쿼리 키 무효화" 푸시만 추가(ADR-006 §7), 모델 변경 없음 |

## 8. 구현 시 확인할 항목

- [x] 원 변경을 강제로 롤백하면 알림 행도 없다, 알림 리스너가 예외를 던지면 원 변경도 롤백된다. — 검증: `NotificationCommentIntegrationTest#rollingBackTheCommentRollsBackItsNotifications`, `NotificationAssignmentIntegrationTest#whenTheOriginalChangeFailsAfterTheNotificationNothingIsCommitted`·`#whenTheNotificationFailsTheOriginalChangeIsRolledBack`, `CommentNotificationIntegrationTest#aFailedCommentLeavesNoNotificationsAndAFailedNotificationLeavesNoComment`.
- [x] 자기 배정·자기 댓글 → 알림 0건. 부모 작성자가 참여자이기도 하면 `COMMENT_REPLIED` 1건만. — 검증: `NotificationAssignmentIntegrationTest#assigningYourselfCreatesNothing`, `CommentNotificationListenerTest#nobodyToNotifyIsANormalSituation`, `NotificationCommentIntegrationTest#replyGivesTheParentAuthorOnlyCommentRepliedAndOthersTaskCommented`.
- [x] 같은 사건을 두 번 처리해도(리스너 재호출 테스트) 알림 1건, `INSERT IGNORE` 미사용(grep). — 검증: `NotificationAssignmentIntegrationTest#replayingTheSameAssignmentEventKeepsOneNotification`, `NotificationCommentIntegrationTest#processingTheSameEventTwiceKeepsOneNotificationPerRecipient`, grep — `INSERT IGNORE` 는 Javadoc 두 곳뿐(SQL 은 `ON DUPLICATE KEY UPDATE id = id`).
- [x] `DueReminderService.run` 단위 테스트(고정 Clock): `Asia/Seoul` 과 `America/Los_Angeles` 사용자에게 같은 UTC 시각의 "오늘"이 다르게 적용된다. 경계: 오늘 마감 → 임박, 오늘 + 3일 → 임박, 오늘 + 4일 → 없음, 어제 마감 → 지연. `dueSoonDays` 설정을 바꾸면 대시보드와 알림이 함께 따른다. UTC−12·UTC+14 사용자도 후보 창 안에 든다. DONE·CANCELLED·보관 Task·보관 프로젝트 제외. — 알림 쪽은 검증(`DueReminderServiceIntegrationTest` — 시간대·경계·극단 시간대·제외 4개, `TaskNotificationQueriesTest` 2개 — 고정 Clock 단위 대신 `now` 인자 통합 테스트). 대시보드 쪽도 검증(Phase 7 — `DashboardDueSoonWindowIntegrationTest`: `taskflow.task.due-soon-days` 를 바꾸면 overview 의 `dueSoonDays`·`TaskCounts.dueSoon`·`TaskSummary.dueSoon`·마감 알림 후보가 함께 따른다, D-083).
- [x] 작업을 같은 시각으로 두 번 실행 → 생성 수 0(두 번째), 마감일 변경 후 → 새 알림 1건. — 검증: `DueReminderServiceIntegrationTest#runningTwiceCreatesNothingNewButAMovedDueDateIsNotifiedAgain`.
- [x] 구성원에서 제거된 사용자의 알림 목록·미읽음 수에 그 프로젝트 알림이 나오지 않는다(부정 테스트 — 행은 남아 있다). — 검증: `NotificationApiIntegrationTest#notificationsOfAProjectYouLostAccessToAreHiddenButKept`.
- [x] 남의 알림 읽음 처리 → 404, 읽음 → 204, 읽은 알림 다시 읽음 → 204. 모두 읽음 → 204, 요청 뒤 생긴 알림은 미읽음으로 남는다. — 검증: `NotificationApiIntegrationTest#markingReadIsIdempotentAndOnlyForTheRecipient`·`#markAllReadTouchesOnlyMyNotificationsCreatedUpToTheRequest`.
- [x] 알림 목록이 `createdAt desc → id desc` 로 고정이고 `sort` 파라미터를 받지 않는다, `unreadOnly=true` 면 미읽음만. — 검증: `NotificationApiIntegrationTest#listIsNewestFirstWithIdAsTheTieBreakerAndIgnoresSort`(`sort` 는 무시 — 200·순서 불변)·`#unreadOnlyAndTheUnreadCountApplyTheSameFilter`, `Phase6NotificationSecurityTest#notificationQueriesAreStrictAndTheOrderCannotBeChanged`.
- [x] 읽지 않은 수가 `COUNT(*)` 로 계산된다(카운터 컬럼 없음). — 검증: `NotificationSqlStatementCountIntegrationTest#unreadCountIsACountOfTheRowsNotAStoredCounter`(SQL 이 `SELECT COUNT(*)` — P6-FIX-B1), 간접: 행을 직접 넣으면 세어지고 접근을 잃으면 줄어든다.
- [x] 스케줄 트리거가 `notification.infrastructure.scheduling` 에 있고 application 서비스만 호출한다(AR-11·AR-10 통과). — 검사로만 확인(`DueReminderTrigger` 가 유일한 `@Scheduled`, 의존은 `DueReminderService`·`IdGenerator`·`Clock`) — 빌드 강제: ArchUnit **AR-16a**(`@Scheduled` 는 `<모듈>.infrastructure.scheduling` 에만)·**AR-16b**(그 패키지의 의존 제한)(P6-FIX-B1 — D-079).
