# TaskFlow 운영 안내 (P8-T17)

기동·중지·상태, 로그, DB TLS, 레이트 리밋, 신뢰 프록시, 첨부 저장소, 마감 알림 작업, 세션, 업그레이드, 알려진 한계.
설치는 [`installation.md`](installation.md), 백업·복구는 [`backup-recovery.md`](backup-recovery.md).

> **표기 규칙** — 명령 블록 아래에 실행 기록을 둔다. 기록이 없으면 **미검증**. 결정이 필요한 것은 **결정 대기**.
> 기록은 2026-11-09 20:43~21:06 KST compose 풀스택 프로필(이 머신 — macOS 27.2 arm64, Docker Desktop 29.5.2 / Compose v5.1.3, worktree
> `jf/T-20261109-203817-a9ce` 에서 서비스 이름을 적은 형태 — installation §3)과, 출처를 적은 앞선 카드 기록(D-101 = Queen 의 main 재실행)이다.
> 운영 서버(Linux)·HTTPS 앞단·실제 SMTP·운영 CA 에서는 아무것도 실행하지 않았다.

## 1. 기동 · 중지 · 상태

| 하려는 것 | 명령(main 체크아웃 루트) | 상태 |
|---|---|---|
| 기동(처음·다시) | `docker compose --profile fullstack up -d --wait --build` | 검증됨 — D-101(Queen main, exit 0 · 13 s). worktree 형태(서비스 이름 명시)로 이 카드에서 exit 0 · 13 s / 기존 볼륨 재기동 exit 0 · 7 s |
| 상태 | `docker compose --profile fullstack ps` | 검증됨 — `(healthy)` 3개(api·fullstack-db·web). `fullstack-db-tls` 는 한 번 돌고 Exited(0) 가 정상 |
| 내리기 | `docker compose --profile fullstack rm --stop --force -v web api fullstack-db fullstack-db-tls` | 검증됨 — exit 0(installation §6) |
| api 만 재시작 | `docker compose --profile fullstack restart api` | **미검증**(실행하지 않음). 설정을 바꾼 재시작은 `up -d --wait …` 로 컨테이너를 다시 만든다(검증된 형태) |

- 헬스 체크: `fullstack-db` = 이미지의 `healthcheck.sh --connect --innodb_initialized`, `api` = 컨테이너 안 `/actuator/health`(DB 포함 — D-033, `UP` 일 때만),
  `web` = nginx `/healthz`. `depends_on: service_healthy` 로 DB → api → web 순서로만 뜬다(기록: `up` 출력의 Healthy 순서).
- **nginx 로 바깥에 열리는 것**: SPA(`/`·`/assets/`), `/api/`(→ api:8090), `/healthz`. **열리지 않는 것**: `/actuator/**`(nginx 가 404 — 기록 2026-11-09 `GET /actuator/health` → 404),
  api 포트 8090(호스트에 게시하지 않음 — `docker compose port api 8090` → `invalid IP:0`, `PortBindings {}`, 호스트 `curl 127.0.0.1:8090` exit 7).
  바깥 감시는 `/healthz`(nginx 만 확인)와 컨테이너 헬스 상태로 한다 — api·DB 까지 보는 바깥 헬스 경로는 없다(필요하면 후속 카드).
- ⚠ **`docker compose down` 금지** — 프로필과 상관없이 개발 `mariadb`·`mailpit` 컨테이너까지 지운다. ⚠ git worktree 에서는 서비스 이름을 적는다(installation §3).

## 2. 로그

```bash
docker compose logs --no-log-prefix api | grep -iE 'due-reminder'      # api: 이벤트마다 JSON 한 줄(prod)
docker compose logs --no-log-prefix web | grep -m1 'GET /api'          # nginx: access log(taskflow_combined = combined + 줄 끝 $request_id — §11) stdout, error log stderr
docker inspect -f '{{.Name}} {{.HostConfig.LogConfig.Type}} {{.HostConfig.LogConfig.Config}}' taskflow-api-1 taskflow-web-1 taskflow-fullstack-db-1
```

- 기록(20:48, exit 0): api 로그 35줄 중 34줄이 JSON(ECS — Boot 4.1.2 `StructuredLogEncoder`, P8-T05·D-098). 최상위 필드
  `@timestamp`·`ecs`·`log`(`level`·`logger`)·`message`·`process`·`service` + 요청 중이면 `traceId`. 수준 INFO 31 · WARN 3
  (Flyway `Using MariaDB 12.3 which is newer than the version Flyway has been verified with` 1, 신규 설치 때 `Name 'SPRING_SESSION…_PK' ignored for PRIMARY key` 2 — 알려진 무해 경고).
  그때 JSON 이 아닌 한 줄 = 첫 줄 `NOTE: Picked up JDK_JAVA_OPTIONS: …`(java 런처 — 이미지가 JVM 옵션을 `JDK_JAVA_OPTIONS` 로 주었다).
  **P8-FIX-B5 ⑦ 뒤**: JVM 옵션은 인자 파일 `/opt/taskflow/jvm.options`(`-XX:MaxRAMPercentage=75.0`·`-XX:+ExitOnOutOfMemoryError`)에 있고
  진입점이 `java @/opt/taskflow/jvm.options -jar …` 로 읽어 런처가 아무것도 알리지 않는다 — Queen 재기동 기록(2026-11-10, main `593ad15`, 신규 설치,
  `up -d --wait --build` exit 0 · 30 s): api 로그 33줄 **모두 JSON**(INFO 30 · WARN 3), 첫 줄 = `{"@timestamp":…,"log":{"level":"INFO","logger":"com.taskflow.TaskflowApplication"}…`.
  옵션을 바꾸는 법(Dockerfile 머리 주석): ① 파일째 읽기 전용 바인드(`-v /경로/jvm.options:/opt/taskflow/jvm.options:ro`) ② 더하기만은 `JDK_JAVA_OPTIONS` 도 되지만
  NOTE 줄이 다시 생기고 같은 옵션은 인자 파일이 이긴다 ③ `--entrypoint`(그때는 `/__cacert_entrypoint.sh` 를 앞에). `USE_SYSTEM_CA_CERTS` 를 켜면 기반 이미지의
  안내 줄·`Picked up JAVA_TOOL_OPTIONS` 가 앞에 생긴다 → 그런 설정이라면 **수집기는 JSON 이 아닌 줄을 버리거나 평문으로 받게 한다**.
  마감 알림 줄 예: `due-reminder run <id>: 34 ms, chunks=0, candidates=0, created=0, failedChunks=0`.
  nginx access 줄의 클라이언트 주소는 Docker Desktop 에서 게이트웨이 `172.30.0.1`(§6).
- 로그 드라이버: 세 컨테이너 모두 `json-file` · `max-size 10m` · `max-file 3`(compose `x-logging` — 컨테이너마다 최대 약 30 MB, 재생성하면 지워진다).
- **남기지 않는 것**(CLAUDE.md §5, D-098 확인): 비밀번호·재설정 토큰/링크·세션 ID·세션/CSRF 쿠키·파일 내용. 이번 로그에서 `password` 가 들어간 줄은 하나 —
  Flyway 의 JDBC URL 이고 `password=********` 로 가려져 있다. 첨부는 저장 키만 남는다(파일명·내용 없음 — ADR-008 §6).
- 수준: 운영 루트 INFO(`application-prod.yml`). DEBUG 로 올리지 않는다(거부된 입력값·요청 세부가 남을 수 있다 — D-080). `logging.file.*`·`LOGGING_STRUCTURED_FORMAT_*` 는 효과가 없다(stdout 만 — D-098).
- CR/LF 를 넣은 입력은 JSON 문자열 안에서 이스케이프된다 — 줄 위조 불가(D-098, 이 카드에서 다시 시험하지 않음).
- **보존 기간: 결정 대기**(사용자 — D-098 "보존 기간은 사용자 결정"). 수집·중앙 보관(어디로, 며칠, 누가 볼 수 있는지)도 실행 환경에서 정한다 — **미검증**.
  지금 확정된 것은 위의 회전(json-file 10m × 3)뿐이고, 이것은 보존 정책이 아니라 디스크 보호다.

## 3. 상태 확인용 DB 조회 (SELECT 만)

```bash
docker compose exec -T fullstack-db sh -c 'mariadb -u"$MARIADB_USER" -p"$MARIADB_PASSWORD" "$MARIADB_DATABASE" -N -e "SELECT version, success FROM flyway_schema_history ORDER BY installed_rank"'
```

- 기록: installation §3.2(9행 모두 성공). 비밀번호는 컨테이너 환경 변수로만 쓴다. 쓰기 쿼리는 백업·복구 절차(backup-recovery §3) 밖에서 하지 않는다.

## 4. DB 연결 TLS (D-096)

api 는 prod 에서 `sslMode=verify-full` + `serverSslCert=TASKFLOW_DB_SSL_CA` + `fallbackToSystemTrustStore=false` 로만 연결한다 — 서버 인증서가 그 CA 로
서명됐고 이름이 `TASKFLOW_DB_HOST` 와 같아야 하며, 아니면 Flyway 가 연결하지 못해 **기동하지 않는다**. DB 는 `--require-secure-transport=ON`(평문 TCP 거부).

```bash
docker compose exec -T fullstack-db sh -c 'mariadb -u"$MARIADB_USER" -p"$MARIADB_PASSWORD" -N -e "SELECT @@ssl_cert, @@require_secure_transport; SHOW GLOBAL STATUS LIKE \"Ssl_accepts\";"'
docker compose exec -T fullstack-db sh -c 'mariadb -h 127.0.0.1 --protocol tcp --skip-ssl -u"$MARIADB_USER" -p"$MARIADB_PASSWORD" -e "SELECT 1"'   # 평문 → 거부되어야 한다
docker run --rm --network none --tmpfs /var/lib/mysql -v taskflow-fullstack-db-ca:/ca:ro --entrypoint sh mariadb:12.3 -c 'openssl x509 -in /ca/ca.pem -noout -subject -enddate'
```

- 기록(20:48): `/run/taskflow-tls/server-cert.pem` · `1` · `Ssl_accepts 16`(exit 0). 평문 TCP → `ERROR 3159 (08004): Connections using insecure transport are prohibited`.
  CA `subject=CN = TaskFlow fullstack local-only DB CA 20261109T114314Z`, `notAfter=Feb 11 11:43:14 2029 GMT`.
  (셋째 줄은 이 카드에서 `--tmpfs` 를 이미지 이름 **뒤에** 잘못 둔 채 실행됐다 — 출력은 같고, 그때 생긴 익명 볼륨은 `--rm` 으로 지워졌다(정리 뒤 dangling 목록 = 기준선).
  위 명령은 올바른 순서로 고친 것이고 그 형태로는 실행하지 않았다 — 미검증.)
- 앞선 기록(이 카드에서 다시 하지 않음): api 를 시스템 CA 묶음으로 띄우면 exit 1 `PKIX path building failed` — P8-T15 작업자 기록 + Queen main 재실행(D-101, 2026-11-09).
  호스트를 IP 로 주면 exit 1 `SSL hostname verification failed` — **P8-T15 작업자 기록**(testing-strategy §3.4.1, 2026-11-08 — Queen 재실행은 이 음성 기동을 다시 하지 않았다).
- **풀스택 CA**: `fullstack-db-tls` 가 기동마다 확인해 쓸 만한 인증서(서명·이름·키 쌍·30일 넘게 남음)가 있으면 재사용하고, 없으면 일회용 CA 로 새로 서명한다
  (CA 개인 키는 남기지 않는다 — tmpfs `/tmp` 에서만). 기록: 복구 연습의 재기동은 인증서를 재사용했다(backup-recovery §3.2 ③).
  **다시 만들기**: 내린 뒤 `docker volume rm taskflow-fullstack-db-tls taskflow-fullstack-db-ca` → 다음 `up` 이 새 CA·인증서를 만든다(정리 기록 installation §6 + D-101 의 "매번 새 CA").
- **운영 CA 교체 절차: 미검증**(이 저장소에 운영 CA·PKI 가 없다). 확인해야 할 순서(제안): ① 새 CA 를 옛 CA 뒤에 이어 붙인 파일을 `TASKFLOW_DB_SSL_CA` 로 마운트하고 api 재기동
  (env 예시가 말하는 "옛+새 이어 붙이기") → ② DB 서버 인증서를 새 CA 가 서명한 것으로 바꾸고 DB 재시작 → ③ api 가 새 인증서로 붙는지 확인 → ④ 옛 CA 를 빼고 api 재기동.
  각 단계에서 api 가 실제로 붙는지(`information_schema.PROCESSLIST`·`Ssl_accepts`)와 실패 시 되돌리기를 운영 환경에서 시험해야 한다.
- `TASKFLOW_DB_SSL_MODE` 는 검증 모드(`verify-full`·`verify-ca` 와 드라이버 별칭)만 받는다 — 그 밖의 값이면 기동을 거부한다(**D-097 = A**, P8-FIX-B2 ⑤ — D-112). 운영은 `verify-full`. JDBC URL 에 그대로 들어가는 DB 변수도 기동에서 모양을 본다(P8-FIX-B11 — D-113): `TASKFLOW_DB_HOST` 는 호스트 이름·IPv4(ASCII 글자·숫자·`-`·`.` — `_`·끝의 `.` 는 안 된다)나 대괄호 IPv6 리터럴(영역 ID `%…` 안 됨), `TASKFLOW_DB_PORT` 는 1~65535 숫자, `TASKFLOW_DB_NAME`·`TASKFLOW_DB_SSL_CA` 는 `&`·`?`·`#`·`;` 없이 — 아니면 변수 이름을 대고 기동 거부(값은 적지 않는다). 옵션 덧붙이기(`&sslMode=…`)·주소별 `sslMode`(`address=(…)`)로 TLS 검사를 비켜 가는 길을 닫는다. **남은 위험(D-112)**: `SPRING_DATASOURCE_URL` 등으로 JDBC URL 을 통째로 바꾸면 이 검사들을 거치지 않는다 — 운영에서 하지 않는다.

## 5. 레이트 리밋 (D-047 — 현재 값)

`application.yml` 의 `taskflow.rate-limit.*`(운영 기본값 — prod·풀스택이 그대로 쓴다):

| 키 | 한도 / 창 | 무엇을 센다 |
|---|---|---|
| `login-ip` | 20 / 10분 | 클라이언트 IP 의 로그인 시도 |
| `login-account` | 5 / 15분 | 계정(정규화한 이메일)별 로그인 시도 |
| `register-ip` | 10 / 1시간 | 클라이언트 IP 의 가입 |
| `reset-ip` · `reset-account` | 10 / 1시간 · 3 / 1시간 | 비밀번호 재설정 요청(IP · 계정) |
| `password-change-account` | 5 / 15분 | 비밀번호 변경(사용자) |
| `member-add-actor` | 30 / 10분 | 구성원 추가(행위자) |
| `max-tracked-keys` | 100,000 | 기억하는 키 수 상한 |

- 한도는 환경 변수 `TASKFLOW_RATELIMIT_<키에서 '-' 를 뺀 대문자>_LIMIT` 로 바꾼다(예: `TASKFLOW_RATELIMIT_REGISTERIP_LIMIT`) — `compose.e2e.yml` 이 7개 키를 이 형태로
  준 실행이 검증됐다(D-101). 창(`window`)을 환경 변수로 바꾸는 형태는 **미검증**.
- 초과 = 429 `RATE_LIMITED`(D-101 기록 — 로그인 실패 401 × 20 → 21번째 429). 이 카드는 리밋을 다시 시험하지 않았다(시드가 운영 한도 안: 가입 2·로그인 2).
- 카운터는 **api 메모리에만** 있다 — 재시작·재생성하면 비워지고, 인스턴스를 여러 개 띄우면 인스턴스마다 따로 센다(§10).
- **쓰기 한도**(P8-T02 — D-112, 사용자별 고정 창): 댓글 작성 20/분(`taskflow.rate-limit.comment-create-user`) · 첨부 올리기 10/분(Task·댓글 공용 — `attachment-upload-user`) · Task 생성 60/분(`task-create-user`) · 프로젝트 생성 20/시간(`project-create-user`) — 넘으면 429 + `Retry-After`. 환경 변수는 D-047 키와 같은 꼴(`TASKFLOW_RATELIMIT_COMMENTCREATEUSER_LIMIT` 등). 다른 이유로 거절된 요청·롤백된 쓰기는 세지 않는다. 같은 메모리 카운터라 재시작하면 비워지고 인스턴스마다 따로 센다(§10).

## 6. 신뢰 프록시 · 클라이언트 IP (D-099)

- IP 기준 리밋(login-ip·register-ip·reset-ip)과 감사 IP 는 api 가 보는 클라이언트 IP 를 쓴다. api 는 prod 에서 Tomcat `RemoteIpValve`
  (`server.forward-headers-strategy: native` + `server.tomcat.remoteip.internal-proxies: ${TASKFLOW_TRUSTED_PROXIES}` + `remote-ip-header: X-Forwarded-For`)로,
  **TCP 상대가 신뢰 대역일 때만** `X-Forwarded-For` 를 믿는다. nginx 는 그 헤더를 `$remote_addr` 하나로 덮어쓰고 `Forwarded`·`X-Real-IP`·`X-Forwarded-Host/Port/Prefix` 를 지운다.
- `TASKFLOW_TRUSTED_PROXIES` = **nginx 의 주소 `/32` 하나**(풀스택 `172.30.0.10/32` — web 의 고정 주소, 동적 대역 `.128/25` 밖). 서브넷 전체를 넣으면 게이트웨이(`.1`)도
  신뢰된다. `0.0.0.0/0`·사설 대역 전부처럼 넓게 잡지 않는다. "/" 가 없는 값은 정규식으로 읽힌다(주소 하나도 `/32`).
- **api 포트를 게시하지 않는다** — 게시 포트로 들어온 연결은 그 네트워크의 게이트웨이 주소로 보여(신뢰 대역 안일 수 있다) `X-Forwarded-For` 위조로 리밋을 피할 수 있다.
  기록: `PortBindings {}`, 호스트 `curl 127.0.0.1:8090` exit 7(§1).
- **prod 는 `server.forward-headers-strategy` 가 `native` 일 때만 기동한다**(P8-FIX-B7, D-105) — Boot 가 묶는 값으로 판정하므로 `application-prod.yml` 을 어느 출처로 덮어도(`SERVER_FORWARDHEADERSSTRATEGY=framework` 같은 환경 변수·명령행) `framework`·`none`·빈 값이면 기동 거부, 오류에 값을 싣지 않는다. `framework` 는 Spring `ForwardedHeaderFilter` 로 아무 클라이언트의 `Forwarded`·`X-Forwarded-For` 를 믿고, `none` 은 밸브를 끄지 못한다(`remote-ip-header` 만 있어도 Boot 가 밸브를 붙인다 — P8-T25 리뷰 R3). 같은 방식으로 `server.tomcat.remoteip.trusted-proxies` 도 있기만 하면 거부(P8-FIX-B6). 밸브를 끄는 운영 설정은 없다 — 바꾸려면 코드 변경. 기록: 2026-11-14 Queen 이 풀스택 이미지에 `SERVER_FORWARDHEADERSSTRATEGY=framework` 를 주자 exit 1 · 그 메시지.
- ⚠ **Docker Desktop 의 한계**: 호스트에서 8088 로 온 연결은 모두 edge 게이트웨이 `172.30.0.1` 로 nginx 에 닿는다 → api 가 보는 클라이언트 IP 가 하나(IP 버킷 하나).
  기록: 이번 nginx access 로그·D-101 감사 IP 모두 `172.30.0.1`. **Linux 호스트에서 실제 클라이언트 IP 가 nginx 에 닿는지는 미검증** — 확인할 것: userland-proxy 를 끈
  Docker(iptables DNAT)에서 다른 기계의 요청이 nginx access 로그·`audit_logs.ip_address` 에 그 기계의 주소로 남는지, 앞에 로드 밸런서·HTTPS 종단이 있으면 그것이 원래 IP 를
  어떻게 넘기는지(그때는 nginx 의 `set_real_ip_from`/`real_ip_header` 와 `TASKFLOW_TRUSTED_PROXIES` 를 함께 바꾼다 — P8-T20).

### 6.1 응답 압축 (P8-T01 — D-106)

- API 의 JSON·`application/problem+json` 응답은 **앱이 압축한다**(Tomcat `server.compression` — 2 KB 이상이고 요청이 `Accept-Encoding: gzip` 일 때). nginx 는 다시 압축하지 않는다(`deploy/docker/web/nginx.conf` 의 `gzip off`). 첨부 본문은 압축하지 않는다.
- `GET /api/v1/auth/csrf` 의 응답(본문에 CSRF 토큰, 76 B)이 압축되지 않는 근거는 **크기 규칙**이다(길이가 선언된 2 KB 미만 응답 — 실제 HTTP 고정 테스트 `ResponseCompressionHttpSecurityTest`). 그래서 아래는 **하지 않는다**:
  - `server.compression.min-response-size` 를 낮추지 않는다(환경 변수 `SERVER_COMPRESSION_MINRESPONSESIZE`·prod yml 의 값 포함).
  - `spring.http.response.flush.enabled` 를 켜지 않는다(`-Dspring.http.response.flush.enabled=true` 포함 — 배포 JVM 에만 주면 테스트가 잡지 못한다).
  - `server.http2.enabled` 를 켜지 않는다(이 조합은 검증하지 않았다).
  - nginx 에서 `/api/` 에 `gzip` 을 켜지 않는다.
- 확인(Queen 풀스택, 2026-11-16 — main `31f9d53`): nginx 8088 을 지난 csrf 응답은 `Content-Length: 76`·`Content-Encoding` 없음, 3,313 B 오류 응답은 gzip 272 B.
- 알려진 비용: 댓글 목록 최악 경우의 서버 시간이 gzip 으로 늘어난다(D-106 — 알고 받아들인 위험, 레이트 리밋 P8-T02 전까지).

## 7. 첨부 저장소 (D-025·D-078)

- 위치: `TASKFLOW_STORAGE_DIR`(풀스택 볼륨 `taskflow-fullstack-attachments` → `/var/lib/taskflow/attachments`). 이미지가 그 경로를 10001:10001 · 0750 으로 만들어 두고, 새 볼륨은
  처음 마운트될 때 그 소유·권한을 물려받는다. 그 아래 디렉터리 0700 · 파일 0600(기록 — backup-recovery §2.2 의 `tar -tvf`·`find -printf`). `.staging/` = 업로드 임시 영역(같은 파일 시스템 — 원자적 이동).
- api 컨테이너는 `read_only` 루트 + tmpfs `/tmp`(256m — multipart 임시) + 첨부 볼륨만 쓴다.
- 크기 한도: 파일 하나 `TASKFLOW_ATTACHMENT_MAX_FILE_SIZE`(기본 20MB) · multipart 요청 21MB · nginx 업로드 세 경로(Task·댓글 첨부 `/api/v1/{tasks|comments}/<id>/attachments`, 위키 페이지 파일 `/api/v1/wiki/pages/<id>/files` — API 의 `MultipartGateFilter.UPLOAD_PATH` 와 같은 정규식, D-145) `client_max_body_size 21m`,
  인증 경로(`/api/v1/auth/`) 64k(계약의 가장 큰 인증 요청 ≈ 5 KB — P8-T27), 그 밖의 `/api/` 2m(JSON 문서 상한 2 MiB 와 같은 값 — D-098). 넘으면 nginx 의 413 problem(§11). 형식은 바이트로 판별하고 실행·스크립트·HTML·SVG 등 거부 확장자 목록(`application.yml`)이 있다. 미리보기는 래스터 이미지만.
- 워크스페이스 첨부 용량: 워크스페이스마다 삭제되지 않은 첨부 바이트 합 ≤ `TASKFLOW_ATTACHMENT_WORKSPACE_QUOTA`(기본 2GB = 2 GiB — P8-T02, D-112), 넘으면 422. 보관된 프로젝트의 첨부도 센다, 사용자별 용량은 없다(한 구성원이 공유 워크스페이스 용량을 다 쓸 수 있다 — 설계대로). 디스크 사용량 감시는 **미검증**(볼륨 크기를 재는 운영 감시가 없다).
- 설정으로 낮추는 한도(D-148·D-149 — ADR-008 §3.9a): 위 두 서버 값은 상한이자 기본값이고, 그 아래로 워크스페이스 OWNER·ADMIN 이 워크스페이스 설정 화면의
  "첨부 한도" 구역에서 파일 하나의 상한(정수 MB)과 첨부 저장 용량(MB/GB)을, 시스템 관리자(`TASKFLOW_SYSTEM_ADMIN_EMAILS`)가 시스템 관리 화면 `/admin`
  의 행마다 "변경" 대화상자에서 프로젝트 파일 상한(Task·댓글 첨부만, 정수 MB)을 둔다. 비우면 위쪽 값을 따른다. 업로드는 늘 서버 값으로 다시 깎는다.
- 운영자 메모(B-B2): 운영자가 서버 값을 프로젝트 파일 상한보다 낮추면, 워크스페이스 OWNER/ADMIN 은 시스템 관리자가 그 프로젝트 파일 상한을 낮추거나
  지울 때까지 워크스페이스 파일 상한(W_f)을 지우는 것만 할 수 있다(서버 값 아래는 그 프로젝트 값보다 낮아, 위는 서버 값을 넘어 422). 그래서
  `TASKFLOW_ATTACHMENT_MAX_FILE_SIZE` 를 내리기 전에 `/admin` 에서 새 값보다 큰 프로젝트 파일 상한을 먼저 낮추거나 지운다.
- 백업 대상이다(backup-recovery §1).

### 7.1 고아 파일 정리 (P8-T22 — D-105)

- **무엇**: 활성 첨부 행이 없는(행 없음·소프트 삭제 행만) 저장 파일과 오래된 `.staging/upload-<n>.part` 임시 파일을 지운다 — 지우기 전 종료·지우기 실패·이동 ↔ 커밋 사이 종료로 남는 것(D-076·D-079). 첨부 행은 되살리거나 물리 삭제하지 않으므로 그런 파일은 다시 쓰이지 않는다.
- **기본 꺼짐**: `TASKFLOW_ATTACHMENT_ORPHANCLEANUP_ENABLED=true` 로 켠다(꺼져 있으면 트리거·스케줄링 빈이 없다). **켜도 드라이런**(`dry-run: true`) — 지울 키를 INFO 로 보고만 한다. 로그(`orphan-cleanup run: dryRun=…, scanned=…, wouldDelete=…`)와 키 목록을 확인한 뒤 `TASKFLOW_ATTACHMENT_ORPHANCLEANUP_DRYRUN=false` 로 실제 삭제.
- **안전장치**: 유예 `grace-period` 기본 `PT24H`(하한 `PT1H` — 이보다 최근에 수정된 파일은 건드리지 않는다, 진행 중 업로드 보호) · 실행당 상한 `max-deletions-per-run` 500(하한 1 — 나머지는 다음 실행) · 링크를 따라가지 않고 저장소 루트 밖·저장소가 쓰지 않은 이름은 건너뛴다 · 지우기 직전 다시 확인 · 로그는 저장 키와 수만(원래 파일명 없음). 하한을 어긴 값·잘못된 cron 은 **꺼져 있어도 기동 거부**.
- **시각**: `cron` 기본 `0 30 3 * * *` — **UTC 고정**(서버 시간대와 무관) = **KST 12:30**. 한국 새벽에 돌리려면 `0 30 18 * * *`(= KST 03:30, 환경 변수 `TASKFLOW_ATTACHMENT_ORPHANCLEANUP_CRON`).
- ⚠ **잘못된·빈 DB 를 가리킨 채 삭제를 켜지 않는다** — 그러면 모든 파일이 고아로 보여 실행마다 상한만큼 지운다(P8-FIX-B8 의 빈 표 브레이크가 `attachments` 표가 비어 있을 때는 막는다 — 아래 "빈 표 브레이크". 행이 남아 있는 다른 DB 는 막지 못한다). 복원 중에는 끈다(backup-recovery §3.2).
- 단일 인스턴스 전제(같은 저장소를 두 인스턴스가 정리하지 않는다 — §10). 스케줄러 스레드는 마감 알림과 하나를 나눠 쓴다.
- 검증: 단위·통합 테스트(실제 DB 행·1101 고아·링크·드라이런·상한·하한 — 백엔드 2291 중 28). **운영 저장소에서 켜 본 기록은 없다(미검증)**.
- **빈 표 브레이크**(P8-FIX-B8, D-106): `attachments` 표에 행이 하나도 없는데 고아 후보가 나오면 지우지 않는다 — WARN 한 줄(키·경로 없이) + 드라이런처럼 보고만(실행 로그 `orphan-cleanup run: … deletionRefused=true …`). 잘못된·빈 DB 를 가리킨 채 켜도 파일을 지우지 않는다. 저장소 루트를 읽지 못하면 WARN 한 줄과 `storageRootUnreadable=true`(빈 저장소처럼 보이지 않게). 실패 로그에는 근본 원인 클래스가 실린다.

## 8. 마감 알림 작업 (D-073·D-074)

- `taskflow.notification.due-reminder.enabled`(기본 `true`) · `initial-delay 1m` · `fixed-delay 15m` — 기동 1분 뒤부터 15분 간격(앞 실행이 끝난 뒤부터 잼)으로
  마감 임박(`taskflow.task.due-soon-days` 3일)·지연 알림을 만든다.
- 기록: 기동 약 1분 뒤 첫 실행 줄 `due-reminder run …: 34 ms, chunks=0, candidates=0, created=0, failedChunks=0`(§2).
- **끄기**: `TASKFLOW_NOTIFICATION_DUEREMINDER_ENABLED=false` — `compose.e2e.yml` 이 이 값으로 띄운 실행에서 마감 알림 실행 로그 0줄(P8-T15 기록, D-101). 이 카드에서는 다시 시험하지 않았다.
- 인스턴스를 여러 개 띄우면 인스턴스마다 돈다 — 단일 인스턴스 전제(§10).

## 9. 세션 (Spring Session JDBC — D-012)

- 세션은 DB 테이블 `SPRING_SESSION`(+ `SPRING_SESSION_ATTRIBUTES`, FK `ON DELETE CASCADE`)에 있다 — api 를 재시작해도 로그인이 유지된다. 쿠키 `TASKFLOW_SESSION`(HttpOnly ·
  SameSite=Lax · prod 는 항상 `Secure`) + CSRF 쿠키 `XSRF-TOKEN`(헤더 `X-XSRF-TOKEN` 로 되돌려 보냄).
- 유휴 만료 `TASKFLOW_SESSION_TIMEOUT`(기본 60m). 로그아웃은 세션을 무효화한다(`LoginLogoutIntegrationTest` 가 다룬다 — 이 카드에서는 실행하지 않음).
  만료된 행을 지우는 Spring Session JDBC 의 정리 작업 주기는 **미검증**(설정하지 않아 라이브러리 기본값).
- 모든 사용자를 강제로 로그아웃시키려면 `DELETE FROM SPRING_SESSION` — 복구 연습에서 실행(backup-recovery §3.2 ⑥, 0 · 0 확인 → 다음 요청 401 → 다시 로그인 정상).
- 세션 행은 살아 있는 로그인과 같은 값이다(쿠키는 세션 ID 에서 나온다). 그래서 백업 덤프는 두 세션 테이블의 **데이터를 넣지 않는다**(구조만 — backup-recovery §2.1).
- 같은 이름 쿠키가 두 개 이상 오면 그 이름의 값을 모두 버린다(P8-T06 `DuplicateCookieFilter` — D-099). 중복이 생기지 않는 쿠키 심기(형제 서브도메인·같은 호스트 다른 포트)는
  남은 위험이었다 — 운영은 이제 `__Host-TASKFLOW_SESSION`·`__Host-XSRF-TOKEN` 을 쓴다(**D-100 = A**, P8-T26 — D-111): 브라우저가 `Secure`·`Path=/`·Domain 없음일 때만 이 이름을 받으므로 형제·상위 도메인이 심을 수 없다. 같은 호스트의 다른 포트는 여전히 막지 못한다(같은 호스트에 다른 서비스를 두지 않는다 — §10). 운영 이름·`Secure` 를 덮어쓰면 기동이 거부된다. 이 이름으로 처음 배포하면 모든 사용자가 한 번 로그아웃된다.

### 9.1 시스템 관리자 (D-147)

- **누가**: 설정 `TASKFLOW_SYSTEM_ADMIN_EMAILS`(쉼표로 구분한 이메일 목록 — 선택, 기본 빈 값 = 관리자 없음)에 이메일이 있는 **가입된 계정**. 비교는 정규화해서 한다(앞뒤 공백·대소문자 무관,
  빈 항목 무시). 형식이 틀린 항목이 있으면 api 가 기동하지 않고 그 항목의 위치(1부터)만 알린다. 화면·API 로는 주거나 바꿀 수 없다. 관리자는 주 메뉴의 "시스템 관리"(`/admin`)에서
  모든 워크스페이스(개인 포함)의 프로젝트를 읽기 전용으로 본다(소유자는 표시 이름만). 관리자가 아닌 사용자에게 이 화면과 `/api/v1/admin/**` 은 "찾을 수 없음"(404)이다.
- **절차 — 먼저 가입, 그다음 목록, 그다음 재시작**:
  1. 관리자가 될 사람이 그 이메일로 **먼저 가입한다**(가입 화면 — 평소와 같다).
  2. 그 이메일을 저장소 루트 `.env` 의 `TASKFLOW_SYSTEM_ADMIN_EMAILS` 에 넣는다(여럿이면 쉼표로). 풀스택 프로필은 이 값을 api 에 넘긴다(`docker-compose.yml` — `${TASKFLOW_SYSTEM_ADMIN_EMAILS:-}`).
  3. api 를 다시 만든다 — `docker compose --profile fullstack up -d --wait api`(환경 값이 바뀌면 compose 가 컨테이너를 다시 만든다). 설정은 기동할 때 한 번 읽는다.
     이 compose 경로는 D-147 카드에서 실행하지 않았다(**미검증**) — 변수가 jar 에 닿는 것은 E2E 런처 경로(E2E-17, 원격 샌드박스)로 확인했다: 확인 줄 `2 configured entries, 2 without an account`.
  4. 기동 로그의 확인 줄을 본다(주소는 남기지 않는다 — 수만):
     `docker compose logs --no-log-prefix api | grep 'System administrators'` →
     `System administrators (TASKFLOW_SYSTEM_ADMIN_EMAILS): 1 configured entries, 0 without an account.`(INFO).
     **`without an account` 가 0 보다 크면 WARN** 이고 줄 끝에 `- an account registered later with a listed address becomes a system administrator (register first, then list, then restart).` 이 붙는다.
- **왜 이 순서인가**: 이메일 인증이 없으므로, 목록에 있지만 아직 아무도 가입하지 않은 주소는 **누구든 그 주소로 가입하는 순간 관리자**가 된다(사용자 결정 Q2 — 가입 즉시 관리자). 확인 줄의
  `without an account` 가 0 이 아니면 그 주소로 바로 가입하거나 목록에서 빼고 다시 시작한다.
- **빼기**: 목록에서 지우고 다시 시작하면 끝이다. 판정은 요청마다 하므로(세션에 저장하지 않는다) 이미 로그인한 관리자도 재시작 뒤 첫 요청부터 권한이 없다.
- 관리 화면의 읽기는 감사 기록을 남기지 않는다(D-147 — 상태 변화 없음).

## 10. 업그레이드 절차

1. **백업 먼저** — backup-recovery §2(DB 덤프 → 첨부 tar). 2. 새 소스(태그)로 이미지 빌드 — `docker compose --profile fullstack up -d --wait --build`(또는 미리 만든 태그를
`TASKFLOW_IMAGE_TAG` 로). 3. api 가 기동할 때 Flyway 가 새 마이그레이션만 적용한다(커밋된 마이그레이션은 바꾸지 않는다 — CLAUDE.md §6). 4. 확인 — installation §3.1·§3.2, 로그의
`Successfully applied N migrations` 또는 `No migration necessary`, 화면 로그인. 5. 실패하면 api·web 을 멈추고 이전 이미지 태그로 되돌린다. 마이그레이션이 이미
적용됐으면 1 의 백업을 **빈 데이터베이스에** 복원한 뒤 이전 태그로 띄운다(Flyway 되돌리기 없음). 빈 DB 를 만들기 전에 **업그레이드된 DB 를 남기거나 사본부터 만든다**
(backup-recovery §3.2 ② — 다른 이름 덤프 또는 볼륨 복사, 미검증): 새 볼륨은 볼륨 이름이 고정(`taskflow-fullstack-mariadb-data`)이라 기존 볼륨을 지워야 하고
`DROP DATABASE` 는 그 자리에서 지우므로, 사본 없이 하면 업그레이드 뒤에 쓰인 데이터와 실패 원인을 볼 자료가 함께 사라진다. 그다음 빈 DB 는
`DROP DATABASE`·`CREATE DATABASE`(backup-recovery §3.3 — 사본을 확인한 뒤에만, backup-recovery §3.2 ② 의 "§3.3 으로 가는 조건"), 새 볼륨(기존 볼륨 삭제)은 볼륨째 사본이 있을 때만이다 — 사본은 복원 확인(backup-recovery §4)이 끝날 때까지 둔다. ⚠ 업그레이드된 DB 위에 그대로 덮어 복원하지 않는다 — 덤프는 자기가 가진 테이블만 지우고 다시 만들므로 새 마이그레이션이 만든 테이블·열이
남고 `flyway_schema_history` 만 옛 버전으로 돌아가 다음 기동이 어긋난다. 복원 전에 대상의 테이블 수가 0 인지 확인한다(backup-recovery §3.2 ④).

- 기록: 다시 빌드한 이미지로 기존 DB(복원본)에 기동 → `Successfully validated 9 migrations` · `No migration necessary`(backup-recovery §3.2 ⑧). **새 마이그레이션이 있는 업그레이드와
  5 의 되돌리기 전체는 미검증**(v1.0 base 에는 V1~V9 뿐이었다 — 위키 V10(카드 W3)이 생겼으므로 다음 릴리스 점검에서 백업 → 업그레이드(V9 → V10) → 빈 DB 복원 되돌리기를 함께 잰다).
  되돌리기의 부분 — 비어 있지 않은 대상을 `DROP`/`CREATE DATABASE` 로 비우고 다시 복원하는 것 — 의 실행 기록은 backup-recovery §3.3(일회용 대상).
- MariaDB 이미지 버전을 올리면 `MARIADB_AUTO_UPGRADE=1` 이 기존 볼륨에 `mariadb-upgrade` 를 돌린다(compose 주석) — **미검증**.
- api 는 한 번에 하나만 띄운다(아래 "단일 인스턴스"). 무중단 배포는 없다 — 업그레이드 동안 서비스가 잠깐 멈춘다(재생성 → healthy 까지 실측 약 7 s).

## 11. 알려진 한계

| 한계 | 영향 | 출처 |
|---|---|---|
| **단일 인스턴스 전제** — 레이트 리밋 카운터가 메모리에만 있다 | 재시작·재생성하면 비워진다. 여러 인스턴스면 한도가 인스턴스 수만큼 늘고 마감 알림이 중복 실행된다 | D-047·§5·§8 |
| nginx 자체 오류의 problem(P8-T27 — P8-S-06 고침) | `/api/` 에서 nginx 가 직접 답하는 400·413·429·502·503·504 는 `application/problem+json`(본문은 `traceId` 만 요청마다 다름 — `MALFORMED_REQUEST`·`PAYLOAD_TOO_LARGE`·`RATE_LIMITED`·502~504 `INTERNAL_ERROR` — 상태는 그대로) + 정적 보안 헤더 3종. 남은 것: `instance` 는 고정 `"/api/"`, `traceId` 는 nginx 자신의 요청 ID(`$request_id` — **API 의 traceId 가 아니어서 API 로그에는 없다**; web 컨테이너 access log(`taskflow_combined` = combined + 줄 끝 `$request_id`)에 남으므로 사용자가 알려 준 추적 ID 로 `docker logs <web 컨테이너> 2>/dev/null \| grep <traceId>` 로 그 요청 줄을 찾는다 — 필드 위치는 combined 와 같아 `$9` = 상태), `/api/` 밖의 nginx 오류는 고정 HTML(보안 헤더 있음), 요청 줄 8 KB 초과의 414 는 계약 코드가 없어 nginx HTML(보안 헤더 없음) 그대로, 503 은 설정 읽기(지금 설정에는 nginx 가 503 을 내는 길이 없다 — 측정은 400·413·429·502·504) | P8-S-06 · api README §2.1 · `deploy/docker/web/nginx.conf`(`@taskflow_problem_*`·`/.taskflow-errors/400`) |
| 느린 연결(slowloris) — nginx 앞단 한도(P8-T27) | 요청 머리 10 s(`client_header_timeout`)·본문 읽기 간격 15 s(`client_body_timeout`)를 넘으면 응답 없이 끊고(측정), IP 당 처리 중 요청 256(`limit_conn` — 넘으면 429 `RATE_LIMITED`)이다. **IP 당 열린 연결 수는 제한하지 않는다** — `limit_conn` 은 처리 중인 요청만 세고, 머리를 보내는 중인 연결은 10 s 에 끊기며, 전체 상한은 `worker_connections`(worker 당 1024)다; 연결 수 자체를 막으려면 OS·방화벽·로드 밸런서에서 건다. 본문은 nginx 가 다 받은 뒤 api 로 넘겨(`proxy_request_buffering on`) api 스레드를 쥐지 못한다. 키가 소켓 주소라 Docker Desktop 에서는 호스트 전체가 한 IP(위 행)이고, nginx 앞에 프록시를 두면 그 프록시 하나가 한 IP 다 — 그때 값을 다시 정한다. 값은 모두 `deploy/docker/web/nginx.conf` 에서 바꾼다(이미지 다시 빌드). 많은 IP 에서 오는 연결 고갈과 api Tomcat 시간 제한(기본 60 s — 범위 밖)은 재지 않았다 | P8-S-02(LOW) · §7 |
| 쿠키 심기 남은 위험 | 같은 호스트의 다른 포트가 쿠키를 덮어쓰는 경로만 남음(`__Host-` 로도 못 막음 — 같은 호스트에 다른 서비스를 두지 않는 배치 규칙). 형제·상위 도메인의 심기는 운영 `__Host-` 이름으로 닫힘 | D-099 · D-100 = A — P8-T26(D-111) |
| 메일 네트워크 | 풀스택의 api 는 mailpit 때문에 개발 mariadb 와 같은 `default` 네트워크에도 붙는다(잘못된 DB 쓰기는 호스트 이름·verify-full·계정이 막는다). **운영 구성에서는 메일(SMTP)로 가는 길을 따로 두고 api 가 다른 DB 와 같은 네트워크에 있지 않게 한다** | D-101(P8-T15 리뷰 R5) |
| Docker Desktop 의 클라이언트 IP | 모든 연결이 게이트웨이 주소 하나 → IP 기준 리밋 버킷 하나 | §6 — Linux 호스트 미검증 |
| `docker compose down` | 풀스택에 쓰면 개발 `mariadb`·`mailpit` 까지 지운다 | installation §6 |
| worktree 의 바인드 경로 함정(개발자) | worktree 에서 서비스 이름 없이 `up` 하면 개발 mariadb 컨테이너가 다시 만들어진다 | testing-strategy §3.4.1 · installation §3 |
| HTTPS 앞단 없음 | prod 쿠키가 `Secure` 라 `localhost` 밖의 http 로는 로그인이 유지되지 않는다. 운영 HTTPS 종단 정의·검증 없음 | 미검증 — P8-T20/T21 후보 |
| 운영 SMTP | 실제 SMTP(인증·TLS·SPF/DKIM)로 보낸 적이 없다 | 미검증 |
| 백업 보관 | 오프호스트·암호화·주기·보존이 정해지지 않았다 | backup-recovery §7 — 결정 대기 |
| 로그 보존 기간 | 회전(10m × 3)만 있다 | §2 — **결정 대기** |
| 시스템 관리자 목록과 가입 | 이메일 인증이 없어 목록에 있지만 가입하지 않은 주소는 그 주소로 가입한 누구나 관리자가 된다 — "먼저 가입, 그다음 목록, 그다음 재시작" 과 기동 확인 줄(`without an account`)로 막는다 | §9.1 · D-147 |
