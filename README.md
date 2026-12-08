# TaskFlow

개인 Todo 와 팀 프로젝트 관리를 하나의 웹 서비스로 제공하는 통합 업무 관리 플랫폼입니다.
리스트·칸반·간트는 같은 Task 를 다르게 보여 주고, 개인 Todo 도 개인 워크스페이스의 Task 로 다룹니다.

- 구조: Modular Monolith + Clean Architecture, REST `/api/v1`, 계약 우선(OpenAPI 3.1)
- 백엔드: Java 21 · Spring Boot 4.1 · Spring JDBC(`JdbcClient`) · Flyway · MariaDB 12.3
- 프런트엔드: React 19 · TypeScript 6 · Vite 8 · TanStack Query 5 · Mantine 9
- 정확한 버전과 근거는 [`docs/development/decision-log.md`](docs/development/decision-log.md) D-002

> **상태: v1.0.0 발행(2026-11-22) 뒤 Phase 9 — 위키(W1~W14)·계층 업무 WBS(WBS-01~14) 구현 완료(로컬 main), V11 배포는 보류(사용자 — 서버 DB 덤프 먼저).** 기능 — 인증·워크스페이스(Phase 2), 프로젝트·Task(Phase 3), 워크플로·사용자 정의 필드(Phase 4),
> 업무 뷰(리스트·칸반·간트·의존성·마일스톤 — Phase 5), 댓글·첨부·활동 이력·알림(Phase 6)에 더해 통합 대시보드(내 담당 업무 수·지연·마감 임박,
> 프로젝트 진행률 — 120초 폴링), 내 업무 화면, 프로젝트 대시보드(상태별·담당자별)가 동작한다(API 오퍼레이션 106개 모두 `implemented` — Phase 2~7 의 89개, Phase 9 위키 15개와 WBS 2개 `moveTask`·`getTaskTree`).
> Phase 9 계층 업무(WBS — D-128~D-133): Task 를 5단계까지 하위로 나누고 WBS 코드(`1`·`1.1`·`1.1.1`)를 붙인다. 자식이 있는 요약 Task 의 시작·마감은 자식에서 집계한
> 읽기 전용 값이고, 진척은 완료된 잎 업무 수 / 취소되지 않은 잎 업무 수다. 리스트는 트리그리드(접기·펼치기, Alt+Shift+화살표·행 메뉴·마우스 끌어 놓기로 들여쓰기·내어쓰기·순서 바꾸기),
> 간트는 요약 막대(끌기·크기 조절 없음)와 접기·펼치기, 보드 카드는 WBS 코드와 요약 배지를 보인다. 리스트·보드·타임라인 필터에 최상위 업무 고르기와 잎 업무만 보기가 있다.
> 진행 상황은 [`docs/development/current-status.md`](docs/development/current-status.md).
> 아래 명령에는 상태를 붙였다. **검증됨** 은 이 저장소에서 실제로 실행해 확인한 명령이고(날짜는 각 행),
> 그렇지 않은 명령은 실행되는 것처럼 읽지 말 것.

## 요구 도구

2026-10-25 개발 머신(macOS 26.6.2, Apple Silicon) 실측 기준.

| 도구 | 요구 | 실측 | 비고 |
|---|---|---|---|
| JDK | 17 이상 (Gradle 실행용) | Temurin 17.0.19 | Java 21 은 Gradle toolchain(foojay)이 내려받는다. `JAVA_HOME` 을 바꾸지 않는다 |
| Node.js | 22.22 이상 | 24.16.0 | `apps/web/package.json` 의 `engines`. CI 는 Node 24 |
| npm | Node 에 포함된 버전 | 11.17.0 | 패키지 매니저는 npm 만 쓴다 |
| Docker | Engine + Compose v2 이상 | Docker Desktop 29.5.2 / Compose v5.1.3 | 헬스 체크 `start_interval` 에 Engine 25 이상 필요 |
| Git | — | 2.54.0 | |

Gradle 은 전역 설치본을 쓰지 않는다 — 항상 래퍼 `./gradlew`(9.7.1 고정).

## 빠른 시작

### 1. 개발용 DB·메일 서버 (MariaDB · Mailpit) — 검증됨

저장소 루트에서 실행한다. `.env` 가 없어도 개발 기본값으로 뜬다.

```bash
docker compose up -d --wait --wait-timeout 120   # 기동 + healthy 가 될 때까지 대기 (검증됨)
docker compose ps                                # 상태: 두 서비스 모두 (healthy) (검증됨)
docker compose logs --tail 50 mariadb            # 로그 (검증됨)
docker compose down                              # 중지·삭제. DB 데이터 볼륨은 남는다 (검증됨)
```

- `docker compose up -d` 만 써도 된다(검증됨). 그때는 `docker compose ps` 에서 `(healthy)` 를 확인한 뒤 쓴다.
- 첫 기동은 DB 초기화가 들어간다(실측 약 4초). 이후 `down` → `up` 은 기존 데이터를 그대로 쓴다(검증됨).
- 컨테이너 안 DB 콘솔(검증됨):

  ```bash
  docker compose exec mariadb sh -c 'mariadb -u"$MARIADB_USER" -p"$MARIADB_PASSWORD" "$MARIADB_DATABASE"'
  ```

- 보낸 메일 확인: <http://localhost:8025> (Mailpit 웹 UI, 검증됨)

확인된 DB 설정(실측): MariaDB 12.3.3, 문자셋 `utf8mb4`, 콜레이션 `utf8mb4_uca1400_ai_ci`(D-035),
전역 시간대 `+00:00`(D-007), 네이티브 `UUID` 컬럼 타입 사용 가능(D-006).
설정 파일: [`deploy/docker/mariadb/conf.d/taskflow.cnf`](deploy/docker/mariadb/conf.d/taskflow.cnf)

### 2. 환경 변수 바꾸기 — `cp` 단계는 미검증(작성 시 실제 `.env` 를 만들지 않음)

```bash
cp deploy/env/taskflow.env.example .env   # 그다음 .env 에서 필요한 값만 고친다. .env 는 커밋하지 않는다
```

- 변수 목록·설명·운영 주의는 [`deploy/env/taskflow.env.example`](deploy/env/taskflow.env.example)(D-036). 기본값과 compose 의
  기본값은 같다(`docker compose --env-file deploy/env/taskflow.env.example config` 렌더링이 기본 렌더링과 동일함을 검증함).
- 템플릿이 루트 `.env.example` 이 아닌 이유: 개발에 쓰는 Claude Code 의 사용자 전역 권한 규칙이 `.env.*` 를 막아 에이전트가 그 이름으로
  만들 수 없었다(D-056). 루트에도 두려면 `cp deploy/env/taskflow.env.example .env.example`.
- ⚠ DB 이름·계정·비밀번호는 **데이터 볼륨이 비어 있을 때(첫 초기화) 한 번만** 적용된다.
  이후 `.env` 를 바꿔도 기존 DB 계정은 바뀌지 않는다.
- DB 를 완전히 초기화하려면 데이터 볼륨(`taskflow-mariadb-data`)을 지워야 한다 — 데이터가 모두 사라진다.
  (`docker compose down -v` — 미검증, 신중히)

### 3. 백엔드 (`apps/api`)

| 목적 | 명령 | 상태 |
|---|---|---|
| 빌드(단위·Testcontainers 통합·마이그레이션·ArchUnit·계약 드리프트·응답 스키마 검증 테스트 포함) | `cd apps/api && ./gradlew build` | **검증됨** — 테스트 2138개 통과(2026-11-07, Phase 7 — 보안 부정 테스트·실패 주입 원자성·N+1 SQL 수·JSON 타입 엄격 검사·잠금 결정적 검증 포함. 성능 테스트는 기본 빌드에서 빠진다) |
| 성능 기록(NFR-122·123 — CI 게이트 아님) | `cd apps/api && ./gradlew perfTest` | **검증됨** — 19개 통과(2026-11-07, 대표 규모 시드 Task 2만 — 대시보드 p95 ≤ 13 ms, 활성 2,000 Task 보드 p95 33 ms·타임라인 53 ms) |
| 테스트만 | `./gradlew test` | **검증됨** |
| 실행(compose DB 사용) | `./gradlew bootRun` — 먼저 `docker compose up -d --wait` | **검증됨** — 기동 시 Flyway 가 V1~V10 적용, http://localhost:8090/actuator/health → `UP`(db 포함) · ⚠ main 에는 V11(WBS — 되돌릴 수 없음)이 있다: 첫 `bootRun` 은 개발 DB `taskflow` 에 V11 을 적용하고 되돌릴 수 없다 — WBS-14 게이트 전에는 하지 않고(D-128 배포 창, 구현 계획 §5I.1), 그 뒤에도 먼저 DB 를 덤프한다. 둘러보기는 `./gradlew bootTestRun`(Testcontainers) |
| 실행(compose 없이, Testcontainers 로 DB 자동 기동) | `./gradlew bootTestRun` | 검증됨(P1-T01 작업자 실행) |

- 전역 `gradle` 이 아니라 래퍼 `./gradlew` 만 쓴다. Java 21 은 Gradle toolchain 이 내려받는다(`JAVA_HOME` 은 17 이어도 된다).
- 통합 테스트는 Testcontainers 로 별도 MariaDB 컨테이너를 띄우므로 Docker 가 실행 중이어야 한다.
- `bootRun` 은 `application.yml` 의 개발 기본값(D-036)으로 compose DB 에 붙는다. 다른 값을 쓰려면 같은 이름의 환경 변수를 셸에서 지정한다(Spring 은 `.env` 를 스스로 읽지 않는다).

### 4. 프런트엔드 (`apps/web`)

| 목적 | 명령 | 상태 |
|---|---|---|
| 의존성 설치 | `cd apps/web && npm ci` | **검증됨** |
| 개발 서버 | `npm run dev` (http://localhost:5173, `/api` → 8090 프록시) | **검증됨** — 프록시 경유 `/api/v1/**` 무인증 요청이 백엔드의 401 problem+json 으로 돌아옴 |
| 린트 · 타입 · 테스트 · 빌드 | `npm run lint` · `npm run typecheck` · `npm run test` · `npm run build` | **검증됨** — 테스트 857개 통과(2026-11-07, Phase 7) |
| E2E (실제 스택) | 저장소 루트에서 `docker compose up -d --wait` 후 `npm run e2e` — 전용 포트(API 8091 · Vite 5174)에 API jar(JDK 21 자동 탐색, E2E 용 레이트 리밋 상향)와 Vite 를 띄우고 끝나면 내린다. 반복 실행은 다른 터미널에 `npm run e2e:api` 를 띄워 두면 재사용 | **검증됨** — 30개 통과(2026-11-07, 연속 2회: ko 23 + 영어 7 — 스모크·E2E-01~12·알림 흐름·격리 가드), 접근성 axe serious/critical 0. 빌드 산출물로는 `npm run e2e:preview`(빌드 → API 8091 → `vite preview` → 전체 E2E — 검증됨, 30개). 처음 한 번 `npx playwright install chromium` 필요. 데이터는 매 기동 새로 만드는 전용 DB `taskflow_e2e` 에만 쓴다 — 개발 DB 는 건드리지 않는다(D-058). 8091 이 이미 쓰이면 DB 를 지우지 않고 거부한다 |

API 타입은 `contracts/openapi.yaml` 에서 생성한다(`gen:api` 가 위 명령 전에 자동 실행 — D-028). 생성물(`src/api/generated/`)은 커밋하지 않는다.

### 5. compose 풀스택 — 컨테이너 이미지로 web(nginx) · api(prod 프로필) · 전용 DB — 검증됨

로컬 빌드 없이 P8-T14 이미지로 운영과 같은 조건(DB 연결 TLS verify-full, 신뢰 프록시, 운영 레이트 리밋, `Secure` 쿠키)을 띄운다. 개발 DB 와 서버·볼륨째
분리된 전용 DB(`taskflow_fullstack`)를 쓴다. 저장소 루트(main 체크아웃)에서:

```bash
docker compose --profile fullstack up -d --wait --build      # → http://localhost:8088 (검증됨)
docker compose --profile fullstack rm --stop --force -v web api fullstack-db fullstack-db-tls   # 풀스택만 내린다 (검증됨)
```

- 검증: 신규 설치(V1~V9 — 그때. V10 은 위키 카드 W3 부터 Testcontainers 마이그레이션 테스트·E2E 의 `taskflow_e2e` 재생성으로 매번 적용)·풀스택 E2E 30/30(P8-T15, Queen main `832bd2a`, 2026-11-09 — D-101), 복구 리허설(P8-T17 — 1차 2026-11-09, 고친 명령으로 2차 2026-11-10: 백업 파일 0600·세션 데이터 제외, 복원 후 행 수·다이제스트·첨부 해시 같음).
- ⚠ 풀스택을 내릴 때 `docker compose down` 을 쓰지 않는다 — 개발 `mariadb`·`mailpit` 컨테이너까지 지운다. ⚠ git worktree 에서는 서비스 이름을 적는다(`… up -d --wait --build fullstack-db api web`) —
  그냥 `up` 하면 개발 mariadb 컨테이너가 다시 만들어진다([`docs/development/testing-strategy.md`](docs/development/testing-strategy.md) §3.4.1).
- 설치·운영·백업/복구: [`docs/operations/installation.md`](docs/operations/installation.md) · [`operations.md`](docs/operations/operations.md) · [`backup-recovery.md`](docs/operations/backup-recovery.md).
  운영 서버(Linux)·HTTPS 앞단·실제 SMTP·운영 CA 교체는 아직 미검증이다(각 문서의 미검증 표).

## 포트 (D-003)

| 서비스 | 포트 | 비고 |
|---|---|---|
| API (Spring Boot) | 8090 | `SERVER_PORT`. 8080 은 이 머신의 다른 프로젝트가 사용 중 |
| Web 개발 서버 (Vite) | 5173 | `/api` 를 8090 으로 프록시 |
| MariaDB | 3306 | `127.0.0.1` 에만 연다. `TASKFLOW_DB_PORT` 로 변경 |
| Mailpit SMTP / 웹 UI | 1025 / 8025 | `127.0.0.1` 에만 연다. SMTP 는 `TASKFLOW_MAIL_PORT` 로 변경 |
| E2E 전용 API / Vite | 8091 / 5174 | `npm run e2e` 가 띄우고 내린다. DB `taskflow_e2e`(D-058) |
| Web (compose 풀스택, nginx) | 8088 | `127.0.0.1` 에만 연다. 프로필 `fullstack`(P8-T15) — api 포트는 호스트에 게시하지 않는다 |

## 디렉터리 구조

```text
TaskFlow/
├── apps/
│   ├── api/                 # 백엔드 (Spring Boot, Gradle 래퍼)
│   └── web/                 # 프런트엔드 (React + Vite)
├── contracts/
│   └── openapi.yaml         # API 계약 (정본)
├── database/seed/           # 시드 데이터
├── deploy/
│   ├── docker/mariadb/conf.d/   # compose MariaDB 설정 (문자셋·콜레이션·시간대)
│   ├── docker/web/              # web 이미지의 nginx 설정
│   ├── docker/fullstack/        # 풀스택 프로필 — DB TLS 준비 스크립트·E2E 실행 설정
│   └── env/taskflow.env.example # 환경 변수 예시 (D-036)
├── docs/
│   ├── requirements/        # 요구사항·스토리·수용 기준
│   ├── architecture/        # 아키텍처 개요·ADR (decisions/)
│   ├── database/            # ERD·스키마 명세
│   ├── api/                 # API 문서
│   ├── development/         # 결정 로그·구현 계획·현재 상태·테스트 전략
│   └── operations/          # 설치·운영·백업/복구
├── .github/workflows/ci.yml # CI (web · api · contract) — GitHub 에서 아직 미실행
├── docker-compose.yml       # 개발용 MariaDB · Mailpit + 프로필 fullstack (web · api · 전용 DB)
├── (.env.example)           # 선택 — 템플릿 정본은 deploy/env/taskflow.env.example (D-056, 빠른 시작 2.)
└── CLAUDE.md                # 개발 지침
```

## CI

`.github/workflows/ci.yml` — push(main)·PR 마다 잡 5개가 돈다(넷은 병렬, `image` 는 `web`·`api` 다음).
`web`(lint → typecheck → test → build + `npm audit`), `api`(`./gradlew build`, Testcontainers + OSV-Scanner Java 의존성 점검),
`contract`(Redocly CLI 로 `contracts/openapi.yaml` 린트), `e2e`(compose 의 MariaDB·Mailpit + API jar(:8091, DB `taskflow_e2e`) + Vite(:5174) 로 실제 스택
Playwright — testing-strategy §3.4, D-058), `image`(installation §5 의 두 `docker build` — 레지스트리 이름 없는 태그, 로그인·push 없음 — P8-T16 2단계).
공개 저장소 `xgeekover/TaskFlow` 에서 돈다 — 첫 녹색 실행 2026-11-22(잡 5개, e2e 133 — `v1.0.0`, D-120). 워크플로 문법은 actionlint 로 검사했다.

## 문서

Phase 0 문서는 작성 중이며 일부 링크는 아직 비어 있을 수 있다.

- [`CLAUDE.md`](CLAUDE.md) — 개발 지침(스택·아키텍처·코딩·보안 규칙)
- [`docs/development/decision-log.md`](docs/development/decision-log.md) — 교차 결정의 정본 (먼저 읽는다)
- [`docs/development/implementation-plan.md`](docs/development/implementation-plan.md) — 단계·작업·파일 소유권
- [`docs/development/current-status.md`](docs/development/current-status.md) — 현재 진행 상태·재개 방법
- [`docs/development/repository-assessment.md`](docs/development/repository-assessment.md) — 실행 환경 실측
- [`docs/development/testing-strategy.md`](docs/development/testing-strategy.md) — 테스트 전략
- [`docs/operations/installation.md`](docs/operations/installation.md) — 설치(compose 풀스택 첫 기동·신규 설치 확인·prod 필수 환경 변수)
- [`docs/operations/operations.md`](docs/operations/operations.md) — 운영(로그·DB TLS·레이트 리밋·신뢰 프록시·첨부·세션·업그레이드·알려진 한계)
- [`docs/operations/backup-recovery.md`](docs/operations/backup-recovery.md) — 백업·복구(덤프·첨부·복원·비교 — 복구 리허설 기록)
- [`docs/requirements/`](docs/requirements/) — 요구사항
- [`docs/architecture/`](docs/architecture/) — 아키텍처·ADR
- [`docs/database/`](docs/database/) — ERD·스키마
- [`contracts/openapi.yaml`](contracts/openapi.yaml) — API 계약 (정본)

## 라이선스

MIT — [`LICENSE`](LICENSE) (D-120).
