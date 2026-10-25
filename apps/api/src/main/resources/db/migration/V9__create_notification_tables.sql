-- V9 · notification(notifications) — P1-T02
-- 정본: docs/database/schema-specification.md (D-041 확정 결정 반영) · 관계·불변식: docs/database/erd-v1.md
-- 규칙: InnoDB · utf8mb4/utf8mb4_uca1400_ai_ci 명시, 정확 일치 컬럼은 utf8mb4_nopad_bin(D-035/D-041 P-08),
--       복합 키는 (범위, id) 순서(P-07), FK 는 기본 RESTRICT, 시각 컬럼에 DB 기본값 없음(앱 Clock — D-007).
-- ⚠ 커밋한 마이그레이션은 고치지 않는다(CLAUDE.md §6) — 바꿀 것은 새 버전 파일로.

CREATE TABLE notifications (
  id           UUID         NOT NULL,
  recipient_id UUID         NOT NULL,
  type         VARCHAR(30)  COLLATE utf8mb4_nopad_bin NOT NULL,
  actor_id     UUID         NULL,
  project_id   UUID         NULL,
  task_id      UUID         NULL,
  comment_id   UUID         NULL,
  dedupe_key   VARCHAR(200) COLLATE utf8mb4_nopad_bin NOT NULL,
  created_at   DATETIME(6)  NOT NULL,
  read_at      DATETIME(6)  NULL,
  PRIMARY KEY (id),
  CONSTRAINT uq_notifications__recipient_id_dedupe_key UNIQUE (recipient_id, dedupe_key),
  KEY ix_notifications__recipient_id_read_at_created_at (recipient_id, read_at, created_at),
  KEY ix_notifications__recipient_id_created_at (recipient_id, created_at),
  KEY ix_notifications__actor_id (actor_id),
  KEY ix_notifications__project_id_task_id (project_id, task_id),
  KEY ix_notifications__task_id_comment_id (task_id, comment_id),
  CONSTRAINT fk_notifications__users__recipient FOREIGN KEY (recipient_id) REFERENCES users (id) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT fk_notifications__users__actor FOREIGN KEY (actor_id) REFERENCES users (id) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT fk_notifications__projects FOREIGN KEY (project_id) REFERENCES projects (id) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT fk_notifications__tasks FOREIGN KEY (project_id, task_id) REFERENCES tasks (project_id, id) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT fk_notifications__task_comments FOREIGN KEY (task_id, comment_id) REFERENCES task_comments (task_id, id) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT ck_notifications__type CHECK (type IN ('TASK_ASSIGNED', 'TASK_COMMENTED', 'COMMENT_REPLIED', 'TASK_DUE_SOON', 'TASK_OVERDUE')),
  CONSTRAINT ck_notifications__task_types_have_task CHECK (type NOT IN ('TASK_ASSIGNED', 'TASK_COMMENTED', 'COMMENT_REPLIED', 'TASK_DUE_SOON', 'TASK_OVERDUE') OR task_id IS NOT NULL),
  CONSTRAINT ck_notifications__comment_types_have_comment CHECK (type NOT IN ('TASK_COMMENTED', 'COMMENT_REPLIED') OR comment_id IS NOT NULL),
  CONSTRAINT ck_notifications__task_requires_project CHECK (task_id IS NULL OR project_id IS NOT NULL),
  CONSTRAINT ck_notifications__comment_requires_task CHECK (comment_id IS NULL OR task_id IS NOT NULL),
  CONSTRAINT ck_notifications__dedupe_key_not_blank CHECK (CHAR_LENGTH(dedupe_key) > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci;
