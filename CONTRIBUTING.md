# TaskFlow 기여 가이드

TaskFlow 는 Queen Orchestrator(메인 세션)가 역할별 작업자에게 작업을 나눠 개발한다. 사람이든 에이전트든 같은 규칙을 따른다.
상세 규칙의 정본은 [`CLAUDE.md`](CLAUDE.md) 와 [`docs/development/decision-log.md`](docs/development/decision-log.md) 다. 이 문서는 작업 흐름만 요약한다.

## 1. 작업 흐름
1. **작업 카드를 받는다** — `docs/development/implementation-plan.md`. 카드의 "수정 가능한 파일" 밖은 건드리지 않는다(필요하면 보고서에 "소유 범위 밖 수정"으로 이유를 적는다).
2. **계약 우선** — API 는 [`contracts/openapi.yaml`](contracts/openapi.yaml) 이 정본이다. 계약과 다르게 만들어야 하면 먼저 변경을 제안한다(Queen 승인 → 계약 → 백엔드 → 프런트 → 테스트).
3. **구현** — `.claude/skills/taskflow-implement/SKILL.md` 절차.
4. **검증** — `.claude/skills/taskflow-test/SKILL.md` 절차. 실행하지 않은 테스트를 통과라고 하지 않는다.
5. **보안을 건드렸으면** — `.claude/skills/taskflow-security-review/SKILL.md`.
6. **보고** — 변경 파일 · 실행 명령과 실제 결과 · 계약/결정과 다르게 한 것 · 미해결 문제.

## 2. 완료 정의 (Definition of Done)
코드·문서가 실제로 존재 · 요구사항(AC) 충족 · 관련 테스트 실행 · 결과 기록 · 계약·아키텍처 규칙 위반 없음(ArchUnit·계약 드리프트 테스트 통과) · 보안·권한 영향 검토 · 관련 문서 갱신 · 미해결 문제 보고.

## 3. Git
- 기본 브랜치 `main`. 커밋은 검증을 통과한 단위로, [Conventional Commits](https://www.conventionalcommits.org/) 형식(`feat:`, `fix:`, `docs:`, `test:`, `chore:` …).
- 미커밋 변경을 보존한다. `git reset --hard`·강제 체크아웃·대량 삭제·히스토리 덮어쓰기 금지.
- 원격 push·릴리스 생성·배포는 명시적 승인 없이 하지 않는다.
- 비밀(`.env`)은 커밋하지 않는다. `.env.example` 에는 예시 값만.

## 4. 데이터베이스
- 마이그레이션: `apps/api/src/main/resources/db/migration/V<번호>__<설명>.sql`. **커밋된 마이그레이션은 수정하지 않는다** — 새 버전으로 고친다.
- 같은 프로젝트·같은 Task 무결성은 복합 FK 로 DB 가 강제한다(D-019). 새 제약에는 부정 테스트(`com.taskflow.migration`)를 함께.
- 통합 테스트는 실제 MariaDB(Testcontainers). H2 금지.

## 5. 코드 스타일
- 공통: `.editorconfig`(UTF-8, LF, 들여쓰기 2칸 / Java·Gradle·SQL 4칸).
- 프런트: ESLint(경고 0) + TypeScript strict. UI 문자열은 i18n 키(ko/en 동시 추가).
- 백엔드: Clean Architecture 계층(domain → application → infrastructure/presentation), 모듈 간에는 상대 모듈의 `application` API 만. 의미 없는 인터페이스·과한 패턴을 만들지 않는다.

## 6. 문서
- 한국어로 쓰고 식별자·코드는 영어.
- 결정이 바뀌면 `decision-log.md` 에 새 D-번호로 기록하고, 옛 결정은 지우지 말고 Superseded 표시.
- 진행 상황과 재개 방법은 `docs/development/current-status.md`.
