# ADR-001: Modular Monolith 선택

| 항목 | 내용 |
|---|---|
| 날짜 | 2026-10-25 |
| 근거 결정 | CLAUDE.md §2, 원본 요구사항 §2 Architecture, D-001, D-005, D-019, D-019a, D-025, D-029, D-031, D-032, D-038(D-029a `shared` 예외), D-041(P-03 구성원 제거 절차, P-09 `audit_logs` 소유), D-046(값 테이블 소유), D-047(ArchUnit 테스트 파일 `ArchitectureRulesTest`) |
| 관련 | ADR-002(계층·모듈 규칙), ADR-003(DB), `architecture-overview.md` §2·§3·§4 |
| 갱신 | 2026-10-25 P0-T08-ADR — P1-T06 이식 규칙·D-038~D-049 반영 |

## 1. 상태

**Accepted** — 단일 배포 단위 + 14개 패키지 모듈(D-029 · 위키 `wiki` 는 D-123 — 카드 W3). `shared` 는 **같은 계층에서** 어느 모듈이든 쓸 수 있고, `shared` 는 다른 어떤 모듈에도 의존하지 않는다(D-038 D-029a).
**Accepted(구현 채택)** — 모듈 의존 허용 목록과 상향 조회 SPI 규칙(§3.3): Queen 이 P1-T06 에 배정한 ArchUnit 이식으로 `ArchitectureRulesTest` 의 AR-07·AR-15 가 되어 빌드가 강제한다(실제 코드가 정본 — D-047). 결정 로그에 별도 D-번호는 없다(Queen 등록 대상).
**Accepted** — 데이터 소유(§3.4) 중 결정된 것: 사용자 정의 필드 값 테이블 8종은 `customfield` 소유이고 쓰기는 그 application API 로만(D-046), `audit_logs` 는 `shared` 소유·FK 없음(D-041 P-09).
**Proposed** — 테이블 쓰기 소유권의 일반 규칙과 그 정적 검사(§3.4, overview §3.4 W1).

## 2. 문맥과 문제

- 원본 요구사항은 "초기 단계에서 마이크로서비스로 분리하지 않는다"고 못 박았다(§2). 팀은 AI 작업자 여러 명이고, 운영은 단일 서버 수준이다.
- 기능 사이의 **원자성 요구**가 강하다.
  - 회원가입 한 번에 사용자 · PERSONAL 워크스페이스 · 기본 프로젝트 · 기본 상태 4종이 함께 생겨야 한다(D-012) — 4개 모듈.
  - 프로젝트 구성원 제거 = 담당 해제 + 참여 삭제 + 그 사람을 가리키는 USER 필드 값 삭제 + 멤버십 삭제 + 활동 기록이 **보관된 Task 까지 포함해** 한 트랜잭션(D-019a·D-041 P-03) — 3개 모듈(project·task·customfield).
- **무결성을 DB 가 강제**한다: `tasks(project_id, assignee_id) → project_members(project_id, user_id)` 같은 복합 FK 가 모듈 경계를 넘는다(D-019). 이것은 테이블이 한 스키마에 있어야만 가능하다.
- 동시에 병렬 작업자가 서로의 파일을 건드리지 않아야 하고(파일 소유권), 경계가 시간이 지나며 무너지지 않아야 한다.

문제: **하나로 배포하면서도 기능 경계를 지키고, 그 경계를 사람의 규율이 아니라 빌드가 강제하게** 하려면 어떻게 나누는가.

## 3. 선택한 결정

### 3.1 배포와 저장소

| 단위 | 개수 | 내용 |
|---|---|---|
| 백엔드 배포 단위 | 1 | Spring Boot 앱 `apps/api` (Gradle 단일 프로젝트, 래퍼 9.7.1) |
| DB 스키마 | 1 | MariaDB 하나, 스키마는 Flyway 단독 소유(ADR-003) |
| 프런트 | 1 | 정적 번들 `apps/web`, 운영에서 API 와 같은 오리진(overview §2.3) |

### 3.2 모듈 = 최상위 패키지 14개 (D-029 · `wiki` 는 D-123)

`com.taskflow.{shared, identity, workspace, team, project, workflow, customfield, task, milestone, collaboration, attachment, notification, dashboard, wiki}`.
각 모듈의 책임·소유 테이블·공개 API 는 overview §3.1 이 정본이다. 모듈 안 계층은 ADR-002.

### 3.3 모듈 간 통신과 의존 방향 [구현 채택: 허용 목록 = AR-07]

- **하향(상위 → 하위)**: 상대 모듈의 application 공개 API 를 직접 호출한다(같은 JVM, 같은 트랜잭션).
- **상향(하위의 사건에 상위가 반응)**: 하위 모듈이 발행한 이벤트를 상위 모듈이 **같은 트랜잭션의 동기 리스너**로 받는다(overview §4, 규칙 E1~E7).
- **상향 조회(하위의 응답이 상위 데이터를 필요로 함 — 계약의 4곳)**: 하위 모듈이 정의한 읽기 전용 조회 SPI 를 상위 모듈이 구현한다(overview §3.3·§4.2 E8, ArchUnit AR-15). 컴파일 의존은 상위 → 하위 그대로다.
- 네트워크 호출·메시지 브로커·모듈별 DB 는 없다.
- 직접 의존 허용 목록 — 비순환(레벨 L0~L9, overview §3.2 — `wiki` 는 L8):

| 모듈 | 직접 의존 허용 |
|---|---|
| shared | — |
| identity | shared |
| workspace | identity, shared |
| team | workspace, identity, shared |
| project | team, workspace, identity, shared |
| workflow | project, shared |
| customfield | project, shared |
| task | workflow, customfield, project, identity, shared |
| milestone | task, project, shared |
| attachment | task, project, shared |
| collaboration | attachment, task, project, identity, shared |
| notification | collaboration, task, project, identity, shared |
| dashboard | milestone, task, workflow, project, workspace, identity, shared |
| wiki | attachment, workspace, identity, shared |

이 표는 `ArchitectureRulesTest` 의 AR-07(`ALLOWED`)이 글자 그대로 강제한다(ADR-002 §3.3, P1-T06 이식). P0-T08-ADR 검증 스크립트로 이 표·overview §3.1·§3.2·ADR-002 코드 블록·테스트 코드의 간선 42개가 서로 같음을 확인했다. 위키 카드 W3(2026-11-24, D-123 — ADR-013 §3.1)가 `wiki` 줄(간선 4)을 이 표·AR-07·ADR-002·overview §3.1·§3.2 에 함께 넣어 **간선 46개**다(같은 대조로 다시 셌다). 순환이 아닌 새 화살표라도 이 표·AR-07·overview 를 함께 바꾸고 승인을 받는다.

- `shared` 행이 비어 있는 것은 의도다 — `fromModule("shared")` 항목이 없어 `shared` 는 어떤 모듈에도 의존할 수 없다(D-038 D-029a). 반대로 모든 모듈은 `shared` 를 쓸 수 있되 **같은 계층 방향 안에서**다(예: `task.infrastructure → shared.infrastructure` 는 허용, `task.domain → shared.infrastructure` 는 AR-03 이 막는다).

### 3.4 데이터 소유 [일반 규칙 Proposed — 사례는 D-046·D-041 P-09 로 확정]

- 테이블마다 **쓰기 소유 모듈이 하나**다(overview §3.1). 다른 모듈은 그 테이블을 INSERT/UPDATE/DELETE 하지 않는다.
- 결정으로 확정된 사례: 사용자 정의 필드 값 테이블 8종은 `customfield` 가 소유하고 task 는 `customfield` 의 application API 로만 값을 쓴다(D-046), `audit_logs` 는 `shared` 소유(D-041 P-09 — identity·workspace·project·customfield·attachment 가 모두 기록하므로 가장 아래 모듈).
- 읽기는 의존이 허용된 하위 모듈의 테이블까지 조인할 수 있다. 단, 권한 범위는 `accessibleProjectIds` 로만 건다(overview §3.4 R1·R2).
- 모듈 경계를 넘는 복합 FK 는 **의도된 결합**이다. 무결성(우선순위 1)을 서비스 분리 가능성보다 위에 둔 결과다.

### 3.5 단일 인스턴스 운영이 기본

| 단일 인스턴스 가정 | 근거 | 다중 인스턴스 전 조치 |
|---|---|---|
| 레이트 리밋 인메모리 | D-031 | 공유 저장소 |
| `@Scheduled` 알림 작업 | D-032 | ShedLock 등 |
| 로컬 파일 저장소 | D-025 | 공유 볼륨·오브젝트 스토리지 어댑터 |
| 세션 | D-012 | 이미 JDBC — 조치 불필요 |

## 4. 대안

| 대안 | 기각 이유 |
|---|---|
| 마이크로서비스 | 원본 §2 가 금지. 가입·구성원 제거 같은 다중 모듈 원자성이 분산 트랜잭션·사가가 되고, 복합 FK(D-019)를 쓸 수 없어 무결성이 앱 검증으로 약해진다. 운영 비용(배포·관측·네트워크 장애)이 MVP 규모에 비해 크다 |
| 계층 우선 패키지(`controller/ service/ repository/` 전역) | 기능 경계가 드러나지 않아 모듈 의존 규칙을 걸 수 없고, 병렬 작업자의 파일 소유권이 겹친다 |
| Gradle 멀티 프로젝트(모듈마다 서브프로젝트) | 모듈 의존을 **컴파일 단계**에서 강제하는 장점은 크다. 그러나 13개 빌드 설정, Boot 패키징·테스트 설정 분산, 계층 규칙은 어차피 ArchUnit 이 필요하다. MVP 에서는 비용이 이득보다 크다. 패키지가 모듈과 1:1 이라 나중에 옮길 수 있다(§7) |
| Spring Modulith | 기술 스택 밖(사용자 승인 필요). 기본 이벤트 리스너 의미(비동기·커밋 후·새 트랜잭션)가 우리의 같은 트랜잭션 원자성 요구와 반대다. 모듈 검증은 ArchUnit 1.5.1 의 모듈 규칙 API 로 대체 가능함을 확인했다(ADR-002 §3.4) |

## 5. 장점과 단점

| 장점 | 단점 |
|---|---|
| 여러 모듈에 걸친 변경이 DB 트랜잭션 하나로 원자적이다 | 한 모듈의 결함(무거운 쿼리·메모리 누수)이 전체에 영향을 준다 |
| 모듈 경계를 넘는 무결성을 복합 FK 로 DB 가 강제한다 | 모듈 간 복합 FK·읽기 조인 때문에 서비스 추출 비용이 크다(§7) |
| 배포·로그·헬스 체크가 하나라 운영이 단순하다 | 수평 확장 전에 §3.5 의 가정을 해소해야 한다 |
| 모듈 = 패키지라 작업자 파일 소유권과 1:1 로 맞는다 | 경계는 컴파일러가 아니라 ArchUnit 테스트가 지킨다 — 테스트가 빠지면 경계도 사라진다 |

## 6. 보안 및 운영 영향

- **보안**: 공격 표면이 API 프로세스 하나다. 모듈 사이에 네트워크 신뢰 경계가 없으므로 권한 검사는 "요청 진입 시 application 계층에서 한 번, 공용 접근 서비스로"(overview §10)가 전부다 — 내부 호출이라고 검사를 건너뛰는 경로가 생기지 않도록 상위 모듈도 `TaskAccessService`·`ProjectAccessService` 를 거친다.
- **운영**: 단일 프로세스의 커넥션 풀(Hikari 기본 10)을 모든 모듈이 공유한다 → 긴 트랜잭션·트랜잭션 안의 느린 일(BCrypt·메일·파일 I/O)을 금지한다(overview §7.1). 헬스 체크는 `/actuator/health`(DB 포함) 하나(D-033).
- **장애 격리 없음**: 알림 리스너의 예외가 원 변경(예: Task 배정)을 롤백시킨다(D-026 의도). 리스너는 정상 상황에서 예외를 던지지 않게 작성한다.

## 7. 변경 시 마이그레이션 영향

| 변경 | 영향 |
|---|---|
| 모듈 추가·병합·이름 변경 | D-029 수정(Queen) → 허용 목록(§3.3)·AR-01 정규식·AR-07 → overview §3 → 패키지 이동. DB 영향 없음 |
| Gradle 멀티 프로젝트로 전환 | 패키지를 그대로 서브프로젝트로 옮기고 §3.3 표를 `implementation project(':…')` 로 옮겨 적는다. 계층 규칙(AR-02~AR-05, AR-10~AR-14)은 ArchUnit 에 남는다 |
| 모듈 하나를 서비스로 추출 | ① 그 모듈로 가는 상향 이벤트를 아웃박스 + 브로커로 교체(같은 트랜잭션 원자성 상실 → 보상 설계) ② 그 모듈 테이블과의 복합 FK 제거(무결성이 앱 검증으로 약해짐) ③ 그 테이블을 읽는 조인 SQL 을 API 호출로 교체 ④ 권한 서비스 원격화. 비용이 크다는 것을 알고 지금의 결합을 택했다 |
| 다중 인스턴스 운영 | §3.5 표의 조치. 세션은 이미 공유 |

## 8. 구현 시 확인할 항목

- [ ] `apps/api` 가 Gradle 단일 프로젝트이고 실행 가능한 앱이 하나다(P1 골격 — 메인 클래스 `com.taskflow.TaskflowApplication`).
- [ ] 메인 클래스(`@SpringBootApplication`)가 `com.taskflow` 루트에 하나 있고, 그 밖의 모든 클래스가 14개 모듈 패키지 안에 있다(AR-01 통과 — `wiki` 는 카드 W3 부터).
- [x] ArchUnit AR-07 의 허용 목록이 §3.3 표와 같다 — P0-T08-ADR 스크립트로 `ArchitectureRulesTest` 의 `ALLOWED` 와 이 표·overview §3.1·§3.2·ADR-002 코드 블록의 간선 42개 일치 확인(문서 ↔ 코드 대조). 카드 W3 에서 `wiki` 4개를 더해 46개로 다시 대조했다.
- [ ] AR-07·AR-08(순환 금지)이 `./gradlew test` 에서 실행·통과한다(Phase 1 게이트 P1-T05 의 Gradle 보고서로 확인).
- [ ] 다른 모듈의 테이블에 쓰는 SQL 이 없다(리뷰, 선택적으로 SQL 문자열 검사 테스트 — overview §3.4 W1).
- [ ] 가입·구성원 제거 통합 테스트가 여러 모듈의 행을 한 트랜잭션으로 만들고/지우며, 중간 단계 예외 시 아무것도 남지 않음을 확인한다.
- [ ] 단일 인스턴스 가정(§3.5)이 README 의 운영 한계 절에 적혀 있다(Phase 8).
