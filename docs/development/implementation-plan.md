# TaskFlow 구현 계획 (Implementation Plan)

> 교차 결정은 `decision-log.md`, 진행 상태는 `current-status.md`. 이 문서는 **단계·작업·소유권·게이트**를 정한다.
> 작업 카드는 단계 시작 시점에 상세화한다(뒤 단계를 미리 과하게 쪼개지 않는다).

## 1. 단계 개요와 게이트

| Phase | 목표 | 통과 기준(요약 — 프롬프트 §11) | 우선순위 |
|---|---|---|---|
| 0 | 환경 점검·요구사항·ADR·ERD·OpenAPI·테스트 전략·운영 체계 | 기존 작업 보존, 범위·미확정 사항 문서화, 다음 작업이 명확 | — |
| 1 | 기반: FE/BE 빌드, compose(MariaDB), Flyway, 공통 오류, 헬스, 테스트 기반, CI | FE·BE 빌드 성공, DB 기동, 마이그레이션 적용, 테스트 명령 문서화 | P0 |
| 2 | 인증·워크스페이스 | 인증·인가 테스트, 타 워크스페이스 차단, 세션·CSRF 검증, DB 통합 테스트 | P0 |
| 3 | 프로젝트·Task 도메인 | 도메인 규칙, 잘못된 프로젝트 참조 차단, 담당자·참여자 검증, 충돌 테스트 | P0 |
| 4 | 워크플로·사용자 정의 필드 | 타입 불일치·타 프로젝트 필드·필수 필드 차단, 보관 시 값 보존 | P0(필드)/P1(전환 규칙) |
| 5 | 업무 뷰: 리스트·칸반(P0), 간트·의존성·마일스톤(P1) | 뷰 간 일관성, 순환 의존 차단, 일정 검증, 주요 E2E | P0/P1 |
| 6 | 협업: 댓글·첨부(P0), 활동 이력·알림(P1) | 파일 권한, 업로드 검증, 연결 무결성, 알림 중복 방지 | P0/P1 |
| 7 | 통합 대시보드 | 권한 데이터만 집계, 완료/취소 구분, 집계 정확성, 대표 규모 성능 | P0(기본)/P1(지연) |
| 8 | 안정화·배포 준비 | 전체 빌드·필수 테스트, 중요 보안 결함 없음, 신규 설치·마이그레이션, 문서·한계 명시 | — |

**겹쳐 실행 규칙**: Phase 0 설계 산출물에 의존하지 않는 Phase 1 골격 작업(P1-T01, P1-T03, P1-T04)은 Phase 0 문서 작업과 **병렬로 시작**한다(교차 결정은 이미 `decision-log.md` 에 고정). 단 Phase 1 은 Phase 0 이 통과되기 전에는 완료로 표시하지 않는다.

## 2. 파일 소유권 지도 (병렬 충돌 방지)

| 경로 | 소유자 | 비고 |
|---|---|---|
| `CLAUDE.md`, `docs/development/{decision-log,implementation-plan,current-status,repository-assessment}.md` | Queen | 작업자는 제안만 |
| `docs/requirements/**` | product-analyst | |
| `docs/architecture/**`, `contracts/**`, `docs/api/**` | solution-architect | 계약 변경은 Queen 승인 |
| `docs/database/**`, `apps/api/src/main/resources/db/migration/**`, `apps/api/src/test/java/com/taskflow/migration/**`, `database/seed/**` | database-engineer | |
| `apps/api/**` (위 마이그레이션 제외) | backend-engineer | 단계별로 모듈 패키지 단위로 다시 나눔 |
| `apps/web/**` | frontend-engineer | e2e 는 qa-engineer 와 단계별 합의 |
| `docs/development/testing-strategy.md`, `apps/web/e2e/**` | qa-engineer | |
| `apps/api/src/test/java/com/taskflow/security/**`, `docs/development/security-review.md` | security-reviewer | |
| `docker-compose.yml`, `.env.example`, `deploy/**`, `.github/**`, `.dockerignore`, `apps/*/Dockerfile` | devops-engineer | |
| `README.md` | devops-engineer(P1 초안) → Queen 검토 | 실행 명령은 실제 실행한 것만 |
| `CONTRIBUTING.md`, `.editorconfig`, `.gitignore` | Queen | |
| `.claude/**` | Queen | |

## 3. Phase 0 작업 카드

| ID | 목표 | 담당 | 선행 | 수정 가능 | 산출물 | 완료 조건 |
|---|---|---|---|---|---|---|
| P0-T01 | 저장소·환경 점검, 운영 체계 | Queen | — | Queen 소유 파일, `.claude/agents/**` | assessment, decision-log, CLAUDE.md, agents, 이 계획, current-status | 실측 기반, 결정 근거 기록 |
| P0-T02 | 요구사항·스토리·수용 기준 | product-analyst | P0-T01 | `docs/requirements/**` | requirements-v1, user-stories, acceptance-criteria | 핵심 기능 18종·화면 17종·필수 시나리오 15종·E2E 13흐름이 ID 로 추적됨 |
| P0-T03 | 아키텍처 개요 + ADR-001~012 | solution-architect | P0-T01 | `docs/architecture/**` | architecture-overview, ADR 12개 | 결정 로그와 일치, 각 ADR 7개 항목 |
| P0-T04 | ERD·스키마 명세 | database-engineer | P0-T01 | `docs/database/**` | erd-v1, schema-specification | 프롬프트 §6 테이블·제약 전부 + 세션·재설정 토큰 등 필요 테이블, 복합 FK 설계 |
| P0-T05 | OpenAPI 계약 초안 | solution-architect(API) | P0-T01 | `contracts/**`, `docs/api/**` | `contracts/openapi.yaml`, `docs/api/README.md` | 프롬프트 §9 전체 + 화면에 필요한 추가분(변경 제안 목록), 도구 검증 통과 |
| P0-T06 | 테스트 전략 | qa-engineer | P0-T01 | `docs/development/testing-strategy.md` | testing-strategy | 시나리오·E2E → 테스트 ID·단계 매핑, 단계별 게이트 |
| P0-T07 | 문서 간 일관성 반증 검토 | 독립 검토자(읽기 전용) | P0-T02~06 | 없음 | 발견 목록 | 치명/중요 불일치 0 (수정은 원 작성자에게 되돌림) |

## 4. Phase 1 작업 카드

| ID | 목표 | 담당 | 선행 | 수정 가능 | 테스트 명령 | 완료 조건 |
|---|---|---|---|---|---|---|
| P1-T01 | 백엔드 골격: Gradle 래퍼·toolchain 21, Boot 4.1.2 앱, 설정 프로필, 공통 오류(problem+json)·traceId, 보안 기본 체인(CSRF·세션 설정), Actuator 헬스, UUIDv7·Clock·JDBC 시간/UUID 헬퍼, Testcontainers 싱글턴 베이스, ArchUnit 규칙, 계약 드리프트 테스트 골격 | backend-engineer | P0-T01 | `apps/api/**`(마이그레이션 폴더 제외) | `./gradlew build` | 빌드·테스트 통과(Testcontainers 실제 MariaDB), 헬스 UP(DB 포함), 시간·UUID 왕복 테스트 |
| P1-T02 | Flyway 마이그레이션 전체(스키마 명세 기준) + 마이그레이션·제약 테스트 | database-engineer | P0-T04 승인, P1-T01 | 마이그레이션·migration 테스트 | `./gradlew test --tests '*migration*'` | 빈 DB 에 전부 적용, 핵심 제약 부정 테스트 통과 |
| P1-T03 | 프런트 골격: Vite·TS·Router·Query·Mantine·i18n(ko/en)·RHF/Zod, 레이아웃·라우트 뼈대, API 클라이언트(openapi-fetch + CSRF), `gen:api`, Vitest/RTL/Playwright 설정, ESLint | frontend-engineer | P0-T01 (계약은 P0-T05 후 연결) | `apps/web/**` | `npm run lint && npm run typecheck && npm run test && npm run build` | 4개 명령 통과, dev 서버 기동, i18n 키 일치 테스트 |
| P1-T04 | compose(MariaDB 12.3·Mailpit), `.env.example`, MariaDB 설정(utf8mb4), CI 워크플로, 실행 문서 초안 | devops-engineer | P0-T01 | devops 소유 경로 | `docker compose up -d` + 헬스 확인 | DB healthy, utf8mb4·UUID 타입 실측, CI 명령 로컬 실행 |
| P1-T05 | 통합 검증·스킬 작성(`taskflow-*`)·README/CONTRIBUTING·상태 갱신·커밋 | Queen | P1-T01~04 | Queen 소유 + `.claude/skills/**` | 전체 명령 재실행 | Phase 1 게이트 통과 기록 |

## 5. Phase 2~8 작업 윤곽 (단계 시작 시 카드로 상세화)

- **Phase 2** — BE: identity(가입·로그인·로그아웃·me·CSRF·재설정·레이트 리밋·세션 무효화), workspace(생성·조회·구성원·역할), 접근 서비스. FE: 로그인·가입·재설정·워크스페이스 화면, 인증 가드, 오류 매핑, 언어 설정. 보안 검토 + 부정 테스트.
- **Phase 3** — BE: project(CRUD·구성원·설정·보관), task(생성·조회·수정·보관/복원·담당자·참여자·우선순위·일정·하위 Task·활동 이력·낙관적 잠금). FE: 프로젝트 목록·상세, Task 상세/편집, 충돌 처리 UI.
- **Phase 4** — BE: workflow(상태 CRUD·전환 규칙·보관 대체), customfield(정의·옵션·값 저장·검증·보관). FE: 필드 설정 화면, Task 폼의 동적 필드 편집.
- **Phase 5** — BE: 리스트 필터/정렬, board, status 변경, timeline, schedule, dependencies(순환 차단), milestones. FE: 리스트·칸반(dnd)·간트·마일스톤. E2E 1~9.
- **Phase 6** — BE: comments(대댓글), attachments(업로드·미리보기·다운로드·권한), activities, notifications(이벤트·스케줄). FE: 댓글·첨부·알림. E2E 10.
- **Phase 7** — BE: dashboard(overview·my-tasks·overdue·project). FE: 통합 대시보드·내 업무. E2E 11.
- **Phase 8** — 전체 회귀·보안 검토·성능 점검·ko/en 전체 화면 검증·컨테이너 이미지·compose 풀스택·CI·설치/운영/백업 문서·릴리스 체크리스트. E2E 12·13.

## 6. 작업 배정 형식 (모든 작업자 지시에 포함)
작업 ID · 목표 · 선행 조건 · 담당 에이전트 · 수정 가능한 파일 · 수정하면 안 되는 파일 · 입력 계약 · 예상 산출물 · 테스트 명령 · 완료 조건 · 통합 방법.

## 7. 통합·검증 프로토콜 (Queen)
1. 작업자 보고를 그대로 믿지 않는다 — 변경 파일을 열어 보고, 테스트 명령을 Queen 이 **다시 실행**한다.
2. 계약(OpenAPI)·스키마·결정 로그와의 일치를 확인한다.
3. 독립 검토자(반증형)에게 넘겨 치명/중요 결함을 찾는다. 결함은 **원 작업자에게** 되돌린다(새 작업자 아님).
4. 같은 실패를 이유 없이 반복하지 않는다 — 반복 실패는 원인·조치를 decision-log 에 남긴다.
5. 단계 게이트 통과 시 `current-status.md` 갱신 후 로컬 커밋.
