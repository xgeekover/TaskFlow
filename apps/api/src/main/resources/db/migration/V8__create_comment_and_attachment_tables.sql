-- V8 · collaboration(task_comments) + attachment(attachments) — P1-T02
-- 정본: docs/database/schema-specification.md (D-041 확정 결정 반영) · 관계·불변식: docs/database/erd-v1.md
-- 규칙: InnoDB · utf8mb4/utf8mb4_uca1400_ai_ci 명시, 정확 일치 컬럼은 utf8mb4_nopad_bin(D-035/D-041 P-08),
--       복합 키는 (범위, id) 순서(P-07), FK 는 기본 RESTRICT, 시각 컬럼에 DB 기본값 없음(앱 Clock — D-007).
-- ⚠ 커밋한 마이그레이션은 고치지 않는다(CLAUDE.md §6) — 바꿀 것은 새 버전 파일로.
-- P0-T08-DB(첫 커밋 전 직접 수정, D-046·D-048 A-01·A-20): 삭제된 댓글은 본문을 지운다(body NULL), 삭제되지 않은 댓글은
--   본문 1~10,000자. CHECK 는 식이 NULL(UNKNOWN)이면 위반으로 보지 않으므로 'body IS NOT NULL' 을 명시한다 — 없으면
--   삭제되지 않은 댓글의 NULL 본문이 통과한다(실측). 첨부는 빈 파일 거부(size_bytes > 0, 계약 sizeBytes minimum 1).

CREATE TABLE task_comments (
  id                UUID        NOT NULL,
  task_id           UUID        NOT NULL,
  parent_comment_id UUID        NULL,
  author_id         UUID        NOT NULL,
  body              TEXT        NULL,
  edited_at         DATETIME(6) NULL,
  deleted_at        DATETIME(6) NULL,
  deleted_by        UUID        NULL,
  version           BIGINT      NOT NULL DEFAULT 0,
  created_at        DATETIME(6) NOT NULL,
  updated_at        DATETIME(6) NOT NULL,
  PRIMARY KEY (id),
  CONSTRAINT uq_task_comments__task_id_id UNIQUE (task_id, id),
  KEY ix_task_comments__task_id_parent_comment_id_created_at (task_id, parent_comment_id, created_at),
  KEY ix_task_comments__author_id (author_id),
  KEY ix_task_comments__deleted_by (deleted_by),
  CONSTRAINT fk_task_comments__tasks FOREIGN KEY (task_id) REFERENCES tasks (id) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT fk_task_comments__task_comments__parent FOREIGN KEY (task_id, parent_comment_id) REFERENCES task_comments (task_id, id) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT fk_task_comments__users__author FOREIGN KEY (author_id) REFERENCES users (id) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT fk_task_comments__users__deleted_by FOREIGN KEY (deleted_by) REFERENCES users (id) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT ck_task_comments__body_matches_deleted CHECK ((deleted_at IS NULL AND body IS NOT NULL AND CHAR_LENGTH(body) BETWEEN 1 AND 10000) OR (deleted_at IS NOT NULL AND body IS NULL)),
  CONSTRAINT ck_task_comments__not_own_parent CHECK (parent_comment_id IS NULL OR parent_comment_id <> id),
  CONSTRAINT ck_task_comments__deleted_pair CHECK ((deleted_at IS NULL) = (deleted_by IS NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci;

CREATE TABLE attachments (
  id                UUID         NOT NULL,
  task_id           UUID         NOT NULL,
  comment_id        UUID         NULL,
  uploaded_by       UUID         NOT NULL,
  file_name         VARCHAR(255) NOT NULL,
  storage_key       VARCHAR(255) COLLATE utf8mb4_nopad_bin NOT NULL,
  content_type      VARCHAR(255) COLLATE utf8mb4_nopad_bin NOT NULL,
  size_bytes        BIGINT       NOT NULL,
  sha256            BINARY(32)   NOT NULL,
  deleted_at        DATETIME(6)  NULL,
  deleted_by        UUID         NULL,
  created_at        DATETIME(6)  NOT NULL,
  PRIMARY KEY (id),
  CONSTRAINT uq_attachments__storage_key UNIQUE (storage_key),
  KEY ix_attachments__task_id_comment_id_created_at (task_id, comment_id, created_at),
  KEY ix_attachments__uploaded_by (uploaded_by),
  KEY ix_attachments__deleted_by (deleted_by),
  CONSTRAINT fk_attachments__tasks FOREIGN KEY (task_id) REFERENCES tasks (id) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT fk_attachments__task_comments FOREIGN KEY (task_id, comment_id) REFERENCES task_comments (task_id, id) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT fk_attachments__users__uploaded_by FOREIGN KEY (uploaded_by) REFERENCES users (id) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT fk_attachments__users__deleted_by FOREIGN KEY (deleted_by) REFERENCES users (id) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT ck_attachments__file_name_not_blank CHECK (CHAR_LENGTH(TRIM(file_name)) > 0),
  CONSTRAINT ck_attachments__storage_key_format CHECK (storage_key REGEXP '^[a-z0-9][a-z0-9/._-]*$' AND storage_key NOT LIKE '%..%'),
  CONSTRAINT ck_attachments__content_type_format CHECK (content_type REGEXP '^[a-z0-9][a-z0-9.+-]*/[a-z0-9][a-z0-9.+-]*$'),
  CONSTRAINT ck_attachments__size_positive CHECK (size_bytes > 0),
  CONSTRAINT ck_attachments__deleted_pair CHECK ((deleted_at IS NULL) = (deleted_by IS NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci;
