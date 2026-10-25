-- V3 · project(projects, project_members, project_settings, project_views) — P1-T02
-- 정본: docs/database/schema-specification.md (D-041 확정 결정 반영) · 관계·불변식: docs/database/erd-v1.md
-- 규칙: InnoDB · utf8mb4/utf8mb4_uca1400_ai_ci 명시, 정확 일치 컬럼은 utf8mb4_nopad_bin(D-035/D-041 P-08),
--       복합 키는 (범위, id) 순서(P-07), FK 는 기본 RESTRICT, 시각 컬럼에 DB 기본값 없음(앱 Clock — D-007).
-- ⚠ 커밋한 마이그레이션은 고치지 않는다(CLAUDE.md §6) — 바꿀 것은 새 버전 파일로.

CREATE TABLE projects (
  id           UUID         NOT NULL,
  workspace_id UUID         NOT NULL,
  team_id      UUID         NULL,
  name         VARCHAR(100) NOT NULL,
  description  TEXT         NULL,
  status       VARCHAR(20)  COLLATE utf8mb4_nopad_bin NOT NULL DEFAULT 'ACTIVE',
  start_date   DATE         NULL,
  due_date     DATE         NULL,
  owner_id     UUID         NOT NULL,
  archived_at  DATETIME(6)  NULL,
  version      BIGINT       NOT NULL DEFAULT 0,
  created_at   DATETIME(6)  NOT NULL,
  updated_at   DATETIME(6)  NOT NULL,
  PRIMARY KEY (id),
  CONSTRAINT uq_projects__workspace_id_id UNIQUE (workspace_id, id),
  KEY ix_projects__workspace_id_team_id (workspace_id, team_id),
  KEY ix_projects__workspace_id_owner_id (workspace_id, owner_id),
  CONSTRAINT fk_projects__workspaces FOREIGN KEY (workspace_id) REFERENCES workspaces (id) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT fk_projects__teams FOREIGN KEY (workspace_id, team_id) REFERENCES teams (workspace_id, id) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT fk_projects__workspace_members FOREIGN KEY (workspace_id, owner_id) REFERENCES workspace_members (workspace_id, user_id) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT ck_projects__name_not_blank CHECK (CHAR_LENGTH(TRIM(name)) > 0),
  CONSTRAINT ck_projects__description_length CHECK (description IS NULL OR CHAR_LENGTH(description) <= 5000),
  CONSTRAINT ck_projects__status CHECK (status IN ('PLANNED', 'ACTIVE', 'ON_HOLD', 'COMPLETED', 'CANCELLED')),
  CONSTRAINT ck_projects__schedule CHECK (start_date IS NULL OR due_date IS NULL OR start_date <= due_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci;

CREATE TABLE project_members (
  project_id   UUID        NOT NULL,
  user_id      UUID        NOT NULL,
  workspace_id UUID        NOT NULL,
  role         VARCHAR(10) COLLATE utf8mb4_nopad_bin NOT NULL,
  version      BIGINT      NOT NULL DEFAULT 0,
  joined_at    DATETIME(6) NOT NULL,
  updated_at   DATETIME(6) NOT NULL,
  PRIMARY KEY (project_id, user_id),
  KEY ix_project_members__user_id (user_id),
  KEY ix_project_members__workspace_id_project_id (workspace_id, project_id),
  KEY ix_project_members__workspace_id_user_id (workspace_id, user_id),
  CONSTRAINT fk_project_members__projects FOREIGN KEY (workspace_id, project_id) REFERENCES projects (workspace_id, id) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT fk_project_members__workspace_members FOREIGN KEY (workspace_id, user_id) REFERENCES workspace_members (workspace_id, user_id) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT ck_project_members__role CHECK (role IN ('MANAGER', 'MEMBER', 'VIEWER'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci;

CREATE TABLE project_settings (
  project_id          UUID        NOT NULL,
  enforce_transitions BOOLEAN     NOT NULL DEFAULT 0,
  version             BIGINT      NOT NULL DEFAULT 0,
  created_at          DATETIME(6) NOT NULL,
  updated_at          DATETIME(6) NOT NULL,
  PRIMARY KEY (project_id),
  CONSTRAINT fk_project_settings__projects FOREIGN KEY (project_id) REFERENCES projects (id) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT ck_project_settings__enforce_transitions_bool CHECK (enforce_transitions IN (0, 1))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci;

CREATE TABLE project_views (
  id         UUID         NOT NULL,
  project_id UUID         NOT NULL,
  name       VARCHAR(100) NOT NULL,
  view_type  VARCHAR(10)  COLLATE utf8mb4_nopad_bin NOT NULL,
  config     JSON         NOT NULL DEFAULT '{}',
  created_by UUID         NOT NULL,
  version    BIGINT       NOT NULL DEFAULT 0,
  created_at DATETIME(6)  NOT NULL,
  updated_at DATETIME(6)  NOT NULL,
  PRIMARY KEY (id),
  KEY ix_project_views__project_id_view_type (project_id, view_type),
  KEY ix_project_views__created_by (created_by),
  CONSTRAINT fk_project_views__projects FOREIGN KEY (project_id) REFERENCES projects (id) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT fk_project_views__users FOREIGN KEY (created_by) REFERENCES users (id) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT ck_project_views__name_not_blank CHECK (CHAR_LENGTH(TRIM(name)) > 0),
  CONSTRAINT ck_project_views__view_type CHECK (view_type IN ('LIST', 'BOARD', 'TIMELINE')),
  CONSTRAINT ck_project_views__config_object CHECK (JSON_TYPE(config) = 'OBJECT')
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci;
