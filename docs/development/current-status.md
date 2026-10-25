# TaskFlow 현재 상태 (Current Status)

> 다음 Claude Code 세션이 이어서 작업할 수 있도록 Queen 이 갱신한다. 마지막 갱신: 2026-10-25 — **Phase 0·Phase 1 게이트 통과**, 다음은 Phase 2(인증·워크스페이스).

## 재개 지침 (먼저 읽기)
1. `CLAUDE.md` → `docs/development/decision-log.md`(D-001~D-052) → `docs/development/implementation-plan.md` → 이 문서 순서로 읽는다.
2. 원본 요구사항: vault `99_Projects/TaskFlow/TaskFlow - project-prompt.md` (읽기 전용, 저장소로 복사하지 않음).
3. 다음 단계 계획은 `.claude/skills/taskflow-plan/SKILL.md`, 구현은 `taskflow-implement`, 검증은 `taskflow-test`, 보안은 `taskflow-security-review`.
4. 개발 환경: `docker compose up -d --wait`(MariaDB·Mailpit) → `cd apps/api && ./gradlew bootRun`(8090) → `cd apps/web && npm run dev`(5173).
5. ⚠ 오류 코드·권한·상한의 정본은 `contracts/openapi.yaml`(+`docs/api/README.md` §16·§17). 결정을 내릴 때 정본 파일을 **직접** 확인한다(D-047 교훈).

## 현재 단계
- **Phase 0 (환경 점검·실행 계획)** — ✅ 통과 (2026-10-25)
- **Phase 1 (기반 구성)** — ✅ 통과 (2026-10-25, 게이트 8개 중 7개 실측 + `.env.example` 은 사용자 조치 대기)
- **Phase 2 (인증·워크스페이스)** — 다음

## 단계 게이트 판정 근거
### Phase 0
| 기준(원본 §11) | 근거 |
|---|---|
| 기존 작업 보존 | 빈 디렉터리에서 시작(`repository-assessment.md`) |
| 핵심 요구사항·범위 문서화 | `docs/requirements/*` — FR 150(유효 149)·NFR 67·SCR 17·US 79(유효 78)·AC 207(유효 206), 추적표 4종 |
| 의존성·미확정 사항 기록 | 결정 로그 D-001~D-052, ADR-001~012(ADR-009 간트 UI 만 Proposed), 이 문서의 위험 목록 |
| 다음 작업이 명확 | `implementation-plan.md` Phase 2 윤곽·E2E 도입 단계 |
| 문서 간 일관성(P0-T07) | 반증 검토 A(데이터·계약)·B(요구사항·ADR·테스트): CRITICAL 3·MAJOR 25 → P0-T08 로 전부 수정. Queen 재검증(2026-10-25): 요구사항 검사 4종 0건, 테스트 전략 검사 5종 0건, ADR 검사(옛 이름 0·상태 220곳 불일치 0·모듈 간선 42 = 코드), 검토자 A 스크립트 재실행(enum↔CHECK 14쌍 일치, 남은 출력은 의도된 차이·스크립트 오탐), 옛 오류 코드 이름 잔존 = 대응표·결정 기록뿐 |

### Phase 1 (구현 계획 §4 게이트 목록)
| # | 항목 | 결과 (Queen 직접 실행) |
|---|---|---|
| 1 | compose healthy + DB 설정 | mariadb 12.3.3·mailpit v1.32.0 healthy, utf8mb4·uca1400·`+00:00`·READ-COMMITTED |
| 2 | `./gradlew build` 전체 녹색 | **269 테스트 통과**(마이그레이션 69, ArchUnit AR-01~15 19규칙, 계약 드리프트·보안 교차·Problem 계약 적합성 포함), 실패 0·건너뜀 0 |
| 3 | compose DB 에 Flyway 적용 | `bootRun` 시 V1~V9 적용, `flyway_schema_history` 9행 성공, 테이블 34 |
| 4 | 프런트 4명령 + E2E | `npm ci` 0, lint 0, typecheck 0, **test 58 통과**, build 성공, e2e 스모크 1 통과 |
| 5 | 실제 배선 | `/actuator/health` UP(db 포함), Vite 5173 프록시 경유 무인증 `GET /api/v1/projects` → 401 problem+json(9필드), CSRF 없는 POST → 403 `CSRF_INVALID` |
| 6 | 명령 문서화 | README·CLAUDE.md 의 명령을 실행한 것만 "검증됨" |
| 7 | CI | `.github/workflows/ci.yml` 3잡, actionlint 1.7.12 오류 0 — **GitHub 미실행**(원격 없음) |
| 8 | `.env.example` | ⚠ 사용자 전역 설정 `Read(.env.*)` 거부 규칙으로 에이전트가 쓸 수 없음 — 완성본을 사용자가 복사해야 함(아래) |

## 완료 작업 요약
| 작업 | 결과 |
|---|---|
| P0-T01 | 저장소 점검·운영 체계(CLAUDE.md, 에이전트 8종, 결정 로그, 구현 계획) |
| P0-T02~T06 | 요구사항 3종, 아키텍처 개요 + ADR 12, ERD·스키마 명세(34 테이블, MariaDB 실측 169 사례), OpenAPI 3.1.1 계약(88 오퍼레이션 = 원본 48 + 추가 40, ErrorCode 54, 모두 `planned`), 테스트 전략 |
| P0-T07·T08 | 반증 검토 2건 → 결정 D-047~D-052 → 문서 5종 수정 |
| P1-T01 | 백엔드 골격(Boot 4.1.2·JDK 21 toolchain·Testcontainers 2.0.5, problem+json·traceId·헤더 전용 CSRF·denyAll, UUIDv7, 시간 왕복) |
| P1-T02 | Flyway V1~V9 + 마이그레이션·제약 부정 테스트(INV-01~43) |
| P1-T03 | 프런트 골격(라우트 18종 자리 표시, Mantine 9·i18n ko/en·Router 8·Query, openapi-fetch + CSRF·problem 미들웨어) |
| P1-T04 | compose·CI·README 초안·`.dockerignore` |
| P1-T06 | 백엔드 계약 동기화(ErrorCode 54·FieldErrorCode 매핑·알 수 없는 필드 400·UUID 엄격·READ COMMITTED·1020→409·Asia/Seoul 테스트 JVM·ArchUnit AR-01~15) |
| P1-T05 | 통합 검증(위 표), 프런트 E2E 설정 보정(G-01~G-03), 스킬 4종, CONTRIBUTING, README·CLAUDE.md 명령 갱신, V5 리스트 정렬 인덱스(D-051) |

## 다음 작업 (Phase 2 — 인증·워크스페이스, `taskflow-plan` 으로 카드화)
1. **백엔드 identity**: Spring Session JDBC(테이블은 V1 에 있음), `GET /auth/csrf`, 가입(PERSONAL 워크스페이스 생성 이벤트), 로그인(세션 ID·CSRF 교체, principal = 사용자 ID), 로그아웃(공개·멱등 204), `GET /auth/me`, 계정 설정·비밀번호 변경, 재설정 요청/확정(fragment 링크, 커밋 뒤 메일, 전체 세션 무효화), 레이트 리밋(D-047 키·한도, `reset:account` 는 제출 이메일 기준).
2. **백엔드 workspace/team**: 워크스페이스 CRUD·구성원(추가는 가입된 이메일, 역할, 마지막 OWNER, PERSONAL 제한, 상한 D-048), 팀, `WorkspaceAccessService`, 감사 이벤트.
3. **계약 게이트 ③·P-20**: 응답 스키마 검증(networknt 3.0.8)·오퍼레이션별 오류 코드 검사, 구현 오퍼레이션의 `x-taskflow-status: implemented` 전환.
4. **프런트**: 로그인·가입·재설정·워크스페이스 화면, CSRF 부트스트랩(시작·로그인/로그아웃 후 재발급, 403 `CSRF_INVALID` 1회 재시도), 인증 가드, 401 전역 처리, 오류 코드 → 메시지 `Record<ErrorCode,…>`, 계정 언어 설정, E2E 설정 남은 보정(스크린샷·비디오·timezoneId·API webServer).
5. **E2E**: E2E-01(가입·로그인), E2E-03(팀 워크스페이스) + CI e2e 잡.
6. **보안 검토**(`taskflow-security-review`): CSRF·세션·IDOR·레이트 리밋·계정 열거.

## 실행한 빌드·테스트 (Queen 재실행, 최종)
| 일시 | 명령 | 결과 |
|---|---|---|
| 2026-10-25 | `cd apps/api && ./gradlew build` | exit 0 — 269 테스트 통과(마이그레이션 69) |
| 2026-10-25 | `cd apps/web && npm ci && npm run lint && npm run typecheck && npm run test && npm run build && npm run e2e` | 모두 exit 0 — 테스트 58, e2e 1 |
| 2026-10-25 | `./gradlew bootRun` + `npm run dev` + curl | health UP, 프록시 401/403 problem 확인 |
| 2026-10-25 | `docker run rhysd/actionlint:1.7.12 -no-color` | 오류 0 |
| 2026-10-25 | 문서 검증 스크립트(요구사항·테스트 전략·ADR·검토자 A) | 문제 0(의도된 차이·오탐 제외) |

## 실패한 테스트
- 현재 없음. (이력: `ContractDriftTest.errorCodesMatchTheContract` — 백엔드 ErrorCode 12 vs 계약 49→54, 의도된 게이트 → P1-T06 동기화로 해소)

## 미해결 위험·이슈
| 항목 | 상태 / 대응 |
|---|---|
| `.env.example` 미작성 | 사용자 전역 Claude Code 설정의 `Read(.env.*)` 거부 규칙 때문에 에이전트가 쓸 수 없음(우회하지 않음). 완성본: `/private/tmp/claude-501/-Volumes-myDisk-workspace-ai-claude-projects-TaskFlow/b2e2d6c2-90ad-4f1a-ac8f-7336f79b5a44/scratchpad/proposed/env.example` — 스크래치는 세션 임시 폴더라 사라질 수 있다. 사라졌다면 D-036 표로 다시 만든다 |
| Flyway 12.4 ↔ MariaDB 12.3 | "검증된 최신(11.7)보다 새 버전" 경고만, 실제 적용·테스트 정상(D-038) |
| Java 의존성 취약점 점검이 CI 에 없음 | 무료·무계정 도구 부재. 원격 생성 후 Dependabot 또는 Gradle 잠금 + OSV-Scanner 제안 |
| 보드 기본 정렬(우선순위 랭크)·제목 검색 성능 | 활성 Task 수 상한 없음(2,000 은 응답 상한) — Phase 7 성능 시나리오(스키마 명세 §3 Q13·Q3b, U-06) |
| 세션 쿠키 심기(계정 혼동) | Phase 8 보안 강화(D-012a) |
| 깨진 multipart → 500 | Phase 6 에서 400 `MALFORMED_REQUEST`(D-049), multipart 413 vs 경로 404 순서 고정(D-052) |
| ZIP 내부 실행 파일·운영 악성 파일 검사 | 확장자 거부 목록·이중 검사(D-050), 운영 스캐너는 ADR-008 운영 과제 |
| 간트 UI 렌더링 방식 | Phase 5 스파이크(ADR-009 Proposed) |
| 사용량 한도 | 이 세션에서 작업자들이 한도로 두 번 중단됨 — 재개(SendMessage)로 이어감. 동시 작업자 수를 줄이면 중단 시 재로딩 비용이 준다 |

## 외부 승인·자격 증명이 필요한 작업
- 운영 SMTP 자격 증명(비밀번호 재설정 메일 실제 발송) — 개발은 Mailpit
- GitHub 원격 저장소·CI 실제 실행(push 필요) — 로컬에서 같은 명령으로 검증
- 운영 배포·도메인·클라우드 — 범위 밖(승인 필요)
- 라이선스 결정(OpenAPI `info.license` 경고 해소)
