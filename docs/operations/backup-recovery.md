# TaskFlow 백업·복구 (P8-T17)

무엇을 백업하고, 어떻게 덤프·복원하고, 복원이 맞는지 어떻게 확인하는지. 설치는 [`installation.md`](installation.md), 운영은 [`operations.md`](operations.md).

> **표기 규칙** — 명령 블록 아래에 실행 기록(종료 코드·짧은 결과)을 둔다. 기록이 없으면 **미검증** 과 이유를 적는다.
> 아래 기록은 2026-11-09 20:42~21:06 KST, 이 머신(macOS 27.2 arm64, Docker Desktop 29.5.2 / Compose v5.1.3)의 **compose 풀스택 프로필**
> (DB `taskflow_fullstack`)에서 실제로 실행한 **복구 리허설**이다(P8-T17 작업자, worktree `jf/T-20261109-203817-a9ce`, base `b874d10`).
> 개발 DB(`taskflow`, 볼륨 `taskflow-mariadb-data`)에는 접속하지 않았다 — §6 의 "개발 DB 무변경 증거".
> worktree 에서 실행했으므로 `up` 은 서비스 이름을 적은 형태다(installation §3 — main 체크아웃의 운영자 형태는 이름 없이 `--profile fullstack up`).
> 명령의 `$PWD` 는 저장소 루트, `backup/` 은 백업 파일을 두는 디렉터리다. 리허설은 둘 자리에 절대 경로(정본 `conf.d` = main 체크아웃의 같은 파일,
> 백업 디렉터리 = 팩토리 증거 디렉터리 `runtime/reports/T-20261109-203817-a9ce/evidence/backup/`)를 넣어 실행했다 — 그 밖의 글자는 같다.

## 1. 백업 대상

| 대상 | 어디에 | 백업하나 | 이유 |
|---|---|---|---|
| DB 스키마 + 데이터 | MariaDB 데이터베이스(풀스택: `taskflow_fullstack`, 볼륨 `taskflow-fullstack-mariadb-data`) | **예** — 논리 덤프(§2) | 모든 업무 데이터. 기본 테이블 35개(전부 InnoDB) — `flyway_schema_history` 포함(복원한 DB 에 api 가 "No migration necessary" 로 뜨는 근거) |
| `SPRING_SESSION`·`SPRING_SESSION_ATTRIBUTES` | 같은 DB | 덤프에는 **포함**, 복원 뒤 **비운다**(§3.2 ③) | 덤프를 테이블 제외 없이 한 번에 받는 편이 단순하고 일관된다. 그러나 복원된 세션은 백업 시점의 것이다 — 백업 뒤에 로그아웃·비밀번호 변경으로 끊긴 세션이 되살아날 수 있다. 비우면 모두 한 번 다시 로그인할 뿐이다 |
| 첨부 파일 | `TASKFLOW_STORAGE_DIR`(풀스택: 볼륨 `taskflow-fullstack-attachments` → `/var/lib/taskflow/attachments`) | **예** — tar(§2.2) | DB 의 `attachments` 행이 가리키는 파일. 경로 `<앞 2글자>/<다음 2글자>/<첨부 ID>`, 디렉터리 0700·파일 0600, 소유 10001:10001(api 사용자). `.staging/` 은 업로드 중 임시 파일 자리(리허설 때 비어 있음) |
| DB TLS 인증서·키 | 볼륨 `taskflow-fullstack-db-tls`·`taskflow-fullstack-db-ca` | 아니오 | 풀스택은 일회용 CA 로 다시 만든다(operations §4). 운영 CA·키는 운영 PKI 가 관리한다(미검증) |
| 이미지 | `taskflow-api`·`taskflow-web` | 아니오 | git 태그·커밋에서 다시 빌드(기반 이미지 다이제스트 고정). 레지스트리 보관은 미검증 |
| 설정·비밀 | 환경 변수·비밀 저장소 | 이 문서 범위 밖 | `.env`·비밀은 저장소·백업 파일에 넣지 않는다. 운영 비밀 저장소의 백업은 **미검증** |
| 로그 | 컨테이너 stdout(json-file) | 아니오 | 수집·보존은 실행 환경 몫, 보존 기간은 **결정 대기**(operations §3) |

**순서**: DB 덤프 → 첨부 tar(리허설 순서). DB 가 가리키는 파일은 덤프 시점보다 늦게 받은 tar 에 반드시 있다. 그 사이에 올라온 파일은 tar 에만 있는
"참조 없는 파일"이 되어 다운로드 경로가 없을 뿐 해가 없다. 반대 순서면 DB 가 tar 에 없는 파일을 가리킬 수 있다. 두 단계는 원자적이지 않다 —
엄격한 일관성이 필요하면 api 를 멈춘 뒤 받는다(**미검증** — 리허설은 api 가 돌고 쓰기가 없는 상태에서 받았다). 그 사이 **삭제된** 첨부는 tar 에서 빠질 수 있다(미검증 경계).

## 2. 백업

### 2.1 DB 덤프 — `mariadb-dump`(mariadb:12.3 이미지의 12.3.3)

```bash
docker compose exec -T fullstack-db sh -c 'exec mariadb-dump -u"$MARIADB_USER" -p"$MARIADB_PASSWORD" \
  --single-transaction --routines --triggers --events --hex-blob --default-character-set=utf8mb4 "$MARIADB_DATABASE"' > taskflow-db.sql
```

- 기록(20:46): **exit 0 · 1 s**, 87,364 B, stderr 없음. `CREATE TABLE` 35 · `INSERT INTO` 22(비어 있지 않은 테이블마다 하나) · `ENGINE=InnoDB` 35.
- 옵션 — 추측이 아니라 결과로 확인한 것:
  - `--single-transaction`: InnoDB 일관 스냅숏으로 읽는다(덤프 중 테이블 잠금 없음 — 35 테이블 모두 InnoDB). 덤프 파일 안의 `LOCK TABLES … WRITE`(70줄)는 **복원할 때** 쓰이는 것이라 복원 계정에 `LOCK TABLES` 권한이 필요하다(앱 계정의 DB 전체 권한으로 충분했다).
  - `--routines --triggers --events`: 지금은 0·0·0 이다(마이그레이션에 없음 — 스키마 지문 §5). 나중에 생겨도 조용히 빠지지 않게 넣어 둔다. 앱 계정으로 경고 없이 실행됐다.
  - `--hex-blob`: `binary(32)`(토큰 해시) 2열·`blob`(세션 속성) 1열을 16진 리터럴로 쓴다 — 바이트가 문자셋 변환을 타지 않는다.
  - `--default-character-set=utf8mb4`: 덤프가 `SET NAMES utf8mb4` 로 시작한다. 4바이트 문자(🧪 = `F09FA7AA`)가 복원 뒤 그대로였다.
  - 시간대: `mariadb-dump` 기본(`--tz-utc`)이 `SET TIME_ZONE='+00:00'` 을 쓴다 — `TIMESTAMP` 에만 영향이 있고 스키마는 `DATETIME(6)`(UTC 값 그대로 — D-007)이라 값이 바뀌지 않는다. 확인: 복원 대상의 `tasks.created_at` = `2026-11-09 11:45:16.545277`(= 20:45:16 KST, 마이크로초 유지), 행 다이제스트 일치(§5).
  - 데이터베이스 이름을 `--databases` 로 주지 않아 덤프에 `CREATE DATABASE`·`USE` 가 없다(0줄) → **다른 이름의 DB 에 복원할 수 있다**(§3.1 은 `taskflow_restore` 로 복원).
  - 앱 계정으로 받는다(root 불필요). 비밀번호는 컨테이너 환경 변수로만 — 명령·셸 기록에 남지 않는다.
- ⚠ 덤프 첫 줄은 `/*M!999999\- enable the sandbox mode */` 다(MariaDB 11.x 이후 덤프 머리). **복원은 같은 계열의 `mariadb` 클라이언트(mariadb:12.3 이미지)로 한다** — 오래된 클라이언트·MySQL 클라이언트가 이 줄을 받는지는 확인하지 않았다(미검증).
- 덤프 파일에는 비밀번호 해시·세션 데이터가 들어 있다 — 백업 파일은 비밀로 다룬다(접근 제한·암호화). 암호화·오프호스트 보관은 **미검증**(§7).

### 2.2 첨부 파일 — tar

```bash
docker run --rm --network none --entrypoint tar \
  -v taskflow-fullstack-attachments:/data:ro -v "$PWD/backup":/backup \
  taskflow-api:local -C /data -cf /backup/attachments.tar .
```

- 기록(20:46): **exit 0 · 1 s 미만**, 10,240 B. 목록(`tar -tvf`): 파일 3개(97·1,350·178 B) + 디렉터리(`./` 0750, 나머지 0700), 모두 `taskflow:taskflow`.
- api 이미지를 쓰는 이유: 첨부 파일의 소유자(10001)로 그대로 돌아(이미지 `USER 10001`) root 없이 읽고, `VOLUME` 선언이 없어 익명 볼륨이 생기지 않는다.
  (`mariadb` 이미지로 돌리면 `VOLUME /var/lib/mysql` 때문에 익명 볼륨이 생긴다 — `--tmpfs /var/lib/mysql` 이 필요하다, testing-strategy §3.4.1.)
- 백업 파일의 SHA-256 을 함께 남긴다(`shasum -a 256 taskflow-db.sql attachments.tar` — 리허설: exit 0, `cacb8c9b…`·`d54baa2a…`).

## 3. 복원

두 가지를 실행했다. **3.1** = 서비스와 떨어진 일회용 대상에 복원해 백업이 쓸 만한지 확인(정기 점검용), **3.2** = 데이터를 잃은 풀스택에 복원하고
api 를 다시 띄우는 실제 복구.

### 3.1 별도 대상에 복원 — 일회용 MariaDB 컨테이너

```bash
RPW=$(openssl rand -hex 16); RRPW=$(openssl rand -hex 16)          # 이 대상에만 쓰는 일회용 비밀번호(남기지 않는다)
docker run -d --rm --name taskflow-restore-target --network none \
  --tmpfs /var/lib/mysql:rw,size=512m \
  -v "$PWD/deploy/docker/mariadb/conf.d":/etc/mysql/conf.d:ro \
  -e MARIADB_DATABASE=taskflow_restore -e MARIADB_USER=taskflow_restore \
  -e MARIADB_PASSWORD="$RPW" -e MARIADB_ROOT_PASSWORD="$RRPW" mariadb:12.3
unset RPW RRPW
until docker exec taskflow-restore-target healthcheck.sh --connect --innodb_initialized >/dev/null 2>&1; do sleep 1; done
docker exec -i taskflow-restore-target sh -c 'exec mariadb -u"$MARIADB_USER" -p"$MARIADB_PASSWORD" "$MARIADB_DATABASE"' < taskflow-db.sql
```

- 기록(20:47): `run` exit 0 → 5 s 뒤 healthy → 복원 **exit 0 · 1 s 미만**. 대상의 마운트 = 정본 `taskflow.cnf` 바인드 하나 + tmpfs(익명 볼륨 없음).
  서버째 다른 컨테이너·네트워크 없음(`--network none`)·DB 이름도 다르다(`taskflow_restore`) — 개발 서버·풀스택 서버와 섞일 수 없다.
- 첨부는 같은 방식으로 tmpfs 에 풀어 확인했다:

```bash
docker run --rm --network none --tmpfs /restore:rw,mode=1777,size=64m -v "$PWD/backup":/backup:ro --entrypoint sh taskflow-api:local -c \
  'mkdir /restore/attachments && tar -C /restore/attachments -xpf /backup/attachments.tar && cd /restore/attachments &&
   find . -printf "%M %U:%G %p\n" | sort -k3 && find . -type f -print0 | sort -z | xargs -0 sha256sum'
docker stop taskflow-restore-target                                   # --rm 이라 컨테이너도 지워진다(tmpfs 라 데이터도 남지 않는다)
```

- 기록: 풀기·해시 exit 0, `stop` exit 0 · 1 s → 컨테이너 0개, dangling 볼륨 목록 = 기준선.
  처음에는 `tar -C /restore` (tmpfs 루트에 바로)로 풀어 **exit 2**(`Cannot change mode to rwxr-x---` — 비루트가 root 소유 tmpfs 루트의 권한을 못 바꿈) → 하위 디렉터리에 풀어 해결(위 명령).

### 3.2 서비스 복구 — 데이터를 잃은 풀스택에 복원하고 api 다시 기동

DB·첨부 볼륨을 잃은 상황을 만들고(리허설 전용 데이터) 처음부터 되살렸다. TLS 볼륨은 남겨 인증서를 재사용했다.

```bash
# 0) (리허설 전용) 손실 만들기 — 운영에서는 이 단계가 사고다
docker compose --profile fullstack rm --stop --force -v web api fullstack-db fullstack-db-tls
docker volume rm taskflow-fullstack-mariadb-data taskflow-fullstack-attachments
# 1) 빈 DB 서버만 기동(api 를 먼저 띄우면 Flyway 가 빈 스키마를 만들어 복원과 부딪힌다)
docker compose --profile fullstack up -d --wait fullstack-db
# 2) 덤프 복원
docker compose exec -T fullstack-db sh -c 'exec mariadb -u"$MARIADB_USER" -p"$MARIADB_PASSWORD" "$MARIADB_DATABASE"' < taskflow-db.sql
# 3) 세션 비우기(§1 — SPRING_SESSION_ATTRIBUTES 는 FK ON DELETE CASCADE 로 함께 지워진다)
docker compose exec -T fullstack-db sh -c 'mariadb -u"$MARIADB_USER" -p"$MARIADB_PASSWORD" "$MARIADB_DATABASE" -e "DELETE FROM SPRING_SESSION"'
# 4) 첨부 복원 — api 서비스 정의(볼륨·사용자 10001)를 그대로 쓰는 일회용 컨테이너
docker compose --profile fullstack run --rm --no-deps -T -v "$PWD/backup":/backup:ro --entrypoint tar api \
  -C /var/lib/taskflow/attachments -xpf /backup/attachments.tar
# 5) api·web 기동 → Flyway 가 복원된 이력을 확인만 한다
docker compose --profile fullstack up -d --wait fullstack-db api web
```

- 기록(20:55 — 증거 파일 시각 20:55:16 복원 다이제스트·20:55:32 첨부·20:55:39 기동 완료): 0) `rm` exit 0 · 볼륨 2개 `rm` exit 0. 1) exit 0 · 6 s(TLS 인증서 재사용, 새 DB 의 테이블 0개). 2) **exit 0 · 1 s 미만**.
  3) exit 0 — `SPRING_SESSION` 0 · `SPRING_SESSION_ATTRIBUTES` 0. 4) exit 0 · 1 s — compose 가 볼륨을 만들고(라벨 `com.docker.compose.volume` 있음)
  이미지의 `/var/lib/taskflow/attachments`(10001, 0750)를 물려받는다. 5) exit 0 · 7 s — api 로그 `Successfully validated 9 migrations` ·
  `Current version of schema \`taskflow_fullstack\`: 9` · `Schema … is up to date. No migration necessary.` · `Started TaskflowApplication in 2.65 seconds`.
- 4) 의 `docker compose run` 은 서비스의 네트워크에도 붙지만 `--no-deps` 라 다른 서비스를 건드리지 않는다(개발 mariadb·mailpit id·`StartedAt` 그대로).
- 운영(풀스택이 아닌 배포)에서는 같은 순서를 운영 정의로 바꿔 쓴다: DB 서버만 기동 → 복원 → 세션 비우기 → 첨부 복원 → api 기동 → §5 확인. **운영 호스트에서는 미검증**.

## 4. 복원 확인 (앱 기동 뒤)

```bash
python3 -I verify_restore.py http://localhost:8088 seed-result.json   # 시드 계정으로 nginx 경유 로그인 → Task·댓글·첨부 다운로드 sha256
```

- 기록(20:55, exit 0): 로그인 전 `/auth/me` 401(세션 비움 확인) → 시드 소유자 로그인 → `/auth/me` = 그 사용자, Task 제목 `백업 대상 정리 — 한글·이모지 🧪`,
  사용자 정의 필드 값 4개, 댓글 스레드 1개, 첨부 다운로드 3개 모두 sha256 = 업로드한 바이트(97·1,350·178 B).
- 시드·확인 스크립트(`seed.py`·`verify_restore.py`·`db_digest.py`)는 **저장소 밖**(팩토리 증거 디렉터리 `runtime/reports/T-20261109-203817-a9ce/scripts/`)에 있다.
  저장소에 운영 도구로 넣을지는 후속 결정이다(이 카드는 문서만 바꾼다). 운영자는 같은 확인을 화면(로그인 → Task → 첨부 내려받기)으로 할 수 있다.

## 5. 비교 방법과 결과 (검증 기록)

**DB** — 테이블마다 `COUNT(*)` + 행 다이제스트(모든 열을 `|` 로 이은 SHA-256 — 숫자·시간·UUID 는 `CAST(… AS CHAR)`(소수·마이크로초 그대로),
문자열·바이너리는 `HEX()`, NULL 은 `~` — 의 앞 96비트를 32비트씩 `BIT_XOR`, 행 순서 무관 — testing-strategy §3.4.1 과 같은 방법)
+ 스키마 지문(`information_schema` 의 열 정의·문자셋·콜레이션·NULL·기본값, 인덱스, 제약, FK 규칙, 테이블 엔진·콜레이션, CHECK 의 SHA-256).
SELECT 만, 컨테이너 안 계정으로.

| 비교 | 결과 |
|---|---|
| 원본 `taskflow_fullstack` ↔ 일회용 대상 `taskflow_restore`(§3.1) | **35 테이블 · 85 행, 모든 테이블의 수·다이제스트 같음, 스키마 지문 `eff184f7e394…` 같음**(`diff` exit 0). 루틴·트리거·이벤트 0·0·0, DB 콜레이션 `utf8mb4_uca1400_ai_ci` |
| 원본 ↔ 복구한 풀스택 `taskflow_fullstack`(§3.2 ② 직후, 세션 비우기 전) | 같음(`diff` exit 0) |
| 음성 대조 — 일회용 대상에서 `tasks` 한 행의 제목을 바꾼 뒤 | `tasks 3 …` 줄만 달라짐(`diff` exit 1) — 비교가 변경을 잡는다 |
| 콜레이션 표본 | `users.email`·`password_hash`·`locale`·`time_zone` = `utf8mb4_nopad_bin`, `display_name` = `utf8mb4_uca1400_ai_ci`(D-035·D-041 그대로) |

행이 있던 테이블(원본 = 복원): `users` 2 · `workspaces` 3(개인 2 + 팀 1) · `workspace_members` 4 · `projects` 3 · `project_members` 4 · `project_settings` 3 ·
`workflow_statuses` 12 · `custom_field_definitions` 4 · `custom_field_options` 3 · `tasks` 3 · `task_field_{text,number,date,option}_values` 각 3 ·
`task_activities` 6 · `task_comments` 2 · `attachments` 3 · `notifications` 3 · `audit_logs` 3 · `SPRING_SESSION` 3 · `SPRING_SESSION_ATTRIBUTES` 3 · `flyway_schema_history` 9.
나머지 13 테이블은 0행(마일스톤·의존성·팀·참여자·불리언/일시/다중 선택/사용자 필드 값·워크플로 전이·뷰·재설정 토큰).

**첨부** — `find -printf "%M %U:%G %p"`(권한·소유·경로) + `sha256sum`(파일마다):

| 비교 | 결과 |
|---|---|
| 원본 볼륨 ↔ 일회용 tmpfs 에 푼 것(§3.1) | 디렉터리·파일 목록·권한·소유·sha256 모두 같음(`diff` exit 0) |
| 원본 볼륨 ↔ 복구한 볼륨(§3.2 ④) | 같음(`diff` exit 0) |
| 업로드한 바이트(시드가 계산) ↔ 볼륨의 파일 ↔ 복구 뒤 API 다운로드 | 3개 모두 같음: `a0ccb9ae…`(97 B PNG) · `4d06a27c…`(1,350 B 텍스트) · `f6aebc5a…`(178 B PNG, 댓글 첨부) |

**시드**(복원할 데이터): 공개 API(nginx `http://localhost:8088`)로 만들었다 — 가입 2(소유자·구성원, 운영 한도 register-ip 10/시간 안), 팀 워크스페이스 1 + 구성원,
프로젝트 1 + 구성원, 사용자 정의 필드 4(TEXT·NUMBER·DATE·SINGLE_SELECT 옵션 3), Task 3(한글·이모지·따옴표·백슬래시·`0.000000001` 같은 소수 포함),
댓글 2(답글 1), 첨부 3(Task 2·댓글 1), 소유자 재로그인 1. 기록 20:45 exit 0 · 1 s. E2E 레이트 리밋 완화 파일(`compose.e2e.yml`)은 쓰지 않았다.

## 6. 개발 DB·개발 스택 무변경 증거

- 개발 DB 에는 어떤 쿼리도 보내지 않았다(SELECT 포함). 풀스택 프로필은 서버·볼륨째 분리된 `fullstack-db` 를 쓴다.
- 개발 `taskflow-mariadb-1` `069f396b217a…` · `taskflow-mailpit-1` `2b7ed43328fc…` — id·`StartedAt`(2026-10-31T10:06:31Z) 이 시작 전(20:42:44)·풀스택 기동 뒤·복구 뒤·정리 뒤(21:05:56) 모두 같고 healthy.
  볼륨 `taskflow-mariadb-data`(생성 2026-10-24) 그대로. main 기준 렌더링 설정 해시(`mariadb b068eb4e…`·`mailpit cfc8fa7f…`) = 실행 중 컨테이너 라벨.
- 정리 뒤 `docker volume ls -q`·`docker volume ls -q -f dangling=true`·`docker network ls` 가 시작 전 기준선과 같다(`diff` exit 0 셋) — 리허설이 남긴 컨테이너·네트워크·볼륨 0.
  기존 dangling 볼륨(D-101 의 `b0fba58c…`·`b7e52614…`·`210b984f…`·`750b2222…` 포함)은 건드리지 않았다.
- 남은 것: 이미지 `taskflow-api:local`·`taskflow-web:local` 이 `--build` 로 새 id 가 됐다(installation §3). 덤프·tar 는 팩토리 증거 디렉터리에만 있다(저장소 밖).

## 7. 검증하지 않은 것 · 결정 대기

| 항목 | 상태 | 확인해야 할 것 |
|---|---|---|
| 백업 주기·보존 기간·보관 위치(오프호스트) | **결정 대기**(사용자) · 미검증 | 하루 몇 번, 며칠치, 어느 저장소(다른 호스트·객체 저장소), 복원 연습 주기 |
| 백업 파일 암호화·접근 제어 | 미검증 | 덤프에 비밀번호 해시·세션·개인정보가 있다 — 저장 시 암호화, 키 관리 |
| 시점 복구(binlog) | 미검증 · 설정 없음 | `log_bin` 을 켜지 않았다 — 지금은 마지막 덤프 시점까지만 되돌린다 |
| 큰 데이터의 덤프·복원 시간 | 미검증 | 리허설은 85행·87 KB. 대표 규모 시드(`database/seed/`, Task 2만)로 다시 잴 것 |
| 운영 호스트(Linux·amd64)·운영 DB(관리형 등)에서의 같은 절차 | 미검증 | 관리형 DB 면 앱 계정 권한(`LOCK TABLES`·`EVENT`·`TRIGGER`)과 스냅숏 기능 |
| 운영 CA 로 TLS 를 켠 DB 에 복원 | 미검증 | 복원은 서버 안 소켓으로 했다. 원격 클라이언트로 복원하면 `--ssl-verify-server-cert` + CA |
| api 를 멈추지 않고 받은 백업의 DB↔파일 경계 | 미검증 | §1 순서 — 업로드·삭제가 동시에 일어날 때의 차이 |
| 오래된 클라이언트로 복원 | 미검증 | 덤프 첫 줄 sandbox 주석(§2.1) |
