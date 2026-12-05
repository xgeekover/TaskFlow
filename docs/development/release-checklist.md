# TaskFlow 릴리스 체크리스트 (P8-T18 — 최종본)

> **최종본이다**(P8-T18 19차 — 11차 초안(D-107)을 P8-T19 리허설이 찾은 것 F-1~F-15 와 D-114 까지의 결정으로 고쳤다. Queen 이 검토해 확정한다).
> 결과·일시·증거 칸은 **P8-T24 Phase 8 게이트(2026-11-21 21:16~22:47 KST, Queen — main `060b805`, D-116)가 채웠다**. 증거 칸의 `LOG/` = 팩토리 `runtime/reports/queen-wave20/release-check-20261121-2115/`(이름·수만 — 원본 E2E JSON 은 지움). 미실행·미검증 행은 이유와 한계 번호를 적었다((h) 2.).
> 이 최종본의 출처는 모두 main `56bca19`(2026-11-21 — Phase 8 18차 문서 정리, D-114)에서 열어 확인했다(초안은 `3b41d6c`). 그 뒤 출처가 바뀌면 P8-T24 가 칸을 채우며 다시 대조한다.
> 실행 절차(명령의 형태·로그·순서)는 스킬 `.claude/skills/taskflow-release-check/SKILL.md`(P8-T19 — D-114)다. 이 문서의 명령은 스킬에 같은 글로 있다 — 둘이 다르면 이 문서가 정본이고 차이는 보고의 "체크리스트 문제" 로 적는다(스킬 머리말).
> 근거가 되는 원본 프로젝트 브리프(저장소 밖)는 §11 Phase 8 의 통과 기준과 §14 의 필수 문서 목록만 쓴다 — 여기에는 항목 이름만 적는다.

## (a) 쓰는 법

- **누가 채우나**: Queen 이 P8-T24 에서. 작업자는 칸을 채우지 않는다.
- **행이 "통과" 가 되는 조건**: 그 행의 명령을 실제로 실행했고 **종료 코드·일시·증거(로그·보고서 경로)** 가 칸에 있을 때만. 하나라도 없으면 칸을 비우거나 "미실행"·"미검증" 과 이유를 적는다.
  실행하지 않은 것을 통과로 적지 않는다(CLAUDE.md §8). 문서를 읽은 것은 "문서 대조" 라고 적는다(실행 아님).
- **"최근 기록(참고)" 칸**: 이 최종본을 쓸 때(main `56bca19`) decision-log 등에 남아 있던 마지막 실행이다 — 결정 번호(또는 문서 절)를 함께 적었고 **통과 판정이 아니다**.
  기록이 없으면 "기록 없음". 게이트는 그 값을 옮겨 적지 않고 다시 실행한다.
- **로그·증거는 이름과 수만**: E2E·Gradle 출력을 통째로 남기지 않는다(`tee` 금지) — 실패한 단언은 테스트 토큰·쿠키 값을 찍을 수 있다(CLAUDE.md §5, 스킬 머리말).
  증거 칸에는 요약 줄·수·테스트 이름·로그 경로만 적는다. 원본 E2E JSON 은 수와 이름을 뽑은 뒤 지운다(스킬 §1 "E2E 실행" 3.).
- **어디서 — main 체크아웃에서만**: `docker compose` 를 쓰는 단계(G8 의 DB·메일 기동, G13, (c) C1·C2·C5 와 그 정리)는 main 체크아웃 루트에서 사람의 승인을 받고 한다.
  worktree 에서 `docker compose … up` 하면 개발 `mariadb` 컨테이너가 다시 만들어진다(testing-strategy §3.4.1, installation §3) — worktree 에서는 상태만 본다(명령 묶음 ②). 개발 DB `taskflow` 와 그 컨테이너는 건드리지 않는다.
  풀스택 정리는 따로 승인받는 명령이고 **`docker compose down` 은 쓰지 않는다**(개발 `mariadb`·`mailpit` 까지 지운다 — installation §6).
- **E2E 계열은 한 번에 하나**(D-091 — G8 두 번·G9·G10·G11·G13 의 E2E 와 팩토리 게이트의 E2E 를 모두 E2E 로 센다). 게이트는 다른 작업자가 없을 때(P8-T24 — 단독·E2E 독점).
  P8-T24 의 순서: G8 1회차 → G8 2회차 → G9 → G11 → G10(내려받기 승인이 있을 때만) → G13(main 체크아웃·승인). 앞의 것이 끝나고 8091·5174 가 비었는지(스킬 §1 "E2E 실행" 1.) 본 뒤 다음.
- 브리프 §11 Phase 8 통과 기준(6개)과 이 문서의 절:

| 통과 기준(브리프 §11 Phase 8 — 항목 이름만) | 이 문서 |
|---|---|
| 빌드 | (b) G1·G7, (c) C1(이미지 빌드) |
| 필수 테스트 | (b) G1·G2·G4~G10·G16·G17, (c) |
| 중요 보안 결함 | (d) |
| 새 DB 설치·마이그레이션 | (c) |
| 실행 방법 문서 | (f) — `docs/operations/` 세 문서 |
| 미완성 기능·운영 한계 | (g) |

## (b) 게이트 명령

| # | 명령 | 어디서 | 기대 결과 | 결과 | 일시 | 증거 | 최근 기록(참고 — 통과 아님) |
|---|---|---|---|---|---|---|---|
| G1 | `./gradlew clean build` | `apps/api` | exit 0 · JUnit 실패 0 · 건너뜀 0 · 테스트 수 기록(ArchUnit·계약 테스트·빈 MariaDB 마이그레이션 테스트 포함 — CLAUDE.md §2·§6·§7) | 통과 | 2026-11-21 21:32~21:35 | exit 0 (168 s) · JUnit 263 스위트 · 2431 테스트 · 실패·오류·건너뜀 0 — `LOG/b-gates.txt`·`g1-build.log` (실행) | D-115 — Queen main `68347ca` 2431(263 스위트, 실패·오류·건너뜀 0) |
| G2 | G1 이 만든 P-21 보고서 `apps/api/build/reports/contract/observed-error-codes.txt` 읽기 | `apps/api` | 계약 `ErrorCode` 54 중 미관측 0(testing-strategy §13.9). `perfTest` 는 다른 파일(`observed-error-codes-perfTest.txt` — D-103)에 쓴다 | 통과 | 2026-11-21 21:35 | "계약 ErrorCode 54개 중 … 관측 54개" · "아직 관측하지 않음 (0)" — `LOG/g2-observed-error-codes.txt` (G1 이 쓴 보고서) | D-114 — 54/54 |
| G3 | `./gradlew perfTest` | `apps/api` | exit 0 — **기록만**(기본 빌드 밖 `@Tag("performance")`, CI 게이트 아님 — CLAUDE.md §3). NFR-122·123 수치를 적는다. **언제**: 다른 작업의 성능 측정 창(팩토리 측정 표지 `MEASURING` — D-113·D-114)이 열려 있으면 돌리지 않는다. 이 실행 자신이 측정 창이다 — 시작 전에 표지를 두고 끝나면 지우며, 표지·대기 명령에는 Gradle 글자를 넣지 않는다(D-114 팩토리 운영 관찰). 조용한 장비에서(다른 스위트·E2E·이미지 빌드 없음 — load 만으로 판단하지 않는다, D-113). 시작·끝 load1 을 증거에 적는다 | 기록만 — 25/25 | 2026-11-21 21:22~21:29 (측정 창 — 표지 `queen-wave20/MEASURING`, load1 3.2 → 2.5) | exit 0 (433 s) · 5 스위트 25 테스트 실패 0 · NFR-122 p95 최대 17.5 ms · NFR-123 54.9 ms(대표 타임라인)/49.3 ms(보드·타임라인 2,000 — 2행 `[load>4]`) · 계획 가드: 1단계 13 요청·SELECT 94 전체 훑기 0·고정 23 곳 모두 사용, 대시보드 12·65 전체 훑기 0·고정 18 곳 — `LOG/g3.txt`·`g3-reports/` | D-114 — Queen 재측정 25/25(P8-FIX-B13, 2026-11-21 00:49~00:56 — NFR-122 p95 최대 18.8 ms · NFR-123 41.5 ms) |
| G4 | `npm run lint` | `apps/web` | exit 0(`--max-warnings 0`) | 통과 | 2026-11-21 21:35 | exit 0 (15 s) — `LOG/web-lint.log` | D-114 — 0 |
| G5 | `npm run typecheck` | `apps/web` | exit 0 | 통과 | 2026-11-21 21:35 | exit 0 (8 s) — `LOG/web-typecheck.log` | D-114 — 0 |
| G6 | `npm run test` | `apps/web` | exit 0 · 실패 0 · 테스트 수 기록 | 통과 | 2026-11-21 21:35~21:36 | exit 0 · 74 파일 · 957 테스트 (28 s) — `LOG/web-test.log` | D-114 — 957(74 파일) |
| G7 | `npm run build` | `apps/web` | exit 0 | 통과 | 2026-11-21 21:36 | exit 0 (8 s) — `LOG/web-build.log` | D-114 — 0 |
| G8 | `CI=1 PLAYWRIGHT_JSON_OUTPUT_FILE="$LOG/e2e-1.json" npx playwright test --reporter=list,json`(= `CI=1 npm run e2e` + JSON 보고서 **파일** — 설치된 Playwright 1.64.1 의 보고자가 읽는 변수 `PLAYWRIGHT_JSON_OUTPUT_FILE`, 없으면 JSON 이 목록 출력과 섞여 표준 출력으로 나간다. 2회차는 `e2e-2.json`. 출력 처리는 스킬 §1 "E2E 실행"). 먼저 DB·메일: **main 체크아웃 루트에서만** `docker compose up -d --wait` — worktree 에서는 명령 묶음 ② 로 상태만 | `apps/web` | JSON `stats` unexpected 0 · flaky 0 · 기대 실패 0(`test.fail()` 없음 — testing-strategy §11) · teardown `0 in taskflow`(D-058 격리) · 개발 컨테이너 기준선 그대로(스킬 §1 "E2E 실행" 4.). 로그는 요약 줄과 JSON 의 수·이름만((a)). P8-T24 는 **연속 2회** | 통과 — 연속 2회 | 2026-11-21 21:48~21:57 | 1회차 exit 0 (283 s) · 2회차 exit 0 (285 s) — 각 JSON stats expected 133 · unexpected 0 · flaky 0 · skipped 0 · 재시도 0(ko 66 · en 67) · 기대 실패 0 · "recreated empty" · "9 Flyway migrations applied" · teardown "192 accounts in taskflow_e2e, 0 in taskflow" · 개발 컨테이너 기준선 diff 0 · E2E 표지 `queen-wave20/E2E_RUNNING` — `LOG/e2e-{1,2}-summary.txt`·`e2e-{1,2}-stats.txt`(원본 JSON 은 뽑은 뒤 지움) | D-114 — 133 모두 통과(ko 66 + en 67), 격리 `taskflow_e2e` 192 계정·`taskflow` 0 |
| G9 | `npm run e2e:preview` | `apps/web` | exit 0 · 빌드 산출물로 전체 E2E 통과. **P8-T24 에서 한 번**(implementation-plan §5G.6 "E2E" 목록) — G8 2회차 뒤, 다른 E2E 와 겹치지 않게((a)). 돌리지 못하면 "미실행" 과 이유 | 통과 | 2026-11-21 21:57~22:00 | exit 0 (195 s) · 133 passed (3.0m) · "192 accounts in taskflow_e2e, 0 in taskflow" — `LOG/g9-preview.log` | D-090 — Phase 7 게이트 30/30(Phase 8 기록 없음) |
| G10 | `E2E_CROSS_BROWSER=1 npm run e2e -- --project=firefox-smoke --project=webkit-smoke` | `apps/web` | 먼저 브라우저 내려받기(`npx playwright install firefox webkit`)에 **사용자 승인**이 필요하다 — 지금 승인 없음(D-114 "사용자 결정으로 남긴 것"). 승인이 없으면 "미실행 — 내려받기 승인 없음" 으로 두고 (g) L14. 스스로 내려받지 않는다 | 미실행 — 사용자 결정: Chromium 만 | — | 브라우저 내려받기에 사용자 승인 없음(스스로 내려받지 않았다 — D-116) → 사용자 결정 2026-11-22: 지원 확인은 Chromium(크롬)만, Firefox·WebKit 은 내려받지 않는다(D-117) · (g) L14 · P8-T13 2단계 닫음 | 기록 없음 — 내려받기 승인 없음(D-103·D-106·D-114) |
| G11 | `npm run e2e:render` | `apps/web` | exit 0 — **기록만**(게이트 아님 — testing-strategy §13.8.1). **P8-T24 에서 한 번, G9 뒤**(E2E 계열 — D-091). 게이트가 아니고 implementation-plan §5G.6 의 E2E 목록에도 없으므로 E2E 창이 모자라면 "미실행 — 기록만 행(게이트 아님)" 으로 둘 수 있다 | 기록만 — exit 0 | 2026-11-21 22:00~22:01 | 1 passed(2,000 카드 보드 · 2,000 막대 간트·1,900 화살표 · 댓글 미리보기 한 페이지 — 기록 JSON `LOG/g11-render.log`) · load1 11.2 → 8.6(다른 세션 — 이 기록으로 시간 판단을 하지 않는다) | D-096 — Queen 측정(P8-T10) |
| G12 | `REDOCLY_TELEMETRY=off npx --yes @redocly/cli@2.71.0 lint <repo>/contracts/openapi.yaml` | 저장소 밖 스크래치 디렉터리(docs/api/README §13 — 저장소에 `package.json` 을 만들지 않는다) | 오류 0. 경고 `info-license` 1 은 알려진 것((g) L6) | 통과 | 2026-11-21 21:36 | exit 0 · "valid" · 오류 0 · 경고 1(`info-license` — (g) L6) · 저장소 밖 `LOG` 에서 실행(저장소에 `package.json` 없음) — `LOG/g12-redocly.log` | D-114 — P8-T19 리허설(팩토리 `runtime/reports/T-20261120-225611-c934/rehearsal.md`, base `bb51bde`) exit 0 · 오류 0 · 경고 1(`info-license`) — 그 뒤 계약 변경 없음(`git log bb51bde..56bca19 -- contracts/openapi.yaml` 비어 있음) |
| G13 | compose 풀스택 — testing-strategy §3.4.1 의 순서 = 명령 묶음 ③(기동 → installation §3.1 확인 → `compose.e2e.yml` 을 덧붙여 다시 `up` → `E2E_RUN_ID` 를 준 풀스택 E2E → 풀스택만 정리) | main 체크아웃 루트(worktree 금지 — §3.4.1) · 사람 승인 · 정리는 따로 승인 | 기동 exit 0 · 서비스 3 healthy · E2E 전체 통과 · **개발 DB 오염 0 의 대체 증거**(testing-strategy §3.4.1 — `E2E_BASE_URL` 이면 D-058 격리 확인이 건너뛰어져 G8 의 `0 in taskflow` 줄이 없다): ① 개발 서버의 `taskflow`·`taskflow_e2e` 표마다 `COUNT(*)` + 행 다이제스트가 `before`·`after-e2e`·`after-cleanup` 에 같다(`diff` 넷 모두 exit 0 — 명령 묶음 ④, 앱 계정·SELECT 만) ② 이번 실행 ID 의 계정 수 `taskflow` 0 · `taskflow_e2e` 0 · `taskflow_fullstack` = 실행이 만든 수 · **정리 증거**: 풀스택 컨테이너·네트워크 0, 개발 `mariadb`·`mailpit` id·`StartedAt` 그대로, `taskflow-mariadb-data` 있음, 새 익명 볼륨 0(스킬 §2 — `taskflow-fullstack-*` 이름 볼륨은 뺀다) | 통과 | 2026-11-21 22:02~22:47 | C1 기동 뒤 `compose.e2e.yml` 을 덧붙여 `up -d --wait --build` exit 0 (8 s) → `E2E_RUN_ID=queent24a E2E_BASE_URL=http://localhost:8088 npm run e2e` exit 0 (172 s) · 133 passed (2.9m) · ① 개발 서버 `taskflow`·`taskflow_e2e` 다이제스트 before = after-e2e = after-cleanup(`diff -q` 넷 exit 0 — `db_digest.py`, SELECT 만·앱 계정) · ② 실행 계정 `taskflow` 0 · `taskflow_e2e` 0(표 없음 — G11 뒤 빈 DB) · `taskflow_fullstack` 191, 개발 서버에 `taskflow_fullstack` 없음 · 풀스택 서버에 `taskflow`·`taskflow_e2e` 없음 · 정리(사용자 승인 — `rm --stop --force -v` 넷 · 네트워크 둘 · 이번 실행 볼륨 넷): 풀스택 컨테이너·네트워크·볼륨 0, 개발 `mariadb`·`mailpit` id·`StartedAt` 그대로, `taskflow-mariadb-data` 있음, 새 익명 볼륨 0 — `LOG/fullstack.txt`·`digest-*.txt`·`dangling-new.txt` | D-101 — Queen main `832bd2a` 풀스택 E2E 30/30(`queenfs5` — 계정 0·0·47, 개발 서버 다이제스트 = 기준선, dangling 목록 = 기준선) · D-106 — 풀스택 기동·nginx 8088 응답 확인(E2E 아님) · Phase 8 의 133 테스트로는 기록 없음(풀스택은 P8-T24 때 — D-114) |
| G14 | CI 워크플로 `.github/workflows/ci.yml` — 로컬: actionlint = 명령 묶음 ⑤ + 잡 5개의 단계를 아래 "CI 단계 ↔ 행" 표의 행으로 | 저장소 루트 | actionlint 출력 0 줄 · 잡 5개(web·api·contract·e2e·image — ci.yml 머리 주석)의 단계마다 대응 행이 통과. 차이(ci.yml): `./gradlew build`(`clean build` 아님) · `npm run e2e`(JSON 보고서 없음) · Redocly 는 저장소 루트에서 `npx --yes @redocly/cli@2.71.0 lint contracts/openapi.yaml` · e2e 잡은 `bootJar` 를 따로 빌드해 `E2E_API_JAR` 로 넘긴다 · image 잡은 `docker build` 두 줄(installation §5 — 로컬에서는 C1 의 compose `--build` 가 같은 Dockerfile 을 빌드한다) | 통과 | 2026-11-21 21:36 | actionlint exit 0 · 0 줄(명령 묶음 ⑤) + "CI 단계 ↔ 행" 의 행 결과 — web → G4~G7·E2·E3, api → G1·E1, contract → G12, e2e → G8, image → C1·G13 의 `--build` — 모두 통과 — `LOG/g14-actionlint.log` | D-114 — actionlint 1.7.12 0 줄(P8-T16 2단계 — Queen 직접 실행) · P8-T19 리허설(base `bb51bde`) 명령 묶음 ⑤ exit 0·0 줄 |
| G15 | CI 워크플로의 **GitHub 원격 실행** | GitHub | 잡 5개 녹색 + (e) E4 의 첫 원격 실행 확인 항목. **지금은 실행할 수 없다** — 원격 저장소가 없다(push 필요 — 사람). 원격이 생기기 전에는 "미실행" 으로 두고 (g) L4 | 통과 — 2차 원격 실행(잡 5개 녹색) | 2026-11-22 19:41~19:58 | GitHub 공개 저장소 run 45013630852(커밋 `446b7ea` = 로컬 `9a4b57e` — D-120): web·contract·api·image·e2e 녹색, e2e 133(실패·flaky·재시도 0). 1차 run 44957347757(07:33~07:49): e2e 131 통과 · 2 실패(DEF-20261122-01 → P8-FIX-F8 — D-119). 게이트 때(2026-11-21)는 원격 없음 | 기록 없음 — 원격 미실행(README "CI", ci.yml 머리 주석, D-104·D-114) |
| G16 | 추적성 점검(P-12) — 저장소에 명령이 없다. 저장소 밖 팩토리 스크립트 `P12=<팩토리>/runtime/reports/T-20261108-205807-de9c/scripts`(`xml_summary.py`·`tags.py`·`p12.py` — testing-strategy §16.3 "2026-11-10 재집계 기록" 이 쓴 것, 읽기 전용)를 G1·G8 뒤에 스킬 §1 "G16 실행" 의 네 줄로. 스크립트를 쓸 수 없으면 "미실행" 과 이유. 새 저장소 스크립트는 만들지 않는다(이 최종본 — P-12) | 저장소 전체(테스트 태그) | 모든 TS·E2E ID 와 그 AC 에 태그된 테스트가 1개 이상이고 ID 마다 최신 실행 결과가 기록돼 있다(testing-strategy §13.9). `p12.py` 의 E2E 결과 문구는 2026-11-08 실행으로 고정돼 있다 — E2E 의 "최신 실행 결과" 는 G8 로 적는다 | 통과 | 2026-11-21 21:41~21:42 | P-12 스크립트 넷(스킬 §1): JUnit 263 스위트 · 2431 · 통과 못함 0 · Playwright 133 모두 태그 · TS 15/15(백엔드 `@Tag` 14 + TS-15 는 E2E-13 의 `@TS-15`) · E2E-00~13 14/14 · §5.1·§5.3 AC 태그 없음 0 · 정의되지 않은 ID 0 — `LOG/p12/`. 첫 실행은 무효(S2 가드의 표적 테스트가 G1 XML 을 덮어써 4 테스트만 읽음) → 전체 `./gradlew test`(2431, 실패 0)로 되살린 뒤 다시 실행 | testing-strategy §13.9.1 #14 — 2026-11-10 갱신(D-103 — Queen 재집계, main `b87b1a2`): TS 14/15(없음 TS-15), E2E 14/14, 태그 없는 AC 0 |
| G17 | testing-strategy §13.9.1 판정 표와 빈칸 T23-G01~G17 다시 대조(P8-T24 카드 "게이트 직전에 다시 대조") | 문서 대조 | 빈칸마다 "해결(출처)" 또는 "남음 — 한계로 기록" | 통과 — 문서 대조 | 2026-11-21 21:3x | 빈칸 T23-G01~G17: 해결 14(G01·G02·G04·G05·G07~G12·G14~G17 — D-101~D-115) · 부분 1(G06 — 원격 미실행 → L4·E4) · 남음 2 — 한계로 기록(G03 → L14, G13 → L33) — D-116 | testing-strategy §13.9.1 — 2026-11-08 판정 재료(게이트 판정 아님, D-101) · 갱신 #2·#16·#17, G07·G12·G13·G15(D-113) · #17(D-114) |

**명령 묶음**(스킬 `taskflow-release-check` 와 같은 글 — `LOG` 는 스킬 머리말의 절대 경로, 모두 저장소 루트에서):
- ① G8: `( cd apps/web && … )` 안의 `CI=1 PLAYWRIGHT_JSON_OUTPUT_FILE="$LOG/e2e-1.json" npx playwright test --reporter=list,json` — 목록 출력은 요약 줄만, 원본 JSON 은 수와 이름을 뽑은 뒤 지운다(스킬 §1 "E2E 실행" 2.·3.).
- ② worktree 의 DB·메일 상태(기동하지 않는다): `docker ps --format '{{.Names}} {{.Status}}' | grep -E '^taskflow-(mariadb|mailpit)-1 '` — 둘 다 `(healthy)` 가 아니면 main 체크아웃에서 기동한다.
- ③ G13·C1(main 체크아웃, 승인): `docker compose --profile fullstack up -d --wait --build` → installation §3.1 의 `curl` 확인 → `docker compose -f docker-compose.yml -f deploy/docker/fullstack/compose.e2e.yml --profile fullstack up -d --wait --build` → `( cd apps/web && E2E_RUN_ID=<소문자·숫자> E2E_BASE_URL=http://localhost:8088 npm run e2e )`.
  정리(따로 승인): `docker compose --profile fullstack rm --stop --force -v web api fullstack-db fullstack-db-tls` · `docker network rm taskflow_fullstack-edge taskflow_fullstack-db`. `up` 바로 전에 dangling 볼륨 기준선(스킬 §2).
- ④ 행 다이제스트(G13·C1 ①): 저장소 명령은 없다 — 팩토리 스크립트 `DIGEST=<팩토리>/runtime/reports/T-20261109-203817-a9ce/scripts/db_digest.py`(backup-recovery §4 가 적은 저장소 밖 경로, 인코딩 backup-recovery §5, SELECT 만·앱 계정). `before` 전에 개발 DB 에 쓰는 쪽이 없는지 본다: `lsof -nP -iTCP:8090 -sTCP:LISTEN; lsof -nP -iTCP:8091 -sTCP:LISTEN` 이 비어 있어야 한다(개발 `bootRun`·`npm run e2e:api` 재사용 서버).
  판정은 `diff -q "$LOG/digest-$db-before.txt" "$LOG/digest-$db-$p.txt"` 넷이 모두 exit 0. exit 1 이면 그 쌍에 `diff "$LOG/digest-$db-before.txt" "$LOG/digest-$db-$p.txt"` 를 돌려 달라진 표 줄을 적는다(파일은 표 이름·수·해시만 담는다). 스크립트가 없으면 ① 은 "미실행" 과 이유.
- ⑤ G14 actionlint: `docker run --rm -v "$PWD:/repo" --workdir /repo rhysd/actionlint:1.7.12 -no-color`(저장소 루트 — P8-T19 리허설이 쓴 형태, 통과 = 출력 0 줄·exit 0).

**CI 단계 ↔ 행**(G14 — ci.yml 의 잡·단계 이름. 설정 단계는 행이 아니라 그 행의 전제):

| 잡 | 단계(ci.yml) | 이 문서의 행 |
|---|---|---|
| web | 체크아웃 · Node 24 설치 · 의존성 설치(`npm ci`) | G4~G7 의 전제(새 worktree 는 먼저 `npm ci`) |
| web | 린트 · 타입 검사 · 단위·컴포넌트 테스트 · 빌드 | G4 · G5 · G6 · G7 |
| web | 의존성 점검 — 전체(경고만) · 의존성 점검 — 런타임(실패) | E3 · E2 |
| api | 체크아웃 · Temurin 21 설치 · Gradle 설정 · Docker 확인(Testcontainers 전제) | G1 의 전제 |
| api | 빌드·테스트(`./gradlew build`) · 테스트 리포트 업로드(실패 시) | G1(·G2 · C3) · 행 없음(실패 때 산출물) |
| api | Java 의존성 목록 · Java 의존성 점검 — 전체 · Java 의존성 점검 — 런타임 | E1(전체는 기록만) |
| contract | 체크아웃 · Node 24 설치 · Redocly CLI lint | G12 |
| e2e | 체크아웃 · MariaDB·Mailpit 기동(compose) · Temurin 21 · Gradle 설정 · API jar 빌드 · Node 24 · 의존성 설치 · Playwright Chromium 설치 | G8 의 전제(로컬은 E2E 런처가 jar 를 만들고, compose 는 main 체크아웃에서 — (a)) |
| e2e | E2E (ko + en) · 리포트·trace·API 로그 업로드(실패 시) · compose 로그(실패 시) | G8(·C4) · 행 없음(실패 때 산출물) |
| image | 체크아웃 · Docker·BuildKit 확인 · api 이미지 빌드 · web 이미지 빌드 · 이미지 정보 | C1·G13 의 `--build`(같은 Dockerfile — installation §5) · 원격 첫 실행은 E4 |

## (c) 신규 설치·마이그레이션

(c) C1·C2·C5 는 **main 체크아웃 루트에서 사람의 승인을 받고**((a)), 정리는 따로 승인받는 명령으로 한다(명령 묶음 ③ — `docker compose down` 금지).

| # | 확인 | 방법(출처) | 기대 결과 | 결과 | 일시 | 증거 | 최근 기록(참고 — 통과 아님) |
|---|---|---|---|---|---|---|---|
| C1 | 빈 풀스택 볼륨으로 첫 기동 | installation §3(main 체크아웃 형태)·§3.1, testing-strategy §3.4.1 — 명령 묶음 ③. **빈 볼륨으로 만드는 단계**: installation §6 의 볼륨 삭제 `docker volume rm taskflow-fullstack-mariadb-data taskflow-fullstack-attachments taskflow-fullstack-db-tls taskflow-fullstack-db-ca` — **데이터 삭제(되돌릴 수 없다)**, 먼저 backup-recovery §2 의 백업, "내리기" 뒤에만 지워진다, **따로 승인받는 사람의 단계**(정리 증거의 새 익명 볼륨 판정에 넣지 않는다 — 스킬 §2) | `up -d --wait --build` exit 0 · `api`·`fullstack-db`·`web` healthy · `/` 200 · `/api/v1/auth/csrf` 200 · `/actuator/health` 404 · G13 의 대체 증거·정리 증거 | 통과 | 2026-11-21 22:02 | 빈 볼륨(시작 때 `taskflow-fullstack-*` 볼륨 0 — 지우기 단계 불필요) `docker compose --profile fullstack up -d --wait --build` exit 0 (23 s) · `api`·`fullstack-db`·`web` healthy · `/` 200 html · `/projects` 200 html · `/api/v1/auth/csrf` 200 json · `/api/v1/auth/me` 401 · `/actuator/health` 404 · `/healthz` 200 · 호스트 8090 연결 거부 · G13 의 대체 증거·정리 증거 통과 — `LOG/fullstack.txt`·`c1-up.log` | D-101 — P8-T15 신규 설치(Queen main `832bd2a`) |
| C2 | Flyway 가 빈 DB 에 V1~V9 를 적용(v1.0 기록 — 위키 카드 W3 부터 V1~V10: 다음 점검의 기대값은 10개·기본 테이블 37) | installation §3.2 — api 로그와 `flyway_schema_history` 조회(main 체크아웃, C1 에 이어서) | `Successfully applied 9 migrations` · 9행 모두 `success=1` · 기본 테이블 35. 마이그레이션은 main `56bca19` 에서 `apps/api/src/main/resources/db/migration/` V1~V9 — 기대 수는 스킬 §2 C2 의 세기, 새 마이그레이션이 생기면 기대 수를 고친다 | 통과 | 2026-11-21 22:02 | api 로그 "Successfully applied 9 migrations to schema `taskflow_fullstack`, now at version v9" · `flyway_schema_history` 9행 모두 success(기대 9 = `V*__*.sql` 9) · 기본 테이블 35 · 12.3.3-MariaDB · utf8mb4 · `+00:00` · `require_secure_transport` 1 · READ-COMMITTED — `LOG/fullstack.txt` | installation §3.2 기록 2026-11-09(P8-T17 — D-102) |
| C3 | 빈 MariaDB(Testcontainers)에 처음부터 전체 마이그레이션 | G1 에 포함(CLAUDE.md §6) | G1 결과로 판정 | 통과 — G1 | 2026-11-21 21:32~21:35 | G1 결과(Testcontainers 빈 MariaDB 에 V1~V9 포함) | D-114(G1 과 같음) |
| C4 | E2E 전용 DB 를 새로 만든 뒤 전체 마이그레이션 → E2E | G8 에 포함 — 매 기동 `taskflow_e2e` 재생성(D-058), testing-strategy §13.9 "신규 설치" | G8 통과 · 격리 확인(`recreated empty` · `9 Flyway migrations applied`) | 통과 — G8 | 2026-11-21 21:48~21:57 | G8 두 번 모두 "recreated empty" · "9 Flyway migrations applied" · 133 통과 | D-114(G8 과 같음) |
| C5 | 기존 볼륨으로 다시 기동 | installation §3.2 마지막 줄, backup-recovery §3.2 ⑧ — main 체크아웃, 볼륨을 지우지 않고 다시 `up`(스킬 §2 C5) | `No migration necessary` | 통과 | 2026-11-21 22:06 | 볼륨을 지우지 않고 `compose.e2e.yml` 없이 다시 `up -d --wait` exit 0 (5 s) · api 로그 "Schema `taskflow_fullstack` is up to date. No migration necessary." — `LOG/fullstack.txt` | backup-recovery §3.2 ⑧ 리허설(P8-T17 — D-102) |
| C6 | 새 마이그레이션이 있는 업그레이드와 되돌리기 | operations §10 | 이 base 에는 V1~V9 뿐이라 **미검증** — 새 마이그레이션이 생기는 카드에서 잰다((g) L21) | 미검증 — 새 마이그레이션 없음 | — | base 에 V1~V9 뿐(operations §10) · (g) L21 | 기록 없음(operations §10) |

## (d) 보안

| # | 확인 | 방법(출처) | 기대 결과 | 결과 | 일시 | 증거 | 최근 기록(참고 — 통과 아님) |
|---|---|---|---|---|---|---|---|
| S1 | 미해결 CRITICAL·HIGH = 0 | 가장 최근 검토 = security-review "# Phase 8 (P8-T20) — 2단계"(P8-10~P8-21 — 결함 표 P8-12, 결론 P8-21, D-113) + 그 뒤 조치 상태 P8-22(P8-FIX-B12 — D-114)를 읽는다(다시 검토하지 않는다 — 스킬 §3). 그 뒤의 수정 카드는 decision-log 로 대조, testing-strategy §13.9 | CRITICAL 0 · HIGH 0(미해결) | 통과 — 문서 대조 | 2026-11-21 21:2x | security-review P8-21 결론 CRITICAL 0 · HIGH 0 · MEDIUM 0 · LOW 1(P8-S-07) → P8-22 ✅ P8-FIX-B12(D-114) · 그 뒤 결정 D-115 에 새 결함 없음 → **미해결 CRITICAL 0 · HIGH 0**. "남은 위험" 표에서 바뀐 것: P8-S-07 행의 "디스패치 유형 고정 테스트는 P8-FIX-B14" → ✅ D-115 | D-113 — P8-T20 2단계 CRITICAL 0 · HIGH 0 · MEDIUM 0 · LOW 1(P8-S-07) · D-114 — P8-S-07 ✅ P8-FIX-B12(security-review P8-22) · 1단계(D-098) HIGH 1(P8-S-01) → 해결 P8-FIX-B3(D-098)·보강 P8-T21(D-102) |
| S2 | 보안 테스트마다 가드 부수기 기록 | **대상**: testing-strategy §13.9.1 16행의 보안 테스트 클래스 63(`com.taskflow.security` 41 + 모듈 패키지 22 — 이름으로 기록을 찾은 42, 나머지 21 은 security-review P8-17 의 지도, D-113) + 2026-11-08(base `0d10b94`) 뒤 `apps/api/src/test/java/com/taskflow/security/` 에 새로 생긴 `*Test.java`(base `56bca19` 에서 9 — 디렉터리의 `*Test.java` 50 = 41 + 9; 도우미 `RealHttpBrowser`·`SecurityWorld` 는 테스트가 아니라 뺀다) + 그 뒤 카드가 모듈 패키지에 더한 보안 테스트(decision-log 의 가드 기록으로). 새 클래스 목록은 `git diff --name-only --diff-filter=A 0d10b94 HEAD -- apps/api/src/test/java/com/taskflow/security/`(읽기). 기록 = security-review "가드 깨뜨려 보기" 절·decision-log·current-status·testing-strategy §13.9·§14.2 에 클래스 이름(또는 지키는 운영 코드 이름)과 빨강이 있는 것 | 기록 빠진 클래스 0(클래스마다 출처) | 통과 — 문서 대조 + Queen 가드 2 | 2026-11-21 21:3x | 대상: §13.9.1 16행 63 클래스(D-113 — 기록 있음) + `0d10b94` 뒤 새 보안 테스트 13(`security/` 9 + 모듈 4: `WriteRateLimitIntegrationTest`·`ProductionProfileTestsAreProtectedTest`·`MultipartGateFilterTest`·`MultipartGateFilterOrderTest`; `ProductionContextLoggingTest` 는 테스트 지원 코드라 뺐다). 11 은 문서에 이름·빨강 기록. 기록 없던 2 는 Queen 가드로: g20-corp(`securityHeaderWriters()` 에서 CORP 뺌) → `SecurityHeadersHttpSecurityTest` 2/2 빨강, g20-formpost(폼 상한 8KB → 2MB) → `FormPostSizeHttpSecurityTest` 4/4 빨강 → 바이트 복원·sha1 일치 → 녹색(D-116) · **기록 빠진 클래스 0** — 팩토리 `runtime/reports/queen-wave20/guards-run.out` | security-review P8-17 — 21 클래스 모두 가드 기록(D-113 — T23-G12 해소). 그 뒤 클래스는 대조 기록 없음(게이트에서) |

**남은 위험**(이 최종본 시점 — S1 이 다시 판정한다):

| 위험 | 상태 | 출처 |
|---|---|---|
| P8-S-02 slowloris — nginx 에 `limit_conn`·짧은 시간 제한 없음(nginx 가 본문을 버퍼링해 api 스레드는 쥐지 못한다, 연결 고갈 미측정) | ✅ P8-T27(D-119 — 시간 제한·`limit_conn` 256). 남은 것: IP 당 열린 연결 수 | security-review P8-3·P8-9, operations §11 |
| P8-S-06 nginx 자체 오류(400·413·502)가 고정 HTML, 보안 헤더 없음 | ✅ P8-T27(D-119 — problem+json + 보안 헤더). 남은 것: 414 HTML | security-review P8-3, operations §11 |
| 쿠키 심기 남은 위험 D-099 ①~④ — ① 중복이 생기지 않는 심기(형제 서브도메인의 저장소 넘치기·같은 호스트 다른 포트) · ② 중복이 있는 채 로그아웃하면 정본 쿠키에 죽은 id 가 남는다 · ③ 예산 밖 깊은 좌표의 쿠키는 만료하지 못해 매번 다시 로그인(DoS 맞바꿈) · ④ 만료 범위가 운영 호스트 이름 길이에 따라 줄어든다 | 수용·기록 · `__Host-` ✅ P8-T26(D-100 = A — D-110·D-111): ① 의 형제·상위 도메인 경로는 닫힘, 같은 호스트 다른 포트는 남음(같은 호스트에 다른 서비스를 두지 않는 배치 규칙 — operations §11) | D-099, D-100, D-111, operations §11, current-status "미해결 위험·이슈"(세션 쿠키 심기 행) |
| 댓글 목록 최악 경우의 gzip CPU 비용(main 재측정 p50 20.4 → 276.4 ms) | **알고 받아들인 위험**(R1 medium — 사용자 승인 2026-11-16) · 후속 `listComments` `size` 최댓값(계약 — 사용자 결정)·최상위 본문 예산·P8-T02 | D-106, current-status "미해결 위험·이슈" |
| 잔여 BREACH 계열 위험 — 압축이 켜져 공격자가 쓸 수 있는 내용과 숨겨진 내용이 섞인 JSON 목록(관찰자·같은 프로젝트·많은 강제 GET 필요) | 기록 · 후속 Fetch-Metadata | D-106(T01 R8) |
| P7-S-04 대시보드 접근 프로젝트 수 비용 | LOW · D-092 = Option 2 를 줄인 안(D-110): 프로젝트 생성 리밋 ✅ P8-T02(D-112), 워크스페이스당 상한·범위를 SQL 로는 릴리스 한계, P8-T03 닫음 | current-status "미해결 위험·이슈", D-092 |
| 쓰기·업로드 레이트 리밋·첨부 용량 상한 없음(개수 상한만 — 댓글 스팸 → 알림 폭주) | ✅ P8-T02(D-112) — 사용자별 쓰기 한도 넷·워크스페이스 첨부 용량 2 GiB. 남은 것: 한도는 인스턴스 하나의 메모리(ADR-005), 한 구성원이 공유 워크스페이스 용량을 다 쓸 수 있음(설계대로) | current-status "미해결 위험·이슈", D-093 |
| 운영 DB `TASKFLOW_DB_SSL_MODE` 의 약한 값 허용 여부 | ✅ 검증 모드만(P8-FIX-B2 ⑤ — D-112). 남은 위험: `spring.datasource.url` 통째 덮어쓰기만 검사 밖(D-112 — 운영자가 하지 않는다). 덧붙이기·주소별 `sslMode` 는 기동 거부(P8-FIX-B11 — D-113) | current-status "미해결 위험·이슈", D-097 |
| P8-S-07 로그인 없는 multipart 해석(LOW) | ✅ P8-FIX-B12(D-114 — 업로드 두 경로의 POST 밖은 415, ERROR·FORWARD·INCLUDE·ASYNC 디스패치는 해석하지 않음). 남은 것: 2 MB 넘게 계속 보내는 클라이언트는 Tomcat 의 swallow 한도로 연결이 닫혀 이른 415 를 놓칠 수 있다(지금의 이른 401·403 과 같음) · nginx `/api/v1/auth/` 본문 상한(C-8)은 권고 — 사용자 결정으로 남김 · 필터 등록의 디스패치 유형 고정 테스트는 P8-FIX-B14 | security-review P8-12·P8-22, D-113, D-114, current-status "미해결 위험·이슈"(P8-S-07 행), (g) L30·L37·L38 |
| DEF-20261120-01 개수 문장의 계획 불안정(`tasks` 전체 훑기 — 모든 테넌트) | ✅ P8-FIX-B13(D-114 — `FORCE INDEX` 로 고정, Queen 재측정 전체 훑기 0). 남은 것(Queen 결정 — 리뷰 R1, 사용자 "그대로 둠"): 담당자·상태·마감일 같은 선택성 필터도 프로젝트 범위 인덱스를 읽는다 — 비용 상한 = 그 프로젝트의 활성 행 수, 큰 프로젝트의 측정은 후속 후보 | D-113, D-114, current-status "미해결 위험·이슈"(대시보드 접근 프로젝트 수 행), (g) L32·L39 |
| U-11 브라우저 쪽 이미지 디코드 폭탄 | **UNVERIFIED**(실험 입력을 만들지 못함 — 코드 읽기 판단 LOW: 클릭해야 열리는 미리보기, 올리는 사람은 구성원, 영향은 연 사람의 탭) · Queen 결정(사용자 "그대로 둠") · U-11 측정 카드는 사용자 결정으로 남김 | security-review P8-18·P8-19·P8-20 #4, D-113, D-114, (g) L33 |
| 운영 HTTPS 앞단 정의·검증 없음(prod 쿠키 `Secure`) | 미검증 — P8-T20/T21 후보 | operations §11 |
| 운영 구성의 메일 경로 분리(풀스택 api 가 개발 mariadb 와 같은 `default` 네트워크에도 붙는다) | 운영 구성에서 분리할 것 | operations §11, D-101 |
| 운영 악성 파일 검사 없음 — 서버는 압축을 풀지 않아 ZIP·OOXML 내용물을 보지 않는다(막는 것은 확장자 거부 목록·형식 이중 검사) | MVP 밖 · 운영 과제(`MalwareScanner` 포트 — 문서화만) | current-status "미해결 위험·이슈"(ZIP 내부 실행 파일 행), ADR-008 §3.4·§3.10, D-050 |
| 빌드 스크립트 클래스패스의 commons-lang3 3.16.0 MODERATE(CI 는 경고만) | 카드로 올릴지 **사용자 결정**(D-114 — 그대로) | current-status "미해결 위험·이슈"(Java 의존성 행), D-104, D-114 |
| P8-T20 1단계가 재지 않은 범위(P8-S-01 할당 분해·nginx 연결 고갈·브라우저 디코드 폭탄·다중 인스턴스 실행 등) | 미검증 | security-review P8-9 |
| P8-T20 2단계가 재지 않은 범위 — (g) Linux 호스트에서 Docker 뒤의 실제 클라이언트 IP · (b) 2 KB 넘는 압축 응답의 길이 오라클 · (d) 5xx 경로가 남기는 예외 메시지 · `testRuntimeClasspath`·Gradle 플러그인의 OSV · 다중 인스턴스 | UNVERIFIED(이유와 함께) | security-review P8-19, D-113 |

**해결로 기록된 것**(출처가 "해결" 이라고 적은 것만):
- P8-S-01 HIGH(JSON 본문 상한) — P8-FIX-B3(D-098) + P8-T21 토큰 상한(D-102) · current-status "JSON 요청 본문 상한" 행.
- P8-S-03(중복 키)·P8-S-04(CORP)·P8-S-05(방화벽·ERROR 400 헤더) — P8-T21(D-102).
- `QueryDecodingFilter` 의 이른 400 에 CORP 없음(T21 리뷰 R1) — P8-FIX-B5 ①(D-103). current-status "JSON 요청 본문 상한" 행도 이제 해결로 적는다(초안의 ⚠ 는 맞춰짐 — P8-T19 리허설 F-9).
- P8-S-07 LOW(로그인 없는 multipart 해석) — P8-FIX-B12(D-114, security-review P8-22). 남은 것은 위 표.
- DEF-20261120-01(개수 문장의 계획 불안정) — P8-FIX-B13(D-114). 남은 것은 위 표.

## (e) 의존성 점검

| # | 확인 | 방법(출처) | 기대 결과 | 결과 | 일시 | 증거 | 최근 기록(참고 — 통과 아님) |
|---|---|---|---|---|---|---|---|
| E1 | Java 런타임 의존성 | ci.yml `api` 잡의 세 단계 "Java 의존성 목록"·"Java 의존성 점검 — 전체"·"Java 의존성 점검 — 런타임"(OSV-Scanner v2.7.1 이미지 다이제스트 고정 — P8-T16 1단계 D-104, 2단계 D-114). **로컬 실행 형태 = 스킬 §4 E1 블록** — ci.yml 의 `lock.init.gradle`·`osv-scanner.toml`·`policy.jq` 를 그대로 옮겨 쓰고 같은 세 단계를 저장소 밖 `$LOG/java-deps` 에서(`(cd apps/api && JAVA_DEPS_DIR="$LOG/java-deps" ./gradlew --init-script "$LOG/java-deps/lock.init.gradle" dependencies --write-locks > "$LOG/java-deps/dependencies.txt")` → 런타임 줄 → 같은 이미지로 `--all-packages` 검사). **정본은 실행하는 커밋의 ci.yml** — 다르면 ci.yml 을 따른다 | ci.yml 실패 정책 2) 가 모두 성립: 목록 단계 exit 0 · osv-scanner exit 0 또는 1 · 런타임 좌표 ≥ 1 · 런타임 좌표가 모두 출력에 있다(`--all-packages` — 2단계) · 출력 모양 확인 · 차단(CRITICAL·HIGH·UNKNOWN·판정 불가) 0 · 예외 형식(정책 3 — `effectiveUntil` ≤ 오늘(UTC) + 1년) | 통과 | 2026-11-21 21:37~21:38 | 스킬 §4 블록(base `060b805` 의 ci.yml): 목록 exit 0 · 런타임 줄 grep 0 · osv exit 0 · 좌표 87 = expected 87 · missing 0 · shape 0 · 모든 등급 0 · blocking 0 · rows 0 · toml 예외 줄 없음. 전체(기록만) exit 1 — MODERATE 1(commons-lang3 3.16.0, 빌드 스크립트 — 사용자 결정 그대로). 보낸 것: Maven 좌표만 `api.osv.dev` — `LOG/e-deps.txt`·`java-deps/` | D-114 — P8-T19 리허설(base `bb51bde`, 1단계 ci.yml) 런타임 차단 0 · D-104 — 런타임 0건 · 전체 MODERATE 1(commons-lang3 3.16.0, buildscript) |
| E2 | 프런트 운영 의존성 | `npm audit --omit=dev --audit-level=high`(ci.yml `web` 잡 "의존성 점검 — 런타임") | exit 0 | 통과 | 2026-11-21 21:38 | exit 0 · "found 0 vulnerabilities" · 보낸 것: `package-lock.json` 패키지 이름·버전 → npm audit — `LOG/e2-audit.log` | D-114 — P8-T19 리허설(같은 rehearsal.md) exit 0(found 0) · security-review P8-16 — 0(P8-T20 2단계 — D-113) |
| E3 | 프런트 전체(개발 의존성 포함) | `npm audit --audit-level=high`(ci.yml `web` 잡 "의존성 점검 — 전체" — 경고만, 차단 안 함) | 기록만 | 기록만 | 2026-11-21 21:38 | exit 0 · 7 moderate(개발 의존성 — security-review P8-16 과 같음) — `LOG/e3-audit.log` | security-review P8-16 — 전체 `npm audit` 7 moderate(개발 의존성 `minimatch` 사슬, P8-T20 2단계 — D-113) |
| E4 | CI 의 의존성·이미지 단계를 GitHub 에서 | G15 와 함께 — **첫 원격 실행 확인 항목**(P8-T16 2단계 — D-114): 익명 ghcr pull(OSV-Scanner 이미지) · `api.osv.dev` 접근 · amd64 러너 · bash 5.2 · 러너의 awk(예외 형식 검사 — mawk 1.3.4 에서 확인한 것과 같은 결과) · image 잡의 차가운 빌드(캐시 없는 `docker build` 두 개) · 러너의 이미지 저장소(`docker info` — classic 이면 `{{.Size}}` 가 푼 크기, containerd 면 내용 크기; ci.yml 주석의 "러너 기본 = classic" 은 확인 안 됨 — D-115) | 녹색 · 항목마다 확인 결과 | 통과(1 항목 미확인) | 2026-11-22 19:41~19:58 | 1차 run 44957347757: 익명 ghcr pull · `api.osv.dev`(런타임 차단 0) · amd64 러너 · image 잡의 차가운 빌드 · 2차 run 45013630852(D-120): bash 5.2.21 · awk `/usr/bin/gawk`(GNU Awk 5.2.1 — 예외 없는 파일로 형식 검사 통과; **예외 줄이 있을 때 gawk 결과는 미확인**, mawk 1.3.4 에서만) · 이미지 저장소 overlay2(classic — containerd snapshotter 아님) · OSV CRITICAL·HIGH 0 | 기록 없음 — 원격 미실행(D-104·D-114) |

P8-T16 2단계(1단계 리뷰 C2-R1·R2·R4·R5)는 ✅ D-114. 남은 것: 원격 실행(E4·G15 — (g) L4 — ✅ 2차 실행 D-120), T16 리뷰 R1(예외가 있는 상태의 OSV 커버리지를 실제 osv 로 한 번)·R2~R6(주석) → P8-FIX-B14(19차 — (g) L40).

## (f) 문서

브리프 §14 가 요구하는 문서(26개 + 이 파일)와 운영 문서. "있음/없음" = P8-T18 최종본이 worktree(base main `56bca19`) 루트에서 경로마다 파일이 있는지 본 결과 — 31 행 모두 있음(스킬 §5 의 경로 확인과 같은 방법, 명령과 출력은 팩토리 진행 메모 `runtime/reports/T-20261121-154620-b282/progress.md`). P8-T24 가 다시 본다.

**P8-T24 결과(2026-11-21 21:2x — 실행, 스킬 §5)**: 31/31 있음, 비고 ⚠ 0(README 행 ✅ — D-115). — `LOG/f-documents.txt`

| 문서 | 경로 | 있음/없음 | 비고 |
|---|---|---|---|
| README | `README.md` | 있음 | ✅ "CI" 절의 잡 수 = ci.yml 잡 5개(D-115 문서 정리 — 4개 → 5개, image 잡 — P8-T16 2단계). 초안의 "잡 3개 ↔ 4개" 는 맞춰졌다(P8-T19 리허설 F-9) |
| 개발 지침 | `CLAUDE.md` | 있음 | |
| 기여 안내 | `CONTRIBUTING.md` | 있음 | |
| 요구사항 | `docs/requirements/requirements-v1.md` | 있음 | |
| 사용자 스토리 | `docs/requirements/user-stories.md` | 있음 | |
| 수용 기준 | `docs/requirements/acceptance-criteria.md` | 있음 | |
| 아키텍처 개요 | `docs/architecture/architecture-overview.md` | 있음 | |
| ADR-001 | `docs/architecture/decisions/ADR-001-modular-monolith.md` | 있음 | |
| ADR-002 | `docs/architecture/decisions/ADR-002-clean-architecture.md` | 있음 | |
| ADR-003 | `docs/architecture/decisions/ADR-003-mariadb-flyway.md` | 있음 | |
| ADR-004 | `docs/architecture/decisions/ADR-004-custom-fields.md` | 있음 | |
| ADR-005 | `docs/architecture/decisions/ADR-005-auth-security.md` | 있음 | |
| ADR-006 | `docs/architecture/decisions/ADR-006-rest-polling.md` | 있음 | |
| ADR-007 | `docs/architecture/decisions/ADR-007-i18n.md` | 있음 | |
| ADR-008 | `docs/architecture/decisions/ADR-008-file-storage.md` | 있음 | |
| ADR-009 | `docs/architecture/decisions/ADR-009-gantt-dependencies.md` | 있음 | |
| ADR-010 | `docs/architecture/decisions/ADR-010-assignees.md` | 있음 | |
| ADR-011 | `docs/architecture/decisions/ADR-011-audit-concurrency.md` | 있음 | |
| ADR-012 | `docs/architecture/decisions/ADR-012-notifications.md` | 있음 | |
| ERD | `docs/database/erd-v1.md` | 있음 | |
| 스키마 명세 | `docs/database/schema-specification.md` | 있음 | |
| API 계약 | `contracts/openapi.yaml` | 있음 | `info.license` 없음((g) L6) |
| 구현 계획 | `docs/development/implementation-plan.md` | 있음 | |
| 테스트 전략 | `docs/development/testing-strategy.md` | 있음 | |
| 저장소 점검 | `docs/development/repository-assessment.md` | 있음 | |
| 결정 기록 | `docs/development/decision-log.md` | 있음 | |
| 릴리스 체크리스트 | `docs/development/release-checklist.md` | 있음(이 파일 — 초안 P8-T18 11차 D-107, 최종본 19차) | 결과 칸은 P8-T24 |
| 설치(운영 문서) | `docs/operations/installation.md` | 있음 | P8-T17(D-102) |
| 운영(운영 문서) | `docs/operations/operations.md` | 있음 | P8-T17(D-102) |
| 백업·복구(운영 문서) | `docs/operations/backup-recovery.md` | 있음 | P8-T17(D-102) · P8-T18 이 리뷰 R20~R23 문구 반영 |
| 보안 검토(§14 목록 밖) | `docs/development/security-review.md` | 있음 | (d) 의 출처 |

문서 간 어긋남(이 카드의 수정 범위 밖이라 고치지 않는다 — Queen 이 판단). 초안이 적은 셋은 base `bb51bde` 에서 이미 맞춰졌다(P8-T19 리허설 F-9 — base `56bca19` 에서 다시 봄):
- ✅ current-status "미해결 위험·이슈" 의 "JSON 요청 본문 상한" 행 — 이제 `QueryDecodingFilter` CORP 를 "P8-FIX-B5 ①(D-103)에서 해결" 로 적는다.
- ✅ operations §7.1 — "P8-FIX-B8 예정" 줄이 없다. 빈 표 브레이크는 같은 절 "빈 표 브레이크(P8-FIX-B8, D-106)" 로 완료.
- ✅ README "CI" 절의 잡 3개 → 4개. ✅ 위 표의 README 행 — "잡 4개" → 5개(D-115).

## (g) 미완성 기능·운영상 한계

모든 행에 출처가 있다(파일과 절, 또는 결정 번호). "해결" 은 출처가 해결이라고 적은 것만. 해결된 행은 번호를 지키고 ✅ 와 출처를 적는다 — 지우지 않는다.
19차 최종본에서 L1~L33 을 base `56bca19` 의 출처와 다시 대조했고(행마다 출처의 해당 글을 찾음 — 문서 대조, 팩토리 진행 메모), 새 행 L34~L40 은 출처가 "미검증"·"결정 대기"·알려진 것으로 적은 것만 더했다. L41 은 D-115 문서 정리에서 사용자 결정으로 더했다(출처 operations §1).
**P8-T24 결과(2026-11-21 — 문서 대조)**: 41 행 · decision-log 에 없는 결정 번호 0(스킬 §6 기계 확인 — `LOG/g-limits.txt`) · 19차 최종본 대조 뒤 바뀐 출처는 README "CI"(L4 — 잡 5개, "GitHub 에서 실행된 적이 없다" 그대로)와 D-115(L40 해소·L41)뿐(`git diff 56bca19 060b805` — 나머지 출처 절은 바뀌지 않음). 새 한계 후보 없음.

| # | 한계 | 영향·상태 | 출처 |
|---|---|---|---|
| L1 | 레이트 리밋 카운터가 **메모리에만**(단일 인스턴스 고정 창) | 재시작·재생성하면 비워진다. 여러 인스턴스면 한도가 인스턴스 수만큼 는다(다중 인스턴스는 공유 저장소 필요) | ADR-005 §3.6·§5, D-031, operations §11 |
| L2 | 마감 알림 작업(`@Scheduled`)의 **단일 인스턴스 가정** | 여러 인스턴스면 인스턴스마다 돈다 — 중복 알림은 dedupe 키로 막지만 비용이 인스턴스 수만큼 는다(ShedLock 미도입). api 는 한 번에 하나만 띄운다. 고아 파일 정리·첨부 저장소는 L24 | D-032, ADR-012 §3.10, security-review P8-2 #13, operations §8·§10·§11 |
| L3 | P2(추후)로 남긴 것 — 실시간 WebSocket·외부 서비스 연동·고급 자동화·반복 Task·고급 보고서·포트폴리오 관리. 범위 밖 — 물리 삭제 API·미가입자 초대·워크스페이스 보관·팀 삭제·사용자 정의 필드 값 필터/정렬·계정 탈퇴·감사 로그 화면. P2 로 표시된 FR — 저장된 뷰(FR-033) | 만들지 않았다 | requirements-v1 §3A.1·§3A.2·§5.2(FR-033) |
| L4 | CI 가 GitHub 에서 녹색인 적이 없다 | ✅ 2차 원격 실행 2026-11-22(run 45013630852 — D-120): 잡 5개 녹색, e2e 133. 1차(D-118)는 e2e 2 실패(DEF-20261122-01 → P8-FIX-F8). 남은 것: E4 의 예외 줄이 있는 gawk 형식 검사 | README "CI", ci.yml 머리 주석, current-status "외부 승인·자격 증명이 필요한 작업", D-104, D-114 |
| L5 | 운영 SMTP 자격 증명 없음 | 실제 SMTP(인증·TLS·SPF/DKIM)로 보낸 적이 없다 — 개발은 Mailpit | current-status "외부 승인·자격 증명이 필요한 작업", operations §11 |
| L6 | OpenAPI `info.license` 미결정 | ✅ MIT(사용자 결정 2026-11-22 — D-120): `LICENSE` + 계약 `info.license`, Redocly 경고 0 | current-status "외부 승인·자격 증명이 필요한 작업", docs/api/README §13 |
| L7 | 실제 화면 낭독기로 확인하지 않았다 | 자동 점검(axe)·키보드 흐름만. VoiceOver 스모크는 선택 항목 | testing-strategy §11, current-status Phase 5·6·7 게이트 표 "미검증(기록)", D-104·D-105 |
| L8 | 쿠키 심기 남은 위험 D-099 ①~④ | (d) 표 — 수용·기록. ① 의 형제·상위 도메인 경로는 운영 `__Host-` 이름으로 닫힘(P8-T26 — D-111), 같은 호스트 다른 포트는 남음 | D-099, D-100, D-111, operations §11 |
| L9 | Docker Desktop 의 클라이언트 IP — 모든 호스트 연결이 게이트웨이 주소 하나 | IP 기준 리밋 버킷이 하나. 실제 클라이언트 IP 는 Linux 호스트·운영 앞단에서(미검증 — P8-T20 2단계도 UNVERIFIED) | operations §6·§11, testing-strategy §3.4.1, D-101, security-review P8-19 |
| L10 | nginx 자체 오류(400·413·502)가 nginx 고정 HTML, 보안 헤더 없음(P8-S-06) | ✅ P8-T27(D-119) — `/api/` 의 400·413·429·502~504 는 problem+json + 정적 보안 헤더(추적 ID 는 접근 로그에). 남은 것: 414 는 HTML, 503 은 설정만(재지 않음), `/api/` 밖은 HTML(헤더 있음) | security-review P8-3·P8-23, operations §11, D-119 |
| L11 | prod api 로그 첫 줄이 JSON 이 아니었다 | ✅ **해결** — P8-FIX-B5 ⑦(JVM 옵션을 인자 파일로). `USE_SYSTEM_CA_CERTS` 를 켜거나 `JDK_JAVA_OPTIONS` 를 더하면 평문 줄이 다시 생긴다 | D-103, current-status "미해결 위험·이슈"(prod 로그 첫 줄 행) |
| L12 | 댓글 목록 최악 경우의 gzip CPU 비용 | 알고 받아들인 위험(사용자 승인 2026-11-16) — (d) 표 | D-106 |
| L13 | 잔여 BREACH 계열 위험(T01 R8) | 기록, 후속 Fetch-Metadata — (d) 표 | D-106 |
| L14 | Firefox·WebKit 스모크를 실행하지 않았다 | 프로젝트는 정의됨(opt-in). **사용자 결정(2026-11-22): 지원 확인은 Chromium 만 — Firefox·WebKit 은 내려받지 않는다**(NFR-142 를 Chromium 으로 줄임). CI 에도 그 잡은 없다(P8-T16 2단계) | testing-strategy §13.9, D-103, D-106, D-114, D-117 |
| L15 | 고아 첨부 파일 정리를 실제 저장소에서 켠 적이 없다 | 기본 꺼짐·켜도 드라이런. 빈 표 브레이크는 있음(D-106) | operations §7.1, current-status "미해결 위험·이슈"(첨부 고아 파일 행), D-105 |
| L16 | 로그 보존 기간, 백업 주기·보존 기간·보관 위치 | **연기**(사용자 결정 2026-11-22 — 실제 배포 환경이 정해질 때 정한다). 지금은 로그 회전(10m × 3)만 | operations §2·§11, backup-recovery §7, D-098, D-102, D-114, D-117 |
| L17 | 결정 대기 — D-114 "사용자 결정으로 남긴 것"(✅ D-117 로 정한 것: D-094 = B · 보존 기간은 배포 환경 때(L16) · 브라우저는 Chromium 만(L14) · Docker 정리·jf/* 브랜치 정리 = 하기로 — 남은 것:) · 간트 막대의 실기기 확인 · Mantine 상류 이슈 · D-112 의 URL 통째 덮어쓰기를 닫는 카드(L29) · 한도기를 `shared` 로 · U-11 측정 카드(L33) · 내 업무 항목의 담당자 인덱스 고정(D-087 재검토) · nginx `/api/v1/auth/` 본문 상한(L38). 그 밖 current-status "다음 작업" ⏸ — T17 리허설 덤프·tar(D-102) · 복구 검증 스크립트를 저장소 도구로 둘지(D-103) · commons-lang3 카드(D-104), T01 R1 후속 ① `listComments` `size`(계약 — D-106). D-092·D-093·D-097·D-100 은 결정됨(D-110 — P8-T02·P8-FIX-B2 ⑤·P8-T26 ✅ D-111, P8-T03 닫음) | 결정에 따라 카드 완료 또는 "연기 — 한계로 기록"(implementation-plan P8-T24 선행) | D-114 "사용자 결정으로 남긴 것", current-status "다음 작업" ⏸, D-094, D-105·D-106 "사용자 결정으로 남긴 것", D-110 |
| L18 | 첨부 용량·쓰기 레이트 리밋 없음 | ✅ P8-T02(D-112) — 쓰기 한도 넷·워크스페이스 첨부 용량 2 GiB. 한도는 인스턴스 하나의 메모리(ADR-005) | current-status "미해결 위험·이슈"(첨부 용량 행), D-093 |
| L19 | HTTPS 앞단 없음 | prod 쿠키가 `Secure` 라 `localhost` 밖의 http 로는 로그인이 유지되지 않는다 | operations §11, testing-strategy §3.4.1 |
| L20 | 느린 연결(slowloris) — nginx `limit_conn`·짧은 시간 제한 없음(P8-S-02) | ✅ P8-T27(D-119) — 머리 10 s·본문 15 s·IP 당 처리 중 256(→ 429). 남은 것: IP 당 열린 연결 수 상한 없음(`worker_connections` 가 천장), 앞단 프록시가 생기면 키가 하나가 된다 | security-review P8-3·P8-9·P8-23, operations §11, D-119 |
| L21 | 새 마이그레이션이 있는 업그레이드와 되돌리기 | 미검증(v1.0 은 V1~V9 뿐 — 위키 V10 으로 이제 잴 수 있다, 다음 릴리스 점검). 무중단 배포 없음 — 업그레이드 동안 잠깐 멈춘다 | operations §10 |
| L22 | 백업 — 암호화·오프호스트·Linux 호스트·운영 DB·시점 복구(binlog)·큰 데이터 시간·손상본 보존 블록 | 미검증 | backup-recovery §7 |
| L23 | Linux 호스트(Docker Engine)·amd64 에서 실행하지 않았다 | 설치·운영·백업 기록은 Docker Desktop(macOS arm64)에서만. amd64 는 첫 원격 CI 실행의 확인 항목이기도 하다((e) E4) | backup-recovery 머리말·§7, D-102, D-114 |
| L24 | 고아 파일 정리와 첨부 저장소의 **단일 인스턴스 전제** | 정리는 같은 저장소를 두 인스턴스가 정리하지 않는다는 전제다 — 여러 인스턴스에서 안전하다는 출처는 없다. 첨부는 로컬 파일 저장소라 인스턴스가 여럿이면 모두 같은 볼륨을 써야 한다(로컬 FS 는 단일 인스턴스 가정) | operations §7.1·§10, security-review P8-2 #13, ADR-008 §5 |
| L25 | 칸반 열 안 수동 순서(드래그 재정렬 — 아직 FR 번호 없음, 지금 열 안 순서는 FR-065 의 규칙 정렬) | P1 이지만 **Phase 미배정** — API 가 계약에 생길 때까지 열 안 순서는 규칙 정렬 | requirements-v1 §3A.1·A-10(D-041 C-02) |
| L26 | 운영 CA 교체 절차 | **미검증** — 이 저장소에 운영 CA·PKI 가 없다(확인 순서는 제안만) | operations §4, current-status "미해결 위험·이슈"(운영 문서·백업/복구 행), D-101, D-102 |
| L27 | 운영 배포·도메인·클라우드 | 범위 밖 — 사용자 승인 필요. 이 저장소의 배포 정의는 로컬 compose 풀스택뿐(운영 배포 정의 아님 — testing-strategy §3.4.1) | current-status "외부 승인·자격 증명이 필요한 작업", testing-strategy §3.4.1 |
| L28 | (정보) Flyway 12.4 ↔ MariaDB 12.3 | "검증된 최신(11.7)보다 새 버전" 경고만 — 실제 적용·테스트는 정상 | current-status "미해결 위험·이슈", D-038 |
| L29 | 운영 DB URL 통째 덮어쓰기(D-112) | `SPRING_DATASOURCE_URL` 등으로 JDBC URL 을 통째로 바꾸면 `sslMode`·CA·DB 변수 모양 검사를 거치지 않는다 — 운영에서 하지 않는다. URL 변수 덧붙이기·주소별 `sslMode` 는 ✅ P8-FIX-B11 로 기동 거부(D-113). 닫는 카드는 사용자 결정(L17) | D-112, D-113, D-114, operations §4 |
| L30 | 로그인 없는 multipart 해석(P8-S-07, LOW) | ✅ **해소** — P8-FIX-B12(D-114): 업로드 두 경로의 POST 밖은 415, 비 REQUEST 디스패치는 해석하지 않음. 남은 것은 L37·L38 | D-113, D-114, security-review P8-12·P8-22 |
| L31 | JSON 본문 트리 값의 힙 보존 | 상한에서 요청 하나 최악 3.29 MB · 200 스레드 ≈ 운영 힙의 55 %(구성원만) — 상한 20,000 유지(사용자 결정) | D-113, testing-strategy §12 2단계 |
| L32 | 대시보드·목록 개수 문장의 계획 불안정(DEF-20261120-01) | ✅ **해소** — P8-FIX-B13(D-114): `FORCE INDEX` 로 고정, Queen 재측정 전체 훑기 0. 남은 것은 L39 | D-113, D-114 |
| L33 | 브라우저 쪽 이미지 디코드 폭탄(U-11) | UNVERIFIED(추정 LOW — 클릭해야 열리는 미리보기, 구성원만 올림). 측정 카드는 사용자 결정(L17) | D-113, D-114, security-review P8-18 |
| L34 | 첨부 볼륨의 디스크 사용량 감시 | **미검증** — 볼륨 크기를 재는 운영 감시가 없다(워크스페이스 첨부 용량 2 GiB 는 앱이 지킨다 — L18) | operations §7 |
| L35 | Spring Session JDBC 의 만료 세션 정리 주기 | **미검증** — 설정하지 않아 라이브러리 기본값 | operations §9 |
| L36 | MariaDB 이미지를 올릴 때의 자동 업그레이드(`MARIADB_AUTO_UPGRADE=1` 이 기존 볼륨에 `mariadb-upgrade`) | **미검증** | operations §10 |
| L37 | 큰 multipart 의 이른 415(P8-FIX-B12 의 알려진 것) | 2 MB 넘게 계속 보내는 클라이언트는 Tomcat 의 swallow 한도로 연결이 닫혀 이른 415 를 받지 못할 수 있다(지금의 이른 401·403 과 같음) | D-114, security-review P8-22 |
| L38 | nginx `/api/v1/auth/` 본문 상한 없음 | ✅ P8-T27(D-119) — 64k(계약의 가장 큰 인증 요청 5,267 B). 정본 판정은 API 쪽(P8-FIX-B12) | security-review P8-20 #1·P8-22, D-114 "사용자 결정으로 남긴 것" |
| L39 | 개수 고정의 맞바꿈 — 선택성 필터 비용(DEF-20261120-01 뒤) | 담당자·상태·마감일 같은 선택성 필터도 프로젝트 범위 인덱스를 읽는다 — 비용 상한 = 그 프로젝트의 활성 행 수(P101 ≈1.1~1.4 ms). Queen 결정(리뷰 R1 — 사용자 "그대로 둠"), 큰 프로젝트의 측정은 후속 후보 | D-114 |
| L40 | P8-FIX-B14(19차 — 18차 리뷰 low·info 묶음) | ✅ 19차 완료(D-115 — main `873746f`·`7c0636d`·`68347ca`, 동작 변화 없음). 남은 것: 그 리뷰의 low·info(성능 테스트 JavaDoc 위치·ci.yml 이미지 크기 주석의 러너 저장소 단정·전제 단언 가드·`Accept` 없음 고정·이름 바뀐 필드 픽스처·1단계 요약 "Q12 … 모두") — 후속 후보 | D-114, D-115 |
| L41 | api·DB 까지 보는 바깥 헬스 경로 없음 | 바깥 감시는 nginx `/healthz`(nginx 만 확인)와 컨테이너 헬스 상태뿐 — api·DB 의 상태를 바깥에서 보려면 후속 카드(사용자 결정 2026-11-21 — 한계로 기록) | operations §1(바깥 감시 줄), D-115 |

## (h) 태그 절차

1. **버전과 태그 이름은 사람이 정한다.** 이 문서와 작업자는 정하지 않는다.
2. **태그 전에 이 체크리스트를 채운다** — P8-T24 게이트에서 (b)~(e) 의 모든 행에 결과·일시·증거, (f) 다시 확인, (g) 를 게이트 시점으로 갱신.
   채우지 못한 행은 "미실행"·"미검증" 과 이유로 남기고, 그 상태로 태그할지는 사람이 정한다.
3. main 의 로컬 커밋은 Queen 이 준비하고 사람이 승인한다(implementation-plan P8-T24 "통합 방법" — push 없음).
4. **태그를 만들고 push 하는 것은 사람이다**(CLAUDE.md §9 — 원격 push 는 사용자 승인). 지금 저장소에는 원격이 없다(P8-T18 이 `git remote -v` 로 확인 — 출력 없음).
   push 하려면 먼저 사람이 원격을 정한다(current-status "외부 승인·자격 증명이 필요한 작업" — GitHub 원격).
5. 원격이 생긴 뒤 첫 원격 CI 결과로 (b) G15·(e) E4 를 채운다. — ✅ 2026-11-22(1차 D-118 실패·부분 → 2차 D-120 통과)

**P8-T24 결과(2026-11-21)**: 태그 메시지 초안 — 팩토리 `runtime/reports/queen-wave20/release-check-20261121-2115/tag-message.txt`(첫 줄 "<버전 — 사람이 정한다>", 기준 커밋, (b)~(e) 의 통과·미실행 수와 이유, 남은 한계). `git tag`·`git push` 는 실행하지 않았다 — `git remote -v` 출력 없음(D-116).
