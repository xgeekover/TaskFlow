# 대표 규모 시드 (NFR-121)

`representative-seed.sql` 은 요구사항 NFR-121·가정 A-34 의 대표 데이터 규모를 **비어 있는 별도 DB** 에 넣는 순수 SQL 생성기다
(MariaDB 시퀀스 엔진 `seq_1_to_N` + CRC32 해시 — 덤프 파일이 아니다). 성능 점검(`./gradlew perfTest` 의
`RepresentativeScalePerformanceTest`)이 같은 파일을 같은 순서(마이그레이션 → 시드)로 적재해 잰다. 정본은 `docs/development/testing-strategy.md`
§12 와 결정 로그 D-081.

| 파일 | 내용 |
|---|---|
| `representative-seed.sql` | 시드 생성기 — Flyway V1~V11 을 적용한 빈 DB 에서 한 번(약 6~10초) |
| `representative-seed-check.sql` | 표 36개(위키 카드 W3 부터 `wiki_pages`·`wiki_files` 포함 — 시드는 비워 둔다)의 행 수와 `CHECKSUM TABLE` — 같은 기준 날짜로 두 번 적재해 결과가 같은지(결정성) 본다. 끝에 WBS 계층 검사 세 문장(아래 "WBS 계층") |

## 무엇이 들어가나

기준 날짜 `@seed_today = 2026-10-25` 로 적재한 실측(perfTest 와 같은 값 — 날짜가 달라도 행 수는 같다):

| 표 | 행 수 | 비고 |
|---|---|---|
| `users` | 100 | `seed-user-001@example.com` ~ `seed-user-100@example.com` · 언어 ko 80 / en 20 · 시간대 서울 70 · 도쿄·LA·베를린 각 10 |
| `workspaces` · `workspace_members` | 110 · 299 | TEAM 10(`시드 팀 W01`~`W10` — OWNER 1·ADMIN 1·MEMBER 약 18) + 가입이 만드는 PERSONAL 100(OWNER) |
| `projects` · `project_members` | 150 · 631 | TEAM 50(`시드 P101`~`P150`) + 개인 기본 프로젝트 100("내 할 일"/"My Tasks") · 구성원 MANAGER 189·MEMBER 354·VIEWER 88 · 상태 4종(600)·프로젝트 설정(150) |
| `tasks` | 20,000 | 보관 2,002(10%) · 활성 진행 전/중 9,933 · 완료 7,077 · 취소 988 — §12 의 50/35/5/10 · 하위 Task 4,598(보관되지 않은 것 4,132 — 아래 "WBS 계층") · 담당 16,740 · 활성 미완료 중 지연 1,237(12.5%)·임박 472(4.8%)·마감 없음 975 — 요약 날짜가 자식에서 파생돼(D-129) WBS-13 전의 지연 996(10.0%)·임박 486(4.9%)·마감 없음 1,032 에서 움직였다 |
| `task_participants` · `task_dependencies` | 8,436 · 5,617 | 의존성은 같은 프로젝트의 보관되지 않은 Task 사이, 먼저 만든 것 → 나중 것만(순환 없음, Task 당 4 이하). 다단계 프로젝트에는 조상 → 자손 간선이 없다(WBS-13 전 5,779 — 162 뺌) |
| `task_activities` | 38,942 | CREATED 20,000 · ARCHIVED 2,002 · DEPENDENCY_ADDED 11,234(간선마다 둘) · 마일스톤 연결(UPDATED·MILESTONE) 5,706 |
| `custom_field_definitions` · `custom_field_options` | 500 · 500 | TEAM 프로젝트마다 10개(유형 8종 모두 — 선택형 옵션 4·6개) |
| 필드 값 8표 합 | 100,440 | 생성 요청의 값(활동 이력 없음 — 생성 경로가 남기지 않는다) |
| `milestones` · `milestone_tasks` | 150 · 5,706 | TEAM 프로젝트마다 3개(1번은 지난 마감·완료) |
| `task_comments` | 40,239 | 대댓글 9,785 · 수정 1,952 · 삭제 699(본문 NULL) |
| `attachments` | 4,907 | Task 첨부 3,376 + 댓글 첨부 1,531(삭제 87) · **메타데이터만** — 저장소에 파일이 없어 내려받기·미리보기는 실패한다 |
| `notifications` | 51,513 | TASK_COMMENTED 32,270 · TASK_ASSIGNED 11,896 · COMMENT_REPLIED 7,347(앱의 수신자 규칙 그대로) · 읽음 60% |

**WBS 계층**(V11 — D-128·D-129·D-130, 카드 WBS-13 — 위 표와 같은 실측, 확인 SQL ① 의 값):

| 항목 | 값 |
|---|---|
| 프로젝트의 단계 수 | 2단계(최상위 + 하위 Task 10% — V11 전 모양) 106 · 1단계(하위 Task 없음) 36 · **3단계 6**(P103 대표 400·P105·P109 — M 이 본다, P115·P121·P126 — 소음) · **5단계 2**(P104 — M, P131 — 소음) |
| 깊이별 Task (보관되지 않은 것) | 0: 15,402 (13,866) · 1: 2,300 (2,059) · 2: 1,689 (1,523) · 3: 234 (211) · 4: 375 (339) |
| 5단계(깊이 4)에 닿는 트리 | 뿌리 11개 (P104·P131) |
| 요약 Task(보관되지 않은 자식이 있는 보관되지 않은 Task) | 2,077 — 날짜는 자식에서(아래) |
| 한도에 가장 가까운 값 | 부모당 자식 최대 23(한도 200 — 보관 포함) · Task 당 보관되지 않은 자손 최대 87(한도 1,999) |

- **모양**: 2단계 프로젝트(측정 프로젝트 P101·P102·개인 프로젝트 포함)는 WBS-13 전과 같은 해시라 부모·`wbs_position` 이 그대로다(날짜만 아래 집계로
  바뀐다 — 요약 P101 212·P102 173 행). 다단계 프로젝트는 앞 3·5 개가 깊이 0, 1, … 사슬이고, 나머지 Task 의 단계는 해시(3단계 6/24/70 %,
  5단계 3/7/15/30/45 %), 부모는 앞쪽의 가장 가까운 보관되지 않은 한 단계 위 Task 다 — 보관된 Task 는 늘 잎이다. `wbs_position` 은 형제
  묶음(프로젝트의 최상위 / 한 부모의 자식, 보관 포함) 안에서 만든 순서대로 65,536 × 순위(D-130).
- **요약 날짜**(D-129): 보관되지 않은 부모의 시작 = 보관되지 않은 자식의 MIN(COALESCE(start, due)), 마감 = MAX(COALESCE(due, start)) — 날짜 있는
  자식이 없으면 둘 다 NULL. 가장 깊은 부모부터 위로 한 단계씩 계산해(V11 ②(a) 와 같은 식) 넣는다 — 한 번 훑으면 고정점이고, 시드의 가드와
  확인 SQL ③ 이 0행을 확인한다. WBS-13 전 시드는 이 규칙을 1,562 행에서 어겼다(마이그레이션 뒤 적재라 V11 ② 가 돌지 않았다 — 그래서 perfTest 의
  복원이 날짜를 바꿨다, followups R6).
- **앱과 다른 점(둘 — 측정 경로가 읽지 않는다)**: 요약 날짜는 V11 의 한 번 덮어쓰기처럼 넣어 요약의 `version`·`updated_at` 이 그대로이고 활동
  UPDATED(원인 `SUBTASK_ROLLUP`)가 없다 — 앱은 자식을 만들 때마다 부모를 다시 계산하며 둘을 남긴다. 2단계 프로젝트의 부모 → 하위 의존성 349개는
  V11 전에 만든 간선으로 본다(D-131 — 남는다; 새로 만들면 422 `DEPENDENCY_CYCLE`).

**측정 사용자 배치**(§12): `seed-user-001`(M)은 TEAM W01·W02 의 MEMBER(ADMIN 아님) + 개인 워크스페이스 — 프로젝트 12개(활성 2,500 의
`시드 P101 · 활성 2,500` · `시드 P103 · 대표 400` · 그 밖 9개 · 내 할 일)·Task 4,878 에 접근하고, 나머지 15,122 Task(같은 워크스페이스 안의
비구성원 프로젝트 P102·P107·P114 포함)는 M 에게 보이지 않는다. `seed-user-002`(B)는 `시드 P102 · 활성 2,000` 의 MEMBER 다.

## 원칙

- **앱이 만들 수 있는 값만**(예외 — 위 "WBS 계층" 의 앱과 다른 점 둘): 각 행은 앱의 생성 경로 하나가 만들었을 모양이다 — 가입 연쇄(사용자·개인 워크스페이스·기본 프로젝트·기본 상태 4종),
  구성원 추가, Task 생성 요청 하나(최종 상태·담당자·참여자·필드 값·부모 — DONE 이면 `completed_at` = 생성 시각, 활동 CREATED, 담당자가
  생성자와 다르면 TASK_ASSIGNED), 그 뒤의 의존성·마일스톤 연결·댓글·첨부·보관. 담당자는 MANAGER·MEMBER 만, 시각 순서(가입 → 생성 → 후속
  사건 → 보관)도 지킨다. 모든 제약(복합 FK·CHECK·UNIQUE)을 켠 채 넣는다 — 어기면 시드가 실패한다.
- **넣지 않는 것**: 감사 로그(`audit_logs` — 요청 출처의 traceId·IP 를 지어내야 하고 측정 경로가 읽지 않는다), 첨부 바이너리, 마감 임박·지연
  알림(마감 작업이 시드 뒤 첫 실행에서 만든다), 팀·저장된 뷰·전환 규칙·세션.
- **결정성**: 난수를 쓰지 않는다. 같은 `@seed_today` 면 두 번 적재해도 행 수와 `CHECKSUM TABLE` 이 같다. ID 는 UUIDv7 모양(앞 48비트 = 그 행의
  시각)이라 앱의 ID 처럼 시간순이다.
- **기준 날짜**: 세션 변수 `@seed_today`(없으면 서버의 UTC 오늘). 시드의 "지금" 은 그날 03:00 UTC(서울 12:00)이고 모든 시각은 그 전이다. 앱은
  지연·임박을 **요청 시각의 사용자 시간대 오늘**로 판정하므로, 적재한 날과 다른 날에 앱을 띄우면 분포가 그만큼 밀린다.
- **계정 비밀번호는 시험 전용 값** `seed-test-only-Passw0rd` — 100개 계정이 같은 BCrypt(강도 12) 해시를 쓴다. 실제 비밀이 아니다.
- **자동 적재 없음**: 앱·compose·E2E 는 이 시드를 넣지 않는다. 시드 맨 앞의 가드가 개발 DB(`taskflow`)·E2E DB(`taskflow_e2e`)·V11 까지
  마이그레이션이 안 된 DB·데이터가 있는 DB 를 오류(CHECK 4025)로 거부한다. 계층 가드(깊이 0..4·자식 200·자손 1,999·요약 날짜 일치 등)도 같은
  오류로 멈춘다. 실패하면 그 DB 를 지우고 처음부터 다시 한다(멱등이 아니다).

## 실행 (로컬 compose DB — 저장소 루트에서)

> 비밀번호를 명령에 적지 않는다 — 컨테이너 안의 `MARIADB_ROOT_PASSWORD`·`MARIADB_USER`·`MARIADB_PASSWORD`(compose 가 `.env` 에서 넣은 값)를
> 그 셸이 읽는다. DB 이름 `taskflow_seed` 는 예시다(개발 DB 와 다르기만 하면 된다).

```bash
# 0. DB 컨테이너
docker compose up -d --wait

# 1. 빈 DB + 앱 사용자 권한 (root)
docker compose exec -T mariadb sh -c 'exec mariadb -uroot -p"$MARIADB_ROOT_PASSWORD"' <<'SQL'
CREATE DATABASE taskflow_seed CHARACTER SET utf8mb4 COLLATE utf8mb4_uca1400_ai_ci;
GRANT ALL PRIVILEGES ON taskflow_seed.* TO 'taskflow'@'%';
SQL

# 2. 마이그레이션 — 그 DB 를 가리켜 앱을 한 번 띄운다. Flyway 가 V1~V11 을 적용하고 "Started TaskflowApplication" 이 나오면 Ctrl-C.
#    ⚠ V11(WBS)은 WBS-14 전에는 공유·배포 DB·개발 DB taskflow 에 적용하지 않는다(D-128) — 여기서는 새 DB taskflow_seed 에만.
#    (마감 작업을 꺼 둔다 — 빈 DB 에 할 일은 없지만 시드 중에 돌지 않게. 포트는 개발 서버와 겹치지 않게)
(cd apps/api && TASKFLOW_DB_NAME=taskflow_seed TASKFLOW_NOTIFICATION_DUEREMINDER_ENABLED=false SERVER_PORT=8095 \
  ./gradlew bootRun)

# 3. 시드 (앱 사용자) — 기준 날짜를 앞에 붙인다. 빼면 서버의 UTC 오늘
{ echo "SET @seed_today = '2026-10-25';"; cat database/seed/representative-seed.sql; } \
  | docker compose exec -T mariadb sh -c 'exec mariadb -u"$MARIADB_USER" -p"$MARIADB_PASSWORD" taskflow_seed'

# 4. 확인 — 행 수·검사합(같은 기준 날짜로 다른 DB 에 다시 넣으면 같다) + 계층(① 모양 · ② 규칙마다 위반 수 — 모두 0 · ③ 요약 날짜 어긋남 — 0행)
docker compose exec -T mariadb sh -c 'exec mariadb -u"$MARIADB_USER" -p"$MARIADB_PASSWORD" taskflow_seed' \
  < database/seed/representative-seed-check.sql

# 5. (선택) 앱으로 보기 — seed-user-001@example.com / seed-test-only-Passw0rd
#    마감 작업(1분 뒤 첫 실행)이 임박·지연 알림을 만들어 값이 바뀐다 — 확인(4)은 그 전에.
(cd apps/api && TASKFLOW_DB_NAME=taskflow_seed ./gradlew bootRun)

# 6. 지우기 (root)
docker compose exec -T mariadb sh -c 'exec mariadb -uroot -p"$MARIADB_ROOT_PASSWORD" -e "DROP DATABASE taskflow_seed"'
```

- 앱 사용자 이름을 `.env` 에서 바꿨다면 1의 `'taskflow'` 를 그 이름으로 바꾼다.
- 운영 DB 에는 쓰지 않는다(시험 데이터·시험 비밀번호다).
- 웹 서버 없이(`--spring.main.web-application-type=none`) 띄우면 Flyway 는 적용되지만 웹 빈(`HandlerExceptionResolver`)이 없어 기동이
  실패한다(실측) — 2단계는 보통 기동을 쓴다.
- 확인 기록(P7-T03, 2026-11-07): 위 1~6 을 로컬 compose DB(`taskflow_seed_p7t03`)에서 실행했다 — 마이그레이션 9개, 시드 약 6초, 4의 행 수·검사합이
  Testcontainers(perfTest — JDBC)·별도 컨테이너(root — CLI)에 넣은 것과 표 34개 모두 같음, 5에서 `seed-user-001` 로그인 200·프로젝트 12개,
  6 으로 지움. 단, 비밀번호를 컨테이너 변수로 넘기는 `sh -c '… $MARIADB_… …'` 래퍼는 에이전트 실행 환경이 막아 그대로 돌리지 못했고, 같은 단계를
  D-036 의 개발 기본값(`taskflow-dev-root`·`taskflow-dev-password`)을 직접 넣어 실행했다(`.env` 를 바꿨다면 래퍼 형태를 쓴다).

## perfTest 와의 관계

`RepresentativeScalePerformanceTest` 는 Testcontainers 싱글턴 컨테이너에 새 DB `taskflow_representative` 를 만들어 Flyway → 이 파일(JDBC 한
연결, `@seed_today = 2026-10-25`)을 적재하고, 앱 시계를 시드의 "지금"(2026-10-25T03:00:00Z)에서 흐르게 해 잰다 — 실행 날짜와 무관하게 같은
분포·같은 검사합. 적재 직후 `representative-seed-check.sql` 의 계층 세 문장을 그 파일에서 읽어 돌려 위반 0·③ 0행을 단언한다(WBS-13). 마지막에
두 번째 DB 에 다시 적재해 표 36개의 행 수·검사합이 같은지 확인하고 지운다. 결과는
`apps/api/build/reports/performance/RepresentativeScalePerformanceTest.md`(·`-plans.md` — 실행 계획).
