# TaskFlow 백업·복구 (P8-T17)

무엇을 백업하고, 어떻게 덤프·복원하고, 복원이 맞는지 어떻게 확인하는지. 설치는 [`installation.md`](installation.md), 운영은 [`operations.md`](operations.md).

> **표기 규칙** — 명령 블록 아래에 실행 기록(종료 코드·짧은 결과)을 둔다. 기록이 없으면 **미검증** 과 이유를 적는다.
> 아래 기록은 이 머신(macOS 27.2 arm64, **Docker Desktop** 29.5.2 / Compose v5.1.3)의 **compose 풀스택 프로필**(DB `taskflow_fullstack`)에서 실제로 실행한
> **복구 리허설**이다(P8-T17 작업자, worktree `jf/T-20261109-203817-a9ce`, base `b874d10`). 1차 리허설(2026-11-09 20:42~21:06 KST)의 리뷰 뒤
> 명령을 고쳤다(권한·세션 제외·stdin/stdout tar·0 테이블 확인·리허설 블록 분리). **고친 명령은 2차 리허설에서 글자 그대로 실행한다 — ⏳ 표시는 그 기록 대기(아직 미검증)**.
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

- 기록: ⏳ 2차 리허설 기록 대기.
- 옵션 — 추측이 아니라 결과로 확인한 것:
  - `--ignore-table-data=<DB>.<테이블>`: 그 테이블의 `CREATE TABLE` 은 쓰고 행은 쓰지 않는다(mariadb:12.3 의 `mariadb-dump --help` 에 있는 옵션 — 2026-11-09 확인). ⏳ 기록 대기.
  - `--single-transaction`: InnoDB 일관 스냅숏으로 읽는다(덤프 중 테이블 잠금 없음 — 35 테이블 모두 InnoDB). ⏳ 기록 대기(덤프 안의 `LOCK TABLES … WRITE`·`UNLOCK TABLES` 수).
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

- 기록: ⏳ 2차 리허설 기록 대기.
- tar 는 컨테이너 안에서 표준 출력으로 쓰고, 파일은 **호스트 셸이 만든다** — 그래서 위의 `umask 077`(0600)과 운영자 소유를 따른다. 컨테이너가 호스트 디렉터리에 쓰지 않으므로
  호스트 디렉터리 권한·uid 10001 과 상관없다(1차 리허설의 바인드 마운트 방식은 Linux 에서 uid 10001 이 호스트 디렉터리에 못 쓸 수 있어 바꿨다).
- api 이미지를 쓰는 이유: 첨부 파일의 소유자(10001)로 그대로 돌아(이미지 `USER 10001`) root 없이 읽고, `VOLUME` 선언이 없어 익명 볼륨이 생기지 않는다.
  (`mariadb` 이미지로 돌리면 `VOLUME /var/lib/mysql` 때문에 익명 볼륨이 생긴다 — `--tmpfs /var/lib/mysql` 이 필요하다, testing-strategy §3.4.1.)

## 3. 복원

**3.1** = 서비스와 떨어진 일회용 대상에 복원해 백업이 쓸 만한지 확인(정기 점검용), **3.2** = 데이터를 잃은 풀스택에 복원하고 api 를 다시 띄우는 실제 복구,
**3.3** = 비어 있지 않은 대상을 비우는 방법. 복원 명령도 `$BACKUP_DIR` 을 쓴다.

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

- 기록: ⏳ 2차 리허설 기록 대기.
- 대기 줄은 60번(약 60 s)에서 멈춘다 — `--rm` 대상이 기동 중 끝나면(`docker exec` 이 계속 실패) 끝없이 돌지 않는다. 메시지가 나오면 다음 줄로 넘어가지 않는다.
- 대상은 서버째 다른 컨테이너·네트워크 없음(`--network none`)·DB 이름도 다르다(`taskflow_restore`) — 개발 서버·풀스택 서버와 섞일 수 없다. 데이터는 tmpfs 라 남지 않는다.
- 첨부는 같은 방식으로 tmpfs 에 풀어 확인한다(tar 는 표준 입력으로):

```bash
docker run --rm -i --network none --tmpfs /restore:rw,mode=1777,size=64m --entrypoint sh "taskflow-api:${TASKFLOW_IMAGE_TAG:-local}" -c \
  'mkdir /restore/attachments && tar -C /restore/attachments -xpf - && cd /restore/attachments &&
   find . -printf "%M %U:%G %p\n" | sort -k3 && find . -type f -print0 | sort -z | xargs -0 sha256sum' < "$BACKUP_DIR/attachments.tar"
docker stop taskflow-restore-target                                   # --rm 이라 컨테이너도 지워진다(tmpfs 라 데이터도 남지 않는다)
```

- 기록: ⏳ 2차 리허설 기록 대기.
- tmpfs 루트에 바로 풀면(`tar -C /restore`) **exit 2**(`Cannot change mode to rwxr-x---` — 비루트가 root 소유 tmpfs 루트의 권한을 못 바꿈, 1차 리허설) → 하위 디렉터리에 푼다.

### 3.2 서비스 복구 — 데이터를 잃은 풀스택에 복원하고 api 다시 기동

원칙: **쓰기를 먼저 멈추고, 남은(손상된) 데이터는 복원이 확인될 때까지 지우지 않으며, 빈 대상에만 복원한다.**

```bash
# ① 쓰기 멈춤 — api·web 을 먼저 멈춘다(복원하는 동안 api 가 쓰면 — 요청·세션·마감 알림 작업 — 복원본과 섞인다)
docker compose --profile fullstack stop web api
# ② 남은 데이터 보존 — 손상된 볼륨·데이터베이스를 지우지 않는다. 복원과 §4 확인이 끝날 때까지 그대로 두거나 복사해 둔다(아래 설명)
# ③ DB 서버만 기동 — DB 볼륨을 잃었으면 compose 가 빈 볼륨을 새로 만들고 MariaDB 이미지가 빈 데이터베이스·계정을 만든다
docker compose --profile fullstack up -d --wait fullstack-db
# ④ 대상이 비었는지 — 0 이 아니면 여기서 멈춘다(덤프는 같은 이름 테이블을 경고 없이 바꾼다 — §2.1). 비우는 방법은 §3.3
docker compose exec -T fullstack-db sh -c 'exec mariadb -u"$MARIADB_USER" -p"$MARIADB_PASSWORD" -N \
  -e "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE()" "$MARIADB_DATABASE"'
# ⑤ 덤프 복원
docker compose exec -T fullstack-db sh -c 'exec mariadb -u"$MARIADB_USER" -p"$MARIADB_PASSWORD" "$MARIADB_DATABASE"' < "$BACKUP_DIR/taskflow-db.sql"
# ⑥ 세션 비우기 — 덤프에 세션 행이 없으므로 0행이어야 한다(세션을 넣었던 예전 덤프로 복원할 때를 위한 안전 줄)
docker compose exec -T fullstack-db sh -c 'exec mariadb -u"$MARIADB_USER" -p"$MARIADB_PASSWORD" "$MARIADB_DATABASE" -e "DELETE FROM SPRING_SESSION"'
# ⑦ 첨부 복원 — api 서비스 정의(볼륨·사용자 10001)를 쓰는 일회용 컨테이너에 tar 를 표준 입력으로
docker compose --profile fullstack run --rm -T --no-deps --entrypoint tar api -C /var/lib/taskflow/attachments -xpf - < "$BACKUP_DIR/attachments.tar"
# ⑧ api·web 기동 → Flyway 가 복원된 이력을 확인만 한다 → §4 확인
docker compose --profile fullstack up -d --wait fullstack-db api web
```

- 기록: ⏳ 2차 리허설 기록 대기.
- ② **보존**: DB 볼륨이 남아 있지만 손상됐다면 그것을 지워 "빈 대상"을 만들지 말고, 먼저 복사(호스트 디스크 스냅숏·볼륨 복사)해 두거나 그 볼륨은 그대로 둔 채 §3.3 으로
  빈 데이터베이스를 만든다. 첨부 볼륨도 같다 — ⑦ 은 같은 이름 파일을 덮어쓰고 tar 에 없는 파일은 남긴다. 손상본은 §4 확인이 끝난 뒤에만 지운다.
  **보존 단계는 미검증**(리허설은 손실을 볼륨 삭제로 만들어 보존할 손상본이 없었다 — 볼륨 복사 방법·시간은 운영 환경에서 잴 것).
- ③ 에서 api 를 같이 띄우지 않는 이유: api 가 먼저 뜨면 Flyway 가 빈 DB 에 V1~V9 를 만들어 ④ 의 0 확인이 깨지고, 복원 전후로 api 의 쓰기가 섞인다.
- ⑦ 의 `docker compose run` 은 서비스의 네트워크에도 붙지만 `--no-deps` 라 다른 서비스를 건드리지 않는다.
- 운영(풀스택이 아닌 배포)에서는 같은 순서를 운영 정의로 바꿔 쓴다: 쓰기 멈춤 → 보존 → DB 만 기동 → 0 확인 → 복원 → 세션 비우기 → 첨부 복원 → api 기동 → §4 확인. **운영 호스트에서는 미검증**.

**리허설 전용 — 손실 만들기.** ⚠ **사고 중·운영에서는 절대 실행하지 않는다** — 남은 DB·첨부 데이터를 지운다. 리허설은 ① 뒤에 이 블록으로 손실을 만들고 ③ 부터 이어 갔다.

```bash
docker compose --profile fullstack rm --stop --force -v web api fullstack-db fullstack-db-tls
docker volume rm taskflow-fullstack-mariadb-data taskflow-fullstack-attachments
```

- 기록: ⏳ 2차 리허설 기록 대기. TLS 볼륨은 남겨 인증서를 재사용했다.

### 3.3 비어 있지 않은 대상 비우기 — `DROP DATABASE` · `CREATE DATABASE`

④ 가 0 이 아닐 때(손상된 DB 가 남아 있을 때, 업그레이드 되돌리기 — operations §10) 데이터베이스를 지우고 같은 이름으로 다시 만든다. **② 의 보존을 먼저 한다.**
일회용 대상(§3.1)에서 실행한 형태:

```bash
docker exec taskflow-restore-target sh -c 'exec mariadb -u"$MARIADB_USER" -p"$MARIADB_PASSWORD" -e "DROP DATABASE $MARIADB_DATABASE; CREATE DATABASE $MARIADB_DATABASE"'
```

- 기록: ⏳ 2차 리허설 기록 대기.
- 풀스택·운영 DB 에서는 `docker exec taskflow-restore-target` 대신 `docker compose exec -T fullstack-db`(또는 운영 DB 의 클라이언트) — **그 형태는 미검증**(일회용 대상에서만 실행).

## 4. 복원 확인 (앱 기동 뒤)

```bash
python3 -I verify_restore.py http://localhost:8088 "$SEED_RESULT"   # 시드 계정으로 nginx 경유 로그인 → Task·댓글·첨부 다운로드 sha256
```

- 기록: ⏳ 2차 리허설 기록 대기.
- `$SEED_RESULT` 는 시드 스크립트가 만든 **0600 임시 파일**(리허설용 일회 계정의 비밀번호가 들어 있다)이다 — 증거 디렉터리에 두지 않고, 리허설이 끝나면 지운다.
- 시드·확인 스크립트(`seed.py`·`verify_restore.py`·`db_digest.py`)는 **저장소 밖**(팩토리 증거 디렉터리 `runtime/reports/T-20261109-203817-a9ce/scripts/`)에 있다.
  저장소에 운영 도구로 넣을지는 후속 결정이다(이 카드는 문서만 바꾼다). 운영자는 같은 확인을 화면(로그인 → Task → 첨부 내려받기)으로 할 수 있다.

## 5. 비교 방법과 결과 (검증 기록)

**DB** — 테이블마다 `COUNT(*)` + 행 다이제스트(모든 열을 `|` 로 이은 SHA-256 — 숫자·시간·UUID 는 `CAST(… AS CHAR)`(소수·마이크로초 그대로),
문자열·바이너리는 `HEX()`, NULL 은 `~` — 의 앞 96비트를 32비트씩 `BIT_XOR`, 행 순서 무관 — testing-strategy §3.4.1 과 같은 방법)
+ 스키마 지문(`information_schema` 의 열 정의·문자셋·콜레이션·NULL·기본값, 인덱스, 제약, FK 규칙, 테이블 엔진·콜레이션, CHECK 의 SHA-256).
SELECT 만, 컨테이너 안 계정으로.

⏳ 2차 리허설 기록 대기.

## 6. 개발 DB·개발 스택 무변경 증거

⏳ 2차 리허설 기록 대기.

## 7. 검증하지 않은 것 · 결정 대기

| 항목 | 상태 | 확인해야 할 것 |
|---|---|---|
| 백업 주기·보존 기간·보관 위치(오프호스트) | **결정 대기**(사용자) · 미검증 | 하루 몇 번, 며칠치, 어느 저장소(다른 호스트·객체 저장소), 복원 연습 주기 |
| 백업 파일 암호화·키 관리 | 미검증 | 덤프에 비밀번호 해시·개인정보, tar 에 올린 파일 — 저장 시 암호화, 키 관리. 지금 명령이 보장하는 것은 파일 0600·디렉터리 0700(§2)뿐 |
| Linux 호스트(Docker Engine)에서 같은 명령 | 미검증 | stdin/stdout tar(§2.2·§3.2 ⑦)는 호스트 디렉터리 uid 와 무관하게 설계했지만 Docker Desktop 에서만 실행했다 |
| 손상본 보존(§3.2 ②) | 미검증 | 볼륨 복사·스냅숏 방법과 시간 |
| 시점 복구(binlog) | 미검증 · 설정 없음 | `log_bin` 을 켜지 않았다 — 지금은 마지막 덤프 시점까지만 되돌린다 |
| 큰 데이터의 덤프·복원 시간 | 미검증 | 리허설 데이터는 수십 행·수십 KB. 대표 규모 시드(`database/seed/`, Task 2만)로 다시 잴 것 |
| 운영 DB(관리형 등)에서의 같은 절차 | 미검증 | 관리형 DB 면 앱 계정 권한(`LOCK TABLES`·`EVENT`·`TRIGGER`·`DROP`/`CREATE DATABASE`)과 스냅숏 기능 |
| 운영 CA 로 TLS 를 켠 DB 에 원격 복원 | 미검증 | 복원은 서버 안 소켓으로 했다. 원격 클라이언트로 복원하면 `--ssl-verify-server-cert` + CA |
| api 를 멈추지 않고 받은 백업의 DB↔파일 경계 | 미검증 | §1 순서 — 업로드·삭제가 동시에 일어날 때의 차이 |
| 오래된 클라이언트로 복원 | 미검증 | 덤프 첫 줄 sandbox 주석(§2.1) |
