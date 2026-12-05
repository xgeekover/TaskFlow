# TaskFlow 백업·복구 (P8-T17)

무엇을 백업하고, 어떻게 덤프·복원하고, 복원이 맞는지 어떻게 확인하는지. 설치는 [`installation.md`](installation.md), 운영은 [`operations.md`](operations.md).

> **표기 규칙** — 명령 블록 아래에 실행 기록(종료 코드·짧은 결과)을 둔다. 기록이 없으면 **미검증** 과 이유를 적는다.
> 아래 기록은 이 머신(macOS 27.2 arm64, **Docker Desktop** 29.5.2 / Compose v5.1.3)의 **compose 풀스택 프로필**(DB `taskflow_fullstack`)에서 실제로 실행한
> **복구 리허설**이다(P8-T17 작업자, worktree `jf/T-20261109-203817-a9ce`, base `b874d10`). 1차 리허설(2026-11-09 20:42~21:06 KST)의 리뷰 뒤
> 명령을 고쳤다(권한·세션 제외·stdin/stdout tar·0 테이블 확인·리허설 블록 분리). **고친 명령은 2차 리허설(2026-11-10 06:04~06:42 KST)에서 글자 그대로 실행했다**
> (`$BACKUP_DIR` 의 값만 리허설 경로) — 아래 기록은 2차 것이고, 단계별 출력은 증거 디렉터리 `evidence/c2/`(`step-backup`·`step-target`·`step-recovery`·`step-cleanup` `.log`)에 있다.
> 개발 DB(`taskflow`, 볼륨 `taskflow-mariadb-data`)에는 접속하지 않았다 — §6 의 "개발 DB 무변경 증거".
> worktree 에서 실행했으므로 `up` 은 서비스 이름을 적은 형태다(installation §3 — main 체크아웃의 운영자 형태는 이름 없이 `--profile fullstack up`).
> 명령의 `$PWD` 는 저장소 루트, `$BACKUP_DIR` 은 백업 파일을 두는 디렉터리(리허설: 팩토리 증거 디렉터리 `runtime/reports/T-20261109-203817-a9ce/evidence/c2/backup/` —
> 저장소 밖), 이미지 태그는 `${TASKFLOW_IMAGE_TAG:-local}`(compose 와 같은 규칙 — 리허설은 `local`)이다.
> ⚠ **Docker Desktop 에서만 실행했다.** Linux 호스트(Docker Engine)·운영 DB 에서는 실행하지 않았다(§7).

## 1. 백업 대상

| 대상 | 어디에 | 백업하나 | 이유 |
|---|---|---|---|
| DB 스키마 + 데이터 | MariaDB 데이터베이스(풀스택: `taskflow_fullstack`, 볼륨 `taskflow-fullstack-mariadb-data`) | **예** — 논리 덤프(§2.1) | 모든 업무 데이터. 기본 테이블 35개(전부 InnoDB) — `flyway_schema_history` 포함(복원한 DB 에 api 가 "No migration necessary" 로 뜨는 근거) |
| `SPRING_SESSION`·`SPRING_SESSION_ATTRIBUTES` | 같은 DB | **구조만**(데이터 제외 — §2.1 `--ignore-table-data`) | 세션 행은 **살아 있는 로그인과 같은 값**이다(쿠키가 세션 ID 에서 나오고 절대 만료가 없다 — 유휴 만료만). 덤프에 넣으면 백업 파일을 읽는 사람이 그 사용자로 로그인할 수 있고, 복원하면 백업 뒤 로그아웃·비밀번호 변경으로 끊긴 세션이 되살아난다. 빼면 복원 뒤 모두 한 번 다시 로그인할 뿐이다 |
| 첨부 파일 | `TASKFLOW_STORAGE_DIR`(풀스택: 볼륨 `taskflow-fullstack-attachments` → `/var/lib/taskflow/attachments`) | **예** — tar(§2.2) | DB 의 `attachments` 행이 가리키는 파일. 경로 `<ID 끝 4글자의 앞 2>/<끝 2>/<첨부 ID>`(`StorageKeys` — `id.substring(32,34)`·`(34,36)`), 디렉터리 0700·파일 0600, 소유 10001:10001(api 사용자). `.staging/` 은 업로드 중 임시 파일 자리(리허설 때 비어 있음) |
| DB TLS 인증서·키 | 볼륨 `taskflow-fullstack-db-tls`·`taskflow-fullstack-db-ca` | 아니오 | 풀스택은 일회용 CA 로 다시 만든다(operations §4). 운영 CA·키는 운영 PKI 가 관리한다(미검증) |
| 이미지 | `taskflow-api`·`taskflow-web` | 아니오 | git 태그·커밋에서 다시 빌드(기반 이미지 다이제스트 고정). 레지스트리 보관은 미검증 |
| 설정·비밀 | 환경 변수·비밀 저장소 | 이 문서 범위 밖 | `.env`·비밀은 저장소·백업 파일에 넣지 않는다. 운영 비밀 저장소의 백업은 **미검증** |
| 로그 | 컨테이너 stdout(json-file) | 아니오 | 수집·보존은 실행 환경 몫, 보존 기간은 **결정 대기**(operations §2) |

**순서**: DB 덤프 → 첨부 tar(리허설 순서). DB 가 가리키는 파일은 덤프 시점보다 늦게 받은 tar 에 반드시 있다. 그 사이에 올라온 파일은 tar 에만 있는
"참조 없는 파일"이 되어 다운로드 경로가 없을 뿐 해가 없다. 반대 순서면 DB 가 tar 에 없는 파일을 가리킬 수 있다. 두 단계는 원자적이지 않다 —
엄격한 일관성이 필요하면 api 를 멈춘 뒤 받는다(**미검증** — 리허설은 api 가 돌고 쓰기가 없는 상태에서 받았다). 그 사이 **삭제된** 첨부는 tar 에서 빠질 수 있다(미검증 경계).

## 2. 백업

**백업 파일은 비밀이다.** 덤프에는 비밀번호 해시(BCrypt)·이메일·이름·업무 내용·재설정 토큰 해시가, tar 에는 사용자가 올린 파일이 그대로 들어 있다.
아래 블록은 같은 셸에서 차례로 실행한다 — 첫 줄 `umask 077` 때문에 이 셸이 만드는 디렉터리는 0700, 파일은 0600 이다(기본 umask 로 받으면 0644 — 1차 리허설의 덤프가 그랬다).
암호화·오프호스트 보관은 **미검증**(§7).

> ⚠ **이 문서의 블록을 표준 입력으로 셸에 넘기지 않는다**(`bash -s <<'EOF' … EOF`, `ssh 호스트 bash -s < 스크립트`, `… | bash` 등). 입력 리다이렉트(`<`)가 없는
> `docker compose exec -T` 줄(§2.1 덤프, §3.2 ④·⑥ 같은 형태)은 셸의 표준 입력을 물려받아 읽으므로 **뒤 줄들을 삼킨다** — 남은 단계가 실행되지 않은 채 exit 0 으로 끝난다.
> 기록: 2차 리허설의 첫 백업 시도(heredoc 으로 넘김)에서 덤프만 되고 뒤 줄이 실행되지 않았다 → 결과를 지우고 같은 명령을 스크립트 파일로 다시 실행했다(§2.1·§2.2 의 기록은 그 재실행 것).
> 스크립트 파일로 실행하거나 명령을 하나씩 붙여 넣는다. 입력이 필요 없는 줄 끝에 `</dev/null` 을 붙이는 형태는 실행하지 않았다 — **미검증**.
> 터미널에 붙여 넣을 때도 같다 — **§3.2 의 ⑤–⑧ 블록과 ② 보존 블록은 통째로 붙여 넣지 않는다.** 두 블록에는 `<` 없는 `docker compose exec -T` 줄(⑥·② 의 덤프) 뒤에 다른 줄이 있어,
> 터미널이 붙여 넣은 글을 한 덩어리로 넘기지 않으면(bracketed paste 가 없으면) 그 줄이 뒤에 붙여 넣은 줄을 표준 입력으로 읽을 수 있다. 한 명령씩(`\` 로 이어진 줄은 한 명령으로) 붙여 넣는다.
> 블록을 통째로 붙여 넣는 형태는 실행하지 않았다(리허설은 스크립트 파일) — **미검증**.

### 2.1 DB 덤프 — `mariadb-dump`(mariadb:12.3 이미지의 12.3.3)

```bash
umask 077
BACKUP_DIR=/안전한/위치/taskflow-$(date -u +%Y%m%dT%H%M%SZ)          # 리허설: 증거 디렉터리 아래 backup/
install -d -m 0700 "$BACKUP_DIR"
docker compose exec -T fullstack-db sh -c 'exec mariadb-dump -u"$MARIADB_USER" -p"$MARIADB_PASSWORD" \
  --single-transaction --routines --triggers --events --hex-blob --default-character-set=utf8mb4 \
  --ignore-table-data="$MARIADB_DATABASE.SPRING_SESSION" --ignore-table-data="$MARIADB_DATABASE.SPRING_SESSION_ATTRIBUTES" \
  "$MARIADB_DATABASE"' > "$BACKUP_DIR/taskflow-db.sql"
```

- 기록(2026-11-10 06:37:23): 네 줄 모두 **exit 0**, 덤프 1 s 미만 · 81,176 B · stderr 없음. 권한(`stat`): 디렉터리 `drwx------`(0700), 덤프 `-rw-------`(0600), 소유 = 실행한 사용자.
  덤프 내용: `CREATE TABLE` 35 · `DROP TABLE IF EXISTS` 35 · `ENGINE=InnoDB` 35 · `INSERT INTO` 20 · `CREATE DATABASE`·`USE` 0 · `FOREIGN_KEY_CHECKS=0` 1 · `SET NAMES utf8mb4` 1.
- 옵션 — 추측이 아니라 결과로 확인한 것:
  - `--ignore-table-data=<DB>.<테이블>`: 그 테이블의 `CREATE TABLE` 은 쓰고 행은 쓰지 않는다(mariadb:12.3 의 `mariadb-dump --help` 에 있는 옵션). 기록: 원본의 `SPRING_SESSION` 3행 ·
    `SPRING_SESSION_ATTRIBUTES` 3행이 덤프에 없다(두 테이블의 `INSERT` 0 · `CREATE TABLE` 2) → 복원본은 두 테이블이 있고 0 · 0 행, 스키마 지문은 원본과 같다(§5).
    이 옵션을 빼고 받은 덤프(1차 리허설)는 살아 있는 세션을 담는다 — 그런 덤프는 세션 쿠키와 같은 값으로 다룬다.
  - `--single-transaction`: InnoDB 일관 스냅숏으로 읽는다(덤프 중 테이블 잠금 없음 — 35 테이블 모두 InnoDB). 덤프 파일 안의 `LOCK TABLES … WRITE`·`UNLOCK TABLES` 는
    데이터 구간을 쓴 33 테이블(행 있는 20 + 빈 13)에 하나씩(33 · 33 — 데이터를 뺀 세션 두 테이블에는 없다)이고 **복원할 때** 쓰인다 → 복원 계정에 `LOCK TABLES` 권한이 필요하다(앱 계정의 DB 전체 권한으로 충분했다).
  - `--routines --triggers --events`: 지금은 0·0·0 이다(마이그레이션에 없음 — 스키마 지문 §5). 나중에 생겨도 조용히 빠지지 않게 넣어 둔다. 앱 계정으로 경고 없이 실행됐다.
  - `--hex-blob`: `binary(32)`(토큰 해시) 2열·`blob`(세션 속성) 1열을 16진 리터럴로 쓴다 — 바이트가 문자셋 변환을 타지 않는다.
  - `--default-character-set=utf8mb4`: 덤프가 `SET NAMES utf8mb4` 로 시작한다. 4바이트 문자(🧪 = `F09FA7AA`)가 복원 뒤 그대로였다(행 다이제스트 §5).
  - 시간대: `mariadb-dump` 기본(`--tz-utc`)이 `SET TIME_ZONE='+00:00'` 을 쓴다 — `TIMESTAMP` 에만 영향이 있고 스키마는 `DATETIME(6)`(UTC 값 그대로 — D-007)이라 값이 바뀌지 않는다(행 다이제스트가 마이크로초까지 같다 — §5).
  - 데이터베이스 이름을 `--databases` 로 주지 않아 덤프에 `CREATE DATABASE`·`USE` 가 없다 → **다른 이름의 DB 에 복원할 수 있다**(§3.1 은 `taskflow_restore` 로 복원).
  - 덤프는 테이블마다 `DROP TABLE IF EXISTS` → `CREATE TABLE` 이고 머리에서 `FOREIGN_KEY_CHECKS=0` 을 건다 — **비어 있지 않은 DB 에 복원하면 같은 이름 테이블을 경고 없이 바꾸고, 덤프에 없는 테이블은 그대로 둔다**. 그래서 복원 전에 대상이 비었는지 본다(§3.2 ④).
  - 앱 계정으로 받는다(root 불필요). 비밀번호는 컨테이너 환경 변수로만 — 명령·셸 기록에 남지 않는다.
- ⚠ 덤프 첫 줄은 `/*M!999999\- enable the sandbox mode */` 다(MariaDB 11.x 이후 덤프 머리). **복원은 같은 계열의 `mariadb` 클라이언트(mariadb:12.3 이미지)로 한다** — 오래된 클라이언트·MySQL 클라이언트가 이 줄을 받는지는 확인하지 않았다(미검증).

### 2.2 첨부 파일 — tar(표준 출력으로 받는다)

```bash
docker run --rm --network none --entrypoint tar -v taskflow-fullstack-attachments:/data:ro \
  "taskflow-api:${TASKFLOW_IMAGE_TAG:-local}" -C /data -cf - . > "$BACKUP_DIR/attachments.tar"
(cd "$BACKUP_DIR" && shasum -a 256 taskflow-db.sql attachments.tar > SHA256SUMS)    # Linux 는 sha256sum
ls -ln "$BACKUP_DIR"
```

- 기록(2026-11-10 06:37:24): tar **exit 0 · 1 s**, 10,240 B, `-rw-------`(0600). `shasum` exit 0 — `29e12ed4…`(덤프)·`e48433dc…`(tar), `SHA256SUMS` 도 0600. `ls -ln` exit 0.
  목록(`tar -tvf`): 파일 3개(97·1,350·178 B) + 디렉터리(`./` 0750, 나머지 0700), 모두 `taskflow:taskflow`. 경로 = ID 끝 4글자(`…-ab07058eef1f` → `ef/1f/`, `…-5e45a5bc43b8` → `43/b8/`, `…-ac715e885917` → `59/17/`).
- tar 는 컨테이너 안에서 표준 출력으로 쓰고, 파일은 **호스트 셸이 만든다** — 그래서 위의 `umask 077`(0600)과 운영자 소유를 따른다. 컨테이너가 호스트 디렉터리에 쓰지 않으므로
  호스트 디렉터리 권한·uid 10001 과 상관없다(1차 리허설의 바인드 마운트 방식은 Linux 에서 uid 10001 이 호스트 디렉터리에 못 쓸 수 있어 바꿨다).
- api 이미지를 쓰는 이유: 첨부 파일의 소유자(10001)로 그대로 돌아(이미지 `USER 10001`) root 없이 읽고, `VOLUME` 선언이 없어 익명 볼륨이 생기지 않는다.
  (`mariadb` 이미지로 돌리면 `VOLUME /var/lib/mysql` 때문에 익명 볼륨이 생긴다 — `--tmpfs /var/lib/mysql` 이 필요하다, testing-strategy §3.4.1.)

## 3. 복원

**3.1** = 서비스와 떨어진 일회용 대상에 복원해 백업이 쓸 만한지 확인(정기 점검용), **3.2** = 데이터를 잃은 풀스택에 복원하고 api 를 다시 띄우는 실제 복구,
**3.3** = 비어 있지 않은 대상을 비우는 방법. 복원 명령도 `$BACKUP_DIR` 을 쓰고, 표준 입력으로 넘기지 않는다(§2 의 ⚠).

### 3.1 별도 대상에 복원 — 일회용 MariaDB 컨테이너

```bash
RPW=$(openssl rand -hex 16); RRPW=$(openssl rand -hex 16)          # 이 대상에만 쓰는 일회용 비밀번호(남기지 않는다)
docker run -d --rm --name taskflow-restore-target --network none \
  --tmpfs /var/lib/mysql:rw,size=512m \
  -v "$PWD/deploy/docker/mariadb/conf.d":/etc/mysql/conf.d:ro \
  -e MARIADB_DATABASE=taskflow_restore -e MARIADB_USER=taskflow_restore \
  -e MARIADB_PASSWORD="$RPW" -e MARIADB_ROOT_PASSWORD="$RRPW" mariadb:12.3
unset RPW RRPW
i=0; until docker exec taskflow-restore-target healthcheck.sh --connect --innodb_initialized >/dev/null 2>&1; do
  i=$((i+1)); if [ "$i" -ge 60 ]; then echo '대상이 60 s 안에 준비되지 않았다 — 여기서 멈춘다' >&2; break; fi; sleep 1; done
docker exec taskflow-restore-target sh -c 'exec mariadb -u"$MARIADB_USER" -p"$MARIADB_PASSWORD" -N \
  -e "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE()" "$MARIADB_DATABASE"'   # 0 이어야 한다
docker exec -i taskflow-restore-target sh -c 'exec mariadb -u"$MARIADB_USER" -p"$MARIADB_PASSWORD" "$MARIADB_DATABASE"' < "$BACKUP_DIR/taskflow-db.sql"
```

- 기록(2026-11-10 06:39:03~06:39:07): `run` exit 0 → 대기 줄 3번 만에 healthy(약 4 s) → 0 확인 `0`(exit 0) → 복원 **exit 0 · 1 s 미만**.
  대상의 마운트 = `conf.d` 바인드 하나(리허설은 worktree 의 같은 파일) + tmpfs `/var/lib/mysql`, 네트워크 `none` — 익명 볼륨 없음.
- 대기 줄은 60번(약 60 s)에서 멈춘다 — `--rm` 대상이 기동 중 끝나면(`docker exec` 이 계속 실패) 끝없이 돌지 않는다. 기록(음성): 대상이 없을 때 이 두 줄을 그대로 돌리면
  60번 뒤 메시지를 내고 멈췄다(61 s). 반복문은 멈출 뿐 다음 줄을 막지 않는다 — 메시지가 나오면 이어지는 줄을 실행하지 않는다.
- 대상은 서버째 다른 컨테이너·네트워크 없음(`--network none`)·DB 이름도 다르다(`taskflow_restore`) — 개발 서버·풀스택 서버와 섞일 수 없다. 데이터는 tmpfs 라 남지 않는다.
- 첨부는 같은 방식으로 tmpfs 에 풀어 확인한다(tar 는 표준 입력으로):

```bash
docker run --rm -i --network none --tmpfs /restore:rw,mode=1777,size=64m --entrypoint sh "taskflow-api:${TASKFLOW_IMAGE_TAG:-local}" -c \
  'mkdir /restore/attachments && tar -C /restore/attachments -xpf - && cd /restore/attachments &&
   find . -printf "%M %U:%G %p\n" | sort -k3 && find . -type f -print0 | sort -z | xargs -0 sha256sum' < "$BACKUP_DIR/attachments.tar"
docker stop taskflow-restore-target                                   # --rm 이라 컨테이너도 지워진다(tmpfs 라 데이터도 남지 않는다)
```

- 기록(2026-11-10 06:39:09): 풀기·목록·해시 **exit 0 · 1 s** — 원본 볼륨의 목록·권한·소유·sha256 과 같다(`diff` exit 0, §5). `stop` exit 0 → `taskflow-restore-target` 컨테이너 0개.
  (리허설은 `stop` 전에 §3.3 을 이 대상에서 실행했다.)
- tmpfs 루트에 바로 풀면(`tar -C /restore`) **exit 2**(`Cannot change mode to rwxr-x---` — 비루트가 root 소유 tmpfs 루트의 권한을 못 바꿈, 1차 리허설) → 하위 디렉터리에 푼다.

### 3.2 서비스 복구 — 데이터를 잃은 풀스택에 복원하고 api 다시 기동

원칙: **쓰기를 먼저 멈추고, 남은(손상된) 데이터는 사본을 만들기 전에는 지우지 않으며(사본도 복원이 확인될 때까지 둔다), 빈 대상에만 복원한다.**
고아 첨부 파일 정리(operations §7.1)를 켜 두었다면 복원과 §4 확인이 끝날 때까지 끈다(`TASKFLOW_ATTACHMENT_ORPHANCLEANUP_ENABLED=false`) — DB 덤프보다 새 첨부 파일은 행이 없어 고아로 보인다. 다시 켤 때는 드라이런 결과부터 본다.
명령은 두 블록이다 — **①–④ 를 실행하고 ④ 의 결과를 본 뒤에** ⑤–⑧ 로 넘어간다.
**블록 전에 상태부터 본다** — `docker compose --profile fullstack ps`(operations §1 의 상태 명령). fullstack-db 가 돌고 있지 않으면 블록을 한 번에 돌리지 않는다:
① 만 실행하고, 볼륨째 사본(아래 "② 보존")을 만든 뒤 ③ 부터 이어 간다 — **미검증**(리허설은 fullstack-db 가 돌고 있었다).

```bash
# ① 쓰기 멈춤 — api·web 을 먼저 멈춘다(복원하는 동안 api 가 쓰면 — 요청·세션·마감 알림 작업 — 복원본과 섞인다)
docker compose --profile fullstack stop web api
# ② 남은 데이터 보존 — 손상된 볼륨·데이터베이스를 지우지 않는다. 남아 있으면 비우기(§3.3) 전에 반드시 사본을 만든다 — 사본 없이 §3.3 을 하면 손상된 데이터가 지워진다(아래 "② 보존")
#   ① 때 fullstack-db 가 이미 멈춰 있었으면 ③ 전에 볼륨째 사본을 만든다 — ③ 이 손상된 파일로 MariaDB 를 띄우면 복구 과정이 그 파일에 쓴다(아래 "② 보존", 미검증)
# ③ DB 서버만 기동 — DB 볼륨을 잃었으면 compose 가 빈 볼륨을 새로 만들고 MariaDB 이미지가 빈 데이터베이스·계정을 만든다
docker compose --profile fullstack up -d --wait fullstack-db
# ④ 대상이 비었는지 — 이 블록은 여기서 끝난다. 결과가 0 일 때만 다음 블록으로(덤프는 같은 이름 테이블을 경고 없이 바꾼다 — §2.1)
docker compose exec -T fullstack-db sh -c 'exec mariadb -u"$MARIADB_USER" -p"$MARIADB_PASSWORD" -N \
  -e "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE()" "$MARIADB_DATABASE"'
```

**④ 의 결과가 `0` 일 때만 아래 블록을 실행한다.** 0 이 아니면 ⑤ 로 가지 않는다 — 먼저 ② 의 사본을 만들고(아래 "② 보존" — 종료 코드와 끝의 `ls -ln` 으로 "§3.3 으로 가는 조건" 확인), 그다음 §3.3 으로 비우고,
④ 를 다시 실행해 `0` 을 본 뒤에 아래 블록으로 온다.

```bash
# ⑤ 덤프 복원
docker compose exec -T fullstack-db sh -c 'exec mariadb -u"$MARIADB_USER" -p"$MARIADB_PASSWORD" "$MARIADB_DATABASE"' < "$BACKUP_DIR/taskflow-db.sql"
# ⑥ 세션 비우기 — 덤프에 세션 행이 없으므로 0행이어야 한다(세션을 넣었던 예전 덤프로 복원할 때를 위한 안전 줄)
docker compose exec -T fullstack-db sh -c 'exec mariadb -u"$MARIADB_USER" -p"$MARIADB_PASSWORD" "$MARIADB_DATABASE" -e "DELETE FROM SPRING_SESSION"'
# ⑦ 첨부 복원 — api 서비스 정의(볼륨·사용자 10001)를 쓰는 일회용 컨테이너에 tar 를 표준 입력으로
docker compose --profile fullstack run --rm -T --no-deps --entrypoint tar api -C /var/lib/taskflow/attachments -xpf - < "$BACKUP_DIR/attachments.tar"
# ⑧ api·web 기동 → Flyway 가 복원된 이력을 확인만 한다 → §4 확인
docker compose --profile fullstack up -d --wait fullstack-db api web
```

- 블록 나눔: 2차 리허설 뒤 이 절차를 ①–④ / ⑤–⑧ 두 블록으로 나누고 주석만 고쳤다 — **명령 줄은 아래 기록 때와 글자 그대로다**(리허설의 ④ 는 `0` 이었다).
- 기록(2026-11-10 06:39:43~06:39:55 — 리허설 순서 ① → 아래 리허설 블록 → ③ … ⑧ → §4): ① **exit 0** · 1 s 미만(api·web `exited`, fullstack-db `running`).
  ③ exit 0 · 3 s(새 DB 볼륨, TLS 인증서 재사용 — CA `…20261109T210411Z` 그대로). ④ `0`(exit 0). ⑤ **exit 0 · 1 s**. ⑥ exit 0 — 뒤에 `SPRING_SESSION` 0 · `SPRING_SESSION_ATTRIBUTES` 0.
  ⑦ **exit 0 · 1 s** — compose 가 첨부 볼륨을 만들고(라벨 `com.docker.compose.volume` 있음) 이미지의 `/var/lib/taskflow/attachments`(10001, 0750)를 물려받는다. 복원 뒤
  목록·권한(`drwxr-x---`·`drwx------`·`-rw-------`)·소유 `10001:10001`·sha256 = 원본(`diff` exit 0), 남은 `taskflow-api-run-*` 컨테이너 0. ⑧ exit 0 · 6 s — api 로그
  `Successfully validated 9 migrations` · `Current version of schema \`taskflow_fullstack\`: 9` · `Schema … is up to date. No migration necessary.` · `Started TaskflowApplication in 2.391 seconds`.
- ② **보존(필수)**: 손상된 DB·첨부가 남아 있으면 비우거나 덮기 전에 **반드시 사본을 만든다**. §3.3 은 `DROP DATABASE` 라 **사본 없이 하면 손상된 데이터가 지워진다**(되돌릴 수 없다).
  손상된 볼륨을 지워 "빈 대상"을 만드는 것은 **볼륨째 사본이 있을 때만**이다(다른 이름 덤프·tar 사본만으로는 볼륨을 지우지 않는다). 첨부 볼륨도 같다 — ⑦ 은 같은 이름 파일을 덮어쓰고 tar 에 없는 파일은 남긴다. 보존하는 방법:
  - ① 때 fullstack-db 가 이미 멈춰 있었으면(블록 전에 본 상태 — 위) — ③ 이 손상된 데이터 파일로 MariaDB 를 띄워 InnoDB 복구가 그 파일에 쓰기 전에,
    **③ 보다 먼저 볼륨째 사본**(아래 "서버가 뜨지 않거나" 항목의 볼륨째 복사)을 만든다 — **미검증**(리허설의 ① 때 fullstack-db 는 `running` 이었다).
  - 손상된 DB 서버가 뜨면(③ exit 0) — §2.1·§2.2 의 명령을 **다른 파일 이름**으로 받는다(원래 백업 `taskflow-db.sql`·`attachments.tar` 를 덮어쓰지 않게). 아래 블록은 **미검증**이다
    (이 형태는 실행하지 않았다 — 리허설은 손실을 볼륨 삭제로 만들어 보존할 손상본이 없었다). 덤프가 exit 0 이 아니면 그 사본은 불완전하다 — 볼륨 복사로 간다.
    tar 줄은 첨부 볼륨이 남아 있을 때만 실행한다(없는 볼륨 이름을 주면 `docker run -v` 가 빈 볼륨을 새로 만든다 — 미검증).
  - 서버가 뜨지 않거나 덤프가 실패하면 — 볼륨째 복사(호스트 디스크 스냅숏·볼륨 복사) — **미검증**(방법·시간은 운영 환경에서 잴 것).
  - 사본은 백업 파일과 같은 비밀이다(§2). **사본은 §4 확인이 끝날 때까지 둔다.** 손상된 원본(데이터베이스)은 사본을 확인한 뒤에만(아래 "§3.3 으로 가는 조건")
    §3.3 으로 비운다 — 이 경로에서는 원본이 §4 전에 비워지고, §4 까지 남는 것은 사본이다. 볼륨 삭제는 위와 같이 볼륨째 사본이 있을 때만이고, 그때 빈 대상은 §3.3 이 아니라 볼륨 삭제로 만든다(§3.3 의 ⚠ — 미검증).

```bash
# 미검증 — ② 보존(다른 파일 이름). ④ 가 0 이 아닐 때 §3.3 전에. $BACKUP_DIR = 복원할 백업이 있는 디렉터리
umask 077
docker compose exec -T fullstack-db sh -c 'exec mariadb-dump -u"$MARIADB_USER" -p"$MARIADB_PASSWORD" \
  --single-transaction --routines --triggers --events --hex-blob --default-character-set=utf8mb4 \
  --ignore-table-data="$MARIADB_DATABASE.SPRING_SESSION" --ignore-table-data="$MARIADB_DATABASE.SPRING_SESSION_ATTRIBUTES" \
  "$MARIADB_DATABASE"' > "$BACKUP_DIR/damaged-db.sql"
docker run --rm --network none --entrypoint tar -v taskflow-fullstack-attachments:/data:ro \
  "taskflow-api:${TASKFLOW_IMAGE_TAG:-local}" -C /data -cf - . > "$BACKUP_DIR/damaged-attachments.tar"
ls -ln "$BACKUP_DIR/damaged-db.sql" "$BACKUP_DIR/damaged-attachments.tar"
```

- 기록: 없음 — **미검증**(위 이유). 덤프·tar 줄은 §2.1·§2.2 에서 실행한 것과 출력 파일 이름만 다르다. 끝의 `ls -ln` 은 완료 확인이다(§2.2 의 `ls -ln` 과 같은 목적 — 두 사본 파일을 적은 형태).
- **§3.3 으로 가는 조건**(셋 다 맞을 때만 §3.3 — 아래의 "뒤 줄이 실행되지 않은" 경우를 다시 해 봐도 맞지 않으면 §3.3 을 하지 않고 볼륨째 복사로 간다): 덤프 줄 **exit 0** · tar 줄 **exit 0**(첨부 볼륨이 없어 실행하지 않았으면 이 항목은 빠진다) ·
  `ls -ln` 에서 두 파일이 있고 크기가 0 이 아니다(첨부 볼륨이 없었으면 덤프 하나). (tar 줄을 실행했는데) tar 파일이 없다고 나오거나 `ls -ln` 출력 자체가 없으면 뒤 줄이 실행되지 않은 것이다 — 첨부 볼륨이 없어 tar 줄을 실행하지 않았으면 `ls -ln` 이 tar 파일을 없다고 하는 것이 맞다(그때는 tar 줄을 다시 실행하지 않는다 — 없는 볼륨 이름이면 빈 볼륨이 새로 생긴다, 위 tar 줄 설명·미검증)
  (블록을 표준 입력·통째 붙여 넣기로 넘기면 덤프 줄이 뒤 줄을 삼킨 채 exit 0 으로 끝날 수 있다 — §2 의 ⚠) → 빠진 줄을 하나씩 다시 실행하고 다시 본다.
- ③ 에서 api 를 같이 띄우지 않는 이유: api 가 먼저 뜨면 Flyway 가 빈 DB 에 V1~V10 을 만들어 ④ 의 0 확인이 깨지고, 복원 전후로 api 의 쓰기가 섞인다.
- ⑦ 의 `docker compose run` 은 서비스의 네트워크에도 붙지만 `--no-deps` 라 다른 서비스를 건드리지 않는다.
- 운영(풀스택이 아닌 배포)에서는 같은 순서를 운영 정의로 바꿔 쓴다: 쓰기 멈춤 → 보존 → DB 만 기동 → 0 확인(0 이 아니면 사본 → 비우기 → 다시 0 확인) → 복원 → 세션 비우기 → 첨부 복원 → api 기동 → §4 확인. **운영 호스트에서는 미검증**.

**리허설 전용 — 손실 만들기.** ⚠ **사고 중·운영에서는 절대 실행하지 않는다** — 남은 DB·첨부 데이터를 지운다. 리허설은 ① 뒤에 이 블록으로 손실을 만들고 ③ 부터 이어 갔다.

```bash
docker compose --profile fullstack rm --stop --force -v web api fullstack-db fullstack-db-tls
docker volume rm taskflow-fullstack-mariadb-data taskflow-fullstack-attachments
```

- 기록(2026-11-10 06:39:44): `rm` **exit 0** · 1 s(컨테이너 4개 제거), `volume rm` **exit 0**(두 이름 출력). TLS 볼륨은 남겨 인증서를 재사용했다.

### 3.3 비어 있지 않은 대상 비우기 — `DROP DATABASE` · `CREATE DATABASE`

④ 가 0 이 아닐 때(손상된 DB 가 남아 있을 때, 업그레이드 되돌리기 — operations §10) 데이터베이스를 지우고 같은 이름으로 다시 만든다.
⚠ **이 명령은 그 데이터베이스의 모든 것을 지운다.** 손상된 DB·업그레이드된 DB 를 비울 때는 §3.2 ② 의 다른 이름 덤프 사본을 만들고
그 종료 코드와 파일을 확인한 **뒤에만**(§3.2 ② 의 "§3.3 으로 가는 조건") 실행한다 — 사본 없이 실행하면 손상된 데이터가 지워진다.
**볼륨째 사본이 유일한 사본일 때만**(다른 이름 덤프가 실패했거나 DB 서버가 뜨지 않을 때) **빈 대상은 §3.3 이 아니라 그 볼륨을 지워 만든다**(§3.2 ② — 볼륨 삭제는 볼륨째 사본이 있을 때만). 볼륨째 사본도 만들었지만 다른 이름 덤프가 §3.2 ② 의 "§3.3 으로 가는 조건"을 채우면 §3.3 으로 비워도 된다 — **미검증**. 볼륨째 복사의 완료 확인과
사고 중 볼륨을 지우는 명령은 이 문서에 없다(리허설 전용 손실 블록은 사고 중 쓰지 않는다) — **미검증**, 운영 환경에서 정한다. 일회용 대상(§3.1)에서 실행한 형태:

```bash
docker exec taskflow-restore-target sh -c 'exec mariadb -u"$MARIADB_USER" -p"$MARIADB_PASSWORD" -e "DROP DATABASE $MARIADB_DATABASE; CREATE DATABASE $MARIADB_DATABASE"'
```

- 기록(2026-11-10 06:39:08, 일회용 대상 — §3.1 복원 뒤 0 확인이 `35` 인 상태): **exit 0** → 0 확인 `0` → §3.1 의 복원 줄 다시 exit 0 → 다이제스트 = 원본(`diff` exit 0),
  DB 콜레이션 `utf8mb4_uca1400_ai_ci`(다시 만든 DB 는 서버 기본 — `taskflow.cnf`). 앱 계정(MariaDB 이미지가 그 DB 에 준 권한)으로 됐다.
- 풀스택·운영 DB 에서는 `docker exec taskflow-restore-target` 대신 `docker compose exec -T fullstack-db`(또는 운영 DB 의 클라이언트) — **그 형태는 미검증**(일회용 대상에서만 실행).

## 4. 복원 확인 (앱 기동 뒤)

```bash
python3 -I verify_restore.py http://localhost:8088 "$SEED_RESULT"   # 시드 계정으로 nginx 경유 로그인 → Task·댓글·첨부 다운로드 sha256
```

- 기록(2026-11-10 06:39:56, **exit 0** · 1 s — 출력 `evidence/c2/step-recovery.log`): `me_before_login_401` true(세션을 비운 결과) → 시드 소유자 로그인 → `me_after_login` true,
  Task 제목 `백업 대상 정리 — 한글·이모지 🧪`, 사용자 정의 필드 값 4, 댓글 스레드 1, 첨부 다운로드 3개 모두 `OK`(97·1,350·178 B — sha256 = 업로드한 바이트).
- `$SEED_RESULT` 는 시드 스크립트가 만든 **0600 임시 파일**(리허설용 일회 계정의 비밀번호가 들어 있다)이다 — 증거 디렉터리에 두지 않고, 리허설이 끝나면 지운다
  (2차 리허설: 정리 뒤 `rm -f` exit 0. 1차 리허설이 증거 디렉터리에 남긴 같은 파일도 함께 지웠다).
- 시드·확인 스크립트(`seed.py`·`verify_restore.py`·`db_digest.py`)는 **저장소 밖**(팩토리 증거 디렉터리 `runtime/reports/T-20261109-203817-a9ce/scripts/`)에 있다.
  저장소에 운영 도구로 넣을지는 후속 결정이다(이 카드는 문서만 바꾼다). 운영자는 같은 확인을 화면(로그인 → Task → 첨부 내려받기)으로 할 수 있다.

## 5. 비교 방법과 결과 (검증 기록)

**DB** — 테이블마다 `COUNT(*)` + 행 다이제스트(모든 열을 `|` 로 이은 SHA-256 — 숫자·시간·UUID 는 `CAST(… AS CHAR)`(소수·마이크로초 그대로),
문자열·바이너리는 `HEX()`, NULL 은 `~` — 의 앞 96비트를 32비트씩 `BIT_XOR`, 행 순서 무관 — testing-strategy §3.4.1 과 같은 방법)
+ 스키마 지문(`information_schema` 의 열 정의·문자셋·콜레이션·NULL·기본값, 인덱스, 제약, FK 규칙, 테이블 엔진·콜레이션, CHECK 의 SHA-256).
SELECT 만, 컨테이너 안 계정으로. 세션 두 테이블은 덤프에서 데이터를 뺐으므로(§2.1) 따로 본다 — 원본은 행이 있고 복원본은 0 이어야 한다.

| 비교(2차 리허설, 2026-11-10) | 결과 |
|---|---|
| 원본 `taskflow_fullstack` ↔ 일회용 대상 `taskflow_restore`(§3.1) | **35 테이블 — 세션 두 테이블 밖 33 테이블의 수·다이제스트 같음, 스키마 지문 `eff184f7e394…` 같음**(`diff` exit 0). 세션: 원본 3 · 3 → 대상 0 · 0. 원본 86행 = 대상 80행 + 세션 6행. 루틴·트리거·이벤트 0·0·0, DB 콜레이션 `utf8mb4_uca1400_ai_ci` |
| 0 테이블 확인(§3.1·§3.2 ④·§3.3) | 빈 대상 `0` · 복원한 대상 `35`(비어 있지 않음을 잡는다) · `DROP`/`CREATE` 뒤 `0` · 복구 ③ 뒤 `0` |
| 음성 대조 — 일회용 대상에서 `tasks` 한 행의 제목을 바꾼 뒤 | `tasks 3 …` 줄만 달라짐(`diff` exit 1) — 비교가 변경을 잡는다 |
| `DROP`/`CREATE DATABASE` 뒤 다시 복원(§3.3) | 같음(`diff` exit 0), 세션 0 · 0 |
| 원본 ↔ 복구한 풀스택 `taskflow_fullstack`(§3.2 ⑤ 직후) | 같음(`diff` exit 0), 세션 0 · 0 |
| 콜레이션 표본(1차 리허설에서 조회 — 2차는 스키마 지문이 같음) | `users.email`·`password_hash`·`locale`·`time_zone` = `utf8mb4_nopad_bin`, `display_name` = `utf8mb4_uca1400_ai_ci`(D-035·D-041 그대로) |

행이 있던 테이블(원본 = 복원, 2차): `users` 2 · `workspaces` 3(개인 2 + 팀 1) · `workspace_members` 4 · `projects` 3 · `project_members` 4 · `project_settings` 3 ·
`workflow_statuses` 12 · `custom_field_definitions` 4 · `custom_field_options` 3 · `tasks` 3 · `task_field_{text,number,date,option}_values` 각 3 ·
`task_activities` 6 · `task_comments` 2 · `attachments` 3 · `notifications` 4 · `audit_logs` 3 · `flyway_schema_history` 9 = 80행. 원본에만: `SPRING_SESSION` 3 · `SPRING_SESSION_ATTRIBUTES` 3.
나머지 13 테이블은 0행(마일스톤·의존성·팀·참여자·불리언/일시/다중 선택/사용자 필드 값·워크플로 전이·뷰·재설정 토큰).

**첨부** — `find -printf "%M %U:%G %p"`(권한·소유·경로) + `sha256sum`(파일마다):

| 비교 | 결과 |
|---|---|
| 원본 볼륨 ↔ 일회용 tmpfs 에 푼 것(§3.1 — 표준 입력) | 디렉터리·파일 목록·권한·소유·sha256 모두 같음(`diff` exit 0) |
| 원본 볼륨 ↔ 복구한 볼륨(§3.2 ⑦ — 표준 입력) | 같음(`diff` exit 0) — 소유 `10001:10001`, 디렉터리 0750/0700, 파일 0600 |
| 업로드한 바이트(시드가 계산) ↔ 볼륨의 파일 ↔ 복구 뒤 API 다운로드 | 3개 모두 같음: `a0ccb9ae…`(97 B PNG) · `4d06a27c…`(1,350 B 텍스트) · `f6aebc5a…`(178 B PNG, 댓글 첨부) |

**시드**(복원할 데이터): 공개 API(nginx `http://localhost:8088`)로 만들었다 — 가입 2(소유자·구성원, 운영 한도 register-ip 10/시간 안), 팀 워크스페이스 1 + 구성원,
프로젝트 1 + 구성원, 사용자 정의 필드 4(TEXT·NUMBER·DATE·SINGLE_SELECT 옵션 3), Task 3(한글·이모지·따옴표·백슬래시·`0.000000001` 같은 소수 포함),
댓글 2(답글 1), 첨부 3(Task 2·댓글 1), 소유자 재로그인 1. 기록 2026-11-10 06:04:40 exit 0 · 1 s(계정 비밀번호는 0600 임시 파일에만 — §4). E2E 레이트 리밋 완화 파일(`compose.e2e.yml`)은 쓰지 않았다.

## 6. 개발 DB·개발 스택 무변경 증거

- 개발 DB 에는 어떤 쿼리도 보내지 않았다(SELECT 포함). 풀스택 프로필은 서버·볼륨째 분리된 `fullstack-db` 를 쓴다.
- 개발 `taskflow-mariadb-1` `069f396b217a…` · `taskflow-mailpit-1` `2b7ed43328fc…` — id·`StartedAt`(2026-10-31T10:06:31Z)·`healthy`·설정 해시 라벨(`b068eb4e…`·`cfc8fa7f…`
  = main 기준 렌더링)이 기준선(2026-11-09 23:11:04)·풀스택 기동 뒤(06:04)·복구 뒤(06:39:56)·정리 뒤(06:42:29) 모두 같다. 볼륨 `taskflow-mariadb-data`(생성 2026-10-24) 그대로.
- 정리(installation §6 의 내리기 두 줄 + 볼륨 삭제 줄 — 모두 exit 0) 뒤:
  - `docker volume ls -q -f dangling=true` = 기준선 = 기동 직후 스냅숏(`diff` exit 0 둘) — 리허설이 남긴 익명 볼륨 0. 기존 dangling 볼륨(D-101 의 `b0fba58c…`·`b7e52614…`·`210b984f…`·`750b2222…` 포함)은 건드리지 않았다.
  - `docker network ls` = 기준선(`diff` exit 0).
  - `docker volume ls -q` = 기동 직후 스냅숏에서 `taskflow-fullstack-*` 넷을 뺀 것(`diff` exit 0). 23:11 기준선과는 한 줄 다르다(`diff` exit 1): 기준선에 있던 볼륨
    `aadb5418…` 이 06:04 스냅숏(이 리허설이 아무것도 만들기 전)에 이미 없었다 — 다른 세션의 볼륨이고 이 리허설은 건드리지 않았다(그 사이 다른 세션의 Testcontainers 가 돌았다).
  - 컨테이너 이름·id = 기동 직후 스냅숏에서 풀스택 넷을 뺀 것(`diff` exit 0). `taskflow-restore-target`·`taskflow-api-run-*` 0개, 8088 듣는 프로세스 0.
- 남은 것: 이미지 `taskflow-api:local`·`taskflow-web:local` 이 `--build` 로 새 id 가 됐다(api `5f9a03fcd784`·web `997b138ce34e` — installation §3). 2차 리허설 백업(`evidence/c2/backup/`)은 팩토리 증거 디렉터리에만 있다(저장소 밖, 디렉터리 0700 · 파일 0600 — §2.1·§2.2 기록).
  1차 리허설 백업 파일(`evidence/backup/` — `umask 077` 전에 0755/0644 로 받았고 세션 행이 든 덤프, §2.1): Queen 이 2026-11-10 권한을 제한했다(0700/0600).

## 7. 검증하지 않은 것 · 결정 대기

| 항목 | 상태 | 확인해야 할 것 |
|---|---|---|
| 백업 주기·보존 기간·보관 위치(오프호스트) | **결정 대기**(사용자) · 미검증 | 하루 몇 번, 며칠치, 어느 저장소(다른 호스트·객체 저장소), 복원 연습 주기 |
| 백업 파일 암호화·키 관리 | 미검증 | 덤프에 비밀번호 해시·개인정보, tar 에 올린 파일 — 저장 시 암호화, 키 관리. 지금 명령이 보장하는 것은 파일 0600·디렉터리 0700(§2)뿐 |
| Linux 호스트(Docker Engine)에서 같은 명령 | 미검증 | stdin/stdout tar(§2.2·§3.2 ⑦)는 호스트 디렉터리 uid 와 무관하게 설계했지만 Docker Desktop 에서만 실행했다 |
| 손상본 보존(§3.2 ②) | 미검증 | 다른 이름 덤프·tar 블록(§3.2 ②) 실행, 손상된 DB 에서 덤프가 끝까지 되는지, 볼륨 복사·스냅숏 방법과 시간, ① 때 DB 가 멈춰 있던 경우 ③ 전의 볼륨째 사본 |
| 시점 복구(binlog) | 미검증 · 설정 없음 | `log_bin` 을 켜지 않았다 — 지금은 마지막 덤프 시점까지만 되돌린다 |
| 큰 데이터의 덤프·복원 시간 | 미검증 | 리허설 데이터는 수십 행·수십 KB. 대표 규모 시드(`database/seed/`, Task 2만)로 다시 잴 것 |
| 운영 DB(관리형 등)에서의 같은 절차 | 미검증 | 관리형 DB 면 앱 계정 권한(`LOCK TABLES`·`EVENT`·`TRIGGER`·`DROP`/`CREATE DATABASE`)과 스냅숏 기능 |
| 운영 CA 로 TLS 를 켠 DB 에 원격 복원 | 미검증 | 복원은 서버 안 소켓으로 했다. 원격 클라이언트로 복원하면 `--ssl-verify-server-cert` + CA |
| api 를 멈추지 않고 받은 백업의 DB↔파일 경계 | 미검증 | §1 순서 — 업로드·삭제가 동시에 일어날 때의 차이 |
| 오래된 클라이언트로 복원 | 미검증 | 덤프 첫 줄 sandbox 주석(§2.1) |
