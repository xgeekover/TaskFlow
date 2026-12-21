# TaskFlow — 프로젝트 개발 지침 (CLAUDE.md)

개인 Todo 와 팀 프로젝트 관리를 하나의 웹 서비스로 제공하는 통합 업무 관리 플랫폼.
이 파일은 **상시 지침**만 담는다. 상세 설계는 아래 문서에 있고, 여기서는 참조만 한다.

| 알고 싶은 것 | 문서 |
|---|---|
| 교차 결정의 정본 (버전·ID·시간·오류·권한·보관·무결성…) | `docs/development/decision-log.md` ← **먼저 읽는다** |
| 단계·작업·파일 소유권 | `docs/development/implementation-plan.md` |
| 지금 어디까지 왔나 / 재개 방법 | `docs/development/current-status.md` |
| 요구사항·스토리·수용 기준 | `docs/requirements/` |
| 아키텍처·ADR | `docs/architecture/`, `docs/architecture/decisions/` |
| ERD·스키마 | `docs/database/` |
| API 계약 (정본) | `contracts/openapi.yaml` |
| 테스트 전략 | `docs/development/testing-strategy.md` |

## 1. 기술 스택 (변경 금지 — 바꾸려면 사용자 승인)
- Frontend: React 19 · TypeScript 6 · Vite 8 · React Router 8 · TanStack Query 5 · React Hook Form + Zod 4 · Mantine 9 · react-i18next · Vitest · React Testing Library · Playwright · ESLint 9
- Backend: Java 21 (Gradle toolchain) · Spring Boot 4.1 · Gradle 9.7 (wrapper) · Spring Security 7 · Spring Session JDBC · Spring JDBC(`JdbcClient`) · Bean Validation · JUnit 6 · Mockito · Testcontainers 2 · ArchUnit
- Database: MariaDB 12.3 LTS · Flyway · utf8mb4
- 정확한 버전은 `decision-log.md` D-002. **존재·호환성을 확인하지 않은 버전을 선언하지 않는다.**

## 2. 아키텍처 원칙
- **Modular Monolith + Clean Architecture**, REST `/api/v1`, 계약 우선(OpenAPI 3.1). 마이크로서비스로 쪼개지 않는다.
- 백엔드 모듈(`com.taskflow.<module>`): `shared identity workspace team project workflow customfield task milestone collaboration attachment notification dashboard wiki`.
- 모듈 안 계층: `domain` → `application` → `infrastructure` / `presentation.rest`.
  - `domain` 은 순수 Java — Spring·JDBC·Servlet·웹 DTO 에 의존하지 않는다.
  - `application` 은 `presentation`·`infrastructure` 를 모른다. 포트는 **경계**(영속성·파일·메일·시계·현재 사용자)에만 둔다.
  - 다른 모듈은 그 모듈의 `application` 공개 API(+`domain` 값 타입)로만 쓴다. 모듈 간 순환 금지.
  - 이 규칙은 **ArchUnit 테스트**가 강제한다. 위반하면 빌드가 실패해야 한다.
- 의미 없는 인터페이스·과한 패턴을 만들지 않는다. 구현이 하나이고 경계가 아니면 클래스로 충분하다.
- Task 는 하나의 정식 모델이다. 리스트·칸반·간트는 같은 Task 를 다르게 보여 줄 뿐이다. 개인 Todo 도 개인 워크스페이스의 Task 다.

## 3. 명령어
> 검증되지 않은 명령을 되는 것처럼 안내하지 않는다. 표준 검증 절차는 `.claude/skills/taskflow-test/SKILL.md`, 릴리스 점검 절차는 `.claude/skills/taskflow-release-check/SKILL.md`(P8-T19).

| 목적 | 명령 | 상태 |
|---|---|---|
| DB·메일 기동/중지 | `docker compose up -d --wait` / `docker compose down` (저장소 루트) | 검증됨 (2026-10-25) |
| compose 풀스택(이미지 — api·web·전용 DB) | `docker compose --profile fullstack up -d --wait --build` → http://localhost:8088 · E2E: `-f deploy/docker/fullstack/compose.e2e.yml` 을 덧붙여 다시 `up` 뒤 `cd apps/web && E2E_BASE_URL=http://localhost:8088 npm run e2e` · 정리: `docker compose --profile fullstack rm --stop --force -v web api fullstack-db fullstack-db-tls` (⚠ 풀스택에는 `docker compose down` 금지 — 개발 DB 컨테이너까지 지운다, worktree 에서 `up` 금지 — testing-strategy §3.4.1) | 검증됨 — 신규 설치·마이그레이션·풀스택 E2E 133/133(Phase 8 21차 — 새 nginx 를 거쳐, Queen main `4548d5b`, 2026-11-22; P8-T24 게이트 `060b805`) · 신규 설치·E2E 30/30 (P8-T15, Queen main `832bd2a`, 2026-11-09) · 기동 재확인 Queen main `535a814`(2026-11-14 — prod `forward-headers-strategy` native 검사, D-105) |
| 백엔드 빌드·전체 테스트 | `cd apps/api && ./gradlew build` (`./gradlew test` 는 테스트만) | 측정 — 2797 테스트(304 클래스, 실패 0 — FU-02 worktree `T-20261218-191255-b74a` 의 팩토리 게이트 c1 전체 실행, JUnit XML 2026-12-18 23:34:47; 2793 + 4 = 새 클래스 `PerformanceEnvironmentTest`(성능 기록 환경 줄의 서식 — Docker 없음, 성능 태그 없음), `MariaDbTestContainerConventionsTest` 는 같은 4 테스트에 단언만(mysqld 몫 바닥값 256 MiB) — D-139; 카드 때의 계산을 게이트의 측정으로 고쳐 적음 — FU-02 리뷰 c2-R3, D-142) · **검증됨 — 2793 테스트(303 클래스, 실패·오류·건너뜀 0 — INF-01 `T-20261213-111850-1478` 의 전체 실행(원격 Docker 호스트, `./gradlew test --rerun`) 3587 s, 팩토리 게이트 PASSED → main `e6d0b05`, 2026-12-13; 2786 + 새 테스트 7(`MariaDbTestContainerConventionsTest` 4 · `LoopbackTcpRelayTest` 3); 최대 싱글턴 메모리 709 MiB / 1 GiB·데이터 디렉터리 412 MiB / 640 MiB; 게이트 시간 제한은 저장소 밖에서 정한다; Testcontainers MariaDB 는 라벨 `sandbox=claude`·메모리/CPU 상한, `test` 태스크에서는 tmpfs 데이터 디렉터리 — D-137, testing-strategy E-20)** · 검증됨 — 2786 테스트(301 클래스, 실패·오류·건너뜀 0 — WBS-15 worktree `T-20261208-162758-33a6`, 2026-12-08, `./gradlew test --rerun` — 이 카드의 개발 실행, 판정 수는 팩토리 게이트가 다시 잰다; +1 클래스 = `SeedHierarchyCheckSqlTest`) · 그 전 2785(300 클래스 — WBS-14 worktree `T-20261208-090148-0016`, 2026-12-08, `./gradlew test` → main `cbf9706`) · 2777(297 클래스 — WBS-13 worktree `T-20261207-232118-db04`, 2026-12-08, `./gradlew build`) · 2680(285 클래스 — 위키 W14 worktree `T-20261205-184519-c962`, 2026-12-06) · 2431(Phase 8 21차 — main `4548d5b`, 2026-11-22 · P-21 오류 코드 보고 54/54 — 계약 enum 은 위키 뒤 56, WBS 뒤 57 — `SCHEDULE_DERIVED`) |
| 백엔드 성능 기록 | `cd apps/api && ./gradlew perfTest` (기본 빌드에서 빠진 `@Tag("performance")` — NFR-123, CI 게이트 아님) | 실행함(FU-02 비교 실행 1회, 2026-12-18 — D-139) — 36개(9 클래스) 중 **34 통과·2 실패**, 1h 43m 33s: 원격 Docker 호스트(LAN)에서 컨테이너 상한(1 GiB·스왑 없음·2 CPU, 데이터는 디스크) 아래 — 보고서의 "MariaDB 컨테이너 상한" 줄; 실패 = AC-389 깊이 4 잎 일정 변경 p95 339.96 ≥ 200 · NFR-122 `listProjects` p95 551.59 ≥ 500(관찰한 판정 — 기준값 그대로); 호스트 변경(왕복 평균 약 6 ms)과 상한이 섞였고 `apps/api/src/main` 은 그대로라 앱 퇴행 신호가 아니다 — 기준선은 WBS-13 그대로; 대표 규모 시드는 상한 안에서 끝까지 돌았다; 수치는 testing-strategy §12 "FU-02 비교 실행" · 검증됨 — 36개(9 클래스 — WBS-13 전체 1회, 2026-12-08 — 36/36 통과; WBS-15 는 `RepresentativeScalePerformanceTest` 한 클래스만 다시 15/15(2026-12-08 — 시드 검사 9 규칙 모두 0·시드 모양 단언, 수 그대로); 수치는 testing-strategy §12 "WBS-13 실행 결과"·D-128~D-131 "구현 결과"; 27 → 36 은 WBS 의 새 클래스 셋 `SubtreeCascadePerformanceTest`(WBS-03)·`TaskMoveRenumberPerformanceTest`(WBS-05)·`LeafScheduleRollupPerformanceTest`(WBS-06) 5 테스트와 기존 `BoardTimelinePerformanceTest`(5단계 기록·계획 가드)·`RepresentativeScalePerformanceTest`(골격 문장·골격 인덱스 쓰기 비용)에 더한 4 테스트) · 그 전 27개(6 클래스 — 위키 W14 전체 1회, 2026-12-05 — 26 통과, 새 W7 R2 테스트(위키 파일 150,000행 공유 할당량 합)는 계획 단언을 기록으로 고친 뒤 그 클래스만 다시 3/3; 25 → 26 은 W5 `WikiTreeLockContentionPerformanceTest`, 수치는 ADR-013 §3.3) · 그 전 25개(Phase 8 게이트 P8-T24 — 25/25, NFR-122 p95 최대 17.5 ms · NFR-123 54.9 ms, 계획 가드 녹색(전체 훑기 0); 4차 21개 + P8-T01 압축 2·P8-T02 용량 합 2 · P8-T09 1단계가 V10·토큰 상한 기록 추가, 대표 규모 시드 `database/seed/`·NFR-122·123) |
| 백엔드 실행 | `cd apps/api && ./gradlew bootRun` (compose DB 필요) / `./gradlew bootTestRun` (Testcontainers) | 검증됨 · ⚠ main 에는 V11(WBS — 되돌릴 수 없음)이 있다: 첫 `bootRun` 은 개발 DB `taskflow` 에 V11 을 적용하고 되돌릴 수 없다 — WBS-14 게이트 전에는 하지 않고(D-128 배포 창, 구현 계획 §5I.1), 그 뒤에도 먼저 DB 를 덤프한다. 둘러보기는 `./gradlew bootTestRun`(Testcontainers) |
| 프런트 의존성 | `cd apps/web && npm ci` | 검증됨 |
| 프런트 개발 서버 | `cd apps/web && npm run dev` (5173, `/api` → 8090) | 검증됨 |
| 프런트 빌드·린트·테스트·타입 | `npm run build` · `npm run lint` · `npm run test` · `npm run typecheck` | 검증됨 — 2086 테스트(120 파일 — 첨부 한도 화면 worktree `T-20261220-083143-bf74`, 2026-12-21, base `f120fac` = D-148 — 이 카드의 사이클 2 개발 실행, 게이트가 다시 잰다; D-147 2001 → 이 카드 +85(사이클 1 +74 — 새 파일 둘 `limits.test.ts`·`WorkspaceAttachmentLimits.test.tsx`, `AdminPage.test.tsx` 8 → 23; 사이클 2 +11 — 리뷰 A-R1 저장된 값 예외·A-R3 업로드·삭제 뒤 남은 용량·B-B3 413·B-B5 두 폼, A-R5 −1 — D-149)) · 그 전 1986 테스트(116 파일 — 문서 정리 worktree `T-20261219-215333-4449`, 2026-12-20, base `6cc8e6f` = D-146 — 이 카드의 개발 실행, 게이트가 다시 잰다; D-146 게이트 c2 도 1986/116; 1953 + 33 = D-143 +6(1959 — `wiki-markdown.test.ts` ⑦ 선형·유도·차분) · D-144 +9(1968 — 표 뒤 줄 복원·F-R1·F-R2) · D-146 +18(1986 — 사이클 1 14·사이클 2 4, 파일 114 → 116)) · 그 전 1953 테스트(114 파일 — F-FU02-1 worktree `T-20261219-080735-2f7b`, 2026-12-19 — 이 카드의 사이클 4 개발 실행, 게이트가 다시 잰다; 1937 + 16 = `wiki-markdown.test.ts` 의 위키 Markdown 변환 선형·한도 테스트 — 차분 둘·전역 격리·블록·인라인·저장 문서 모양·`tooDenseParagraph`, 사이클 2 의 표 모양 셋·읽기 차이 고정 하나(D-141 리뷰 R1–R4), 사이클 3 의 열 수가 맞지 않는 표 모양 쌍 둘(D-141 리뷰 사이클 2 R1), 사이클 4 의 번호 목록 머리 줄 + `$$` 모양 셋(D-141 리뷰 사이클 3 R1); lint·typecheck·build 0) · 그 전 1937 테스트(114 파일 — F-FU02-2 worktree `T-20261219-080735-0c0c`, 2026-12-19 — 이 카드의 주기 2 개발 실행, 게이트가 다시 잰다; 1930 + 7 = `WikiTree.test.tsx` 의 이름 바꾸기 성공·404 가 그 사이 끝나거나 바뀐 입력을 건드리지 않고 사라진 페이지 안의 새 입력만 끝내는 테스트 — 주기 1 넷·주기 2 셋(D-140); lint·typecheck·build 0) · 그 전 1930 테스트(114 파일 — FU-02 worktree `T-20261218-191255-b74a`, 2026-12-18 — 이 카드의 개발 실행, 게이트가 다시 잰다; 1929 + 1 = `WikiTree.test.tsx` 의 이름 바꾸기 409 테스트(D-139); `vite` 8.4.4 로 lint·typecheck·build 0) · 그 전 1929 테스트(114 파일 — UX-01 worktree `T-20261213-111850-8acf`, 2026-12-13 — 이 카드의 주기 2 개발 실행, 게이트가 다시 잰다; 1902 + 27 = 위키 UX 새 테스트(새 파일 `ui-prefs.test.ts` 포함 — 주기 1 24·주기 2 3, D-138)) · 그 전 1902(113 파일 — INF-01, +50 = `tests/e2e-support/e2e-services.test.ts` — D-137) · 그 전 1852 테스트(112 파일 — FU-01 worktree `T-20261212-101134-4fd3`, 2026-12-12 — 이 카드의 주기 2 개발 실행, 게이트가 다시 잰다; +20 = `current-workspace.test.tsx` 6(새 파일)·`wiki-paste.test.ts` 13·`WikiEditorMarkdown.test.tsx` 1 — D-136) · 그 전 1832(111 파일 — README-01 worktree `T-20261211-180353-0cca`, 2026-12-11 — 주기 2 개발 실행, 게이트가 다시 잰다; +10 = GIF 인코더 `tests/e2e-readme/gif.test.ts`) · 그 전 1822(110 파일 — WBS-15 worktree `T-20261208-162758-33a6`, 2026-12-08 — 이 카드의 개발 실행, 게이트가 다시 잰다; `typescript-eslint` 8.75.0 으로 lint·typecheck·build 0) · 그 전 1807(110 파일 — WBS-14 worktree `T-20261208-090148-0016`, 2026-12-08) · 1798(110 파일 — WBS-13 팩토리 게이트, 2026-12-08) · 1547(100 파일 — 위키 W14, 2026-12-06; 위키 청크 `WikiPageScreen` 577.29 kB · gzip 183.33 kB) · 그 전 1125(79 파일 — D-122 브랜드 로고, 팩토리 게이트 main `ee960f9`, 2026-11-24) |
| E2E (실제 스택) | 먼저 `docker compose up -d --wait`, 그다음 `cd apps/web && npm run e2e` — Playwright 가 전용 포트(API 8091·Vite 5174)와 전용 DB `taskflow_e2e`(매 기동 재생성, D-058)로 API jar(JDK 21, E2E 용 레이트 리밋 상향)와 Vite 를 띄우고 내린다. 반복 실행은 다른 터미널에 `npm run e2e:api` 를 띄워 두면 재사용 | 검증됨 — 183개(ko 91 + en 92 — D-147 의 E2E-17 4 와 D-149 의 E2E-18 6(ko·en 각 3), `npx playwright test --list` "183 tests in 25 files", 2026-12-21; 이 카드는 원격 샌드박스에서 E2E-18 6/6, 사이클 2 는 E2E-18 두 번 6/6 과 전체 183/183(6.7 분) — 판정은 팩토리 게이트의 전체 실행) · 그 전 173개(ko 86 + en 87 — F-FU02-3 이 E2E-04·E2E-06 을 테스트 넷씩으로 나눔(두 spec 4 → 16, ko·en 각 6 더함 — D-142), `npx playwright test --list` "173 tests in 23 files", 2026-12-19; 이 카드는 원격 샌드박스에서 두 spec 만 16/16 세 번(가장 긴 테스트 16.1 s) — 전체 실행은 이 카드의 팩토리 게이트가 한다) · 그 전 161개(ko 80 + en 81 — FU-02 의 E2E-15 새 테스트 2(80em 아래 열린 내비게이션 서랍이 위키 패널 위 — ko·en 각 1, D-139), `npx playwright test --list` "161 tests in 23 files", 2026-12-18; 이 카드는 원격 샌드박스에서 `e2e-15` 만 다시 12/12(ko+en) — 전체 실행은 이 카드의 팩토리 게이트가 한다) · 그 전 159개(ko 79 + en 80 — UX-01 의 E2E-15 새 테스트 6(트리 마우스·모양, 주기 2 의 건너뛰기 링크·폰과 터치 — ko·en 각 3, D-138), `npx playwright test --list` "159 tests in 23 files", 2026-12-13; 이 카드는 원격 샌드박스에서 `e2e-15` 만 다시 10/10(ko+en) — 전체 실행은 이 카드의 팩토리 게이트가 한다) · 그 전 153개(ko 76 + en 77 — FU-01 의 E2E-03 새 테스트 2(새 브라우저에서 연 팀 프로젝트 주소의 현재 워크스페이스 — D-136) 포함, `npx playwright test --list` "153 tests in 23 files", 2026-12-12; 이 카드는 `e2e-03`·`e2e-15` 만 다시 10/10(ko+en) — 전체 실행은 이 카드의 팩토리 게이트가 한다) · 그 전 151개(ko 75 + en 76 — WBS-13 의 E2E-16 2·K-9 트리그리드 키 2 포함; 마지막 전체 실행은 WBS-14 팩토리 게이트 — `CI=1 npm run e2e` 151 통과 5.0 분, worktree `T-20261208-090148-0016` → main `cbf9706`, 2026-12-08, 팩토리 `runtime/reports/T-20261208-090148-0016/gates/gate-c1-20261208-104508.json` 의 integration_tests; 그 전 WBS-13 팩토리 게이트 `T-20261207-232118-db04` 151 통과 5.9 분, 2026-12-08; WBS-15 는 `e2e-16-wbs`·`p8-keyboard` 만 다시 26/26(ko+en, 2026-12-08 — 수 그대로, 전체는 이 카드의 팩토리 게이트가 다시 잰다)) · 그 전 147개(ko 73 + en 74 — 위키 W14 의 E2E-15 4개 포함, `CI=1 npm run e2e` 147 통과 5.3 분, worktree `T-20261205-184519-c962`, 2026-12-06) · 그 전 143개(ko 71 + en 72 — 모든 흐름을 두 언어로, ko 는 다크·en 은 라이트로 돈다(D-121), E2E-13 은 en 전용, P8-T12 화면·뷰포트·키보드 점검과 E2E-14 테마 포함 · D-122 팩토리 게이트 main `ee960f9`, 2026-11-24(D-121 `4c76293` 도 143) — 그 전 133개는 Phase 8 21차 `4548d5b`, P8-T24 게이트는 연속 2회) — 모두 통과(알려진 결함의 기대 실패 0 — `test.fail()` 규칙은 testing-strategy §11), axe serious/critical 0(원장 비어 있음). 평소 30 s 넘는 긴 테스트(핵심 기능 태블릿·폰, E2E-05)는 `test.slow()`(P8-FIX-F3 — 두 점검 묶음은 화면마다 나눴다). Firefox·WebKit 스모크는 `E2E_CROSS_BROWSER=1` 일 때만(먼저 `npx playwright install firefox webkit`; 엔진마다 E2E-00 2 + `@cross-browser-smoke` 위키 건너뛰기 링크 1) — FU-02 가 한 번 실행: 원격 샌드박스에서 `--project=firefox-smoke --project=webkit-smoke` **6 통과**(42.7 s, Firefox 157.0·WebKit 27.2, Playwright 1.64.1, 2026-12-18 — testing-strategy §13.9, D-139). 대량 렌더 기록은 `npm run e2e:render`(게이트 아님). README GIF 기록은 `npm run readme:gifs`(게이트 아님 — E2E 스택(8091·`taskflow_e2e`·preview 4175)에서 `docs/images/readme/` 의 GIF 14 개를 다시 만들고 끝나면 `taskflow_e2e` 를 비운다, `-- -g "NN-"` 로 하나만; `*.capture.ts` 라 기본 `npm run e2e` 173 에 들어가지 않는다 — D-135, testing-strategy §13.8.2; GIF 12 는 FU-01 이 혼자 다시 만들었다 — D-136; GIF 12·13 은 UX-01 이 원격 샌드박스에서 다시 만들었다 — D-138) |
| E2E 원격 샌드박스 (DB·메일을 다른 Docker 호스트에서) | `cd apps/web && E2E_SANDBOX_HOST=<Docker 호스트> npm run sandbox:e2e -- up` (`status` · `down` = 컨테이너·볼륨·빌드 이미지 삭제) → `E2E_SERVICES=sandbox E2E_SANDBOX_HOST=<Docker 호스트> npm run e2e` — compose 프로젝트 `sbx-taskflow`(`deploy/docker/e2e-sandbox/compose.yml`, 라벨 `sandbox=claude`, 포트 18000-18999 — 기본 DB 18316·SMTP 18125·Mailpit 18025, 상한 1g+256m), docker CLI 의 현재 컨텍스트에 뜬다. 호스트 주소·컨텍스트 이름은 저장소에 적지 않는다. `E2E_SERVICES` 가 없으면 지금 그대로(로컬 `taskflow`, CI) — D-137, testing-strategy §3.4.2 | 부분 검증 (2026-12-13, worktree `T-20261213-111850-1478`) — `docker compose config`(라벨·상한·18xxx 포트·바인드 없음·COPY), vitest 50, DB root 는 컨테이너 안에서만(`MARIADB_ROOT_HOST: localhost` — 다른 기계의 root 로그인 1045 거부 확인, 주기 2), 설정 거부(1초 안·jar 빌드 전), 메모리 예산 거부(이미 떠 있던 다른 `sandbox=claude` 컨테이너의 상한 합 + 1.25 GiB > 4 GiB — 실제로 걸림), 원격 `up`(원격 BuildKit 빌드)·`status`·`down`(남는 것 0)·다시 `up`, **샌드박스 E2E 전체 `CI=1` 153 통과(7.2 분, 실패·불안정 0 = `--list` 153)** — testing-strategy §3.4.2 |
| E2E (빌드 산출물) | `cd apps/web && npm run e2e:preview` — 빌드 → API(8091·`taskflow_e2e`) → `vite preview`(별도 포트, `/api` → 8091) → 전체 E2E → 종료 | 검증됨 — 133개(Phase 8 게이트 P8-T24 — main `060b805`) |

- 전역 `gradle` 을 쓰지 않는다 — 항상 `./gradlew` (래퍼 버전 고정).
- 로컬 JDK 는 17 이다. Java 21 은 Gradle toolchain 이 내려받는다 — `JAVA_HOME` 을 바꾸지 않는다.

## 4. 코딩 규칙
- 백엔드: 영속성은 `JdbcClient` + 명시적 SQL. 스키마는 Flyway 만 만든다. ID 는 UUIDv7(앱 생성), 컬럼 타입 MariaDB `UUID`. 시간은 `Instant`(UTC, `DATETIME(6)`), 날짜는 `LocalDate`(`DATE`). `Clock` 주입.
- ⚠ `Instant` 는 반드시 `JdbcValues.utc()`(shared.infrastructure.persistence)로 바인딩한다 — MariaDB Connector/J 3.5 의 `InstantCodec` 은 URL 시간대 옵션을 무시하고 **JVM 기본 시간대**로 저장한다(이 Mac 은 Asia/Seoul). 시간은 주입된 `Clock` 빈만 쓴다.
- ⚠ 백엔드 테스트에서 spring-security-test 의 `csrf()` 를 쓰지 않는다 — 캐시된 Spring 컨텍스트의 CSRF 저장소를 세션 저장소로 **영구 교체**해 다른 테스트를 오염시킨다. 테스트 지원의 `SpaCsrf` 헬퍼(쿠키+헤더)를 쓴다.
- 수정 가능한 엔티티는 `version` 으로 낙관적 잠금 — 불일치는 409 `VERSION_CONFLICT`, **절대 조용히 덮어쓰지 않는다.**
- 오류는 RFC 9457 problem + `code`/`fieldErrors`/`traceId`. 읽을 수 없는 리소스는 404, 읽을 수는 있으나 권한 없는 동작은 403.
- 프런트: 서버 상태는 TanStack Query, 필터·정렬·페이지는 URL, 로컬 UI 는 React state, 폼은 RHF + Zod. API 타입은 `contracts/openapi.yaml` 에서 **생성**한다(손으로 쓰지 않는다). API 호출은 **상대 경로 `/api/v1`** 만.
- UI 문자열은 i18n 키로(ko 기본, en 지원). 상태 코드와 번역된 이름을 분리. 색만으로 상태를 구분하지 않는다. 키보드로 핵심 동작이 가능해야 한다.
- 정규식 일괄 치환은 먼저 몇 곳이 걸리는지 세고 눈으로 확인한 뒤에만.

## 5. 보안 규칙
- 모든 요청에서 서버가 실제 리소스 권한을 검사한다. UUID 를 안다고 읽히면 안 된다(다른 워크스페이스 ID → 404).
- 세션 쿠키(HttpOnly, SameSite=Lax, 운영 Secure) + CSRF 토큰(GET/HEAD/OPTIONS 외 전부, 로그인·로그아웃 포함). SameSite 에만 기대지 않는다.
- 비밀번호는 BCrypt(DelegatingPasswordEncoder). 자체 암호화 금지. 비밀번호·토큰·세션 ID·쿠키·재설정 링크·파일 내용은 **로그에 남기지 않는다.**
- 파일: 바이트 기반 형식 판별, 크기 제한, 저장 키는 서버 생성(사용자 파일명은 경로에 쓰지 않음), 미리보기는 래스터 이미지만 + `nosniff` + CSP sandbox, 업로드·다운로드 모두 권한 검사.
- "보안 조치 + 예외"는 트랜잭션 경계를 확인한다(롤백이 조치를 되돌리지 않게).
- 보안 변경에는 **부정 테스트**가 필수이고, 새 보안 테스트는 가드를 일부러 부숴 실패하는지 확인한다.
- 비밀은 `.env`(커밋 금지)에만. `.env.example` 에는 예시 값만.

## 6. DB 마이그레이션 규칙
- 위치: `apps/api/src/main/resources/db/migration/`, 이름 `V<번호>__<설명>.sql`. **커밋된 마이그레이션은 수정하지 않는다** — 고칠 것은 새 버전으로.
- `utf8mb4` / `utf8mb4_uca1400_ai_ci`(정확 일치 식별 문자열·enum 코드는 `utf8mb4_nopad_bin`, D-035/D-041), InnoDB. 트랜잭션 격리는 READ COMMITTED(D-042). 같은 프로젝트 무결성은 **복합 FK** 로 DB 가 강제한다(D-019). 제약 이름 규칙은 D-008.
- 서버 설정의 정본은 `deploy/docker/mariadb/conf.d/taskflow.cnf` — compose 와 Testcontainers 가 같은 파일을 쓴다.
- 모든 마이그레이션은 빈 MariaDB(Testcontainers)에 처음부터 적용하는 테스트를 통과해야 한다. H2 금지.

## 7. API 계약 변경 규칙
- `contracts/openapi.yaml` 이 정본. 변경은 **Queen 승인 → 계약 → 백엔드 → 프런트 → 테스트** 순으로 함께 갱신한다.
- 구현된 오퍼레이션은 `x-taskflow-status: implemented`, 미구현은 `planned`. 미구현 API 를 완성된 것으로 보고하지 않는다.
- 백엔드 테스트가 "구현 엔드포인트 ⊆ 계약", "implemented 표시 ⊆ 실제 매핑", "오류 코드 enum 일치"를 강제한다(D-028).

## 8. 완료 기준 (Definition of Done)
1. 코드·문서가 실제로 존재한다. 2. 요구사항을 만족한다. 3. 관련 테스트를 **실행**했다. 4. 결과를 기록했다(`current-status.md`).
5. 계약·아키텍처 규칙을 위반하지 않는다(ArchUnit·계약 테스트 통과). 6. 보안·권한 영향을 검토했다. 7. 관련 문서를 갱신했다. 8. 미해결 문제를 보고했다.
- 실행하지 않은 테스트를 통과라고 하지 않는다. 실행할 수 없으면 이유와 미검증 범위를 적는다.

## 9. 작업 운영 (Queen Orchestrator)
- Queen(메인 세션)이 계획·배정·검증·통합을 맡는다. 역할별 작업자 정의는 `.claude/agents/*.md`.
- 병렬 작업은 **파일 소유권이 겹치지 않을 때만**. 공유 계약(OpenAPI·스키마·공통 타입) 변경은 Queen 승인 후 전파.
- 작업자 보고 형식: 변경 파일 · 실행 명령 · 테스트 결과(실제 출력 요약) · 계약/결정과 다르게 한 것 · 미해결 문제.
- 세션을 끝내거나 컨텍스트가 부족해지기 전에 `docs/development/current-status.md` 를 갱신한다.
- 외부 유료 서비스·실제 배포·원격 push·운영 데이터 변경·계정 생성/초대는 하지 않는다(사용자 승인 필요).
