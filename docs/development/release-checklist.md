# TaskFlow 릴리스 체크리스트 (P8-T18 — 초안)

> **초안이다.** 결과·일시·증거 칸은 비어 있다. 최종본은 Phase 8 게이트(P8-T24) 직전에 Queen 이 만들고, 게이트를 실행하면서 칸을 채운다
> (implementation-plan §5G P8-T18 "최종본은 게이트 직전" · P8-T24 "release-checklist 결과 칸").
> 이 초안의 출처는 모두 main `3b41d6c`(2026-11-16)에서 열어 확인했다. 그 뒤 출처가 바뀌면 최종본에서 다시 대조한다.
> 근거가 되는 원본 프로젝트 브리프(저장소 밖)는 §11 Phase 8 의 통과 기준과 §14 의 필수 문서 목록만 쓴다 — 여기에는 항목 이름만 적는다.

## (a) 쓰는 법

- **누가 채우나**: Queen 이 P8-T24 에서. 작업자는 칸을 채우지 않는다.
- **행이 "통과" 가 되는 조건**: 그 행의 명령을 실제로 실행했고 **종료 코드·일시·증거(로그·보고서 경로)** 가 칸에 있을 때만. 하나라도 없으면 칸을 비우거나 "미실행"·"미검증" 과 이유를 적는다.
  실행하지 않은 것을 통과로 적지 않는다(CLAUDE.md §8).
- **"최근 기록(참고)" 칸**: 이 초안을 쓸 때 decision-log 등에 남아 있던 마지막 실행이다 — 결정 번호(또는 문서 절)를 함께 적었고 **통과 판정이 아니다**.
  기록이 없으면 "기록 없음". 게이트는 그 값을 옮겨 적지 않고 다시 실행한다.
- **E2E 계열은 한 번에 하나**(D-091 — 카드의 E2E·`npm run e2e:render`·풀스택 E2E·팩토리 게이트의 E2E 를 모두 E2E 로 센다). 게이트는 다른 작업자가 없을 때(P8-T24 — 단독·E2E 독점).
- 브리프 §11 Phase 8 통과 기준(6개)과 이 문서의 절:

| 통과 기준(브리프 §11 Phase 8 — 항목 이름만) | 이 문서 |
|---|---|
| 빌드 | (b) G1·G7 |
| 필수 테스트 | (b) G1·G2·G4~G10·G16·G17, (c) |
| 중요 보안 결함 | (d) |
| 새 DB 설치·마이그레이션 | (c) |
| 실행 방법 문서 | (f) — `docs/operations/` 세 문서 |
| 미완성 기능·운영 한계 | (g) |

## (b) 게이트 명령

| # | 명령 | 어디서 | 기대 결과 | 결과 | 일시 | 증거 | 최근 기록(참고 — 통과 아님) |
|---|---|---|---|---|---|---|---|
| G1 | `./gradlew clean build` | `apps/api` | exit 0 · JUnit 실패 0 · 건너뜀 0 · 테스트 수 기록(ArchUnit·계약 테스트·빈 MariaDB 마이그레이션 테스트 포함 — CLAUDE.md §2·§6·§7) | | | | D-106 — main `31f9d53` 2329(253 스위트) |
| G2 | G1 이 만든 P-21 보고서 `apps/api/build/reports/contract/observed-error-codes.txt` 읽기 | `apps/api` | 계약 `ErrorCode` 54 중 미관측 0(testing-strategy §13.9). `perfTest` 는 다른 파일(`observed-error-codes-perfTest.txt` — D-103)에 쓴다 | | | | D-106 — 54/54 |
| G3 | `./gradlew perfTest` | `apps/api` | exit 0 — **기록만**(기본 빌드 밖 `@Tag("performance")`, CI 게이트 아님 — CLAUDE.md §3). NFR-122·123 수치를 적는다 | | | | D-099 — 21/21 |
| G4 | `npm run lint` | `apps/web` | exit 0(`--max-warnings 0`) | | | | D-106 — 0 |
| G5 | `npm run typecheck` | `apps/web` | exit 0 | | | | D-106 — 0 |
| G6 | `npm run test` | `apps/web` | exit 0 · 실패 0 · 테스트 수 기록 | | | | D-106 — 897(73 파일) |
| G7 | `npm run build` | `apps/web` | exit 0 | | | | D-106 — 0 |
| G8 | `CI=1 npx playwright test --reporter=list,json`(= `CI=1 npm run e2e` + JSON 보고서 — testing-strategy §13.9 실행 기록의 형태). 먼저 저장소 루트에서 `docker compose up -d --wait` | `apps/web` | JSON `stats` unexpected 0 · flaky 0 · 기대 실패 0(`test.fail()` 없음 — testing-strategy §11) · teardown `0 in taskflow`(D-058 격리). P8-T24 는 **연속 2회** | | | | D-106 — 113 모두 통과(ko 56 + en 57) |
| G9 | `npm run e2e:preview` | `apps/web` | exit 0 · 빌드 산출물로 전체 E2E 통과 | | | | D-090 — Phase 7 게이트 30/30(Phase 8 기록 없음) |
| G10 | `E2E_CROSS_BROWSER=1 npm run e2e -- --project=firefox-smoke --project=webkit-smoke` | `apps/web` | 먼저 브라우저 내려받기(`npx playwright install firefox webkit`)에 **사용자 승인**이 필요하다. 승인이 없으면 "미실행" 으로 두고 (g) L14 | | | | 기록 없음 — 내려받기 승인 없음(D-103·D-106) |
| G11 | `npm run e2e:render` | `apps/web` | exit 0 — **기록만**(게이트 아님 — testing-strategy §13.8.1) | | | | D-096 — Queen 측정(P8-T10) |
| G12 | `REDOCLY_TELEMETRY=off npx --yes @redocly/cli@2.71.0 lint <repo>/contracts/openapi.yaml` | 저장소 밖 스크래치 디렉터리(docs/api/README §13 — 저장소에 `package.json` 을 만들지 않는다) | 오류 0. 경고 `info-license` 1 은 알려진 것((g) L6) | | | | docs/api/README §13 — 2026-10-25 오류 0 · 경고 1(D-049·D-050 판 계약 — 그 뒤 계약 설명이 바뀌었다, D-106) |
| G13 | compose 풀스택 — testing-strategy §3.4.1 의 명령: `docker compose --profile fullstack up -d --wait --build` → installation §3.1 확인 → `compose.e2e.yml` 을 덧붙여 다시 `up` → `E2E_BASE_URL=http://localhost:8088 npm run e2e` → 풀스택만 정리(`docker compose down` 금지) | main 체크아웃 루트(worktree 금지 — §3.4.1) | 기동 exit 0 · 서비스 3 healthy · E2E 전체 통과 · 정리 뒤 풀스택 컨테이너·네트워크 0, 개발 `mariadb`·`mailpit` 그대로 | | | | D-106 — 풀스택 기동·nginx 8088 응답 확인(E2E 아님) · 풀스택 E2E 는 D-101 — 30/30 |
| G14 | CI 워크플로 `.github/workflows/ci.yml` — 로컬: 잡 4개(web·api·contract·e2e)의 명령을 같은 순서로(testing-strategy §13.9) + actionlint(`rhysd/actionlint:1.7.12 -no-color` — 실행 형태는 게이트가 증거에 적는다) | 저장소 루트 | actionlint 오류 0 · 잡마다의 명령이 G1·G4~G8·G12 와 **같은 뜻**이고 모두 exit 0. 차이(ci.yml): `./gradlew build`(`clean build` 아님) · `npm run e2e`(JSON 보고서 없음) · Redocly 는 저장소 루트에서 `npx --yes @redocly/cli@2.71.0 lint contracts/openapi.yaml` | | | | D-104 — actionlint 0 |
| G15 | CI 워크플로의 **GitHub 원격 실행** | GitHub | 잡 4개 녹색. **지금은 실행할 수 없다** — 원격 저장소가 없다(push 필요 — 사람). 원격이 생기기 전에는 "미실행" 으로 두고 (g) L4 | | | | 기록 없음 — 원격 미실행(README "CI", ci.yml 머리 주석, D-104) |
| G16 | 추적성 점검(P-12) | 저장소 전체(테스트 태그) | 모든 TS·E2E ID 와 그 AC 에 태그된 테스트가 1개 이상이고 ID 마다 최신 실행 결과가 기록돼 있다(testing-strategy §13.9) | | | | testing-strategy §13.9.1 #14 — 2026-11-08 base `0d10b94`(P8-T23 — D-101) |
| G17 | testing-strategy §13.9.1 판정 표와 빈칸 T23-G01~G17 다시 대조(P8-T24 카드 "게이트 직전에 다시 대조") | 문서 대조 | 빈칸마다 "해결(출처)" 또는 "남음 — 한계로 기록" | | | | testing-strategy §13.9.1 — 2026-11-08 판정 재료(게이트 판정 아님, D-101) |

## (c) 신규 설치·마이그레이션

| # | 확인 | 방법(출처) | 기대 결과 | 결과 | 일시 | 증거 | 최근 기록(참고 — 통과 아님) |
|---|---|---|---|---|---|---|---|
| C1 | 빈 풀스택 볼륨으로 첫 기동 | installation §3(main 체크아웃 형태)·§3.1, testing-strategy §3.4.1 | `up -d --wait --build` exit 0 · `api`·`fullstack-db`·`web` healthy · `/` 200 · `/api/v1/auth/csrf` 200 · `/actuator/health` 404 | | | | D-101 — P8-T15 신규 설치(Queen main `832bd2a`) |
| C2 | Flyway 가 빈 DB 에 V1~V9 를 적용 | installation §3.2 — api 로그와 `flyway_schema_history` 조회 | `Successfully applied 9 migrations` · 9행 모두 `success=1` · 기본 테이블 35. 마이그레이션은 main `3b41d6c` 에서 `apps/api/src/main/resources/db/migration/` V1~V9 — 새 마이그레이션이 생기면 기대 수를 고친다 | | | | installation §3.2 기록 2026-11-09(P8-T17 — D-102) |
| C3 | 빈 MariaDB(Testcontainers)에 처음부터 전체 마이그레이션 | G1 에 포함(CLAUDE.md §6) | G1 결과로 판정 | | | | D-106(G1 과 같음) |
| C4 | E2E 전용 DB 를 새로 만든 뒤 전체 마이그레이션 → E2E | G8 에 포함 — 매 기동 `taskflow_e2e` 재생성(D-058), testing-strategy §13.9 "신규 설치" | G8 통과 · 격리 확인(`9 Flyway migrations applied`) | | | | D-106(G8 과 같음) |
| C5 | 기존 볼륨으로 다시 기동 | installation §3.2 마지막 줄, backup-recovery §3.2 ⑧ | `No migration necessary` | | | | backup-recovery §3.2 ⑧ 리허설(P8-T17 — D-102) |
| C6 | 새 마이그레이션이 있는 업그레이드와 되돌리기 | operations §10 | 이 base 에는 V1~V9 뿐이라 **미검증** — 새 마이그레이션이 생기는 카드에서 잰다((g) L21) | | | | 기록 없음(operations §10) |

## (d) 보안

| # | 확인 | 방법(출처) | 기대 결과 | 결과 | 일시 | 증거 | 최근 기록(참고 — 통과 아님) |
|---|---|---|---|---|---|---|---|
| S1 | 미해결 CRITICAL·HIGH = 0 | **P8-T20 2단계** 보고서로 확인(implementation-plan P8-T20 — 2단계는 구현 카드 병합 뒤), testing-strategy §13.9 | CRITICAL 0 · HIGH 0(미해결) | | | | P8-T20 1단계(security-review "Phase 8 (P8-T20) — 1단계" P8-3 — D-098): CRITICAL 0 · HIGH 1(P8-S-01) → 해결 P8-FIX-B3(D-098)·보강 P8-T21(D-102) |
| S2 | 보안 테스트마다 가드 부수기 기록 | testing-strategy §13.9 · §14.2 | 기록 빠진 보안 테스트 0 | | | | 기록 없음(게이트에서 대조) |

**남은 위험**(초안 시점 — S1 이 다시 판정한다):

| 위험 | 상태 | 출처 |
|---|---|---|
| P8-S-02 slowloris — nginx 에 `limit_conn`·짧은 시간 제한 없음(nginx 가 본문을 버퍼링해 api 스레드는 쥐지 못한다, 연결 고갈 미측정) | LOW · 열림(nginx 카드) | security-review P8-3·P8-9, operations §11 |
| P8-S-06 nginx 자체 오류(400·413·502)가 고정 HTML, 보안 헤더 없음 | LOW · 열림(nginx 카드) | security-review P8-3, operations §11 |
| 쿠키 심기 남은 위험 D-099 ①~④ — ① 중복이 생기지 않는 심기(형제 서브도메인의 저장소 넘치기·같은 호스트 다른 포트)는 `__Host-` 만 닫는다 · ② 중복이 있는 채 로그아웃하면 정본 쿠키에 죽은 id 가 남는다 · ③ 예산 밖 깊은 좌표의 쿠키는 만료하지 못해 매번 다시 로그인(DoS 맞바꿈) · ④ 만료 범위가 운영 호스트 이름 길이에 따라 줄어든다 | 수용·기록 · `__Host-` 는 **D-100 결정 대기** → P8-T26 | D-099, D-100, current-status "미해결 위험·이슈" |
| 댓글 목록 최악 경우의 gzip CPU 비용(main 재측정 p50 20.4 → 276.4 ms) | **알고 받아들인 위험**(R1 medium — 사용자 승인 2026-11-16) · 후속 `listComments` `size` 최댓값(계약 — 사용자 결정)·최상위 본문 예산·P8-T02 | D-106, current-status "미해결 위험·이슈" |
| 잔여 BREACH 계열 위험 — 압축이 켜져 공격자가 쓸 수 있는 내용과 숨겨진 내용이 섞인 JSON 목록(관찰자·같은 프로젝트·많은 강제 GET 필요) | 기록 · 후속 Fetch-Metadata | D-106(T01 R8) |
| P7-S-04 대시보드 접근 프로젝트 수 비용 | LOW · D-092 = Option 2 를 줄인 안(D-110): 프로젝트 생성 리밋 ✅ P8-T02(D-112), 워크스페이스당 상한·범위를 SQL 로는 릴리스 한계, P8-T03 닫음 | current-status "미해결 위험·이슈", D-092 |
| 쓰기·업로드 레이트 리밋·첨부 용량 상한 없음(개수 상한만 — 댓글 스팸 → 알림 폭주) | ✅ P8-T02(D-112) — 사용자별 쓰기 한도 넷·워크스페이스 첨부 용량 2 GiB. 남은 것: 한도는 인스턴스 하나의 메모리(ADR-005), 한 구성원이 공유 워크스페이스 용량을 다 쓸 수 있음(설계대로) | current-status "미해결 위험·이슈", D-093 |
| 운영 DB `TASKFLOW_DB_SSL_MODE` 의 약한 값 허용 여부 | ✅ 검증 모드만(P8-FIX-B2 ⑤ — D-112). 남은 위험: `spring.datasource.url` 통째 덮어쓰기만 검사 밖(D-112 — 운영자가 하지 않는다). 덧붙이기·주소별 `sslMode` 는 기동 거부(P8-FIX-B11 — D-113) | current-status "미해결 위험·이슈", D-097 |
| 운영 HTTPS 앞단 정의·검증 없음(prod 쿠키 `Secure`) | 미검증 — P8-T20/T21 후보 | operations §11 |
| 운영 구성의 메일 경로 분리(풀스택 api 가 개발 mariadb 와 같은 `default` 네트워크에도 붙는다) | 운영 구성에서 분리할 것 | operations §11, D-101 |
| 운영 악성 파일 검사 없음 — 서버는 압축을 풀지 않아 ZIP·OOXML 내용물을 보지 않는다(막는 것은 확장자 거부 목록·형식 이중 검사) | MVP 밖 · 운영 과제(`MalwareScanner` 포트 — 문서화만) | current-status "미해결 위험·이슈"(ZIP 내부 실행 파일 행), ADR-008 §3.4·§3.10, D-050 |
| 빌드 스크립트 클래스패스의 commons-lang3 3.16.0 MODERATE(CI 는 경고만) | 카드로 올릴지 **사용자 결정** | current-status "미해결 위험·이슈"(Java 의존성 행), D-104 |
| P8-T20 1단계가 재지 않은 범위(P8-S-01 할당 분해·nginx 연결 고갈·브라우저 디코드 폭탄·다중 인스턴스 실행 등) | 미검증 | security-review P8-9 |

**해결로 기록된 것**(출처가 "해결" 이라고 적은 것만):
- P8-S-01 HIGH(JSON 본문 상한) — P8-FIX-B3(D-098) + P8-T21 토큰 상한(D-102) · current-status "JSON 요청 본문 상한" 행.
- P8-S-03(중복 키)·P8-S-04(CORP)·P8-S-05(방화벽·ERROR 400 헤더) — P8-T21(D-102).
- `QueryDecodingFilter` 의 이른 400 에 CORP 없음(T21 리뷰 R1) — P8-FIX-B5 ①(D-103). ⚠ current-status "JSON 요청 본문 상한" 행은 아직 "남은 것" 으로 적고 있다 — 최종본 전에 Queen 이 맞춘다((f) 끝).

## (e) 의존성 점검

| # | 확인 | 방법(출처) | 기대 결과 | 결과 | 일시 | 증거 | 최근 기록(참고 — 통과 아님) |
|---|---|---|---|---|---|---|---|
| E1 | Java 런타임 의존성 | CI `api` 잡의 OSV-Scanner v2.7.1(이미지 다이제스트 고정 — ci.yml, P8-T16 1단계 D-104). 로컬에서 같은 단계 | 런타임 CRITICAL·HIGH·UNKNOWN·판정 불가 0(있으면 실패 — D-104) | | | | D-104 — 런타임 0건 · 전체 MODERATE 1(commons-lang3 3.16.0, buildscript) |
| E2 | 프런트 운영 의존성 | `npm audit --omit=dev --audit-level=high`(ci.yml `web` 잡) | exit 0 | | | | security-review P8-7 — `npm audit --omit=dev` 0(P8-T20 1단계 — D-098) |
| E3 | 프런트 전체(개발 의존성 포함) | ci.yml `web` 잡의 전체 점검 — 경고만, 차단 안 함 | 기록만 | | | | 기록 없음(Phase 8 — security-review P8-7 은 돌리지 않았다고 적음) |
| E4 | CI 의 의존성 단계를 GitHub 에서 | G15 와 함께 — 첫 원격 실행 때 익명 ghcr pull·api.osv.dev 접근 확인(D-104 R6) | 녹색 | | | | 기록 없음 — 원격 미실행(D-104) |

P8-T16 2단계 입력(C2-R1·R2·R4·R5)은 current-status "미해결 위험·이슈" 의 Java 의존성 행에 있다.

## (f) 문서

브리프 §14 가 요구하는 문서(26개 + 이 파일)와 운영 문서. "있음/없음" = P8-T18 이 worktree(base main `3b41d6c`) 루트에서 경로마다 파일이 있는지 본 결과(명령과 출력은 팩토리 진행 메모 `runtime/reports/T-20261116-222204-5375/progress.md`). 최종본에서 다시 본다.

| 문서 | 경로 | 있음/없음 | 비고 |
|---|---|---|---|
| README | `README.md` | 있음 | ⚠ "CI" 절은 잡 3개라고 적지만 ci.yml 머리 주석은 잡 4개(e2e 포함) — P8-T24 의 README 수치 정리 때 |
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
| 릴리스 체크리스트 | `docs/development/release-checklist.md` | 있음(이 파일 — P8-T18 초안, 그 전에는 없었다) | 최종본 P8-T24 |
| 설치(운영 문서) | `docs/operations/installation.md` | 있음 | P8-T17(D-102) |
| 운영(운영 문서) | `docs/operations/operations.md` | 있음 | P8-T17(D-102) |
| 백업·복구(운영 문서) | `docs/operations/backup-recovery.md` | 있음 | P8-T17(D-102) · P8-T18 이 리뷰 R20~R23 문구 반영 |
| 보안 검토(§14 목록 밖) | `docs/development/security-review.md` | 있음 | (d) 의 출처 |

P8-T18 이 출처를 열다 본 문서 간 어긋남(이 카드의 수정 범위 밖이라 고치지 않았다 — 최종본 전에 Queen 이 판단):
- current-status "미해결 위험·이슈" 의 "JSON 요청 본문 상한" 행이 `QueryDecodingFilter` CORP 를 "남은 것" 으로 적는다 — D-103 은 P8-FIX-B5 ① 에서 해결로 기록.
- operations §7.1 의 ⚠ 줄이 빈 DB 브레이크를 "P8-FIX-B8 예정" 이라고 적는다 — 같은 절의 마지막 줄과 D-106 은 완료로 기록.
- README "CI" 절의 잡 수(위 표).

## (g) 미완성 기능·운영상 한계

모든 행에 출처가 있다(파일과 절, 또는 결정 번호). "해결" 은 출처가 해결이라고 적은 것만.

| # | 한계 | 영향·상태 | 출처 |
|---|---|---|---|
| L1 | 레이트 리밋 카운터가 **메모리에만**(단일 인스턴스 고정 창) | 재시작·재생성하면 비워진다. 여러 인스턴스면 한도가 인스턴스 수만큼 는다(다중 인스턴스는 공유 저장소 필요) | ADR-005 §3.6·§5, D-031, operations §11 |
| L2 | 마감 알림 작업(`@Scheduled`)의 **단일 인스턴스 가정** | 여러 인스턴스면 인스턴스마다 돈다 — 중복 알림은 dedupe 키로 막지만 비용이 인스턴스 수만큼 는다(ShedLock 미도입). api 는 한 번에 하나만 띄운다. 고아 파일 정리·첨부 저장소는 L24 | D-032, ADR-012 §3.10, security-review P8-2 #13, operations §8·§10 |
| L3 | P2(추후)로 남긴 것 — 실시간 WebSocket·외부 서비스 연동·고급 자동화·반복 Task·고급 보고서·포트폴리오 관리. 범위 밖 — 물리 삭제 API·미가입자 초대·워크스페이스 보관·팀 삭제·사용자 정의 필드 값 필터/정렬·계정 탈퇴·감사 로그 화면. P2 로 표시된 FR — 저장된 뷰(FR-033) | 만들지 않았다 | requirements-v1 §3A.1·§3A.2·§5.2(FR-033) |
| L4 | CI 를 GitHub 에서 실행한 적이 없다 | 원격 저장소 없음 — push 필요(사람). 워크플로는 로컬 명령·actionlint 로만 확인 | README "CI", ci.yml 머리 주석, current-status "외부 승인·자격 증명이 필요한 작업", D-104 |
| L5 | 운영 SMTP 자격 증명 없음 | 실제 SMTP(인증·TLS·SPF/DKIM)로 보낸 적이 없다 — 개발은 Mailpit | current-status "외부 승인·자격 증명이 필요한 작업", operations §11 |
| L6 | OpenAPI `info.license` 미결정 | Redocly 경고 1(`info-license`) — 임의로 정하지 않는다 | current-status "외부 승인·자격 증명이 필요한 작업", docs/api/README §13 |
| L7 | 실제 화면 낭독기로 확인하지 않았다 | 자동 점검(axe)·키보드 흐름만. VoiceOver 스모크는 선택 항목 | testing-strategy §11, current-status Phase 5·6·7 게이트 표 "미검증(기록)", D-104·D-105 |
| L8 | 쿠키 심기 남은 위험 D-099 ①~④ | (d) 표 — 수용·기록. ① 의 형제·상위 도메인 경로는 운영 `__Host-` 이름으로 닫힘(P8-T26 — D-111), 같은 호스트 다른 포트는 남음 | D-099, D-100, D-111 |
| L9 | Docker Desktop 의 클라이언트 IP — 모든 호스트 연결이 게이트웨이 주소 하나 | IP 기준 리밋 버킷이 하나. 실제 클라이언트 IP 는 Linux 호스트·운영 앞단에서(미검증) | operations §6·§11, testing-strategy §3.4.1, D-101 |
| L10 | nginx 자체 오류(400·413·502)가 nginx 고정 HTML, 보안 헤더 없음(P8-S-06) | JSON·업로드 크기 초과·잘못된 요청 줄·api 없음이 `text/html` 로 온다(입력 반사 없음) | security-review P8-3, operations §11 |
| L11 | prod api 로그 첫 줄이 JSON 이 아니었다 | **해결** — P8-FIX-B5 ⑦(JVM 옵션을 인자 파일로). `USE_SYSTEM_CA_CERTS` 를 켜거나 `JDK_JAVA_OPTIONS` 를 더하면 평문 줄이 다시 생긴다 | D-103, current-status "미해결 위험·이슈"(prod 로그 첫 줄 행) |
| L12 | 댓글 목록 최악 경우의 gzip CPU 비용 | 알고 받아들인 위험(사용자 승인 2026-11-16) — (d) 표 | D-106 |
| L13 | 잔여 BREACH 계열 위험(T01 R8) | 기록, 후속 Fetch-Metadata — (d) 표 | D-106 |
| L14 | Firefox·WebKit 스모크를 실행하지 않았다 | 프로젝트는 정의됨(opt-in). 브라우저 내려받기가 승인되지 않았다 | testing-strategy §13.9, D-103, D-106 |
| L15 | 고아 첨부 파일 정리를 실제 저장소에서 켠 적이 없다 | 기본 꺼짐·켜도 드라이런. 빈 표 브레이크는 있음(D-106) | operations §7.1, current-status "미해결 위험·이슈"(첨부 고아 파일 행), D-105 |
| L16 | 로그 보존 기간, 백업 주기·보존 기간·보관 위치 | **결정 대기**(사용자). 지금은 로그 회전(10m × 3)만 | operations §2·§11, backup-recovery §7, D-098, D-102 |
| L17 | 결정 대기 — D-094(작업자 커밋 방식 — 형식상 Proposed, 기본값 B 로 진행) · 그 밖 current-status "다음 작업" ⏸ 목록 — Docker 정리(D-103) · T17 리허설 덤프·tar(D-102) · Playwright Firefox·WebKit 내려받기 · jf/* 브랜치 · 복구 검증 스크립트를 저장소 도구로 둘지(D-103) · commons-lang3 카드(D-104) · T01 R1 후속 ① `listComments` `size`(계약 — D-106). D-092·D-093·D-097·D-100 은 결정됨(D-110 — P8-T02·P8-FIX-B2 ⑤·P8-T26 ✅ D-111, P8-T03 닫음) | 결정에 따라 카드 완료 또는 "연기 — 한계로 기록"(implementation-plan P8-T24 선행) | current-status "다음 작업" ⏸, D-094, D-105·D-106 "사용자 결정으로 남긴 것", D-110 |
| L18 | 첨부 용량·쓰기 레이트 리밋 없음 | ✅ P8-T02(D-112) — 쓰기 한도 넷·워크스페이스 첨부 용량 2 GiB. 한도는 인스턴스 하나의 메모리(ADR-005) | current-status "미해결 위험·이슈"(첨부 용량 행), D-093 |
| L19 | HTTPS 앞단 없음 | prod 쿠키가 `Secure` 라 `localhost` 밖의 http 로는 로그인이 유지되지 않는다 | operations §11, testing-strategy §3.4.1 |
| L20 | 느린 연결(slowloris) — nginx `limit_conn`·짧은 시간 제한 없음(P8-S-02) | 연결 고갈 미측정 | security-review P8-3·P8-9, operations §11 |
| L21 | 새 마이그레이션이 있는 업그레이드와 되돌리기 | 미검증(V1~V9 뿐). 무중단 배포 없음 — 업그레이드 동안 잠깐 멈춘다 | operations §10 |
| L22 | 백업 — 암호화·오프호스트·Linux 호스트·운영 DB·시점 복구(binlog)·큰 데이터 시간·손상본 보존 블록 | 미검증 | backup-recovery §7 |
| L23 | Linux 호스트(Docker Engine)·amd64 에서 실행하지 않았다 | 설치·운영·백업 기록은 Docker Desktop(macOS arm64)에서만 | backup-recovery 머리말·§7, D-102 |
| L24 | 고아 파일 정리와 첨부 저장소의 **단일 인스턴스 전제** | 정리는 같은 저장소를 두 인스턴스가 정리하지 않는다는 전제다 — 여러 인스턴스에서 안전하다는 출처는 없다. 첨부는 로컬 파일 저장소라 인스턴스가 여럿이면 모두 같은 볼륨을 써야 한다(로컬 FS 는 단일 인스턴스 가정) | operations §7.1·§10, security-review P8-2 #13, ADR-008 §5 |
| L25 | 칸반 열 안 수동 순서(드래그 재정렬 — 아직 FR 번호 없음, 지금 열 안 순서는 FR-065 의 규칙 정렬) | P1 이지만 **Phase 미배정** — API 가 계약에 생길 때까지 열 안 순서는 규칙 정렬 | requirements-v1 §3A.1·A-10(D-041 C-02) |
| L26 | 운영 CA 교체 절차 | **미검증** — 이 저장소에 운영 CA·PKI 가 없다(확인 순서는 제안만) | operations §4, current-status "미해결 위험·이슈"(운영 문서·백업/복구 행), D-101, D-102 |
| L27 | 운영 배포·도메인·클라우드 | 범위 밖 — 사용자 승인 필요. 이 저장소의 배포 정의는 로컬 compose 풀스택뿐(운영 배포 정의 아님 — testing-strategy §3.4.1) | current-status "외부 승인·자격 증명이 필요한 작업", testing-strategy §3.4.1 |
| L28 | (정보) Flyway 12.4 ↔ MariaDB 12.3 | "검증된 최신(11.7)보다 새 버전" 경고만 — 실제 적용·테스트는 정상 | current-status "미해결 위험·이슈", D-038 |
| L29 | 운영 DB URL 통째 덮어쓰기(D-112) | `SPRING_DATASOURCE_URL` 등으로 JDBC URL 을 통째로 바꾸면 `sslMode`·CA·DB 변수 모양 검사를 거치지 않는다 — 운영에서 하지 않는다. URL 변수 덧붙이기·주소별 `sslMode` 는 ✅ P8-FIX-B11 로 기동 거부(D-113) | D-112, D-113, operations "DB TLS" |
| L30 | 로그인 없는 multipart 해석(P8-S-07, LOW) | 업로드가 아닌 경로·토큰 없는 GET·방화벽 거부 URL 의 ERROR 디스패치에서 multipart 를 해석 — ✅ P8-FIX-B12(D-114)로 해소. 남은 것: 2 MB 넘게 계속 보내는 클라이언트는 이른 415 를 놓칠 수 있음, nginx `/api/v1/auth/` 본문 상한 권고 | D-113, D-114, security-review P8-12·P8-22 |
| L31 | JSON 본문 트리 값의 힙 보존 | 상한에서 요청 하나 최악 3.29 MB · 200 스레드 ≈ 운영 힙의 55 %(구성원만) — 상한 20,000 유지(사용자 결정) | D-113, testing-strategy §12 2단계 |
| L32 | 대시보드·목록 개수 문장의 계획 불안정(DEF-20261120-01) | ✅ P8-FIX-B13(D-114) — `FORCE INDEX` 로 고정, Queen 재측정 전체 훑기 0. 남은 것: 선택성 필터도 프로젝트 범위를 읽는다(비용 상한 = 그 프로젝트의 크기) | D-113, D-114 |
| L33 | 브라우저 쪽 이미지 디코드 폭탄(U-11) | UNVERIFIED(추정 LOW — 클릭해야 열리는 미리보기, 구성원만 올림) | D-113, security-review P8-18 |

## (h) 태그 절차

1. **버전과 태그 이름은 사람이 정한다.** 이 문서와 작업자는 정하지 않는다.
2. **태그 전에 이 체크리스트를 채운다** — P8-T24 게이트에서 (b)~(e) 의 모든 행에 결과·일시·증거, (f) 다시 확인, (g) 를 게이트 시점으로 갱신.
   채우지 못한 행은 "미실행"·"미검증" 과 이유로 남기고, 그 상태로 태그할지는 사람이 정한다.
3. main 의 로컬 커밋은 Queen 이 준비하고 사람이 승인한다(implementation-plan P8-T24 "통합 방법" — push 없음).
4. **태그를 만들고 push 하는 것은 사람이다**(CLAUDE.md §9 — 원격 push 는 사용자 승인). 지금 저장소에는 원격이 없다(P8-T18 이 `git remote -v` 로 확인 — 출력 없음).
   push 하려면 먼저 사람이 원격을 정한다(current-status "외부 승인·자격 증명이 필요한 작업" — GitHub 원격).
5. 원격이 생긴 뒤 첫 원격 CI 결과로 (b) G15·(e) E4 를 채운다.
