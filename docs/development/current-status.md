# TaskFlow 현재 상태 (Current Status)

> 다음 Claude Code 세션이 이어서 작업할 수 있도록 Queen 이 갱신한다. 마지막 갱신: 2026-12-08 — **WBS(Phase 9 둘째 기능, D-128~D-134) 카드 WBS-01~WBS-14 구현 완료**(main `d38fe89`~`cbf9706` 에 커밋) · **후속 카드 WBS-15**(worktree `T-20261208-162758-33a6` 미커밋 — D-134 사용자 결정 기록(S-01·S-02 그대로), 개발 전용 `npm audit fix`, WBS-14·WBS-13·WBS-02 리뷰 후속, 아래 "WBS 카드" 절). ⏸ **배포 보류(사용자)**: V11 을 담은 main 은 서버 DB 덤프 전에 내부망 :8083 에 올리지 않는다 — WBS-14 게이트가 끝나도 사용자의 진행 결정과 덤프가 먼저다. 그 전 갱신 2026-12-06 — **위키(Phase 9, D-123~D-127) 카드 W1~W14 구현 완료**(카드마다 미커밋 worktree — 아래 "위키 카드" 절, W14 가 마지막: E2E-15·보안 검토·문서 마무리 — 뒤에 main `263fb78`). 그 전 갱신 2026-11-16 — **Phase 0·1·2·3·4·5·6·7 게이트 통과**(Phase 7 통합 대시보드 — D-081~D-090, 계약 89/89). **Phase 8 카드화 완료**(`implementation-plan.md` §5G — D-091, 결정 대기 D-092~D-094). **Phase 8 1차 완료**(2026-11-08 — P8-T07·P8-T11·P8-T14, main `906db1a`, D-095 — Queen 재검증 백엔드 2149·FE 868·E2E 30/30). **Phase 8 2차 완료**(2026-11-08 — P8-FIX-B1·P8-T10·P8-T04, main `570d34e`, D-096 — Queen 재검증 백엔드 2170·FE 876·E2E 30/30·가드 3). 새 결정 대기 **D-097**(prod `sslMode` 허용 값). **Phase 8 3차 완료**(2026-11-08 — P8-T05·P8-T08·P8-T20 1단계 + 차수 중 HIGH 수정 **P8-FIX-B3**, main `f5f4865`, D-098 — Queen 재검증 백엔드 2199·FE 876·E2E 30/30·가드 3). **Phase 8 4차 완료**(2026-11-08 — P8-T25·P8-T09 1단계·P8-T06, main `1302297`, D-099 — Queen 재검증 백엔드 2217·FE 876·E2E 30/30·perfTest 21·가드 2). 새 결정 대기 **D-100**(운영 쿠키 `__Host-` 접두사). **Phase 8 5차 완료**(2026-11-09 — P8-T15·P8-T23, main `832bd2a`, D-101 — Queen 재검증 백엔드 2217·FE 876·E2E 30/30·**풀스택 E2E 30/30**(§3.4.1 명령 그대로)·가드 2). **Phase 8 6차 완료**(2026-11-10 — P8-T21·P8-FIX-B2·P8-T17, main `8c48a31`, D-102 — Queen 재검증 백엔드 2234·FE 876·E2E 30/30·가드 2·풀스택 확인). **Phase 8 7차 완료**(2026-11-10 — P8-T13 1단계·P8-FIX-B4·P8-FIX-B5, main `b87b1a2`, D-103 — Queen 재검증 백엔드 2252·FE 876·**E2E 47/47**(ko 23 + en 24)·가드 2·P-21 54/54·P-12 재집계·풀스택 확인). **Phase 8 8차 완료**(2026-11-13 — P8-T12·P8-T16 1단계·P8-FIX-B6, main `a8752dd`, D-104 — Queen 재검증 백엔드 2256·FE 876·**E2E 109 기대대로**(ko 54 + en 55 — 통과 101 + 알려진 결함의 기대 실패 8)·가드 4·P-21 54/54). 화면 점검 결함 6건(P0 NFR 3 포함) 열림 → P8-FIX-F1·F2. **Phase 8 9차 완료**(2026-11-14 — P8-FIX-B7·P8-FIX-F1·P8-T22, main `535a814`, D-105 — Queen 재검증 백엔드 2291·FE 889·**E2E 109 기대대로**(통과 103 + 기대 실패 6)·풀스택 기동·가드 3·P-21 54/54). 결함 3건 해결(DEF-20261110-01·DEF-20261113-03·05), 남은 3건 + 새 DEF-20261114-01 → P8-FIX-F2. **Phase 8 10차 완료**(2026-11-16 — P8-FIX-F2·P8-FIX-B8·P8-T01, main `31f9d53`, D-106 — Queen 재검증 백엔드 2329·FE 897·**E2E 113 모두 통과**(기대 실패 0)·가드 4·P-21 54/54·F6 재측정·풀스택). 화면 점검 결함 모두 해결. 다음은 **11차 제안(P8-FIX-F3 ∥ P8-FIX-B9 ∥ P8-T18) — 사용자 승인 대기**.
>
> Phase 8 부터 Queen 은 **JARVIS Dev Factory**(`/Volumes/myDisk/workspace/ai/claude/JARVIS-Dev-Factory`, 등록 id `taskflow`)의 Queen 세션이다 — 작업자 worktree 는 `JARVIS-Dev-Factory/runtime/worktrees/taskflow/<T>`, 진행 메모는 `JARVIS-Dev-Factory/runtime/reports/<T>/progress.md`(D-091).

## 재개 지침 (먼저 읽기)
1. `CLAUDE.md` → `docs/development/decision-log.md`(D-001~D-134) → `docs/development/implementation-plan.md` → 이 문서 순서로 읽는다.
2. 원본 요구사항: vault `99_Projects/TaskFlow/TaskFlow - project-prompt.md` (읽기 전용, 저장소로 복사하지 않음).
3. 다음 단계 계획은 `.claude/skills/taskflow-plan/SKILL.md`, 구현은 `taskflow-implement`, 검증은 `taskflow-test`, 보안은 `taskflow-security-review`.
4. 개발 환경: `docker compose up -d --wait`(MariaDB·Mailpit) → `cd apps/api && ./gradlew bootRun`(8090) → `cd apps/web && npm run dev`(5173). ⚠ main 에는 V11(WBS — 되돌릴 수 없음)이 있다: `bootRun` 은 개발 DB `taskflow` 에 V11 을 적용한다 — WBS-14 게이트 전에는 하지 않고(D-128 배포 창, 구현 계획 §5I.1) 손으로 보는 확인은 `./gradlew bootTestRun`(Testcontainers). 서버(:8083)는 사용자의 진행 결정과 DB 덤프가 먼저다.
5. ⚠ 오류 코드·권한·상한의 정본은 `contracts/openapi.yaml`(+`docs/api/README.md` §16·§17). 결정을 내릴 때 정본 파일을 **직접** 확인한다(D-047 교훈).

## 현재 단계
- **Phase 0 (환경 점검·실행 계획)** — ✅ 통과 (2026-10-25)
- **Phase 1 (기반 구성)** — ✅ 통과 (2026-10-25, 게이트 8개 실측 — 환경 변수 템플릿은 D-056 으로 `deploy/env/taskflow.env.example`)
- **Phase 2 (인증·워크스페이스)** — ✅ 통과 (2026-10-25)
  - P2-T01 백엔드: 16 오퍼레이션 `implemented`(계약 게이트 ③ 응답 스키마 검증·P-20 오류 코드 검사 도입). ⚠ `register` 는 PERSONAL 워크스페이스까지 — **기본 프로젝트·상태 4종은 Phase 3 에서 완성**(D-053)
  - P2-T02 프런트: 인증·재설정·설정·워크스페이스 화면, CSRF 부트스트랩·1회 재시도, 401·returnTo, 오류 코드 소진 매핑
  - P2-T03 E2E-01·03 + 실제 스택 E2E 체계 + CI e2e 잡(GitHub 미실행), 상한 대조 테스트
  - P2-T04 보안 검토: CRITICAL/HIGH 0, LOW 3(S-01 수정, S-02·S-03 수용) — `docs/development/security-review.md`
  - P2-T05 수정 라운드(Queen): 명도 대비 테마 수정(D-054), S-01 수정, 구성원 추가 거부 감사(D-053) — 각각 가드 깨뜨려 보기 확인
- **Phase 3 (프로젝트·Task)** — ✅ 통과 (2026-10-31, 아래 "Phase 3 게이트" 표 — 카드: `implementation-plan.md` §5B)
  - ✅ **P3-T01 백엔드**(미커밋): project 11·team 6·`listWorkflowStatuses`·`removeWorkspaceMember` = 19 오퍼레이션 `implemented`(계약 누적 35/88), **가입 연쇄 완성**(PERSONAL 워크스페이스 → 기본 프로젝트 "내 할 일"/"My Tasks" → 기본 상태 4종, 한 트랜잭션). Queen 재실행 `./gradlew clean build` **473 테스트 통과**(2026-10-26). ⚠ 가드를 깨뜨려 본 뒤 최종 검증은 반드시 `clean`(같은 길이 패치 원복 시 mtime 이 같아 Gradle 이 옛 클래스를 씀)
  - ✅ **P3-T03 프런트**(미커밋): 프로젝트 목록(`/workspaces/:id/projects`)·생성·상세 탭(개요/구성원/설정 — 소유권 이전·보관/복원·팀 일괄 추가·VIEWER 강등 확인), Task 상세(`/tasks/:taskId`, 변경 필드만 `version` 과 PATCH·409 `ConflictDialog`·참여자 PUT·하위 업무·보관/복원), 워크스페이스 구성원 제거·탈퇴·팀 섹션, 개인 "내 할 일" 빠른 추가. 작업자 보고: lint 0·typecheck 0·**test 318**·build 성공(**Queen 미재실행**, 실제 백엔드 미연동 — task API 는 P3-T02).
    - E2E 작업자(P3-T04) 메모: 접근 이름 목록은 작업자 보고 기준(예: "새 프로젝트", "새 업무", "내 할 일"→"할 일 추가", 탭 "개요/구성원/설정"). E2E-04 의 세 단계(비구성원 D 추가·소유자 강등·비MANAGER 에게 이전)는 UI 가 선택지를 주지 않으므로 API 헬퍼로 보내거나 "UI 가 제공하지 않음"을 단언.
    - 계약 공백(제안): 개인 기본 프로젝트 표지가 없어 "개인 워크스페이스의 가장 오래된 활성 프로젝트"로 판정 중 → `CurrentUser.defaultProjectId` 또는 `Project.isDefault` 추가 검토. 부모 Task 선택기 없음(최상위 필터·검색이 Phase 5). 화면 전환 시 h1 초점(NFR-083) 미구현.
  - ✅ **P3-T02 백엔드 task**(미커밋): task 7 오퍼레이션 `implemented`(계약 누적 **42/88**) — 생성·조회·수정·보관/복원(하위 연쇄)·참여자 교체·목록(필터·정렬 전부, D-057), 구성원 제거/VIEWER 강등 구독(배정 해제·참여 삭제, 보관 Task 포함), `taskCounts` 실제 집계, 같은 값 PATCH 는 version 유지(워크스페이스 이름 수정도 맞춤). Queen 재실행 `./gradlew clean build` **549 테스트 통과**(2026-10-31, +76). 가드 깨뜨려 보기 6건 모두 빨강 확인(작업자). 결정은 D-057.
  - P3-T01 이 내놓은 공개 API(정확한 시그니처는 코드가 정본 — Phase 4 이후 작업자 참고):
    - `project.application.ProjectAccessService`: `requireRead`(404) · `requireRole(user, project, ProjectRole)`(404/403) · `requireWritable(…)`(MANDATORY: 404→403→프로젝트 행 공유 잠금→재판정→409 `PROJECT_ARCHIVED`; 같은 트랜잭션에서 배타 잠금이 필요하면 **먼저** `lockForUpdate`) · `accessibleProjectIds` · `explicitRole` · `isAssignable`(명시 MANAGER/MEMBER) · `explicitMemberIds`(참여 자격). `ProjectAccess`·`ProjectRole`(`canBeAssignee()`)
    - 이벤트(동기·같은 트랜잭션): `ProjectMemberRemoving(projectId, userId, actorId)` — 멤버십 삭제 **직전**, 보관 프로젝트 포함 → task 가 배정 해제·참여 삭제(보관 Task 포함, `cause=MEMBER_REMOVED`); `ProjectMemberRoleChanged(projectId, userId, oldRole, newRole, actorId)` — VIEWER 로 바뀌면 task 가 배정 해제(`cause=ROLE_CHANGED`); `ProjectCreated`
    - 조회 SPI(task 가 구현): `project.application.spi.ProjectTaskStatistics#countsByProject(ids, today)`, `workflow.application.spi.StatusUsageLookup#activeTaskCountsByStatus(projectId)`
    - `workflow.application.WorkflowQueryService`: `defaultStatus(projectId)`, `requireActiveStatus(projectId, statusId)`(422 `INVALID_STATUS` — 잠그지 않는 소속 판정 뒤 상태 행 공유 잠금, P5-FIX-B2 · Task 행보다 먼저)
    - (해소됨, P3-T02) 담당·참여 Task 가 있는 구성원 제거의 FK 1451 → task 모듈의 Removing 구독으로 정리. 같은 값 PATCH 의 version 처리도 통일(D-055·D-057)
  - ✅ **P3-T04 E2E**(미커밋, 작업 트리): E2E-02·04·06·12 + `e2e-isolation.spec.ts`, D-058 격리(API 8091·Web 5174·DB `taskflow_e2e` 매 기동 재생성, globalSetup/Teardown 증거). Queen 재실행 **18/18 통과**(명도 대비 수정 뒤), 개발 DB 오염 0.
  - ✅ **P3-T05 보안**(커밋 c655732): CONFIRMED 1(P3-S-01 LOW 부모 맞바꾸기 교착 → 500), PLAUSIBLE 1(P3-S-02 응답 시간 존재 오라클 — Phase 2 S-02 와 같이 수용 예정), 새 부정 테스트 254. `security-review.md` Phase 3 절.
  - ✅ **P3-FIX-W1 프런트 명도 대비**(미커밋): `theme.ts` 토큰(error red.9·primary light 배경 한 단계 밝게·placeholder gray.7·success teal.9) + `tests/app/theme.test.tsx`. Queen 재실행 lint·typecheck 0, **test 331**, build, e2e 18/18.
  - ✅ **P3-FIX-B1 백엔드 교착 수정**(커밋 7e95a23 — worktree 에서 cherry-pick): 부모 변경은 새 부모 사전 판정 → {자기, 새 부모} `lockByIds`(id 순, `FORCE INDEX (PRIMARY)`) → 재판정, 하위 복원은 상태 S → 부모 X. 회귀 `TaskLockOrderIntegrationTest` 5개, 공용 `support/LockWaits`(조회 간격 >100ms — INNODB_TRX 캐시). 작업자 `clean build` **808 통과** — ⚠ **Queen 미재실행**.
  - ▶ **진행(2026-10-31 재개 후)**:
    1. ✅ Queen 재실행: 백엔드 `./gradlew clean build` **808 통과**(78 스위트), 프런트 lint·typecheck 0·**test 333**·build, E2E **18/18 연속 2회**(두 번째 부하 평균 14). 체크포인트 커밋 `2845d53`(E2E·명도 대비·테스트 시간 예산·문서).
    2. ✅ P3-FIX-W2 확인(위 333 에 포함).
    3. ✅ **P3-FIX-B2**(커밋 `4596902` — worktree `0d99409` 에서 cherry-pick): `task/TaskAtomicityIntegrationTest` 6(E-17 실패 주입 — 프로젝트·워크스페이스 구성원 제거 + 보관 Task, VIEWER 강등, 보관·복원 연쇄, updateTask 이력, 카나리 비노출 — NFR-024), `ListSqlStatementCountIntegrationTest` 6(E-19 — 목록 6종 20행·100행 SQL 수 동일, N+1 없음 — NFR-124), `support/FailureTrigger`·`SqlStatementCounter`(+자체 테스트 3)·`IntegrationTestBoundaries` DataSource 래퍼. 가드 깨뜨려 보기: E-17 6개 빨강(작업자), E-19 행마다 조회 추가 → listProjects·listTasks 빨강(Queen, 원복 sha1 확인). 새 테스트 3회 반복 15/15. **Queen 재실행 main `./gradlew clean build` 823 통과(81 스위트, 실패·건너뜀 0)**. 세션 저장소 문장은 응답 크기에 따라 +1 이라 비교 제외(작업자 실측). 참고 관찰: "오늘" 계산용 `users.findById` 가 `password_hash` 포함 행 전체를 읽음(identity — Phase 8 정리 후보).
    3a. ✅ **D-060**(사용자 정의 필드 오류 위치 정본 = 계약·D-050) + 파생 문서 정정(product-analyst — AC-168·172·175·176, requirements-v1 §4.2·FR-168·SCR-14, testing-strategy TS-05·TS-13·§13.5·Q-18 해소·요약표 24·§4.1 지원 클래스·§13.4 구현 테스트 이름; Queen 검증 = 400 을 `fieldKey` 로 적은 곳 0, 구체 키 경로 3곳은 모두 422 문맥, 표 열 수 유지). Queen 이 README §9·부록 8·implementation-plan P4-T03 카드도 정정, D-060 보완(UUID 아닌 `fieldId` → 배열 경로 + `INVALID_FORMAT`, 폼에 없는 `fieldKey` 경로 → 묶음 전체 오류 + 정의 재조회)을 P4-T02·P4-T03 에 전달. ⏳ 미룸: 계약 `CustomFieldValueInput`·`FieldError.field` 설명 문구, `FieldViolation` 주석(P4-T01·T02 통합 뒤).
    4. ✅ 문서: D-059, D-058 보강, ADR-011 §3.4 "Task 행끼리의 잠금" + §8 항목(감사 이벤트 20개 정정), `security-review.md` P3-9 조치 결과(최종 823), README(Phase 3 상태·테스트 823/333·E2E 18·전용 포트/DB, "개발 DB 에 e2e 계정이 남는다" 삭제)·CLAUDE.md §3 테스트 수.
    5. ✅ P3-T06 게이트 판정 = **통과**(아래 표) → 게이트 커밋 → B2 worktree 정리 → Phase 4 백엔드(P4-T01 ∥ P4-T02).
    6. 🔧 **P4-T03 프런트**(frontend-engineer — Phase 3 게이트와 무관해 겹쳐 시작, 백엔드 없이 FakeApi): 워크플로·사용자 정의 필드 설정 화면, Task 폼 유형별 입력. 첫 작업자는 설계만 하고 EPERM 으로 중단(파일 0) → 2026-10-31 19:2x 격리 worktree 에서 재배정(설계 승계 + D-060). 끝나면 worktree 로컬 커밋을 cherry-pick.
    - (재개 기록) 11:35 KST 부터 `/Volumes/myDisk` EPERM(Warp 의 이동식 볼륨 권한 상실 — 메모리 `warp-removable-volume-tcc`) → 세션 두 번 끊김. 이 절이 그 사이 상태를 대신한다.
- **Phase 4 (워크플로·사용자 정의 필드)** — ✅ 통과 (2026-11-01, 아래 "Phase 4 게이트" 표 — 카드: `implementation-plan.md` §5C). 진행 기록은 아래 "Phase 4 진행 기록" 절(P4-T01 ~ P4-T06·P4-FIX-B1)
- **Phase 5 (업무 뷰 — 리스트·칸반·간트·의존성·마일스톤)** — ✅ 통과 (2026-11-01, 아래 "Phase 5 게이트" 표 — 카드: `implementation-plan.md` §5D, 결정 D-064~D-072). 진행 기록은 아래 "Phase 5 진행 기록" 절
- **Phase 6 (협업 — 댓글·첨부(P0), 활동 이력·알림(P1))** — ✅ 통과 (2026-11-06, 아래 "Phase 6 게이트" 표 — 카드: `implementation-plan.md` §5E, 결정 D-073~D-080). 진행 기록은 아래 "Phase 6 진행 기록" 절
- **Phase 7 (대시보드)** — ✅ 통과 (2026-11-07, 아래 "Phase 7 게이트" 표 — 카드: `implementation-plan.md` §5F, 결정 D-081~D-090). 진행 기록은 아래 "Phase 7 진행 기록" 절
- **Phase 8 (안정화·배포 준비)** — ✅ 통과 (2026-11-21, 아래 "Phase 8 게이트" 표 — D-116). 카드화(2026-11-07 — `implementation-plan.md` §5G, D-091: 결정 카드 P8-D01~D03 · 실행 카드 P8-T01~T25 · 수정 카드 P8-FIX-B1·B2·B3). ✅ 1차(P8-T07·T11·T14 — 2026-11-08, D-095). ✅ 2차(P8-FIX-B1·T10·T04 — 2026-11-08, D-096). ✅ 3차(P8-T05·T08·T20 1단계 + FIX-B3 — 2026-11-08, D-098). ✅ 4차(P8-T25·T09 1단계·T06 — 2026-11-08, D-099). ✅ 5차(P8-T15·T23 — 2026-11-09, D-101). ✅ 6차(P8-T21·FIX-B2·T17 — 2026-11-10, D-102). ✅ 7차(P8-T13 1단계·FIX-B4·FIX-B5 — 2026-11-10, D-103). ✅ 8차(P8-T12·T16 1단계·FIX-B6 — 2026-11-13, D-104). ✅ 9차(P8-FIX-B7·FIX-F1·T22 — 2026-11-14, D-105). ✅ 10차(P8-FIX-F2·FIX-B8·T01 — 2026-11-16, D-106). ✅ 11차(P8-FIX-F3·FIX-B9·T18 — 2026-11-17, D-107). ✅ 12차(P8-FIX-F4 — 2026-11-17, D-108). ✅ 13차(P8-FIX-F5 — 2026-11-18, D-109). ✅ 14차(P8-FIX-F6 — 2026-11-18, D-110). ✅ 15차(P8-T26·P8-FIX-F7 — 2026-11-18, D-111). ✅ 16차(P8-T02·P8-FIX-B2 ⑤·P8-FIX-B10 — 2026-11-18~19, D-112). ✅ 17차(P8-T20 2단계·P8-T09 2단계·P8-FIX-B11 — 2026-11-19~20, D-113). ✅ 18차(P8-FIX-B12·P8-FIX-B13·P8-T16 2단계·P8-T19 — 2026-11-20~21, D-114). ✅ 19차(P8-T18 최종본·P8-FIX-B14 — 2026-11-21, D-115). ✅ 20차(P8-T24 — **Phase 8 게이트 통과**, 2026-11-21, D-116)(아래 "다음 작업"·"Phase 8 진행 기록")
- **Phase 9 (v1.0 뒤 기능 — 계약 `x-taskflow-phase: 9`)** — 위키(D-123~D-127, 카드 W1~W14) ✅ 구현 완료 2026-12-06(main `263fb78`) · WBS(D-128~D-134, 카드 WBS-01~WBS-14) ✅ 구현 완료 2026-12-08 — main `d38fe89`~`cbf9706`, 후속 카드 WBS-15 미커밋(이 카드의 팩토리 게이트가 판정 — 아래 "WBS 카드" 절). ⏸ 배포 보류(사용자 — V11, 서버 DB 덤프 먼저)

### Phase 8 게이트 (P8-T24 — 원본 §11 Phase 8 + 릴리스 체크리스트 최종본) — ✅ 통과 (Queen, 2026-11-21)
| 기준 | 결과 (Queen 재실행 — 코드 main `060b805`, 21:16~22:47 KST, 다른 TaskFlow 작업자 없음 — 근거는 `release-checklist.md` 결과 칸·D-116) |
|---|---|
| 빌드 | 백엔드 `./gradlew clean build` exit 0(168 s) · 프런트 `npm run build` exit 0 · compose 풀스택 `up -d --wait --build`(api·web 이미지 — CI image 잡과 같은 Dockerfile) exit 0 |
| 필수 테스트 | 백엔드 **2431 통과**(263 스위트, 실패·오류·건너뜀 0 — ArchUnit·계약 드리프트·빈 MariaDB 마이그레이션 포함) · P-21 **54/54** · 프런트 lint 0 · typecheck 0 · **test 957**(74 파일) · `npm run e2e` **연속 2회 133/133**(ko 66 + en 67, 기대 밖·flaky·건너뜀 0, 재시도 0, teardown "192 accounts in taskflow_e2e, 0 in taskflow", 개발 컨테이너 기준선 그대로) · **preview 133/133** · 추적성 P-12 TS 15/15·E2E 14/14·§5.1·§5.3 AC 태그 없음 0 · §13.9.1 빈칸 해결 14·부분 1·한계 2. **미실행**: Firefox·WebKit 스모크(G10 — 내려받기 승인 없음, L14) |
| 중요 보안 결함 | 미해결 CRITICAL 0 · HIGH 0(security-review P8-21 결론 + P8-22 — P8-S-07 ✅ P8-FIX-B12, 그 뒤 새 결함 없음) · 보안 테스트 가드 기록 빠짐 0(새 13 클래스 — 빈 기록 2 는 Queen 가드로 채움: CORP 2/2·폼 상한 4/4 빨강, D-116) · OSV 런타임 차단 0(좌표 87/87) · `npm audit --omit=dev` 0 · 남은 위험은 체크리스트 (d) 표 |
| 새 DB 설치·마이그레이션 | 빈 풀스택 볼륨으로 첫 기동 — Flyway "Successfully applied 9 migrations … now at version v9", `flyway_schema_history` 9/9 성공, 기본 테이블 35, `require_secure_transport` 1 · 같은 볼륨으로 다시 기동 "No migration necessary" · Testcontainers 빈 DB(G1)·E2E DB 재생성(G8) · **풀스택 E2E 133/133**(실행 ID `queent24a` — 개발 DB 다이제스트 그대로, 실행 계정 개발 0·0 / 풀스택 191), 정리 뒤 풀스택 컨테이너·네트워크·볼륨 0·새 익명 볼륨 0. **미검증**: 새 마이그레이션이 있는 업그레이드·되돌리기(C6 — V1~V9 뿐, L21) |
| 실행 방법 문서 | `docs/operations/{installation,operations,backup-recovery}.md`(P8-T17 — D-102) · 체크리스트 (f) 31/31 있음 · 이 게이트가 installation §3·§3.1·§3.2 의 명령을 글자 그대로 실행 |
| 미완성 기능·운영 한계 | 체크리스트 (g) L1~L41 — 모든 행에 출처(결정 번호 누락 0), 해결된 행은 ✅·출처 |
| (기록) 성능 | `./gradlew perfTest` **25 통과**(측정 창, load1 3.2 → 2.5) — NFR-122 p95 최대 17.5 ms · NFR-123 54.9 ms(대표 타임라인)/49.3 ms(보드·타임라인 2,000) · 실행 계획 가드 전체 훑기 0·고정 인덱스 23·18 곳 모두 사용 · `npm run e2e:render` 기록 1 |
| (기록) CI | actionlint 1.7.12 0 줄 · 잡 5개의 단계 = 위 행들(로컬) · Redocly 오류 0(경고 `info-license` 1 — L6). **미실행**: GitHub 원격 실행(G15·E4 — 원격 없음, L4) → ✅ 2026-11-22 2차 원격 실행 녹색 · Redocly 경고 0(D-120) |
| 미검증(기록) | Firefox·WebKit · GitHub 원격 CI · 새 마이그레이션 업그레이드 · U-11 브라우저 쪽 디코드 폭탄 · 실제 화면 낭독기 · Linux 호스트·amd64 · 운영 SMTP·HTTPS 앞단 — 모두 체크리스트 (g) 의 행 |

### Phase 7 게이트 (P7-T06 — 원본 §11 Phase 7 + 카드 §5F) — ✅ 통과 (Queen, 2026-11-07)
| 기준 | 결과 (Queen 재실행 — 코드 main `3cffcb9`, 18:31~18:50 KST, 다른 작업자 없음) |
|---|---|
| 권한이 있는 데이터만 집계 (TS-14·M-39·M-40·V-14) | `security.DashboardAccessSecurityTest` 42 — P2(같은 워크스페이스 비구성원)·P3(다른 워크스페이스)·보관 P4·보관 Task 가 overview·내 업무·지연·`listProjects.taskCounts` 어디에도 없음(오라클·카나리·비접근 데이터를 바꿔도 응답 바이트 동일·범위 좁히기/넓히기·`assigneeId` 로 셀 수 없음), M-39·M-40 4행 × 9열, V-14 13종 = 무작위 404, 권한 회수가 다음 요청부터(캐시 없음), 응답 시간 오라클 구별 불가. dashboard 모듈은 SQL 없이 project 범위(`ProjectScopeQueries`) + task 판정식(`TaskDashboardQueries`)만(D-081·D-083). **E2E-11**: 비접근·보관 프로젝트 이름·제목이 문서 어디에도 없음 |
| 완료/취소 구분 | `TaskCounts` 8필드(완료·취소 분리, 진행률 = DONE ÷ (전체 − CANCELLED)·분모 0 이면 null — D-015), 판정식 한 곳(`OVERDUE_CONDITION`·`DUE_SOON_CONDITION` → `COUNT_COLUMNS` — D-087), 화면은 반올림만(`ProgressValue` — D-082, RTL·E2E-11 40 %·44 %·0 %·"—") |
| 집계 정확성 | `dashboard.DashboardAggregationIntegrationTest`(오라클 — 테스트가 직접 계산, 시간대 경계 `today`·`today + dueSoonDays`·그 다음 날, UTC−12·UTC+14), Σ `byStatus` = Σ `byAssignee` = `total`(한 스냅샷 — `REPEATABLE_READ`, `DashboardSnapshotIntegrationTest`), 임박 창 하나(ADR-012 §8 #4 — `DashboardDueSoonWindowIntegrationTest`), 대표 규모 `DashboardOracle`(perfTest — 15 변형 응답 = DB 기대값·첫 페이지 항목·순서), **E2E-11 화면 = API = 시드**, AC-267 링크(지연 수 → 내 담당만 목록 — D-088) |
| 대표 규모 성능 (NFR-121~123) | `./gradlew perfTest` **19 통과**(10분, load 3.4~6.3). 시드 `database/seed/`(Task 2만 — 결정적, 34표 검사합 일치 — D-084). **NFR-122** 대시보드 15 변형 p95 **≤ 13.1 ms**(overview 8.3·내 업무 5.1~13.1·지연 7.5~10.6·프로젝트 대시보드 2,500 9.6 / 400 8.0 / 2,000 11.0), 기존 오퍼레이션 p95 ≤ 18.6 ms. **NFR-123** 2,000 보드 33.1·타임라인 53.0 ms(대표 시드 2,000 31.6·46.5, 2,500 35.1·51.4). 실행 계획 가드: 대시보드 SELECT 에 `tasks` 전체 훑기·모든 테넌트 범위 0, 고정 인덱스 16곳 사용(D-087). 마감 작업 후보 1,241 → 79.5 ms·34문장(P6-S-02 조치 — 40k 3.1 → 1.2 s) |
| 주요 사용자 동선 E2E | `npm run e2e` **연속 2회 30/30**(ko 23 + en 7, unexpected·flaky·skipped 0, 재시도 없음 — 1.6m·1.5m, E2E-05 42.0·39.1 s), **preview 30/30**(55.5 s), teardown "48 accounts in taskflow_e2e, 0 in taskflow"·"6 live rows … 6 files"·마감 알림 실행 0, axe serious/critical 0(112검사). 새 흐름: **E2E-11**(지연 업무 대시보드 — 서버 `today` 기준 시드·자정 가드·내 담당만·SCR-05·SCR-08), **E2E-02 Phase 7 확장**(`today + 3` 할 일이 내 업무·마감 임박에) |
| (카드) 보안 | P7-T05 — CRITICAL/HIGH 0, 권한 우회·노출 0. MEDIUM 1(P7-S-01 쿼리 디코딩 500·로그 위조)·LOW 4 → **P7-S-04 외 전부 수정**(P7-FIX-B1 — 보안 체인 앞 쿼리 해석 필터·`FormContentFilter` 끔·쿼리 스칼라 엄격화, D-086·D-089), `security-review.md` Phase 7 절·P7-9. OSV 0·`npm audit --omit=dev` 0 |
| (카드) N+1 | `DashboardSqlStatementCountIntegrationTest` — 목록 20행/100행 6/6(100행은 프로젝트 12개), 프로젝트 대시보드 6(상태·담당자 수 무관), overview 4 |
| 전체 | 백엔드 `./gradlew clean build` **2138 통과**(210 스위트, 실패·건너뜀 0 — ArchUnit·계약 드리프트·응답 스키마 검증·마이그레이션 포함), 프런트 lint 0 · typecheck 0 · **test 857**(70 파일) · build, 계약 **89/89 implemented**(Phase 7 = 4), 새 마이그레이션 없음(V1~V9 — V10 덮는 인덱스는 보류, D-087) |
| 미검증(기록) | 접근 프로젝트 1만 개 규모의 운영 동시 부하(P7-S-04 — 작업자 기록 my-tasks p95 ~240 ms), 2,000 카드 보드의 실제 브라우저 렌더(F-1 — 응답 뒤 1.28 s, Phase 8), Firefox·WebKit, 실제 화면 낭독기, 운영 로그 형식에서의 줄 위조 |


### Phase 6 게이트 (P6-T07 — 원본 §11 Phase 6 + 카드 §5E) — ✅ 통과 (Queen, 2026-11-06)
| 기준 | 결과 (Queen 재실행 — 코드 main `576f264`) |
|---|---|
| 리소스 권한에 따른 파일 접근 제한 (TS-10) | `Phase6AttachmentAccessSecurityTest` 매트릭스(첨부 6 오퍼레이션 × 행위자 — 비구성원·제거·워크스페이스를 나간 사람·다른 워크스페이스 404 = 무작위 UUID 본문, VIEWER 읽기 허용·Task 업로드 403, 댓글 첨부는 작성자만 — M-26~M-33), `AttachmentAccessIntegrationTest`·`AttachmentPathlessIdorIntegrationTest`, 미리보기 헤더(`inline`·`nosniff`·`sandbox; default-src 'none'`·`private, no-store` — 실제 HTTP), 판정 뒤 삭제와 경쟁한 다운로드 404, **E2E-12** 첨부 주소 직접 열기 404·401(ko·en) |
| 업로드 검증 (U-01~U-19) | 자체 시그니처 판별·형식 이중 검사·파일명 정규화(Cc·Cf·Cs 제거, 255자 확장자 보존)·위장 형식(위조 `image/png` 파트 포함) 415(`AttachmentUploadIntegrationTest`), 20MB 경계·413 problem·깨진 multipart 400·한글 긴 파일명·CSRF/인증이 본문 오류보다 먼저(실제 Tomcat — `AttachmentUploadLimitHttpIntegrationTest`), 공격 입력(`Phase6UploadAttackSecurityTest`·`Phase6UploadHttpSecurityTest`), 지운 첨부의 파일은 커밋 뒤 삭제(P6-S-01 — E2E teardown 살아 있는 행 6 = 파일 6) |
| 댓글 및 파일 연결 무결성 (TS-11) | 복합 FK `(comment_id, task_id)` + 앱 판정, 댓글 삭제 → 첨부 소프트 삭제 + 커밋 뒤 파일 삭제(`CommentAttachmentCascadeIntegrationTest`, MANAGER 경로의 디스크 — `Phase6CommentAccessSecurityTest`), 개수 상한(Task 100 — 댓글 첨부 포함·댓글 10·대댓글 500, 동시 업로드 경쟁 포함, 409 가 422 보다 먼저), 댓글 쓰기 ↔ 첨부 쓰기 경쟁 9종 교착 0 |
| 알림 중복 생성 방지 | dedupe `UNIQUE(recipient_id, dedupe_key)` + `ON DUPLICATE KEY UPDATE id = id`(`INSERT IGNORE` 없음), 같은 사건 두 번·동시 처리 → 1건, 스케줄 재실행 → 0건·마감일 변경 → 1건, 원 변경 롤백 → 알림 없음·리스너 실패 → 원 변경 롤백(`NotificationAssignment/Comment*IntegrationTest`·`DueReminderServiceIntegrationTest`), 미읽음 `COUNT(*)`, `@Scheduled` 위치 ArchUnit **AR-16a·b** |
| 주요 사용자 동선 E2E | `npm run e2e` **연속 2회 29/29**(ko 22 + en 7, unexpected·flaky·skipped 0, 재시도 없음 — 각 1.5m), **preview 29/29**(`npm run e2e:preview` — 50.9s), teardown "45 accounts in taskflow_e2e, 0 in taskflow"·"6 live rows … 6 files"·마감 알림 실행 0, axe serious/critical 0. 새 흐름: **E2E-10**(댓글·답글·수정·마크업 텍스트·PNG 미리보기·한글 PDF 다운로드 바이트 일치·차단 형식 안내·열람자 자기 댓글 첨부·삭제 자리표시·**긴 스레드 "답글 더 보기"** — 미리보기 10 으로 띄우면 빨강), E2E-12 확장, SCR-16 알림 흐름. 누적 회귀 E2E-00~09·12 그대로 녹색 |
| (카드) 보안 | P6-T06 1·2단계 — CRITICAL/HIGH 0, 권한 우회·데이터 노출 0, MEDIUM 3(S-01 디스크·S-03 DB 드라이버·S-04 댓글 목록 응답)·LOW 3(S-02 마감 작업 비용·S-05 DEBUG 거부 값·S-06 서로게이트) → **S-02(Phase 7 성능 시나리오) 외 전부 수정**(P6-FIX-B1·B2·F2 — D-078·D-079·D-080), 새 보안 테스트 8 클래스, `security-review.md` P6-9.9·P6-9.10 |
| (카드) 성능 NFR-123 | `./gradlew perfTest` 8 통과 — 활성 2,000 `getBoard` p95 **32.2 ms**·`getTimeline` p95 **48.2 ms**(Phase 5: 28.3·47.8 — 회귀 없음, 측정 때 load 4.7~5.0 — 60초 대기 뒤), 2만 Task 보드 p95 60.1 ms, 밀집 그래프 타임라인 109 ms |
| (카드) N+1 | 댓글 목록 7문장(20·100행 같음 — 첨부 묶음 조회)·`listCommentReplies` 6문장 고정, 목록·미리보기·대댓글 문장 `FORCE INDEX`(D-080 — 작은 팀·낡은 통계 실측), 알림 목록 |
| 전체 | 백엔드 `./gradlew clean build` **1904 통과**(192 스위트, 실패·건너뜀 0 — ArchUnit 21·계약 드리프트·응답 스키마 검증·마이그레이션 포함), 프런트 lint 0 · typecheck 0 · **test 791**(63 파일) · build, 계약 **85/89 implemented**(Phase 6 = 16 — `listCommentReplies` 는 보안 검토로 추가, D-080), 새 마이그레이션 없음(V1~V9), MariaDB Connector/J **3.5.11**(D-079) |
| 미검증(기록) | 실제 화면 낭독기·Firefox·WebKit, 운영 힙에서의 OOM(댓글 목록 최악 ≈ 20 MB), 쿼리·multipart 텍스트의 서로게이트, 답글 500건 렌더 성능, 실제 SMTP, CI 의 GitHub 실행, 이미지 치수 상한(D-073 — 넣지 않음) |

### Phase 5 게이트 (P5-T08 — 원본 §11 Phase 5 + 카드 §5D) — ✅ 통과 (Queen, 2026-11-01)
| 기준 | 결과 (Queen 재실행 — main `23b1c4f`) |
|---|---|
| 리스트·칸반·간트 간 데이터 일관성 | `task.TaskViewConsistencyIntegrationTest`(같은 시드에서 리스트 전 페이지 = 보드 열 합 = 타임라인, 상태·날짜 동일, 보관 제외, **마일스톤 필터 6종 포함**), `TaskMilestoneWiringIntegrationTest`·`TaskCountsConsistencyIntegrationTest`(`Project`·`Milestone`·`Timeline.milestones` 의 `taskCounts` 일치), 프런트 쿼리 키 규칙(모든 Task 투영이 `taskKeys.all` 아래 — D-064, RTL 가드), **E2E-07**(보드에서 옮긴 상태가 새로고침 뒤·리스트에서도 같음) |
| 순환 의존성 차단 | TS-08 — `DependencyGraphTest` 13·`TaskDependencyIntegrationTest`(자기 참조·2-순환·긴 사슬·다이아몬드 허용·**보관 Task 경유 순환**)·`TaskDependencyLockIntegrationTest`(프로젝트 행 잠금 결정적 검증, A→B/B→A 경쟁 50회 매회 하나만, REPEATABLE READ 로 바꾸면 빨강 — ADR-009 §8), `ReachableSuccessorsTest`(단계별 도달 탐색), **E2E-09**(C→A 거부·기존 의존성 유지) |
| 일정 검증 | `TaskScheduleChangeIntegrationTest`(422 `INVALID_SCHEDULE`·D-063 범위·의존 어긋남은 저장 + 경고), 타임라인 `warnings`(`DEPENDENCY_SCHEDULE_CONFLICT`), **E2E-08** 서울·LA 두 번(시작 > 마감 차단·의존 어긋남 경고·하루 밀림 없음 — 날짜 포맷 가드를 LA 실행만 잡음) |
| 주요 사용자 동선 E2E 통과 | `npm run e2e` **연속 2회 25/25**(ko 18 + en 7, unexpected·flaky·skipped 0, 재시도 없음, teardown "39 accounts in taskflow_e2e, 0 in taskflow"), **preview 25/25**(`npm run e2e:preview` — 빌드 산출물, web → API 8091 → `taskflow_e2e`), 새 화면 axe serious/critical 0 |
| (카드) 보안 | P5-T06: CRITICAL/HIGH 0, MEDIUM 2·LOW 3 CONFIRMED → **전부 수정**(P5-FIX-B1 — D-069·D-071) + 같은 종류 1건 추가 수정(P5-FIX-B2 — workflow 상태 잠금 오라클), `security-review.md` P5-9 |
| (카드) 성능 NFR-123 | `./gradlew perfTest` 8 통과 — 활성 2,000 Task `getBoard` p95 **28.3 ms**·`getTimeline` p95 **47.8 ms**(기준 < 1,000 ms), 기록: 2,500 Task(`truncated`) 27~36 ms, 2만 Task 보드 57.8 ms(수정 전 약 51 s), Apple M4·Docker CPU 10/7.75 GiB·load 3.7~4.0 |
| (카드) N+1 E-19 | 보드·타임라인·`listMilestones`·마일스톤 필터의 20행·100행 SQL 수 동일(`ListSqlStatementCountIntegrationTest`·`MilestoneListSqlStatementCountIntegrationTest`) |
| (카드) 간트 결정 | ADR-009 §3.6 **Accepted**(자체 구현, 추가 패키지 없음 — D-067), §4.2 결과표 |
| 전체 | 백엔드 `./gradlew clean build` **1474 통과**(139 스위트, 실패·건너뜀 0 — ArchUnit·계약 드리프트·응답 스키마 검증·마이그레이션 포함, 성능 테스트는 기본 빌드에서 빠짐), 프런트 lint 0 · typecheck 0 · **test 659**(55 파일) · build, 계약 **69/88 implemented**, 새 마이그레이션 없음(V1~V9) |
| 미검증(기록) | 2,000 카드 보드·수천 화살표 간트의 **실제 브라우저** 렌더 시간(jsdom 보드 3.1 s — 카드마다 Mantine Menu), 스크린 리더 실제 낭독, Firefox·WebKit, 응답 압축(Phase 8), 쓰기 레이트 리밋·본문 크기 상한(Phase 8), Java SCA, CI 의 GitHub 실행 |

### Phase 4 게이트 (P4-T06 — 원본 §11 Phase 4 + 카드 §5C) — ✅ 통과 (Queen, 2026-11-01)
| 기준 | 결과 (Queen 재실행 — main `3cb43f2`) |
|---|---|
| 타입 불일치 차단 | 422 `CUSTOM_FIELD_TYPE_MISMATCH`(`customfield.CustomFieldValueIntegrationTest`·`security.CustomFieldValueAttackSecurityTest` — 유형 오라클 없음), DB 가 유형 일치 강제(`migration.CustomFieldConstraintsTest` 8 — 값 테이블 복합 FK/CHECK), JSON 타입 자체도 계약대로만(`StrictJsonInputTest` 57·`ScalarCoercionSecurityTest` — D-063), 가드 G1(유형 검사 제거 → 빨강) |
| 다른 프로젝트의 필드 참조 차단 | 422 `CUSTOM_FIELD_NOT_IN_PROJECT` + `customFieldValues.<제출한 fieldId>`(다른 프로젝트 `fieldKey`·이름 비노출 — D-050·D-060), 경로에 프로젝트가 없는 `/custom-fields/{id}`·`/custom-field-options/{id}` 비구성원 404 = 임의 UUID 와 필드 단위 동일(`WorkflowCustomFieldIdorSecurityTest` 96칸·`CustomFieldAccessSecurityTest` 69), 복합 FK 가 마지막 방어선(앱 판정을 빼면 500 — G2·G6b, 지금 500 경로 0) |
| 필수 필드 검증 | 422 `CUSTOM_FIELD_REQUIRED`(`customFieldValues.<fieldKey>`·`REQUIRED`, 생성·값을 보내는 수정 — `CustomFieldValueIntegrationTest`), 프런트 화면 검사 + 서버 422 를 입력에 표시(RTL `TaskCreateCustomFields`·`TaskCustomFields`), **E2E-06 확장** ko·en(비우면 막힘 → 열린 폼에서 필수로 바뀐 경우 서버 422 → 채워 저장) |
| 기존 값 손상 없이 마이그레이션 및 필드 보관 가능 | **새 마이그레이션 없음**(V1~V9 그대로 — V10 값 보존 마이그레이션 테스트 해당 없음). 필드 보관 → 값 행 보존·응답에서 숨김 → 복원 → 같은 값 재노출(`CustomFieldValueIntegrationTest#archivingHidesValuesWithoutLosingThemAndRestoringShowsThemAgain`, **E2E-05** 13~14단계, 가드 G3·GB-6), 옵션 보관 뒤 이미 가진 값 유지(D-062 — E2E-05 11단계) |
| (카드) E2E-05·06 확장, 누적 회귀 | **19/19 연속 2회**(ko 13 + en 6, unexpected·flaky·skipped 0, axe serious/critical 0, teardown "34 accounts in taskflow_e2e, 0 in taskflow") |
| (카드) 구성원 제거 시 USER 값 삭제(B-10) | `customfield.CustomFieldMemberCleanupIntegrationTest` 2(보관 Task 포함) |
| (카드) workflow | 상태 생성·수정·보관(대체 이동·원자성 E-17)·전환 규칙·보관 ↔ 지정 경쟁(결정적) — P4-T01 테스트 90, D-061 |
| 보안(P4-T05) | CRITICAL/HIGH/MEDIUM 0, LOW 2 CONFIRMED → 둘 다 수정(P4-9) |
| 전체 | 백엔드 `./gradlew clean build` **1175 통과**(104 스위트, 실패·건너뜀 0 — ArchUnit·계약 드리프트·응답 스키마 검증·마이그레이션 포함), 프런트 lint 0 · typecheck 0 · **test 469** · build, 계약 **55/88 implemented** |
| 미검증(기록) | Java SCA, CI 의 GitHub 실행, 요청 본문 크기 상한·쓰기 레이트 리밋(Phase 8), 옵션·값·정의 쓰기 교착 부하 재현, 실제 브라우저의 칸별 날짜 타이핑·서머타임·다중 선택 칩 키보드(Chromium 1280×800 만) |

### Phase 3 게이트 (P3-T06 — 원본 §11 Phase 3 + 카드 §5B) — ✅ 통과 (Queen, 2026-10-31)
| 기준 | 결과 (Queen 재실행) |
|---|---|
| 도메인 규칙 테스트 통과 | main `./gradlew clean build` **823 통과**(81 스위트, 실패·건너뜀 0 — ArchUnit·계약 드리프트·응답 스키마 검증 포함): `project.domain.ProjectDomainTest` 17·`task.domain.TaskDomainTest` 8·`workflow.domain.WorkflowDomainTest` 2 + Task 통합 12 스위트(생성·수정·계층·목록·참여자·통계·정리·원자성·동시성·잠금 순서·접근) |
| 잘못된 프로젝트 참조 차단 | 복합 FK(D-019) `migration.TaskConstraintsTest` 15·`CollaborationConstraintsTest` 14, 보안 매트릭스 `ProjectAccessSecurityTest` 136·`TaskAccessSecurityTest` 69·`TeamAccessSecurityTest` 49(다른 워크스페이스·프로젝트 ID → 404, 본문 = 임의 UUID 와 동일), E2E-12 |
| 담당자 및 참여자 검증 | `TaskCreateIntegrationTest`·`TaskParticipantsIntegrationTest`(명시 MANAGER/MEMBER 만 담당, 참여 상한 50, VIEWER 불가), 구성원 제거·VIEWER 강등의 배정 해제(`TaskMemberCleanupIntegrationTest` 4, 원자성 `TaskAtomicityIntegrationTest` 6), E2E-06 |
| 동시 수정 충돌 테스트 통과 | 409 `VERSION_CONFLICT`(`TaskConcurrencyIntegrationTest` 4·`TaskUpdateIntegrationTest`·`TaskParticipantsIntegrationTest`·`ProjectIntegrationTest`·`ProjectOwnershipConcurrencyIntegrationTest` 3), 교착 없음(`TaskLockOrderIntegrationTest` 5·`ParentFkConcurrencyTest` 2), 프런트 `ConflictDialog`(`TaskDetailPage.test.tsx`·`ProjectDetailPage.test.tsx`) |
| (카드) E2E-02·04·06·12 | **18/18 연속 2회**(2845d53, ko 12 + en 6, axe 0, 개발 DB 오염 0) — 그 뒤 런타임 코드(`apps/web`·`apps/api/src/main`·빌드 스크립트) 변경 0(`git diff 2845d53 HEAD` 확인)이라 재실행 생략 |
| (카드) 가입 연쇄 완성 | `project.SignUpChainIntegrationTest` 5(PERSONAL 워크스페이스 → 기본 프로젝트 → 기본 상태 4종, 한 트랜잭션) |
| (§13.4) 원자성·N+1 | NFR-024 `TaskAtomicityIntegrationTest` 6, NFR-124 `ListSqlStatementCountIntegrationTest` 6 — 각각 가드 깨뜨려 보기 빨강 확인 |
| 보안(P3-T05) | CRITICAL/HIGH 0, P3-S-01(LOW) 수정·회귀 5, P3-S-02(LOW) 수용(D-059) |
| 프런트 | lint 0 · typecheck 0 · **test 333** · build(2845d53, 이후 변경 0) |
| 미검증(기록) | JSON 요청 본문 크기 상한·Phase 3 쓰기 레이트 리밋(Phase 8), Java 의존성 CVE(SCA), CI 의 GitHub 실행(원격 없음) |

### Phase 2 게이트 (원본 §11 + 카드) — Queen 직접 재실행
| 기준 | 결과 |
|---|---|
| 인증·인가 테스트 통과 | `./gradlew cleanTest build` **390 테스트 통과**(identity 85+, workspace 23+, security 2, contract 24 등) |
| 다른 워크스페이스 데이터 접근 차단 | IDOR 테스트(비구성원 404, 본문이 임의 UUID 와 동일), MEMBER 쓰기 403 |
| 세션 보안·CSRF | 로그인 시 세션 ID·CSRF 토큰 교체, 로그아웃·비밀번호 변경·재설정 후 옛 세션 401, `_csrf` 파라미터 거부, 쿠키 이름 `TASKFLOW_SESSION` 하나 |
| DB 통합 테스트 | Testcontainers MariaDB 12.3(마이그레이션 69 포함) |
| E2E | `npm run e2e` **10 통과**(재시도 0, ko + `@en`), axe serious/critical 0 |
| 프런트 | lint 0 · typecheck 0 · **test 203** · build 성공 |
| CI | actionlint 0(e2e 잡 포함) — GitHub 미실행 |

### WBS 카드 WBS-01~WBS-15 — 계층 업무(Phase 9 둘째 기능) 마무리 (2026-12-06~08, umbrella `T-20261124-085218-6bcc` · WBS-14 main `cbf9706` — WBS 마지막 카드 · 후속 카드 WBS-15 `T-20261208-162758-33a6` 미커밋)
- **범위**(D-128~D-133, ADR-014, FR-367~380·NFR-234~241·AC-378~393 — 구현 계획 §5I): 지금의 Task 트리를 5단계로(자식 200·보관되지 않은 자손 1,999 — 뿌리 포함 2,000, 복원은 부드러운 한도), 형제 순서 `wbs_position`(V11)과 파생 WBS 코드, 요약 Task 의 시작·마감은 자식에서 집계해 저장(읽기 전용 — 422 `SCHEDULE_DERIVED`)·진척 `{done, total}`, 새 오퍼레이션 `moveTask`·`getTaskTree`(계약 104 → 106, `ErrorCode` 56 → 57), 필터 `rootTaskId`·`leafOnly`, 리스트 트리그리드·간트 요약 막대·보드 WBS 코드. 새 의존성 0(WBS 범위의 `package.json`·lock·`build.gradle.kts` 변경 0).
- **카드와 main 커밋**(카드마다 sibling 팩토리 task, 앞 카드가 main 에 합쳐진 뒤 차례로):

| 카드 | 내용 | main |
|---|---|---|
| WBS-01 | 설계 기준선 — D-128~D-133·ADR-014·요구사항·수용 기준·V11 설계 (문서만) | `d38fe89` |
| WBS-02 | V11 마이그레이션(`wbs_position`·요약 날짜 채우기·깊이 장치 삭제·`SUBTASK_ROLLUP`)과 영속성 | `a25cf8d` |
| WBS-03 | 깊이와 무관한 하위 트리 연쇄, `TaskHierarchyLocks`, 의존성 계층 규칙 — 부모 변경은 중간 단계로 자기·새 부모를 `lockByDepth`(Queen 결정 R1(a)) | `95c5050` |
| WBS-04 | 생성·수정의 다단계 부모(5단계·자식 200·자손 1,999·순환), 상세 조상 — 모양 변경의 첫 잠금은 `projects` 행 `FOR UPDATE`(WBS-03 의 `lockByDepth` 를 대신) | `1b95435` |
| WBS-05 | `moveTask` — 부모·순서 바꾸기, 형제 묶음 다시 매기기 | `b5a7171` |
| WBS-06 | 요약 날짜 집계(쓰기 쪽)와 `SCHEDULE_DERIVED` | `912ff12` |
| WBS-07 | 읽기 모델 — 골격 한 문장, `TaskSummary.depth`·`wbsCode`·`progress`, WBS 전위 타임라인 | `d13057e` |
| WBS-08 | `getTaskTree` 와 `rootTaskId`·`leafOnly` 필터 | `ff0959b` |
| WBS-09 | 리스트 트리그리드(읽기·접기/펼치기·하위 만들기), 상세 조상 이동 경로, 요약 날짜 읽기 전용 | `007d7d0` |
| WBS-10 | 트리그리드 편집 — Alt+Shift·행 메뉴 들여쓰기·내어쓰기·이동, 끌어 놓기 | `1ca2f40` |
| WBS-11 | 간트 계층 — 들여쓰기·WBS 코드, 요약 막대(끌기 없음), 접기/펼치기 | `f5f2e80` |
| WBS-12 | 보드 WBS 코드·요약 배지, 공유 계층 필터(최상위 업무 고르개·잎만) | `88bb787` |
| WBS-13 | E2E-16·K-9 트리 키·대량 렌더 기록·대표 계층 시드·perfTest 기록 | `cc5fe07` |
| WBS-14 | 계층 경로 보안 검토·웹 후속·문서 마무리 (아래) | `cbf9706` |
| WBS-15 | 후속 카드 — 개발 전용 `npm audit fix`, WBS-14·WBS-13·WBS-02 리뷰 후속(아래), D-134 사용자 결정 기록 | 미커밋 — worktree `T-20261208-162758-33a6` |

- **WBS-14**(`T-20261208-090148-0016` → main `cbf9706`):
  - **A1 보안 검토**(`security-review.md` "Phase 9 (WBS-14)" WBS14-1~6 — AC-392): 남의 ID(`parentTaskId`·`afterTaskId`·`rootTaskId`) 잠금 대기·존재 오라클·IDOR·순환/깊이 경쟁·연쇄 크기·`moveTask` 레이트 리밋·엄격한 쿼리 불리언 — **열린 CRITICAL/HIGH/MEDIUM 0**, LOW 둘(WBS14-S-01·S-02 → D-134). 새 보안 테스트 3 클래스 8 테스트(`ForeignHierarchyIdLockSecurityTest` 2·`HierarchyInputSecurityTest` 4·`HierarchyMoveRaceSecurityTest` 2) — 가드 깨뜨려 보기 GB1~GB8 모두 빨강 확인 뒤 원복(프로덕션 파일 sha256 = HEAD). 서버 프로덕션 코드 변경 0.
  - **A2 웹 후속**: WBS-13 리뷰 R1 — `GanttRow` 가 pointercancel 도 들어 누름을 끝내고, `CANCEL_GRACE_MS`(500 ms) 안의 클릭은 떠도는 클릭(DEF-20261113-04 — P8-FIX-F2 단언 그대로)·그 뒤 클릭은 연다(Queen 결정) · R2 — 2,000 노드에서 잘린 트리의 최상위 이동을 막는다(이유 'truncated' — `tree-moves.ts`·`TaskTreeGrid`·`use-tree-moves`·`use-tree-drag`·`ProjectTaskListPage`) · 주석(e2e-16 의 axe 넷, `BoardTimelinePerformanceTest` SUBTREE_FILTER). 새 웹 테스트 9(1798 → 1807). 깊이 1 잔재는 WBS-09 가 이미 정리했다(변경 없음).
  - **B1 설계 문서**: D-128~D-133 "구현 결과"(잰 수치·main 커밋)·D-134(보안 결과), ADR-011 §3.4 부록·ADR-014(§8 체크리스트)·요구사항·수용 기준·명세 §2.16·ERD(V1~V11)·`docs/api/README.md`(§4·§16.4·§18·§19)의 "계획" 표시 정리.
  - **B2 운영 문서**: 이 절·CLAUDE.md §3 수·README 기능 줄·구현 계획 §5I(카드 결과)·testing-strategy(§5.6 태그된 테스트 — P-12 태그 없는 WBS AC 0, §6.9 보안 지도, 깊이 1 잔재, 부록 B)·ADR-009 §3.7·`architecture-overview.md` §7.3 L3b 의 "계획" 표시·`security-review.md` WBS14-4 의존성.
- **WBS-14 검증(그 카드의 개발 실행 — 판정 수는 그 카드의 팩토리 게이트가 다시 쟀다)**: `./gradlew test` **2785 통과**(300 클래스, 실패·오류·건너뜀 0 — 2026-12-08, 3분 56초; WBS-13 의 2777 / 297 + 보안 3 클래스 8) · web `npm run lint`·`typecheck` 0 · `npm run test` **1807 통과**(110 파일 — A2) · E2E **151**(ko 75 + en 76 — 그 카드의 팩토리 게이트가 전체를 돌렸다: `CI=1 npm run e2e` 151 통과 5.0 분, 2026-12-08, 팩토리 `runtime/reports/T-20261208-090148-0016/gates/gate-c1-20261208-104508.json` 의 integration_tests — 마지막 전체 실행; 개발 단계에서는 e2e-16 의 주석만 바꿔 따로 돌리지 않았다; 그 전 WBS-13 게이트 151 통과 5.9 분) · perfTest **36**(9 클래스 — WBS-13 1회 36/36: 5단계 2,000 보드·타임라인·트리 p95 34.4·48.5·50.7 ms(`leafOnly` 58.7), `listTasks` 8.8 ms, 깊이 4 잎 일정 변경 10.6 ms, 2,000 노드 보관·복원 최대 121.2·147.3 ms, 최상위 18,000 다시 매기기 p95 37.3 ms, 계획 가드 `tasks` SELECT 55 전체 훑기 0 — testing-strategy §12 "WBS-13 실행 결과") · `npm audit --omit=dev` **found 0 vulnerabilities**.
- **알려진 한계·열린 항목**(WBS-14 때 — WBS-15 가 닫은 것은 표시):
  - **WBS14-S-01**(LOW · PLAUSIBLE — 복원은 자손 한도를 보지 않아 보관·채우기·복원을 되풀이하면 한 뿌리의 활성 하위 트리가 1,999 를 넘어 커진다)·**WBS14-S-02**(LOW · PLAUSIBLE — 레이트 리밋 없는 `moveTask` 반복이 그 프로젝트의 다른 쓰기를 `projects` 배타 잠금 뒤에 줄 세운다): D-128·D-093 ① 아래 수용. ✅ **사용자 결정(2026-12-08 — D-134)**: S-01 은 그대로(문서화한 릴리스 한계, LOW), S-02 는 D-093 ① 그대로(새 한도 없음) — 코드·계약 변경 없음, 더는 열린 결정이 아니다(`security-review.md` WBS14-3).
  - ⏸ **배포 보류(사용자)**: V11(되돌릴 수 없음 — 기존 부모의 날짜를 활동 행 없이 덮어쓴다)을 담은 main 은 서버 DB 덤프 전에 내부망 :8083 에 적용하지 않는다. 구현 계획 §5I.1 의 "WBS-14 가 끝나면 배포할 수 있다" 는 **사용자의 진행 결정이 있을 때만**이고 덤프가 먼저다. V11 릴리스 노트(부모 날짜 덮어쓰기)도 그때.
  - 전체 `npm audit`(개발 포함) exit 1 — **8 vulnerabilities (7 moderate, 1 critical)**: critical `cross-spawn` 7.0.6(`eslint` 사슬)·moderate `minimatch` 10.2.6 과 `@typescript-eslint/*`·`typescript-eslint` 사슬 — 모두 dev 전용(lock `dev: true`, `npm ls … --omit=dev` 비어 있음), 운영 0. lock 은 WBS 동안 바뀌지 않았다(마지막 변경 `d6351d8`). 고치기·올리기는 사용자 승인이 필요한 열린 항목이었다 → ✅ **고침**(2026-12-08 사용자 승인 — WBS-15 part A: `npm audit` 0, `--omit=dev` 0, `security-review.md` WBS14-4).
  - Java 의존성 OSV 조회: 미검증(로컬 수단 없음 — W14-4 와 같음).
  - 간트 요약 막대의 실제 터치 기기(pointercancel·떠도는 클릭)는 jsdom 으로만 확인 — 실기기 미검증.
  - ~~선택 후속(하지 않음 — umbrella `followups.md`): WBS-02 R5 `DepthGuardConcurrencyTest` 이름, WBS-13 R4(대표 시드 검사에 "조상 → 자손 의존성 간선 없음" 규칙)·R5(시드 모양 단언)·R6(`apiRequestsInFlight` 를 `e2e/support/ui.ts` 로).~~ → ✅ 모두 WBS-15 가 닫음(아래 — WBS-02 R5 는 `ParentFkConcurrencyTest` 로 이름 바꿈).
- **앞 기록 정정(WBS-14)**: 위키 W14 절의 "perfTest 클래스 26" 은 **6**(그때 `@Tag("performance")` 클래스 — `git grep` `263fb78`). 27 → 36 은 WBS 의 새 클래스 셋(`SubtreeCascadePerformanceTest`·`TaskMoveRenumberPerformanceTest`·`LeafScheduleRollupPerformanceTest` — 5 테스트)과 `BoardTimelinePerformanceTest`·`RepresentativeScalePerformanceTest` 에 더한 4 테스트.
- **WBS-15 (이 카드 — 후속 카드 `T-20261208-162758-33a6`, base `cbf9706`, 2026-12-08, 미커밋)** — 사용자 결정(2026-12-08)과 WBS 리뷰의 low/info 후속:
  - **A 개발 의존성**(사용자 승인): `npm audit fix` → `cross-spawn` 7.0.6 → 7.1.2, `npm audit fix --force` → `typescript-eslint` 8.72.0 → 8.75.0(`@typescript-eslint/*` 함께, `minimatch` 10.2.6 → 11.0.11). `npm audit` **8(critical 1·moderate 7) → 0**, `--omit=dev` 0 그대로. 바뀐 것은 `package.json` 의 devDependencies 한 줄과 lock 의 `dev: true` 항목뿐 — 운영 의존성 그대로(`react-router` 8.5.3). 규칙·설정·코드 변경 없이 lint·typecheck·test·build 0(D-002 표·`security-review.md` WBS14-4).
  - **B-web**: WBS-14 리뷰 R2 — `GanttRow` 의 `watchRelease` 가 누른 포인터의 `pointerId` 만 듣는다(다른 포인터의 놓음·취소는 누름을 끝내지 않음) · R3 — 잘린 트리의 최상위 이동 규칙을 고침(보이는 최상위끼리 순서 바꾸기는 되고, 마지막으로 보이는 최상위의 ↓ 와 아래 단계를 최상위로 들이는 이동만 새 이유 `truncatedTop` — 새 키 `tree.move.blocked.truncatedTop` ko/en, 좁히라는 안내 없음, 최상위를 떠나는 이동은 WBS-10 규칙, 필터는 그대로 'hidden' — D-132) · R6 — `GanttRow` 유예 중 언마운트·잎 막대 테스트(동작 차이 없음) · WBS-13 리뷰 R6 — `apiRequestsInFlight` 를 `e2e/support/ui.ts` 로 옮겨 E2E-16·K-9 가 함께 쓴다.
  - **B-backend**: WBS-14 리뷰 R1 — `LockWaits.maxUntilDone`(조회 전에 200 ms 쉼)·`assertLockWaitTimeoutOutlasts`(`@@innodb_lock_wait_timeout` > 15 초)를 `ForeignHierarchyIdLockSecurityTest`·`TaskHierarchyConcurrencyIntegrationTest` 가 쓴다(GB1 다시 빨강 확인) · R6 문서 확인 — 반복 `rootTaskId` 400·반복 `leafOnly` 첫 값은 `docs/api/README.md` **§4** 에 이미 맞게 있다(테스트 Javadoc·`security-review.md` 의 "§2.2" 를 §4 로) · WBS-13 리뷰 R4·R5 — `representative-seed-check.sql` ② 아홉째 규칙 "조상–자손 사이 의존성 간선 없음 — 3단계 이상 프로젝트 (D-131)"(깨질 수 없는 두 줄은 재진술로 표시), `RepresentativeScalePerformanceTest` 가 9 규칙과 시드 모양(3단계 6·5단계 2)을 단언, 새 `SeedHierarchyCheckSqlTest`(그 규칙이 실제로 세는지 — 가드 셋 빨강) · WBS-02 리뷰 R5 — `DepthGuardConcurrencyTest` → `ParentFkConcurrencyTest`(`git mv`, 이름·Javadoc·문서 참조만). 서버 프로덕션 코드 변경 0.
  - **C 문서**: D-134(사용자 결정 둘, 2026-12-08)·D-132(잘린 트리 규칙)·D-002(`typescript-eslint` 8.75.0), `security-review.md` WBS14-2 #1·WBS14-3·WBS14-4·WBS14-5, `testing-strategy.md`(§6.9·§8·§12·§5.6·부록 B), 이 절, CLAUDE.md §3, 구현 계획 §5I. 다시 매기기 수치 표기는 "최상위 18,000 묶음(17,999 행 다시 매기기)" 로 맞춤(WBS-14 리뷰 R5). WBS-14 리뷰 R4 는 WBS-14 가 커밋돼(`cbf9706`) 해당 없음.
  - **c2 — 이 카드 리뷰(APPROVE)의 low 넷·info 하나**: L1 — ko `truncatedTop` 문구를 en 과 맞춤("…최상위 업무를 늘리거나 마지막으로 보이는 최상위 업무 뒤로 넘기는 이동은 할 수 없습니다" — 최상위를 떠나는 이동은 된다) · L2 — CLAUDE.md §3·이 문서의 E2E 기록: WBS-14 팩토리 게이트가 전체 E2E 151/151 을 돌렸다(마지막 전체 실행) · L3 — `ParentFkConcurrencyTest` 가 경쟁 연결의 세션 `innodb_lock_wait_timeout`(20초)을 풀에 돌려주기 전에 `DEFAULT` 로 되돌리고, `LockWaits.assertLockWaitTimeoutOutlasts` 는 `@@GLOBAL` 도 단언한다 · L4 — `apps/api/build.gradle` 이 `database/seed/` 를 `test`·`perfTest` 입력(`representativeSeed`)으로 선언: 검사 SQL 만 고쳐도 `:test` 가 다시 돈다(UP-TO-DATE 아님 — 옛 빌드 파일로는 UP-TO-DATE 재현, testing-strategy §8) · I1 — `tree-moves.ts` 머리 주석·D-132 ③ 에 "최상위를 떠나는 최상위 Task 는 숨은 최상위 Task 들의 코드를 하나씩 당긴다(−1) — 받아들인 경우, WBS-10 리뷰 F2". 규칙·`GanttRow`·프로덕션 코드 변경 없음. 검증 c2(개발 실행): `./gradlew cleanTest test --rerun` **2786 통과** 그대로(301 클래스, 실패·오류·건너뜀 0, 4분 3초) · web `lint`·`typecheck` 0 · `npm run test` **1822 통과** 그대로(110 파일) · E2E 는 다시 돌리지 않음(바뀐 ko 문구를 단언하는 spec 없음 — grep).
  - **검증(이 카드의 개발 실행 — 판정 수는 팩토리 게이트가 다시 잰다)**: `./gradlew test --rerun` **2786 통과**(301 클래스, 실패·오류·건너뜀 0 — WBS-14 의 2785 / 300 + `SeedHierarchyCheckSqlTest` 1, 3분 58초) · web `npm run lint`·`typecheck` 0 · `npm run test` **1822 통과**(110 파일 — 1807 + 15) · `npm run build` 0(part A) · E2E **151** 그대로(마지막 전체 실행은 WBS-14 팩토리 게이트 151/151 5.0 분; 이 카드는 `e2e-16-wbs`·`p8-keyboard` 만 다시 26/26 — ko+en; 전체는 이 카드의 게이트) · perfTest **36**(9 클래스) 그대로(이 카드는 `RepresentativeScalePerformanceTest` 만 다시 15/15 — 9 규칙 모두 0) · `npm audit` **0** · `npm audit --omit=dev` **0**.
  - **닫은 후속**: WBS-02 R5 · WBS-13 R4·R5·R6 · WBS-14 리뷰 R1·R2·R3·R5·R6(R4 는 해당 없음 — 위) · 이 카드 리뷰 L1~L4·I1(c2 — Gradle 입력 함정 포함; I2·I3 은 바꿀 것 없음). D-134 의 열린 사용자 결정 없음. 개발 전용 `npm audit` 0.
  - **남은 것**: ⏸ 배포 보류(사용자 — 위 WBS-14 항목 그대로, V11 은 서버 DB 덤프와 사용자의 진행 결정 뒤). Java 의존성 OSV 조회 미검증·간트 터치 실기기 미검증은 그대로.

### 위키 카드 W6 — 본문 저장 `replaceWikiPageContent` (2026-11-24, `T-20261124-180141-bfd7`, 미커밋)
- 구현: 상한 판독(`WikiContentBody` — 1 MiB + 1 바이트까지만, 선언 길이 초과는 읽지 않고 413) · `consumes` JSON(415) · 위키 전용 `JsonFactory`(`STRICT_DUPLICATE_DETECTION`, 중첩 67 — Jackson 3.1 은 최상위 객체 = 1, 문서·문자열·토큰 = 1 MiB) 스트리밍 검증·정규형 복사(`wiki.infrastructure.content.StreamingWikiDocumentCodec` — databind 의존 없음) · 순수 도메인 `WikiLinkPolicy`·`WikiNodeType`·`WikiMarkType`·`WikiDocumentRules`·`WikiTableGrid` · `WikiContentService`(판독은 트랜잭션 밖 → 404 → 409 → 422 → version 조건 UPDATE) · attachment `WikiFileQueryService.workspaceOf` + 포트 `WikiFileRepository` + 최소 어댑터 `JdbcWikiFileRepository`(W7 이 넓힌다). 계약 1 오퍼레이션 `implemented`.
- W6 이 정한 것(ADR-013 §3.5 "W6 구현이 정한 것" — W10 확인): 노드·마크의 첫 키 `type` · `image` 는 블록·인라인 자리 모두 · `orderedList.type` 값 다섯 · 정규형 규칙.
- 테스트: `WikiLinkPolicyTest`·`StreamingWikiDocumentCodecTest`(AC-362·363 벡터, 깊이 32/33, 중첩 67/68, 중복 키, 정규형 왕복, 재측정 413, 1 MiB 문서 할당 < 32 × 크기 + databind 의존 0)·`WikiContentBodyTest`(읽은 바이트 = 상한 + 1)·`WikiContentIntegrationTest`(AC-361·362·364 — 409/413/415/403/404/422, 판정 순서·409 가 422 보다 먼저, 이미 있던 참조는 파일 영구 삭제 뒤에도 저장, P-21 `WIKI_FILE_REFERENCE_INVALID` 관찰). W5 리뷰 R1(잠근 뒤 재판정 LockWaits 3 — `WikiPageLockIntegrationTest`)·R2(`WikiTrashAtomicityIntegrationTest` — 실제로 바뀐 뒤 감사 INSERT 실패로 롤백), R3~R5(스키마 명세 §2.5·§2.35·테스트 표, ERD INV-48), R16·R17(D-124·NFR-224·ADR-013 §3.7).
- 가드 깨뜨려 보기(모두 빨강 확인 후 되돌림): 표 안의 표 판정 · 마크는 text 에만 · 알 수 없는 노드 유형 · 허용 밖 스킴 · 절대 URL 점 조각(R17) · 위키 파일 경로 정확 일치 · 상한 판독(+1 바이트) · 참조의 워크스페이스 판정 · "새 참조만" 판정 · 휴지통·복원·영구 삭제의 잠근 뒤 재판정 3.

### 위키 카드 W14 — E2E·보안 검토·문서 마무리 (2026-12-05~06, `T-20261205-184519-c962`, 미커밋 — 위키 마지막 카드)
- **phase A (코드 후속)**: R11·R12·R14 업로드 위치, F1·F2·F3·F5 Markdown 한도·"Markdown 편집 취소", N1·N2 트리 포커스, R-C3-1~4 단축키(툴바의 Mod+Shift+S 취소선, 비라틴 자판 keyCode 대체), W11 I2 표 병합 한도 시험, N6 "페이지 본문으로 건너뛰기", I4 `www.` autolink(스킴 없는 호스트를 `https://…` 로 판정) — 자세한 것은 진행 메모 phase A.
- **E2E-15**(`apps/web/e2e/e2e-15-wiki.spec.ts` — AC-375, ko 다크·en 라이트 각 2 테스트): 트리 안에서 3단계 만들기 · Alt+Shift+↑↓→ 이동 · 마우스 끌기 · 비구성원 404 화면 · 휴지통·복원 · 구성원 편집(입력 규칙 `## `·`- `·`**…**`, `www.` autolink → `https://www.example.com/docs` 저장, Mod+Shift+S 취소선·저장 안 함 / Mod+S 저장) · 도구 모음 업로드 → 200·`attachment`·같은 바이트 · PNG 끌어 놓기 → 이미지 · 합성 paste(Excel 픽스처 HTML + TSV) → 병합 셀 표 · 저장된 정규형 문서를 API 로 확인 · axe(트리·휴지통·보기·편집기) serious/critical 0. 도우미: `e2e/support/api.ts` 위키 8개, `files.ts` `excelClipboard()`(단위 테스트 픽스처를 읽는다).
- **E2E 가 찾아 고친 제품 결함 2(접근성, axe serious)**: ① 부모 트리 항목 `label-content-name-mismatch` — `li` 가 treeitem 이라 자식 제목까지 보이는 글자로 품었다 → treeitem 을 행을 감싼 요소로 옮기고 `li role="none"` 이 행과 그룹을 담는다(APG 내비게이션 트리 — `WikiTree.tsx`·`wiki-tree.css` 주석, `WikiTree.test.tsx` 구조 단언) ② 영어 휴지통 "Delete permanently" 단추의 이름 "Delete '…' permanently" → "Delete permanently: '…'"(`en/wiki.json`, 새 `tests/features/wiki/wiki-labels.test.ts`). 두 테스트 모두 옛 코드에서 빨강.
- **보안 검토**(`security-review.md` "Phase 9 (W14)" 절 — AC-376): XSS·링크 스킴·붙여넣은 HTML·파일 참조·권한·업로드·고아 정리·Markdown HTML 8 영역 반증 실패, **위키의 열린 CRITICAL/HIGH 0**(새 결함 0). `npm audit --omit=dev` 1 high = react-router 8.5.0(GHSA-2rq8 SSR DoS — SSR 없음, 해당 없음 · GHSA-qhgm turbo-stream — loader·SSR 스트림 없음, 도달 불가) → 8.5.3 고정 변경은 사용자 결정(이 카드는 버전을 바꾸지 않음). 전체 감사의 cross-spawn critical·minimatch moderate 7 은 dev 전용이고 위키 이전(`4d4bd99`)과 같은 잠금 버전.
- **계약**: `WikiDocument`·`WikiNode`·마크 설명의 PROVISIONAL 삭제, `LIMIT_EXCEEDED` 의미 칸에 D-092 워크스페이스 할당량(설명만 — 오퍼레이션 칸 그대로). 새 `WikiContractPhaseTest`(태그 wiki = AC-353 의 15개, 모두 단계 9·`implemented`). P-12: `@Tag("AC-353")`·`@Tag("AC-354")`(`WikiSchemaMigrationTest`)·`@ArchTag("AC-355")`(`ArchitectureRulesTest`) — API·DB·UNIT·UI·E2E·CONTRACT 수준 위키 AC 중 태그 없음 0(testing-strategy §5.5).
- **perfTest**(게이트 아님, 2026-12-05 전체 1회): 27 테스트 중 26 통과, 1 실패 = 새 W7 R2 테스트의 "전체 훑기 없음" 단언(대상이 위키 파일 행 88 % 인 분포라 옵티마이저의 전체 훑기가 정당 — 단언을 계획 기록으로 바꾸고 그 클래스만 다시 3/3 통과). 위키 트리 잠금: 생성 p50 5.6·p95 7.1 ms, 이동 p50 6.1·p95 8.4 ms, 동시 이름 바꾸기 기다림 추정 p95 5.0 ms. W7 R2 공유 할당량 합(위키 파일 150,000행): 중앙값 19.2·p95 20.6 ms → 덮는 인덱스는 다음 마이그레이션 후보로 기록(ADR-013 §3.3). perfTest 클래스 26(+`WikiTreeLockContentionPerformanceTest` — W5), 테스트 27.
- **검증(최종 — W14 phase B)**: web `gen:api`·`lint`·`typecheck` 0 · `npm run test` **1547 통과**(100 파일) · `npm run build` 0 — `WikiPageScreen` **577.29 kB · gzip 183.33 kB** · `./gradlew test` **2680 통과**(285 클래스, 실패·오류·건너뜀 0 — 2026-12-06) · redocly lint 0 · `CI=1 npm run e2e` **147 통과**(ko 73 + en 74 — 기존 143 + E2E-15 4, 5.3 분, 재시도·flaky 0, 격리: Flyway 마이그레이션 10, 계정 `taskflow` 0, 마감 알림 실행 0) · `grep -c '계획 — 카드 W[0-9]' docs/architecture/architecture-overview.md` = 0. 공유 픽스처 sha1 `14ad6803dd61b66bf860269374d4227a8d8b396c` 그대로.
- **앞 카드 기록의 수 정정(W14)**: W7 — `WikiFileLimitIntegrationTest` 는 cycle 2 뒤 4 테스트, 2652 는 cycle 2 전 수. W10 — cycle 3 뒤 90 파일 / 1364 테스트, 위키 청크 480.17 · gzip 151.96 kB. W11 — 정리기 한도는 cycle 3 부터 1000 ms(200 ms 아님), 끝 수 1438 테스트 / 95 파일. W12 — `WikiFiles.test.tsx` 22 → 34. 최신 수는 위 검증 줄.
- 남은 것(사람·후속): 실제 Excel(Windows·macOS)·Google Sheets·LibreOffice·Firefox/Safari 클립보드 확인 · ~~react-router 8.5.3~~(2026-12-06 조치 — 아래 줄) · 트리의 새 페이지/이름 바꾸기 입력 상태는 axe 로 재지 않음(입력 중 treeitem 안 입력·단추 — 후속 후보) · W6 버전 확인과 UPDATE 사이 동시 저장 409 의 결정적 테스트 없음(선택 항목 — 이번에 하지 않음; 413 은 낮춘 상한으로만 시험).
- **react-router 8.5.0 → 8.5.3**(2026-12-06, `T-20261206-081309-9b5d`, 미커밋 — 사용자 승인): `npm audit --omit=dev` HIGH 2건(GHSA-2rq8-3rm6-2w8f·GHSA-qhgm-jj2j-75wj) 해소 → **found 0 vulnerabilities**. lock 변경은 `react-router` 한 항목뿐(D-002 표·`security-review.md` W14-4 "조치됨"). 앱 코드 변경 0. web `npm ci`·`lint`·`typecheck` 0 · `npm run test` **1547 통과**(100 파일) · `npm run build` 0(`WikiPageScreen` 577.29 kB · gzip 183.32 kB) — 백엔드·E2E 는 팩토리 게이트.

### 위키 카드 W13 — Markdown 원문 보기·편집 전환 (2026-12-05, `T-20261205-133855-8c46`, 미커밋)
- 의존성(D-126 승인 · D-002 표): `@tiptap/markdown` **3.35.1**·`marked` **17.0.6** — 모두 MIT(`npm view`), peer `@tiptap/core`·`@tiptap/pm` 3.35.1 뿐, `marked` 는 `@tiptap/markdown` 의 `^17.0.1` 안에서 고정(latest 18.4.0 이면 두 벌). lock 에 든 새 패키지는 이 둘뿐. `npm audit --omit=dev` 1건(high)은 원래 있던 `react-router`.
- 구현: `features/wiki/editor/markdown/` — `wiki-markdown.ts`(`MarkdownManager` 를 위키 확장으로 따로 — 편집기 확장 목록은 그대로; `docToMarkdown`·`markdownToDoc`(줄 안 이미지를 블록으로 꺼내고 W11 의 `normalisedSlice` 로 §3.5 재정규화 — 펜스 `language` 소문자/null, `url-policy` 가 거부한 링크·그림은 빼고 센다)·`markdownLosses`(병합 셀·밑줄·번호 목록 모양·칸 안 여러 블록·머리글 배치)·`flattenForMarkdown`(병합 셀 나누기·밑줄 지우기·번호 모양 버리기)), `replace-document.ts`(양쪽이 닫힌 되돌리기 한 단계 — `closeHistory`). `WikiEditor`: "Markdown 원문" 전환 단추(`aria-pressed`, 올리는 중에는 꺼짐), 고정폭 입력란(서식 도구 모음·Mod+K 없음), 평탄화 경고(`ConfirmDialog` — 종류별 수, 취소/확인), 뺀 주소 알림(`role="alert"`), 변환 실패 알림(표 안 표 등 — 보기에 머묾), Markdown 보기에서 저장 = 먼저 문서로 바꾼 뒤 기존 저장 길(version·409·1 MiB·404), "최신 불러오기"는 서식 보기로, 파일 패널 참조 수는 변환한 문서로. "내 초안 복사"는 Markdown(실패하면 일반 텍스트 — W10 후속). i18n `wiki.editor.markdown.*`·`editor.copiedText`(ko/en), `editor.copied` 문구가 "Markdown 으로". 결정 메모는 ADR-013 §3.10 "W13 구현이 정한 것".
- 테스트(AC-374): `tests/features/wiki/editor/markdown/wiki-markdown.test.ts` 6 — 서식 → Markdown → 서식이 제목 1~6·중첩 목록·굵게·기울임·취소선·인라인 코드·코드 블록·인용·링크(외부·상대·mailto·위키 파일)·위키 그림·병합 없는 GFM 표를 그대로 지킨다(한 번 더 바꿔도 같은 글), 손실 다섯 종류 세기, 평탄화 결과 = Markdown 이 돌려주는 문서, `javascript:`·`JAVASCRIPT:` 자동 링크·HTML `<a>`·외부/내려받기 그림 빼기(글은 남음), `JSON`·`c_cpp`·`ts` → `json`·null·`ts`와 링크 고정값·alt 500, 빈 글 = 정규 빈 문서·표 안 표 거부. `tests/pages/wiki/WikiEditorMarkdown.test.tsx` 11 — 전환·고정폭·초점, 바꾸지 않고 열고 닫으면 문서·되돌리기 깊이·저장 상태 그대로, 되돌리기 경계(돌아온 뒤 입력 한 단계 → Markdown 편집 한 단계 → 전환 전), 병합 셀·밑줄은 평탄화 경고가 먼저(취소 = 그대로, 확인 = 평탄화, 되돌리면 원래대로), `javascript:` 링크는 빠지고 저장 본문에 없다·알림, Markdown 보기 저장(Mod+S·version 3·`json` 펜스·그림 → 409 대화상자 version 4 → 1 MiB 차단), 변환 실패 알림·`aria-invalid`, 초안 복사 Markdown(404 알림·409 대화상자의 Markdown 글 그대로)·일반 텍스트 대체. `schema-drift.test.ts` +1 — Markdown 에서 만든 문서 `markdown-fences-links-image` 를 공유 픽스처 끝에 더하고 §3.5 키·범위 확인. 가드 일부러 부숨: 평탄화 판정(`hasMarkdownLosses` → 늘 false)·`javascript:` 빼기(`normalisedSlice` 건너뜀) 각각 빨강 2건 확인 뒤 되돌림.
- 공유 픽스처: 더하기만 — sha1 `eaa75a59275b02fa782e8a2fe8869fc0902a1596` → `14ad6803dd61b66bf860269374d4227a8d8b396c`, 기존 문서 10개 글자 그대로(이전 바이트가 새 파일의 앞부분). 백엔드 `WikiSchemaFixtureRoundTripTest` 이름 목록에 `markdown-fences-links-image`.
- 검증: web `gen:api`·`lint`·`typecheck` 0 · `npm run test` **1504 통과**(99 파일) · `npm run build` 0 — `WikiPageScreen` **570.95 kB · gzip 181.02 kB**(W12 끝 499.39 · 158.52 — 늘어난 22.5 kB gzip 은 `@tiptap/markdown`·`marked`, 위키 지연 청크에만; 진입 쪽은 i18n 문자열뿐) · `./gradlew test --tests 'com.taskflow.wiki.*'` 0(224 통과 — Markdown 문서의 서버 왕복 포함).
- 남은 것: 실제 브라우저의 입력란 되돌리기(브라우저 기본)·큰 문서 전환 속도는 jsdom 으로만 — W14 E2E·사람 확인. N6(위키 사이드바 "본문으로 건너뛰기")은 W14 접근성 점검으로 넘김. 계약·서버 코드·E2E 변경 없음.
- 리뷰 c1(REQUEST_CHANGES, 보안·구조 PASS) 고침 — c2: R1 코드 블록 펜스를 내용의 가장 긴 백틱 연속보다 길게, R2 문단 줄 머리의 블록 표시(`# `·`- `·`+ `·`1. `·`---`·`===`·표 구분 행·앞 빈칸) 이스케이프·제목 안 줄바꿈은 손실 여섯째 종류(`headingBreak` — 경고에 이름, 빈칸으로 평탄화)·제목 끝 `#`·빈 제목·그림 alt(`\[]\``)·title(`\"`) 이스케이프(읽을 때 CommonMark 대로 풂)·괄호/빈칸 든 주소는 이스케이프/`<…>`, R3 `checkMarkdownBounds`(글 > 1 MiB → 변환 없이 크기 차단 — 크기 표시·돌아가기·저장 모두, 중첩 > 32 `tooDeep`, 펜스 밖 HTML 태그 > 500 `tooManyTags` — 선형, 파서 전), R4 뺀 주소 수 = 링크 줄기당 하나 + HTML 의 `<a>`·`<img>` 거부(읽기 관리자의 `parseHTML` 규칙이 셈), R5 올리는 중 전환 단추 `aria-disabled`(초점 가능)+늘 있는 설명, 변환 실패 이유를 입력란 `error`(aria-describedby)로, R6 `markdownToDoc` 은 `MarkdownConversionError` 만 던짐(파싱도 `try` 안)·서식 → Markdown 실패는 알림 후 서식 보기에, R7 적대적 HTML 변환기 테스트. 변환기는 읽기·쓰기 `MarkdownManager` 둘 — 읽기는 위키 확장 그대로(+ 그림 alt 풀기·거부 셈), 쓰기는 노드 `renderMarkdown` 덮어쓰기(공유 스키마·의존성 그대로). ADR-013 §3.10a 에 이스케이프·한도·알려진 한계(① `@tiptap/markdown` 인라인 HTML 병합 비용 ② 새로 찾음: `marked` 17.0.6 인라인 렉서가 한 문단의 닫히지 않은 `_`·`*`·`` ` ``·`~` 구분자에 제곱 — `'_a '` × 10,000 약 4 초, 서식에서 만든 글은 이스케이프되어 빠름, 막지 않음 ③ 깊이 검사는 코드 안도 셈).
- 테스트 c2: `wiki-markdown.test.ts` 17(+11 — R1 펜스, R2a 블록 표시 문단, R2b 제목 줄바꿈·제목 유지, R2c alt/title, R2d 주소, R3 크기(파싱 안 함)·깊이(32 통과·33/600/한 줄 5000/`>` 300,000/인용+들여쓰기 → 1 초 안 `tooDeep`, RangeError 없음)·태그(4096 → 1 초 안 거부, 500 → 변환, 펜스 안 HTML 은 안 셈), R6 파서 RangeError·HTML 오류 → `invalid`, R4 세기, R7 허용 목록; 기존 2 건 기대값 갱신 — 손실 객체에 `headingBreak: 0`, HTML `<a>` 가 이제 세어져 뺀 수 4 → 5). `WikiEditorMarkdown.test.tsx` 16(+5 — 1 MiB 넘는 글은 파싱 없이 크기 차단·보기 유지, 태그·깊이 한도 문구, 올리는 중 `aria-disabled`·설명·초점, 서식 → Markdown 실패 알림, 제목 줄바꿈 경고; 기존 저장 테스트의 1 MiB 단언은 "편집기 문서 그대로·글 그대로"로 — R3 결정대로 변환하지 않으므로). 가드 일부러 부숨(빨강 확인 후 되돌림, 파일 비교 일치): R1 펜스 늘 ``` → R1 빨강 · R2a `escapeLineStart` 무동작 → R2a 빨강 · R3 한도 끔 → 33 단계가 변환되고 `'x <b>'` × 4096 이 8.2 초 걸려 변환 — 2 빨강.
- 검증 c2: web `gen:api` 0 · `lint` 0 · `typecheck` 0 · `npm run test` **1520 통과**(99 파일) · `npm run build` 0 — `WikiPageScreen` **575.37 kB · gzip 182.64 kB**(c1 570.95 · 181.02) · `./gradlew test --rerun --tests 'com.taskflow.wiki.WikiSchemaFixtureRoundTripTest'` 0(12 통과). 공유 픽스처 그대로 sha1 `14ad6803dd61b66bf860269374d4227a8d8b396c`(기존 문서·`markdown-fences-links-image` 글자 그대로 — 어긋남 검사 녹색).

### 위키 카드 W12 — 파일 화면: 끌어 놓기·붙여넣기·단추 업로드, 페이지 파일 패널 (2026-12-05, `T-20261205-122356-15a7`, 미커밋)
- 구현: `features/wiki/files/` — `api.ts`(`wikiFilesQuery`·`useUploadWikiFile`(첨부 `uploadFile` XHR — 진행·취소·CSRF 헤더)·`useDeleteWikiFile`·미리보기/내려받기 URL, 키 `wikiKeys.files` 는 페이지 키 아래), `upload-placeholders.ts`(위젯 장식 자리표시 플러그인 `WikiUploadPlaceholders` — 문서에 없음·되돌리기 단계 없음, 넣기 `insertUploaded`, 파일 판정 `transferredFiles`), `use-wiki-file-uploads.ts`(한 동작 최대 10개, 차례로, 20 MB 사전 거부, 실패는 아무것도 넣지 않고 닫을 때까지 알림), `upload-errors.ts`(첨부 `uploadReasonKey` 재사용 + 422 `LIMIT_EXCEEDED`·404 만 위키 문구), `file-references.ts`(삭제 확인의 참조 수 — §3.7 두 형식), `WikiPageFiles.tsx`(목록·내려받기·삭제 — 올린 사람 또는 ADMIN/OWNER, `ConfirmDialog` 죽은 링크 경고 + 참조 수). 편집기: `editorProps.handleDrop`(`posAtCoords`)·`handlePaste`(파일이 없거나 내용 있는 HTML 이 함께면 false → W11), 도구 모음 "파일 올리기"(숨은 `<input type=file multiple>`, 커서 위치), 이미지 노드 뷰(미리보기 실패 → alt 글, R4 속성 판정 공유). `WikiPageScreen` 읽기 보기 아래·`WikiEditor` 아래(초안 참조 수)에 패널. `canDeleteWikiFile`, `LIMITS.wikiPageFilesMax` 100(계약 대조 `limits.test.ts`), i18n `wiki.files.*`·`wiki.editor.toolbar.upload`(ko/en). 결정 메모는 ADR-013 §3.8 "W12 구현이 정한 것". 의존성·계약·서버·공유 픽스처(sha1 `eaa75a59…` 그대로)·E2E 변경 없음.
- 테스트(AC-373): `tests/pages/wiki/WikiFiles.test.tsx` 22 — PNG·PDF 끌어 놓기 → 놓은 자리에 이미지(미리보기 src, alt = 이름)와 링크(내려받기 href), 단추 → 커서 위치, 415·413·422·404 → 대응 문구·아무것도 넣지 않음, 패널 목록·삭제 때 죽은 링크 경고(참조 2곳·초안 1곳·0곳), MEMBER 는 남의 파일 삭제 없음·ADMIN/OWNER 는 있음, 10개 상한, 자리표시가 `getJSON()` 에 없음, alt 500 코드 포인트, 20 MB 사전 거부, 이미지 오류 → alt 글, 파일 없는 붙여넣기·끌어 놓기는 W11, Excel HTML + 셀 그림은 표 붙여넣기. `tests/features/wiki/files/wiki-files.test.ts` 11(URL·참조 수·오류 매핑·파일 판정). FakeApi: `fake-wiki.ts` 파일 세 오퍼레이션, `wiki-paste.ts` 의 `files`. 가드 깨뜨려 보기(빨강 확인 후 되돌림): 실패 때 파일 이름을 넣게 → 실패 테스트 5 빨강 · 삭제 권한을 MEMBER 에게 열기 → MEMBER 테스트 1 빨강.
- 검증: web `gen:api`·`lint`·`typecheck` 0 · `npm run test` **1472 통과**(97 파일) · `npm run build` 0 — `WikiPageScreen` **499.39 kB · gzip 158.52 kB**(W11 끝 488.47 · 155.04), 첨부 오류 매핑이 공유 청크 `upload-errors` 3.52 kB 로 나뉨 · `./gradlew test --tests 'com.taskflow.wiki.WikiSchemaFixtureRoundTripTest'` 0(11 통과).
- 리뷰 c1(REQUEST_CHANGES, 보안·구조 PASS) 고침 — c2: R1 넣을 자리를 플러그인 상태의 위치 숫자로 매 트랜잭션 `mapping.map(pos, 1)`(문서 전체 교체만 자리 잃음 → "본문에 넣지 못함" 알림), R2 올리는 중 = 저장 안 한 변경(닫기·라우터 차단·`beforeunload`, "올리기가 취소됩니다" 확인), R3 동시성 테스트, R4 코드 블록 안 링크 → 블록 뒤 새 문단, R5 "N개 올리지 않음" 알림을 뒤 동작이 지우지 않음, R6 큐가 거부 상태로 남지 않음(`.then(run).catch`)·넣기 오류는 "본문에 넣지 못함", R7 완료 알림(polite)·이미지 대체 글 `role="img"`+`aria-label`, R8 다른 마크로 나뉜 한 링크는 한 곳, R9 편집기 틀의 파일 dragover/drop 가드(자리 없는 놓기 → 커서), R10 위키가 가로채는 코드(`LIMIT_EXCEEDED`·`RESOURCE_NOT_FOUND`) 주석 + 고정 테스트. 테스트: `WikiFiles.test.tsx` 34(+12 — 자리 앞 입력·앞으로 지우기·자리에서 시작한 선택 덮어 쓰기·문서 전체 교체·넣기 오류 뒤 다음 동작·올리는 중 저장 뒤 다시 저장 안 함·올리는 중 닫기(취소·넣지 않음·오류 없음)·앱 안 이동/탭 닫기·알림 유지·코드 블록·틀 놓기·자리 없는 놓기, 기존 테스트에 완료 알림·삭제 뒤 제목 포커스·대체 글 `role="img"` 단언), `wiki-files.test.ts` 13(+2 — 링크 런·가로채는 코드 고정). 가드 깨뜨려 보기(빨강 확인 후 되돌림): R1 지워진 매핑에서 자리 버리기 → R1 테스트 2 빨강 · R2 `guarded = dirty` → 3 빨강.
- 남은 것: 실제 브라우저의 파일 끌어 놓기·클립보드(스크린숏·Finder 복사·Excel 셀 그림)는 jsdom 대역으로만 확인 — W14 E2E·사람 확인. 전체 선택 뒤 지우기·입력은 W12 에서는 문서 전체를 바꾸는 단계로 보아 그동안 올리던 파일을 넣지 않고 알렸으나, Queen 결정은 "최신 불러오기"만 다룬 것이었다 — W14(리뷰 R11)에서 고침: 자리를 잃는 것은 "최신 불러오기" 트랜잭션(명시 메타 `UPLOAD_TARGETS_RESET`)뿐이고, 그 밖의 단계는 모두 `mapping.map(pos, 1)` 로 옮겨 전체 선택 뒤 Delete·Backspace·붙여넣기에도 남은 자리에 파일을 넣는다.

### 위키 카드 W11 — Excel·TSV·웹 표 붙여넣기 (2026-12-05, `T-20261205-065907-49ba`, 미커밋)
- 구현: `features/wiki/editor/paste/` — `clean-html.ts`(`transformPastedHTML` — 주석·StartFragment·조건부 주석·`<style>`·Office 이름공간·class·style 을 문자열에서 걷음, `<pre>`/`<code>` 의 `language-*` 만 남김), `tsv.ts`(Excel 따옴표·CRLF/LF/CR·채우기·끝 빈 행·열 자르기, 모든 비지 않은 행에 탭일 때만 표), `wiki-paste.ts`(확장 `WikiPaste` — 공유 스키마 `wikiExtensions({ onPasteRefused })`, 기존 표 안은 `prosemirror-tables` `handlePaste`, Mod+Shift+V·코드 블록은 일반 텍스트, FR-355 한도 500 × 50 / 10,000 셀). `table-limits.ts` `fitsTableLimits`, `WikiEditor` 거부 알림(Mantine 알림 `role="alert"`, 숫자는 UI 언어 형식), i18n `wiki.editor.paste.*`. 의존성·계약·서버 main 변경 없음.
- 픽스처: 손으로 쓴 Excel(text/html + text/plain TSV)·웹 페이지 클립보드와 출처 README(`apps/web/tests/features/wiki/editor/paste/fixtures/`). 붙여넣은 문서 셋(`pasted-excel-html`·`pasted-excel-tsv`·`pasted-web-page-link`)을 공유 픽스처 뒤에 더함 — sha1 `6382abe1…` → `eaa75a59…`, 기존 문서 7개는 바이트 그대로(새 파일의 앞부분). 서버 검증기가 거부 없이 같은 정규형으로 왕복.
- 후속: R15(Excel 의 `<col width>`·`td width` → `colwidth` null 시험) · 격자 폭(붙여넣기가 50 열·500 행·10,000 셀을 스스로 막음 — 넘으면 알리고 문서 그대로) 닫음.
- 테스트(AC-372): `tests/features/wiki/editor/paste/` — `wiki-paste.test.ts` 18 · `tsv.test.ts` 7 · `clean-html.test.ts` 8, `schema-drift.test.ts` +1(붙여넣은 문서의 §3.5 범위), `WikiEditor.test.tsx` +1(거부 알림). 가드 깨뜨려 보기(모두 빨강 확인 후 되돌림 — 파일 비교 일치): 한도 판정 → 한도 테스트 4 · 기존 표 안 재측정과 채울 빈 셀 수 → 늘리기·들쭉날쭉 표 테스트 · TSV 판정(탭 없는 행) → TSV 판정·웹 페이지 테스트.
- 검증: web `gen:api`·`lint`·`typecheck` 0 · `npm run test` **1404 통과**(94 파일) · `npm run build` 0 — 위키 청크 `WikiPageScreen` **485.14 kB · gzip 153.92 kB**(W10 끝 480.54 · 152.09) · `./gradlew test --tests 'com.taskflow.wiki.*'` **223 통과**(19 클래스, 실패 0 — 공유 픽스처 문서 3개 추가분).
- 남은 것: 실제 Excel(Windows·macOS)·Google Sheets·LibreOffice 클립보드 확인과 E2E 의 합성 paste(AC-375)는 W14. Excel 의 `<![if supportMisalignedColumns]>` 크기 행은 모형에 없음(클립보드에 있는지 미확인 — README).
- **사이클 2(리뷰 R1–R7 반영)**: R1 `clean-html.ts` 선형화(따옴표 밖 묶음이 `<`·`>` 를 넘지 않음, dropped 요소는 끝 태그 한 번 찾기) — 이전 정리기와 출력 바이트 동일(픽스처 둘·930 KB Excel 모양), 약 1 MB 적대적 입력 8종 각 200 ms 안(실측 2–60 ms). R2 `handleDrop` 한도 거부·코드 블록 안 한도 먼저와 HTML 만 있는 클립보드를 글로. R3 `transformPasted`(`paste/pasted-attributes.ts`)가 조각의 모든 노드·마크 속성을 `normalise.ts` `nodeAttributes`·`markAttributes`(해석 규칙과 같은 값 함수, 제목 `level` 추가)로 다시 맞춤 — `data-pm-slice` 문맥의 `language: "EVIL lang"` → null. R4(Queen 결정) TSV 는 HTML 없음·스프레드시트 HTML·문단뿐인 조각일 때만, `<pre>` 코드는 코드 블록, VS Code 클립보드는 정규화한 언어의 코드 블록(TipTap CodeBlock 의 VS Code 처리기는 뺌). R5 시험, R6 백엔드 픽스처 이름 목록 +3(시험 코드), R7·R4 는 ADR-013 §3.10. 공유 픽스처 **변경 없음**(sha1 `eaa75a59…`).
  - 시험: `clean-html.test.ts` 18(+10) · `wiki-paste.test.ts` 32(+14 — R4·코드 블록·끌어 놓기·되돌리기 한 번·`data-pm-slice`) · `pasted-attributes.test.ts` 5(새). 가드 깨뜨려 보기(빨강 확인 후 되돌림 — 파일 비교 일치): R1 하위 조건부 주석 `[^\]]*` 복원 → 1 MB `<![if ` 76 s 빨강 · R2 `handleDrop`·코드 블록 처리 무력화 → 3 빨강 · R3 `transformPasted` 통과 → `data-pm-slice` 3 빨강.
  - 검증: web `gen:api`·`lint`·`typecheck` 0 · `npm run test` **1433 통과**(95 파일) · `npm run build` 0 — `WikiPageScreen` **488.47 kB · gzip 155.04 kB** · `./gradlew test --tests 'com.taskflow.wiki.*'` **223 통과**(19 클래스, 실패 0).

### 위키 카드 W10 — TipTap 편집기 핵심 (2026-11-28, `T-20261128-175648-e7b6`, 미커밋)
- 의존성: TipTap **3.35.1**(MIT, React 19.3 peer 충돌 없음) — 카드의 7개 + `extension-link`·`extension-list`·`extension-code-block`(starter-kit 이 이미 끌어오던 같은 버전, 스키마 `extend` 용 직접 의존) → D-002·D-126.
- 구현: `features/wiki/url-policy.ts`(서버 `WikiLinkPolicy` 와 같은 규칙·벡터), `features/wiki/editor/`(공유 스키마 `wiki-schema.ts`·정규화 `normalise.ts`·읽기 보기 `WikiContentView`(editable=false)·`WikiEditor`(도구 모음 APG 로빙·표 조작·링크 대화상자·Mod+S 저장·409 대화상자(초안 유지·최신 불러오기·초안 복사)·라우터 차단+`beforeunload`·크기 측정 90%/1 MiB·저장 404 안내)·`wiki-content.css`(Mantine 변수)), `WikiPageScreen` 통합, `useSaveWikiContent`, i18n `wiki.editor.*`.
- 어긋남 검사: 클라이언트 스키마 = ADR-013 §3.5 표, 공유 픽스처 `apps/api/src/test/resources/wiki/schema-drift-fixture.json`(웹 테스트가 `UPDATE_WIKI_FIXTURE=1` 로 만들고 평소에는 같음을 확인) 을 서버 검증기가 거부 없이 같은 정규형으로 왕복(`com.taskflow.wiki.WikiSchemaFixtureRoundTripTest`) — **서버 변경 없음**, §3.5 PROVISIONAL 해제. TipTap 차이(Link `title`·셀 `align`·기본 속성 해석 `fromString`)는 클라이언트 스키마가 맞춘다(ADR-013 §3.5 "W10 확인").
- 번들(`npm run build`, 2026-11-28): TipTap·ProseMirror 는 지연 청크 `WikiPageScreen` 에만 — **477.31 kB · gzip 150.97 kB**(CSS 2.63 kB · gzip 0.80 kB). 진입 쪽 증가는 i18n 문자열(공유 청크 `api-*` — wiki.json gzip ko 1.9→3.1 KB·en 1.7→2.7 KB, 약 2.2 KB, 기준 빌드는 다시 재지 않은 추정).
- 검증: web `gen:api`·`lint`·`typecheck` 0 · `npm run test` **1344 통과**(88 파일) · `npm run build` 0 · `./gradlew test --tests 'com.taskflow.wiki.*'` **220 통과**(19 클래스, 실패 0).
- 남은 것: 계약 `WikiDocument`·`WikiNode` 설명의 "PROVISIONAL" 문구(계약은 이 카드 범위 밖 — Queen), E2E 는 W14.

### 위키 카드 W7 — 위키 파일 다섯 오퍼레이션 (2026-11-28, `T-20261128-071324-5e0e`, 미커밋)
- 구현: attachment `WikiFileService`(저장·목록·자리·열기·소프트 삭제 MANDATORY·묶음 영구 삭제 MANDATORY)·`WikiPageFileTarget`·`WikiFileViews`·도메인 `WikiFile`, Task·댓글·위키가 함께 쓰는 `AttachmentFiles`(`AttachmentService` 에서 뽑음)·`shared.presentation.web.FileContentResponses`(응답 헤더), wiki `WikiPageFileService`·`WikiFileController`, 영구 삭제 파일 단계 `WikiFilePurgeCleanup`(W5 의 `PendingWikiPurgeFileCleanup` 삭제), `MultipartGateFilter` 업로드 세 경로, `ActiveStorageKeys` = `attachments` ∪ `wiki_files`(`activeAmong`·`hasAnyRow`), 감사 `WIKI_FILE_DELETED`(대상 `WIKI_FILE`). 계약 다섯 오퍼레이션 `implemented` — 위키 15개 모두 implemented.
- Queen 결정: 위키 파일은 워크스페이스 첨부 용량(D-092)에 Task·댓글 첨부와 **한 용량**(ADR-013 §3.8·D-125·README §4.1·§19 닫음). 업로드의 첫 행 잠금 = 워크스페이스 행 배타(L3a), 그다음 페이지 행.
- 테스트: `WikiFileApiIntegrationTest` 7(계약 모양·목록 순서·헤더·형식/이름 Task 첨부 대조·404 동일 본문·다른 워크스페이스 ID·휴지통 페이지·삭제 권한 403/204·감사·CSRF) · `WikiFileUploadHttpIntegrationTest` 3(실제 HTTP — 20 MB 201/+1 413·D-052 순서(README §2.2 와 일치)·`_csrf` 필드 403) · `WikiFileLimitIntegrationTest` 3(페이지당 100·한 용량·이동 뒤 업로드 교착 없음 LockWaits) · `WikiFilePurgeIntegrationTest` 2(AC-367 — 행 삭제·커밋 뒤 블롭 삭제·강제 롤백이면 둘 다 남음) · `AttachmentOrphanCleanupIntegrationTest` +1·브레이크 확장(AC-366 — 살아 있는 위키 파일 유지·고아 삭제·`hasAnyRow` 가 `wiki_files` 를 셈) · `WriteRateLimitIntegrationTest` +1(한 한도). W6 리뷰 R2(`WikiLinkPolicy.comparablePath` — 연속 `/`·`;` 매개변수·디코드된 `\` 정규화 후 접두 판정, 벡터 17)·R3·R4·R5 반영.
- 가드 깨뜨려 보기(한 번에 깨고 19 테스트 중 6 빨강 확인 후 되돌림 — 파일 해시 일치): 삭제 역할 판정 → 삭제 권한 테스트 · 내려받기/미리보기의 워크스페이스 판정 → 404 테스트 둘 · `ActiveStorageKeys` 의 `UNION` → AC-366 · CSRF 헤더 전용 처리기 → 실제 HTTP `_csrf` 테스트(MockMvc 테스트는 multipart 텍스트 파트를 파라미터로 만들지 않아 녹색 — Javadoc 에 기록) · (추가) 업로드 잠금 순서 뒤집기 → 업로드 500(1213).
- 검증: `./gradlew test` **2652 테스트 통과**(283 클래스, 실패·오류·건너뜀 0) · redocly lint 0 · web `npm ci`·`gen:api`·`typecheck` 0 · `npm run test` **1126 통과**(79 파일).

## 단계 게이트 판정 근거
### Phase 0
| 기준(원본 §11) | 근거 |
|---|---|
| 기존 작업 보존 | 빈 디렉터리에서 시작(`repository-assessment.md`) |
| 핵심 요구사항·범위 문서화 | `docs/requirements/*` — FR 150(유효 149)·NFR 67·SCR 17·US 79(유효 78)·AC 207(유효 206), 추적표 4종 |
| 의존성·미확정 사항 기록 | 결정 로그 D-001~D-052, ADR-001~012(ADR-009 간트 UI 만 Proposed), 이 문서의 위험 목록 |
| 다음 작업이 명확 | `implementation-plan.md` Phase 2 윤곽·E2E 도입 단계 |
| 문서 간 일관성(P0-T07) | 반증 검토 A(데이터·계약)·B(요구사항·ADR·테스트): CRITICAL 3·MAJOR 25 → P0-T08 로 전부 수정. Queen 재검증(2026-10-25): 요구사항 검사 4종 0건, 테스트 전략 검사 5종 0건, ADR 검사(옛 이름 0·상태 220곳 불일치 0·모듈 간선 42 = 코드), 검토자 A 스크립트 재실행(enum↔CHECK 14쌍 일치, 남은 출력은 의도된 차이·스크립트 오탐), 옛 오류 코드 이름 잔존 = 대응표·결정 기록뿐 |

### Phase 1 (구현 계획 §4 게이트 목록)
| # | 항목 | 결과 (Queen 직접 실행) |
|---|---|---|
| 1 | compose healthy + DB 설정 | mariadb 12.3.3·mailpit v1.32.0 healthy, utf8mb4·uca1400·`+00:00`·READ-COMMITTED |
| 2 | `./gradlew build` 전체 녹색 | **269 테스트 통과**(마이그레이션 69, ArchUnit AR-01~15 19규칙, 계약 드리프트·보안 교차·Problem 계약 적합성 포함), 실패 0·건너뜀 0 |
| 3 | compose DB 에 Flyway 적용 | `bootRun` 시 V1~V9 적용, `flyway_schema_history` 9행 성공, 테이블 34 |
| 4 | 프런트 4명령 + E2E | `npm ci` 0, lint 0, typecheck 0, **test 58 통과**, build 성공, e2e 스모크 1 통과 |
| 5 | 실제 배선 | `/actuator/health` UP(db 포함), Vite 5173 프록시 경유 무인증 `GET /api/v1/projects` → 401 problem+json(9필드), CSRF 없는 POST → 403 `CSRF_INVALID` |
| 6 | 명령 문서화 | README·CLAUDE.md 의 명령을 실행한 것만 "검증됨" |
| 7 | CI | `.github/workflows/ci.yml` 3잡, actionlint 1.7.12 오류 0 — **GitHub 미실행**(원격 없음) |
| 8 | 환경 변수 템플릿 | `deploy/env/taskflow.env.example`(D-056 — 루트 `.env.example` 은 사용자 전역 거부 규칙 때문에 에이전트가 못 만듦), compose 기본 렌더링과 동일 실측 |

## 완료 작업 요약
| 작업 | 결과 |
|---|---|
| P0-T01 | 저장소 점검·운영 체계(CLAUDE.md, 에이전트 8종, 결정 로그, 구현 계획) |
| P0-T02~T06 | 요구사항 3종, 아키텍처 개요 + ADR 12, ERD·스키마 명세(34 테이블, MariaDB 실측 169 사례), OpenAPI 3.1.1 계약(88 오퍼레이션 = 원본 48 + 추가 40, ErrorCode 54, 모두 `planned`), 테스트 전략 |
| P0-T07·T08 | 반증 검토 2건 → 결정 D-047~D-052 → 문서 5종 수정 |
| P1-T01 | 백엔드 골격(Boot 4.1.2·JDK 21 toolchain·Testcontainers 2.0.5, problem+json·traceId·헤더 전용 CSRF·denyAll, UUIDv7, 시간 왕복) |
| P1-T02 | Flyway V1~V9 + 마이그레이션·제약 부정 테스트(INV-01~43) |
| P1-T03 | 프런트 골격(라우트 18종 자리 표시, Mantine 9·i18n ko/en·Router 8·Query, openapi-fetch + CSRF·problem 미들웨어) |
| P1-T04 | compose·CI·README 초안·`.dockerignore` |
| P1-T06 | 백엔드 계약 동기화(ErrorCode 54·FieldErrorCode 매핑·알 수 없는 필드 400·UUID 엄격·READ COMMITTED·1020→409·Asia/Seoul 테스트 JVM·ArchUnit AR-01~15) |
| P1-T05 | 통합 검증(위 표), 프런트 E2E 설정 보정(G-01~G-03), 스킬 4종, CONTRIBUTING, README·CLAUDE.md 명령 갱신, V5 리스트 정렬 인덱스(D-051) |

## 다음 작업 (Phase 8 — 안정화·배포 준비)
1. ✅ **Phase 8 카드화**(2026-11-07 — `taskflow-plan` 스킬, `implementation-plan.md` §5G, D-091). 원본 §11 Phase 8 + 아래 인계 목록 + security-review 의 Phase 8 미룸 항목을 모두 카드에 배치했다(아래 대응표).
   - ✅ **사용자 결정**(2026-11-18 "넷 다 권고안으로 진행해주세요" — D-110): **D-092** Option 2 를 줄인 안(프로젝트 생성 리밋만 → P8-T02, P8-T03 닫음) · **D-093** 최소안(댓글·업로드·Task 생성·프로젝트 생성 리밋, 워크스페이스당 첨부 2 GiB, 기존 오류 코드 재사용, 알림 묶기 없음 → P8-T02) · **D-097** A(검증 모드만 → P8-FIX-B2 ⑤) · **D-100** A(운영만 `__Host-` → P8-T26). ⏸ 남은 것: **P8-D03 / D-094**(작업자 커밋 방식 — 형식상 Proposed, 기본값 B 로 진행).
   - ✅ **1차 완료**(2026-11-08 — 사용자 승인 "1차 작업 시작하세요"): P8-T07 ∥ P8-T11 ∥ P8-T14 → main `906db1a`(D-095, 아래 "Phase 8 진행 기록" 2).
   - ✅ **2차 완료**(2026-11-08 — 사용자 승인 "네 시작해주세요"): P8-FIX-B1 ∥ P8-T10 ∥ P8-T04 → main `570d34e`(D-096, 아래 "Phase 8 진행 기록" 3).
   - ✅ **3차 완료**(2026-11-08 — 사용자 승인 "네. 시작해주세요", 차수 중 P8-FIX-B3 추가 — 사용자 결정 "이번 차수에 바로"): P8-T05 ∥ P8-T08 ∥ P8-T20 1단계 + P8-FIX-B3 → main `f5f4865`(D-098, 아래 "Phase 8 진행 기록" 4).
   - ✅ **4차 완료**(2026-11-08 — 사용자 승인 "지금 바로 4차 진행해줘."): P8-T25 ∥ P8-T09 1단계 ∥ P8-T06 → main `1302297`(D-099, 아래 "Phase 8 진행 기록" 5). V10 은 채택하지 않음(Queen — P8-T09 3단계 생략).
   - ✅ **5차 완료**(2026-11-09 — 사용자 승인 "네. 5차 작업 시작해주세요."): P8-T15 ∥ P8-T23 → main `832bd2a`(D-101, 아래 "Phase 8 진행 기록" 6). 새 카드 P8-FIX-B4(테스트 위생 — T23 빈칸).
   - ✅ **6차 완료**(2026-11-10 — 사용자 승인 "6차 작업 시작해주세요"): P8-T21 ∥ P8-FIX-B2(⑤ 제외) ∥ P8-T17 → main `8c48a31`(D-102, 아래 "Phase 8 진행 기록" 7). 새 카드 P8-FIX-B5(6차 리뷰 후속).
   - ✅ **7차 완료**(2026-11-10 — 사용자 승인 "7차 작업 시작해주세요."): P8-T13 1단계 ∥ P8-FIX-B4 ∥ P8-FIX-B5 → main `b87b1a2`(D-103, 아래 "Phase 8 진행 기록" 8). **Firefox·WebKit 내려받기는 승인 질문에 답이 없어 하지 않음 → 스모크 실행 미검증.** 새 카드 P8-FIX-B6(7차 리뷰 후속).
   - ✅ **8차 완료**(2026-11-13 — 사용자 승인 "네. 8차 작업 진행해주세요.", 주간 사용량 한도로 11-10 → 11-13 멈춘 뒤 "다시 작업 재개해줘."): P8-T12 ∥ P8-T16 1단계 ∥ P8-FIX-B6 → main `a8752dd`(D-104, 아래 "Phase 8 진행 기록" 9). 화면 점검 결함 6건 → 새 카드 P8-FIX-F1·F2, FIX-B6 리뷰 R2 medium → P8-FIX-B7.
   - ✅ **9차 완료**(2026-11-14 — 사용자 승인 "9차 작업 진행해줘"): P8-FIX-B7 ∥ P8-FIX-F1 ∥ P8-T22 → main `535a814`(D-105, 아래 "Phase 8 진행 기록" 10). 새 결함 DEF-20261114-01 → P8-FIX-F2 ④, 리뷰 후속 → P8-FIX-B8·F3.
   - ✅ **10차 완료**(2026-11-16 — 사용자 승인 "10차 진행해주세요", 마무리 "권장하는 방향으로 작업 진행해주세요"): P8-FIX-F2 ∥ P8-FIX-B8 ∥ P8-T01 → main `31f9d53`(D-106, 아래 "Phase 8 진행 기록" 11). 화면 점검 결함 모두 해결, 압축 CPU 비용은 알고 받아들인 위험, 리뷰 후속 → P8-FIX-B9·F4.
   - ✅ **11차 완료**(2026-11-17 — 사용자 승인 "11차 작업 시작해주세요"): P8-FIX-F3 ∥ P8-FIX-B9 ∥ P8-T18 → main `815fa79`(D-107, 아래 "Phase 8 진행 기록" 12). 라우트 포커스 규칙 다듬기(NFR-083)·E2E 125, 대댓글 예산 테스트는 공용 컨텍스트, 릴리스 체크리스트 초안. 새 결함 후보 DEF-20261116-01·리뷰 후속 → P8-FIX-F4 ⑧⑨.
   - ✅ **12차 완료**(2026-11-17 — 사용자 승인 "12치 작업 시작해주세요", 마무리 "2번 마무리을 진행해주세요"): P8-FIX-F4 단독 → main `5a8574d`(D-108, 아래 "Phase 8 진행 기록" 13). 1280 경계 포커스·열린 내비 Esc·보조 터치 대상·비밀번호 칸 46px·간트 보조 click·라우트 포커스 입력 판정, E2E 131. DEF-20261116-01 은 원인 추정·테스트 쪽 고정(남은 Mantine 경쟁은 열린 항목), 리뷰 후속 → P8-FIX-F5.
   - ✅ **13차 완료**(2026-11-18 — 사용자 승인 "13차 작업 시작해줘.", 마무리 "마무리해주세요"): P8-FIX-F5 단독 → main `5750e4a`(D-109, 아래 "Phase 8 진행 기록" 14). Mantine 날짜 입력 Tab 경쟁의 앱 쪽 방어(강제 경쟁 E2E — 방어 없이 빨강·함께 초록)·재설정 토큰 소비 빈틈·Esc 예외 주석과 단위 경우, E2E 133. 간트 막대의 스크린 리더 누름은 실기기 미검증(사용자 확인 대기), 리뷰 후속 → P8-FIX-F6.
   - ✅ **14차 완료**(2026-11-18 — 사용자 승인 "14차 작업 진행해주세요.", 마무리 "예, 마무리 진행"): P8-FIX-F6 단독 → main `25aada7`(D-110, 아래 "Phase 8 진행 기록" 15). 방어 모듈 주석을 코드 그대로(둘째 한계의 알려진 경우 — 서버 오류의 포커스)·되돌림 조건 단위 경우 둘(가드)·간트 막대 실기기 미검증 그대로, 앱 동작 변화 없음, E2E 133. 리뷰 후속 → P8-FIX-F7.
   - ✅ **15차 완료**(2026-11-18 — 사용자 승인 "15차 작업 시작해주세요.", 마무리 "예, 마무리 진행"): P8-T26 ∥ P8-FIX-F7 → main `c36d39a`(D-111, 아래 "Phase 8 진행 기록" 16). 운영 쿠키 `__Host-TASKFLOW_SESSION`·`__Host-XSRF-TOKEN`(덮으면 기동 거부, 웹은 이름을 배움, 첫 배포 때 한 번 로그아웃)·방어 주석 문구, E2E 133, Queen 풀스택 확인(실제 브라우저로 `__Host-` 로그인). 리뷰 후속 → P8-FIX-B10·P8-FIX-B2 ⑫~⑭.
   - ✅ **16차 완료**(2026-11-18~19 — 사용자 승인 "16차 작업 시작해주세요", 마무리 "예, 마무리 진행"): P8-T02 ∥ P8-FIX-B2 ⑤ ∥ P8-FIX-B10 → main `6fbfae0`(D-112, 아래 "Phase 8 진행 기록" 17). 사용자별 쓰기 한도 넷·워크스페이스 첨부 용량 2 GiB·prod `sslMode` 검증 모드만·쿠키 이름 고정 우회 닫기·`__Host-` 지우는 줄 단언, E2E 133. 남은 위험 D-112(운영 DB URL 덮어쓰기·덧붙이기 — 운영자가 하지 않는다). 리뷰 후속 → P8-FIX-B11.
   - ✅ **17차 완료**(2026-11-19~20 — 사용자 승인 "네. 17차 작업 시작해주세요", 마무리 "예, 마무리 진행"): P8-T20 2단계 ∥ P8-T09 2단계 ∥ P8-FIX-B11 → main `0b3cee8`(D-113, 아래 "Phase 8 진행 기록" 18). 반증 보안 검토 — CRITICAL·HIGH 0, 새 결함 P8-S-07 LOW · 성능 재측정 — NFR 통과, 새 결함 DEF-20261120-01, 토큰 보존량 최악 3.29 MB/요청(상한 유지) · prod DB 변수 모양 검사(덧붙이기·주소별 sslMode 닫음), E2E 133. 새 카드 P8-FIX-B12(D-052 변경 승인 필요)·P8-FIX-B13.
   - ✅ **18차 완료**(2026-11-20~21 — 사용자 승인 "18차 작업 시작해줘. 변경도 함께 승인할게", 마무리 "예, 마무리 진행"): P8-FIX-B12 ∥ P8-FIX-B13 ∥ P8-T16 2단계 ∥ P8-T19 → main `3ea4954`(D-114, 아래 "Phase 8 진행 기록" 19). 업로드 경로 밖 multipart 415(D-052 변경), 개수 문장 계획 고정, CI OSV 커버리지·이미지 잡(원격 미실행), 릴리스 점검 스킬, E2E 133. 새 카드 P8-FIX-B14.
   - ✅ **19차 완료**(2026-11-21 — 사용자 승인 "19차 작업을 시작해주세요", 마무리 "예, 마무리 진행"): P8-T18 최종본 ∥ P8-FIX-B14 → main `68347ca`(D-115, 아래 "Phase 8 진행 기록" 20). 릴리스 체크리스트 최종본(L1~L41), 18차 리뷰 후속(동작 변화 없음), E2E 133.
   - ✅ **20차 완료 — Phase 8 게이트 통과**(2026-11-21 — 사용자 승인 "20차 작업 시작해주세요"): P8-T24 → main `060b805` 기준(D-116, 아래 "Phase 8 진행 기록" 21·"Phase 8 게이트" 표). 미실행·미검증 G10·G15·E4·C6(한계 L14·L4·L21), P8-T13 2단계 연기.
   - ✅ **사용자 결정 여덟**(2026-11-22 — D-117): 태그 `v1.0.0-rc.1`(이 기록 커밋) · GitHub 공개 저장소 `xgeekover/TaskFlow` 에 main(커밋 메일만 noreply 로 바꾼 사본 — 해시는 로컬과 다름) · 브라우저는 Chromium 만 · D-094 = B · 보존 기간은 배포 환경 때 · Docker·`jf/*` 브랜치 정리 · 후속 차수.
   - ✅ **공개 저장소**(D-117·D-118): `xgeekover/TaskFlow` — main·`v1.0.0-rc.1`(공개 사본 — 커밋 메일만 noreply, 해시는 로컬과 다르다; 로컬 저장소에는 원격을 두지 않는다). 첫 원격 CI: web·contract·api·image 녹색, **e2e 2 실패**(DEF-20261122-01) → 2차 모두 녹색(D-120).
   - ✅ **21차 완료**(2026-11-22 — D-119): P8-FIX-F8(DEF-20261122-01) ∥ P8-FIX-B15 ∥ P8-T27 → main `4548d5b` + 이 문서 커밋. 풀스택 E2E 가 새 nginx 를 거쳐 133 통과(429 0).
   - ✅ **v1.0.0**(2026-11-22 — D-120): 원격 CI 2차 run 45013630852 잡 5개 녹색(e2e 133) → 태그 `v1.0.0`(로컬 `9a4b57e` · 공개 `446b7ea`) · 라이선스 MIT · GitHub Release.
   - ▶ **다음**: 사용자 결정(2026-11-22) — **여기서 멈춤(유지보수)**. 후속 후보(D-119)·남은 한계(release-checklist (g))는 기록만. 운영 준비(HTTPS 앞단·Linux 호스트·SMTP·보존 기간)는 배포 대상이 정해질 때, 새 기능은 요구사항부터.
   - ✅ **v1.0.0 뒤 첫 변경 — 다크 기본 테마**(2026-11-23 — D-121, 사용자 요청): 우측 상단 테마 메뉴(다크·라이트·시스템, 이 브라우저에만 저장), 다크 명도 대비 감사(간트 포함), 576px 미만 머리글은 언어 선택을 숨김(사용자 결정). 팩토리 태스크 `T-20261123-201927-1bd1` 게이트 통과(백엔드 2431 · vitest 1086 · E2E 143 = ko 71 + en 72) → main `4c76293`. 리뷰 낮음 3(R1 저장소가 막혔을 때 인라인 스크립트의 기본값, R2 대비 수치 반올림 통일, R3 좁은 화면 설정 페이지 언어 바꾸기 E2E)·정보 4 는 후속 후보. 공개 저장소에는 올리지 않았다(v1.0.0 그대로).
   - ✅ **내부망 임시 배포**(2026-11-23, 사용자 결정): 공용 서버 `http://192.168.0.71:8083`, HTTP 전용 외부 프로필 `lan`(쿠키만 평문 HTTP 용, 코드 변경 없음), 메일·백업 없음. 기록은 팩토리 `runtime/reports/taskflow-deploy-lan-20261123/`. 정식 운영은 HTTPS 앞단과 prod 프로필로 되돌린다.
   - ✅ **브랜드 로고**(2026-11-24 — D-122, 사용자 요청·선택): 시안 A(오른쪽 아래로 이어지는 간트 막대 3개, 마지막 막대만 `--tf-brand`)를 로그인 뒤 머리글의 이름 옆과 인증 화면(배치 1 — 카드 위 가운데 마크·이름·한 줄 소개)에 두고, 파비콘을 같은 모양의 타일로 바꿨다. 인증 화면 Tab 순서는 언어 → 테마 → TaskFlow. 팩토리 태스크 `T-20261124-071847-4ff1` 게이트 통과(백엔드 2431 · vitest 1125 · E2E 143 = ko 71 + en 72) → main `ee960f9`. 리뷰 낮음 3(R1 머리글 반응형 크기가 홈 링크 안에 `<style>` 을 넣음, R2 인증 화면 색 사용을 고정하는 테스트, R3 “이 배경에 링크 없음” 문구)·정보 2 는 후속 후보. 공개 저장소에는 올리지 않았다.
   - ⏸ 사용자 결정 추가: 운영 로그 **보존 기간**(P8-T05 정책 초안 — P8-T17 문서 전에), Docker 정리(dangling 익명 볼륨 4개 — `b0fba58c…`·`b7e52614…` 는 P8-T15 cycle 1 의 것, `210b984f…`·`750b2222…` 는 출처 불명 · 검증 이미지 `taskflow-{api,web}:{local,p8-t15,p8-t14,main-dc49e8d}`) — D-101 · **로그·백업 보존 기간, 백업 주기·보관 위치**(P8-T17 문서에 결정 대기로 둠) · T17 리허설 덤프·tar(팩토리 증거 폴더, 0700/0600 — 일회용 계정 해시) — D-102 · **Playwright Firefox·WebKit 내려받기**(7차에 물었으나 답 없음 — 스모크 미검증) · jf/* 브랜치(1~9차 — 지울지) · 복구 검증 스크립트를 저장소 도구로 둘지 — D-103 · **commons-lang3 3.16.0 카드**(빌드 스크립트 클래스패스의 MODERATE GHSA-j288-q9x7-2f5v — CI 는 경고만, 카드로 올릴지) — D-104.
   - 별도 승인이 필요한 것(해당 카드 때): Playwright Firefox·WebKit 내려받기(P8-T13), 3번째 동시 작업자(팩토리 훅이 묻는다), 계약 변경(T01·T02·T03), 새 마이그레이션 번호(T02·T03·T09), V10 채택(T09 3단계).
2. Phase 8 로 넘긴 것 → 카드 대응:
   - 첨부 용량 상한·업로드/쓰기 레이트 리밋·댓글 스팸 → 알림 폭주 → **P8-T02**(D-093 최소안 — D-110) · 응답 압축·바이트 상한 → **P8-T01** · 운영 DB TLS → **P8-T04** · 운영 로깅 정책·CR/LF 이스케이프 → **P8-T05** · 고아 첨부 파일 청소(P2) → **P8-T22**
   - 대시보드 접근 프로젝트 수 비용(P7-S-04) → **P8-D01**(D-092 — 생성 리밋은 P8-T02, P8-T03 닫음 — D-110) · 보드 2,000 카드 렌더(F-1) → **P8-T10** · Q12·마감 작업 26문장·`getProjectDashboard` 이중 계산 → **P8-T08** · V10 재검토 → **P8-T09** · `PagePlaceholder`·`placeholder.*`·`isIsoDate` 0000~0999 → **P8-T11** · 경로 세그먼트 인코딩 problem 형식 → **P8-T07** · Firefox·WebKit E2E → **P8-T13** · 세션 쿠키 심기(D-012a) → **P8-T06**
   - (security-review 의 Phase 8 후보) JSON 본문 상한·CORP·중복 키·`users.findById` 의 `password_hash` 읽기 → **P8-T21**(범위는 P8-T20 1단계 판정) · 응답 시간 오라클·디코드 폭탄·slowloris·의존성(개발 `minimatch`)·다중 인스턴스 → **P8-T20**
   - (원본 §11 Phase 8) 전체 회귀 → **P8-T24** · 보안 검토 → **P8-T20** · 성능 → **P8-T09** · 오류·빈 상태·ko/en 전체 화면 → **P8-T12** · 컨테이너 → **P8-T14** · compose 풀스택·신규 설치 → **P8-T15** · CI → **P8-T16** · 설치·운영·백업 문서 → **P8-T17** · 릴리스 체크리스트 → **P8-T18** · E2E-12·13 → **P8-T13** · 스킬 `taskflow-release-check` → **P8-T19** · 추적성·오류 코드 커버리지 → **P8-T23**
   - 원래 인계 문장(2026-11-07 Phase 7 게이트 시점 — 기록으로 남긴다):
   - (Phase 6 — D-078·D-080) 사용자·워크스페이스 첨부 용량 상한·업로드/쓰기 레이트 리밋(댓글 스팸 → 알림 폭주 포함), 응답 압축·바이트 단위 응답 상한(댓글 목록 최악 ≈ 20 MB, 보드 1.88 MB·타임라인 2.21 MB), 운영 DB TLS(`sslMode`), 운영 로깅 정책, 고아 첨부 파일 청소(P2).
   - (Phase 7 — D-085~D-090) **대시보드 접근 프로젝트 수 비용**(P7-S-04 — 범위를 SQL 로 옮기기 또는 프로젝트 생성 레이트 리밋·워크스페이스당 상한 — 제품 결정 필요, 같은 워크스페이스 일반 구성원도 느려지는 `ACCESSIBLE` 조각), **로그 CR/LF 이스케이프**(P7-S-01 후속), **보드 2,000 카드 실제 브라우저 렌더**(F-1 — 카드 메뉴 지연 생성 후 `npm run e2e:render` 로 비교), 리스트 기본 정렬 계획(Q12), V10 덮는 인덱스 재검토(쓰기 비용과 함께 — D-087), 마감 작업 고정 26문장 축소(카테고리별 `(due_date, id)` 키셋), `getProjectDashboard` 의 상태별 수 이중 계산(약 1 ms — D-090), 쓰이지 않게 된 `PagePlaceholder`·`placeholder.*` 정리(D-082), 프런트 `isIsoDate` 의 0000~0999 년 앞단 거르기(D-089), 경로 세그먼트 인코딩 오류의 problem 형식(D-089), Firefox·WebKit E2E.
3. 정리: ✅ 남아 있던 worktree 두 개(P6-FIX-B1·P7-T03 2단계 — 커밋은 모두 main 에 동등 패치)를 잠금이 풀린 뒤 지웠다(2026-11-07). 지금 worktree 는 main 하나.

## Phase 8 진행 기록 (카드: `implementation-plan.md` §5G)
1. ✅ **Phase 8 카드화**(2026-11-07, Queen = JARVIS Dev Factory 세션 — 작업자 0, worktree 0). 착수 전 점검: 저장소 main·HEAD `5f0b4c8`·작업 트리 깨끗·worktree 는 main 하나·브랜치 main 하나·stash 없음, 팩토리 열린 task 0·슬롯 0·잠금 0. 읽은 정본: CLAUDE.md → decision-log(D-078·D-080·D-083~D-090 외) → implementation-plan §5·§5F → 이 문서("다음 작업"·"미해결 위험·이슈") → 원본 요구사항(vault `99_Projects/TaskFlow/TaskFlow - project-prompt.md` — 읽기만, §11 Phase 8·§12 E2E 13·§13·§14·§15) → testing-strategy §5.3·§5.4·§13.8.1·§13.9·§13.10 → security-review Phase 2~7 의 남은 위험·Phase 8 미룸 항목 → `taskflow-plan` 스킬. 계약 `x-taskflow-phase: 8` 0개.
   - 결과: 결정 카드 P8-D01~D03, 실행 카드 P8-T01~T24(11항목 + 진행 메모·커밋·위험·병렬·E2E 독점), 공통 규칙 C-1~C-9, 파일 직렬화 묶음, 순서·병렬 표, Phase 8 게이트. 결정 D-091(Accepted — 계획 구조), D-092·D-093·D-094(Proposed — 사용자 결정 대기).
   - 카드 ↔ 팩토리 task 대응: P8-T07 = `T-20261107-223603-8b0e` · P8-T11 = `T-20261107-223603-b5b8` · P8-T14 = `T-20261107-223603-39c5` (보고서 `JARVIS-Dev-Factory/runtime/reports/<T>/REPORT.md`)
   - 확인한 사실(카드 근거): 컨테이너 Dockerfile·nginx 설정 없음(D-003 에 웹 8088 만 예약), `docs/development/release-checklist.md`·`e2e-13-english-main-flow.spec.ts` 없음, `PagePlaceholder` import 0, `isIsoDate` = `apps/web/src/lib/form-values.ts`, `ACCESSIBLE`·`VIEWER_FROM` = `project/infrastructure/persistence/JdbcProjectRepository.java`, CSRF 토큰 마스킹 없음(압축 BREACH 검토 대상), Playwright 프로젝트는 `ko`·`en`(`grep: /@en\b/`) 둘뿐.

2. ✅ **1차**(2026-11-07 22:36 배정 → 2026-11-08 08:14 Queen 재검증, 팩토리 동시 작업자 최대 3, worktree `JARVIS-Dev-Factory/runtime/worktrees/taskflow/<T>`, 커밋 방식 D-094 기본값 B — 작업자 커밋 10개 모두 사람 승인):

   | 카드 | 팩토리 task · 트랙 | 경로 | main |
   |---|---|---|---|
   | P8-T11 프런트 정리 | `T-…-b5b8` · simple | developer → `factory.py test` PASS → reviewer APPROVE(low 2) → Queen 통합 → 게이트 8/8(E2E 30/30) | `606ca0c`·`552bf59`·`24f12df` |
   | P8-T14 컨테이너 이미지 | `T-…-39c5` · standard | planner → developer(AC 18) → tester PASS(독립 재현) → reviewer APPROVE(low 3·info 5) → integrator READY → 게이트 8/8(E2E 30/30) | `aa0dd8b`·`dc49e8d` |
   | P8-T07 경로 인코딩 problem 형식 | `T-…-8b0e` · simple | developer → 리뷰 REQUEST_CHANGES(R1 high charset → 500) → 재작업 → 리뷰 REQUEST_CHANGES(N1 high 로캘 11개) → 재작업 → 리뷰 APPROVE → 게이트 8/8(백엔드 새 실행 2149·E2E 30/30) | `ec7012c`..`906db1a` |

   - **Queen 재검증**(main `906db1a`): 백엔드 `./gradlew clean build` 2149 통과(212 스위트, 실패·건너뜀 0), FE lint 0·typecheck 0·test 868(70 파일)·build, `CI=1 npm run e2e` 30/30(teardown 0 in taskflow), 두 이미지 빌드·비루트·fail-fast, 가드 3곳 빨강 → 원복(sha1). 결정·판단은 D-095.
   - 새 카드: **P8-FIX-B1**(로캘 10개 초과 → 비로그인 500, 기존 결함 MEDIUM) · **P8-T25**(nginx 뒤 IP 레이트 리밋 공유 — P8-T15 전). 다른 카드로 넘긴 입력은 D-095.
   - 정리: worktree 3개 제거(브랜치 `jf/T-20261107-223603-{8b0e,b5b8,39c5}` 은 남김 — 지울지는 사용자), 스크래치의 일회용 자격 증명 삭제, `p8t14-*` 컨테이너·네트워크 0. 이미지 `taskflow-api:p8-t14`·`taskflow-web:p8-t14`·`*:main-dc49e8d` 와 기반 이미지 4개는 남아 있다.
   - 팩토리 쪽에서 드러난 것(팩토리 교훈 후보 — D-095 끝): SubagentHandback 보고의 캡처 누락, 긴 승인 대기 중 슬롯 만료, 부정 점검 exit 처리, 게이트의 Gradle UP-TO-DATE.

3. ✅ **2차**(2026-11-08 08:24 배정 → 10:27 Queen 재검증, 동시 작업자 최대 3, 셋 다 simple 트랙, 커밋 방식 D-094 기본값 B — 작업자 커밋 5개 모두 사람 승인):

   | 카드 | 팩토리 task | 경로 | main |
   |---|---|---|---|
   | P8-FIX-B1 로캘 10개 초과 → 500 | `T-20261108-082433-a3ab` | developer(빨강 재현 먼저) → `factory.py test` PASS → reviewer APPROVE(low 1·info 4) → Queen 통합 → 게이트 8/8(clean 뒤 새 실행 2158·E2E) | `13d9bbc`·`b196c69` |
   | P8-T10 보드 2,000 카드 렌더 | `T-20261108-082433-a2b6` | developer(측정 → 가설 확인 → 지연 생성) → test PASS → reviewer APPROVE(low 2·info 4) → 통합 → 게이트 8/8 | `2c2798c` |
   | P8-T04 운영 DB TLS | `T-20261108-082433-2d57` | developer(jar 로 옵션 확인 → 필수 변수 2개) → test PASS → reviewer APPROVE(medium 2·low 3·info 3) → 통합 → 게이트 8/8(2161·E2E) | `be6cff0`·`570d34e` |

   - **Queen 재검증**(main `570d34e`): 백엔드 `./gradlew clean build` 2170 통과(217 스위트, 실패·건너뜀 0), FE lint 0·typecheck 0·test 876(71 파일)·build, `CI=1 npm run e2e` 30/30(teardown 0 in taskflow), 가드 3곳 빨강 → 원복(sha1) → 녹색. T10 전후 렌더(Queen — 전/후 번갈아 4회 + main 1회): 응답 후 1,201~1,222 → 897~905 ms, 최장 작업 864~883 → 602~607 ms, 힙 155.3 → 90.9 MB, 메뉴 열기는 그대로. 결정·판단·측정 표는 D-096.
   - 동작 변화: 검증 오류 `fieldErrors[].message` 가 `Accept-Language` 를 따르지 않는다(ADR-007 준수 — 웹은 `code` 만 번역). 운영 이미지·배포는 이제 `TASKFLOW_DB_SSL_MODE`·`TASKFLOW_DB_SSL_CA` 가 필요하다(D-036 표).
   - 새로 연 것: **D-097**(Proposed — prod `sslMode` 허용 값) · **P8-FIX-B2**(2차 리뷰 후속 테스트 위생 + D-097 구현). 다른 카드로 넘긴 입력(T15·T17·T20·T12·T09·T16)은 D-096.
   - 정리: worktree 3개 제거(브랜치 `jf/T-20261108-082433-{a3ab,a2b6,2d57}` 은 남김 — 지울지는 사용자), 남은 테스트 컨테이너 0, E2E·렌더 포트 비어 있음.


4. ✅ **3차**(2026-11-08 10:36 배정 → 14:50 Queen 재검증, 셋 다 simple + 차수 중 P8-FIX-B3, 커밋 방식 D-094 기본값 B — 작업자 커밋 13개 모두 사람 승인):

   | 카드 | 팩토리 task | 경로 | main |
   |---|---|---|---|
   | P8-T05 운영 로깅 | `T-20261108-103657-b50e` | developer(BLOCKED — TLS 테스트가 JSON 로그를 새게 함 → Queen 범위 확장) → test PASS → reviewer APPROVE(low 5) → 게이트 8/8 | `4bee6ed`·`013765c`·`84df425` |
   | P8-FIX-B3 JSON 본문 상한(P8-S-01 HIGH) | `T-20261108-124142-42bf` | T20 이 찾음 → 사용자 "이번 차수에 바로" → developer(빨강 재현 → 상한 → nginx 1m → Queen 정정 2m) → reviewer APPROVE(low 2) → 게이트 8/8 | `7f726ca`·`1751b3b`·`4eded07` |
   | P8-T20 1단계 보안 기준선 | `T-20261108-103657-f179` | developer(HIGH 정지 → 이어받기) → reviewer APPROVE(medium 1 → 2단계) → 게이트 E2E-04 시간 초과(load 32) → 재게이트 8/8 | `d12ef78`·`19909da`·`263e443` |
   | P8-T08 백엔드 성능 | `T-20261108-103657-8efb` | developer(③① → ② BLOCKED → Queen 범위 확장 → 이어받기) → reviewer REQUEST_CHANGES(R1 — id 만 보는 키셋을 못 잡는 테스트) → 테스트 보강 → 새 reviewer APPROVE → 게이트 8/8 | `36a66a8`·`8a13d9f`·`edd3250`·`f5f4865` |

   - **Queen 재검증**(main `f5f4865`): 백엔드 `./gradlew clean build` 2199 통과(227 스위트, 실패·건너뜀 0), FE lint 0·typecheck 0·test 876·build, `CI=1 npm run e2e` 30/30(teardown 0 in taskflow), 가드 3곳 빨강 → 원복(sha1) → 녹색. 결정·판단은 D-098.
   - 동작 변화: prod 로그가 ECS JSON(stdout 한 줄 — `logging.file.*` 효과 없음), JSON 본문 상한 초과는 400 `MALFORMED_REQUEST`(nginx 뒤에서는 2m 초과 nginx 413), 마감 작업 읽기 문장 = 꽉 찬 청크 + 2.
   - 새로 정한 것: P8-T21 범위(②·③·⑤ 채택, ④ 아님), P8-FIX-B2 에 ⑥~⑨ 추가. 다른 카드로 넘긴 입력은 D-098.
   - 정리: worktree 4개 제거(브랜치 `jf/T-20261108-103657-{b50e,8efb,f179}`·`jf/T-20261108-124142-42bf` 는 남김 — 지울지는 사용자), T20 증거(프로브·가드 결과·OSV 요청/응답)는 `JARVIS-Dev-Factory/runtime/reports/T-20261108-103657-f179/evidence/`.

5. ✅ **4차**(2026-11-08 16:15 배정 → 20:2x Queen 재검증, 셋 다 simple, 커밋 방식 D-094 기본값 B — 작업자 커밋 6개 모두 사람 승인):

   | 카드 | 팩토리 task | 경로 | main |
   |---|---|---|---|
   | P8-T25 프록시 뒤 클라이언트 IP | `T-20261108-161533-1ad4` | developer(① nginx → BLOCKED — 필수 변수가 T04 TLS 테스트를 깨뜨림 → Queen 1안·한 줄 범위 확장 → ②) → test PASS → reviewer APPROVE(low 2·info 3 — 측정 창이라 리뷰어 Gradle 재실행은 게이트에 맡김) → 게이트 8/8(E2E 30/30) | `054f51c`·`46b2974` |
   | P8-T09 1단계 V10·토큰 상한 측정 | `T-20261108-161533-0020` | developer(측정 창 대기 중 턴 한도 → 새 작업자 이어받기, `MEASURING` 표시) → 실행 A·B 21/21 → reviewer APPROVE(low 3·info 3) → 게이트 8/8 | `ba74a47`·`f3d3f65` |
   | P8-T06 세션 쿠키 심기 방어 | `T-20261108-161533-bb24` | developer → reviewer REQUEST_CHANGES(R1 medium — 만료 머리 크기 무제한 → 502/500) → 바이트 상한 → 새 reviewer APPROVE(info 4 — 16가지 모양 실제 HTTP) → 게이트 8/8 | `b7b9432`·`1302297` |

   - **Queen 재검증**(main `1302297`): 백엔드 `./gradlew clean build` 2217 통과(231 스위트, 실패·건너뜀 0), FE lint 0·typecheck 0·test 876·build, `CI=1 npm run e2e` 30/30(teardown 0 in taskflow), `perfTest` 21/21(NFR-122 p95 ≤ 16.1 ms·NFR-123 ≤ 37.4 ms — V10 결정 그대로), 가드 2곳(T25 신뢰 대역 넓히기·T06 감지 끄기) 빨강 → 원복(sha1) → 녹색. 결정·판단은 D-099.
   - 동작 변화: prod 는 `TASKFLOW_TRUSTED_PROXIES`(CIDR 목록) 없이는 기동하지 않는다(D-036 표). 같은 이름의 세션·CSRF 쿠키가 둘 이상 오면 그 요청은 비로그인·CSRF 없음으로 처리되고 보낸 세션이 지워진다. V10 은 채택하지 않음(D-087 보류 유지).
   - 새로 연 것: **D-100**(Proposed — `__Host-` 접두사) · **P8-T26**(← D-100). 다른 카드로 넘긴 입력(T15·FIX-B2 ⑩⑪·T17·T21 ⑦·T09 2단계)은 D-099.
   - 정리: worktree 3개 제거(브랜치 `jf/T-20261108-161533-{1ad4,0020,bb24}` 는 남김 — 지울지는 사용자), 측정 표시 `MEASURING` 지움, 남은 테스트 컨테이너 0, E2E 포트 비어 있음. T09 증거: 작업자 실행 A·B `JARVIS-Dev-Factory/runtime/reports/T-20261108-161533-0020/evidence/run-A`·`run-B`, Queen 재측정 `…/evidence/queen-main-1302297/`.

6. ✅ **5차**(2026-11-08 20:58 배정 → 2026-11-09 09:20 Queen 재검증, 둘 다 simple, 커밋 방식 D-094 기본값 B — 작업자 커밋 7개 모두 사람 승인):

   | 카드 | 팩토리 task | 경로 | main |
   |---|---|---|---|
   | P8-T23 추적성·오류 코드 커버리지 | `T-20261108-205807-de9c` | developer(clean build·추출 스크립트 → 턴 한도) → 새 developer(이어받기 → 턴 한도) → 같은 developer 이어서 → test PASS → reviewer APPROVE(low 2·info 1 — 턴 한도 뒤 보고) → 게이트 8/8 | `c2e4b3e`·`7fc1f25`·`3f5d6ac` |
   | P8-T15 compose 풀스택 | `T-20261108-205807-ac3b` | developer(설계·TLS·신규 설치 → 턴 한도 → 같은 developer 이어서 — 커밋 승인 대기 30분 → 풀스택 E2E 29/30 → 30/30) → test PASS → reviewer REQUEST_CHANGES(R1 medium — 익명 볼륨 잔여) → 새 developer(tmpfs·`rm -v`·트랩) → 새 reviewer APPROVE → 게이트 8/8 | `3aede5a`·`0cc296a`·`77b6334`·`832bd2a` |

   - **Queen 재검증**(main `832bd2a`): 백엔드 `./gradlew clean build` 2217 통과(231 스위트, 실패·건너뜀 0), FE lint 0·typecheck 0·test 876·build, `CI=1 npm run e2e` 30/30(teardown 0 in taskflow), **풀스택 — testing-strategy §3.4.1 명령을 main 에서 글자 그대로**: 신규 설치 13 s·9 마이그레이션·TLS·api 포트 비공개, 풀스택 E2E 30/30, 오염 0(계정 0·0·47, 개발 서버 70 테이블 다이제스트 같음), 정리 뒤 볼륨·dangling 목록 = 기준선. 가드 2곳(opt-in 없이 21번째 로그인 429 · api 를 시스템 CA 로 → exit 1). 결정·판단은 D-101.
   - 동작 변화: 없음(앱 코드 무변경). 새로 생긴 것 = compose 프로필 `fullstack`(기본 `docker compose up` 은 그대로 DB·메일만 — ⚠ 풀스택을 내릴 때 `docker compose down` 금지, worktree 에서 `up` 금지 — §3.4.1).
   - 새로 정한 것: Q-09 해소, 새 카드 **P8-FIX-B4**(P-21 보고 사각·태그), FIX-B2 ⑨ → T21 ⑧, testing-strategy §7 이름 정정. 다른 카드로 넘긴 입력(T12·T13 E2E-04 axe 불안정, T17, T20 2단계, T24)은 D-101.
   - 정리: worktree 2개 제거(브랜치 `jf/T-20261108-205807-{ac3b,de9c}` 는 남김 — 지울지는 사용자), 풀스택 컨테이너·네트워크·볼륨 0, E2E·8088 포트 비어 있음. dangling 볼륨 4개·검증 이미지는 사용자 결정(위 "다음 작업").

7. ✅ **6차**(2026-11-09 20:38 배정 → 2026-11-10 08:00 Queen 재검증, 셋 다 simple, 커밋 방식 D-094 기본값 B — 작업자 커밋 15개, 가드가 커밋마다 승인을 묻는다):

   | 카드 | 팩토리 task | 경로 | main |
   |---|---|---|---|
   | P8-FIX-B2 테스트 위생 + 신뢰 대역 검사 | `T-20261109-203817-ab86` | developer(①~④·⑥~⑧·⑩·⑪, 가드 4) → test PASS → reviewer APPROVE(low 2·info 4) → 게이트 8/8 | `b7167f9`·`fe92aff`·`c3e77b2`·`a332584` |
   | P8-T21 보안 강화 | `T-20261109-203817-a281` | developer(②③⑤⑥⑦⑧, 가드 6) → test PASS → reviewer APPROVE(medium 1 — 카드 밖 → FIX-B5, 턴 한도 뒤 보고) → 게이트 8/8 | `426e6fa`·`2191f1e`·`65c3b59` |
   | P8-T17 운영 문서 + 복구 리허설 | `T-20261109-203817-a9ce` | developer(문서 3 + README, 리허설) → reviewer REQUEST_CHANGES(R1~R4) → 새 developer(고친 명령으로 리허설 재실행) → REQUEST_CHANGES(R15) → 새 developer(블록 분리) → APPROVE → 게이트 8/8 | `6b07158`..`8c48a31` |

   - **Queen 재검증**(main `65c3b59` — 그 뒤 T17 은 문서만): 백엔드 `./gradlew clean build` 2234 통과(237 스위트, 실패·건너뜀 0), FE lint 0·typecheck 0·test 876·build, `CI=1 npm run e2e` 30/30, 가드 2곳(중복 키 감지 끄기·신뢰 대역 검사 빼기) 빨강 → 원복(sha1) → 녹색, 풀스택(§3.4.1 명령 그대로) — nginx 경유 CORP·중복 키 400·`TASKFLOW_TRUSTED_PROXIES='.*'` 로 api 기동 거부(exit 1)·정리 뒤 기준선. 결정·판단은 D-102.
   - 동작 변화: JSON 본문에 같은 키가 둘이면 400 `MALFORMED_REQUEST`(전에는 마지막 값) · JSON 토큰 2만 개 초과 400 · 폼 본문 8KB 초과 400 · 모든 체인 응답과 방화벽/ERROR 400 에 CORP `same-origin` + 보안 헤더 · prod 는 `TASKFLOW_TRUSTED_PROXIES` 가 CIDR 목록(`/0`·정규식 꼴 거부)이 아니면 기동하지 않는다. 운영 문서 `docs/operations/` 3개가 새로 생겼다.
   - 새로 정한 것: P8-FIX-B5(T21 R1~R4·FIX-B2 R1·R3·R5·R6·T17 의 prod 로그 첫 줄), T17 R20~R23 → P8-T18, perfTest 해석 주의 → P8-T09 2단계.
   - 정리: worktree 3개 제거(브랜치 `jf/T-20261109-203817-{a281,ab86,a9ce}` 는 남김 — 지울지는 사용자), 풀스택·리허설 컨테이너·볼륨 0, 1차 리허설 백업 파일 권한을 0700/0600 으로 좁힘(Queen), 시드 비밀번호 파일은 작업자가 지움.

8. ✅ **7차**(2026-11-10 08:57 배정 → 14:15 Queen 재검증, 셋 다 simple, 커밋 방식 D-094 기본값 B — 작업자 커밋 17개, 가드가 커밋마다 승인을 묻는다):

   | 카드 | 팩토리 task | 경로 | main |
   |---|---|---|---|
   | P8-T13 1단계 E2E ko·en·E2E-13 | `T-20261110-085758-68c0` | developer(①~④ + Queen 범위 확장 ⑤ — en 문구 두 값) → test PASS → reviewer APPROVE(medium 1·low 2·info 4 — 범주 스키마 밖 → `tests` 로 다시 기록) → 게이트 8/8(E2E 47/47) | `be6c5fc`·`41a053f`·`0c4ee69`·`863458f`·`b5912ff` |
   | P8-FIX-B5 6차 리뷰 후속 | `T-20261110-085758-0ef7` | developer(①~⑦, 가드 항목마다) → test PASS → reviewer APPROVE(medium 1 → FIX-B6) → 게이트 8/8 | `dfb3f6c`·`3f12674`·`7a80298`·`800fc55`·`593ad15` |
   | P8-FIX-B4 테스트 위생 | `T-20261110-085758-7046` | developer → test PASS → reviewer REQUEST_CHANGES(R1 high — AC-346 옛 version 보관 테스트 없음, R2·R3 medium) → developer(새 테스트·가드) → 새 reviewer APPROVE(low 2·info 2) → 게이트 8/8 | `b28d7c3`..`b87b1a2`(7) |

   - **Queen 재검증**(main `b87b1a2`): 백엔드 `./gradlew clean build` 2252 통과(241 스위트, 실패·건너뜀 0), P-21 보고서 54/54, FE(main `593ad15` — 그 뒤 FE 변경 없음) lint 0·typecheck 0·test 876·build, `CI=1 npm run e2e` **47/47**(teardown 0 in taskflow), 가드 2곳(`TaskService.archive` 의 version 검사 빼기·실제 속성 `internal-proxies` 검사 빼기) 빨강 → 원복(sha1) → 녹색, P-12 재집계(§5.1·§5.3 의 AC 중 태그 없음 0, TS 태그 없는 TS 는 TS-15 하나), 풀스택(main `593ad15` — §3.4.1 명령 그대로) api 로그 33줄 모두 JSON·이른 400 에 CORP·정리 뒤 기준선. 결정·판단은 D-103.
   - 동작 변화: prod api 표준 출력이 첫 줄부터 JSON(JVM 옵션 = 인자 파일 `/opt/taskflow/jvm.options` — 바꾸는 법은 `docs/operations/operations.md`) · 쿼리 해석 실패 400 에도 CORP 등 보안 헤더 · prod 는 `TASKFLOW_TRUSTED_PROXIES` 의 첫 글자를 이름 해석 전에 검사하고, 실제 속성 `server.tomcat.remoteip.internal-proxies` 를 직접 덮은 값도 검사한다 · en 화면의 마일스톤 버튼 접근 이름이 보이는 글자로 시작 · E2E 는 모든 흐름을 ko·en 두 언어로(47).
   - 새로 정한 것: P8-FIX-B6(FIX-B5 R1·R3·R4, FIX-B4 C2-R1·C2-R2), P8-T12 입력(T13 R1·R2·R4~R7, AC-243 화면 절, `@TS-15`, E2E-02 고부하).
   - 정리: worktree 3개 제거(브랜치 `jf/T-20261110-085758-{68c0,7046,0ef7}` 는 남김 — 지울지는 사용자), 풀스택 컨테이너·볼륨 0(dangling·전체 볼륨 목록 기동 전과 같음). 검증 이미지 `taskflow-{api,web}:local` 은 이번 차수에 다시 빌드됨(FIX-B5 ⑦ 확인).

9. ✅ **8차**(2026-11-10 19:22 생성 → 20:05 작업자 셋 → ~20:30 주간 사용량 한도로 모두 멈춤 → 2026-11-13 17:35 재개 → 22:20 Queen 재검증, 셋 다 simple, 커밋 방식 D-094 기본값 B — 작업자 커밋 12개, 가드가 커밋마다 승인을 묻는다):

   | 카드 | 팩토리 task | 경로 | main |
   |---|---|---|---|
   | P8-T12 화면·뷰포트·키보드 점검 | `T-20261110-192245-a08e` | developer(턴 한도 80 두 번 — SendMessage 재개, 사용량 한도 뒤 새 developer 인계) → test PASS → reviewer REQUEST_CHANGES(R1 medium — `test.fail()` 위치, R2~R5 low) → 새 developer → 새 reviewer APPROVE(low 1·info 2) → 게이트 8/8(E2E 109 — 기대 실패 8 포함) | `dc0600a`..`a8752dd`(6) |
   | P8-T16 1단계 Java 의존성 점검 | `T-20261110-192245-ec2d` | developer(사용량 한도 뒤 같은 작업자 재개 — 보고만 남음) → test PASS → reviewer APPROVE(R1 medium fail-open) → **Queen 이 되돌림** → 새 developer(R1~R4) → 새 reviewer APPROVE(low 1·info 4) → 게이트 8/8(E2E 47/47) | `db85adf`·`8ab2bcb`·`63c776b` |
   | P8-FIX-B6 7차 리뷰 후속 | `T-20261110-192245-3461` | developer(사용량 한도 뒤 새 developer 인계 — 덩어리 C) → test PASS → reviewer APPROVE(medium 1 — 카드 밖 → FIX-B7, 턴 한도 40 뒤 보고) → 게이트 8/8(E2E 47/47) | `93f9c2c`·`736589c`·`76103bc` |

   - **Queen 재검증**(백엔드 main `63c776b` — 그 뒤 `apps/api`·계약 변경 없음, FE·E2E main `a8752dd`): `./gradlew clean build` 2256 통과(241 스위트, 실패·건너뜀 0), P-21 54/54, FE lint 0·typecheck 0·test 876·build, `CI=1 npm run e2e` **109 모두 기대대로**(통과 101 + DEF 기대 실패 8 — 각각 그 DEF 단언 줄 하나, unexpected 0·flaky 0·retries 0, teardown 0 in taskflow), 가드 4(`trusted-proxies` 검사 빼기 · T16 런타임 단계에 빈/모양 다른/분류 0 출력 · DEF 원장 항목 빼기 · K-8 `test.fail()` 빼기) 빨강 → 원복(sha1) → 녹색, T16 실제 점검 런타임 0·전체 MODERATE 1, actionlint 0. 결정·판단은 D-104.
   - 동작 변화: prod 는 `server.tomcat.remoteip.trusted-proxies` 가 있으면(빈 값 포함) 기동하지 않는다 · CI api 잡에 Java 의존성 점검(런타임 CRITICAL·HIGH·UNKNOWN 이면 실패 — GitHub 원격 실행은 미실행) · E2E 109(화면·뷰포트·키보드 점검 포함 — 알려진 결함 6건은 원장·`test.fail()` 로 붙잡혀 있어 고치면 빨강으로 알린다).
   - 새로 정한 것: P8-FIX-B7(FIX-B6 R2 medium·R1·R3·R4) · P8-FIX-F1(DEF-20261110-01·DEF-20261113-03·05 + T12 리뷰 N1) · P8-FIX-F2(DEF-20261113-01·02·04) · P8-T16 2단계 입력(C2-R1·R2·R4·R5·원격 첫 실행).
   - 정리: worktree 3개 제거(브랜치 `jf/T-20261110-192245-{a08e,ec2d,3461}` 는 남김 — 지울지는 사용자). 풀스택·Docker 는 이번 차수에 쓰지 않음(T16 의 osv·actionlint 컨테이너는 `--rm`).

10. ✅ **9차**(2026-11-13 22:35 생성 → 22:55 작업자 셋 → 2026-11-14 09:22 마지막 게이트 → 09:25~11:05 Queen 재검증, 셋 다 simple, 커밋 방식 D-094 기본값 B — 작업자 커밋 9개 → cherry-pick 9 — 모두 사람 승인):

   | 카드 | 팩토리 task | 경로 | main |
   |---|---|---|---|
   | P8-FIX-B7 forward-headers 덮기 거부 | `T-20261113-223523-0b9f` | developer → test PASS → reviewer APPROVE(low 3·info 2) → 게이트 8/8(첫 실행) | `677ac00`·`e340457` |
   | P8-FIX-F1 접근성 결함 3 | `T-20261113-223523-f8a5` | developer(턴 한도 80 — SendMessage 재개) → test PASS → reviewer APPROVE(low 5·info 2) → 게이트 1회차 Docker 멈춤으로 중단(결과 없음) → 2회차 FAILED(부하로 SCR-04~07 en 60 s 초과) → `task fail` → 새 developer(덩어리 D `test.slow()`) → test PASS → 새 reviewer APPROVE → 게이트 8/8 | `264124f`·`c014f3c`·`2bcfe24`·`4363b9c` |
   | P8-T22 고아 첨부 파일 정리 | `T-20261113-223523-ff03` | developer(마지막 clean build 가 Docker 멈춤으로 중단 → 재기동 뒤 2,284) → test PASS → reviewer APPROVE(low 4·info 5) → 게이트 FAILED(K-3 ko — 카드 밖 DEF-20261114-01) → `task fail` → 새 developer 확인(코드 변경 없음) → test PASS → 새 reviewer APPROVE → 조용한 기계에서 게이트 8/8 | `947a471`·`3b43c20`·`535a814` |

   - **Queen 재검증**(main `535a814`): `./gradlew clean build` **2291 통과**(247 스위트, 실패·건너뜀 0 — 2256 + 7 + 28), P-21 54/54(sha1 `023505f`), FE lint 0·typecheck 0·test **889**·build, `CI=1 npm run e2e` **109 모두 기대대로**(통과 103 + DEF 기대 실패 6 — 각각 그 DEF 단언 줄 하나, unexpected 0·flaky 0·retries 0, teardown 0 in taskflow), compose 풀스택 기동(prod·V1~V9·`GET /`·csrf 200) + 같은 이미지가 `SERVER_FORWARDHEADERSSTRATEGY=framework` 를 FIX-B7 메시지로 거부(exit 1) + 정리(개발 mariadb·mailpit 그대로·dangling 볼륨 그대로), 가드 3(FIX-B7 native 검사·T22 활성 행 검사·FIX-F1 포커스 이동 → 빨강 — K-8 E2E ko·en 포함 → 원복 sha1 → 녹색). 결정·판단은 D-105.
   - 동작 변화: prod 는 `server.forward-headers-strategy` 가 `native` 가 아니면(없음·빈 값 포함, 어느 출처든) 기동하지 않는다 · 화면이 바뀌면 포커스가 새 화면의 h1 로 간다(첫 진입·쿼리만 바뀜·같은 제목은 그대로) · en "Make default" 접근 이름 · 담당자별 표가 좁은 폭에서 키보드로 스크롤된다 · 고아 첨부 파일 정리 작업이 생겼다(**기본 꺼짐**, 켜도 드라이런 — operations §7).
   - 새로 정한 것: P8-FIX-B8(T22 R1·R3·R4·R7 + FIX-B7 R2) · P8-FIX-F3(FIX-F1 R1~R5·c2 R1·R2 + T22 c2 I2) · P8-FIX-F2 ④(DEF-20261114-01) · 긴 E2E `test.slow()` 규칙(평소 ≥ 30 s).
   - 사고: Docker Desktop 이 06:43 부터 컨테이너 시작에 답하지 않음 → 게이트·빌드 정지(Queen 이 결과를 남기지 않고 중단) → 사용자 "Queen이 재시작" → `docker desktop restart` 로 복구(컨테이너 6개 healthy). 게이트 실패 2건은 둘 다 동시 실행 부하 중 — 이후 게이트는 다른 suite 가 없을 때 하나씩.
   - 정리: worktree 3개 제거(브랜치 `jf/T-20261113-223523-{0b9f,f8a5,ff03}` 는 남김 — 지울지는 사용자). 풀스택 컨테이너·네트워크·볼륨 0(검증 이미지 `taskflow-{api,web}:local` 은 다시 빌드됨).

11. ✅ **10차**(2026-11-14 19:05 생성 → 작업자 → 2026-11-16 10:28 마지막 게이트 → 11:18~12:15 Queen 마무리(cherry-pick·재검증·문서 — worktree 정리·문서 커밋은 20:04~20:06), 셋 다 simple, 커밋 방식 D-094 기본값 B — 작업자 커밋 13개 → cherry-pick 3 명령(F2 는 fast-forward). cherry-pick 은 사람 승인, 작업자 커밋마다의 승인은 감사 로그로 확인되지 않음 — D-106 "커밋"):

   | 카드 | 팩토리 task | 경로 | main |
   |---|---|---|---|
   | P8-FIX-F2 좁은 화면·터치 결함 4 | `T-20261114-190505-a2c8` | developer(cycle 1·2 — 덩어리 A~D) → test PASS → reviewer REQUEST_CHANGES(R1 1280 경계에 남는 열린 메뉴·R2 비밀번호 버튼이 칸 밖으로) → `task fail`(재시도 2/2) → cycle 3 작업자 셋(덩어리 E·F·G) → test PASS → 새 reviewer APPROVE(info 7) → 게이트 8/8 | `ee383cc`..`0f8785d`(8) |
   | P8-FIX-B8 고아 청소 브레이크 | `T-20261114-190510-8d53` | developer → test PASS → reviewer APPROVE → 게이트 8/8(첫 실행) | `ffe28ac`·`b77310d`·`8e76a24` |
   | P8-T01 응답 압축·대댓글 바이트 예산 | `T-20261114-190510-0cc2` | developer(cycle 1 첫 측정에서 BLOCKED → Queen 재결정: 제외 필터 대신 크기 규칙) → cycle 2 작업자 셋 → test PASS → reviewer APPROVE(R1~R9) → 게이트 8/8 | `6e670d0`·`31f9d53` |

   - **Queen 재검증**(main `31f9d53`): `./gradlew clean build` **2329 통과**(253 스위트, 실패·건너뜀 0 — 2291 + 24 + 14), P-21 54/54(sha1 `023505f`), FE lint 0·typecheck 0·test **897**·build, `CI=1` 전체 E2E **113 모두 통과**(unexpected 0·flaky 0·재시도 0, 기대 실패 0, `taskflow` 계정 0), 가드 4(B8 브레이크·T01 G4·G2·F2 접는 폭 — 빨강 → 복원 sha1 같음 → 녹색), F6 재측정(댓글 최악 p50 20.4 → 276.4 ms), 풀스택(nginx 8088 — csrf 76 B 비압축, 큰 오류 응답 gzip).
   - 동작 변화: API 의 JSON·problem+json 응답이 2 KB 이상이고 `Accept-Encoding: gzip` 이면 gzip(보드 1.69 MB → 87 KB), csrf 응답·첨부 본문은 압축하지 않는다 · 댓글 목록의 대댓글 본문은 응답마다 1 MiB 까지(`taskflow.comments.reply-preview-bytes`) · 고아 파일 정리는 `attachments` 표가 비어 있으면 지우지 않고 WARN·보고만 · 좁은 화면·터치에서 주요 대상 44×44, 1280 px 미만에서 내비게이션이 메뉴 버튼 뒤로 접힌다, 간트 막대 탭이 일정 대화상자를 연다, 상태 메뉴 ↓ 가 되돌려지지 않는다.
   - 새로 정한 것: P8-FIX-B9(T01 R2·R4~R7) · P8-FIX-F4(F2 c3 R1~R4 + 보조 대상·보조 기술 클릭·비밀번호 칸 나머지 세 화면) · 압축 CPU 비용은 알고 받아들인 위험(후속 셋) · operations §6.1 압축 금지 설정.
   - 사고: Queen 세션이 2026-11-15 11:38 컨텍스트 압축 반복으로 끝남 → 새 세션이 상태 파일에서 이어감 · 사용량·대기로 두 번 멈춤(11-15 17:55 → 22:16, 11-16 08:42 → 09:10) — 끝난 단계는 다시 하지 않음.
   - 정리: worktree 3개 제거(브랜치 `jf/T-20261114-190505-a2c8`·`jf/T-20261114-190510-8d53`·`jf/T-20261114-190510-0cc2` 는 남김 — 지울지는 사용자). 풀스택 컨테이너·네트워크·볼륨 0.
12. ✅ **11차**(2026-11-16 22:22 생성 → 작업자 → 2026-11-17 07:14 마지막 게이트 → 07:15~07:57 Queen 마무리(문서 커밋 07:57:39 — D-108 에서 바로잡음), 셋 다 simple, 커밋 방식 D-094 기본값 B — 작업자 커밋 12개 → cherry-pick 3 명령(T18 은 fast-forward). cherry-pick 은 사람 승인, 작업자 커밋마다의 승인은 감사 로그로 확인되지 않음 — D-107 "커밋"):

   | 카드 | 팩토리 task | 경로 | main |
   |---|---|---|---|
   | P8-FIX-F3 라우트 포커스·테스트 보강·긴 점검 테스트 | `T-20261116-222204-e63a` | developer(80 턴 한도 한 번 — 재개, 덩어리 A~D) → test PASS → reviewer APPROVE + R1 medium(Mantine 메뉴의 포커스 반환) → Queen 이 되돌림(재시도 1/2) → cycle 2(덩어리 E·F) → test PASS → 새 reviewer APPROVE(low 2·info 4) → 게이트 8/8 | `523c62a`..`815fa79`(6) |
   | P8-FIX-B9 T01 리뷰 후속(테스트 구조) | `T-20261116-222204-5ba6` | developer → test PASS → reviewer APPROVE → 게이트 1회차 FAILED(카드 밖 K-6 en — DEF-20261116-01) → cycle 2 무변경 → 새 reviewer APPROVE → 게이트 8/8 | `cfc8665`·`5f4440f`·`ef60b8a` |
   | P8-T18 릴리스 체크리스트 초안 | `T-20261116-222204-5375` | developer → test PASS → reviewer APPROVE(40 턴 한도 — 재개) → Queen 이 되돌림(AC2 — 출처 없는 L2·L17 번호) → cycle 2(덩어리 C) → 새 reviewer APPROVE(low 2·info 2) → 게이트 8/8 | `744bb34`·`7899039`·`3247374` |

   - **Queen 재검증**(main `815fa79`): `./gradlew clean build` **2328 통과**(253 스위트, 실패·건너뜀 0), P-21 54/54(sha1 `023505f`), FE lint 0·typecheck 0·test **915**·build, `CI=1` 전체 E2E **125 모두 통과**(unexpected 0·flaky 0·재시도 0, `taskflow` 계정 0), 가드 4(T01 G4·G2 를 B9 의 테스트로·F3 입력 조건·F3 같은 제목 — 빨강 → 복원 sha1 같음 → 녹색).
   - 동작 변화: 화면 전환 뒤 새 화면의 제목이 포커스를 가져가는 규칙이 더 정확해졌다 — 머리글 사용자 메뉴 → 계정 설정에서도 설정 제목이 포커스(Mantine 메뉴가 돌려주는 포커스는 사용자의 이동으로 세지 않는다), 사용자가 기다리는 동안 Tab·클릭으로 옮긴 포커스는 그대로, 오류 화면도 RootLayout 안에서 그 제목이 포커스 · 그 밖의 앱 동작 변화 없음(FIX-B9 는 테스트 구조, T18 은 문서).
   - 새로 정한 것: 새 결함 후보 DEF-20261116-01(K-6 en — testing-strategy §11) · P8-FIX-F4 ⑧(라우트 포커스의 입력 판정)·⑨(DEF-20261116-01 — 번호는 D-108 에서 바로잡음) · `docs/development/release-checklist.md` 초안(최종본은 P8-T24 직전).
   - 사고: FIX-B9 게이트 1회차 실패 — 카드 밖 E2E 한 건(증거를 다음 실행 전에 옮김) → 조용한 기계에서 다시 · 커밋 가드 대기(FIX-F3 덩어리 F — 11-17 00:33 무렵 → 06:56) — 끝난 단계는 다시 하지 않음.
   - 정리: worktree 3개 제거(브랜치 `jf/T-20261116-222204-e63a`·`jf/T-20261116-222204-5ba6`·`jf/T-20261116-222204-5375` 는 남김 — 지울지는 사용자). 풀스택은 띄우지 않았다(배포 구성·이미지·서버 설정 변화 없음 — 앱 동작 변화는 웹의 포커스뿐).
13. ✅ **12차**(2026-11-17 08:43 생성 → 작업자 → 17:15 마지막 게이트 → 18:39~ Queen 마무리, simple, 커밋 방식 D-094 기본값 B — 작업자 커밋 12개 → cherry-pick 1 명령(fast-forward). cherry-pick 은 사람 승인, 작업자 커밋마다의 승인은 감사 로그로 확인되지 않음 — D-108 "커밋"):

   | 카드 | 팩토리 task | 경로 | main |
   |---|---|---|---|
   | P8-FIX-F4 1280 경계 포커스·Esc·보조 터치 대상·간트 보조 click·비밀번호 칸 세 화면·라우트 포커스 입력 판정·K-6 흔들림 | `T-20261117-084342-da58` | 범위 developer S1~S5(S4 턴 한도 PARTIAL → S4b) → test PASS → reviewer APPROVE(R1 medium 미확인·low 4) → 게이트 1회차 FAILED(E2E K-2 ko — Mantine 포커스 가둠의 날짜 입력 Tab 경쟁) → 재시도 1/2 → cycle 2(c2-S1·c2-S2) → test PASS → 새 reviewer APPROVE(low 2·info 2) → 게이트 8/8 | `d058954`..`5a8574d`(12) |

   - **Queen 재검증**(main `5a8574d`): `./gradlew clean build` **2328 통과**(253 스위트, 실패·건너뜀 0), P-21 54/54(sha1 `023505f`), FE lint 0·typecheck 0·test **932**·build, `CI=1` 전체 E2E **131 모두 통과**(ko 65 + en 66 — unexpected 0·flaky 0·재시도 0, `taskflow` 계정 0), 가드 2(F1 접힘 경계의 포커스 옮기기·F8 입력 판정 — 빨강 → 복원 sha1 같음 → 녹색).
   - 동작 변화: 1280px 경계를 넘을 때 포커스가 사라지지 않는다(메뉴 버튼 ↔ 내비 링크), 1280 미만에서 연 내비는 Esc 로 닫힌다 · 좁은 화면·터치에서 메뉴 항목·닫기 단추·페이지 단추·다중 선택 상자도 44px, 비밀번호 칸 46px·보기 단추를 눌러도 테두리가 보인다 · 보조 기술의 click 으로도 간트 막대가 일정 대화상자를 연다(실기기 미확인) · 포커스를 옮기지 않은 키(Shift·Ctrl)는 화면 전환 뒤 제목의 포커스를 막지 않는다.
   - 새로 정한 것: DEF-20261116-01 은 원인 추정·테스트 쪽 고정(남은 Mantine 경쟁은 testing-strategy §11 열린 항목) · 새 카드 P8-FIX-F5(13차 제안).
   - 사고: 게이트 1회차 실패 — 카드가 바꾸지 않은 E2E K-2 ko(증거를 다음 실행 전에 옮김) → 같은 원인이라 cycle 2 에서 날짜 입력 걷기 모두 settle · 작업자 S4 가 턴 한도에 닿음(S4b 가 이음 — 끝난 일은 다시 하지 않음).
   - 정리: worktree 1개 제거(브랜치 `jf/T-20261117-084342-da58` 는 남김 — 지울지는 사용자). 풀스택은 띄우지 않았다(배포 구성·이미지·서버 설정 변화 없음 — 앱 동작 변화는 웹뿐).
14. ✅ **13차**(2026-11-17 19:17 생성 → 작업자 → 2026-11-18 00:04 게이트(1회차) → 05:58~ Queen 마무리, simple, 커밋 방식 D-094 기본값 B — 작업자 커밋 4개 → cherry-pick 1 명령(fast-forward). cherry-pick 은 사람 승인, 작업자 커밋마다의 승인은 감사 로그로 확인되지 않음 — D-109 "커밋"):

   | 카드 | 팩토리 task | 경로 | main |
   |---|---|---|---|
   | P8-FIX-F5 간트 스크린 리더 누름(사람)·재설정 토큰 소비 빈틈·Esc 예외 주석·Mantine 날짜 입력 Tab 경쟁의 앱 쪽 방어 | `T-20261117-191719-da07` | 범위 developer S1~S3 → test PASS → reviewer APPROVE(low 2·info 3) → 게이트 8/8 | `0bfd491`..`5750e4a`(4) |

   - **Queen 재검증**(main `5750e4a`): `./gradlew clean build` **2328 통과**(253 스위트, 실패·건너뜀 0), P-21 54/54(sha1 `023505f`), FE lint 0·typecheck 0·test **939**·build, `CI=1` 전체 E2E **133 모두 통과**(ko 66 + en 67 — unexpected 0·flaky 0·재시도 0, `taskflow` 계정 0), 가드 3(④ 돌려놓기·④ 포인터 누름 감지·③ aria-haspopup 제외 — 빨강 → 복원 sha1 같음 → 녹색).
   - 동작 변화: Mantine 대화상자의 날짜 입력에서 Tab 으로 나간 직후 Tab 을 한 번 더 빠르게 눌러도 포커스가 한 칸 뒤("취소")로 돌아가지 않는다(앱 전체 방어 — 아무 키도 막거나 늦추지 않음, 둘째 키가 없으면 Mantine 그대로) · 나머지는 테스트·주석만(F7 토큰 소비, Esc 예외).
   - 새로 정한 것: Mantine 경쟁은 앱 쪽 방어로(상류 9.8.1 도 같은 코드 — 이슈 제출은 사람) · 간트 막대의 스크린 리더 누름은 실기기 미검증(사용자 확인 대기) · 새 카드 P8-FIX-F6(14차 제안).
   - 사고: 없음(게이트 1회차 통과). 작업자 메모의 heredoc 이 스위트 가드에 테스트 명령으로 세어져 E2E 시작이 한 번 거부됨 — 기다렸다 다시.
   - 정리: worktree 1개는 이 문서 커밋 뒤에 제거한다(사람 승인 — 브랜치 `jf/T-20261117-191719-da07` 는 남김, 지울지는 사용자). 풀스택은 띄우지 않았다(배포 구성·이미지·서버 설정 변화 없음 — 앱 동작 변화는 웹뿐).
15. ✅ **14차**(2026-11-18 07:02 생성 → 작업자 → 09:35 게이트(cycle 2) → 11:1x~ Queen 마무리, simple, 커밋 방식 D-094 기본값 B — 작업자 커밋 4개(커밋마다의 승인: 사용자가 대화에서 "넷 다 승인함") → cherry-pick 1 명령(fast-forward)):

   | 카드 | 팩토리 task | 경로 | main |
   |---|---|---|---|
   | P8-FIX-F6 간트 스크린 리더 누름(사람 — 결과 없음)·포커스 가둠 방어 주석·되돌림 조건 단위 경우 | `T-20261118-070202-44e2` | 범위 developer S1·S2 → test PASS → reviewer c1 REQUEST_CHANGES(R1 medium — 문구) → cycle 2 S3(문구만) → test PASS → reviewer c2 APPROVE(low 2·info 2) → 게이트 8/8 | `964adc2`..`25aada7`(4) |

   - **Queen 재검증**(main `25aada7`): `./gradlew clean build` **2328 통과**(253 스위트, 실패·건너뜀 0), P-21 54/54(sha1 `023505f`), FE lint 0·typecheck 0·test **941**·build, `CI=1` 전체 E2E **133 모두 통과**(ko 66 + en 67 — unexpected 0·flaky 0·재시도 0, `taskflow` 계정 0), 가드 2(③ `laterTabs === 0`·`dialog.contains` 빼기 — 각각 그 경우만 빨강 → 복원 sha1 같음 → 녹색).
   - 동작 변화: 없음(주석을 뺀 방어 모듈은 13차와 같다 — 단위 테스트·주석·문서만).
   - 새로 정한 것: 사용자 결정 넷(D-092 Option 2 를 줄인 안·D-093 최소안·D-097 A·D-100 A — D-110) · P8-T03 닫음 · 돌려놓기는 좁히지 않음(Queen — 알려진 경우를 둘째 한계로 적음, 사용자가 뒤집을 수 있다) · 새 카드 P8-FIX-F7(15차 제안).
   - 사고: 없음. 리뷰 c1 이 Queen 결정의 근거("두 타이머 사이에 포커스를 옮기는 길이 없다")를 코드로 뒤집음 → 문구 cycle 2, 게이트는 cycle 2 에서 1회 통과.
   - 정리: worktree 1개는 이 문서 커밋 뒤에 제거한다(사람 승인 — 브랜치 `jf/T-20261118-070202-44e2` 는 남김, 지울지는 사용자). 풀스택은 띄우지 않았다(배포 구성·이미지·서버 설정 변화 없음 — 앱 동작 변화 없음).
16. ✅ **15차**(2026-11-18 12:12 생성 → 작업자(두 worktree 동시) → F7 게이트 13:09·T26 게이트 14:23(둘 다 1회차) → 14:4x~ Queen 마무리, simple 둘, 커밋 방식 D-094 기본값 B — 작업자 커밋 6개(커밋마다의 승인: 사용자가 대화에서 "여섯 다 승인함") → cherry-pick 2 명령):

   | 카드 | 팩토리 task | 경로 | main |
   |---|---|---|---|
   | P8-T26 운영 쿠키 `__Host-` 접두사(프로필별 이름·운영 고정·웹 이름 배우기) | `T-20261118-121253-6735` | 범위 developer S1(계약 → 백엔드)·S2(프런트 → E2E) → test PASS → reviewer APPROVE(low 5·info 1) → 게이트 8/8 | `f271bb4`..`6758598`(4, fast-forward) |
   | P8-FIX-F7 포커스 가둠 방어 주석·§11 문구(14차 리뷰 c2) | `T-20261118-121253-0251` | developer → test PASS → reviewer APPROVE(low 1·info 3) → 게이트 8/8 | `606dcfa`·`c36d39a`(2) |

   - **Queen 재검증**(main `c36d39a`): `./gradlew clean build` **2333 통과**(254 스위트, 실패·건너뜀 0), P-21 54/54(sha1 `023505f`), FE lint 0·typecheck 0·test **950**·build, `CI=1` 전체 E2E **133 모두 통과**(ko 66 + en 67 — unexpected 0·flaky 0·재시도 0, `taskflow` 계정 0), 가드 2(② prod 세션 이름·④ 웹 읽기 규칙 — 빨강 → 복원 sha1 같음 → 녹색).
   - **풀스택 확인**(사용자 승인): prod 프로필 이미지(main `c36d39a`)·nginx 8088 — 응답 `__Host-XSRF-TOKEN; Path=/; Secure; SameSite=Lax`(값 가림), 실제 브라우저 smoke·E2E-01 운영 모드 10 통과, 개발 DB 그대로, 확인 뒤 풀스택 컨테이너·네트워크·볼륨 정리(남은 것 0).
   - 동작 변화: 운영 프로필의 세션·CSRF 쿠키 이름이 `__Host-TASKFLOW_SESSION`·`__Host-XSRF-TOKEN`(항상 Secure·`Path=/`·Domain 없음 — 형제·상위 도메인이 심을 수 없다), 운영에서 이름·`Secure` 를 덮어쓰면 기동 거부, 첫 운영 배포 때 모든 사용자가 한 번 로그아웃 · 웹은 서버가 심은 이름을 따른다 · 개발·테스트·E2E 런처는 그대로.
   - 새로 정한 것: 운영 고정·이름 배우기·`upload.ts` 범위(Queen) · 전체 E2E 한 번 다시 허용(1회차는 부하 시간 초과) · 리뷰 후속은 16차에 묶음(P8-FIX-B2 ⑫~⑭·새 카드 P8-FIX-B10) · F7 리뷰 문구 지적은 카드 없이 다음에 파일을 고칠 때.
   - 사고: 없음(두 게이트 1회차 통과). 다른 세션의 부하(load 38~40)로 작업자의 전체 E2E 1회차에서 이 카드와 무관한 E2E-12 하나가 60 s 시간 초과 → 낮은 부하에서 한 번 다시 133/0.
   - 정리: worktree 2개는 이 문서 커밋 뒤에 제거한다(사람 승인 — 브랜치 `jf/T-20261118-121253-6735`·`jf/T-20261118-121253-0251` 는 남김, 지울지는 사용자). 풀스택은 확인 뒤 컨테이너·네트워크·볼륨을 따로 정리했다(남은 것 0, 개발 mariadb·mailpit 그대로).
17. ✅ **16차**(2026-11-18 16:14 생성 → 작업자(세 worktree 동시) → B10 게이트 17:36·B2 18:01·T02 23:16(T02 는 cycle 2) → 2026-11-19 Queen 마무리, simple 셋, 커밋 방식 D-094 기본값 B — 작업자 커밋 10개(커밋마다의 승인: 사용자가 대화에서 "열 다 승인함") → cherry-pick 3 명령):

   | 카드 | 팩토리 task | 경로 | main |
   |---|---|---|---|
   | P8-T02 쓰기 한도 넷 + 워크스페이스 첨부 용량 2 GiB | `T-20261118-161418-4bb7` | 범위 developer S1·S2·S3 → test PASS → reviewer c1 APPROVE + architecture CONCERNS → Queen 이 R1·R2 를 돌려보냄 → cycle 2 S4 → test PASS → reviewer c2 APPROVE → 게이트 8/8 | `0e3e6a7`..`e05b734`(5, fast-forward) |
   | P8-FIX-B2 ⑤ + ⑫~⑭ prod `sslMode` 검증 모드만·쿠키 이름 고정의 컨텍스트 매개변수 우회 닫기 | `T-20261118-161419-f2a3` | developer(BLOCKED → 부록 A1) → test PASS → reviewer APPROVE → 게이트 8/8 | `846d1a3`·`f397c7b`·`afc2416`(3) |
   | P8-FIX-B10 `__Host-` 지우는 줄 단언·중복 필터 문구·웹 경우 | `T-20261118-161419-b0b0` | developer → test PASS → reviewer APPROVE → 게이트 8/8 | `de1e325`·`6fbfae0`(2) |

   - **Queen 재검증**(main `6fbfae0`): `./gradlew clean build` **2364 통과**(258 스위트, 실패·건너뜀 0), P-21 54/54(sha1 `023505f`), FE lint 0·typecheck 0·test **957**·build, `CI=1` 전체 E2E **133 모두 통과**(ko 66 + en 67 — unexpected 0·flaky 0·재시도 0, `taskflow` 계정 0), 가드 3(T02 용량 검사·T02 이른 검사·B2 sslMode 검사 — 빨강 → 복원 sha1 같음 → 녹색).
   - 동작 변화: 사용자별 쓰기 한도(댓글 20/분·첨부 올리기 10/분·Task 생성 60/분·프로젝트 생성 20/시간 → 429 + `Retry-After`, 다른 이유로 거절된 요청은 세지 않음, 창이 차 있으면 일하기 전에 거절) · 워크스페이스 첨부 용량 2 GiB(→ 422, 업로드 화면 문구가 개수 상한·용량을 함께) · prod 의 약한 `TASKFLOW_DB_SSL_MODE` 는 기동 거부 · 서블릿 컨텍스트 매개변수로 운영 쿠키 이름·`Secure` 를 바꿀 수 없음.
   - 새로 정한 것: 남은 위험 D-112(운영 DB URL 덮어쓰기·URL 변수 덧붙이기는 검사 밖 — 운영자가 하지 않는다) · 업로드 한도는 `TaskAttachments` 경유(AR-07) · 워크스페이스 잠금은 project 모듈 API 경유 · 새 카드 P8-FIX-B11(17차 제안).
   - 사고: 없음(게이트 모두 1회차 통과). 작업자 BLOCKED 둘을 부록으로 풀었다. T02 리뷰 c1 의 architecture CONCERNS 를 Queen 이 돌려보내 cycle 2.
   - 정리: worktree 3개는 이 문서 커밋 뒤에 제거한다(사람 승인 — 브랜치 `jf/T-20261118-161418-4bb7`·`jf/T-20261118-161419-f2a3`·`jf/T-20261118-161419-b0b0` 는 남김). 풀스택은 띄우지 않았다(배포 구성·이미지 변화 없음 — 기동 조건 변화는 실제 TLS DB prod 기동 테스트와 게이트가 확인).
18. ✅ **17차**(2026-11-19 07:33 생성 → 작업자(세 worktree 동시, 측정 표지) → 2026-11-20 게이트 T09 18:30·B11 18:40·T20 19:01 → Queen 마무리, simple 셋, 커밋 방식 D-094 기본값 B — 작업자 커밋 11개(커밋마다의 승인: 사용자가 대화에서 "열하나 다 승인함") → cherry-pick 3 명령):

   | 카드 | 팩토리 task | 경로 | main |
   |---|---|---|---|
   | P8-T20 2단계 Phase 8 변경의 반증 보안 검토 | `T-20261119-073318-ceec` | S1·S2 → test PASS → reviewer c1 REQUEST_CHANGES → cycle 2 → c2 REQUEST_CHANGES(사양 문구) → cycle 3 → c3 APPROVE → 게이트 8/8 | `a3119ec`·`01a2fcd`·`9968dd1`·`0b3cee8`(4) |
   | P8-T09 2단계 성능 재측정 | `T-20261119-073318-1ff4` | developer → test PASS → reviewer c1 APPROVE → Queen 이 R1(토큰 최악값) 돌려보냄 → cycle 2 → c2 APPROVE → 게이트 8/8 | `2ba9e57`·`6d14a1a`·`9e6e163`(3) |
   | P8-FIX-B11 16차 리뷰 후속(DB URL 변수·쿠키 소비자·429 문구) | `T-20261119-073319-3778` | developer → test PASS → reviewer c1 REQUEST_CHANGES(주소별 sslMode) → cycle 2 → c2 APPROVE → 게이트 8/8 | `1f717d5`..`41a4e52`(4, fast-forward) |

   - **Queen 재검증**(main `0b3cee8`): `./gradlew clean build` **2382 통과**(261 스위트, 실패·건너뜀 0), P-21 54/54(sha1 `023505f`), FE lint 0·typecheck 0·test **957**·build, `CI=1` 전체 E2E **133 모두 통과**(ko 66 + en 67 — unexpected 0·flaky 0·재시도 0, `taskflow` 계정 0), 가드 3(B11 호스트 허용 목록·B11 필터 확인·P8-S-07 고정 — 빨강 → 복원 sha1 같음 → 녹색).
   - 동작 변화: prod 기동이 DB 변수 모양을 좁힌다(호스트 이름·IPv4·대괄호 IPv6 / 포트 숫자 / 이름·CA 경로에 `& ? # ;` 없음) · prod `sslMode` 앞뒤 공백 거부 · 중복 쿠키 필터 빈도 prod 쿠키 설정을 확인. 그 밖은 테스트·문서.
   - 새로 정한 것: 새 결함 P8-S-07(LOW → P8-FIX-B12, D-052 변경 승인 필요)·DEF-20261120-01(→ P8-FIX-B13) · 토큰 보존량 최악 3.29 MB/요청(200 스레드 ≈ 힙 55 % — 상한 20,000 유지, 사용자 결정) · U-11 브라우저 쪽 UNVERIFIED(Queen) · D-112 는 URL 통째 덮어쓰기만 남음.
   - 사고: 없음(게이트 모두 1회차). 리뷰에서 돌아온 횟수 — T20 2·T09 1·B11 1. 가드 로그의 시험 토큰 값 8줄은 Queen 이 지웠다(저장소 밖).
   - 정리: worktree 3개는 이 문서 커밋 뒤에 제거한다(사람 승인 — 브랜치 `jf/T-20261119-073318-ceec`·`jf/T-20261119-073318-1ff4`·`jf/T-20261119-073319-3778` 는 남김). 풀스택은 띄우지 않았다(배포 구성·이미지 변화 없음 — 기동 조건 변화는 실제 prod yml 테스트와 게이트가 확인).
19. ✅ **18차**(2026-11-20 22:56 생성 → 작업자(네 worktree 동시, 측정 표지) → 2026-11-21 게이트 T16 00:34·B13 01:06·T19 01:26·B12 07:00 → Queen 마무리, simple 넷, 커밋 방식 D-094 기본값 B — 작업자 커밋 10개(커밋마다의 승인: 사용자가 대화에서 "열 다 승인함") → cherry-pick 4 명령):

   | 카드 | 팩토리 task | 경로 | main |
   |---|---|---|---|
   | P8-FIX-B12 로그인 없는 multipart 해석 막기(P8-S-07 — D-052 변경) | `T-20261120-225611-fb0c` | developer → test PASS → reviewer APPROVE → 게이트 8/8 | `9038574`·`5fb4488`(2, fast-forward) |
   | P8-FIX-B13 개수 문장의 계획 고정(DEF-20261120-01) | `T-20261120-225611-8340` | developer(PARTIAL → 다시 불러 측정 창) → test PASS → reviewer APPROVE → Queen 재측정 → 게이트 8/8 | `a644dfb`·`39039e8`(2) |
   | P8-T16 2단계 CI OSV 점검 보강·이미지 빌드 잡 | `T-20261120-225611-2c19` | developer → test PASS → reviewer APPROVE → 게이트 8/8 | `84e0122`·`9b6bb34`(2) |
   | P8-T19 스킬 `taskflow-release-check` | `T-20261120-225611-c934` | developer(리허설) → test PASS → reviewer c1 APPROVE → Queen 이 돌려보냄 → c2 REQUEST_CHANGES → c3 APPROVE → 게이트 8/8 | `a40eaff`..`3ea4954`(4) |

   - **Queen 재검증**(main `3ea4954`): 백엔드 2430·실패 0, P-21 54/54 · 웹 957 · 전체 E2E 133 통과(격리 확인) · 가드 셋(문지기 필터 경로 검사·비 REQUEST 래퍼·상태 사용 수 힌트) 깨면 빨강·복원하면 녹색 (D-114).
   - 동작 변화: 업로드 두 경로 밖의 multipart 는 보안 체인 다음·해석 전에 415(D-052 변경 — 사용자 승인), 오류 응답을 만드는 디스패치는 multipart 를 해석하지 않음 · 대시보드·목록 개수 문장의 계획이 통계에 따라 바뀌지 않음.
   - 새로 정한 것: B13 리뷰 R1 받아들임(선택성 필터의 비용은 프로젝트 크기가 상한) · 풀스택 리허설은 P8-T24 때 · 새 카드 P8-FIX-B14(18차 리뷰 low 묶음).
   - 사고: Queen 이 B13 측정 창 안에서 팩토리 테스트를 돌림(재측정으로 해결). 게이트는 모두 첫 실행에 통과.
   - 정리: worktree 4개는 이 문서 커밋 뒤에 제거한다(사람 승인 — 브랜치 `jf/T-20261120-225611-fb0c`·`-8340`·`-2c19`·`-c934` 는 남김). 풀스택은 띄우지 않았다(P8-T24 때).
20. ✅ **19차**(2026-11-21 15:46 생성 → 작업자(두 worktree 동시, B14 측정 표지) → 게이트 T18 19:25·B14 19:34 → Queen 마무리, simple 둘, 커밋 방식 D-094 기본값 B — 작업자 커밋 6개(커밋마다의 승인: 사용자가 대화에서 "여섯 다 승인함") → cherry-pick 2 명령):

   | 카드 | 팩토리 task | 경로 | main |
   |---|---|---|---|
   | P8-T18 최종본 릴리스 체크리스트(+ 스킬·testing-strategy §3.4.1) | `T-20261121-154620-b282` | developer → test PASS → reviewer APPROVE → 게이트 8/8 | `c353043`·`e1461a2`·`ef1a0e7`(3, fast-forward) |
   | P8-FIX-B14 18차 리뷰 후속(테스트·JavaDoc·주석) | `T-20261121-154620-1c41` | developer(턴 한도 → 다시 불러 끝냄) → test PASS → reviewer APPROVE → 게이트 8/8 | `873746f`·`7c0636d`·`68347ca`(3) |

   - **Queen 재검증**(main `68347ca`): 백엔드 2431·실패 0, P-21 54/54 · 웹 957 · 전체 E2E 133 통과(격리 확인) · 가드 둘(게이트 등록의 디스패치 종류·게이트 415 본문) 깨면 빨강·복원하면 녹색 (D-115).
   - 동작 변화: 없음(문서·테스트·주석).
   - 새로 정한 것: L41(바깥 헬스 경로 없음 — 사용자) · 체크리스트 최종본의 리뷰 low 셋은 Queen 이 이 문서 정리에서 고침 · B14 리뷰 low·info 는 후속 후보.
   - 벗어난 것: B14 ⑧ 이 CI 가 보내는 좌표에 공개 픽스처 좌표 하나를 더해 api.osv.dev 로 보냄(사용자에게 알림). 게이트는 모두 첫 실행에 통과.
   - 정리: worktree 2개는 이 문서 커밋 뒤에 제거한다(사람 승인 — 브랜치 `jf/T-20261121-154620-b282`·`-1c41` 는 남김). 풀스택은 띄우지 않았다(P8-T24 때).
21. ✅ **20차 — P8-T24 Phase 8 게이트**(2026-11-21 21:16~22:47, Queen — main 체크아웃 `060b805`, 팩토리 작업 없음, 스킬 `taskflow-release-check` 순서): 위 "Phase 8 게이트" 표 — **통과**(D-116). G3 성능 측정 창 → G1·G2·웹·Redocly·actionlint → S2 빈 기록 가드 둘(Queen) → E1~E3 → G16 → E2E(G8 두 번 → G9 → G11) → 풀스택(C1·C2·G13·C5 — 사용자 승인) → 정리(사용자 승인 — 이번 실행 볼륨 4개까지). 미실행·미검증: G10(내려받기 승인 없음)·G15·E4(원격 없음)·C6(새 마이그레이션 없음). P8-T13 2단계는 연기 — 한계 L14. 커밋: 이 기록 한 커밋(사람 승인). 다음: 사람의 결정 — 버전·태그·원격·push.
22. ✅ **21차**(2026-11-22 09:17 생성 → 작업자 셋(동시) → 게이트 B15 12:09·F8 12:20·T27 12:56 → Queen 마무리, simple 셋, D-094 B — 작업자 커밋 9개("아홉 다 승인함") → cherry-pick 3 명령):

   | 카드 | 팩토리 task | 경로 | main |
   |---|---|---|---|
   | P8-FIX-F8 리눅스 360px 영어 화면(DEF-20261122-01) | `T-20261122-091734-a9d6` | developer(DejaVu 재현) → test PASS → reviewer APPROVE → 게이트 8/8 | `9c12941`(fast-forward) |
   | P8-FIX-B15 B14 리뷰 후속 + E4 정보 출력 | `T-20261122-091734-0512` | developer(+ Queen 덩어리 D) → test PASS → reviewer APPROVE → 게이트 8/8 | `2b8316d`..`7eee90e`(4) |
   | P8-T27 nginx 앞단 셋 | `T-20261122-091734-07e8` | developer → c1 APPROVE → Queen 되돌림 → c2 APPROVE → Queen 되돌림 → c3 APPROVE → 게이트 8/8 | `6c1ea30`..`4548d5b`(4) |

   - **Queen 재검증**(main `4548d5b`): 백엔드 2431·실패 0, P-21 54/54 · 웹 957 · 전체 E2E 133 · 가드(게이트 415 의 Accept) 빨강 → 녹색 · **풀스택 E2E 133 — 새 nginx 를 거쳐, 429 줄 0 / 18,329**, nginx 400 problem·추적 ID 가 로그에 · 개발 DB 다이제스트 그대로 (D-119).
   - 동작 변화: 좁은 화면 영어의 두 라벨이 줄바꿈 · nginx — 인증 본문 64k·머리 10 s/본문 15 s·IP 당 처리 중 256 → 429, nginx 자체 오류는 problem+json(보안 헤더·접근 로그에 같은 추적 ID).
   - 사고: T27 cycle 2 팩토리 test 의 웹 단위 테스트 하나가 부하로 시간 초과 → 환경, 조용한 때 다시 PASS · Queen 의 첫 가드 코드가 컴파일되지 않음(다시 돌림).
   - 정리: worktree 3개 제거·브랜치 삭제(main 에 들어간 것 확인 뒤)·F8 재현용 Playwright 이미지 삭제(사람 승인). 공개 저장소는 이 문서 커밋 뒤 다시 만들어 push.
23. ✅ **v1.0.0**(2026-11-22 — D-120): 공개 사본 다시 → main push → 원격 CI 2차 run 45013630852 잡 5개 녹색(e2e 133 — F8 확인) → 태그 `v1.0.0`(로컬 `9a4b57e` · 공개 `446b7ea`) → 라이선스 MIT(`LICENSE`·계약 `info.license` — Redocly 경고 0, 계약 테스트 26) → 이 문서 커밋 → GitHub Release. 사용자 결정: 여기서 멈춤(유지보수).

## Phase 7 진행 기록 (카드: `implementation-plan.md` §5F)
1. ✅ **Phase 7 카드화**(2026-11-06 — §5F, D-081): 대상 4 오퍼레이션(`getDashboardOverview`·`listMyTasks`·`listOverdueTasks`·`getProjectDashboard`) → 계약 89/89, 계약·스키마 변경 예상 없음. 카드 P7-T01 백엔드 dashboard(+ 2단계 P6-S-02) · P7-T02 프런트 · P7-T03 대표 규모 시드·성능(1·2단계) · P7-T04 E2E · P7-T05 보안 · P7-T06 게이트. 경계: dashboard 는 범위·조합만, 판정식·투영은 task 의 새 공개 API `TaskDashboardQueries`(판정식 한 곳 — `TaskCounting`). 범위 파라미터는 교집합, 보관된 접근 가능 프로젝트는 200·빈 결과. 동시 작업자 최대 3, 전부 worktree, Queen 메모 `queen/p7/agents.md`.
2. 🔧 **1차 배정**(2026-11-07, main `cb8e7d1`): **P7-T01 1단계**(backend — 1단계 커밋까지 보고 후 대기, 2단계 P6-S-02 는 병합 뒤 같은 worktree) · **P7-T02**(frontend — FakeApi) · **P7-T03 1단계**(database-engineer — 시드·기존 오퍼레이션 측정, 2단계는 P7-T01 1단계 병합 뒤). 모두 격리 worktree·로컬 커밋. P7-T01 에 project·workspace·workflow·identity·milestone 의 **읽기 전용 메서드 추가만** 사전 승인(기존 동작 불변, 보고 필수). 진행 메모 = 스크래치 `p7-t0{1,2,3}/progress.md`, Queen 메모 `queen/p7/agents.md`. 세션이 끊기면: `git worktree list` 의 `agent-*` 브랜치 커밋 = 작업자 진행분.
3. ✅ **P7-T02 프런트**(worktree 5 커밋 → main cherry-pick `bd9d071..6484a03`, 범위 = `apps/web/src`·`tests` 41 파일): SCR-04 통합 대시보드(`/` — 내 담당 카테고리 수·지연·임박 수, 지연 목록("내 담당만" = `assigneeId`), 마감 임박 목록, 프로젝트 진행률 카드, 빠른 추가), SCR-05 내 업무(`/my-tasks` — 열린 범주 기본·`includeClosed` 전환·정렬·페이지 URL), SCR-08 개요 탭의 프로젝트 대시보드(수치 전부 `getProjectDashboard` 한 응답). 120초 폴링·숨은 탭 멈춤·포커스, 지연 일수 = 서버 `today` − 마감일, 쿼리 키는 `taskKeys.all`·`projectKeys.lists()` 아래(기존 무효화 그대로) — D-082. 작업자 가드 17곳 빨강. **Queen 재실행 main: lint 0 · typecheck 0 · test 847(70 파일) · build 성공**, Queen 가드 2곳(지연 일수를 브라우저 날짜로·숨은 탭 폴링) → 7 빨강 → 원복 54/54. 접근 이름 목록 = 스크래치 `p7-t02/e2e-access-names.md`(P7-T04 에 전달). worktree·브랜치 정리. 게이트 때 문서: testing-strategy §13.8·TS-07(예정 파일 `tests/lib/progress.test.ts` 대신 기존 `format.test` + RTL), ADR-006 체크리스트(대시보드 120초), SCR-08 개요 탭 수치 출처. 남은 위험: 실제 서버 연동·axe 는 P7-T04.
4. ✅ **P7-T01 1단계 백엔드 dashboard**(worktree 4 커밋 → main cherry-pick `71f8919..c551ca9`): 새 모듈 `com.taskflow.dashboard`(application·presentation.rest — SQL 없음) 4 오퍼레이션, task 공개 API `TaskDashboardQueries`, project 읽기 API `ProjectScopeQueries`(미리 승인한 읽기 추가), 계약 4개 implemented → **89/89**. 테스트: `DashboardAggregationIntegrationTest`(오라클 — 테스트가 직접 계산, 시간대 UTC−12·UTC+14), `DashboardApiIntegrationTest`, `DashboardSqlStatementCountIntegrationTest`(6/6·6/6·6/6·4/4), `DashboardDueSoonWindowIntegrationTest`(ADR-012 §8 #4), `DashboardSnapshotIntegrationTest`(REPEATABLE_READ). 작업자 가드 9종 빨강. **Queen 재실행 main `clean build`: 1925 테스트·197 묶음·실패 0·건너뜀 0**(2분 38초), Queen 가드 2곳(보관 프로젝트 제외·목록의 보관 Task 제외 빼기) → 7 빨강 → 원복 21/21. 확정 사항 D-083. 게이트 때 문서: architecture-overview §3.1(project 행 `ProjectScopeQueries`·task 행 `TaskDashboardQueries`), testing-strategy §13.8·TS-07·TS-12·TS-14·E-19(실제 클래스·문장 수·E-7 예외 컨텍스트), ADR-012 §8 #4 체크, ADR-011 §3.3 첫 사용처, schema-specification §3 대시보드 SQL 모양, README·CLAUDE.md 테스트 수.
5. 🔧 **2차 배정**(2026-11-07, main `61e6575`): **P7-T04** E2E(격리 worktree — E2E 독점, 렌더 기록은 testing-strategy §13.8 아래·§12 는 P7-T03 몫) ∥ **P7-T05** 보안 검토(격리 worktree — `security/**`·security-review Phase 7 절) ∥ P7-T03 1단계(진행 중). 대기: **P7-T01 2단계**(P6-S-02 + 판정식 한 곳 — 자리가 나면 새 backend 작업자, 기준 main) → 병합 뒤 P7-T03 2단계(대시보드 NFR-122·EXPLAIN + 마감 작업 재측정). 진행 메모 = 스크래치 `p7-t0{3,4,5}/progress.md`.
6. ⏸ **사용량 한도로 중단**(2026-11-07 06:15): **P7-T03 1단계**(대표 규모 시드 `database/seed/`·perfTest 16 — 판정 항목 전부 기준 안) → main cherry-pick `a6dcfe7..9506fe2` — **Queen 검증 대기**(clean build + perfTest 결과 = 스크래치 `queen/p7/main-9506fe2.load`·`-build.log`·`-perf.log`; 녹색이면 D-084(시드 형식·날짜 기준·NFR-121 해석·D-072 문턱 32 유지) 기록·T03 worktree 정리, 빨강이면 원인 확인). T03 발견 DEF-20261107-01(`counts` 집계 `tasks` 전체 훑기)·02(`milestonesOfTasks` 인덱스 전체 훑기) → P7-T01 2단계로. 실행 중이던 작업자: **P7-T04** E2E · **P7-T05** 보안 · **P7-T01 2단계**(새 작업자 — P6-S-02·판정식 한 곳·계획 고정) — 각자 worktree(`git worktree list`)·진행 메모 `p7-t04`·`p7-t05`·`p7-t01b/progress.md`, Queen 메모 `queen/p7/agents.md`. 재개: 진행 메모·worktree 커밋 확인 → 이어가기(SendMessage) 또는 새 작업자 + 인계 → P7-T01 2단계 병합 → P7-T03 2단계(새 작업자) → 수정 라운드 → P7-T06 게이트.
7. ✅ **P7-T03 1단계 Queen 검증**(main `9506fe2`): clean build 1925 테스트·197 묶음 녹색, perfTest 16/16 녹색 → D-084, T03 worktree·브랜치 정리. **재개**(2026-11-07 11:10): 세 작업자 모두 5시간 한도로 멈췄었다 — P7-T04(E2E-11 커밋 `e11be0e` 까지)·P7-T05(탐색 단계 — 미커밋 임시 탐색 클래스만)는 이어가기, P7-T01 2단계는 읽기만 하고 멈춰 worktree 가 자동 정리됨 → 같은 지시로 새 작업자.
8. ✅ **P7-T04 E2E**(worktree 5 커밋 → main cherry-pick `9b8960d..406d178`): E2E-11 신규·E2E-02 Phase 7 확장·axe Phase 7 12검사 serious/critical 0·누적 30(기존 29 단언 완화 0)·preview 1회·`npm run e2e:render` 기록 1회·가드 7곳. 작업자 전체 1회 30/30(flaky·skipped 0, teardown `48 accounts in taskflow_e2e, 0 in taskflow`). Queen main: lint 0·typecheck 0·`playwright --list` 30. 결정 D-085: AC-267(지연·임박 수 → 해당 목록) 구현 → **P7-FIX-F1**, 보드 2,000 카드 렌더(F-1)는 **Phase 8**, E2E-05 시간 위험은 게이트 저부하 실행. worktree·브랜치 정리. 연속 2회·게이트 preview 는 P7-T06.
9. 🔧 **P7-FIX-F1**(2026-11-07 배정, main `2373156`): AC-267 — SCR-04 의 내 담당 지연 수·마감 임박 수 → 해당 목록(격리 worktree, E2E-11·E2E-02 확인 허용 — 지금 E2E 작업자는 이것뿐). 실행 중(3): P7-T05 보안 · P7-T01 2단계(새 작업자) · P7-FIX-F1.
10. ✅ **P7-T05 보안 검토**(worktree 6 커밋 → main cherry-pick `44a998b..e0f7ce4`): 새 보안 테스트 53(`DashboardAccessSecurityTest` 42·`Phase7DashboardInputSecurityTest` 7·`Phase7QueryDecodingHttpSecurityTest` 4 — 재현 6은 현재 동작 녹색), security-review Phase 7 절. CRITICAL·HIGH 0, 권한 우회·노출 0. **Queen 재실행 main `clean build` 1978·200 묶음 녹색**, Queen 가드(보관 프로젝트 제외 빼기) → 5 빨강 → 원복. 결정 D-086: P7-S-01(MEDIUM — 쿼리 디코딩 500·로그 위조) + P7-S-02·03·05(LOW — 쿼리 스칼라 엄격화) → **P7-FIX-B1**, P7-S-04(접근 프로젝트 수 비용) → Phase 8. worktree·브랜치 정리.
11. 🔧 **P7-FIX-B1**(2026-11-07 배정, main `b6acc70`): P7-S-01(쿼리 디코딩 → 보안 체인 앞 400 `MALFORMED_REQUEST`, 로그에 값 없음) + P7-S-02·03·05(쿼리 UUID·날짜·정수 엄격화 — D-071 원칙, README §2·§4) — 격리 worktree, E2E 금지(FIX-F1 이 E2E 를 쓴다). 실행 중(3): P7-T01 2단계 · P7-FIX-F1 · P7-FIX-B1. 다음: 2단계 병합 → P7-T03 2단계(새 작업자 — 대시보드 NFR-122·마감 작업 재측정·접근 프로젝트 수 축) → 수정 병합 → P7-T06 게이트.
12. ✅ **P7-T01 2단계**(worktree 4 커밋 → main cherry-pick `2c3cd4a..678b22a`): P6-S-02 마감 후보 쌍 키셋(40k 첫 실행 3,065 → 1,236 ms)·조인 고정·진행 가드, 판정식 한 곳, 계획 고정(`countsByProject`·`countsByAssignee`·`countsByTask`·`milestonesOfTasks` — DEF-20261107-01·02). **Queen 재실행 main `clean build` 1988·202 묶음 녹색**, Queen 가드(키셋 `id > ?` 빼기) → 7 빨강 → 원복. 결정 D-087(V10 보류). 이어서 같은 작업자: 지연 목록 COUNT·SELECT 계획 고정(모든 테넌트 지연 996행 → 접근 범위). 게이트 때 문서: security-review P6-S-02 조치됨, ADR-012 §3.6 후보 조회 방법, schema-specification 인덱스 사용 기록.
13. ✅ **P7-FIX-F1**(AC-267 — worktree 1 커밋 → main cherry-pick `2ed3a8c`): SCR-04 의 내 담당 지연·임박 수 → 해당 목록(지연 = `overdueMine=true` + 초점, 임박 = 초점). 작업자 E2E 전체 30/30·가드 8곳. **Queen 재실행 main FE 4종 녹색(857/70)**, Queen 가드(지연 링크의 `overdueMine` 빼기) → 5 빨강 → 원복. D-088. worktree·브랜치 정리. 게이트 때 문서: testing-strategy §13.8 F-2 해소, CLAUDE.md 프런트 테스트 수.
14. ✅ **P7-T01 2단계 추가 — 지연 목록 계획 고정**(main cherry-pick `3f74674`): `listOverdueTasks` COUNT·SELECT → 접근 범위 인덱스(모든 테넌트 지연 996행 → 범위 1,650행, "내 담당만" 은 32 → 1,650행·약 3 ms — 수용, D-087). **Queen 재실행 main clean build 1988·202 녹색**(보안 테스트 포함). T01 2단계 worktree·브랜치 정리.
15. 🔧 **재개**(2026-11-07 17:10 — 5시간 한도로 둘 다 정지했었다): **P7-FIX-B1** 은 이어가기(미커밋 필터·처리기·테스트가 worktree 에 있음 — 녹색이 되면 바로 커밋 지시). 작업자가 찾은 같은 종류의 문제(PATCH·PUT·DELETE 폼 본문의 잘못된 퍼센트 인코딩 → Boot `FormContentFilter` 에서 500·ERROR, 비로그인 도달)를 범위에 넣음 — `spring.mvc.formcontent.filter.enabled: false`(JSON 전용 API) + 회귀 테스트(Queen 승인). **P7-T03 2단계** 는 읽기만 하고 멈춰 worktree 가 정리됨 → 같은 지시로 새 작업자(기준 `fbd22c5`). 실행 중(2): P7-FIX-B1 · P7-T03 2단계. 게이트 문서 일부 선반영(`fbd22c5` — architecture-overview·ADR-006/011/012·security-review P6-S-02), vault 적립 5건.
16. ✅ **P7-FIX-B1**(worktree 5 커밋 → main cherry-pick `7c3b3d4..8fd0a4a` + Queen 계약 설명·README §19): P7-S-01(쿼리 해석 필터 — 400 `MALFORMED_REQUEST`, 값 없는 INFO 한 줄)·`FormContentFilter` 끔·P7-S-02·03·05(쿼리 스칼라 엄격화). 새 테스트 150, 재현 5 뒤집힘. **Queen 재실행 main clean build 2,138·210 녹색**, FE typecheck·lint 0, Queen 가드(필터 무력화) → 4 빨강. D-089, security-review P7-9(조치 결과 — MEDIUM 0, LOW 미조치 P7-S-04 → Phase 8). worktree·브랜치 정리. 남은 작업: P7-T03 2단계(실행 중) → P7-T06 게이트.
17. ✅ **P7-T03 2단계**(worktree 2 커밋 → main cherry-pick `195b348..3cffcb9` — 2026-11-07 18:17 `/Volumes/myDisk` EPERM 으로 한 번 끊겼다가 Warp 재실행 뒤 재개): 대시보드 NFR-122 15 변형·`DashboardOracle`·실행 계획 가드·마감 작업 재측정·접근 프로젝트 수 축(기록). D-090.
18. ✅ **P7-T06 게이트**(Queen, 18:31~18:50): 위 "Phase 7 게이트" 표 — 전 항목 통과. 문서: testing-strategy §13.8 게이트 표·V-20·V-21·클래스 이름, README·CLAUDE.md 수, implementation-plan §5F, 이 문서.

## Phase 6 진행 기록 (완료 — 카드: `implementation-plan.md` §5E)
1. ✅ **Phase 6 카드화**(2026-11-01 — `implementation-plan.md` §5E, D-073): 대상 15 오퍼레이션(활동 이력 1·댓글 4·첨부 6(댓글 첨부 업로드는 collaboration 이 처리)·알림 4) + 알림 생성(리스너·스케줄) → 계약 84/88. 카드 P6-T01 attachment · P6-T02 collaboration(P6-T01 뒤) · P6-T03 notification + 활동 이력 · P6-T04 프런트 · P6-T05 E2E · P6-T06 보안 · P6-T07 게이트. 이음매 이벤트 `collaboration.application.event.CommentCreated` 를 계획 커밋에 둠. ADR-008·ADR-012 의 Proposed 항목 확정(자체 형식 판별·저장 키·임시 파일, 이미지 치수 상한은 MVP 제외, 알림 dedupe 키·작업 주기). 문서 정리: D-052 의 의존성 422 순서를 D-066 으로 Superseded 표시하고 계약 `addTaskDependency` 설명에 순서(순환 → 상한)를 적음.
   - 순서: 1차 **P6-T01(worktree) ∥ P6-T03(메인 트리) ∥ P6-T04(worktree)** → P6-T01 병합 뒤 P6-T02 → 백엔드 병합 뒤 P6-T06 ∥ 전체 병합 뒤 P6-T05 → 수정 → P6-T07. 동시 작업자 최대 3.
   - 진행 기록:
     1. 🔧 2026-11-01 1차 배정(main `f4336a5`): **P6-T01** attachment(격리 worktree — 로컬 커밋), **P6-T03** notification + 활동 이력(메인 트리 — 작업자는 커밋하지 않음), **P6-T04** 프런트 협업(격리 worktree). 진행 메모 = 스크래치 `p6-t0{1,3,4}/progress.md`, Queen 메모 `queen/p6/agents.md`. 세션이 끊기면: 메인 트리의 `apps/api` 미커밋 변경 = P6-T03 진행분, worktree 는 `git worktree list`.
     2. 🔧 2026-11-01 밤 5시간 사용량 한도로 셋 다 정지 → 재개: P6-T03(메인 트리 미커밋 15 파일)·P6-T04(worktree 커밋 `70ca86c`)는 멈춘 지점부터 이어 감, P6-T01 은 문서만 읽은 상태라 worktree 가 자동 정리돼 새 작업자로 다시 배정(앞 작업자 메모 3건 — U-06 문구 ↔ 계약, 바이너리 응답 계약 검증, 실제 HTTP 컨텍스트 — 전달).
     3. ✅ **P6-T03 notification + 활동 이력**(메인 트리 → 커밋): `listTaskActivities`·알림 4 오퍼레이션 `implemented`(계약 누적 74/88), 리스너 2(`TaskAssigneeChanged` → `TASK_ASSIGNED`, `CommentCreated` → `COMMENT_REPLIED`/`TASK_COMMENTED`), 마감 임박·지연 작업(`DueReminderService` + `@Scheduled` 스위치), task 공개 API `TaskNotificationQueries`. 새 테스트 52, 가드 깨뜨려 보기 18회 빨강(녹색이던 1건은 단언 강화 — 작업자). Queen: 범위(task·notification·`application.yml` 의 `taskflow.notification` 절·계약 5줄·`NotificationApi`) + 범위 밖 1건(`support.IntegrationTest` 에 스케줄 끄기 — 승인), 리스너 수신자 규칙 코드 확인, **재실행 `clean build` 1526 통과**. 확정 사항 D-074, 문서 정정(ADR-012 §3.4·시퀀스의 키, overview 이벤트 표, 스키마 명세 키 예시).
     4. ✅ **P6-T02 1단계**(worktree 6 커밋 → main `7e2b433`..`154eb88`): 댓글 4 오퍼레이션(계약 누적 **83/88**), `CommentCreated` 발행, 댓글 → 알림 종단·본문 카나리(DB 본문 NULL·이력·감사·로그)·대댓글 500·권한·IDOR·보관·잠금 경쟁 테스트(새 49), 가드 깨뜨려 보기 16가지 빨강(작업자). **Queen 재실행 main `clean build` 1762 통과(173 스위트 — 첨부 모듈과 함께)**. 🔧 2단계 지시: main 위로 rebase → Task 잠금을 task 새 공개 API(`TaskComment*`)로 이전, `uploadCommentAttachment`(첨부 API 를 트랜잭션 밖에서·댓글 쪽은 Task 행을 다시 잠그지 않음 — 공유 → 배타 승격 교착 방지), 댓글 삭제 → 첨부 소프트 삭제 연쇄, 목록의 첨부 묶음 조회, 교착 테스트. 작업자가 찾은 DEBUG 로그의 거부 값 노출(기본 INFO 에서는 없음)은 P6-T06 으로.
     4b. ✅ **P6-T02 2단계**(worktree 4 커밋 → main fast-forward `d5d8201`): `uploadCommentAttachment`(collaboration 이 처리 — 첨부 API 를 트랜잭션 밖에서, 댓글 쪽은 Task 행을 다시 잠그지 않음), 댓글 삭제 → 첨부 소프트 삭제 연쇄, 목록·수정 응답의 `attachments` 묶음 조회, Task 잠금을 task 새 공개 API `TaskComments`(+ 포트·JDBC 어댑터 — 승인)로 이전. 새 테스트 20(경쟁 9종 × 8회 교착 0 — 승격을 일부러 넣으면 실제 1213 재현), 가드 깨뜨려 보기 6가지 빨강(작업자). **Queen 재실행 `clean build` 1782 통과(176 스위트)** → **Phase 6 백엔드 15 오퍼레이션 완료, 계약 84/88**. 확정 사항 D-077.
     5a. ✅ **P6-T06 보안 1단계**(첨부·알림·활동 이력 — worktree 6 커밋 → main `358a825`..`29f1d7d`): **CRITICAL/HIGH 0**, 권한 우회·데이터 노출 0, MEDIUM 2·LOW 1 — P6-S-01 지운 첨부의 파일이 디스크에 남음(올리기 → 지우기 반복으로 디스크 소모), P6-S-03 `mariadb-java-client` 3.5.10 OSV 권고(악성 DB 서버의 LOCAL INFILE 파일 읽기 등 — 3.5.11 수정), P6-S-02 마감 작업 청크마다 창 전체 재정렬. 반증: 첨부 권한 74셀·업로드 파일명 트릭 17종·다형식 23종·CSRF·실제 Tomcat 413/400 존재 비노출·임시 파일 정리, 알림 IDOR·접근 회수, 활동 이력. 새 테스트 34(재현 1·관찰 2는 현재 동작 고정), 가드 깨뜨려 보기 27회. Java SCA 첫 실행(OSV 공개 API — 좌표만). 결정 **D-078**(S-01·S-03 은 수정 라운드에서 고침, S-02 는 Phase 7). 🔧 2단계(댓글·DEBUG 로그 거부 값) 진행 중.
     5b. ✅ **P6-T05 E2E**(worktree 5 커밋 → main `feb2a23`..`1142d17`, 충돌 없음 — Queen 검토: 저장소 삭제는 런처 전용 `attachments-XXXXXX` 만(`requireAttachmentStore`), CI 는 주석만, 제품 코드 변경 0): E2E-10 댓글·첨부(ko), E2E-12 첨부 주소 직접 열기(404·401 — ko·en), SCR-16 알림 흐름, 런처가 실행마다 새 임시 첨부 저장소(`TASKFLOW_STORAGE_DIR` — 멈출 때 삭제)·마감 알림 작업 끄기, teardown 이 첨부 행 ≤ 파일·작업 미실행을 확인. 작업자 최종 1회 28 중 25 통과·**실패 3 = DEF-1 단독**(단언 8)·flaky 0, 가드 깨뜨려 보기 7곳 빨강. testing-strategy 의 Phase 6 결과·실제 테스트 클래스 이름·U-06/Q-19 정정 반영. Queen: main FE lint·typecheck 0. **연속 2회·preview 는 DEF-1 수정 뒤 게이트에서.**
     5e. ✅ **P6-FIX-F1**(DEF-1 수정 → main `595d606`): 헤더 알림 링크 이름이 배지 글자를 괄호 밖 낱말로 담는다("알림, 읽지 않음 1", 99 초과 "알림, 읽지 않음 99+ (정확히 150개)" — 새 키 하나, ko·en), 단위 11 추가, 작업자 E2E 1회 **28/28**·flaky 0·axe serious/critical 0, 가드 2가지 빨강. **Queen 재실행 main FE lint·typecheck·test(772, 62 파일)·build 통과.** 체크리스트 공백 6건은 P6-FIX-B1 에.
     5f. ✅ **P6-FIX-B1**(새 작업자 — worktree 3 커밋 → main `52afe8d`..`5987266`, 충돌 없음): P6-S-01 — 첨부 삭제·댓글 삭제 연쇄 모두 커밋 뒤 파일 삭제(`afterCommit` — 롤백이면 남김, 실패는 ID·키만 WARN), 다운로드 ↔ 삭제 경쟁 404, `LocalFileStorage.open` 채널 하나. P6-S-03 — Connector/J **3.5.11**(BOM 덮어쓰기 유일 예외) + JDBC URL `allowLocalInfile=false`(중간자 프록시 테스트 포함). 체크리스트 공백 6건 테스트 + ArchUnit **AR-16a·b**. 새 테스트 27, 가드 깨뜨려 보기 12가지 빨강(작업자). Queen: 코드 검토(커밋 뒤 콜백·경쟁 404·채널), E7 범위 결정 **D-079**, D-002·D-025·D-007a 정정, ADR-002·008·012·overview 갱신. **재실행 main `clean build` 1848 통과(184 스위트, 드라이버 3.5.11 selected by rule)**, ArchUnit 21. ⚠ 파일이 실제로 지워지게 되어 E2E teardown 의 "첨부 행 ≤ 파일"이 지운 행까지 세던 것을 **살아 있는 행만** 세게 Queen 이 고침(`global-teardown.ts` — 실패 방향 "파일 < 살아 있는 행"은 그대로라 GB-5(저장소 경로 미전달 → 파일 0)는 여전히 걸린다 — 매 실행 살아 있는 첨부가 6개). **Queen E2E 1회(main `34bdc8f` + teardown 수정): 28/28 통과(1.7m)·flaky 0·axe serious/critical 0**, teardown `44 accounts in taskflow_e2e, 0 in taskflow` · `6 live rows … 6 files`(전에는 7 행·7 파일 — 지운 댓글의 PDF 파일이 실제로 지워짐: P6-S-01 을 실제 스택에서도 확인) · 마감 알림 실행 0. 부하 1분 평균 4.9 → 16.0(보안 작업자 빌드 동시).
     5g. ✅ **P6-T06 보안 2단계**(새 검토자에게 인계 — worktree 5 커밋 → main fast-forward `49faa6d`): 댓글·댓글 첨부 — **CRITICAL/HIGH 0**, 권한 우회·데이터 노출 0, MEDIUM 1·LOW 2: **P6-S-04** 댓글 목록 한 응답에 크기 상한 없음(최상위 ≤100 × 대댓글 ≤500 × 본문 10,000자 — 실측 스레드 12개 174 MB·할당 1 GB), **P6-S-05** `org.springframework.web` DEBUG 가 거부된 비밀번호·CSRF 토큰·128자 넘긴 재설정 토큰(진짜 토큰이 남아 계정 탈취 가능)을 원문으로 남김, **P6-S-06** 짝 없는 서로게이트가 `?` 로 조용히 바뀜. 새 보안 테스트 3 클래스 22개, 가드 깨뜨려 보기 23회, 1단계 P6-S-01·S-03 을 조치됨으로 갱신(OSV 재조회 — 3.5.11 권고 0). **Queen 재실행 main `clean build` 1870 통과(187 스위트).** 결정 **D-080**: S-04 = 응답 상한(스레드마다 대댓글 앞쪽 5건 + `replyCount`, 나머지는 새 오퍼레이션 `listCommentReplies` — 계약 88 → 89, Queen 승인), S-05·S-06 도 지금 고침. 계약 패치는 `scratchpad/p6-fix-b2/d080-contract.patch`(백엔드 응답 스키마 검증기 때문에 백엔드 구현과 함께 main 에).
     5h. 🔧 **P6-FIX-B2**(백엔드 — 계약 패치 첫 커밋, S-04 목록 상한·`listCommentReplies`, S-05 로거 고정·`CsrfTokenResponse.toString`, S-06 전역 서로게이트 400, 재현 3개 뒤집기, 매트릭스) ∥ **P6-FIX-F2**(프런트 — 같은 패치, "답글 N개 더 보기") 배정(둘 다 main `9435b88` 기준). 병합 뒤 Queen: 백엔드 clean build·FE 4종·E2E → 게이트(P6-T07).
     5c. ✅ **main 빨강 1건 해소**: 보안 1단계 테스트를 올린 뒤 `Phase6AttachmentAccessSecurityTest#theMatrixCoversEveryImplementedAttachmentOperation` 이 실패했다(1단계 작성 뒤 `uploadCommentAttachment` 가 `implemented` 가 됐는데 매트릭스에 없음 — 가드가 의도대로 잡음). P6-T06 2단계 첫 커밋(M-30·M-31·삭제/보관 판정 순서 5행, 작업자 가드 G23 빨강 확인) → main `49f277f`. **Queen 재실행 main `clean build` 1821 통과(181 스위트)**.
     5d. 🔧 2026-11-02 아침 사용량 한도로 넷 다 정지 → 재개: **P6-T05 E2E** 는 SendMessage 로 마무리(커밋·전체 1회·보고 — 연속 2회·preview 는 게이트에서 Queen). **P6-T06 2단계**는 새 검토자에게 인계(앞 검토자의 탐색 결과 — DEBUG 로그 거부 값 노출 CONFIRMED·짝 없는 서로게이트 `?` 치환·응답 크기 측정 중 — `scratchpad/p6-t06/progress.md`). **P6-FIX-B1**(P6-S-01 커밋 뒤 파일 삭제 — 첨부·댓글 연쇄, P6-S-03 Connector/J 3.5.11·`allowLocalInfile=false`)은 worktree 가 변경 없음으로 정리돼 새 작업자로 재배정. ⚠ **DEF-1**(P6-T05 발견 — 제품 결함): 헤더 알림 배지 링크의 `aria-label`("알림 (읽지 않은 알림 1개)")이 보이는 숫자 "1" 을 담지 않아 axe `label-content-name-mismatch`(serious) — 미읽음이 있을 때만 보여 Phase 5 까지의 E2E 에서는 안 났고, **지금 main 의 E2E-04 도 빨강**(E2E 는 P6-T04 병합 뒤 아직 Queen 이 안 돌렸다). 프런트 수정(`NotificationBell.tsx`)은 P6-T05 마무리 뒤 배정. 게이트 전까지 E2E 는 한 작업자만(포트·`taskflow_e2e` 하나).
     5. ✅ **P6-T04 프런트 협업**(worktree 5 커밋 → main `dbdaade`..`4e07958`): 댓글 스레드(텍스트로만 렌더링·한 단계 답글·수정 표시·삭제 자리표시·권한별 메뉴), 첨부(XHR 업로드 — 진행·취소·CSRF 헤더 1회 재시도, 미리보기는 `previewable` 일 때만, 다운로드, 거부 안내 4종 + 파일 이름), 활동 이력 탭, 알림 화면 + 헤더 배지 60초 폴링(숨은 탭 멈춤). 새 테스트 102, 가드 깨뜨려 보기 19건 빨강(작업자). Queen: 범위(`apps/web/src`·`tests` 만, 새 패키지 없음), 기존 테스트는 가짜 응답 추가·자리 표시 → 실제 화면 이동뿐, main 의 `apps/web` = 브랜치 끝과 동일, **재실행 lint 0 · typecheck 0 · test 761(62 파일) · build**(Task 상세 청크 gzip 17.0 kB). 확정 사항 D-075. 접근 이름 = 스크래치 `p6-t04/e2e-access-names.md`. 실제 백엔드 연동은 E2E 에서 처음 확인.
     6. ✅ **P6-T01 attachment**(새 작업자 — worktree 9 커밋 → main `3b14865`..`9c71c01`, 충돌 없음): 첨부 5 오퍼레이션(계약 누적 **79/88**), 자체 시그니처 판별·파일명 정규화·형식 이중 검사·저장 키·로컬 저장소·임시 파일 → 원자적 이동, multipart 오류(깨진 multipart 400·413 이 경로 404 보다 먼저 — README §2.2), collaboration 공개 API(`storeForComment`·`softDeleteByComment`·`listByComments`), task 새 파일 `TaskAttachments`. 새 테스트 187(실제 HTTP 10 포함), 가드 깨뜨려 보기 11가지 빨강(작업자). Queen: 범위(attachment·`TaskAttachments`·`GlobalExceptionHandler` 처리기 1개·`application.yml` 의 multipart·attachment 절·계약 5줄·README) + 범위 밖 1건(`support.IntegrationTest` 의 테스트 저장소 — 승인), 남은 결함(한글 긴 파일명 413)은 **Queen 이 Tomcat 파트 헤더 4KB 로 고침**(테스트를 계약 동작으로 바꾸고 설정을 빼면 빨강 확인). **재실행 main `clean build` 1713 통과(164 스위트)**. 확정 사항 D-076.
2. 넘겨받을 것: P5-T06 검토 제안(활동 이력 API 가 `DEPENDENCY_*`·`MILESTONE` 스냅샷을 누구에게 보이는지, P5-S-01 이전의 "보관 뒤 이력"), 깨진 multipart → 400 `MALFORMED_REQUEST`(D-049·D-052), Phase 6 의존성(프런트 업로드 등) 점검, 응답 압축·쓰기 레이트 리밋(Phase 8 — 첨부가 커지기 전에 검토), Mantine 대화상자·메뉴 axe moderate/critical(열린 상태) — Phase 8 접근성 전수 점검, D-072 의 남긴 것.

## Phase 5 진행 기록 (완료 — 카드: `implementation-plan.md` §5D)
- 대상 14 오퍼레이션(task 7 — 보드·상태 변경·타임라인·일정 변경·의존성 3 / milestone 7) + `listTasks` 의 `milestoneId` 필터·`TaskSummary.milestone` 완성 → 계약 69/88. 새 마이그레이션 없음 예상(V5·V7 에 이미 있음).
- 모듈 경계(D-064): task 는 milestone 테이블을 읽지 않는다 — 조회 SPI `task.application.spi.TaskMilestoneLookup`(milestone 구현), `Milestone.taskCounts` 는 task 가 센다, milestone 의 Task 검증·잠금·이력은 task 의 새 공개 API. 의존성·마일스톤 연결은 Task `version` 을 바꾸지 않는다.
- 순서: 1차 **P5-T00 간트·드래그 스파이크 ∥ P5-T01 백엔드 task(메인 트리) ∥ P5-T02 1단계 백엔드 milestone(worktree)** → P5-T00 결정(D-002·ADR-009) 뒤 P5-T03 프런트 리스트·칸반(공용 선행 커밋 먼저 — 한도 상수·뷰 내비·쿼리 키) → 자리가 나면 P5-T04 프런트 간트·마일스톤 → P5-T01 커밋 뒤 P5-T02 2단계(SPI 배선) → P5-T06 보안 ∥ P5-T07 성능 → P5-T05 E2E → 수정 → P5-T08 게이트. 동시 작업자 최대 3.
- 넘겨받은 것(Phase 4 → 카드에 반영): `changeTaskStatus` 의 `TransitionPolicy.assertAllowed`·상태 행 잠금 순서(P5-T01), 경로에 프로젝트가 없는 `/milestones/{id}` 등의 P4-T05 방식 IDOR(P5-T02·P5-T06), 프런트 날짜 입력 min/max(P5-T03·P5-T04), 보드 응답 상한 2,000·`truncated`(P5-T01), 상태 30개 전환 표 렌더 측정(P5-T03).
- 진행 기록:
  1. 🔧 2026-11-01 1차 배정(main `324b2b3`): **P5-T01** 백엔드 task(메인 트리 — 작업자는 커밋하지 않음), **P5-T02 1단계** 백엔드 milestone(격리 worktree — 브랜치 로컬 커밋 후 대기), **P5-T00** 간트·드래그 스파이크(스크래치 `p5-t00/` 만). 진행 메모 = Queen 스크래치 `p5-t0{0,1,2}/progress.md`. 세션이 끊기면: 메인 트리의 `apps/api` 미커밋 변경 = P5-T01 진행분, worktree 는 `git worktree list`.
  2. ✅ **P5-T02 1단계**(worktree 커밋 `c0566a2` → main cherry-pick `4efbe2f`, 충돌 없음): 마일스톤 7 오퍼레이션 + SPI `TaskMilestoneLookup`·task 공개 API(`TaskMilestoneLinks`·`TaskMilestoneStatistics`), 새 테스트 57, 가드 깨뜨려 보기 11곳 빨강(작업자). Queen 재실행 worktree `clean build` 1232 통과, 범위 확인(milestone·`TaskMilestone*`·spi·`MilestoneApi`·계약 7줄만). 확정 사항 D-065.
  3. ✅ **P5-T01 백엔드 task**(커밋 `02096f5`): 7 오퍼레이션(계약 누적 62 → 1단계 포함 **69/88**), 새 테스트 66, 가드 깨뜨려 보기 G1~G5 빨강 + REPEATABLE READ 확인(작업자). Queen 검토: 범위(task·`TaskApi`·E-19 테스트·계약 7줄), `GUARD-BREAK` 0, 상태·일정 변경이 `update` 를 그대로 부름, 의존성 판정 순서·잠금. Queen 재실행 `clean build` 1241 통과. 확정 사항 D-066.
  4. ✅ **main `4efbe2f`(P5-T01 + P5-T02 1단계) Queen 재실행 `./gradlew clean build` 1298 통과**(126 스위트, 실패·건너뜀 0).
  5. 🔧 2026-11-01 재개 뒤 배정: **P5-T00** 스파이크 이어하기(새 작업자 — 앞 작업자는 사용량 한도로 정지, 진행 메모 `p5-t00/progress.md` 에서 이어 감), **P5-T03** 프런트 리스트·칸반·허브(격리 worktree — 1단계 '공용 선행' 커밋을 Queen 이 먼저 main 에 올림, 드래그는 P5-T00 결정 뒤), **P5-T02 2단계** 배선(새 backend 작업자, 메인 트리 — 미커밋 변경 = 2단계 진행분).
  6. ✅ **P5-T02 2단계 배선**(커밋 `00be452`): `milestoneId` 필터(SPI 의 연결 Task ID 집합 — task SQL 은 milestone 테이블을 읽지 않음), 모든 Task 투영의 `TaskSummary.milestone`(응답마다 묶음 한 번, 보관 마일스톤도 표시), `Timeline.milestones` + `taskCounts`, 판정식·"오늘"을 `task.application.TaskCounting` 한 곳으로. 새 테스트 8(배선·`taskCounts` 3곳 일치·뷰 일관성·E-19), 가드 깨뜨려 보기 4곳 빨강(작업자), 지운 단언은 모두 같은·더 강한 단언으로 대체(Queen 대조). 계약 `listTasks` 설명의 옛 문구 정정(구조 동일 — Queen 비교). **Queen 재실행 `clean build` 1306 통과(128 스위트)**. → **Phase 5 백엔드 14 오퍼레이션 완료, 계약 69/88**. 남은 위험: 마일스톤당 연결 Task 수 상한이 없어 필터·집계의 IN 목록이 연결 수에 비례(P5-T07 측정 대상), project 모듈 쪽 "오늘"·진행률 계산은 별도(3곳 일치 테스트가 어긋남을 잡는다).
  7. 🔧 P5-T06 보안 검토 배정(격리 worktree, main `00be452` 기준).
  8. ✅ **P5-T00 스파이크**(이어하기 작업자 — 보고서 스크래치 `p5-t00/spike-report.md`): 간트·칸반 드래그 모두 **자체 구현, 추가 패키지 없음** → **D-067**(커밋 `336acca` — D-002 표·ADR-009 §1·§3.6 Accepted·§4.2 결과 반영). Queen 확인: frappe-gantt 막대 이름 `innerHTML`(`bar.js:226`)·SVAR 무료판 기능 차단 코드 실재, 앱 날짜 입력이 네이티브라 대화상자 방식과 일치.
  9. ✅ P5-T03 **공용 선행 커밋**(`9010e41` → main `9823e8d`): 한도 상수·`ProjectViewNav`·Task 투영 쿼리 키. Queen 재실행 프런트 lint 0 · typecheck 0 · **test 489**(42 파일) · build. P5-T03 에 드래그 결정 전달.
  10. 🔧 **P5-T04** 간트·마일스톤·Task 상세 의존성/마일스톤 배정(격리 worktree, `9823e8d` 기준).
  11. ✅ **P5-T03 프런트 리스트·칸반·허브**(worktree `7fb60f0`·`57f8b0b` → main `d178319`·`0ad77d3`): SCR-09 리스트(필터·정렬·페이지·열 URL, 잘못된 주소 안내, 빈 상태 2종), SCR-10 보드(메뉴 + 포인터 드래그 — D-067, 낙관적 이동·원위치·낭독·`truncated`·이동 불가 표시·VIEWER 비활성), 뷰 허브, 지연·임박 라벨, 날짜 min/max. 가드 깨뜨려 보기 14곳 빨강(작업자). Queen: 금지 경로 변경 0, main 의 `apps/web` = 브랜치 끝과 동일, **재실행 lint 0 · typecheck 0 · test 583(48 파일) · build**(보드 청크 gzip 6.89 kB). 확정 사항 D-068. 접근 이름 = 스크래치 `p5-t03/e2e-access-names.md`. worktree 정리.
  12. ⏸ P5-T07 성능 — 첫 배정 작업자가 5시간 사용량 한도로 진행 0 에서 멈추고 worktree 도 자동 정리됨 → 보안 수정(P5-FIX-B1) 뒤 기계가 조용할 때 다시 배정(2만 Task·밀집 그래프 시나리오 추가).
  13. ✅ **P5-T06 보안 검토**(worktree `d7d5051` → main `b9aec3c`): **CRITICAL/HIGH 0, MEDIUM 2·LOW 3 CONFIRMED** — P5-S-04 타임라인 간선·경고 배열 무제한(간선 98,725 → 응답 40.8 MB·테스트 JVM OOM), P5-S-05 `subtask_count` 상관 서브쿼리가 전체 훑기(2만 Task 보드 44~58 s), P5-S-01 의존성 삭제 ↔ 보관 경쟁, P5-S-02 연결이 남의 Task 행 잠금을 기다림, P5-S-03 쿼리 불리언 관대. 반증: 권한 매트릭스 126셀·경로 IDOR 134셀·남의 ID 94사례·`milestoneId` 필터·CSRF 50셀·대량 할당·JSON 엄격·원자성. 새 테스트 146(재현 4개는 현재 동작 고정 — 수정 때 뒤집음), 가드 깨뜨려 보기 21건. **Queen 재실행 main `clean build` 1452 통과(133 스위트)**. 결정 **D-069**(다섯 건 모두 수정). 중간에 사용량 한도로 멈춰 SendMessage 로 재개.
  14. ✅ **P5-FIX-B1 보안 수정 5건**(D-069·D-071): `subtask_count` 집계 한 문장(2만 Task 보드 약 51 s → 64~87 ms), 타임라인 간선 응답 상한 5,000·의존성 추가는 필요한 간선만(간선 98,725 타임라인 40.8 MB → 3.56 MB, 추가 약 200 ms → 14~38 ms), 의존성 삭제 프로젝트 행 잠금, 연결·부모 Task 의 소속 확인 뒤 잠금, 쿼리 불리언 `true`/`false` 만. 재현 테스트 4종을 계약 동작으로 뒤집음(Queen: 지운 단언은 모두 결함 동작 단언 — 대체 단언 확인), 가드 깨뜨려 보기 17회(작업자), 계약 설명 3곳(구조 동일 — Queen 비교). **Queen 재실행 `clean build` 1471 통과(138 스위트)**. 문서 정정(D-064·D-066·ADR-009 §3.2·§3.4·계획 카드의 "삭제는 잠금 없음"), `security-review.md` P5-9. 남은 같은 종류(workflow 상태 공유 잠금 오라클) → P5-FIX-B2.
  15. ✅ **P5-T04 프런트 간트·마일스톤·Task 상세 섹션**(worktree 6 커밋 → main fast-forward `fbd6c0a`, 두 번 rebase 충돌 없음): SCR-11 간트(자체 구현 ARIA grid·포인터 드래그·키보드 일정 대화상자·화살표·경고·마커·일정 없음 목록·필터), SCR-12 마일스톤(CRUD·완료·보관/복원·연결/해제·409 사전 확인), SCR-14 마일스톤·의존성 섹션. 가드 깨뜨려 보기 7종 빨강(첫 시도에서 녹색이던 롤백 가드 → 결함 수정 `b758f4d`). 실제 Chromium 점검(1440·800 px, 서울·LA) axe serious/critical 0(작업자). Queen: 금지 경로 변경 0, 기존 테스트는 가짜 응답만 추가·라우트 단언은 자리 표시 → 실제 화면으로 이동, **재실행 lint 0 · typecheck 0 · test 659(55 파일) · build**(간트 청크 gzip 9.64 kB + CSS 1.27 kB). 확정 사항 D-070. 접근 이름 = 스크래치 `p5-t04/e2e-access-names.md`. → **Phase 5 프런트 화면 완료.**
  16. ✅ **P5-T05 E2E**(worktree 2 커밋 → main fast-forward `2faffe1`): E2E-07(ko·en — 드래그·키보드 메뉴·새로고침 유지·리스트 일관성·`completedAt`·보관 미표시·금지 전환 원위치), E2E-08(서울·LA 두 번 — 드래그 이동·길이·키보드 대화상자·시작 > 마감 차단·의존 어긋남 경고·일정 없음 목록·하루 밀림 없음), E2E-09(마일스톤 생성·연결·다른 마일스톤 업무의 사전 확인 → 해제 → 연결·진행률·간트 마커·의존성 추가·순환 거부·삭제), E2E-02 확장(완료 필터·주소 유지), preview 실행기 `npm run e2e:preview`. 작업자 실행(P5-FIX-B1 반영 main): **`npm run e2e` 연속 2회 25/25**(ko 18 + en 7, 재시도·flaky·skipped 0, teardown "39 accounts in taskflow_e2e, 0 in taskflow") + **preview 25/25**(web 4175 → API 8091 → `taskflow_e2e`), 새 화면 axe serious/critical 0, 기존 단언 변경 0, 가드 깨뜨려 보기 7곳 빨강(GB-3 은 LA 실행만 잡음), 제품 결함 0. 개발 DB 의 e2e 계정 130건은 D-058 이전(2026-10-25) 잔재 — 그대로 둠. ⚠ P5-FIX-B2 미포함 → 게이트에서 Queen 재실행.
  17. ✅ **P5-FIX-B2**(workflow): 남의 상태 ID 로 보낸 Task 쓰기 3종·상태 보관 대체 상태가 그 행 잠금을 기다리던 것 → 소속 판정 뒤 잠금(D-071 조치 기록), 회귀 `ForeignStatusLockSecurityTest` 3, 가드 깨뜨려 보기 4건 빨강, 잠금 SELECT 14문장 전수 조사(남김 1 — 설계상 필요). 작업자 `clean build` 1474.
  18. 🔧 **P5-T07** 성능(새 작업자, worktree `2faffe1` 기준).
  - 세션이 끊기면: worktree 는 `git worktree list`(P5-T03·P5-T06), 스크래치 `p5-t0*/progress.md`, Queen 메모 `queen/p5/agents.md`.

## Phase 4 진행 기록 (완료 — 카드: `implementation-plan.md` §5C)
1. ✅ **P4-T03 프런트**(worktree 최종 커밋 `eb0ceb9` → main cherry-pick `4411594`, 범위 = `apps/web/src`·`tests` 56 파일): 워크플로 탭·필드 설정 화면·업무 생성/상세의 유형별 필드 입력, D-060(두 경로 + 묶음 오류 + 정의 재조회)·D-062(이미 가진 보관 옵션 유지)·P4-T01 동작 반영. 가드 깨뜨려 보기 7곳 빨강(작업자). **Queen 재실행 main: lint 0 · typecheck 0 · test 468(40 파일) · build 성공**. 접근 이름 목록 = Queen 스크래치 `p4t03-e2e-access-names.md`(E2E 작업자에게 전달). 남은 위험: 실제 브라우저의 키보드·DATETIME 입력·보관 옵션 숨김(E2E 로), 상태 30개 전환 표 870칸 렌더 성능 미측정.
   - ✅ **P4-T04 E2E**(qa-engineer — 커밋 "test(e2e): E2E-05 …"): E2E-05 신규(ko, 15단계 — 6유형 필드 생성·키 형식/중복·불변 키·유형·키보드 순서·계정 시간대 DATETIME·옵션 보관과 D-062 유지·보관 옵션 새 지정 422·필드 보관/복원 값 재노출), E2E-06 확장(ko·en — 필수 필드 화면 검사·서버 422 `CUSTOM_FIELD_REQUIRED`·열린 폼에서 필수로 바뀐 경우·채워 저장). 가드 깨뜨려 보기 7곳 빨강(작업자), 단언 완화 0(Queen 이 지워진 단언 8줄 대조 — 모두 옮기거나 강화). 찾은 제품 결함 1(axe — `0a3f0d4` 로 수정). **Queen 재실행 `npm run e2e` 연속 2회 19/19**(ko 13 + en 6, unexpected·flaky·skipped 0, teardown "34 accounts in taskflow_e2e, 0 in taskflow"). E2E 에 넣지 않은 것(RTL·통합이 담당): 옵션 순서, 보관 필드 키 재사용 409, MULTI_SELECT·BOOLEAN 입력, 열람자 읽기 전용, 활성 50 복원 422. 남은 위험: 칸별 타이핑 날짜 입력·서머타임, 다중 선택 칩 키보드, Chromium 1280×800 만.
   - (이전 기록) P4-T03 1차 보고 도착 = 로컬 커밋 `ca79781`(apps/web/src·tests 만 56 파일), lint·typecheck·build 0, **test 458**(333 → +125, 3회 연속), 가드 4곳 빨강(작업자). P4-T01 동작 안내(보관·기본 지정 뒤 version 증가, `isDefault` true 만, `TRANSITION_NOT_ALLOWED`)를 반영하려고 **재개 중** → 끝나면 Queen 재실행·검토 → cherry-pick. 2차 = `d5a2cb3`(amend, test 466 — P4-T01 동작 7건 반영). **보관 옵션 판정은 D-062 로 확정**(이미 가진 보관 옵션은 다시 보내도 됨, 새 지정만 422 — 계약 원문 "새로 선택할 수 없고"·P4-T02 구현과 일치) → 프런트 사전 차단 제거를 3차로 요청(진행 중).
2. ✅ **P4-T01 백엔드 workflow**(커밋 — 아래 "P4-T01 workflow" 커밋): 5 오퍼레이션 `implemented`(계약 누적 **47/88**), 새 테스트 90(보안 매트릭스 `WorkflowStatusAccessSecurityTest` 45 포함), 가드 깨뜨려 보기 10곳 빨강(작업자). **Queen 재실행 main `./gradlew clean build` 913 통과(88 스위트, 실패·건너뜀 0 — 다른 작업자 빌드와 동시 부하)**. Queen 검토: 계약 변경 = 상태 표시 5줄, 기존 테스트·공용 지원 수정 0, `TaskService` 는 전환 검사 3줄 + 생성자 인자, 계약 밖 판단(400 → 404 순서·보관 멱등·`isDefault const true`)은 README §2.2·§215·계약과 일치, project 새 파일 4개(`ProjectSettingsService`) 승인(W1). 확정 사항 D-061. 문서 제안(overview §3.1·§4.3, ADR-011 §3.4·§8, testing-strategy TS-04·L-06·M-16/17, 계약 `archiveWorkflowStatus`·`replaceWorkflowTransitions` 설명)은 P4-T06 문서 정리로.
   - ✅ **P4-T02 백엔드 customfield**(worktree 커밋 `fef5ba2` → main cherry-pick `a31957a`, 충돌 없음): 8 오퍼레이션 `implemented`(계약 누적 **55/88**), `CustomFieldValueService.apply`·`clearUserValues` 실제 구현, `CustomFieldValueQuery.valuesFor` 로 Task 응답에 활성 필드 값, 새 테스트 117(보안 `CustomFieldAccessSecurityTest` 69 포함), 가드 깨뜨려 보기 6곳 빨강(작업자). **Queen 재실행 main(P4-T01 + P4-T02) `./gradlew clean build` 1030 통과(97 스위트, 실패·건너뜀 0)**. Queen 검토: 계약 = 상태 표시 정확히 8줄, `GUARD-BREAK` 0, 수정한 기존 테스트 = javadoc 2 + `CustomFieldValueInputsTest`, 범위 밖 새 파일 1(`task.application.CustomFieldUserLookupProvider` — SPI 구현, 승인). 확정 사항 D-062(보관 옵션 판정 정밀화 포함). vault 노트는 작업자가 경로 가드에 막혀 Queen 이 대신 적립.
   - (이전 기록) P4-T02 백엔드 customfield(격리 worktree `.claude/worktrees/agent-a6ac385b5ed132f9a`, 기준 26a42bb, 브랜치 로컬 커밋) — 2026-10-31 배정, 카드 §5C 그대로 + D-059 넘김(`findDefaultForShare` 단건화)·D-060. 통합 순서: P4-T01 커밋 → P4-T02 cherry-pick(둘 다 `openapi.yaml` 의 자기 `x-taskflow-status` 줄만 바꿈) → main `clean build`. 세션이 끊기면: 메인 트리의 `apps/api` 미커밋 변경 = P4-T01 진행분, worktree 들은 `git worktree list` 로 확인.
   - ✅ Phase 4 문서 정리(solution-architect — 사용량 한도로 마지막 검증 단계에서 멈춰 Queen 이 검증을 마침, 커밋 `291e7ce`): 계약 설명 20개(구조 동일 — `description` 문자열을 뺀 파싱 비교, 이름이 `description` 인 속성 스키마는 비교에 포함), README §9·순서·위치, overview §3.1·§3.3·§4.3, ADR-002·004·011, testing-strategy. Queen 검증: 계약 테스트 24 통과, 새로 적은 클래스 이름 전부 존재, 고친 표 열 수 일치.
   - ✅ **E2E-05 가 잡은 axe 결함 수정**(Queen, 커밋 `0a3f0d4`): 공용 `Section` 이 id 를 제목에만 달아 필드 설정 "옵션" 토글의 `aria-controls="field-options"` 가 없는 요소를 가리킴(aria-valid-attr-value critical) → Section 루트에 id(앱의 Section id 17개 유일 확인), RTL 회귀 1(가드 깨뜨려 보기 빨강 확인). 프런트 **469** 통과.
   - (재개 기록) 2026-10-31 저녁 사용량 한도로 P4-T04·P4-T05·문서 작업자가 동시에 멈춤 → 문서는 Queen 이 마무리, P4-T04·P4-T05 는 SendMessage 로 멈춘 지점부터 재개(작업 트리 상태 확인: `GUARD-BREAK` 0, E2E 서버 8091·5174 가동 중).
3. ✅ P4-T04 E2E(위 1 의 하위 항목) ∥ P4-T05 보안 검토 → 수정 라운드.
   - ✅ **P4-T05 보안 검토**(worktree 커밋 `b22e631` → P4-FIX-B1 과 함께 main `3cb43f2` 로 병합): **CRITICAL/HIGH/MEDIUM 0**, LOW 2 CONFIRMED — P4-S-01(JSON 스칼라 강제 변환이 계약 타입을 넓힘, 11/11), P4-S-02(DATETIME 연도 0000 → 0001·윤초 :60 → :59 조용히 변경). 반증된 것: 경로에 프로젝트가 없는 쓰기 8종 × 대상 상태 96칸 IDOR(필드 단위 404 동일), 판정 순서, 암묵 MANAGER 강등 즉시 반영, D-062 우회 6경로, 남의 필드 ID 오라클, USER 값, CSRF 13종, FK → 500 경로 없음. 새 테스트 19(의도된 재현 빨강 2), 가드 깨뜨려 보기 20건. 결정 D-063.
   - ✅ **P4-FIX-B1**(backend-engineer — worktree 커밋 `c047076`, 검토 커밋과 합쳐 main `3cb43f2` — 중간 빨강 커밋을 남기지 않으려고 하나로): P4-S-01 전역 강제 변환 차단(`application.yml` 속성 3 + `JsonInputConfiguration`), P4-S-02 날짜·시각 범위(`DateTimeTexts`, 사용자 정의 필드 + Task·프로젝트 날짜), 계약 설명 16곳(구조 동일 — Queen 재검증). 새 테스트 126, 가드 깨뜨려 보기 11건 빨강(작업자). Queen 확인: 두 커밋의 18 파일이 브랜치 끝과 main 에서 동일. 확정 사항은 D-063 "수정 라운드" 항목(`1.0` 거부 유지, 쿼리 필터 날짜 범위 제외, 프런트 min/max 는 Phase 5).
4. ✅ **P4-T06 게이트 = 통과**(아래 "Phase 4 게이트" 표). 문서: `security-review.md` P4-9, README·CLAUDE.md 테스트 수, testing-strategy TS-09 해소, API README §7(JSON 타입·날짜 범위).
5. ✅ **Phase 5(업무 뷰 — 리스트·칸반·간트) 카드화 완료**(2026-11-01, `implementation-plan.md` §5D·D-064 — 위 "다음 작업" 절). 카드화 때 넘겨받은 것: `changeTaskStatus` 는 `TransitionPolicy.assertAllowed` + 상태 행 잠금 순서(D-061·보안 제안 2), 경로에 프로젝트가 없는 `/milestones/{id}` 등은 P4-T05 방식 IDOR, 프런트 날짜 입력 min/max(D-063), 보드 상한 2,000·`truncated`(D-048 A-04), 상태 30개 전환 표 렌더 성능.

## 실행한 빌드·테스트 (Queen 재실행, 최종)
| 일시 | 명령 | 결과 |
|---|---|---|
| 2026-10-25 | `cd apps/api && ./gradlew build` | exit 0 — 269 테스트 통과(마이그레이션 69) |
| 2026-11-07 | Phase 7 게이트: `cd apps/api && ./gradlew clean build` · `./gradlew perfTest` · `cd apps/web && npm run lint/typecheck/test/build` · `npm run e2e` ×2 · `npm run e2e:preview` | 모두 exit 0 — 백엔드 2138(210 스위트)·perf 19·프런트 857(70 파일)·E2E 30/30 ×2·preview 30/30(위 "Phase 7 게이트" 표) |
| 2026-11-06 | Phase 6 게이트: `cd apps/api && ./gradlew clean build` · `./gradlew perfTest` · `cd apps/web && npm run lint/typecheck/test/build` · `npm run e2e` ×2 · `npm run e2e:preview` | 모두 exit 0 — 백엔드 1904(192 스위트)·perf 8·프런트 791(63 파일)·E2E 29/29 ×2·preview 29/29(위 "Phase 6 게이트" 표) |
| 2026-10-25 | `cd apps/web && npm ci && npm run lint && npm run typecheck && npm run test && npm run build && npm run e2e` | 모두 exit 0 — 테스트 58, e2e 1 |
| 2026-10-25 | `./gradlew bootRun` + `npm run dev` + curl | health UP, 프록시 401/403 problem 확인 |
| 2026-10-25 | `docker run rhysd/actionlint:1.7.12 -no-color` | 오류 0 |
| 2026-10-25 | 문서 검증 스크립트(요구사항·테스트 전략·ADR·검토자 A) | 문제 0(의도된 차이·오탐 제외) |

## 실패한 테스트
### DEF-20261122-01 리눅스 러너에서 폰 360×740 영어 화면 두 곳이 넘친다
| 항목 | 내용 |
|---|---|
| 발견 | 2026-11-22 · 첫 원격 CI(run 44957347757 — 공개 저장소, D-118) · NFR-065·화면 점검 · `apps/web/e2e/p8-viewports.spec.ts` — `SCR-12 milestones 360×740 (en)`, `SCR-15 a comment`·`SCR-15 an attachment 360×740 (en)` · Queen |
| 원인 분류 | 코드(배치 — 추정: 리눅스 글꼴 폭에서 줄바꿈 없는 요소가 넘침, **확인 안 함**) |
| 심각도 | 보통(작은 화면 영어에서 가로 스크롤·깨진 컨트롤 — 우회 가능) |
| 재현 | GitHub 러너(ubuntu-24.04)의 `CI=1 npm run e2e` — 131 통과 · 2 실패. macOS Chromium 은 133 통과(D-116) |
| 조치 | ✅ **P8-FIX-F8**(21차 — main `9c12941`, D-119: 두 라벨 줄바꿈, 리눅스 브라우저(DejaVu Sans) 재현 빨강 → 녹색). 최종 확인 ✅ 2차 원격 CI e2e 133(D-120) |

- 이력: `ContractDriftTest.errorCodesMatchTheContract` — 백엔드 ErrorCode 12 vs 계약 49→54, 의도된 게이트 → P1-T06 동기화로 해소

## 미해결 위험·이슈
| 항목 | 상태 / 대응 |
|---|---|
| WBS V11 배포 (D-128 배포 창) | ⏸ **사용자 보류** — V11 은 되돌릴 수 없다(기존 부모 날짜를 활동 행 없이 덮어씀). 내부망 :8083 에는 사용자의 진행 결정과 서버 DB 덤프 뒤에만, V11 릴리스 노트와 함께. 개발 DB `taskflow` 도 WBS-14 게이트 전에는 `bootRun` 하지 않는다(위 "WBS 카드" 절) |
| WBS 계층 경로 LOW 둘 (D-134) | ✅ **사용자 결정(2026-12-08)** — WBS14-S-01 복원의 부드러운 자손 한도(D-128)는 그대로(문서화한 릴리스 한계, LOW), WBS14-S-02 `moveTask` 레이트 리밋 없음은 D-093 ① 그대로(새 한도 없음) — 코드 변경 없음(`security-review.md` WBS14-3). 전체 `npm audit` 의 dev 전용 critical 1·moderate 7 은 ✅ 고침(WBS-15 part A — `typescript-eslint` 8.75.0, `npm audit` 0, WBS14-4) |
| 루트 `.env.example` 없음 | 템플릿 정본은 `deploy/env/taskflow.env.example`(D-056). 루트에도 원하면 사용자가 `cp deploy/env/taskflow.env.example .env.example` |
| Flyway 12.4 ↔ MariaDB 12.3 | "검증된 최신(11.7)보다 새 버전" 경고만, 실제 적용·테스트 정상(D-038) |
| Java 의존성 취약점 점검 | ✅ **CI 에 추가**(P8-T16 1단계 — main `db85adf`..`63c776b`, D-104: OSV-Scanner v2.7.1 이미지 다이제스트 고정, 런타임 CRITICAL·HIGH·UNKNOWN·판정 불가 → 실패). 남은 것: **GitHub 원격 실행 미실행**(push 필요 — 첫 원격 실행 때 익명 ghcr pull·api.osv.dev 확인), 빌드 스크립트 클래스패스의 commons-lang3 3.16.0 MODERATE(경고만 — 카드로 올릴지 사용자 결정), T16 2단계 입력(C2-R1·R2·R4·R5) |
| 보드 기본 정렬(우선순위 랭크)·제목 검색 성능 | ✅ 대표 규모 실측(P7-T03 — Q13 2,500 보드 p95 35 ms·Q3b 제목 검색 p95 ≤ 13 ms, D-084). 리스트 기본 정렬이 D-051 인덱스를 쓰지 않음(Q12)은 Phase 8 후보 |
| 세션 쿠키 심기(계정 혼동) | ✅ 중복 이름 방어 P8-T06(main `b7b9432`·`1302297`, D-099 — 같은 이름이 둘 이상이면 값을 모두 버림·보낸 세션 삭제·비정본 만료, 만료 머리 이름당 1,024 B). ✅ **`__Host-` 접두사 P8-T26**(main `f271bb4`..`6758598`, D-111 — 운영 `__Host-TASKFLOW_SESSION`·`__Host-XSRF-TOKEN`, 덮으면 기동 거부, 풀스택 브라우저 확인): 형제·상위 도메인의 하나 심기는 닫힘. 남은 것: 같은 호스트 다른 포트(`__Host-` 로도 못 막음 — 배치 규칙) · 깊은 좌표 변종은 만료 못 해 매번 재로그인(수용 — DoS 맞바꿈) |
| 깨진 multipart → 500 | Phase 6 에서 400 `MALFORMED_REQUEST`(D-049), multipart 413 vs 경로 404 순서 고정(D-052) |
| ZIP 내부 실행 파일·운영 악성 파일 검사 | 확장자 거부 목록·이중 검사(D-050), 운영 스캐너는 ADR-008 운영 과제 |
| 간트 UI 렌더링 방식·칸반 드래그 라이브러리 | ✅ 해소 — 자체 구현, 추가 패키지 없음(D-067, ADR-009 §3.6 Accepted) |
| 응답 압축 | ✅ **해결** P8-T01(main `6e670d0`, D-106): API 의 JSON·problem+json 이 2 KB 이상이면 gzip — 보드 1.69 MB → 87 KB(활성 2,000). csrf 응답(76 B)·첨부 본문은 비압축(크기 규칙 — operations §6.1 금지 설정). 남은 것: 압축 CPU 비용(아래 댓글 행) · 잔여 BREACH(T01 R8 — 후속 Fetch-Metadata) |
| 큰 보드·간트의 실제 브라우저 렌더 | 실제 Chromium 측정(P7-T04 — `npm run e2e:render`): 2,000 카드 보드 응답 뒤 1.28 s·긴 작업 0.92 s·메뉴 열기 216~255 ms(F-1), 간트 2,000 막대 44 ms — 보드는 Phase 8(카드마다 Mantine `Menu` → 처음 열 때 만들기, D-085) |
| 의존성 순환 판정 문턱(32) | 유지 확정 — 대표 그래프 최대 7단계·32 초과 0·순환 거부 p95 5~6 ms(P7-T03, D-084) |
| 개발 DB 의 e2e 잔재 계정 130건 | 2026-10-25(D-058 이전 Phase 2) 생성분 — 개발 데이터라 그대로(사용자가 원하면 정리) |
| 사용량 한도 | Phase 5·6 동안 5시간 한도로 여러 번, 주간 한도로 한 번(2026-11-02 → 11-06) 작업자가 멈췄다 — 짧게 남은 작업자는 SendMessage 재개, 대화가 큰 작업자는 새 작업자 + 인계, 마무리만 남은 작업자는 Queen 이 이어받아 테스트·가드·커밋(P6-S-06) |
| 첨부 고아 파일 | 커밋 직후 지우기 전 종료·지우기 실패·이동 ↔ 커밋 사이 종료 때 남는다(D-076·D-079) → **정리 작업 있음(P8-T22, D-105) — 기본 꺼짐·켜도 드라이런**(operations §7). 빈 DB 브레이크 ✅ P8-FIX-B8(D-106 — `attachments` 행이 0 이면 지우지 않고 WARN·보고만, 읽지 못한 저장소 루트는 WARN). 운영 저장소에서 켜 본 기록은 없다(미검증) |
| 첨부 용량·쓰기 레이트 리밋 | 개수 상한(Task 100·댓글 10)만 있고 용량·속도 상한 없음, 댓글 스팸 → 담당자 알림 폭주 — Phase 8(D-078·D-080) → ✅ **P8-T02**(main `0e3e6a7`..`e05b734`, D-112 — 사용자별 쓰기 한도 넷(이른 거절·커밋된 쓰기만 셈)·워크스페이스 첨부 용량 2 GiB). 남은 것: 한도는 인스턴스 하나의 메모리(ADR-005), 한 구성원이 공유 워크스페이스 용량을 다 쓸 수 있음(설계대로), 합 쿼리는 워크스페이스당 첨부 행 수에 선형(5만 행 19 ms — 다음 단계 덮는 인덱스) |
| 댓글 목록 최악 응답 | 대댓글 본문에 응답마다 1 MiB 예산(P8-T01, D-106) — 최상위 본문은 그대로(제어 문자 최악 size=100: 비압축 7.07 MB · gzip 1.09 MB). **알고 받아들인 위험**: gzip 이 최악 경우의 서버 시간을 늘린다(main 재측정 p50 20.4 → 276.4 ms) — 프로젝트 멤버 누구나 만들 수 있고 레이트 리밋 없음 → 후속 `listComments` `size` 최댓값(계약 — 사용자 결정)·최상위 본문 예산·P8-T02 |
| 운영 DB 연결 TLS·운영 로깅 정책 | TLS ✅ P8-T04(main `be6cff0`·`570d34e`, D-096 — `verify-full` + CA 고정, 필수 변수 2개). 남은 것: 약한 `sslMode` 값 허용 여부 ✅ **P8-FIX-B2 ⑤**(main `846d1a3`, D-112 — 검증 모드만, 그 밖은 기동 거부). 🔍 **남은 위험 D-112**: `spring.datasource.url` 통째 덮어쓰기만 검사 밖 (운영자가 하지 않는다). URL 변수 덧붙이기·주소별 `sslMode` 는 ✅ P8-FIX-B11 (main `1f717d5`..`41a4e52`, D-113 — 호스트 허용 목록·포트 숫자·이름/CA 경로 `& ? # ;` 거부). compose 풀스택의 CA 서명 DB 인증서 ✅ P8-T15(D-101 — 설치 때 만든 CA, 개인 키는 남기지 않음). 로깅 ✅ P8-T05(main `4bee6ed`..`84df425`, D-098 — prod ECS JSON 한 줄, CR/LF 위조 0, 민감 값 0). 남은 것: 보존 기간(사용자 결정)·운영 문서(P8-T17) |
| JSON 요청 본문 상한(P8-S-01 HIGH) | ✅ **해결** P8-FIX-B3(D-098 — 문서 2 MiB·문자열 65,536·깊이 32) + P8-T21(D-102 — 토큰 20,000, 중복 키 거부, CORP·방화벽/ERROR 400 헤더). `QueryDecodingFilter` 의 이른 400 도 보안 체인과 같은 헤더(CORP 포함) — P8-FIX-B5 ①(D-103)에서 해결 |
| 대시보드 접근 프로젝트 수 비용 | P7-S-04(LOW) — 범위를 앱에서 `IN` 목록으로 만들어 접근 프로젝트 수에 선형(1만 개 my-tasks p95 ~240 ms, 43만 개 `max_allowed_packet` 초과 500), 같은 워크스페이스 일반 구성원도 `ACCESSIBLE` 조각 때문에 느려짐 — Phase 8(범위를 SQL 로·프로젝트 생성 레이트 리밋·워크스페이스당 상한, D-086·D-090) → **D-092 = Option 2 를 줄인 안(D-110)**: 프로젝트 생성 리밋 ✅ P8-T02(D-112 — 20/시간), 워크스페이스당 상한·범위를 SQL 로는 릴리스 한계(P8-T18), P8-T03 닫음 · 🔍 **DEF-20261120-01**(D-113): 프로젝트 대시보드 상태×담당자 집계·`listTasks` 필터 개수 문장에 인덱스 고정이 없어 통계에 따라 `tasks` 전체 훑기(Queen 재측정 1/3) → ✅ **P8-FIX-B13**(main `a644dfb`·`39039e8`, D-114 — `FORCE INDEX`, 18차 Queen 재측정 전체 훑기 0) |
| 로그인 없는 multipart 해석 (P8-S-07) | `resolve-lazily: false`(D-052) 로 업로드가 아닌 경로에서도 핸들러 전에 multipart 를 해석 — 로그인 없는 POST, CSRF 토큰 없는 GET·OPTIONS(공개 인증 경로), 방화벽 거부 URL 의 ERROR 디스패치(실행). 임시 파일은 256m tmpfs(api `mem_limit` 안) — 채우기는 추정. LOW(P8-T20 2단계, D-113) → ✅ **P8-FIX-B12**(main `9038574`·`5fb4488`, D-114 — 업로드 두 경로 밖 415, 비 REQUEST 디스패치는 해석 안 함). 남은 것: 2 MB 넘게 계속 보내는 클라이언트는 이른 415 를 놓칠 수 있음(지금의 이른 401·403 과 같음), nginx `/api/v1/auth/` 본문 상한 권고 |
| JSON 본문 트리 값의 힙 보존 | 상한(문서 2 MiB·토큰 20,000)에서 요청 하나 최악 3.29 MB(문서를 채운 101자 문자열 배열 — P8-T09 2단계, D-113) · 200 스레드 ≈ 628 MiB ≈ 운영 힙 1,152 MiB 의 55 %. Task 를 고칠 수 있는 구성원만. 상한 유지(사용자 결정 2026-11-20) — 릴리스 한계 |
| `Accept-Language` 로캘 10개 초과 → 비로그인 500 | ✅ **해결**(P8-FIX-B1 — main `13d9bbc`, D-096): 엔진 밸브가 모든 요청에서 헤더를 지운다. 남은 것: `normalise()` 이중 방어 줄의 단독 테스트(P8-FIX-B2), 별도 관리 포트를 쓰게 되면 다시 확인(P8-T17) |
| nginx 뒤 IP 기준 레이트 리밋 공유 | ✅ **해결** P8-T25(main `054f51c`·`46b2974`, D-099 — prod 는 신뢰 프록시(`TASKFLOW_TRUSTED_PROXIES` — 필수)의 XFF 로 클라이언트 IP, 신뢰 밖 XFF·`Forwarded` 무시, nginx 가 전달 헤더 정리). 남은 것: 값 검사(`/0`·정규식 거부 — P8-FIX-B2 ⑩). 배포 구성 ✅ P8-T15(D-101 — compose 풀스택: API 포트 비공개·nginx `/32`, 운영 한도로 21번째 로그인 429 확인). ⚠ Docker Desktop 에서는 모든 호스트 연결이 게이트웨이 한 주소(버킷 하나) — 실제 클라이언트 IP 는 Linux 호스트·운영 앞단에서(P8-T17·P8-T20) |
| E2E-04 axe 대비 검사 불안정 | ✅ **해결**(P8-T13 ① — main `be6c5fc`, D-103): `checkScreen` 이 Mantine `Transition` 불투명 3 프레임까지 기다린다(E2E-04 ko·en 반복 6/6). |
| E2E 고부하 시간 초과 | 원인 확인(P8-T12 — testing-strategy §13.9, D-104): 지연 로딩 라우트라 화면 모듈이 도착한 뒤 주소가 바뀐다 — load 77 에서 Vite 첫 변환이 E2E-02 `toHaveURL` 5 s 를 넘었다(경쟁 아님, 시간 제한은 늘리지 않음). 게이트는 조용한 장비에서 또는 `npm run e2e:preview`. E2E 는 이제 109 테스트·4.3~5.2분(게이트 명령 제한 900 s 안) · 9차(D-105): 게이트 E2E 실패 2건이 모두 동시 실행 부하 중(load 20~43) — SCR-04~07 en 60 s 초과(평소 42 s → 긴 테스트 4개 `test.slow()`), K-3 ko(DEF-20261114-01). 게이트는 다른 suite 가 없을 때 하나씩 |
| P-21 오류 코드 보고 54 중 53 | ✅ **해결**(P8-FIX-B4 — main `b28d7c3`·`56af7ee`, D-103): 계약 밖 요청의 problem 도 `Problem` 스키마·코드→HTTP 표로 검증한 뒤 기록 → 54/54(Queen main `b87b1a2`). |
| 운영 문서·백업/복구 | ✅ P8-T17(D-102 — `docs/operations/`, 복구 리허설 2회 일치). 결정 대기: 로그·백업 보존 기간·백업 주기·보관 위치. 미검증: Linux 호스트·운영 CA 교체·오프호스트 백업·새 마이그레이션 업그레이드 되돌리기 |
| prod 로그 첫 줄이 JSON 이 아님 | ✅ **해결**(P8-FIX-B5 ⑦ — main `593ad15`, D-103): JVM 옵션을 인자 파일로 → Queen 풀스택 33줄 모두 JSON. `USE_SYSTEM_CA_CERTS` 를 켜거나 `JDK_JAVA_OPTIONS` 를 더하면 평문 줄이 다시 생긴다(operations.md). |
| 신뢰 대역 형제 속성 우회 | ✅ **해결**(P8-FIX-B6 ① — main `93f9c2c`, D-104): prod 는 `server.tomcat.remoteip.trusted-proxies` 가 있기만 해도(빈 값 포함) 기동하지 않는다(리뷰어 — 바인딩 철자 14가지 거부, Queen 가드 — 검사 빼기 → 2 빨강). |
| prod `forward-headers-strategy` 덮기 | ✅ **해결**(P8-FIX-B7, D-105) — prod 는 Boot 가 묶은 값이 `NATIVE` 일 때만 기동(어느 출처의 덮기·없음·빈 값도 거부). Queen 이 실제 이미지로 `SERVER_FORWARDHEADERSSTRATEGY=framework` 거부 확인 |
| Phase 8 화면 점검 결함 | ✅ **모두 해결** — P8-T12(D-104) 6건 중 3건은 P8-FIX-F1(D-105), 남은 3건(NFR-102·NFR-104 P0·NFR-103)과 DEF-20261114-01 은 P8-FIX-F2(D-106 — E2E `test.fail()` 0, 113 모두 통과). 후속 P8-FIX-F4(1280 경계 포커스·보조 대상 — 결함 아님 · ✅ 12차 완료, D-108) |
| E2E 날짜 입력 Tab 흔들림(DEF-20261116-01 — K-6 en·K-2 ko) | ✅ **테스트 쪽 고정 + 앱 쪽 방어**(P8-FIX-F4 settle — main `200882a`·`7c01fc6`, D-108 · P8-FIX-F5 방어 — main `b092e3c`, D-109): 원인 추정 — Mantine 9.7.3 포커스 가둠이 날짜 입력에서 나간 Tab 을 타이머로 다시 보는 동안 다음 Tab 이 먼저 처리되면 포커스가 "Cancel" 로 돌아간다(11차 K-6 en·12차 게이트 1회차 K-2 ko 트레이스와 부합). 날짜 입력에서 Tab 으로 나가는 E2E 걷기 모두 settle + Enter 전 단언(그대로). 실제 키보드 사용자 쪽은 `apps/web/src/app/focus/focus-trap-recheck.ts`(`RootLayout`)가 재검사의 늦은 이동을 되돌린다 — 강제 경쟁 E2E 가 방어 없이 ko·en 빨강·함께 초록(headless Chromium). 🔍 **남은 위험**: 코드 읽기로 찾은 한계 둘과 방어가 물러서는 경우 하나(testing-strategy §11 열린 항목 — 모두 관찰하지 않음, 물러서면 Mantine 동작 그대로) → 주석·단위 경우 ✅ P8-FIX-F6(main `964adc2`..`25aada7`, D-110 — 둘째 한계의 알려진 경우(서버 오류의 포커스)를 주석·§11 에, 되돌림 조건 둘을 단위 경우로 고정, 돌려놓기는 좁히지 않음), 남은 문구 ✅ P8-FIX-F7(main `606dcfa`·`c36d39a`, D-111 — `ErrorAlert` 포커스·닫히는 모달) — 그 뒤 리뷰의 문구 지적은 다음에 이 파일을 고칠 때. 상류(9.8.1)도 같은 코드 — 이슈 제출은 사람. 증거 팩토리 `runtime/reports/queen-wave11/b9-gate-c1-failure/`·`runtime/reports/queen-wave12/gate-c1-failure/`(테스트 CSRF 토큰이 트레이스에 — 옮기지 않음) |

## 외부 승인·자격 증명이 필요한 작업
- 운영 SMTP 자격 증명(비밀번호 재설정 메일 실제 발송) — 개발은 Mailpit
- ✅ GitHub 원격 저장소·CI 실제 실행 — 공개 저장소 `xgeekover/TaskFlow`(공개 사본), 2차 실행 녹색(D-117·D-120)
- 운영 배포·도메인·클라우드 — 범위 밖(승인 필요)
- ✅ 라이선스 MIT(D-120 — `LICENSE`, 계약 `info.license`)
