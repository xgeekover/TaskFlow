-- V4 · workflow(workflow_statuses, workflow_transitions) — P1-T02
-- 정본: docs/database/schema-specification.md (D-041 확정 결정 반영) · 관계·불변식: docs/database/erd-v1.md
-- 규칙: InnoDB · utf8mb4/utf8mb4_uca1400_ai_ci 명시, 정확 일치 컬럼은 utf8mb4_nopad_bin(D-035/D-041 P-08),
--       복합 키는 (범위, id) 순서(P-07), FK 는 기본 RESTRICT, 시각 컬럼에 DB 기본값 없음(앱 Clock — D-007).
-- ⚠ 커밋한 마이그레이션은 고치지 않는다(CLAUDE.md §6) — 바꿀 것은 새 버전 파일로.

CREATE TABLE workflow_statuses (
  id             UUID        NOT NULL,
  project_id     UUID        NOT NULL,
  category       VARCHAR(20) COLLATE utf8mb4_nopad_bin NOT NULL,
  name_ko        VARCHAR(50) NOT NULL,
  name_en        VARCHAR(50) NOT NULL,
  position       INT         NOT NULL,
  color          VARCHAR(7)  COLLATE utf8mb4_nopad_bin NULL,
  is_default     BOOLEAN     NOT NULL DEFAULT 0,
  default_marker TINYINT     AS (IF(is_default = 1, 1, NULL)) STORED,
  archived_at    DATETIME(6) NULL,
  version        BIGINT      NOT NULL DEFAULT 0,
  created_at     DATETIME(6) NOT NULL,
  updated_at     DATETIME(6) NOT NULL,
  PRIMARY KEY (id),
  CONSTRAINT uq_workflow_statuses__project_id_id UNIQUE (project_id, id),
  CONSTRAINT uq_workflow_statuses__project_id_id_category UNIQUE (project_id, id, category),
  CONSTRAINT uq_workflow_statuses__project_id_default_marker UNIQUE (project_id, default_marker),
  CONSTRAINT fk_workflow_statuses__projects FOREIGN KEY (project_id) REFERENCES projects (id) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT ck_workflow_statuses__category CHECK (category IN ('NOT_STARTED', 'IN_PROGRESS', 'DONE', 'CANCELLED')),
  CONSTRAINT ck_workflow_statuses__name_ko_not_blank CHECK (CHAR_LENGTH(TRIM(name_ko)) > 0),
  CONSTRAINT ck_workflow_statuses__name_en_not_blank CHECK (CHAR_LENGTH(TRIM(name_en)) > 0),
  CONSTRAINT ck_workflow_statuses__position_non_negative CHECK (position >= 0),
  CONSTRAINT ck_workflow_statuses__color_format CHECK (color IS NULL OR color REGEXP '^#[0-9a-fA-F]{6}$'),
  CONSTRAINT ck_workflow_statuses__is_default_bool CHECK (is_default IN (0, 1)),
  CONSTRAINT ck_workflow_statuses__default_active_open CHECK (is_default = 0 OR (archived_at IS NULL AND category IN ('NOT_STARTED', 'IN_PROGRESS')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci;

CREATE TABLE workflow_transitions (
  project_id     UUID        NOT NULL,
  from_status_id UUID        NOT NULL,
  to_status_id   UUID        NOT NULL,
  created_at     DATETIME(6) NOT NULL,
  PRIMARY KEY (project_id, from_status_id, to_status_id),
  KEY ix_workflow_transitions__project_id_to_status_id (project_id, to_status_id),
  CONSTRAINT fk_workflow_transitions__workflow_statuses__from FOREIGN KEY (project_id, from_status_id) REFERENCES workflow_statuses (project_id, id) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT fk_workflow_transitions__workflow_statuses__to FOREIGN KEY (project_id, to_status_id) REFERENCES workflow_statuses (project_id, id) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT ck_workflow_transitions__not_self CHECK (from_status_id <> to_status_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci;
