# ADR-008: 파일 저장과 권한 검증

| 항목 | 내용 |
|---|---|
| 날짜 | 2026-10-25 |
| 근거 결정 | D-025(첨부 파일), D-012a(CSRF 헤더 전용), D-013(권한 상속), D-018(보관 Task 읽기 전용), D-024(댓글 소프트 삭제), D-027(첨부 삭제 감사), D-036(`TASKFLOW_STORAGE_DIR`·`TASKFLOW_ATTACHMENT_MAX_FILE_SIZE`), D-041 C-07(`contentType` 127자), D-044(첨부 권한), D-046(댓글 삭제 → 그 댓글 첨부 소프트 삭제), D-048(A-17 재삭제 404, A-20 빈 파일·파일명 정규화, A-23 개수 상한), D-049(검사 순서·파일명 정규화 세부·Task 첨부 100 은 댓글 첨부 포함), D-050(파일명에서 서식 문자 Cf 제거, 형식 이중 검사 — 확장자 거부 목록·확장자↔형식 대응) |
| 관련 | ADR-005(헤더 소유권), `architecture-overview.md` §2.3·§3.3·§7.1, 계약 `uploadTaskAttachment`·`uploadCommentAttachment`·`previewAttachment`·`downloadAttachment`·`deleteAttachment`, `docs/database/schema-specification.md` §2.33 |
| 갱신 | 2026-10-25 P0-T08-ADR — HTTP 상태·검사 순서를 계약에, 컬럼을 스키마 명세에 맞춤, 형식 이중 검사·서식 문자 제거(D-050) 반영 |

## 1. 상태

**Accepted** — 메타데이터·바이너리 분리, `FileStorage` 포트(개발 로컬 FS), 서버 생성 저장 키, 업로드·미리보기·다운로드 권한 검사, 크기 상한, 바이트 기반 형식 판별과 허용 목록 + 확장자 거부 목록 + 확장자↔형식 일치의 **형식 이중 검사**(D-025·D-050 — 어기면 415 `FILE_TYPE_NOT_ALLOWED`), 파일명 정규화에서 제어 문자(Cc)·서식 문자(Cf)를 제거(D-048 A-20·D-050 — RTLO 위장 방지), 미리보기는 래스터 이미지만(그 외 422 `PREVIEW_NOT_SUPPORTED`) + `nosniff` + CSP sandbox, 다운로드 `Content-Disposition: attachment`, 소프트 삭제 + **커밋 뒤 파일 삭제**(D-078·D-079 — D-025 정정), 남은 고아 파일 정리는 P8-T22(기본 꺼짐·드라이런 — D-105), 운영 악성 파일 검사는 문서화만(D-025). 역할별 권한(§3.7 — D-044), 댓글 삭제 시 그 댓글 첨부 소프트 삭제(§3.8 — D-046), 빈 파일 거부·파일명 정규화·개수 상한(D-048 A-20·A-23, D-049), 이미 삭제된 첨부 재삭제 404(D-048 A-17), 검사 순서(§3.3 — 계약 README §2.2, D-049).
**Accepted(구현 채택)** — 댓글 첨부 업로드를 collaboration 이 처리(§3.8): 모듈 허용 목록 AR-07(P1-T06 이식)에서 attachment → collaboration 의존이 없으므로 이 배치가 강제된다.
**Accepted (D-073 — Phase 6 구현 P6-T01, 세부 D-076)** — 업로드의 파일 단계 세부(트랜잭션 밖 임시 파일 → 판정 → 원자적 이동, 실패 시 정리 — §3.3), 판별 방식(자체 시그니처 — §3.4), 저장 키 배치 `<aa>/<bb>/<attachmentId>`(§3.2).
**Accepted (D-148 — 카드 b4ad, 2026-12-21)** — 파일 하나의 상한과 워크스페이스 첨부 용량을 낮출 수 있다(§3.9a): 워크스페이스 값(OWNER/ADMIN), 프로젝트 파일 상한(시스템 관리자 — Task·댓글 첨부만). 서버 값은 상한이자 기본값으로 남는다.
**보류 (D-073)** — 이미지 치수 상한(§3.6)은 MVP 에 넣지 않는다(서버는 디코드하지 않음, 계약에 없는 거부 — 위험 수용, Phase 8 재검토).

## 2. 문맥과 문제

- 원본 필수 시나리오 10: 권한 없는 사용자의 미리보기·다운로드 차단. 파일 업로드 보안 요구 9개(원본 §8).
- 같은 오리진에서 사용자 파일을 서빙하므로 HTML·SVG 가 인라인으로 열리면 **앱 오리진에서 스크립트가 실행**된다(저장형 XSS).
- 클라이언트가 보낸 `Content-Type`·확장자는 거짓일 수 있다. 사용자 파일명에는 `../`·제어 문자·따옴표가 들어올 수 있다.
- 파일 쓰기(파일 시스템)와 메타데이터 쓰기(DB)는 한 트랜잭션으로 묶이지 않는다.

## 3. 선택한 결정

### 3.1 저장 구조

| 무엇 | 어디 | 내용 |
|---|---|---|
| 메타데이터 | `attachments`(attachment 모듈 소유) | `id`, `task_id`, `comment_id`(NULL 허용 — 댓글 첨부), `uploaded_by`(API `uploadedBy`), `file_name`(정규화된 표시·다운로드 이름 — API `fileName`, 경로에 쓰지 않음), `storage_key`(`utf8mb4_nopad_bin`, API 비노출), `content_type`(**바이트 판별 결과**, 소문자·매개변수 없음 — 계약 최대 127자), `size_bytes`(≥ 1 — D-048 A-20), `sha256 BINARY(32)`, `deleted_at`, `deleted_by`, `created_at` — 컬럼·제약의 정본은 스키마 명세 §2.33. `version` 은 없다(소프트 삭제만) |
| 무결성 | 같은 Task | `(task_id) → tasks(id)`, 댓글 첨부는 `(task_id, comment_id) → task_comments(task_id, id)` — 댓글이 **같은 Task** 의 것(D-025, 실측 1452). 저장 키 CHECK 가 `..`·절대 경로·대문자·공백을 거부한다(경로 탐색의 최후 방어선) |
| 바이너리 | `FileStorage` 포트(`attachment.application.port`) | 개발·MVP: 로컬 FS 어댑터(`attachment.infrastructure.storage`), 루트 `TASKFLOW_STORAGE_DIR`(웹 루트 밖) |

### 3.2 저장 키와 경로 [배치 Accepted — D-073]

- 저장 키는 서버가 만든다: `<aa>/<bb>/<attachmentId>` — `aa`·`bb` 는 UUID 의 **무작위 부분**(끝자리) 2글자씩(UUIDv7 앞자리는 시각이라 분산이 안 된다). 사용자 파일명은 경로 어디에도 쓰지 않는다(D-025). 어떤 배치든 스키마 CHECK `^[a-z0-9][a-z0-9/._-]*$`(+ `..` 금지)를 만족해야 한다(명세 §2.33 — 명세의 예시 `2026/10/<uuid>` 도 같은 CHECK 안이다).
- 어댑터는 `root.resolve(key).normalize()` 가 `root` 로 시작하는지 다시 확인한다 — 키가 서버 생성이어도 이중 방어.
- 파일 권한: 컨테이너 비루트 사용자 전용(디렉터리 0700·파일 0600 수준).

### 3.3 업로드 검사 순서 (계약 README §2.2·D-049) 와 처리 단계 [파일 단계 세부 Accepted — D-073·D-076]

오류 코드의 **판정 순서**는 계약의 검사 순서를 따른다: CSRF(403) → 인증(401) → 요청 형식(**경로 → 쿼리 → 본문** — 경로 ID 형식 오류는 404, 본문 오류는 400·413·415) → 리소스 접근(404) → 역할 권한(403) → 상태 충돌(409, 보관은 바깥부터 `PROJECT_ARCHIVED` → `TASK_ARCHIVED`) → 도메인 규칙(422).

| 순서 | 단계 | 실패 시 |
|---|---|---|
| 0 | CSRF: `X-XSRF-TOKEN` **헤더만** 인정 — multipart 본문의 `_csrf` 필드는 무시(D-012a, 첨부 업로드가 쿠키 심기 공격의 대표 표면) | 403 `CSRF_INVALID` |
| 1 | 인증 | 401 `AUTHENTICATION_REQUIRED` |
| 2 | 요청 형식 — 경로: `taskId`·`commentId` 가 UUID 형식(8-4-4-4-12)이 아님 | 404 `RESOURCE_NOT_FOUND`(형식 정보를 드러내지 않음 — D-045) |
| 3 | 요청 형식 — 본문: Content-Type 이 multipart 아님 / multipart 구조 오류 / `file` 파트 없음 / 크기 상한(파일 20MB — 정확히 20MB 허용, multipart 요청 상한) / 빈 파일(0바이트) / 정규화 후 빈 파일명(§3.3.1) / **형식 이중 검사 위반**(§3.4 — 바이트 판별 형식이 허용 목록 밖, 정규화한 파일명의 확장자가 거부 목록에 있음, 확장자가 판별 형식과 맞지 않거나 없음 — D-050) | 415 `UNSUPPORTED_MEDIA_TYPE` / 400 `MALFORMED_REQUEST` / 400 `VALIDATION_FAILED`(`file`, `REQUIRED`) / 413 `PAYLOAD_TOO_LARGE` / 400 `VALIDATION_FAILED`(`file`, `REQUIRED` — D-048 A-20) / 400 `VALIDATION_FAILED`(`file`, `INVALID_VALUE`) / 415 `FILE_TYPE_NOT_ALLOWED` |
| 4 | 리소스 접근: Task(·댓글)를 읽을 수 있는가 — `TaskAccessService` | 404 `RESOURCE_NOT_FOUND` |
| 5 | 역할: Task 첨부 = MEMBER 이상, 댓글 첨부 = 그 댓글 작성자(§3.7) | 403 `ACCESS_DENIED` |
| 6 | 상태 충돌: 프로젝트 보관 → Task 보관 → (댓글 첨부) 댓글 삭제 | 409 `PROJECT_ARCHIVED` / `TASK_ARCHIVED` / `COMMENT_DELETED` |
| 7 | 개수 상한: Task 하나의 삭제되지 않은 첨부 100개(**댓글 첨부 포함**), 댓글 하나 10개 — 둘 다 검사(D-048 A-23, D-049) | 422 `LIMIT_EXCEEDED` |

처리 단계 **[Proposed]** — 파일 I/O 는 트랜잭션 밖, 판정은 위 순서 그대로:

| 단계 | 내용 | 실패 시 |
|---|---|---|
| a | multipart 해석: 컨테이너가 파트를 임시 파일에 받는다(크기 상한은 이 단계에서 413) | 413, 임시 파일은 컨테이너가 정리 |
| b | 임시 파일의 앞부분(및 ZIP 중앙 디렉터리)으로 형식 판별(§3.4) — 위 3단계 | 415 — 임시 파일 삭제 |
| c | 권한·상태 확인(위 4~6단계 — 미리 거르는 것은 최적화, 최종 판정은 e 의 트랜잭션 안) | 404/403/409 — 임시 파일 삭제 |
| d | 최종 키 위치로 이동(같은 파일 시스템의 원자적 rename) | 500, 임시 파일 삭제 |
| e | **트랜잭션**: Task 행 `FOR UPDATE`(댓글 첨부는 댓글 행도 — 개수 상한의 동시성, ADR-011 §3.4) → 보관·삭제 재확인(409) → 개수 상한(422) → 메타데이터 INSERT + 활동 기록 `ATTACHMENT_ADDED` | 롤백 → f |
| f | 롤백되면 이동한 파일을 삭제(트랜잭션 완료 콜백의 롤백 분기) | 삭제 실패는 로그(키만) |

- 파일 I/O(a·b·d)는 트랜잭션 밖이다 — 큰 파일 동안 DB 커넥션을 쥐지 않는다(overview §7.1).
- 프로세스가 d 와 e 사이에 죽으면 **메타데이터 없는 고아 파일**이 남는다(데이터는 깨지지 않고 디스크만 낭비) → 주기적 정리는 P2(남은 고아 정리 — D-025 를 D-078 이 정정: 지운 첨부의 파일은 커밋 뒤 바로 지운다) → **P8-T22 로 구현**(기본 꺼짐·드라이런·유예 24h — operations §7.1, D-105). 반대 방향(메타데이터만 있고 파일 없음)은 이 순서에서 생기지 않는다.
- multipart 의 크기 초과는 서블릿 컨테이너가 본문을 해석하는 단계(컨트롤러 호출 전)에서 나므로, 경로 ID 형식 오류(404)와 크기 초과(413)가 한 요청에 겹치면 413 이 먼저 나올 수 있다 — Phase 6 테스트로 실제 순서를 고정하고 계약 README §2.2 와 다르면 계약 담당에 알린다. 깨진 multipart 는 지금 500 이며 Phase 6 에서 400 `MALFORMED_REQUEST` 로 바꾼다(D-049).

#### 3.3.1 파일명 정규화 (D-048 A-20, 세부는 D-049·D-050 으로 승인 — 계약 `uploadTaskAttachment`)

확장자 검사(§3.4)보다 **먼저** 한다: ① 유니코드 NFC ② 경로 구분자(`/`·`\`), 제어 문자(유니코드 Cc), **서식 문자(유니코드 Cf — 양방향 재정의 U+202A–U+202E·U+2066–U+2069, 영폭 문자 U+200B–U+200D·U+2060·U+FEFF 등)** 제거 — 오른쪽→왼쪽 재정의(RTLO)로 확장자를 위장하는 것을 막는다(`report` + U+202E + `fdp.exe` 는 화면에 `reportexe.pdf` 처럼 보이지만 제거 뒤 `reportfdp.exe` 라 §3.4 에서 거부, D-050) ③ 앞뒤 공백 제거 ④ 비면 400 `VALIDATION_FAILED`(`file`, `INVALID_VALUE`) ⑤ 255자(코드 포인트)를 넘으면 **확장자를 보존해** 기본 이름 쪽을 잘라 255자로(확장자 = 마지막 `.` 부터, 맨 앞 `.` 은 확장자가 아님, 확장자만으로 넘으면 앞에서부터 255자 — 자르는 것은 오류가 아니다). 정규화된 이름은 표시·`Content-Disposition` 에만 쓰고 저장 키와 무관하다(D-025).

### 3.4 형식 판별 — 형식 이중 검사 (규칙 — D-025·D-050, 판별기 구현 방식 — 자체 구현 Accepted, D-073)

클라이언트 `Content-Type` 은 무시한다. 아래 셋을 **모두** 만족해야 하고 하나라도 어기면 415 `FILE_TYPE_NOT_ALLOWED`(D-050, 계약 `uploadTaskAttachment`):

1. **바이트로 판별한** 형식이 허용 목록(아래 표)에 있다.
2. **정규화한** 파일명(§3.3.1 — Cf 제거 뒤라 RTLO 위장이 드러난다)의 확장자가 **거부 목록에 없다** — `exe`·`msi`·`bat`·`cmd`·`com`·`scr`·`ps1`·`sh`·`js`·`mjs`·`jar`·`apk`·`app`·`dmg`·`pkg`·`vbs`·`wsf`·`html`·`htm`·`xhtml`·`svg` 등(전체 목록은 서버 설정).
3. 확장자가 **판별 형식과 맞는다** — `png`=PNG, `jpg`·`jpeg`=JPEG, `gif`=GIF, `webp`=WebP, `pdf`=PDF, `docx`=DOCX, `xlsx`=XLSX, `pptx`=PPTX, `zip`=ZIP(ZIP 바이트라도 `.zip` 만 — `.jar`·`.apk` 거부), 텍스트 바이트는 `txt`·`csv` 이고 이 확장자가 `contentType`(`text/plain`·`text/csv`)을 정한다(바이트로는 둘을 가를 수 없다). 확장자는 대소문자를 구분하지 않고, **확장자가 없으면 맞지 않는 것으로 본다**.

서버는 압축을 풀지 않는다(ZIP·OOXML 의 내용물은 검사하지 않는다 — OOXML 판별은 중앙 디렉터리의 **목록만** 읽는다). 내용물 검사는 운영 악성 파일 검사(§3.10)의 몫이다. Phase 6 보안 검토 항목.

| 형식 | 판별 | 미리보기(inline) | 응답 `Content-Type` |
|---|---|---|---|
| PNG | `89 50 4E 47 0D 0A 1A 0A` | ✓ | `image/png` |
| JPEG | `FF D8 FF` | ✓ | `image/jpeg` |
| GIF | `GIF87a` / `GIF89a` | ✓ | `image/gif` |
| WebP | `RIFF????WEBP` | ✓ | `image/webp` |
| PDF | `%PDF-` | ✗(다운로드만) | `application/pdf` |
| DOCX·XLSX·PPTX | ZIP 시그니처 + 중앙 디렉터리에 `[Content_Types].xml` 과 `word/`·`xl/`·`ppt/` 항목(압축 해제 없이 목록만 읽음) | ✗ | 각 OOXML 타입 |
| ZIP | `PK 03 04`(위 셋이 아닌 ZIP) | ✗ | `application/zip` |
| TXT·CSV | 시그니처 없음 → 확장자 `.txt`·`.csv` + 전체가 유효한 UTF-8 + NUL 바이트 없음 | ✗ | `text/plain; charset=utf-8` / `text/csv; charset=utf-8` |

그 외 전부 거부(415 `FILE_TYPE_NOT_ALLOWED`): 실행 파일, 스크립트, HTML, **SVG**(XML 안 스크립트), XML, JS 등(D-025). 판별기는 `attachment.domain` 의 순수 함수(바이트 → 형식)로 두어 단위 테스트한다. 저장하는 `content_type` 은 소문자·**매개변수 없는** MIME 이다(명세 CHECK, 계약 최대 127자) — `; charset=utf-8` 은 응답 헤더에서만 붙인다.

### 3.5 미리보기·다운로드 응답 (D-025)

| 헤더 | 미리보기 `GET /attachments/{id}/preview` | 다운로드 `GET /attachments/{id}/download` |
|---|---|---|
| 허용 형식 | 래스터 이미지 4종만(`Attachment.previewable=true`), 그 외 형식은 **422 `PREVIEW_NOT_SUPPORTED`**(계약 — 인라인으로 서빙하지 않는다) — 클라이언트는 `previewable` 을 보고 부른다 | 전부 |
| `Content-Type` | 판별 결과 | 판별 결과(`Attachment.contentType`) |
| `Content-Disposition` | `inline; filename*=UTF-8''<퍼센트 인코딩>`(계약) | `attachment; filename*=UTF-8''<퍼센트 인코딩>`(계약, RFC 6266/5987). 파일명은 업로드 때 정규화돼 제어 문자(CR·LF 포함)가 없다(§3.3.1) — 퍼센트 인코딩으로 따옴표도 헤더를 깨지 못한다. ASCII `filename=` 대체를 덧붙일지는 구현 선택 |
| `X-Content-Type-Options` | `nosniff` | `nosniff` |
| `Content-Security-Policy` | `sandbox; default-src 'none'` | `sandbox; default-src 'none'` |
| `Cache-Control` | `private, no-store` | `private, no-store` |

스트리밍으로 보내고(`Content-Length` 포함) 파일 전체를 메모리에 올리지 않는다.

### 3.6 이미지 디코드 폭탄 [보류 — D-073: MVP 에 넣지 않음, Phase 8 재검토]

- 서버는 이미지를 **디코드하지 않는다**(MVP 에 썸네일 없음) → 서버 측 폭탄 위험은 없다.
- 브라우저 보호를 위해 업로드 시 헤더의 가로·세로만 읽어(PNG IHDR, JPEG SOF, GIF 논리 화면, WebP VP8/VP8L/VP8X) 각 변 10,000px 또는 총 50MP 를 넘으면 거부한다(상한은 설정값).

### 3.7 역할별 권한 (D-044 — D-013 상속 규칙의 구체화)

| 동작 | VIEWER | MEMBER | MANAGER | 비고 |
|---|---|---|---|---|
| Task 에 업로드 | ✗ | ✓ | ✓ | Task 쓰기 권한(D-044) |
| 자기 댓글에 업로드 | ✓ | ✓ | ✓ | **그 댓글 작성자만** — VIEWER 작성자 포함(댓글 작성의 일부, D-044) |
| 미리보기·다운로드 | ✓ | ✓ | ✓ | 프로젝트 읽기 권한(보관된 Task 의 첨부도 가능) |
| 삭제 | 업로더 본인 | 업로더 본인 | 누구 것이든 | 업로더 또는 MANAGER(D-044) — 댓글 삭제 규칙(D-013)과 대칭. 감사 로그(D-027)·활동 이력 `ATTACHMENT_DELETED` |
| 보관된 Task | 업로드·삭제 409 `TASK_ARCHIVED`, 미리보기·다운로드는 허용 | | | D-018 |
| 삭제된 첨부 | 미리보기·다운로드·**재삭제** 모두 404 `RESOURCE_NOT_FOUND` | | | 소프트 삭제 — 삭제된 첨부는 어디에도 나오지 않아 없는 것과 같다(D-048 A-17, 댓글 재삭제 204 와의 의도된 차이) |
| 삭제된 댓글에 업로드 | 409 `COMMENT_DELETED` | | | 계약 |

읽을 수 없는 프로젝트의 첨부 ID 는 존재 여부와 무관하게 404 `RESOURCE_NOT_FOUND`(D-010). 역할 부족은 403 `ACCESS_DENIED`.

### 3.8 댓글 첨부 (처리 모듈 — 구현 채택 AR-07, 삭제 연쇄 — D-046)

- `POST /comments/{id}/attachments` 는 **collaboration 모듈**이 처리한다: 댓글이 존재·미삭제·요청자 작성인지 검증한 뒤 `AttachmentService.storeForComment(taskId, commentId, …)` 에 저장을 위임한다. attachment 는 댓글을 모른다(collaboration → attachment 단방향 — 허용 목록 AR-07 에 attachment → collaboration 이 없다, overview §3.3·§4.1 T8).
- 댓글 소프트 삭제(D-024) 시 그 댓글의 첨부도 같은 트랜잭션에서 소프트 삭제한다(D-046 — 댓글 본문도 지운다) — 본문을 지운 댓글의 파일이 계속 내려받아지면 삭제 의도와 어긋난다.
- 댓글 목록 응답은 각 댓글의 첨부 목록을 포함할 수 있다(상위 → 하위 조회, `listByComments(commentIds)` 일괄).

### 3.8a 위키 파일 (노트 — 카드 W7, D-125 · ADR-013 §3.8)

- 위키 페이지의 파일(`wiki_files` — attachment 소유)도 이 ADR 의 규칙을 **같은 코드**로 쓴다: `AttachmentFiles`(업로드 처리 단계 a~e·실패 정리·커밋 뒤 삭제 — `AttachmentService` 에서 뽑아 Task·댓글·위키가 함께 쓴다)와 `FileContentResponses`(§3.5 의 응답 헤더). 저장 키 모양(`StorageKeys.forAttachment`)과 저장소(`FileStorage`)도 같다.
- 댓글 첨부(§3.8)처럼 처리 모듈은 wiki 다: wiki 가 구성원·살아 있는 페이지·삭제 권한(올린 사람 또는 ADMIN/OWNER)을 판정하고 `WikiFileService` 에 위임한다(콜백 `WikiPageFileTarget`). attachment 는 위키 페이지를 모른다 — 모듈 의존은 늘지 않는다.
- 다른 점: 개수 상한은 페이지당 100, 워크스페이스 첨부 용량(D-092)은 Task·댓글 첨부와 **한 용량**(Queen 결정), 업로드의 첫 행 잠금은 워크스페이스 행(architecture-overview §7.3 L3a), 삭제 감사는 `WIKI_FILE_DELETED`. 위키 파일 행은 그 페이지 묶음의 영구 삭제 때 지워진다(ADR-013 §3.3 — 파일은 커밋 뒤, D-078). 고아 파일 정리(P8-T22)의 활성 키는 `attachments` ∪ `wiki_files` 다.
- §8 체크리스트는 위키 경로에도 같은 테스트로 옮겼다(`WikiFileApiIntegrationTest`·`WikiFileUploadHttpIntegrationTest`).

### 3.9 크기 상한 (D-025)

| 계층 | 값 |
|---|---|
| 파일 | 20MB(`TASKFLOW_ATTACHMENT_MAX_FILE_SIZE`) — 정확히 20MB 허용, 초과 413(계약). 빈 파일(0바이트)은 400(D-048 A-20) |
| multipart 요청 | 파일 상한보다 크게(예: 21MB) — 같으면 상한 크기 파일이 봉투 오버헤드로 거절된다 |
| nginx `client_max_body_size` | 요청 상한 이상 |
| Tomcat | 상한 초과 요청에 연결을 끊지 않고 413 problem 이 클라이언트에 도착하는지 확인(`max-swallow-size` 등) |

### 3.9a 설정할 수 있는 바이트 한도 (D-148)

위 표의 파일 상한(S)과 워크스페이스 첨부 용량(Q — D-092)은 **서버 값**으로 남는다 — 상한이자 기본값이고 운영자만 바꾼다(multipart·nginx·기동 검사도
그대로). 그 아래로만 낮추는 설정값 셋이 있다(V12 — 모두 NULL 허용, NULL = 상위 값을 따른다, 값은 1 MiB 의 배수·1 MiB 이상):

| 설정 | 누가 바꾸나 | 어디에 적용 | 저장할 때 거절(422 `LIMIT_EXCEEDED`, `fieldErrors` `OUT_OF_RANGE`) |
|---|---|---|---|
| 워크스페이스 파일 상한 W_f(`workspaces.attachment_max_file_size_bytes`) | 워크스페이스 OWNER·ADMIN(`updateWorkspace`) | Task·댓글 첨부·위키 파일 | S 보다 큼 · 그 워크스페이스의 가장 큰 프로젝트 파일 상한(보관 포함)보다 낮춤(지우기는 늘 허용) |
| 워크스페이스 용량 W_q(`workspaces.attachment_quota_bytes`) | 워크스페이스 OWNER·ADMIN(`updateWorkspace`) | 워크스페이스의 모든 업로드(한 합) | Q 보다 큼(지금 쓰는 양보다 낮추는 것은 허용 — 새 업로드만 422) |
| 프로젝트 파일 상한 P_f(`projects.attachment_max_file_size_bytes`) | 시스템 관리자(`updateAdminProjectAttachmentLimit`, 감사 `PROJECT_ATTACHMENT_LIMIT_CHANGED`) | 그 프로젝트의 Task·댓글 첨부(위키 파일 아님) | `min(S, W_f ?? S)` 보다 큼 |

- **유효 값(업로드가 쓰는 값)** — Task·댓글 첨부 `min(S, W_f ?? S, P_f ?? S)`, 위키 파일 `min(S, W_f ?? S)`, 용량 `min(Q, W_q ?? Q)`
  (`shared.domain.AttachmentCeilings` 한 곳). 저장할 때 거절하지만 업로드는 **늘 다시 깎는다** — 운영자가 서버 값을 나중에 낮추면 더 큰 저장값이 남기
  때문이다(안전망). 바꾸지 않은 값은 저장할 때 다시 판정하지 않는다(같은 값을 다시 보내는 폼이 막히지 않게 — 안전망이 덮는다).
- **판정 순서** — 서버 값을 넘는 파일은 지금처럼 본문 판정의 413(리소스 판정 앞). 유효 파일 상한의 413 은 업로드 트랜잭션 안, 워크스페이스 행
  `FOR UPDATE` 와 404·403·409 재판정 **뒤**, 개수 422 → 용량 422 → 올리기 한도 **앞**이다 — 설정값은 쓸 수 있는 사람에게만 드러나고, 413 은 올리기
  한도를 쓰지 않는다.
- **읽기** — `getProjectAttachmentLimits`(프로젝트를 읽는 사람)·`getWorkspaceAttachmentLimits`(구성원)가 유효 값·쓰는 양·서버 값을 돌려준다. 캐시
  없음.
- **화면(D-149)** — 워크스페이스 설정(SCR-06)의 "첨부 한도" 구역에서 OWNER·ADMIN 이 W_f(정수 MB)와 W_q(정수 + MB/GB, 1 GB = 1024 MB =
  1 GiB)를 바꾼다. 구성원에게는 구역도 요청도 없다. 입력마다 서버 값과 지금 적용되는 값이 보이고, 서버 값보다 큰 값은 보내지 않는다(지금 저장된
  값은 예외 — 그 뒤 서버 값이 낮아졌어도 바꾸지 않은 값은 보내지 않으므로 다른 값만 바꿔 저장할 수 있다). 시스템 관리
  화면 `/admin` 의 표는 행마다 P_f 와 지금 적용되는 값을 보이고, "변경" 단추의 대화상자(정수 MB, 넘을 수 없는 값 `min(S, W_f ?? S)` 를 설명에 적음,
  비우면 `null`)로 P_f 를 바꾼다(보관된 프로젝트 포함). 업로드 화면(Task·댓글 첨부, 위키 편집기)은 고를 때마다 위 읽기 API 를 새로 읽어 유효 파일
  상한과 남은 용량을 넘는 파일을 **보내기 전에** 거절한다(정확히 상한은 허용, 읽기에 실패하면 보내고 서버가 정한다). 서버의 판정은 그대로다 — 화면의
  판정은 큰 파일을 보내지 않게 할 뿐이다.
- **운영자 메모(D-148 리뷰 B-B2)** — 운영자가 서버 값을 프로젝트 파일 상한보다 낮추면(S < 어느 P_f), 워크스페이스 OWNER/ADMIN 은 시스템 관리자가 그
  프로젝트 파일 상한을 낮추거나 지울 때까지 W_f 를 **지우는 것**만 할 수 있다 — S 아래의 W_f 는 그 P_f 보다 낮아 422, S 위의 W_f 는 S 를 넘어
  422 이다. 업로드는 위 안전망이 늘 S 로 깎는다. 서버 값을 내리기 전에 `/admin` 에서 S 보다 큰 프로젝트 파일 상한을 먼저 낮춘다.

### 3.10 운영 악성 파일 검사 (D-025 — 문서화만)

MVP 에는 넣지 않는다. 도입 시 `MalwareScanner` 포트를 처리 단계 b(형식 판별) 뒤에 끼운다: ClamAV `clamd` INSTREAM 동기 검사(감염 → 거부) 또는 "검사 대기" 상태로 저장 후 비동기 검사(다운로드는 통과 후에만). 후자는 `attachments` 에 상태 컬럼이 필요하다.

## 4. 대안

| 대안 | 기각 이유 |
|---|---|
| DB BLOB | DB·백업이 비대해지고, 스트리밍·버퍼 관리가 어렵다 |
| S3 등 오브젝트 스토리지 | 외부 유료 서비스(사용자 승인). `FileStorage` 어댑터 추가만으로 전환 가능하도록 포트를 둔다 |
| Apache Tika 로 판별 | 강력하지만 큰 의존성 추가(승인 필요). 허용 형식이 닫힌 목록이라 시그니처 직접 판별이 작고 감사하기 쉽다 |
| 사용자 파일명으로 저장 | 경로 탐색·덮어쓰기·인코딩 문제(D-025 금지) |
| 정적 디렉터리로 직접 서빙 | 권한 검사가 불가능(원본 §8 "공개 디렉터리에 비공개 파일을 직접 노출하지 않음") |
| nginx `X-Accel-Redirect` 로 서빙 | API 가 권한을 검사하고 바이트 전송만 nginx 에 맡기는 성능 최적화. 헤더 책임이 둘로 나뉜다 — 부하가 생기면 검토(P2) |
| 사용자 콘텐츠 전용 별도 도메인 | XSS 격리는 가장 강하지만 운영 구성(도메인·인증서)이 필요 — P2 후보 |

## 5. 장점과 단점

| 장점 | 단점 |
|---|---|
| 앱 오리진에서 사용자 파일이 실행될 경로가 없다(허용 목록 + nosniff + sandbox + attachment) | 허용 목록 밖 형식(예: HWP, MP4)은 업로드할 수 없다 — 요구가 생기면 판별기 확장 |
| 파일 I/O 가 DB 트랜잭션을 붙잡지 않는다 | 고아 파일이 생길 수 있다(정리 작업 P8-T22 — 기본 꺼짐, D-105) |
| 저장소 교체가 어댑터 하나로 끝난다 | 로컬 FS 는 단일 인스턴스 가정(ADR-001 §3.5) |

## 6. 보안 및 운영 영향

- **백업**: `TASKFLOW_STORAGE_DIR` 을 DB 와 **같은 시점 기준**으로 백업한다. 복구 시 메타데이터는 있는데 파일이 없으면 다운로드가 500 이 된다 → 복구 절차에 정합성 점검 스크립트(메타데이터 키 ↔ 파일 존재) 포함(Phase 8).
- **디스크**: 사용량 모니터링. 지운 첨부의 파일은 커밋 뒤 지운다(D-078·D-079 — `AttachmentService` 의 `afterCommit`), 남은 고아 파일 정리는 P8-T22(기본 꺼짐·드라이런 — D-105), 사용자·워크스페이스 용량 상한과 업로드 레이트 리밋은 Phase 8.
- **로그**: 파일 내용·원본 파일명 전체를 로그에 남기지 않는다(파일명은 ID·크기·판별 형식으로 대신). 첨부 삭제는 감사 로그(D-027).
- **컨테이너**: 저장 디렉터리는 볼륨으로, 이미지 안 경로에 쓰지 않는다. 쓰기 가능한 경로는 저장소와 `/tmp`(임시 파일)뿐.

## 7. 변경 시 마이그레이션 영향

| 변경 | 영향 |
|---|---|
| 오브젝트 스토리지로 이전 | 새 어댑터 + 기존 파일을 같은 키로 복사하는 일회성 작업. 메타데이터 변경 없음(키 형식 유지) |
| 저장 키 배치 변경 | 기존 파일 이동 + `storage_key` 갱신 마이그레이션 — 키 형식은 되도록 바꾸지 않는다 |
| 허용 형식 추가 | 판별기 + 계약 + 프런트 업로드 안내 + 부정 테스트 |
| 악성 파일 검사 도입 | `attachments` 상태 컬럼, 검사 대기 중 다운로드 차단 로직 |
| 썸네일 도입 | 서버 이미지 디코드 시작 → 디코드 폭탄 방어(치수 상한 강제·메모리 제한) 필수 |

## 8. 구현 시 확인할 항목

- [x] 다른 워크스페이스 사용자의 미리보기·다운로드 → 404 `RESOURCE_NOT_FOUND`(필수 시나리오 10), VIEWER 의 Task 업로드 → 403 `ACCESS_DENIED`, VIEWER 가 **자기 댓글**에 업로드 → 201, 남의 댓글 → 403(D-044). — 검증: `AttachmentAccessIntegrationTest#readersSeeListPreviewAndDownloadAndOthersGetTheSame404AsARandomId`·`#uploadNeedsMemberOrAboveAndReadAccess`, `CommentAttachmentIntegrationTest#onlyTheCommentsAuthorAttachesFilesViewerAuthorsIncluded`, `Phase6AttachmentAccessSecurityTest` 매트릭스(M-29~M-31).
- [x] `XSRF-TOKEN` 쿠키와 같은 값을 헤더 없이 multipart 의 `_csrf` 필드로 보낸 업로드 → 403 `CSRF_INVALID`(D-012a). — 검증: `AttachmentUploadIntegrationTest#uploadWithoutTheCsrfHeaderIsRejectedBeforeAnything`, `AttachmentUploadLimitHttpIntegrationTest#csrfAndAuthenticationComeBeforeTheMultipartBody`(실제 HTTP).
- [x] `.png` 로 이름 붙인 HTML·SVG·PDF 업로드 → 415 `FILE_TYPE_NOT_ALLOWED`, 클라이언트 `Content-Type: image/png` 위조 무시. multipart 가 아닌 요청 → 415 `UNSUPPORTED_MEDIA_TYPE`. — HTML·SVG 415·클라이언트 형식 무시·비 multipart 415 는 검증(`AttachmentUploadIntegrationTest#disguisedAndForbiddenFilesAre415FileTypeNotAllowed`·`#clientContentTypeIsIgnoredAndTheDetectedTypeIsStored`·`#requestThatIsNotMultipartIs415UnsupportedMediaType`). PDF 의 `.png` 위장·파트 `Content-Type: image/png` 위조 = `AttachmentUploadIntegrationTest#namesAndPartTypesClaimedByTheClientCannotSmuggleAType`(P6-FIX-B1 — D-079).
- [x] 형식 이중 검사(D-050): ZIP 바이트의 `a.jar`·`a.apk` → 415, 확장자 없는 PNG → 415, `A.PNG`(대문자) → 허용, RTLO 를 넣은 파일명(`report` + U+202E + `fdp.exe`) → 정규화 뒤 `.exe` 라 415, 텍스트 바이트의 `a.csv` → `contentType = text/csv`. — 검증: `AttachmentUploadIntegrationTest#disguisedAndForbiddenFilesAre415FileTypeNotAllowed`·`#everyAllowedFormatIsStoredWithItsDetectedType`, `Phase6UploadHttpSecurityTest#partHeaderShapesInTheRealContainerNeverAnswer500AndNeverStoreAnUnsafeName`.
- [x] 파일명 `../../etc/passwd`·`a"b\r\nSet-Cookie: x.txt` 업로드 후 저장 경로가 서버 키뿐이고 `fileName` 이 정규화돼 `Content-Disposition` 이 깨지지 않는다. 정규화 후 빈 이름 → 400(`INVALID_VALUE`), 255자 초과 → 확장자를 보존해 잘림. — 검증: `AttachmentUploadIntegrationTest#fileNamesAreNormalisedAndNeverReachTheStoragePath`·`#namesThatBecomeEmptyAre400InvalidValue`, `Phase6UploadAttackSecurityTest#contentDispositionIsOneStrictRfc5987ValueThatDecodesToTheStoredName`, `AttachmentUploadLimitHttpIntegrationTest#longFileNameWithinThePartHeaderLimitIsTruncatedKeepingTheExtension`.
- [x] 20MB 정확히 = 허용, 20MB + 1바이트 = 413 `PAYLOAD_TOO_LARGE` problem(연결 끊김 아님). 0바이트 → 400 `VALIDATION_FAILED`(`file`, `REQUIRED`). — 검증: `AttachmentUploadLimitHttpIntegrationTest#exactlyTwentyMegabytesIsAcceptedOverRealHttp`·`#oneByteOverTwentyMegabytesIs413ProblemAndLeavesNothingBehind`, `AttachmentUploadIntegrationTest#emptyFileAndMissingFilePartAre400Required`.
- [x] 미리보기 응답 헤더: `inline`, `nosniff`, `sandbox; default-src 'none'`, `private, no-store`. PDF·ZIP 의 미리보기 요청은 422 `PREVIEW_NOT_SUPPORTED`(인라인으로 서빙되지 않음). — 헤더·PDF 422 는 검증(`AttachmentUploadLimitHttpIntegrationTest#contentResponsesCarryTheContractHeadersExactlyOnceOverRealHttp`, `AttachmentUploadIntegrationTest#polyglotIsServedOnlyBehindTheProtectiveHeaders`). ZIP·DOCX·TXT 미리보기 422(인라인 서빙 없음) = `AttachmentUploadIntegrationTest#nonRasterPreviewsAre422WithoutServingTheBytesInline`(P6-FIX-B1).
- [x] 검사 순서: CSRF·인증 → 요청 형식(경로 → 본문) → 404 → 403 → 409 → 422 가 계약 README §2.2 와 같다. multipart 크기 초과와 경로 형식 오류가 겹칠 때의 실제 순서를 고정했다(§3.3). — 본문 ↔ 경로·404 → 403 → 409 순서는 검증(`AttachmentUploadLimitHttpIntegrationTest#multipartSizeAndStructureErrorsComeBeforePathErrors`, `Phase6UploadHttpSecurityTest#sizeAndStructureErrorsAnswerTheSameWhetherTheTaskIsReadableUnreadableOrMissing`, `AttachmentAccessIntegrationTest#archivedProjectComesBeforeArchivedTask`, `AttachmentPathlessIdorIntegrationTest#readersSeeStatesInTheContractOrder`). CSRF·인증 → 본문 오류 = `AttachmentUploadLimitHttpIntegrationTest#csrfAndAuthenticationAlsoComeBeforeBodyErrors`(실제 Tomcat), 409 → 422 = `AttachmentLimitIntegrationTest#stateConflictsAreJudgedBeforeTheCountLimits`(P6-FIX-B1).
- [x] 개수 상한: Task 첨부 101번째(댓글 첨부 포함 셈)·댓글 첨부 11번째 → 422 `LIMIT_EXCEEDED`, 동시 업로드 경쟁에서도 상한을 넘지 않는다(Task 행 잠금). — 검증: `AttachmentLimitIntegrationTest#taskLimitOfOneHundredCountsCommentAttachmentsToo`·`#twoConcurrentUploadsAtNinetyNineLetExactlyOneIn`, `CommentAttachmentIntegrationTest#aCommentHoldsTenAttachments`·`#theTaskLimitOfOneHundredCountsCommentAttachments`.
- [x] 메타데이터 INSERT 실패(강제 롤백) 시 이동한 파일이 지워진다. — 검증: `AttachmentAtomicityIntegrationTest#failingMetadataInsertRemovesTheMovedFile`, `AttachmentServiceTest#whenTheTransactionFailsTheMovedFileIsDeletedAfterRollback`.
- [x] 보관된 Task: 업로드·삭제 409, 다운로드 200. — 검증: `AttachmentAccessIntegrationTest#archivedTaskAttachmentsAreReadableButNotWritable`.
- [x] 댓글 삭제 후 그 댓글 첨부 다운로드 → 404. 이미 삭제된 첨부 재삭제 → 404(D-048 A-17). — 검증: `CommentAttachmentCascadeIntegrationTest#deletingACommentSoftDeletesItsAttachments`, `AttachmentAccessIntegrationTest#deletedAttachmentIsGoneEverywhereAndLeavesActivityAndAudit`.
- [ ] 저장 디렉터리가 웹 루트·정적 서빙 경로 밖이다(compose·nginx 설정 확인). — API 쪽은 설정으로 확인: 정적 매핑 꺼짐(`application.yml` `spring.web.resources.add-mappings: false`), 저장 경로 `${TASKFLOW_STORAGE_DIR:./data/attachments}` 는 gitignore·Vite `public/` 밖, 운영 프로필은 필수 값. compose 에 api·web·nginx 가 없다 → nginx `root`/`alias` 확인은 Phase 8(devops).
- [ ] 이미지 치수 상한 초과 이미지 거부(§3.6 승인 시). — 보류(D-073 — MVP 에 넣지 않음): 상한이 없음을 확인(`AttachmentProperties` 는 `maxFileSize`·`deniedExtensions` 만).
