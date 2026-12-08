# ADR-009: Gantt 와 Task Dependency

| 항목 | 내용 |
|---|---|
| 날짜 | 2026-10-25 |
| 근거 결정 | D-022(의존성과 간트), D-018(보관), D-019(복합 FK), D-011(타임라인 응답 상한), D-009(version), D-002(간트 라이브러리는 Phase 5 선정), D-004(접근성 원칙), D-041 P-07(복합 키 순서), D-042(READ COMMITTED — 순환 검사의 전제), D-048 A-04(2,000 은 응답 상한), D-049(Task 당 의존성 100, 원칙 예외 E-3), D-050(의존성 100 의 계수 기준 — 상대가 보관된 것 포함, 양쪽 검사, 복원 시 재검사 없음) |
| 관련 | ADR-011(격리 수준·잠금), ADR-006(폴링), `architecture-overview.md` §3.3·§7, 계약 `addTaskDependency`·`getTimeline`, `docs/database/schema-specification.md` §2.18 |
| 갱신 | 2026-10-25 P0-T08-ADR — 컬럼 이름을 명세에, 오류 코드를 계약에 맞춤 · 2026-11-01 P5-T00 — 간트 UI 렌더링 방식 Accepted(자체 구현, D-067) · 2026-12-06 WBS 카드 WBS-01(`T-20261206-083724-343b`) — §3.7 WBS 부록(요약 Task 의 의존성·조상–자손 간선 거부·`Timeline.tasks` 전위 순서·요약 막대·접기 — D-131·D-132, ADR-014) · 2026-12-08 WBS-14(`T-20261208-090148-0016`) — §3.7 "계획" → "구현"(카드 커밋), 실측·구현에서 정한 화면 세부 |

## 1. 상태

| 부분 | 상태 |
|---|---|
| 의존성 데이터 모델·검증(FS 만, 같은 프로젝트, 자기 참조·중복 금지, 순환 금지와 그 잠금 절차), 일정 검증, 경고만 하고 자동 조정 없음 | **Accepted** (D-022) |
| 순환 검사 범위에 **보관된 Task 의 간선 포함** — 복원은 간선을 만들지 않아 검사가 없으므로 빼면 D-022 의 "순환 금지"가 복원 시점에 깨진다(§3.2) | **Accepted** (D-022 를 지키는 데 필요한 구현 규칙) |
| Task 당 의존성(선행+후행, 상대가 보관된 것 포함) 최대 100 — 추가할 때 양쪽 Task 를 모두 검사 | **Accepted** (D-049, 계약 `addTaskDependency`) |
| 경고 판정식(`DEPENDENCY_SCHEDULE_CONFLICT`), 타임라인의 `milestones`·`truncated`·`today` | 계약에 정의됨 — 이 ADR 은 그것을 따른다 |
| 타임라인 Task 2,000 은 **응답 상한**(`truncated`) — 데이터 상한이 아니다 | **Accepted** (D-011·D-048 A-04) |
| 타임라인 마일스톤·`TaskSummary.milestone` 을 조회 SPI 로 채움(§3.4) | **Accepted(구현 채택)** — 규칙 AR-15 가 P1-T06 이식으로 빌드에 들어갔다(ADR-002). SPI 구현은 Phase 5 |
| 간트 UI 의 접근성 요구(키보드 대안·텍스트 병기) | **Accepted** (D-004, §3.6) |
| **간트 UI 렌더링 방식** | **Accepted** (D-067, P5-T00 2026-11-01) — 자체 구현(HTML 막대 + SVG 화살표 층), 추가 패키지 없음 |

## 2. 문맥과 문제

- 간트는 같은 Task 를 시간축으로 보여 주는 뷰다(리스트·칸반과 같은 모델, CLAUDE.md §2). 일정 변경·의존성 관리가 P1(원본 §18).
- 필수 시나리오 8: 순환 의존 차단. 두 사용자가 동시에 A→B 와 B→A 를 추가하면 각자의 검사에서는 순환이 없어 보인다(경쟁).
- 간트는 마우스 드래그 중심 UI 라 키보드·스크린 리더 사용자가 일정을 바꿀 수 없게 되기 쉽다(D-004 "키보드로 모든 핵심 동작").

## 3. 선택한 결정 — 데이터 모델과 검증

### 3.1 모델 (D-022, D-019)

`task_dependencies`(task 모듈 소유 — 컬럼·제약의 정본은 스키마 명세 §2.18): `id`, `project_id`, `predecessor_task_id`, `successor_task_id`, `type`, `created_by`, `created_at`. 버전 없음(추가·삭제만).

| 제약 | 표현 |
|---|---|
| 같은 프로젝트 | `(project_id, predecessor_task_id) → tasks(project_id, id)`(`fk_task_dependencies__tasks__predecessor`), `(project_id, successor_task_id) → tasks(project_id, id)`(`…__successor`) — 범위 컬럼이 앞(D-041 P-07) |
| 자기 참조 금지 | `ck_task_dependencies__not_self` `CHECK (predecessor_task_id <> successor_task_id)` — API 는 그 전에 422 `DEPENDENCY_CYCLE`(자기 참조 = 길이 1 순환 — 요청만으로 판정되지만 422 인 승인된 예외 E-3, D-049) |
| 중복 금지 | `uq_task_dependencies__predecessor_task_id_successor_task_id` — API 는 409 `DEPENDENCY_ALREADY_EXISTS` |
| 유형 | Finish-to-Start 만. `type` 컬럼 `DEFAULT 'FINISH_TO_START'` + CHECK 고정값(계약 `DependencyType`) — 유형을 늘릴 때는 CHECK 목록만 바꾸는 마이그레이션 |

### 3.2 순환 금지 절차 (D-022)

```
트랜잭션 시작 (READ COMMITTED — D-042, ADR-011 §3.3)
1. SELECT id FROM projects WHERE id = ? FOR UPDATE        ← 첫 문장. 같은 프로젝트의 의존성 변경을 직렬화
2. 두 Task 가 이 프로젝트 소속·미보관인지 확인              ← 경로 Task 읽기 불가 → 404 RESOURCE_NOT_FOUND,
                                                           본문의 선행 Task 가 다른 프로젝트·없음 → 422 TASK_NOT_IN_PROJECT,
                                                           둘 중 하나라도 보관 → 409 TASK_ARCHIVED
3. 같은 쌍이 이미 있으면 → 409 DEPENDENCY_ALREADY_EXISTS
4. 양쪽 Task 의 의존성 수(선행+후행, 상대가 보관된 것 포함) 중 하나라도 100 이면 → 422 LIMIT_EXCEEDED (D-049)
5. 판정에 필요한 간선만 읽는다(보관된 Task 의 간선 포함) — 중복·개수는 두 Task 에 닿은 간선(두 열), 순환은 새 간선의 후행에서 도달
   가능한 부분을 단계별로(깊이 32 를 넘으면 프로젝트 간선을 두 열만 한 번 읽어 메모리에서 마무리 — D-069·P5-FIX-B1. 재귀 CTE 는
   `max_recursive_iterations`(기본 1000) 때문에 쓰지 않는다)
6. DependencyGraph.wouldCreateCycle(edges, P→S)          ← 자기 참조이거나 S 에서 P 에 도달 가능하면 순환
   → 422 DEPENDENCY_CYCLE
7. INSERT (UNIQUE 위반 → 409 DEPENDENCY_ALREADY_EXISTS — 최후 방어선) + 두 Task 에 활동 이력 DEPENDENCY_ADDED
커밋
```

- 오류의 판정 순서는 계약 README §2.2 를 따른다(409 상태 충돌 → 422 도메인 규칙). 422 끼리(상한 4·순환 6)의 순서는 계약이 정하지 않았다 — 구현에서 정해 테스트로 고정하고 계약 담당에 알린다(§8). 자기 참조(A→A)는 요청만으로 판정되지만 422 `DEPENDENCY_CYCLE` 이다(E-3, D-049).
- **6 은 `task.domain` 의 순수 함수**(간선 목록 + 새 간선 → 순환 여부)다. 자기 참조, 2-순환, 긴 사슬, 다이아몬드(순환 아님)를 단위 테스트한다. 그래프 크기는 "활성 Task 2,000"으로 묶이지 않는다 — 그것은 응답 상한이고 데이터 상한이 아니다(D-048 A-04). 간선 수는 Task 당 100(D-049)으로 묶이므로 메모리 DFS 로 충분하다고 보고, 큰 프로젝트의 비용은 Phase 7 성능 시나리오에서 측정한다.
- **보관된 Task 의 간선도 포함(D-022 의 구현 규칙)**: A→B(B 보관), B→C 가 있을 때 C→A 를 허용하면 B 를 복원하는 순간 순환이 생긴다. 복원은 간선을 만들지 않으므로 복원 시 검사가 없다 → 검사 대상에서 빼면 안 된다.
- **격리 수준이 정확성의 일부다**: 1 의 잠금을 얻은 뒤 5 가 **최신 커밋**을 읽어야 한다. REPEATABLE READ 에서는 잠금 전에 만들어진 스냅샷 때문에 방금 커밋된 B→A 를 못 보고 A→B 를 허용할 수 있다 [실측 근거: overview §7.2]. READ COMMITTED 를 전제로 한다(D-042 — 앱 연결이 강제).
- 삭제(`DELETE /tasks/{id}/dependencies/{dependencyId}`)는 순환을 만들 수 없지만, Task 보관과의 경쟁(보관된 Task 의 간선이 지워지고 보관 뒤 이력이 남음 — P5-S-01)을 막으려고 **추가와 같이 프로젝트 행 `FOR UPDATE`**(403 판정 뒤)를 잡는다(D-069 — 처음의 "잠금이 필요 없다"를 정정). 의존성 ID 는 경로의 Task 가 선행·후행 어느 쪽이든 그 Task 의 간선인지 확인한다(다른 Task 의 간선 ID → 404 `RESOURCE_NOT_FOUND`). 두 Task 에 활동 이력 `DEPENDENCY_REMOVED`.
- **간선 상한(D-049)**: Task 당 의존성 100(선행+후행, 상대가 보관된 것 포함, 추가할 때 양쪽 검사 — 계약). 초안의 "프로젝트당 10,000" 제안은 이 결정으로 대체했다. 4 의 검사는 1 의 프로젝트 잠금 안에서 하므로 동시 추가 경쟁에서도 상한을 넘지 않는다.

### 3.3 일정 검증과 경고 (D-022)

- `start_date ≤ due_date`, 둘 다 NULL 허용. 위반 → 422 `INVALID_SCHEDULE`(두 날짜를 모두 보낸 요청도 422 — 승인된 예외 E-3, D-049). DB 도 `ck_tasks__schedule` 로 막는다.
- 의존 관계와 날짜가 어긋나도 **막지 않는다**. 자동 일정 조정도 없다.
- 타임라인 응답의 경고(계약 `TimelineWarning` — 유형 `DEPENDENCY_SCHEDULE_CONFLICT`): **후행 S 의 `startDate` 가 선행 P 의 `dueDate` 보다 이르면** 경고. 둘 중 하나라도 없으면 경고하지 않고, 같은 날은 경고하지 않는다(날짜 단위 FS 는 같은 날 이어서 시작을 허용). 보관된 Task 가 끼면 경고하지 않는다. (초안의 "`startDate` 가 없으면 `dueDate` 로 대신" 확장은 계약에 없어 넣지 않는다.)

### 3.4 타임라인 응답 (task 모듈)

- 계약 `Timeline`: `projectId`, `today`(요청자 시간대의 오늘 — D-007), `tasks`(**보관되지 않은 Task 만** — 일정 없는 Task 포함(미배치 목록용). 계약에 `archived` 필터가 없다), `dependencies`(양쪽 Task 가 모두 포함된 것), `milestones`(보관되지 않은 마일스톤 — 활성 최대 500, D-048 A-23), `warnings`, `truncated`. 필터는 계약의 담당자·미배정·우선순위·마일스톤·검색어(`getTimeline` 파라미터).
- **`milestones` 는 조회 SPI 로 채운다 [구현 채택 — AR-15]** — task 가 milestone 을 부르면 순환(milestone → task 가 이미 있다). task 가 `task.application.spi.TaskMilestoneLookup` 을 정의하고 milestone 모듈이 구현한다(overview §3.3·§4.2 E8, AR-15). `TaskSummary.milestone` 도 같은 SPI 의 ID 묶음 조회로 채운다.
- **간선 응답 상한** 5,000건(D-069): 응답에 담긴 Task 사이의 간선을 의존성 `id` 순으로 앞에서부터 담고, 넘으면 `truncated: true`. `warnings` 는 담긴 간선에서만 계산한다(데이터 상한 아님).
- **응답 상한** 2,000건(D-011): 넘으면 `Timeline.tasks` 정렬 순서(`startDate`(null 은 마지막) → `createdAt` → `id`)로 앞에서부터 2,000건만 담고 `truncated: true`(계약). 데이터 상한이 아니다 — 프로젝트의 활성 Task 수는 제한하지 않는다(D-048 A-04). 빠진 Task 는 리스트(페이지)나 더 좁은 필터로 본다.

### 3.5 일정 변경

- `PATCH /tasks/{id}/schedule` `{startDate, dueDate, version}` — 간트 드래그·리사이즈와 날짜 입력 모두 이 엔드포인트.
- 409 `VERSION_CONFLICT` → 막대를 원래 위치로 되돌리고 충돌 안내, 타임라인 재조회(ADR-011 §3.5).
- 보관된 Task → 409 `TASK_ARCHIVED`.

### 3.6 간트 UI — 어떤 렌더링 방식이든 지킬 것 (Accepted — D-004 원칙)

- **간트 드래그는 보조 수단**이다. 일정은 언제나 Task 상세의 날짜 입력(Mantine DatePicker, 키보드 가능)으로 바꿀 수 있다.
- 간트 왼쪽 표(Task 목록)는 키보드로 탐색·선택할 수 있고, 선택한 Task 의 날짜 편집으로 바로 갈 수 있다.
- 막대는 접근 가능한 이름(제목·기간·상태)을 가진다. 상태는 색 + 아이콘/텍스트.
- 의존성 경고는 색만이 아니라 아이콘·목록으로도 보인다.
- **렌더링 방식: 자체 구현 (Accepted — D-067, P5-T00)**
  - 행·막대는 HTML 요소다. 차트 전체가 탭 정지 1개인 ARIA grid 이고(로빙 tabindex), ↑↓·PageUp/Down·Home/End 로 Task 를
    옮겨 다닌다. 막대는 `role="button"`·`aria-haspopup="dialog"`, 접근 이름 = "제목, 기간(n일 또는 '시작만/마감만 — 1일
    표시'), 상태 이름". Enter/Space → 일정 대화상자(네이티브 날짜 입력, D-063 min/max) → `changeTaskSchedule`. 닫히면 같은
    Task 의 막대로 포커스가 돌아간다(행이 재정렬·가상화로 옮겨져도 Task ID 로 찾는다).
  - 의존성 화살표는 SVG 한 층(`aria-hidden`). 충돌 경고는 화살표 선 모양 + 막대 옆 ⚠ "일정 충돌" 텍스트 + `aria-describedby`
    상세 + 상단 건수 배지 — 색만으로 구분하지 않는다. 마일스톤은 세로선 + ◆ 이름(FR-126).
  - 날짜는 `YYYY-MM-DD` → UTC 일 번호 정수로만 계산한다(지역 `Date`·DST 영향 없음). 오늘 선은 서버 `Timeline.today`.
  - 드래그(이동·양끝 크기 조절)는 Pointer Events + pointer capture, 4 px 이상 움직여야 시작. 실패(409·422·403)는 원위치 +
    안내, 409 는 타임라인 재조회. 드래그한 Task 만 바꾼다(D-022 — 후속 자동 이동 없음).
  - 검증 근거: P5-T00 `spike-report.md`(필수 4종 실측, 2,000건 렌더·스크롤·확대, StrictMode 누수 0, 서울/LA 날짜 일치).


### 3.7 WBS 부록 — 요약 막대와 의존성 [구현 — D-131·D-132·ADR-014, 카드 WBS-03 `95c5050`·WBS-04 `1b95435`·WBS-05 `b5a7171`·WBS-06 `912ff12`·WBS-07 `d13057e`·WBS-11 `f5f2e80`]

Task 트리가 5단계가 되면서(D-128) 이 ADR 의 의존성·타임라인·간트 규칙에 더하는 것. 아래 "카드" 가 구현했다(카드별 main 커밋 — ADR-014 §8, WBS-14 가 적음). 여기 적지 않은 §3.1~§3.6 규칙은 그대로다.

- **의존성은 요약 Task 에도 걸린다**(사용자 결정 Q3): 지금 부모에 걸린 의존성은 그대로 유효하다. **Task 와 자기 조상·자손 사이의 새 간선은 422 `DEPENDENCY_CYCLE`** — 요약의 기간은 자식을 담으므로(D-129) 그 간선은 늘 모순이다(자기 참조가 길이 1 순환인 것과 같은 코드 — §3.2). 판정은 §3.2 의 프로젝트 행 잠금 뒤, 같은 트리 읽기로 한다(모양 변경도 프로젝트 행 배타 잠금이라 트리가 얼어 있다 — D-133). V11 전에 만든 부모–하위 간선은 남는다(지우지 않는다). 카드 WBS-03.
- **이동·부모 변경과 간선**: 새로 조상이 되는 Task(새 사슬 가운데 옛 사슬에 없던 것)와 옮기는 하위 트리 사이에 간선이 있으면 422 `INVALID_PARENT_TASK`. 하위 트리 안의 간선은 관계가 그대로라 막지 않는다. 카드 WBS-04·WBS-05.
- **경고 식은 그대로**: `scheduleConflict` 와 `warnings` 는 같은 식(`TaskPolicies.isScheduleConflict` — 후행 시작이 선행 마감보다 이르면 참, 같은 날은 거짓)을 **저장된** 날짜에 쓴다. 요약의 저장된 날짜는 자식에서 집계된 값이다(D-129) — 그래서 요약이 끼는 간선의 경고도 자식이 바뀌면 같은 트랜잭션 뒤의 값으로 계산된다. 자동 일정 조정은 여전히 없다(D-022). 카드 WBS-06.
- **`Timeline.tasks` 순서**: §3.4 의 `startDate → createdAt → id` 대신 **WBS 전위 순서**(형제는 `wbs_position`, `id` — D-130). 응답 상한 2,000 을 넘으면 **전위 앞부분**을 담고 `truncated: true`(id 만 거른 문장 → 전위 정렬 → 앞 2,000 → 행 문장). 간선(담긴 Task 사이·5,000 상한)·경고 규칙은 그대로. `TaskSummary` 에 `depth`·`wbsCode`·`progress`. 카드 WBS-07.
- **요약 막대**(§3.6 원칙 위에): 대괄호 끝 모양 + 진척 채움 + 글("요약 · 2/3")로 잎 막대와 구분한다(색만으로 아님 — NFR-235, 두 색 스킴 D-121 의 새 CSS 변수). **끌기·크기 조절 손잡이가 없다** — 날짜가 파생값이라 `changeTaskSchedule` 은 422 `SCHEDULE_DERIVED` 가 된다. 접근 이름에 "요약" 과 진척, Enter/Space 는 일정 대화상자 대신 읽기 전용 대화상자(파생 날짜 설명·진척·Task 링크). 카드 WBS-11.
- **접기**: 요약 행마다 접기/펼치기 단추(`aria-expanded`, 지금 그리드 키와 같은 규칙). 접힌 자손은 가상화 행에서 빠지고, **끝 하나라도 숨은 화살표는 그리지 않는다**. 경고 목록(건수 배지·목록)은 접힘과 무관하게 그대로 — 숨은 Task 의 경고도 목록에서 찾을 수 있다. 행은 깊이만큼 들여쓰고 제목 칸에 WBS 코드. 일정 없는 Task 패널에도 코드. 카드 WBS-11.
- 측정: 5단계 트리 활성 2,000 프로젝트의 `getTimeline` p95 < 1,000 ms(NFR-236), 문장 수 일정(NFR-237) — 카드 WBS-07·WBS-13. **실측**(WBS-13 `./gradlew perfTest` 1회 36/36, 작업자 수치 — testing-strategy §12 "WBS-13 실행 결과 (2026-12-08)"): `getTimeline` p95 48.5 ms(p50 32.4), 계획 가드 `tasks` SELECT 55 의 전체 훑기 0.
- **구현에서 정한 화면 세부**(D-132 "구현 결과와 확정한 세부"): 타임라인 필터에는 조상 맥락이 없어 부모가 빠진 자식은 깊이만큼 들여쓰지만 뿌리다(WBS-11 리뷰 R5 — 의도) · 막대의 ←/→ 는 리스트 그리드 키를 따른다(WBS-11 리뷰 R4) · 요약 막대의 누름 모델 — 막대 밖에서 놓인 누름·브라우저가 취소한 누름(pointercancel)은 뒤의 보조 기술 클릭을 삼키지 않고, pointercancel 뒤 `CANCEL_GRACE_MS`(500 ms) 안의 클릭만 떠도는 클릭으로 본다(DEF-20261113-04 — `GanttRow.tsx`, WBS-14).

## 4. 대안

### 4.1 의존성 검증 방식의 대안

| 대안 | 기각 이유 |
|---|---|
| 잠금 없이 검사 후 INSERT | 동시에 A→B, B→A 를 넣으면 둘 다 "순환 없음"을 보고 통과한다(필수 시나리오 8 위반) |
| SERIALIZABLE 격리로 해당 트랜잭션 실행 | 범위 잠금·교착이 늘고, 실패를 재시도로 처리해야 한다. 프로젝트 행 하나를 잠그는 편이 단순하고 예측 가능하다 |
| 재귀 CTE(`WITH RECURSIVE`)로 DB 에서 도달성 검사 | 가능하지만 잠금 문제는 그대로이고, 순환 판정 로직이 SQL 에 숨어 단위 테스트가 어렵다. 메모리 DFS(상한 2,000 Task)로 충분 |
| DB 트리거로 순환 차단 | 동작이 코드에 보이지 않고, 동시성 처리는 결국 잠금이 필요하다 |
| 순환을 허용하고 경고만 | 원본이 순환 참조를 금지(§6 ERD 필수 제약) |
| 보관된 Task 의 간선을 검사에서 제외 | 복원 시 검사 없이 순환이 생긴다(§3.2) |
| 날짜 불일치를 거부·자동 조정 | D-022: 막지 않고 경고만, 자동 조정 없음 — 사용자의 일정 결정을 시스템이 바꾸지 않는다 |

### 4.2 간트 UI 렌더링 — 후보 (Proposed, Phase 5 결정)

#### 후보 — 2026-10-25 npm 레지스트리 실측

| 후보 | 라이선스 | React 19 | npm 패키지 크기(압축 전, 의존성 제외) | 의존성 | ko 로캘 | 키보드·접근성 | 최근 게시 |
|---|---|---|---|---|---|---|---|
| 자체 SVG 구현 | — | 우리 코드 | 0 | 없음(dayjs·Mantine 은 이미 있음) | i18n 키 그대로 | 우리가 설계(완전 통제) | — |
| `@svar-ui/react-gantt` 2.8.1 (2026-11-01 재실측 2.8.2 — 결과는 아래 "결과" 절) | MIT (**별도 상용 PRO 판** 있음 — 기준선·MS Project 가져오기 등은 PRO) | peer `react >=18`, README 에 "ready for React 19" | 약 1.2MB | 16개 `@svar-ui/*` + `date-fns` 3.6.0 | 제공 로캘 `cn`·`en` 뿐(코어 로캘도 `ko` 없음) → 직접 작성 | README 에 언급 없음 → 실측 필요 | 2026-10-12 |
| `frappe-gantt` 1.2.2 | MIT | React 래퍼 없음(바닐라 DOM) → `useEffect` 로 명령형 연동 | 약 250KB | 없음 | `language` 옵션(ISO 639-1) — `ko` 표시 실측 필요 | README 에 언급 없음 → 실측 필요 | 2026-02-25 |

#### 평가 기준

| 기준 | 판정 방법 | 성격 |
|---|---|---|
| **접근성·키보드 대안** | 마우스 없이: Task 선택 → 시작/마감 변경 → 저장, 스크린 리더가 막대의 제목·기간·상태를 읽는가 | **필수 통과** |
| 라이선스 | MIT/Apache 등 허용 라이선스, 필요한 기능이 상용판에 있지 않은가 | 필수 통과 |
| React 19 호환 | StrictMode 이중 마운트·언마운트에서 누수·중복 렌더 없음 | 필수 통과 |
| 날짜 전용 의미 | `YYYY-MM-DD` 가 시간대에 따라 하루 밀리지 않는가(ADR-007 §3.6) | 필수 통과 |
| ko/en | 월·요일·날짜 형식, 우리 i18n 키로 모든 문구 교체 가능 | 높음 |
| 드래그 제어 | 드래그 결과를 우리 API(`…/schedule` + `version`)로 보내고 409 시 되돌릴 수 있는가 | 높음 |
| 대량 렌더 | 응답 상한 2,000건(D-011·D-048 A-04)을 다 채운 타임라인의 스크롤·확대 시 프레임 저하 | 높음 |
| 번들 크기 | 간트 라우트 lazy 청크의 gzip 크기(실측) | 중간 |
| 의존성 화살표·마일스톤 마커·경고 표시 | 우리 응답 형식으로 표현 가능한가 | 중간 |
| Mantine 테마 정합·색 외 구분 | 아이콘·텍스트 병기 가능 | 중간 |
| 유지보수 | 최근 릴리스 간격, 이슈 응답, 의존성 수(공급망 표면) | 중간 |

#### 결정 절차

Phase 5 시작 시 1~2일 스파이크: 세 후보로 같은 시나리오 3개(2,000 Task 렌더, 드래그 일정 변경 + 409 되돌리기, 키보드 일정 변경)를 구현 → 표로 채점 → 선택 결과를 §3.6 에 **Accepted** 로 옮기고 선택 버전을 D-002 에 고정(Queen 승인). 선택되지 않은 후보는 이 절에 기각 이유와 함께 남긴다.
현재 정보로 본 위험: SVAR 은 기능이 가장 많지만 ko 로캘 부재·의존성 17개·접근성 미확인, frappe-gantt 는 React 밖 DOM 조작이라 React 상태와의 동기화 비용, 자체 SVG 는 개발량이 가장 크지만 접근성·로캘·의존성 위험이 가장 낮다.

#### 결과 — P5-T00 스파이크 (2026-11-01, Chromium 156 · Apple M4, 2,000 Task · 의존성 400 · 마일스톤 8)

| 후보 | 판정 | 필수 4종 (접근성 / 라이선스 / React 19 / 날짜) | 기각 이유 |
|---|---|---|---|
| 자체 구현 | **채택** (§3.6, D-067) | 통과 / 통과 / 통과 / 통과 | — |
| `@svar-ui/react-gantt` 2.8.2 | 기각 | **탈락** / 조건부 / 통과 / 통과 | 막대가 Tab 으로 도달 불가(차트 `tabIndex=-1`), role·접근 이름 없음(AX `generic`), 왼쪽 표 Enter 로 편집 불가, `aria-rowindex="0"`(axe critical). 무료판 `init()` 이 markers·unscheduledTasks·conflicts·undo·calendar 를 끈다(`gantt-store` `DataStore.ts:3132-3166`). lazy 청크 89 kB + CSS 22 kB gzip, 설치 패키지 39, 첫 렌더 롱태스크(CPU 4배 494 ms), store 이중화 |
| `frappe-gantt` 1.2.2 | 기각 | **탈락** / 통과 / **탈락** / **부분 탈락** | 접근성 코드 0. `document` mouseup 해제 없음·`destroy()` 없음 → 마운트 5회 DOM 28만·리스너 21만 누수, `SVGElement.prototype` 전역 수정. 오늘 선이 브라우저 시계. 막대 이름 `innerHTML` → 제목 스크립트 실행(XSS). 기본 `move_dependencies: true`(D-022 충돌). 가로 스크롤 35 fps(4배 8.8 fps) |

칸반 드래그(같은 스파이크): 포인터 이벤트 직접 구현 채택. `@dnd-kit/react` 0.5.3(0.x, 33.94 kB, 설치 패키지 8)과
`@dnd-kit/core` 6.3.1(Legacy 동결, 카드 안 버튼 Enter 가로채기, 놓은 뒤 가로 스크롤 초기화)은 기각 — D-067.

## 5. 장점과 단점

| 장점 | 단점 |
|---|---|
| 순환 금지가 경쟁 조건에서도 성립한다(프로젝트 잠금 + 최신 읽기) | 같은 프로젝트의 의존성 추가가 직렬화된다(빈도가 낮아 문제 아님) |
| 순환 판정이 순수 함수라 테스트가 쉽다 | 간선 전체를 읽는다 — Task 당 100 상한(§3.2, D-049)으로 비용을 묶고 Phase 7 에서 측정한다 |
| 경고만 하고 자동 조정을 안 해 사용자 일정이 예기치 않게 바뀌지 않는다 | 일정 충돌 해소는 사용자 몫이다 |
| UI 결정을 실측으로 미뤄 잘못된 라이브러리에 묶이지 않는다 | Phase 5 에 스파이크 시간이 든다 |

## 6. 보안 및 운영 영향

- 의존성 생성·삭제는 Task 쓰기 권한(MEMBER 이상), 두 Task 모두 같은 프로젝트 — 다른 프로젝트 Task ID 는 프로젝트 범위 조회에서 걸러져 404/422(존재 여부 비공개).
- 프로젝트 행 잠금은 의존성 변경에만 쓴다 — 일반 Task 수정은 잠그지 않는다.
- 라이브러리 채택 시 공급망: 정확한 버전 고정(D-002), `npm audit`, 의존성 수를 평가 기준에 포함.

## 7. 변경 시 마이그레이션 영향

| 변경 | 영향 |
|---|---|
| SS·FF·SF 유형 추가 | `type` 컬럼의 CHECK 확장(컬럼은 이미 있다 — 명세 §2.18), 경고 판정식 유형별 분기, 계약 enum |
| 자동 일정 조정 | 새 application 서비스 + 사용자 확인 UI. 연쇄 변경이 여러 Task 의 version 을 올린다 |
| 프로젝트 간 의존성 | 복합 FK 구조 변경 + 권한 모델(두 프로젝트 모두 접근 필요) — 큰 변경 |
| 간트 라이브러리 교체 | 프런트만. 타임라인 API 는 라이브러리와 독립된 형식을 유지한다 |

## 8. 구현 시 확인할 항목

- [x] 마이그레이션 제약 테스트: 다른 프로젝트 Task 간 간선 INSERT → FK 위반, 자기 참조 → CHECK 위반, 중복 → UNIQUE 위반 — 테스트 있음(`migration.TaskConstraintsTest`, P1-T02).
- [x] `DependencyGraph` 단위 테스트(자기·2-순환·긴 사슬·다이아몬드·보관 Task 경유 순환).
- [x] **동시성 테스트**: 두 트랜잭션이 동시에 A→B, B→A 추가 → 정확히 하나만 성공(필수 시나리오 8). REPEATABLE READ 로 바꾸면 이 테스트가 실패하는지도 한 번 확인(가드 부수기, D-030).
- [x] 첫 문장이 `projects … FOR UPDATE` 이고, 그 뒤 간선 조회가 일반 SELECT 여도 최신 커밋을 본다(READ COMMITTED).
- [x] `start > due` → 422 `INVALID_SCHEDULE`, 어긋난 의존 날짜는 저장되고 타임라인 경고에 나온다.
- [x] 보관된 Task 가 끼면 의존성 추가·삭제 409 `TASK_ARCHIVED`, 타임라인 응답에서 빠진다(타임라인은 보관된 Task 를 담지 않는다).
- [x] 같은 쌍 재추가 → 409 `DEPENDENCY_ALREADY_EXISTS`, 자기 참조 → 422 `DEPENDENCY_CYCLE`, 다른 프로젝트·없는 선행 Task → 422 `TASK_NOT_IN_PROJECT`.
- [x] 의존성 100개인 Task(선행 쪽이든 후행 쪽이든)에 추가 → 422 `LIMIT_EXCEEDED`, 상대가 보관된 의존성도 센다(D-049). 상한과 순환이 겹치는 요청의 422 코드 순서를 정해 테스트로 고정했다(계약 미정 — §3.2).
- [x] 타임라인의 `milestones` 와 `TaskSummary.milestone` 이 `TaskMilestoneLookup` 구현(milestone 모듈)으로 채워지고, task 모듈 코드·SQL 에 milestone 참조가 없다(AR-07·AR-15 통과).
- [x] 활성 Task 가 2,000건을 넘는 프로젝트의 타임라인이 `Timeline.tasks` 정렬 순서로 2,000건을 채우고 `truncated: true` 를 돌려준다(응답 상한 — 생성은 막히지 않는다).
- [x] 간트 스파이크 결과표와 선택 근거가 §4.2 에, 선택 결과가 §3.6 에 Accepted 로 기록됐다(P5-T00 · D-067, 2026-11-01).
- [x] 키보드만으로 일정 변경 E2E(흐름 8 의 접근성 변형)가 통과한다.
- 위 항목은 Phase 5 게이트(2026-11-01, current-status "Phase 5 게이트" 표)에서 확인했다 — 근거 테스트: `migration.TaskConstraintsTest`, `task.domain.DependencyGraphTest`, `task.TaskDependencyIntegrationTest`·`TaskDependencyLockIntegrationTest`(REPEATABLE READ 확인 포함 — D-066), `TaskScheduleChangeIntegrationTest`, `TaskTimelineIntegrationTest`·`TaskViewLimitIntegrationTest`, `TaskMilestoneWiringIntegrationTest`(AR-07·AR-15 통과), E2E-08 키보드 대화상자 경로. 422 끼리의 순서는 순환 → 상한(D-066).
