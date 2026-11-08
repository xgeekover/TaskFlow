#!/bin/sh
# =============================================================================
# 풀스택 DB 의 TLS 준비 (P8-T15, D-096) — docker-compose.yml 의 `fullstack-db-tls` 서비스(프로필 fullstack)가 실행한다
#
# 하는 일: 풀스택 MariaDB(`fullstack-db`)가 쓸 서버 인증서를 이 기계에서 만든 일회용 CA 로 서명한다. api 는 prod 프로필이라
#   sslMode=verify-full(서명 + 호스트 이름)로만 DB 에 붙는데, mariadb:12.3 이 스스로 만드는 자체 서명 인증서는 그 검사를 통과하지
#   못한다(D-096). 그래서:
#   - CA 인증서(공개 정보) → 볼륨 taskflow-fullstack-db-ca 의 ca.pem (api 에 읽기 전용 → TASKFLOW_DB_SSL_CA)
#   - 서버 인증서·개인 키 → 볼륨 taskflow-fullstack-db-tls 의 server-cert.pem·server-key.pem (fullstack-db 에만 읽기 전용)
#   - **CA 개인 키는 어디에도 남기지 않는다** — 컨테이너의 tmpfs /tmp 안 임시 디렉터리에서 서버 인증서 하나를 서명한 뒤 지운다
#     (비정상 종료여도 tmpfs 라 컨테이너가 멈추면 사라진다 — 쓰기 계층에 남지 않아 `docker cp` 로도 꺼낼 수 없다).
#     그래서 CA 인증서를 누가 가져가도 그 CA 로 다른 인증서를 만들 수 없다. 다시 발급하려면 CA 째 새로 만든다(아래 "다시 만들기").
#   - 인증서·키는 Docker 볼륨에만 있다 — 저장소 작업 트리·Docker 빌드 컨텍스트(저장소 루트)에 파일이 생기지 않는다(커밋될 수 없다).
#
# 도구: 이 스크립트는 DB 와 같은 이미지(mariadb:12.3 — openssl 3.0.13 포함)에서 돈다. 호스트에 아무것도 설치하지 않는다.
# 네트워크 없음(network_mode: none). 출력은 공개 정보(주체·SAN·만료·지문)뿐 — 키 내용은 출력하지 않는다.
#
# 다시 쓰기(멱등): compose 는 `up` 마다 이 서비스를 다시 실행한다. 세 파일이 있고 서로 맞고(CA 서명 + 호스트 이름 + 키 쌍) 30일 넘게
#   남았으면 그대로 두고 끝낸다. 하나라도 아니면 셋 다 새로 만든다 — 그때 이미 떠 있던 fullstack-db·api 는 옛 인증서를 들고 있으므로
#   `docker compose --profile fullstack restart fullstack-db api` 로 다시 읽힌다(스크립트가 안내를 출력한다).
# 다시 만들기(강제): 풀스택을 내린 뒤 두 볼륨을 지우고 다시 올린다 —
#   docker volume rm taskflow-fullstack-db-tls taskflow-fullstack-db-ca
#
# 환경 변수(compose 가 준다): TLS_SERVER_HOST = 인증서 SAN 에 넣을 DB 호스트 이름(= api 의 TASKFLOW_DB_HOST),
#   TLS_SERVER_UID / TLS_SERVER_GID = 서버 키를 읽을 사용자(mariadb 이미지의 mysql = 999), TLS_DAYS = 유효 기간(일).
# =============================================================================
set -eu

host="${TLS_SERVER_HOST:?TLS_SERVER_HOST 가 없다}"
server_uid="${TLS_SERVER_UID:?TLS_SERVER_UID 가 없다}"
server_gid="${TLS_SERVER_GID:?TLS_SERVER_GID 가 없다}"
days="${TLS_DAYS:-825}"
server_dir=/tls/server
ca_dir=/tls/ca
renew_before_seconds=$((30 * 24 * 3600))

# 호스트 이름 = DNS 이름 하나(compose 서비스 이름). IP·와일드카드·공백·따옴표는 받지 않는다(SAN 을 DNS: 로만 만든다).
case "$host" in
  ''|*[!a-z0-9.-]*|-*|.*) echo "[db-tls] TLS_SERVER_HOST 가 DNS 이름이 아니다: $host" >&2; exit 64 ;;
esac
# 숫자와 점뿐이면 IPv4 주소다(위 검사를 통과한다) — 받지 않는다.
case "$host" in *[!0-9.]*) ;; *) echo "[db-tls] TLS_SERVER_HOST 가 IP 주소다(DNS 이름만 받는다): $host" >&2; exit 64 ;; esac
case "$days" in ''|*[!0-9]*) echo "[db-tls] TLS_DAYS 가 숫자가 아니다" >&2; exit 64 ;; esac
for dir in "$server_dir" "$ca_dir"; do
  [ -d "$dir" ] || { echo "[db-tls] 볼륨이 마운트되지 않았다: $dir" >&2; exit 65; }
done

ca="$ca_dir/ca.pem"
cert="$server_dir/server-cert.pem"
key="$server_dir/server-key.pem"

# 있는 세 파일이 그대로 쓸 만한가: CA 가 서명 + SAN 이 host + 서버 인증서 용도 + 키 쌍 일치 + 30일 넘게 남음.
usable() {
  [ -s "$ca" ] && [ -s "$cert" ] && [ -s "$key" ] || return 1
  openssl verify -CAfile "$ca" -purpose sslserver -verify_hostname "$host" "$cert" >/dev/null 2>&1 || return 1
  openssl x509 -checkend "$renew_before_seconds" -noout -in "$cert" >/dev/null 2>&1 || return 1
  cert_pub="$(openssl x509 -noout -pubkey -in "$cert" | openssl sha256)"
  key_pub="$(openssl pkey -pubout -in "$key" 2>/dev/null | openssl sha256)"
  [ "$cert_pub" = "$key_pub" ]
}

describe() {
  echo "[db-tls] CA     : $(openssl x509 -noout -subject -in "$ca")"
  echo "[db-tls]          $(openssl x509 -noout -fingerprint -sha256 -in "$ca")"
  echo "[db-tls] server : $(openssl x509 -noout -subject -in "$cert") — $(openssl x509 -noout -ext subjectAltName -in "$cert" | tail -n 1 | tr -d ' ')"
  echo "[db-tls]          $(openssl x509 -noout -enddate -in "$cert") · $(openssl x509 -noout -fingerprint -sha256 -in "$cert")"
}

if usable; then
  echo "[db-tls] 기존 인증서를 그대로 쓴다 (CA 서명·호스트 이름 $host·키 쌍 확인, 30일 넘게 남음)"
  describe
  exit 0
fi

echo "[db-tls] 새 CA 와 서버 인증서를 만든다 (호스트 이름 $host, ${days}일)"
umask 077
# /tmp 는 compose 가 tmpfs 로 준다 — CA 개인 키가 컨테이너 쓰기 계층(디스크)에 닿지 않고 컨테이너가 멈추면 사라진다.
work="$(mktemp -d)"
# dash: INT·TERM 트랩이 끝내지 않으면 처리 뒤 다음 줄로 계속 간다 → 신호는 바로 끝내고(EXIT 트랩이 $work 를 지운다)
# 볼륨에 쓰는 단계(아래)까지 가지 않는다.
trap 'rm -rf "$work"' EXIT
trap 'exit 130' INT
trap 'exit 143' TERM
# openssl 의 진행 표시(점)는 숨기고, 실패하면 그 오류만 보인다.
quiet() { "$@" 2>"$work/stderr" || { cat "$work/stderr" >&2; exit 1; }; }

stamp="$(date -u +%Y%m%dT%H%M%SZ)"
quiet openssl req -x509 -new -newkey rsa:2048 -nodes -sha256 -days "$days" \
  -keyout "$work/ca-key.pem" -out "$work/ca.pem" \
  -subj "/CN=TaskFlow fullstack local-only DB CA $stamp" \
  -addext "basicConstraints=critical,CA:TRUE,pathlen:0" \
  -addext "keyUsage=critical,keyCertSign,cRLSign"

quiet openssl req -new -newkey rsa:2048 -nodes -sha256 \
  -keyout "$work/server-key.pem" -out "$work/server.csr" \
  -subj "/CN=$host"

printf '%s\n' \
  "basicConstraints=critical,CA:FALSE" \
  "keyUsage=critical,digitalSignature,keyEncipherment" \
  "extendedKeyUsage=serverAuth" \
  "subjectAltName=DNS:$host" > "$work/server.ext"

quiet openssl x509 -req -sha256 -days "$days" -in "$work/server.csr" \
  -CA "$work/ca.pem" -CAkey "$work/ca-key.pem" -set_serial "0x$(openssl rand -hex 16)" \
  -extfile "$work/server.ext" -out "$work/server-cert.pem"
# CA 개인 키는 이 서명 하나에만 쓴다 — 바로 지운다.
rm -f "$work/ca-key.pem"

quiet openssl verify -CAfile "$work/ca.pem" -purpose sslserver -verify_hostname "$host" "$work/server-cert.pem" >/dev/null

# 볼륨에 놓는다 — 옛 파일을 먼저 지우고(이름이 바뀐 잔여 없음), 서버 키는 mysql 사용자만 읽는다.
# 지우기~설치(수 ms)는 INT·TERM 으로 끊기지 않게 신호를 무시한다(반쯤 빈 볼륨 방지). SIGKILL 로 끊기면 다음 `up` 의
# usable() 검사가 실패해 셋 다 다시 만든다.
trap '' INT TERM
rm -f "$ca_dir"/* "$server_dir"/*
install -m 0644 -o 0 -g 0 "$work/ca.pem" "$ca"
install -m 0644 -o "$server_uid" -g "$server_gid" "$work/server-cert.pem" "$cert"
install -m 0600 -o "$server_uid" -g "$server_gid" "$work/server-key.pem" "$key"
chown 0:0 "$ca_dir" && chmod 0755 "$ca_dir"
chown "$server_uid:$server_gid" "$server_dir" && chmod 0750 "$server_dir"
# 임시 디렉터리(서버 키 사본)는 출력 전에 지운다 — 아래 출력 중 끊겨도 남지 않는다. 그 전에 끝나면 EXIT 트랩이 지운다.
rm -rf "$work"

describe
echo "[db-tls] 이미 떠 있던 fullstack-db·api 가 있으면 새 인증서를 읽도록: docker compose --profile fullstack restart fullstack-db api"
