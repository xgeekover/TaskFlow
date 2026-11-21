---
name: taskflow-release-check
description: TaskFlow 릴리스 체크리스트(`docs/development/release-checklist.md`)를 표준 순서로 실행하고 체크리스트 자신의 결과 형식(결과·일시·증거)으로 보고한다 — (b) 게이트 명령 G1~G17 → (c) 신규 설치·마이그레이션 C1~C6(main 체크아웃 전용) → (d) 보안 S1~S2(최신 보안 검토를 읽는다) → (e) 의존성 점검 E1~E4 → (f) 문서 → (g) 한계 L1~ → (h) 태그 준비(태그·push 는 사람). 릴리스 게이트(P8-T24) 전, 체크리스트 칸을 채울 때, "릴리스 점검", "릴리스 체크리스트 돌려줘" 요청 시 사용한다. 평소의 빌드·테스트·E2E 는 `taskflow-test`.
---

# TaskFlow 릴리스 점검

**원칙: 실행하지 않은 단계를 통과라고 보고하지 않는다.** 실행하지 못한 행은 "미실행"·"미검증" 과 이유를 적는다(체크리스트 (a), CLAUDE.md §8).
로그는 스크래치 디렉터리의 자기 작업 ID 하위 폴더 `LOG=<스크래치>/<작업ID>/release-check-<YYYYMMDD-HHMM>/` 에 남긴다(D-045 — 다른 작업자 파일을 덮어쓰지 않게).
로그에는 **테스트 이름과 수만** 남긴다 — 실패한 단언 출력에는 테스트 토큰·쿠키 값이 찍힐 수 있다(CLAUDE.md §5). 전체 출력을 `tee` 하지 않는다.

이 스킬은 순서와 명령의 형태만 정한다. **행 번호·기대 결과의 정본은 체크리스트다** — 둘이 다르면 체크리스트를 따르고 차이를 보고의 "체크리스트 문제" 에 적는다.
평소의 백엔드 빌드·프런트 점검·E2E 절차와 결과 세기는 **`taskflow-test` 를 따른다**(§2·§3·§4). 여기에는 릴리스에서 달라지는 것만 적는다.

## 0. 시작 전에
- **모든 명령은 저장소 루트에서 시작한다.** 하위 폴더 명령은 서브셸 `( cd apps/api && … )`·`( cd apps/web && … )` 로 돌려 셸의 현재 폴더를 바꾸지 않는다. `LOG` 는 절대 경로로 둔다.
- 기준: `git rev-parse --short HEAD` · `git status --porcelain`(비어 있지 않으면 그대로 증거에 적는다) · `git remote -v`((h)·G15·E4 에 쓴다).
- **어디서**: G1~G12·G14·G16·G17·(d)~(h) 는 worktree 에서도 된다. **G13 과 (c) C1·C2·C5 는 main 체크아웃 루트에서만**, 사람의 승인을 받고 실행한다
  (worktree 에서 `docker compose … up` 하면 개발 `mariadb` 가 다시 만들어진다 — testing-strategy §3.4.1, installation §3). 개발 DB `taskflow` 와 그 컨테이너는 건드리지 않는다.
- **E2E 계열은 한 번에 하나**(D-091 — G8·G9·G10·G11·G13 의 E2E 를 모두 센다). P8-T24 게이트는 다른 작업자가 없을 때 E2E 를 독점한다. 순서는 체크리스트 (a)(G8 두 번 → G9 → G11 → G10 → G13).
- **DB·메일**: `taskflow-test` §1. worktree 에서는 `docker compose` 를 쓰지 않고 상태만 본다:
  `docker ps --format '{{.Names}} {{.Status}}' | grep -E '^taskflow-(mariadb|mailpit)-1 '` — 둘 다 `(healthy)` 가 아니면 main 체크아웃에서 기동한다.
- 개발 컨테이너 기준선 — worktree E2E(G8·G9·G10·G11) 뒤마다, 그리고 G13·(c) 의 정리 뒤에 대조한다: `docker inspect -f '{{.Name}} {{.Id}} {{.State.StartedAt}}' taskflow-mariadb-1 taskflow-mailpit-1 > "$LOG/dev-containers-before.txt"`.
- **밖으로 나가는 것**(모두 패키지·이미지 이름과 버전만 보낸다 — 보고에 실제로 나간 것을 적는다): `npm ci`(npm 레지스트리 — `package-lock.json` 의 패키지),
  Gradle 의존성 해석(G1·G3·G8 의 `bootJar`·E1 — 캐시에 없는 것만 Maven 저장소에서), `npx --yes @redocly/cli@2.71.0`(G12 — npm 레지스트리),
  로컬에 없을 때의 이미지 pull `rhysd/actionlint:1.7.12`(G14 — Docker Hub)·ci.yml 의 다이제스트 고정 `ghcr.io/google/osv-scanner`(E1 — ghcr.io),
  osv-scanner 의 좌표 조회(E1 — `api.osv.dev`), `npm audit`(E2·E3 — npm 레지스트리의 audit 엔드포인트),
  G1 의 Testcontainers(로컬에 없을 때 `mariadb:12.3` 과 정리 도우미 Ryuk 이미지 — Docker Hub),
  G13·C1 의 `up --build`(로컬에 없을 때 Dockerfile 의 다이제스트 고정 베이스 `eclipse-temurin` JDK·JRE·`node`·`nginx` 와 `mariadb:12.3`·`axllent/mailpit` — Docker Hub,
  그리고 이미지 빌드 안의 Gradle·npm 의존성 해석), 캐시에 없을 때의 Gradle 래퍼 배포본(`./gradlew` 를 쓰는 모든 행 — `services.gradle.org`, `apps/api/gradle/wrapper/gradle-wrapper.properties` 의 `distributionUrl`)과
  foojay 의 Temurin 21 toolchain 내려받기(`apps/api/settings.gradle` 2~3줄 — 이 둘은 이름과 버전만이 아니라 OS·아키텍처도 보낸다). G10 의 브라우저 내려받기는 승인 없이는 하지 않는다.

## 1. (b) 게이트 명령 G1~G17
| # | 명령(어디서) | 릴리스에서 다른 점·남길 증거 |
|---|---|---|
| G1 | `( cd apps/api && ./gradlew clean build )` | `taskflow-test` §2 는 `build` — 릴리스는 **`clean build`**. 결과는 §2 의 XML 세기(묶음 수·tests·failures·errors·skipped). 통과 = exit 0·failures 0·errors 0·skipped 0 |
| G2 | `grep -e '^# ' -e '^## 아직' apps/api/build/reports/contract/observed-error-codes.txt` | G1 이 쓴 P-21 보고서. 통과 = 첫 줄 "계약 ErrorCode N개 중 … 관측 N개" · "아직 관측하지 않음 (0)". `perfTest` 는 `observed-error-codes-perfTest.txt` 에 따로 쓴다(D-103) |
| G3 | `( cd apps/api && ./gradlew perfTest )` | **기록만**(기본 빌드 밖 — CLAUDE.md §3). NFR-122·123 수치는 `build/reports/performance/` 에서. 다른 작업의 성능 측정 창(팩토리 측정 표지 `MEASURING` — D-113·D-114)이 열려 있으면 돌리지 않는다. 이 실행 자신이 측정 창이다 — 시작 전에 표지를 두고 끝나면 지우며, 표지·대기 명령에는 Gradle 글자를 넣지 않는다. 조용한 장비에서(load 만으로 판단하지 않는다). 시작·끝 load1 을 증거에 |
| G4~G7 | `( cd apps/web && npm run lint )` · `( cd apps/web && npm run typecheck )` · `( cd apps/web && npm run test )` · `( cd apps/web && npm run build )` | `taskflow-test` §3 그대로(새 worktree 는 먼저 `npm ci`). 각각 exit, G6 은 vitest 요약의 파일·테스트 수 |
| G8 | `( cd apps/web && CI=1 PLAYWRIGHT_JSON_OUTPUT_FILE="$LOG/e2e-1.json" npx playwright test --reporter=list,json )` | 아래 "E2E 실행" 참고(Playwright 1.64.1 의 JSON 보고자는 `PLAYWRIGHT_JSON_OUTPUT_FILE` 을 먼저 읽는다 — 없으면 목록 출력과 섞여 표준 출력으로). 통과 = JSON `stats.unexpected` 0 · `flaky` 0 · 기대 실패(`expectedStatus: failed`) 0 · teardown `0 in taskflow` · 개발 컨테이너 기준선 그대로. P8-T24 는 **연속 2회**(2회차 파일 `e2e-2.json`·`e2e-2-summary.txt`·`e2e-2-stats.txt`) |
| G9 | `( cd apps/web && npm run e2e:preview )` | E2E 계열(독점). P8-T24 에서 한 번(G8 2회차 뒤). exit 과 통과 수 |
| G10 | `( cd apps/web && E2E_CROSS_BROWSER=1 npm run e2e -- --project=firefox-smoke --project=webkit-smoke )` | 먼저 `npx playwright install firefox webkit` — **사용자 승인이 있을 때만**. 없으면 "미실행 — 내려받기 승인 없음" + (g) L14. 스스로 내려받지 않는다 |
| G11 | `( cd apps/web && npm run e2e:render )` | **기록만**(게이트 아님 — testing-strategy §13.8.1). E2E 계열 — P8-T24 에서 한 번, G9 뒤. E2E 창이 모자라면 "미실행 — 기록만 행(게이트 아님)" |
| G12 | `( REPO="$PWD" && cd "$LOG" && REDOCLY_TELEMETRY=off npx --yes @redocly/cli@2.71.0 lint "$REPO/contracts/openapi.yaml" )` | 저장소 **밖**에서(docs/api/README §13). Node ≥ 22.12(ci.yml contract 잡). 통과 = 오류 0, 경고는 `info-license` 1 만((g) L6) |
| G13 | main 체크아웃 루트 — testing-strategy §3.4.1 의 순서 그대로(아래 §2) | 사람 승인. worktree 금지 |
| G14 | `docker run --rm -v "$PWD:/repo" --workdir /repo rhysd/actionlint:1.7.12 -no-color`(저장소 루트) | actionlint 출력 0 줄·exit 0. 잡 5개(web·api·contract·e2e·image)의 단계는 체크리스트 (b) "CI 단계 ↔ 행" 표의 행 결과로 판정한다 — web → G4~G7 + `npm audit` 두 단계 = E2·E3, api → G1 + Java 의존성 세 단계 = E1, contract → G12, e2e → G8, image → C1·G13 의 `--build`(같은 Dockerfile). ci.yml 과의 차이(`build` ↔ `clean build`, JSON 보고서 없음, Redocly 를 저장소 루트에서, e2e 잡이 따로 만드는 `bootJar`, image 잡의 `docker build`)만 적는다 |
| G15 | GitHub 원격 실행 | `git remote -v` 가 비어 있으면 "미실행 — 원격 없음(push 는 사람)" + (g) L4 |
| G16 | 추적성 점검(P-12 — testing-strategy §13.9·§16.3) | 저장소에 명령이 없다 — 아래 "G16 실행"(§16.3 재집계가 쓴 저장소 밖 스크립트)을 G1·G8 뒤에. 스크립트를 쓸 수 없으면 "미실행" 과 이유 |
| G17 | testing-strategy §13.9.1 판정 표와 빈칸 T23-G01~G17 대조(문서 대조) | 빈칸마다 "해결(출처)" 또는 "남음 — 한계로 기록". 읽은 것은 "문서 대조" 라고 적는다(실행 아님) |

**E2E 실행(G8 — G9·G10·G11 도 같은 앞뒤)**
1. 다른 E2E 가 없는지: `lsof -nP -iTCP:8091 -sTCP:LISTEN; lsof -nP -iTCP:5174 -sTCP:LISTEN` 이 비어 있어야 한다(작업 표지 규칙이 있으면 그것도).
2. 실행 — 목록 출력은 요약 줄만 남긴다(`pipefail` 로 Playwright 의 exit 을 잃지 않게):
   `( cd apps/web && set -o pipefail && CI=1 PLAYWRIGHT_JSON_OUTPUT_FILE="$LOG/e2e-1.json" npx playwright test --reporter=list,json 2>&1 | grep -E '^ +[0-9]+ (passed|failed|flaky|skipped|interrupted|did not run)|in taskflow|Flyway migrations|recreated empty' > "$LOG/e2e-1-summary.txt" ); echo "exit $?"`
3. JSON 에서 수와 이름만 뽑고, **뽑기가 성공했을 때만** 원본 JSON 을 지운다(단언 메시지를 담는다). 2회차(P8-T24)는 이 블록과 2. 의 `e2e-1` 을 모두 `e2e-2` 로 바꾼다:
```bash
python3 - "$LOG/e2e-1.json" > "$LOG/e2e-1-stats.txt" <<'EOF' && rm "$LOG/e2e-1.json"
import json, sys
r = json.load(open(sys.argv[1])); s = r['stats']
print('stats', {k: s.get(k) for k in ('expected', 'unexpected', 'flaky', 'skipped', 'duration')})
def walk(suite):
    for sp in suite.get('specs', []):
        for t in sp['tests']:
            if t['status'] != 'expected' or t.get('expectedStatus') != 'passed':
                print(t['status'], t.get('expectedStatus'), t['projectName'], sp['file'], sp['title'])
    for c in suite.get('suites', []): walk(c)
for su in r['suites']: walk(su)
EOF
```
4. 끝나면 8091·5174 에 남은 프로세스가 없는지 1. 을 다시 보고, 개발 컨테이너가 기준선 그대로인지 본다(런처는 개발 `mariadb` 안의 `taskflow_e2e` 를 지우고 다시 만든다):
   `docker inspect -f '{{.Name}} {{.Id}} {{.State.StartedAt}}' taskflow-mariadb-1 taskflow-mailpit-1 | diff "$LOG/dev-containers-before.txt" -; echo "diff exit $?"` — exit 0 이어야 한다.

**G16 실행** — `P12=<팩토리>/runtime/reports/T-20261108-205807-de9c/scripts`(testing-strategy §16.3 "2026-11-10 재집계 기록" 이 적은 경로, 읽기 전용 스크립트), 저장소 루트에서:
```bash
mkdir -p "$LOG/p12"
python3 -I "$P12/xml_summary.py" apps/api/build/test-results/test "$LOG/p12/xml.json"            # G1 의 XML
(cd apps/web && npx playwright test --list --reporter=json > "$LOG/p12/playwright-list.json")   # 목록만 — 테스트를 돌리지 않는다
python3 -I "$P12/tags.py" "$PWD" "$LOG/p12/xml.json" "$LOG/p12/tags.json"                       # 같은 폴더의 playwright-list.json 을 읽는다
python3 -I "$P12/p12.py" "$PWD" "$LOG/p12/tags.json" "$LOG/p12/p12.md" "$LOG/p12/p12.json"
```
통과 = TS·E2E ID 마다 태그된 테스트 ≥ 1 · §5.1·§5.3 의 AC 중 태그 없음 0 · 정의되지 않은 ID 태그 0 · 태그된 JUnit 케이스 전부 통과. `p12.py` 의 E2E 결과 문구는 스크립트에 고정된 옛 실행이다 — E2E 의 "최신 실행 결과" 는 G8 로 적는다.

## 2. (c) 신규 설치·마이그레이션 C1~C6 — main 체크아웃 루트, 사람 승인
- **C1·G13**(testing-strategy §3.4.1): `docker compose --profile fullstack up -d --wait --build` → installation §3.1 의 `curl` 확인 →
  `docker compose -f docker-compose.yml -f deploy/docker/fullstack/compose.e2e.yml --profile fullstack up -d --wait --build` → `( cd apps/web && E2E_RUN_ID=<소문자·숫자> E2E_BASE_URL=http://localhost:8088 npm run e2e )`.
  빈 볼륨으로 시작하려면 그 전에 installation §6 의 볼륨 삭제 `docker volume rm taskflow-fullstack-mariadb-data taskflow-fullstack-attachments taskflow-fullstack-db-tls taskflow-fullstack-db-ca`
  (데이터 삭제 — 되돌릴 수 없다, backup-recovery §2 의 백업 먼저, 아래 정리의 "내리기" 뒤에만 지워진다, **따로 승인받는 사람의 단계**).
  `up` 바로 전에 dangling 볼륨 기준선: `docker volume ls -q -f dangling=true > "$LOG/dangling-before.txt"`(판정은 정리 증거의 "새 익명 볼륨만" — 아래).
- **개발 DB 오염 0 의 대체 증거**(G13·C1 — testing-strategy §3.4.1 그 글 그대로): `E2E_BASE_URL` 이면 `globalSetup`·`globalTeardown` 의 격리 확인(D-058)이 건너뛰어져
  G8 의 `0 in taskflow` 줄이 없다. 그래서 승인받은 main 체크아웃 단계의 일부로, **SELECT 만·앱 계정으로**:
  - 실행 ID 를 정해 준다(`E2E_RUN_ID=<소문자·숫자>` — 위 명령).
  - ① 실행 전후로 개발 서버의 `taskflow`·`taskflow_e2e` 모든 기본 테이블의 `COUNT(*)` + 행 다이제스트가 같아야 한다. 인코딩은 backup-recovery §5 그대로 — 모든 열을 `|` 로 잇고
    숫자·시간·UUID 는 `CAST(… AS CHAR)`, 문자열·바이너리는 `HEX()`, NULL 은 `~`(그냥 `CONCAT` 하면 NULL 열이 있는 행 전체가 NULL 이 되고 `BIT_XOR` 는 NULL 을 건너뛰어 그 행의 변화가 보이지 않는다),
    SHA-256 의 앞 96비트를 32비트씩 `BIT_XOR`(행 순서 무관). **저장소에 명령이 없다 — 지금의 구현은 팩토리 스크립트다**(체크리스트 문제 F-14):
    `DIGEST=<팩토리>/runtime/reports/T-20261109-203817-a9ce/scripts/db_digest.py`(backup-recovery §4 가 적은 저장소 밖 경로 — 사용법 `<container> <database> <out_file>`, SELECT 만,
    컨테이너 안 앱 계정으로 `docker exec`, 표 이름·수·`BIT_XOR` 값·스키마 지문만 쓴다). 스크립트가 없으면 ① 은 "미실행" 과 이유.
    `before` 전에 개발 DB 에 쓰는 쪽이 없는지 본다 — `lsof -nP -iTCP:8090 -sTCP:LISTEN; lsof -nP -iTCP:8091 -sTCP:LISTEN` 이 비어 있어야 한다
    (개발 `bootRun`·`npm run e2e:api` 재사용 서버 — 있으면 그 단계 동안 다이제스트가 바뀌어 거짓 실패가 난다).
    세 시점 — `before`(풀스택 `up` 전) · `after-e2e`(풀스택 E2E 뒤) · `after-cleanup`(정리 뒤) — 마다 `PHASE` 를 바꿔 돌린다:
```bash
PHASE=before   # 다음은 after-e2e, 그다음 after-cleanup
for db in taskflow taskflow_e2e; do python3 -I "$DIGEST" taskflow-mariadb-1 "$db" "$LOG/digest-$db-$PHASE.txt"; echo "$db $PHASE exit $?"; done
```
    정리 뒤 판정 — 네 `diff` 가 모두 exit 0 이어야 한다:
```bash
for db in taskflow taskflow_e2e; do for p in after-e2e after-cleanup; do diff -q "$LOG/digest-$db-before.txt" "$LOG/digest-$db-$p.txt"; echo "$db $p diff exit $?"; done; done
```
    exit 1 이 나온 쌍은 그 `db`·`p` 로 `diff "$LOG/digest-$db-before.txt" "$LOG/digest-$db-$p.txt"` 를 돌려 달라진 표 줄을 적는다 — 파일은 표 이름·수·`BIT_XOR` 값·스키마 지문만 담아
    행 값이 실리지 않는다. 누가 썼는지의 판정은 Queen.
  - ② 이번 실행의 계정 수(`users.email` 이 `e2e-%@taskflow.test` 이고 `-<run>-`·`-<run>@` 포함 — `apps/web/e2e/support/global-teardown.ts` `accountsOfRun` 과 같은 조건)가
    `taskflow`·`taskflow_e2e` 에서 0, `taskflow_fullstack` 에서 실행이 만든 수여야 한다. 개발 서버에 `taskflow_fullstack` 이 없고 풀스택 서버에 `taskflow`·`taskflow_e2e` 가 없는 것도 본다.
  - 조회 형태(비밀번호는 컨테이너 안 변수로만 — 명령·로그에 값을 쓰지 않는다): 개발 서버는 E2E 런처와 같은
    `docker compose exec -T mariadb sh -c 'MYSQL_PWD="$MARIADB_PASSWORD" mariadb --user="$MARIADB_USER" --batch --skip-column-names --database="$1" -e "$2"' q <db> "<SELECT …>"`(`start-api.ts` `QUERY_SCRIPT`),
    풀스택 서버는 installation §3.2 의 `docker compose exec -T fullstack-db sh -c 'mariadb -u"$MARIADB_USER" -p"$MARIADB_PASSWORD" "$MARIADB_DATABASE" -N -e "…"'`.
- **C2**: installation §3.2 의 두 명령(api 로그의 `Successfully applied`·`flyway_schema_history`). 기대 수 = `ls apps/api/src/main/resources/db/migration/V*__*.sql | wc -l` — 체크리스트의 수와 다르면 체크리스트 문제로 적는다.
- **C3** = G1 결과, **C4** = G8 결과(`recreated empty` · `9 Flyway migrations applied` 줄 — 수는 C2 와 같다).
- **C5**: 볼륨을 지우지 않고 다시 `up` 한 뒤 `docker compose logs --no-log-prefix api | grep 'No migration necessary'`.
- **C6**: operations §10 — 새 마이그레이션이 없는 base 이면 "미검증"((g) L21).
- **정리 — 따로 승인받는 명령**: `docker compose --profile fullstack rm --stop --force -v web api fullstack-db fullstack-db-tls` · `docker network rm taskflow_fullstack-edge taskflow_fullstack-db`.
  **`docker compose down` 금지**(개발 `mariadb`·`mailpit` 까지 지운다). 정리 증거(§3.4.1): `docker inspect …`(§0) 결과가 기준선과 같고(`diff` exit 0),
  볼륨 `taskflow-mariadb-data` 가 있고(`docker volume inspect taskflow-mariadb-data`), ① 의 다이제스트가 같고,
  **새 익명 볼륨 0**. 방식: **새 익명 볼륨만 판정한다** — `rm -v` 뒤에는 이름 있는 `taskflow-fullstack-*` 볼륨도 dangling 으로 나오므로(신규 설치 경로) 빼고 본다.
  installation §6 의 볼륨 삭제는 이 판정에 넣지 않는다(따로 승인받는 명령 그대로):
```bash
comm -13 <(sort "$LOG/dangling-before.txt") <(docker volume ls -q -f dangling=true | sort) | grep -vE '^taskflow-fullstack-' > "$LOG/dangling-new.txt"
[ -s "$LOG/dangling-new.txt" ] && xargs docker volume inspect -f '{{.Name}} {{.CreatedAt}}' < "$LOG/dangling-new.txt"   # 아무것도 나오지 않아야 한다
```
  줄이 나오면 exit 만 적지 말고 볼륨 이름과 CreatedAt 을 적는다. 다른 세션의 Testcontainers 가 이 사이에 익명 볼륨을 만들 수 있다 — CreatedAt 이 풀스택 단계 밖이면 그렇게 적고 판정은 Queen 이 한다.

## 3. (d) 보안 S1~S2 — 다시 검토하지 않고 최신 결과를 읽는다
- **S1**: `docs/development/security-review.md` 의 가장 최근 Phase 8 검토 절(지금은 "# Phase 8 (P8-T20) — 2단계" P8-10~P8-21 과 조치 상태 P8-22 — D-113·D-114. 결함 표·실행 결과·결론 줄)에서 **미해결** CRITICAL·HIGH 수를 센다. 그 뒤의 수정 카드는 decision-log 로 대조한다.
  검토를 다시 돌리는 것은 이 스킬의 범위가 아니다(`taskflow-security-review`). 증거 = 절 번호와 결론 줄(문서 읽기).
- **S2**: 대상은 체크리스트 S2 의 집합 — testing-strategy §13.9.1 16행의 63 클래스(이름으로 찾은 42 + security-review P8-17 지도의 21) + 2026-11-08 뒤 새로 생긴 보안 테스트
  (`git diff --name-only --diff-filter=A 0d10b94 HEAD -- apps/api/src/test/java/com/taskflow/security/` 의 `*Test.java` — 도우미 `RealHttpBrowser`·`SecurityWorld` 는 뺀다 — 와 그 뒤 카드가 모듈 패키지에 더한 보안 테스트).
  새 클래스마다 가드 기록(security-review "가드 깨뜨려 보기" 절·decision-log·current-status·testing-strategy §13.9·§14.2 의 클래스 이름과 빨강)을 찾는다 — 기록 빠진 클래스 0.
- 체크리스트의 "남은 위험" 표는 S1 이 다시 판정한다 — 상태가 바뀐 행은 보고에 출처와 함께 적는다.

## 4. (e) 의존성 점검 E1~E4 — 보내는 것을 적는다
- **E1**(ci.yml api 잡의 세 단계 "Java 의존성 목록"·"… 전체"·"… 런타임" 을 로컬에서 같은 내용으로): ci.yml 이 만드는 `lock.init.gradle`·`osv-scanner.toml`·`policy.jq` 를 그대로 옮겨 쓴다.
```bash
mkdir -p "$LOG/java-deps/all" "$LOG/java-deps/runtime"
python3 - .github/workflows/ci.yml "$LOG/java-deps" <<'EOF'
import re, sys, pathlib, textwrap
src = pathlib.Path(sys.argv[1]).read_text(); out = pathlib.Path(sys.argv[2])
for name, tag in [('lock.init.gradle', 'GRADLE'), ('osv-scanner.toml', 'TOML'), ('policy.jq', 'JQ')]:
    m = re.search(r'cat > "\$deps/' + re.escape(name) + r"\" <<'" + tag + r"'\n(.*?)\n[ ]*" + tag + r'\n', src, re.S)
    (out / name).write_text(textwrap.dedent(m.group(1)) + '\n'); print(name, len(m.group(1).splitlines()), 'lines')
EOF
IMG=$(grep -m1 -oE 'ghcr.io/google/osv-scanner:[^ ]+' .github/workflows/ci.yml)   # 다이제스트 고정 그대로
(cd apps/api && JAVA_DEPS_DIR="$LOG/java-deps" ./gradlew --init-script "$LOG/java-deps/lock.init.gradle" dependencies --write-locks > "$LOG/java-deps/dependencies.txt"); echo "exit $?"
grep -E '^[^#].*[=,](runtimeClasspath|productionRuntimeClasspath)(,|$)' "$LOG/java-deps/all/gradle.lockfile" > "$LOG/java-deps/runtime/gradle.lockfile"; echo "runtime grep exit $?"   # 0 = 런타임 줄 ≥ 1
rc=0; docker run --rm -v "$LOG/java-deps:/deps:ro" "$IMG" scan source --config /deps/osv-scanner.toml -L /deps/runtime/gradle.lockfile --all-packages --format json > "$LOG/java-deps/osv-runtime.json" || rc=$?; echo "osv exit $rc"
P="$LOG/java-deps/policy.jq"; J="$LOG/java-deps/osv-runtime.json"
echo "coords $(grep -c -E '^[^#=]+:[^=]+:[^=]+=' "$LOG/java-deps/runtime/gradle.lockfile")"   # 검사한 런타임 좌표 — ≥ 1
jq -e --arg mode shape -f "$P" "$J" > /dev/null; echo "shape exit $?"                          # 0 = 예상한 JSON 모양
sed -n -E 's/^([^#:=]+):([^:=]+):([^:=]+)=.*$/\1:\2@\3/p' "$LOG/java-deps/runtime/gradle.lockfile" | LC_ALL=C sort -u > "$LOG/java-deps/runtime-expected.txt"
jq -r --arg mode packages -f "$P" "$J" > "$LOG/java-deps/runtime-scanned.raw"; echo "packages exit $?"
LC_ALL=C sort -u "$LOG/java-deps/runtime-scanned.raw" > "$LOG/java-deps/runtime-scanned.txt"
echo "expected $(wc -l < "$LOG/java-deps/runtime-expected.txt" | tr -d ' ') missing $(LC_ALL=C comm -23 "$LOG/java-deps/runtime-expected.txt" "$LOG/java-deps/runtime-scanned.txt" | wc -l | tr -d ' ')"   # expected = coords · missing 0
jq -r --arg mode report -f "$P" "$J"
echo "blocking $(jq --arg mode count -f "$P" "$J") rows $(jq --arg mode rows -f "$P" "$J")"   # 둘 다 숫자 · blocking 0 · rc 1 이면 rows ≥ 1
grep -vE '^[[:space:]]*(#|$)' "$LOG/java-deps/osv-scanner.toml"; echo "toml exit $?"          # 1 = 예외 줄 없음(간단형)
```
  전체(기록만 — ci.yml "Java 의존성 점검 — 전체" 와 같은 꼴: `--all-packages`·런타임 잠금 파일 없음):
  `rc=0; docker run --rm -v "$LOG/java-deps:/deps:ro" "$IMG" scan source --config /deps/osv-scanner.toml -L /deps/all/gradle.lockfile -L /deps/all/buildscript-gradle.lockfile -L gradle.lockfile:/deps/all/settings-gradle.lockfile --format json > "$LOG/java-deps/osv-all.json" || rc=$?; echo "osv all exit $rc"`.
  **통과 = ci.yml "Java 의존성 목록" 단계가 실패하지 않고(Gradle `dependencies --write-locks` exit 0 · 런타임 줄 grep exit 0 — 목록 단계가 실패하는 경우는 모두 실패로 친다)
  실패 정책 2) 의 조건이 모두 성립할 때만**: osv-scanner exit 0 또는 1(≥ 2 는 실패 — 127 도구·네트워크 오류, 128 검사할 패키지 없음) · 런타임 좌표 ≥ 1 · shape exit 0 ·
  런타임 좌표가 모두 출력에 있다(packages exit 0 · expected = coords · missing 0 — `--all-packages`) · blocking·rows 가 숫자 · exit 1 이면 rows ≥ 1 · blocking(CRITICAL·HIGH·UNKNOWN) 0 · 예외 형식(정책 3) — toml 에 주석이 아닌 줄이 없다(간단형). 줄이 있으면 ci.yml "Java 의존성 목록" 단계의
  `awk` 형식 검사(`[[IgnoredVulns]]` 마다 `id`·`effectiveUntil` 날짜·`reason = "D-…"`)를 그대로 돌려 통과해야 한다. 하나라도 어긋나면 "실패" 또는 "판정 불가" 로 적는다.
  **정본은 ci.yml 이다** — 이 줄들은 base `56bca19` 의 ci.yml(P8-T16 2단계 — D-114: `--all-packages` 범위와 좌표 대조, `effectiveUntil` ≤ 오늘(UTC) + 1년)을 옮긴 것이다. `list-complete` 표지는 CI 단계 사이의 표식이라 여기서는 목록 단계의 exit 로 대신한다.
  실행하는 커밋의 ci.yml 실패 정책 주석과 런타임 단계를 먼저 읽고, 여기 없는 검사가 있으면 그대로 더한다. **보내는 것**: Maven 좌표(group:artifact + 버전)만 `api.osv.dev` 로(ci.yml 주석). 잠금 파일은 저장소 밖(`$LOG`)에만 생긴다 — 끝나고 `git status --porcelain` 이 시작 때와 같은지 본다.
- **E2**: `( cd apps/web && npm audit --omit=dev --audit-level=high )` — 통과 = exit 0. **E3**(기록만): `( cd apps/web && npm audit --audit-level=high )`.
  **보내는 것**: `package-lock.json` 의 패키지 이름·버전을 npm 레지스트리의 audit 엔드포인트로. 출력은 요약 줄(건수·등급)만 남긴다.
- **E4**: G15 와 함께 — 원격이 없으면 "미실행".

## 5. (f) 문서
- 저장소 루트에서 체크리스트 (f) 표의 경로마다 파일이 있는지:
```bash
python3 - <<'EOF'
import re, pathlib
sec = pathlib.Path('docs/development/release-checklist.md').read_text().split('## (f)')[1].split('## (g)')[0]
rows = re.findall(r'^\| ([^|]+) \| `([^`]+)` \|', sec, re.M)
for name, path in rows: print('있음' if pathlib.Path(path).is_file() else '없음', path)
print(len(rows), 'rows')
EOF
```
- 표의 비고(⚠)와 그 아래 "문서 간 어긋남" 목록이 지금도 맞는지 해당 문서를 열어 본다 — 고쳐졌으면 "해결(출처)", 아니면 "남음". 읽은 것은 "문서 대조".

## 6. (g) 미완성 기능·운영상 한계
- 행마다 출처(파일·절·결정)가 **아직 그 한계를 적고 있는지** 확인한다. 기계로 볼 수 있는 것부터:
```bash
python3 - <<'EOF'
import re, pathlib
sec = pathlib.Path('docs/development/release-checklist.md').read_text().split('## (g)')[1].split('## (h)')[0]
log = pathlib.Path('docs/development/decision-log.md').read_text()
rows = re.findall(r'^\| (L\d+) \|.*\| ([^|]+) \|$', sec, re.M)
print(len(rows), 'rows', [r[0] for r in rows][:1], '...', [r[0] for r in rows][-1:])
for lid, src in rows:
    missing = [d for d in dict.fromkeys(re.findall(r'D-\d+', src)) if not re.search(r'^## ' + d + r' ', log, re.M)]
    if missing: print(lid, 'decision-log 에 없는 결정', missing)
EOF
```
  나머지(절 내용)는 출처를 열어 읽는다 — "출처 그대로" / "상태 바뀜(새 출처)" / "출처에서 사라짐".
- **한계를 조용히 더하지 않는다.** 새로 보인 한계(예: current-status "미해결 위험·이슈" 에 있고 표에 없는 것)는 보고에 "새 한계 후보 — Queen 결정" 으로만 적는다.

## 7. (h) 태그 준비 — 태그·push 는 사람
- 버전·태그 이름은 사람이 정한다. 이 스킬은 `$LOG/tag-message.txt` 에 **초안만** 만든다: 첫 줄 `<버전 — 사람이 정한다>`, 기준 커밋, (b)~(e) 의 통과·미실행 수와 미실행 이유, 남은 한계 번호.
- `git tag`·`git push` 는 실행하지 않는다(CLAUDE.md §9). `git remote -v` 가 비어 있으면 그대로 적는다 — 원격은 사람이 정한다.
- 원격이 생긴 뒤 첫 원격 CI 결과로 G15·E4 를 채운다.

## 8. 보고 형식
체크리스트의 결과 칸 그대로 — 절마다 표 하나:

| # | 결과 | 일시 | 증거 |
|---|---|---|---|
| G1 | 통과 / 실패 / 기록만 / 미실행(이유) / 미검증(이유) | 시작~끝 KST | exit · 수 · `$LOG/…` 경로 · 실행/문서 대조 구분 |

- "통과" 는 실제로 실행했고 exit·일시·증거가 모두 있을 때만. 실행하지 않은 행은 비우지 않고 "미실행" 과 이유를 적는다. 최근 기록(참고) 값을 옮겨 적지 않는다.
- (f) 는 경로마다 있음/없음, (g) 는 행마다 출처 확인 결과, (h) 는 태그 메시지 초안 경로.
- 끝에 **체크리스트 문제**(명령이 없거나 모호하거나 낡은 행)를 따로 적는다 — 체크리스트 수정은 그 파일의 담당 카드가 한다.
- 실패는 테스트 이름·원인 분류(코드/환경)·재현 명령과 함께, Queen 은 `docs/development/current-status.md` 의 "실패한 테스트" 에 기록한다(`taskflow-test` §5).
