# TaskFlow 설치 안내 (P8-T17)

컨테이너 이미지(api · web)와 MariaDB 로 TaskFlow 를 처음 띄우는 방법이다. 운영 절차는 [`operations.md`](operations.md),
백업·복구는 [`backup-recovery.md`](backup-recovery.md). 개발 환경(로컬 빌드·`bootRun`·Vite)은 [`README.md` 의 "개발 환경 설정"](../../README.md#개발-환경-설정)(영어: [Development setup](../../README.md#development-setup)).

> **표기 규칙** — 명령 블록 바로 아래에 실행 기록(종료 코드·짧은 결과)을 둔다. 기록이 없는 명령은 **미검증** 이라고 쓰고 이유를 적는다.
> 이 문서의 기록은 모두 2026-11-09 개발 머신(macOS 27.2 arm64, Docker Desktop 29.5.2 / Compose v5.1.3)에서 compose 풀스택 프로필로 잰
> 것이다. **운영 서버(Linux)·HTTPS 앞단·실제 SMTP·운영 CA 에서는 실행하지 않았다** — 해당 항목마다 미검증으로 적었다.
> 실행한 사람: P8-T17 작업자(팩토리 task `T-20261109-203817-a9ce`, worktree `jf/T-20261109-203817-a9ce`, base `b874d10`).

## 1. 구성

| 구성 요소 | 이미지 / 정의 | 비고 |
|---|---|---|
| web | `taskflow-web:<태그>` — `apps/web/Dockerfile`(Node 24 빌드 → 비루트 nginx 1.30, uid 101) | 사용자가 닿는 유일한 포트. SPA 를 주고 `/api/` 를 `api:8090` 으로 넘긴다(`deploy/docker/web/nginx.conf`). 앞단 한도 — 본문(인증 64k · 업로드 21m · 그 밖의 `/api/` 2m), 머리 10 s · 본문 읽기 간격 15 s, IP 당 처리 중 요청 256(→ 429) — 와 nginx 자체 오류의 problem+json 도 같은 파일에서 바꾼다(이미지 다시 빌드 — operations §7·§11) |
| api | `taskflow-api:<태그>` — `apps/api/Dockerfile`(JDK 21 + `./gradlew bootJar` → JRE 21, uid 10001) | 기본 `SPRING_PROFILES_ACTIVE=prod`. 호스트에 포트를 게시하지 않는다(D-099) |
| DB | `mariadb:12.3`(= 12.3.3) | 서버 설정 정본 `deploy/docker/mariadb/conf.d/taskflow.cnf`(utf8mb4 · `utf8mb4_uca1400_ai_ci` · `+00:00` · READ COMMITTED — D-035·D-007·D-042) |
| 첨부 저장소 | 볼륨(컨테이너 경로 `/var/lib/taskflow/attachments`) | `TASKFLOW_STORAGE_DIR`. 백업 대상(backup-recovery §1) |
| 메일 | SMTP 서버 | 로컬 검증은 compose 의 Mailpit. 운영 SMTP 는 미검증 |

이 저장소에 있는 배포 정의는 **로컬 검증용 compose 풀스택 프로필**(`docker-compose.yml` 의 `profiles: [fullstack]`, P8-T15·D-101)뿐이다.
운영 배포 정의(운영 호스트의 compose 파일·오케스트레이터 매니페스트)는 아직 없다 — 아래 3절의 풀스택 절차를 기준으로 운영 값을 바꿔 쓴다.

## 2. 요구 도구

2026-11-09 이 머신에서 다시 확인한 값(`java -version` · `node -v` · `npm -v` · `git --version` · `docker version` · `docker compose version` — 모두 exit 0).

| 도구 | 요구 | 실측 | 언제 필요한가 |
|---|---|---|---|
| Docker Engine + Compose v2 | Engine 25 이상(헬스 체크 `start_interval`) | Docker Desktop 29.5.2(linux/arm64) · Compose v5.1.3 | 이미지 빌드·풀스택 실행 — 운영에 필요한 것은 이것뿐 |
| JDK | 17 이상(Gradle 실행용 — Java 21 은 toolchain 이 내려받는다) | OpenJDK 17.0.19 | 개발·테스트만. 이미지 빌드는 컨테이너 안 JDK 21 을 쓴다 |
| Node.js / npm | `apps/web/package.json` `engines` 그대로 `"node": "^22.22.0 \|\| ^24.0.0 \|\| >=26.0.0"` — 22.22 이상의 22.x, 24.x, 26 이상(23·25 는 범위 밖) | 24.16.0 / 11.17.0 | 개발·테스트만. 이미지 빌드는 컨테이너 안 Node 24 를 쓴다 |
| Git | — | 2.54.0 | 소스 받기 |

- 이미지 기반은 태그 + 다이제스트로 고정돼 있다(`eclipse-temurin:21.0.13_9-*-resolute`, `node:24.22.2-trixie-slim`, `nginx:1.30.6-alpine3.24-slim` — 각 Dockerfile 머리 주석). 둘 다 OCI index(amd64·arm64)지만 **amd64 이미지는 빌드·실행해 보지 않았다(미검증)**.

## 3. 처음 기동 — compose 풀스택 프로필

운영자가 쓰는 형태는 **저장소의 main 체크아웃 루트에서** 아래 명령이다(Queen 이 main `832bd2a` 에서 글자 그대로 실행 — D-101, testing-strategy §3.4.1).

```bash
docker compose --profile fullstack up -d --wait --build   # 빌드 → TLS 준비 → 전용 DB(빈 볼륨이면 신규 설치) → api → web
```

- 기록(D-101, 2026-11-09 Queen): exit 0 · 13 s, 개발 `mariadb`·`mailpit` 재생성 없음.
- ⚠ **git worktree 에서는 이 형태를 쓰지 않는다**. 개발 `mariadb` 의 바인드 경로(`./deploy/docker/mariadb/conf.d`)가 worktree 경로로 풀려 설정
  해시가 달라지고, 서비스 이름 없이 `up` 하면 **개발 mariadb 컨테이너가 다시 만들어진다**(testing-strategy §3.4.1). worktree 에서는 프로필
  서비스 이름을 적는다 — 이 카드의 기록은 모두 이 형태다:

```bash
docker compose -f <worktree>/docker-compose.yml --project-directory <main 체크아웃> config --hash '*'   # 기본 서비스 해시 = 실행 중 컨테이너 라벨인지 먼저
docker compose config --hash mariadb                                                                   # (worktree 에서) 해시가 다르게 나오는 것 = 함정의 증거
docker compose --profile fullstack up -d --wait --build fullstack-db api web                           # fullstack-db-tls 는 의존으로 함께 실행된다
```

- 기록(2026-11-09 20:42~20:43 KST): ① main 기준 렌더링 exit 0 — `mariadb b068eb4e…`·`mailpit cfc8fa7f…` = 실행 중 컨테이너의 `com.docker.compose.config-hash` 라벨과 같다.
  ② worktree 렌더링 `mariadb abe88fc9…`(다르다 — 그래서 서비스 이름을 적는다). ③ `up` **exit 0 · 13 s**(빌드 캐시) — `fullstack-db-tls` Exited(0)
  → `fullstack-db` Healthy → `api` Healthy → `web` Healthy. 개발 `taskflow-mariadb-1`(`069f396b…`)·`taskflow-mailpit-1`(`2b7ed433…`)의 id·`StartedAt`(2026-10-31) 그대로.
- `--build` 는 `taskflow-api:${TASKFLOW_IMAGE_TAG:-local}`·`taskflow-web:…` 를 다시 만든다(이 실행에서 `:local` 이 새 이미지 id 로 바뀜 — api `9e25c50a3fe0`·web `a203ef7c91c2`).
  다른 태그로 만들려면 `TASKFLOW_IMAGE_TAG=<태그> docker compose …`(P8-T15 는 `p8-t15` 로 검증 — testing-strategy §3.4.1).

### 3.1 기동 확인

```bash
docker compose --profile fullstack ps --format '{{.Service}} {{.Status}}'
curl -s -o /dev/null -w '%{http_code} %{content_type}\n' http://localhost:8088/                  # SPA
curl -s -o /dev/null -w '%{http_code} %{content_type}\n' http://localhost:8088/api/v1/auth/csrf  # API 경유
curl -s -o /dev/null -w '%{http_code}\n' http://localhost:8088/api/v1/auth/me                    # 401 problem+json
curl -s -o /dev/null -w '%{http_code}\n' http://localhost:8088/actuator/health                   # 404 — nginx 가 막는다
curl -s -o /dev/null -w '%{http_code}\n' http://localhost:8088/healthz                           # 200 — nginx 자신
```

- 기록(2026-11-09 20:43, 모두 exit 0): `api`·`fullstack-db`·`web` `(healthy)`. `/` 200 `text/html`, `/projects` 200 `text/html`(SPA 경로),
  `/api/v1/auth/csrf` 200 `application/json` + `Set-Cookie: XSRF-TOKEN=…; Path=/; Secure; SameSite=Lax`, `/api/v1/auth/me` 401
  `application/problem+json`, `/actuator/health` 404, `/healthz` 200 `text/plain`. 호스트에서 `curl http://127.0.0.1:8090/…` → exit 7(연결 거부 — api 포트 게시 없음).
- api 의 `/actuator/health`(DB 포함 — D-033)는 컨테이너 헬스 체크만 쓴다(이미지 `HEALTHCHECK` 가 컨테이너 안 `127.0.0.1:8090` 으로 묻는다). 바깥 감시는 `/healthz`(nginx) 와 `docker compose ps` 의 상태로 한다.

### 3.2 신규 DB 설치와 마이그레이션 확인

빈 DB 볼륨으로 처음 뜨면 MariaDB 이미지가 데이터베이스·계정을 만들고, api 가 기동할 때 Flyway 가 V1~V11 을 적용한다(NFR-184 — V10 은 위키 표(카드 W3), V11 은 다단계 업무·WBS(D-128 — 기존 DB 에서는 되돌릴 수 없다, 먼저 덤프 — operations.md §10)). 별도 설치 명령은 없다. 아래 기록(2026-11-09)은 V9 까지 있던 때의 것이다.

```bash
docker compose logs --no-log-prefix api | grep -E 'Successfully applied|Started '
docker compose exec -T fullstack-db sh -c 'mariadb -u"$MARIADB_USER" -p"$MARIADB_PASSWORD" "$MARIADB_DATABASE" -N -e "
  SELECT version, success FROM flyway_schema_history ORDER BY installed_rank;
  SELECT @@version, @@character_set_server, @@collation_server, @@global.time_zone, @@require_secure_transport, @@transaction_isolation;"'
```

- 기록(2026-11-09 20:43, exit 0): 로그 `Successfully applied 9 migrations to schema \`taskflow_fullstack\`, now at version v9 (execution time 00:00.160s)` ·
  `Started TaskflowApplication in 2.459 seconds`. `flyway_schema_history` 9행(1~9) 모두 `success=1`, 기본 테이블 35개.
  서버 `12.3.3-MariaDB-ubu2404` · `utf8mb4` · `utf8mb4_uca1400_ai_ci` · `+00:00` · `require_secure_transport=1` · `READ-COMMITTED`.
- 비밀번호는 명령에 쓰지 않는다 — 컨테이너 안 환경 변수(`$MARIADB_USER`·`$MARIADB_PASSWORD`, 작은따옴표로 컨테이너 셸이 펼친다)를 쓴다.
  풀스택 프로필의 DB 계정 값은 `docker-compose.yml` 의 `fullstack-db` 서비스에 고정된 **로컬 검증 전용 공개 값**이다(운영 값이 아니다).
- 기존 볼륨으로 다시 뜨면 `Schema … is up to date. No migration necessary.`(backup-recovery §3.2 ⑧ 의 복구 연습에서 기록).

## 4. 환경 변수

변수 목록·설명·운영 주의의 정본은 [`deploy/env/taskflow.env.example`](../../deploy/env/taskflow.env.example)(D-036)이다. 여기서는 운영(prod 프로필)에 필요한 것만 정리한다.

**prod 필수 13개** — `ProductionSettingsInitializer.REQUIRED_IN_PRODUCTION`. 하나라도 없거나 비면 api 가 이름을 모두 알려 주고 기동을 거부한다
(prod 에는 기본값이 없다 — 개발 비밀번호로 뜨는 일이 없다):

| 변수 | 운영 값 | 풀스택 프로필의 값(로컬 검증) |
|---|---|---|
| `TASKFLOW_DB_HOST` · `TASKFLOW_DB_PORT` · `TASKFLOW_DB_NAME` | 운영 DB 호스트(인증서의 이름과 같아야 한다)·포트·DB 이름 | `fullstack-db` · `3306` · `taskflow_fullstack` |
| `TASKFLOW_DB_USERNAME` · `TASKFLOW_DB_PASSWORD` | 앱 전용 계정, 긴 무작위 비밀번호를 비밀 저장소로 주입 | compose 에 고정된 로컬 공개 값 |
| `TASKFLOW_DB_SSL_MODE` · `TASKFLOW_DB_SSL_CA` | `verify-full` · api 에 읽기 전용으로 마운트한 CA 인증서 PEM 경로(D-096) | `verify-full` · `/run/taskflow-db-ca/ca.pem`(볼륨 `taskflow-fullstack-db-ca`) |
| `TASKFLOW_MAIL_HOST` · `TASKFLOW_MAIL_PORT` · `TASKFLOW_MAIL_FROM` | 실제 SMTP(예: 587)·SPF/DKIM 이 설정된 도메인 주소 | `mailpit` · `1025` · `no-reply@taskflow.local` |
| `TASKFLOW_APP_BASE_URL` | 사용자가 접속하는 `https://…` 주소(재설정 메일 링크) | `http://localhost:8088` |
| `TASKFLOW_STORAGE_DIR` | 영속·백업되는 첨부 볼륨 경로 | `/var/lib/taskflow/attachments` |
| `TASKFLOW_TRUSTED_PROXIES` | 바로 앞 nginx 의 주소 `/32` 를 권한다 — operations §6. env 예시 파일의 값 `172.30.0.0/24` 는 **더 넓은 쪽**(서브넷 전체 — 게이트웨이 `.1` 도 신뢰)이다 | `172.30.0.10/32` |

- 그 밖의 선택 변수(`TASKFLOW_SESSION_TIMEOUT` 기본 60m, `TASKFLOW_ATTACHMENT_MAX_FILE_SIZE` 기본 20MB, 레이트 리밋 `TASKFLOW_RATELIMIT_<키>_LIMIT`,
  `TASKFLOW_NOTIFICATION_DUEREMINDER_ENABLED`, 고아 첨부 파일 정리 `TASKFLOW_ATTACHMENT_ORPHANCLEANUP_ENABLED`(기본 꺼짐)·`…_DRYRUN`(기본 true) — operations §7.1)는 operations.md 의 해당 절.
- **시스템 관리자** `TASKFLOW_SYSTEM_ADMIN_EMAILS`(선택 — D-147): 쉼표로 구분한 이메일 목록. 목록에 이메일이 있는 **가입된 계정**이 시스템 관리자다(앞뒤 공백·대소문자 무관, 빈 항목 무시).
  비었거나 없으면 관리자가 없다(기본값). 형식이 틀린 항목이 있으면 api 가 그 항목의 **위치**만 알려 주고 기동을 거부한다. 풀스택 프로필은 `.env` 의 값을 api 에 넘긴다(`docker-compose.yml` 의
  `${TASKFLOW_SYSTEM_ADMIN_EMAILS:-}` — 기본 빈 값). 이메일 인증이 없으므로 **먼저 그 주소로 가입하고, 그다음 목록에 넣고, 다시 시작한다** — 절차와 기동 로그의 확인 줄은 operations §9.1.
- prod 는 쿠키가 항상 `Secure` 다(`TASKFLOW_COOKIE_SECURE` 무시 — D-012·D-038). 그래서 운영은 HTTPS 앞단이 필요하다 — **이 저장소에 HTTPS 앞단 정의가 없고 검증하지 않았다(미검증, P8-T20/T21 후보)**.
  로컬 풀스택이 `http://localhost:8088` 로 성립하는 것은 브라우저·Playwright 가 `localhost` 를 안전한 오리진으로 보기 때문이다(testing-strategy §3.4.1).
- `TASKFLOW_DB_SSL_MODE` 는 `verify-full`·`verify-ca`(와 드라이버 별칭)만 받는다 — 약한 값(`trust`·`REQUIRED`·`allow`·`disable` 등)이면 기동 거부(**D-097 = A**, P8-FIX-B2 ⑤ — D-112). 운영은 `verify-full`. `SPRING_DATASOURCE_URL` 로 URL 을 통째로 바꾸지 않는다(검사 밖 — D-112). `TASKFLOW_DB_HOST` 는 호스트 이름·IPv4(ASCII 글자·숫자·`-`·`.`, `_` 안 됨)나 `[IPv6]`, `TASKFLOW_DB_PORT` 는 숫자, DB 이름·CA 경로에는 `& ? # ;` 를 쓰지 않는다 — 아니면 기동 거부(P8-FIX-B11 — D-113).
- `.env` 는 compose 의 `${VAR}` 만 채운다(api 는 `.env` 를 읽지 않는다). 풀스택 프로필은 DB·api 값을 compose 에 고정해 `.env` 의 개발 값과 섞이지 않는다.
- `cp deploy/env/taskflow.env.example .env` — **미검증**(이 카드는 `.env` 를 만들거나 읽지 않는다 — 비밀 파일 규칙).

## 5. 이미지만 따로 만들기

```bash
docker build -f apps/api/Dockerfile -t taskflow-api:<태그> .   # 컨텍스트 = 저장소 루트
docker build -f apps/web/Dockerfile -t taskflow-web:<태그> .
```

- 이 카드에서는 이 두 줄을 직접 실행하지 않았다 — 같은 Dockerfile 을 compose `--build` 로 빌드했다(3절 기록). `docker build` 형태의 실행
  기록은 P8-T14(D-095 — 태그 `p8-t14`·`main-dc49e8d`)에 있다. 레지스트리 push·이미지 서명·취약점 스캔은 **미검증**(원격 레지스트리 없음).

## 6. 내리기 · 지우기

**내리기** — 컨테이너·네트워크만 지운다. 볼륨(DB·첨부)은 남아 다음 `up` 이 같은 데이터로 뜬다.

```bash
docker compose --profile fullstack rm --stop --force -v web api fullstack-db fullstack-db-tls   # 풀스택 컨테이너만(-v: 익명 볼륨도)
docker network rm taskflow_fullstack-edge taskflow_fullstack-db
```

- 기록(2026-11-09 21:05:56, worktree): 두 줄 모두 exit 0(아래 볼륨 삭제와 이어서 실행 — 기록은 그 뒤에 함께).
- ⚠ 풀스택을 내릴 때 **`docker compose down` 을 쓰지 않는다** — 프로필과 상관없이 개발 `mariadb`·`mailpit` 컨테이너까지 지운다.

**⚠ 데이터 삭제 — 볼륨 지우기.** 아래 줄은 풀스택의 DB·첨부·TLS 볼륨을 **지운다**(되돌릴 수 없다). 다음 기동을 신규 설치로 만들 때만 쓰고,
지우기 전에 [`backup-recovery.md`](backup-recovery.md) §2 의 백업을 받는다. 위의 "내리기" 를 먼저 해야 지워진다(쓰는 컨테이너가 있으면 거부).

```bash
docker volume rm taskflow-fullstack-mariadb-data taskflow-fullstack-attachments taskflow-fullstack-db-tls taskflow-fullstack-db-ca
```

- 기록(2026-11-09 21:05:56, worktree): exit 0. 내리기 두 줄 + 이 줄 뒤에 볼륨 목록·dangling 볼륨 목록·네트워크 목록이 시작 전 기준선과 같다(`diff` exit 0),
  개발 컨테이너 id·`StartedAt` 같음, 8088 비어 있음. (cycle 2 리허설의 정리 기록은 backup-recovery §6.)
