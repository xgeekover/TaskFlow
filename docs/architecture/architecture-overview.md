# TaskFlow 아키텍처 개요

| 항목 | 내용 |
|---|---|
| 상태 | v2 (P0-T08-ADR) — Phase 1 골격 코드가 있다: 보안 체인·CSRF(`identity.infrastructure.security`), 오류 처리·traceId(`shared.presentation`), 시간·ID·JDBC 헬퍼, ArchUnit AR-01~AR-15(`ArchitectureRulesTest`), 격리 수준 고정, 마이그레이션 V1~V9. 업무 모듈의 application 코드는 Phase 2 부터. 구현과 달라지면 이 문서를 고치고, 결정이 바뀌면 결정 로그부터 고친다 |
| 작성 | solution-architect · 2026-10-25 (P0-T03 초안 → P0-T08-ADR: P0-T07 검토·D-038~D-051·P1-T06 실측 반영) → 2026-10-31 P4-T06: §3.1 공개 API·§3.3 조회 SPI·§4.3 `WorkflowStatusArchiving` 을 Phase 4 구현(D-061·D-062)의 실제 이름에 맞춤 → 2026-11-24 위키 카드 W1: §3.1 `wiki` 행·attachment 의 위키 파일, §3.2 계획 간선, §3.3 위키 경로, §7.3 L3a, §15 V10/V11 — 결정은 D-123~D-127·ADR-013, 코드는 아직 없다(**[계획 — 카드 Wn]** 표시 — 표기 줄) → 2026-11-24 위키 카드 W3: §3.1 `wiki` 행·§3.2 간선(42 → 46 — 그림·레벨 표·AR-07·ADR-001·ADR-002 함께)의 계획 표시를 지움(V10·`wiki.domain`·AR-01·AR-07), 오류 코드 수 56(§11) → 2026-11-24 위키 카드 W5: §7.3 L3a 의 계획 표시를 지움(휴지통·복원·영구 삭제 구현), "workspaces 행보다 먼저 wiki_pages 행을 잠그지 않는다" 규칙(W4 리뷰 R2)·다중 행 페이지 잠금은 인덱스 순서(R3) → 2026-12-05 위키 카드 W14: 남은 "[계획 — 카드 Wn]" 표시 정리(§15 V10/V11 행 — 위키 15 오퍼레이션 모두 `implemented`), E2E-15·위키 보안 검토(security-review.md W14 절) → 2026-12-06 WBS 카드 WBS-01(`T-20261206-083724-343b`): §7.3 L3b(WBS 작업 트리 잠금 — 계획, D-133·ADR-011 §3.4 "WBS 부록")와 L2·L3 의 WBS 뒤 문구 — 코드는 아직 없다, WBS-14 가 "계획" 표시를 지운다 → 2026-12-08 WBS 카드 WBS-14(`T-20261208-090148-0016`): §7.3 L3b "계획" → "구현"(카드 커밋·`TaskHierarchyLocks` 호출자·집계 쓰기 면제·`lockByDepth` 중간 단계) |
| 정본 순서 | `docs/development/decision-log.md`(D-xxx) → ADR(`decisions/ADR-*.md`) → 이 문서. 서로 어긋나면 앞쪽이 이긴다. 오류 코드·HTTP 상태·권한은 계약(`contracts/openapi.yaml` + `docs/api/README.md`), 테이블·컬럼은 `docs/database/schema-specification.md`, 구현된 규칙은 실제 코드가 정본 |
| 표기 | **[D-0xx]** 결정 로그에 있는 결정 · **[구현 채택]** Queen 이 배정한 구현(P1-T06 등)으로 실제 코드에 들어가 빌드가 강제하지만 결정 로그에 D-번호는 없는 것(등록 대상) · **[구현]** 실제 코드에 있는 것(파일 명시) · **[Proposed]** 이 문서·ADR 이 새로 제안한 것(Queen 승인 전) · **[실측]** 직접 실행해 확인한 사실 · **[계획 — 카드 Wn]** 결정(위키 D-123~D-127)은 있지만 아직 코드가 없는 항목 — 그 카드(구현 계획 §5H)가 구현하는 변경에서 표시를 지운다. 이 표시가 붙은 의존 칸·간선은 §3.2 의 간선 대조에 들지 않는다 |

이 문서는 "어떻게 나누고, 무엇이 무엇을 부를 수 있으며, 요청 하나가 어떤 순서로 처리되는가"를 정한다.
결정 하나하나의 근거·대안은 ADR 에 있고, 여기서는 그 결정들이 맞물리는 방식을 보여 준다.

---

## 1. 시스템 컨텍스트

```mermaid
flowchart LR
    user(["사용자 · 브라우저"])
    subgraph origin["단일 오리진 — 운영: https://(도메인) · 개발: http://localhost:5173"]
        spa["Web SPA<br/>React 19 · TanStack Query · Mantine<br/>apps/web"]
        api["API<br/>Spring Boot 4.1 · Java 21<br/>apps/api · /api/v1"]
    end
    db[("MariaDB 12.3<br/>스키마 소유자: Flyway")]
    fs[("첨부 파일 저장소<br/>TASKFLOW_STORAGE_DIR")]
    smtp["SMTP<br/>개발: Mailpit · 운영: 외부(승인 필요)"]
    user --> spa
    spa -->|"상대 경로 /api/v1 · JSON UTF-8<br/>세션 쿠키 + X-XSRF-TOKEN"| api
    api -->|"JDBC · JdbcClient · 명시적 SQL"| db
    api -->|"FileStorage 포트"| fs
    api -->|"EmailSender 포트<br/>(비밀번호 재설정 메일만)"| smtp
```

| 경계 | 형식 | 지키는 것 | 근거 |
|---|---|---|---|
| 브라우저 ↔ API | JSON UTF-8, 오류는 `application/problem+json` | 세션 쿠키 `TASKFLOW_SESSION`(HttpOnly · SameSite=Lax · 운영 Secure) + CSRF 토큰(**`X-XSRF-TOKEN` 헤더로만** — D-012a). **모든 요청을 서버가 다시 인가**한다 — 프런트의 숨김은 편의일 뿐 | D-010, D-012, D-012a, D-013 |
| API ↔ MariaDB | Connector/J 3.5.10, `JdbcClient` | 스키마는 Flyway 만 바꾼다. 같은 프로젝트 무결성은 복합 FK 가 최후 방어선 | D-005, D-019 |
| API ↔ 파일 저장소 | `FileStorage` 포트(개발: 로컬 FS) | 웹 루트 밖, 경로는 서버가 만든 키만 | D-025 |
| API ↔ SMTP | `EmailSender` 포트 | 재설정 토큰·링크는 어떤 로그에도 남기지 않는다 | D-012, D-033 |

외부 의존은 DB·SMTP·파일 저장소 셋뿐이다. 메시지 브로커·캐시 서버·외부 IdP·WebSocket(P2) 이 없으므로 로컬 compose 로 전부 재현된다.

---

## 2. 배치 뷰

### 2.1 개발 (D-003, D-012, D-036)

```mermaid
flowchart LR
    b["브라우저<br/>http://localhost:5173"]
    subgraph host["개발자 Mac (호스트 프로세스)"]
        vite["Vite dev server :5173<br/>SPA · HMR"]
        boot["Spring Boot :8090<br/>./gradlew bootRun"]
        files[("./data/attachments")]
    end
    subgraph compose["docker compose — 프로젝트명 taskflow"]
        maria[("MariaDB 12.3 :3306")]
        mailpit["Mailpit SMTP :1025 · UI :8025"]
    end
    b -->|"/ · /assets"| vite
    b -->|"/api/v1/** — 같은 오리진"| vite
    vite -->|"프록시 /api → :8090"| boot
    boot --> maria
    boot --> mailpit
    boot --> files
```

- 브라우저는 5173 하나만 본다 → 쿠키·CSRF 가 운영과 같은 **동일 오리진** 모델로 동작하고 CORS 는 꺼 둔다(D-012).
- 쿠키는 포트를 구분하지 않는다. `localhost:5173` 과 `localhost:8090` 은 같은 사이트이므로 SameSite 만으로는 CSRF 를 막지 못한다 → CSRF 토큰 필수(D-012).
- `TASKFLOW_APP_BASE_URL=http://localhost:5173` — 재설정 링크는 SPA 를 가리킨다.
- 개발에서는 API 가 보는 클라이언트 IP 가 모두 127.0.0.1(Vite 프록시)이라 IP 기준 레이트 리밋 키가 하나로 합쳐진다. 개발에서만 허용되는 왜곡이다.

### 2.2 compose 풀스택 (D-003: web 8088)

nginx 컨테이너(빌드된 SPA + `/api/` 프록시) :8088 → api 컨테이너 :8090 → MariaDB · Mailpit. 운영 배치의 리허설이며, "로컬 빌드 통과 ≠ 컨테이너 빌드 통과"(Forge 교훈)를 여기서 잡는다.

### 2.3 운영 — 설계만 한다(실제 배포는 사용자 승인 필요)

```mermaid
flowchart LR
    b["브라우저"] -->|"HTTPS"| web
    subgraph runtime["컨테이너 런타임"]
        web["web · nginx<br/>정적 SPA · TLS 또는 앞단 LB<br/>/api/ → api 프록시"]
        api["api · Spring Boot<br/>non-root · 단일 인스턴스"]
        vol[("첨부 볼륨")]
    end
    db[("MariaDB<br/>관리형 또는 컨테이너+볼륨")]
    smtp["외부 SMTP"]
    web -->|"/api/v1/**"| api
    api --> db
    api --> vol
    api --> smtp
```

배치 규칙 **[Proposed]**:

| 규칙 | 이유 |
|---|---|
| SPA(`/`)와 API(`/api/`)를 **같은 오리진**으로 서빙 | CORS 불필요, SameSite=Lax 쿠키 유지, 프런트는 상대 경로만 쓴다(D-012) |
| nginx 의 SPA 폴백(`try_files … /index.html`)은 `/api/` 와 `/assets/` 에 적용하지 않는다 | API 404 가 HTML 로 바뀌면 problem+json 계약이 깨진다. 없는 청크에 index.html 을 주면 MIME 오류로 앱이 죽는다(배포 후 청크 404). 프런트는 `vite:preloadError` 에 **1회 새로고침 가드**를 이미 두었다(`apps/web/src/app/chunk-reload.ts` — 60초 안에 다시 실패하면 새로고침하지 않고 오류 화면, 저장소를 못 쓰면 자동 새로고침 안 함) |
| **헤더 소유권**: 정적 응답(CSP·Referrer-Policy·HSTS·캐시)은 nginx, API 응답은 Spring Security 기본 헤더 + 첨부 응답 전용 헤더(D-025). nginx 는 `/api/` 응답에 보안 헤더를 덧붙이지 않는다 | 이중 설정이면 어느 값이 이기는지 모호하다(Forge 교훈). nginx `add_header` 는 하위 `location` 에 하나라도 있으면 상위 것을 상속하지 않는 함정이 있다 |
| `/actuator/**` 는 nginx 가 프록시하지 않는다. 컨테이너 헬스 체크가 api 에 직접 붙는다 | 노출 최소화(D-033) |
| 업로드 상한 3계층: nginx `client_max_body_size` ≥ multipart 요청 상한 > 파일 상한 20MB | 상한과 같은 크기의 파일이 이유 없이 413 이 되는 것을 막는다(D-025) |

**단일 인스턴스 가정** — 수평 확장 전에 반드시 해소할 목록:

| 가정 | 다중 인스턴스에서 생기는 일 | 해소 방법 | 근거 |
|---|---|---|---|
| 레이트 리밋 카운터가 인메모리 | 한도가 인스턴스 수만큼 늘어난다 | 공유 저장소(DB 테이블·Redis) | D-031 |
| `@Scheduled` 마감 알림 작업 | 같은 작업이 동시에 돈다(dedupe 로 결과는 안전, 부하만 낭비) | ShedLock 등 | D-032 |
| 로컬 파일 저장소 | 다른 인스턴스가 파일을 못 찾는다 | 공유 볼륨 또는 오브젝트 스토리지 어댑터 | D-025 |
| 세션 | 이미 JDBC 공유 — 문제 없음 | — | D-012 |

---

## 3. 모듈 지도 (D-029)

### 3.1 모듈별 책임·소유 테이블·공개 API

"소유 테이블"은 **쓰기 소유권**이다(§3.4). 정확한 컬럼·제약은 `docs/database/` 가 정본이다.

| 모듈 | 책임 | 소유 테이블(대략) | 공개 application API (대표 이름) | 직접 의존 허용 |
|---|---|---|---|---|
| `shared` | 기술 공통 커널: ID 생성, 오류 코드, 감사 로그, 페이지, problem 응답, traceId, JDBC 시간·UUID 헬퍼 | `audit_logs` | `IdGenerator`·`ErrorCode`·`DomainException`(domain), `AuditLogService.record / recordIndependently`, `PageQuery`·`PageResult`, `AuthenticatedUser` | — |
| `identity` | 계정·로그인·세션·비밀번호 재설정·레이트 리밋·사용자 설정(locale·시간대), 보안 필터 체인(`identity.infrastructure.security` — D-047) | `users`, `password_reset_tokens`, `SPRING_SESSION`, `SPRING_SESSION_ATTRIBUTES` | `RegistrationService`, `PasswordResetService`, `UserQueryService.get / findByEmail / summaries`, `UserSettingsService` · 이벤트 `UserRegistered` · 조회 SPI `PersonalWorkspaceLookup`(workspace 가 구현) | shared |
| `workspace` | PERSONAL/TEAM 워크스페이스, 구성원, 워크스페이스 역할, **워크스페이스 접근 판정** | `workspaces`, `workspace_members` | `WorkspaceService`, `WorkspaceMemberService`, `WorkspaceAccessService.requireMember / requireRole / accessibleWorkspaceIds` · 이벤트 `WorkspaceCreated`, `WorkspaceMemberRemoving` · 구독 `UserRegistered` · 구현 `PersonalWorkspaceLookup` | identity, shared |
| `team` | 워크스페이스 안의 조직 단위와 팀 구성원 — 권한을 주지 않는다(D-013) | `teams`, `team_members` | `TeamService`, `TeamMemberService`, `TeamQueryService.memberIds` · 구독 `WorkspaceMemberRemoving` | workspace, identity, shared |
| `project` | 프로젝트·구성원·프로젝트 역할·설정·보관, **프로젝트 접근 판정 일원화** | `projects`, `project_members`, `project_settings`, `project_views` | `ProjectService`, `ProjectMemberService`, `ProjectAccessService.requireRead / requireRole / requireWritable / accessibleProjectIds`, `ProjectScopeQueries.accessibleProjects`(같은 판정 + 워크스페이스·보관 여부 — dashboard 범위, D-083), `ProjectSettingsService.get / updateEnforceTransitions`(`project_settings` 의 유일한 쓰기 경로 — workflow 가 부른다, D-061) · 이벤트 `ProjectCreated`, `ProjectMemberRemoving`, `ProjectMemberRoleChanged` · 구독 `WorkspaceCreated`, `WorkspaceMemberRemoving` · 조회 SPI `ProjectTaskStatistics`(task 가 구현) | team, workspace, identity, shared |
| `workflow` | 프로젝트별 상태(카테고리·ko/en 이름·순서·기본)와 전환 규칙 | `workflow_statuses`, `workflow_transitions` | `WorkflowStatusService.create / update / archive`, `WorkflowTransitionService.get / replace`, `WorkflowQueryService.list / defaultStatus / requireActiveStatus`, `TransitionPolicy.assertAllowed`(트랜잭션 안에서만 — task 의 상태 변경이 부른다) · 이벤트 `WorkflowStatusArchiving` · 구독 `ProjectCreated`(`DefaultStatusSeeder`) · 조회 SPI `StatusUsageLookup`(task 가 구현) | project, shared |
| `customfield` | 사용자 정의 필드 정의·옵션, **타입별 값 저장과 검증** | `custom_field_definitions`, `custom_field_options`, `task_field_*_values` 8종 | `CustomFieldDefinitionService`, `CustomFieldValueService.apply / clearUserValues`, `CustomFieldValueQuery.valuesFor(taskIds)` · 조회 SPI `CustomFieldUserLookup`(task 가 구현 — D-062) | project, shared |
| `task` | Task 정식 모델: 생성·수정·상태·일정·담당자/참여자·하위 Task·보관·의존성·활동 이력, 리스트·보드·타임라인 조회 | `tasks`, `task_participants`, `task_dependencies`, `task_activities` | `TaskService`, `TaskQueryService.list / board / timeline / get`, `TaskDashboardQueries.overview / myTasks / overdue / project`(dashboard 용 — 판정식 `TaskCounting` 한 곳, D-081·D-083), `TaskAccessService.requireRead / requireWrite → TaskRef`, `TaskDependencyService`, `TaskActivityRecorder` · 이벤트 `TaskAssigneeChanged` · 구독 `ProjectMemberRemoving`, `ProjectMemberRoleChanged`, `WorkflowStatusArchiving`(`TaskStatusArchivingHandler`) · 조회 SPI `TaskMilestoneLookup`(milestone 이 구현) · 구현 `ProjectTaskStatistics`, `StatusUsageLookup`, `CustomFieldUserLookup` | workflow, customfield, project, identity, shared |
| `milestone` | 마일스톤과 Task 연결 | `milestones`, `milestone_tasks` | `MilestoneService`, `MilestoneTaskService.link / unlink`, `MilestoneQueryService` · 구현 `TaskMilestoneLookup` | task, project, shared |
| `attachment` | 첨부 메타데이터, `FileStorage` 포트, 바이트 형식 판별, 미리보기·다운로드 · 위키 파일(카드 W7 — 위키 페이지를 모른다 — 콜백으로 받는다, D-125) | `attachments` (+ 파일 저장소) · `wiki_files`(카드 W7) | `AttachmentService.uploadToTask / storeForComment / delete / softDeleteByComment`, `AttachmentQueryService.listByTask / listByComments`, `AttachmentContentService.openPreview / openDownload` · 읽기 전용 `WikiFileQueryService`(W6), `WikiFileService.store / listByPage / locate / openDownload / openPreview / softDelete / purgeByPages`(W7), 콜백 인터페이스 `WikiPageFileTarget`(wiki 가 구현 — W7) | task, project, shared (위키 파일로 늘지 않는다) |
| `collaboration` | 댓글과 한 단계 대댓글, 댓글 첨부 조정 | `task_comments` | `CommentService.create / edit / delete`, `CommentQueryService.listByTask` · 이벤트 `CommentCreated` | attachment, task, project, identity, shared |
| `notification` | 알림 생성(이벤트·스케줄)·조회·읽음 처리 | `notifications` | `NotificationQueryService.list / unreadCount`, `NotificationService.markRead / markAllRead`, `DueReminderService.run` · 구독 `TaskAssigneeChanged`, `CommentCreated` | collaboration, task, project, identity, shared |
| `dashboard` | 읽기 전용 집계: 개요·내 업무·지연·프로젝트 대시보드 — **범위와 조합만**(SQL 없음 — 범위는 project `ProjectScopeQueries`·`ProjectAccessService`·workspace `WorkspaceAccessService`, 판정식·투영은 task `TaskDashboardQueries`, 상태 목록은 workflow — D-081·D-083) | 없음 — 읽기만 | `DashboardQueryService.overview / myTasks / overdue / project` | milestone, task, workflow, project, workspace, identity, shared |
| `wiki` | 워크스페이스마다 하나인 위키: 페이지 트리(빽빽한 형제 순서·깊이 10·페이지 2,000, 구조 변경은 워크스페이스 행 잠금), 제목·본문(검증한 TipTap JSON — 허용 목록·상한 스트리밍 판독, D-124), 휴지통·복원·영구 삭제, 위키 파일 엔드포인트(권한을 본 뒤 attachment 에 위임 — D-125). 권한은 workspace `WorkspaceAccessService`. 설계 ADR-013. [구현] 카드 W3: 마이그레이션 V10, 순수 domain(`WikiPage`·`WikiTreeRules`·`WikiTitles`) — application·REST 는 W4 부터 | `wiki_pages` | 없음 — 다른 모듈이 쓰지 않는다(최상위). 구현 `WikiPageFileTarget`(attachment 가 정의) | attachment, workspace, identity, shared |

### 3.2 의존 그래프 — 비순환 **[구현 채택: 허용 목록 = AR-07]**

화살표는 "의존한다(직접 호출·참조할 수 있다)"이다. 모든 모듈은 `shared` 에 의존하지만 그림에서는 `identity → shared` 하나만 그린다.

```mermaid
flowchart TB
    notification --> collaboration
    notification --> task
    notification --> project
    notification --> identity
    dashboard --> milestone
    dashboard --> task
    dashboard --> workflow
    dashboard --> project
    dashboard --> workspace
    dashboard --> identity
    wiki --> attachment
    wiki --> workspace
    wiki --> identity
    collaboration --> attachment
    collaboration --> task
    collaboration --> project
    collaboration --> identity
    milestone --> task
    milestone --> project
    attachment --> task
    attachment --> project
    task --> workflow
    task --> customfield
    task --> project
    task --> identity
    workflow --> project
    customfield --> project
    project --> team
    project --> workspace
    project --> identity
    team --> workspace
    team --> identity
    workspace --> identity
    identity --> shared
```

**비순환 증명** — 레벨을 매기면 모든 모듈이 자기보다 낮은 레벨에만 의존한다.

| 레벨 | 모듈 | 의존 대상(레벨) |
|---|---|---|
| L0 | shared | — |
| L1 | identity | shared(0) |
| L2 | workspace | identity(1) |
| L3 | team | workspace(2), identity(1) |
| L4 | project | team(3), workspace(2), identity(1) |
| L5 | workflow · customfield | project(4) |
| L6 | task | workflow(5), customfield(5), project(4), identity(1) |
| L7 | milestone · attachment | task(6), project(4) |
| L8 | collaboration · dashboard · wiki | collaboration: attachment(7), task(6), project(4), identity(1) / dashboard: milestone(7), task(6), workflow(5), project(4), workspace(2), identity(1) / wiki: attachment(7), workspace(2), identity(1) |
| L9 | notification | collaboration(8), task(6), project(4), identity(1) |

허용 목록은 `ArchitectureRulesTest` 의 AR-07 이 그대로 강제한다(ADR-002 §3.3 — P1-T06 이식, 위반하면 빌드 실패). P0-T08-ADR 검증 스크립트로 §3.1 표·위 그래프·레벨 표·ADR-001 §3.3·ADR-002 코드 블록·테스트 코드의 간선 42개가 같음을 확인했다. 위키 카드 W3(2026-11-24)가 `wiki` 의 간선 4개(그림에는 `shared` 를 뺀 3개)를 AR-07·ADR-001 §3.3·ADR-002 와 함께 넣어 지금은 **간선 46개**다 — 같은 여섯 곳(§3.1 표·그래프·레벨 표·ADR-001 §3.3·ADR-002 코드 블록·`ArchitectureRulesTest.ALLOWED`)을 다시 대조했다. `shared` 는 어떤 모듈에도 의존하지 않고, 다른 모듈은 **같은 계층에서** `shared` 를 쓴다(D-038 D-029a). 새 화살표가 필요하면 이 표·AR-07·ADR-001·ADR-002 를 **함께** 바꾸고 Queen 승인을 받는다 — 순환이 아니어도 마찬가지다(의도하지 않은 결합을 리뷰 대상으로 끌어올리기 위해).

**위키 간선**(D-123 — 카드 W3 가 AR-07·ADR-001 §3.3·ADR-002 와 함께 들였다): `wiki → attachment` · `wiki → workspace` · `wiki → identity`(+ `shared`). 레벨은 **L8**(attachment 7, workspace 2, identity 1)이고 wiki 에 의존하는 모듈은 없다 — 순환이 생기지 않는다. attachment 는 위키 파일을 맡아도 새 간선을 얻지 않는다(콜백 `WikiPageFileTarget` — §3.3, D-125).

### 3.3 엔드포인트 → 모듈 배정 (헷갈리는 것만)

| 경로(원본 §9 기준) | 처리 모듈 | 이유 |
|---|---|---|
| `/auth/**`, 사용자 설정(locale·시간대) | identity | |
| `GET /projects/{id}/board`, `GET /projects/{id}/timeline`, `PATCH /tasks/{id}/status`, `PATCH /tasks/{id}/schedule`, `POST/DELETE /tasks/{id}/dependencies…` | task | 리스트·칸반·간트는 **같은 Task 의 다른 뷰**다(CLAUDE.md §2) |
| `GET/POST /projects/{id}/milestones`, `POST /milestones/{id}/tasks` | milestone | |
| `POST /tasks/{id}/attachments`, `GET /attachments/{id}/preview`, `GET /attachments/{id}/download` | attachment | |
| `POST /comments/{id}/attachments` | **collaboration** — 댓글 검증 후 저장은 `AttachmentService.storeForComment` 에 위임 | 댓글이 같은 Task 인지·삭제됐는지·작성자인지는 collaboration 만 안다. attachment 가 이를 알려면 attachment → collaboration 의존이 생겨 collaboration → attachment(댓글에 첨부 표시)와 순환한다 |
| `GET/POST /projects/{id}/custom-fields`, `PATCH /custom-fields/{id}`, `POST /custom-fields/{id}/archive` | customfield | |
| 상태 관리(경로는 계약 담당이 정함) | workflow | |
| `/dashboard/**` | dashboard | |
| `/notifications/**` | notification | |
| `/workspaces/{id}/wiki/**`, `/wiki/pages/**`, `/wiki/trash/**`, `/wiki/files/**`(D-127 — 파일 다섯 오퍼레이션은 카드 W7) | **wiki** — 파일 엔드포인트도 wiki 컨트롤러가 권한(워크스페이스 구성원·역할·살아 있는 페이지)을 본 뒤 attachment `WikiFileService` 에 위임 | 페이지가 살아 있는지·누가 지울 수 있는지는 wiki 만 안다. attachment 가 그것을 알려면 attachment → wiki 의존이 생겨 wiki → attachment 와 순환한다 — 댓글 첨부(위 `POST /comments/{id}/attachments` 행)와 같은 구조 |

**상향 데이터가 필요한 응답 [구현 채택 — 규칙 AR-15 는 P1-T06 이식, SPI 구현은 Phase 2~5]**: 계약(`contracts/openapi.yaml`)은 하위 모듈의 응답에 상위 모듈의 데이터를 **필수 필드로** 요구하는 곳이 4개 있다. 하위 모듈이 상위 모듈을 import 하면 순환이고, 상위 테이블을 SQL 로 조인하면 ArchUnit 이 못 잡는 숨은 역의존이다 → **조회 SPI**(§4.2 E8)로 받는다. 같은 방식으로 받는 곳이 하나 더 있다(표의 마지막 행 — D-062): customfield 는 사용자 표시 이름을 가진 identity 에 의존할 수 없어(AR-07 허용 목록: customfield → project·shared 만) USER 값의 이름을 SPI 로 받고, customfield 와 identity 를 모두 쓸 수 있는 task 가 구현한다.

| 계약 필드 | 응답 소유(하위) | 필요한 데이터(상위) | 조회 SPI — 정의 위치 / 구현 모듈 |
|---|---|---|---|
| `CurrentUser.personalWorkspaceId` (`GET`·`PATCH /auth/me`) | identity | workspace | `identity.application.spi.PersonalWorkspaceLookup` / workspace |
| `Project.taskCounts` | project | task(+workflow 카테고리) | `project.application.spi.ProjectTaskStatistics` / task |
| `WorkflowStatus.taskCount` | workflow | task | `workflow.application.spi.StatusUsageLookup` / task |
| `TaskSummary.milestone`, `Timeline.milestones` | task | milestone | `task.application.spi.TaskMilestoneLookup` / milestone |
| `UserCustomFieldValue.user`(Task 응답의 USER 값), 활동 이력 스냅샷의 `display`(USER 값) | customfield | 사용자 표시 이름(identity — 상위가 아니라 허용 목록 밖) | `customfield.application.spi.CustomFieldUserLookup` / task(`task.application.CustomFieldUserLookupProvider` — `TaskRepository.displayNames`, D-062) |

반대 방향(상위 응답이 하위 데이터를 포함)은 직접 호출로 충분하다 — 예: 댓글 목록의 첨부(collaboration → attachment), 알림의 Task 제목(notification → task), `Milestone.taskCounts`(milestone → task). 계약에 새 상향 필드가 생기면 이 표에 SPI 를 추가하거나 프런트 조합으로 바꾸도록 계약 담당과 정한다.

### 3.4 데이터 접근 규칙 [Proposed — W1 의 사례는 D-046(값 테이블)·D-041 P-09(`audit_logs`)로 확정, R2 는 D-013 의 구현 방식]

| 규칙 | 내용 | 강제 |
|---|---|---|
| **W1 쓰기 소유권** | 테이블은 소유 모듈의 `infrastructure` 만 INSERT/UPDATE/DELETE 한다. 남의 테이블을 바꿔야 하면 하위 모듈은 그 모듈의 application API 를, 상위 모듈 쪽 변화는 이벤트(§4)를 쓴다. 확정 사례: 사용자 정의 필드 값 8종은 `customfield` 의 application API 로만 쓴다(D-046) | 리뷰 + (선택) SQL 문자열 정적 검사 테스트 — 각 모듈 infrastructure 소스의 `INSERT INTO`·`UPDATE`·`DELETE FROM` 대상 테이블을 위 소유 표와 대조 |
| **R1 하위 테이블 읽기 조인** | infrastructure SQL 은 의존이 허용된 **하위** 모듈의 테이블을 표시·필터 목적으로 읽기 전용 조인할 수 있다(예: task 가 `workflow_statuses.category` 로 완료 여부 판정. dashboard 의 집계는 허용 예시였지만 실제로는 SQL 없이 task 공개 API 로 한다 — D-081). 상위 모듈 테이블은 읽지 않는다(숨은 역방향 의존) | 리뷰 |
| **R2 권한 범위 재구현 금지** | 목록·집계 SQL 은 `ProjectAccessService.accessibleProjectIds(userId)`(또는 `WorkspaceAccessService.accessibleWorkspaceIds`)가 준 ID 집합으로 `WHERE project_id IN (…)` 을 건다. `project_members`·`workspace_members` 를 직접 조인해 "OWNER/ADMIN 은 암묵 MANAGER" 규칙을 다시 쓰지 않는다 — 규칙이 두 곳에 생기면 반드시 어긋난다 | 리뷰 + 대시보드·목록 부정 테스트(D-030) |

R2 는 D-013 "목록 조회는 접근 가능한 프로젝트로 SQL 에서 먼저 제한"을 만족한다(필터는 SQL 의 WHERE 에 걸리고, 가져온 뒤 거르지 않는다). 한 사용자의 접근 가능 프로젝트는 수십~수백 개 규모라 `IN` 목록으로 충분하다 — Phase 7 대표 규모 측정에서 확인한다.

---

## 4. 순환 함정과 해결: 상향 반응은 동기 이벤트, 상향 조회는 조회 SPI [구현 채택 — AR-07·AR-11·AR-15 가 빌드에서 강제(P1-T06), 이벤트·SPI 자체는 Phase 2 부터]

### 4.1 함정 목록

하위 모듈의 사건이 상위 모듈의 데이터를 **같은 트랜잭션에서** 바꿔야 하는 곳(상향 반응), 그리고 하위 모듈의 응답이 상위 모듈의 데이터를 **읽어야** 하는 곳(상향 조회)이 순환 함정이다.

| # | 상황 | 필요한 동작 | 직접 호출하면 생기는 순환 | 해결 |
|---|---|---|---|---|
| T1 | 회원가입(D-012) | 사용자 생성과 함께 PERSONAL 워크스페이스 · 기본 프로젝트 · 기본 상태 4종 | identity → workspace, 그런데 workspace → identity(구성원 조회) | 이벤트 연쇄 `UserRegistered` → `WorkspaceCreated` → `ProjectCreated` |
| T2 | 프로젝트 생성(D-015) | 기본 상태 4종 시드 | project → workflow, 그런데 workflow → project(권한·존재) | 이벤트 `ProjectCreated` |
| T3 | 프로젝트 구성원 제거(D-019a·D-041 P-03) | ① 담당 해제 ② 참여 삭제 ③ USER 필드 값 삭제 — **④ 보관된 Task 포함**(FK 는 보관 여부를 모른다) — 활동 기록(`cause = MEMBER_REMOVED`) — 복합 FK 때문에 **멤버십 삭제보다 먼저** | project → task, 그런데 task → project | 사전 이벤트 `ProjectMemberRemoving` |
| T4 | 워크스페이스 구성원 제거(D-019a) | 모든 프로젝트에서 T3 + 팀 멤버십 삭제 | workspace → project·team, 그런데 둘 다 → workspace | 사전 이벤트 `WorkspaceMemberRemoving`(→ T3 연쇄) |
| T5 | 상태 보관(D-015) | 그 상태의 **보관되지 않은** Task 를 대체 상태로 이동 + 활동 기록(보관된 Task 는 복원 때 기본 상태로 — 계약 `restoreTask`) | workflow → task, 그런데 task → workflow | 사전 이벤트 `WorkflowStatusArchiving` |
| T6 | 프로젝트 역할이 VIEWER 로 바뀜(D-044) | 그 사람의 담당 해제(보관된 Task 포함, `cause = ROLE_CHANGED` — D-020 "VIEWER 는 담당자 불가"와 일관) | project → task | 이벤트 `ProjectMemberRoleChanged` |
| T7 | 알림(D-026) | Task 배정·댓글과 같은 트랜잭션에 알림 행 | task·collaboration → notification, 그런데 notification → task·collaboration(수신자·제목 조회) | 이벤트 `TaskAssigneeChanged`, `CommentCreated` |
| T8 | 댓글 첨부 | 댓글이 첨부를 보여 주고, 댓글 첨부 업로드는 댓글 검증이 필요 | collaboration ↔ attachment | **배치로 해결**: `POST /comments/{id}/attachments` 를 collaboration 이 처리(§3.3) |
| T9 | Task 요약·타임라인의 마일스톤(계약 `TaskSummary.milestone`, `Timeline.milestones`) | task 응답에 마일스톤 | task → milestone, 그런데 milestone → task(연결 검증·진행률) | **조회 SPI** `TaskMilestoneLookup`(milestone 이 구현) |
| T10 | 현재 사용자의 개인 워크스페이스(계약 `CurrentUser.personalWorkspaceId`) | identity 응답에 워크스페이스 ID | identity → workspace, 그런데 workspace → identity | **조회 SPI** `PersonalWorkspaceLookup`(workspace 가 구현) |
| T11 | 프로젝트의 Task 집계(계약 `Project.taskCounts`) | project 응답에 Task 수 | project → task, 그런데 task → project | **조회 SPI** `ProjectTaskStatistics`(task 가 구현) |
| T12 | 상태별 Task 수(계약 `WorkflowStatus.taskCount`) | workflow 응답에 Task 수 | workflow → task, 그런데 task → workflow | **조회 SPI** `StatusUsageLookup`(task 가 구현) |

### 4.2 결정 — 규칙 E1~E8

| 규칙 | 내용 |
|---|---|
| **E1 하향만 직접 호출** | 모듈은 허용 목록(§3.2)의 하위 모듈 application 공개 API 만 직접 호출한다 |
| **E2 상향 반응은 이벤트** | 하위 모듈은 자기 `<module>.application.event` 패키지에 record 이벤트를 정의하고 `ApplicationEventPublisher` 로 발행한다. 상위 모듈이 자기 `application` 계층의 리스너로 반응한다. 하위 모듈은 상위 모듈의 이벤트 타입을 import 할 수 없으므로(AR-07) **이벤트는 구조적으로 위로만 흐른다** — 이벤트 순환도 생길 수 없다 |
| **E3 같은 트랜잭션·동기** | 리스너 메서드는 `@EventListener` + `@Transactional(propagation = MANDATORY)` 이다. `@Async`·`REQUIRES_NEW`·`@TransactionalEventListener` 는 금지(AR-11). 리스너는 발행 지점에서 즉시, 발행자의 스레드·트랜잭션·커넥션으로 실행된다(연쇄는 깊이 우선). MANDATORY 이므로 트랜잭션 밖에서 발행되면 즉시 `IllegalTransactionStateException` 으로 드러난다 |
| **E4 발행 시점** | 생성형 사실(`…Registered`, `…Created`, `…Changed`)은 쓰기 **후**에 발행한다 — 리스너가 새 행을 FK 로 참조할 수 있게. 제거·보관형(`…Removing`, `…Archiving`)은 쓰기 **전**에 발행한다 — 리스너가 복합 FK 로 묶인 행을 먼저 정리하고, 불변식을 깨면 예외로 **거부(veto)** 할 수 있게 |
| **E5 예외 = 전체 롤백** | 리스너의 예외는 감싸지지 않고 발행자에게 그대로 전파된다. 발행자는 리스너 예외를 잡지 않는다(잡아도 트랜잭션은 이미 rollback-only 라 커밋 시 `UnexpectedRollbackException` 으로 500 이 된다). 결과는 원 요청 전체 롤백 + 그 예외의 `ErrorCode`(도메인 예외) 또는 500 |
| **E6 이벤트 내용** | 발행 모듈의 사실만 담는다: ID, 코드, 행위자 ID, 필요하면 이전/이후 값. 다른 정보는 리스너가 허용된 API 로 조회한다(같은 트랜잭션이라 미커밋 행도 보인다). 비밀값은 넣지 않는다 |
| **E7 외부 부수효과는 커밋 후** | 메일처럼 되돌릴 수 없는 일만 `@TransactionalEventListener(phase = AFTER_COMMIT)` 를 쓰며, `infrastructure` 에만 두고(AR-11c) DB 를 쓰지 않는다. **예외(D-079)**: 자기 모듈 포트의 정리(지운 첨부의 파일 삭제)는 application 이 `TransactionSynchronization.afterCommit` 을 직접 등록해도 된다 — 포트 호출만, DB 미사용, 예외는 잡아 로그 |
| **E8 상향 조회는 조회 SPI** | 하위 모듈의 응답이 상위 모듈 데이터를 필요로 하면(§3.3 표) 하위 모듈이 `<module>.application.spi` 에 **읽기 전용 조회 인터페이스와 결과 record** 를 정의하고, 상위 모듈의 application 이 구현한다(Spring 빈, 구현은 정확히 하나). 컴파일 의존은 상위 → 하위 그대로라 DAG 가 유지된다. 제약: ① 조회만 — 쓰기·이벤트 발행 금지 ② ID 묶음 단위 메서드(N+1 금지) ③ 호출자 트랜잭션 안에서 실행 ④ **구현은 SPI 소유 모듈을 `spi` 패키지 밖으로 되부르지 않는다**(실행 시 재귀 방지 — AR-15a) ⑤ `spi` 패키지에는 인터페이스와 record 만(AR-15b). D-029 의 "포트는 경계에만"에서 **모듈 경계**도 경계로 보는 해석이다 |

### 4.3 이벤트 카탈로그

새 이벤트·구독을 추가하면 이 표를 함께 고친다. 이벤트 record 의 Javadoc 에도 구독 모듈을 적는다.

| 이벤트 (발행 모듈) | 발행 시점 | 구독 모듈 → 동작 | 실패 시 |
|---|---|---|---|
| `UserRegistered(userId)` (identity) | `users` INSERT 직후 | workspace → PERSONAL 워크스페이스 + OWNER 멤버십 생성, `WorkspaceCreated` 발행 | 가입 전체 롤백 |
| `WorkspaceCreated(workspaceId, type, ownerId)` (workspace) | INSERT 직후 | project → `type=PERSONAL` 이면 기본 프로젝트 생성(이름은 소유자 `users.locale` 로 "내 할 일" / "My Tasks"), 소유자를 명시적 MANAGER 로, `ProjectCreated` 발행 | 워크스페이스 생성(=가입) 롤백 |
| `ProjectCreated(projectId, workspaceId, creatorId)` (project) | `projects`·`project_members`·`project_settings` INSERT 직후 | workflow → 기본 상태 4종 시드(D-015) | 프로젝트 생성 롤백 |
| `WorkspaceMemberRemoving(workspaceId, userId, actorId)` (workspace) | `workspaces` 행 잠금 → OWNER 최소 1명 검사(`LAST_OWNER_REQUIRED`) 후, 멤버십 DELETE **직전** | project → 그 워크스페이스의 각 프로젝트(보관된 프로젝트 포함)에서 구성원 제거 절차(→ `ProjectMemberRemoving` 연쇄) · team → 그 워크스페이스의 팀 멤버십 삭제 | 한 프로젝트라도 거부(그 사람이 소유자 → 422 `PROJECT_OWNER_NOT_MANAGER`, D-019b)하면 전체 롤백 |
| `ProjectMemberRemoving(projectId, userId, actorId)` (project) | `projects` 행 잠금 → 소유자 보호 검사(소유자면 422 `PROJECT_OWNER_NOT_MANAGER` — 이 불변식이 "명시적 MANAGER 최소 1명"을 함축, D-019b) 후, 멤버십 DELETE **직전** | task → **보관된 Task 포함**(D-041 P-03) ① 담당 해제 ② 참여 삭제 ③ USER 필드 값 삭제(`CustomFieldValueService.clearUserValues` 호출), 바뀐 Task 마다 `version` 증가 + 활동 기록(`cause = MEMBER_REMOVED`, actor = 제거한 사람) — 보관된 Task 의 이 정리는 `TASK_ARCHIVED` 검사의 예외인 시스템 경로 | 전체 롤백 |
| `ProjectMemberRoleChanged(projectId, userId, oldRole, newRole, actorId)` (project) | 소유자 강등 거부(422 `PROJECT_OWNER_NOT_MANAGER`) 후, UPDATE 직후 | task → `newRole=VIEWER` 이면 그 사람이 담당인 Task(보관된 Task 포함)의 담당 해제 + 활동 기록(`cause = ROLE_CHANGED`) + `version` 증가(D-044) | 전체 롤백 |
| `WorkflowStatusArchiving(projectId, statusId, replacementStatusId, actorId)` (workflow — `WorkflowStatusService.archive`) | `projects` 행 `FOR UPDATE` → 그 상태 행 `FOR UPDATE`(D-048 A-07) → (멱등 200·`VERSION_CONFLICT` 판정 뒤) 검증 `LAST_ACTIVE_STATUS` → `INVALID_DEFAULT_STATUS` → 대체 상태 `INVALID_STATUS`(대체 상태 행 공유 잠금 — 남은 Task 가 없어도 보내면 검증) → 대체 상태 없음 `STATUS_REPLACEMENT_REQUIRED`, 그다음 보관 UPDATE **직전**(D-061) | task(`task.application.TaskStatusArchivingHandler`) → 그 상태의 **보관되지 않은** Task 를 Task 행 `id` 순 잠금(`lockByIds`) 뒤 대체 상태 열의 **끝**으로(원래 열 안 순서 `position` → `id` 유지) 이동 — 전환 규칙 미적용, Task 마다 `version` 증가·`completedAt` 재계산·활동 기록(`UPDATED`/`STATUS`, `cause = STATUS_ARCHIVED`, actor = 보관한 사람). 보관된 Task 는 원래 상태를 유지하고 복원할 때 기본 상태로 옮긴다(D-046, 계약 `archiveWorkflowStatus`·`restoreTask`). **보관 뒤 발행자의 연쇄**(같은 트랜잭션, 구독이 아니라 workflow 자신): 상태 보관 UPDATE → 그 상태가 들어간 전환 규칙 행 삭제 → 지운 행이 있으면 `project_settings.version` +1(`ProjectSettingsService.updateEnforceTransitions` — 강제 여부는 그대로, 옛 화면의 전체 교체 PUT 이 409 가 되게) → 남은 활성 상태의 `position` 0..n-1 재번호(형제 `version` 그대로). 감사 로그는 남기지 않는다(D-061) | 전체 롤백(구독자도 남은 Task 가 있는데 대체 상태가 없으면 `STATUS_REPLACEMENT_REQUIRED` 로 거부 — E4) |
| `TaskAssigneeChanged(taskId, projectId, previousAssigneeId, newAssigneeId, actorId, taskVersion, activityId)` (task) | 배정 활동 이력 행 직후(생성의 담당자 지정 — `CREATED` 행, 수정의 담당자 변경 — `ASSIGNEE` 행, 구성원 제거·VIEWER 강등의 해제도 `newAssigneeId = null` 로 — P6-T03) | notification → `TASK_ASSIGNED`(새 담당자가 있고 행위자가 아니면, 키 `task_assigned:<taskId>:<activityId>`) | 원 변경 롤백(D-026) |
| `CommentCreated(commentId, taskId, projectId, authorId, parentCommentId, parentAuthorId)` (collaboration) | INSERT 직후 | notification → `COMMENT_REPLIED`(부모 작성자) / `TASK_COMMENTED`(담당자·참여자) — 수신자 규칙은 ADR-012 | 원 변경 롤백(D-026) |
| `PasswordResetMailRequested(userId, token)` (identity 내부) | 토큰 해시 INSERT 직후 | identity.infrastructure → **커밋 후** 비동기 메일 발송(E7). `token` 은 `toString()` 이 가려지는 타입으로 감싼다 — record 기본 `toString()` 은 모든 필드를 찍는다 | 메일 실패는 로그만(토큰 미포함), 사용자가 재요청 |

### 4.4 트랜잭션·예외 동작

회원가입(T1) — 연쇄 전체가 한 트랜잭션이다.

```mermaid
sequenceDiagram
    autonumber
    participant C as AuthController<br/>identity.presentation
    participant R as RegistrationService<br/>identity.application
    participant W as PersonalWorkspaceInitializer<br/>workspace.application
    participant P as DefaultProjectInitializer<br/>project.application
    participant F as DefaultStatusSeeder<br/>workflow.application
    C->>R: register(email, password, locale)
    R->>R: 이메일 정규화 · 비밀번호 정책 · BCrypt 해시 — 트랜잭션 밖
    Note over R: 트랜잭션 시작 (TransactionTemplate 또는 별도 빈의 @Transactional)
    R->>R: users INSERT (uq_users__email 위반 → 409 EMAIL_ALREADY_REGISTERED)
    R->>W: publish UserRegistered — 즉시·동기·같은 트랜잭션(MANDATORY)
    W->>W: workspaces · workspace_members INSERT
    W->>P: publish WorkspaceCreated(PERSONAL)
    P->>P: projects · project_members · project_settings INSERT
    P->>F: publish ProjectCreated
    F->>F: workflow_statuses 4행 INSERT
    F-->>R: 연쇄 종료 (깊이 우선으로 돌아옴)
    Note over R: 커밋 — 네 모듈의 행이 함께 확정. 어느 단계든 예외 → 전부 롤백
    R-->>C: userId
    C->>C: 자동 로그인: 세션 생성 · 세션 ID 교체 · CSRF 토큰 교체 (커밋 후)
```

워크스페이스 구성원 제거(T4) — 사전 이벤트와 거부.

```mermaid
sequenceDiagram
    autonumber
    participant WS as WorkspaceMemberService<br/>workspace.application
    participant PJ as 구독: project.application
    participant TM as 구독: team.application
    participant TK as 구독: task.application
    WS->>WS: workspaces 행 FOR UPDATE · OWNER 최소 1명 검사(LAST_OWNER_REQUIRED)
    WS->>PJ: publish WorkspaceMemberRemoving
    loop 그 사람이 구성원인 그 워크스페이스의 프로젝트 (id 오름차순, projects 행 FOR UPDATE, 보관된 프로젝트 포함)
        PJ->>PJ: 소유자 검사 — 그 사람이 소유자면 422 PROJECT_OWNER_NOT_MANAGER 로 거부(D-019b)
        PJ->>TK: publish ProjectMemberRemoving
        TK->>TK: 보관된 Task 포함 — 담당 해제 · 참여 삭제 · USER 값 삭제 · 활동 기록(cause=MEMBER_REMOVED) · version 증가
        PJ->>PJ: project_members DELETE
    end
    WS->>TM: (같은 이벤트) team_members DELETE
    WS->>WS: workspace_members DELETE · 감사 로그
    Note over WS,TK: 한 곳에서라도 예외 → 원 요청 전체 롤백, 그 예외의 오류 코드로 응답
```

같은 이벤트의 리스너(위 project·team)는 서로 독립이어야 한다. 순서가 꼭 필요해지면 `@Order` 와 그 순서를 고정하는 통합 테스트를 함께 둔다.

### 4.5 대안과 기각 이유

| 대안 | 기각 이유 |
|---|---|
| A. 상위 모듈 직접 호출 | 순환. D-029 위반 |
| B. 콜백 인터페이스(SPI) — 하위가 `UserRegistrationHook` 을 정의하고 상위가 구현 | 실행 의미(동기·같은 트랜잭션)는 이벤트와 같다. 그러나 반응 종류마다 인터페이스가 늘고(D-029 "의미 없는 인터페이스" 경계), 한 사실에 여러 반응(활동·알림)을 붙일 때 장황하다. 장점인 명시성은 카탈로그(§4.3) + 통합 테스트로 보완한다 |
| C. 조합 모듈(`onboarding` 등) — 모든 모듈 위에서 순서대로 호출 | 14번째 모듈 = D-029 변경. 가입뿐 아니라 구성원 제거·상태 보관마다 조합 서비스가 필요하고, 엔드포인트(`/auth/register`)가 원래 모듈에서 떨어져 나간다 |
| D. 모듈 병합(workflow 를 project 에 흡수 등) | D-029 모듈 목록 변경, 모듈 비대화. T3·T4·T7 은 병합으로도 안 풀린다 |
| E. 하위 모듈이 상위 테이블을 직접 쓰기 | 쓰기 소유권 붕괴, 검증·활동 기록 우회 |
| F. DB 트리거·`ON DELETE CASCADE/SET NULL` | 활동 기록을 남길 수 없다(D-019a). 복합 FK 의 `SET NULL` 은 NOT NULL 인 `project_id` 까지 NULL 로 만들려다 실패한다. 동작이 코드에 보이지 않는다 |
| G. `@TransactionalEventListener(BEFORE_COMMIT)` | 발행자가 같은 메서드 안에서 결과를 볼 수 없고, 커밋 단계 콜백 안에서 다시 발행한 이벤트(연쇄)의 처리 여부를 프레임워크 내부 동작에 기대야 한다. 즉시 실행보다 얻는 것이 없다 |
| H. 비동기·커밋 후 + 보상 | 가입 직후 워크스페이스가 아직 없는 창이 생기고, 실패 시 보상 로직이 필요하다. 단일 DB 모놀리스가 공짜로 주는 원자성을 버리는 선택 |
| I. Spring Modulith(`@ApplicationModuleListener`, 이벤트 발행 레지스트리) | 기술 스택 밖(사용자 승인 필요). 기본 리스너가 비동기·커밋 후·새 트랜잭션으로 우리가 원하는 원자성과 반대다. 모듈 검증은 ArchUnit 1.5.1 의 모듈 규칙으로 충분하다 [실측: ADR-002] |

상향 조회(E8)의 대안:

| 대안 | 기각 이유 |
|---|---|
| 계약에서 해당 필드를 빼고 프런트가 조합 | 프로젝트 목록의 Task 집계처럼 항목마다 추가 요청이 필요해진다(N 회). 계약의 필드는 화면 요구에서 나왔다 |
| 하위 모듈 SQL 이 상위 모듈 테이블을 조인 | 컴파일 의존이 없어 ArchUnit 이 못 잡는 숨은 역의존(§3.4 R1 위반). 상위 스키마 변경이 하위 모듈을 조용히 깨뜨린다 |
| 엔드포인트를 상위 모듈로 옮기기(예: `/auth/me` 를 workspace 가 처리) | 경로와 모듈 소유가 어긋나고, 같은 리소스의 GET·PATCH 가 다른 모듈로 갈라진다 |
| 하위 테이블에 상위 값 사본 두기(예: `users.personal_workspace_id` 를 workspace 가 하향 호출로 기록) | 순환 없이 가능하지만, 집계(`taskCounts`)처럼 자주 바뀌는 값은 사본 동기화 비용·불일치 위험이 크다. 4곳에 같은 방식(SPI)을 쓰는 편이 단순하다 |
| 조회용 이벤트(요청-응답 이벤트) | 이벤트는 반환값이 없다. 억지로 쓰면 리스너가 이벤트 객체를 채우는 숨은 계약이 생긴다 |

### 4.6 이 방식의 비용과 완화

| 비용 | 완화 |
|---|---|
| 호출 흐름이 코드에서 바로 보이지 않는다 | 이벤트 카탈로그(§4.3), 이벤트 Javadoc 의 구독자 목록, **결과 기준 통합 테스트**("가입하면 워크스페이스 1 · 프로젝트 1 · 상태 4 · MANAGER 1 이 생긴다", "구성원 제거 후 그 사람의 담당·참여·USER 값이 보관된 Task 를 포함해 0") |
| 누가 `applicationEventMulticaster` 빈에 Executor·ErrorHandler 를 설정하면 리스너가 조용히 비동기가 되거나 예외가 삼켜진다 | 그 빈을 재정의하지 않는다. 통합 테스트로 고정: 테스트 리스너가 발행자와 같은 스레드·같은 트랜잭션에서 실행되고, 리스너 예외가 원 트랜잭션을 롤백하는지 확인 |
| 긴 트랜잭션(워크스페이스 구성원 제거 = 프로젝트 수 × Task 수) | 잠금 순서 규칙(§7.3), 대표 규모 측정(Phase 7). 너무 크면 "구성원 제거 예약 + 배치"로 바꾸는 것은 그때 결정 |
| 리스너 하나의 버그가 원 기능을 막는다(예: 알림 버그로 Task 배정 실패) | D-026 이 의도한 트레이드오프. 리스너는 "수신자 없음" 같은 정상 상황에서 예외를 던지지 않는다. dedupe 충돌은 no-op |
| 조회 SPI 는 실행 시 하위 → 상위로 호출이 흐른다 — 구현이 SPI 소유 모듈을 다시 부르면 재귀·순환 호출 | AR-15a 가 빌드에서 막는다(허용 목록 AR-07 은 이 되부름을 허용하므로 별도 규칙이 필요 — 실측). 구현은 자기 테이블과 자기 하위 모듈만 읽는다 |

---

## 5. 계층 규칙과 ArchUnit 강제 (요약 — 상세·코드는 ADR-002)

| 계층 | 패키지 | 들어가는 것 | 의존 가능 | 금지 |
|---|---|---|---|---|
| domain | `<m>.domain..` | 엔티티·값 객체·정책·도메인 예외 — 순수 Java | 같은 모듈 domain, `shared.domain`, 허용 모듈 domain 의 enum·record | Spring·Jakarta·JDBC·Jackson·로깅, 다른 계층 |
| application | `<m>.application..` | 유스케이스 서비스(`@Service`·`@Transactional`), 명령·조회 record, 이벤트(`application.event`), 조회 SPI(`application.spi` — 공개), 포트(`application.port` — 비공개) | domain, `shared.application`, 허용 모듈의 application(포트 제외) | presentation·infrastructure, Servlet·web·http·JDBC |
| infrastructure | `<m>.infrastructure..` | `JdbcClient` 어댑터(포트 구현), 파일·메일 어댑터, 스케줄러 트리거, 설정, **보안 필터 체인·CSRF 핸들러·보안 진입점(`identity.infrastructure.security` — D-047)** | 같은 모듈 application(포트)·domain, `shared.infrastructure` | presentation, 다른 모듈의 infrastructure |
| presentation | `<m>.presentation..` (`rest`, shared 의 `web`) | 컨트롤러, 요청/응답 DTO, 전역 예외 처리·problem 작성·필드 오류 매핑(`shared.presentation.rest`), traceId 필터·UUID 바인딩(`shared.presentation.web`) | application(포트 제외), domain 의 enum·record, `shared.presentation` | infrastructure, `application.port`, 다른 모듈의 presentation |

보안 진입점은 problem 을 직접 만들지 않고 `HandlerExceptionResolver` 로 `@RestControllerAdvice` 에 위임한다 — infrastructure 가 presentation 을 import 하지 않아 AR-03 을 지킨다(초안의 "보안 필터 체인은 presentation" 은 D-047 로 대체).

| 규칙 | 한 줄 요약 |
|---|---|
| AR-01 | 모든 클래스는 `com.taskflow.<14개 모듈>.<domain\|application\|infrastructure\|presentation>..` 안에 있다(`@SpringBootApplication` 클래스 제외) |
| AR-02 | domain 은 Spring·Jakarta·JDBC·Jackson·SLF4J·MariaDB 드라이버·Flyway·Hikari 에 의존하지 않는다 |
| AR-03 | 계층 방향: presentation·infrastructure 는 누구도 접근 못 하고, application 은 presentation·infrastructure 만 접근한다(application 계층은 `optionalLayer` — 클래스가 Phase 2 부터 생긴다) |
| AR-04 | application 은 Servlet·Spring Web·HTTP·JDBC 타입을 모른다 |
| AR-05 / 05b | presentation 은 포트를 쓰지 않고, domain 은 enum·record(및 `shared.domain`)만 본다 |
| AR-06 | 모듈 사이는 상대의 application(포트 제외) 또는 domain enum·record 로만(`shared` 는 전부 공개 — D-029a) — **같은 계층끼리의 모듈 간 접근(infra → 남의 infra)은 AR-03 이 못 잡으므로 이 규칙이 잡는다** |
| AR-07 | 모듈 의존 허용 목록(§3.2) — `shared` 는 어떤 모듈에도 의존하지 않는다 |
| AR-08 | 모듈 순환 금지 |
| AR-10 | `@Transactional` 은 application 에만, `jakarta.transaction.Transactional` 금지 |
| AR-11 | `@EventListener` 는 application 에서 MANDATORY 로, `@Async` 금지 / `@TransactionalEventListener` 는 infrastructure 에만 |
| AR-12 | JDBC 타입은 infrastructure 에만 |
| AR-13 | `@Controller`·`@ControllerAdvice`(메타 애너테이션 기준 — `@RestController`·`@RestControllerAdvice` 포함)는 presentation 에만 |
| AR-14 | `java.time` 의 Clock 없는 `now(…)`, `System.currentTimeMillis()`, `ZoneId.systemDefault()`, `TimeZone.getDefault()`, `UUID.randomUUID()` 호출 금지 |
| AR-15 | 조회 SPI: `application.spi` 에는 인터페이스·record 만(15b), SPI 구현은 SPI 소유 모듈을 `spi` 밖으로 되부르지 않는다(15a) |

[실측] 위 규칙 코드는 ArchUnit 1.5.1 로 스크래치 하네스에서 컴파일·실행했다: 규칙을 지키는 픽스처 23개 클래스는 19개 규칙 모두 통과, 위반 픽스처 13종은 각각 의도한 규칙에서 실패했다(ADR-002 §3.4).
[구현] P1-T06 에서 `apps/api/src/test/java/com/taskflow/architecture/ArchitectureRulesTest.java` 로 이식 — `@ArchTest` 19개, `./gradlew test` 에 포함. 초안과 다르게 옮긴 6건(파일명, AR-02 패키지 추가, AR-03 `optionalLayer`, AR-04·AR-11a/b/c·AR-15a/b 의 `allowEmptyShould(true)`, AR-13 메타 애너테이션, 보안 설정 위치)은 ADR-002 §3.3.1.

---

## 6. 요청 처리 흐름

```mermaid
sequenceDiagram
    autonumber
    participant B as 브라우저 SPA
    participant TF as TraceIdFilter<br/>shared.presentation.web
    participant SEC as Spring Session + Security 필터<br/>identity.infrastructure.security
    participant C as Controller<br/>m.presentation.rest
    participant A as Application 서비스<br/>m.application
    participant AC as ProjectAccessService<br/>project.application
    participant R as JDBC 어댑터<br/>m.infrastructure
    participant H as 오류 변환<br/>shared.presentation.rest
    B->>TF: PATCH /api/v1/tasks/{id} — 쿠키, X-XSRF-TOKEN, body.version
    TF->>TF: traceId 생성 → MDC · 응답 헤더 X-Trace-Id (수신 헤더는 믿지 않음, D-033)
    TF->>SEC: 세션 로드(SPRING_SESSION) → SecurityContext 복원
    SEC->>SEC: CsrfFilter(GET/HEAD/OPTIONS 외, X-XSRF-TOKEN 헤더만 — D-012a) → 인가(/api/v1/** 인증 필요, 목록 밖 경로 denyAll)
    alt CSRF 실패 · 미인증
        SEC-->>B: 403 CSRF_INVALID / 401 AUTHENTICATION_REQUIRED — problem+json + traceId
    end
    SEC->>C: 요청 전달
    C->>C: 요청 형식 — 경로 ID 형식(8-4-4-4-12) 아님 → 404 · 쿼리 → 400 · 본문 해석 불가 → 400 MALFORMED_REQUEST · 알 수 없는 필드·제약 위반 → 400 VALIDATION_FAILED(fieldErrors)
    C->>A: update(actorId, taskId, command)
    Note over A: 트랜잭션 시작 — READ COMMITTED (D-042)
    A->>R: Task 로드 → projectId
    A->>AC: requireRole(actorId, projectId, MEMBER)
    Note over AC: 읽기 불가 → 404 RESOURCE_NOT_FOUND · 역할 부족 → 403 ACCESS_DENIED
    A->>A: 도메인 규칙 (보관 → 409 TASK_ARCHIVED, 일정 → 422 INVALID_SCHEDULE …)
    A->>R: UPDATE … SET …, version = version + 1 WHERE id = ? AND version = ?
    Note over A,R: 0행 → 재조회: 있으면 409 VERSION_CONFLICT(currentVersion), 없으면 404
    A->>R: task_activities INSERT (같은 모듈, 직접)
    A->>A: 이벤트 발행 → 같은 트랜잭션 리스너(알림)
    Note over A: 커밋
    A-->>C: 결과 record
    C-->>B: 200 + 응답 DTO(version 포함)
    H-->>B: 예외는 어디서 나든 problem+json {type, title, status, code, detail, fieldErrors, traceId}
```

| 단계 | 규칙 |
|---|---|
| 필터 순서 | [구현] `TraceIdFilter`(order `Ordered.HIGHEST_PRECEDENCE + 10` — `WebFilterConfiguration`, REQUEST·ASYNC·ERROR 디스패치)는 Spring Security 필터 체인(order −100)보다, Spring Session 도입 후에는 `SessionRepositoryFilter`(`Integer.MIN_VALUE + 50`)보다도 **앞**이다 — 보안 단계의 오류 응답에도 traceId 가 들어가게 |
| 보안 단계 오류 | 401 `AUTHENTICATION_REQUIRED`·403 `CSRF_INVALID` 는 DispatcherServlet 밖에서 난다 → [구현] 진입점·거부 처리기 `ProblemSecurityHandler`(`identity.infrastructure.security`)가 예외를 `HandlerExceptionResolver` 로 넘겨 `GlobalExceptionHandler`(`shared.presentation.rest`, `@RestControllerAdvice`)가 다른 오류와 같은 problem 을 만든다. 컨테이너 ERROR 디스패치는 `ProblemErrorController` 가 problem 으로 바꾼다 |
| CSRF 토큰 위치 | `X-XSRF-TOKEN` **헤더에서만** 읽는다 — `_csrf` 폼 파라미터는 무시(D-012a, ADR-005 §3.2). [구현] `HeaderOnlyCsrfTokenRequestHandler` — 헤더 원문 비교(D-038) |
| 현재 사용자 | presentation 이 `SecurityContext` 의 `AuthenticatedUser` 에서 `actorId` 를 꺼내 application 에 **명시적으로** 넘긴다. application 에는 "현재 사용자" 조회 포트를 두지 않는다 — 리스너·스케줄 작업처럼 HTTP 요청이 없는 실행 경로에서도 같은 서비스를 쓸 수 있게 **[Proposed: D-029 의 "현재 사용자 경계" 해석]**. 세션 principal 이름은 사용자 ID(D-044) |
| 판정 순서 | 계약 README §2.2(D-049): CSRF(403) → 인증(401) → 요청 형식(**경로 → 쿼리 → 본문** — 경로 ID 형식 오류는 404, 그 밖 400·413·415. Spring 이 핸들러 파라미터를 선언 순서대로 해석하는 실제 동작 — P1-T06 실측) → 리소스 접근(404) → 역할 권한(403) → 상태 충돌(409, 보관은 바깥부터 `PROJECT_ARCHIVED` → `TASK_ARCHIVED`)·도메인 규칙(422). 읽을 수 없는 리소스에 409/422 를 주면 존재가 새어 나간다 |
| 본문 속 참조 | 본문의 ID 는 **대상 프로젝트 범위 안에서만** 조회한다. 다른 프로젝트에 존재하든 아예 없든 같은 오류(모두 422)를 준다 → UUID 존재 여부를 알아내는 오라클이 생기지 않는다. 문맥별 코드(계약): `statusId` → `INVALID_STATUS`(보관된 상태 포함), `assigneeId` → `ASSIGNEE_NOT_ALLOWED`(VIEWER·암묵적 MANAGER 포함), `participantIds` → `PARTICIPANT_NOT_ALLOWED`, `fieldId` → `CUSTOM_FIELD_NOT_IN_PROJECT`(보관된 필드 포함 — D-049), `optionId` → `CUSTOM_FIELD_OPTION_INVALID`(보관된 옵션 포함), USER 값 → `CUSTOM_FIELD_VALUE_INVALID`, `parentTaskId` → `INVALID_PARENT_TASK`, 의존성·마일스톤 연결의 대상 Task → `TASK_NOT_IN_PROJECT`, `teamId` → `TEAM_NOT_IN_WORKSPACE`. 보관된 대상을 가리키는 것도 같은 코드다(원칙 ④ — D-048 A-16) |
| 응답 | 응답 필드는 항상 존재 + nullable(D-028). `version` 포함(D-009). 생성 201 은 본문만(`Location` 없음 — 계약 README §7) |

---

## 7. 트랜잭션 경계와 동시성

### 7.1 원칙

- **트랜잭션 = application 서비스의 public 메서드 하나.** 쓰기는 `@Transactional`, 조회는 `@Transactional(readOnly = true)`. 컨트롤러·도메인·infrastructure 에는 선언하지 않는다(AR-10).
- 이벤트 리스너는 발행자 트랜잭션에 MANDATORY 로 합류한다(§4).
- 예외 하나: 거부와 함께 남겨야 하는 보안 기록(로그인 실패 등)은 `AuditLogService.recordIndependently` = `REQUIRES_NEW` 로 분리한다 — 거부 예외의 롤백에 기록이 휩쓸리지 않게(D-012, Forge 교훈). 같은 빈 안에서 부르면 프록시를 거치지 않아 새 트랜잭션이 생기지 않으므로 **별도 빈**이어야 한다.
- 도메인·애플리케이션 예외는 unchecked 다. Spring 기본 규칙은 checked 예외에 롤백하지 않는다.
- **트랜잭션 안에서 하지 않는 일** — 커넥션 풀(Hikari 기본 10) 고갈 방지:

| 일 | 이유 | 대신 |
|---|---|---|
| BCrypt 해시·검증(strength 12, 수백 ms) | 그동안 커넥션을 쥔다 | 해시 후 쓰기 구간만 트랜잭션(D-044). 로그인은 트랜잭션 없이 조회 1회 |
| SMTP 발송 | 느리고 되돌릴 수 없다 | 커밋 후 비동기(E7, D-044) |
| 파일 바이트 쓰기·형식 판별 | 크기만큼 오래 걸린다 | 임시 파일 → 판별 → 최종 위치 → 메타데이터 INSERT 만 트랜잭션(ADR-008) |

### 7.2 격리 수준 — READ COMMITTED **[실측 + D-042·D-049, 구현됨]**

[실측] 2026-10-25, `mariadb:12.3`(12.3.3) 임시 컨테이너. 세션 A 가 행을 먼저 읽고, 세션 B 가 같은 행의 `version` 을 0→1 로 바꿔 커밋한 뒤, A 가 `UPDATE … WHERE id = ? AND version = 0` 을 실행했다.

| A 의 격리 수준 | A 의 UPDATE | A 의 일반 SELECT 재조회 | A 의 `LOCK IN SHARE MODE` 재조회 |
|---|---|---|---|
| REPEATABLE READ (서버 기본, `innodb_snapshot_isolation=ON` 기본) | **ERROR 1020** `Record has changed since last read` | — | — |
| REPEATABLE READ + `innodb_snapshot_isolation=OFF` | 0행 | **0 — 오래된 스냅샷** | 1 |
| READ COMMITTED | 0행 | 1 | 1 |

이 결과가 뜻하는 것:

1. 서버 기본값 그대로면 "먼저 읽고(권한 검사·검증) 나중에 버전 조건 UPDATE"하는 D-009 의 흐름이 동시 수정 시 **0행이 아니라 SQL 오류**를 낸다. 번역하지 않으면 500 이 된다.
2. 스냅샷 격리를 꺼도, 0행 뒤의 일반 재조회가 오래된 version 을 돌려줘 `currentVersion` 이 클라이언트가 보낸 값과 같아진다 → 클라이언트가 같은 버전으로 다시 보내 영원히 충돌한다.
3. D-022(의존성 순환 검사)도 같은 함정에 걸린다: 프로젝트 행을 `FOR UPDATE` 로 잠근 **뒤**에 읽는 간선 목록이, 잠금 전에 만들어진 스냅샷이면 방금 커밋된 반대 방향 간선을 못 보고 순환을 허용한다.

**결정 (D-042, D-049)**: 애플리케이션 연결의 격리 수준을 READ COMMITTED 로 고정한다 — [구현] `application.yml`·`application-prod.yml` 에 Hikari `spring.datasource.hikari.transaction-isolation: TRANSACTION_READ_COMMITTED` **그리고** JDBC URL `transactionIsolation=READ_COMMITTED`. 둘 다 두는 이유(D-049 실측): HikariCP 7.0.2 는 풀 설정값이 첫 연결에서 읽은 서버 기본과 같으면 SET 을 생략한다 — 서버 기본(cnf)이 이미 READ-COMMITTED 면, 그 뒤 서버 기본이 바뀌어도 새 연결이 REPEATABLE-READ 가 된다. 공용 cnf 에도 `transaction-isolation = READ-COMMITTED`(수동 조회용 — 앱은 기대지 않는다). 안전망으로 오류 1020 은 `MariaDbSqlExceptionTranslator` → 409 `VERSION_CONFLICT`(`currentVersion` = null, §11). 비용: 한 트랜잭션 안의 두 SELECT 가 서로 다른 시점을 볼 수 있다 — 한 시점이 필요한 집계는 단일 SQL 로 계산한다. 이진 로그를 켤 때는 `binlog_format` 을 ROW(실측 기본값) 또는 MIXED 로 둔다(READ COMMITTED 는 STATEMENT 와 함께 쓸 수 없다). 상세는 ADR-003 §3.6·ADR-011 §3.3. 테스트: `TransactionIsolationTest`.

[실측] MariaDB 12.3 은 `SELECT … FOR SHARE` 를 문법 오류(1064)로 거부한다 — P0-T08-ADR 에서 12.3.3 으로 재확인. 공유 잠금은 `LOCK IN SHARE MODE`, 배타 잠금은 `FOR UPDATE` 를 쓴다. 결정 로그 D-048 A-07 의 "`FOR SHARE`"는 공유 잠금이라는 뜻으로 읽는다.

### 7.3 잠금 규칙

| 규칙 | 내용 | 근거 |
|---|---|---|
| L1 낙관적 잠금 | 수정 가능한 엔티티(스키마 명세 §1.5 의 14개 테이블)는 `version` 조건 UPDATE. 0행이면 재조회해 409 `VERSION_CONFLICT`(+`currentVersion`) 또는 404 `RESOURCE_NOT_FOUND`. **시스템이 바꾸는 경우(상태 보관에 따른 이동, 복원 시 보관된 상태 → 기본 상태 이동, 구성원 제거·VIEWER 강등에 따른 담당 해제 — 보관된 Task 포함)에도 version 을 올린다** — 그래야 그 Task 를 열어 둔 사용자가 옛 값으로 덮어쓰지 못한다(계약의 상태 보관·복원 설명과 일치) | D-009, D-041 P-04, D-044, D-046 |
| L2 집합 불변식은 부모 행 잠금 | "OWNER 최소 1명"(workspaces 행 — `LAST_OWNER_REQUIRED`), "소유자는 명시적 MANAGER — 따라서 명시적 MANAGER 최소 1명"·"기본 상태 정확히 1개·활성 상태 최소 1개"·"의존성 순환 금지"(projects 행 — `PROJECT_OWNER_NOT_MANAGER`·`INVALID_DEFAULT_STATUS`·`LAST_ACTIVE_STATUS`·`DEPENDENCY_CYCLE`), "하위 Task 생성·부모 보관"(부모 tasks 행 — `PARENT_ARCHIVED`. WBS 뒤에는 L3b: 부모가 있는 생성은 사슬 뿌리 → 부모, 부모 변경·이동은 projects 행 배타), 개수 상한(세는 집합의 부모 행 — `LIMIT_EXCEEDED`, ADR-011 §3.4 세부 표. WBS 의 자손 1,999 는 L3b) — 부모 행 `SELECT … FOR UPDATE` 후 검사하고 쓴다. 두 트랜잭션이 각각 "아직 2명 남았다"를 보고 동시에 강등하면 0명이 된다(write skew). 소유권을 B 에게 넘기는 동안 다른 MANAGER 가 B 를 강등하면 소유자가 MANAGER 가 아니게 된다 — 서로 다른 행을 바꾸므로 낙관적 잠금이 못 잡는다 | D-013, D-015, D-019b, D-022, D-042, D-048 A-23 |
| L2a 상태 보관 ↔ 상태 지정 | 상태 보관은 projects 행 → 그 상태 행 `FOR UPDATE`, 상태를 지정하는 쓰기(Task 생성·상태 변경·복원)는 Task 행을 쓰기 **전에** 그 상태 행을 공유 잠금(`LOCK IN SHARE MODE`)으로 읽어 `archived_at IS NULL` 을 재검사 — 보관과 지정이 동시에 커밋되어 보관되지 않은 Task 가 보관된 상태를 가리키는 일을 막는다(지정 쪽 422 `INVALID_STATUS`). Phase 4 동시성 테스트 | D-048 A-07 |
| L3 잠금 순서 | workspaces → users → projects → 프로젝트 안의 설정 행(workflow_statuses·custom_field_definitions·milestones) → tasks → task_comments, 같은 종류는 id 오름차순(**tasks 는 WBS 뒤 L3b — (깊이, id) 순**). 이벤트 연쇄도 이 순서를 따른다(§4.4) — 교착 예방. 상태 지정 쓰기가 "상태 행 → Task 행" 순서인 것도 이 규칙이다(ADR-011 §3.4) | D-042(잠금 순서는 ADR-011) |
| L3b WBS 작업 트리(구현 — D-133, 카드 WBS-03 `95c5050`~WBS-06 `912ff12`) | Task 트리가 5단계가 되면(D-128) tasks 행끼리의 순서는 id 순이 아니라 **(깊이, id)** 다 — 옮겨진 Task 는 조상의 UUIDv7 이 자손보다 클 수 있어 id 순과 "조상 → 자손" 이 엇갈린다(1213 → 500). ① **모양 변경**(`updateTask` 의 부모 변경·`moveTask`)은 projects 행 `FOR UPDATE` 가 첫 잠금(의존성 변경과 같다) — 다른 Task 쓰기는 projects 행 공유 잠금이라 직렬화되고, 순환·깊이 5·자식 200·자손 1,999·의존성 판정은 얼어 있는 트리를 읽는다. ② **그 밖의 계층 쓰기**(부모가 있는 생성·일정 변경과 집계·보관·복원)는 사슬을 잠그지 않고 읽은 뒤 뿌리 → … → 부모 → 자기 → 자손을 깊이 단계마다 한 문장으로 잠근다(한 문장 안은 기본 키 순). ③ **여러 행을 한꺼번에 잠그는 경로**(마일스톤 연결·`lockByIds`)도 깊이 단계마다 한 문장, 얕은 단계부터 — 여러 깊이를 한 `IN` 목록에 담지 않는다(그 문장은 기본 키 순으로 잠근다). ④ 다른 프로젝트 `parentTaskId`·`afterTaskId`·`rootTaskId` 는 모든 잠금 전에 판정(존재·잠금 대기 오라클 없음). **[구현]** `TaskHierarchyLocks`(호출자 표가 Javadoc 에): ① 의 모양 변경은 자기 행 하나만 잠그고(새 부모·사슬·하위 트리는 잠그지 않고 읽는다) 옛·새 사슬의 요약 집계 UPDATE(`TaskRollups.recomputeChains` — 아래에서 위로)와 다시 매기기 UPDATE 는 그 배타 잠금 아래라 (깊이, id) 순에서 면제다(WBS-06 리뷰 c1 R5). ② 부모가 있는 생성은 `lockChain`(뿌리 → 부모 한 행씩), 보관·복원 연쇄는 `lockChildLevel`(단계마다 한 문장). ③ `lockByDepth` 를 쓰는 곳은 지금 마일스톤 연결(`TaskMilestoneLinks.lockForLinking`)뿐이다 — WBS-03 이 부모 변경에 잠시 쓴 두 행 `lockByDepth`(Queen 결정 R1(a))는 WBS-04 의 projects 행 `FOR UPDATE` 가 대신했다. 시험: AC-381 50회 경쟁·`LockWaits` 결정적 경우, ④ 는 `ForeignHierarchyIdLockSecurityTest`(WBS-14 — D-134) | D-128, D-133, D-134, ADR-011 §3.4 "WBS 부록", ADR-014 |
| L3a 위키(W4 가 생성·이동, W5 가 휴지통·복원·영구 삭제) | 트리 구조 변경(생성·이동·휴지통·복원·영구 삭제)은 workspaces 행(`WorkspaceAccessService.lockForUpdate`) → wiki_pages 행 → 다시 판정(구성원·역할·묶음 — 잠그기 전 판정은 그사이 낡을 수 있다). 생성·이동·휴지통·복원은 살아 있는 페이지 행 전부(`lockLiveTree`), 복원·영구 삭제는 묶음의 행(`lockBundle`)을 `FOR UPDATE` 한다. 이 잠금이 순환 금지·깊이 10·페이지 2,000·빽빽한 순서를 워크스페이스 단위로 직렬화한다(L2 와 같은 생각). **규칙: 어떤 트랜잭션도 workspaces 행보다 먼저 wiki_pages 행을 잠그지 않는다**(W4 리뷰 R2) — 구조 변경은 워크스페이스 배타 잠금을 쥔 채 살아 있는 페이지 행 전부를 잠그므로, 페이지 행을 먼저 쥐고 워크스페이스 행을 기다리는 트랜잭션은 교착을 만든다. 페이지 행 하나만 잠그고 워크스페이스 행을 잠그지 않는 쓰기(제목·본문 편집)는 그 잠금이 풀릴 때까지 기다릴 뿐이다. 여러 페이지 행 잠금은 **id 순이 아니라 스캔한 인덱스 순서**로 잡힌다(W4 리뷰 R3 — `FOR UPDATE` 는 읽는 순서대로 잠그고 `ORDER BY` 는 그 뒤다). 같은 워크스페이스의 다중 행 페이지 잠금은 모두 워크스페이스 배타 잠금 뒤에서만 일어나 서로 직렬화되므로 이 순서는 교착을 만들지 않는다. 2,000 페이지에서 구조 변경과 동시 이름 바꾸기의 기다림 실측은 ADR-013 §3.3(카드 W5 — 몇 ms). 위키 파일 업로드(카드 W7)는 이 규칙대로 **workspaces 행 배타 잠금이 첫 행 잠금**이고(`WikiPageFileTarget.lockForUpload` — Task·댓글 첨부와 한 워크스페이스 용량 합(D-092)과 페이지당 파일 100 의 경쟁을 직렬화) → 구성원 재판정 → 그 페이지 행 하나 `FOR UPDATE`·살아 있음 재판정이다 — 그래서 이동 뒤에 줄 선 업로드는 아무 행도 쥐지 않고 기다린다(`WikiFileLimitIntegrationTest` — 순서를 뒤집으면 1213, 작업자 가드 깨뜨려 보기). 위키 파일 삭제는 workspaces 행 공유 잠금 → 다시 판정 → 소프트 삭제다(페이지 행을 잠그지 않는다). 제목·본문 편집은 L1 | D-123, D-125, ADR-013 §3.3 |
| L4 DB 제약은 최후 방어선 | 제약 위반은 **소유 모듈의 infrastructure 어댑터**가 제약 이름(D-008)으로 도메인 예외로 번역한다(예: `uq_users__email` → 409 `EMAIL_ALREADY_REGISTERED`). 번역되지 않은 위반은 500 `INTERNAL_ERROR`, 제약 이름은 로그에만 **[Proposed]**. (동시 수정 경쟁이 DB 오류 1020 으로 올라오는 경우만은 공용 번역기가 409 로 바꾼다 — §11) | D-019, D-010 |

---

## 8. 이벤트 흐름: 활동 이력·알림·감사 로그

| 기록 | 소유 | 쓰는 경로 | 트랜잭션 |
|---|---|---|---|
| 활동 이력 `task_activities` (D-027·D-044·D-048 A-02) | task | ① task 내부 변경: task 서비스가 직접 ② 상위 모듈의 Task 관련 변경(마일스톤 연결·첨부 등): `task.application.TaskActivityRecorder` 호출(하향) ③ 하위 모듈 사건(구성원 제거·역할 강등·상태 보관): task 의 이벤트 리스너가 기록 | 원 변경과 같은 트랜잭션 |
| 알림 `notifications` (D-026) | notification | ① `TaskAssigneeChanged`·`CommentCreated` 리스너 ② `@Scheduled` 마감 임박·지연 작업(dedupe 키로 멱등) | ① 원 변경과 같은 트랜잭션 ② 작업 자체 트랜잭션(청크 단위) |
| 감사 로그 `audit_logs` (D-027·D-027a, FK 없음 — D-041 P-09) | shared | `AuditLogService.record`(같은 트랜잭션 — 변경이 롤백되면 기록도 롤백) / `recordIndependently`(`REQUIRES_NEW` — 거부·실패 기록) **[메서드 구성 Proposed]** | 상동 |

```mermaid
flowchart LR
    subgraph tx["원 요청의 트랜잭션 하나"]
        ts["task.application<br/>TaskService.update"] -->|"직접"| act[("task_activities")]
        ts -->|"TaskAssigneeChanged"| nl["notification.application<br/>리스너"]
        nl --> nt[("notifications")]
        ts -->|"record"| au[("audit_logs")]
    end
    sch["notification.infrastructure<br/>@Scheduled 트리거"] --> dr["DueReminderService.run(now)"] -->|"dedupe UNIQUE"| nt
    pr["identity 로그인 실패"] -->|"recordIndependently<br/>REQUIRES_NEW"| au
```

내용 규칙(무엇을, 어떤 형식으로)은 ADR-011(활동·감사)과 ADR-012(알림)에 있다. 요점:
- **활동 이력 값은 그 시점의 표시용 스냅샷**(계약 `TaskActivity` 표 — 담당자 `{id, displayName}`, 상태 `{id, category, nameKo, nameEn}` 등)이라 이후 이름이 바뀌어도 그대로 보인다. `cause` 는 NOT NULL enum 6종(`USER`·`MEMBER_REMOVED`·`ROLE_CHANGED`·`STATUS_ARCHIVED`·`PARENT_ARCHIVED`·`PARENT_RESTORED` — D-048 A-02), `field` 는 `type = UPDATED` 와 양방향(D-051), Task 설명 변경은 이전·이후 값 둘 다 null, 다른 텍스트 필드는 값 기록(D-044).
- 감사 대상: 로그인 성공·실패, 로그아웃, 비밀번호 재설정 요청·확정, 비밀번호 변경, 역할·구성원 변경, 보관·복원(프로젝트·Task), 필드 보관, 첨부 삭제, 댓글 삭제(D-027·D-027a·D-051) — `event_type` 허용 목록의 정본은 스키마 명세 §2.5 표(19개). 댓글 삭제는 활동 이력이 아니라 감사 이벤트 `COMMENT_DELETED`(본문 없음)로만 남는다(D-051).
- 공통: 비밀번호·토큰·세션 ID·재설정 링크는 어떤 기록에도 넣지 않는다(D-027).

---

## 9. 시간 · ID · i18n

| 주제 | 규칙 | 근거 |
|---|---|---|
| 시계 | `java.time.Clock`(UTC) 빈 하나를 주입한다 — [구현] `SharedKernelConfiguration` 의 `MicrosecondClock(Clock.systemUTC())`(마이크로초로 끊어 `DATETIME(6)` 왕복 값이 같게, JDK 21 `Clock.tick(…, 1µs).millis()` 0 나눗셈 버그 회피 — D-038 D-007a). Clock 없는 `now(…)`·`System.currentTimeMillis()`·`ZoneId.systemDefault()`·`TimeZone.getDefault()` 금지(AR-14) — 이 Mac 의 JVM 기본 시간대는 Asia/Seoul 이고, 백엔드 테스트 JVM 도 일부러 Asia/Seoul 이다(D-045 P-05) | D-007, D-038 |
| 저장 | 타임스탬프 `DATETIME(6)` UTC, 날짜 `DATE`. [구현] `Instant` 는 반드시 `JdbcValues.utc()` 로 UTC `LocalDateTime` 바인딩, 읽기는 `JdbcValues.getInstant` — Connector/J 3.5.10 의 `InstantCodec` 이 URL 시간대 옵션을 무시하고 JVM 기본 시간대로 저장하기 때문이다(D-007a). JDBC URL 의 `connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true&preserveInstants=true`(세션 `time_zone='+00:00'`)는 진단 SQL 의 `NOW()`·`Timestamp` 변환을 위한 이중 안전장치다. **시간 컬럼에 DB 기본값은 없다** — 앱이 `Clock` 으로 넣는다(스키마 명세 §1.6, `MigrationFilesTest` 가 마이그레이션의 DB 시각 기본값을 금지) | D-007, D-007a |
| "오늘" | `LocalDate.now(clock.withZone(사용자 time_zone))` — 지연·마감 임박 판정은 사용자 시간대 | D-007 |
| ID | `shared.domain.IdGenerator`(UUIDv7) 주입, `UUID.randomUUID()` 금지(AR-14). 모듈 경계를 넘는 ID 는 `java.util.UUID`. [실측] MariaDB 12.3 네이티브 `UUID` 컬럼은 v7 값을 시간 순서대로 정렬한다(v1 만 바이트를 재배치) → PK 삽입이 순차적이다. 문자열 파라미터 비교도 PK 상수 조회(`const`)로 실행된다 | D-006 |
| i18n | API 는 번역된 문장을 내보내지 않는다 — 안정 코드(`ErrorCode`·카테고리·enum)와 데이터(`nameKo`/`nameEn`)만, problem `title`/`detail` 은 개발자용 영어. 번역은 프런트의 i18n 키가 맡는다. 서버가 문장을 만드는 곳은 메일뿐(수신자 `users.locale`) | D-043, ADR-007 |

---

## 10. 권한 검사 일원화 (D-013, D-029)

| 서비스 (모듈) | 대표 메서드 | 실패 |
|---|---|---|
| `WorkspaceAccessService` (workspace.application) | `requireMember(userId, workspaceId)`, `requireRole(userId, workspaceId, WorkspaceRole)`, `accessibleWorkspaceIds(userId)` | 비구성원 404 `RESOURCE_NOT_FOUND`, 역할 부족 403 `ACCESS_DENIED` |
| `ProjectAccessService` (project.application) | `requireRead(userId, projectId) → ProjectAccess(effectiveRole, archived)`, `requireRole(userId, projectId, ProjectRole)`, `requireWritable(userId, projectId, ProjectRole)`, `accessibleProjectIds(userId)` | 읽기 불가 404 `RESOURCE_NOT_FOUND`, 역할 부족 403 `ACCESS_DENIED`, 보관된 프로젝트에 쓰기 409 `PROJECT_ARCHIVED` |
| `TaskAccessService` (task.application) | `requireRead(userId, taskId) → TaskRef(taskId, projectId, role, archived)`, `requireWrite(userId, taskId, ProjectRole)` | Task 없음 · 프로젝트 읽기 불가 **모두 404** `RESOURCE_NOT_FOUND`, 보관 Task 쓰기 409 `TASK_ARCHIVED`(구성원 제거·역할 강등의 시스템 정리는 이 검사의 예외 — D-041 P-03) |

- 유효 프로젝트 역할 = `project_members` 의 역할, 또는 워크스페이스 OWNER/ADMIN 이면 암묵 MANAGER. 순서 VIEWER < MEMBER < MANAGER(D-013).
- 모든 유스케이스의 첫 단계가 이 서비스 호출이다. 상위 모듈(댓글·첨부·마일스톤)은 `TaskAccessService` 를 쓴다 — "Task 로드 + 프로젝트 권한"을 모듈마다 다시 조립하지 않는다.
- 목록·집계는 `accessible…Ids` 로 SQL 을 먼저 제한한다(§3.4 R2).
- 참여자 등록·팀 소속은 권한을 주지 않는다(D-013, D-020) → 이 서비스들은 `task_participants`·`team_members` 를 보지 않는다.
- 검증: 다른 워크스페이스 ID 로 읽기·쓰기 → 404 부정 테스트, 가드를 일부러 부숴 빨간불 확인(D-030).

---

## 11. 오류 처리 (D-010, D-028, D-048 A-16, D-049 — P1-T06 실측 반영)

### 11.1 정본과 구현

- **오류 코드 이름과 HTTP 상태의 유일한 정본은 계약(`contracts/openapi.yaml`)의 `ErrorCode` enum(56개)과 그 설명 표**다(코드마다 상태 하나). 이 문서와 ADR 이 쓰는 코드 이름은 그것을 그대로 옮긴 것이고, 어긋나면 계약이 이긴다. 다른 문서에서 쓰던 옛 이름 → 정본 이름은 계약 README §16. 필드 오류 코드는 계약의 `FieldErrorCode`(`REQUIRED`·`INVALID_FORMAT`·`TOO_SHORT`·`TOO_LONG`·`OUT_OF_RANGE`·`INVALID_VALUE`·`DUPLICATE`·`UNKNOWN_FIELD`).
- [구현] `shared.domain.ErrorCode` 는 계약과 같은 56개이고 **코드마다 HTTP 상태·고정 제목(개발자용 영어 — D-043)·기본 detail 을 필드로 가진다**(순수 Java 값 — AR-02 통과). 계약과의 일치(이름 집합 + 코드별 HTTP 상태)는 `ContractDriftTest` 가 강제한다(D-028 ④). 초안의 "presentation 의 `ErrorCode → HttpStatus` 완전 `switch`"[Proposed]는 이 구현으로 대체됐다 — 상태가 enum 의 필드라 매핑 누락이 생길 수 없다.
- 도메인·애플리케이션 예외는 `DomainException(ErrorCode, detail[, fieldViolations])` 이다. `VERSION_CONFLICT` 는 `DomainException.versionConflict(detail, currentVersion)` 으로만 만든다(`currentVersion` 필수 — D-009).
- problem 본문은 한 곳에서 만든다 — [구현] `shared.presentation.rest` 의 `Problems`·`GlobalExceptionHandler`(`@RestControllerAdvice`). 보안 진입점·거부 처리기(`ProblemSecurityHandler`)는 `HandlerExceptionResolver` 로 위임하고, 서블릿 컨테이너의 ERROR 디스패치는 `ProblemErrorController` 가 problem 으로 바꾼다. 모든 필드가 항상 있다(`currentVersion` 은 `VERSION_CONFLICT` 가 아니면 null — D-028).
- 500 은 `INTERNAL_ERROR` + traceId 만. 예외 메시지·SQL·스택은 로그에만(traceId 와 함께).

### 11.2 400 · 422 · 409 경계 (D-048 A-16 원칙, 적용 기준·예외는 D-049)

| # | 상황 | 상태·코드 |
|---|---|---|
| ① | 요청(본문·경로·쿼리)만으로 판정되는 형식·조합 오류 | 400 `VALIDATION_FAILED` — 단 경로 ID 형식 오류는 존재를 숨기려고 404 |
| ② | 서버 상태와 비교해야 판정되는 의미 오류(참조 무효·불변식·개수 상한) | 422 |
| ③ | 자기 자신(또는 그것을 담은 상위 리소스)이 보관된 리소스를 수정 | 409 `*_ARCHIVED` — `PROJECT_ARCHIVED`·`TASK_ARCHIVED`·`PARENT_ARCHIVED`·`STATUS_ARCHIVED`·`MILESTONE_ARCHIVED`·`CUSTOM_FIELD_ARCHIVED`(D-049 로 409 — 보관된 필드 자신·그 옵션의 수정) |
| ④ | 다른 쓰기에서 보관된 리소스를 참조 | 422 — 없음·다른 프로젝트·보관됨을 한 코드로: `INVALID_STATUS`·`CUSTOM_FIELD_NOT_IN_PROJECT`(보관된 필드에 값 쓰기 포함 — D-049)·`CUSTOM_FIELD_OPTION_INVALID` |

- **승인된 예외(D-049, 계약 README §17.3)**: E-2 자격 증명 입력 오류 — `PASSWORD_POLICY_VIOLATION`·`PASSWORD_RESET_TOKEN_INVALID`·`CURRENT_PASSWORD_MISMATCH` 는 서버 값과 비교해도 400(형식 오류와 구분하지 않아 추측 단서를 줄임). E-3 요청만으로 판정되지만 422 — `INVALID_SCHEDULE`(D-022)·자기 자신을 선행으로 하는 `DEPENDENCY_CYCLE`·자기 자신을 부모로 하는 `INVALID_PARENT_TASK`(같은 규칙의 다른 경우와 코드 통일).
- 상태 코드 전체(413 `PAYLOAD_TOO_LARGE`, 415 `UNSUPPORTED_MEDIA_TYPE`·`FILE_TYPE_NOT_ALLOWED`, 422 `PREVIEW_NOT_SUPPORTED` 등)는 계약 표가 정본이다.

### 11.3 요청 오류의 분류 — P1-T06 실측 (D-045, D-049) [구현 — `shared.presentation.rest.RequestErrors`·`FieldErrorCodes`, `shared.presentation.web`]

- **검사 순서**: CSRF(403) → 인증(401) → 요청 형식(**경로 변수 → 쿼리 파라미터 → 본문** — Spring 이 핸들러 파라미터를 선언 순서대로 해석하는 실제 동작) → 리소스 접근(404) → 역할(403) → 409·422(계약 README §2.2).
- **경로 변수**: UUID 는 8-4-4-4-12 16진수만(대소문자 무관) — JDK `UUID.fromString` 이 받아 주는 짧은 형식(`1-2-3-4-5`)을 거부한다(`UuidBindingAdvice` + `StrictUuidEditor` — 기본 `UUIDEditor` 로 되돌아가지 않게 편집기를 등록). 형식이 아니면 **404 `RESOURCE_NOT_FOUND`, `fieldErrors` 없음**(존재·형식 정보를 드러내지 않음 — D-045).
- **쿼리**: 누락·형식·제약 위반 → 400 `VALIDATION_FAILED`(`field` = HTTP 파라미터 이름, UUID 형식 오류는 `INVALID_FORMAT`).
- **본문**: 해석할 수 없음(깨진 JSON·빈 본문·뒤에 붙은 토큰·최상위 타입 불일치) → 400 `MALFORMED_REQUEST`. **계약에 없는 속성 → 400 `VALIDATION_FAILED`(`UNKNOWN_FIELD`)** — Boot 기본(`FAIL_ON_UNKNOWN_PROPERTIES=false`)과 달라 `spring.jackson.deserialization.fail-on-unknown-properties: true` 로 켰다. 타입·형식 불일치 → `INVALID_FORMAT`(enum 대상이면 `INVALID_VALUE`), 본문 UUID 도 8-4-4-4-12 만(`StrictUuidDeserializer` — Jackson 기본 역직렬화가 받아 주는 24자 Base64 를 거부). 제약 위반은 아래 표. 거부된 값은 `message` 에 넣지 않는다.
- **필수 요청 필드는 wrapper + `@NotNull`**(D-049) — primitive 는 Jackson 3 의 `FAIL_ON_NULL_FOR_PRIMITIVES`(기본 켜짐) 때문에 null·누락이 타입 불일치와 같은 예외로 와서 `REQUIRED` 가 아니라 `INVALID_FORMAT` 이 된다.
- 깨진 multipart 는 지금 500 이다 → Phase 6(첨부)에서 400 `MALFORMED_REQUEST` 로 바꾼다(D-049).

Bean Validation 제약 → 계약 `FieldErrorCode` 매핑(제약 이름을 그대로 내보내지 않는다):

| 입력 | `FieldErrorCode` |
|---|---|
| `NotNull`·`NotBlank`·`NotEmpty`, 필수 파라미터·파트 누락, JSON null 금지 | `REQUIRED` |
| `Size`·`Length`·`CodePointLength` — 위반 값이 `min` 보다 작음 / 그 밖(`max` 초과) | `TOO_SHORT` / `TOO_LONG` |
| `Min`·`Max`·`DecimalMin`·`DecimalMax`·`Positive`·`PositiveOrZero`·`Negative`·`NegativeOrZero`·`Digits`(NUMBER 유효 15자리·소수 9자리 — D-021b)·`Range`·`Past`·`PastOrPresent`·`Future`·`FutureOrPresent` | `OUT_OF_RANGE` |
| `Pattern`·`Email`·`URL`·`UUID`, 타입 변환 실패(enum 제외) | `INVALID_FORMAT` |
| enum 변환 실패, 다형 타입 ID 오류, 그 밖의 제약(`AssertTrue`·사용자 정의 제약 등) | `INVALID_VALUE` |
| `UniqueElements`(목록 안 중복) | `DUPLICATE` |
| 계약에 없는 JSON 속성 | `UNKNOWN_FIELD` |

### 11.4 동시 수정 경쟁과 DB 오류

- 정상 경로: `version` 조건 UPDATE 가 0행 → 재조회 → 409 `VERSION_CONFLICT` + `currentVersion`(실제 최신값 — READ COMMITTED 가 전제, §7.2).
- 방어 경로(D-042·D-049): MariaDB 오류 1020(`Record has changed since last read`)이 올라오면 `MariaDbSqlExceptionTranslator`(`shared.infrastructure.persistence`)가 `OptimisticLockingFailureException` 으로 바꾸고 전역 처리기가 409 `VERSION_CONFLICT` 로 답한다 — **어느 행인지 모르므로 이 경로의 `currentVersion` 은 null**(경고 로그). DB 메시지는 노출하지 않는다. 교착(1213)은 재시도하지 않고 500(ADR-011 §3.4).
- 제약 위반의 도메인 코드 번역 위치(소유 모듈 어댑터)는 §7.3 L4 **[Proposed]**.

### 11.5 오류가 아닌 상한

- 보드·타임라인의 "활성 Task 2,000"은 **응답 상한**이다(D-011 문구 정정 — D-048 A-04·D-049): 넘으면 정해진 순서로 앞에서부터 채우고 `truncated: true`. 데이터 상한이 아니므로 Task 생성·복원에 `LIMIT_EXCEEDED` 가 없다.
- 개수 상한(페이지 없는 목록 — D-048 A-23·D-049)은 422 `LIMIT_EXCEEDED`, 요청 목록 자체의 길이 상한(참여자 50 등)은 스키마 `maxItems` 라 400 `VALIDATION_FAILED`(`TOO_LONG`).

---

## 12. 품질 속성과 이를 지키는 장치

| 품질 속성 | 위협 | 장치 | 검증 |
|---|---|---|---|
| **데이터 무결성** (우선순위 1) | 다른 프로젝트의 상태·필드·담당자 참조 | 복합 FK(D-019) + 앱 검증(친절한 오류) | 마이그레이션 제약 부정 테스트 |
| | 동시 수정으로 조용한 덮어쓰기 | 낙관적 잠금(D-009) + READ COMMITTED(D-042 — 풀·JDBC URL·cnf, D-049) | 동시 수정 통합 테스트(409, `currentVersion` 이 실제 최신값), `TransactionIsolationTest` |
| | 집합 불변식 경쟁(마지막 OWNER, 소유자 = MANAGER·소유권 이전, 기본 상태·마지막 활성 상태, 순환, 개수 상한, 상태 보관 ↔ 지정) | 부모 행 잠금 L2·L2a, 잠금 순서 L3 | 동시 트랜잭션 테스트(둘 중 하나만 성공, 불변식 위반 행 0 — ADR-011 §8) |
| | 여러 모듈에 걸친 변경의 부분 적용 | 같은 트랜잭션 동기 이벤트(§4) | 결과 기준 통합 테스트, 리스너 예외 롤백 테스트 |
| **보안** (우선순위 2) | IDOR(남의 UUID) | application 계층 권한 서비스, 404 숨김, 본문 참조의 프로젝트 범위 조회 | 다른 워크스페이스 ID 부정 테스트 |
| | CSRF·세션 고정 | CSRF 토큰(로그인·로그아웃 포함, `X-XSRF-TOKEN` 헤더 전용 — D-012a), 로그인 시 세션 ID·CSRF 교체, HttpOnly·SameSite·Secure, CORS 끔 | 토큰 없는 POST 거부, 쿠키 값과 같은 `_csrf` 폼 필드 POST → 403 `CSRF_INVALID`, 로그인 전후 세션 ID 비교 |
| | 무차별 대입·계정 열거 | 레이트 리밋(D-031·D-047 키·한도, `reset:account` 는 가입 여부와 무관하게 제출 이메일로 — D-049), 일관된 401, 재설정 항상 202 | 429·`Retry-After` 테스트, 미가입 이메일의 429 시점이 가입 이메일과 같음 |
| | 악성 파일·XSS | 바이트 판별, nosniff, CSP sandbox, attachment 다운로드(D-025), 댓글 일반 텍스트(D-024) | 위조 확장자·SVG·HTML 업로드 부정 테스트 |
| | 민감정보 노출 | 로그 금지 목록(D-033), problem 에 내부 정보 없음 | 로그 캡처 테스트(토큰·비밀번호 미포함) |
| **아키텍처·계약 일관성** | 계층·모듈 경계 침식 | ArchUnit AR-01~AR-15(`ArchitectureRulesTest`, `@ArchTest` 19개 — P1-T06) | `./gradlew test` 에 포함 — 위반 시 빌드 실패 |
| | API·문서·프런트 드리프트 | 계약 우선, 생성 타입, 백엔드 계약 게이트, `ErrorCode` 소진 검사(D-028) | 계약 테스트, `npm run typecheck` |
| **운영성** | 장애 원인 추적 불가 | traceId(MDC + problem), Actuator health(DB 포함)·info 만 노출(D-033) | 헬스 UP 확인, problem 에 traceId |
| | 스키마 드리프트 | Flyway 단독 소유, 체크섬 검증, 빈 DB 전체 적용 테스트 | 마이그레이션 테스트(D-030) |
| **성능** | 권한 필터 후 거르기·N+1 | SQL 선제 제한(R2), 사용자 정의 필드 값 일괄 조회, 보드·타임라인 **응답 상한** 2,000(`truncated` — D-011·D-048 A-04, 데이터 상한 아님 — 활성 Task 2,000 초과 프로젝트의 성능은 Phase 7 시나리오) | Phase 7 대표 규모 측정 |
| | 커넥션 풀 고갈 | BCrypt·메일·파일 I/O 를 트랜잭션 밖에서(§7.1) | 동시 로그인 부하 시 다른 API 지연 확인 |
| **테스트 용이성** | 시간·ID 비결정성 | Clock·IdGenerator 주입(AR-14), 순수 도메인 | 고정 Clock 테스트 |
| **국제화·접근성** | 하드코딩 문자열, 색 의존 | i18n 키, ko/en 키 일치 테스트, 아이콘+텍스트(D-004) | 키 집합 테스트, E2E 영어 흐름 |

---

## 13. 이 문서가 제안한 것과 그 결과

P0-T03 초안이 Proposed 로 올린 12건의 현재 상태(P0-T08-ADR 시점). "구현 채택"은 Queen 이 배정한 P1-T06 이식으로 빌드가 강제하지만 결정 로그에 D-번호가 없는 것 — Queen 의 결정 로그 등록 대상이다.

| # | 제안 | 위치 | 상태 |
|---|---|---|---|
| P-1 | 모듈 의존 허용 목록(DAG)과 ArchUnit AR-07 | §3.2, ADR-001·002 | **구현 채택** — `ArchitectureRulesTest` AR-07(P1-T06) |
| P-2 | 데이터 접근 규칙 W1·R1·R2, 응답 조합 규칙, 엔드포인트 배정(댓글 첨부 → collaboration) | §3.3, §3.4 | 일부 확정 — 값 테이블 쓰기 경로(D-046), 댓글 첨부 배치는 AR-07 이 강제(구현 채택). W1 일반 규칙·R1·R2 의 형태는 **Proposed** |
| P-3 | 순환 해결 규칙 E1~E8과 이벤트 카탈로그 | §4, ADR-002 | **구현 채택** — AR-07(E1·E2)·AR-11(E3·E7)·AR-15(E8)가 빌드에서 강제. 이벤트·리스너 코드는 Phase 2 부터 |
| P-4 | 격리 수준 READ COMMITTED + 오류 1020 번역 안전망 | §7.2, ADR-003·011 | **Accepted** — D-042·D-049, 구현됨(P1-T06) |
| P-5 | 부모 행 잠금(L2)·잠금 순서(L3)·시스템 변경 시 version 증가(L1) | §7.3, ADR-011 | **Accepted** — D-042(L2·L3), 계약·D-044·D-046(L1). L2a(상태 보관 ↔ 지정)는 D-048 A-07. 개수 상한별로 잠그는 행의 세부는 **Proposed**(ADR-011 §3.4) |
| P-6 | 제약 위반 번역 위치(소유 모듈 어댑터), `ErrorCode → HttpStatus` 완전 switch | §7.3, §11 | 번역 위치는 **Proposed**. 완전 switch 는 **대체됨** — `ErrorCode` 가 HTTP 상태를 필드로 갖고 `ContractDriftTest` 가 계약과 대조(P1-T06) |
| P-7 | 현재 사용자는 presentation 이 해석해 `actorId` 로 전달(application 포트 없음) | §6, ADR-002 | **Proposed** — application 코드가 생기는 Phase 2 에 확정. 세션 principal = 사용자 ID 는 D-044 |
| P-8 | BCrypt·메일·파일 I/O 를 트랜잭션 밖으로 | §7.1 | BCrypt·메일 **Accepted**(D-044), 파일 I/O 세부는 **Proposed**(ADR-008 §3.3) |
| P-9 | 배치 규칙: 헤더 소유권, SPA 폴백 제외 경로, actuator 비노출 | §2.3, ADR-005 | **Proposed**(Phase 8 배포 설계) |
| P-10 | 역할 VIEWER 강등 시 담당 해제 | §4.3, ADR-010 | **Accepted** — D-044 |
| P-11 | 시간 바인딩 헬퍼(`Instant ↔ LocalDateTime(UTC)`) | §9, ADR-003 | **Accepted** — D-038 D-007a, 구현 `JdbcValues.utc()` |
| P-12 | **상향 조회 SPI**(E8) 4종 — 계약이 요구하는 상향 필드(`personalWorkspaceId`·`Project.taskCounts`·`WorkflowStatus.taskCount`·`TaskSummary.milestone`/`Timeline.milestones`)를 순환 없이 채운다 — 와 ArchUnit AR-15 | §3.3, §4.2, ADR-002 | **구현 채택** — AR-15a·b 이식(P1-T06). SPI 구현은 Phase 2~5 |

결정 로그에 들어가 이 문서가 따르는 것: D-012a(CSRF 헤더 전용), D-038(D-029a `shared` 예외·D-007a `Instant` 바인딩), D-041(스키마 실측 — `nopad_bin`·복합 키 순서·구성원 제거 절차), D-042(READ COMMITTED·부모 행 잠금), D-043(i18n), D-044(권한·이력 세부), D-046(보관된 Task 의 상태·알림 제외·값 테이블 소유), D-047(보안 필터 체인 위치·`ArchitectureRulesTest`·레이트 리밋), D-048(오류 코드 경계·`cause`·상태 보관 경쟁·개수 상한·응답 상한), D-049(`CUSTOM_FIELD_ARCHIVED` 409·검사 순서·백엔드 규약), D-050(사용자 정의 필드 오류 경로·첨부 파일명 Cf 제거·형식 이중 검사·추가 상한 계수 기준), D-051(활동 `type`↔`field` 양방향·감사 이벤트 목록·댓글 삭제는 감사 이벤트). 계약을 따라 이 문서를 맞춘 것: 오류 코드 이름·HTTP 상태(계약 README §16), 상태 보관 시 보관된 Task 는 이동하지 않고 복원 때 기본 상태로(초안의 "보관된 Task 도 이동" 제안은 철회), 생성 201 은 본문만(`Location` 없음), 활동 이력 값은 표시용 스냅샷.

---

## 14. 구현 시 확인할 항목 (개요 수준)

각 ADR 의 §8 에 세부 항목이 있다. 여기는 여러 ADR 에 걸친 것만.

- [x] ArchUnit 테스트 `apps/api/src/test/java/com/taskflow/architecture/ArchitectureRulesTest.java` 에 AR-01~AR-15(`@ArchTest` 19개)가 있다 — P1-T06 이식, 소스로 확인.
- [ ] 그 19개가 `./gradlew test` 에서 실행·통과하고(Gradle 보고서로 실행 수 확인), 규칙마다 위반 클래스를 일부러 넣어 빨간불을 본 뒤 원복했다(D-030 — P1-T06 완료 조건, 기록은 `current-status.md`).
- [x] AR-07 의 허용 목록이 §3.2 표와 글자 그대로 같다 — P0-T08-ADR 검증 스크립트(간선 42개 일치) → 위키 카드 W3 에서 46개로 다시 대조.
- [ ] 이벤트 카탈로그(§4.3)의 각 행에 대해 결과 기준 통합 테스트가 있다(가입 연쇄, 구성원 제거 정리 — 보관된 Task 포함, 역할 강등 해제, 상태 보관 이동, 알림 생성).
- [ ] 이벤트 동기성 테스트: 테스트 리스너가 발행자와 같은 스레드·같은 트랜잭션에서 실행되고, 리스너 예외가 원 트랜잭션을 롤백한다. `applicationEventMulticaster` 빈을 재정의하지 않았다.
- [ ] `SELECT @@transaction_isolation` 이 애플리케이션 연결에서 `READ-COMMITTED` 이고 서버 기본이 REPEATABLE READ 여도 새 연결이 READ COMMITTED 다 — 테스트 있음(`TransactionIsolationTest`, D-042·D-049). 동시 수정 테스트에서 409 의 `currentVersion` 이 실제 최신값이다(Phase 2~).
- [ ] TraceIdFilter 가 Security 보다 앞이라 401·CSRF 403 problem 에도 traceId 가 있다 — 구현됨(order `HIGHEST_PRECEDENCE + 10`), 테스트 있음(`SecurityChainTest`·`ProblemResponseTest`).
- [ ] 다른 워크스페이스·프로젝트 ID 부정 테스트가 모든 모듈의 읽기·쓰기 엔드포인트에 있다(404).
- [ ] 조회 SPI 4종(§3.3)이 구현되고 AR-15 가 통과한다. identity·project·workflow·task 의 코드가 상위 모듈을 import 하지 않고, SQL 이 상위 모듈 테이블을 조인하지 않는다.
- [ ] 백엔드 오류 enum·ADR·프런트 메시지 매핑의 코드 이름과 HTTP 상태가 계약 `ErrorCode`·`FieldErrorCode` 와 같다(D-028 테스트 `ContractDriftTest`). ADR·이 문서의 코드 이름·상태는 P0-T08-ADR 스크립트로 계약 enum·표와 대조했다(옛 이름 0).
- [ ] CSRF 부정 테스트: 쿠키와 같은 값을 `_csrf` 폼 필드(urlencoded·multipart)로 보낸 POST → 403 `CSRF_INVALID`(D-012a) — 테스트 있음(`SecurityChainTest`).
- [ ] 동시성 테스트: 소유권 이전 경쟁(→ 하나는 422 `PROJECT_OWNER_NOT_MANAGER`), 상태 보관 ↔ 지정 경쟁(D-048 A-07, Phase 4 — 보관된 상태를 가리키는 보관되지 않은 Task 0), 개수 상한 경쟁(ADR-011 §8).

## 15. 미해결 문제

| 문제 | 필요한 결정 / 담당 |
|---|---|
| "구현 채택" 항목(모듈 허용 목록 AR-07, 이벤트 규칙 E1~E8 의 빌드 강제 AR-11, 상향 조회 SPI AR-15 — §13 P-1·P-3·P-12)에 결정 로그 D-번호가 없다 | Queen — 결정 로그 등록(P1-T06 이식으로 이미 빌드가 강제) |
| 결정 로그 D-048 A-07·테스트 전략 TS-04 의 "`FOR SHARE`" 표기 — MariaDB 12.3 에서 문법 오류(1064, P0-T08-ADR 재확인). 뜻은 공유 잠금이고 SQL 은 `LOCK IN SHARE MODE`(§7.2·ADR-011 §3.4) | Queen(결정 로그 문구), qa-engineer(테스트 전략 문구) — 의미 변경 없음 |
| 개수 상한별로 잠그는 부모 행(ADR-011 §3.4 세부 표 — 사용자당 워크스페이스는 `users` 행 등)과 확장된 잠금 순서(workspaces → users → projects → 설정 행 → tasks → task_comments) | Queen 확인 — Phase 2~6 동시성 테스트로 고정 |
| 사용자 정의 필드 보관 ↔ 그 필드에 값 쓰기에도 상태 보관(A-07)과 같은 경쟁이 있다 — 결과는 "보관된 필드에 숨겨진 값 1건"(값 보존·숨김 규칙 안이라 무결성 위반은 아님) | Queen — 같은 공유 잠금 방식으로 막을지(지금은 잠그지 않음) |
| 세션 쿠키 심기(같은 사이트에서 `TASKFLOW_SESSION` 을 심어 계정 혼동) 방어 | Phase 8 보안 강화(D-012a) — ADR-005 §6 |
| 워크스페이스 구성원 제거가 매우 큰 워크스페이스에서 한 트랜잭션으로 감당되는지 | Phase 7 대표 규모 측정 후 판단 |
| multipart 의 크기 초과(413)가 컨테이너 해석 단계에서 나 경로 형식 오류(404)보다 먼저일 수 있다 — 계약 README §2.2 의 "경로 → 쿼리 → 본문"과 첨부 업로드에서만 어긋날 가능성 | Phase 6 테스트로 실제 순서 고정 후 계약 담당에 알림(ADR-008 §3.3) |
| **[구현]** 위키 마이그레이션 V10(`V10__create_wiki_tables.sql`)은 카드 W3 에서 들어갔고 W4~W14 의 모든 테스트가 그 위에서 돈다(2026-12-05 W14 확인). 커밋된 V10 은 고칠 수 없고, 모든 DB(main·내부망 배포)에 WBS 의 V11 보다 먼저 적용돼야 한다(Flyway 는 기본 설정에서 이미 적용된 것보다 낮은 대기 번호를 거부) | Queen — 합치는 순서 또는 커밋 전 번호 변경(D-123, ADR-013 §3.2). 카드 W3 는 순서 확인 전에 V10 을 커밋하지 않는다 |

해소된 것(P0-T03 판의 미해결): i18n 결정 로그 공백 → D-043, 팀 삭제·보관 → MVP 에서 하지 않음(D-044, P2), VIEWER 의 자기 댓글 첨부 → 허용(D-044), 상향 조회 SPI → AR-15 이식으로 구현 채택(P1-T06).
