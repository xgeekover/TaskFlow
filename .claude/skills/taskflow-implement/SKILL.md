---
name: taskflow-implement
description: TaskFlow 기능 하나(수직 슬라이스)를 계약 우선 순서로 구현하는 표준 절차 — 작업 카드·결정 로그·계약 확인 → 백엔드(domain→application→infrastructure→presentation) → 테스트(단위·Testcontainers 통합·권한 부정) → 프런트(생성 타입·Query·RHF/Zod·i18n·화면 상태) → 계약 상태 표시 → 전체 검증. 작업 카드를 받아 기능을 구현할 때 사용한다.
---

# TaskFlow 기능 구현 절차

## 0. 시작 전에 읽는다
1. 작업 카드(수정 가능 파일·금지 파일·완료 조건) — 범위 밖 파일은 건드리지 않는다.
2. `docs/development/decision-log.md` 의 관련 D-항목, `CLAUDE.md` §4 의 ⚠ 항목.
3. `contracts/openapi.yaml` 에서 대상 오퍼레이션(`x-taskflow-phase`)과 요청/응답 스키마·오류 코드, `docs/api/README.md` §17(상태 코드 경계·검사 순서).
4. `docs/requirements/acceptance-criteria.md` 의 관련 AC — 테스트가 이 AC 를 그대로 단언한다.

## 1. 계약이 먼저다
- 구현하다 계약과 다르게 해야 할 이유가 생기면 **멈추고** Queen 에 "계약 변경 제안"을 올린다. 계약에 없는 엔드포인트를 만들지 않는다.
- 작업 카드에 나열된 오퍼레이션이 실제로 동작하고 테스트가 통과하면 그 오퍼레이션의 `x-taskflow-status` 를 `planned` → `implemented` 로 바꾼다(카드에 없는 오퍼레이션은 바꾸지 않는다). 드리프트 테스트가 "implemented ⊆ 실제 매핑"을 강제한다.

## 2. 백엔드 (`apps/api`, 모듈 `com.taskflow.<module>`)
- `domain`: 규칙과 불변식(순수 Java). `application`: 유스케이스·트랜잭션·**권한 검사**(`ProjectAccessService`/워크스페이스 접근 서비스 — 읽을 수 없으면 404, 동작 권한 없으면 403). `infrastructure.persistence`: `JdbcClient` + 명시적 SQL, `Instant` 는 `JdbcValues.utc()`. `presentation.rest`: 컨트롤러·요청/응답 DTO(계약과 필드명·nullable·enum 일치, 알 수 없는 필드는 400).
- 수정은 버전 조건 UPDATE → 0행이면 409 `VERSION_CONFLICT`(존재하면) / 404. 조용히 덮어쓰지 않는다.
- 상위 모듈에 알릴 일은 같은 트랜잭션의 동기 이벤트, 상위 데이터가 필요하면 조회 SPI(ADR-002·architecture-overview). 다른 모듈의 infrastructure·presentation 을 참조하지 않는다.
- 중요한 변경은 활동 이력(`task_activities`, `cause`)·감사 로그(`audit_logs`)에 같은 트랜잭션으로. 비밀번호·토큰·세션·본문 내용을 로그에 남기지 않는다.

## 3. 백엔드 테스트
- 도메인 단위 테스트(JUnit 6 + AssertJ). 통합 테스트는 Testcontainers 싱글턴 베이스, **`@Transactional` 롤백 금지**(실제 커밋 + 테스트마다 고유 사용자·워크스페이스), MockMvc 본문은 UTF-8, CSRF 는 `SpaCsrf` 헬퍼(spring-security-test `csrf()` 금지).
- 권한 부정 테스트 필수: 다른 워크스페이스 사용자 → 404, 권한 부족 역할 → 403, 무인증 → 401, CSRF 없음 → 403 `CSRF_INVALID`. 새 가드는 **일부러 부숴 실패를 확인**한 뒤 원복.
- 목록 정렬의 마지막 키는 `id`(D-045). 시간은 주입된 `Clock`.

## 4. 프런트 (`apps/web`)
- 타입은 `gen:api` 생성물만 쓴다(손으로 쓰지 않음). 호출은 `api`(openapi-fetch, 상대 경로 `/api/v1`, CSRF 헤더 미들웨어).
- 서버 상태 TanStack Query, 필터·정렬·페이지는 URL, 폼은 RHF + Zod(응답 nullable 은 `.nullable()`).
- 모든 문자열 i18n(ko/en 동시 추가 — 키 일치 테스트), 오류 코드는 `Record<ErrorCode, …>` 매핑.
- 화면 상태: 로딩·빈·오류·권한 없음(404/403)·저장 성공·충돌(409 → 최신 데이터 재조회 + 안내). 키보드 접근·포커스 복귀·색 외 단서.

## 5. 마무리
- `taskflow-test` 스킬로 전체 검증을 실행한다.
- 보고: 작업 ID / 변경 파일 / 실행 명령과 실제 결과 / `implemented` 로 바꾼 오퍼레이션 / 계약·결정과 다르게 한 것 / 소유 범위 밖 수정 / 미해결·보안 영향.
