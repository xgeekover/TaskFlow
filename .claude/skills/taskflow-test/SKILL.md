---
name: taskflow-test
description: TaskFlow 전체 검증을 표준 순서로 실행하고 결과를 표준 형식으로 보고한다 — compose DB 상태 확인 → 백엔드 ./gradlew build(단위·Testcontainers 통합·마이그레이션·ArchUnit·계약 드리프트) → 프런트 lint·typecheck·test·build → (선택) Playwright E2E. 기능을 고친 뒤 완료를 선언하기 전, 단계 게이트를 확인할 때, "테스트 돌려줘", "전체 검증", "빌드 확인" 요청 시 사용한다.
---

# TaskFlow 전체 검증

**원칙: 실행하지 않은 테스트를 통과라고 보고하지 않는다.** 실행할 수 없으면 이유와 미검증 범위를 적는다.
로그는 스크래치 디렉터리의 자기 작업 ID 하위 폴더에 남긴다(D-045 — 다른 작업자 파일을 덮어쓰지 않게).

## 1. 사전 확인
```bash
docker info --format '{{.ServerVersion}}'          # Docker 가 떠 있어야 Testcontainers·compose 가 동작
docker compose ps                                  # 저장소 루트. mariadb·mailpit 이 (healthy) 인지
docker compose up -d --wait --wait-timeout 120     # 꺼져 있으면 기동 (다른 프로젝트 컨테이너는 건드리지 않는다)
```

## 2. 백엔드 (`apps/api`)
```bash
cd apps/api && ./gradlew build        # 전역 gradle 금지 — 항상 래퍼. JDK 21 은 toolchain 이 받는다
```
- 결과는 콘솔 요약만 믿지 말고 XML 로 센다:
```bash
python3 - <<'EOF'
import glob, xml.etree.ElementTree as ET
t=f=e=s=0
for p in glob.glob('build/test-results/test/*.xml'):
    r=ET.parse(p).getroot(); t+=int(r.get('tests')); f+=int(r.get('failures')); e+=int(r.get('errors')); s+=int(r.get('skipped'))
    if int(r.get('failures')) or int(r.get('errors')): print('FAIL', r.get('name'))
print(f'tests={t} failures={f} errors={e} skipped={s}')
EOF
```
- 자주 나는 실패와 원인
  - `ContractDriftTest` — 백엔드 엔드포인트·`ErrorCode` 와 `contracts/openapi.yaml` 이 어긋남(D-028). 계약을 몰래 고치지 말고 원인을 보고.
  - `ArchitectureRulesTest` — 계층·모듈 규칙 위반(D-029). 규칙을 끄지 말고 코드를 고친다.
  - `com.taskflow.migration.*` — 마이그레이션·제약 위반. **커밋된 마이그레이션은 수정 금지**, 새 버전으로.
  - 시간 관련 실패 — `Instant` 를 `JdbcValues.utc()` 없이 바인딩했는지(CLAUDE.md §4).

## 3. 프런트 (`apps/web`)
```bash
cd apps/web
npm run lint        # 경고 0 (pre 스크립트가 gen:api 실행)
npm run typecheck   # tsc -b
npm run test        # vitest run
npm run build       # tsc -b && vite build
```
- `gen:api` 실패 = 계약 파일 문법 문제 또는 경로 문제. 생성물(`src/api/generated/`)은 커밋하지 않는다.
- 타입 오류가 계약 변경 때문이면 프런트에서 타입을 손으로 고치지 말고 계약 변경 내용을 확인한다.

## 4. E2E (선택 — 화면 흐름을 바꿨을 때)
```bash
cd apps/web && npm run e2e     # Playwright 가 dev 서버를 띄운다. 백엔드가 필요한 흐름은 API(8090)·DB 를 먼저 띄운다
```
- 끝나면 5173·8090 에 남은 프로세스가 없는지 확인: `lsof -nP -iTCP:5173 -sTCP:LISTEN; lsof -nP -iTCP:8090 -sTCP:LISTEN`

## 5. 보고 형식
| 영역 | 명령 | 결과(실제 출력 기준) |
|---|---|---|
| compose | `docker compose ps` | healthy / 아님 |
| 백엔드 | `./gradlew build` | exit, tests/failures/errors/skipped |
| 프런트 | lint / typecheck / test / build | exit 각각, 테스트 수 |
| E2E | `npm run e2e` | 실행함/안 함(이유), 통과 수 |

실패가 있으면 테스트 이름·원인 분류(코드/환경)·재현 명령을 적고, Queen 은 `docs/development/current-status.md` 의 "실패한 테스트"에 기록한다.
