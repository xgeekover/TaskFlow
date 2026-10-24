# 저장소 현황 평가 (Repository Assessment)

- 평가일: 2026-10-25
- 평가자: Queen Orchestrator
- 기준 문서: vault `99_Projects/TaskFlow/TaskFlow - project-prompt.md` (Master Development Prompt)

## 1. 점검 결과

| 점검 항목 (프롬프트 §4) | 결과 |
|---|---|
| 1. 현재 작업 디렉터리 | `/Volumes/myDisk/workspace/ai/claude/projects/TaskFlow` |
| 2. Git 저장소·브랜치 | **Git 저장소 아님** → `git init -b main` 으로 새로 만듦 (원격 없음) |
| 3. 미커밋 변경 | 해당 없음 (빈 디렉터리) |
| 4. README·CLAUDE.md·문서·설정 | 없음 |
| 5. Frontend·Backend·DB·테스트·CI | 없음 |
| 6. 실행 환경·런타임 | 아래 §2 |
| 7. 기존 코드 품질·재사용성 | 기존 코드 없음 — 재사용 대상 없음 |
| 8. 이미 구현된 기능 | 없음 |
| 9. 사용자 작업·미커밋 변경 보존 | 보존할 대상 없음, 디렉터리 외부는 건드리지 않음 |
| 10. 기존 프로젝트 덮어쓰기 | 해당 없음 → 프롬프트 §5 구조로 **새 모노레포** 생성 |

## 2. 실행 환경 (실측)

| 도구 | 버전 | 판단 |
|---|---|---|
| macOS | 26.6.2 (arm64) | — |
| JDK | Temurin 17.0.19 **만** 설치 | Java 21 필수 → Gradle toolchain(foojay resolver)로 JDK 21 자동 프로비저닝. Gradle 데몬 자체는 17 로 실행 가능 |
| Gradle | 9.7.1 (Homebrew) | 래퍼 9.7.1 고정. 전역 `gradle` 대신 항상 `./gradlew` |
| Maven | 설치됨 | 사용하지 않음 |
| Node.js | v24.16.0 | React Router 8 의 최소 요구 22.22 충족 |
| npm / pnpm / yarn | 11.17.0 / 있음 / 있음 | 프롬프트 명령 기준 **npm** 사용 |
| Docker | Desktop 29.5.2, Compose v5.1.3, CPU 10, RAM ≈8GB | MariaDB 컨테이너·Testcontainers 사용 가능 |
| Git | 2.54.0, user.name/email 설정됨 | 로컬 커밋 가능 |
| 디스크 | /Volumes/myDisk 여유 761GB | 충분 |

### 포트 점유 (실측)
| 포트 | 상태 | 조치 |
|---|---|---|
| 8080 | Docker(forge-frontend) 점유 | API 는 **8090** |
| 8081 | java 프로세스 점유 | 사용 안 함 |
| 3306, 5173, 8025, 1025, 8088, 8090 | 비어 있음 | MariaDB 3306, Vite 5173, Mailpit 1025/8025, compose web 8088, API 8090 |

### 이 머신에서 실행 중인 다른 컨테이너
`forge-frontend-1`, `forge-backend-1`, `forge-postgres-1`, `jarvis-postgres` — **건드리지 않는다.** TaskFlow 의 compose 프로젝트명은 `taskflow` 로 분리한다.

## 3. 참고한 과거 경험 (vault)
같은 스택(React + Spring Boot + Testcontainers)의 과거 프로젝트 교훈을 설계에 반영했다. 상세는 `decision-log.md` 의 해당 결정에 근거로 적었다.

| 출처 | 반영한 교훈 |
|---|---|
| Forge — 구현 이력과 밟은 함정 | 래퍼 고정·`./gradlew` 만, Docker 29 + Testcontainers API 협상, **싱글턴 컨테이너**, 프런트 상대 경로 `/api/v1`, 업로드 상한 3계층, MockMvc UTF-8, 로컬 빌드 ≠ 컨테이너 빌드 |
| Forge — 계약과 드리프트 방어 | 계약 → 생성 타입, 오류 코드 소진 검사, 매처 순서 = 인가 순서, 스펙 주장을 실제 요청으로 교차 검증 |
| Forge — 보안 설계와 적대적 검증 | "보안 조치 + 예외"의 트랜잭션 롤백 함정, 반증형 검증 |
| 같은 호스트 다른 포트는 같은 사이트 | SameSite 에만 기대지 않는 CSRF, 라우터 컴포넌트 재사용 시 위험 상태 누수(`key`), 배포 후 청크 404 |
| PlacePick — 구현 현황 | Zod `.optional()` 은 `null` 거부 → 응답 필드 nullable 규칙, i18n ko/en 키 일치 테스트 |
| 병렬 에이전트 worktree 병합 | 공유 파일 끝 덧붙이기 충돌, 충돌 없는 의미 충돌 — 파일 소유권 분리 |

## 4. 결론
- 기존 자산이 없으므로 **보존·통합 위험은 없다.** 위험은 환경 쪽(JDK 21 부재, 포트 점유, Docker 29 호환)이며 각각 결정 D-002·D-003·D-030 으로 대응했다.
- 다음 작업: `implementation-plan.md` 의 Phase 0 작업(요구사항·ADR·ERD·OpenAPI·테스트 전략) → Phase 1 기반 구성.
