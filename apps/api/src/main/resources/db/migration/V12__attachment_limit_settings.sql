-- V12 · workspace(workspaces)·project(projects) — 설정할 수 있는 첨부 한도, 카드 b4ad (D-148)
-- 정본: docs/database/schema-specification.md §2.6·§2.10 · 불변식: docs/database/erd-v1.md §4 INV-49
-- ⚠ 커밋한 마이그레이션은 고치지 않는다(CLAUDE.md §6). 컬럼 셋은 모두 NULL 허용이고 기본값이 NULL 이라 기존 행은 서버 값을 그대로 따른다
--   (채우기 없음). NULL = 설정 없음(상위 값을 따른다). 값이 있으면 1 MiB(1,048,576바이트) 이상이고 1 MiB 의 배수다 — 계약
--   AttachmentLimitBytes 의 minimum·multipleOf 와 같다. 상한(서버 값·1 TiB)은 설정에 따라 바뀌므로 앱이 본다(D-148 — 422/400).

-- 워크스페이스: 파일 하나의 상한(Task·댓글 첨부·위키 파일)과 워크스페이스 첨부 용량. OWNER·ADMIN 이 updateWorkspace 로 바꾼다.
ALTER TABLE workspaces
  ADD COLUMN attachment_max_file_size_bytes BIGINT NULL AFTER description,
  ADD COLUMN attachment_quota_bytes BIGINT NULL AFTER attachment_max_file_size_bytes,
  ADD CONSTRAINT ck_workspaces__attachment_max_file_size_bytes
    CHECK (attachment_max_file_size_bytes IS NULL
           OR (attachment_max_file_size_bytes >= 1048576 AND MOD(attachment_max_file_size_bytes, 1048576) = 0)),
  ADD CONSTRAINT ck_workspaces__attachment_quota_bytes
    CHECK (attachment_quota_bytes IS NULL
           OR (attachment_quota_bytes >= 1048576 AND MOD(attachment_quota_bytes, 1048576) = 0));

-- 프로젝트: Task·댓글 첨부의 파일 하나 상한(위키에는 적용하지 않는다). 시스템 관리자만 updateAdminProjectAttachmentLimit 로 바꾼다.
ALTER TABLE projects
  ADD COLUMN attachment_max_file_size_bytes BIGINT NULL AFTER archived_at,
  ADD CONSTRAINT ck_projects__attachment_max_file_size_bytes
    CHECK (attachment_max_file_size_bytes IS NULL
           OR (attachment_max_file_size_bytes >= 1048576 AND MOD(attachment_max_file_size_bytes, 1048576) = 0));
